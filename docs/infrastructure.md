# Infrastructure guide (Phase 12, stage S14 output, documented in S19)

Status: DRAFT, first dated 2026-11-12, updated 2026-11-13 for repair round 4 (brief 29), branch `main`, HEAD `d2a5f8c`. The Phase 12 work is UNCOMMITTED: `git status --short` printed, on 2026-11-13 (AUTHOR), ` M .gitignore`, ` M README.md`, ` M docs/agent-runs/provenance-ledger.md`, ` M docs/agent-runs/tool-versions.md`, `?? docs/agent-runs/phase-12/`, `?? docs/infrastructure.md`, `?? infra/`, `?? scripts/`. This file describes the working tree, not a commit. Re-date it when Phase 12 is committed.

Round 4 note (2026-11-13): [`infra/terraform/README.md`](../infra/terraform/README.md) grew in round 4 (762 lines), so the "README lines N to M" citations in this file refer to the pre-round-4 README and may now point at different text. Cite by section name, not by number. Round 4 changes are from [report 27](agent-runs/phase-12/reports/27-infra-engineer-repair4.md) (AGENT-REPORTED) and were read by this author in the README, `variables.tf`, `course.example.tfvars` and the scripts. No agent has re-reviewed them yet (report 27, NEXT GATE). See section 13.

Author: documentation-engineer (S19, Phase 12 step f, brief [22](agent-runs/phase-12/briefs/22-documentation-engineer-infrastructure.md)). The authoritative description of the Terraform, its cost table and its accepted residuals is [`infra/terraform/README.md`](../infra/terraform/README.md), owned by infra-engineer. This guide points to it and does not replace it. Where the two differ, the Terraform README wins, and the difference is a documentation defect to report.

## 0. Read this first

1. **Nothing has been created in AWS.** No `terraform plan` exists, no apply ran, no AWS resource was created, and no script was run against an account. The human chose offline authoring, so the plan gate stays OPEN and moves to the start of Phase 14 ([STATE.md](agent-runs/phase-12/STATE.md), human decision 2; [Terraform README](../infra/terraform/README.md) lines 5 to 7).
2. **The six scripts are AUTHORED and NOT REGISTERED.** The approved-script registry is still EMPTY ([`docs/agents.md`](agents.md) section 8). No agent may run them until a constitutional diff registers them after human ratification.
3. **No script runs Terraform apply or destroy.** `deploy.sh` and `cleanup.sh` print the human's command text and stop. The human runs apply outside agent sessions ([`docs/agents.md`](agents.md) section 7; Terraform README lines 617 to 618, residual D7).
4. **The services task is not reachable as built, and a started task exits 2** (Terraform README lines 285 to 291). See section 9.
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
| `emr` | Batch compute, off by default | One ephemeral EMR cluster, instantiated twice: `mapreduce` on `emr-7.13.0` and `spark` on `emr-spark-8.1.0`; private app subnet; fixed small capacity; auto-termination; logs to `logs/emr/` | VPC, first app subnet and `batch` group from `network`; EMR service role and instance profile from `identity`; curated bucket for logs (main.tf 184 to 212) |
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
| `emr_instance_type`, `emr_core_instance_count` | `m5.xlarge`, `2` | 1 primary + 2 core; hard maximum 4 core nodes; more needs human cost approval (lines 418 to 433) |
| `emr_idle_timeout_seconds` | `1800` | An IDLE cluster terminates itself after 30 minutes; a busy or hung one is not bounded by it (lines 435 to 442) |
| `emr_interface_endpoint_services` | `["elasticmapreduce"]` | Bills about USD 0.02 per hour while an EMR enable variable is true, also after the cluster idled out, UNVERIFIED (lines 444 to 455) |
| `manage_ebs_encryption_by_default` | `false` | Account- and Region-wide; a destroy turns it OFF (D10) (lines 457 to 469) |
| `services_desired_count` | `0` | Not reachable as built; a running task only costs money (lines 497 to 504) |
| `services_task_cpu`, `services_task_memory_mib`, `services_cpu_architecture` | `512`, `1024`, `ARM64` | 512 (0.5 vCPU) is chosen for JVM headroom, an assumption and not a measurement. It is NOT the smallest pairing: 256 also pairs with 1024 MiB (UNVERIFIED offline) and is cheaper. The compute module now validates the CPU and memory pair (round 4, C-1, C-2). ARM64 because the image is built on Apple silicon (`variables.tf` lines 511 to 533, READ 2026-11-13) |
| `services_container_command` | `[]` | No valid value until Phase 13; the container exits 2 without it (lines 527 to 533) |
| `pipeline_step_timeout_seconds`, `pipeline_execution_timeout_seconds` | `7200`, `14400` | 2 h per step, 4 h per execution (lines 537 to 549) |
| `log_retention_days` | `30` | Course timeline plus grading (lines 553 to 565) |
| `emr_max_busy_hours` | `5` | Busy-too-long alarm threshold (C5-3) (lines 574 to 579) |

## 5. The `course` environment and the persistent variant

**`course` (authored, not created).** One bounded, ephemeral environment (human decision 3). Everything that bills by the hour is off by default: Neptune, both EMR clusters, the EMR interface endpoint, and the services task (desired count 0). What remains when everything is off is the standing cost in section 7. State is local and git-ignored, and it is the ONLY record of the billable resources: if it is lost, the resources are orphaned and `cleanup.sh` refuses to run. The human backs up the state file outside the repository after every apply; agents never read or copy state. `name_suffix` and `environment` are sticky: a changed value would replace every bucket and leave the live buckets unprotected, so `plan.sh` and `cleanup.sh` refuse a mismatch with the applied values (Terraform README lines 92 to 111). Remote state is a design only, not created (README lines 113 to 118).

**Persistent variant (documented, NOT created).** Quoted in substance from Terraform README lines 593 to 609. It would be a second root `environments/persistent` with MODULE COPIES, because `prevent_destroy` must be a literal in each resource's lifecycle block. Differences: `Lifecycle = "persistent"` tag; KMS deletion window and secret recovery window 30 days; `prevent_destroy = true` on the KMS key, the secrets, every bucket and table, the Neptune cluster, the vector bucket and the five indexes, and the ECR repository; no `cleanup_mode` variable; deletion protection on Neptune and DynamoDB; PITR on every table; Neptune backups 7 days; noncurrent object versions kept 90 days; log retention 90 days; remote state required before the first apply; EMR clusters and the services desired count still off by default. No file for this variant exists in the repository.

## 6. The six operational scripts

All six are under [`scripts/`](../scripts/), owned by infra-engineer (S14), mode 755 (AUTHOR, `ls -l scripts`). Each header says `AUTHORED, NOT REGISTERED` or `AUTHORED, NOT APPROVED`, because the registry in [`docs/agents.md`](agents.md) section 8 is EMPTY. Running any of them would also hit the ask list for `./scripts/` (STATE.md step 0.2). NONE of them has been run by anyone. Everything in this table is READ from the script headers (lines 1 to about 120 of each). Behaviour is REVIEWED BY READING (reports 10, 17, 19, 21), not observed.

| Script | What it does | Arguments | Refusals and exit codes |
|---|---|---|---|
| [`plan.sh`](../scripts/plan.sh) | Produces a saved, reviewable plan under `target/terraform-plans`, prints it in full (account IDs masked), classifies it, writes `<plan>.meta` and prints the plan sha256 for the human. NEVER applies (header lines 1 to 19) | none; or `--approve-neptune-teardown <neptune cluster identifier>`; or `--approve-vector-rebuild <vector bucket name>` | Refuses a dirty tree; a stateful delete or replacement without the matching approval; a Neptune delete while deletion protection is on; a `name_suffix` or `environment` different from the applied values; no `allowed_account_ids`; a stray var file in the root. A refused plan gets no `.meta`. Exit 0 saved, 1 unexpected failure, 2 refused, 3 plan failed (lines 20 to 74) |
| [`deploy.sh`](../scripts/deploy.sh) | `--stage infra`: checks the approval and plan safety, then PRINTS the human's apply command and exits 0. `--stage release`: builds and pushes the services image tagged with the full Git SHA, points the ECS service at the Terraform-registered task definition revision, waits, verifies, records. Never runs apply or destroy (lines 1 to 30) | `--stage infra\|release --plan-file <path> --i-am-the-human-architect-and-approve-plan <sha256>` (or `SC_OPS_APPROVE_PLAN_SHA256`); `[--skip-build]` for release | Refuses without an exact sha256 match, a plan not made by `plan.sh` for HEAD, or a stateful change without the approval recorded in `.meta`. `--skip-build` is refused until the Dockerfile carries an `org.opencontainers.image.revision` label (S6-03). Exit 0, 1, 2, 4 revision mismatch (lines 32 to 78) |
| [`rollback.sh`](../scripts/rollback.sh) | Points the ECS service back to the image of a recorded previous release SHA. Rolls back the IMAGE only, by registering a copy of the current revision; that revision is not in Terraform state. No plan, apply or data operation (lines 1 to 24) | `--previous-sha <40-hex>` and `--i-am-the-human-architect-and-approve-rollback <the same SHA>` (or `SC_OPS_APPROVE_ROLLBACK_SHA`) | Refuses if the two values differ. Exit 0, 1, 2, 4 (lines 26 to 44). Under the optional deployment role it may need `ecs:TagResource`; round 4 (A3-3) grants it, conditionally (section 13; whether ECS needs it is UNVERIFIED) |
| [`smoke-test.sh`](../scripts/smoke-test.sh) | READ-ONLY checks (describe and list calls, `sts get-caller-identity`, `terraform output`) that the deployed resources exist and the services revision is the expected SHA. The HTTP check always prints SKIP: the service is not reachable as built (lines 1 to 21) | `--expect-sha <40-hex>` (default HEAD) | Exit 0 every check passed, 1, 2 refused, 5 one or more checks failed (lines 23 to 38) |
| [`run-bounded-pipeline.sh`](../scripts/run-bounded-pipeline.sh) | Starts ONE bounded Step Functions execution on an already-enabled EMR cluster, waits with a timeout, writes a provenance record under `target/pipeline-runs/`. Builds and uploads the job jar for HEAD if absent. Never creates, resizes or terminates a cluster (lines 1 to 70) | `--phase hadoop\|spark`, `--pipeline-spec <file>`, `--dataset-id`, `--dataset-version`, `--sample-size <1..100000>`, `--i-acknowledge-the-usd-25-budget`; optional `--run-id`, `--timeout-seconds` (max 14400) (lines 72 to 81) | Refuses a cluster that is not enabled, above the core baseline (default 2, hard ceiling 4), with a task group or a different instance type; more than 12 Hadoop stages; any URI outside this environment's four buckets; a jar head-object error other than 404. `--sample-size` is DECLARED and recorded but NOT passed to the execution, so it is NOT an enforced bound (S6-14). On timeout it does not stop the execution. Exit 0, 1, 2, 6 other final status, 7 wait timed out (lines 10 to 33, 94 to 96) |
| [`cleanup.sh`](../scripts/cleanup.sh) | Prepares the two-step cleanup: `--step 1` plans with `cleanup_mode=true` (only safeguard UPDATES allowed); `--step 2` plans the destroy and lists every resource it deletes. It PRINTS the human's command and never runs apply or destroy, and makes no direct AWS deletion call (lines 1 to 31) | `--step 1\|2 --i-am-the-human-architect-and-approve-cleanup <environment name>` (or `SC_OPS_APPROVE_CLEANUP`) | Refuses any environment other than `course`, any Terraform root other than this repository's `environments/course`, and a stray var file. Exit 0, 1, 2, 3 plan failed (lines 33 to 60) |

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

- Synthesis: Anthropic API, Claude Haiku 4.5.
- Embeddings: Voyage AI `voyage-4-lite`, 256 dimensions. The S3 Vectors default `vector_dimension = 256` matches it (section 4).
- Bedrock: behind a switch. The Terraform IAM for Bedrock is optional behind `enable_bedrock`, default `false` (variables.tf lines 122 to 134). The reason given: Bedrock quotas are 0 on the human's account (as pasted).
- Region: `us-east-2` (human decision after the provider message, [carried-constraints.md](agent-runs/phase-12/carried-constraints.md) section 5).
- Egress for the external providers: a public-subnet Fargate task with a public IP, no inbound rule, outbound HTTPS. The exposure trade-off is in the Terraform README lines 157 to 171.

No provider client exists in the repository yet. The secret variable names `ANTHROPIC_API_KEY` and `VOYAGE_API_KEY` are ASSUMED until Phase 13 (README lines 277 to 280, IAM-6).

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

- **Services bind (Phase 13, service-engineer).** `HttpServer.bind` refuses every host except loopback ([`docs/services.md`](services.md) 4.4 and 17.1 item 1), so no load balancer, target group or ingress rule is created. The service is unreachable as built. `Main` needs `--export-dir` and `--spark-run`, the image carries no export, and `services_container_command` is empty, so a started task exits 2 (Terraform README lines 285 to 291).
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

Other recorded limits (Terraform README lines 638 to 682; report 21): no VPC flow logs (N9); public-IP tasks can open HTTPS to any host (exposure trade-off, README lines 162 to 171); no EMR security configuration (P4-F6); no Neptune TLS enforcement parameter (P4-F7); `.meta` and plan files are local; rollback revisions are outside state (S6-11); stdout and stderr may interleave out of order in a combined script log (S6-12); `compute.reachable = false` is a hard-coded literal (P8-17); info items R3-1, R3-2, R3-3 (optional fixes, not made). Bash 3.2 runtime behaviour of the scripts is UNVERIFIED by anyone but the repair agent.

## 13. Repair round 4 changes (2026-11-13)

Source: [report 27](agent-runs/phase-12/reports/27-infra-engineer-repair4.md) (AGENT-REPORTED), checked by this author by READING the named files. Nothing below was run, and no reviewer has re-read these changes yet. Every AWS behaviour is UNVERIFIED.

Security changes the human must review before any plan (report 27, MANUAL ACTION REQUIRED):

- **EMR instance role deny (A3-1).** [`roles_emr.tf`](../infra/terraform/modules/identity/roles_emr.tf) has a statement `DenyWriteToJarsAndEvidence` (Deny) for `s3:PutObject`, `s3:DeleteObject`, `s3:DeleteObjectVersion` and `s3:AbortMultipartUpload` on `<curated>/artifacts/*` and `<curated>/logs/v1/*`. Reads are not denied; `logs/emr/` stays writable. Risk stated in report 27: a pipeline spec that writes output under `artifacts/` or `logs/v1/` would be blocked. An existing jar is still trusted by its `gitsha` and `sha256` object metadata, not by its content (README, Limits, A3-1).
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

## Sources and how this file was produced

- Author: documentation-engineer (S19), 2026-11-12, at HEAD `d2a5f8c` with Phase 12 uncommitted. No implementation, Terraform, script, Scala or constitutional file was changed.
- Read: [`infra/terraform/README.md`](../infra/terraform/README.md); [`environments/course/variables.tf`](../infra/terraform/environments/course/variables.tf) and `main.tf`; the headers of the six scripts; [STATE.md](agent-runs/phase-12/STATE.md), [carried-constraints.md](agent-runs/phase-12/carried-constraints.md), [command-output.md](agent-runs/phase-12/command-output.md), [repairs.md](agent-runs/phase-12/repairs.md), [review-findings.md](agent-runs/phase-12/review-findings.md); reviewer reports [12](agent-runs/phase-12/reports/12-code-reviewer-pass8-doc-claims.md), [19](agent-runs/phase-12/reports/19-code-reviewer-rereview2.md) and [21](agent-runs/phase-12/reports/21-code-reviewer-rereview3.md) in part.
- Observed by the author: `terraform version`, `terraform fmt -check -recursive`, `terraform init -backend=false`, `terraform validate`, `bash -n` and `shellcheck` on the six scripts, `ls -l scripts scripts/lib`, `git rev-parse --short HEAD`, `git status --short`, and a `test -e` check of every relative link in this file.
- Not run by the author: any plan, apply, destroy, script, AWS call, tfsec or sbt.
