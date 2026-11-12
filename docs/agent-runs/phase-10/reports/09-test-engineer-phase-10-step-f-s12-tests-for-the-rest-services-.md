# Report 09: test-engineer

Source: final SubagentHandback report of a subagent run, verbatim from the subagent transcript, assembled by the orchestrator (2026-11-11). Model output, not a human statement. Handback 1 of 2 from this run.

Work order (first line of the brief): Phase 10, step f (S12 tests for the REST services and the core/rag changes). Read CLAUDE.m

Timestamp (UTC): 2026-11-11T23:15:29.524Z

---

STATUS: BLOCKED-ON
(The work is finished. One new gate test fails on purpose because it found a production gap; see TEST RESULTS and BLOCKED-ON.)

In short: Part 1 is repaired and the 45 new tests are written. The full `crossModuleTests/test` run ended with 642 succeeded, 1 failed, EXIT=1. The one failure is a production gap in services, not a test defect: errors rejected by the HTTP parser carry no trace ID and no typed body.

OWNER: test-engineer

WORK ORDER: Phase 10, step f (S12): `docs/agent-runs/phase-10/prompt.md`, `STATE.md` (steps a to e, c2, decisions 1 to 15). Part 1 repairs the tests broken by core step b and rag step d. Part 2 adds new HTTP, end-to-end, example-contract, adversarial and cross-module store tests.

FILES CREATED:
- /Users/roserobot456/Projects/scholar_chain/tests/end-to-end/ServiceWorlds.scala: wiring only, no tests. It builds `ServiceComposition.build` over the known graph and the real storage adapters on their fakes, with switchable failures, a manual clock, a one-shot read barrier to force the race, and a test stand-in for COAUTHORS_OF_RESEARCHER.
- /Users/roserobot456/Projects/scholar_chain/tests/end-to-end/ServiceRouteSupport.scala: shared helpers for the route tests.
- /Users/roserobot456/Projects/scholar_chain/tests/end-to-end/ServiceApiEndToEndSpec.scala (3 tests)
- /Users/roserobot456/Projects/scholar_chain/tests/integration/ServiceRequiredCasesSpec.scala (14 tests)
- /Users/roserobot456/Projects/scholar_chain/tests/contracts/ServiceExamplesContractSpec.scala (4 tests)
- /Users/roserobot456/Projects/scholar_chain/tests/adversarial/ServiceHttpAdversarialSpec.scala (12 tests)
- /Users/roserobot456/Projects/scholar_chain/tests/adversarial/ServiceSocketAdversarialSpec.scala (5 tests)
- /Users/roserobot456/Projects/scholar_chain/tests/contracts/ServiceStoreContractSpec.scala (7 tests)
- Launch scripts in /Users/roserobot456/Projects/scholar_chain/target/phase10-logs/: `run-cross-compile.sh`, `run-cross-baseline.sh`, `run-cross-targeted.sh`, `run-cross-fmtcheck.sh`, `run-cross-module.sh`.

New tests: 45 (3 + 14 + 4 + 12 + 5 + 7).

FILES MODIFIED (all under tests/; no production file was touched):
- tests/adversarial/ClaimLengthAdversarialSpec.scala
- tests/adversarial/ShownTextSupport.scala
- tests/adversarial/RenderedAnswerAdversarialSpec.scala
- tests/contracts/RuntimeCrossModuleContractSpec.scala
- tests/end-to-end/RuntimeEndToEndSpec.scala
- tests/end-to-end/RuntimeWorlds.scala

`git diff --stat tests/`: 6 files, 285 insertions, 33 deletions.

COMMANDS RUN (each a launch script under nohup, one sbt JVM at a time, checked with `ps -axo pid,command | grep "[j]ava.*sbt"` first):
1. `sbt --batch "crossModuleTests/Test/compile"`, log `target/phase10-logs/cross-compile.log`, before any edit: `[success]`, EXIT=0. The step b and d changes broke no compile; the breaks were runtime expectations only.
2. Baseline before repairs: `crossModuleTests/testOnly` on the 13 runtime specs, log `cross-baseline.log`:
   - `Tests: succeeded 167, failed 2, canceled 0`, EXIT=1.
   - Failures: ClaimLength B1 test 1, "Weakened was not equal to Kept (ClaimLengthAdversarialSpec.scala:239)".
   - ClaimLength B1 test 2, "0 was not greater than or equal to 1 (ClaimLengthAdversarialSpec.scala:372)".
   - Everything else the brief listed passed unchanged: ClaimVerificationAdversarialSpec, the RenderedAnswer expectations, the RuntimeCrossModule round-trip, RuntimeEndToEnd, the benchmarks, AdversarialStorageLoadSpec and SparkExportToStorageLoadContractSpec.
3. Compile after the new files: the first attempt had 1 `[error]` (a ContentType overload in my test), which I fixed. The rerun gave `[success]`, EXIT=0, warnings only.
4. Targeted run of the 10 new or repaired specs, log `cross-targeted.log`: `Tests: succeeded 68, failed 2`, EXIT=1.
   - One failure was my test defect, fixed (see TEST RESULTS).
   - The other was the GATE finding.
5. `sbt --batch "crossModuleTests/scalafmtCheck" "crossModuleTests/Test/scalafmtCheck"`, log `cross-fmtcheck.log`: "scalafmt: Checking 14 Scala sources (…/tests)…", `[success]` twice, EXIT=0, no "isn't formatted properly" line.
6. FULL `sbt --batch "crossModuleTests/test"`, log `/Users/roserobot456/Projects/scholar_chain/target/phase10-logs/cross-module.log`:
   - "Run completed in 9 minutes, 48 seconds."
   - "Total number of tests run: 643", "Suites: completed 48, aborted 0".
   - "Tests: succeeded 642, failed 1, canceled 0, ignored 0, pending 0".
   - "Failed tests: scholarchain.adversarial.ServiceSocketAdversarialSpec", "Total time: 593 s", EXIT=1.
   - No sbt JVM was running afterwards.
   - No full `sbt check` was run, and `.claude/.last-test-run` was not touched.

TEST RESULTS (full run). All 45 new tests pass except the GATE test below. Every test in the six modified specs passes.

ServiceApiEndToEndSpec, all pass:
- "E2E: a coauthor-count question, ASYNC, from POST /v1/query to evidence and explain": 3 claims, 4 evidence IDs resolved through GET /v1/evidence.
- "E2E: a shortest-path question, synchronous, every hop backed by evidence content"
- "E2E: the evidence route reads rag's index and the persisted bundle, not the workflow"

ServiceRequiredCasesSpec (the ten spec cases), all 14 pass:
- "1 sync: AUTO within the budget answers 200 with a verified answer, a job and stored records"
- "2 async: ASYNC answers 202 with a job reference; the job then holds the result"
- "2 async: AUTO past the synchronous budget answers 202, and the job finishes later"
- "3 invalid JSON: 400 INVALID_JSON, typed, and nothing is created or run"
- "4 unsupported constraint: 422 naming only the known constraint; unknown keys are 400"
- "5 missing evidence: an unknown, unindexed or mismatched evidence ID is 404, never rebuilt"
- "5 missing evidence: a question the known graph cannot answer abstains, a successful job"
- "6 idempotent: the same key and body replay the same job, without running again"
- "7 timeout: a job past its deadline is FAILED with TIMED_OUT, and its result is 504"
- "7 timeout: a slow neighbourhood read is bounded by its route timeout with 504"
- "7 downstream failure: an unavailable store is 503 retryable with Retry-After, typed"
- "8 unauthorized: no or a wrong token is 401 with a challenge; the read token cannot query"
- "9 health vs readiness: liveness calls nothing; readiness fails with a failing dependency"
- "10 lifecycle: query -> every evidence link -> explain, over the known graph"

ServiceExamplesContractSpec, all 4 pass (15 example files, each with a contract):
- "every example file has a contract, decodes with the production codec, and re-encodes"
- "the request examples get their documented statuses from the live service"
- "every response example has the structure of the live body of its route"
- "the timed-out job example has the structure of a live timed-out job"

ServiceHttpAdversarialSpec, all 12 pass:
- oversized body 413, chunked 411, non-JSON media type 415
- a question with control, format or overlong text is 400 and is never echoed
- bad, overlong, control-character, wrong-kind and traversal IDs are refused before any store
- request, trace and idempotency header text is never echoed in any header or body
- missing, wrong, duplicate, short or other-scheme credentials are one 401; a wrong scope is 403
- the same key with another body is 409 revealing nothing; missing, double or non-UUID keys are 400
- a key past its time-to-live is spent: 409 IDEMPOTENCY_KEY_EXPIRED, never run again
- a port that throws with internals in its message gives a typed error that shows none
- /healthz calls nothing during a full outage; /readyz and /metrics hold no secret or user text
- injection text never reaches a graph parameter, an object key or a table key
- neighbourhood bound violations are 400 or 422; a tampered cursor is 400; pages are exact
- the graph breaker opens, refuses at once, half-opens, re-opens on a failed trial, and closes

ServiceSocketAdversarialSpec: 4 pass, 1 FAIL.
- PASS: "over the wire: chunked is 411, over the cap 413, wrong type 415, each typed; nothing runs".
- PASS: "over the wire: traversal and control bytes in a path or header are refused, never echoed".
- FAIL: "GATE over the wire: parser-level refusals (URI or header too long, NUL) carry trace IDs". Observed message:
  - "URI too long: status 414 without an X-Trace-Id header; body 'URI length exceeds the configured limit of 4096 characters'"
  - "URI too long: status 414 without the typed error body"
  - "header too long: status 431 without an X-Trace-Id header; body 'HTTP header value exceeds the configured limit of 4096 characters'"
  - "header too long: status 431 without the typed error body"
  - "NUL in path: status 400 without an X-Trace-Id header; body 'Illegal request-target: Invalid input '\u0000', expected pchar, '/', '?' or 'EOI' (line 1, column 16)'"
  - "NUL in path: status 400 without the typed error body"
- PASS: "a forced race of four same-key requests creates one running job and one record". Observed: 4 job records, 1 run, statuses (200, 202, 202, 202).
- PASS: "a forced race of one key with two different bodies: one is admitted, the other is 409".

ServiceStoreContractSpec, all 7 pass:
- QueryJob: the adapter accepts exactly the decided transitions, and core agrees, on both clients.
- QueryJob: a lost update is a CONFLICT; a skipped revision or a changed identity is refused.
- IdempotencyRecord: eight racing put-if-absent writes of one key admit exactly one; `decide` agrees.
- EvidenceIndex: rag writes one entry per bundle item; each checks against the stored bundle.
- EvidenceIndex: `bundlesOf` is bounded by its limit, and a limit outside [1, max] is refused.
- rag's index writes are read by the services evidence route, item for item.
- A Phase 7 store refuses an item planted under another record's key (the read-back check).

Production defect versus test defect:
- PRODUCTION GAP, owner service-engineer (`HttpServer.scala` Pekko server settings): the GATE failure above. Requests that Pekko's HTTP parser rejects (414, 431, 400) get Pekko's plain-text body, with no X-Trace-Id or X-Request-Id and no typed ErrorBody. This misses the spec gate "error responses include trace IDs". The body also echoes the configured limits and the parser's detail even though `verbose-error-messages = off`.
  - It is observed on a real socket. It does not depend on fakes or timing.
  - Pekko has a configurable parsing error handler, so the gap can probably be closed. That is not verified.
  - If the human decides parser-level errors are out of the gate's scope, this test's expectation changes only by that written decision.
- TEST DEFECT, fixed in the targeted run: my generic bad-ID list held a valid job ID. On /v1/jobs/{id} that ID is legal, so the route correctly answered 404 JOB_NOT_FOUND and read the store. I removed that input from the generic list. Wrong-kind IDs are still checked per route below it. No production expectation changed.

VALIDATION RESULTS: changed expectations, each derived from the decided rule and not from production output.
1. ClaimLengthAdversarialSpec :239, action KEPT → WEAKENED.
   - Rule: core VerificationReport v2. `permittedActions(VERIFIED)` = {KEPT, WEAKENED, REMOVED}, and its doc says "a VERIFIED claim shown only as a whole-sentence prefix is WEAKENED" (human decision 6, which closes L3).
   - Derivation: the test's own `wholeSentenceFit` gives both `in` and `out` non-empty, so the action is WEAKENED.
2. ClaimLengthAdversarialSpec :262, answer note: now the exact wording rag step d decided and the brief quotes ("Some claims are shown only in part, as those of their whole sentences that fit the claim text limit (a sentence is never cut); see each claim's uncertainty."). This is a fixed decided string, not derived.
   - Added: a VERIFIED claim carries no partial-support note ("shown only for the"), per the composer rule in rag step d.
   - Added: `shownTextHash` = `StableIds.textHash` of the shown AnswerClaim text, and `shownOrdinal` = its index in the answer.
3. ClaimLengthAdversarialSpec :367-372: the removed-for-length count now filters on status (VERIFIED or PARTIALLY_SUPPORTED) instead of action (KEPT or WEAKENED). A v2 claim removed for length is persisted REMOVED, so the old filter counted 0. Added: the "gone" claim is REMOVED with no hash and no ordinal; the "mixed" claim is WEAKENED with the hash of its expected text. The :23 comment is rewritten.
4. ShownTextSupport :149-152: the fit filter is widened to status-based, for the same reason.
   - New `shownActionProblems` encodes the v2 rule from my own fit: VERIFIED → KEPT, WEAKENED or REMOVED by fit; PARTIALLY_SUPPORTED → WEAKENED or REMOVED; anything else → REMOVED.
   - It also checks hash-of-the-answer-claim-text per shown review and dense ordinals.
   - :226 (`describe`) and :233 (`notShown`) are unchanged; both still hold under v2.
5. RuntimeWorlds:
   - The evidence index is wired: `Stores.index` is a `DynamoEvidenceIndexStore` over storage's fake client, passed as `RuntimePorts.evidenceIndex`.
   - `untypedParameter` now excludes `IdKind.Job` and `IdKind.IdempotencyKey`. Neither is ever a graph parameter, so the oracle is tightened, not loosened.
6. Additions only, no changed expectations:
   - RuntimeCrossModuleContractSpec: schema v2, `againstAnswer` for the report and the audit, and the persisted S3 audit decoded and compared entry by entry with the report and the answer.
   - RuntimeEndToEndSpec: v2 claims KEPT at ordinal i with hash = textHash(answer claim text), answerHash = textHash of the canonical answer JSON, and index entries against the bundle.
   - RenderedAnswerAdversarialSpec: the shown-text hash differs from the model-text hash, and the index table is included in the no-model-text scan.
7. Phase 7 read-back change: no existing test plants mismatching items. The baseline AdversarialStorageLoadSpec and SparkExportToStorageLoadContractSpec passed unchanged. The new planted-item test confirms the refusal.
8. End-to-end expected values come from the known-graph diagram: R3 has 3 distinct coauthors, and the shortest path is R1-R3-R4-R5 in 3 hops, one 2024 work per edge. They were not taken from services code.

ASSUMPTIONS:
- Services test sources are on the crossModuleTests classpath through test->test; this was confirmed by compiling. The examples are read from the repository path.
- `testOnly` within crossModuleTests counts as running only the crossModuleTests project.
- A loser job in the idempotency race is recorded FAILED with INTERNAL_ERROR ("Superseded"). The test asserts this from QueryService behaviour, not from a spec text.

RISKS / CAVEATS (what these tests do not prove):
- Every store, graph and object store is an in-memory fake or local client, and the model is LocalRuleModel (keyword rules). There is no real Neptune, DynamoDB, S3 or language model.
- COAUTHORS_OF_RESEARCHER and SHORTEST_COAUTHOR_PATH are answered by test stand-ins, because the Neptune fake does not implement them.
- Timing-based tests can flake on a loaded machine: job deadlines of 200 to 250 ms with a 600 ms model delay, a 200 ms neighbour timeout, and the synchronous budget of 50 ms.
- The race tests force concurrency with a read barrier on one JVM. This is not proof against a distributed race.
- Shown-text oracles still use the production renderer and `ClaimRenderer.join` (finding L4 remains for rendering).
- The marker `.claude/.last-test-run` is stale until the one full check.

MANUAL ACTION REQUIRED:
- The human decides whether the spec gate "error responses include trace IDs" covers errors rejected by the HTTP parser.
- Hook blocks (verbatim, for the record):
  - Four mid-edit formatter blocks while the baseline sbt ran, of the form: "format-scala: another sbt process is running in this project (pid 25235). Formatting of tests/adversarial/ClaimLengthAdversarialSpec.scala was NOT confirmed. Run 'sbt fmt' after that sbt finishes; 'sbt check' also verifies formatting." (also for ShownTextSupport.scala). They were cleared afterwards; the scalafmtCheck in command 5 passed.
  - The Stop hook block that is expected under rule 16.6: "BLOCKED by verify-tests-ran: source files changed after the last passing test marker: ./tests/adversarial/ServiceSocketAdversarialSpec.scala … Run: sbt check." I did not run `sbt check` and did not write the marker.
  - One foreground `sleep 240` was refused ("Blocked: sleep 240 followed by …"). I waited with until-loops instead.

BLOCKED-ON OWNER: service-engineer (through the orchestrator), for the parser-level trace-ID and typed-body gap, or a human decision that scopes the gate.

BLOCKED-ON EVIDENCE: `target/phase10-logs/cross-module.log` line 458 and the six lines after it (quoted in TEST RESULTS). The Pekko WARN lines in the targeted log: "Illegal request, responding with status '414 URI Too Long'", "'431 Request Header Fields Too Large'", and "'400 Bad Request': Illegal request-target: Invalid input '\u0000'".

NEXT GATE: S13 code-reviewer review of core, storage, services and tests (step g); then the service-engineer fix or a human decision on the GATE test; then step h docs; then the one full `sbt check` (step i).
