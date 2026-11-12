package scholarchain.core.ports

import scholarchain.core.model.{
  ArtifactRegistry,
  EntityLinkCache,
  EvidenceBundle,
  EvidenceIndex,
  IdempotencyOutcome,
  IdempotencyRecord,
  KeySpec,
  LinkKind,
  ObjectPointer,
  OperationalTable,
  QueryJob,
  QuerySession,
  RunLedger
}
import scholarchain.core.validation.{ErrorCode, Validator}
import scholarchain.core.validation.Rules.*

/**
 * The key of one item: the partition value, and the sort value when the table has a sort key.
 *
 * The VALUES are produced by the adapter from the record's identity fields
 * ([[OperationalTable.identityFields]]) according to its declared key design
 * ([[OperationalStorePort.tableKeyDesign]]). Which field becomes which part is storage-engineer's
 * decision; that the key is a function of exactly those fields is this contract.
 */
final case class ItemKey(partitionValue: String, sortValue: Option[String])

object ItemKey {
  given Validator[ItemKey] = Validator.instance { k =>
    nonBlank(k.partitionValue, "partitionValue") ++ optNonBlank(k.sortValue, "sortValue")
  }
}

/** The condition under which a write is allowed, so that a rerun cannot overwrite silently. */
enum WriteCondition {

  /** Write only when the key is absent. The only write for an immutable table. */
  case IfAbsent

  /**
   * Write only when the stored item is at `expectedRevision`. For a revisioned table
   * ([[OperationalTable.revisioned]]) this is the optimistic-concurrency write; the new item
   * carries `expectedRevision + 1`.
   */
  case IfRevisionMatches(expectedRevision: Long)
}

/**
 * What a conditional write did.
 *
 * @param revision
 *   the revision now stored: the written item's revision, or the present item's revision when the
 *   outcome was UNCHANGED or CONFLICT. For a table that is not revisioned it is 1.
 */
final case class WriteResult(key: ItemKey, outcome: IdempotencyOutcome, revision: Long)

object WriteResult {
  given Validator[WriteResult] = Validator.instance { r =>
    nested(r.key, "key") ++ present(r.outcome, "outcome") ++ positive(r.revision, "revision")
  }
}

/**
 * One operational key-value table: bounded point reads and conditional writes, nothing else.
 *
 * IDEMPOTENCY IS A CONDITION, NOT A CONVENTION. Every write names a [[WriteCondition]]. An
 * immutable table accepts only `IfAbsent`, so a reload of the same item is
 * [[IdempotencyOutcome.Unchanged]] when the stored content matches and
 * [[IdempotencyOutcome.Conflict]] when it does not - never a silent overwrite. A revisioned table
 * also accepts `IfRevisionMatches`, which is the only way one writer's update can be ordered
 * against another's.
 *
 * NO DELETE. Items expire only through the table's own time-to-live field
 * ([[OperationalTable.ttlField]]), which exists only for the tables whose rows are rebuildable.
 * Removing an audit row is data destruction and needs human approval.
 *
 * PROVENANCE. Every item record carries a [[scholarchain.core.model.Provenance]]; a port never
 * strips it and never synthesizes one.
 */
trait OperationalStorePort[A] {

  /** Which operational table this port serves. */
  def table: OperationalTable

  /** The logical table name from configuration (`table.configKey`), never an ARN. */
  def tableName: String

  /** The declared key design; it must satisfy the table's contract ([[KeySpec]]). */
  def tableKeyDesign: KeySpec

  /** The key of an item, derived from its identity fields only. */
  def keyOf(item: A): StorageResult[ItemKey]

  /** Reads one item; `None` when the key is absent. */
  def get(itemKey: ItemKey): StorageResult[Option[A]]

  /** Writes one item under a condition. */
  def write(item: A, condition: WriteCondition): StorageResult[WriteResult]

  /**
   * Reads the items of one partition, optionally restricted to sort values with a prefix, up to
   * `limit` items ([[OperationalStorePort.MaxQueryLimit]]).
   */
  def queryPartition(
      partitionValue: String,
      sortValuePrefix: Option[String],
      limit: Int
  ): StorageResult[Vector[A]]
}

object OperationalStorePort {

  /** Largest number of items one partition read may return. */
  val MaxQueryLimit = 1000

  /** A port's declared key design must match the table it serves. */
  def keyDesignMatchesTable[A](port: OperationalStorePort[A]): Vector[
    scholarchain.core.validation.ValidationError
  ] =
    present(port.tableKeyDesign, "tableKeyDesign") ++
      nested(port.tableKeyDesign, "tableKeyDesign") ++
      (if (port.tableKeyDesign == null) ok
       else
         check(
           port.tableKeyDesign.table == port.table,
           "tableKeyDesign",
           ErrorCode.Invariant,
           s"the key design must belong to ${port.table.wire}"
         ))
}

/**
 * The run ledger: one item per (run, stage). Access patterns the key design must support: read one
 * stage of one run, and list the stages of one run in order. Items are revisioned, because a stage
 * moves from STARTED to a terminal status.
 */
trait RunLedgerStore extends OperationalStorePort[RunLedger] {
  final def table: OperationalTable = OperationalTable.RunLedger

  /** Every recorded stage of one run. */
  def stagesOfRun(runId: String, limit: Int): StorageResult[Vector[RunLedger]]

  /** One stage of one run. */
  def stage(runId: String, stageId: String): StorageResult[Option[RunLedger]]
}

/**
 * The entity-link cache: one item per (link kind, source record, policy version). Access pattern
 * the key design must support: given a source record and the identity policy in force, read the
 * cached decision in one point read. Items are immutable, so `IfAbsent` is the only write; the row
 * may expire through the table's time-to-live field, because it is rebuildable from the match
 * decisions.
 */
trait EntityLinkCacheStore extends OperationalStorePort[EntityLinkCache] {
  final def table: OperationalTable = OperationalTable.EntityLinkCache

  def lookup(
      linkKind: LinkKind,
      sourceRecordId: String,
      policyVersion: String
  ): StorageResult[Option[EntityLinkCache]]
}

/**
 * Query sessions: one item per query. Access pattern the key design must support: read and update
 * the session of one query. Items are revisioned and disposable.
 */
trait QuerySessionStore extends OperationalStorePort[QuerySession] {
  final def table: OperationalTable = OperationalTable.QuerySession

  def byQueryId(queryId: String): StorageResult[Option[QuerySession]]
}

/**
 * Evidence bundles: one item per bundle. `bundleId` is already content derived
 * ([[scholarchain.core.ids.StableIds.bundleId]]), so an item is immutable and `IfAbsent` is the
 * only write. No time-to-live: a bundle is the audit trail of an answer.
 *
 * The record itself is unchanged by Phase 7; only this table contract is new.
 */
trait EvidenceBundleStore extends OperationalStorePort[EvidenceBundle] {
  final def table: OperationalTable = OperationalTable.EvidenceBundle

  def byBundleId(bundleId: String): StorageResult[Option[EvidenceBundle]]
}

/**
 * The artifact registry: one item per (bucket, key, content hash). Access pattern the key design
 * must support: given an object pointer, read whether that exact content is registered and which
 * run produced it. Items are immutable; a new version of a key is a new item.
 */
trait ArtifactRegistryStore extends OperationalStorePort[ArtifactRegistry] {
  final def table: OperationalTable = OperationalTable.ArtifactRegistry

  def byPointer(pointer: ObjectPointer): StorageResult[Option[ArtifactRegistry]]
}

/**
 * Query jobs (Phase 10): one item per job. Access pattern the key design must support: read and
 * update one job by its ID. Items are revisioned: the first write is `IfAbsent` at revision 1, and
 * every update is `IfRevisionMatches(previous.revision)` with a record that passes
 * [[scholarchain.core.model.QueryJob.transitionErrors]]. Disposable: the table may carry a
 * time-to-live.
 */
trait QueryJobStore extends OperationalStorePort[QueryJob] {
  final def table: OperationalTable = OperationalTable.QueryJob

  def byJobId(jobId: String): StorageResult[Option[QueryJob]]
}

/**
 * Idempotency records (Phase 10): one item per key hash. Access pattern: read one record by its key
 * hash in one point read. Items are immutable, so `IfAbsent` is the only write: an INSERTED outcome
 * claims the key, and a CONFLICT means another request holds it (read it and decide again,
 * [[scholarchain.core.model.IdempotencyRecord.decide]]). Every item expires through its
 * time-to-live field.
 */
trait IdempotencyStore extends OperationalStorePort[IdempotencyRecord] {
  final def table: OperationalTable = OperationalTable.Idempotency

  def byKeyHash(keyHash: String): StorageResult[Option[IdempotencyRecord]]
}

/**
 * The evidence index (Phase 10): one item per (evidence ID, bundle ID). Access patterns: list the
 * bundles that hold one evidence ID, bounded by `limit` ([[OperationalStorePort.MaxQueryLimit]]),
 * and read one (evidence ID, bundle ID) entry. Items are immutable (`IfAbsent` only) and
 * rebuildable from the bundles, so the table may carry a time-to-live. An entry is a pointer: the
 * evidence is read from the bundle through [[EvidenceBundleStore]].
 */
trait EvidenceIndexStore extends OperationalStorePort[EvidenceIndex] {
  final def table: OperationalTable = OperationalTable.EvidenceIndex

  def bundlesOf(evidenceId: String, limit: Int): StorageResult[Vector[EvidenceIndex]]

  def entry(evidenceId: String, bundleId: String): StorageResult[Option[EvidenceIndex]]
}
