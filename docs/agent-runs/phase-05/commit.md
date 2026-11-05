# Phase 5 commit

Owner: human architect. Outline prepared by the orchestrator at the human's request. NOTHING HAS BEEN COMMITTED. Fill the blanks after the commit, or ask the orchestrator to.

| Field | Value |
|---|---|
| Commit hash | __________ |
| Commit message (proposed) | phase-05: entity resolution policy, features, adjudication port, review queue, Hadoop blocking and candidate join |
| Branch | main |
| Pushed | __________ |

## Scope notes (draft, verify before committing with `git status`)

- Changed or new areas observed in `git status` on the working tree: `modules/core` (new `EntityResolution.scala`, enum and id additions, 8 golden files, contract spec), `modules/entity-resolution` (new normalization, features, matching, adjudication, review queue, evaluation, policy and feature-config resources, delivered review queue, tests; legacy files only got a header comment), `modules/hadoop` (J05 and J06 blocking jobs, runtime changes, J04 AUTHOR_MENTION fix, golden vectors v1 and v2, policy copy, expected output, tests), `tests/adversarial` and `tests/contracts` (new Er* specs), `docs/entity-resolution.md`, `docs/hadoop-jobs.md`, `docs/agent-runs/phase-05/`.
- `sbt -batch check` exit 0 on the working tree, run by the orchestrator: core 511, hadoop 150, entity-resolution 88, spark 2, cross-module 214, dataset validation 43; failed 0, ignored 0. Re-run immediately before committing, because anything edited since will make the Stop-hook marker stale.
- Code-reviewer verdicts: APPROVE WITH FINDINGS (first pass) and APPROVE WITH FINDINGS (re-review). See `review-findings.md`. Your decision is in `human-decision.md`.
- Not in this commit by design: `datasets/samples/orcid/*.json` (ignored; confirm none is staged), `modules/spark`, constitutional files (none changed).
- Not done: the gold-label evaluation (no human labels), any cloud/EMR run, any real LLM call.
- Review queue files under `modules/entity-resolution/review-queue/er-researcher-v1/` are included; decide whether to commit them BEFORE or AFTER you finish labelling, and whether the committed queue is frozen as the gold-set source.
- Junk empty directories from the `format-scala.sh` defect (e.g. `modules/*/modules/...`, `modules/*/tests/...`) are untracked empty directories; git ignores them, but clean them up.

## Open items carried forward

See `human-decision.md` (open findings, carried-forward list).

Phase 4 commit, for reference: `b15f3f5a21e06d61b0abb4b94e6708208e4390f6`.
