package scholarchain.core

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.core.json.Utf8Order
import scholarchain.core.model.{CollaborationMetric, QueryOperation, WindowPresence}
import scholarchain.core.ports.*

/**
 * Module contract tests for the Phase 9 graph query additions: the eight runtime GraphQueryName
 * cases, their parameter constraints and row bounds, the typed parameter and row records, and the
 * operation-to-query allowlist. The Phase 7 queries must behave exactly as before.
 */
class RuntimeGraphQuerySpec extends AnyFunSuite with Matchers {
  import Fixtures.*

  private val Prev = "yearly-2023"
  private val Next = "yearly-2024"
  private val Edge1 = edge.edgeId

  private val runtime = Vector(
    GraphQueryName.RankResearchersByMetric,
    GraphQueryName.CommunityMembers,
    GraphQueryName.CommunitySummaryById,
    GraphQueryName.CrossCommunityEdgesOfCommunity,
    GraphQueryName.BridgeRanking,
    GraphQueryName.ComponentOfResearcher,
    GraphQueryName.ComponentSummaryByWindow,
    GraphQueryName.TemporalMetricComparison
  )

  private def result(q: GraphQueryName, rows: Vector[GraphRow]) = GraphResult(q, rows, false)

  // ---- Declarations ------------------------------------------------------------------------------

  test("the eight runtime queries have stable wire names and are the only runtime queries") {
    runtime.map(_.wire) shouldBe Vector(
      "RANK_RESEARCHERS_BY_METRIC",
      "COMMUNITY_MEMBERS",
      "COMMUNITY_SUMMARY_BY_ID",
      "CROSS_COMMUNITY_EDGES_OF_COMMUNITY",
      "BRIDGE_RANKING",
      "COMPONENT_OF_RESEARCHER",
      "COMPONENT_SUMMARY_BY_WINDOW",
      "TEMPORAL_METRIC_COMPARISON"
    )
    GraphQueryName.values.filter(_.isRuntimeQuery).toVector shouldBe runtime
    GraphQueryName.values.length shouldBe 16
  }

  test("every runtime parameter is constrained, and every runtime query declares its columns") {
    for (q <- runtime) withClue(q.wire) {
      q.maxRows shouldBe GraphQueryName.RuntimeMaxRows
      q.parameters.foreach(p =>
        (p.idKind.isDefined || p.allowedText.nonEmpty || p.integralRange.isDefined) shouldBe true
      )
      val cols = GraphQueries.columns(q)
      cols should not be empty
      cols.map(_.name).distinct.size shouldBe cols.size
      cols.exists(c => c.name == "sourceRunId" && c.required) shouldBe true
    }
  }

  test(
    "the Phase 7 queries are unchanged: no constraints, the old row bound, no declared columns"
  ) {
    for (q <- GraphQueryName.values.filterNot(_.isRuntimeQuery)) withClue(q.wire) {
      q.maxRows shouldBe GraphRead.MaxLimit
      q.parameters.forall(p =>
        p.idKind.isEmpty && p.allowedText.isEmpty && p.integralRange.isEmpty
      ) shouldBe true
      GraphQueries.columns(q) shouldBe empty
    }
    GraphRead
      .of(GraphQueryName.NodeById, Map("nodeId" -> GraphValue.Text("anything")), GraphRead.MaxLimit)
      .isRight shouldBe true
  }

  test("the ranking allowlist holds the per-researcher metrics only") {
    RankingMetrics.all.map(_.wire).toSet shouldBe Set(
      "PUBLICATION_COUNT",
      "DISTINCT_COAUTHOR_COUNT",
      "TOTAL_COAUTHOR_OCCURRENCES",
      "WEIGHTED_DEGREE",
      "AVERAGE_COAUTHORS_PER_PAPER",
      "MAXIMUM_COAUTHORS_ON_ONE_PAPER",
      "CORENESS"
    )
    RankingMetrics.isRankable(CollaborationMetric.TeamSize) shouldBe false
    RankingMetrics.isRankable(CollaborationMetric.BridgeScore) shouldBe false
    BridgeRankingMeasure.values.map(_.wire).toVector shouldBe Vector(
      "PARTICIPATION_COEFFICIENT",
      "CROSS_COMMUNITY_DEGREE",
      "DISTINCT_COMMUNITIES_CONNECTED",
      "APPROXIMATE_BETWEENNESS"
    )
  }

  // ---- Reads -------------------------------------------------------------------------------------

  test("a runtime read refuses a value outside its allowlist or identifier shape") {
    def rank(metric: String, window: String = WinRangeId, limit: Int = 10) =
      GraphRead.of(
        GraphQueryName.RankResearchersByMetric,
        Map("windowId" -> GraphValue.Text(window), "metric" -> GraphValue.Text(metric)),
        limit
      )
    rank("DISTINCT_COAUTHOR_COUNT").isRight shouldBe true
    rank("TEAM_SIZE").left.map(_.contains("metric must be one of")) shouldBe Left(true)
    rank("n.name ORDER BY n.secret").isLeft shouldBe true
    rank("DISTINCT_COAUTHOR_COUNT", window = "2024").left.map(_.contains("time window ID")) shouldBe
      Left(true)
    rank("DISTINCT_COAUTHOR_COUNT", limit = GraphQueryName.RuntimeMaxRows + 1).isLeft shouldBe true
    rank("DISTINCT_COAUTHOR_COUNT", limit = GraphQueryName.RuntimeMaxRows).isRight shouldBe true

    GraphRead
      .of(
        GraphQueryName.CommunityMembers,
        Map(
          "communityId" -> GraphValue.Text("cm:x' OR 1=1 //"),
          "windowId" -> GraphValue.Text(WinRangeId)
        ),
        10
      )
      .left
      .map(_.contains("community ID")) shouldBe Left(true)
    GraphRead
      .of(
        GraphQueryName.ComponentOfResearcher,
        Map("researcherId" -> GraphValue.Text("Josiah"), "windowId" -> GraphValue.Text(WinRangeId)),
        1
      )
      .isLeft shouldBe true
    GraphRead
      .of(
        GraphQueryName.BridgeRanking,
        Map("windowId" -> GraphValue.Text(WinRangeId), "measure" -> GraphValue.Text("DEGREE")),
        5
      )
      .isLeft shouldBe true
  }

  test("a temporal comparison needs a previous window that ends before the next one starts") {
    TemporalComparisonQuery(ResearcherA, Prev, Next).read.isRight shouldBe true
    TemporalComparisonQuery(ResearcherA, Next, Prev).read.isLeft shouldBe true
    TemporalComparisonQuery(ResearcherA, Next, Next).read.isLeft shouldBe true
    TemporalComparisonQuery(ResearcherA, "range-2020-2024", Next).read.isLeft shouldBe true
    TemporalComparisonQuery(ResearcherA, "range-2020-2023", Next).read.isRight shouldBe true
    GraphQueries.pairKey(TemporalComparisonQuery(ResearcherA, Prev, Next)) shouldBe
      Right("yearly-2023_yearly-2024")
  }

  test("every typed query builds a read with exactly its declared parameters") {
    val queries: Vector[TypedGraphQuery[?]] = Vector(
      RankResearchersQuery(WinRangeId, CollaborationMetric.DistinctCoauthorCount, 20),
      CommunityMembersQuery(CommunityA, WinRangeId, 50),
      CommunitySummaryQuery(CommunityA, WinRangeId),
      CrossCommunityEdgesQuery(CommunityA, WinRangeId, 20),
      BridgeRankingQuery(WinRangeId, BridgeRankingMeasure.ParticipationCoefficient, 20),
      ComponentOfResearcherQuery(ResearcherA, WinRangeId),
      ComponentSummaryQuery(WinRangeId),
      TemporalComparisonQuery(ResearcherA, Prev, Next)
    )
    queries.map(_.query) shouldBe runtime
    for (q <- queries) withClue(q.query.wire) {
      val read = q.read.fold(e => fail(e), identity)
      read.parameters.keySet shouldBe q.query.parameterNames.toSet
      read.limit shouldBe q.limit
    }
    RankResearchersQuery(WinRangeId, CollaborationMetric.TeamSize, 20).read.isLeft shouldBe true
    RankResearchersQuery(WinRangeId, null, 20).read.isLeft shouldBe true
  }

  // ---- Typed rows --------------------------------------------------------------------------------

  private val rankRows = Vector(
    RankedResearcherRow(
      ResearcherB,
      CollaborationMetric.DistinctCoauthorCount,
      3.0,
      WinRangeId,
      GraphPolicy,
      RunId
    ),
    RankedResearcherRow(
      ResearcherA,
      CollaborationMetric.DistinctCoauthorCount,
      1.0,
      WinRangeId,
      GraphPolicy,
      RunId
    ),
    RankedResearcherRow(
      ResearcherC,
      CollaborationMetric.DistinctCoauthorCount,
      1.0,
      WinRangeId,
      GraphPolicy,
      RunId
    )
  ).sortWith((x, y) =>
    x.value > y.value || (x.value == y.value && Utf8Order.lt(x.researcherId, y.researcherId))
  )

  test("ranking rows round-trip, and decode refuses another window, metric or order") {
    val q = RankResearchersQuery(WinRangeId, CollaborationMetric.DistinctCoauthorCount, 10)
    q.decode(result(q.query, rankRows.map(_.toRow))) shouldBe Right(rankRows)
    q.decode(result(q.query, rankRows.reverse.map(_.toRow)))
      .left
      .map(_.contains("out of order")) shouldBe
      Left(true)
    q.decode(result(q.query, Vector(rankRows.head.copy(windowId = WinYearId).toRow)))
      .isLeft shouldBe
      true
    q.decode(
      result(
        q.query,
        Vector(rankRows.head.copy(metric = CollaborationMetric.PublicationCount).toRow)
      )
    ).isLeft shouldBe true
    q.decode(result(GraphQueryName.BridgeRanking, Vector.empty)).isLeft shouldBe true
    RankResearchersQuery(WinRangeId, CollaborationMetric.DistinctCoauthorCount, 2)
      .decode(result(q.query, rankRows.map(_.toRow)))
      .left
      .map(_.contains("limit")) shouldBe Left(true)
    q.decode(GraphResult(q.query, rankRows.map(_.toRow), truncated = true)) shouldBe Right(rankRows)
  }

  test("a row with a missing column, a wrong kind, or an invalid value is refused") {
    val good = rankRows.head.toRow
    RankedResearcherRow
      .fromRow(GraphRow(good.values - "sourceRunId"))
      .left
      .map(
        _.contains("sourceRunId")
      ) shouldBe Left(true)
    RankedResearcherRow
      .fromRow(GraphRow(good.values.updated("value", GraphValue.Text("3"))))
      .isLeft shouldBe true
    RankedResearcherRow
      .fromRow(GraphRow(good.values.updated("value", GraphValue.Integral(3L))))
      .map(_.value) shouldBe Right(3.0)
    RankedResearcherRow
      .fromRow(GraphRow(good.values.updated("metric", GraphValue.Text("TEAM_SIZE"))))
      .isLeft shouldBe true
    RankedResearcherRow
      .fromRow(GraphRow(good.values.updated("sourceRunId", GraphValue.Text("not-a-run"))))
      .isLeft shouldBe true
    RankedResearcherRow
      .fromRow(GraphRow(good.values.updated("value", GraphValue.Decimal(-1.0))))
      .isLeft shouldBe true
    RankedResearcherRow.fromRow(GraphRow(null)).isLeft shouldBe true
  }

  test("community member and summary rows round-trip and answer only their community") {
    val members = Vector(ResearcherA, ResearcherB)
      .sorted(using Utf8Order.ordering)
      .map(r => CommunityMemberRow(r, CommunityA, WinRangeId, "label-propagation", "1.0.0", RunId))
    val mq = CommunityMembersQuery(CommunityA, WinRangeId, 10)
    mq.decode(result(mq.query, members.map(_.toRow))) shouldBe Right(members)
    mq.decode(result(mq.query, members.reverse.map(_.toRow))).isLeft shouldBe true
    mq.decode(result(mq.query, Vector(members.head.copy(communityId = CommunityB).toRow)))
      .isLeft shouldBe
      true

    val s = CommunitySummaryRow(
      communitySummary.communityId,
      WinRangeId,
      2L,
      ResearcherA,
      1L,
      2L,
      1L,
      1L,
      "label-propagation",
      "1.0.0",
      GraphPolicy,
      RunId
    )
    val sq = CommunitySummaryQuery(communitySummary.communityId, WinRangeId)
    sq.decode(result(sq.query, Vector(s.toRow))) shouldBe Right(Vector(s))
    sq.decode(result(sq.query, Vector.empty)) shouldBe Right(Vector.empty)
    CommunitySummaryRow.fromRow(s.copy(internalEdgeCount = 2L).toRow).isLeft shouldBe true
    CommunitySummaryRow.fromRow(s.copy(size = 0L).toRow).isLeft shouldBe true
  }

  test("cross-community tie rows carry representative edges and are ordered by weight") {
    val t1 =
      CrossCommunityTieRow(CommunityA, CommunityB, WinRangeId, 2L, 5L, 1L, 2L, Vector(Edge1), RunId)
    t1.toRow.text("representativeCoauthorEdgeIds") shouldBe Some(Edge1)
    val q = CrossCommunityEdgesQuery(CommunityA, WinRangeId, 10)
    q.decode(result(q.query, Vector(t1.toRow))) shouldBe Right(Vector(t1))
    CrossCommunityTieRow
      .fromRow(t1.copy(neighbourCommunityId = CommunityA).toRow)
      .isLeft shouldBe true
    CrossCommunityTieRow.fromRow(t1.copy(totalJointPublications = 1L).toRow).isLeft shouldBe true
    CrossCommunityTieRow
      .fromRow(t1.copy(representativeCoauthorEdgeIds = Vector.empty).toRow)
      .isLeft shouldBe
      true
    CrossCommunityTieRow
      .fromRow(t1.copy(representativeCoauthorEdgeIds = Vector("ge:x")).toRow)
      .isLeft shouldBe
      true
  }

  test("bridge rows carry degree next to the measure, and the value must match its column") {
    val b = BridgeRankingRow(
      ResearcherA,
      CommunityA,
      WinRangeId,
      BridgeRankingMeasure.ParticipationCoefficient,
      0.5,
      4L,
      2L,
      1L,
      0.5,
      "bridge",
      "1.0.0",
      RunId
    )
    val q = BridgeRankingQuery(WinRangeId, BridgeRankingMeasure.ParticipationCoefficient, 10)
    q.decode(result(q.query, Vector(b.toRow))) shouldBe Right(Vector(b))
    BridgeRankingRow.fromRow(b.copy(value = 0.9).toRow).isLeft shouldBe true
    BridgeRankingRow.fromRow(b.copy(crossCommunityDegree = 5L).toRow).isLeft shouldBe true
    val betweenness = b.copy(measure = BridgeRankingMeasure.ApproximateBetweenness, value = 12.5)
    BridgeRankingRow.fromRow(betweenness.toRow) shouldBe Right(betweenness)
    q.decode(result(q.query, Vector(betweenness.toRow))).isLeft shouldBe true
  }

  test("component rows round-trip; a summary may omit the largest component of an empty window") {
    val c =
      ComponentRow(component.componentId, ResearcherA, WinRangeId, 2L, 1L, true, GraphPolicy, RunId)
    val cq = ComponentOfResearcherQuery(ResearcherA, WinRangeId)
    cq.decode(result(cq.query, Vector(c.toRow))) shouldBe Right(Vector(c))
    ComponentRow.fromRow(c.copy(edgeCount = 0L).toRow).isLeft shouldBe true

    val s = ComponentSummaryRow(
      WinRangeId,
      4L,
      2L,
      Some(component.componentId),
      2L,
      0.5,
      0L,
      GraphPolicy,
      RunId
    )
    val sq = ComponentSummaryQuery(WinRangeId)
    sq.decode(result(sq.query, Vector(s.toRow))) shouldBe Right(Vector(s))
    val empty = ComponentSummaryRow(WinRangeId, 0L, 0L, None, 0L, 0.0, 0L, GraphPolicy, RunId)
    empty.toRow.values.contains("largestComponentId") shouldBe false
    ComponentSummaryRow.fromRow(empty.toRow) shouldBe Right(empty)
    ComponentSummaryRow.fromRow(s.copy(largestComponentId = None).toRow).isLeft shouldBe true
    ComponentSummaryRow.fromRow(s.copy(largestComponentFraction = 0.7).toRow).isLeft shouldBe true
  }

  test("temporal rows hold deltas exactly when the researcher is in both windows") {
    val both = TemporalComparisonRow(
      ResearcherA,
      Prev,
      Next,
      WindowPresence.Both,
      Some(1L),
      Some(0.5),
      Some(0L),
      Some(0.1),
      Some(1L),
      Some(2L),
      Some(3L),
      "year-in-closed-range-undated-excluded-v1",
      RunId
    )
    val q = TemporalComparisonQuery(ResearcherA, Prev, Next)
    q.decode(result(q.query, Vector(both.toRow))) shouldBe Right(Vector(both))
    val arrival = TemporalComparisonRow(
      ResearcherA,
      Prev,
      Next,
      WindowPresence.NextOnly,
      None,
      None,
      None,
      None,
      None,
      None,
      Some(3L),
      "year-in-closed-range-undated-excluded-v1",
      RunId
    )
    TemporalComparisonRow.fromRow(arrival.toRow) shouldBe Right(arrival)
    TemporalComparisonRow
      .fromRow(arrival.copy(distinctCoauthorsDelta = Some(1L)).toRow)
      .isLeft shouldBe
      true
    TemporalComparisonRow
      .fromRow(both.copy(componentSizePrevious = None).toRow)
      .isLeft shouldBe true
    TemporalComparisonRow
      .fromRow(both.copy(participationCoefficientDelta = Some(1.5)).toRow)
      .isLeft shouldBe
      true
    TemporalComparisonRow
      .fromRow(both.copy(previousWindowId = Next, nextWindowId = Prev).toRow)
      .isLeft shouldBe
      true
    q.decode(result(q.query, Vector(both.copy(nextWindowId = "yearly-2025").toRow)))
      .isLeft shouldBe true
  }

  test("graph rows read decimals (widening integrals) and flags") {
    val row = GraphRow(
      Map(
        "d" -> GraphValue.Decimal(0.5),
        "i" -> GraphValue.Integral(2L),
        "f" -> GraphValue.Flag(true),
        "t" -> GraphValue.Text("x")
      )
    )
    row.decimal("d") shouldBe Some(0.5)
    row.decimal("i") shouldBe Some(2.0)
    row.decimal("t") shouldBe None
    row.flag("f") shouldBe Some(true)
    row.flag("i") shouldBe None
  }

  // ---- Allowlist ---------------------------------------------------------------------------------

  test("each plan operation maps to a reviewed set of queries; every runtime query is reachable") {
    for (op <- QueryOperation.values) withClue(op.wire) {
      GraphQueries.allowedFor(op) should contain(GraphQueryName.ResearcherById)
      GraphQueries.allowedFor(op).distinct shouldBe GraphQueries.allowedFor(op)
    }
    for (q <- runtime) withClue(q.wire) {
      QueryOperation.values.exists(op => GraphQueries.allowedFor(op).contains(q)) shouldBe true
    }
    GraphQueries.isAllowed(
      GraphQueryName.RankResearchersByMetric,
      Vector(QueryOperation.CoauthorBreadth)
    ) shouldBe true
    GraphQueries.isAllowed(
      GraphQueryName.RankResearchersByMetric,
      Vector(QueryOperation.ShortestPath)
    ) shouldBe false
    GraphQueries.isAllowed(GraphQueryName.BridgeRanking, Vector.empty) shouldBe false
    GraphQueries.allowedFor(QueryOperation.BridgeResearchers) should contain(
      GraphQueryName.BridgeRanking
    )
    GraphQueries.allowedFor(QueryOperation.TemporalChange) should contain(
      GraphQueryName.TemporalMetricComparison
    )
  }
}
