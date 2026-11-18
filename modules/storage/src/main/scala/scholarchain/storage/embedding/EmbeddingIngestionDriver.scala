package scholarchain.storage.embedding

import scala.collection.mutable
import scala.util.control.NonFatal

import scholarchain.core.model.{
  DeadLetterReason,
  EmbeddingBatchManifest,
  EmbeddingBatchOutcome,
  EmbeddingDeadLetter,
  EmbeddingIdentity,
  EmbeddingLedgerCounters,
  EmbeddingModelVersion,
  EmbeddingStatus,
  EmbeddingWorkItem,
  IdempotencyOutcome,
  Provenance,
  RunLedgerStatus,
  VectorIndexName
}
import scholarchain.core.ports.{RunLedgerStore, StorageError, StorageResult}

/**
 * One text to ingest: its work item (which names the pointer and the model) and the text itself.
 */
final case class EmbeddingSource(item: EmbeddingWorkItem, text: String)

/**
 * What a bounded local ingestion did. Every number is counted by the run itself. These are LOCAL
 * numbers over in-memory fakes; they say nothing about cloud throughput, latency or cost.
 *
 * @param textObjectsInserted
 *   text objects written now; `textObjectsUnchanged` were already there and were skipped
 * @param duplicatesCollapsed
 *   sources with the same work item id as an earlier source, kept once
 * @param submissionsUnchanged
 *   batches the queue already held (an idempotent resubmission)
 * @param indexCounts
 *   vectors this run wrote per index name (EMBEDDED results), for the model of this run
 * @param storeIndexCounts
 *   vectors per index as the store reports them, when a counter was supplied (the vector port
 *   itself reports none, so the local run asks the fake)
 * @param objectCounts
 *   objects this run caused in ordinary object storage, by kind (cost model input)
 */
final case class IngestionReport(
    runId: String,
    modelLabel: String,
    sourcesReceived: Int,
    duplicatesCollapsed: Int,
    textObjectsInserted: Int,
    textObjectsUnchanged: Int,
    refusedBeforeEmbedding: Int,
    batchesSubmitted: Int,
    submissionsUnchanged: Int,
    rounds: Int,
    counters: Map[String, Long],
    deadLettersByReason: Map[String, Int],
    indexCounts: Map[String, Long],
    storeIndexCounts: Map[String, Long],
    objectCounts: Map[String, Long],
    ledgerOutcome: Option[IdempotencyOutcome],
    status: RunLedgerStatus,
    unembedded: Int,
    elapsedMillis: Long
) {

  /** Items finished (embedded or skipped) per second of this local run. */
  def itemsPerSecond: Double = {
    val done =
      counters.getOrElse(EmbeddingLedgerCounters.ItemsEmbedded, 0L) +
        counters.getOrElse(EmbeddingLedgerCounters.ItemsSkippedUnchanged, 0L)
    if (elapsedMillis <= 0L) done.toDouble else done * 1000.0 / elapsedMillis.toDouble
  }

  def render: String =
    Vector(
      s"run $runId model $modelLabel status=${status.wire} unembedded=$unembedded",
      s"sources received=$sourcesReceived duplicatesCollapsed=$duplicatesCollapsed",
      s"text objects inserted=$textObjectsInserted unchanged=$textObjectsUnchanged " +
        s"refusedBeforeEmbedding=$refusedBeforeEmbedding",
      s"batches submitted=$batchesSubmitted resubmittedUnchanged=$submissionsUnchanged rounds=$rounds",
      "ledger counters " + counters.toVector.sortBy(_._1).map((k, v) => s"$k=$v").mkString(" "),
      "dead letters by reason " +
        (if (deadLettersByReason.isEmpty) "none"
         else deadLettersByReason.toVector.sortBy(_._1).map((k, v) => s"$k=$v").mkString(" ")),
      "vectors written by index " + indexCounts.toVector
        .sortBy(_._1)
        .map((k, v) => s"$k=$v")
        .mkString(" "),
      "vectors held by index (store) " + storeIndexCounts.toVector
        .sortBy(_._1)
        .map((k, v) => s"$k=$v")
        .mkString(" "),
      "object counts " + objectCounts.toVector.sortBy(_._1).map((k, v) => s"$k=$v").mkString(" "),
      f"elapsed=${elapsedMillis}ms throughput=$itemsPerSecond%.1f items/s (local fakes only)"
    ).mkString("\n")
}

object IngestionReport {

  /**
   * Items finished by crash recovery in this run: the vector was already stored by a dead run, was
   * found by key and registered, and no embed call or vector write was made. A subset of
   * ITEMS_SKIPPED_UNCHANGED. It is in the report only, not in the run ledger's counters.
   */
  val ItemsRecoveredFromCrash = "ITEMS_RECOVERED_FROM_CRASH"
}

/**
 * The bounded local ingestion driver (stage S09, local only: no cloud, no model call of its own).
 *
 * ORDER OF WORK. (1) Sources are de-duplicated by work item id, and any vector key that holds two
 * different texts is dead-lettered as KEY_CONFLICT (nothing is stored for it). (2) Each text is
 * stored at its content-addressed pointer, unchanged text is skipped, malformed text is
 * dead-lettered. (3) The remaining items are cut into manifests of at most `batchSize` items and
 * submitted (idempotent by batch id). (4) Batches are leased and processed
 * ([[EmbeddingBatchProcessor]]) and acknowledged; retried items are resubmitted as new rounds until
 * none is left. (5) The ledger row is written.
 *
 * Nothing is deleted at any step.
 */
final class EmbeddingIngestionDriver(
    queue: ManifestEmbeddingQueue,
    texts: EmbeddingTextStore,
    processor: EmbeddingBatchProcessor,
    targets: ModelVectorTargets,
    model: EmbeddingModelVersion,
    ledger: Option[RunLedgerStore],
    now: () => String,
    batchSize: Int = 200,
    maxRounds: Int = 20,
    storeVectorCount: (String, VectorIndexName) => Option[Long] = (_, _) => None
) {
  require(batchSize >= 1 && batchSize <= EmbeddingBatchManifest.MaxItems, "batchSize out of range")
  // `maxRounds` is a safety bound on the deepest attempt count of a leased batch. A batch that the
  // processor still retries has an attempt count below `processor.maxAttempts`, so a bound under
  // that would stop a legitimate retry round and leave it at the head of the queue.
  require(
    maxRounds >= processor.maxAttempts,
    s"maxRounds ($maxRounds) must be >= the processor's maxAttempts (${processor.maxAttempts})"
  )

  def run(
      runId: String,
      sources: Vector[EmbeddingSource],
      provenance: Provenance
  ): StorageResult[IngestionReport] = {
    val startedAt = now()
    val t0 = System.nanoTime()
    val recoveredBefore = processor.recoveredFromCrash
    val preLetters = mutable.ArrayBuffer.empty[EmbeddingDeadLetter]

    def refuse(src: EmbeddingSource, reason: DeadLetterReason, detail: String) =
      // A refusal before any embedder call: zero failed attempts.
      EmbeddingDeadLetter.forItem(src.item, reason, detail, 0, now(), provenance) match {
        case Left(e) => Left(StorageError.invalidRequest("embedding-driver", e.message))
        case Right(letter) =>
          preLetters += letter
          queue.recordDeadLetter(letter)
      }

    // 1. De-duplicate, and refuse keys that hold two different texts.
    val unique =
      sources.groupBy(_.item.workItemId).toVector.map(_._2.head).sortBy(_.item.workItemId)
    val duplicates = sources.size - unique.size
    val conflictKeys = EmbeddingIdentity
      .findConflicts(unique.map(_.item.identity))
      .map(_.vectorKey)
      .toSet

    var inserted = 0
    var unchangedText = 0
    var refused = 0
    val ready = Vector.newBuilder[EmbeddingWorkItem]
    var failure: Option[StorageError] = None

    // 2. Store the text.
    unique.foreach { src =>
      if (failure.isEmpty) {
        if (conflictKeys(src.item.vectorKey)) {
          refused += 1
          refuse(src, DeadLetterReason.KeyConflict, "the vector key holds two different texts").left
            .foreach(e => failure = Some(e))
        } else
          texts.put(src.text, src.item.textPointer, provenance) match {
            case Left(e) => failure = Some(e)
            case Right(TextPut.Refused(reason, detail)) =>
              refused += 1
              refuse(src, reason, detail).left.foreach(e => failure = Some(e))
            case Right(TextPut.Stored(written)) =>
              if (written.outcome == IdempotencyOutcome.Inserted) inserted += 1
              else unchangedText += 1
              ready += src.item
          }
      }
    }

    failure match {
      case Some(e) => Left(e)
      case None =>
        val items = ready.result()
        var submitted = 0
        var resubmitted = 0
        val outcomes = mutable.ArrayBuffer.empty[EmbeddingBatchOutcome]

        def submit(batch: EmbeddingBatchManifest): StorageResult[Unit] =
          queue.submit(batch).map { s =>
            if (s.outcome == IdempotencyOutcome.Inserted) submitted += 1
            else if (s.outcome == IdempotencyOutcome.Unchanged) resubmitted += 1
          }

        // 3. Submit.
        val submitAll: StorageResult[Unit] =
          items.grouped(batchSize).foldLeft[StorageResult[Unit]](Right(())) { (acc, group) =>
            acc.flatMap { _ =>
              EmbeddingBatchManifest.create(model, group, now(), provenance) match {
                case Left(e) =>
                  Left(StorageError.invalidRequest("embedding-driver", e.message))
                case Right(batch) => submit(batch)
              }
            }
          }

        // 4. Lease, process, acknowledge; resubmit retries as new rounds.
        // `maxRounds` bounds RETRY rounds (the deepest attempt count of a leased batch), not the
        // number of batches: any number of first-round batches may be processed. A batch whose
        // lease is taken is released again when processing or acknowledging it fails, so nothing
        // stays leased by a failed run. The loop returns the number of batches processed.
        def drain(): StorageResult[Int] = {
          var processed = 0
          var result: Option[StorageResult[Int]] = None
          while (result.isEmpty) {
            queue.next() match {
              case Left(e) => result = Some(Left(e))
              case Right(None) => result = Some(Right(processed))
              case Right(Some(batch)) =>
                val attempt = batch.items.map(_.attempt).maxOption.getOrElse(0)
                if (attempt > maxRounds) {
                  queue.releaseLease(batch.batchId)
                  result = Some(
                    Left(
                      StorageError
                        .limitExceeded("embedding-driver", s"more than $maxRounds retry rounds")
                    )
                  )
                } else {
                  // A non-fatal exception from the processor, the metadata function or the
                  // registry becomes an error result, so the lease below is released. Only the
                  // class name is kept: an exception message could carry a secret.
                  val step: StorageResult[Unit] =
                    try
                      for {
                        outcome <- processor.process(batch)
                        _ <- queue.acknowledge(outcome)
                        _ = outcomes += outcome
                        _ <- EmbeddingBatchOutcome.retryBatch(
                          outcome,
                          model,
                          now(),
                          provenance
                        ) match {
                          case None => Right(())
                          case Some(Left(e)) =>
                            Left(StorageError.invalidRequest("embedding-driver", e.message))
                          case Some(Right(retry)) => submit(retry)
                        }
                      } yield ()
                    catch {
                      case NonFatal(e) =>
                        Left(
                          StorageError.invalidRequest(
                            "embedding-driver",
                            s"processing a batch threw ${e.getClass.getSimpleName}"
                          )
                        )
                    }
                  step match {
                    case Right(_) => processed += 1
                    case Left(e) =>
                      queue.releaseLease(batch.batchId) // a no-op error if already acknowledged
                      result = Some(Left(e))
                  }
                }
            }
          }
          result.get
        }

        for {
          _ <- targets.ensureIndexes(model, provenance)
          _ <- submitAll
          rounds <- drain()
          counters = EmbeddingRunLedger.aggregate(outcomes.toVector)
          mine = (preLetters.toVector ++ outcomes.toVector.flatMap(_.deadLetters))
            .distinctBy(_.deadLetterId)
          // An item is unembedded when it was submitted and nothing finished it: no embedded or
          // skipped result in any acknowledged round of the queue (this run or an earlier one),
          // and no input-refusal dead letter. A run that finds its submissions UNCHANGED while
          // such items remain is FAILED, never SUCCEEDED.
          finished = queue.outcomes
            .flatMap(_.results.map(_.workItemId))
            .toSet
          refusedIds = (mine ++ queue.deadLetters().getOrElse(Vector.empty))
            .filter(l => EmbeddingRunLedger.isInputRefusal(l.reason))
            .flatMap(_.workItemId)
            .toSet
          unembedded = items.count(i => !finished(i.workItemId) && !refusedIds(i.workItemId))
          status = EmbeddingRunLedger.statusOf(mine, unembedded)
          ledgerOutcome <- ledger match {
            case None => Right(None)
            case Some(store) =>
              EmbeddingRunLedger
                .record(
                  store,
                  runId,
                  status,
                  startedAt,
                  now(),
                  counters.updated(
                    EmbeddingLedgerCounters.ItemsDeadLettered,
                    mine.size.toLong
                  ),
                  mine.size.toLong,
                  provenance
                )
                .map(Some(_))
          }
        } yield {
          val ms = (System.nanoTime() - t0) / 1000000L
          IngestionReport(
            runId = runId,
            modelLabel = model.label,
            sourcesReceived = sources.size,
            duplicatesCollapsed = duplicates,
            textObjectsInserted = inserted,
            textObjectsUnchanged = unchangedText,
            refusedBeforeEmbedding = refused,
            batchesSubmitted = submitted,
            submissionsUnchanged = resubmitted,
            rounds = rounds,
            counters = counters
              .updated(EmbeddingLedgerCounters.ItemsDeadLettered, mine.size.toLong)
              .updated(
                IngestionReport.ItemsRecoveredFromCrash,
                processor.recoveredFromCrash - recoveredBefore
              ),
            deadLettersByReason = mine.groupBy(_.reason.wire).map((k, v) => k -> v.size),
            indexCounts = VectorIndexName.values.toVector.map { index =>
              index.wire -> outcomes.toVector
                .flatMap(_.results)
                .count(r => r.indexName == index && r.status == EmbeddingStatus.Embedded)
                .toLong
            }.toMap,
            storeIndexCounts = VectorIndexName.values.toVector.flatMap { index =>
              storeVectorCount(targets.bucketFor(model.label), index).map(index.wire -> _)
            }.toMap,
            objectCounts = Map(
              "textObjects" -> (inserted + unchangedText).toLong,
              "textObjectsWrittenThisRun" -> inserted.toLong,
              "indexSpecObjects" -> VectorIndexName.values.length.toLong
            ),
            ledgerOutcome = ledgerOutcome,
            status = status,
            unembedded = unembedded,
            elapsedMillis = ms
          )
        }
    }
  }
}
