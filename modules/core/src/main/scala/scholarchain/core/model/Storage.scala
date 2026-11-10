package scholarchain.core.model

import scholarchain.core.ids.IdKind
import scholarchain.core.json.{Codecs, WireEnum}
import scholarchain.core.json.Codecs.given
import scholarchain.core.validation.{ErrorCode, Validator}
import scholarchain.core.validation.Rules.*
import upickle.default.{ReadWriter, macroRW}
import upickle.implicits.allowUnknownKeys

import AnalyticsSupport.*

// Phase 7 storage contracts, part 1 of 3 (shared value types). The ports that the storage module
// implements are in `scholarchain.core.ports`; the operational key-value records are in
// `Operational.scala` and the vector contracts in `Vectors.scala`.
//
// Two rules hold across all three files and across every port:
//
//   1. LOGICAL NAMES ONLY. A bucket, graph, table or index is named by the logical name that
//      configuration carries (`ScholarChainConfig`). No ARN, endpoint, account identifier, region
//      or access credential appears in a contract, in a message, or in a scaladoc example.
//   2. PROVENANCE DEPTH IS NOT UNIFORM. Every stored element carries a [[Provenance]], but the
//      Phase 6 aggregate tables (components, communities, k-core and bridge rows, paths, temporal
//      rows and the load manifests) carry a SNAPSHOT-LEVEL source reference of the form
//      `j09-export:<hadoop run id>` instead of individual source record identifiers. That value is
//      NOT a resolvable source record: no store holds a record under it. A port therefore never
//      promises record-level source resolution for those rows; their chain is
//      row -> `provenance.pipelineRunId` -> `SparkRunManifest` -> the producing run.

/** Text that may appear in an operator-facing message of a storage contract. */
object SafeText {
  val Redaction = "[redacted]"

  /**
   * Forms that must never reach a message, a report or a log line: a URL or endpoint, an ARN, an
   * access-key identifier, user information, a host with a port, and the field names under which
   * access material travels.
   */
  private val Unsafe: Vector[scala.util.matching.Regex] = Vector(
    "[A-Za-z][A-Za-z0-9+.-]*://[^\\s]*".r,
    "(?i)arn:[^\\s]*".r,
    "(AKIA|ASIA)[A-Z0-9]{8,}".r,
    "[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+".r,
    "[A-Za-z0-9][A-Za-z0-9-]*(\\.[A-Za-z0-9-]+)+:[0-9]{1,5}".r,
    ("(?i)(aws[_-]?access[_-]?key[_-]?id|session[_-]?token|x-amz-security-token|" +
      "passw(or)?d|bearer [A-Za-z0-9._-]+)").r
  )

  /** Replaces every unsafe form with [[Redaction]]. Idempotent. */
  def sanitize(raw: String): String =
    if (raw == null) ""
    else {
      val replacement = java.util.regex.Matcher.quoteReplacement(Redaction)
      Unsafe.foldLeft(raw)((text, p) => p.replaceAllIn(text, replacement))
    }

  /** True when `value` is non-null and holds no unsafe form. */
  def isSafe(value: String): Boolean = value != null && sanitize(value) == value

  /** Validation rule: a non-blank message that names no endpoint, ARN or access material. */
  def safeMessage(value: String, path: String): Errors =
    nonBlank(value, path) match {
      case e if e.nonEmpty => e
      case _ =>
        check(
          isSafe(value),
          path,
          ErrorCode.Invariant,
          "must not contain a URL, endpoint, ARN, host with a port, user information or the " +
            "name of an access-material field"
        )
    }
}

/**
 * A pointer to one object in ordinary object storage. The authoritative text store is ordinary S3
 * (spec, "S3 Vectors design"): long text and generated profiles live there, and only this pointer
 * is kept next to a vector.
 *
 * @param bucket
 *   logical bucket name from configuration, never an ARN or endpoint
 * @param objectKey
 *   object key inside that bucket: no leading or trailing '/', no empty segment, no '..'
 * @param contentHash
 *   `sha256:` + hex SHA-256 of the exact object bytes ([[scholarchain.core.ids.StableIds.textHash]]
 *   for text). The `textS3Uri` and `textHash` pair of the spec is [[uri]] and this field.
 */
@allowUnknownKeys(false)
final case class ObjectPointer(bucket: String, objectKey: String, contentHash: String) {

  /** `s3://<bucket>/<objectKey>`, built from the logical bucket name. */
  def uri: String = s"s3://$bucket/$objectKey"
}

object ObjectPointer {
  val MaxKeyChars = 1024
  private val KeyShape = "[A-Za-z0-9][A-Za-z0-9._=/-]*".r

  /** True for a key without a trailing '/', an empty segment, or a '..' segment. */
  def isValidKey(value: String): Boolean =
    value != null && value.length <= MaxKeyChars && KeyShape.matches(value) &&
      !value.endsWith("/") && !value.contains("//") && !value.split('/').contains("..")

  given Validator[ObjectPointer] = Validator.instance { p =>
    LoadSupport.logicalName(p.bucket, "bucket") ++
      nonBlank(p.objectKey, "objectKey") ++
      (if (p.objectKey == null) ok
       else
         check(
           isValidKey(p.objectKey),
           "objectKey",
           ErrorCode.MalformedId,
           s"is not a valid object key: '${p.objectKey}'"
         )) ++
      id(p.contentHash, IdKind.ContentHash, "contentHash")
  }
  given ReadWriter[ObjectPointer] = Codecs.validated(macroRW[ObjectPointer])
}

/**
 * The outcome of one idempotent write of one element.
 *
 * Every element a loader writes has a stable, content-derived identifier (`nodeId`, `edgeId`,
 * `vectorKey`, or an operational table's identity fields), so these three outcomes are exhaustive
 * and a rerun is provable: a load is a no-op exactly when every accepted element was UNCHANGED.
 */
enum IdempotencyOutcome(val wire: String, val description: String) extends WireEnum {
  case Inserted extends IdempotencyOutcome("INSERTED", "The element was absent and was written")
  case Unchanged
      extends IdempotencyOutcome(
        "UNCHANGED",
        "An element with the same key and the same content was present; nothing was written"
      )
  case Conflict
      extends IdempotencyOutcome(
        "CONFLICT",
        "An element with the same key and different content was present; nothing was written"
      )
}

object IdempotencyOutcome {
  given ReadWriter[IdempotencyOutcome] = Codecs.wireEnum("IdempotencyOutcome", values)
}

/** How many accepted elements fell into each [[IdempotencyOutcome]]. */
@allowUnknownKeys(false)
final case class IdempotencyCounts(inserted: Long, unchanged: Long, conflict: Long) {
  def total: Long = inserted + unchanged + conflict

  /** True when nothing was written and nothing conflicted. */
  def isNoOp: Boolean = inserted == 0L && conflict == 0L
}

object IdempotencyCounts {
  val empty: IdempotencyCounts = IdempotencyCounts(0L, 0L, 0L)

  given Validator[IdempotencyCounts] = Validator.instance { c =>
    nonNegative(c.inserted, "inserted") ++ nonNegative(c.unchanged, "unchanged") ++
      nonNegative(c.conflict, "conflict")
  }
  given ReadWriter[IdempotencyCounts] = Codecs.validated(macroRW[IdempotencyCounts])
}

/** Why a loader refused one row, vector or item. A refused element is recorded, never dropped. */
enum LoadRejectionReason(val wire: String, val description: String) extends WireEnum {
  case DecodeFailure
      extends LoadRejectionReason("DECODE_FAILURE", "The row did not decode into its core record")
  case ValidationFailure
      extends LoadRejectionReason("VALIDATION_FAILURE", "The decoded record failed validation")
  case DuplicateKey
      extends LoadRejectionReason("DUPLICATE_KEY", "The same key appeared twice in one batch")
  case ContentConflict
      extends LoadRejectionReason(
        "CONTENT_CONFLICT",
        "The key exists with different content; the stored element was left untouched"
      )
  case MissingProvenance
      extends LoadRejectionReason("MISSING_PROVENANCE", "The record carried no usable provenance")
  case Oversize
      extends LoadRejectionReason("OVERSIZE", "The element exceeded a documented size contract")
  case LimitExceeded
      extends LoadRejectionReason("LIMIT_EXCEEDED", "A store limit refused the element")
  case UnderlyingFailure
      extends LoadRejectionReason("UNDERLYING_FAILURE", "The store refused the element")
}

object LoadRejectionReason {
  given ReadWriter[LoadRejectionReason] = Codecs.wireEnum("LoadRejectionReason", values)
}

/**
 * One refused element of a load.
 *
 * @param rowIndex
 *   0-based position of the element in the source table or batch
 * @param recordId
 *   the element's stable identifier, when it could be read
 * @param detail
 *   operator-facing explanation; it carries no endpoint, ARN or access material ([[SafeText]])
 */
@allowUnknownKeys(false)
final case class LoadRejection(
    rowIndex: Long,
    recordId: Option[String],
    reason: LoadRejectionReason,
    detail: String
)

object LoadRejection {
  given Validator[LoadRejection] = Validator.instance { r =>
    nonNegative(r.rowIndex, "rowIndex") ++ optNonBlank(r.recordId, "recordId") ++
      present(r.reason, "reason") ++ SafeText.safeMessage(r.detail, "detail")
  }
  given ReadWriter[LoadRejection] = Codecs.validated(macroRW[LoadRejection])
}

/**
 * What one table load wrote into one logical resource.
 *
 * `rowsRead` counts the rows read from the source table, `rowsRejected` the rows recorded as
 * refused, and `outcomes` classifies every accepted row. Hence `outcomes.total == rowsRead -
 * rowsRejected` and `rowsWritten == outcomes.inserted`, both enforced here.
 *
 * @param resourceName
 *   logical graph, table, index or bucket name from configuration
 */
@allowUnknownKeys(false)
final case class TableLoadResult(
    table: OutputTable,
    windowId: Option[String],
    target: LoadTarget,
    resourceName: String,
    rowsRead: Long,
    rowsWritten: Long,
    rowsRejected: Long,
    outcomes: IdempotencyCounts
) {

  /** True when the load wrote nothing, refused nothing, and found every row already present. */
  def isNoOp: Boolean = rowsRejected == 0L && outcomes.isNoOp && outcomes.unchanged == rowsRead
}

object TableLoadResult {
  given Validator[TableLoadResult] = Validator.instance { r =>
    present(r.table, "table") ++ present(r.target, "target") ++
      LoadSupport.logicalName(r.resourceName, "resourceName") ++
      (if (r.table != null && r.table.pairScoped)
         check(
           Option(r.windowId).flatten.exists(WindowPairKey.isValid),
           "windowId",
           ErrorCode.MalformedId,
           s"table ${r.table.wire} needs a window pair key '<previous>_<next>'"
         )
       else optId(r.windowId, IdKind.Window, "windowId")) ++
      nonNegative(r.rowsRead, "rowsRead") ++ nonNegative(r.rowsWritten, "rowsWritten") ++
      nonNegative(r.rowsRejected, "rowsRejected") ++ nested(r.outcomes, "outcomes") ++
      check(
        r.rowsRejected <= r.rowsRead,
        "rowsRejected",
        ErrorCode.Invariant,
        s"must be <= rowsRead ${r.rowsRead}, got ${r.rowsRejected}"
      ) ++
      (if (r.outcomes == null) ok
       else
         check(
           r.outcomes.total == r.rowsRead - r.rowsRejected,
           "outcomes",
           ErrorCode.Invariant,
           s"every accepted row needs one outcome: ${r.outcomes.total} outcomes for " +
             s"${r.rowsRead - r.rowsRejected} accepted rows"
         ) ++
           check(
             r.rowsWritten == r.outcomes.inserted,
             "rowsWritten",
             ErrorCode.Invariant,
             s"must equal outcomes.inserted ${r.outcomes.inserted}, got ${r.rowsWritten}"
           ))
  }
  given ReadWriter[TableLoadResult] = Codecs.validated(macroRW[TableLoadResult])
}

/**
 * The result of loading one Spark run's output into one store: counts per table, a bounded sample
 * of the refused rows, and the idempotency outcome of every accepted row, so that a rerun can be
 * PROVED to be a no-op ([[isNoOp]]) rather than asserted.
 *
 * @param loadRunId
 *   the loader's own run; equals `provenance.pipelineRunId`
 * @param sourceRunId
 *   the Spark analytics run whose output was loaded (the run in the output path and manifests)
 * @param resourceNames
 *   every logical resource written, distinct; each result names one of them
 * @param rejections
 *   at most [[LoadReport.MaxRejectionSamples]] refused rows. The true count is the sum of the
 *   results' `rowsRejected`; this list is a bounded sample, never the authority on how many.
 */
@allowUnknownKeys(false)
final case class LoadReport(
    schemaVersion: Int,
    loadRunId: String,
    sourceRunId: String,
    target: LoadTarget,
    resourceNames: Vector[String],
    identityPolicyVersion: String,
    graphPolicyVersion: String,
    startedAt: String,
    finishedAt: String,
    results: Vector[TableLoadResult],
    rejections: Vector[LoadRejection],
    provenance: Provenance
) {
  private def rs: Vector[TableLoadResult] = Option(results).getOrElse(Vector.empty)
  def rowsRead: Long = rs.map(_.rowsRead).sum
  def rowsWritten: Long = rs.map(_.rowsWritten).sum
  def rowsRejected: Long = rs.map(_.rowsRejected).sum

  /** True when every table load was a no-op, so the rerun changed nothing. */
  def isNoOp: Boolean = rs.nonEmpty && rs.forall(_.isNoOp)
}

object LoadReport {
  val family: SchemaFamily = SchemaFamily.LoadReportV
  val MaxRejectionSamples = 50

  given Validator[LoadReport] = Validator.instance { r =>
    val results = Option(r.results).getOrElse(Vector.empty).filter(_ != null)
    val names = Option(r.resourceNames).getOrElse(Vector.empty)
    val samples = Option(r.rejections).getOrElse(Vector.empty)
    schemaVersion(r.schemaVersion, family) ++
      id(r.loadRunId, IdKind.Run, "loadRunId") ++ id(r.sourceRunId, IdKind.Run, "sourceRunId") ++
      present(r.target, "target") ++
      nonEmpty(r.resourceNames, "resourceNames") ++ distinct(r.resourceNames, "resourceNames") ++
      Option(r.resourceNames).toVector.flatten.zipWithIndex.flatMap((n, i) =>
        LoadSupport.logicalName(n, s"resourceNames[$i]")
      ) ++
      policies(r.identityPolicyVersion, r.graphPolicyVersion) ++
      utcInstant(r.startedAt, "startedAt") ++ utcInstant(r.finishedAt, "finishedAt") ++
      (if (isUtcInstant(r.startedAt) && isUtcInstant(r.finishedAt))
         check(
           !java.time.Instant.parse(r.finishedAt).isBefore(java.time.Instant.parse(r.startedAt)),
           "finishedAt",
           ErrorCode.Invariant,
           "must not be before startedAt"
         )
       else ok) ++
      nonEmpty(r.results, "results") ++ eachNested(r.results, "results") ++
      check(
        results.map(x => (x.table, x.windowId)).distinct.size == results.size,
        "results",
        ErrorCode.Invariant,
        "a table and window must be reported once"
      ) ++
      check(
        results.forall(x => x.target == r.target),
        "results",
        ErrorCode.Invariant,
        "every result must target the report's store"
      ) ++
      check(
        results.forall(x => names.contains(x.resourceName)),
        "results",
        ErrorCode.Invariant,
        "every result must name one of resourceNames"
      ) ++
      eachNested(r.rejections, "rejections") ++
      check(
        samples.size <= MaxRejectionSamples,
        "rejections",
        ErrorCode.Invariant,
        s"at most $MaxRejectionSamples sampled rejections, got ${samples.size}"
      ) ++
      check(
        samples.size.toLong <= results.map(_.rowsRejected).sum,
        "rejections",
        ErrorCode.Invariant,
        "cannot sample more rejections than the results counted"
      ) ++
      nested(r.provenance, "provenance") ++
      check(
        r.provenance == null || r.provenance.pipelineRunId == r.loadRunId,
        "loadRunId",
        ErrorCode.Invariant,
        "must equal provenance.pipelineRunId"
      )
  }
  given ReadWriter[LoadReport] = Codecs.validated(macroRW[LoadReport])
}
