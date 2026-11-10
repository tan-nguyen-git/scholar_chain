package scholarchain.storage.load

import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.core.ports.{RowCodec, StorageError, StorageResult, TableRow}
import scholarchain.core.validation.ErrorCode
import upickle.default.ReadWriter

/**
 * Decodes a row of ANY output table through the core codec of the record that table holds, and
 * gives it back as canonical JSON.
 *
 * WHY THIS EXISTS. Two loaders write rows they do not decode into a record of their own:
 * [[DynamoDbAnalyticsLoader]] stores an analytic row as one serving item, and [[S3CuratedLoader]]
 * copies a row into the curated prefix. Both are generic over the table, so neither could name a
 * record type at a call site, and both therefore wrote rows WITHOUT validating them while their
 * scaladoc claimed the opposite. That was a real defect, found by the cross-module adversarial
 * tests: a row with a well-formed but WRONG identifier, which is exactly the shape of the stale
 * COAUTHORED_WITH identifiers of Phase 6 runs 0003 to 0009, became a serving item, and a row with
 * no provenance at all became an item stamped with the LOAD's provenance.
 *
 * [[OutputTable.recordType]] names the core schema family of a table's rows, so the dispatch below
 * is a total function from the table to that record's codec. The core validator then does the work
 * it already does for the graph loader and the vector prepare: it recomputes every derived
 * identifier from the row's own content and refuses a row whose provenance is absent or invalid.
 *
 * NOTHING IS WIDENED. A decoded record is re-encoded to its canonical JSON, so what a loader stores
 * is the record's own wire form and not whatever the reader happened to produce.
 */
object AnalyticRows {

  /** Why a row was refused, and the operator-facing detail. */
  final case class Refusal(reason: LoadRejectionReason, detail: String)

  /**
   * The decoded, re-encoded row of one table, or the refusal. The record identifier, when the row
   * carries one that could be read, travels with the refusal so a rejection names the row.
   */
  def validate(table: OutputTable, row: TableRow): Either[Refusal, ujson.Obj] =
    if (table == null)
      Left(Refusal(LoadRejectionReason.ValidationFailure, "the output table is missing"))
    else if (row == null)
      Left(Refusal(LoadRejectionReason.DecodeFailure, "the row is missing"))
    else decodeOf(table)(row)

  /** The identifier a refused row names, when its shape allowed one to be read. */
  def identifierOf(row: TableRow): Option[String] =
    Option(row).flatMap(r =>
      Vector(
        "recordId",
        "edgeId",
        "nodeId",
        "researcherId",
        "componentId",
        "communityId",
        "pathId",
        "summaryId",
        "workId"
      ).flatMap(field => r.text(field)).headOption
    )

  /**
   * One row through one record's codec. A shape error is a decode failure and a contract violation
   * is a validation failure, the same split core applies when it decodes a whole table.
   */
  private def through[A: ReadWriter](row: TableRow): Either[Refusal, ujson.Obj] =
    RowCodec.decode[A](row) match {
      case Left(error) =>
        val reason =
          if (
            error.codes.contains(ErrorCode.MalformedJson) || error.codes.contains(ErrorCode.Missing)
          )
            LoadRejectionReason.DecodeFailure
          else LoadRejectionReason.ValidationFailure
        Left(Refusal(reason, SafeText.sanitize(error.message)))
      case Right(value) =>
        Json
          .encode(value)
          .left
          .map(errors =>
            Refusal(LoadRejectionReason.ValidationFailure, SafeText.sanitize(errors.message))
          )
          .map(text => ujson.Obj.from(ujson.read(text).obj.toVector))
    }

  /**
   * The codec of each table's rows. Total over [[OutputTable]], because the curated copy may carry
   * any table and a missing case would be a row written without validation.
   */
  private def decodeOf(table: OutputTable): TableRow => Either[Refusal, ujson.Obj] = table match {
    case OutputTable.Works => through[WorkRecord]
    case OutputTable.CanonicalResearchers => through[CanonicalResearcher]
    case OutputTable.Authorships => through[AuthorshipRecord]
    case OutputTable.Venues => through[Venue]
    case OutputTable.Institutions => through[Institution]
    case OutputTable.Topics => through[Topic]
    case OutputTable.Nodes => through[GraphNode]
    case OutputTable.Edges => through[GraphEdge]
    case OutputTable.CoauthorEdges => through[CoauthorEdge]
    case OutputTable.ResearcherMetrics => through[ResearcherMetrics]
    case OutputTable.Components => through[ConnectedComponent]
    case OutputTable.ComponentSummaries => through[ComponentSummary]
    case OutputTable.CommunityMemberships => through[CommunityMembership]
    case OutputTable.CommunitySummaries => through[CommunitySummary]
    case OutputTable.CrossCommunityEdges => through[CrossCommunityEdge]
    case OutputTable.BridgeMeasures => through[BridgeMeasure]
    case OutputTable.KCoreSummaries => through[KCoreSummary]
    case OutputTable.PathEvidence => through[PathEvidence]
    case OutputTable.PathLengthEstimates => through[PathLengthEstimate]
    case OutputTable.SemanticSummaries => through[SemanticSummary]
    case OutputTable.TemporalDeltas => through[WindowDelta]
    case OutputTable.TemporalSummaries => through[WindowPairSummary]
  }
}

/**
 * The run-scope guard: a table reference must belong to the run its manifest names.
 *
 * WHY. The output layout puts the producing run in the path (`.../run=<runId>/`), so a manifest can
 * point at ANY run's directory. Without this check a loader reads another run's rows and stores,
 * keys and registers them under the run its own manifest names, which falsifies provenance
 * (CLAUDE.md) and is exactly how a stale directory - the Phase 6 runs 0003 to 0009 with their stale
 * COAUTHORED_WITH identifiers - would be loaded as if it were fresh.
 *
 * WHAT IT CHECKS.
 *   1. [[checkManifestRun]]: the run the MANIFEST names (`manifest.provenance.pipelineRunId`) is
 *      the run the load context says it reads ([[LoadContext.sourceRunId]]). Without it a context
 *      built for one run could load another run's manifest and stamp, key and register its rows
 *      under the wrong source run.
 *   2. [[check]]: every table reference's path carries a `run=` segment, and the LAST such segment
 *      names the load's source run. A path with NO `run=` segment is REFUSED (human architect's
 *      decision 14, Phase 7): only the Spark layout is expected, and every path it writes is run
 *      scoped, so a reference without the segment cannot be shown to belong to this run.
 */
object RunScope {

  /** The run the path of a reference names, when it names one: its LAST `run=` segment. */
  def runOf(uri: String): Option[String] =
    Option(uri)
      .getOrElse("")
      .split('/')
      .reverseIterator
      .collectFirst { case segment if segment.startsWith("run=") => segment.stripPrefix("run=") }

  /**
   * Refuses a reference whose path names no run, or names a run other than `sourceRunId`.
   */
  def check(
      resource: String,
      sourceRunId: String,
      ref: OutputTableRef
  ): StorageResult[Unit] = {
    val tableName = Option(ref).flatMap(r => Option(r.table)).map(_.wire).getOrElse("table")
    runOf(Option(ref).map(_.uri).orNull) match {
      case None =>
        Left(
          StorageError.invalidRequest(
            resource,
            s"the $tableName reference names no producing run (its path has no 'run=' segment); " +
              s"this load reads '$sourceRunId' and loads only run-scoped Spark output"
          )
        )
      case Some(named) if named != sourceRunId =>
        Left(
          StorageError.invalidRequest(
            resource,
            s"the $tableName reference names the run '$named' and this load reads " +
              s"'$sourceRunId'; rows of another run are not loaded under this run's provenance"
          )
        )
      case Some(_) => Right(())
    }
  }

  /** Refuses any reference of a manifest that names no run or another run. */
  def checkAll(
      resource: String,
      sourceRunId: String,
      refs: Vector[OutputTableRef]
  ): StorageResult[Unit] =
    Option(refs)
      .getOrElse(Vector.empty)
      .foldLeft[StorageResult[Unit]](Right(()))((acc, ref) =>
        acc.flatMap(_ => check(resource, sourceRunId, ref))
      )

  /** Refuses a manifest whose producing run is not the run the load context reads. */
  def checkManifestRun(
      resource: String,
      sourceRunId: String,
      manifestProvenance: Provenance
  ): StorageResult[Unit] = {
    val named = Option(manifestProvenance).flatMap(p => Option(p.pipelineRunId))
    if (named.contains(sourceRunId)) Right(())
    else
      Left(
        StorageError.invalidRequest(
          resource,
          s"the manifest was produced by the run '${named.getOrElse("(none)")}' and this load " +
            s"reads '$sourceRunId'; a load context for one run does not load another run's manifest"
        )
      )
  }

  /** Both checks, in order: the manifest's run first, then every table reference. */
  def checkManifest(
      resource: String,
      sourceRunId: String,
      manifestProvenance: Provenance,
      refs: Vector[OutputTableRef]
  ): StorageResult[Unit] =
    checkManifestRun(resource, sourceRunId, manifestProvenance)
      .flatMap(_ => checkAll(resource, sourceRunId, refs))
}
