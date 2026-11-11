package scholarchain.rag.embedding

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.core.Fixtures
import scholarchain.core.Fixtures.ok
import scholarchain.core.ids.StableIds
import scholarchain.core.model.*
import scholarchain.core.validation.{ErrorCode, Validation}

class WorkBuilderSpec extends AnyFunSuite with Matchers {
  import RagFixtures.*

  private val e = embedder(64)
  private val ctx = context(e)

  private def docs(ss: Vector[SemanticSummary]) = ss.map(s => ok(SummaryRenderer.render(s)))
  private def prep(ds: Vector[EmbeddableText]) = ok(WorkBuilder.prepare(ds, ctx))

  test("every rendered text becomes one valid work item with a content-addressed pointer") {
    val ds = docs(corpus)
    val r = prep(ds)
    r.deadLetters shouldBe empty
    r.duplicatesSkipped shouldBe 0
    r.prepared.size shouldBe ds.size
    r.prepared.foreach { p =>
      Validation.isValid(p.item) shouldBe true
      p.item.vectorKey shouldBe p.doc.vectorKey
      p.item.contentHash shouldBe p.doc.textHash
      p.pointer.contentHash shouldBe p.doc.textHash
      p.pointer.bucket shouldBe "scholarchain-rag"
      p.pointer.objectKey should startWith(s"embedding-text/${p.doc.indexName.wire}/")
      p.pointer.objectKey should endWith(".txt")
      p.item.modelLabel shouldBe e.model.label
      p.item.dimension shouldBe 64
      p.item.attempt shouldBe 0
    }
  }

  test("an item's provenance names the source datasets and THIS run, and the transformation") {
    val p = prep(docs(Vector(researcher("Ada Lovelace")))).prepared.head
    p.item.provenance.pipelineRunId shouldBe EmbedRun
    p.item.provenance.sources shouldBe Fixtures.sparkProv.sources
    p.item.provenance.transformationId shouldBe "rag.embed-summaries"
    p.item.provenance.codeVersion shouldBe Some("git-0123abc")
  }

  test("preparation is deterministic: the same texts give the same items and pointers") {
    val ds = docs(corpus)
    prep(ds) shouldBe prep(ds)
    prep(ds.reverse).prepared.map(_.item.workItemId).toSet shouldBe
      prep(ds).prepared.map(_.item.workItemId).toSet
  }

  test("the same key and the same text twice is kept once and counted") {
    val ds = docs(Vector(researcher("Ada Lovelace")))
    val r = prep(ds ++ ds)
    r.prepared.size shouldBe 1
    r.duplicatesSkipped shouldBe 1
    r.deadLetters shouldBe empty
  }

  test("one key holding two different texts is dead-lettered as KEY_CONFLICT and not prepared") {
    val d = docs(Vector(researcher("Ada Lovelace"))).head
    val other = "A different text for the same key."
    val clash = d.copy(text = other, textHash = StableIds.textHash(other))
    val r = prep(Vector(d, clash))
    r.prepared shouldBe empty
    r.deadLetters.map(_.reason) shouldBe Vector(DeadLetterReason.KeyConflict)
    r.deadLetters.head.vectorKey shouldBe Some(d.vectorKey)
  }

  test("malformed, empty and oversize texts are dead-lettered with their core reasons") {
    val base = docs(Vector(researcher("Ada Lovelace"))).head
    def variant(text: String, n: Int) = {
      val h = StableIds.textHash(text)
      base.copy(
        text = text,
        textHash = h,
        vectorKey = docs(Vector(work(n, "t " + n))).head.vectorKey
      )
    }
    val r = prep(
      Vector(
        variant("bad\u0000text", 1),
        variant("   ", 2),
        variant("x" * (EmbeddingContent.MaxTextChars + 1), 3)
      )
    )
    r.prepared shouldBe empty
    r.deadLetters.map(_.reason).toSet shouldBe
      Set(
        DeadLetterReason.MalformedContent,
        DeadLetterReason.EmptyText,
        DeadLetterReason.OversizeText
      )
    r.deadLetters.foreach { l =>
      Validation.isValid(l) shouldBe true
      l.provenance.pipelineRunId shouldBe EmbedRun
    }
  }

  test("a text whose hash does not match it is dead-lettered as CONTENT_HASH_MISMATCH") {
    val d = docs(Vector(researcher("Ada Lovelace"))).head
    val r = prep(Vector(d.copy(text = d.text + " tampered")))
    r.prepared shouldBe empty
    r.deadLetters.map(_.reason) shouldBe Vector(DeadLetterReason.ContentHashMismatch)
  }

  test("a control character in a work title ends in the dead-letter path, with the others intact") {
    val ds = docs(Vector(work(1, "Fine title"), work(2, "Bad\u0001title")))
    val r = prep(ds)
    r.prepared.map(_.doc.subjectId) shouldBe Vector(workId(1))
    r.deadLetters.map(_.reason) shouldBe Vector(DeadLetterReason.MalformedContent)
  }

  test("a text without provenance fails the whole preparation") {
    val d = docs(Vector(researcher("Ada Lovelace"))).head
    val err = WorkBuilder.prepare(Vector(d, d.copy(provenance = null)), ctx).left.toOption.get
    err.codes should contain(ErrorCode.Missing)
    err.message should include("provenance")
  }

  test("a model that is not valid fails the preparation") {
    val bad = ctx.copy(model = ctx.model.copy(dimension = 0))
    WorkBuilder.prepare(docs(Vector(researcher("Ada Lovelace"))), bad).isLeft shouldBe true
  }

  test("batches hold at most the core limit, are sorted, valid, and idempotent") {
    val many =
      docs((1 to EmbeddingBatchManifest.MaxItems + 5).toVector.map(i => work(i, s"Title $i")))
    val r = prep(many)
    r.prepared.size shouldBe many.size
    val bs = ok(WorkBuilder.batches(r.prepared, ctx))
    bs.size shouldBe 2
    bs.map(_.items.size).sum shouldBe many.size
    bs.head.items.size shouldBe EmbeddingBatchManifest.MaxItems
    bs.foreach { b =>
      Validation.isValid(b) shouldBe true
      b.items.map(_.workItemId) shouldBe b.items.map(_.workItemId).sorted
      b.modelLabel shouldBe e.model.label
    }
    ok(WorkBuilder.batches(r.prepared, ctx)) shouldBe bs
    ok(WorkBuilder.batches(r.prepared.reverse, ctx)).map(_.batchId) shouldBe bs.map(_.batchId)
  }

  test("metadata satisfies the index of each document class") {
    val ds = docs(corpus)
    ds.foreach { d =>
      val m = ok(WorkBuilder.metadata(d, ctx))
      m.documentType shouldBe d.documentType
      m.subjectId shouldBe d.subjectId
      m.runId shouldBe EmbedRun
      m.identityPolicyVersion shouldBe Fixtures.IdentityPolicy
      m.attributes("templateVersion") shouldBe SummaryRenderer.TemplateVersion
      m.attributes("origin") shouldBe d.origin
    }
  }

  test("a path's metadata carries both researchers and the hop count; a work's the year") {
    val p = docs(Vector(path("Ada Lovelace", "Grace Hopper", hops = 3))).head
    val pm = ok(WorkBuilder.metadata(p, ctx))
    pm.researcherId shouldBe p.facts.get("researcherA")
    pm.coResearcherId shouldBe p.facts.get("researcherB")
    pm.pathLength shouldBe Some(3)
    val w = docs(Vector(work(1, "T", year = 2019))).head
    val wm = ok(WorkBuilder.metadata(w, ctx))
    (wm.windowStartYear, wm.windowEndYear) shouldBe (Some(2019), Some(2019))
    wm.workId shouldBe Some(workId(1))
  }

  test("metadata holds no text and no count of the summary") {
    val d = docs(Vector(researcher("Ada Lovelace"))).head
    val m = ok(WorkBuilder.metadata(d, ctx))
    m.attributes.keySet shouldBe Set("templateVersion", "origin")
    m.attributes.values.forall(_.length <= VectorMetadata.MaxValueChars) shouldBe true
  }

  test("a result becomes a valid vector record that keeps its provenance and model label") {
    val run = Pipeline.run(corpus, embedder(64))
    run.records.size shouldBe corpus.size
    run.records.foreach { r =>
      Validation.isValid(r) shouldBe true
      r.embeddingModelId shouldBe Some("local-hash.v1-d64")
      r.provenance.pipelineRunId shouldBe EmbedRun
      r.provenance.sources should not be empty
    }
  }
}
