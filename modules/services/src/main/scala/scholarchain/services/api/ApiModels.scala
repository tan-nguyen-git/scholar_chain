package scholarchain.services.api

import scholarchain.core.json.Codecs.given
import scholarchain.core.model.{
  AnswerResponse,
  ClaimAuditEntry,
  LlmCallRecord,
  Provenance,
  QueryPlan,
  ResearcherResolution,
  SourceRef
}
import upickle.default.{ReadWriter, macroRW}

// The JSON response contracts of the REST API (path version v1). Every body is written with
// upickle, the single JSON library. Core records (answers, plans, resolutions, provenance) are
// embedded in their own core wire form. No field holds a table name, an exception, hidden
// reasoning or the model's own claim text. One field holds an object-store URI on purpose: the
// evidence `textPointer` (the item's stored `textUri`, `s3://<logical bucket>/<key>`), because the
// spec's evidence API returns a "text pointer"; the job views never return the stored answer or
// audit pointers. Example bodies are in modules/services/src/test/resources/examples and are
// decoded by the contract tests.

/** Links a client follows; relative paths only, never a host. */
final case class Links(job: String, result: String, explain: String)
object Links {
  given ReadWriter[Links] = macroRW[Links]
  def of(queryId: String, jobId: String): Links =
    Links(s"/v1/jobs/$jobId", s"/v1/jobs/$jobId/result", s"/v1/explain/$queryId")
}

final case class EvidenceLink(evidenceId: String, href: String)
object EvidenceLink {
  given ReadWriter[EvidenceLink] = macroRW[EvidenceLink]
  def of(evidenceId: String): EvidenceLink = EvidenceLink(evidenceId, s"/v1/evidence/$evidenceId")
}

/**
 * Shown with every query result: identity confidence is UNCALIBRATED (er-researcher-v1 is untuned
 * and unvalidated), so no confidence in a body is a probability.
 */
final case class IdentityConfidenceNote(
    calibration: String,
    identityPolicyVersion: String,
    note: String
)
object IdentityConfidenceNote {
  given ReadWriter[IdentityConfidenceNote] = macroRW[IdentityConfidenceNote]
}

/** The typed error of a FAILED job, as stored (code from core, operator-safe message). */
final case class JobErrorView(code: String, message: String, retryable: Boolean)
object JobErrorView {
  given ReadWriter[JobErrorView] = macroRW[JobErrorView]
}

/** What a finished job recorded; the stored pointers themselves are not returned. */
final case class JobResultSummary(
    outcome: String,
    evidenceBundleId: Option[String],
    answerHash: Option[String],
    answerStored: Boolean,
    auditStored: Boolean
)
object JobResultSummary {
  given ReadWriter[JobResultSummary] = macroRW[JobResultSummary]
}

/**
 * `GET /v1/jobs/{jobId}`.
 *
 * @param state
 *   the state a client should act on: the recorded state, except that a non-terminal job past its
 *   deadline reads FAILED with error TIMED_OUT (core: a reader reports an overdue job as timed out)
 * @param recordedState
 *   the state as stored
 * @param stage
 *   the workflow stage the service recorded: QUERY_PLANNER when the workflow started, AUDIT when it
 *   finished (the workflow exposes no per-stage progress)
 */
final case class JobView(
    jobId: String,
    queryId: String,
    state: String,
    recordedState: String,
    stage: Option[String],
    createdAt: String,
    updatedAt: String,
    deadlineAt: String,
    completedAt: Option[String],
    overdue: Boolean,
    error: Option[JobErrorView],
    result: Option[JobResultSummary],
    links: Links
)
object JobView {
  given ReadWriter[JobView] = macroRW[JobView]
}

/** `202 Accepted` of `POST /v1/query`: the job reference. */
final case class AcceptedResponse(
    queryId: String,
    jobId: String,
    state: String,
    pollAfterMillis: Long,
    links: Links
)
object AcceptedResponse {
  given ReadWriter[AcceptedResponse] = macroRW[AcceptedResponse]
}

/**
 * The result of a finished, SUCCEEDED query: `200` of `POST /v1/query` (synchronous) and of
 * `GET /v1/jobs/{jobId}/result`.
 *
 * @param answer
 *   the verified answer (core `AnswerResponse`, with its claims, evidence IDs and provenance) when
 *   the outcome is ANSWERED; absent otherwise
 * @param evidence
 *   a link per evidence ID the answer cites or shows
 * @param abstentions
 *   for ABSTAINED_IDENTITY: every abstained name with its candidates, for a human to choose from
 *   (confidence UNCALIBRATED); never an automatic choice
 * @param abstentionsAvailable
 *   false when the outcome is ABSTAINED_IDENTITY but the stored candidates could not be read
 */
final case class QueryResponse(
    queryId: String,
    jobId: String,
    state: String,
    outcome: String,
    answer: Option[AnswerResponse],
    evidence: Vector[EvidenceLink],
    abstentions: Vector[ResearcherResolution],
    abstentionsAvailable: Boolean,
    identityConfidence: IdentityConfidenceNote,
    notes: Vector[String],
    links: Links
)
object QueryResponse {
  given ReadWriter[QueryResponse] = macroRW[QueryResponse]
}

/**
 * `GET /v1/evidence/{evidenceId}`: one evidence item from a persisted bundle.
 *
 * @param textPointer
 *   the item's stored text pointer (its `textUri`, an object-store URI of the logical text bucket),
 *   when it has one; this is the spec's "text pointer", not a public source URI
 * @param sourceUris
 *   public URIs of the item's source records, derived only where the record identifier has the core
 *   shape of a resolvable public identifier ([[SourceUri.of]]); a record without one (for example a
 *   snapshot-level `j09-export:<run>` reference) has none
 * @param supportingContent
 *   the item's stored excerpt, whole, when it is at most the configured size; otherwise absent and
 *   `supportingContentOmitted` is true (an excerpt is never cut)
 * @param sourceRecords
 *   the source records of the item's provenance
 * @param bundlesHoldingIt
 *   how many persisted bundles the index lists for this ID (bounded)
 */
final case class EvidenceResponse(
    evidenceId: String,
    evidenceType: String,
    anchorId: String,
    sourceVersion: String,
    ordinal: Option[Int],
    contentHash: String,
    score: Double,
    scoreMeaning: String,
    workIds: Vector[String],
    graphPath: Option[Vector[String]],
    textPointer: Option[String],
    sourceUris: Vector[SourceUri],
    supportingContent: Option[String],
    supportingContentOmitted: Boolean,
    sourceRecords: Vector[SourceRef],
    provenance: Provenance,
    bundleId: String,
    queryId: String,
    bundlesHoldingIt: Int,
    bundlesTruncated: Boolean
)
object EvidenceResponse {
  given ReadWriter[EvidenceResponse] = macroRW[EvidenceResponse]
}

/** The public URI of one source record (review finding L3). */
final case class SourceUri(source: String, recordId: String, uri: String)

object SourceUri {
  given ReadWriter[SourceUri] = macroRW[SourceUri]

  private def https(host: String, path: String): Option[String] =
    scala.util.Try(new java.net.URI("https", host, path, null).toASCIIString).toOption

  /**
   * The public URI of a source record, ONLY when its record identifier has the core shape of an
   * identifier with a public resolver: a DBLP key (`https://dblp.org/rec/<key>`), a normalized DOI
   * from Crossref (`https://doi.org/<doi>`), an arXiv identifier (`https://arxiv.org/abs/<id>`) or
   * an ORCID iD with a valid check digit (`https://orcid.org/<id>`). Anything else, including
   * snapshot-level references, gets none; nothing is guessed. Characters a URI path may not hold
   * are percent-encoded.
   */
  def of(r: SourceRef): Option[SourceUri] = {
    import scholarchain.core.ids.StableIds
    import scholarchain.core.model.SourceType
    val id = Option(r.recordId).getOrElse("")
    val uri = Option(r.source).flatMap {
      case SourceType.Dblp if StableIds.DblpKey.matches(id) => https("dblp.org", s"/rec/$id")
      case SourceType.Crossref if StableIds.NormalizedDoi.matches(id) =>
        https("doi.org", s"/$id")
      case SourceType.Arxiv if StableIds.ArxivNew.matches(id) || StableIds.ArxivOld.matches(id) =>
        https("arxiv.org", s"/abs/$id")
      case SourceType.Orcid if StableIds.isValidOrcid(id) => https("orcid.org", s"/$id")
      case _ => None
    }
    uri.map(u => SourceUri(r.source.wire, id, u))
  }
}

/** `GET /v1/graph/nodes/{nodeId}`: the node row of the reviewed `NODE_BY_ID` template. */
final case class GraphNodeResponse(
    nodeId: String,
    nodeType: String,
    properties: Map[String, String],
    neighbors: String
)
object GraphNodeResponse {
  given ReadWriter[GraphNodeResponse] = macroRW[GraphNodeResponse]
}

final case class NeighborView(
    nodeId: String,
    edgeType: String,
    edgeId: Option[String],
    jointPublicationCount: Option[Long],
    firstCollaborationYear: Option[Long],
    lastCollaborationYear: Option[Long]
)
object NeighborView {
  given ReadWriter[NeighborView] = macroRW[NeighborView]
}

/**
 * `GET /v1/graph/nodes/{nodeId}/neighbors`: one page of a bounded neighbourhood.
 *
 * @param scanTruncated
 *   true when the one bounded read the page is cut from hit its row bound: later neighbours exist
 *   but cannot be paged to
 */
final case class NeighborsResponse(
    nodeId: String,
    windowId: String,
    depth: Int,
    edgeTypes: Vector[String],
    limit: Int,
    items: Vector[NeighborView],
    nextCursor: Option[String],
    scanTruncated: Boolean
)
object NeighborsResponse {
  given ReadWriter[NeighborsResponse] = macroRW[NeighborsResponse]
}

final case class ScoreComponent(evidenceId: String, evidenceType: String, score: Double)
object ScoreComponent {
  given ReadWriter[ScoreComponent] = macroRW[ScoreComponent]
}

final case class ExplainCounters(
    llmCalls: Int,
    inputTokens: Option[Long],
    outputTokens: Option[Long],
    evidenceItems: Int,
    resolvedResearchers: Int,
    unresolvedNames: Int,
    graphRuns: Int,
    claims: Int,
    shownClaims: Int
)
object ExplainCounters {
  given ReadWriter[ExplainCounters] = macroRW[ExplainCounters]
}

/**
 * `GET /v1/explain/{queryId}`: what the persisted QueryAudit (version 2) records, and nothing else.
 * No hidden reasoning and no model text exist in it, so none is returned; the per-claim entries are
 * hashes, statuses and the action shown, as recorded when the query ran (no re-verification).
 */
final case class ExplainResponse(
    queryId: String,
    outcome: String,
    startedAt: String,
    completedAt: String,
    latencyMillis: Long,
    plan: Option[QueryPlan],
    stagesExecuted: Vector[String],
    stageLatencyMillis: Map[String, Long],
    promptVersions: Map[String, String],
    modelVersions: Map[String, String],
    metricVersions: Map[String, String],
    resolvedResearcherIds: Vector[String],
    evidenceBundleId: Option[String],
    evidenceIds: Vector[String],
    scoreComponents: Vector[ScoreComponent],
    scoreComponentsAvailable: Boolean,
    graphRunIds: Vector[String],
    counters: ExplainCounters,
    verifierVersion: Option[String],
    verificationCounts: Map[String, Long],
    claims: Vector[ClaimAuditEntry],
    llmCalls: Vector[LlmCallRecord],
    answerHash: Option[String],
    provenance: Provenance,
    notes: Vector[String]
)
object ExplainResponse {
  given ReadWriter[ExplainResponse] = macroRW[ExplainResponse]
}

/** `GET /healthz`: liveness of this process only. */
final case class HealthResponse(status: String)
object HealthResponse {
  given ReadWriter[HealthResponse] = macroRW[HealthResponse]
}

/** One readiness check: a downstream name, its probe result and its breaker state. */
final case class ReadinessCheck(name: String, status: String, breaker: String)
object ReadinessCheck {
  given ReadWriter[ReadinessCheck] = macroRW[ReadinessCheck]
}

/** `GET /readyz` when ready (`200`). */
final case class ReadinessResponse(status: String, checks: Vector[ReadinessCheck])
object ReadinessResponse {
  given ReadWriter[ReadinessResponse] = macroRW[ReadinessResponse]
}

/** `GET /readyz` when not ready (`503`): the typed error fields plus the checks. */
final case class ReadinessFailure(
    code: String,
    message: String,
    requestId: String,
    traceId: String,
    retryable: Boolean,
    checks: Vector[ReadinessCheck]
)
object ReadinessFailure {
  given ReadWriter[ReadinessFailure] = macroRW[ReadinessFailure]
}
