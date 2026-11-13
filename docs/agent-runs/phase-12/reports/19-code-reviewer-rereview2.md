# Report 19: code-reviewer, re-review of repair round 2

Source: verbatim model output of the code-reviewer subagent, assembled by the orchestrator. Handback number: 1. First line of the brief: "Phase 12 step e brief: re-review of repair round 2 (code-reviewer)" (`briefs/19-code-reviewer-rereview2.md`). Timestamp: not recorded. Findings and CLOSED statuses are the reviewer's claims from reading; the reviewer ran nothing and the orchestrator has not independently re-verified them.

---

STATUS: COMPLETE
OWNER: code-reviewer (S13), read-only
WORK ORDER: /Users/roserobot456/Projects/scholar_chain/docs/agent-runs/phase-12/briefs/19-code-reviewer-rereview2.md (re-review of repair round 2)
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: none. I have no Bash. I used Read, Grep and Glob only. No hook blocked any call. No Grep pattern used the guarded words. I read nothing under `.terraform/` and no state file.
TEST RESULTS: none were pasted. Report 18 contains only claims from the agent: fmt, validate, `bash -n` and shellcheck EXIT=0, plus synthetic tests of the mask, the jar classifier and the tfvars `find`, logged at /Users/roserobot456/Projects/scholar_chain/target/phase12-logs/d2-verify.log. I did not see that log, so every runtime result below is a claim, not an observation.
VALIDATION RESULTS: as above. I did not observe them.

## Verdict: APPROVE

No critical or major findings. Every round 2 id is CLOSED. A-R4 is CLOSED for the default path, with one minor gap (R2-1). There is one new minor about evidence quality (R2-2, existed before round 2) and five info items. Under the two-round limit, the open items go to the human.

## FILES READ (all under /Users/roserobot456/Projects/scholar_chain/)
- docs/agent-runs/phase-12/: briefs/19, reports/15, 16, 17 and 18
- infra/terraform/modules/identity/: roles_emr.tf and variables.tf in full; roles_ecs.tf lines 215-264
- infra/terraform/environments/course/: main.tf and naming.tf in full; variables.tf lines 274-313 plus a Grep
- infra/terraform/modules/emr/main.tf lines 1-60; modules/vectors/main.tf lines 1-20; modules/workflow/main.tf (Grep for `Comment`); modules/network (Grep)
- infra/terraform/README.md lines 55-254, 436-447 and 500-539, plus Greps
- scripts/: run-bounded-pipeline.sh and plan.sh in full; cleanup.sh lines 30-369; deploy.sh lines 60-399; smoke-test.sh lines 60-339; the mask lines of all six scripts (Grep)
- Greps of scripts/lib/plan-classify.jq and identity/roles_deploy.tf
- modules/storage/src/main (Grep, to check the B-N4 line citations)

## TABLE OF IDS

| Id | Status | Evidence |
|---|---|---|
| A-R1 / B-N1 | CLOSED (one info note, R2-5) | emr/main.tf:38-46 now says node volumes are encrypted "only if the account's EBS encryption-by-default setting is on" and that the root does NOT manage it (D10). course/main.tf:205-210: the `depends_on` comment now says "NOT managed by default (D10, count 0, so this dependency is empty)". |
| A-R2 | CLOSED | naming.tf:100-102: "(The Step Functions role has no ECS grant since repair 1, IAM-2.)" |
| A-R3 | CLOSED | Details in "A-R3 IAM check" below. |
| A-R4 | CLOSED for the default path; PARTLY for a symlinked root (R2-1) | plan.sh:229-234 runs in step 4, before `init` in step 5 (:257). cleanup.sh:177-182 runs in preflight, before `init` at :221. The `find` expression matches `*.tfvars`, `*.tfvars.json` and `*.auto.tfvars*`, files or symlinks, at `-maxdepth 1`, and `! -name 'course.example.tfvars'` keeps the example allowed. README:137-142 is accurate. |
| B-N3 | CLOSED | README:236-242 records the UNVERIFIED `IsIdle` dependency on F4. |
| B-N4 | CLOSED | roles_ecs.tf:225-246. I checked each citation by Grep: S3Layout.scala:125, 150, 168, 187, 216 and 230; Loaders.scala:608 and 831; NeptuneLoader.scala:298 and 326; S3VectorsStore.scala:72, 340 and 347. All match. |
| B-N5 | CLOSED | roles_ecs.tf:238-244 labels the bucket ASSUMED and cites `specBucket` (S3VectorsStore.scala:72, which I confirmed). |
| B-N7 | CLOSED | deploy.sh:275 and cleanup.sh:361 cite "State: local, backup after every apply, sticky names", which equals the README:92 heading. |
| N-C1 | CLOSED | Details in "Mask regexes" below. |
| N-C2 | CLOSED | Both one-sbt checks now use `ps -axo pid,command \| grep '[j]ava.*sbt' >/dev/null` (run-bounded-pipeline.sh:433, deploy.sh:314). A Grep of scripts/ finds no other `grep -q` except run-bounded-pipeline.sh:212, 269 and 270 (see "N-C2 leftovers" below). The rewritten sites (plan.sh:301, 304, 331, 343, 344; cleanup.sh:246; smoke-test.sh:270; run-bounded-pipeline.sh:494) use plain grep redirected to /dev/null. |
| N-C3 | CLOSED (the race residual is disclosed) | Details in "N-C3 control flow" below. |
| N-C4 | CLOSED | workflow/main.tf:119: "Success, caught failures and refused input are recorded in the run-events queue; TIMED_OUT and ABORTED executions write no record." |
| N-C5 | CLOSED | README:513-527 and course/variables.tf:291-294. The Terraform semantics stay UNVERIFIED, as labeled. |
| N-C6 | CLOSED | README:196-198 and run-bounded-pipeline.sh:35-38 both say "on every exit after the cluster is found enabled ... not on a signal". |
| N-C7 | CLOSED | `uuidgen` is in the tool loop (run-bounded-pipeline.sh:282-284). The run id is generated after it (:288-290). |
| vectors header | CLOSED | vectors/main.tf:6-8: "but only if the adapter's configured dimension equals var.dimension". |

### A-R3 IAM check (roles_emr.tf, identity/variables.tf, course/main.tf, naming.tf)
- **Still read-only.** roles_emr.tf:109-110 grants `actions = ["s3:GetObject"]` on `resources = var.emr_aws_owned_s3_read_arns`. There is no other action, principal or condition.
- **Input supplied by the root.** The identity variable has no default (variables.tf:95-107). The root passes it at course/main.tf:64. It is the same `local.aws_owned_s3_read_arns_merged` (main.tf:19, `distinct(concat(naming defaults, extra))`) that feeds the network module at :41.
- **Validation regex.** variables.tf:104 is `^arn:aws[a-z-]*:s3:::[a-z0-9][a-z0-9.-]+[a-z0-9]/\*$` plus `length > 0`.
  - It accepts the three defaults (naming.tf:135-137): for us-east-2, `prod-us-east-2-starport-layer-bucket`, `us-east-2.elasticmapreduce` and `al2023-repos-us-east-2-de612dc2`. Each starts and ends in `[a-z0-9]`, and each is followed by `/*`.
  - It rejects `arn:aws:s3:::*/*`, `arn:aws:s3:::foo*/*` and `arn:aws:s3:::foo/prefix*`. `*` is not in the bucket class, and only a trailing `/*` is allowed.
  - The root variable uses the same regex (course/variables.tf:483).
- **Nothing else widened.** The other statements in `emr_instance` (lines 68-147) match report 15's description: the three-bucket List, raw read, curated and graph read-write, the provenance tables, KMS with ViaService, and PutMetricData with a namespace condition. The only `"*"` is the existing PutMetricData at :141. The statement grew from 1 ARN to 3 or more:
  - the starport (ECR layer) bucket
  - the AL2023 repository bucket
  - any extras the human adds
- **ECR layer bucket.** I judge this acceptable, recorded as info R2-4, not a defect:
  - It is GetObject only, on an AWS-owned bucket that the bucket owner's policy controls.
  - The grant adds no write or cross-account path.
  - Keeping one list prevents endpoint and IAM drift, which was the A-R3 failure mode.
  - The strictly least-privilege form would be a separate EMR list. That costs a second variable and reintroduces drift risk. This is a human choice.
- **Side benefit.** A change to `aws_owned_s3_read_arns_extra` now also changes `aws_iam_role_policy.emr_instance`, which the classifier's `is_security` matches (plan-classify.jq:44, `iam_`). So the A-R5 example input now produces a SECURITY-CHANGE cue.

### Mask regexes (N-C1)
- **All six copies are byte-identical**, by Grep of the `-e` lines: plan.sh:120-124, deploy.sh:122-126, rollback.sh:88-92, smoke-test.sh:94-98, cleanup.sh:102-106 and run-bounded-pipeline.sh:163-167.
- **Can a rule mask part of a SHA, a sha256, a run id or a version?** I reasoned this offline:
  - Rules 3 and 4 need 12 digits followed by a non-alphanumeric character or the end of the line. A 40-hex or 64-hex value always continues with a hex character after any 12 characters, unless the digits are its final 12. Its final 12 are preceded by hex characters, so the `account...` and `..._id` prefixes cannot be adjacent.
  - Rule 5 needs a quote immediately before AND after exactly 12 digits, so a quoted 40-hex or 64-hex value cannot match.
  - The last group of a run id is 12 hex characters. When it is all digits (about 0.4% of ids), it is preceded by `-`, not a quote or an account keyword, so no rule matches.
  - Version strings such as `2026-11-01` have no 12-digit run.
  - The only over-mask is a deliberately quoted standalone 12-digit value, such as `"000011112222"`. This is accepted by design.
- **ARN account IDs.** Rule 1 covers the `aws`, `aws-cn` and `aws-us-gov` partitions, any lowercase service with hyphens, and any region. It needs no trailing boundary, so it always masks.
- **Terraform-aligned attributes.** Rule 4's `{1,6}` gap is narrow. In aligned output such as `registry_id          = "…"`, the gap is more than 6 characters, but rule 5 masks the quoted value. JSON-escaped policy text (`\"123…\"`) after `SourceAccount`, `PrincipalAccount` or `ResourceAccount` is caught by rule 3. I found no realistic account-ID form that escapes all five rules.

### N-C3 control flow (run-bounded-pipeline.sh:392-457)
- **present.** rc=0 sets the state to present. Then the gitsha must equal HEAD and sha256 must be non-empty (:420-428), and no build or upload happens.
- **absent (404).** rc is non-zero and the output contains `An error occurred (404|NotFound)`, which sets absent. The script builds, then re-checks (:448-452). It uploads only if the re-check is still absent.
- **403, network error or throttling.** These set error. The script prints the CLI output and calls `sc_fail ... 2` (:416-419), and nothing is built. In the re-check, any state other than absent, including present and error, refuses with exit 2 (:449-452). Both refusals print evidence to stderr through the mask.
- **set -e and ERR on bash 3.2.** The assignment sits on the left of `|| rc=$?`, so neither errexit nor the parent's ERR trap fires. `trap - ERR` inside the `$(...)` stops the inherited errtrace handler from running `sc_on_err` in the subshell. The agent observed this on bash 3.2.57; I did not. `elif printf | grep -E ... >/dev/null` is a condition and reads all of its input, so it cannot SIGPIPE. `SC_JAR_HEAD_RC` is set only on the error branch and read only there (:418), so `set -u` is safe.
- **Race.** Two runs of the same commit between the re-check and the `aws s3 cp` are not excluded. This is disclosed at :445-447 and in report 18 RISKS. See R2-3 for the README.
- **Small residual, info.** `2>&1` mixes CLI stderr warnings into the JSON on the present path. jq would then fail, and the ERR trap exits 1. This fails closed.

### N-C2 leftovers (run-bounded-pipeline.sh:212, 269, 270)
- I confirm the claim for normal input. One short `printf` write fits the pipe buffer, so a SIGPIPE cannot occur. Even if one did, the only effect would be a false refusal (`|| sc_fail` or `return 1`), never a false accept.
- Separate issue, existing before round 2: grep matches line by line, so a multi-line argument passes if its first line matches. See R2-6.

## NEW FINDINGS (ordered by severity)

**R2-1 | minor | the A-R4 refusal misses a symlinked Terraform root**
- File and line:
  - plan.sh:191 and :229: `find "$SC_TF_DIR" -maxdepth 1 ...`, with no root pinning.
  - cleanup.sh:177: the same `find` on `$SC_TF_DIR`, not on the pinned `$SC_TF_DIR_REAL` (:170).
- Failing input: `SC_OPS_TF_DIR=/tmp/c`, where `/tmp/c` is a symlink to `.../environments/course`, which holds `terraform.tfvars` with `enable_neptune = true`.
  - Without `-H` or `-L`, find does not follow a command-line symlink. It lists only the link itself, which matches no pattern, so the output is empty.
  - `terraform -chdir` follows the link and auto-loads the file (Terraform precedence UNVERIFIED offline, as in A-R4).
  - cleanup.sh's pin at :172 accepts the symlink, because both sides are resolved with `pwd -P`.
- Impact: the A-R4 bypass returns whenever the operator sets SC_OPS_TF_DIR to a symlink. The default path (from git rev-parse) is not affected, and the classifier still refuses stateful deletes.
- Owner: infra-engineer.
- Fix:
  - cleanup.sh: use `find "$SC_TF_DIR_REAL"`.
  - plan.sh: resolve with `cd "$SC_TF_DIR" && pwd -P` before the find, or use `find -H` or a trailing `"$SC_TF_DIR/"`.

**R2-2 | minor (the bash behaviour is observed by the agent, not by me) | misleading FAIL and RESULT lines from the ERR trap inside `if X="$(...)"` on bash 3.2**
- File and line:
  - plan.sh:311 (`if SC_APPLIED_NAMES="$(terraform ... output -json names 2>/dev/null)"`)
  - smoke-test.sh:194, 201, 228, 240, 268, 284, 302 and 315
- Trigger: the agent observed on bash 3.2.57 that, under `set -o errtrace`, the ERR trap runs inside a `$(...)` whose command fails even when the outer command is a condition. On those sites, the subshell runs `sc_on_err` and prints the following to the masked stderr, then exits 1 inside the subshell:
  - `SCHOLARCHAIN STEP 8/9 plan-summary-and-refusals FAIL (plan.sh): command at line 311 exited 1: ...`
  - `SCHOLARCHAIN RESULT plan.sh FAIL exit=1 (command exit 1)`
- Failing input: the normal first plan, where no `names` output exists. In smoke-test, any expected failing check.
- Impact:
  - Exit codes are NOT changed. The subshell's exit 1 is consumed by `if`, the false branch runs, and plan.sh ends with `RESULT plan.sh OK exit=0`. smoke-test still exits 5 for failed checks.
  - No record is overwritten. run-bounded-pipeline.sh has no such site after SC_EXEC_ARN is set.
  - But a phase log shows a `RESULT ... FAIL exit=1` line before the real RESULT line on a normal path. A human or a log parser reading the first RESULT line would misreport the outcome. This weakens evidence integrity, and the CLAUDE.md rules on observed output make it more than cosmetic. It is not a safety issue.
  - Existed before round 2. Round 2 fixed only the jar-check instance.
- Owner: infra-engineer.
- Fix: put `trap - ERR;` as the first command inside each of these substitutions, as sc_jar_head does at :400.

**R2-3 | info | the README does not record the new N-C3 operator requirement and residual**
- Report 18 RISKS says a profile without `s3:ListBucket` on the curated bucket gets 403 for a missing jar (UNVERIFIED), so the script now refuses instead of building. The same report also names the re-check-to-upload race.
- A Grep of README for `jar`, `ListBucket` and `403` finds only README:441-443, which has neither point.
- Owner: infra-engineer. Fix: add both to README "Accepted residuals" or to the human actions.

**R2-4 | info, human choice | the EMR instance role gains GetObject on the ECR layer bucket, which EMR does not need**
- Where: roles_emr.tf:105-110 and naming.tf:135.
- Read-only, on an AWS-owned bucket, and it adds no write path. The agent's reason, one list so endpoint and IAM cannot drift, is sound.
- Strictly least-privilege would be a separate EMR list without starport. I judge the current form acceptable. The human may choose otherwise.
- Also info: the defaults hard-code `arn:aws:` (naming.tf:135-137). The old statement used `local.partition`. This does not matter for us-east-2.

**R2-5 | info | one stale first sentence in course/main.tf:157-158**
- It still opens "EMR node volumes are encrypted at rest through the account's EBS default encryption", before the qualifier at :159-162.
- A-R1 and B-N1 targeted emr/main.tf:38-40 and course/main.tf:198-200, and both are fixed. This sentence was not flagged before.
- Owner: infra-engineer. Fix: reword to "only if the account setting is on".

**R2-6 | info, existed before round 2 | line-based grep validation accepts multi-line arguments**
- File and line: run-bounded-pipeline.sh:212 (`sc_is_run_id`), :269 and :270.
- Failing input: `--run-id $'run-<valid uuid4>\nX'` or `--dataset-id $'dblp\nX'`. `grep -E '^…$'` matches the first line and accepts the value.
- Impact:
  - A malformed run id reaches the execution name and the stage `run=` arguments.
  - AWS likely rejects the StartExecution name (UNVERIFIED). Then the ERR trap exits 1 before anything is spent.
  - The dataset fields reach the record only through `jq --arg`, so the JSON stays valid.
- Owner: infra-engineer. Fix: reject any value that contains a newline, or use bash `[[ =~ ]]`.

**Info, not scored:**
- A file named, for example, `Terraform.tfvars` on case-insensitive APFS is not matched by `-name`. Whether Terraform auto-loads it there is UNVERIFIED. `-iname` would close this.
- `TF_CLI_ARGS` and `TF_CLI_ARGS_plan` could inject `-var-file` or `-var` past the A-R4 check (UNVERIFIED). The classifier still applies.

## AREAS CHECKED WITH NO FINDING
- **New variable wiring.** `emr_aws_owned_s3_read_arns` is declared (identity/variables.tf:95) and supplied (course/main.tf:64). `local.aws_owned_s3_read_arns_merged` is defined (main.tf:19) and used twice. `aws_owned_s3_read_arns_extra` is declared with validation (variables.tf:471-486). `depends_on` names a count-0 resource, which is valid. The agent reports that validate passed.
- **Outputs.** The scripts read the same output keys that reports 16 and 17 verified (`workflow.state_machine_arn`, `identity.kms_key_arn`, `data.buckets.*`, `emr.<k>.*`, `compute.*`, `names`). Round 2 removed no output.
- **IAM wildcards.** Round 2 added no new `"*"`. The only one in roles_emr.tf is PutMetricData (:141), which existed before.
- **README claims made false by round 2.** I checked README:63-71 (no separate IAM edit needed: true), 137-142 (tfvars refusal: true for the default path, see R2-1), 196-198, 236-242 and 513-527. I found no false claim.
- **The rewritten pipelines.** The plain grep without `-q` at plan.sh:301, 304, 331, 343 and 344; cleanup.sh:246; and smoke-test.sh:270 is still correct under pipefail. The `&&` lists at plan.sh:343-344 are exempt from both errexit and ERR.
- **Out-of-scope items (brief item 8), checked against the current state.** I have no diff tool, and infra/ and scripts/ are untracked, so I confirmed only that each item still shows its recorded condition:
  - A-R5: `is_security` is unchanged at plan-classify.jq:44.
  - A-R6: RegisterTaskDefinition is still at roles_deploy.tf:70-74.
  - A-R7: the any-account principal regex is still at identity/variables.tf:206.
  - B-N2: course/variables.tf:307 still checks non-null only.
  - S6-12: two process substitutions remain in every script (for example plan.sh:127).
  - SNS: no `aws_sns_topic` exists under modules/.
  - F4: the emr/main.tf:24-28 text is unchanged.
  - None of these files is in the report 18 list of modified files, except course/variables.tf, where only the N-C5 comment at :291-294 is new.
  - I did not re-check B-N6, S6-13, F3, F7 or F8 in this pass.

## UNVERIFIED POINTS
- The bash 3.2 behaviour of an ERR trap inside `$(...)` in a conditional context (R2-2), and the effect of `trap - ERR` (N-C3). Both are agent-observed only.
- The AWS CLI 404 error text, and whether S3 returns 403 or 404 without ListBucket.
- Whether EMR nodes sign reads of the AWS-owned buckets. What the AWS bucket policies permit.
- Terraform variable precedence (A-R4, R2-1). Whether Terraform auto-loads a case-variant file on APFS. TF_CLI_ARGS behaviour.
- Whether StartExecution rejects a name that contains a newline (R2-6).
- Terraform destroy semantics that use the snapshot switches stored in state (N-C5). EMR `IsIdle` semantics (B-N3).
- The agent's d2-verify.log results: fmt, validate, shellcheck, the mask, the classifier and the find tests.

ASSUMPTIONS: severities are my judgement. An account ID is treated as non-secret but masked by project convention.
RISKS: R2-1 reopens A-R4 only for a non-default SC_OPS_TF_DIR. R2-2 can make a phase log show a false FAIL line.

FINDINGS: R2-1 minor, R2-2 minor, R2-3 to R2-6 info. Owner of all: infra-engineer. R2-4 is a human least-privilege choice.

VERDICT: APPROVE. In the role contract's terms this is APPROVE WITH FINDINGS. Every round 2 id is closed, no critical or major finding exists, and round 2 introduced no IAM widening beyond the read-only bucket list it was meant to add. Under the two-round limit, R2-1 and R2-2 go to the human, who either schedules a small infra-engineer fix or accepts them.

MANUAL ACTION REQUIRED:
- The human decides on R2-1 and R2-2: fix or accept.
- The human decides whether to accept R2-4 (one shared list including the ECR layer bucket) or ask for a separate EMR list.
- The A-R3 change is an IAM change. It needs human security review (docs/agents.md section 7), together with the existing N3 and A-R3 bucket-list verification before the first EMR enable.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none (no hook block occurred)
NEXT GATE: the orchestrator presents the open items to the human (two-round limit).
