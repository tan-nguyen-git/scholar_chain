package scholarchain.entityresolution

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers

import scholarchain.core.ids.StableIds
import scholarchain.core.model.{
  GoldLabel,
  GoldVerdict,
  LabellerRole,
  LinkKind,
  MatchDecision,
  MatchMethod,
  MatchOutcome,
  MatchPath,
  Provenance,
  ReviewItem,
  SourceType,
  SplitTag
}
import scholarchain.core.validation.Validation
import scholarchain.entityresolution.TestSupport.*
import scholarchain.entityresolution.eval.{EvalMain, Evaluation, EvaluationRefused, Joined, Metrics}
import scholarchain.entityresolution.matching.{Decisions, PairEvaluation}

/**
 * Metric arithmetic and refusal rules, on SYNTHETIC test data. The GoldLabel records built here are
 * test fixtures (transformation id `human.test-fixture`) and are never used outside these tests.
 */
class EvaluationSpec extends AnyFunSuite with Matchers {

  private var counter = 0

  private def base(): PairEvaluation = {
    counter += 1
    val a = mention(
      s"W${counter}1",
      1,
      Vector("Wei Zhang", "Ann Lee"),
      source = SourceType.OpenAlex,
      dataset = "openalex"
    )
    val b = mention(
      s"W${counter}2",
      1,
      Vector("Wei Zhang", "Bob Roe"),
      source = SourceType.OpenAlex,
      dataset = "openalex"
    )
    eval(a, b)
  }

  private def item(
      e: PairEvaluation,
      split: SplitTag,
      path: MatchPath = MatchPath.Probabilistic
  ): ReviewItem = {
    val prov = Provenance
      .create(
        Vector(e.source.sourceRef, e.target.sourceRef).distinct.sortBy(_.recordId),
        RunId,
        "er.review-queue",
        "1",
        None
      )
      .toOption
      .get
    Validation
      .validate(
        ReviewItem(
          ReviewItem.family.current,
          StableIds.unsafe(StableIds.reviewItemId(e.candidateId)),
          e.candidateId,
          LinkKind.MentionToResearcher,
          e.source.mentionId,
          e.target.mentionId,
          e.source.sourceRef,
          e.target.sourceRef,
          path,
          split,
          policy.policyVersion,
          prov
        )
      )
      .toOption
      .get
  }

  private def label(i: ReviewItem, v: GoldVerdict): GoldLabel =
    GoldLabel(
      GoldLabel.family.current,
      i.itemId,
      v,
      LabellerRole.Annotator,
      "2026-11-05T00:00:00Z",
      "synthetic test fixture",
      Provenance.create(i.provenance.sources, RunId, "human.test-fixture", "1", None).toOption.get
    )

  private def decision(
      e: PairEvaluation,
      outcome: MatchOutcome,
      method: MatchMethod
  ): MatchDecision =
    Decisions.pair(
      e.copy(
        outcome = outcome,
        method = method,
        modelVersion = Option.when(method == MatchMethod.LlmAdjudication)("m1"),
        promptVersion = Option.when(method == MatchMethod.LlmAdjudication)("p1")
      ),
      policy,
      Ctx
    )

  private final case class Row(
      gold: GoldVerdict,
      out: MatchOutcome,
      method: MatchMethod,
      split: SplitTag
  )

  private def build(
      rows: Vector[Row]
  ): (Vector[ReviewItem], Vector[GoldLabel], Vector[MatchDecision]) = {
    val es = rows.map(_ => base())
    val items = es.zip(rows).map((e, r) => item(e, r.split))
    (
      items,
      items.zip(rows).map((i, r) => label(i, r.gold)),
      es.zip(rows).map((e, r) => decision(e, r.out, r.method))
    )
  }

  private def rows(spec: (GoldVerdict, MatchOutcome, Int)*): Vector[Row] =
    spec.toVector.flatMap((g, o, n) =>
      Vector.fill(n)(Row(g, o, MatchMethod.ExactIdentifier, SplitTag.Evaluation))
    )

  test("precision, recall, F1, coverage, rates and the confusion matrix match hand computation") {
    import GoldVerdict.*
    import MatchOutcome.*
    val m = Metrics.of(
      (Vector.fill(6)((Same, Accepted)) ++ Vector.fill(2)((Different, Accepted)) ++
        Vector((Same, Rejected), (Same, Unresolved), (Same, Conflict), (Different, Unresolved)) ++
        Vector.fill(5)((Different, Rejected)) ++ Vector.fill(2)((CannotDetermine, Accepted)))
    )
    (m.n, m.cannotDetermine, m.tp, m.fp, m.fn, m.fnRejected, m.tn) shouldBe (17, 2, 6, 2, 3, 1, 5)
    m.precision.get should be(0.75 +- 1e-12)
    m.recall.get should be(6.0 / 9 +- 1e-12)
    m.f1.get should be(2 * 0.75 * (6.0 / 9) / (0.75 + 6.0 / 9) +- 1e-12)
    m.recallDecided.get should be(6.0 / 7 +- 1e-12)
    m.coverage.get should be(14.0 / 17 +- 1e-12)
    m.unresolvedRate.get should be(2.0 / 17 +- 1e-12)
    m.conflictRate.get should be(1.0 / 17 +- 1e-12)
    m.matrix((Same, Accepted)) shouldBe 6
    m.matrix((Different, Unresolved)) shouldBe 1
    Metrics.of(Vector((Different, Rejected))).precision shouldBe None
    Metrics.of(Vector.empty).coverage shouldBe None
  }

  test("join reports per decision path and per sampling path, never one aggregate only") {
    val rs = Vector(
      Row(
        GoldVerdict.Same,
        MatchOutcome.Accepted,
        MatchMethod.ExactIdentifier,
        SplitTag.Evaluation
      ),
      Row(
        GoldVerdict.Different,
        MatchOutcome.Accepted,
        MatchMethod.Probabilistic,
        SplitTag.Evaluation
      ),
      Row(
        GoldVerdict.Same,
        MatchOutcome.Unresolved,
        MatchMethod.Probabilistic,
        SplitTag.Evaluation
      ),
      Row(
        GoldVerdict.Different,
        MatchOutcome.Rejected,
        MatchMethod.LlmAdjudication,
        SplitTag.Evaluation
      )
    )
    val (items, labels, decisions) = build(rs)
    val (joined, counters) = Evaluation.join(items, labels, decisions, Some(SplitTag.Evaluation))
    counters("labelled_joined") shouldBe 4
    val rep = Evaluation.report(joined)
    rep.byDecisionPath.keySet shouldBe Set(
      MatchPath.ExactId,
      MatchPath.Probabilistic,
      MatchPath.LlmAdjudicated
    )
    rep.byDecisionPath(MatchPath.Probabilistic).fp shouldBe 1
    rep.byDecisionPath(MatchPath.Probabilistic).fn shouldBe 1
    rep.byDecisionPath(MatchPath.ExactId).precision shouldBe Some(1.0)
    rep.overall.n shouldBe 4
    rep.falsePositives should have size 1
    rep.falseNegatives should have size 1
  }

  test("only the requested split is evaluated; unlabelled items are counted, not guessed") {
    val rs = Vector(
      Row(
        GoldVerdict.Same,
        MatchOutcome.Accepted,
        MatchMethod.ExactIdentifier,
        SplitTag.Evaluation
      ),
      Row(GoldVerdict.Same, MatchOutcome.Accepted, MatchMethod.ExactIdentifier, SplitTag.Tuning),
      Row(GoldVerdict.Same, MatchOutcome.Accepted, MatchMethod.ExactIdentifier, SplitTag.Evaluation)
    )
    val (items, labels, decisions) = build(rs)
    val (joined, c) = Evaluation.join(items, labels.take(2), decisions, Some(SplitTag.Evaluation))
    joined should have size 1
    c("other_split_items") shouldBe 1
    c("unlabelled_items") shouldBe 1
  }

  test("refuses to run when tuning and evaluation sets overlap") {
    val (items, labels, decisions) = build(rows((GoldVerdict.Same, MatchOutcome.Accepted, 2)))
    val clash = items.head.copy(split = SplitTag.Tuning)
    val err = intercept[EvaluationRefused](Evaluation.join(items :+ clash, labels, decisions, None))
    err.reasons.mkString should include("overlap")
    Evaluation.checkSplits(items) shouldBe empty
    // Same pair under two item IDs of different splits is also an overlap.
    val sameCandidate = clash.copy(itemId = "ri:" + "0" * 64)
    Evaluation.checkSplits(Vector(items.head, sameCandidate)).mkString should include(
      "candidate pair"
    )
  }

  test("refuses an item whose split differs from the deterministic assignment") {
    val (items, _, _) = build(rows((GoldVerdict.Same, MatchOutcome.Accepted, 1)))
    Evaluation.checkSplits(items, Some(_ => SplitTag.Tuning)).mkString should include(
      "deterministic assignment"
    )
    Evaluation.checkSplits(items, Some(i => i.split)) shouldBe empty
  }

  test("refuses labels for unknown items, contradictory labels, and pairs without a decision") {
    val (items, labels, decisions) = build(rows((GoldVerdict.Same, MatchOutcome.Accepted, 2)))
    val stray = labels.head.copy(itemId = "ri:" + "f" * 64)
    intercept[EvaluationRefused](
      Evaluation.join(items, labels :+ stray, decisions, None)
    ).reasons.mkString should include("unknown item")
    val contradiction = labels.head.copy(label = GoldVerdict.Different)
    intercept[EvaluationRefused](
      Evaluation.join(items, labels :+ contradiction, decisions, None)
    ).reasons.mkString should include("contradictory")
    intercept[EvaluationRefused](
      Evaluation.join(items, labels, decisions.drop(1), None)
    ).reasons.mkString should include("no decision")
    // Identical duplicate labels are tolerated.
    Evaluation.join(items, labels :+ labels.head, decisions, None)._1 should have size 2
  }

  test(
    "threshold sensitivity and threshold-change reports recompute probabilistic decisions only"
  ) {
    val e = base() // Unresolved at the shipped thresholds
    val i = item(e, SplitTag.Evaluation)
    val probabilistic = Decisions.pair(e, policy, Ctx)
    val e2 = base()
    val i3 = item(e2, SplitTag.Evaluation)
    val d3 = Decisions.pair(
      e2.copy(outcome = MatchOutcome.Rejected, method = MatchMethod.ExactIdentifier),
      policy,
      Ctx
    )
    val joined = Vector(
      Joined(i, label(i, GoldVerdict.Same), probabilistic),
      Joined(i3, label(i3, GoldVerdict.Different), d3)
    )
    val looser = policy.copy(
      policyVersion = "er-researcher-v2",
      acceptThreshold = 0.55,
      adjudication = policy.adjudication.copy(upperBound = 0.55)
    )
    Evaluation.outcomeUnder(probabilistic, policy) shouldBe MatchOutcome.Unresolved
    Evaluation.outcomeUnder(probabilistic, looser) shouldBe MatchOutcome.Accepted
    Evaluation.outcomeUnder(
      d3,
      looser
    ) shouldBe MatchOutcome.Rejected // exact-rule decisions are fixed
    val flips = Evaluation.flips(joined, policy, looser)
    flips.map(_._1.item.itemId) shouldBe Vector(i.itemId)
    Evaluation.under(joined, looser).tp shouldBe 1
    Evaluation.under(joined, policy).tp shouldBe 0
    val grid = Evaluation.sensitivity(joined, policy)
    grid.size should be > 20
    grid.exists(r => r.accept == 0.55 && r.metrics.tp == 1) shouldBe true
    grid.exists(r => r.accept == 0.7 && r.metrics.tp == 0) shouldBe true
  }

  test(
    "EvalMain.build emits the required sections, discloses REPORT ONLY on the evaluation split"
  ) {
    val rs = Vector.fill(12)(
      Row(GoldVerdict.Same, MatchOutcome.Accepted, MatchMethod.Probabilistic, SplitTag.Evaluation)
    ) ++
      Vector.fill(11)(
        Row(
          GoldVerdict.Different,
          MatchOutcome.Accepted,
          MatchMethod.Probabilistic,
          SplitTag.Evaluation
        )
      )
    val (items, labels, decisions) = build(rs)
    val looser = policy.copy(
      policyVersion = "er-researcher-v2",
      acceptThreshold = 0.55,
      adjudication = policy.adjudication.copy(upperBound = 0.55)
    )
    val rep = EvalMain.build(
      items,
      labels,
      decisions,
      SplitTag.Evaluation,
      policy,
      Some(looser),
      None,
      5,
      "test"
    )
    rep("researcherIdentity")("overall")("n").num shouldBe 23
    rep("researcherIdentity")("byDecisionPath").obj.keySet should contain("PROBABILISTIC")
    rep("researcherIdentity")("bySamplingPath").obj.keySet should contain("PROBABILISTIC")
    rep("workResolution").str should startWith("NOT IMPLEMENTED")
    rep("errorAnalysis")("falsePositives").arr should have size 5
    rep("errorAnalysis")("falsePositivesTotal").num shouldBe 11
    rep("errorAnalysis")("falseNegativesTotal").num shouldBe 0
    rep("errorAnalysis")("note").str should include("fewer than ten")
    rep("thresholdSensitivity").arr should not be empty
    rep("thresholdChange")("warning").str should startWith("REPORT ONLY")
    rep("thresholdChange")("differences").arr.map(_.str) should contain(
      "acceptThreshold: 0.7 -> 0.55"
    )
    rep("meetsSpecMinimumOf200Labelled").bool shouldBe false
    rep("policyVersion").str shouldBe "er-researcher-v1"
    rep("policyDigest").str should startWith("sha256:")
  }

  test("EvalMain.build marks the sensitivity grid REPORT ONLY on EVALUATION, not on TUNING") {
    val rs = Vector(
      Row(GoldVerdict.Same, MatchOutcome.Accepted, MatchMethod.Probabilistic, SplitTag.Evaluation),
      Row(GoldVerdict.Same, MatchOutcome.Accepted, MatchMethod.Probabilistic, SplitTag.Tuning)
    )
    val (items, labels, decisions) = build(rs)
    def rep(split: SplitTag) =
      EvalMain.build(items, labels, decisions, split, policy, None, None, 5, "test")
    rep(SplitTag.Evaluation)("thresholdSensitivity").arr should not be empty
    rep(SplitTag.Evaluation)("thresholdSensitivityWarning").str should startWith("REPORT ONLY")
    rep(SplitTag.Tuning)("thresholdSensitivityWarning").str should startWith(
      "computed on the TUNING"
    )
  }

  test("human-review decisions get their own bucket and never count in the exact-ID row") {
    val rs = Vector(
      Row(
        GoldVerdict.Same,
        MatchOutcome.Accepted,
        MatchMethod.ExactIdentifier,
        SplitTag.Evaluation
      ),
      Row(
        GoldVerdict.Different,
        MatchOutcome.Accepted,
        MatchMethod.HumanReview,
        SplitTag.Evaluation
      ),
      Row(GoldVerdict.Same, MatchOutcome.Accepted, MatchMethod.HumanReview, SplitTag.Evaluation)
    )
    val (items, labels, decisions) = build(rs)
    val (joined, _) = Evaluation.join(items, labels, decisions, Some(SplitTag.Evaluation))
    decisions.map(Evaluation.decisionPath).count(_.isEmpty) shouldBe 2
    val r = Evaluation.report(joined)
    r.byDecisionPath.keySet shouldBe Set(MatchPath.ExactId)
    r.byDecisionPath(MatchPath.ExactId).n shouldBe 1
    r.humanReview.map(_.n) shouldBe Some(2)
    r.overall.n shouldBe 3
    val j =
      EvalMain.build(items, labels, decisions, SplitTag.Evaluation, policy, None, None, 5, "t")
    j("researcherIdentity")("humanReviewDecisions")("n").num shouldBe 2
    j("researcherIdentity")("byDecisionPath")("EXACT_ID")("n").num shouldBe 1
  }
}
