# REST services reference (Phase 10, stage S11, with core, storage, rag, build and test support)

Status: DRAFT for Phase 10, dated 2026-11-11, branch `main`, base commit `c160087` (AUTHOR, `git rev-parse --short HEAD`). The Phase 10 work is UNCOMMITTED, so this file describes the working tree, not a commit. Re-date it when Phase 10 is committed.

Author: documentation-engineer (S19, step h). The author did NOT run `sbt`, any test, the server, or the jar. Every count is quoted from a log under `target/phase10-logs/` or from [STATE.md](agent-runs/phase-10/STATE.md) (the orchestrator's evidence ledger) and is cited. Behaviour statements were checked by reading the Scala source named in each section. Reading source is not executing it.

**No full `sbt check` has run in Phase 10 yet.** The one full check (step i, test-engineer) follows this documentation step (STATE, "Human decisions after review #2"). The marker `.claude/.last-test-run` is stale until then (STATE, step a2). Every per-project result below comes from a single-project run.

**Phase 11 update (2026-11-11, documentation-engineer, step g).** Sections 3.1, 4.4, 6, 8, 14 and 17 were updated for the Phase 11 service repairs D-3 (Pekko header logging) and D-4 (normalized idempotency fingerprint) ([report 12](agent-runs/phase-11/reports/12-service-engineer-d3-d4.md)), the config-echo repair in core that `Main` passes through (D1/D2, [report 09](agent-runs/phase-11/reports/09-domain-engineer-config-echo.md)), the repair review ([report 16](agent-runs/phase-11/reports/16-code-reviewer-repair-review-G1.md)) and human decision 16 ([Phase 11 STATE.md](agent-runs/phase-11/STATE.md)). The Phase 11 changes are still UNCOMMITTED (base commit `5a6f4cc`), and the human gate is open. *Updated 2026-11-11 (step g2):* **the phase's one full `sbt check` has passed**: LOG `check.log` line 3818 `EXIT=0`, line 3816 "Total time: 1611 s (0:26:51.0)"; nine `Tests:` lines, all `failed 0`, 2990 succeeded, 4 canceled. Its services line is line 2690 "Tests: succeeded 79, failed 0, canceled 0, ignored 0, pending 0" and its `crossModuleTests` line is line 3761 "Tests: succeeded 738, failed 0, canceled 0, ignored 0, pending 0" (projects inferred from the `build.sbt` run order; [adversarial-testing.md](adversarial-testing.md) section 3.3). The 4 canceled tests are the AWS-tagged storage integration tests; nothing ran against real AWS. No review verdict is final: the repair reviews G1 and G2 were APPROVE WITH FINDINGS by reading, and the step e2 test tightening ([report 18](agent-runs/phase-11/reports/18-test-engineer-low-test-items.md)) was not reviewed. The author ran no sbt, no test and no server. Phase 11 marks: LOG means a line in `target/phase11-logs/`; REPORT means agent-reported in the named Phase 11 report; SRC and ASSUMPTION as below. The latest `services/test` run: LOG `services-repair.log` line 234 "Tests: succeeded 79, failed 0, canceled 0, ignored 0, pending 0", line 237 `EXIT=0` (79 equals the Phase 10 count, so no module test covers D-3 or D-4; the proving tests are in `crossModuleTests`, LOG `crossmodule-step-e.log` line 1068 "Tests: succeeded 731, failed 0, canceled 0, ignored 0, pending 0", line 1071 `EXIT=0`). **Line references:** the Phase 11 edit inserted one line near the top of `app/QueryService.scala` (SRC, `git diff` hunk `@@ -53,5 +53,6 @@`), so `QueryService.scala` line numbers above line 58 that this file quotes from Phase 10 are one lower than the current file; the author re-checked only the ones changed below. The Phase 11 test and coverage report is [adversarial-testing.md](adversarial-testing.md).

**Phase 13 update (2026-11-13, documentation-engineer, repair round 1, brief [14-18](agent-runs/phase-13/briefs/14-18-repair-round-1.md) section 5).** Phases 10 and 11 are committed (`52eaa35`, `7e07e10`; AUTHOR, `git log`). Base commit is now `29f010a`, and the Phase 13 work is UNCOMMITTED, so the Phase 13 statements below describe the working tree. They correct review findings T2-F1 and T3-F4 ([review-findings.md](agent-runs/phase-13/review-findings.md); reports [12](agent-runs/phase-13/reports/12-code-reviewer-theme2-services-docker.md) and [13](agent-runs/phase-13/reports/13-code-reviewer-theme3-experiments-claims.md)). Sections 4.4, 5, 14, 16, 17.1 and 17.3 changed. Summary: the bind is still loopback by default, and `Main` now has an explicit non-loopback opt-in (`--bind-host <address> --allow-non-loopback-bind`) and a `--uri-prefix-map <from>=<to>` argument. The services module now has 101 tests, and the image was started once in a local container over the fixture export, where it answered a real query. Extra marks for Phase 13: **P13LOG** means a line in `target/phase13-logs/` (file and line given). **SMOKE** means a file in the passing local smoke-run directory `target/smoke-runs/local-20261113T200955Z-37048/`. **STATE13** means [Phase 13 STATE.md](agent-runs/phase-13/STATE.md), where the orchestrator records what it observed. The author ran no sbt, no Docker, no script and no server. Source line numbers marked SRC were read on 2026-11-13 before service-engineer's repair round 1 edits to `Main.scala` and `ServiceSettings.scala` (findings T2-F2, T2-F3, T2-F8). Those edits may move them.

**Phase 13 update, repair round 2 (2026-11-13, documentation-engineer, brief [19-20](agent-runs/phase-13/briefs/19-20-repair-round-2-followups.md) section 2).** This is a resync with service-engineer's repair round 1 ([report 15](agent-runs/phase-13/reports/15-service-engineer-repair1.md)). The author re-read `Main.scala`, `ServiceSettings.scala`, `HttpServer.scala` (the `bind` method only), `BindAndStartSpec.scala` and `UriPrefixMapSpec.scala` on 2026-11-13 after those edits. Every SRC line number below that falls in those files was re-checked then, unless it is marked as a Phase 10 number. Line numbers move with edits, so a citation also names the definition (for example `Main.NonLoopbackWarning`). The services module now has **105 tests in 12 suites** (P13LOG `r1-services-test.log` line 280 `Total number of tests run: 105`, line 281 `Suites: completed 12, aborted 0`, line 282 `Tests: succeeded 105, failed 0, canceled 0, ignored 0, pending 0`, line 285 `EXIT=0`). Sections 0, 4.4, 4.3, 7, 12, 14 and 16 changed. Status of the six service findings ([review-findings.md](agent-runs/phase-13/review-findings.md) section B):

| Finding | What it said | Status |
|---|---|---|
| T2-F2 | the non-loopback warning said "the bearer token is the only gate" | fixed in round 1 (service-engineer, `reports/15`). The warning is now `Main.NonLoopbackWarning` (section 14). Reviewer-unverified until the re-review |
| T2-F3 | stale UNVERIFIED note in the `Main.scala` scaladoc | fixed in round 1 (service-engineer, `reports/15`). The scaladoc now cites `target/phase13-logs/smoke-local-3.log` (SRC `Main.scala` lines 57 to 61). Reviewer-unverified until the re-review |
| T2-F4 | two `UriPrefixMapSpec` tests could pass for the wrong reason | fixed in round 1 (service-engineer, `reports/15`). The spec adds `requireUrisUnderExportRoot()` (SRC `UriPrefixMapSpec.scala` line 180). Reviewer-unverified until the re-review |
| T2-F7 | the tests bind the wildcard | fixed in round 1 by documenting it (service-engineer, `reports/15`). It is accepted, not removed (SRC `BindAndStartSpec.scala` class scaladoc from line 23; `UriPrefixMapSpec.scala` comment at line 310). Reviewer-unverified until the re-review |
| T2-F8 | an empty `--export-dir` was accepted; two more loopback spellings untested | fixed in round 1 (service-engineer, `reports/15`). Every value flag refuses an empty or blank value with exit 2 (section 14). Reviewer-unverified until the re-review |
| T2-F9 | unused `WildcardHosts` | fixed in round 1 (service-engineer, `reports/15`). `ServiceSettings.scala` keeps only `LoopbackHosts` (line 194), and `grep -rn "WildcardHosts" modules tests` printed nothing (AUTHOR). Reviewer-unverified until the re-review |

**Phase 13 update, repair round 3 (2026-11-13, documentation-engineer, brief [24-26](agent-runs/phase-13/briefs/24-26-repair-round-3.md) section 2).** This corrects text made stale by the orchestrator's post-round-2 reruns and records findings N1 to N4 and N6 of the fresh theme 2 re-review ([report 22](agent-runs/phase-13/reports/22-code-reviewer-rereview-theme2-services-build.md)) and finding 1 of the theme 3 re-review ([report 23](agent-runs/phase-13/reports/23-code-reviewer-rereview-theme3-experiments-claims.md)). After repair round 1, `package.sh --allow-dirty` and `smoke-test.sh --local` each ran once more and passed (P13LOG `package.log` line 84 "SCHOLARCHAIN RESULT package.sh OK exit=0 revision=29f010ac17b853f7e6630aa2670913b9d665236d-dirty deployable=false", line 85 `EXIT=0`; P13LOG `smoke-local-4.log` line 49 "SCHOLARCHAIN RESULT smoke-test.sh OK exit=0 mode=local failed_checks=0 passed_checks=11", line 50 `EXIT=0`). `package.log` is overwritten by each run, so it now holds only that fourth run; the earlier runs are recorded only in STATE13. **SMOKE4** means a file in the record directory of that fourth smoke run, `target/smoke-runs/local-20261113T213440Z-87771/` (`smoke-local-4.log` line 13). Sections 14, 16, 17.1, 17.2 and 18 changed. Status of the N findings handled here: N1, N3 and N4 are recorded as open limits in section 17.1, NOT fixed (owners service-engineer and build-engineer); N2 and N6 are corrected in this file only (`Main.scala` text is service-engineer's). Findings N5, N7 and N8 are not in this round (brief 24-26, header).

| Mark | Meaning |
|---|---|
| LOG | quoted from a file in `target/phase10-logs/` (file and line given) |
| STATE | quoted from [STATE.md](agent-runs/phase-10/STATE.md); the step is named. Where STATE says "agent-reported", nobody but the reporting agent observed it |
| REVIEW #1, REVIEW #2 | code-reviewer findings recorded in STATE. Both reviews were by reading only; nothing was executed, and the orchestrator did not re-verify them |
| SRC | read from the source by the author (path given). Not executed |
| AUTHOR | observed by the author with a read-only command (named in place) |
| ASSUMPTION | the author's inference. Not observed |
| UNVERIFIED | not observed by anyone in the record |

Related: [Runtime agents](runtime-agents.md) (the workflow these services run), [Storage](storage.md) (the operational tables and local stores), [Embeddings](embeddings.md), [agent system rules](agents.md), [Phase 10 work order](agent-runs/phase-10/prompt.md), [dependency evidence for the HTTP stack](../reports/dependencies/phase-10-services-http.md).

Source paths below are relative to `modules/services/src/main/scala/scholarchain/services/` unless a full path is given.

## 0. Read this first

1. **Local only.** No AWS resource, no deploy and no paid model call happened in Phase 10 (prompt.md section 8; STATE decision 8). The registry of approved scripts and environments is empty ([agents.md](agents.md) section 8).
2. **No language model.** The composition root wires `LocalRuleModel`, deterministic keyword rules, not a language model (SRC `Main.scala` line 240, in `Main.start`; [runtime-agents.md](runtime-agents.md) section 0 item 1). Every query response carries the note "The language model is the deterministic local rule model, not a hosted model." when that model is wired (SRC `app/QueryService.scala` lines 684 to 685).
3. **Every state store is in memory in the local run.** `Main` wires the storage module's `LocalDynamoDbClient` and `LocalObjectStore`. Jobs, idempotency records, bundles, the evidence index, audits and answers are lost when the process stops (SRC `Main.scala` scaladoc lines 67 to 68, and lines 241 to 242 in `Main.start`; section 14).
4. **Identity confidence is UNCALIBRATED.** `er-researcher-v1` is untuned and unvalidated (prompt.md section 2). Every query response carries an `identityConfidence` object with `calibration` set to the core wire value of `ConfidenceCalibration.Uncalibrated` and the note "Identity confidence is UNCALIBRATED ..." (SRC `app/QueryService.scala` lines 646 to 650, 678 to 680).
5. **Gate status (2026-11-11).** Code review #1 and review #2 both returned APPROVE WITH FINDINGS with no blocking item (STATE). The open findings are recorded as limits by human decision 18 (section 17). The full `sbt check` has not run (above). Gates are not ticked here; the human ticks them.

## 1. Human decisions that shape the services

Option labels as chosen in the dialog (STATE, "Human decisions" and later entries).

| # | Decision |
|---|---|
| 1 | HTTP stack: "Mainstream library (Recommended)". dependency-updater chose Apache Pekko 1.7.1 and Pekko HTTP 1.3.0 |
| 2 | Authentication: "Static bearer token (Recommended)". Environment variable names only; two scopes, read and query |
| 3 | Job and idempotency state: "New core records + ports (Recommended)" |
| 4 | Evidence lookup: "Via persisted bundle (Recommended)" |
| 5 | Sync vs async: "Sync under budget (Recommended)". Budget in configuration, otherwise 202 with a job reference |
| 6 | L3/N1: "Do it first (Recommended)". Core persists the real shown action and a rendered-text hash |
| 7 | Resilience: "Small in-module breaker (Recommended)" |
| 8 to 10 | "Accept all (Recommended)": local only; guard follow-up deferred; no parallel Phase 12 |
| 11 | Pekko HTTP version: "1.3.0 (Recommended)". Keeps `scala3-library` 3.3.7 and lacks the 1.4.x parsing fixes |
| 12 | Vulnerability review: "Accept as incomplete (Recommended)" |
| 13 | Accepts the step b deviations: no idempotency status field, breaking v2 and v3 schema bumps, an unsalted key hash with UUID-like keys required in services |
| 14 | Token environment variable names: "Keep constants (Recommended)". `SC_API_QUERY_TOKEN` and `SC_API_READ_TOKEN` stay services constants; no config v4 |
| 15 | Local Main: "Yes, small storage step (Recommended)" (the storage `LocalObjectStore`) |
| 16 | Parser-level HTTP errors: "Fix in services (Recommended)" |
| 17 | Review #1 fixes: "Fix M1-M5 + L1-L3 (Recommended)". M6, L4 and L6 go to this file as limits |
| 18 | Review #2 open items: "Record as limits (Recommended)", no more code changes. LOW-3 retry signals: "Document only (Recommended)" |

## 2. Route table

SRC `http/RouteTable.scala` lines 23 to 43, with the default values of `RouteTimeouts.default` (SRC `ServiceSettings.scala` lines 35 to 44). Path version is `v1`. A scope of "none" means no authentication.

| Method | Path | Scope | Route timeout (default) |
|---|---|---|---|
| GET | `/healthz` | none | 0: no timeout, no dependency call |
| GET | `/readyz` | none | `readinessMillis` 2,500 ms for the whole check; each probe `readinessCheckMillis` 1,000 ms |
| GET | `/metrics` | read | 0: in-memory counters only |
| POST | `/v1/query` | query | `operations.synchronousDeadlineMs` + `storeCallMillis` (2,000 ms) |
| GET | `/v1/jobs/{jobId}` | read | `jobReadMillis` 2,000 ms |
| GET | `/v1/jobs/{jobId}/result` | read | `jobReadMillis` 2,000 ms |
| GET | `/v1/evidence/{evidenceId}` | read | `evidenceMillis` 3,000 ms |
| GET | `/v1/graph/nodes/{nodeId}` | read | `graphNodeMillis` 3,000 ms |
| GET | `/v1/graph/nodes/{nodeId}/neighbors` | read | `graphNeighborsMillis` 5,000 ms |
| GET | `/v1/explain/{queryId}` | read | `explainMillis` 3,000 ms |

- The `/v1/query` row is the published table value. In the code, admission waits up to `storeCallMillis`, then a synchronous request waits up to `operations.synchronousDeadlineMs` before it answers `202` (SRC `app/QueryService.scala` lines 236 to 264). The Pekko server-level backstop is longer still (section 4.4).
- The routes are thin. Each authenticates, validates its path, header and body values, calls one application service, and maps the result (SRC `http/ApiRoutes.scala` lines 17 to 28). REVIEW #1 verified "thin routes" by reading (STATE).
- Every response, including rejections, exceptions and timeouts, carries `X-Request-Id` and `X-Trace-Id` (SRC `http/ApiRoutes.scala` lines 46 to 71). An inbound request ID is kept only when it is 8 to 64 characters of `[A-Za-z0-9_-]`. The trace ID comes from a well-formed W3C `traceparent` (version 00, not all zeros), else from a well-formed `X-Trace-Id`, else it is generated. A repeated header is not trusted (SRC `http/RequestIds.scala` lines 21 to 71).
- Metrics and log lines use the route TEMPLATE, never the raw path; an unmatched path is labelled `unmatched` (SRC `http/RouteTable.scala` lines 45 to 61).
- A successful replay carries the header `Idempotent-Replayed: true`. A `202` carries a `Location` header with the job link (SRC `http/ApiRoutes.scala` lines 300 to 309, 361).

## 3. Status-code mapping

### 3.1 Every API error code

SRC `api/ApiErrors.scala` lines 12 to 49. Each error body is the typed `ErrorBody`: `code`, `message`, `requestId`, `traceId`, `retryable` (lines 92 to 98). A `message` that is not printable ASCII of at most 300 characters is replaced by "the request failed" (SRC `http/ApiRoutes.scala` lines 382 to 383; `api/ApiErrors.scala` lines 80 to 81). A `401` adds `WWW-Authenticate: Bearer realm="scholarchain"`. Every retryable `503` adds `Retry-After: 1` (SRC `http/ApiRoutes.scala` lines 385 to 389).

| Code | HTTP | Retryable | When (SRC) |
|---|---|---|---|
| `INVALID_ID` | 400 | no | a path ID that is empty, too long (`maxPathIdChars` 512), non-printable, `.`, `..` or has a backslash, or does not match the core ID grammar (`ApiRoutes.scala` 270 to 282); a node ID with no core node shape (`GraphExplorer.scala` 36 to 38) |
| `INVALID_JSON` | 400 | no | a body that is not JSON (`QueryRequest.scala` 67 to 73), or an unreadable entity (`ApiRoutes.scala` 325 to 331) |
| `VALIDATION_FAILED` | 400 | no | an unknown body field, a blank, too long or badly formed question, a bad `mode`, an unknown constraint key (`QueryRequest.scala` 74 to 130); repeated or over-long query parameters (`ApiRoutes.scala` 284 to 289); bad neighbourhood parameters or cursor (`GraphExplorer.scala` 67 to 113); any other rejection (`ApiRoutes.scala` 339 to 345) |
| `MISSING_IDEMPOTENCY_KEY` | 400 | no | `POST /v1/query` with no `Idempotency-Key` (`QueryService.scala` 94 to 95) |
| `INVALID_IDEMPOTENCY_KEY` | 400 | no | more than one key header, or a key that is not a UUID (`QueryService.scala` 98 to 104) |
| `INVALID_HEADER` | 400 | no | declared only. The author's grep of `modules/services/src/main` found no place that emits it (AUTHOR, `grep -rn "ApiErrorCode.InvalidHeader"`) |
| `MALFORMED_REQUEST` | 400 | no | the HTTP parser refused the request (illegal character, malformed request line or header) and the status is not 413, 414 or 431 (`TypedParsingErrorHandler.scala` 46 to 55) |
| `UNAUTHENTICATED` | 401 | no | no, repeated, malformed or unknown bearer token; one fixed message (`BearerAuth.scala` 45 to 59, 79 to 80) |
| `FORBIDDEN` | 403 | no | an authenticated caller without the route's scope (`BearerAuth.scala` 62 to 65) |
| `NOT_FOUND` | 404 | no | no route matches the path (`ApiRoutes.scala` 347 to 349) |
| `JOB_NOT_FOUND` | 404 | no | no job has the ID (`QueryService.scala` 507 to 511) |
| `EVIDENCE_NOT_FOUND` | 404 | no | no persisted bundle holds the evidence ID (`EvidenceService.scala` 46 to 55) |
| `NODE_NOT_FOUND` | 404 | no | `NODE_BY_ID` returned no matching row (`GraphExplorer.scala` 48 to 50) |
| `QUERY_NOT_FOUND` | 404 | no | no persisted audit has the query ID (`ExplainService.scala` 24 to 26) |
| `METHOD_NOT_ALLOWED` | 405 | no | a method the path does not offer (`ApiRoutes.scala` 314 to 321) |
| `IDEMPOTENCY_CONFLICT` | 409 | no | the key was used with a different normalized request: another question or another effective mode (section 8; `QueryService.scala` 148, 696 to 699) |
| `IDEMPOTENCY_KEY_EXPIRED` | 409 | no | the key's record passed its time-to-live but is still stored (`QueryService.scala` 148, 699 to 702) |
| `IDEMPOTENCY_KEY_FAILED` | 409 | no | a REPLAY of a key whose job FAILED or is overdue: the key is spent, send the request again with a new key; no `Retry-After` (review finding M3; `QueryService.scala` 556 to 571, 576 to 589) |
| `LENGTH_REQUIRED` | 411 | no | `POST /v1/query` with a chunked body or no `Content-Length` (`ApiRoutes.scala` 219 to 228) |
| `PAYLOAD_TOO_LARGE` | 413 | no | a body over `maxBodyBytes` (16,384 bytes by default), at the route or at the parser (`ApiRoutes.scala` 229 to 230, 323 to 324, 353; `TypedParsingErrorHandler.scala` 53) |
| `URI_TOO_LONG` | 414 | no | the parser refused the URI (`max-uri-length` 4k) (`TypedParsingErrorHandler.scala` 47) |
| `UNSUPPORTED_MEDIA_TYPE` | 415 | no | a body that is not `application/json` (`ApiRoutes.scala` 231 to 237, 332 to 338) |
| `HEADER_TOO_LARGE` | 431 | no | the parser refused a header or the header block (`TypedParsingErrorHandler.scala` 48 to 52) |
| `UNSUPPORTED_QUERY_CONSTRAINT` | 422 | no | a known constraint name in `constraints` (section 6.1) (`QueryRequest.scala` 117 to 125) |
| `UNSUPPORTED_GRAPH_REQUEST` | 422 | no | neighbourhood `depth` above 1, or a neighbourhood of a non-researcher node (`GraphExplorer.scala` 87 to 94, 118 to 126) |
| `INTERNAL_ERROR` | 500 | no | an unexpected error; a FAILED job with core code `INTERNAL_ERROR` (`QueryService.scala` 694; `ApiErrors.scala` 63) |
| `WORKFLOW_FAILED` | 500 | no | a FAILED job with core code `WORKFLOW_FAILED` (`ApiErrors.scala` 62) |
| `DOWNSTREAM_FAILED` | 502 | no | a store error that is not retryable, or a stored result that is missing or corrupt (`QueryService.scala` 705 to 714) |
| `DOWNSTREAM_UNAVAILABLE` | 503 | yes | a retryable store error or an open breaker (`QueryService.scala` 705 to 707); a FAILED job with core code `DOWNSTREAM_UNAVAILABLE` (`ApiErrors.scala` 61) |
| `SERVICE_BUSY` | 503 | yes | the blocking pool's or the workflow pool's bounded queue is full (`app/Execution.scala` 74 to 88, 139 to 143) |
| `NOT_READY` | 503 | yes | `/readyz` when a probe failed, timed out, was refused, or a breaker is OPEN (`ApiRoutes.scala` 83 to 121) |
| `TIMED_OUT` | 504 | yes | a route whose blocking work did not finish in its timeout (`Execution.scala` 125 to 129); a job past its deadline; the Pekko request timeout (`ApiRoutes.scala` 61 to 63) |

### 3.2 Success statuses

| Status | When (SRC) |
|---|---|
| 200 | every successful read; `POST /v1/query` and `GET /v1/jobs/{jobId}/result` for a SUCCEEDED job, whatever its query outcome (`ApiRoutes.scala` 300 to 302) |
| 202 | `POST /v1/query` with `mode: ASYNC`, or when the workflow outlasts the synchronous budget; `GET /v1/jobs/{jobId}/result` for a job that is ACCEPTED or RUNNING (`ApiRoutes.scala` 303 to 305; `QueryService.scala` 586 to 587) |
| 503 with checks | `/readyz` not ready: the `ReadinessFailure` body is the typed error fields plus the per-downstream checks (`ApiRoutes.scala` 98 to 113) |

### 3.3 FAILED jobs, and LOW-3 (documented only, decision 18)

A FAILED job's HTTP status comes from its core error code (SRC `api/ApiErrors.scala` lines 59 to 64): `TIMED_OUT` 504, `DOWNSTREAM_UNAVAILABLE` 503, `WORKFLOW_FAILED` 500, `INTERNAL_ERROR` 500. Its retry flag comes from core `QueryJobErrorCode.retryable`: true for `TIMED_OUT` and `DOWNSTREAM_UNAVAILABLE`, false for the other two (SRC `modules/core/src/main/scala/scholarchain/core/model/QueryJobs.scala` lines 64 to 90). Core states that a retry needs a NEW idempotency key (same file, lines 60 to 62).

Known wording gap, recorded and not fixed (REVIEW #2 LOW-3, human decision 18 "Document only"):
- The first response to a request whose job FAILED, and the result route for a FAILED job, keep the job's own mapped status, including `retryable: true` and `Retry-After: 1` on a 503. Retrying with the SAME key then gets `409 IDEMPOTENCY_KEY_FAILED`. Only a new key starts a new job.
- `SERVICE_BUSY` says "retry later", with `Retry-After`. Its workflow-pool variant says "retry later with a new idempotency key" (SRC `app/Execution.scala` lines 82 to 86). The key it was sent with is already spent on a FAILED job, so a replay with the same key is `409`.
- A local capacity refusal (the workflow pool was full) is recorded on the job as `DOWNSTREAM_UNAVAILABLE` (SRC `app/QueryService.scala` lines 285 to 288).
- STATE (step e review fixes) also records that the result route for a FAILED job keeps its original mapping, including `Retry-After`, and that the service-engineer suggested the human may want it aligned. It was not changed.

## 4. Timeout policy, retries and the circuit breaker

### 4.1 Two budgets from configuration

Both are core configuration version 3 keys and have no built-in default: every key is required (SRC `modules/core/src/main/scala/scholarchain/core/config/ScholarChainConfig.scala` lines 86 to 108, 154 to 168).

| Key | Meaning | Rule enforced by the loader |
|---|---|---|
| `operations.synchronousDeadlineMs` | a `POST /v1/query` whose workflow has not finished within it is answered `202` and the job keeps running | positive |
| `operations.jobDeadlineMs` | the deadline of a job, from its creation (`QueryJob.deadlineAt`) | positive, and at least `synchronousDeadlineMs` (lines 645 to 657) |

At `jobDeadlineMs` a job that has not finished is written FAILED with `TIMED_OUT`, its workflow thread is interrupted, and a result that arrives later is not recorded (SRC `app/QueryService.scala` lines 60 to 63, 290 to 296). A SUCCEEDED write after the deadline is refused and recorded as FAILED with `TIMED_OUT` (review finding L1; lines 444 to 457). A reader treats a non-terminal job past its deadline as FAILED with `TIMED_OUT` (`JobView.state`; lines 516 to 530).

The composition root also bounds the runtime: `queryDeadlineMillis` (no new graph call after it) is the smaller of the rag default and `operations.jobDeadlineMs`, and the per graph call timeout is the smaller of the rag default and `neptune.queryTimeoutMs` (SRC `ServiceComposition.scala` lines 104 to 120). The F9 test "should bound an unbounded shortest-path traversal inside the workflow by the job deadline (F9)" passed on fakes (LOG `services-review-fix.log` line 184).

The test configuration sets `synchronousDeadlineMs = 15000` and `jobDeadlineMs = 120000` (SRC `modules/core/src/test/resources/config/scholarchain-test.conf` lines 72 and 75). Those are test fixture values, not a deployment decision. No deployment configuration exists.

### 4.2 Per-route timeouts

Section 2. A route timeout is a ceiling on the time a route waits before it answers `504 TIMED_OUT`. Each value must be in [1, 60000] ms, and `readinessCheckMillis` must not exceed `readinessMillis` (SRC `ServiceSettings.scala` lines 16 to 32).

**A running port call is not interrupted.** When a route times out, the call it started finishes in the background and its result is dropped. Only the query workflow is interrupted, at its job deadline (SRC `ServiceSettings.scala` lines 9 to 11; `app/Execution.scala` lines 100 to 106). Work that has not started is removed from the queue and never runs (review finding M1, same lines).

### 4.3 Retries, breakers, pools

| Policy | Default | SRC |
|---|---|---|
| Retries | idempotent reads only, `maxReadAttempts` 2 (bound [1, 3]), fixed backoff `backoffMillis` 25 ms, only on a retryable error that is not an open breaker. Writes are never retried by services, and the storage adapters are built with `RetryPolicy.none` | `ServiceSettings.scala` 67 to 81; `resilience/Resilience.scala` 126 to 141; `ServiceComposition.scala` 183 to 185 |
| Breaker | one per downstream, 12 downstreams. `failureThreshold` 5 consecutive failures opens it; OPEN for `openMillis` 5,000 ms; HALF_OPEN lets `halfOpenTrials` 1 call through; a trial success closes it, a trial failure reopens it | `ServiceSettings.scala` 47 to 65; `resilience/Resilience.scala` 9 to 22; `resilience/CircuitBreaker.scala` 33 to 168 |
| What counts as a failure | a transient, limit-exceeded or unclassified store error, an exception, an abandoned call (its route or probe gave up), and a half-open trial older than `openMillis`. A missing element or a refused condition is an answer, not a failure | `resilience/Resilience.scala` 78 to 84; `resilience/CircuitBreaker.scala` 42 to 49 |
| Blocking pool | `blockingThreads` 16, bounded queue `blockingQueue` 64; full queue is `503 SERVICE_BUSY` | `ServiceSettings.scala` 254 to 255 (`ServiceSettings.default`); `app/Execution.scala` 59 to 60 |
| Workflow pool | `workflowThreads` 4, bounded queue `workflowQueue` 16; full queue is `503 SERVICE_BUSY` | `ServiceSettings.scala` 252 to 253 (`ServiceSettings.default`); `app/Execution.scala` 62 to 63 |
| Timer | one scheduler thread for route timeouts and job deadlines | `app/Execution.scala` 65 to 66 |

The 12 downstreams: `graph`, `researcher-directory`, `vector-store`, `embedder`, `text-objects`, `result-objects`, `evidence-bundles`, `query-sessions`, `evidence-index`, `query-jobs`, `idempotency`, `language-model` (SRC `resilience/Resilience.scala` lines 9 to 22). An open breaker refuses a call at once with a retryable error whose detail is "circuit open" (lines 72 to 76).

### 4.4 Pekko HTTP server settings and parser limits

SRC `HttpServer.scala` lines 35 to 70 (line numbers re-checked 2026-11-11). No `application.conf` or system property is read; the configuration is these keys over Pekko's reference configuration.

| Setting | Value |
|---|---|
| `enable-http2` | off |
| `server-header` | empty (no `Server` header) |
| `request-timeout` | the longest of (`synchronousDeadlineMs` + 2 × `storeCallMillis`) and every route timeout, plus 5,000 ms |
| `idle-timeout` | 60 s |
| `max-connections` | 256 |
| `parsing.max-content-length` | `maxBodyBytes` (16,384 by default, bound [1024, 1048576]) |
| `parsing.max-uri-length` | 4k |
| `parsing.max-header-value-length` | 4k |
| `parsing.max-header-count` | 64 |
| `verbose-error-messages` | off |
| `parsing.error-handler` | `TypedParsingErrorHandler`: a request the parser refuses gets the typed error body with GENERATED request and trace IDs; the parser's own text is never rendered or logged (human decision 16; SRC `http/TypedParsingErrorHandler.scala` lines 18 to 75) |
| `pekko.http.server.parsing.illegal-header-warnings` and `pekko.http.parsing.illegal-header-warnings` | off (Phase 11, D-3) |
| `pekko.http.server.parsing.error-logging-verbosity` and `pekko.http.parsing.error-logging-verbosity` | off (Phase 11, D-3) |
| `pekko.http.server.log-unencrypted-network-bytes` | off (already Pekko's default; now explicit) |
| `pekko.loglevel`, `pekko.stdout-loglevel` | `WARNING` (unchanged) |

**Pekko configuration and logging (Phase 11, finding D-3; SRC `HttpServer.scala` lines 16 to 23 and 62 to 66).** In Pekko HTTP 1.3.0 a request header that cannot be parsed into its modeled class, for example a malformed `Authorization: Bearer ...`, is kept as a raw header and, with Pekko's defaults (`illegal-header-warnings = on`, `error-logging-verbosity = full`), logged at WARNING with the parser's error line, which holds the header value. Both settings are now off, for the server section and the shared parsing section, so no parser warning is logged; the request itself is handled as before. Parser REFUSALS are still answered by `TypedParsingErrorHandler` with typed bodies, and it logs only the status and the generated IDs.
- Evidence that the default leaked the value is EXECUTED, not only read: test-engineer's control test, which puts Pekko's default parsing settings back, captured on Pekko's event bus "Illegal header: Illegal 'authorization' header: Invalid input '{', expected WSP, CRLF, ..." (REPORT 15, `PekkoHeaderLoggingAdversarialSpec` :199; LOG `crossmodule-step-e.log` line 775: "marker lines: pekko bus 1, logback 0, stdout/stderr false; first pekko line: ... Illegal header: Illegal 'authorization' header: Invalid input '{', expected WSP, CRLF,"). The repaired production configuration logged no malformed `Authorization` value anywhere in the same harness (REPORT 15, :185, PASS in the 731 run).
- What was not checked: Pekko behaviour for malformed header types other than `Authorization` (report 16, "not verifiable by reading"); Pekko is still not routed through SLF4J, and the test captured Pekko through a test-registered `pekko.loggers` actor (REPORT 15). Turning off `error-logging-verbosity` also hides harmless parser diagnostics from operators (REPORT 12).

**The bind rule (Phase 13).** The default bind host is `127.0.0.1` (SRC `ServiceSettings.scala` line 248, `ServiceSettings.default`). Without the opt-in, `bind` refuses any host that is not exactly the string `127.0.0.1`, `::1` or `localhost` (`ServiceSettings.LoopbackHosts`, line 194), and that includes the wildcards `0.0.0.0` and `::`. With `allowNonLoopbackBind`, which `Main` sets only for the switch `--allow-non-loopback-bind`, the host must be a LITERAL IPv4 or IPv6 address. Host names are refused, so no DNS lookup is made, and a loopback address together with the opt-in is refused too. No refusal message repeats the host (SRC `ServiceSettings.scala` lines 213 to 218, `literalAddress`, and lines 221 to 241, `bindErrors`; `HttpServer.scala` lines 72 to 84, where `bind` checks the rule again). *Repair round 1 (T2-F8):* the spellings `0:0:0:0:0:0:0:1` and `::ffff:127.0.0.1` are now tested. With the opt-in they are refused as loopback, and without it they are refused because they are not one of the three exact strings (Phase 13 report 15, agent-reported; SRC `BindAndStartSpec.scala` lines 126 to 127). Tests: "should accept only loopback hosts by default, wildcards and other addresses included", "should with the opt-in, accept literal non-loopback addresses and refuse names and loopback" and "should refuse a wildcard without the opt-in and serve on it with the opt-in" (P13LOG `r1-services-test.log` lines 245, 246 and 248). The opt-in serves plain HTTP with no TLS. `/healthz` and `/readyz` need no token (section 2), and `/readyz` can open breakers (section 17.1 item 4). So with the opt-in, the bearer token does not gate every route: anyone who can reach the address can call those two routes without a token. Who can reach the address is then the deployer's decision. Section 17.1 still blocks any exposure beyond host loopback or a private network.

## 5. Dependency graph

**Project dependencies** (SRC `build.sbt` lines 296 to 330): `services` depends on `core`, `storage` and `rag` (compile and test configurations). It is the only composition root ([CLAUDE.md](../CLAUDE.md), module boundaries). STATE (step e) records an orchestrator grep that found no spark, hadoop or entity-resolution import in `modules/services/src`; REVIEW #1 verified module boundaries by reading.

```text
services ──> core
   │ ──────> storage ──> core
   └───────> rag ──────> core
```

**Third-party libraries added in Phase 10** (SRC `build.sbt` lines 314 to 324; versions from SRC `project/dependency-ledger.properties` lines 156 and 166):

| Artifact | Version | Scope |
|---|---|---|
| `org.apache.pekko` `pekko-actor` | 1.7.1 (`pekko.version`) | Compile |
| `org.apache.pekko` `pekko-stream` | 1.7.1 | Compile |
| `org.apache.pekko` `pekko-http` | 1.3.0 (`pekko.http.version`) | Compile |
| `org.apache.pekko` `pekko-http-testkit` | 1.3.0 | Test |
| `org.apache.pekko` `pekko-stream-testkit` | 1.7.1 | Test |
| `org.apache.pekko` `pekko-testkit` | 1.7.1 | Test |

JSON is `upickle`, the single JSON library (SRC `api/ApiModels.scala` lines 15 to 16; the dependency report section 7 says no Pekko JSON module is added). Existing `services` dependencies kept: `slf4j-api`, `logback-classic` (Runtime) and `hadoop-client-runtime` (Runtime) (SRC `build.sbt` lines 305 to 313).

Build evidence: `a2-build.log` ends `EXIT=0` (LOG line 583). STATE step a2 records the orchestrator's reading: 0 `[error]` lines, `scala3-library_3` 3.3.7 selected over 3.3.1 and 3.3.6, `config` 1.4.9 over 1.4.5, and `services/assembly` built `scholarchain-services.jar`. *Phase 13:* the fat jar has since started inside the local image, whose entrypoint is `java ... -jar /app/scholarchain-services.jar` (SRC `packaging/Dockerfile` line 38), and it answered the local smoke checks (section 14). That run used a dirty-tree build and is not release evidence.

## 6. Request contract of `POST /v1/query`

SRC `api/QueryRequest.scala`.

```json
{ "question": "<1 to maxQuestionChars characters>", "mode": "AUTO" | "ASYNC", "constraints": {} }
```

- `mode` and `constraints` are optional; `mode` defaults to `AUTO` (absent or `null` both give `AUTO`, SRC line 100). `AUTO` waits up to the synchronous budget; `ASYNC` returns `202` at once.
- Since Phase 11 the validated request is `QueryRequest(question, mode)`: the question and the effective mode. The earlier field holding the whole parsed body is removed (SRC lines 11 to 28; REPORT 12). Constraints are not kept, because a valid body can hold only absent, `null` or `{}` constraints (section 6.1).
- `maxQuestionChars` is the runtime limit (rag default 2,000, [runtime-agents.md](runtime-agents.md) section 6.3), counted in code points. Control, format (bidi, invisible), unassigned, surrogate, private-use and line or paragraph separator characters are refused (lines 59 to 65, 86 to 98).
- No part of the body is echoed in an error.
- The request also needs `Content-Type: application/json`, a `Content-Length` (chunked is `411`), a body of at most `maxBodyBytes`, a bearer token with the `query` scope, and exactly one `Idempotency-Key` holding a UUID (section 8).

### 6.1 Constraints are refused

The workflow takes the question only, so no structured constraint can be honoured in this API version. A known constraint name (`yearFrom`, `yearTo`, `windowId`, `topicTerms`, `institutionTerms`, `venueTerms`, `researcherIds`) is `422 UNSUPPORTED_QUERY_CONSTRAINT`, naming only the known names given; any other key is `400` (SRC lines 38 to 55, 107 to 128). An empty `constraints` object is accepted, and so are an absent or `null` one.

## 7. Authentication

SRC `http/BearerAuth.scala`, `ServiceSettings.scala`, human decisions 2 and 14.

- **Method:** a static bearer token in `Authorization: Bearer <token>`. Two tokens. The query token grants `query` and `read`; the read token grants `read` only, so query implies read (lines 9 to 13, 24 to 26, 69 to 70).
- **Where the values come from:** the process environment, read once at start-up by NAME. The names are services constants `SC_API_QUERY_TOKEN` and `SC_API_READ_TOKEN` (SRC `ServiceSettings.scala` lines 244 to 245, `QueryTokenEnv` and `ReadTokenEnv`, re-read in Phase 13 round 2), by human decision 14. Configuration version 3 has no key for them. They may not start with `SCHOLARCHAIN_`, because the core configuration loader refuses unknown `SCHOLARCHAIN_*` variables (lines 86 to 93, 159 to 165). No token value is in any file, log line, response or error message (`BearerAuth.scala` lines 28 to 31). A deployed value would come from AWS Secrets Manager ([agents.md](agents.md) section 12); no deployment exists.
- **Storage of the tokens:** only their SHA-256 digests are kept (lines 30 to 31, 82 to 83, 120).
- **Comparison:** the presented token is hashed and compared with EVERY stored digest by `MessageDigest.isEqual`, with no short circuit (lines 32 to 35, 51 to 56).
- **Shape:** a token must be 32 to 512 characters of the RFC 6750 `b64token` alphabet (lines 72 to 77, 92 to 95). The minimum exists so that a placeholder such as `changeme` can never authenticate.
- **Start-up refusal:** the server refuses to start with no token, a malformed token, or two equal tokens; the message names the variables, never a value (lines 105 to 136). At least one token is required.
- **Failures:** no header, a repeated header, another scheme, a malformed or unknown token are all `401` with the one message "a valid bearer token is required" (lines 40 to 44, 79 to 80). A missing scope is `403`.
- **Unauthenticated routes:** `/healthz` and `/readyz` (section 2). See limit MEDIUM-2 in section 17.
- `Principal.label` (`query-client` or `read-client`) is a fixed non-secret name and is the idempotency caller scope (lines 15 to 20, 69 to 70).

Tests: "should map the query token to both scopes and the read token to read only", "should refuse everything else with one fixed 401 that names no value", "should refuse to start without a token, with a placeholder, or with equal tokens, naming no value" (LOG `services-review-fix.log` lines 45 to 47); "should refuse a request without valid credentials with 401 and a bearer challenge" and "should refuse the read scope on POST /v1/query with 403, and allow it on reads" (lines 34 to 35).

## 8. Idempotency

SRC `app/QueryService.scala` lines 48 to 64, 86 to 230; core `IdempotencyRecord` (SRC `modules/core/src/main/scala/scholarchain/core/model/QueryJobs.scala` lines 418 to 538).

- **The key:** exactly one `Idempotency-Key` header holding a UUID (8-4-4-4-12 hex digits). It is lower-cased and never echoed, logged or stored. UUID keys are required because the stored key hash is unsalted (human decision 13; lines 88 to 105).
- **What is stored:** the key hash `StableIds.idempotencyKeyHash(SUBMIT_QUERY, principal label, key)` and the request fingerprint. No raw key, no body and no status: the job holds the state (core lines 460 to 516). Records are immutable, written put-if-absent only, and must expire (`expiresAtEpochSeconds` = creation + `operations.idempotencyTtlSeconds`).
- **The fingerprint covers the normalized request, not the raw body (Phase 11, finding D-4; updated 2026-11-11).** It is `IdempotencyRecord.fingerprintOf(request.fingerprintSource)` (SRC `app/QueryService.scala` line 132), where `fingerprintSource` is `{"question": <question exactly as sent>, "mode": <effective mode, AUTO filled in when absent or null>, "constraints": {}}` (SRC `api/QueryRequest.scala` lines 18 to 27). Core's `fingerprintOf` canonicalizes (sorted keys, compact) and hashes it, unchanged by Phase 11 (REPORT 12). Consequences:
  - These bodies are the SAME request and replay one job under one key: mode absent, `null` or `"AUTO"`; constraints absent, `null` or `{}`; in any key order and with any whitespace.
  - A different question, or a different effective mode (`ASYNC` versus `AUTO` or absent), under the same key is `409 IDEMPOTENCY_CONFLICT`.
  - The question is not trimmed or case-folded, so `"q"` and `"q "` conflict.
  - Before Phase 11 the fingerprint covered the parsed body, so `{"question":"q"}` and `{"question":"q","mode":"AUTO"}` conflicted (review report 06, D-4).
  - Proving test (REPORT 15, PASS in the 731 run): `IdempotencyFingerprintAdversarialSpec` :49 (six default-equivalent bodies, each tried first, replay one job with `Idempotent-Replayed: true` and no second planner call); :71 (different question, `ASYNC` versus `AUTO`, `"q "` versus `"q"` give 409) is a guard that the old code also passed.
  - Upgrade note (REPORT 12): an idempotency record written by the Phase 10 code holds a raw-body fingerprint, so a retry across an upgrade with a body that differs only by defaults could conflict once. No deployed store exists.
- **Decision** (`IdempotencyRecord.decide`, core lines 521 to 537):

| Stored record | Result |
|---|---|
| none | new query ID, new job (ACCEPTED, put-if-absent), the record (put-if-absent), and the workflow started in the same admission step (review finding M4) |
| same key, same fingerprint, job not failed | replay: the same job's current answer (`200`, `202`) with `Idempotent-Replayed: true`; the workflow is not run again |
| same key, same fingerprint, job FAILED or overdue | `409 IDEMPOTENCY_KEY_FAILED` (review finding M3) |
| same key, different fingerprint or operation | `409 IDEMPOTENCY_CONFLICT`; nothing of the stored request is revealed |
| record past its time-to-live but still stored | `409 IDEMPOTENCY_KEY_EXPIRED`; the record is never overwritten |

- **Race:** of two requests with one new key, exactly one record put is INSERTED. The loser fails its own unreferenced job ("Superseded by a concurrent request"), reads the winner's record and decides again; it never starts a workflow (lines 207 to 227). Test: "should give two racing requests with one key one job" (LOG `services-review-fix.log` line 188).
- **Configuration rule:** `operations.idempotencyTtlSeconds` must not exceed `operations.queryJobTtlSeconds`, so a replay always finds its job (SRC `ScholarChainConfig.scala` lines 658 to 664).
- **Retried store puts:** an UNCHANGED outcome on the job or key put is accepted as this very item already stored (review finding L2; lines 178 to 180, 433 to 440).

## 9. Job lifecycle

Core `QueryJob` (SRC `modules/core/src/main/scala/scholarchain/core/model/QueryJobs.scala` lines 28 to 54, 194 to 245).

| State | Shape | Moves to |
|---|---|---|
| `ACCEPTED` | no stage, result, error or completion time | RUNNING, SUCCEEDED or FAILED |
| `RUNNING` | the current stage | RUNNING (a later stage), SUCCEEDED or FAILED |
| `SUCCEEDED` | a result whose outcome is not FAILED, a completion time | terminal |
| `FAILED` | an error code and message, a completion time; a result only when the workflow recorded one | terminal |

- SUCCEEDED means the workflow recorded a result, WHATEVER the query outcome: `ABSTAINED_IDENTITY`, `ABSTAINED_EVIDENCE` and `REJECTED_PLAN` are successful jobs whose result says the query was not answered (core lines 34 to 37).
- Every update is a revisioned put-if-revision-matches write, checked against core's transition rules before the write (SRC `modules/storage/src/main/scala/scholarchain/storage/dynamodb/DynamoOperationalStore.scala` lines 452 to 482).
- Job items carry `expiresAtEpochSeconds` = creation + `operations.queryJobTtlSeconds` (SRC `app/QueryService.scala` line 172).
- **Stage:** the service records only `QUERY_PLANNER` when the workflow starts and `AUDIT` when a job SUCCEEDED; the workflow exposes no per-stage progress (SRC `api/ApiModels.scala` lines 77 to 79; `app/QueryService.scala` lines 304 to 306, 461 to 465).
- **Job error codes** (core lines 64 to 90): `TIMED_OUT` (retryable), `DOWNSTREAM_UNAVAILABLE` (retryable), `WORKFLOW_FAILED`, `INTERNAL_ERROR`. A FAILED workflow outcome is `DOWNSTREAM_UNAVAILABLE` when a downstream failed or its breaker was open during the run, else `WORKFLOW_FAILED` (SRC `app/QueryService.scala` lines 347 to 350).
- **Fail closed for ANSWERED (review finding M5):** an ANSWERED result whose audit is not complete (`AuditWrite.complete`) or whose evidence index was not fully written (`AuditWrite.indexPersisted`) is recorded FAILED with `DOWNSTREAM_UNAVAILABLE`, and no answer is returned (lines 354 to 368). This applies to ANSWERED only (limit LOW-7, section 17).
- **The answer object** is written put-if-absent to `query-answer/v1/<queryId>.json` in the audit bucket. It is the canonical JSON of the `AnswerResponse`, so its content hash equals the audit's answer hash, and it is checked on read (SRC `app/ResultStore.scala` lines 9 to 107). Abstention candidates go to `query-resolutions/v1/<queryId>.json`.
- `GET /v1/jobs/{jobId}` returns `state` (what a client should act on), `recordedState`, `stage`, the timestamps, `deadlineAt`, `overdue`, the error, a result summary (outcome, bundle ID, answer hash, whether the answer and audit were stored) and links. The stored object pointers are not returned (SRC `api/ApiModels.scala` lines 57 to 98).

## 10. Evidence lookup path

Human decision 4. SRC `app/EvidenceService.scala`; core `EvidenceIndex` (SRC `modules/core/src/main/scala/scholarchain/core/model/QueryJobs.scala` lines 540 to 646).

```text
GET /v1/evidence/{evidenceId}
  -> EvidenceIndexStore.bundlesOf(evidenceId, maxBundlesPerEvidence + 1)   (one bounded partition read)
  -> EvidenceBundleStore.byBundleId(entry.bundleId)                        (per entry, at most 10)
  -> EvidenceIndex.againstBundle(entry, bundle)                            (same bundle and query, item present, same type)
  -> the item FROM THE PERSISTED BUNDLE
```

- An evidence ID is content derived and names no query, and a bundle ID is a hash of its item IDs, so neither can be derived from the other. The index is a separate table, and `EvidenceItem` and `EvidenceBundle` are unchanged on the wire (core lines 545 to 551).
- rag writes the index entries after the bundle and before the audit, without a time-to-live (SRC `modules/rag/src/main/scala/scholarchain/rag/runtime/AuditStage.scala` lines 358 to 387, 410 to 421; [runtime-agents.md](runtime-agents.md) section 9).
- An entry whose bundle is absent is missing evidence and is skipped, never reconstructed. With no bundle found, the answer is `404 EVIDENCE_NOT_FOUND`, or the store error when a bundle read failed (SRC `app/EvidenceService.scala` lines 9 to 58).
- The response holds the evidence ID, type, anchor, source version, ordinal, content hash, score with its meaning, work IDs, graph path, `textPointer`, `sourceUris`, `supportingContent` (whole, or absent with `supportingContentOmitted: true` when longer than `maxEvidenceTextChars` 4,000: an excerpt is never cut), source records, provenance, bundle ID, query ID and the bundle count (SRC `api/ApiModels.scala` lines 144 to 186).
- `sourceUris` are derived only from record identifiers with a public resolver: a DBLP key, a normalized Crossref DOI, an arXiv identifier, an ORCID iD with a valid check digit. A snapshot-level `j09-export:<run>` reference gets none (review finding L3; SRC `api/ApiModels.scala` lines 188 to 220).

## 11. Explain and audit

SRC `app/ExplainService.scala`; core `QueryAudit` version 2 and `ClaimAuditEntry` (SRC `modules/core/src/main/scala/scholarchain/core/model/RuntimeAgents.scala` lines 1180 to 1265).

`GET /v1/explain/{queryId}` reads the persisted audit object `query-audit/v1/<queryId>.json` and the score components of its persisted bundle. It returns only what was persisted when the query ran.

**What is returned:** the outcome, timestamps and latency, the validated `QueryPlan`, the stages executed and per-stage latency, prompt versions, model versions, metric versions, resolved researcher IDs, the bundle ID and evidence IDs, per-item score components, graph-run IDs, counters (model calls, input and output tokens, evidence, resolved and unresolved names, graph runs, claims, claims shown), the verifier version, the claim count per status, the per-claim entries, the model call records, the answer hash, provenance and fixed notes (SRC `app/ExplainService.scala` lines 30 to 80).

**Per-claim entries (QueryAudit v2):** for each drafted claim, its ID and draft ordinal, status, the action the answer actually applied (`KEPT`, `WEAKENED`, `LABELLED` or `REMOVED`), the hash of the model's drafted text, and, when shown, the hash of the shown text and its answer ordinal. Hashes only, never text (core lines 1182 to 1207). The endpoint does not re-verify claims.

**What is NOT persisted, so never returned:** the model's text (hash only), the shown claim text (the answer object holds it), check details, the in-memory verification report and draft, and any hidden reasoning. No field of the audit carries model output text (SRC `app/ExplainService.scala` lines 12 to 15, 91 to 97).

**What IS returned that a reader may not expect:** the question text, because the persisted `QueryPlan` holds `question` (SRC `modules/core/src/main/scala/scholarchain/core/model/Runtime.scala` lines 470 to 482). REVIEW #1 L6 recorded this, and it is accepted as a limit (section 17).

The explain view reports the audit, not the job: the note says "a job can have FAILED (for example TIMED_OUT) although its audit records an outcome; the job and its result route are authoritative for the result" (review finding L1; SRC lines 85 to 89). An audit in the version 1 schema is refused by the core decoder, which surfaces as `502 DOWNSTREAM_FAILED` (REVIEW #1 L6, via `LoadFailure.Corrupt`, SRC `app/ResultStore.scala` lines 98 to 106 and `app/QueryService.scala` lines 710 to 714).

## 12. Graph exploration bounds

SRC `app/GraphExplorer.scala`.

- Every read is one reviewed named template of the core graph port built with `GraphRead.of`; no query text exists in services, and request values are bound parameters only (lines 13 to 25).
- `GET /v1/graph/nodes/{nodeId}`: `NODE_BY_ID`, one row; columns shown are `nodeLabel`, `contentHash`, `sourceRunId`, `provenanceDepth` (lines 40 to 56, 179 to 180).
- `GET /v1/graph/nodes/{nodeId}/neighbors`: `COAUTHORS_OF_RESEARCHER` for one researcher and one window, one read bounded by `neighborScanLimit` 1,000 rows (lines 115 to 158).
  - Parameters: `windowId` (default: the configured window), `depth`, `edgeTypes`, `limit`, `cursor`; any other is `400` (line 185).
  - `depth` must be 1. Depth above 1 is `422 UNSUPPORTED_GRAPH_REQUEST`, because it would need a reviewed traversal template (lines 84 to 95; `ServiceSettings.scala` lines 172 to 173 and the default at line 262, re-read in Phase 13 round 2).
  - `edgeTypes` allowlist: `COAUTHORED_WITH` only (line 183).
  - `limit`: default 20, maximum 50 (`ServiceSettings.scala` lines 259 to 260, re-read in Phase 13 round 2).
  - Researcher nodes only; another node type is `422` (lines 118 to 126).
  - Order: coauthor ID in unsigned UTF-8 order. Cursor: URL-safe base64 of `v1|<windowId>|<last coauthor ID>`, at most 400 characters, checked against the request's window (lines 160 to 194). The cursor is not signed, so it is not tamper-evident (section 17).
  - The response says whether the underlying read was truncated.

## 13. Operations endpoints

- `GET /healthz`: liveness of this process only; calls no dependency; `{"status":"ok"}` (SRC `http/ApiRoutes.scala` lines 77 to 82).
- `GET /readyz`: ready when every probed downstream answers and no breaker is OPEN. Each probe is a cheap read through its breaker with a probe identifier that nothing writes. The model and the embedder are not probed (a call would cost); only their breaker state is shown. A check shows a name, `ok`, `failed`, `timed-out`, `still-running` (no second probe is queued while one runs, review finding M1), `busy` or `not-probed`, plus the breaker state, never an error detail (SRC `app/Operations.scala` lines 12 to 70; `ServiceComposition.scala` lines 77 to 83, 239 to 261).
- `GET /metrics` (read scope): Prometheus text with `scholarchain_http_requests_total` by route template and status, `scholarchain_http_request_duration_ms` histogram, `scholarchain_breaker_state` (0 closed, 1 open, 2 half-open) and `scholarchain_breaker_rejections_total` per downstream, and `scholarchain_workflow_refusals_total` (SRC `app/Operations.scala` lines 72 to 138). Labels are route templates and fixed names only. See LOW-2 in section 17 for the last metric.
- Logging: one line per request with the route template, status, latency and the two IDs; never a body, header value, path value or token (SRC `http/ApiRoutes.scala` lines 22 to 27, 53 to 56). No production `logback.xml` exists (STATE step e, agent-reported; AUTHOR, `find modules/services` lists only `src/test/resources/logback-test.xml`).

## 14. Local composition root and `Main`

SRC `ServiceComposition.scala`, `Main.scala`.

**What `ServiceComposition` builds** (lines 58 to 276): every downstream behind its breaker; the storage DynamoDB adapters for jobs, idempotency, bundles, sessions and the evidence index over the given `DynamoDbClient` with no adapter retry; rag's `CollaborationWorkflow` over those ports; the result store, metrics, readiness probes and routes. It sets `textPointerBuckets` to `{storage.ragBucket}`, the audit bucket to `storage.ragBucket`, and `maxAuditProvenanceChars` to the S3 adapter's cap (lines 85 to 140), closing [runtime-agents.md](runtime-agents.md) section 11 items 9 and 10 for the composition root. Vectors, embedder and texts must be configured together or not at all (lines 143 to 155). The cloud seam is `Backends`; no AWS client is built in this module (lines 30 to 56).

**What `Main` starts** (`object Main`, SRC `Main.scala` lines 70 to 317, re-read in Phase 13 round 2):

```text
--export-dir <load-manifest directory> --spark-run <run ID> [--port <n>]
  [--bind-host <address> [--allow-non-loopback-bind]] [--uri-prefix-map <from>=<to>]
```

(Phase 13 usage, SRC `Main.scala` scaladoc lines 23 to 26 and the `Main.Usage` string at lines 81 to 85.)

- Required: `--export-dir` and `--spark-run` (a valid run ID); `--port` defaults to 8080, in [0, 65535] (SRC `Main.scala` lines 144 to 155, in `Main.parseArgs`). Also required: the ScholarChain configuration (`SCHOLARCHAIN_CONFIG_FILE` and the `SCHOLARCHAIN_*` variables) and at least one token variable (section 7).
- *Phase 13, parsing.* Parsing is strict. Every argument must be a known flag, each flag may appear at most once, and a value flag needs a value that does not start with `--`. A refusal names flags only and never repeats an argument (SRC `Main.parseArgs`, `Main.scala` lines 117 to 168). *Repair round 1 (T2-F8):* an empty or blank value of any value flag (`--export-dir`, `--spark-run`, `--port`, `--bind-host`, `--uri-prefix-map`) is refused with "`<flag>` has an empty value" (SRC `Main.scala` line 133; value flags at lines 87 to 88). Every start-up refusal that `Main.start` returns as a `Left`, this one included, exits with code 2 (`Main.UsageExitCode`). An exception thrown during start-up does not; see the G1-1 item below and section 17.1 item 9. Tests: "should refuse unknown, repeated and valueless arguments without repeating any argument", "should refuse an empty or blank value of every value flag (review finding T2-F8)" and "should exit with code 2 on an empty --export-dir, before reading configuration or the export" (P13LOG `r1-services-test.log` lines 252, 253 and 257).
- *Phase 13, `Main.launch` (repair round 1).* `Main.launch` (SRC `Main.scala` lines 287 to 303) runs `Main.start`, writes the "not started" line, or the "listening" line and, after a non-loopback bind, the warning, to an injected writer, and returns `Left(2)` for a refusal. `Main.main` only calls `launch`, then exits with the code or adds the shutdown hook (lines 305 to 316). The signature of `Main.start` is unchanged (lines 206 to 211), so its callers in `tests/` were not changed (report 15, agent-reported).
- *Phase 13, `--uri-prefix-map <from>=<to>`.* This argument is optional and may appear at most once. After the manifests and their checksum sidecars are read unchanged, it maps the prefix of every table URI of the S3 load manifest, in memory, before any table is read. Each side must pass every rule of `UriPrefixMap.pathError` (SRC `UriPrefixMap.scala`, read 2026-11-13, repair round 3; review finding N6): not empty; at most 4096 characters (`UriPrefixMap.MaxPathChars`); an absolute path (starts with `/`); not the bare root `/`; no trailing `/`; no whitespace and no control character; none of the characters `=`, `,`, `\`, `?`, `#`, `@`; no empty segment (so no `//`); and no `.` or `..` segment. The value must hold exactly one `=` (`UriPrefixMap.parse`). Matching is on whole path segments, so `/a/v1` does not match `/a/v10`. With a mapping given, a table URI that matches nothing is a start-up refusal (exit 2) and is never read from the unmapped path (SRC `Main.scala` scaladoc lines 39 to 44; `Main.loadExport` lines 181 to 199; `UriPrefixMap.scala`). Observed in the tests over a byte-identical copy of the Phase 8 export at another path: "URI-PREFIX-MAP mapped=349 of 349 S3-manifest table refs" and "URI-PREFIX-MAP rowsRead=16175 rowsRejected=0" (P13LOG `r1-services-test.log` lines 180 to 181). The tests also showed the refusals for an empty target (line 183, `[NOT_FOUND] ... the table directory does not exist`), for unmatched URIs (line 185, "349 of 349 table references of the S3 load manifest are not under <from> or leave <to>") and for a checksum mismatch (line 187, `ChecksumException`). *Repair round 1 (T2-F4):* review finding T2-F4 reported that two of these tests could also pass for the wrong reason. The spec now has a guard, `requireUrisUnderExportRoot()` (SRC `UriPrefixMapSpec.scala` line 180), that cancels a test when the URI list is empty or a URI is outside the checkout's export root. The empty-target test now asserts `NOT_FOUND` (report 15, agent-reported). The r1 run shows `canceled 0` (P13LOG `r1-services-test.log` line 282), so the guarded tests ran.
- It loads the analytics export into `LocalAnalyticsGraphStore` and `LocalResearcherDirectory` (`Main.loadExport`, SRC `Main.scala` lines 181 to 199), and wires `LocalRuleModel`, `LocalObjectStore` and `LocalDynamoDbClient` (`Main.start`, lines 237 to 243). No semantic retrieval is wired (`Backends` without vectors).
- It binds `127.0.0.1` by default. With `--bind-host <address> --allow-non-loopback-bind` it binds the literal address given (section 4.4). It prints "scholarchain-services: listening on <host>:<port>", with an IPv6 host in brackets (SRC `Main.launch`, `Main.scala` line 300; `Main.renderAddress`, lines 171 to 172), and it stops on the JVM shutdown hook (line 314). With the opt-in it also prints the WARNING line `Main.NonLoopbackWarning` (line 301). *Repair round 1 (T2-F2):* the current text of that constant is (SRC `Main.scala` lines 277 to 281, quoted with the string pieces joined):

  ```text
  scholarchain-services: WARNING: bound to a non-loopback address over plain HTTP (no TLS); /healthz and /readyz answer without a bearer token, and repeated /readyz calls can open a downstream circuit breaker (docs/services.md 17.1 item 4); every other route needs a bearer token; Pekko HTTP 1.3.0 lacks the 1.4.x parser hardening (17.1 item 1)
  ```

  It no longer says "the bearer token is the only gate". Tests: "should print the non-loopback warning, which names the unauthenticated routes and the breakers" and "should print no warning on the default loopback bind" (P13LOG `r1-services-test.log` lines 258 and 259). *History:* the local container run used the earlier image, and its line read "scholarchain-services: WARNING: bound to a non-loopback address over plain HTTP (no TLS); the bearer token is the only gate" (SMOKE `container.log` line 862882, after line 862881 "scholarchain-services: listening on 0.0.0.0:8080"). Those words were inaccurate, because `/healthz` and `/readyz` need no token (section 4.4; review finding T2-F2). *Repair round 3:* the new text has now been observed in a container. The fourth local smoke run's container log has "scholarchain-services: listening on 0.0.0.0:8080" at line 862882 and the new warning, word for word as quoted above, at line 862883 (SMOKE4 `container.log`; read by the author). Any start-up refusal that `Main.start` returns as a `Left` prints "scholarchain-services: not started: <why>" (`Main.launch`) and exits 2 (`Main.UsageExitCode`); the reason names keys and variables, never a value. An exception thrown during start-up is not such a refusal (the G1-1 item below, and section 17.1 item 9).
- *Phase 11 (2026-11-11), the configuration message.* Before Phase 11 that promise was broken: `Main.start` returns `configuration: <message>` (SRC `Main.scala` line 224 in Phase 13 round 2; line 115 in Phase 11, unchanged in content) and core's configuration messages repeated the rejected value, so for example an endpoint with user information reached stderr (step-a defects D1 and D2, observed in [report 02](agent-runs/phase-11/reports/02-test-engineer-gap-tests.md)). domain-engineer made every configuration message in `ScholarChainConfig.scala` value-free (REPORT 09: the key and the rule are named, the value, the file path and the library message are not). The test "Main.start with a malformed core key fails closed, and the message repeats no value" failed at step a (LOG `crossmodule-step-a.log` line 963, `*** FAILED ***`) and passes now (REPORT 15, `ConfigOmissionAdversarialSpec` :166; LOG `crossmodule-step-e.log` line 1068, 731 succeeded, 0 failed). `Main.scala` itself was not changed; the optional defence in depth (print only error paths and codes) was not done (REPORT 12). What remains: the shared record-validation rules in core still quote values outside configuration (REPORT 09), and `Main.scala` still renders `LoadManifests` errors whose resource is a file path (report 16, D3 row).
- *Phase 11 limit G1-1 (human decision 16).* A resource name that core's configuration accepts but the storage name check refuses (a standalone 12-digit token, such as an account-ID suffix, or `amazonaws`) makes the storage adapter throw `IllegalArgumentException` while the composition is assembled, outside any `Either`. So `Main.start` can throw instead of returning its documented `Left` (SRC `Main.scala` lines 234 to 246, the `ServiceComposition.build` call in `Main.start`, re-read in Phase 13 round 2; Phase 11 report 16, G1-1). `Main.launch` (repair round 1) does not catch such a throw: it matches only on the `Either` that `start` returns (SRC `Main.launch`, read 2026-11-13). The fresh theme 2 re-review says the same by reading (report 22, finding N3), and adds that the `ActorSystem(...)` in `Main.start` is created outside the `try` that guards the bind, so a throw there also escapes, and the already built composition is then not closed. A throw that escapes `main` would end the JVM with exit code 1 and a stack trace, not 2 (reviewer claim and ASSUMPTION from standard JVM behaviour; not run). It still fails closed. Whether the stack trace names a value was not checked. Recorded as an open limit in section 17.1 item 9. See [storage.md](storage.md) section 7.4 and section 17.2 below.
- **Everything is in memory and lost when the process stops** (SRC `Main.scala` scaladoc lines 67 to 68). `LocalDynamoDbClient` and `LocalObjectStore` say they "must not back a deployed service" ([storage.md](storage.md) section 3.5).
- **Graph exploration does not work against `Main` as written** (ASSUMPTION from SRC, not run). `LocalAnalyticsGraphStore` answers only the runtime analysis queries and refuses every other query as an invalid request when it has no delegate (SRC `modules/storage/src/main/scala/scholarchain/storage/runtime/LocalAnalyticsGraphStore.scala` lines 25 to 35), and `Main` builds it with none. `NODE_BY_ID` and `COAUTHORS_OF_RESEARCHER` are Phase 7 queries, so the two graph routes would answer `502 DOWNSTREAM_FAILED` locally. STATE (step e follow-up) records the same, read from code. For the same reason, workflow operations that read Phase 7 queries would see missing evidence locally (ASSUMPTION).

**Observed:** `LocalMainSpec` passed 4 tests: the lifecycle through `LocalObjectStore`; start-up with generated tokens on `127.0.0.1` answering `/healthz` and `/readyz`, then stop; refusal with no tokens, naming the variables and no value; a missing export reported as a start-up failure (LOG `services-review-fix.log` lines 191 to 197). The export in those tests is a fixture injected through `Main.start`'s loader parameter (SRC `Main.scala` lines 206 to 211, re-read in Phase 13 round 2), not a real export.

**Not observed by anyone in the Phase 10 record:** `Main` run against a real analytics export; the packaged jar or the Docker image (`sbt dockerLocal`) starting (STATE steps a2 and e follow-up). Phase 13 changed this. See the next paragraph.

**Phase 13, the local container recipe (observed).** The image holds no export. The bounded fixture is the git-ignored Phase 8 Spark export `target/phase8-spark/dblp-1000/analytics/v1` (run `run-8d1e2f3a-0301-4000-8000-000000000301`). It is MOUNTED read-only at `/fixture`, and the manifests' absolute host table paths are mapped onto it:

```text
docker run ... -v <host export dir>:/fixture:ro -p 127.0.0.1:<host port>:8080 ...
  --export-dir /fixture/_load/graph=graph-v1-er-researcher-v1/run=<run> --spark-run <run>
  --uri-prefix-map <host export dir>=/fixture --port 8080 --bind-host 0.0.0.0 --allow-non-loopback-bind
```

This is a summary of the recipe in the "Container recipe" block of the `scripts/smoke-test.sh` header, which belongs to infra-engineer. It is not a reproduction instruction, and nobody may run the script until it is registered ([agents.md](agents.md) section 8).
- **The earlier recipe failed.** It mounted the export at the SAME absolute host path inside the container. The first local smoke run failed with `CHECK healthz FAIL the container stopped before /healthz answered` and `RESULT smoke-test.sh FAIL exit=5` (P13LOG `smoke-local.log` lines 21 and 25). Its container log says "not started: [UNDERLYING_FAILURE] ... listStatus failed with IOException" (`target/smoke-runs/local-20261113T185408Z-21057/container.log` line 49). The orchestrator then ran `ls` probes and observed that the same-path mount target did not exist inside the container on Docker Desktop for macOS, while a one-level target such as `/probe` did (STATE13, "Local smoke run"). Those probe outputs are recorded only in STATE13, not in a log file. The same image also lacked a passwd entry for uid 10001, which was the cause of the second failure (next bullet). So the first failure is not proof of the path cause on its own. The probes are the evidence for it.
- **The mapped recipe passed after the image had an account entry, twice.** The run with `/fixture` and the mapping first failed the same way (P13LOG `smoke-local-2.log` lines 23 and 27). After build-engineer added a passwd and group entry for uid 10001 to `packaging/Dockerfile` and the image was rebuilt, it passed: "SCHOLARCHAIN RESULT smoke-test.sh OK exit=0 mode=local failed_checks=0 passed_checks=11" and `EXIT=0` (P13LOG `smoke-local-3.log` lines 49 and 50). The 11 checks are at lines 18, 25, 26, 30 to 33, 36, 39, 42 and 43: container start, `/healthz` 200, `/readyz` 200, query status 200, outcome ANSWERED, 3 claims each with evidence IDs and provenance, an evidence link, an evidence fetch 200 with provenance (read token), idempotent replay, 401 without a token, and 404 `EVIDENCE_NOT_FOUND`. *Repair round 3:* after repair round 1, `package.sh --allow-dirty` rebuilt the image (P13LOG `package.log` lines 84 and 85, the fourth package run) and a fourth local smoke run passed the same 11 checks, at the same line numbers, with the same RESULT line (P13LOG `smoke-local-4.log` lines 49 and 50).
- **What those runs are.** One local container per run on the human's Mac, built from a dirty tree with the revision label `29f010ac17b853f7e6630aa2670913b9d665236d-dirty` (P13LOG `smoke-local-3.log` lines 3 and 11; `smoke-local-4.log` lines 3 and 11), so neither is deployable or release evidence. It used the rule-based local model and in-memory stores, with no AWS and no provider call. Its question was "How many coauthors does Mustafa Bilgic 0001 have?" (line 29). Whether this export is synthetic fixture data or a cohort of real DBLP records is an OPEN question for the human (review finding T3-F15, decision D7), so this file does not label it either way. It is not a cloud smoke test, and the cloud half of the smoke gate stays OPEN (STATE13, human decision 1).
- **Exposure in those runs.** Inside the container the server binds the wildcard (`listening on 0.0.0.0:8080`, SMOKE `container.log` line 862881; SMOKE4 `container.log` line 862882). The script publishes the port on the host loopback only (`-p 127.0.0.1:...`, the "Container recipe" block of the `scripts/smoke-test.sh` header, READ). Code-reviewer notes, by reading, that other containers on the same Docker network could still reach the port (report 12, F1). Nobody tested that.
- **The services tests bind the wildcard too.** `BindAndStartSpec` and `UriPrefixMapSpec` start servers on the wildcard with the opt-in ("should start on the wildcard with the opt-in, answer liveness, and keep the token gate", "should start over the mapped copy, bound on the wildcard with the opt-in, and answer /readyz": P13LOG `r1-services-test.log` lines 260 and 189). For the length of each test, that server can be reached on every interface of the machine running the tests (review finding T2-F7, by reading). *Repair round 1:* this is now documented in the specs and accepted, not removed (SRC `BindAndStartSpec.scala` class scaladoc from line 23, "WILDCARD BINDS DURING THE TEST (review finding T2-F7, accepted and documented)"; `UriPrefixMapSpec.scala` comment at line 310).

## 15. Request and response examples

The examples are under [`modules/services/src/test/resources/examples/`](../modules/services/src/test/resources/examples/) (15 files, AUTHOR, `find`): `query-request.json`, `query-request-async.json`, `query-request-unsupported-constraint.json`, `query-accepted.json`, `query-response-answered.json`, `job-succeeded.json`, `job-failed-timed-out.json`, `evidence.json`, `explain.json`, `graph-node.json`, `graph-neighbors.json`, `health.json`, `readiness.json`, `readiness-failure.json`, `error.json`. None contains an `Authorization` value (AUTHOR, `grep -l -i "bearer\|authorization"` printed nothing).

They are checked by `ContractExamplesSpec` in the services module: the request examples "should parse as the contract says and be answered with the documented statuses"; the response examples "should decode into their contract types and re-encode unchanged" and "should have the structure of the live responses of every read route" (LOG `services-review-fix.log` lines 198 to 203). test-engineer's `ServiceExamplesContractSpec` checks them again from `tests/contracts` (LOG `cross-module-rerun.log` line 469).

Two examples, quoted from the files:

```json
{
  "question": "How many coauthors does Ada Lovelace have?",
  "mode": "AUTO"
}
```

```json
{
  "code": "IDEMPOTENCY_CONFLICT",
  "message": "this Idempotency-Key was used with a different request; use a new key",
  "requestId": "req-6b1f0c2d9e8a4b7c8d9e0f1a2b3c4d5e",
  "traceId": "4bf92f3577b34da6a3ce929d0e0e4736",
  "retryable": false
}
```

## 16. Test counts

All single-project runs. **No full `sbt check` has run in Phase 10** (top of file).

| Command | Log | Result (quoted) | Exit |
|---|---|---|---|
| `sbt core/test` | `core.log` | line 1258: `Tests: succeeded 1228, failed 0, canceled 0, ignored 0, pending 0` | line 1261 `EXIT=0` |
| `sbt storage/test` (step c) | `storage.log` | line 419: `Tests: succeeded 312, failed 0, canceled 4, ignored 0, pending 0` | line 425 `EXIT=0` |
| `sbt storage/test` (step c2, latest) | `storage-c2.log` | line 433: `Tests: succeeded 324, failed 0, canceled 4, ignored 0, pending 0` | line 439 `EXIT=0` |
| `sbt rag/test` | `rag.log` | line 277: `Tests: succeeded 249, failed 0, canceled 0, ignored 0, pending 0` | line 283 `EXIT=0` |
| `sbt services/test` (step e) | `services.log` | line 103: `Tests: succeeded 56, failed 0, canceled 0, ignored 0, pending 0` | line 106 `EXIT=0` |
| `sbt services/test` (follow-up) | `services-c2.log` | line 113: `Tests: succeeded 60, ...` | line 119 `EXIT=0` |
| `sbt services/test` (parser fix) | `services-fix.log` | line 125: `Tests: succeeded 65, ...` | line 132 `EXIT=0` |
| `sbt services/test` (review fixes, latest) | `services-review-fix.log` | line 223: `Total number of tests run: 79`; line 224: `Suites: completed 10, aborted 0`; line 225: `Tests: succeeded 79, failed 0, canceled 0, ignored 0, pending 0` | line 230 `EXIT=0` |
| `sbt crossModuleTests/test` (step f) | `cross-module.log` | line 908: `Total number of tests run: 643`; line 910: `Tests: succeeded 642, failed 1, canceled 0, ignored 0, pending 0`; failed suite `ServiceSocketAdversarialSpec` | line 916 `EXIT=1` |
| `crossModuleTests/testOnly ...ServiceSocketAdversarialSpec` | `cross-module-socket.log` | line 43: `Tests: succeeded 5, failed 0, ...`; line 36 is the gate test "GATE over the wire: parser-level refusals (URI or header too long, NUL) carry trace IDs" | line 46 `EXIT=0` |
| `sbt crossModuleTests/test` (step f2, latest full suite) | `cross-module-rerun.log` | line 930: `Total number of tests run: 653`; line 931: `Suites: completed 49, aborted 0`; line 932: `Tests: succeeded 653, failed 0, canceled 0, ignored 0, pending 0`; line 934: `Total time: 576 s` | line 935 `EXIT=0` |

Phase 13 runs (P13LOG). These are single-project `services/test` runs by service-engineer, plus one extra full check that the human ordered (STATE13, "Hook blocks"):

| Command | Log | Result (quoted) | Exit |
|---|---|---|---|
| `sbt services/test` (a1, bind switch) | `a1-services-test.log` | line 247: `Total number of tests run: 92`; line 249: `Tests: succeeded 92, failed 0, canceled 0, ignored 0, pending 0` | line 252 `EXIT=0` |
| `sbt check` (extra full check, not the phase check) | `check-a1.log` | services line 2748: `Tests: succeeded 92, failed 0, canceled 0, ignored 0, pending 0` (project inferred from the run order, as in Phase 11) | line 3875 `EXIT=0` |
| `sbt services/test` (a1b, researcher name) | `a1b-services-test.log` | line 257: `Total number of tests run: 92`; line 259: `Tests: succeeded 92, failed 0, canceled 0, ignored 0, pending 0` | line 262 `EXIT=0` |
| `sbt services/test` (a1c, URI prefix map) | `a1c-services-test.log` | line 276: `Total number of tests run: 101`; line 277: `Suites: completed 12, aborted 0`; line 278: `Tests: succeeded 101, failed 0, canceled 0, ignored 0, pending 0` | line 281 `EXIT=0` |
| `sbt services/test` (repair round 1, latest) | `r1-services-test.log` | line 280: `Total number of tests run: 105`; line 281: `Suites: completed 12, aborted 0`; line 282: `Tests: succeeded 105, failed 0, canceled 0, ignored 0, pending 0` | line 285 `EXIT=0` |

- The latest services count is **105 tests in 12 suites** (P13LOG `r1-services-test.log` lines 280 to 282). Report 15 (agent-reported) says 105 is the prior 101 plus 4 new tests in `BindAndStartSpec`. The two suites added in Phase 13 are `BindAndStartSpec` and `UriPrefixMapSpec` (P13LOG `r1-services-test.log` lines 243 and 171). The 105 has not yet run inside a full `sbt check`. The phase's one full check (`scripts/check.sh`, test-engineer) comes after the repair rounds and the re-review (STATE13, step d; brief 19-20). The orchestrator re-observed the r1 log (report 15, "Orchestrator observation").
- The 4 canceled storage tests are the AWS-tagged integration tests (STATE step c).
- The last full `crossModuleTests` run is 653 succeeded, 0 failed. It ran after the review fixes (STATE step f2).
- The services suites in the latest run: `ParserRefusalSpec`, `QueryApiSpec`, `UnitSpec`, `ResilienceSpec`, `ReviewFixSpec`, `LiveServerSpec`, `ResilienceApiSpec`, `LocalMainSpec`, `ContractExamplesSpec`, `ReadApiSpec` (LOG `services-review-fix.log` lines 6 to 204).
- The services-related suites in `tests/`: `ServiceStoreContractSpec`, `ServiceApiEndToEndSpec`, `ServiceSocketAdversarialSpec`, `ServiceExamplesContractSpec`, `ServiceHttpAdversarialSpec`, `ServiceRequiredCasesSpec`, `ServiceReviewFixesSpec` (LOG `cross-module-rerun.log` lines 197, 443, 448, 469, 523, 778, 856).
- The test-engineer's own step f2 report did not reach the orchestrator, so its caveats are not available beyond the logs (STATE step f2).

### 16.1 The ten required tests (spec lines 1640 to 1650), in the services module

Test names quoted from LOG `services-review-fix.log`. The mapping is the author's.

| Required test | Test name (line) |
|---|---|
| successful synchronous query | "should answer within the budget with the verified answer, its evidence and provenance" (17) |
| asynchronous path | "should return 202 with a job reference for ASYNC, and the result once the job succeeded" (20); "should answer 202 when the workflow outlasts the synchronous budget, and finish the job later" (21) |
| invalid JSON | "should refuse invalid JSON with 400 INVALID_JSON and a typed error body" (23) |
| unsupported query constraint | "should refuse an unsupported query constraint with 422, naming only known constraint names" (24) |
| missing evidence | "should answer 404 for an evidence ID no persisted bundle holds, and 400 for a malformed one" (208) |
| idempotent repeated request | "should replay the same job and result for the same key and body, without running again" (27); "should refuse the same key with a different body as 409, revealing nothing of the stored request" (28) |
| timeout and downstream failure | "should record a job that passes its deadline as FAILED with TIMED_OUT, and map its result to 504" (30); "should map an unavailable store to 503 DOWNSTREAM_UNAVAILABLE, then open its breaker" (31) |
| unauthorized request | "should refuse a request without valid credentials with 401 and a bearer challenge" (34) |
| health vs readiness | "should keep liveness free of dependency calls, and readiness tied to every downstream" (219) |
| full query-to-evidence lifecycle with fakes | "should go from POST /v1/query to an evidence-backed answer, its evidence and its explanation" (206) |

The cross-module end-to-end tests reach an evidence-backed answer through the HTTP surface: "E2E: a coauthor-count question, ASYNC, from POST /v1/query to evidence and explain", with the line "coauthor count: 3 claims, 4 evidence IDs resolved through GET /v1/evidence" (LOG `cross-module-rerun.log` lines 444 to 445), and "E2E: a shortest-path question, synchronous, every hop backed by evidence content" (line 446).

### 16.2 What the tests do not prove

- **Fakes and local clients only.** Every store, graph and object store in the tests is a fake or a local in-memory client. Nothing ran against real DynamoDB, S3, S3 Vectors or Neptune (STATE step f caveats, agent-reported).
- **No language model.** The model is `LocalRuleModel` (section 0).
- **Stand-ins.** `COAUTHORS_OF_RESEARCHER` and `SHORTEST_COAUTHOR_PATH` are test stand-ins in the cross-module tests; the shortest-path end-to-end test uses a stand-in (STATE step f caveats; REVIEW #1 L5). `FakeNeptunedataClient` lacks `SHORTEST_COAUTHOR_PATH` (prompt.md section 2).
- **Timing.** Several tests depend on timing (50 to 600 ms in STATE step f; margins of 350 ms to 1 s and a fixed 3 s sleep in REVIEW #2 LOW-6) and can flake on a loaded machine. Race tests force concurrency with a barrier on one JVM (STATE step f).
- **"Fails before the fix" is by reasoning only** for the 11 `ReviewFixSpec` tests: the service-engineer did not run them against the pre-fix code (STATE step e review fixes).
- **REVIEW #2 LOW-6** (test-engineer): the cross-module L1 test is caught by an older post-workflow check; an explain assertion accepts 200 or 404; the M5 audit-object variant fails all puts, so its "not stored" check is vacuous; no test covers a non-ANSWERED outcome with an incomplete audit; some expected values are production constants.
- **Shown-text oracles** still use the production renderer ([runtime-agents.md](runtime-agents.md) section 11 item 18; STATE step f).
- **Never run (Phase 10):** the packaged jar, the Docker image, and `Main` against a real export (section 14). *Phase 13:* the image and its jar ran in a local container over the Phase 8 export, from a dirty tree, and passed 11 smoke checks in two runs (section 14; P13LOG `smoke-local-3.log` line 49 and, after repair round 1, `smoke-local-4.log` line 49). No deployed or cloud run exists. Connection-level failures with no HTTP response, and the parser's 413 and the 505 fallback, are covered only by a unit test (STATE step e fix).

## 17. Known limits and deployment preconditions

Each item below is recorded, not fixed (human decisions 11, 12, 17 and 18). Review findings are "by reading, nothing executed" (STATE).

### 17.1 Deployment preconditions (must hold before any exposure beyond host loopback or a private network)

*Phase 13.* The code now permits a non-loopback bind through an explicit opt-in (section 4.4). The opt-in does NOT meet any item below. Items 1, 2 and 4 are still open, and together they block any exposure beyond host loopback or a private network. Items 8 to 10 (repair round 3) are further open preconditions for any cloud deployment. This file uses "private network" to mean a network that only trusted callers can reach. That is the author's working definition (ASSUMPTION), not a reviewed rule. Nobody has defined or reviewed a private-network exposure for this service. Today's only use of the opt-in is the local container, whose port is published on the host loopback (section 14). The human review of the opt-in is open (review-findings decision D8).

1. **Pekko HTTP 1.3.0 lacks the 1.4.x parser hardening** (REVIEW #1 M6; human decision 11). Items 1.3.0 lacks, quoted from the dependency report section 4: "Prevent CRLF injection through chunk trailers and extensions (PR1270)", "Reject whitespace between chunk-size digits (PR1257)", "Reject a message whose Transfer-Encoding value cannot be parsed (PR1267)", "Parse Content-Length as digits with surrounding whitespace only (PR1243)", "Count repeated Connection headers towards max-header-count (PR1268)", "Drop rendered headers containing NUL as well as CR and LF (PR1272)", "Start each multipart part with its own header state (PR1279)". No OSV advisory exists for 1.3.0, and the report makes no claim that the gap is exploitable. **Chunked refusal is route-level only:** `POST /v1/query` refuses a chunked body with `411` (SRC `http/ApiRoutes.scala` lines 219 to 228), but Pekko's parser still parses the chunked framing first. **The control today is reachability.** The default bind is loopback. With the opt-in, the only control is who can reach the bound address: in the local container run, that is the host-loopback port publication (section 4.4 and section 14). A deployment needs a fronting load balancer, as the report's option (A) says, or a move to 1.4.x (a Scala runtime change, report section 4).
2. **The vulnerability review is INCOMPLETE** (human decision 12): an OSV.dev batch query only, with no approved scanner and no scan of the resolved sbt classpath ([dependency report](../reports/dependencies/phase-10-services-http.md) section 6).
3. **MEDIUM-1 (REVIEW #2): blocking job-deadline I/O on the single timer thread.** The job-deadline handler reads and writes the job store on the one scheduler thread (SRC `app/Execution.scala` lines 65 to 66; `app/QueryService.scala` lines 290 to 295, 496 to 503). A slow or hung job store stops route timeouts and queued-work removal from firing. Memory stays bounded. Suggested fix, not done: run the deadline action on the blocking pool or a dedicated pool.
4. **MEDIUM-2 (REVIEW #2): abandoned calls count as breaker failures.** A call abandoned because its route or probe timed out counts as a failure even when the downstream is healthy, because queue wait is inside the budget (SRC `app/Execution.scala` lines 126 to 136; `resilience/CircuitBreaker.scala` lines 140 to 145). The unauthenticated `/readyz`, called 5 times in a row against a 1 to 2 s downstream, opens that downstream's breaker for 5 s. With the default loopback bind, only local callers can do this. With the non-loopback opt-in (section 4.4), anyone who can reach the address can do it WITHOUT a token, because `/readyz` is unauthenticated. The bearer token does not protect against it. Suggested fix, not done: a minimum permit age or a non-counting verdict for probes.
5. **Jobs and running work are in memory in the local run.** A restart loses every job, key and result; a job running at a restart would read TIMED_OUT if its record survived (STATE step e). A deployment needs real DynamoDB and S3 adapters passed through `Backends`.
6. **Running store calls are not interrupted.** A call whose route timed out finishes in the background and is counted as a breaker failure (section 4.2; STATE step e review fixes).
7. **Audit and result objects share the semantic-text bucket** (REVIEW #1 L4): the audit bucket, the answer and resolution objects, and `textPointerBuckets` are all `storage.ragBucket` (SRC `ServiceComposition.scala` lines 134 to 137). The text-pointer allowlist does not restrict key prefixes beyond what rag checks ([runtime-agents.md](runtime-agents.md) section 1 stage 6).

*Phase 13 repair round 3 additions.* Items 8 to 10 come from the fresh theme 2 re-review ([report 22](agent-runs/phase-13/reports/22-code-reviewer-rereview-theme2-services-build.md), findings N1, N3 and N4, by reading). They are FLAGGED, NOT FIXED; this file only records them. Item 8 must hold before any cloud deployment.

8. **No production logback configuration; the image logs at DEBUG** (finding N1; owner service-engineer, fix not made). No `logback*` file exists under any `modules/*/src/main/resources` (AUTHOR, `find modules -path '*/src/main/resources*' -name 'logback*'` printed nothing), so the image runs logback's default root level, DEBUG. Observed in the last smoke container log, SMOKE4 `container.log`: 59,252 lines containing " DEBUG " (AUTHOR, `grep -c`; report 22 gives the same count); line 1 is a Hadoop DEBUG line; no `SC_API_` name (count 0), and the only line containing "bearer" or "authorization" (case-insensitive) is the warning at line 862883 (AUTHOR, `grep -c -i` printed 1). So these searches found no token in it. The token values themselves could not be searched for, because the script never writes them down. Risk, by reading (not observed): once real AWS adapters exist, library DEBUG output, for example SDK or HTTP wire logs, could include signed headers or session tokens, and the log volume adds CloudWatch cost against the USD 25 budget. Precondition: add a production `logback.xml` at INFO or WARN, with noisy SDK and Hadoop loggers capped, before any cloud deployment.
9. **A start-up exception exits 1, not 2** (finding N3, related to G1-1 in section 17.2; owner service-engineer, fix not made). `Main.launch` matches only on the `Either` that `Main.start` returns. An exception thrown by `ServiceComposition.build`, or by the `ActorSystem(...)` creation, which sits outside the `try` that guards the bind, is not caught; the JVM then exits with code 1 and a stack trace (reviewer claim and ASSUMPTION from standard JVM behaviour; not run). If the `ActorSystem` creation throws, the already built composition is not closed. So this file does NOT claim that every start-up failure exits 2: only refusals returned as a `Left` do (section 14). The `Main.UsageExitCode` scaladoc "The exit code of every start-up refusal (arguments, settings, configuration, export, bind)" is service-engineer's text and is not changed here.
10. **The image revision label hardening relies on git 2.32 or later** (finding N4; owner build-engineer, fix not made). The `build.sbt` git call sets `GIT_CONFIG_GLOBAL=/dev/null` to ignore user configuration (SRC `build.sbt`, the git environment set-up). Per report 22, git before 2.32 ignores that variable, so on an older git a user setting such as a global `core.excludesFile` could hide untracked source files, and the label could read as a clean 40-hex SHA that `deploy.sh --skip-build` would accept. The local git is 2.52.0 (agent-reported in report 22; AUTHOR, `git --version` printed `git version 2.52.0`). Any build host for a release must use git 2.32 or later until build-engineer closes this.

### 17.2 Accepted behaviours and smaller findings

- **REVIEW #1 L6, accepted:** explain returns the question text through the persisted plan (section 11); audits in the version 1 schema are answered `502`; the neighbourhood cursor is not tamper-evident (section 12).
- **REVIEW #2 LOW-1:** the timeout response is released before the abandonment is recorded (SRC `app/Execution.scala` lines 127 to 131); tests `ReviewFixSpec.scala` lines 100 to 102 and `ServiceReviewFixesSpec.scala` lines 155 to 157 and 161 to 163 can flake.
- **REVIEW #2 LOW-2:** the metric `scholarchain_workflow_refusals_total` has no caller, so it always reads 0 (AUTHOR, `grep -rn "workflowRefused" modules/services/src/main` found only the definition at `app/Operations.scala` line 95).
- **REVIEW #2 LOW-3:** retry signals when a key is spent (section 3.3). Documented only (decision 18).
- **REVIEW #2 LOW-4:** breaker counter edge cases: an expired and abandoned trial can be counted twice; a late failure of a permit taken while CLOSED.
- **REVIEW #2 LOW-5:** a shutdown-only edge case in `app/Execution.scala` lines 123 to 144.
- **REVIEW #2 LOW-7:** M5 fails closed only for ANSWERED. An abstention or rejected plan with an incomplete audit stays SUCCEEDED; it has no evidence links (SRC `app/QueryService.scala` line 354).
- **REVIEW #2 LOW-8:** `textPointer` is an `s3://<logical bucket>/<key>` URI by design (SRC `api/ApiModels.scala` lines 15 to 22). The answer object is written before the deadline guard refuses SUCCEEDED, so a late answer leaves an unreferenced object that is never returned (SRC `app/QueryService.scala` lines 370 to 398, 455 to 457).
- **Result route for a FAILED job** keeps its original mapping, including `Retry-After` (STATE step e review fixes; section 3.3).
- **Stage granularity:** only `QUERY_PLANNER` and `AUDIT` are recorded (section 9).
- **No production `logback.xml`** (section 13). *Repair round 3:* now also a deployment precondition, section 17.1 item 8.

**Phase 11 additions (2026-11-11; uncommitted, human gate open; the full `sbt check` passed, LOG `check.log` line 3818 `EXIT=0`, see the header note).** Fixed in Phase 11, so no longer limits: D-3 (Pekko header logging, section 4.4), D-4 (fingerprint, section 8), and the configuration value echo that `Main` passed through (D1/D2, section 14). Recorded as limits:
- **G1-1, `Main.start` can throw for a non-logical resource name** (section 14; human decision 16). Naming rule: no resource name with a standalone 12-digit token or containing `amazonaws` (Phase 12 Terraform naming must avoid both).
- **G1-2, a count in a map named for versions:** the context-budget omission count is stored in `QueryAudit.metricVersions["evidenceOmittedForContextBudget"]`, and the explain view (section 11, "metric versions") shows it among the versions ([runtime-agents.md](runtime-agents.md) section 8).
- **E8 (review report 04, LOW, service-engineer):** timing-dependent module tests (`ReviewFixSpec.scala` lines 65 to 66 and 149, `ResilienceApiSpec.scala` line 134) can hide a regression or flake. Not changed.
- **D-6 and D-7 (review report 06, LOW, domain-engineer):** the `.env*` file-name refusal is case-sensitive and does not resolve symlinks; HOCON substitution resolves against the whole process environment, including the services token variable names. Not changed (REPORT 09).
- **C3 consequence:** since Phase 11 a query whose shown claims state no collaboration fact is ABSTAINED_EVIDENCE, not ANSWERED (human decision 11; [runtime-agents.md](runtime-agents.md) section 8). Services return an answer only for ANSWERED (report 16, verified by reading at `QueryService.scala` line 372).

### 17.3 Build and repository notes

- **`services` and `scala-library`:** `verifyLedger` bounds `scala-library` only for `sparkAnalytics`. The `services` bound was checked by hand once (STATE steps a1 and a2).
- **Test kit version skew:** `pekko-http-testkit` 1.3.0 was built against scalatest 3.2.19; the ledger pins 3.2.20 (dependency report section 7 item 3; STATE step a2). The services tests passed with it (section 16); no separate check was made.
- **Empty directories** `modules/services/datasets` and `modules/services/tests` hold only directories, no files (AUTHOR, `find`). Their creation times are Nov 4 and Nov 5, 2026, before Phase 10 (AUTHOR, `stat -f "%SB"`). Git does not track empty directories. REVIEW #1 listed them as not verifiable by the reviewer; the service-engineer said they pre-date the phase (STATE).
- **Stale source comment (closed by Phase 13):** in Phase 10 the scaladoc of `ServiceSettings` still called the token variable names "an open item for domain-engineer". It now reads "Configuration version 3 has no key for them, so they are service constants here (human decision 14, Phase 10)" (SRC `ServiceSettings.scala` lines 90 to 91, read 2026-11-13).

## 18. Link check and command replay

- Relative links in this file were checked by the author with the Read and Glob tools, not with a link-check tool. The result is in the author's report.
- Command replay: none. This work order forbids running sbt, the server and tests. Every result above is quoted from a log or from STATE.
- Phase 11 update (2026-11-11): links added to `agent-runs/phase-11/STATE.md`, reports `02`, `09`, `12`, `16` under `agent-runs/phase-11/reports/`, and `adversarial-testing.md`; every relative link target in this file was checked to exist with a shell `[ -e <target> ]` loop (15 distinct targets, 0 missing), not with a dedicated link-check tool. Command replay: none.
- Phase 13 update (2026-11-13): links added to `agent-runs/phase-13/briefs/14-18-repair-round-1.md`, `agent-runs/phase-13/review-findings.md`, `agent-runs/phase-13/STATE.md` and reports `12` and `13` under `agent-runs/phase-13/reports/`. The author checked every relative link target in this file with the same kind of `test -e` loop, and the result is in the author's report. Command replay: none. Every Phase 13 fact is quoted from a log under `target/phase13-logs/`, from the passing smoke-run directory, or from Phase 13 STATE.md. `target/` is git-ignored, so a clone does not contain these logs.
- Phase 13 repair round 2 (2026-11-13): links added to `agent-runs/phase-13/briefs/19-20-repair-round-2-followups.md` and `agent-runs/phase-13/reports/15-service-engineer-repair1.md`. Every relative link target in this file was checked with a `test -e` loop, and the result is in the author's report. Command replay: none. The new facts are quoted from P13LOG `r1-services-test.log`, from [report 15](agent-runs/phase-13/reports/15-service-engineer-repair1.md) (marked agent-reported), or read from the named source files.
- Phase 13 repair round 3 (2026-11-13): links added to `agent-runs/phase-13/briefs/24-26-repair-round-3.md` and reports `22` and `23` under `agent-runs/phase-13/reports/`. Every relative link target in this file was checked with a `test -e` loop, and the result is in the author's report. Command replay: none. The new facts are quoted from P13LOG `package.log` and `smoke-local-4.log`, from SMOKE4 `container.log` (lines 1, 862882 and 862883 read; `grep -c` counts), from [report 22](agent-runs/phase-13/reports/22-code-reviewer-rereview-theme2-services-build.md) (marked as reviewer claims), or read from `UriPrefixMap.scala` and `Main.scala`. Run by the author: `grep`, `find`, `stat`, `wc -l`, `git --version` and the link loop. Not run: any script, Docker, sbt, Terraform or AWS command.
