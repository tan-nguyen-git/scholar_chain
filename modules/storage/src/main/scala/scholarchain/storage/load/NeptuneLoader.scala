package scholarchain.storage.load

import scholarchain.core.model.{
  GraphEdge,
  GraphNode,
  IdempotencyCounts,
  LoadRejection,
  LoadReport,
  LoadTarget,
  NeptuneLoadManifest,
  OutputTable,
  OutputTableRef
}
import scholarchain.core.ports.*
import scholarchain.storage.neptune.{NeptuneCsvFileSet, OpenCypherCsv}
import scholarchain.storage.s3.S3Layout
import upickle.default.ReadWriter

/**
 * Loads one Spark export into the property graph, through the [[NeptuneLoadManifest]] the export
 * wrote.
 *
 * THE ORDER IS NODES, THEN EDGES. An edge whose endpoint node is absent is refused by the graph
 * store rather than creating a node out of thin air, so the nodes of the manifest are loaded first
 * ([[LoadSupport.ordered]]).
 *
 * IDENTIFIERS ARE CHECKED BY DECODING, NOT BY TRUST. Every row is decoded through its core codec,
 * whose validator RECOMPUTES `nodeId` and `edgeId` from the row's own content. A row carrying an
 * identifier that does not match its content, which is exactly what a stale COAUTHORED_WITH
 * edge-identifier formula produces, fails to decode and becomes a [[LoadRejection]]; it is never
 * loaded under the wrong key. That is what makes "Neptune graph identifiers match Spark output
 * identifiers" a checked property of this loader.
 *
 * COUNTS ADD UP OR THE LOAD IS REFUSED. The manifest promises a row count per table; a table whose
 * row count differs is reported as a refusal of the whole table rather than loaded in part. The
 * refused count of a table is `rows read - rows decoded + rows the store refused`, never the size
 * of the bounded rejection sample.
 *
 * RUN SCOPE. Before anything is read, [[RunScope.checkManifest]] refuses a manifest produced by a
 * run other than [[LoadContext.sourceRunId]] and any table reference whose path does not name that
 * run, so another run's rows are never loaded under this run's provenance.
 *
 * NOTHING IS DELETED, NOTHING IS OVERWRITTEN. The loader only upserts by stable identifier; a
 * present element with different content is a conflict in the report and is left alone.
 * [[LoadReport]] counts are produced by [[LoadAccumulator.addCounted]].
 */
final class NeptuneLoader(
    graph: GraphStorePort,
    rows: TableRowSourcePort,
    context: LoadContext
) {

  /** Loads every table the manifest lists and reports what happened. */
  def load(manifest: NeptuneLoadManifest): StorageResult[LoadReport] =
    if (manifest == null)
      Left(StorageError.invalidRequest("load", "the Neptune load manifest is missing"))
    else if (manifest.graphName != graph.graphName)
      Left(
        StorageError.invalidRequest(
          graph.graphName,
          s"this manifest loads the graph '${manifest.graphName}' and this store serves " +
            s"'${graph.graphName}'"
        )
      )
    else
      RunScope
        .checkManifest(graph.graphName, context.sourceRunId, manifest.provenance, manifest.tables)
        .flatMap { _ =>
          val accumulator = new LoadAccumulator(LoadTarget.Neptune, context)
          LoadSupport
            .ordered(manifest.tables)
            .foldLeft[StorageResult[Unit]](Right(())) { (acc, ref) =>
              acc.flatMap(_ => loadTable(ref, accumulator).map(_ => ()))
            }
            .flatMap(_ =>
              accumulator.report(manifest.provenance, LoadContext.NeptuneTransformation)
            )
        }

  private def loadTable(
      ref: OutputTableRef,
      accumulator: LoadAccumulator
  ): StorageResult[Unit] =
    ref.table match {
      case OutputTable.Nodes =>
        loadElements[GraphNode](ref, accumulator, batch => graph.upsertNodes(batch))
      case OutputTable.Edges =>
        loadElements[GraphEdge](ref, accumulator, batch => graph.upsertEdges(batch))
      case other =>
        Left(
          StorageError.invalidRequest(
            graph.graphName,
            s"a Neptune load reads NODES and EDGES, not ${other.wire}"
          )
        )
    }

  private def loadElements[A: ReadWriter](
      ref: OutputTableRef,
      accumulator: LoadAccumulator,
      upsert: Vector[A] => StorageResult[GraphUpsertResult]
  ): StorageResult[Unit] =
    for {
      stream <- rows.read(ref)
      decoded <-
        try TableRowSourcePort.decodeAll[A](stream)
        finally stream.close()
      // A COUNT MISMATCH STOPS THE LOAD. The manifest is the contract for how many rows the
      // table holds; reading a different number means the export and the manifest disagree, which
      // a human resolves. Nothing of this table is loaded, and nothing already loaded is undone,
      // because every write was an idempotent upsert by stable identifier.
      _ <- LoadSupport.countCheck(ref, decoded.rowsRead) match {
        case Some(detail) =>
          Left(
            StorageError.invalidRequest(
              graph.graphName,
              s"${ref.table.wire} was not loaded: $detail"
            )
          )
        case None => Right(())
      }
      _ <- upsertAll(
        ref,
        accumulator,
        decoded.rows,
        decoded.rowsRead,
        // THE TRUE DECODE-REFUSED COUNT. `decoded.rejections` is a sample capped at
        // LoadReport.MaxRejectionSamples; every row read and not decoded was refused.
        decoded.rowsRead - decoded.rows.size.toLong,
        decoded.rejections,
        upsert
      )
    } yield ()

  private def upsertAll[A](
      ref: OutputTableRef,
      accumulator: LoadAccumulator,
      elements: Vector[A],
      rowsRead: Long,
      decodeRejected: Long,
      decodeRejections: Vector[LoadRejection],
      upsert: Vector[A] => StorageResult[GraphUpsertResult]
  ): StorageResult[Unit] =
    elements
      .grouped(GraphStorePort.MaxUpsertBatch)
      .toVector
      .foldLeft[StorageResult[(IdempotencyCounts, Vector[LoadRejection])]](
        Right(IdempotencyCounts.empty -> Vector.empty)
      ) { (acc, batch) =>
        acc.flatMap { (counts, rejected) =>
          upsert(batch).map(result =>
            IdempotencyCounts(
              counts.inserted + result.outcomes.inserted,
              counts.unchanged + result.outcomes.unchanged,
              counts.conflict + result.outcomes.conflict
            ) -> (rejected ++ result.rejected)
          )
        }
      }
      .flatMap { (counts, upsertRejections) =>
        accumulator
          .addCounted(
            ref.table,
            ref.windowId,
            graph.graphName,
            rowsRead,
            counts,
            decodeRejected + upsertRejections.size.toLong,
            decodeRejections ++ upsertRejections
          )
          .map(_ => ())
      }
}

/**
 * Generates the openCypher bulk-load files of one export and stores them, with their manifest, as
 * objects.
 *
 * This is the other half of Phase 7 human decision 5. It CONTACTS NO CLUSTER and starts no loader
 * job: it reads the Spark export, writes the CSV files and the manifest into the graph prefix of
 * ordinary object storage ([[S3Layout.graphBulkLoadKey]]), and reports the counts. Starting a bulk
 * load is a cloud action that needs an approved script and a human, and it is not part of this
 * module.
 *
 * Every file key is run scoped and the manifest records each file's content hash, so re-running the
 * generation for the same run writes byte-identical objects and the object store reports them as
 * UNCHANGED.
 *
 * RUN SCOPE. The files, the bulk manifest and the report are keyed by [[LoadContext.sourceRunId]],
 * so before anything is read [[RunScope.checkManifest]] refuses a manifest produced by another run
 * and any table reference whose path does not name this run.
 */
final class NeptuneBulkLoadWriter(
    objectStore: ObjectStorePort,
    rows: TableRowSourcePort,
    graphBucket: String,
    context: LoadContext
) {

  /** The file set and the report of one generation. */
  final case class Generated(
      fileSet: NeptuneCsvFileSet,
      manifestRef: ObjectRef,
      writes: Vector[ObjectWriteResult],
      report: LoadReport
  )

  def generateAndStore(manifest: NeptuneLoadManifest): StorageResult[Generated] =
    if (manifest == null)
      Left(StorageError.invalidRequest(graphBucket, "the Neptune load manifest is missing"))
    else
      for {
        _ <- RunScope.checkManifest(
          graphBucket,
          context.sourceRunId,
          manifest.provenance,
          manifest.tables
        )
        nodes <- readAll[GraphNode](manifest.tables.filter(_.table == OutputTable.Nodes))
        edges <- readAll[GraphEdge](manifest.tables.filter(_.table == OutputTable.Edges))
        provenance <- context.provenanceFor(
          LoadContext.NeptuneBulkTransformation,
          manifest.provenance.sources
        )
        fileSet <- OpenCypherCsv.generate(
          manifest.graphName,
          manifest.graphPolicyVersion,
          manifest.identityPolicyVersion,
          context.sourceRunId,
          context.loadRunId,
          nodes.elements,
          edges.elements,
          provenance,
          context.clock.nowUtcText(),
          LoadContext.carriedConditions,
          nodes.decodeRejected + edges.decodeRejected,
          nodes.rejections ++ edges.rejections
        )
        writes <- storeFiles(fileSet, manifest, provenance)
        manifestRef <- storeManifest(fileSet, provenance)
        report <- reportOf(fileSet, manifest, nodes, edges)
      } yield Generated(fileSet, manifestRef, writes, report)

  /**
   * The decoded rows of one element class. `rejections` is a bounded sample per table; the true
   * decode-refused count is `rowsRead - elements.size`.
   */
  private final case class Read[A](
      elements: Vector[A],
      rowsRead: Long,
      rejections: Vector[LoadRejection]
  ) {
    def decodeRejected: Long = rowsRead - elements.size.toLong
  }

  private def readAll[A: ReadWriter](refs: Vector[OutputTableRef]): StorageResult[Read[A]] =
    refs.foldLeft[StorageResult[Read[A]]](Right(Read[A](Vector.empty, 0L, Vector.empty))) {
      (acc, ref) =>
        acc.flatMap(seen =>
          rows.read(ref).flatMap { stream =>
            val decoded =
              try TableRowSourcePort.decodeAll[A](stream)
              finally stream.close()
            decoded.flatMap { d =>
              // A COUNT MISMATCH STOPS THE GENERATION, as it stops the graph load: the manifest
              // promised a number of rows and the table holds another. Nothing is written.
              LoadSupport.countCheck(ref, d.rowsRead) match {
                case Some(detail) =>
                  Left(
                    StorageError.invalidRequest(
                      graphBucket,
                      s"${ref.table.wire} was not generated: $detail"
                    )
                  )
                case None =>
                  Right(
                    Read[A](
                      seen.elements ++ d.rows,
                      seen.rowsRead + d.rowsRead,
                      seen.rejections ++ d.rejections
                    )
                  )
              }
            }
          }
        )
    }

  private def storeFiles(
      fileSet: NeptuneCsvFileSet,
      manifest: NeptuneLoadManifest,
      provenance: scholarchain.core.model.Provenance
  ): StorageResult[Vector[ObjectWriteResult]] =
    fileSet.files.foldLeft[StorageResult[Vector[ObjectWriteResult]]](Right(Vector.empty)) {
      (acc, file) =>
        acc.flatMap(seen =>
          S3Layout
            .graphBulkLoadKey(
              manifest.graphPolicyVersion,
              context.sourceRunId,
              file.elementClass,
              file.label,
              file.partIndex
            )
            .flatMap(key =>
              objectStore
                .put(
                  ObjectPutRequest(
                    ObjectRef(graphBucket, key),
                    file.content,
                    "text/csv",
                    provenance,
                    ifAbsentOnly = true
                  )
                )
                .map(seen :+ _)
            )
        )
    }

  private def storeManifest(
      fileSet: NeptuneCsvFileSet,
      provenance: scholarchain.core.model.Provenance
  ): StorageResult[ObjectRef] =
    for {
      key <- S3Layout.graphBulkLoadManifestKey(fileSet.graphPolicyVersion, context.sourceRunId)
      content <- ObjectContent
        .utf8(fileSet.manifestJson)
        .left
        .map(reason => StorageError.invalidRequest(graphBucket, reason))
      ref = ObjectRef(graphBucket, key)
      _ <- objectStore.put(
        ObjectPutRequest(ref, content, "application/json", provenance, ifAbsentOnly = true)
      )
    } yield ref

  private def reportOf(
      fileSet: NeptuneCsvFileSet,
      manifest: NeptuneLoadManifest,
      nodes: Read[GraphNode],
      edges: Read[GraphEdge]
  ): StorageResult[LoadReport] = {
    val accumulator = new LoadAccumulator(LoadTarget.S3, context)
    for {
      _ <- addClass(
        accumulator,
        OutputTable.Nodes,
        nodes.rowsRead,
        nodes.decodeRejected + fileSet.rejectedNodes.size.toLong,
        nodes.rejections ++ fileSet.rejectedNodes,
        fileSet.nodeFiles.map(_.rowCount).sum
      )
      _ <- addClass(
        accumulator,
        OutputTable.Edges,
        edges.rowsRead,
        edges.decodeRejected + fileSet.rejectedEdges.size.toLong,
        edges.rejections ++ fileSet.rejectedEdges,
        fileSet.edgeFiles.map(_.rowCount).sum
      )
      report <- accumulator.report(manifest.provenance, LoadContext.NeptuneBulkTransformation)
    } yield report
  }

  /**
   * Records one element class. Every row is read, refused, or written into a file, so
   * `written + refused == read`; a disagreement is reported as a failure rather than smoothed over.
   * `refused` is the true count (decode refusals counted as `read - decoded`, plus every element
   * the file generator refused); `rejectionSample` is the evidence, which may be shorter.
   */
  private def addClass(
      accumulator: LoadAccumulator,
      table: OutputTable,
      rowsRead: Long,
      refused: Long,
      rejectionSample: Vector[LoadRejection],
      written: Long
  ): StorageResult[Unit] =
    if (written + refused != rowsRead)
      Left(
        StorageError.invalidRequest(
          graphBucket,
          s"${table.wire}: $rowsRead rows read, $written written into files and " +
            s"$refused refused; the three must add up"
        )
      )
    else
      accumulator
        .addCounted(
          table,
          None,
          graphBucket,
          rowsRead,
          IdempotencyCounts(written, 0L, 0L),
          refused,
          rejectionSample
        )
        .map(_ => ())
}
