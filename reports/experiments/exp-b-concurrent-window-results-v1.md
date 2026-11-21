# Exp B concurrent window: results v1 (design C, three concurrent 10k Spark jobs, managed scaling 1 to 3 core nodes)

Author: experiment-engineer (stage S18), written 2026-11-21 UTC from raw files in `experiments/raw/exp-b-concurrent/` (61 files, checksums verified, see section 2). No cloud call, no registered script, no sbt, no commit was made by me for this report. All times are UTC. The raw AWS files carry a -06:00 offset and the S3 listings show local time; I converted by adding 6 hours (COMPUTED).

Label key: OBSERVED = read in a raw file or recomputed by me from a raw file. COMPUTED = my arithmetic from stated values. RELAYED = told to me by the orchestrator or the human, not read in a raw file. ASSUMED = reasoned or remembered. INFERRED = my reasoning from observations. UNVERIFIED = not checked and able to change a conclusion.

## 1. Result in one paragraph

Primary class by `primary_class_precedence` of the manifest: line 4, SUCCESS (SCALE_OUT_OBSERVED and SCALE_IN_OBSERVED hold, all three steps COMPLETED). One window, n = 1. Core nodes went from 1 to 3 (requested at about 01:15:10, two nodes created 01:15:40, Ready 01:17:44 and 01:18:14) and from 3 to 1 at 02:14:17.6 (end of the nodes, reason "Instance group was resized."). The cause of the scale-out is not shown by the data. Output equality (P3, H3) was checked after the window by the human (section 12): SUCCESS for all three jobs by the `equality_P3` rule. The three cloud outputs also differ from each other in float last digits (11, 11 and 10 `temporal-summary` tables in the three cloud-vs-cloud pairs), as well as from the local reference. This is an existence-and-timing observation, not a speedup claim.

## 2. What was run and the evidence copy

- Manifest `experiments/manifests/exp-b-elasticity-concurrent-v3.yaml`, approved sha256 `5b342ef5d6115de7f9683497199826454f6a2142a8e433f2ca685dc1c6d2bdef` (RELAYED, human approved). I edited the file after approval (status and results block only, no rule), so its current sha256 differs; see the manifest `results` block and my final message. Spec `scripts/pipeline-specs/exp-b-spark-10000-scaled.json`, sha256 `c1a43ac4...e10f` per the manifest (not re-measured here).
- Production commit: gitSha `79121877970511cad9b0e334fd1fbe12cda4eaa0` in all three run records (OBSERVED), jar sha256 `1d777ad20c33150f011171a79c66af838bd5639bd7926adfef641bfd8525796e` in all three (OBSERVED). Jar source: J1 "built-here", J2 and J3 "s3-existing".
- Cluster `j-04669483T1DVOL1CUP2P`, release emr-spark-8.1.0, StepConcurrencyLevel 3, managed scaling policy Instances min 1, max 3 (MaximumCore 3), ScaleDownBehavior TERMINATE_AT_TASK_COMPLETION, 1 primary plus 1 core at start (OBSERVED: `describe-cluster-final.json`, `managed-scaling-policy.json`). Apply plan 20261121T005044Z (15 add, 2 change, 1 destroy) and the settings (idle timeout 2400 s, SC_OPS_EMR_CORE_BASELINE=3) are RELAYED. `describe-cluster-final.json` has no AutoTerminationPolicy field; the 2400 s value is read from the termination message (OBSERVED).
- Evidence copy: the 61 staged raw files were copied with `cp -n` into `experiments/raw/exp-b-concurrent/` (OBSERVED: `ls | wc -l` gives 61). The staged checksum files (52 + 9 lines) verify against the repository copies: `shasum -a 256 -c` printed no line other than OK for both (OBSERVED, counts of non-OK lines 0 and 0). Current state (updated after the first version of this report): the 61 raw files are in `experiments/raw/exp-b-concurrent/` (62 files now, with the equality log of section 12), the three checksum files `checksums-concurrent.sha256` (52 lines), `checksums-concurrent-part2.sha256` (9 lines) and `checksums-concurrent-equality.sha256` (1 line) are in `experiments/raw/`, and the appended lines of `CAPTURE-COMMANDS.txt` and `REDACTION-LOG.txt` are there. The orchestrator ran `shasum -a 256 -c` on all three checksum files: 0 failures, and `git diff` of the manifest showed only the status line (1 changed) and the results block (15 added) (both RELAYED, OBSERVED by the orchestrator). History: hook `D8-constitution-bash-write` refused my copy command for the checksum files and the log appends (variables in a cp/cat command, the false-positive class in `docs/agents.md` section 14); the human then ran the checksum copy and the two appends by hand in their own terminal after the capture (RELAYED). My earlier statement that these steps were not done and that no checksum file existed inside `experiments/raw/` is superseded. I appended entries for the copy, the human steps and the equality comparison to `CAPTURE-COMMANDS.txt` (existing lines not edited).
- Privacy scan of the copied files: no 12-digit account id outside `<account>` redactions, no AKIA/ASIA key pattern, no email address (commands in the final message). Note: the curated bucket name contains a personal suffix; it is already present in earlier committed raw files (`experiments/raw/exp-b-scaled/`) and in these files (I did not re-count the occurrences; an earlier figure of 76 is not repeated because it was not re-checked).
- One capture call failed and is kept: `list-instances-TERMINATING-final.json.stderr`, InvalidInstanceStates (TERMINATING is not a valid list-instances state). It does not affect any rule input (list-instances ALL and the other state lists exist).

## 3. Per-job results (rule step a)

Step ids map to run ids through the `run=` argument in describe-step (OBSERVED). Duration = End minus Start of describe-step (COMPUTED).

| Job | Run id | Step id | Start | End | Seconds | Final state |
|---|---|---|---|---|---|---|
| J1 | run-e91f1118-bac4-40f2-b621-3b61484317ed | s-08757741S8VLR860J2P2 | 01:00:54.890 | 01:33:29.313 | 1954.4 | COMPLETED |
| J2 | run-e4440528-8cb8-4946-819a-055295754645 | s-00231703RF2NMCPV7IDM | 01:07:01.556 | 02:10:39.864 | 3818.3 | COMPLETED |
| J3 | run-9a8629a0-1398-4cb8-b6c9-43b8dbcb1276 | s-015509938H05LK8QD8I0 | 01:13:36.161 | 01:58:46.436 | 2710.3 | COMPLETED |

- J2 and J3 durations include time with the YARN application pending (see section 5); the three durations are not comparable with each other, and no speedup claim is made. J3 ended before J2 (OBSERVED).
- Step failures: none. `list-steps.json` shows three COMPLETED; the three Step Functions executions are SUCCEEDED; run records status SUCCEEDED; AppsFailed Maximum 0 over the window; MRLostNodes Maximum 0; MRUnhealthyNodes 0 (OBSERVED).
- Outputs, from `s3-ls-out-*-final.txt` (OBSERVED, computed by me from the listings): each run has 523 objects, 259 `_SUCCESS` files, 259 `part-` files in 259 table directories, plus 5 manifest json files (dynamodb, neptune, s3, s3-vectors load manifests and `_spark-manifest.json`) in 2 other directories. Total bytes: 51,221,338 (J1), 51,220,361 (J2), 51,221,249 (J3). The byte totals differ slightly between runs; whether the contents are equal is NOT known. `output_rows_total`: 343,253 rows per run, derived from the equality log (`rowsLocal=343253` and `rowCountDiffTables=0` in every CmpNorm RESULT line, OBSERVED in that log; not independently counted by me, and the figure is the local reference's row count carried to each run by the zero row-count differences). `failed_and_retried_tasks_if_measured`: not measured.
- Equality to the local reference (CmpNorm, P3, H3): NOT performed in the session that wrote sections 1 to 11. It was run later by the human from a terminal and is reported in section 12.

## 4. Core node timeline and scaling (rule step b)

Instances from `list-instances-ALL-final.json` (OBSERVED), UTC:

| Instance | Role | Creation | Ready | End | End reason |
|---|---|---|---|---|---|
| i-0209722d702e2240b | primary | 00:52:57.186 | 00:56:47.461 | 02:54:01.038 | Instance was terminated. |
| i-091deb91ec16c15e9 | core (first) | 00:52:57.157 | 00:56:57.324 | 02:14:17.602 | Instance group was resized. |
| i-0d05a1548c212800a | core (added) | 01:15:40.202 | 01:18:14.842 | 02:54:01.038 | Instance was terminated. |
| i-0068387236a93ba51 | core (added) | 01:15:40.207 | 01:17:44.117 | 02:14:17.602 | Instance group was resized. |

- Cluster: created 00:52:46.316, Ready (WAITING) 00:57:07.307 (261.0 s, COMPUTED), End 02:54:01.083, state-change reason "Terminated according to the attached auto-termination policy after 2400 idle seconds" (OBSERVED). Line 1 of the precedence does not apply (WAITING within 30 minutes of creation; the apply time itself was not recorded in a file I read).
- CoreNodesRequested (per-minute, 6 samples per minute, OBSERVED): 1 until 01:14; minute 01:15 Min 1, Max 3, Average 2.667; 3 from 01:16 to 02:10; minute 02:11 Min 1, Max 3, Average 1.333; 1 from 02:12. Sample count 6 per minute with Average 2.667 means 1 sample at 1 and 5 at 3 (COMPUTED); assuming 10 s spacing and ascending order (ASSUMED), the request rose to 3 at about 01:15:10. The node Creation time (01:15:40) follows that request.
- CoreNodesRunning: 1 from 00:58 to 01:17, minute 01:18 Min 2 Max 3, 3 from 01:19 to 02:13, minute 02:14 Min 1 Max 3, 1 from 02:15 (OBSERVED). MRActiveNodes fell to 1 at 02:12 to 02:13 (OBSERVED); MRDecommissionedNodes Maximum 2 (OBSERVED).
- CoreNodesPending: 2 in the 5-minute point at 01:16, 0 afterwards, and -2 at 02:11 (OBSERVED; the negative value is not interpreted).
- Timing relative to load (COMPUTED from the table in section 3 and the submission times): the request (about 01:15:10) came about 8 minutes 10 s after the J2 submission (01:07:00), about 95 s after the J3 submission (01:13:35), and about 7 minutes after the AppsPending Minimum first became 1 (minute 01:08). First added node Ready 642.6 s after the J2 step Start. The request preceded the 10th consecutive minute of Minimum demand (see section 5), so the pre-registered N = 10 is not the trigger of this scale-out.
- SCALE_OUT_OBSERVED holds: both added core instances have Ready times (01:17:44, 01:18:14) between the J1 step Start (01:00:54.9) and the End of the last step (02:10:39.9), and CoreNodesRequested exceeded 1 at an earlier minute (01:15). The request is later than the submission of jobs 2 and 3 (phase B), so by the manifest wording it is attributed to the added load, which is a rule of attribution, not a demonstrated cause.
- SCALE_IN_OBSERVED holds: two core instances (the first core and one added) ended 02:14:17.602, which is before the cluster End (02:54:01); the cluster was still alive afterwards (MRActiveNodes 1 until 02:53, OBSERVED; monitor WAITING and core=1 at 02:14:35, RELAYED); the end reason is "Instance group was resized.", the cluster's own end reason is the idle policy at 02:54:01, and the human teardown came later (RELAYED), so it was neither; CoreNodesRequested decreased at about 02:11:10 (minute 02:11, Average 1.333) before the End (the time inside the minute is ASSUMED/INFERRED from sample order and the 6-samples-per-minute count, as in the scale-out request time). Phase C (after the last step End 02:10:39.9). Core count at the end of observation: 1 (the added node i-0d05, kept until cluster termination). That the resize was done by EMR managed scaling is INFERRED, not shown by a record I read.
- Scale-in came 217.7 s after the last step End (COMPUTED). The remaining nodes stayed idle until the idle policy ended the cluster 2601.2 s after the last step End (COMPUTED). IsIdle reads 1 from minute 02:11 (OBSERVED), so a 2400 s idle clock from then would end near 02:51, while termination was at 02:54:01; the offset of about 3 minutes is unexplained (UNVERIFIED).
- The time stop t0 plus 130 minutes (about 03:10Z) was not enforced by a person (the human was away, RELAYED). It had no effect on the evidence: all jobs finished 02:10:39.9 and the cluster ended 02:54:01 (OBSERVED), both before 03:10.

## 5. Demand and YARN metrics (rule step c)

Rule applied as written: a minute is a demand minute under statistic S when ContainerPending(S) > 0 OR AppsPending(S) > 0; an absent minute breaks the run. Both metrics have one datapoint per minute (117 each, OBSERVED), so the rule applies to both, no sparse fallback. Minutes counted: minute timestamps from the minute containing the phase start to before the phase end (my convention). Phase boundaries: A = J1 step Start to the J2 submission; B = submission to the End of the last step (02:10:39.864, the J2 step); C = last End to the cluster End. Because the J2 and J3 submissions were 395 s apart, phase B is shown from each submission; the class does not depend on this choice.

| Phase | Statistic | Longest demand run (minutes, start to end) | Demand minutes in total |
|---|---|---|---|
| A 01:00 to 01:06 | Minimum | 0 | 0 |
| A | Maximum | 5 (01:02 to 01:06) | 5 |
| A | Average | 5 (01:02 to 01:06) | 5 |
| B from J2 submission, 01:07 to 02:10 | Minimum | 15 (01:18 to 01:32); an earlier run of 9 (01:08 to 01:16) | 26 |
| B from J2 submission | Maximum | 52 (01:07 to 01:58) | 52 |
| B from J2 submission | Average | 52 (01:07 to 01:58) | 52 |
| B from J3 submission, 01:13 to 02:10 | Minimum | 15 (01:18 to 01:32) | 21 |
| B from J3 submission | Maximum | 46 (01:13 to 01:58) | 46 |
| B from J3 submission | Average | 46 (01:13 to 01:58) | 46 |
| C 02:11 to 02:53 | all three | 0 | 0 |

- The demand rule N = 10 is met under the primary statistic (Minimum) in phase B (15 minutes), but its classes NO_SCALE_OUT_WITH_DEMAND and NO_SCALE_OUT_DEMAND_BELOW_THRESHOLD need CoreNodesRunning to stay 1 through phase B, which did not hold. They are not applicable and the class is the same under all three statistics.
- One application at a time on one node (OBSERVED, minute rows of `cw-*`): 01:02 to 01:16 AppsRunning Minimum 1, ContainerAllocated 2, YARNMemoryAvailablePercentage 27.1; AppsPending Minimum 1 from 01:08 (J2) and 2 from 01:14 (J3). MemoryAllocatedMB 8960 of MemoryTotalMB 12288 (5-minute points). 27.1 percent of 12288 MiB is about 3330 MiB (COMPUTED), below the 4864 MiB driver of the spec (from the manifest). INFERRED, not shown: the waiting applications could not start their driver on one node. After the nodes became Ready (01:17 to 01:18) AppsRunning is 3, ContainerAllocated 6, MemoryTotalMB 36864, MemoryAllocatedMB 35072 (95.1 percent, COMPUTED), YARNMemoryAvailablePercentage 4.9 from 01:18 to 01:32.
- 01:34 to 01:58: AppsRunning 2, ContainerAllocated 7, YARNMemoryAvailablePercentage Minimum 6.9, ContainerPending Maximum up to 12 (01:44), Minimum mostly 0. 01:59 to 02:10: AppsRunning 1 until the last End. AppsCompleted reads 1 at 01:33, 2 at 01:59, 3 at 02:10 (OBSERVED), the same as the steps. Absent datapoints are absent, not zero (MemoryAllocatedMB, ContainerReserved, MRLostNodes and others have only 5-minute points).
- EC2 CPU (OBSERVED, `ec2-cpu-*`): the period-60 and period-300 files are identical datapoint for datapoint, so the real resolution is 5 minutes (basic monitoring, consistent with the ASSUMED value). Core nodes Average about 23 to 41 percent while busy (Maximum up to 89.6 on the first core); the added node i-0d05 averaged 1.7 percent over 8 points in phase C. These are coarse; no claim is derived.

## 6. Stall signature and primary class precedence (rule step d)

- Stall signature, window 01:38:29 to 01:53:29 (15 minutes starting at J1 End plus 5): CoreNodesRunning was 3 in every datapoint, the signature needs 1. Not met. Per the manifest, a stall with CoreNodesRunning above 1 is not judged a stall. Line 10 (STALLED) does not apply. No input of the signature is missing.
- Precedence, first matching line: 1 INCONCLUSIVE preconditions: not met (WAITING 261 s after creation, no refusal, instance timelines and metrics present). 2 SCALE_IN_INTERRUPTED_STEP: not met (no step failed, no lost node). 3 SCALE_OUT_WITH_FAILED_JOB: not met (no job failed). 4 SUCCESS: met. Lines 5 to 13 are not reached.
- Secondary facts: SCALE_OUT_OBSERVED, SCALE_IN_OBSERVED; the demand rule met in phase B (Minimum, 15 minutes) with scale-out.
- Rule inputs missing at the time of writing: output equality (P3) for the three runs (supplied later, section 12; it does not enter the primary class precedence); next-day billing; `list-instances` for state TERMINATING (invalid state, not needed). The apply time was not read from a file, so "30 minutes from the apply" was evaluated from the cluster Creation time.
- Wording rule: this report states only the observed core counts and times. It does not call the cluster elastic, does not state a cause of the scale-out as fact, does not average the three jobs and does not claim a speedup.

## 7. What the data does not show (causes)

- OBSERVED: no scale-out happened while one job ran alone (01:00 to 01:07, ContainerPending flickered up to 10), and none while two applications waited (AppsPending 1 from 01:08) until about 01:15:10, when AppsPending was 2 (from 01:14).
- INFERRED only: the request followed the second pending application and the J3 submission. The data cannot separate the J3 submission, AppsPending reaching 2, the total pending container count (Maximum 12 at 01:14 to 01:17), or a managed scaling timer. Why the earlier window (one job, ContainerPending flickering, 27 percent memory free, no request) differed is not shown; the two windows differ in more than one variable (step concurrency 3, three jobs, idle timeout 2400 s versus 1200 s).
- INFERRED only: that J2 waited in a pending application until the new nodes were Ready (27.1 percent memory available against the 4864 MiB driver, COMPUTED).
- UNVERIFIED: the managed scaling algorithm, its reaction time and whether the resize at 02:14:17 was its decision.

## 8. Context only: the earlier scaled window

Labelled context, no comparison tested (manifest: not a speed test). From the manifest: earlier single job on fixed 1 core 2246.7 s, scaled window single job 2228.4 s with no scale-out (CoreNodesRequested Maximum 1, RELAYED in the manifest, OBSERVED there). In this window J1 ran 1954.4 s, with two other jobs started after it. Different cluster configuration, idle timeout and load, n = 1 each; no conclusion is drawn.

## 9. Cost (rule step f): COMPUTED from ASSUMED list prices, not a bill

Prices ASSUMED from the manifest: m5.xlarge 0.192 plus EMR 0.048 plus EBS 0.01 = 0.25 per node-hour; interface endpoints about 0.04 per hour each. Node time is Creation to End of each instance (OBSERVED timestamps, COMPUTED arithmetic):

| Instance | Seconds | Node-hours | USD at 0.25 |
|---|---|---|---|
| primary | 7263.9 | 2.0177 | 0.5044 |
| core first | 4880.4 | 1.3557 | 0.3389 |
| core added i-0d05 | 5900.8 | 1.6391 | 0.4098 |
| core added i-0068 | 3517.4 | 0.9771 | 0.2443 |
| Total | | 5.9896 | 1.4974 |

- Endpoints: the number of interface endpoints and the time of their deletion are not in any file I read (UNVERIFIED). Bounds (COMPUTED): from cluster creation to cluster End 2.02 h, to the clean verification at 03:47:00Z (RELAYED) 2.90 h. At 1, 2 or 3 endpoints: 0.08 / 0.16 / 0.24 USD at the lower bound and 0.12 / 0.23 / 0.35 USD at the upper bound.
- Total COMPUTED: 1.50 plus 0.08 to 0.35 = about 1.58 to 1.85 USD, or 1.68 to 1.95 with the manifest allowance of 0.10 for S3, KMS and CloudWatch (ASSUMED). Against the human stop USD 2.80 and the ceiling USD 3.50, the computed total is below both. The jar build of job 1 (about 1 s per the submission log, RELAYED) is inside the cluster time.
- Idle tail (COMPUTED): from the last step End to the cluster End, 4 nodes for 217.7 s and then 2 nodes for 2383.4 s, 1.566 node-hours, about USD 0.39, 26 percent of the node cost. The idle policy bounded this while the human was away.
- Per phase (COMPUTED from the OBSERVED instance timestamps and ASSUMED price 0.25 per node-hour; phase boundaries as in section 5, with the J2 submission taken as 01:07:00; the cluster creation to J1 start is listed separately because it belongs to no phase):

| Phase | Interval | Nodes | Node-hours | USD at 0.25 |
|---|---|---|---|---|
| before A | 00:52:57 to 01:00:54.9 | 2 | 0.2654 | 0.066 |
| A | 01:00:54.9 to 01:07:00 | 2 (primary, first core) | 0.2028 | 0.051 |
| B | 01:07:00 to 01:15:40.2 | 2 | 0.2890 | 0.072 |
| B | 01:15:40.2 to 02:10:39.9 | 4 (two added core nodes from Creation) | 3.6663 | 0.917 |
| B total | 01:07:00 to 02:10:39.9 | | 3.9553 | 0.989 |
| C | 02:10:39.9 to 02:14:17.6 (4 nodes), 02:14:17.6 to 02:54:01.0 (2 nodes) | 4 then 2 | 1.5661 | 0.392 |
| Sum | | | 5.9896 | 1.497 |

  The sum equals the per-instance total above. Nodes are counted from Creation (billing assumed to start at Creation, ASSUMED).
- EMR NormalizedInstanceHours in describe-cluster: 56 (OBSERVED, not interpreted).
- Cumulative project estimate (COMPUTED): two earlier baselines exist and I cannot reconcile them: about USD 2.0 (RELAYED, unverified list prices) and about USD 3.29 (the manifest cost basis, RELAYED, Update 7). I use USD 3.29 as the baseline, because it is the figure recorded in the approved manifest and the larger one (the conservative choice); the reason for the difference is UNKNOWN to me (UNVERIFIED). With this window (1.58 to 1.95) the cumulative estimate is about 4.9 to 5.2 USD (COMPUTED). With the 2.0 figure it would be about 3.6 to 4.0. Both are far below USD 25. Billing is not read by me. RELAYED note, not a reconciliation of anything: the orchestrator read the AWS console on 2026-11-21 from a screenshot (before-credit status UNCONFIRMED): month-to-date USD 3.49 (EC2 1.70, S3 0.45, EMR 0.33, VPC 0.32, DynamoDB 0.23, others 0.46), Anthropic 0.02, Voyage 0; it may not yet include this window.

## 10. Deviations and plan extras

- J2 started 9 s later than the 300 s plus 60 s target window (about t0 + 369 s, RELAYED t0). J3 started 01:13:35, about 395 s after J2, so the pairing within 30 s was NOT met. Cause (RELAYED): new terminal tabs lacked AWS_PROFILE and two starts failed at preflight before creating anything. Effect: the load increase came in two steps, and the request time cannot be tied to a single submission. t0 itself is RELAYED (about 01:00:51Z from local time).
- The time stop t0 + 130 minutes was not enforced by a person (the human away about 01:30Z to 03:40Z, RELAYED); not needed, see section 4. The human cost stop was likewise not watched; the computed total stayed below it.
- Apply extras accepted by the human (RELAYED): an ECS task definition revision and a CloudWatch dashboard in-place update, beyond the planned changes. The apply plan had 1 destroy (section 2); that destroy is the ECS task definition replacement (1 destroy plus 1 create; RELAYED by the orchestrator, not read by me in the plan file). The manifest item AP4 required "no destroy or replace beyond the expected create set" and exactly one in-place change (the state machine step timeout), so AP4 was deviated from; the human accepted this (RELAYED).
- Pre-registered phase C tail rule NOT applied: the rule was at most 30 minutes, or until CoreNodesRunning had been 1 for 5 consecutive minutes after being above 1. CoreNodesRunning was 1 from 02:15 (OBSERVED), and the cluster ran until the idle-policy end at 02:54:01, 43 minutes after the last step ended (02:10:39.9). The capture ran at about 03:38 to 03:41Z by the human (the human was away, RELAYED). The cost of the idle tail is stated in section 9 (about USD 0.39).
- Date note: the manifest status line and results block mix the UTC day (2026-11-21) and the local day (2026-11-20) (the status line carries both).
- The capture of `list-instances` with state TERMINATING failed (invalid state).
- The evidence copy was incomplete when this report was first written (blocked step). It is complete now, see section 2 (current state). Hook D8 refused the agent's copy command; the human completed the checksum copy and the appends by hand (RELAYED).
- Teardown: the human deleted the EMR-owned interface endpoint by hand, then applied the teardown plan (0 add, 1 change, 13 destroy); verified clean 03:47:00Z (RELAYED).

## 11. Limitations

One window, one cluster, one job type, n = 1, no statistical claim, no mean. Three concurrent jobs are three different measurements. The output comparison (section 12) covers output tables only and does not prove bitwise determinism. Prices and endpoint count are ASSUMED or UNVERIFIED. Metric timestamps are minute starts; the request second is inferred from sample counts. The class is a statement about this configuration and this window, not about managed scaling in general.

## 12. Output equality P3 / H3 (added after the window)

Provenance (OBSERVED from files, relayed by the orchestrator): the comparison was run by the human in their own terminal, because hook D8 blocked a heredoc launcher for spark-engineer. spark-engineer downloaded the three outputs read-only (523 files per run, byte totals equal to the `s3-ls` files). I did not run the comparison. I copied the log and checked its checksum. Raw: `experiments/raw/exp-b-concurrent/cmp-concurrent-equality.log`, sha256 `6d3449975e4078ae498fa037f2be683bd5af04cffe08ea965e1806dabcda3926` (equal to the source log `target/exp-b-concurrent-equality/logs/cmp-concurrent.log`; checksum file `experiments/raw/checksums-concurrent-equality.sha256`, verified OK). The log is a one-time run, n = 1 comparison per pair, each pair run once.

Tool and method (as relayed): CmpNorm, `target/phase15-logs/exp-b-cloud-diag/cmp/CmpNorm.java`, sha256 `36724e389fd87ac1a2e7ec1706660003ca2f97fd3c870990d7d126eb4b98f2ee`, equal to `experiments/raw/exp-b-stage0/cmp-tool-sha256.txt` (the same tool as Stage 0). Tables are paired by relative path with `run=<id>` normalised to `run=X`. Per table: row count, schema equality, row content (JSON strings, `exceptAll` in both directions). Run ids and codeVersion are normalised. Remaining differing rows are masked (float literals replaced by F) and counted as float-only if they pair one to one, row counts are equal and the maximum relative difference is <= 1e-9, else counted as other. The tool is untracked scratch (manifest section on the comparison tool).

Rule as written in the manifest (`equality_P3`):
- SUCCESS: for a job, 259 tables present, none missing, every table multiset-equal to the local reference except tables that differ only in float last-digit values, reported by count. Three comparisons, three results, each stated for its run id.
- FAILURE: a missing table, a row-count difference, or a difference that is not float last-digit, for that job. Routed to spark-engineer, not repaired in the experiment.
- collision_note: whether concurrent steps with identical inputs collide is UNVERIFIED; any divergence is reported, not explained away.

Result lines (OBSERVED, one RESULT line per pair in the log; in every pair: tablesCompared=259, missing=0, rowCountDiffTables=0, schemaDiffTables=0, rawEqual=4, remainingDiffOther=0, rowsLocal=343253). In the table, "A" is run e91f1118, "B" is run e4440528, "C" is run 9a8629a0, LOCAL is `target/phase15-runs/exp-b-local-repro/AFTER3-evlog-4g/out`:

| Pair | equalAfterRunIdNorm | remainingDiffFloatOnly (<=1e-9) | float-only tables (all `temporal-summary`, pair=yearly-YYYY_YYYY) |
|---|---|---|---|
| A vs B (cloud vs cloud) | 248 | 11 | 2010_2011, 2011_2012, 2012_2013, 2013_2014, 2014_2015, 2015_2016, 2016_2017, 2017_2018, 2018_2019, 2019_2020, 2020_2021 |
| A vs C (cloud vs cloud) | 248 | 11 | the same 11 as A vs B |
| B vs C (cloud vs cloud) | 249 | 10 | 2010_2011 to 2019_2020 (10 tables) |
| LOCAL vs A | 249 | 10 | 2010_2011 to 2015_2016, 2017_2018 to 2020_2021 (10 tables; 2016_2017 equal) |
| LOCAL vs B | 257 | 2 | 2016_2017, 2017_2018 |
| LOCAL vs C | 249 | 10 | 2010_2011 to 2019_2020 (10 tables) |

Table lists were extracted by me from the `TABLE ... eqAfterRunIdNorm=false` lines of the log; each such table also has a `DIFF ... pairedByNonFloatContent=true` line (rowsOnlyLocal=1 rowsOnlyCloud=1, floatLiteralsCompared=7). Maximum relative float difference over the whole log: 2.173332536664123E-15, in the B vs C pair (log line 928) and in the LOCAL vs C pair (log line 1862), both for `temporal-summary` pair 2015_2016 (corrected from an earlier wrong attribution to LOCAL vs A); smallest listed value 1.1512762875936106E-16. Both are far below the tool criterion (relative difference <= 1e-9). The maximum is 9.79 times the double-precision machine epsilon 2.22E-16 (COMPUTED), that is about 10 ulp (about 10 to 20 ulp depending on the mantissa of the value), so "float last-digit" is stretched to a difference of several units in the last place, not one.

Comparison with Stage 0 (context only, `experiments/raw/exp-b-stage0/cloud-vs-local-cmp.log`): the Stage 0 cloud run vs the same local reference gave equalAfterRunIdNorm=257, remainingDiffFloatOnly=2, remainingDiffOther=0, with float-only tables `temporal-summary` 2016_2017 and 2017_2018. The LOCAL vs B pair here has the same count (257, 2) and the same two tables. The LOCAL vs A and LOCAL vs C pairs have 10 float-only tables each. By the mapping of section 3 (A = e91f1118 = J1, B = e4440528 = J2, C = 9a8629a0 = J3): LOCAL vs B (J2) has 2 float-only tables, LOCAL vs A (J1) and LOCAL vs C (J3) have 10; no cause is claimed for this difference. The three concurrent outputs also differ from each other (cloud vs cloud pairs), in the same table family only.

Conclusion (OBSERVED terms): by the `equality_P3` rule as written, P3 is SUCCESS for each of the three runs, e91f1118, e4440528 and 9a8629a0, each against the local reference: 259 tables present, none missing, no row-count or schema difference, every table equal after run id and codeVersion normalisation except 10, 2 and 10 `temporal-summary` tables respectively that differ only in float values (maximum relative difference 2.17E-15, remainingDiffOther=0). H3 held for the three outputs under the CmpNorm method. The `FAILURE` clause did not apply. The manifest wording "float last-digit values" was judged here by the tool's criterion (one-to-one pairing, equal row counts, relative difference <= 1e-9); the observed values are about 1E-16 to 2E-15.

What this does NOT show:
- It does not prove bitwise determinism. Float-valued rows differ in 10 or 11 tables for five of the six pairs (11, 11, 10, 10, 10; the sixth pair, LOCAL vs B, has 2), so the outputs are not byte-identical (the log reports rawEqual=4 per pair; I did not analyse what that count means beyond the tool's own definition).
- It does not identify the cause of the float differences. A different summation order is an INFERENCE, not shown by any file.
- It compares output tables only. It says nothing about speed, scaling, or whether concurrent steps interfered (the `collision_note` stays UNVERIFIED beyond the observation that no row-count, schema or non-float difference appeared).
- Mapping of runs to jobs, as in section 3: e91f1118 = J1, e4440528 = J2, 9a8629a0 = J3. The comparison itself says nothing about job order or timing.
- One comparison per pair, n = 1 each; no mean is given.

Log scan (my check on the copied log): no occurrence of the AWS account id (literal obtained from `sts get-caller-identity`, count only: 0), no access key pattern, no e-mail pattern, no `arn:aws` string, and no standalone 12-digit number (0). The log does contain personal local details, counted by the code-reviewer (RELAYED) and re-counted by me on `cmp-concurrent-equality.log` with grep (OBSERVED): the local user name (60 lines), the host name (6 lines), and the private LAN IP 10.0.0.200 (42 lines), all matching the reviewer. The reviewer also gave 6 lines with `/Users/` paths; my grep of this log for `/Users/` gave 0 lines, so that figure is not reproduced for this file (it may refer to other raw files). They are not credentials, but they are personal; redacting them or not is the human's decision and I changed nothing in the raw log. The bucket-name suffix is not counted here.
