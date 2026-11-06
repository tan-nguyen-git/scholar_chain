package scholarchain.core.model

import scholarchain.core.ids.IdKind
import scholarchain.core.json.{Codecs, WireEnum}
import scholarchain.core.json.Codecs.given
import scholarchain.core.validation.{ErrorCode, Validator}
import scholarchain.core.validation.Rules.*
import upickle.default.{ReadWriter, macroRW}
import upickle.implicits.allowUnknownKeys

import AnalyticsSupport.*

// Phase 6 export contracts: the Spark output tables and the load manifests that tell the Phase 7
// loaders (Neptune, DynamoDB, S3 Vectors, S3) exactly which files to load and how many records to
// expect. A manifest names logical resources from configuration, never ARNs, endpoints or
// credentials. The loaders (storage module) read manifests; Spark only writes them.

private[model] object LoadSupport {
  private val Uri = "[^\\s?#@]+".r
  val LogicalName = "[a-z0-9][a-z0-9._-]{0,127}".r

  /** A location without whitespace, query string, fragment or userinfo (no embedded secrets). */
  def uri(value: String, path: String): Errors =
    matches(value, Uri, "location without whitespace, '?', '#' or '@'", path)

  def logicalName(value: String, path: String): Errors =
    matches(value, LogicalName, "logical resource name", path)

  /** The windows a scope key refers to: one window ID, or the two windows of a pair key. */
  def scopeWindows(key: String): Vector[String] =
    WindowPairKey.parse(key).fold(Vector(key))((a, b) => Vector(a, b))

  /** Window IDs are distinct and every table row's window is among them. */
  def windowIds(windowIds: Vector[String], tables: Vector[OutputTableRef]): Errors = {
    val ws = Option(windowIds).getOrElse(Vector.empty)
    nonEmpty(windowIds, "windowIds") ++ ids(windowIds, IdKind.Window, "windowIds") ++
      distinct(windowIds, "windowIds") ++
      check(
        Option(tables)
          .getOrElse(Vector.empty)
          .forall(t => t.windowId.forall(k => scopeWindows(k).forall(ws.contains))),
        "tables",
        ErrorCode.Invariant,
        "every table window (both windows of a pair) must be listed in windowIds"
      )
  }

  def onlyTables(
      tables: Vector[OutputTableRef],
      allowed: Set[OutputTable],
      what: String
  ): Errors =
    nonEmpty(tables, "tables") ++ eachNested(tables, "tables") ++
      check(
        Option(tables)
          .getOrElse(Vector.empty)
          .forall(t => t.table != null && allowed.contains(t.table)),
        "tables",
        ErrorCode.Invariant,
        s"a $what manifest may list only ${allowed.map(_.wire).toVector.sorted.mkString(", ")}"
      ) ++
      check(
        Option(tables).getOrElse(Vector.empty).map(t => (t.table, t.windowId)).distinct.size ==
          Option(tables).getOrElse(Vector.empty).size,
        "tables",
        ErrorCode.Invariant,
        "a table and window must be listed once"
      )
}

import LoadSupport.*

/** File format of an output table. */
enum TableFormat(val wire: String, val suffix: String) extends WireEnum {
  case Parquet extends TableFormat("PARQUET", ".parquet")
  case Jsonl extends TableFormat("JSONL", ".jsonl")
}

object TableFormat {
  given ReadWriter[TableFormat] = Codecs.wireEnum("TableFormat", values)
}

/**
 * The tables Spark writes. Each table holds one core record type per row (`recordType` is that
 * type's [[SchemaFamily]] name), so a loader decodes rows with the core codec of that type.
 *
 * @param dir
 *   directory name of the table in the output path
 */
enum OutputTable(val wire: String, val dir: String, val recordType: String) extends WireEnum {
  case Works extends OutputTable("WORKS", "work", "WorkRecord")
  case CanonicalResearchers
      extends OutputTable("CANONICAL_RESEARCHERS", "researcher", "CanonicalResearcher")
  case Authorships extends OutputTable("AUTHORSHIPS", "authorship", "AuthorshipRecord")
  case Venues extends OutputTable("VENUES", "venue", "Venue")
  case Institutions extends OutputTable("INSTITUTIONS", "institution", "Institution")
  case Topics extends OutputTable("TOPICS", "topic", "Topic")
  case Nodes extends OutputTable("NODES", "node", "GraphNode")
  case Edges extends OutputTable("EDGES", "edge", "GraphEdge")
  case CoauthorEdges extends OutputTable("COAUTHOR_EDGES", "coauthor-edge", "CoauthorEdge")
  case ResearcherMetrics
      extends OutputTable("RESEARCHER_METRICS", "researcher-metrics", "ResearcherMetrics")
  case Components extends OutputTable("COMPONENTS", "component", "ConnectedComponent")
  case ComponentSummaries
      extends OutputTable("COMPONENT_SUMMARIES", "component-summary", "ComponentSummary")
  case CommunityMemberships
      extends OutputTable("COMMUNITY_MEMBERSHIPS", "community-membership", "CommunityMembership")
  case CommunitySummaries
      extends OutputTable("COMMUNITY_SUMMARIES", "community-summary", "CommunitySummary")
  case CrossCommunityEdges
      extends OutputTable("CROSS_COMMUNITY_EDGES", "cross-community-edge", "CrossCommunityEdge")
  case BridgeMeasures extends OutputTable("BRIDGE_MEASURES", "bridge-measure", "BridgeMeasure")
  case KCoreSummaries extends OutputTable("K_CORE_SUMMARIES", "k-core-summary", "KCoreSummary")
  case PathEvidence extends OutputTable("PATH_EVIDENCE", "path-evidence", "PathEvidence")
  case PathLengthEstimates
      extends OutputTable("PATH_LENGTH_ESTIMATES", "path-length-estimate", "PathLengthEstimate")
  case SemanticSummaries
      extends OutputTable("SEMANTIC_SUMMARIES", "semantic-summary", "SemanticSummary")
  case TemporalDeltas extends OutputTable("TEMPORAL_DELTAS", "temporal-delta", "WindowDelta")
  case TemporalSummaries
      extends OutputTable("TEMPORAL_SUMMARIES", "temporal-summary", "WindowPairSummary")

  /**
   * True for tables scoped by an ordered window pair instead of one window: their
   * [[OutputTableRef.windowId]] holds a [[WindowPairKey]] and their path has a `pair=` level.
   */
  def pairScoped: Boolean = this == TemporalDeltas || this == TemporalSummaries
}

object OutputTable {
  given ReadWriter[OutputTable] = Codecs.wireEnum("OutputTable", values)
}

/**
 * Path layout of the Spark output tables (version `v1`), the Spark counterpart of [[SparkExport]]:
 * {{{
 * <root>/analytics/v1/<table.dir>/graph=<graphPolicyVersion>/[window=<windowId>/|pair=<pairKey>/]run=<runId>/part-<NNNNN>.parquet
 * <root>/analytics/v1/_run/graph=<graphPolicyVersion>/run=<runId>/_spark-manifest.json
 * <root>/analytics/v1/_load/graph=<graphPolicyVersion>/run=<runId>/<target>-load-manifest.json
 * }}}
 * Window-scoped tables have a `window=` level (so the window is explicit in every path); tables
 * without a window (works, researchers, authorships, venues, institutions, topics, nodes, edges)
 * omit it. Pair-scoped tables ([[OutputTable.pairScoped]], the temporal deltas) have a `pair=`
 * level instead, holding the [[WindowPairKey]] `<previousWindowId>_<nextWindowId>`; the `windowId`
 * argument of [[tableDir]] carries that key for them. A rerun with the same run ID rewrites the
 * same directory.
 */
object SparkOutput {
  val Version = "v1"
  val RunManifestFileName = "_spark-manifest.json"
  private val Segment = "[A-Za-z0-9][A-Za-z0-9._-]*".r

  def tableDir(
      root: String,
      table: OutputTable,
      graphPolicyVersion: String,
      windowId: Option[String],
      runId: String
  ): Either[String, String] =
    base(root, graphPolicyVersion, runId).flatMap { _ =>
      val prefix =
        s"${root.stripSuffix("/")}/analytics/$Version/${table.dir}/graph=$graphPolicyVersion"
      if (table.pairScoped)
        windowId match {
          case Some(k) if WindowPairKey.isValid(k) => Right(s"$prefix/pair=$k/run=$runId")
          case other => Left(s"table ${table.wire} needs a window pair key, got '${other.orNull}'")
        }
      else
        windowId match {
          case Some(w) if !IdKind.Window.isValid(w) => Left(s"malformed window ID: '$w'")
          case _ => Right(s"$prefix${windowId.fold("")(w => s"/window=$w")}/run=$runId")
        }
    }

  def runManifestPath(
      root: String,
      graphPolicyVersion: String,
      runId: String
  ): Either[String, String] =
    base(root, graphPolicyVersion, runId).map(_ =>
      s"${root.stripSuffix("/")}/analytics/$Version/_run/graph=$graphPolicyVersion/run=$runId/" +
        RunManifestFileName
    )

  def loadManifestPath(
      root: String,
      target: LoadTarget,
      graphPolicyVersion: String,
      runId: String
  ): Either[String, String] =
    base(root, graphPolicyVersion, runId).map(_ =>
      s"${root.stripSuffix("/")}/analytics/$Version/_load/graph=$graphPolicyVersion/run=$runId/" +
        s"${target.fileStem}-load-manifest.json"
    )

  /** `part-00000.parquet` or `part-00000.jsonl`. */
  def partFileName(index: Int, format: TableFormat): String = f"part-$index%05d${format.suffix}"

  private def base(root: String, graphPolicyVersion: String, runId: String): Either[String, Unit] =
    if (root == null || root.trim.isEmpty) Left("root is blank")
    else if (!Segment.matches(String.valueOf(graphPolicyVersion)))
      Left(s"unsafe graph policy version: '$graphPolicyVersion'")
    else if (!IdKind.Run.isValid(runId)) Left(s"malformed run ID: '$runId'")
    else Right(())
}

/** The store a load manifest targets. */
enum LoadTarget(val wire: String, val fileStem: String) extends WireEnum {
  case Neptune extends LoadTarget("NEPTUNE", "neptune")
  case DynamoDb extends LoadTarget("DYNAMODB", "dynamodb")
  case S3Vectors extends LoadTarget("S3_VECTORS", "s3-vectors")
  case S3 extends LoadTarget("S3", "s3")
}

object LoadTarget {
  given ReadWriter[LoadTarget] = Codecs.wireEnum("LoadTarget", values)
}

/**
 * One written table: where, in what format, how many rows in how many parts. Used in the Spark run
 * manifest (what was written) and in the load manifests (what to load); the loader checks the row
 * count after loading.
 *
 * @param uri
 *   the table directory ([[SparkOutput.tableDir]]); no credentials, no query string
 * @param windowId
 *   the scope key: a window ID for window-scoped tables, a [[WindowPairKey]] for pair-scoped tables
 *   ([[OutputTable.pairScoped]]), absent for the others
 * @param partitionColumns
 *   Parquet partition columns, in order; may be empty
 */
@allowUnknownKeys(false)
final case class OutputTableRef(
    table: OutputTable,
    uri: String,
    format: TableFormat,
    recordCount: Long,
    partitionCount: Int,
    partitionColumns: Vector[String],
    windowId: Option[String]
)

object OutputTableRef {
  given Validator[OutputTableRef] = Validator.instance { t =>
    present(t.table, "table") ++ present(t.format, "format") ++ uri(t.uri, "uri") ++
      nonNegative(t.recordCount, "recordCount") ++
      check(
        t.partitionCount >= 1,
        "partitionCount",
        ErrorCode.NumericRange,
        s"must be >= 1, got ${t.partitionCount}"
      ) ++
      nonBlankAll(t.partitionColumns, "partitionColumns") ++
      distinct(t.partitionColumns, "partitionColumns") ++
      (if (t.table != null && t.table.pairScoped)
         check(
           t.windowId.exists(WindowPairKey.isValid),
           "windowId",
           ErrorCode.MalformedId,
           s"table ${t.table.wire} needs a window pair key '<previous>_<next>'"
         )
       else optId(t.windowId, IdKind.Window, "windowId"))
  }
  given ReadWriter[OutputTableRef] = Codecs.validated(macroRW[OutputTableRef])
}

private def loadCommon(
    identityPolicyVersion: String,
    graphPolicyVersion: String,
    windowIdList: Vector[String],
    tables: Vector[OutputTableRef],
    provenance: Provenance
) = policies(identityPolicyVersion, graphPolicyVersion) ++ windowIds(windowIdList, tables) ++
  nested(provenance, "provenance")

/** Neptune graph load format. */
enum NeptuneLoadFormat(val wire: String) extends WireEnum {
  case OpenCypherCsv extends NeptuneLoadFormat("OPENCYPHER_CSV")
  case GremlinCsv extends NeptuneLoadFormat("GREMLIN_CSV")
}

object NeptuneLoadFormat {
  given ReadWriter[NeptuneLoadFormat] = Codecs.wireEnum("NeptuneLoadFormat", values)
}

/**
 * Load manifest for Neptune: the NODES and EDGES tables of one graph. Loading is an upsert by the
 * stable `nodeId` and `edgeId`, so loading the same manifest twice yields the same graph.
 *
 * @param graphName
 *   logical graph name from configuration (not an endpoint or ARN)
 * @param tables
 *   exactly one NODES and one EDGES entry per listed window scope
 */
@allowUnknownKeys(false)
final case class NeptuneLoadManifest(
    schemaVersion: Int,
    graphName: String,
    loadFormat: NeptuneLoadFormat,
    identityPolicyVersion: String,
    graphPolicyVersion: String,
    windowIds: Vector[String],
    tables: Vector[OutputTableRef],
    provenance: Provenance
)

object NeptuneLoadManifest {
  val family: SchemaFamily = SchemaFamily.NeptuneLoadManifestV

  given Validator[NeptuneLoadManifest] = Validator.instance { m =>
    val kinds = Option(m.tables).getOrElse(Vector.empty).map(_.table)
    schemaVersion(m.schemaVersion, family) ++ logicalName(m.graphName, "graphName") ++
      present(m.loadFormat, "loadFormat") ++
      onlyTables(m.tables, Set(OutputTable.Nodes, OutputTable.Edges), "Neptune") ++
      check(
        kinds.contains(OutputTable.Nodes) && kinds.contains(OutputTable.Edges),
        "tables",
        ErrorCode.Missing,
        "a Neptune load needs NODES and EDGES"
      ) ++
      loadCommon(m.identityPolicyVersion, m.graphPolicyVersion, m.windowIds, m.tables, m.provenance)
  }
  given ReadWriter[NeptuneLoadManifest] = Codecs.validated(macroRW[NeptuneLoadManifest])
}

/**
 * Load manifest for DynamoDB: serving tables read by the runtime (metrics, components, bridge
 * measures, memberships, ...). Items are written by upsert on (partitionKey, sortKey).
 *
 * @param tableName
 *   logical table name from configuration
 * @param partitionKey
 *   item attribute used as the partition key
 * @param sortKey
 *   item attribute used as the sort key, when the table has one
 */
@allowUnknownKeys(false)
final case class DynamoDbLoadManifest(
    schemaVersion: Int,
    tableName: String,
    partitionKey: String,
    sortKey: Option[String],
    identityPolicyVersion: String,
    graphPolicyVersion: String,
    windowIds: Vector[String],
    tables: Vector[OutputTableRef],
    provenance: Provenance
)

object DynamoDbLoadManifest {
  val family: SchemaFamily = SchemaFamily.DynamoDbLoadManifestV
  val Allowed: Set[OutputTable] = Set(
    OutputTable.CanonicalResearchers,
    OutputTable.CoauthorEdges,
    OutputTable.ResearcherMetrics,
    OutputTable.Components,
    OutputTable.ComponentSummaries,
    OutputTable.CommunityMemberships,
    OutputTable.CommunitySummaries,
    OutputTable.CrossCommunityEdges,
    OutputTable.BridgeMeasures,
    OutputTable.KCoreSummaries,
    OutputTable.PathEvidence,
    OutputTable.PathLengthEstimates
  )

  given Validator[DynamoDbLoadManifest] = Validator.instance { m =>
    schemaVersion(m.schemaVersion, family) ++ logicalName(m.tableName, "tableName") ++
      nonBlank(m.partitionKey, "partitionKey") ++ optNonBlank(m.sortKey, "sortKey") ++
      check(
        Option(m.sortKey).flatten.forall(_ != m.partitionKey),
        "sortKey",
        ErrorCode.Invariant,
        "must differ from partitionKey"
      ) ++
      onlyTables(m.tables, Allowed, "DynamoDB") ++
      loadCommon(m.identityPolicyVersion, m.graphPolicyVersion, m.windowIds, m.tables, m.provenance)
  }
  given ReadWriter[DynamoDbLoadManifest] = Codecs.validated(macroRW[DynamoDbLoadManifest])
}

/** Vector distance metric of an S3 Vectors index. */
enum DistanceMetric(val wire: String) extends WireEnum {
  case Cosine extends DistanceMetric("COSINE")
  case Euclidean extends DistanceMetric("EUCLIDEAN")
}

object DistanceMetric {
  given ReadWriter[DistanceMetric] = Codecs.wireEnum("DistanceMetric", values)
}

/**
 * Load manifest for S3 Vectors: the SEMANTIC_SUMMARIES to embed (S08) and index (S09). Spark writes
 * the texts, not vectors; `embeddingModelId` is absent until embeddings exist. The vector key is
 * the summary's `summaryId`.
 *
 * @param indexName
 *   logical vector index name from configuration
 * @param dimension
 *   vector dimension of the index (> 0)
 * @param filterableMetadata
 *   SemanticSummary fields stored as filterable metadata, for example `kind`, `windowId`
 */
@allowUnknownKeys(false)
final case class S3VectorsLoadManifest(
    schemaVersion: Int,
    indexName: String,
    dimension: Int,
    distanceMetric: DistanceMetric,
    embeddingModelId: Option[String],
    filterableMetadata: Vector[String],
    identityPolicyVersion: String,
    graphPolicyVersion: String,
    windowIds: Vector[String],
    tables: Vector[OutputTableRef],
    provenance: Provenance
)

object S3VectorsLoadManifest {
  val family: SchemaFamily = SchemaFamily.S3VectorsLoadManifestV

  given Validator[S3VectorsLoadManifest] = Validator.instance { m =>
    schemaVersion(m.schemaVersion, family) ++ logicalName(m.indexName, "indexName") ++
      check(
        m.dimension >= 1,
        "dimension",
        ErrorCode.NumericRange,
        s"must be >= 1, got ${m.dimension}"
      ) ++
      present(m.distanceMetric, "distanceMetric") ++
      optVersionLabel(m.embeddingModelId, "embeddingModelId") ++
      nonBlankAll(m.filterableMetadata, "filterableMetadata") ++
      distinct(m.filterableMetadata, "filterableMetadata") ++
      onlyTables(m.tables, Set(OutputTable.SemanticSummaries), "S3 Vectors") ++
      loadCommon(m.identityPolicyVersion, m.graphPolicyVersion, m.windowIds, m.tables, m.provenance)
  }
  given ReadWriter[S3VectorsLoadManifest] = Codecs.validated(macroRW[S3VectorsLoadManifest])
}

/**
 * Load manifest for ordinary S3: curated copies of any output tables under a key prefix.
 *
 * @param bucketName
 *   logical bucket name from configuration (not an ARN)
 * @param keyPrefix
 *   key prefix inside the bucket: no leading '/', ends with '/'
 */
@allowUnknownKeys(false)
final case class S3LoadManifest(
    schemaVersion: Int,
    bucketName: String,
    keyPrefix: String,
    identityPolicyVersion: String,
    graphPolicyVersion: String,
    windowIds: Vector[String],
    tables: Vector[OutputTableRef],
    provenance: Provenance
)

object S3LoadManifest {
  val family: SchemaFamily = SchemaFamily.S3LoadManifestV
  private val Prefix = "[A-Za-z0-9._=-]+(/[A-Za-z0-9._=-]+)*/".r

  given Validator[S3LoadManifest] = Validator.instance { m =>
    schemaVersion(m.schemaVersion, family) ++ logicalName(m.bucketName, "bucketName") ++
      matches(m.keyPrefix, Prefix, "key prefix ending in '/' without leading '/'", "keyPrefix") ++
      onlyTables(m.tables, OutputTable.values.toSet, "S3") ++
      loadCommon(m.identityPolicyVersion, m.graphPolicyVersion, m.windowIds, m.tables, m.provenance)
  }
  given ReadWriter[S3LoadManifest] = Codecs.validated(macroRW[S3LoadManifest])
}
