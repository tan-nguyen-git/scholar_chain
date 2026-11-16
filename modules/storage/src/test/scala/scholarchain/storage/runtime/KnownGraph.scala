package scholarchain.storage.runtime

import scholarchain.core.Fixtures
import scholarchain.core.ids.{CanonicalPair, StableIds}
import scholarchain.core.json.Utf8Order
import scholarchain.core.model.*
import scholarchain.core.validation.Validation

/**
 * A small HAND-CHECKABLE known graph in the shape of the Phase 6 export tables, for the runtime
 * query tests. One window, `range-2024-2025` (all works in 2024), graph policy `graph-v1`, identity
 * policy `er-researcher-v1`. Every work has exactly two authors, so for each researcher
 * publications = distinct coauthors = total coauthor occurrences = weighted degree = its degree.
 *
 * {{{
 *   R1 --- R2        community C1 = {R1, R2, R3}  (3 internal edges)
 *    \    /          community C2 = {R4, R5}      (1 internal edge)
 *     \  /           one cross-community edge: R3 - R4
 *      R3 --- R4 --- R5
 * }}}
 *
 * Degrees: R1 2, R2 2, R3 3, R4 2, R5 1. One connected component of 5 researchers and 5 edges.
 * Bridge rows: R3 has 1 of 3 coauthors outside C1 (participation 1 - (2/3)^2 - (1/3)^2 = 4/9), R4
 * has 1 of 2 outside C2 (participation 1/2); the others have none. Sampled betweenness is present
 * for R3 (4.0) and R4 (3.0) only. Coreness: R1, R2, R3 are 2; R4, R5 are 1.
 */
object KnownGraph {
  val Window: String = Fixtures.WinRangeId
  val GraphPolicy: String = Fixtures.GraphPolicy
  val IdentityPolicy: String = Fixtures.IdentityPolicy
  val Prov: Provenance = Fixtures.sparkProv

  private def rid(n: Int): String =
    StableIds.unsafe(StableIds.scholarChainResearcherId(IdentityPolicy, s"known:r$n"))

  val R1: String = rid(1)
  val R2: String = rid(2)
  val R3: String = rid(3)
  val R4: String = rid(4)
  val R5: String = rid(5)
  val All: Vector[String] = Vector(R1, R2, R3, R4, R5)

  /** The undirected edges, each one 2-author work in 2024. */
  val Edges: Vector[(String, String)] = Vector((R1, R2), (R1, R3), (R2, R3), (R3, R4), (R4, R5))

  def workOf(a: String, b: String): String = {
    val i = All.indexOf(a) + 1
    val j = All.indexOf(b) + 1
    s"dblp:conf/known/W${math.min(i, j)}${math.max(i, j)}"
  }

  def degree(r: String): Int = Edges.count((a, b) => a == r || b == r)
  def worksOf(r: String): Vector[String] =
    Edges.collect { case (a, b) if a == r || b == r => workOf(a, b) }

  def smallest(ids: Vector[String]): String = ids.min(using Utf8Order.ordering)

  val ComponentId: String =
    StableIds.unsafe(StableIds.componentId(Window, GraphPolicy, smallest(All)))

  private val lpa = Fixtures.labelPropagation
  private def communityOf(members: Vector[String]): String =
    StableIds.unsafe(
      StableIds.communityId(
        Window,
        GraphPolicy,
        lpa.algorithm,
        lpa.algorithmVersion,
        lpa.seed,
        smallest(members)
      )
    )

  val C1Members: Vector[String] = Vector(R1, R2, R3)
  val C2Members: Vector[String] = Vector(R4, R5)
  val C1: String = communityOf(C1Members)
  val C2: String = communityOf(C2Members)
  def communityOfResearcher(r: String): String = if (C1Members.contains(r)) C1 else C2

  val CrossEdgeId: String = {
    val pair = CanonicalPair.of(R3, R4).fold(e => throw new AssertionError(e), identity)
    StableIds.unsafe(StableIds.coauthorEdgeId(pair, 2024, 2025, GraphPolicy))
  }

  def coreness(r: String): Int = if (C1Members.contains(r)) 2 else 1

  private def ok[A: scholarchain.core.validation.Validator](a: A): A =
    Validation.validate(a).fold(e => throw new AssertionError(e.message), identity)

  val metrics: Vector[ResearcherMetrics] = All.map { r =>
    val d = degree(r).toLong
    ok(
      ResearcherMetrics(
        ResearcherMetrics.family.current,
        r,
        2024,
        2025,
        GraphPolicy,
        publicationCount = d,
        distinctCoauthorCount = d,
        totalCoauthorOccurrences = d,
        averageCoauthorsPerPaper = 1.0,
        maximumCoauthorsOnOnePaper = 1L,
        maximumTeamWorkIds = worksOf(r),
        weightedDegree = d.toDouble,
        componentId = ComponentId,
        communityId = Some(communityOfResearcher(r)),
        bridge = None,
        coreness = Some(coreness(r)),
        provenance = Prov
      )
    )
  }

  val component: ConnectedComponent = ok(
    ConnectedComponent(
      ConnectedComponent.family.current,
      ComponentId,
      Window,
      2024,
      2025,
      IdentityPolicy,
      GraphPolicy,
      5L,
      smallest(All),
      5L,
      isLargest = true,
      Prov
    )
  )

  val componentSummary: ComponentSummary = ok(
    ComponentSummary(
      ComponentSummary.family.current,
      Window,
      2024,
      2025,
      IdentityPolicy,
      GraphPolicy,
      researcherCount = 5L,
      componentCount = 1L,
      largestComponentId = Some(ComponentId),
      largestComponentSize = 5L,
      largestComponentFraction = 1.0,
      singletonCount = 0L,
      provenance = Prov
    )
  )

  val memberships: Vector[CommunityMembership] = All.map(r =>
    ok(
      CommunityMembership(
        CommunityMembership.family.current,
        r,
        communityOfResearcher(r),
        Window,
        2024,
        2025,
        IdentityPolicy,
        GraphPolicy,
        lpa.algorithm,
        lpa.algorithmVersion,
        Prov
      )
    )
  )

  private def summary(id: String, members: Vector[String], internal: Long): CommunitySummary =
    ok(
      CommunitySummary(
        CommunitySummary.family.current,
        id,
        Window,
        2024,
        2025,
        IdentityPolicy,
        GraphPolicy,
        size = members.size.toLong,
        smallestMemberId = smallest(members),
        internalEdgeCount = internal,
        internalWeight = internal,
        crossCommunityEdgeCount = 1L,
        crossCommunityWeight = 1L,
        algorithm = lpa,
        provenance = Prov
      )
    )

  val communitySummaries: Vector[CommunitySummary] =
    Vector(summary(C1, C1Members, 3L), summary(C2, C2Members, 1L))

  /** The one community pair, A before B; R3 is C1's boundary researcher, R4 is C2's. */
  val crossEdge: CrossCommunityEdge = {
    val (a, b) = if (Utf8Order.lt(C1, C2)) (C1, C2) else (C2, C1)
    ok(
      CrossCommunityEdge(
        CrossCommunityEdge.family.current,
        a,
        b,
        Window,
        2024,
        2025,
        IdentityPolicy,
        GraphPolicy,
        coauthorEdgeCount = 1L,
        totalJointPublications = 1L,
        boundaryResearchersA = 1L,
        boundaryResearchersB = 1L,
        representativeCoauthorEdgeIds = Vector(CrossEdgeId),
        supportingEdgesRef = None,
        provenance = Prov
      )
    )
  }

  def crossDegree(r: String): Long = if (r == R3 || r == R4) 1L else 0L
  def participation(r: String): Double =
    if (r == R3) 4.0 / 9.0 else if (r == R4) 0.5 else 0.0
  def betweenness(r: String): Option[Double] =
    if (r == R3) Some(4.0) else if (r == R4) Some(3.0) else None

  val bridgeMeasures: Vector[BridgeMeasure] = All.map(r =>
    ok(
      BridgeMeasure(
        BridgeMeasure.family.current,
        r,
        communityOfResearcher(r),
        Window,
        2024,
        2025,
        IdentityPolicy,
        GraphPolicy,
        degree = degree(r).toLong,
        crossCommunityDegree = crossDegree(r),
        distinctCommunitiesConnected = crossDegree(r),
        participationCoefficient = participation(r),
        approximateBetweenness = betweenness(r),
        algorithm = Fixtures.bridgeAlgorithm,
        provenance = Prov
      )
    )
  )

  /** Two core temporal fixtures: researcher A in both windows, researcher B departing. */
  val windowDeltas: Vector[WindowDelta] =
    Vector(Fixtures.windowDelta, Fixtures.windowDeltaDeparture)

  /** One coauthor edge (one joint work in 2024) of the window, endpoints in canonical order. */
  def coauthorEdge(
      x: String,
      y: String,
      prov: Provenance = Prov,
      work: Option[String] = None,
      windowStart: Int = 2024,
      policy: String = GraphPolicy
  ): CoauthorEdge = {
    val pair = CanonicalPair.of(x, y).fold(e => throw new AssertionError(e), identity)
    ok(
      CoauthorEdge(
        CoauthorEdge.family.current,
        StableIds.unsafe(StableIds.coauthorEdgeId(pair, windowStart, 2025, policy)),
        pair.a,
        pair.b,
        windowStart,
        2025,
        policy,
        jointPublicationCount = 1L,
        firstCollaborationYear = math.max(windowStart, 2024),
        lastCollaborationYear = math.max(windowStart, 2024),
        representativeWorkIds = Vector(work.getOrElse(workOf(x, y))),
        supportingWorksRef = None,
        provenance = prov
      )
    )
  }

  val coauthorEdges: Vector[CoauthorEdge] = Edges.map((a, b) => coauthorEdge(a, b))

  val nodes: Vector[GraphNode] = All.zipWithIndex.map((r, i) =>
    ok(
      GraphNode(
        GraphNode.family.current,
        r,
        NodeType.Researcher,
        s"Known Researcher ${i + 1}",
        Map("orcid" -> s"0000-0000-0000-000$i"),
        Prov
      )
    )
  )

  val tables: AnalyticsTables = AnalyticsTables(
    metrics = metrics,
    components = Vector(component),
    componentSummaries = Vector(componentSummary),
    memberships = memberships,
    communitySummaries = communitySummaries,
    crossCommunityEdges = Vector(crossEdge),
    bridgeMeasures = bridgeMeasures,
    windowDeltas = windowDeltas
  )

  /** The tables of the eight runtime queries plus the NODES and COAUTHOR_EDGES tables. */
  val graphTables: AnalyticsTables = tables.copy(coauthorEdges = coauthorEdges, nodes = nodes)

  lazy val graphModel: AnalyticsReadModel =
    AnalyticsReadModel.build(graphTables).fold(e => throw new AssertionError(e), identity)

  lazy val model: AnalyticsReadModel =
    AnalyticsReadModel.build(tables).fold(e => throw new AssertionError(e), identity)
}
