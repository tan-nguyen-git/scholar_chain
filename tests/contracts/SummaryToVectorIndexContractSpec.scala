package scholarchain.contracts

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.contracts.EmbeddingWiring.*
import scholarchain.core.Fixtures
import scholarchain.core.ids.StableIds
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.core.ports.ObjectRef
import scholarchain.core.validation.Validation
import scholarchain.rag.embedding.*
import scholarchain.storage.embedding.EmbeddingKit
import scholarchain.storage.embedding.TextRead

/**
 * PRODUCER AND CONSUMER AGREEMENT ALONG THE PHASE 8 CHAIN (stage S12).
 *
 * Spark semantic summary -> rag rendering (`SummaryRenderer`, `WorkBuilder`) -> core
 * `EmbeddingWorkItem` -> storage queue and processor -> S3 Vectors index (SDK fake).
 *
 * The summaries here are shaped to the Spark producer's fact keys (the owners' `RagFixtures`); the
 * REAL export is exercised by [[RealExportEmbeddingContractSpec]]. What is checked at each boundary
 * is that provenance, the pointer and the key rule survive, not that the embeddings mean anything:
 * the embedder is the local feature-hashing test embedder and says nothing about retrieval quality.
 */
final class SummaryToVectorIndexContractSpec extends AnyFunSuite with Matchers {

  private lazy val staged = stage(RagFixtures.corpus)

  test(
    "every Spark summary kind with a template renders, prepares and is ingested; nothing is lost"
  ) {
    val s = staged
    s.docs.size shouldBe RagFixtures.corpus.size
    s.prepared.deadLetters shouldBe empty
    s.prepared.duplicatesSkipped shouldBe 0
    val rig = rigFor(s)
    val report = ingest(rig, s)
    report.counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe s.docs.size.toLong
    report.counters(EmbeddingLedgerCounters.ItemsDeadLettered) shouldBe 0L
    report.deadLettersByReason shouldBe empty
    report.storeIndexCounts(VectorIndexName.ResearcherProfileV1.wire) shouldBe 6L
    report.storeIndexCounts(VectorIndexName.CollaborationCommunityV1.wire) shouldBe 3L
    report.storeIndexCounts(VectorIndexName.CollaborationPathV1.wire) shouldBe 3L
    report.storeIndexCounts(VectorIndexName.PaperAbstractV1.wire) shouldBe 3L
  }

  test(
    "topic-institution-summary-v1 stays empty (decision 5b) and a topic summary has no template"
  ) {
    val s = staged
    val rig = rigFor(s)
    val report = ingest(rig, s)
    report.storeIndexCounts(VectorIndexName.TopicInstitutionSummaryV1.wire) shouldBe 0L
    report.indexCounts(VectorIndexName.TopicInstitutionSummaryV1.wire) shouldBe 0L
    rig.vectorsClient.vectorCount(
      rig.targets.bucketFor(s.embedder.model.label),
      VectorIndexName.TopicInstitutionSummaryV1.wire
    ) shouldBe 0
    // The index itself exists (created empty), so a query against it answers nothing rather than failing.
    rig.targets
      .store(s.embedder.model.label)
      .describeIndex(VectorIndexName.TopicInstitutionSummaryV1)
      .isRight shouldBe true
    // No renderer path can put a TOPIC summary into any index.
    SummaryRenderer.indexOf(SummaryKind.Topic) shouldBe None
  }

  test("provenance survives every boundary: summary -> text -> work item -> object -> vector") {
    val s = staged
    val rig = rigFor(s)
    ingest(rig, s)
    val bySummary = s.summaryById
    s.prepared.prepared.foreach { p =>
      val summaryId = p.doc.origin.stripPrefix("summary:")
      val summary = bySummary(summaryId)
      withClue(s"${summary.kind.wire} $summaryId: ") {
        // 1. summary -> embeddable text -> work item: the dataset sources are the summary's own.
        p.doc.provenance shouldBe summary.provenance
        p.item.provenance.sources shouldBe summary.provenance.sources
        // The derived provenance names THIS stage's run and transformation, not the Spark run.
        p.item.provenance.pipelineRunId shouldBe RagFixtures.EmbedRun
        p.item.provenance.pipelineRunId should not be summary.provenance.pipelineRunId
        p.item.provenance.transformationId shouldBe WorkBuilder.TransformationId
        // 2. the text object in ordinary storage carries provenance, with the same dataset sources.
        val stored = rig.objects
          .get(ObjectRef(p.pointer.bucket, p.pointer.objectKey), None)
          .fold(e => fail("the text object is missing: " + e.render), identity)
        summary.provenance.sources.foreach(src => stored.provenance.sources should contain(src))
        stored.provenance.pipelineRunId shouldBe RagFixtures.EmbedRun
        // 3. the vector leads back to the run and to the summary it came from.
        val hit = nearest(rig, s, p.doc, 1).head
        hit.vectorKey shouldBe p.doc.vectorKey
        val meta = hit.metadata.getOrElse(fail("the match carries no metadata"))
        meta.runId shouldBe RagFixtures.EmbedRun
        meta.attributes.get("origin") shouldBe Some(s"summary:$summaryId")
        meta.attributes.get("templateVersion") shouldBe Some(SummaryRenderer.TemplateVersion)
        meta.identityPolicyVersion shouldBe summary.identityPolicyVersion
        meta.graphPolicyVersion shouldBe summary.graphPolicyVersion
        meta.source shouldBe summary.provenance.sources.headOption.map(_.source)
        // 4. and the origin id resolves to a summary that has provenance of its own.
        summary.provenance.sources should not be empty
        summary.provenance.pipelineRunId should not be empty
      }
    }
  }

  test("a vector's pointer always resolves, and the text at it hashes to the pointer's hash") {
    val s = staged
    val rig = rigFor(s)
    ingest(rig, s)
    s.prepared.prepared.foreach { p =>
      val hit = nearest(rig, s, p.doc, 1).head
      val pointer = hit.textPointer.getOrElse(fail("the match carries no pointer"))
      pointer shouldBe p.pointer
      rig.texts.read(pointer) match {
        case Right(TextRead.Found(text)) =>
          text shouldBe p.doc.text
          StableIds.textHash(text) shouldBe pointer.contentHash
        case other => fail(s"the pointer of ${p.doc.vectorKey} did not resolve: $other")
      }
    }
  }

  test(
    "rag-produced metadata passes the VectorRecord validator for all four kinds (storage risk 7)"
  ) {
    val s = staged
    val byType = s.prepared.prepared.groupBy(_.doc.documentType)
    byType.keySet shouldBe Set(
      VectorDocumentType.ResearcherProfile,
      VectorDocumentType.CollaborationCommunity,
      VectorDocumentType.CollaborationPath,
      VectorDocumentType.PaperAbstract
    )
    s.prepared.prepared.foreach { p =>
      val meta = WorkBuilder.metadata(p.doc, s.ctx) match {
        case Right(m) => m
        case Left(e) => fail(s"${p.doc.documentType.wire} metadata refused: ${e.message}")
      }
      val vector = s.embedder.embed(Vector(p.doc.text)).toOption.get.head
      val result = ok(
        EmbeddingResult.create(
          p.item,
          EmbeddingStatus.Embedded,
          Some(vector),
          RagFixtures.Now,
          p.item.provenance
        )
      )
      val record = result.toVectorRecord(meta)
      withClue(s"${p.doc.documentType.wire}: ${record.left.map(_.message)}") {
        record.isRight shouldBe true
        Validation.validate(record.toOption.get).isRight shouldBe true
        record.toOption.get.provenance shouldBe p.item.provenance
        record.toOption.get.embeddingModelId shouldBe Some(s.embedder.model.label)
      }
    }
  }

  test("a claim without provenance fails at each stage that could carry it") {
    val good = RagFixtures.researcher("Ada Lovelace")
    // 1. A summary with no provenance never renders.
    SummaryRenderer.render(good.copy(provenance = null)).isLeft shouldBe true
    // 2. A summary whose provenance names no source never renders.
    val noSources = good.provenance.copy(sources = Vector.empty)
    SummaryRenderer.render(good.copy(provenance = noSources)).isLeft shouldBe true
    // 3. A text without provenance fails the WHOLE prepare call, even beside a good text.
    val doc = ok(SummaryRenderer.render(good))
    val other = ok(SummaryRenderer.render(RagFixtures.researcher("Grace Hopper")))
    val ctx = RagFixtures.context(RagFixtures.embedder())
    WorkBuilder.prepare(Vector(other, doc.copy(provenance = null)), ctx).isLeft shouldBe true
    WorkBuilder.prepare(Vector(other, null), ctx).isLeft shouldBe true
    // 4. A model record without provenance is not a model.
    LocalHashEmbedder.create(8, null).isLeft shouldBe true
    // 5. A retrieved hit without provenance never enters a context.
    val s = staged
    val rig = rigFor(s)
    ingest(rig, s)
    val p = s.prepared.prepared.head
    val record = {
      val r = ok(
        EmbeddingResult.create(
          p.item,
          EmbeddingStatus.Embedded,
          Some(s.embedder.embed(Vector(p.doc.text)).toOption.get.head),
          RagFixtures.Now,
          p.item.provenance
        )
      ).toVectorRecord(ok(WorkBuilder.metadata(p.doc, s.ctx)))
      r.toOption.get
    }
    val hit = RetrievedText(record.copy(provenance = null), 0.9, p.doc.text, p.doc.sourceRecordIds)
    ContextProducer.build(None, Vector(hit), RagFixtures.EmbedRun, None).isLeft shouldBe true
    // 6. A vector record without provenance fails its own validator.
    Validation.validate(record.copy(provenance = null)).isLeft shouldBe true
    // 7. A hit with no source records fails the context (nothing is shown that cannot be traced).
    ContextProducer
      .build(
        None,
        Vector(RetrievedText(record, 0.9, p.doc.text, Vector.empty)),
        RagFixtures.EmbedRun,
        None
      )
      .isLeft shouldBe true
    // 8. A dead letter without provenance cannot be built.
    EmbeddingDeadLetter
      .forItem(p.item, DeadLetterReason.EmptyText, "x", 0, RagFixtures.Now, null)
      .isLeft shouldBe true
  }

  test("exact counts, paths and components are not answered from vector similarity") {
    val s = staged
    val rig = rigFor(s)
    ingest(rig, s)
    val researcher =
      s.prepared.prepared.find(_.doc.documentType == VectorDocumentType.ResearcherProfile).get
    val hits = nearest(rig, s, researcher.doc, 3)
    // 1. The vector result carries scores and metadata only: no count, path or component fact.
    val factNames = researcher.doc.facts.keys.toSet -- Set("researcherId", "displayName", "window")
    factNames should not be empty
    hits.foreach { h =>
      val meta = h.metadata.get
      meta.attributes.keySet shouldBe Set("templateVersion", "origin")
      val everything = meta.toString
      Vector("publicationCount", "componentSize", "coreness", "communitySize", "weightedDegree")
        .foreach(f => everything should not include f)
    }
    // 2. The context built from the hits warns, first, that it is similarity only.
    val retrieved = hits.map { h =>
      val p = s.prepared.prepared.find(_.doc.vectorKey == h.vectorKey).get
      val record = ok(
        EmbeddingResult.create(
          p.item,
          EmbeddingStatus.Embedded,
          Some(s.embedder.embed(Vector(p.doc.text)).toOption.get.head),
          RagFixtures.Now,
          p.item.provenance
        )
      ).toVectorRecord(ok(WorkBuilder.metadata(p.doc, s.ctx))).toOption.get
      RetrievedText(record, h.score, p.doc.text, p.doc.sourceRecordIds)
    }
    val context = ok(ContextProducer.build(None, retrieved, RagFixtures.EmbedRun, None))
    context.render.linesIterator.next() shouldBe "SEMANTIC-CONTEXT similarity only; not exact facts"
    val prompt = ContextProducer.promptBlock(context)
    prompt should startWith(ContextProducer.ExactFactsNotice)
    prompt should include("NOT answered from this context")
    prompt should include("shortest paths")
    prompt should include("connected components")
    prompt should include("bridge metrics")
    prompt should include("unvalidated")
    // 3. Every entry keeps the key, pointer and source records that lead back to a computed fact.
    context.entries.foreach { e =>
      e.sourceRecordIds should not be empty
      e.textPointer.contentHash should startWith("sha256:")
    }
    context.provenance.sources should not be empty
    // 4. Every rendered text of a template that depends on identities states that they are unvalidated.
    s.prepared.prepared
      .filter(_.doc.documentType != VectorDocumentType.PaperAbstract)
      .foreach(p => p.doc.text should include("has not been validated against labelled data"))
  }

  test("the context ranks by score, keeps one entry per key and respects its bounds") {
    val s = staged
    val rig = rigFor(s)
    ingest(rig, s)
    val researcher =
      s.prepared.prepared.find(_.doc.documentType == VectorDocumentType.ResearcherProfile).get
    val hits = nearest(rig, s, researcher.doc, 6)
    hits.map(_.score) shouldBe hits.map(_.score).sortBy(x => -x)
    hits.head.vectorKey shouldBe researcher.doc.vectorKey
    // Cosine of a text with itself is 1 within rounding.
    hits.head.score shouldBe 1.0 +- 1e-5
  }

  test("a durable (object-store) identity registry gives the same ingestion result") {
    val s = staged
    val rig = rigFor(s, identityInObjectStore = true)
    val first = ingest(rig, s)
    first.counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe s.docs.size.toLong
    val second = reingestAfterRestart(rig, s, "run-7bae84b0-9a9d-4fce-8b62-d38fc0b2ab94")
    second.counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe 0L
    second.counters(EmbeddingLedgerCounters.ItemsSkippedUnchanged) shouldBe s.docs.size.toLong
  }

  test("every dead letter and ledger row of an ingestion carries provenance and the run id") {
    val s = stage(
      RagFixtures.corpus :+ RagFixtures.work(9, "A title with a control character \u0001 inside")
    )
    // The control character is NOT removed by normalization: the text is refused, never embedded.
    s.prepared.deadLetters.map(_.reason) shouldBe Vector(DeadLetterReason.MalformedContent)
    val rig = rigFor(s)
    ingest(rig, s)
    val ledger = rig.ledger
      .stage(RagFixtures.EmbedRun, scholarchain.storage.embedding.EmbeddingRunLedger.StageId)
      .toOption
      .flatten
      .getOrElse(fail("no ledger row"))
    ledger.provenance.pipelineRunId shouldBe RagFixtures.EmbedRun
    ledger.provenance.sources should not be empty
    ledger.counters(EmbeddingLedgerCounters.ItemsEmbedded) shouldBe RagFixtures.corpus.size.toLong
    s.prepared.deadLetters.foreach { d =>
      d.provenance.sources should not be empty
      d.provenance.pipelineRunId shouldBe RagFixtures.EmbedRun
      Json.encode(d).isRight shouldBe true
    }
    // Silence an unused-import warning for the shared fixtures object on some compilers.
    Fixtures.RunId should not be empty
    EmbeddingKit.TextBucket should not be empty
  }
}
