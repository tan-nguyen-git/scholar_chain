# Report 06: code-reviewer, PASS D (services, core, API)

Source: verbatim model output of the code-reviewer subagent, assembled by the orchestrator. Handback number 1 of 1. Work order first line: "You are review PASS D." (brief: `../briefs/03-code-reviewer-passes-A-F.md`). Received 2026-11-11 (UTC timestamp not recorded). The reviewer ran nothing; every finding is by reading. The orchestrator's spot-check is in `../STATE.md`.

---

PASS D

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: Phase 11 step b (S13), brief docs/agent-runs/phase-11/briefs/03-code-reviewer-passes-A-F.md, COMMON TEXT plus the Pass D scope block. Scope: modules/services, modules/core (contracts, config, serialization, ports, schema versions) and API behaviour. Focus items 2, 4 and 9, plus grading of D1, D2 and the Phase 10 limits.
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: none. The reviewer has no Bash. Every finding below comes from reading the files. Nothing was executed, compiled or tested.
TEST RESULTS: none were pasted into this work order. STATE.md records (orchestrator-observed) "Tests: succeeded 688, failed 5" and EXIT=1 for crossModuleTests in step a. I did not verify this.
VALIDATION RESULTS: none pasted.

FILES READ
CLAUDE.md, docs/agents.md (loaded), the brief, prompt.md section 3, STATE.md, and docs/services.md sections 2 to 17.
Services: Main.scala, ServiceComposition.scala, ServiceSettings.scala, HttpServer.scala, http/ApiRoutes.scala, http/BearerAuth.scala, http/RouteTable.scala, http/RequestIds.scala, http/TypedParsingErrorHandler.scala, api/ApiErrors.scala, api/QueryRequest.scala, api/ApiModels.scala, app/QueryService.scala, app/Execution.scala, app/ResultStore.scala, app/EvidenceService.scala, app/GraphExplorer.scala, app/ExplainService.scala, app/Operations.scala, resilience/Resilience.scala, resilience/ResilientPorts.scala, resilience/CircuitBreaker.scala.
Core: validation/Validation.scala, config/ScholarChainConfig.scala, json/Json.scala, model/QueryJobs.scala, ports/StorageError.scala, ports/GraphStorePort.scala (lines 90 to 340), SafeText in model/Storage.scala, and the SchemaFamily rows in model/Enums.scala.
Tests: tests/adversarial/ConfigOmissionAdversarialSpec.scala.

ASSUMPTIONS
- I assume the step-a log facts in STATE.md are accurate. I did not re-read them.
- Pekko HTTP 1.3.0 and Typesafe Config library behaviour is not in the repository, so I could not verify it. Every finding that depends on it says so.

RISKS (carried conditions, stated rather than hidden)
- `er-researcher-v1` is untuned and unvalidated, and identity confidence is UNCALIBRATED. QueryService.scala:678-680 and :646-650 put this note on every query response.
- Every runtime and services test uses fakes, local in-memory clients and the rule-based LocalRuleModel. Nothing ran against real AWS.
- Main is local only. It binds to loopback (ServiceSettings.scala:128-129, HttpServer.scala:63-64), so the network exposure in the findings below is bounded today.

FINDINGS (ordered by severity; observations and inferences are kept apart)

D-1 (MEDIUM). Confirms D1 and shows it is wider than line 155. Owner: domain-engineer.
- Observed: Validation.scala:155 is `s"is not a valid $what: '$value'"`. ScholarChainConfigLoader.validate reaches it for region, every bucket and index, graphName, endpoint and every table (ScholarChainConfig.scala:557-558, 579-618).
- Observed, a second value-echo path that a fix limited to line 155 would miss: ScholarChainConfig.scala:567-568, `"every operational table needs its own name: " + entries.map((k, v) => s"$k=$v")`. It prints all eight table VALUES whenever two of them are equal.
- Concrete input: set SCHOLARCHAIN_DYNAMODB_QUERY_JOB_TABLE to the same value as `dynamodb.runLedgerTable`. The message then repeats every table value.
- Observed, two more paths that forward a library message: :449 `s"cannot load $pathString: ${e.getMessage}"` (a HOCON parse failure) and :464 `s"wrong type: ${e.getMessage}"`. Inference, UNVERIFIED: Typesafe parse messages may quote file tokens. I could not check this without the library source.
- Rules.matches (Validation.scala:142-157) is shared by every record validator, and Rules.id (:225), anyId (:245) and utcInstant (:178) echo values the same way. The fix should either redact at the config layer or change the shared rule on purpose, after checking the golden and contract tests that match on these messages.
- Test coverage: ConfigOmissionAdversarialSpec tests the :155 path (lines 48-82) but not :568 or :449. Owner of the extra tests: test-engineer.
- Impact: a misconfigured value, such as an endpoint holding user information, reaches the operator's stderr through D2. This breaks CLAUDE.md "Secrets" ("No secret value appears in ... logs").
- Required fix: name the key and the expected shape, never the value (or apply SafeText.sanitize, Storage.scala:50-55). Drop `e.getMessage` at :449 and :464, or sanitize it.

D-2 (MEDIUM). Confirms D2. Owners: service-engineer for the pass-through, domain-engineer for the source.
- Observed: Main.scala:112-115 maps the config error to `s"configuration: ${e.message}"`, and :163 prints it with `System.err.println`. The scaladoc at :100-101 promises "the message names keys and variables, never a value". The code does not keep that promise while D-1 stands.
- Observed, a second pass-through: Main.scala:81-85 `.left.map(_.render)` prints a StorageError, including its `resource`, to stderr. This is the only place I found where D3 reaches an operator.
- Concrete input: ConfigOmissionAdversarialSpec:138-149 (an endpoint holding `svc-user:PWMARK21G@`).
- Required fix: either fix D-1 at the source, or have Main print only the error paths and codes (`e.errors.map(_.path)`), never `e.message`.

D-3 (MEDIUM; the impact is an inference). Pekko's own warning logging is on in production and is never observed by the tests. Owner: service-engineer for the config; test-engineer for a test.
- Observed: HttpServer.scala:40-41 sets `pekko.loglevel = "WARNING"` and `pekko.stdout-loglevel = "WARNING"`. No `pekko.http.server.parsing.illegal-header-warnings = off` is set in pekkoConfig (:37-55, and a grep of the repo for "illegal-header-warnings" found nothing).
- Observed: both test harnesses lower Pekko to ERROR (ApiSpecSupport.scala:21, tests/end-to-end/ServiceRouteSupport.scala:28). The step-a report line 156 says Pekko's internal logger is not routed through SLF4J, so its output is not captured.
- Concrete input: `Authorization: Bearer <token>` with an illegal character in it, or another malformed modeled header.
- Inference, UNVERIFIED (library source not available): Pekko HTTP logs an illegal modeled header at WARNING, and that warning may include the header value. If it does, a near-valid bearer token reaches stdout. TypedParsingErrorHandler (:31-40) covers only refusals at the parser level, not header-model warnings.
- Required fix: set `illegal-header-warnings = off`, or route Pekko logging through SLF4J with redaction. Add a test that runs with the production Pekko config and captures stdout.

D-4 (LOW). The idempotency fingerprint covers transport fields and treats an absent field differently from its default. Owner: service-engineer; documentation-engineer if the behaviour is kept.
- Observed: QueryRequest.scala:113 keeps the whole parsed body `o`, and QueryService.scala:131 fingerprints it. docs/services.md:225 says "`mode` defaults to `AUTO`".
- Concrete input: send `{"question":"q"}` with key K, then retry `{"question":"q","mode":"AUTO"}` (or `"mode":null`, or `"constraints":{}`) with K. The retry gets 409 IDEMPOTENCY_CONFLICT for a request with the same meaning. The same happens for ASYNC followed by an AUTO retry.
- Required fix: fingerprint the normalized request (question, plus mode with its default filled in), or document that the fingerprint covers the body byte-for-byte apart from key order and whitespace.

D-5 (LOW). Grades D3 and names a core co-cause. Owners: storage-engineer (D3) and domain-engineer (factory).
- Observed: the StorageError factories sanitize `detail` but pass `resource` through unchanged (StorageError.scala:126-143). Only the validator checks `resource` (:146-151), and no construction path calls the validator.
- Observed: the services never put StorageError text into a response. QueryService.storeError (:705-708) and loadError (:710-714) use fixed messages, and ApiRoutes.errorResponse (:382-384) adds a printable-ASCII guard.
- The exposure is therefore operator-facing only: Main.scala:81-85 to stderr. I agree with LOW.
- Required fix: refuse or sanitize `resource` in the factories (core), or validate the logical name at adapter construction (storage).

D-6 (LOW). The `.env*` refusal checks the file name only. Owner: domain-engineer.
- Observed: ScholarChainConfig.scala:395 `if (f.getName.startsWith(".env"))`. The check is case-sensitive and does not follow symlinks.
- Concrete input: SCHOLARCHAIN_CONFIG_FILE=/dir/.ENV on a case-insensitive APFS volume, or a symlink `app.conf -> .env`. Either one is parsed, and its keys are then reported as unknown (:429-439). Those messages print key names only; the :449 path is in D-1.
- Required fix: compare case-insensitively on the canonical (`toRealPath`) file name. This is defence in depth for the secret-read floor intent; the hooks remain the primary control.

D-7 (LOW). HOCON substitution resolves against the whole process environment. Owner: domain-engineer.
- Observed: ScholarChainConfig.scala:417-420 builds the substitution source from every env var whose name is well formed. That includes `SC_API_QUERY_TOKEN` and `SC_API_READ_TOKEN` (ServiceSettings.scala:178-179). The scaladoc at :310-311 documents this, so the behaviour is intended.
- Concrete input: a config file line `neptune.endpoint = ${SC_API_QUERY_TOKEN}`. A token containing `_`, `~`, `+`, `/` or `=` fails the Host check, and through D-1 and D-2 it is printed to stderr.
- This needs operator control of the config file, hence LOW.
- Required fix: limit the substitutions to an allowlist, or exclude the services token variable names.

PHASE 10 KNOWN LIMITS: confirmed by reading, not re-reported as new
- MEDIUM-1, confirmed and kept at MEDIUM.
  - Observed: the scheduler has one thread (Execution.scala:65-66). The deadline action does job-store I/O on it (QueryService.scala:290-295, 496-503), and ResilientJobs.read has no timeout of its own (ResilientPorts.scala:109).
  - Inference: a hung job store also stalls `exec.after`, so the synchronous 202 fallback (QueryService.scala:257-261) and the readiness timeout (ApiRoutes.scala:90) stall too. The Pekko request-timeout backstop (HttpServer.scala:44) still answers a typed 504 (ApiRoutes.scala:61-63), which bounds the damage. It remains a deployment precondition.
- MEDIUM-2, confirmed. CallScope.abandon (CircuitBreaker.scala:191-194) leads to onAbandoned, which calls failed (:140-145), and /readyz is unauthenticated (RouteTable.scala:27).
- LOW-2, confirmed. Metrics.workflowRefused (Operations.scala:95) has no caller.
- LOW-3, confirmed. Execution.scala:82-86 marks the busy error retryable, but the key is already spent (QueryService.scala:285-288). A related point: when the idempotency put fails after the job is written (QueryService.scala:198-202), the job is FAILED and a 503 retryable answer is returned. If the put was ambiguous (it actually stored), a same-key retry gets 409. This belongs to the LOW-3 family and is not a new finding.
- L6, confirmed. ExplainService.scala:50 returns `a.plan`, which holds the question text.
- The Pekko 1.3.0 parser gaps and the incomplete vulnerability review cannot be verified by reading. See below.

VERIFIED-NO-FINDING (by reading)
- Auth:
  - Static bearer tokens are kept only as SHA-256 digests. Every stored digest is compared with MessageDigest.isEqual and no comparison short-circuits (BearerAuth.scala:45-59, 120).
  - Every authentication failure is one fixed 401. A missing scope is 403 (:62-65).
  - Authentication runs before body or path parsing (ApiRoutes.scala:139, 260-267).
- No echo of client input in requests or IDs:
  - Request and trace IDs: inbound values are used only when well formed, and never echoed otherwise (RequestIds.scala:42-71).
  - Logs and metrics use the route template only (RouteTable.scala:46-61, ApiRoutes.scala:53-56, Operations.scala:100-131).
  - QueryRequest error messages are fixed text (QueryRequest.scala:51-116).
- Safe error and failure handling:
  - Every error is a typed ErrorBody with a safe-message guard (ApiRoutes.scala:382-395).
  - The exception handler logs the exception class only (:352-357).
  - The parser-refusal handler never renders ErrorInfo (TypedParsingErrorHandler.scala:33-40).
- Body limits: chunked bodies get 411, oversized bodies 413 at the route and at the parser, and a wrong media type 415 (ApiRoutes.scala:219-237; HttpServer.scala:47).
- Idempotency and job lifecycle:
  - Idempotency is decided by core (QueryJobs.scala:521-537), with a put-if-absent race resolution in which the loser never starts a workflow (QueryService.scala:203-228).
  - Job updates are revisioned, conditional writes (:419-442). A late SUCCEEDED is turned into TIMED_OUT (:455-457).
  - Fail-closed for ANSWERED with an incomplete audit (:354-368).
- Results, evidence and graph reads:
  - The answer object's hash is checked on write and read (ResultStore.scala:55-63, 81-88).
  - Evidence is returned only from a persisted bundle after againstBundle (EvidenceService.scala:35-62; QueryJobs.scala:626-646).
  - The graph API uses named templates only, built through GraphRead.of with checked parameters (GraphExplorer.scala:43-46, 127-134; GraphStorePort.scala:279-313). Depth is limited to 1, edge types are allowlisted, and the cursor is bounded and checked against the window (GraphExplorer.scala:67-113, 160-173).
- Resilience: reads are retried only when idempotent, writes are never retried, and the breaker refusal is a fixed "circuit open" (Resilience.scala:107-141). Port exceptions are reduced to their class name (:86-95).
- Core contracts and config:
  - Strict integer codecs, unknown keys rejected on read, and validation on both encode and decode (Json.scala:20-41, 145-208).
  - QueryJobError messages are checked by SafeText (QueryJobs.scala:111-121).
  - The config loader refuses unknown SCHOLARCHAIN_* variables and keys, and supports only configVersion 3 (ScholarChainConfig.scala:167-168, 345-352).
  - Schema families QueryJob v1, IdempotencyRecord v1, EvidenceIndex v1, QueryAudit v2 and AnswerResponse v1 (Enums.scala:31, 96-99) are consistent with docs/services.md.
- Module boundaries: core imports no other ScholarChain module, and services imports no hadoop, spark or entity-resolution code (Grep count 0 for both).
- Loopback-only binding is enforced twice (ServiceSettings.scala:128-129; HttpServer.scala:63-64).
- The status-code table in docs/services.md section 3.1 matches ApiErrors.scala:12-49.
- Ownership: STATE.md records that no production file changed in Phase 11. The orchestrator observed this; I did not re-verify it.

NOT VERIFIABLE BY READING
- Pekko HTTP 1.3.0 behaviour: the parser hardening gaps (docs/services.md 17.1 item 1), whether illegal-header warnings include header values (D-3), and whether the parsing.error-handler key is honoured (only the test logs show that).
- Typesafe Config exception message contents (D-1 :449 and :464).
- That the five failing step-a tests fail for D1 to D4 and for no other reason. This is Pass E scope; I read only ConfigOmissionAdversarialSpec, and its assertions at :58-82 and :138-149 target D1 and D2 directly.
- The vulnerability posture of the resolved classpath (the review is recorded as incomplete).
- D4 (rag): only Pass C grades it. From the services side, QueryResponse embeds AnswerResponse unchanged (ApiModels.scala:127-139), so D4's gap text does reach clients through the services.

VERDICT: REQUEST_CHANGES. No CRITICAL or MAJOR finding. D-1 and D-2 (the D1 and D2 defects, with D-1 extended to ScholarChainConfig.scala:568, 449 and 464) are medium secret-in-log defects with failing tests. D-3 is an untested logging path for malformed authorization headers. Under human decision 7 ("critical/major + key mediums") these should be repaired, or explicitly accepted by the human.

MANUAL ACTION REQUIRED: the human decides whether D-1, D-2 and D-3 are repaired in Phase 11 or accepted as limits, and whether the LOW items D-4 to D-7 are fixed or documented.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: step c-d repair loop.
- domain-engineer: D-1, D-5 (factory part), D-6, D-7.
- service-engineer: D-2, D-3 config, D-4.
- storage-engineer: D3.
- test-engineer: extend ConfigOmissionAdversarialSpec to cover :568 and :449, and add a stdout-capturing test under the production Pekko config.
- Then a fresh code-reviewer re-reads the diff, followed by the single full `sbt check` under docs/agents.md 16.1.
