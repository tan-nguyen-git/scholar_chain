package scholarchain.adversarial

import java.util.concurrent.{CountDownLatch, Executors, TimeUnit}
import java.util.concurrent.atomic.AtomicInteger

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.core.Fixtures
import scholarchain.core.Fixtures.ok
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.core.ports.{EmbeddingError, EmbeddingPort, ObjectRef, StorageErrorKind}
import scholarchain.storage.embedding.*
import scholarchain.storage.embedding.EmbeddingKit.*

/**
 * ADVERSARIAL TESTS OF THE PHASE 8 EMBEDDING AND VECTOR-INGESTION PATH (stage S12).
 *
 * Each test tries to break one rule the Phase 8 gate states: the same vector key cannot silently
 * refer to different text; malformed content goes to the dead-letter path and is never dropped; a
 * model-version change re-embeds into the model-versioned target and leaves the old vector; a
 * pointer resolves and its hash matches; unchanged text is skipped; a retry batch is handled once;
 * no dead letter, ledger row or error leaks a secret.
 *
 * The consumer is the real `modules/storage` embedding code over the in-memory SDK fakes, driven by
 * the owners' own test kit (`EmbeddingKit`) and by hostile embedders written here. The embedders
 * are deliberately NOT the rag embedder: they are faults.
 */
final class EmbeddingAdversarialSpec extends AnyFunSuite with Matchers {
  private val Run1 = "run-6a9d73af-8f8c-4ebd-9a51-c27ebfa19a83"
  private val Run2 = "run-7bae84b0-9a9d-4fce-8b62-d38fc0b2ab94"
  private val R = VectorIndexName.ResearcherProfileV1
  private def prov = Fixtures.embedProv

  private def run(
      rig: Rig,
      docs: Vector[Doc],
      port: EmbeddingPort = null,
      runId: String = Run1,
      maxAttempts: Int = 3,
      batchSize: Int = 200
  ) = {
    rig.register(docs)
    rig
      .driver(if (port == null) rig.embedder else port, batchSize, true, maxAttempts)
      .run(runId, docs.map(_.source), prov)
  }

  private def runOk(rig: Rig, docs: Vector[Doc], port: EmbeddingPort = null, runId: String = Run1) =
    run(rig, docs, port, runId).fold(e => fail("run failed: " + e.render), identity)

  /**
   * A restarted worker: same stores, NEW in-memory queue (content-hash skip decides, not the
   * queue).
   */
  private def restarted(rig: Rig, docs: Vector[Doc], port: EmbeddingPort, runId: String) = {
    rig.register(docs)
    new EmbeddingIngestionDriver(
      new ManifestEmbeddingQueue,
      rig.texts,
      rig.processorFor(port),
      rig.targets,
      port.model,
      Some(rig.ledger),
      rig.now,
      200,
      20,
      (bucket, index) => Some(rig.vectorsClient.vectorCount(bucket, index.wire).toLong)
    ).run(runId, docs.map(_.source), prov).fold(e => fail("run failed: " + e.render), identity)
  }

  private def letters(rig: Rig): Vector[EmbeddingDeadLetter] =
    rig.queue.deadLetters().fold(e => fail(e.render), identity)

  private def vectors(rig: Rig, index: VectorIndexName = R): Int =
    rig.vectorsClient.vectorCount(BaseVectorBucket, index.wire)

  private final class Faulty(
      val model: EmbeddingModelVersion,
      f: Vector[String] => Either[EmbeddingError, Vector[Vector[Double]]]
  ) extends EmbeddingPort {
    val calls = new AtomicInteger(0)
    def embed(texts: Vector[String]): Either[EmbeddingError, Vector[Vector[Double]]] = {
      calls.incrementAndGet()
      f(texts)
    }
  }

  // ---- the key rule --------------------------------------------------------------------------------

  test("one vector key with two different texts in one run: both refused, nothing stored") {
    val rig = new Rig()
    val a = doc(R, 1, "wording A")
    val b = doc(R, 1, "wording B")
    a.item.vectorKey shouldBe b.item.vectorKey
    a.item.contentHash should not be b.item.contentHash
    val report = runOk(rig, Vector(a, b))
    report.counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe 0L
    report.deadLettersByReason shouldBe Map(DeadLetterReason.KeyConflict.wire -> 2)
    vectors(rig) shouldBe 0
    // Refused BEFORE the text store: neither text is in ordinary storage.
    rig.objects.get(ObjectRef(TextBucket, a.item.textPointer.objectKey), None).isLeft shouldBe true
    rig.objects.get(ObjectRef(TextBucket, b.item.textPointer.objectKey), None).isLeft shouldBe true
    letters(rig).map(_.reason).distinct shouldBe Vector(DeadLetterReason.KeyConflict)
  }

  test(
    "a later run offering other text under an embedded key is refused and the vector is untouched"
  ) {
    val rig = new Rig()
    val a = doc(R, 1, "the original text")
    val b = doc(R, 1, "a silently different text")
    runOk(rig, Vector(a)).counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe 1L
    val before = rig.vectorsClient.storedVector(BaseVectorBucket, R.wire, a.item.vectorKey).get
    val second = runOk(rig, Vector(b), runId = Run2)
    second.counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe 0L
    second.deadLettersByReason shouldBe Map(DeadLetterReason.KeyConflict.wire -> 1)
    vectors(rig) shouldBe 1
    val after = rig.vectorsClient.storedVector(BaseVectorBucket, R.wire, a.item.vectorKey).get
    after.embedding shouldBe before.embedding
    // The pointer of the key still resolves to the ORIGINAL text.
    rig.texts.read(a.item.textPointer) shouldBe Right(TextRead.Found("the original text"))
    val dead = letters(rig).find(_.reason == DeadLetterReason.KeyConflict).get
    dead.vectorKey shouldBe Some(a.item.vectorKey)
    dead.provenance.pipelineRunId should not be empty
  }

  test("the key rule holds through the durable object-store registry too") {
    val rig = new Rig(identityInObjectStore = true)
    val a = doc(R, 2, "durable original")
    val b = doc(R, 2, "durable imposter")
    runOk(rig, Vector(a))
    val second = runOk(rig, Vector(b), runId = Run2)
    second.deadLettersByReason shouldBe Map(DeadLetterReason.KeyConflict.wire -> 1)
    vectors(rig) shouldBe 1
  }

  // ---- malformed content ---------------------------------------------------------------------------

  private val malformedCases: Vector[(String, String, DeadLetterReason)] = Vector(
    ("C0 control character", "bad\u0001text", DeadLetterReason.MalformedContent),
    ("NUL", "a\u0000b", DeadLetterReason.MalformedContent),
    ("C1 control (NEL)", "a\u0085b", DeadLetterReason.MalformedContent),
    ("DEL", "a\u007fb", DeadLetterReason.MalformedContent),
    ("unpaired high surrogate", "ok \ud800 end", DeadLetterReason.MalformedContent),
    ("unpaired low surrogate", "ok \udc00 end", DeadLetterReason.MalformedContent),
    ("empty", "", DeadLetterReason.EmptyText),
    ("blank", "  \t\n ", DeadLetterReason.EmptyText),
    ("one over the cap", "x" * (EmbeddingContent.MaxTextChars + 1), DeadLetterReason.OversizeText)
  )

  malformedCases.zipWithIndex.foreach { case ((label, text, reason), i) =>
    test(s"malformed content goes to the dead-letter path, not the index: $label") {
      val rig = new Rig()
      val d = doc(R, 10 + i, text)
      val report = runOk(rig, Vector(d))
      report.counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe 0L
      report.counters(EmbeddingLedgerCounters.ItemsDeadLettered) shouldBe 1L
      report.deadLettersByReason shouldBe Map(reason.wire -> 1)
      vectors(rig) shouldBe 0
      rig.objects
        .get(ObjectRef(TextBucket, d.item.textPointer.objectKey), None)
        .isLeft shouldBe true
      val dead = letters(rig).head
      dead.reason shouldBe reason
      dead.vectorKey shouldBe Some(d.item.vectorKey)
      dead.provenance.sources should not be empty
      DeadLetterCheck.valid(dead) shouldBe true
    }
  }

  test(
    "boundary values that must still be embedded: the cap itself, tab, newline and carriage return"
  ) {
    val rig = new Rig()
    val docs = Vector(
      doc(R, 30, "x" * EmbeddingContent.MaxTextChars),
      doc(R, 31, "line one\n\tline two\r\nline three"),
      doc(R, 32, "a")
    )
    val report = runOk(rig, docs)
    report.counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe 3L
    report.deadLettersByReason shouldBe empty
    vectors(rig) shouldBe 3
  }

  test("a text that does not hash to its pointer is dead-lettered, not stored under that pointer") {
    val rig = new Rig()
    val d = doc(R, 40, "the text the hash was made from")
    val swapped = EmbeddingSource(d.item, "different text under the same pointer")
    rig.register(Vector(d))
    val report = rig
      .driver()
      .run(Run1, Vector(swapped), prov)
      .fold(e => fail(e.render), identity)
    report.deadLettersByReason shouldBe Map(DeadLetterReason.ContentHashMismatch.wire -> 1)
    vectors(rig) shouldBe 0
    rig.objects.get(ObjectRef(TextBucket, d.item.textPointer.objectKey), None).isLeft shouldBe true
  }

  test("a text object tampered with at rest is never followed: HASH MISMATCH, no vector") {
    val rig = new Rig()
    val d = doc(R, 41, "authoritative text")
    rig.register(Vector(d))
    rig.texts.put(d.text, d.item.textPointer, prov).isRight shouldBe true
    rig.texts.resolves(d.item.textPointer) shouldBe Right(true)
    rig.s3.corrupt(TextBucket, d.item.textPointer.objectKey, "tampered".getBytes("UTF-8"))
    rig.texts.read(d.item.textPointer) match {
      case Right(TextRead.HashMismatch(_)) => succeed
      case other => fail(s"a tampered object must read as HashMismatch, got $other")
    }
    rig.texts.resolves(d.item.textPointer) shouldBe Right(false)
    val batch = ok(EmbeddingBatchManifest.create(rig.m, Vector(d.item), rig.now(), prov))
    val outcome = rig.processorFor().process(batch).fold(e => fail(e.render), identity)
    outcome.results shouldBe empty
    outcome.deadLetters.map(_.reason) shouldBe Vector(DeadLetterReason.ContentHashMismatch)
    vectors(rig) shouldBe 0
  }

  test("a pointer to a missing object is dead-lettered as non-retryable, never retried forever") {
    val rig = new Rig()
    val d = doc(R, 42, "never stored")
    rig.register(Vector(d))
    val batch = ok(EmbeddingBatchManifest.create(rig.m, Vector(d.item), rig.now(), prov))
    val outcome = rig.processorFor().process(batch).fold(e => fail(e.render), identity)
    outcome.retries shouldBe empty
    outcome.deadLetters.map(_.reason) shouldBe Vector(DeadLetterReason.NonRetryableFailure)
    rig.embedder.calls.get shouldBe 0
  }

  test("a pointer cannot escape its prefix or name a non-logical bucket (path traversal, ARN)") {
    val text = "pointer attack"
    val hash = scholarchain.core.ids.StableIds.textHash(text)
    val model = rigModel
    Vector(
      ObjectPointer(TextBucket, "embedding-text/../graph/secret.txt", hash),
      ObjectPointer(TextBucket, "embedding-text//double.txt", hash),
      ObjectPointer(TextBucket, "embedding-text/trailing/", hash),
      ObjectPointer("arn:aws:s3:::some-bucket", "embedding-text/x.txt", hash),
      ObjectPointer("https://bucket.example.com", "embedding-text/x.txt", hash),
      ObjectPointer(TextBucket, "embedding-text/x.txt", "not-a-hash")
    ).foreach { pointer =>
      withClue(s"$pointer: ") {
        EmbeddingWorkItem.create(keyOf(R, 99), R, pointer, model, prov).isLeft shouldBe true
      }
    }
  }

  private def rigModel = EmbeddingKit.model()

  test(
    "no dead letter, ledger row or error repeats a secret that was in the content or the error"
  ) {
    val secret = "AKIAIOSFODNN7EXAMPLE"
    def check(rig: Rig): Unit = {
      val all = letters(rig)
      all should not be empty
      all.foreach { l =>
        val json = Json.encode(l).fold(e => fail(e.message), identity)
        withClue(json) {
          json should not include secret
          json should not include "arn:aws"
          json should not include "internal.example.com"
          json should not include "123456789012"
        }
      }
      val ledger = rig.ledger.stage(Run1, EmbeddingRunLedger.StageId).toOption.flatten.get
      ledger.toString should not include secret
    }
    // 1. Content that carries a secret and is refused: the refusal names the reason, not the text.
    val rigA = new Rig()
    runOk(rigA, Vector(doc(R, 50, s"credential $secret then a control \u0001 character")))
    check(rigA)
    // 2. An embedder that throws with access material in its message.
    val rigB = new Rig()
    val thrower = new Faulty(
      rigB.m,
      _ => throw new RuntimeException(s"boom with $secret and https://internal.example.com:9443/x")
    )
    runOk(rigB, Vector(doc(R, 51, "fine text")), thrower)
    check(rigB)
    // 3. A retryable error whose (unsanitized, hand-built) detail carries an ARN and a key id: it is
    //    retried to exhaustion and the dead letter must hold none of it.
    val rigC = new Rig()
    val throttled = new Faulty(
      rigC.m,
      _ =>
        Left(
          EmbeddingError(
            retryable = true,
            s"throttled by arn:aws:bedrock:us-east-1:123456789012:model/x token $secret"
          )
        )
    )
    val report = runOk(rigC, Vector(doc(R, 52, "other fine text")), throttled)
    report.deadLettersByReason shouldBe Map(DeadLetterReason.RetriesExhausted.wire -> 1)
    check(rigC)
  }

  // ---- hostile embedders -----------------------------------------------------------------------------

  private val hostileEmbedders
      : Vector[(String, Vector[String] => Either[EmbeddingError, Vector[Vector[Double]]])] =
    Vector(
      ("too few vectors", _ => Right(Vector.empty)),
      ("too many vectors", t => Right(Vector.fill(t.size + 1)(Vector.fill(8)(0.1)))),
      ("wrong width", t => Right(t.map(_ => Vector.fill(7)(0.1)))),
      ("NaN", t => Right(t.map(_ => Vector.fill(8)(Double.NaN)))),
      ("infinity", t => Right(t.map(_ => Vector.fill(8)(Double.PositiveInfinity)))),
      ("final error", _ => Left(EmbeddingError.of(retryable = false, "the model refused"))),
      ("exception", _ => throw new IllegalStateException("embedder crashed"))
    )

  hostileEmbedders.foreach { case (label, f) =>
    test(s"a hostile embedder ($label) is dead-lettered as final: nothing stored, no retry loop") {
      val rig = new Rig()
      val port = new Faulty(rig.m, f)
      val docs = (1 to 3).toVector.map(n => doc(R, 60 + n, s"text $n"))
      val report = runOk(rig, docs, port)
      report.counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe 0L
      report.counters(EmbeddingLedgerCounters.ItemsRetried) shouldBe 0L
      report.deadLettersByReason shouldBe Map(DeadLetterReason.NonRetryableFailure.wire -> 3)
      vectors(rig) shouldBe 0
      port.calls.get shouldBe 1
    }
  }

  test("a batch for another model or width than the embedder runs is refused whole") {
    val rig = new Rig()
    val d = doc(R, 70, "model mismatch")
    rig.register(Vector(d))
    val batch = ok(EmbeddingBatchManifest.create(rig.m, Vector(d.item), rig.now(), prov))
    val other = new TestEmbedder(model("v1-d16", 16))
    rig.processorFor(other).process(batch).isLeft shouldBe true
    other.calls.get shouldBe 0
  }

  // ---- unchanged text ------------------------------------------------------------------------------

  test("unchanged text is skipped: the embedder is not called and nothing is written again") {
    val rig = new Rig()
    val docs = (1 to 20).toVector.map(n => doc(R, 100 + n, s"stable text $n"))
    runOk(rig, docs).counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe 20L
    val calls = rig.embedder.calls.get
    val objects = rig.s3.keys.size
    val before = (1 to 20).map(n =>
      rig.vectorsClient.storedVector(BaseVectorBucket, R.wire, docs(n - 1).item.vectorKey).get
    )
    val again = restarted(rig, docs, rig.embedder, Run2)
    again.counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe 0L
    again.counters(EmbeddingLedgerCounters.ItemsSkippedUnchanged) shouldBe 20L
    again.textObjectsInserted shouldBe 0
    rig.embedder.calls.get shouldBe calls
    rig.s3.keys.size shouldBe objects
    vectors(rig) shouldBe 20
    val after = (1 to 20).map(n =>
      rig.vectorsClient.storedVector(BaseVectorBucket, R.wire, docs(n - 1).item.vectorKey).get
    )
    after.map(_.embedding) shouldBe before.map(_.embedding)
  }

  test("a repeated source in one run is collapsed and counted, not embedded twice") {
    val rig = new Rig()
    val d = doc(R, 130, "repeated")
    val report = runOk(rig, Vector(d, d, d))
    report.duplicatesCollapsed shouldBe 2
    report.counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe 1L
    vectors(rig) shouldBe 1
  }

  // ---- model version ----------------------------------------------------------------------------------

  test(
    "a model-version change re-embeds into the model-versioned target and leaves the old vector"
  ) {
    val m1 = model("v1-d8", 8)
    val m2 = model("v2-d8", 8)
    val rig = new Rig(m1)
    val docs1 = (1 to 5).toVector.map(n => doc(R, 140 + n, s"researcher text $n", m1))
    runOk(rig, docs1)
    val oldBucket = rig.targets.bucketFor(m1.label)
    val newBucket = rig.targets.bucketFor(m2.label)
    newBucket should not be oldBucket
    val oldVectors = docs1.map(d =>
      d.item.vectorKey -> rig.vectorsClient
        .storedVector(oldBucket, R.wire, d.item.vectorKey)
        .get
        .embedding
    )
    val e2 = new TestEmbedder(m2)
    val docs2 = docs1.map(reModeled(_, m2))
    val second = runOk(rig, docs2, e2, Run2)
    second.counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe 5L
    second.counters(EmbeddingLedgerCounters.ItemsSkippedUnchanged) shouldBe 0L
    // The text did not change, so it is not stored again.
    second.textObjectsInserted shouldBe 0
    second.textObjectsUnchanged shouldBe 5
    // New target holds five vectors; the old target still holds exactly its five, bit for bit.
    rig.vectorsClient.vectorCount(newBucket, R.wire) shouldBe 5
    rig.vectorsClient.vectorCount(oldBucket, R.wire) shouldBe 5
    oldVectors.foreach { (key, emb) =>
      rig.vectorsClient.storedVector(oldBucket, R.wire, key).get.embedding shouldBe emb
      rig.vectorsClient.storedVector(newBucket, R.wire, key) should not be empty
    }
    // Both identities are on record: the old model's was not replaced.
    docs1.foreach { d =>
      rig.registry
        .lookup(d.item.vectorKey, m1.label)
        .toOption
        .flatten
        .map(_.embeddingModelId) shouldBe
        Some(m1.label)
      rig.registry
        .lookup(d.item.vectorKey, m2.label)
        .toOption
        .flatten
        .map(_.embeddingModelId) shouldBe
        Some(m2.label)
    }
    // Running the new model again is a no-op.
    val third = restarted(rig, docs2, e2, "run-8cbf95c1-ab9e-4a0d-9c73-e49d1c3bc0a5")
    third.counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe 0L
    third.counters(EmbeddingLedgerCounters.ItemsSkippedUnchanged) shouldBe 5L
  }

  test("a re-embed under the new model cannot carry changed text under an old key") {
    val m1 = model("v1-d8", 8)
    val m2 = model("v2-d8", 8)
    val rig = new Rig(m1)
    val a = doc(R, 160, "original", m1)
    runOk(rig, Vector(a))
    val changed = doc(R, 160, "changed under the new model", m2)
    changed.item.vectorKey shouldBe a.item.vectorKey
    val report = runOk(rig, Vector(changed), new TestEmbedder(m2), Run2)
    report.counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe 0L
    report.deadLettersByReason shouldBe Map(DeadLetterReason.KeyConflict.wire -> 1)
    rig.vectorsClient.vectorCount(rig.targets.bucketFor(m2.label), R.wire) shouldBe 0
  }

  test("the same model label at another width cannot be pointed at an existing index") {
    val m8 = model("v1", 8)
    val rig = new Rig(m8)
    val a = doc(R, 170, "width test", m8)
    runOk(rig, Vector(a))
    val m16 = model("v1", 16)
    m16.label shouldBe m8.label
    val wide = doc(R, 170, "width test", m16)
    val result = run(rig, Vector(wide), new TestEmbedder(m16), Run2)
    result.isLeft shouldBe true
    result.left.toOption.get.kind shouldBe StorageErrorKind.ConditionFailed
    vectors(rig) shouldBe 1
  }

  test(
    "distinct model labels get distinct vector targets, including labels that differ only by case"
  ) {
    val rig = new Rig(model("v1", 8))
    val labels = Vector(
      "test-embed.v1",
      "test-embed.V1",
      "test-embed.v1-d8",
      "test-embed.v1_d8",
      "Test-embed.v1"
    )
    val buckets = labels.map(rig.targets.bucketFor)
    withClue(labels.zip(buckets).map((l, b) => s"$l -> $b").mkString("; ")) {
      buckets.distinct.size shouldBe labels.size
    }
  }

  test("replaying an acknowledged batch on the SAME queue is a no-op and changes no vector") {
    val rig = new Rig()
    val docs = (1 to 6).toVector.map(n => doc(R, 700 + n, s"replay text $n"))
    runOk(rig, docs).counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe 6L
    val calls = rig.embedder.calls.get
    val again = runOk(rig, docs, runId = Run2)
    again.batchesSubmitted shouldBe 0
    again.submissionsUnchanged shouldBe 1
    again.counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe 0L
    rig.embedder.calls.get shouldBe calls
    vectors(rig) shouldBe 6
    rig.queue.pendingBatches() shouldBe Right(0L)
  }

  test(
    "items that exhausted their retries are not lost for ever: a later run on the same queue embeds them"
  ) {
    val rig = new Rig()
    val docs = (1 to 3).toVector.map(n => doc(R, 710 + n, s"recoverable text $n"))
    rig.embedder.transientFailures = 1000 // the model is down
    val failed = runOk(rig, docs)
    failed.deadLettersByReason shouldBe Map(DeadLetterReason.RetriesExhausted.wire -> 3)
    vectors(rig) shouldBe 0
    rig.embedder.transientFailures =
      0 // the model is back; the operator submits the same sources again
    val later = runOk(rig, docs, runId = Run2)
    // Nothing is stored for the items, so a healthy embedder must embed them now. If the queue
    // treats the identical batch as already done, the items stay dead-lettered and are never embedded.
    withClue(
      s"embedded=${later.counters(EmbeddingLedgerCounters.ItemsEmbedded)} " +
        s"batchesSubmitted=${later.batchesSubmitted} unchanged=${later.submissionsUnchanged}: "
    ) {
      later.counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe 3L
      vectors(rig) shouldBe 3
    }
  }

  test("two model labels that differ only by case do not share a vector target (consequence)") {
    val base = model("v1", 8)
    val ma = model("v2", 8)
    val mb = model("V2", 8)
    final class ModelBiased(val model: EmbeddingModelVersion) extends EmbeddingPort {
      def embed(texts: Vector[String]): Either[EmbeddingError, Vector[Vector[Double]]] =
        Right(texts.map { t =>
          val h = java.security.MessageDigest
            .getInstance("SHA-256")
            .digest((model.modelVersion + "|" + t).getBytes("UTF-8"))
          val raw = Vector.tabulate(model.dimension)(i => (h(i % h.length) & 0xff) / 255.0 + 0.01)
          val n = math.sqrt(raw.map(x => x * x).sum)
          raw.map(_ / n)
        })
    }
    val rig = new Rig(base)
    val docsA = (1 to 3).toVector.map(n => doc(R, 720 + n, s"case text $n", ma))
    run(rig, docsA, new ModelBiased(ma), Run1).isRight shouldBe true
    val docsB = docsA.map(reModeled(_, mb))
    val outcome = run(rig, docsB, new ModelBiased(mb), Run2)
    val report = outcome.fold(e => fail("model B run failed: " + e.render), identity)
    withClue(
      s"targets: A=${rig.targets.bucketFor(ma.label)} B=${rig.targets.bucketFor(mb.label)} " +
        s"deadLetters=${report.deadLettersByReason}: "
    ) {
      report.counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe 3L
      report.deadLettersByReason shouldBe empty
    }
  }

  // ---- retry batches ---------------------------------------------------------------------------------

  test("a transient embedder failure is retried once and then embedded; attempts are counted") {
    val rig = new Rig()
    val docs = (1 to 3).toVector.map(n => doc(R, 200 + n, s"retry text $n"))
    rig.embedder.transientFailures = 1
    val report = runOk(rig, docs)
    report.counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe 3L
    report.counters(EmbeddingLedgerCounters.ItemsRetried) shouldBe 3L
    report.deadLettersByReason shouldBe empty
    vectors(rig) shouldBe 3
    rig.embedder.calls.get shouldBe 2
    val outcomes = rig.queue.outcomes
    outcomes.size shouldBe 2
    // The retry round is the same batch id (a work item id excludes the attempt count): the queue
    // must still tell the rounds apart, accept the retry and acknowledge both.
    outcomes.map(_.batchId).distinct.size shouldBe 1
    outcomes(1).results.map(_.attempt).distinct shouldBe Vector(1)
    rig.queue.pendingBatches() shouldBe Right(0L)
    rig.queue.roundCount shouldBe 2
  }

  test(
    "retries are bounded: the third failure dead-letters as RETRIES_EXHAUSTED and the run is FAILED"
  ) {
    val rig = new Rig()
    val docs = (1 to 2).toVector.map(n => doc(R, 210 + n, s"never works $n"))
    rig.embedder.transientFailures = 1000
    val report = runOk(rig, docs)
    rig.embedder.calls.get shouldBe 3
    report.counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe 0L
    report.deadLettersByReason shouldBe Map(DeadLetterReason.RetriesExhausted.wire -> 2)
    vectors(rig) shouldBe 0
    val ledger = rig.ledger.stage(Run1, EmbeddingRunLedger.StageId).toOption.flatten.get
    ledger.status shouldBe RunLedgerStatus.Failed
    ledger.rejectedCount shouldBe 2L
    // The dead letter says how many attempts failed. Three attempts were made and three failed.
    letters(rig).map(_.attempts).distinct shouldBe Vector(3)
  }

  test("a final embedder failure is not retried at all") {
    val rig = new Rig()
    val docs = Vector(doc(R, 220, "refused by the model"))
    rig.embedder.finalFailure = true
    val report = runOk(rig, docs)
    rig.embedder.calls.get shouldBe 1
    report.counters(EmbeddingLedgerCounters.ItemsRetried) shouldBe 0L
    report.deadLettersByReason shouldBe Map(DeadLetterReason.NonRetryableFailure.wire -> 1)
  }

  private def queueFixture(n: Int = 3) = {
    val rig = new Rig()
    val docs = (1 to n).toVector.map(i => doc(R, 300 + i, s"queue text $i"))
    val batch = ok(EmbeddingBatchManifest.create(rig.m, docs.map(_.item), rig.now(), prov))
    (rig, docs, batch)
  }

  private def retryOutcome(batch: EmbeddingBatchManifest, rig: Rig) =
    EmbeddingBatchOutcome(
      EmbeddingBatchOutcome.family.current,
      batch.batchId,
      Vector.empty,
      batch.items.map(_.retried),
      Vector.empty,
      "2026-11-10T10:00:00Z",
      "2026-11-10T10:00:01Z",
      prov
    )

  test("queue: a retry round is accepted only after its failed round is acknowledged, once") {
    val (rig, _, batch) = queueFixture()
    val q = rig.queue
    q.submit(batch).toOption.get.outcome shouldBe IdempotencyOutcome.Inserted
    q.submit(batch).toOption.get.outcome shouldBe IdempotencyOutcome.Unchanged
    q.pendingBatches() shouldBe Right(1L)
    q.next() shouldBe Right(Some(batch))
    q.next() shouldBe Right(None)
    val outcome = retryOutcome(batch, rig)
    val retry = EmbeddingBatchOutcome.retryBatch(outcome, rig.m, rig.now(), prov).get.toOption.get
    // Same id as the batch that failed; different attempts.
    retry.batchId shouldBe batch.batchId
    retry.items.map(_.attempt).distinct shouldBe Vector(1)
    // Not yet: the first round is still leased, not acknowledged.
    q.submit(retry).left.toOption.get.kind shouldBe StorageErrorKind.ConditionFailed
    q.acknowledge(outcome) shouldBe Right(())
    q.submit(retry).toOption.get.outcome shouldBe IdempotencyOutcome.Inserted
    // Replays of the same retry round and of the first round are harmless.
    q.submit(retry).toOption.get.outcome shouldBe IdempotencyOutcome.Unchanged
    q.submit(batch).toOption.get.outcome shouldBe IdempotencyOutcome.Unchanged
    q.pendingBatches() shouldBe Right(1L)
    q.roundCount shouldBe 2
  }

  test(
    "queue: acknowledging twice, or a batch that was never leased, is refused and changes nothing"
  ) {
    val (rig, _, batch) = queueFixture()
    val q = rig.queue
    q.submit(batch)
    val outcome = retryOutcome(batch, rig)
    // Never leased.
    q.acknowledge(outcome).left.toOption.get.kind shouldBe StorageErrorKind.ConditionFailed
    q.pendingBatches() shouldBe Right(1L)
    q.next()
    q.acknowledge(outcome) shouldBe Right(())
    // Twice.
    q.acknowledge(outcome).left.toOption.get.kind shouldBe StorageErrorKind.ConditionFailed
    q.pendingBatches() shouldBe Right(0L)
    q.outcomes.size shouldBe 1
  }

  test("queue: an outcome that does not account for every item is refused, and the lease stays") {
    val (rig, docs, batch) = queueFixture()
    val q = rig.queue
    q.submit(batch)
    q.next()
    val short = retryOutcome(batch, rig).copy(retries = batch.items.take(1).map(_.retried))
    q.acknowledge(short).isLeft shouldBe true
    val foreign = retryOutcome(batch, rig).copy(batchId = "sha256:" + "0" * 64)
    q.acknowledge(foreign).isLeft shouldBe true
    val wrongAttempt = retryOutcome(batch, rig).copy(retries = batch.items.map(_.retried.retried))
    q.acknowledge(wrongAttempt).isLeft shouldBe true
    q.leasedBatches shouldBe 1L
    q.pendingBatches() shouldBe Right(1L)
    q.deadLetters() shouldBe Right(Vector.empty)
    // The right outcome still works afterwards.
    q.acknowledge(retryOutcome(batch, rig)) shouldBe Right(())
    docs.size shouldBe 3
  }

  test("queue: a tampered manifest is refused (wrong batch id, unsorted items, model mismatch)") {
    val (rig, docs, batch) = queueFixture()
    val q = rig.queue
    q.submit(batch.copy(batchId = "sha256:" + "0" * 64)).isLeft shouldBe true
    q.submit(batch.copy(items = batch.items.reverse)).isLeft shouldBe true
    q.submit(batch.copy(modelVersion = "other")).isLeft shouldBe true
    q.submit(batch.copy(items = Vector.empty)).isLeft shouldBe true
    q.pendingBatches() shouldBe Right(0L)
    docs.size shouldBe 3
  }

  test("queue: a released lease returns the batch to pending and loses nothing") {
    val (rig, _, batch) = queueFixture()
    val q = rig.queue
    q.submit(batch)
    q.next() shouldBe Right(Some(batch))
    q.releaseLease(batch.batchId) shouldBe Right(())
    q.next() shouldBe Right(Some(batch))
    q.leasedBatches shouldBe 1L
  }

  test("queue: concurrent submits of one batch insert it exactly once") {
    val (rig, _, batch) = queueFixture()
    val threads = 16
    val pool = Executors.newFixedThreadPool(threads)
    val start = new CountDownLatch(1)
    val results = new java.util.concurrent.ConcurrentLinkedQueue[IdempotencyOutcome]()
    (1 to threads).foreach { _ =>
      pool.submit(new Runnable {
        def run(): Unit = {
          start.await()
          rig.queue.submit(batch).foreach(s => results.add(s.outcome))
        }
      })
    }
    start.countDown()
    pool.shutdown()
    pool.awaitTermination(30, TimeUnit.SECONDS) shouldBe true
    val all = results.toArray.toVector.map(_.asInstanceOf[IdempotencyOutcome])
    all.size shouldBe threads
    all.count(_ == IdempotencyOutcome.Inserted) shouldBe 1
    all.count(_ == IdempotencyOutcome.Unchanged) shouldBe threads - 1
    rig.queue.pendingBatches() shouldBe Right(1L)
  }

  test("queue: concurrent workers lease every batch exactly once") {
    val rig = new Rig()
    val batches = (1 to 8).toVector.map { b =>
      val docs = Vector(doc(R, 400 + b, s"worker text $b"))
      ok(EmbeddingBatchManifest.create(rig.m, docs.map(_.item), rig.now(), prov))
    }
    batches.foreach(rig.queue.submit(_).isRight shouldBe true)
    val threads = 16
    val pool = Executors.newFixedThreadPool(threads)
    val start = new CountDownLatch(1)
    val leased = new java.util.concurrent.ConcurrentLinkedQueue[String]()
    (1 to threads).foreach { _ =>
      pool.submit(new Runnable {
        def run(): Unit = {
          start.await()
          rig.queue.next().foreach(_.foreach(b => leased.add(b.batchId)))
        }
      })
    }
    start.countDown()
    pool.shutdown()
    pool.awaitTermination(30, TimeUnit.SECONDS) shouldBe true
    val ids = leased.toArray.toVector.map(_.toString)
    ids.size shouldBe 8
    ids.distinct.size shouldBe 8
    rig.queue.leasedBatches shouldBe 8L
  }

  test("queue: a crashed worker's batch is not lost: the lease is released and the run completes") {
    val rig = new Rig()
    val docs = (1 to 4).toVector.map(n => doc(R, 500 + n, s"crash text $n"))
    rig.register(docs)
    docs.foreach(d => rig.texts.put(d.text, d.item.textPointer, prov))
    val batch = ok(EmbeddingBatchManifest.create(rig.m, docs.map(_.item), rig.now(), prov))
    rig.queue.submit(batch)
    rig.queue.next().toOption.flatten.isDefined shouldBe true // worker took it, then died
    rig.queue.next() shouldBe Right(None)
    rig.queue.releaseLease(batch.batchId) shouldBe Right(())
    val taken = rig.queue.next().toOption.flatten.get
    val outcome = rig.processorFor().process(taken).fold(e => fail(e.render), identity)
    rig.queue.acknowledge(outcome) shouldBe Right(())
    outcome.results.size shouldBe 4
    vectors(rig) shouldBe 4
    rig.queue.pendingBatches() shouldBe Right(0L)
  }

  // ---- bounds --------------------------------------------------------------------------------------

  test(
    "batch boundary: 1000 items is a batch, 1001 is refused, and the driver bounds its batch size"
  ) {
    val rig = new Rig()
    val docs =
      (1 to EmbeddingBatchManifest.MaxItems + 1).toVector.map(n => doc(R, 1000 + n, s"bulk $n"))
    EmbeddingBatchManifest
      .create(rig.m, docs.take(EmbeddingBatchManifest.MaxItems).map(_.item), rig.now(), prov)
      .isRight shouldBe true
    EmbeddingBatchManifest.create(rig.m, docs.map(_.item), rig.now(), prov).isLeft shouldBe true
    an[IllegalArgumentException] should be thrownBy rig.driver(batchSize = 0)
    an[IllegalArgumentException] should be thrownBy rig.driver(batchSize = 1001)
    // More than one embedder call is needed for 600 items (the port takes at most 256 texts).
    val rig2 = new Rig()
    val many = (1 to 600).toVector.map(n => doc(R, 2000 + n, s"call bound $n"))
    val report = runOk(rig2, many)
    report.counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe 600L
    rig2.embedder.calls.get shouldBe 3
  }
}

private object DeadLetterCheck {
  def valid(d: EmbeddingDeadLetter): Boolean =
    scholarchain.core.validation.Validation.validate(d).isRight
}
