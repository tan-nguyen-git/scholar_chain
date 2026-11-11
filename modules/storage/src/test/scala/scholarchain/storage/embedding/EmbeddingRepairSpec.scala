package scholarchain.storage.embedding

import org.scalatest.freespec.AnyFreeSpec
import org.scalatest.matchers.should.Matchers
import scholarchain.core.Fixtures
import scholarchain.core.model.{
  DeadLetterReason,
  EmbeddingBatchManifest,
  EmbeddingLedgerCounters,
  RunLedgerStatus,
  VectorIndexName
}
import scholarchain.core.ports.{StorageErrorKind, StorageResult}
import scholarchain.storage.embedding.EmbeddingKit.*

/**
 * Phase 8 repair contract tests (decision 19): resubmission after exhausted retries, the ledger
 * status rule and immutability, dead-letter attempt counts, many-batch ingestion and the lease
 * release. In-memory fakes only; no AWS.
 */
final class EmbeddingRepairSpec extends AnyFreeSpec with Matchers {
  private val Run1 = "run-1c0d9a52-3f1e-4b6a-8d2b-7e5f4a3b2c11"
  private val Run2 = "run-2d1e0b63-4a2f-4c7b-9e3c-8f6a5b4c3d22"
  private val Community = VectorIndexName.CollaborationCommunityV1
  private val Researcher = VectorIndexName.ResearcherProfileV1

  private def ok[A](r: StorageResult[A]): A =
    r.fold(e => throw new AssertionError(e.render), identity)

  private def rigFor(docs: Vector[Doc]): Rig = {
    val rig = new Rig()
    rig.register(docs)
    rig
  }

  private def row(rig: Rig, runId: String) =
    ok(rig.ledger.stage(runId, EmbeddingRunLedger.StageId)).get

  "D2: a round that exhausted its retries can be resubmitted and then embeds the items" in {
    val docs = (1 to 3).toVector.map(n => doc(Researcher, n, s"recoverable text $n"))
    val rig = rigFor(docs)
    rig.embedder.transientFailures = 1000
    val failed = ok(rig.driver().run(Run1, docs.map(_.source), Fixtures.embedProv))
    failed.deadLettersByReason shouldBe Map(DeadLetterReason.RetriesExhausted.wire -> 3)
    row(rig, Run1).status shouldBe RunLedgerStatus.Failed
    rig.embedder.transientFailures = 0
    val later = ok(rig.driver().run(Run2, docs.map(_.source), Fixtures.embedProv))
    later.batchesSubmitted shouldBe 1
    later.counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe 3L
    row(rig, Run2).status shouldBe RunLedgerStatus.Succeeded
    rig.vectorsClient.vectorCount(rig.targets.bucketFor(rig.m.label), Researcher.wire) shouldBe 3
    // A genuinely completed round is still idempotent.
    val again = ok(rig.driver().run(Run2, docs.map(_.source), Fixtures.embedProv))
    again.submissionsUnchanged shouldBe 1
    again.batchesSubmitted shouldBe 0
    again.counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe 0L
  }

  "D2: a resubmission of an identical still-open round stays UNCHANGED (queue)" in {
    val docs = Vector(doc(Researcher, 1, "open text"))
    val queue = new ManifestEmbeddingQueue
    val batch = Fixtures.ok(
      EmbeddingBatchManifest.create(
        model(),
        docs.map(_.item),
        "2026-11-10T09:00:00Z",
        Fixtures.embedProv
      )
    )
    ok(queue.submit(batch)).outcome.toString shouldBe "Inserted"
    ok(queue.submit(batch)).outcome.toString shouldBe "Unchanged"
  }

  "D2: submissions Unchanged while items remain unembedded is FAILED, never SUCCEEDED" in {
    val docs = Vector(doc(Researcher, 1, "leased elsewhere"))
    val rig = rigFor(docs)
    val batch = Fixtures.ok(
      EmbeddingBatchManifest.create(
        rig.m,
        docs.map(_.item),
        "2026-11-10T09:00:00Z",
        Fixtures.embedProv
      )
    )
    ok(rig.queue.submit(batch))
    ok(rig.queue.next()) shouldBe Some(batch) // another worker holds the lease
    val report = ok(rig.driver().run(Run1, docs.map(_.source), Fixtures.embedProv))
    report.submissionsUnchanged shouldBe 1
    report.counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe 0L
    row(rig, Run1).status shouldBe RunLedgerStatus.Failed
  }

  "ledger: a FAILED row is not overwritten by a no-work FAILED rerun, and a SUCCEEDED row is immutable" in {
    val rig = new Rig()
    val prov = Fixtures.embedProv
    val counters = EmbeddingLedgerCounters.All.map(_ -> 2L).toMap
    val zeros = EmbeddingLedgerCounters.All.map(_ -> 0L).toMap
    def rec(status: RunLedgerStatus, c: Map[String, Long], rejected: Long) =
      ok(
        EmbeddingRunLedger
          .record(
            rig.ledger,
            Run1,
            status,
            "2026-11-10T10:00:00Z",
            "2026-11-10T10:00:05Z",
            c,
            rejected,
            prov
          )
      )
    rec(RunLedgerStatus.Failed, counters, 2L)
    rec(RunLedgerStatus.Failed, zeros, 0L).toString shouldBe "Unchanged"
    row(rig, Run1).counters shouldBe counters
    row(rig, Run1).status shouldBe RunLedgerStatus.Failed
    rec(RunLedgerStatus.Succeeded, counters, 0L)
    row(rig, Run1).status shouldBe RunLedgerStatus.Succeeded
    rec(RunLedgerStatus.Failed, counters, 2L).toString shouldBe "Unchanged"
    row(rig, Run1).status shouldBe RunLedgerStatus.Succeeded
  }

  "ledger: the same run id, failed then rerun healthy, ends SUCCEEDED with the real counters" in {
    val docs = Vector(doc(Researcher, 1, "one"), doc(Researcher, 2, "two"))
    val rig = rigFor(docs)
    rig.embedder.transientFailures = 1000
    ok(rig.driver().run(Run1, docs.map(_.source), Fixtures.embedProv))
    row(rig, Run1).status shouldBe RunLedgerStatus.Failed
    rig.embedder.transientFailures = 0
    ok(rig.driver().run(Run1, docs.map(_.source), Fixtures.embedProv))
    row(rig, Run1).status shouldBe RunLedgerStatus.Succeeded
    row(rig, Run1).counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe 2L
    // And a further rerun of the same run id leaves it alone.
    ok(rig.driver().run(Run1, docs.map(_.source), Fixtures.embedProv))
    row(rig, Run1).status shouldBe RunLedgerStatus.Succeeded
    row(rig, Run1).counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe 2L
  }

  "ledger: the FAILED rule by reason" in {
    def letterOf(reason: DeadLetterReason) =
      Fixtures.ok(
        scholarchain.core.model.EmbeddingDeadLetter
          .forItem(
            doc(Researcher, 1, "x").item,
            reason,
            "d",
            0,
            "2026-11-10T10:00:00Z",
            Fixtures.embedProv
          )
      )
    val inputRefusals = Set(
      DeadLetterReason.MalformedContent,
      DeadLetterReason.EmptyText,
      DeadLetterReason.OversizeText,
      DeadLetterReason.ContentHashMismatch,
      DeadLetterReason.UnknownIndex,
      DeadLetterReason.KeyConflict
    )
    DeadLetterReason.values.foreach { reason =>
      val expected =
        if (inputRefusals(reason)) RunLedgerStatus.Succeeded else RunLedgerStatus.Failed
      withClue(reason.wire + ": ") {
        EmbeddingRunLedger.statusOf(Vector(letterOf(reason)), 0) shouldBe expected
      }
    }
    EmbeddingRunLedger.statusOf(Vector.empty, 0) shouldBe RunLedgerStatus.Succeeded
    EmbeddingRunLedger.statusOf(Vector.empty, 1) shouldBe RunLedgerStatus.Failed
  }

  "ledger: a final embedder failure makes the run FAILED" in {
    val docs = Vector(doc(Researcher, 1, "refused"))
    val rig = rigFor(docs)
    rig.embedder.finalFailure = true
    ok(rig.driver().run(Run1, docs.map(_.source), Fixtures.embedProv))
    row(rig, Run1).status shouldBe RunLedgerStatus.Failed
  }

  "ledger: input refusals alone keep the run SUCCEEDED" in {
    val docs = Vector(doc(Researcher, 1, "fine"), doc(Researcher, 2, "bad\u0001text"))
    val rig = rigFor(docs)
    ok(rig.driver().run(Run1, docs.map(_.source), Fixtures.embedProv))
    row(rig, Run1).status shouldBe RunLedgerStatus.Succeeded
  }

  "ledger: ITEMS_SUBMITTED counts each item once across retry rounds" in {
    val docs = Vector(doc(Researcher, 1, "one"), doc(Researcher, 2, "two"))
    val rig = rigFor(docs)
    rig.embedder.transientFailures = 2 // fails the first two calls: three rounds for the batch
    val report = ok(rig.driver().run(Run1, docs.map(_.source), Fixtures.embedProv))
    report.rounds shouldBe 3
    report.counters(EmbeddingLedgerCounters.ItemsSubmitted) shouldBe 2L
    report.counters(EmbeddingLedgerCounters.ItemsRetried) shouldBe 4L
    report.counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe 2L
  }

  "attempts: total failed embedder calls including the last; 0 for a refusal before any call" in {
    // exhausted: three failed calls
    val a = Vector(doc(Researcher, 1, "never works"))
    val rigA = rigFor(a)
    rigA.embedder.transientFailures = 1000
    ok(rigA.driver().run(Run1, a.map(_.source), Fixtures.embedProv))
    ok(rigA.queue.deadLetters()).map(_.attempts).distinct shouldBe Vector(3)
    // final failure on the first call: one attempt
    val rigB = rigFor(a)
    rigB.embedder.finalFailure = true
    ok(rigB.driver().run(Run1, a.map(_.source), Fixtures.embedProv))
    ok(rigB.queue.deadLetters()).map(_.attempts).distinct shouldBe Vector(1)
    // malformed text: refused before any call
    val m = Vector(doc(Researcher, 2, "bad\u0002text"))
    val rigC = rigFor(m)
    ok(rigC.driver().run(Run1, m.map(_.source), Fixtures.embedProv))
    ok(rigC.queue.deadLetters()).map(_.attempts).distinct shouldBe Vector(0)
    rigC.embedder.calls.get shouldBe 0
  }

  "driver: more than 4,000 items (more than twenty batches) ingest without LimitExceeded" in {
    val docs = (1 to 4200).toVector.map(n => doc(Community, n, s"community text number $n"))
    val rig = rigFor(docs)
    val report = ok(rig.driver(batchSize = 200).run(Run1, docs.map(_.source), Fixtures.embedProv))
    report.batchesSubmitted shouldBe 21
    report.rounds shouldBe 21
    report.counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe 4200L
    report.counters(EmbeddingLedgerCounters.ItemsSubmitted) shouldBe 4200L
    row(rig, Run1).status shouldBe RunLedgerStatus.Succeeded
    rig.queue.pendingBatches() shouldBe Right(0L)
  }

  private def driverWith(rig: Rig, processorModelVersion: String, maxRounds: Int) = {
    val port =
      if (processorModelVersion == rig.m.modelVersion) rig.embedder
      else new TestEmbedder(model(processorModelVersion))
    new EmbeddingIngestionDriver(
      rig.queue,
      rig.texts,
      rig.processorFor(port),
      rig.targets,
      rig.m,
      Some(rig.ledger),
      rig.now,
      200,
      maxRounds
    )
  }

  "driver: a failure in process releases the lease, and the batch is pending again" in {
    val docs = Vector(doc(Researcher, 1, "stuck"))
    val rig = rigFor(docs)
    val result = driverWith(rig, "other-d8", 20).run(Run1, docs.map(_.source), Fixtures.embedProv)
    result.isLeft shouldBe true
    rig.queue.leasedBatches shouldBe 0L
    ok(rig.queue.pendingBatches()) shouldBe 1L
  }

  "driver: maxRounds bounds retry rounds and the lease is released when the limit is hit" in {
    val deep = doc(Researcher, 1, "deep")
    val fresh = Vector(doc(Researcher, 2, "fresh"))
    val rig = rigFor(deep +: fresh)
    // A batch already retried past the bound (as an earlier, differently configured run left it).
    val batch = Fixtures.ok(
      EmbeddingBatchManifest.create(
        rig.m,
        Vector(deep.item.retried.retried.retried),
        "2026-11-10T09:00:00Z",
        Fixtures.embedProv
      )
    )
    ok(rig.queue.submit(batch))
    val driver = new EmbeddingIngestionDriver(
      rig.queue,
      rig.texts,
      rig.processorFor(rig.embedder, 2),
      rig.targets,
      rig.m,
      Some(rig.ledger),
      rig.now,
      200,
      2
    )
    val result = driver.run(Run1, fresh.map(_.source), Fixtures.embedProv)
    result.left.toOption.get.kind shouldBe StorageErrorKind.LimitExceeded
    rig.queue.leasedBatches shouldBe 0L
  }

  "R4: maxRounds below the processor's maxAttempts is refused at construction" in {
    val rig = rigFor(Vector.empty)
    def build(maxRounds: Int, maxAttempts: Int) =
      new EmbeddingIngestionDriver(
        rig.queue,
        rig.texts,
        rig.processorFor(rig.embedder, maxAttempts),
        rig.targets,
        rig.m,
        None,
        rig.now,
        200,
        maxRounds
      )
    val e = intercept[IllegalArgumentException](build(2, 3))
    e.getMessage should include("maxRounds (2) must be >= the processor's maxAttempts (3)")
    noException should be thrownBy build(3, 3)
    noException should be thrownBy build(20, 3)
  }

  "R2: a metadata function that throws releases the lease and reports only the class name" in {
    val docs = Vector(doc(Researcher, 1, "boom"))
    val rig = rigFor(docs)
    val processor = new EmbeddingBatchProcessor(
      rig.embedder,
      rig.texts,
      rig.registry,
      rig.targets,
      _ => throw new IllegalStateException("super-secret-value"),
      rig.now,
      3
    )
    val driver = new EmbeddingIngestionDriver(
      rig.queue,
      rig.texts,
      processor,
      rig.targets,
      rig.m,
      Some(rig.ledger),
      rig.now
    )
    val result = driver.run(Run1, docs.map(_.source), Fixtures.embedProv)
    val err = result.left.toOption.get
    err.render should include("IllegalStateException")
    err.render should not include "super-secret-value"
    rig.queue.leasedBatches shouldBe 0L
    ok(rig.queue.pendingBatches()) shouldBe 1L
  }

  "R1: a rerun of a stuck FAILED run reports FAILED and unembedded, though its counters are zero" in {
    val docs = Vector(doc(Researcher, 1, "stuck non-retryable"))
    val rig = rigFor(docs)
    rig.embedder.finalFailure = true
    val first = ok(rig.driver().run(Run1, docs.map(_.source), Fixtures.embedProv))
    first.status shouldBe RunLedgerStatus.Failed
    val rerun = ok(rig.driver().run(Run1, docs.map(_.source), Fixtures.embedProv))
    rerun.counters.values.forall(_ == 0L) shouldBe true
    rerun.status shouldBe RunLedgerStatus.Failed
    rerun.unembedded should be > 0
    rerun.ledgerOutcome.map(_.toString) shouldBe Some("Unchanged")
    rerun.render should include("status=FAILED")
    rerun.render should include(s"unembedded=${rerun.unembedded}")
    val healthy = ok(rig.driver().run(Run2, Vector.empty, Fixtures.embedProv))
    healthy.status shouldBe RunLedgerStatus.Succeeded
    healthy.unembedded shouldBe 0
  }
}
