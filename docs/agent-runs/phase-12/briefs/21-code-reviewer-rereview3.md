# Phase 12 step e brief: narrow re-review of round 3 (code-reviewer)

Stage S13. Written by the orchestrator 2026-11-12. One fresh reviewer, read-only, started at the human's request ("Review", chat, 2026-11-12). Scope: ONLY the round 3 changes in `reports/20-infra-engineer-repair3.md`, plus regressions they could cause. This is the last review of Phase 12.

## Subject
Round 3 claims (R2-1, R2-2, R2-3, R2-5, R2-6) against the current code: `scripts/plan.sh`, `scripts/cleanup.sh`, `scripts/smoke-test.sh`, `scripts/run-bounded-pipeline.sh` (and the other two scripts for the R2-2 pattern), `infra/terraform/README.md` (Accepted residuals), `infra/terraform/environments/course/main.tf` (lines about 150-165). Findings being fixed: `reports/19-code-reviewer-rereview2.md` (R2-1, R2-2, R2-3, R2-5, R2-6). Repair reports are CLAIMS: read the code. The orchestrator observed fmt, validate, `bash -n`, shellcheck and the classifier exit 0 for round 3; it did NOT observe the agent's synthetic tests, and it did not run the missing-trap site search (the first attempt was blocked by the hook and the Bash form was not retried).

## Rules
- Read, Grep, Glob only; edit and run nothing. Label every runtime, Terraform-semantics or AWS point you cannot confirm offline as UNVERIFIED. Cite file:line, a concrete failing input and impact for each finding. Severity critical, major, minor, info. Owner infra-engineer unless another is right.
- A hook block is evidence: report it verbatim, never work around it. Do not put the words for the Terraform apply or destroy commands, `.env`, `credentials` or `tfstate` in a pattern. Never read `.terraform/` or state files.

## What to check
1. **R2-2, the site search (the part nobody has observed):** find every command substitution used as the right side of an assignment in an `if` condition, or in `X="$(...)" || ...` / `&&` handling, in ALL SIX scripts (including `deploy.sh` and `rollback.sh`, which the agent says have none). For each, say whether `trap - ERR;` is the first command inside it and whether failure there is expected. List any site without the trap. Also check the opposite risk: does `trap - ERR` placed inside a substitution change behaviour of an UNEXPECTED failure (a substitution whose failure must be fatal)? Confirm that any substitution that must be fatal does not rely on the trap inside the subshell. Trace each smoke-test site the agent lists (about lines 197, 204, 231, 243, 271, 287, 305, 318) and plan.sh near 319.
2. **R2-1:** the `find` expression in plan.sh and cleanup.sh: `-iname` and the allowed example name, symlinked root, the order relative to `terraform init`, quoting; confirm the pinned real path is the one searched; confirm `course.example.tfvars` in any case is still allowed and nothing else is.
3. **R2-6:** `sc_has_newline` and `sc_is_run_id`; every path that consumes `--run-id`, `--dataset-id`, `--dataset-version` is covered before use; a CR or tab is still rejected by the later grep checks; no new unquoted expansion.
4. **R2-3, R2-5:** the README bullets and the main.tf sentence say what is true; no other README claim was made false.
5. **Regressions:** variables used but not declared; shellcheck-hidden problems (an unreachable branch, a changed exit code, a `set -e` interaction, `set -u` on a variable set only in a branch); README text now false; any change outside the five findings (compare the file list in report 20 with what you see; infra and scripts are untracked so you cannot diff: say so and note only what looks out of scope).
6. Out-of-scope items (R2-4, A-R5, A-R6, A-R7, B-N2, B-N6, S6-12, S6-13, the SNS topic, TF_CLI_ARGS, F3/F4/F7/F8) must be unchanged: confirm they still show their recorded condition, as far as you can by reading.

## Final report
ONE report: STATUS, FILES READ, TABLE of R2-1, R2-2, R2-3, R2-5, R2-6 with CLOSED / PARTLY / OPEN and evidence, the full site list for item 1, NEW FINDINGS (id, severity, file:line, failing input, impact, owner), AREAS CHECKED WITH NO FINDING, UNVERIFIED POINTS, VERDICT `APPROVE` or `REQUEST_CHANGES`.
