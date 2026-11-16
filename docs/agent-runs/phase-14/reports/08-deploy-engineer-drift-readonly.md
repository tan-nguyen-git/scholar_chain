# 08 deploy-engineer: post-apply drift check, readonly profile (FAILED)

Source: final report as relayed to the orchestrator (hand-back message). Reproduced as received, with the harness indent removed. Not edited.

STATUS: FAILED (the drift check did not complete; no "no changes" result was obtained)
OWNER: deploy-engineer
WORK ORDER: Phase 14, S16, post-apply drift check and record update, env course (us-east-2)

FILES CREATED:
- /Users/roserobot456/Projects/scholar_chain/target/phase14-logs/plan-postapply.log (the plan output, ends with EXIT=3)
- plan.sh itself also wrote target/terraform-plans/course-b4412d8685475801e2ec428c91dd5d3822c3a446-20261116T064316Z.tfplan and .tfplan.log. There is no .tfplan.meta.

FILES MODIFIED:
- /Users/roserobot456/Projects/scholar_chain/reports/deployments/2026-11-16-plan-course-b0107b5.md. I appended "Post-apply drift check" and "Open items for the human architect" with the Edit tool. I used no heredoc. Nothing is committed.

COMMANDS RUN:
- `git status --porcelain`, `git rev-parse --short HEAD`, `shasum -a 256 scripts/plan.sh`, and `ls -la` on the tfvars file (existence and mode only).
- `AWS_PROFILE=scholarchain-readonly SC_OPS_TF_VAR_FILE=<outside-repo tfvars path> ./scripts/plan.sh`, with stdout and stderr redirected to the log above plus an `EXIT=$?` line.
- Read-only greps of the log. I did not read the tfvars contents. I ran no apply, no destroy, and no `terraform state` command.

TEST RESULTS: not applicable. Plan only. No smoke test was run.

VALIDATION RESULTS:
- `git status --porcelain` was empty. HEAD was b4412d8.
- The plan.sh sha256 was a0a9ccf6a4312a001d05116e6e9bfa476eb779d99abebb53faf64a0d45d3a3b5, which equals the registry.
- plan.sh steps 1 to 6 passed (preflight, clean-tree, source-sha, plan-inputs, init, validate).
- Step 7 failed: "SCHOLARCHAIN STEP 7/9 terraform-plan FAIL (plan.sh): terraform plan failed with exit code 1" and "SCHOLARCHAIN RESULT plan.sh FAIL exit=3". The log ends with EXIT=3.
- Terraform printed "Plan: 1 to add, 0 to change, 1 to destroy." This is a drift finding. Address: `module.compute.aws_ecs_task_definition.services must be replaced`.
  - The forcing attribute is container_definitions. The image tag changes from b0107b54406217de8a3f2dd7011b48b22548dcab to b4412d8685475801e2ec428c91dd5d3822c3a446.
  - The same diff also removes the empty `mountPoints`, `systemControls` and `volumesFrom` lists, and `portMappings[].hostPort = 8080`.
  - The output compute.task_definition_arn also changes.
  - No other address was listed.
- The error that aborted the plan: "Error: listing tags for S3 Vectors Vector Bucket (arn:aws:s3vectors:us-east-2:<acct>:bucket/scholarchain-course-vectors-...)" for module.vectors.aws_s3vectors_vector_bucket.this (modules/vectors/main.tf line 23). The cause is "AccessDeniedException ... user/scholarchain_readonly is not authorized to perform: s3vectors:ListTagsForResource".
- plan_exit_code: there is no .meta file, so none exists to report.
- State resource count: plan.sh prints none. The log has 129 "Refreshing state" lines. That is only my count of log lines, not a state count, and it does not equal 135. I did not count state.

ASSUMPTIONS (not verified):
- The task definition replacement probably comes from plan.sh pinning the image tag to HEAD (script lines 282 to 285). HEAD moved from b0107b5 to b4412d8 after the record commits, and the released image is tagged b0107b5. The removed empty lists and hostPort may be provider normalization.
- The 403 is probably a gap in the read-only profile policy. It is probably not a deployment fault.
- The partial .tfplan is probably unusable. I did not inspect it.

RISKS:
- State equals configuration is NOT confirmed. The plan aborted, so it may not have evaluated every resource.
- The 135 total is still inferred from the earlier plan and still not independently counted.
- A "no changes" result would have shown only that state equals configuration. It would not have confirmed the count or the runtime behavior.
- The partial plan, the task-definition diff and the read-only profile policy gap all need human triage.

MANUAL ACTION REQUIRED: the human architect decides the following. I made no ruling.
- Whether to grant `s3vectors:ListTagsForResource` to the read-only profile. This is a security change, and infra-engineer would draft it.
- How to treat the image-tag pin to HEAD versus the released tag.
- The six open items you listed, plus the new item (vii) for this failure. All are marked pending in the record.

BLOCKED-ON OWNER: human architect (read-only policy change, security decision). infra-engineer (draft the policy or tag-pin change if the human approves).

BLOCKED-ON EVIDENCE: /Users/roserobot456/Projects/scholar_chain/target/phase14-logs/plan-postapply.log, lines 236 to 292.

NEXT GATE: human triage of the 403 and the task-definition diff, then a rerun of plan.sh (plan only) to get a complete result.
