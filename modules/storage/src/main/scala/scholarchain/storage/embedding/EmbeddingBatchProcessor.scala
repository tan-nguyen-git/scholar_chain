package scholarchain.storage.embedding

import scala.collection.mutable
import scala.util.control.NonFatal

import scholarchain.core.model.{
  DeadLetterReason,
  EmbeddingBatchManifest,
  EmbeddingBatchOutcome,
  EmbeddingContent,
  EmbeddingDeadLetter,
  EmbeddingResult,
  EmbeddingRetry,
  EmbeddingRetryDecision,
  EmbeddingStatus,
  EmbeddingWorkItem,
  IdempotencyOutcome,
  IdentityDecision,
  VectorMetadata,
  VectorRecord
}
import scholarchain.core.ports.{EmbeddingPort, StorageError, StorageResult}
import scholarchain.core.validation.Validated
import scholarchain.storage.AwsFailures

/**
 * Takes one leased batch to its outcome: read each text from the text store, decide with the key
 * rule, embed what needs it (through the injected [[EmbeddingPort]], this class generates nothing),
 * write the vectors through a model-versioned [[ModelVectorTargets]] store, and register what was
 * written.
 *
 * EVERY ITEM HAS ONE OUTCOME (a result, a retry, or a dead letter) and the outcome is reconciled
 * with the batch before it is returned.
 *
 * THE DECISIONS ([[scholarchain.core.model.EmbeddingIdentity.decide]]):
 *   - INSERT: embed and write.
 *   - SKIP_UNCHANGED: same key, same text hash, same model label. Nothing is embedded or written.
 *   - RE_EMBED: same key and text, new model label. Embed and write into the NEW model's store; the
 *     old vector is not touched (decision 18).
 *   - CONFLICT: the key already refers to a different text. Dead-lettered as KEY_CONFLICT; nothing
 *     is written and nothing is replaced.
 *
 * FAILURES. A retryable failure (a transient store error, a retryable embedder error) follows
 * [[EmbeddingRetry]]: retried until `maxAttempts`, then dead-lettered as RETRIES_EXHAUSTED. A final
 * failure is dead-lettered at once. A vector is registered only after it is written.
 *
 * @param metadataOf
 *   the compact filterable metadata of an item. rag renders it (it knows the source row); storage
 *   cannot import rag, so the caller supplies it.
 */
final class EmbeddingBatchProcessor(
    port: EmbeddingPort,
    texts: EmbeddingTextStore,
    registry: EmbeddingIdentityRegistry,
    targets: ModelVectorTargets,
    metadataOf: EmbeddingWorkItem => Validated[VectorMetadata],
    now: () => String,
    val maxAttempts: Int = EmbeddingRetry.DefaultMaxAttempts
) {

  private val recovered = new java.util.concurrent.atomic.AtomicLong(0L)

  /**
   * Items this processor finished by RECOVERED_FROM_CRASH: a vector a dead run had written was
   * found by key and registered, with no embed call and no vector write. They are reported to the
   * batch as SKIPPED_UNCHANGED results (core has no other status), so the driver adds this count to
   * its report as ITEMS_RECOVERED_FROM_CRASH, a subset of ITEMS_SKIPPED_UNCHANGED.
   */
  def recoveredFromCrash: Long = recovered.get

  def process(batch: EmbeddingBatchManifest): StorageResult[EmbeddingBatchOutcome] =
    if (batch.modelLabel != port.model.label || batch.dimension != port.model.dimension)
      Left(
        StorageError.invalidRequest(
          "embedding-batch",
          s"the batch is for ${batch.modelLabel} and the embedder runs ${port.model.label}"
        )
      )
    else run(batch)

  private def run(batch: EmbeddingBatchManifest): StorageResult[EmbeddingBatchOutcome] = {
    val started = now()
    val results = mutable.ArrayBuffer.empty[EmbeddingResult]
    val retries = mutable.ArrayBuffer.empty[EmbeddingWorkItem]
    val letters = mutable.ArrayBuffer.empty[EmbeddingDeadLetter]
    val internal = mutable.ArrayBuffer.empty[String]

    // `attempts` is the TOTAL failed attempts including this one: 0 for a refusal made before any
    // call (content check, hash mismatch, key conflict found before embedding, missing text), and
    // item.attempt + 1 after a failed call or a failure after the embedder was called.
    def dead(
        item: EmbeddingWorkItem,
        reason: DeadLetterReason,
        detail: String,
        attempts: Int
    ): Unit =
      EmbeddingDeadLetter
        .forItem(item, reason, detail, attempts, now(), item.provenance)
        .fold(e => { internal += e.message; () }, l => { letters += l; () })

    def failed(item: EmbeddingWorkItem, retryable: Boolean, detail: String): Unit =
      EmbeddingRetry.decide(item, retryable, maxAttempts) match {
        case EmbeddingRetryDecision.Retry(next) => retries += next
        case EmbeddingRetryDecision.DeadLetter(reason) =>
          dead(item, reason, detail, item.attempt + 1)
      }

    def result(item: EmbeddingWorkItem, status: EmbeddingStatus, v: Option[Vector[Double]]) =
      EmbeddingResult.create(item, status, v, now(), item.provenance)

    // A permission failure is the same for every item (a role without s3:ListBucket makes S3 answer
    // 403 for a missing key), so it aborts the batch with its hint instead of becoming one item
    // error per item. The driver releases the lease and reports the error as it is.
    var fatal: Option[StorageError] = None
    def storeFailed(item: EmbeddingWorkItem, e: StorageError): Unit =
      if (AwsFailures.isAccessDenied(e)) { if (fatal.isEmpty) fatal = Some(e) }
      else failed(item, e.retryable, e.render)

    // 1. Read each text, check it, and decide.
    val candidates = mutable.ArrayBuffer.empty[(EmbeddingWorkItem, String)]
    batch.items.foreach { item =>
      texts.read(item.textPointer) match {
        case Left(e) => storeFailed(item, e)
        case Right(TextRead.Missing) =>
          dead(item, DeadLetterReason.NonRetryableFailure, "the text is not at its pointer", 0)
        case Right(TextRead.HashMismatch(_)) =>
          dead(
            item,
            DeadLetterReason.ContentHashMismatch,
            "the stored text does not match its hash",
            0
          )
        case Right(TextRead.Found(text)) =>
          EmbeddingContent.refusal(text, item.textPointer) match {
            case Some(reason) => dead(item, reason, s"the text was refused: ${reason.wire}", 0)
            case None =>
              registry.existingFor(item.identity) match {
                case Left(e) => storeFailed(item, e)
                case Right(existing) =>
                  scholarchain.core.model.EmbeddingIdentity.decide(existing, item.identity) match {
                    case IdentityDecision.Conflict =>
                      dead(
                        item,
                        DeadLetterReason.KeyConflict,
                        "the vector key holds a different text",
                        0
                      )
                    case IdentityDecision.SkipUnchanged =>
                      result(item, EmbeddingStatus.SkippedUnchanged, None)
                        .fold(e => internal += e.message, results += _)
                    case IdentityDecision.Insert | IdentityDecision.ReEmbed =>
                      candidates += (item -> text)
                  }
              }
          }
      }
    }

    // 1b. CRASH-WINDOW RECONCILE. The registry is written after the vector, so a run that died in
    // between left a vector with no registry entry. Before the paid embedder is called for such an
    // item, look the vector up by key (batched, at most 100 keys per call):
    //   - present, same text pointer (bucket, key, hash), model label and dimension: register the
    //     identity (put-if-absent, with this item's provenance) and finish the item as skipped
    //     (RECOVERED_FROM_CRASH): no embed call and no vector write, so nothing is overwritten;
    //   - present with anything else: the key holds another vector, KEY_CONFLICT with no call;
    //   - absent: embed as before.
    // The stored run id and the embedding bits are never compared: they differ between runs.
    val toEmbed = mutable.ArrayBuffer.empty[(EmbeddingWorkItem, String)]
    if (fatal.isEmpty) {
      targets.lookup(batch.modelLabel) match {
        case None => toEmbed ++= candidates
        case Some(lookup) =>
          candidates.toVector.groupBy(_._1.indexName).toVector.sortBy(_._1.wire).foreach {
            (index, group) =>
              lookup.lookupExisting(index, group.map(_._1.vectorKey)) match {
                case Left(e) => group.foreach((item, _) => storeFailed(item, e))
                case Right(found) =>
                  group.foreach { (item, text) =>
                    found.get(item.vectorKey) match {
                      case None => toEmbed += (item -> text)
                      case Some(vector) =>
                        if (
                          vector.textPointer.contains(item.textPointer) &&
                          vector.embeddingModelId.contains(batch.modelLabel) &&
                          vector.dimension == batch.dimension
                        )
                          registry.record(item.identity, item.provenance) match {
                            case Left(e) => storeFailed(item, e)
                            case Right(IdempotencyOutcome.Conflict) =>
                              dead(
                                item,
                                DeadLetterReason.KeyConflict,
                                "the key holds a different text",
                                0
                              )
                            case Right(_) =>
                              result(item, EmbeddingStatus.SkippedUnchanged, None)
                                .fold(
                                  e => internal += e.message,
                                  r => {
                                    results += r
                                    recovered.incrementAndGet()
                                    ()
                                  }
                                )
                          }
                        else
                          dead(
                            item,
                            DeadLetterReason.KeyConflict,
                            "the vector store holds another vector under this key (different " +
                              "text pointer, model label or dimension); it was left as it is",
                            0
                          )
                    }
                  }
              }
          }
      }
    }
    // A permission failure ends the batch before any paid call: nothing is embedded or written.
    if (fatal.isDefined) toEmbed.clear()

    // 2. Embed, in calls the port accepts; the output is checked before use.
    val embedded = mutable.ArrayBuffer.empty[(EmbeddingResult, VectorRecord)]
    toEmbed.toVector.grouped(EmbeddingPort.MaxTextsPerCall).foreach { group =>
      val batchTexts = group.map(_._2)
      val output =
        try port.embed(batchTexts).flatMap(EmbeddingPort.checkOutput(port.model, batchTexts, _))
        catch {
          case NonFatal(e) =>
            Left(
              scholarchain.core.ports.EmbeddingError
                .of(retryable = false, s"embedder failed with ${e.getClass.getSimpleName}")
            )
        }
      output match {
        case Left(err) => group.foreach((item, _) => failed(item, err.retryable, err.render))
        case Right(vectors) =>
          group.map(_._1).zip(vectors).foreach { (item, vector) =>
            val built = for {
              res <- result(item, EmbeddingStatus.Embedded, Some(vector))
              meta <- metadataOf(item)
              record <- res.toVectorRecord(meta)
            } yield (res, record)
            built match {
              case Right(pair) => embedded += pair
              case Left(e) =>
                dead(
                  item,
                  DeadLetterReason.NonRetryableFailure,
                  "the vector is invalid: " + e.message,
                  item.attempt + 1
                )
            }
          }
      }
    }

    // 3. Write the vectors, one index at a time, into the model's own namespace.
    val itemById = batch.items.map(i => i.workItemId -> i).toMap
    val target = targets.store(batch.modelLabel)
    embedded.toVector.groupBy(_._2.indexName).toVector.sortBy(_._1.wire).foreach { (index, pairs) =>
      pairs.grouped(VectorRecord.MaxBatchRecords).foreach { chunk =>
        val records = chunk.map(_._2)
        target.upsert(index, records) match {
          case Left(e) =>
            chunk.foreach((r, _) => failed(itemById(r.workItemId), e.retryable, e.render))
          case Right(written) =>
            val refused = written.rejected.flatMap(_.recordId).toSet
            val conflicting: Set[String] =
              if (written.outcomes.conflict == 0L) Set.empty
              else conflictingKeys(index, records.filterNot(r => refused(r.vectorKey)))
            chunk.foreach { (res, record) =>
              val item = itemById(res.workItemId)
              if (refused(record.vectorKey))
                dead(
                  item,
                  DeadLetterReason.NonRetryableFailure,
                  refusalDetail(written, record),
                  item.attempt + 1
                )
              else if (conflicting(record.vectorKey))
                dead(
                  item,
                  DeadLetterReason.KeyConflict,
                  "the store holds another vector for this key",
                  item.attempt + 1
                )
              else
                registry.record(item.identity, item.provenance) match {
                  case Left(e) => failed(item, e.retryable, e.render)
                  case Right(IdempotencyOutcome.Conflict) =>
                    dead(
                      item,
                      DeadLetterReason.KeyConflict,
                      "the key holds a different text",
                      item.attempt + 1
                    )
                  case Right(_) => results += res
                }
            }
        }
      }
    }

    val outcome = EmbeddingBatchOutcome(
      EmbeddingBatchOutcome.family.current,
      batch.batchId,
      results.toVector.sortBy(_.workItemId),
      retries.toVector.sortBy(_.workItemId),
      letters.toVector.sortBy(_.deadLetterId),
      started,
      now(),
      batch.provenance
    )
    if (fatal.isDefined) Left(fatal.get)
    else if (internal.nonEmpty)
      Left(StorageError.invalidRequest("embedding-batch", internal.head))
    else
      EmbeddingBatchOutcome
        .reconcile(batch, outcome)
        .left
        .map(e =>
          StorageError
            .invalidRequest("embedding-batch", s"the outcome does not reconcile: ${e.message}")
        )
  }

  private def refusalDetail(
      written: scholarchain.core.model.VectorBatchResult,
      record: VectorRecord
  ): String =
    written.rejected
      .find(_.recordId.contains(record.vectorKey))
      .fold("the vector store refused the vector")(r => s"the vector store refused it: ${r.detail}")

  /** The vector port counts a conflict without naming the key; one single upsert each finds it. */
  private def conflictingKeys(
      index: scholarchain.core.model.VectorIndexName,
      records: Vector[VectorRecord]
  ): Set[String] =
    val target = targets.store(port.model.label)
    records
      .filter(r => target.upsert(index, Vector(r)).exists(_.outcomes.conflict > 0L))
      .map(_.vectorKey)
      .toSet
}
