package scholarchain.core.model

import scholarchain.core.ids.{IdKind, StableIds}
import scholarchain.core.json.{Codecs, WireEnum}
import scholarchain.core.json.Codecs.given
import scholarchain.core.validation.{ErrorCode, Validator}
import scholarchain.core.validation.Rules.*
import upickle.default.{ReadWriter, macroRW}
import upickle.implicits.allowUnknownKeys

import AnalyticsSupport.*

// Phase 7 storage contracts, part 2 of 3: the records of the five operational key-value tables the
// spec names (RunLedger, EntityLinkCache, QuerySession, EvidenceBundle, ArtifactRegistry). Phase 10
// adds three tables for the REST services (QueryJob, Idempotency, EvidenceIndex); their table
// declarations are here and their records in `QueryJobs.scala`.
//
// WHAT THIS FILE OWNS AND WHAT IT DOES NOT.
// This file defines each record, and for each table the IDENTITY FIELDS that its key must be
// derived from ([[OperationalTable.identityFields]]) and the single field that may carry a
// time-to-live ([[OperationalTable.ttlField]], absent for the tables whose rows are audit records
// and therefore not disposable). The KEY DESIGN itself - which identity field becomes the
// partition key, which becomes the sort key, whether a sort key exists at all, and whether the
// time-to-live is switched on - belongs to storage-engineer. [[KeySpec]] is the shape that a key
// design must satisfy; core validates a declared design against the record contract and refuses a
// design that is not derived from exactly the identity fields.
//
// EvidenceBundle (`Runtime.scala`) is unchanged: its table contract is added here only, because
// its `bundleId` is already a content-derived identifier and an evidence bundle is immutable, so
// put-if-absent is its only write.

/** Lifecycle state of one pipeline stage in the run ledger. */
enum RunLedgerStatus(val wire: String, val terminal: Boolean) extends WireEnum {
  case Started extends RunLedgerStatus("STARTED", false)
  case Succeeded extends RunLedgerStatus("SUCCEEDED", true)
  case Failed extends RunLedgerStatus("FAILED", true)
  case Abandoned extends RunLedgerStatus("ABANDONED", true)
}

object RunLedgerStatus {
  given ReadWriter[RunLedgerStatus] = Codecs.wireEnum("RunLedgerStatus", values)
}

/** Lifecycle state of one query session. */
enum QuerySessionStatus(val wire: String, val terminal: Boolean) extends WireEnum {
  case Planned extends QuerySessionStatus("PLANNED", false)
  case Retrieved extends QuerySessionStatus("RETRIEVED", false)
  case Answered extends QuerySessionStatus("ANSWERED", true)
  case Refused extends QuerySessionStatus("REFUSED", true)
  case Failed extends QuerySessionStatus("FAILED", true)
}

object QuerySessionStatus {
  given ReadWriter[QuerySessionStatus] = Codecs.wireEnum("QuerySessionStatus", values)
}

/** What a registered artifact holds. */
enum ArtifactKind(val wire: String, val description: String) extends WireEnum {
  case OutputTable
      extends ArtifactKind("OUTPUT_TABLE", "One written table of a pipeline run's output")
  case RunManifest extends ArtifactKind("RUN_MANIFEST", "A run manifest of a pipeline run")
  case LoadManifest extends ArtifactKind("LOAD_MANIFEST", "A load manifest for one store")
  case LoadReport extends ArtifactKind("LOAD_REPORT", "The report of one executed load")
  case SemanticText
      extends ArtifactKind("SEMANTIC_TEXT", "Generated text or a profile in the text store")
  case RejectedRecords
      extends ArtifactKind("REJECTED_RECORDS", "The rejected-record output of one job")
  case Report extends ArtifactKind("REPORT", "An evidence or evaluation report")
}

object ArtifactKind {
  given ReadWriter[ArtifactKind] = Codecs.wireEnum("ArtifactKind", values)
}

/**
 * The operational tables, each with the contract a key design must respect: the five tables of the
 * spec (Phase 7) and the three tables of the REST services (Phase 10 human decisions 3 and 4: query
 * jobs, idempotency records, and the evidence index that links an evidence ID to the persisted
 * bundles holding it). Their records are in `QueryJobs.scala`.
 *
 * @param recordType
 *   the [[SchemaFamily]] name of the record one item holds
 * @param configKey
 *   the configuration key that carries the table's logical name (never an ARN)
 * @param identityFields
 *   the record fields that identify one item. A key design uses exactly these fields and nothing
 *   else, so that one item has one key and two items never collide ([[KeySpec]]).
 * @param ttlField
 *   the only field that may drive a time-to-live, present exactly for the tables whose rows are
 *   rebuildable from durable data. The audit tables (run ledger, evidence bundles, artifact
 *   registry) have none: their rows are not disposable.
 * @param revisioned
 *   true when an item is updated in place, so the record carries a `revision` and a
 *   put-if-revision-matches write is meaningful. False when an item is immutable once written and
 *   put-if-absent is the only write.
 */
enum OperationalTable(
    val wire: String,
    val recordType: String,
    val configKey: String,
    val identityFields: Vector[String],
    val ttlField: Option[String],
    val revisioned: Boolean
) extends WireEnum {
  case RunLedger
      extends OperationalTable(
        "RUN_LEDGER",
        "RunLedger",
        "dynamodb.runLedgerTable",
        Vector("runId", "stageId"),
        None,
        true
      )
  case EntityLinkCache
      extends OperationalTable(
        "ENTITY_LINK_CACHE",
        "EntityLinkCache",
        "dynamodb.entityLinkCacheTable",
        Vector("linkKind", "sourceRecordId", "policyVersion"),
        Some("expiresAtEpochSeconds"),
        false
      )
  case QuerySession
      extends OperationalTable(
        "QUERY_SESSION",
        "QuerySession",
        "dynamodb.querySessionTable",
        Vector("queryId"),
        Some("expiresAtEpochSeconds"),
        true
      )
  case EvidenceBundle
      extends OperationalTable(
        "EVIDENCE_BUNDLE",
        "EvidenceBundle",
        "dynamodb.evidenceBundleTable",
        Vector("bundleId"),
        None,
        false
      )
  case ArtifactRegistry
      extends OperationalTable(
        "ARTIFACT_REGISTRY",
        "ArtifactRegistry",
        "dynamodb.artifactRegistryTable",
        Vector("bucket", "objectKey", "contentHash"),
        None,
        false
      )

  /** One item per job; updated in place as the job advances; disposable once its TTL passes. */
  case QueryJob
      extends OperationalTable(
        "QUERY_JOB",
        "QueryJob",
        "dynamodb.queryJobTable",
        Vector("jobId"),
        Some("expiresAtEpochSeconds"),
        true
      )

  /**
   * One item per (operation, caller, key), identified by the key hash alone; written once with
   * put-if-absent, which is what makes a duplicate request detectable; it must expire.
   */
  case Idempotency
      extends OperationalTable(
        "IDEMPOTENCY",
        "IdempotencyRecord",
        "dynamodb.idempotencyTable",
        Vector("keyHash"),
        Some("expiresAtEpochSeconds"),
        false
      )

  /**
   * One item per (evidence ID, bundle ID): an evidence ID is content derived and may occur in many
   * bundles. A projection of the persisted bundles, so rebuildable and allowed a TTL; immutable.
   */
  case EvidenceIndex
      extends OperationalTable(
        "EVIDENCE_INDEX",
        "EvidenceIndex",
        "dynamodb.evidenceIndexTable",
        Vector("evidenceId", "bundleId"),
        Some("expiresAtEpochSeconds"),
        false
      )

  /** True when the table's rows are disposable, so a time-to-live is permitted. */
  def ttlPermitted: Boolean = ttlField.isDefined
}

object OperationalTable {
  given ReadWriter[OperationalTable] = Codecs.wireEnum("OperationalTable", values)
}

/**
 * A declared key design for one operational table: which identity fields form the partition key and
 * which form the sort key. storage-engineer declares it; this contract refuses a design that is not
 * derived from exactly the table's [[OperationalTable.identityFields]], because such a design
 * either loses an identity (two items would share one key) or depends on a mutable field.
 *
 * An empty `sortKeyFields` means the table has no sort key.
 */
@allowUnknownKeys(false)
final case class KeySpec(
    table: OperationalTable,
    partitionKeyFields: Vector[String],
    sortKeyFields: Vector[String]
) {
  def hasSortKey: Boolean = Option(sortKeyFields).exists(_.nonEmpty)
}

object KeySpec {
  given Validator[KeySpec] = Validator.instance { s =>
    val parts = Option(s.partitionKeyFields).getOrElse(Vector.empty)
    val sorts = Option(s.sortKeyFields).getOrElse(Vector.empty)
    val all = parts ++ sorts
    present(s.table, "table") ++
      nonEmpty(s.partitionKeyFields, "partitionKeyFields") ++
      nonBlankAll(s.partitionKeyFields, "partitionKeyFields") ++
      present(s.sortKeyFields, "sortKeyFields") ++
      nonBlankAll(s.sortKeyFields, "sortKeyFields") ++
      (if (s.table == null) ok
       else
         check(
           all.distinct.size == all.size && all.toSet == s.table.identityFields.toSet,
           "partitionKeyFields",
           ErrorCode.Invariant,
           "partition and sort key must together use each identity field of " +
             s"${s.table.wire} exactly once: ${s.table.identityFields.mkString(", ")}"
         ))
  }
  given ReadWriter[KeySpec] = Codecs.validated(macroRW[KeySpec])
}

/** Validation shared by the operational records. */
private[model] object OperationalSupport {

  /** Counter map: UPPER_SNAKE_CASE names, non-negative values. */
  def counters(values: Map[String, Long], path: String): Errors =
    present(values, path) ++ Option(values).toVector.flatten.flatMap { (k, v) =>
      upperSnake(k, "counter name", s"$path.<key>") ++ nonNegative(v, s"$path.$k")
    }

  /** A time-to-live stamp: absent, or a positive epoch-second value. */
  def ttl(value: Option[Long], path: String): Errors =
    present(value, path) ++ Option(value).flatten.toVector.flatMap(v => positive(v, path))

  /** A revision counter of a table whose items are updated in place: >= 1. */
  def revision(value: Long, path: String): Errors = positive(value, path)
}

import OperationalSupport.*

/**
 * One stage of one pipeline run, as the operational ledger records it. It is the bounded, queryable
 * view of what ran; the durable, immutable record of a run stays in the [[RunManifest]] object and
 * in the Spark run manifest. Items are updated in place as a stage finishes, so the record carries
 * a `revision` and a put-if-revision-matches write ([[OperationalTable.revisioned]]).
 *
 * The key must be derived from `runId` and `stageId` ([[OperationalTable.identityFields]]); which
 * of the two becomes the partition key is storage-engineer's decision. No time-to-live: a run
 * ledger is an audit record.
 *
 * @param stageId
 *   the pipeline step, in transformation-identifier form, for example `spark.analytics`
 * @param counters
 *   UPPER_SNAKE_CASE counter names to non-negative values, as the stage reported them
 * @param provenance
 *   names the run that WROTE this entry and the transformation that produced it; it is not required
 *   to equal `runId`, because one run may record a stage of another run
 */
@allowUnknownKeys(false)
final case class RunLedger(
    schemaVersion: Int,
    runId: String,
    stageId: String,
    status: RunLedgerStatus,
    startedAt: String,
    finishedAt: Option[String],
    counters: Map[String, Long],
    rejectedCount: Long,
    revision: Long,
    provenance: Provenance
)

object RunLedger {
  val family: SchemaFamily = SchemaFamily.RunLedgerV
  val table: OperationalTable = OperationalTable.RunLedger

  given Validator[RunLedger] = Validator.instance { r =>
    val finished = Option(r.finishedAt).flatten
    schemaVersion(r.schemaVersion, family) ++
      id(r.runId, IdKind.Run, "runId") ++
      matches(r.stageId, TransformationId, "transformation identifier", "stageId") ++
      present(r.status, "status") ++
      utcInstant(r.startedAt, "startedAt") ++
      optUtcInstant(r.finishedAt, "finishedAt") ++
      (if (r.status == null) ok
       else
         check(
           r.status.terminal == finished.isDefined,
           "finishedAt",
           ErrorCode.Invariant,
           s"${r.status.wire} ${if (r.status.terminal) "requires" else "must not have"} finishedAt"
         )) ++
      (if (isUtcInstant(r.startedAt) && finished.exists(isUtcInstant))
         check(
           !java.time.Instant.parse(finished.get).isBefore(java.time.Instant.parse(r.startedAt)),
           "finishedAt",
           ErrorCode.Invariant,
           "must not be before startedAt"
         )
       else ok) ++
      counters(r.counters, "counters") ++
      nonNegative(r.rejectedCount, "rejectedCount") ++
      revision(r.revision, "revision") ++
      nested(r.provenance, "provenance")
  }
  given ReadWriter[RunLedger] = Codecs.validated(macroRW[RunLedger])
}

/**
 * The cached result of one entity-linkage lookup, for bounded runtime reads: "under this policy
 * version, what did entity resolution decide for this source record?". It is a PROJECTION of the
 * [[MatchDecision]] outputs, never the authority: the decision records and their provenance stay in
 * the curated store, and a cache row can be rebuilt from them. That is why this table is the one
 * place a time-to-live is sensible for linkage data.
 *
 * The key must be derived from `linkKind`, `sourceRecordId` and `policyVersion`: a decision under a
 * different identity policy is a DIFFERENT item, never an overwrite. Items are immutable, so
 * put-if-absent is the only write.
 *
 * @param targetId
 *   the linked target; required for ACCEPTED and REJECTED, absent for an abstention
 * @param decisionId
 *   the MatchDecision this row projects, when one exists (an anchor or singleton has none)
 * @param expiresAtEpochSeconds
 *   the time-to-live stamp; `None` means the row does not expire
 */
@allowUnknownKeys(false)
final case class EntityLinkCache(
    schemaVersion: Int,
    linkKind: LinkKind,
    sourceRecordId: String,
    targetId: Option[String],
    outcome: MatchOutcome,
    method: MatchMethod,
    confidence: Double,
    policyVersion: String,
    decisionId: Option[String],
    resolvedAt: String,
    expiresAtEpochSeconds: Option[Long],
    provenance: Provenance
)

object EntityLinkCache {
  val family: SchemaFamily = SchemaFamily.EntityLinkCacheV
  val table: OperationalTable = OperationalTable.EntityLinkCache

  given Validator[EntityLinkCache] = Validator.instance { c =>
    val target = Option(c.targetId).flatten
    schemaVersion(c.schemaVersion, family) ++
      present(c.linkKind, "linkKind") ++
      (if (c.linkKind == null) ok
       else {
         val (sourceKind, targetKind) = MatchDecision.kinds(c.linkKind)
         id(c.sourceRecordId, sourceKind, "sourceRecordId") ++
           optId(c.targetId, targetKind, "targetId")
       }) ++
      check(
        !target.contains(c.sourceRecordId),
        "targetId",
        ErrorCode.Invariant,
        "a record cannot be linked to itself"
      ) ++
      present(c.outcome, "outcome") ++ present(c.method, "method") ++
      (c.outcome match {
        case MatchOutcome.Accepted | MatchOutcome.Rejected =>
          check(
            target.isDefined,
            "targetId",
            ErrorCode.Missing,
            s"${c.outcome.wire} needs a target"
          )
        case _ => ok
      }) ++
      confidence(c.confidence, "confidence") ++
      versionLabel(c.policyVersion, "policyVersion") ++
      optId(c.decisionId, IdKind.Decision, "decisionId") ++
      utcInstant(c.resolvedAt, "resolvedAt") ++
      ttl(c.expiresAtEpochSeconds, "expiresAtEpochSeconds") ++
      nested(c.provenance, "provenance")
  }
  given ReadWriter[EntityLinkCache] = Codecs.validated(macroRW[EntityLinkCache])
}

/**
 * The operational state of one query, from planning to answer. It holds no answer text and no
 * evidence: the answer and its claims are [[AnswerResponse]] values and the evidence is an
 * [[EvidenceBundle]], referenced here by id. Sessions are disposable - a session row can be dropped
 * without losing an auditable claim - so this table may carry a time-to-live.
 *
 * The key must be derived from `queryId`. Items are updated in place as the query advances, so the
 * record carries a `revision`.
 *
 * @param questionHash
 *   `StableIds.textHash(question)`, recomputed on validation, so a stored session cannot claim a
 *   question it does not hold
 * @param evidenceBundleId
 *   required once the session is ANSWERED: an answered query cites a bundle
 */
@allowUnknownKeys(false)
final case class QuerySession(
    schemaVersion: Int,
    queryId: String,
    status: QuerySessionStatus,
    question: String,
    questionHash: String,
    operations: Vector[QueryOperation],
    plannerVersion: String,
    evidenceBundleId: Option[String],
    startedAt: String,
    updatedAt: String,
    expiresAtEpochSeconds: Option[Long],
    revision: Long,
    provenance: Provenance
)

object QuerySession {
  val family: SchemaFamily = SchemaFamily.QuerySessionV
  val table: OperationalTable = OperationalTable.QuerySession

  given Validator[QuerySession] = Validator.instance { s =>
    schemaVersion(s.schemaVersion, family) ++
      id(s.queryId, IdKind.Query, "queryId") ++
      present(s.status, "status") ++
      nonBlank(s.question, "question") ++
      id(s.questionHash, IdKind.ContentHash, "questionHash") ++
      (if (s.question == null) ok
       else
         check(
           StableIds.textHash(s.question) == s.questionHash,
           "questionHash",
           ErrorCode.IdMismatch,
           "must equal textHash(question)"
         )) ++
      distinct(s.operations, "operations") ++
      versionLabel(s.plannerVersion, "plannerVersion") ++
      optId(s.evidenceBundleId, IdKind.Bundle, "evidenceBundleId") ++
      (if (s.status == QuerySessionStatus.Answered)
         check(
           Option(s.evidenceBundleId).flatten.isDefined,
           "evidenceBundleId",
           ErrorCode.Missing,
           "an ANSWERED session must cite an evidence bundle"
         )
       else ok) ++
      utcInstant(s.startedAt, "startedAt") ++ utcInstant(s.updatedAt, "updatedAt") ++
      (if (isUtcInstant(s.startedAt) && isUtcInstant(s.updatedAt))
         check(
           !java.time.Instant.parse(s.updatedAt).isBefore(java.time.Instant.parse(s.startedAt)),
           "updatedAt",
           ErrorCode.Invariant,
           "must not be before startedAt"
         )
       else ok) ++
      ttl(s.expiresAtEpochSeconds, "expiresAtEpochSeconds") ++
      revision(s.revision, "revision") ++
      nested(s.provenance, "provenance")
  }
  given ReadWriter[QuerySession] = Codecs.validated(macroRW[QuerySession])
}

/**
 * One registered artifact: an object that a run produced, named by its logical bucket, its key, and
 * the hash of its bytes. It is the index that turns "which run wrote this file, and is the file
 * still the one that run wrote?" into a bounded lookup.
 *
 * The key must be derived from `bucket`, `objectKey` and `contentHash`, so a new version of the
 * same key is a NEW item rather than an overwrite; `objectVersionId` records the store-assigned
 * version of that key when object versioning is enabled. Items are immutable: put-if-absent is the
 * only write, and no time-to-live is permitted.
 *
 * @param recordType
 *   the [[SchemaFamily]] name of the records inside, when the artifact holds core records
 * @param producedByRunId
 *   the run that wrote the object
 */
@allowUnknownKeys(false)
final case class ArtifactRegistry(
    schemaVersion: Int,
    artifactKind: ArtifactKind,
    bucket: String,
    objectKey: String,
    contentHash: String,
    objectVersionId: Option[String],
    sizeBytes: Long,
    recordType: Option[String],
    recordCount: Option[Long],
    producedByRunId: String,
    registeredAt: String,
    provenance: Provenance
) {

  /** The artifact's pointer, as the object store and vector metadata use it. */
  def pointer: ObjectPointer = ObjectPointer(bucket, objectKey, contentHash)
}

object ArtifactRegistry {
  val family: SchemaFamily = SchemaFamily.ArtifactRegistryV
  val table: OperationalTable = OperationalTable.ArtifactRegistry
  private val RecordTypes: Set[String] = SchemaFamily.values.map(_.wire).toSet

  given Validator[ArtifactRegistry] = Validator.instance { a =>
    present(a.artifactKind, "artifactKind") ++
      schemaVersion(a.schemaVersion, family) ++
      nested(ObjectPointer(a.bucket, a.objectKey, a.contentHash), "pointer") ++
      optNonBlank(a.objectVersionId, "objectVersionId") ++
      nonNegative(a.sizeBytes, "sizeBytes") ++
      optNonBlank(a.recordType, "recordType") ++
      Option(a.recordType).flatten.toVector.flatMap(t =>
        check(
          RecordTypes.contains(t),
          "recordType",
          ErrorCode.Invariant,
          s"'$t' is not a core schema family name"
        )
      ) ++
      present(a.recordCount, "recordCount") ++
      Option(a.recordCount).flatten.toVector.flatMap(c => nonNegative(c, "recordCount")) ++
      id(a.producedByRunId, IdKind.Run, "producedByRunId") ++
      utcInstant(a.registeredAt, "registeredAt") ++
      nested(a.provenance, "provenance")
  }
  given ReadWriter[ArtifactRegistry] = Codecs.validated(macroRW[ArtifactRegistry])
}
