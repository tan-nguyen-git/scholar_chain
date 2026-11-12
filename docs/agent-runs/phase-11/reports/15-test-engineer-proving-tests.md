# Report 15: test-engineer, proving tests for the Phase 11 repairs and rerun (step e1)

Source: verbatim model output of the test-engineer subagent, assembled by the orchestrator. Handback number 1 of 1. Work order first line: "Use the test-engineer agent. You own `tests/**` only." (brief: `../briefs/15-test-engineer-proving-tests.md`). Received 2026-11-11 (UTC timestamp not recorded). The orchestrator's check of the central claims is in `../STATE.md`.

---

STATUS: COMPLETE

OWNER: test-engineer

WORK ORDER: Phase 11 step e (S12). Brief: /Users/roserobot456/Projects/scholar_chain/docs/agent-runs/phase-11/briefs/15-test-engineer-proving-tests.md. Scope: proving tests for the repairs in reports 09-14, the five step-a failures, the E1 and E5/E6 changes, and repair fallout under tests/**.

Summary: I added 38 tests and ran `crossModuleTests/test` once. All 731 tests passed: 0 failed, 0 canceled. That includes the five step-a tests that failed at step a. No test exposed a production defect, so there is nothing to route.

FILES CREATED (all under tests/**):
- /Users/roserobot456/Projects/scholar_chain/tests/adversarial/DblpUnclosedRecordAdversarialSpec.scala (A-1)
- /Users/roserobot456/Projects/scholar_chain/tests/adversarial/DatasetArgumentAdversarialSpec.scala (A-4)
- /Users/roserobot456/Projects/scholar_chain/tests/adversarial/DisputedOrcidAndChainedClusterAdversarialSpec.scala (A-2, A-3)
- /Users/roserobot456/Projects/scholar_chain/tests/adversarial/VectorSpecLoadCountResourceNameAdversarialSpec.scala (B1, B2, D3)
- /Users/roserobot456/Projects/scholar_chain/tests/adversarial/ClientGapRedactionAdversarialSpec.scala (C1, E4)
- /Users/roserobot456/Projects/scholar_chain/tests/adversarial/AnswerRuleAndBudgetAdversarialSpec.scala (C2, C3)
- /Users/roserobot456/Projects/scholar_chain/tests/adversarial/IdempotencyFingerprintAdversarialSpec.scala (D-4)
- /Users/roserobot456/Projects/scholar_chain/tests/adversarial/PekkoHeaderLoggingAdversarialSpec.scala (D-3). It also holds a test-only Pekko logger class, `PekkoEventCapture`.
- Launch script (not source): /Users/roserobot456/Projects/scholar_chain/target/phase11-logs/run-step-e.sh

FILES MODIFIED (my own step-a specs only; no production file, no module test):
- /Users/roserobot456/Projects/scholar_chain/tests/adversarial/ConfigOmissionAdversarialSpec.scala: two E1 tests added. No existing test or expectation changed.
- /Users/roserobot456/Projects/scholar_chain/tests/adversarial/LoggingRedactionAdversarialSpec.scala: E5/E6 changes, listed under "Existing tests changed".

COMMANDS RUN (one sbt JVM at a time; `ps -axo pid,command | grep "[j]ava.*sbt"` printed `none` before every start). Each ran through `nohup bash target/phase11-logs/run-step-e.sh <log> <tasks>` and was polled until its `EXIT=` line. Logs are in /Users/roserobot456/Projects/scholar_chain/target/phase11-logs/:
1. dev-e-compile.log: `crossModuleTests/Test/compile` → `[success]`, EXIT=0. This shows the repairs caused no compile break in tests/**.
2. dev-e-baseline.log: `crossModuleTests/testOnly scholarchain.*`, a dev run of the existing suite before I added tests, to find repair fallout. Disclosed because it is effectively a full run: "Total number of tests run: 693", "Tests: succeeded 693, failed 0, canceled 0", EXIT=0.
3. dev-e-new1.log: `scalafmtOnly` on the new and changed files, then testOnly → compile error (missing imports), EXIT=1. Fixed.
4. dev-e-new2.log: testOnly of the 11 specs → 57 run, 56 succeeded, 1 failed (C1, a test-design fault: my injected failures opened the graph breaker for the next question). Fixed with a fresh harness per fault.
5. dev-e-c1.log: four debug runs of ClientGapRedactionAdversarialSpec. The last one passed with EXIT=0; the debug prints are removed.
6. dev-e-new3.log: `crossModuleTests/scalafmtCheck`, `crossModuleTests/Test/scalafmtCheck`, then testOnly of 4 specs → `[success]` twice, "Tests: succeeded 11, failed 0", EXIT=0.
7. crossmodule-step-e.log: `sbt --batch crossModuleTests/test`, run once.
- Read-only commands: grep, sed, git diff and git status.
- I did not run `sbt check` or any root task, did not write `.claude/.last-test-run`, and ran no Bash source rewrites.

TEST RESULTS (observed in /Users/roserobot456/Projects/scholar_chain/target/phase11-logs/crossmodule-step-e.log):
```
[info] Total number of tests run: 731
[info] Suites: completed 64, aborted 0
[info] Tests: succeeded 731, failed 0, canceled 0, ignored 0, pending 0
[info] All tests passed.
[success] Total time: 626 s (0:10:26.0), completed Nov 11, 2026, 9:54:03 PM
EXIT=0
```
- The same log has 0 `[warn]` lines and 0 "isn't formatted" lines.
- 731 = 693 (step-a count) + 38 new.

New tests per group:

| Group | New tests | Notes |
|---|---|---|
| A-1 | 5 | |
| A-4 | 7 | 1 premise, 1 control |
| A-2 / A-3 | 7 | 2 premise, 2 control |
| B1 | 3 | |
| B2 | 3 | 1 control |
| D3 | 2 | 1 control |
| C1 / E4 | 2 | |
| C2 | 1 | |
| C3 | 2 | |
| D-4 | 2 | |
| D-3 | 2 | 1 control |
| E1 | 2 | |

All 38 pass.

Step-a reruns (section 1), all PASS with the same expectations, no test changed:
- ConfigOmissionAdversarialSpec :58, :73, :166 (was :138), :216 (was :188).
- S3VectorsThrottleAdversarialSpec :294.
- E7: the refusal shape stays IllegalArgumentException.
- E2: :212 still passes with the kept substrings "vector query failed" and "LIMIT_EXCEEDED".

REPAIR-TO-TEST MAP (file:line, name, result; why it fails on the old behaviour). The old-code reasoning is by reading the reports' diffs, not a mutation run, except D-3, where a control test runs the old configuration.

**A-1**, DblpUnclosedRecordAdversarialSpec, all PASS:
- :103 "A-1: unclosed A before valid B and C: 1 MALFORMED_RECORD, B and C kept, INPUT_RECORDS 3". Run for A as `<article>` and as `<inproceedings>`. Old: A ended only at its own close tag, so B (and C) were swallowed into A's value, giving INPUT_RECORDS below 3 and B/C missing.
- :119 "the reader hands out A alone: B and C are separate values and A holds neither". Old: A's value contained B.
- :135 "same accepted set, reject set and counters for every split size, incl. inside A". Split sizes: posA+5, posA+40, posB-1, posB (boundary exactly at B), posB+1, 64, 97, 150, plus the exact-split reader. Old: swallowing.
- :175 "an over-cap record is exactly one reject, OVERSIZE_INPUT_RECORDS 1, the next is kept". Cap 256 bytes via `scholarchain.dblp.maxRecordBytes`; a control without the cap accepts the record. Old: no cap and no counter, so the record was accepted.
- :201 "an unclosed record at end of input is one reject, and its buffer stays within the cap". Asserted through the over-cap marker value: the handed-out prefix is at most 128 bytes. Old: the whole record was buffered and there was no marker.

**A-4**, DatasetArgumentAdversarialSpec, all PASS:
- :57 "JobMain normalize without dataset= or without version= is refused, naming it". Old: defaults dblp / 2026-11-01, and the job ran.
- :73 "normalize with a dataset id of another source is refused". Cases: crossref on openalex, openalex on crossref, dblp on openalex. Old: no check, and the inputs exist.
- :111 "unknown or misspelled id (`ds-UNKNOWNMARK44`, `openAlex`)". Old: mapped to DBLP.
- :136 "dblp-extract with dataset=openalex, an unknown or a misspelled id (DBLP)". Old: no check.
- :146 "export with an unknown exportDataset id is refused, naming the argument". Old: no check.
- Every refusal must name the argument (`dataset=` / `exportDataset=`) and must not contain the given value.
- :51 premise and :155 control. Not proving tests; they would pass on the old code too.

**A-2**, DisputedOrcidAndChainedClusterAdversarialSpec, all PASS:
- :84 "two clusters asserting one ORCID: no throw, two distinct scr:v1 ids, both flagged". Uses the reviewer's exact A/B/C/D input. Asserts `CLUSTER_ORCID_DISPUTED` on each non-anchor member, clusters_orcid_disputed=2, orcids_split_across_identities=1, and 4 assignments, none of them `orcid:`. Old: both clusters took `orcid:o`, so Assignments.build threw.
- :123 "a cluster versus a singleton asserting the same ORCID: the cluster is disputed". Counters 1 and 1. Old: the cluster kept `orcid:o`.
- :78 premise and :152 control. Not proving.

**A-3**, same spec, all PASS:
- :204 "the chained cluster is still merged; M2 and M3 are flagged; counters as the rule says". Seven 'Wei Zhang' mentions, maxBlockSize 5, FALLBACK_KEYS: M1~M2 meet only in a coauthor block and M1~M3 only in a venue-year block. Assertions:
  - the non-anchor members among M2/M3 carry `CLUSTER_CHAINED_PAIR_NOT_EVALUATED` with `cluster_pairs_not_evaluated` = 1.0;
  - counters: not_evaluated 1, unresolved 0, mentions_chained 2, clusters_merged_chained 1.
  - Old: no reason code, feature or counters.
- :190 premise: the blocking really gives exactly the pairs {M1,M2} and {M1,M3}.
- :241 control: a fully compared cluster has no chain code and only `cluster_size`.

**B1**, VectorSpecLoadCountResourceNameAdversarialSpec, all PASS:
- :78 "two models with their own vector buckets each describe their own spec and provenance". Expects 2 spec objects. Old: one shared key; B's spec CONFLICT was ignored, so describeIndex(B) read A's dimension-3 spec against the dimension-4 index → Left.
- :96 "a spec conflicting in a non-provenance field is CONDITION_FAILED and stores nothing". Differs only in embeddingModelId, so the service index agrees. Old: the put outcome was discarded → Right.
- :111 "an identical rewrite and a provenance-only difference are accepted; provenance kept". This encodes the storage engineer's deliberate narrowing (still awaiting reviewer and human confirmation). It is not a proving test: the old code also accepted these.

**B2**, same spec, all PASS:
- :199 "recordCount 100 against 99 rows and against 101 rows is refused with ZERO items". Old: rows were put before countCheck, so 99 or more items remained.
- :222 "two tables where one count is wrong: nothing is written for the other table either". Both table orders are tested. Old: the first table's items remained.
- :213 control: 100 of 100 load.

**D3**, same spec, all PASS:
- :284 "every adapter refuses an ARN, an endpoint, an AWS host and an account name, value-free". Covers all 13 constructions: NeptuneGraphStore, LocalAnalyticsGraphStore, DynamoServingTable, the 8 Dynamo*Store classes, and S3VectorsStore for both vectorBucket and specBucket. Old: the constructors accepted any name.
- :302 control: logical names still construct.

**D1/D2 reruns**: ConfigOmissionAdversarialSpec :58, :73, :166 PASS (were FAIL at step a). D3 rerun :216 PASS. D4 rerun S3VectorsThrottleAdversarialSpec :294 PASS.

**C1 / E4 / D4**, ClientGapRedactionAdversarialSpec, PASS:
- :151 "a failing and a throwing graph read reach the client as the kind code only". The graph queries are observed per question, and each is failed in a fresh harness, so the injected failures do not open the graph breaker.
  - Observed: COMMUNITY_SUMMARY_BY_ID, CROSS_COMMUNITY_EDGES_OF_COMMUNITY and COMMUNITY_MEMBERS failures still give 200 ANSWERED with the gap shown.
  - Non-vacuous: the test requires at least one "<QUERY> failed: TRANSIENT" and one "<QUERY> failed: UNDERLYING_FAILURE" shown.
  - No response body contains "Exception", the ARN, the account number, "amazonaws", the markers or the resource marker.
  - Old: the gap held the e.render resource name plus "ThrottlingException", or "IllegalStateException".
- :188 "an embedder failure reaches the client as RETRYABLE or FINAL only". Old: "(... [RETRYABLE] BedrockRuntimeException ... EMB-SECRET-7742)".

**C2**, AnswerRuleAndBudgetAdversarialSpec :211, PASS: "evidence cut for the context budget is in the uncertainty and the audit, as a count".
- N = the number of semantic items sent to the model with the full budget. The budget is set to exactly the graph-evidence size.
- Asserts the uncertainty includes "N evidence items exceed the context budget" and metricVersions has `evidenceOmittedForContextBudget` = N, in memory and in the persisted audit.
- No omitted ID or snippet appears in either. The full-budget run has neither the text nor the key.
- Old: the count was told only to the model.

**C3**, same spec, PASS:
- :174 "a shown identity, time-window or identity-key claim alone gives ABSTAINED_EVIDENCE". The scripted model drafts exactly one claim.
  - Non-vacuous: exactly 1 claim is shown in each case.
  - Asserts the fixed failure text and an audit consistent with the result: outcome, answerHash equal to `QueryAudit.answerHashOf(answer)`, the claim count, and persisted audit equal to the in-memory one.
  - Old rule: "any shown claim" → ANSWERED.
- :188 "one collaboration claim plus an identity claim stays ANSWERED". Not proving on its own (the old code also answered); it is the positive half of the rule.

**D-3**, PekkoHeaderLoggingAdversarialSpec, PASS:
- :185 "the production server logs no malformed Authorization header value anywhere". Runs the production `HttpServer.pekkoConfig` server over a raw socket.
- :199 control: "with Pekko's default parsing settings put back, the header value is logged". This is the observed evidence that :185 fails on the old configuration. Observed info line: "marker lines: pekko bus 1, logback 0, stdout/stderr false; first pekko line: LogLevel(2) org.apache.pekko.actor.ActorSystemImpl(pekko-header-logging) Illegal header: Illegal 'authorization' header: Invalid input '{', expected WSP, CRLF, ...".
- This confirms the D-3 premise by execution. The pre-repair defaults log the header value at WARNING; the repaired configuration does not.
- What could and could not be captured:
  - Pekko's own logging is captured through a test-registered `pekko.loggers` actor on Pekko's event bus. That is the bus the header parser warns through; Pekko is still not routed through SLF4J.
  - While the test runs, my capture logger replaces Pekko's default stdout logger.
  - System.out and System.err are teed, but Scala's `Console.out` on actor threads is not redirected.
  - Non-vacuity: a canary warning on the bus and the services' route line must both be captured.

**D-4**, IdempotencyFingerprintAdversarialSpec, PASS:
- :49 "absent, null and AUTO mode, absent, null and {} constraints replay one job". Six bodies (including a reordered, spaced one); each in turn is the first body. Every other body replays with the same jobId and `Idempotent-Replayed: true`; the planner call count is unchanged and 1 job is stored. Old: the raw-body fingerprint made mode absent vs "AUTO" conflict.
- :71 "a different question or ASYNC versus AUTO under one key is 409 IDEMPOTENCY_CONFLICT". Also covers "q " vs "q" and ASYNC-first then absent/null. Not proving; the old code also gave 409.

**E1**, ConfigOmissionAdversarialSpec, PASS:
- :88 "two tables with the same name are refused by key, and no table name is repeated". Old: the message listed `k=v` for every table.
- :105 "an out-of-range port is refused by key, and the number is not repeated". Old: "got 70493".

**E5/E6**, LoggingRedactionAdversarialSpec, all PASS:
- :175, :240, :293, :335. The changes are listed below.

EXISTING TESTS CHANGED:
- Repair fallout: none needed. The baseline run passed all 693 before any edit, and the compile was clean, so no test used `QueryRequest.parsed`, the old spec key, the old gap texts or a refused name.
- LoggingRedactionAdversarialSpec (my own step-a tests, E5/E6 per reviewer report 04). The two new 503 expectations come from docs/services.md lines 113, 128 and 286 (rule M5), not from output.
  - The capture helper now hands the body a reader of the lines so far.
  - :175: old `routeLines.exists("route=/v1/query status=401") || routeLines.exists("route=/metrics status=401")` → new: both `route=/metrics status=401` AND `route=/v1/query status=403`. Capture is also kept until the worker pools are idle and the job-read line is seen.
  - :240: old `should be >= 200` for the object-store step → new `shouldBe 503`, plus a bounded wait for its own `WARN ... condition=AUDIT_INCOMPLETE` line. Capture is kept until the pools are idle after the async job.
  - :293: old `should be >= 200` → new `shouldBe 503`, plus the AUDIT_INCOMPLETE line.
  - :335: old `Thread.sleep(300L)` → new bounded 10 s poll for `route=unparsed status=`.
- ConfigOmissionAdversarialSpec: additions only.

FAILING TESTS / PRODUCTION DEFECTS: none. No test failed in the final run.

VALIDATION RESULTS:
- `crossModuleTests/scalafmtCheck` and `crossModuleTests/Test/scalafmtCheck`: `[success]` twice (dev-e-new3.log, EXIT=0). This ran after my last source edit. 0 "isn't formatted" lines in that log and in the final log.
- Hook blocks observed: the PostToolUse formatter refused to confirm formatting several times while my dev sbt ran. Exact text: "format-scala: another sbt process is running in this project (pid 48901). Formatting of tests/adversarial/<file> was NOT confirmed. Run 'sbt fmt' after that sbt finishes; 'sbt check' also verifies formatting." I then formatted with `crossModuleTests/scalafmtOnly <absolute paths>` and confirmed with scalafmtCheck. No Bash hook block occurred.
- SubagentStop (rule 16.6): a stale-marker block is expected because I changed .scala files under tests/ and ran only crossModuleTests. I had not seen its text when writing this report. The `crossModuleTests/test` result above goes with it. I did not run `sbt check` and did not write the marker.
- No sbt was running at the end (`ps` printed `none`). `git status` shows changes only under tests/adversarial from me; the modules/** changes are the owners'.

ASSUMPTIONS (not observed):
- Each "fails on the old code" claim is reasoning from the repair diffs. The only executed old-behaviour evidence is the D-3 control.
- C1 relies on the local rule model's plans. Community questions run several graph queries, so one failure still answers; a hosted model may plan differently.
- A-2 and A-3 rely on the pinned DBLP label rules (equal suffix-less labels are accepted; a shared ORCID with different suffixes is a CONFLICT), checked as premise tests.
- B2 identifies rows by valid ORCID-derived researcher ids, whose ISO 7064 check digit I computed in the test.

RISKS:
- B1 :111 encodes the storage engineer's provenance-only narrowing. If the reviewer or human rejects it, that test's expectation needs a recorded human decision.
- D-3 swaps Pekko's logger destination (`pekko.loggers`) in the test system; everything else is the production configuration.
- LoggingRedaction's idle check reads thread states of the services pools by name (`sc-services-workflow`, `sc-services-blocking`). A thread waiting on something other than its queue would look idle. The check is bounded at 10 s.
- C1 builds about 20 harnesses; this adds about 1 s.

MANUAL ACTION REQUIRED: none.

BLOCKED-ON OWNER: none.

BLOCKED-ON EVIDENCE: n/a.

NEXT GATE:
- S13 code-reviewer: a fresh review of the step-d diffs and of these tests, including confirmation of the B1 provenance-only rule.
- Then documentation-engineer.
- Then the phase's one full `sbt check` (rule 16.1), which also clears the expected SubagentStop marker block.
