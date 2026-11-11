package scholarchain.contracts

import java.nio.file.{Files, Path as NioPath, Paths}

import scala.jdk.CollectionConverters.*

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.contracts.EmbeddingWiring.*
import scholarchain.core.model.*
import scholarchain.core.ports.TableRowSourcePort
import scholarchain.rag.embedding.*
import scholarchain.storage.load.{LoadManifestSet, LoadManifests}
import scholarchain.storage.parquet.TableRowSources

/**
 * REAL-ROW RENDERING (Phase 8, stage S12). Reads the semantic summaries of the bounded DBLP 1k
 * Spark export that Phase 8 step 0.3 wrote (`target/phase8-spark/dblp-1000/analytics/v1/`), through
 * the storage module's own read-only Parquet reader (an existing dependency; nothing is added and
 * nothing in the export is written), and runs every row through rag rendering, preparation, the
 * storage ingestion driver and the vector index fake.
 *
 * The export is git-ignored, so on a fresh clone these tests are CANCELED, never passed. A canceled
 * test is not evidence. The first test says so in its name.
 *
 * WHAT THIS SPEC IS NOT. The export carries carried conditions: identity policy `er-researcher-v1`
 * is untuned and unvalidated, and `j09-export:<run>` is snapshot-level provenance, not a source
 * record. The counts below say what crossed the boundary, not that the identities are right.
 */
final class RealExportEmbeddingContractSpec extends AnyFunSuite with Matchers {

  private val repo: NioPath = Paths.get("..").toAbsolutePath.normalize
  private val exportRoot: NioPath = repo.resolve("target/phase8-spark/dblp-1000/analytics/v1/_load")

  private def loadDirectory: Option[NioPath] =
    if (!Files.isDirectory(exportRoot)) None
    else {
      val graphs = Files.list(exportRoot).iterator().asScala.toVector.filter(Files.isDirectory(_))
      val runs = graphs.flatMap(g =>
        Files
          .list(g)
          .iterator()
          .asScala
          .toVector
          .filter(d => Files.isDirectory(d) && d.getFileName.toString.startsWith("run="))
      )
      runs.sortBy(_.getFileName.toString).lastOption
    }

  private lazy val manifests: Option[LoadManifestSet] =
    loadDirectory.map(d =>
      LoadManifests
        .readAll(d.toString)
        .fold(e => fail(s"manifests did not read: ${e.render}"), identity)
    )

  private lazy val summaries: Vector[SemanticSummary] = manifests.toVector.flatMap { m =>
    val rows = new TableRowSources()
    m.s3Vectors.tables.flatMap { ref =>
      val stream = rows.read(ref).fold(e => fail(e.render), identity)
      try
        TableRowSourcePort
          .decodeAll[SemanticSummary](stream)
          .fold(
            e => fail(e.render),
            decoded => {
              withClue("a real row failed to decode: ") { decoded.rejections shouldBe empty }
              decoded.rows
            }
          )
      finally stream.close()
    }
  }

  private def needExport(): Unit =
    assume(
      manifests.isDefined,
      "the git-ignored Phase 8 export is absent: real-row rendering NOT verified in this run"
    )

  // The dimension of the export's own vector manifest, read from it, not assumed.
  private lazy val exportDimension: Int = manifests.get.s3Vectors.dimension

  test("REAL EXPORT PRESENT: the export is read and its row count equals its manifest promise") {
    needExport()
    val promised = manifests.get.s3Vectors.tables.map(_.recordCount).sum
    info(
      s"export ${loadDirectory.get.getFileName}: ${summaries.size} rows (manifest promises $promised); " +
        summaries
          .groupBy(_.kind)
          .toVector
          .sortBy(_._1.wire)
          .map((k, v) => s"${k.wire}=${v.size}")
          .mkString(", ")
    )
    summaries.size.toLong shouldBe promised
    summaries should not be empty
  }

  test("every real summary renders: no kind, fact or value the templates cannot read") {
    needExport()
    val results = summaries.map(s => s -> SummaryRenderer.render(s))
    val failures = results.collect { case (s, Left(e)) =>
      s"${s.kind.wire} ${s.summaryId}: ${e.message}"
    }
    withClue(failures.take(5).mkString(" | ")) { failures shouldBe empty }
    val docs = results.collect { case (_, Right(d)) => d }
    docs.map(_.vectorKey).distinct.size shouldBe docs.size
    docs.foreach { d =>
      EmbeddingContent.refusal(d.text) shouldBe None
      d.provenance.sources should not be empty
      d.provenance.pipelineRunId should not be empty
    }
    // Real rows are the four Spark kinds only; there is no topic row, so the topic index stays empty.
    summaries.map(_.kind).toSet should not contain SummaryKind.Topic
    info(
      "text length min/max: " + docs.map(_.text.length).min + "/" + docs.map(_.text.length).max
    )
  }

  test("every real row's template states the identity caveat where identities are involved") {
    needExport()
    val docs = summaries.map(s => ok(SummaryRenderer.render(s)))
    docs.filter(_.documentType != VectorDocumentType.PaperAbstract).foreach { d =>
      withClue(s"${d.documentType.wire} ${d.vectorKey}: ") {
        d.text should include("has not been validated against labelled data")
        d.text should include(d.identityPolicyVersion)
      }
    }
  }

  test("every real row prepares, passes the VectorRecord validator, and survives ingestion") {
    needExport()
    val embedder = RagFixtures.embedder(exportDimension)
    val s = stage(summaries, embedder)
    withClue(
      s.prepared.deadLetters.take(3).map(d => d.reason.wire + ": " + d.detail).mkString(" | ")
    ) {
      s.prepared.deadLetters shouldBe empty
    }
    s.prepared.duplicatesSkipped shouldBe 0
    s.prepared.prepared.size shouldBe summaries.size
    // Risk 7 on REAL rows: rag's metadata function yields metadata the VectorRecord validator accepts.
    val sample = s.prepared.prepared
    sample.foreach { p =>
      val meta = WorkBuilder.metadata(p.doc, s.ctx)
      withClue(s"${p.doc.documentType.wire} ${p.doc.vectorKey}: ${meta.left.map(_.message)}") {
        meta.isRight shouldBe true
      }
    }
    val rig = rigFor(s)
    val report = ingest(rig, s)
    println("=== real-export ingestion (local fakes, local hash embedder) ===")
    println(report.render)
    report.counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe summaries.size.toLong
    report.counters(EmbeddingLedgerCounters.ItemsDeadLettered) shouldBe 0L
    report.deadLettersByReason shouldBe empty
    val byKind = summaries.groupBy(_.kind).view.mapValues(_.size.toLong).toMap
    report.storeIndexCounts(VectorIndexName.ResearcherProfileV1.wire) shouldBe byKind.getOrElse(
      SummaryKind.ResearcherProfile,
      0L
    )
    report.storeIndexCounts(VectorIndexName.CollaborationCommunityV1.wire) shouldBe byKind
      .getOrElse(SummaryKind.Community, 0L)
    report.storeIndexCounts(VectorIndexName.CollaborationPathV1.wire) shouldBe byKind.getOrElse(
      SummaryKind.CollaborationPath,
      0L
    )
    report.storeIndexCounts(VectorIndexName.PaperAbstractV1.wire) shouldBe byKind.getOrElse(
      SummaryKind.Work,
      0L
    )
    report.storeIndexCounts(VectorIndexName.TopicInstitutionSummaryV1.wire) shouldBe 0L
    // A second run in the same stores changes nothing: unchanged text is skipped.
    val before = rig.s3.keys.size
    val rerun = reingestAfterRestart(rig, s, "run-7bae84b0-9a9d-4fce-8b62-d38fc0b2ab94")
    rerun.counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe 0L
    rerun.counters(EmbeddingLedgerCounters.ItemsSkippedUnchanged) shouldBe summaries.size.toLong
    rig.s3.keys.size shouldBe before
    // Every real row's pointer resolves with a matching hash.
    s.prepared.prepared.foreach { p =>
      rig.texts.resolves(p.pointer) shouldBe Right(true)
    }
  }

  test("real rows: the vector index answers by key and leads back to the Spark summary") {
    needExport()
    val s = stage(summaries, RagFixtures.embedder(exportDimension))
    val rig = rigFor(s)
    ingest(rig, s)
    val bySummary = s.summaryById
    // One real row of each kind, nearest to its own text.
    VectorDocumentType.values.filter(_ != VectorDocumentType.TopicInstitutionSummary).foreach { t =>
      val p =
        s.prepared.prepared.find(_.doc.documentType == t).getOrElse(fail(s"no real ${t.wire} row"))
      val hit = nearest(rig, s, p.doc, 1).head
      hit.vectorKey shouldBe p.doc.vectorKey
      val summary = bySummary(hit.metadata.get.attributes("origin").stripPrefix("summary:"))
      summary.provenance.sources should not be empty
      hit.metadata.get.runId shouldBe RagFixtures.EmbedRun
    }
  }
}
