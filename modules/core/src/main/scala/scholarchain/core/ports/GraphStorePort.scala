package scholarchain.core.ports

import scholarchain.core.ids.IdKind
import scholarchain.core.json.{Codecs, WireEnum}
import scholarchain.core.model.{GraphEdge, GraphNode, IdempotencyCounts, LoadRejection}
import scholarchain.core.validation.{ErrorCode, Validator}
import scholarchain.core.validation.Rules.*
import upickle.default.ReadWriter

/** The value kinds a graph query parameter or a result column may hold. */
enum GraphValueKind(val wire: String) extends WireEnum {
  case Text extends GraphValueKind("TEXT")
  case Integral extends GraphValueKind("INTEGRAL")
  case Decimal extends GraphValueKind("DECIMAL")
  case Flag extends GraphValueKind("FLAG")
}

object GraphValueKind {
  given ReadWriter[GraphValueKind] = Codecs.wireEnum("GraphValueKind", values)
}

/** A typed graph value: a query parameter, or one column of one result row. */
enum GraphValue {
  case Text(value: String)
  case Integral(value: Long)
  case Decimal(value: Double)
  case Flag(value: Boolean)

  def kind: GraphValueKind = this match {
    case Text(_) => GraphValueKind.Text
    case Integral(_) => GraphValueKind.Integral
    case Decimal(_) => GraphValueKind.Decimal
    case Flag(_) => GraphValueKind.Flag
  }

  /** The value rendered as text, for a report or a row-to-record conversion. */
  def render: String = this match {
    case Text(v) => v
    case Integral(v) => v.toString
    case Decimal(v) => v.toString
    case Flag(v) => v.toString
  }
}

/**
 * One declared parameter of a named graph query.
 *
 * The three optional constraints (Phase 9, additive) narrow what a value may be, beyond its kind.
 * [[GraphRead.of]] refuses a value that breaks one. The Phase 7 queries declare none, so their
 * behaviour is unchanged; every Phase 9 query declares at least one per parameter.
 *
 * @param idKind
 *   a TEXT value must be a well-formed stable identifier of this kind
 * @param allowedText
 *   when non-empty, a TEXT value must be one of these exact strings (a closed allowlist)
 * @param integralRange
 *   an INTEGRAL value must lie in this closed range
 */
final case class GraphParamSpec(
    name: String,
    kind: GraphValueKind,
    idKind: Option[IdKind] = None,
    allowedText: Vector[String] = Vector.empty,
    integralRange: Option[(Long, Long)] = None
) {

  /** Why `value` breaks a declared constraint, or None. The kind is checked separately. */
  def violation(value: GraphValue): Option[String] = value match {
    case GraphValue.Text(v) if idKind.exists(k => !k.isValid(v)) =>
      Some(s"$name is not a valid ${idKind.get.label}")
    case GraphValue.Text(v) if allowedText.nonEmpty && !allowedText.contains(v) =>
      Some(s"$name must be one of ${allowedText.mkString(", ")}")
    case GraphValue.Integral(v) if integralRange.exists((lo, hi) => v < lo || v > hi) =>
      val (lo, hi) = integralRange.get
      Some(s"$name must be in [$lo, $hi], got $v")
    case _ => None
  }
}

/** Constructors of constrained parameter declarations, used by the Phase 9 queries. */
private[ports] object Param {
  def id(name: String, kind: IdKind): GraphParamSpec =
    GraphParamSpec(name, GraphValueKind.Text, idKind = Some(kind))
  def oneOf(name: String, allowed: Vector[String]): GraphParamSpec =
    GraphParamSpec(name, GraphValueKind.Text, allowedText = allowed)
  def window(name: String): GraphParamSpec = id(name, IdKind.Window)
}

/**
 * The named read queries the graph store answers. A caller picks a NAME and supplies PARAMETERS;
 * the query text belongs to the adapter, which binds the parameters as openCypher parameters.
 *
 * That is the whole point of this enum: the port offers no field in which query text can travel, so
 * a concatenated query cannot be expressed through it, by an agent or by a human. Adding a query is
 * a core change with a reviewed diff, not a string built at a call site.
 *
 * PHASE 9 ADDITIONS (human decision 4 of Phase 9: reviewed, read-only, parameterized, bounded). The
 * last eight names serve the runtime agents. Each declares a constrained type for every parameter
 * (an identifier kind or a closed allowlist), a row bound of [[GraphQueryName.RuntimeMaxRows]], and
 * its result columns and row order in [[GraphQueries]], whose typed parameter builders are the
 * intended way to call them. A metric or measure NAME travels as an allowlisted value: the adapter
 * selects a fixed statement per allowed value and never interpolates the value into query text. The
 * rows come from the Phase 6 analytics tables (metrics, components, communities, cross-community
 * edges, bridge measures, window deltas); where the adapter holds them is the adapter's business.
 */
enum GraphQueryName(val wire: String, val parameters: Vector[GraphParamSpec]) extends WireEnum {
  case NodeById
      extends GraphQueryName(
        "NODE_BY_ID",
        Vector(GraphParamSpec("nodeId", GraphValueKind.Text))
      )
  case EdgeById
      extends GraphQueryName(
        "EDGE_BY_ID",
        Vector(GraphParamSpec("edgeId", GraphValueKind.Text))
      )
  case ResearcherById
      extends GraphQueryName(
        "RESEARCHER_BY_ID",
        Vector(GraphParamSpec("researcherId", GraphValueKind.Text))
      )
  case CoauthorsOfResearcher
      extends GraphQueryName(
        "COAUTHORS_OF_RESEARCHER",
        Vector(
          GraphParamSpec("researcherId", GraphValueKind.Text),
          GraphParamSpec("windowId", GraphValueKind.Text)
        )
      )
  case CoauthorEdgeBetween
      extends GraphQueryName(
        "COAUTHOR_EDGE_BETWEEN",
        Vector(
          GraphParamSpec("researcherIdA", GraphValueKind.Text),
          GraphParamSpec("researcherIdB", GraphValueKind.Text),
          GraphParamSpec("windowId", GraphValueKind.Text)
        )
      )
  case ShortestCoauthorPath
      extends GraphQueryName(
        "SHORTEST_COAUTHOR_PATH",
        Vector(
          GraphParamSpec("fromResearcherId", GraphValueKind.Text),
          GraphParamSpec("toResearcherId", GraphValueKind.Text),
          GraphParamSpec("windowId", GraphValueKind.Text),
          GraphParamSpec("maxHops", GraphValueKind.Integral)
        )
      )
  case WorksSupportingCoauthorEdge
      extends GraphQueryName(
        "WORKS_SUPPORTING_COAUTHOR_EDGE",
        Vector(GraphParamSpec("edgeId", GraphValueKind.Text))
      )
  case ResearcherMetricsById
      extends GraphQueryName(
        "RESEARCHER_METRICS_BY_ID",
        Vector(
          GraphParamSpec("researcherId", GraphValueKind.Text),
          GraphParamSpec("windowId", GraphValueKind.Text)
        )
      )

  // ---- Phase 9: runtime analysis queries (see the enum doc and GraphQueries) ----------------------

  /** Researchers of one window ordered by one allowlisted per-researcher metric. */
  case RankResearchersByMetric
      extends GraphQueryName(
        "RANK_RESEARCHERS_BY_METRIC",
        Vector(
          Param.window("windowId"),
          Param.oneOf("metric", RankingMetrics.all.map(_.wire))
        )
      )

  /** The members of one community of one window. */
  case CommunityMembers
      extends GraphQueryName(
        "COMMUNITY_MEMBERS",
        Vector(Param.id("communityId", IdKind.Community), Param.window("windowId"))
      )

  /** The summary row of one community of one window. */
  case CommunitySummaryById
      extends GraphQueryName(
        "COMMUNITY_SUMMARY_BY_ID",
        Vector(Param.id("communityId", IdKind.Community), Param.window("windowId"))
      )

  /** The aggregated ties from one community to each neighbouring community of the same window. */
  case CrossCommunityEdgesOfCommunity
      extends GraphQueryName(
        "CROSS_COMMUNITY_EDGES_OF_COMMUNITY",
        Vector(Param.id("communityId", IdKind.Community), Param.window("windowId"))
      )

  /** Researchers of one window ordered by one allowlisted bridge measure. */
  case BridgeRanking
      extends GraphQueryName(
        "BRIDGE_RANKING",
        Vector(
          Param.window("windowId"),
          Param.oneOf("measure", BridgeRankingMeasure.values.toVector.map(_.wire))
        )
      )

  /** The connected component one researcher belongs to in one window. */
  case ComponentOfResearcher
      extends GraphQueryName(
        "COMPONENT_OF_RESEARCHER",
        Vector(Param.id("researcherId", IdKind.Researcher), Param.window("windowId"))
      )

  /** The component statistics of one window. */
  case ComponentSummaryByWindow
      extends GraphQueryName("COMPONENT_SUMMARY_BY_WINDOW", Vector(Param.window("windowId")))

  /**
   * How one researcher's metrics changed between two windows (the WindowDelta row). The previous
   * window must end before the next one starts; [[GraphRead.of]] checks it.
   */
  case TemporalMetricComparison
      extends GraphQueryName(
        "TEMPORAL_METRIC_COMPARISON",
        Vector(
          Param.id("researcherId", IdKind.Researcher),
          Param.window("previousWindowId"),
          Param.window("nextWindowId")
        )
      )

  def parameterNames: Vector[String] = parameters.map(_.name)

  /**
   * True for the Phase 9 runtime queries, which are bounded by [[GraphQueryName.RuntimeMaxRows]].
   */
  def isRuntimeQuery: Boolean = GraphQueryName.RuntimeQueries.contains(this)

  /** The largest row bound a read of this query may ask for. */
  def maxRows: Int = if (isRuntimeQuery) GraphQueryName.RuntimeMaxRows else GraphRead.MaxLimit
}

object GraphQueryName {
  given ReadWriter[GraphQueryName] = Codecs.wireEnum("GraphQueryName", values)

  /** Row bound of every Phase 9 runtime query. */
  val RuntimeMaxRows = 1000

  /** The Phase 9 runtime queries. */
  lazy val RuntimeQueries: Set[GraphQueryName] = Set(
    RankResearchersByMetric,
    CommunityMembers,
    CommunitySummaryById,
    CrossCommunityEdgesOfCommunity,
    BridgeRanking,
    ComponentOfResearcher,
    ComponentSummaryByWindow,
    TemporalMetricComparison
  )
}

/**
 * One parameterized read: a named query, its bound parameters and a row bound. The constructor is
 * private; [[GraphRead.of]] is the only way to build one, and it refuses a missing parameter, an
 * unknown parameter, a parameter of the wrong kind, a value that breaks a declared constraint
 * ([[GraphParamSpec.violation]]), a row bound above [[GraphQueryName.maxRows]], and, for
 * [[GraphQueryName.TemporalMetricComparison]], a window pair whose previous window does not end
 * before the next one starts.
 */
final case class GraphRead private (
    query: GraphQueryName,
    parameters: Map[String, GraphValue],
    limit: Int
)

object GraphRead {
  val MaxLimit = 10000

  /** Builds a read, checking the parameters against the query's declaration. */
  def of(
      query: GraphQueryName,
      parameters: Map[String, GraphValue],
      limit: Int
  ): Either[String, GraphRead] =
    if (query == null) Left("query is missing")
    else if (parameters == null) Left("parameters are missing")
    else if (limit < 1 || limit > MaxLimit) Left(s"limit must be in [1, $MaxLimit], got $limit")
    else {
      val declared = query.parameters.map(p => p.name -> p.kind).toMap
      val missing = declared.keySet.diff(parameters.keySet).toVector.sorted
      val unknown = parameters.keySet.diff(declared.keySet).toVector.sorted
      val wrongKind = parameters.toVector
        .sortBy(_._1)
        .collect {
          case (name, value) if declared.get(name).exists(k => value == null || value.kind != k) =>
            s"$name must be ${declared(name).wire}"
        }
      lazy val specs = query.parameters.map(p => p.name -> p).toMap
      lazy val violations = parameters.toVector
        .sortBy(_._1)
        .flatMap((name, value) => specs(name).violation(value))
      if (missing.nonEmpty) Left(s"${query.wire} needs parameters: ${missing.mkString(", ")}")
      else if (unknown.nonEmpty)
        Left(s"${query.wire} has no parameters: ${unknown.mkString(", ")}")
      else if (wrongKind.nonEmpty) Left(wrongKind.mkString("; "))
      else if (violations.nonEmpty) Left(s"${query.wire}: ${violations.mkString("; ")}")
      else if (limit > query.maxRows)
        Left(s"${query.wire} limit must be in [1, ${query.maxRows}], got $limit")
      else
        crossParameterViolation(query, parameters) match {
          case Some(v) => Left(s"${query.wire}: $v")
          case None => Right(new GraphRead(query, parameters, limit))
        }
    }

  /** Constraints between two parameters of one query. */
  private def crossParameterViolation(
      query: GraphQueryName,
      parameters: Map[String, GraphValue]
  ): Option[String] =
    if (query != GraphQueryName.TemporalMetricComparison) None
    else
      (parameters.get("previousWindowId"), parameters.get("nextWindowId")) match {
        case (Some(GraphValue.Text(p)), Some(GraphValue.Text(n))) =>
          scholarchain.core.model.WindowPairKey.of(p, n).left.toOption
        case _ => Some("previousWindowId and nextWindowId are required")
      }
}

/** One result row: column name to typed value. */
final case class GraphRow(values: Map[String, GraphValue]) {
  def text(column: String): Option[String] = values.get(column).collect { case GraphValue.Text(v) =>
    v
  }
  def integral(column: String): Option[Long] = values.get(column).collect {
    case GraphValue.Integral(v) => v
  }

  /** A DECIMAL column; an INTEGRAL value is widened, since a store may return 2 for 2.0. */
  def decimal(column: String): Option[Double] = values.get(column).collect {
    case GraphValue.Decimal(v) => v
    case GraphValue.Integral(v) => v.toDouble
  }
  def flag(column: String): Option[Boolean] = values.get(column).collect {
    case GraphValue.Flag(v) => v
  }
}

/**
 * The rows one read returned.
 *
 * @param truncated
 *   true when the store had more rows than the read's limit, so the answer is incomplete and must
 *   be reported as bounded rather than complete
 */
final case class GraphResult(query: GraphQueryName, rows: Vector[GraphRow], truncated: Boolean)

object GraphResult {
  given Validator[GraphResult] = Validator.instance { r =>
    present(r.query, "query") ++ present(r.rows, "rows")
  }
}

/** What an upsert batch did, and every element it refused. */
final case class GraphUpsertResult(
    graphName: String,
    requested: Long,
    outcomes: IdempotencyCounts,
    rejected: Vector[LoadRejection]
) {

  /** True when the batch wrote nothing, refused nothing, and found every element unchanged. */
  def isNoOp: Boolean =
    Option(rejected).forall(_.isEmpty) && outcomes.isNoOp && outcomes.unchanged == requested
}

object GraphUpsertResult {
  given Validator[GraphUpsertResult] = Validator.instance { r =>
    nonBlank(r.graphName, "graphName") ++ nonNegative(r.requested, "requested") ++
      nested(r.outcomes, "outcomes") ++ eachNested(r.rejected, "rejected") ++
      (if (r.outcomes == null || r.rejected == null) ok
       else
         check(
           r.outcomes.total + r.rejected.size.toLong == r.requested,
           "outcomes",
           ErrorCode.Invariant,
           "every requested element is written or rejected"
         ))
  }
}

/**
 * The property graph: the exact coauthorship graph and the context nodes around it.
 *
 * READS ARE PARAMETERIZED ONLY. A caller names a [[GraphQueryName]] and binds its parameters; no
 * port method accepts query text. The adapter owns the openCypher text for each name and binds
 * every value as a parameter.
 *
 * WRITES ARE IDEMPOTENT UPSERTS BY STABLE IDENTIFIER. `upsertNodes` keys on [[GraphNode.nodeId]]
 * and `upsertEdges` on [[GraphEdge.edgeId]], both produced by [[scholarchain.core.ids.StableIds]],
 * so the graph the loader produces is a function of the Spark output and loading the same batch
 * twice changes nothing. An element whose key is present with DIFFERENT content is an
 * [[scholarchain.core.model.IdempotencyOutcome.Conflict]] and is reported, not overwritten: a
 * changed node under an unchanged identifier means an upstream identity change, which a human
 * decides about.
 *
 * WHAT AN EDGE MUST CARRY. For the coauthorship evidence gate, an adapter stores every
 * [[GraphEdge.supportingRecordIds]] value and the properties of [[GraphEdge.CoauthorProperties]]
 * (`coauthorEdgeId`, `jointPublicationCount`, `firstCollaborationYear`, `lastCollaborationYear`,
 * `windowStartYear`, `windowEndYear`) so that [[GraphQueryName.WorksSupportingCoauthorEdge]] can
 * answer which works support a COAUTHORED_WITH edge. A coauthor edge that cannot be traced to its
 * supporting works fails the Phase 7 gate.
 *
 * READ-ONLY RUNTIME ACCESS. A runtime service composes only `read`; the credential wiring that
 * makes that read-only is the adapter's and the infrastructure's business and never appears here.
 */
trait GraphStorePort {

  /** The logical graph this port writes to and reads from (from configuration). */
  def graphName: String

  /** Runs one named, parameterized read. */
  def read(request: GraphRead): StorageResult[GraphResult]

  /** Upserts nodes by `nodeId`; at most [[GraphStorePort.MaxUpsertBatch]] per call. */
  def upsertNodes(nodes: Vector[GraphNode]): StorageResult[GraphUpsertResult]

  /** Upserts edges by `edgeId`; at most [[GraphStorePort.MaxUpsertBatch]] per call. */
  def upsertEdges(edges: Vector[GraphEdge]): StorageResult[GraphUpsertResult]
}

object GraphStorePort {

  /** Largest upsert batch; a larger batch is an invalid request. */
  val MaxUpsertBatch = 500
}
