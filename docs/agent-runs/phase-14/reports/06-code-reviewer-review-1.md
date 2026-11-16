# 06 code-reviewer: Phase 14 independent review 1

Source: final report as relayed to the orchestrator (hand-back message). Reproduced as received, with the harness indent removed. Not edited.

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: Phase 14 independent review (S13), read-only, branch phase-13, HEAD 024db90
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: none (reviewer has no Bash)

TEST RESULTS: none pasted. This is an evidence review, not a code change. I read the logs directly:
- target/phase14-plan-rerun.log lines 5547, 5792, 5881, 5888 and 5893: "Plan: 135 to add, 0 to change, 0 to destroy." / "COUNTS create=135 update=0 delete=0 replace=0 forget=0" / "REFUSE-COUNT 0" / "plan sha256: acedd2c0...ecab64a" / "SCHOLARCHAIN RESULT plan.sh OK exit=0".
- target/plan-run-s16.clean.log has the same lines with sha256 17871a99...ed3d.
- target/phase14-logs/smoke-cloud.log line 58: "SCHOLARCHAIN RESULT smoke-test.sh FAIL exit=5 failed_checks=1 http_check=NOT_RUN".

VALIDATION RESULTS: none pasted. The passing smoke run (exit 0, 0 failed) exists only as a record claim at the b0107b5 record line 64. Its log is not in the target/phase14-logs listing, which holds only smoke-cloud.log, the failing run.

ASSUMPTIONS
- I did not read ~/scholarchain-private, tfvars, state or .env files.
- I could not see git diffs or commit authorship.
- I could not see the transcripts of the hook blocks.
- I could not check whether the commit diff for 024db90 contains files other than the two records.

RISKS
- Apply and release success rests on the human's report and on later read-only calls that I could not re-run.
- The passing smoke log is missing from target/.

FINDINGS (ranked)

1. MEDIUM. The records omit the D9 heredoc block and the Edit retry (question 4).
- Evidence: grep of reports/deployments for D9, D8, "blocked" and "Edit tool" finds one hit, 2026-11-16-plan-course-b0107b5.md line 26. It mentions only a D8 block on the plan-log diff, and it says "(see the report)".
- The D9 false positive on the heredoc and the Edit append are not recorded. Neither is the orchestrator's D1 block on its plan-log grep.
- Section 16 rule 4 says a hook block is evidence. It must be reported with the exact refusal text, and you must not use a different tool to reach the blocked result.
- My judgment is based only on your description, which I could not verify. An Edit append of the same content after a Bash heredoc was blocked looks like the same result by another tool. The D9 text match was a false positive, and a record under reports/deployments is deploy-engineer's own tree. The intent, to write an owned file, was legitimate. Even so, it should be disclosed as a possible rule 4 deviation. The human should rule on whether it counts. The record does not disclose it.
- The D8 and D1 handling is compliant. The plan-log diff was "Not rerun in another form" (line 26), and your description says the same of the orchestrator's D1 block. The D8 refusal text is not quoted.
- Owner: deploy-engineer, to add a "Hook blocks" section with exact refusal text and the Edit retry. The orchestrator should add the D1 block to the phase evidence under docs/agent-runs. The human architect decides whether the Edit retry was a rule 4 breach.

2. MEDIUM. The record does not say deploy.sh was run with an agent-unverified sha, and it records a release that no agent saw happen.
- The apply (record lines 33-34) and the release (line 57) are correctly labelled "run by the human... reported... I did not run or observe". That satisfies question 1.
- The "Apply complete" report is never quoted with a source.
- The smoke test passing run (line 64) has no preserved log. target/phase14-logs/ holds only the failing smoke-cloud.log, so the success claim rests on the record alone.
- Owner: deploy-engineer. Save the passing smoke output to target/phase14-logs/ and cite its path. Re-run if the output was not captured.

3. MEDIUM. TF_VAR_allowed_account_ids was unset for both smoke runs (smoke log line 3, WARNING).
- Section 8 requires allowed_account_ids. The caller account was not checked, so the identity is assumed, not verified. The record discloses this (lines 38, 64).
- The records do not say that deploy.sh and plan.sh, which require it, were run with it set. Plan logs are not shown to confirm this.
- Owner: deploy-engineer (disclosure). The human decides whether to accept it.

4. LOW. "Per-type counts from the new log equal the per-type list" (b0107b5 line 25) has no recorded comparison output. The address diff was blocked and not retried.
- The per-address identity of the two plans is unverified. Only the totals (135/0/0) and the sha-in-meta are confirmed.
- "135 total unconfirmed" is correctly stated at line 51. Post-apply verification confirmed only some types: 9 tables, 4 buckets, 5 indexes, 8 roles, 2 endpoints.
- Owner: deploy-engineer. Run a no-change plan, or count the state through the human, to confirm 135.

5. LOW. Minor inaccuracies and gaps.
- The b338593 record line 20 names the run log "target/plan-run-s16.log". The file on disk is target/plan-run-s16.clean.log.
- The b338593 record carries date 2026-11-15 but the plan timestamp is UTC 2026-11-16. This is explained there, so it is fine.
- No rollback target (release record line 9: previous_release_sha=UNKNOWN). The S16 exit evidence asks for a rollback gate. This is the first release and the record states it.
- ECR holds 3 images: 1 tagged and 2 untagged. The "buildx by-product" explanation is explicitly an assumption, which is honest (line 66).
- Owner: deploy-engineer for the filename. For the others, record and accept.

6. INFORMATIONAL. The secrets are unfilled or unverified.
- Record line 69 says the three secrets' fill state is not verified. The image never started in ECS. services_desired_count is 0. There was no HTTP check.
- The records say this, and nothing claims otherwise. This is honest, but see the "not done" list below.

VERIFIED BY READING
- Q1: The records separate "observed", "reported" and "not verified" clearly. Apply and release are marked as reported and not observed. No success claim lacks a source, except the passing smoke log (finding 2).
- Q2: plan sha256 acedd2c0...ecab64a is the same in the b0107b5 record, its .meta (line 2), the plan log line 5888 and the release record line 11. Plan sha256 17871a99...ed3d matches its .meta and plan-run-s16.clean.log. The git_sha in each .meta equals the record's commit. plan_exit_code=2 matches. Counts 135/0/0 and REFUSE-COUNT 0 match both logs. The image tag and digest sha256:1eae309a...fc6a in the record equal the release record line 4. The ECR describe-images failure in the smoke log matches the record for exit 5.
- Q3: grep for 12-digit runs in reports/deployments finds none. There are no arn:aws, ecr hostnames, AKIA strings or tfvars content. The tfvars path is a placeholder. The smoke log shows the account as "<account>" (log line 18). Note: the smoke log (in target/, not a record) lists bucket names with a personal suffix "tnguy387". I could not check whether target/ is gitignored, so verify the commit diff does not include it.
- Q5: The files at issue are in reports/deployments, deploy-engineer's path under docs/agents.md section 3. I could not verify authorship, so the question is not answered. Your description says the orchestrator committed, which is allowed as assembling reports.
- Q6: See findings 2 to 5. The scripts' registry hashes are quoted correctly against section 8 for plan.sh (a0a9ccf6...) and smoke-test.sh (6b3d66c8...).

NOT VERIFIED
- The commit diffs and authorship of b0107b5 and 024db90.
- Whether the apply and release occurred, and the actual hash of the scripts.
- The 135-resource total after apply.
- The exact hook refusal texts.
- Section 8 conditions: that the enable_* flags are false and cleanup_mode is false after apply. I saw only the smoke SKIP lines for Neptune and EMR, and EMR was not observable (SCP deny).
- Whether my findings 1 and 2 are borne out beyond what you described.

VERDICT: APPROVE WITH FINDINGS

Rationale: no secrets or account ids exist in the records. The checksums, SHAs and counts are consistent across records, logs, .meta and the release record. Apply and release are honestly marked as human-run and reported, not observed. The weaknesses are disclosure gaps, not falsified claims: the hook blocks and the Edit retry are not in the records, the passing smoke log is missing, and the account check was not made. No floor invariant is shown weakened. I saw no script change.

MANUAL ACTION REQUIRED
- Human architect: decide whether the Edit retry after the D9 block counts as a rule 4 deviation. Accept or reject the unset TF_VAR_allowed_account_ids for the smoke test.
- Human: fill the three Secrets Manager records and decide when to raise services_desired_count.

The phase should not be called done until all of these are shown
- Disclosure of the D9, D8 and D1 blocks with refusal text, plus the Edit retry (deploy-engineer, orchestrator).
- The passing smoke log saved and cited (deploy-engineer).
- The 135-resource confirmation (a no-change plan) or an explicit waiver by the human.
- The secrets filled and verified, and the ECS task started and checked with a real HTTP check, or an explicit statement that S16 is "infrastructure up, service not running". "Smoke passed" today means ECR image present and ECS revision correct with desired 0.
- Rollback target UNKNOWN recorded as accepted (first release).
- An independent review of this review's source claims where the orchestrator re-reads the passing smoke log.

BLOCKED-ON OWNER: none for this verdict (deploy-engineer owns follow-ups above)
BLOCKED-ON EVIDENCE: the passing smoke log, the hook refusal texts, and the commit diffs
NEXT GATE: deploy-engineer amends the record (findings 1 to 5). The human architect ratifies Phase 14 after the secrets are filled and an end-to-end task start check is done or waived.
