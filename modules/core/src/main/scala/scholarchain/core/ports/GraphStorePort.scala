package scholarchain.core.ports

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

/** One declared parameter of a named graph query. */
final case class GraphParamSpec(name: String, kind: GraphValueKind)

/**
 * The named read queries the graph store answers. A caller picks a NAME and supplies PARAMETERS;
 * the query text belongs to the adapter, which binds the parameters as openCypher parameters.
 *
 * That is the whole point of this enum: the port offers no field in which query text can travel, so
 * a concatenated query cannot be expressed through it, by an agent or by a human. Adding a query is
 * a core change with a reviewed diff, not a string built at a call site.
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

  def parameterNames: Vector[String] = parameters.map(_.name)
}

object GraphQueryName {
  given ReadWriter[GraphQueryName] = Codecs.wireEnum("GraphQueryName", values)
}

/**
 * One parameterized read: a named query, its bound parameters and a row bound. The constructor is
 * private; [[GraphRead.of]] is the only way to build one, and it refuses a missing parameter, an
 * unknown parameter and a parameter of the wrong kind.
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
      if (missing.nonEmpty) Left(s"${query.wire} needs parameters: ${missing.mkString(", ")}")
      else if (unknown.nonEmpty)
        Left(s"${query.wire} has no parameters: ${unknown.mkString(", ")}")
      else if (wrongKind.nonEmpty) Left(wrongKind.mkString("; "))
      else Right(new GraphRead(query, parameters, limit))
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
