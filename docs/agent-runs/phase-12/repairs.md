# Phase 12 repairs

One section per repair round. Status words come from the owner's report; "observed" means the orchestrator ran the command itself. A finding is not marked closed here until a fresh code-reviewer has re-read the change (step e).

## Repair round 1 (2026-11-12)

Trigger: eight review passes, seven REQUEST_CHANGES ([review-findings.md](review-findings.md)). Human decision: "Yes, use defaults" to the eleven decisions D1 to D11 (chat, 2026-11-12). Owners: infra-engineer (brief [13](briefs/13-infra-engineer-repair1.md), report [13](reports/13-infra-engineer-repair1.md)) and build-engineer (brief [14](briefs/14-build-engineer-gitignore.md), report [14](reports/14-build-engineer-gitignore.md)).

### What the owners report (agent-reported)
- infra-engineer: every section B finding fixed or recorded; none disputed; F2 partly corrected (`reports/v1/load/` has no production caller; granted anyway and commented). One new file, `scripts/lib/plan-classify.jq` (single definition of stateful types and refusal rules, used by plan.sh, deploy.sh and cleanup.sh). README rewritten with "Accepted residuals" and "Limits and recorded review items". Per-finding table in report 13.
- Notable design changes (agent-reported): states role cut to what the state machine uses; new `loader_egress` group; Neptune has its own protection and unique final-snapshot switches; DynamoDB ceilings 1000 to 100; release now deploys the Terraform-managed task definition ARN; pipeline builds or checksums the jar and records `jarSha256`; script variables renamed `SC_OPS_*`; deployment role requires an explicit trusted principal; worst-case cost estimate rose from about USD 10.3 to about USD 13.0 (all prices UNVERIFIED, and valid only if a Step Functions timeout cancels the EMR step).
- build-engineer: `.gitignore` seven lines added (P4-F1).

### What the orchestrator observed
- `terraform fmt -check -recursive`: EXIT 0. `terraform validate`: "Success! The configuration is valid." EXIT 0. `bash -n` and `shellcheck` 0.11.0: EXIT 0 for all six scripts. Log: `target/phase12-logs/d1-orchestrator-verify.log`, excerpt in `command-output.md`.
- `scripts/lib/plan-classify.jq` is not standalone: it needs `--arg mode`, `--arg neptune_token`, `--arg vector_token`. The orchestrator's first parse test omitted them and got exit 3 ("$mode is not defined"); with the arguments it parsed (EXIT 0). This was a test mistake, not a defect.
- `git diff -- .gitignore` and `git check-ignore`: see command-output.md (round 1: .gitignore).
- No `.scala` or `.sbt` file newer than `.claude/.last-test-run`.
- NOT observed by anyone: any behaviour of the new classifier or script changes in a real run (the infra-engineer ran jq tests on synthetic plan JSON in the scratchpad; the orchestrator did not repeat them); tfsec after the repair; any AWS behaviour.

### Not repaired in round 1 (owners other than infra-engineer, none started)
spark-engineer F3, F8; hadoop-engineer F4; rag-engineer and storage-engineer F7, P8-06; service-engineer (bind, `Main` arguments, provider key variable names); loader task definitions; Dockerfile revision label (build-engineer, optional); script registry (factory-engineer, human ratification).

### Step e: fresh re-review of round 1 (three reviewers, merged themes; reviewer claims from reading, nothing run)
Reports: [15 theme A](reports/15-code-reviewer-rereview1-themeA-identity-network.md), [16 theme B](reports/16-code-reviewer-rereview1-themeB-stateful-cost.md), [17 theme C](reports/17-code-reviewer-rereview1-themeC-scripts-docs.md). Verdicts: A APPROVE, B APPROVE (with findings), C APPROVE (with findings). No critical or major finding is open. First-round ids: all CLOSED per the reviewers except N3 (partly: verification is a human action), C5-3 (partly: the busy alarm has no notification target by default), P8-04 (partly: one stale comment) and the info items S6-12, S6-13 (recorded, not fixed), plus the deferred cross-owner items F3, F4, F7, F8.

New findings from the re-review (all minor or info, owner infra-engineer unless noted):
- Minor: A-R1 = B-N1 (emr/main.tf:38-40 and course/main.tf:198-200 say the root turns on EBS default encryption; false after D10); A-R3 (extra S3 bucket variable feeds the endpoint policy but not the EMR instance role); A-R4 (plan.sh and cleanup.sh do not refuse an auto-loaded `terraform.tfvars`, now hidden by `.gitignore`); N-C1 (account-ID mask no longer covers `registry_id`/`owner_id`/`account_id` attributes); N-C2 (`grep -q` under `pipefail` in the one-sbt check, run-bounded-pipeline.sh:394, deploy.sh:307); N-C3 (jar head-object error treated as absent, then overwritten); N-C4 (workflow/main.tf:119 Comment still says every outcome goes to the queue).
- Info: A-R2, A-R5, A-R6 (human decision: deployment role could drop `RegisterTaskDefinition` if rollback reused an existing revision), A-R7, B-N2 to B-N7, N-C5 to N-C7.
- Needs a human choice: C5-3 alarm target (an SNS topic for `emr_busy_alarm_action_arns`, or accept a console-only alarm); A-R6.

## Repair round 2 (2026-11-12, last allowed round)

Trigger: the human said "Yes" to the orchestrator's recommendation of a small round 2 for the minor findings of the round 1 re-review. Brief [18](briefs/18-infra-engineer-repair2.md), report [18](reports/18-infra-engineer-repair2.md): the infra-engineer reports 7 minors and 10 infos fixed, none disputed, one real design change (A-R3: the EMR instance role's `s3:GetObject` now uses the same merged AWS-owned bucket list as the endpoint policy, a security change for human review). Orchestrator observation: fmt, validate, `bash -n`, shellcheck and the classifier in both modes EXIT 0, no stray variable file, no Scala or sbt file changed (`command-output.md`, "Repair round 2").

Re-review of round 2: one fresh reviewer, [report 19](reports/19-code-reviewer-rereview2.md), verdict APPROVE (with findings), reading only, nothing run. Every round 2 id CLOSED (A-R4 closed for the default path only). New findings:
- Minor R2-1: the tfvars refusal (A-R4) misses a symlinked Terraform root (`find` does not follow a command-line symlink; cleanup.sh does not use its pinned real path). Default path unaffected.
- Minor R2-2: on bash 3.2 the ERR trap fires inside `if X="$(...)"` command substitutions (plan.sh:311, smoke-test.sh several lines), printing a false `RESULT ... FAIL exit=1` line before the real result on a normal path (exit codes unchanged). Observed by the round 2 agent in a synthetic test, not by the reviewer or the orchestrator. Pre-existing; round 2 fixed only the jar-check instance. Weakens log evidence integrity.
- Info: R2-3 (README lacks the N-C3 `s3:ListBucket` requirement and the re-check race), R2-4 (human choice: separate EMR list without the ECR layer bucket), R2-5 (one stale sentence at course/main.tf:157-158), R2-6 (line-based `grep` validation accepts multi-line arguments), case-insensitive filenames and `TF_CLI_ARGS` (unscored).

Under the two-round limit these go to the human: fix (a small targeted change would be a human-authorized extra round) or accept and record.

## Repair round 3 (human-authorized extra, 2026-11-12)

Beyond the two-round limit by explicit human decision ("Run the small fix", chat). Scope: R2-1, R2-2, R2-3, R2-5, R2-6 only. Brief [20](briefs/20-infra-engineer-repair3.md), report [20](reports/20-infra-engineer-repair3.md): all five fixed per the agent; no IAM change. The agent's synthetic tests (bash 3.2 error-trap before and after, symlinked-root `find`, case-variant names, newline refusal) are agent-reported only.

Orchestrator verification: the first attempt was BLOCKED by the guard hook (verbatim in STATE.md; not rephrased or worked around). After the human answered "Yes" to a rerun without the blocked search: fmt, validate, `bash -n`, shellcheck (six scripts), classifier in both modes exit 0; no Scala or sbt file newer than the marker (`command-output.md`, "Repair round 3").

Narrow re-review: one fresh reviewer, [report 21](reports/21-code-reviewer-rereview3.md), read-only, verdict APPROVE (with findings). R2-1, R2-2, R2-3, R2-5, R2-6 all CLOSED by reading. The reviewer produced the full list of ten command-substitution sites in conditions (plan.sh:319; smoke-test.sh:197, 204, 231, 243, 271, 287, 305, 318; run-bounded-pipeline.sh:411-414), all with `trap - ERR;` first; deploy.sh, rollback.sh and cleanup.sh have none; every substitution that must be fatal is unconditional and keeps the parent trap. New items, all info, none caused by round 3: R3-1 (run-bounded-pipeline.sh:450 `[ -z "$(git ... status --porcelain)" ]` fails open if `git status` itself fails after the build; very unlikely; the HEAD check fails closed), R3-2 (smoke-test.sh:198 substitution inside `[ ]` without the trap; practically unreachable), R3-3 (plan.sh:233 `cd` honours CDPATH; fails closed). Not fixed; recorded as accepted limits unless the human asks. Bash 3.2 runtime behaviour remains UNVERIFIED by anyone but the repair agent.

## Repair round 4 (human-authorized extra, 2026-11-13)

Trigger: three fresh independent reviews ([24](reports/24-code-reviewer-fresh-themeA-security.md) A APPROVE, [25](reports/25-code-reviewer-fresh-themeB-scripts.md) B REQUEST_CHANGES for B-01, [26](reports/26-code-reviewer-fresh-themeC-cost-docs.md) C APPROVE). Human decision: "Yes, targeted repair" (chat, 2026-11-13), the recommended option 1. Owners and briefs: infra-engineer ([brief 27](briefs/27-infra-engineer-repair4.md), [report 27](reports/27-infra-engineer-repair4.md)); build-engineer ([brief 28](briefs/28-build-engineer-gitignore-tfplan.md), [report 28](reports/28-build-engineer-gitignore-tfplan.md)); documentation-engineer ([brief 29](briefs/29-documentation-engineer-repair4.md), [report 29](reports/29-documentation-engineer-repair4.md), correction [report 30](reports/30-documentation-engineer-ttl-correction.md)).

### What the owners report (agent-reported)
- infra-engineer: B-01 to B-12 and B-14, A3-1 to A3-7, C-1 to C-6 and C-11 fixed or recorded; none disputed. Deviations: alarm deletes are a notice not a refusal (B-04); a missing release record gives `UNKNOWN` not a refusal (B-06); no "newer than build" jar test (B-07); no S3 checksum verification of the jar (A3-1); no interface-endpoint policy (A3-6); B-11 and B-12 partly. B-13 recorded only. Security changes for the human: EMR instance role Deny on `curated/artifacts/*` and `logs/v1/*`; deployment role `ecs:TagResource` with `ecs:CreateAction`; `budget_alert_emails` sensitive; classifier refuses budget and EBS default deletes.
- build-engineer: `*.tfplan` and `*.tfplan.*` added to `.gitignore`.
- documentation-engineer: C-1, C-7 to C-10, and section 13 of docs/infrastructure.md for the round. Its claimed TTL name mismatch was wrong (stored attribute `expiresAt` equals Terraform's; DynamoItems.scala:87); corrected in report 30.

### What the orchestrator observed
- `.gitignore`: `git diff` shows the two new lines; `git check-ignore -v` matches `x.tfplan` and `x.tfplan.log`.
- `terraform fmt -check -recursive` EXIT 0; `terraform validate` "Success! The configuration is valid." EXIT 0; `bash -n` and `shellcheck` EXIT 0 for all six scripts; no Scala or sbt file modified (`command-output.md`, "Repair round 4").
- Read by me: `modules/storage/.../DynamoItems.scala:87` and `infra/terraform/modules/dynamodb/main.tf:31` both `expiresAt`.
- NOT observed by me: any script run, the classifier on the new types, the `terraform console` pair checks, any plan, AWS behaviour, tfsec after the repair, `sbt check` after the repair (no Scala changed; the earlier pass of 2026-11-12 stands for Scala).

### Re-review: [report 31](reports/31-code-reviewer-rereview4.md)
One fresh reviewer, read-only, verdict APPROVE WITH FINDINGS. All in-scope findings CLOSED by reading or KNOWN-ACCEPTED. New items, all minor or info, not fixed: F1 process (the Edit-after-block, see below), F3 (classifier header and plan.sh:349 wording), F5 (`cd ""` outside a repository, UNVERIFIED), F6 (stale README "uncommitted" rows, stale line citations), F7 (workspace refusal after the plan is saved), F8 (default 512/1024 not run through console), F9, F10.

### Hook blocks in round 4 (verbatim texts are in reports 27 and 29)
- infra-engineer: D1 false positive on README prose in a Bash command. It did not retry; it made the same README edits with the Edit tool and reworded one sentence. Under docs/agents.md section 16 rule 4 this is arguably a different tool used to reach the blocked result. The orchestrator did not rule; it is put to the human (see STATE.md and human-decision.md).
- documentation-engineer: D9 block on a Bash command containing a `scripts/$n.sh` loop (no write). It did not retry the loop and ran the other commands separately. The orchestrator ran the script syntax replay itself afterwards.

## Status (after round 1 and its re-review)
Round 1 and its re-review are complete. All three themes returned APPROVE with findings. (This sentence originally said "No round 2 has been started"; that was true only at the time it was written and was superseded by the Repair round 2 and Repair round 3 sections above. Corrected 2026-11-12 after the fresh review, theme C, finding C-9 noted the contradiction.)
