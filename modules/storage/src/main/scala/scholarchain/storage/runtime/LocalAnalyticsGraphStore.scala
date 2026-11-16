package scholarchain.storage.runtime

import scholarchain.core.model.{GraphEdge, GraphNode}
import scholarchain.core.ports.*
import scholarchain.storage.LogicalResourceName

/**
 * A local, in-memory [[GraphStorePort]] for the runtime: the eight Phase 9 runtime queries are
 * answered by an [[AnalyticsReadModel]] built from the Spark export tables, and the read templates
 * NODE_BY_ID, COAUTHORS_OF_RESEARCHER, COAUTHOR_EDGE_BETWEEN, WORKS_SUPPORTING_COAUTHOR_EDGE and
 * SHORTEST_COAUTHOR_PATH by the [[CoauthorGraph]] of the same model (the NODES and COAUTHOR_EDGES
 * tables) when no delegate is given and those tables were loaded. Every other query and every
 * upsert goes to `delegate` when one is given (for example a `NeptuneGraphStore` over a local
 * fake), and is otherwise refused as an invalid request.
 *
 * This is the local realisation of the runtime graph reads (no cloud). The cloud realisation is the
 * Neptune adapter reading the analytic projection, which no loader writes yet
 * ([[scholarchain.storage.neptune.NeptuneGraphModel.RuntimeProjection]]).
 *
 * It accepts only a [[GraphRead]], so every parameter is already checked against the core
 * declaration, and it never builds query text.
 */
final class LocalAnalyticsGraphStore(
    val graphName: String,
    model: AnalyticsReadModel,
    delegate: Option[GraphStorePort] = None
) extends GraphStorePort {

  // The graph name becomes StorageError.resource, so an endpoint or ARN is refused here, once.
  LogicalResourceName.require(graphName, "graphName")

  private def refused(what: String): StorageError =
    StorageError.invalidRequest(
      graphName,
      s"$what is not available: this local store answers only the runtime analysis queries and " +
        "has no underlying graph store"
    )

  def read(request: GraphRead): StorageResult[GraphResult] =
    if (request == null) Left(StorageError.invalidRequest(graphName, "the read is missing"))
    else if (request.query.isRuntimeQuery) model.answer(request)
    // A delegate, when given, holds the authoritative graph and keeps answering the graph templates.
    else if (delegate.isEmpty && model.graph.serves(request.query))
      answerGraph(request)
    else delegate.fold(Left(refused(request.query.wire)))(_.read(request))

  private def answerGraph(request: GraphRead): StorageResult[GraphResult] =
    model.graph
      .select(request.query, request.parameters, request.limit)
      .left
      .map(StorageError.invalidRequest(AnalyticsReadModel.Resource, _))
      .map((rows, truncated) => GraphResult(request.query, rows, truncated))

  def upsertNodes(nodes: Vector[GraphNode]): StorageResult[GraphUpsertResult] =
    delegate.fold(Left(refused("a node upsert")))(_.upsertNodes(nodes))

  def upsertEdges(edges: Vector[GraphEdge]): StorageResult[GraphUpsertResult] =
    delegate.fold(Left(refused("an edge upsert")))(_.upsertEdges(edges))
}
