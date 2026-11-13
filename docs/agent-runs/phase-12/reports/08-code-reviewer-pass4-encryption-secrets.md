# Report 08: code-reviewer, pass 4 (encryption and secrets)

Source: verbatim model output of the code-reviewer subagent, assembled by the orchestrator. Handback number: 1. First line of the brief: "Phase 12 step b brief: eight read-only review passes (code-reviewer)", pass 4 (`briefs/05-12-code-reviewer-passes.md`). Timestamp: not recorded. Findings are the reviewer's claims from reading; none was verified by the orchestrator yet, and the reviewer ran nothing.

---

STATUS: COMPLETE
OWNER: code-reviewer
PASS: 4, Encryption and secrets (Phase 12 step b, stage S13, base d2a5f8c)
COMMANDS RUN: none (I have no Bash). HOOK BLOCKS: none hit.

FILES READ
- /Users/roserobot456/Projects/scholar_chain/docs/agent-runs/phase-12/briefs/05-12-code-reviewer-passes.md
- infra/terraform/modules/identity/{main,kms,secrets,roles_ecs,roles_emr,roles_deploy,roles_workflow,variables,outputs}.tf
- infra/terraform/modules/data-lake/main.tf, modules/dynamodb/main.tf, modules/neptune/main.tf, modules/vectors/{main,variables}.tf, modules/workflow/main.tf, modules/emr/main.tf, modules/compute/{main,variables,outputs}.tf, modules/foundation/main.tf, modules/observability/main.tf (lines 1-40)
- infra/terraform/environments/course/{main,naming,variables,outputs,providers,backend}.tf, course.example.tfvars
- infra/terraform/README.md (lines 120-164, plus a Grep for kms/encrypt/secret)
- scripts/plan.sh (whole file), scripts/deploy.sh lines 270-359, a Grep of all six scripts for secret/token/password terms
- .gitignore (Grep), plus Greps of modules/ for SSE headers and of the repo for the three secret environment names
- I did not open any .terraform/ directory or state file.

FINDINGS (none critical, none major)

P4-F1 | minor | /Users/roserobot456/Projects/scholar_chain/.gitignore lines 31-34
- What I read: only `*.tfstate`, `*.tfstate.*` and `.terraform/` are ignored. `*.tfvars`, `terraform.tfvars`, `*.auto.tfvars`, `crash.log` and `*.tfplan` are not. Plans under target/ are covered by line 2.
- Failing input: the human copies course.example.tfvars to infra/terraform/environments/course/terraform.tfvars, which Terraform loads automatically, and fills in allowed_account_ids and budget_alert_emails. plan.sh:134-137 then refuses because the tree is dirty, which pushes the human to commit the file. `git add` runs without a prompt (settings.local.json, docs/agents.md section 10).
- Impact: the account ID and email addresses get committed. That contradicts variables.tf:56-60 ("never committed") and the no-12-digit-token rule. These are not secret values, but they are identifying data.
- Owner: build-engineer, who owns .gitignore. Fix: ignore `*.tfvars` and `*.auto.tfvars` with an explicit `!course.example.tfvars`, and ignore `crash.log`. Optionally, infra-engineer makes plan.sh refuse any `*.tfvars` or `*.auto.tfvars` inside SC_TF_DIR.

P4-F2 | minor (the AWS behavior behind it is UNVERIFIED) | infra/terraform/modules/data-lake/main.tf:110-156
- What I read: DenyUploadsWithAnotherKey fires only when the key-id header is present (`Null` = false). A PutObject that sends `x-amz-server-side-encryption: aws:kms` without a key ID passes both Deny statements.
- Failing input: an SDK or s3a client configured as "SSE-KMS" with no key ID.
- Impact: if S3 then encrypts with the AWS-managed aws/s3 key instead of the bucket-default CMK (unconfirmed offline), objects leave the environment key. That would break the README.md:15 claim "KMS-only bucket policy" and the single-key key-policy model. I found no SSE header set in modules/ (Grep), so the risk today is latent.
- Owner: infra-engineer. Fix: add a Deny for `s3:PutObject` when the SSE header is present and the key-id header is absent, or confirm the AWS behavior and document it.
- Related info: a request that names the environment key by alias or bare key ID is denied, because only the ARN is compared. That fails closed and is acceptable, but it should be documented for application owners.

P4-F3 | minor | environments/course/main.tf:134-140, variables.tf:372-380
- What I read: `aws_ebs_encryption_by_default` is created by default (`manage_ebs_encryption_by_default = true`). Destroying it turns EBS default encryption off for the whole account and Region.
- Failing input: the account already had default encryption on before Phase 12, and the human plans with the defaults. The cleanup destroy then disables it, and later EBS volumes anywhere in the account in us-east-2 are unencrypted.
- Impact: the account's security posture is weaker after cleanup. This is disclosed in README.md:128-130 and report 03 line 133, but the default leaves the human to discover it.
- Owner: infra-engineer, with a human decision. Fix: either default to false and add a read-only pre-check (`aws ec2 get-ebs-encryption-by-default`) to plan.sh, or have cleanup.sh print a mandatory warning and a re-enable step.

P4-F4 | info | identity/main.tf:1-2, identity/secrets.tf:1, infra/terraform/README.md:14
- These say "two API-key secret records". secrets.tf:19-37 creates three: anthropic, voyage and services_query_token.
- Impact: misleading text about secrets in the final report. Owner: infra-engineer. Fix: correct the text (README.md:229 already says 3).

P4-F5 | info | modules/workflow/main.tf:44-82
- The run-events queue and DLQ use SSE-SQS, not the environment CMK, and have no queue policy that denies `aws:SecureTransport` = false.
- This is a documented decision (lines 48-50; roles_workflow.tf:111-113). The payload is limited to runId, status, execution ID and error name (lines 236-257). No change is required. Owner: infra-engineer, if hardening is wanted.

P4-F6 | info | modules/emr/main.tf:26-31, README.md:130-134
- There is no EMR security configuration: no in-transit encryption between nodes and no local-disk encryption with the CMK. Disclosed. No action.

P4-F7 | info | modules/neptune/main.tf:26-39
- The cluster parameter group does not set TLS enforcement (`neptune_enforce_ssl`). The code relies on the engine default, which is UNVERIFIED. Owner: infra-engineer. Fix: confirm the default or set the parameter explicitly.

P4-F8 | info | identity/secrets.tf:40-52, compute/main.tf:152
- The three secret records have no version. That is correct for keeping values out of Terraform.
- If services_desired_count is set to 1 or more before the human stores the values, the task should fail at start. The expected ECS behavior is UNVERIFIED.
- Owner: infra-engineer. Fix: state the order (values first, then desired count) in the README and deploy.sh.

P4-F9 | info | environments/course/backend.tf:1-4
- Until the remote backend exists, state is local and plain on the host disk. It holds secret ARNs only, never values, because no secret version resource exists. It is gitignored and agents are denied reading it. No action for this pass.

AREAS CHECKED WITH NO FINDING (all observed in the files)
- No secret value anywhere in Terraform. There is no aws_secretsmanager_secret_version (secrets.tf). Records are encrypted with the environment CMK (secrets.tf:45), and recovery windows of 7-30 days are validated (identity/variables.tf:142-153).
- Secret injection is by ARN only. The task definition `secrets` field uses valueFrom (compute/main.tf:152). The services_environment map (course/main.tf:197-224) holds bucket, table, index and Neptune endpoint names only.
- The execution role's GetSecretValue is scoped to the three record ARNs, and its kms:Decrypt is limited by kms:ViaService to secretsmanager and ecr (roles_ecs.tf:48-63). The runtime, loader, EMR, states and deployment roles have no secretsmanager action.
- Outputs: no output carries a secret value, so no `sensitive` marking is needed (course/outputs.tf, identity/outputs.tf, compute/outputs.tf). Budget emails are not exported, and the task definition is not exported.
- course.example.tfvars has placeholders only: no account ID, no secret, and the reserved example.org domain. The account ID comes in only through TF_VAR (providers.tf:7).
- KMS: one CMK with yearly rotation (kms.tf:79-84). The root delegation statement is the standard one. The Logs service is scoped by EncryptionContext to `<prefix>/*` (kms.tf:25-47), which matches both log group names (naming.tf:94, 104-105). The S3 Vectors statement is conditioned on SourceAccount and SourceArn (kms.tf:54-76).
- SSE coverage: four S3 buckets with SSE-KMS and bucket keys (data-lake:65-78); nine DynamoDB tables with the CMK (dynamodb:75-78); Neptune storage_encrypted with the CMK (neptune:68-69); ECR with KMS (compute:39-42); both log groups with the CMK (compute:119, workflow:89); the vector bucket with aws:kms by default, validated to aws:kms or AES256 (vectors/main.tf:24-27, variables.tf:78-90); EMR logs go to the SSE-KMS curated bucket.
- Public access: the public-access block is set on all four buckets (data-lake:55-63), BucketOwnerEnforced (45-53), a TLS-only Deny (92-108), and the bucket policy is created after the public-access block (167). The vector bucket has an account-perimeter Deny (vectors/main.tf:65-92). Neptune has publicly_accessible = false (neptune:104).
- Logs and scripts:
  - Step Functions logs at ERROR level only with include_execution_data = false (workflow:278-284), and the failure record excludes the cause text (256).
  - plan.sh does not print the profile value (102), refuses a var file inside the repository (158-162), and never writes the plan JSON to disk (211-212).
  - deploy.sh passes the ECR password by stdin, not by argument (289), so the ERR trap's BASH_COMMAND cannot echo it. The task-definition JSON is not printed, and the secrets stay as valueFrom (304-316).

UNVERIFIED POINTS (I cannot confirm these offline)
- What S3 does with an `aws:kms` header that has no key ID on a bucket with a CMK default (P4-F2).
- The principal `indexing.s3vectors.amazonaws.com`, the kms:ViaService host `s3vectors.<region>.amazonaws.com` (identity/main.tf:44), and the S3 Vectors ARN form.
- Whether the vector-bucket Deny on `aws:PrincipalAccount` (StringNotEquals; this key is absent for service principals) affects any S3 Vectors service-side access. I believe indexing uses KMS rather than the bucket API, but that is not confirmed.
- Whether ECR and DynamoDB CMK access needs the role-level KMS grants as written, or works through service grants.
- Whether Step Functions vended log delivery into a CMK-encrypted log group works with only the `logs.<region>` key-policy statement.
- The Neptune TLS default (P4-F7), and whether EBS default encryption covers EMR root volumes.
- Every price.

VERDICT: APPROVE
No critical or major encryption or secrets defect was found. Minor findings P4-F1 (build-engineer), P4-F2 and P4-F3 (infra-engineer, P4-F3 needs a human decision), and info items P4-F4 to P4-F9 should be routed by the orchestrator. If the orchestrator treats minor findings as blocking for this phase, P4-F1 and P4-F3 are the two to fix first.

NEXT GATE: the orchestrator routes the findings and collects passes 1-3 and 5-8.
