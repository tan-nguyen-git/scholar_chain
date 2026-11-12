package scholarchain.core

import java.nio.charset.StandardCharsets.UTF_8

import scholarchain.core.json.Json
import scholarchain.core.validation.{ErrorCode, Validated}
import upickle.default.ReadWriter

/**
 * One frozen wire example: a fixture value and the golden file it must serialize to exactly. The
 * golden lives under `golden/v<version>/`, where `version` is the current schema version of the
 * record's family.
 */
final class WireCase[A](
    val name: String,
    val value: A,
    val hasProvenance: Boolean,
    val version: Int = 1
)(using
    ReadWriter[A]
) {
  def golden: String = TestSupport.golden(name, version)
  def encodePretty: Either[String, String] = Json.encodePretty(value).left.map(_.message)
  def encode: Either[String, String] = Json.encode(value).left.map(_.message)
  def decode(json: String): Either[Json.DecodeError, A] = Json.decode[A](json)
  def decodeCodes(json: String): Set[ErrorCode] = decode(json).fold(_.codes, _ => Set.empty)
}

object TestSupport {
  import Fixtures.*

  /** Every record family, with the golden file name under `golden/v1/`. */
  val wireCases: Vector[WireCase[?]] = Vector(
    WireCase("Provenance", prov, hasProvenance = false),
    WireCase("WorkRecord", work, hasProvenance = true),
    WireCase("AuthorMention", mention1, hasProvenance = true),
    WireCase("CanonicalResearcher", researcher, hasProvenance = true),
    WireCase("AuthorshipRecord", authorship, hasProvenance = true),
    WireCase("PublicationTeam", team, hasProvenance = true),
    WireCase("CoauthorPairCandidate", pairCandidate, hasProvenance = true),
    WireCase("RejectedRecord", rejected, hasProvenance = true),
    WireCase("ExactIdentifierIndexEntry", indexEntry, hasProvenance = true),
    WireCase("ExactIdentifierMatch", exactMatch, hasProvenance = true),
    WireCase("ExactIdentifierConflict", exactConflict, hasProvenance = true),
    WireCase("ExportManifest", exportManifest, hasProvenance = true),
    WireCase("MatchCandidate", candidate, hasProvenance = true),
    WireCase("OversizeBlock", oversize, hasProvenance = true),
    WireCase("MatchPolicy", policy, hasProvenance = true),
    WireCase("ReviewItem", reviewItem, hasProvenance = true),
    WireCase("GoldLabel", goldLabel, hasProvenance = true),
    WireCase("AdjudicationRequest", adjudicationRequest, hasProvenance = true),
    WireCase("AdjudicationModelOutput", modelOutput, hasProvenance = false),
    WireCase("AdjudicationResponse", adjudicationResponse, hasProvenance = true),
    WireCase("CoauthorEdge", edge, hasProvenance = true),
    WireCase("ResearcherMetrics", metrics, hasProvenance = true),
    WireCase("Venue", venue, hasProvenance = true),
    WireCase("Institution", institution, hasProvenance = true),
    WireCase("Topic", topic, hasProvenance = true),
    WireCase("MatchDecision", decision, hasProvenance = true),
    WireCase("GraphNode", node, hasProvenance = true),
    WireCase("GraphEdge", graphEdge, hasProvenance = true),
    WireCase("EvidenceItem-text", textEvidence, hasProvenance = true),
    WireCase("EvidenceItem-path", pathEvidence, hasProvenance = true),
    WireCase("EvidenceBundle", bundle, hasProvenance = true),
    WireCase("QueryPlan", plan, hasProvenance = true),
    WireCase("AnswerClaim", claim1, hasProvenance = true),
    WireCase("AnswerResponse", answer, hasProvenance = true),
    WireCase("RunManifest", manifest, hasProvenance = false),
    WireCase("AuthorshipRecord-self", authorshipSelf, hasProvenance = true),
    WireCase("ClusterAssignment-self", selfAssignment, hasProvenance = true),
    WireCase("ClusterAssignment-member", memberAssignment, hasProvenance = true),
    WireCase("ConnectedComponent", component, hasProvenance = true),
    WireCase("ComponentSummary", componentSummary, hasProvenance = true),
    WireCase("CommunityMembership", communityMembership, hasProvenance = true),
    WireCase("CommunitySummary", communitySummary, hasProvenance = true),
    WireCase("CrossCommunityEdge", crossCommunityEdge, hasProvenance = true),
    WireCase("BridgeMeasure", bridgeMeasure, hasProvenance = true),
    WireCase("KCoreSummary", kCoreSummary, hasProvenance = true),
    WireCase("PathEvidence", coauthorPath, hasProvenance = true),
    WireCase("PathLengthEstimate", pathLengthEstimate, hasProvenance = true),
    WireCase("SemanticSummary", semanticSummary, hasProvenance = true),
    WireCase("WindowDelta", windowDelta, hasProvenance = true),
    WireCase("WindowDelta-departure", windowDeltaDeparture, hasProvenance = true),
    WireCase("WindowPairSummary", windowPairSummary, hasProvenance = true),
    WireCase("SparkRunManifest", sparkManifest, hasProvenance = true),
    WireCase("NeptuneLoadManifest", neptuneManifest, hasProvenance = true),
    WireCase("DynamoDbLoadManifest", dynamoManifest, hasProvenance = true),
    WireCase("S3VectorsLoadManifest", vectorsManifest, hasProvenance = true),
    WireCase("S3LoadManifest", s3Manifest, hasProvenance = true),
    WireCase("RunLedger", runLedger, hasProvenance = true),
    WireCase("EntityLinkCache", entityLinkCache, hasProvenance = true),
    WireCase("QuerySession", querySession, hasProvenance = true),
    WireCase("ArtifactRegistry", artifactRegistry, hasProvenance = true),
    WireCase("VectorRecord", vectorRecord, hasProvenance = true),
    WireCase("VectorIndexSpec", vectorIndexSpec, hasProvenance = true),
    WireCase("LoadReport", loadReport, hasProvenance = true),
    WireCase("EmbeddingModelVersion", embeddingModel, hasProvenance = true),
    WireCase("EmbeddingWorkItem", embeddingItem, hasProvenance = true),
    WireCase("EmbeddingResult", embeddingResult, hasProvenance = true),
    WireCase("EmbeddingDeadLetter", embeddingDeadLetter, hasProvenance = true),
    WireCase("EmbeddingBatchManifest", embeddingBatch, hasProvenance = true),
    WireCase("EmbeddingBatchOutcome", embeddingOutcome, hasProvenance = true),
    WireCase("SemanticContext", semanticContext, hasProvenance = true),
    WireCase("PromptVersionRecord", plannerPrompt, hasProvenance = false),
    WireCase("ResearcherResolution-ambiguous", resolutionAmbiguous, hasProvenance = true),
    WireCase("ResearcherResolution-resolved", resolutionResolved, hasProvenance = true),
    WireCase("VerificationReport", verificationReport, hasProvenance = true, version = 2),
    WireCase("QueryAudit", queryAudit, hasProvenance = true, version = 2),
    WireCase("QueryJob", queryJob, hasProvenance = true),
    WireCase("QueryJob-failed", queryJobFailed, hasProvenance = true),
    WireCase("IdempotencyRecord", idempotencyRecord, hasProvenance = true),
    WireCase("EvidenceIndex", evidenceIndexEntry, hasProvenance = true)
  )

  /**
   * The schema families whose current version is above 1, with that version. Every other family is
   * at version 1. A bump is a deliberate contract change, so it must be listed here.
   */
  val bumpedFamilies: Map[String, Int] = Map("VerificationReport" -> 2, "QueryAudit" -> 2)

  /**
   * Golden files of superseded versions, kept to prove that the old wire form is now refused:
   * (golden name, superseded version).
   */
  val retiredGoldens: Vector[(String, Int)] = Vector("VerificationReport" -> 1, "QueryAudit" -> 1)

  /** Reads `golden/v<version>/<name>.json` from the test classpath, without its final newline. */
  def golden(name: String, version: Int = 1): String = {
    val in = getClass.getResourceAsStream(s"/golden/v$version/$name.json")
    require(in != null, s"golden file missing: golden/v$version/$name.json")
    try new String(in.readAllBytes(), UTF_8).stripSuffix("\n")
    finally in.close()
  }

  private def segments(path: String): Vector[String] = path.split('.').toVector

  private def parent(root: ujson.Value, segs: Vector[String]): ujson.Value =
    segs.foldLeft(root)((v, s) => if (s.forall(_.isDigit)) v(s.toInt) else v(s))

  /** Sets the value at a dotted path (array indices as numbers) and returns compact JSON. */
  def set(json: String, path: String, value: ujson.Value): String = {
    val root = ujson.read(json)
    val segs = segments(path)
    val p = parent(root, segs.init)
    if (segs.last.forall(_.isDigit)) p.arr(segs.last.toInt) = value else p.obj(segs.last) = value
    ujson.write(root)
  }

  /** Removes the key at a dotted path and returns compact JSON. */
  def without(json: String, path: String): String = {
    val root = ujson.read(json)
    val segs = segments(path)
    val removed = parent(root, segs.init).obj.remove(segs.last)
    require(removed.isDefined, s"no key at $path")
    ujson.write(root)
  }

  /** Inserts raw JSON text as the value at a top-level key (for numbers ujson would normalize). */
  def setRaw(json: String, key: String, rawValue: String): String = {
    val marker = "\"__raw_marker__\""
    set(json, key, ujson.Str("__raw_marker__")).replace(marker, rawValue)
  }

  def codes[A](r: Validated[A]): Set[ErrorCode] = r.fold(_.codes, _ => Set.empty)
}
