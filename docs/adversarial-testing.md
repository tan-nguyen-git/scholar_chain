# Adversarial testing and coverage report (Phase 11, stages S12 and S13)

Status: DRAFT for the Phase 11 human gate, dated 2026-11-11, branch `main`, base commit `5a6f4cc`. **The Phase 11 work is still UNCOMMITTED and the human gate is open.** *Updated 2026-11-11 (step g2, [brief 20](agent-runs/phase-11/briefs/20-documentation-engineer-full-check-counts.md)):* **the phase's one full `sbt check` has run and passed**: LOG `check.log` line 3815 "markTestRun: wrote ...", line 3816 "Total time: 1611 s (0:26:51.0)", line 3818 `EXIT=0`; nine `Tests:` lines, all `failed 0`, 2990 succeeded, 4 canceled (section 3.3; [report 20](agent-runs/phase-11/reports/20-test-engineer-full-sbt-check.md)). Sections 3.1 and 3.2 keep the single-project and `crossModuleTests` runs that came before it. The test-engineer step e2 ([brief 17](agent-runs/phase-11/briefs/17-test-engineer-low-test-items.md), [report 18](agent-runs/phase-11/reports/18-test-engineer-low-test-items.md)) added 7 tests and tightened others, so `crossModuleTests` has 738 tests in the full check (731 + 7). **No review verdict here is final:** the repair reviews G1 and G2 were APPROVE WITH FINDINGS by reading, and the step e2 test changes were not reviewed.

Author: documentation-engineer (S19, step g, [brief 18](agent-runs/phase-11/briefs/18-documentation-engineer-phase11-docs.md)). The author ran no sbt, no test and no probe. Every claim is quoted from a log, a report or the source, and marked:

| Mark | Meaning |
|---|---|
| LOG | a line in a file under `target/phase11-logs/` (file and line given). `target/` is git-ignored, so a clone does not have these logs; [STATE.md](agent-runs/phase-11/STATE.md) records the orchestrator's reading of the same lines |
| REPORT nn | agent-reported in `docs/agent-runs/phase-11/reports/nn-*.md`. Not replayed by the author |
| STATE | the orchestrator's ledger [STATE.md](agent-runs/phase-11/STATE.md), row or section named |
| SRC | read by the author in the current source (path and line). Not executed |
| AUTHOR | observed by the author with a read-only command (named in place) |
| ASSUMPTION | the author's inference. Not observed |

Sources: [report 01](agent-runs/phase-11/reports/01-explore-coverage-matrix.md) (coverage matrix, step 0), [report 02](agent-runs/phase-11/reports/02-test-engineer-gap-tests.md) (gap tests, step a), review passes [F](agent-runs/phase-11/reports/03-code-reviewer-pass-F.md), [E](agent-runs/phase-11/reports/04-code-reviewer-pass-E.md), [C](agent-runs/phase-11/reports/05-code-reviewer-pass-C.md), [D](agent-runs/phase-11/reports/06-code-reviewer-pass-D.md), [B](agent-runs/phase-11/reports/07-code-reviewer-pass-B.md), [A](agent-runs/phase-11/reports/08-code-reviewer-pass-A.md) (step b), owner repairs [09](agent-runs/phase-11/reports/09-domain-engineer-config-echo.md), [10](agent-runs/phase-11/reports/10-storage-engineer-b1-b2-d3.md), [11](agent-runs/phase-11/reports/11-rag-engineer-d4-c1-c2-c3.md), [12](agent-runs/phase-11/reports/12-service-engineer-d3-d4.md), [13](agent-runs/phase-11/reports/13-hadoop-engineer-a1-a4.md), [14](agent-runs/phase-11/reports/14-entity-resolution-engineer-a2-a3.md) (step d), proving tests [15](agent-runs/phase-11/reports/15-test-engineer-proving-tests.md) (step e), repair reviews [G1](agent-runs/phase-11/reports/16-code-reviewer-repair-review-G1.md) and [G2](agent-runs/phase-11/reports/17-code-reviewer-repair-review-G2.md) (step f), and the human decisions in [STATE.md](agent-runs/phase-11/STATE.md). Work order: [prompt.md](agent-runs/phase-11/prompt.md).

## 0. Read this first

1. **Fakes and local clients only.** Every test runs on in-memory fakes of the AWS SDK clients, local in-memory stores and the deterministic `LocalRuleModel`. Nothing ran against real AWS, EMR, Neptune, DynamoDB, S3, S3 Vectors or a language model (STATE, decision 3 "No, local only"; every review pass states the same carried condition). The four AWS-tagged storage integration tests stay canceled, and a canceled test is not a pass.
2. **Identity confidence is UNCALIBRATED.** `er-researcher-v1` is untuned and unvalidated; no gold labels exist ([entity-resolution.md](entity-resolution.md) section 1).
3. **Reviews were by reading.** The six review passes and the two repair reviews ran nothing (each report says so).
4. **"Would fail on the old code" is reasoning** for every proving test except those with execution evidence (section 6).

## 1. Summary

| Step | What happened | Evidence |
|---|---|---|
| 0 | Coverage matrix of the 21 adversarial categories (`prompt.md` section 3.1): 14 COVERED, 6 PARTIAL, 1 GAP, by reading | REPORT 01; STATE step 0 |
| a | test-engineer added 40 tests in 7 new specs for the gaps. 35 passed; 5 failed on purpose and exposed defects D1 to D4 | LOG `crossmodule-step-a.log` lines 990 to 993: "Total number of tests run: 693", "Suites: completed 56, aborted 0", "Tests: succeeded 688, failed 5, canceled 0, ignored 0, pending 0", "*** 5 TESTS FAILED ***"; line 999 `EXIT=1` |
| b | Six read-only review passes A to F, all REQUEST_CHANGES: MAJOR 2 (F-1, A-1), MEDIUM 11, LOW the rest | STATE "Step b consolidated" |
| d | Owners repaired the fix set of human decision 13 | REPORT 09 to 14; module logs in section 3.1 |
| e | test-engineer added 38 proving tests (8 new specs, 2 E1 tests in an existing step-a spec) and reran `crossModuleTests`: all pass | LOG `crossmodule-step-e.log` lines 1066 to 1069: "Total number of tests run: 731", "Suites: completed 64, aborted 0", "Tests: succeeded 731, failed 0, canceled 0, ignored 0, pending 0", "All tests passed."; line 1071 `EXIT=0` |
| f | Two fresh repair reviews, G1 and G2: APPROVE WITH FINDINGS, no CRITICAL or MAJOR; one new MEDIUM (G2-1, design) and LOW findings | REPORT 16, REPORT 17 |
| after f | Human decisions 14 to 17: G2-1 documented as a limit; B1 narrowing accepted; G1-1 naming rule; LOW items "Fix tests + docs" | STATE "Human decisions after step f" |
| e2 | test-engineer tightened tests for the LOW items G1-5, G2-2 and G2-3 in 6 specs (7 new tests) and ran those 6 suites with a targeted `testOnly`, not a full run: all pass. These test changes were not reviewed | LOG `crossmodule-step-e2.log` line 112 "Total number of tests run: 47", line 114 "Tests: succeeded 47, failed 0, canceled 0, ignored 0, pending 0", line 117 `EXIT=0`; REPORT 18 |
| i | The phase's one full `sbt check`, by test-engineer: passed | LOG `check.log` line 3815 "markTestRun: wrote ...", line 3816 "Total time: 1611 s (0:26:51.0)", line 3818 `EXIT=0`; section 3.3; REPORT 20 |
| still open | the human gate, the commit; F-1 (human's own action) | STATE |

## 2. Coverage matrix (21 categories)

Columns: the step-0 verdict (REPORT 01, by reading); the tests Phase 11 added (step a: REPORT 02; step e: REPORT 15); and the verdict after Phase 11. **The "after" verdict is the author's reading of reports 01, 02 and 15, not an independent review.** File names are under `tests/adversarial/`. Every Phase 11 test named here passed in the 731 run (LOG `crossmodule-step-e.log` line 1068), as REPORT 15 states per test. The step e2 tests (REPORT 18) passed in the targeted run (LOG `crossmodule-step-e2.log` line 114). The full check ran all 738 `crossModuleTests` tests with 0 failed (LOG `check.log` line 3761).

| # | Category | Step 0 | Tests added in Phase 11 | After Phase 11 | What is still missing, and why |
|---|---|---|---|---|---|
| 1 | Malformed and truncated DBLP XML | COVERED | step e: `DblpUnclosedRecordAdversarialSpec` (5, A-1: unclosed record in the middle of a file, split sizes, over-cap record, unclosed at end of input); step e2: same spec :202 (G2-3: an over-cap record across a split boundary, REPORT 18) | COVERED | The step-0 verdict ("nothing obvious") missed an unclosed record in the middle of a file; review pass A found it by reading (A-1, MAJOR) and it is now tested. The over-cap record straddling a split boundary (REPORT 17, G2-3) is tested since step e2 (REPORT 18); that test was not reviewed |
| 2 | Unicode normalization and confusables | COVERED | none | COVERED | REPORT 01: no test of zero-width or bidi characters in a researcher-name lookup at the API or directory level |
| 3 | Duplicate and conflicting DOI records | COVERED | none | COVERED | none named |
| 4 | Common names and reordered author lists | PARTIAL | step a: `ReorderedBylineAdversarialSpec` (6: DBLP and OpenAlex bylines reversed or rotated, cross-source order, ER features and ORCID acceptance) | COVERED | none named by REPORT 02 |
| 5 | Very large blocking groups | COVERED | step e: `DisputedOrcidAndChainedClusterAdversarialSpec` :204 (A-3: chained members of an oversize common-name block, `FALLBACK_KEYS`), premise :190, control :241; step e2: same spec :310 (G2-3: a merged cluster with an UNRESOLVED member pair is flagged and counted), premise :290 (REPORT 18) | COVERED, with a recorded limit | Chained merges are flagged, not prevented (A-3, option (b)). The UNRESOLVED variant (REPORT 17, G2-3) is asserted since step e2 (REPORT 18); that test was not reviewed |
| 6 | Coauthor edges with unresolved or conflicting endpoints | COVERED | step e: same spec :84, :123 (A-2: two clusters or a cluster and a singleton asserting one ORCID) | COVERED, with a recorded limit | The disputed and chained flags do not reach Spark (G2-1, section 7) |
| 7 | Empty and disconnected graphs | COVERED | none | COVERED | REPORT 01: the oracle's named graphs include no zero-node graph |
| 8 | Degree, component, path, bridge, k-core known-graph cases | COVERED | none | COVERED | REPORT 01: bridge measures are checked against hand-computed values only; no independent oracle for participation coefficient or betweenness on random graphs |
| 9 | Large-team pair expansion and common-name resolution | COVERED | none | COVERED | none named |
| 10 | Missing topic, institution, abstract or profile metadata | PARTIAL | step a: `MissingMetadataAdversarialSpec` (6: no abstract and no institutions kept explicit; missing affiliation in ER; institution and topic questions abstain; missing profile vector or text) | COVERED (local model) | The institution and topic abstentions assert the plan `LocalRuleModel` produces; a hosted model might plan differently (REPORT 02 risks; REPORT 04, E9) |
| 11 | Duplicate vector keys and stale model versions | COVERED | step e: `VectorSpecLoadCountResourceNameAdversarialSpec` :78, :96, :111 (B1: two models' index specs, a conflicting spec, the provenance-only no-op) | COVERED | :111 encodes the accepted provenance-only narrowing and is not a proving test (REPORT 15). A stored spec naming another bucket or index (REPORT 16, G1-5 b) is tested since step e2: same spec :124 (REPORT 18); that test was not reviewed |
| 12 | Prompt injection in title, abstract and full-text chunks | PARTIAL | step a: `ChunkInjectionAdversarialSpec` (3: abstract chunk and title injection) | PARTIAL | **Full-text chunks: GAP by necessity.** No full-text pipeline exists; REPORT 02 quotes a `grep` that found "full-text" only in the `S2orc` source type of `core/model/Enums.scala:110`, so no test was written and no pipeline was invented. The rule-model half of the injection test cannot obey by construction (REPORT 04, E9) |
| 13 | LLM malformed JSON and fabricated identifiers | COVERED | none | COVERED | Only `LocalRuleModel` and scripted stubs exist |
| 14 | Unsupported answer claims | COVERED | step e: `AnswerRuleAndBudgetAdversarialSpec` :174 (C3: identity-only, time-window-only or identity-key claim gives ABSTAINED_EVIDENCE), :188 (positive half), :211 (C2: context-budget omission reported) | COVERED | One claim with an identity sentence plus a substantive sentence, and a substantive sentence dropped by the claim text limit (REPORT 16, G1-5 c), are tested since step e2: same spec :210 and :284 to :285 (REPORT 18). The first is a guard against over-abstaining that the old rule also passes (REPORT 18). These tests were not reviewed |
| 15 | Neptune timeout | PARTIAL | step a: `NeptuneTimeoutAdversarialSpec` (6: server and client timeouts retried to the bound, SDK call timeout not retried, nothing written, no internals leak); step e: `ClientGapRedactionAdversarialSpec` :151 (C1: failing and throwing graph reads reach the client as a kind code only) | COVERED (fakes) | The SDK exceptions are built by the test; the Neptune error table (500 and 408) is the test author's own knowledge, not a fetched source (REPORT 02 assumptions) |
| 16 | DynamoDB conditional-write conflict | COVERED | none (B2 tests concern the count check, section 5) | COVERED | none named |
| 17 | S3 Vectors throttling or transient failure | PARTIAL | step a: `S3VectorsThrottleAdversarialSpec` (7: throttled query retried, retry exhaustion, 5xx, throttled `getVectors`, outage to the agent and the API); step e: `ClientGapRedactionAdversarialSpec` :188 (embedder failure as RETRYABLE or FINAL only) | COVERED (fakes) | Same SDK-exception caveat as 15 |
| 18 | Replayed workflow and idempotency | COVERED | step e: `IdempotencyFingerprintAdversarialSpec` :49 (D-4: default-equivalent bodies replay one job), :71 (guard) | COVERED | none named |
| 19 | API authentication, authorization, malformed bodies, timeouts | COVERED | step e: `PekkoHeaderLoggingAdversarialSpec` :185 (D-3: no malformed `Authorization` value logged), control :199 | COVERED | Pekko behaviour for malformed header types other than `Authorization` is not tested (REPORT 16) |
| 20 | Logging redaction (captured log output) | GAP | step a: `LoggingRedactionAdversarialSpec` (4, tightened at step e for E5 and E6); step e: `PekkoHeaderLoggingAdversarialSpec` (2) | COVERED, narrowly | The capture covers the services' own log lines through logback and Pekko's event bus for the header path. Pekko is not routed through SLF4J; the storage adapters contain no logging calls, so on storage paths only the services' lines are shown clean (REPORT 02 risks; REPORT 15) |
| 21 | Configuration omissions fail closed with a safe message | PARTIAL | step a: `ConfigOmissionAdversarialSpec` (8); step e: 2 E1 tests in the same spec (duplicate tables, out-of-range port); `DatasetArgumentAdversarialSpec` (7, A-4: Hadoop job arguments); `VectorSpecLoadCountResourceNameAdversarialSpec` :284, :302 (D3: non-logical resource names); core `ConfigSpec` +8 (REPORT 09) | COVERED, with a recorded limit | `Main.start` can throw instead of returning `Left` for a name core accepts and storage refuses (G1-1, decision 16); no test asserts that path. The E1 test names both shared keys since step e2, but that new assertion does not separate old from new code; the existing value-echo assertion does (REPORT 18, G1-5 a, risks). The `dataset=` half of the A-4 test now asserts "missing argument dataset=" and a new `root=` test was added (REPORT 18, G2-2). These test changes were not reviewed |

Totals after Phase 11, by the author's reading: 20 COVERED (some with a recorded limit or "fakes" or "local model" qualifier), 1 PARTIAL (12, full-text: no pipeline exists), 0 GAP.

## 3. Test counts

### 3.1 Module tests (single-project repair runs, Phase 11)

| sbt project | Phase 10 full check | Phase 11 run | Result line (LOG) | Exit |
|---|---|---|---|---|
| core | 1228 | 1236 (8 new `ConfigSpec` tests, REPORT 09) | `core-repair.log` line 1268: "Tests: succeeded 1236, failed 0, canceled 0, ignored 0, pending 0" | line 1271 `EXIT=0` |
| hadoop | 150 | 150 (two existing tests edited, none added, REPORT 13) | `hadoop-repair.log` line 258: "Tests: succeeded 150, failed 0, canceled 0, ignored 0, pending 0" | line 261 `EXIT=0` |
| entityResolution | 104 | 104 (none added, REPORT 14) | `er-repair.log` line 131: "Tests: succeeded 104, failed 0, canceled 0, ignored 0, pending 0" | line 134 `EXIT=0` |
| sparkAnalytics | 67 | no single-project run in Phase 11; 67 in the full check (section 3.3) | no Phase 11 log. `modules/spark` has no change (AUTHOR, `git status --short modules/spark` printed nothing) | n/a |
| storage | 324, 4 canceled | 324, 4 canceled (one existing test edited, none added, REPORT 10) | `storage-repair.log` line 448: "Tests: succeeded 324, failed 0, canceled 4, ignored 0, pending 0" | line 451 `EXIT=0` |
| rag | 249 | 249 (none added, REPORT 11) | `rag-repair.log` line 284: "Tests: succeeded 249, failed 0, canceled 0, ignored 0, pending 0" | line 287 `EXIT=0` |
| services | 79 | 79 (none added, REPORT 12) | `services-repair.log` line 234: "Tests: succeeded 79, failed 0, canceled 0, ignored 0, pending 0" | line 237 `EXIT=0` |
| datasetValidation | 43 | no single-project run in Phase 11; 43 in the full check (section 3.3) | no Phase 11 log. `datasets/` has no change (AUTHOR, `git status --short datasets` printed nothing) | n/a |

The Phase 10 column is quoted from [phase-10/human-gate.md](agent-runs/phase-10/human-gate.md) (nine `Tests:` summaries of `target/phase10-logs/check.log`, project mapping inferred from the `build.sbt` run order). The 4 canceled storage tests are the AWS-tagged integration tests (REPORT 10). Hadoop, entity-resolution, rag, services and storage kept their counts, so **no module test covers the Phase 11 repairs of those modules**; the proving tests are all in `crossModuleTests` (STATE rows d2 to d6).

### 3.2 `crossModuleTests`: 653, then 693, then 731, then 738

| Run | Log line (quoted) | Exit |
|---|---|---|
| Phase 10, last full `crossModuleTests` run | [phase-10/command-output.md](agent-runs/phase-10/command-output.md) line 186: "Total number of tests run: 653"; line 188: "Tests: succeeded 653, failed 0, canceled 0, ignored 0, pending 0" | `EXIT=0` (same file) |
| Phase 11 step a, after 40 new tests | LOG `crossmodule-step-a.log` line 990: "Total number of tests run: 693"; line 992: "Tests: succeeded 688, failed 5, canceled 0, ignored 0, pending 0"; line 993: "*** 5 TESTS FAILED ***" | line 999 `EXIT=1` |
| Phase 11 step e, dev baseline before the 38 new tests (after the repairs) | LOG `dev-e-baseline.log` line 977: "Total number of tests run: 693"; line 979: "Tests: succeeded 693, failed 0, canceled 0, ignored 0, pending 0" | line 982 `EXIT=0` |
| Phase 11 step e, after 38 new tests | LOG `crossmodule-step-e.log` line 1066: "Total number of tests run: 731"; line 1068: "Tests: succeeded 731, failed 0, canceled 0, ignored 0, pending 0"; line 1069: "All tests passed." | line 1071 `EXIT=0` |
| Phase 11 step e2, targeted `testOnly` of the 6 tightened specs (not a full `crossModuleTests` run) | LOG `crossmodule-step-e2.log` line 112: "Total number of tests run: 47"; line 114: "Tests: succeeded 47, failed 0, canceled 0, ignored 0, pending 0" | line 117 `EXIT=0` |
| Phase 11 full `sbt check`, `crossModuleTests` part (project inferred from the `build.sbt` run order, section 3.3) | LOG `check.log` line 3759: "Total number of tests run: 738"; line 3760: "Suites: completed 64, aborted 0"; line 3761: "Tests: succeeded 738, failed 0, canceled 0, ignored 0, pending 0" | line 3818 `EXIT=0` (whole check) |

653 + 40 = 693 and 693 + 38 = 731 (STATE rows a and e1). 731 + 7 = 738: the 7 tests REPORT 18 marks [NEW] at step e2 (G2-2 1, G2-3 3, G1-5 b 1, G1-5 c 2). The dev baseline is disclosed by REPORT 15 as effectively a full `crossModuleTests` run; it shows the repairs broke no existing cross-module test before any test was added.

**By test type in the 731 run** (AUTHOR: an `awk` count of the test lines under each suite heading of `crossmodule-step-e.log`, mapped to the spec files under `tests/` by file name; the per-directory split is the author's count, the total matches log line 1066):

| Directory | Suites | Tests |
|---|---|---|
| `tests/adversarial` | 40 | 489 |
| `tests/contracts` | 16 | 149 |
| `tests/end-to-end` | 4 | 66 |
| `tests/integration` | 4 | 27 |
| **Total** | **64** | **731** |

The 15 new Phase 11 specs (all untracked under `tests/adversarial`, AUTHOR `git status --short tests`) hold 78 tests in the 731 run, by the same count: `ConfigOmission` 10, `VectorSpecLoadCountResourceName` 8, `S3VectorsThrottle` 7, `DatasetArgument` 7, `DisputedOrcidAndChainedCluster` 7, `ReorderedByline` 6, `MissingMetadata` 6, `NeptuneTimeout` 6, `DblpUnclosedRecord` 5, `LoggingRedaction` 4, `AnswerRuleAndBudget` 3, `ChunkInjection` 3, `ClientGapRedaction` 2, `IdempotencyFingerprint` 2, `PekkoHeaderLogging` 2 (suffix `AdversarialSpec` omitted). 78 = 40 + 38. In the 738 run of the full check, five of them hold one or more step e2 tests (AUTHOR: the same `awk` count over the suite headings of `check.log`): `VectorSpecLoadCountResourceName` 9 (line 2944), `AnswerRuleAndBudget` 5 (line 3384), `DatasetArgument` 8 (line 3531), `DisputedOrcidAndChainedCluster` 9 (line 3683), `DblpUnclosedRecord` 6 (line 3715); `ConfigOmission` stays 10 (line 3704). So the 15 specs hold 85 tests, 78 + 7. The per-directory table above is for the 731 run and was not recounted for 738.

### 3.3 The Phase 11 full `sbt check`

Run by test-engineer ([report 20](agent-runs/phase-11/reports/20-test-engineer-full-sbt-check.md)); the author re-read every line below in LOG `check.log` (`target/phase11-logs/check.log`, 3818 lines). The log does not name the project on a `Tests:` line; the project column is inferred from the order of the `modules` list in `build.sbt` (lines 412 to 423), which `markTestRun` uses as its test order (REPORT 20).

| sbt project (inferred) | LOG `check.log` line | Tests line (quoted) | Phase 10 full check |
|---|---|---|---|
| core | 1272 | "Tests: succeeded 1236, failed 0, canceled 0, ignored 0, pending 0" | 1228 |
| hadoop | 1521 | "Tests: succeeded 150, failed 0, canceled 0, ignored 0, pending 0" | 150 |
| entityResolution | 1641 | "Tests: succeeded 104, failed 0, canceled 0, ignored 0, pending 0" | 104 |
| sparkAnalytics | 1771 | "Tests: succeeded 67, failed 0, canceled 0, ignored 0, pending 0" | 67 |
| storage | 2198 | "Tests: succeeded 324, failed 0, canceled 4, ignored 0, pending 0" | 324, 4 canceled |
| rag | 2469 | "Tests: succeeded 249, failed 0, canceled 0, ignored 0, pending 0" | 249 |
| services | 2690 | "Tests: succeeded 79, failed 0, canceled 0, ignored 0, pending 0" | 79 |
| crossModuleTests | 3761 | "Tests: succeeded 738, failed 0, canceled 0, ignored 0, pending 0" | 653 |
| datasetValidation | 3813 | "Tests: succeeded 43, failed 0, canceled 0, ignored 0, pending 0" | 43 |
| **Total** | | **2990 succeeded, 0 failed, 4 canceled** | **2897** |

- Other lines: line 3815 "markTestRun: wrote /Users/roserobot456/Projects/scholar_chain/.claude/.last-test-run"; line 3816 "[success] Total time: 1611 s (0:26:51.0), completed Nov 11, 2026, 10:45:53 PM"; line 3818 `EXIT=0`.
- AUTHOR, `grep -c` over `check.log`: 0 lines with `[error]`, 0 lines with `[warn]`, 0 lines with `*** FAILED ***`.
- 2990 = 2897 + 8 (core, REPORT 09) + 85 (`crossModuleTests`, 653 to 738). The Phase 10 full check took 1418 s; this one took 1611 s.
- The 4 canceled tests are the AWS-tagged storage integration tests in `AwsIntegrationSpec`, disabled by default (REPORT 20). A canceled test is not a pass. Nothing ran against real AWS (section 0).
- The Phase 10 column is quoted from [phase-10/human-gate.md](agent-runs/phase-10/human-gate.md).

## 4. Production defects found, and their status

### 4.1 Exposed by failing tests at step a (D1 to D4)

Each failing test is quoted from LOG `crossmodule-step-a.log`; each passes in the 731 run with its expectation unchanged (REPORT 15; STATE row e1 quotes log line 624 and line 1013 of `crossmodule-step-e.log`).

| ID | Defect (REPORT 02) | Failing test at step a (LOG line) | Severity | Status |
|---|---|---|---|---|
| D1 | Core configuration errors repeated the rejected value (`Validation.scala:155`) | line 953 "every malformed value is refused, and the refusal names the key but never the value"; line 959 "an endpoint with user information is refused without repeating the user information" | MEDIUM | FIXED (REPORT 09; REPORT 16) |
| D2 | `Main.start` passed D1's message to stderr | line 963 "Main.start with a malformed core key fails closed, and the message repeats no value" | MEDIUM | FIXED as a consequence of D1; `Main.scala` unchanged (REPORT 12; REPORT 16) |
| D3 | Storage adapters accepted an ARN or endpoint as their resource name | line 967 "a storage adapter misconfigured with an ARN or endpoint as its name never reports it" | LOW | FIXED for the listed adapters, PARTLY overall (REPORT 10; REPORT 16) |
| D4 | Client-visible gap carried the storage error and SDK exception class | line 590 "over the API, the answer text names no SDK exception class of the vector outage" | LOW | FIXED (REPORT 11; REPORT 16) |

### 4.2 Found by the review passes (MAJOR and MEDIUM) and graded by the repair reviews

| ID | Finding | Severity | Status after step f |
|---|---|---|---|
| F-1 | `.claude/settings.local.json` allows `git apply *`, `python3 -I -` and a `grep` entry beyond the one entry `docs/agents.md` section 10 records | MAJOR | OPEN. Human decision 10: the human removes the entries; STATE (step f) records they were still present. No agent edits that file |
| A-1 | DBLP record reader: an unclosed record swallowed following records, with no byte cap | MAJOR | FIXED (REPORT 17) |
| A-2 | A merged cluster took `orcid:<o>` although another mention asserted o; the run could abort | MEDIUM | FIXED (REPORT 17) |
| A-3 | Single-link chaining merges never-compared mentions | MEDIUM | PARTLY FIXED: flagged, not prevented (option (b), REPORT 17) |
| A-4 | Hadoop `dataset` defaulted to DBLP; unknown ids became DBLP | MEDIUM | FIXED, with the open `version=` question (REPORT 17) |
| B1 | Vector index spec key had no vector bucket; a spec CONFLICT was ignored | MEDIUM | FIXED, with the accepted provenance-only narrowing (REPORT 16; decision 15) |
| B2 | DynamoDB loader put rows before the count check | MEDIUM | FIXED (REPORT 16) |
| C2 | Context-budget omission never reported | MEDIUM | FIXED (REPORT 16); the count lives in `metricVersions` (G1-2) |
| C3 | ANSWERED with only an identity claim shown | MEDIUM | FIXED (REPORT 16; decision 11) |
| D-1, E1 | Further config echo sites beyond `Validation.scala:155` | MEDIUM | FIXED (REPORT 16) |
| D-2 | `Main` pass-through of D1 (and of storage load errors) | MEDIUM | FIXED as a consequence of D1; the storage-load path remains (section 7) |
| D-3 | Pekko logged a malformed header value at WARNING | MEDIUM | FIXED (REPORT 16); the only finding whose old behaviour was re-executed (section 6) |
| G2-1 | ER flags do not reach `ClusterAssignment`, Spark, storage or the runtime | MEDIUM (new at step f) | Documented as a limit (decision 14) |

No CRITICAL finding was raised in any pass (REPORT 03 to 08, 16, 17). Test-engineer's step e found no new production defect (REPORT 15).

## 5. Repair table

"Proving test" is the test REPORT 15 maps to the repair. "Execution evidence of the old failure" says whether anyone observed the test fail on the old behaviour.

| Finding | Owner | Repair report | Proving test (`tests/adversarial/`) | Execution evidence of the old failure | Docs |
|---|---|---|---|---|---|
| D1, D-1, E1 | domain-engineer | REPORT 09 | `ConfigOmissionAdversarialSpec` :58, :73, :88, :105; core `ConfigSpec` (8 tests) | :58 and :73: YES, failed at step a. :88, :105, `ConfigSpec`: reasoning | [services.md](services.md) section 14 |
| D2 | domain-engineer (source), service-engineer (pass-through, no change) | REPORT 09, REPORT 12 | `ConfigOmissionAdversarialSpec` :166 (was :138) | YES, failed at step a | services.md section 14 |
| D3 | storage-engineer | REPORT 10 | `ConfigOmissionAdversarialSpec` :216 (was :188); `VectorSpecLoadCountResourceNameAdversarialSpec` :284 (control :302) | :216: YES, failed at step a. :284: reasoning | [storage.md](storage.md) section 7.4 |
| B1 | storage-engineer | REPORT 10 | `VectorSpecLoadCountResourceNameAdversarialSpec` :78, :96 (:111 not proving) | reasoning | storage.md sections 3.1 and 5 |
| B2 | storage-engineer | REPORT 10 | same spec :199, :222 (control :213) | reasoning | storage.md section 7.4 |
| D4, C1, E4 | rag-engineer | REPORT 11 | `S3VectorsThrottleAdversarialSpec` :294; `ClientGapRedactionAdversarialSpec` :151, :188 | :294: YES, failed at step a. :151, :188: reasoning | [runtime-agents.md](runtime-agents.md) section 11 item 16 |
| C2 | rag-engineer | REPORT 11 | `AnswerRuleAndBudgetAdversarialSpec` :211 | reasoning | runtime-agents.md section 9 |
| C3 | rag-engineer | REPORT 11 | `AnswerRuleAndBudgetAdversarialSpec` :174 (:188 positive half) | reasoning | runtime-agents.md section 8 |
| D-3 | service-engineer | REPORT 12 | `PekkoHeaderLoggingAdversarialSpec` :185, control :199 | YES: the control ran Pekko's default settings and logged the header (LOG `crossmodule-step-e.log` line 775) | services.md section 4.4 |
| D-4 | service-engineer | REPORT 12 | `IdempotencyFingerprintAdversarialSpec` :49 (:71 guard) | reasoning | services.md section 8 |
| A-1 | hadoop-engineer | REPORT 13 | `DblpUnclosedRecordAdversarialSpec` :103, :119, :135, :175, :201 | reasoning (the reviewer traces :110, :124, :186, :215 failing on the old reader, REPORT 17) | [hadoop-jobs.md](hadoop-jobs.md) section 4, J01 |
| A-4 | hadoop-engineer | REPORT 13 | `DatasetArgumentAdversarialSpec` :57, :73, :111, :136, :146 (premise :51, control :155) | reasoning; the `dataset=` half of :57 also passes on the old code (REPORT 17, G2-2) | hadoop-jobs.md sections 4 and 10 |
| A-2 | entity-resolution-engineer | REPORT 14 | `DisputedOrcidAndChainedClusterAdversarialSpec` :84, :123 (premise :78, control :152) | reasoning | [entity-resolution.md](entity-resolution.md) sections 7 and 9 |
| A-3 | entity-resolution-engineer | REPORT 14 | same spec :204 (premise :190, control :241) | reasoning | entity-resolution.md section 7 |
| E5, E6 | test-engineer | REPORT 15 | `LoggingRedactionAdversarialSpec` :175, :240, :293, :335 (expectations tightened; the two `shouldBe 503` come from `docs/services.md` rule M5, not from output, which REPORT 16 accepted) | n/a (test changes) | none |

Module-level outcome changes the owners disclosed: two existing hadoop tests edited to give the openalex source a matching dataset id (REPORT 13); one existing storage test edited for the new key signature (REPORT 10); no existing core, rag, services or ER test changed (REPORT 09, 11, 12, 14).

## 6. What the tests do not prove

- **Fakes, local clients and a local rule model.** No test shows behaviour against real AWS services, real SDK error shapes, real Neptune openCypher, real S3 Vectors filters, or a hosted language model (section 0). The SDK exceptions in the Neptune and S3 Vectors tests are built by the test author (REPORT 02 assumptions).
- **Tests tied to the local rule model.** The institution and topic abstentions, C1 and C3 depend on the plans and drafts `LocalRuleModel` produces; a hosted model may plan or draft differently (REPORT 02, REPORT 04 E9, REPORT 11, REPORT 15).
- **Premise and control tests are not proving tests.** REPORT 15 labels 11 of the 38 step-e tests as premise, control, guard or positive-half tests that pass on the old code too: A-4 2, A-2/A-3 4, B2 1, D3 1, C3 1, D-4 1, B1 1 (STATE row e1). The D-3 control :199 is different: it is the executed evidence for :185.
- **"Fails on the old code" is reasoning, except for D1, D2, D3 (:216), D4 and D-3.** D1, D2, D3 and D4 tests were observed failing at step a (LOG `crossmodule-step-a.log` lines 590, 953, 959, 963, 967). D-3's control ran Pekko's default settings and logged the header value (LOG `crossmodule-step-e.log` line 775). Every other "would fail on the old code" claim is reasoning from the diffs; no mutation run was made (REPORT 02, REPORT 15, REPORT 16).
- **Weak spots found by the repair reviews** (G1-5, G2-2, G2-3): the E1 test does not name both shared keys; no test of a stored spec naming another bucket or index; no mixed identity-plus-substantive C3 case; the `dataset=` half of the A-4 test passes on the old code; `CLUSTER_CHAINED_PAIR_UNRESOLVED` and an over-cap record across a split boundary are not asserted. Routed to test-engineer step e2 (brief 17). *Updated 2026-11-11:* step e2 added or tightened a test for each (REPORT 18; section 2 rows 1, 5, 11, 14 and 21), and they pass in the full check (section 3.3). The step e2 test changes were not reviewed, and the new G1-5 a assertion does not separate old from new code (REPORT 18 risks).
- **No groundedness or retrieval evaluation and no ER gold evaluation** was run (REPORT 11, REPORT 14). No cohort run showed the effect of A-2 or A-3 on real data (REPORT 14).
- **Performance is unmeasured:** the A-1 per-`<` lookahead (REPORT 13), and the B2 double read (REPORT 10).
- **The full `sbt check` passed** on the Phase 11 tree (section 3.3). It is a local run on fakes; it proves nothing about real AWS, and the 4 AWS-tagged storage tests were canceled, not passed.

## 7. Residual risks and recorded limits

Recorded as limits under human decisions 7, 14, 15, 16 and 17, not fixed in Phase 11 unless marked. "By reading" means the reviewer did not execute it.

### 7.1 Design limits decided by the human

| ID | Limit | Decision | Where documented |
|---|---|---|---|
| G2-1 | ER disputed and chained flags reach only `decisions.jsonl` and `run-summary.json`; `ClusterAssignment`, Spark, storage and the runtime do not carry them; `resolutionConfidence` can still be up to 1.0 | 14, "Document as a limit" | entity-resolution.md section 9; [spark-jobs.md](spark-jobs.md) section 8 item 14 |
| A-3 | Chained members are flagged, not prevented. Refusing chained merges (complete-link) under a new policy version is an architect decision for later | option (b) allowed by the brief; STATE row d6 | entity-resolution.md section 7 |
| B1 | A spec conflict that differs only in provenance is an accepted no-op, so `describeIndex` reports creation provenance | 15, "Accept, document it" | storage.md section 5 |
| G1-1 | Names with a standalone 12-digit token (account-ID suffix) or containing `amazonaws` are forbidden by the storage name check; core config accepts them, so `Main.start` can throw instead of returning `Left`. Phase 12 Terraform naming must avoid them | 16, "Forbid, document as a naming rule" | storage.md section 7.4; services.md sections 14 and 17.2 |
| A-4 open question | The Hadoop `version=` default `2026-11-01` stays for `dblp-extract` and the downstream jobs; whether it must be required is undecided | open (STATE row d5) | hadoop-jobs.md sections 9 and 10 |
| F-C | `DBLP_PERSON_LABEL_EQUAL` accepts suffix-less equal DBLP labels at confidence 1.0; review pass A grades it MAJOR while `er-researcher-v1` is unvalidated; A-2 and A-3 make it worse | already disclosed, open | entity-resolution.md sections 5 and 14 |
| F-1 | Extra allow entries in the local permission file | 10, the human removes them; not yet done per STATE | not documented here beyond this row (constitutional, factory-engineer and human) |

### 7.2 LOW findings from the repair reviews (G1, G2)

| ID | Finding | Status |
|---|---|---|
| G1-2 | The C2 count is stored in `QueryAudit.metricVersions`, a map of versions (meaning drift, no core field) | limit; runtime-agents.md section 9 |
| G1-3 | `createIndex` creates the service index before a spec CONFLICT is seen; an index with no matching spec can remain | limit; storage.md section 5 |
| G1-4 | Stale docs | addressed by this documentation step |
| G1-5 | Weak test spots (section 6) | routed to step e2; tests added or tightened (REPORT 18), not reviewed |
| G2-2 | `dataset=` half of the A-4 test passes on the old code | routed to step e2; tests added or tightened (REPORT 18), not reviewed |
| G2-3 | UNRESOLVED chain and over-cap across a split not asserted | routed to step e2; tests added (REPORT 18), not reviewed |
| G2-4 | Stale hadoop and ER docs | addressed by this documentation step |
| G2-5 | The over-cap reject's hash identifies the 4 MiB prefix, not the record | limit; hadoop-jobs.md section 4 |

### 7.3 LOW findings of review passes A to F (not fixed unless marked)

| Pass | ID | Finding (by reading) | Owner |
|---|---|---|---|
| A | A-5 | An empty `<author>` is dropped with no counter or field-level reject, so an asserted ORCID can be lost and positions renumbered | hadoop-engineer, test-engineer |
| A | A-6 | Cohort path and XML path disagree on work types and DOI unescaping | hadoop-engineer, dataset-engineer |
| A | A-7 | Review-queue split per candidate pair can leak a mention across TUNING and EVALUATION (structural, not observed) | entity-resolution-engineer |
| B | B3 | A committed DynamoDB put that times out is counted UNCHANGED | storage-engineer |
| B | B4 | `ifAbsentOnly` is not enforced by the S3 server (head then put) | storage-engineer |
| B | B5 | The vector `source` filter takes only the first source; a dead DBLP default | storage-engineer, rag-engineer |
| B | B6 | A Neptune MERGE that finds an existing element is counted INSERTED without a hash check | storage-engineer |
| B | B7 | Spark checkpoint files are never deleted; on S3 an unbounded storage cost | infra-engineer (lifecycle rule), spark-engineer |
| B | B8 | Embedding retries have no backoff; a thrown exception is never retried | storage-engineer, rag-engineer |
| B | B9 | `EmbeddingRunner` loses the reason when a skip result fails to build | rag-engineer |
| B | B10 | The registry object key is not one-to-one with the vector key (fails safe) | storage-engineer |
| C | C4 | Planner years are not anchored to the question | rag-engineer |
| C | C5 | The name copy check is a substring test | rag-engineer |
| C | C6 | Temporal comparison rows carry no graph policy version | domain-engineer, rag-engineer |
| D | D-5 | Core `StorageError` factories pass `resource` through unchecked (D3 now refuses at adapter construction for the listed adapters) | domain-engineer |
| D | D-6 | The `.env*` file-name refusal is case-sensitive and does not follow symlinks | domain-engineer |
| D | D-7 | HOCON substitution resolves against the whole environment, including the services token variable names | domain-engineer |
| E | E2 | Two tests constrain the same gap string | resolved: rag-engineer kept both substrings (REPORT 11; REPORT 15) |
| E | E3 | D2 is a consequence of D1 | resolved as such; optional `Main` defence in depth not done (REPORT 12) |
| E | E5, E6 | Timing-dependent and weak log-capture assertions | FIXED at step e (REPORT 15) |
| E | E7 | D3 test accepts only `IllegalArgumentException` | the repair kept that shape (REPORT 10) |
| E | E8 | Timing-dependent services module tests | service-engineer; not changed |
| E | E9 | Tests tied to the local rule model | carried condition |
| F | F-2 to F-5, F-7 | README claims | addressed in [README.md](../README.md) by this documentation step |
| F | F-6 | STATE header stale | FIXED by the orchestrator (STATE) |
| F | F-8 | `.gitignore` lacks `*.p12`, `*.pfx`, `*.jks`, `id_rsa*` and similar | build-engineer; not changed |

### 7.4 Other limits the owners disclosed

- D3 does not cover `S3ObjectStore`, the loaders, the embedding identity registry or the manifest paths; `Main` still prints storage load errors whose resource is a file path (REPORT 10; REPORT 16).
- The shared record-validation rules in core still quote values outside configuration (REPORT 09).
- The B1 spec key is a breaking change for specs stored under the old key, with no fallback (REPORT 10).
- An idempotency record written by the Phase 10 code holds a raw-body fingerprint; a retry across an upgrade could conflict once (REPORT 12).
- Turning off Pekko's parser error logging also hides harmless parser diagnostics (REPORT 12).
- A split that starts inside a comment, CDATA section or processing instruction resynchronizes at the next record start tag (REPORT 13).
- Logic classes called directly bypass the A-4 argument checks (REPORT 13).
- The effect of A-2 and A-3 on the DBLP cohorts is unobserved, and the committed review-queue artifacts were not regenerated (REPORT 14).
- The Phase 10 limits in [services.md](services.md) section 17 (MEDIUM-1, MEDIUM-2 and the LOW items) were confirmed by pass D and remain (REPORT 06).

## 8. Link check and command replay

- Every relative link in this file was checked to exist by the author with a shell `[ -e <target> ]` loop over the link targets (30 distinct targets, 0 missing, 2026-11-11). No dedicated link-check tool was run, and anchors were not checked. The output is in the author's report.
- Command replay: none. The work order forbids running sbt and tests. Every result above is quoted from a log, a report or STATE.
- *Step g2 (2026-11-11, brief 20):* the full-check counts were re-read by the author with `grep -n "Tests:"`, `grep -c` and `sed -n` over `target/phase11-logs/check.log`, and the step e2 lines over `crossmodule-step-e2.log`. The author ran no sbt. Links added in this step (brief 20, reports 18 and 20) were checked by reading.
