# exp-b Stage 0 smoke: results v1

Experiment: `scholarchain-exp-b-elasticity-v1`, Stage 0 only (10,000 publications, fixed capacity of 1 primary + 1 core `m5.xlarge`, one step `spark-analytics`). Author: experiment-engineer.

SCOPE LABEL: this record covers the Stage 0 smoke only. NO scale-out, NO scale-in, NO elasticity measurement and NO 50,000-publication cloud run took place. The experiment as a whole (hypotheses H1 to H3 of the manifest) is NOT tested by this record.

Every statement is tagged: OBSERVED (read by me from the named file), REPORTED (told to me by the orchestrator's brief or by a manifest note, and not verifiable from the files I could read), INFERRED, COMPUTED, or UNVERIFIED. When the report text above was written I made no cloud call. CORRECTION 2026-11-20 (section 9b): the read-only AWS captures of section 9b were run by the experiment-engineer under an explicit orchestrator instruction (read-only describe and list calls, AWS_PROFILE taken from the environment, an admin-named profile, no writes to AWS), and are listed in `experiments/raw/CAPTURE-COMMANDS.txt`. No registered script, no sbt and no Spark job was run for this record.

## 1. Purpose

Show whether the S06 analytics job (`scholarchain.spark.AnalyticsMain`) completes on EMR (`emr-spark-8.1.0`, Spark only) on the 10k cohort with the fixed one-core cluster, started through `scripts/run-bounded-pipeline.sh`, and keep the evidence of each failed attempt that came before.

## 2. Method

| Item | Value | Source |
|---|---|---|
| Manifest | `experiments/manifests/exp-b-elasticity-v1.yaml`, sha256 `86a567a0382f0fcf666752e03fbace35428866901902bfa1ae63f7f0da32bc8a` (approved for the last window; earlier windows ran against `8f29869b...09b237` and `1308d1e1...af10`) | approval record `target/phase15-logs/smoke-approval-2026-11-19.md`; I recomputed the current file with shasum today and it matches the last hash (OBSERVED) |
| 10k spec | `scripts/pipeline-specs/exp-b-spark-10000.json`, last revision (3) sha256 `a4338896d5c0b1481378308406d5002fb33c1c6f87b0cfa937933e1b580731c1`, recomputed by me today: match (OBSERVED). Earlier revisions: rev 1 `9369f8c0752707e1f4d4dd19aa51e530d129420094caec90c0cca59af57d57f8`, rev 2 `eae134548e854b0a06052517806a003db838e36e541f792fa9429a2127433960` | approval record, manifest revision notes |
| Spec revision 3 settings | driver 4g plus 768m overhead, executor 3g plus 1g overhead, event log and UI off, retention caps, `logSlowEvent=false`, `autoBroadcastJoinThreshold=-1`, dynamic allocation min and initial 1, max 2 | REPORTED by the manifest note `revision_2026_11_19_scale_10k_spec_rev3`. I read in the spec file only that driver memory is 4g, executor memory 3g, deploy mode cluster; I did not diff the rest |
| Cluster | 1 primary + 1 core `m5.xlarge`, `emr-spark-8.1.0`, applications `[Spark]`, region us-east-2, account not recorded here | approval record (second apply plan) |
| Executed through | `scripts/run-bounded-pipeline.sh` (registered, executor deploy-engineer, human ran every command and the teardown per the approval record) | approval record, section 8 of `docs/agents.md` |
| Approvals | Human chat answers recorded by the orchestrator (AskUserQuestion): the Stage 0 smoke at ceiling USD 1.00 and a human stop at USD 0.75 (later 0.90); then ceiling 1.50 / stop 1.30; then 2.50 / 2.20 (before the retry); then specific approvals for the retry manifest `1308d1e1...` with spec `eae13454...` and for the final retry on commit `a6cc5fb` with manifest `86a567a0...` and spec `a4338896...`. Each is in the approval record, "Update" sections 1 to 4 | OBSERVED, approval record |
| NOT approved | The full experiment, the 50k run, the scaled window, the proposed H1/H2 decision rules, and the one-retry-per-window rule (approval record: "those stay unconfirmed"). | OBSERVED, approval record |
| Code check | `scripts/check.sh`: 9 gates, `failed_blocking_gates=0`, "check.sh OK exit=0", run 2026-11-20T01:07:51Z at HEAD `3610f6d` on a DIRTY tree (`tree=dirty`), i.e. before the code change was committed. The change was committed as `a6cc5fb` at 2026-11-19 19:13:39 -0600 (= 01:13:39Z), 6 minutes later | OBSERVED, `target/phase15-logs/check-final/gates/check-summary.txt` and `git log` |

Statement of the code check (law 2), limited to what is established: `scripts/check.sh` passed (exit 0, 9 gates, 3,379 tests passed, 0 failed, 4 canceled) on the working tree that became `a6cc5fb`. Equality of the checked tree and the committed tree was NOT verified by hash; it rests on the orchestrator's statement (approval record update 4), and the orchestrator can check it. The record itself shows only HEAD `3610f6d` with `tree=dirty` at 01:07:51Z. The check log has 3,379 tests passed, 0 failed, 4 canceled (OBSERVED: sum of the `Tests:` lines in `gates/8-sbt-check.log`; the 4 canceled are in one 456-test suite, named "an object is written once and read back with its provenance", "a conditional item write behaves as the operational contract says", "the openCypher statements this module sends are accepted by the engine", "the vector filter wire form is the one the service understands"). The cause of the cancellation was not read and is unexplained.

Production commit acceptance: the approval record (update 1, last paragraph) leaves open whether a later HEAD than `4cd8c63` is acceptable as the commit the run executes at ("the human should confirm"). I found no recorded confirmation for the first window. For the final window the approval names `a6cc5fb`.

## 3. Timeline of the cloud windows (2026-11-19 and 20 UTC)

Three cluster windows, four attempts. Windows A attempts 1 and 2 used the same cluster (REPORTED by the brief; the run record of attempt 2 shows cluster A; no run record exists for attempt 1).

| Window | Cluster id | Commit | Spec rev | Run id | Outcome | Duration | Approx cumulative computed spend |
|---|---|---|---|---|---|---|---|
| A, attempt 1 | `j-0053892HHLSQS3T5P8A` | `fb15fac` | 1 (driver 2g) | none | `scripts/run-bounded-pipeline.sh` failed before the step at the baseline-capacity check: `aws emr list-instance-groups` does not exist. No step ran. Fixed in `17dc04f` ("baseline check uses list-instances"). | not recorded | about USD 1.0 after window A (see note) |
| A, attempt 2 | `j-0053892HHLSQS3T5P8A` | `17dc04f` | 1 (`9369f8c0...`, driver 2g) | `run-0f9efa89-d342-4de4-9650-45b52b58b6c8` | FAILED. Record: `status FAILED`, started 19:15:31Z, ended 19:29:44Z, `waitedSeconds` 840. The approval record says the step failed after "about 11.5 minutes" ("Application ... finished with failed status"). No step or container log reached S3. Cause NOT established. | EMR step 13:15:32 to 13:26:58 CST = 11.4 min (REPORTED by the orchestrator from `aws emr describe-step`; I did not read it); run record 19:15:31Z to 19:29:44Z = 14.2 min. Both are right: the run record closes when the state machine finishes (polling lag), so it measures a different thing than the EMR step | |
| B | `j-04685881TJKWBI79ZAX0` | `3610f6d` | 2 (`eae13454...`, driver 4g, broadcast off) | `run-3eebc980-3ca8-420b-a67a-d1d085d6072f` | FAILED. Record: started 20:58:12Z, ended 21:17:00Z, `waitedSeconds` 1110. REPORTED cause (manifest note, from the logs, which I did not read): driver `OutOfMemoryError` (self-kill, YARN AM exit 137) at about 818 s after AM start; driver log 5 GB from slow-listener lines for SQL plan events of about 227 MB each (about 1.16 million lines); `jstack` showed `AdaptiveSparkPlanExec.generateTreeString` nested; NodeManager limit 12288 MiB. Step and container logs did reach the new log bucket. | 18.8 min by run record | about USD 1.5 before window C (so about 0.5 for window B, COMPUTED by me as the difference of two tallies) |
| C | `j-04672041CTG0LNKRG4LZ` | `a6cc5fb` | 3 (`a4338896...`) | `run-05975a28-ccf7-475d-b915-054d499298c6` | SUCCEEDED. Record: `status SUCCEEDED`, started 2026-11-20T01:29:00Z, ended 02:07:34Z, `waitedSeconds` 2280. OBSERVED step times in `experiments/raw/exp-b-stage0/window3-describe-step.json` (updated 2026-11-20): Start 2026-11-19T19:29:01.522-06:00, End 20:06:28.224-06:00 (01:29:01Z to 02:06:28Z), 2246.702 s, about 37 min. | 37.4 min (step, OBSERVED in the archived describe-step), 38.6 min (run record) | about USD 2.0 total counted from the first apply of 2026-11-19 (REPORTED by the brief; the approval record estimated this window at about USD 0.5) |

Cost note: all figures are COMPUTED by the orchestrator from unverified list prices and are not billed amounts. I did not recompute them. The human stop was USD 2.20 and the ceiling USD 2.50 (approved 1.00 / 0.90, then 1.50 / 1.30, then 2.50 / 2.20), counted from the first apply of 2026-11-19. The approval record says no budget remained for another window. Teardown of window C verified clean at 02:16Z (REPORTED by the brief; no file read).

Order of approval versus start for window B: the approval record dates the approval of the retry manifest at "about 21:00Z" and the run record shows the step starting at 20:58:12Z. Both times are approximate or script-recorded, so I cannot show from the files that the approval came first. I record this as an open point, not as a violation.

Jars (OBSERVED, run records): windows A and B used the same jar sha256 `78815b01d61937ecc7db00e6e9b5b70b53b43c1a3d72b2150b4e41acc4d78314` (so the 17dc04f and 3610f6d builds contain the same Scala code), window C used `1d777ad20c33150f011171a79c66af838bd5639bd7926adfef641bfd8525796e`. `jarSource: built-here` in all three. `sampleSizeVerified: false` in all three (the declared 10,000 was not independently verified by the script).

## 4. Diagnosis of the window B failure and the local reproduction

REPORTED unless stated. The cause of window A attempt 2 is not established, because no logs reached S3. That window B's mechanism (huge SQL plan strings in the driver) also applies to window A is INFERRED, not shown.

Local reproduction, OBSERVED from `target/phase15-logs/exp-b-local-repro/` (the configuration of each run is read from file names and the brief, not from the launch scripts):

| Local run | Result | SparkContext uptime |
|---|---|---|
| `A-local2-2g` | `OutOfMemoryError: Java heap space` | 99,062 ms |
| `B-local4-2g` | `OutOfMemoryError` | 93,972 ms |
| `C-local2-3g` | `OutOfMemoryError`, EXIT=1 | 254,069 ms |
| `C-local2-4g` | `OutOfMemoryError`, EXIT=1 | 254,907 ms |
| `C-local2-6g` | pass, EXIT=0 (511 s wall) | 510,406 ms |
| `D-local2-3g-nobc` (broadcast off) | pass, EXIT=0 (586 s wall) | 584,248 ms |

Code change (OBSERVED in `git show --stat a6cc5fb`): `AnalyticsRun.scala`, `GraphAnalytics.scala` and `PathJobs.scala` under `modules/spark` changed, plus two new test files `BfsLineageSpec.scala` and `RecordBuildPlanSpec.scala`, the 10k spec and the manifest.

Effect of the change, locally:

- OBSERVED (I computed these from the local Spark event logs on 2026-11-19; script `experiments/analysis/exp-b-plan-event-sizes.py`, output `experiments/analysis/exp-b-plan-event-sizes.out`, sha256 of every input file in that output; method: `zstdcat` of every rolled `events_<n>_*.zstd` file in numeric order, one line = one event, length in characters after UTF-8 decode, "plan events" = `SparkListenerSQLAdaptiveExecutionUpdate` plus `SparkListenerSQLExecutionStart`, thresholds decimal 10,000,000 and 50,000,000 characters; nothing else heavy running, no sbt, no java process at the time). My earlier note that the figures could not be found in `target/phase15-logs` was right for those logs: the figures live in the event logs under `target/phase15-runs/exp-b-local-repro/`.

  | Run (event logs) | all events | largest line (chars) | lines over 10 MB | over 50 MB | plan events | plan-event chars (total) | plan largest | plan over 10 MB / 50 MB |
  |---|---|---|---|---|---|---|---|---|
  | `N-evlog-4g` (before) | 159,724 | 83,889,417 | 75 | 12 | 3,916 | 2,589,205,352 (2,469 MiB) | 83,889,417 | 75 / 12 |
  | `AFTER-evlog-4g` | 160,431 | 83,889,417 | 20 | 5 | 3,921 | 1,157,473,748 (1,104 MiB) | 83,889,417 | 20 / 5 |
  | `AFTER2-evlog-4g` | 132,982 | 83,889,417 | 20 | 5 | 3,940 | 1,074,441,604 (1,025 MiB) | 83,889,417 | 20 / 5 |
  | `AFTER3-evlog-4g` (final code) | 133,794 | 1,136,368 | 0 | 0 | 3,944 | 130,094,560 (124 MiB) | 1,136,368 | 0 / 0 |

  The largest line in every run is a `SparkListenerSQLAdaptiveExecutionUpdate`. The brief's "2,469 MB to 124 MB" are MiB (divide characters by 1,048,576), and they agree with my totals; "75 to 0" and "83,889,417 to 1,136,368" agree exactly. The identical maximum 83,889,417 in three runs is a fact I did not investigate (INFERRED, untested: a size cap in the logging path). The intermediate runs `AFTER` and `AFTER2` still contained 20 lines over 10 MB, so only the final code (`AFTER3`) removed them. I did not total all-event characters (the orchestrator's own count over all lines gave 3.45 GB and 1.83 GB; I did not reproduce those two totals).
- OBSERVED wall time (`/usr/bin/time` real, local, 4g, event log on): before `N-evlog-4g` 604.20 s; after `AFTER3-evlog-4g` 562.58 s. The two intermediate runs `AFTER-evlog-4g` (636.11 s) and `AFTER2-evlog-4g` (617.89 s) were slower than the before run. Given the same-settings spread of 31 percent that the manifest of exp-c records, no wall-time gain from the change is established.
- OBSERVED output equality: `cmp-D-local2-3g-nobc-vs-AFTER3-evlog-4g.log` ends `datasets=259 multisetEqual=259 mismatch=0 sameRowOrder=259 rows=343253`. The same line appears for the comparison with `AFTER-evlog-4g` and for `AFTER2` against `AFTER3`.
- OBSERVED tests: `target/phase15-logs/bfs-lineage/full3.log`: `sparkAnalytics/test` 76 succeeded, 0 failed, EXIT=0. The red/green runs of the two new plan-size tests exist (`red2.log`, `rbp-red1.log`, `t45-red.log` each show 1 failed; `green3.log`, `rbp-green1.log`, `t45-green.log` show 0 failed). `green2.log` shows a failed green attempt, and `red1.log` shows 0 failed, so not every red run is a clean red. I did not read the test bodies.

## 5. Observed result of window C

Run record: `target/pipeline-runs/run-05975a28-ccf7-475d-b915-054d499298c6-spark.json` (sha256 `37cc6d63f36ff6a4c63773cf5210f5ba3ec1ceb72f9a46b5cd59608ce0d38abc`): `status SUCCEEDED`, `stages ["spark-analytics"]`, `gitSha a6cc5fb4446ae1c1e9adb594a2edacb9940f5355`, `clusterRuntime spark`.

REPORTED, not verifiable from the files I read (no S3 listing was available to me): 259 output tables each with `_SUCCESS`, 523 objects, 51,220,361 bytes; driver container log 2,182,026 bytes compressed.

Cloud versus local comparison, OBSERVED in `target/phase15-logs/exp-b-cloud-diag/cmp/cmp.log` (sha256 `1be4bf8d24e29072c58ed6a2fafbe99c45450077f59e46a6dcca84d87ab9e4c6`; the file holds two identical `RESULT` lines, one per local reference `AFTER3-evlog-4g` and `D-local2-3g-nobc`, produced by `CmpNorm.java`, an untracked scratch tool, sha256 `36724e389fd87ac1a2e7ec1706660003ca2f97fd3c870990d7d126eb4b98f2ee`):

`RESULT tablesCompared=259 missing=0 rowCountDiffTables=0 schemaDiffTables=0 rawEqual=4 equalAfterRunIdNorm=257 equalAfterRunId+codeVersionNorm=257 remainingDiffFloatOnly(<=1e-9)=2 remainingDiffOther=0 rowsLocal=343253`

Reading: 4 tables are byte-equal as rows, 257 are equal after replacing the run-id token (and the code-version token), 2 `temporal-summary` tables differ only in float values (printed maximum relative differences 1.15e-16 and 1.67e-16 for `yearly-2016_yearly-2017` and `yearly-2017_yearly-2018`). The run-id normalization is by design, because the run id differs between the local reference and the cloud run, so provenance run-id fields are excluded from this equality. 343,253 rows were compared.

Wall time: the step took about 37.4 min (2246.7 s, OBSERVED in the archived describe-step Timeline, updated 2026-11-20; the run record gives 2280 s waited). The passing local runs of the same job at 3g or 4g took 562.58 s (`AFTER3`), 586.12 s (`D`), 604.20 s (`N`), 617.89 s (`AFTER2`) and 636.11 s (`AFTER`) of wall time (`/usr/bin/time` real; the brief quotes 563 to 618 s). So the cloud step took about 3.5 to 4.0 times as long (COMPUTED from 2247 s). One run per configuration; the reasons for the difference are INFERRED and untested: one core node with one executor, checkpoints written to S3, YARN start-up, and a different Spark runtime (Amazon Spark `4.1.1-amzn-0` on EMR versus open-source 4.1.1 locally, per the manifest note).

## 6. Decision

There is no decision rule for Stage 0 in the manifest and none was approved. The following is a factual outcome, not a hypothesis verdict: the pipeline's `spark-analytics` step completed on EMR with the fixed code and the spec revision 3, and its output matched the local output except for 2 float-only tables. Two earlier attempts (spec revisions 1 and 2) failed, and one attempt failed before the step.

## 7. Limitations

- Stage 0 only: one core node fixed, 10k only. No scale-out, no scale-in, no measurement of managed scaling, no cost curve, no 50k cloud run, and none of H1 to H3 is tested.
- A single run per configuration; the one success is n = 1. No uncertainty can be stated.
- Window A attempt 2 left no logs, so its failure cause is unknown. Window B's cause rests on the manifest note and the orchestrator's brief, not on logs I read.
- The code check ran on the uncommitted tree at HEAD `3610f6d`, 6 minutes before the commit `a6cc5fb`. Equality of the checked and committed trees was not verified by hash. 4 tests were canceled with no explanation.
- The EMR runtime differs from the local one. The local effect of the code change on plan size is OBSERVED in the local event logs (section 4); the effect on EMR is not proven by anything except that window C succeeded.
- The three windows differ in code (`17dc04f`, `3610f6d`, `a6cc5fb`), in spec revision and in manifest hash; they are not repeated measurements of one configuration.
- Costs are computed from unverified list prices and are not billed amounts. The ceilings were human stop rules, not AWS-enforced.
- Raw run records are under `target/pipeline-runs/` and logs under `target/phase15-logs/` (git-ignored, writable, so not an immutable location). I computed sha256 values for the run records and the comparison log (listed here) at report time, not at collection time. EMR step and container logs are in S3; I did not read them.
- A comparison tool (`CmpNorm.java`) is an untracked scratch tool.

## 8. What is NOT established

- Any elasticity behavior of EMR managed scaling for this job.
- Why the cloud step is slower than the local run.
- That the code change alone fixed the failure on EMR (the spec changed in revision 3 too, and window A attempt 2 and window B differ in spec and code).
- That a 50k run would succeed on EMR, or its cost.
- That the 4 canceled tests are harmless.
- Billed cost.

## 9. Reproduction pointers

| What | Path |
|---|---|
| Manifest and spec | `experiments/manifests/exp-b-elasticity-v1.yaml`, `scripts/pipeline-specs/exp-b-spark-10000.json` |
| Plan | `reports/experiments/elasticity-plan-v1.md` |
| Approval records | `target/phase15-logs/smoke-approval-2026-11-19.md` (sha256 `92d6906274e1bc409220d2b4b0bc3205784b1bcacd101163fce180d080fb9f57`) |
| Run records | `target/pipeline-runs/run-0f9efa89-d342-4de4-9650-45b52b58b6c8-spark.json` (sha256 `fdadbdea09e3b4cfb4f8915f43d0f688b00dfc929acd504f42df69cd733219c0`), `run-3eebc980-3ca8-420b-a67a-d1d085d6072f-spark.json` (`c9c8d811d6f0ad31baec1a8588fbcf91971b2d9800814f3ef1e600b5722a9aea`), `run-05975a28-ccf7-475d-b915-054d499298c6-spark.json` (`37cc6d63f36ff6a4c63773cf5210f5ba3ec1ceb72f9a46b5cd59608ce0d38abc`) |
| Cloud versus local comparison | `target/phase15-logs/exp-b-cloud-diag/cmp/cmp.log`, `run-cmp.sh`, `CmpNorm.java` |
| Local reproduction | `target/phase15-logs/exp-b-local-repro/` (`*.log`, `done*.txt`, `cmp-*.log`) |
| Code change tests | `target/phase15-logs/bfs-lineage/` (`full3.log`, red and green logs) |
| Full check | `target/phase15-logs/check-final/gates/check-summary.txt` (sha256 `f35e3825ebbc06530d466cc04b746bab013ed6953a1b651b237f6d8006c9cf1d`), `8-sbt-check.log` |
| Cloud command (run by the human, not by me) | `scripts/run-bounded-pipeline.sh` with the 10k spec; plan, apply, teardown by the human outside agent sessions |

## 9b. Archived raw data (added 2026-11-19, after the report text above was written)

Small raw files were copied or captured into `experiments/raw/exp-b-stage0/`. Checksums of every archived file (and of the capture log and redaction log) are in `experiments/raw/checksums.sha256` (24 entries now; first check: 23 lines, 0 failures at 2026-11-20T03:16Z. After the last edits of `CAPTURE-COMMANDS.txt`, `REDACTION-LOG.txt` and the new `cmp-tool-sha256.txt`, the orchestrator re-ran `cd experiments/raw && shasum -a 256 -c checksums.sha256`: zero non-OK lines, all 24 OK. Verified by the orchestrator, output observed by the orchestrator; I ran the same check once myself with the same result, 0 non-OK lines of 24 entries). Each file's capture time and exact command are in `experiments/raw/CAPTURE-COMMANDS.txt`; capture scripts are in `experiments/raw-capture-scripts/`.

| What | Archived path | Source |
|---|---|---|
| Window 3 step (state, timeline: Start 2026-11-19T19:29:01 -06:00, End 20:06:28 -06:00, state COMPLETED) | `experiments/raw/exp-b-stage0/window3-describe-step.json`, `window3-list-steps.json` | `aws emr describe-step` / `list-steps`, cluster j-04672041CTG0LNKRG4LZ, step s-06139932DXT336JLP62U |
| Window 3 cluster | `window3-describe-cluster.json` | `aws emr describe-cluster` |
| Window 3 instances | `window3-list-instances-CORE.json`, `window3-list-instances-MASTER.json` | `aws emr list-instances --instance-group-types CORE / MASTER` |
| Failed windows (clusters j-04685881TJKWBI79ZAX0, j-0053892HHLSQS3T5P8A), both still queryable | `failed-<cluster>-describe-cluster.json`, `-describe-step.json`, `-list-steps.json` | same calls |
| Run records (3) | `run-record-window3-05975a28.json`, `run-record-failed-0f9efa89.json`, `run-record-failed-3eebc980.json` | copies from `target/pipeline-runs/`; sha256 equal to the values in section 9 |
| Cloud versus local comparison | `cloud-vs-local-cmp.log` | copy; sha256 equal to the value in section 4 |
| Plan-size evidence | `exp-b-plan-event-sizes.out` | copy from `experiments/analysis/` |
| Full check summary | `check-summary.txt` | copy; sha256 equal to the value in section 9 |

Redaction: the three `describe-cluster.json` files held the AWS account id (3 occurrences each, in ARNs); it was replaced with `<account>` in the archived copies. The sha256 of each original is in `experiments/raw/REDACTION-LOG.txt`; the originals were kept outside the repository (session scratch space, not durable). CORRECTION 2026-11-20 (the earlier sentence "no remaining hit" was too broad). What was scanned: every file under `experiments/` and `reports/experiments/` for the literal account id (after redaction no file contains it, including the capture scripts, from which the literal and the profile name were removed on 2026-11-20) and for any standalone 12-digit number. The only 12-digit hits left are millisecond timings in `experiments/raw/exp-c/run-records.jsonl` and `campaign-records.jsonl`, hex digits inside sha256 lines, application ids and UUID tails. The scan for `AKIA`, `secret`, `token` and `password` was run on the archived raw files in the first pass only, and it was not repeated across all of `experiments/` (`experiments/README.md` and several manifests contain those words as plain text, not as values; I did not read them for values). The S3 bucket name (contains the owner's handle) and local home-directory paths remain in the files.

What is immutable: the archived files are checksummed, and become immutable in the sense of the manifest only once the human commits them; until then they are writable files in the working tree. What is not: the originals under `target/` (git-ignored, writable), the S3 EMR step and container logs (not archived), the Spark event logs and local reproduction outputs under `target/phase15-runs/` and `target/phase15-logs/` (not archived; large), the tracked manifest and spec (tracked by git; their sha256 values are in sections 2 and 9 as recomputed earlier, and were NOT re-captured into the archive because the Bash hook blocked the command, see the run report). The EMR API output is a point-in-time capture on 2026-11-20T03:15Z (UTC), not collection-time data from the runs.

## 10. Next

1. Decide whether the experiment continues. The approval record says the Stage 0 smoke is approved only for this scope and that no budget remains in the USD 2.50 ceiling for another window; any further cloud window (scaled window, 50k) needs a new human approval with a cost estimate.
2. Orchestrator and human: settle the open points: that the committed tree equals the checked tree (a re-run of `scripts/check.sh` on a clean `a6cc5fb` would remove the doubt, if wanted), why 4 tests were canceled, and the commit-acceptance and approval-order questions in sections 2 and 3.
3. Copy the three run records and the comparison log to an immutable location with checksums taken at that moment (I can do it on request).
4. Report the local scalability result separately and only as one-machine scalability: `reports/experiments/exp-c-local-scalability-results-v1.md`.
