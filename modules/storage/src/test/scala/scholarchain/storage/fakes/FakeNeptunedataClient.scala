package scholarchain.storage.fakes

import java.util.concurrent.atomic.AtomicInteger

import scala.jdk.CollectionConverters.*

import scholarchain.storage.neptune.{NeptuneGraphModel, NeptuneStatements}
import scholarchain.storage.vectors.VectorMetadataCodec
import software.amazon.awssdk.core.document.Document
import software.amazon.awssdk.services.neptunedata.NeptunedataClient
import software.amazon.awssdk.services.neptunedata.model.{
  ExecuteOpenCypherQueryRequest,
  ExecuteOpenCypherQueryResponse,
  ThrottlingException
}

/**
 * An in-memory implementation of the SDK's own `NeptunedataClient` interface.
 *
 * HOW IT UNDERSTANDS A STATEMENT, AND WHY IT DOES NOT PARSE openCypher. Emulating a graph query
 * engine is not something a test double can honestly do, so this fake dispatches on the STATEMENT
 * IDENTIFIER that every statement in [[NeptuneStatements]] carries in its leading marker comment,
 * and on the bound parameters. What that tests is exactly what a local test can test: that the
 * adapter sends the right statement for the right operation, binds every value as a parameter,
 * classifies existing and absent elements correctly, and keeps its counts. The openCypher TEXT
 * itself is exercised only by the bounded AWS integration tests, which are disabled by default.
 *
 * A statement whose identifier this fake does not know makes the test FAIL, so a new statement
 * cannot reach a cluster without a test being written for it.
 */
final class FakeNeptunedataClient extends NeptunedataClient {
  import FakeNeptunedataClient.*

  /** Nodes by identifier: label and stored properties. */
  val nodes = scala.collection.mutable.LinkedHashMap.empty[String, StoredElement]

  /** Relationships by identifier: type and stored properties. */
  val edges = scala.collection.mutable.LinkedHashMap.empty[String, StoredElement]

  private val remainingFailures = new AtomicInteger(0)
  val calls = scala.collection.mutable.ArrayBuffer.empty[(String, String)]

  def serviceName(): String = "neptunedata"
  def close(): Unit = ()

  /** Makes the next calls fail with a retryable throttle. */
  def failNextCalls(times: Int): Unit = remainingFailures.set(times)

  /** How many statements of one identifier were sent. */
  def callCount(statementId: String): Int = calls.count(_._1 == statementId)

  override def executeOpenCypherQuery(
      request: ExecuteOpenCypherQueryRequest
  ): ExecuteOpenCypherQueryResponse = {
    if (remainingFailures.getAndDecrement() > 0) throw throttled()
    val statement = request.openCypherQuery
    val identifier = NeptuneStatements
      .identifierOf(statement)
      .getOrElse(
        throw new IllegalArgumentException(
          "the statement carries no sc: marker, so the fake cannot dispatch on it"
        )
      )
    val parameters: Map[String, ujson.Value] = ujson.read(request.parameters).obj.toMap
    calls.append(identifier -> request.parameters)
    val rows: Vector[ujson.Obj] = identifier match {
      case NeptuneStatements.NodeExistsId => existing(nodes, parameters)
      case NeptuneStatements.EdgeExistsId => existing(edges, parameters)
      case NeptuneStatements.NodeMergeId => merge(nodes, parameters, statement, isNode = true)
      case NeptuneStatements.EdgeMergeId => merge(edges, parameters, statement, isNode = false)
      case id
          if id == NeptuneStatements.readId(
            scholarchain.core.ports.GraphQueryName.WorksSupportingCoauthorEdge
          ) =>
        val edgeId = parameters("edgeId").str
        edges
          .get(edgeId)
          .toVector
          .map(stored =>
            ujson.Obj(
              "edgeId" -> ujson.Str(edgeId),
              "supportingRecordIds" -> ujson.Str(
                stored.properties
                  .get(NeptuneGraphModel.SupportingRecordIdsProperty)
                  .map(_.str)
                  .getOrElse("")
              ),
              "evidencePointer" -> ujson.Str(
                stored.properties
                  .get(NeptuneGraphModel.EvidencePointerProperty)
                  .map(_.str)
                  .getOrElse("")
              ),
              "jointPublicationCount" ->
                stored.properties.getOrElse("jointPublicationCount", ujson.Num(0))
            )
          )
      case id
          if id == NeptuneStatements.readId(
            scholarchain.core.ports.GraphQueryName.CoauthorEdgeBetween
          ) =>
        val a = parameters("researcherIdA").str
        val b = parameters("researcherIdB").str
        val window = parameters("windowId").str
        edges.toVector
          .filter((_, stored) =>
            stored.endpoints.contains(a) && stored.endpoints.contains(b) &&
              stored.properties
                .get(NeptuneGraphModel.WindowIdProperty)
                .exists(_.str == window)
          )
          .map((edgeId, stored) =>
            ujson.Obj(
              "edgeId" -> ujson.Str(edgeId),
              "jointPublicationCount" ->
                stored.properties.getOrElse("jointPublicationCount", ujson.Num(0)),
              "evidencePointer" -> ujson.Str(
                stored.properties
                  .get(NeptuneGraphModel.EvidencePointerProperty)
                  .map(_.str)
                  .getOrElse("")
              )
            )
          )
      case id
          if id == NeptuneStatements.readId(
            scholarchain.core.ports.GraphQueryName.NodeById
          ) =>
        val nodeId = parameters("nodeId").str
        nodes
          .get(nodeId)
          .toVector
          .map(stored =>
            ujson.Obj(
              "nodeId" -> ujson.Str(nodeId),
              "nodeLabel" -> stored.properties
                .getOrElse(NeptuneGraphModel.NodeLabelProperty, ujson.Str("")),
              "contentHash" -> stored.properties
                .getOrElse(NeptuneGraphModel.ContentHashProperty, ujson.Str("")),
              "provenanceDepth" -> stored.properties
                .getOrElse(NeptuneGraphModel.ProvenanceDepthProperty, ujson.Str(""))
            )
          )
      case other =>
        throw new IllegalArgumentException(
          s"the fake does not implement the statement '$other'; add it here and test it"
        )
    }
    ExecuteOpenCypherQueryResponse.builder
      .results(
        VectorMetadataCodec.jsonToDocument(
          ujson.Obj("results" -> ujson.Arr.from(rows.map(r => r: ujson.Value)))
        )
      )
      .build
  }

  private def existing(
      store: scala.collection.mutable.LinkedHashMap[String, StoredElement],
      parameters: Map[String, ujson.Value]
  ): Vector[ujson.Obj] =
    parameters("ids").arr.toVector
      .map(_.str)
      .flatMap(id =>
        store
          .get(id)
          .map(stored =>
            ujson.Obj(
              "id" -> ujson.Str(id),
              "contentHash" -> stored.properties
                .getOrElse(NeptuneGraphModel.ContentHashProperty, ujson.Str(""))
            )
          )
      )

  /** Creates the absent elements, exactly as `MERGE ... ON CREATE SET` would. */
  private def merge(
      store: scala.collection.mutable.LinkedHashMap[String, StoredElement],
      parameters: Map[String, ujson.Value],
      statement: String,
      isNode: Boolean
  ): Vector[ujson.Obj] = {
    val label = labelOf(statement)
    parameters("rows").arr.toVector.flatMap { row =>
      val fields = row.obj
      val identifier =
        if (isNode) fields(NeptuneGraphModel.NodeIdProperty).str
        else fields(NeptuneGraphModel.EdgeIdProperty).str
      val properties = fields("properties").obj.toMap
      val endpoints =
        if (isNode) Vector(identifier)
        else Vector(fields("fromId").str, fields("toId").str)
      // An edge is created only when both endpoint nodes exist: the statement MATCHes them.
      val endpointsPresent = isNode || endpoints.forall(nodes.contains)
      if (!endpointsPresent) Vector.empty
      else {
        if (!store.contains(identifier))
          store.update(identifier, StoredElement(label, properties, endpoints))
        Vector(
          ujson.Obj(
            "id" -> ujson.Str(identifier),
            "contentHash" -> store(identifier).properties
              .getOrElse(NeptuneGraphModel.ContentHashProperty, ujson.Str(""))
          )
        )
      }
    }
  }
}

object FakeNeptunedataClient {

  /** One stored element: its label, its properties, and its endpoint identifiers. */
  final case class StoredElement(
      label: String,
      properties: Map[String, ujson.Value],
      endpoints: Vector[String]
  )

  /** The label a merge or exists statement names, read back from the statement text. */
  def labelOf(statement: String): String = {
    val marker = statement.indexOf(':', statement.indexOf("*/"))
    if (marker < 0) ""
    else
      statement
        .substring(marker + 1)
        .takeWhile(c => c.isLetterOrDigit || c == '_')
        .trim
  }

  def throttled(): ThrottlingException =
    ThrottlingException.builder
      .message("the fake throttled the graph")
      .statusCode(429)
      .awsErrorDetails(
        software.amazon.awssdk.awscore.exception.AwsErrorDetails.builder
          .errorCode("ThrottlingException")
          .errorMessage("slow down")
          .serviceName("neptunedata")
          .build
      )
      .build
      .asInstanceOf[ThrottlingException]
}
