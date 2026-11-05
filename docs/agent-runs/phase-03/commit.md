# Phase 3 commit

Owner: human architect. Written by the orchestrator at the human's request on 2026-11-04.

| Field | Value |
|---|---|
| Commit hash | 67f05566af65ab45a860dfa6b837e7fa5adde8e3 |
| Commit message | phase-03: contracts, configuration, dataset manifests |
| Branch | main (local; not pushed) |

Scope notes, as committed:

- 148 files. The five ORCID API payload files (`datasets/samples/orcid/*.json`) are deliberately NOT in the commit: redistribution rights are unresolved. A local rule in `.git/info/exclude` keeps them unstaged on this machine only. The rule is not part of the repository.
- The commit includes early Hadoop, entity-resolution and Spark code (S04 to S06) that was not reviewed as a Phase 3 deliverable. Re-review it in Phases 4 to 6.
- A fresh clone fails `sbt check` until the ORCID payload decision is resolved, because the dataset-validation tests and the five-work integration test read those files.
- No constitutional file changed. Human ratification is not recorded in the commit itself; see `human-decision.md`.

Phase 2 commit, for reference: `4f8934696550e5431245602bc95ac662af7cb9c4`.
