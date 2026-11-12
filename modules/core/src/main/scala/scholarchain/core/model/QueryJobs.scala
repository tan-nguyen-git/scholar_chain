package scholarchain.core.model

import java.time.Instant

import scholarchain.core.ids.{IdKind, StableIds}
import scholarchain.core.json.{Codecs, Json, WireEnum}
import scholarchain.core.json.Codecs.given
import scholarchain.core.validation.{ErrorCode, Validated, Validation, Validator}
import scholarchain.core.validation.Rules.*
import upickle.default.{ReadWriter, macroRW}
import upickle.implicits.allowUnknownKeys

import OperationalSupport.*
import RuntimeSupport.maxLength

// Phase 10 contracts of the REST services (human decisions 3, 4 and 5): the durable state of a query
// job, the idempotency record of a submitted request, and the evidence index that links an evidence
// ID to the persisted bundles that hold it. Each is the record of one operational table
// ([[OperationalTable.QueryJob]], [[OperationalTable.Idempotency]], [[OperationalTable.EvidenceIndex]])
// and is read and written only through its port in `scholarchain.core.ports`.
//
// WHAT THESE RECORDS DO NOT HOLD. No question text, answer text, claim text, model text, request
// header, raw idempotency key, token, credential, endpoint or stack trace. A job points at the
// persisted answer and audit objects by pointer and hash; an error carries a fixed code and a short
// operator-safe message. The HTTP error model (status codes, trace IDs in error bodies) belongs to
// the services module, which is the only module that speaks HTTP.

/**
 * Lifecycle of one query job.
 *
 * Allowed moves ([[QueryJobState.canMoveTo]]): ACCEPTED to RUNNING, SUCCEEDED or FAILED; RUNNING to
 * RUNNING (a later stage), SUCCEEDED or FAILED; nothing out of a terminal state.
 *
 * SUCCEEDED means the workflow ran to its end and recorded a result, WHATEVER the query outcome: an
 * abstention (ABSTAINED_IDENTITY, ABSTAINED_EVIDENCE) and a rejected plan are successful jobs whose
 * result says the query was not answered. FAILED means the job could not record such a result: it
 * timed out, a dependency failed, or a workflow stage failed (query outcome FAILED).
 */
enum QueryJobState(val wire: String, val terminal: Boolean) extends WireEnum {
  case Accepted extends QueryJobState("ACCEPTED", false)
  case Running extends QueryJobState("RUNNING", false)
  case Succeeded extends QueryJobState("SUCCEEDED", true)
  case Failed extends QueryJobState("FAILED", true)

  def canMoveTo(next: QueryJobState): Boolean = this match {
    case QueryJobState.Accepted => next != null && next != QueryJobState.Accepted
    case QueryJobState.Running => next != null && (next == QueryJobState.Running || next.terminal)
    case _ => false
  }
}

object QueryJobState {
  given ReadWriter[QueryJobState] = Codecs.wireEnum("QueryJobState", values)
}

/**
 * Why a job FAILED. A closed set: the services module maps each code to an HTTP status; no code
 * carries an exception class, a stack trace or a downstream message.
 *
 * @param retryable
 *   true when resubmitting the same request may succeed (with a NEW idempotency key, because the
 *   old key replays this failed job)
 */
enum QueryJobErrorCode(val wire: String, val retryable: Boolean, val description: String)
    extends WireEnum {
  case TimedOut
      extends QueryJobErrorCode(
        "TIMED_OUT",
        true,
        "The job passed its deadline before a result was recorded"
      )
  case DownstreamUnavailable
      extends QueryJobErrorCode(
        "DOWNSTREAM_UNAVAILABLE",
        true,
        "A store or model the workflow depends on failed, or its circuit is open"
      )
  case WorkflowFailed
      extends QueryJobErrorCode(
        "WORKFLOW_FAILED",
        false,
        "A workflow stage failed; the query audit, when present, records the outcome"
      )
  case InternalError
      extends QueryJobErrorCode(
        "INTERNAL_ERROR",
        false,
        "An unexpected error; details are kept in the operator log only"
      )
}

object QueryJobErrorCode {
  given ReadWriter[QueryJobErrorCode] = Codecs.wireEnum("QueryJobErrorCode", values)
}

/**
 * The typed error of a FAILED job.
 *
 * @param message
 *   a short, fixed, operator-safe sentence: printable ASCII only, at most
 *   [[QueryJobError.MaxChars]] characters, and no URL, endpoint, ARN, host with a port, user
 *   information or access-material field name ([[SafeText]]). It is written by code, never copied
 *   from an exception or a downstream response, so it can be returned to a client as is.
 */
@allowUnknownKeys(false)
final case class QueryJobError(code: QueryJobErrorCode, message: String)

object QueryJobError {
  val MaxChars = 300

  given Validator[QueryJobError] = Validator.instance { e =>
    present(e.code, "code") ++
      SafeText.safeMessage(e.message, "message") ++
      maxLength(e.message, MaxChars, "message") ++
      check(
        e.message == null || e.message.forall(c => c >= ' ' && c <= '~'),
        "message",
        ErrorCode.Invariant,
        "must be printable ASCII without control characters"
      )
  }
  given ReadWriter[QueryJobError] = Codecs.validated(macroRW[QueryJobError])
}

/**
 * The result pointer of a finished job: the query outcome and where its persisted records are. The
 * answer itself is NOT inlined (a job item stays small and an answer is an object): `answer` points
 * at the canonical compact JSON of the [[AnswerResponse]] ([[scholarchain.core.json.Json.encode]]),
 * so its content hash equals the audit's answer hash ([[QueryAudit.answerHashOf]]), and a reader
 * can check the object it loads against both.
 *
 * @param evidenceBundleId
 *   the persisted bundle of the query, when one was built; required when ANSWERED
 * @param answerHash
 *   `QueryAudit.answerHashOf(answer)`; present exactly when `answer` is, and only when ANSWERED
 * @param answer
 *   pointer to the persisted answer object; required when ANSWERED, absent otherwise
 * @param audit
 *   pointer to the persisted [[QueryAudit]] object; absent when no audit store was configured or
 *   the audit write failed (the workflow's `AuditWrite.auditPersisted` is false)
 */
@allowUnknownKeys(false)
final case class QueryJobResult(
    outcome: QueryOutcome,
    evidenceBundleId: Option[String],
    answerHash: Option[String],
    answer: Option[ObjectPointer],
    audit: Option[ObjectPointer]
)

object QueryJobResult {

  given Validator[QueryJobResult] = Validator.instance { r =>
    val hash = Option(r.answerHash).flatten
    val answer = Option(r.answer).flatten
    present(r.outcome, "outcome") ++
      optId(r.evidenceBundleId, IdKind.Bundle, "evidenceBundleId") ++
      optId(r.answerHash, IdKind.ContentHash, "answerHash") ++
      optNested(r.answer, "answer") ++
      optNested(r.audit, "audit") ++
      check(
        hash.isDefined == answer.isDefined,
        "answer",
        ErrorCode.Invariant,
        "an answer pointer and an answer hash are present together"
      ) ++
      check(
        (hash, answer) match {
          case (Some(h), Some(p)) => p.contentHash == h
          case _ => true
        },
        "answer.contentHash",
        ErrorCode.IdMismatch,
        "must equal answerHash: the answer object is the canonical JSON of the answer"
      ) ++
      (if (r.outcome == QueryOutcome.Answered)
         check(
           answer.isDefined && Option(r.evidenceBundleId).flatten.isDefined,
           "answer",
           ErrorCode.Missing,
           "an ANSWERED result points at its answer and its evidence bundle"
         )
       else
         check(
           r.outcome == null || answer.isEmpty,
           "answer",
           ErrorCode.Invariant,
           s"a ${Option(r.outcome).fold("?")(_.wire)} query has no answer"
         ))
  }
  given ReadWriter[QueryJobResult] = Codecs.validated(macroRW[QueryJobResult])
}

/**
 * The durable state of one query job (human decision 3). Every accepted `POST /v1/query` creates
 * one job, whether it is answered synchronously within the configured budget or returned as `202`
 * with the job reference (human decision 5), so a replayed request always finds its job.
 *
 * A job record is STATE, NOT A QUEUE: it does not hold the request, and a job whose worker is lost
 * stays non-terminal until it is [[QueryJob.overdue]]; a reader reports an overdue job as timed
 * out, and its writer records FAILED with TIMED_OUT.
 *
 * The key must be derived from `jobId`. Items are updated in place, so the record carries a
 * `revision` and every update is a put-if-revision-matches write ([[QueryJob.transitionErrors]]
 * states what an update may change). Jobs are disposable, so the table may carry a time-to-live.
 *
 * Shape rules by state:
 *   - ACCEPTED: no stage, no result, no error, no completion time;
 *   - RUNNING: the current stage, no result, no error, no completion time;
 *   - SUCCEEDED: a result whose outcome is not FAILED, no error, a completion time;
 *   - FAILED: an error, a completion time, and a result only when the workflow recorded one, whose
 *     outcome is then FAILED.
 *
 * @param stage
 *   the workflow stage running (RUNNING) or last reached (terminal), as an [[AgentRole]]
 * @param deadlineAt
 *   the instant after which a non-terminal job is overdue; not before `createdAt`
 * @param completedAt
 *   present exactly when the state is terminal; between `createdAt` and `updatedAt`
 * @param expiresAtEpochSeconds
 *   the time-to-live stamp; `None` means the item does not expire
 * @param provenance
 *   names the query (source `SCHOLARCHAIN_QUERY`) and the services run that wrote the item
 */
@allowUnknownKeys(false)
final case class QueryJob(
    schemaVersion: Int,
    jobId: String,
    queryId: String,
    state: QueryJobState,
    stage: Option[AgentRole],
    createdAt: String,
    updatedAt: String,
    deadlineAt: String,
    completedAt: Option[String],
    result: Option[QueryJobResult],
    error: Option[QueryJobError],
    expiresAtEpochSeconds: Option[Long],
    revision: Long,
    provenance: Provenance
) {

  /** True when the job is not terminal and `now` is after its deadline. */
  def overdue(now: Instant): Boolean =
    state != null && !state.terminal && isUtcInstant(deadlineAt) &&
      now.isAfter(Instant.parse(deadlineAt))
}

object QueryJob {
  val family: SchemaFamily = SchemaFamily.QueryJobV
  val table: OperationalTable = OperationalTable.QueryJob

  private def notBefore(later: String, earlier: String, path: String, what: String): Errors =
    if (isUtcInstant(later) && isUtcInstant(earlier))
      check(
        !Instant.parse(later).isBefore(Instant.parse(earlier)),
        path,
        ErrorCode.Invariant,
        s"must not be before $what"
      )
    else ok

  given Validator[QueryJob] = Validator.instance { j =>
    val stage = Option(j.stage).flatten
    val completed = Option(j.completedAt).flatten
    val result = Option(j.result).flatten
    val error = Option(j.error).flatten
    val state = j.state
    schemaVersion(j.schemaVersion, family) ++
      id(j.jobId, IdKind.Job, "jobId") ++
      id(j.queryId, IdKind.Query, "queryId") ++
      present(state, "state") ++
      present(j.stage, "stage") ++
      utcInstant(j.createdAt, "createdAt") ++
      utcInstant(j.updatedAt, "updatedAt") ++
      utcInstant(j.deadlineAt, "deadlineAt") ++
      optUtcInstant(j.completedAt, "completedAt") ++
      notBefore(j.updatedAt, j.createdAt, "updatedAt", "createdAt") ++
      notBefore(j.deadlineAt, j.createdAt, "deadlineAt", "createdAt") ++
      completed.toVector.flatMap(c =>
        notBefore(c, j.createdAt, "completedAt", "createdAt") ++
          notBefore(j.updatedAt, c, "completedAt", "updatedAt: completedAt must not be after it")
      ) ++
      optNested(j.result, "result") ++
      optNested(j.error, "error") ++
      (if (state == null) ok
       else
         check(
           state.terminal == completed.isDefined,
           "completedAt",
           ErrorCode.Invariant,
           s"${state.wire} ${if (state.terminal) "requires" else "must not have"} completedAt"
         ) ++
           (state match {
             case QueryJobState.Accepted =>
               check(stage.isEmpty, "stage", ErrorCode.Invariant, "an ACCEPTED job has no stage")
             case QueryJobState.Running =>
               check(stage.isDefined, "stage", ErrorCode.Missing, "a RUNNING job names its stage")
             case _ => ok
           }) ++
           (state match {
             case QueryJobState.Accepted | QueryJobState.Running =>
               check(
                 result.isEmpty && error.isEmpty,
                 "result",
                 ErrorCode.Invariant,
                 s"a ${state.wire} job has no result and no error yet"
               )
             case QueryJobState.Succeeded =>
               check(
                 result.isDefined,
                 "result",
                 ErrorCode.Missing,
                 "a SUCCEEDED job has a result"
               ) ++
                 check(
                   error.isEmpty,
                   "error",
                   ErrorCode.Invariant,
                   "a SUCCEEDED job has no error"
                 ) ++
                 check(
                   result.forall(_.outcome != QueryOutcome.Failed),
                   "result.outcome",
                   ErrorCode.Invariant,
                   "a query whose outcome is FAILED is a FAILED job"
                 )
             case QueryJobState.Failed =>
               check(error.isDefined, "error", ErrorCode.Missing, "a FAILED job has an error") ++
                 check(
                   result.forall(_.outcome == QueryOutcome.Failed),
                   "result.outcome",
                   ErrorCode.Invariant,
                   "the result of a FAILED job, when recorded, has outcome FAILED"
                 )
           })) ++
      ttl(j.expiresAtEpochSeconds, "expiresAtEpochSeconds") ++
      revision(j.revision, "revision") ++
      nested(j.provenance, "provenance")
  }
  given ReadWriter[QueryJob] = Codecs.validated(macroRW[QueryJob])

  /** A new job in ACCEPTED, at revision 1, updated when created. */
  def accepted(
      jobId: String,
      queryId: String,
      createdAt: String,
      deadlineAt: String,
      expiresAtEpochSeconds: Option[Long],
      provenance: Provenance
  ): Validated[QueryJob] =
    Validation.validate(
      QueryJob(
        family.current,
        jobId,
        queryId,
        QueryJobState.Accepted,
        None,
        createdAt,
        createdAt,
        deadlineAt,
        None,
        None,
        None,
        expiresAtEpochSeconds,
        1L,
        provenance
      )
    )

  /**
   * What an update of `previous` to `next` may change. Identity and creation are fixed (`jobId`,
   * `queryId`, `createdAt`, `deadlineAt`); the revision rises by exactly one, matching the
   * put-if-revision-matches write; the state moves only as [[QueryJobState.canMoveTo]] allows; and
   * `updatedAt` never goes back. Both records must be valid on their own as well.
   */
  def transitionErrors(previous: QueryJob, next: QueryJob): Errors =
    if (previous == null || next == null)
      Vector(scholarchain.core.validation.ValidationError("$", ErrorCode.Missing, "is required"))
    else
      check(
        previous.jobId == next.jobId && previous.queryId == next.queryId,
        "jobId",
        ErrorCode.IdMismatch,
        "an update keeps the job and query IDs"
      ) ++
        check(
          previous.createdAt == next.createdAt && previous.deadlineAt == next.deadlineAt,
          "createdAt",
          ErrorCode.Invariant,
          "an update keeps createdAt and deadlineAt"
        ) ++
        check(
          next.revision == previous.revision + 1L,
          "revision",
          ErrorCode.Invariant,
          s"an update of revision ${previous.revision} writes revision ${previous.revision + 1L}"
        ) ++
        check(
          previous.state != null && previous.state.canMoveTo(next.state),
          "state",
          ErrorCode.Invariant,
          s"a job cannot move from ${Option(previous.state).fold("?")(_.wire)} to " +
            Option(next.state).fold("?")(_.wire)
        ) ++
        notBefore(next.updatedAt, previous.updatedAt, "updatedAt", "the previous updatedAt")
}

/** The operations whose requests carry an `Idempotency-Key`. */
enum IdempotentOperation(val wire: String, val description: String) extends WireEnum {
  case SubmitQuery extends IdempotentOperation("SUBMIT_QUERY", "POST /v1/query")
}

object IdempotentOperation {
  given ReadWriter[IdempotentOperation] = Codecs.wireEnum("IdempotentOperation", values)
}

/**
 * What a stored idempotency record means for an incoming request ([[IdempotencyRecord.decide]]).
 * In-memory only; never stored.
 */
enum IdempotencyDecision {

  /** No record: the request is new. Create the query, the job and this record (put-if-absent). */
  case New

  /** Same key, same operation, same request fingerprint: return the result of `record.jobId`. */
  case Replay(record: IdempotencyRecord)

  /**
   * Same key with a different request or operation: a conflict. The request is refused and the
   * stored record is not changed; nothing of the stored request is revealed.
   */
  case Mismatch(record: IdempotencyRecord)

  /**
   * The record has passed its time-to-live but is still stored (a time-to-live removes items
   * lazily). The key is spent: the request is refused as a conflict and the client must use a new
   * key. The record is never overwritten.
   */
  case Expired(record: IdempotencyRecord)
}

/**
 * The idempotency record of one submitted request (human decision 3). It binds one key, scoped to
 * one operation and one caller, to the request it first arrived with and to the query and job that
 * request produced.
 *
 * SEMANTICS ([[IdempotencyRecord.decide]]):
 *   - same key and same request fingerprint: the SAME result (the same query and job);
 *   - same key and a different fingerprint (or operation): a conflict, never a second query;
 *   - a key whose record expired but is still stored: a conflict (the key is spent).
 *
 * RACE. Two requests with one new key both see `New`; both try to put their record with
 * put-if-absent. Exactly one is INSERTED. The other gets CONFLICT from the store (its record holds
 * different query and job IDs), reads the stored record, and decides again: a Replay of the
 * winner's job when the fingerprints match, a Mismatch otherwise. The loser must not start its
 * workflow before its own put was INSERTED.
 *
 * The record holds NO raw key (only `keyHash`, [[StableIds.idempotencyKeyHash]]), no request body
 * (only its fingerprint) and no status: the state of the work is the job's, so the two can never
 * disagree. Items are immutable (put-if-absent is the only write) and must expire, so
 * `expiresAtEpochSeconds` is required. The key must be derived from `keyHash`.
 *
 * @param requestFingerprint
 *   [[IdempotencyRecord.fingerprintOf]] the canonical request (body fields only, no header)
 * @param expiresAtEpochSeconds
 *   the time-to-live stamp; required, and after `createdAt`
 */
@allowUnknownKeys(false)
final case class IdempotencyRecord(
    schemaVersion: Int,
    keyHash: String,
    operation: IdempotentOperation,
    requestFingerprint: String,
    queryId: String,
    jobId: String,
    createdAt: String,
    expiresAtEpochSeconds: Long,
    provenance: Provenance
)

object IdempotencyRecord {
  val family: SchemaFamily = SchemaFamily.IdempotencyRecordV
  val table: OperationalTable = OperationalTable.Idempotency

  given Validator[IdempotencyRecord] = Validator.instance { r =>
    schemaVersion(r.schemaVersion, family) ++
      id(r.keyHash, IdKind.IdempotencyKey, "keyHash") ++
      present(r.operation, "operation") ++
      id(r.requestFingerprint, IdKind.ContentHash, "requestFingerprint") ++
      id(r.queryId, IdKind.Query, "queryId") ++
      id(r.jobId, IdKind.Job, "jobId") ++
      utcInstant(r.createdAt, "createdAt") ++
      positive(r.expiresAtEpochSeconds, "expiresAtEpochSeconds") ++
      (if (isUtcInstant(r.createdAt))
         check(
           r.expiresAtEpochSeconds > Instant.parse(r.createdAt).getEpochSecond,
           "expiresAtEpochSeconds",
           ErrorCode.Invariant,
           "must be after createdAt"
         )
       else ok) ++
      nested(r.provenance, "provenance")
  }
  given ReadWriter[IdempotencyRecord] = Codecs.validated(macroRW[IdempotencyRecord])

  /**
   * The fingerprint of a request: `StableIds.textHash` of its canonical compact JSON (keys sorted
   * by unsigned UTF-8 order at every level, [[Json.canonicalize]]), so key order and whitespace do
   * not change it. The caller passes the parsed request body only.
   */
  def fingerprintOf(request: ujson.Value): String =
    StableIds.textHash(ujson.write(Json.canonicalize(request)))

  /**
   * Decides what a stored record means for a request with this key hash, operation and fingerprint,
   * at `nowEpochSeconds`. A stored record under another key hash is a store defect and is refused,
   * never treated as new.
   */
  def decide(
      existing: Option[IdempotencyRecord],
      keyHash: String,
      operation: IdempotentOperation,
      fingerprint: String,
      nowEpochSeconds: Long
  ): Either[String, IdempotencyDecision] =
    existing match {
      case None => Right(IdempotencyDecision.New)
      case Some(r) if r == null || r.keyHash != keyHash =>
        Left("the stored idempotency record belongs to another key")
      case Some(r) if r.expiresAtEpochSeconds <= nowEpochSeconds =>
        Right(IdempotencyDecision.Expired(r))
      case Some(r) if r.operation != operation || r.requestFingerprint != fingerprint =>
        Right(IdempotencyDecision.Mismatch(r))
      case Some(r) => Right(IdempotencyDecision.Replay(r))
    }
}

/**
 * One link from an evidence ID to a persisted bundle that holds it (human decision 4), so that
 * `GET /v1/evidence/{evidenceId}` can load the bundle ([[EvidenceBundle]], through the bundle
 * store) and return the item from it.
 *
 * WHY A TABLE, NOT A FIELD. An evidence ID is content derived
 * ([[scholarchain.core.ids.StableIds.evidenceId]]) and names no query, so one item may occur in
 * many bundles; a bundle ID is a hash over its item IDs, so neither can be derived from the other.
 * A field on [[EvidenceItem]] would change its ID formula, its golden and every stored bundle, and
 * a single bundle ID per evidence ID could not hold the many-to-many link. The index is a separate,
 * additive table: [[EvidenceItem]] and [[EvidenceBundle]] are unchanged on the wire.
 *
 * ORDER. The bundle is written first, then its entries ([[EvidenceIndex.entriesOf]]). An entry is a
 * pointer, never the evidence: a reader loads the bundle and checks the entry against it
 * ([[EvidenceIndex.againstBundle]]); an entry whose bundle is absent is missing evidence, never
 * reconstructed. Entries are immutable (put-if-absent) and rebuildable from the bundles, so the
 * table may carry a time-to-live. The key must be derived from `evidenceId` and `bundleId`.
 *
 * @param queryId
 *   the query of the bundle, so a reader can prefer the bundle of a given query
 * @param evidenceType
 *   the item's type, as the bundle holds it
 * @param expiresAtEpochSeconds
 *   the time-to-live stamp; `None` means the entry does not expire
 */
@allowUnknownKeys(false)
final case class EvidenceIndex(
    schemaVersion: Int,
    evidenceId: String,
    bundleId: String,
    queryId: String,
    evidenceType: EvidenceType,
    indexedAt: String,
    expiresAtEpochSeconds: Option[Long],
    provenance: Provenance
)

object EvidenceIndex {
  val family: SchemaFamily = SchemaFamily.EvidenceIndexV
  val table: OperationalTable = OperationalTable.EvidenceIndex

  given Validator[EvidenceIndex] = Validator.instance { e =>
    schemaVersion(e.schemaVersion, family) ++
      id(e.evidenceId, IdKind.Evidence, "evidenceId") ++
      id(e.bundleId, IdKind.Bundle, "bundleId") ++
      id(e.queryId, IdKind.Query, "queryId") ++
      present(e.evidenceType, "evidenceType") ++
      utcInstant(e.indexedAt, "indexedAt") ++
      ttl(e.expiresAtEpochSeconds, "expiresAtEpochSeconds") ++
      nested(e.provenance, "provenance")
  }
  given ReadWriter[EvidenceIndex] = Codecs.validated(macroRW[EvidenceIndex])

  /** One entry per item of a (valid) bundle, in bundle order. */
  def entriesOf(
      bundle: EvidenceBundle,
      indexedAt: String,
      expiresAtEpochSeconds: Option[Long],
      provenance: Provenance
  ): Validated[Vector[EvidenceIndex]] =
    Validation.validate(bundle).flatMap { b =>
      b.items
        .map(i =>
          Validation.validate(
            EvidenceIndex(
              family.current,
              i.evidenceId,
              b.bundleId,
              b.queryId,
              i.evidenceType,
              indexedAt,
              expiresAtEpochSeconds,
              provenance
            )
          )
        )
        .foldLeft[Validated[Vector[EvidenceIndex]]](Right(Vector.empty)) {
          case (Left(e), _) => Left(e)
          case (Right(acc), r) => r.map(acc :+ _)
        }
    }

  /**
   * Checks an entry against the bundle it points at: the same bundle and query, and the bundle
   * holds the evidence ID with the entry's type.
   */
  def againstBundle(entry: EvidenceIndex, bundle: EvidenceBundle): Errors =
    check(
      entry.bundleId == bundle.bundleId && entry.queryId == bundle.queryId,
      "bundleId",
      ErrorCode.IdMismatch,
      "the entry must name this bundle and its query"
    ) ++
      (Option(bundle.items).getOrElse(Vector.empty).find(_.evidenceId == entry.evidenceId) match {
        case None =>
          Vector(
            scholarchain.core.validation
              .ValidationError("evidenceId", ErrorCode.Missing, "the bundle does not hold it")
          )
        case Some(i) =>
          check(
            i.evidenceType == entry.evidenceType,
            "evidenceType",
            ErrorCode.Invariant,
            s"the bundle holds it as ${i.evidenceType.wire}"
          )
      })
}
