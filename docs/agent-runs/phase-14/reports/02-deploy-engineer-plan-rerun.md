# 02 deploy-engineer: plan.sh rerun at b0107b5

Source: final report as relayed to the orchestrator (hand-back message). Reproduced as received, with the harness indent removed. Not edited.

STATUS: COMPLETE (plan run succeeded; one optional comparison step was blocked by a hook, see BLOCKED-ON EVIDENCE)
OWNER: deploy-engineer
WORK ORDER: Phase 14, S16 plan step rerun, env course (us-east-2)
FILES CREATED: /Users/roserobot456/Projects/scholar_chain/reports/deployments/2026-11-16-plan-course-b0107b5.md (not committed). Run log: /Users/roserobot456/Projects/scholar_chain/target/phase14-plan-rerun.log. Plan files under target/terraform-plans/.
FILES MODIFIED: none (the b338593 record is untouched)

COMMANDS RUN:
- git status --porcelain: empty. git rev-parse HEAD: b0107b54406217de8a3f2dd7011b48b22548dcab
- shasum -a 256 scripts/plan.sh
- AWS_PROFILE=<scholarchain-readonly> SC_OPS_TF_VAR_FILE=<literal absolute path to the outside-repo tfvars> ./scripts/plan.sh > target/phase14-plan-rerun.log 2>&1 (exit code 0). The tfvars contents were not read.
- read-only grep, sed and awk over the log, and shasum of the plan file

TEST RESULTS: not applicable (plan only, no deploy, no smoke test)

VALIDATION RESULTS (observed):
- Tree clean before the run. HEAD = b0107b54406217de8a3f2dd7011b48b22548dcab (b0107b5).
- plan.sh sha256 = a0a9ccf6a4312a001d05116e6e9bfa476eb779d99abebb53faf64a0d45d3a3b5, equal to the registry value.
- "SCHOLARCHAIN RESULT plan.sh OK exit=0"; steps 1 to 9 OK.
- "Plan: 135 to add, 0 to change, 0 to destroy."
- "COUNTS create=135 update=0 delete=0 replace=0 forget=0"; "REFUSE-COUNT 0"
- New plan file: /Users/roserobot456/Projects/scholar_chain/target/terraform-plans/course-b0107b54406217de8a3f2dd7011b48b22548dcab-20261116T061842Z.tfplan
- Plan sha256, recomputed with shasum and equal to the value plan.sh printed: acedd2c035c3eb52195da2ab03e411088e196f9980cef9590820696f9ecab64a
- .meta: git_sha=b0107b54406217de8a3f2dd7011b48b22548dcab, region=us-east-2, plan_exit_code=2, approved_neptune_teardown= (empty), approved_vector_rebuild= (empty)
- Comparison to the earlier plan: same 135 adds. Per-type counts from the new log (13 egress rules, 9 dynamodb tables, 8 ingress rules, 8 iam roles, 8 iam role policies, 6 subnets, 6 security groups, 4 s3 buckets with 4 each of 6 sub-resource types, 5 s3vectors indexes, and so on) match the by-type list in the b338593 record. No type difference seen. The plan sha256 differs, as expected for a new commit and image tag. A per-address diff was not completed (see below).
- Neptune and EMR: no Neptune cluster or EMR cluster in the plan. No change, destroy or replace. The stop condition was not triggered.
- Warnings: 0 (case-insensitive "warning" count in the log). Script notes: "sticky names: no applied names output (assumed first apply)"; IAM, KMS, secret and security-group changes need human security review; HIGH-COST flagged for aws_ecs_service.services and the two aws_vpc_endpoint resources (dynamodb, s3).
- Account IDs masked.

ASSUMPTIONS:
- The earlier plan's by-type list is taken from the b338593 record, not recomputed from its plan.
- Gateway type of the VPC endpoints is not checked.
- The sticky-names note rests on the script's own text; the first-apply reading is the script's assumption.

RISKS: HEAD will move when the orchestrator commits the new record. deploy.sh requires .meta git_sha to equal HEAD, so committing the record changes HEAD and stales this plan again. The orchestrator should decide how to handle that. Examples are to not commit the record before deploy, or to accept that the record-only commit requires another rerun. I did not decide this.

MANUAL ACTION REQUIRED: human architect reviews the plan and cost, including the security-change items. The approval command is printed by plan.sh and is not run by me. Apply stays with the human.

BLOCKED-ON OWNER: none for the plan. Informational: one of my read-only diff commands was refused by a hook.
BLOCKED-ON EVIDENCE: my comparison command wrote scratch files using $NAME redirect targets. The hook returned: "BLOCKED by guard-dangerous [D8-constitution-bash-write]: a Bash write to a constitutional file is allowed only for factory-engineer. Route: factory-engineer, through the orchestrator, after human ratification and a session restart. This is a floor invariant. No agent may waive it. Return BLOCKED-ON with this message as evidence." I did not retry the write or rephrase it. I only ran a read-only per-type count, which does not write files. The per-address diff of the two plan logs was therefore not done.

NEXT GATE: the human architect reviews the plan and cost and approves it. The orchestrator then handles the record commit (see RISKS) before any S16 deploy. The deploy needs a registered script, clean tree, HEAD equal to the .meta git_sha, and the human approval flag.
