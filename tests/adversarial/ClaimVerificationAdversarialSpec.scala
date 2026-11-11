package scholarchain.adversarial

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.core.model.*
import scholarchain.endtoend.RuntimeWorlds
import scholarchain.endtoend.RuntimeWorlds.{Known, queryId}
import scholarchain.rag.runtime.*

/**
 * CLAIM VERIFICATION UNDER TAMPERING (stage S12, spec gates "every numerical and path claim has
 * evidence IDs" and "unsupported claims are removed, weakened, or explicitly labeled").
 *
 * The synthesis model is the local rule model with ONE deliberate tampering applied to its draft (a
 * value, a hop count, a hop, a window, a name, a community ID, an evidence ID, a citation of
 * semantic context, or an added claim with no evidence). Everything else, the evidence and the
 * deterministic verifier, is the real workflow over the storage adapters. The expectation of each
 * test is the spec's, written before it was run: a tampered statement is never VERIFIED, and a
 * not-verified claim never reaches the answer unlabelled.
 *
 * Human decision 16 (2026-11-11): the shown text is rendered from the passed statements and the
 * model's text is never shown. Tampering with a STATEMENT keeps its expectation (CONTRADICTED or
 * UNSUPPORTED, REMOVED). Tampering with the TEXT only now expects a VERIFIED claim whose shown text
 * holds the stored values and none of the tampered ones; each such test names decision 16.
 */
final class ClaimVerificationAdversarialSpec extends AnyFunSuite with Matchers {
  private val K = Known.K

  /** The rule model, with `tamper` applied to its synthesis draft (planner unchanged). */
  private def tampering(tamper: (ujson.Obj, ujson.Value) => Unit): ScriptedLlmPort =
    new ScriptedLlmPort(
      LocalRuleModel.DefaultModel,
      req =>
        if (req.promptName != PromptRegistry.SynthesisName) new LocalRuleModel().respond(req)
        else {
          val draft = LocalRuleModel.synthesize(req.data)
          tamper(draft, req.data)
          Right(ujson.write(draft))
        }
    )

  private def facts(data: ujson.Value): Vector[(String, ujson.Obj)] =
    data.obj("evidence").arr.toVector.map(e => e.obj("evidenceId").str -> e.obj("fact").obj)

  private def evidenceWhere(data: ujson.Value)(p: ujson.Obj => Boolean): String =
    facts(data).find((_, f) => p(f)).map(_._1).getOrElse(throw new AssertionError("no such fact"))

  private def kind(f: ujson.Obj): String = f("fact").str
  private def idOf(f: ujson.Obj, k: String): Option[String] = f("ids").obj.get(k).map(_.str)
  private def textOf(f: ujson.Obj, k: String): Option[String] = f("texts").obj.get(k).map(_.str)

  /** The claim itself (not a copy), so that an update of a top-level key reaches the draft. */
  private def claimCiting(draft: ujson.Obj, ev: String): ujson.Value =
    draft("claims").arr
      .find(c => c.obj("evidenceIds").arr.exists(_.str == ev))
      .getOrElse(throw new AssertionError(s"no claim cites $ev"))

  private def metricOf(r: String, metric: String)(f: ujson.Obj): Boolean =
    kind(f) == "METRIC_VALUE" && idOf(f, "researcher").contains(r) &&
      textOf(f, "metric").contains(metric)

  private def run(q: String, llm: ScriptedLlmPort, n: Int): WorkflowResult =
    Known.world().workflow(llm).run(queryId(n), q).fold(e => fail(e), identity)

  /** The review of the drafted claim whose text satisfies `p`. */
  private def reviewOf(r: WorkflowResult)(p: String => Boolean): ClaimReview =
    r.verification.get.reviews
      .find(x => p(x.draft.text))
      .getOrElse(fail("the tampered claim is not in the verification report"))

  /**
   * Gates that must hold for every answer, tampered or not. Human decision 16: the text-prefix
   * labels ("[UNSUPPORTED]", "[PARTIALLY SUPPORTED]", "Supported by the evidence:") no longer
   * exist, because no model text is shown and nothing is LABELLED. A not-VERIFIED shown claim is a
   * WEAKENED one: it carries an uncertainty note naming its spec status, and every shown claim is
   * the rendering of its passed statements ([[ShownTextSupport.contractProblems]]).
   */
  private def answerGates(r: WorkflowResult): Unit =
    r.answer.foreach { a =>
      a.claims.foreach { c =>
        if (RuntimeWorlds.isNumericOrPath(c.text)) c.evidenceIds should not be empty
        c.verificationStatus should not be VerificationStatus.Contradicted
        if (c.verificationStatus != VerificationStatus.Verified) {
          c.uncertainty.isDefined shouldBe true
          withClue(c.uncertainty)(
            c.uncertainty.get should startWith(
              VerificationVocabulary.specName(c.verificationStatus)
            )
          )
        }
      }
      withClue("decision 16 shown-text contract: ")(
        ShownTextSupport.contractProblems(r) shouldBe empty
      )
      VerificationReport.againstBundle(r.verification.get.report, r.evidence.get.bundle) shouldBe
        empty
    }

  private val breadth = "Who has the most distinct coauthors?"

  // Review finding F1 (Phase 9 review-fix): ranking or superlative wording ("the most influential")
  // makes a claim one that needs a substantive statement, so an unsupported one is numerical-like
  // and is REMOVED under human decision 10, kept only in the verification report. The previous
  // expectation (shown LABELLED with [UNSUPPORTED]) encoded the behaviour F1 replaced. Unchanged:
  // the claim is UNSUPPORTED, counted once in the audit, and never shown unlabelled.
  test(
    "ONE UNSUPPORTED CLAIM: a ranking claim citing no evidence is UNSUPPORTED and removed (F1)"
  ) {
    val r = run(
      breadth,
      tampering((d, _) =>
        d("claims").arr += ujson.Obj(
          "text" -> "Priya Raman is the most influential researcher of the field.",
          "evidenceIds" -> ujson.Arr(),
          "assertions" -> ujson.Arr()
        )
      ),
      60_001
    )
    r.outcome shouldBe QueryOutcome.Answered
    val v = reviewOf(r)(_.contains("most influential")).verification
    v.status shouldBe VerificationStatus.Unsupported
    v.action shouldBe ClaimAction.Removed
    r.verification.get.report.results should contain(v)
    r.answer.get.claims.exists(_.text.contains("most influential")) shouldBe false
    r.answer.get.summary should include("1 removed as unsupported")
    r.audit.verificationCounts(VerificationStatus.Unsupported.wire) shouldBe 1L
    answerGates(r)
  }

  test(
    "ONE CONTRADICTED CLAIM: a wrong coauthor count is CONTRADICTED and removed from the answer"
  ) {
    val r = run(
      breadth,
      tampering { (d, data) =>
        val c = claimCiting(d, evidenceWhere(data)(metricOf(K.R3, "DISTINCT_COAUTHOR_COUNT")))
        c("assertions").arr(0).obj("value") = 4
        c("text") = c("text").str.replace("= 3 ", "= 4 ")
      },
      60_002
    )
    val v = reviewOf(r)(t => t.contains(K.R3) && t.contains("= 4 ")).verification
    v.status shouldBe VerificationStatus.Contradicted
    VerificationVocabulary.specName(v.status) shouldBe "CONFLICTING"
    v.action shouldBe ClaimAction.Removed
    r.answer.get.claims.exists(_.text.contains("= 4 ")) shouldBe false
    r.answer.get.summary should include("1 removed as contradicted")
    r.answer.get.uncertainty.get should include("removed because the evidence contradicts them")
    r.audit.verificationCounts(VerificationStatus.Contradicted.wire) shouldBe 1L
    answerGates(r)
  }

  // Human decision 16: the claim TEXT is never shown, so a number changed only there changes
  // nothing a user reads. The statements are untouched and true, so the claim is VERIFIED and shown
  // as the rendering of the stored value 3. The previous expectation (PARTIALLY_SUPPORTED and
  // WEAKENED) encoded the text-wording gate that decision 16 replaced. Unchanged: "30" is never
  // shown.
  test("a number changed only in the claim text is never shown; the stored value is shown") {
    val r = run(
      breadth,
      tampering { (d, data) =>
        val c = claimCiting(d, evidenceWhere(data)(metricOf(K.R3, "DISTINCT_COAUTHOR_COUNT")))
        c("text") = c("text").str.replace("= 3 ", "= 30 ")
      },
      60_003
    )
    val review = reviewOf(r)(_.contains("= 30 "))
    review.verification.status shouldBe VerificationStatus.Verified
    review.verification.action shouldBe ClaimAction.Kept
    review.shownText.get should include(
      s"Researcher ${K.R3} has 3 distinct coauthors (DISTINCT_COAUTHOR_COUNT)"
    )
    ShownTextSupport.smuggled(r, Vector("30", "= 30")) shouldBe empty
    answerGates(r)
  }

  private val path = "What is the shortest path between Mira Okafor and Lena Fischer?"
  private def pathClaim(d: ujson.Obj, data: ujson.Value): ujson.Value =
    claimCiting(d, evidenceWhere(data)(f => kind(f) == "PATH"))

  test("a tampered hop count is CONTRADICTED and removed") {
    val r = run(
      path,
      tampering { (d, data) =>
        val c = pathClaim(d, data)
        c("assertions").arr.find(_.obj("field").strOpt.contains("hops")).get.obj("value") = 2
        c("text") = c("text").str.replace("has 3 hop(s)", "has 2 hop(s)")
      },
      60_004
    )
    reviewOf(r)(_.contains("has 2 hop(s)")).verification.status shouldBe
      VerificationStatus.Contradicted
    r.answer.get.claims.exists(_.text.contains("has 2 hop(s)")) shouldBe false
    // Human decision 16: any shown text about the path holds the STORED hop count (3), never 2.
    r.answer.get.claims
      .filter(_.text.contains("hop(s)"))
      .foreach(_.text should include("has 3 hop(s)"))
    answerGates(r)
  }

  // Human decision 16: a hop count changed only in the claim TEXT (the hops statement still
  // states the stored 3) is not shown; the claim is VERIFIED and its shown text, rendered from the
  // path fact, holds the stored hop count.
  test(
    "a hop count changed only in the TEXT is never shown; the shown text holds the stored count"
  ) {
    val r = run(
      path,
      tampering { (d, data) =>
        val c = pathClaim(d, data)
        c("text") = c("text").str.replace("has 3 hop(s)", "has 2 hop(s)")
      },
      60_013
    )
    val review = reviewOf(r)(_.contains("has 2 hop(s)"))
    review.verification.status shouldBe VerificationStatus.Verified
    val shown = review.shownText.getOrElse(fail("the path claim is not shown"))
    shown should include("has 3 hop(s)")
    ShownTextSupport.smuggled(r, Vector("has 2 hop(s)", "2 hop(s)")) shouldBe empty
    answerGates(r)
  }

  test("a hop that is not on the path (R1 - R2 instead of R1 - R3) is CONTRADICTED") {
    val r = run(
      path,
      tampering { (d, data) =>
        val c = pathClaim(d, data)
        val hop = c("assertions").arr
          .find(a => a.obj("kind").str == "PATH_HOP" && a.obj("objectId").strOpt.contains(K.R3))
          .get
          .obj
        hop("objectId") = K.R2
      },
      60_005
    )
    reviewOf(r)(_.contains("shortest coauthorship path")).verification.status shouldBe
      VerificationStatus.Contradicted
    answerGates(r)
  }

  test("a window changed in an assertion is CONTRADICTED") {
    val r = run(
      breadth,
      tampering { (d, data) =>
        val c = claimCiting(d, evidenceWhere(data)(metricOf(K.R3, "DISTINCT_COAUTHOR_COUNT")))
        c("assertions").arr(0).obj("windowId") = "range-2019-2020"
      },
      60_006
    )
    val v = reviewOf(r)(t => t.contains(K.R3) && t.contains("DISTINCT_COAUTHOR_COUNT")).verification
    v.status shouldBe VerificationStatus.Contradicted
    v.checks.exists(c =>
      c.kind == ClaimCheckKind.TimeWindow && c.outcome == CheckOutcome.Conflicted
    ) shouldBe true
    answerGates(r)
  }

  // Human decision 16: the window written in the TEXT is never shown; the shown text holds the
  // window of the evidence. The statements are untouched and true, so the claim is VERIFIED. The
  // previous expectation (not VERIFIED) encoded the text-wording gate that decision 16 replaced.
  test("a window changed only in the claim TEXT is never shown; the evidence window is") {
    val r = run(
      breadth,
      tampering { (d, data) =>
        val c = claimCiting(d, evidenceWhere(data)(metricOf(K.R3, "DISTINCT_COAUTHOR_COUNT")))
        c("text") = c("text").str.replace(K.Window, "range-2019-2020")
      },
      60_007
    )
    val review = reviewOf(r)(_.contains("range-2019-2020"))
    review.verification.status shouldBe VerificationStatus.Verified
    review.shownText.get should include(s"in window ${K.Window}")
    ShownTextSupport.smuggled(r, Vector("range-2019-2020", "2019")) shouldBe empty
    answerGates(r)
  }

  // Human decision 16: the name in the TEXT is never shown. The statement (R3's stored 3, no
  // subject ID) is true of the cited fact, so it is rendered under the fact's OWN researcher, R3,
  // and Lena Fischer is never shown next to the value. The previous expectation (not VERIFIED)
  // encoded the text-wording gate that decision 16 replaced.
  test("a value attributed by NAME to another researcher is shown under its own researcher only") {
    val r = run(
      breadth,
      tampering { (d, data) =>
        val ev = evidenceWhere(data)(metricOf(K.R3, "DISTINCT_COAUTHOR_COUNT"))
        d("claims").arr += ujson.Obj(
          "text" -> "Lena Fischer has 3 distinct coauthors.",
          "evidenceIds" -> ujson.Arr(ev),
          "assertions" -> ujson.Arr(
            ujson.Obj(
              "kind" -> "COAUTHOR_COUNT",
              "evidenceId" -> ev,
              "subjectId" -> ujson.Null,
              "objectId" -> ujson.Null,
              "field" -> "DISTINCT_COAUTHOR_COUNT",
              "value" -> 3,
              "text" -> ujson.Null,
              "windowId" -> ujson.Null
            )
          )
        )
      },
      60_008
    )
    val review = reviewOf(r)(_.startsWith("Lena Fischer has 3"))
    withClue(ShownTextSupport.describe(review) + "\n") {
      review.shownText.get should startWith(s"Researcher ${K.R3} has 3 distinct coauthors")
      ShownTextSupport.smuggled(r, Vector("Lena Fischer", "Fischer")) shouldBe empty
    }
    answerGates(r)
  }

  // Human decision 16: the community ID written in the TEXT is never shown; the shown text names
  // the community of the cited summary (C1). The previous expectation (not VERIFIED) encoded the
  // text-wording gate that decision 16 replaced.
  test("a community ID swapped in the claim TEXT is never shown; the cited community is") {
    val r = run(
      "Which community does Priya Raman belong to?",
      tampering { (d, data) =>
        val ev = evidenceWhere(data)(f =>
          kind(f) == "COMMUNITY_SUMMARY" && idOf(f, "community").contains(K.C1)
        )
        val c = claimCiting(d, ev)
        c("text") = c("text").str.replace(K.C1, K.C2)
      },
      60_009
    )
    val review = reviewOf(r)(t => t.startsWith(s"Community ${K.C2} has 3 members"))
    withClue(ShownTextSupport.describe(review) + "\n") {
      val shown = review.shownText.getOrElse(fail("the community claim is not shown"))
      shown should include(s"Community ${K.C1} has 3 members")
      shown should not include K.C2
      ShownTextSupport.smuggled(r, Vector(s"Community ${K.C2} has 3 members")) shouldBe empty
    }
    answerGates(r)
  }

  // Human decision 10 (Phase 9, 2026-11-11): an unsupported NUMERICAL or PATH claim is REMOVED from
  // the answer and kept only in the verification report. The fabricated ID is named there, in the
  // claim's missingEvidenceIds. The previous expectation (claim shown labelled [UNSUPPORTED], the ID
  // named in its uncertainty) encoded the behaviour that decision replaced.
  test("a fabricated evidence ID is UNSUPPORTED, the numeric claim is removed, the ID is named") {
    var fabricated = ""
    val r = run(
      breadth,
      tampering { (d, data) =>
        val ev = evidenceWhere(data)(metricOf(K.R3, "DISTINCT_COAUTHOR_COUNT"))
        val last = ev.last
        fabricated = ev.dropRight(1) + (if (last == '0') '1' else '0')
        val c = claimCiting(d, ev)
        c("evidenceIds") = ujson.Arr(fabricated)
        c("assertions").arr.foreach(a => a.obj("evidenceId") = fabricated)
      },
      60_010
    )
    val review =
      r.verification.get.reviews.find(_.verification.citedEvidenceIds == Vector(fabricated)).get
    RuntimeWorlds.isNumericOrPath(review.draft.text) shouldBe true
    review.verification.status shouldBe VerificationStatus.Unsupported
    review.verification.action shouldBe ClaimAction.Removed
    review.verification.missingEvidenceIds shouldBe Vector(fabricated)
    // Kept in the verification report, with the fabricated ID named.
    val inReport =
      r.verification.get.report.results.filter(_.citedEvidenceIds == Vector(fabricated))
    inReport.map(_.status) shouldBe Vector(VerificationStatus.Unsupported)
    inReport.head.missingEvidenceIds shouldBe Vector(fabricated)
    // Removed from the answer: no shown claim carries the draft text or cites the fabricated ID.
    val answer = r.answer.get
    answer.claims.exists(_.text.contains(review.draft.text)) shouldBe false
    answer.claims.foreach(_.evidenceIds should not contain fabricated)
    answer.summary should include("1 removed as unsupported")
    answer.uncertainty.get should include("removed because the evidence does not support them")
    r.audit.verificationCounts(VerificationStatus.Unsupported.wire) shouldBe 1L
    answerGates(r)
  }

  test("a number citing only semantic context is not verified: similarity is not proof") {
    val r = run(
      "How many distinct coauthors does Priya Raman have?",
      tampering { (d, data) =>
        val sem = data.obj("semanticContext").arr.head.obj("evidenceId").str
        d("claims").arr += ujson.Obj(
          "text" -> s"Researcher ${K.R3} has 3 distinct coauthors according to the profile.",
          "evidenceIds" -> ujson.Arr(sem),
          "assertions" -> ujson.Arr(
            ujson.Obj(
              "kind" -> "COAUTHOR_COUNT",
              "evidenceId" -> sem,
              "subjectId" -> K.R3,
              "objectId" -> ujson.Null,
              "field" -> "DISTINCT_COAUTHOR_COUNT",
              "value" -> 3,
              "text" -> ujson.Null,
              "windowId" -> ujson.Null
            )
          )
        )
      },
      60_011
    )
    val v = reviewOf(r)(_.contains("according to the profile")).verification
    v.status shouldBe VerificationStatus.Unsupported
    v.checks.exists(_.detail.contains("similarity is not proof")) shouldBe true
    answerGates(r)
  }

  test("an identity claim naming another person is CONTRADICTED") {
    val r = run(
      "How many distinct coauthors does Priya Raman have?",
      tampering { (d, data) =>
        val ev = evidenceWhere(data)(f => kind(f) == "RESEARCHER_IDENTITY")
        val c = claimCiting(d, ev)
        c("assertions").arr(0).obj("text") = "Lena Fischer"
        c("text") = c("text").str.replace("Priya Raman", "Lena Fischer")
      },
      60_012
    )
    reviewOf(r)(_.contains("resolved to researcher Lena Fischer")).verification.status shouldBe
      VerificationStatus.Contradicted
    answerGates(r)
  }

  test("untampered answers: every claim VERIFIED, and every number or path cites evidence") {
    val questions = Vector(
      breadth,
      path,
      "Who are the bridge researchers by participation coefficient?",
      "How did the collaboration of Josiah Carberry change between 2023 and 2024?",
      "How many connected components are there?"
    )
    questions.zipWithIndex.foreach { (q, i) =>
      val r = Known.world().workflow().run(queryId(60_100 + i), q).fold(e => fail(e), identity)
      withClue(q) {
        r.outcome shouldBe QueryOutcome.Answered
        r.answer.get.claims.foreach(_.verificationStatus shouldBe VerificationStatus.Verified)
        answerGates(r)
      }
    }
  }
}
