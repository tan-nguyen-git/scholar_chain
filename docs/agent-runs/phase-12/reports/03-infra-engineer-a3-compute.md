# Report 03: infra-engineer, step a3 (EMR, runtime compute, workflow, observability, cost and safety)

Source: verbatim model output of the infra-engineer subagent, assembled by the orchestrator. Handback number: 1. First line of the brief: "Phase 12 step a3 brief (infra-engineer)" (`briefs/03-infra-engineer-a3-compute.md`). Timestamp: not recorded. This is the agent's claim; the orchestrator's own observations are in `command-output.md`.

---

STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: Phase 12 step a3 (S14), from docs/agent-runs/phase-12/briefs/03-infra-engineer-a3-compute.md, base d2a5f8c. It covers spec modules 5 (EMR), 10 (runtime compute), 11 (workflow and messaging), 12 (observability) and 13 (cost and safety). Everything was written offline: no plan, no apply, no AWS call.

All four a3 modules are written and wired into the course environment. fmt and validate pass after the last edit. The tfsec scan of the whole tree did not run: tfsec 1.28.14 cannot parse the Terraform `check` block in naming.tf. It ran only on the modules directory and found issues (details under VALIDATION RESULTS). No hook block happened in this run.

FILES CREATED (under /Users/roserobot456/Projects/scholar_chain/infra/terraform/):
- modules/emr/{versions,variables,main,outputs}.tf
- modules/compute/{versions,variables,main,outputs}.tf
- modules/workflow/{versions,variables,main,outputs}.tf
- modules/observability/{versions,variables,main,outputs}.tf
- environments/course/course.example.tfvars (placeholders only; no secret, no account ID, no 12-digit number)
- Log: /Users/roserobot456/Projects/scholar_chain/target/phase12-logs/a3-verify.log

FILES MODIFIED (under infra/terraform/):
- environments/course/main.tf:
  - a local switches on the EMR interface endpoint only while a cluster is enabled
  - identity now gets `run_events_queue_name` and `metrics_namespace`
  - new resource `aws_ebs_encryption_by_default`
  - new modules: `module "emr"` (for_each over mapreduce and spark), compute, workflow, observability
- environments/course/naming.tf: new names for the ECS service, the two log groups, the two EMR clusters, the state machine, the run-events queue and its DLQ, and `metrics_namespace = "ScholarChain"`. All new names are added to the name check.
- environments/course/variables.tf: the a3 variables. Each has a number and a reason.
- environments/course/outputs.tf: new outputs emr, compute, workflow and observability. None carries a secret. The task definition is not exported, and compute reports `reachable = false`.
- modules/identity/roles_workflow.tf: new statement `RecordRunOutcome`, `sqs:SendMessage` on the one run-events queue ARN. **IAM change, needs human review.**
- modules/identity/variables.tf: new `run_events_queue_name`.
- modules/identity/outputs.tf: new `emr_instance_profile_arn`. The description of `api_key_secret_arns` is updated.
- modules/identity/secrets.tf: a third secret record with no value, `<prefix>/services-query-token`, for SC_API_QUERY_TOKEN. Without a token the services process refuses to start (docs/services.md section 7). The execution role already covers every record in that map, so it can now inject this one too. **Secret and security change, needs human review.** Cost comment updated to USD 1.20 per month.
- modules/identity/roles_ecs.tf: description text only.
- README.md: new rows in the layout table, values supplied at plan time, and new sections "EMR placement", "Runtime compute", "Workflow and messaging", "Observability" and "Cost table", plus a3 additions to cleanup mode and the persistent variant.
- Not changed: environments/course/.terraform.lock.hcl (init: "Reusing version 6.73.0 of hashicorp/aws from the dependency lock file").
- Nothing touched in scripts/, modules/**, constitutional files or docs/agent-runs/**.

COMMANDS RUN (real outcomes):
1. `ps -axo pid,command | grep "[t]erraform"`: matched only the shell running it, so no other Terraform process was running.
2. `terraform fmt -recursive -no-color`: reformatted environments/course/main.tf, environments/course/outputs.tf and modules/observability/main.tf. FMT_EXIT=0.
3. `terraform init -backend=false -input=false -no-color` then `terraform validate -no-color`: "Success! The configuration is valid." VALIDATE_EXIT=0.
4. Audit greps (output seen in the tool result, not logged):
   - Standalone 12-digit token in *.tf, *.tfvars and *.md: no match (grep exit 1).
   - `amazonaws` in the a3 files: one match only, environments/course/main.tf:63, the a2 S3 Vectors service principal. Not a resource name.
   - `"*"` in the four a3 modules: no match (grep exit 1).
5. Logged final run, all after the last .tf edit, in a3-verify.log:
   - `terraform fmt -check -recursive -diff -no-color`: EXIT=0 (log line 3).
   - `terraform -chdir=environments/course init -backend=false -input=false -no-color`: "Reusing version 6.73.0 of hashicorp/aws from the dependency lock file", EXIT=0 (lines 8 and 20).
   - `terraform -chdir=environments/course validate -no-color`: "Success! The configuration is valid." EXIT=0 (lines 22 and 24).
6. `tfsec infra/terraform --no-colour` (log line 37): "Error: scan failed: .../environments/course/naming.tf:141,1-6: Unsupported block type; Blocks of type "check" are not expected here." EXIT=1. This is a limitation of tfsec 1.28.14, not a hook block.
7. `tfsec infra/terraform/modules --no-colour --concise-output`, a PARTIAL scan of the modules only (log lines 39-311): "216 passed, 46 potential problem(s) detected." EXIT=1.
8. `git status --short`: "?? docs/agent-runs/phase-12/" and "?? infra/". `find ... -newer .claude/.last-test-run` for .scala and .sbt files found nothing.

Not run:
- terraform plan, apply or destroy, and any AWS call.
- sbt.
- shellcheck: a3 has no script.

TEST RESULTS: no Scala or sbt change, and Terraform has no tests. These run only at plan time and have NOT been evaluated: the `check "resource_names_follow_contract"` block (now including the a3 names), the variable validations against real values, and the state machine definition as AWS reads it. Step Functions validates a definition only at create time.

VALIDATION RESULTS:
- fmt -check EXIT=0 and validate "Success! The configuration is valid." EXIT=0, both observed after the last edit.
- tfsec on the whole tree: NOT RUN successfully (the scan failed, see command 6).
- tfsec on the modules only, 46 findings:
  - In the a3 code there is one: #42 LOW aws-ecs-enable-container-insight at compute/main.tf:96. This is deliberate (cost), and the reason is in the code. No SQS, Step Functions, ECR, log-group or EMR finding was raised.
  - Earlier code:
    - a2 S3 findings #1-24, #31-34 and #43-46 (public access block, encryption, versioning) are most likely false positives. The data-lake module defines those as separate `for_each = aws_s3_bucket.this` resources, which tfsec 1.28 does not seem to link back to the bucket. I did not verify this.
    - #27-30 MEDIUM: no S3 access logging (a2, not configured).
    - #35-40 MEDIUM: PITR off on 6 tables (an a2 decision).
    - #41 MEDIUM: no VPC flow logs (a1, not configured).
    - #25 and #26 HIGH: wildcards in the a1 states role (logs vended delivery; EMR RunJobFlow and AddTags). Both have written reasons.

DECISIONS:
- **EMR placement (resolves the a1 reachability risk):** EMR runs in a PRIVATE application subnet (`app_subnet_ids[0]`) with no public IP. The `elasticmapreduce` interface endpoint is added to the network module's list only while `enable_emr_mapreduce` or `enable_emr_spark` is true.
  - Cost of the endpoint: about USD 0.02 per hour (2 AZs), UNVERIFIED.
  - Rejected: a public subnet. It needs public IPs on every node, has a wider exposure, and its subnets are not tagged for AmazonEMRServicePolicy_v2.
  - `sts` is left out by default (instance profile through instance metadata), UNVERIFIED.
- **Two clusters:** the build pins two runtimes. The hadoop jar runs on emr-7.13.0 (ledger line 24) and the spark jar on emr-spark-8.1.0 (ledger lines 25-26), and one cluster cannot carry two release labels.
  - Both are off by default.
  - Size: 1 primary + 2 core m5.xlarge, on-demand, fixed. Validation caps the core count at 4. No managed scaling, no task group.
  - Auto-termination after 1800 s idle. Logs go to `s3://<curated>/logs/emr/<runtime>/`.
  - Three EMR-managed security groups per cluster, created empty and tagged, plus the a1 batch group on every node.
  - No bootstrap actions and no configurations.
- **No Spot:** a lost node fails a Hadoop or Spark run (JobMain will not overwrite an output, and a failed Spark step is not resumed).
- **EMR encryption at rest:** the S3 buckets' SSE-KMS default, plus account-level EBS default encryption (`manage_ebs_encryption_by_default`, default true). No EMR security configuration, and no in-transit encryption (stated in the README).
- **Compute:**
  - ECR: IMMUTABLE tags, scan on push, KMS, lifecycle (expire untagged after 1 day, keep the newest 10), `force_delete = cleanup_mode`.
  - ECS: FARGATE only, Container Insights off.
  - ONE task definition and service: 0.5 vCPU, 1024 MiB, ARM64, public subnet, `assign_public_ip = true`, the runtime_egress group, desired_count 0, circuit breaker with rollback, at most 100% of tasks during a deployment, no ECS Exec. `ignore_changes = [task_definition]`, so the a4 deploy script owns later revisions.
  - Image tag: a variable that must be a 40-hex Git SHA, with no default.
  - Secrets are passed by ARN: SC_API_QUERY_TOKEN, ANTHROPIC_API_KEY, VOYAGE_API_KEY.
  - Plain environment: the infrastructure-derived SCHOLARCHAIN_* keys (env names follow ScholarChainConfig.envName).
  - No load balancer, and no service discovery (justified in the code).
  - NOT REACHABLE AS BUILT. This is a Phase 13 BLOCKED-ON for service-engineer.
- **Workflow:**
  - One STANDARD state machine: input check, then at most 12 Hadoop stages as Map + addStep.sync with MaxConcurrency 1, then a Spark addStep.sync through command-runner, then an SQS outcome record. On failure it records the outcome and goes to a Fail state.
  - Timeouts: 7200 s per step, 14400 s per execution. Logs at ERROR without execution data.
  - Entity resolution is not a state: it has no packaged jar.
  - SQS: run-events queue plus DLQ (maxReceiveCount 3, 14-day retention, SSE-SQS). The a1 states role gets SendMessage.
  - No query-job queue: jobs run in-process (docs/services.md section 9).
  - No EventBridge rule.
- **Observability:**
  - Two log groups under /scholarchain/course/, encrypted with the environment KMS key, 30-day retention.
  - Alarms: ECS CPU 85% and memory 90%, DLQ depth above 0, DynamoDB read and write throttles summed over all 9 tables (metric math), pipeline ExecutionsFailed >= 1, EMR AppsFailed per enabled cluster, Neptune ServerlessDatabaseCapacity at the maximum when enabled.
  - Alarm actions default to none: an SNS topic encrypted with the CMK would need a key-policy change.
  - One dashboard. The custom metric namespace "ScholarChain" comes from one local and is passed to both identity and observability, so it matches the PutMetricData condition.
- **Cost (README table, every price UNVERIFIED):**
  - Standing cost: about USD 4.8 per month, about USD 2.4 to the end of November.
  - Each EMR cluster: about USD 0.75 per hour while enabled.
  - Worst case for one bounded run: about USD 10.3 of the USD 25 ceiling, which leaves about USD 14.7 for a rerun plus the Anthropic and Voyage charges.
- **cleanup_mode** (from a2) now also drives the ECR `force_delete`.

ASSUMPTIONS (not observed):
- Every price.
- That AWS accepts `emr-spark-8.1.0` as an EMR on EC2 release label. docs/spark-jobs.md section 12.2 also says it is not verified.
- That private-subnet EMR needs only the `elasticmapreduce` interface endpoint plus the S3 and DynamoDB gateway endpoints.
- That EMR adds its own rules to the empty managed security groups.
- That EMR volumes honour EBS default encryption with the AWS-managed key.
- The environment variable names ANTHROPIC_API_KEY and VOYAGE_API_KEY: no provider client exists yet.
- That the ECR KMS grant works under the a1 key policy, through the root delegation.
- The AWS/States, AWS/ElasticMapReduce and AWS/Neptune metric and dimension names.
- That a metric-math alarm is billed per metric.
- That the first 3 dashboards are free.
- No new script was written, so nothing needs registering.

RISKS:
1. The services image cannot run usefully as built:
   - Loopback-only bind: Phase 13 BLOCKED-ON service-engineer.
   - `Main` needs `--export-dir` (a local directory) and `--spark-run`, and `services_container_command` is empty, so a started task exits 2.
   - The other core configuration keys need SCHOLARCHAIN_CONFIG_FILE.
   - desired_count is therefore 0.
2. `aws_ebs_encryption_by_default` is an account-wide, Region-wide setting. A destroy turns it OFF. If it was already on before this environment, the human should set `manage_ebs_encryption_by_default = false`.
3. EMR auto-termination makes Terraform state drift: after a cluster terminates, the next plan wants to create it again. The runbook is to set the enable variable back to false and apply.
4. A Neptune cluster left enabled never stops by itself (about USD 3.80 per day at the minimum). A DynamoDB loop at the on-demand ceiling costs about USD 2.25 per hour per table.
5. The services image architecture defaults to ARM64. If the image is built for amd64 the task will not start; set `services_cpu_architecture = "X86_64"`.
6. The Spark step arguments come from the execution input (including the spark-submit verb). The state machine does not limit which jar is run. The EMR instance role still limits which S3 data can be read.
7. tfsec cannot scan the environment root while the `check` block exists. A full scan needs Trivy or checkov, or a newer scanner.
8. Carried from a1 and a2 and still open: analytics table name and Spark placeholders (spark-engineer, storage-engineer); embedding dimension 1024 vs 256; the S3 Vectors KMS principal; cleanup ordering (KMS key last), which belongs to a4.

MANUAL ACTION REQUIRED: plan review, cost review and the human apply. No plan file exists (offline, decision 2); these stay OPEN until Phase 14. Before the first apply the human must:
- Review the two security changes: the states role `sqs:SendMessage`, and the third secret record `services-query-token` with its injection by the execution role.
- Review the account-level EBS default encryption setting.
- Check the release labels with the read-only `aws emr list-release-labels`.
- Supply TF_VAR_services_image_tag (a 40-hex Git SHA). Optionally supply TF_VAR_alarm_action_arns.
- After apply, put the values of the three secrets into Secrets Manager out of band.

BLOCKED-ON OWNER: none for a3. Phase 13 item for service-engineer: the loopback bind, plus Main's export-dir and config-file composition. Phase 13 item for rag-engineer and service-engineer: the provider key variable names and a CloudWatch metric publisher.

BLOCKED-ON EVIDENCE: none. No hook block occurred in this run. The tfsec failure is a scanner parse limitation, quoted verbatim above (log line 37).

NEXT GATE: the orchestrator reads the tail of a3-verify.log itself (EXIT lines 3, 20, 24; validate "Success" line 22; tfsec lines 37 and 309-311). Then step a4 (the six scripts), then the code-reviewer passes in step b. Pass 1 should cover the IAM and secret changes, pass 2 the EMR private-subnet and endpoint decision, pass 5 the cost table, and pass 7 the SCHOLARCHAIN_* names and the loopback bind.
