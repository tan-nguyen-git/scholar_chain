# Report 10: code-reviewer, pass 6 (scripts)

Source: verbatim model output of the code-reviewer subagent, assembled by the orchestrator. Handback number: 1. First line of the brief: "Phase 12 step b brief: eight read-only review passes (code-reviewer)", pass 6 (`briefs/05-12-code-reviewer-passes.md`). Timestamp: not recorded. Findings are the reviewer's claims from reading; none was verified by the orchestrator yet, and the reviewer ran nothing.

---

STATUS: COMPLETE
OWNER: code-reviewer
PASS: 6, Scripts (Phase 12 step b, stage S13, base commit d2a5f8c)
WORK ORDER: /Users/roserobot456/Projects/scholar_chain/docs/agent-runs/phase-12/briefs/05-12-code-reviewer-passes.md, pass 6
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: none (reviewer has no Bash). No hook block occurred during this review.

FILES READ (all six scripts read in full)
- /Users/roserobot456/Projects/scholar_chain/scripts/plan.sh (1-262)
- /Users/roserobot456/Projects/scholar_chain/scripts/deploy.sh (1-379)
- /Users/roserobot456/Projects/scholar_chain/scripts/rollback.sh (1-267)
- /Users/roserobot456/Projects/scholar_chain/scripts/smoke-test.sh (1-327)
- /Users/roserobot456/Projects/scholar_chain/scripts/cleanup.sh (1-287)
- /Users/roserobot456/Projects/scholar_chain/scripts/run-bounded-pipeline.sh (1-405)
- Context: infra/terraform/environments/course/{outputs.tf, backend.tf, variables.tf (parts), main.tf (grep)}, modules/compute/{main.tf 20-220, outputs.tf}, modules/emr/main.tf 60-117, modules/workflow (grep), /Users/roserobot456/Projects/scholar_chain/.gitignore, build.sbt (grep), briefs/04, reports/04, command-output.md (a4 section).

TEST RESULTS: no sbt tests apply. Phase 12 changes no Scala or sbt source.
VALIDATION RESULTS: quoted from command-output.md lines 72-83, which the orchestrator observed:
"bash -n plan EXIT=0 / shellcheck plan EXIT=0 / bash -n deploy EXIT=0 / shellcheck deploy EXIT=0 / bash -n rollback EXIT=0 / shellcheck rollback EXIT=0 / bash -n smoke-test EXIT=0 / shellcheck smoke-test EXIT=0 / bash -n run-bounded-pipeline EXIT=0 / shellcheck run-bounded-pipeline EXIT=0 / bash -n cleanup EXIT=0 / shellcheck cleanup EXIT=0"
None of the scripts has been run, so no runtime behaviour is verified.

FINDINGS (ordered by severity)

S6-01 | major | deploy.sh:299-318, with modules/compute/main.tf:134,179,187,213-218
- What happens: the release stage clones the revision the ECS service runs now and changes only the image. Terraform's own new revision is never deployed. compute/main.tf:217 sets `ignore_changes = [task_definition]`, so after the first release, changes Terraform makes to the container definition never reach the service. That covers environment variables, secrets (including the new third-secret injection), cpu and memory, roles, and runtimePlatform.
- Failing input: commit B adds a key to `local.services_environment` or `local.services_secrets`, or changes `services_cpu_architecture`. plan.sh runs, the human applies, and Terraform registers revision N+1 with the new settings and image B. The service stays on N. deploy.sh step 8 reads `services[0].taskDefinition` (N) and registers N+2, which is N's old settings plus image B. Step 11 checks only the ARN, the image tag and the counts, so it passes.
- Impact: security and configuration changes are silently not deployed, and the release record claims a release of commit B. On an architecture change, the image check at line 275 compares against the Terraform output, but the new revision keeps the old runtimePlatform. Tasks can then fail, and the circuit breaker rolls back.
- Owner: infra-engineer.
- Fix: base the release on the Terraform-managed revision, either by exporting its ARN (an ARN only, no secret) or by describing the latest ACTIVE revision of the family. Verify that its image tag equals HEAD, then update the service to it. Alternatively, diff the environment, secrets, cpu, memory, roles and runtimePlatform between the Terraform revision and the cloned one, and refuse on any difference.

S6-02 | major (provenance, CLAUDE.md "Tests and provenance") | run-bounded-pipeline.sh:296-304, 379
- What happens: if the jar is not in S3, the script uploads whatever jar `find` returns first under `modules/<m>/target`, under the key `artifacts/<HEAD SHA>/`, with only a warning. Later runs see the object as present (line 296) and never warn again.
- Failing input: build the jars at commit A, then commit B. `target/` is ignored (.gitignore:2), so the tree is clean and the run passes. The jar built from A is uploaded as `artifacts/<B>/...`, and the provenance record states `gitSha=B`, `jar=.../<B>/...`.
- Impact: a permanent, unprovable SHA-to-code mapping for every run on that SHA.
- Owner: infra-engineer.
- Fix: either build the jar in the script (`sbt --batch packageJobs` behind the same one-sbt check deploy.sh uses at line 268), or record the jar's sha256 in the provenance record and as S3 object metadata and refuse a mismatch on reuse.

S6-03 | minor | deploy.sh:264-265, 290-291
- What happens: `--skip-build` tags an arbitrary local image with the HEAD SHA and pushes it to an IMMUTABLE tag (compute/main.tf:33), with only a warning. A wrong image under that SHA can never be replaced.
- Failing input: an old `scholarchain-services:local` image plus `--skip-build`.
- Impact: this falsifies the "deployed revision is exactly the commit" claim at compute/main.tf:31-32. packaging has no revision LABEL (grep found no LABEL or ARG), so nothing can be checked.
- Owner: infra-engineer (build-engineer if a Dockerfile revision label is chosen).
- Fix: refuse `--skip-build` unless the image carries a revision label equal to HEAD.

S6-04 | minor | plan.sh:79,82,256,259; deploy.sh:91,94,237,376; and the same mask in rollback.sh, smoke-test.sh, cleanup.sh and run-bounded-pipeline.sh
- What happens: the account mask rewrites every 12-digit run of decimal digits that has no digit on either side, including runs inside hex SHAs and sha256 values.
- Failing input: a sha256 containing `...ab123456789012cd...` prints as `ab<account>cd` in the approval command at plan.sh:259. A git SHA in the plan path, or the "PREVIOUS RELEASE SHA (rollback target)" at deploy.sh:376, can be corrupted the same way. My estimate, not observed: about 3% of sha256 values and about 1.6% of git SHAs.
- Impact: this fails safe, because deploy.sh and rollback.sh refuse a mismatched token or a non-hex value. But the human gets an unusable command. The `.meta` and release-record files are written by redirect and are not masked, so the true values exist on disk.
- Owner: infra-engineer.
- Fix: mask only account-ID contexts, such as `arn:aws[^:]*:[^:]*:[^:]*:[0-9]{12}:` and `^[0-9]{12}\.dkr\.ecr\.`, or print token lines outside the mask.

S6-05 | minor | cleanup.sh:144-146,163,257-261; deploy.sh:117-121,175; rollback.sh:90-94,141; run-bounded-pipeline.sh:125-129,213; plan.sh has no caller check
- What happens: these scripts are not bound to one environment or account. `SCHOLARCHAIN_TF_DIR` may point at any Terraform root. Account checking is advisory: it only warns when `TF_VAR_allowed_account_ids` is unset, and cleanup.sh does not even warn.
- Failing input: `SCHOLARCHAIN_TF_DIR=/path/other-root scripts/cleanup.sh --step 2 --i-am-the-human-architect-and-approve-cleanup course` passes the "only course" refusal at line 163, because that check reads `SCHOLARCHAIN_ENVIRONMENT`, not the root. The "every planned deletion is in this environment's state" check at lines 257-261 is tautological, because a destroy plan only covers the root's own state. deploy, rollback and run-bounded-pipeline likewise act on whatever cluster, service and buckets that root outputs.
- Impact: the stated guarantees ("a persistent environment is refused", "never touches any resource not in this environment's state") are weaker than written. The scripts themselves never run apply.
- Owner: infra-engineer.
- Fix: refuse a `SCHOLARCHAIN_TF_DIR` outside `<repo>/infra/terraform/environments/course` for cleanup. Make `TF_VAR_allowed_account_ids` mandatory for every mutating stage (deploy release, rollback, run-bounded-pipeline, cleanup).

S6-06 | minor | deploy.sh:236, cleanup.sh:279 (also the comments at deploy.sh:10, cleanup.sh:10, and `-destroy` at cleanup.sh:213)
- What happens: the scripts print the literal apply command text for the human. I verified that no script executes Terraform apply or destroy. The only terraform subcommands invoked are version, init, validate, plan (including `plan -destroy`), show -json, output -json and state list.
- Impact: this conflicts with a literal reading of docs/agents.md section 14, "Scripts must not contain apply". The author already raised this as RISK 2 in report 04.
- Owner: human (interpretation), then infra-engineer to reword if the literal reading stands.

S6-07 | minor | deploy.sh:300-306 versus deploy.sh:218-221 (no evidence gap; this is a consistency defect)
- What happens: the plan-safety stateful regex in deploy.sh omits `cloudwatch_log_group`, which plan.sh:215 treats as stateful.
- Failing input: a plan that destroys `module.compute.aws_cloudwatch_log_group.services`. plan.sh flags it STATEFUL-DESTROY-OR-REPLACE, but deploy.sh accepts it (stateful_deletes=0).
- Impact: evidence logs can be lost through the deploy path.
- Owner: infra-engineer.
- Fix: use one shared regex in both scripts.

S6-08 | minor | run-bounded-pipeline.sh:351,360-365,370-385
- What happens: once the execution has started, a transient `describe-execution` failure at line 363 fires the ERR trap (exit 1) before step 10. No provenance record is written for a run that is still spending.
- Owner: infra-engineer.
- Fix: write a partial record immediately after start-execution, or in the ERR handler once `SC_EXEC_ARN` is set.

S6-09 | minor | run-bounded-pipeline.sh:335-340, 273-280
- What happens: the foreign-bucket scan matches only lowercase `s3://` and `s3a://`. `s3n://other-bucket/x` or `S3://other/x` pass. The baseline check counts CORE nodes and TASK groups but does not check instance types (it only prints them at line 275).
- Impact: whether a foreign URI can actually be read depends on the EMR role's S3 scope (UNVERIFIED, pass 1).
- Owner: infra-engineer.
- Fix: scan case-insensitively for any `*://` scheme and refuse all URIs outside the four buckets. Compare instance types to the Terraform `emr.capacity` output.

S6-10 | info | deploy.sh:155,202 and plan.sh:256-259; rollback.sh:113-127
- The approval tokens prove file identity, not human identity. Anyone holding the plan.sh output can supply the deploy token. The rollback token is the same SHA typed twice.
- The real human gate is the settings ask list for `./scripts/` and the empty registry (docs/agents.md sections 8 and 10).
- Owner: orchestrator or human, to note in the final report. No code change is strictly required.

S6-11 | info | deploy.sh:317, rollback.sh:213, compute/main.tf:217
- Revisions registered by the scripts are outside Terraform state. The cleanup destroy plan deregisters only Terraform's own revision, so script-registered revisions remain after cleanup. Cost is ASSUMED to be zero.
- Owner: infra-engineer (document it, or deregister in a listed cleanup step handed to the human).

S6-12 | info | plan.sh:82, deploy.sh:94, rollback.sh:75, smoke-test.sh:86, cleanup.sh:89, run-bounded-pipeline.sh:110
- Stdout and stderr go through two separate `sed` process substitutions, and bash does not wait for them.
- In a combined log, FAIL and RESULT lines (stderr) can be reordered against STEP lines (stdout). They can also land after a caller's `EXIT=` line (docs/agents.md section 16 rule 3).
- Fix: `exec > >(mask) 2>&1`, or route both streams through one filter.

S6-13 | info | deploy.sh:271 (and errtrace in command substitutions generally)
- With `set -o errtrace`, a failure inside `( cd ... && sbt ... )` fires the ERR trap in the subshell and again in the parent. The output then has two `SCHOLARCHAIN RESULT ... FAIL` lines. This is cosmetic.

S6-14 | info | run-bounded-pipeline.sh:183-186, 309-321, 382
- `--sample-size` is validated but never passed to the execution, so the "hard maximum" bounds nothing at run time.
- This is disclosed honestly at lines 19-20 and in `sampleSizeVerified: false`. The final report must not call it an enforced bound.

AREAS CHECKED WITH NO FINDING (OBSERVED in the files)
- Strict mode: all six have `#!/usr/bin/env bash`, `set -euo pipefail` and `set -o errtrace` (plan.sh:1,40-41; deploy.sh:1,54-55; rollback.sh:1,35-36; smoke-test.sh:1,37-38; cleanup.sh:1,51-52; run-bounded-pipeline.sh:1,68-69).
- ERR traps print the step, line, exit code and command text (`sc_on_err` in each). `$BASH_COMMAND` is the unexpanded text, so it prints no token or input JSON.
- No prompts: no `read` or `select` builtin. Terraform init and plan use `-input=false`, sbt uses `--batch`, docker login uses `--password-stdin` (deploy.sh:289).
- Greppable markers: one prefix, `SCHOLARCHAIN STEP n/N name START|OK|FAIL` plus `SCHOLARCHAIN RESULT`, and `CHECK ... PASS|FAIL|SKIP` in smoke-test.
- Dirty-tree refusal before any action in plan, deploy, rollback, cleanup and run-bounded-pipeline. smoke-test is read-only, so this is acceptable.
- No Terraform apply or destroy is executed by any script. No destructive AWS CLI call; the only writes are ecr push, ecs register-task-definition and update-service, s3 cp of a jar, and stepfunctions start-execution. No `get-secret-value`.
- Plan output is not hidden (plan.sh:195-200 and cleanup.sh:218-230 use `tee`, with no `-no-color` or `/dev/null`). The saved plan goes under target/, and the summary is printed (plan.sh:212-242).
- SHA tagging: 40-hex validation (plan.sh:143-151; deploy.sh:189-193; rollback.sh:104-109,126; smoke-test.sh:136-140), the `latest` refusal, and the IMMUTABLE ECR tag.
- Revision verification after a services-stable wait: ARN, PRIMARY deployment, image tag and counts (deploy.sh:337-349; rollback.sh:231-243).
- Cleanup lists `terraform state list` and the STATEFUL subset before any plan (cleanup.sh:180-201). Step 1 refuses DELETE and CREATE; step 2 requires `data.cleanup_mode=true` (outputs.tf:48).
- Argument parsing: every flag checks that a value is present, and unknown arguments are refused. Variable quoting is consistent; unquoted loops are only over names with no spaces.
- Terraform output keys the scripts read match outputs.tf: compute.{ecr_repository_url, ecs_cluster, service, task_definition_family, sizing.cpu_architecture}, data.{cleanup_mode, buckets.*, tables, vectors.bucket/indexes, neptune.enabled/cluster}, emr.<k>.{enabled, cluster_id}, workflow.{state_machine_arn, run_events_queue}, identity.kms_key_arn.
- The wait limits match the workflow defaults: timeout 14400 (workflow/variables.tf:62) and 12 stages (workflow/variables.tf:75).
- The EMR baseline check is meaningful: the module uses instance groups, not fleets, and has no managed scaling (emr/main.tf:94-108).
- The profile value is never printed, and the caller account is never printed.

UNVERIFIED POINTS
- AWS CLI behaviour: `aws s3vectors list-indexes` and its output shape; the about-10-minute limit of the `ecs wait services-stable` waiter; whether the CLI v2 pager engages when stdout is a process substitution (ASSUMED not, since stdout is not a TTY); whether `register-task-definition` accepts describe output plus tags without `ecs:TagResource`. Report 04 RISK 3 says the deployment role lacks it; that is pass 1 territory.
- The masking false-positive rates in S6-04 are my arithmetic, not observed.
- That `module.data_lake.bucket_names` has the keys raw, curated, graph and rag (naming.tf:26-28 suggests yes; main.tf wiring not read).
- That deregistered (INACTIVE) revisions keep running and can be described. This is assumed AWS behaviour, relevant to S6-01 and S6-11.
- All runtime behaviour: no script has been executed.

ASSUMPTIONS: severity calls are mine. The S6-01 sequence follows from compute/main.tf:213-218 and deploy.sh:299-318 as read, not from a run.
RISKS: S6-01 would make Phase 14 releases silently drop Terraform container-definition changes, including security-relevant secret injection.
VERDICT: REQUEST_CHANGES (equivalent to REJECT under the role contract), because of the two major findings S6-01 and S6-02.
MANUAL ACTION REQUIRED: the human decides how to read "Scripts must not contain apply" (S6-06).
BLOCKED-ON OWNER: infra-engineer for S6-01 to S6-05 and S6-07 to S6-09; human for S6-06; orchestrator for S6-10 and S6-14 wording in the final report.
BLOCKED-ON EVIDENCE: the file and line citations above.
NEXT GATE: the infra-engineer repair step, then a fresh code-reviewer pass 6 on the diff.
