# Report 01: infra-engineer, step a1 (foundation, network, identity and encryption)

Source: verbatim model output of the infra-engineer subagent, assembled by the orchestrator. Handback number: 1. First line of the brief: "Phase 12 step a1 infra: Run Phase 12 step a1 exactly as specified in .../briefs/01-infra-engineer-a1-foundation.md" (the brief was at `a1-brief.md` when the agent ran; the orchestrator moved it to `briefs/` afterwards). Timestamp: not recorded. This is the agent's claim; the orchestrator's own observations are in `command-output.md`.

---

STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: Phase 12 step a1 (S14), docs/agent-runs/phase-12/a1-brief.md, base commit d2a5f8c. Covers spec modules 1 to 3 (foundation, network, identity and encryption) for environment `course`, authored offline.

FILES CREATED (all new; under /Users/roserobot456/Projects/scholar_chain/infra/terraform/):
- README.md: layout, values supplied at plan time, budget caveat, remote-state design, the public-IP trade-off, the persistent variant
- modules/foundation/{versions,variables,main,outputs}.tf
- modules/network/{versions,variables,main,outputs}.tf
- modules/identity/{versions,variables,main,kms,secrets,roles_ecs,roles_emr,roles_workflow,roles_deploy,outputs}.tf
- environments/course/{versions,backend,providers,variables,naming,main,outputs}.tf
- environments/course/.terraform.lock.hcl, written by `terraform init`. It should be committed. (`environments/course/.terraform/` was also created by init. It is git-ignored and I did not read it.)

FILES MODIFIED: none outside infra/terraform. I did not touch scripts/, modules/**, constitutional files or docs/agent-runs/**.

COMMANDS RUN (real outcomes):
1. `terraform fmt -check -recursive` in infra/terraform. Output: EXIT=0. This first run was before the version pin edit.
2. `terraform init -backend=false -input=false -no-color` in environments/course. Output excerpt: "Finding hashicorp/aws versions matching ">= 6.0.0, ~> 6.0"... Installing hashicorp/aws v6.73.0... Installed hashicorp/aws v6.73.0 (signed by HashiCorp) ... Terraform has been successfully initialized!" EXIT=0. I then pinned the provider exactly with `version = "= 6.73.0"`.
3. A second init plus `terraform validate -no-color`: "Using previously-installed hashicorp/aws v6.73.0 / Terraform has been successfully initialized! / Success! The configuration is valid." EXIT=0.
4. An audit grep using `--include=*.tf` without quotes failed because of zsh globbing: "(eval):1: no matches found: --include=*.tf". This was not a hook block. I reran it with quotes:
   - 12-digit grep: no match (grep exit 1).
   - "amazonaws" outside `amazonaws.com`: matches are only comments, validation regexes and the endpoint service names `com.amazonaws.<region>.<svc>`. None of these is a resource name.
   - Every `"*"` was listed. Each one has a written reason.
5. Final `terraform fmt -check -recursive` failed: "environments/course/versions.tf", FMT_EXIT=3. `fmt -check -diff` showed alignment of `source  =` above a comment. I fixed it with the Edit tool.
6. After the fix: `terraform fmt -check -recursive` gave FMT_EXIT=0. `terraform validate -no-color` gave "Success! The configuration is valid." VALIDATE_EXIT=0.
7. `git status --short`: "?? docs/agent-runs/phase-12/" and "?? infra/".

Not run: `terraform plan` (not approved, offline), apply/destroy (denied), tfsec and shellcheck (not required for a1), and any AWS or cloud call. The MCP servers aws-api, aws-docs, github and terraform-docs all failed to connect in this session, so no provider documentation lookup happened. I did not log to target/phase12-logs. All output above is pasted from the tool results.

TEST RESULTS: no sbt and no Scala change. Terraform has no tests in a1.

VALIDATION RESULTS: fmt -check EXIT=0 and validate "Success! The configuration is valid." EXIT=0, both observed after the last edit. The `check "resource_names_follow_contract"` block, which enforces the 12-digit, amazonaws and name-grammar rules, runs only at plan time, so it has not been evaluated yet.

WHAT WAS BUILT:
- Foundation:
  - Terraform `~> 1.17.0`; AWS provider `= 6.73.0` plus lock file.
  - Provider default_tags: Project, Environment, Owner, ManagedBy, CostCenter, Lifecycle. The required keys are validated in the foundation module.
  - aws_budgets_budget: account-wide, ANNUALLY from 2026-11-01_00:00, limit 25 USD, ACTUAL alerts at absolute 10, 15 and 20, plus one FORECASTED alert at 100%.
  - The comments and README say the ceiling is not AWS-enforced, lags by hours, and does not see Anthropic or Voyage spend.
  - Cost-allocation tag activation sits behind `activate_cost_allocation_tags`, default false (reason in the code).
  - Remote state is documented only: environments/course/backend.tf and the README describe an S3 backend with `use_lockfile`, configured with -backend-config. No backend is created.
- Network:
  - `region` default us-east-2. VPC 10.40.0.0/16 across 2 AZs. Public, private-app and private-data /24 subnets in each AZ. `map_public_ip_on_launch=false` everywhere.
  - An IGW route on the public route table only. No NAT.
  - S3 gateway endpoint on the public, app and data route tables. DynamoDB gateway endpoint on the public and app tables. Endpoint policies restrict access to `aws:ResourceAccount` = this account, plus read-only AWS-owned buckets (ECR starport layers, EMR regional, AL2023 repos).
  - Optional interface endpoints, default [].
  - Default security group locked. Role security groups: runtime_egress (no ingress; egress 443 to 0.0.0.0/0 and 8182 to neptune), app and batch (egress 443 to the S3 and DynamoDB prefix lists and the endpoints group, 8182 to neptune), neptune (ingress 8182 only from runtime_egress, app and batch; no egress), endpoints (ingress 443 from app and batch).
  - The private-app subnets and the batch group carry the `for-use-with-amazon-emr-managed-policies` tag.
- Identity:
  - One CMK with rotation on and a 7-day deletion window, alias `alias/scholarchain-course`. Its key policy has a root-delegation statement and a CloudWatch Logs statement conditioned on this environment's log-group ARNs.
  - Two aws_secretsmanager_secret records (anthropic-api-key, voyage-api-key) with KMS and a 7-day recovery window. There is no secret_version resource, so no value exists in Terraform. Outputs are ARNs only.
  - Roles: ecs-execution (ECR pull, task logs, GetSecretValue on the two ARNs only), runtime (read stores, write five runtime tables and rag/audit/*, query vectors, Neptune read-only once wired), loader, emr-service (AWS managed v2 plus PassRole), emr-instance with instance profile, states, neptune-s3-loader, and deployment (MFA-required trust, no data-plane access).
  - Bedrock statements are added only when enable_bedrock (default false) is true and explicit model ARNs are given.
  - Neptune data-plane grants are absent while `neptune_cluster_resource_id` is null; step a2 wires it.
  - All names come from environments/course/naming.tf, which a2 and a3 must reuse.

PUBLIC-IP EXPOSURE TRADE-OFF (stated as required):
- The runtime task gets a public IPv4 address in a public subnet.
- Inbound: its group has no ingress rule, so unsolicited inbound traffic is dropped.
- Outbound: 443 to 0.0.0.0/0 is required for Anthropic and Voyage, and also for ECR, Logs and Secrets Manager, because there is no NAT. Security groups cannot filter by host name, so a compromised task could send data out to any HTTPS host.
- Containment is IAM: the runtime role is read-mostly, has no secret-read permission and no deployment permission.
- Data stores stay in private subnets with no internet route, and only role groups are admitted.
- Cost: a public IPv4 address costs about USD 0.005 per hour (UNVERIFIED price).
- A NAT gateway or an egress proxy would remove the public address, but would be a standing cost against the USD 25 ceiling.

ASSUMPTIONS (not observed):
- Which tables each role writes (naming.tf). The runtime writes query_session, query_job, idempotency, evidence_bundle and evidence_index. This must be confirmed against the Phase 13 cloud composition.
- The runtime audit prefix `audit/` and the loader prefix `semantic-context/` in the RAG bucket. The second comes from docs/storage.md line 58.
- Recalled from memory and not verified offline:
  - the S3 Vectors ARN format `bucket/<b>/index/<i>`
  - the `s3vectors.<region>.amazonaws.com` value for kms:ViaService
  - the AWS-owned bucket names `prod-<region>-starport-layer-bucket`, `<region>.elasticmapreduce` and `al2023-repos-<region>-de612dc2`
  - that `aws:ResourceAccount` is honoured in DynamoDB gateway endpoint policies
  - the Step Functions .sync managed rule names
  - the trust principal for the Neptune bulk loader (rds.amazonaws.com, with no SourceAccount condition)
  - every price quoted
- The analytics table is named `scholarchain-course-analytics`. docs/storage.md cites the literal `scholarchain-analytics`, which is an OPEN item for a2 and storage-engineer.
- No new script was written, so nothing needs registering.

RISKS:
- Without NAT or interface endpoints, private-subnet ECS tasks cannot pull from ECR or write logs, and EMR in a private subnet needs the `elasticmapreduce` interface endpoint (plus possibly sts). Step a3 must decide: EMR placement, interface endpoints for a short window, or public subnets with no inbound.
- Destroying the KMS key before the data stores would leave the remaining data unreadable. Cleanup ordering belongs to a4.
- Wildcards remain, each with a written reason:
  - ecr:GetAuthorizationToken
  - cloudwatch:PutMetricData, with a namespace condition
  - ecs:Register/DescribeTaskDefinition
  - EMR RunJobFlow and AddTags, with an aws:RequestTag/Environment condition
  - the EMR cluster/* pattern, with a ResourceTag condition
  - the Step Functions vended-log APIs
  - the root kms:* statement in the key policy
  - `s3:*` and `dynamodb:*` in the endpoint perimeter policies
  - name-prefix patterns for ECS services and task definitions
- Without a backend, the human's first apply writes local state. It stays local until the bootstrap exists.
- The loopback-only bind of services remains a Phase 13 BLOCKED-ON for service-engineer, so the runtime is not reachable as built.

MANUAL ACTION REQUIRED:
- No plan file exists. The plan, the human's plan review and signature, the cost review and the human apply all stay OPEN until a read-only profile exists (Phase 14).
- At plan time the human supplies TF_VAR_name_suffix, TF_VAR_budget_alert_emails and, recommended, TF_VAR_allowed_account_ids.
- After the human applies, the human puts the two API-key values into Secrets Manager out of band.
- Commit environments/course/.terraform.lock.hcl.

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none. No hook block occurred in this run.
NEXT GATE: step a2 (data lake, DynamoDB, Neptune, S3 Vectors, using naming.tf and wiring neptune_cluster_resource_id), then the code-reviewer passes in step b. The orchestrator should re-observe `terraform fmt -check -recursive` and `terraform validate` before recording a1 done.
