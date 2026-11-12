package scholarchain.storage.s3

import scholarchain.core.config.ScholarChainConfig
import scholarchain.core.ids.{IdKind, StableIds}
import scholarchain.core.model.{
  LoadTarget,
  ObjectPointer,
  OutputTable,
  SparkOutput,
  VectorDocumentType
}
import scholarchain.core.ports.{ObjectRef, StorageError, StorageResult}

/**
 * The six key prefixes of ordinary object storage and the logical bucket each one lives in (spec,
 * Phase 7 work order item 1).
 *
 * A prefix is a KEY prefix, not a bucket. Configuration carries four logical bucket names
 * (`storage.rawBucket`, `storage.curatedBucket`, `storage.graphBucket`, `storage.ragBucket`), so
 * `reports` and `logs` share the curated bucket under their own prefixes. Nothing here ever holds
 * an endpoint, a region or an account: `bucketOf` reads the logical name from configuration.
 */
enum S3Prefix(val wire: String, val dir: String, val description: String) {
  case Raw extends S3Prefix("RAW", "raw", "Immutable dataset snapshots exactly as acquired")
  case Curated
      extends S3Prefix("CURATED", "curated", "Normalized and analytic tables of a pipeline run")
  case Graph extends S3Prefix("GRAPH", "graph", "Graph bulk-load files and their load manifests")
  case SemanticContext
      extends S3Prefix(
        "SEMANTIC_CONTEXT",
        "semantic-context",
        "The authoritative store of generated text and profiles; vectors hold only a pointer here"
      )
  case Reports
      extends S3Prefix("REPORTS", "reports", "Load reports, run reports and evaluation reports")
  case Logs extends S3Prefix("LOGS", "logs", "Run logs and rejected-record files")

  /** The logical bucket name configuration carries for this prefix. */
  def bucketOf(config: ScholarChainConfig): String = this match {
    case Raw => config.storage.rawBucket
    case Curated => config.storage.curatedBucket
    case Graph => config.storage.graphBucket
    case SemanticContext => config.storage.ragBucket
    case Reports => config.storage.curatedBucket
    case Logs => config.storage.curatedBucket
  }

  /** The configuration key that carries the bucket of this prefix, for a report or a message. */
  def configKey: String = this match {
    case Raw => "storage.rawBucket"
    case Curated => "storage.curatedBucket"
    case Graph => "storage.graphBucket"
    case SemanticContext => "storage.ragBucket"
    case Reports => "storage.curatedBucket"
    case Logs => "storage.curatedBucket"
  }
}

/**
 * Object keys of the ScholarChain object store.
 *
 * Every key this object builds is either RUN SCOPED (a `run=<runId>` segment, so a rerun of another
 * run cannot touch it) or CONTENT ADDRESSED (the content hash is in the key, so the same bytes
 * always land on the same key). That is what makes [[S3ObjectStore]] idempotent without comparing
 * anything but hashes, and it is why no key a loader writes ever legitimately changes.
 *
 * KEY ALPHABET. [[ObjectPointer.isValidKey]] allows `A-Za-z0-9._=/-` only, so an identifier such as
 * `orcid:0000-0002-1825-0097` or a hash such as `sha256:ab12...` cannot be dropped into a key
 * unchanged. [[segment]] maps any identifier into the alphabet without losing distinctness: a
 * readable, sanitized form plus a 16-hex digest of the original, so two different identifiers
 * cannot share a segment.
 */
object S3Layout {
  val Version: String = SparkOutput.Version

  private val Safe = "[A-Za-z0-9][A-Za-z0-9._-]*".r
  private val Unsafe = "[^A-Za-z0-9._-]".r

  /**
   * One key segment for an arbitrary identifier. An identifier already inside the key alphabet is
   * used unchanged; any other becomes `<sanitized>.<16 hex of sha256(original)>`.
   */
  def segment(raw: String): String =
    if (raw == null || raw.trim.isEmpty) "unnamed"
    else if (Safe.matches(raw) && raw.length <= 96) raw
    else {
      val digest = StableIds.sha256Hex(raw.getBytes(java.nio.charset.StandardCharsets.UTF_8))
      val sanitized = Unsafe.replaceAllIn(raw, "-").take(64).stripPrefix("-").stripSuffix("-")
      val stem = if (sanitized.isEmpty) "id" else sanitized
      s"$stem.${digest.take(16)}"
    }

  /** The hex half of a `sha256:<hex>` content hash, which is key safe. */
  def hashSegment(contentHash: String): StorageResult[String] =
    if (contentHash != null && IdKind.ContentHash.isValid(contentHash))
      Right(contentHash.stripPrefix("sha256:"))
    else
      Left(
        StorageError.invalidRequest(
          "object-key",
          s"'${S3Layout.segment(String.valueOf(contentHash))}' is not a sha256 content hash"
        )
      )

  private def key(parts: String*): StorageResult[String] = {
    val joined = parts.filter(p => p != null && p.nonEmpty).mkString("/")
    if (ObjectPointer.isValidKey(joined)) Right(joined)
    else Left(StorageError.invalidRequest("object-key", s"built an invalid object key: '$joined'"))
  }

  /** `raw/v1/<datasetId>/<datasetVersion>/<relativePath>`: one acquired dataset snapshot file. */
  def rawSnapshotKey(
      datasetId: String,
      datasetVersion: String,
      relativePath: String
  ): StorageResult[String] =
    key(S3Prefix.Raw.dir, Version, segment(datasetId), segment(datasetVersion), relativePath)

  /**
   * `curated/v1/<table dir>/graph=<policy>/[window=<id>/]run=<runId>/part-<NNNNN>.jsonl`: the
   * curated copy of one part of one output table. The layout mirrors the Spark output layout
   * ([[SparkOutput]]) deliberately (Phase 7 human decision 7: read and mirror the implemented
   * layout, do not reshape it).
   */
  def curatedTableKey(
      table: OutputTable,
      graphPolicyVersion: String,
      windowId: Option[String],
      runId: String,
      partIndex: Int
  ): StorageResult[String] =
    if (table == null) Left(StorageError.invalidRequest("object-key", "table is missing"))
    else if (partIndex < 0)
      Left(StorageError.invalidRequest("object-key", s"part index must be >= 0, got $partIndex"))
    else
      key(
        S3Prefix.Curated.dir,
        Version,
        table.dir,
        s"graph=${segment(graphPolicyVersion)}",
        windowId.fold("")(w => s"window=${segment(w)}"),
        s"run=${segment(runId)}",
        f"part-$partIndex%05d.jsonl"
      )

  /**
   * `graph/v1/opencypher/graph=<policy>/run=<runId>/<nodes|edges>/<label>-part-<NNNNN>.csv`: one
   * openCypher bulk-load CSV file of one node label or one edge type.
   */
  def graphBulkLoadKey(
      graphPolicyVersion: String,
      runId: String,
      elementClass: String,
      label: String,
      partIndex: Int
  ): StorageResult[String] =
    key(
      S3Prefix.Graph.dir,
      Version,
      "opencypher",
      s"graph=${segment(graphPolicyVersion)}",
      s"run=${segment(runId)}",
      segment(elementClass),
      f"${segment(label)}-part-$partIndex%05d.csv"
    )

  /** `graph/v1/opencypher/graph=<policy>/run=<runId>/_bulk-load-manifest.json`. */
  def graphBulkLoadManifestKey(
      graphPolicyVersion: String,
      runId: String
  ): StorageResult[String] =
    key(
      S3Prefix.Graph.dir,
      Version,
      "opencypher",
      s"graph=${segment(graphPolicyVersion)}",
      s"run=${segment(runId)}",
      "bulk-load-manifest.json"
    )

  /**
   * `semantic-context/v1/<documentType>/<subject>/<content hash hex>.txt`: the AUTHORITATIVE copy
   * of one generated text. It is content addressed, so the same text is always the same key, and it
   * is the only place long text is stored: vector metadata carries a pointer to it and never the
   * text itself (spec gate, "long text is not stuffed into vector metadata").
   */
  def semanticTextKey(
      documentType: VectorDocumentType,
      subjectId: String,
      contentHash: String
  ): StorageResult[String] =
    if (documentType == null)
      Left(StorageError.invalidRequest("object-key", "documentType is missing"))
    else
      hashSegment(contentHash).flatMap(hex =>
        key(
          S3Prefix.SemanticContext.dir,
          Version,
          segment(documentType.wire),
          segment(subjectId),
          s"$hex.txt"
        )
      )

  /**
   * `graph/v1/vector-index/bucket=<vector bucket>/<index name>/index-spec.json`: the durable,
   * auditable copy of one vector-index specification, with the provenance of the run that created
   * the index. The vector service reports an index's dimension, metric and filterable fields but
   * holds no provenance, so the specification is stored here and `describeIndex` cross-checks the
   * service against it.
   *
   * THE KEY IS SCOPED BY VECTOR BUCKET (Phase 11 finding B1). An index name is unique only inside
   * one vector bucket, and every embedding model has its own bucket (`ModelVectorTargets`), so a
   * key without the bucket made the indexes of two models share one specification object.
   */
  def vectorIndexSpecKey(vectorBucket: String, indexName: String): StorageResult[String] =
    if (vectorBucket == null || vectorBucket.trim.isEmpty)
      Left(StorageError.invalidRequest("object-key", "the vector bucket is missing"))
    else
      key(
        S3Prefix.Graph.dir,
        Version,
        "vector-index",
        s"bucket=${segment(vectorBucket)}",
        segment(indexName),
        "index-spec.json"
      )

  /** `reports/v1/load/<target>/run=<loadRunId>/<target>-load-report.json`. */
  def loadReportKey(target: LoadTarget, loadRunId: String): StorageResult[String] =
    if (target == null) Left(StorageError.invalidRequest("object-key", "target is missing"))
    else
      key(
        S3Prefix.Reports.dir,
        Version,
        "load",
        segment(target.fileStem),
        s"run=${segment(loadRunId)}",
        s"${segment(target.fileStem)}-load-report.json"
      )

  /** `logs/v1/run=<runId>/<name>`: a run log or a rejected-record file of one run. */
  def runLogKey(runId: String, name: String): StorageResult[String] =
    key(S3Prefix.Logs.dir, Version, s"run=${segment(runId)}", segment(name))

  /** The reference of one key inside the bucket that configuration gives the prefix. */
  def refOf(
      config: ScholarChainConfig,
      prefix: S3Prefix,
      objectKey: String
  ): ObjectRef =
    ObjectRef(prefix.bucketOf(config), objectKey)
}
