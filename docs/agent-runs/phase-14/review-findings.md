# Phase 14 review findings

Reviewer: `code-reviewer` (read-only). Full reports: `reports/06-code-reviewer-review-1.md` and `reports/11-code-reviewer-review-2.md`. No finding was changed here.

## Review 1 (HEAD 024db90): APPROVE WITH FINDINGS

| # | Severity | Finding | Owner | Status |
|---|---|---|---|---|
| 1 | Medium | Records omit the D9 heredoc block, the Edit-tool retry and the orchestrator's D1 block | deploy-engineer, orchestrator | Addressed in `reports/07` and this directory (`repairs.md`). The rule 4 ruling is pending the human |
| 2 | Medium | The passing smoke run had no saved log | deploy-engineer | Addressed by a captured rerun (`target/phase14-logs/smoke-cloud-pass.log`), labelled a rerun |
| 3 | Medium | `TF_VAR_allowed_account_ids` unset in smoke runs, so the caller account was not checked | deploy-engineer, human | Disclosed. Accepted as a recorded limit (reply "all recommanded"), see `human-decision.md` |
| 4 | Low | Per-type counts claimed equal without a recorded comparison; 135 total unconfirmed | deploy-engineer | Drift check run twice (`reports/08`, `reports/09`). 135 still not independently counted. Accepted as unconfirmed |
| 5 | Low | Wrong run-log filename, no rollback target, untagged ECR entries | deploy-engineer, record and accept | Filename fixed. Rollback UNKNOWN accepted. ECR entries still pending the human |
| 6 | Info | Secrets unfilled or unverified, no HTTP check | human | Pending the human |

## Review 2 (HEAD 50c94ec): APPROVE WITH FINDINGS

| # | Severity | Finding | Owner | Status |
|---|---|---|---|---|
| 1 | Medium | Stale "Open items" list contradicted the Human decisions section | deploy-engineer | Addressed in `reports/12` (annotated as superseded) |
| 2 | Medium | The recommendation text the human replied to was not recorded | orchestrator | Addressed in `reports/12`. The human has not confirmed item 3's restriction item by item (see `human-decision.md`) |
| 3 | Low | "(observed)" label on a relayed chat quote | deploy-engineer | Addressed in `reports/12` |
| 4 | Low | Review-status line out of date | orchestrator | Addressed in `reports/12` |
| 5 to 7 | Info | SECURITY-CHANGE classifier note, ownership, floor invariants | none | No action. The reviewer saw no ownership violation and no weakened floor invariant |

## Not reviewed

- The edits of `reports/12` (commit be4bfb3) and this run record have not had an independent review.
- The reviewer could not read the git diffs of the record commits, their authorship, the exact hook refusal texts in the agents' possession, or the 135 total in state.
