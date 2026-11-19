package scholarchain.storage.embedding

import org.scalatest.freespec.AnyFreeSpec
import org.scalatest.matchers.should.Matchers
import scholarchain.core.Fixtures
import scholarchain.core.model.{
  DeadLetterReason,
  EmbeddingIdentity,
  EmbeddingLedgerCounters,
  EmbeddingResult,
  EmbeddingStatus,
  IdempotencyOutcome,
  Provenance,
  RunLedgerStatus,
  VectorIndexName,
  VectorRecord
}
import scholarchain.core.ports.{StorageErrorKind, StorageResult}
import scholarchain.storage.embedding.EmbeddingKit.*
import scholarchain.storage.fakes.FakeS3VectorsClient
import software.amazon.awssdk.services.s3vectors.model.{GetVectorsRequest, PutVectorsRequest}
import software.amazon.awssdk.services.s3vectors.model.S3VectorsException

/**
 * Phase 15 (S09) contract tests: the S3 Vectors request limits (GetVectors 100 keys, PutVectors 500
 * vectors per call, enforced by the fake), the crash window between the vector write and the
 * identity registration, and the permission failure of the identity lookup. In-memory fakes only.
 */
final class EmbeddingCrashRecoverySpec extends AnyFreeSpec with Matchers {
  private val Run1 = "run-1c0d9a52-3f1e-4b6a-8d2b-7e5f4a3b2c11"
  private val Run2 = "run-2d1e0b63-4a2f-4c7b-9e3c-8f6a5b4c3d22"
  private val Run3 = "run-3e2f1c74-5b30-4d8c-8f4d-9a7b6c5d4e33"
  private val Researcher = VectorIndexName.ResearcherProfileV1

  private def ok[A](r: StorageResult[A]): A =
    r.fold(e => throw new AssertionError(e.render), identity)

  private def provOf(run: String): Provenance = Fixtures.embedProv.copy(pipelineRunId = run)

  /** The same documents as another pipeline run produced them: new run id in item and metadata. */
  private def asRun(docs: Vector[Doc], run: String): Vector[Doc] =
    docs.map(d =>
      d.copy(
        item = d.item.copy(provenance = provOf(run)),
        metadata = d.metadata.copy(runId = run)
      )
    )

  private def docsOf(n: Int, label: String = "text"): Vector[Doc] =
    (1 to n).toVector.map(i => doc(Researcher, i, s"$label $i"))

  private def driverWith(rig: Rig, registry: EmbeddingIdentityRegistry, embedder: TestEmbedder) = {
    val processor = new EmbeddingBatchProcessor(
      embedder,
      rig.texts,
      registry,
      rig.targets,
      rig.metadataOf,
      rig.now,
      3
    )
    new EmbeddingIngestionDriver(
      new ManifestEmbeddingQueue,
      rig.texts,
      processor,
      rig.targets,
      rig.m,
      None,
      rig.now,
      1000,
      20
    )
  }

  /** A registry whose write dies: the process was killed after the vector was stored. */
  private final class CrashingRegistry(inner: EmbeddingIdentityRegistry)
      extends EmbeddingIdentityRegistry {
    def lookup(k: String, m: String) = inner.lookup(k, m)
    def lookupAny(k: String) = inner.lookupAny(k)
    def lookupOther(k: String, m: String) = inner.lookupOther(k, m)
    def record(identity: EmbeddingIdentity, provenance: Provenance) =
      throw new RuntimeException("simulated crash between the vector write and the registry write")
  }

  private def n(counters: Map[String, Long], name: String): Long = counters.getOrElse(name, 0L)

  // ---- F2: the service limits ---------------------------------------------------------------

  "F2: the fake refuses 101 keys on GetVectors and 501 vectors on PutVectors with a 400 validation error" in {
    val client = new FakeS3VectorsClient
    val tooManyKeys = GetVectorsRequest.builder
      .vectorBucketName("b")
      .indexName("i")
      .keys((1 to 101).map(i => s"k$i").toArray*)
      .build
    val getError = intercept[S3VectorsException](client.getVectors(tooManyKeys))
    getError.statusCode shouldBe 400
    getError.awsErrorDetails.errorCode shouldBe "ValidationException"
    val tooMany = PutVectorsRequest.builder
      .vectorBucketName("b")
      .indexName("i")
      .vectors(
        (1 to 501)
          .map(i =>
            software.amazon.awssdk.services.s3vectors.model.PutInputVector.builder
              .key(s"k$i")
              .build
          )
          .toArray*
      )
      .build
    intercept[S3VectorsException](client.putVectors(tooMany)).statusCode shouldBe 400
    client.writes.get shouldBe 0
  }

  for (count <- Vector(128, 1000))
    s"F2: a $count-item batch is embedded and stored end to end within the limits, nothing is written twice" in {
      val docs = docsOf(count)
      val rig = new Rig()
      rig.register(docs)
      val report = ok(rig.driver(batchSize = 1000).run(Run1, docs.map(_.source), provOf(Run1)))
      report.status shouldBe RunLedgerStatus.Succeeded
      n(report.counters, EmbeddingLedgerCounters.ItemsEmbedded) shouldBe count.toLong
      n(report.counters, EmbeddingLedgerCounters.ItemsDeadLettered) shouldBe 0L
      val client = rig.vectorsClient
      client.vectorCount(rig.targets.bucketFor(rig.m.label), Researcher.wire) shouldBe count
      client.putSizes.toVector.forall(_ <= 500) shouldBe true
      client.putSizes.sum shouldBe count
      client.getSizes.toVector.forall(_ <= 100) shouldBe true
      client.writes.get shouldBe count
      client.writesByKey.values.toSet shouldBe Set(1)
      // A rerun under a new run id writes and embeds nothing.
      val puts = client.putSizes.size
      val calls = rig.embedder.calls.get
      // (A fresh queue: the first run's batch is acknowledged in the rig's queue, and a
      // resubmission of an identical batch is UNCHANGED, not new work.)
      val again = ok(
        driverWith(rig, rig.registry, rig.embedder)
          .run(Run2, asRun(docs, Run2).map(_.source), provOf(Run2))
      )
      n(again.counters, EmbeddingLedgerCounters.ItemsSkippedUnchanged) shouldBe count.toLong
      n(again.counters, IngestionReport.ItemsRecoveredFromCrash) shouldBe 0L
      client.putSizes.size shouldBe puts
      rig.embedder.calls.get shouldBe calls
      client.writes.get shouldBe count
    }

  "F2: lookupExisting splits 250 keys into GetVectors calls of 100, 100 and 50" in {
    val docs = docsOf(250)
    val rig = new Rig()
    rig.register(docs)
    ok(rig.driver(batchSize = 1000).run(Run1, docs.map(_.source), provOf(Run1)))
    val store = rig.targets.lookup(rig.m.label).get
    rig.vectorsClient.getSizes.clear()
    val found = ok(store.lookupExisting(Researcher, docs.map(_.item.vectorKey) :+ "prf:absent"))
    found.size shouldBe 250
    rig.vectorsClient.getSizes.toVector shouldBe Vector(100, 100, 51)
    found(docs.head.item.vectorKey).textPointer shouldBe Some(docs.head.item.textPointer)
    found(docs.head.item.vectorKey).embeddingModelId shouldBe Some(rig.m.label)
    found(docs.head.item.vectorKey).dimension shouldBe rig.m.dimension
  }

  "F2: S3VectorsStore.upsert of 500 vectors is one PutVectors call, and a repeat sends nothing" in {
    val docs = docsOf(500)
    val rig = new Rig()
    rig.register(docs)
    rig.ensureIndexes()
    val store = rig.targets.store(rig.m.label)
    val records = docs.map { d =>
      val vector = rig.embedder.embed(Vector(d.text)).toOption.get.head
      val result = Fixtures.ok(
        EmbeddingResult.create(
          d.item,
          EmbeddingStatus.Embedded,
          Some(vector),
          "2026-11-10T10:00:00Z",
          d.item.provenance
        )
      )
      Fixtures.ok(result.toVectorRecord(d.metadata))
    }
    val first = ok(store.upsert(Researcher, records))
    first.outcomes.inserted shouldBe 500L
    rig.vectorsClient.putSizes.toVector shouldBe Vector(500)
    rig.vectorsClient.getSizes.toVector shouldBe Vector(100, 100, 100, 100, 100)
    val second = ok(store.upsert(Researcher, records))
    second.outcomes.unchanged shouldBe 500L
    rig.vectorsClient.putSizes.toVector shouldBe Vector(500)
    rig.vectorsClient.writesByKey.values.toSet shouldBe Set(1)
    store.upsert(
      Researcher,
      records :+ records.head.copy(vectorKey = records.head.vectorKey)
    ) match {
      case Left(e) => e.kind shouldBe StorageErrorKind.InvalidRequest
      case Right(_) => fail("a batch above the core limit must be refused")
    }
    VectorRecord.MaxBatchRecords shouldBe 500
  }

  // ---- F1: the crash window -----------------------------------------------------------------

  "F1: a run killed between the vector write and the registry write is recovered by a rerun with a NEW run id: zero embed calls, zero vector writes, all registered" in {
    val docs = docsOf(120)
    val rig = new Rig()
    rig.register(docs)
    val crashing = new CrashingRegistry(new InMemoryEmbeddingIdentityRegistry)
    val dead = driverWith(rig, crashing, rig.embedder).run(Run1, docs.map(_.source), provOf(Run1))
    dead.isLeft shouldBe true
    val bucket = rig.targets.bucketFor(rig.m.label)
    rig.vectorsClient.vectorCount(bucket, Researcher.wire) shouldBe 120
    rig.embedder.calls.get shouldBe 1
    val writesAfterCrash = rig.vectorsClient.writes.get

    // A new process, a new run id, an empty registry, and a counting embedder.
    val newRun = asRun(docs, Run2)
    rig.register(newRun)
    val embedder2 = new TestEmbedder(rig.m)
    val registry2 = new InMemoryEmbeddingIdentityRegistry
    rig.vectorsClient.getSizes.clear()
    val report =
      ok(driverWith(rig, registry2, embedder2).run(Run2, newRun.map(_.source), provOf(Run2)))
    embedder2.calls.get shouldBe 0
    rig.vectorsClient.writes.get shouldBe writesAfterCrash
    rig.vectorsClient.putSizes.size shouldBe 1
    rig.vectorsClient.writesByKey.values.toSet shouldBe Set(1)
    registry2.size shouldBe 120
    report.status shouldBe RunLedgerStatus.Succeeded
    report.unembedded shouldBe 0
    n(report.counters, IngestionReport.ItemsRecoveredFromCrash) shouldBe 120L
    n(report.counters, EmbeddingLedgerCounters.ItemsSkippedUnchanged) shouldBe 120L
    n(report.counters, EmbeddingLedgerCounters.ItemsEmbedded) shouldBe 0L
    n(report.counters, EmbeddingLedgerCounters.ItemsDeadLettered) shouldBe 0L
    report.deadLettersByReason shouldBe Map.empty
    rig.vectorsClient.getSizes.toVector.forall(_ <= 100) shouldBe true

    // A third run, again with a new run id, is a plain SKIP_UNCHANGED: no lookup, no recovery.
    val lookups = rig.vectorsClient.getVectorsCalls.get
    val run3 = asRun(docs, Run3)
    rig.register(run3)
    val third =
      ok(driverWith(rig, registry2, embedder2).run(Run3, run3.map(_.source), provOf(Run3)))
    n(third.counters, EmbeddingLedgerCounters.ItemsSkippedUnchanged) shouldBe 120L
    n(third.counters, IngestionReport.ItemsRecoveredFromCrash) shouldBe 0L
    embedder2.calls.get shouldBe 0
    rig.vectorsClient.getVectorsCalls.get shouldBe lookups
    rig.vectorsClient.writes.get shouldBe writesAfterCrash
  }

  "F1: a vector of a different text under the same key is dead-lettered KEY_CONFLICT with no embed call and no write" in {
    val first = docsOf(3, "alpha")
    val rig = new Rig()
    rig.register(first)
    driverWith(rig, new CrashingRegistry(new InMemoryEmbeddingIdentityRegistry), rig.embedder)
      .run(Run1, first.map(_.source), provOf(Run1))
      .isLeft shouldBe true
    val writes = rig.vectorsClient.writes.get
    // The same keys now claim other texts: different pointers and hashes.
    val other = asRun(docsOf(3, "beta"), Run2)
    rig.register(other)
    val embedder2 = new TestEmbedder(rig.m)
    val registry2 = new InMemoryEmbeddingIdentityRegistry
    val report =
      ok(driverWith(rig, registry2, embedder2).run(Run2, other.map(_.source), provOf(Run2)))
    embedder2.calls.get shouldBe 0
    rig.vectorsClient.writes.get shouldBe writes
    registry2.size shouldBe 0
    report.deadLettersByReason shouldBe Map(DeadLetterReason.KeyConflict.wire -> 3)
    n(report.counters, IngestionReport.ItemsRecoveredFromCrash) shouldBe 0L
    // The stored vectors are exactly what the first run wrote.
    rig.vectorsClient.writesByKey.values.toSet shouldBe Set(1)
  }

  "F1: a clean run followed by a rerun with a new run id is SKIP_UNCHANGED and makes no call" in {
    val docs = docsOf(10)
    val rig = new Rig()
    rig.register(docs)
    val clean = ok(rig.driver().run(Run1, docs.map(_.source), provOf(Run1)))
    n(clean.counters, EmbeddingLedgerCounters.ItemsEmbedded) shouldBe 10L
    n(clean.counters, IngestionReport.ItemsRecoveredFromCrash) shouldBe 0L
    val calls = rig.embedder.calls.get
    val writes = rig.vectorsClient.writes.get
    val newRun = asRun(docs, Run2)
    rig.register(newRun)
    val again = ok(
      driverWith(rig, rig.registry, rig.embedder).run(Run2, newRun.map(_.source), provOf(Run2))
    )
    n(again.counters, EmbeddingLedgerCounters.ItemsSkippedUnchanged) shouldBe 10L
    n(again.counters, EmbeddingLedgerCounters.ItemsEmbedded) shouldBe 0L
    n(again.counters, IngestionReport.ItemsRecoveredFromCrash) shouldBe 0L
    rig.embedder.calls.get shouldBe calls
    rig.vectorsClient.writes.get shouldBe writes
  }

  "F1: recovery registers with the provenance of the recovering run and is idempotent" in {
    val docs = docsOf(2)
    val rig = new Rig(identityInObjectStore = true)
    rig.register(docs)
    driverWith(rig, new CrashingRegistry(rig.registry), rig.embedder)
      .run(Run1, docs.map(_.source), provOf(Run1))
      .isLeft shouldBe true
    rig.registry.lookup(docs.head.item.vectorKey, rig.m.label) shouldBe Right(None)
    val newRun = asRun(docs, Run2)
    rig.register(newRun)
    val calls = rig.embedder.calls.get
    val report = ok(rig.driver().run(Run2, newRun.map(_.source), provOf(Run2)))
    n(report.counters, IngestionReport.ItemsRecoveredFromCrash) shouldBe 2L
    rig.embedder.calls.get shouldBe calls
    ok(rig.registry.lookup(docs.head.item.vectorKey, rig.m.label)).isDefined shouldBe true
    ok(rig.registry.record(docs.head.item.identity, provOf(Run3))) shouldBe
      IdempotencyOutcome.Unchanged
  }

  // ---- F9: one read per label, and the permission hint ---------------------------------------

  "F9: the identity lookup reads the own label once, and each other label once" in {
    val rig = new Rig()
    val identity = doc(Researcher, 1, "x").item.identity
    val one =
      new ObjectStoreEmbeddingIdentityRegistry(rig.objects, IdentityBucket, Vector(rig.m.label))
    val before = rig.s3.getCalls.get
    ok(one.existingFor(identity)) shouldBe None
    rig.s3.getCalls.get - before shouldBe 1
    val two = new ObjectStoreEmbeddingIdentityRegistry(
      rig.objects,
      IdentityBucket,
      Vector(rig.m.label, "test-embed.v9-d8")
    )
    val before2 = rig.s3.getCalls.get
    ok(two.existingFor(identity)) shouldBe None
    rig.s3.getCalls.get - before2 shouldBe 2
  }

  private def s3Status(status: Int, code: String): RuntimeException =
    software.amazon.awssdk.services.s3.model.S3Exception.builder
      .message("the fake failed")
      .statusCode(status)
      .awsErrorDetails(
        software.amazon.awssdk.awscore.exception.AwsErrorDetails.builder
          .errorCode(code)
          .errorMessage("the fake failed")
          .serviceName("s3")
          .build
      )
      .build
      .asInstanceOf[RuntimeException]

  private def textBatch(docs: Vector[Doc]) =
    Fixtures.ok(
      scholarchain.core.model.EmbeddingBatchManifest
        .create(model(), docs.map(_.item), "2026-11-10T09:00:00Z", Fixtures.embedProv)
    )

  "F6: the batch processor aborts on a classified 403 and on no other text-read failure" in {
    val docs = docsOf(3)
    val aborted = new Rig(identityInObjectStore = true)
    aborted.register(docs)
    docs.foreach(d => ok(aborted.texts.put(d.text, d.item.textPointer, provOf(Run1))))
    aborted.s3.forbidGets = true
    val denied = aborted.processorFor().process(textBatch(docs))
    denied.isLeft shouldBe true
    denied.left.exists(scholarchain.storage.AwsFailures.isAccessDenied) shouldBe true
    aborted.embedder.calls.get shouldBe 0

    Vector(
      s3Status(400, "InvalidRequest"),
      s3Status(404, "NotFound"),
      s3Status(500, "InternalError"),
      s3Status(503, "SlowDown")
    ).foreach { failure =>
      val rig = new Rig(identityInObjectStore = true)
      rig.register(docs)
      docs.foreach(d => ok(rig.texts.put(d.text, d.item.textPointer, provOf(Run1))))
      rig.s3.missingGetFailure = Some(failure)
      val outcome = rig.processorFor().process(textBatch(docs))
      withClue(failure.toString)(outcome.isRight shouldBe true)
    }
  }

  "F9: S3 403 on a missing identity object aborts the batch with the ListBucket hint, before any embed call or write" in {
    val docs = docsOf(4)
    val rig = new Rig(identityInObjectStore = true)
    rig.register(docs)
    rig.s3.forbidGets = true
    val result = rig.driver().run(Run1, docs.map(_.source), provOf(Run1))
    result match {
      case Left(e) =>
        e.render should include("access was denied (HTTP 403)")
        e.render should include("s3:ListBucket")
      case Right(r) => fail(s"the run must abort, but reported ${r.render}")
    }
    rig.embedder.calls.get shouldBe 0
    rig.vectorsClient.writes.get shouldBe 0
  }
}
