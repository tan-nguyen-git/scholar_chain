# Local Spark scalability experiment: plan v1 (PROPOSAL, nothing run)

Label: SCALABILITY, speedup versus parallelism on one machine. This is NOT cloud elasticity. Manifest: `experiments/manifests/exp-c-local-scalability-v1.yaml` (revision 2, status authored_not_approved_not_run, cost 0.0). Author: experiment-engineer, 2026-11-19. Design only: no run, no cloud, no sbt, no script.

Revision 2 (2026-11-19): records the human decisions D1, D2, D3, D5 and D8 (chat answers relayed by the orchestrator), the orchestrator defaults D4, D6 and D7 (defaults, not human decisions), the 10k input pins and the 50k pin commands, and the recomputed time estimate. See section 9. The manifest sha256 changes with this revision. The orchestrator computes it.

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
| O11 | Input pins, observed by the human on 2026-11-19 and run from `<REPO>`: 10k export `find target/phase15-runs/dblp-10000/hadoop-a/hadoop/v1/export -type f ! -name '*.crc' ! -name '_SUCCESS' ! -name '_stage.json' \| sort \| xargs shasum -a 256 \| shasum -a 256` printed `8b2e799a0d4e52a05151de3310995dd26a994ea1caa9c76e360ddf6017706b63`. 10k assignments `shasum -a 256 target/phase15-runs/dblp-10000/er/c/cluster-assignments.jsonl` printed `00b698bdc3b45009e3c1c5f24b843d1f475282c42eae20dbe558f03fc515de48`. Each export directory holds one run directory (my `find -maxdepth 3`) | human, relayed by the orchestrator. I did not recompute them |
| O12 | Run id format: `run=` is optional and is checked by `IdKind.Run.isValid`. The shape is `run-` plus a lowercase version 4 UUID (`run-[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}`). The run id goes into every provenance block and into every dataset directory path (`.../graph=graph-v1-er-researcher-v1/run=<id>/`). `CmpParquet.java` pairs directories by relative path (lines 14 to 23) and compares whole rows (line 25) | `AnalyticsMain.scala` line 50, `AnalyticsConfig.scala` line 72, `StableIds.scala` lines 189, 209, 259, `AnalyticsRun.scala` line 729, output tree, `CmpParquet.java`. Read only |
| O10 | Determinism history: `cmp-10000.log` ends `datasets=259 multisetEqual=249 mismatch=10 sameRowOrder=196 rows=343253`; the shown mismatches are single-row `temporal-summary` datasets differing in the last digit of `meanCommunityOverlap` (0.34352547452547455 versus 0.3435254745254745). `cmp-50000.log` ends `datasets=259 multisetEqual=259 mismatch=0 sameRowOrder=242 rows=2421129` | the two logs |

Assumed (not observed): the effective forked heap (about 6 GB), the Spark default of 200 shuffle partitions, T(1) at most the total CPU seconds (planning only), and that the 10 mismatches in O10 are all of the floating-point class (I read only the first three).

## 1. Question

How does the wall time of the S06 analytics job change with the number of local task threads N on one laptop, for fixed inputs, fixed code, fixed heap and fixed partition settings? The result is a speedup and efficiency curve per cohort. It says nothing about dynamic scale-out or scale-in, managed scaling, node start-up or cost, because none of these exists on one machine.

## 2. Hypotheses (pre-registered, predictions only)

H1 speedup at N=4 above 1.5 with efficiency falling as N rises; H2 saturation beyond the 10 performance cores; H3 the 50k cohort speeds up at least as well as 10k; H4 outputs are multiset-equal at every N, with last-digit floating-point differences reported as their own class. Decision rules (scales, limited, does not scale, size effect) are in the manifest under `decision_rules`.

## 3. Design

- Variables: N in {1, 2, 4, 8, 14} at 10k and N in {4, 8, 14} at 50k (D1), cohort in {10k, 50k}. No N=10 (D2). Reason: powers of two up to 8 stay on performance cores; 14 is the whole machine and equals the earlier `local[*]` runs.
- Repetitions: 10k, 2 per cell (10 runs). 50k, 1 per cell for N in {4, 8, 14} (3 runs). The 50k N=1 and N=2 cells are not run (D1). 13 timed runs in total, plus at most one documented retry per cohort.
- Held fixed: code commit, inputs, program arguments, no `shufflePartitions` (default), seed default, JVM options as in the earlier runs (D3: no job heap option, `-J-Xmx8g` for sbt; D6: no GC logging), AC power, one sbt JVM.
- Order: sequential, repetition-blocked, cell order randomized once with seed 20261119 and recorded before the first run.
- Estimated time for the chosen scope (all ESTIMATES, assumption: T(1) is at most total CPU seconds, about 2,000 s at 10k; each run adds about 60 s for sbt start-up and cleanup):
  - 10k per repetition: 2060+1150+700+520+500 = 4930 s; two repetitions 9860 s = 2.74 h (10 runs).
  - 50k cells N=4, 8, 14: 2700+1950+1750 = 6400 s = 1.78 h (3 runs).
  - Timed runs: 16,260 s = 4.52 h.
  - Untimed steps: compile about 0.1 h, pin rechecks about 0.05 h, machine-state records about 0.1 h, determinism comparisons (9 at 10k, 2 at 50k) 0.5 to 1.45 h. The comparison figure rests only on the modification times of the earlier comparison logs, not on a measured duration.
  - Campaign elapsed: about 5.3 to 6.2 h, sequential, inside the 12 h limit. Removed by D1: 3.6 h (50k N=1 and N=2). Disk: about 9.6 GB of output under `target/`.
- Pre-run steps:
  - P1 untimed compile of `sparkAnalytics/Test/compile`.
  - P2 pin the Spark inputs, from `<REPO>`. Done: all four values are pinned, observed by the human on 2026-11-19 (O11). 10k values are in O11. 50k values:
    - 50k export: `find target/phase15-runs/dblp-50000/hadoop-a/hadoop/v1/export -type f ! -name '*.crc' ! -name '_SUCCESS' ! -name '_stage.json' | sort | xargs shasum -a 256 | shasum -a 256` printed `27e1c1d064f053b262e4b0bffc01a34601481f5ef0ff3056ee2659581820e44b` (the export directory holds only run `run-f15a0000-0350-4000-8000-000000000350`).
    - 50k assignments: `shasum -a 256 target/phase15-runs/dblp-50000/er/c/cluster-assignments.jsonl` printed `53effe7bce49ab4cbd620f92e3149e9dbd1e69a69e266fcea7e0c235e9efb251`.
    - The runner reruns both commands of a cohort before its first and after its last run and records the printed values. A difference stops the campaign.
  - P3 record the production commit (D7: the commit that contains manifest revision 2, read as `git rev-parse --short HEAD` at run time and used as `code=`), a clean `modules/` tree and the check log.
  - P4 record the machine state: `pmset -g batt`, `pmset -g therm`, `ps` top CPU users, free disk. Close heavy applications.

## 4. Measurement procedure

Primary metric: the job's own `Successfully stopped SparkContext (Uptime: <n> ms)` line. Secondary: `/usr/bin/time -l` real, user, sys, max RSS and context switches, both in the same log (O3, O7). Runs are executed one at a time with nothing else heavy running.

Template per run, in the existing launcher style (D5: run by spark-engineer under the S06 local single-stage rule, from a launcher under `nohup` with a literal absolute log path, one sbt JVM at a time, sequentially, on AC power with nothing else heavy running; it is not a registered script, and I did not author a script). Fill `<N>`, `<R>`, `<C>` (10000 or 50000), `<EXPRUN>` and `<RUNID>`:

Replace <REPO> with the absolute path of the repository root (the directory containing build.sbt); run each command from there.

```text
BASE=<REPO>/target/phase15-runs/dblp-<C>
EXP=$BASE/hadoop-a/hadoop/v1/export/dataset=dblp/snapshot=2026-11-01/run=<EXPRUN>
cd <REPO>
/usr/bin/time -l sbt -J-Xmx8g "sparkAnalytics/Test/runMain scholarchain.spark.AnalyticsMain exportRoot=$EXP dataset=dblp version=2026-11-01 exportRun=<EXPRUN> assignments=$BASE/er/c/cluster-assignments.jsonl out=$BASE/c-n<N>-r<R> identityPolicy=er-researcher-v1 yearlyFrom=2010 yearlyTo=2025 since=2015 code=<SHORT-SHA-OF-RECORDED-COMMIT> run=<RUNID> master=local[<N>]" > <log path> 2>&1 ; echo EXIT=$?
```

Rules: `out=` is new for every run (`c-n<N>-r<R>`, never reused; errorifexists); `code=` is the same short sha in every run (D7). `run=` is SETTLED (manifest `fixed_settings.run_id_rule`, the orchestrator's corrected default D7, 2026-11-19):
- One fixed run id per cohort, used by every run of that cohort including a retry: `run-f15c0000-0610-4000-8000-000000000610` (10k) and `run-f15c0000-0650-4000-8000-000000000650` (50k). Both match the required shape `run-[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}` (StableIds.scala lines 189 and 209, enforced at AnalyticsConfig.scala line 72). A `grep -Ex` with that pattern printed MATCH for both on 2026-11-19.
- Runs are told apart by their `out=` directory and the run record. Each record names its out directory, N, repetition, start and end time, wall seconds and SparkContext uptime. The earlier a and b pairs were run and compared this way (O3, O10).
- Withdrawn: the orchestrator's earlier default of a new run id per run. It was withdrawn because of the conflict in O12: the run id is in every provenance block (AnalyticsRun.scala line 729, CanonicalTables.scala lines 211 and 272, CollaborationMetrics.scala line 223, Communities.scala lines 237 and 518) and in every dataset path, and `CmpParquet.java` pairs by path (lines 14 to 23) and compares whole rows (line 25). Rejected alternative B (per-run ids plus a changed comparison tool) is kept in the manifest for the record only.
- Consequence: within a cohort the provenance run id does not identify the run; the out directory does.

Long runs follow the project rule: launch under `nohup`, log to a literal absolute path under `target/` (for example `target/phase18-logs/exp-c-<cohort>-n<N>-r<R>.log`) with a final `EXIT=<code>` line, check no other sbt (`ps -axo pid,command | grep "[j]ava.*sbt"`), poll the log. The sbt `-J-Xmx8g` stays as in the earlier runs. The per-run wall limit (3600 s at 10k, 14400 s at 50k) is a human stop rule, no code enforces it.

Collection: after each run, experiment-engineer files the log, the order record and a sha256 per file under `experiments/raw/scholarchain-exp-c-local-scalability-v1/<run id>/` (written once, never edited). The Spark output directories stay in `target/` (git-ignored, 0.3 GB and 2.2 GB each). Anything not collected is reported as not measured.

## 5. Determinism check

Compare, per cohort, the output of every run against the N=14 repetition 1 run of the same cohort, by multiset equality of rows per dataset (byte checksums are not stable, O9). That is 9 comparisons at 10k and 2 at 50k. They run after the timed runs of the cohort, never during one. Orchestrator default D4: the tool is `CmpParquet`, the scratch Java file in `target/phase15-logs/cmp/`, untracked, used as in the earlier comparisons. Every result is labelled "untracked scratch tool", and the file's sha256 goes in the run record before the first comparison. A tracked version is a follow-up owned by test-engineer. I cannot author it (my scope is `experiments/**`). The tool works as written because every run of a cohort uses one fixed run id (section 4, O12). The comparison output must keep the dataset count, mismatch count and the floating-point classification of every mismatch (the earlier 10k log shows ten mismatches that I only partly read, O10). Optional second check: compare the N=14 run to the earlier reference outputs `dblp-<C>/spark`. That comparison will mismatch in `codeVersion` and run-id provenance fields if `code=` or `run=` differ, so it is not part of the pass rule.

## 6. Analysis plan

- Table per cohort: N, repetitions, each run's uptime and wall, mean, range, S(N) = T(1)/T(N), E(N) = S(N)/N. For 50k, which has no N=1 (D1): S4(N) = T(4)/T(N) only, labelled as relative to N=4, with no E(N). The 10k S4(N) is also shown so the two cohorts can be compared on the same base. With 50k at N in {4, 8, 14}, decision rules (a), does_not_scale and size_effect are not evaluable for 50k, so H3 is not tested (manifest `decision_rules.note_50k`).
- Plot spec (data only; a plotting script is not authored here): figure 1, speedup S(N) versus N, one line per cohort, with the ideal line S=N, points are means with a vertical bar from min to max; figure 2, efficiency versus N; figure 3, wall seconds versus N on log-log axes; N=14 marked as a heterogeneous-core point and the 10 performance-core boundary drawn as a vertical line. A table lists user+sys CPU seconds versus N to show whether total work grows (contention).
- Classification per cohort with the manifest rules, and a statement of n. No confidence interval at n=2 or n=1. A difference smaller than the repetition spread (the earlier identical 10k runs differed by about 31 percent, O3) is not reported as a difference.

## 7. Labelling and limitations

Every figure, table and sentence carries the label "local scalability on one machine". Not elasticity: no dynamic allocation, no scale-in, no managed scaling, no nodes, no cost curve. One machine, one OS, one day, two sizes. Heterogeneous 10+4 cores. Strong scaling only. `local[N]` limits task threads, not the JVM's GC and JIT threads, so N=1 is not a single core. Shared 24 GiB, heap assumed about 6 GB, so memory pressure and GC may bound high N (GC time is not measured). Disk and page cache effects (0.3 to 2.2 GB written per run). Thermal throttling, background processes, JVM warm-up. Default shuffle partitions, not tuned per N. Cohorts stop at 50,000.

## 8. Who runs it and approvals

- Runner (D5): spark-engineer runs each local single-stage run of its own code under the S06 rule (no cloud, no registered script, `sbt check` passing), from a `nohup` launcher with literal log paths, sequentially, one sbt JVM at a time. experiment-engineer files raw results and writes the summary and does not run sbt here.
- The human approves: (1) the manifest by sha256 (revision 2 changes it; the orchestrator computes it); (2) the production commit, and the orchestrator's code-equivalence statement on a4d6099 (section 9) in place of a check log on that commit; (3) the four input pins (P2, all observed by the human 2026-11-19); (4) the campaign length (about 5.3 to 6.2 h, section 3) and that the laptop stays on AC power and awake. No capacity change is involved, so law 6 is not triggered and no cost estimate applies (cost 0.0).

## 9. Decisions (revision 2, 2026-11-19)

Human decisions, chat answers on 2026-11-19 relayed by the orchestrator. I did not read them from a file:

- D1 Scope: the required grid only. 10k at N in {1, 2, 4, 8, 14}, 2 repetitions each. 50k at N in {4, 8, 14}, once each. The 50k N=1 and N=2 cells are not run, and 50k speedup is S4(N) = T(4)/T(N).
- D2 No N=10.
- D3 Heap: the earlier defaults exactly. No explicit job heap, and `-J-Xmx8g` for sbt as in the earlier launcher.
- D5 Runner: spark-engineer, under the S06 local rule, `nohup` launcher, literal log paths, one sbt JVM at a time, sequentially, AC power, nothing else heavy running.
- D8 Decision rules accepted as written, confirmed by the human 2026-11-19 before any run.

Orchestrator defaults. These are not human decisions:

- D4 The comparison uses the untracked scratch `target/phase15-logs/cmp/CmpParquet.java`, labelled so. A tracked version is a test-engineer follow-up.
- D6 No GC logging. The earlier settings are kept.
- D7 `code=` is the commit that contains this manifest revision (HEAD at run time, recorded in the run record by the runner). Run ids, as corrected: one fixed run id per cohort (section 4). The earlier per-run-id default was withdrawn because it conflicted with D4 (O12).
- Code-equivalence statement (orchestrator, 2026-11-19, for the human to accept or reject at approval): beyond a4d6099, the production commit will contain only non-Scala changes plus the experiment files. The last full check passed on a4d6099 (`target/phase15-logs/check-13.log`, EXIT=0). Commits since then changed Terraform, docs, experiments and pipeline specs only, no Scala. So the code under test equals a4d6099's code. Read-only check by me on 2026-11-19: the log ends `SCHOLARCHAIN RESULT check.sh OK exit=0 sha=a4d6099cecddd65354e55385475716c2ed3522b8 tree=clean` and `EXIT=0`. There are 7 commits from a4d6099 to HEAD (a5148c5), and `git diff --name-only a4d6099 HEAD` for `*.scala`, `*.sbt` and `project/*` lists 0 files. The runner repeats that diff against the production commit. A non-empty list voids the statement.

Remaining before approval:

1. Compute the manifest sha256 of revision 2 (orchestrator), then the human approves by that hash and accepts or rejects the code-equivalence statement.
2. Commit the revision, then the runner records the commit and the repeated Scala diff in the run record.
3. Unchanged: the dry validator `scripts/run-experiment.sh --manifest ...` has not been run, and whether it accepts this key set is UNVERIFIED.

## 10. Relation to the cloud experiment

What the local result can say: how this job's wall time responds to more task threads on one machine, whether its shuffle and memory behavior saturate early, and whether outputs are deterministic across parallelism. This informs the choice of shuffle partitions and the executor sizing proposed for EMR, as a hypothesis. What it cannot say: whether EMR managed scaling adds or removes nodes, how long scale-out takes, cost per speedup, network shuffle behavior, YARN scheduling, S3 read speed, or EMR time against laptop time. Experiment B stays blocked by the service-role permission failures (four cluster creations failed, no node started, as relayed by the orchestrator, not read by me) and keeps its own manifest and ceiling. If EMR unblocks, the cloud run is a separate approved experiment.
