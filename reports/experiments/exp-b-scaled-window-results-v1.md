# Exp B scaled window: results v1 (one scaled run, 10k, managed scaling 1 to 3 core nodes)

Author: experiment-engineer (stage S18), written 2026-11-20 UTC from raw files. Revision 1a (2026-11-20, after the final capture): the values the first draft marked RELAYED for the end of the run are now read from five final raw files (`run-record-ab9f209b-final.json`, `describe-cluster-final.json`, `list-instances-ALL-final.json`, `cw-IsIdle-tail.json`, `cw-CoreNodesRunning-tail.json`, checksums in `experiments/raw/checksums-scaled-final.sha256`). The final capture used read-only AWS calls (describe-cluster, list-instances, cloudwatch get-metric-statistics). No registered script, no sbt, no commit was made.

Label key: OBSERVED = read in a raw file or recomputed by me from a raw file (source named). COMPUTED = derived by me from raw values with stated arithmetic. RELAYED = told to me by the orchestrator, not read in a raw file. ASSUMED = reasoned or remembered. UNVERIFIED = not checked and able to change a conclusion. INFERRED = my reasoning from observations.

Status of the classification: recorded by the human on 2026-11-20 as: no scale-out, both readings shown (human decision, via chat, relayed to me by the orchestrator; I did not read the chat). Managed scaling did not add a node. The result is FAILURE under the Maximum and Average readings and NO_SCALE_OUT_DEMAND_BELOW_THRESHOLD under the Minimum reading. The pre-registered rule did not name the statistic. The cause stays UNVERIFIED. P2 (NO_DIFFERENCE_DISTINGUISHABLE) and P3 (PASS) are computed outcomes from the raw files, not human-chosen labels.

## 1. Purpose, design and pre-registered rules

- Purpose (OBSERVED, manifest `hypothesis`): an existence-and-timing test of EMR managed scaling for the Spark step (S06) on the 10k DBLP cohort. It is NOT a speedup claim. The word elasticity is used only for what was observed.
- Design A of plan v2: one scaled window, one 10k step, 1 primary plus 1 core m5.xlarge at start, managed scaling min 1, max 3 core nodes, idle timeout 1200 s. Spark `spark.dynamicAllocation.maxExecutors` is 6 in this run and 2 in the baseline (the only spec difference, per the manifest `diff_against_rev3`, OBSERVED by the manifest author; I did not re-diff rev 3).
- Manifest: `experiments/manifests/exp-b-elasticity-scaled-v2.yaml`, sha256 `c67b4bb9c8b2d147668dda65f1a59107d7a738527a3e1cd873044fe45e9fd6a1` (OBSERVED, re-measured by me today with shasum -a 256, equal to the value in the task). Spec `scripts/pipeline-specs/exp-b-spark-10000-scaled.json`, sha256 `c1a43ac429d8a66e68f8c31daf36594239d8c5141a930c86681a3d87f174e10f` (OBSERVED, re-measured). Approval: RELAYED and read in `target/phase15-logs/smoke-approval-2026-11-19.md` Update 6 (human, chat, 2026-11-20): "Approve, ceiling 2.00 / stop 1.70", naming these two sha256 values and commit c6a431d.
- Pre-registered rules (manifest `decision_rules`, accepted by the human 2026-11-20, not changed after the run):
  - P1 SUCCESS: an extra core instance reaches Ready while the step runs, and a core instance later gets an End time not caused by teardown or idle termination.
  - P1 PARTIAL: extra core nodes appeared, none released.
  - P1 FAILURE: "ContainerPending greater than 0 for at least 10 consecutive minutes while the step ran, and CoreNodesRunning stayed 1. Reported as no scale-out under this job configuration. It is not repaired and does not falsify managed scaling in general."
  - P1 NO_SCALE_OUT_DEMAND_BELOW_THRESHOLD: CoreNodesRunning stayed 1 and ContainerPending above 0 for less than 10 consecutive minutes.
  - P2 noise band: plus or minus 30 percent of 2247 s, 1573 s to 2921 s (ASSUMED band, from local runs; cloud spread UNVERIFIED). No confidence interval for n below 3.
  - P3: 259 tables, multiset-equal to the local reference except float last-digit differences.

## 2. What was run

OBSERVED unless marked.

- Production commit: `c6a431d99f8d91b4e5e71d52d310a4c58c7da0db` (`run-record-ab9f209b.json` field gitSha, and `tfplan-...meta` git_sha). The first archived record (`run-record-ab9f209b.json`, kept unchanged) shows `status: STARTED`, `endedUtc: ""` because it was copied while the run was in progress. The final record (`run-record-ab9f209b-final.json`, sha256 `c643772bb4b95e4feb16e9f6a1dde9e1d14aa62eaccd0aa8ca09454171115b2a`, OBSERVED) shows `status: SUCCEEDED`, `startedUtc: 2026-11-20T03:47:18Z`, `endedUtc: 2026-11-20T04:26:53Z`, `waitedSeconds: 2340`, `stages: [spark-analytics]`, `sampleSizeDeclared: 10000` and `sampleSizeVerified: false`, same gitSha, jarSha256 and clusterId as the first record. The record holds no table counts or row counts, so the "counts" of the run are NOT in it (the table counts come from the P3 comparison log instead, see section 7). The pipeline's endedUtc (04:26:53Z) is 144.8 s after the step End (04:24:28.225Z, COMPUTED); why is not shown in the record (UNVERIFIED, for example a poll interval). check evidence for the code: RELAYED through the manifest (`scripts/check.sh` passed on the working tree that became a6cc5fb, 3,379 tests passed, equality of tree and commit not verified by hash), not re-read here.
- Run id: `run-ab9f209b-09f7-4383-abf9-47d4af360146`, dataset dblp 2026-11-01, declared sample 10000, jar sha256 `1d777ad20c33150f011171a79c66af838bd5639bd7926adfef641bfd8525796e`, built-here.
- Settings (manifest `terraform_settings_to_export`, `script_environment`; not re-read from the human's shell): `TF_VAR_enable_emr_spark=true`, `TF_VAR_enable_emr_mapreduce=false`, `TF_VAR_emr_core_instance_count=1`, `TF_VAR_emr_managed_scaling_min=1`, `TF_VAR_emr_managed_scaling_max=3`, `TF_VAR_emr_idle_timeout_seconds=1200`, `SC_OPS_EMR_CORE_BASELINE=3`.
- Managed scaling policy read back from EMR (`managed-scaling-policy.json`): UnitType Instances, Minimum 1, Maximum 3, MaximumOnDemand 3, MaximumCore 3.
- Cluster `j-0076602SSP60ST42WDB`, name scholarchain-course-spark, release emr-spark-8.1.0, instance-group collection, ScaleDownBehavior TERMINATE_AT_TASK_COMPLETION, no `AutoTerminationPolicy` field in describe-cluster (`describe-cluster.json`, checked with jq `has`: false). The idle timeout of 1200 s therefore is not visible as a field in either cluster record (`describe-cluster-final.json` also has no `AutoTerminationPolicy` field); the configured value is RELAYED through the manifest. The 1200 s value is read from EMR's own termination message in `describe-cluster-final.json`, "after 1200 idle seconds" (OBSERVED).
- Inputs and output: exports under `experiments/elasticity-v1/in/10000/` in the curated bucket (31 objects, 28,560,829 bytes, listed by the human, per the approval record Update 6, RELAYED). Output prefix: `experiments/elasticity-v1/out/10000/run=run-ab9f209b-09f7-4383-abf9-47d4af360146/` (from the spec `out=` argument, OBSERVED).

Timeline (UTC; the AWS CLI files carry -06:00 offsets, UTC = local plus 6 h):

| Event | UTC | Source |
|---|---|---|
| Plan file created | 03:40:00 (20261120T034000Z) | `tfplan-c6a431d-20261120T034000Z.meta` OBSERVED |
| Apply started | about 03:41 | RELAYED |
| Cluster created | 03:41:16.639 | `describe-cluster.json` OBSERVED |
| Primary and core instances created | 03:41:30.359 and 03:41:30.342 | `list-instances-ALL-no-filter.json` OBSERVED |
| Primary ready, core ready | 03:45:18.899 and 03:45:58.387 | same, OBSERVED |
| Cluster ready (WAITING) | 03:46:06.392 (289.8 s after creation, COMPUTED) | `describe-cluster.json` OBSERVED |
| Step created and started | 03:47:19.412 and 03:47:19.859 (363.2 s after cluster creation, COMPUTED) | `describe-step.json` OBSERVED |
| First minute with ContainerPending max above 0 | 03:49 | `cw-ContainerPending.json` COMPUTED |
| Step ended, state COMPLETED | 04:24:28.225 | `describe-step.json` OBSERVED |
| Evidence capture of EMR and CloudWatch | 04:25:51 to 04:26:32 (cluster still WAITING, 2 instances RUNNING) | `CAPTURE-COMMANDS.txt` OBSERVED |
| Pipeline run ended, status SUCCEEDED | 04:26:53 | `run-record-ab9f209b-final.json` OBSERVED |
| Cluster ended (TERMINATED) | 04:47:51.687 (instances ended 04:47:51.634 both) | `describe-cluster-final.json` and `list-instances-ALL-final.json` OBSERVED. EMR's own message: "Terminated according to the attached auto-termination policy after 1200 idle seconds", code USER_REQUEST |
| Human deleted EMR's endpoint and ran the teardown apply (0 added, 1 changed, 14 destroyed in the second apply, task definition replaced) | after 04:47:51 | RELAYED |
| Clean state verified (0 clusters, only S3 and DynamoDB gateway endpoints, 0 ECS tasks) | 05:07 | RELAYED |

Raw integrity: `shasum -a 256 -c checksums-scaled.sha256` was run in `experiments/raw/` today. It lists 42 files and printed no mismatch line (I filtered the output to non-OK lines and saw none). I did not paste a count of OK lines, so "42 of 42 OK" is stated from the empty filter result only. In the follow-up, `shasum -a 256 -c checksums-scaled-final.sha256` printed OK for all 5 final files (OBSERVED, pasted), and the same filter on `checksums-scaled.sha256` again printed no non-OK line.

## 3. Observed results

Recomputed by me from the raw JSON with a local script (scratchpad, not committed; Python on `cw-*.json`, `list-instances-*.json`, `describe-*.json`). The values agree with `ANALYSIS-NOTE.txt`; I did not copy them.

| Quantity | Value | Source and label |
|---|---|---|
| Step state | COMPLETED | `describe-step.json`, OBSERVED |
| Step wall time (End minus Start) | 2228.366 s (37 min 08.4 s) | COMPUTED from `describe-step.json` |
| Baseline step wall time (window 3, 1 fixed core, maxExecutors 2) | 2246.702 s | COMPUTED from `exp-b-stage0/window3-describe-step.json` (Start 01:29:01.522Z, End 02:06:28.224Z) |
| Difference | -18.3 s (-0.8 percent) | COMPUTED; n=1 versus n=1 |
| Pre-registered band | 1573 to 2921 s; 2228.4 s is inside | COMPUTED against the manifest band (ASSUMED band) |
| CORE instances ever created | 1 (unfiltered list holds 2 instances in total: 1 MASTER, 1 CORE, both m5.xlarge ON_DEMAND, both RUNNING) | `list-instances-ALL-no-filter.json`, OBSERVED. The TERMINATED, PROVISIONING, BOOTSTRAPPING, AWAITING_FULFILLMENT and TASK lists each hold 0 instances |
| Scale-out request, scale-out ready, scale-in timestamps | none exist | COMPUTED from the lists above |
| CoreNodesRequested | min 1, max 1 over 43 datapoints (03:44 to 04:26Z) | `cw-CoreNodesRequested.json`, COMPUTED |
| CoreNodesRunning | 0 at 03:44 to 03:46Z, then 1 at every minute 03:47 to 04:25Z (42 datapoints, max 1) | COMPUTED |
| CoreNodesPending | max 0 (8 datapoints) | COMPUTED |
| TaskNodesRequested, TaskNodesRunning | 0 in all 43 datapoints | COMPUTED |
| ContainerPending, maximum of the 60 s maxima | 10 (03:58 to 04:04Z), 40 datapoints 03:46 to 04:25Z | COMPUTED |
| Longest run of consecutive minute datapoints with ContainerPending Maximum above 0 | 21 minutes, 03:49Z to 04:09Z inclusive; Average above 0 in each (smallest 0.385) | COMPUTED. Other runs: 04:13 to 04:14Z (2), 04:16 to 04:24Z (9). Minutes 04:10 to 04:12 and 04:15 were 0. 32 of 40 minutes had Maximum above 0 |
| ContainerPending Minimum | 0.0 in all 40 minute datapoints, including the 21-minute run | COMPUTED; see the caveat below |
| ContainerPendingRatio max | 5.0 | COMPUTED |
| ContainerAllocated max | 2 (value 2 in every minute from 03:50 to 04:24Z; Average 0 before 03:48) | COMPUTED |
| MemoryAllocatedMB max | 8960 (8 datapoints) | COMPUTED. Equals 4864 + 4096, the driver plus one executor of the plan arithmetic |
| MemoryAvailableMB min, MemoryTotalMB | 3328 and 12288 (constant 3328 from 03:50Z while the step ran) | COMPUTED |
| YARNMemoryAvailablePercentage min | 27.083 (equal to 3328 / 12288), constant from 03:50Z; 100 before the step | COMPUTED |
| AppsFailed | max 0 (8 datapoints), AppsPending max 0, AppsRunning max 1, MRLostNodes 0, MRActiveNodes 1 throughout | COMPUTED |
| IsIdle | 1 at 03:46 to 03:47Z (before the step), 0 from 03:50Z to 04:24Z; tail file (04:20 to 04:55Z requested, 28 datapoints 04:20 to 04:47Z): 0 through 04:24Z, 04:25Z Maximum 1, Average 0.833, Minimum 0, then Maximum, Average and Minimum all 1 at every minute 04:26 to 04:47Z. The last datapoint is 04:47Z (Maximum 1) | `cw-IsIdle-tail.json`, COMPUTED. The 04:25Z Average 0.833 is 5 of 6 samples idle if 6 samples per minute (sample count not requested, so the idle start time inside the minute, about 04:25:10Z, is INFERRED) |
| CoreNodesRunning, tail | 1 at every minute 04:20 to 04:46Z; 04:47Z Maximum 1, Average 0.667, Minimum 0 (the node set ended during that minute, consistent with the 04:47:51Z end time) | `cw-CoreNodesRunning-tail.json`, COMPUTED. Still no minute above 1 anywhere in the window |
| Cluster end and instance end | Cluster TERMINATED, CreationDateTime 03:41:16.639Z, ReadyDateTime 03:46:06.392Z, EndDateTime 04:47:51.687Z. Both instances (the group type is not a field I read in this listing; which one is MASTER and which CORE comes from the earlier filtered lists) ended 04:47:51.634Z, instance reason code INSTANCE_FAILURE "Instance was terminated." (it is the code EMR gives at cluster termination here; no instance had an End time before the cluster) | `describe-cluster-final.json`, `list-instances-ALL-final.json`, OBSERVED. The list holds exactly 2 instances, no third in any state |
| Pipeline final status | SUCCEEDED, 03:47:18Z to 04:26:53Z (2375 s, COMPUTED), waitedSeconds 2340 | `run-record-ab9f209b-final.json`, OBSERVED. No counts in the record |
| Step end to cluster termination | 1403.46 s (23 min 23.5 s) | COMPUTED from the step End 04:24:28.225Z (`describe-step.json`) and the cluster EndDateTime 04:47:51.687Z (`describe-cluster-final.json`), both OBSERVED. Step end plus 1200 s is 04:44:28Z; the termination came 203.5 s later. EMR's message says "after 1200 idle seconds". The final files do not explain the 203.5 s. IsIdle first reads 1 inside the 04:25Z minute (INFERRED idle start about 04:25:10Z, which is about 42 s after the step End), and 04:25:10Z plus 1200 s is 04:45:10Z, still about 161 s before the observed end. How EMR counts idle time (for example a different idle start, a periodic check interval, or the 5 minute metric cadence) is UNVERIFIED |
| Step-End-to-termination reading | The 1200 s timeout was applied, but the observed gap from the step End is 1403.5 s, not 1200 s | COMPUTED; the earlier draft's 1402.8 s used a RELAYED termination time of 04:47:51Z and is superseded |
| Baseline for comparison: cluster creation to step start | 13 min (about 780 s, from the manifest recheck; I did not recompute it here) | RELAYED through manifest text |

Caveat on the ContainerPending reading (OBSERVED, matters for the classification): the Minimum of ContainerPending is 0 in every minute, including all 21 minutes of the longest run. The Average is above 0 in those minutes (0.385 to 4.31) and the Maximum is above 0. So within each minute, pending was 0 at some sample and above 0 at another. CloudWatch sample counts were not requested, so how many samples each minute holds, and for how long each minute was pending, are not shown. The rule says "ContainerPending greater than 0 for at least 10 consecutive minutes". I read it as "minute datapoint Maximum above 0 in each of 10 consecutive minutes", which is how the ANALYSIS-NOTE reads it. Under a stricter reading (Minimum above 0), pending never lasted one full minute and the outcome would be NO_SCALE_OUT_DEMAND_BELOW_THRESHOLD. The manifest does not say which statistic. The human should decide the reading when confirming.

Not measured here: step or container logs, per-sample pending counts, table or row counts in the pipeline run record, node-level YARN reports, and the output tables themselves (only the P3 comparison log, produced by the spark-engineer, covers them; section 7). Still RELAYED (not in any raw file): the apply start time, the teardown apply details, the clean-state check at 05:07Z, the 31 input objects and 28,560,829 bytes, the manifest-recorded settings (idle timeout configured value, scaling min and max as passed to Terraform; the policy read back from EMR is OBSERVED), the `scripts/check.sh` result, and the instructor's reply.

## 4. Classification by the manifest rules (recorded by the human: no scale-out, both readings shown)

- P1 outcome: FAILURE under the Maximum and Average readings, NO_SCALE_OUT_DEMAND_BELOW_THRESHOLD under the Minimum reading (see the readings issue below); proposed, the human decides. Under the Maximum and Average readings the facts are: no extra core instance (CoreNodesRunning stayed 1, CoreNodesRequested stayed 1, one CORE instance ever created), and ContainerPending Maximum above 0 in 21 consecutive minute datapoints inside the step window (threshold 10). Not SUCCESS or PARTIAL (no extra instance, no End time on any instance). Not INCONCLUSIVE (step COMPLETED, timelines and metrics present, the step ran 37.1 minutes, cluster reached WAITING in 4.8 minutes). SCALE_IN_INTERRUPTED_STEP does not apply (step COMPLETED).
- Dependence on the statistic (readings issue). The rule says "ContainerPending greater than 0 for at least 10 consecutive minutes" and the manifest does not name the CloudWatch statistic. The raw file `cw-ContainerPending.json` shows, per minute, Maximum above 0 for 21 consecutive minutes (03:49Z to 04:09Z), while the per-minute Minimum was 0 in every one of the 40 minutes. The two readings give different outcomes:
  - Maximum reading (pending above 0 at some sample in each minute): 21 consecutive minutes is at least 10, CoreNodesRunning stayed 1, so P1 FAILURE.
  - Minimum reading (pending above 0 at every sample in the minute): no minute qualifies, so the longest run is 0 minutes, below 10, CoreNodesRunning stayed 1, so P1 NO_SCALE_OUT_DEMAND_BELOW_THRESHOLD.
  - An Average reading (Average above 0 in each minute) gives the same 21 minutes as the Maximum reading, so it yields FAILURE too (COMPUTED, section 3).
  The experiment-engineer does not choose between them after seeing the data. The human decided (2026-11-20) to record both readings rather than pick one. The instance and node facts are the same under both readings.
- Caveat required by the rule: no scale-out under this job configuration. It is not repaired and does not falsify managed scaling in general.
- P2: NO_DIFFERENCE_DISTINGUISHABLE (2228.4 s against 2246.7 s, inside the assumed band, n=1 versus n=1). FASTER would also have required P1 SUCCESS or PARTIAL.
- P3: PASS as the rule words it, from the spark-engineer's comparison log read by me (section 7): 259 tables, 0 missing, 0 row-count or schema diffs, 2 float-only pairs (largest relative difference 1.67e-16), 0 other. Proposed, awaiting the human like the rest.
- Status: recorded by the human on 2026-11-20 as "no scale-out, both readings shown" (human decision, via chat). The rule did not name the statistic, and this report says so. The cause stays UNVERIFIED.

## 5. Interpretation (INFERRED, not observation)

What the data are consistent with:

- INFERRED: only one executor could be placed per core node. OBSERVED (CloudWatch, `cw-MemoryTotalMB.json` and related files): MemoryTotalMB 12288, MemoryAllocatedMB 8960, MemoryAvailableMB 3328, ContainerAllocated 2 (driver plus one executor). INFERRED from plan section 2.1 (the arithmetic is ASSUMED, the 12288 MiB node limit from the plan is RELAYED, while the metric MemoryTotalMB 12288 is OBSERVED): driver 4864 MiB plus executor 4096 MiB equals 8960, which matches the observed allocated memory exactly; a second executor needs 4096 MiB against 3328 MiB free, so it cannot fit.
- The pending containers were most likely further executor requests of 4096 MiB each, from Spark dynamic allocation with maxExecutors 6. INFERRED, UNVERIFIED (no driver or YARN log was captured). The maximum of 10 pending containers is more than the 5 additional executors that maxExecutors 6 allows with 1 running; why the metric reaches 10 is not explained by the raw data (UNVERIFIED; for example duplicate or re-issued requests).
- The pending count flickered (Minimum 0 in each minute, Maximum above 0, ContainerAllocated constant at 2). INFERRED: demand was intermittent at sample resolution rather than a steady backlog. UNVERIFIED.

Why EMR did not add a node: no cause is established. Hypotheses, each UNVERIFIED:

| # | Hypothesis | Evidence that would distinguish it |
|---|---|---|
| H-a | EMR managed scaling for YARN does not use ContainerPending alone, and its demand calculation judged the cluster sufficient (for example it weighs available memory or vCores, and 27 percent was free) | EMR managed scaling documentation on the metrics and algorithm used (the human should read it; it was NOT read here) |
| H-b | The intermittent pending (Minimum 0 every minute) never met a minimum sustained evaluation period | Documentation of the evaluation period and aggregation; per-sample ContainerPending (CloudWatch at a finer period or sample counts) |
| H-c | Managed scaling evaluates only some metrics at 5-minute granularity or with a delay, and with cluster usage this pattern is below its trigger | Documentation; a second window with a longer or steadier demand |
| H-d | The core node count is limited by policy or by group settings in a way that suppresses scale-out (the policy reads Min 1, Max 3, MaximumCore 3, so a limit seems unlikely, but the group state was not read) | `list-instance-groups` or describe-cluster instance-group fields, scaling events in the EMR console or event stream (not captured) |
| H-e | Managed scaling was in an initial period after cluster creation or step start during which it does not act | Documentation; the timeline relative to a longer run |
| H-f | Something about this account or region (service-linked role, quota) blocked the request silently | CloudTrail or EMR cluster events (not captured; no call made here) |

Read before deciding: the AWS documentation "Use managed scaling in Amazon EMR" (how scale-out decisions are made for YARN, the metrics used, the evaluation period). I did not read it and nothing in this report depends on it.

## 6. Limitations

- One scaled run against one baseline run; no confidence interval, no mean. Cloud variance is unknown (UNVERIFIED), the band is ASSUMED.
- The baseline used maxExecutors 2 and the scaled run 6, so the two runs differ in two things (policy and executor ceiling). Equal wall times (-0.8 percent) are consistent with both runs having had one executor (INFERRED).
- No scale-in could be observed: no node was added, so scale-in behaviour, including the risk of scale-in killing the step, was not tested. The idle auto-termination observed is not a scaling result.
- Cost and node-hours rely on ASSUMED prices (computed cost table below, in this section); the termination time is now OBSERVED (04:47:51.634Z for the instances). The endpoint end time stays RELAYED. Billing was not read.
- 10k cohort only; no 50k run in the cloud. The workload was held constant (one 10k step).
- Instructor's question (RELAYED: the professor's reply of 2026-11-20 says a smaller, carefully designed experiment demonstrating meaningful changes in workload and resource utilization is acceptable; I did not read the reply): this window held the workload constant and showed no change in resource allocation (one core node, ContainerAllocated 2, memory 27 percent free during the step, 100 percent before the step). It therefore does not demonstrate changes in resource utilization from scaling. It does record a utilization profile (pending demand, memory) and a negative scaling result. Whether that meets the instructor's wording is the open question the human has put to the instructor; this result alone does not answer it in favor of the wording.
- The first run record copy was taken while status STARTED (kept); the final record shows SUCCEEDED but holds no counts (output counts come from the P3 log, section 7).
- ContainerPending resolution caveat (section 3) and the reading of the rule.

Computed cost of the window (COMPUTED from ASSUMED prices, not billed): prices from plan v2 section 0 (m5.xlarge plus EMR uplift 0.24 per node-hour, EBS 0.01 per node-hour, two interface endpoints 0.04 per hour; all ASSUMED, UNVERIFIED against the pricing page).

| Item | Arithmetic | USD |
|---|---|---|
| Node-hours, Ready to End (2 nodes; End = OBSERVED 04:47:51.634Z, node Ready times from `list-instances-ALL-final.json`) | 2.0739 h (7465.98 s) x 0.24 | 0.498 |
| EBS on the same node-hours | 2.0739 x 0.01 | 0.021 |
| Endpoints, about 03:41Z to 05:07Z (1.43 to 1.45 h; end of the endpoints is bounded by the RELAYED clean-state time, so this is an upper bound) | 1.45 x 0.04 | at most 0.058 |
| Total, Ready to End basis | | about 0.576 |
| Total if nodes are counted from Creation (2.2115 node-hours) | 2.2115 x 0.25 + 0.058 | about 0.611 |
| Plan allowance (0.05 to 0.15) | not included in the figures above | adds 0.05 to 0.15 |

So about USD 0.58 to 0.61 before the allowance, up to about 0.76, against the approved stop of 1.70 and ceiling of 2.00 (from the approval record, Update 6). This agrees with the relayed "about USD 0.6". Node-hours of the step alone: 1.238 (2 nodes x 2228.4 s, COMPUTED). The scaled run used the same node count as the baseline during the step (1 primary + 1 core).

## 7. Output equality (P3)

Provenance of this section: the download and the comparison were RUN by the spark-engineer. I did not run them and made no AWS call for this section. I READ the four files below (copied byte-identical into `experiments/raw/exp-b-scaled/p3/`, checksums in `experiments/raw/checksums-scaled-p3.sha256`, all OK on re-verification) and measured one sha256 myself. I did not read the 523 downloaded objects or the local reference tables, and I did not re-run CmpNorm.

OBSERVED in `p3/dl-scaled.log` (written by `p3/dl-scaled.sh`, an `aws s3 sync` of `experiments/elasticity-v1/out/10000/run=run-ab9f209b-09f7-4383-abf9-47d4af360146/`): SYNC_EXIT=0, 523 objects, 51,220,361 bytes, 259 `_SUCCESS` markers. The object, byte and `_SUCCESS` counts are the same as in Stage 0 (the Stage 0 values are RELAYED to me for this comparison; I did not re-read them here).

OBSERVED in `p3/cmp-scaled.log` (written by `p3/run-cmp-scaled.sh`, which runs CmpNorm with local reference `AFTER3-evlog-4g` against the downloaded cloud output); final line:

`RESULT tablesCompared=259 missing=0 rowCountDiffTables=0 schemaDiffTables=0 rawEqual=4 equalAfterRunIdNorm=257 equalAfterRunId+codeVersionNorm=257 remainingDiffFloatOnly(<=1e-9)=2 remainingDiffOther=0 rowsLocal=343253`

- 259 tables compared, 0 missing, 0 row-count differences, 0 schema differences, 343,253 local rows (per-table cloud row counts equal local in every table, since 0 row-count diffs; I did not sum the cloud rows).
- 4 tables are raw-equal. 257 are equal after run-id normalisation, and that 257 includes the 4 raw-equal ones.
- 2 tables differ only in float digits: `temporal-summary` pairs `yearly-2016_yearly-2017` (max relative difference 1.1512762875936106E-16) and `yearly-2017_yearly-2018` (1.6681773998550787E-16), each 1 row paired by non-float content, 7 float literals compared. Both are far below the tool's 1e-9 limit. 0 other differences.
- The log ends with EXIT=0.

CmpNorm.java: I measured `shasum -a 256` of `target/phase15-logs/exp-b-cloud-diag/cmp/CmpNorm.java` today: `36724e389fd87ac1a2e7ec1706660003ca2f97fd3c870990d7d126eb4b98f2ee`, equal to the archived value in `experiments/raw/exp-b-stage0/cmp-tool-sha256.txt` (OBSERVED). That the compiled class in `cmp/classes` was built from this source, and that the run used that class path, is UNVERIFIED (the script sets its work directory to `cmp` and the class path to `$W/classes`; I read the script, not the class build).

Outcome by the pre-registered P3 rule (259 tables, multiset-equal to the local reference except float last-digit differences): met (proposed, human confirms). Limits: n=1 cloud run; the local reference is one local run (`AFTER3-evlog-4g`, whose provenance I did not re-check here); the equality statement covers the 10k scaled run only. The comparison log has 307 lines and I read the head, the tail, and the lines with DIFF; I did not read every per-table line (UNVERIFIED for those, though the RESULT line counts them).

## 8. Reproduction pointers

- Raw files: `experiments/raw/exp-b-scaled/` (EMR describe and list files, `managed-scaling-policy.json`, `cw-*.json`, `run-record-ab9f209b.json`, `tfplan-c6a431d-20261120T034000Z.meta`, `ANALYSIS-NOTE.txt`), committed in fb1a5ec. Final capture (uncommitted at the time of writing): `run-record-ab9f209b-final.json`, `describe-cluster-final.json` (account id redacted, see `REDACTION-LOG.txt`), `list-instances-ALL-final.json`, `cw-IsIdle-tail.json`, `cw-CoreNodesRunning-tail.json`, checksums in `checksums-scaled-final.sha256`; P3 files in `exp-b-scaled/p3/` (checksums in `checksums-scaled-p3.sha256`); script `experiments/raw-capture-scripts/capture-exp-b-scaled-final.sh`.
- Checksums: `experiments/raw/checksums-scaled.sha256` (42 lines). Verify with `cd experiments/raw && shasum -a 256 -c checksums-scaled.sha256`.
- Capture commands and UTC times: `experiments/raw/CAPTURE-COMMANDS.txt`.
- Manifest: `experiments/manifests/exp-b-elasticity-scaled-v2.yaml` (sha256 `c67b4bb9...d6a1`). Spec: `scripts/pipeline-specs/exp-b-spark-10000-scaled.json` (sha256 `c1a43ac4...e10f`). Plan: `reports/experiments/elasticity-scaled-window-plan-v2.md`. Baseline raw: `experiments/raw/exp-b-stage0/`.
- Run command (from the manifest, with the run id of this run): `./scripts/run-bounded-pipeline.sh --phase spark --pipeline-spec scripts/pipeline-specs/exp-b-spark-10000-scaled.json --dataset-id dblp --dataset-version 2026-11-01 --sample-size 10000 --run-id run-ab9f209b-09f7-4383-abf9-47d4af360146 --i-acknowledge-the-usd-25-budget --timeout-seconds 3600`. The exact command line the human ran was not read by me (RELAYED through the run record fields; the run id, spec, dataset and sample size match the record).
- Re-computation: every number in section 3 can be rebuilt with jq or Python from the `cw-*.json` and `describe-*.json` files; times in the files are -06:00.

## 9. Next options for the human

| Option | What it gives | New approvals needed |
|---|---|---|
| (a) Accept the negative result and report it (P1 FAILURE under the Maximum and Average readings, NO_SCALE_OUT_DEMAND_BELOW_THRESHOLD under the Minimum reading; both readings recorded by the human), with the cost computed above | Closes Exp B with an honest no-scale-out result and an unexplained cause | Human confirmation of the classification and of the reading of "ContainerPending greater than 0". No new spend |
| (b) A second window designed to create sustained demand, for example a smaller executor memory or container size so that several executors fit per node and pending demand is steady, or a different scaling configuration, or a workload that grows during the run | A test of whether managed scaling reacts when demand is clearly sustained; could show scale-out and scale-in | Yes: a new manifest and decision rules, a spec change by infra-engineer (new pre-registered treatment, not a tuning of this result), a capacity-change approval (law 6) with a cost estimate (this window cost about 0.6 computed; a window with up to 4 nodes for 60 minutes was estimated at about 1.7 in the manifest, ASSUMED), a new ceiling and stop, and a ledger check against the USD 25 cap. Deadline is about 2026-11-24 |
| (c) Ask the instructor whether a documented negative scaling result plus the Stage 0 and local scalability results (exp-c) meets the elasticity wording, and whether a workload-change design is expected | Resolves the open question from section 6 before spending more | No spend and no technical approval; the answer may trigger (b) |

Decision state (RELAYED, human decision 2026-11-20): the human has NOT yet chosen between (a) accepting the negative result and (b) a second window, and has a pending question to the instructor (option c). The outcome label above is recorded; the choice among the options is open.

(a) and (c) can proceed together. Reading the EMR managed scaling documentation (section 5) is advisable before designing (b).
