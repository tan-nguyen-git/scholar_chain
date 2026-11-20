# exp-c local scalability: results v1

LABEL: SCALABILITY ON ONE MACHINE (speedup versus task threads N in `master=local[N]` on one laptop). This is NOT cloud elasticity. No dynamic scale-out or scale-in, no managed scaling, no cluster, no node start-up, no cloud, and no EMR result was measured here. The numbers do not transfer to EMR.

Author: experiment-engineer. Status: results record of a completed campaign (13 valid timed runs, 1 aborted run kept, 11 determinism comparisons). Every number below is either read from the raw files named in the tables (OBSERVED), computed from those numbers with the formula stated (COMPUTED), or marked INFERRED, ASSUMED or UNVERIFIED.

## 1. Purpose

Answer the manifest question: how does the wall time of one run of the S06 analytics job (`scholarchain.spark.AnalyticsMain`) change when only N varies, with code, inputs, heap defaults and partition settings held fixed (strong scaling, fixed problem size per cohort). It is a substitute measurement for the cloud elasticity experiment B, which is not replaced by this one.

## 2. Method

| Item | Value | Source |
|---|---|---|
| Manifest | `experiments/manifests/exp-c-local-scalability-v1.yaml`, revision 2, sha256 `95d474903f6120fc70335316c69df1ea56989fcadecb8bc05c0e0f1502180916` | approval record `target/phase15-logs/exp-c-approval-2026-11-19.md`; I also recomputed it with shasum today and it matches (OBSERVED) |
| Approval | Human, chat answer "Approve and commit (Recommended)", recorded by the orchestrator. Scope: required grid only, 13 timed runs, earlier default heap, pre-registered decision rules confirmed | approval record |
| Production commit | `code=27e1c2b0eae5035f00850ed3968d3f237a385c19` in every run record | `run-records.jsonl` field `code` (OBSERVED) |
| Code check | Code equivalence to `a4d6099` (full check passed, `check-13.log` EXIT=0) was accepted by the human at approval. No `sbt check` was run on 27e1c2b itself. I did not re-read `check-13.log` | approval record, manifest `production_commit` |
| Repository state at the runs | First setup record: HEAD 27e1c2b, 0 dirty lines. Resume setup record (before N8-r1b, i.e. for runs 5b to 13): HEAD `807cdd5`, 1 dirty file (`docs/emr-elasticity-attempt-2026-11.md`), `scala_diff_files_manifest_form` 0 | `campaign-records.jsonl` (OBSERVED) |
| Machine | 14 cores (10 performance, 4 efficiency), 24 GiB, macOS arm64, Java 17.0.20.1, Spark 4.1.1 | manifest `machine_facts_observed` (sysctl, observed by the manifest author) |
| Inputs | dblp 2026-11-01 nested cohorts 10,000 and 50,000 publications. Spark inputs pinned by sha256 (4 values); the runner rechecked each pin before and after each cohort and all 5 recheck records (10k before, 10k resume-before, 10k after, 50k before, 50k after) printed `match: true` | `campaign-records.jsonl` records of type `pin_recheck` (OBSERVED) |
| Grid | 10k: N in {1, 2, 4, 8, 14}, 2 repetitions. 50k: N in {4, 8, 14}, 1 repetition. N=10 not run, 50k N=1 and N=2 not run (human decisions D1, D2) | manifest, run records |
| Run order | Sequential, randomized once with seed 20261119: 10k r1 order 4,14,1,2,8; 10k r2 order 4,1,2,8,14; 50k order 14,4,8 | `campaign-records.jsonl` record `setup` |
| Run ids | One fixed id per cohort: 10k `run-f15c0000-0610-4000-8000-000000000610`, 50k `run-f15c0000-0650-4000-8000-000000000650` (so the run id alone does not identify a run; the out directory does) | manifest `run_id_rule`, run records |
| Metrics | `wall_seconds` (runner wall clock) and `spark_context_uptime_ms` (job log line). Also `/usr/bin/time -l` user, sys, max RSS | run records |
| Determinism tool | `CmpParquet.java`, an UNTRACKED scratch tool under git-ignored `target/phase15-logs/cmp/` (a tracked version is a test-engineer follow-up). sha256 of source `ad449b38fa4009d44bcc0869ef2b6beeb8edf49addb71a8fd3c33dd87599492e`, class `96fbe13bdcbbdb18c5980104b0b06c00a1dbf0426881ac05b0dd0f3e739c9602` | `target/phase15-logs/exp-c/cmp-tool-sha256.txt` |
| Analysis helper | `experiments/analysis/exp-c-results-analysis.py` (read-only; not a registered script; run with `python3 -I`). Its output: `experiments/analysis/exp-c-results-analysis.out` | I ran it on 2026-11-19 |

Aborted run: run 5 (10k, N=8, r1) was stopped by the campaign guard with reason `on_battery` (exit 143) after 270 s. It is kept and is not a timing. The human decided a retry; it ran as `N8-r1b` with a new out directory. Raw: `run-records.jsonl` record with `aborted: true`, plus the `attempt_note` record in `campaign-records.jsonl`, `scale-10k-N8-r1.log`, `campaign.log`. `N8-r1b` ran after the whole first block (it started at 16:52:47Z, while N4-r2 was next in the plan), so it is repetition 1 of N=8 only in name.

## 3. Observed results

### 3.1 Timed runs (all 13 valid runs, all exit 0, all `aborted: false`, all `no_invariant_failures_line: true`, `nonzero_violation_counters: 0`; `counter_works` 10000 at 10k and 50000 at 50k)

Source for every row: `target/phase15-logs/exp-c/run-records.jsonl`. Listed in time order.

| Start (UTC) | Cohort | N | Rep | wall_seconds | uptime_ms | user s | sys s | max RSS GB |
|---|---|---|---|---|---|---|---|---|
| 16:03:08 | 10k | 4 | 1 | 406 | 390768 | 811.56 | 333.05 | 4.74 |
| 16:10:05 | 10k | 14 | 1 | 526 | 514548 | 871.02 | 1322.14 | 5.01 |
| 16:19:03 | 10k | 1 | 1 | 661 | 642965 | 761.00 | 217.98 | 4.72 |
| 16:30:14 | 10k | 2 | 1 | 481 | 468295 | 778.73 | 243.58 | 4.42 |
| 16:52:47 | 10k | 8 | 1b (retry) | 495 | 482228 | 796.86 | 822.12 | 4.81 |
| 17:01:14 | 10k | 4 | 2 | 435 | 417028 | 821.56 | 353.60 | 4.35 |
| 17:08:41 | 10k | 1 | 2 | 660 | 653037 | 760.35 | 231.28 | 4.25 |
| 17:19:52 | 10k | 2 | 2 | 496 | 482106 | 900.25 | 246.65 | 4.44 |
| 17:28:20 | 10k | 8 | 2 | 375 | 367403 | 781.81 | 623.83 | 5.40 |
| 17:34:47 | 10k | 14 | 2 | 421 | 404459 | 782.57 | 1200.24 | 5.60 |
| 17:42:02 | 50k | 14 | 1 | 1667 | 1651287 | 3894.15 | 4643.83 | 5.30 |
| 18:10:08 | 50k | 4 | 1 | 1621 | 1602011 | 3495.45 | 850.09 | 5.44 |
| 18:37:25 | 50k | 8 | 1 | 1501 | 1488844 | 3497.25 | 1980.70 | 5.51 |

Campaign: elapsed 7801 s for the resumed part (CAMPAIGN END code=0), campaign.log first part elapsed 2403 s before the abort (`campaign.log`, `campaign-resume.log`).

### 3.2 Speedup and efficiency, 10k cohort (n = 2 per cell)

Formulas (from the manifest): T(N) = mean of `wall_seconds` of the kept repetitions; S(N) = T(1) / T(N); E(N) = S(N) / N. The S range is min(T(1)) / max(T(N)) to max(T(1)) / min(T(N)). All COMPUTED from 3.1.

| N | wall_seconds (r1, r2) | T(N) mean | S(N) | S range | E(N) |
|---|---|---|---|---|---|
| 1 | 661, 660 | 660.5 | 1.000 | 0.998 to 1.002 | 1.000 |
| 2 | 481, 496 | 488.5 | 1.352 | 1.331 to 1.374 | 0.676 |
| 4 | 406, 435 | 420.5 | 1.571 | 1.517 to 1.628 | 0.393 |
| 8 | 495 (retry), 375 | 435.0 | 1.518 | 1.333 to 1.763 | 0.190 |
| 14 | 526, 421 | 473.5 | 1.395 | 1.255 to 1.570 | 0.100 |

The same calculation on `spark_context_uptime_ms` gives S(2) 1.364, S(4) 1.604, S(8) 1.525, S(14) 1.410 (`experiments/analysis/exp-c-results-analysis.out`). The conclusions below are the same on either metric.

Spread between the two repetitions of one cell: N=1 0.2 percent, N=2 3.1, N=4 7.1, N=8 32.0 (375 to 495), N=14 25.0 (421 to 526), computed as (max - min) / min. The manifest recorded an earlier spread of about 31 percent between identical settings (585 s and 406 s at local[*]).

Sys CPU seconds (OBSERVED, 3.1): about 220 to 230 at N=1, about 245 at N=2, about 335 to 355 at N=4, 620 to 820 at N=8, 1200 to 1320 at N=14, while user seconds stayed between 760 and 900. The cause of the growth in sys time is not established (no profiling was done).

### 3.3 50k cohort (n = 1 per cell, N=1 and N=2 not run)

Only S4(N) = T(4) / T(N) is defined (manifest). E(N) = S(N) / N is NOT available for 50k and is not reported. For comparison, the 10k S4(N) is computed from the 10k means above.

| N | wall_seconds | S4(N) 50k | S4(N) 10k (means) |
|---|---|---|---|
| 4 | 1621 | 1.000 | 1.000 |
| 8 | 1501 | 1.080 | 0.967 (420.5 / 435.0) |
| 14 | 1667 | 0.972 | 0.888 (420.5 / 473.5) |

The 50k difference between N=4 and N=8 is 7.4 percent of T(4) from single runs. At 10k the two repetitions of one N=8 cell differed by 32 percent, so a 7.4 percent difference at n=1 is not distinguishable from run-to-run variation (manifest `summary`: a difference below the observed repetition spread is not reported as a difference).

### 3.4 Determinism (11 comparisons against the N=14 repetition-1 run of the same cohort)

Source: `target/phase15-logs/exp-c/cmp-all.log` (11 lines, all `rc=0`, `CMP_EXIT=0`) and the 11 files `cmp-scale-<cohort>-<run>-vs-N14-r1.log`. Each compares 259 output datasets. `multisetEqual` counts datasets with equal row multisets.

| Comparison | datasets | multisetEqual | mismatch | sameRowOrder | rows |
|---|---|---|---|---|---|
| 10k N1-r1 | 259 | 247 | 12 | 148 | 343253 |
| 10k N1-r2 | 259 | 247 | 12 | 148 | 343253 |
| 10k N2-r1 | 259 | 251 | 8 | 180 | 343253 |
| 10k N2-r2 | 259 | 251 | 8 | 180 | 343253 |
| 10k N4-r1 | 259 | 249 | 10 | 181 | 343253 |
| 10k N4-r2 | 259 | 249 | 10 | 181 | 343253 |
| 10k N8-r1b | 259 | 249 | 10 | 189 | 343253 |
| 10k N8-r2 | 259 | 259 | 0 | 201 | 343253 |
| 10k N14-r2 | 259 | 253 | 6 | 253 | 343253 |
| 50k N4-r1 | 259 | 244 | 15 | 90 | 2421129 |
| 50k N8-r1 | 259 | 244 | 15 | 90 | 2421129 |

OBSERVED: 10 of the 11 comparisons have at least one mismatching dataset; only 10k N8-r2 is fully equal. The total is 106 mismatching datasets (76 at 10k, 30 at 50k). All 106 are `temporal-summary` datasets with exactly one row on each side (`countA=1 countB=1`), schemas equal. I parsed the printed A and B rows of all 106 mismatches (`experiments/analysis/exp-c-results-analysis.py`): in every one, all fields are identical except float-valued fields, and the largest relative float difference is 7.34e-15 (10k: 8.7e-16; 50k: 7.3e-15). Example from `cmp-scale-10k-N14-r2-vs-N14-r1.log`: `meanComponentOverlap` 0.3107912087912088 versus 0.31079120879120875. Even the N=14 repetition 2 differs from the N=14 repetition 1 (6 datasets), so the difference appears between two runs with the same N and is not tied to N. The reference run itself (N14-r1) is the one every comparison is made against, so the mismatch counts depend on that choice (INFERRED: N14-r1 may be the outlier, since the N=1, N=2 and N=4 pairs of repetitions have the same counts and N8-r2 is fully equal to it; not tested by pairwise comparison).

Strict multiset equality across every N is NOT met. The mismatches are of the floating-point last-digit class, which the pre-registered rule (c) tolerates. The cause (float summation order under different task scheduling) is INFERRED, not tested.

Tool caveat: untracked scratch tool, described in section 2. Comparisons ran sequentially after the timed runs (cmp-all.log started 19:06:17Z and ended 19:23:01Z per its own lines).

## 4. Pre-registered decision rules (manifest `decision_rules`, confirmed by the human before any run, thresholds not changed)

### 10k cohort

| Rule clause | Evidence | Result |
|---|---|---|
| scales (a): E(4) >= 0.5 (S(4) >= 2) | E(4) = 0.393, S(4) = 1.571 (range 1.517 to 1.628) | NOT MET |
| scales (b): ranges of N=1, 2, 4 do not overlap, each larger N faster | N1 [660, 661], N2 [481, 496], N4 [406, 435] | MET |
| scales (c): no run failed determinism beyond the float class | 106 of 106 mismatches float-only | MET |
| limited: S(4) above 1.2 but (a) or (b) not met | S(4) 1.571 > 1.2 and (a) not met | MET |
| limited, saturation clause: ranges of N=8 and N=14 overlap or T(14) > T(8) | N8 [375, 495] and N14 [421, 526] overlap; T(14) 473.5 > T(8) 435.0 | MET (both parts) |
| does_not_scale: S(4) <= 1.2 or T(4) range overlaps T(1) range | S(4) 1.571; N4 [406, 435] versus N1 [660, 661] | NOT MET |

VERDICT 10k: LIMITED (not "scales over the grid", not "does not scale"). Wall time falls from N=1 to N=4 (about 36 percent lower, 660.5 s to 420.5 s), then no further gain: T(8) and T(14) are higher than T(4) by mean, with overlapping ranges.

### 50k cohort

| Rule clause | Evidence | Result |
|---|---|---|
| scales (a), does_not_scale (S(4) clause), size_effect | need S(4) = T(1) / T(4), and N=1 was not run | NOT EVALUABLE |
| scales (b), 4 versus 8 only | T(4) 1621, T(8) 1501, point values do not overlap, 8 faster | formally MET at n = 1; difference (7.4 percent) is below the observed 10k spread, so not reported as a difference |
| limited, saturation clause: T(14) exceeds T(8) | 1667 > 1501 | MET |
| scales (c) determinism | 30 of 30 mismatches float-only | MET |

VERDICT 50k: LIMITED, by the saturation clause only (the class "scales" cannot be granted because clause (a) cannot be evaluated). At n = 1 per cell, no gain from N=4 to N=8 can be distinguished from noise, and N=14 is slower than N=4 and N=8 (by 2.8 percent and 11.1 percent), also at n = 1.

### Hypotheses (predictions, not assumptions)

| Hypothesis | Observation | Status |
|---|---|---|
| H1 speedup: S(4) above 1.5 at both sizes, E falling with N | 10k: S(4) 1.571 (range 1.517 to 1.628), E falls 0.676, 0.393, 0.190, 0.100. 50k: no S(4) against N=1 | supported for 10k only, narrowly at S(4); not testable at 50k |
| H2 saturation beyond about 10 performance cores: S(14) not much above S(8) | 10k S(8) 1.518, S(14) 1.395. 50k S4(8) 1.080, S4(14) 0.972 | consistent with both cohorts, within the noise at 50k (n=1). N=10 not run, so the knee between 8 and 14 is not located, and the gain already stops at N=4 for 10k |
| H3 size effect: 50k S(4) at least that of 10k | S(4) of 50k not available | NOT TESTED |
| H4 multiset equality across every N | 10 of 11 comparisons have float-only mismatches | NOT MET as stated; met within the float class tolerated by rule (c) |

## 5. Limitations

- One shared laptop, one day, one JVM. Other load on the laptop was not measured (the manifest lists it as an uncontrolled confound), and the run records hold no per-run load measurement. Whether anything else ran during the campaign is not known to me.
- n = 2 per 10k cell and n = 1 per 50k cell. No confidence interval is claimed and none can be computed. The N=8 cell spread (32 percent) is as large as the differences being discussed.
- Order effects: runs were sequential from 16:03Z to 19:02Z (about 3 hours, including the gap after the battery abort). Thermal state and cache warmth were not recorded or controlled; the battery abort shows power state did change during the day. The fastest 10k run overall (N8-r2, 375 s) is faster than every N=4 run, which is not explained.
- The N8 repetition 1 is a retry (battery abort) that ran in the second block, not in its randomized position. Both the aborted and the retried records are kept.
- Resumed runs (N8-r1b onward) ran at HEAD 807cdd5 with one dirty docs file, not at 27e1c2b. Scala diff files recorded as 0 against the manifest form. No `sbt check` ran on either commit. These runs share the same `code=` argument.
- JVM heap is the JDK default for the forked job (ASSUMED about a quarter of physical memory, not measured). GC time not measured (no GC logging). `local[N]` limits task threads only; the JVM still sees 14 cores for GC and JIT, so N=1 is not a true single core.
- 14 cores are heterogeneous (10 performance, 4 efficiency). E(14) mixes two core types and is not interpreted as a clean efficiency.
- Shuffle partitions are the Spark default (ASSUMED 200, not read from a log), not tuned per N.
- 50k has no N=1 or N=2 run, so no 50k efficiency and no size-effect test. No N=10. No cohort above 50,000 publications (the 100,000-works target is not covered).
- Determinism tool is untracked; the input and 50k cohort checksums in the manifest were observed by the human and rechecked by the runner, not by me. The manifest's `status` line still says authored_not_approved_not_run because the file is the approved revision and was not edited afterwards.
- Raw-result location: the manifest names `experiments/raw/scholarchain-exp-c-local-scalability-v1/<run id>/` as the immutable location. That directory does not exist. The raw files remain under `target/phase15-logs/exp-c/` (git-ignored, writable, so NOT an immutable location). I computed their sha256 at report time, not at collection time: `experiments/analysis/exp-c-raw-checksums.txt` (60 files; its own sha256 is `601f9de32c46520702a84500e0bfc5b545ff2c6224501b41da6f4f1397420664`). Key hashes: `run-records.jsonl` `743a628ac48fd1a6cdf1ea81070c528ee8803a039faa644756568305869c8b36`, `campaign-records.jsonl` `eacd839492f84d071ac83b1f3936bc8e18ce335b5b4f5e3238044a745f08aecd`, `cmp-all.log` `d0457951c489b5bc18b77454545317077e370c2c1751d2556e9a856a0b01e06e`. Law 3 is therefore met only in part.
- The Spark output directories (0.3 GB per 10k run, 2.2 GB per 50k run) stay under `target/phase15-runs/exp-c/`. I did not read them. The row counts above come from the comparison logs.

## 6. What is NOT established

- Anything about cloud elasticity, EMR, managed scaling, scale-out latency or cost. Nothing here was measured on a cluster.
- That the job scales on other hardware, at other sizes, or with tuned heap or partitions.
- That N=8 or N=14 is slower than N=4 in general. For 10k the means are higher but the ranges overlap; for 50k n = 1.
- The cause of the plateau after N=4 or of the growth in sys time. Both are open (INFERRED candidates: shuffle, disk, memory bandwidth, GC, efficiency cores; none tested).
- Strict bit-for-bit or multiset determinism across N. Float-only differences are observed; their cause is not tested.
- The size effect (H3).

## 7. Reproduction pointers

| What | Path or command |
|---|---|
| Manifest | `experiments/manifests/exp-c-local-scalability-v1.yaml` (sha256 above) |
| Plan | `reports/experiments/elasticity-local-plan-v1.md` |
| Approval record | `target/phase15-logs/exp-c-approval-2026-11-19.md` |
| Run records (13 valid and 1 aborted) | `target/phase15-logs/exp-c/run-records.jsonl` |
| Campaign records (setup, resume, pin rechecks) | `target/phase15-logs/exp-c/campaign-records.jsonl`, `campaign.log`, `campaign-resume.log` |
| Per-run log, counters, state | `target/phase15-logs/exp-c/scale-<10k or 50k>-N<N>-r<R>.{log,counters.txt,state.txt}` |
| Launchers | `target/phase15-logs/exp-c/exp-c-campaign.sh`, `exp-c-campaign-resume.sh`, `exp-c-cmp-launch.sh` (not registered scripts; run by spark-engineer per decision D5) |
| Comparison logs | `target/phase15-logs/exp-c/cmp-all.log`, `cmp-scale-*-vs-N14-r1.log`, `cmp-tool-sha256.txt` |
| Analysis | `python3 -I experiments/analysis/exp-c-results-analysis.py` (reads the files above, writes nothing), output `experiments/analysis/exp-c-results-analysis.out` |
| Checksums | `experiments/analysis/exp-c-raw-checksums.txt` |

I did not run sbt, Spark, any registered script, or any cloud call for this record.

## 8. Next

1. Copy the raw files to the immutable location named in the manifest and record the checksums at that moment (human or orchestrator decision; I can do it on request).
2. test-engineer: track a version of the comparison tool, with a numeric tolerance report for float fields, and add a pairwise comparison of N14-r1 against N14-r2 and others to test whether N14-r1 is the outlier.
3. If the human wants a firmer statement: more repetitions (at least 3 to 5 per cell, N=8 and N=14 first) and the 50k N=1 and N=2 cells, under a new approved manifest revision. Nothing is approved for that today.
4. Keep this result out of any elasticity claim in the final report. Cloud elasticity stays governed by `exp-b-elasticity-v1.yaml` and its own approvals, and the cloud result so far is Stage 0 only (see `reports/experiments/exp-b-stage0-smoke-results-v1.md`).

## Archived raw data (added 2026-11-19)

The small raw record files this report cites were copied to `experiments/raw/exp-c/`: `run-records.jsonl` (20,356 bytes), `campaign-records.jsonl` (3,274), `cmp-all.log` (379), `cmp-tool-sha256.txt` (359). Checksums: `experiments/raw/checksums.sha256` (24 entries now; first verified with 0 failures at 2026-11-20T03:16Z, when it had 23 lines; re-verified by the orchestrator after the last edits of CAPTURE-COMMANDS.txt, REDACTION-LOG.txt and cmp-tool-sha256.txt: `shasum -a 256 -c checksums.sha256` in experiments/raw, zero non-OK lines, all 24 OK; output observed by the orchestrator); capture log `experiments/raw/CAPTURE-COMMANDS.txt`. They were plain copies (no account id found in them; no redaction). Deviation from the manifest: it names `experiments/raw/scholarchain-exp-c-local-scalability-v1/<run id>/` as the immutable location. The files are in `experiments/raw/exp-c/` instead, on the human's instruction; the manifest was not edited.

Not archived and still only under `target/phase15-logs/exp-c/` (writable, git-ignored, not immutable): the per-run Spark logs `scale-*.log` (about 37 to 42 MB each), `*.counters.txt`, `*.state.txt`, `cmp-scale-*-vs-N14-r1.log` (5 to 56 KB each), `campaign.log`, `campaign-resume.log`, the campaign scripts, warmup logs, event logs, parquet outputs and heap dumps. The earlier checksum list `experiments/analysis/exp-c-raw-checksums.txt` covers files at report time.

Immutable status: the four archived files are checksummed and count as immutable only once the human commits them. Statements above that cite the other files rest on files that are not immutable. This supersedes next-step 1 below for those four files only.
