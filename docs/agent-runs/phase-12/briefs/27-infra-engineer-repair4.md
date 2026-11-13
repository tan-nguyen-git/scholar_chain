# Phase 12 repair round 4 brief (infra-engineer)

Authorised by the human ("Yes, targeted repair", chat, 2026-11-13). Stage S14. Beyond the earlier two-round limit by explicit human decision. Source of findings: reports 24, 25, 26 (fresh independent reviews). Findings are reviewer claims from reading; verify each against the code before changing it, and say so in your report if one is wrong.

## Hard limits (unchanged)
- Offline only. No terraform apply, destroy or plan. No script is run. No AWS call. No credentials. Account ids stay variables.
- Write only inside infra/terraform/** and scripts/**. Do not edit .gitignore (build-engineer), docs/infrastructure.md or the root README (documentation-engineer), or any Scala/sbt file.
- Never write `rm`. Literal absolute paths. No `$VAR` write targets. Avoid the words for the apply and destroy commands in Bash or Grep patterns. A hook block is evidence: report it verbatim, do not rephrase.
- Scripts must not run the apply. The registry stays EMPTY.
- Run `terraform fmt -check -recursive`, `terraform validate`, `bash -n` and shellcheck on the six scripts when done, and report observed output separately from claims. No sbt.

## Fix list

### Scripts (major first)
- B-01 (major) deploy.sh:303, 311-319, 336-337. On the build path refuse any `SC_OPS_LOCAL_IMAGE` other than `scholarchain-services:local` (or drop the variable), and make the header claim true. Keep the revision-label check on the skip-build path.
- B-02 add mask rule for `amazonaws.com/<12 digits>/` (SQS queue URL) in all six scripts.
- B-03 pin `SC_OPS_TF_DIR` with the same `pwd -P` rule as cleanup.sh in plan, deploy, rollback, smoke-test and run-bounded-pipeline, or refuse a value other than the repository's own root.
- B-04 add `aws_budgets_budget`, `aws_ebs_encryption_by_default`, `aws_cloudwatch_metric_alarm` to the classifier (stateful or a separate PROTECTION-REMOVED refusal). Keep one classifier.
- B-05 extend `is_security` with `aws_default_security_group`, `aws_route`, `aws_subnet`, `aws_vpc_endpoint`, `aws_ecs_task_definition`, `aws_ecs_service`, `aws_s3_bucket_ownership_controls`, `aws_emr_cluster`, `aws_neptune_cluster`.
- B-06 deploy.sh:345-353, 413-414, 422: when current equals new, do not print HEAD as the rollback target; take it from the newest earlier release record or refuse to overwrite it.
- B-07 run-bounded-pipeline.sh:452: require exactly one jar match and newer than the build start (or take the path from sbt); a missing directory must give the documented exit 2, not ERR exit 1.
- B-08 make `--plan-file` and `SC_OPS_PLAN_DIR` absolute right after argument parsing in plan, deploy, cleanup.
- A3-2 (script half) refuse an `SC_OPS_PLAN_DIR` inside the repository other than under `target/`, in plan.sh and cleanup.sh. (build-engineer adds the `.gitignore` half.)
- Info items, only if small and safe: B-09 refuse a leading zero in numeric inputs; B-10 derive the repository root from `BASH_SOURCE` or refuse when it differs from the cwd's; B-11 do not treat every `terraform output` failure as first apply; B-12 count `forget` actions in COUNTS; B-14 set `AWS_PAGER=""`. B-13 (sed buffering): record only. Say which you did and which you recorded.

### Terraform
- A3-1 (security change, flag for human review) deny the EMR instance role writes to `<curated>/artifacts/*` and preferably `logs/v1/*`, or scope its writes to output prefixes; and verify the jar by content (S3 `ChecksumSHA256`) rather than user metadata in run-bounded-pipeline.sh, or record clearly why not.
- A3-3 (security change, flag) add `ecs:TagResource` on `task-definition/<prefix>-services:*` with `ecs:CreateAction = RegisterTaskDefinition` to the deployment role, or change rollback to register without tags.
- A3-4 mark `budget_alert_emails` `sensitive = true` in both declarations; check that outputs and scripts still work.
- A3-5 record A-R6 and A-R7 in README "Limits"; optional account check on trusted principal ARNs.
- A3-6 add an `aws:PrincipalAccount` or `aws:ResourceAccount` policy to interface endpoints, or reword the README sentence at 154-156.
- A3-7 record as residual (or validate `spark.args` in CheckInput).
- C-1 correct the false "smallest CPU that pairs with 1024 MiB" comments (course/variables.tf:509, compute/variables.tf:84-85) or justify 512 on load grounds.
- C-2 validate the Fargate CPU and memory pair (map of allowed memory per CPU).
- C-3 label the Neptune and Fargate hours in the README worst-case table ASSUMED (chosen window), not code bounds.
- C-4 reword workflow/variables.tf:48-50 as conditional and UNVERIFIED; correct 1.44 to about 1.49.
- C-5 make the two example placeholders (`name_suffix`, `budget_alert_emails`) fail validation.
- C-6 state the 7-day noncurrent-version window for raw (or exempt raw); fix the README "never expire" wording.
- C-11 add to README "Runtime compute" that the services Main wires only in-memory backends.
- Also the info items B-12/A3-5 above, and record any item you do not fix in README "Limits and recorded review items".

## Report contract
Use the standard report (STATUS, OWNER, FILES MODIFIED, COMMANDS RUN with observed output, per-finding table: id, fixed / recorded / disputed, file and line, ASSUMPTIONS, RISKS, MANUAL ACTION REQUIRED listing every security change for the human, BLOCKED-ON). Do not claim a behaviour you did not observe.
