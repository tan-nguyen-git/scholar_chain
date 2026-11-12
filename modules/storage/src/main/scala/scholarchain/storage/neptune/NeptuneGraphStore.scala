package scholarchain.storage.neptune

import scala.collection.mutable
import scala.jdk.CollectionConverters.*

import scholarchain.core.model.{
  GraphEdge,
  IdempotencyCounts,
  LoadRejection,
  LoadRejectionReason,
  SafeText
}
import scholarchain.core.ports.*
import scholarchain.storage.{AwsFailures, LogicalResourceName, ProvenanceDepth, Retry, RetryPolicy}
import software.amazon.awssdk.core.document.Document
import software.amazon.awssdk.services.neptunedata.NeptunedataClient
import software.amazon.awssdk.services.neptunedata.model.ExecuteOpenCypherQueryRequest

/**
 * The property graph over the AWS SDK v2 synchronous `neptunedata` client.
 *
 * READS ARE PARAMETERIZED, ALWAYS. A caller names a [[GraphQueryName]] and binds its parameters;
 * the statement text lives in [[NeptuneStatements]] and nothing a caller supplies ever becomes part
 * of it. The only text interpolated into a statement is a node label or a relationship type from a
 * closed core enum, because openCypher cannot parameterize one.
 *
 * WRITES ARE CLASSIFY-THEN-CREATE. An upsert never overwrites:
 *   1. the batch is checked for duplicate identifiers and for the contract of each element;
 *   2. the stored content hash of each identifier is read in ONE statement per label;
 *   3. a present identifier with the same hash is [[IdempotencyOutcome.Unchanged]] and is not sent;
 *      a present identifier with another hash is [[IdempotencyOutcome.Conflict]], is reported, and
 *      the stored element is left untouched;
 *   4. only the absent identifiers are sent, with `MERGE ... ON CREATE SET`, so a retry of the same
 *      batch cannot double-write and a race cannot duplicate an element.
 *
 * IDENTIFIERS ARE THE SPARK IDENTIFIERS. Nothing here derives a new identifier. `nodeId` and
 * `edgeId` are stored exactly as the Spark output carries them, and the core validators recompute
 * both from the element's own content on decode, so an output with a stale edge-identifier formula
 * is refused at the row source rather than loaded under the wrong key.
 *
 * EVIDENCE. A COAUTHORED_WITH edge is written only when it carries its supporting record
 * identifiers, the six coauthor properties and an integer window
 * ([[NeptuneGraphModel.rejectionFor]] ). The supporting identifiers are stored as one delimited
 * string and the evidence pointer beside them, so [[GraphQueryName.WorksSupportingCoauthorEdge]]
 * can always answer which works support an edge.
 *
 * PROVENANCE. Every stored element carries `sourceRunId` (the run that PRODUCED it), `loadRunId`
 * (the run that loaded it), its transformation and its [[ProvenanceDepth]]. Snapshot-level
 * references such as `j09-export:<hadoop run id>` are NEVER written under
 * [[NeptuneGraphModel.SourceRecordIdsProperty]]: that property holds only resolvable source record
 * identifiers, and the depth property says when there are none.
 */
final class NeptuneGraphStore(
    val graphName: String,
    client: NeptunedataClient,
    loadRunId: String,
    retryPolicy: RetryPolicy = RetryPolicy.default
) extends GraphStorePort {
  import NeptuneGraphStore.*

  // The graph name becomes StorageError.resource, so an endpoint or ARN is refused here, once.
  LogicalResourceName.require(graphName, "graphName")

  private val retry = new Retry(retryPolicy)

  def read(request: GraphRead): StorageResult[GraphResult] =
    if (request == null) Left(StorageError.invalidRequest(graphName, "the read is missing"))
    else {
      val statement = NeptuneStatements.readStatement(request.query)
      // A runtime query asks for ONE row more than its bound, so `truncated` is exact: true only
      // when the store really had more rows, and the extra row is never returned. The Phase 7
      // queries keep their original rule (a full page counts as truncated).
      val runtime = request.query.isRuntimeQuery
      val sentLimit = if (runtime) request.limit + 1 else request.limit
      val parameters = ujson.Obj.from(
        request.parameters.toVector.map((name, value) => name -> graphValueToJson(value)) :+
          ("limit" -> (ujson.Num(sentLimit.toDouble): ujson.Value))
      )
      retry(execute(statement, ujson.write(parameters), NeptuneStatements.readId(request.query)))
        .map { rows =>
          if (runtime)
            GraphResult(request.query, rows.take(request.limit), rows.size > request.limit)
          else {
            val expanded =
              if (request.query == GraphQueryName.WorksSupportingCoauthorEdge)
                expandSupportingWorks(rows)
              else rows
            GraphResult(request.query, expanded, rows.size >= request.limit)
          }
        }
    }

  def upsertNodes(nodes: Vector[scholarchain.core.model.GraphNode]): StorageResult[
    GraphUpsertResult
  ] =
    upsert(
      elements = nodes,
      identifierOf = n => n.nodeId,
      labelOf = n => NeptuneGraphModel.labelOf(n),
      contentHashOf = n => NeptuneGraphModel.contentHashOf(n),
      rejectionOf = (index, n) => NeptuneGraphModel.rejectionFor(index, n),
      existsStatement = NeptuneStatements.nodeExistsStatement,
      existsId = NeptuneStatements.NodeExistsId,
      mergeStatement = NeptuneStatements.nodeMergeStatement,
      mergeId = NeptuneStatements.NodeMergeId,
      knownLabel = NeptuneGraphModel.isKnownNodeLabel,
      rowOf = nodeRow
    )

  def upsertEdges(edges: Vector[GraphEdge]): StorageResult[GraphUpsertResult] =
    upsert(
      elements = edges,
      identifierOf = e => e.edgeId,
      labelOf = e => NeptuneGraphModel.typeOf(e),
      contentHashOf = e => NeptuneGraphModel.contentHashOf(e),
      rejectionOf = (index, e) => NeptuneGraphModel.rejectionFor(index, e),
      existsStatement = NeptuneStatements.edgeExistsStatement,
      existsId = NeptuneStatements.EdgeExistsId,
      mergeStatement = NeptuneStatements.edgeMergeStatement,
      mergeId = NeptuneStatements.EdgeMergeId,
      knownLabel = NeptuneGraphModel.isKnownEdgeType,
      rowOf = edgeRow
    )

  // ---- the shared upsert ------------------------------------------------------------------------

  private def upsert[A](
      elements: Vector[A],
      identifierOf: A => String,
      labelOf: A => String,
      contentHashOf: A => String,
      rejectionOf: (Long, A) => Option[LoadRejection],
      existsStatement: String => String,
      existsId: String,
      mergeStatement: String => String,
      mergeId: String,
      knownLabel: String => Boolean,
      rowOf: A => ujson.Obj
  ): StorageResult[GraphUpsertResult] = {
    val batch = Option(elements).getOrElse(Vector.empty)
    if (batch.size > GraphStorePort.MaxUpsertBatch)
      Left(
        StorageError.invalidRequest(
          graphName,
          s"a batch holds at most ${GraphStorePort.MaxUpsertBatch} elements, got ${batch.size}"
        )
      )
    else {
      val rejected = mutable.ArrayBuffer.empty[LoadRejection]
      val accepted = mutable.ArrayBuffer.empty[(Long, A)]
      val seen = mutable.HashSet.empty[String]
      batch.zipWithIndex.foreach { (element, position) =>
        val index = position.toLong
        rejectionOf(index, element) match {
          case Some(rejection) => rejected.append(rejection)
          case None =>
            val identifier = identifierOf(element)
            val label = labelOf(element)
            if (!seen.add(identifier))
              rejected.append(
                LoadRejection(
                  index,
                  Option(identifier),
                  LoadRejectionReason.DuplicateKey,
                  "the same identifier appears twice in one batch"
                )
              )
            else if (!knownLabel(label))
              rejected.append(
                LoadRejection(
                  index,
                  Option(identifier),
                  LoadRejectionReason.ValidationFailure,
                  s"'${SafeText.sanitize(String.valueOf(label))}' is not a graph label this " +
                    "adapter writes"
                )
              )
            else accepted.append(index -> element)
        }
      }
      val byLabel = accepted.toVector.groupBy((_, element) => labelOf(element))
      byLabel.toVector
        .sortBy(_._1)
        .foldLeft[StorageResult[IdempotencyCounts]](Right(IdempotencyCounts.empty)) {
          (acc, group) =>
            val (label, members) = group
            acc.flatMap { counts =>
              upsertOneLabel(
                label,
                members,
                identifierOf,
                contentHashOf,
                existsStatement,
                existsId,
                mergeStatement,
                mergeId,
                rowOf,
                rejected
              ).map(added =>
                IdempotencyCounts(
                  counts.inserted + added.inserted,
                  counts.unchanged + added.unchanged,
                  counts.conflict + added.conflict
                )
              )
            }
        }
        .map(counts => GraphUpsertResult(graphName, batch.size.toLong, counts, rejected.toVector))
    }
  }

  private def upsertOneLabel[A](
      label: String,
      members: Vector[(Long, A)],
      identifierOf: A => String,
      contentHashOf: A => String,
      existsStatement: String => String,
      existsId: String,
      mergeStatement: String => String,
      mergeId: String,
      rowOf: A => ujson.Obj,
      rejected: mutable.ArrayBuffer[LoadRejection]
  ): StorageResult[IdempotencyCounts] = {
    val identifiers = members.map((_, element) => identifierOf(element))
    val existsParameters = ujson.Obj("ids" -> ujson.Arr.from(identifiers.map(ujson.Str.apply)))
    retry(execute(existsStatement(label), ujson.write(existsParameters), existsId)).flatMap {
      rows =>
        val stored = rows.flatMap { row =>
          for {
            id <- row.text("id")
            hash <- row.text("contentHash")
          } yield id -> hash
        }.toMap
        var unchanged = 0L
        var conflict = 0L
        val toWrite = mutable.ArrayBuffer.empty[(Long, A)]
        members.foreach { (index, element) =>
          val identifier = identifierOf(element)
          stored.get(identifier) match {
            case Some(hash) if hash == contentHashOf(element) => unchanged += 1L
            case Some(_) => conflict += 1L
            case None => toWrite.append(index -> element)
          }
        }
        if (toWrite.isEmpty) Right(IdempotencyCounts(0L, unchanged, conflict))
        else {
          val rowsParameter = ujson.Obj(
            "rows" -> ujson.Arr.from(toWrite.toVector.map((_, element) => rowOf(element)))
          )
          retry(execute(mergeStatement(label), ujson.write(rowsParameter), mergeId)).map {
            written =>
              val confirmed = written.flatMap(_.text("id")).toSet
              var inserted = 0L
              toWrite.foreach { (index, element) =>
                val identifier = identifierOf(element)
                if (confirmed.contains(identifier)) inserted += 1L
                else
                  rejected.append(
                    LoadRejection(
                      index,
                      Option(identifier),
                      LoadRejectionReason.UnderlyingFailure,
                      "the store did not confirm this element; for an edge this means an endpoint " +
                        "node is not in the graph, so the node batch must be loaded first"
                    )
                  )
              }
              IdempotencyCounts(inserted, unchanged, conflict)
          }
        }
    }
  }

  // ---- stored shapes ---------------------------------------------------------------------------

  private def provenanceProperties(
      provenance: scholarchain.core.model.Provenance
  ): Vector[(String, ujson.Value)] = {
    val resolvable = ProvenanceDepth.resolvableSourceRecordIds(provenance)
    Vector(
      NeptuneGraphModel.SourceRunIdProperty -> ujson.Str(provenance.pipelineRunId),
      NeptuneGraphModel.LoadRunIdProperty -> ujson.Str(loadRunId),
      NeptuneGraphModel.TransformationIdProperty -> ujson.Str(provenance.transformationId),
      NeptuneGraphModel.ProvenanceDepthProperty ->
        ujson.Str(ProvenanceDepth.of(provenance).wire),
      NeptuneGraphModel.SourceRecordIdsProperty -> ujson.Str(resolvable.mkString(Delimiter))
    )
  }

  private def recordProperties(properties: Map[String, String]): Vector[(String, ujson.Value)] =
    Option(properties)
      .getOrElse(Map.empty)
      .toVector
      .sortBy(_._1)
      .map((key, value) =>
        s"${NeptuneGraphModel.PropertyPrefix}$key" -> (ujson
          .Str(String.valueOf(value)): ujson.Value)
      )

  private def nodeRow(node: scholarchain.core.model.GraphNode): ujson.Obj = {
    val properties = ujson.Obj.from(
      Vector[(String, ujson.Value)](
        NeptuneGraphModel.NodeIdProperty -> ujson.Str(node.nodeId),
        NeptuneGraphModel.NodeLabelProperty -> ujson.Str(node.label),
        NeptuneGraphModel.ContentHashProperty -> ujson.Str(NeptuneGraphModel.contentHashOf(node))
      ) ++ provenanceProperties(node.provenance) ++ recordProperties(node.properties)
    )
    ujson.Obj(
      NeptuneGraphModel.NodeIdProperty -> ujson.Str(node.nodeId),
      "properties" -> properties
    )
  }

  private def edgeRow(edge: GraphEdge): ujson.Obj = {
    val support = Option(edge.supportingRecordIds).getOrElse(Vector.empty)
    val window = GraphEdge.windowOf(edge.edgeType, edge.properties)
    val windowProperties: Vector[(String, ujson.Value)] = window.toVector.flatMap { (start, end) =>
      Vector(
        NeptuneGraphModel.WindowStartYearProperty -> (ujson.Num(start.toDouble): ujson.Value),
        NeptuneGraphModel.WindowEndYearProperty -> (ujson.Num(end.toDouble): ujson.Value),
        NeptuneGraphModel.WindowIdProperty -> (ujson.Str(windowIdOf(start, end)): ujson.Value)
      )
    }
    val coauthorProperties: Vector[(String, ujson.Value)] =
      if (edge.edgeType != scholarchain.core.model.EdgeType.CoauthoredWith) Vector.empty
      else {
        val properties = Option(edge.properties).getOrElse(Map.empty)
        Vector(
          "jointPublicationCount" -> numberOrZero(properties.get("jointPublicationCount")),
          "firstCollaborationYear" -> numberOrZero(properties.get("firstCollaborationYear")),
          "lastCollaborationYear" -> numberOrZero(properties.get("lastCollaborationYear")),
          "coauthorEdgeId" -> ujson.Str(properties.getOrElse("coauthorEdgeId", ""))
        )
      }
    val properties = ujson.Obj.from(
      Vector[(String, ujson.Value)](
        NeptuneGraphModel.EdgeIdProperty -> ujson.Str(edge.edgeId),
        NeptuneGraphModel.EdgeTypeProperty -> ujson.Str(edge.edgeType.wire),
        NeptuneGraphModel.PolicyVersionProperty -> ujson.Str(edge.policyVersion),
        NeptuneGraphModel.ContentHashProperty -> ujson.Str(NeptuneGraphModel.contentHashOf(edge)),
        NeptuneGraphModel.SupportingRecordIdsProperty -> ujson.Str(support.mkString(Delimiter)),
        NeptuneGraphModel.EvidencePointerProperty ->
          ujson.Str(NeptuneGraphModel.evidencePointerOf(edge))
      ) ++ windowProperties ++ coauthorProperties ++
        provenanceProperties(edge.provenance) ++ recordProperties(edge.properties)
    )
    ujson.Obj(
      NeptuneGraphModel.EdgeIdProperty -> ujson.Str(edge.edgeId),
      "fromId" -> ujson.Str(edge.fromId),
      "toId" -> ujson.Str(edge.toId),
      "properties" -> properties
    )
  }

  private def numberOrZero(raw: Option[String]): ujson.Value =
    ujson.Num(raw.flatMap(_.toLongOption).getOrElse(0L).toDouble)

  // ---- transport --------------------------------------------------------------------------------

  private def execute(
      statement: String,
      parametersJson: String,
      operation: String
  ): StorageResult[Vector[GraphRow]] =
    AwsFailures
      .guard(graphName, s"executeOpenCypherQuery[$operation]") {
        client.executeOpenCypherQuery(
          ExecuteOpenCypherQueryRequest.builder
            .openCypherQuery(statement)
            .parameters(parametersJson)
            .build
        )
      }
      .map(response => rowsOf(response.results))

  /** One row per supporting work, from the delimited property the statement returns. */
  private def expandSupportingWorks(rows: Vector[GraphRow]): Vector[GraphRow] =
    rows.flatMap { row =>
      val works = row
        .text("supportingRecordIds")
        .toVector
        .flatMap(_.split(Delimiter).toVector)
        .filter(_.nonEmpty)
      works.sorted.map(workId =>
        GraphRow((row.values - "supportingRecordIds") + ("workId" -> GraphValue.Text(workId)))
      )
    }
}

object NeptuneGraphStore {

  /** The separator between the supporting record identifiers stored on one edge. */
  val Delimiter = " "

  /** The window identifier of a closed year window, as the core window identifiers spell it. */
  private[neptune] def windowIdOf(startYear: Int, endYear: Int): String =
    if (startYear == endYear) s"yearly-$startYear" else s"range-$startYear-$endYear"

  private[neptune] def graphValueToJson(value: GraphValue): ujson.Value = value match {
    case GraphValue.Text(v) => ujson.Str(v)
    case GraphValue.Integral(v) => ujson.Num(v.toDouble)
    case GraphValue.Decimal(v) => ujson.Num(v)
    case GraphValue.Flag(v) => ujson.Bool(v)
  }

  /**
   * The rows of one openCypher result. The engine answers either `{"results": [ ... ]}` or a bare
   * list, and both are accepted; anything else yields no rows rather than a guess.
   */
  private[neptune] def rowsOf(results: Document): Vector[GraphRow] =
    Option(results) match {
      case None => Vector.empty
      case Some(document) if document.isMap =>
        document.asMap.asScala.get("results") match {
          case Some(list) if list.isList => list.asList.asScala.toVector.map(rowOf)
          case _ => Vector(rowOf(document))
        }
      case Some(document) if document.isList => document.asList.asScala.toVector.map(rowOf)
      case Some(_) => Vector.empty
    }

  private def rowOf(document: Document): GraphRow =
    if (document == null || !document.isMap) GraphRow(Map.empty)
    else
      GraphRow(
        document.asMap.asScala.toVector
          .flatMap((column, value) => documentToGraphValue(value).map(column -> _))
          .toMap
      )

  /**
   * One stored or computed value as a [[GraphValue]]. A list is rendered as its members joined by
   * the delimiter, because the port carries four scalar kinds and a path's node list has to arrive
   * as something a caller can split; an absent value yields no column at all.
   */
  private[neptune] def documentToGraphValue(value: Document): Option[GraphValue] =
    Option(value).flatMap { document =>
      if (document.isNull) None
      else if (document.isString) Some(GraphValue.Text(document.asString))
      else if (document.isBoolean) Some(GraphValue.Flag(document.asBoolean))
      else if (document.isNumber) {
        val text = document.asNumber.stringValue
        if (text.contains('.') || text.contains('e') || text.contains('E'))
          Some(GraphValue.Decimal(document.asNumber.doubleValue))
        else Some(GraphValue.Integral(document.asNumber.longValue))
      } else if (document.isList)
        Some(
          GraphValue.Text(
            document.asList.asScala.toVector
              .flatMap(documentToGraphValue)
              .map(_.render)
              .mkString(Delimiter)
          )
        )
      else None
    }
}
