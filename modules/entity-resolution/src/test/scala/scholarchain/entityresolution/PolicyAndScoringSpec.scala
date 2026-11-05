package scholarchain.entityresolution

import java.nio.charset.StandardCharsets.UTF_8

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers

import scholarchain.core.json.Json
import scholarchain.core.model.{
  MatchMethod,
  MatchOutcome,
  MatchPath,
  MatchPolicy,
  SourceType,
  SplitTag
}
import scholarchain.entityresolution.TestSupport.*
import scholarchain.entityresolution.features.NameStats
import scholarchain.entityresolution.matching.{Decisions, PolicyStore}

class PolicyAndScoringSpec extends AnyFunSuite with Matchers {

  private def oa(
      key: String,
      pos: Int,
      names: Vector[String],
      year: Int = 2015,
      title: String = "A study of things"
  ) =
    mention(
      key,
      pos,
      names,
      source = SourceType.OpenAlex,
      dataset = "openalex",
      year = Some(year),
      title = title
    )

  test("the shipped policy is versioned data: loads, validates, is canonical JSON") {
    policy.policyVersion shouldBe "er-researcher-v1"
    policy.policyVersion should not be "exact-v1"
    policy.acceptThreshold shouldBe 0.7
    policy.rejectThreshold shouldBe 0.35
    policy.adjudication.lowerBound shouldBe 0.45
    policy.adjudication.upperBound shouldBe 0.7
    policy.tunedOnSplit shouldBe None
    policy.featureWeights.values.sum should be(1.0 +- 1e-9)
    val raw =
      new String(getClass.getResourceAsStream(PolicyStore.ResourcePath).readAllBytes(), UTF_8).trim
    raw shouldBe PolicyStore.canonical(policy)
  }

  test("a threshold change without a new policy version is detected by the digest") {
    // Golden digest of er-researcher-v1. If you change any threshold, weight or band, create a new
    // policyVersion, report the gold-set effect, and update this value with the new version.
    PolicyStore.digest(policy) shouldBe GoldenDigest
    val changed = policy.copy(acceptThreshold = 0.75)
    PolicyStore.digest(changed) should not be GoldenDigest
    PolicyStore.diff(policy, changed) shouldBe Vector("acceptThreshold: 0.7 -> 0.75")
  }

  test("policy loading rejects an unknown weight, bad sum, evaluation-tuned and wrong link kind") {
    val base = PolicyStore.canonical(policy)
    PolicyStore
      .decode(base.replace("\"name_rarity\":0.08", "\"magic_feature\":0.08")) shouldBe a[Left[?, ?]]
    PolicyStore
      .decode(base.replace("\"name_rarity\":0.08", "\"name_rarity\":0.5")) shouldBe a[Left[?, ?]]
    PolicyStore.decode(
      base.replace("\"tunedOnSplit\":null", "\"tunedOnSplit\":\"EVALUATION\"")
    ) shouldBe a[Left[?, ?]]
    PolicyStore.decode(base.replace("MENTION_TO_RESEARCHER", "WORK_TO_WORK")) shouldBe a[Left[?, ?]]
    PolicyStore.decode("{}") shouldBe a[Left[?, ?]]
    Json.decode[MatchPolicy](base) shouldBe a[Right[?, ?]]
  }

  test("score boundaries follow core: accept at the threshold, reject at the threshold") {
    PolicyStore.classify(policy, 0.7) shouldBe MatchOutcome.Accepted
    PolicyStore.classify(policy, 0.6999) shouldBe MatchOutcome.Unresolved
    PolicyStore.classify(policy, 0.35) shouldBe MatchOutcome.Rejected
    PolicyStore.classify(policy, 0.3501) shouldBe MatchOutcome.Unresolved
  }

  test("a changed threshold changes the outcome of the same features, reproducibly") {
    val a = oa("W1", 1, Vector("Wei Zhang", "Ann Lee"))
    val b = oa("W2", 1, Vector("Wei Zhang", "Bob Roe"))
    val e = eval(a, b)
    e.outcome shouldBe MatchOutcome.Unresolved
    e.score should (be > 0.45 and be < 0.7)
    PolicyStore.score(policy, e.features) shouldBe e.score
    val looser =
      policy.copy(acceptThreshold = 0.6, adjudication = policy.adjudication.copy(upperBound = 0.6))
    PolicyStore.classify(
      looser,
      PolicyStore.score(looser, e.features)
    ) shouldBe MatchOutcome.Accepted
  }

  test("common name, no corroboration: never accepted; strong corroboration: accepted") {
    val stats = NameStats(Map("wei zhang" -> 500))
    val a = oa("W1", 1, Vector("Wei Zhang", "Ann Lee"), year = 2005)
    val b =
      oa("W2", 1, Vector("Wei Zhang", "Bob Roe"), year = 2019, title = "Different topic entirely")
    eval(a, b, stats).outcome should not be MatchOutcome.Accepted
    val c = mention(
      "W11",
      1,
      Vector("Wei Zhang", "Ann Lee", "Bo Chen"),
      source = SourceType.OpenAlex,
      dataset = "openalex",
      venue = Some("conf/cvpr")
    )
    val d = mention(
      "W12",
      2,
      Vector("Ann Lee", "Wei Zhang", "Bo Chen"),
      source = SourceType.OpenAlex,
      dataset = "openalex",
      venue = Some("conf/cvpr")
    )
    val strong = eval(c, d, stats)
    strong.features("coauthor_overlap") shouldBe 1.0
    strong.outcome shouldBe MatchOutcome.Accepted
    strong.method shouldBe MatchMethod.Probabilistic
    strong.path shouldBe MatchPath.Probabilistic
  }

  test("initials only is never accepted; different given names with one surname are not accepted") {
    val a = oa("W1", 1, Vector("J. Smith", "Ann Lee"))
    val b = oa("W2", 1, Vector("John Smith", "Bob Roe"))
    eval(a, b).outcome should not be MatchOutcome.Accepted
    val c = oa("W3", 1, Vector("Wei Zhang", "Ann Lee"))
    val d = oa("W4", 1, Vector("Wen Zhang", "Bob Roe"))
    eval(c, d).outcome should not be MatchOutcome.Accepted
    eval(c, d).features("given_name_compat") shouldBe 0.0
  }

  test("different surnames are rejected") {
    val e = eval(
      oa("W1", 1, Vector("Alice Brown", "Ann Lee")),
      oa("W2", 1, Vector("Carol White", "Bob Roe"))
    )
    e.outcome shouldBe MatchOutcome.Rejected
    e.reasonCodes should contain("SCORE_REJECTED")
  }

  test("transliteration and name-order variants keep strong name evidence") {
    val a = oa("W1", 1, Vector("Hans Müller", "Ann Lee"))
    val b = oa("W2", 1, Vector("Hans Mueller", "Bob Roe"))
    eval(a, b).features("surname_match") shouldBe 1.0
    eval(a, b).outcome should not be MatchOutcome.Rejected
    val c = oa("W3", 1, Vector("Zhang Wei", "Ann Lee"))
    val d = oa("W4", 1, Vector("Wei Zhang", "Bob Roe"))
    eval(c, d).features("name_similarity") shouldBe 1.0
  }

  test("pair evaluation is canonical in order and symmetric in outcome and features") {
    val a = oa("W1", 1, Vector("Wei Zhang", "Ann Lee"))
    val b = oa("W2", 1, Vector("Wei Zhang", "Bob Roe"))
    val (x, y) = (eval(a, b), eval(b, a))
    x.source.mentionId should be < x.target.mentionId
    x.candidateId shouldBe y.candidateId
    x.features shouldBe y.features
    x.outcome shouldBe y.outcome
  }

  test("every pair decision records outcome, features, rules, policy version and provenance") {
    val a = oa("W1", 1, Vector("Wei Zhang", "Ann Lee"))
    val b = oa("W2", 1, Vector("Wei Zhang", "Bob Roe"))
    val ev = eval(a, b)
    val d = Decisions.pair(ev, policy, Ctx)
    d.decision shouldBe MatchOutcome.Unresolved
    d.policyVersion shouldBe "er-researcher-v1"
    d.features should not be empty
    d.rulesFired should not be empty
    d.reasonCodes should contain("PAIR_EVIDENCE")
    d.provenance.sources.map(_.recordId) should contain allOf ("W1", "W2")
    d.provenance.pipelineRunId shouldBe d.runId
    d.targetId shouldBe Some(Decisions.hypothesisId("er-researcher-v1", ev.target.mentionId))
    Json.decode[scholarchain.core.model.MatchDecision](Json.encode(d).toOption.get) shouldBe Right(
      d
    )
  }

  test("split enum is available for the leakage guard on policies") {
    SplitTag.values.map(_.wire).toSet shouldBe Set("TUNING", "EVALUATION")
  }

  test("score ignores non-finite features and weights: never NaN, never raised, never ACCEPT") {
    val finite = policy.featureWeights.keys.map(_ -> 0.0).toMap
    policy.featureWeights.keys.foreach { k =>
      val nan = PolicyStore.score(policy, finite.updated(k, Double.NaN))
      val inf = PolicyStore.score(policy, finite.updated(k, Double.PositiveInfinity))
      val neg = PolicyStore.score(policy, finite.updated(k, Double.NegativeInfinity))
      Seq(nan, inf, neg).foreach { s =>
        s.isNaN shouldBe false
        s shouldBe 0.0
        PolicyStore.classify(policy, s) should not be MatchOutcome.Accepted
      }
    }
    val real = policy.featureWeights.keys.head
    PolicyStore.score(policy, Map(real -> 1.0)) shouldBe PolicyStore.score(
      policy,
      Map(real -> 1.0, "unknown" -> Double.NaN)
    )
    PolicyStore.score(policy, Map(real -> Double.NaN)) should be <= PolicyStore.score(
      policy,
      Map(real -> 1.0)
    )
    val badWeight = policy.copy(featureWeights = policy.featureWeights.updated(real, Double.NaN))
    PolicyStore.score(badWeight, Map(real -> 1.0)).isNaN shouldBe false
  }

  private val GoldenDigest =
    "sha256:f521e83fdfa5aeaead327cd8cffcab50c87f7918c0c3362b31f236ff3287db25"
}
