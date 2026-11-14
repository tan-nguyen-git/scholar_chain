package scholarchain.services

import scholarchain.core.model.OutputTableRef

/**
 * The `--uri-prefix-map <from>=<to>` start-up argument of [[Main]]: one mapping of the PREFIX of
 * the table URIs the S3 load manifest lists to another local path, applied in memory after the
 * manifests are read and before any table is read. The manifests and their checksum sidecars are
 * read exactly as written; only the in-memory URIs change.
 *
 * Why: the Phase 8 export's manifests hold absolute host paths (`/Users/...`), and Docker Desktop
 * for macOS was observed not to show a mount at that same path inside the container (Phase 13,
 * STATE.md "Local smoke run", report 07), while a one-level target such as `/fixture` works.
 *
 * RULES.
 *   - One mapping at most: the flag is single, like every [[Main]] flag (a repeat is refused).
 *   - `from` and `to` are absolute paths other than `/`, with no trailing `/`, no empty, `.` or
 *     `..` segment, and none of `=`, `,`, `\`, `?`, `#`, `@`, whitespace or control characters
 *     ([[pathError]]). So neither side can hold a `run=` segment, and the run-scope check of the
 *     loader sees the manifest's own `run=` segments unchanged.
 *   - The match is on whole path segments: `from` matches a URI equal to it or starting with
 *     `from + "/"`, so `/a/v1` does not match `/a/v10`.
 *   - The part of the URI after `from` must hold no `.` or `..` segment, so a mapped URI cannot
 *     leave `to`.
 *   - With no mapping, every URI passes through unchanged. With a mapping, EVERY table reference of
 *     the S3 load manifest must match it; one that does not is a start-up refusal, never a read
 *     from the unmapped path.
 *   - Refusals name the flag and the rule, never the value or a URI (a pasted value could be a
 *     secret); [[Main.main]] exits 2 on them like on every other argument error.
 */
final case class UriPrefixMap private (from: String, to: String) {

  /** The mapped URI, or None when `uri` is not under `from` or would leave `to`. */
  def mapUri(uri: String): Option[String] =
    Option(uri).flatMap { u =>
      val rest =
        if (u == from) Some("")
        else if (u.startsWith(from + "/")) Some(u.substring(from.length))
        else None
      rest
        .filterNot(r => r.split('/').exists(s => s == "." || s == ".."))
        .map(to + _)
    }
}

object UriPrefixMap {

  val Flag = "--uri-prefix-map"

  /** Longest accepted side of the mapping. */
  val MaxPathChars = 4096

  private val Forbidden: Set[Char] = Set('=', ',', '\\', '?', '#', '@')

  /** Why `path` cannot be a side of the mapping, or None when it can. Never repeats the path. */
  def pathError(path: String): Option[String] =
    if (path == null || path.isEmpty) Some("is empty")
    else if (path.length > MaxPathChars) Some(s"is longer than $MaxPathChars characters")
    else if (!path.startsWith("/")) Some("is not an absolute path")
    else if (path == "/") Some("is the root directory")
    else if (path.endsWith("/")) Some("ends with '/'")
    else if (path.exists(c => Character.isISOControl(c) || Character.isWhitespace(c)))
      Some("holds whitespace or a control character")
    else if (path.exists(Forbidden.contains))
      Some("holds one of '=', ',', '\\', '?', '#', '@'")
    else {
      val segments = path.substring(1).split("/", -1)
      if (segments.exists(_.isEmpty)) Some("holds an empty segment")
      else if (segments.exists(s => s == "." || s == "..")) Some("holds a '.' or '..' segment")
      else None
    }

  /** Parses `<from>=<to>`; the message names the flag and the rule, never the value. */
  def parse(value: String): Either[String, UriPrefixMap] =
    Option(value).getOrElse("").split("=", -1) match {
      case Array(from, to) =>
        pathError(from) match {
          case Some(why) => Left(s"$Flag: <from> $why")
          case None =>
            pathError(to) match {
              case Some(why) => Left(s"$Flag: <to> $why")
              case None => Right(new UriPrefixMap(from, to))
            }
        }
      case _ => Left(s"$Flag must be <from>=<to> with exactly one '='")
    }

  /**
   * The table references with their URIs mapped. Without a mapping, `refs` unchanged. With one,
   * Left when any reference does not match it (the message names counts and the first table, not a
   * URI).
   */
  def mapTables(
      mapping: Option[UriPrefixMap],
      refs: Vector[OutputTableRef]
  ): Either[String, Vector[OutputTableRef]] = {
    val all = Option(refs).getOrElse(Vector.empty)
    mapping match {
      case None => Right(all)
      case Some(m) =>
        val mapped = all.map(r =>
          if (r == null) Right(r) else m.mapUri(r.uri).map(u => r.copy(uri = u)).toRight(r)
        )
        val unmatched = mapped.collect { case Left(r) => r }
        if (unmatched.isEmpty) Right(mapped.collect { case Right(r) => r })
        else {
          val first = Option(unmatched.head.table).map(_.wire).getOrElse("table")
          Left(
            s"$Flag: ${unmatched.size} of ${all.size} table references of the S3 load manifest " +
              s"are not under <from> or leave <to> (first: $first); with a mapping given, no " +
              "reference is read from an unmapped path"
          )
        }
    }
  }
}
