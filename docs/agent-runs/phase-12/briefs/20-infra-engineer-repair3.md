# Phase 12 step d, final small fix: brief (infra-engineer)

Stage S14, owner infra-engineer. Written by the orchestrator 2026-11-12. The two-round limit was reached; the human explicitly authorized this extra, narrow fix ("Run the small fix", chat, 2026-11-12). It is recorded as a human-authorized round 3 and is the last one. Scope is only the items below.

## Read first
`docs/agent-runs/phase-12/repairs.md` (section "Repair round 2") and `reports/19-code-reviewer-rereview2.md` (each finding has file, line, failing input, fix). Report claims are CLAIMS: check each against the code first; if one is wrong, say so with file and line instead of editing.

## Work list (only these)
- R2-1 (minor): the tfvars refusal must also catch a symlinked Terraform root. In `scripts/cleanup.sh` run the `find` on the already-pinned real path (`$SC_TF_DIR_REAL`); in `scripts/plan.sh` resolve the directory with `pwd -P` (or use `find -H`) before the `find`. Use `-iname` instead of `-name` for the three patterns if shellcheck stays clean (case-insensitive file systems); keep `course.example.tfvars` allowed (compare case-insensitively too). Test on synthetic directories in the scratchpad (a symlink to a dir containing `terraform.tfvars`, and a clean one) and report the real outputs.
- R2-2 (minor): put `trap - ERR;` as the first command inside every `$(...)` that sits in an `if X="$(...)"` condition (or any `X="$(cmd)" || ...` where failure is expected and handled), as `sc_jar_head` already does: `plan.sh` near line 311 and every such site in `smoke-test.sh` (about lines 194, 201, 228, 240, 268, 284, 302, 315). Search all six scripts for the same pattern (`if [A-Za-z_]*="\$(`) and fix every site. Re-run the synthetic bash 3.2 test (`/bin/bash`, `set -o errtrace`, the same ERR trap handler) before and after, and report that no `FAIL`/`RESULT` line is printed on the expected-false path while a real unexpected failure outside such a condition still triggers the trap and exits non-zero.
- R2-3 (info): add to README "Accepted residuals" (or the human actions): the operator profile needs `s3:ListBucket` on the curated bucket or a missing jar answers 403 and `run-bounded-pipeline.sh` refuses instead of building (UNVERIFIED AWS behaviour); and two runs of the same commit in the seconds between the re-check and the upload are not excluded.
- R2-5 (info): reword the stale first sentence at `environments/course/main.tf` about lines 157-158 to "only if the account setting is on (not managed by default)".
- R2-6 (info): in `scripts/run-bounded-pipeline.sh` reject any `--run-id`, `--dataset-id` or `--dataset-version` value that contains a newline (a bash `case`/`[[ ]]` test before the grep checks at about lines 212, 269, 270). Test with `$'run-...\nX'` and report the real result.

NOT in this fix (do not touch): R2-4 (stays as is, human sign-off recorded), A-R5, A-R6, A-R7, B-N2, B-N6, S6-12, S6-13, the SNS topic, TF_CLI_ARGS handling, every cross-owner item (F3, F4, F7, F8). No new features; no IAM change.

## Rules
- Never run `terraform plan`, `apply`, `destroy` or any cloud call. Allowed: `terraform fmt`, `terraform init -backend=false`, `terraform validate`, `bash -n`, `shellcheck`, `jq` and synthetic bash tests in the scratchpad. A hook block is evidence: report it verbatim, do NOT retry the same result with another tool, return BLOCKED-ON.
- Write and Edit tools only, literal absolute paths. No shell loops that write files, no `$VAR` write targets, no `rm`, no sed or python rewrites. Avoid the words `.env`, `credentials`, `tfstate` and the apply/destroy command words in Bash or Grep patterns.
- Do not touch the Scala `modules/**` tree, `.gitignore`, constitutional files or `docs/agent-runs/**`. Do not register scripts. No sbt.
- After your last edit, log fmt -check, init -backend=false, validate, `bash -n` and shellcheck for all six scripts, and the classifier parse in both modes with its three `--arg` inputs, to `/Users/roserobot456/Projects/scholar_chain/target/phase12-logs/d3-verify.log` with `EXIT=` lines.
- ONE final structured report: STATUS; a table with one row per finding id (fixed / disputed with evidence / not changed with reason, with file and line of the change); commands and synthetic test outputs actually run; assumptions versus observed; BLOCKED-ON. Do not claim a finding fixed without naming the change or a test you did not run.
