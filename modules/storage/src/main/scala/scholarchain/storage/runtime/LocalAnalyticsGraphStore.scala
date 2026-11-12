package scholarchain.storage.runtime

import scholarchain.core.model.{GraphEdge, GraphNode}
import scholarchain.core.ports.*
import scholarchain.storage.LogicalResourceName

/**
 * A local, in-memory [[GraphStorePort]] for the runtime: the eight Phase 9 runtime queries are
 * answered by an [[AnalyticsReadModel]] built from the Spark export tables, and every other query
 * and every upsert goes to `delegate` when one is given (for example a `NeptuneGraphStore` over a
 * local fake), and is otherwise refused as an invalid request.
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
    else delegate.fold(Left(refused(request.query.wire)))(_.read(request))

  def upsertNodes(nodes: Vector[GraphNode]): StorageResult[GraphUpsertResult] =
    delegate.fold(Left(refused("a node upsert")))(_.upsertNodes(nodes))

  def upsertEdges(edges: Vector[GraphEdge]): StorageResult[GraphUpsertResult] =
    delegate.fold(Left(refused("an edge upsert")))(_.upsertEdges(edges))
}
