# Local Spark scalability experiment: plan v1 (PROPOSAL, nothing run)

Label: SCALABILITY, speedup versus parallelism on one machine. This is NOT cloud elasticity. Manifest: `experiments/manifests/exp-c-local-scalability-v1.yaml` (status authored_not_approved_not_run, cost 0.0). Author: experiment-engineer, 2026-11-19. Design only: no run, no cloud, no sbt, no script.

## 0. Facts this plan rests on

Observed (read from files or commands on 2026-11-19):

| Id | Fact | Source |
|---|---|---|
| O1 | Earlier local runs used `/usr/bin/time -l sbt -J-Xmx8g "sparkAnalytics/Test/runMain scholarchain.spark.AnalyticsMain exportRoot=... dataset=dblp version=2026-11-01 exportRun=... assignments=<er/c/cluster-assignments.jsonl> out=<dir> identityPolicy=er-researcher-v1 yearlyFrom=2010 yearlyTo=2025 since=2015 code=ef5908e-working-tree-phase15 run=<id> master=local[*]"`, then print `WALL_SECONDS` and `EXIT` | `target/phase15-logs/spark-run.sh` (usage `spark-run.sh <cohort> <out-subdir> <run-suffix>`) |
| O2 | The job runs in a forked JVM (`running (fork) scholarchain.spark.AnalyticsMain`). `-J-Xmx8g` sizes the sbt JVM. `build.sbt` has no `Xmx` (grep); its forked-JVM options are the JDK 17 opens, `-Duser.timezone=UTC`, `-Dfile.encoding=UTF-8` (lines 166 to 217). The forked heap is therefore the JVM default, which I ASSUME is one quarter of 24 GiB, not measured | spark logs, `build.sbt` |
| O3 | Four logged runs, all `master=local[*]`, exit 0: 10k a out `dblp-10000/spark` run `run-f15a0000-0610-...610`, wall 585 s, SparkContext uptime 579,788 ms; 10k b out `dblp-10000/spark-rerun`, same run id, wall 406 s, uptime 401,116 ms; 50k a out `dblp-50000/spark` run `run-f15a0000-0650-...650`, wall 1657 s, uptime 1,651,990 ms; 50k b out `dblp-50000/spark-rerun`, wall 1759 s, uptime 1,754,062 ms | `spark-10000-a.log`, `spark-10000-b.log`, `spark-50000-a.log`, `spark-50000-b.log` |
| O4 | Inputs: `target/phase15-runs/dblp-<N>/hadoop-a/hadoop/v1/export/dataset=dblp/snapshot=2026-11-01/run=run-f15a0000-0310-...310` (10k) and `...-0350-...350` (50k) as `exportRoot`, and `dblp-<N>/er/c/cluster-assignments.jsonl`. `target/` is git-ignored | log headers, `git check-ignore` |
| O5 | Parallelism is set only by the `master=<value>` argument (AnalyticsMain.scala line 70: `kv.get("master").fold(builder)(m => builder.master(m))`; header comment line 28: for local runs only). Shuffle partitions come from `shufflePartitions=<n>` and are set only if passed (AnalyticsRun.scala line 100); the earlier runs did not pass it. Seed defaults to 20261105 (line 55) | source files |
| O6 | Machine: 14 logical and 14 physical cores, 10 performance plus 4 efficiency (perflevel0 and perflevel1), 24 GiB, macOS arm64, AC power at 92 percent, Java 17.0.20.1, Spark 4.1.1, 544 GB free disk | `sysctl`, `pmset`, `java -version`, `df`, log header |
| O7 | `/usr/bin/time -l` totals: 10k user+sys 930+1211 s and 770+1201 s, max RSS 4.84 and 5.79 GB; 50k 3827+4307 s and 3928+4740 s, max RSS 5.25 and 5.31 GB | the four logs |
| O8 | Output goes to `<out>/analytics/v1/...`; sizes 299 MB (10k) and 2.2 GB (50k) per run. Output uses errorifexists (the plan of experiment B F10/F11 context and the earlier practice of a new out per run; I did not re-read the writer code), so every run needs a new, empty `out=` | `du`, `spark-run.sh` use of `$SUB`, exp-b spark settings |
| O9 | Comparison tools: `target/phase15-logs/cmp/CmpParquet.java` (scratch, untracked, `local[4]`, shuffle partitions 16): per dataset directory it compares counts, schema, and multiset equality of rows via `toJSON().exceptAll` in both directions, plus row order. `target/phase15-logs/checksums.sh <spark-out-dir>` prints sha256 of every file under `analytics/v1` with part UUIDs removed. Neither is tracked | those files |
| O10 | Determinism history: `cmp-10000.log` ends `datasets=259 multisetEqual=249 mismatch=10 sameRowOrder=196 rows=343253`; the shown mismatches are single-row `temporal-summary` datasets differing in the last digit of `meanCommunityOverlap` (0.34352547452547455 versus 0.3435254745254745). `cmp-50000.log` ends `datasets=259 multisetEqual=259 mismatch=0 sameRowOrder=242 rows=2421129` | the two logs |

Assumed (not observed): the effective forked heap (about 6 GB), the Spark default of 200 shuffle partitions, T(1) at most the total CPU seconds (planning only), and that the 10 mismatches in O10 are all of the floating-point class (I read only the first three).

## 1. Question

How does the wall time of the S06 analytics job change with the number of local task threads N on one laptop, for fixed inputs, fixed code, fixed heap and fixed partition settings? The result is a speedup and efficiency curve per cohort. It says nothing about dynamic scale-out or scale-in, managed scaling, node start-up or cost, because none of these exists on one machine.

## 2. Hypotheses (pre-registered, predictions only)

H1 speedup at N=4 above 1.5 with efficiency falling as N rises; H2 saturation beyond the 10 performance cores; H3 the 50k cohort speeds up at least as well as 10k; H4 outputs are multiset-equal at every N, with last-digit floating-point differences reported as their own class. Decision rules (scales, limited, does not scale, size effect) are in the manifest under `decision_rules`.

## 3. Design

- Variables: N in {1, 2, 4, 8, 14} (optional 10), cohort in {10k, 50k}. Reason: powers of two up to 8 stay on performance cores; 14 is the whole machine and equals the earlier `local[*]` runs.
- Repetitions: 10k, 2 per cell (10 runs). 50k, 1 per cell for N in {4, 8, 14} (3 runs); N in {1, 2} optional because of time.
- Held fixed: code commit, inputs, program arguments, no `shufflePartitions` (default), seed default, JVM options, `-J-Xmx8g`, AC power, one sbt JVM.
- Order: sequential, repetition-blocked, cell order randomized once with seed 20261119 and recorded before the first run.
- Estimated time (all ESTIMATES, assumption: T(1) is at most total CPU seconds, about 2,000 s at 10k and about 8,400 s at 50k; each run adds about 60 s for sbt start-up and cleanup):
  - 10k per repetition: 2060+1150+700+520+500 = 4930 s; two repetitions 9860 s = 2.7 h.
  - 50k required cells: 2700+1950+1750 = 6400 s = 1.8 h.
  - Required total 16,260 s = 4.5 h, about 4.8 h with compile, pins and comparison. Optional 50k N=1 and N=2: 8450+4600 = 13,050 s = 3.6 h more. Full campaign about 8.4 h.
- Pre-run steps:
  - P1 untimed compile of `sparkAnalytics/Test/compile`.
  - P2 pin the Spark inputs: a human-run `find <exportRoot> <assignments file> -type f | sort | xargs shasum -a 256` for each cohort, pasted into a manifest revision (this stays NOT_PINNED until done).
  - P3 record the production commit, a clean `modules/` tree and the check log.
  - P4 record the machine state: `pmset -g batt`, `pmset -g therm`, `ps` top CPU users, free disk. Close heavy applications.

## 4. Measurement procedure

Primary metric: the job's own `Successfully stopped SparkContext (Uptime: <n> ms)` line. Secondary: `/usr/bin/time -l` real, user, sys, max RSS and context switches, both in the same log (O3, O7). Runs are executed one at a time with nothing else heavy running.

Template per run, in the existing launcher style (a plain command run by spark-engineer under the S06 local single-stage rule, or by the human; it is not a registered script, and I did not author a script). Fill `<N>`, `<R>`, `<C>` (10000 or 50000), `<EXPRUN>` and `<RUNID>`:

Replace <REPO> with the absolute path of the repository root (the directory containing build.sbt); run each command from there.

```text
BASE=<REPO>/target/phase15-runs/dblp-<C>
EXP=$BASE/hadoop-a/hadoop/v1/export/dataset=dblp/snapshot=2026-11-01/run=<EXPRUN>
cd <REPO>
/usr/bin/time -l sbt -J-Xmx8g "sparkAnalytics/Test/runMain scholarchain.spark.AnalyticsMain exportRoot=$EXP dataset=dblp version=2026-11-01 exportRun=<EXPRUN> assignments=$BASE/er/c/cluster-assignments.jsonl out=$BASE/c-n<N>-r<R> identityPolicy=er-researcher-v1 yearlyFrom=2010 yearlyTo=2025 since=2015 code=<SHORT-SHA-OF-RECORDED-COMMIT> run=<RUNID> master=local[<N>]" > <log path> 2>&1 ; echo EXIT=$?
```

Rules: `out=` is new for every run (`c-n<N>-r<R>`, never reused; errorifexists); `run=` is the same fixed value per cohort (proposed `run-f15c0000-0610-4000-8000-000000000610` for 10k and `run-f15c0000-0650-4000-8000-000000000650` for 50k) so provenance rows are identical; `code=` is the same short sha in every run. Long runs follow the project rule: launch under `nohup`, log to a literal absolute path under `target/` (for example `target/phase18-logs/exp-c-<cohort>-n<N>-r<R>.log`) with a final `EXIT=<code>` line, check no other sbt (`ps -axo pid,command | grep "[j]ava.*sbt"`), poll the log. The sbt `-J-Xmx8g` stays as in the earlier runs. The per-run wall limit (3600 s at 10k, 14400 s at 50k) is a human stop rule, no code enforces it.

Collection: after each run, experiment-engineer files the log, the order record and a sha256 per file under `experiments/raw/scholarchain-exp-c-local-scalability-v1/<run id>/` (written once, never edited). The Spark output directories stay in `target/` (git-ignored, 0.3 GB and 2.2 GB each). Anything not collected is reported as not measured.

## 5. Determinism check

Compare, per cohort, the output of every run against the N=14 run of the same cohort, by multiset equality of rows per dataset (byte checksums are not stable, O9). The tool is `CmpParquet`, currently a scratch Java file in `target/phase15-logs/cmp/`, untracked. A tracked version needs an owner:
- test-engineer owns `tests/**` (cross-module and determinism territory), the recommended owner of a tracked comparison tool; or
- spark-engineer owns `modules/spark/**` and can place it in its test tree.
I cannot author it (my scope is `experiments/**`), and it is not an experiment script I may add if it compiles against Spark. The human decides the owner (open decision D4). Until a tracked tool exists, the scratch file may be used from the existing `target/` location and the report says so. The comparison output must keep the dataset count, mismatch count and the floating-point classification of every mismatch (the earlier 10k log shows ten mismatches that I only partly read, O10). Optional second check: compare the N=14 run to the earlier reference outputs `dblp-<C>/spark`. That comparison will mismatch in `codeVersion` and run-id provenance fields if `code=` or `run=` differ, so it is not part of the pass rule.

## 6. Analysis plan

- Table per cohort: N, repetitions, each run's uptime and wall, mean, range, S(N) = T(1)/T(N), E(N) = S(N)/N. For 50k without N=1: S4(N) = T(4)/T(N), labelled as relative to N=4.
- Plot spec (data only; a plotting script is not authored here): figure 1, speedup S(N) versus N, one line per cohort, with the ideal line S=N, points are means with a vertical bar from min to max; figure 2, efficiency versus N; figure 3, wall seconds versus N on log-log axes; N=14 marked as a heterogeneous-core point and the 10 performance-core boundary drawn as a vertical line. A table lists user+sys CPU seconds versus N to show whether total work grows (contention).
- Classification per cohort with the manifest rules, and a statement of n. No confidence interval at n=2 or n=1. A difference smaller than the repetition spread (the earlier identical 10k runs differed by about 31 percent, O3) is not reported as a difference.

## 7. Labelling and limitations

Every figure, table and sentence carries the label "local scalability on one machine". Not elasticity: no dynamic allocation, no scale-in, no managed scaling, no nodes, no cost curve. One machine, one OS, one day, two sizes. Heterogeneous 10+4 cores. Strong scaling only. `local[N]` limits task threads, not the JVM's GC and JIT threads, so N=1 is not a single core. Shared 24 GiB, heap assumed about 6 GB, so memory pressure and GC may bound high N (GC time is not measured). Disk and page cache effects (0.3 to 2.2 GB written per run). Thermal throttling, background processes, JVM warm-up. Default shuffle partitions, not tuned per N. Cohorts stop at 50,000.

## 8. Who runs it and approvals

- Runner: spark-engineer may run a local single-stage sample run of its own code under the S06 rule (no cloud, no registered script, `sbt check` passing), or the human or orchestrator starts it. experiment-engineer files raw results and writes the summary and does not run sbt here. One sbt JVM at a time.
- The human approves: (1) the manifest by sha256; (2) the production commit and the passing check record; (3) the input pin (P2); (4) the campaign length (about 4.8 h required, about 8.4 h with optional cells) and that the laptop stays on AC power and awake, as the manifest requires; (5) no capacity change is involved, so law 6 is not triggered and no cost estimate applies (cost 0.0).

## 9. Open decisions for the human

- D1 Run the optional 50k cells N=1 and N=2 (3.6 h more) or accept T(4) as the 50k baseline?
- D2 Add N=10 (all performance cores) as a cell?
- D3 Heap: keep the forked JVM default and the sbt `-J-Xmx8g` as before (proposed), or set a heap explicitly. Setting it needs a launcher change such as `JAVA_TOOL_OPTIONS`, which also applies to the sbt JVM, or a `build.sbt` change by build-engineer; the second one is production build configuration and I do not propose it.
- D4 Owner of a tracked comparison tool: test-engineer or spark-engineer.
- D5 Who runs the 10 to 13 timed runs: spark-engineer, the orchestrator or the human.
- D6 Whether to allow GC logging (`-Xlog:gc`) as a changed JVM option, to separate GC time from compute (not in the proposal).
- D7 The `code=` value and run ids (proposed in the manifest).
- D8 Thresholds of the decision rules (E(4) at least 0.5, S(4) 1.2 and 1.5) are conventions that the human may change before approval, never after the first run.

## 10. Relation to the cloud experiment

What the local result can say: how this job's wall time responds to more task threads on one machine, whether its shuffle and memory behavior saturate early, and whether outputs are deterministic across parallelism. This informs the choice of shuffle partitions and the executor sizing proposed for EMR, as a hypothesis. What it cannot say: whether EMR managed scaling adds or removes nodes, how long scale-out takes, cost per speedup, network shuffle behavior, YARN scheduling, S3 read speed, or EMR time against laptop time. Experiment B stays blocked by the service-role permission failures (four cluster creations failed, no node started, as relayed by the orchestrator, not read by me) and keeps its own manifest and ceiling. If EMR unblocks, the cloud run is a separate approved experiment.
