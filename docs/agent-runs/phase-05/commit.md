# Phase 5 commit

Owner: human architect. Written by the orchestrator at the human's request on 2026-11-05.

| Field | Value |
|---|---|
| Commit hash | 8a92caa379c6a2f764da71a8c88c762ae59a49ff |
| Commit message | phase-05: entity resolution policy, features, adjudication port, review queue, Hadoop blocking and candidate join |
| Branch | main |
| Pushed | No. Not pushed; the human has not asked for a push. |

Scope notes, as committed:

- 89 files changed (16,969 insertions, 29 deletions): `modules/core`, `modules/entity-resolution`, `modules/hadoop`, `tests/adversarial`, `tests/contracts`, `docs/entity-resolution.md`, `docs/hadoop-jobs.md`, `docs/agent-runs/phase-05/`. The commit was made from explicitly named paths, not `git add -A`.
- `sbt -batch check` exit 0 on the committed tree, run by the orchestrator immediately before the commit: core 511, hadoop 150, entity-resolution 88, spark 2, cross-module 214, dataset validation 43; failed 0, ignored 0.
- Two independent code-reviewer verdicts, both APPROVE WITH FINDINGS (see `review-findings.md`). The human decision is recorded in `human-decision.md` as the human saved it: APPROVED, 11/05/2026.
- Scope: researcher-identity resolution only (policy `er-researcher-v1`, expert-set and untuned thresholds); core ER contracts; J05 blocking (two passes) and J06 candidate join; adjudication port with offline abstain stub; label-free review queue of 420 items (289 EVALUATION, 131 TUNING); evaluation tooling.
- **Not done, and recorded honestly:** the gold-label evaluation has NOT run. No human labels exist, so there are no precision, recall, F1 or confusion-matrix numbers. The human ticked the gate boxes for the labelled-evaluation lines in `human-decision.md` while they were marked NOT MET YET; this commit records that approval as approval of the build, not as evidence that the labelled evaluation exists. The labelled evaluation and the human decisions F-B, F-C, F-F remain open follow-ups.
- No real LLM call, cloud resource, EMR run or full-corpus download was used.
- `datasets/samples/orcid/*.json` is NOT in the commit (checked: 0 staged). A fresh clone fails `sbt check` until the ORCID payload decision is made.
- No constitutional file, `modules/spark` or Phase 4 output changed.
- Open items carried forward: see `human-decision.md` and `review-findings.md` (F-B, F-C, F-F; F-R2 counter limit for J05 and J06; Phase 6 `AuthorshipRecord` `matchDecisionId` gap; `ConflictKind` text; legacy classes kept; `format-scala.sh` path defect and its empty junk directories).

Phase 4 commit, for reference: `b15f3f5a21e06d61b0abb4b94e6708208e4390f6`.
