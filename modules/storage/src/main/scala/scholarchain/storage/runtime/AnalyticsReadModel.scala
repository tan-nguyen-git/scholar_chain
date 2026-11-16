package scholarchain.storage.runtime

import scholarchain.core.ids.StableIds
import scholarchain.core.json.Utf8Order
import scholarchain.core.model.*
import scholarchain.core.ports.*
import scholarchain.core.validation.{Validation, Validator}

/**
 * The decoded Phase 6 Spark export tables the runtime graph queries are answered from. Every value
 * is a core record exactly as the export holds it; nothing here is computed from the coauthorship
 * graph.
 */
final case class AnalyticsTables(
    metrics: Vector[ResearcherMetrics] = Vector.empty,
    components: Vector[ConnectedComponent] = Vector.empty,
    componentSummaries: Vector[ComponentSummary] = Vector.empty,
    memberships: Vector[CommunityMembership] = Vector.empty,
    communitySummaries: Vector[CommunitySummary] = Vector.empty,
    crossCommunityEdges: Vector[CrossCommunityEdge] = Vector.empty,
    bridgeMeasures: Vector[BridgeMeasure] = Vector.empty,
    windowDeltas: Vector[WindowDelta] = Vector.empty,
    coauthorEdges: Vector[CoauthorEdge] = Vector.empty,
    nodes: Vector[GraphNode] = Vector.empty
)

/**
 * Answers the eight Phase 9 runtime graph queries ([[GraphQueryName.RuntimeQueries]]) in memory,
 * from the Spark export tables, with the rows, row bound and row order that
 * [[scholarchain.core.ports.GraphQueries]] declares.
 *
 * WHERE EACH ROW COMES FROM (no value is invented or recomputed; a row exists only when the export
 * holds its source):
 *   - RANK_RESEARCHERS_BY_METRIC: RESEARCHER_METRICS. `value` is the stored metric; the metric's
 *     window is the record's year pair (`yearly-Y` when the years are equal, else `range-A-B`).
 *     CORENESS is ranked only for researchers whose `coreness` is present.
 *   - COMMUNITY_MEMBERS: COMMUNITY_MEMBERSHIPS.
 *   - COMMUNITY_SUMMARY_BY_ID: COMMUNITY_SUMMARIES; `algorithm` and `algorithmVersion` from its
 *     algorithm specification.
 *   - CROSS_COMMUNITY_EDGES_OF_COMMUNITY: CROSS_COMMUNITY_EDGES, seen from whichever side was asked
 *     for (the A and B boundary counts swap with the side).
 *   - BRIDGE_RANKING: BRIDGE_MEASURES. APPROXIMATE_BETWEENNESS ranks only the researchers whose
 *     sampled betweenness is present; for the other measures `value` is the row's own column.
 *   - COMPONENT_OF_RESEARCHER: RESEARCHER_METRICS `componentId` joined to COMPONENTS of the same
 *     window. A metrics row whose component is not in the export yields NO row; it is counted in
 *     [[AnalyticsReadModel.diagnostics]] under [[AnalyticsReadModel.MetricsWithoutComponent]].
 *   - COMPONENT_SUMMARY_BY_WINDOW: COMPONENT_SUMMARIES.
 *   - TEMPORAL_METRIC_COMPARISON: TEMPORAL_DELTAS.
 *
 * `sourceRunId` of every row is the `provenance.pipelineRunId` of its source record, so a caller
 * can build the row's Provenance chain (row -> Spark run -> SparkRunManifest).
 *
 * BUILD CHECKS ([[AnalyticsReadModel.build]]): every record passes its core validator; all records
 * share one graph policy, and all records that name one share one identity policy, so a ranking can
 * never mix two policies; a row identity appears at most once; and every derived row passes the
 * core validator of its row type. A failed check refuses the whole model rather than serving part
 * of it.
 *
 * READ ONLY. Nothing here writes, deletes or changes a store.
 */
final class AnalyticsReadModel private (
    val graphPolicyVersion: Option[String],
    val identityPolicyVersion: Option[String],
    val diagnostics: Map[String, Long],
    ranking: Map[(String, String), Vector[RankedResearcherRow]],
    members: Map[(String, String), Vector[CommunityMemberRow]],
    communitySummaries: Map[(String, String), CommunitySummaryRow],
    ties: Map[(String, String), Vector[CrossCommunityTieRow]],
    bridges: Map[(String, String), Vector[BridgeRankingRow]],
    components: Map[(String, String), ComponentRow],
    componentSummaries: Map[String, ComponentSummaryRow],
    deltas: Map[(String, String, String), TemporalComparisonRow],
    /**
     * The coauthorship graph behind the node, neighbour and path templates (empty if no tables).
     */
    val graph: CoauthorGraph
) {
  import AnalyticsReadModel.*

  /** The windows that have a component summary, in unsigned UTF-8 order. */
  def windowIds: Vector[String] = componentSummaries.keys.toVector.sorted(using Utf8Order.ordering)

  /** The community identifiers of one window, in unsigned UTF-8 order. */
  def communityIds(windowId: String): Vector[String] =
    communitySummaries.keys
      .collect { case (c, w) if w == windowId => c }
      .toVector
      .sorted(using Utf8Order.ordering)

  /** The window pairs that have temporal rows, as (previous, next), in unsigned UTF-8 order. */
  def windowPairs: Vector[(String, String)] =
    deltas.keys.map((_, p, n) => (p, n)).toVector.distinct.sortWith { (a, b) =>
      val first = Utf8Order.compare(a._1, b._1)
      if (first != 0) first < 0 else Utf8Order.lt(a._2, b._2)
    }

  /** Answers one runtime read; any other query is an invalid request. */
  def answer(request: GraphRead): StorageResult[GraphResult] =
    if (request == null) Left(StorageError.invalidRequest(Resource, "the read is missing"))
    else if (!request.query.isRuntimeQuery)
      Left(
        StorageError.invalidRequest(
          Resource,
          s"${request.query.wire} is not a runtime query; the analytics read model answers only " +
            GraphQueryName.RuntimeQueries.map(_.wire).toVector.sorted.mkString(", ")
        )
      )
    else
      select(request.query, request.parameters, request.limit).left
        .map(StorageError.invalidRequest(Resource, _))
        .map((rows, truncated) => GraphResult(request.query, rows, truncated))

  /**
   * The rows of one runtime query for bound parameters, at most `limit` of them, and whether more
   * existed. This is the lower-level entry the local Neptune fake uses, which receives the
   * adapter's look-ahead bound (one more than the read's limit) and so cannot build a
   * [[GraphRead]]; [[answer]] is the entry for a port caller.
   */
  def select(
      query: GraphQueryName,
      parameters: Map[String, GraphValue],
      limit: Int
  ): Either[String, (Vector[GraphRow], Boolean)] =
    if (query == null || !query.isRuntimeQuery) Left("not a runtime query")
    else if (limit < 1) Left(s"limit must be >= 1, got $limit")
    else {
      val params = Option(parameters).getOrElse(Map.empty)
      def text(name: String): Either[String, String] = params.get(name) match {
        case Some(GraphValue.Text(v)) if v != null => Right(v)
        case _ => Left(s"${query.wire} needs the TEXT parameter $name")
      }
      def bounded(rows: Vector[GraphRow]) = (rows.take(limit), rows.size > limit)
      query match {
        case GraphQueryName.RankResearchersByMetric =>
          for (w <- text("windowId"); m <- text("metric"))
            yield bounded(ranking.getOrElse((w, m), Vector.empty).map(_.toRow))
        case GraphQueryName.CommunityMembers =>
          for (c <- text("communityId"); w <- text("windowId"))
            yield bounded(members.getOrElse((c, w), Vector.empty).map(_.toRow))
        case GraphQueryName.CommunitySummaryById =>
          for (c <- text("communityId"); w <- text("windowId"))
            yield bounded(communitySummaries.get((c, w)).toVector.map(_.toRow))
        case GraphQueryName.CrossCommunityEdgesOfCommunity =>
          for (c <- text("communityId"); w <- text("windowId"))
            yield bounded(ties.getOrElse((c, w), Vector.empty).map(_.toRow))
        case GraphQueryName.BridgeRanking =>
          for (w <- text("windowId"); m <- text("measure"))
            yield bounded(bridges.getOrElse((w, m), Vector.empty).map(_.toRow))
        case GraphQueryName.ComponentOfResearcher =>
          for (r <- text("researcherId"); w <- text("windowId"))
            yield bounded(components.get((r, w)).toVector.map(_.toRow))
        case GraphQueryName.ComponentSummaryByWindow =>
          for (w <- text("windowId"))
            yield bounded(componentSummaries.get(w).toVector.map(_.toRow))
        case GraphQueryName.TemporalMetricComparison =>
          for (r <- text("researcherId"); p <- text("previousWindowId"); n <- text("nextWindowId"))
            yield bounded(deltas.get((r, p, n)).toVector.map(_.toRow))
        case other => Left(s"${other.wire} is not a runtime query")
      }
    }
}

object AnalyticsReadModel {

  /** The logical resource name in errors. */
  val Resource = "analytics-read-model"

  /** Diagnostic key: metrics rows whose `componentId` names no component of their window. */
  val MetricsWithoutComponent = "METRICS_WITHOUT_COMPONENT"

  /**
   * Diagnostic key: 1 when the NODES and COAUTHOR_EDGES tables failed a check and were refused as a
   * graph (the reason is `graph.refusal`); the eight runtime queries are unaffected.
   */
  val GraphRefused = "GRAPH_REFUSED"

  /** Diagnostic key: metrics rows not ranked by CORENESS because their coreness is absent. */
  val MetricsWithoutCoreness = "METRICS_WITHOUT_CORENESS"

  /** Diagnostic key: bridge rows not ranked by sampled betweenness because it is absent. */
  val BridgeRowsWithoutBetweenness = "BRIDGE_ROWS_WITHOUT_BETWEENNESS"

  /** The window identifier of a metrics record: `yearly-Y` for one year, else `range-A-B`. */
  def windowIdOf(m: ResearcherMetrics): Either[String, String] =
    StableIds.windowId(
      if (m.windowStartYear == m.windowEndYear) WindowKind.YearlySnapshot
      else WindowKind.FixedRange,
      m.windowStartYear,
      m.windowEndYear
    )

  /** The stored value of one rankable metric, or None when the record holds none. */
  def metricValue(m: ResearcherMetrics, metric: CollaborationMetric): Option[Double] =
    metric match {
      case CollaborationMetric.PublicationCount => Some(m.publicationCount.toDouble)
      case CollaborationMetric.DistinctCoauthorCount => Some(m.distinctCoauthorCount.toDouble)
      case CollaborationMetric.TotalCoauthorOccurrences =>
        Some(m.totalCoauthorOccurrences.toDouble)
      case CollaborationMetric.WeightedDegree => Some(m.weightedDegree)
      case CollaborationMetric.AverageCoauthorsPerPaper => Some(m.averageCoauthorsPerPaper)
      case CollaborationMetric.MaximumCoauthorsOnOnePaper =>
        Some(m.maximumCoauthorsOnOnePaper.toDouble)
      case CollaborationMetric.Coreness => Option(m.coreness).flatten.map(_.toDouble)
      case _ => None
    }

  /** The stored value of one bridge measure, or None when the record holds none. */
  def measureValue(b: BridgeMeasure, measure: BridgeRankingMeasure): Option[Double] =
    measure match {
      case BridgeRankingMeasure.ParticipationCoefficient => Some(b.participationCoefficient)
      case BridgeRankingMeasure.CrossCommunityDegree => Some(b.crossCommunityDegree.toDouble)
      case BridgeRankingMeasure.DistinctCommunitiesConnected =>
        Some(b.distinctCommunitiesConnected.toDouble)
      case BridgeRankingMeasure.ApproximateBetweenness => Option(b.approximateBetweenness).flatten
    }

  /** Value descending, then ID ascending in unsigned UTF-8 order: the declared ranking order. */
  private def byValueThenId[R](value: R => Double, id: R => String): Ordering[R] =
    Ordering.fromLessThan { (a, b) =>
      if (value(a) != value(b)) value(a) > value(b) else Utf8Order.lt(id(a), id(b))
    }

  private def checkAll[A: Validator](table: String, records: Vector[A]): Either[String, Unit] =
    records.zipWithIndex.iterator
      .flatMap((r, i) =>
        Validation.validate(r).left.toOption.map(e => s"$table row $i is invalid: ${e.message}")
      )
      .nextOption()
      .toLeft(())

  /** Refuses the first key, in input order, that appeared before. */
  private def unique[K](table: String, keys: Vector[K]): Either[String, Unit] = {
    val seen = scala.collection.mutable.HashSet.empty[K]
    keys
      .find(k => !seen.add(k))
      .fold[Either[String, Unit]](Right(()))(k =>
        Left(s"$table holds the row identity $k more than once")
      )
  }

  private def single(label: String, values: Vector[String]): Either[String, Option[String]] =
    values.distinct match {
      case Vector() => Right(None)
      case Vector(one) => Right(Some(one))
      case many =>
        Left(
          s"the tables mix ${many.size} ${label}s (${many.sorted.mkString(", ")}); one model " +
            "serves one policy"
        )
    }

  private def rowsValid[R: Validator](
      query: GraphQueryName,
      rows: Vector[R]
  ): Either[String, Unit] =
    checkAll(s"${query.wire} derived", rows)

  /** Builds the model, or names the first check that refused it (see the class comment). */
  def build(tables: AnalyticsTables): Either[String, AnalyticsReadModel] =
    if (tables == null) Left("the tables are missing")
    else {
      val t = tables.copy(
        metrics = Option(tables.metrics).getOrElse(Vector.empty),
        components = Option(tables.components).getOrElse(Vector.empty),
        componentSummaries = Option(tables.componentSummaries).getOrElse(Vector.empty),
        memberships = Option(tables.memberships).getOrElse(Vector.empty),
        communitySummaries = Option(tables.communitySummaries).getOrElse(Vector.empty),
        crossCommunityEdges = Option(tables.crossCommunityEdges).getOrElse(Vector.empty),
        bridgeMeasures = Option(tables.bridgeMeasures).getOrElse(Vector.empty),
        windowDeltas = Option(tables.windowDeltas).getOrElse(Vector.empty),
        coauthorEdges = Option(tables.coauthorEdges).getOrElse(Vector.empty),
        nodes = Option(tables.nodes).getOrElse(Vector.empty)
      )
      for {
        _ <- checkAll("RESEARCHER_METRICS", t.metrics)
        _ <- checkAll("COMPONENTS", t.components)
        _ <- checkAll("COMPONENT_SUMMARIES", t.componentSummaries)
        _ <- checkAll("COMMUNITY_MEMBERSHIPS", t.memberships)
        _ <- checkAll("COMMUNITY_SUMMARIES", t.communitySummaries)
        _ <- checkAll("CROSS_COMMUNITY_EDGES", t.crossCommunityEdges)
        _ <- checkAll("BRIDGE_MEASURES", t.bridgeMeasures)
        _ <- checkAll("TEMPORAL_DELTAS", t.windowDeltas)
        graphPolicy <- single(
          "graph policy",
          t.metrics.map(_.graphPolicyVersion) ++ t.components.map(_.graphPolicyVersion) ++
            t.componentSummaries.map(_.graphPolicyVersion) ++
            t.memberships.map(_.graphPolicyVersion) ++
            t.communitySummaries.map(_.graphPolicyVersion) ++
            t.crossCommunityEdges.map(_.graphPolicyVersion) ++
            t.bridgeMeasures.map(_.graphPolicyVersion) ++ t.windowDeltas.map(_.graphPolicyVersion)
        )
        identityPolicy <- single(
          "identity policy",
          t.components.map(_.identityPolicyVersion) ++
            t.componentSummaries.map(_.identityPolicyVersion) ++
            t.memberships.map(_.identityPolicyVersion) ++
            t.communitySummaries.map(_.identityPolicyVersion) ++
            t.crossCommunityEdges.map(_.identityPolicyVersion) ++
            t.bridgeMeasures.map(_.identityPolicyVersion) ++
            t.windowDeltas.map(_.identityPolicyVersion)
        )
        metricWindows <- t.metrics.zipWithIndex.foldLeft[Either[String, Vector[String]]](
          Right(Vector.empty)
        ) { case (acc, (m, i)) =>
          acc.flatMap(ws =>
            windowIdOf(m).left.map(e => s"RESEARCHER_METRICS row $i has no window: $e").map(ws :+ _)
          )
        }
        windowedMetrics = t.metrics.zip(metricWindows)
        _ <- unique(
          "RESEARCHER_METRICS",
          windowedMetrics.map((m, w) => (m.researcherId, w))
        )
        _ <- unique("COMPONENTS", t.components.map(c => (c.componentId, c.windowId)))
        _ <- unique("COMPONENT_SUMMARIES", t.componentSummaries.map(_.windowId))
        _ <- unique(
          "COMMUNITY_MEMBERSHIPS",
          t.memberships.map(m => (m.researcherId, m.communityId, m.windowId))
        )
        _ <- unique(
          "COMMUNITY_SUMMARIES",
          t.communitySummaries.map(c => (c.communityId, c.windowId))
        )
        _ <- unique(
          "CROSS_COMMUNITY_EDGES",
          t.crossCommunityEdges.map(e => (e.communityA, e.communityB, e.windowId))
        )
        _ <- unique("BRIDGE_MEASURES", t.bridgeMeasures.map(b => (b.researcherId, b.windowId)))
        _ <- unique(
          "TEMPORAL_DELTAS",
          t.windowDeltas.map(d => (d.researcherId, d.previousWindowId, d.nextWindowId))
        )
        graph = CoauthorGraph.buildOrRefuse(t.coauthorEdges, t.nodes, graphPolicy)
        model <- assemble(t, windowedMetrics, graphPolicy, identityPolicy, graph)
      } yield model
    }

  private def assemble(
      t: AnalyticsTables,
      windowedMetrics: Vector[(ResearcherMetrics, String)],
      graphPolicy: Option[String],
      identityPolicy: Option[String],
      graph: CoauthorGraph
  ): Either[String, AnalyticsReadModel] = {
    val rankOrder = byValueThenId[RankedResearcherRow](_.value, _.researcherId)
    val ranked: Vector[RankedResearcherRow] = for {
      (m, w) <- windowedMetrics
      metric <- RankingMetrics.all
      value <- metricValue(m, metric).toVector
    } yield RankedResearcherRow(
      m.researcherId,
      metric,
      value,
      w,
      m.graphPolicyVersion,
      m.provenance.pipelineRunId
    )
    val withoutCoreness = t.metrics.count(m => Option(m.coreness).flatten.isEmpty).toLong

    val memberRows = t.memberships.map(m =>
      CommunityMemberRow(
        m.researcherId,
        m.communityId,
        m.windowId,
        m.algorithm,
        m.algorithmVersion,
        m.provenance.pipelineRunId
      )
    )

    val summaryRows = t.communitySummaries.map(c =>
      CommunitySummaryRow(
        c.communityId,
        c.windowId,
        c.size,
        c.smallestMemberId,
        c.internalEdgeCount,
        c.internalWeight,
        c.crossCommunityEdgeCount,
        c.crossCommunityWeight,
        c.algorithm.algorithm,
        c.algorithm.algorithmVersion,
        c.graphPolicyVersion,
        c.provenance.pipelineRunId
      )
    )

    def tie(e: CrossCommunityEdge, fromA: Boolean): CrossCommunityTieRow =
      CrossCommunityTieRow(
        if (fromA) e.communityA else e.communityB,
        if (fromA) e.communityB else e.communityA,
        e.windowId,
        e.coauthorEdgeCount,
        e.totalJointPublications,
        if (fromA) e.boundaryResearchersA else e.boundaryResearchersB,
        if (fromA) e.boundaryResearchersB else e.boundaryResearchersA,
        e.representativeCoauthorEdgeIds,
        e.provenance.pipelineRunId
      )
    val tieRows = t.crossCommunityEdges.flatMap(e => Vector(tie(e, true), tie(e, false)))

    val bridgeRows: Vector[BridgeRankingRow] = for {
      b <- t.bridgeMeasures
      measure <- BridgeRankingMeasure.values.toVector
      value <- measureValue(b, measure).toVector
    } yield BridgeRankingRow(
      b.researcherId,
      b.communityId,
      b.windowId,
      measure,
      value,
      b.degree,
      b.crossCommunityDegree,
      b.distinctCommunitiesConnected,
      b.participationCoefficient,
      b.algorithm.algorithm,
      b.algorithm.algorithmVersion,
      b.provenance.pipelineRunId
    )
    val withoutBetweenness =
      t.bridgeMeasures.count(b => Option(b.approximateBetweenness).flatten.isEmpty).toLong

    val componentById = t.components.map(c => (c.componentId, c.windowId) -> c).toMap
    val componentRows: Vector[ComponentRow] = windowedMetrics.flatMap { (m, w) =>
      componentById
        .get((m.componentId, w))
        .map(c =>
          ComponentRow(
            c.componentId,
            m.researcherId,
            w,
            c.size,
            c.edgeCount,
            c.isLargest,
            c.graphPolicyVersion,
            c.provenance.pipelineRunId
          )
        )
        .toVector
    }
    val withoutComponent = (windowedMetrics.size - componentRows.size).toLong

    val componentSummaryRows = t.componentSummaries.map(s =>
      ComponentSummaryRow(
        s.windowId,
        s.researcherCount,
        s.componentCount,
        s.largestComponentId,
        s.largestComponentSize,
        s.largestComponentFraction,
        s.singletonCount,
        s.graphPolicyVersion,
        s.provenance.pipelineRunId
      )
    )

    val deltaRows = t.windowDeltas.map(d =>
      TemporalComparisonRow(
        d.researcherId,
        d.previousWindowId,
        d.nextWindowId,
        d.presence,
        d.distinctCoauthorsDelta,
        d.averageCoauthorsPerPaperDelta,
        d.maxCoauthorsPerPaperDelta,
        d.participationCoefficientDelta,
        d.crossCommunityDegreeDelta,
        d.componentSizePrevious,
        d.componentSizeNext,
        d.inclusionRule,
        d.provenance.pipelineRunId
      )
    )

    for {
      _ <- rowsValid(GraphQueryName.RankResearchersByMetric, ranked)
      _ <- rowsValid(GraphQueryName.CommunityMembers, memberRows)
      _ <- rowsValid(GraphQueryName.CommunitySummaryById, summaryRows)
      _ <- rowsValid(GraphQueryName.CrossCommunityEdgesOfCommunity, tieRows)
      _ <- rowsValid(GraphQueryName.BridgeRanking, bridgeRows)
      _ <- rowsValid(GraphQueryName.ComponentOfResearcher, componentRows)
      _ <- rowsValid(GraphQueryName.ComponentSummaryByWindow, componentSummaryRows)
      _ <- rowsValid(GraphQueryName.TemporalMetricComparison, deltaRows)
    } yield new AnalyticsReadModel(
      graphPolicy,
      identityPolicy,
      Map(
        MetricsWithoutComponent -> withoutComponent,
        MetricsWithoutCoreness -> withoutCoreness,
        BridgeRowsWithoutBetweenness -> withoutBetweenness,
        GraphRefused -> (if (graph.refusal.isDefined) 1L else 0L)
      ),
      ranked
        .groupBy(r => (r.windowId, r.metric.wire))
        .view
        .mapValues(_.sorted(using rankOrder))
        .toMap,
      memberRows
        .groupBy(r => (r.communityId, r.windowId))
        .view
        .mapValues(_.sortBy(_.researcherId)(using Utf8Order.ordering))
        .toMap,
      summaryRows.map(r => (r.communityId, r.windowId) -> r).toMap,
      tieRows
        .groupBy(r => (r.communityId, r.windowId))
        .view
        .mapValues(
          _.sorted(using
            byValueThenId[CrossCommunityTieRow](
              _.totalJointPublications.toDouble,
              _.neighbourCommunityId
            )
          )
        )
        .toMap,
      bridgeRows
        .groupBy(r => (r.windowId, r.measure.wire))
        .view
        .mapValues(_.sorted(using byValueThenId[BridgeRankingRow](_.value, _.researcherId)))
        .toMap,
      componentRows.map(r => (r.researcherId, r.windowId) -> r).toMap,
      componentSummaryRows.map(r => r.windowId -> r).toMap,
      deltaRows.map(r => (r.researcherId, r.previousWindowId, r.nextWindowId) -> r).toMap,
      graph
    )
  }
}
