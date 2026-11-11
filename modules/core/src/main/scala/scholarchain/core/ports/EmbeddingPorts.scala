package scholarchain.core.ports

import scholarchain.core.model.{
  EmbeddingBatchManifest,
  EmbeddingBatchOutcome,
  EmbeddingDeadLetter,
  EmbeddingModelVersion,
  IdempotencyOutcome,
  SafeText
}
import scholarchain.core.validation.Validator
import scholarchain.core.validation.Rules.*

// The embedding ports (Phase 8). Same three rules as the storage ports: synchronous and explicit,
// logical names only, no destructive operation. No model is called by core: the local deterministic
// test embedder (human decision 1) is implemented by rag-engineer behind [[EmbeddingPort]], and a
// hosted model is a later, separate implementation of the same trait. rag reaches the queue only
// through [[EmbeddingQueuePort]], and storage implements it.

/**
 * One embedding failure. `retryable` follows the same meaning as [[StorageErrorKind.retryable]]:
 * true when the same call may succeed later. The detail is sanitized ([[SafeText]]), so it holds no
 * endpoint, ARN or access material.
 */
final case class EmbeddingError(retryable: Boolean, detail: String) {
  def render: String = s"[${if (retryable) "RETRYABLE" else "FINAL"}] $detail"
}

object EmbeddingError {

  /** Builds an error with a sanitized detail. */
  def of(retryable: Boolean, detail: String): EmbeddingError =
    EmbeddingError(retryable, SafeText.sanitize(detail))

  given Validator[EmbeddingError] = Validator.instance { e =>
    SafeText.safeMessage(e.detail, "detail")
  }
}

/**
 * Turns text into vectors under one recorded model version.
 *
 * CONTRACT. For `embed(texts)`: the result has exactly one vector per input, in input order; every
 * vector has exactly [[model]]`.dimension` finite numbers; and a `LocalDeterministic` model returns
 * the same vector for the same text every time. A caller does not trust an implementation: it runs
 * [[EmbeddingPort.checkOutput]] before it stores anything. An implementation must not write to any
 * store and must not hold the text beyond the call.
 */
trait EmbeddingPort {

  /** The model this embedder runs. Its `label` is what the produced vectors are stored under. */
  def model: EmbeddingModelVersion

  /** Embeds one bounded batch of texts. */
  def embed(texts: Vector[String]): Either[EmbeddingError, Vector[Vector[Double]]]
}

object EmbeddingPort {

  /**
   * Largest number of texts one `embed` call may be given. A core contract, not a service limit.
   */
  val MaxTextsPerCall = 256

  /**
   * Checks an embedder's output against the contract: one vector per text, the model's width,
   * finite numbers. The first violation is returned as a FINAL error, because a retry of a wrong
   * answer gives the same wrong answer.
   */
  def checkOutput(
      model: EmbeddingModelVersion,
      texts: Vector[String],
      output: Vector[Vector[Double]]
  ): Either[EmbeddingError, Vector[Vector[Double]]] =
    if (output.size != texts.size)
      Left(
        EmbeddingError.of(
          retryable = false,
          s"embedder returned ${output.size} vectors for ${texts.size} texts"
        )
      )
    else
      output.zipWithIndex
        .collectFirst {
          case (v, i) if v.size != model.dimension =>
            s"vector $i has ${v.size} numbers, the model's dimension is ${model.dimension}"
          case (v, i) if v.exists(x => x.isNaN || x.isInfinite) =>
            s"vector $i holds a non-finite number"
        }
        .map(msg => Left(EmbeddingError.of(retryable = false, msg)))
        .getOrElse(Right(output))
}

/**
 * The result of submitting one batch.
 *
 * @param outcome
 *   [[IdempotencyOutcome.Inserted]] when the batch was new, [[IdempotencyOutcome.Unchanged]] when
 *   an identical batch was already queued, [[IdempotencyOutcome.Conflict]] never from a valid
 *   manifest (the batch id covers its items) but possible if a store holds a different manifest
 *   under the id
 */
final case class BatchSubmission(batchId: String, outcome: IdempotencyOutcome, itemCount: Long)

object BatchSubmission {
  given Validator[BatchSubmission] = Validator.instance { s =>
    nonBlank(s.batchId, "batchId") ++ present(s.outcome, "outcome") ++
      nonNegative(s.itemCount, "itemCount")
  }
}

/**
 * The manifest-driven batch queue (human decision 4). One batch is one [[EmbeddingBatchManifest]];
 * a worker takes a batch with `next`, embeds its items, and reports with `acknowledge`. An
 * SQS-backed adapter for Experiment C is a later implementation of the same trait.
 *
 * IDEMPOTENCY. `submit` keys on the batch id, which covers the batch's items and model, so
 * submitting a batch twice is `Unchanged`. A batch is never overwritten.
 *
 * NOTHING IS LOST. `acknowledge` takes an [[EmbeddingBatchOutcome]] that must reconcile with its
 * batch ([[EmbeddingBatchOutcome.reconcile]]): every item has a result, a retry or a dead letter.
 * The adapter stores the dead letters, readable through `deadLetters`, and records the outcome. A
 * retry is not re-enqueued by the adapter: the caller resubmits it with
 * [[EmbeddingBatchOutcome.retryBatch]], so the attempt count is explicit and bounded by
 * [[scholarchain.core.model.EmbeddingRetry]].
 *
 * `acknowledge` of a batch that was not leased by `next`, or twice, is a
 * [[StorageError.ConditionFailed]]. There is no delete and no purge.
 */
trait EmbeddingQueuePort {

  /** Adds one batch. */
  def submit(batch: EmbeddingBatchManifest): StorageResult[BatchSubmission]

  /** Leases the oldest pending batch, or `None` when none is pending. */
  def next(): StorageResult[Option[EmbeddingBatchManifest]]

  /** Records the outcome of a leased batch, including its dead letters. */
  def acknowledge(outcome: EmbeddingBatchOutcome): StorageResult[Unit]

  /** Number of batches submitted and not yet acknowledged. */
  def pendingBatches(): StorageResult[Long]

  /** Every dead letter recorded so far, oldest first. */
  def deadLetters(): StorageResult[Vector[EmbeddingDeadLetter]]
}
