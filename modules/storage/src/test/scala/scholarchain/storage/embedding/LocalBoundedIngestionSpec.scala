package scholarchain.storage.embedding

import org.scalatest.freespec.AnyFreeSpec
import org.scalatest.matchers.should.Matchers
import scholarchain.core.Fixtures
import scholarchain.core.model.{DeadLetterReason, EmbeddingLedgerCounters, VectorIndexName}
import scholarchain.storage.embedding.EmbeddingKit.*

/**
 * The bounded LOCAL ingestion run of stage S09 (human decisions 2 and 3: local only, about 1,062
 * units). It runs the driver over the in-memory fakes with a SYNTHETIC corpus shaped like the real
 * Phase 8 input (researcher 120, community 886, path 36, paper 20, topic-institution 0) plus a few
 * deliberately bad inputs, and prints the report. Every number is counted by the run itself.
 *
 * WHAT THE NUMBERS ARE NOT. They are local, in-memory, single-thread numbers of the storage code
 * with a trivial embedder. They say nothing about S3 Vectors, S3, DynamoDB or Bedrock throughput,
 * latency or cost, and the synthetic texts are not the real export's texts.
 */
final class LocalBoundedIngestionSpec extends AnyFreeSpec with Matchers {
  private val Run1 = "run-6a9d73af-8f8c-4ebd-9a51-c27ebfa19a83"
  private val Run2 = "run-7bae84b0-9a9d-4fce-8b62-d38fc0b2ab94"

  private def corpus(m: scholarchain.core.model.EmbeddingModelVersion): Vector[Doc] = {
    def make(index: VectorIndexName, count: Int) =
      (1 to count).toVector.map(n =>
        doc(index, n, s"${index.wire} document $n about collaboration topic ${n % 17}", m)
      )
    make(VectorIndexName.ResearcherProfileV1, 120) ++
      make(VectorIndexName.CollaborationCommunityV1, 886) ++
      make(VectorIndexName.CollaborationPathV1, 36) ++
      make(VectorIndexName.PaperAbstractV1, 20)
  }

  "the bounded local run: counts, throughput, rejects, duplicates, index counts, idempotent rerun" in {
    val m = model("v1-d1024", 1024)
    val rig = new Rig(m)
    val good = corpus(m)
    good.size shouldBe 1062
    val bad = Vector(
      doc(VectorIndexName.ResearcherProfileV1, 900, "bad\u0001one", m),
      doc(VectorIndexName.PaperAbstractV1, 900, "bad\u0002two", m),
      doc(VectorIndexName.CollaborationPathV1, 900, "bad\u0003three", m),
      doc(VectorIndexName.CollaborationCommunityV1, 900, "bad\u0004four", m)
    )
    // One key with two different texts, and ten repeated sources.
    val clashA = doc(VectorIndexName.ResearcherProfileV1, 901, "wording A", m)
    val clashB = doc(VectorIndexName.ResearcherProfileV1, 901, "wording B", m)
    val repeats = good.take(10)
    val all = good ++ bad ++ Vector(clashA, clashB) ++ repeats
    rig.register(all)

    val first = rig.driver(batchSize = 200).run(Run1, all.map(_.source), Fixtures.embedProv)
    val report = first.fold(e => fail(e.render), identity)
    println("=== local bounded ingestion, run 1 ===")
    println(report.render)

    report.sourcesReceived shouldBe all.size
    report.duplicatesCollapsed shouldBe 10
    report.counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe 1062L
    report.counters(EmbeddingLedgerCounters.ItemsRetried) shouldBe 0L
    report.deadLettersByReason shouldBe Map(
      DeadLetterReason.MalformedContent.wire -> 4,
      DeadLetterReason.KeyConflict.wire -> 2
    )
    report.indexCounts(VectorIndexName.ResearcherProfileV1.wire) shouldBe 120L
    report.storeIndexCounts(VectorIndexName.CollaborationCommunityV1.wire) shouldBe 886L
    report.storeIndexCounts(VectorIndexName.CollaborationPathV1.wire) shouldBe 36L
    report.storeIndexCounts(VectorIndexName.PaperAbstractV1.wire) shouldBe 20L
    report.storeIndexCounts(VectorIndexName.TopicInstitutionSummaryV1.wire) shouldBe 0L
    report.textObjectsInserted shouldBe 1062
    report.batchesSubmitted shouldBe 6 // 1062 items in batches of at most 200

    // A rerun in a fresh process (new queue, same stores): nothing new is written.
    val objectsAfterFirst = rig.s3.keys.size
    val vectorsAfterFirst =
      VectorIndexName.values.map(i => rig.vectorsClient.vectorCount(BaseVectorBucket, i.wire)).sum
    val rerunDriver = new EmbeddingIngestionDriver(
      new ManifestEmbeddingQueue,
      rig.texts,
      rig.processorFor(),
      rig.targets,
      m,
      Some(rig.ledger),
      rig.now,
      200,
      20,
      (b, i) => Some(rig.vectorsClient.vectorCount(b, i.wire).toLong)
    )
    val rerun = rerunDriver
      .run(Run2, all.map(_.source), Fixtures.embedProv)
      .fold(e => fail(e.render), identity)
    println("=== local bounded ingestion, rerun with new run id ===")
    println(rerun.render)
    rerun.counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe 0L
    rerun.counters(EmbeddingLedgerCounters.ItemsSkippedUnchanged) shouldBe 1062L
    rerun.textObjectsInserted shouldBe 0
    rerun.textObjectsUnchanged shouldBe 1062
    VectorIndexName.values
      .map(i => rig.vectorsClient.vectorCount(BaseVectorBucket, i.wire))
      .sum shouldBe vectorsAfterFirst
    // The rerun adds exactly one object: its own ledger row is in DynamoDB, not S3, so S3 is equal.
    rig.s3.keys.size shouldBe objectsAfterFirst

    println(
      s"object counts: text objects=${rig.s3.count(TextBucket, "embedding-text/")} " +
        s"index-spec objects=${rig.s3.count(IdentityBucket, "graph/v1/vector-index/")} " +
        s"vectors=$vectorsAfterFirst ledger rows=2 (DynamoDB)"
    )
    println(
      "NOTE: local in-memory numbers with a trivial embedder and a synthetic corpus; no cloud " +
        "throughput, latency or cost is implied."
    )
  }
}
