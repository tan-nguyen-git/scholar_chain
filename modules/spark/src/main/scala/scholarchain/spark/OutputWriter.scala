package scholarchain.spark

import scala.collection.mutable

import org.apache.hadoop.fs.Path
import org.apache.spark.sql.{DataFrame, SparkSession}
import org.apache.spark.sql.functions.col
import org.apache.spark.sql.types.StructType

import scholarchain.core.json.Json
import scholarchain.core.model.{
  AuthorshipRecord,
  CanonicalResearcher,
  BridgeMeasure,
  CoauthorEdge,
  CommunityMembership,
  CommunitySummary,
  CrossCommunityEdge,
  GraphEdge,
  WindowDelta,
  WindowPairSummary,
  GraphNode,
  PathEvidence,
  SemanticSummary,
  PathLengthEstimate,
  ComponentSummary,
  ConnectedComponent,
  KCoreSummary,
  OutputTable,
  OutputTableRef,
  ResearcherMetrics,
  SparkOutput,
  TableFormat
}
import upickle.default.writeJs

/** Decoders of the Spark output records, used by the sampled core-codec audit. */
object OutputKinds {
  case object Authorship extends RecordKind {
    val name = "AuthorshipRecord"
    def schema: StructType = Schemas.authorship
    def decode(line: String): Either[String, ujson.Value] =
      Json.decode[AuthorshipRecord](line).left.map(_.message).map(a => writeJs(a))
  }
  case object Researcher extends RecordKind {
    val name = "CanonicalResearcher"
    def schema: StructType = Schemas.canonicalResearcher
    def decode(line: String): Either[String, ujson.Value] =
      Json.decode[CanonicalResearcher](line).left.map(_.message).map(a => writeJs(a))
  }
  case object Edge extends RecordKind {
    val name = "CoauthorEdge"
    def schema: StructType = Schemas.coauthorEdge
    def decode(line: String): Either[String, ujson.Value] =
      Json.decode[CoauthorEdge](line).left.map(_.message).map(a => writeJs(a))
  }
  case object Metrics extends RecordKind {
    val name = "ResearcherMetrics"
    def schema: StructType = Schemas.researcherMetrics
    def decode(line: String): Either[String, ujson.Value] =
      Json.decode[ResearcherMetrics](line).left.map(_.message).map(a => writeJs(a))
  }
  case object Component extends RecordKind {
    val name = "ConnectedComponent"
    def schema: StructType = Schemas.connectedComponent
    def decode(line: String): Either[String, ujson.Value] =
      Json.decode[ConnectedComponent](line).left.map(_.message).map(a => writeJs(a))
  }
  case object ComponentSum extends RecordKind {
    val name = "ComponentSummary"
    def schema: StructType = Schemas.componentSummary
    def decode(line: String): Either[String, ujson.Value] =
      Json.decode[ComponentSummary](line).left.map(_.message).map(a => writeJs(a))
  }
  case object KCoreSum extends RecordKind {
    val name = "KCoreSummary"
    def schema: StructType = Schemas.kCoreSummary
    def decode(line: String): Either[String, ujson.Value] =
      Json.decode[KCoreSummary](line).left.map(_.message).map(a => writeJs(a))
  }

  private def kind[A: upickle.default.ReadWriter](n: String, sch: StructType): RecordKind =
    new RecordKind {
      val name = n
      def schema: StructType = sch
      def decode(line: String): Either[String, ujson.Value] =
        Json.decode[A](line).left.map(_.message).map(a => writeJs(a))
    }

  def of(table: OutputTable): Option[RecordKind] = table match {
    case OutputTable.Works => Some(RecordKind.Work)
    case OutputTable.Topics => Some(RecordKind.TopicK)
    case OutputTable.Institutions => Some(RecordKind.InstitutionK)
    case OutputTable.Authorships => Some(Authorship)
    case OutputTable.CanonicalResearchers => Some(Researcher)
    case OutputTable.CoauthorEdges => Some(Edge)
    case OutputTable.ResearcherMetrics => Some(Metrics)
    case OutputTable.Components => Some(Component)
    case OutputTable.ComponentSummaries => Some(ComponentSum)
    case OutputTable.KCoreSummaries => Some(KCoreSum)
    case OutputTable.CommunityMemberships =>
      Some(kind[CommunityMembership]("CommunityMembership", Schemas.communityMembership))
    case OutputTable.CommunitySummaries =>
      Some(kind[CommunitySummary]("CommunitySummary", Schemas.communitySummary))
    case OutputTable.CrossCommunityEdges =>
      Some(kind[CrossCommunityEdge]("CrossCommunityEdge", Schemas.crossCommunityEdge))
    case OutputTable.BridgeMeasures =>
      Some(kind[BridgeMeasure]("BridgeMeasure", Schemas.bridgeMeasure))
    case OutputTable.TemporalDeltas =>
      Some(kind[WindowDelta]("WindowDelta", Schemas.windowDelta))
    case OutputTable.TemporalSummaries =>
      Some(kind[WindowPairSummary]("WindowPairSummary", Schemas.windowPairSummary))
    case OutputTable.Nodes => Some(kind[GraphNode]("GraphNode", Schemas.graphNode))
    case OutputTable.Edges => Some(kind[GraphEdge]("GraphEdge", Schemas.graphEdge))
    case OutputTable.SemanticSummaries =>
      Some(kind[SemanticSummary]("SemanticSummary", Schemas.semanticSummary))
    case OutputTable.PathEvidence =>
      Some(kind[PathEvidence]("PathEvidence", Schemas.pathEvidence))
    case OutputTable.PathLengthEstimates =>
      Some(kind[PathLengthEstimate]("PathLengthEstimate", Schemas.pathLengthEstimate))
    case _ => None
  }
}

/**
 * Writes the run's Parquet tables to the core `SparkOutput` layout and verifies each write.
 *
 * Operational notes:
 *   - Path:
 *     `<root>/analytics/v1/<table dir>/graph=<graphPolicyVersion>[/window=<windowId>]/run=<runId>`
 *     ([[SparkOutput.tableDir]]). The window and the policy are directory segments, so a reader of
 *     one window reads one directory. These are NOT Spark `partitionBy` columns: the run id is the
 *     last segment, which `partitionBy` cannot produce, so every window is written by its own job.
 *     `OutputTableRef.partitionColumns` is therefore empty.
 *   - Write mode is ErrorIfExists: a rerun with the same run id fails instead of overwriting.
 *   - Files per table: `coalesce(ceil(rows / rowsPerOutputFile))`, at least one. The coalesce adds
 *     no shuffle. Window tables are small and normally one file.
 *   - Verification: the row count is read back from the written Parquet (`OUTPUT_COUNT_MISMATCH` if
 *     it differs from the frame) and files are counted on the file system.
 *   - Driver: one count per table and window, one directory listing per table.
 */
final class OutputWriter(spark: SparkSession, ctx: RunContext) {
  private val cfg = ctx.config
  private val written = mutable.ArrayBuffer.empty[OutputTableRef]

  def refs: Vector[OutputTableRef] = written.toVector

  def write(
      table: OutputTable,
      windowId: Option[String],
      df: DataFrame,
      schema: StructType
  ): OutputTableRef = {
    val dir = SparkOutput
      .tableDir(cfg.outputRoot, table, cfg.graphPolicyVersion, windowId, cfg.runId)
      .fold(e => throw new IllegalArgumentException(e), identity)
    val frame = df.select(schema.fieldNames.toSeq.map(col)*)
    val rows = frame.count()
    val files = math.max(1L, (rows + cfg.rowsPerOutputFile - 1L) / cfg.rowsPerOutputFile).toInt
    frame.coalesce(files).write.mode("errorifexists").parquet(dir)
    val observed = spark.read.parquet(dir).count()
    if (observed != rows)
      ctx.check(
        s"OUTPUT_COUNT_MISMATCH_${table.wire}",
        s"written ${table.wire} at $dir holds $observed rows, expected $rows",
        math.abs(observed - rows),
        Seq(dir)
      )
    val fs = new Path(dir).getFileSystem(spark.sparkContext.hadoopConfiguration)
    val parquetFiles = fs.listStatus(new Path(dir)).count(_.getPath.getName.endsWith(".parquet"))
    val ref = OutputTableRef(
      table,
      dir,
      TableFormat.Parquet,
      observed,
      math.max(1, parquetFiles),
      Vector.empty,
      windowId
    )
    written += ref
    ref
  }

  /** Writes one directory per window of `df`, whose rows carry the window id in `_w`. */
  def writeWindows(
      table: OutputTable,
      df: DataFrame,
      schema: StructType,
      windowIds: Vector[String]
  ): Vector[OutputTableRef] =
    windowIds.map { id =>
      write(table, Some(id), df.filter(col(JsonRows.WindowCol) === id), schema)
    }

  /**
   * Reads up to `cfg.auditSampleSize` rows per table back from Parquet, converts each to JSON and
   * decodes it with the core codec. This checks that what was stored is a valid core record,
   * including its provenance and derived ids. Returns (rows audited, rows that failed).
   */
  def audit(): (Long, Vector[String]) = {
    var audited = 0L
    val failures = mutable.ArrayBuffer.empty[String]
    written.toVector.groupBy(_.table).foreach { (table, tableRefs) =>
      OutputKinds.of(table).foreach { kind =>
        var remaining = cfg.auditSampleSize
        tableRefs.filter(_.recordCount > 0L).foreach { ref =>
          if (remaining > 0) {
            val rows = spark.read.parquet(ref.uri).limit(remaining).collect()
            rows.foreach { row =>
              val json = ujson.write(JsonRows.toJson(kind.schema, row))
              kind.decode(json) match {
                case Right(_) => ()
                case Left(reason) => failures += s"${table.wire}: ${reason.take(200)}"
              }
            }
            audited += rows.length
            remaining -= rows.length
          }
        }
      }
    }
    (audited, failures.toVector)
  }
}
