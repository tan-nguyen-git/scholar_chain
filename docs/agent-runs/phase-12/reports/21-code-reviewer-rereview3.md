# Report 21: code-reviewer, narrow re-review of round 3

Source: verbatim model output of the code-reviewer subagent, assembled by the orchestrator. Handback number: 1. First line of the brief: "Phase 12 step e brief: narrow re-review of round 3 (code-reviewer)" (`briefs/21-code-reviewer-rereview3.md`). Timestamp: not recorded. Findings and CLOSED statuses are the reviewer's claims from reading; the reviewer ran nothing and the orchestrator has not independently re-verified them.

---

STATUS: COMPLETE
OWNER: code-reviewer (S13), read-only
WORK ORDER: /Users/roserobot456/Projects/scholar_chain/docs/agent-runs/phase-12/briefs/21-code-reviewer-rereview3.md (narrow re-review of round 3)
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: none (reviewer has no Bash). Read, Grep and Glob only. No hook blocked anything. No pattern used the guarded words. Nothing under `.terraform/` and no state file was read.
TEST RESULTS: none were pasted. The synthetic tests in report 20 (d3-verify.log) are the agent's claims. I did not see that log, and the orchestrator says it did not observe them either.
VALIDATION RESULTS: the brief says the orchestrator observed fmt, validate, `bash -n`, shellcheck and the classifier exit 0 for round 3. I did not see that output.

## Verdict: APPROVE

In the role contract's terms this is APPROVE WITH FINDINGS. All five round 3 ids are CLOSED by reading the code. There are no critical, major or minor findings. Three new items are info only, and none of them comes from round 3.

## FILES READ (all under /Users/roserobot456/Projects/scholar_chain/)
- docs/agent-runs/phase-12/: briefs/21, reports/19 and 20
- scripts/plan.sh and scripts/smoke-test.sh in full; scripts/run-bounded-pipeline.sh in full; scripts/cleanup.sh lines 30-279
- scripts/deploy.sh and scripts/rollback.sh, by Grep (every `$(`, every `if`, `elif` and `while`, and every multi-line substitution end)
- infra/terraform/README.md lines 134-145, 436-447 and 600-659, plus a Grep
- infra/terraform/environments/course/main.tf lines 145-174; course/variables.tf lines 286-311
- modules/identity/variables.tf lines 198-211; modules/emr/main.tf lines 20-47
- Greps of plan-classify.jq, roles_deploy.tf, roles_emr.tf, naming.tf and modules/ (for SNS and TF_CLI_ARGS)

## TABLE OF IDS

| Id | Status | Evidence |
|---|---|---|
| R2-1 | CLOSED | plan.sh:233-235: `SC_TF_DIR_REAL="$(cd "$SC_TF_DIR" && pwd -P)"`, then `find "$SC_TF_DIR_REAL" -maxdepth 1 \( -type f -o -type l \) \( -iname '*.tfvars' -o -iname '*.tfvars.json' -o -iname '*.auto.tfvars*' \) ! -iname 'course.example.tfvars' -print`. This runs in step 4, before `init` at :262. cleanup.sh:181-182 has the same expression on `$SC_TF_DIR_REAL`, which is pinned at :172-175 to the course root, and it runs before `init` at :225. Every expansion is quoted. Because find now starts at a real directory, it lists the entries. The root itself is `-type d`, so it is never printed. The example file is allowed in any case. Every other `*.tfvars*` name is refused (over-refusal only, fail closed). |
| R2-2 | CLOSED | `trap - ERR;` is the first command at plan.sh:319 and smoke-test.sh:197, 204, 231, 243, 271, 287, 305 and 318. run-bounded-pipeline.sh:411-414 (`sc_jar_head`) already had it. My site search (below) finds no assignment-in-condition and no `X="$(...)" \|\|/&&` site without it, including in deploy.sh and rollback.sh. Bash 3.2 runtime behaviour: UNVERIFIED by me. |
| R2-3 | CLOSED | README:626-631 covers the ListBucket requirement, the expected 403 (labelled UNVERIFIED) and the exit-2 refusal. This matches run-bounded-pipeline.sh:415-431 and :461-464. README:632-636 covers the race, which matches the code comment at :455-459. No other README claim became false. README:137-142 and 441-443 are still accurate. |
| R2-5 | CLOSED | course/main.tf:157-163 now says "only if the account setting is on (not managed by default...)". This agrees with emr/main.tf:38-43. |
| R2-6 | CLOSED | run-bounded-pipeline.sh:211-218: `sc_has_newline` uses `case "$1" in *$'\n'*`. `sc_is_run_id` at :221 refuses a newline before its grep at :222. `--dataset-id` and `--dataset-version` are refused at :279-280, before the greps at :281-282. Only after that are they used, in the printf at :322-323 and in `jq --arg` at :232-233. A user `--run-id` is first used after the check at :303. CR and tab stay rejected: each grep is anchored `^...$` with a character class that has neither, and grep's `$` matches only before LF. `--sample-size` and `--timeout-seconds` reject a newline through `sc_is_uint` (`*[!0-9]*`). `! f \|\| sc_fail` is exempt from both errexit and ERR, the same shape as the existing `sc_is_uint` callers. No new unquoted expansion was added. |

## ITEM 1: FULL SITE LIST (command substitution as an assignment in a condition, or `X="$(...)" ||/&&`)

| Site | `trap - ERR;` first | Failure expected |
|---|---|---|
| plan.sh:319 `if SC_APPLIED_NAMES="$(...output -json names...)"` | yes | yes (first plan, no output) |
| smoke-test.sh:197 SC_SVC | yes | yes (check failure) |
| smoke-test.sh:204 SC_IMAGE | yes | yes |
| smoke-test.sh:231 SC_SCAN | yes | yes |
| smoke-test.sh:243 SC_STATUS | yes | yes |
| smoke-test.sh:271 SC_FOUND (`aws \| jq` pipeline; pipefail keeps the status) | yes | yes |
| smoke-test.sh:287 SC_SFN_STATUS | yes | yes |
| smoke-test.sh:305 SC_NEP | yes | yes |
| smoke-test.sh:318 SC_EMR_STATE | yes | yes |
| run-bounded-pipeline.sh:411-414 SC_JAR_HEAD_OUT `\|\| rc=$?` | yes (:412) | yes (404) |
| deploy.sh, rollback.sh, cleanup.sh | no sites | n/a |

Sites without the trap: none.

Related forms I checked:
- `|| true` inside the substitution: cleanup.sh:229-231, 328-329, 335, 344 and 346, and deploy.sh:240 (`sc_meta`) and 307. Here the failing command is on the left of `||` inside the subshell, so ERR does not fire.
- smoke-test.sh:150 `[ ] || X="$(git ...)"`. The assignment is the last command of the list, so ERR fires and the failure stays fatal. This is correct.

The opposite risk:
- `trap - ERR` appears only in the 10 conditional sites above and in the `sc_on_err` handlers. It runs in the command-substitution subshell, so the parent's trap is untouched.
- Every substitution that must be fatal is an unconditional assignment, for example plan.sh:233, 298 and 299; cleanup.sh:172, 226 and 318; run-bounded-pipeline.sh:339, 367, 376 and 517; and every deploy.sh and rollback.sh assignment. None of them has the trap. Their failure still reaches the parent ERR trap through the assignment's status, so none relies on the subshell's trap.

## NEW FINDINGS (all info; owner infra-engineer; none caused by round 3)

**R3-1 | info, existed before round 3 | a substitution inside a `[ ]` argument fails open at run-bounded-pipeline.sh:450**
- Code: `[ -z "$(git -C "$SC_REPO_ROOT" status --porcelain)" ] || sc_fail ...`
- Failing input: `git status` itself fails after the sbt build (for example a corrupt index or a lock). The substitution is then empty and the test passes. The script continues, after the subshell (errtrace) prints a spurious FAIL/RESULT line.
- Impact: the post-build clean-tree check is skipped. The likelihood is very low. The tree was verified clean at :328, and the HEAD check at :451 fails closed.
- Fix (optional): assign first, unconditionally, then test.

**R3-2 | info, existed before round 3 | smoke-test.sh:198 has a substitution in a condition without the trap**
- Code: `[ "$(printf '%s' "$SC_SVC" | jq -r '.status // "MISSING"')" = "ACTIVE" ]`
- It is not an assignment, so it is outside R2-2's literal scope. If jq failed, the subshell could print a false RESULT FAIL line, while the check still fails closed.
- AWS returns JSON (or `null`, which jq handles), so this is practically unreachable.

**R3-3 | info, new in plan.sh, the same pattern already at cleanup.sh:172 | `cd` in `SC_TF_DIR_REAL` honours CDPATH**
- Code: plan.sh:233.
- Failing input: a relative SC_OPS_TF_DIR with CDPATH set. `cd` may print the path, so the value has two lines. find then fails, and ERR exits 1.
- Impact: fails closed, no bypass. Optional fix: `CDPATH= cd -- "$SC_TF_DIR"`.

## AREAS CHECKED WITH NO FINDING
- **Variables.** `SC_TF_DIR_REAL` is set before use in plan.sh. `SC_JAR_HEAD_RC` is set only on the error branch and read only there (:423 and :430). No variable that `set -u` needs is set only in a branch.
- **Exit codes.** They are unchanged. Refusals stay exit 2, and unexpected failures stay exit 1 through ERR. No branch became unreachable.
- **README and main.tf text** made false by round 3: none found.
- **Out-of-scope items**, read in their current state:
  - R2-4: roles_emr.tf:110 and naming.tf:135.
  - A-R5: plan-classify.jq:44.
  - A-R6: roles_deploy.tf:70-74.
  - A-R7: identity/variables.tf:206.
  - B-N2: course/variables.tf:307, non-null only.
  - S6-12: the `exec > >(...)` process substitutions remain in each script I read.
  - SNS: no `aws_sns_topic`.
  - TF_CLI_ARGS: still not handled, as recorded.
  - F4: emr/main.tf:24-28.
  - All of them show their recorded condition. I did not re-check B-N6, S6-13, F3, F7 or F8.
- **Scope.** infra/ and scripts/ are untracked, so I cannot diff them. Nothing I read looks changed outside the six files that report 20 lists.

## UNVERIFIED POINTS
- Whether, on bash 3.2.57, an ERR trap runs inside a conditional `$(...)`, and whether `trap - ERR` suppresses it. This is agent-observed only.
- The double FAIL/RESULT print for an unconditional failing substitution (report 20 RISKS). This is a disclosed residual from earlier rounds.
- Whether Terraform auto-loads case-variant var-file names on APFS. TF_CLI_ARGS behaviour.
- The S3 403/404 behaviour without ListBucket, and the AWS CLI error text.
- Whether StartExecution rejects a newline in the execution name. This is now moot.
- Every d3-verify.log result: fmt, validate, shellcheck, the classifier, and the find, errtrap and newline tests.

ASSUMPTIONS: severities are my judgement. I treated "scripts unregistered" as context, so nothing here is executable by agents yet.
RISKS: R3-1 is a fail-open on an unlikely git failure. Runtime claims rest on agent-only evidence.
FINDINGS: R3-1, R3-2 and R3-3, all info, owner infra-engineer, optional fixes as stated above.
VERDICT: APPROVE (APPROVE WITH FINDINGS)
MANUAL ACTION REQUIRED:
- The human decides whether to schedule the optional R3-1, R3-2 and R3-3 fixes or accept them.
- The earlier open decisions remain with the human: R2-4, and the A-R3 IAM security review.
- The orchestrator's own verification run of round 3 is still to be recorded as observed evidence.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none (no hook block occurred)
NEXT GATE: orchestrator verification and the human decision (the last review of Phase 12)
