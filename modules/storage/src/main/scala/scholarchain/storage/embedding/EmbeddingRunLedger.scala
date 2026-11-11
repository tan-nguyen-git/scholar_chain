package scholarchain.storage.embedding

import scholarchain.core.model.{
  DeadLetterReason,
  EmbeddingBatchOutcome,
  EmbeddingDeadLetter,
  EmbeddingLedgerCounters,
  IdempotencyOutcome,
  Provenance,
  RunLedger,
  RunLedgerStatus
}
import scholarchain.core.ports.{RunLedgerStore, StorageError, StorageResult, WriteCondition}
import scholarchain.core.validation.Validation

/**
 * Failures and retries of an embedding run, recorded as counters in the UNCHANGED [[RunLedger]].
 *
 * The counter names are [[EmbeddingLedgerCounters]]. A stage that failed has status FAILED and a
 * `rejectedCount` equal to its dead letters; the reason of each failure is in its
 * [[scholarchain.core.model.EmbeddingDeadLetter]], not in the ledger (core decision, decision 18).
 *
 * STATUS RULE ([[statusOf]]). A run is FAILED when it has any dead letter whose reason is not an
 * INPUT REFUSAL (input refusals are MALFORMED_CONTENT, EMPTY_TEXT, OVERSIZE_TEXT,
 * CONTENT_HASH_MISMATCH, UNKNOWN_INDEX and KEY_CONFLICT: the content is refused, the run did its
 * job), that is RETRIES_EXHAUSTED, NON_RETRYABLE_FAILURE, DIMENSION_MISMATCH, NON_FINITE_EMBEDDING
 * or a store failure; or when an item that was submitted is still neither embedded nor skipped nor
 * refused (the driver passes that as `unembedded`). Otherwise it is SUCCEEDED.
 *
 * ITEMS_SUBMITTED counts each distinct work item ONCE across all retry rounds of the run
 * ([[aggregate]]); the other counters add up the rounds (ITEMS_RETRIED is the number of retry
 * decisions, so one item retried twice counts twice there).
 *
 * RERUNS. The ledger row of a run id is first written at revision 1. Whether a later attempt may
 * supersede it depends on its status:
 *   - A SUCCEEDED row is IMMUTABLE: any later write for that run id is UNCHANGED, so its counters
 *     are those of the attempt that succeeded, not of the latest attempt.
 *   - A FAILED row is replaced (optimistic revision rule) by a later attempt's row, so it shows the
 *     LATEST attempt's counters, with two protections: a rerun with identical status and counters
 *     is UNCHANGED, and a FAILED rerun that did no work at all (every counter zero and no
 *     rejections, for example its submissions were all UNCHANGED) never overwrites the FAILED row
 *     that holds the real counters. A FAILED row becomes SUCCEEDED only when the driver reports no
 *     failure letter and no unembedded item. The vector state is the same either way.
 */
object EmbeddingRunLedger {

  /** The stage id of the vector-population stage. */
  val StageId = "storage.embed-vectors"

  /** The reasons that refuse the INPUT: the content cannot be embedded, however often it is run. */
  val InputRefusals: Set[DeadLetterReason] = Set(
    DeadLetterReason.MalformedContent,
    DeadLetterReason.EmptyText,
    DeadLetterReason.OversizeText,
    DeadLetterReason.ContentHashMismatch,
    DeadLetterReason.UnknownIndex,
    DeadLetterReason.KeyConflict
  )

  def isInputRefusal(reason: DeadLetterReason): Boolean = InputRefusals.contains(reason)

  /** The run status by the rule in the class comment. */
  def statusOf(letters: Seq[EmbeddingDeadLetter], unembedded: Int): RunLedgerStatus =
    if (unembedded > 0 || letters.exists(l => !isInputRefusal(l.reason))) RunLedgerStatus.Failed
    else RunLedgerStatus.Succeeded

  /**
   * The counters of several rounds added up, every counter name present, except ITEMS_SUBMITTED,
   * which counts each distinct work item once however many rounds it went through.
   */
  def aggregate(outcomes: Seq[EmbeddingBatchOutcome]): Map[String, Long] = {
    val summed = EmbeddingLedgerCounters.All.map { name =>
      name -> outcomes.map(_.counters.getOrElse(name, 0L)).sum
    }.toMap
    val distinct = outcomes.flatMap { o =>
      o.results.map(_.workItemId) ++ o.retries.map(_.workItemId) ++
        o.deadLetters.flatMap(_.workItemId)
    }.toSet
    summed.updated(EmbeddingLedgerCounters.ItemsSubmitted, distinct.size.toLong)
  }

  def build(
      runId: String,
      status: RunLedgerStatus,
      startedAt: String,
      finishedAt: String,
      counters: Map[String, Long],
      rejectedCount: Long,
      revision: Long,
      provenance: Provenance
  ): scholarchain.core.validation.Validated[RunLedger] =
    Validation.validate(
      RunLedger(
        RunLedger.family.current,
        runId,
        StageId,
        status,
        startedAt,
        if (status.terminal) Some(finishedAt) else None,
        counters,
        rejectedCount,
        revision,
        provenance
      )
    )

  /** Writes the ledger row of one run, by the rule in the class comment. */
  def record(
      store: RunLedgerStore,
      runId: String,
      status: RunLedgerStatus,
      startedAt: String,
      finishedAt: String,
      counters: Map[String, Long],
      rejectedCount: Long,
      provenance: Provenance
  ): StorageResult[IdempotencyOutcome] =
    store.stage(runId, StageId).flatMap {
      case None =>
        write(
          build(runId, status, startedAt, finishedAt, counters, rejectedCount, 1L, provenance),
          WriteCondition.IfAbsent
        )(store)
      case Some(existing) if existing.status == RunLedgerStatus.Succeeded =>
        Right(IdempotencyOutcome.Unchanged)
      case Some(existing)
          if existing.status == RunLedgerStatus.Failed && status == RunLedgerStatus.Failed &&
            rejectedCount == 0L && counters.values.forall(_ == 0L) =>
        Right(IdempotencyOutcome.Unchanged)
      case Some(existing)
          if existing.counters == counters && existing.status == status &&
            existing.rejectedCount == rejectedCount =>
        Right(IdempotencyOutcome.Unchanged)
      case Some(existing) =>
        write(
          build(
            runId,
            status,
            existing.startedAt,
            finishedAt,
            counters,
            rejectedCount,
            existing.revision + 1,
            provenance
          ),
          WriteCondition.IfRevisionMatches(existing.revision)
        )(store)
    }

  private def write(
      ledger: scholarchain.core.validation.Validated[RunLedger],
      condition: WriteCondition
  )(store: RunLedgerStore): StorageResult[IdempotencyOutcome] =
    ledger match {
      case Left(e) =>
        Left(StorageError.invalidRequest(StageId, s"the ledger row is invalid: ${e.message}"))
      case Right(row) => store.write(row, condition).map(_.outcome)
    }
}
