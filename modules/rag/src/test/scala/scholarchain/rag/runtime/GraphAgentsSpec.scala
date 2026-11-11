package scholarchain.rag.runtime

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.core.model.{
  CollaborationMetric,
  EvidenceType,
  GraphEdge,
  GraphNode,
  QueryOperation
}
import scholarchain.core.ports.{
  BridgeRankingQuery,
  BridgeRankingMeasure,
  GraphQueryName,
  GraphRead,
  GraphResult,
  GraphRow,
  GraphStorePort,
  GraphUpsertResult,
  GraphValue,
  StorageResult
}

class GraphAgentsSpec extends AnyFunSuite with Matchers {
  import RuntimeFixtures.*

  private def gate(
      p: PlannedQuery,
      graph: FakeGraph = new FakeGraph(),
      clock: RuntimeClock = new RuntimeClock.Stepping(0L, 1L),
      limits: RuntimeLimits = config.limits
  ) =
    new GraphGate(graph, p.plan.operations, limits, clock)

  private def facts(o: AgentOutput, k: FactKind) = o.facts.filter(_.fact.fact == k)

  test("a breadth ranking returns the stored values in rank order with metric, window and run") {
    val p = planned("Who has the most distinct coauthors?")
    val out = new CollaborationMetricsAgent(gate(p), config).collect(p, Vector.empty)
    val m = facts(out, FactKind.MetricValue)
    m.map(_.fact.id(FactKeys.Researcher).get) shouldBe Vector(Ada, Grace, Edsger, Barbara, Donald)
    m.map(_.fact.number(FactKeys.Value).get) shouldBe Vector(12.0, 9.0, 7.0, 3.0, 2.0)
    m.map(_.fact.number(FactKeys.Rank).get) shouldBe Vector(1.0, 2.0, 3.0, 4.0, 5.0)
    m.foreach { f =>
      f.fact.text(FactKeys.Metric) shouldBe Some(CollaborationMetric.DistinctCoauthorCount.wire)
      f.fact.windowId shouldBe Some(Window)
      f.evidenceType shouldBe EvidenceType.Metric
      f.provenance.pipelineRunId shouldBe SparkRun
      f.provenance.sources shouldBe Vector(graphSource)
      f.sourceVersion shouldBe s"graph:$SparkRun"
    }
  }

  test("a named researcher gets breadth and intensity side by side, found by a bounded scan") {
    val p = planned("How many coauthors does Edsger Dijkstra have?")
    val g = gate(p)
    val out = new CollaborationMetricsAgent(g, config).collect(p, Vector(Edsger))
    val byMetric = facts(out, FactKind.MetricValue)
      .map(f => f.fact.text(FactKeys.Metric).get -> f.fact.number(FactKeys.Value).get)
      .toMap
    byMetric shouldBe Map(
      CollaborationMetric.DistinctCoauthorCount.wire -> 7.0,
      CollaborationMetric.WeightedDegree.wire -> 15.0
    )
    g.calls.map(_.limit).distinct shouldBe Vector(config.limits.scanLimit)
  }

  test("a researcher outside the scan is reported as missing evidence, never estimated") {
    val p = planned("How many coauthors does Barbara Liskov have?")
    val tight = config.limits.copy(scanLimit = 2)
    val out = new CollaborationMetricsAgent(gate(p, limits = tight), config.copy(limits = tight))
      .collect(p, Vector(Barbara))
    out.facts shouldBe empty
    out.gaps.count(_.contains("not within the first 2 rows")) shouldBe 2
  }

  test("the gate refuses a query that is not on the plan operations' allowlist") {
    val p = planned("Who has the most distinct coauthors?")
    val g = gate(p)
    g.typed(BridgeRankingQuery(Window, BridgeRankingMeasure.ParticipationCoefficient, 5))
      .isLeft shouldBe true
    g.calls.map(_.outcome) shouldBe Vector("REFUSED_NOT_ALLOWLISTED")
  }

  test("a slow read is discarded as timed out; the call budget and the deadline are enforced") {
    val p = planned("Who has the most distinct coauthors?")
    val clock = new ManualClock(0L)
    val slow = new FakeGraph(onRead = _ => clock.now += 5000L)
    val out = new CollaborationMetricsAgent(gate(p, slow, clock), config).collect(p, Vector.empty)
    out.facts shouldBe empty
    out.gaps.head should include("timed out")
    val budget = config.limits.copy(maxGraphCalls = 1)
    val g = gate(p, limits = budget)
    new CollaborationMetricsAgent(g, config).collect(p, Vector(Ada))
    g.calls.map(_.outcome) shouldBe Vector("OK", "REFUSED_CALL_BUDGET")
    val late = new ManualClock(0L)
    val g2 = gate(p, clock = late)
    late.now = config.limits.queryDeadlineMillis + 1
    new CollaborationMetricsAgent(g2, config).collect(p, Vector.empty).gaps.head should include(
      "deadline"
    )
  }

  test("a shortest path is bounded, checked hop by hop, and every hop carries weight and works") {
    val p = planned("What is the shortest path between Ada Lovelace and Barbara Liskov?")
    val graph = new FakeGraph()
    val out = new PathFinderAgent(gate(p, graph), config).collect(p, Vector(Ada, Barbara))
    val path = facts(out, FactKind.Path).head
    path.fact.list(FactKeys.Nodes) shouldBe Vector(Ada, Edsger, Barbara)
    path.graphPath shouldBe Some(Vector(Ada, Edsger, Barbara))
    val hops = facts(out, FactKind.PathHop)
    hops.map(h =>
      (h.fact.id(FactKeys.Researcher).get, h.fact.id(FactKeys.ResearcherB).get)
    ) shouldBe Vector((Ada, Edsger), (Edsger, Barbara))
    hops.map(_.fact.number(FactKeys.JointPublications).get) shouldBe Vector(2.0, 3.0)
    hops.map(_.workIds) shouldBe Vector(Vector(Work3), Vector(Work1, Work3))
    graph.reads
      .find(_.query == GraphQueryName.ShortestCoauthorPath)
      .get
      .parameters("maxHops") shouldBe
      GraphValue.Integral(config.limits.defaultPathDepth.toLong)
    out.gaps.exists(_.contains("hop years")) shouldBe true
  }

  test("no path within the hop bound is a NO_PATH fact, not a guess") {
    val shallow = config.copy(limits = config.limits.copy(defaultPathDepth = 1))
    val p =
      planned("What is the shortest path between Ada Lovelace and Barbara Liskov?", cfg = shallow)
    val out = new PathFinderAgent(gate(p), shallow).collect(p, Vector(Ada, Barbara))
    facts(out, FactKind.NoPath).head.fact.number(FactKeys.MaxHops) shouldBe Some(1.0)
  }

  test("direct collaboration returns the edge with its supporting works, or NO_DIRECT_TIE") {
    val p = planned("Did Ada Lovelace collaborate with Grace Hopper?")
    p.plan.operations shouldBe Vector(QueryOperation.DirectCollaboration)
    val tie = facts(
      new PathFinderAgent(gate(p), config).collect(p, Vector(Ada, Grace)),
      FactKind.DirectTie
    ).head
    tie.fact.number(FactKeys.JointPublications) shouldBe Some(4.0)
    tie.workIds shouldBe Vector(Work1, Work2)
    tie.evidenceType shouldBe EvidenceType.GraphPath
    val none = new PathFinderAgent(gate(p), config).collect(p, Vector(Ada, Barbara))
    facts(none, FactKind.NoDirectTie) should have size 1
    new PathFinderAgent(gate(p), config).collect(p, Vector(Ada, Ada)).gaps.head should include(
      "same researcher"
    )
  }

  test("bridge facts keep direct degree apart from the bridge measure") {
    val p = planned("Who are the bridge researchers?")
    val out = new CommunityAnalystAgent(gate(p), config).collect(p, Vector.empty)
    val b = facts(out, FactKind.BridgeValue)
    b.head.fact.id(FactKeys.Researcher) shouldBe Some(Edsger)
    b.head.fact.text(FactKeys.Measure) shouldBe Some(
      BridgeRankingMeasure.ParticipationCoefficient.wire
    )
    val topByDegree = b.maxBy(_.fact.number(FactKeys.Degree).get)
    topByDegree.fact.id(FactKeys.Researcher) shouldBe Some(Ada)
    topByDegree.fact.number(FactKeys.Rank).get should be > 1.0
  }

  test("a named researcher's community is found through the bridge row, then summarized") {
    val p = planned("Which community does Edsger Dijkstra belong to?")
    val out = new CommunityAnalystAgent(gate(p), config).collect(p, Vector(Edsger))
    facts(out, FactKind.CommunitySummary).head.fact.id(FactKeys.Community) shouldBe Some(CommE)
    facts(out, FactKind.CommunityMembers).head.fact.list(FactKeys.Members) shouldBe Vector(
      Barbara,
      Edsger
    ).sorted
    facts(out, FactKind.CommunityTie).head.fact.id(FactKeys.Neighbour) shouldBe Some(CommA)
  }

  test("components: a researcher's component, or the window summary when nobody is named") {
    val p = planned("Which connected component is Donald Knuth in?")
    facts(
      new CollaborationMetricsAgent(gate(p), config).collect(p, Vector(Donald)),
      FactKind.ComponentMembership
    ).head.fact.id(FactKeys.Component) shouldBe Some(Cc2)
    val all = planned("How many connected components are there?")
    facts(
      new CollaborationMetricsAgent(gate(all), config).collect(all, Vector.empty),
      FactKind.ComponentWindowSummary
    ) should have size 1
  }

  test("a failing store is a reported gap") {
    val p = planned("Who has the most distinct coauthors?")
    val out = new CollaborationMetricsAgent(
      gate(p, new FakeGraph(failing = Set(GraphQueryName.RankResearchersByMetric))),
      config
    ).collect(p, Vector.empty)
    out.facts shouldBe empty
    out.gaps.head should include("TRANSIENT")
  }

  /** The fixture graph, with the graph policy of `who`'s rows (or all rows) rewritten. */
  private def otherPolicyGraph(policy: String, who: Option[String]): GraphStorePort =
    new GraphStorePort {
      private val inner = new FakeGraph()
      def graphName: String = inner.graphName
      def read(r: GraphRead): StorageResult[GraphResult] =
        inner
          .read(r)
          .map(res =>
            res.copy(rows =
              res.rows.map(row =>
                if (
                  row.values.contains("graphPolicyVersion") &&
                  who.forall(w => row.text("researcherId").contains(w))
                ) GraphRow(row.values + ("graphPolicyVersion" -> GraphValue.Text(policy)))
                else row
              )
            )
          )
      def upsertNodes(nodes: Vector[GraphNode]): StorageResult[GraphUpsertResult] =
        inner.upsertNodes(nodes)
      def upsertEdges(edges: Vector[GraphEdge]): StorageResult[GraphUpsertResult] =
        inner.upsertEdges(edges)
    }

  test("F5: a ranking row of another graph policy is not used, reported, and its policy observed") {
    val p = planned("Who has the most distinct coauthors?")
    val g = new GraphGate(
      otherPolicyGraph("graph-v0", Some(Grace)),
      p.plan.operations,
      config.limits,
      new RuntimeClock.Stepping(0L, 1L)
    )
    val out = new CollaborationMetricsAgent(g, config).collect(p, Vector.empty)
    val m = facts(out, FactKind.MetricValue)
    // Grace's row is dropped; positions are counted among the rows of the configured policy.
    m.map(_.fact.id(FactKeys.Researcher).get) shouldBe Vector(Ada, Edsger, Barbara, Donald)
    m.map(_.fact.number(FactKeys.Rank).get) shouldBe Vector(1.0, 2.0, 3.0, 4.0)
    m.foreach(_.fact.text(FactKeys.GraphPolicy) shouldBe Some(GraphPolicy))
    out.gaps.exists(g =>
      g.contains(Grace) && g.contains("graph-v0") && g.contains(GraphPolicy) &&
        g.contains("not used")
    ) shouldBe true
    out.observedGraphPolicies.toSet shouldBe Set(GraphPolicy, "graph-v0")
  }

  test("F5: component and community rows of another graph policy are refused as gaps") {
    val comp = planned("Which connected component is Donald Knuth in?")
    val compOut = new CollaborationMetricsAgent(
      new GraphGate(
        otherPolicyGraph("graph-v0", None),
        comp.plan.operations,
        config.limits,
        new RuntimeClock.Stepping(0L, 1L)
      ),
      config
    ).collect(comp, Vector(Donald))
    facts(compOut, FactKind.ComponentMembership) shouldBe empty
    compOut.gaps.exists(_.contains("COMPONENT_OF_RESEARCHER")) shouldBe true
    val sum = planned("How many connected components are there?")
    val sumOut = new CollaborationMetricsAgent(
      new GraphGate(
        otherPolicyGraph("graph-v0", None),
        sum.plan.operations,
        config.limits,
        new RuntimeClock.Stepping(0L, 1L)
      ),
      config
    ).collect(sum, Vector.empty)
    facts(sumOut, FactKind.ComponentWindowSummary) shouldBe empty
    sumOut.observedGraphPolicies shouldBe Vector("graph-v0")
    val comm = planned("Which community does Edsger Dijkstra belong to?")
    val commOut = new CommunityAnalystAgent(
      new GraphGate(
        otherPolicyGraph("graph-v0", None),
        comm.plan.operations,
        config.limits,
        new RuntimeClock.Stepping(0L, 1L)
      ),
      config
    ).collect(comm, Vector(Edsger))
    facts(commOut, FactKind.CommunitySummary) shouldBe empty
    commOut.gaps.exists(g => g.contains("graph-v0") && g.contains("not used")) shouldBe true
  }

  test("F5: the workflow audit records every graph policy it observed") {
    val w = world()
    val res = new CollaborationWorkflow(
      w.ports.copy(graph = otherPolicyGraph("graph-v0", Some(Grace))),
      config,
      new LocalRuleModel(),
      new RuntimeClock.Stepping(1_700_000_000_000L, 1L)
    ).run(queryId(140), "Who has the most distinct coauthors?")
      .fold(e => throw new AssertionError(e), identity)
    res.audit.metricVersions("graphPolicyVersion") shouldBe GraphPolicy
    res.audit.metricVersions("observedGraphPolicyVersions") shouldBe
      Vector(GraphPolicy, "graph-v0").sorted.mkString(",")
    res.evidence.get.gaps.exists(_.contains("graph-v0")) shouldBe true
  }
}
