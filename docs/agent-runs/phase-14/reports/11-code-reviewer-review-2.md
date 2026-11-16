# 11 code-reviewer: Phase 14 follow-up independent review 2

Source: final report as relayed to the orchestrator (hand-back message). Reproduced as received, with the harness indent removed. Not edited.

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: Phase 14 follow-up independent review (S13), commits b4412d8, 89b1ea5, be59013, 50c94ec, HEAD 50c94ec
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: none (reviewer has no Bash)
TEST RESULTS: none pasted. Log evidence read directly: target/phase14-logs/smoke-cloud-pass.log, plan-postapply.log, plan-postapply-admin.log, the 89b1ea5 .meta file.
VALIDATION RESULTS: log lines quoted in the findings below.

ASSUMPTIONS
- Earlier findings 1 to 5 are inferred from the work order's parenthetical list (hook-block disclosure, passing smoke log, account-check line, filename fix). I do not have my earlier report's text, so "finding 5, filename fix" is read as the 2026-11-15 record's name and date. The filename is consistent with its content: the record says 2026-11-15 and the plan timestamp is 20261116T014819Z.
- I did not read the git diffs. I read the two records at HEAD and judged the "added lines" from the records' content.

RISKS
- The new Human decisions section rests on a chat reply I cannot see. Whether the human was shown a recommendation for each item is NOT VERIFIED.
- Verified: the commit-message block (d) is described as the orchestrator's account, and I did not observe those commits.

VERIFIED BY READING

1. Earlier findings.
- Finding 1, hook blocks: addressed.
  - The b0107b5 record lines 86-91 list blocks (a) to (d), with D1, D9, D8 and D9 refusal text, marked as elided where applicable.
  - Line 89 says the Edit-tool append after the D9 block is for the human to rule on under rule 4.
  - Line 91 discloses the commit-message block.
- Finding 2, smoke log: addressed. Lines 77-81 cite target/phase14-logs/smoke-cloud-pass.log, which exists. It contains the following:
  - Line 17: "CHECK ecr-image PASS scholarchain-course-services:b0107b54... present (scan status None)".
  - Line 52: "CHECK http SKIP NOT RUN".
  - Line 56: "SCHOLARCHAIN RESULT smoke-test.sh OK exit=0 failed_checks=0 http_check=NOT_RUN".
  - Line 57: "EXIT=0".
  - The record honestly says it is a rerun and not a verbatim capture of the first pass.
- Finding 3, account check: addressed. Lines 83-84 quote the warning. The same warning is in smoke-cloud-pass.log line 3 and smoke-cloud.log line 3. The plan-run logs are marked UNVERIFIED.
- Finding 5, filename: nothing wrong visible.
- Finding 4 was not listed in the work order, so I did not check it.

2. Drift-run claims against the logs.
- Readonly run (plan-postapply.log):
  - Line 13: git sha b4412d8685475801e2ec428c91dd5d3822c3a446.
  - Line 243: image tag change from b0107b54406217de8a3f2dd7011b48b22548dcab to b4412d8685475801e2ec428c91dd5d3822c3a446.
  - Line 269: "Plan: 1 to add, 0 to change, 1 to destroy."
  - Line 284: 403 AccessDeniedException.
  - Line 291: "STEP 7/9 terraform-plan FAIL".
  - Lines 292-293: "RESULT plan.sh FAIL exit=3" and "EXIT=3".
  - The tfplan and tfplan.log exist and no .meta exists, as the record says.
  - 129 "Refreshing state" lines, as claimed.
- Admin run (plan-postapply-admin.log):
  - Line 13: git sha 89b1ea545882b96448e9c334b8ed9cc650159e72.
  - Line 256: hostPort 8080 removed.
  - Line 277: "Plan: 1 to add, 0 to change, 1 to destroy."
  - Line 292: "changes present (exit 2)".
  - Line 295: COUNTS replace=1.
  - Line 297: SECURITY-CHANGE module.compute.aws_ecs_task_definition.services actions=delete+create.
  - Line 298: REFUSE-COUNT 0.
  - Lines 310-311: "RESULT plan.sh OK exit=0" and "EXIT=0".
  - 135 "Refreshing state" lines, as claimed.
  - The .meta file shows plan_sha256=0b2c77cb7694acd7f590eff255c3eca1e86c5875be52ab440e1ab93ff57c3292, git_sha 89b1ea5, plan_exit_code=2, matching the record.
- Not verified: the removal of mountPoints, systemControls and volumesFrom (I checked hostPort only). The earlier plan sha acedd2c0... and the release record values were not re-read, because the records already cite them from the earlier review. The 135 refreshing-state count is a log-text count, as the record itself says.

3. Human decisions section (record lines 164-188).
- The interpretation is flagged clearly as the orchestrator's, in three places: line 169 ("That is the orchestrator's interpretation, not a separate statement by the human on each item"), line 166 ("relayed to me ... I did not observe the chat") and line 188.
- Rule 4 stays pending. Lines 180-181 say "(a) ... still pending ... The orchestrator did not recommend a ruling, and 'all recommended' is not read as one." Good.
- Concern: items 3 and 2 are marked ACCEPTED or "recommendation was NOT to change policy". Item 3's rule that the 89b1ea5 and b4412d8 plans "must not be applied or passed to deploy.sh" reads as a fresh restriction. The human may only have seen the item as a statement about the pin. Whether each recommendation was shown to the human is unverifiable here. The record cannot prove it.
- Item 6 says S16 exit evidence is NOT met, which is honest.

4. Account IDs, secrets, tfvars, apply approval.
- A 12-digit regex over reports/deployments found no matches. The records mask the account as <acct> or <account>. The tfvars path is a placeholder and its content is not recorded. No secret values appear. Secret names appear only as names.
- The raw logs under target/ DO contain an account ID in Refreshing-state lines (for example the budget id on admin-log line 61) and resource ids. This is not in the records. I did not copy the value. Confirm target/ stays gitignored.
- No statement approves the b4412d8 or 89b1ea5 plans for apply. The record says the reverse (lines 161 and 174).

5. Observed versus assumed.
- I found nothing claimed as observed that the logs contradict.
- Caveat: the "Approval (observed)" heading, line 136, quotes a chat reply "Yes, use admin". That is relayed, not observable from the logs. Rename it "relayed".
- Line 159 ("State matches configuration apart from the listed entry") is the strongest claim. It is partly supported, because the plan ran to completion under admin. It is still an inference from a plan, not a state check. The record caveats it next to the claim.

FINDINGS (ranked)
1. MEDIUM, contradictory and stale: "Open items for the human architect" (b0107b5 record lines 123-132) says "All pending the human architect" for items (ii), (v), (vi) and (vii). The Human decisions section (lines 164-188) now accepts (ii) as item 1, (v) as item 5, and (vii) as items 2 and 3, as "ACCEPTED". Item (vi) (three ECR entries, two untagged) appears in neither list after the decisions. A reader will see a pending and an accepted status for the same item. Owner: deploy-engineer.
   Recommended wording: mark the old section "superseded for items (ii), (v), (vii) by Human decisions below. Pending are (i), (iii), (vi) and the scale-up", and add (vi) explicitly to the pending list in the Human decisions section. Alternatively, rename the old header "Open items as of the amendment, status superseded below" and append "-> see Human decisions item N" to each line.
2. MEDIUM: "Human decisions" items 1 to 6 carry the orchestrator's recommendation, but the recommendation text is not recorded. The record states only the decision. Owner: orchestrator, to paste the recommendation list verbatim into the work order or run record. Without it nobody can check what "all recommanded" accepted. The new restriction on applying the two later plan files (item 3) especially needs the human's explicit confirmation.
3. LOW: the label "(observed)" on the "Approval" heading (line 136) is for a relayed chat quote. The "Gates (observed)" headings are fine. Owner: deploy-engineer.
4. LOW: line 185 says commits b4412d8, 89b1ea5 and be59013 and this section have had no independent review. That is true until this report. Owner: orchestrator, to update after this review.
5. INFO: line 153 labels SECURITY-CHANGE as an assumption (a classifier hit on the task definition) and the log supports "no IAM, KMS or secret address" only through the single-entry plan. The record handles this correctly.
6. INFO, ownership: both files are under reports/deployments/, which is owned by deploy-engineer. I saw no ownership violation. I did not diff the commits, so I cannot confirm that no other file changed. The work order says only these two files were touched.
7. INFO, floor invariants: nothing in the records weakens one. The records disclose the hook blocks and do not claim a bypass.

VERDICT: APPROVE WITH FINDINGS

MANUAL ACTION REQUIRED (human)
- Fill the three Secrets Manager records.
- Rule the section 16 rule 4 question on the Edit-tool append after the D9 block.
- Confirm that "all recommanded" covers each of the six items, including the new "do not apply the b4412d8 and 89b1ea5 plans" restriction.
- Approve any scale-up with a cost estimate.
- Decide whether an HTTP or runtime check is wanted. There is no ingress, so it would need a change first.
- Decide whether to accept the three ECR entries and the lack of an account check (the account-check acceptance is recorded as item 1).

What an agent could still do
- Fix the stale "Open items" wording (deploy-engineer, finding 1).
- Record the recommendation text (finding 2).
- Fix the "(observed)" label (finding 3).
- Update the "Review status" line to cite this review.
- Re-run the smoke test later to confirm ECR contents.
- If the human wants a clean drift result, the options are as follows. Either way, whether to pin the plan image tag to the released one is a human choice.
  - infra-engineer authors a plan.sh option to keep the released tag. That would change a registered script and its hash, so it needs a constitutional diff.
  - Re-run plan.sh at a commit whose tag matches.

Not done by agents or not yet possible: no running service, no HTTP check, and no secrets, so S16 exit evidence is unmet. That is why Phase 14 cannot yet be called done.

BLOCKED-ON OWNER: none for this review
BLOCKED-ON EVIDENCE: not applicable. Missing evidence: the orchestrator's recommendation text, and the git diffs of the four commits (not pasted).
NEXT GATE: deploy-engineer amends the "Open items" wording and the labels, then orchestrator-assigned fresh review of that amendment. After that the human decisions on secrets, rule 4, scale-up and the HTTP check are needed before S16 can close.
