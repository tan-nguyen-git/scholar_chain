# Phase 10 review findings

Assembled by the orchestrator on 2026-11-11 from files that already exist (the agent reports in `reports/`, the logs under `target/phase10-logs/`, `STATE.md`, `commit.md`). Excerpts are verbatim; nothing is summarised or reconstructed beyond what is said. This phase did not write a `review-findings.md` at the time; the findings are in the reviewer reports listed below.

The reviewers (code-reviewer) have no write tools and ran no command; their findings are by reading (see each report for what it could not verify).

| report | verdict line(s) |
|---|---|
| [12-code-reviewer-phase-10-step-g-s13-independent-read-only-review.md](reports/12-code-reviewer-phase-10-step-g-s13-independent-read-only-review.md) | VERDICT: APPROVE WITH FINDINGS. I found no blocking defect in security, correctness, the Phase 10 gate or a floor invariant within the local, loopback-only scope. M1 to M5 are real defects in the serv |
| [14-code-reviewer-phase-10-step-g-review-2-s13-a-fresh-independent.md](reports/14-code-reviewer-phase-10-step-g-review-2-s13-a-fresh-independent.md) | VERDICT: APPROVE WITH FINDINGS |

## 12-code-reviewer-phase-10-step-g-s13-independent-read-only-review.md

Findings section, verbatim (lines 38-125 of the report):

> FINDINGS (ranked; none blocks the local Phase 10 gate; "fix before deploy" means before any non-loopback or cloud use)
>
> M1. MEDIUM. Unbounded queue of the blocking pool in the request path. Not blocking for local Phase 10; fix before deploy.
> - Evidence:
>   - Execution.scala:41-43 builds the pool with `Executors.newFixedThreadPool(settings.blockingThreads, ...)`, which uses an unbounded LinkedBlockingQueue.
>   - Execution.scala:82-102: `within` answers 504 at the timeout, but the queued body is never removed. The timer task stays scheduled too.
>   - Every GET route, the admission step (QueryService.scala:233-236) and every readiness probe (Operations.scala:33-44) go through `within`.
>   - `/readyz` needs no authentication (ApiRoutes.scala:83-94), and each call queues 8 probe tasks.
> - Failure scenario: one downstream hangs (for example the unbounded SHORTEST_COAUTHOR_PATH, F9) and holds all 16 blocking threads. Each new request then gets its 504 on time, but its task stays queued. A client looping on `/readyz` grows the queue and memory without bound. Queued work for requests that already got 504 still runs later. This contradicts the work-order item "no unbounded memory/queue growth" and the Execution doc's own claim of bounded pools.
> - Owner: service-engineer.
> - Fix: give the blocking pool a bounded queue (ArrayBlockingQueue with AbortPolicy). Map a refusal to 503 SERVICE_BUSY. Optionally skip a probe while the previous probe of the same downstream is still running.
>
> M2. MEDIUM. A half-open breaker trial that hangs locks the breaker, and a hang never counts as a failure. Not blocking; fix before deploy.
> - Evidence:
>   - CircuitBreaker.scala:66-70: a half-open trial takes a slot (`trialsInFlight += 1`). The slot is released only by onSuccess, onFailure or onNeutral.
>   - Resilience.scala:97-113 has no timeout of its own, and route timeouts do not interrupt the port call (ServiceSettings.scala:9-11).
> - Failure scenario: with `halfOpenTrials = 1`, a trial call that never returns keeps the breaker HALF_OPEN and refuses every later call to that downstream until the hung call returns, possibly for good. A downstream that hangs instead of failing never opens the breaker at all, so the breaker cannot protect against hangs. This compounds M1.
> - Owner: service-engineer.
> - Fix: count a timed-out call as a failure and release its trial slot when the route or probe gives up. Or let a trial slot expire after openMillis.
>
> M3. MEDIUM. A request that fails before its workflow runs leaves a failed job that its key replays forever, with a misleading "retry" signal. Not blocking.
> - Evidence:
>   - The idempotency record is written before the workflow is submitted (QueryService.scala:190-219).
>   - If the pool is full, `start` fails the job and returns 503 (QueryService.scala:278-282).
>   - A replay of that key returns the stored FAILED job through `jobFailure` (QueryService.scala:510-516), mapped to 503 DOWNSTREAM_UNAVAILABLE with retryable=true (ApiErrors.scala:42,58).
>   - `errorResponse` adds `Retry-After: 1` (ApiRoutes.scala:389).
>   - Core says retryable means "with a NEW idempotency key" (QueryJobs.scala:60-62). The first 503 says to use a new key (Execution.scala:67), but the replayed body's message, "The query workers were busy", does not.
> - Failure scenario: a client that follows normal practice and retries with the same key after a 503 with Retry-After gets the same 503 until the key's TTL ends. The same happens when the idempotency put succeeded at the store but its response was lost (QueryService.scala:190-194), and on replays of TIMED_OUT jobs (504, retryable).
> - Owner: service-engineer.
> - Fix: on a replay of a FAILED job, send no Retry-After and say in the message that a new key is needed (for example a distinct code or a flag). Or record the busy refusal before writing the idempotency record.
>
> M4. MEDIUM. A timed-out admission can create a job that never runs. Not blocking.
> - Evidence: QueryService.scala:233-236 runs `admit` (job put, then record put) inside `exec.within(storeCallMillis)`. If that times out, the client gets 504 TIMED_OUT retryable, but `admit` keeps running in the background (Execution.scala:92-100) and writes an ACCEPTED job and its idempotency record. `start` is never called for it. Only the `.flatMap` on a completed admission starts the workflow (QueryService.scala:243-245).
> - Failure scenario: a store that answers slowly once makes the client retry with the same key. The retry is a Replay of a job nobody runs: 202 Pending until the deadline, then 504 TIMED_OUT, and the stored job stays ACCEPTED for good (no deadline writer was scheduled). The query never runs under that key.
> - Owner: service-engineer.
> - Fix: schedule the deadline writer, or start the workflow, inside admission rather than after the timed wait. Or have a timed-out admission fail its own job once it lands.
>
> M5. MEDIUM. A query with an incomplete audit or evidence index is still SUCCEEDED, with evidence links that may not resolve. Not blocking.
> - Evidence:
>   - `QueryService.record` (QueryService.scala:334-388) uses only `wr.auditWrite.auditPersisted`. It never reads `auditWrite.errors`, `complete` or `indexPersisted`.
>   - AuditStage.scala:30-39 and :58 say a failed index or bundle write leaves the audit incomplete and that "a caller that needs evidence lookup by ID must check this flag itself". The services caller does not check it.
>   - The response always carries `/v1/evidence/{id}` links (QueryService.scala:584).
> - Failure scenario: an index or bundle write fails, or an open breaker refuses it. The job becomes SUCCEEDED/ANSWERED and every evidence link answers 404 EVIDENCE_NOT_FOUND. The response and JobResultSummary give no sign of this (only `auditStored`, ApiModels.scala:55-61). Nothing is logged.
> - Owner: service-engineer. The rag assumption that an absent index store is not fatal is acceptable at the rag level, because services is the caller that must enforce it.
> - Fix: when an answer is returned and `!indexPersisted || !auditWrite.complete`, either fail the job (DOWNSTREAM_UNAVAILABLE) or add an `evidenceResolvable` / `auditComplete` flag and a note. Log the condition by code, never the error text.
>
> M6. MEDIUM, scheduled (human decisions 11 and 12). The Pekko 1.3.0 parser mitigations are only partly in place. Not blocking while the server binds to loopback only; must be closed before any non-loopback exposure.
> - Verified configured (HttpServer.scala:42-53): HTTP/2 off, `max-content-length = maxBodyBytes`, URI, header-value and header-count caps, `verbose-error-messages = off`, the typed parsing error handler. Loopback enforced at bind (HttpServer.scala:63-64) and in settings validation (ServiceSettings.scala:127-128).
> - Not mitigated: chunked bodies are refused only by the POST /v1/query route (ApiRoutes.scala:219). The 1.4.1 and 1.4.2 fixes listed in reports/dependencies/phase-10-services-http.md:239-245 (chunk trailers and extensions, whitespace in chunk-size, a Transfer-Encoding value that cannot be parsed) are in the parser, which runs before any route. So the route-level refusal does not cover them.
> - The real control today is loopback-only binding.
> - Owner: build-engineer and dependency-updater (upgrade path, decision B), service-engineer (document it).
> - Fix: record this as a deployment precondition in docs/services.md (documentation-engineer, step h).
>
> L1. LOW. A job can be reported TIMED_OUT and then turn SUCCEEDED, and explain can show ANSWERED for a TIMED_OUT job.
> - Evidence:
>   - `viewOf` and `present` report a non-terminal job past its deadline as FAILED/TIMED_OUT (QueryService.scala:478-491, 519-526).
>   - `runAndRecord` checks `overdue` before `record`, but the SUCCEEDED write happens later (QueryService.scala:308-313, 375), so a reader can see FAILED and then SUCCEEDED.
>   - On a timeout, the workflow (whose port calls cannot be interrupted) has usually already written an ANSWERED audit and the answer object (QueryService.scala:347-349), so `/v1/explain` reports ANSWERED for a TIMED_OUT job.
> - The revision CAS does prevent a stored SUCCEEDED and a stored TIMED_OUT for the same job. I verified this by reading `advance`/`terminal`/`fail` (QueryService.scala:396-465) with DynamoOperationalStore.scala:143-157 and 324-353 and the synchronized LocalDynamoDbClient.putItem.
> - Owner: service-engineer. Fix: refuse a SUCCEEDED write after `deadlineAt`, and state in docs that explain reports the audit, not the job state.
>
> L2. LOW. `advance` treats a store answer of UNCHANGED as a lost update.
> - Evidence: QueryService.scala:410 accepts only `Inserted`. DynamoOperationalStore.scala:343-352 answers `Unchanged` when a retried or ambiguous put already holds the offered content.
> - Failure scenario: the RUNNING move is then failed as "The job store failed". The adapters are built with no retry (ServiceComposition.scala:185), so this only happens with a real store whose response was lost.
> - Owner: service-engineer. Fix: accept `Unchanged` when the stored revision equals the offered one.
>
> L3. LOW. The evidence response returns `textUri` for both `textPointer` and `sourceUri`, and contradicts a code comment.
> - Evidence: EvidenceService.scala:82-83 fills both fields with `item.textUri`. A text pointer is an `s3://bucket/key` URI, but ApiModels.scala:17-18 says "No field holds an object-store pointer, a bucket or table name".
> - The spec does ask for a "source URI ... or text pointer" (spec line 1607), so returning it is permitted. The comment is wrong, and `sourceUri` adds no information.
> - Owner: service-engineer. Fix: correct the comment, and either drop `sourceUri` or derive it from the source record.
>
> L4. LOW. Audit and result objects share the semantic-text bucket.
> - Evidence: ServiceComposition.scala:134-137 sets `auditBucket = textPointerBuckets = storage.ragBucket`.
> - Risk: a wrong or poisoned vector-store text pointer naming `query-answer/...` or `query-audit/...` could be read as semantic context. Text pointers come from S08 data, not from requests, so this is defence in depth only.
> - Owner: service-engineer, or domain-engineer if a separate audit bucket key is wanted.
>
> L5. LOW. Test gaps.
> - No test drives the race between completion and the deadline writer (grep for race, barrier and concurrent found only idempotency races: ServiceSocketAdversarialSpec.scala:273, :318).
> - No test covers M1 to M5.
> - Timing tests could flake on a loaded machine: ServiceRequiredCasesSpec.scala:92 (syncMs 50 vs 300 ms model delay), :275 (jobMs 250), :297-309 (asserts under 1400 ms).
> - COAUTHORS_OF_RESEARCHER and SHORTEST_COAUTHOR_PATH are test stand-ins, so the shortest-path end-to-end test (ServiceApiEndToEndSpec.scala:359-395) proves nothing about the real Neptune statement (F9 is still open).
> - Owner: test-engineer.
>
> L6. LOW, information.
> - `/v1/explain` returns the question text through the persisted QueryPlan to any read-scope caller. The spec (line 1616) asks for the QueryPlan, so this is consistent, but disclose it in docs.
> - A v1 QueryAudit, which core now refuses, would be answered 502 "a stored result could not be read" (ResultStore.scala:98-106). Locally no v1 data persists.
> - The neighbour cursor is not tamper-evident (GraphExplorer.scala:160-173, 191-194). A forged cursor only selects a different page of the same bounded, window-checked read, so I accept it.
>

## 14-code-reviewer-phase-10-step-g-review-2-s13-a-fresh-independent.md

Findings section, verbatim (lines 26-131 of the report):

> FINDINGS (none blocking):
>
> MEDIUM-1 (owner: service-engineer, non-blocking, fix before deploy): the job-deadline handler does blocking store I/O on the services' only timer thread, and the M1/M2 fixes now depend on that thread.
> - Evidence:
>   - Execution.scala:65-66 creates the timer as `newScheduledThreadPool(1, ...)`.
>   - QueryService.scala:290-295 schedules the deadline action on it, and that action calls `timeOut` (QueryService.scala:496-503). `timeOut` calls `jobs.byJobId` and `fail`, which re-reads and writes the job store. None of these calls has a CallScope, and none has a route timeout.
>   - Every route 504, the removal of queued timed-out work (M1, Execution.scala:125-136), the abandonment verdicts (M2), and the `/readyz` `exec.after` all run on that same thread.
> - Failure scenario: the job store is slow or hung while any job reaches its deadline. The timer thread blocks, so no route timeout fires. Queued work is not removed, and requests wait until Pekko's own request timeout. Memory stays bounded by the queue, so this is not a return of M1, but the timeout policy stops working.
> - Fix: run `timeOut` on the blocking pool through `exec.within`, or on a small dedicated pool. Keep the timer thread to cheap work only.
>
> MEDIUM-2 (owner: service-engineer, non-blocking, before deploy): counting an abandoned call as a failure also catches healthy downstreams, and an unauthenticated caller can trigger it.
> - Evidence: Execution.scala:126-136 runs `scope.abandon()`, and CircuitBreaker.scala:140-145 records each abandoned call as a breaker failure. The route budget includes the time the work waited in the queue.
> - Scenario (a), load: a task that starts late in its budget and is then abandoned counts as a failure, even though the downstream is healthy. Under load, a saturated pool can therefore open the breakers for the job, idempotency, and graph stores.
> - Scenario (b), readiness: `/readyz` needs no authentication (ApiRoutes.scala:83-122), and each probe gives up at `readinessCheckMillis` = 1000 ms (ServiceSettings.scala:42). The in-flight flag prevents concurrent probes, but not sequential ones. Five `/readyz` calls against a downstream that answers in 1-2 s open its breaker (default threshold 5, ServiceSettings.scala:64), and real traffic is refused for 5 s. The loopback-only bind limits this today.
> - Fix: count an abandonment as a failure only when the permit has been in flight longer than a minimum age (`Permit.startedAt` already exists), or give readiness probes a separate, non-counting verdict.
>
> LOW-1 (owner: service-engineer, with test-engineer): the timeout response is released before the abandonment is recorded.
> - Evidence: Execution.scala:127-131 completes the promise with `p.trySuccess(...)` and only then calls `scope.abandon()`.
> - Effect on tests: these tests read breaker state right after receiving the 504, so they can fail now and then: ReviewFixSpec.scala:100-102, ServiceReviewFixesSpec.scala:155-157 and :161-163. The window is small.
> - Fix: abandon before completing the promise (decided permits are skipped anyway), or have the tests wait for the state.
>
> LOW-2 (owner: service-engineer): the metric `scholarchain_workflow_refusals_total` can no longer change.
> - Evidence: `Metrics.workflowRefused` (Operations.scala:95) has no caller anywhere under modules/services/src. The workflow-refusal path (QueryService.scala:285-288) does not call it. The likely cause is that M4 moved the workflow start into admission.
> - Fix: call it when `submitWorkflow` returns Left, or remove the metric. test-engineer should add an assertion for it.
>
> LOW-3 (owner: service-engineer; decision for the human): some error responses tell the client to retry the same request, although the Idempotency-Key is already spent.
> - Evidence: the workflow-busy case returns 503 SERVICE_BUSY with retryable=true and `Retry-After: 1` (Execution.scala:81-87, ApiRoutes.scala:389). By then the job is already written FAILED (QueryService.scala:286-288), so a retry with the same key gets 409 IDEMPOTENCY_KEY_FAILED. The message does say to use a new key.
> - The same applies to the first response for a FAILED job: DOWNSTREAM_UNAVAILABLE with Retry-After (QueryService.scala:548-553). The service-engineer disclosed this one.
> - Also: a local capacity refusal is recorded with job code DOWNSTREAM_UNAVAILABLE.
> - Either align the signals or document them in docs/services.md.
>
> LOW-4 (owner: service-engineer): breaker accounting edge cases. These affect counters and edge behaviour, not correctness.
> - A half-open trial that expires is counted in `abandonedCount` (CircuitBreaker.scala:97) without being decided. If its route then abandons it, it is counted again (CircuitBreaker.scala:142).
> - A late failure of a permit taken while the breaker was CLOSED, arriving after a later re-close, increments `consecutiveFailures`. Non-trial permits have no epoch check (CircuitBreaker.scala:150-157).
>
> LOW-5 (owner: service-engineer, informational): edge case at shutdown only.
> - Evidence: if `schedule` throws after `blockingPool.execute` succeeded (only possible after `close()`), the catch block sets `state=2`, calls `onNotRun`, and returns busy, while the task may still run (Execution.scala:123-144).
> - Effect: for readiness this only resets a boolean twice, so it is harmless. No reservation can leak or be released twice in normal operation. `onNotRun` and the body's `finally` are mutually exclusive through the CAS from 0 to 1 or 2 (Execution.scala:115, :132).
>
> LOW-6 (owner: test-engineer): test-strength gaps.
> - The cross-module L1 test moves the clock forward inside the synthesis call (ServiceReviewFixesSpec.scala:293). The existing post-workflow check (QueryService.scala:316) therefore catches it, not the new SUCCEEDED-after-deadline guard (QueryService.scala:455). It may pass on the old code. The services-level test does target the new guard (ReviewFixSpec.scala:183).
> - The explain assertion accepts either 200 or 404 (ServiceReviewFixesSpec.scala:317-319), so one branch checks nothing.
> - In the M5 audit-object variant (ServiceReviewFixesSpec.scala:275-279), every object put fails. The "answer object not stored" check is therefore true whether or not the fix works. The evidence-index variant does check it properly.
> - No test covers a non-ANSWERED outcome with an incomplete audit.
> - Some expected values are production constants: `ExplainService.AuditNotJobNote` and `ResultStore.answerKey`. This is acceptable for a constant or a key layout, but it is not an independent check.
> - Timing margins: about 1 s (ReviewFixSpec.scala:73-85), 560 ms (ReviewFixSpec.scala:142-149), 350-400 ms (cross-module M3/M4), and a fixed 3 s sleep (ServiceReviewFixesSpec.scala:113).
>
> LOW-7 (owner: service-engineer, document): M5 fails closed only for ANSWERED.
> - Evidence: an abstention or a rejected plan with an incomplete audit still ends SUCCEEDED, and its explain link may not resolve (QueryService.scala:354 against :369-409).
> - Acceptable, because those outcomes carry no evidence links, but it should be recorded in docs.
>
> LOW-8 (informational, for the human and documentation-engineer):
> - `textPointer` still returns `s3://<logical bucket>/<key>` (ApiModels.scala:18-21 and :147-149, EvidenceService.scala:82). This is deliberate and documented, and the fixes did not introduce it.
> - On the L1 path, the answer object is written (QueryService.scala:371) before the deadline guard refuses SUCCEEDED (:455). It is left in the bucket unreferenced and is never returned.
>
> PER-ITEM VERDICTS (by reading only):
> - M1, fixed:
>   - The blocking pool is fixed-size with a bounded `ArrayBlockingQueue`, or a `SynchronousQueue` when the setting is 0, and `AbortPolicy` (Execution.scala:47-63). The default queue is 64, validated at most 4096 (ServiceSettings.scala:142, :189).
>   - A full pool returns typed 503 SERVICE_BUSY (Execution.scala:139-144).
>   - Queued work whose route timed out is removed and can never run (Execution.scala:132-135); the CAS stops it even if `remove` fails.
>   - Readiness keeps one in-flight flag per downstream and releases it exactly once (Operations.scala:44-51).
>   - No new unbounded structure: the per-call scope queue and the trials map are bounded. No thread leak: the threads are daemon threads in fixed pools.
>   - The new residual risk is MEDIUM-1.
> - M2, fixed, no race found:
>   - Each permit gets one verdict through a CAS on `decided` (CircuitBreaker.scala:28-29). Every verdict method is synchronized on the breaker.
>   - A late success after abandonment is ignored.
>   - A half-open trial counts only when its epoch matches, it is still in `trials`, and the breaker is still HALF_OPEN (CircuitBreaker.scala:124-125). `epoch` increases only on entry to HALF_OPEN (:82).
>   - A hung trial expires after `openMillis` (:94-99), so no permit is lost for good on exceptions that bypass `NonFatal`.
>   - The register/abandon race (CircuitBreaker.scala:186-194) is harmless: an unregistered permit gives its own verdict or expires.
>   - The thread-local scope is installed inside the task on the worker thread and restored in `finally` (:205-210, Execution.scala:117, QueryService.scala:282).
>   - No lock is held during I/O, so no deadlock.
>   - Residual risks: MEDIUM-2, LOW-1, LOW-4.
> - M3, fixed:
>   - A replay of a FAILED or overdue job returns 409 IDEMPOTENCY_KEY_FAILED with retryable=false and no Retry-After (ApiErrors.scala:34, QueryService.scala:562-589, ApiRoutes.scala:389).
>   - A replay while the job is still running returns 202. Once it has failed, a replay returns 409, and the job and result routes remain authoritative, which is sane.
>   - Residual risk: LOW-3.
> - M4, fixed:
>   - The workflow starts only after the idempotency record write returns Inserted, or Unchanged (Unchanged means the stored content hash equals the offered item, which holds a random job id, DynamoOperationalStore.scala:343-352). It never starts on Conflict or on Left (QueryService.scala:198-228).
>   - `start` is called once per `create`, so no double start.
>   - An admission timeout leaves either nothing (the task was dequeued) or a job that runs.
>   - A refused submit leaves the job FAILED (best effort). If that `fail` write also fails, the job stays ACCEPTED until its deadline, after which readers report it as timed out.
> - M5, fixed for ANSWERED:
>   - Checked before `putAnswer`, so no answer object is stored or returned (QueryService.scala:354-368).
>   - The job is written FAILED once; the revision CAS stops a second terminal write.
>   - It cannot wrongly fail every answer, because the composition always wires the index, bundle, session, and object stores (ServiceComposition.scala:203-213).
>   - The new log line logs only the job id and a fixed condition code (:358-359).
> - L1, fixed:
>   - The deadline write (QueryService.scala:163) and both checks (:301, and core QueryJobs.scala:244-246) use the same injected clock and the same strict `isAfter`. The boundary is consistent.
> - L2, fixed without hiding lost updates:
>   - UNCHANGED is accepted only when the stored revision equals the offered revision (QueryService.scala:436-440) and the content hash, which excludes only the revision (DynamoItems.scala:218-224), is equal. A concurrent writer with different content gets Conflict.
> - L3, fixed:
>   - `sourceUris` is built only for DBLP, DOI, arXiv, and ORCID ids that match the core shapes. It uses the multi-argument `java.net.URI` constructor with a fixed https host, so illegal characters, `%`, `?`, and `#` are percent-encoded and the host cannot be injected (ApiModels.scala:194-219).
>   - A DOI may contain `..`, which only changes the path on doi.org.
>   - `textPointer` is still present (LOW-8).
>
> GATE AND SECURITY RE-CHECK:
> - Every error path still uses `errorResponse`, which sets the request and trace id headers and the typed body (ApiRoutes.scala:382-395). That covers SERVICE_BUSY, IDEMPOTENCY_KEY_FAILED, `blocking` (:291-298), and `submission` (:300-309).
> - The parser-level handler is unchanged by the fixes.
> - New log lines contain only job ids, fixed condition codes, and simple class names.
> - Metric labels are still fixed templates and downstream names.
> - The bind is still loopback-only (ServiceSettings.scala:128, HttpServer.scala:63-65).
> - services still depends only on core, storage, and rag (build.sbt:296-302), and has no hadoop or spark import.
> - The parasitic callbacks run only cheap work: pure mapping, a short synchronized state read, and submissions. The blocking work on the timer thread is MEDIUM-1.
>
> CANNOT VERIFY (no execution): test pass counts, whether any test fails on the old code, how often the timing tests flake, the Pekko callback threading in practice, any behaviour against real AWS, and the git-level ownership and constitutional checks.
>

## Disposition

What was fixed, recorded as a limit, or escalated after each review is recorded in [STATE.md](STATE.md) (entries titled 'Step e review' / 'Step g review' and the fix entries) and, for Phase 10, in [human-decision.md](human-decision.md) (open findings).
