package scholarchain.rag.embedding

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.core.Fixtures
import scholarchain.core.Fixtures.ok
import scholarchain.core.ids.{IdKind, StableIds}
import scholarchain.core.model.*
import scholarchain.core.validation.ErrorCode

class SummaryRendererSpec extends AnyFunSuite with Matchers {
  import RagFixtures.*

  private def render(s: SemanticSummary) = ok(SummaryRenderer.render(s))

  private val researcherS = researcher("Ada Lovelace")
  private val communityS = community("Ada Lovelace")
  private val pathS = path("Ada Lovelace", "Grace Hopper")
  private val workS = work(1, "Notes on the analytical engine")

  test("rendering is deterministic: the same summary gives the same text, hash and key") {
    Vector(researcherS, communityS, pathS, workS).foreach { s =>
      val a = render(s)
      val b = render(s)
      a shouldBe b
      a.textHash shouldBe StableIds.textHash(a.text)
    }
  }

  test("each kind goes to its index, with the key shape of its document class") {
    val r = render(researcherS)
    r.indexName shouldBe VectorIndexName.ResearcherProfileV1
    r.vectorKey should startWith("prf:")
    render(communityS).indexName shouldBe VectorIndexName.CollaborationCommunityV1
    render(communityS).vectorKey should startWith("prf:")
    render(pathS).indexName shouldBe VectorIndexName.CollaborationPathV1
    render(pathS).vectorKey should startWith("chk:")
    render(workS).indexName shouldBe VectorIndexName.PaperAbstractV1
    render(workS).vectorKey should startWith("chk:")
    StableIds.isValid(IdKind.Profile, r.vectorKey) shouldBe true
  }

  test("every required fact value appears in the text, and the text is built from facts only") {
    Vector(researcherS, communityS, pathS, workS).foreach { s =>
      val d = render(s)
      SummaryRenderer.RequiredFacts(s.kind).foreach { k =>
        withClue(s"${s.kind.wire}.$k: ") { d.text should include(s.facts(k)) }
      }
    }
  }

  test("the templates hold no number of their own: removing the facts leaves no digit") {
    Vector(researcherS, communityS, pathS, workS).foreach { s =>
      val d = render(s)
      val stripped = (s.facts.values.toVector :+ s.identityPolicyVersion)
        .sortBy(-_.length)
        .foldLeft(d.text)((t, v) => t.replace(v, ""))
      withClue(s"${s.kind.wire}: ") { stripped.exists(_.isDigit) shouldBe false }
    }
  }

  test(
    "identity-dependent texts keep the unvalidated-identity statement; a work text does not need it"
  ) {
    Vector(researcherS, communityS, pathS).foreach { s =>
      render(s).text should include(statement())
      render(s).text should include("has not been validated against labelled data")
    }
    render(workS).text should include("before identity resolution")
    render(workS).text should not include "has not been validated"
  }

  test("the statement names the identity policy of the summary") {
    val d = render(researcherS)
    d.text should include(Fixtures.IdentityPolicy)
    d.identityPolicyVersion shouldBe Fixtures.IdentityPolicy
  }

  test("a changed fact changes the text and therefore the key; the key never covers two texts") {
    val a = render(researcher("Ada Lovelace", pubs = 5))
    val b = render(researcher("Ada Lovelace", pubs = 6))
    a.text should not be b.text
    a.vectorKey should not be b.vectorKey
    a.subjectId shouldBe b.subjectId
  }

  test("whitespace in a fact is normalized, so a title with line breaks is one line") {
    val d = render(work(2, "A note on\n  two   problems\tin graphs"))
    d.text should include("A note on two problems in graphs")
    d.text should not include "\n"
  }

  test("a control character in a fact is kept, so the work builder can dead-letter it") {
    val d = render(work(3, "Bad\u0000title"))
    d.text should include("\u0000")
  }

  test("a summary missing a fact the template needs is refused, naming the fact") {
    val broken = researcherS.copy(facts = researcherS.facts - "weightedDegree")
    // Recompute nothing: the validator accepts the facts map, the renderer refuses the gap.
    val err = SummaryRenderer.render(broken).left.toOption.get
    err.codes should contain(ErrorCode.Missing)
    err.message should include("weightedDegree")
    val blank = researcherS.copy(facts = researcherS.facts.updated("displayName", "  "))
    SummaryRenderer.render(blank).left.toOption.get.message should include("displayName")
  }

  test("a summary without provenance fails, whatever else it holds") {
    val err = SummaryRenderer.render(researcherS.copy(provenance = null)).left.toOption.get
    err.codes should contain(ErrorCode.Missing)
    SummaryRenderer.render(null).isLeft shouldBe true
  }

  test("a tampered summary (text hash that does not match) fails validation, not rendering") {
    val tampered = researcherS.copy(text = researcherS.text + " extra")
    SummaryRenderer.render(tampered).left.toOption.get.codes should contain(ErrorCode.IdMismatch)
  }

  test("a topic summary has no template and no index (decision 5: the topic index stays empty)") {
    SummaryRenderer.indexOf(SummaryKind.Topic) shouldBe None
    val topicId = Fixtures.topic.topicId
    val topic = ok(
      SemanticSummary.create(
        SummaryKind.Topic,
        topicId,
        None,
        Fixtures.IdentityPolicy,
        Fixtures.GraphPolicy,
        "A topic.",
        Map("topicId" -> topicId),
        Vector(topicId),
        "semantic-v1",
        Fixtures.sparkProv
      )
    )
    val err = SummaryRenderer.render(topic).left.toOption.get
    err.codes should contain(ErrorCode.Invariant)
    err.message should include("no template")
  }

  test("the rendered text carries the source's provenance and source record ids") {
    val d = render(pathS)
    d.provenance shouldBe pathS.provenance
    d.sourceRecordIds shouldBe pathS.sourceRecordIds
    d.origin shouldBe s"summary:${pathS.summaryId}"
    d.templateVersion shouldBe SummaryRenderer.TemplateVersion
  }

  test("the path template says the hops are in the path evidence, not in the text") {
    render(pathS).text should include("path evidence")
  }
}
