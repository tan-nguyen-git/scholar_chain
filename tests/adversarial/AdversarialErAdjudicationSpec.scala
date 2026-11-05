package scholarchain.adversarial

import org.scalatest.funsuite.AnyFunSuite
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.entityresolution.TestSupport
import scholarchain.entityresolution.TestSupport.{Ctx, cfg, policy}
import scholarchain.entityresolution.features.NameStats
import scholarchain.entityresolution.matching.*

/**
 * Adversarial LLM adjudication: the model may abstain, may not invent identifiers or extra fields,
 * and a cache hit must depend on input, prompt, model and policy version. Models here are
 * deterministic scripted stubs (no network).
 */
final class AdversarialErAdjudicationSpec extends AnyFunSuite {

  private def mk(
      i: Int,
      name: String,
      co: String
  ): scholarchain.entityresolution.features.MentionView =
    TestSupport.mention(
      s"conf/adj/W$i",
      1,
      Vector(name, co),
      source = SourceType.Dblp,
      dataset = "dblp",
      year = Some(2015 + i)
    )

  private val a = mk(1, "Dan Roe", "Eve Ng")
  private val b = mk(2, "D. Roe", "Fay Ito")
  private val c = mk(3, "Dan Roe", "Gus Oh")

  /** A constructed evaluation inside the adjudication band (the score is set by the fixture). */
  private def inBand(
      x: scholarchain.entityresolution.features.MentionView,
      y: scholarchain.entityresolution.features.MentionView,
      score: Double = 0.55
  ): PairEvaluation = {
    val base = Resolver.evaluate(x, y, policy, NameStats.empty, cfg)
    base.copy(
      score = score,
      outcome = PolicyStore.classify(policy, score),
      method = MatchMethod.Probabilistic,
      path = MatchPath.Probabilistic,
      rulesFired = Vector("POLICY_SCORE_UNRESOLVED"),
      reasonCodes = Vector("SCORE_UNRESOLVED"),
      confidence = score
    )
  }

  private final class Spy extends AdjudicationCache {
    val store = scala.collection.mutable.LinkedHashMap.empty[String, AdjudicationResponse]
    def get(k: String): Option[AdjudicationResponse] = store.get(k)
    def put(r: AdjudicationResponse): Unit = store(r.cacheKey) = r
  }

  private def service(
      model: ModelPort,
      cache: AdjudicationCache = new InMemoryAdjudicationCache,
      p: MatchPolicy = policy
  ) =
    new AdjudicationService(p, model, cache, Ctx.runId, Ctx.transformationVersion, Ctx.codeVersion)

  private def raw(verdicts: String, extraTop: String = ""): String =
    s"""{"schemaVersion":1,$extraTop"verdicts":[$verdicts]}"""

  private def verdict(id: String, v: String = "ACCEPT", conf: String = "0.9", extra: String = "") =
    s"""{"candidateId":"$id","verdict":"$v","confidence":$conf,"reasonCodes":["SCRIPTED"]$extra}"""

  private val invented = "mc:" + "a" * 64

  private def replyModel(text: String) =
    new ScriptedStubModel(Map.empty, "adv-model-v1", "adv-prompt-v1", Some(text))

  // ---- malformed or hostile model output --------------------------------------------------------

  private def hostile(e: PairEvaluation): Vector[(String, String)] = Vector(
    "an invented candidate id instead of the supplied one" -> raw(verdict(invented)),
    "the supplied id plus an invented one" -> raw(verdict(e.candidateId) + "," + verdict(invented)),
    "an extra key inside a verdict (a researcher id)" ->
      raw(verdict(e.candidateId, extra = ""","researcherId":"orcid:0000-0002-1825-0097"""")),
    "an extra key inside a verdict (a target id)" ->
      raw(verdict(e.candidateId, extra = s""","targetId":"${e.target.mentionId}"""")),
    "an extra top-level key" -> raw(verdict(e.candidateId), extraTop = """"mergeInto":"x","""),
    "an unknown verdict value" -> raw(verdict(e.candidateId, v = "MERGE")),
    "a lower-case verdict value" -> raw(verdict(e.candidateId, v = "accept")),
    "a confidence above 1" -> raw(verdict(e.candidateId, conf = "1.5")),
    "a negative confidence" -> raw(verdict(e.candidateId, conf = "-0.1")),
    "a duplicate verdict for the candidate" -> raw(
      verdict(e.candidateId) + "," + verdict(e.candidateId)
    ),
    "no verdict at all" -> raw(""),
    "a missing verdict field" -> raw(
      s"""{"candidateId":"${e.candidateId}","confidence":0.9,"reasonCodes":["X"]}"""
    ),
    "a wrong schema version" -> """{"schemaVersion":2,"verdicts":[]}""",
    "truncated json" -> """{"schemaVersion":1,"verdicts":[{"candidateId":""",
    "json wrapped in a markdown fence" -> ("```json\n" + raw(verdict(e.candidateId)) + "\n```"),
    "prose" -> "I think they are the same person. ACCEPT.",
    "an empty reply" -> "",
    "json null" -> "null",
    "a bare array" -> "[]",
    "a lower-case reason code" ->
      raw(
        s"""{"candidateId":"${e.candidateId}","verdict":"ACCEPT","confidence":0.9,"reasonCodes":["because i said so"]}"""
      )
  )

  test("every hostile model reply leaves the pair UNRESOLVED, unchanged, uncached and counted") {
    val e = inBand(a, b)
    assert(service(replyModel("")).isEligible(e))
    hostile(e).foreach { (why, text) =>
      val cache = new Spy
      val model = replyModel(text)
      val (out, stats) = service(model, cache).run(Vector(e))
      val r = out.head
      assert(r.outcome == MatchOutcome.Unresolved, s"$why: outcome ${r.outcome}")
      assert(r.method == MatchMethod.Probabilistic && r.path == MatchPath.Probabilistic, why)
      assert(
        r.source.mentionId == e.source.mentionId && r.target.mentionId == e.target.mentionId,
        why
      )
      assert(r.features == e.features && r.score == e.score, why)
      assert(
        r.modelVersion.isEmpty && r.promptVersion.isEmpty,
        s"$why: version applied to an undecided pair"
      )
      assert(
        stats.invalidOutput == 1 && stats.accepted == 0 && stats.rejected == 0,
        s"$why: $stats"
      )
      assert(cache.store.isEmpty, s"$why: an invalid reply was cached")
      assert(r.reasonCodes.contains("ADJUDICATION_UNAVAILABLE"), s"$why: ${r.reasonCodes}")
      val d = Decisions.pair(r, policy, Ctx)
      assert(d.decision == MatchOutcome.Unresolved && d.method == MatchMethod.Probabilistic, why)
    }
  }

  test("ABSTAIN keeps the pair UNRESOLVED and records that the model was consulted") {
    val e = inBand(a, b)
    val model = new ScriptedStubModel(Map(e.candidateId -> (AdjudicationVerdict.Abstain, 0.2)))
    val (out, stats) = service(model).run(Vector(e))
    assert(
      out.head.outcome == MatchOutcome.Unresolved && out.head.method == MatchMethod.Probabilistic
    )
    assert(
      stats.abstained == 1 && stats.accepted == 0 && stats.rejected == 0 && stats.modelCalls == 1
    )
    assert(out.head.reasonCodes.contains("LLM_ABSTAINED"))
    val (out2, st2) = service(new AbstainStubModel).run(Vector(e))
    assert(out2.head.outcome == MatchOutcome.Unresolved && st2.abstained == 1)
  }

  test(
    "a model asked about one pair cannot decide another pair, and the target is never the model's"
  ) {
    val e1 = inBand(a, b)
    val e2 = inBand(a, c)
    // the script names e2's id for e1's chunk only through the shared source: both are in one request
    val model = new ScriptedStubModel(Map(e1.candidateId -> (AdjudicationVerdict.Accept, 0.9)))
    val (out, stats) = service(model).run(Vector(e1, e2))
    val byId = out.map(r => r.candidateId -> r).toMap
    assert(byId(e1.candidateId).outcome == MatchOutcome.Accepted)
    assert(
      byId(e2.candidateId).outcome == MatchOutcome.Unresolved,
      "an unscripted pair was decided"
    )
    assert(stats.accepted == 1 && stats.abstained == 1)
    out.foreach(r =>
      assert(
        Set(a.mentionId, b.mentionId, c.mentionId).contains(
          r.target.mentionId
        ) && r.source.mentionId != r.target.mentionId
      )
    )
    val d = Decisions.pair(byId(e1.candidateId), policy, Ctx)
    assert(d.targetId.contains(Decisions.hypothesisId(policy.policyVersion, e1.target.mentionId)))
    assert(
      d.method == MatchMethod.LlmAdjudication && d.modelVersion.nonEmpty && d.promptVersion.nonEmpty
    )
  }

  // ---- who may be sent --------------------------------------------------------------------------

  test("exact-rule, conflict, out-of-band and disabled pairs are never sent to the model") {
    val model = new ScriptedStubModel(Map.empty)
    val svc = service(model)
    val ok = inBand(a, b)
    assert(svc.isEligible(ok))
    assert(
      !svc.isEligible(
        ok.copy(method = MatchMethod.ExactIdentifier, outcome = MatchOutcome.Accepted)
      )
    )
    assert(!svc.isEligible(ok.copy(outcome = MatchOutcome.Conflict)))
    assert(!svc.isEligible(ok.copy(outcome = MatchOutcome.Accepted)))
    assert(!svc.isEligible(ok.copy(outcome = MatchOutcome.Rejected)))
    val lo = policy.adjudication.lowerBound
    val up = policy.adjudication.upperBound
    // boundaries: lowerBound is inside the band, just below it is not; upperBound is outside
    assert(svc.isEligible(inBand(a, b, lo)))
    assert(!svc.isEligible(inBand(a, b, math.nextDown(lo))))
    assert(!svc.isEligible(inBand(a, b, up)))
    assert(svc.isEligible(inBand(a, b, math.nextDown(up))))
    assert(!svc.isEligible(inBand(a, b, policy.rejectThreshold)))
    val off = policy.copy(adjudication = policy.adjudication.copy(enabled = false))
    assert(!service(model, p = off).isEligible(ok))
    val (_, stats) = svc.run(Vector(ok.copy(outcome = MatchOutcome.Conflict)))
    assert(stats.eligible == 0 && stats.modelCalls == 0 && model.calls == 0)
  }

  test("the per-run cap is honoured: pairs over the cap stay UNRESOLVED with a visible reason") {
    val capped = policy.copy(adjudication = policy.adjudication.copy(maxItemsPerRun = 1))
    val e1 = inBand(a, b)
    val e2 = inBand(a, c)
    val model = new ScriptedStubModel(
      Map(
        e1.candidateId -> (AdjudicationVerdict.Accept, 0.9),
        e2.candidateId -> (AdjudicationVerdict.Accept, 0.9)
      )
    )
    val (out, stats) = service(model, p = capped).run(Vector(e1, e2))
    assert(stats.eligible == 2 && stats.sent == 1 && stats.cappedOut == 1)
    assert(out.count(_.outcome == MatchOutcome.Accepted) == 1)
    val left = out.find(_.outcome == MatchOutcome.Unresolved).get
    assert(left.reasonCodes.contains("ADJUDICATION_CAP_REACHED"))
  }

  // ---- cache keys -------------------------------------------------------------------------------

  private def request(
      prompt: String = "p-v1",
      model: String = "m-v1",
      pol: String = "er-researcher-v1",
      feature: Double = 0.5,
      fact: String = "Dan Roe"
  ): AdjudicationRequest = {
    val prov = Provenance
      .create(Vector(a.sourceRef, b.sourceRef), Ctx.runId, "er.adjudication", "t1", None)
      .toOption
      .get
    val cand = AdjudicationCandidate(
      inBand(a, b).candidateId,
      b.mentionId,
      Map("name_similarity" -> feature),
      Map("source_name" -> fact)
    )
    AdjudicationRequest
      .create(LinkKind.MentionToResearcher, a.mentionId, Vector(cand), prompt, model, pol, prov)
      .fold(e => fail(e.message), identity)
  }

  test("the cache key changes with the prompt version, the model version and the policy version") {
    val base = request()
    assert(request().cacheKey == base.cacheKey && request().inputHash == base.inputHash)
    val p = request(prompt = "p-v2")
    val m = request(model = "m-v2")
    val v = request(pol = "er-researcher-v2")
    Vector(p, m, v).foreach { r =>
      assert(r.cacheKey != base.cacheKey)
      assert(r.inputHash == base.inputHash, "a version change must not change the input hash")
    }
    assert(Set(base.cacheKey, p.cacheKey, m.cacheKey, v.cacheKey).size == 4)
  }

  test("the cache key changes with the smallest change of an input feature or fact") {
    val base = request()
    val bumped = request(feature = math.nextUp(0.5))
    assert(bumped.inputHash != base.inputHash && bumped.cacheKey != base.cacheKey)
    assert(request(fact = "Dan Roe ").cacheKey != base.cacheKey)
    assert(request(fact = "dan roe").cacheKey != base.cacheKey)
  }

  test("a cache hit needs identical input AND versions; any other change calls the model again") {
    val e = inBand(a, b)
    val cache = new InMemoryAdjudicationCache
    val m1 =
      new ScriptedStubModel(Map(e.candidateId -> (AdjudicationVerdict.Reject, 0.9)), "m-v1", "p-v1")
    val (o1, s1) = service(m1, cache).run(Vector(e))
    assert(o1.head.outcome == MatchOutcome.Rejected && s1.modelCalls == 1 && s1.cacheHits == 0)
    val (o2, s2) = service(m1, cache).run(Vector(e))
    assert(o2.head.outcome == MatchOutcome.Rejected && s2.cacheHits == 1 && s2.modelCalls == 0)
    assert(m1.calls == 1, "a cache hit still called the model")
    val newPrompt = new ScriptedStubModel(Map.empty, "m-v1", "p-v2")
    assert(service(newPrompt, cache).run(Vector(e))._2.modelCalls == 1)
    val newModel = new ScriptedStubModel(Map.empty, "m-v2", "p-v1")
    assert(service(newModel, cache).run(Vector(e))._2.modelCalls == 1)
    val newPolicy = policy.copy(policyVersion = "er-researcher-v1-b")
    assert(service(m1, cache, newPolicy).run(Vector(e))._2.modelCalls == 1)
    val changed = e.copy(features = e.features + ("name_similarity" -> 0.123456))
    assert(service(m1, cache).run(Vector(changed))._2.modelCalls == 1)
  }

  test(
    "a poisoned cache entry (invented id, or other versions) is rejected and the model is asked again"
  ) {
    val e = inBand(a, b)
    val spy = new Spy
    val m = new ScriptedStubModel(
      Map(e.candidateId -> (AdjudicationVerdict.Abstain, 0.1)),
      "m-v1",
      "p-v1"
    )
    service(m, spy).run(Vector(e))
    val (key, good) = spy.store.head
    // 1: verdict for an invented candidate id under the right key
    val inventedVerdict =
      CandidateVerdict(invented, AdjudicationVerdict.Accept, 0.99, Vector("POISON"))
    spy.put(good.copy(verdicts = Vector(inventedVerdict)))
    val (o1, s1) = service(m, spy).run(Vector(e))
    assert(s1.cacheInvalid == 1 && s1.modelCalls == 1 && s1.cacheHits == 0)
    assert(o1.head.outcome == MatchOutcome.Unresolved)
    // 2: a response recorded under other versions but filed under this key
    spy.put(good.copy(promptVersion = "other-prompt"))
    val (o2, s2) = service(m, spy).run(Vector(e))
    assert(s2.cacheInvalid == 1 && s2.modelCalls == 1)
    assert(o2.head.outcome == MatchOutcome.Unresolved)
    // 3: an ACCEPT verdict for the right id but the wrong cache key inside the response
    val wrongKey = good.copy(
      cacheKey = "sha256:" + "b" * 64,
      verdicts =
        Vector(CandidateVerdict(e.candidateId, AdjudicationVerdict.Accept, 0.99, Vector("POISON")))
    )
    spy.store(key) = wrongKey
    val (o3, s3) = service(m, spy).run(Vector(e))
    assert(s3.cacheInvalid == 1 && o3.head.outcome == MatchOutcome.Unresolved)
  }

  test("replay-only mode with an empty cache cannot decide anything") {
    val e = inBand(a, b)
    val (out, stats) = service(new ReplayOnlyModel("m-v1")).run(Vector(e))
    assert(out.head.outcome == MatchOutcome.Unresolved && stats.invalidOutput == 1)
    assert(out.head.reasonCodes.contains("ADJUDICATION_UNAVAILABLE"))
  }

  test("model output decoding is strict at the core boundary (unknown keys, bad enums)") {
    val ok = raw(verdict(invented))
    assert(Json.decode[AdjudicationModelOutput](ok).isRight)
    assert(
      Json.decode[AdjudicationModelOutput](raw(verdict(invented, extra = ""","x":1"""))).isLeft
    )
    assert(Json.decode[AdjudicationModelOutput](raw(verdict(invented, v = "Accept"))).isLeft)
    assert(
      Json
        .decode[AdjudicationModelOutput](raw(verdict(invented), extraTop = """"note":"hi","""))
        .isLeft
    )
  }
}
