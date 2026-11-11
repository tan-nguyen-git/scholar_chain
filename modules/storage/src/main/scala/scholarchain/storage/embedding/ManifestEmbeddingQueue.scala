package scholarchain.storage.embedding

import scala.collection.mutable

import scholarchain.core.ids.StableIds
import scholarchain.core.model.{
  DeadLetterReason,
  EmbeddingBatchManifest,
  EmbeddingBatchOutcome,
  EmbeddingDeadLetter,
  IdempotencyOutcome
}
import scholarchain.core.ports.{BatchSubmission, EmbeddingQueuePort, StorageError, StorageResult}
import scholarchain.core.validation.Validation

/**
 * The manifest-driven batch queue of human decision 4, as a local, in-memory implementation of
 * [[EmbeddingQueuePort]]. No SQS, no network. The batch IS its [[EmbeddingBatchManifest]]; the
 * queue holds manifests, leases them one at a time, and records outcomes and dead letters.
 *
 * IDEMPOTENT SUBMIT. A submission is keyed on the batch id. Submitting the same batch twice is
 * UNCHANGED and adds nothing, whether the round is still open or finished, EXCEPT after a round of
 * that batch id ended with RETRIES_EXHAUSTED dead letters: then the same logical batch may be
 * submitted again as a fresh round (see `exhaustedEpoch`), so the exhausted items are not lost. A
 * different manifest under a known round key is CONFLICT and is not stored.
 *
 * RETRY ROUNDS. The core batch id covers the work item ids, and a work item id does NOT cover its
 * `attempt` count (so that a retry is the same item). A batch of retried items therefore has the
 * SAME batch id as the batch they failed in. The queue distinguishes the rounds by a round key, the
 * batch id plus a digest of the items' attempt counts, so a retry round is accepted while a
 * repeated identical submission is still UNCHANGED. Only one un-acknowledged round of a batch id
 * may exist at a time; a second one is a [[StorageError.ConditionFailed]]. This is reported to
 * domain-engineer as a contract observation (`RISKS` of the step d report).
 *
 * NO DELETE, NO PURGE. A batch is never removed. [[releaseLease]] returns a leased batch to pending
 * (a crashed worker), which loses nothing. State is in memory and ends with the process; the dead
 * letters are retained for the life of the queue and are the audit trail of refused content.
 */
final class ManifestEmbeddingQueue extends EmbeddingQueuePort {

  private enum Status { case Pending, Leased, Acknowledged }

  private final class Round(val key: String, val manifest: EmbeddingBatchManifest) {
    var status: Status = Status.Pending
    var outcome: Option[EmbeddingBatchOutcome] = None
  }

  private val rounds = mutable.ArrayBuffer.empty[Round]
  private val letters = mutable.ArrayBuffer.empty[EmbeddingDeadLetter]
  private val letterIds = mutable.HashSet.empty[String]

  /**
   * The number of rounds of this batch id that were acknowledged with at least one
   * RETRIES_EXHAUSTED dead letter. It is part of the round key from 1 upwards: after a round
   * exhausted its retries, resubmitting the same logical batch is a FRESH round (new key), not an
   * UNCHANGED replay, because nothing was stored for the exhausted items. While no round has
   * exhausted (epoch 0) the key is unchanged, so identical, still-open or successfully completed
   * rounds stay idempotent. Resubmitting an identical batch twice within one epoch is UNCHANGED.
   */
  private def exhaustedEpoch(batchId: String): Int =
    rounds.count(r =>
      r.manifest.batchId == batchId &&
        r.outcome.exists(_.deadLetters.exists(_.reason == DeadLetterReason.RetriesExhausted))
    )

  private def roundKey(batch: EmbeddingBatchManifest): String = {
    val attempts = batch.items.map(i => s"${i.workItemId}:${i.attempt}").mkString("|")
    val base = batch.batchId + "@" + StableIds.sha256Hex(attempts.getBytes("UTF-8")).take(16)
    val epoch = exhaustedEpoch(batch.batchId)
    if (epoch == 0) base else s"$base#$epoch"
  }

  def submit(batch: EmbeddingBatchManifest): StorageResult[BatchSubmission] = synchronized {
    if (batch == null)
      Left(StorageError.invalidRequest("embedding-queue", "the batch is missing"))
    else
      Validation
        .validate(batch)
        .left
        .map(e =>
          StorageError.invalidRequest(
            "embedding-queue",
            s"the batch violates its contract: ${e.message}"
          )
        )
        .flatMap { valid =>
          val key = roundKey(valid)
          val count = valid.items.size.toLong
          rounds.find(_.key == key) match {
            case Some(found) if found.manifest.items == valid.items =>
              Right(BatchSubmission(valid.batchId, IdempotencyOutcome.Unchanged, count))
            case Some(_) =>
              Right(BatchSubmission(valid.batchId, IdempotencyOutcome.Conflict, count))
            case None =>
              if (rounds.exists(r => r.manifest.batchId == valid.batchId && !isDone(r)))
                Left(
                  StorageError.conditionFailed(
                    "embedding-queue",
                    s"batch ${valid.batchId} has a round that is not acknowledged yet"
                  )
                )
              else {
                rounds += new Round(key, valid)
                Right(BatchSubmission(valid.batchId, IdempotencyOutcome.Inserted, count))
              }
          }
        }
  }

  private def isDone(r: Round): Boolean = r.status == Status.Acknowledged

  def next(): StorageResult[Option[EmbeddingBatchManifest]] = synchronized {
    Right(rounds.find(_.status == Status.Pending).map { r =>
      r.status = Status.Leased
      r.manifest
    })
  }

  def acknowledge(outcome: EmbeddingBatchOutcome): StorageResult[Unit] = synchronized {
    if (outcome == null)
      Left(StorageError.invalidRequest("embedding-queue", "the outcome is missing"))
    else
      rounds.find(r => r.manifest.batchId == outcome.batchId && r.status == Status.Leased) match {
        case None =>
          Left(
            StorageError.conditionFailed(
              "embedding-queue",
              s"batch ${outcome.batchId} is not leased: it was never taken, or is already acknowledged"
            )
          )
        case Some(round) =>
          EmbeddingBatchOutcome.reconcile(round.manifest, outcome) match {
            case Left(errors) =>
              Left(
                StorageError.invalidRequest(
                  "embedding-queue",
                  s"the outcome does not reconcile with its batch: ${errors.message}"
                )
              )
            case Right(valid) =>
              round.status = Status.Acknowledged
              round.outcome = Some(valid)
              valid.deadLetters.foreach(addLetter)
              Right(())
          }
      }
  }

  def pendingBatches(): StorageResult[Long] = synchronized {
    Right(rounds.count(r => !isDone(r)).toLong)
  }

  def deadLetters(): StorageResult[Vector[EmbeddingDeadLetter]] = synchronized {
    Right(letters.toVector)
  }

  // ---- beyond the port ---------------------------------------------------------------------------

  /**
   * Retains a dead letter for content refused BEFORE it reached a batch (an unreadable row, a text
   * that failed its hash). A repeated letter (same dead-letter id) is kept once.
   */
  def recordDeadLetter(letter: EmbeddingDeadLetter): StorageResult[Unit] = synchronized {
    if (letter == null)
      Left(StorageError.invalidRequest("embedding-queue", "the dead letter is missing"))
    else
      Validation
        .validate(letter)
        .left
        .map(e =>
          StorageError.invalidRequest(
            "embedding-queue",
            s"the dead letter violates its contract: ${e.message}"
          )
        )
        .map(addLetter)
  }

  /** Returns a leased batch to pending; for a worker that stopped before it acknowledged. */
  def releaseLease(batchId: String): StorageResult[Unit] = synchronized {
    rounds.find(r => r.manifest.batchId == batchId && r.status == Status.Leased) match {
      case Some(r) =>
        r.status = Status.Pending
        Right(())
      case None =>
        Left(StorageError.notFound("embedding-queue", s"batch $batchId is not leased"))
    }
  }

  /** Batches taken and not yet acknowledged. */
  def leasedBatches: Long = synchronized(rounds.count(_.status == Status.Leased).toLong)

  /** Rounds ever submitted, acknowledged or not. */
  def roundCount: Int = synchronized(rounds.size)

  /** The outcomes recorded so far, in acknowledgement order of submission. */
  def outcomes: Vector[EmbeddingBatchOutcome] = synchronized {
    rounds.toVector.flatMap(_.outcome)
  }

  private def addLetter(letter: EmbeddingDeadLetter): Unit =
    if (letterIds.add(letter.deadLetterId)) letters += letter
}
