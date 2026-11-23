# Phase 16 evaluation report

Stage S19, documentation-engineer, 2026-11-23. Production commit under evaluation: `2f268b0f56ac8793e43b9bd01a19c5d90d0208ef` (HEAD on branch `phase-13` at the time of writing; the working tree is dirty with untracked Phase 16 files). This report was written after the raw outputs of groups 1, 2, 5 (citations) and 6 were frozen. It runs no new measurement. Where it says "replayed by documentation-engineer" the command was read-only with respect to the repository (output went to a scratch directory outside the repository).

Status of this document: DRAFT for human review. Updated 2026-11-23 after the full checks, and again 2026-11-23 for group 1 (section 1 rewritten from NOT RUN to MEASURED, WITH LIMITS, after the v3 run; the group 1 figures were checked by documentation-engineer against the frozen files `evaluation-report.json`, `filter-proof.json` and `join-result.json`, and the `SHA256SUMS` of all four group 1 raw directories were replayed OK). Three `code-reviewer` passes (S13) have been made on this document and its inputs: the first two returned APPROVE WITH FINDINGS, and a third returned APPROVE WITH FINDINGS on the repairs (work order items 8 and 9; the reviewer reports are not re-read here). The low findings that were left open are still open. The Phase 16 full check (S12) ran twice: the first failed (exit 5), the second exited 0, both on the dirty working tree (section 7.1).

How to read it. Each of the seven groups of spec Phase 16 (`../scholar_chain_spec.md`, lines 2071 to 2139) has four parts in this order: measured facts (with source file and checksum), NOT RUN items and the reason, interpretation (kept apart, not measured), and threats to validity. A number appears only if it is copied from a named source. Where a source is an agent report that itself cites other files, the number is carried as that report states it, and this document did not re-derive it unless it says so.

## 0. Summary table

| Group | Status | One-line fact |
|---|---|---|
| 1 Entity resolution | MEASURED, WITH LIMITS | v3 evaluation on 165 evaluated pairs (168 labelled, 3 CANNOT_DETERMINE excluded): tp 59, fp 0, fn 15, tn 42, precision 1.0, recall 0.7973, F1 0.8872, coverage 0.6121, unresolvedRate 0.2970, conflictRate 0.0909. The 168 labels are MODEL-SUGGESTED and human-reviewed, NOT independent human annotation. Stratified sample, below the spec minimum of 200, stub-abstain adjudication. Two earlier runs (v1, v2) FAILED and are kept. See section 1. |
| 2 Graph correctness | PARTLY RUN | 190 graph-related tests passed (76 sparkAnalytics + 114 crossModuleTests), plus 108 ER evaluator tests that test the tool, not the resolver (0 failed, 3 runs). Duplicate and orphan rates over real data, real edge-support rate and a sampled provenance audit are NOT RUN. |
| 3 Retrieval | NOT RUN | A rule-derived benchmark of 63 questions exists, not yet human spot-checked. No retriever was run. |
| 4 Answer quality | NOT RUN | Same benchmark, no answers generated, no live API calls. Phase spend USD 0 per orchestrator brief, not ledger-confirmed (see 4.2). |
| 5 Performance and elasticity | REUSED, INCOMPLETE | Phase 15 numbers only. There is no p50, p95 or p99 latency anywhere in the repository. |
| 6 Agentic factory | RUN, MANY UNKNOWN | Counts over the agent run records. First-pass acceptance by agent is UNKNOWN as a true rate. Hook false positives are a negative result. |
| 7 Reproducibility | PARTLY EVIDENCED | Dry-run records and replays exist. `scripts/check.sh` ran twice on the dirty tree at `2f268b0`: first exit 5 (1 intermittent test failure), second exit 0. No clean-checkout claim is made. |

Frozen evidence and checksums used throughout. Replayed by documentation-engineer with `shasum -a 256 -c` against each directory's own checksum file:

- `datasets/benchmarks/retrieval-answer-v1/checksums.sha256`: 7 entries, all printed `OK`.
- `experiments/raw/phase-16-factory-metrics-v3/SHA256SUMS`: 12 entries, all `OK` (13 files in the directory including `SHA256SUMS`).
- `experiments/raw/phase-16-er-graph-v1/SHA256SUMS`: 7 entries, all `OK`.
- `experiments/raw/phase-16-er-gold-v1/SHA256SUMS` (7 entries), `-v2` (10 entries), `-v3` (10 entries) and `-v3-analysis` (4 entries, two of them the analysis scripts under `experiments/analysis/` by absolute path): all `OK`. Replayed by documentation-engineer with `shasum -a 256 -c`.

Manifests (sha256 recomputed by documentation-engineer with `shasum -a 256`):

- `experiments/manifests/phase-16-factory-metrics-v1.yaml`: `550a2399d4c6cbd858a62080f59b4b6d27b419a0154e0f9a7389bbd27a86f651`. The human confirmed the earlier hash `408b39dd37a77bedb0f9ce83cff3e5c8d48f56655e1c19f1855b72f7c255ae58`, and then confirmed the new hash (RELAYED, work order item 10, "Confirm new hash", 2026-11-23). The renewal is closed for this manifest only.
- `experiments/manifests/phase-16-er-graph-v1.yaml`: `df09d40418452d944055045e10d41240d98e3d58d35a5b6359ac2aa59e0b352b`. This manifest was written after its runs (disclosed deviation from law 1). The human ACCEPTED this deviation and kept the disclosure (RELAYED, work order item 11a).
- `experiments/manifests/phase-16-er-gold-v1.yaml`: `6c788036b9a37a15fbf5527dba32d3e5fc2fefec3c11bb3cf133e4963f9dc668`; `-v2.yaml`: `32a1148db4e460cc8ae8f48808eb1c7b4231f2f7b8cbafce77ff1a42ace3ce82`; `-v3.yaml`: `1b4fe8361d3237a4e49df538cdd0f191d44d25c57375cd8834cb1c4559be9a4f`. Recomputed by documentation-engineer; equal to the values in the S18 report. Each was written before its run (per the S18 report), and each retry was a human decision (work order items 14 and 15).

## 1. Group 1: entity resolution

### 1.0 Read first: what the labels are and what the numbers are not

- The 168 labels (74 SAME, 91 DIFFERENT, 3 CANNOT_DETERMINE) were SUGGESTED BY THE ORCHESTRATING MODEL at the human architect's request and then REVIEWED by the human architect, who recorded no change (work order item 13). They are NOT independent human annotation. The label file carries the note `model-assisted, human-reviewed` on all 168 lines (observed: `grep -o` count 168).
- The converter writes `labellerRole` `HUMAN_ANNOTATOR` on every line (observed: 168 lines in `gold-labels.jsonl`). That overstates the provenance of these labels. Read it together with the note above. WAIVER (human decision, 2026-11-23, work order item 17, `docs/agent-runs/phase-16/work-order.md`): the hard-coded `labellerRole` `HUMAN_ANNOTATOR` and `transformationId` `human.gold-label` on the 168 model-suggested, human-reviewed labels are documented as a waiver. The fields are not changed. The `notes` field, the reports and these docs carry the real provenance.
- `labelledAt` is the time the converter was run (example line: `2026-11-23T20:57:04Z`), not a time at which anyone labelled anything.
- The model that suggested the labels saw the same display facts a reviewer sees, including the DBLP homonym suffix.
- The sample is stratified (queue quotas, then a selection rule), so every figure below is stratum-weighted and is NOT a population rate.
- Precision 1.0 with 0 false positives on this sample must NOT be read as a claim about the accuracy of the system.
- Gold label file: `modules/entity-resolution/review-queue/er-researcher-v1/labeling/gold-labels.jsonl`, sha256 `dac8395c6f08276216efc40a55e2d69a0e4726af98ed03a9532a4db9e5be9c72` (recomputed by documentation-engineer; equals the value in the S18 report).

After the notes were set, the hashes (recomputed by documentation-engineer with `shasum -a 256`) are `packet.filled.csv` `cadb0bd2b64a89403488c315290c85921ce5bf580c27fa9b1b34ed043e4ff041` and `gold-labels.jsonl` `dac8395c6f08276216efc40a55e2d69a0e4726af98ed03a9532a4db9e5be9c72`; the human's review depth is relayed, not recorded per pair.

### 1.1 Measured facts

Sources: `reports/experiments/phase-16-er-gold-results-v1.md` sections 1 to 8; frozen raw directories `experiments/raw/phase-16-er-gold-v1/`, `-v2/`, `-v3/`, `-v3-analysis/` (all four checksum files replayed OK). Code under test: commit `2f268b0f56ac8793e43b9bd01a19c5d90d0208ef`, tree dirty.

The review queue `modules/entity-resolution/review-queue/er-researcher-v1/review-queue.jsonl` has 420 items (EVALUATION 289, TUNING 131, per the earlier S18 report). The evaluator tests on synthetic fixtures (run R1: 11 suites, 108 tests succeeded, 0 failed, log sha256 `5a04db41c6e4fd41ad470bd869f2f9d1fb7eeb8a4b63b5741c762356fd0a871b`) test the tool, not the resolver.

Run history, all three attempts kept (the human approved one retry after v1, and one v3 attempt after v2):

| Run | Manifest sha256 (written before the run) | Observed outcome | Verdict file or note, in the frozen directory |
|---|---|---|---|
| v1 | `6c788036...c668` | FAILED. ResolveMain: `java.lang.OutOfMemoryError: Java heap space` under a 1 GB sbt heap, `[success] Total time: 836 s`, `EXIT=0`. Partial `decisions.jsonl` 2,668,756,227 bytes, 1,755,119 lines, truncated, not valid evidence. EvalMain: `OutOfMemoryError` reading it, `[success]`, `EXIT=0`. No `evaluation-report.json`. | `phase-16-er-gold-v1/PARTIAL-OUTPUTS-NOTE.txt` |
| v2 | `32a1148d...ce82` | Resolver COMPLETED under `-J-Xmx8g` (`[success] Total time: 594 s`, verdict `RESOLVE sbt rc=0 verdict_ok=1`): `decisions.jsonl` 7,533,598,665 bytes, 4,911,307 lines, sha256 `9a3e60476794e8401b4a5a217195574ec05001e32a5039fb41963083e8d2a7b3`; `cluster-assignments.jsonl` 195,026 lines. EvalMain FAILED under `-J-Xmx12g`: `OutOfMemoryError`, `[success] Total time: 398 s`, `EXIT=0`. Verdict `EVAL sbt rc=0 verdict_ok=0`. No `evaluation-report.json`. | `phase-16-er-gold-v2/er-gold-v2-verdict.txt`, `LARGE-OUTPUTS-NOTE.txt` |
| v3 | `1b4fe836...9a4f` | Filter and EvalMain COMPLETED. Verdict `EVAL sbt rc=0 verdict_ok=1`, judged from the log and the existence of `evaluation-report.json`, not from the exit code. | `phase-16-er-gold-v3/er-gold-v3-verdict.txt` |

False success, observed three times: the `EXIT=0` and the `[success]` line printed after an `OutOfMemoryError` in v1 (resolver and evaluator) and v2 (evaluator). The `grep -c OutOfMemoryError` counts on the frozen logs were: v1 resolve log 2, v1 eval log 1, v2 eval log 2. The verdicts were judged from the logs and the output files. The cause of the false success is INFERRED by the S18 agent (sbt runs `runMain` in a background thread of its own JVM) and was not verified.

The large v2 resolver outputs are not in the frozen directories (7.5 GB decisions file). Only their sizes, line counts and sha256 are (`LARGE-OUTPUTS-NOTE.txt`). They stay in git-ignored `target/phase16-er-gold-v2/`, and no human decision to archive or delete them exists.

v3 filter. Script `experiments/analysis/phase-16-er-gold-filter-decisions.py` (sha256 `209899b515960e243c9b7e89f6149c6d5bc17cb6b6ebf175c8c6d5d8f5b10d16`, recomputed). `filter-proof.json` (sha256 `1c818d8d406520abd9aa110e3b179bc1ef3ac3cb010197a4e8aeb657ef9a922a`), values read from the file:

| Quantity | Value |
|---|---|
| inputDecisionLines | 4,911,307 |
| inputDecisionsWithTargetId | 4,911,307 |
| distinctPolicyVersionsInWholeFile | 1 (`er-researcher-v1`, 4,911,307) |
| labelledItems, distinctLookupKeys | 168, 168 |
| keptLines (`decisions-filtered.jsonl`, sha256 `4f92f401f2a4871576defbed9c4d03462892dc6e6e58177f74f62bf3b7ccb75a`) | 168 |
| keysWithNoDecision | 0 |
| keysWithMoreThanOneDecision | 0 |
| keysWithDecisionsButNoPairEvidence | 8 |

Equivalence between the filtered evaluation and a full-file evaluation is ARGUED, NOT TESTED. The argument (S18 report 8.1) is that the evaluator looks up decisions by a key, and all 168 keys were found exactly once. EvalMain was never run on the full file, because it runs out of memory at 12 GB.

EvalMain result, from `evaluation-report.json` (sha256 `0945dea3d9797b4753a1b65c1f0d5fbe2540b4384dc17eed0244a6c9a07690de`, split EVALUATION, policy `er-researcher-v1`, adjudication `stub-abstain`, so no model was called): `labelledPairsUsed` 165, `cannotDetermineExcluded` 3, `meetsSpecMinimumOf200Labelled` false (the spec wants 200 labelled, there are 168 labelled and 165 evaluated), `policyTunedOnSplit` null, `thresholdChange` null, `joinCounters` labelled_joined 168, unlabelled_items 121, other_split_items 131.

| Metric (n = 165) | Value |
|---|---|
| tp, fp, fn, tn | 59, 0, 15, 42 |
| precision | 1.0 (95 percent Clopper-Pearson [0.9394, 1.0]) |
| recall | 0.7973 (59 of 74; interval [0.6878, 0.8819]) |
| F1 | 0.8872 |
| coverage | 0.6121 |
| unresolvedRate | 0.2970 |
| conflictRate | 0.0909 |
| confusion cells (gold/outcome) | SAME/ACCEPTED 59, SAME/CONFLICT 14, SAME/UNRESOLVED 1, DIFFERENT/REJECTED 42, DIFFERENT/UNRESOLVED 48, DIFFERENT/CONFLICT 1 |

The intervals were computed in the join step (`experiments/analysis/phase-16-er-gold-join.py`, sha256 `e7852e500dc44740e0a5fd6e8b16c7bd1cd74b0f779f187b2360de4e21a48ddc`, a re-implementation of the evaluator definitions that first reproduced the evaluator's overall cells, `reproducesEvaluatorOverallCells` true in `join-result.json`, sha256 `2f5d555c1138ff56c7d604fab0ff0a14677ef56b54a9cccc4c681a07d83a6d11`). They assume independent draws, so with a stratified sample they are indicative only.

By sampling path (the queue stratum of the item; values from `researcherIdentity.bySamplingPath`, rounded to four places):

| Sampling path | n | tp | fp | fn | tn | precision | recall | coverage | unresolved | conflict |
|---|---|---|---|---|---|---|---|---|---|---|
| DETERMINISTIC_BIBLIOGRAPHIC | 15 | 15 | 0 | 0 | 0 | 1.0 | 1.0 | 1.0 | 0 | 0 |
| EXACT_ID | 74 | 38 | 0 | 11 | 24 | 1.0 | 0.7755 | 0.8378 | 0 | 0.1622 |
| PROBABILISTIC | 42 | 6 | 0 | 3 | 18 | 1.0 | 0.6667 | 0.5714 | 0.3571 | 0.0714 |
| LLM_ADJUDICATED | 34 | 0 | 0 | 1 | 0 | none, no accepts | 0.0 | 0 | 1.0 | 0 |

All 34 LLM_ADJUDICATED items are UNRESOLVED because adjudication was the stub that abstains (no model call). That row says nothing about what a real adjudicator would do. It has one SAME row, so its recall is a 0 of 1. The sampling-path n values sum to 165, the evaluated count. By decision path (the rung that decided), the report has DETERMINISTIC_BIBLIOGRAPHIC n 15, EXACT_ID n 74, PROBABILISTIC n 76 (tp 6, fn 4, tn 18). The S18 report says the 76 includes the adjudication-band pairs that the stub left to the probabilistic rung.

The 15 false negatives (`errorAnalysis.falseNegativesTotal` 15, `falsePositivesTotal` 0): 14 CONFLICT and 1 UNRESOLVED. By decision path from the report file: 11 CONFLICT on EXACT_ID, 3 CONFLICT on PROBABILISTIC, 1 UNRESOLVED on PROBABILISTIC (counted by documentation-engineer). The breakdown by rule (6 ORCID rule conflicts, 8 transitive-contradiction conflicts, 1 `POLICY_SCORE_UNRESOLVED`) is carried from the S18 report and was not recounted. The sensitivity grid in the report is REPORT ONLY (`thresholdSensitivityWarning` in the file) and no threshold was chosen from it.

Suffix-dependent subset, reported separately (`join-result.json`):

| Subset | rows | n evaluated | tp | fp | fn | tn | unresolved | conflict | precision | recall |
|---|---|---|---|---|---|---|---|---|---|---|
| suffix_dependent = 1 | 32 | 32 | 16 | 0 | 0 | 16 | 0 | 0 | 1.0 [0.7941, 1.0] | 1.0 [0.7941, 1.0] |
| suffix_dependent = 0 | 136 | 133 | 43 | 0 | 15 | 26 | 48 | 15 | 1.0 [0.9178, 1.0] | 0.7414 [0.6096, 0.8474] |

In the 32-row subset, 16 BOTH_SUF_EQ pairs are all SAME/ACCEPTED and 16 BOTH_SUF_SAMEBASE_DIFFNUM pairs are all DIFFERENT/REJECTED. Perfect agreement here is EXPECTED from rule 5, which trusts the suffix, and the labels were made from names that showed it. It is NOT independent evidence. The other 133 rows hold all 15 false negatives and all 48 DIFFERENT/UNRESOLVED outcomes.

### 1.2 NOT RUN

| Requested item | Status | Reason |
|---|---|---|
| Evaluation on the full 4.9 million line decisions file | NOT RUN | EvalMain ran out of heap at 12 GB (v2). Equivalence with the filtered run is argued, not tested. |
| Evaluation with a real adjudicator (replay or model) | NOT RUN | Adjudication was `stub-abstain`. |
| TUNING split, any threshold selection | NOT RUN | Not requested. The threshold grid is report only. |
| Independent human labels | NOT RUN | The labels are model-suggested and human-reviewed. |
| Work (publication) resolution | NOT EVALUATED | The report says `workResolution` is NOT IMPLEMENTED beyond exact-identifier outputs. |
| Repeat run for run-to-run variance | NOT RUN | One v3 evaluation. The pipeline is deterministic given inputs by design, not tested by a rerun. |

### 1.3 Interpretation (not measured)

- On these 165 pairs the policy accepted no pair that the reviewed labels call DIFFERENT. That is a statement about this sample, not about the population, and not an accuracy claim, since the labels are model-suggested and the sample is stratified.
- The lower recall comes from conflict and abstention, not from wrong rejections (`evaluation-report.json` has `recallDecided` 1 and `fnRejected` 0, observed by grep). Whether the 14 SAME/CONFLICT rows are policy errors or label errors cannot be decided from this data. The 48 DIFFERENT/UNRESOLVED rows are not counted in tn, so tn undercounts correct non-matches.
- The 32 suffix-dependent rows give no independent support, see 1.1. The 133-row result (43 tp, 0 fp, recall 0.7414) is closer to independent, but its labels are also model-suggested.
- The policy stays UNCALIBRATED (`docs/agent-runs/phase-13/prompt.md` line 49, as quoted in the S18 report). Nothing here calibrates it.

### 1.4 Threats to validity

- Labels: model-suggested, human-reviewed, not independent annotation. Circularity with rule 5 and the visible suffix. `labellerRole` overstates the provenance.
- Stratified, non-random sample: stratum-weighted figures, not population rates. The intervals assume independence.
- n = 165 evaluated, below the 200 the spec wants (`meetsSpecMinimumOf200Labelled` false).
- Small cells: LLM_ADJUDICATED has 1 SAME row and DETERMINISTIC_BIBLIOGRAPHIC has 0 DIFFERENT rows, so their precision and recall are weak or undefined.
- `stub-abstain` adjudication lowers recall and coverage compared with a real adjudicator.
- The filtered evaluation was not compared with a full-file evaluation.
- One resolver run (v2), one evaluation run (v3). The run id was fixed by the S18 agent.
- The decisions file (7.5 GB) and cohort files are outside the frozen directories, with checksums only.
- The working tree is dirty (no modified tracked file under `modules/entity-resolution/` or `modules/core/`, per the S18 report).

### 1.5 Follow-ups (not done here, for the owners)

- EvalMain loads all decisions into memory (`Jsonl.lines` calls `toVector`, per the S18 report). It needs a streaming or filtering change by its owner, entity-resolution-engineer (production code, not touched).
- A failed `runMain` returns a false success: `[success]` and `EXIT=0` after an `OutOfMemoryError`, seen three times. Route to build-engineer or entity-resolution-engineer.
- The large `target/` outputs (7.5 GB decisions file, partial v1 files) are neither archived nor deleted. Archiving or deleting them needs a human decision.
- The converter's `labellerRole` `HUMAN_ANNOTATOR` (and `transformationId` `human.gold-label`) on model-suggested labels: decided, documented waiver, 2026-11-23 (work order item 17). Fields unchanged; see 1.0.

## 2. Group 2: graph correctness

### 2.1 Measured facts

Source: `reports/experiments/phase-16-er-graph-results-v1.md` section 1 and 3, raw directory `experiments/raw/phase-16-er-graph-v1/`. Window 2026-11-23T18:43:54Z to 18:54:29Z. n = 1 run per suite, no repetition, so no variability is reported.

| Run | Command | Result | Log sha256 |
|---|---|---|---|
| R1 | `sbt --batch "entityResolution/test"` | 11 suites, 108 tests succeeded, 0 failed. EXIT=0 | `5a04db41c6e4fd41ad470bd869f2f9d1fb7eeb8a4b63b5741c762356fd0a871b` |
| R2 | `sbt --batch "sparkAnalytics/test"` | 10 suites, 76 tests succeeded, 0 failed. EXIT=0 (420 s) | `982bc956497fb886f2a1a9d68b52767271966cd4dac31df012cd303dbe60e0b8` |
| R3 | `sbt --batch "crossModuleTests/testOnly ..."` six classes | 6 suites, 114 tests succeeded, 0 failed. EXIT=0 (204 s) | `64f09b331a04e79bc7273a7c3c7d098458a9dfe750bb14090d9bf3fb930dfb7a` |

The S18 report states "3 sbt runs, 298 tests, 0 failed". This is the sum 108 + 76 + 114 = 298, consistent with the three rows above. It is not a count of graph-correctness tests: the graph-related tests are 190 (R2 76 sparkAnalytics + R3 114 crossModuleTests). The 108 in R1 are ER evaluator tests on synthetic fixtures; they test the evaluation tool, not the resolver, and bear on neither graph correctness nor ER quality.

Selected results copied from the S18 report section 3.1 (all on small fixtures unless noted):

- Known-graph benchmark (`KnownGraphBenchmarkSpec`, suite `scholarchain-runtime-benchmark-known-graph` 1.0.0): GRAPH passed 39 of 39 questions, including degree, component, shortest path, community, bridge, and 5 abstention questions.
- DBLP 1,000-work benchmark (`DblpBenchmarkSpec`, suite `scholarchain-runtime-benchmark-dblp-1k` 1.0.0): GRAPH passed 14 of 14.
- Algorithm oracle: `SparkAlgorithmOracleSpec` compared Spark components to union-find, k-core to a peeling algorithm and bounded BFS to plain BFS on random graphs; all passed. `GraphAlgorithmsSpec` and `CommunityBridgePathSpec` (hand-checked graphs) passed.
- Referential integrity: on the known-corpus run, all 68 `CHECK_*_VIOLATIONS` counters are 0 (27 mentions, 27 assignments, 9 works, 18 researchers, 79 coauthor edges, 105 graph edges). Negative tests that inject a missing assignment, mention or orphan assignment correctly report a violation. Source line: R2 log line 67 and `er-graph-run-counters-extract.txt`, sha256 `9ca487d2c2dc00b6160f7cef8132bc3c9bc51da060805e8e81462fd32a273005`.
- Duplicate counters: three violation checks are 0 on the fixture. `PAIR_OCCURRENCES_RAW=44`, `DISTINCT=42`, `COLLAPSED=1`, `SELF_DROPPED=1`. These are counts on a 27-mention fixture, not a rate over a real corpus.
- Edge support: `TEAM_PAIRS=79` equals `COAUTHOR_EDGES=79`, `TEAM_PAIRS_WITHOUT_CANDIDATE=0`. The S18 report computes 79 of 79 supported on the fixture. This is a fixture count, not a real-data measurement.
- Provenance: `ErToSparkContractSpec` and `HadoopExportContractSpec` check provenance on every record of the test export (not a sample). They passed.
- Phase 15 real-data reuse (cited by S18, not rerun): `reports/experiments/exp-c-local-scalability-results-v1.md` section 3.1 says all 13 valid timed Spark runs on the 10,000 and 50,000 work cohorts had `no_invariant_failures_line: true` and `nonzero_violation_counters: 0`. These are counter checks, not rates.

### 2.2 NOT RUN

| Item | Status | Reason (from the S18 report section 3.2) |
|---|---|---|
| Duplicate rate and orphan rate over a real corpus | NOT RUN | No tool emits a rate with a denominator over real data. BLOCKED-ON OWNER: test-engineer if a rate script is wanted. |
| Sampled provenance audit | NOT RUN | No sampling tool exists. The contract tests check every record of small fixtures. A sampled audit of real output needs a tool (test-engineer) and a human reading. |
| Real coauthor-edge support rate against source records | NOT RUN | Phase 15 outputs are under git-ignored `target/` or in S3; S3 was not read and the 7 to 25 minute Spark jobs were not rerun. |
| Component, degree, k-core on real data against an independent oracle | NOT RUN | The oracle spec uses random synthetic graphs only. |

### 2.3 Interpretation (not measured)

- The checks show the graph builder and algorithms agree with hand-derived values, an independent oracle and the stated invariants on small, mostly synthetic inputs. They support "the code does what its tests say". They do not support "the graph built from DBLP is correct".
- The DBLP suite labels were derived from the system's own earlier output (S18 report 3.3, citing `tests/resources/benchmark/derive/README.md`), so that suite is not independent of ER output.
- The known-graph suite prints 100 percent semantic recall (44 of 44, precision 51.2 percent, 44 of 86) with the label "NOT evidence of real quality" because it uses a hash embedder. It must not be read as retrieval evidence for group 3.

### 2.4 Threats to validity

- One run per suite. The random-graph oracle test seed was not read, so flakiness is not excluded. Phase 15's check recorded 4 canceled storage tests; these runs had 0 canceled but did not run that suite.
- Tests were written by the same agent system that wrote the code.
- A violation counter of 0 on a 27-mention fixture does not bound the violation rate on 195,026 mentions (the review-queue cohort size per the S18 report).
- No test read S3, Neptune or any cloud store.
- Production commit `2f268b0` is not the tree that `sbt check` last passed on in a recorded way: the S18 report says `sbt check` at that commit is RELAYED from a git subject, not rerun.

## 3. Group 3: retrieval

### 3.1 Measured facts

The only new artifact is a benchmark. No retrieval was measured.

Benchmark: `datasets/benchmarks/retrieval-answer-v1/`, id `scholarchain-retrieval-answer-benchmark`, version `1.0.0`, generator version 1, seed `20261123`. Source files and sha256 (from `checksums.sha256`, replayed OK):

| File | sha256 |
|---|---|
| `questions.jsonl` | `ebc17977922814345ced4e20cd773a17fa8d71648f659d36ace820532025a700` |
| `review-sample.jsonl` | `f41d7a90936daa8100540b94f7197c2d2e75f6f5d84f05512c1eecb1de09141e` |
| `review-sheet-template.csv` | `a9f38db5a7226e21038f0518496e19e43b3e9a08218de56bfc16f6103da77767` |
| `templates.json` | `310136bdf64fd6e8a0c9bf05b479218968a5ca9b219b38855510302c2809ce9d` |
| `build-summary.json` | `54e855c40f98a6b4e27bc19354b7db2556437eecb1167b934abfd82dc3ee3e3d` |
| `README.md` | `033604b1a262e858724606e97a95a79543cf3ed2974b92e4e4cc627b1cee69af` |
| generator `datasets/scripts/build-retrieval-benchmark.py` | `075ff7f5e05874ed23de4d5f1e7453e6ccd31f3a2dbc47bed1b699a71b4ab045` |

Counts from `build-summary.json`: 63 questions. COAUTHORS_OF 24 (4 are `ABSTAIN_NO_EVIDENCE`), SHORTEST_PATH 17, COMMUNITY_OF 14, BRIDGE_RESEARCHERS 4, TOP_COLLABORATORS_WINDOW 4. 59 ANSWERED, 4 ABSTAIN_NO_EVIDENCE. 289 binary relevant labels (README). Inputs: the 10,000-work DBLP cohort file (sha256 `9fd61f95ddc2b15c0504b4eef5ecab8cbf1a935f43f36785449e0f386c5438f1`, per `build-summary.json`) and a 5-researcher known graph.

Provenance of the labels: no LLM and no network. Every question, answer and label is computed by fixed rules R1 to R5 from graph facts (README). Observed by documentation-engineer: running the generator into an empty scratch directory reproduced `questions.jsonl`, `review-sample.jsonl`, `review-sheet-template.csv`, `templates.json` and `build-summary.json` byte for byte (`cmp` printed "same" for each). This shows determinism of the generator, not correctness of the labels.

Human spot-check status: the sheet is blank. Review sample 7 of 63 (11.1 percent). Observed by documentation-engineer from `review-sample.jsonl`: all 7 sampled questions have `expected_outcome` ANSWERED; none is an abstention question (this confirms the risk named in note 13 of `datasets/benchmarks/retrieval-answer-v1-notes.md`). Its README states: "No conclusion may rest on this benchmark until the human fills it in."

### 3.2 NOT RUN

| Requested item | Status | Reason |
|---|---|---|
| Recall at K, precision at K, MRR, nDCG | NOT RUN | No retriever was run on the benchmark. |
| Graph-only, vector-only, fused comparison | NOT RUN | Same. Also the benchmark labels graph entities and source works only. Passage-level and semantic relevance are not labeled (README threat 6), so vector-only text retrieval is not covered. |
| Optional OpenSearch comparison | NOT RUN | Optional, not attempted. |

Numbers that must not stand in for retrieval results: the 44 of 44 semantic recall printed by the known-graph test (see 2.3).

### 3.3 Interpretation (not measured)

The benchmark makes group 3 runnable once a retriever run is approved and the human has spot-checked the labels. It currently supports no claim about retrieval quality, in either direction.

### 3.4 Threats to validity

Quoted from the benchmark README (threats 1 to 11) and its notes file (12, 13); the load-bearing ones:

- Circularity: labels are computed by graph rules. A retriever or Spark analytic that uses the same rule scores by agreement with the rule, not usefulness.
- Identity policy: researchers are DBLP name strings, not ER clusters. Name resolution is part of what is tested, and an ambiguous name is a benchmark flaw.
- Community labels come from label propagation, which is not the algorithm in the Spark module. Report community scores separately.
- Graded relevance tiers are rule choices with no external justification; nDCG would not be comparable to nDCG on human grades.
- Coverage: 63 questions, 4 to 24 per template, one bounded prefix of one DBLP release (not a random sample) and one 5-node graph. Confidence intervals would be wide.
- Large author cliques inflate degree and bridge values (note 12). The size of this effect was not computed.
- Labels are unreviewed until the human fills the sheet. An error rate from 7 reviews has a very wide interval. The sample contains no abstain question.
- Questions are templated sentences and do not test paraphrase robustness.

## 4. Group 4: answer quality

### 4.1 Measured facts

None. No answer was generated for the benchmark. The same benchmark would supply the expected outcome (ANSWERED or ABSTAIN_NO_EVIDENCE) and the answer facts, but no run exists.

### 4.2 NOT RUN

| Requested item | Status | Reason |
|---|---|---|
| Claim support rate | NOT RUN | No answers generated. |
| Edge, path and publication validity | NOT RUN | No answers generated. |
| Identifier and numerical accuracy | NOT RUN | No answers generated. |
| Contradiction rate | NOT RUN | No answers generated. |
| Abstention quality | NOT RUN | No answers generated. The benchmark holds only 4 abstention questions, none in the review sample. |
| Human usefulness and clarity rubric | NOT RUN | Needs human raters and generated answers. |

No live API calls were made. Spend this phase: USD 0, as stated in the orchestrator's brief for this task. Corroboration observed by documentation-engineer: the two registered dry-run records (7.1) say `cloudCalls: 0` and `costLimitUsd: "0"`, and no Phase 16 row appears in `docs/agent-runs/phase-15/cost-ledger.md` (the ledger tail read ends at the 2026-11-23 reading of USD 5.64 for the month, gross, before-credits UNCONFIRMED; that figure is Phase 15 spend and is not Phase 16 spend).

### 4.3 Interpretation (not measured)

None. No claim about answer quality can be drawn.

### 4.4 Threats to validity (for the future run)

- The gate "evaluation data is not generated by the same prompt that produces the answer under evaluation" is met for the benchmark as built (rule-derived, no LLM). It would be broken if answers were later graded by the answering model without independent review.
- The benchmark's claim-level labels are graph entities and source works; claim-to-evidence validity needs the system's evidence bundles checked against `relevant_works`.
- Rule-derived answers may disagree with what a researcher means by "community" or "bridge" (README threat 1).

## 5. Group 5: performance and elasticity

### 5.1 Measured facts

All values are Phase 15 numbers carried by `reports/experiments/phase-16-er-graph-results-v1.md` section 4, which cites the files named in the third column. This report did not re-verify them against the raw directories (the S18 report says the same). Cost values are COMPUTED from ASSUMED list prices, not billed.

| Requested metric | Existing number | Source file |
|---|---|---|
| Throughput (local) | No requests-per-second figure. Wall time of the Spark job, 10k cohort, mean of 2 runs: N=1 660.5 s, N=2 488.5, N=4 420.5, N=8 435.0, N=14 473.5. Speedup S(N): 1.000, 1.352, 1.571, 1.518, 1.395. 50k cohort (1 run each): N=4 1621 s, N=8 1501 s, N=14 1667 s | `reports/experiments/exp-c-local-scalability-results-v1.md` sections 3.1 to 3.3 |
| p50, p95, p99 latency | NONE. No HTTP load test result exists in `reports/experiments/`, and `load-tests/` does not exist | search by the S18 agent of the nine result and plan files |
| Errors | Concurrent window: 3 of 3 steps COMPLETED, step failures none, AppsFailed Maximum 0. Local scalability: 13 of 13 valid runs exit 0 (1 aborted run kept, reason `on_battery`). Stage 0 smoke: attempts A failed at the capacity check, B FAILED, C SUCCEEDED | `exp-b-concurrent-window-results-v1.md` section 3; `exp-c-local-scalability-results-v1.md`; `exp-b-stage0-smoke-results-v1.md` attempt table |
| Scaling delay | Concurrent window: scale-out requested about 01:15:10, added core nodes Ready 01:17:44 and 01:18:14 (first added node Ready 642.6 s after job 2 step start). Scaled window (design A): no scale-out observed | `exp-b-concurrent-window-results-v1.md` sections 1 and 4; `exp-b-scaled-window-results-v1.md` |
| Recovery time (scale-in) | Core nodes 3 to 1 at 02:14:17.6, 217.7 s after the last step ended. Idle policy ended the cluster 2601.2 s after the last step | `exp-b-concurrent-window-results-v1.md` section 4 |
| Job durations, concurrent window | J1 1954.4 s, J2 3818.3 s, J3 2710.3 s (include pending time, no speedup claim) | `exp-b-concurrent-window-results-v1.md` section 3 |
| Estimated cost | Concurrent window about USD 1.58 to 1.85 (1.68 to 1.95 with the 0.10 allowance), against stop 2.80 and ceiling 3.50. Scaled window about USD 0.58 to 0.61 before allowance, up to about 0.76, against stop 1.70 and ceiling 2.00 | `exp-b-concurrent-window-results-v1.md` section 9; `exp-b-scaled-window-results-v1.md` |
| Output equality across runs | Local scalability: 10 of 11 comparisons have mismatches, 106 mismatching datasets of 259 per comparison, all `temporal-summary`, one row each, float last digit class. Concurrent window, per `docs/agent-runs/phase-15/human-decision.md`: 0 non-float differences, max relative float difference 2.17E-15 | `exp-c-local-scalability-results-v1.md` section 3.4; Phase 15 human decision |

The 10 of 11 comparison above and the 0 non-float differences figure describe different comparisons (local `local[N]` runs versus the cloud concurrent window). They are listed together for completeness, not as contradictory.

### 5.2 NOT RUN or MISSING

- Request latency p50, p95, p99: there is NO such figure anywhere. This is missing data, not zero.
- Service throughput under load (requests per second) and service error rate: not measured. The service tests and the cloud service smoke test are not load tests.
- No new performance or elasticity run was made in Phase 16.
- Total project spend is not restated: the two baselines in the concurrent report cannot be reconciled (RELAYED, per the S18 report), and the human's ledger is `docs/agent-runs/phase-15/cost-ledger.md`.

### 5.3 Interpretation (not measured)

The Spark job wall times show a speedup that stops improving beyond N=4 on one laptop at n = 1 to 2 per cell; the S18 report states differences between N=4 and N=14 are not distinguishable because run-to-run spread was up to 32 percent at one cell. In the concurrent window managed scaling added nodes in one window (n = 1) and not in the scaled window; the cause of the difference is not established by the data. No claim about service latency or service elasticity follows.

### 5.4 Threats to validity

- n = 1 window for each cloud result; n = 1 to 2 for local cells.
- Local runs are on one laptop with `local[N]`, not cloud elasticity.
- The scale-out request time was derived with an ASSUMED 10 s sample spacing. About 3 minutes of the idle-policy offset is unexplained (UNVERIFIED).
- Costs are computed from assumed prices. Endpoint count and end time in the concurrent window are UNVERIFIED.
- The workload is batch Spark steps, not the request path of the service.
- Numbers pass through several reports (the S18 report copies from earlier reports). Raw-directory re-verification was not done in this phase.

## 6. Group 6: agentic software factory

### 6.1 Measured facts

Source: `reports/experiments/phase-16-factory-metrics-v1.md`, raw run `experiments/raw/phase-16-factory-metrics-v3/` (13 files; `tables.md` sha256 `c6316ef6107e282477f367da76ce0648988cdbd71c8c8c6987e4a0b1c1031121`; checksum file replayed OK). Counting script `experiments/analysis/phase-16-factory-metrics.py` sha256 `9e2077526cd6f0e1e8b05e8a36f3a91fba448df835aef1ce6c21210f4678a796`, annotations `experiments/analysis/phase-16-factory-annotations.json` sha256 `60e32a143087f726107e9f117cc881f0f0c7aeffb98b3333c3a0ed20b59657af` (both as stated by the S18 report). Corpus: `docs/agent-runs/phase-00` to `phase-15`, `docs/agent-runs/provenance-ledger.md`, `docs/agents.md`, `git log` (78 commits, all authored by one person, so authorship cannot separate agent output from human edits).

Replay by documentation-engineer: `python3 -I experiments/analysis/phase-16-factory-metrics.py <new empty scratch directory>` ran to completion and printed `{"head": "2f268b0f56ac8793e43b9bd01a19c5d90d0208ef", "reports": 204, "reviewer_reports": 59, "review_items": 448, "annotations": 58, "annotations_quote_missing": 0}`. The new directory held 13 files and every entry of the frozen `SHA256SUMS` matched (`shasum -a 256 -c` printed no line other than OK). So the frozen tables regenerate byte for byte from the committed script and record set. Note one unresolved observation: this printed line says `reviewer_reports: 59`, while the S18 report tables list 54 `code-reviewer` reports (T1). The difference is explained, verified by reading `experiments/analysis/phase-16-factory-metrics.py` lines 173 to 194 and 390: `reviewer_reports` is `len(revfiles)`, which holds one row per `code-reviewer` report (54) plus one row per `review-findings.md` fallback file added for phases that have no parsed reviewer items (5). The 5 fallback rows in `review-files.csv` of the frozen v3 run are phases 00, 01, 04, 05 and 06 (the S18 report, `reports/experiments/phase-16-factory-metrics-v1.md` line 65, names phases 0, 4, 5, 6 and notes that Phase 1 also falls back). So 54 + 5 = 59. The 54 verdict counts and the 59 are different bases, not a discrepancy.

Runs kept, from the S18 report section 0: v1 and v2 are kept but SUPERSEDED (parser defects: v1 undercounted Phase 12 findings, 92 versus 143 in v3; v2 broke `code-review` file names). v1 and v2 came from earlier script versions that were overwritten, so only v3 supports a number. Deviation: v2 and v3 were two parser reruns made after the v1 results were seen, outside the manifest's stopping rule. n = 3 runs, 1 usable; no variability to report because the count is deterministic over a fixed record set.

Figures copied from the S18 report section 1:

- Saved agent reports: 204. STATUS first word, self-reported: COMPLETE 147, PASS 1, BLOCKED-ON 18, FAILED 3, UNPARSED 35. No saved report exists for Phase 4 or Phase 15.
- First-pass acceptance by agent: UNKNOWN as a true rate, since no record states per agent whether an output was accepted as first delivered. Two proxies over 64 (phase, agent) groups of implementation agents: proxy A (first report COMPLETE or PASS) 39 of 64 (60.9 percent), or 39 of 51 (76.5 percent) excluding 13 groups whose first report is UNPARSED; proxy B (proxy A and no later repair-named report from the same agent in the same phase) 29 of 64 (45.3 percent). Per-agent groups are 1 to 9, too small to compare agents.
- BLOCKED-ON events: 18 reports with STATUS BLOCKED-ON, plus 3 FAILED. By agent: dataset-engineer 5, dependency-updater 2, infra-engineer 2, service-engineer 2, test-engineer 2, and one each for deploy, experiment, factory, hadoop, spark. Not every BLOCKED-ON is a defect (the Phase 1 service-engineer one is a designed ownership probe).
- Reviewer verdicts (54 code-reviewer reports with a verdict parsed): APPROVE 10, APPROVE WITH FINDINGS 18, REJECT 11, REQUEST_CHANGES 14, none 1. REJECT and REQUEST_CHANGES overlap, so they are not distinct outcomes.
- Reviewer findings parsed: 448 items; blocker or critical 2, high or major 48, medium 49, low or minor 228, info 121. The 2 blockers are one finding (ORCID sample rights, Phase 3) counted in two reviewer reports. 7 reviewer files parsed 0 items (over the 59-file basis of `review-files.csv`: 6 `code-reviewer` reports and the Phase 00 `review-findings.md` fallback, read by documentation-engineer from that file); their findings are NOT in the table. Severity scales were merged into tiers and re-reported findings are counted again. Phase 15 is UNKNOWN: no reviewer text is saved.
- Repair iterations: no single field counts them. Indicators only (S18 section 1.5). Explicit repair rounds recorded by name: Phase 12 four, Phase 13 three. The second-`sbt check`-failure stop rule was not searched: UNKNOWN.
- Ownership violations caught (curated classification, see 6.3): 4 curated items (OV-01 to OV-04), of which 1 is an organic catch (Phase 3, code-reviewer found a test file under `tests/**` authored by Codex, not by test-engineer). The other 3 are 2 designed probes and 1 decline of an orchestrator error. Organic hook-caught ownership violations: 0 in the records.
- Hooks and tests that prevented an unsafe action: 36 curated annotation rows (about 42 events): deliberate probe (Phase 1) 6, false positive as described by the record 29, unclear 1 (curated classification, see 6.3). Result (curated interpretation, see 6.3): 0 organic events are recorded as stopping a demonstrably unsafe action. Rule occurrences by text match (not unique events): D8 17, D1 8, D9 7, S1 3, D4 2, D2 1, D6 1. Two records of tests that failed on production defects before acceptance (Phase 9, 8 failing cross-module tests on purpose; Phase 11, 5 of 40 new adversarial tests failed). Four reviews caught safety-relevant issues (ORCID rights, ClaimVerifier passing unsupported claims in Phase 9, a permission loosening in `.claude/settings.local.json` in Phase 11, two major IAM findings in Phase 12).
- Manual interventions (curated classification, see 6.3): 10 curated rows and 2 takeover rows (Phase 3 and Phase 6 were partly done by non-roster takeover sessions). This is what the records happen to mention, not a census. The provenance ledger has 23 classified rows with 9 unknown.
- Agent artifacts needing substantial human rewrite: UNKNOWN. 0 are recorded; the records neither show nor exclude any.

Hook false positives as a negative result (curated classification, see 6.3). Of 36 curated hook events, 29 are classified as false positives (the blocked command was a read, scratch write or prose). 3 of them are the `docs/agents.md` section 14 cases of 2026-11-19 to 21, and 26 are in Phases 1, 2 and 7 to 14. At least 2 steps were run by the human because of false positives (MI-01, MI-09). Several agents used the Write or Edit tool instead of Bash after a block. This count is over a sample selected where an agent or the orchestrator complained, so it is not a rate over all hook blocks.

This phase produced new hook evidence of the same kind, quoted exactly from the S18 reports:

- factory-metrics run, a Bash heredoc edit of the analysis script: `BLOCKED by guard-dangerous [D8-constitution-bash-write]: a Bash write to a constitutional file is allowed only for factory-engineer`. The script is not constitutional (the S18 report calls it another false positive, cause not verified; curated classification, see 6.3). The command was not retried; later edits used the Edit tool in the agent's own scope, which the human should judge against `docs/agents.md` section 16 rule 4.
- ER and graph run, a Bash command writing a gold-set search record into the raw directory through a `$R` variable redirect target: the same D8 refusal text. The agent did not rephrase it and pasted read-only search results into its report instead.

I (documentation-engineer) did not meet a hook block while writing this report.

### 6.2 NOT RUN or UNKNOWN

| Spec item | Status |
|---|---|
| First-pass acceptance rate by agent | UNKNOWN as a rate; proxies only |
| BLOCKED-ON events for Phases 4 and 15 | UNKNOWN (no saved reports) |
| Repair iterations per phase | Indicators only; no single field |
| Reviewer findings for Phase 15 | UNKNOWN (no saved review text) |
| Substantial human rewrites | UNKNOWN |
| Manual interventions | Partial list from records, not a census |

### 6.3 Interpretation (not measured)

The following is the S18 report's reading, carried and marked as interpretation:

- The records are only partly uniform enough to count mechanically. STATUS and reviewer verdicts parse for most reports; findings, hooks, ownership, interventions and rewrites needed curation.
- No per-agent acceptance record exists, so first-pass figures say how often an agent's first saved report claimed COMPLETE, not how often its work was accepted.
- The hook false-positive result is consistent with a hypothesis that most recorded blocks were false positives but does not confirm it, because the sample is complaint-selected and the same analyst pre-registered the hypothesis and classified the events.
- The reviewer was the control that caught the serious items. The rise in findings per phase (51, 143, 73 in Phases 11 to 13) follows the number of review passes and parser coverage, so it does not show that code quality fell.

### 6.4 Threats to validity

- Records are authored by the orchestrator and by the agents being evaluated. Reviewers read code and ran nothing. Nothing here is independent of them.
- STATUS is self-reported. A COMPLETE with a deliberate failing test is counted COMPLETE.
- Missing records: Phase 4 reports, Phase 15 reports and review text, `repairs.md` for several phases, briefs before Phase 11, model configuration for Phases 0 to 10.
- Classification of hook events and interventions is the S18 analyst's reading of quoted text, verified for quote presence only.
- One project, one human, 15 phases. No statistical inference is attempted.
- The manifest hash confirmation for this group was renewed by the human (work order item 10, RELAYED).
- The parser was fixed twice after results were seen (disclosed deviation).

## 7. Group 7: reproducibility

### 7.1 Measured facts (only what evidence exists)

Registered dry-run records. `scripts/run-experiment.sh` (sha256 `f8f120981836cb7f82c5a6f9a14bfbdfdb26842fa127c8db284d44d61744f1bd`, recomputed by documentation-engineer and equal to the registry value in `docs/agents.md` section 8) validated both Phase 16 manifests in dry mode. Read by documentation-engineer from the records under `target/experiment-runs/` (git-ignored):

- `scholarchain-phase-16-er-graph-v1-20261123T190347Z/record.json`: `mode: dry`, `status: DRY_RUN_VALIDATED`, `cloudCalls: 0`, `regionContacted: false`, `treeState: dirty`, `gitSha` `2f268b0f56ac8793e43b9bd01a19c5d90d0208ef`, `costLimitUsd: "0"`. The record states `DRY_RUN_VALIDATED` means only that manifest checks M1 to M7 passed, not that the manifest is complete, approved or runnable.
- `scholarchain-phase-16-factory-metrics-v1-20261123T183723Z/`: exists with `manifest.yaml` and `record.json`. I read only the first record's fields above; for this second record I confirmed the directory and rely on the S18 factory report ("`DRY_RUN_VALIDATED`, exit 0").

Replays by documentation-engineer in this session (read-only against the repository):

| What | Command | Observed |
|---|---|---|
| Benchmark checksums | `shasum -a 256 -c checksums.sha256` in `datasets/benchmarks/retrieval-answer-v1/` | 7 lines, all `OK` |
| Benchmark regeneration | `python3 -I datasets/scripts/build-retrieval-benchmark.py --cohort datasets/scale-cohorts/dblp-2026-11-01 --output-dir <empty scratch dir>`, then `cmp` of five outputs | `same` for `questions.jsonl`, `review-sample.jsonl`, `review-sheet-template.csv`, `templates.json`, `build-summary.json` |
| Group 6 tables regeneration | `python3 -I experiments/analysis/phase-16-factory-metrics.py <empty scratch dir>`, then `shasum -a 256 -c` with the frozen `SHA256SUMS` | 13 files; no mismatch line |
| Group 1 and 2 raw checksums | `shasum -a 256 -c SHA256SUMS` in `experiments/raw/phase-16-er-graph-v1/` | 7 lines, all `OK` |
| Group 6 raw checksums | same in `experiments/raw/phase-16-factory-metrics-v3/` | 12 lines, all `OK` |

One slip to disclose: my first attempt to run the factory script passed the frozen raw directory as the output argument. The script printed `REFUSED: experiments/raw/phase-16-factory-metrics-v3 exists and is not empty. Raw results are written once.` and wrote nothing. The checksums above were verified after that.

Phase 16 full checks (`scripts/check.sh`, S12, test-engineer; logs under `target/phase16-logs/`, git-ignored). Both runs were on the dirty working tree at sha `2f268b0f56ac8793e43b9bd01a19c5d90d0208ef`, not a clean clone.

Measured facts:

| Item | First run | Second run |
|---|---|---|
| Log | `check.log`, `check-gates/` | `check2.log`, `check2-gates/` |
| Summary line | `SCHOLARCHAIN RESULT check.sh FAIL exit=5 failed_gates=1 sha=2f268b0f56ac8793e43b9bd01a19c5d90d0208ef tree=dirty` | `SCHOLARCHAIN RESULT check.sh OK exit=0 sha=2f268b0f56ac8793e43b9bd01a19c5d90d0208ef tree=dirty` |
| Summary time (UTC) | 2026-11-23T19:32:15Z | 2026-11-23T20:19:20Z |
| `failed_blocking_gates` | 1 | 0 |
| sbt check | FAIL. `Total time: 1089 s (0:18:09.0)`; crossModuleTests: `Tests: succeeded 737, failed 1, canceled 0`, `Total number of tests run: 738`; failed suite `scholarchain.integration.ServiceRequiredCasesSpec` | PASS. `[success] Total time: 1111 s (0:18:31.0), completed Nov 23, 2026, 2:19:16 PM` |
| script-tests gate | PASS, `passed=96 failed=0 skipped=0` | PASS, `passed=96 failed=0 skipped=0` |

First failure, observed in `check-gates/8-sbt-check.log` lines 4235 to 4245: `7 timeout: a job past its deadline is FAILED with TIMED_OUT, and its result is 504 *** FAILED ***`, message `Running was not equal to Failed (ServiceRequiredCasesSpec.scala:292)`. So 1 failure in 738 cross-module tests.

Triage (`triage-summary.log`, S12): three isolated reruns, `RUN 1 EXIT=1`, `RUN 2 EXIT=0`, `RUN 3 EXIT=0`. So the failure was intermittent: 1 of 3 isolated reruns failed. The work order (item 8) records that no file under `modules/` or `tests/` differed from HEAD and that the cause was assumed, not verified, to be the wall-clock job view racing the scheduled store write.

Fix (work order item 8): by decision of the human architect (RELAYED, "Test side: poll store"), a test-side change makes line 292 poll the stored job state until terminal, with the expected value `Failed` unchanged. Production code was not changed. `repair-summary.log` shows 5 reruns after the repair, `RUN 1` to `RUN 5` all `EXIT=0`.

Second run, per-project totals in the order the log prints them (`check2.log`; the log lines do not name the project, so none is named here): `Tests: succeeded` 1236, 150, 108, 76, 456, 335, 237, 738, 52, each with `failed 0`. The fifth (456) shows `canceled 4`; the four canceled tests are in one block (`check2-gates/8-sbt-check.log` lines 2048 to 2054: an object write, a conditional item write, the openCypher statements, the vector filter wire form). They were not examined here. "All tests passed" appears 9 times in the sbt log. `markTestRun: wrote .../.claude/.last-test-run` is printed at line 4542, and the marker file is dated Nov 23 14:19 (work order item 9: it was Nov 22 18:42 before). Nine gates ran; tfsec findings are advisory (17 results, 0 critical, 0 high, per `check2-gates/check-summary.txt`).

Negative result kept: the second log contains 5 lines `java.lang.InterruptedException: sleep interrupted` (lines 3281, 3302, 3320, 3341, 4279), including a trace at `ServiceWorlds.scala:180` (line 4279, after the ServiceRequiredCasesSpec tests per work order item 9). No test failed in that run. The cause is unverified. One passing full check and 5 passing reruns do not prove the race is gone.

Observed (grep -n on both logs, 2026-11-23): the same `InterruptedException: sleep interrupted` trace also appears in the first, failed check. `target/phase16-logs/check-gates/8-sbt-check.log` has 5 lines with it (3238, 3259, 3280, 3301, 4251), and lines 3238 and 3281 (second log) each carry two `Exception in thread` prefixes on one line. In each log exactly one trace has a stack frame at `ServiceWorlds.scala:180`: line 4253 in the first log (exception at line 4251) and line 4281 in the second (exception at line 4279). `target/phase16-logs/check2-gates/8-sbt-check.log` has 5 lines with it (3281, 3302, 3320, 3341, 4279). In the first log, the `ServiceRequiredCasesSpec:` header is at line 4235, the failure line `Running was not equal to Failed (ServiceRequiredCasesSpec.scala:292)` at line 4245, and the line 4251 trace follows the case 10 test line inside that same block. In the second log the header is at line 4264 and the line 4279 trace follows the case 10 test line in the same position.

Interpretation (not observed): because the trace is present in the failed run as well, it is not new in the passing run. Its cause, and any relation to the flaky case 7, remain unverified.

Phase 15 reproducibility evidence (carried, not rerun here):

- Final full check, 2026-11-22: `docs/agent-runs/phase-15/human-decision.md` records "scripts/check.sh exit 0. Nine gates pass or advisory. 3379 tests succeeded, 0 failed, 4 canceled (AWS tests skipped by default)". That record does not say the run was from a clean clone; `docs/agents.md` section 8 says only that `check.sh` network use applies "on a clean clone". Whether it was a clean checkout is UNVERIFIED.
- Bounded pipeline runs: `docs/agents.md` section 8 (dated notes) records use of `scripts/run-bounded-pipeline.sh` in cloud windows on 2026-11-19, 2026-11-20 and 2026-11-21, and states that is use evidence, not an independent review. It is not a Phase 16 replay.
- Deployment from approved plan: the Phase 15 human decision and the cloud windows are the evidence. This report did not verify a deployment and none ran in Phase 16.

### 7.2 NOT YET RUN or NOT RUN

| Spec item | Status |
|---|---|
| Clean-checkout build success for Phase 16 | NOT RUN. `scripts/check.sh` (sha256 `ddbbaddadd33a6be6ac7bbb5a719e0f53e5e5a144d8be650715ef30ee4c364d7`, matches the registry) ran twice on the dirty working tree (`tree=dirty` in both summaries), not on a clean clone. The second run exited 0 (7.1), but no claim of clean-checkout success is made. The S12 executor is test-engineer. |
| Replay of bounded pipeline in Phase 16 | NOT RUN. Phase 16 used no cloud and no pipeline run. |
| Deployment from approved plan in Phase 16 | NOT RUN. |
| Regeneration of reported tables and plots | Tables for groups 6 and the benchmark: replayed (7.1). Group 1, 2 sbt logs: not replayed here (sbt would be needed; one sbt JVM rule). Group 5 tables: not regenerable from this phase's files; they are citations. Plots: none were produced in Phase 16. |

### 7.3 Interpretation (not measured)

Determinism of the benchmark generator and the factory counting script is established by byte-identical regeneration. That says nothing about whether the labels or the classifications are right. Reproducibility of the build and the pipeline in a fresh environment is not shown for Phase 16.

### 7.4 Threats to validity

- The working tree is dirty and Phase 16 artifacts are untracked, so "commit 2f268b0" does not name the exact tree that produced the evidence. Both dry-run records say `treeState: dirty`, and so do both `check.sh` summaries.
- The flaky test failed once in a full check and once in 3 isolated reruns. The fix is on the test side only and the race itself was not diagnosed. The second check passing is one observation.
- The `target/experiment-runs/` records are git-ignored and exist only on this machine.
- Registered script hashes are a documentation control; nothing verifies them at run time (`docs/agents.md` section 8, R1).
- Replays used the same machine, same Python and the same committed inputs; they do not show portability.

## 8. Gate checklist (spec lines 2134 to 2139)

| Gate | Status | Evidence and honest qualification |
|---|---|---|
| Benchmarks versioned (questions and relevance labels) | MET for the artifact, with qualifications | `datasets/benchmarks/retrieval-answer-v1/`, version 1.0.0, checksummed, generator committed; the README says any change is a new version directory. The files are untracked in git at the time of writing (git status), so they are not yet committed. Group 1 gold labels now exist (`labeling/gold-labels.jsonl`, sha256 `dac8395c...9e72`, 168 labels) but are model-suggested and human-reviewed, with no version directory of their own; whether they count as a versioned benchmark is for the human to judge. |
| Evaluation data not generated by the answering prompt without independent review | MET for the retrieval benchmark as built; NOT MET in the independence sense for group 1; NOT TESTED for answers | Group 1: the 168 labels were suggested by the orchestrating model and human-reviewed, so they are not independent annotation. Retrieval benchmark: labels are rule-derived with no LLM. No answers exist yet. Retrieval benchmark labels: the labels are NOT human reviewed (spot-check sheet blank), and the DBLP suite from earlier phases was derived from system output (2.3). |
| Measured facts separated from interpretation | MET in this document by structure | Each group has separate measured, NOT RUN, interpretation and threat sections. Source reports mix some interpretation into measured tables; the S18 reports mark it. A reviewer should confirm. |
| Negative results remain | MET | Kept: group 1 v1 and v2 failed runs (out of memory, false `[success]` and `EXIT=0` three times), group 1 recall 0.7973 with 15 false negatives, groups 3 and 4 NOT RUN; no latency; hook false positives (29 of 36 curated); 0 organic hook events that stopped an unsafe action; proxy B under 50 percent; two wrong parser generations; v1 and v2 factory-metrics runs kept as superseded; the 3-minute idle offset unexplained; the hash-embedder 100 percent recall not counted. |
| Freeze raw outputs before conclusions | MET with disclosed deviations | Raw directories are checksummed and read-only (per S18). Deviations: parser reruns after v1 results were seen; the ER and graph manifest was written after its runs (accepted by the human). Group 1 v1 and v2 raw evidence is frozen, but the large resolver outputs are not copied (checksums only). |
| Threats to validity and missing data stated | MET | Sections 1.4 to 7.4. |

Reproducibility gate note: the full check (S12) ran twice and the second exited 0 on the dirty tree (7.1). That is not a clean-checkout result. The bounded-pipeline replay and deployment from an approved plan stay NOT RUN.

Items closed since the earlier draft (RELAYED, work order items 10, 11 and 13 to 15): the human confirmed the factory manifest hash `550a2399...f651`; the human accepted the late er-graph manifest `df09d404...` with the disclosure kept; the group 1 gold labels now exist (model-suggested, human-reviewed) and the group 1 manifest decisions (retry, v3) are closed; the group 5 latency decision is SKIP, reported as missing data.

Items still pending, all outside documentation-engineer: the human 7-row spot-check of the retrieval benchmark (sheet blank); an approved retrieval and answer run within the spend cap (groups 3 and 4), otherwise they stay NOT RUN; the latency gap of group 5 (skipped by decision, no p50, p95, p99 exists); the group 1 follow-ups of 1.5 (EvalMain memory use, false-success exit code of a failed `runMain`, the large `target/` outputs); independent human labels for group 1 if an accuracy claim is ever wanted; the open low review findings. `code-reviewer` passes have been made on the group 1 artifacts and on the repairs of this round (verdict APPROVE WITH FINDINGS); the findings were repaired in this round, and the reviewer reports are not re-read here. The `labellerRole` and `transformationId` fields are no longer pending: waiver decided 2026-11-23 (work order item 17).

## 9. Links and files cited

Link check, observed by documentation-engineer on the earlier draft of this file: the document contains no markdown links. Repository paths written in full were checked to resolve. A list of bare file names (no directory) was not resolved to paths. The check was not rerun on the 2026-11-23 update, whose new text adds only paths under git-ignored `target/phase16-logs/` and already-cited files. No secret values, account identifiers or `.env` content appear in this file.
