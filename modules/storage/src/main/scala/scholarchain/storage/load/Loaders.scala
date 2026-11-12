package scholarchain.storage.load

import scala.collection.mutable

import scholarchain.core.ids.IdKind
import scholarchain.core.model.{
  ArtifactKind,
  ArtifactRegistry,
  DistanceMetric,
  DynamoDbLoadManifest,
  IdempotencyCounts,
  IdempotencyOutcome,
  LoadRejection,
  LoadRejectionReason,
  LoadReport,
  LoadTarget,
  ObjectPointer,
  OutputTable,
  OutputTableRef,
  Provenance,
  S3LoadManifest,
  S3VectorsLoadManifest,
  SafeText,
  SemanticSummary,
  SourceType,
  SummaryKind,
  VectorDocumentType,
  VectorFilterField,
  VectorIndexName,
  VectorIndexSpec,
  VectorMetadata,
  VectorRecord
}
import scholarchain.core.ports.*
import scholarchain.core.validation.Validation
import scholarchain.storage.dynamodb.DynamoServingTable
import scholarchain.storage.s3.S3Layout
import scholarchain.storage.vectors.VectorMetadataCodec

/**
 * Loads the analytic tables of one export into the DynamoDB serving table, through the
 * [[DynamoDbLoadManifest]] the export produced.
 *
 * Each row is decoded through its core codec ([[AnalyticRows.validate]]), so a row that breaks its
 * contract is a [[LoadRejection]] and never an item. [[RunScope.checkManifest]] runs before any row
 * is read. The key of an item is derived from the row's own identity fields and the window
 * ([[DynamoServingTable]]), so the access patterns the key design promises are the ones the rows
 * can actually answer, and loading the same export twice reports every row UNCHANGED.
 */
final class DynamoDbAnalyticsLoader(
    table: DynamoServingTable,
    rows: TableRowSourcePort,
    context: LoadContext
) {

  def load(manifest: DynamoDbLoadManifest): StorageResult[LoadReport] =
    if (manifest == null)
      Left(StorageError.invalidRequest("load", "the DynamoDB load manifest is missing"))
    else if (manifest.tableName != table.tableName)
      Left(
        StorageError.invalidRequest(
          table.tableName,
          s"this manifest loads '${manifest.tableName}' and this adapter serves " +
            s"'${table.tableName}'"
        )
      )
    else if (manifest.partitionKey != table.partitionKeyAttribute)
      Left(
        StorageError.invalidRequest(
          table.tableName,
          s"this manifest keys items on '${manifest.partitionKey}' and this adapter writes " +
            s"'${table.partitionKeyAttribute}'"
        )
      )
    // THE SORT KEY IS PART OF THE KEY DESIGN THE MANIFEST DECLARES. An adapter that stored items
    // under another sort attribute would make every item unreachable by the access pattern the
    // manifest promises, so a disagreement is refused rather than quietly re-keyed.
    else if (manifest.sortKey != table.sortKeyAttribute)
      Left(
        StorageError.invalidRequest(
          table.tableName,
          s"this manifest sorts items on '${manifest.sortKey.getOrElse("(none)")}' and this " +
            s"adapter writes '${table.sortKeyAttribute.getOrElse("(none)")}'; items would be " +
            "unreachable by the access pattern the manifest declares"
        )
      )
    else
      for {
        _ <- RunScope.checkManifest(
          table.tableName,
          context.sourceRunId,
          manifest.provenance,
          manifest.tables
        )
        provenance <- context.provenanceFor(
          LoadContext.DynamoDbTransformation,
          manifest.provenance.sources
        )
        // THE ROW COUNT IS CHECKED BEFORE THE FIRST WRITE (Phase 11 finding B2). Every table the
        // manifest lists is counted first, so a manifest that disagrees with any of its tables (too
        // many rows or too few) is refused before a single item is put, and a refused load leaves
        // no serving item behind. The check after each table's load stays, because the rows read
        // there are the rows actually loaded.
        _ <- LoadSupport
          .ordered(manifest.tables)
          .foldLeft[StorageResult[Unit]](Right(())) { (acc, ref) =>
            acc.flatMap(_ => precount(ref))
          }
        accumulator = new LoadAccumulator(LoadTarget.DynamoDb, context)
        _ <- LoadSupport
          .ordered(manifest.tables)
          .foldLeft[StorageResult[Unit]](Right(())) { (acc, ref) =>
            acc.flatMap(_ => loadTable(ref, manifest, provenance, accumulator))
          }
        report <- accumulator.report(manifest.provenance, LoadContext.DynamoDbTransformation)
      } yield report

  /** Refuses `ref`, before anything is written, when its row count is not the manifest's. */
  private def precount(ref: OutputTableRef): StorageResult[Unit] =
    rows.rowCount(ref).flatMap { counted =>
      LoadSupport.countCheck(ref, counted) match {
        case Some(detail) => Left(incomplete(ref, detail))
        case None => Right(())
      }
    }

  private def incomplete(ref: OutputTableRef, detail: String): StorageError =
    StorageError.invalidRequest(
      table.tableName,
      s"${ref.table.wire} was not loaded completely: $detail"
    )

  private def loadTable(
      ref: OutputTableRef,
      manifest: DynamoDbLoadManifest,
      provenance: Provenance,
      accumulator: LoadAccumulator
  ): StorageResult[Unit] =
    rows.read(ref).flatMap { stream =>
      val rejections = mutable.ArrayBuffer.empty[LoadRejection]
      var rowsRead = 0L
      var inserted = 0L
      var unchanged = 0L
      var conflict = 0L
      var failure: Option[StorageError] = None
      try {
        var finished = false
        while (!finished && failure.isEmpty) stream.next() match {
          case None => finished = true
          case Some(Left(error)) => failure = Some(error)
          case Some(Right(row)) =>
            val index = rowsRead
            rowsRead += 1L
            // EVERY ROW IS DECODED THROUGH ITS CORE CODEC BEFORE IT CAN BECOME AN ITEM. The
            // validator recomputes every derived identifier from the row's own content and refuses
            // a row whose provenance is absent, so a row with a stale identifier and a row with no
            // provenance are both refusals and never items.
            AnalyticRows.validate(ref.table, row) match {
              case Left(refusal) =>
                rejections.append(
                  LoadRejection(
                    index,
                    AnalyticRows.identifierOf(row),
                    refusal.reason,
                    refusal.detail
                  )
                )
              case Right(record) =>
                table.itemOf(
                  ref.table,
                  ref.windowId,
                  record,
                  manifest.identityPolicyVersion,
                  manifest.graphPolicyVersion,
                  context.loadRunId,
                  provenance
                ) match {
                  case Left(error) =>
                    rejections.append(
                      LoadRejection(
                        index,
                        AnalyticRows.identifierOf(row),
                        LoadRejectionReason.ValidationFailure,
                        error.detail
                      )
                    )
                  case Right((item, recordKey, window)) =>
                    table.putIfAbsent(item, recordKey, window) match {
                      case Left(error) if error.retryable => failure = Some(error)
                      case Left(error) =>
                        rejections.append(
                          LoadRejection(
                            index,
                            Some(recordKey),
                            LoadRejectionReason.UnderlyingFailure,
                            error.detail
                          )
                        )
                      case Right(IdempotencyOutcome.Inserted) => inserted += 1L
                      case Right(IdempotencyOutcome.Unchanged) => unchanged += 1L
                      case Right(IdempotencyOutcome.Conflict) => conflict += 1L
                    }
                }
            }
        }
      } finally stream.close()
      failure match {
        case Some(error) => Left(error)
        case None =>
          LoadSupport.countCheck(ref, rowsRead) match {
            case Some(detail) => Left(incomplete(ref, detail))
            case None =>
              accumulator
                .add(
                  ref.table,
                  ref.windowId,
                  table.tableName,
                  rowsRead,
                  IdempotencyCounts(inserted, unchanged, conflict),
                  rejections.toVector
                )
                .map(_ => ())
          }
      }
    }
}

/**
 * Prepares and loads the semantic tier.
 *
 * TWO STEPS, TWO STAGES.
 *   - [[prepare]] belongs to stage S07: it reads the SEMANTIC_SUMMARIES tables the
 *     [[S3VectorsLoadManifest]] lists, writes each summary's TEXT into ordinary object storage
 *     under a content-addressed key, and builds the [[VectorRecord]] for it with compact metadata
 *     and a pointer to that text. No embedding exists yet, so none is invented (Phase 7 human
 *     decision 8).
 *   - [[index]] belongs to stage S09: given the same records WITH embeddings, it upserts them into
 *     the vector index in bounded batches.
 *
 * THE GATE IS STRUCTURAL. The text goes to the object store and the vector record has no text field
 * at all; the only thing next to a vector is the pointer and the compact metadata that
 * [[VectorMetadataCodec]] allows.
 *
 * THE DECLARED FILTERABLE NAMES ARE ENFORCED, NOT ASSUMED (human architect's decisions 9 and 12).
 * [[prepare]] translates every name of `manifest.filterableMetadata` into the
 * [[VectorFilterField]]s this module writes and REFUSES the manifest, before any text is written,
 * when a name translates to nothing or to a field that the index some summary kind is routed to
 * ([[S3VectorsLoader.indexOf]]) does not keep filterable. The translated fields travel in
 * [[Prepared.filterFields]], so a caller builds its filter from exactly what the manifest promised.
 */
final class S3VectorsLoader(
    objectStore: ObjectStorePort,
    vectors: VectorStorePort,
    rows: TableRowSourcePort,
    textBucket: String,
    context: LoadContext
) {

  /**
   * The records one preparation produced, the report of the text objects it wrote, and the filter
   * fields the manifest's declared names translate to. Every one of `filterFields` is in the
   * `filterFields` of every index a record of this preparation can be routed to.
   */
  final case class Prepared(
      records: Vector[VectorRecord],
      report: LoadReport,
      filterFields: Vector[VectorFilterField]
  )

  def prepare(manifest: S3VectorsLoadManifest): StorageResult[Prepared] =
    if (manifest == null)
      Left(StorageError.invalidRequest(textBucket, "the S3 Vectors load manifest is missing"))
    else
      for {
        _ <- RunScope.checkManifest(
          textBucket,
          context.sourceRunId,
          manifest.provenance,
          manifest.tables
        )
        filterFields <- VectorMetadataCodec.checkDeclaredFilterable(
          manifest.indexName,
          manifest.filterableMetadata,
          S3VectorsLoader.routedIndexes
        )
        provenance <- context.provenanceFor(
          LoadContext.S3VectorsTextTransformation,
          manifest.provenance.sources
        )
        accumulator = new LoadAccumulator(LoadTarget.S3, context)
        records <- LoadSupport
          .ordered(manifest.tables)
          .foldLeft[StorageResult[Vector[VectorRecord]]](Right(Vector.empty)) { (acc, ref) =>
            acc.flatMap(seen => prepareTable(ref, provenance, accumulator).map(seen ++ _))
          }
        report <- accumulator.report(manifest.provenance, LoadContext.S3VectorsTextTransformation)
      } yield Prepared(records, report, filterFields)

  private def prepareTable(
      ref: OutputTableRef,
      provenance: Provenance,
      accumulator: LoadAccumulator
  ): StorageResult[Vector[VectorRecord]] =
    for {
      stream <- rows.read(ref)
      decoded <-
        try TableRowSourcePort.decodeAll[SemanticSummary](stream)
        finally stream.close()
      _ <- LoadSupport.countCheck(ref, decoded.rowsRead) match {
        case Some(detail) =>
          Left(
            StorageError.invalidRequest(
              textBucket,
              s"${ref.table.wire} was not prepared: $detail"
            )
          )
        case None => Right(())
      }
      prepared <- {
        // `decoded.rejections` is a sample capped at LoadReport.MaxRejectionSamples. The true
        // decode-refused count is every row read and not decoded; the refusals below are counted
        // one by one on top of it.
        val decodeRejected = decoded.rowsRead - decoded.rows.size.toLong
        val rejections = mutable.ArrayBuffer.empty[LoadRejection] ++ decoded.rejections
        val sampledDecodeRejections = decoded.rejections.size.toLong
        val records = mutable.ArrayBuffer.empty[VectorRecord]
        var inserted = 0L
        var unchanged = 0L
        var failure: Option[StorageError] = None
        decoded.rows.zipWithIndex.foreach { (summary, position) =>
          if (failure.isEmpty)
            S3VectorsLoader.recordOf(summary, textBucket, provenance) match {
              case Left(detail) =>
                rejections.append(
                  LoadRejection(
                    position.toLong,
                    Option(summary.summaryId),
                    LoadRejectionReason.ValidationFailure,
                    SafeText.sanitize(detail)
                  )
                )
              case Right(record) =>
                ObjectContent.utf8(summary.text) match {
                  case Left(reason) =>
                    rejections.append(
                      LoadRejection(
                        position.toLong,
                        Option(summary.summaryId),
                        LoadRejectionReason.Oversize,
                        SafeText.sanitize(reason)
                      )
                    )
                  case Right(content) =>
                    objectStore.put(
                      ObjectPutRequest(
                        ObjectRef(record.textPointer.bucket, record.textPointer.objectKey),
                        content,
                        "text/plain",
                        provenance,
                        ifAbsentOnly = true
                      )
                    ) match {
                      case Left(error) if error.retryable => failure = Some(error)
                      case Left(error) =>
                        rejections.append(
                          LoadRejection(
                            position.toLong,
                            Option(summary.summaryId),
                            LoadRejectionReason.UnderlyingFailure,
                            error.detail
                          )
                        )
                      case Right(write) =>
                        write.outcome match {
                          case IdempotencyOutcome.Inserted =>
                            inserted += 1L
                            records.append(record)
                          case IdempotencyOutcome.Unchanged =>
                            unchanged += 1L
                            records.append(record)
                          case IdempotencyOutcome.Conflict =>
                            rejections.append(
                              LoadRejection(
                                position.toLong,
                                Option(summary.summaryId),
                                LoadRejectionReason.ContentConflict,
                                "the content-addressed text key holds different bytes"
                              )
                            )
                        }
                    }
                }
            }
        }
        failure match {
          case Some(error) => Left(error)
          case None =>
            accumulator
              .addCounted(
                ref.table,
                ref.windowId,
                textBucket,
                decoded.rowsRead,
                IdempotencyCounts(inserted, unchanged, 0L),
                decodeRejected + (rejections.size.toLong - sampledDecodeRejections),
                rejections.toVector
              )
              .map(_ => records.toVector)
        }
      }
    } yield prepared

  /**
   * Upserts the prepared records into their index, in bounded batches. A record without an
   * embedding is refused by the vector store with its reason, so running this in stage S07 reports
   * exactly that rather than writing a placeholder.
   */
  def index(
      indexName: VectorIndexName,
      records: Vector[VectorRecord],
      manifestProvenance: Provenance
  ): StorageResult[LoadReport] = {
    val accumulator = new LoadAccumulator(LoadTarget.S3Vectors, context)
    RunScope
      .checkManifestRun(vectors.vectorBucket, context.sourceRunId, manifestProvenance)
      .flatMap(_ => indexBatches(indexName, records))
      .flatMap { (counts, rejected) =>
        accumulator
          .add(
            OutputTable.SemanticSummaries,
            None,
            vectors.vectorBucket,
            records.size.toLong,
            counts,
            rejected
          )
          .flatMap(_ =>
            accumulator.report(manifestProvenance, LoadContext.S3VectorsIndexTransformation)
          )
      }
  }

  /** Upserts every batch; the store's per-batch rejection lists are complete, not sampled. */
  private def indexBatches(
      indexName: VectorIndexName,
      records: Vector[VectorRecord]
  ): StorageResult[(IdempotencyCounts, Vector[LoadRejection])] =
    records
      .grouped(VectorRecord.MaxBatchRecords)
      .toVector
      .foldLeft[StorageResult[(IdempotencyCounts, Vector[LoadRejection])]](
        Right(IdempotencyCounts.empty -> Vector.empty)
      ) { (acc, batch) =>
        acc.flatMap { (counts, rejected) =>
          vectors
            .upsert(indexName, batch)
            .map(result =>
              IdempotencyCounts(
                counts.inserted + result.outcomes.inserted,
                counts.unchanged + result.outcomes.unchanged,
                counts.conflict + result.outcomes.conflict
              ) -> (rejected ++ result.rejected)
            )
        }
      }
}

object S3VectorsLoader {

  /** The vector document class of each summary kind. */
  def documentTypeOf(kind: SummaryKind): VectorDocumentType = kind match {
    case SummaryKind.ResearcherProfile => VectorDocumentType.ResearcherProfile
    case SummaryKind.Community => VectorDocumentType.CollaborationCommunity
    case SummaryKind.CollaborationPath => VectorDocumentType.CollaborationPath
    case SummaryKind.Work => VectorDocumentType.PaperAbstract
    case SummaryKind.Topic => VectorDocumentType.TopicInstitutionSummary
  }

  /** The index one summary belongs in. */
  def indexOf(kind: SummaryKind): VectorIndexName = VectorIndexName.of(documentTypeOf(kind))

  /**
   * Every index a summary of an S3 Vectors manifest can be routed to: the index of every
   * [[SummaryKind]]. A manifest covers the SEMANTIC_SUMMARIES tables, whose rows may be of any
   * kind, so a declared filterable name must be honoured by each of these indexes.
   */
  val routedIndexes: Vector[VectorIndexName] = SummaryKind.values.toVector.map(indexOf).distinct

  /** The value the producer writes for an identifier fact it does not have. */
  val AbsentIdentifierSentinel = "none"

  /**
   * One fact read into an identifier-valued metadata field.
   *
   *   - The fact is absent, or holds the producer's sentinel [[AbsentIdentifierSentinel]]
   *     (`"none"`, written by the Spark summaries for a work with no venue): the field is ABSENT.
   *     Copying the sentinel into [[VectorMetadata.venueId]], which core validates as a venue
   *     identifier, would refuse the whole summary; leaving it absent is what the sentinel means.
   *   - The fact holds a valid identifier of `kind`: that identifier.
   *   - Anything else is REFUSED with the fact's name (human architect's decision 13, Phase 7): a
   *     malformed identifier is a producer defect, and dropping it silently would load the summary
   *     with a filter field missing and no counter saying so. The refusal becomes the summary's
   *     rejection in the load report.
   */
  def identifierFact(
      facts: Map[String, String],
      name: String,
      kind: IdKind
  ): Either[String, Option[String]] =
    Option(facts).getOrElse(Map.empty).get(name) match {
      case None => Right(None)
      case Some(AbsentIdentifierSentinel) => Right(None)
      case Some(value) if kind.isValid(value) => Right(Some(value))
      case Some(value) =>
        Left(
          SafeText.sanitize(
            s"the fact '$name' holds '${Option(value).getOrElse("").take(80)}', which is neither " +
              s"a valid ${kind.label} nor the producer's absent-value sentinel " +
              s"'$AbsentIdentifierSentinel'"
          )
        )
    }

  /**
   * The length of a collaboration path, from the facts the summary carries.
   *
   * The summary names it `hopCount`; `pathLength` is accepted as an alias so a future generator
   * that uses the metadata field's own name still loads. The hop count wins when both are present.
   */
  def pathLengthOf(facts: Map[String, String]): Option[Int] =
    Option(facts)
      .getOrElse(Map.empty)
      .get("hopCount")
      .orElse(Option(facts).getOrElse(Map.empty).get("pathLength"))
      .flatMap(_.toIntOption)

  /**
   * The vector record of one semantic summary: its key, its index, its compact metadata, and the
   * pointer to the text in ordinary object storage. NO embedding and no model, because stage S08
   * produces those.
   *
   * A summary whose kind needs a window, a path pair or a path length and does not carry one cannot
   * produce valid metadata, and is REFUSED with the reason rather than loaded with a guessed value.
   */
  def recordOf(
      summary: SemanticSummary,
      textBucket: String,
      provenance: Provenance
  ): Either[String, VectorRecord] = {
    val documentType = documentTypeOf(summary.kind)
    val facts = Option(summary.facts).getOrElse(Map.empty)
    // THE WINDOW OF A PAPER IS ITS PUBLICATION YEAR, IN BOTH FIELDS.
    // `SummaryKind.Work` is not windowed, so `summary.window` is always absent for a paper, while
    // `VectorMetadata` requires a window for every `paper-abstract` record and its own contract says
    // "For a paper this is the publication year in both fields". The year is a computed fact of the
    // summary. Observed on the step (e) export: all 20 WORK summaries carry `year` and no window,
    // and reading only `summary.window` refused every one of them.
    val window = summary.window
      .map(w => (w.startYear, w.endYear))
      .orElse(
        if (documentType != VectorDocumentType.PaperAbstract) None
        else facts.get("year").flatMap(_.toIntOption).map(year => (year, year))
      )
    // THE LENGTH OF A PATH IS ITS HOP COUNT.
    // `VectorMetadata` requires `pathLength` for every `collaboration-path` record. The summary
    // carries it under the fact name `hopCount`. Observed on the step (e) export: all 36
    // COLLABORATION_PATH summaries carry `hopCount` and none carries `pathLength`, and reading only
    // `pathLength` refused every one of them. Both names are accepted, the summary's own first.
    val pathLength = pathLengthOf(facts)
    val source = Option(provenance.sources)
      .getOrElse(Vector.empty)
      .headOption
      .map(_.source)
      .orElse(Some(SourceType.Dblp))
    for {
      researcherId <-
        if (documentType == VectorDocumentType.ResearcherProfile) Right(Some(summary.subjectId))
        else identifierFact(facts, "researcherA", IdKind.Researcher)
      coResearcherId <- identifierFact(facts, "researcherB", IdKind.Researcher)
      venueId <- identifierFact(facts, "venueId", IdKind.Venue)
      institutionId <- identifierFact(facts, "institutionId", IdKind.Institution)
      metadata = VectorMetadata(
        documentType,
        summary.subjectId,
        researcherId = researcherId,
        coResearcherId = coResearcherId,
        communityId =
          if (documentType == VectorDocumentType.CollaborationCommunity) Some(summary.subjectId)
          else None,
        workId =
          if (documentType == VectorDocumentType.PaperAbstract) Some(summary.subjectId)
          else None,
        venueId = venueId,
        topicId =
          if (documentType == VectorDocumentType.TopicInstitutionSummary) Some(summary.subjectId)
          else None,
        institutionId = institutionId,
        source = source,
        windowStartYear = window.map(_._1),
        windowEndYear = window.map(_._2),
        pathLength = pathLength,
        identityPolicyVersion = summary.identityPolicyVersion,
        graphPolicyVersion = summary.graphPolicyVersion,
        runId = summary.provenance.pipelineRunId,
        attributes = Map.empty
      )
      pointer <- S3Layout
        .semanticTextKey(documentType, summary.subjectId, summary.textHash)
        .left
        .map(_.detail)
        .map(key => ObjectPointer(textBucket, key, summary.textHash))
      record = VectorRecord(
        VectorRecord.family.current,
        summary.summaryId,
        indexOf(summary.kind),
        metadata,
        pointer,
        None,
        None,
        summary.provenance
      )
      valid <- Validation.validate(record).left.map(_.message)
    } yield valid
  }

  /**
   * The index specification of one required index, with the provenance of the run that creates it.
   * The DIMENSION is supplied by the caller and is not invented here: the embedding model is chosen
   * in stage S08 (Phase 7 human decision 8).
   */
  def specOf(
      indexName: VectorIndexName,
      vectorBucket: String,
      dimension: Int,
      metric: DistanceMetric,
      embeddingModelId: Option[String],
      provenance: Provenance
  ): Either[String, VectorIndexSpec] =
    Validation
      .validate(
        VectorIndexSpec(
          VectorIndexSpec.family.current,
          indexName,
          vectorBucket,
          dimension,
          metric,
          indexName.filterFields,
          embeddingModelId,
          provenance
        )
      )
      .left
      .map(_.message)
}

/**
 * Copies the tables of one export into the curated prefix of ordinary object storage as JSONL, and
 * registers every object it writes in the artifact registry.
 *
 * WHY JSONL AND NOT A BYTE COPY. The loader READS rows through the row source, decodes each one
 * through its core codec ([[AnalyticRows.validate]]) and writes the decoded record's canonical
 * JSON, so what lands in the curated prefix is a valid record; a byte copy would move an invalid
 * row unexamined. A row that does not decode is a [[LoadRejection]] and is not copied.
 *
 * A TABLE WHOSE EVERY ROW IS REFUSED IS NOT WRITTEN. No object is written and nothing is registered
 * for it, so the registry never names an object of that table that holds no valid record; the table
 * is reported with `rowsRejected == rowsRead` and is listed in
 * [[S3CuratedLoader.CuratedLoad.unwrittenTables]]. A table that holds NO rows at all is different:
 * it is written as one empty object and registered with `recordCount` 0, which is a true statement
 * about the export.
 *
 * REGISTRATION FOLLOWS THE OBJECT, AND A RERUN WRITES NOTHING. For each object:
 *   - the put found the key holding DIFFERENT bytes (CONFLICT): the rows are counted as conflicts
 *     and NOTHING is registered, because registering would claim this run produced bytes it did not
 *     write;
 *   - otherwise the registry is read by pointer first. An entry that names the same object, size,
 *     record type, record count and producing run is UNCHANGED and is not rewritten (its
 *     `registeredAt` is the first run's). An absent entry is written. An entry that disagrees, or a
 *     conditional write that conflicts, REFUSES the load with a condition-failed error, because the
 *     registry would then contradict the object store.
 *
 * The registry outcomes are counted in [[S3CuratedLoader.CuratedLoad.registrations]], returned by
 * [[loadDetailed]]; [[load]] returns the same report, and since a disagreeing registration is a
 * refusal of the whole load, a successful [[load]] means every written object is registered.
 *
 * RUN SCOPE. Before anything is read, [[RunScope.checkManifest]] refuses a manifest produced by a
 * run other than [[LoadContext.sourceRunId]] and any table reference whose path does not name it.
 */
final class S3CuratedLoader(
    objectStore: ObjectStorePort,
    registry: ArtifactRegistryStore,
    rows: TableRowSourcePort,
    curatedBucket: String,
    context: LoadContext
) {
  import S3CuratedLoader.*

  /** Rows per written JSONL object, so every object stays a bounded object. */
  val maxRowsPerObject: Int = 5000

  /** Loads the manifest and returns the row report; see [[loadDetailed]] for the registry. */
  def load(manifest: S3LoadManifest): StorageResult[LoadReport] =
    loadDetailed(manifest).map(_.report)

  /** Loads the manifest and returns the row report, the registry outcomes and unwritten tables. */
  def loadDetailed(manifest: S3LoadManifest): StorageResult[CuratedLoad] =
    if (manifest == null)
      Left(StorageError.invalidRequest(curatedBucket, "the S3 load manifest is missing"))
    else if (manifest.bucketName != curatedBucket)
      Left(
        StorageError.invalidRequest(
          curatedBucket,
          s"this manifest loads '${manifest.bucketName}' and this adapter serves '$curatedBucket'"
        )
      )
    else
      for {
        _ <- RunScope.checkManifest(
          curatedBucket,
          context.sourceRunId,
          manifest.provenance,
          manifest.tables
        )
        provenance <- context.provenanceFor(
          LoadContext.S3Transformation,
          manifest.provenance.sources
        )
        accumulator = new LoadAccumulator(LoadTarget.S3, context)
        tally = new RegistrationTally
        _ <- LoadSupport
          .ordered(manifest.tables)
          .foldLeft[StorageResult[Unit]](Right(())) { (acc, ref) =>
            acc.flatMap(_ => copyTable(ref, manifest, provenance, accumulator, tally))
          }
        report <- accumulator.report(manifest.provenance, LoadContext.S3Transformation)
      } yield CuratedLoad(report, tally.counts, tally.skipped, tally.unwritten.toVector)

  private def copyTable(
      ref: OutputTableRef,
      manifest: S3LoadManifest,
      provenance: Provenance,
      accumulator: LoadAccumulator,
      tally: RegistrationTally
  ): StorageResult[Unit] =
    rows.read(ref).flatMap { stream =>
      val lines = mutable.ArrayBuffer.empty[String]
      val rejections = mutable.ArrayBuffer.empty[LoadRejection]
      var rowsRead = 0L
      var failure: Option[StorageError] = None
      try {
        var finished = false
        while (!finished && failure.isEmpty) stream.next() match {
          case None => finished = true
          case Some(Left(error)) => failure = Some(error)
          case Some(Right(row)) =>
            val index = rowsRead
            rowsRead += 1L
            // WHAT LANDS IN THE CURATED PREFIX HAS BEEN DECODED. A row that does not decode into
            // its record is a refusal: it is neither copied nor registered, so the registry never
            // claims an object holds valid records of a type when it does not.
            AnalyticRows.validate(ref.table, row) match {
              case Left(refusal) =>
                rejections.append(
                  LoadRejection(
                    index,
                    AnalyticRows.identifierOf(row),
                    refusal.reason,
                    refusal.detail
                  )
                )
              case Right(record) =>
                lines.append(ujson.write(scholarchain.core.json.Json.canonicalize(record)))
            }
        }
      } finally stream.close()
      failure match {
        case Some(error) => Left(error)
        case None =>
          LoadSupport.countCheck(ref, rowsRead) match {
            case Some(detail) =>
              Left(
                StorageError.invalidRequest(
                  curatedBucket,
                  s"${ref.table.wire} was not copied: $detail"
                )
              )
            case None =>
              val written: StorageResult[IdempotencyCounts] =
                if (rowsRead > 0L && lines.isEmpty) {
                  // EVERY ROW WAS REFUSED: no object, no registration, and the table is reported.
                  tally.unwritten.append(ref)
                  Right(IdempotencyCounts.empty)
                } else writeParts(ref, manifest, provenance, lines.toVector, tally)
              written.flatMap { counts =>
                accumulator
                  .add(
                    ref.table,
                    ref.windowId,
                    curatedBucket,
                    rowsRead,
                    counts,
                    rejections.toVector
                  )
                  .map(_ => ())
              }
          }
      }
    }

  /**
   * Writes the rows of one table as bounded JSONL objects and registers each one.
   *
   * A row is counted INSERTED when the object holding it was written, UNCHANGED when the object was
   * already there with the same bytes, and CONFLICT when the key held other bytes; so a re-run of
   * the same export reports every row unchanged and the load is a provable no-op.
   */
  private def writeParts(
      ref: OutputTableRef,
      manifest: S3LoadManifest,
      provenance: Provenance,
      lines: Vector[String],
      tally: RegistrationTally
  ): StorageResult[IdempotencyCounts] = {
    val parts =
      if (lines.isEmpty) Vector(Vector.empty) else lines.grouped(maxRowsPerObject).toVector
    parts.zipWithIndex
      .foldLeft[StorageResult[IdempotencyCounts]](Right(IdempotencyCounts.empty)) { (acc, part) =>
        val (partLines, index) = part
        acc.flatMap(counts =>
          for {
            key <- S3Layout.curatedTableKey(
              ref.table,
              manifest.graphPolicyVersion,
              ref.windowId,
              context.sourceRunId,
              index
            )
            content <- ObjectContent
              .utf8(partLines.mkString("", "\n", if (partLines.isEmpty) "" else "\n"))
              .left
              .map(reason => StorageError.invalidRequest(curatedBucket, reason))
            write <- objectStore.put(
              ObjectPutRequest(
                ObjectRef(curatedBucket, key),
                content,
                "application/x-ndjson",
                provenance,
                ifAbsentOnly = true
              )
            )
            registration <- register(ref, write, partLines.size.toLong, provenance)
          } yield {
            tally.record(registration)
            write.outcome match {
              case IdempotencyOutcome.Inserted =>
                IdempotencyCounts(
                  counts.inserted + partLines.size.toLong,
                  counts.unchanged,
                  counts.conflict
                )
              case IdempotencyOutcome.Unchanged =>
                IdempotencyCounts(
                  counts.inserted,
                  counts.unchanged + partLines.size.toLong,
                  counts.conflict
                )
              case IdempotencyOutcome.Conflict =>
                IdempotencyCounts(
                  counts.inserted,
                  counts.unchanged,
                  counts.conflict + partLines.size.toLong
                )
            }
          }
        )
      }
  }

  /**
   * Registers one written object, or `None` when it must not be registered (the put was a
   * CONFLICT). A registration that disagrees with the stored one is a condition-failed error.
   */
  private def register(
      ref: OutputTableRef,
      write: ObjectWriteResult,
      recordCount: Long,
      provenance: Provenance
  ): StorageResult[Option[IdempotencyOutcome]] =
    if (write.outcome == IdempotencyOutcome.Conflict) Right(None)
    else
      for {
        item <- registrationOf(ref, write, recordCount, provenance)
        existing <- registry.byPointer(item.pointer)
        outcome <- existing match {
          case Some(stored) if sameRegistration(stored, item) =>
            Right(IdempotencyOutcome.Unchanged)
          case Some(stored) => Left(disagreement(item, Some(stored)))
          case None =>
            registry.write(item, WriteCondition.IfAbsent).flatMap { result =>
              result.outcome match {
                case IdempotencyOutcome.Conflict => Left(disagreement(item, None))
                case other => Right(other)
              }
            }
        }
      } yield Some(outcome)

  private def registrationOf(
      ref: OutputTableRef,
      write: ObjectWriteResult,
      recordCount: Long,
      provenance: Provenance
  ): StorageResult[ArtifactRegistry] =
    Validation
      .validate(
        ArtifactRegistry(
          ArtifactRegistry.family.current,
          ArtifactKind.OutputTable,
          write.version.ref.bucket,
          write.version.ref.objectKey,
          write.version.contentHash,
          write.version.versionId,
          write.version.sizeBytes,
          Some(ref.table.recordType),
          Some(recordCount),
          context.sourceRunId,
          context.clock.nowUtcText(),
          provenance
        )
      )
      .left
      .map(errors =>
        StorageError.invalidRequest(
          curatedBucket,
          s"the artifact registration is not valid: ${errors.message}"
        )
      )

  private def disagreement(item: ArtifactRegistry, stored: Option[ArtifactRegistry]) =
    StorageError.conditionFailed(
      registry.tableName,
      s"the registry already holds a different registration for ${item.objectKey}" +
        stored
          .map(s =>
            s" (produced by '${s.producedByRunId}', ${s.recordCount.getOrElse(0L)} records of " +
              s"${s.recordType.getOrElse("(none)")}, ${s.sizeBytes} bytes)"
          )
          .getOrElse("") +
        s"; this load registers ${item.recordCount.getOrElse(0L)} records of " +
        s"${item.recordType.getOrElse("(none)")} produced by '${item.producedByRunId}'. The " +
        "registry would contradict the object store, so nothing is overwritten and the load stops"
    )
}

object S3CuratedLoader {

  /**
   * What one curated load did.
   *
   * @param registrations
   *   the registry outcome of every object that was registered: INSERTED when this load wrote the
   *   entry, UNCHANGED when an identical entry was already there and nothing was written. CONFLICT
   *   never appears, because a disagreeing entry refuses the load.
   * @param registrationsSkipped
   *   objects NOT registered because the put found the key holding other bytes
   * @param unwrittenTables
   *   tables that held rows of which every one was refused, so no object was written for them
   */
  final case class CuratedLoad(
      report: LoadReport,
      registrations: IdempotencyCounts,
      registrationsSkipped: Long,
      unwrittenTables: Vector[OutputTableRef]
  )

  /**
   * True when a stored registration names the same artifact as the offered one: same kind, object,
   * content hash, size, record type, record count and producing run. `registeredAt`, the object
   * version and the provenance of the registering load are not compared, because they describe WHEN
   * and BY WHICH LOAD the entry was written, not what it says.
   */
  def sameRegistration(stored: ArtifactRegistry, offered: ArtifactRegistry): Boolean =
    stored.artifactKind == offered.artifactKind &&
      stored.bucket == offered.bucket &&
      stored.objectKey == offered.objectKey &&
      stored.contentHash == offered.contentHash &&
      stored.sizeBytes == offered.sizeBytes &&
      stored.recordType == offered.recordType &&
      stored.recordCount == offered.recordCount &&
      stored.producedByRunId == offered.producedByRunId

  /** The registry outcomes of one load, collected as objects are written. */
  private final class RegistrationTally {
    private var inserted = 0L
    private var unchanged = 0L
    var skipped: Long = 0L
    val unwritten: mutable.ArrayBuffer[OutputTableRef] = mutable.ArrayBuffer.empty

    def record(outcome: Option[IdempotencyOutcome]): Unit = outcome match {
      case Some(IdempotencyOutcome.Inserted) => inserted += 1L
      case Some(IdempotencyOutcome.Unchanged) => unchanged += 1L
      case Some(IdempotencyOutcome.Conflict) => ()
      case None => skipped += 1L
    }

    def counts: IdempotencyCounts = IdempotencyCounts(inserted, unchanged, 0L)
  }
}

/** The prefix each loader writes into, for a report that names where data landed. */
object LoaderPrefixes {
  val curated: scholarchain.storage.s3.S3Prefix = scholarchain.storage.s3.S3Prefix.Curated
  val graph: scholarchain.storage.s3.S3Prefix = scholarchain.storage.s3.S3Prefix.Graph
  val semanticContext: scholarchain.storage.s3.S3Prefix =
    scholarchain.storage.s3.S3Prefix.SemanticContext
  val reports: scholarchain.storage.s3.S3Prefix = scholarchain.storage.s3.S3Prefix.Reports
  val logs: scholarchain.storage.s3.S3Prefix = scholarchain.storage.s3.S3Prefix.Logs
  val raw: scholarchain.storage.s3.S3Prefix = scholarchain.storage.s3.S3Prefix.Raw
}
