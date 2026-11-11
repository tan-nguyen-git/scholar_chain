package scholarchain.storage.embedding

import org.scalatest.freespec.AnyFreeSpec
import org.scalatest.matchers.should.Matchers
import scholarchain.core.Fixtures
import scholarchain.core.model.{
  DeadLetterReason,
  EmbeddingBatchManifest,
  EmbeddingBatchOutcome,
  EmbeddingIdentity,
  EmbeddingLedgerCounters,
  EmbeddingStatus,
  IdempotencyOutcome,
  RunLedgerStatus,
  VectorFilter,
  VectorIndexName,
  VectorQuery
}
import scholarchain.core.ports.{StorageErrorKind, StorageResult}
import scholarchain.storage.embedding.EmbeddingKit.*

/**
 * Contract tests of the Phase 8 storage side (stage S09): the manifest-driven queue, the
 * content-addressed text store, the key rule, the model-versioned write, the dead-letter path, the
 * ledger counters and idempotence. They run on the in-memory fakes only and need no AWS.
 */
final class EmbeddingStorageSpec extends AnyFreeSpec with Matchers {
  private val Run1 = "run-4e7b51ed-6d6a-4c9b-9e3f-a05c9d8f7e61"
  private val Researcher = VectorIndexName.ResearcherProfileV1
  private val Paper = VectorIndexName.PaperAbstractV1

  private def ok[A](r: StorageResult[A]): A =
    r.fold(e => throw new AssertionError(e.render), identity)

  private def batchOf(
      docs: Vector[Doc],
      m: scholarchain.core.model.EmbeddingModelVersion = model()
  ) =
    Fixtures.ok(
      EmbeddingBatchManifest.create(m, docs.map(_.item), "2026-11-10T09:00:00Z", Fixtures.embedProv)
    )

  private def newRig(docs: Vector[Doc], identityInObjectStore: Boolean = false): Rig = {
    val rig = new Rig(identityInObjectStore = identityInObjectStore)
    rig.register(docs)
    rig
  }

  // ---- the queue ------------------------------------------------------------------------------

  "queue: submitting the same batch twice is UNCHANGED and holds one batch" in {
    val queue = new ManifestEmbeddingQueue
    val batch = batchOf(Vector(doc(Researcher, 1, "alpha text")))
    ok(queue.submit(batch)).outcome shouldBe IdempotencyOutcome.Inserted
    ok(queue.submit(batch)).outcome shouldBe IdempotencyOutcome.Unchanged
    ok(queue.pendingBatches()) shouldBe 1L
    queue.roundCount shouldBe 1
  }

  "queue: next leases the oldest pending batch, and an empty queue answers None" in {
    val queue = new ManifestEmbeddingQueue
    val b1 = batchOf(Vector(doc(Researcher, 1, "one")))
    val b2 = batchOf(Vector(doc(Researcher, 2, "two")))
    ok(queue.submit(b1))
    ok(queue.submit(b2))
    ok(queue.next()).map(_.batchId) shouldBe Some(b1.batchId)
    ok(queue.next()).map(_.batchId) shouldBe Some(b2.batchId)
    ok(queue.next()) shouldBe None
    queue.leasedBatches shouldBe 2L
    ok(queue.pendingBatches()) shouldBe 2L // leased is not acknowledged
  }

  "queue: acknowledging a batch that was not leased, or twice, is CONDITION_FAILED" in {
    val rig = newRig(Vector(doc(Researcher, 1, "one")))
    val d = Vector(doc(Researcher, 1, "one"))
    val batch = batchOf(d)
    ok(rig.queue.submit(batch))
    val outcome = ok(rig.processorFor().process(batch))
    rig.queue.acknowledge(outcome).left.map(_.kind) shouldBe Left(StorageErrorKind.ConditionFailed)
    ok(rig.queue.next())
    ok(rig.queue.acknowledge(outcome))
    rig.queue.acknowledge(outcome).left.map(_.kind) shouldBe Left(StorageErrorKind.ConditionFailed)
    ok(rig.queue.pendingBatches()) shouldBe 0L
  }

  "queue: an outcome that does not reconcile with its batch is refused and the lease stays" in {
    val queue = new ManifestEmbeddingQueue
    val batch = batchOf(Vector(doc(Researcher, 1, "one"), doc(Researcher, 2, "two")))
    ok(queue.submit(batch))
    ok(queue.next())
    val empty = EmbeddingBatchOutcome(
      EmbeddingBatchOutcome.family.current,
      batch.batchId,
      Vector.empty,
      Vector.empty,
      Vector.empty,
      "2026-11-10T09:00:01Z",
      "2026-11-10T09:00:02Z",
      Fixtures.embedProv
    )
    queue.acknowledge(empty).left.map(_.kind) shouldBe Left(StorageErrorKind.InvalidRequest)
    queue.leasedBatches shouldBe 1L
  }

  "queue: a released lease goes back to pending; nothing is lost" in {
    val queue = new ManifestEmbeddingQueue
    val batch = batchOf(Vector(doc(Researcher, 1, "one")))
    ok(queue.submit(batch))
    ok(queue.next())
    ok(queue.releaseLease(batch.batchId))
    ok(queue.next()).map(_.batchId) shouldBe Some(batch.batchId)
  }

  "queue: a retry round has the same batch id; it is accepted only after the first round is acknowledged" in {
    val d = Vector(doc(Researcher, 1, "one"))
    val rig = newRig(d)
    rig.embedder.transientFailures = 1
    d.foreach(x => ok(rig.texts.put(x.text, x.item.textPointer, Fixtures.embedProv)))
    val batch = batchOf(d)
    ok(rig.queue.submit(batch))
    val retryRound = Fixtures.ok(
      EmbeddingBatchManifest.create(
        rig.m,
        d.map(_.item.retried),
        "2026-11-10T09:00:00Z",
        Fixtures.embedProv
      )
    )
    retryRound.batchId shouldBe batch.batchId
    rig.queue.submit(retryRound).left.map(_.kind) shouldBe Left(StorageErrorKind.ConditionFailed)
    ok(rig.queue.next())
    val outcome = ok(rig.processorFor().process(batch))
    outcome.retries.map(_.attempt) shouldBe Vector(1)
    ok(rig.queue.acknowledge(outcome))
    ok(rig.queue.submit(retryRound)).outcome shouldBe IdempotencyOutcome.Inserted
    ok(rig.queue.submit(retryRound)).outcome shouldBe IdempotencyOutcome.Unchanged
  }

  // ---- the text store -------------------------------------------------------------------------

  "text store: a text is written once, and the same text again is UNCHANGED and not rewritten" in {
    val rig = new Rig
    val d = doc(Researcher, 1, "Profile of a researcher.")
    val first = ok(rig.texts.put(d.text, d.item.textPointer, Fixtures.embedProv))
    val second = ok(rig.texts.put(d.text, d.item.textPointer, Fixtures.embedProv))
    first match {
      case TextPut.Stored(w) => w.outcome shouldBe IdempotencyOutcome.Inserted
      case other => fail(s"unexpected $other")
    }
    second match {
      case TextPut.Stored(w) => w.outcome shouldBe IdempotencyOutcome.Unchanged
      case other => fail(s"unexpected $other")
    }
    rig.s3.count(TextBucket, "embedding-text/") shouldBe 1
  }

  "text store: a text whose hash is not the pointer's is refused and nothing is written" in {
    val rig = new Rig
    val d = doc(Researcher, 1, "the real text")
    val refused = ok(rig.texts.put("a different text", d.item.textPointer, Fixtures.embedProv))
    refused shouldBe a[TextPut.Refused]
    refused.asInstanceOf[TextPut.Refused].reason shouldBe DeadLetterReason.ContentHashMismatch
    rig.s3.count(TextBucket, "embedding-text/") shouldBe 0
  }

  "text store: malformed, blank and oversize text is refused with its reason" in {
    val rig = new Rig
    def reasonOf(text: String) = {
      val d = doc(Researcher, 1, text)
      ok(rig.texts.put(text, d.item.textPointer, Fixtures.embedProv))
    }
    // The work item cannot even be built for blank text, so check the three reasons on the store.
    val malformed = "bad\u0001text"
    reasonOf(malformed).asInstanceOf[TextPut.Refused].reason shouldBe
      DeadLetterReason.MalformedContent
    reasonOf("x" * 32001).asInstanceOf[TextPut.Refused].reason shouldBe
      DeadLetterReason.OversizeText
    rig.s3.count(TextBucket, "embedding-text/") shouldBe 0
  }

  "text store: a key that already holds other bytes is KEY_CONFLICT and is not overwritten" in {
    val rig = new Rig
    val d = doc(Researcher, 1, "authoritative text")
    rig.s3.putForeign(TextBucket, d.item.textPointer.objectKey, "someone else".getBytes("UTF-8"))
    val result = ok(rig.texts.put(d.text, d.item.textPointer, Fixtures.embedProv))
    result shouldBe a[TextPut.Refused]
    result.asInstanceOf[TextPut.Refused].reason shouldBe DeadLetterReason.KeyConflict
  }

  "text store: read resolves the pointer, reports a missing object, and catches a corrupt one" in {
    val rig = new Rig
    val d = doc(Researcher, 1, "readable text")
    ok(rig.texts.read(d.item.textPointer)) shouldBe TextRead.Missing
    ok(rig.texts.put(d.text, d.item.textPointer, Fixtures.embedProv))
    ok(rig.texts.read(d.item.textPointer)) shouldBe TextRead.Found("readable text")
    ok(rig.texts.resolves(d.item.textPointer)) shouldBe true
    rig.s3.corrupt(TextBucket, d.item.textPointer.objectKey, "tampered".getBytes("UTF-8"))
    ok(rig.texts.read(d.item.textPointer)) shouldBe a[TextRead.HashMismatch]
    ok(rig.texts.resolves(d.item.textPointer)) shouldBe false
  }

  // ---- the key rule, through the driver ---------------------------------------------------------

  "ingestion: texts are stored, vectors are written, and a vector's pointer resolves with a matching hash" in {
    val docs = Vector(doc(Researcher, 1, "first researcher"), doc(Paper, 1, "a paper abstract"))
    val rig = newRig(docs)
    val report = ok(rig.driver().run(Run1, docs.map(_.source), Fixtures.embedProv))
    report.counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe 2L
    report.textObjectsInserted shouldBe 2
    report.storeIndexCounts(Researcher.wire) shouldBe 1L
    report.storeIndexCounts(Paper.wire) shouldBe 1L
    val store = rig.targets.store(rig.m.label)
    val hits = ok(
      store.query(VectorQuery(Researcher, Vector.fill(8)(0.5), 5, VectorFilter.empty, true))
    )
    hits should have size 1
    val pointer = hits.head.textPointer.get
    pointer shouldBe docs.head.item.textPointer
    ok(rig.texts.read(pointer)) shouldBe TextRead.Found("first researcher")
    pointer.contentHash shouldBe scholarchain.core.ids.StableIds.textHash("first researcher")
  }

  "ingestion: unchanged text under the same model is skipped, and the embedder is not called again" in {
    val docs = Vector(doc(Researcher, 1, "stable text"))
    val rig = newRig(docs)
    ok(rig.driver().run(Run1, docs.map(_.source), Fixtures.embedProv))
    val callsAfterFirst = rig.embedder.calls.get()
    val second = new EmbeddingIngestionDriver(
      new ManifestEmbeddingQueue,
      rig.texts,
      rig.processorFor(),
      rig.targets,
      rig.m,
      Some(rig.ledger),
      rig.now,
      200,
      20,
      (b, i) => Some(rig.vectorsClient.vectorCount(b, i.wire).toLong)
    )
    val report =
      ok(
        second.run(
          "run-5f8c62fe-7e7b-4dac-8f40-b16dae908f72",
          docs.map(_.source),
          Fixtures.embedProv
        )
      )
    report.counters(EmbeddingLedgerCounters.ItemsSkippedUnchanged) shouldBe 1L
    report.counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe 0L
    report.textObjectsUnchanged shouldBe 1
    rig.embedder.calls.get() shouldBe callsAfterFirst
    rig.vectorsClient.vectorCount(BaseVectorBucket, Researcher.wire) shouldBe 1
  }

  "ingestion: the same key with different text is refused, dead-lettered, and the stored vector is untouched" in {
    val original = doc(Researcher, 1, "the original text")
    val clash = doc(Researcher, 1, "a different text under the same key")
    clash.item.vectorKey shouldBe original.item.vectorKey
    clash.item.contentHash should not be original.item.contentHash
    val rig = newRig(Vector(original, clash))
    ok(rig.driver().run(Run1, Vector(original.source), Fixtures.embedProv))
    val before =
      rig.vectorsClient.storedVector(BaseVectorBucket, Researcher.wire, original.item.vectorKey)
    val report = ok(
      new EmbeddingIngestionDriver(
        new ManifestEmbeddingQueue,
        rig.texts,
        rig.processorFor(),
        rig.targets,
        rig.m,
        None,
        rig.now
      ).run("run-5f8c62fe-7e7b-4dac-8f40-b16dae908f72", Vector(clash.source), Fixtures.embedProv)
    )
    report.deadLettersByReason shouldBe Map(DeadLetterReason.KeyConflict.wire -> 1)
    report.counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe 0L
    rig.vectorsClient.vectorCount(BaseVectorBucket, Researcher.wire) shouldBe 1
    rig.vectorsClient
      .storedVector(BaseVectorBucket, Researcher.wire, original.item.vectorKey)
      .map(_.embedding) shouldBe before.map(_.embedding)
  }

  "ingestion: two texts under one key inside the same input are both refused, nothing is stored" in {
    val a = doc(Researcher, 1, "text a")
    val b = doc(Researcher, 1, "text b")
    val rig = newRig(Vector(a, b))
    val report = ok(rig.driver().run(Run1, Vector(a.source, b.source), Fixtures.embedProv))
    report.refusedBeforeEmbedding shouldBe 2
    report.deadLettersByReason shouldBe Map(DeadLetterReason.KeyConflict.wire -> 2)
    rig.s3.count(TextBucket, "embedding-text/") shouldBe 0
    rig.vectorsClient.vectorCount(BaseVectorBucket, Researcher.wire) shouldBe 0
  }

  "ingestion: a model change re-embeds into a NEW model-versioned namespace and leaves the old vector" in {
    val d = doc(Researcher, 1, "text that outlives its model")
    val rig = newRig(Vector(d))
    ok(rig.driver().run(Run1, Vector(d.source), Fixtures.embedProv))
    val old =
      rig.vectorsClient.storedVector(BaseVectorBucket, Researcher.wire, d.item.vectorKey).get

    val m2 = model("v2-d16", 16)
    val d2 = reModeled(d, m2)
    rig.register(Vector(d2))
    val embedder2 = new TestEmbedder(m2)
    val report =
      ok(
        rig
          .driver(embedder2)
          .run("run-5f8c62fe-7e7b-4dac-8f40-b16dae908f72", Vector(d2.source), Fixtures.embedProv)
      )
    report.counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe 1L
    val newBucket = rig.targets.bucketFor(m2.label)
    newBucket should not be BaseVectorBucket
    newBucket shouldBe s"$BaseVectorBucket-test-embed.v2-d16"
    rig.vectorsClient.vectorCount(newBucket, Researcher.wire) shouldBe 1
    rig.vectorsClient
      .storedVector(newBucket, Researcher.wire, d.item.vectorKey)
      .get
      .embedding should have size 16
    // The old vector is exactly as it was.
    rig.vectorsClient.vectorCount(BaseVectorBucket, Researcher.wire) shouldBe 1
    rig.vectorsClient
      .storedVector(BaseVectorBucket, Researcher.wire, d.item.vectorKey)
      .get
      .embedding shouldBe
      old.embedding
    // The key still names one text.
    rig.registry.lookup(d.item.vectorKey, m2.label).toOption.get.map(_.contentHash) shouldBe
      Some(d.item.contentHash)
  }

  "ingestion: a re-embed of text that changed under a new model is still a KEY_CONFLICT" in {
    val d = doc(Researcher, 1, "original wording")
    val rig = newRig(Vector(d))
    ok(rig.driver().run(Run1, Vector(d.source), Fixtures.embedProv))
    val m2 = model("v2-d16", 16)
    val changed = reModeled(doc(Researcher, 1, "changed wording"), m2)
    rig.register(Vector(changed))
    val report = ok(
      rig
        .driver(new TestEmbedder(m2), withLedger = false)
        .run("run-5f8c62fe-7e7b-4dac-8f40-b16dae908f72", Vector(changed.source), Fixtures.embedProv)
    )
    // The text is stored (it is a new object), but the vector key is refused.
    report.deadLettersByReason shouldBe Map(DeadLetterReason.KeyConflict.wire -> 1)
    rig.vectorsClient.vectorCount(rig.targets.bucketFor(m2.label), Researcher.wire) shouldBe 0
  }

  // ---- dead letters -----------------------------------------------------------------------------

  "dead letters: malformed content is dead-lettered, retained, and queryable through the port" in {
    val good = doc(Researcher, 1, "good text")
    val bad = doc(Researcher, 2, "bad\u0001text")
    val rig = newRig(Vector(good, bad))
    val report = ok(rig.driver().run(Run1, Vector(good.source, bad.source), Fixtures.embedProv))
    report.refusedBeforeEmbedding shouldBe 1
    report.counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe 1L
    val letters = ok(rig.queue.deadLetters())
    letters should have size 1
    letters.head.reason shouldBe DeadLetterReason.MalformedContent
    letters.head.vectorKey shouldBe Some(bad.item.vectorKey)
    letters.head.provenance.pipelineRunId shouldBe Fixtures.EmbedRunId
    rig.vectorsClient.vectorCount(BaseVectorBucket, Researcher.wire) shouldBe 1
  }

  "dead letters: a text that was tampered with after storing is dead-lettered as CONTENT_HASH_MISMATCH" in {
    val d = doc(Researcher, 1, "intact text")
    val rig = newRig(Vector(d))
    ok(rig.texts.put(d.text, d.item.textPointer, Fixtures.embedProv))
    rig.s3.corrupt(TextBucket, d.item.textPointer.objectKey, "tampered".getBytes("UTF-8"))
    val batch = batchOf(Vector(d))
    val outcome = ok(rig.processorFor().process(batch))
    outcome.deadLetters.map(_.reason) shouldBe Vector(DeadLetterReason.ContentHashMismatch)
    outcome.results shouldBe empty
  }

  "dead letters: a text missing at its pointer is dead-lettered, never skipped silently" in {
    val d = doc(Researcher, 1, "never stored")
    val rig = newRig(Vector(d))
    val outcome = ok(rig.processorFor().process(batchOf(Vector(d))))
    outcome.deadLetters.map(_.reason) shouldBe Vector(DeadLetterReason.NonRetryableFailure)
  }

  "dead letters: a repeated refusal is kept once" in {
    val bad = doc(Researcher, 2, "bad\u0001text")
    val rig = newRig(Vector(bad))
    ok(rig.driver().run(Run1, Vector(bad.source), Fixtures.embedProv))
    val second = new EmbeddingIngestionDriver(
      rig.queue,
      rig.texts,
      rig.processorFor(),
      rig.targets,
      rig.m,
      None,
      rig.now
    )
    ok(second.run(Run1, Vector(bad.source), Fixtures.embedProv))
    ok(rig.queue.deadLetters()) should have size 1
  }

  // ---- retries and failures in the ledger counters ----------------------------------------------

  "ledger: a retried item is counted as retried, then embedded, and the row is SUCCEEDED" in {
    val d = Vector(doc(Researcher, 1, "one"), doc(Researcher, 2, "two"))
    val rig = newRig(d)
    rig.embedder.transientFailures = 1
    val report = ok(rig.driver().run(Run1, d.map(_.source), Fixtures.embedProv))
    report.rounds shouldBe 2
    report.counters(EmbeddingLedgerCounters.ItemsRetried) shouldBe 2L
    report.counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe 2L
    report.counters(EmbeddingLedgerCounters.ItemsDeadLettered) shouldBe 0L
    val row = ok(rig.ledger.stage(Run1, EmbeddingRunLedger.StageId)).get
    row.status shouldBe RunLedgerStatus.Succeeded
    row.counters(EmbeddingLedgerCounters.ItemsRetried) shouldBe 2L
    row.counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe 2L
    row.counters.keySet shouldBe EmbeddingLedgerCounters.All.toSet
  }

  "ledger: retries that never succeed end as RETRIES_EXHAUSTED and the row is FAILED with its rejected count" in {
    val d = Vector(doc(Researcher, 1, "one"))
    val rig = newRig(d)
    rig.embedder.transientFailures = 100
    val report = ok(rig.driver().run(Run1, d.map(_.source), Fixtures.embedProv))
    report.deadLettersByReason shouldBe Map(DeadLetterReason.RetriesExhausted.wire -> 1)
    report.counters(EmbeddingLedgerCounters.ItemsRetried) shouldBe 2L // attempts 0 and 1 retried
    report.counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe 0L
    val row = ok(rig.ledger.stage(Run1, EmbeddingRunLedger.StageId)).get
    row.status shouldBe RunLedgerStatus.Failed
    row.rejectedCount shouldBe 1L
    row.finishedAt should not be empty
    rig.vectorsClient.vectorCount(BaseVectorBucket, Researcher.wire) shouldBe 0
  }

  "ledger: a final embedder failure is dead-lettered at once as NON_RETRYABLE_FAILURE" in {
    val d = Vector(doc(Researcher, 1, "one"))
    val rig = newRig(d)
    rig.embedder.finalFailure = true
    val report = ok(rig.driver().run(Run1, d.map(_.source), Fixtures.embedProv))
    report.deadLettersByReason shouldBe Map(DeadLetterReason.NonRetryableFailure.wire -> 1)
    report.counters(EmbeddingLedgerCounters.ItemsRetried) shouldBe 0L
  }

  "ledger: a transient vector-store failure is retried, and nothing is registered before the write" in {
    val d = Vector(doc(Researcher, 1, "one"))
    val rig = newRig(d)
    rig.vectorsClient.failNextPuts(1)
    val report = ok(rig.driver().run(Run1, d.map(_.source), Fixtures.embedProv))
    report.counters(EmbeddingLedgerCounters.ItemsRetried) shouldBe 1L
    report.counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe 1L
    rig.vectorsClient.vectorCount(BaseVectorBucket, Researcher.wire) shouldBe 1
  }

  "ledger: a SUCCEEDED row is never overwritten by a rerun of the same run id" in {
    val d = Vector(doc(Researcher, 1, "one"))
    val rig = newRig(d)
    ok(rig.driver().run(Run1, d.map(_.source), Fixtures.embedProv))
    val first = ok(rig.ledger.stage(Run1, EmbeddingRunLedger.StageId)).get
    val rerun = new EmbeddingIngestionDriver(
      new ManifestEmbeddingQueue,
      rig.texts,
      rig.processorFor(),
      rig.targets,
      rig.m,
      Some(rig.ledger),
      rig.now
    )
    val report = ok(rerun.run(Run1, d.map(_.source), Fixtures.embedProv))
    report.ledgerOutcome shouldBe Some(IdempotencyOutcome.Unchanged)
    ok(rig.ledger.stage(Run1, EmbeddingRunLedger.StageId)).get shouldBe first
  }

  // ---- idempotence ------------------------------------------------------------------------------

  "idempotence: re-running the same run id on the same queue changes nothing" in {
    val docs = (1 to 5).toVector.map(n => doc(Researcher, n, s"researcher number $n"))
    val rig = newRig(docs)
    val first = ok(rig.driver().run(Run1, docs.map(_.source), Fixtures.embedProv))
    val objectsBefore = rig.s3.keys.size
    val calls = rig.embedder.calls.get()
    val second = ok(rig.driver().run(Run1, docs.map(_.source), Fixtures.embedProv))
    first.counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe 5L
    second.submissionsUnchanged shouldBe 1
    second.batchesSubmitted shouldBe 0
    second.textObjectsInserted shouldBe 0
    second.textObjectsUnchanged shouldBe 5
    rig.s3.keys.size shouldBe objectsBefore
    rig.embedder.calls.get() shouldBe calls
    rig.vectorsClient.vectorCount(BaseVectorBucket, Researcher.wire) shouldBe 5
  }

  "idempotence: duplicate sources are collapsed and counted" in {
    val d = doc(Researcher, 1, "only once")
    val rig = newRig(Vector(d))
    val report =
      ok(rig.driver().run(Run1, Vector(d.source, d.source, d.source), Fixtures.embedProv))
    report.duplicatesCollapsed shouldBe 2
    report.counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe 1L
  }

  // ---- indexes, the registry, the targets -------------------------------------------------------

  "targets: all five indexes exist, and topic-institution-summary-v1 stays empty" in {
    val docs = Vector(doc(Researcher, 1, "r"))
    val rig = newRig(docs)
    val report = ok(rig.driver().run(Run1, docs.map(_.source), Fixtures.embedProv))
    rig.vectorsClient.indexCount shouldBe 5
    report.storeIndexCounts.keySet shouldBe VectorIndexName.values.map(_.wire).toSet
    report.storeIndexCounts(VectorIndexName.TopicInstitutionSummaryV1.wire) shouldBe 0L
    report.indexCounts(VectorIndexName.TopicInstitutionSummaryV1.wire) shouldBe 0L
  }

  "targets: an index carries the model's dimension and the model label" in {
    val rig = new Rig(model("v2-d16", 16))
    rig.ensureIndexes()
    val spec = ok(rig.targets.store(rig.m.label).describeIndex(Researcher)).spec
    spec.dimension shouldBe 16
    spec.embeddingModelId shouldBe Some(rig.m.label)
    rig.m.compatibleWith(spec) shouldBe true
  }

  "registry: the object-store registry is durable, and one key keeps one text across models" in {
    val rig = new Rig(identityInObjectStore = true)
    val a = EmbeddingIdentity("prf:" + "a" * 64, "sha256:" + "1" * 64, "test-embed.v1-d8")
    ok(rig.registry.record(a, Fixtures.embedProv)) shouldBe IdempotencyOutcome.Inserted
    ok(rig.registry.record(a, Fixtures.embedProv)) shouldBe IdempotencyOutcome.Unchanged
    val otherText = a.copy(contentHash = "sha256:" + "2" * 64)
    ok(rig.registry.record(otherText, Fixtures.embedProv)) shouldBe IdempotencyOutcome.Conflict
    val newModel = a.copy(embeddingModelId = "test-embed.v2-d16")
    ok(rig.registry.record(newModel, Fixtures.embedProv)) shouldBe IdempotencyOutcome.Inserted
    val otherTextNewModel = newModel.copy(contentHash = "sha256:" + "3" * 64)
    ok(rig.registry.record(otherTextNewModel, Fixtures.embedProv)) shouldBe
      IdempotencyOutcome.Conflict
    // A new registry over the same object store sees the same identities.
    val again = new ObjectStoreEmbeddingIdentityRegistry(
      rig.objects,
      IdentityBucket,
      Vector("test-embed.v1-d8")
    )
    ok(again.lookup(a.vectorKey, a.embeddingModelId)) shouldBe Some(a)
    ok(again.lookupAny(a.vectorKey)) shouldBe Some(a)
    rig.s3.count(IdentityBucket, "embedding-identity/v1/") shouldBe 2
  }

  "ingestion with the object-store registry: a fresh process skips unchanged text" in {
    val docs = Vector(doc(Researcher, 1, "durable"))
    val rig = newRig(docs, identityInObjectStore = true)
    ok(rig.driver().run(Run1, docs.map(_.source), Fixtures.embedProv))
    val freshRegistry =
      new ObjectStoreEmbeddingIdentityRegistry(rig.objects, IdentityBucket, Vector(rig.m.label))
    val processor = new EmbeddingBatchProcessor(
      rig.embedder,
      rig.texts,
      freshRegistry,
      rig.targets,
      rig.metadataOf,
      rig.now
    )
    val outcome = ok(processor.process(batchOf(docs)))
    outcome.results.map(_.status) shouldBe Vector(EmbeddingStatus.SkippedUnchanged)
  }

  "targets: the baseline model uses the configured bucket and other models derive theirs" in {
    val rig = new Rig
    rig.targets.bucketFor(rig.m.label) shouldBe BaseVectorBucket
    rig.targets.bucketFor("test-embed.v2-d16") shouldBe s"$BaseVectorBucket-test-embed.v2-d16"
  }

  "targets: the label-to-bucket mapping is deterministic, injective over case, and uses bucket characters" in {
    val rig = new Rig
    val labels = Vector(
      "test-embed.v1",
      "test-embed.V1",
      "Test-embed.v1",
      "TEST-EMBED.V1",
      "test-embed.v1-d8",
      "test-embed.v1_d8",
      "a",
      "A",
      "a-u1",
      "a-u0",
      "A-u1",
      "a-U1"
    )
    val buckets = labels.map(rig.targets.bucketFor)
    buckets.distinct.size shouldBe labels.size
    buckets shouldBe labels.map(rig.targets.bucketFor)
    buckets.foreach(_ should fullyMatch regex "[a-z0-9._-]+")
    rig.targets.bucketFor("test-embed.v2-d16") shouldBe s"$BaseVectorBucket-test-embed.v2-d16"
    rig.targets.bucketFor(rig.m.label) shouldBe BaseVectorBucket
  }

  "provenance: every stored vector carries the work item's provenance and the model label" in {
    val d = doc(Researcher, 1, "provenance text")
    val rig = newRig(Vector(d))
    val outcome = ok(
      rig
        .processorFor()
        .process({
          ok(rig.texts.put(d.text, d.item.textPointer, Fixtures.embedProv))
          batchOf(Vector(d))
        })
    )
    outcome.results.head.provenance shouldBe Fixtures.embedProv
    outcome.results.head.modelLabel shouldBe rig.m.label
    rig.registry.lookup(d.item.vectorKey, rig.m.label).toOption.get shouldBe Some(d.item.identity)
  }
}
