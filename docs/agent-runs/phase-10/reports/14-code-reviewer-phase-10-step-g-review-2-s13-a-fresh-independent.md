# Report 14: code-reviewer

Source: final SubagentHandback report of a subagent run, verbatim from the subagent transcript, assembled by the orchestrator (2026-11-11). Model output, not a human statement. Handback 1 of 1 from this run.

Work order (first line of the brief): Phase 10, step g, review #2 (S13): a fresh, independent, read-only re-review of the FIXES 

Timestamp (UTC): 2026-11-12T00:02:26.111Z

---

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: Phase 10, step g, review #2 (S13). Independent, read-only re-review of the fixes made after review #1 (M1-M5, L1-L3), limited to the fix delta and what it can affect.
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: none (reviewer has no Bash)
TEST RESULTS: No raw test output was pasted into the work order. The only test evidence is what the orchestrator recorded in docs/agent-runs/phase-10/STATE.md, quoted exactly: line 96, "`services/test` 79 succeeded, 0 failed, EXIT=0"; line 100, "Total number of tests run: 653", "`Tests: succeeded 653, failed 0, canceled 0`, EXIT=0". I did not see the logs themselves.
VALIDATION RESULTS: As in STATE.md line 100, quoted exactly: "`cross-fmtcheck.log` EXIT=0 (incremental)". Nothing else was pasted.
ASSUMPTIONS:
- I could not see the code as it was before the fixes (no git access). Wherever I say a test "fails before the fix", that is my own reasoning from review #1's description (STATE.md lines 84-90) and the current code. Nobody has observed it. The service-engineer's claim that its tests fail on the old code is also unverified.
- `h.world.audits` (services tests) and `h.world.stores.s3` (tests/) are taken to be the same object store that ResultStore writes to. I inferred this from the test wiring and did not trace it fully.
RISKS:
- I ran nothing. I could not check timing, race behaviour, Pekko callback threading, or how often the timing-based tests fail.
- Ownership and floor invariants: every file I reviewed is under modules/services (service-engineer) or tests/ (test-engineer), which matches docs/agents.md section 3. None of the reviewed files is a hook, settings, or constitutional file. The claim that constitutional files are unchanged comes from the orchestrator (STATE.md lines 82 and 96); I did not check it.

FINDINGS (none blocking):

MEDIUM-1 (owner: service-engineer, non-blocking, fix before deploy): the job-deadline handler does blocking store I/O on the services' only timer thread, and the M1/M2 fixes now depend on that thread.
- Evidence:
  - Execution.scala:65-66 creates the timer as `newScheduledThreadPool(1, ...)`.
  - QueryService.scala:290-295 schedules the deadline action on it, and that action calls `timeOut` (QueryService.scala:496-503). `timeOut` calls `jobs.byJobId` and `fail`, which re-reads and writes the job store. None of these calls has a CallScope, and none has a route timeout.
  - Every route 504, the removal of queued timed-out work (M1, Execution.scala:125-136), the abandonment verdicts (M2), and the `/readyz` `exec.after` all run on that same thread.
- Failure scenario: the job store is slow or hung while any job reaches its deadline. The timer thread blocks, so no route timeout fires. Queued work is not removed, and requests wait until Pekko's own request timeout. Memory stays bounded by the queue, so this is not a return of M1, but the timeout policy stops working.
- Fix: run `timeOut` on the blocking pool through `exec.within`, or on a small dedicated pool. Keep the timer thread to cheap work only.

MEDIUM-2 (owner: service-engineer, non-blocking, before deploy): counting an abandoned call as a failure also catches healthy downstreams, and an unauthenticated caller can trigger it.
- Evidence: Execution.scala:126-136 runs `scope.abandon()`, and CircuitBreaker.scala:140-145 records each abandoned call as a breaker failure. The route budget includes the time the work waited in the queue.
- Scenario (a), load: a task that starts late in its budget and is then abandoned counts as a failure, even though the downstream is healthy. Under load, a saturated pool can therefore open the breakers for the job, idempotency, and graph stores.
- Scenario (b), readiness: `/readyz` needs no authentication (ApiRoutes.scala:83-122), and each probe gives up at `readinessCheckMillis` = 1000 ms (ServiceSettings.scala:42). The in-flight flag prevents concurrent probes, but not sequential ones. Five `/readyz` calls against a downstream that answers in 1-2 s open its breaker (default threshold 5, ServiceSettings.scala:64), and real traffic is refused for 5 s. The loopback-only bind limits this today.
- Fix: count an abandonment as a failure only when the permit has been in flight longer than a minimum age (`Permit.startedAt` already exists), or give readiness probes a separate, non-counting verdict.

LOW-1 (owner: service-engineer, with test-engineer): the timeout response is released before the abandonment is recorded.
- Evidence: Execution.scala:127-131 completes the promise with `p.trySuccess(...)` and only then calls `scope.abandon()`.
- Effect on tests: these tests read breaker state right after receiving the 504, so they can fail now and then: ReviewFixSpec.scala:100-102, ServiceReviewFixesSpec.scala:155-157 and :161-163. The window is small.
- Fix: abandon before completing the promise (decided permits are skipped anyway), or have the tests wait for the state.

LOW-2 (owner: service-engineer): the metric `scholarchain_workflow_refusals_total` can no longer change.
- Evidence: `Metrics.workflowRefused` (Operations.scala:95) has no caller anywhere under modules/services/src. The workflow-refusal path (QueryService.scala:285-288) does not call it. The likely cause is that M4 moved the workflow start into admission.
- Fix: call it when `submitWorkflow` returns Left, or remove the metric. test-engineer should add an assertion for it.

LOW-3 (owner: service-engineer; decision for the human): some error responses tell the client to retry the same request, although the Idempotency-Key is already spent.
- Evidence: the workflow-busy case returns 503 SERVICE_BUSY with retryable=true and `Retry-After: 1` (Execution.scala:81-87, ApiRoutes.scala:389). By then the job is already written FAILED (QueryService.scala:286-288), so a retry with the same key gets 409 IDEMPOTENCY_KEY_FAILED. The message does say to use a new key.
- The same applies to the first response for a FAILED job: DOWNSTREAM_UNAVAILABLE with Retry-After (QueryService.scala:548-553). The service-engineer disclosed this one.
- Also: a local capacity refusal is recorded with job code DOWNSTREAM_UNAVAILABLE.
- Either align the signals or document them in docs/services.md.

LOW-4 (owner: service-engineer): breaker accounting edge cases. These affect counters and edge behaviour, not correctness.
- A half-open trial that expires is counted in `abandonedCount` (CircuitBreaker.scala:97) without being decided. If its route then abandons it, it is counted again (CircuitBreaker.scala:142).
- A late failure of a permit taken while the breaker was CLOSED, arriving after a later re-close, increments `consecutiveFailures`. Non-trial permits have no epoch check (CircuitBreaker.scala:150-157).

LOW-5 (owner: service-engineer, informational): edge case at shutdown only.
- Evidence: if `schedule` throws after `blockingPool.execute` succeeded (only possible after `close()`), the catch block sets `state=2`, calls `onNotRun`, and returns busy, while the task may still run (Execution.scala:123-144).
- Effect: for readiness this only resets a boolean twice, so it is harmless. No reservation can leak or be released twice in normal operation. `onNotRun` and the body's `finally` are mutually exclusive through the CAS from 0 to 1 or 2 (Execution.scala:115, :132).

LOW-6 (owner: test-engineer): test-strength gaps.
- The cross-module L1 test moves the clock forward inside the synthesis call (ServiceReviewFixesSpec.scala:293). The existing post-workflow check (QueryService.scala:316) therefore catches it, not the new SUCCEEDED-after-deadline guard (QueryService.scala:455). It may pass on the old code. The services-level test does target the new guard (ReviewFixSpec.scala:183).
- The explain assertion accepts either 200 or 404 (ServiceReviewFixesSpec.scala:317-319), so one branch checks nothing.
- In the M5 audit-object variant (ServiceReviewFixesSpec.scala:275-279), every object put fails. The "answer object not stored" check is therefore true whether or not the fix works. The evidence-index variant does check it properly.
- No test covers a non-ANSWERED outcome with an incomplete audit.
- Some expected values are production constants: `ExplainService.AuditNotJobNote` and `ResultStore.answerKey`. This is acceptable for a constant or a key layout, but it is not an independent check.
- Timing margins: about 1 s (ReviewFixSpec.scala:73-85), 560 ms (ReviewFixSpec.scala:142-149), 350-400 ms (cross-module M3/M4), and a fixed 3 s sleep (ServiceReviewFixesSpec.scala:113).

LOW-7 (owner: service-engineer, document): M5 fails closed only for ANSWERED.
- Evidence: an abstention or a rejected plan with an incomplete audit still ends SUCCEEDED, and its explain link may not resolve (QueryService.scala:354 against :369-409).
- Acceptable, because those outcomes carry no evidence links, but it should be recorded in docs.

LOW-8 (informational, for the human and documentation-engineer):
- `textPointer` still returns `s3://<logical bucket>/<key>` (ApiModels.scala:18-21 and :147-149, EvidenceService.scala:82). This is deliberate and documented, and the fixes did not introduce it.
- On the L1 path, the answer object is written (QueryService.scala:371) before the deadline guard refuses SUCCEEDED (:455). It is left in the bucket unreferenced and is never returned.

PER-ITEM VERDICTS (by reading only):
- M1, fixed:
  - The blocking pool is fixed-size with a bounded `ArrayBlockingQueue`, or a `SynchronousQueue` when the setting is 0, and `AbortPolicy` (Execution.scala:47-63). The default queue is 64, validated at most 4096 (ServiceSettings.scala:142, :189).
  - A full pool returns typed 503 SERVICE_BUSY (Execution.scala:139-144).
  - Queued work whose route timed out is removed and can never run (Execution.scala:132-135); the CAS stops it even if `remove` fails.
  - Readiness keeps one in-flight flag per downstream and releases it exactly once (Operations.scala:44-51).
  - No new unbounded structure: the per-call scope queue and the trials map are bounded. No thread leak: the threads are daemon threads in fixed pools.
  - The new residual risk is MEDIUM-1.
- M2, fixed, no race found:
  - Each permit gets one verdict through a CAS on `decided` (CircuitBreaker.scala:28-29). Every verdict method is synchronized on the breaker.
  - A late success after abandonment is ignored.
  - A half-open trial counts only when its epoch matches, it is still in `trials`, and the breaker is still HALF_OPEN (CircuitBreaker.scala:124-125). `epoch` increases only on entry to HALF_OPEN (:82).
  - A hung trial expires after `openMillis` (:94-99), so no permit is lost for good on exceptions that bypass `NonFatal`.
  - The register/abandon race (CircuitBreaker.scala:186-194) is harmless: an unregistered permit gives its own verdict or expires.
  - The thread-local scope is installed inside the task on the worker thread and restored in `finally` (:205-210, Execution.scala:117, QueryService.scala:282).
  - No lock is held during I/O, so no deadlock.
  - Residual risks: MEDIUM-2, LOW-1, LOW-4.
- M3, fixed:
  - A replay of a FAILED or overdue job returns 409 IDEMPOTENCY_KEY_FAILED with retryable=false and no Retry-After (ApiErrors.scala:34, QueryService.scala:562-589, ApiRoutes.scala:389).
  - A replay while the job is still running returns 202. Once it has failed, a replay returns 409, and the job and result routes remain authoritative, which is sane.
  - Residual risk: LOW-3.
- M4, fixed:
  - The workflow starts only after the idempotency record write returns Inserted, or Unchanged (Unchanged means the stored content hash equals the offered item, which holds a random job id, DynamoOperationalStore.scala:343-352). It never starts on Conflict or on Left (QueryService.scala:198-228).
  - `start` is called once per `create`, so no double start.
  - An admission timeout leaves either nothing (the task was dequeued) or a job that runs.
  - A refused submit leaves the job FAILED (best effort). If that `fail` write also fails, the job stays ACCEPTED until its deadline, after which readers report it as timed out.
- M5, fixed for ANSWERED:
  - Checked before `putAnswer`, so no answer object is stored or returned (QueryService.scala:354-368).
  - The job is written FAILED once; the revision CAS stops a second terminal write.
  - It cannot wrongly fail every answer, because the composition always wires the index, bundle, session, and object stores (ServiceComposition.scala:203-213).
  - The new log line logs only the job id and a fixed condition code (:358-359).
- L1, fixed:
  - The deadline write (QueryService.scala:163) and both checks (:301, and core QueryJobs.scala:244-246) use the same injected clock and the same strict `isAfter`. The boundary is consistent.
- L2, fixed without hiding lost updates:
  - UNCHANGED is accepted only when the stored revision equals the offered revision (QueryService.scala:436-440) and the content hash, which excludes only the revision (DynamoItems.scala:218-224), is equal. A concurrent writer with different content gets Conflict.
- L3, fixed:
  - `sourceUris` is built only for DBLP, DOI, arXiv, and ORCID ids that match the core shapes. It uses the multi-argument `java.net.URI` constructor with a fixed https host, so illegal characters, `%`, `?`, and `#` are percent-encoded and the host cannot be injected (ApiModels.scala:194-219).
  - A DOI may contain `..`, which only changes the path on doi.org.
  - `textPointer` is still present (LOW-8).

GATE AND SECURITY RE-CHECK:
- Every error path still uses `errorResponse`, which sets the request and trace id headers and the typed body (ApiRoutes.scala:382-395). That covers SERVICE_BUSY, IDEMPOTENCY_KEY_FAILED, `blocking` (:291-298), and `submission` (:300-309).
- The parser-level handler is unchanged by the fixes.
- New log lines contain only job ids, fixed condition codes, and simple class names.
- Metric labels are still fixed templates and downstream names.
- The bind is still loopback-only (ServiceSettings.scala:128, HttpServer.scala:63-65).
- services still depends only on core, storage, and rag (build.sbt:296-302), and has no hadoop or spark import.
- The parasitic callbacks run only cheap work: pure mapping, a short synchronized state read, and submissions. The blocking work on the timer thread is MEDIUM-1.

CANNOT VERIFY (no execution): test pass counts, whether any test fails on the old code, how often the timing tests flake, the Pekko callback threading in practice, any behaviour against real AWS, and the git-level ownership and constitutional checks.

VERDICT: APPROVE WITH FINDINGS
MANUAL ACTION REQUIRED: The human should decide on LOW-3 (retry signals when a key is spent). The orchestrator should route MEDIUM-1, MEDIUM-2, LOW-1, LOW-2, LOW-4 and LOW-5 to service-engineer, and LOW-6 to test-engineer, either before deploy or as limits recorded in docs/services.md (LOW-7, LOW-8 and M6 go to documentation-engineer).
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: step h (docs/services.md, including MEDIUM-1, MEDIUM-2, LOW-3, LOW-7 and LOW-8 as limits if they are not fixed), then step i, the one full `sbt check` by test-engineer. Any fix made for these findings needs its own code-reviewer pass under docs/agents.md section 16.
