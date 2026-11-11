package scholarchain.rag.embedding

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.core.Fixtures
import scholarchain.core.Fixtures.ok
import scholarchain.core.model.*
import scholarchain.core.validation.{ErrorCode, Validation}

class ContextProducerSpec extends AnyFunSuite with Matchers {
  import RagFixtures.*

  private val run = Pipeline.run(corpus, embedder(64))

  private def hit(i: Int, score: Double): RetrievedText = {
    val r = run.records(i)
    val d = run.docOf(r.vectorKey)
    RetrievedText(r, score, d.text, d.sourceRecordIds)
  }

  private def build(hits: Vector[RetrievedText]) =
    ContextProducer.build(Some(Fixtures.QueryId), hits, EmbedRun, Some("git-0123abc"))

  test("a context ranks by score, numbers entries from 1 and validates") {
    val c = ok(build(Vector(hit(0, 0.2), hit(1, 0.9), hit(2, 0.5))))
    Validation.isValid(c) shouldBe true
    c.entries.map(_.ordinal) shouldBe Vector(1, 2, 3)
    c.entries.map(_.score) shouldBe Vector(0.9, 0.5, 0.2)
    c.entries.map(_.vectorKey) shouldBe Vector(1, 2, 0).map(run.records(_).vectorKey)
    c.queryId shouldBe Some(Fixtures.QueryId)
  }

  test("each entry keeps its key, pointer, model label and source records") {
    val c = ok(build(Vector(hit(0, 0.7))))
    val e = c.entries.head
    val r = run.records.head
    e.vectorKey shouldBe r.vectorKey
    e.textPointer shouldBe r.textPointer
    e.embeddingModelId shouldBe "local-hash.v1-d64"
    e.sourceRecordIds should not be empty
    e.subjectId shouldBe r.metadata.subjectId
    e.documentType shouldBe r.metadata.documentType
  }

  test("a key hit twice appears once, with its best score") {
    val c = ok(build(Vector(hit(0, 0.3), hit(0, 0.8), hit(1, 0.5))))
    c.entries.size shouldBe 2
    c.entries.head.score shouldBe 0.8
  }

  private lazy val big = Pipeline.run(
    (1 to 30).toVector.map(i => work(i, ("longword " * 120).trim + s" $i")),
    embedder(64)
  )

  private def bigHit(i: Int, score: Double): RetrievedText = {
    val r = big.records(i)
    val d = big.docOf(r.vectorKey)
    RetrievedText(r, score, d.text, d.sourceRecordIds)
  }

  test("a snippet is one line, cut at its bound and marked") {
    ContextProducer.snippet("a b " * 400, 50).length should be <= 50
    ContextProducer.snippet("a b " * 400, 50) should endWith("...")
    ContextProducer.snippet("  one\n two ", 50) shouldBe "one two"
    ContextProducer.snippet("short", 50) shouldBe "short"
  }

  test("at most the core maximum of entries, and the snippets stay within the total budget") {
    val c = ok(build((0 until 25).toVector.map(i => bigHit(i, 1.0 - i * 0.01))))
    c.entries.size shouldBe SemanticContext.MaxEntries
    c.entries.map(_.snippet.length).sum should be <= SemanticContext.MaxTotalSnippetChars
    c.entries.foreach { e =>
      e.snippet should not include "\n"
      e.snippet.length should be <= SemanticContext.MaxSnippetChars
      e.snippet should endWith("...")
    }
    c.entries.map(_.ordinal) shouldBe (1 to SemanticContext.MaxEntries).toVector
  }

  test(
    "the rendered context says it is similarity only; the prompt block adds the exact-facts rule"
  ) {
    val c = ok(build(Vector(hit(0, 0.9))))
    c.render.linesIterator.next() shouldBe "SEMANTIC-CONTEXT similarity only; not exact facts"
    val block = ContextProducer.promptBlock(c)
    block should startWith(ContextProducer.ExactFactsNotice)
    block should include("NOT answered from this context")
    block should include("shortest paths")
    block should include("bridge metrics")
    block should include("unvalidated")
    block should include(c.render)
  }

  test("a hit without provenance fails the whole context") {
    val bad = hit(0, 0.9).copy(record = run.records.head.copy(provenance = null))
    val err = build(Vector(bad, hit(1, 0.5))).left.toOption.get
    err.codes should contain(ErrorCode.Missing)
    err.message should include("provenance")
  }

  test("a hit without source record ids fails the whole context") {
    build(Vector(hit(0, 0.9).copy(sourceRecordIds = Vector.empty))).isLeft shouldBe true
  }

  test("a text that does not hash to its pointer is refused") {
    val err = build(Vector(hit(0, 0.9).copy(text = "something else"))).left.toOption.get
    err.codes should contain(ErrorCode.IdMismatch)
  }

  test("no hits, a null record or a non-finite score fail") {
    build(Vector.empty).isLeft shouldBe true
    build(Vector(hit(0, 0.9).copy(record = null))).isLeft shouldBe true
    build(Vector(hit(0, Double.NaN))).isLeft shouldBe true
  }

  test("the context's provenance names this run and every source of its entries") {
    val c = ok(build(Vector(hit(0, 0.9), hit(7, 0.4))))
    c.provenance.pipelineRunId shouldBe EmbedRun
    c.provenance.transformationId shouldBe "rag.semantic-context"
    c.provenance.sources.toSet shouldBe Fixtures.sparkProv.sources.toSet
  }

  test("the context id covers the query and the entries, so a different order or query differs") {
    val a = ok(build(Vector(hit(0, 0.9), hit(1, 0.5))))
    val b = ok(build(Vector(hit(0, 0.1), hit(1, 0.5))))
    a.contextId should not be b.contextId
    ok(ContextProducer.build(None, Vector(hit(0, 0.9)), EmbedRun, None)).contextId should not be
      ok(build(Vector(hit(0, 0.9)))).contextId
  }

  test("a context round-trips through the core JSON codec") {
    val c = ok(build(Vector(hit(0, 0.9), hit(1, 0.5))))
    val json = scholarchain.core.json.Json.encode(c).toOption.get
    scholarchain.core.json.Json.decode[SemanticContext](json) shouldBe Right(c)
  }
}
