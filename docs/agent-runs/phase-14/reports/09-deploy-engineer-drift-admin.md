# 09 deploy-engineer: post-apply drift check, admin profile rerun

Source: final report as relayed to the orchestrator (hand-back message). Reproduced as received, with the harness indent removed. Not edited.

STATUS: COMPLETE
OWNER: deploy-engineer
WORK ORDER: Phase 14, S16, post-apply drift check rerun, admin profile, environment course (us-east-2). Human chat approval 2026-11-16: "Yes, use admin" (one plan-only run).

FILES CREATED: none in git. Log (untracked, under target/): /Users/roserobot456/Projects/scholar_chain/target/phase14-logs/plan-postapply-admin.log. Plan files written by plan.sh under /Users/roserobot456/Projects/scholar_chain/target/terraform-plans/: course-89b1ea545882b96448e9c334b8ed9cc650159e72-20261116T064450Z.tfplan, plus .log and .meta.
FILES MODIFIED: /Users/roserobot456/Projects/scholar_chain/reports/deployments/2026-11-16-plan-course-b0107b5.md (appended section "Post-apply drift check, admin profile rerun"). Not committed. `git status --porcelain` now shows only that file.

COMMANDS RUN:
- git status --porcelain (empty), git rev-parse HEAD, shasum -a 256 scripts/plan.sh
- AWS_PROFILE=scholarchain-admin SC_OPS_TF_VAR_FILE=<outside-repo tfvars path> ./scripts/plan.sh, stdout and stderr to the log above, then EXIT line appended
- grep/sed reads of the log (account IDs masked)
- Edit appends to the report

TEST RESULTS: no smoke test in scope (plan only).

VALIDATION RESULTS:
- Tree clean before the run. HEAD 89b1ea545882b96448e9c334b8ed9cc650159e72.
- scripts/plan.sh sha256 a0a9ccf6a4312a001d05116e6e9bfa476eb779d99abebb53faf64a0d45d3a3b5, equal to the registry.
- Exit code: 0. Final log lines: "SCHOLARCHAIN RESULT plan.sh OK exit=0" and "EXIT=0". Steps 1 to 9 all OK, no abort, and the s3vectors 403 did not recur.
- "terraform plan: changes present (exit 2)" (detailed exit code, handled as OK by plan.sh).
- Plan line: "Plan: 1 to add, 0 to change, 1 to destroy." plan.sh: "COUNTS create=0 update=0 delete=0 replace=1 forget=0", "REFUSE-COUNT 0".
- Every address in the plan: module.compute.aws_ecs_task_definition.services, replace (delete+create). Nothing else.
- Forcing attribute: container_definitions image tag b0107b54406217de8a3f2dd7011b48b22548dcab -> 89b1ea545882b96448e9c334b8ed9cc650159e72. Also shown in that replacement: empty mountPoints, systemControls and volumesFrom removed, and portMappings hostPort 8080 removed. Output change: compute.task_definition_arn.
- So the only entry is the aws_ecs_task_definition.services replacement, and it is driven by the image tag. No other add, change, replace or destroy, so no drift beyond it.
- plan.sh also printed "SECURITY-CHANGE module.compute.aws_ecs_task_definition.services actions=delete+create" and a human-security-review note. My reading (assumption): the classifier matched the task definition. No IAM, KMS, secret or security-group address is in the plan.
- The log contains 135 "Refreshing state" lines. That is a log-text count, not a state count.

ASSUMPTIONS:
- The replacement is an artifact of plan.sh pinning the image tag to HEAD (89b1ea5) while the released tag is b0107b5. Not verified.
- The removed empty lists and hostPort are probably provider normalization. Not verified.
- That the 89b1ea5 image tag is not in ECR is not verified.

What the result proves: the plan ran to completion under the admin profile, so every resource was evaluated. State matches configuration apart from the one listed entry.
What it does not prove: the 135 is not independently counted (it is inferred from the earlier 135-add plan, and the 135 "Refreshing state" lines are not a state count). It proves nothing about runtime behavior, because no HTTP check has run.

RISKS:
- The new .tfplan (sha256 0b2c77cb7694acd7f590eff255c3eca1e86c5875be52ab440e1ab93ff57c3292) is NOT an approved plan for apply. The earlier b4412d8 partial plan file is not approved either. plan.sh prints a ready-made deploy.sh command. Running it would replace the live task definition with the HEAD tag 89b1ea5, which is probably not an image that was released.
- The admin profile was used only for this one plan. The readonly profile still lacks s3vectors:ListTagsForResource. That gap is unchanged, and no policy was touched.

MANUAL ACTION REQUIRED: the human architect decides what to do about the task definition replacement. The options are to accept it as a tag-pin artifact, to run plan.sh with the released tag if the script supports that, or to apply nothing. The human also decides whether to add the s3vectors:ListTagsForResource permission to the readonly profile (a security change, infra-engineer to draft). Open items i to vi from the report stay pending.

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none. No hook blocked anything.
NEXT GATE: human review of this drift result and the report, then a commit of the appended report by an authorized party. I did not commit.
