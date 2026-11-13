# Report 04: infra-engineer, step a4 (six operational scripts)

Source: verbatim model output of the infra-engineer subagent, assembled by the orchestrator. Handback number: 1. First line of the brief: "Phase 12 step a4 brief (infra-engineer)" (`briefs/04-infra-engineer-a4-scripts.md`). Timestamp: not recorded. This is the agent's claim; the orchestrator's own observations are in `command-output.md`.

---

STATUS: COMPLETE (the six scripts are written, and every check the brief allows was run and passed). There is one hook block and one conflict between the constitution and the brief, both under RISKS. They need the orchestrator and the human.
OWNER: infra-engineer
WORK ORDER: Phase 12 step a4, stage S14, brief /Users/roserobot456/Projects/scholar_chain/docs/agent-runs/phase-12/briefs/04-infra-engineer-a4-scripts.md, base commit d2a5f8c

FILES CREATED (each with the Write tool at its literal absolute path; none was run):
- /Users/roserobot456/Projects/scholar_chain/scripts/plan.sh
- /Users/roserobot456/Projects/scholar_chain/scripts/deploy.sh
- /Users/roserobot456/Projects/scholar_chain/scripts/rollback.sh
- /Users/roserobot456/Projects/scholar_chain/scripts/smoke-test.sh
- /Users/roserobot456/Projects/scholar_chain/scripts/run-bounded-pipeline.sh
- /Users/roserobot456/Projects/scholar_chain/scripts/cleanup.sh
- Log: /Users/roserobot456/Projects/scholar_chain/target/phase12-logs/a4-verify.log (two runs, with EXIT= lines)

FILES MODIFIED: none. `infra/`, `modules/`, constitutional files and `docs/agent-runs/**` were not touched. `git status --short` shows `?? docs/agent-runs/phase-12/`, `?? infra/` and `?? scripts/`. No .scala or .sbt file was touched.

COMMANDS RUN (outcomes as I saw them):
1. Read-only inspection: `ls`, `find infra`, `grep`, `sed -n` on the Terraform tree, `build.sbt`, docs and core `StableIds.scala`.
2. `/bin/bash -c` probe with `echo` and `false` only. It checked that an ERR trap does not fire inside `if x="$(cmd)"` under errtrace. Output: `else`, `e2`, `end`, and no TRAP line. Bash is 3.2.57.
3. Verify run 1: `bash -n` and `shellcheck` on each of the six scripts. All six `bash -n` gave EXIT=0. shellcheck gave EXIT=0 for plan, run-bounded-pipeline and cleanup, and EXIT=1 for the rest:
   - deploy.sh: SC2009 (info) on the ps|grep sbt check, and SC2016 (info)
   - rollback.sh and smoke-test.sh: SC2016 (info), from JMESPath backtick literals
4. Fixes: the JMESPath backtick literal became a raw-string literal `[?name=='services']` in double quotes. SC2009 got a `# shellcheck disable=SC2009`, because docs/agents.md section 16 rule 2 prescribes `ps -axo pid,command | grep "[j]ava.*sbt"` and not pgrep.
5. Verify run 2, appended to the log: all six `bash -n` EXIT=0 and all six `shellcheck` EXIT=0. `shellcheck --version` printed `version: 0.11.0`.
6. `chmod 755` on the six files: EXIT=0. `ls -l` shows `-rwxr-xr-x` for each.
7. A `grep -n -E '...'` to collect line numbers was BLOCKED by the hook (details under RISKS).
8. `git status --short`, `git log --oneline -1`: HEAD is d2a5f8c.

NOT RUN: any of the six scripts, terraform (no plan, init, validate or fmt in this step), aws, docker, sbt, tfsec.

TEST RESULTS: no sbt tests. Phase 12 changes no Scala or sbt source (decision 14).

VALIDATION RESULTS: in run 2 of the log, `bash -n` and `shellcheck` 0.11.0 both gave EXIT=0 for all six scripts.

HOW EACH SPEC REQUIREMENT IS MET. I cite by script and step name (each step prints `SCHOLARCHAIN STEP n/N <name> START|OK|FAIL (<script>)`), not by line number, because the hook blocked the grep that would have collected line numbers.
- Strict mode and no prompts: every script starts with `#!/usr/bin/env bash`, `set -euo pipefail` and `set -o errtrace`. There is no `read` or `select` builtin; `select(` only appears inside jq programs. Every `terraform init` and `plan` passes `-input=false`, `sbt` runs with `--batch`, and docker login uses `--password-stdin`.
- Fail loudly: every script has `trap 'sc_on_err "$?" "$LINENO" "$BASH_COMMAND"' ERR`. It prints the step, line, exit code and the command text, then `SCHOLARCHAIN RESULT <script> FAIL exit=<n>`.
- Step markers: one stable prefix, `SCHOLARCHAIN STEP n/N name START|OK|FAIL|SKIP (script)` plus `SCHOLARCHAIN RESULT`. smoke-test.sh also prints `CHECK <name> PASS|FAIL|SKIP`.
- Region: `SCHOLARCHAIN_AWS_REGION`, default `us-east-2`, validated, exported as AWS_REGION and passed to Terraform as `-var region=`.
- Profile: `SCHOLARCHAIN_AWS_PROFILE_VAR` names the variable that holds the profile (default `AWS_PROFILE`). The value is resolved indirectly and never printed (`sc_resolve_profile`).
- Account IDs: every script masks standalone 12-digit numbers in stdout and stderr (`exec > >(sc_mask_account) 2> >(...)`). ARNs are shown only as `family:revision` or a name. No `get-secret-value` call exists, and no endpoint is hardcoded.
- Dirty tree: the `clean-tree` step in every script except smoke-test.sh runs `git status --porcelain`, prints it, and exits 2 if anything is listed.
- Git SHA tags: plan.sh `source-sha` forces `TF_VAR_services_image_tag` to the 40-hex HEAD and refuses a different value. deploy.sh `push-image` tags `<repo>:<HEAD sha>` and refuses `latest`. rollback.sh requires a 40-hex `--previous-sha`.
- Verify the deployed revision:
  - deploy.sh `verify-revision` checks that the service taskDefinition equals the registered ARN, that the PRIMARY deployment equals it, that the image tag equals HEAD, and that running equals desired. Otherwise it exits 4.
  - rollback.sh does the same against the previous SHA.
  - smoke-test.sh `ecs-service-revision` checks the image tag against `--expect-sha`, which defaults to HEAD.
- Plan output is never hidden: plan.sh and cleanup.sh pipe `terraform plan ... 2>&1 | sc_mask_account | tee <log>`. There is no `-no-color` and no `/dev/null` on the plan. plan.sh `plan-summary` prints COUNTS, a Terraform-style `Plan:` line, and the `Plan:` line grepped from the log. It also prints STATEFUL-DESTROY-OR-REPLACE, SECURITY-CHANGE and HIGH-COST lines. The saved plan goes to `target/terraform-plans/course-<sha>-<utc>.tfplan` with a `.meta` file holding sha256, git_sha and region.
- deploy.sh approval guard: `--i-am-the-human-architect-and-approve-plan <sha256>` (or `SCHOLARCHAIN_APPROVE_PLAN_SHA256`) must equal the sha256 of the named plan file. The `.meta` git_sha and Region must match, and the plan's `services_image_tag` must equal HEAD. The guard also refuses `cleanup_mode=true` and any stateful delete or replace (steps `plan-approval` and `plan-safety`).
- rollback.sh: needs `--previous-sha` and the matching `--i-am-the-human-architect-and-approve-rollback`. The SHA must be a commit in the repository and the image must exist in ECR. It changes only the ECS service; no Terraform, no data operation, and the record says `data_operations=none`.
- cleanup.sh: needs `--i-am-the-human-architect-and-approve-cleanup course`, and only the environment `course` is accepted.
  - Step `list-state` prints the full `terraform state list` before anything else. Step `warnings` lists the STATEFUL addresses and warns about KMS-last ordering, the account-wide EBS setting, the secret recovery window and log groups.
  - `--step 1` plans `cleanup_mode=true` and refuses any delete or create.
  - `--step 2` requires the `data.cleanup_mode` output to be true, plans `-destroy`, and checks that every DELETE address is in the state list (exact `grep -vxF -f`).
- smoke-test.sh: only describe and list calls (plus `sts get-caller-identity`). It checks ECS, ECR, DynamoDB, S3 (`list-objects-v2 --max-keys 1`), S3 Vectors, the state machine and SQS, and optional Neptune and EMR. Step 10 always prints `CHECK http SKIP NOT RUN` with the loopback-bind reason, and the RESULT line carries `http_check=NOT_RUN`.
- run-bounded-pipeline.sh:
  - Required inputs: `--i-acknowledge-the-usd-25-budget`, and `--sample-size` within 1..100000 (`SC_MAX_SAMPLE`).
  - Timeout: at most 14400 s (`SC_MAX_TIMEOUT`), checked every 10 s or more.
  - EMR: refuses if the cluster is not enabled and prints a reminder to enable it, plan, have the human apply, and disable it afterwards. Step `baseline-capacity` refuses more CORE nodes than `SCHOLARCHAIN_EMR_CORE_BASELINE` (default 2, hard ceiling 4) and refuses any TASK group.
  - Spec bounds: 1 to 12 Hadoop stages, and S3 URIs must be in this environment's buckets.
  - Run id: in the core `run-<uuid4>` grammar. The script adds `run=<runId>` to each stage and refuses a different `run=`.
  - It writes a provenance JSON to `target/pipeline-runs/<runId>-<phase>.json` with runId, datasetId and datasetVersion, the sample size (declared, `sampleSizeVerified:false`), gitSha, execution name, cluster, jar, stages, times and status.
  - On timeout it does not stop the execution (exit 7).

ASSUMPTIONS (not observed):
- Any jar upload reuses the KMS-only bucket policy through `--sse aws:kms --sse-kms-key-id <env key>`.
- `aws s3vectors list-indexes` and its `.indexes[].indexName` output shape are UNVERIFIED offline.
- The `aws ecs wait services-stable` limit of about 10 minutes is remembered, not checked.
- Run id format is from StableIds.scala lines 209 and 826.
- deploy.sh builds the image with `sbt --batch dockerLocal` (`scholarchain-services:local`) unless `--skip-build`. With `--skip-build` it warns that it cannot prove the image matches HEAD.
- run-bounded-pipeline.sh uploads a jar it finds under `modules/<hadoop|spark>/target` and warns that it cannot prove that jar was built at HEAD.
- The pipeline-spec JSON format with `@RAW@`-style placeholders is my design. Real stage arguments must come from the stage owners, because docs/hadoop-jobs.md section 10 says no invocation was replayed.
- New task-definition revisions copy the current definition and its tags and change only the image.
- Scripts must be registered before anyone runs them. I did NOT add them to the registry: section 8 stays EMPTY. Registering them needs a constitutional diff by factory-engineer after human ratification.

RISKS:
1. HOOK BLOCK (evidence, verbatim). A read-only `grep -n -E '...' *.sh`, run to collect line numbers, was refused because its search pattern contained the apply and destroy command text:
   "PreToolUse:Bash hook error: [command hook 1]: BLOCKED by guard-dangerous [D1-terraform-apply-destroy]: terraform apply and terraform destroy are denied to every agent / Route: infra-engineer authors and plans. The human architect runs apply through the path in docs/agents.md section 7. / This is a floor invariant. No agent may waive it. Return BLOCKED-ON with this message as evidence."
   I did not rephrase the grep and did not use another tool to get the same lines; that is why the report cites step names instead of line numbers. Consequence for step b: a reviewer whose Bash or Grep search names those commands will hit the same D1 text match.
2. CONFLICT BETWEEN THE CONSTITUTION AND THE BRIEF, resolved toward the constitution; needs a human decision.
   - The brief says deploy.sh "applies ONLY a saved plan file", and cleanup.sh does "apply cleanup_mode=true then destroy".
   - docs/agents.md section 14 says "Scripts must not contain apply", sections 7 and 13 deny apply and destroy to every agent, and section 6 has deploy-engineer, an agent, executing these scripts.
   - So no script runs `terraform apply` or `terraform destroy`. deploy.sh `--stage infra` checks the approval token and prints the exact apply command for the human. `--stage release` only pushes the image and updates ECS. cleanup.sh only produces plans and prints the human's command.
   - The printed instruction text (`terraform -chdir=<dir> apply -input=false <plan>`) and some comments still contain the word "apply". If the human reads "contain" literally, that text must be reworded.
3. IAM gaps against a1 Terraform (not edited, per the brief):
   - deploy.sh and rollback.sh register task definitions with tags. The a1 deployment role has no `ecs:TagResource`, so tag-on-create may be refused.
   - No role exists for the pipeline operator (`states:StartExecution`, `states:DescribeExecution`, `emr:ListInstanceGroups`, S3 PutObject for jars), so a human profile is assumed.
4. In the release stage, `terraform output` needs readable state: local today, the remote backend later.
5. The account-ID mask also hides any other standalone 12-digit number in the output.
6. smoke-test.sh's S3 check needs `s3:ListBucket` on the read-only profile.

MANUAL ACTION REQUIRED:
- Before anyone runs these scripts, the human reviews them, decides RISK 2, and (if accepted) has factory-engineer register them in a constitutional diff.
- Plan review, cost review and the human apply cannot happen yet. No plan file exists: plan.sh was not run (decision 2, offline authoring). After the human approves a plan run, the plan will be at `target/terraform-plans/course-<sha>-<utc>.tfplan` with a `.meta` file, and the human applies it outside agent sessions in Phase 14.

BLOCKED-ON OWNER: none for the deliverable. For the follow-ups:
- orchestrator and human: RISK 1 and RISK 2
- infra-engineer, in a later repair step: IAM `ecs:TagResource` and the pipeline-operator role
- factory-engineer, after ratification: registry entries

BLOCKED-ON EVIDENCE: the verbatim D1 refusal text in RISK 1; docs/agents.md section 14 ("Scripts must not contain apply") for RISK 2.

NEXT GATE: step b, the read-only review by code-reviewer (pass 6, scripts, plus pass 3 on IAM). The orchestrator should check the result against /Users/roserobot456/Projects/scholar_chain/target/phase12-logs/a4-verify.log (run 2: all EXIT=0).
