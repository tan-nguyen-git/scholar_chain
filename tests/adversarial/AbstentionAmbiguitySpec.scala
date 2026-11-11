package scholarchain.adversarial

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.core.model.*
import scholarchain.core.ports.ResearcherNameQuery
import scholarchain.endtoend.RuntimeWorlds
import scholarchain.endtoend.RuntimeWorlds.{Dblp, Known, queryId}
import scholarchain.rag.runtime.*

/**
 * ABSTENTION AND AMBIGUITY (stage S12, spec gate "ambiguous researcher names do not silently
 * resolve to one identity"; Phase 9 human decision 6: no numeric threshold auto-selects, identity
 * confidence is shown as UNCALIBRATED).
 *
 * Over the production directory (`LocalResearcherDirectory`, name-token-dice-v1) on the known
 * graph's namesakes and, when present, on the DBLP 1k export's homonym-suffixed names.
 */
final class AbstentionAmbiguitySpec extends AnyFunSuite with Matchers {
  private def run(w: RuntimeWorlds.World, n: Int, q: String): WorkflowResult =
    w.workflow().run(queryId(n), q).fold(e => fail(e), identity)

  /**
   * `neptuneCallsBefore`: the DBLP world shares one loaded fake, whose call log already holds the
   * loader's statements, so only calls made after the query count.
   */
  private def abstainedCleanly(
      w: RuntimeWorlds.World,
      r: WorkflowResult,
      neptuneCallsBefore: Int = 0
  ): Unit = {
    r.outcome shouldBe QueryOutcome.AbstainedIdentity
    r.answer shouldBe None
    r.evidence shouldBe None
    w.graph.reads shouldBe empty
    w.neptune.calls.drop(neptuneCallsBefore) shouldBe empty
    r.audit.llmCalls.map(_.promptName).toSet shouldBe Set(PromptRegistry.PlannerName)
    r.audit.unresolvedNameCount should be >= 1
    r.abstentions.foreach { a =>
      a.resolvedResearcherId shouldBe None
      a.candidates.foreach(
        _.identityConfidenceCalibration shouldBe ConfidenceCalibration.Uncalibrated
      )
    }
    r.auditWrite.complete shouldBe true
  }

  test("two namesakes abstain even when one identity confidence is 0.99 and the other 0.30") {
    val w = Known.world(withSemantic = false)
    val r = run(w, 70_001, "How many distinct coauthors does Wei Zhang have?")
    abstainedCleanly(w, r)
    val a = r.abstentions.head
    a.status shouldBe ResolutionStatus.Ambiguous
    a.abstainReason shouldBe Some(AbstainReason.AmbiguousName)
    a.candidates.map(_.researcherId).toSet shouldBe Set(Known.WeiZhang1, Known.WeiZhang2)
    a.candidates.map(_.identityConfidence).toSet shouldBe Set(0.99, 0.30)
    a.candidates.map(_.nameSimilarity).toSet shouldBe Set(1.0)
    // What a human needs to tell them apart travels with the candidates.
    a.candidates.map(_.sourceIdentifiers("dblp")).distinct.size shouldBe 2
    a.candidates.foreach(_.identityPolicyVersion shouldBe Known.K.IdentityPolicy)
    r.failure.get should include("AMBIGUOUS")
    r.audit.resolvedResearcherIds shouldBe empty
  }

  test("a pair with one ambiguous name reads no path, though the other name is unique") {
    val w = Known.world(withSemantic = false)
    val r = run(w, 70_002, "What is the shortest path between Wei Zhang and Mira Okafor?")
    abstainedCleanly(w, r)
    r.resolutions.map(_.status) shouldBe Vector(
      ResolutionStatus.Ambiguous,
      ResolutionStatus.Resolved
    )
    r.audit.unresolvedNameCount shouldBe 1
  }

  test("a truncated lookup (12 namesakes, limit 10) abstains and says the list is incomplete") {
    val w = Known.world(withSemantic = false)
    val r = run(w, 70_003, "How many distinct coauthors does Chen Li have?")
    abstainedCleanly(w, r)
    val a = r.abstentions.head
    a.candidatesTruncated shouldBe true
    a.candidates.size shouldBe w.config.limits.lookupLimit
    a.status shouldBe ResolutionStatus.Ambiguous
  }

  test("a single candidate truncated by a limit of 1 still abstains, never resolves") {
    val w = Known.world(withSemantic = false)
    val q = ResearcherNameQuery.of("Wei Zhang", 0.75, 1, Known.K.IdentityPolicy).toOption.get
    val found = w.directory.lookup(q).fold(e => fail(e.render), identity)
    found.candidates.size shouldBe 1
    found.truncated shouldBe true
    val decided = ResearcherResolution
      .decide(
        queryId(70_004),
        0,
        "Wei Zhang",
        0.75,
        found.candidates,
        found.truncated,
        RuntimeVersions.Resolver,
        found.directoryVersion,
        scholarchain.core.Fixtures.erProv
      )
      .fold(e => fail(e.message), identity)
    decided.status shouldBe ResolutionStatus.Ambiguous
    decided.abstainReason shouldBe Some(AbstainReason.CandidatesTruncated)
  }

  test("a name below the floor is NOT_FOUND, never the closest guess") {
    val w = Known.world(withSemantic = false)
    val r = run(w, 70_005, "How many distinct coauthors does \"Priya\" have?")
    abstainedCleanly(w, r)
    r.abstentions.head.status shouldBe ResolutionStatus.NotFound
    r.abstentions.head.candidates shouldBe empty
  }

  test("a resolved identity is shown as UNCALIBRATED in the evidence, the claim and the answer") {
    val w = Known.world(withSemantic = false)
    val r = run(w, 70_006, "How many distinct coauthors does Priya Raman have?")
    r.outcome shouldBe QueryOutcome.Answered
    val identity = r.evidence.get.facts.values.find(_.fact == FactKind.ResearcherIdentity).get
    identity.text(FactKeys.Calibration) shouldBe Some(ConfidenceCalibration.Uncalibrated.wire)
    identity.number("candidateCount") shouldBe Some(1.0)
    r.answer.get.uncertainty.get should include("UNCALIBRATED")
    r.answer.get.claims
      .exists(_.text.contains("uncalibrated score, not a probability")) shouldBe true
    // The confidence is never asserted as a number of a verified claim.
    r.answer.get.claims.foreach(_.text should not include "probability of")
  }

  test("no evidence for the asked window abstains on evidence, before synthesis") {
    val w = Known.world(withSemantic = false)
    val r = run(w, 70_007, "How many distinct coauthors does Priya Raman have in 2019?")
    r.outcome shouldBe QueryOutcome.AbstainedEvidence
    r.answer shouldBe None
    r.audit.llmCalls.map(_.promptName).toSet shouldBe Set(PromptRegistry.PlannerName)
    r.failure.get should include("no deterministic graph evidence")
  }

  test("DBLP 1k: homonym-suffixed names abstain, and candidates carry context for a human") {
    assume(Dblp.present, "the git-ignored DBLP 1k export is absent: DBLP ambiguity NOT run")
    val l = Dblp.loaded.get
    Vector(
      ("Wei Wang", 70_101),
      ("Ning Chen", 70_102),
      ("Ming Li", 70_103)
    ).foreach { (name, n) =>
      val w = Dblp.world(l)
      val before = w.neptune.calls.size
      val r = run(w, n, s"How many distinct coauthors did \"$name\" have between 2015 and 2018?")
      withClue(name) {
        abstainedCleanly(w, r, before)
        val a = r.abstentions.head
        a.status shouldBe ResolutionStatus.Ambiguous
        a.candidates.size shouldBe 2
        a.candidates.foreach { c =>
          (c.sourceIdentifiers.nonEmpty || c.coauthorContext.nonEmpty) shouldBe true
        }
        info(
          s"$name: " + a.candidates
            .map(c =>
              s"${c.matchedVariant} sim=${c.nameSimilarity} conf=${c.identityConfidence} " +
                s"(${c.identityConfidenceCalibration.wire}) coauthors=${c.coauthorContext.size} " +
                s"sources=${c.sourceIdentifiers.keys.toVector.sorted.mkString(",")}"
            )
            .mkString(" | ")
        )
      }
    }
  }
}
