# Phase 16 group 1: entity resolution against the 168-pair reviewed label set (results v1)

Stage S18, experiment-engineer, 2026-11-23. Manifest: `experiments/manifests/phase-16-er-gold-v1.yaml`, sha256 `6c788036b9a37a15fbf5527dba32d3e5fc2fefec3c11bb3cf133e4963f9dc668`, written before the run. Code under test: commit `2f268b0f56ac8793e43b9bd01a19c5d90d0208ef`, no modified tracked file under `modules/entity-resolution/` or `modules/core/` (observed with `git status --short`).

## 0. Headline

**SUPERSEDED BY SECTION 8: the v3 attempt (decisions filtered to the labelled pairs) completed, and group 1 now has measured numbers. The v1 and v2 failures below stay as negative results. Read section 8 for results.**

Status after v1 and v2 only: group 1 metrics remain NOT RUN. v1 failed (resolver and evaluator out of memory). v2 (larger heap, the one approved retry) completed the resolver but the evaluator ran out of memory again at 12 GB. See section 7.**

v1 detail: **the run FAILED. No precision, recall, F1, confusion matrix, coverage, unresolved rate or per-path metric exists.** The resolver ran out of memory in the sbt JVM (1 GB heap) before it finished, and the evaluator then ran out of memory reading the truncated decisions file. Both sbt invocations nevertheless printed `[success]` and the launch script logged `EXIT=0` for both. The `EXIT=0` lines are false successes and must not be read as completion. Group 1 stays NOT RUN for its metrics. Nothing was retried (manifest stopping rule).

Label provenance, stated everywhere: the 168 labels (74 SAME, 91 DIFFERENT, 3 CANNOT_DETERMINE) are MODEL-SUGGESTED by the orchestrator and REVIEWED by the human architect. They are not independent human annotation. `labelledAt` is the converter run time. This matters only for later numbers, as none were produced here.

> **SUPERSEDED by section 8 (v3) for the status and the metrics.** Sections 1 to 6 describe the v1 failed run. They are kept unchanged as a negative result. Where they say group 1 is NOT RUN, section 8 replaces that status.

## 1. Measured facts

Inputs, all matched their pinned sha256 in the dry validation (`target/phase16-logs/er-gold-dry.log`, `CHECK input PASS ... sha256 matches` for nine files): review queue `ebec1df5...44e4`, gold labels `dac8395c6f08276216efc40a55e2d69a0e4726af98ed03a9532a4db9e5be9c72`, selection manifest `ed09b418...f97c`, cohort `dblp-50000.jsonl.gz` `b9061202...ee68`, four samples checksum files.

Dry validation: `scripts/run-experiment.sh --manifest experiments/manifests/phase-16-er-gold-v1.yaml`, script sha256 verified first and equal to the registry value `f8f12098...f1bd`. Result `DRY_RUN_VALIDATED exit=0`. G1, G2 and G5 fail by design in dry mode, G3 and G4 passed. This validates manifest checks M1 to M7 only.

Run 1 (the only run), launch script `target/phase16-logs/er-gold-run.sh`, started 2026-11-23T20:59:46Z, ended 21:13:49Z. No other sbt JVM was running beforehand (`ps` showed none).

| Step | Observed | 
|---|---|
| ResolveMain, `adjudication=stub-abstain`, cohort 50000, `run=run-16e60000-0001-4000-8000-000000000001` | The log has 37 sbt "spent in GC" warnings, up to 99.8 percent of 10 seconds with 0.00 GB of 1.00 GB free. It printed `java.lang.OutOfMemoryError: Java heap space` in threads `classloader-cache-cleanup-0` and `sbt-bg-threads-1`, with the stack at `ExactRules$` (`Resolver.scala:139`), `ResolutionRun.run` (`ResolutionRun.scala:159-161`) and `ResolveMain.main` (`ResolveMain.scala:136`). Then `[success] Total time: 836 s` and `EXIT=0`. |
| Resolver outputs on disk | `decisions.jsonl` 2,668,756,227 bytes, 1,755,119 lines, written until the failure and truncated. `cluster-assignments.jsonl` 0 bytes. `exact-identifier-groups-over-cap.jsonl` 0 bytes. `oversize-blocks.jsonl` 78,184 bytes. No `run-summary.json` was listed in the output directory. |
| EvalMain, `split=EVALUATION`, labels = the gold file | `java.lang.OutOfMemoryError: Java heap space` in `sbt-bg-threads-1`, at `Jsonl.lines` (`Inputs.scala:51`) called from `EvalMain.decodeAll` (`EvalMain.scala:36`, `main` line 179), which reads the whole decisions file into a vector. Then `[success] Total time: 2 s` and `EXIT=0`. No `evaluation-report.json` was written (the `eval/` output directory does not exist). |

Reading of the `EXIT=0`: sbt runs `runMain` in a background thread of its own JVM here, and an uncaught error in that thread did not change sbt's exit code. This is my inference from the log, not verified in sbt's source. The error text and the 0-byte `cluster-assignments.jsonl` are the evidence that the run did not complete.

Frozen checksums (computed with `shasum -a 256` on the files in `target/phase16-logs/`):

| File | sha256 |
|---|---|
| `er-gold-run.sh` | `f39a81f7e5fc06ca721e9cb650839779e2cad8f97ac13c91fb1d7a3bd9b7bc5d` |
| `er-gold-resolve.log` (18,856 bytes) | `3d0ca0ecd60a14da7eca52b4cd2138ce6aa85216a47a33d8803ea0e27161a145` |
| `er-gold-eval.log` | `769d6dc109b3b377a1581533b80872eadb20361b97ca9717f6e076b4abea041f` |
| `er-gold-dry.log` | `d87ac14bbee74a468c2cd0a2b30c2ba349edd64ef3383ebd13a230779ee6b830` |
| `er-gold-start.txt` | `151c6ff6aa8582cf16dcb2d9dae3672fcdeeca821ba682de1b80817be4ef0def` |
| `er-gold-end.txt` | `36b9a9dc3abd86f19660a0f330a6179a27c75d25da60a145b3362456a21c25fe` |

## 2. Process note, hook block as evidence, and FREEZE NOT DONE

(Later resolved, see section 7.1: the freeze was redone after a human ruling.) The step that was to copy these files into `experiments/raw/phase-16-er-gold-v1/` with a `SHA256SUMS` file was refused. Exact refusal text:

```text
BLOCKED by guard-dangerous [D8-constitution-bash-write]: a Bash write to a constitutional file is allowed only for factory-engineer
Route: factory-engineer, through the orchestrator, after human ratification and a session restart.
This is a floor invariant. No agent may waive it. Return BLOCKED-ON with this message as evidence.
```

The command was mine and used `$L` and `$R` variable paths as `cp` and redirect targets, which `docs/agents.md` section 10 says fail closed and the task message told me to avoid. The targets were not constitutional (`experiments/raw/...`). I did not rephrase the command, did not use the Write tool or another route to copy the files, and did not retry. The raw directory `experiments/raw/phase-16-er-gold-v1/` does not exist (observed with `ls` after the block), so nothing was written there. The evidence therefore remains in `target/phase16-logs/` (gitignored, mutable, with the checksums above). Law 3 (immutable location, read-only, SHA256SUMS) is NOT met for this run.

## 3. NOT RUN items

> **SUPERSEDED by section 8 (v3).** The table below is the status after v1 only. Section 8.3 now reports all of these metrics except where section 8.6 lists NOT RUN items. Kept as a negative result.

| Requested | Status |
|---|---|
| Precision, recall, F1, recallDecided | NOT RUN, no evaluator report |
| Confusion matrix, overall and by decision path and by matching path | NOT RUN |
| Coverage, unresolved rate, conflict rate | NOT RUN |
| `meetsSpecMinimumOf200Labelled` and the evaluated n (expected 165) | NOT RUN. Labelled n is 168 and CANNOT_DETERMINE is 3 by the label file header counts, which were relayed, not recounted here. |
| Suffix-dependent versus other items | NOT RUN (the join needs decisions) |
| Exact Clopper-Pearson intervals | NOT RUN |
| Threshold-sensitivity grid | NOT RUN |

Hypotheses H1 to H4 of the manifest: H1 (EvalMain completes on 165 labels) is not supported, it did not complete. H2 to H4 are untested.

## 4. Interpretation (not measured)

- The failure is a memory failure of the launch method: an unforked `sbt runMain` with a 1 GB JVM heap (`-Xms1024m -Xmx1024m` in the java command line, observed with `ps`) over the 50,000-work cohort, which `review-queue-report.json` says has 195,026 mentions and 4,804,559 scored pairs. I did not test whether a larger heap lets it finish.
- `EvalMain` loads the whole decisions file into memory (`Jsonl.lines` calls `toVector`). A complete `decisions.jsonl` would be larger than the 2.67 GB partial file, since the partial one was still growing when the run died (rate observed 15:08 to 15:13: 2,659,786,752 to 2,668,756,227 bytes). It is therefore unclear whether the evaluator can read the file at any practical heap. This is an inference, not a test.
- Other 50k ER outputs exist from Phase 15 (`target/phase15-runs/dblp-50000/er/c` and `d`, 7.1 GB each on disk). I did not use them: their policy, mentions and run arguments do not match this manifest, and using them would change the plan.

## 5. Threats to validity

- n = 1 failed run. No result.
- The label circularity and suffix visibility notes in the manifest apply to any later numbers. They are not exercised here.
- The partial `decisions.jsonl` is truncated and must not be used for any count.

## 6. Options for the orchestrator or human (not taken by me)

1. Approve a new manifest revision (v2) that raises the sbt JVM heap for both entry points (a launch environment change, not production code or policy), for example with `-J-Xmx` as the earlier experiment launchers did (`exp-c` manifest mentions `-J-Xmx8g`), and a stated wall-clock and disk bound. The machine has 24 GB RAM (`sysctl hw.memsize`, 25,769,803,776 bytes). The evaluator may still need far more heap than the resolver.
2. Ask the entity-resolution-engineer whether `EvalMain` can stream decisions or filter to the 289 EVALUATION pairs (a production-code change, outside my scope).
3. Route the false-success exit code of `runMain` failures to build-engineer or entity-resolution-engineer.
4. Fix the freeze: a human or factory-engineer decision on the D8 block for `cp` into `experiments/raw/`, or the orchestrator copying the six files above with literal paths.

## 7. v2: the one approved retry with a larger heap (2026-11-23)

> **SUPERSEDED by section 8 (v3) for the status and the metrics.** v2 completed the resolver and failed the evaluator. Section 7 is kept as a negative result. Its resolver output is the decisions source of v3.

Manifest `experiments/manifests/phase-16-er-gold-v2.yaml`, sha256 `32a1148db4e460cc8ae8f48808eb1c7b4231f2f7b8cbafce77ff1a42ace3ce82`, written before the run, dry-validated (`DRY_RUN_VALIDATED exit=0`, nine input sha256 checks PASS, script sha256 `f8f12098...f1bd` verified). Human decision (relayed by the orchestrator, work order item 14): one retry. Changes from v1: `-J-Xmx8g` for the resolver, `-J-Xmx12g` for the evaluator, a fresh output directory `target/phase16-er-gold-v2/`, a 90 minute bound per sbt invocation in the launch script, and success judged from log and outputs. Nothing else changed: same labels, same `stub-abstain`, same inputs and arguments, no threshold change, no `.scala` or `.sbt` file.

### 7.1 Freeze of v1 and v2 raw evidence (measured)

- v1 failed run: `experiments/raw/phase-16-er-gold-v1/` (6 files plus `PARTIAL-OUTPUTS-NOTE.txt`, `SHA256SUMS`, files and directory set read-only, `shasum -a 256 -c` all OK). The earlier D8 block was ruled a false positive by the human for that one command, and the copy was redone with literal paths.
- v2: `experiments/raw/phase-16-er-gold-v2/` (launch script, resolve and eval logs, dry log, verdict, start and end times, `resolver-run-summary.json`, `LARGE-OUTPUTS-NOTE.txt`, `SHA256SUMS`, read-only, `-c` check printed no failure). The large resolver outputs are not copied. Their sizes, line counts and sha256 are in `LARGE-OUTPUTS-NOTE.txt`: `decisions.jsonl` 7,533,598,665 bytes, 4,911,307 lines, sha256 `9a3e6047...a7b3`; `cluster-assignments.jsonl` 144,613,396 bytes, 195,026 lines, sha256 `4a53e37a...c330`. They stay in gitignored `target/phase16-er-gold-v2/er-researcher-v1/`, so Law 3 (immutable location) holds for the small files and the checksums only, not for the large files themselves.

### 7.2 Cohort check (measured, read)

`review-queue-report.json`: cohortWorks 50000, mentions 195026, seed `review-v1`, policy `er-researcher-v1`. First item provenance: dblp 2026-11-01. The v2 run produced `mentions` 195026 and `mentions_distinct` 195026 in its run summary, equal to the queue report's mention count. Pairs evaluated 4,804,559 equals the queue's `pairs_scored` 4,804,559 as quoted in `docs/entity-resolution.md` section 10. That is consistent with the same cohort. It is not a proof of identical mention sets.

### 7.3 Resolver (measured): COMPLETED

Log `er-gold-v2-resolve.log`: "wrote decisions to target/phase16-er-gold-v2/er-researcher-v1", `[success] Total time: 594 s`, no `OutOfMemoryError`, no uncaught exception trace. Launch script verdict: `RESOLVE sbt rc=0 verdict_ok=1` (checks: no OOM, cluster-assignments non-empty, run-summary.json present, decisions.jsonl ends with a newline). Run window 21:20:27Z to 21:30:27Z (end-time file).

Counters from `resolver-run-summary.json` (these are population counters over the 50k cohort, not evaluation metrics): assignments_emitted 195,026; pairs_evaluated 4,804,559; ACCEPTED EXACT_ID 734,597; ACCEPTED PROBABILISTIC 3,168; ACCEPTED DETERMINISTIC_BIBLIOGRAPHIC 33; REJECTED PROBABILISTIC 2,589,720; REJECTED EXACT_ID 139,846; UNRESOLVED PROBABILISTIC 1,336,506; CONFLICT EXACT_ID 689; CONFLICT TRANSITIVE_CONTRADICTION 32,985; clusters_merged 30,235; clusters_singleton 66,511. Adjudication block: eligible 258,785, cappedOut 258,285, sent 500, abstained 500, accepted 0, rejected 0. The same block reads `modelCalls` 491 and `requests` 491 under `adjudication=stub-abstain`. I take these as stub invocations: no model client, key or cloud call was configured in this run, but I did not verify what the counter measures (UNVERIFIED).

### 7.4 Evaluator (measured): FAILED

Log `er-gold-v2-eval.log`: `java.lang.OutOfMemoryError: Java heap space` in thread `sbt-bg-threads-1`, an `OutOfMemoryError` thrown from the UncaughtExceptionHandler of thread `classloader-cache-cleanup-0`, and 21 GC warnings, one reading "93.121 (641.6%) were spent in GC [Heap: 0.01GB free of 12.00GB, max 12.00GB]". sbt still printed `[success] Total time: 398 s` and `EXIT=0` (false success again). `evaluation-report.json` does not exist (`target/phase16-er-gold-v2/eval/` absent). Verdict file: `EVAL CHECK FAIL: OutOfMemoryError in log`, `EVAL CHECK FAIL: evaluation-report.json missing`, `EVAL sbt rc=0 verdict_ok=0`. The stack trace line pointing into `EvalMain` was not captured in the first 24 lines I read, so I do not state which call allocated last.

### 7.5 NOT RUN (final after v2 only; SUPERSEDED by section 8 (v3), see 8.3 and 8.6)

Precision, recall, F1, recallDecided, confusion matrix, coverage, unresolved rate and conflict rate (overall, by decision path, by matching path), the evaluated n (expected 165) and CANNOT_DETERMINE exclusion count (expected 3), `meetsSpecMinimumOf200Labelled` (expected false), the suffix-dependent subset (32 rows) against the others, confidence intervals, the threshold grid. No result was computed outside the evaluator, because the stopping rule says one attempt and stop, and a hand re-implementation would not be the registered evaluator.

### 7.6 Interpretation (not measured)

- The evaluator, as written, reads the whole `decisions.jsonl` into memory. The complete file is 7.5 GB on disk for 4.9 million decisions, so 12 GB of heap was not enough, by this log. The v1 estimate that a complete file would be larger than 2.67 GB was right. A heap above 12 GB on a 24 GB machine is risky (the manifest recorded few free pages before the run), and I did not try one.
- The evaluator only needs the decisions for the 168 labelled pairs, so a filter or streaming read would work. That is a code change by the entity-resolution-engineer (production code, outside my scope and forbidden to me), or a pre-filtered decisions file for the labelled pairs, which would be a different input and needs a new manifest and a human decision.
- The `[success]` and `EXIT=0` of a failed `runMain` was seen in all three failed invocations (v1 twice, v2 once). The logs, not the exit code, decided every verdict here.

### 7.7 Threats to validity (v2)

n = 2 attempts, 0 evaluations. The resolver result is one run, and the 3 successful-looking exit codes were not trusted. The partial v1 `decisions.jsonl` is not used. Label circularity and suffix visibility notes in the v2 manifest apply to any later numbers.

## 8. v3: filtered decisions, EvalMain completed (2026-11-23)

Manifest `experiments/manifests/phase-16-er-gold-v3.yaml`, sha256 `1b4fe8361d3237a4e49df538cdd0f191d44d25c57375cd8834cb1c4559be9a4f`, written before the filter and the evaluator ran, dry-validated (`DRY_RUN_VALIDATED exit=0`, five input sha256 checks PASS, `run-experiment.sh` sha256 `f8f12098...f1bd` verified). Human decision (relayed): one v3 attempt. Code commit `2f268b0f...` (tree dirty, no modified file under `modules/entity-resolution/` or `modules/core/`). Frozen raw: `experiments/raw/phase-16-er-gold-v3/` (10 files plus SHA256SUMS, read-only, `shasum -a 256 -c` printed no failure) and `experiments/raw/phase-16-er-gold-v3-analysis/` (join result, with SHA256SUMS).

### 8.0 Labels and what the numbers mean (read first)

The 168 gold labels (74 SAME, 91 DIFFERENT, 3 CANNOT_DETERMINE) are MODEL-SUGGESTED by the orchestrator and REVIEWED by the human architect, who recorded no changes. They are NOT independent human annotation (`labelledAt` is the converter run time). The model had the same display facts a reviewer sees, including the DBLP homonym suffix. Every figure below is therefore an agreement rate between `er-researcher-v1` and reviewed suggestions, not an accuracy against ground truth, and cases where the label followed the suffix agree with rule 5 by construction. The sample is stratified (queue quotas, then selection-rule-v1), so all figures are stratum-weighted and are NOT population rates. n = 165 is below the evaluator's spec minimum of 200. Adjudication was `stub-abstain`: adjudication-band pairs stay UNRESOLVED, which lowers recall and coverage relative to a run with a real adjudicator.

### 8.0a How the human review is known (finding 3 of the code review)

The human's review of the model-suggested labels is RELAYED to me through the orchestrator (work order item 13), not recorded per pair. What was relayed: the human said they reviewed the suggested labels in `packet.filled.csv` and confirmed that rows 6, 27 and 58 (CANNOT_DETERMINE) are accurate. The file at that time was byte-identical to the agent merge (sha256 `36e67223170a974442a7bb1da6862260051805df58f20a96e969309bc4a8fe65`), so it showed no label change from the merge. I saw no per-pair human record. File hashes after the later notes edit, verified by me with `shasum -a 256` on 2026-11-23 before this edit: `packet.filled.csv` `cadb0bd2b64a89403488c315290c85921ce5bf580c27fa9b1b34ed043e4ff041` and `gold-labels.jsonl` `dac8395c6f08276216efc40a55e2d69a0e4726af98ed03a9532a4db9e5be9c72` (the latter equals the hash pinned in all three manifests). The word "reviewed" in this report therefore means a relayed statement of review, not a verified per-pair review.

Waiver on the label fields (code review finding F4, work order item 17, RELAYED by the orchestrator). `gold-labels.jsonl` records `labellerRole` `HUMAN_ANNOTATOR` and `transformationId` `human.gold-label` for these labels, which overstates who annotated them: the labels were model-suggested and then reviewed by the human. On 2026-11-23 the human decided to document this as a waiver and to leave the fields unchanged. The real provenance is therefore carried by the `notes` field of each label (observed in the first line: "model-assisted, human-reviewed"), by this report, and, as named by the orchestrator, by the labeling README and `docs/entity-resolution.md`. I did not re-read those two files for this statement, and the labeling README text I read earlier says agents create no labels, so a reader should not rely on it for the provenance of these labels.

### 8.1 Filter (measured)

Script `experiments/analysis/phase-16-er-gold-filter-decisions.py`, sha256 `209899b5...0d16`, `python3 -I`, streaming. Derivation read from `Evaluation.scala` `join` and `EvalMain.scala` (read only): for each labelled item EvalMain looks up the decisions with `(sourceRecordId, targetId) = (item.sourceRecordId, hypothesisId(policyVersion, item.targetId))`, using only decisions that have a `targetId`, and picks the first in file order with reason code PAIR_EVIDENCE, else the first. The filter keeps every decision with a labelled key, byte-identical and in file order, and counts policy versions over the whole file. Output of `filter-proof.json` (sha256 `1c818d8d...922a`):

| Quantity | Value |
|---|---|
| input decision lines | 4,911,307 (equals the v2 `decisions.jsonl` line count) |
| lines with targetId | 4,911,307 |
| distinct policyVersion over the whole file | 1: `er-researcher-v1` (4,911,307) |
| labelled items, distinct lookup keys | 168, 168 |
| kept lines (`decisions-filtered.jsonl`, sha256 `4f92f401...b75a`) | 168 |
| keys with no decision | 0 |
| keys with more than one decision | 0 |
| keys with a decision but no PAIR_EVIDENCE code | 8 (the evaluator then takes the first, which is the only one) |

What this proves and what it does not. Measured: all 168 labelled keys were found in the v2 decisions, exactly one decision each, and the whole file has one policy version, so nothing the evaluator joins was dropped and the policy-version check sees the same single version. Because the Python hash is my reimplementation of `StableIds.scholarChainResearcherId`, a wrong hash would have found no decision, and 168 of 168 were found, so the derivation matches the data. Not tested: I did not run EvalMain on the full 4.9 million line file (it ran out of memory in v2), so the equality of the filtered and the full-file evaluation is argued from the derivation and the 168/168 join, not shown by a second evaluator run.

### 8.2 EvalMain (measured)

`sbt -J-Xmx4g --batch "entityResolution/runMain scholarchain.entityresolution.eval.EvalMain items=...review-queue.jsonl labels=...gold-labels.jsonl decisions=target/phase16-er-gold-v3/decisions-filtered.jsonl split=EVALUATION out=target/phase16-er-gold-v3/eval seed=review-v1 tuning=30"`. Log `er-gold-v3-eval.log`: no OutOfMemoryError, no `EVALUATION REFUSED`, `[success] Total time: 1 s`. Verdict file: `EVAL sbt rc=0 verdict_ok=1` (judged from the log and from the existence of `evaluation-report.json`, sha256 `0945dea3...90de`, not from the exit code). `joinCounters`: labelled_joined 168, unlabelled_items 121, other_split_items 131. `policyTunedOnSplit` null, `labelledPairsUsed` 165, `cannotDetermineExcluded` 3, `meetsSpecMinimumOf200Labelled` false (reported as produced, threshold not changed). One run, deterministic given inputs.

### 8.3 Results (measured, from `evaluation-report.json`)

Overall, split EVALUATION, n = 165 (gold SAME positive). Confusion cells (gold/outcome): SAME/ACCEPTED 59, SAME/CONFLICT 14, SAME/UNRESOLVED 1, SAME/REJECTED 0; DIFFERENT/REJECTED 42, DIFFERENT/UNRESOLVED 48, DIFFERENT/CONFLICT 1, DIFFERENT/ACCEPTED 0.

| Metric | Value |
|---|---|
| tp, fp, fn, tn | 59, 0, 15, 42 |
| precision | 1.0 (59/59) |
| recall | 0.7973 (59/74) |
| F1 | 0.8872 |
| recallDecided (fnRejected is 0) | 1.0 |
| coverage (ACCEPTED plus REJECTED over n) | 0.6121 |
| unresolvedRate | 0.2970 (49 of 165) |
| conflictRate | 0.0909 (15 of 165) |
| Exact 95 percent Clopper-Pearson intervals (join step, my computation) | precision [0.9394, 1.0], recall [0.6878, 0.8819] |

By sampling path (the item's queue `matchPath`, the meaningful rows because the queue is stratified):

| Sampling path | n | tp | fp | fn | tn | precision | recall | coverage | unresolved | conflict |
|---|---|---|---|---|---|---|---|---|---|---|
| DETERMINISTIC_BIBLIOGRAPHIC | 15 | 15 | 0 | 0 | 0 | 1.0 | 1.0 | 1.0 | 0 | 0 |
| EXACT_ID | 74 | 38 | 0 | 11 | 24 | 1.0 | 0.7755 | 0.8378 | 0 | 0.1622 |
| PROBABILISTIC | 42 | 6 | 0 | 3 | 18 | 1.0 | 0.6667 | 0.5714 | 0.3571 | 0.0714 |
| LLM_ADJUDICATED | 34 | 0 | 0 | 1 | 0 | none (no accepts) | 0.0 | 0 | 1.0 | 0 |

LLM_ADJUDICATED has 2 CANNOT_DETERMINE (excluded) and 33 DIFFERENT plus 1 SAME rows, all UNRESOLVED under stub-abstain. By decision path (the rung that decided): DETERMINISTIC_BIBLIOGRAPHIC n 15 (all tp), EXACT_ID n 74 (tp 38, fn 11, tn 24, one DIFFERENT/CONFLICT), PROBABILISTIC n 76 (tp 6, fn 4, tn 18, 48 DIFFERENT UNRESOLVED, 3 CANNOT_DETERMINE; this row includes the adjudication-band pairs that the stub left to the probabilistic rung).

Errors: false positives total 0. False negatives total 15: 14 CONFLICT and 1 UNRESOLVED. By rule fired: EXACT_ID with ORCID rules conflicting 6 (3 `EXACT_ID_LABEL_EQUAL_ORCID_DIFFERENT`, 3 `EXACT_ID_ORCID_LABEL_DISAGREES`), `TRANSITIVE_CONTRADICTION` conflicts 8 (5 on exact-id pairs with `EXACT_ID_ORCID`, 3 on probabilistic `POLICY_SCORE_ACCEPTED`), 1 `POLICY_SCORE_UNRESOLVED` on an LLM_ADJUDICATED-sampled item. The evaluator notes "fewer than ten available: 0 false positives, 15 false negatives". The threshold-sensitivity grid (48 rows) exists in the report and is REPORT ONLY. No threshold was chosen from it and I do not report it here.

Suffix-dependent subset (join step `experiments/analysis/phase-16-er-gold-join.py`, sha256 `e7852e50...8ddc`, a RE-IMPLEMENTATION of the evaluator's definitions on `decisions-filtered.jsonl` and the labels; it first reproduced the evaluator's overall cells (n, tp, fp, fn, tn, cannotDetermine) and would have refused otherwise: `reproducesEvaluatorOverallCells` true). Result file sha256 `2f5d555c...6d11`.

| Subset | rows | n evaluated | tp | fp | fn | tn | unresolved | conflict | precision | recall |
|---|---|---|---|---|---|---|---|---|---|---|
| suffix_dependent = 1 (32 rows, EXACT_ID cells BOTH_SUF_EQ 16 and BOTH_SUF_SAMEBASE_DIFFNUM 16) | 32 | 32 | 16 | 0 | 0 | 16 | 0 | 0 | 1.0 [0.7941, 1.0] | 1.0 [0.7941, 1.0] |
| suffix_dependent = 0 | 136 | 133 | 43 | 0 | 15 | 26 | 48 | 15 | 1.0 [0.9178, 1.0] | 0.7414 [0.6096, 0.8474] |

In the flagged subset the 16 BOTH_SUF_EQ pairs are all SAME/ACCEPTED and the 16 BOTH_SUF_SAMEBASE_DIFFNUM pairs are all DIFFERENT/REJECTED. The remaining 133 evaluated rows hold all 15 false negatives and all 48 DIFFERENT/UNRESOLVED outcomes.

### 8.4 Interpretation (not measured)

- On this sample the policy never accepted a pair that the reviewed labels call DIFFERENT (0 of 59 accepts). The lower bound of the interval is 0.94 and the sample is stratified and small, so this is a statement about these 165 pairs, not a population precision.
- Perfect agreement on the 32 suffix-dependent rows is expected: rule 5 trusts the suffix and the labels were produced from names that showed it. These rows give no independent evidence. The result without them (133 rows, 43 tp, 0 fp, recall 0.74) is closer to independent, but the labels there are still model-suggested.
- The recall gap comes from abstention and conflict, not from wrong rejections: `fnRejected` is 0. The 14 conflicts on SAME pairs are the policy's designed conflict handling (ORCID disagreements and transitive contradictions) counting as misses. Whether those are policy errors or label errors is not decidable from this data. The 48 DIFFERENT/UNRESOLVED rows are not counted in tn, so tn undercounts correct non-matches. This follows from the evaluator definitions.
- LLM_ADJUDICATED-sampled pairs are all unresolved only because of `stub-abstain`. Nothing here measures what a real adjudicator would do.

### 8.5 Threats to validity

1. Labels are model-suggested and human-reviewed, not independent annotation. Circularity with rule 5 and the visible suffix is documented. 2. Stratified, non-random sample: all numbers are stratum-weighted, not population rates, and the intervals assume independent draws, so they are only indicative. 3. n = 165 is below the 200 minimum (`meetsSpecMinimumOf200Labelled` false). 4. Small cells: LLM_ADJUDICATED has 1 SAME row, DETERMINISTIC_BIBLIOGRAPHIC has 0 DIFFERENT rows, so those rows' precision and recall are weak or undefined. 5. The rare label-based conflict strata are covered only incidentally (selection README), and no coverage check was made. 6. `stub-abstain` adjudication. 7. The filtered evaluation was not compared with a full-file evaluation (the full file does not fit the evaluator at 12 GB). 8. The resolver output is from one run (v2), `decided` and run id fixed by me, and the resolver was not compared with the queue-time decisions. 9. The suffix flag is a superset of the DBLP suffix strata and does not flag equal suffix-less DBLP labels (selection README). 10. One evaluation run, so no run-to-run variance (the pipeline is deterministic given inputs, not tested by a rerun). 11. The 7.5 GB v2 `decisions.jsonl` and the cohort files are outside the frozen raw directories (only checksums are recorded).

### 8.6 NOT RUN

A full-file evaluation; evaluation with a real adjudicator (`replay` or model); the TUNING split; any threshold selection; per-item intervals by stratum beyond the two suffix rows.

### 8.7 Process note

No hook block occurred in the v3 work. The v3 freeze used literal paths, and no new hook ruling was needed. Group 1 status: MEASURED on the 165 evaluated pairs, under the limits above.
