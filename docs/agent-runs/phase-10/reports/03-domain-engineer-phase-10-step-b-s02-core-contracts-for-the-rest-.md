# Report 03: domain-engineer

Source: final SubagentHandback report of a subagent run, verbatim from the subagent transcript, assembled by the orchestrator (2026-11-11). Model output, not a human statement. Handback 1 of 1 from this run.

Work order (first line of the brief): Phase 10, step b (S02 core contracts for the REST services). Read CLAUDE.md, docs/agents.m

Timestamp (UTC): 2026-11-11T20:36:19.422Z

---

STATUS: COMPLETE
OWNER: domain-engineer
WORK ORDER: Phase 10, step b (S02): core contracts for the REST services. Covers the QueryJob record and port, the IdempotencyRecord and port, the evidence-id to bundle index, closing L3/N1 (human decision 6), and config keys. Only modules/core/** was edited.

The core contracts for the REST services are in place and `sbt core/test` passes: 1228 tests, 0 failed. Two of the changes are breaking: VerificationReport and QueryAudit move to schema version 2, and the configuration moves to version 3. Neither rag nor storage compiles against the new contracts until their owners update the call sites listed under RISKS. I did not edit those modules.

FILES CREATED:
- /Users/roserobot456/Projects/scholar_chain/modules/core/src/main/scala/scholarchain/core/model/QueryJobs.scala
  - Records: QueryJobState, QueryJobErrorCode, QueryJobError, QueryJobResult, QueryJob, IdempotentOperation, IdempotencyDecision, IdempotencyRecord, EvidenceIndex.
- /Users/roserobot456/Projects/scholar_chain/modules/core/src/test/scala/scholarchain/core/QueryJobContractSpec.scala
- New goldens in /Users/roserobot456/Projects/scholar_chain/modules/core/src/test/resources/golden/v1/: QueryJob.json, QueryJob-failed.json, IdempotencyRecord.json, EvidenceIndex.json
- New goldens in /Users/roserobot456/Projects/scholar_chain/modules/core/src/test/resources/golden/v2/: VerificationReport.json, QueryAudit.json
  - The v1 goldens of these two families are kept unchanged, and a test proves they are now refused.
- Launch script: /Users/roserobot456/Projects/scholar_chain/target/phase10-logs/run-core-test.sh. Logs: target/phase10-logs/core-run1.log (first run) and target/phase10-logs/core.log (final run).

FILES MODIFIED (all under /Users/roserobot456/Projects/scholar_chain/modules/core/src/):
- main: config/ScholarChainConfig.scala, ids/StableIds.scala, model/Enums.scala, model/Operational.scala, model/RuntimeAgents.scala, ports/OperationalStorePort.scala
- test resources: config/scholarchain-test.conf, config/scholarchain-partial.conf, config/scholarchain-unknown-key.conf
- tests: ConfigSpec.scala, Fixtures.scala, OperationalContractSpec.scala, RuntimeAgentContractSpec.scala, TestSupport.scala, WireFormatSpec.scala

COMMANDS RUN:
1. `ps -axo pid,command | grep "[j]ava.*sbt"` before each sbt run. It printed nothing (exit 1) both times.
2. Run 1, launched with nohup: `sbt --batch "core/test"`. Log moved afterwards to target/phase10-logs/core-run1.log.
   ```
   [info] Suites: completed 15, aborted 0
   [info] Tests: succeeded 1228, failed 0, canceled 0, ignored 0, pending 0
   [info] All tests passed.
   EXIT=0
   ```
   - It showed one compiler warning in my new test (QueryJobContractSpec.scala:74, a discarded Assertion). I fixed it.
3. Run 2, launched with nohup: `sbt --batch "core/scalafmtCheck" "core/Test/scalafmtCheck" "core/test"`, logged to target/phase10-logs/core.log.
   ```
   [info] scalafmt: Checking 7 Scala sources (.../modules/core)...
   [success] Total time: 2 s
   [info] scalafmt: Checking 7 Scala sources (.../modules/core)...
   [success] Total time: 0 s
   [info] Suites: completed 15, aborted 0
   [info] Tests: succeeded 1228, failed 0, canceled 0, ignored 0, pending 0
   [info] All tests passed.
   EXIT=0
   ```
   - `grep -c "isn't formatted properly"` gives 0. There are 0 `[warn]` and 0 `[error]` lines.
4. Hash values pinned in tests were computed with `shasum -a 256` in the scratchpad, outside the code:
   - Config digest: `sha256:9129177343c3...ea2ac`. The same method reproduces the old pinned v2 digest `b9315a9d...`, so the method is checked.
   - Idempotency key hash: `idk:6f07c65e...a13b`.
   - Request fingerprint: `sha256:63a720a7...51d3`.
   - Model-text hash: `be8b6df5...`. It also reproduces the existing claim hashes `d134799b...` and `1da8a08e...`.
   - Epochs came from `date -u -j -f`: 2026-11-11T09:00:00Z is 1794387600 and 2026-11-12T09:00:00Z is 1794474000.
5. `git status --short` and `git diff --stat -- modules/core`: 15 files changed, 1180 insertions, 111 deletions, plus the new files above.

No full `sbt check` was run, and the marker was not written.

TEST RESULTS: `core/test` passes with 1228 succeeded, 0 failed, EXIT=0 (observed, run 2). New and changed tests cover:
- The job state machine, transitions, deadline/overdue, result pointer, and typed error safety.
- Key hashing and scoping; the raw key is never stored or echoed.
- Fingerprint canonicalization; New, Replay, Mismatch and Expired decisions.
- Evidence index against its bundle.
- The L3 permitted-action table, the VERIFIED-shown-in-part-is-WEAKENED case, and the N1 separate hashes.
- Shown-field presence rules, dense answer ordinals, `againstAnswer` for both the report and the audit, and the audit tally against counts.
- Config v3 keys, ranges and digest.
- Wire goldens, and the refusal of the old v1 goldens.

VALIDATION RESULTS:

Schema-version decision (explicit):
- **VerificationReport: 1 → 2, supported {2}. BREAKING, a version bump.**
  - ClaimVerification gains two required fields: `shownTextHash: Option[String]` and `shownOrdinal: Option[Int]`. The meaning of `action` changes to the action actually shown.
  - The wire rules (all keys required, unknown keys rejected) make any new field a bump.
  - v1 is not kept readable because no v1 report was ever persisted. Only `statusCounts` reach the audit (AuditStage.scala:237, by grep).
- **QueryAudit: 1 → 2, supported {2}. BREAKING, a version bump.**
  - New required field `claims: Vector[ClaimAuditEntry]`, holding per claim: claimId, ordinal, status, action, claimTextHash (model text), shownTextHash, shownOrdinal. Hashes only, no text, no check details.
  - This is what makes WEAKENED and the rendered-text hash persisted (L3, N1, and the claim part of N2).
  - v1 audits exist only in local test runs (ASSUMPTION, no deployed store).
- **New families at version 1:** QueryJob, IdempotencyRecord, EvidenceIndex.
- **Config: 2 → 3, supported {3}. BREAKING**, following the Phase 7 precedent. Six required keys are added:
  - `dynamodb.queryJobTable`, `dynamodb.idempotencyTable`, `dynamodb.evidenceIndexTable`
  - `operations.jobDeadlineMs` (must be at least synchronousDeadlineMs)
  - `operations.queryJobTtlSeconds`
  - `operations.idempotencyTtlSeconds` (must be at most the job TTL, so a replay finds its job)
  - `operations.synchronousDeadlineMs` already exists and is the decision 5 time budget.
- **Additive, no wire change:** IdKind.Job (`job-` plus a v4 UUID, from `RunIds.newJobId` and `jobIdFrom`); IdKind.IdempotencyKey (`idk:` plus H(tag, operation, callerScope, rawKey), from `StableIds.idempotencyKeyHash`); three new OperationalTable cases; three new port traits.
- **Unchanged on the wire:** EvidenceItem, EvidenceBundle, AnswerClaim, AnswerResponse, so the answer hash is unaffected.

The new validator rule, `ClaimVerification.permittedActions`:

| Status | Permitted actions |
|---|---|
| VERIFIED | KEPT (shown whole), WEAKENED (only a whole-sentence prefix fits), REMOVED (no sentence fits). Never LABELLED. |
| PARTIALLY_SUPPORTED | WEAKENED, LABELLED, REMOVED (unchanged) |
| UNSUPPORTED, CONTRADICTED, NOT_CHECKED | LABELLED, REMOVED (unchanged) |

- KEPT stays reserved to VERIFIED.
- `shownTextHash` and `shownOrdinal` are present exactly when the action is not REMOVED.
- The shown ordinals are exactly 0..k-1 in draft order. This is checked on both the report and the audit.
- `claimTextHash` now has an accurate doc: it is the hash of the model's draft text, never shown (this fixes the stale doc in N1).
- The audit's per-status tally of `claims` must equal `verificationCounts`; `claims` is empty when no verifier ran; an ANSWERED audit shows at least one claim.
- New helpers: `VerificationReport.againstAnswer`, `QueryAudit.againstAnswer`, `ClaimAuditEntry.of` and `ClaimAuditEntry.fromReport`.

Design decisions:
1. **QueryJob** (table QUERY_JOB, key jobId, revisioned, TTL allowed).
   - States: ACCEPTED, RUNNING, SUCCEEDED, FAILED. ACCEPTED can move to any other state; RUNNING can move to RUNNING or a terminal state; terminal states cannot move.
   - SUCCEEDED covers abstentions and rejected plans. A query outcome of FAILED makes the job FAILED.
   - `stage` reuses AgentRole. Timestamps: createdAt, updatedAt, deadlineAt, and completedAt (present iff terminal).
   - The result pointer QueryJobResult holds outcome, evidenceBundleId, answerHash, an `answer` ObjectPointer (its contentHash must equal answerHash, so the answer object is the canonical JSON of the AnswerResponse), and an `audit` pointer.
   - The typed error is QueryJobError: a closed code (TIMED_OUT, DOWNSTREAM_UNAVAILABLE, WORKFLOW_FAILED, INTERNAL_ERROR, each with a `retryable` flag) plus a message of at most 300 printable ASCII characters that passes SafeText.
   - `QueryJob.transitionErrors(prev, next)` enforces fixed IDs and deadline, revision +1, allowed moves, and that updatedAt never goes backwards.
   - Port: `QueryJobStore.byJobId`.
   - Contract decision: every accepted POST creates a job, sync or async.
2. **IdempotencyRecord** (table IDEMPOTENCY, key keyHash, immutable, put-if-absent, must expire).
   - Fields: keyHash (never the raw key), operation (SUBMIT_QUERY), requestFingerprint (`fingerprintOf`, the textHash of canonical JSON), queryId, jobId, createdAt, expiresAtEpochSeconds (required), provenance.
   - **No stored status, which differs from the brief.** The job holds the state, so the two can never disagree.
   - `IdempotencyRecord.decide` gives:
     - New
     - Replay (same key and fingerprint, so the same job)
     - Mismatch (same key, different fingerprint: a conflict)
     - Expired (the key is spent: a conflict, never overwritten)
   - The race protocol is documented: the loser of the IfAbsent put re-reads and decides again. Port: `IdempotencyStore.byKeyHash`.
3. **EvidenceIndex is a separate table, not a field** (EVIDENCE_INDEX, key evidenceId + bundleId, immutable, TTL allowed).
   - Evidence ids are content-derived and appear in many bundles, and a bundle id is a hash over its item ids. A field would change the EvidenceItem id formula and goldens and could not hold a many-to-many link.
   - Write order: bundle first, then the entries (`EvidenceIndex.entriesOf`). Readers must check an entry with `againstBundle`.
   - Port: `EvidenceIndexStore.bundlesOf(evidenceId, limit)` and `entry(evidenceId, bundleId)`.
4. **Shared error and trace contracts: not added.** The HTTP error model (status codes, trace and request ids in error bodies) belongs in services, the only HTTP module. Core holds only the persisted QueryJobErrorCode.

ASSUMPTIONS:
- No persisted v1 VerificationReport exists. This is supported by grep: only `statusCounts` is used, in AuditStage.scala:237.
- v1 QueryAudit objects exist only in local or fake test stores. No deployed store exists (registry empty, local-only phase).
- No ScholarChain config file exists outside modules/core test resources. Grep found none; storage's AwsIntegrationSpec reads an env-named file at run time and is AWS-disabled.
- I chose `query-answer/v1/<queryId>.json` in the rag bucket as the fixture key for the answer object. The real key layout is for rag or services to decide; core fixes only the pointer and hash contract.
- The idempotency key hash is unsalted SHA-256. This is safe for random (UUID-like) client keys and weaker for guessable keys (see RISKS).

RISKS (downstream modules affected; route each to its owner; I did not edit these):

rag (rag-engineer):
- **COMPILE BREAK:**
  - modules/rag/src/main/scala/scholarchain/rag/runtime/ClaimVerifier.scala:545-546: `ClaimVerification.create(...)` now takes `shownText: Option[String]` and `shownOrdinal: Option[Int]`. The `action` passed must be the real shown action, so ClaimVerifier.scala:537-542 and the `shownAction` logic at 50-59 must merge. Shown ordinals must be assigned densely in `verify` (lines 553-593).
  - modules/rag/src/main/scala/scholarchain/rag/runtime/AuditStage.scala:221-244: the `QueryAudit(` constructor needs the new `claims` argument after `verificationCounts`, which is `in.verification.fold(Vector.empty)(ClaimAuditEntry.fromReport)`.
- Semantic changes:
  - ClaimVerifier.scala:24 `showable`, :59 `shownAction`, :121 `ClaimRecord.action`, and the ClaimRecord doc at 85-103.
  - AnswerComposer.scala:109-110 (`case ClaimAction.Kept => None`): a VERIFIED and WEAKENED claim then gets the support note as well as the length note, so the composer must branch on status as well as action. Its doc at 60-69 also needs updating.
  - AuditStage.scala:111-113: the key prefix `query-audit/v1` is rag's choice, and the record is now v2.
- Tests whose expectations change once the action is the shown one:
  - modules/rag/src/test/scala/scholarchain/rag/runtime/ClaimTextLimitSpec.scala:169: `verification.action shouldBe Kept` becomes Weakened.
  - ClaimTextLimitSpec.scala:227.
  - ClaimVerifierSpec.scala lines 117, 172, 196, 345, 452, 506. Line 196 is the claimTextHash check, which still holds.
  - ClaimRenderingSpec.scala lines 181, 271, 314, 605.
  - CollaborationWorkflowSpec.scala lines 81, 238, 268, 366.

storage (storage-engineer):
- **RUNTIME TEST BREAK:**
  - modules/storage/src/main/scala/scholarchain/storage/dynamodb/DynamoItems.scala:90-112: the `designs` map has no QUERY_JOB, IDEMPOTENCY or EVIDENCE_INDEX entry, so `designOf` throws for them.
  - modules/storage/src/test/scala/scholarchain/storage/DynamoOperationalStoreSpec.scala:35 (5 stores against 8 tables), :39-40 (designOf over all values), :199 (the TTL list is now ENTITY_LINK_CACHE, QUERY_SESSION, QUERY_JOB, IDEMPOTENCY, EVIDENCE_INDEX).
- New adapters are needed for QueryJobStore, IdempotencyStore and EvidenceIndexStore, plus the three new config table names in DynamoOperationalStore.scala:381-395 (`DynamoOperationalStores.all`).
- IdempotencyRecord.expiresAtEpochSeconds is a required Long, not an Option. The TTL attribute mapping must accept that.

tests (test-engineer):
- tests/adversarial/ClaimLengthAdversarialSpec.scala:239 (`action shouldBe Kept` becomes Weakened) and :368-369.
- tests/adversarial/ShownTextSupport.scala:151, 226, 233. This is the L4 oracle, which may now use the persisted action.
- tests/adversarial/ClaimVerificationAdversarialSpec.scala:127, 150, 170, 361, 374.
- tests/adversarial/RenderedAnswerAdversarialSpec.scala:335, 590, 614.
- tests/contracts/RuntimeCrossModuleContractSpec.scala:162, 200, 206: round trips now at v2. Should add `QueryAudit.againstAnswer` and `VerificationReport.againstAnswer`.
- tests/end-to-end/RuntimeEndToEndSpec.scala:37, 43, 63-64, 76, 130.
- tests/end-to-end/RuntimeWorlds.scala:688: `IdKind.values` now includes Job and IdempotencyKey. Harmless as far as I can tell.

services (service-engineer): new contracts to consume.
- Validate the Idempotency-Key header with `StableIds.RawIdempotencyKey` and `idempotencyKeyHash`. The caller scope must be a non-secret principal label.
- Map QueryJobErrorCode to HTTP statuses. Use `operations.synchronousDeadlineMs` and `jobDeadlineMs`.
- Recommendation (orchestrator's call): write EvidenceIndex entries right after the bundle write, either in rag AuditStage or in services.

docs (documentation-engineer): docs/storage.md and docs/runtime-agents.md sections 7.2, 7.6, 9 and 11 items 5-7 are stale on config v3, the eight tables, and L3/N1.

Other risks:
- The services module does not compile against storage or rag until those are updated. Sequence: storage, rag, services, tests. The single full check comes last.
- An unsalted key hash means a guessable client key could be confirmed by someone who can read the table. Mitigations: the caller scope is included, and services should require UUID-like keys.
- N2 is only partly closed: per-claim status, action and hashes are now persisted, but the check details and model text are still not persisted, by design.

MANUAL ACTION REQUIRED:
- The human should note that the brief listed a status field on the idempotency record and core does not store one (justified above).
- Expected SubagentStop block: under docs/agents.md 16.6, the stale-marker block is expected because I changed Scala sources and ran only `sbt core/test`. Hook text not observed at the time of writing; the orchestrator should record it if it appears.

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE:
1. storage-engineer (step c): designs, adapters and spec updates for the three tables, then `sbt storage/test`.
2. rag-engineer (step d): ClaimVerifier and AuditStage changes and the test updates above, then `sbt rag/test`.
3. service-engineer (step e).
4. test-engineer (step f), using the ripple list above.
5. code-reviewer: core contract review, including the breaking-version decisions.
6. The one full `sbt check` by test-engineer.
