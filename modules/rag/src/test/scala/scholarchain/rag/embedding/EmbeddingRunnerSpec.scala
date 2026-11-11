package scholarchain.rag.embedding

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.core.Fixtures.ok
import scholarchain.core.model.*
import scholarchain.core.ports.{EmbeddingError, EmbeddingPort}
import scholarchain.core.validation.ErrorCode

class EmbeddingRunnerSpec extends AnyFunSuite with Matchers {
  import RagFixtures.*

  private val e = embedder(64)
  private val ctx = context(e)
  private val summaries = corpus.take(4)
  private val prepared = ok(
    WorkBuilder.prepare(summaries.map(s => ok(SummaryRenderer.render(s))), ctx)
  )
  private val batch = ok(WorkBuilder.batches(prepared.prepared, ctx)).head
  private val texts = prepared.prepared.map(p => p.pointer.objectKey -> p.doc.text).toMap

  private def run(
      port: EmbeddingPort = e,
      b: EmbeddingBatchManifest = batch,
      read: ObjectPointer => Option[String] = p => texts.get(p.objectKey),
      existing: String => Option[EmbeddingIdentity] = _ => None
  ) = EmbeddingRunner.run(port, b, read, existing, () => Now, b.provenance)

  /** A port that fails its first `failures` calls with the given retryability, then works. */
  private final class Flaky(failures: Int, retryable: Boolean) extends EmbeddingPort {
    var calls = 0
    def model: EmbeddingModelVersion = e.model
    def embed(t: Vector[String]): Either[EmbeddingError, Vector[Vector[Double]]] = {
      calls += 1
      if (calls <= failures) Left(EmbeddingError.of(retryable, "backend unavailable"))
      else e.embed(t)
    }
  }

  test("a clean batch yields one embedded result per item and reconciles with the batch") {
    val o = ok(run())
    o.results.size shouldBe batch.items.size
    o.results.map(_.status).toSet shouldBe Set(EmbeddingStatus.Embedded)
    o.retries shouldBe empty
    o.deadLetters shouldBe empty
    o.results.foreach { r =>
      r.embedding.get.size shouldBe 64
      r.provenance.pipelineRunId shouldBe EmbedRun
      r.modelLabel shouldBe e.model.label
    }
    o.counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe batch.items.size.toLong
    o.counters(EmbeddingLedgerCounters.ItemsSubmitted) shouldBe batch.items.size.toLong
  }

  test("a vector is exactly what the embedder returns for the text (checked, in item order)") {
    val o = ok(run())
    val byId = prepared.prepared.map(p => p.item.workItemId -> p.doc.text).toMap
    o.results.foreach(r =>
      r.embedding.get shouldBe e.embed(Vector(byId(r.workItemId))).toOption.get.head
    )
  }

  test("an item already embedded under the same text and model is skipped, not re-embedded") {
    val same = (k: String) => batch.items.find(_.vectorKey == k).map(_.identity)
    val o = ok(run(existing = same))
    o.results.map(_.status).toSet shouldBe Set(EmbeddingStatus.SkippedUnchanged)
    o.results.foreach(_.embedding shouldBe None)
    o.counters(EmbeddingLedgerCounters.ItemsSkippedUnchanged) shouldBe batch.items.size.toLong
  }

  test("a stored vector of an older model version is re-embedded under the new one") {
    val old = (k: String) =>
      batch.items
        .find(_.vectorKey == k)
        .map(_.identity.copy(embeddingModelId = "local-hash.v0-d64"))
    val o = ok(run(existing = old))
    o.results.map(_.status).toSet shouldBe Set(EmbeddingStatus.Embedded)
    o.results.foreach(_.modelLabel shouldBe "local-hash.v1-d64")
  }

  test("a key that already holds a different text is dead-lettered, never overwritten") {
    val clash = (k: String) =>
      batch.items.find(_.vectorKey == k).map(_.identity.copy(contentHash = "sha256:" + "0" * 64))
    val o = ok(run(existing = clash))
    o.results shouldBe empty
    o.deadLetters.map(_.reason).toSet shouldBe Set(DeadLetterReason.KeyConflict)
    o.deadLetters.size shouldBe batch.items.size
  }

  test("an unreadable text and a text that does not hash to its pointer are dead-lettered") {
    val victim = batch.items.head
    val o1 = ok(run(read = p => if (p == victim.textPointer) None else texts.get(p.objectKey)))
    o1.deadLetters.map(_.workItemId) shouldBe Vector(Some(victim.workItemId))
    o1.deadLetters.head.reason shouldBe DeadLetterReason.NonRetryableFailure
    o1.results.size shouldBe batch.items.size - 1
    val o2 =
      ok(run(read = p => if (p == victim.textPointer) Some("tampered") else texts.get(p.objectKey)))
    o2.deadLetters.head.reason shouldBe DeadLetterReason.ContentHashMismatch
  }

  test(
    "a retryable failure is retried with the attempt raised, then dead-lettered when exhausted"
  ) {
    val flaky = new Flaky(failures = 100, retryable = true)
    val o = ok(run(port = flaky))
    o.results shouldBe empty
    o.retries.map(_.attempt).toSet shouldBe Set(1)
    o.retries.map(_.workItemId).toSet shouldBe batch.items.map(_.workItemId).toSet
    o.counters(EmbeddingLedgerCounters.ItemsRetried) shouldBe batch.items.size.toLong
    // After the last allowed attempt the item is dead-lettered as RETRIES_EXHAUSTED.
    val last =
      batch.copy(items = batch.items.map(_.copy(attempt = EmbeddingRetry.DefaultMaxAttempts - 1)))
    val relabelled = ok(
      EmbeddingBatchManifest.create(e.model, last.items, Now, batch.provenance)
    )
    val o2 = ok(run(port = new Flaky(100, retryable = true), b = relabelled))
    o2.deadLetters.map(_.reason).toSet shouldBe Set(DeadLetterReason.RetriesExhausted)
    // Three failed embedder calls happened in all (two earlier runs and this one).
    o2.deadLetters.map(_.attempts).toSet shouldBe Set(EmbeddingRetry.DefaultMaxAttempts)
    o2.deadLetters.map(_.attempts).toSet shouldBe Set(3)
  }

  test("attempts on a dead letter count failed embedder calls: 1 on a first-call final failure") {
    val o = ok(run(port = new Flaky(failures = 100, retryable = false)))
    o.deadLetters.map(_.attempts).toSet shouldBe Set(1)
  }

  test("a refusal before any embedder call records attempts = 0") {
    val victim = batch.items.head
    val unreadable =
      ok(run(read = p => if (p == victim.textPointer) None else texts.get(p.objectKey)))
    unreadable.deadLetters.map(_.attempts) shouldBe Vector(0)
    val tampered = ok(
      run(read = p => if (p == victim.textPointer) Some("tampered") else texts.get(p.objectKey))
    )
    tampered.deadLetters.map(_.attempts) shouldBe Vector(0)
    val clash = (k: String) =>
      batch.items.find(_.vectorKey == k).map(_.identity.copy(contentHash = "sha256:" + "0" * 64))
    ok(run(existing = clash)).deadLetters.map(_.attempts).toSet shouldBe Set(0)
  }

  test("an embedder that throws is a final failure dead-lettered with one attempt, no message") {
    val boom = new EmbeddingPort {
      def model: EmbeddingModelVersion = e.model
      def embed(t: Vector[String]): Either[EmbeddingError, Vector[Vector[Double]]] =
        throw new IllegalStateException("secret-token-123")
    }
    val o = ok(run(port = boom))
    o.results shouldBe empty
    o.retries shouldBe empty
    o.deadLetters.size shouldBe batch.items.size
    o.deadLetters.map(_.reason).toSet shouldBe Set(DeadLetterReason.NonRetryableFailure)
    o.deadLetters.map(_.attempts).toSet shouldBe Set(1)
    o.deadLetters.foreach(_.detail should not include "secret-token-123")
  }

  test("a retry succeeds when the backend recovers on resubmission") {
    val flaky = new Flaky(failures = 1, retryable = true)
    val first = ok(run(port = flaky))
    val again = ok(EmbeddingBatchOutcome.retryBatch(first, e.model, Now, batch.provenance).get)
    val second = ok(run(port = flaky, b = again))
    second.results.size shouldBe batch.items.size
    second.results.foreach(_.attempt shouldBe 1)
  }

  test("a non-retryable failure is dead-lettered at once") {
    val o = ok(run(port = new Flaky(failures = 100, retryable = false)))
    o.retries shouldBe empty
    o.deadLetters.map(_.reason).toSet shouldBe Set(DeadLetterReason.NonRetryableFailure)
  }

  test("an embedder that returns the wrong width is caught by checkOutput, not stored") {
    val wrong = new EmbeddingPort {
      def model: EmbeddingModelVersion = e.model
      def embed(t: Vector[String]): Either[EmbeddingError, Vector[Vector[Double]]] =
        Right(t.map(_ => Vector(1.0, 0.0)))
    }
    val o = ok(run(port = wrong))
    o.results shouldBe empty
    o.deadLetters.size shouldBe batch.items.size
    o.deadLetters.map(_.reason).toSet shouldBe Set(DeadLetterReason.NonRetryableFailure)
  }

  test("a batch for another model is refused before anything is read") {
    val other = embedder(32)
    val err = EmbeddingRunner
      .run(other, batch, _ => fail("must not read"), _ => None, () => Now, batch.provenance)
      .left
      .toOption
      .get
    err.codes should contain(ErrorCode.Invariant)
  }

  test("a dead letter that fails validation fails the run instead of being dropped") {
    // The clock is valid for the batch start, then returns a non-instant. The unreadable item is
    // dead-lettered with that bad `deadLetteredAt`, so EmbeddingDeadLetter.forItem returns Left.
    var ticks = 0
    val badClock = () => { ticks += 1; if (ticks == 1) Now else "not-an-instant" }
    val victim = batch.items.head
    val r = EmbeddingRunner.run(
      e,
      batch,
      p => if (p == victim.textPointer) None else texts.get(p.objectKey),
      _ => None,
      badClock,
      batch.provenance
    )
    r.isLeft shouldBe true
    r.left.toOption.get.message should include("deadLetteredAt")
  }

  test("a run is reproducible: the same inputs give the same results") {
    ok(run()).results.map(_.embedding) shouldBe ok(run()).results.map(_.embedding)
  }
}
