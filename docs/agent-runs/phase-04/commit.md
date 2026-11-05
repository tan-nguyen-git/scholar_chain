# Phase 4 commit

Owner: human architect. Written by the orchestrator at the human's request on 2026-11-05.

| Field | Value |
|---|---|
| Commit hash | b15f3f5a21e06d61b0abb4b94e6708208e4390f6 |
| Commit message | phase-04: Hadoop MapReduce ingestion, identifier join, team and pair expansion, Spark export |
| Branch | main |
| Pushed | Yes, at the human's request, together with the follow-up commit that records this file (see `git log`) |

Scope notes, as committed:

- 59 files changed (10,505 insertions, 5 deletions): `modules/core` (14), `modules/hadoop` (23), `tests/adversarial`, `tests/contracts`, `tests/integration`, `docs/hadoop-jobs.md`, `docs/agent-runs/phase-04/`, and `.gitignore`.
- `sbt -batch check` exit 0 on the committed tree, run by the orchestrator immediately before the commit: core 399, hadoop 105, entity-resolution 11, spark 2, cross-module 108, dataset validation 43; failed 0, ignored 0.
- Three independent code-reviewer verdicts, all APPROVE WITH FINDINGS (see `review-findings.md`). The human decision is recorded in `human-decision.md`, as the human saved it.
- Scope: J01, J02, J03, J04, J07, J08, J09 done. J05 blocking and J06 candidate join are deferred to Phase 5.
- `.gitignore` now ignores `datasets/samples/orcid/*.json`. The five ORCID API payload files are NOT in the commit; redistribution rights are unresolved. A fresh clone fails `sbt check` until that decision is made, because the dataset-validation tests and the five-work integration test read those files.
- No constitutional file, `modules/spark` or `modules/entity-resolution` file changed.
- Open items carried forward (details in `review-findings.md`, `repairs.md`): F3 (`CoauthorPairCandidate` positions at schemaVersion 1), F-R2 per-reducer counter limit to check on a cluster before S15, the `format-scala.sh` path defect (factory-engineer), Spark envelope versus bare J09 lines (Phase 6), legacy `DblpMapReduce` kept for entity-resolution's `BoundedLinkageRunner`.

Phase 3 commit, for reference: `67f05566af65ab45a860dfa6b837e7fa5adde8e3`.
