package scholarchain.rag.runtime

import scala.util.control.NonFatal

import scholarchain.core.json.Json
import scholarchain.core.model.{LlmModelRef, LlmProviderKind}
import scholarchain.core.ports.{LlmCompletion, LlmFinishReason, StructuredOutput}

/** Shape of one top-level key of a model reply: its (bounded) name and JSON type, never a value. */
final case class ReplyKeyShape(name: String, jsonType: String, arrayLength: Option[Int])

/**
 * A value-free diagnosis of one raw planner reply. It holds only: the production decision code,
 * whether the text is one JSON object, key names with JSON types, missing and unexpected key names,
 * and scrubbed error paths and codes. No JSON value and no validator message is ever copied into
 * it. The only reply text it can hold is key names, each bounded to 40 characters.
 *
 * @param decision
 *   "ACCEPTED_BY_SCHEMA" or the production rejection wire code (for example SCHEMA_VIOLATION)
 */
final case class PlannerReplyDiagnosis(
    decision: String,
    isJsonObject: Boolean,
    keys: Vector[ReplyKeyShape],
    missingKeys: Vector[String],
    unexpectedKeys: Vector[String],
    errorCodes: Vector[String],
    errorPaths: Vector[String]
) {

  /** One-line-per-fact text with no model value in it. */
  def render: String = {
    val ks =
      keys.map(k => s"${k.name}:${k.jsonType}${k.arrayLength.fold("")(n => s"[$n]")}")
    Vector(
      s"decision=$decision",
      s"jsonObject=$isJsonObject",
      s"keys=${ks.mkString(",")}",
      s"missing=${missingKeys.mkString(",")}",
      s"unexpected=${unexpectedKeys.mkString(",")}",
      s"errorCodes=${errorCodes.mkString(",")}",
      s"errorPaths=${errorPaths.mkString(",")}",
      "note=content-rules-not-run"
    ).mkString("\n")
  }
}

/**
 * Diagnostic over the production planner decision (Phase 15). It runs the same
 * [[StructuredOutput.parse]] and the same strict [[PlanDraft]] codec and validator that production
 * uses, then reports shape facts only. It does not loosen anything. The call-specific content rules
 * of the planner (which need the question) are not run, so it cannot echo the question.
 */
object PlannerReplyDiagnosis {

  val ExpectedKeys: Vector[String] = Vector(
    "operations",
    "researcherNames",
    "communityIds",
    "yearFrom",
    "yearTo",
    "rankingMetric",
    "bridgeMeasure",
    "topicTerms",
    "institutionTerms",
    "venueTerms",
    "semanticContext"
  )

  val MaxKeys = 30
  val MaxKeyNameChars = 40
  val MaxPaths = 20
  val MaxPathChars = 200

  private val Model = LlmModelRef("diagnostic", "v0", LlmProviderKind.Hosted)
  private val Identifier = "[A-Za-z_][A-Za-z0-9_]{0,39}".r

  /** Diagnoses the raw reply text, assumed to be a completed (not truncated) reply. */
  def diagnose(replyText: String): PlannerReplyDiagnosis = {
    val text = Option(replyText).getOrElse("")
    val completion =
      LlmCompletion(Model, text, LlmFinishReason.Completed, None, None, 0L)
    val parsed = StructuredOutput.parse[PlanDraft](Model, completion)
    val obj: Option[ujson.Obj] =
      try ujson.read(text.trim).objOpt.map(o => ujson.Obj.from(o.value))
      catch { case NonFatal(_) => None }
    val fields = obj.map(_.value.toVector).getOrElse(Vector.empty)
    val keys = fields.take(MaxKeys).map((k, v) => shape(k, v))
    val names = fields.map(_._1)
    val missing = if (obj.isDefined) ExpectedKeys.filterNot(names.contains) else Vector.empty
    val unexpected =
      names.filterNot(ExpectedKeys.contains).take(MaxKeys).map(safeName)
    val (decision, codes, paths) = parsed match {
      case Right(_) => ("ACCEPTED_BY_SCHEMA", Vector.empty[String], Vector.empty[String])
      case Left(rej) if rej.reason.wire == "SCHEMA_VIOLATION" =>
        Json.decode[PlanDraft](text.trim) match {
          case Left(e) =>
            (
              rej.reason.wire,
              e.errors.errors.map(_.code.wire).distinct.take(MaxPaths),
              e.errors.errors.map(x => scrubPath(x.path)).distinct.take(MaxPaths)
            )
          case Right(_) => (rej.reason.wire, Vector.empty[String], Vector.empty[String])
        }
      case Left(rej) => (rej.reason.wire, Vector.empty[String], Vector.empty[String])
    }
    PlannerReplyDiagnosis(decision, obj.isDefined, keys, missing, unexpected, codes, paths)
  }

  private def jsonType(v: ujson.Value): String = v match {
    case _: ujson.Str => "string"
    case _: ujson.Num => "number"
    case _: ujson.Bool => "boolean"
    case ujson.Null => "null"
    case _: ujson.Arr => "array"
    case _: ujson.Obj => "object"
  }

  /** A key name is model text, so it is kept only when it is a short identifier. */
  private def safeName(k: String): String =
    if (ExpectedKeys.contains(k) || Identifier.matches(k)) k else "<non-identifier-key>"

  private def shape(k: String, v: ujson.Value): ReplyKeyShape =
    ReplyKeyShape(safeName(k), jsonType(v), v.arrOpt.map(_.size))

  private val Segment = """\.([^.\[\]]*)|\[([^\]]*)\]""".r

  /**
   * Keeps a path only as `$`, expected key names and numeric indexes. Any other key becomes
   * `<key>`, any other bracket content `[?]`, and an unparsable path `<path>`, so a path can never
   * carry a reply value. The result is at most [[MaxPathChars]] characters.
   */
  def scrubPath(raw: String): String = {
    val p0 = Option(raw).getOrElse("")
    val p = if (p0.startsWith("$")) p0.drop(1) else "." + p0
    val matches = Segment.findAllMatchIn(p).toVector
    if (p.length > 4 * MaxPathChars || matches.map(_.matched.length).sum != p.length) "<path>"
    else {
      val out = matches.map { m =>
        if (m.matched.startsWith(".")) {
          val name = m.group(1)
          if (ExpectedKeys.contains(name)) "." + name else ".<key>"
        } else {
          val idx = m.group(2)
          if (idx.matches("[0-9]{1,4}")) s"[$idx]" else "[?]"
        }
      }
      ("$" + out.mkString).take(MaxPathChars)
    }
  }
}
