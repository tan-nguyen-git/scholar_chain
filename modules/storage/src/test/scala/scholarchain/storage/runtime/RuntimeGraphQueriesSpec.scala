package scholarchain.storage.runtime

import org.scalatest.freespec.AnyFreeSpec
import org.scalatest.matchers.should.Matchers
import scholarchain.core.Fixtures
import scholarchain.core.json.Utf8Order
import scholarchain.core.model.{CollaborationMetric, NodeType, WindowPresence}
import scholarchain.core.ports.*
import scholarchain.storage.fakes.FakeNeptunedataClient
import scholarchain.storage.neptune.{NeptuneGraphModel, NeptuneGraphStore, NeptuneStatements}

/**
 * The eight Phase 9 runtime graph queries: the in-memory read model over the export tables, the
 * Neptune statement templates, the Neptune adapter over the local fake, and the local graph store.
 * Every expected value is read off the hand-checkable [[KnownGraph]].
 */
final class RuntimeGraphQueriesSpec extends AnyFreeSpec with Matchers {
  import KnownGraph.*

  private val model = KnownGraph.model
  private val byId = Utf8Order.ordering

  private def run[R](store: GraphStorePort, q: TypedGraphQuery[R]): (Vector[R], Boolean) = {
    val read = q.read.fold(e => fail(e), identity)
    val result = store.read(read).fold(e => fail(e.render), identity)
    q.decode(result).fold(e => fail(e), identity) -> result.truncated
  }

  private def local: GraphStorePort = new LocalAnalyticsGraphStore("scholarchain-graph", model)

  private def neptune(): (FakeNeptunedataClient, NeptuneGraphStore) = {
    val client = new FakeNeptunedataClient
    client.analytics = Some(model)
    client -> new NeptuneGraphStore("scholarchain-graph", client, Fixtures.LoadRunId)
  }

  // ---- the read model, query by query --------------------------------------------------------

  "a metric ranking is the stored value, highest first, ties by the smaller researcher ID" in {
    val (rows, truncated) =
      run(local, RankResearchersQuery(Window, CollaborationMetric.DistinctCoauthorCount, 10))
    truncated shouldBe false
    rows.map(_.researcherId) shouldBe
      Vector(R3) ++ Vector(R1, R2, R4).sorted(using byId) ++ Vector(R5)
    rows.map(_.value) shouldBe Vector(3.0, 2.0, 2.0, 2.0, 1.0)
    rows.foreach { r =>
      r.metric shouldBe CollaborationMetric.DistinctCoauthorCount
      r.windowId shouldBe Window
      r.graphPolicyVersion shouldBe GraphPolicy
      r.sourceRunId shouldBe Prov.pipelineRunId
    }
  }

  "every rankable metric is served, and coreness ranks the stored coreness" in {
    RankingMetrics.all.foreach { metric =>
      withClue(metric.wire) {
        run(local, RankResearchersQuery(Window, metric, 10))._1.size shouldBe 5
      }
    }
    run(local, RankResearchersQuery(Window, CollaborationMetric.Coreness, 10))._1
      .map(r => r.researcherId -> r.value)
      .toMap shouldBe All.map(r => r -> coreness(r).toDouble).toMap
  }

  "a ranking bounded below the population is truncated, and says so" in {
    val (rows, truncated) =
      run(local, RankResearchersQuery(Window, CollaborationMetric.PublicationCount, 2))
    rows.map(_.researcherId).head shouldBe R3
    rows.size shouldBe 2
    truncated shouldBe true
    run(local, RankResearchersQuery(Window, CollaborationMetric.PublicationCount, 5))._2 shouldBe
      false
  }

  "a window the export does not hold gives no rows, never a guess" in {
    run(
      local,
      RankResearchersQuery(Fixtures.WinYearId, CollaborationMetric.PublicationCount, 10)
    )._1 shouldBe empty
    run(local, ComponentSummaryQuery(Fixtures.WinYearId))._1 shouldBe empty
  }

  "community members are the membership rows, ordered by researcher ID" in {
    val (rows, _) = run(local, CommunityMembersQuery(C1, Window, 10))
    rows.map(_.researcherId) shouldBe C1Members.sorted(using byId)
    rows.foreach(_.algorithm shouldBe Fixtures.labelPropagation.algorithm)
    run(local, CommunityMembersQuery(C2, Window, 10))._1.map(_.researcherId) shouldBe
      C2Members.sorted(using byId)
  }

  "a community summary carries the stored counts and the method" in {
    val (rows, _) = run(local, CommunitySummaryQuery(C1, Window))
    rows.size shouldBe 1
    val s = rows.head
    (s.size, s.internalEdgeCount, s.crossCommunityEdgeCount) shouldBe ((3L, 3L, 1L))
    s.smallestMemberId shouldBe smallest(C1Members)
    s.algorithmVersion shouldBe Fixtures.labelPropagation.algorithmVersion
  }

  "a cross-community tie is served from either side, with the boundary counts of that side" in {
    val (fromC1, _) = run(local, CrossCommunityEdgesQuery(C1, Window, 10))
    val (fromC2, _) = run(local, CrossCommunityEdgesQuery(C2, Window, 10))
    fromC1.map(_.neighbourCommunityId) shouldBe Vector(C2)
    fromC2.map(_.neighbourCommunityId) shouldBe Vector(C1)
    fromC1.head.representativeCoauthorEdgeIds shouldBe Vector(CrossEdgeId)
    fromC1.head.coauthorEdgeCount shouldBe 1L
  }

  "a bridge ranking orders by the measure and carries degree beside it" in {
    val (rows, _) =
      run(local, BridgeRankingQuery(Window, BridgeRankingMeasure.ParticipationCoefficient, 10))
    rows.map(_.researcherId).take(2) shouldBe Vector(R4, R3)
    rows.head.value shouldBe 0.5
    // R3 has the highest DEGREE but not the highest participation: degree is not bridge importance.
    rows.find(_.researcherId == R3).get.degree shouldBe 3L
    rows.find(_.researcherId == R4).get.degree shouldBe 2L
    val (cross, _) =
      run(local, BridgeRankingQuery(Window, BridgeRankingMeasure.CrossCommunityDegree, 10))
    cross.map(_.researcherId) shouldBe
      Vector(R3, R4).sorted(using byId) ++ Vector(R1, R2, R5).sorted(using byId)
  }

  "sampled betweenness ranks only the researchers whose run budgeted it" in {
    val (rows, _) =
      run(local, BridgeRankingQuery(Window, BridgeRankingMeasure.ApproximateBetweenness, 10))
    rows.map(r => r.researcherId -> r.value) shouldBe Vector(R3 -> 4.0, R4 -> 3.0)
    model.diagnostics(AnalyticsReadModel.BridgeRowsWithoutBetweenness) shouldBe 3L
  }

  "the component of a researcher is the metrics component joined to the components table" in {
    All.foreach { r =>
      val (rows, _) = run(local, ComponentOfResearcherQuery(r, Window))
      rows.map(c => (c.componentId, c.size, c.edgeCount, c.isLargest)) shouldBe
        Vector((ComponentId, 5L, 5L, true))
    }
    model.diagnostics(AnalyticsReadModel.MetricsWithoutComponent) shouldBe 0L
  }

  "a metrics row whose component is absent from the export gives no component row" in {
    val partial = AnalyticsReadModel
      .build(tables.copy(components = Vector.empty))
      .fold(e => fail(e), identity)
    run(
      new LocalAnalyticsGraphStore("g", partial),
      ComponentOfResearcherQuery(R1, Window)
    )._1 shouldBe
      empty
    partial.diagnostics(AnalyticsReadModel.MetricsWithoutComponent) shouldBe 5L
  }

  "the component summary of a window is the stored summary" in {
    val (rows, _) = run(local, ComponentSummaryQuery(Window))
    rows.map(s => (s.researcherCount, s.componentCount, s.largestComponentId)) shouldBe
      Vector((5L, 1L, Some(ComponentId)))
  }

  "a temporal comparison is the stored delta; a departure has no delta" in {
    val (both, _) =
      run(
        local,
        TemporalComparisonQuery(Fixtures.ResearcherA, Fixtures.WinPrevId, Fixtures.WinYearId)
      )
    both.map(_.presence) shouldBe Vector(WindowPresence.Both)
    both.head.distinctCoauthorsDelta shouldBe Fixtures.windowDelta.distinctCoauthorsDelta
    val (gone, _) =
      run(
        local,
        TemporalComparisonQuery(Fixtures.ResearcherB, Fixtures.WinPrevId, Fixtures.WinYearId)
      )
    gone.map(_.presence) shouldBe Vector(WindowPresence.PrevOnly)
    gone.head.distinctCoauthorsDelta shouldBe None
    gone.head.componentSizeNext shouldBe None
  }

  "every served row carries the producing Spark run, so its provenance chain can be built" in {
    val reads: Vector[GraphRead] = Vector(
      RankResearchersQuery(Window, CollaborationMetric.WeightedDegree, 10).read,
      CommunityMembersQuery(C1, Window, 10).read,
      CommunitySummaryQuery(C1, Window).read,
      CrossCommunityEdgesQuery(C1, Window, 10).read,
      BridgeRankingQuery(Window, BridgeRankingMeasure.CrossCommunityDegree, 10).read,
      ComponentOfResearcherQuery(R1, Window).read,
      ComponentSummaryQuery(Window).read,
      TemporalComparisonQuery(Fixtures.ResearcherA, Fixtures.WinPrevId, Fixtures.WinYearId).read
    ).map(_.fold(e => fail(e), identity))
    reads.map(_.query).toSet shouldBe GraphQueryName.RuntimeQueries
    reads.foreach { r =>
      val result = local.read(r).fold(e => fail(e.render), identity)
      result.rows should not be empty
      result.rows.foreach(_.text("sourceRunId") shouldBe Some(Prov.pipelineRunId))
    }
  }

  // ---- build checks --------------------------------------------------------------------------

  "the model refuses tables that mix two graph policies" in {
    val other = metrics.head.copy(graphPolicyVersion = "graph-v2")
    AnalyticsReadModel.build(tables.copy(metrics = metrics :+ other)).left.toOption.get should
      include("graph policy")
  }

  "the model refuses a row identity that appears twice" in {
    AnalyticsReadModel
      .build(tables.copy(bridgeMeasures = bridgeMeasures :+ bridgeMeasures.head))
      .left
      .toOption
      .get should include("BRIDGE_MEASURES")
  }

  "the model refuses an invalid record rather than serving it" in {
    val broken = metrics.head.copy(averageCoauthorsPerPaper = 7.0)
    AnalyticsReadModel.build(tables.copy(metrics = Vector(broken))).left.toOption.get should
      include("RESEARCHER_METRICS row 0")
  }

  "the model answers only the runtime queries" in {
    val read = GraphRead
      .of(GraphQueryName.NodeById, Map("nodeId" -> GraphValue.Text(R1)), 1)
      .fold(e => fail(e), identity)
    model.answer(read).left.toOption.get.kind shouldBe StorageErrorKind.InvalidRequest
  }

  // ---- the Neptune statement templates ---------------------------------------------------------

  "every runtime statement matches one projection label on bound parameters, ordered and bounded" in {
    GraphQueryName.RuntimeQueries.foreach { q =>
      val s = NeptuneStatements.readStatement(q)
      withClue(q.wire) {
        NeptuneStatements.identifierOf(s) shouldBe Some(NeptuneStatements.readId(q))
        NeptuneStatements.hasNoStringLiteral(s) shouldBe true
        q.parameterNames.foreach(p => s should include(s"$$$p"))
        s should include("LIMIT $limit")
        NeptuneGraphModel.RuntimeProjection.labels.count(l => s.contains(s"(x:$l ")) shouldBe 1
        GraphQueries.columns(q).foreach(c => s should include(s"x.${c.name} AS ${c.name}"))
        s should not include "DELETE"
        s should not include "MERGE"
        s should not include "CREATE"
        s should not include " SET "
      }
    }
  }

  "a ranked statement orders as core declares" in {
    NeptuneStatements.readStatement(GraphQueryName.RankResearchersByMetric) should include(
      "ORDER BY value DESC, researcherId ASC"
    )
    NeptuneStatements.readStatement(GraphQueryName.BridgeRanking) should include(
      "ORDER BY value DESC, researcherId ASC"
    )
    NeptuneStatements.readStatement(GraphQueryName.CommunityMembers) should include(
      "ORDER BY researcherId ASC"
    )
    NeptuneStatements.readStatement(GraphQueryName.CrossCommunityEdgesOfCommunity) should include(
      "ORDER BY totalJointPublications DESC, neighbourCommunityId ASC"
    )
  }

  "the projection labels cannot be written through the upsert path" in {
    NeptuneGraphModel.RuntimeProjection.labels.foreach { l =>
      NeptuneGraphModel.isKnownNodeLabel(l) shouldBe false
      NeptuneGraphModel.isKnownEdgeType(l) shouldBe false
    }
    NeptuneGraphModel.RuntimeProjection.labels.distinct.size shouldBe 8
    NodeType.values
      .map(_.wire)
      .toSet
      .intersect(NeptuneGraphModel.RuntimeProjection.labels.toSet) shouldBe
      empty
  }

  // ---- the Neptune adapter over the local fake ----------------------------------------------

  "through the Neptune adapter every runtime query gives the model's rows, decoded by core" in {
    val (client, store) = neptune()
    run(store, RankResearchersQuery(Window, CollaborationMetric.DistinctCoauthorCount, 10)) shouldBe
      run(local, RankResearchersQuery(Window, CollaborationMetric.DistinctCoauthorCount, 10))
    run(store, CommunityMembersQuery(C1, Window, 10)) shouldBe
      run(local, CommunityMembersQuery(C1, Window, 10))
    run(store, CommunitySummaryQuery(C2, Window)) shouldBe run(
      local,
      CommunitySummaryQuery(C2, Window)
    )
    run(store, CrossCommunityEdgesQuery(C2, Window, 10)) shouldBe
      run(local, CrossCommunityEdgesQuery(C2, Window, 10))
    BridgeRankingMeasure.values.foreach(m =>
      run(store, BridgeRankingQuery(Window, m, 10)) shouldBe run(
        local,
        BridgeRankingQuery(Window, m, 10)
      )
    )
    run(store, ComponentOfResearcherQuery(R3, Window)) shouldBe
      run(local, ComponentOfResearcherQuery(R3, Window))
    run(store, ComponentSummaryQuery(Window)) shouldBe run(local, ComponentSummaryQuery(Window))
    val temporal =
      TemporalComparisonQuery(Fixtures.ResearcherB, Fixtures.WinPrevId, Fixtures.WinYearId)
    run(store, temporal) shouldBe run(local, temporal)
    GraphQueryName.RuntimeQueries.foreach(q =>
      client.callCount(NeptuneStatements.readId(q)) should be >= 1
    )
  }

  "the adapter binds every value as a parameter and asks for one row beyond the bound" in {
    val (client, store) = neptune()
    val q = RankResearchersQuery(Window, CollaborationMetric.PublicationCount, 3)
    val (rows, truncated) = run(store, q)
    rows.size shouldBe 3
    truncated shouldBe true
    val sent = ujson.read(client.calls.last._2).obj
    sent("windowId").str shouldBe Window
    sent("metric").str shouldBe CollaborationMetric.PublicationCount.wire
    sent("limit").num.toInt shouldBe 4
  }

  "a single-row query found exactly once is not reported as truncated" in {
    val (_, store) = neptune()
    run(store, ComponentSummaryQuery(Window)) shouldBe (
      run(local, ComponentSummaryQuery(Window))._1 -> false
    )
    run(
      store,
      RankResearchersQuery(Window, CollaborationMetric.PublicationCount, 5)
    )._2 shouldBe false
  }

  "a hostile parameter value is refused by core before any statement is sent" in {
    val (client, _) = neptune()
    val hostile = "range-2024-2025 }) DETACH DELETE x //"
    RankResearchersQuery(hostile, CollaborationMetric.PublicationCount, 3).read.isLeft shouldBe true
    CommunityMembersQuery("cm:x' OR 1=1", Window, 3).read.isLeft shouldBe true
    client.calls shouldBe empty
  }

  // ---- the local store -----------------------------------------------------------------------

  "the local store sends other queries and upserts to its delegate, and refuses them without one" in {
    val (client, neptuneStore) = neptune()
    val composed = new LocalAnalyticsGraphStore("scholarchain-graph", model, Some(neptuneStore))
    val _ = composed.upsertNodes(Vector(Fixtures.node)).fold(e => fail(e.render), identity)
    client.nodes.keySet shouldBe Set(Fixtures.node.nodeId)
    val nodeRead = GraphRead
      .of(GraphQueryName.NodeById, Map("nodeId" -> GraphValue.Text(Fixtures.node.nodeId)), 1)
      .fold(e => fail(e), identity)
    composed.read(nodeRead).fold(e => fail(e.render), identity).rows.size shouldBe 1
    // A runtime query is answered by the model, never sent to the delegate.
    val before = client.calls.size
    run(composed, ComponentSummaryQuery(Window))._1.size shouldBe 1
    client.calls.size shouldBe before

    local.read(nodeRead).left.toOption.get.kind shouldBe StorageErrorKind.InvalidRequest
    local.upsertNodes(Vector(Fixtures.node)).left.toOption.get.kind shouldBe
      StorageErrorKind.InvalidRequest
  }
}
