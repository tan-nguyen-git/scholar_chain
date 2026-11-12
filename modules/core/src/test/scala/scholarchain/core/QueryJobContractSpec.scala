package scholarchain.core

import java.time.Instant
import java.util.UUID

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.core.ids.{IdKind, RunIds, StableIds}
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.core.validation.{ErrorCode, Validation, Validator}

/**
 * Module contract tests for the Phase 10 service records: query jobs (state machine, result
 * pointer, typed error), idempotency records (key hashing, request fingerprint, replay and conflict
 * semantics) and the evidence index (evidence ID to persisted bundle). Their wire format is tested
 * in [[WireFormatSpec]] through the golden files.
 */
class QueryJobContractSpec extends AnyFunSuite with Matchers {
  import Fixtures.*

  private def codesOf[A: Validator](a: A): Set[ErrorCode] =
    Validation.validate(a).fold(_.codes, _ => Set.empty)

  private def valid[A: Validator](a: A): Boolean = Validation.isValid(a)

  // ---- Job IDs -----------------------------------------------------------------------------------

  test("job IDs are random version 4 UUIDs with the job- prefix, distinct from query IDs") {
    val ids = Vector.fill(2000)(RunIds.newJobId())
    ids.distinct.size shouldBe ids.size
    ids.foreach { id =>
      IdKind.Job.isValid(id) shouldBe true
      IdKind.Query.isValid(id) shouldBe false
      UUID.fromString(id.drop(4)).version shouldBe 4
    }
    IdKind.Job.isValid(JobId) shouldBe true
    IdKind.Job.isValid(QueryId) shouldBe false
    IdKind.Job.isValid(JobId.toUpperCase) shouldBe false
    IdKind.Job.isValid("job-6ba7b810-9dad-11d1-80b4-00c04fd430c8") shouldBe false
    RunIds.jobIdFrom(UUID.fromString("6ba7b810-9dad-11d1-80b4-00c04fd430c8")).isLeft shouldBe true
    RunIds.jobIdFrom(UUID.fromString("3c9a1f0e-7b2d-4e5f-9a8b-1c2d3e4f5a6b")) shouldBe Right(JobId)
  }

  // ---- Idempotency key hashing ------------------------------------------------------------------

  private val RawKey = "7c1d5a2e-8f3b-4a6c-9d0e-1f2a3b4c5d6e"

  test("an idempotency key hash vector, computed independently from the documented formula") {
    // sha256 of "31:scholarchain/idempotency-key/v1" "12:SUBMIT_QUERY" "11:test-caller"
    // "36:<raw key>", computed with `shasum -a 256` outside this code
    IdempotencyKeyHash shouldBe
      "idk:6f07c65e5dd85b718b76c6d234816eb6f9d810581da10d397a41d8ac73d2a13b"
    IdKind.IdempotencyKey.isValid(IdempotencyKeyHash) shouldBe true
    IdKind.IdempotencyKey.isValid(StableIds.textHash(RawKey)) shouldBe false
  }

  test("a key hash is scoped by operation and caller, and never contains the raw key") {
    def h(op: String, caller: String, key: String) = StableIds.idempotencyKeyHash(op, caller, key)
    val base = h("SUBMIT_QUERY", "test-caller", RawKey)
    base shouldBe h("SUBMIT_QUERY", "test-caller", RawKey)
    h("SUBMIT_QUERY", "other-caller", RawKey) should not be base
    h("OTHER_OPERATION", "test-caller", RawKey) should not be base
    h("SUBMIT_QUERY", "test-caller", RawKey.reverse) should not be base
    base.toOption.get should not include RawKey
  }

  test("a malformed raw key, caller scope or operation is refused, and the key is not echoed") {
    def h(op: String, caller: String, key: String) = StableIds.idempotencyKeyHash(op, caller, key)
    for (bad <- Vector("short", "x" * 129, "has space-in-key", "line\nbreak-key", "", null))
      withClue(String.valueOf(bad)) {
        val r = h("SUBMIT_QUERY", "test-caller", bad)
        r.isLeft shouldBe true
        val message = r.left.toOption.getOrElse("")
        message.nonEmpty shouldBe true
        if (bad != null && bad.nonEmpty) message should not include bad else succeed
      }
    h("SUBMIT_QUERY", " ", RawKey).isLeft shouldBe true
    h("SUBMIT_QUERY", "a\u0000b", RawKey).isLeft shouldBe true
    h("SUBMIT_QUERY", "c" * 257, RawKey).isLeft shouldBe true
    h("submit_query", "test-caller", RawKey).isLeft shouldBe true
    h("SUBMIT_QUERY", "test-caller", "a" * 8).isRight shouldBe true
    h("SUBMIT_QUERY", "test-caller", "a" * 128).isRight shouldBe true
  }

  // ---- QueryJob ----------------------------------------------------------------------------------

  test("a job in each state is valid, and the table and family are declared") {
    Vector(queryJobAccepted, queryJobRunning, queryJob, queryJobFailed).foreach(j =>
      withClue(j.state.wire)(valid(j) shouldBe true)
    )
    QueryJob.table shouldBe OperationalTable.QueryJob
    QueryJob.family shouldBe SchemaFamily.QueryJobV
    queryJobAccepted.revision shouldBe 1L
    queryJobAccepted.updatedAt shouldBe queryJobAccepted.createdAt
    QueryJobState.values.filter(_.terminal).map(_.wire).toSet shouldBe Set("SUCCEEDED", "FAILED")
  }

  test("the shape of a job follows its state") {
    codesOf(queryJobAccepted.copy(stage = Some(AgentRole.QueryPlanner))) shouldBe
      Set(ErrorCode.Invariant)
    codesOf(queryJobRunning.copy(stage = None)) shouldBe Set(ErrorCode.Missing)
    codesOf(queryJobRunning.copy(result = Some(jobResult))) shouldBe Set(ErrorCode.Invariant)
    codesOf(queryJobRunning.copy(error = queryJobFailed.error)) shouldBe Set(ErrorCode.Invariant)
    codesOf(queryJob.copy(result = None)) shouldBe Set(ErrorCode.Missing)
    codesOf(queryJob.copy(error = queryJobFailed.error)) shouldBe Set(ErrorCode.Invariant)
    codesOf(queryJobFailed.copy(error = None)) shouldBe Set(ErrorCode.Missing)
    codesOf(queryJob.copy(completedAt = None)) shouldBe Set(ErrorCode.Invariant)
    codesOf(queryJobRunning.copy(completedAt = Some("2026-11-11T09:00:01Z"))) shouldBe
      Set(ErrorCode.Invariant)
  }

  test("a SUCCEEDED job may hold an abstention; a query that FAILED is a FAILED job") {
    val abstained = QueryJobResult(QueryOutcome.AbstainedIdentity, None, None, None, None)
    valid(queryJob.copy(result = Some(abstained))) shouldBe true
    val failedOutcome = abstained.copy(outcome = QueryOutcome.Failed, audit = Some(auditPointer))
    codesOf(queryJob.copy(result = Some(failedOutcome))) shouldBe Set(ErrorCode.Invariant)
    val workflowFailed = queryJobFailed.copy(
      result = Some(failedOutcome),
      error = Some(QueryJobError(QueryJobErrorCode.WorkflowFailed, "A workflow stage failed."))
    )
    valid(workflowFailed) shouldBe true
    codesOf(queryJobFailed.copy(result = Some(jobResult))) shouldBe Set(ErrorCode.Invariant)
  }

  test("a job's instants are ordered: created, updated, deadline and completion") {
    codesOf(queryJobRunning.copy(updatedAt = "2026-11-11T08:59:59Z")) shouldBe
      Set(ErrorCode.Invariant)
    codesOf(queryJobRunning.copy(deadlineAt = "2026-11-11T08:59:59Z")) shouldBe
      Set(ErrorCode.Invariant)
    codesOf(queryJob.copy(completedAt = Some("2026-11-11T09:00:04Z"))) shouldBe
      Set(ErrorCode.Invariant)
    codesOf(queryJob.copy(completedAt = Some("2026-11-11T08:00:00Z"))) shouldBe
      Set(ErrorCode.Invariant)
    codesOf(queryJob.copy(createdAt = "2026-11-11 09:00:00")) should contain(ErrorCode.Invariant)
    QueryJob
      .accepted(JobId, QueryId, "2026-11-11T09:00:00Z", "2026-11-11T08:00:00Z", None, queryProv)
      .isLeft shouldBe true
  }

  test("a job refuses malformed IDs, a zero revision or TTL, and missing provenance") {
    codesOf(queryJob.copy(jobId = QueryId)) shouldBe Set(ErrorCode.MalformedId)
    codesOf(queryJob.copy(queryId = JobId)) shouldBe Set(ErrorCode.MalformedId)
    codesOf(queryJob.copy(revision = 0L)) shouldBe Set(ErrorCode.NumericRange)
    codesOf(queryJob.copy(expiresAtEpochSeconds = Some(0L))) shouldBe Set(ErrorCode.NumericRange)
    valid(queryJob.copy(expiresAtEpochSeconds = None)) shouldBe true
    codesOf(queryJob.copy(provenance = null)) shouldBe Set(ErrorCode.Missing)
    codesOf(queryJob.copy(state = null)) should contain(ErrorCode.Missing)
    codesOf(queryJob.copy(schemaVersion = 2)) shouldBe Set(ErrorCode.UnsupportedSchemaVersion)
  }

  test("a result points at the canonical answer object and its hash, only when ANSWERED") {
    valid(jobResult) shouldBe true
    jobResult.answer.map(_.contentHash) shouldBe jobResult.answerHash
    codesOf(jobResult.copy(answer = None, answerHash = None)) shouldBe Set(ErrorCode.Missing)
    codesOf(jobResult.copy(answer = None)) shouldBe Set(ErrorCode.Invariant, ErrorCode.Missing)
    codesOf(
      jobResult.copy(answer = Some(answerPointer.copy(contentHash = StableIds.textHash("other"))))
    ) shouldBe Set(ErrorCode.IdMismatch)
    codesOf(jobResult.copy(evidenceBundleId = None)) shouldBe Set(ErrorCode.Missing)
    codesOf(jobResult.copy(outcome = QueryOutcome.AbstainedEvidence)) shouldBe
      Set(ErrorCode.Invariant)
    codesOf(jobResult.copy(audit = None)) shouldBe Set.empty
    codesOf(jobResult.copy(audit = Some(auditPointer.copy(objectKey = "a/../b")))) shouldBe
      Set(ErrorCode.MalformedId)
  }

  test("a job error is a closed code with a short, printable, operator-safe message") {
    QueryJobErrorCode.values.map(_.wire).toSet shouldBe
      Set("TIMED_OUT", "DOWNSTREAM_UNAVAILABLE", "WORKFLOW_FAILED", "INTERNAL_ERROR")
    QueryJobErrorCode.values.filter(_.retryable).map(_.wire).toSet shouldBe
      Set("TIMED_OUT", "DOWNSTREAM_UNAVAILABLE")
    val e = queryJobFailed.error.get
    valid(e) shouldBe true
    codesOf(e.copy(message = "see https://internal.example/trace")) shouldBe
      Set(ErrorCode.Invariant)
    codesOf(e.copy(message = "failed at neptune.internal.example:8182")) shouldBe
      Set(ErrorCode.Invariant)
    codesOf(e.copy(message = "line one\nline two")) shouldBe Set(ErrorCode.Invariant)
    codesOf(e.copy(message = "café closed")) shouldBe Set(ErrorCode.Invariant)
    codesOf(e.copy(message = "x" * 301)) shouldBe Set(ErrorCode.Invariant)
    valid(e.copy(message = "x" * 300)) shouldBe true
    codesOf(e.copy(message = " ")) shouldBe Set(ErrorCode.Blank)
    codesOf(e.copy(code = null)) shouldBe Set(ErrorCode.Missing)
  }

  test("job state moves: allowed transitions and what an update may change") {
    import QueryJobState.*
    Accepted.canMoveTo(Running) shouldBe true
    Accepted.canMoveTo(Succeeded) shouldBe true
    Accepted.canMoveTo(Failed) shouldBe true
    Accepted.canMoveTo(Accepted) shouldBe false
    Running.canMoveTo(Running) shouldBe true
    Running.canMoveTo(Accepted) shouldBe false
    QueryJobState.values
      .filter(_.terminal)
      .foreach(t => QueryJobState.values.foreach(n => t.canMoveTo(n) shouldBe false))
    QueryJob.transitionErrors(queryJobAccepted, queryJobRunning) shouldBe empty
    QueryJob.transitionErrors(queryJobRunning, queryJob) shouldBe empty
    QueryJob.transitionErrors(queryJobRunning, queryJobFailed) shouldBe empty
    QueryJob.transitionErrors(queryJob, queryJob.copy(revision = 4L)).map(_.code) shouldBe
      Vector(ErrorCode.Invariant)
    QueryJob.transitionErrors(queryJobAccepted, queryJob).map(_.code) shouldBe
      Vector(ErrorCode.Invariant)
    QueryJob
      .transitionErrors(queryJobAccepted, queryJobRunning.copy(jobId = RunIds.newJobId()))
      .map(_.code) shouldBe Vector(ErrorCode.IdMismatch)
    QueryJob
      .transitionErrors(queryJobAccepted, queryJobRunning.copy(deadlineAt = "2026-11-11T09:05:00Z"))
      .map(_.code) shouldBe Vector(ErrorCode.Invariant)
    QueryJob
      .transitionErrors(
        queryJobRunning,
        queryJobRunning.copy(updatedAt = "2026-11-11T09:00:00.5Z", revision = 3L)
      )
      .map(_.code) shouldBe Vector(ErrorCode.Invariant)
    QueryJob.transitionErrors(null, queryJob).map(_.code) shouldBe Vector(ErrorCode.Missing)
  }

  test("a non-terminal job past its deadline is overdue; a finished job never is") {
    val deadline = Instant.parse(queryJobRunning.deadlineAt)
    queryJobRunning.overdue(deadline) shouldBe false
    queryJobRunning.overdue(deadline.plusSeconds(1)) shouldBe true
    queryJobAccepted.overdue(deadline.plusSeconds(1)) shouldBe true
    queryJob.overdue(deadline.plusSeconds(3600)) shouldBe false
  }

  // ---- IdempotencyRecord ------------------------------------------------------------------------

  test("an idempotency record binds a key hash to a request fingerprint, a query and a job") {
    valid(idempotencyRecord) shouldBe true
    IdempotencyRecord.table shouldBe OperationalTable.Idempotency
    // computed with `shasum -a 256` over the canonical compact JSON, outside this code
    idempotencyRecord.requestFingerprint shouldBe
      "sha256:63a720a7cffa2ade07c83c5dd18aeaa14f3fb2ae17d7f72eadb909a4731a51d3"
    val json = Json.encode(idempotencyRecord).fold(e => fail(e.message), identity)
    json should not include RawKey
    json should not include SessionQuestion
  }

  test("the request fingerprint ignores key order and whitespace, not content") {
    val reordered = ujson.read(
      "{ \"constraints\" : { \"yearFrom\" : 2024 },\n \"question\": \"" + SessionQuestion + "\" }"
    )
    IdempotencyRecord.fingerprintOf(reordered) shouldBe IdempotencyRecord.fingerprintOf(requestBody)
    IdempotencyRecord.fingerprintOf(
      ujson.Obj("question" -> SessionQuestion, "constraints" -> ujson.Obj("yearFrom" -> 2023))
    ) should not be IdempotencyRecord.fingerprintOf(requestBody)
  }

  test("an idempotency record refuses malformed hashes and IDs and must expire after creation") {
    codesOf(idempotencyRecord.copy(keyHash = StableIds.textHash(RawKey))) shouldBe
      Set(ErrorCode.MalformedId)
    codesOf(idempotencyRecord.copy(keyHash = RawKey)) shouldBe Set(ErrorCode.MalformedId)
    codesOf(idempotencyRecord.copy(requestFingerprint = IdempotencyKeyHash)) shouldBe
      Set(ErrorCode.MalformedId)
    codesOf(idempotencyRecord.copy(jobId = QueryId)) shouldBe Set(ErrorCode.MalformedId)
    codesOf(idempotencyRecord.copy(operation = null)) shouldBe Set(ErrorCode.Missing)
    codesOf(idempotencyRecord.copy(expiresAtEpochSeconds = 1794387600L)) shouldBe
      Set(ErrorCode.Invariant)
    codesOf(idempotencyRecord.copy(expiresAtEpochSeconds = 0L)) shouldBe
      Set(ErrorCode.NumericRange, ErrorCode.Invariant)
    codesOf(idempotencyRecord.copy(provenance = null)) shouldBe Set(ErrorCode.Missing)
  }

  test("same key and fingerprint replays; another fingerprint conflicts; an expired key is spent") {
    val fp = idempotencyRecord.requestFingerprint
    val now = 1794390000L
    def decide(existing: Option[IdempotencyRecord], fingerprint: String, at: Long = now) =
      IdempotencyRecord.decide(
        existing,
        IdempotencyKeyHash,
        IdempotentOperation.SubmitQuery,
        fingerprint,
        at
      )
    decide(None, fp) shouldBe Right(IdempotencyDecision.New)
    decide(Some(idempotencyRecord), fp) shouldBe Right(
      IdempotencyDecision.Replay(idempotencyRecord)
    )
    decide(Some(idempotencyRecord), StableIds.textHash("{}")) shouldBe
      Right(IdempotencyDecision.Mismatch(idempotencyRecord))
    decide(Some(idempotencyRecord), fp, idempotencyRecord.expiresAtEpochSeconds) shouldBe
      Right(IdempotencyDecision.Expired(idempotencyRecord))
    decide(Some(idempotencyRecord), fp, idempotencyRecord.expiresAtEpochSeconds - 1L) shouldBe
      Right(IdempotencyDecision.Replay(idempotencyRecord))
    val foreign = idempotencyRecord.copy(keyHash = "idk:" + "c" * 64)
    decide(Some(foreign), fp).isLeft shouldBe true
  }

  // ---- EvidenceIndex -----------------------------------------------------------------------------

  test("an evidence index entry points from an evidence ID to a persisted bundle") {
    valid(evidenceIndexEntry) shouldBe true
    EvidenceIndex.table shouldBe OperationalTable.EvidenceIndex
    EvidenceIndex.againstBundle(evidenceIndexEntry, bundle) shouldBe empty
    val entries = ok(EvidenceIndex.entriesOf(bundle, "2026-11-11T09:00:03Z", None, queryProv))
    entries.map(_.evidenceId) shouldBe bundle.items.map(_.evidenceId)
    entries.map(_.evidenceType) shouldBe bundle.items.map(_.evidenceType)
    entries.map(_.bundleId).toSet shouldBe Set(bundle.bundleId)
    entries.foreach(e => EvidenceIndex.againstBundle(e, bundle) shouldBe empty)
    entries should contain(evidenceIndexEntry)
  }

  test("an entry that disagrees with its bundle is refused, never trusted") {
    EvidenceIndex
      .againstBundle(evidenceIndexEntry.copy(bundleId = "evb:" + "d" * 64), bundle)
      .map(_.code) shouldBe Vector(ErrorCode.IdMismatch)
    EvidenceIndex
      .againstBundle(evidenceIndexEntry.copy(evidenceType = EvidenceType.TextChunk), bundle)
      .map(_.code) shouldBe Vector(ErrorCode.Invariant)
    EvidenceIndex
      .againstBundle(evidenceIndexEntry.copy(evidenceId = AbsentEvidenceId), bundle)
      .map(_.code) shouldBe Vector(ErrorCode.Missing)
    EvidenceIndex
      .entriesOf(bundle.copy(bundleId = "evb:" + "d" * 64), "2026-11-11T09:00:03Z", None, queryProv)
      .isLeft shouldBe true
  }

  test("an evidence index entry refuses malformed IDs, a bad instant or TTL, no provenance") {
    codesOf(evidenceIndexEntry.copy(evidenceId = bundle.bundleId)) shouldBe
      Set(ErrorCode.MalformedId)
    codesOf(evidenceIndexEntry.copy(bundleId = pathEvidence.evidenceId)) shouldBe
      Set(ErrorCode.MalformedId)
    codesOf(evidenceIndexEntry.copy(queryId = JobId)) shouldBe Set(ErrorCode.MalformedId)
    codesOf(evidenceIndexEntry.copy(indexedAt = "yesterday")) shouldBe Set(ErrorCode.Invariant)
    codesOf(evidenceIndexEntry.copy(expiresAtEpochSeconds = Some(-1L))) shouldBe
      Set(ErrorCode.NumericRange)
    codesOf(evidenceIndexEntry.copy(evidenceType = null)) shouldBe Set(ErrorCode.Missing)
    codesOf(evidenceIndexEntry.copy(provenance = null)) shouldBe Set(ErrorCode.Missing)
  }

  test("the Phase 10 schema families exist at version 1") {
    Vector(QueryJob.family, IdempotencyRecord.family, EvidenceIndex.family).map(f =>
      (f.wire, f.current, f.supported)
    ) shouldBe Vector(
      ("QueryJob", 1, Set(1)),
      ("IdempotencyRecord", 1, Set(1)),
      ("EvidenceIndex", 1, Set(1))
    )
  }
}
