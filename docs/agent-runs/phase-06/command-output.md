# Phase 6 command output record

Written by the orchestrator. Every entry is labelled by who observed it. "Agent-reported" means the orchestrator did not run it and did not see the raw output. The orchestrator's own runs are in the section at the end and are empty until they have been run.

## Baseline (orchestrator-observed)

`sbt -batch check` at the start of the session on `ac129cb`: exit 0. Test lines in log order: 511, 150, 88, 2, 214, 43; none failed, cancelled or ignored. Log: session scratchpad `baseline-check.log`.

## ER local runs (entity-resolution-engineer, agent-reported, both exit 0)

Cohort `datasets/scale-cohorts/dblp-2026-11-01/dblp-1000.jsonl.gz`, `decided=2026-11-05T00:00:00Z`, `code=working-tree-on-ac129cb`.

```
sbt -batch "entityResolution/runMain scholarchain.entityresolution.ResolveMain cohort=datasets/scale-cohorts/dblp-2026-11-01/dblp-1000.jsonl.gz decided=2026-11-05T00:00:00Z code=working-tree-on-ac129cb out=modules/entity-resolution/target/phase6-runs/dblp-1000/er-researcher-v1 run=run-6a1b2c3d-0001-4000-8000-000000000001"
sbt -batch "entityResolution/runMain scholarchain.entityresolution.ResolveMain cohort=datasets/scale-cohorts/dblp-2026-11-01/dblp-1000.jsonl.gz decided=2026-11-05T00:00:00Z code=working-tree-on-ac129cb out=modules/entity-resolution/target/phase6-runs/dblp-1000/er-researcher-v1-noFC variant=noFC run=run-6a1b2c3d-0002-4000-8000-000000000002"
```

## Hadoop local J01, J07, J08, J09 run (hadoop-engineer, agent-reported)

`sbt hadoop/runMain` fails (Provided-scope Hadoop missing, NoClassDefFoundError). The agent used `sbt export hadoop/Test/fullClasspath` and a scratch script (not in the repository) running `java -cp <classes + jars> scholarchain.hadoop.runtime.JobMain job=dblp-extract|team|pairs|export ... dataset=dblp version=2026-11-01 run=run-6a1b2c3d-0002-4000-8000-000000000002 code=working-tree-on-ac129cb large=30 max=500 root=modules/hadoop/target/phase6-runs/dblp-1000`, with `cohort=true in=<cohort file>` for J01 and the previous stage's output directory as `in=` for the rest. Not reproducible from a repository recipe yet (build-engineer follow-up).

## Spark local runs (spark-engineer, agent-reported, all exit 0)

Common arguments: `exportRoot=<hadoop root>/hadoop/v1/export/dataset=dblp/snapshot=2026-11-01/run=run-6a1b2c3d-0002-4000-8000-000000000002 version=2026-11-01 exportRun=run-6a1b2c3d-0002-4000-8000-000000000002 yearlyFrom=1997 yearlyTo=2018 since=2015 code=working-tree-on-ac129cb master=local[4] shufflePartitions=8`, where `<hadoop root>` is `modules/hadoop/target/phase6-runs/dblp-1000`. Command form:

```
sbt -batch "sparkAnalytics/Test/runMain scholarchain.spark.AnalyticsMain <common arguments> assignments=<ER dir>/cluster-assignments.jsonl identityPolicy=<policy> out=<out dir> run=<run id> [pathMaxHops=6 pathPairsPerWindow=3 pathEstimateSources=5]"
```

(The agent used absolute paths; `<ER dir>` is `modules/entity-resolution/target/phase6-runs/dblp-1000/<variant>`.)

| run id suffix | variant | jobs | result |
|---|---|---|---|
| 0003 | er-researcher-v1 | 1-4, 8 | COMPLETED |
| 0004 | er-researcher-v1-noFC | 1-4, 8 | COMPLETED |
| 0005 | er-researcher-v1 | 1-8 | COMPLETED_WITH_INVARIANT_FAILURES (`COMMUNITIES_NOT_CONVERGED`, 100 iterations). FAILED RUN, kept under `target/phase6-spark/dblp-1000-s3` |
| 0006 | not described in any report | | |
| 0007 / 0008 | default / noFC | 1-8 | COMPLETED (after the label propagation fix) |
| 0009 | default | 1-11 except temporal export | COMPLETED; stale COAUTHORED_WITH edge ids |
| 0010 / 0011 | default / noFC | 1-11 | COMPLETED, no invariant failures. Output dirs `target/phase6-spark/dblp-1000-s5/` |
| 0014 / 0015 | default / noFC | 1-11 | After the review-2 repairs (real ER-link refusal). COMPLETED, no invariant failures. `target/phase6-spark/dblp-1000-s6/`, `code=working-tree-on-ac129cb-review2`. One counter added versus 0010/0011 (`ER_RUNS`); all others identical |
| 0016 / 0017 | default / noFC | 1-11 | Same repair round, first runs with the refusals in place. COMPLETED, no invariant failures. `target/phase6-spark/dblp-1000-s7/` |
| 0018 / 0019 | default / noFC | 1-11 | **Current record.** Launched by spark-engineer in the final repair round (frame tracking and the deletion of the never-firing `ER_RUN_LINK_MISSING` soft check), on the working tree that review pass 3 then read. `target/phase6-spark/dblp-1000-s8/`, `code=working-tree-on-ac129cb-review3`, run ids `run-6a1b2c3d-0018-4000-8000-000000000018` and `-0019-...-000000000019`. Both COMPLETED, no invariant failures. Exactly one counter disappeared versus 0016/0017 (`CHECK_ER_RUN_LINK_MISSING_VIOLATIONS`, no longer emitted), leaving 208 counters and 67 `CHECK_*`; every other counter, all 21 output record counts and all 7 manifest inputs are identical, so every reported graph number and the F-C comparison stand |

Orchestrator note on the 0018/0019 attribution: documentation-engineer found these two manifests on disk with no agent report naming them, and reported it as a gap. The gap was this record, not the runs: spark-engineer's final repair report gives both commands, run ids, output directory and the `-review3` label. Recorded here so the `67 CHECK_*` figure in `../../spark-jobs.md` is MANIFEST-READ from an attributed run. The orchestrator did not launch them and did not observe their output directly.

The documentation-engineer read the run manifests on disk (gitignored `_spark-manifest.json`) and reports that researchers, edges, communities, damped researchers, path counts, nodes, temporal deltas and the 66 `CHECK_*` counters of run 0010 match the reports (MANIFEST-READ, not replays).

## sbt check results reported by agents (not replays by the orchestrator)

domain-engineer 745 core, exit 0; entity-resolution-engineer exit 0 after one fixed failure; spark-engineer exit 0 (several intermediate failures, fixed); test-engineer exit 0 after several intermediate failures; domain-engineer 785 then 786 core, exit 0; spark-engineer exit 0 at 786, 150, 99, 50, 222, 43. Per-module mapping of the counts is inferred from log order by each agent.

## Orchestrator-observed check, tree before the review-1 fixes (F1)

`sbt -batch check` run by the orchestrator, exit code captured right after the command: **EXIT=0**. Total time 1229 s. Test lines in log order: 786, 150, 99, 50, 274, 43; failed 0, canceled 0, ignored 0, pending 0 in all six. The per-module mapping is inferred from log order and from earlier baselines (core, hadoop, entity-resolution, spark, cross-module, dataset validation). `markTestRun` wrote the marker. Log: session scratchpad `orch-final-check.log`. This covers the working tree as it stood when the code review began, before any review-1 fix.

## Orchestrator-observed check after the review-1 fixes (satisfies F1)

`sbt -batch check` run by the orchestrator on the repaired tree, exit code captured right after the command: **EXIT=0**. Total time 1205 s, completed 2026-11-05 19:32. Test lines in log order: 786, 150, 104, 53, 274, 43; failed 0, canceled 0, ignored 0, pending 0 in all six. Entity-resolution rose 99 to 104 and spark 50 to 53 with the repair tests; core, hadoop, cross-module and dataset validation are unchanged. `markTestRun` wrote the marker. Log: session scratchpad `orch-check2.log`. Per-module mapping inferred from log order.

This confirms, on the orchestrator's own run: the repaired tree compiles, the formatting gate passes (so the `format-scala.sh` "NOT confirmed" messages during the repairs were the known hook defect, not unformatted code), and `tests/contracts/SparkNoDriverCollectSpec.scala` stays green after the F9 change, which spark-engineer had only reasoned about from its source.

## Orchestrator-observed check after Phase 6 R6-R8 repairs

On 2026-11-06 the orchestrator first ran `sbt -batch check`; it stopped at Spark scalafmt because `AnalyticsRun.scala` was unformatted (exit 1; no test suites ran). The orchestrator then ran `sbt -batch 'sparkAnalytics/scalafmt'` (exit 0; one Spark Scala source reformatted) and reran the full check. The post-repair command `sbt -batch check` exited **0**, completed in **1319 s (21:59)**, and ended with **All tests passed**. Dataset validation: 43 succeeded, 0 failed, canceled, ignored or pending. The output also showed the R7 cleanup regressions passing in `AnalyticsRunSpec`: preservation of the run failure while attempting remaining releases, and surfacing cleanup errors after a successful run. `markTestRun` wrote `.claude/.last-test-run`. The check is orchestrator-observed; prior Phase 6 reports still retain their original agent-reported labels.

At this point in the sequence, independent review of R6-R8 was still pending. No EMR or other cloud run was launched.

## Bounded local Spark event-log run 0021 (spark-engineer run; orchestrator read the artifacts)

The spark-engineer first used an `exportRoot` one directory too high. That attempt exited 1 because it sought a manifest under `.../export/export/v1/...`; no analytics output was written. The corrected, successful command used the exact J09 snapshot/run directory and fresh run/output/event-log paths:

```sh
JAVA_TOOL_OPTIONS='-Dspark.eventLog.enabled=true -Dspark.eventLog.dir=file:///Users/roserobot456/Projects/scholar_chain/target/phase6-spark-eventlogs/run-6a1b2c3d-0021-4000-8000-000000000021 -Dspark.eventLog.compress=false' sbt -batch "sparkAnalytics/Test/runMain scholarchain.spark.AnalyticsMain exportRoot=/Users/roserobot456/Projects/scholar_chain/modules/hadoop/target/phase6-runs/dblp-1000/hadoop/v1/export/dataset=dblp/snapshot=2026-11-01/run=run-6a1b2c3d-0002-4000-8000-000000000002 dataset=dblp version=2026-11-01 exportRun=run-6a1b2c3d-0002-4000-8000-000000000002 assignments=/Users/roserobot456/Projects/scholar_chain/modules/entity-resolution/target/phase6-runs/dblp-1000/er-researcher-v1/cluster-assignments.jsonl identityPolicy=er-researcher-v1 out=/Users/roserobot456/Projects/scholar_chain/target/phase6-spark/dblp-1000-s9-eventlog run=run-6a1b2c3d-0021-4000-8000-000000000021 yearlyFrom=1997 yearlyTo=2018 since=2015 code=sha256-ef402f791c07f5a3f59cbe81f96697813b78d8ed6ee16ebf41b1552bf4cabcc0 master=local[4] shufflePartitions=8"
```

Spark engineer reported exit 0, status `COMPLETED`, zero invariant failures. The orchestrator read `_spark-manifest.json` and `event-summary.json` under `target/` and confirmed the run id, status, `codeVersion`, 1,000 works, 2,402 authorships, 2,161 window-scoped `COAUTHOR_EDGES` rows, and the event-summary values below. Inputs are authentic bounded DBLP J09 snapshot `2026-11-01` / producer run `...0002` and its matching `er-researcher-v1` assignment file / ER run `...0001`. Counts are conditional on that unvalidated identity policy. The 2,161 edge rows sum across overlapping configured windows and are not 2,161 globally unique researcher pairs.

This is a **local-only** run: Spark 4.1.1, `local[4]`, `shufflePartitions=8`; it is not EMR or cluster-scale evidence. Event logging was enabled, URI recorded and compression disabled. The finalized event log is in `target/phase6-spark-eventlogs/run-...0021/eventlog_v2_local-1793979665262/`: 30 rolling files, 3,570,285,985 bytes. The retained event log contains 31,061 events including `ApplicationEnd`.

Measured event-log summary (definitions are in `target/phase6-spark-event-metrics/run-...0021/event-summary.json`):

| Measure | Observed |
|---|---:|
| Application duration (ApplicationEnd − ApplicationStart) | 150,714 ms |
| Jobs started / ended | 3,149 / 3,149 |
| Submitted / completed stage attempts | 3,150 / 3,150 |
| Reconstructed DAG stage nodes / parent links | 9,405 / 6,523 |
| Distinct parent stage IDs / unresolved IDs / longest dependency depth | 6,256 / 0 / 11 |
| Scheduled task partitions / successful task-end events | 4,998 / 4,998 |
| Tasks per submitted stage | 1–16 |
| Stage duration sum / maximum (completion − submission) | 83,149 / 498 ms |
| Shuffle read bytes / records | 122,745,093 / 1,007,238 |
| Shuffle write bytes / records | 43,766,735 / 425,300 |
| Executor run time / CPU time / GC time | 66,715 ms / 52,052,000,000 ns / 2,075 ms |
| Memory / disk spill | 0 / 0 bytes |

The DAG extraction uses the union of `SparkListenerJobStart.Stage Infos` and `StageSubmitted`/`StageCompleted` metadata. An initial pass used only submitted/completed stage info and appeared to have 1,968 missing parent IDs; the corrected extraction includes job-start parent metadata, with all 6,256 referenced parent IDs resolved and zero non-backward edges. It reports 9,405 reconstructed DAG nodes; these are **not** unique submitted stage attempts (there were 3,150 submitted/completed attempts). Shuffle read sums remote, local and merged read bytes; shuffle writes sum `Shuffle Bytes Written`; partition totals sum submitted-stage `Number of Tasks` and match task-end events.

Artifacts retained under ignored `target/phase6-spark-event-metrics/run-...0021/`: `event-summary.json`, `stage-dag.jsonl`, `stage-metrics.jsonl`, and `source-sha256.list`. The run manifest `codeVersion` is `sha256-ef402f791c07f5a3f59cbe81f96697813b78d8ed6ee16ebf41b1552bf4cabcc0`. Its recipe hashes every file under `modules/core/src/main/scala`, `modules/spark/src/main/scala` and `project/`, sorted as path/hash lines; importantly, this includes generated `project/target/streams` entries, so it is a launch fingerprint, **not a clean Git source-tree digest**. `build.sbt` separately hashes to `6563071df455fdc6002930130a0aa6223d627db0ed9b3444000197b5fcda647f`. This improves provenance for run 0021 only and does not repair historical R11 for runs 0018/0019.

Independent metrics review returned **APPROVE WITH FINDINGS**: it found the metrics internally consistent and closed R10 for the requested local measurements; it explicitly retained the local-1k limitation, EMR requirement and historical R11 gap. The work order's bounded EMR run remains unperformed.

## Orchestrator-observed check immediately before the Phase 6 commit

On 2026-11-06, `sbt -batch check` ran on the current Phase 6 tree and exited **0**. Total time was **1288 s (21:28)**; all tests passed. The cross-module suite completed with **274 passed, 0 failed**, and dataset validation with **43 passed, 0 failed**; neither suite reported canceled, ignored or pending tests. `markTestRun` wrote `.claude/.last-test-run` at `2026-11-06T16:24:09Z`. The final output was `[success] Total time: 1288 s (0:21:28.0)`; the command exit was 0.

## Orchestrator-observed checks after the review-2 repairs

Both run by the orchestrator, exit code captured right after the command.

| when | exit | counts in log order | note |
|---|---|---|---|
| after N1, N2, N3, N4, N6, N8, N9 (spark) and N7 (tests) | **0** | 786, 150, 104, 56, 274, 43 | spark 53 to 56 with the refusal, threshold-predicate and failure-path release tests; confirms the hardened collect allow-list spec passes |
| after the final repairs (spark frame tracking and the dead-check deletion, core reproducibility-key scaladoc) | **0** | 786, 150, 104, 56, 274, 43 | log `orch-check4.log`; counts unchanged, as expected for structural and comment-only edits |

Failed 0, canceled 0, ignored 0, pending 0 in all six projects on both runs. Per-module mapping inferred from log order. The second of these is the tree sent to review pass 3.
