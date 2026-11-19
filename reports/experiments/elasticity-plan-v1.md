# Phase 15 elasticity experiment: plan v1 (PROPOSAL, nothing run)

Status: proposal written 2026-11-18 by experiment-engineer (stage S18, planning only). No AWS call, registered script, sbt or Terraform command was run to write it. It is not a manifest, it authorizes no spend, and it is not approved. Every price is an UNVERIFIED list-price assumption. Items marked OBSERVED were read from a repository file in this session. Items marked ASSUMPTION were not observed.

## 0. Observed facts this plan rests on

| # | Fact | Source |
|---|---|---|
| F1 | USD 25 ceiling on gross usage (AWS + Anthropic + Voyage). Credits offset payment but do not raise the limit. A smaller elasticity experiment was accepted by the instructor (reported by the human, not verified). | `docs/agent-runs/phase-12/carried-constraints.md`, `docs/agent-runs/phase-15/cost-ledger.md` (rule section) |
| F2 | The Spark EMR cluster has an optional managed scaling policy, core instances only, min 1, max 3 by default, hard max 4, no task group, no Spot. The policy is created only when `enable_emr_spark` is true. `ignore_changes` on the core count. | commit `ef5908e`, `infra/terraform/modules/emr/main.tf`, `infra/terraform/environments/course/variables.tf` lines 383-480 |
| F3 | `enable_emr_mapreduce` and `enable_emr_spark` default to false. Instance type m5.xlarge, 1 primary + 1 core by default. Idle timeout 1800 s. A busy cluster is not bounded by the idle timeout. | same file |
| F4 | The service is single replica with a baked export. It is outside this experiment. | project memory note, Phase 15 prompt |
| F5 | `scripts/run-experiment.sh --execute` is refused in every case in this revision (gates G1 to G5; G5 "no execution path exists" is always no). Dry mode only validates a manifest and writes a record. | script header lines 11-17, 58-74 |
| F6 | `scripts/run-bounded-pipeline.sh` runs one Step Functions execution on an already-enabled cluster. It never creates or resizes a cluster. It refuses a CORE count above `SC_OPS_EMR_CORE_BASELINE` (default 2, ceiling 4) and any task group. It requires `--sample-size` 1..100000, `--i-acknowledge-the-usd-25-budget`, and `TF_VAR_allowed_account_ids`. It does not collect capacity-over-time metrics. | script header |
| F7 | `scripts/plan.sh` refuses any `*.tfvars` in the Terraform root other than `course.example.tfvars`. Variable values must therefore come as `TF_VAR_*` environment variables. | `scripts/plan.sh` header |
| F8 | Registry status in `docs/agents.md` section 8 is PROPOSED, effective only after ratification and a session restart. I cannot confirm from files that it is ratified. | `docs/agents.md` section 8 |
| F9 | Existing manifests: `scale-v1.yaml` (cost 0, G3 fails by design), `exp-a-pipeline-baseline-v1.yaml` (fixed capacity 1 primary + 2 core, 1k/10k/50k), exp-d cloud and local, exp-f. Experiment B was CUT in the Phase 13 README because "no scaling exists". Managed scaling now exists (F2), so that reason is out of date. There is no manifest for this plan. | `experiments/README.md`, `experiments/manifests/` |
| F10 | Local real-data runs exist: `target/phase15-runs/dblp-10000` and `dblp-50000`. Local Spark uptimes (one dev machine, `master=local[*]`): 10k 579,788 ms and 401,116 ms; 50k 1,651,990 ms and 1,754,062 ms (two runs each, `spark-*-a/b.log`). Local output size: 10k 299 MB, 50k 2.2 GB. Hadoop output 50k 91 MB. | `target/phase15-logs`, `du` |
| F11 | Local determinism comparison between runs a and b: 50k, 259 datasets, 259 multiset-equal, 0 mismatch, only 242 same row order; 10k, 259 datasets, 249 multiset-equal, 10 mismatches (temporal-summary rows differing in a floating-point last digit, e.g. 0.30985380116959066 vs 0.3098538011695906). So byte checksums of Spark output are not stable; the comparison tool is a multiset comparison with a schema check. | `target/phase15-logs/cmp-10000.log`, `cmp-50000.log` |
| F12 | Cost ledger (all reported, none verified): AWS project spend page 0.36 USD used and budget `scholarchain-course-project-ceiling` 0.10 USD used, both at about 01:30 CST 2026-11-18; Anthropic about 0.000087 computed from one smoke call; Voyage 0.00 (free tier, 455,632 tokens on the usage page on 2026-11-17). | `cost-ledger.md` |
| F13 | The last recorded full check in the repository logs is `target/phase15-logs/check-8`: `sha=8326c056...`, `tree=dirty`. Current HEAD is `222e17a`, working tree clean at session start. No passed check is recorded for HEAD in any file I read. | `full-check-8.log`, `git log` |
| F14 | Phase 15 elasticity gate: "at least one scale-out and one scale-in event with synchronised timestamps". | `docs/agent-runs/phase-15/prompt.md` step 6 |

## 1. Question and hypothesis

Question. For the Spark graph-analytics stage (S06) running on EMR, does managed scaling (core nodes 1 to 3) change wall time and cost compared with a fixed one-core-node cluster, and does the cluster add core nodes under load and release them afterwards? Does the answer differ between about 10k and about 50k works?

Hypotheses (predictions, not assumed true; "no performance conclusion is assumed" as in the other manifests):

- H1 (elasticity observed). During the 50k Spark step on the 1-3 policy, YARN reports pending containers, EMR requests more than one core node, and after the step the core count returns to 1. At least one scale-out and one scale-in event are timestamped.
- H2 (size effect). At 10k the step is short compared with node provisioning, so the scaled cluster is not faster than the fixed one and may add cost. At 50k the scaled cluster finishes the step sooner than the fixed one.
- H3 (determinism). Output of repeated runs is multiset-equal per dataset (F11 criteria), on both capacity settings. A mismatch limited to last-digit floating-point differences is reported as such.

H1 can fail for reasons unrelated to the policy: the Spark job may not request more than one node's capacity (F3 comment in `variables.tf` says the same). A failed H1 is a result and is reported. It is not repaired by changing the Spark job or the policy after the fact (law 5).

## 2. Design

Scope: the data-processing side only. One service of the experiment: the Spark analytics stage on the EMR Spark cluster. The Hadoop stage and entity resolution are not rerun on EMR (their outputs exist and are deterministic locally). The service, Neptune and the mapreduce cluster stay off.

| Item | Value |
|---|---|
| Independent variable 1 | input size: pinned cohort 10k (`dblp-10000`) and 50k (`dblp-50000`); sha256 values in `scale-v1.yaml` |
| Independent variable 2 | capacity policy: FIXED (min 1, max 1 core) vs SCALED (min 1, max 3 core) |
| Cells | 4 (2 sizes x 2 policies) |
| Repetitions | 2 per cell = 8 planned Spark steps. PROPOSED (needs the human's confirmation): one documented retry per window in total, so at most 10 steps (section 4 shows why one retry per cell would exceed the 8.0 ceiling). Two repetitions give no confidence interval. Report both values and the range only. |
| Held fixed | git commit (recorded, check passed), EMR release label, m5.xlarge for every node, region us-east-2, EBS size, Spark job jar and arguments (executor memory and cores, dynamic allocation settings, `shufflePartitions`, checkpoint location pattern), input prefix content, output format, one cluster per policy, same day |
| Run order | FIXED window first (10k, 10k, 50k, 50k), then SCALED window (same order). Order within a window is not randomized. This confounds policy with time of day and with warm S3 and cold start effects. Stated as a limitation, not removed. |
| Seed | `seed=` argument of `AnalyticsMain` fixed and recorded. Source-order cohorts are deterministic. |

Two separate cluster windows, not one cluster whose policy is changed between phases. Changing the policy in place would save one cluster start but needs a Terraform update on a live cluster whose plan I cannot predict. If the human prefers the in-place variant, the plan must show only an in-place update of the scaling policy, otherwise abort.

Spark settings that decide whether scaling can happen. UPDATED 2026-11-18 (the earlier text said spark-engineer still had to set them). OBSERVED in both committed specs (`scripts/pipeline-specs/exp-b-spark-10000.json` and `-50000.json`, read with the Read tool), identical except for cohort paths and export run id: `--deploy-mode cluster`, `--driver-memory 2g`, `--driver-cores 1`, `--executor-memory 3g`, `--executor-cores 2`, driver memoryOverhead 512m, executor memoryOverhead 1g, dynamic allocation enabled with shuffleTracking, minExecutors 2, initialExecutors 2, maxExecutors 6, `spark.sql.adaptive.coalescePartitions.enabled=false`, `spark.yarn.maxAppAttempts=1`, `shufflePartitions=48`. `code=REPLACE_WITH_HEAD_GIT_SHA` is still unfilled in both. Reasons (spark-engineer's proposal as relayed; all ASSUMPTIONS, none measured, none chosen to force a scale-out): 2 initial and minimum executors is what one 4-vCPU core node holds with the driver; 6 maximum is what three nodes hold; 48 partitions gives even waves on 4 slots (1 node) and 12 (3 nodes) and is far below the default 200 for the many short iterative jobs; coalescing is off so that scale-out becomes possible, not forced (human decision 2026-11-18, recommended option); maxAppAttempts 1 because outputs use errorifexists; executor sizing assumes about 12 GB of YARN memory per m5.xlarge and unenforced vcores (UNVERIFIED); the same settings apply in the FIXED and SCALED windows, so only the cluster maximum varies. The full record is in the manifest (`spark_settings_observed`, `spark_settings_reasons`).

Proposed decision rules (need the human's confirmation at approval; also in the manifest `decision_rules`). H1 is read from the actual core-node count over time (list-instances and list-instance-groups timeline), not from YARN pending containers, because the FIXED window also shows pending containers. Scale-out also depends on the job configuration, so a null result for H1 does not by itself falsify EMR managed scaling. H2: SCALED is faster at a size only if both SCALED repetitions beat both FIXED repetitions for that size, otherwise no difference is claimed; wall time is End minus Start of the EMR step Timeline. n is 2 per cell, so no confidence interval exists.

Spec gate before approval (F5): the human replaces `code=REPLACE_WITH_HEAD_GIT_SHA` in both specs with the 40-hex parent commit of the spec commit, then both spec sha256 values are pinned in the manifest. The run must not start while any `REPLACE_WITH` string remains. Human-run check (text only, not run by me): `grep -c REPLACE_WITH scripts/pipeline-specs/exp-b-spark-10000.json scripts/pipeline-specs/exp-b-spark-50000.json` must report 0 for both files.

Experiment A note (F6): `exp-a-pipeline-baseline-v1.yaml` declares 2 core nodes (`SC_OPS_EMR_CORE_BASELINE` 2). The Terraform default `emr_core_instance_count` is now 1 (relayed, not re-read by me). Running A with the default would silently use 1 core node. The A manifest now requires the explicit setting `TF_VAR_emr_core_instance_count=2`; A's design is unchanged.

## 3. Measurements and sources

All timestamps are UTC and come from AWS, not from the operator's clock. Raw output goes under `experiments/raw/<experiment-id>/<run-id>/` (immutable, sha256 per file, written once). Failed runs are kept.

| Measurement | Source (read-only call) | Notes |
|---|---|---|
| Step queue, start, end, state, failure reason | `aws emr list-steps` and `aws emr describe-step` (Timeline CreationDateTime, StartDateTime, EndDateTime) | per-run wall time = End minus Start |
| Cluster ready time | `aws emr describe-cluster` Timeline | start-up overhead |
| Core node count over time | `aws emr list-instances --instance-group-types CORE` with per-instance `Status.Timeline` (CreationDateTime, ReadyDateTime, EndDateTime); `aws emr list-instance-groups` (RequestedInstanceCount, RunningInstanceCount) | gives provision and release timestamps per node, independent of metric resolution |
| Capacity and load over time | CloudWatch namespace `AWS/ElasticMapReduce`: CoreNodesRunning, CoreNodesPending, ContainerPending, ContainerAllocated, YARNMemoryAvailablePercentage, AppsRunning (names ASSUMPTION; EMR metric resolution of 1 or 5 minutes is UNVERIFIED), read with `aws cloudwatch get-metric-statistics` after the window, before teardown plus after (metrics persist) | if resolution is 5 minutes, a short scale-out may be seen only through the instance timelines |
| Scaling decision log | EMR cluster events, if available: `aws emr describe-cluster` and the EMR log prefix on S3 (log URI configured? UNVERIFIED) | not required for the gate |
| Spark task and executor counts, shuffle bytes | Spark event logs or the run manifest `_run/.../_spark-manifest.json` counters if present on S3 (UNVERIFIED that event logging is on) | if absent, reported as "not measured" |
| Input and output bytes, object counts | `aws s3 ls --summarize --recursive` on the run prefix | S3 listing is billed by request; keep to one listing per run |
| Row counts and counters | the run manifest, as in local runs | |
| Determinism | existing multiset comparison tool (the one that produced `cmp-*.log`) between repeated runs of a cell, and between FIXED and SCALED runs of the same size. Outputs downloaded to local disk (billable egress, see section 4) | file names carry a UUID, so raw byte sha256 per file is not a valid check (F11); the normalised-name checksum scripts exist locally |
| Node-hours and computed cost | sum of instance runtime from instance timelines x list price | computed, not billed |
| Actual cost | AWS Cost Explorer or Budgets the next day, by service, before credits | billing lag; the ledger row stays "pending" until read |

## 4. Cost estimate

Every price below is a list-price assumption copied from repository comments or from my memory, none checked against AWS. Nothing here is an invoice.

Unit assumptions: m5.xlarge EC2 USD 0.192 plus EMR uplift USD 0.048 = USD 0.24 per node-hour (from `variables.tf` comments); EMR interface endpoint USD 0.02 per hour while an enable flag is true (same file); EBS about USD 0.009 per node-hour (ASSUMPTION, 64 GiB gp at USD 0.10 per GiB-month); S3 egress to the internet USD 0.09 per GiB (ASSUMPTION; any free monthly allowance is not counted on); KMS and S3 request costs are allowances because object counts are unknown.

Duration assumptions (not measured on EMR): start-up 0.25 h; Spark step on one core node 10k at most 15 min, 50k at most 60 min (the laptop took 7-10 min and 28-29 min, F10; EMR with one 4-vCPU core node is UNKNOWN); 0.5 h idle at the end.

| Item | Fixed window (2 nodes) | Scaled window (up to 4 nodes, held at max the whole time = upper bound) |
|---|---|---|
| Start-up 0.25 h + steps (2 x 15 + 2 x 60 min = 2.5 h) + idle 0.5 h = 3.25 h | 3.25 x 2 x 0.24 = 1.56 | 3.25 x 4 x 0.24 = 3.12 |
| EMR interface endpoint 3.25 h x 0.02 | 0.07 | 0.07 |
| EBS | 0.06 | 0.12 |
| Allowed retry: one extra 50k step, 1 h (one retry per window in total, see the retry rule below) | 1 x 2 x 0.24 = 0.48 | 1 x 4 x 0.24 = 0.96 |
| Subtotal | 2.17 | 4.27 |

Retry rule (PROPOSED, needs the human's confirmation at approval; F7). The table budgets one retry per window, and it is a 50k one. The earlier stop rule allowed one retry per cell, that is up to 4 retries. The two omitted 10k retries (15 min each) would cost fixed 0.25 x 2 x 0.24 = 0.12 plus scaled 0.25 x 4 x 0.24 = 0.24, total 0.36. Worst case under the per-cell rule: 7.94 + 0.36 = 8.30, above the 8.0 ceiling. Under the proposed rule, at most one retry per window in total (any cell, new run id), the worst case stays at the figure below (2.17 + 4.27 + 1.50 = 7.94, below 8.0), because a 50k retry is the most expensive single retry and is already in the table. The ceiling is not raised. Maximum steps become 10 (8 planned plus 2), not 12. All durations and prices are assumptions.

Shared allowances: S3 storage of about 10 GB of outputs for under one day (under 0.05), S3 and KMS requests 0.50 (ASSUMPTION), output downloads for determinism about 10 GiB x 0.09 = 0.90 (upper bound), CloudWatch reads 0.05. Subtotal about 1.50.

Worst-case experiment total: 2.17 + 4.27 + 1.50 = about USD 7.9, rounded to **USD 8.0**. A central guess (all steps at the lower durations, the scale-out less than the maximum) is about USD 3 to 4. That is a guess, not an estimate with a basis, and the worst-case figure is the one for the approval.

Fit under the USD 25 cap:

| Line | USD | Basis |
|---|---|---|
| Spent, recorded in the ledger | about 0.36 AWS, about 0.0001 Anthropic, 0.00 Voyage | F12, reported, readings from 2026-11-17 and 01:30 CST 2026-11-18 |
| Spent but NOT in the ledger (UNKNOWN) | unknown | Fargate task hours for the live service verification of 2026-11-18, Anthropic planner and synthesis diagnostics (commits `9d11fbb`, `222e17a`, no ledger row), later Voyage use, standing costs since 2026-11-16 |
| Planning allowance for the unknown rows | 3.00 | ASSUMPTION; the human replaces it with a fresh reading before approving |
| Standing cost to 2026-11-30 | about 3 to 5 | Phase 12 estimate USD 3.10 and AWS forecast of 5.71-5.73 for the month; reported or estimated, partly overlaps the spent rows |
| This experiment, worst case | 8.0 | above |
| Total | about 14 to 16.5 | 0.36 + 3.00 + 5 + 8.0 at the high end |
| Headroom under 25 | about 8.5 to 11 | not allocated; other Phase 15 spending (further embedding, Neptune if any, service hours) comes out of it |

Readings of 2026-11-18 (reported by the human; I did not observe them):

| Item | Status | Detail |
|---|---|---|
| EMR read-only checks | OBSERVED by the human | `aws emr list-clusters --active` returned 0 clusters; release label `emr-spark-8.1.0` exists |
| EMR cluster creation | UNVERIFIED | never run in this account; an Organizations policy denied EMR on 2026-11-15; the first creation is the only proof and costs money |
| AWS month-to-date | OBSERVED by the human (partial) | USD 0.49; billing lags and Fargate is not yet shown, so it is a lower bound |
| Anthropic | OBSERVED by the human | USD 0.02 |
| Voyage | UNVERIFIED | reported free, not observed |
| The USD 3.00 allowance for unrecorded rows | still ASSUMPTION | the readings are partial and do not replace it |

Proposed manifest ceiling: `cost_limit_usd: 8.0` for the experiment, with a human stop rule: stop and tear down if the computed spend (node-hours x price) reaches USD 6, or if the combined ledger total, re-read from the billing pages, reaches USD 15 before a window starts. The AWS Budgets alerts (10, 15, 20) do not stop charges.

If the human wants less: drop the 10k cell from the SCALED window (H2 untested) saves about 0.3-0.6; run 1 rep per cell saves about 1.5. Both reduce the evidence further.

## 5. Human-run command sequence

The human runs each step alone and pastes the output. No keys, profile values or account IDs appear in any command or paste; account and profile come from environment variable names already set in the human's shell (`AWS_PROFILE`, `TF_VAR_allowed_account_ids`, `SC_OPS_AWS_REGION`). Bucket and cluster identifiers are written as `<...>` and are read by the human from Terraform outputs outside agent sessions. Registry caveat: scripts below are allowed only if section 8 is ratified (F8). An agent runs a script only when it is the named executor.

Phase 0, gates before any spend (no cost)

1. Human: re-read the AWS billing page, the Budgets page, the Anthropic usage page and the Voyage usage page, and give the totals to the orchestrator for a new ledger row. This replaces the 3.00 allowance.
2. Human: confirm EMR is usable. Read-only: `aws emr list-release-labels` (does the label `emr-spark-8.1.0` appear? `variables.tf` says it is unverified) and confirm no active cluster: `aws emr list-clusters --active`. EMR creation has never run in this account (Phase 15 prompt), and an Organizations policy denied EMR on 2026-11-15; the only proof is the first cluster creation, which costs money. Accept that the first apply is also the test, and abort rule: if the cluster does not reach WAITING within 30 minutes, tear down.
3. test-engineer (S12): `scripts/check.sh` on a clean tree at the commit to be run. Record the commit SHA and the log path. Without it, law 2 is not met (F13).
4. experiment-engineer (S18, a later work order): author `experiments/manifests/exp-b-elasticity-v1.yaml` (hypothesis, variables, seed, metrics, stopping rule, cost 8.0, commit, pipeline spec hashes). Then the human reviews it and records the manifest sha256.
5. experiment-engineer: dry validation only, `scripts/run-experiment.sh --manifest experiments/manifests/exp-b-elasticity-v1.yaml`. Expected: DRY_RUN_VALIDATED. This does not authorize anything.
6. HUMAN APPROVAL POINT 1: the human reads the manifest, the worst case (USD 8.0) and the ledger total, and says yes or no in chat. Nothing after this line starts without it. Capacity change (law 6, `docs/agents.md` section 7): the SCALED window raises core nodes above 1 and needs this approval with this estimate.

Phase 1, inputs (small cost)

7. Human: copy the Spark input (the J09 export and the ER cluster assignments that the local 50k and 10k Spark runs read, exact directories to be named by spark-engineer, candidate `target/phase15-runs/dblp-<N>/hadoop-export-b` and `er`) to a new experiment prefix in the curated bucket, for example `aws s3 cp <local dir> s3://<curated-bucket>/experiments/elasticity-v1/in/<size>/ --recursive`. The cp command is not in the registry (blocker B-UPLOAD). The human runs it outside the registry, or infra-engineer adds a script. Record the object counts and byte totals.
8. Human: verify the uploaded size and sha256 of a sample file against the local file. Paste.

Phase 2, FIXED window

9. Human sets the Terraform inputs as environment variables, one at a time: `export TF_VAR_enable_emr_spark=true`, `export TF_VAR_enable_emr_mapreduce=false`, `export TF_VAR_emr_core_instance_count=1`, `export TF_VAR_emr_managed_scaling_min=1`, `export TF_VAR_emr_managed_scaling_max=1`. (Whether EMR accepts a managed scaling policy with min equal to max is UNVERIFIED.)
10. deploy-engineer (S16): `scripts/plan.sh`, then the human reads the plan. It should add the Spark cluster, the scaling policy and the EMR interface endpoint, and nothing else. Anything else: stop.
11. HUMAN APPROVAL POINT 2: the human approves this plan and applies the saved plan outside agent sessions (`terraform apply` is denied to every agent). Record the apply time. The billing clock starts here.
12. Human (or the cluster-state check by deploy-engineer): `aws emr list-clusters --active` shows the cluster and `describe-cluster` shows WAITING. Paste.
13. For each of the four steps, in order (10k, 10k, 50k, 50k): deploy-engineer (S15) runs `scripts/run-bounded-pipeline.sh --phase spark --pipeline-spec <spec for the cell> --dataset-id dblp --dataset-version 2026-11-01 --sample-size <10000 or 50000> --run-id <new run-uuid4> --i-acknowledge-the-usd-25-budget`, with a unique run id and output prefix per repetition. After each: the human pastes the exit code and the `target/pipeline-runs/<run id>-spark.json` record path.
14. Collection after each step and before teardown (read-only): `aws emr describe-step`, `aws emr list-instance-groups`, `aws emr list-instances`, the CloudWatch reads from section 3. Save under `experiments/raw/...` (a collector path that is not in the registry; either a human paste that experiment-engineer files, or a collector script registered later, see section 7).
15. Teardown of the window: `export TF_VAR_enable_emr_spark=false`, `scripts/plan.sh`, review that it only removes the cluster, policy and endpoint, then the human applies. Verify: `aws emr list-clusters --active` returns nothing and the interface endpoint is gone (`aws ec2 describe-vpc-endpoints`, read-only). Record the teardown time. Same day.

Phase 3, SCALED window

16. Same as steps 9 to 15, with `TF_VAR_emr_managed_scaling_max=3` (min 1, core count 1) and `export SC_OPS_EMR_CORE_BASELINE=3` before step 13, because the script refuses a core count above its baseline default of 2 and the cluster may be at 3 while the script checks (the script's checking moment, at start only or also while polling, is UNVERIFIED; if it refuses mid-run the run is a failed run, kept). Between steps, wait long enough for the scale-in to complete and be observed (the idle period after the last step must be at least the scale-in delay; EMR's scale-in delay is UNVERIFIED).

Phase 4, close

17. Human: download the outputs for the determinism check (or limit it to one run per cell to cut egress) and run the comparison tool. Paste the result lines.
18. Human: delete the experiment prefixes under `experiments/elasticity-v1/` only if the human decides to (data deletion rule; they are scratch and the 3-day scratch lifecycle applies only under `scratch/`, so a path under `scratch/` is preferable, to be decided by the human).
19. Next day: the human reads Cost Explorer by service, before credits, and the ledger gets rows (start, end, resource, estimate, reading) per CLAUDE.md and the ledger rule.
20. experiment-engineer: write the summary in `reports/experiments/` from the saved raw results only, with run counts and uncertainty.

## 6. Risks and what cannot be evaluated

- EMR has never run in this account. Creation, the `emr-spark-8.1.0` label, the interface-endpoint networking for private-subnet nodes without NAT, and the jar execution are all UNVERIFIED. The first apply may fail after billing starts.
- Whether the state machine's Spark phase runs `AnalyticsMain` in cluster mode and reads its inputs from `s3a://` is UNVERIFIED (the Phase 15 prompt flagged the Hadoop side as "a local-runner entry point, to verify"). A failure here is blocked work for spark-engineer or infra-engineer, not something to patch in the experiment.
- Scale-out depends on the Spark job requesting more than one node's capacity. If it does not, H1 fails and the result is "no scale-out under this job configuration". It says nothing about managed scaling in general.
- EMR managed scaling reacts in minutes. Short steps (10k) may finish before extra nodes are ready. That is H2's point and is also a reason a 10k cell may show nothing.
- Two repetitions per cell, one cluster per policy, one fixed order, one day, one account. No statistical claim is possible. Differences between FIXED and SCALED are confounded with cluster start order and AWS-side variation.
- Computed cost uses list prices that were not checked. The real bill is delayed. The AWS used-amount readings already differ between two pages (0.36 vs 0.10) for an unknown reason.
- The ledger has unrecorded spending rows (section 4). The headroom figure is only as good as the human's fresh reading.
- The ceiling is not an AWS-enforced cap. A hung Spark step is bounded by the Step Functions timeout only if that timeout cancels the EMR step (UNVERIFIED). The busy-too-long alarm default is 5 h and has no action unless an SNS ARN is supplied. The human's stop rule is the real bound.
- Local determinism evidence (F11) shows 10 floating-point-order mismatches at 10k. The cluster may show the same or more. Reporting rule: counts per dataset, with the mismatch class named.
- Not evaluated: elasticity of the service, Neptune, ECS, Hadoop MapReduce stage, SQS backlog scaling, concurrency, full DBLP scale, anything beyond the 10k and 50k cohorts and a 1 to 3 core-node cluster. The professor's original 100,000-work target is not covered (no 100k cohort exists).
- EMR managed scaling with `min = max` for the baseline is unverified; if EMR rejects it, the baseline needs a policy-free cluster, which needs an infra-engineer change (variable to disable the policy).

## 7. Owners, blockers and constitutional items

| Item | Owner | Constitutional diff? |
|---|---|---|
| Out-of-date "B cut" reasoning, new manifest `exp-b-elasticity-v1.yaml`, collectors, raw archive layout, summary | experiment-engineer (me, on a later work order after approval) | No |
| Pipeline spec JSON for the Spark step with fixed executor and partition settings, the S3 input read path, checkpoint prefix | spark-engineer (arguments), infra-engineer (spec files location and S3 read of the inputs), experiment-engineer pins their sha256 in the manifest | No |
| Upload of the cohort and export to S3 with verification (blocker B-UPLOAD) | infra-engineer to author a script, or the human to run `aws s3 cp` outside the registry | A new registered script needs a constitutional diff (factory-engineer) |
| Option to disable the managed scaling policy for the FIXED baseline, if EMR rejects `min = max` | infra-engineer | No |
| Raising `SC_OPS_EMR_CORE_BASELINE` to 3 | the human (environment variable); infra-engineer if the script default is to change | A script edit unregisters it until a new hash is recorded (R9) |
| Paid execution path in `run-experiment.sh` (`--execute` is refused, gates G1-G5) | infra-engineer to author, factory-engineer to register the new hash | Yes. Alternative with no diff: run the paid steps through `run-bounded-pipeline.sh` under S15 and use `run-experiment.sh` only for the dry record. This plan uses the alternative. |
| Collector for CloudWatch and EMR timelines (read-only AWS calls) | experiment-engineer authors under `experiments/collectors/`; it is not a registered script, so I cannot run it. The human pastes the output, or infra-engineer authors a registered `scripts/` collector | A registered collector needs a constitutional diff |
| Full check on the recorded commit | test-engineer (`scripts/check.sh`, S12) | No |
| Plan, apply handoff, smoke and teardown scripts | deploy-engineer executes `plan.sh` and `cleanup.sh`; the human applies | No |
| Ratification of the registry (F8) | human, factory-engineer | Yes, if not already done |
| Experiment documentation and ledger rows | documentation-engineer (docs), human and orchestrator (cost ledger under `docs/agent-runs/`, human-owned) | No |
| Any raise of the max above 3 core nodes, any added node type, a cluster beyond the cap, or more repetitions with more node-hours | human, with a new cost estimate | No |

## 8. Decisions needed from the human

1. Is the worst case of USD 8.0 acceptable, given a fresh ledger reading?
2. Is EMR usable (step 2 above)?
3. Two repetitions per cell, or one repetition each (cheaper), or drop 10k from the SCALED window?
4. Two windows (this plan) or one cluster with an in-place policy change?
5. Who uploads the inputs (human `aws s3 cp` or an infra-engineer script)?
6. Which commit is the production commit, and when does test-engineer run `scripts/check.sh` on it?

### Human decisions of 2026-11-18 (recorded by experiment-engineer, as relayed by the orchestrator)

| # | Decision | Recorded effect |
|---|---|---|
| 1 | Manifest ceiling USD 8.0 worst case; human stop at USD 6 computed spend | `cost_limit_usd: 8.0` and stop rule in `experiments/manifests/exp-b-elasticity-v1.yaml` |
| 2 | EMR usability | read-only checks passed (section 4); creation still unproven; abort if the cluster is not WAITING within 30 minutes |
| 3 | Two repetitions per cell | 4 cells, 8 planned steps. Retry bound: at most 12 with one retry per cell was the earlier wording; PROPOSED replacement (needs confirmation): one retry per window, at most 10 steps (section 4) |
| 4 | Two separate cluster windows, FIXED (min=max=1 core) first, then SCALED (1 to 3 core), same day | manifest run order |
| 5 | The human uploads inputs with `aws s3 cp`, no script | B-UPLOAD is a human action; upload not yet done; Spark input checksums NOT_PINNED |
| 6 | Production commit not yet chosen | manifest holds the placeholder `PLACEHOLDER_COMMIT_NOT_CHOSEN`; no SHA invented |

Decision 4 leaves open whether EMR accepts a managed scaling policy with min equal to max (UNVERIFIED, section 6).

### Repetitions key (recorded 2026-11-18)

OBSERVED: `scripts/run-experiment.sh` reads `metrics.runs_per_size` (line 286, as relayed with lines 164-172 of the parser by the orchestrator, who read them). It matches a line of exactly two spaces then `runs_per_size:`, takes the rest as the value, and strips no inline comment. It only records and prints the value. The first dry run printed `runs per size: <none>` because the manifest had only `runs_per_cell`. The manifest now has `runs_per_size: 2`, with the explanation on a separate comment line. The decision is 2 repetitions per cell (size x policy), so the key means per size per capacity-policy cell, and the total is 4 runs per size. ASSUMPTION: the next dry run prints 2. I have not run it.

### Pipeline specs and remaining pre-approval items (recorded 2026-11-18)

OBSERVED: infra-engineer authored `scripts/pipeline-specs/exp-b-spark-10000.json` and `scripts/pipeline-specs/exp-b-spark-50000.json`. They differ only in cohort paths and export run id. UPDATED 2026-11-18: the earlier "728 bytes each" and "no executor settings" statements are stale (I did not measure the current size and do not state one); the specs now carry the executor, dynamic-allocation and partition settings listed in section 2. The manifest references these paths. Their sha256 fields remain explicit placeholders (`NOT_PINNED_PLACEHOLDER`), because both specs still hold `code=REPLACE_WITH_HEAD_GIT_SHA`.

Remaining before the manifest can be approved:

1. Executor, partition and dynamic-allocation settings: DONE in the specs, reasons recorded in section 2 and in the manifest (all assumptions).
2. The `code=` value: the human sets it, using the parent commit of the spec commit.
3. EMR role access to the `experiments/elasticity-v1/` input and output prefixes (and the `scratch/spark-checkpoint/` checkpoint prefix): UNVERIFIED.
4. Commit the final specs, run `scripts/check.sh` (test-engineer, S12) on that commit, record the SHA and log path in the manifest (replacing `PLACEHOLDER_COMMIT_NOT_CHOSEN` and `PLACEHOLDER_CHECK_LOG_NOT_RECORDED`), pin the spec sha256 values, then the human approves the manifest by its sha256.
5. Spark input checksums or object counts and byte totals (`NOT_PINNED`), and the human upload to the curated bucket (not done).
6. `SC_OPS_EMR_CORE_BASELINE=3` for the SCALED window (human decision).

### Hook events and disclosures (rule 4)

- Relayed by the orchestrator, NOT observed by me: infra-engineer's Bash write of the specs was refused by D8, and it then created them with the Write tool inside its own scope. The orchestrator surfaces this to the human.
- OBSERVED by me, separate event: my read-only Bash command (`cd scripts && grep ...; cat ...; diff ...`) was refused with `BLOCKED by guard-dangerous [D9-scripts-bash-write]: a Bash write under scripts/ is allowed only for infra-engineer`. The orchestrator records it as a text-match false positive. I did not retry or rephrase it.
