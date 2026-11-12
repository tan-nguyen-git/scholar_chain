package scholarchain.services.app

import scholarchain.core.ids.IdKind
import scholarchain.core.model.{AgentRole, QueryAudit}
import scholarchain.core.ports.EvidenceBundleStore
import scholarchain.services.api.*

/**
 * The Explain and audit API: the persisted QueryAudit (version 2) of one query, read from the audit
 * object (`query-audit/v1/<queryId>.json`), and the retrieval scores of its persisted bundle.
 *
 * It returns ONLY what was persisted when the query ran. The audit holds no hidden reasoning and no
 * model text (no model output field carries any; claims are hashes), so none is returned. The
 * per-claim entries are the status, the action actually shown and the hashes the verifier recorded;
 * nothing is re-verified here.
 */
final class ExplainService(results: ResultStore, bundles: EvidenceBundleStore) {
  import ExplainService.*

  def explain(queryId: String): Either[ApiError, ExplainResponse] =
    if (!IdKind.Query.isValid(queryId))
      Left(ApiError(ApiErrorCode.InvalidId, "the query ID is not well formed"))
    else
      results.loadAudit(queryId).left.map(QueryService.loadError).flatMap {
        case None =>
          Left(ApiError(ApiErrorCode.QueryNotFound, "no persisted audit has this query ID"))
        case Some(audit) => Right(view(audit))
      }

  private def view(a: QueryAudit): ExplainResponse = {
    val bundle = a.evidenceBundleId.map(id => bundles.byBundleId(id))
    val (scores, available) = bundle match {
      case None => (Vector.empty, true)
      case Some(Right(Some(b))) if b.queryId == a.queryId =>
        (b.items.map(i => ScoreComponent(i.evidenceId, i.evidenceType.wire, i.score)), true)
      case Some(_) => (Vector.empty, false)
    }
    val stages =
      AgentRole.values.toVector.map(_.wire).filter(a.stageLatencyMillis.contains) ++
        a.stageLatencyMillis.keys.toVector.sorted.filterNot(k =>
          AgentRole.values.exists(_.wire == k)
        )
    ExplainResponse(
      a.queryId,
      a.outcome.wire,
      a.startedAt,
      a.completedAt,
      a.latencyMillis,
      a.plan,
      stages,
      a.stageLatencyMillis,
      a.promptVersions,
      a.modelVersions,
      a.metricVersions,
      a.resolvedResearcherIds,
      a.evidenceBundleId,
      a.evidenceIds,
      scores,
      available,
      a.graphRunIds,
      ExplainCounters(
        a.llmCalls.size,
        a.totalInputTokens,
        a.totalOutputTokens,
        a.evidenceIds.size,
        a.resolvedResearcherIds.size,
        a.unresolvedNameCount,
        a.graphRunIds.size,
        a.claims.size,
        a.claims.count(c => c.action != null && c.action.shown)
      ),
      a.verifierVersion,
      a.verificationCounts,
      a.claims,
      a.llmCalls,
      a.answerHash,
      a.provenance,
      Notes ++ (if (available) Vector.empty else Vector(ScoresUnavailableNote))
    )
  }
}

object ExplainService {

  /** Review finding L1: explain reports the audit, never the job's state. */
  val AuditNotJobNote: String =
    "This reports the persisted audit of the query, not the state of its job: a job can have " +
      "FAILED (for example TIMED_OUT) although its audit records an outcome; the job and its " +
      "result route are authoritative for the result."

  val Notes: Vector[String] = Vector(
    AuditNotJobNote,
    "No hidden reasoning and no model text is stored for a query, so none is returned.",
    "Per-claim entries are the status, the action shown and the hashes recorded when the query " +
      "ran; this endpoint does not re-verify claims.",
    "Identity confidence is UNCALIBRATED; no confidence is a probability."
  )
  val ScoresUnavailableNote: String =
    "The persisted evidence bundle could not be read, so no score components are shown."
}
