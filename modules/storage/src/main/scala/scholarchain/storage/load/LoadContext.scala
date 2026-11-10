package scholarchain.storage.load

import scala.collection.mutable

import scholarchain.core.model.{
  IdempotencyCounts,
  LoadRejection,
  LoadReport,
  LoadTarget,
  OutputTable,
  OutputTableRef,
  Provenance,
  SourceRef,
  TableLoadResult
}
import scholarchain.core.ports.{StorageError, StorageResult}
import scholarchain.core.validation.Validation
import scholarchain.storage.{ProvenanceDepth, StorageClock}

/**
 * What one load run knows about itself, and the provenance it stamps on everything it writes.
 *
 * THE THREE CARRIED CONDITIONS ARE IMPLEMENTED HERE, NOT ASSERTED IN PROSE.
 *   1. A Phase 6 aggregate row carries the SNAPSHOT-LEVEL source reference
 *      `j09-export:<hadoop run id>`. [[provenanceFor]] copies the manifest's source references
 *      unchanged, so nothing is invented, and [[provenanceDepth]] reports whether any of them is a
 *      snapshot export. No adapter writes such a value under a name that means "source record"
 *      ([[ProvenanceDepth.resolvableSourceRecordIds]]), so a reader cannot mistake one for the
 *      other.
 *   2. No output row carries the entity-resolution run identifier; the run manifest is the only
 *      link. A load therefore records the SPARK run it read ([[sourceRunId]]) and never claims an
 *      entity-resolution run it cannot see. [[entityResolutionRunId]] is deliberately absent from
 *      this type.
 *   3. The identity policy in force is recorded on every report ([[identityPolicyVersion]]) and is
 *      UNTUNED and unvalidated. [[carriedConditions]] travels into the generated bulk-load manifest
 *      so the statement cannot be separated from the data it qualifies.
 *
 * @param loadRunId
 *   the loader's own run; it equals `provenance.pipelineRunId` on every report
 * @param sourceRunId
 *   the Spark analytics run whose output is being loaded
 */
final case class LoadContext(
    loadRunId: String,
    sourceRunId: String,
    identityPolicyVersion: String,
    graphPolicyVersion: String,
    transformationVersion: String,
    codeVersion: Option[String],
    clock: StorageClock
) {

  /**
   * The provenance of what this load writes: the manifest's own source references, this run, and
   * the loading step that produced the stored element.
   */
  def provenanceFor(
      transformationId: String,
      sources: Vector[SourceRef]
  ): StorageResult[Provenance] =
    Provenance
      .create(sources, loadRunId, transformationId, transformationVersion, codeVersion)
      .left
      .map(errors =>
        StorageError.invalidRequest(
          "load",
          s"the provenance of this load is not valid: ${errors.message}"
        )
      )

  /** How deep the provenance of a load reaches, given the manifest it read. */
  def provenanceDepth(manifestProvenance: Provenance): ProvenanceDepth =
    ProvenanceDepth.of(manifestProvenance)
}

object LoadContext {

  /** The transformation identifier of each loader, as the run ledger and provenance record it. */
  val NeptuneTransformation = "storage.load-neptune"
  val NeptuneBulkTransformation = "storage.generate-neptune-bulk-load"
  val DynamoDbTransformation = "storage.load-dynamodb"
  val S3VectorsTextTransformation = "storage.load-semantic-text"
  val S3VectorsIndexTransformation = "storage.load-s3-vectors"
  val S3Transformation = "storage.load-s3"

  /**
   * The statements that must travel with every number any Phase 7 load reports, carried from the
   * Phase 5 and Phase 6 findings. They are written into the generated bulk-load manifest and are
   * quoted in the load report, so a count cannot be read as more than it is.
   */
  val carriedConditions: Vector[String] = Vector(
    "Identity policy er-researcher-v1 is untuned and has no human gold labels, so nothing loaded " +
      "is validated identity truth.",
    "Aggregate rows carry the snapshot-level source reference j09-export:<hadoop run id>, which " +
      "is not a resolvable source record; the chain runs row -> provenance.pipelineRunId -> the " +
      "Spark run manifest.",
    "No output row carries the entity-resolution run identifier; the run manifest is the only link."
  )
}

/**
 * Accumulates the result of one load, table by table, and builds the [[LoadReport]].
 *
 * It keeps the report's own invariants true by construction: `outcomes.total == rowsRead -
 * rowsRejected` and `rowsWritten == outcomes.inserted` for every table, the rejection list is a
 * BOUNDED SAMPLE of at most [[LoadReport.MaxRejectionSamples]] entries while the true count stays
 * in the per-table counts, and every result names one of the report's resources.
 */
final class LoadAccumulator(target: LoadTarget, context: LoadContext) {
  private val results = mutable.ArrayBuffer.empty[TableLoadResult]
  private val rejections = mutable.ArrayBuffer.empty[LoadRejection]
  private val resources = mutable.LinkedHashSet.empty[String]
  private var rejectedTotal = 0L
  private val startedAt = context.clock.nowUtcText()

  /**
   * Records one loaded table whose rejection list is COMPLETE: every refused row is in
   * `tableRejections`, so its size is the true refused count.
   */
  def add(
      table: OutputTable,
      windowId: Option[String],
      resourceName: String,
      rowsRead: Long,
      outcomes: IdempotencyCounts,
      tableRejections: Vector[LoadRejection]
  ): StorageResult[TableLoadResult] =
    addCounted(
      table,
      windowId,
      resourceName,
      rowsRead,
      outcomes,
      Option(tableRejections).getOrElse(Vector.empty).size.toLong,
      tableRejections
    )

  /**
   * Records one loaded table whose rejection list may be a BOUNDED SAMPLE.
   *
   * `rowsRejected` is the true number of refused rows and becomes the table's count; the sample is
   * only evidence. `TableRowSourcePort.decodeAll` keeps at most [[LoadReport.MaxRejectionSamples]]
   * refusals, so a caller that decoded through it passes `rowsRead - decoded rows` here, not the
   * sample's size. A sample LARGER than the count it claims to sample is refused as a counting
   * error.
   */
  def addCounted(
      table: OutputTable,
      windowId: Option[String],
      resourceName: String,
      rowsRead: Long,
      outcomes: IdempotencyCounts,
      rowsRejected: Long,
      rejectionSample: Vector[LoadRejection]
  ): StorageResult[TableLoadResult] = {
    val sample = Option(rejectionSample).getOrElse(Vector.empty)
    if (sample.size.toLong > rowsRejected)
      Left(
        StorageError.invalidRequest(
          resourceName,
          s"the counts of ${table.wire} do not add up: ${sample.size} sampled rejections for " +
            s"$rowsRejected refused rows"
        )
      )
    else {
      val result = TableLoadResult(
        table,
        windowId,
        target,
        resourceName,
        rowsRead,
        outcomes.inserted,
        rowsRejected,
        outcomes
      )
      Validation
        .validate(result)
        .left
        .map(errors =>
          StorageError.invalidRequest(
            resourceName,
            s"the counts of ${table.wire} do not add up: ${errors.message}"
          )
        )
        .map { valid =>
          results.append(valid)
          resources.add(resourceName)
          rejectedTotal += rowsRejected
          sample.foreach(rejection =>
            if (rejections.size < LoadReport.MaxRejectionSamples) rejections.append(rejection)
          )
          valid
        }
    }
  }

  /** How many tables have been recorded. */
  def tableCount: Int = results.size

  /** The true number of refused rows, which the sampled list never reports. */
  def rejectedCount: Long = rejectedTotal

  /** The report of this load. */
  def report(manifestProvenance: Provenance, transformationId: String): StorageResult[LoadReport] =
    if (results.isEmpty)
      Left(
        StorageError.invalidRequest(
          "load",
          "a load report names at least one table; the manifest listed none that could be read"
        )
      )
    else
      context
        .provenanceFor(transformationId, manifestProvenance.sources)
        .flatMap { provenance =>
          val report = LoadReport(
            LoadReport.family.current,
            context.loadRunId,
            context.sourceRunId,
            target,
            resources.toVector,
            context.identityPolicyVersion,
            context.graphPolicyVersion,
            startedAt,
            context.clock.nowUtcText(),
            results.toVector,
            rejections.toVector,
            provenance
          )
          Validation
            .validate(report)
            .left
            .map(errors =>
              StorageError
                .invalidRequest("load", s"the load report is not valid: ${errors.message}")
            )
        }
}

/** Shared helpers of the loaders. */
object LoadSupport {

  /** The tables of a manifest in load order: nodes before edges, then by table and window. */
  def ordered(tables: Vector[OutputTableRef]): Vector[OutputTableRef] =
    Option(tables)
      .getOrElse(Vector.empty)
      .sortBy(ref =>
        (
          if (ref.table == OutputTable.Nodes) 0 else if (ref.table == OutputTable.Edges) 1 else 2,
          Option(ref.table).map(_.wire).getOrElse(""),
          ref.windowId.getOrElse("")
        )
      )

  /**
   * Checks the row count a manifest promised against the rows actually read, and reports a
   * difference as a refusal of the whole table rather than a silent mismatch.
   */
  def countCheck(ref: OutputTableRef, rowsRead: Long): Option[String] =
    if (ref.recordCount == rowsRead) None
    else
      Some(
        s"the manifest promises ${ref.recordCount} rows and the table holds $rowsRead"
      )
}
