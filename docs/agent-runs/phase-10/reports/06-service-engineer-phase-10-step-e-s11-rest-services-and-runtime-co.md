# Report 06: service-engineer

Source: final SubagentHandback report of a subagent run, verbatim from the subagent transcript, assembled by the orchestrator (2026-11-11). Model output, not a human statement. Handback 1 of 4 from this run.

Work order (first line of the brief): Phase 10, step e (S11 REST services and runtime composition). Read, in this order: CLAUDE.

Timestamp (UTC): 2026-11-11T21:51:29.024Z

---

STATUS: BLOCKED-ON
OWNER: service-engineer
WORK ORDER: Phase 10, step e (S11 REST services and runtime composition). docs/agent-runs/phase-10/prompt.md sections 3, 5, 7, 8; STATE.md decisions 1-13 and the step a-d entries.

The full spec-required API surface is built and passes `sbt services/test`: 56 succeeded, 0 failed, EXIT=0, in two runs in a row. The status is BLOCKED-ON for two reasons only:
1. The local `Main` cannot start, because no main-scope local object store exists (owner: storage-engineer).
2. The NAME of the bearer-token environment variable is not in the core configuration contract (owner: domain-engineer).

No workaround was built for either. Details are under BLOCKED-ON EVIDENCE.

FILES CREATED (all under /Users/roserobot456/Projects/scholar_chain/modules/services/):
- src/main/scala/scholarchain/services/: ServiceSettings.scala, ServiceComposition.scala (the composition root), HttpServer.scala, Main.scala
- src/main/scala/scholarchain/services/api/: ApiErrors.scala, ApiModels.scala, QueryRequest.scala
- src/main/scala/scholarchain/services/http/: ApiRoutes.scala, BearerAuth.scala, RequestIds.scala, RouteTable.scala
- src/main/scala/scholarchain/services/app/: QueryService.scala, ResultStore.scala, EvidenceService.scala, GraphExplorer.scala, ExplainService.scala, Operations.scala (Readiness, Metrics), Execution.scala
- src/main/scala/scholarchain/services/resilience/: CircuitBreaker.scala, Resilience.scala, ResilientPorts.scala
- src/test/scala/scholarchain/services/: TestWorld.scala, ApiSpecSupport.scala, QueryApiSpec.scala, ReadApiSpec.scala, ResilienceApiSpec.scala, ResilienceSpec.scala, UnitSpec.scala, ContractExamplesSpec.scala, LiveServerSpec.scala
- src/test/resources/examples/ (15 files): query-request.json, query-request-async.json, query-request-unsupported-constraint.json, query-response-answered.json, query-accepted.json, job-succeeded.json, job-failed-timed-out.json, error.json, evidence.json, graph-node.json, graph-neighbors.json, explain.json, health.json, readiness.json, readiness-failure.json
- src/test/resources/logback-test.xml

Outside the module, two launch scripts (allowed under target/): /Users/roserobot456/Projects/scholar_chain/target/phase10-logs/run-services-test.sh and run-services-fmtcheck.sh

FILES MODIFIED: none outside modules/services. I checked with `find -newer STATE.md` excluding target, .git and modules/services: no hits. `.claude/.last-test-run` is unchanged (Nov 11 13:50).

COMMANDS RUN:
- `sbt services/test`, six runs through the nohup script, logged to target/phase10-logs/services.log:
  1. EXIT=1: one main compile error (a Future type mismatch in QueryService.scala:253). Fixed.
  2. EXIT=1: five test compile errors (a `withHeaders` overload, and `key` clashing with the ScalaTest `key` word). Fixed.
  3. EXIT=1: "Tests: succeeded 47, failed 3". All three were test expectations, not production defects:
     - Pekko normalizes `%2e%2e` before routing, so the request gets 404, not 400.
     - The shape comparison compared the keys of data-keyed maps.
  4. EXIT=0: 50 succeeded.
  5. EXIT=0: 56 succeeded, after adding ResilienceApiSpec.
  6. EXIT=0: 56 succeeded. This is the final evidence run.
- `sbt services/scalafmtCheck services/Test/scalafmtCheck`, logged to target/phase10-logs/services-fmtcheck.log.
- No sbt JVM was running before any launch (`ps -axo pid,command | grep "[j]ava.*sbt"` printed nothing). No full `sbt check` was run, and the marker was not written.
- Read-only audit greps (output under VALIDATION RESULTS), one read-only python3 read of a core golden JSON, and one base64 computation of the example cursor.

TEST RESULTS (observed, final run, services.log):
```
[info] UnitSpec:
[info] ReadApiSpec:
[info] ResilienceSpec:
[info] ResilienceApiSpec:
[info] LiveServerSpec:
[info] QueryApiSpec:
[info] ContractExamplesSpec:
[info] Tests: succeeded 56, failed 0, canceled 0, ignored 0, pending 0
[info] All tests passed.
EXIT=0
```
The log has no `[warn]` or `[error]` line. The only application log line seen in the earlier passing run was the expected `WARN s.s.app.QueryService job=job-… the answer object was not stored`, from the object-store failure test; it carries a generated job ID only.

Where the ten spec-required cases are tested:

| Case | Spec and test |
|---|---|
| 1. Successful synchronous query | QueryApiSpec "answer within the budget…". The expected claims and evidence IDs come from running the rag workflow directly on a fresh fixture world, not from services code. |
| 2. Asynchronous path | QueryApiSpec: ASYNC returns 202 and Location, then the job is polled to SUCCEEDED; AUTO over budget returns 202. |
| 3. Invalid JSON | QueryApiSpec: 400 INVALID_JSON. |
| 4. Unsupported query constraint | QueryApiSpec: 422 UNSUPPORTED_QUERY_CONSTRAINT. |
| 5. Missing evidence | ReadApiSpec: 404 EVIDENCE_NOT_FOUND, and 400 for a malformed ID. |
| 6. Idempotent repeated request | QueryApiSpec: same job, same answer, `Idempotent-Replayed: true`, no new model call. |
| 7. Timeout and downstream failure | QueryApiSpec: job deadline gives FAILED TIMED_OUT and a 504 result; an unavailable store gives 503 and opens the breaker; a failed answer store gives 503. ResilienceApiSpec: 502, route timeout 504, F9 traversal bound. |
| 8. Unauthorized request | QueryApiSpec: 401 with `WWW-Authenticate: Bearer`, and 403 for the wrong scope. |
| 9. Health vs readiness | ReadApiSpec: healthz makes zero store calls and stays 200 during an outage; readyz returns 503 NOT_READY. |
| 10. Full query-to-evidence lifecycle | ReadApiSpec: POST, then job, result, every evidence link and explain, over bounded fixtures. |

The extra tests asked for:
- Error bodies carry requestId and traceId matching the headers, and contain none of: the tokens, "Exception", stack frames, "s3://", table names, the audit bucket, or fixture failure text.
- An idempotency mismatch is 409.
- Scope is enforced with 403.
- Bad IDs are refused before any store call: the DynamoDB call counter is unchanged.
- The breaker moves through open, half-open and closed (ResilienceSpec, with a manual clock).
- Neighbour pages of 3, 3 and 1 follow independently sorted fixture IDs with an opaque cursor, and 11 bound violations are refused.
- Explain has no `text`, `reasoning` or `draft` key and no claim text.
- /metrics and /healthz expose no secret.
- The example files round-trip, and their field structure matches the live responses (ContractExamplesSpec).
- On a real socket: 411 for a chunked body, a typed 413, no `Server` header, and refusal of a non-loopback bind.
- A two-request race on one key yields one job, an expired key is 409, and a full pool is 503 SERVICE_BUSY.

VALIDATION RESULTS (observed):
- Format check (services-fmtcheck.log): `[success] … [success] … EXIT=0`, with no "isn't formatted properly" line.
- Import boundaries:
  - The grep for `import scholarchain.*` outside core, storage, rag and services printed nothing.
  - The Hadoop, Spark and entity-resolution grep matched only the core config field `config.entityResolution.policyVersion` (ServiceComposition.scala:129, UnitSpec.scala:119).
  - No query-text markers (`MATCH (`, `RETURN`, `SELECT`, `cypher`) appear in src/main.
  - The only JSON imports are core's upickle helpers.
  - There is no `0.0.0.0` in main.
- The empty untracked directories `modules/services/datasets/...` and `modules/services/tests/...` are dated Nov 4-5 and were not created by me. I left them untouched (no rm).

ROUTE TABLE (source: RouteTable.of; checked in UnitSpec):

| Method | Path | Scope | Route timeout |
|---|---|---|---|
| GET | /healthz | none | none (process only, no dependency call) |
| GET | /readyz | none | 2500 ms total, 1000 ms per probe |
| GET | /metrics | read | none (in-memory counters) |
| POST | /v1/query | query | storeCallMillis 2000 + operations.synchronousDeadlineMs (config), then 202 |
| GET | /v1/jobs/{jobId} | read | 2000 ms |
| GET | /v1/jobs/{jobId}/result | read | 2000 ms |
| GET | /v1/evidence/{evidenceId} | read | 3000 ms |
| GET | /v1/graph/nodes/{nodeId} | read | 3000 ms |
| GET | /v1/graph/nodes/{nodeId}/neighbors | read | 5000 ms |
| GET | /v1/explain/{queryId} | read | 3000 ms |

The query scope includes read.

STATUS-CODE MAPPING (ApiErrorCode). Every error body is `{code, message, requestId, traceId, retryable}`.
- 400 (none retryable): INVALID_ID, INVALID_JSON, VALIDATION_FAILED, MISSING_IDEMPOTENCY_KEY, INVALID_IDEMPOTENCY_KEY
- 401 UNAUTHENTICATED, with `WWW-Authenticate: Bearer realm="scholarchain"`
- 403 FORBIDDEN
- 404: NOT_FOUND, JOB_NOT_FOUND, EVIDENCE_NOT_FOUND, NODE_NOT_FOUND, QUERY_NOT_FOUND
- 405 METHOD_NOT_ALLOWED
- 409: IDEMPOTENCY_CONFLICT (same key, different body), IDEMPOTENCY_KEY_EXPIRED
- 411 LENGTH_REQUIRED (chunked body, or no Content-Length)
- 413 PAYLOAD_TOO_LARGE (over 16384 bytes)
- 415 UNSUPPORTED_MEDIA_TYPE
- 422: UNSUPPORTED_QUERY_CONSTRAINT, UNSUPPORTED_GRAPH_REQUEST (depth > 1, or neighbours of a non-researcher node)
- 500: INTERNAL_ERROR, WORKFLOW_FAILED
- 502 DOWNSTREAM_FAILED: a non-retryable store failure (invalid request, unclassified failure, corrupt stored result)
- 503 (retryable, with `Retry-After: 1`): DOWNSTREAM_UNAVAILABLE (transient, limit, or open breaker), SERVICE_BUSY (workflow pool full), NOT_READY
- 504 TIMED_OUT (retryable): a route timeout or a job TIMED_OUT

How job errors map (from core QueryJobErrorCode):

| Job error | HTTP | Retryable |
|---|---|---|
| TIMED_OUT | 504 | yes |
| DOWNSTREAM_UNAVAILABLE | 503 | yes |
| WORKFLOW_FAILED | 500 | no |
| INTERNAL_ERROR | 500 | no |

How query outcomes map:
- A SUCCEEDED job returns 200 with its outcome:
  - ANSWERED: the core AnswerResponse, with evidence IDs, evidence links and provenance.
  - ABSTAINED_IDENTITY: every candidate for a human, with `identityConfidenceCalibration` UNCALIBRATED. This is not an error. The candidates are persisted at `query-resolutions/v1/<queryId>.json`, so the result route returns them too.
  - ABSTAINED_EVIDENCE and REJECTED_PLAN: no answer, plus a fixed note.
- A workflow outcome of FAILED becomes job FAILED: DOWNSTREAM_UNAVAILABLE if a breaker refused a call or a downstream failed on the workflow thread (tracked per thread), otherwise WORKFLOW_FAILED.
- A job that has not finished returns 202 with the job reference.
- An overdue non-terminal job reads as FAILED TIMED_OUT.

TIMEOUT POLICY:
- The synchronous budget is `operations.synchronousDeadlineMs`. After it, the client gets 202 and the job keeps running.
- At `operations.jobDeadlineMs`, a job that has not finished is written FAILED TIMED_OUT and its workflow thread is interrupted with `cancel(true)`. A result that arrives later is not recorded.
- `runtimeConfigFor` sets the rag `queryDeadlineMillis` to min(20000, jobDeadlineMs) and `graphCallTimeoutMillis` to min(2000, neptune.queryTimeoutMs).
- F9 is shown on fakes only: a 10 s stand-in SHORTEST_COAUTHOR_PATH under a 500 ms job deadline gave FAILED TIMED_OUT, and the blocked thread was interrupted (`interrupted >= 1`). It is UNVERIFIED on real Neptune.
- Route-level reads (job, evidence, graph, explain, readiness) run on a separate blocking pool and give 504 at their timeout. The port call itself cannot be interrupted; it finishes in the background and its result is dropped.
- Retries apply to idempotent reads only: at most 2 attempts, a 25 ms backoff, and only on a retryable error that is not an open breaker. Writes are never retried, and the storage DynamoDB adapters are built with `RetryPolicy.none`.
- The breaker sits on each of 12 downstreams. It opens after 5 consecutive failures, stays open 5000 ms, then allows 1 half-open trial. Not-found, invalid-request and condition-failed answers count as answers, not failures.
- The workflow pool has 4 threads and a queue of 16; when both are full the client gets 503 SERVICE_BUSY.
- The Pekko server-level request timeout is a backstop at the longest route timeout + 5 s.

AUTH METHOD: a static bearer token (human decision 2).
- Two tokens: the query token grants query and read; the read token grants read only.
- Each is read at start-up from an environment variable by NAME: `SC_API_QUERY_TOKEN` and `SC_API_READ_TOKEN` (ServiceSettings constants). No value is in a file, log, response or error.
- A token must be an RFC 6750 token of at least 32 characters, so a short placeholder is refused, and the two tokens must differ.
- Only SHA-256 digests are kept, and they are compared to every stored digest with `MessageDigest.isEqual`, without short-circuit.
- No header, a repeated header, another scheme, a malformed token and a wrong token all get one fixed 401 message.
- The idempotency caller scope is the non-secret principal label (`query-client`).
- Test tokens are random values generated in TestWorld.

DEPENDENCY GRAPH:
- services → core: ports, records, StableIds, config loader, Json.
- services → storage:
  - LocalDynamoDbClient and the Dynamo QueryJob, Idempotency, EvidenceBundle, QuerySession and EvidenceIndex stores
  - RetryPolicy, and S3ObjectStore.MaxProvenanceMetadataChars (to keep the rag metadata cap equal to the S3 cap)
  - for Main only: LoadManifests, TableRowSources, AnalyticsExport, AnalyticsReadModel, LocalAnalyticsGraphStore, LocalResearcherDirectory
- services → rag: CollaborationWorkflow, RuntimeConfig, RuntimeLimits, RuntimePorts, RuntimeClock, AuditStage, RuntimeProvenance, LocalRuleModel.
- Third-party: Pekko HTTP 1.3.0, Pekko 1.7.1, slf4j. upickle comes through core.
- No Hadoop or Spark code. No AWS client is built; real AWS wiring is left as a documented seam in `Backends` and ServiceComposition.

Every downstream port, including the ones the workflow calls, is wrapped in a Resilient* decorator. `textPointerBuckets` is set to `storage.ragBucket` by `runtimeConfigFor`, and the build refuses semantic ports configured with an empty allowlist.

ASSUMPTIONS (not observed):
- That WORKFLOW_FAILED fits 500. A workflow stage failure is internal processing, not a client error.
- That 202 is the right answer for a result that is not ready yet, rather than an error.
- That idempotency keys must be UUIDs, and are lower-cased before hashing. This is stricter than the core grammar; I read human decision 13 as asking for it.
- That depth 1 is the honest neighbourhood bound. Depth > 1 would need a traversal in services, which is refused as 422.
- That the local Main's graph store answers only the Phase 9 queries. LocalAnalyticsGraphStore has no delegate there, so NODE_BY_ID and COAUTHORS_OF_RESEARCHER would return 502 locally. Read from code, not run.
- That `sourceUri` is the item's text pointer. No public URI derivation was invented.

RISKS:
- Port calls cannot be interrupted except the workflow at its job deadline. A timed-out route leaves its call running in the background.
- The job stage shows only QUERY_PLANNER (at start) and AUDIT (at the end). The workflow has no progress callback, which would be a rag item.
- Running work is in memory. After a restart, a running job becomes overdue and reads as TIMED_OUT.
- After a lost idempotency race, or a failed idempotency-record write, the orphaned job is failed on a best-effort basis.
- QueryPlan, as persisted by core, contains the question text, so explain returns it.
- There is no production logback.xml in services main, so the runtime log level is logback's default. This is an open item.
- The timing tests (100-500 ms budgets) passed in two runs in a row; they could flake on a loaded machine.

PROCESS EPISODES (for the human):
- Four PostToolUse formatter-hook blocks happened mid-edit: two in BearerAuth.scala and two in QueryRequest.scala, because I used `given` as a variable name. Each cleared once the follow-up edit finished. Verbatim excerpt: `[error] … BearerAuth.scala:109: error: [dialect scala3] `identifier` expected but `=` found … format-scala: 'sbt services/scalafmtOnly …BearerAuth.scala' failed … Formatting was NOT confirmed. Fix the build or the file and retry.`
- My own mistake: one Bash command contained a stray `rm -f /dev/null`. The permission classifier refused it: "Permission for this action was denied by the Claude Code auto mode classifier. Reason: [Irreversible Local Destruction]." Nothing ran. I relaunched the test script without it, which is the intended command, not a route around the refusal.
- SubagentStop is expected to block on the stale marker (rule 16.6), because Scala sources changed and only `services/test` was run. I have not observed its text before this handback.

MANUAL ACTION REQUIRED:
- Route the two BLOCKED-ON items to their owners.
- documentation-engineer writes docs/services.md (step h) from the tables above.
- docs/runtime-agents.md section 11.1 (the Phase 10 handoff list) is now partly addressed.

BLOCKED-ON OWNER: storage-engineer (primary), domain-engineer

BLOCKED-ON EVIDENCE:
1. storage-engineer:
   - No main-scope ObjectStorePort implementation exists. The grep for `extends ObjectStorePort` in main sources found only S3ObjectStore; FakeS3Client and the rag FakeObjects are test-scope only.
   - The services persist the audit, `query-answer/v1/<queryId>.json` (which core QueryJobResult requires for ANSWERED) and the candidates through that port.
   - So `Main.localObjectStore = None`, and Main exits 2 after every other start-up check, with: "no local object store is available in the storage module's main scope; the services cannot persist audit records or results, so they do not start (step e report, BLOCKED-ON storage-engineer)".
   - Needed: a main-scope in-memory S3Client or ObjectStorePort, as LocalDynamoDbClient was provided. Then Main needs a one-line change.
   - Tests do not depend on it: they wire the rag FakeObjects.
2. domain-engineer:
   - Configuration version 3 has no key for the token environment-variable NAMES (ScholarChainConfig.Keys).
   - The loader refuses every unknown `SCHOLARCHAIN_*` environment variable, so the names cannot use that prefix and are services constants for now.
   - Needed, if wanted: a key such as `services.queryTokenEnvName` and `services.readTokenEnvName`. That would be configuration version 4, a breaking change.

NEXT GATE:
- Orchestrator: route the two BLOCKED-ON items.
- test-engineer (step f) can start now. Call sites tests/ will need (services is on the crossModuleTests classpath as test->test):
  - `ServiceComposition.build(config, runtimeConfig, Backends(graph, directory, llm, objects, dynamoClient, vectors, embedder, texts), BearerAuth.of(Some(q), Some(r)), settings, clock)`, then `.routes.route` for in-process Pekko testkit use.
  - `HttpServer.pekkoConfig(settings, budget)` and `HttpServer.bind(composition, settings.copy(bindPort = 0))` for a real 127.0.0.1 socket.
  - `ServiceComposition.runtimeConfigFor(...)`.
  - `composition.queries.{submit, readJob, jobView, result}`, `composition.resilience.breaker(Downstream.X)`, `composition.metrics`, `composition.close()`.
  - The upickle ReadWriters of QueryResponse, AcceptedResponse, JobView, ErrorBody, EvidenceResponse, GraphNodeResponse, NeighborsResponse, ExplainResponse, HealthResponse, ReadinessResponse and ReadinessFailure.
  - The example files under /Users/roserobot456/Projects/scholar_chain/modules/services/src/test/resources/examples/.
  - The fixtures `TestWorld.harness` (FlakyDynamo, SyncObjects, ExplorableGraph, SlowLlm) and `TestWorld.generatedToken()`.
  - Headers: `Authorization: Bearer`, `Idempotency-Key` (a UUID), `X-Request-Id`, `traceparent`, plus the response headers `X-Request-Id`, `X-Trace-Id`, `Idempotent-Replayed`, `Location`, `Retry-After` and `WWW-Authenticate`.
- Then code-reviewer (S13), then the one full `sbt check` (step i).
