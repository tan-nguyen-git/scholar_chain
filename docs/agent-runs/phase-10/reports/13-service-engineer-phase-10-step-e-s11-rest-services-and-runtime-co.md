# Report 13: service-engineer

Source: final SubagentHandback report of a subagent run, verbatim from the subagent transcript, assembled by the orchestrator (2026-11-11). Model output, not a human statement. Handback 4 of 4 from this run.

Work order (first line of the brief): Phase 10, step e (S11 REST services and runtime composition). Read, in this order: CLAUDE.

Timestamp (UTC): 2026-11-11T23:39:55.856Z

---

STATUS: COMPLETE
OWNER: service-engineer
WORK ORDER: Phase 10, step e review fixes (human decision 17, "Fix M1-M5 + L1-L3"; code review #1).

All eight findings are fixed in modules/services, each with at least one new test. `sbt services/test` passed 79 of 79 twice in a row, and both format checks are clean. Each test fails before the fix by reasoning only: I did not run the new tests against the pre-fix code.

FILES MODIFIED (all under /Users/roserobot456/Projects/scholar_chain/modules/services/src/):
- main/scala/scholarchain/services/: ServiceSettings.scala, app/Execution.scala, app/Operations.scala, app/QueryService.scala, app/EvidenceService.scala, app/ExplainService.scala, resilience/CircuitBreaker.scala (rewritten), resilience/Resilience.scala, api/ApiErrors.scala, api/ApiModels.scala, http/ApiRoutes.scala
- test/scala/scholarchain/services/: TestWorld.scala, ResilienceSpec.scala
- test/resources/examples/: evidence.json, explain.json

FILES CREATED:
- /Users/roserobot456/Projects/scholar_chain/modules/services/src/test/scala/scholarchain/services/ReviewFixSpec.scala (11 tests)
- /Users/roserobot456/Projects/scholar_chain/target/phase10-logs/run-services-review-fix.sh

COMMANDS RUN:
- Before each launch, `ps -axo pid,command | grep "[j]ava.*sbt"` printed nothing; after the last run it was empty too.
- `sbt --batch "services/test" "services/scalafmtCheck" "services/Test/scalafmtCheck"`, three times through the nohup script, logging to /Users/roserobot456/Projects/scholar_chain/target/phase10-logs/services-review-fix.log:
  1. EXIT=1, "Tests: succeeded 77, failed 2". Both failures were mistakes in my new tests, not in production code:
     - The half-open test acquired a permit directly, bypassing the Resilience path that registers it with the call scope.
     - My DOI example contained a space, which the core DOI shape excludes.
  2. EXIT=0, 79 succeeded.
  3. EXIT=0, 79 succeeded. This is the evidence run below.
- No full `sbt check` was run. `.claude/.last-test-run` is unchanged (Nov 11 13:50).
- Nothing outside modules/services and the target log directory changed. tests/, core, storage, rag, build.sbt and the ledger were not touched.

TEST RESULTS (observed, final run):
```
[info] Tests: succeeded 79, failed 0, canceled 0, ignored 0, pending 0
[success] Total time: 9 s, completed Nov 11, 2026, 5:39:08 PM
[success] Total time: 0 s, completed Nov 11, 2026, 5:39:08 PM
[success] Total time: 0 s, completed Nov 11, 2026, 5:39:08 PM
EXIT=0
```
- The second and third `[success]` lines are the main and test format checks. There is no "isn't formatted properly", `[error]` or `[warn]` line.
- Expected WARN lines in the log:
  - three `WARN s.s.app.QueryService job=job-… condition=AUDIT_INCOMPLETE; the answer is not returned` (the object-store failure tests and the M5 test). These are code-only log lines with no error text.
  - the Hadoop NativeCodeLoader line from the missing-export test.

PER FINDING:

M1 (blocking pool):
- **Changed:**
  - The blocking pool now has a bounded `ArrayBlockingQueue` with `AbortPolicy`. A new setting, `blockingQueue`, defaults to 64 (range 0-4096; 0 means hand-off only).
  - `Execution.within` returns `503 SERVICE_BUSY` (retryable, with `Retry-After: 1`) when the pool refuses work.
  - On a timeout, work that has not started is removed from the queue and never runs, and an `onNotRun` callback releases what the caller reserved.
  - Future continuations now run on `ExecutionContext.parasitic` (`exec.callbacks`), so they never queue on the blocking pool.
  - Readiness keeps an in-flight flag per downstream. While a previous probe is still queued or running, that downstream reports `still-running` and no second probe is queued. Readiness also reports `busy` when the pool refuses a probe; both count as not ready.
  - Running work cannot be interrupted safely, so it finishes in the background; see M2 for how its calls are counted.
- **Tests:** ReviewFixSpec M1, three tests:
  - with 2 threads and a queue of 0, two hung node reads give 504 and the third request gives 503 SERVICE_BUSY;
  - an Execution unit test: a queued task that timed out is removed, `onNotRun` is called, and the task never ran;
  - two calls to `/readyz` under a hung graph probe give `timed-out`, then `still-running`, with exactly one graph read.

M2 (breaker and hung calls):
- **Changed:**
  - `CircuitBreaker` now hands out a `Permit` per call. Each permit takes exactly one verdict: success, failure, neutral or abandoned.
  - A `CallScope` is installed on the worker thread by `Execution.within` and by the workflow task. When a route, probe or job deadline gives up, `scope.abandon()` counts every call still in flight as a failure, releases its half-open slot, and makes the call's late verdict count for nothing.
  - A half-open trial older than `openMillis` counts as a failure and reopens the breaker, so a hung trial cannot lock it.
  - Half-open periods are numbered, so a late verdict from an earlier period changes nothing.
  - Calls made after a scope was abandoned are not pre-judged; they give their own verdict.
  - The breaker exposes a new counter, `abandoned`.
- **Tests:**
  - ResilienceSpec: an abandoned half-open trial opens the breaker, frees its slot and ignores the late success; a call that times out through Resilience opens a threshold-1 breaker; a trial that never returns expires after the open window and the slot is free again.
  - ReviewFixSpec M2: a node read that hits the route timeout opens the graph breaker, with `abandoned == 1`.

M3 (replay of a failed job):
- **Changed:** replaying a key whose job FAILED, or whose job is overdue, now returns `409 IDEMPOTENCY_KEY_FAILED`. It is not retryable and has no `Retry-After`. The message is "the request first sent with this Idempotency-Key failed (<job error code>); send it again with a new Idempotency-Key". The first response to the original request, and the result route, keep the job's own mapping.
- **Test:** ReviewFixSpec M3. The first response is 503 DOWNSTREAM_UNAVAILABLE; the replay is 409 IDEMPOTENCY_KEY_FAILED with no Retry-After and `Idempotent-Replayed: true`, and its message names DOWNSTREAM_UNAVAILABLE.

M4 (admission that times out):
- **Changed:** admission now writes the job and the idempotency record and starts the workflow task (with its deadline writer) in the same blocking step. If the route gives up waiting, the job is still started; a key never names a job nobody runs. If the workflow pool is full, admission writes the job FAILED and returns 503 SERVICE_BUSY.
- **Test:** ReviewFixSpec M4. With a store delay of 80 ms per call and a 100 ms store-step timeout, the first POST gives 504 TIMED_OUT. The replay with the same key returns the job, which reaches SUCCEEDED with outcome ANSWERED.

M5 (answer whose audit or index is incomplete):
- **Chosen option: fail closed.** It breaks no spec-required behaviour: every normal-path test still returns ANSWERED.
- **Changed:** an ANSWERED workflow whose `auditWrite.complete` is false, or whose `indexPersisted` is false, is written FAILED with DOWNSTREAM_UNAVAILABLE ("The audit or the evidence index of the answer was not fully written"). No answer object is stored and no answer is returned. The condition is logged by code only (`AUDIT_INCOMPLETE` or `INDEX_INCOMPLETE`).
- **No response shape changed for M5.**
- **Test:** ReviewFixSpec M5. With the evidence index table failing, the POST returns 503 DOWNSTREAM_UNAVAILABLE naming the evidence index, and no `query-answer/` object exists.

L1 (results after the deadline; explain qualification):
- **Changed:**
  - `terminal` refuses a SUCCEEDED write after the job's `deadlineAt` and records FAILED TIMED_OUT instead.
  - Explain adds the note `ExplainService.AuditNotJobNote`: "This reports the persisted audit of the query, not the state of its job: a job can have FAILED (for example TIMED_OUT) although its audit records an outcome; the job and its result route are authoritative for the result."
- **Test:** ReviewFixSpec L1. A manual clock jumps past the deadline while the answer object is being stored. The POST returns 504 TIMED_OUT, and explain for that query shows ANSWERED together with the note.

L2 (ambiguous writes):
- **Changed:**
  - `advance` accepts the store outcome UNCHANGED when the stored revision equals the offered one.
  - The first job write (IfAbsent) accepts UNCHANGED; only CONFLICT is refused.
- **Test:** ReviewFixSpec L2. FlakyDynamo applies every put on the job table twice; the adapter reports the second as UNCHANGED. The POST returns 200 and the job is SUCCEEDED with outcome ANSWERED.

L3 (source URIs and the text-pointer comment):
- **Changed:**
  - I corrected the ApiModels comment: `textPointer` is an object-store URI (`s3://<logical bucket>/<key>`), which the spec allows as the "text pointer".
  - `sourceUri` is replaced by `sourceUris`, derived from source records only when the record ID has the core shape of a publicly resolvable identifier. Path characters are percent-encoded. Anything else gets nothing, including snapshot references such as `j09-export:<run>`.

    | Source | Shape checked | URI |
    |---|---|---|
    | DBLP | `StableIds.DblpKey` | https://dblp.org/rec/<key> |
    | Crossref | `NormalizedDoi` | https://doi.org/<doi> |
    | arXiv | `ArxivNew` / `ArxivOld` | https://arxiv.org/abs/<id> |
    | ORCID | `isValidOrcid` | https://orcid.org/<id> |
- **Tests:** ReviewFixSpec L3, two tests: the derivation cases, and that live evidence has no `sourceUri` field and its `sourceUris` never contain the text pointer. ContractExamplesSpec also round-trips the updated evidence example.

CHANGED RESPONSE SHAPES AND EXAMPLES (for test-engineer and documentation-engineer):
1. `GET /v1/evidence/{id}` (EvidenceResponse): the field `sourceUri` (string or null) is removed. The new field `sourceUris` is an array of `{source, recordId, uri}`. Example updated: modules/services/src/test/resources/examples/evidence.json now lists two DBLP URIs.
2. `GET /v1/explain/{queryId}`: the field set is unchanged. `notes` gains `AuditNotJobNote` as its first entry. Example updated: explain.json.
3. `GET /readyz`: check `status` can now also be `still-running` or `busy`. No field is added.
4. New error code `IDEMPOTENCY_KEY_FAILED`, HTTP 409, not retryable: a replay of a key whose job failed or is overdue. Add it to the status table.
5. `SERVICE_BUSY` (503, retryable) now also applies to any blocking route (jobs, evidence, graph, explain, readiness probes, admission) when the blocking pool and its queue are full; before, it applied only to the workflow pool.
6. New setting `ServiceSettings.blockingQueue`, default 64.
7. New public breaker API: `tryAcquire(): Option[Permit]`, `onSuccess`/`onFailure`/`onNeutral`/`onAbandoned(permit)`, plus `abandoned` and `trialsInFlight`. This replaces the Boolean `tryAcquire` and the argument-free callbacks.

CHOSE NOT TO DO, OR CANNOT CLOSE:
- **Observed:** the 79 passing tests above.
- **Not done:**
  - Work that is already running when its route times out is not interrupted: a store call has no safe interruption point. It finishes in the background and is counted as a breaker failure. Only queued work is skipped, and only the workflow is interrupted (at its deadline).
  - The result route (not a replay) for a FAILED job keeps the job's mapped status, including `Retry-After` for DOWNSTREAM_UNAVAILABLE. M3 asked only about replays; the human may want the result route aligned too.
- **Assumed:**
  - `ExecutionContext.parasitic` continuations stay cheap. They are only maps, `firstCompletedOf` and non-blocking submissions; read from the code, no profiling.
  - M5 logs `AUDIT_INCOMPLETE` even when the root cause is the index, because a failed index write also lands in `auditWrite.errors`. The code is still accurate, since the audit is incomplete; the index-specific code appears only when the audit is otherwise complete.
- **Out of scope as instructed:** L4, L5, L6 and M6.
- **SubagentStop:** expected to block on the stale marker (rule 16.6); I have not seen its text.

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
MANUAL ACTION REQUIRED: none.

NEXT GATE: test-engineer updates any `tests/` code that reads `sourceUri`, the Boolean `tryAcquire`, or the old breaker callbacks. Then a code-reviewer re-review of these fixes, then the one full `sbt check`.
