# Infrastructure guide (Phase 12, stage S14 output, documented in S19)

Status: DRAFT, first dated 2026-11-12, updated 2026-11-13 for Phase 12 repair round 4 (brief 29), and updated again on 2026-11-13 for Phase 13 repair round 1 ([brief 14-18](agent-runs/phase-13/briefs/14-18-repair-round-1.md) section 5). Branch `main`. **Phase 12 is committed** as `c6654d3` ("phase-12: offline Terraform infrastructure and operational scripts", 2026-11-13), followed by `719e56a` and `29f010a` ("docs: Phase 13 work order"), which is the current HEAD (AUTHOR, `git log --oneline`). Except for the Phase 13 notes, this file describes Phase 12 as committed in `c6654d3`. **Phase 13 is UNCOMMITTED.** It changes `scripts/` and `infra/terraform/`, and it adds `scripts/check.sh`, `package.sh`, `run-experiment.sh` and `archive-evidence.sh` (AUTHOR, `git status --short`). *Updated 2026-11-13 for Phase 13 repair round 2 ([brief 19-20](agent-runs/phase-13/briefs/19-20-repair-round-2-followups.md) section 2):* section 14 now lists those four scripts, the three shared libraries and the test harness that infra-engineer added in repair round 1 ([report 14](agent-runs/phase-13/reports/14-infra-engineer-repair1.md)), and says which of them anyone has run. *Updated 2026-11-13 for Phase 13 repair round 3 ([brief 24-26](agent-runs/phase-13/briefs/24-26-repair-round-3.md) section 2):* sections 6, 12, 14.2 and 14.4 now cite the fourth `package.sh` run (`package.log` lines 84 and 85) and the fourth `smoke-test.sh --local` run (`smoke-local-4.log`), both made after repair round 1 and both passing, and cite `smoke-test.sh` header blocks by name. Round-3 update (2026-11-13, NEW-3 of [report 27](agent-runs/phase-13/reports/27-code-reviewer-narrow-review-round3.md)): `check.sh` has since been run once in full (`target/phase13-logs/check-full.log`, `SCHOLARCHAIN RESULT check.sh OK exit=0 ... tree=dirty`; [report 28](agent-runs/phase-13/reports/28-test-engineer-full-check.md)), and `archive-evidence.sh` is executed by harness section D on synthetic trees but NOT run on real evidence. Still NOT run by anyone: `archive-evidence.sh` on real evidence, `plan.sh`, `deploy.sh`, `rollback.sh`, `cleanup.sh`, `run-bounded-pipeline.sh`, and every cloud mode. Where this file and a script header differ, the header wins. Phase 13 notes below are marked *Phase 13*, and **P13LOG** means a line in `target/phase13-logs/` (git-ignored).

Round 4 note (2026-11-13): [`infra/terraform/README.md`](../infra/terraform/README.md) grew in round 4 (762 lines), so the "README lines N to M" citations in this file refer to the pre-round-4 README and may now point at different text. Cite by section name, not by number. Round 4 changes are from [report 27](agent-runs/phase-12/reports/27-infra-engineer-repair4.md) (AGENT-REPORTED) and were read by this author in the README, `variables.tf`, `course.example.tfvars` and the scripts. No agent has re-reviewed them yet (report 27, NEXT GATE). See section 13.

Author: documentation-engineer (S19, Phase 12 step f, brief [22](agent-runs/phase-12/briefs/22-documentation-engineer-infrastructure.md)). The authoritative description of the Terraform, its cost table and its accepted residuals is [`infra/terraform/README.md`](../infra/terraform/README.md), owned by infra-engineer. This guide points to it and does not replace it. Where the two differ, the Terraform README wins, and the difference is a documentation defect to report.

## 0. Read this first

1. **Phase 12 text: nothing has been created in AWS.** *Updated 2026-11-18 (Phase 15): that is no longer true. The service ran as one ephemeral Fargate task in the `course` environment on 2026-11-18 (section 9.1, reported by the orchestrator). Who ran the apply and what else exists in the account was not recorded in the work order. The sentence below is the Phase 12 state, kept as history.* No `terraform plan` exists, no apply ran, no AWS resource was created, and no script was run against an account. The human chose offline authoring, so the plan gate stays OPEN and moves to the start of Phase 14 ([STATE.md](agent-runs/phase-12/STATE.md), human decision 2; [Terraform README](../infra/terraform/README.md) lines 5 to 7).
2. **The six scripts are AUTHORED and NOT REGISTERED.** *Phase 13:* so are the four new scripts, the three libraries and the harness in section 14. The approved-script registry is still EMPTY ([`docs/agents.md`](agents.md) section 8). No agent may run them until a constitutional diff registers them after human ratification.
3. **No script runs Terraform apply or destroy.** `deploy.sh` and `cleanup.sh` print the human's command text and stop. The human runs apply outside agent sessions ([`docs/agents.md`](agents.md) section 7; Terraform README lines 617 to 618, residual D7).
4. **Phase 12 text: the services task is not reachable as built, and a started task exits 2** (Terraform README lines 285 to 291). *Updated 2026-11-18 (Phase 15, route a):* with `services_ingress_cidrs` set to one operator address and `services_desired_count` 1, the task is reachable from that address over plain HTTP, and it ran (section 9.1). With the defaults (`[]` and 0) it is still closed. Still true: there is no load balancer and no target group. The `compute.reachable` output still prints `false`, a hard-coded literal that is now wrong for the opt-in case (section 9.1).
5. **Every price and almost every AWS behaviour in this file is UNVERIFIED.** No read-only AWS profile exists yet (Terraform README lines 5 to 7).

### Marks used below

| Mark | Meaning |
|---|---|
| OBSERVED | The orchestrator or this author ran the command and saw the output. The source log or file is named |
| READ | Read from the code or the Terraform README by this author or a reviewer. Reading is not executing |
| REVIEWED BY READING | A code-reviewer report says so. Reviewers ran no command (each report's `COMMANDS RUN` line) |
| AGENT-REPORTED | Claimed by the agent that did the work, not repeated by anyone else |
| UNVERIFIED | Nobody in the record has observed it |

## 1. What was observed in Phase 12, and what was not

OBSERVED by the orchestrator for the final state (repair round 3), log `target/phase12-logs/d3-orchestrator-verify.log`, excerpt in [command-output.md](agent-runs/phase-12/command-output.md) lines 68 to 83:

- `terraform fmt -check -recursive`: `FMT_EXIT=0`.
- `terraform validate`: `Success! The configuration is valid.` and `VALIDATE_EXIT=0`.
- `bash -n` and `shellcheck`: `EXIT=0 for plan, deploy, rollback, smoke-test, run-bounded-pipeline, cleanup`.
- The plan classifier `scripts/lib/plan-classify.jq` in both modes: `jq-regex EXIT=0` and `jq-summary EXIT=0`, on an empty input (`COUNTS create=0 update=0 delete=0 replace=0`, `REFUSE-COUNT 0`). That shows the file parses and runs. It does not show the refusal rules work on a real plan.
- No `.scala` or `.sbt` file is newer than `.claude/.last-test-run` (`find`, no output). So no Scala or sbt file changed in Phase 12, and no new `sbt check` was needed (human decisions 10 and 14, [STATE.md](agent-runs/phase-12/STATE.md)).

OBSERVED by this author on 2026-11-12: the same fmt, init, validate, `bash -n` and `shellcheck` commands. See section 11.

tfsec, quoted exactly from [command-output.md](agent-runs/phase-12/command-output.md) lines 59 to 66 (the infra-engineer's step a3 log lines; the orchestrator did not run tfsec itself):

- The whole-tree scan failed to parse a `check` block: `Error: scan failed: ... naming.tf:141,1-6: Unsupported block type; Blocks of type "check" are not expected here.`
- A modules-only scan reported `216 passed, 46 potential problem(s) detected.` with `EXIT=1`. The 46 results were not triaged by the orchestrator.

NOT observed by anyone in the record:

- Any `terraform plan`. None exists.
- Any run of the six scripts, in whole or in part. Their runtime behaviour is REVIEWED BY READING only (reports 10, 17, 19 and 21).
- The infra-engineer's synthetic tests (classifier on synthetic plan JSON, account-ID mask, jar head-object handling, tfvars `find`, bash 3.2 error trap, newline refusal). These are AGENT-REPORTED ([repairs.md](agent-runs/phase-12/repairs.md)).
- The plan-time `check "resource_names_follow_contract"` block and the DynamoDB TTL precondition. They run only at plan time ([command-output.md](agent-runs/phase-12/command-output.md) lines 33 and 46).
- Any AWS behaviour, any AWS price, and the triage of the tfsec results.

## 2. Layout and module map

Terraform root: [`infra/terraform/environments/course`](../infra/terraform/environments/course/). Modules: `infra/terraform/modules/<name>`. Pinned versions: Terraform `~> 1.17.0` (1.17.2 installed, OBSERVED), AWS provider `= 6.73.0` (Terraform README lines 29 to 31; this author's `terraform init` printed `Reusing version 6.73.0 of hashicorp/aws from the dependency lock file`). The lock file `environments/course/.terraform.lock.hcl` is untracked until the phase commit (README line 30, finding P8-14).

"Key resources" are quoted in substance from the Terraform README layout table (lines 11 to 27). "Needs" is READ from the module blocks in [`environments/course/main.tf`](../infra/terraform/environments/course/main.tf) (line numbers given).

| Module | Purpose | Key resources | Needs (inputs from other modules or the human) |
|---|---|---|---|
| `foundation` | Cost guard and tagging | Account-wide AWS budget (USD 25, alerts at 10, 15, 20), optional cost-allocation tag activation, required-tag validation | `budget_alert_emails` from the human; name prefix and tags from `naming.tf` (main.tf 22 to 31) |
| `network` | VPC and reachability | VPC in 2 AZs; public, private-app and private-data subnets; no NAT; S3 and DynamoDB gateway endpoints; optional interface endpoints; security groups `runtime_egress`, `loader_egress`, `app`, `batch`, `neptune`, `endpoints` | Region, CIDR, AZ count; the merged AWS-owned S3 read list; the EMR interface endpoint list while an EMR enable variable is true (main.tf 33 to 42) |
| `identity` | Keys, secrets, roles | One KMS key; three secret records WITHOUT values (Anthropic key, Voyage key, services query token); IAM roles for ECS execution, runtime, loader, EMR service and instance, Step Functions, Neptune bulk loader, optional deployment role | All resource names from `naming.tf`; the Neptune cluster resource ID when enabled; the merged AWS-owned S3 read list; `deployment_trusted_principal_arns` from the human (main.tf 44 to 83, re-checked 2026-11-13: the `identity` block closes at line 83; the earlier range 44 to 95 was wrong, C-8) |
| `data-lake` | Object storage | Raw, curated, graph and RAG buckets with SSE-KMS, public-access block, ACLs disabled, TLS-only and KMS-only bucket policy, versioning, lifecycle rules | KMS key from `identity`; bucket names (globally unique through `name_suffix`); `force_destroy` only in `cleanup_mode` (main.tf 96 to 103) |
| `dynamodb` | Operational and analytics tables | Eight operational tables plus the analytics serving table; on-demand with a request-unit ceiling; KMS; TTL on `expiresAt` where permitted; PITR on the audit tables; deletion protection | KMS key from `identity`; ceilings and PITR list (main.tf 105 to 114) |
| `neptune` | Graph store, off by default | Neptune Serverless (one writer), subnet group on the private data subnets, parameter groups, KMS, IAM auth, bulk-loader role association; everything behind `enable_neptune` (default false) | Data subnets and the `neptune` group from `network`; KMS key and bulk-loader role from `identity`; `neptune_snapshot_window_id` from the human when enabled (main.tf 116 to 138) |
| `vectors` | S3 Vectors | One vector bucket, five indexes (dimension and metric as variables), encryption, account-perimeter bucket policy | KMS key from `identity`; dimension (default 256) (main.tf 140 to 150) |
| `emr` | Batch compute, off by default | One ephemeral EMR cluster, instantiated twice: `mapreduce` on `emr-7.13.0` and `spark` on `emr-spark-8.1.0`; private app subnet; small capacity (the spark cluster may use managed scaling when max exceeds min); auto-termination; logs to `s3://<emr log bucket>/emr/<runtime>/` (*updated 2026-11-19: the Phase 12 text said `logs/emr/` in the curated bucket; see section 15*) | VPC, first app subnet and `batch` group from `network`; EMR service role and instance profile from `identity`; the separate EMR log bucket from `data-lake` (main.tf 214, READ) |
| `compute` | Runtime service | ECR repository (immutable tags, scan on push, KMS, lifecycle); ECS cluster; ONE Fargate task definition and service for the services image (public subnet, public IP, `runtime_egress` group, secrets by ARN); its log group; desired count 0 | Execution and runtime roles and secret ARNs from `identity`; public subnets and `runtime_egress` from `network`; `services_image_tag` from the human or `plan.sh` (main.tf 269 to 295) |
| `workflow` | Bounded pipeline orchestration | Step Functions state machine (no execution started); run-events SQS queue and dead-letter queue; state-machine log group; no EventBridge rule | States role and KMS key from `identity`; step and execution timeouts (main.tf 301 to 313) |
| `observability` | Alarms and dashboard | One dashboard; alarms for ECS, the dead-letter queue, DynamoDB throttles, pipeline not succeeded, EMR failed apps and busy-too-long when enabled, Neptune capacity when enabled | ECS names from `compute`, table names from `dynamodb`, queue and state machine from `workflow`, enabled EMR clusters; optional alarm action ARNs from the human (main.tf 318 to 341) |
| `environments/course` (root) | The one bounded, ephemeral environment | `naming.tf` is the single source of resource names; [`course.example.tfvars`](../infra/terraform/environments/course/course.example.tfvars) shows the bounded defaults with placeholders only; the optional account-wide EBS default-encryption resource (count 0 by default, main.tf 164 to 167) | The plan-time values in section 3 |

Not deployed: OpenSearch (human decision 7) and the Glue Data Catalog (no job reads a Glue table) (Terraform README lines 26 to 27).

The shared plan classifier [`scripts/lib/plan-classify.jq`](../scripts/lib/plan-classify.jq) is the single definition of "stateful" and of the plan refusal rules, used by `plan.sh`, `deploy.sh` and `cleanup.sh` (Terraform README lines 25 and 122 to 126).

## 3. Values the human supplies at plan time (names only)

These are never committed. No value appears here. Source: Terraform README lines 33 to 42; the variable descriptions in [`variables.tf`](../infra/terraform/environments/course/variables.tf).

| Variable name | Required | Note |
|---|---|---|
| `TF_VAR_name_suffix` | yes | 4 to 10 lowercase letters or digits; makes bucket names globally unique without the account ID. FIXED for the life of the environment |
| `TF_VAR_budget_alert_emails` | yes | Budget alert recipients. Declared `sensitive = true` since round 4 (A3-4), so plan output shows `(sensitive value)` (`variables.tf` lines 70 to 74, READ) |
| `TF_VAR_allowed_account_ids` | required by every script | The provider refuses any other account. The Terraform default is `null` (variables.tf lines 59 to 65), so the guard is off unless the human sets it |
| `TF_VAR_deployment_trusted_principal_arns` | yes | At least one explicit IAM user or role ARN; the account root is refused (human decision D2) |
| `TF_VAR_services_image_tag` | yes | Full 40-character Git SHA, never `latest`. `plan.sh` sets it to HEAD |
| `TF_VAR_neptune_snapshot_window_id` | when `enable_neptune = true` | Unique per load-and-query window |
| `TF_VAR_alarm_action_arns`, `TF_VAR_emr_busy_alarm_action_arns` | optional | For example an SNS topic ARN. No SNS topic exists in the code (report 21, "SNS: no `aws_sns_topic`") |
| `TF_VAR_aws_owned_s3_read_arns_extra` | optional | AWS-owned buckets the human verified are needed for EMR bootstrap |

Example placeholders (round 4, C-5): [`course.example.tfvars`](../infra/terraform/environments/course/course.example.tfvars) now holds `REPLACE-ME` (`name_suffix`), `REPLACE-WITH-YOUR-EMAIL`, `REPLACE-WITH-THE-40-CHARACTER-GIT-SHA` and `REPLACE-WITH-arn:aws:iam::<account id>:role/<your admin role>`, which fail their validation regexes on purpose until replaced. That they fail is READ from the variable validations and the file comments, not run; the example file is not loaded by Terraform automatically and must be copied outside the repository.

Script configuration uses the prefix `SC_OPS_` (for example `SC_OPS_AWS_REGION`, `SC_OPS_TF_DIR`, `SC_OPS_AWS_PROFILE_VAR`), because the core configuration loader refuses unknown `SCHOLARCHAIN_*` variables (Terraform README lines 51 to 54, finding F6). `SC_OPS_AWS_PROFILE_VAR` holds the NAME of the variable that holds the AWS profile; the scripts never print the profile value (script headers, READ).

Secret values never go in a variable file. After apply, the human fills the three Secrets Manager records (`anthropic-api-key`, `voyage-api-key`, `services-query-token`) out of band, and only then raises `services_desired_count` (Terraform README lines 44 to 49). A variable file, if used, lives OUTSIDE the repository: `plan.sh` and `cleanup.sh` refuse any `*.tfvars`, `*.tfvars.json` or `*.auto.tfvars*` file in the Terraform root other than `course.example.tfvars` (README lines 137 to 142; READ, not run).

## 4. Variables that matter

Defaults READ from [`environments/course/variables.tf`](../infra/terraform/environments/course/variables.tf). The reason column quotes the comment next to each default in substance. Prices in it are UNVERIFIED. The per-module reasons, the bucket and table tables, and the Neptune and S3 Vectors details are in the [Terraform README](../infra/terraform/README.md), sections "Data stores", "EMR placement" and "Runtime compute". They are not copied here.

| Variable | Default | Reason (variables.tf line) |
|---|---|---|
| `region` | `us-east-2` | Human decision of 2026-11-12, replacing `us-east-1` (line 7) |
| `environment` | `course` | One bounded ephemeral environment, human decision 3 (line 19). Sticky |
| `budget_limit_usd` | `25` | The project ceiling (line 79). Notification only |
| `budget_alert_thresholds_usd` | `[10, 15, 20]` | The instructor's alert points (line 86) |
| `az_count` | `2` | Spec minimum (line 109) |
| `interface_endpoint_services` | `[]` | A standing endpoint is about USD 7 per endpoint per AZ per month, UNVERIFIED (lines 115 to 117) |
| `enable_bedrock` | `false` | Bedrock quotas are 0; Anthropic and Voyage are used instead (line 125) |
| `vector_kms_indexing_principal` | `indexing.s3vectors.amazonaws.com` | Recalled from memory, UNVERIFIED; human confirms before the first apply (D11) (lines 146 to 153) |
| `kms_deletion_window_days`, `secret_recovery_window_days` | `7`, `7` | Ephemeral environment; persistent variant 30 (lines 161 to 173) |
| `cleanup_mode` | `false` | `true` removes the Terraform deletion safeguards, set only by the human for cleanup (lines 177 to 189) |
| `bucket_versioning` | all four `Enabled` | Raw is the source of truth; the others protect outputs and evidence (lines 193 to 213) |
| `analytics_table_name` | `null` = `scholarchain-course-analytics` | Human decision D8; validated name grammar (lines 217 to 238) |
| `dynamodb_pitr_tables` | `run_ledger`, `evidence_bundle`, `artifact_registry` | The three audit tables (line 244) |
| `dynamodb_max_read_request_units`, `dynamodb_max_write_request_units` | `100`, `100` per table | Lowered from 1000 (C5-4); runaway about USD 2.43 per hour for all nine tables, UNVERIFIED (lines 247 to 262) |
| `enable_neptune` | `false` | Human decision 6; minimum capacity bills every hour (line 271) |
| `neptune_deletion_protection`, `neptune_skip_final_snapshot` | `true`, `false` | Neptune's own switches (D3); the off procedure is in the Terraform README, "Neptune" (lines 274 to 296) |
| `neptune_min_capacity_ncu`, `neptune_max_capacity_ncu` | `1`, `2.5` | About USD 0.16 and 0.40 per hour, UNVERIFIED (lines 312 to 327) |
| `neptune_engine_version`, `neptune_parameter_group_family` | `1.4.5.0`, `neptune1.4` | UNVERIFIED; check before apply (lines 336 to 348) |
| `vector_dimension` | `256` | Voyage `voyage-4-lite`; 1024 is the `local-hash` and Phase 7 manifest value; a change replaces the indexes and deletes their vectors (lines 352 to 360) |
| `vector_distance_metric`, `vector_sse_type` | `cosine`, `aws:kms` | Phase 7 manifest; environment key with AES256 fallback (lines 362 to 374) |
| `enable_emr_mapreduce`, `enable_emr_spark` | `false`, `false` | About USD 0.75 per cluster-hour, UNVERIFIED; created only for a run window (lines 378 to 395) |
| `emr_mapreduce_release_label`, `emr_spark_release_label` | `emr-7.13.0`, `emr-spark-8.1.0` | The runtimes the job jars are built for; the spark label is UNVERIFIED against AWS (lines 397 to 416) |
| `emr_instance_type`, `emr_core_instance_count` | `m5.xlarge`, `1` | *Updated 2026-11-19 (READ `variables.tf`): the default is now 1, not 2 (Phase 15 human decision per the variable comment).* 1 primary + 1 core; hard maximum 4 core nodes; more needs human cost approval |
| `emr_managed_scaling_min`, `emr_managed_scaling_max` | `1`, `3` | Spark cluster only. A managed-scaling policy is created only when max is greater than min. Max equal to min creates none (a FIXED window), because EMR rejected max equal to min. *Updated 2026-11-20:* the policy was accepted and attached in the scaled window of 2026-11-20 UTC (OBSERVED in `experiments/raw/exp-b-scaled/managed-scaling-policy.json`, per the results report), but the cluster never scaled out (one core node throughout), so scaling has not been shown to work here, and the cause is not established. *Updated 2026-11-21:* in the concurrent-jobs window (policy min 1, max 3, step concurrency 3, idle timeout 2400 s) the cluster went from 1 to 3 core nodes and back to 1 (OBSERVED per the results report, [section 19](emr-elasticity-attempt-2026-11.md)); one window, the cause is INFERRED only, and that managed scaling made the scale-in is INFERRED. The 2026-11-19 attempt that first created a policy was rejected (section 15 and [emr-elasticity-attempt-2026-11.md](emr-elasticity-attempt-2026-11.md) section 12.1) |
| `emr_idle_timeout_seconds` | `1800` | An IDLE cluster terminates itself after 30 minutes; a busy or hung one is not bounded by it (READ `variables.tf`). Per the orchestrator, the saved plans for windows 2 and 3 show 1800 (plan output and `terraform show`) and window 2 terminated "after 1800 idle seconds". The 600 s of the earlier failed launches (EMR record attempts 6 and 8) is relayed and unverified, and no default change appears in the repository history (see [the EMR record](emr-elasticity-attempt-2026-11.md) section 15) |
| `emr_interface_endpoint_services` | `["elasticmapreduce"]` | Bills about USD 0.02 per hour while an EMR enable variable is true, also after the cluster idled out, UNVERIFIED (lines 444 to 455) |
| `manage_ebs_encryption_by_default` | `false` | Account- and Region-wide; a destroy turns it OFF (D10) (lines 457 to 469) |
| `services_desired_count` | `0` | Phase 12 text: not reachable as built. Phase 15: reachable only when `services_ingress_cidrs` lists the operator /32 and the count is 1 (section 9.1); at 0 it costs nothing (lines 497 to 504) |
| `services_task_cpu`, `services_task_memory_mib`, `services_cpu_architecture` | `512`, `1024`, `ARM64` | 512 (0.5 vCPU) is chosen for JVM headroom, an assumption and not a measurement. It is NOT the smallest pairing: 256 also pairs with 1024 MiB (UNVERIFIED offline) and is cheaper. The compute module now validates the CPU and memory pair (round 4, C-1, C-2). ARM64 because the image is built on Apple silicon (`variables.tf` lines 511 to 533, READ 2026-11-13) |
| `services_container_command` | `[]` | Phase 12 text: no valid value until Phase 13; the container exits 2 without it (lines 527 to 533). Phase 15: the environment root builds the command from `services_export_dir`, `services_spark_run_id` and `services_uri_prefix_from`; while the last is empty the command is not built and a plan with count above 0 is refused (`variables.tf`, Observed 2026-11-18) |
| `pipeline_step_timeout_seconds`, `pipeline_execution_timeout_seconds` | `7200`, `14400` | 2 h per step, 4 h per execution (lines 537 to 549) |
| `log_retention_days` | `30` | Course timeline plus grading (lines 553 to 565) |
| `emr_max_busy_hours` | `5` | Busy-too-long alarm threshold (C5-3) (lines 574 to 579) |

## 5. The `course` environment and the persistent variant

**`course` (authored, not created).** One bounded, ephemeral environment (human decision 3). Everything that bills by the hour is off by default: Neptune, both EMR clusters, the EMR interface endpoint, and the services task (desired count 0). What remains when everything is off is the standing cost in section 7. State is local and git-ignored, and it is the ONLY record of the billable resources: if it is lost, the resources are orphaned and `cleanup.sh` refuses to run. The human backs up the state file outside the repository after every apply; agents never read or copy state. `name_suffix` and `environment` are sticky: a changed value would replace every bucket and leave the live buckets unprotected, so `plan.sh` and `cleanup.sh` refuse a mismatch with the applied values (Terraform README lines 92 to 111). Remote state is a design only, not created (README lines 113 to 118).

**Persistent variant (documented, NOT created).** Quoted in substance from Terraform README lines 593 to 609. It would be a second root `environments/persistent` with MODULE COPIES, because `prevent_destroy` must be a literal in each resource's lifecycle block. Differences: `Lifecycle = "persistent"` tag; KMS deletion window and secret recovery window 30 days; `prevent_destroy = true` on the KMS key, the secrets, every bucket and table, the Neptune cluster, the vector bucket and the five indexes, and the ECR repository; no `cleanup_mode` variable; deletion protection on Neptune and DynamoDB; PITR on every table; Neptune backups 7 days; noncurrent object versions kept 90 days; log retention 90 days; remote state required before the first apply; EMR clusters and the services desired count still off by default. No file for this variant exists in the repository.

## 6. The six operational scripts

All six are under [`scripts/`](../scripts/), owned by infra-engineer (S14), mode 755 (AUTHOR, `ls -l scripts`). Each header says `AUTHORED, NOT REGISTERED` or `AUTHORED, NOT APPROVED`, because the registry in [`docs/agents.md`](agents.md) section 8 is EMPTY. Running any of them would also hit the ask list for `./scripts/` (STATE.md step 0.2). In Phase 12 none of them was run by anyone. *Phase 13:* the orchestrator ran `smoke-test.sh --local` four times after the human approved it. The first two runs failed with exit 5 (P13LOG `smoke-local.log` line 25, `smoke-local-2.log` line 27). The third passed (`smoke-local-3.log` line 49; [Phase 13 STATE.md](agent-runs/phase-13/STATE.md), "Local smoke run" sections). The fourth, after repair round 1, also passed (`smoke-local-4.log` line 49; STATE.md row "post-round-2 reruns"). No other script among these six, and no cloud mode, has been run. Everything in this table is READ from the script headers (lines 1 to about 120 of each). Behaviour is REVIEWED BY READING (reports 10, 17, 19, 21), not observed.

| Script | What it does | Arguments | Refusals and exit codes |
|---|---|---|---|
| [`plan.sh`](../scripts/plan.sh) | Produces a saved, reviewable plan under `target/terraform-plans`, prints it in full (account IDs masked), classifies it, writes `<plan>.meta` and prints the plan sha256 for the human. NEVER applies (header lines 1 to 19) | none; or `--approve-neptune-teardown <neptune cluster identifier>`; or `--approve-vector-rebuild <vector bucket name>` | Refuses a dirty tree; a stateful delete or replacement without the matching approval; a Neptune delete while deletion protection is on; a `name_suffix` or `environment` different from the applied values; no `allowed_account_ids`; a stray var file in the root. A refused plan gets no `.meta`. Exit 0 saved, 1 unexpected failure, 2 refused, 3 plan failed (lines 20 to 74) |
| [`deploy.sh`](../scripts/deploy.sh) | `--stage infra`: checks the approval and plan safety, then PRINTS the human's apply command and exits 0. `--stage release`: builds and pushes the services image tagged with the full Git SHA, points the ECS service at the Terraform-registered task definition revision, waits, verifies, records. Never runs apply or destroy (lines 1 to 30) | `--stage infra\|release --plan-file <path> --i-am-the-human-architect-and-approve-plan <sha256>` (or `SC_OPS_APPROVE_PLAN_SHA256`); `[--skip-build]` for release | Refuses without an exact sha256 match, a plan not made by `plan.sh` for HEAD, or a stateful change without the approval recorded in `.meta`. `--skip-build` is refused until the Dockerfile carries an `org.opencontainers.image.revision` label (S6-03). Exit 0, 1, 2, 4 revision mismatch (lines 32 to 78) |
| [`rollback.sh`](../scripts/rollback.sh) | Points the ECS service back to the image of a recorded previous release SHA. Rolls back the IMAGE only, by registering a copy of the current revision; that revision is not in Terraform state. No plan, apply or data operation (lines 1 to 24) | `--previous-sha <40-hex>` and `--i-am-the-human-architect-and-approve-rollback <the same SHA>` (or `SC_OPS_APPROVE_ROLLBACK_SHA`) | Refuses if the two values differ. Exit 0, 1, 2, 4 (lines 26 to 44). Under the optional deployment role it may need `ecs:TagResource`; round 4 (A3-3) grants it, conditionally (section 13; whether ECS needs it is UNVERIFIED) |
| [`smoke-test.sh`](../scripts/smoke-test.sh) | Two modes since Phase 13 (the opening summary of the header, READ 2026-11-13). **Cloud mode (default):** READ-ONLY checks (describe and list calls, `sts get-caller-identity`, `terraform output`) that the deployed resources exist and the services revision is the expected SHA. Its HTTP check still always prints SKIP, because the service is not reachable as built (the header's cloud-mode paragraph "NO HTTP check in cloud mode"). Cloud mode has never run. ***Phase 13* `--local`:** starts the services container from the local image over the bounded Phase 8 fixture export, mounted at `/fixture` with `--uri-prefix-map`, and runs 11 HTTP checks. Those are container start, `/healthz`, `/readyz`, a bounded query (status, outcome ANSWERED, claims, evidence link), an evidence fetch, an idempotent replay, and two error paths (401, 404). It then stops and removes that one container, and it makes no AWS contact (the header's local-mode block and its "Container recipe" block). OBSERVED passing twice, by the orchestrator, each with "SCHOLARCHAIN RESULT smoke-test.sh OK exit=0 mode=local failed_checks=0 passed_checks=11": P13LOG `smoke-local-3.log` line 49 (before repair round 1) and `smoke-local-4.log` line 49, `EXIT=0` at line 50 (after repair round 1). Both runs used a dirty tree and are not release evidence (note below the table) | Cloud: `--expect-sha <40-hex>` (default HEAD). Local: `--local`, optional `--researcher-name <name>` (default "Mustafa Bilgic 0001"), optional `--expect-sha` checked against the image revision label (the header's "Arguments" block) | Exit 0 every check passed, 1, 2 refused, 5 one or more checks failed (Phase 12 header). *Phase 13:* the header's "Exit codes" block (READ 2026-11-13, repair round 3) lists exit 0, 1, 2 refused, 3 local prerequisite missing (Docker daemon not reachable, local image absent, fixture export or configuration file absent, fixture manifests that point outside the export) and 5 one or more checks failed. infra-engineer changed this script in repair round 1 (T1-m4, T1-i2, T3-F8; [report 14](agent-runs/phase-13/reports/14-infra-engineer-repair1.md), AGENT-REPORTED). The first three local runs came before that change. The fourth (`smoke-local-4.log`, 2026-11-13 21:34Z) ran the post-round-1 script and passed. infra-engineer is changing this script's header again in repair round 3, and that version has not been run |
| [`run-bounded-pipeline.sh`](../scripts/run-bounded-pipeline.sh) | Starts ONE bounded Step Functions execution on an already-enabled EMR cluster, waits with a timeout, writes a provenance record under `target/pipeline-runs/`. Builds and uploads the job jar for HEAD if absent. Never creates, resizes or terminates a cluster (lines 1 to 70) | `--phase hadoop\|spark`, `--pipeline-spec <file>`, `--dataset-id`, `--dataset-version`, `--sample-size <1..100000>`, `--i-acknowledge-the-usd-25-budget`; optional `--run-id`, `--timeout-seconds` (max 14400) (lines 72 to 81) | Refuses a cluster that is not enabled, above the core baseline (default 2, hard ceiling 4), with a task group or a different instance type; more than 12 Hadoop stages; any URI outside this environment's four buckets; a jar head-object error other than 404. `--sample-size` is DECLARED and recorded but NOT passed to the execution, so it is NOT an enforced bound (S6-14). On timeout it does not stop the execution. Exit 0, 1, 2, 6 other final status, 7 wait timed out (lines 10 to 33, 94 to 96) |
| [`cleanup.sh`](../scripts/cleanup.sh) | Prepares the two-step cleanup: `--step 1` plans with `cleanup_mode=true` (only safeguard UPDATES allowed); `--step 2` plans the destroy and lists every resource it deletes. It PRINTS the human's command and never runs apply or destroy, and makes no direct AWS deletion call (lines 1 to 31) | `--step 1\|2 --i-am-the-human-architect-and-approve-cleanup <environment name>` (or `SC_OPS_APPROVE_CLEANUP`) | Refuses any environment other than `course`, any Terraform root other than this repository's `environments/course`, and a stray var file. Exit 0, 1, 2, 3 plan failed (lines 33 to 60) |

*Phase 13 note on the local smoke runs.* Both passing runs used an image built from a dirty tree, labelled `29f010ac17b853f7e6630aa2670913b9d665236d-dirty` (P13LOG `smoke-local-3.log` line 11 and `smoke-local-4.log` line 11). It ran on the human's Mac with the local rule model and in-memory stores, with no AWS and no provider call. It is not deployable, not release evidence and not a cloud smoke test. The cloud half of the smoke gate stays OPEN (Phase 13 STATE.md, human decision 1). Recipe and limits are in [`docs/services.md`](services.md) section 14.

The approval flags prove that a value was typed, not who typed it. The real human gates are the ask list for `./scripts/` and the empty registry (Terraform README lines 621 to 622, S6-10). The `.meta` approval records are local files and are not signed; the plan sha256 is still checked (README lines 619 to 620).

## 7. Cost estimate

Every price below is UNVERIFIED (us-east-2 list prices as remembered by infra-engineer), and every figure is an ESTIMATE. The numbers are copied from the Terraform README cost table (lines 364 to 430). The reviewers recomputed the tables and found the totals consistent by reading (reports 16 and 17); that checks the arithmetic, not the prices.

Standing cost with everything optional off (README line 381): **about USD 5.1 per month; about USD 3.1 from 2026-11-12 to 2026-11-30 (18 days)**, continuing into December if the environment is kept for grading. The largest standing items are CloudWatch alarms (USD 2.40 per month for 24 alarm metrics, an overestimate because the free tier is not counted, C5-9), Secrets Manager (USD 1.20 per month, 3 records) and KMS (USD 1.00 per month).

Hourly items, only while enabled (README lines 382 to 390):

| Item | Estimate |
|---|---|
| EMR mapreduce cluster, 1 + 2 `m5.xlarge` | about USD 0.745 per hour while it exists |
| EMR spark cluster, same size | about USD 0.745 per hour while it exists |
| EMR interface endpoint, 2 AZs | USD 0.02 per hour while EITHER EMR enable variable is true, also after the clusters idled out |
| Neptune Serverless, 1 to 2.5 NCU | USD 0.16 to 0.40 per hour while enabled; it does NOT stop by itself |
| Fargate services task | USD 0.025 per hour per running task |
| DynamoDB at both on-demand ceilings | about USD 0.27 per hour per table, about USD 2.43 per hour for all nine |

Worst case of one bounded run, per cluster and per execution (README section "Worst case of one bounded run"). Only the EMR rows follow code bounds (execution and step timeouts, which themselves hold only if a Step Functions timeout cancels the EMR step, UNVERIFIED). **The Neptune hours (4 h) and the Fargate smoke task hours (4 h) are ASSUMED windows, not code bounds** (round 4, C-3): nothing stops Neptune or the smoke task, and a Neptune window left for 24 h at maximum capacity would cost about USD 9.6 instead of 1.65 (README, UNVERIFIED prices). The Hours column below is the README's; read those two rows as assumptions.

| Part | Hours | Cost |
|---|---|---|
| mapreduce cluster: 0.25 h start + hadoop execution at its 4 h timeout + 0.5 h idle | 4.75 | USD 3.54 |
| spark cluster: 0.25 h start + spark step at its 2 h timeout + 0.5 h idle | 2.75 | USD 2.05 |
| EMR interface endpoint while an enable variable is true (both windows, disabled promptly) | 7.5 | USD 0.15 |
| Neptune at its maximum for a 4 h load-and-query window (ASSUMED window), plus a month of its final snapshot | 4 | USD 1.65 |
| Fargate smoke task (ASSUMED 4 h window) | 4 | USD 0.10 |
| DynamoDB loads, about 2 million writes and 2 million reads | | USD 1.50 |
| S3 requests (about 100,000 PUT and 100,000 GET) and KMS requests | | USD 0.85 |
| S3 Vectors storage, PUT and queries | | USD 0.10 |
| Standing cost 2026-11-12 to 2026-11-30 | | USD 3.10 |
| **Total AWS worst case (estimate)** | | **about USD 13.0** |

**This "worst case" holds only if a Step Functions timeout cancels the running EMR step.** That is UNVERIFIED (README lines 397 to 399). If it does not, a hung step keeps the cluster busy and billing at about USD 0.75 per hour, about USD 18 per day, until a human acts. The busy-too-long alarm only notifies, after 5 hours, and by default it has no notification target (README lines 421 to 423, 228 to 236). The alarm also depends on EMR's `IsIdle` metric, which may not fire for a hung Hadoop step while `JobMain` uses the local runner (README lines 236 to 242, UNVERIFIED). The other largest risks (README lines 424 to 430): an EMR enable variable left true (endpoint about USD 0.48 per day, and the next apply recreates the cluster); Neptune left enabled (about USD 3.84 per day at the minimum); a DynamoDB loop at the ceilings.

The README says this leaves about USD 12.0 of the USD 25 ceiling for a rerun and for the Anthropic and Voyage charges (line 414). Those external charges are not estimated anywhere in the repository.

## 8. Budget caveat

- **USD 25 is the cumulative ceiling for the whole project, covering AWS, Anthropic and Voyage together. It is not an AWS-enforced cap** ([carried-constraints.md](agent-runs/phase-12/carried-constraints.md) section 1, the instructor's text as pasted by the human).
- The `foundation` budget is an AWS Budgets budget of USD 25 with alerts at USD 10, 15 and 20. **AWS Budgets only notifies. It does not stop spending, and billing data lags by hours** (Terraform README lines 84 to 86).
- **The AWS budget sees only AWS.** Anthropic and Voyage charges are outside it, so when the AWS budget reaches USD 20 the combined total may already be above USD 25 (README lines 85 to 90).
- The budget is ANNUALLY from 2026-11-01, so it behaves as a cumulative project total. Its forecast alert may fire early (README lines 86 to 89, C5-10, UNVERIFIED AWS behaviour).
- The final report must list AWS, Anthropic and Voyage charges separately and then the combined total ([carried-constraints.md](agent-runs/phase-12/carried-constraints.md) section 1).

## 9. Providers, models and Region

From the instructor approval that the human pasted on 2026-11-12, recorded in [STATE.md](agent-runs/phase-12/STATE.md) ("Instructor approval of non-AWS model APIs") and [carried-constraints.md](agent-runs/phase-12/carried-constraints.md) section 3. **This is the human's pasted input, not a verified source.** No agent checked the quotas, the model identifiers or the prices.

- Synthesis: Anthropic API, Claude Haiku 4.5. *(Phase 12 history, the human's pasted input. Observed in the container log of the 2026-11-18 run: `llm claude-haiku-5-5`, see [cloud-run-2026-11-18.md](cloud-run-2026-11-18.md).)*
- Embeddings: Voyage AI `voyage-4-lite`, 256 dimensions. The S3 Vectors default `vector_dimension = 256` matches it (section 4).
- Bedrock: behind a switch. The Terraform IAM for Bedrock is optional behind `enable_bedrock`, default `false` (variables.tf lines 122 to 134). The reason given: Bedrock quotas are 0 on the human's account (as pasted).
- Region: `us-east-2` (human decision after the provider message, [carried-constraints.md](agent-runs/phase-12/carried-constraints.md) section 5).
- Egress for the external providers: a public-subnet Fargate task with a public IP, no inbound rule, outbound HTTPS. The exposure trade-off is in the Terraform README lines 157 to 171.

*Phase 12 text:* no provider client exists in the repository yet, and the secret variable names `ANTHROPIC_API_KEY` and `VOYAGE_API_KEY` are ASSUMED until Phase 13 (README lines 277 to 280, IAM-6). *Phase 15 (2026-11-18):* the commit `8326c05` is titled "real-data local pipeline, hosted provider adapters, graph read templates" (Observed: `git log`), and the Terraform variable `services_providers` defaults to `hosted` with `services_anthropic_model` defaulting to `claude-haiku-5-5` (Observed: `variables.tf`). This section's "Claude Haiku 4.5" is the Phase 12 pasted text. The two model names differ. Observed in the container log of the 2026-11-18 run (reported by the orchestrator, [cloud-run-2026-11-18.md](cloud-run-2026-11-18.md)): `hosted providers active (llm claude-haiku-5-5, embedder voyage-4-lite.v1-d256)`. So the run used `claude-haiku-5-5`, and "Claude Haiku 4.5" above is Phase 12 history.


### 9.1 Cloud run of 2026-11-18 (Phase 15, route a)

Source for everything in this subsection: the orchestrator's session on 2026-11-18, reported from terminal output and passed to documentation-engineer in the S19 work order. A tracked, redacted evidence record, with its limits (outputs cut at fixed lengths, no `/readyz` or 401 check this cycle, answer correctness not checked against DBLP, teardown confirmed by apply output and `list-tasks` with no security-group listing saved), is [cloud-run-2026-11-18.md](cloud-run-2026-11-18.md). The author did not repeat any of it and has not seen the raw logs. Environment `course`, Region `us-east-2`, commit `222e17a`, ephemeral.

Observed (orchestrator):

- The service ran as one Fargate task (0.5 vCPU, 1 GiB, ARM64). It bound `0.0.0.0:8080` over plain HTTP. Ingress was opened for one operator /32 only. Afterwards the desired count was 0 again and the ingress rule was removed.
- `GET /healthz` returned 200. `POST /v1/query` in ASYNC mode returned 202. The result call returned 200 with state `SUCCEEDED` and outcome `ANSWERED`, with 3 VERIFIED claims. Each claim carried DBLP provenance (dataset `dblp`, version `2026-11-01`), evidence ids and a pipeline run id.
- `GET /v1/evidence/{id}` returned 200 with source URIs and a content hash. `GET /v1/explain/{queryId}` returned 200 with the plan (`plannerVersion rag-planner-v1.p1.1.0`) and a latency of 13.8 s.
- The question was "How many coauthors does Jiawei Han 0001 have?". The answer said 9 distinct coauthors in window `range-2015-2025`.
- An earlier curl timeout was caused by a proxy setting in the operator's shell. Use `curl --noproxy` for plain-HTTP calls to the task.

Not verified: the number 9 against DBLP ground truth. No planner or synthesis evaluation set exists. The elapsed Fargate hours were not recorded.

What the run serves (Observed in the work order, and consistent with `variables.tf` comments read on 2026-11-18): a baked export (a 10k stand-in, not the full DBLP load), one replica, in-memory job state, and no DynamoDB or Neptune reads.

Which statements of the older text remain true (checked against `variables.tf`, `outputs.tf` and the header of `modules/compute/main.tf`, read 2026-11-18, and `docs/services.md` section 17.1):

- No load balancer and no target group exist. Ingress exists only when `services_ingress_cidrs` lists the operator address; the default `[]` keeps the task closed, and the network module refuses `0.0.0.0/0` (comment in `variables.tf`).
- The bind serves plain HTTP. The bearer token travels in the clear. `/healthz` and `/readyz` need no token, and repeated `/readyz` calls can open a downstream circuit breaker ([services.md](services.md) section 17.1 item 4). Every other route needs the token.
- `main.tf` refuses a plan with count above 0, no ingress CIDR and no `services_ack_unreachable` (error text read in `main.tf` line 320 to 321).

What is stale: "NOT REACHABLE AS BUILT" in this file and in `infra/terraform/README.md` (line 326 and others), and the `reachable = false` literal in `infra/terraform/environments/course/outputs.tf`. The Terraform README and `outputs.tf` are infra-engineer's, so they are reported, not edited here.

EMR attempt of 2026-11-19 (updated end of day): the first six Terraform clusters never started a node. The launch failures were repaired one by one (cluster tag `for-use-with-amazon-emr-managed-policies = true`, security-group egress rules, Spark-only applications, no managed-scaling policy when max equals min). Two Spark windows then failed (the second with a driver `OutOfMemoryError` from huge SQL plan strings). After lineage cuts in `modules/spark` (commit `a6cc5fb`), the third window succeeded: cluster `j-04672041CTG0LNKRG4LZ`, step COMPLETED in about 37 minutes, 259 tables, equal to the local output after run-id normalisation (orchestrator-reported). Elasticity (scaled window, 50k) was NOT run. The earlier explanation (an Organizations policy blocks EMR) is retracted: it came from a simulation run without a Region context. Record, with its limits: [emr-elasticity-attempt-2026-11.md](emr-elasticity-attempt-2026-11.md). EMR resources and teardown: section 15.

Cost readings of 2026-11-18, human-read and unverified: AWS month to date USD 0.49 (partial, billing lags, no Fargate line yet), Anthropic USD 0.02 (console), Voyage reported free (not observed).

## 10. Human actions before the first apply

A checklist for the human architect. Items 1 to 5 are the Terraform README list (lines 56 to 80). The rest are gathered from the same README, [STATE.md](agent-runs/phase-12/STATE.md) and [repairs.md](agent-runs/phase-12/repairs.md). No agent can do any of them.

- [ ] 1. Confirm the S3 Vectors indexing principal `indexing.s3vectors.amazonaws.com`, whether `kms:Decrypt` alone is enough, and whether the vector bucket's `aws:PrincipalAccount` deny affects it, against AWS documentation (D11). Otherwise set `vector_sse_type = "AES256"`.
- [ ] 2. Before the first EMR enable: check the AWS-owned bucket list in `naming.tf` against the AWS page on EMR in private subnets, and add any missing bucket through `aws_owned_s3_read_arns_extra` with the source recorded (N3).
- [ ] 3. Before enabling EMR: run the read-only `aws ec2 get-ebs-encryption-by-default --region us-east-2`. If it is off, turn it on outside this environment, or set `manage_ebs_encryption_by_default = true` and accept that a destroy turns it OFF for the whole account and Region (D10).
- [ ] 4. Check the Neptune engine `1.4.5.0` and family `neptune1.4`, and the release label `emr-spark-8.1.0`, with the read-only describe and list calls named in the README.
- [ ] 5. Accept or reject the accepted residuals (section 12).
- [ ] 6. Security reviews (section 7 of [`docs/agents.md`](agents.md)): the A-R3 IAM change (the EMR instance role's `s3:GetObject` on the merged AWS-owned bucket list); the S3 Vectors indexing principal (D11); the states role `sqs:SendMessage`; the third secret record `services-query-token`; account-wide EBS default encryption, off by default ([STATE.md](agent-runs/phase-12/STATE.md), steps a2, a3, d round 2).
- [ ] 7. Decide the notification target of the EMR busy-too-long alarm: an SNS topic for `emr_busy_alarm_action_arns`, or accept a console-only alarm (C5-3).
- [ ] 8. Sign off R2-4 (the shared EMR bucket list includes the ECR layer bucket, which EMR does not need) or ask for a separate list.
- [ ] 9. Provide the plan-time values of section 3, with any variable file outside the repository.
- [ ] 10. Have the scripts registered: a constitutional diff by factory-engineer after human ratification ([`docs/agents.md`](agents.md) section 8). Until then the registry is EMPTY.
- [ ] 11. Review and sign the plan when one exists (Phase 14; the plan gate is OPEN, human decision 2), then run the apply yourself outside agent sessions.
- [ ] 12. After every apply: back up the state file outside the repository, named with the date and the plan sha256 (README lines 99 to 103).
- [ ] 13. After the apply and before raising `services_desired_count`: store the three secret values out of band (README lines 44 to 49, P4-F8).

## 11. Reproduce the offline checks

Only these commands are documented for replay. They need Terraform 1.17.x and shellcheck, and no AWS account. Every one was replayed by this author on 2026-11-12, and the outputs below are quoted exactly. Do NOT run a plan, an apply, a destroy or any script now: the apply path belongs to the human and is described in sections 6 and 10, not executed.

From `infra/terraform`:

```bash
terraform fmt -check -recursive
```

Observed: no output, exit code 0 (`FMT_EXIT=0`).

From `infra/terraform/environments/course`:

```bash
terraform init -backend=false
terraform validate
```

Observed (author ran `terraform init -backend=false -input=false -no-color` and `terraform validate -no-color`): `Reusing version 6.73.0 of hashicorp/aws from the dependency lock file`, `Using previously-installed hashicorp/aws v6.73.0`, `Terraform has been successfully initialized!` (exit 0), then `Success! The configuration is valid.` (exit 0). A fresh clone has no `.terraform/` directory, so its `init` downloads the provider instead; that path was not replayed.

From the repository root, for each of `plan`, `deploy`, `rollback`, `smoke-test`, `run-bounded-pipeline` and `cleanup`:

```bash
bash -n scripts/<name>.sh
shellcheck scripts/<name>.sh
```

Observed with shellcheck `version: 0.11.0`: `bash -n` and `shellcheck` printed nothing and exited 0 for all six scripts.

These checks show that the configuration and the scripts are well formed. They do not show that a plan would succeed or that a script behaves as its header says.

## 12. Known limits and open items

Open items for other owners (not infra-engineer's to change), from the Terraform README lines 683 to 690, [review-findings.md](agent-runs/phase-12/review-findings.md) section C and [STATE.md](agent-runs/phase-12/STATE.md):

- **Services bind (Phase 13, service-engineer).** Phase 12 text: `HttpServer.bind` refused every host except loopback, so no load balancer, target group or ingress rule was created, and the service is unreachable as built. *Phase 13:* the bind is still loopback by default, and `Main` now accepts `--bind-host <literal address> --allow-non-loopback-bind`, which the local container uses ([`docs/services.md`](services.md) section 4.4). This changes no Terraform: still no load balancer, target group or ingress rule, and `services_container_command` still defaults to `[]` (`environments/course/variables.tf`, the default of the `services_container_command` variable, whose comment says no valid value exists until Phase 13 decides how the export reaches the container, READ 2026-11-13; the `smoke-test.sh` header's cloud-mode paragraph "NO HTTP check in cloud mode" says the same). [`docs/services.md`](services.md) section 17.1 items 1, 2 and 4 still block any exposure beyond host loopback or a private network. The rest of this item is Phase 12 text. `Main` needs `--export-dir` and `--spark-run`, the image carries no export, and `services_container_command` is empty, so a started task exits 2 (Terraform README lines 285 to 291).
- **No cloud client composition in `services`.** `Main` wires only in-memory backends: a local object store, a local DynamoDB client and a local rule model (Terraform README, "Runtime compute", citing `Main.scala` 125 to 134; [`docs/services.md`](services.md) section 14; round 4, C-11). So the `SCHOLARCHAIN_STORAGE_*`, `SCHOLARCHAIN_DYNAMODB_*`, `SCHOLARCHAIN_S3_VECTORS_*` and Neptune variables that Terraform sets on the task are set but not consumed until Phase 13. The provider key variable names are ASSUMED.
- **`JobMain` is a local-runner entry point (hadoop-engineer, F4).** The state machine runs `scholarchain.hadoop.runtime.JobMain`, which uses the MapReduce LOCAL runner: a stage runs in one JVM on the primary node, and its overwrite guard does not see an existing `s3://` output directory (README lines 223 to 227).
- **Spark placeholder names that cannot be set (spark-engineer, F3 and F8).** `LoadNames.bucket` (`scholarchain-curated`) can never equal a Terraform bucket name, so a cloud curated load of a Spark export is refused (F3, a blocker for the bounded run). `LoadNames.dynamoTable` (`scholarchain-analytics`) differs from `scholarchain-course-analytics` (F8) (README lines 490 to 497).
- **Embedding baseline and dimension (rag-engineer and storage-engineer, F7 and P8-06).** Voyage is ASSUMED to be the baseline embedding label (human decision D9), so its vectors go to the base vector bucket; a non-baseline label writes to a bucket that is neither created nor granted. The cloud indexes use dimension 256; the Phase 7 manifest and `local-hash` use 1024, which the adapter reports as a mismatch (README lines 538 to 547).
- **SNS target for the busy alarm (C5-3).** No SNS topic exists; with no action the alarm only shows in the console (README lines 233 to 236).
- **Loader and embedding task definitions** do not exist yet (storage-engineer, rag-engineer, Phase 13) (README line 177).
- **Dockerfile revision label** (build-engineer, optional), needed before `deploy.sh --skip-build` is accepted (S6-03).
- **Script registry** (factory-engineer, after human ratification).

Accepted residuals awaiting human acceptance (Terraform README lines 611 to 636; [repairs.md](agent-runs/phase-12/repairs.md)):

- **D1 (IAM-1):** the optional deployment role can reach the runtime role's data access and the three injected secret values indirectly, by registering a task definition that uses the runtime and execution roles and updating the service.
- **R2-4:** one shared EMR bucket list feeds both the endpoint policy and the EMR instance role, and it includes the ECR layer bucket.
- **Unsigned `.meta` approvals:** local files, not signed; the plan sha256 is checked. Approval tokens prove file identity, not human identity (S6-10).
- D7: `deploy.sh` and `cleanup.sh` print the apply command text and never execute it.
- KMS root delegation (P8-12), the jar-check `s3:ListBucket` requirement and the jar upload race (R2-3).

Other recorded limits (Terraform README lines 638 to 682; report 21): no VPC flow logs (N9); public-IP tasks can open HTTPS to any host (exposure trade-off, README lines 162 to 171); no EMR security configuration (P4-F6); no Neptune TLS enforcement parameter (P4-F7); `.meta` and plan files are local; rollback revisions are outside state (S6-11); stdout and stderr may interleave out of order in a combined script log (S6-12); `compute.reachable = false` is a hard-coded literal (P8-17), and it still prints `false` after the 2026-11-18 run in which the service answered (section 9.1; the comment in `outputs.tf` says "accurate as built", which holds only for the default, closed configuration); info items R3-1, R3-2, R3-3 (optional fixes, not made). Bash 3.2 runtime behaviour of the scripts is UNVERIFIED by anyone but the repair agent.

## 13. Repair round 4 changes (2026-11-13)

Source: [report 27](agent-runs/phase-12/reports/27-infra-engineer-repair4.md) (AGENT-REPORTED), checked by this author by READING the named files. Nothing below was run, and no reviewer has re-read these changes yet. Every AWS behaviour is UNVERIFIED.

Security changes the human must review before any plan (report 27, MANUAL ACTION REQUIRED):

- **EMR instance role deny (A3-1).** [`roles_emr.tf`](../infra/terraform/modules/identity/roles_emr.tf) has a statement `DenyWriteToJarsAndEvidence` (Deny) for `s3:PutObject`, `s3:DeleteObject`, `s3:DeleteObjectVersion` and `s3:AbortMultipartUpload` on `<curated>/artifacts/*` and `<curated>/logs/v1/*`. Reads are not denied. *Updated 2026-11-19:* EMR cluster logs no longer go to the curated bucket's `logs/emr/`; they go to a separate log bucket (section 15). Risk stated in report 27: a pipeline spec that writes output under `artifacts/` or `logs/v1/` would be blocked. An existing jar is still trusted by its `gitsha` and `sha256` object metadata, not by its content (README, Limits, A3-1).
- **Deployment role `ecs:TagResource` (A3-3).** [`roles_deploy.tf`](../infra/terraform/modules/identity/roles_deploy.tf) grants `ecs:TagResource` on `task-definition/<prefix>-services:*`, only with condition `ecs:CreateAction = RegisterTaskDefinition`. Whether ECS needs it is UNVERIFIED. This replaces the earlier "likely needs `ecs:TagResource`, which is not granted" remark in section 6 for the `rollback.sh` row.
- **`budget_alert_emails` is sensitive (A3-4).** See section 3.
- **Classifier (B-04, B-05).** [`plan-classify.jq`](../scripts/lib/plan-classify.jq) now lists `aws_budgets_budget` and `aws_ebs_encryption_by_default` as stateful, so a delete or replacement of either is refused (jq lines 54, READ). A CloudWatch alarm deleted without being recreated prints `PROTECTION-REMOVED <address> actions=<a>` and is NOT refused, because alarms leave with their feature switch (agent's stated deviation; making alarms refuse is a one-line change). The SECURITY-CHANGE list also covers default security groups, routes, subnets, VPC endpoints, ECS task definitions and services, S3 ownership controls, EMR clusters and Neptune clusters. `COUNTS` adds `forget=<n>`. A category approval token also approves a replacement, not only a deletion (README, B-12). Agent-reported synthetic run: empty plan printed `COUNTS create=0 update=0 delete=0 replace=0 forget=0` and `REFUSE-COUNT 0`; this was not repeated by this author.

Other changes:

- **Fargate pair validation (C-2).** The compute module validates the CPU and memory pair. Agent-reported `terraform console`: 256/2048 true, 512/512 false, 1024/1024 false, 1024/2048 true. The default 512/1024 is not in that list and was not reported. Combinations that passed before, such as 1024/1024, now fail (report 27, RISKS). The pairs follow AWS sizing as the agent remembered it (UNVERIFIED offline).
- **Worst-case table (C-3).** The Neptune and Fargate hours are labelled ASSUMED (section 7).
- **Raw bucket versions (C-6).** Raw has no current-version expiration, but its noncurrent versions expire after 7 days like every bucket, so an overwritten or deleted raw snapshot is recoverable only for that window (`data-lake/main.tf` lines 199 to 208, READ).
- **Scripts (B-03, B-08, B-10, A3-2).** `plan.sh`, `deploy.sh`, `rollback.sh`, `smoke-test.sh` and `run-bounded-pipeline.sh` pin the Terraform root to this repository's `environments/course` with the `pwd -P` rule `cleanup.sh` already used; another root is refused (`plan.sh` lines 203 to 209, READ). All six compare the script's root with `git rev-parse --show-toplevel` and refuse (exit 2) on a difference. `plan.sh` and `cleanup.sh` refuse an `SC_OPS_PLAN_DIR` with `.` or `..` segments, and one inside the repository but not under `target/` (`plan.sh` lines 212 to 223, READ). `--plan-file`, `SC_OPS_PLAN_DIR` and `SC_OPS_TF_VAR_FILE` become absolute after argument parsing. All six set `AWS_PAGER=""` and mask a 12-digit account ID in SQS queue URLs (new rule, not observed on real plan output). `plan.sh` refuses a non-default Terraform workspace. `deploy.sh` refuses a build with an `SC_OPS_LOCAL_IMAGE` other than `scholarchain-services:local`, and records the literal `UNKNOWN` as the rollback target when no earlier release record exists (so `rollback.sh` then needs a human-supplied SHA).
- **`run-bounded-pipeline.sh` jar (B-07).** Exactly one jar match under `target/modules/<id>` is required, else exit 2; no modification-time test (README, Limits).
- **Services (C-11).** See section 12.

These script descriptions in section 6 (arguments and exit codes) were written before round 4 and are not rewritten here; where section 6 and the script headers differ, the headers win and the difference is a defect to report.

## 14. Phase 13 scripts

Written 2026-11-13 in Phase 13 repair round 2, against the UNCOMMITTED working tree on base commit `29f010a`. All files are under [`scripts/`](../scripts/) and owned by infra-engineer (S14). Every script and library header says `AUTHORED, NOT REGISTERED`, and the registry in [`docs/agents.md`](agents.md) section 8 is EMPTY. Purposes and exit codes are READ from the headers by this author. The changes behind them are AGENT-REPORTED in reports [03](agent-runs/phase-13/reports/03-infra-engineer-a3-scripts.md), [09](agent-runs/phase-13/reports/09-infra-engineer-a3d-fixture-mount.md) and [14](agent-runs/phase-13/reports/14-infra-engineer-repair1.md). [Report 16](agent-runs/phase-13/reports/16-build-engineer-repair1.md) changed the `build.sbt` revision label that `package.sh` checks. Modes (AUTHOR, `ls -l`): the ten scripts are 755. The three libraries and the harness are 644, so they are sourced or run with `bash`. The orchestrator observed that `./scripts/tests/run-script-tests.sh` exits 126, while `check.sh` calls it as `bash scripts/tests/run-script-tests.sh` (report 14, orchestrator observation).

*Repair round 3 (2026-11-13), read this first.* infra-engineer is changing `scripts/**` again in repair round 3 (brief [24-26](agent-runs/phase-13/briefs/24-26-repair-round-3.md) section 1: among others `archive-evidence.sh` revision checks and `INDEX.txt` lines, the `aws` tool check of the cloud scripts, and header text). This section does NOT describe those changes; the script headers win. Script line numbers that remain in sections 14.1, 14.3 and 14.4 were read in repair round 2 and may have moved. Where a citation had to stay correct through round 3, it names a header block instead of a line.

### 14.1 What each one is for

| File | Purpose (READ from its header) | Exit codes (READ) |
|---|---|---|
| `plan.sh`, `deploy.sh`, `rollback.sh`, `smoke-test.sh`, `run-bounded-pipeline.sh`, `cleanup.sh` | The six Phase 12 scripts (section 6), changed in Phase 13 steps a3, a3b and a3d and in repair round 1 | section 6, and the exit-code block of each script's header (for `smoke-test.sh`, the block headed "Exit codes") |
| [`check.sh`](../scripts/check.sh) | Every non-cloud validation gate in one command, with no AWS contact. Nine gates: preflight, constitution JSON, `bash -n`, shellcheck (blocking for `scripts/`, advisory for hooks), `terraform fmt`, `terraform init -backend=false -lockfile=readonly` and validate, tfsec (advisory), ONE `sbt --batch check`, and the script harness. It never writes the test marker (header lines 1 to 61) | 0 every blocking gate passed; 1 unexpected failure; 2 refused (missing tool, another sbt JVM, bad log directory, not this repository); 5 a blocking gate failed (lines 80 to 83) |
| [`package.sh`](../scripts/package.sh) | Builds the job jars and the services image locally with one `sbt --batch packageJobs dockerLocal`, and records checksums, the image ID and the revision tags. No push, no registry login, no AWS. A dirty tree is refused unless `--allow-dirty` is given. With it, the revision is `<sha>-dirty` and the record says `deployable=false` (lines 1 to 55) | 0; 1; 2 refused; 3 Docker daemon not reachable; 4 the image revision label is not the expected revision (lines 71 to 75) |
| [`run-experiment.sh`](../scripts/run-experiment.sh) | The manifest-driven experiment command. Dry mode (the default) checks M1 to M7 and writes a record under `target/experiment-runs/`. `--execute` evaluates gates G1 to G5 and is then refused in every case, because no paid execution path exists. `DRY_RUN_VALIDATED` means only that M1 to M7 passed (lines 1 to 79) | 0 dry run valid; 1; 2 refused, including every `--execute`; 5 manifest validation failed (lines 95 to 98) |
| [`archive-evidence.sh`](../scripts/archive-evidence.sh) | Copies the local evidence of one commit into a new `target/evidence/<revision>-<UTC>/` directory, writes `INDEX.txt` and `MANIFEST.sha256`, then runs the secret-shape pattern scan. It never archives saved plans, state or secret-class file names. Every `container.log` under `target/smoke-runs/` is listed NOT-GATHERED, by name and whatever its size (header lines 33 to 38; report 19 corrects the brief's "when large" on this point). A file above `SC_OPS_EVIDENCE_MAX_FILE_BYTES` (default 50 MiB) is listed SKIPPED-TOO-LARGE. "The scan is a pattern grep, not a proof that no secret is present" (lines 1 to 68) | 0 archived, no hit; 1; 2 refused; 6 a pattern hit; 7 the scan could not complete; 8 an evidence problem (CHECK-LOG-REVISION-MISMATCH, CHECK-FAILED, CHECK-SUMMARY-UNREADABLE or LIST-ERROR; archive kept, marked EVIDENCE-PROBLEM; new in repair round 3). Source: the header block "Exit codes" |
| [`lib/aws-bounds.sh`](../scripts/lib/aws-bounds.sh) | The one shared timeout and retry preamble, sourced by every cloud-touching script (section 14.3) | none: sourced, never executed |
| [`lib/secret-scan.sh`](../scripts/lib/secret-scan.sh) | The secret-shape pattern scan that `archive-evidence.sh` uses. It reports file, line and pattern name, never the matched text. The Voyage key shape is "ASSUMED from memory, UNVERIFIED" (header lines 1 to 45) | none: sourced |
| [`lib/experiment-manifest.sh`](../scripts/lib/experiment-manifest.sh) | The input-pairing reader, the input status rules and the gate G3 decision of `run-experiment.sh`. "This is a line-based awk reader for two-space-indented block YAML with scalar values, not a general YAML parser" (header lines 1 to 45) | none: sourced |
| [`tests/run-script-tests.sh`](../scripts/tests/run-script-tests.sh) | Offline harness for the three libraries: A the secret scan, B the manifest reader and G3, C the `aws()` wrapper against a FAKE `aws` executable. No cloud, no sbt, no Docker, no network. It writes only under `target/script-tests/` (lines 1 to 28) | 0 no test failed; 1 a test failed; 2 refused (lines 27 to 28) |

### 14.2 What has been run, and what has not

| Script | Runs | Evidence |
|---|---|---|
| `package.sh --allow-dirty` | 4 runs, all `exit=0`, OBSERVED by the orchestrator | One log file, `package.log`, overwritten by each run. It now holds only the FOURTH run, made after repair round 1 (STATE.md row "post-round-2 reruns"; the image was created 2026-11-13T21:21:28Z per that row): P13LOG `package.log` line 84 "SCHOLARCHAIN RESULT package.sh OK exit=0 revision=29f010ac17b853f7e6630aa2670913b9d665236d-dirty deployable=false", line 85 `EXIT=0`. The three earlier runs, all before the repair round 1 edits to `package.sh` and `build.sbt`, are recorded only in [Phase 13 STATE.md](agent-runs/phase-13/STATE.md) (sections "package.sh run", "Local smoke rerun after a1c and a3d" and "Local smoke run PASSED after a2b"); their log lines no longer exist. Every run used a dirty tree. AUTHOR, `stat` (local time, UTC-6): `package.log` modified 15:21, after `scripts/package.sh` (14:49) and `build.sbt` (14:35), so the fourth run used the post-round-1 script and build. The same log shows the hardened revision label in a real `dockerLocal`: line 31 "[warn] dockerLocal: the work tree has uncommitted or untracked changes; ..." and line 69 "... org.opencontainers.image.revision=29f010ac17b853f7e6630aa2670913b9d665236d-dirty (local only, not pushed)" |
| `smoke-test.sh --local` | 4 runs, OBSERVED by the orchestrator: exit 5, 5, 0, 0 | P13LOG `smoke-local.log` line 25 and `smoke-local-2.log` line 27 "SCHOLARCHAIN RESULT smoke-test.sh FAIL exit=5 mode=local failed_checks=1 passed_checks=1"; `smoke-local-3.log` line 49 "SCHOLARCHAIN RESULT smoke-test.sh OK exit=0 mode=local failed_checks=0 passed_checks=11", line 50 `EXIT=0`. The first three runs came before repair round 1 (section 6). The fourth, after repair round 1, with the image of the fourth `package.sh` run (image id `sha256:e9a3dc25...`, `package.log` line 77 and `smoke-local-4.log` line 10): `smoke-local-4.log` line 49 "SCHOLARCHAIN RESULT smoke-test.sh OK exit=0 mode=local failed_checks=0 passed_checks=11", line 50 `EXIT=0`; record directory `target/smoke-runs/local-20261113T213440Z-87771` (line 13). The repair round 3 version of the script has not been run |
| `run-experiment.sh` (dry mode) | Five manifests after step a5, OBSERVED by the orchestrator. Five again in repair round 2, by experiment-engineer, OBSERVED by the orchestrator | Step a5: P13LOG `a5-dryrun.log` lines 35, 67, 100, 133 and 170, each "SCHOLARCHAIN RESULT run-experiment.sh OK exit=0 mode=dry status=DRY_RUN_VALIDATED", with `dry-run EXIT=0` ([report 04](agent-runs/phase-13/reports/04-experiment-engineer-a5-manifests.md), orchestrator observation). That run came before repair round 1 changed the script. Repair round 2: this author read the five logs `r2-dryrun-exp-a.log`, `r2-dryrun-exp-d-cloud.log`, `r2-dryrun-exp-d-local.log`, `r2-dryrun-exp-f.log` and `r2-dryrun-scale-v1.log`. Each has a "SCHOLARCHAIN RESULT run-experiment.sh OK exit=0 mode=dry status=DRY_RUN_VALIDATED ... (manifest checks M1 to M7 only; not approval or completeness)" line and `EXIT=0` (lines 37 to 38, 33 to 34, 34 to 35, 34 to 35 and 38 to 39). The orchestrator recorded the same results, with G3 FAIL only for `scale-v1` ([report 19](agent-runs/phase-13/reports/19-experiment-engineer-repair2.md); STATE.md row "d r2: experiment-engineer"). No `--execute` run exists, and no manifest is approved |
| `tests/run-script-tests.sh` | 1 run, OBSERVED by the orchestrator, after repair round 1 | P13LOG `r1-orchestrator-harness.log` line 90 "SCRIPT-TESTS RESULT passed=72 failed=0 skipped=0" (SUPERSEDED: the harness now has 96 tests, `passed=96 failed=0 skipped=0` in `check-full.log` line 51, 2026-11-13), with `HARNESS_EXIT=0` recorded in report 14. infra-engineer reported the same count from its own run (`target/phase13-logs/r1-infra/script-tests.log`, AGENT-REPORTED) |
| `check.sh` | NOT run by anyone | It is the phase's one full check, for test-engineer from a clean clone (Phase 13 human decision 7) |
| `archive-evidence.sh` | NOT run on real evidence. Executed by harness section D on synthetic source trees under the work directory (repair round 3; header of `run-script-tests.sh`). Its scan is also exercised by harness section A | Harness count OBSERVED: 96 tests passed, `check-full.log` line 51 (`SCRIPT-TESTS RESULT passed=96 failed=0 skipped=0`). Section D contents per the harness header, not re-read test by test |
| `plan.sh`, `deploy.sh`, `rollback.sh`, `cleanup.sh`, `run-bounded-pipeline.sh`, and the cloud mode of `smoke-test.sh` | NOT run by anyone | No AWS call has been made from any script. Only `bash -n` and shellcheck ran on them (section 11; report 14, orchestrator observation: `bash -n` OK on 14 shell files and shellcheck `EXIT=0`, log `target/phase13-logs/r1-orchestrator-verify.log`) |

### 14.3 Shared AWS bounds (`scripts/lib/aws-bounds.sh`)

READ from the file (lines 1 to 111). The file itself says "EVERY AWS BEHAVIOUR BELOW IS UNVERIFIED OFFLINE" (line 13). No call has been made to observe any of it.

- Sourced by `plan.sh`, `deploy.sh`, `rollback.sh`, `cleanup.sh`, `run-bounded-pipeline.sh` and `smoke-test.sh` (AUTHOR, `grep -n aws-bounds.sh` found a `SC_LIB_BOUNDS=` line in each), for the cloud-touching calls. `smoke-test.sh --local` makes no AWS call.
- Its `aws()` function adds `--cli-connect-timeout 10` and `--cli-read-timeout 30` to every call (lines 21 to 32, 76 to 77, 95 to 101).
- `AWS_MAX_ATTEMPTS` is 3 for read operations (`describe-*`, `list-*`, `get-*`, `head-*` and `wait`) and 1 for every other operation, so a mutating call such as `ecs register-task-definition`, `ecs update-service`, `stepfunctions start-execution` or `s3 cp` is never retried. `AWS_RETRY_MODE` is `standard` (lines 33 to 46, 84 to 93).
- The file's own estimate of the worst case is about 160 s for one read call and about 40 s for any other call (lines 47 to 49).
- The AWS CLI's own default is already 60 s for both the connect and the read timeout (lines 15 to 16, recalled from the CLI documentation, UNVERIFIED). Report 14 records this as a premise correction: calls were never unbounded per attempt. The change makes the bounds explicit and shorter, and it stops retries of mutating calls.
- Terraform: `plan -lock-timeout=0s`, and `AWS_MAX_ATTEMPTS=3` is exported for the provider. Whether the provider reads it is UNVERIFIED (lines 59 to 70).
- NOT bounded, as the file states (lines 51 to 57, 71 to 74): the `aws ecs wait services-stable` waiter as a whole, the total `s3 cp` transfer time, `docker login`, `push` and `build`, sbt, and the wall time of `terraform init` and of the plan refresh.

### 14.4 Image digest records (UNOBSERVED)

- `package.sh` writes `image_registry_digest=NONE (local image, not pushed)` into its record, because a local image has no registry digest until it is pushed (READ, `package.sh` lines 40 to 50 and 281). The fourth `package.sh` run (the only one still in `package.log`, section 14.2) prints that wording: line 78 reads "NOTE: a local image has no registry digest until it is pushed; this package record says image_registry_digest=NONE. deploy.sh writes the ECR digest as image_digest= into its release record under target/releases/ (UNOBSERVED: no deploy has run)." The earlier `package.log`, overwritten since, had an older wording ("...; deploy.sh records the ECR digest."), as the repair round 2 version of this section quoted it.
- `deploy.sh` step 7 reads the ECR digest with `ecr describe-images` and writes `image_digest=` and `image_digest_source=` into its release record under `target/releases/` (READ 2026-11-13: the release-record block of `deploy.sh` step 7, which prints the `image_digest=` and `image_digest_source=` lines; cited by block name because line numbers moved in repair round 3). `rollback.sh` step 5 does the same for its rollback record (READ 2026-11-13: the rollback-record block of `rollback.sh` step 5, same two lines). `archive-evidence.sh` lists those lines as IMAGE-DIGEST lines in `INDEX.txt` (READ 2026-11-13: header text "are also listed in INDEX.txt as IMAGE-DIGEST lines", and the releases/ gather block that calls `sc_index IMAGE-DIGEST`).
- All of this is UNOBSERVED. No push, `describe-images` call, deploy or rollback has run, so no image digest has ever been recorded.

## 15. EMR log bucket, EMR flags and teardown (updated 2026-11-19, Phase 15)

Source: the Terraform files below, READ by the author on 2026-11-19 at HEAD `a6cc5fb`, and the orchestrator's report of the EMR windows ([emr-elasticity-attempt-2026-11.md](emr-elasticity-attempt-2026-11.md)). The author ran no Terraform or cloud command.

### 15.1 The separate EMR log bucket

Defined in [`infra/terraform/modules/data-lake/emr_logs.tf`](../infra/terraform/modules/data-lake/emr_logs.tf) (commits `9922cab` and `b12d8bd`). The name is `<name_prefix>-emrlogs-<name_suffix>` (`naming.tf` line 38), which the orchestrator reports as `scholarchain-course-emrlogs-<suffix>`.

| Property | Value (READ) |
|---|---|
| Purpose | EMR cluster logs only. The file header says EMR step logs never reached the curated bucket under `logs/emr/` (0 objects for every cluster). The cause is NOT proven (the file says the pusher's encryption header is unobserved). Moving to this bucket fixed the symptom: step, container and node logs are OBSERVED present under `emr/spark/<cluster id>/` (`steps/`, `containers/`, `node/`) for the second and third clusters, with the window 3 driver stderr about 2.18 MB compressed (orchestrator-observed). The original cause stays unproven |
| Encryption | SSE-S3 (`AES256`) by default. No encryption-header deny, so a header-less put, AES256 and `aws:kms` all succeed. This is a deliberate departure from the four KMS buckets, with the tfsec customer-key rule ignored on this resource |
| Policy | Deny every request over plain HTTP (`DenyInsecureTransport`); allow `logging.s3.amazonaws.com` to `PutObject` on `_s3-access/*`, conditioned on this account and this bucket as source |
| Public access | All four public-access blocks on; ownership `BucketOwnerEnforced` |
| Lifecycle | Objects expire after `emr_log_bucket_expiration_days`, default 14, with no prefix filter (so `_s3-access/` is covered); incomplete multipart uploads aborted. Versioning is never enabled |
| Server access logging | The bucket logs to itself under the prefix `_s3-access/`, added to diagnose the log push. Delivery is best effort and can be hours late. The file says to remove it once the push is diagnosed. It is STILL ENABLED (orchestrator, 2026-11-19). Self-logging into `_s3-access/` creates a trickle of extra objects that expire after 14 days. Removing it later is a Terraform change owned by infra-engineer and needs the human's plan and apply |
| Destroy | `force_destroy = var.force_destroy`, which the environment passes as `cleanup_mode` (`environments/course/main.tf`, the `data_lake` module block, `force_destroy = var.cleanup_mode`). A non-empty bucket cannot be removed unless the human sets `cleanup_mode`. Cluster `log_uri` is `s3://<bucket>/emr/<runtime>/` (`main.tf` line 214) |

Instance role ([`roles_emr.tf`](../infra/terraform/modules/identity/roles_emr.tf)): statement `ListEmrLogBucket` (`s3:ListBucket`, `s3:GetBucketLocation` on the bucket) and `WriteEmrLogs` (`s3:PutObject`, `s3:AbortMultipartUpload` on `<bucket>/*`: write only, no read, no delete). The comment says that only the instance role is granted because the log pusher is believed to run on the nodes, which is inferred and UNVERIFIED. The existing deny on `artifacts/*` and `logs/v1/*` of the curated bucket is unchanged.

Where to read logs after a run: `s3://<emr log bucket>/emr/spark/<cluster id>/...` (the `<runtime>` segment is `spark` or `mapreduce`, from the `log_uri` template; the deeper layout is EMR's own and was not inspected by the author). Logs expire after 14 days. Copy what is needed as evidence before then.

### 15.2 EMR flags

- `enable_emr_mapreduce` and `enable_emr_spark` default to `false`. They stay false except in an approved run window (section 4, and the `course` environment conditions in [`docs/agents.md`](agents.md) section 8, which this file does not restate).
- Idle timeout: `emr_idle_timeout_seconds`, default 1800 in `variables.tf`. See the section 4 row: 1800 on windows 2 and 3 (relayed), 600 s on earlier failed launches (relayed, unverified).
- The cluster carries the user tag `for-use-with-amazon-emr-managed-policies = true`. It is required by the v2 managed service policy. The tag is merged into the cluster tags in `modules/emr/main.tf`.
- Applications default to Spark only for `emr-spark-8.1.0`. The managed security groups have explicit egress rules. A managed-scaling policy exists only when `emr_managed_scaling_max` is greater than `emr_managed_scaling_min`.

### 15.3 Teardown order (observed by the orchestrator, relayed)

1. Delete the EMR-owned endpoint `emr-service-vpce` first (`aws ec2 delete-vpc-endpoints`). EMR creates it outside Terraform, and it holds the service-access security group. Left in place it blocked the group's removal for about 10 minutes. *Updated 2026-11-21:* in the concurrent-jobs window the human again deleted `emr-service-vpce` by hand before the teardown plan (0 add, 1 change, 13 destroy), clean at 03:47Z (RELAYED, results report section 10).
2. Plan with `TF_VAR_enable_emr_spark=false` (and the mapreduce flag false if it was on). The human reviews the plan and applies it. Agents never apply.
3. Verify afterwards: no active EMR cluster, no interface endpoint, Spark disabled in the outputs.
4. The EMR log bucket persists after the cluster is gone and expires its objects after 14 days. Removing the bucket itself needs `cleanup_mode`, set by the human.

## Sources and how this file was produced

- Author: documentation-engineer (S19), 2026-11-12, at HEAD `d2a5f8c` with Phase 12 uncommitted. No implementation, Terraform, script, Scala or constitutional file was changed.
- Read: [`infra/terraform/README.md`](../infra/terraform/README.md); [`environments/course/variables.tf`](../infra/terraform/environments/course/variables.tf) and `main.tf`; the headers of the six scripts; [STATE.md](agent-runs/phase-12/STATE.md), [carried-constraints.md](agent-runs/phase-12/carried-constraints.md), [command-output.md](agent-runs/phase-12/command-output.md), [repairs.md](agent-runs/phase-12/repairs.md), [review-findings.md](agent-runs/phase-12/review-findings.md); reviewer reports [12](agent-runs/phase-12/reports/12-code-reviewer-pass8-doc-claims.md), [19](agent-runs/phase-12/reports/19-code-reviewer-rereview2.md) and [21](agent-runs/phase-12/reports/21-code-reviewer-rereview3.md) in part.
- Observed by the author: `terraform version`, `terraform fmt -check -recursive`, `terraform init -backend=false`, `terraform validate`, `bash -n` and `shellcheck` on the six scripts, `ls -l scripts scripts/lib`, `git rev-parse --short HEAD`, `git status --short`, and a `test -e` check of every relative link in this file.
- Not run by the author: any plan, apply, destroy, script, AWS call, tfsec or sbt.
- Phase 13 repair round 1 (2026-11-13): the author changed the status line, section 6 (intro, `smoke-test.sh` row, local-run note) and the section 12 services-bind item. Read for this: the `scripts/smoke-test.sh` header (lines 1 to 110), `environments/course/variables.tf` lines 535 to 541, P13LOG `smoke-local.log`, `smoke-local-2.log` and `smoke-local-3.log`, and [Phase 13 STATE.md](agent-runs/phase-13/STATE.md). Run: `git log`, `git status --short`, `git check-ignore`, `grep` and a `test -e` link loop. Not run: any script, Docker, sbt, Terraform or AWS command.
- Phase 13 repair round 2 (2026-11-13): the author changed the status line, section 0 item 2, the `smoke-test.sh` exit-code cell in section 6, and added section 14. Read for this: the headers of `check.sh`, `package.sh`, `run-experiment.sh`, `archive-evidence.sh`, `scripts/lib/aws-bounds.sh` (whole file), `secret-scan.sh`, `experiment-manifest.sh` and `scripts/tests/run-script-tests.sh`, the exit-code lines of the six Phase 12 scripts, the image-digest lines of `deploy.sh`, `rollback.sh`, `package.sh` and `archive-evidence.sh`, Phase 13 reports 03, 04, 09, 14, 16 and 19, [Phase 13 STATE.md](agent-runs/phase-13/STATE.md), and P13LOG `package.log`, `smoke-local*.log`, `a5-dryrun.log`, `r2-dryrun-*.log` and `r1-orchestrator-harness.log`. Run: `ls -l`, `stat`, `date`, `grep`, `head` and a `test -e` link loop. Not run: any script, Docker, sbt, Terraform or AWS command.
- Phase 13 repair round 3 (2026-11-13): the author changed the status line, the section 6 intro, `smoke-test.sh` row and local-run note, the section 12 services-bind item, a note at the start of section 14, the 14.1 exit-code cell for the six Phase 12 scripts, the 14.2 `package.sh` and `smoke-test.sh` rows and the first 14.4 item. Read for this: P13LOG `package.log` and `smoke-local-4.log`, the `scripts/smoke-test.sh` header (lines 1 to 167 as of the read), [Phase 13 STATE.md](agent-runs/phase-13/STATE.md) (row "post-round-2 reruns" and the run sections) and reviewer reports [21](agent-runs/phase-13/reports/21-code-reviewer-rereview-theme1-scripts.md), [22](agent-runs/phase-13/reports/22-code-reviewer-rereview-theme2-services-build.md) and [23](agent-runs/phase-13/reports/23-code-reviewer-rereview-theme3-experiments-claims.md). Run: `ls -l`, `stat`, `wc -l`, `grep` and a `test -e` link loop. Not run: any script, Docker, sbt, Terraform or AWS command.
