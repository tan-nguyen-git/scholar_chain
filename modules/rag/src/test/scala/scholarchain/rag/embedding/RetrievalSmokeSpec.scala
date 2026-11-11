package scholarchain.rag.embedding

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.core.Fixtures
import scholarchain.core.Fixtures.ok
import scholarchain.core.model.*

/**
 * Retrieval smoke tests with KNOWN expected neighbours, over the in-memory exact cosine search of
 * [[InMemoryCosineIndex]].
 *
 * WHAT THIS PROVES, AND WHAT IT DOES NOT. The embedder is the local feature-hashing embedder: it is
 * NOT semantic. Every expectation below follows from shared words or identical text, so these tests
 * validate the PLUMBING (render, prepare, embed, key, record, search, context), not the quality of
 * retrieval. A semantic model needs its own evaluation on a labelled set; none exists yet.
 */
class RetrievalSmokeSpec extends AnyFunSuite with Matchers {
  import RagFixtures.*

  private val run = Pipeline.run(corpus)
  private val index = run.index

  private def nearest(i: VectorIndexName, query: String, k: Int) =
    index.search(i, run.embedText(query), k)

  private def docFor(sub: String) = run.docs.find(_.subjectId == sub).get

  test("the corpus is fully embedded: one record per summary, in the five-index layout") {
    run.prepared.deadLetters shouldBe empty
    run.records.size shouldBe corpus.size
    index.size shouldBe corpus.size
    run.records.groupBy(_.indexName).view.mapValues(_.size).toMap shouldBe Map(
      VectorIndexName.ResearcherProfileV1 -> 6,
      VectorIndexName.CollaborationCommunityV1 -> 3,
      VectorIndexName.CollaborationPathV1 -> 3,
      VectorIndexName.PaperAbstractV1 -> 3
    )
    // The topic and institution index is empty (human decision 5).
    index.search(VectorIndexName.TopicInstitutionSummaryV1, run.embedText("any"), 5) shouldBe empty
  }

  test("every text finds itself first with score 1 (identical text, exact cosine)") {
    run.docs.foreach { d =>
      val (top, score) = nearest(d.indexName, d.text, 1).head
      top.vectorKey shouldBe d.vectorKey
      score shouldBe 1.0 +- 1e-9
    }
  }

  test("a near-identical researcher text (one extra sentence) still ranks that researcher first") {
    run.docs.filter(_.indexName == VectorIndexName.ResearcherProfileV1).foreach { d =>
      val hits = nearest(d.indexName, d.text + " Query note.", 3)
      hits.head._1.vectorKey shouldBe d.vectorKey
      hits.head._2 should be > hits(1)._2
    }
  }

  test("a researcher's name finds that researcher's profile among the profiles") {
    names.foreach { n =>
      val top = nearest(VectorIndexName.ResearcherProfileV1, s"Researcher $n", 1).head._1
      top.metadata.subjectId shouldBe researcherId(n)
    }
  }

  test("a community id finds that community among the communities") {
    val smallest = Vector("Ada Lovelace", "Edsger Dijkstra", "Alan Turing")
    smallest.foreach { n =>
      val cid = communityId(researcherId(n))
      val top = nearest(VectorIndexName.CollaborationCommunityV1, s"Community $cid", 1).head._1
      top.metadata.subjectId shouldBe cid
      top.metadata.communityId shouldBe Some(cid)
    }
  }

  test("the names of two researchers find the path between them") {
    val pairs = Vector(
      ("Ada Lovelace", "Grace Hopper"),
      ("Edsger Dijkstra", "Barbara Liskov"),
      ("Alan Turing", "Donald Knuth")
    )
    pairs.foreach { (a, b) =>
      val top = nearest(VectorIndexName.CollaborationPathV1, s"path between $a and $b", 1).head._1
      val d = docFor(top.metadata.subjectId)
      Set(d.facts("nameA"), d.facts("nameB")) shouldBe Set(a, b)
    }
  }

  test("a title word finds the work whose title has it") {
    val top = nearest(VectorIndexName.PaperAbstractV1, "Selected work analytical engine", 1).head._1
    top.metadata.workId shouldBe Some(workId(1))
  }

  test("a search never crosses indexes: a researcher text asked of the path index returns paths") {
    val d = run.docs.find(_.indexName == VectorIndexName.ResearcherProfileV1).get
    nearest(VectorIndexName.CollaborationPathV1, d.text, 5).foreach { (r, _) =>
      r.indexName shouldBe VectorIndexName.CollaborationPathV1
    }
  }

  test("ties are broken by vector key, so the order of results is stable") {
    val q = run.embedText("completely unrelated query words")
    index.search(VectorIndexName.ResearcherProfileV1, q, 6) shouldBe
      index.search(VectorIndexName.ResearcherProfileV1, q, 6)
  }

  test("every hit resolves to its text through its pointer, and the hash agrees") {
    nearest(VectorIndexName.ResearcherProfileV1, "Researcher Ada Lovelace", 3).foreach { (r, _) =>
      val text = run.texts(r.textPointer.objectKey)
      scholarchain.core.ids.StableIds.textHash(text) shouldBe r.textPointer.contentHash
    }
  }

  test("a retrieved set becomes a traceable context, and the counts stay in the facts") {
    val hits = nearest(VectorIndexName.ResearcherProfileV1, "Researcher Ada Lovelace", 3).map {
      (r, score) =>
        val d = run.docOf(r.vectorKey)
        RetrievedText(r, score, d.text, d.sourceRecordIds)
    }
    val c = ok(ContextProducer.build(Some(Fixtures.QueryId), hits, EmbedRun, None))
    c.entries.head.subjectId shouldBe researcherId("Ada Lovelace")
    c.entries.foreach(_.sourceRecordIds should not be empty)
    ContextProducer.promptBlock(c) should include("NOT answered from this context")
    // The vector metadata holds no count: those are in the facts and the graph, not the index.
    run.records.foreach(_.metadata.attributes.keySet shouldBe Set("templateVersion", "origin"))
  }

  test(
    "a model change re-embeds: the same text under another dimension is a different vector set"
  ) {
    val other = Pipeline.run(corpus, embedder(64))
    other.records.map(_.embeddingModelId).distinct shouldBe Vector(Some("local-hash.v1-d64"))
    run.records.map(_.embeddingModelId).distinct shouldBe Vector(Some("local-hash.v1-d1024"))
    // The text, hash and key are the model's input only: they do not change.
    other.docs.map(_.vectorKey) shouldBe run.docs.map(_.vectorKey)
    other.docs.map(_.textHash) shouldBe run.docs.map(_.textHash)
  }
}
