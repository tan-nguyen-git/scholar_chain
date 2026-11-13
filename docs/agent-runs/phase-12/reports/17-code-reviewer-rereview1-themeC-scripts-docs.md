# Report 17: code-reviewer, re-review of repair round 1, theme C (scripts and documentation claims)

Source: verbatim model output of the code-reviewer subagent, assembled by the orchestrator. Handback number: 1. First line of the brief: "Phase 12 step e brief: fresh re-review of repair round 1 (code-reviewer)", theme C (`briefs/15-17-code-reviewer-rereview1.md`). Timestamp: not recorded. Findings and CLOSED statuses are the reviewer's claims from reading; the reviewer ran nothing and the orchestrator has not independently re-verified them.

---

STATUS: COMPLETE
OWNER: code-reviewer
THEME: C, scripts and documentation claims (first-round passes 6 and 8: S6-01 to S6-14, P8-01 to P8-17, decision D7)
WORK ORDER: /Users/roserobot456/Projects/scholar_chain/docs/agent-runs/phase-12/briefs/15-17-code-reviewer-rereview1.md (theme C)
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: none. I have no Bash. I used only Read, Grep and Glob, and no hook blocked any call.

## Summary

Theme C passes. Of the 31 first-round findings, 29 are closed, two are recorded rather than fixed (S6-12 and S6-13, both info), and one is partly closed (P8-04, a stale comment). I found no critical or major issue. I found 3 new minor findings and 4 new info findings. Nothing has been run, so every runtime behaviour below is still unverified.

## FILES READ
- In full:
  - /Users/roserobot456/Projects/scholar_chain/scripts/plan.sh
  - /Users/roserobot456/Projects/scholar_chain/scripts/deploy.sh
  - /Users/roserobot456/Projects/scholar_chain/scripts/rollback.sh
  - /Users/roserobot456/Projects/scholar_chain/scripts/smoke-test.sh
  - /Users/roserobot456/Projects/scholar_chain/scripts/cleanup.sh
  - /Users/roserobot456/Projects/scholar_chain/scripts/run-bounded-pipeline.sh
  - /Users/roserobot456/Projects/scholar_chain/scripts/lib/plan-classify.jq
  - /Users/roserobot456/Projects/scholar_chain/infra/terraform/README.md
  - /Users/roserobot456/Projects/scholar_chain/infra/terraform/environments/course/outputs.tf
  - /Users/roserobot456/Projects/scholar_chain/infra/terraform/modules/compute/outputs.tf
  - /Users/roserobot456/Projects/scholar_chain/infra/terraform/modules/workflow/main.tf
- In part:
  - modules/compute/main.tf (lines 120-224)
  - modules/neptune/main.tf (lines 54-127)
  - modules/identity/kms.tf (lines 1-40)
  - modules/network/main.tf (lines 1-40)
  - modules/vectors/main.tf (lines 1-20)
- By Grep:
  - modules/emr/outputs.tf
  - environments/course/main.tf, variables.tf, naming.tf and course.example.tfvars
  - stateful resource declarations across `infra/terraform`
  - build.sbt
  - packaging/
  - .claude/commands/
  - the whole repository for the old `SCHOLARCHAIN_<script variable>` names
- Work list:
  - review-findings.md
  - reports/10, reports/12 and reports/13
  - briefs/13 (human decisions D1 to D11)
  - command-output.md (lines 66-123)

## TEST RESULTS
No sbt tests apply. No Scala or sbt source changed.

## VALIDATION RESULTS
Quoted exactly from command-output.md lines 72-89, which the orchestrator observed:
"CMD: terraform fmt -check -recursive / FMT_EXIT=0 / CMD: terraform validate -no-color / Success! The configuration is valid. / VALIDATE_EXIT=0 / bash -n plan EXIT=0 / shellcheck plan EXIT=0 / bash -n deploy EXIT=0 / shellcheck deploy EXIT=0 / bash -n rollback EXIT=0 / shellcheck rollback EXIT=0 / bash -n smoke-test EXIT=0 / shellcheck smoke-test EXIT=0 / bash -n run-bounded-pipeline EXIT=0 / shellcheck run-bounded-pipeline EXIT=0 / bash -n cleanup EXIT=0 / shellcheck cleanup EXIT=0"

The classifier was observed to parse only in regex mode (line 91, "jq-parse-with-args EXIT=0"). jq compiles the whole program, so the summary branch was parsed, but it was never run. The repair agent's synthetic classifier tests (report 13, "REFUSE-COUNT 4 / 1 / 4", "NEPTUNE-DELETION-PROTECTED") are agent claims, not orchestrator observations. None of the six scripts has been run.

## TABLE: first-round findings

| Id | Status | Evidence |
|---|---|---|
| S6-01 | CLOSED | Output `task_definition_arn` exists (compute/outputs.tf:25-28, course/outputs.tf:92). deploy.sh:284-287 reads it. deploy.sh:348-357 checks that the revision's family, ACTIVE status and image tag equal HEAD, and :362 releases exactly that revision. No register-task-definition is left in deploy.sh. |
| S6-02 | CLOSED | run-bounded-pipeline.sh:383-390: on reuse, the jar's `gitsha` metadata must equal HEAD and `sha256` must be present. :391-407: otherwise the jar is built with `sbt --batch packageJobs`, the tree and HEAD are re-checked, and it is uploaded with gitsha and sha256 metadata. jarSha256 and jarSource are in the record (:220). New minor N-C3 covers the head-object error handling. |
| S6-03 | CLOSED (fails closed) | deploy.sh:298-304 requires the image's `org.opencontainers.image.revision` label to equal HEAD. packaging/ has no LABEL (Grep), so `--skip-build` is always refused, as the header at :61-64 and the README at :646 say. |
| S6-04 | CLOSED | All six masks now match only account contexts: ARN, `.dkr.ecr.`, and the word "account" (for example plan.sh:111-114). Hex SHAs are no longer matched. New minor N-C1 covers a coverage regression. |
| S6-05 | CLOSED | cleanup.sh:161-165 pins the Terraform root with `pwd -P`. `TF_VAR_allowed_account_ids` is mandatory in deploy.sh:148, rollback.sh:107 and run-bounded-pipeline.sh:188. plan.sh and cleanup.sh check it through the plan JSON (plan.sh:305-306, cleanup.sh:304-305). smoke-test stays advisory, as documented (smoke-test.sh:33-34). |
| S6-06 / D7 | CLOSED by human decision D7 | Only printed text: deploy.sh:268 and cleanup.sh:343. I read every line of every script. The only terraform subcommands executed are version, init, validate, plan (including `-destroy`), show -json, output -json and state list. Recorded in README:594-595. |
| S6-07 | CLOSED | One classifier, used by plan.sh:275-276, deploy.sh:254-255 and cleanup.sh:221. Log groups are in the stateful set (plan-classify.jq:41). |
| S6-08 | CLOSED | A STARTED record is written right after start-execution (run-bounded-pipeline.sh:460). The ERR handler writes UNKNOWN-SCRIPT-ERROR once `SC_EXEC_ARN` is set (:143-147). |
| S6-09 | CLOSED | Any scheme is scanned case-insensitively (:441). The allow test is case-sensitive and accepts only `s3a?://<four buckets>/` (:442). Instance types are compared with the `emr.capacity` output (:328-329, :361-365), which exists (emr/outputs.tf:21-25). |
| S6-10 | CLOSED (recorded) | README:598-599; deploy.sh:38-39; rollback.sh:29-31. |
| S6-11 | CLOSED (recorded) | rollback.sh:19-21; cleanup.sh:241; README:566-567. |
| S6-12 | RECORDED, not fixed | README:636-638. The two separate process substitutions remain (for example plan.sh:117). |
| S6-13 | RECORDED | README:639. |
| S6-14 | CLOSED (honest) | run-bounded-pipeline.sh:19-22 and :302; `sampleSizeVerified: false` (:224); README:640-641. |
| P8-01 | CLOSED | README:374-400. I recomputed it from the table's own numbers: 4.75 × 0.745 = 3.54; 2.75 × 0.745 = 2.05; 7.5 × 0.02 = 0.15; 4 × 0.40 plus the snapshot ≈ 1.65; 4 × 0.025 = 0.10. The sum with 1.50 + 0.85 + 0.10 + 3.10 is 13.04, so "about USD 13.0" and "about 12.0 left" hold. The step-cancel behaviour is labelled UNVERIFIED (:380-381). |
| P8-02 | CLOSED | Separate switches (course/main.tf:128-129). Unique snapshot name (neptune/main.tf:85). `--approve-neptune-teardown` (plan.sh:145-149, plan-classify.jq:58-62, 70). Off procedure in README:492-508. The cluster identifier `scholarchain-course-graph` matches naming.tf:75. New info N-C5 covers one wording point. |
| P8-03 | CLOSED | README:182-186 and :366; course/variables.tf:377, :387 and :443 tie the endpoint to the enable variable. |
| P8-04 | PARTLY CLOSED | The header (workflow/main.tf:24-36), README:301-306, the alarm (observability/main.tf:128) and the script message (run-bounded-pipeline.sh:492) are corrected. Still false: the state machine definition's own `Comment` at workflow/main.tf:119, "Every outcome goes to the run-events queue." See N-C4. |
| P8-05 | CLOSED | Grep finds no "two secret" text. README:15 and :355 say three. |
| P8-06 | CLOSED | README:515-518 and vectors/main.tf:72 state the dimension condition. Info: the vectors/main.tf header at :3-6 still says the adapter "reports UNCHANGED" without that condition; line 72 of the same file qualifies it. |
| P8-07 | CLOSED | The shared classifier. plan.sh no longer claims that deploy.sh refuses; plan.sh refuses the plan itself (plan.sh:308-314). |
| P8-08 | CLOSED | `sc_on_err` exits 1 and prints the command's own code in all six scripts (plan.sh:95-103, deploy.sh:103-111, rollback.sh:70-78, smoke-test.sh:75-84, cleanup.sh:81-89, run-bounded-pipeline.sh:137-151). The headers match. |
| P8-09 | CLOSED | Same as S6-04. run-bounded-pipeline.sh:273-275 no longer needs the run-id regeneration. |
| P8-10 | CLOSED | Data sources are split out (cleanup.sh:206-215). Step 1 has an UPDATE allow-list (:312-317). The KMS wording is fixed (:224-226, :348). I checked the allow-list against every `cleanup_mode` use in course/main.tf (:95, 104, 128, 129, 142, 268) and against the resource addresses in data-lake/main.tf:25, vectors/main.tf:21, dynamodb/main.tf:49, neptune/main.tf:54 and compute/main.tf:28. It is complete. |
| P8-11 | CLOSED | network/main.tf:3-27 (8182 rule, D6; DynamoDB endpoint not on the data route table). |
| P8-12 | CLOSED | kms.tf:16-23. |
| P8-13 | CLOSED | roles_workflow.tf:99 description; README:307-313. |
| P8-14 | CLOSED | README:29-31 and :642. |
| P8-15 | CLOSED | README:251-252; compute/main.tf:191-194. |
| P8-16 | CLOSED | The README:24 and tfvars wording no longer says "every bounded default". |
| P8-17 | CLOSED | Standing total: 1.00 + 1.20 + 2.40 + under 0.10 + 0.12 + 0.30 ≈ 5.1 per month, and 5.1 × 18/30 ≈ 3.1 (README:363). Alarm count 2 + 1 + 3 + 18 = 24 (README:356). emr/variables.tf:114 says 0.007. The `reachable` literal is commented (course/outputs.tf:95-97). |

## Other checks the brief asked for (no defect)
- Classifier `--arg` inputs: plan.sh:276 and deploy.sh:255 pass all three. cleanup.sh:221 passes all three, with `-n`, in regex mode.
- deploy.sh reads only outputs that exist:
  - `compute.{ecr_repository_url, ecs_cluster, service, task_definition_family, task_definition_arn, sizing.cpu_architecture}` (course/outputs.tf:85-99, compute/outputs.tf).
  - rollback.sh, smoke-test.sh and run-bounded-pipeline.sh keys also match outputs.tf: `names.name_suffix` and `.environment` (:12-13), `data.cleanup_mode`, `data.buckets.*`, `data.neptune.*`, `data.vectors.*`, `emr.<k>.capacity.{primary,core}.type`, `workflow.*` and `identity.kms_key_arn`.
- `SC_OPS_*` rename: Grep for the old script variable names across the repository matches only historical reports 04, 10 and 11. The scripts mention `SCHOLARCHAIN_` only in comments and in the STEP and RESULT markers. .claude/commands/ has no script references.
- Jar paths (F5): build.sbt:106 (`target/modules/<id>`), :226 and :248 (jar names), :574 (packageJobs) match run-bounded-pipeline.sh:372-381 and :401.

## NEW FINDINGS (ordered by severity)

**N-C1 | minor | account-ID mask coverage regression.**
- Where: scripts/plan.sh:111-114, cleanup.sh:95-98, and the same mask in the other four scripts.
- What happens: the narrowed mask only matches an ARN, an ECR host, or the word "account" followed by 1 to 12 non-alphanumeric characters. Terraform attribute forms such as `registry_id = "<12 digits>"`, `owner_id = "<12 digits>"` and `account_id = "<12 digits>"` are no longer masked. In `account_id`, the characters "_id" are letters, so the third expression fails.
- Failing input: `scripts/cleanup.sh --step 2`. A destroy diff of `module.compute.aws_ecr_repository.services` would print `registry_id = "<account>" -> null` with the real number. This depends on Terraform's destroy rendering (UNVERIFIED). It is printed and tee'd to the plan log (cleanup.sh:262-271).
- Impact: the account ID is printed, contrary to the header claims (plan.sh:39-43; deploy.sh:70-73). The round-1 mask covered these forms. It is not a secret value, so the severity is minor.
- Owner: infra-engineer.
- Fix: add a rule for a quoted standalone 12-digit value, `"[0-9]{12}"`, or for `(account|owner|registry)_?[Ii]d[^0-9A-Za-z]{1,6}[0-9]{12}`. Neither form can match inside a 40-hex SHA.

**N-C2 | minor | the one-sbt check can give a false negative under `pipefail`.**
- Where: run-bounded-pipeline.sh:394 (new code) and deploy.sh:307 (existing).
- What happens: `if ps -axo pid,command | grep -q '[j]ava.*sbt'` runs under `set -o pipefail`. `grep -q` exits at the first match. If ps still has output to write, ps gets SIGPIPE, the pipeline's status is non-zero, and the `if` concludes that no sbt is running.
- Failing input: an sbt JVM early in the process table, plus more than one pipe buffer of remaining ps output, for example long Java or browser command lines. UNVERIFIED whether macOS ps truncates when stdout is not a terminal.
- Impact: a second sbt starts on the build, which violates docs/agents.md section 16 rule 2. Rule 2 prescribes `grep` without `-q`.
- Owner: infra-engineer.
- Fix: `ps -axo pid,command | grep '[j]ava.*sbt' >/dev/null`.

**N-C3 | minor | the jar-presence test treats every head-object error as "absent", then overwrites the key.**
- Where: run-bounded-pipeline.sh:383 and :391-405.
- What happens: `aws s3api head-object ... 2>/dev/null` in an `if` cannot tell a missing object from any other error.
- Failing input:
  - A profile without `s3:ListBucket` on the curated bucket: S3 answers 403, not 404, for a missing key (UNVERIFIED for this policy). Every run rebuilds and re-uploads.
  - A transient error on an existing key: the script rebuilds and overwrites `artifacts/<sha>/<jar>`.
- Impact: assembly is not byte-reproducible (ASSUMED). An earlier provenance record's `jarSha256` then no longer matches the current object at the same key, and the old version expires after 7 days as a noncurrent version. This weakens the S6-02 guarantee.
- Owner: infra-engineer.
- Fix: refuse unless the error is a 404 or NotFound, and refuse to upload over an existing key, for example `s3api put-object --if-none-match '*'` (UNVERIFIED CLI support).

**N-C4 | minor | P8-04 residual.**
- Where: modules/workflow/main.tf:119.
- What happens: the state machine `Comment` still says "Every outcome goes to the run-events queue." The header (:24-36) and the README (:301-306) say that TIMED_OUT and ABORTED executions write no record.
- Impact: the deployed definition, visible in the console, carries the false claim.
- Owner: infra-engineer.
- Fix: reword it, for example "success, caught failures and refused input go to the queue".

**N-C5 | info | README Neptune off step 2 wording.**
- Where: README.md:501-503.
- What happens: the text says the final snapshot is taken "unless `neptune_skip_final_snapshot = true`". When step 2 removes the cluster (count 0), the delete uses `skip_final_snapshot` and `final_snapshot_identifier` from state, as neptune/main.tf:83-84 itself says. Setting the switch only in step 2 therefore has no effect. It must be applied in step 1 (UNVERIFIED Terraform semantics).
- Owner: infra-engineer.
- Fix: say the switch must be applied in step 1 together with `neptune_deletion_protection=false`.

**N-C6 | info | README overstates when the disable reminder prints.**
- Where: README.md:186 says "prints this reminder on every exit".
- What happens: it prints only after the cluster is found enabled (run-bounded-pipeline.sh:346). The script header (:35-38) is accurate. No reminder prints on a signal (no INT or TERM trap).
- Owner: infra-engineer.

**N-C7 | info | a missing `uuidgen` gives exit 1, not the documented refusal.**
- Where: run-bounded-pipeline.sh:274 calls `uuidgen` before the preflight tool check at :280.
- Impact: if `uuidgen` is missing, the ERR trap exits 1 instead of a clean "required tool not found" exit 2.
- Owner: infra-engineer.

## AREAS CHECKED WITH NO FINDING
- Classifier logic:
  - deletes and replacements of stateful types; the neptune and vectors categories
  - the token must equal every deleted cluster or vector bucket name
  - protected-cluster refusal from `.change.before.deletion_protection`
  - REFUSE-COUNT fails closed when missing (plan.sh:309, deploy.sh:260)
  - `.meta` records an approval only when a STATEFUL-APPROVED line of that category exists (plan.sh:320-323)
  - APPROVAL-UNUSED is a note, not a record
- Approval value grammar `[a-z0-9-]` (plan.sh:158-163).
- No module that toggles (EMR, Neptune) holds a stateful type outside its own approval category: Grep found every log group, queue, KMS key, secret and ECR repository unconditional.
- Sticky-name check, including the fallback for older `names` outputs (plan.sh:288-302, cleanup.sh:295-303).
- Cleanup step 2 consistency check (cleanup.sh:319-325).
- Rollback stays image-only and correctly describes the Terraform-revision interaction (rollback.sh:15-21).
- Smoke test is read-only, with HTTP always SKIP and exit 5 only for failed checks.
- Stage totals and step numbers match the headers in every script.
- Provenance record fields cover the dataset id and version, run id, stage names, git SHA and jar sha256, with no ARN.
- README claims checked against the code: state backup reminder (deploy.sh:269, cleanup.sh:344); cleanup refuses an empty state (cleanup.sh:211); deployment flow (README:276-284); deployment role notes (:285-289); plan refusals (:117-137); cleanup mode (:541-568); accepted residuals (:588-602).

## UNVERIFIED POINTS
- Terraform rendering of destroy diffs (N-C1). Destroy semantics that use state values for the Neptune snapshot switches (N-C5). Running `terraform show -json` on a saved plan after it has been applied (deploy.sh release stage).
- macOS ps width and pipe-buffer behaviour (N-C2). S3 403 versus 404 on head-object (N-C3).
- Whether bash runs the ERR trap inside `$(...)` used as an `if` condition under `errtrace`, for example run-bounded-pipeline.sh:383 and plan.sh:290. If it does, harmless-but-misleading FAIL and RESULT lines print on the normal "jar absent" and "first apply" paths. This is pre-existing, and I did not assert it.
- Whether `--argjson` accepts a leading-zero `--sample-size` such as `0100` (run-bounded-pipeline.sh:217). If it does not, the STARTED record write fails after the execution starts.
- Every AWS API behaviour: the CLI shapes of s3vectors list-indexes, the ecs waiter limit, describe of INACTIVE revisions, and the provider's enforcement of allowed_account_ids.
- The repair agent's synthetic jq and mask tests (agent claims).

ASSUMPTIONS:
- Severities are my judgement. An account ID is treated as non-secret but masked by project convention.
- None of the scripts was executed by anyone (command-output.md:122 and :91).

RISKS:
- N-C2 can start a second sbt during a release or a pipeline run.
- N-C3 can silently replace a jar that earlier provenance records point to.

VERDICT: APPROVE. In the role contract's terms this is APPROVE WITH FINDINGS. Theme C's first-round findings are closed, except P8-04 (partly closed, N-C4) and S6-12 and S6-13 (recorded as accepted info). The new findings are minor or info and fail safe or are cosmetic. The orchestrator may route N-C1 to N-C4 in a later repair round, or the human may accept them.

MANUAL ACTION REQUIRED: none from this theme beyond decision D7, which is already taken.
BLOCKED-ON OWNER: none. infra-engineer owns N-C1 to N-C7.
BLOCKED-ON EVIDENCE: none
NEXT GATE: the orchestrator merges themes A to C and routes the infra-engineer items.
