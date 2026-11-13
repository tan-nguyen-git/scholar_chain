# Phase 12 step e brief: re-review of repair round 2 (code-reviewer)

Stage S13. Written by the orchestrator 2026-11-12. One fresh reviewer, read-only. Scope: ONLY what round 2 changed, plus regressions it could cause. This follows the two-round limit: anything still open after this review goes to the human.

## Subject
The round 2 claims in `reports/18-infra-engineer-repair2.md` (your table of changes, with file and line) against the current code under `infra/terraform/**` and `scripts/*.sh`, `scripts/lib/plan-classify.jq`. The findings being fixed are in `reports/15`, `16`, `17` (A-R1, A-R2, A-R3, A-R4, B-N1, B-N3, B-N4, B-N5, B-N7, N-C1 to N-C7, and the vectors header). Repair reports are CLAIMS: read the code.

## Rules
- Read, Grep, Glob only; edit and run nothing. Label every AWS, Terraform-semantics or runtime point you cannot confirm offline as UNVERIFIED. Cite file:line, a concrete failing input and impact for every finding. Severity critical, major, minor, info. Owner infra-engineer unless another owner is right.
- A hook block is evidence: report it verbatim. Do not put the words for the Terraform apply or destroy commands, `.env`, `credentials` or `tfstate` in a Grep pattern. Never read `.terraform/` or state files.

## What to check
1. For each id above: CLOSED / PARTLY / OPEN with the file and line that proves it.
2. The A-R3 change is an IAM change: read `modules/identity/roles_emr.tf`, `modules/identity/variables.tf`, `environments/course/main.tf` and `naming.tf` for the merged list. Confirm the statement is still read-only `s3:GetObject` on named bucket object ARNs, that the new required identity input is supplied by the root, that the validation regex accepts the default entries and rejects a wildcard, and that nothing else in the role widened. Note the agent says the list now includes the ECR layer bucket, which EMR does not need: judge whether that is acceptable least privilege or should be a separate list.
3. The mask regexes in all six scripts: read each one; confirm the six copies are identical or explain differences; look for any way the new rules (quoted 12 digits, `registry_id` style attributes, tightened trailing class) could mask part of a 40-hex SHA, a 64-hex sha256, a run id or a version string, or fail to mask an ARN account id.
4. N-C3 `sc_jar_head` and the re-check before the upload: trace the control flow for present, absent (404), 403, network error and the race between re-check and upload; look at `trap - ERR` handling and `set -e` interactions on bash 3.2 (the macOS default); check the refusal paths exit non-zero with evidence.
5. A-R4 tfvars refusal in plan.sh and cleanup.sh: the `find` expression (symlinks, hidden files, `-maxdepth 1`), the order relative to `terraform init`, and that `course.example.tfvars` stays allowed.
6. N-C2: every `ps ... | grep` and every remaining `grep -q` in `scripts/`; the three `printf | grep -Eq` leftovers the agent says cannot SIGPIPE: confirm or dispute.
7. Regressions: any variable used but not declared, any output a script reads that no longer exists, any new `*` in IAM, any README claim made false by round 2, and the agent's disclosed pre-existing risk (bash 3.2 ERR trap firing inside `if X="$(...)"`, for example `plan.sh` near the first-apply path): say whether it would print misleading FAIL lines or alter exit codes on a normal path, and how severe.
8. Confirm A-R5, A-R6, A-R7, B-N2, B-N6, S6-12, S6-13, the SNS topic and F3/F4/F7/F8 were NOT changed (they are out of scope and recorded).

## Final report
ONE report: STATUS, FILES READ, TABLE of ids with CLOSED / PARTLY / OPEN and evidence, NEW FINDINGS (id, severity, file:line, failing input, impact, owner), AREAS CHECKED WITH NO FINDING, UNVERIFIED POINTS, VERDICT `APPROVE` or `REQUEST_CHANGES`.
