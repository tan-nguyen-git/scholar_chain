package scholarchain.entityresolution

import java.nio.file.Files

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers

import scholarchain.core.json.Json
import scholarchain.core.model.{
  AdjudicationModelOutput,
  AdjudicationVerdict,
  CandidateVerdict,
  MatchMethod,
  MatchOutcome,
  MatchPath,
  SourceType
}
import scholarchain.entityresolution.TestSupport.*
import scholarchain.entityresolution.matching.{
  AbstainStubModel,
  AdjudicationService,
  Decisions,
  FileAdjudicationCache,
  InMemoryAdjudicationCache,
  ModelPort,
  PairEvaluation,
  ReplayOnlyModel,
  ScriptedStubModel
}

class AdjudicationSpec extends AnyFunSuite with Matchers {

  private def oa(key: String, names: Vector[String], title: String = "A study of things") =
    mention(key, 1, names, source = SourceType.OpenAlex, dataset = "openalex", title = title)

  /** Pair in the adjudication band: equal full name, no corroboration. */
  private def bandPair(i: Int): PairEvaluation =
    eval(
      oa(s"W${i}1", Vector("Wei Zhang", s"Ann$i Lee")),
      oa(s"W${i}2", Vector("Wei Zhang", s"Bob$i Roe"))
    )

  private val rejectPair =
    eval(oa("W91", Vector("Alice Brown", "Ann Lee")), oa("W92", Vector("Carol White", "Bob Roe")))
  private val rulePair = eval(
    mention("conf/a/A1", 1, Vector("Keqin Li 0001", "X Y")),
    mention("conf/b/B1", 1, Vector("Keqin Li 0001", "Z W"))
  )
  private val conflictPair = eval(
    mention("conf/a/C1", 1, Vector("Alice Brown", "X Y"), orcid = Some(Orcid1)),
    mention("conf/b/C2", 1, Vector("Carol White", "Z W"), orcid = Some(Orcid1))
  )

  private def service(
      model: ModelPort,
      cache: scholarchain.entityresolution.matching.AdjudicationCache =
        new InMemoryAdjudicationCache,
      p: scholarchain.core.model.MatchPolicy = policy
  ) = new AdjudicationService(p, model, cache, RunId, "er-test-v1", None)

  test("only unresolved pairs inside the band are sent; rules, rejects and conflicts never are") {
    val model = new ScriptedStubModel(Map.empty)
    val svc = service(model)
    val band = bandPair(1)
    band.outcome shouldBe MatchOutcome.Unresolved
    svc.isEligible(band) shouldBe true
    Vector(rejectPair, rulePair, conflictPair).foreach(e => svc.isEligible(e) shouldBe false)
    val (out, stats) = svc.run(Vector(band, rejectPair, rulePair, conflictPair))
    stats.eligible shouldBe 1
    stats.sent shouldBe 1
    model.calls shouldBe 1
    out.drop(1) shouldBe Vector(rejectPair, rulePair, conflictPair)
  }

  test("ABSTAIN is honoured: the pair stays UNRESOLVED and no identifier is invented") {
    val (out, stats) = service(new AbstainStubModel()).run(Vector(bandPair(1)))
    stats.abstained shouldBe 1
    val e = out.head
    e.outcome shouldBe MatchOutcome.Unresolved
    e.method shouldBe MatchMethod.Probabilistic
    e.reasonCodes should contain("LLM_ABSTAINED")
    e.rulesFired should contain("LLM_ADJUDICATION_CONSULTED")
    e.modelVersion shouldBe Some("stub-abstain-v1")
    e.source.mentionId shouldBe bandPair(1).source.mentionId
    e.target.mentionId shouldBe bandPair(1).target.mentionId
  }

  test(
    "ACCEPT and REJECT verdicts decide the pair and the decision records model and prompt versions"
  ) {
    val a = bandPair(1)
    val b = bandPair(2)
    val model = new ScriptedStubModel(
      Map(
        a.candidateId -> (AdjudicationVerdict.Accept, 0.9),
        b.candidateId -> (AdjudicationVerdict.Reject, 0.8)
      )
    )
    val (out, stats) = service(model).run(Vector(a, b))
    stats.accepted shouldBe 1
    stats.rejected shouldBe 1
    val byId = out.map(e => e.candidateId -> e).toMap
    val acc = byId(a.candidateId)
    acc.outcome shouldBe MatchOutcome.Accepted
    acc.method shouldBe MatchMethod.LlmAdjudication
    acc.path shouldBe MatchPath.LlmAdjudicated
    acc.confidence shouldBe 0.9
    val dec = Decisions.pair(acc, policy, Ctx)
    dec.modelVersion shouldBe Some("stub-scripted-v1")
    dec.promptVersion shouldBe Some("adjudication-prompt-v1")
    byId(b.candidateId).outcome shouldBe MatchOutcome.Rejected
  }

  test("responses are cached by input hash, prompt, model and policy version") {
    val cache = new InMemoryAdjudicationCache
    val model = new ScriptedStubModel(Map.empty)
    val svc = service(model, cache)
    val input = Vector(bandPair(1))
    svc.run(input)
    val (_, second) = svc.run(input)
    model.calls shouldBe 1
    second.cacheHits shouldBe 1
    second.modelCalls shouldBe 0
    cache.size shouldBe 1
    // A different model version is a different cache key: the model is called again.
    val other = new ScriptedStubModel(Map.empty, modelVersion = "stub-scripted-v2")
    service(other, cache).run(input)
    other.calls shouldBe 1
    cache.size shouldBe 2
    // A different policy version is also a different key.
    val p2 = policy.copy(policyVersion = "er-researcher-v2")
    val third = new ScriptedStubModel(Map.empty)
    service(third, cache, p2).run(input)
    third.calls shouldBe 1
    cache.size shouldBe 3
  }

  test(
    "a file cache replays offline: a replay-only model decides from the cache with no model call"
  ) {
    val dir = Files.createTempDirectory("er-adj-cache")
    val a = bandPair(1)
    val first = new ScriptedStubModel(Map(a.candidateId -> (AdjudicationVerdict.Accept, 0.7)))
    service(first, new FileAdjudicationCache(dir)).run(Vector(a))
    Files.list(dir).count() shouldBe 1L
    val replay = new ReplayOnlyModel(first.modelVersion, first.promptVersion)
    val (out, stats) = service(replay, new FileAdjudicationCache(dir)).run(Vector(a))
    stats.cacheHits shouldBe 1
    stats.modelCalls shouldBe 0
    out.head.outcome shouldBe MatchOutcome.Accepted
    // Nothing cached and replay-only: the pair stays UNRESOLVED and the miss is visible.
    val (miss, mstats) =
      service(replay, new FileAdjudicationCache(Files.createTempDirectory("er-empty")))
        .run(Vector(a))
    miss.head.outcome shouldBe MatchOutcome.Unresolved
    miss.head.reasonCodes should contain("ADJUDICATION_UNAVAILABLE")
    mstats.invalidOutput shouldBe 1
  }

  private def raw(f: scholarchain.core.model.AdjudicationRequest => String): ModelPort =
    new ModelPort {
      val modelVersion = "stub-raw-v1"
      val promptVersion = "adjudication-prompt-v1"
      def complete(r: scholarchain.core.model.AdjudicationRequest) = Right(f(r))
    }

  private def validJson(candidateIds: Vector[String]): ujson.Obj = {
    val out = AdjudicationModelOutput(
      AdjudicationModelOutput.family.current,
      candidateIds.sorted.map(id =>
        CandidateVerdict(id, AdjudicationVerdict.Accept, 0.9, Vector("X"))
      )
    )
    ujson.read(Json.encode(out).toOption.get).obj
  }

  test(
    "strict schema: unknown keys, invented candidate IDs, missing verdicts and bad JSON are refused"
  ) {
    val a = bandPair(1)
    def run(model: ModelPort) = service(model).run(Vector(a))
    val unknownKey = raw { r =>
      val o = validJson(r.candidateIds)
      o("extra") = "x"
      ujson.write(o)
    }
    val invented = raw { r =>
      val o = validJson(Vector(r.candidateIds.head, "mc:" + "0" * 64))
      ujson.write(o)
    }
    val missing = raw(_ => """{"schemaVersion":1,"verdicts":[]}""")
    val broken = raw(_ => "not json {")
    val badVerdict = raw { r =>
      val o = validJson(r.candidateIds)
      o("verdicts")(0)("verdict") = "MAYBE"
      ujson.write(o)
    }
    Vector(unknownKey, invented, missing, broken, badVerdict).foreach { m =>
      val (out, stats) = run(m)
      withClue(m.toString) {
        stats.invalidOutput shouldBe 1
        out.head.outcome shouldBe MatchOutcome.Unresolved
        out.head.reasonCodes should contain("ADJUDICATION_UNAVAILABLE")
        out.head.target.mentionId shouldBe a.target.mentionId
      }
    }
    // The same helper with a valid reply is accepted, so the refusals above are about the schema.
    val ok = raw(r => ujson.write(validJson(r.candidateIds)))
    run(ok)._1.head.outcome shouldBe MatchOutcome.Accepted
  }

  test(
    "the per-run cap bounds the number of adjudicated candidates, smallest candidate IDs first"
  ) {
    val capped = policy.copy(adjudication = policy.adjudication.copy(maxItemsPerRun = 1))
    val model = new ScriptedStubModel(Map.empty)
    val evals = Vector(bandPair(1), bandPair(2), bandPair(3))
    val (out, stats) = service(model, p = capped).run(evals)
    stats.sent shouldBe 1
    stats.cappedOut shouldBe 2
    out.count(_.reasonCodes.contains("ADJUDICATION_CAP_REACHED")) shouldBe 2
    out.count(_.modelVersion.isDefined) shouldBe 1
    val first = evals.map(_.candidateId).min
    out.find(_.candidateId == first).get.modelVersion should not be empty
  }
}
