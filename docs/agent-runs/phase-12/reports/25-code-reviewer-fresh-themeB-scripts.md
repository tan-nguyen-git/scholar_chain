# Report 25: code-reviewer, fresh full-diff review, theme B (scripts)

Source: verbatim model output of the code-reviewer subagent, assembled by the orchestrator. Handback number: 1. First line of the brief: "Phase 12 fresh full-diff review brief (code-reviewer)", theme B (`briefs/24-26-code-reviewer-fresh-full-review.md`). Timestamp: not recorded. Findings are the reviewer's claims from reading; the reviewer ran nothing and the orchestrator has not independently re-verified them.

---

STATUS: COMPLETE
OWNER: code-reviewer (S13)
THEME: B, scripts (fresh full-diff review, brief 24-26)
WORK ORDER: docs/agent-runs/phase-12/briefs/24-26-code-reviewer-fresh-full-review.md, theme B
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: none (reviewer has no Bash). No hook blocks happened.
TEST RESULTS: none pasted, and none apply to theme B. No script has been run by anyone (repairs.md:19, 45).
VALIDATION RESULTS: I observed none myself. repairs.md:15, 34, 47 records that the orchestrator saw `bash -n`, shellcheck and the classifier exit 0. I did not re-check that.

## Order of work
I formed findings B-01 to B-14 by reading code first. Only after that did I read review-findings.md, repairs.md, README "Accepted residuals" and "Limits and recorded review items" (infra/terraform/README.md:611-690), and the pass-6, 15, 17, 18 and 19 reports, to classify each finding.

## FILES READ
- /Users/roserobot456/Projects/scholar_chain/scripts/plan.sh (1-369)
- /Users/roserobot456/Projects/scholar_chain/scripts/deploy.sh (1-425)
- /Users/roserobot456/Projects/scholar_chain/scripts/rollback.sh (1-285)
- /Users/roserobot456/Projects/scholar_chain/scripts/smoke-test.sh (1-344)
- /Users/roserobot456/Projects/scholar_chain/scripts/run-bounded-pipeline.sh (1-559)
- /Users/roserobot456/Projects/scholar_chain/scripts/cleanup.sh (1-373)
- /Users/roserobot456/Projects/scholar_chain/scripts/lib/plan-classify.jq (1-84)
- Context:
  - /Users/roserobot456/Projects/scholar_chain/.gitignore
  - infra/terraform/modules/compute/main.tf (160-225)
  - modules/emr/main.tf (75-134)
  - environments/course/outputs.tf, variables.tf (parts)
  - resource-type and module greps over infra/terraform
  - modules/workflow (QueueUrl grep)
  - build.sbt (target and alias grep)
  - spec lines 1748-1871
- After my own findings: review-findings.md, repairs.md, README 611-690, reports 10, 15 (A-R5), 17, 18, 19 (grep).

## FINDINGS (ordered by severity; owner infra-engineer unless stated)

### B-01 | major | KNOWN-FIXED-BUT-PRESENT (S6-03) | deploy.sh:303, 311-319, 336-337
- **What happens:** without `--skip-build`, the script builds `scholarchain-services:local`, a name hard-coded in build.sbt:555. It then inspects, checks the architecture of, tags and pushes `SC_LOCAL_IMAGE`, which is `${SC_OPS_LOCAL_IMAGE:-scholarchain-services:local}`. The revision-label check (deploy.sh:307-309) runs only on the `--skip-build` path.
- **Failing input:** `SC_OPS_LOCAL_IMAGE=scholarchain-services:old scripts/deploy.sh --stage release --plan-file <p> --i-am-the-human-architect-and-approve-plan <sha256>`.
- **Impact:** a freshly built image is ignored. An image of unknown origin is pushed under the IMMUTABLE HEAD-SHA tag with no warning, and the release record claims HEAD. The header says "an image of unknown origin is refused rather than pushed under HEAD" (deploy.sh:305-306). That is false on this path, and a wrong image under that tag can never be replaced.
- **Fix:** on the build path, either refuse any `SC_OPS_LOCAL_IMAGE` other than `scholarchain-services:local`, or drop the variable. Alternatively, apply the same revision-label or image-ID check after the build.

### B-02 | minor | NEW | mask rules (plan.sh:121-126, same in all six scripts), with workflow/main.tf:85, 245, 260
- **What happens:** the mask covers ARNs, `.dkr.ecr.`, "account", `*_id` attributes and quoted standalone 12-digit values. It does not cover the SQS queue URL form `https://sqs.<region>.amazonaws.com/<account>/<name>`. That URL is:
  - the `aws_sqs_queue` id;
  - the `queue_url` of `aws_sqs_queue_redrive_allow_policy`;
  - embedded as `QueueUrl` in the `aws_sfn_state_machine` definition.
- **Failing input:** any plan that updates the state machine definition or the queues.
- **Impact (UNVERIFIED rendering):** Terraform plan output normally prints `id` and the changed definition JSON. If so, the account ID goes unmasked to the terminal and to the `.tfplan.log` under target/.
- **Fix:** add a rule `(amazonaws\.com/)[0-9]{12}(/)`.

### B-03 | minor | KNOWN-FIXED-BUT-PRESENT (S6-05, fixed for cleanup only) | plan.sh:193; deploy.sh:210; rollback.sh:159; smoke-test.sh:161; run-bounded-pipeline.sh:311
- **What happens:** `SC_OPS_TF_DIR` is pinned only in cleanup.sh:172-175. The other scripts accept any Terraform root.
- **Failing input:** `SC_OPS_TF_DIR=/other/root`. deploy.sh then reads that root's `compute` output and runs `ecs update-service` on that root's cluster and service (deploy.sh:285-290, 369). The clean-tree and HEAD checks still cover only this repository.
- **Impact:** bounded only by the caller-account check. S6-05's impact text named deploy, rollback and pipeline. This residual is not in the README's accepted list.
- **Fix:** apply the same `pwd -P` pin, or record it as an accepted residual.

### B-04 | minor | NEW | plan-classify.jq:31-32, 41
- **What happens:** the classifier defines stateful as losing "data, evidence or a protection". The list nevertheless omits `aws_budgets_budget` (the USD 25 alert), `aws_ebs_encryption_by_default` (account-wide; cleanup.sh:250-253 itself warns about this) and `aws_cloudwatch_metric_alarm`.
- **Failing input:** a plan that deletes the budget or flips `manage_ebs_encryption_by_default` from true to false.
- **Impact:** plan.sh and deploy.sh write `.meta` and hand the plan off with REFUSE-COUNT 0. Only HIGH-COST and SECURITY cues are printed, and neither of those matches these types.
- **Fix:** add these types, or a separate "PROTECTION-REMOVED" refusal.

### B-05 | minor | KNOWN (A-R5, open info, "not touched" per report 18:52, not in README) plus NEW types | plan-classify.jq:44
- **What happens:** `is_security` still misses `aws_default_security_group`, `aws_route`, `aws_subnet` and `aws_vpc_endpoint` (A-R5).
- **New in this review:** it also misses:
  - `aws_ecs_task_definition` (task and execution role, secret ARNs);
  - `aws_ecs_service` (`assign_public_ip`, network configuration);
  - `aws_s3_bucket_ownership_controls` (re-enabling ACLs);
  - `aws_emr_cluster` (service role, instance profile);
  - `aws_neptune_cluster` (IAM roles).
- **Impact:** a role or secret swap in the task definition shows no SECURITY-CHANGE note (plan.sh:306-308).

### B-06 | minor | NEW | deploy.sh:345-353, 413-414, 422
- **What happens:** `previous_release_sha` is the image tag the service runs when step 8 starts.
- **Failing input:** a retry of `--stage release` for the same commit after step 9 succeeded (for example, the step 10 waiter timed out). The service already runs the Terraform revision, so the previous revision equals the new one, and `previous_release_sha` equals HEAD.
- **Impact:** the record prints "PREVIOUS RELEASE SHA (rollback target): <HEAD>". rollback.sh with that SHA refuses (rollback.sh:219-221). The real rollback target, which the S17 entry gate requires, is not carried forward.
- **Fix:** if current equals new, take the previous SHA from the newest earlier release record, or refuse to overwrite it.

### B-07 | minor | KNOWN-FIXED-BUT-PRESENT (S6-02, narrow residual) | run-bounded-pipeline.sh:452
- **What happens:** the script runs `find target/modules/<id> -name <jar> | head -n 1`. That returns the first match in directory order, not the jar this build wrote.
- **Failing input:** a stale `scala-3.x/` directory left from an earlier `scalaVersion` holding a jar of the same name (target/ is ignored, so the tree is still clean).
- **Impact:** that stale jar can be uploaded as `artifacts/<HEAD>/` with `gitsha=HEAD`. Separately, if the directory is missing, `find` exits 1 under pipefail, so the script stops with ERR exit 1 instead of the documented refusal exit 2 (line 453).
- **Fix:** take the path from sbt, or require exactly one match newer than the build start.

### B-08 | minor | NEW | deploy.sh:234-236, 257, 274; plan.sh:195, 272-292; cleanup.sh:187, 270-299
- **What happens:** paths are used both as given and under `terraform -chdir`. Terraform resolves relative paths against the `-chdir` directory (UNVERIFIED offline, but documented behaviour).
- **Failing input 1:** a relative `--plan-file`. sha256 and `.meta` are read relative to the cwd, while `terraform show` and the printed human apply command resolve relative to `SC_TF_DIR`. The approved file and the inspected or applied file can differ. This is mitigated only because a `.tfplan` in the TF root is untracked, so the clean-tree step refuses it.
- **Failing input 2:** a relative `SC_OPS_PLAN_DIR`. `-out` writes inside the TF root, or plan.sh fails with exit 3.
- **Fix:** make both paths absolute right after argument parsing.

### B-09 | info | NEW | run-bounded-pipeline.sh:316-318, 529; also 283-288 and 233
- **What happens:** values with a leading zero pass `sc_is_uint` and the `[ ]` tests, which read them as decimal. `$(( ))` then reads them as octal.
- **Failing input:** `SC_OPS_POLL_SECONDS=010` counts 8 s per 10 s sleep, so the 14400 s wait cap becomes about 18000 s. `090` aborts the wait loop with an arithmetic error after the execution started: no final record and no cost reminder.
- **Also:** `--sample-size 007` goes to `--argjson` (jq acceptance UNVERIFIED).
- **Fix:** refuse a leading 0.

### B-10 | info | NEW | plan.sh:184; deploy.sh:201; rollback.sh:152; smoke-test.sh:149; run-bounded-pipeline.sh:304; cleanup.sh:158
- **What happens:** the repository root comes from the caller's cwd (`git rev-parse --show-toplevel`), not from the script's own location.
- **Failing input:** running `/path/A/scripts/deploy.sh` from inside clone B.
- **Impact:** the script checks B's tree, builds B, and uses B's classifier and TF root.
- **Fix:** derive the root from `BASH_SOURCE`, or refuse when the two differ.

### B-11 | info | NEW (TF_CLI_ARGS part KNOWN, R2 unscored) | plan.sh:319-331
- **What happens:** any `terraform output -json names` failure, with stderr discarded, is treated as "first apply", and the sticky-name check is skipped.
- **Failing input:** a selected non-default workspace (`TF_WORKSPACE`, or `.terraform/environment`, which is ignored) gives an empty state, so the check is silently skipped.
- **Also:** `TF_CLI_ARGS*` are not cleared (KNOWN).

### B-12 | info | NEW | plan-classify.jq:64-69
- **What happens:** the `forget` action (`removed` blocks) is not counted in COUNTS or TERRAFORM-STYLE.
- **Also:** a category token approves a replacement exactly like a delete. A Neptune "teardown" token also allows a cluster replace.
- **Impact:** equivalent data loss to what the human approved, but not what they were told.

### B-13 | info | NEW (ordering part KNOWN-ACCEPTED, S6-12) | plan.sh:282, 285; cleanup.sh:283-292
- **What happens:** the plan output is piped through `sed` into `tee`. BSD sed has no `-l` here, so it block-buffers into a pipe.
- **Impact:** plan output appears in chunks, not live. Buffered text is lost on SIGINT. The output is not hidden in the end.

### B-14 | info | NEW, UNVERIFIED | all scripts
- **What happens:** `AWS_PAGER` is not set to empty.
- **Impact:** stdout is a pipe, so the AWS CLI v2 pager probably does not start. Setting `AWS_PAGER=""` would guarantee "no interactive prompts" (spec 1850).

### Known items I re-checked in the code
- **KNOWN-ACCEPTED, as recorded:**
  - D7, printed apply text (deploy.sh:274, cleanup.sh:364): never executed.
  - S6-10, approval tokens prove the file, not the person.
  - `.meta` unsigned (a forged meta can carry tokens and skips plan.sh's sticky and account checks).
  - S6-11, S6-12, S6-13, S6-14.
  - Jar re-check race.
- **KNOWN-FIXED, and fixed in the code:**
  - S6-01 (deploy releases the Terraform revision; `ignore_changes` at compute/main.tf:222).
  - S6-04 and N-C1 (no SHA corruption; quoted and attribute rules present).
  - S6-07 (one classifier).
  - S6-08 (STARTED record, plus a record in the ERR path).
  - S6-09 (case-insensitive scheme scan, `/` required after the bucket, type check).
  - A-R4 and R2-1 (tfvars refusal on the real path).
  - R2-2 (`trap - ERR` in conditional substitutions).
  - N-C3 (404-only absent).
  - R2-6 (newline refusal).

## AREAS CHECKED WITH NO FINDING
- No script invokes the Terraform apply or destroy subcommand. The only terraform calls are version, init, validate, plan (including `-destroy` in cleanup step 2), show -json, output -json and state list.
- Strict mode and errtrace are on in all six scripts.
- Every refusal has its documented exit code (2, 3, 4, 5, 6, 7), and unexpected failures exit 1. Pipeline `||` capture keeps terraform's code under pipefail.
- Clean-tree refusal runs in every mutating script before any action. `*_override.tf` files are not gitignored, so they would show as dirty.
- HEAD is checked as 40 lowercase hex. The image tag equals HEAD; `latest` is refused. The plan's `services_image_tag` equals HEAD in deploy.
- Deployed-revision verification checks the service taskDefinition, the PRIMARY deployment, the image tag and the counts (deploy.sh:391-394, rollback.sh:258-261).
- Classifier on real shapes:
  - replace detected in both orders;
  - data-source `read` and `no-op` excluded;
  - `resource_drift` and `output_changes` correctly ignored for actions;
  - `module.emr["x"]` and `for_each` addresses handled;
  - Neptune and vector tokens fail closed when `before` attributes are missing;
  - REFUSE-COUNT defaults to refusal (`:-1`).
- cleanup.sh:
  - step 1 safeguard regex matches the real addresses (data_lake and dynamodb `this[...]`, neptune `this[0]`, vectors `this`, compute `services`);
  - step 2 lists state before the plan;
  - step 2 refuses creates;
  - step 2 cross-checks deletions against state.
- smoke-test.sh is read-only.
- The pipeline script never creates or scales a cluster. It checks the core baseline, rejects TASK groups and compares instance types. The cluster uses instance groups, not fleets (emr/main.tf:109-123).
- No secret values are printed. The ECR password goes only through a pipe.
- No script contains interactive `read` calls.
- bash 3.2 constructs used (`${!v}`, `$'\n'` in case, process substitution, no arrays or `[[`) are 3.2-compatible.

## UNVERIFIED POINTS
- How Terraform renders `id` and the definition JSON in plan text (B-02).
- `-chdir` relative-path resolution (B-08).
- jq handling of leading-zero `--argjson` (B-09).
- AWS CLI v2 pager behaviour on a non-TTY (B-14).
- Whether destroy plans list data sources (cleanup step 2 fails closed either way).
- The `terraform output` error and exit behaviour for a missing output (B-11).
- Whether ECS circuit-breaker rollback works onto a deregistered revision.
- S3 Vectors provider attribute names (`vector_bucket_name`).
- All AWS CLI error texts.
- All bash 3.2 runtime behaviour (nothing was run).

## VERDICT: REQUEST_CHANGES
B-01 is a major provenance defect in a path that a prior repair (S6-03) claims to close. Everything else is minor or info.

MANUAL ACTION REQUIRED: the human decides whether to authorize a repair for B-01 (and optionally B-02 to B-08) or to accept them and record them in the README.
BLOCKED-ON OWNER: none (all fixes are owned by infra-engineer).
BLOCKED-ON EVIDENCE: none.
NEXT GATE: an infra-engineer repair of B-01, then a fresh code-reviewer re-read.
