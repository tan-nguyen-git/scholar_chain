# Report 12: code-reviewer

Source: final SubagentHandback report of a subagent run, verbatim from the subagent transcript, assembled by the orchestrator (2026-11-11). Model output, not a human statement. Handback 1 of 1 from this run.

Work order (first line of the brief): Phase 10, step g (S13): independent read-only review of the whole Phase 10 diff. You have 

Timestamp (UTC): 2026-11-11T23:27:36.656Z

---

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: Phase 10, step g (S13). Independent read-only review of the whole uncommitted Phase 10 diff against c160087.
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: none (reviewer has no Bash). Read, Grep and Glob only.

TEST RESULTS: No test output was pasted in the work order. The only evidence is in the orchestrator ledger, docs/agent-runs/phase-10/STATE.md, quoted here as it is written. I did not see the logs.
- line 36: "`core/test` 1228 succeeded, 0 failed, EXIT=0"
- line 61: "`storage/test` 324 succeeded, 0 failed, 4 canceled, EXIT=0"
- line 48: "`rag/test` 249 succeeded, 0 failed, 0 canceled, EXIT=0"
- line 76: "`services/test` 65 succeeded, 0 failed, EXIT=0"
- line 69: "Tests: succeeded 642, failed 1 ... failed suite `ServiceSocketAdversarialSpec`, EXIT=1"
- line 78: "`crossModuleTests/testOnly ...ServiceSocketAdversarialSpec` `Tests: succeeded 5, failed 0` ... EXIT=0"
- line 78: "The full crossModuleTests suite has NOT been rerun since the services fix"
- No full `sbt check` has run in this phase.

VALIDATION RESULTS: None pasted. In STATE.md, the format checks for services, core and the tests project are orchestrator-observed (EXIT=0, no "isn't formatted properly" line). The storage format check is agent-reported and was "incremental".

ASSUMPTIONS:
- The working tree I read is the Phase 10 diff. I could not run `git diff`, so I cannot list every changed file. The gitStatus snapshot I was given is cut off after `modules/storage/s...`.
- Pekko HTTP 1.3.0 behaviour (parser error-handler hook, max-content-length enforcement) is taken from the code, the dependency report and the ParserRefusalSpec result recorded in STATE.md. I did not observe it myself.

RISKS:
- Nothing has passed a full `sbt check` yet, and crossModuleTests has not been run in full since the services fix. Every passing result above is per-project only.
- Several defects below only appear when a downstream hangs or times out. The in-memory local fakes never do that, so the green tests cannot show them.

FINDINGS (ranked; none blocks the local Phase 10 gate; "fix before deploy" means before any non-loopback or cloud use)

M1. MEDIUM. Unbounded queue of the blocking pool in the request path. Not blocking for local Phase 10; fix before deploy.
- Evidence:
  - Execution.scala:41-43 builds the pool with `Executors.newFixedThreadPool(settings.blockingThreads, ...)`, which uses an unbounded LinkedBlockingQueue.
  - Execution.scala:82-102: `within` answers 504 at the timeout, but the queued body is never removed. The timer task stays scheduled too.
  - Every GET route, the admission step (QueryService.scala:233-236) and every readiness probe (Operations.scala:33-44) go through `within`.
  - `/readyz` needs no authentication (ApiRoutes.scala:83-94), and each call queues 8 probe tasks.
- Failure scenario: one downstream hangs (for example the unbounded SHORTEST_COAUTHOR_PATH, F9) and holds all 16 blocking threads. Each new request then gets its 504 on time, but its task stays queued. A client looping on `/readyz` grows the queue and memory without bound. Queued work for requests that already got 504 still runs later. This contradicts the work-order item "no unbounded memory/queue growth" and the Execution doc's own claim of bounded pools.
- Owner: service-engineer.
- Fix: give the blocking pool a bounded queue (ArrayBlockingQueue with AbortPolicy). Map a refusal to 503 SERVICE_BUSY. Optionally skip a probe while the previous probe of the same downstream is still running.

M2. MEDIUM. A half-open breaker trial that hangs locks the breaker, and a hang never counts as a failure. Not blocking; fix before deploy.
- Evidence:
  - CircuitBreaker.scala:66-70: a half-open trial takes a slot (`trialsInFlight += 1`). The slot is released only by onSuccess, onFailure or onNeutral.
  - Resilience.scala:97-113 has no timeout of its own, and route timeouts do not interrupt the port call (ServiceSettings.scala:9-11).
- Failure scenario: with `halfOpenTrials = 1`, a trial call that never returns keeps the breaker HALF_OPEN and refuses every later call to that downstream until the hung call returns, possibly for good. A downstream that hangs instead of failing never opens the breaker at all, so the breaker cannot protect against hangs. This compounds M1.
- Owner: service-engineer.
- Fix: count a timed-out call as a failure and release its trial slot when the route or probe gives up. Or let a trial slot expire after openMillis.

M3. MEDIUM. A request that fails before its workflow runs leaves a failed job that its key replays forever, with a misleading "retry" signal. Not blocking.
- Evidence:
  - The idempotency record is written before the workflow is submitted (QueryService.scala:190-219).
  - If the pool is full, `start` fails the job and returns 503 (QueryService.scala:278-282).
  - A replay of that key returns the stored FAILED job through `jobFailure` (QueryService.scala:510-516), mapped to 503 DOWNSTREAM_UNAVAILABLE with retryable=true (ApiErrors.scala:42,58).
  - `errorResponse` adds `Retry-After: 1` (ApiRoutes.scala:389).
  - Core says retryable means "with a NEW idempotency key" (QueryJobs.scala:60-62). The first 503 says to use a new key (Execution.scala:67), but the replayed body's message, "The query workers were busy", does not.
- Failure scenario: a client that follows normal practice and retries with the same key after a 503 with Retry-After gets the same 503 until the key's TTL ends. The same happens when the idempotency put succeeded at the store but its response was lost (QueryService.scala:190-194), and on replays of TIMED_OUT jobs (504, retryable).
- Owner: service-engineer.
- Fix: on a replay of a FAILED job, send no Retry-After and say in the message that a new key is needed (for example a distinct code or a flag). Or record the busy refusal before writing the idempotency record.

M4. MEDIUM. A timed-out admission can create a job that never runs. Not blocking.
- Evidence: QueryService.scala:233-236 runs `admit` (job put, then record put) inside `exec.within(storeCallMillis)`. If that times out, the client gets 504 TIMED_OUT retryable, but `admit` keeps running in the background (Execution.scala:92-100) and writes an ACCEPTED job and its idempotency record. `start` is never called for it. Only the `.flatMap` on a completed admission starts the workflow (QueryService.scala:243-245).
- Failure scenario: a store that answers slowly once makes the client retry with the same key. The retry is a Replay of a job nobody runs: 202 Pending until the deadline, then 504 TIMED_OUT, and the stored job stays ACCEPTED for good (no deadline writer was scheduled). The query never runs under that key.
- Owner: service-engineer.
- Fix: schedule the deadline writer, or start the workflow, inside admission rather than after the timed wait. Or have a timed-out admission fail its own job once it lands.

M5. MEDIUM. A query with an incomplete audit or evidence index is still SUCCEEDED, with evidence links that may not resolve. Not blocking.
- Evidence:
  - `QueryService.record` (QueryService.scala:334-388) uses only `wr.auditWrite.auditPersisted`. It never reads `auditWrite.errors`, `complete` or `indexPersisted`.
  - AuditStage.scala:30-39 and :58 say a failed index or bundle write leaves the audit incomplete and that "a caller that needs evidence lookup by ID must check this flag itself". The services caller does not check it.
  - The response always carries `/v1/evidence/{id}` links (QueryService.scala:584).
- Failure scenario: an index or bundle write fails, or an open breaker refuses it. The job becomes SUCCEEDED/ANSWERED and every evidence link answers 404 EVIDENCE_NOT_FOUND. The response and JobResultSummary give no sign of this (only `auditStored`, ApiModels.scala:55-61). Nothing is logged.
- Owner: service-engineer. The rag assumption that an absent index store is not fatal is acceptable at the rag level, because services is the caller that must enforce it.
- Fix: when an answer is returned and `!indexPersisted || !auditWrite.complete`, either fail the job (DOWNSTREAM_UNAVAILABLE) or add an `evidenceResolvable` / `auditComplete` flag and a note. Log the condition by code, never the error text.

M6. MEDIUM, scheduled (human decisions 11 and 12). The Pekko 1.3.0 parser mitigations are only partly in place. Not blocking while the server binds to loopback only; must be closed before any non-loopback exposure.
- Verified configured (HttpServer.scala:42-53): HTTP/2 off, `max-content-length = maxBodyBytes`, URI, header-value and header-count caps, `verbose-error-messages = off`, the typed parsing error handler. Loopback enforced at bind (HttpServer.scala:63-64) and in settings validation (ServiceSettings.scala:127-128).
- Not mitigated: chunked bodies are refused only by the POST /v1/query route (ApiRoutes.scala:219). The 1.4.1 and 1.4.2 fixes listed in reports/dependencies/phase-10-services-http.md:239-245 (chunk trailers and extensions, whitespace in chunk-size, a Transfer-Encoding value that cannot be parsed) are in the parser, which runs before any route. So the route-level refusal does not cover them.
- The real control today is loopback-only binding.
- Owner: build-engineer and dependency-updater (upgrade path, decision B), service-engineer (document it).
- Fix: record this as a deployment precondition in docs/services.md (documentation-engineer, step h).

L1. LOW. A job can be reported TIMED_OUT and then turn SUCCEEDED, and explain can show ANSWERED for a TIMED_OUT job.
- Evidence:
  - `viewOf` and `present` report a non-terminal job past its deadline as FAILED/TIMED_OUT (QueryService.scala:478-491, 519-526).
  - `runAndRecord` checks `overdue` before `record`, but the SUCCEEDED write happens later (QueryService.scala:308-313, 375), so a reader can see FAILED and then SUCCEEDED.
  - On a timeout, the workflow (whose port calls cannot be interrupted) has usually already written an ANSWERED audit and the answer object (QueryService.scala:347-349), so `/v1/explain` reports ANSWERED for a TIMED_OUT job.
- The revision CAS does prevent a stored SUCCEEDED and a stored TIMED_OUT for the same job. I verified this by reading `advance`/`terminal`/`fail` (QueryService.scala:396-465) with DynamoOperationalStore.scala:143-157 and 324-353 and the synchronized LocalDynamoDbClient.putItem.
- Owner: service-engineer. Fix: refuse a SUCCEEDED write after `deadlineAt`, and state in docs that explain reports the audit, not the job state.

L2. LOW. `advance` treats a store answer of UNCHANGED as a lost update.
- Evidence: QueryService.scala:410 accepts only `Inserted`. DynamoOperationalStore.scala:343-352 answers `Unchanged` when a retried or ambiguous put already holds the offered content.
- Failure scenario: the RUNNING move is then failed as "The job store failed". The adapters are built with no retry (ServiceComposition.scala:185), so this only happens with a real store whose response was lost.
- Owner: service-engineer. Fix: accept `Unchanged` when the stored revision equals the offered one.

L3. LOW. The evidence response returns `textUri` for both `textPointer` and `sourceUri`, and contradicts a code comment.
- Evidence: EvidenceService.scala:82-83 fills both fields with `item.textUri`. A text pointer is an `s3://bucket/key` URI, but ApiModels.scala:17-18 says "No field holds an object-store pointer, a bucket or table name".
- The spec does ask for a "source URI ... or text pointer" (spec line 1607), so returning it is permitted. The comment is wrong, and `sourceUri` adds no information.
- Owner: service-engineer. Fix: correct the comment, and either drop `sourceUri` or derive it from the source record.

L4. LOW. Audit and result objects share the semantic-text bucket.
- Evidence: ServiceComposition.scala:134-137 sets `auditBucket = textPointerBuckets = storage.ragBucket`.
- Risk: a wrong or poisoned vector-store text pointer naming `query-answer/...` or `query-audit/...` could be read as semantic context. Text pointers come from S08 data, not from requests, so this is defence in depth only.
- Owner: service-engineer, or domain-engineer if a separate audit bucket key is wanted.

L5. LOW. Test gaps.
- No test drives the race between completion and the deadline writer (grep for race, barrier and concurrent found only idempotency races: ServiceSocketAdversarialSpec.scala:273, :318).
- No test covers M1 to M5.
- Timing tests could flake on a loaded machine: ServiceRequiredCasesSpec.scala:92 (syncMs 50 vs 300 ms model delay), :275 (jobMs 250), :297-309 (asserts under 1400 ms).
- COAUTHORS_OF_RESEARCHER and SHORTEST_COAUTHOR_PATH are test stand-ins, so the shortest-path end-to-end test (ServiceApiEndToEndSpec.scala:359-395) proves nothing about the real Neptune statement (F9 is still open).
- Owner: test-engineer.

L6. LOW, information.
- `/v1/explain` returns the question text through the persisted QueryPlan to any read-scope caller. The spec (line 1616) asks for the QueryPlan, so this is consistent, but disclose it in docs.
- A v1 QueryAudit, which core now refuses, would be answered 502 "a stored result could not be read" (ResultStore.scala:98-106). Locally no v1 data persists.
- The neighbour cursor is not tamper-evident (GraphExplorer.scala:160-173, 191-194). A forged cursor only selects a different page of the same bounded, window-checked read, so I accept it.

Verified by reading, with no finding:
- Gate, thin routes: no retrieval algorithm and no query text in the routes. ApiRoutes.scala:75-213 only authenticates, validates and calls services. Graph reads use only named `GraphRead.of` templates (GraphExplorer.scala:43-46, 127-134).
- Gate, error bodies: every error path I traced carries request and trace ids and the typed body. That covers rejections, 404, 405, exceptions, the request timeout (ApiRoutes.scala:61-66, 311-357), readiness failure (:102-111), job failures (:306-308) and parser-level refusals (TypedParsingErrorHandler.scala:57-73, which never renders or logs ErrorInfo).
- Gate, health: `/healthz` calls nothing. `/readyz` shows names and states only. `/metrics` needs the read scope, and its labels are fixed templates (RouteTable.scala:46-61; Operations.scala:73-117).
- Gate, examples: each example has a contract test, both in services (ContractExamplesSpec) and in tests/contracts, which reads the repository path and fails on an example without a contract (ServiceExamplesContractSpec.scala:145-159).
- Gate, end-to-end: an end-to-end test reaches a verified, evidence-backed answer and resolves every evidence id. Its expected values come from the hand-drawn known graph (ServiceApiEndToEndSpec.scala:25-28, 328-357).
- Request ids and headers: `X-Request-Id` and `traceparent` are validated before use, and a repeated header is not trusted (RequestIds.scala:21-71). Idempotency-Key must be a single UUID, is lower-cased and is never echoed (QueryService.scala:93-105). Path ids are bounded and checked against the core grammar (ApiRoutes.scala:270-282). Object keys are built only from server-generated or grammar-checked query ids (ResultStore.scala:122-123).
- Log lines hold only templates, generated or validated ids, and class simple names.
- Token handling: tokens are read by environment-variable name only, compared as SHA-256 digests with `MessageDigest.isEqual` and no short-circuit, and must be 32 or more characters. Error messages name the variables, never a value. Scopes: query implies read, read cannot POST (BearerAuth.scala:37-136). Test tokens are generated (ServiceWorlds.scala:52-53, TestWorld.scala:33-34).
- Core contracts:
  - The QueryJob state machine and transitionErrors are enforced by the store before a write (QueryJobs.scala:45-49, 377-406; DynamoOperationalStore.scala:143-157, 471-476).
  - IdempotencyRecord.decide covers New, Replay, Mismatch and Expired, refuses a record under another key, and the loser of a lost race fails its job and never starts it (QueryJobs.scala:521-537; QueryService.scala:195-219).
  - Config v3 relations: jobDeadlineMs >= synchronousDeadlineMs and idempotencyTtlSeconds <= queryJobTtlSeconds (ScholarChainConfig.scala:652-663).
  - permittedActions allows KEPT, WEAKENED or REMOVED for VERIFIED; dense ordinals; the shown-hash and answer-claim match rule (RuntimeAgents.scala:882-950, 1153-1177, 1239-1264).
  - Read-back checks of pk, sk and TTL apply to every adapter (DynamoItems.scala:304-349).
- rag:
  - AuditStage order is bundle, then index, then audit record, then session (CollaborationWorkflow.scala:186-217; AuditStage.scala:358-536).
  - `settle` and `shownActionOf` (ClaimVerifier.scala:443-475) agree with the composer's note logic (AnswerComposer.scala:122-139). Because RenderedStatement.statements >= 1 (ClaimRenderer.scala:77, 89), a VERIFIED/WEAKENED claim always gets the length note, so the report/answer mismatch check that FAILS a query (CollaborationWorkflow.scala:337-351) should fire only on a real defect.
- Module boundaries: rag imports no storage, services, spark, hadoop or ER code. storage imports neither rag nor services. services imports no hadoop, spark or ER code (grep).
- Dependencies: exact versions in the ledger (pekko.version=1.7.1, pekko.http.version=1.3.0), no version literal in build.sbt (build.sbt:318-324), and services depends only on core, storage and rag (build.sbt:298-302).
- Test repairs: the ClaimLengthAdversarialSpec and ShownTextSupport changes follow the decided v2 rule, and ShownTextSupport computes the fit itself (ShownTextSupport.scala:149-152, 196-225).

Could not verify (I cannot run anything):
- That no constitutional file (CLAUDE.md, docs/agents.md, .claude/**, .mcp.json) changed, and that `.claude/.last-test-run` was not written by hand. The gitStatus snapshot is cut off, and I cannot run git.
- Whether the empty modules/services/datasets and modules/services/tests directories existed before this phase. Glob does not list empty directories.
- Any test count or pass/fail result, every timing claim, the packaged jar or Docker start-up, real-socket behaviour, and Pekko's runtime handling of max-content-length and chunked bodies.
- The OSV-only vulnerability review remains INCOMPLETE, as the human accepted.

VERDICT: APPROVE WITH FINDINGS. I found no blocking defect in security, correctness, the Phase 10 gate or a floor invariant within the local, loopback-only scope. M1 to M5 are real defects in the services layer that the local fakes cannot show. I recommend fixing them, or recording them in human-decision.md, before the one full `sbt check`. M1, M2 and M6 must be closed before any deployment.

MANUAL ACTION REQUIRED:
- The human decides whether M1 to M5 are fixed now (service-engineer, then a fresh code-reviewer pass on the fix) or recorded as known limits for docs/services.md.
- The human confirms that no constitutional file changed (from `git status`), since the reviewer cannot see it.

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none

NEXT GATE: The orchestrator routes the M and L findings (service-engineer for M1 to M5 and L1 to L4, test-engineer for L5, documentation-engineer for M6 and L6 in step h). A fresh code-reviewer reviews any fix. Then the one full `sbt check` (step i, test-engineer). No full check has run yet, and the full crossModuleTests suite has not been rerun since the services fix.
