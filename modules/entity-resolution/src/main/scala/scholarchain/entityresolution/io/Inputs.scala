package scholarchain.entityresolution.io

import java.io.{BufferedReader, InputStreamReader}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import java.util.zip.GZIPInputStream

import scala.jdk.CollectionConverters.*

import scholarchain.core.ids.{ExactIdentifiers, StableIds}
import scholarchain.core.json.Json
import scholarchain.core.model.{
  ExactIdentifierConflict,
  ExactIdentifierMatch,
  IdentifierScheme,
  SourceType,
  WorkRecord
}
import scholarchain.entityresolution.features.MentionView
import scholarchain.entityresolution.normalize.Normalize

/** One input line that could not be used. Reported, never dropped silently. */
final case class InputReject(source: String, lineNumber: Long, reason: String)

/** JSON-lines helpers. Reads plain and gzip files; directories are read recursively, sorted. */
object Jsonl {

  private def isData(p: Path): Boolean = {
    val n = p.getFileName.toString
    Files.isRegularFile(p) && !n.startsWith("_") && !n.startsWith(".") && !n.endsWith(".crc")
  }

  def files(path: Path): Vector[Path] =
    if (Files.isDirectory(path))
      Files.walk(path).iterator().asScala.filter(isData).toVector.sortBy(_.toString)
    else if (Files.isRegularFile(path)) Vector(path)
    else Vector.empty

  /** (source file, 1-based line number, line) for every non-blank line of every data file. */
  def lines(path: Path): Vector[(String, Long, String)] =
    files(path).flatMap { f =>
      val in0 = Files.newInputStream(f)
      val in = if (f.getFileName.toString.endsWith(".gz")) new GZIPInputStream(in0) else in0
      val r = new BufferedReader(new InputStreamReader(in, UTF_8))
      try
        r.lines()
          .iterator()
          .asScala
          .zipWithIndex
          .collect {
            case (l, i) if l.trim.nonEmpty => (f.toString, i + 1L, l)
          }
          .toVector
      finally r.close()
    }

  /** The JSON of a Hadoop output line: the whole line, or the text after the key and a tab. */
  def json(line: String): String =
    if (line.startsWith("{")) line
    else {
      val t = line.indexOf('\t')
      if (t >= 0) line.substring(t + 1) else line
    }
}

/** The Phase 4 outputs that entity resolution reads (see docs/hadoop-jobs.md). */
final case class Phase4Data(
    works: Vector[WorkRecord],
    matches: Vector[ExactIdentifierMatch],
    conflicts: Vector[ExactIdentifierConflict],
    teamLines: Long,
    pairLines: Long,
    rejects: Vector[InputReject],
    counters: Map[String, Long]
)

object Phase4Inputs {

  /**
   * Reads J01/J02 `works` (a `WorkLine` envelope or a bare WorkRecord, as in the J09 export), J04
   * `matches` and `conflicts` (bare JSON), and counts J07 `teams` and J08 `pairs` lines. Works with
   * one workId and different content keep the lowest (file, offset) version and are counted in
   * `conflicting_work_versions`; identical copies are counted in `duplicate_works`.
   */
  def load(
      works: Seq[Path],
      matches: Seq[Path],
      conflicts: Seq[Path],
      teams: Seq[Path] = Seq.empty,
      pairs: Seq[Path] = Seq.empty
  ): Phase4Data = {
    val rejects = Vector.newBuilder[InputReject]
    def reject(src: String, n: Long, why: String): Unit = rejects += InputReject(src, n, why)

    val workRows = works.flatMap(Jsonl.lines(_)).flatMap { (src, n, line) =>
      try {
        val o = ujson.read(Jsonl.json(line)).obj
        val body = o.get("work").getOrElse(ujson.Obj.from(o))
        Json.decode[WorkRecord](ujson.write(body)) match {
          case Right(w) => Some((w, ujson.write(body), src, n))
          case Left(e) => reject(src, n, s"work: ${e.message.take(200)}"); None
        }
      } catch { case e: Exception => reject(src, n, s"work: unreadable: ${e.getMessage}"); None }
    }
    val byId = workRows.groupBy(_._1.workId).toVector.sortBy(_._1)
    var duplicates = 0L
    var conflicting = 0L
    val kept = byId.map { (_, versions) =>
      val sorted = versions.sortBy(v => (v._3, v._4))
      val distinctBodies = sorted.map(_._2).distinct.size
      duplicates += sorted.size - distinctBodies
      conflicting += distinctBodies - 1
      sorted.head._1
    }

    def decodeAll[A: upickle.default.ReadWriter](paths: Seq[Path], what: String): Vector[A] =
      paths.flatMap(Jsonl.lines(_)).toVector.flatMap { (src, n, line) =>
        Json.decode[A](Jsonl.json(line)) match {
          case Right(a) => Some(a)
          case Left(e) => reject(src, n, s"$what: ${e.message.take(200)}"); None
        }
      }
    val ms = decodeAll[ExactIdentifierMatch](matches, "match")
    val cs = decodeAll[ExactIdentifierConflict](conflicts, "conflict")
    val teamLines = teams.map(Jsonl.lines(_).size.toLong).sum
    val pairLines = pairs.map(Jsonl.lines(_).size.toLong).sum
    val rej = rejects.result()
    Phase4Data(
      kept,
      ms,
      cs,
      teamLines,
      pairLines,
      rej,
      Map(
        "work_lines_read" -> workRows.size.toLong,
        "works_kept" -> kept.size.toLong,
        "duplicate_works" -> duplicates,
        "conflicting_work_versions" -> conflicting,
        "j04_matches" -> ms.size.toLong,
        "j04_conflicts" -> cs.size.toLong,
        "team_lines" -> teamLines,
        "pair_lines" -> pairLines,
        "input_rejects" -> rej.size.toLong
      )
    )
  }
}

/**
 * Adapter for the DBLP scale cohorts (`datasets/scale-cohorts/dblp-<version>/dblp-N.jsonl.gz`): one
 * DBLP record per line. It builds mention views directly, with the same ID functions as Hadoop J01
 * (`dblp:<key>` work IDs, `StableIds.mentionId`). Used by the review-queue generator so it can run
 * before J05/J06 exist.
 */
object CohortInput {

  final case class Loaded(mentions: Vector[MentionView], works: Int, rejects: Vector[InputReject])

  def load(
      path: Path,
      datasetId: String = "dblp",
      datasetVersion: String = "2026-11-01"
  ): Loaded = {
    val rejects = Vector.newBuilder[InputReject]
    var works = 0
    val mentions = Jsonl.lines(path).flatMap { (src, n, line) =>
      try {
        val o = ujson.read(line).obj
        val key = o("dblp_key").str
        val authors = o("authors").arr.toVector
        val names = authors.map(a => Normalize.cleanDisplay(a.obj("name").str))
        val doiKey = o
          .get("doi")
          .collect { case ujson.Str(d) => d }
          .flatMap(d => ExactIdentifiers.indexKey(IdentifierScheme.Doi, d).toOption)
        val year = o
          .get("year")
          .collect { case ujson.Str(y) => y.trim }
          .filter(_.matches("[0-9]{4}"))
          .map(_.toInt)
        val title = o("title").str
        val workId = s"dblp:$key"
        if (names.isEmpty || names.exists(_.isEmpty)) {
          reject(rejects, src, n, "no authors or a blank author name"); Vector.empty
        } else {
          works += 1
          authors.zipWithIndex.flatMap { (a, i) =>
            MentionView.build(
              workId,
              i + 1,
              names,
              a.obj.get("orcid").collect { case ujson.Str(s) => s },
              None,
              Set.empty,
              SourceType.Dblp,
              datasetId,
              datasetVersion,
              key,
              title,
              year,
              Normalize.dblpVenueKey(key),
              doiKey.toSet
            ) match {
              case Right(m) => Some(m)
              case Left(msg) => reject(rejects, src, n, msg); None
            }
          }
        }
      } catch {
        case e: Exception => reject(rejects, src, n, s"unreadable: ${e.getMessage}"); Vector.empty
      }
    }
    Loaded(mentions, works, rejects.result())
  }

  private def reject(
      b: scala.collection.mutable.Builder[InputReject, Vector[InputReject]],
      s: String,
      n: Long,
      r: String
  ): Unit =
    b += InputReject(s, n, r)
}

/**
 * Adapter for the bounded OpenAlex and Crossref work samples under `datasets/samples`. It exists
 * only for the cross-source review pairs, until Hadoop J02 outputs are fed in instead.
 */
object ApiSampleInput {

  def loadOpenAlex(
      dir: Path,
      datasetVersion: String = "2026-10-14"
  ): Vector[MentionView] =
    Jsonl.files(dir).filter(_.getFileName.toString.startsWith("work-")).flatMap { f =>
      val o = ujson.read(new String(Files.readAllBytes(f), UTF_8)).obj
      val id = ExactIdentifiers.normalize(IdentifierScheme.OpenAlex, o("id").str)
      val authorships = o("authorships").arr.toVector
      id.toOption.toVector.flatMap { local =>
        val doiKey = o
          .get("doi")
          .collect { case ujson.Str(d) => d }
          .flatMap(d => ExactIdentifiers.indexKey(IdentifierScheme.Doi, d).toOption)
        val names = authorships.map(a => Normalize.cleanDisplay(a("author")("display_name").str))
        authorships.zipWithIndex.flatMap { (a, i) =>
          val author = a("author").obj
          val affs = a.obj
            .get("affiliations")
            .map(
              _.arr.toVector.flatMap(x =>
                x.obj.get("institution_ids").map(_.arr.map(_.str).toVector).getOrElse(Vector.empty)
              )
            )
            .getOrElse(Vector.empty)
            .toSet
          MentionView
            .build(
              s"openalex:$local",
              i + 1,
              names,
              author.get("orcid").collect { case ujson.Str(s) => s },
              author.get("id").collect { case ujson.Str(s) => s },
              affs,
              SourceType.OpenAlex,
              "openalex",
              datasetVersion,
              local,
              o("display_name").str,
              o.get("publication_year").collect { case ujson.Num(y) => y.toInt },
              None,
              (Set(s"openalex:$local") ++ doiKey).toSet
            )
            .toOption
        }
      }
    }

  def loadCrossref(
      dir: Path,
      datasetVersion: String = "api-2026-11-04"
  ): Vector[MentionView] =
    Jsonl.files(dir).filter(_.getFileName.toString.endsWith(".json")).flatMap { f =>
      val m = ujson.read(new String(Files.readAllBytes(f), UTF_8)).obj("message").obj
      val doi = m("DOI").str
      val workId = StableIds.doiWorkId(doi)
      val doiKey = ExactIdentifiers.indexKey(IdentifierScheme.Doi, doi)
      val authors = m.get("author").map(_.arr.toVector).getOrElse(Vector.empty)
      def nameOf(a: ujson.Value): String =
        Normalize.cleanDisplay(
          Seq(a.obj.get("given"), a.obj.get("family")).flatten
            .collect { case ujson.Str(s) => s }
            .mkString(" ")
        )
      val names = authors.map(nameOf)
      if (workId.isLeft || doiKey.isLeft || names.exists(_.isEmpty)) Vector.empty
      else
        authors.zipWithIndex.flatMap { (a, i) =>
          MentionView
            .build(
              workId.toOption.get,
              i + 1,
              names,
              a.obj.get("ORCID").collect { case ujson.Str(s) => s },
              None,
              Set.empty,
              SourceType.Crossref,
              "crossref",
              datasetVersion,
              doi.toLowerCase(java.util.Locale.ROOT),
              m("title").arr.headOption.map(_.str).getOrElse(""),
              m.get("issued")
                .flatMap(_.obj.get("date-parts"))
                .flatMap(_.arr.headOption)
                .flatMap(_.arr.headOption)
                .collect { case ujson.Num(y) => y.toInt },
              None,
              doiKey.toOption.toSet
            )
            .toOption
        }
    }
}
