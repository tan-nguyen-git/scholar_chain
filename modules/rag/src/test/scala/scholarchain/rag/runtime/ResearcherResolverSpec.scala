package scholarchain.rag.runtime

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.core.model.{AbstainReason, ConfidenceCalibration, ResolutionStatus}

/** Identity abstention (Phase 9 human decision 6): no numeric threshold ever picks a candidate. */
class ResearcherResolverSpec extends AnyFunSuite with Matchers {
  import RuntimeFixtures.*

  private def resolve(name: String, cfg: RuntimeConfig = config) = {
    val dir = new FakeDirectory()
    val r = new ResearcherResolverAgent(dir, cfg).resolveOne(queryId(20), 0, name)
    (r.fold(e => throw new AssertionError(e), identity), dir)
  }

  test("one candidate above the floor resolves, with its evidence and an UNCALIBRATED confidence") {
    val (r, _) = resolve("Grace Hopper")
    r.status shouldBe ResolutionStatus.Resolved
    r.resolvedResearcherId shouldBe Some(Grace)
    val c = r.candidates.head
    c.identityConfidenceCalibration shouldBe ConfidenceCalibration.Uncalibrated
    c.sourceIdentifiers should contain key "dblp"
    c.affiliations should not be empty
    r.provenance.pipelineRunId shouldBe RuntimeRun
    r.provenance.sources.map(_.datasetId) should contain("dblp")
  }

  test("two namesakes abstain as AMBIGUOUS even when one confidence is far higher") {
    val (r, _) = resolve("Alan Turing")
    r.status shouldBe ResolutionStatus.Ambiguous
    r.abstainReason shouldBe Some(AbstainReason.AmbiguousName)
    r.resolvedResearcherId shouldBe None
    r.candidates.map(_.researcherId).toSet shouldBe Set(Alan, AlanNamesake)
    r.candidates.map(_.identityConfidence).toSet shouldBe Set(0.99, 0.4)
    r.candidates.forall(
      _.identityConfidenceCalibration == ConfidenceCalibration.Uncalibrated
    ) shouldBe true
  }

  test("a name nobody carries is NOT_FOUND and abstains") {
    val (r, _) = resolve("Nobody Atall")
    r.status shouldBe ResolutionStatus.NotFound
    r.abstainReason shouldBe Some(AbstainReason.NoCandidateAboveFloor)
    r.candidates shouldBe empty
  }

  test("a truncated lookup abstains even when only one candidate is listed") {
    val tight = config.copy(limits = config.limits.copy(lookupLimit = 1))
    val (r, _) = resolve("Alan Turing", tight)
    r.status shouldBe ResolutionStatus.Ambiguous
    r.abstainReason shouldBe Some(AbstainReason.CandidatesTruncated)
    r.candidatesTruncated shouldBe true
  }

  test("a raised floor narrows the candidates; it never selects by confidence") {
    val (r, _) = resolve("A. Turing", config.copy(similarityFloor = 0.99))
    r.status shouldBe ResolutionStatus.Resolved
    r.resolvedResearcherId shouldBe Some(AlanNamesake)
  }

  test("an injection-shaped name is passed to the directory as data, verbatim, and abstains") {
    val name = "Ada'}) MATCH (n) DETACH DELETE n //"
    val (r, dir) = resolve(name)
    dir.lookups.map(_.nameTerm) shouldBe Vector(name)
    r.nameTerm shouldBe name
    r.status.isAbstention shouldBe true
  }

  test("a whole question resolves names in order and reports every abstention") {
    val out = new ResearcherResolverAgent(new FakeDirectory(), config)
      .resolve(queryId(21), Vector("Ada Lovelace", "Alan Turing"))
      .fold(e => throw new AssertionError(e), identity)
    out.resolutions.map(_.ordinal) shouldBe Vector(0, 1)
    out.resolvedIds shouldBe Vector(Ada)
    out.abstained.map(_.nameTerm) shouldBe Vector("Alan Turing")
    out.allResolved shouldBe false
  }
}
