package scholarchain.core

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.core.ids.{IdKind, StableIds}
import scholarchain.core.json.{Json, Utf8Order}
import scholarchain.core.model.*
import scholarchain.core.validation.{ErrorCode, Validation, Validator}

/**
 * Module contract tests for the Phase 5 entity-resolution records: candidates, oversize blocks, the
 * match policy, review items, gold labels, and LLM adjudication.
 */
class EntityResolutionContractSpec extends AnyFunSuite with Matchers {
  import Fixtures.*
  import TestSupport.*

  private def codesOf[A: Validator](a: A): Set[ErrorCode] = codes(Validation.validate(a))

  test("every Phase 5 fixture is valid") {
    codesOf(candidate) shouldBe empty
    codesOf(oversize) shouldBe empty
    codesOf(policy) shouldBe empty
    codesOf(reviewItem) shouldBe empty
    codesOf(goldLabel) shouldBe empty
    codesOf(adjudicationRequest) shouldBe empty
    codesOf(modelOutput) shouldBe empty
    codesOf(adjudicationResponse) shouldBe empty
  }

  test("existing enums and families keep their wire names; MatchPath is purely additive") {
    MatchMethod.values.map(_.wire).toSeq shouldBe Seq(
      "EXACT_IDENTIFIER",
      "EXACT_BIBLIOGRAPHIC",
      "PROBABILISTIC",
      "LLM_ADJUDICATION",
      "HUMAN_REVIEW"
    )
    MatchOutcome.values.map(_.wire).toSeq shouldBe Seq(
      "ACCEPTED",
      "REJECTED",
      "UNRESOLVED",
      "CONFLICT"
    )
    LinkKind.values.map(_.wire).toSeq shouldBe Seq(
      "MENTION_TO_RESEARCHER",
      "WORK_TO_WORK",
      "VENUE_TO_VENUE",
      "INSTITUTION_TO_INSTITUTION"
    )
    MatchPath.values.map(_.wire).toSeq shouldBe Seq(
      "EXACT_ID",
      "DETERMINISTIC_BIBLIOGRAPHIC",
      "PROBABILISTIC",
      "LLM_ADJUDICATED"
    )
    MatchPath.values.map(_.method).toSet should have size 4
    MatchPath.values.map(_.method) should not contain MatchMethod.HumanReview
  }

  // ---- MatchCandidate ---------------------------------------------------------------------------

  test("candidate: blocking keys are sorted on create and the ID ignores their order") {
    candidate.blockingKeys.map(_.kind) shouldBe Vector(
      BlockingKeyKind.SurnameCoauthor,
      BlockingKeyKind.SurnameInitial
    )
    val again = ok(
      MatchCandidate.create(
        LinkKind.MentionToResearcher,
        cmSource,
        cmTarget,
        blockingKeys,
        Map("shared_coauthor_count" -> 1.0, "year_distance" -> 1.0),
        erProv
      )
    )
    again shouldBe candidate
    candidate.candidateId shouldBe StableIds.unsafe(
      StableIds.candidateId(LinkKind.MentionToResearcher, cmSource, cmTarget)
    )
    IdKind.Candidate.isValid(candidate.candidateId) shouldBe true
  }

  test("candidate: the ID does not depend on run, policy or keys") {
    val other = ok(
      MatchCandidate.create(
        LinkKind.MentionToResearcher,
        cmSource,
        cmTarget,
        Vector(BlockingKey(BlockingKeyKind.TitleYear, "x", false, 2L)),
        Map.empty,
        erProv
      )
    )
    other.candidateId shouldBe candidate.candidateId
  }

  test("candidate: a mention may pair with a researcher; same-kind pairs must be ordered") {
    val toResearcher = MatchCandidate.create(
      LinkKind.MentionToResearcher,
      cmSource,
      ResearcherA,
      blockingKeys,
      Map.empty,
      erProv
    )
    toResearcher.isRight shouldBe true
    codes(
      MatchCandidate.create(
        LinkKind.MentionToResearcher,
        cmTarget,
        cmSource,
        blockingKeys,
        Map.empty,
        erProv
      )
    ) shouldBe Set(ErrorCode.PairOrder)
    codes(
      MatchCandidate.create(
        LinkKind.MentionToResearcher,
        cmSource,
        cmSource,
        blockingKeys,
        Map.empty,
        erProv
      )
    ) should contain(ErrorCode.Invariant)
  }

  test("candidate: endpoint kinds follow the link kind") {
    codes(
      MatchCandidate.create(
        LinkKind.WorkToWork,
        cmSource,
        cmTarget,
        blockingKeys,
        Map.empty,
        erProv
      )
    ) should contain(ErrorCode.MalformedId)
    MatchCandidate
      .create(LinkKind.WorkToWork, Work1, Work2, blockingKeys, Map.empty, erProv)
      .isRight shouldBe true
  }

  test("candidate: blocking keys are required, sized, and distinct") {
    codesOf(candidate.copy(blockingKeys = Vector.empty)) should contain(ErrorCode.Missing)
    codesOf(
      candidate.copy(blockingKeys =
        Vector(BlockingKey(BlockingKeyKind.SurnameInitial, "a", true, 1L))
      )
    ) should contain(ErrorCode.NumericRange)
    codesOf(candidate.copy(blockingKeys = candidate.blockingKeys.reverse)) should contain(
      ErrorCode.Invariant
    )
    val k = BlockingKey(BlockingKeyKind.SurnameInitial, "a", true, 3L)
    codesOf(candidate.copy(blockingKeys = Vector(k, k.copy(primary = false)))) should contain(
      ErrorCode.Invariant
    )
  }

  test("candidate: raw features cannot carry scores, decisions, thresholds, or labels") {
    for (
      name <- Seq(
        "score",
        "decision",
        "threshold",
        "weight",
        "gold_label",
        "label",
        "split_tag",
        "Bad"
      )
    ) {
      withClue(name) {
        codesOf(candidate.copy(rawFeatures = Map(name -> 1.0))) should not be empty
      }
    }
    codesOf(candidate.copy(rawFeatures = Map("year_distance" -> Double.NaN))) should contain(
      ErrorCode.NumericRange
    )
  }

  test("candidate: a stored ID that is not derived from the pair is rejected") {
    val other = StableIds.unsafe(
      StableIds.candidateId(LinkKind.MentionToResearcher, cmSource, ResearcherA)
    )
    codesOf(candidate.copy(candidateId = other)) shouldBe Set(ErrorCode.IdMismatch)
    codesOf(candidate.copy(candidateId = "mc:nope")) should contain(ErrorCode.MalformedId)
  }

  // ---- OversizeBlock ----------------------------------------------------------------------------

  test("oversize block: records the size, limit, policy, disposition and fallback keys") {
    oversize.blockSize should be > oversize.maxBlockSize
    codesOf(oversize.copy(blockSize = 500L)) should contain(ErrorCode.Invariant)
    codesOf(oversize.copy(fallbackKinds = Vector.empty)) should contain(ErrorCode.Invariant)
    val dropped = ok(
      OversizeBlock.create(
        LinkKind.MentionToResearcher,
        BlockingKeyKind.SurnameInitial,
        "wang|y",
        true,
        5000L,
        500L,
        OversizePolicy.RecordOnly,
        BlockDisposition.OversizeBlock,
        Vector.empty,
        Vector.empty,
        "er-v1",
        erProv
      )
    )
    dropped.disposition.wire shouldBe "OVERSIZE_BLOCK"
    codesOf(dropped.copy(disposition = BlockDisposition.OversizeReblocked)) should contain(
      ErrorCode.Invariant
    )
    codesOf(oversize.copy(sampleMemberIds = (1 to 11).map(i => f"mnt:$i%064x").toVector)) should
      contain(ErrorCode.Invariant)
    codesOf(oversize.copy(blockId = oversize.blockId.dropRight(1) + "0")) shouldBe Set(
      ErrorCode.IdMismatch
    )
  }

  // ---- MatchPolicy ------------------------------------------------------------------------------

  test("policy: thresholds are ordered reject < band < accept and weights sum to 1") {
    codesOf(policy.copy(rejectThreshold = 0.95)) should contain(ErrorCode.Invariant)
    codesOf(policy.copy(adjudication = AdjudicationBand(true, 0.2, 0.8, 5L))) should contain(
      ErrorCode.Invariant
    )
    codesOf(policy.copy(adjudication = AdjudicationBand(true, 0.5, 0.95, 5L))) should contain(
      ErrorCode.Invariant
    )
    codesOf(policy.copy(adjudication = AdjudicationBand(true, 0.7, 0.6, 5L))) should contain(
      ErrorCode.Invariant
    )
    codesOf(policy.copy(acceptThreshold = 1.5)) should contain(ErrorCode.ConfidenceRange)
    codesOf(policy.copy(featureWeights = Map("a" -> 0.5, "b" -> 0.6))) should contain(
      ErrorCode.Invariant
    )
    codesOf(policy.copy(featureWeights = Map("a" -> -0.5, "b" -> 1.5))) should contain(
      ErrorCode.NumericRange
    )
    codesOf(policy.copy(featureWeights = Map.empty)) should not be empty
  }

  test("policy: block limit, oversize policy and key kinds are validated") {
    codesOf(policy.copy(maxBlockSize = 1L)) should contain(ErrorCode.NumericRange)
    codesOf(policy.copy(fallbackKeyKinds = Vector.empty)) should contain(ErrorCode.Missing)
    codesOf(policy.copy(fallbackKeyKinds = policy.primaryKeyKinds)) should contain(
      ErrorCode.Invariant
    )
    codesOf(policy.copy(primaryKeyKinds = Vector.empty)) should not be empty
    codesOf(
      policy.copy(oversizePolicy = OversizePolicy.RecordOnly, fallbackKeyKinds = Vector.empty)
    ) shouldBe empty
  }

  test("policy: thresholds may not be tuned on the evaluation split") {
    codesOf(policy.copy(tunedOnSplit = Some(SplitTag.Evaluation))) should contain(
      ErrorCode.Invariant
    )
    codesOf(policy.copy(tunedOnSplit = None)) shouldBe empty
  }

  test("policy: classify has closed accept and reject boundaries and an open unresolved interval") {
    MatchPolicy.classify(policy, 0.9) shouldBe MatchOutcome.Accepted
    MatchPolicy.classify(policy, 1.0) shouldBe MatchOutcome.Accepted
    MatchPolicy.classify(policy, 0.3) shouldBe MatchOutcome.Rejected
    MatchPolicy.classify(policy, 0.0) shouldBe MatchOutcome.Rejected
    MatchPolicy.classify(policy, 0.5) shouldBe MatchOutcome.Unresolved
    MatchPolicy.inAdjudicationBand(policy, 0.5) shouldBe true
    MatchPolicy.inAdjudicationBand(policy, 0.8) shouldBe false
    MatchPolicy.inAdjudicationBand(policy, 0.4) shouldBe false
    MatchPolicy.inAdjudicationBand(
      policy.copy(adjudication = policy.adjudication.copy(enabled = false)),
      0.6
    ) shouldBe false
  }

  test("policy: canonical JSON is sorted and its digest changes with any threshold") {
    val json = ok(MatchPolicy.canonicalJson(policy))
    json shouldBe ok(Json.encode(policy))
    json should not include " "
    json.indexOf("\"acceptThreshold\"") should be < json.indexOf("\"featureWeights\"")
    val d = ok(MatchPolicy.digest(policy))
    d shouldBe StableIds.textHash(json)
    ok(MatchPolicy.digest(policy)) shouldBe d
    ok(MatchPolicy.digest(policy.copy(acceptThreshold = 0.91))) should not be d
    ok(MatchPolicy.digest(policy.copy(policyVersion = "er-v2"))) should not be d
  }

  // ---- ReviewItem and GoldLabel -----------------------------------------------------------------

  test("review item: traceable to both source records and derived from the candidate") {
    reviewItem.candidateId shouldBe candidate.candidateId
    reviewItem.provenance.sources should contain allOf (reviewItem.sourceRef, reviewItem.targetRef)
    codesOf(reviewItem.copy(sourceRef = querySource)) should contain(ErrorCode.Invariant)
    codesOf(reviewItem.copy(itemId = "ri:" + "0" * 64)) shouldBe Set(ErrorCode.IdMismatch)
    codesOf(reviewItem.copy(candidateId = "mc:" + "0" * 64)) should contain(ErrorCode.IdMismatch)
  }

  test("gold label: only humans, only by item ID, with a timestamp") {
    LabellerRole.values.map(_.wire).toSet shouldBe
      Set("HUMAN_ANNOTATOR", "HUMAN_ADJUDICATOR", "DOMAIN_EXPERT")
    codesOf(
      goldLabel.copy(provenance = prov)
    ) should contain(ErrorCode.Invariant)
    codesOf(goldLabel.copy(labelledAt = "yesterday")) should contain(ErrorCode.Invariant)
    codesOf(goldLabel.copy(itemId = candidate.candidateId)) should contain(ErrorCode.MalformedId)
    codesOf(goldLabel.copy(notes = "")) shouldBe empty
    val bad = set(golden("GoldLabel"), "labellerRole", ujson.Str("LLM"))
    Json.decode[GoldLabel](bad).isLeft shouldBe true
    val agentLabel = set(golden("GoldLabel"), "label", ujson.Str("MAYBE"))
    Json.decode[GoldLabel](agentLabel).isLeft shouldBe true
  }

  test("leakage guard: labels are structurally separate from every matching input") {
    val matching: Seq[Product] =
      Seq(candidate, policy, adjudicationRequest, adjudicationRequest.candidates.head, reviewItem)
    val banned = Seq("label", "gold", "verdict", "score", "decision", "outcome")
    for (p <- matching; n <- p.productElementNames) {
      withClue(s"${p.productPrefix}.$n: ") {
        banned.exists(b => n.toLowerCase.contains(b)) shouldBe false
      }
    }
    // The review item is keyed to the label by itemId only, and carries no split-dependent score.
    goldLabel.productElementNames.toSet should contain("itemId")
    goldLabel.productElementNames.toSet.intersect(candidate.productElementNames.toSet) shouldBe
      Set("schemaVersion", "provenance")
    // Matching inputs never mention the evaluation split except the review queue.
    Seq(candidate, adjudicationRequest.candidates.head)
      .flatMap(_.productElementNames)
      .filter(
        _.toLowerCase.contains("split")
      ) shouldBe empty
  }

  // ---- LLM adjudication -------------------------------------------------------------------------

  test("adjudication: input hash and cache key are derived and verified") {
    val r = adjudicationRequest
    r.inputHash shouldBe AdjudicationRequest.computeInputHash(
      r.linkKind,
      r.sourceRecordId,
      r.candidates
    )
    r.cacheKey shouldBe AdjudicationRequest.computeCacheKey(
      r.inputHash,
      r.promptVersion,
      r.modelVersion,
      r.policyVersion
    )
    codesOf(r.copy(cacheKey = StableIds.textHash("x"))) shouldBe Set(ErrorCode.IdMismatch)
    codesOf(r.copy(inputHash = StableIds.textHash("x"))) should contain(ErrorCode.IdMismatch)
  }

  test("adjudication: the cache key changes with input, prompt, model and policy version") {
    val r = adjudicationRequest
    def create(
        cands: Vector[AdjudicationCandidate] = r.candidates,
        prompt: String = r.promptVersion,
        model: String = r.modelVersion,
        pol: String = r.policyVersion
    ) = ok(
      AdjudicationRequest.create(r.linkKind, r.sourceRecordId, cands, prompt, model, pol, erProv)
    )
    create() shouldBe r
    val keys = Seq(
      create(prompt = "adjudicate-v2").cacheKey,
      create(model = "stub-model-2").cacheKey,
      create(pol = "er-v2").cacheKey,
      create(cands =
        Vector(r.candidates.head.copy(features = Map("name_similarity" -> 0.81)))
      ).cacheKey,
      create(cands = Vector(r.candidates.head.copy(facts = Map("source_name" -> "J. C.")))).cacheKey
    )
    (keys :+ r.cacheKey).distinct should have size 6
  }

  test("adjudication: the input hash ignores candidate and map order") {
    val c2 = AdjudicationCandidate(
      StableIds.unsafe(StableIds.candidateId(LinkKind.MentionToResearcher, cmSource, ResearcherA)),
      ResearcherA,
      Map("b" -> 1.0, "a" -> 0.5),
      Map("y" -> "2", "x" -> "1")
    )
    val c2b = c2.copy(features = Map("a" -> 0.5, "b" -> 1.0), facts = Map("x" -> "1", "y" -> "2"))
    def req(cs: Vector[AdjudicationCandidate]) = ok(
      AdjudicationRequest.create(
        LinkKind.MentionToResearcher,
        cmSource,
        cs,
        "p1",
        "m1",
        "er-v1",
        erProv
      )
    )
    req(Vector(adjudicationRequest.candidates.head, c2)) shouldBe
      req(Vector(c2b, adjudicationRequest.candidates.head))
  }

  test("adjudication: a request needs candidates; targets must fit the link kind") {
    val r = adjudicationRequest
    codesOf(r.copy(candidates = Vector.empty)) should contain(ErrorCode.Missing)
    codes(
      AdjudicationRequest.create(
        LinkKind.WorkToWork,
        Work1,
        Vector(r.candidates.head.copy(targetId = cmTarget)),
        "p1",
        "m1",
        "er-v1",
        erProv
      )
    ) should contain(ErrorCode.MalformedId)
    codes(
      AdjudicationRequest.create(
        r.linkKind,
        r.sourceRecordId,
        r.candidates ++ r.candidates,
        "p1",
        "m1",
        "er-v1",
        erProv
      )
    ) should contain(ErrorCode.Invariant)
    codesOf(
      r.copy(candidates = Vector(r.candidates.head.copy(features = Map("score" -> 0.5))))
    ) should not be empty
    codesOf(
      r.copy(candidates = Vector(r.candidates.head.copy(facts = Map("name" -> "x" * 257))))
    ) should not be empty
  }

  test("adjudication: ACCEPT, REJECT and ABSTAIN are the only verdicts, and ABSTAIN is valid") {
    AdjudicationVerdict.values.map(_.wire).toSeq shouldBe Seq("ACCEPT", "REJECT", "ABSTAIN")
    ujson.read(golden("AdjudicationModelOutput"))("verdicts")(0)("verdict").str shouldBe "ABSTAIN"
    val bad = set(golden("AdjudicationModelOutput"), "verdicts.0.verdict", ujson.Str("MAYBE"))
    Json.decode[AdjudicationModelOutput](bad).isLeft shouldBe true
  }

  test("adjudication: model output with an unsupplied candidate ID is rejected") {
    val foreign = StableIds.unsafe(
      StableIds.candidateId(LinkKind.MentionToResearcher, cmSource, ResearcherA)
    )
    val bad = modelOutput.copy(verdicts =
      modelOutput.verdicts ++ Vector(modelOutput.verdicts.head.copy(candidateId = foreign))
        .sortBy(_.candidateId)(using Utf8Order.ordering)
    )
    val sorted = bad.copy(verdicts = bad.verdicts.sortBy(_.candidateId)(using Utf8Order.ordering))
    val r = AdjudicationModelOutput.validateAgainst(sorted, adjudicationRequest)
    codes(r) should contain(ErrorCode.Invariant)
    r.left.map(_.message).left.getOrElse("") should include(foreign)
    AdjudicationResponse.create(adjudicationRequest, sorted, erProv).isLeft shouldBe true
  }

  test("adjudication: a model output must answer every supplied candidate") {
    val empty = modelOutput.copy(verdicts = Vector.empty)
    codes(AdjudicationModelOutput.validateAgainst(empty, adjudicationRequest)) should contain(
      ErrorCode.Missing
    )
  }

  test("adjudication: the model cannot carry new identifiers or extra keys") {
    for (extra <- Seq("targetId", "researcherId", "newId", "note")) {
      Json
        .decode[AdjudicationModelOutput](
          set(golden("AdjudicationModelOutput"), extra, ujson.Str("orcid:0000-0002-1825-0097"))
        )
        .fold(_.codes, _ => Set.empty) shouldBe Set(ErrorCode.MalformedJson)
      Json
        .decode[AdjudicationModelOutput](
          set(golden("AdjudicationModelOutput"), s"verdicts.0.$extra", ujson.Str("x"))
        )
        .fold(_.codes, _ => Set.empty) shouldBe Set(ErrorCode.MalformedJson)
    }
    val badCode = set(
      golden("AdjudicationModelOutput"),
      "verdicts.0.reasonCodes.0",
      ujson.Str("see orcid:0000")
    )
    Json.decode[AdjudicationModelOutput](badCode).isLeft shouldBe true
    val badId = set(
      golden("AdjudicationModelOutput"),
      "verdicts.0.candidateId",
      ujson.Str("orcid:0000-0002-1825-0097")
    )
    Json.decode[AdjudicationModelOutput](badId).fold(_.codes, _ => Set.empty) should contain(
      ErrorCode.MalformedId
    )
  }

  test("adjudication: a cached response is bound to its request by key and versions") {
    adjudicationResponse.cacheKey shouldBe adjudicationRequest.cacheKey
    AdjudicationResponse
      .validateAgainst(adjudicationResponse, adjudicationRequest)
      .isRight shouldBe true
    codes(
      AdjudicationResponse.validateAgainst(
        adjudicationResponse.copy(cacheKey = StableIds.textHash("other")),
        adjudicationRequest
      )
    ) should contain(ErrorCode.IdMismatch)
    codes(
      AdjudicationResponse.validateAgainst(
        adjudicationResponse.copy(modelVersion = "stub-model-9"),
        adjudicationRequest
      )
    ) should contain(ErrorCode.Invariant)
    codesOf(adjudicationResponse.copy(verdicts = Vector.empty)) should contain(ErrorCode.Missing)
    codesOf(
      adjudicationResponse.copy(verdicts =
        Vector(adjudicationResponse.verdicts.head.copy(confidence = 1.5))
      )
    ) should contain(ErrorCode.ConfidenceRange)
  }
}
