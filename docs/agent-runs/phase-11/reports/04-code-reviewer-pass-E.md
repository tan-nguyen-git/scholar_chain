# Report 04: code-reviewer, PASS E (tests)

Source: verbatim model output of the code-reviewer subagent, assembled by the orchestrator. Handback number 1 of 1. Work order first line: "You are review PASS E." (brief: `../briefs/03-code-reviewer-passes-A-F.md`). Received 2026-11-11 (UTC timestamp not recorded). The reviewer ran nothing; every finding is by reading. The orchestrator's spot-check of E1 is in `../STATE.md`.

---

PASS E

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: Phase 11, step b (S13), review pass E. Scope: the tests under `tests/**`, including the seven new specs, plus the module tests. The focus is item 10, and on confirming that the 5 failing tests fail only for D1 to D4. Brief: /Users/roserobot456/Projects/scholar_chain/docs/agent-runs/phase-11/briefs/03-code-reviewer-passes-A-F.md
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: none. I have no Bash. Every finding comes from reading files. I ran no test, and no hook blocked me.

FILES READ (all under /Users/roserobot456/Projects/scholar_chain/)
- docs/agent-runs/phase-11/briefs/03-code-reviewer-passes-A-F.md, docs/agent-runs/phase-11/STATE.md, docs/agent-runs/phase-11/reports/02-test-engineer-gap-tests.md
- The seven new specs, read in full: tests/adversarial/{ConfigOmission,S3VectorsThrottle,LoggingRedaction,NeptuneTimeout,ReorderedByline,MissingMetadata,ChunkInjection}AdversarialSpec.scala
- Shared test code: tests/adversarial/ShownTextSupport.scala, tests/end-to-end/ServiceRouteSupport.scala, tests/resources/logback-test.xml, and parts of tests/end-to-end/ServiceWorlds.scala
- Parts of module tests: modules/services/src/test/.../ResilienceApiSpec.scala:40-146, ReviewFixSpec.scala:50-169, tests/integration/ServiceRequiredCasesSpec.scala:290-314, tests/adversarial/AdversarialStorageLoadSpec.scala:805-844
- Production code, to check the stated defects: core/validation/Validation.scala:140-169, core/config/ScholarChainConfig.scala:138-149 and :540-619, services/Main.scala:80-169, rag/runtime/SemanticContextAgent.scala:160-184, core/ports/StorageError.scala (grep), storage/neptune/NeptuneGraphStore.scala (grep), hadoop SourceNormalizers.scala:237-238, Common.scala:311, testkit/Fx.scala:52
- Searches across all test trees for fixed sleeps and wall-clock checks, for weak assertions (`>= 200`, `succeed`, `||`), and for "is not a valid". Searched build.sbt for parallelExecution.

TEST RESULTS (as pasted in the brief and the step-a report, not observed by me): "Total number of tests run: 693", "Tests: succeeded 688, failed 5", "*** 5 TESTS FAILED ***", "EXIT=1".
VALIDATION RESULTS (as pasted, agent-reported): format check `[success]` twice, EXIT=0.

CARRIED CONDITIONS (stated, not hidden): `er-researcher-v1` is untuned and unvalidated, and identity confidence is UNCALIBRATED. Every runtime test uses fakes, local in-memory clients and the rule-based local model. Nothing ran against real AWS. The four AWS-tagged tests stay canceled, and a canceled test is not a pass.

## Do the 5 failing tests fail only for the stated defect? (by reading)

Observed lines:
- **ConfigOmissionAdversarialSpec:58, D1.** Confirmed. For entries (a) to (d), the test fails only if the refusal does not name the key or contains the marker.
  - `Validation.scala:155` is `s"is not a valid $what: '$value'"`.
  - These keys reach `matches`: `application.region` (ScholarChainConfig.scala:579), `storage.rawBucket` (:580, through `bucket` at :557), `neptune.endpoint` (:585) and `dynamodb.queryJobTable` (:610, through `table` at :558). Each passes its own key as the path, so the "names the key" branch holds. The marker branch is the only one that fires.
  - `neptune.port=MARK21E` is a type error and never reaches :590. This agrees with the report's "not echoed".
- **ConfigOmissionAdversarialSpec:73, D1.** Confirmed. It is the same `matches` path as :585, with the same cause. It repeats :58 for one key.
- **ConfigOmissionAdversarialSpec:138, D2.** Confirmed, but it is entirely downstream of D1. `Main.scala:115` is `.map(e => s"configuration: ${e.message}")`. The config check runs before the export loader (:112-117), so the `fail` loader at test :100 is never reached. See E3.
- **ConfigOmissionAdversarialSpec:188, D3.** Confirmed. `NeptuneGraphStore` (:53-61) does not validate `graphName`. `graphName` is the resource in `.guard(graphName, ...)` (:363). `StorageError.scala:146-151` requires "a logical resource name, never an endpoint, ARN or URL". The two names contain "123456789012" and "amazonaws.com", so both problem branches fire for D3 alone. The control half (:221-235) shows that the same throttled read under a logical name is valid.
- **S3VectorsThrottleAdversarialSpec:294, D4.** Confirmed. `SemanticContextAgent.scala:174` is `.map(e => s"${index.wire}: vector query failed: ${e.render}")`. Test :281 passes with the same body under `Leaks`, so the only extra term in `ApiLeaks` ("Exception", :61) is what fails :294. That is D4 and nothing else.

Severity grading: D1 MEDIUM, agreed. D2 is a consequence of D1 (E3). D3 LOW, agreed. D4 LOW, agreed, though its fix scope is incomplete (E4).

## FINDINGS

| ID | Sev | File:line | Failing input / evidence | Impact | Owner |
|---|---|---|---|---|---|
| E1 | MEDIUM | modules/core/src/main/scala/scholarchain/core/config/ScholarChainConfig.scala:561-569 (code); tests/adversarial/ConfigOmissionAdversarialSpec.scala:48-54 (test gap) | `distinctValues` writes `entries.map((k, v) => s"$k=$v").mkString(", ")` into the error. Input: set `SCHOLARCHAIN_DYNAMODB_QUERY_JOB_TABLE` and the idempotency table to the same valid name holding a marker, for example `ops-MARK21X`. Every one of the eight table values is then echoed. Test :58 has no duplicate-value case, so a D1 fix limited to `Validation.scala:155` turns every Phase 11 test green while this echo stays. :590 (`got ${c.neptune.port}`) also echoes an out-of-range numeric value. That is low risk, but it breaks the "never a value" rule the spec asserts. | A second echo site of the D1 class goes undetected. The D1 repair can be declared done while still incomplete. | test-engineer (add a duplicate-table case and an out-of-range port case to :58); domain-engineer (include :568 and :590 in the D1 repair) |
| E2 | LOW | tests/adversarial/S3VectorsThrottleAdversarialSpec.scala:225-226 | The test asserts that the gap contains "vector query failed" and "LIMIT_EXCEEDED". This gap is the same text the API shows as `uncertainty`, which is what :294 tests. A D4 fix that rewords or removes the rendered error breaks :212 even when its behaviour is correct. | Two tests constrain the same string, so the rag-engineer fix must keep both substrings and drop only the class name. Harmless if that is known. Otherwise a correct D4 repair turns :212 red. | rag-engineer (keep the kind code and drop the class name); test-engineer (accept a value-free wording if the fix changes it) |
| E3 | LOW | tests/adversarial/ConfigOmissionAdversarialSpec.scala:138; modules/services/src/main/scala/scholarchain/services/Main.scala:115 | `Main.start` only forwards `e.message`. When D1 is fixed in core, :138 passes with no change in services. | D2 is not an independent defect, and the test cannot show a service-side repair. Routing D2 to service-engineer is optional defence in depth, which needs its own test if wanted. | orchestrator (routing); service-engineer only if defence in depth is chosen |
| E4 | LOW | modules/rag/src/main/scala/scholarchain/rag/runtime/SemanticContextAgent.scala:160 (code); S3VectorsThrottleAdversarialSpec:294 (test gap) | Line 160 also puts `e.render` into a gap: `s"semantic retrieval skipped: the query could not be embedded (${e.render})"`. No test drives an embedding failure to the API and checks the client text. Inference, not verified: that render may also contain internal text. | A D4 fix at :174 alone could leave a parallel client-facing leak untested. | test-engineer (add an embedder-failure case over the API); rag-engineer (cover :160 in the D4 fix) |
| E5 | LOW | tests/adversarial/LoggingRedactionAdversarialSpec.scala:297, :166, :206 | The parser-refusal check relies on `Thread.sleep(300L)` to "let the server finish its log line". Async job checks stop capturing when `awaitJob` sees a terminal state. A log line written after the window is not captured: a leak in it passes (false pass), and a late route line fails the test (flaky false failure). | Timing-dependent oracle in the only log-capture test. | test-engineer (poll the appender until the expected line appears, with a bound, and keep capturing until the harness has closed or the executor is idle) |
| E6 | LOW | LoggingRedactionAdversarialSpec.scala:214, :266, :171-172 | `should be >= 200` accepts any status. In test 2, the object-store step is not shown to have produced its own log line, because the WARN `job=` check at :220 can be met by the earlier graph or DynamoDB steps. :171-172 accepts either of two 401 lines and never checks the 403 route line. | Weak non-vacuity. Test 3 (:241) does cover the object-store warning on its own, so the risk is small. | test-engineer |
| E7 | LOW | ConfigOmissionAdversarialSpec.scala:208 | Only `IllegalArgumentException` counts as a refusal. A D3 fix that refuses through an Either-returning smart constructor or another exception type is reported as "unexpected ...". | Over-specified oracle. It may reject a correct D3 repair. | storage-engineer and test-engineer to agree the refusal shape before the fix |
| E8 | LOW | modules/services/src/test/scala/scholarchain/services/ReviewFixSpec.scala:65-66, :149; ResilienceApiSpec.scala:134 | `Thread.sleep(100L); ran.get() shouldBe false` would pass if broken code ran the queued task after more than 100 ms. `Thread.sleep(800L) // the admission lands in the background` gives a false failure on a loaded JVM. The TTL test relies on a 2.1 s sleep against a 1 s TTL. | Timing-dependent module tests. One can hide a regression; the others can flake. | service-engineer |
| E9 | LOW | MissingMetadataAdversarialSpec.scala:109, :120; ChunkInjectionAdversarialSpec.scala:166-172 | The abstention tests assert the plan that `LocalRuleModel` produces (`Vector(QueryOperation.Institutions)`, `Vector(QueryOperation.Topics)`). The rule-model half (a) of the injection test cannot obey by construction, so it proves only that the hostile text was retrieved. | Tied to the local rule model. The author disclosed this. Half (b), with the obeying scripted model, is the real check and is sound. | test-engineer (note only); carried condition |

## VERIFIED-NO-FINDING (by reading)
- NeptuneTimeoutAdversarialSpec:
  - Call counts come from the test's own `TimingOutClient` (:99-108), and bounds come from the `RetryPolicy` the test passes. The oracle is independent.
  - `assertSafe` combines an independent substring list (:49-56) with the core contract validator.
  - The upsert test checks `fake.nodes shouldBe empty` (:186).
- S3VectorsThrottleAdversarialSpec:
  - The healthy-vs-flaky comparison (:148-160, :212-237) is metamorphic and does not reuse production output as truth.
  - Non-vacuity is asserted (:220).
  - `putCalls shouldBe 0` and `vectorCount ... 0` (:197-198) prove nothing is written.
- ChunkInjectionAdversarialSpec:
  - Half (b) asserts that the hostile text reached the model only in `semanticContext` (:180).
  - It asserts exactly two "42" drafts, which proves the hostile evidence was retrieved and cited (:182).
  - Both drafts are not VERIFIED and not shown.
- MissingMetadataAdversarialSpec:
  - `INSTITUTIONS_EMITTED` and the "institutions" and "rejects" outputs are real names (SourceNormalizers.scala:237-238, Common.scala:311), so the zero checks at :59-60 are not vacuous.
  - The profile-absent tests first prove the profile is retrieved when healthy (:167, :186).
- ReorderedBylineAdversarialSpec:
  - Expectations come from the bylines the test writes, and `author_order_agreement` is computed by hand (:198-200).
  - `idOf` is taken from the base run, which is a metamorphic check, not a self-oracle.
- LoggingRedactionAdversarialSpec:
  - The capture fails if SLF4J is not bound to logback (:57-63). Levels and additivity are restored (:76-83).
  - tests/resources/logback-test.xml sets only a root level of ERROR, with no per-logger override that would hide `scholarchain.*` lines.
  - build.sbt:126 and :396 set `Test / parallelExecution := false`, so other suites cannot inject log lines into the capture.
  - `LeakyObjects` builds a raw `StorageError.Transient` and bypasses `SafeText.sanitize` on purpose (:105), which is a valid adversarial input.
- ConfigOmissionAdversarialSpec:121: the temporary config file removes exactly one line (:124) and is deleted in `finally`.
- ShownTextSupport recomputes the whole-sentence fit from the decided rule and does not call the composer's fit (:51-74).
- The D1 fix does not conflict with existing expectations. The only test text containing "is not a valid" is a comment at AdversarialStorageLoadSpec.scala:818.

## NOT VERIFIABLE BY READING
- That the 5 tests fail and the 688 pass at runtime. I have only the pasted log lines.
- Whether test-built SDK exceptions match what the AWS SDK builds from a live error. The Neptune error table (500 for TimeLimitExceeded, 408 for ClientTimeout) is the author's own knowledge, as the author states.
- What `EmbeddingError.render` contains on the :160 path (E4).
- Pekko-internal logging, which is not routed through SLF4J and so is not captured (disclosed by the author).
- Whether any logback appender is attached at runtime beyond the test configuration.
- How flaky the timing-dependent tests are in practice (E5, E8).
- I reviewed the module test trees only by targeted search and sampling, not file by file. There are 119 module test files plus about 48 cross-module specs, and only the seven new specs were read in full.

ASSUMPTIONS: none presented as observed. E4's leak content is an inference.
RISKS: A D1 repair limited to Validation.scala:155 would make every Phase 11 test pass while ScholarChainConfig.scala:568 still echoes values (E1).

VERDICT: REQUEST_CHANGES. The five intended failures are sound and point at D1 to D4 only. Before the repair round closes:
- E1 should be covered by a test and included in the D1 fix.
- E2 and E7 should be coordinated with the D4 and D3 fix shapes.
- E4 and E5 should be addressed.

MANUAL ACTION REQUIRED: none.
BLOCKED-ON OWNER: none.
BLOCKED-ON EVIDENCE: n/a.
NEXT GATE: The orchestrator collects passes A to F. Repairs are routed at step d:
- domain-engineer: D1, together with E1.
- storage-engineer: D3, together with E7.
- rag-engineer: D4, together with E2 and E4.
- test-engineer: E1 to E7 test changes.
- service-engineer: E8, and D2 only if defence in depth is chosen.

Then test-engineer reruns the specs, code-reviewer reviews the fixes, and the one full `sbt check` runs.
