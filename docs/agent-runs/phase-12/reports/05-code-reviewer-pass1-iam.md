# Report 05: code-reviewer, pass 1 (IAM)

Source: verbatim model output of the code-reviewer subagent, assembled by the orchestrator. Handback number: 1. First line of the brief: "Phase 12 step b brief: eight read-only review passes (code-reviewer)", pass 1 (`briefs/05-12-code-reviewer-passes.md`). Timestamp: not recorded. Findings are the reviewer's claims from reading; none was verified by the orchestrator yet, and the reviewer ran nothing.

---

STATUS: COMPLETE
PASS: 1, IAM
OWNER: code-reviewer (S13), read-only. Base commit d2a5f8c, untracked infra/ and scripts/ tree.
COMMANDS RUN: none. No hook block happened.

FILES READ
- /Users/roserobot456/Projects/scholar_chain/docs/agent-runs/phase-12/briefs/05-12-code-reviewer-passes.md
- /Users/roserobot456/Projects/scholar_chain/infra/terraform/modules/identity/{main.tf, kms.tf, roles_ecs.tf, roles_emr.tf, roles_workflow.tf, roles_deploy.tf, secrets.tf, variables.tf, outputs.tf}
- /Users/roserobot456/Projects/scholar_chain/infra/terraform/environments/course/{main.tf, naming.tf, providers.tf, backend.tf}
- /Users/roserobot456/Projects/scholar_chain/infra/terraform/modules/compute/main.tf, modules/workflow/main.tf, modules/emr/main.tf, modules/vectors/main.tf, modules/data-lake/main.tf (lines 80-237), modules/network/main.tf (lines 25-64, plus a grep for the EMR tag)
- /Users/roserobot456/Projects/scholar_chain/scripts/deploy.sh (read in full), plus a grep of every `aws` call in all six scripts
- /Users/roserobot456/Projects/scholar_chain/infra/terraform/README.md (lines 25-204)
- Grep of reports 02 and 03 and STATE.md for the three security changes. I quote the reports' claims only and checked each one against the code.

FINDINGS (ordered by severity)

IAM-1. Severity: major.
- Where: infra/terraform/modules/identity/roles_deploy.tf:57-64 (`ecs:RegisterTaskDefinition` on "*"), :80-89 (PassRole on the runtime, loader and ecs_execution roles), :66-72 (UpdateService). The false claims are at roles_deploy.tf:3-4 ("NO data-plane permission: no S3 object, DynamoDB item, vector, Neptune, secret value...") and identity/main.tf:7-8 ("never reads data, secrets").
- Failing input: a holder of the deployment role registers a new revision of family `scholarchain-course-services`, using any image (a public registry works, because the task has a public IP and outbound 443, compute/main.tf:204), with `taskRoleArn` = the loader role, and with `secrets` set to the three secret ARNs. They then call UpdateService.
- Impact: the container gets the loader's write access to run_ledger, artifact_registry, analytics and entity_link_cache, plus PutVectors and Neptune write when enabled. The execution role injects all three secret values (roles_ecs.tf:48-52). So the deployment role reaches data and secrets indirectly, and the separation-of-duties claim is false. The loader PassRole is not needed for anything: no loader task definition exists in any module, so a grep for loader under modules/ finds only the identity module.
- Required fix: remove `aws_iam_role.loader.arn` from PassTaskRoles (roles_deploy.tf:83). Rewrite the comments at roles_deploy.tf:1-4 and main.tf:4-8 to say the deployment role can reach the runtime role and the secrets indirectly through task definitions. The human then accepts or rejects that residual.
- Owner: infra-engineer, with human acceptance of the residual.

IAM-2. Severity: major.
- Where: infra/terraform/modules/identity/roles_workflow.tf:38-49 (`elasticmapreduce:RunJobFlow` and `elasticmapreduce:AddTags` on "*", with only an `aws:RequestTag/Environment` condition), together with :51-68 (operations limited only by `aws:ResourceTag/Environment`).
- Failing input: the states role calls AddTags with Environment=course on any EMR cluster in the account, for example one from another environment. The request-tag condition is met, because it limits the tag value, not which cluster is tagged. The resource-tag condition then allows AddJobFlowSteps and TerminateJobFlows on that cluster. AddJobFlowSteps with `command-runner.jar` runs any command under that cluster's instance role.
- Impact: the written wildcard reason ("forces every cluster this role creates to carry Environment") covers RunJobFlow only. It does not hold for AddTags, so the tag-scoped boundary can be bypassed.
- More over-grant: the state machine definition (workflow/main.tf:100-101, 168-268) uses only `elasticmapreduce:addStep.sync` and `sqs:sendMessage`. These statements are never used:
  - RunJobFlow and AddTags (:38-49)
  - PassEmrRoles (:70-79), which lets the role create clusters with the EMR roles
  - RunLoaderTasks, TrackLoaderTasks and PassLoaderRoles (:81-109)
  - three of the four managed rules (:26-33); only `StepFunctionsGetEventForEMRAddJobFlowStepsRule` is needed
- Required fix: remove the unused statements. Keep OperateOwnEmrClusters (TerminateJobFlows can go too, since no state uses it), SyncIntegrationRules limited to the AddJobFlowSteps rule, RecordRunOutcome and VendedLogDelivery. If RunJobFlow is ever needed, do not grant AddTags on "*".
- Owner: infra-engineer.

IAM-3. Severity: minor. The `ecs:TagResource` point below is UNVERIFIED.
- The deployment role is not what deploy.sh and rollback.sh actually use. The scripts never assume it: they export whatever AWS_PROFILE the human names (deploy.sh:104-115).
- infra/terraform/README.md:173-175 says the script "registers later Git-SHA revisions with the a1 deployment role". Nothing enforces this, so in practice the deploy runs under the human's admin profile.
- If the role were used:
  - deploy.sh:310-317 registers the revision with `tags`, which likely needs `ecs:TagResource`. The role does not grant it (roles_deploy.tf:57-64). UNVERIFIED.
  - deploy.sh:304 uses `--include TAGS` (permission requirement UNVERIFIED).
  - deploy.sh:246 runs `terraform output`, which needs state access the role does not have. This becomes a hard failure once the remote backend in backend.tf exists.
- Required fix: either make the release stage assume the deployment role and complete its grants, or correct README:173-175 and document that the role is optional.
- Owner: infra-engineer.

IAM-4. Severity: minor.
- Where: roles_deploy.tf:12-14 and identity/variables.tf:181-187. When `deployment_trusted_principal_arns` is empty (the default), the trust principal is the account root. Then any IAM principal in the account whose identity policy allows sts:AssumeRole on this role, or on *, can assume it, subject only to MFA.
- Failing input: any account principal with a broad `sts:AssumeRole` on "*" and an MFA session.
- Separate UNVERIFIED point: `aws:MultiFactorAuthPresent = true` may be absent for role-chained or IAM Identity Center sessions, which could lock the intended human out.
- Required fix: add a validation that requires at least one explicit principal ARN, or record a human acceptance of the root default.
- Owner: infra-engineer, with a human decision.

IAM-5. Severity: minor. This is security change 3, the S3 Vectors indexing principal.
- What is correct: the statement at kms.tf:54-76 is well scoped. It is `aws:SourceAccount` plus `aws:SourceArn` on the bucket and its indexes, and allows Decrypt only.
- Issue 1: the principal is written in two places, the module default (identity/variables.tf:123) and a hard-coded string at environments/course/main.tf:63. A correction made in one place is ignored at the root, which overrides the default.
- Issue 2 (UNVERIFIED): whether indexing needs more than kms:Decrypt, for example GenerateDataKey.
- Issue 3 (UNVERIFIED): whether the vector bucket deny on `aws:PrincipalAccount` (vectors/main.tf:81-85) blocks a service principal, since the key is absent for service principals and StringNotEquals then matches.
- Required fix: pass a root variable, so there is one value to change. Confirm the principal, the actions and the bucket-policy interaction against AWS documentation before apply.
- Owner: infra-engineer. The human confirms the principal name.

IAM-6. Severity: info. This is security change 2, the third secret.
- What is correct: secrets.tf:33-36 adds `services_query_token` with no value. The execution role reads exactly the three ARNs (roles_ecs.tf:48-52), and kms:Decrypt is limited to the secretsmanager and ECR paths (:54-63). Injection is by ARN (main.tf:230-234, compute/main.tf:152). No role other than the execution role has any secretsmanager action.
- Residuals:
  - The Anthropic and Voyage keys go into the one services container while their environment variable names are ASSUMED (main.tf:227-229).
  - A task starts only after the human has filled every record (behavior UNVERIFIED; the desired count is 0 by default).
  - Stale wording: identity/main.tf:1 and README.md:14 still say "two API-key secret records".
- Owner: infra-engineer, for the wording.

IAM-7. Severity: info.
- Where: roles_workflow.tf:164-173. The Neptune bulk-loader trust (rds.amazonaws.com) has no SourceAccount or SourceArn condition. The reason is documented.
- Assessment: misuse from another account would need the role associated with a foreign cluster, which needs PassRole in this account. Low risk. Accept or confirm the supported condition keys.
- Owner: infra-engineer.

IAM-8. Severity: info.
- Where: roles_workflow.tf:126-142. VendedLogDelivery includes `logs:PutResourcePolicy` on "*".
- Assessment: the reason (the Step Functions logging policy from AWS) holds. Note that it lets the states role rewrite account-wide CloudWatch Logs resource policies. If IAM-2 is fixed, this becomes the broadest remaining grant on the role.
- Owner: infra-engineer, as a note only.

SECURITY CHANGE 1 (states role sqs:SendMessage): no finding.
roles_workflow.tf:114-118 grants SendMessage on one queue ARN, built from `run_events_queue_name`. That equals naming.tf:114 and the queue that workflow/main.tf:56-57 creates. The queues use SSE-SQS (workflow/main.tf:51, 61), so no KMS grant is needed. The grant matches the two `sqs:sendMessage` states.

AREAS CHECKED WITH NO FINDING
- Trust policies:
  - ecs-tasks (roles_ecs.tf:4-19), elasticmapreduce (roles_emr.tf:3-17) and states (roles_workflow.tf:3-17) each carry an `aws:SourceAccount` condition.
  - The ec2 trust for the EMR instance role (roles_emr.tf:56-65) is the standard form.
- Execution role: ECR pull limited to one repository ARN; logs limited to `<prefix>/ecs/*:log-stream:*`; GetAuthorizationToken on "*" with a valid reason.
- Runtime role:
  - It has no secretsmanager action and no deployment API.
  - Writes are limited to five runtime tables and the `rag/audit/*` prefix.
  - Vectors are query-only, and Neptune is read-only and conditional.
- Loader role: writes limited to the listed tables and `rag/semantic-context/*`.
- EMR instance role: raw bucket read-only. Delete and abort are limited to curated and graph, with a valid committer reason.
- EMR service role: AWS managed v2 policy plus PassRole for the instance role only, limited by `iam:PassedToService`. The app subnets, batch group and EMR groups are tagged (network/main.tf:86, :259; emr/main.tf:55).
- Every KMS use in role policies is limited by `kms:ViaService`.
- KMS key policy: the root statement is the AWS default, and the Logs statement is limited by an encryption-context ArnLike on `<prefix>/*`.
- PutMetricData "*" grants carry a namespace condition equal to naming.tf:119.
- Bedrock: off by default, with explicit ARNs required and wildcards rejected by validation.
- Neptune grants exist only when Neptune is enabled, and are limited to one cluster resource ID.
- No IAM users, access keys or `aws_secretsmanager_secret_version` resources. Outputs hold ARNs only (identity/outputs.tf).
- The S3 bucket policies (data-lake/main.tf:89-157) are deny-only. Their wildcard principals are justified.
- The deployment role's ECR push and log-read scopes, and its 3600 s session.

UNVERIFIED POINTS (offline; not asserted)
- The `indexing.s3vectors.amazonaws.com` principal, the S3 Vectors ARN form, the `s3vectors.<region>.amazonaws.com` kms:ViaService host (identity/main.tf:44), and whether indexing needs more than kms:Decrypt.
- EMR support for `aws:RequestTag` and `aws:ResourceTag` on the actions used, and the exact contents of AmazonEMRServicePolicy_v2.
- `ecs:TagResource` and `--include TAGS` permission requirements for the deploy flow.
- Whether `aws:SourceAccount` is supported on the rds.amazonaws.com Neptune-loader trust.
- The MFA condition's behavior for role-chained or Identity Center sessions.
- Whether a service principal is caught by the vector bucket deny on `aws:PrincipalAccount`.
- Whether DynamoDB callers need kms:Decrypt with a customer-managed key.
- No plan output was available to me. Every point above comes from reading the code only.

VERDICT: REQUEST_CHANGES. Two major findings (IAM-1, IAM-2) and three minor (IAM-3, IAM-4, IAM-5). Owner for all fixes: infra-engineer. The IAM-1 residual and IAM-4 default need a human decision. These are security changes under docs/agents.md section 7.

NEXT GATE: the orchestrator routes IAM-1 to IAM-5 to infra-engineer. A fresh code-reviewer reviews the fix.
