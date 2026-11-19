package scholarchain.rag.runtime

import scala.util.control.NonFatal

import scholarchain.core.ids.{IdKind, StableIds}
import scholarchain.core.json.Json
import scholarchain.core.model.{ClaimCheckKind, LlmModelRef, LlmProviderKind}
import scholarchain.core.ports.{LlmCompletion, LlmFinishReason, StructuredOutput}

/**
 * Shape of one drafted claim: key shapes, missing and unexpected keys, and counts only.
 *
 * @param assertionKeyTypes
 *   every "key:type" pair seen in the claim's assertion objects (bounded, identifier-checked)
 * @param badKindCount
 *   assertions whose "kind" is not a string naming an allowed check kind (a count, never the text)
 * @param badEvidenceIdCount
 *   claim-level and assertion-level evidence IDs that are not well-formed evidence IDs (a count)
 */
final case class ClaimShape(
    index: Int,
    keys: Vector[ReplyKeyShape],
    missingKeys: Vector[String],
    unexpectedKeys: Vector[String],
    textChars: Option[Int],
    evidenceIdCount: Option[Int],
    assertionCount: Option[Int],
    assertionKeyTypes: Vector[String],
    assertionMissingKeys: Vector[String],
    assertionUnexpectedKeys: Vector[String],
    badKindCount: Int,
    badEvidenceIdCount: Int
)

/**
 * A value-free diagnosis of one raw synthesis reply (schema `answer-draft` 1.0.0). It holds key
 * names (identifier-checked and bounded), JSON types, counts and lengths, the production decision
 * code and scrubbed error codes and paths. It never holds a JSON value of the reply. The only reply
 * text it can hold is key names (a name outside the identifier pattern is replaced by a marker; an
 * accepted name is bounded to 40 characters). The content rules (claim count and length of this
 * deployment, and every claim check of the verifier) are not run, so ACCEPTED_BY_SCHEMA is not
 * production acceptance.
 */
final case class SynthesisReplyDiagnosis(
    decision: String,
    isJsonObject: Boolean,
    keys: Vector[ReplyKeyShape],
    missingKeys: Vector[String],
    unexpectedKeys: Vector[String],
    claims: Vector[ClaimShape],
    errorCodes: Vector[String],
    errorPaths: Vector[String]
) {

  private def ks(v: Vector[ReplyKeyShape]): String =
    v.map(k => s"${k.name}:${k.jsonType}${k.arrayLength.fold("")(n => s"[$n]")}").mkString(",")

  private def opt(o: Option[Int]): String = o.fold("-")(_.toString)

  def render: String =
    (Vector(
      s"decision=$decision",
      s"jsonObject=$isJsonObject",
      s"keys=${ks(keys)}",
      s"missing=${missingKeys.mkString(",")}",
      s"unexpected=${unexpectedKeys.mkString(",")}"
    ) ++ claims.map(c =>
      s"claim[${c.index}] keys=${ks(c.keys)} missing=${c.missingKeys.mkString(",")} " +
        s"unexpected=${c.unexpectedKeys.mkString(",")} textChars=${opt(c.textChars)} " +
        s"evidenceIds=${opt(c.evidenceIdCount)} assertions=${opt(c.assertionCount)} " +
        s"assertionKeys=${c.assertionKeyTypes.mkString(",")} " +
        s"assertionMissing=${c.assertionMissingKeys.mkString(",")} " +
        s"assertionUnexpected=${c.assertionUnexpectedKeys.mkString(",")} " +
        s"badKinds=${c.badKindCount} badEvidenceIds=${c.badEvidenceIdCount}"
    ) ++ Vector(
      s"errorCodes=${errorCodes.mkString(",")}",
      s"errorPaths=${errorPaths.mkString(",")}",
      "note=content-rules-not-run"
    )).mkString("\n")
}

/** Diagnostic over the production synthesis decision: same parse, same strict codec, no values. */
object SynthesisReplyDiagnosis {

  val TopKeys: Vector[String] = Vector("claims")
  val ClaimKeys: Vector[String] = Vector("text", "evidenceIds", "assertions")
  val AssertionKeys: Vector[String] = Vector(
    "kind",
    "evidenceId",
    "subjectId",
    "objectId",
    "field",
    "value",
    "text",
    "windowId"
  )

  val MaxClaims = 20
  val MaxKeys = 30
  val MaxPaths = 20
  val MaxPathChars = 200
  private val MaxAssertionsScanned = 200

  private val Model = LlmModelRef("diagnostic", "v0", LlmProviderKind.Hosted)
  private val Identifier = "[A-Za-z_][A-Za-z0-9_]{0,39}".r
  private val Known: Set[String] = (TopKeys ++ ClaimKeys ++ AssertionKeys).toSet
  private val KindWires: Set[String] =
    ClaimCheckKind.values.toSet.map((k: ClaimCheckKind) =>
      k.wire
    ) - ClaimCheckKind.EvidenceExists.wire

  /** Diagnoses the raw reply text, assumed to be a completed (not truncated) reply. */
  def diagnose(replyText: String): SynthesisReplyDiagnosis = {
    val text = Option(replyText).getOrElse("")
    val completion = LlmCompletion(Model, text, LlmFinishReason.Completed, None, None, 0L)
    val parsed = StructuredOutput.parse[DraftAnswer](Model, completion)
    val obj: Option[Vector[(String, ujson.Value)]] =
      try ujson.read(text.trim).objOpt.map(_.value.toVector)
      catch { case NonFatal(_) => None }
    val fields = obj.getOrElse(Vector.empty)
    val names = fields.map(_._1)
    val claimValues: Vector[ujson.Value] =
      fields.find(_._1 == "claims").flatMap(_._2.arrOpt).map(_.toVector).getOrElse(Vector.empty)
    val claims = claimValues.take(MaxClaims).zipWithIndex.map((c, i) => claimShape(c, i))
    val (decision, codes, paths) = parsed match {
      case Right(_) => ("ACCEPTED_BY_SCHEMA", Vector.empty[String], Vector.empty[String])
      case Left(rej) if rej.reason.wire == "SCHEMA_VIOLATION" =>
        Json.decode[DraftAnswer](text.trim) match {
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
    SynthesisReplyDiagnosis(
      decision,
      obj.isDefined,
      fields.take(MaxKeys).map((k, v) => shape(k, v)),
      if (obj.isDefined) TopKeys.filterNot(names.contains) else Vector.empty,
      unexpected(names, TopKeys),
      claims,
      codes,
      paths
    )
  }

  private def safeName(k: String): String =
    if (Known.contains(k) || Identifier.matches(k)) k else "<non-identifier-key>"

  private def unexpected(names: Vector[String], expected: Vector[String]): Vector[String] =
    names.filterNot(expected.contains).map(safeName).distinct.take(MaxKeys)

  private def jsonType(v: ujson.Value): String = v match {
    case _: ujson.Str => "string"
    case _: ujson.Num => "number"
    case _: ujson.Bool => "boolean"
    case ujson.Null => "null"
    case _: ujson.Arr => "array"
    case _: ujson.Obj => "object"
  }

  private def shape(k: String, v: ujson.Value): ReplyKeyShape =
    ReplyKeyShape(safeName(k), jsonType(v), v.arrOpt.map(_.size))

  private def claimShape(c: ujson.Value, index: Int): ClaimShape = c.objOpt match {
    case None =>
      ClaimShape(
        index,
        Vector(ReplyKeyShape("<claim>", jsonType(c), c.arrOpt.map(_.size))),
        ClaimKeys,
        Vector.empty,
        None,
        None,
        None,
        Vector.empty,
        Vector.empty,
        Vector.empty,
        0,
        0
      )
    case Some(o) =>
      val fields = o.value.toVector
      val names = fields.map(_._1)
      val assertions: Vector[ujson.Value] =
        o.value.get("assertions").flatMap(_.arrOpt).map(_.toVector).getOrElse(Vector.empty)
      val aObjs = assertions.take(MaxAssertionsScanned).flatMap(_.objOpt).map(_.value.toVector)
      val aNames = aObjs.map(_.map(_._1))
      val aTypes = aObjs.flatMap(_.map((k, v) => s"${safeName(k)}:${jsonType(v)}")).distinct
      val kinds = aObjs.map(_.find(_._1 == "kind").map(_._2))
      val badKinds = kinds.count {
        case Some(ujson.Str(s)) => !KindWires.contains(s)
        case _ => true
      }
      def goodId(v: ujson.Value): Boolean =
        v.strOpt.exists(s => StableIds.isValid(IdKind.Evidence, s))
      val claimIds = o.value.get("evidenceIds").flatMap(_.arrOpt).map(_.toVector).toVector.flatten
      val badIds = claimIds.count(!goodId(_)) +
        aObjs.count(a => !a.find(_._1 == "evidenceId").exists(x => goodId(x._2)))
      ClaimShape(
        index,
        fields.take(MaxKeys).map((k, v) => shape(k, v)),
        ClaimKeys.filterNot(names.contains),
        unexpected(names, ClaimKeys),
        o.value.get("text").flatMap(_.strOpt).map(_.length),
        o.value.get("evidenceIds").flatMap(_.arrOpt).map(_.size),
        o.value.get("assertions").flatMap(_.arrOpt).map(_.size),
        aTypes.take(MaxKeys * 2),
        AssertionKeys.filter(k => aNames.exists(n => !n.contains(k))),
        aNames.flatMap(n => unexpected(n, AssertionKeys)).distinct.take(MaxKeys),
        badKinds,
        badIds
      )
  }

  private val Segment = """\.([^.\[\]]*)|\[([^\]]*)\]""".r

  /** Keeps `$`, known key names and numeric indexes; hides every other segment. */
  def scrubPath(raw: String): String = {
    val p0 = Option(raw).getOrElse("")
    val p = if (p0.startsWith("$")) p0.drop(1) else "." + p0
    val matches = Segment.findAllMatchIn(p).toVector
    if (p.length > 4 * MaxPathChars || matches.map(_.matched.length).sum != p.length) "<path>"
    else {
      val out = matches.map { m =>
        if (m.matched.startsWith(".")) {
          if (Known.contains(m.group(1))) "." + m.group(1) else ".<key>"
        } else if (m.group(2).matches("[0-9]{1,4}")) s"[${m.group(2)}]"
        else "[?]"
      }
      ("$" + out.mkString).take(MaxPathChars)
    }
  }
}
