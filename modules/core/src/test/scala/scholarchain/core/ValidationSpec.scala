package scholarchain.core

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.core.ids.StableIds
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.core.validation.{ErrorCode, Validation, Validator}

/** Feature tests of the record validation rules (one record at a time). */
class ValidationSpec extends AnyFunSuite with Matchers {
  import Fixtures.*
  import TestSupport.*

  private def codesOf[A: Validator](a: A): Set[ErrorCode] = codes(Validation.validate(a))

  test("every fixture is valid") {
    Seq(
      codesOf(prov),
      codesOf(work),
      codesOf(mention1),
      codesOf(researcher),
      codesOf(authorship),
      codesOf(team),
      codesOf(pairCandidate),
      codesOf(edge),
      codesOf(metrics),
      codesOf(venue),
      codesOf(institution),
      codesOf(topic),
      codesOf(decision),
      codesOf(node),
      codesOf(graphEdge),
      codesOf(textEvidence),
      codesOf(pathEvidence),
      codesOf(bundle),
      codesOf(plan),
      codesOf(claim0),
      codesOf(claim1),
      codesOf(answer),
      codesOf(manifest)
    ).foreach(_ shouldBe empty)
  }

  // ---- Provenance ---------------------------------------------------------------------------

  test("provenance: empty fields, bad run IDs and duplicate sources are rejected") {
    codesOf(prov.copy(pipelineRunId = "")) should contain(ErrorCode.Blank)
    codesOf(prov.copy(pipelineRunId = "run-42")) should contain(ErrorCode.MalformedId)
    codesOf(prov.copy(transformationId = " ")) should contain(ErrorCode.Blank)
    codesOf(prov.copy(transformationVersion = "")) should contain(ErrorCode.Blank)
    codesOf(prov.copy(codeVersion = Some(""))) should contain(ErrorCode.Blank)
    codesOf(prov.copy(sources = Vector.empty)) should contain(ErrorCode.Missing)
    codesOf(prov.copy(sources = Vector(dblpSource, dblpSource))) should contain(ErrorCode.Invariant)
    codesOf(prov.copy(sources = Vector(dblpSource.copy(datasetVersion = "")))) should contain(
      ErrorCode.Blank
    )
    codesOf(prov.copy(sources = Vector(dblpSource.copy(recordId = "")))) should contain(
      ErrorCode.Blank
    )
    codesOf(prov.copy(sources = Vector(dblpSource.copy(datasetId = "DBLP!")))) should contain(
      ErrorCode.MalformedId
    )
    codesOf(prov.copy(codeVersion = None)) shouldBe empty
  }

  test("provenance: a null provenance inside a record is reported as MISSING") {
    codesOf(edge.copy(provenance = null)) shouldBe Set(ErrorCode.Missing)
    codesOf(answer.copy(provenance = null)) should contain(ErrorCode.Missing)
  }

  // ---- Confidence ranges ----------------------------------------------------------------------

  test("confidence values outside [0, 1], NaN and infinities are rejected; bounds are accepted") {
    val bad = Seq(-0.01, 1.0000001, Double.NaN, Double.PositiveInfinity, Double.NegativeInfinity)
    for (v <- bad) {
      withClue(s"value $v: ") {
        codesOf(researcher.copy(resolutionConfidence = v)) should contain(ErrorCode.ConfidenceRange)
        codesOf(authorship.copy(matchConfidence = v)) should contain(ErrorCode.ConfidenceRange)
        codesOf(textEvidence.copy(score = v)) should contain(ErrorCode.ConfidenceRange)
        codesOf(claim0.copy(confidence = Some(v))) should contain(ErrorCode.ConfidenceRange)
      }
    }
    for (v <- Seq(0.0, 1.0)) {
      codesOf(researcher.copy(resolutionConfidence = v)) shouldBe empty
      codesOf(claim0.copy(confidence = Some(v))) shouldBe empty
    }
  }

  test("confidence out of range in JSON is rejected on read") {
    val j = set(golden("MatchDecision"), "confidence", ujson.Num(1.5))
    Json.decode[MatchDecision](j).fold(_.codes, _ => Set.empty) should contain(
      ErrorCode.ConfidenceRange
    )
  }

  // ---- Time windows ---------------------------------------------------------------------------

  test("time windows with start year after end year are rejected") {
    codesOf(edge.copy(windowStartYear = 2026)) should contain(ErrorCode.TimeWindow)
    codesOf(metrics.copy(windowStartYear = 2026)) should contain(ErrorCode.TimeWindow)
    codesOf(edge.copy(firstCollaborationYear = 2025, lastCollaborationYear = 2024)) should contain(
      ErrorCode.TimeWindow
    )
    codesOf(plan.copy(constraints = plan.constraints.copy(yearFrom = Some(2026)))) should contain(
      ErrorCode.TimeWindow
    )
    StableIds
      .coauthorEdgeId(edge.pair.fold(fail(_), identity), 2026, 2025, "graph-v1")
      .isLeft shouldBe true
  }

  test("collaboration years must lie inside the edge window; a one-year window is valid") {
    codesOf(edge.copy(lastCollaborationYear = 2026)) should contain(ErrorCode.TimeWindow)
    val oneYear = CoauthorEdge.create(
      ResearcherA,
      ResearcherB,
      2024,
      2024,
      "graph-v1",
      1L,
      2024,
      2024,
      Vector(Work1),
      None,
      graphProv
    )
    codes(oneYear) shouldBe empty
  }

  test("time window in JSON: start after end is rejected on read") {
    val j = set(golden("CoauthorEdge"), "windowStartYear", ujson.Num(2030))
    Json.decode[CoauthorEdge](j).fold(_.codes, _ => Set.empty) should contain(ErrorCode.TimeWindow)
  }

  test("years outside [1000, 9999] are rejected") {
    codesOf(work.copy(year = Some(99999))) should contain(ErrorCode.TimeWindow)
    codesOf(team.copy(year = 999)) should contain(ErrorCode.TimeWindow)
  }

  // ---- Undirected pair ordering ------------------------------------------------------------

  test("pair ordering: swapped researcherA/researcherB is rejected in edges and candidates") {
    codesOf(edge.copy(researcherA = ResearcherB, researcherB = ResearcherA)) should contain(
      ErrorCode.PairOrder
    )
    codesOf(
      pairCandidate.copy(researcherA = ResearcherB, researcherB = ResearcherA)
    ) should contain(
      ErrorCode.PairOrder
    )
    val swapped = set(
      set(golden("CoauthorEdge"), "researcherA", ujson.Str(ResearcherB)),
      "researcherB",
      ujson.Str(ResearcherA)
    )
    Json.decode[CoauthorEdge](swapped).fold(_.codes, _ => Set.empty) should contain(
      ErrorCode.PairOrder
    )
  }

  test("pair ordering: self-pairs are rejected") {
    codesOf(edge.copy(researcherB = ResearcherA)) should contain(ErrorCode.PairOrder)
    codes(
      CoauthorPairCandidate.create(
        ResearcherA,
        ResearcherA,
        1,
        2,
        Work1,
        2024,
        2,
        "er-v1",
        graphProv
      )
    ) should contain(ErrorCode.PairOrder)
  }

  test("pair ordering: create() canonicalizes either argument order to one edge and one ID") {
    val ab = CoauthorEdge.create(
      ResearcherA,
      ResearcherB,
      2024,
      2025,
      "graph-v1",
      2L,
      2024,
      2025,
      Vector(Work1, Work2),
      None,
      graphProv
    )
    ab shouldBe Right(edge)
    pairCandidate.researcherA shouldBe ResearcherA
    pairCandidate.researcherB shouldBe ResearcherB
  }

  test("pair ordering: undirected graph edges need fromId < toId; directed ones keep direction") {
    codesOf(graphEdge.copy(fromId = ResearcherB, toId = ResearcherA)) should contain(
      ErrorCode.PairOrder
    )
    val viaCreate = GraphEdge.create(
      EdgeType.CoauthoredWith,
      ResearcherB,
      ResearcherA,
      "graph-v1",
      Vector(Work2, Work1),
      graphEdge.properties,
      graphProv
    )
    viaCreate shouldBe Right(graphEdge)
    val authored =
      GraphEdge.create(
        EdgeType.Authored,
        ResearcherA,
        Work1,
        "graph-v1",
        Vector(Work1),
        Map.empty,
        graphProv
      )
    codes(authored) shouldBe empty
    val backwards =
      GraphEdge.create(
        EdgeType.Authored,
        Work1,
        ResearcherA,
        "graph-v1",
        Vector(Work1),
        Map.empty,
        graphProv
      )
    codes(backwards) should contain(ErrorCode.MalformedId)
  }

  // ---- Malformed and mismatched IDs ---------------------------------------------------------

  test("malformed IDs inside records are rejected") {
    codesOf(work.copy(workId = "conf/example/CarberryE24")) should contain(ErrorCode.MalformedId)
    codesOf(researcher.copy(researcherId = "orcid:0000-0002-1825-0098")) should contain(
      ErrorCode.MalformedId
    )
    codesOf(edge.copy(researcherA = "Josiah Carberry")) should contain(ErrorCode.MalformedId)
    codesOf(authorship.copy(matchDecisionId = "md:nope")) should contain(ErrorCode.MalformedId)
    codesOf(claim0.copy(evidenceIds = Vector("ev:bad"))) should contain(ErrorCode.MalformedId)
    codesOf(node.copy(nodeType = NodeType.Work)) should contain(ErrorCode.MalformedId)
    codesOf(work.copy(doi = Some("10.5555/UPPER"))) should contain(ErrorCode.MalformedId)
    codesOf(venue.copy(issns = Vector("0317-8472"))) should contain(ErrorCode.MalformedId)
  }

  test("a stored derived ID that differs from the recomputed one is ID_MISMATCH") {
    val otherEdge = "cae:" + "0" * 64
    codesOf(edge.copy(edgeId = otherEdge)) shouldBe Set(ErrorCode.IdMismatch)
    codesOf(graphEdge.copy(supportingRecordIds = Vector(Work1))) should contain(
      ErrorCode.IdMismatch
    )
    codesOf(mention1.copy(position = 3)) should contain(ErrorCode.IdMismatch)
    codesOf(decision.copy(policyVersion = "er-v2")) shouldBe Set(ErrorCode.IdMismatch)
    codesOf(claim0.copy(ordinal = 5)) shouldBe Set(ErrorCode.IdMismatch)
    codesOf(textEvidence.copy(text = Some("different text"))) should contain(ErrorCode.IdMismatch)
    codesOf(bundle.copy(items = bundle.items.reverse)) shouldBe Set(ErrorCode.IdMismatch)
    codesOf(researcher.copy(orcid = None)) should contain(ErrorCode.IdMismatch)
    codesOf(work.copy(sourceRecordId = "conf/example/Other24")) should contain(ErrorCode.IdMismatch)
  }

  // ---- Metric definitions ---------------------------------------------------------------------

  test("researcher metrics: checkable invariants of the metric definitions") {
    codesOf(metrics.copy(distinctCoauthorCount = 3L)) should contain(ErrorCode.Invariant)
    codesOf(metrics.copy(maximumCoauthorsOnOnePaper = 2L)) should contain(ErrorCode.Invariant)
    codesOf(metrics.copy(averageCoauthorsPerPaper = 1.5)) should contain(ErrorCode.Invariant)
    codesOf(metrics.copy(totalCoauthorOccurrences = 3L, averageCoauthorsPerPaper = 1.5)) should
      contain(ErrorCode.Invariant)
    codesOf(metrics.copy(weightedDegree = 2.5)) should contain(ErrorCode.Invariant)
    codesOf(metrics.copy(publicationCount = -1L)) should contain(ErrorCode.NumericRange)
    codesOf(metrics.copy(coreness = Some(-1))) should contain(ErrorCode.NumericRange)
    codesOf(metrics.copy(maximumTeamWorkIds = Vector.empty)) should contain(ErrorCode.Invariant)
  }

  test("researcher metrics: a researcher with no works in the window is all zeros") {
    val none = metrics.copy(
      publicationCount = 0L,
      distinctCoauthorCount = 0L,
      totalCoauthorOccurrences = 0L,
      averageCoauthorsPerPaper = 0.0,
      maximumCoauthorsOnOnePaper = 0L,
      maximumTeamWorkIds = Vector.empty,
      weightedDegree = 0.0
    )
    codesOf(none) shouldBe empty
    ResearcherMetrics.expectedAverage(0L, 0L) shouldBe 0.0
    ResearcherMetrics.expectedAverage(7L, 2L) shouldBe 3.5
  }

  test("researcher metrics: distinct coauthors vs total occurrences on a worked example") {
    // Works: W1 {A, B, C}, W2 {A, B}. For A: 2 publications, distinct coauthors {B, C} = 2,
    // occurrences (3-1) + (2-1) = 3, average 1.5, max on one paper 2 (largest team has 3).
    val example = metrics.copy(
      publicationCount = 2L,
      distinctCoauthorCount = 2L,
      totalCoauthorOccurrences = 3L,
      averageCoauthorsPerPaper = 1.5,
      maximumCoauthorsOnOnePaper = 2L,
      maximumTeamWorkIds = Vector(Work1),
      weightedDegree = 3.0
    )
    codesOf(example) shouldBe empty
  }

  test(
    "publication team: teamSize equals distinct researchers; coauthors per author = teamSize - 1"
  ) {
    team.coauthorsPerAuthor shouldBe 1
    codesOf(team.copy(teamSize = 3)) should contain(ErrorCode.Invariant)
    codesOf(team.copy(researcherIds = Vector(ResearcherA, ResearcherA), teamSize = 2)) should
      contain(ErrorCode.Invariant)
    codesOf(team.copy(mentionCount = 1)) should contain(ErrorCode.Invariant)
    codesOf(team.copy(mentionCount = 3)) shouldBe empty
  }

  test(
    "coauthor edge: joint count >= 1, representative IDs sorted, stable pointer when truncated"
  ) {
    codesOf(edge.copy(jointPublicationCount = 0L)) should contain(ErrorCode.NumericRange)
    codesOf(edge.copy(representativeWorkIds = Vector(Work2, Work1))) should contain(
      ErrorCode.Invariant
    )
    val truncated = edge.copy(representativeWorkIds = Vector(Work1))
    codesOf(truncated) should contain(ErrorCode.Missing)
    codesOf(truncated.copy(supportingWorksRef = Some("s3://example-graph/edges/part-0"))) shouldBe
      empty
    codesOf(edge.copy(jointPublicationCount = 1L, representativeWorkIds = Vector(Work1))) should
      contain(ErrorCode.Invariant)
  }

  test("collaboration metric definitions are explicit and wire names are frozen") {
    CollaborationMetric.values.map(_.wire).toVector shouldBe Vector(
      "PUBLICATION_COUNT",
      "DISTINCT_COAUTHOR_COUNT",
      "TOTAL_COAUTHOR_OCCURRENCES",
      "WEIGHTED_DEGREE",
      "TEAM_SIZE",
      "AVERAGE_COAUTHORS_PER_PAPER",
      "MAXIMUM_COAUTHORS_ON_ONE_PAPER",
      "JOINT_PUBLICATION_COUNT",
      "BRIDGE_SCORE",
      "CORENESS"
    )
    CollaborationMetric.values.foreach(m => m.definition.trim.length should be > 30)
    CollaborationMetric.TotalCoauthorOccurrences.definition should include("(teamSize - 1)")
    CollaborationMetric.TeamSize.definition should include("teamSize - 1")
    CollaborationMetric.DistinctCoauthorCount.definition should include("distinct")
  }

  test("enum wire names are frozen") {
    SourceType.values.map(_.wire).toVector shouldBe Vector(
      "DBLP",
      "OPENALEX",
      "ORCID",
      "CROSSREF",
      "SEMANTIC_SCHOLAR",
      "ARXIV",
      "S2ORC",
      "OPENCITATIONS",
      "PAPERS_WITH_CODE",
      "SCHOLARCHAIN_QUERY"
    )
    MatchOutcome.values.map(_.wire).toVector shouldBe
      Vector("ACCEPTED", "REJECTED", "UNRESOLVED", "CONFLICT")
    VerificationStatus.values.map(_.wire).toVector shouldBe Vector(
      "VERIFIED",
      "PARTIALLY_SUPPORTED",
      "UNSUPPORTED",
      "CONTRADICTED",
      "NOT_CHECKED"
    )
    QueryOperation.values.map(_.wire).toVector shouldBe Vector(
      "COAUTHOR_BREADTH",
      "MAX_TEAM_SIZE",
      "DIRECT_COLLABORATION",
      "SHORTEST_PATH",
      "COMPONENTS",
      "COMMUNITIES",
      "BRIDGE_RESEARCHERS",
      "TEMPORAL_CHANGE",
      "TOPICS",
      "INSTITUTIONS",
      "EVIDENCE_LOOKUP"
    )
    EvidenceType.values.map(_.wire).toVector shouldBe Vector(
      "TEXT_CHUNK",
      "RESEARCHER_PROFILE",
      "WORK_METADATA",
      "COAUTHOR_EDGE",
      "GRAPH_PATH",
      "METRIC",
      "COMMUNITY_SUMMARY",
      "MATCH_DECISION"
    )
    NodeType.values.map(_.wire).toVector shouldBe Vector(
      "Researcher",
      "AuthorMention",
      "Work",
      "Venue",
      "Institution",
      "Topic",
      "TextChunk",
      "DatasetSnapshot"
    )
    EdgeType.values.map(_.wire).toVector shouldBe Vector(
      "AUTHORED",
      "RESOLVES_TO",
      "COAUTHORED_WITH",
      "PUBLISHED_IN",
      "AFFILIATED_WITH",
      "HAS_TOPIC",
      "DERIVED_FROM",
      "SUPPORTED_BY"
    )
    EdgeType.values.filter(_.undirected).toVector shouldBe Vector(EdgeType.CoauthoredWith)
  }

  // ---- Work records -------------------------------------------------------------------------

  test("work record: author positions must be exactly 1..n and reference this work") {
    codesOf(work.copy(authors = Vector(mention2, mention1))) should contain(ErrorCode.Invariant)
    codesOf(work.copy(authors = Vector(mention1))) shouldBe empty
    val foreign = Fixtures.ok(
      AuthorMention.create(Work2, 2, "Ada Example", "ada example", None, None, Vector.empty, prov)
    )
    codesOf(work.copy(authors = Vector(mention1, foreign))) should contain(ErrorCode.Invariant)
  }

  // ---- Match decisions ----------------------------------------------------------------------

  private def decide(
      target: Option[String],
      outcome: MatchOutcome,
      method: MatchMethod = MatchMethod.Probabilistic,
      model: Option[String] = None,
      prompt: Option[String] = None,
      decidedAt: String = "2026-11-04T12:00:00Z",
      runId: String = RunId
  ) =
    MatchDecision.create(
      LinkKind.MentionToResearcher,
      mention2.mentionId,
      target,
      Vector.empty,
      method,
      Map("nameSimilarity" -> 0.7),
      Vector("name-block"),
      model,
      prompt,
      0.5,
      outcome,
      Vector("INSUFFICIENT_EVIDENCE"),
      decidedAt,
      runId,
      "er-v1",
      prov
    )

  test("match decision: UNRESOLVED abstention needs no target; ACCEPTED and REJECTED do") {
    codes(decide(None, MatchOutcome.Unresolved)) shouldBe empty
    codes(decide(None, MatchOutcome.Accepted)) should contain(ErrorCode.Missing)
    codes(decide(None, MatchOutcome.Rejected)) should contain(ErrorCode.Missing)
    codes(decide(None, MatchOutcome.Conflict)) should contain(ErrorCode.Missing)
    codes(decide(Some(ResearcherB), MatchOutcome.Rejected)) shouldBe empty
  }

  test("match decision: LLM adjudication must record model and prompt versions") {
    codes(decide(Some(ResearcherB), MatchOutcome.Accepted, MatchMethod.LlmAdjudication)) should
      contain(ErrorCode.Missing)
    codes(
      decide(
        Some(ResearcherB),
        MatchOutcome.Accepted,
        MatchMethod.LlmAdjudication,
        Some("test-model-1"),
        Some("adjudication-prompt-v1")
      )
    ) shouldBe empty
  }

  test("match decision: timestamp format, run ID consistency, ID independent of timestamp") {
    codes(decide(None, MatchOutcome.Unresolved, decidedAt = "2026-11-04 12:00")) should contain(
      ErrorCode.Invariant
    )
    val other = "run-0f8fad5b-d9cb-469f-a165-70867728950e"
    codes(decide(None, MatchOutcome.Unresolved, runId = other)) should contain(ErrorCode.Invariant)
    val t1 = decide(None, MatchOutcome.Unresolved).map(_.decisionId)
    val t2 =
      decide(None, MatchOutcome.Unresolved, decidedAt = "2027-01-01T00:00:00Z").map(_.decisionId)
    t1 shouldBe t2
    codesOf(decision.copy(reasonCodes = Vector("orcid_exact"))) should contain(
      ErrorCode.MalformedId
    )
    codesOf(decision.copy(reasonCodes = Vector.empty)) should contain(ErrorCode.Missing)
    codesOf(decision.copy(features = Map("x" -> Double.NaN))) should contain(ErrorCode.NumericRange)
  }

  // ---- Evidence, claims and answers ---------------------------------------------------------

  test("evidence: graph paths must start at the anchor and hash to contentHash") {
    codesOf(pathEvidence.copy(graphPath = Some(path.reverse))) should contain(ErrorCode.Invariant)
    codesOf(pathEvidence.copy(graphPath = None)) should contain(ErrorCode.Missing)
    codesOf(pathEvidence.copy(graphPath = Some(Vector(ResearcherA)))) should contain(
      ErrorCode.Invariant
    )
    codesOf(pathEvidence.copy(graphPath = Some(Vector(ResearcherA, "not-a-node")))) should contain(
      ErrorCode.MalformedId
    )
    codesOf(textEvidence.copy(text = None)) should contain(ErrorCode.Missing)
  }

  test("claims: supported statuses cite evidence; non-VERIFIED claims state uncertainty") {
    codesOf(claim0.copy(evidenceIds = Vector.empty)) should contain(ErrorCode.Missing)
    codesOf(claim1.copy(uncertainty = None)) should contain(ErrorCode.Missing)
    val unsupported = AnswerClaim.create(
      QueryId,
      0,
      "No evidence was found for a 2023 collaboration.",
      Vector.empty,
      VerificationStatus.Unsupported,
      None,
      Some("No retrieved evidence mentions 2023."),
      answerProv
    )
    codes(unsupported) shouldBe empty
  }

  test("answers: claim order, cited evidence and overall uncertainty are enforced") {
    codesOf(answer.copy(claims = answer.claims.reverse)) should contain(ErrorCode.Invariant)
    codesOf(answer.copy(evidenceIds = Vector(textEvidence.evidenceId))) should contain(
      ErrorCode.Invariant
    )
    codesOf(answer.copy(uncertainty = None)) should contain(ErrorCode.Missing)
    codesOf(answer.copy(claims = Vector(claim0), uncertainty = None)) shouldBe empty
    codesOf(answer.copy(evidenceBundleId = "evb:short")) should contain(ErrorCode.MalformedId)
  }

  test("graph edges: COAUTHORED_WITH requires its collaboration properties") {
    // an ID computed before windows were part of it (v1 formula) is rejected
    codesOf(
      graphEdge.copy(
        edgeId = "ge:54a7a5df6d7b2e9063ac60ab08be89946a513189244af3c1267e6ba8f6374542"
      )
    ) should contain(ErrorCode.IdMismatch)
    // the window properties are required and decide the ID
    codesOf(graphEdge.copy(properties = graphEdge.properties - "windowStartYear")) should
      contain(ErrorCode.Missing)
    codesOf(graphEdge.copy(properties = graphEdge.properties - "windowEndYear")) should
      contain(ErrorCode.Missing)
    codesOf(
      graphEdge.copy(properties = graphEdge.properties.updated("windowEndYear", "2030"))
    ) should
      contain(ErrorCode.IdMismatch)
    codesOf(
      graphEdge.copy(properties = graphEdge.properties.updated("windowStartYear", "x"))
    ) should
      contain(ErrorCode.Invariant)
    codesOf(
      graphEdge.copy(properties = graphEdge.properties.updated("windowStartYear", "2026"))
    ) should
      contain(ErrorCode.TimeWindow)
    codesOf(
      graphEdge.copy(properties = graphEdge.properties.updated("windowEndYear", "2024"))
    ) should
      contain(ErrorCode.TimeWindow)
    codesOf(graphEdge.copy(properties = Map.empty)) should contain(ErrorCode.Missing)
    codesOf(
      graphEdge.copy(properties = graphEdge.properties.updated("jointPublicationCount", "0"))
    ) should
      contain(ErrorCode.NumericRange)
  }

  test("run manifest: tampered reproducibility key and self-parent are rejected") {
    codesOf(manifest.copy(reproducibilityKey = "sha256:" + "0" * 64)) shouldBe Set(
      ErrorCode.IdMismatch
    )
    codesOf(manifest.copy(parentRunIds = Vector(RunId))) should contain(ErrorCode.Invariant)
    codesOf(manifest.copy(inputSnapshots = Vector.empty)) should contain(ErrorCode.Missing)
  }

  test("validation reports every violation, not only the first") {
    val bad = researcher.copy(resolutionConfidence = 2.0, displayName = "", mentionCount = 0L)
    codesOf(bad) shouldBe Set(ErrorCode.ConfidenceRange, ErrorCode.Blank, ErrorCode.NumericRange)
    Validation.validate(bad).left.map(_.errors.size) shouldBe Left(3)
  }
}
