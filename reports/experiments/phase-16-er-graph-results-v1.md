# Phase 16, groups 1 and 2, and group 5 reuse table (v1 of the summary)

Stage S18, experiment-engineer, 2026-11-23. Manifest: `experiments/manifests/phase-16-er-graph-v1.yaml` (sha256 `df09d40418452d944055045e10d41240d98e3d58d35a5b6359ac2aa59e0b352b`). Production commit: `2f268b0f56ac8793e43b9bd01a19c5d90d0208ef` (`sbt check` at that commit is RELAYED from the git log subject of `c7e5dc2`, not rerun; this work ran `sbt <project>/test` only). Raw results: `experiments/raw/phase-16-er-graph-v1/` (7 files, `SHA256SUMS` inside, directory and files read-only). No AWS, no network beyond sbt resolution, no secrets read, no production code or test edited, no marker written.

## 0. Headline

- Group 1 (entity resolution): NOT RUN. The 168-pair gold set does not exist in the repository. No precision, recall, F1, confusion matrix, coverage, unresolved rate or per-path metric was measured. The only ER evidence below is that the evaluator's own unit tests pass on synthetic fixtures. That tests the tool, not the resolver.
- Group 2 (graph correctness): the existing automated checks pass at this commit (3 sbt runs, 298 tests, 0 failed, EXIT=0 each), with n = 1 run per suite. Several requested measurements have no existing tool (rates over real data, sampled provenance audit). They are NOT RUN rows in section 3.
- Group 5: citation table only, section 4. No latency percentile exists anywhere in `reports/experiments/`.

## 1. Runs kept

| Run | Command (one sbt JVM at a time, via `target/phase16-logs/er-graph-run.sh`, frozen as `er-graph-run.sh`) | Result | Raw log |
|---|---|---|---|
| R1 | `sbt --batch "entityResolution/test"` | Suites 11, tests 108 succeeded, 0 failed, 0 canceled, 0 ignored. EXIT=0 | `er-graph-g1-entityResolution-test.log` |
| R2 | `sbt --batch "sparkAnalytics/test"` | Suites 10, tests 76 succeeded, 0 failed, 0 canceled, 0 ignored. EXIT=0 (total time 420 s) | `er-graph-g2-sparkAnalytics-test.log` |
| R3 | `sbt --batch "crossModuleTests/testOnly ..."` with six classes (KnownGraphBenchmarkSpec, DblpBenchmarkSpec, SparkAlgorithmOracleSpec, AdversarialSparkInputSpec, ErToSparkContractSpec, HadoopExportContractSpec) | Suites 6, tests 114 succeeded, 0 failed, 0 canceled, 0 ignored. EXIT=0 (total time 204 s) | `er-graph-g2-crossModule-testOnly.log` |

Start 2026-11-23T18:43:54Z, end 18:54:29Z. No failed or aborted runs. n = 1 per suite; no repetition, so no variability is reported. A check for another sbt JVM before launch returned nothing (observed).

Checksums (`SHA256SUMS`): R1 log `5a04db41...a871b`, R2 log `982bc956...e0b8`, R3 log `64f09b33...b7a`, launch script `2e89a913...ff18`, counters extract `9ca487d2...3005`. Full values in the file.

Deviation from law 1, disclosed: the manifest file was written after the runs, not before. The plan was fixed in the launch script before the first run and was not changed. The registered `scripts/run-experiment.sh` then validated the manifest in dry mode: `DRY_RUN_VALIDATED`, exit 0 (gates G1, G2, G5 fail by design in dry mode; script sha256 `f8f12098...f1bd`, matches the registry).

Process note, hook block as evidence. A Bash command that would have written a gold-set search record into the raw directory was refused: `BLOCKED by guard-dangerous [D8-constitution-bash-write]: a Bash write to a constitutional file is allowed only for factory-engineer`. The target was not constitutional, and the command used a `$R` variable redirect target, which `docs/agents.md` section 10 says fails closed. I did not rephrase it or use another tool to write that file. The search evidence is instead pasted in section 2.1 below, from read-only commands I reran.

## 2. Group 1: entity resolution

### 2.1 Measured facts

- The evaluator exists: `modules/entity-resolution/src/main/scala/scholarchain/entityresolution/eval/EvalMain.scala` and `Evaluation.scala`. Inputs: `items=<review-queue.jsonl> labels=<gold-labels.jsonl> decisions=<decisions.jsonl>`. It outputs overall and per-decision-path and per-sampling-path metrics, a confusion matrix, error analysis and a threshold sensitivity grid (header text and `build` in `EvalMain.scala`).
- No gold-label file and no decisions file is tracked. `git ls-files | grep -i -E "gold-label|labels\.jsonl|decisions\.jsonl|gold-set"` printed nothing. The only gold-label file on this machine is a temporary test fixture (`.../T/er-leak.../dirty/gold-labels.jsonl`, 5,381 bytes, created 2026-11-22 by an ER label-leakage test). It is not the project gold set and I did not use it.
- The review queue exists: `modules/entity-resolution/review-queue/er-researcher-v1/review-queue.jsonl`, 420 lines, `review-queue-report.json` says `itemsProduced` 420, `bySplit` EVALUATION 289 and TUNING 131, policy `er-researcher-v1`, cohort 50,000 works, seed `review-v1`. `grep -o '"label"'` over the queue found 0 occurrences: it holds no labels.
- Repository statements about the gold set: `docs/agent-runs/phase-05/command-output.md` line 20: "The final evaluation (precision, recall, F1, confusion matrices) has NOT been run: there are no human gold labels." `docs/agent-runs/phase-13/prompt.md` line 49: "no ER gold labels exist yet (168 manually reviewed pairs approved by the instructor); this is Phase 16-era work and needs the human. `er-researcher-v1` stays UNCALIBRATED until then." Phase 12 `carried-constraints.md`: 168 pairs approved instead of 200.
- R1 shows the evaluator's tests pass: `EvaluationSpec` has 10 tests, among them "precision, recall, F1, coverage, rates and the confusion matrix match hand computation", "join reports per decision path and per sampling path", "refuses to run when tuning and evaluation sets overlap", "refuses labels for unknown items, contradictory labels, and pairs without a decision". `LeakageAndInputsSpec` also passed. These use synthetic fixtures.

### 2.2 Group 1 table

| Requested metric | Result |
|---|---|
| Precision, recall, F1 | NOT RUN. No gold labels. |
| Confusion matrix | NOT RUN. No gold labels. |
| Coverage, unresolved rate | NOT RUN. Both need the labelled join. (`ClusterAssignment` counters exist in ER run summaries, but they are not the evaluator's coverage, which is over labelled pairs.) |
| Metrics by matching path | NOT RUN. The evaluator reports by decision path and sampling path only over labelled pairs. |
| Evaluator correctness on fixtures | PASS, 10 `EvaluationSpec` tests, R1. Tool check only. |

Owner to unblock: the human architect creates the labels (entity-resolution-engineer law 3, `docs/agent-runs/phase-05/prompt.md` item 1: agents never create or label). The 420-item queue has 289 EVALUATION and 131 TUNING items, so a 168-label subset needs a stated selection rule, and a missing `decisions.jsonl` must be produced by the ER resolve step. I did not label, subsample or invent either.

### 2.3 Interpretation (not measured)

- The ER quality of `er-researcher-v1` is unknown. Nothing in this report supports a claim that it is accurate or inaccurate.
- The ER-to-Spark contract tests (R3) show that ER output is consistent with Spark input on fixtures (section 3). They say nothing about whether the identity decisions are correct.

## 3. Group 2: graph correctness

### 3.1 Measured facts

All rows are from R1 to R3 unless stated. "Passed" means every test in the named class passed.

| Spec item | Existing tool, what it measures | Result | Source |
|---|---|---|---|
| Known small graph: degree, components, path, community, bridge, other questions | `KnownGraphBenchmarkSpec`, suite `scholarchain-runtime-benchmark-known-graph` 1.0.0, approval=Approved, 39 questions run through the runtime. GRAPH score checks labelled graph facts are found and cited by a verified claim | GRAPH passed 39 of 39. By category: ABSTENTION_AMBIGUOUS 3/3, ABSTENTION_NO_EVIDENCE 1/1, ABSTENTION_UNKNOWN 1/1, BRIDGE_RESEARCHERS 4/4, COAUTHOR_BREADTH 6/6, COMMUNITIES 3/3, COMPONENTS 2/2, DIRECT_COLLABORATION 3/3, EVIDENCE_LOOKUP 2/2, INJECTION 4/4, INSTITUTIONS 1/1, MAX_TEAM_SIZE 3/3, SHORTEST_PATH 3/3, TEMPORAL_CHANGE 2/2, TOPICS 1/1 | R3 log |
| DBLP benchmark | `DblpBenchmarkSpec`, suite `scholarchain-runtime-benchmark-dblp-1k` 1.0.0, 14 questions on a 1,000-work export. Export loads with 0 rejected rows | GRAPH passed 14 of 14 (ABSTENTION_AMBIGUOUS 2/2, ABSTENTION_UNKNOWN 1/1, COAUTHOR_BREADTH 3/3, COMPONENTS 3/3, DIRECT_COLLABORATION 2/2, MAX_TEAM_SIZE 1/1, SHORTEST_PATH 2/2) | R3 log |
| Degree, component, k-core, community, bridge, path algorithms | `GraphAlgorithmsSpec`, `CommunityBridgePathSpec` (hand-checked graphs), `SparkAlgorithmOracleSpec` (Spark result against union-find, peeling algorithm and plain BFS on random graphs) | All passed. Oracle spec: components equal union-find on every random graph (components per graph `Vector(2, 3, 2, 1, 3, 1, 2, 3, 2, 3)`), k-core equals peeling, bounded BFS equals plain BFS. 10 random graphs for the components line | R2, R3 logs |
| Referential integrity | Spark invariant checks, for example `AUTHORSHIP_POINTS_TO_MISSING_WORK`, `..._RESEARCHER`, `..._INSTITUTION`, `COAUTHOR_EDGE_ENDPOINT_MISSING_RESEARCHER`, `ASSIGNMENT_WITHOUT_MENTION`, `PAIR_CANDIDATE_UNMAPPED` | Known-corpus run `RUN_COUNTERS`: all 68 `CHECK_*_VIOLATIONS` counters are 0. Counter sizes of that run: 27 mentions, 27 assignments, 9 works, 18 researchers, 79 coauthor edges, 105 graph edges. Tests with a missing assignment, missing mention or orphan assignment correctly report a violation (negative tests passed) | R2 log line 67, `er-graph-run-counters-extract.txt`; R2/R3 test names |
| Duplicate rate | Invariants `COAUTHOR_EDGE_DUPLICATE_ID`, `DUPLICATE_WORK_ID`, `DUPLICATE_ASSIGNMENT_FOR_MENTION`, `PAIR_OCCURRENCES_COLLAPSED` | Counters 0 for the three violation checks. `PAIR_OCCURRENCES_RAW=44`, `DISTINCT=42`, `COLLAPSED=1`, `SELF_DROPPED=1` on the fixture. These are counts on a 27-mention fixture. No duplicate rate over a real corpus was computed by any tool I found | R2 log |
| Orphan rate | `ErToSparkContractSpec` "every mention of the J09 export has exactly one ER assignment and no assignment is an orphan" | Passed on the test pipeline's sample and rich worlds. A boolean check on small fixtures, not a rate over real data | R3 log |
| Coauthor-edge support rate | Invariants `COAUTHOR_EDGE_WITHOUT_SUPPORT`, `COAUTHOR_EDGE_SUPPORT_WORK_MISSING`, `EDGE_NOT_SUPPORTED_BY_TEAMS`; test "edges: canonical order, windows explicit, supporting works and provenance on every row" | Violation counters 0. `TEAM_PAIRS=79` equals `COAUTHOR_EDGES=79`, `TEAM_PAIRS_WITHOUT_CANDIDATE=0`, `EDGES_WITH_FEWER_JOINT_THAN_TEAMS=0`. Every edge supported: 79 of 79 on the fixture (computed from those counters). Not a measurement on real data | R2 log |
| Provenance | `ErToSparkContractSpec`, `HadoopExportContractSpec`: "provenance survives on every exported record, manifest and reject: source, run id, transformation"; "pair provenance traces to the source record of its own work"; `DblpBenchmarkSpec` traceability: the stored audit body names every bundle source | Passed. These check all records of the test export, not a sample. Example: DB-03 audit names 14 sources (13 distinct bundle sources) | R3 log |

Reuse of Phase 15 real-data runs (cited, not rerun): `reports/experiments/exp-c-local-scalability-results-v1.md` section 3.1 says all 13 valid timed Spark runs on the 10,000 and 50,000 work cohorts had `no_invariant_failures_line: true` and `nonzero_violation_counters: 0`. That is the nearest existing evidence of invariant checks on real DBLP data. It reports counter-based checks only, not rates.

### 3.2 NOT RUN rows

| Item | Status | Reason and owner |
|---|---|---|
| Duplicate rate and orphan rate as rates over a real corpus | NOT RUN | No tool computes them. The Spark job reports violation counters, which are 0 on the fixture and in the Phase 15 runs, but no tool emits a rate with a denominator over real data. Route to test-engineer (BLOCKED-ON OWNER: test-engineer) if a rate script over a Spark output directory is wanted. |
| Sampled provenance audit | NOT RUN | No sampling tool exists. The contract tests check every record of small fixtures. A sampled audit of real output with human reading needs a tool or a human. BLOCKED-ON OWNER: test-engineer for the tool; the human for the reading. |
| Graph checks on the real 10k or 50k Spark output in this session | NOT RUN | The outputs of Phase 15 are under git-ignored `target/` or in S3. I did not read S3 and did not rerun the 7 to 25 minute Spark jobs. |
| Edge support rate against the source records for real data | NOT RUN | Same reason as above. |
| Component, degree, k-core results on real data compared with an independent oracle | NOT RUN | `SparkAlgorithmOracleSpec` compares on random synthetic graphs only. |

### 3.3 Interpretation (not measured)

- The existing checks show the graph builder and algorithms agree with hand-derived values, an independent oracle and the stated invariants on small, mostly synthetic inputs. They support "the code does what its tests say", not "the graph built from DBLP is correct".
- Label provenance of the benchmarks: the known-graph labels were derived from the system's own earlier output (the DBLP suite derivation README says its labels were read off the output of scripts run on the upstream Hadoop export and ER cluster assignments, and that no recorded run replays the committed scripts). So the DBLP suite is not independent of ER output. This weakens it as evidence on ER correctness. Source: `tests/resources/benchmark/derive/README.md`.
- 100 percent semantic recall in the known-graph suite (44 of 44, precision 51.2 percent, 44 of 86) is printed by the test with the label "NOT evidence of real quality" because it uses a hash embedder. It is not retrieval evidence and should not enter group 3 as such.

## 4. Group 5: citations of existing numbers (no new runs)

Every cell is read from the named file in `reports/experiments/`. I did not recompute any value except where noted. Cost values in those reports are COMPUTED from assumed list prices, not billed.

| Requested metric | Existing number | Source | Caveat from the source |
|---|---|---|---|
| Throughput (local) | No requests-per-second figure. Wall time of the Spark job, 10k cohort: N=1 660.5 s, N=2 488.5, N=4 420.5, N=8 435.0, N=14 473.5 (mean of 2 runs). Speedup S(N): 1.000, 1.352, 1.571, 1.518, 1.395. 50k cohort (1 run each): N=4 1621 s, N=8 1501 s, N=14 1667 s | `exp-c-local-scalability-results-v1.md` sections 3.1 to 3.3 | One laptop, `local[N]`, not cloud elasticity. Run-to-run spread up to 32 percent at one cell, so N=4 to N=14 differences are not distinguishable at n = 1 to 2 |
| p50, p95, p99 request latency | NONE. No HTTP load test result exists in `reports/experiments/`, and `load-tests/` does not exist | search of the nine result and plan files | Missing data, not zero |
| Errors | Concurrent window: 3 of 3 steps COMPLETED, step failures none, AppsFailed Maximum 0. Local scalability: 13 of 13 valid runs exit 0 (1 aborted run kept, reason `on_battery`). Stage 0 smoke: earlier attempts failed before success, see its attempt table (A failed at the capacity check, B FAILED, C SUCCEEDED) | `exp-b-concurrent-window-results-v1.md` section 3; `exp-c-...` section 2 and 3.1; `exp-b-stage0-smoke-results-v1.md` attempt table (the section number was not checked) | Batch Spark steps, not service request errors |
| Scaling delay | Concurrent window: scale-out requested about 01:15:10, added core nodes Ready 01:17:44 and 01:18:14 (about 8 min 10 s after job 2 submission; first added node Ready 642.6 s after job 2 step start). Cause of the scale-out not shown by the data. Scaled window (design A): no scale-out observed | `exp-b-concurrent-window-results-v1.md` sections 1 and 4; `exp-b-scaled-window-results-v1.md` header and section 1 | n = 1 window each; the request time was derived with ASSUMED 10 s sample spacing |
| Recovery time (scale-in) | Core nodes 3 to 1 at 02:14:17.6, 217.7 s after the last step ended. Remaining nodes idle until the idle policy ended the cluster 2601.2 s after the last step | `exp-b-concurrent-window-results-v1.md` section 4 | n = 1; about 3 minutes of the idle-policy offset unexplained (UNVERIFIED) |
| Job durations in the concurrent window | J1 1954.4 s, J2 3818.3 s, J3 2710.3 s | `exp-b-concurrent-window-results-v1.md` section 3 | Durations include pending time, not comparable, no speedup claim |
| Estimated cost | Concurrent window: about USD 1.58 to 1.85 (1.68 to 1.95 with the 0.10 allowance), against human stop 2.80 and ceiling 3.50. Scaled window: about USD 0.58 to 0.61 before allowance, up to about 0.76, against stop 1.70 and ceiling 2.00 | `exp-b-concurrent-window-results-v1.md` section 9; `exp-b-scaled-window-results-v1.md` cost section | COMPUTED from ASSUMED prices (0.25 per node-hour, endpoints about 0.04 per hour), not a bill. Endpoint count and end time UNVERIFIED in the concurrent window |
| Output equality across runs | Local scalability: 10 of 11 comparisons have mismatches, 106 mismatching datasets of 259 per comparison, all `temporal-summary`, one row each, float last digit class | `exp-c-...` section 3.4 | The comparator is an untracked scratch tool |

Total project spend is not restated here: the two baselines in the concurrent report cannot be reconciled (USD about 2.0 versus 3.29, RELAYED), and `docs/agent-runs/phase-15/cost-ledger.md` is the human's ledger.

## 5. Threats to validity and missing data

- G1 has no data. Any ER conclusion in the final report would be unsupported.
- Test passes are one run each. Tests are deterministic apart from the random-graph oracle test, whose seed I did not read. A pass at one run does not show absence of flakiness. Phase 15's check recorded 4 canceled storage tests in one suite (`exp-b-stage0-smoke-results-v1.md`); the runs here had 0 canceled, but I did not run that suite.
- Test suites were written by the same agent system that wrote the code. `LeakageAndInputsSpec` (run in R1) checks label leakage into the ER policy, but the benchmark labels came partly from system output (section 3.3).
- The 27-mention fixture is small. Invariant counters of 0 on it do not bound the violation rate on 195,026 mentions (the review-queue cohort size from `review-queue-report.json`).
- Group 2 tests I ran do not read S3, Neptune or any cloud store.
- The working tree had one modified tracked file, `datasets/dataset-manifest.yaml`, unrelated to the suites run.
- Manifest written after the runs (disclosed in section 1).
- Group 5 numbers are copied from my earlier reports and other agents' reports. I did not re-verify them against their raw directories here.

## 6. Reproduce

Check no other sbt JVM, then `bash target/phase16-logs/er-graph-run.sh` (or the three commands in section 1), and compare the `Tests:` lines and `EXIT=` with the frozen logs. Timings will differ. G1 needs a human-created gold-label file, then `EvalMain items=... labels=... decisions=... split=EVALUATION out=<dir>` per the header of `EvalMain.scala`.
