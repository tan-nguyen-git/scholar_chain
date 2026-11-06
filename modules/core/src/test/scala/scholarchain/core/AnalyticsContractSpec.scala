package scholarchain.core

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.core.ids.{CanonicalPair, IdKind, StableIds}
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.core.validation.{ErrorCode, Validation, Validator}

/**
 * Module contract tests for the Phase 6 Spark-facing records: the assignment reference, windows,
 * components, communities, bridge, k-core, paths, summaries, the run manifest and load manifests.
 * ID vectors were computed by an independent Python 3 implementation of the documented formulas.
 */
class AnalyticsContractSpec extends AnyFunSuite with Matchers {
  import Fixtures.*
  import TestSupport.*

  private def codesOf[A: Validator](a: A): Set[ErrorCode] = codes(Validation.validate(a))
  private def hex(s: String): String = s.dropWhile(_ != ':').drop(1)

  // ---- Fixtures and ID vectors ---------------------------------------------------------------------

  test("every Phase 6 fixture is valid") {
    codesOf(selfAssignment) shouldBe empty
    codesOf(memberAssignment) shouldBe empty
    codesOf(authorshipSelf) shouldBe empty
    codesOf(component) shouldBe empty
    codesOf(componentSummary) shouldBe empty
    codesOf(communityMembership) shouldBe empty
    codesOf(communitySummary) shouldBe empty
    codesOf(crossCommunityEdge) shouldBe empty
    codesOf(bridgeMeasure) shouldBe empty
    codesOf(kCoreSummary) shouldBe empty
    codesOf(coauthorPath) shouldBe empty
    codesOf(pathLengthEstimate) shouldBe empty
    codesOf(semanticSummary) shouldBe empty
    codesOf(windowDelta) shouldBe empty
    codesOf(windowDeltaDeparture) shouldBe empty
    codesOf(windowPairSummary) shouldBe empty
    codesOf(sparkManifest) shouldBe empty
    codesOf(neptuneManifest) shouldBe empty
    codesOf(dynamoManifest) shouldBe empty
    codesOf(vectorsManifest) shouldBe empty
    codesOf(s3Manifest) shouldBe empty
  }

  test("known-answer vectors for the Phase 6 stable IDs") {
    selfAssignment.assignmentId shouldBe
      "asg:ceef7ed4727ae0e526c87c35723071df89702fa06a441372957619d7757c4b40"
    component.componentId shouldBe
      "cc:925008b67ef34bf2be5786990c4745bd190dd0f74050de15c2373d3aa70907b0"
    CommunityA shouldBe "cm:35a4687af869bd979a7898b7121eea35eaeecb221e55ffc04bc3700258270fd0"
    coauthorPath.pathId shouldBe
      "pth:d71f54c70948991800e8c2f2b8d8cb553b67ad3f89e241f7595406cd00ab11b1"
    semanticSummary.summaryId shouldBe
      "prf:553d808b21caadb27de656673881022e613dc32a1810e3e33e91485cb13561ae"
    sparkManifest.reproducibilityKey shouldBe
      "sha256:a34ec4a17335ece03dd3e033867c6333f70c2cc1cd01bbae4b779ddc246f187e"
    WinRangeId shouldBe "range-2024-2025"
    WinYearId shouldBe "yearly-2024"
  }

  test("new ID kinds validate their shapes and reject others") {
    IdKind.Assignment.isValid(selfAssignment.assignmentId) shouldBe true
    IdKind.Assignment.isValid(decision.decisionId) shouldBe false
    IdKind.Decision.isValid(selfAssignment.assignmentId) shouldBe false
    IdKind.Component.isValid("cc:" + "0" * 63) shouldBe false
    IdKind.Community.isValid(CommunityA) shouldBe true
    IdKind.Path.isValid(coauthorPath.pathId) shouldBe true
    for (w <- Seq("yearly-2024", "range-2015-2025"))
      IdKind.Window.isValid(w) shouldBe true
    for (w <- Seq("yearly-24", "range-2015", "range-2015-2025-1", "year-2024", "w:2024", ""))
      IdKind.Window.isValid(w) shouldBe false
  }

  test("window IDs: round trip, yearly needs one year, order and width are checked") {
    StableIds.parseWindowId("range-2015-2025") shouldBe
      Some((WindowKind.FixedRange, 2015, 2025))
    StableIds.parseWindowId("yearly-2020") shouldBe Some((WindowKind.YearlySnapshot, 2020, 2020))
    StableIds.parseWindowId("nonsense") shouldBe None
    StableIds.windowId(WindowKind.YearlySnapshot, 2020, 2021).isLeft shouldBe true
    StableIds.windowId(WindowKind.FixedRange, 2025, 2015).isLeft shouldBe true
    StableIds.windowId(WindowKind.FixedRange, 99, 2015).isLeft shouldBe true
    StableIds.windowId(WindowKind.FixedRange, 2020, 2020) shouldBe Right("range-2020-2020")
  }

  test("component and community IDs depend on every input; the method is part of a community") {
    val c1 = StableIds.componentId(WinRangeId, GraphPolicy, ResearcherA)
    c1 should not be StableIds.componentId(WinYearId, GraphPolicy, ResearcherA)
    c1 should not be StableIds.componentId(WinRangeId, "graph-v2", ResearcherA)
    c1 should not be StableIds.componentId(WinRangeId, GraphPolicy, ResearcherB)
    StableIds.componentId("bad", GraphPolicy, ResearcherA).isLeft shouldBe true
    StableIds.componentId(WinRangeId, " ", ResearcherA).isLeft shouldBe true
    StableIds.componentId(WinRangeId, GraphPolicy, "Josiah").isLeft shouldBe true
    val base = StableIds.communityId(WinRangeId, GraphPolicy, "lp", "v1", Some(1L), ResearcherA)
    base should not be StableIds.communityId(
      WinRangeId,
      GraphPolicy,
      "lp",
      "v1",
      Some(2L),
      ResearcherA
    )
    base should not be StableIds.communityId(WinRangeId, GraphPolicy, "lp", "v1", None, ResearcherA)
    base should not be StableIds.communityId(
      WinRangeId,
      GraphPolicy,
      "lp",
      "v2",
      Some(1L),
      ResearcherA
    )
    base should not be StableIds.communityId(
      WinRangeId,
      GraphPolicy,
      "lv",
      "v1",
      Some(1L),
      ResearcherA
    )
    StableIds.communityId(WinRangeId, GraphPolicy, "", "v1", None, ResearcherA).isLeft shouldBe true
  }

  test("path ID is one per canonical pair, window and bound") {
    val p = CanonicalPair.of(ResearcherB, ResearcherA).toOption.get
    StableIds.pathId(WinRangeId, GraphPolicy, p, 6) shouldBe Right(coauthorPath.pathId)
    StableIds.pathId(WinRangeId, GraphPolicy, p, 5) should not be Right(coauthorPath.pathId)
    StableIds.pathId(WinRangeId, GraphPolicy, p, 0).isLeft shouldBe true
  }

  // ---- The assignment reference (AuthorshipRecord.matchDecisionId gap) ---------------------------------

  test("a mention without a decision is referenced by its asg: assignment ID") {
    authorshipSelf.matchDecisionId shouldBe selfAssignment.assignmentId
    selfAssignment.referenceId shouldBe selfAssignment.assignmentId
    memberAssignment.referenceId shouldBe decision.decisionId
    Json.decode[AuthorshipRecord](golden("AuthorshipRecord-self")) shouldBe Right(authorshipSelf)
  }

  test("the existing md: authorship golden is unchanged and still valid (additive widening)") {
    codesOf(authorship) shouldBe empty
    authorship.matchDecisionId should startWith("md:")
    ujson.read(golden("AuthorshipRecord")).obj.keySet shouldBe
      ujson.read(golden("AuthorshipRecord-self")).obj.keySet
  }

  test("an asg: reference is recomputed: a forged or mismatched one is rejected") {
    val forged = authorshipSelf.copy(matchDecisionId = "asg:" + "0" * 64)
    codesOf(forged) should contain(ErrorCode.IdMismatch)
    codesOf(authorshipSelf.copy(researcherId = ResearcherA)) should contain(ErrorCode.IdMismatch)
    codesOf(authorshipSelf.copy(identityPolicyVersion = "er-researcher-v2")) should contain(
      ErrorCode.IdMismatch
    )
    codesOf(authorshipSelf.copy(matchDecisionId = "ev:" + "0" * 64)) should contain(
      ErrorCode.MalformedId
    )
    codesOf(authorshipSelf.copy(matchDecisionId = "")) should not be empty
  }

  test("ClusterAssignment: the ID is derived, a decision implies a merged cluster") {
    codesOf(selfAssignment.copy(assignmentId = "asg:" + "1" * 64)) should contain(
      ErrorCode.IdMismatch
    )
    codesOf(memberAssignment.copy(clusterSize = 1L)) should contain(ErrorCode.Invariant)
    codesOf(selfAssignment.copy(clusterSize = 0L)) should contain(ErrorCode.NumericRange)
    codesOf(selfAssignment.copy(confidence = 1.5)) should contain(ErrorCode.ConfidenceRange)
    codesOf(selfAssignment.copy(decisionId = Some("md:xyz"))) should contain(ErrorCode.MalformedId)
    codesOf(selfAssignment.copy(mentionId = "dblp:conf/x/Y")) should contain(ErrorCode.MalformedId)
    ClusterAssignment
      .create(selfAssignment.mentionId, "nobody", 1L, None, 1.0, IdentityPolicy, erProv)
      .isLeft shouldBe true
  }

  test("an anchor and a singleton differ only by clusterSize; both reference asg:") {
    val anchor = ok(
      ClusterAssignment.create(
        mention1.mentionId,
        ResearcherA,
        3L,
        None,
        0.9,
        IdentityPolicy,
        erProv
      )
    )
    anchor.referenceId should startWith("asg:")
    codesOf(anchor) shouldBe empty
    anchor.assignmentId should not be selfAssignment.assignmentId
  }

  test("a later identity policy version is a new value, not a new schema") {
    val v2 = "er-researcher-v2"
    val a2 = ok(
      ClusterAssignment.create(mention2.mentionId, ResearcherB, 1L, None, 1.0, v2, erProv)
    )
    a2.assignmentId should not be selfAssignment.assignmentId
    Json.decode[ClusterAssignment](Json.encode(a2).toOption.get) shouldBe Right(a2)
    val c2 = component.copy(identityPolicyVersion = v2)
    codesOf(c2) shouldBe empty
    codesOf(bridgeMeasure.copy(identityPolicyVersion = v2)) shouldBe empty
    codesOf(sparkManifest.copy(identityPolicyVersion = v2)) should contain(ErrorCode.Invariant)
    codesOf(authorshipSelf.copy(identityPolicyVersion = " ")) should not be empty
  }

  // ---- Windows -------------------------------------------------------------------------------------

  test("TimeWindow: yearly has one year, ranges are ordered, rule labels decide comparability") {
    codesOf(winYear) shouldBe empty
    codesOf(winRange) shouldBe empty
    codesOf(winYear.copy(endYear = 2025)) should contain(ErrorCode.TimeWindow)
    codesOf(winRange.copy(startYear = 2026)) should contain(ErrorCode.TimeWindow)
    codesOf(winRange.copy(label = " ")) should not be empty
    codesOf(winRange.copy(inclusionRule = "")) should not be empty
    TimeWindow.comparable(winYear, winRange) shouldBe true
    TimeWindow.comparable(winYear, winRange.copy(inclusionRule = "other-rule-v1")) shouldBe false
    Json.decode[TimeWindow](Json.encode(winRange).toOption.get) shouldBe Right(winRange)
    Json
      .decode[TimeWindow](
        """{"kind":"BIENNIAL","startYear":1,"endYear":2,"label":"x","inclusionRule":"y"}"""
      )
      .isLeft shouldBe true
  }

  test("every window-scoped record rejects a windowId that disagrees with its years") {
    codesOf(component.copy(windowStartYear = 2023)) should contain(ErrorCode.TimeWindow)
    codesOf(componentSummary.copy(windowEndYear = 2030)) should contain(ErrorCode.TimeWindow)
    codesOf(communityMembership.copy(windowId = WinYearId)) should contain(ErrorCode.TimeWindow)
    codesOf(communitySummary.copy(windowStartYear = 2026, windowEndYear = 2025)) should contain(
      ErrorCode.TimeWindow
    )
    codesOf(crossCommunityEdge.copy(windowId = "range-2024")) should contain(ErrorCode.MalformedId)
    codesOf(bridgeMeasure.copy(windowId = "yearly-2024")) should contain(ErrorCode.TimeWindow)
    codesOf(kCoreSummary.copy(windowStartYear = 2020)) should contain(ErrorCode.TimeWindow)
    codesOf(coauthorPath.copy(windowStartYear = 2020)) should contain(ErrorCode.TimeWindow)
    codesOf(pathLengthEstimate.copy(windowEndYear = 2020)) should contain(ErrorCode.TimeWindow)
  }

  // ---- Components ----------------------------------------------------------------------------------

  test("ConnectedComponent: derived ID, size and edge bounds") {
    codesOf(component.copy(componentId = "cc:" + "0" * 64)) should contain(ErrorCode.IdMismatch)
    codesOf(component.copy(size = 0L)) should contain(ErrorCode.NumericRange)
    codesOf(component.copy(edgeCount = 0L)) should contain(
      ErrorCode.Invariant
    ) // 2 nodes, connected
    codesOf(component.copy(edgeCount = 2L)) should contain(ErrorCode.Invariant) // max 1 edge
    codesOf(component.copy(smallestMemberId = ResearcherB)) should contain(ErrorCode.IdMismatch)
    val single = component.copy(size = 1L, edgeCount = 0L)
    codesOf(single) shouldBe empty // a singleton: size 1, no edges
  }

  test("ComponentSummary: fraction, singleton and consistency invariants") {
    componentSummary.largestComponentFraction shouldBe (2.0 / 3.0 +- 1e-12)
    codesOf(componentSummary.copy(largestComponentFraction = 0.5)) should contain(
      ErrorCode.Invariant
    )
    codesOf(componentSummary.copy(largestComponentFraction = 1.5)) should contain(
      ErrorCode.NumericRange
    )
    codesOf(componentSummary.copy(singletonCount = 3L)) should contain(ErrorCode.Invariant)
    codesOf(componentSummary.copy(largestComponentId = None)) should contain(ErrorCode.Invariant)
    codesOf(componentSummary.copy(largestComponentSize = 4L)) should contain(ErrorCode.Invariant)
    val none0 = componentSummary.copy(
      researcherCount = 0L,
      componentCount = 0L,
      largestComponentId = None,
      largestComponentSize = 0L,
      largestComponentFraction = 0.0,
      singletonCount = 0L
    )
    codesOf(none0) shouldBe empty
    codesOf(none0.copy(largestComponentId = Some(component.componentId))) should contain(
      ErrorCode.Invariant
    )
  }

  // ---- Communities ---------------------------------------------------------------------------------

  test("CommunitySummary: derived ID follows method and seed; weights and edge bounds hold") {
    val otherSeed = labelPropagation.copy(seed = Some(43L))
    codesOf(communitySummary.copy(algorithm = otherSeed)) should contain(ErrorCode.IdMismatch)
    codesOf(communitySummary.copy(internalEdgeCount = 2L)) should contain(ErrorCode.Invariant)
    codesOf(communitySummary.copy(internalWeight = 0L)) should contain(ErrorCode.Invariant)
    codesOf(communitySummary.copy(crossCommunityEdgeCount = 0L)) should contain(ErrorCode.Invariant)
    codesOf(communitySummary.copy(size = 0L)) should contain(ErrorCode.NumericRange)
    codesOf(
      communitySummary.copy(algorithm = labelPropagation.copy(limitations = Vector.empty))
    ) should
      contain(ErrorCode.Missing)
  }

  test("CrossCommunityEdge: ordered ids, evidence list and pointer rules") {
    crossCommunityEdge.communityA.compareTo(crossCommunityEdge.communityB) should be < 0
    codesOf(
      crossCommunityEdge.copy(
        communityA = crossCommunityEdge.communityB,
        communityB = crossCommunityEdge.communityA
      )
    ) should contain(ErrorCode.PairOrder)
    codesOf(crossCommunityEdge.copy(communityB = crossCommunityEdge.communityA)) should contain(
      ErrorCode.PairOrder
    )
    codesOf(crossCommunityEdge.copy(supportingEdgesRef = None)) should contain(ErrorCode.Missing)
    codesOf(
      crossCommunityEdge.copy(
        coauthorEdgeCount = 1L,
        totalJointPublications = 1L,
        boundaryResearchersA = 1L,
        boundaryResearchersB = 1L,
        supportingEdgesRef = None
      )
    ) shouldBe empty
    codesOf(crossCommunityEdge.copy(totalJointPublications = 2L)) should contain(
      ErrorCode.Invariant
    )
    codesOf(crossCommunityEdge.copy(representativeCoauthorEdgeIds = Vector.empty)) should contain(
      ErrorCode.Missing
    )
    codesOf(crossCommunityEdge.copy(boundaryResearchersA = 4L)) should contain(ErrorCode.Invariant)
  }

  // ---- Bridge and k-core ---------------------------------------------------------------------------

  test("BridgeMeasure: degree chain, participation bounds, estimate needs its approximation") {
    codesOf(bridgeMeasure.copy(degree = 1L)) should contain(ErrorCode.Invariant)
    codesOf(bridgeMeasure.copy(distinctCommunitiesConnected = 3L)) should contain(
      ErrorCode.Invariant
    )
    codesOf(bridgeMeasure.copy(crossCommunityDegree = 0L)) should contain(ErrorCode.Invariant)
    codesOf(bridgeMeasure.copy(participationCoefficient = 0.75)) should contain(ErrorCode.Invariant)
    codesOf(bridgeMeasure.copy(participationCoefficient = -0.1)) should contain(
      ErrorCode.NumericRange
    )
    codesOf(bridgeMeasure.copy(approximateBetweenness = Some(-1.0))) should contain(
      ErrorCode.NumericRange
    )
    codesOf(
      bridgeMeasure.copy(algorithm = bridgeAlgorithm.copy(approximation = None))
    ) should contain(
      ErrorCode.Missing
    )
    codesOf(
      bridgeMeasure.copy(
        approximateBetweenness = None,
        algorithm = bridgeAlgorithm.copy(approximation = None)
      )
    ) shouldBe empty
    val noBridge = bridgeMeasure.copy(
      degree = 3L,
      crossCommunityDegree = 0L,
      distinctCommunitiesConnected = 0L,
      participationCoefficient = 0.0,
      approximateBetweenness = None
    )
    codesOf(noBridge) shouldBe empty
    codesOf(noBridge.copy(participationCoefficient = 0.2)) should contain(ErrorCode.Invariant)
  }

  test("every algorithm description must state limitations") {
    for (a <- Seq(labelPropagation, bridgeAlgorithm, coreAlgorithm, pathAlgorithm))
      a.limitations should not be empty
    codesOf(coreAlgorithm.copy(limitations = Vector(" "))) should contain(ErrorCode.Blank)
    codesOf(coreAlgorithm.copy(algorithmVersion = "")) should not be empty
    Json.decode[AlgorithmSpec](Json.encode(bridgeAlgorithm).toOption.get) shouldBe Right(
      bridgeAlgorithm
    )
  }

  test("KCoreSummary: keys, maximum key and sum") {
    codesOf(kCoreSummary.copy(researcherCount = 5L)) should contain(ErrorCode.Invariant)
    codesOf(kCoreSummary.copy(coreSizes = Map("0" -> 1L, "1" -> 2L, "3" -> 3L))) should contain(
      ErrorCode.Invariant
    )
    codesOf(kCoreSummary.copy(coreSizes = Map("0" -> 1L, "01" -> 2L, "2" -> 3L))) should contain(
      ErrorCode.Invariant
    )
    codesOf(kCoreSummary.copy(coreSizes = Map("0" -> 3L, "1" -> 3L), researcherCount = 6L)) should
      contain(ErrorCode.Invariant) // maxCoreness 2 key missing
    codesOf(kCoreSummary.copy(coreSizes = Map("0" -> -1L, "2" -> 7L))) should contain(
      ErrorCode.NumericRange
    )
  }

  // ---- Paths ---------------------------------------------------------------------------------------

  test("PathEvidence: a FOUND path is consistent end to end") {
    val hop = coauthorPath.hops.head
    codesOf(coauthorPath.copy(hopCount = Some(2))) should contain(ErrorCode.Invariant)
    codesOf(coauthorPath.copy(maxHops = 0)) should contain(ErrorCode.NumericRange)
    codesOf(coauthorPath.copy(nodeIds = coauthorPath.nodeIds.reverse)) should contain(
      ErrorCode.Invariant
    )
    codesOf(coauthorPath.copy(hops = Vector(hop.copy(toId = ResearcherA)))) should contain(
      ErrorCode.Invariant
    )
    codesOf(coauthorPath.copy(pathHash = Some(StableIds.textHash("x")))) should contain(
      ErrorCode.IdMismatch
    )
    codesOf(coauthorPath.copy(pathId = "pth:" + "0" * 64)) should contain(ErrorCode.IdMismatch)
    codesOf(coauthorPath.copy(researcherA = ResearcherB, researcherB = ResearcherA)) should contain(
      ErrorCode.PairOrder
    )
    codesOf(coauthorPath.copy(hops = Vector(hop.copy(workIds = Vector.empty)))) should not be empty
    codesOf(coauthorPath.copy(hops = Vector(hop.copy(jointPublicationCount = 1L)))) should contain(
      ErrorCode.Invariant
    )
    codesOf(coauthorPath.copy(hopCount = Some(7))) should contain(ErrorCode.Invariant) // > maxHops
  }

  test("PathEvidence: statuses other than FOUND carry no path, and never claim one") {
    val none = coauthorPath.copy(
      status = PathStatus.NoPathWithinBound,
      hopCount = None,
      nodeIds = Vector.empty,
      hops = Vector.empty,
      pathHash = None
    )
    codesOf(none) shouldBe empty
    codesOf(none.copy(status = PathStatus.DifferentComponents)) shouldBe empty
    codesOf(none.copy(nodeIds = coauthorPath.nodeIds)) should contain(ErrorCode.Invariant)
    codesOf(none.copy(hopCount = Some(1))) should contain(ErrorCode.Invariant)
    PathStatus.values.map(_.wire).toSeq shouldBe
      Seq("FOUND", "NO_PATH_WITHIN_BOUND", "DIFFERENT_COMPONENTS")
  }

  test("PathLengthEstimate: sampled statistics are bounded and ordered") {
    codesOf(pathLengthEstimate.copy(componentSize = 1L)) should contain(ErrorCode.NumericRange)
    codesOf(pathLengthEstimate.copy(sampledSources = 6L)) should contain(ErrorCode.Invariant)
    codesOf(pathLengthEstimate.copy(sampledPairs = 0L)) should contain(ErrorCode.NumericRange)
    codesOf(pathLengthEstimate.copy(averagePathLength = 0.5)) should contain(ErrorCode.Invariant)
    codesOf(pathLengthEstimate.copy(effectiveDiameter = 9.0)) should contain(ErrorCode.Invariant)
    codesOf(pathLengthEstimate.copy(percentile = 0.0)) should contain(ErrorCode.NumericRange)
    codesOf(pathLengthEstimate.copy(averagePathLength = Double.NaN)) should contain(
      ErrorCode.NumericRange
    )
  }

  // ---- Semantic summaries --------------------------------------------------------------------------

  test("SemanticSummary: text hash and document ID are recomputed; facts and sources required") {
    semanticSummary.textHash shouldBe StableIds.textHash(semanticSummary.text)
    semanticSummary.sourceRecordIds shouldBe semanticSummary.sourceRecordIds.sorted
    codesOf(semanticSummary.copy(text = semanticSummary.text + " Invented.")) should contain(
      ErrorCode.IdMismatch
    )
    codesOf(semanticSummary.copy(facts = Map.empty)) should contain(ErrorCode.Missing)
    codesOf(semanticSummary.copy(sourceRecordIds = Vector.empty)) should contain(ErrorCode.Missing)
    codesOf(semanticSummary.copy(summaryId = "prf:" + "0" * 64)) should contain(
      ErrorCode.IdMismatch
    )
    codesOf(semanticSummary.copy(subjectId = CommunityA)) should contain(ErrorCode.MalformedId)
    codesOf(semanticSummary.copy(window = None)) should contain(ErrorCode.Invariant)
    codesOf(semanticSummary.copy(generatorVersion = "")) should not be empty
  }

  test("SemanticSummary: community and work summaries use their own ID kinds and window rules") {
    val comm = ok(
      SemanticSummary.create(
        SummaryKind.Community,
        CommunityA,
        Some(winRange),
        IdentityPolicy,
        GraphPolicy,
        "Community of 2 researchers with 1 internal edge.",
        Map("size" -> "2", "internalEdgeCount" -> "1"),
        Vector(ResearcherB, ResearcherA),
        "summary-v1",
        sparkProv
      )
    )
    comm.summaryId should startWith("prf:")
    val workSummary = ok(
      SemanticSummary.create(
        SummaryKind.Work,
        Work1,
        None,
        IdentityPolicy,
        GraphPolicy,
        "Work with 2 authors published in 2024.",
        Map("teamSize" -> "2", "year" -> "2024"),
        Vector(Work1),
        "summary-v1",
        sparkProv
      )
    )
    workSummary.summaryId should startWith("chk:")
    codesOf(workSummary.copy(window = Some(winRange))) should contain(ErrorCode.Invariant)
    SemanticSummary
      .create(
        SummaryKind.Work,
        ResearcherA,
        None,
        IdentityPolicy,
        GraphPolicy,
        "t",
        Map("a" -> "b"),
        Vector(Work1),
        "s-v1",
        sparkProv
      )
      .isLeft shouldBe true
    Json.decode[SemanticSummary](Json.encode(comm).toOption.get) shouldBe Right(comm)
  }

  // ---- Spark run manifest ----------------------------------------------------------------------------

  test("SparkRunManifest: status follows invariant failures; reproducibility key is recomputed") {
    sparkManifest.status shouldBe SparkRunStatus.CompletedWithInvariantFailures
    codesOf(sparkManifest.copy(status = SparkRunStatus.Completed)) should contain(
      ErrorCode.Invariant
    )
    codesOf(sparkManifest.copy(invariantFailures = Vector.empty)) should contain(
      ErrorCode.Invariant
    )
    codesOf(sparkManifest.copy(reproducibilityKey = StableIds.textHash("x"))) should contain(
      ErrorCode.IdMismatch
    )
    codesOf(sparkManifest.copy(seed = 43L)) should contain(ErrorCode.IdMismatch)
    codesOf(sparkManifest.copy(windows = sparkManifest.windows.take(1))) should contain(
      ErrorCode.IdMismatch
    )
    codesOf(sparkManifest.copy(codeVersion = "other")) should contain(ErrorCode.IdMismatch)
    val clean = ok(
      SparkRunManifest.create(
        RunId,
        sparkManifest.codeVersion,
        sparkManifest.configDigest,
        IdentityPolicy,
        GraphPolicy,
        sparkManifest.inputs,
        sparkManifest.windows,
        42L,
        sparkManifest.algorithms,
        sparkManifest.counts,
        Vector.empty,
        sparkManifest.outputs,
        sparkProv
      )
    )
    clean.status shouldBe SparkRunStatus.Completed
    clean.reproducibilityKey shouldBe sparkManifest.reproducibilityKey // failures and counts excluded
  }

  test("SparkRunManifest: windows, inputs and provenance are explicit and consistent") {
    codesOf(sparkManifest.copy(windows = Vector.empty)) should contain(ErrorCode.Missing)
    codesOf(sparkManifest.copy(windows = Vector(winYear, winYear))) should contain(
      ErrorCode.Invariant
    )
    codesOf(sparkManifest.copy(inputs = Vector.empty)) should contain(ErrorCode.Missing)
    codesOf(
      sparkManifest.copy(inputs =
        sparkManifest.inputs.map(_.copy(identityPolicyVersion = Some("er-researcher-v2")))
      )
    ) should
      contain(ErrorCode.Invariant)
    codesOf(
      sparkManifest.copy(inputs = sparkManifest.inputs.map(_.copy(uri = "s3://b/k?token=1")))
    ) should
      contain(ErrorCode.MalformedId)
    codesOf(sparkManifest.copy(counts = Map("bad name" -> 1L))) should contain(
      ErrorCode.MalformedId
    )
    codesOf(sparkManifest.copy(counts = Map("OK" -> -1L))) should contain(ErrorCode.NumericRange)
    codesOf(
      sparkManifest.copy(provenance = graphProv)
    ) shouldBe empty // same run id as the manifest
    val otherRun = ok(
      scholarchain.core.model.Provenance.create(
        Vector(dblpSource),
        "run-2b4e28ba-2fa1-4d3b-a3f5-ef19b5a7633b",
        "spark.analyze-graph",
        "1.0.0",
        None
      )
    )
    codesOf(sparkManifest.copy(provenance = otherRun)) should contain(ErrorCode.Invariant)
    codesOf(
      sparkManifest.copy(invariantFailures =
        Vector(InvariantFailure("bad name", "d", 1L, Vector.empty))
      )
    ) should contain(ErrorCode.MalformedId)
    codesOf(
      sparkManifest.copy(invariantFailures = Vector(InvariantFailure("X_Y", "d", 0L, Vector.empty)))
    ) should contain(ErrorCode.NumericRange)
    codesOf(
      sparkManifest.copy(invariantFailures =
        Vector(InvariantFailure("X_Y", "d", 30L, Vector.fill(21)("id")))
      )
    ) should contain(ErrorCode.Invariant)
  }

  // ---- Output tables and load manifests ----------------------------------------------------------------

  test("every output table names a core record type that has a schema family") {
    val families = SchemaFamily.values.map(_.wire).toSet
    for (t <- OutputTable.values) withClue(t.wire)(families should contain(t.recordType))
    OutputTable.values.map(_.wire).distinct.length shouldBe OutputTable.values.length
    OutputTable.values.map(_.dir).distinct.length shouldBe OutputTable.values.length
  }

  test("output paths carry graph policy, window and run; unsafe parts are refused") {
    SparkOutput.tableDir(
      "s3://b/c/",
      OutputTable.ResearcherMetrics,
      "graph-v1",
      Some("range-2024-2025"),
      RunId
    ) shouldBe
      Right(
        "s3://b/c/analytics/v1/researcher-metrics/graph=graph-v1/window=range-2024-2025/run=" + RunId
      )
    SparkOutput.tableDir("s3://b/c", OutputTable.Nodes, "graph-v1", None, RunId) shouldBe
      Right("s3://b/c/analytics/v1/node/graph=graph-v1/run=" + RunId)
    SparkOutput.tableDir("s3://b/c", OutputTable.Nodes, "../x", None, RunId).isLeft shouldBe true
    SparkOutput
      .tableDir("s3://b/c", OutputTable.Nodes, "graph-v1", Some("w:1"), RunId)
      .isLeft shouldBe true
    SparkOutput.tableDir("", OutputTable.Nodes, "graph-v1", None, RunId).isLeft shouldBe true
    SparkOutput
      .tableDir("s3://b/c", OutputTable.Nodes, "graph-v1", None, "run-1")
      .isLeft shouldBe true
    SparkOutput.runManifestPath("s3://b/c", "graph-v1", RunId) shouldBe
      Right("s3://b/c/analytics/v1/_run/graph=graph-v1/run=" + RunId + "/_spark-manifest.json")
    SparkOutput.loadManifestPath("s3://b/c", LoadTarget.S3Vectors, "graph-v1", RunId) shouldBe
      Right(
        "s3://b/c/analytics/v1/_load/graph=graph-v1/run=" + RunId + "/s3-vectors-load-manifest.json"
      )
    SparkOutput.partFileName(3, TableFormat.Parquet) shouldBe "part-00003.parquet"
  }

  test("OutputTableRef: counts, parts, locations without credentials") {
    codesOf(nodesRef.copy(partitionCount = 0)) should contain(ErrorCode.NumericRange)
    codesOf(nodesRef.copy(recordCount = -1L)) should contain(ErrorCode.NumericRange)
    codesOf(nodesRef.copy(recordCount = 0L)) shouldBe empty
    for (
      bad <- Seq("s3://user:pw@bucket/k", "https://h/p?X-Amz-Signature=1", "s3://b/k#f", "a b", "")
    )
      withClue(bad)(codesOf(nodesRef.copy(uri = bad)) should not be empty)
    codesOf(nodesRef.copy(windowId = Some("2024"))) should contain(ErrorCode.MalformedId)
    codesOf(nodesRef.copy(partitionColumns = Vector("a", "a"))) should contain(ErrorCode.Invariant)
  }

  test("load manifests accept only the tables their store can hold and name windows explicitly") {
    codesOf(neptuneManifest.copy(tables = Vector(nodesRef))) should contain(ErrorCode.Missing)
    codesOf(neptuneManifest.copy(tables = Vector(nodesRef, edgesRef, metricsRef))) should contain(
      ErrorCode.Invariant
    )
    codesOf(dynamoManifest.copy(tables = Vector(nodesRef))) should contain(ErrorCode.Invariant)
    codesOf(vectorsManifest.copy(tables = Vector(metricsRef))) should contain(ErrorCode.Invariant)
    codesOf(s3Manifest.copy(tables = Vector(nodesRef, nodesRef))) should contain(
      ErrorCode.Invariant
    )
    codesOf(s3Manifest.copy(windowIds = Vector.empty)) should contain(ErrorCode.Missing)
    codesOf(s3Manifest.copy(windowIds = Vector(WinYearId))) should contain(ErrorCode.Invariant)
    codesOf(s3Manifest.copy(windowIds = Vector(WinRangeId, WinRangeId))) should contain(
      ErrorCode.Invariant
    )
    codesOf(s3Manifest.copy(tables = Vector.empty)) should contain(ErrorCode.Missing)
  }

  test("load manifests name logical resources, never ARNs, endpoints or odd prefixes") {
    codesOf(neptuneManifest.copy(graphName = "arn:aws:neptune:eu-west-1:123:cluster:x")) should
      contain(ErrorCode.MalformedId)
    codesOf(dynamoManifest.copy(tableName = "Table With Spaces")) should contain(
      ErrorCode.MalformedId
    )
    codesOf(dynamoManifest.copy(sortKey = Some("researcherId"))) should contain(ErrorCode.Invariant)
    codesOf(vectorsManifest.copy(dimension = 0)) should contain(ErrorCode.NumericRange)
    codesOf(vectorsManifest.copy(filterableMetadata = Vector("kind", "kind"))) should contain(
      ErrorCode.Invariant
    )
    codesOf(vectorsManifest.copy(embeddingModelId = Some(""))) should not be empty
    for (p <- Seq("/analytics/", "analytics", "a//b/", "a b/"))
      withClue(p)(codesOf(s3Manifest.copy(keyPrefix = p)) should not be empty)
    codesOf(s3Manifest.copy(bucketName = "s3://scholarchain")) should contain(ErrorCode.MalformedId)
  }

  // ---- Temporal deltas -----------------------------------------------------------------------------

  test("window pair key: separator-safe, ordered, parsed back") {
    PairKey shouldBe "yearly-2023_yearly-2024"
    WindowPairKey.parse(PairKey) shouldBe Some((WinPrevId, WinYearId))
    WindowPairKey.of("yearly-2023", "range-2024-2025") shouldBe
      Right("yearly-2023_range-2024-2025")
    WindowPairKey.of("yearly-2024", "yearly-2023").isLeft shouldBe true
    WindowPairKey.of("yearly-2024", "yearly-2024").isLeft shouldBe true
    WindowPairKey.of("range-2020-2024", "range-2024-2025").isLeft shouldBe true
    WindowPairKey.of("w:1", "yearly-2024").isLeft shouldBe true
    for (
      bad <- Seq("", "yearly-2023", "yearly-2023_", "yearly-2023_yearly-2024_yearly-2025", "x_y")
    )
      withClue(bad)(WindowPairKey.isValid(bad) shouldBe false)
    WindowPairKey.parse(null) shouldBe None
    // no window ID can contain the separator
    for (id <- Seq(WinYearId, WinRangeId, WinPrevId)) id.contains('_') shouldBe false
  }

  test("temporal tables are pair-scoped; paths and refs carry the pair key") {
    OutputTable.TemporalDeltas.wire shouldBe "TEMPORAL_DELTAS"
    OutputTable.TemporalDeltas.dir shouldBe "temporal-delta"
    OutputTable.TemporalDeltas.recordType shouldBe "WindowDelta"
    OutputTable.TemporalSummaries.recordType shouldBe "WindowPairSummary"
    OutputTable.values.filter(_.pairScoped).toSeq shouldBe
      Seq(OutputTable.TemporalDeltas, OutputTable.TemporalSummaries)
    SparkOutput.tableDir(
      "s3://b/c",
      OutputTable.TemporalDeltas,
      "graph-v1",
      Some(PairKey),
      RunId
    ) shouldBe
      Right("s3://b/c/analytics/v1/temporal-delta/graph=graph-v1/pair=" + PairKey + "/run=" + RunId)
    for (bad <- Seq(None, Some(WinYearId), Some("yearly-2024_yearly-2023"), Some("../x")))
      withClue(bad)(
        SparkOutput
          .tableDir("s3://b/c", OutputTable.TemporalDeltas, "graph-v1", bad, RunId)
          .isLeft shouldBe true
      )
    // a pair key is not accepted for a window-scoped table
    SparkOutput
      .tableDir("s3://b/c", OutputTable.ResearcherMetrics, "graph-v1", Some(PairKey), RunId)
      .isLeft shouldBe true
    codesOf(deltasRef) shouldBe empty
    codesOf(deltasRef.copy(windowId = None)) should contain(ErrorCode.MalformedId)
    codesOf(deltasRef.copy(windowId = Some(WinYearId))) should contain(ErrorCode.MalformedId)
    codesOf(deltasRef.copy(windowId = Some("yearly-2024_yearly-2023"))) should contain(
      ErrorCode.MalformedId
    )
    codesOf(metricsRef.copy(windowId = Some(PairKey))) should contain(ErrorCode.MalformedId)
  }

  test("load manifests: S3 accepts the temporal tables, the other stores do not") {
    codesOf(s3TemporalManifest) shouldBe empty
    codesOf(s3TemporalManifest.copy(windowIds = Vector(WinYearId))) should contain(
      ErrorCode.Invariant
    )
    codesOf(s3TemporalManifest.copy(windowIds = Vector(WinPrevId))) should contain(
      ErrorCode.Invariant
    )
    codesOf(s3TemporalManifest.copy(tables = Vector(deltasRef, deltasRef))) should contain(
      ErrorCode.Invariant
    )
    codesOf(neptuneManifest.copy(tables = Vector(nodesRef, edgesRef, deltasRef))) should contain(
      ErrorCode.Invariant
    )
    codesOf(dynamoManifest.copy(tables = Vector(deltasRef))) should contain(ErrorCode.Invariant)
    codesOf(vectorsManifest.copy(tables = Vector(deltasRef))) should contain(ErrorCode.Invariant)
    val json = Json.encodePretty(s3TemporalManifest).toOption.get
    Json.decode[S3LoadManifest](json) shouldBe Right(s3TemporalManifest)
  }

  test("WindowDelta: presence decides which deltas, sizes and overlaps exist") {
    windowDelta.pairKey shouldBe Right(PairKey)
    val nextOnly = windowDeltaDeparture.copy(
      presence = WindowPresence.NextOnly,
      componentSizePrevious = None,
      componentSizeNext = Some(3L)
    )
    codesOf(nextOnly) shouldBe empty
    // BOTH needs everything
    codesOf(windowDelta.copy(distinctCoauthorsDelta = None)) should contain(ErrorCode.Missing)
    codesOf(windowDelta.copy(averageCoauthorsPerPaperDelta = None)) should contain(
      ErrorCode.Missing
    )
    codesOf(windowDelta.copy(maxCoauthorsPerPaperDelta = None)) should contain(ErrorCode.Missing)
    codesOf(windowDelta.copy(participationCoefficientDelta = None)) should contain(
      ErrorCode.Missing
    )
    codesOf(windowDelta.copy(crossCommunityDegreeDelta = None)) should contain(ErrorCode.Missing)
    codesOf(windowDelta.copy(componentOverlap = None)) should contain(ErrorCode.Missing)
    codesOf(windowDelta.copy(communityOverlap = None)) should contain(ErrorCode.Missing)
    codesOf(windowDelta.copy(componentSizePrevious = None)) should contain(ErrorCode.Missing)
    codesOf(windowDelta.copy(componentSizeNext = None)) should contain(ErrorCode.Missing)
    // one-sided presence forbids deltas and overlaps
    codesOf(windowDeltaDeparture.copy(distinctCoauthorsDelta = Some(1L))) should contain(
      ErrorCode.Invariant
    )
    codesOf(windowDeltaDeparture.copy(communityOverlap = Some(0.5))) should contain(
      ErrorCode.Invariant
    )
    codesOf(windowDeltaDeparture.copy(componentOverlap = Some(0.5))) should contain(
      ErrorCode.Invariant
    )
    // sizes follow the side(s) present
    codesOf(windowDeltaDeparture.copy(componentSizeNext = Some(2L))) should contain(
      ErrorCode.Invariant
    )
    codesOf(windowDeltaDeparture.copy(componentSizePrevious = None)) should contain(
      ErrorCode.Missing
    )
    codesOf(nextOnly.copy(componentSizePrevious = Some(1L))) should contain(ErrorCode.Invariant)
  }

  test("WindowDelta: windows must be consistent and ordered") {
    codesOf(windowDelta.copy(previousWindowId = "w:1")) should contain(ErrorCode.MalformedId)
    codesOf(windowDelta.copy(previousWindowStartYear = 2022, previousWindowEndYear = 2022)) should
      contain(ErrorCode.TimeWindow)
    codesOf(windowDelta.copy(nextWindowEndYear = 2025)) should contain(ErrorCode.TimeWindow)
    // previous end must be before next start: equal and reversed windows are refused
    codesOf(
      windowDelta.copy(
        previousWindowId = WinYearId,
        previousWindowStartYear = 2024,
        previousWindowEndYear = 2024
      )
    ) should contain(ErrorCode.TimeWindow)
    codesOf(
      windowDelta.copy(
        previousWindowId = WinRangeId,
        previousWindowStartYear = 2024,
        previousWindowEndYear = 2025
      )
    ) should contain(ErrorCode.TimeWindow)
    codesOf(
      windowDelta.copy(
        previousWindowId = WinYearId,
        previousWindowStartYear = 2024,
        previousWindowEndYear = 2024,
        nextWindowId = WinPrevId,
        nextWindowStartYear = 2023,
        nextWindowEndYear = 2023
      )
    ) should contain(ErrorCode.TimeWindow)
    // adjacent range then yearly is fine
    codesOf(
      windowDelta.copy(
        previousWindowId = "range-2020-2023",
        previousWindowStartYear = 2020,
        previousWindowEndYear = 2023
      )
    ) shouldBe empty
    codesOf(windowDelta.copy(inclusionRule = " ")) should not be empty
  }

  test("WindowDelta: overlaps are Jaccard values, deltas finite, limitations required") {
    for (bad <- Seq(-0.1, 1.1, Double.NaN, Double.PositiveInfinity))
      withClue(bad) {
        codesOf(windowDelta.copy(communityOverlap = Some(bad))) should not be empty
        codesOf(windowDelta.copy(componentOverlap = Some(bad))) should not be empty
      }
    // the researcher is in both sets, so the overlap cannot be 0
    codesOf(windowDelta.copy(communityOverlap = Some(0.0))) should contain(ErrorCode.NumericRange)
    codesOf(windowDelta.copy(communityOverlap = Some(1.0))) shouldBe empty
    // sizes 4 and 5: overlap in [1/8, 4/5]
    codesOf(windowDelta.copy(componentOverlap = Some(0.9))) should contain(ErrorCode.Invariant)
    codesOf(windowDelta.copy(componentOverlap = Some(0.1))) should contain(ErrorCode.Invariant)
    codesOf(windowDelta.copy(componentOverlap = Some(0.125))) shouldBe empty
    codesOf(windowDelta.copy(componentOverlap = Some(0.8))) shouldBe empty
    codesOf(windowDelta.copy(componentSizePrevious = Some(0L))) should contain(
      ErrorCode.NumericRange
    )
    codesOf(windowDelta.copy(averageCoauthorsPerPaperDelta = Some(Double.NaN))) should not be empty
    codesOf(windowDelta.copy(participationCoefficientDelta = Some(1.5))) should contain(
      ErrorCode.NumericRange
    )
    codesOf(windowDelta.copy(participationCoefficientDelta = Some(-1.0))) shouldBe empty
    codesOf(windowDelta.copy(limitations = Vector.empty)) should contain(ErrorCode.Missing)
    codesOf(windowDelta.copy(limitations = Vector(" "))) should not be empty
    codesOf(windowDelta.copy(identityPolicyVersion = "")) should not be empty
    codesOf(windowDelta.copy(researcherId = "Josiah")) should contain(ErrorCode.MalformedId)
    codesOf(windowDelta.copy(schemaVersion = 2)) should not be empty
    codesOf(windowDelta.copy(provenance = null)) should contain(ErrorCode.Missing)
  }

  test("WindowPairSummary: means exist exactly when some researcher is in both windows") {
    windowPairSummary.pairKey shouldBe Right(PairKey)
    val none = windowPairSummary.copy(
      bothCount = 0L,
      meanDistinctCoauthorsDelta = None,
      meanAverageCoauthorsPerPaperDelta = None,
      meanMaxCoauthorsPerPaperDelta = None,
      meanParticipationCoefficientDelta = None,
      meanCrossCommunityDegreeDelta = None,
      meanComponentOverlap = None,
      meanCommunityOverlap = None
    )
    codesOf(none) shouldBe empty
    codesOf(none.copy(meanComponentOverlap = Some(0.5))) should contain(ErrorCode.Invariant)
    codesOf(windowPairSummary.copy(meanCommunityOverlap = None)) should contain(ErrorCode.Missing)
    codesOf(windowPairSummary.copy(bothCount = -1L)) should contain(ErrorCode.NumericRange)
    codesOf(windowPairSummary.copy(meanCommunityOverlap = Some(1.2))) should not be empty
    codesOf(windowPairSummary.copy(meanParticipationCoefficientDelta = Some(-2.0))) should contain(
      ErrorCode.NumericRange
    )
    codesOf(
      windowPairSummary.copy(previousWindowEndYear = 2024, previousWindowStartYear = 2024)
    ).nonEmpty shouldBe true
    codesOf(windowPairSummary.copy(limitations = Vector.empty)) should contain(ErrorCode.Missing)
  }

  test("enum wire names are frozen") {
    WindowKind.values.map(_.wire).toSeq shouldBe Seq("YEARLY_SNAPSHOT", "FIXED_RANGE")
    SummaryKind.values.map(_.wire).toSeq shouldBe
      Seq("RESEARCHER_PROFILE", "COMMUNITY", "COLLABORATION_PATH", "WORK", "TOPIC")
    LoadTarget.values.map(_.wire).toSeq shouldBe Seq("NEPTUNE", "DYNAMODB", "S3_VECTORS", "S3")
    SparkRunStatus.values.map(_.wire).toSeq shouldBe
      Seq("COMPLETED", "COMPLETED_WITH_INVARIANT_FAILURES")
    TableFormat.values.map(_.wire).toSeq shouldBe Seq("PARQUET", "JSONL")
    NeptuneLoadFormat.values.map(_.wire).toSeq shouldBe Seq("OPENCYPHER_CSV", "GREMLIN_CSV")
    DistanceMetric.values.map(_.wire).toSeq shouldBe Seq("COSINE", "EUCLIDEAN")
    OutputTable.values.map(_.wire).toSeq shouldBe Seq(
      "WORKS",
      "CANONICAL_RESEARCHERS",
      "AUTHORSHIPS",
      "VENUES",
      "INSTITUTIONS",
      "TOPICS",
      "NODES",
      "EDGES",
      "COAUTHOR_EDGES",
      "RESEARCHER_METRICS",
      "COMPONENTS",
      "COMPONENT_SUMMARIES",
      "COMMUNITY_MEMBERSHIPS",
      "COMMUNITY_SUMMARIES",
      "CROSS_COMMUNITY_EDGES",
      "BRIDGE_MEASURES",
      "K_CORE_SUMMARIES",
      "PATH_EVIDENCE",
      "PATH_LENGTH_ESTIMATES",
      "SEMANTIC_SUMMARIES",
      "TEMPORAL_DELTAS",
      "TEMPORAL_SUMMARIES"
    )
  }

  test("existing records are untouched: ResearcherMetrics keeps its fields and golden") {
    ujson.read(golden("ResearcherMetrics")).obj.keySet shouldBe Set(
      "schemaVersion",
      "researcherId",
      "windowStartYear",
      "windowEndYear",
      "graphPolicyVersion",
      "publicationCount",
      "distinctCoauthorCount",
      "totalCoauthorOccurrences",
      "averageCoauthorsPerPaper",
      "maximumCoauthorsOnOnePaper",
      "maximumTeamWorkIds",
      "weightedDegree",
      "componentId",
      "communityId",
      "bridge",
      "coreness",
      "provenance"
    )
  }

  test("a hex sanity check: every new hashed ID has 64 lowercase hex digits") {
    for (
      i <- Seq(
        selfAssignment.assignmentId,
        component.componentId,
        CommunityA,
        coauthorPath.pathId,
        semanticSummary.summaryId
      )
    )
      hex(i) should fullyMatch regex "[0-9a-f]{64}"
  }
}
