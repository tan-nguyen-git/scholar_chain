package scholarchain.rag.embedding

import scholarchain.core.model.{
  DeadLetterReason,
  EmbeddingBatchManifest,
  EmbeddingBatchOutcome,
  EmbeddingContent,
  EmbeddingDeadLetter,
  EmbeddingIdentity,
  EmbeddingResult,
  EmbeddingRetry,
  EmbeddingRetryDecision,
  EmbeddingStatus,
  EmbeddingWorkItem,
  IdentityDecision,
  ObjectPointer,
  Provenance
}
import scholarchain.core.ports.{EmbeddingError, EmbeddingPort}
import scholarchain.core.validation.{ErrorCode, Validated, ValidationError, ValidationErrors}
import scala.util.control.NonFatal

/**
 * Embeds one batch with an [[EmbeddingPort]] and returns an outcome that reconciles with the batch:
 * every item has exactly one result, retry or dead letter.
 *
 * It reaches nothing but core ports and two functions the caller supplies:
 *   - `readText`: the text stored at a pointer (the storage stage implements it over the object
 *     store; a test passes a map). The text is checked against the pointer's hash before use.
 *   - `existing`: the identity already stored under a vector key, if any. The core rule
 *     [[EmbeddingIdentity.decide]] then gives INSERT, SKIP_UNCHANGED, RE_EMBED or CONFLICT. A
 *     conflict is dead-lettered and nothing is overwritten.
 *
 * Output of the embedder is always run through [[EmbeddingPort.checkOutput]] before use.
 */
object EmbeddingRunner {

  def run(
      port: EmbeddingPort,
      batch: EmbeddingBatchManifest,
      readText: ObjectPointer => Option[String],
      existing: String => Option[EmbeddingIdentity],
      now: () => String,
      provenance: Provenance
  ): Validated[EmbeddingBatchOutcome] =
    if (batch.modelLabel != port.model.label || batch.dimension != port.model.dimension)
      Failures.one(
        "modelId",
        ErrorCode.Invariant,
        s"the batch is for ${batch.modelLabel} and the embedder runs ${port.model.label}"
      )
    else {
      val started = now()
      val results = Vector.newBuilder[EmbeddingResult]
      val retries = Vector.newBuilder[EmbeddingWorkItem]
      val letters = Vector.newBuilder[EmbeddingDeadLetter]

      // A dead letter that fails validation is never dropped: it is collected and the run fails.
      val invalid = Vector.newBuilder[ValidationError]

      // `attempts` is the total of failed embedder calls: 0 before any call, else item.attempt + 1.
      def dead(
          item: EmbeddingWorkItem,
          reason: DeadLetterReason,
          detail: String,
          attempts: Int
      ): Unit =
        EmbeddingDeadLetter
          .forItem(item, reason, detail, attempts, now(), item.provenance)
          .fold(e => { invalid ++= e.errors; () }, l => { letters += l; () })

      // Decide per item. Items to embed are collected with their text, then embedded together.
      val toEmbed = Vector.newBuilder[(EmbeddingWorkItem, String)]
      batch.items.foreach { item =>
        readText(item.textPointer) match {
          case None =>
            dead(item, DeadLetterReason.NonRetryableFailure, "the text is not readable", 0)
          case Some(text) =>
            EmbeddingContent.refusal(text, item.textPointer) match {
              case Some(reason) => dead(item, reason, s"the text was refused: ${reason.wire}", 0)
              case None =>
                EmbeddingIdentity.decide(existing(item.vectorKey), item.identity) match {
                  case IdentityDecision.Conflict =>
                    dead(
                      item,
                      DeadLetterReason.KeyConflict,
                      "the vector key holds a different text",
                      0
                    )
                  case IdentityDecision.SkipUnchanged =>
                    EmbeddingResult
                      .create(item, EmbeddingStatus.SkippedUnchanged, None, now(), item.provenance)
                      .foreach(results += _)
                  case IdentityDecision.Insert | IdentityDecision.ReEmbed =>
                    toEmbed += (item -> text)
                }
            }
        }
      }

      embedAll(port, toEmbed.result()).foreach { (item, outcome) =>
        outcome match {
          case Right(vector) =>
            EmbeddingResult
              .create(item, EmbeddingStatus.Embedded, Some(vector), now(), item.provenance)
              .fold(
                e =>
                  dead(
                    item,
                    DeadLetterReason.NonRetryableFailure,
                    "result invalid: " + e.message,
                    item.attempt + 1
                  ),
                results += _
              )
          case Left(err) =>
            EmbeddingRetry.decide(item, err.retryable) match {
              case EmbeddingRetryDecision.Retry(next) => retries += next
              case EmbeddingRetryDecision.DeadLetter(reason) =>
                dead(item, reason, err.render, item.attempt + 1)
            }
        }
      }

      val outcome = EmbeddingBatchOutcome(
        EmbeddingBatchOutcome.family.current,
        batch.batchId,
        results.result().sortBy(_.workItemId),
        retries.result().sortBy(_.workItemId),
        letters.result().sortBy(_.deadLetterId),
        started,
        now(),
        provenance
      )
      val problems = invalid.result()
      if (problems.nonEmpty) Left(ValidationErrors(problems))
      else EmbeddingBatchOutcome.reconcile(batch, outcome)
    }

  /**
   * Embeds in calls of at most [[EmbeddingPort.MaxTextsPerCall]]. When a call fails, every item of
   * that call gets the failure (the retry rule then applies per item).
   */
  private def embedAll(
      port: EmbeddingPort,
      work: Vector[(EmbeddingWorkItem, String)]
  ): Vector[(EmbeddingWorkItem, Either[EmbeddingError, Vector[Double]])] =
    work.grouped(EmbeddingPort.MaxTextsPerCall).toVector.flatMap { group =>
      val texts = group.map(_._2)
      // An embedder that throws is a final failure of the call, as in the storage processor. Only
      // the exception class is recorded, never its message.
      val called =
        try port.embed(texts)
        catch {
          case NonFatal(t) =>
            Left(EmbeddingError.of(false, s"embedder threw ${t.getClass.getSimpleName}"))
        }
      val checked = called.flatMap(EmbeddingPort.checkOutput(port.model, texts, _))
      checked match {
        case Right(vectors) => group.map(_._1).zip(vectors).map((i, v) => i -> Right(v))
        case Left(err) => group.map(g => g._1 -> Left(err))
      }
    }
}
