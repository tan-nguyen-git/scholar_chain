package scholarchain.storage.neptune

import scala.collection.mutable

import scholarchain.core.json.Json
import scholarchain.core.model.{GraphEdge, GraphNode, LoadRejection, NeptuneLoadFormat, Provenance}
import scholarchain.core.ports.{ObjectContent, StorageError, StorageResult}
import scholarchain.storage.ProvenanceDepth

/** The CSV column type Neptune's openCypher loader reads for one property. */
enum CsvType(val wire: String) {
  case Text extends CsvType("String")
  case Integral extends CsvType("Long")
  case Decimal extends CsvType("Double")
}

/** One generated bulk-load CSV file: which elements it holds, and its exact bytes. */
final case class NeptuneCsvFile(
    elementClass: String,
    label: String,
    partIndex: Int,
    header: String,
    rowCount: Long,
    content: ObjectContent
) {
  def contentHash: String = content.contentHash
  def sizeBytes: Long = content.sizeBytes
}

/**
 * Everything one bulk-load generation produced: the files, the elements it refused, and the
 * manifest that names each file with its hash and its counts.
 */
final case class NeptuneCsvFileSet(
    graphName: String,
    graphPolicyVersion: String,
    identityPolicyVersion: String,
    sourceRunId: String,
    loadRunId: String,
    files: Vector[NeptuneCsvFile],
    rejectedNodes: Vector[LoadRejection],
    rejectedEdges: Vector[LoadRejection],
    manifestJson: String
) {

  /** Every refused element, nodes first. */
  def rejected: Vector[LoadRejection] = rejectedNodes ++ rejectedEdges
  def nodeFiles: Vector[NeptuneCsvFile] =
    files.filter(_.elementClass == OpenCypherCsv.NodesClass)
  def edgeFiles: Vector[NeptuneCsvFile] =
    files.filter(_.elementClass == OpenCypherCsv.EdgesClass)
  def rowCount: Long = files.map(_.rowCount).sum
}

/**
 * Generates openCypher bulk-load CSV files and their manifest for the Neptune loader (Phase 7 human
 * decision 5, half a: the file and manifest generator; half b is [[NeptuneGraphStore]]).
 *
 * WHAT IT WRITES. One file per node label and per relationship type, in the openCypher CSV form the
 * Neptune loader reads: nodes carry the system columns `:ID` and `:LABEL`, relationships carry
 * `:ID`, `:START_ID`, `:END_ID` and `:TYPE`, and every other column is `name:Type` with `Type` one
 * of [[CsvType]]. The labels are the closed core enums [[NodeType]] and [[EdgeType]], so no label
 * outside the graph model can appear.
 *
 * IDENTIFIERS ARE THE SPARK IDENTIFIERS. `:ID` is `nodeId` and `:START_ID`, `:END_ID` are `fromId`
 * and `toId`, copied unchanged from the Spark output, and the relationship `:ID` is `edgeId`. The
 * generator derives no identifier of its own, so a bulk load and an `upsertNodes` load of the same
 * export address exactly the same elements.
 *
 * IT GENERATES, IT DOES NOT LOAD. Nothing here contacts a cluster or starts a loader job. The files
 * and the manifest are objects; putting them in the object store is [[NeptuneBulkLoadWriter]], and
 * starting a load is a cloud action for deploy-engineer with an approved script.
 *
 * BOUNDS. A file holds at most [[MaxRowsPerFile]] rows and never exceeds
 * [[ObjectContent.MaxBytes]]; the generator opens a new part when either bound would be passed, so
 * every file fits the bounded-object contract of the object store.
 */
object OpenCypherCsv {
  val NodesClass = "nodes"
  val EdgesClass = "edges"

  /** Rows per generated file, so one part stays a bounded object. */
  val MaxRowsPerFile = 50000

  /** The system columns of a node file and of a relationship file. */
  val NodeSystemColumns: Vector[String] = Vector(":ID", ":LABEL")
  val EdgeSystemColumns: Vector[String] = Vector(":ID", ":START_ID", ":END_ID", ":TYPE")

  /** The property columns of a node file, in order, with their CSV types. */
  val NodeColumns: Vector[(String, CsvType)] = Vector(
    NeptuneGraphModel.ContentHashProperty -> CsvType.Text,
    NeptuneGraphModel.NodeIdProperty -> CsvType.Text,
    NeptuneGraphModel.NodeLabelProperty -> CsvType.Text,
    NeptuneGraphModel.SourceRunIdProperty -> CsvType.Text,
    NeptuneGraphModel.LoadRunIdProperty -> CsvType.Text,
    NeptuneGraphModel.TransformationIdProperty -> CsvType.Text,
    NeptuneGraphModel.ProvenanceDepthProperty -> CsvType.Text,
    NeptuneGraphModel.SourceRecordIdsProperty -> CsvType.Text
  )

  /** The property columns of a relationship file, in order, with their CSV types. */
  val EdgeColumns: Vector[(String, CsvType)] = Vector(
    NeptuneGraphModel.ContentHashProperty -> CsvType.Text,
    NeptuneGraphModel.EdgeIdProperty -> CsvType.Text,
    NeptuneGraphModel.EdgeTypeProperty -> CsvType.Text,
    NeptuneGraphModel.PolicyVersionProperty -> CsvType.Text,
    NeptuneGraphModel.SupportingRecordIdsProperty -> CsvType.Text,
    NeptuneGraphModel.EvidencePointerProperty -> CsvType.Text,
    NeptuneGraphModel.WindowIdProperty -> CsvType.Text,
    NeptuneGraphModel.WindowStartYearProperty -> CsvType.Integral,
    NeptuneGraphModel.WindowEndYearProperty -> CsvType.Integral,
    "jointPublicationCount" -> CsvType.Integral,
    "firstCollaborationYear" -> CsvType.Integral,
    "lastCollaborationYear" -> CsvType.Integral,
    "coauthorEdgeId" -> CsvType.Text,
    NeptuneGraphModel.SourceRunIdProperty -> CsvType.Text,
    NeptuneGraphModel.LoadRunIdProperty -> CsvType.Text,
    NeptuneGraphModel.TransformationIdProperty -> CsvType.Text,
    NeptuneGraphModel.ProvenanceDepthProperty -> CsvType.Text
  )

  /** One CSV field: quoted, with an inner quote doubled, and no newline left in the value. */
  private[storage] def field(raw: String): String = {
    val flattened = Option(raw).getOrElse("").replace("\r", " ").replace("\n", " ")
    "\"" + flattened.replace("\"", "\"\"") + "\""
  }

  private def headerOf(system: Vector[String], columns: Vector[(String, CsvType)]): String =
    (system ++ columns.map((name, t) => s"$name:${t.wire}")).mkString(",")

  /** The node-file header for one label. */
  def nodeHeader: String = headerOf(NodeSystemColumns, NodeColumns)

  /** The relationship-file header for one type. */
  def edgeHeader: String = headerOf(EdgeSystemColumns, EdgeColumns)

  private def nodeValues(node: GraphNode, loadRunId: String): Map[String, String] =
    Map(
      NeptuneGraphModel.ContentHashProperty -> NeptuneGraphModel.contentHashOf(node),
      NeptuneGraphModel.NodeIdProperty -> node.nodeId,
      NeptuneGraphModel.NodeLabelProperty -> node.label,
      NeptuneGraphModel.SourceRunIdProperty -> node.provenance.pipelineRunId,
      NeptuneGraphModel.LoadRunIdProperty -> loadRunId,
      NeptuneGraphModel.TransformationIdProperty -> node.provenance.transformationId,
      NeptuneGraphModel.ProvenanceDepthProperty -> ProvenanceDepth.of(node.provenance).wire,
      NeptuneGraphModel.SourceRecordIdsProperty ->
        ProvenanceDepth.resolvableSourceRecordIds(node.provenance).mkString(" ")
    )

  private def edgeValues(edge: GraphEdge, loadRunId: String): Map[String, String] = {
    val properties = Option(edge.properties).getOrElse(Map.empty)
    val window = GraphEdge.windowOf(edge.edgeType, properties)
    Map(
      NeptuneGraphModel.ContentHashProperty -> NeptuneGraphModel.contentHashOf(edge),
      NeptuneGraphModel.EdgeIdProperty -> edge.edgeId,
      NeptuneGraphModel.EdgeTypeProperty -> edge.edgeType.wire,
      NeptuneGraphModel.PolicyVersionProperty -> edge.policyVersion,
      NeptuneGraphModel.SupportingRecordIdsProperty ->
        Option(edge.supportingRecordIds).getOrElse(Vector.empty).mkString(" "),
      NeptuneGraphModel.EvidencePointerProperty -> NeptuneGraphModel.evidencePointerOf(edge),
      NeptuneGraphModel.WindowIdProperty ->
        window.fold("")((s, e) => NeptuneGraphStore.windowIdOf(s, e)),
      NeptuneGraphModel.WindowStartYearProperty -> window.fold("")((s, _) => s.toString),
      NeptuneGraphModel.WindowEndYearProperty -> window.fold("")((_, e) => e.toString),
      "jointPublicationCount" -> properties.getOrElse("jointPublicationCount", ""),
      "firstCollaborationYear" -> properties.getOrElse("firstCollaborationYear", ""),
      "lastCollaborationYear" -> properties.getOrElse("lastCollaborationYear", ""),
      "coauthorEdgeId" -> properties.getOrElse("coauthorEdgeId", ""),
      NeptuneGraphModel.SourceRunIdProperty -> edge.provenance.pipelineRunId,
      NeptuneGraphModel.LoadRunIdProperty -> loadRunId,
      NeptuneGraphModel.TransformationIdProperty -> edge.provenance.transformationId,
      NeptuneGraphModel.ProvenanceDepthProperty -> ProvenanceDepth.of(edge.provenance).wire
    )
  }

  private def rowOf(
      system: Vector[String],
      columns: Vector[(String, CsvType)],
      values: Map[String, String]
  ): String =
    (system.map(name => field(values.getOrElse(name, ""))) ++
      columns.map((name, _) => field(values.getOrElse(name, "")))).mkString(",")

  /**
   * Splits the rows of one label into bounded parts and builds one [[NeptuneCsvFile]] per part.
   */
  private def filesOf(
      elementClass: String,
      label: String,
      header: String,
      rows: Vector[String]
  ): StorageResult[Vector[NeptuneCsvFile]] = {
    val parts = mutable.ArrayBuffer.empty[Vector[String]]
    val current = mutable.ArrayBuffer.empty[String]
    var currentBytes = header.getBytes(java.nio.charset.StandardCharsets.UTF_8).length.toLong + 1L
    rows.foreach { row =>
      val rowBytes = row.getBytes(java.nio.charset.StandardCharsets.UTF_8).length.toLong + 1L
      if (
        current.nonEmpty &&
        (current.size >= MaxRowsPerFile || currentBytes + rowBytes > ObjectContent.MaxBytes)
      ) {
        parts.append(current.toVector)
        current.clear()
        currentBytes = header.getBytes(java.nio.charset.StandardCharsets.UTF_8).length.toLong + 1L
      }
      current.append(row)
      currentBytes += rowBytes
    }
    if (current.nonEmpty) parts.append(current.toVector)
    parts.toVector.zipWithIndex
      .foldLeft[StorageResult[Vector[NeptuneCsvFile]]](Right(Vector.empty)) { (acc, part) =>
        val (rowsOfPart, index) = part
        acc.flatMap(seen =>
          ObjectContent
            .utf8((header +: rowsOfPart).mkString("\n") + "\n")
            .left
            .map(reason => StorageError.invalidRequest("neptune-bulk-load", reason))
            .map(content =>
              seen :+ NeptuneCsvFile(
                elementClass,
                label,
                index,
                header,
                rowsOfPart.size.toLong,
                content
              )
            )
        )
      }
  }

  /**
   * Generates the whole file set for one export.
   *
   * Every refused element is recorded in [[NeptuneCsvFileSet.rejected]] and left out of the files:
   * a COAUTHORED_WITH edge that cannot be traced to supporting works is never written, and an
   * element whose label is outside the graph model is never written.
   */
  def generate(
      graphName: String,
      graphPolicyVersion: String,
      identityPolicyVersion: String,
      sourceRunId: String,
      loadRunId: String,
      nodes: Vector[GraphNode],
      edges: Vector[GraphEdge],
      provenance: Provenance,
      generatedAt: String,
      carriedConditions: Vector[String],
      decodeRefusedCount: Long = 0L,
      decodeRefusals: Vector[LoadRejection] = Vector.empty
  ): StorageResult[NeptuneCsvFileSet] = {
    val rejectedNodes = mutable.ArrayBuffer.empty[LoadRejection]
    val rejectedEdges = mutable.ArrayBuffer.empty[LoadRejection]
    val acceptedNodes = mutable.ArrayBuffer.empty[GraphNode]
    val acceptedEdges = mutable.ArrayBuffer.empty[GraphEdge]
    Option(nodes).getOrElse(Vector.empty).zipWithIndex.foreach { (node, index) =>
      NeptuneGraphModel.rejectionFor(index.toLong, node) match {
        case Some(rejection) => rejectedNodes.append(rejection)
        case None => acceptedNodes.append(node)
      }
    }
    Option(edges).getOrElse(Vector.empty).zipWithIndex.foreach { (edge, index) =>
      NeptuneGraphModel.rejectionFor(index.toLong, edge) match {
        case Some(rejection) => rejectedEdges.append(rejection)
        case None => acceptedEdges.append(edge)
      }
    }
    val nodeGroups = acceptedNodes.toVector.groupBy(NeptuneGraphModel.labelOf).toVector.sortBy(_._1)
    val edgeGroups = acceptedEdges.toVector.groupBy(NeptuneGraphModel.typeOf).toVector.sortBy(_._1)
    for {
      nodeFiles <- nodeGroups.foldLeft[StorageResult[Vector[NeptuneCsvFile]]](Right(Vector.empty)) {
        (acc, group) =>
          val (label, members) = group
          acc.flatMap(seen =>
            filesOf(
              NodesClass,
              label,
              nodeHeader,
              members.map(node =>
                rowOf(
                  Vector(":ID", ":LABEL"),
                  NodeColumns,
                  nodeValues(node, loadRunId) ++
                    Map(":ID" -> node.nodeId, ":LABEL" -> NeptuneGraphModel.labelOf(node))
                )
              )
            ).map(seen ++ _)
          )
      }
      edgeFiles <- edgeGroups.foldLeft[StorageResult[Vector[NeptuneCsvFile]]](Right(Vector.empty)) {
        (acc, group) =>
          val (label, members) = group
          acc.flatMap(seen =>
            filesOf(
              EdgesClass,
              label,
              edgeHeader,
              members.map(edge =>
                rowOf(
                  Vector(":ID", ":START_ID", ":END_ID", ":TYPE"),
                  EdgeColumns,
                  edgeValues(edge, loadRunId) ++ Map(
                    ":ID" -> edge.edgeId,
                    ":START_ID" -> edge.fromId,
                    ":END_ID" -> edge.toId,
                    ":TYPE" -> NeptuneGraphModel.typeOf(edge)
                  )
                )
              )
            ).map(seen ++ _)
          )
      }
      provenanceJson <- Json
        .encode(provenance)
        .left
        .map(errors =>
          StorageError.invalidRequest("neptune-bulk-load", s"invalid provenance: ${errors.message}")
        )
    } yield {
      val files = nodeFiles ++ edgeFiles
      NeptuneCsvFileSet(
        graphName,
        graphPolicyVersion,
        identityPolicyVersion,
        sourceRunId,
        loadRunId,
        files,
        rejectedNodes.toVector,
        rejectedEdges.toVector,
        manifestOf(
          graphName,
          graphPolicyVersion,
          identityPolicyVersion,
          sourceRunId,
          loadRunId,
          files,
          (rejectedNodes ++ rejectedEdges).toVector,
          provenanceJson,
          generatedAt,
          carriedConditions,
          decodeRefusedCount,
          decodeRefusals
        )
      )
    }
  }

  /**
   * The bulk-load manifest: canonical JSON naming every generated file with its content hash, its
   * size and its row count, the policies in force, both runs, the provenance of the export and the
   * carried conditions the human asked to travel with every number this phase produces.
   *
   * It is a storage artifact, not a core record: the core load manifests are written by Spark and
   * say what to load; this one says what was generated and what its bytes hash to.
   */
  private def manifestOf(
      graphName: String,
      graphPolicyVersion: String,
      identityPolicyVersion: String,
      sourceRunId: String,
      loadRunId: String,
      files: Vector[NeptuneCsvFile],
      rejected: Vector[LoadRejection],
      provenanceJson: String,
      generatedAt: String,
      carriedConditions: Vector[String],
      decodeRefusedCount: Long,
      decodeRefusals: Vector[LoadRejection]
  ): String = {
    val manifest = ujson.Obj(
      "artifact" -> ujson.Str("neptune-opencypher-bulk-load-manifest"),
      "artifactVersion" -> ujson.Num(1),
      "graphName" -> ujson.Str(graphName),
      "loadFormat" -> ujson.Str(NeptuneLoadFormat.OpenCypherCsv.wire),
      "graphPolicyVersion" -> ujson.Str(graphPolicyVersion),
      "identityPolicyVersion" -> ujson.Str(identityPolicyVersion),
      "sourceRunId" -> ujson.Str(sourceRunId),
      "loadRunId" -> ujson.Str(loadRunId),
      "generatedAt" -> ujson.Str(generatedAt),
      "nodeHeader" -> ujson.Str(nodeHeader),
      "edgeHeader" -> ujson.Str(edgeHeader),
      "files" -> ujson.Arr.from(
        files.map(file =>
          ujson.Obj(
            "elementClass" -> ujson.Str(file.elementClass),
            "label" -> ujson.Str(file.label),
            "partIndex" -> ujson.Num(file.partIndex.toDouble),
            "rowCount" -> ujson.Num(file.rowCount.toDouble),
            "sizeBytes" -> ujson.Num(file.sizeBytes.toDouble),
            "contentHash" -> ujson.Str(file.contentHash)
          )
        )
      ),
      "rowCount" -> ujson.Num(files.map(_.rowCount).sum.toDouble),
      "rejectedCount" -> ujson.Num((rejected.size.toLong + decodeRefusedCount).toDouble),
      "rejections" -> ujson.Arr.from(
        (decodeRefusals ++ rejected)
          .take(scholarchain.core.model.LoadReport.MaxRejectionSamples)
          .map(rejection =>
            ujson.Obj(
              "rowIndex" -> ujson.Num(rejection.rowIndex.toDouble),
              "recordId" -> rejection.recordId.fold(ujson.Null: ujson.Value)(ujson.Str.apply),
              "reason" -> ujson.Str(rejection.reason.wire),
              "detail" -> ujson.Str(rejection.detail)
            )
          )
      ),
      "provenance" -> ujson.read(provenanceJson),
      "carriedConditions" -> ujson.Arr.from(carriedConditions.map(ujson.Str.apply))
    )
    ujson.write(Json.canonicalize(manifest), indent = 2)
  }
}
