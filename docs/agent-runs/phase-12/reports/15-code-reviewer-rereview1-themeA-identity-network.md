# Report 15: code-reviewer, re-review of repair round 1, theme A (identity, network, encryption)

Source: verbatim model output of the code-reviewer subagent, assembled by the orchestrator. Handback number: 1. First line of the brief: "Phase 12 step e brief: fresh re-review of repair round 1 (code-reviewer)", theme A (`briefs/15-17-code-reviewer-rereview1.md`). Timestamp: not recorded. Findings and CLOSED statuses are the reviewer's claims from reading; the reviewer ran nothing and the orchestrator has not independently re-verified them.

---

STATUS: COMPLETE
THEME: A, identity, network and encryption. This covers first-round passes 1, 2 and 4: IAM-1 to IAM-8, N1 to N9, P4-F1 to P4-F9, and decisions D1, D2, D6, D10 and D11.
OWNER: code-reviewer (S13), read-only. Brief: /Users/roserobot456/Projects/scholar_chain/docs/agent-runs/phase-12/briefs/15-17-code-reviewer-rereview1.md

FILES CREATED: none. FILES MODIFIED: none.
COMMANDS RUN: none (I have no Bash). There was no hook block. I did not read any `.terraform/` directory or state file.
VALIDATION RESULTS (as pasted in command-output.md and observed by the orchestrator, not by me): `FMT_EXIT=0`, "Success! The configuration is valid." `VALIDATE_EXIT=0`, and `bash -n` and shellcheck `EXIT=0` for all six scripts. No plan exists (decision 2).

FILES READ (all under /Users/roserobot456/Projects/scholar_chain/)
- docs/agent-runs/phase-12/: briefs/15-17-code-reviewer-rereview1.md, briefs/13-infra-engineer-repair1.md, review-findings.md, STATE.md, reports/05, 06, 08, 13 and 14, and command-output.md (by Grep)
- infra/terraform/modules/identity/: main.tf, kms.tf, secrets.tf, roles_deploy.tf, roles_workflow.tf, roles_ecs.tf, roles_emr.tf, variables.tf, outputs.tf
- infra/terraform/modules/network/: main.tf, variables.tf, outputs.tf
- infra/terraform/modules/data-lake/main.tf, modules/vectors/main.tf, modules/compute/main.tf, modules/emr/main.tf, modules/neptune/main.tf (lines 1-20, plus a Grep), and modules/workflow/main.tf (Grep)
- infra/terraform/environments/course/: main.tf, naming.tf, variables.tf, outputs.tf, providers.tf, course.example.tfvars
- infra/terraform/README.md, lines 1-660
- .gitignore
- scripts/plan.sh lines 100-259, scripts/deploy.sh lines 320-389, scripts/rollback.sh lines 190-254, scripts/lib/plan-classify.jq (all of it), plus Greps of scripts/ for `aws` calls, tfvars and output names

FIRST-ROUND IDS
| Id | Status | Evidence |
|---|---|---|
| IAM-1 | CLOSED. The residual still waits for human acceptance. | The loader role is gone from PassRole: roles_deploy.tf:93-103 lists only the runtime and ecs_execution roles. The comments now describe the indirect reach (roles_deploy.tf:7-16, identity/main.tf:5-11). The residual is recorded at README:590-593. |
| IAM-2 | CLOSED | roles_workflow.tf:38-95 keeps only DescribeCluster, AddJobFlowSteps, DescribeStep and CancelSteps (tag-scoped), SendMessage on one queue, one managed rule (:26-28), and log delivery. RunJobFlow, AddTags, TerminateJobFlows and every PassRole are gone. The state machine uses only `elasticmapreduce:addStep.sync` and `sqs:sendMessage` (workflow/main.tf:109-110, 192, 223, 243, 258). |
| IAM-3 | CLOSED, by documentation | The role is documented as optional at roles_deploy.tf:1-5 and README:285-289. deploy.sh no longer registers task definitions (deploy.sh:347-356). |
| IAM-4 | CLOSED | There is no root fallback (roles_deploy.tf:23-26). The validation needs at least one user or role ARN, and the root fails the regex (identity/variables.tf:182-196). The root variable has no default (course/variables.tf:136-141), and the placeholder fails on purpose (course.example.tfvars:28). Still UNVERIFIED: the MFA condition for role-chained or SSO sessions. |
| IAM-5 | CLOSED. The principal is confirmed by the human before apply. | There is one root variable (course/variables.tf:143-159). The module default is removed (identity/variables.tf:117-125). The root passes it, or null for AES256 (course/main.tf:69). |
| IAM-6 | CLOSED: the wording is fixed and the item is recorded | identity/main.tf:1-3, secrets.tf:1-2, README:15 and README:615-616. |
| IAM-7 | CLOSED, as recorded | roles_workflow.tf:109-125 and README:617-619. |
| IAM-8 | CLOSED, as recorded | roles_workflow.tf:79-82 and README:620-621. |
| N1 | CLOSED | The endpoints group admits 443 from all four workload groups (network/main.tf:431-440, which merges private_workload_sgs and public_task_sgs). |
| N2 | CLOSED. Whether the rule is needed is still UNVERIFIED. | network/main.tf:352-359 allows 443 out to the S3 gateway prefix list only. README:172-174 states it. |
| N3 | PARTLY CLOSED | The new variable `aws_owned_s3_read_arns_extra` (course/variables.tf:469-484, merged at course/main.tf:36) and README human action 2 (README:63-68) give a way to add buckets. The verification is still a human action, which is by design. The new mechanism has a gap: see A-R3. |
| N4 | CLOSED. The decision is stated. | The `loader_egress` group (network/main.tf:267-284) uses the for_each egress rules (:317-344) and is admitted by Neptune (:415-424) and by the endpoints group (:431-440). The tier comment is corrected (:14-19), and README:162-167 states the decision. No loader task definition exists yet (Phase 13). |
| N5 / D6 | CLOSED | The header at network/main.tf:4-13 says 8182 group-to-group is within D6. README:147-151 agrees. |
| N6 | CLOSED, by documentation | README:198-203 |
| N7, N8, N9 | CLOSED, as recorded | README:608-614, and README:155-156 for N9 |
| P4-F1 | CLOSED for build-engineer | .gitignore:35-41 ignores `*.tfvars`, `*.tfvars.json`, `*.auto.tfvars`, `*.auto.tfvars.json` and `crash.log`, with `!course.example.tfvars` after the patterns (so the order is right). The orchestrator observed `check-ignore` (command-output.md:97-100). The optional plan.sh half is not done: see A-R4. |
| P4-F2 | CLOSED | `DenyKmsUploadsWithoutKeyId` (data-lake/main.tf:164-184) denies `aws:kms` when the key-id header is absent. README:434-437 matches. The only SSE-header writer in the repository, run-bounded-pipeline.sh:404, sends the full key ARN from `.identity.value.kms_key_arn`, which exists at course/outputs.tf:124. I found no SSE header set in modules/. |
| P4-F3 / D10 | CLOSED. The code is fixed but one stale comment is left (A-R1). | The default is false (course/variables.tf:455-467), the resource has count 0 (course/main.tf:156-159), and the plan.sh hint is printed at plan.sh:229-233 and in README:69-73. |
| P4-F4 | CLOSED | The text says three records everywhere I checked (identity/main.tf:1, secrets.tf:1-2, README:15 and :355). |
| P4-F5 to P4-F9 | CLOSED, as recorded | README:626-634 |
| D1, D2, D11 | Implemented, as listed above | The D1 residual acceptance and the D11 principal confirmation are human actions that are still open (README:58-62 and :77). |

NEW FINDINGS (none critical, none major)

A-R1 | minor | infra/terraform/modules/emr/main.tf:38-40
- What I read: the comment says "Node EBS volumes rely on EBS encryption by default, which the environment root turns on (environments/course/main.tf)".
- Why it is false: after D10 the root does NOT turn it on by default (course/variables.tf:466 `default = false`, course/main.tf:156-159 `count = 0`).
- Failing input: the defaults.
- Impact: a false encryption-at-rest claim in the module header, which a final report could quote. README:230-232 is correct.
- Fix: say that node volumes are encrypted only if the account setting is on, and point to the pre-check.
- Owner: infra-engineer.

A-R2 | info | infra/terraform/environments/course/naming.tf:100-102
- What I read: the comment says the Step Functions role is scoped by `task-definition/<prefix>-*`.
- Why it is stale: repair 1 (IAM-2) removed every ECS grant from the states role (roles_workflow.tf:31-37, 38-95).
- Impact: misleading text only.
- Owner: infra-engineer.

A-R3 | minor (whether nodes sign these S3 reads is UNVERIFIED) | course/main.tf:36 compared with modules/identity/roles_emr.tf:99-104
- What I read: `aws_owned_s3_read_arns_extra` feeds only the S3 gateway endpoint policy (network/main.tf:184-200). The EMR instance role's GetObject on AWS-owned buckets is a separate hard-coded single ARN, `<region>.elasticmapreduce/*`.
- Failing input: the human adds a missing EMR repository bucket through the extra variable, as README:63-68 instructs, and the nodes read it with signed requests.
- Impact: cross-account access needs an identity-policy allow, so the read could still be denied by IAM. Bootstrap would fail and bill for a failed cluster, which is the same impact N3 described.
- Fix: pass the same merged list into the identity module's ReadEmrRegionalArtifacts statement, or document that IAM must be extended too.
- Owner: infra-engineer.

A-R4 | minor (the precedence below is Terraform semantics as documented, UNVERIFIED offline) | scripts/plan.sh:193-197 and :216-228, together with .gitignore:36-39
- What I read: a Grep for `tfvars` in scripts/ finds nothing. plan.sh never refuses an auto-loaded `terraform.tfvars` or `*.auto.tfvars` inside SC_TF_DIR. This was the optional infra half of P4-F1.
- Why it matters now: the new .gitignore lines hide such a file, so the clean-tree gate (step 2) no longer shows it.
- Failing input: a leftover `environments/course/terraform.tfvars` containing `enable_neptune = true`, `cleanup_mode = true` or another `allowed_account_ids`.
- Impact: an auto-loaded file outranks the `TF_VAR_*` values that plan.sh step 4 checked. That bypasses plan.sh's rule that var files stay outside the repository (:217-221). The plan inputs are then not the ones the script reports. The stateful refusals of the classifier still apply.
- Fix: refuse any `*.tfvars`, `*.tfvars.json` or `*.auto.tfvars*` file other than `course.example.tfvars` in SC_TF_DIR, in plan.sh and cleanup.sh.
- Owner: infra-engineer.

A-R5 | info | scripts/lib/plan-classify.jq:44-45
- What I read: `is_security` does not match `aws_default_security_group`, `aws_ebs_encryption_by_default`, `aws_route` (the 0.0.0.0/0 route), `aws_subnet` (`map_public_ip_on_launch`) or `aws_vpc_endpoint` (endpoint policies, the S3 and DynamoDB perimeter).
- Failing input: a change to the endpoint perimeter through `aws_owned_s3_read_arns_extra`.
- Impact: that change shows only as HIGH-COST, not as SECURITY-CHANGE. The human may miss a security review cue.
- Owner: infra-engineer. Theme C reviews the classifier as a whole.

A-R6 | info, human decision | roles_deploy.tf:69-76
- What I read: after S6-01, deploy.sh registers nothing (deploy.sh:347-356). Only rollback.sh:226 needs `ecs:RegisterTaskDefinition`.
- Option: if rollback pointed the service at an earlier Terraform-registered ACTIVE revision instead of registering a copy, the deployment role could drop RegisterTaskDefinition, and with it most of the D1 indirect path. That assumes PassRole is evaluated at registration, which is UNVERIFIED.
- Impact: the accepted D1 residual is larger than the scripts now need.
- Owner: infra-engineer, with a human decision.

A-R7 | info | identity/variables.tf:189-193
- What I read: the validation accepts a user or role ARN from any 12-digit account.
- Failing input: a mistyped or foreign account ID.
- Impact: the role would trust that account across accounts. The MFA condition still applies.
- Optional fix: check the account against `allowed_account_ids` in a root validation.
- Owner: infra-engineer.

AREAS CHECKED WITH NO FINDING
- Trust policies:
  - ecs-tasks, elasticmapreduce and states each carry `aws:SourceAccount` (roles_ecs.tf:4-19, roles_emr.tf:3-17, roles_workflow.tf:3-17).
  - ec2 and rds use the standard form.
  - The deployment trust names explicit principals and requires MFA.
- Every `"*"` after the removals (Grep of modules/):
  - ECR GetAuthorizationToken (execution and deployment roles)
  - RegisterTaskDefinition and DescribeTaskDefinition (deployment role)
  - PutMetricData x3, each with a namespace condition
  - VendedLogDelivery (states role)
  - the KMS key policy, where `*` means "this key"
  - deny-only bucket policies and the vector-bucket perimeter
  - endpoint policies, bounded by `aws:ResourceAccount`
  - The states role's cluster wildcard is now tag-scoped, and the role can no longer change tags.
  - No new wildcard was introduced by repair 1.
- Runtime S3 writes are limited to the three F1 prefixes (roles_ecs.tf:112-116). Loader writes are limited to the seven F2 prefixes (:248-256). Every KMS use in a role is limited by `kms:ViaService`.
- Network:
  - loader_egress has no inbound rule. Its only CIDR rule is egress 443.
  - The Neptune egress uses a prefix list, so it opens no internet path.
  - The for_each keys `app`, `batch`, `runtime` and `loader` are unique in both ingress merges.
  - No ingress rule uses a CIDR.
  - The outputs export `loader_egress`, and no script reads a removed security-group output.
- KMS:
  - The Logs statement is limited by EncryptionContext to `<prefix>/*`.
  - The S3 Vectors statement uses SourceAccount and SourceArn and is dropped under AES256.
  - Rotation is on, and the deletion window is validated to 7-30 days.
- Secrets:
  - The three records have no version resource.
  - Only the execution role can call GetSecretValue, on exactly those three ARNs.
  - Injection is by ARN only (compute/main.tf:152).
- Outputs: no secret value. `identity.kms_key_arn`, which run-bounded-pipeline.sh reads, exists.
- course.example.tfvars holds placeholders only.

UNVERIFIED POINTS (offline; not asserted)
- The S3 Vectors indexing principal, whether `kms:Decrypt` alone is enough, the `s3vectors` ViaService host, and the effect of the `aws:PrincipalAccount` deny on a service principal.
- Whether the Neptune bulk-loader traffic is filtered by the cluster security group (N2).
- The AWS-owned bucket list (N3), and whether EMR nodes sign those reads (A-R3).
- The AWS behaviour of an `aws:kms` header with no key ID (P4-F2). The new deny fails closed either way.
- The MFA condition for role-chained or SSO sessions.
- Whether `CancelSteps` is required by addStep.sync, and the managed rule name.
- Whether EMR log upload or EMRFS sends an SSE header that the new deny would refuse. I found none configured.
- Whether PassRole is checked at RegisterTaskDefinition (A-R6).
- Terraform variable-file precedence (A-R4).
- All prices.

VERDICT: APPROVE
Every Theme A first-round id is CLOSED except N3, which is PARTLY CLOSED because verification remains a human action by design. Repair 1 introduced no critical or major regression. Two new minors (A-R1 and A-R3) plus A-R4 should be fixed in the next infra-engineer round. A-R2 and A-R5 to A-R7 are info.

MANUAL ACTION REQUIRED:
- The human accepts or rejects the D1 residual (README:590-593).
- The human confirms the D11 principal before apply.
- The human verifies the N3 bucket list, and the IAM side of it (A-R3), before the first EMR enable.
- The human runs the D10 EBS pre-check before enabling EMR.

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: the orchestrator merges Themes B and C and routes A-R1 to A-R7 to infra-engineer.
