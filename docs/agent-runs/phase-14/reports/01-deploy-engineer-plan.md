# 01 deploy-engineer: plan.sh at b338593

Source: final report as relayed to the orchestrator (hand-back message). Reproduced as received, with the harness indent removed. Not edited.

STATUS: COMPLETE
OWNER: deploy-engineer
WORK ORDER: Phase 14, S16, plan step only, environment course (us-east-2)

FILES CREATED:
- /Users/roserobot456/Projects/scholar_chain/reports/deployments/2026-11-15-plan-course-b338593.md (deployment record). It is untracked, so `git status` now shows `?? reports/deployments/`.
- Under target/, which is not committed:
  - plan-run-s16.log: raw run log.
  - plan-run-s16.clean.log: the same log with ANSI codes stripped.
  - terraform-plans/course-b338593ffe291d94865cc797ae9f45ab64b0d29e-20261116T014819Z.tfplan, plus .tfplan.meta and .tfplan.log.
FILES MODIFIED: none

COMMANDS RUN:
- `git status --porcelain` printed nothing, so the tree was clean.
- `git rev-parse HEAD` returned b338593ffe291d94865cc797ae9f45ab64b0d29e.
- `shasum -a 256 scripts/plan.sh` returned a0a9ccf6a4312a001d05116e6e9bfa476eb779d99abebb53faf64a0d45d3a3b5, which matches the registry.
- Run command: `AWS_PROFILE=<scholarchain-readonly> SC_OPS_TF_VAR_FILE=<literal absolute path outside repo> ./scripts/plan.sh 2>&1 | tee target/plan-run-s16.log`
  - Env var names: AWS_PROFILE and SC_OPS_TF_VAR_FILE. I did not read the tfvars file.
  - Profile used: scholarchain-readonly. The plan.sh header doesn't name a profile. It reads AWS_PROFILE, so I followed your fallback.
- Read-only greps and shasum on the log and plan file.
- No apply or destroy was run.

TEST RESULTS: smoke test not applicable (plan only, nothing deployed).

VALIDATION RESULTS (observed):
- Tree clean before the run. HEAD is b338593ffe291d94865cc797ae9f45ab64b0d29e.
- Script hash matches the registry.
- Exit code 0. Final line: `SCHOLARCHAIN RESULT plan.sh OK exit=0`. Steps 1/9 to 9/9 all reported OK.
- `Plan: 135 to add, 0 to change, 0 to destroy.`
- `COUNTS create=135 update=0 delete=0 replace=0 forget=0`, `REFUSE-COUNT 0`.
- Saved plan: /Users/roserobot456/Projects/scholar_chain/target/terraform-plans/course-b338593ffe291d94865cc797ae9f45ab64b0d29e-20261116T014819Z.tfplan
- Plan sha256: 17871a99a4b48c6fbde5ad90b584eecfabbd5c7c6f18aaedbff7983c2d84ed3d. I recomputed it with shasum and got the same value.
- Resources to create, by type (135):
  - Network and security groups: aws_vpc_security_group_egress_rule 13; aws_vpc_security_group_ingress_rule 8; aws_subnet 6; aws_security_group 6; aws_route_table_association 6; aws_route_table 3; aws_vpc_endpoint 2; one each of aws_vpc, aws_route, aws_internet_gateway, aws_default_security_group.
  - IAM: aws_iam_role_policy 8; aws_iam_role 8; one each of aws_iam_role_policy_attachment, aws_iam_instance_profile.
  - Storage: aws_dynamodb_table 9; aws_s3_bucket 4. Each bucket also has versioning, SSE, public access block, policy, ownership controls and lifecycle, 4 of each.
  - S3 Vectors: aws_s3vectors_index 5; one each of aws_s3vectors_vector_bucket, aws_s3vectors_vector_bucket_policy.
  - Observability and messaging: aws_cloudwatch_metric_alarm 6; aws_cloudwatch_log_group 2; aws_sqs_queue 2; one each of aws_cloudwatch_dashboard, aws_sqs_queue_redrive_allow_policy.
  - Secrets: aws_secretsmanager_secret 3; one each of aws_kms_key, aws_kms_alias.
  - Compute and workflow: one each of aws_ecs_cluster, aws_ecs_cluster_capacity_providers, aws_ecs_task_definition, aws_ecs_service, aws_ecr_repository, aws_ecr_lifecycle_policy, aws_sfn_state_machine, aws_budgets_budget.
- Destroy, replace or update entries: none (grep for destroyed, replaced and updated found nothing).
- Neptune and EMR: there is no Neptune cluster and no EMR cluster in the plan, so no flag was turned on. The only EMR items are IAM (module.identity: emr_instance role, instance profile and policy, emr_service role, passrole policy and a managed policy attachment). I read this from resource names. I did not inspect the tfvars.
- ECS service `aws_ecs_service.services` is created with `desired_count = 0`.
- Warnings printed by the script:
  - `SECURITY-CHANGE` entries for IAM, KMS, secrets, security groups and policies. The script says human security review is required (section 7).
  - `HIGH-COST` flags on aws_ecs_service.services and the dynamodb and s3 aws_vpc_endpoint resources.
  - `sticky names: no applied names output (assumed first apply, exit 1; a failure for another reason is not told apart: UNVERIFIED error text); nothing to compare`.
- The plan output warns with "will be read during apply" for some data sources. I did not check whether any other Terraform warnings are in the log.

ASSUMPTIONS:
- The readonly profile was enough for plan. This is inferred from the exit 0, not separately verified.
- The "first apply" reading of the sticky-names note is the script's own assumption.
- The VPC endpoints are gateway type (no hourly charge). Not verified.

RISKS:
- The script masks account IDs only in account contexts. A grep of the cleaned log found 3 lines with a 12-digit run. I did not inspect them, so they may be timestamps or similar. Check before sharing target/plan-run-s16.log. The saved .tfplan binary is unmasked. Neither is committed, and the deployment record contains no account ID.
- The plan creates IAM roles, KMS, secrets and security groups, so human security review is required.
- The plan was never applied, and cloud behavior beyond this plan is still UNVERIFIED (registry R2).

MANUAL ACTION REQUIRED:
- The human architect reviews the plan, its cost and the security changes. If approved, the human runs `scripts/deploy.sh --stage infra --plan-file <path above> --i-am-the-human-architect-and-approve-plan 17871a99a4b48c6fbde5ad90b584eecfabbd5c7c6f18aaedbff7983c2d84ed3d`. I did not run it.
- Commit reports/deployments/ if it should be kept. The tree is no longer clean because of it, and deploy.sh may refuse a dirty tree.

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none. No hook block occurred.
NEXT GATE: human architect plan, cost and security approval, then the deploy step (S16) with a clean tree at b338593.
