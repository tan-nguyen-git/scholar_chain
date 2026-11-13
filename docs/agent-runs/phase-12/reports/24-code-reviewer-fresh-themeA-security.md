# Report 24: code-reviewer, fresh full-diff review, theme A (security and identity)

Source: verbatim model output of the code-reviewer subagent, assembled by the orchestrator. Handback number: 1. First line of the brief: "Phase 12 fresh full-diff review brief (code-reviewer)", theme A (`briefs/24-26-code-reviewer-fresh-full-review.md`). Timestamp: not recorded. Findings are the reviewer's claims from reading; the reviewer ran nothing and the orchestrator has not independently re-verified them.

---

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: Phase 12 fresh full-diff review, THEME A (security and identity), brief docs/agent-runs/phase-12/briefs/24-26-code-reviewer-fresh-full-review.md
THEME: A. Security and identity
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: none (reviewer has no Bash). No hook block happened.
TEST RESULTS: none pasted in the work order. This was a reading-only review.
VALIDATION RESULTS: none pasted in the work order.

ORDER OF WORK: I formed findings A3-1 to A3-7 from the code first. Only after that did I read review-findings.md, repairs.md, the README sections "Accepted residuals" and "Limits and recorded review items", and the prior reports, which I searched for each finding to classify it. I did not read any .terraform/ directory or state file.

FILES READ (all under /Users/roserobot456/Projects/scholar_chain unless the path is absolute)
- infra/terraform/modules/identity/{main,kms,secrets,variables,outputs,roles_ecs,roles_deploy,roles_emr,roles_workflow}.tf
- infra/terraform/modules/network/{main,variables,outputs}.tf
- infra/terraform/modules/data-lake/{main,variables,outputs}.tf
- infra/terraform/modules/vectors/{main,variables}.tf
- infra/terraform/modules/neptune/{main,variables,outputs}.tf
- infra/terraform/modules/dynamodb/{main,variables}.tf
- infra/terraform/modules/compute/{main,variables,outputs}.tf
- infra/terraform/modules/emr/{main,variables}.tf
- infra/terraform/modules/workflow/{main,variables,outputs}.tf
- infra/terraform/modules/foundation/{main,variables}.tf
- infra/terraform/environments/course/{main,naming,outputs,variables,providers,backend,versions}.tf and course.example.tfvars
- infra/terraform/README.md lines 1-186 and 600-691
- .gitignore
- scripts/plan.sh:100-299, scripts/rollback.sh:195-239, scripts/deploy.sh:283-382, scripts/run-bounded-pipeline.sh:395-470, plus Grep over scripts/
- /Users/roserobot456/Projects/scholar_chain_spec.md:1748-1871
- CLAUDE.md, docs/agents.md, docs/agent-runs/phase-12/carried-constraints.md
- Step 3 only: review-findings.md, repairs.md, and reports 05, 08 and 15 (targeted Grep across reports/)

FINDINGS (ordered by severity; none critical or major)

A3-1 | minor | NEW | modules/identity/roles_emr.tf:81-97, with modules/data-lake/main.tf:4-10, scripts/run-bounded-pipeline.sh:432-440 and modules/workflow/main.tf:230-232
- What I read: the EMR instance role gets PutObject and DeleteObject on all of `curated/*`. The curated bucket also holds `artifacts/` (the job jars that EMR runs), `logs/v1/` (rejected-record evidence, with no expiry by design, F10) and `reports/`.
- When the jar is already in S3, run-bounded-pipeline.sh trusts it based only on user metadata (`gitsha`, `sha256`). The script never recomputes the checksum, and it records `jarSha256` from that metadata.
- Failing input: any code that runs as the EMR instance role does `PutObject s3://<curated>/artifacts/<sha>/scholarchain-hadoop-jobs.jar` with metadata `gitsha=<sha>,sha256=<any>`. That includes a job, or an arbitrary command passed in `spark.args` to command-runner.jar. The next run of that commit takes the "s3-existing" path, runs the replaced jar and records false provenance.
- The same grant can delete `logs/v1/` evidence. Versioning makes the delete a delete marker, but noncurrent versions expire after 7 days (data-lake/variables.tf:41).
- Impact: one role can tamper with both the code it runs and the provenance record. This conflicts with the CLAUDE.md provenance rule.
- Fix: add an explicit Deny on `<curated>/artifacts/*`, and preferably on `logs/v1/*`, to the EMR instance role. As an alternative, scope its writes to the output prefixes. Also verify the jar by content (for example the S3 `ChecksumSHA256`) instead of by user metadata.
- Owner: infra-engineer. Security change, so it needs human review.

A3-2 | minor | KNOWN-FIXED-BUT-PRESENT (P4-F1 was closed, but its `*.tfplan` part was never fixed) | .gitignore:32-43, scripts/plan.sh:195, scripts/cleanup.sh:187
- What I read: report 08:25 listed `*.tfplan` as not ignored. The P4-F1 repair added tfvars, auto.tfvars and crash.log, but `*.tfplan`, `*.tfplan.log` and `*.tfplan.meta` are still not ignored.
- `SC_OPS_PLAN_DIR` is accepted for any path, including one inside the repository. The var file is refused inside the repository (plan.sh:243-245), but the plan directory is not.
- Failing input: `SC_OPS_PLAN_DIR=<repo>/infra/plans scripts/plan.sh`. The saved plan and its log are then untracked files that are not ignored. The saved plan holds every variable value: alert emails, the trusted principal ARNs and `allowed_account_ids`, which is the account ID.
- The next clean-tree step refuses on these files, which pushes the human to commit them, and `git add` runs without a prompt (docs/agents.md section 10).
- Fix:
  - build-engineer: add `*.tfplan` and `*.tfplan.*` to .gitignore.
  - infra-engineer: refuse an `SC_OPS_PLAN_DIR` inside the repository other than under `target/`, in plan.sh and cleanup.sh.
- Owners: build-engineer and infra-engineer.

A3-3 | minor | KNOWN-FIXED-BUT-PRESENT (IAM-3 was "closed by documentation"; the TagResource gap remains) | modules/identity/roles_deploy.tf:1-5 and 69-76, scripts/rollback.sh:215 and 224-231
- What I read: rollback.sh reads the tags with `--include TAGS` and registers the new revision with `tags: $tags`. Provider default_tags puts six tags plus Name on the task definition (providers.tf:10-12, compute/main.tf:181).
- The deployment role, which is documented as meant for releases, has `ecs:RegisterTaskDefinition` but no `ecs:TagResource`.
- Failing input: the human sets the profile to the deployment role and runs rollback.sh. Tag-on-create needs `ecs:TagResource` (UNVERIFIED offline), so rollback would fail at step 6.
- Impact: the emergency path fails exactly when it is needed.
- Fix: add `ecs:TagResource` on `task-definition/<prefix>-services:*`, with the condition `ecs:CreateAction = RegisterTaskDefinition`. As an alternative, register without tags, or adopt the A-R6 design so rollback registers nothing.
- Owner: infra-engineer.

A3-4 | minor | NEW | modules/foundation/variables.tf:53-61, environments/course/variables.tf:69-73, scripts/plan.sh:121-126 and 281-285
- What I read: `budget_alert_emails` is not marked `sensitive`. The addresses are printed in the plan output and in `target/terraform-plans/*.tfplan.log`, and `sc_mask_account` masks only account IDs.
- Failing input: the human copies the plan log into docs/agent-runs as phase evidence, which is normal under CLAUDE.md memory layer 3. A personal email address then lands in the repository.
- Impact: this is personal data, not a secret. No secret value is exposed.
- Fix: set `sensitive = true` on both declarations, so the plan shows "(sensitive value)".
- Owner: infra-engineer.

A3-5 | info | KNOWN-ACCEPTED (A-R7; listed in human-decision.md:28 as a pending accept, but missing from the README "Limits" list) | modules/identity/variables.tf:204-207
- The validation accepts a user or role ARN from any 12-digit account, so a mistyped or foreign account would be trusted across accounts. MFA is still required.
- Optional fix: check the ARN's account against `allowed_account_ids`.
- Also record A-R7 (and A-R6) in README "Limits", so the recorded-limit list is complete.
- Owner: infra-engineer.

A3-6 | info | NEW | modules/network/main.tf:444-455
- Interface endpoints get no `policy`, so AWS's default full-access endpoint policy applies. That breaks the perimeter reasoning at network/main.tf:159-163, which the gateway endpoints follow. The `elasticmapreduce` endpoint exists while EMR is enabled, and the human may add `secretsmanager` or `sts`.
- README:154-156 says "the endpoint policies admit only this account's resources". That is true only for the two gateway endpoints.
- Fix: add an `aws:ResourceAccount` or `aws:PrincipalAccount` endpoint policy, or reword the README.
- Owner: infra-engineer.

A3-7 | info | NEW (related to the IAM-2 discussion in report 05:32, which concerned tagging, not execution input) | modules/workflow/main.tf:182-184 and 226-233
- The state machine passes the caller's `artifacts.hadoopJar` and `spark.args` straight to EMR, and the spark step runs through command-runner.jar. Anyone allowed `states:StartExecution` on this state machine can therefore run arbitrary commands as the EMR instance role.
- No role in roles_*.tf grants StartExecution, so today only administrator-level principals can do this.
- Fix: document it as a residual, or validate the `spark.args` shape in the CheckInput state.
- Owner: infra-engineer.

AREAS CHECKED WITH NO FINDING
- Trust policies:
  - ecs-tasks, elasticmapreduce and states carry `aws:SourceAccount`; ec2 uses the standard form.
  - The rds trust has no condition (IAM-7, recorded).
  - The deployment trust names explicit principals, requires MFA, and has a 1-hour session.
- Every `*` resource or principal:
  - ECR GetAuthorizationToken, RegisterTaskDefinition and DescribeTaskDefinition, and the three PutMetricData grants, each with a namespace condition.
  - The states role's vended-log delivery (IAM-8, recorded).
  - The KMS key policy, where `*` means "this key"; root `kms:*` is recorded as P8-12.
  - The deny-only bucket policies, the vector-bucket PrincipalAccount deny, and the gateway endpoint policies bounded by `aws:ResourceAccount`.
  - Each has a stated reason.
- Runtime and deployment separation:
  - Runtime roles have no ECS, IAM or ECR-push grant.
  - The deployment role has no direct data, secret or decrypt grant outside ECR.
  - The indirect path is D1, recorded.
- KMS:
  - Every role's key use is limited by `kms:ViaService`.
  - The Logs statement is limited by EncryptionContext to `<prefix>/*`.
  - The S3 Vectors statement uses SourceAccount and SourceArn and is dropped under AES256.
  - Rotation is on, and the deletion window is validated to 7-30 days.
- Secrets:
  - The three records have no version resource.
  - Only the execution role has GetSecretValue, on exactly those three ARNs, with decrypt via secretsmanager.
  - Injection is by ARN only. No output or variable carries a value, and course.example.tfvars holds placeholders only.
- No 12-digit literal appears in infra/ (Grep; the only hits are lock-file hashes).
- Buckets:
  - The public-access block (all four flags), BucketOwnerEnforced and SSE-KMS with bucket keys are set.
  - The TLS-only deny and the three KMS deny statements are present.
  - The policy depends on the public-access block, and versioning is on for all four buckets.
- Network and the public-IP task:
  - No ingress rule uses a CIDR. The runtime_egress and loader_egress groups have no inbound rule; their outbound is 443 to anywhere and 8182 to Neptune (D6 accepted; no flow logs, N9).
  - The default security group is locked.
  - Private tiers have no default route, and `map_public_ip_on_launch` is false everywhere.
  - Neptune egress is limited to the S3 prefix list, and the EMR service-access group is present.
  - ECS exec is disabled.
- Stateful lifecycle:
  - DynamoDB deletion protection and Neptune deletion protection with a unique final snapshot.
  - force_destroy and force_delete are gated by `cleanup_mode`.
  - Secrets have a recovery window of at least 7 days.
  - The KMS key has no prevent_destroy in course; this is documented.
- Spec gate lines 1866-1869 (IAM scoped, not public, bounded capacity, no secrets in source or plan): met, except the items above.

UNVERIFIED POINTS (offline; not asserted)
- Whether `neptune-db:connect` in the runtime "read-only" statement (roles_ecs.tf:171) grants more than connection on engine 1.4.x.
- Whether ECS requires `ecs:TagResource` for RegisterTaskDefinition with tags (A3-3).
- `aws:SourceAccount` support on the ecs-tasks trust, and `aws:ResourceTag` support on EMR AddJobFlowSteps, DescribeStep and CancelSteps.
- The S3 Vectors indexing principal and the `s3vectors` ViaService host.
- Whether S3 keeps user metadata on PutObject as the jar check assumes (A3-1).
- Whether PassRole is evaluated at RegisterTaskDefinition (A-R6).

ASSUMPTIONS: I treated the working-tree files as the subject. The line numbers are from my reads on 2026-11-12.
RISKS: Every AWS behaviour above is unverified until a read-only profile exists (Phase 14).
VERDICT: APPROVE. I found no critical or major defect. A3-1 to A3-4 are minor and should be routed. A3-2 and A3-3 are prior fixes that were marked closed but are still present in the code.
MANUAL ACTION REQUIRED: The human decides whether to fix A3-1 to A3-4 or record them as accepted. A3-1 is a security change, so it needs human review.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: The orchestrator merges themes A to C and routes A3-1, A3-3, A3-4, A3-5 (README record), A3-6 and A3-7 to infra-engineer, and the A3-2 .gitignore half to build-engineer. A fresh reviewer then checks any change.
