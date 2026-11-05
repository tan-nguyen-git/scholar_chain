# Phase 5 documentation-engineer summary (work orders 6, 9, 10, 12)

Written 2026-11-05. No `sbt` was run and nothing was committed by the author.

## Files
- `docs/entity-resolution.md`: created in work order 6; updated in work order 12.
- `docs/hadoop-jobs.md`: modified in the working tree (git status shows ` M`); it is the Hadoop J05/J06 document that `entity-resolution.md` cross-references. This summary is written from the file list, not from re-reading that edit; the exact sections changed in work orders 9 and 10 are not restated here (UNVERIFIED in this summary, see the diff).
- This file.

## Work order 12 changes to `docs/entity-resolution.md`
1. `thresholdSensitivityWarning` sibling key (section 11), checked against `eval/EvalMain.scala`.
2. `exact-identifier-groups-over-cap.jsonl` (sections 4 and 9), checked against `matching/Blocking.scala` and `matching/ResolutionRun.scala`. Over-cap groups still emit no pairs.
3. `researcherIdentity.humanReviewDecisions` bucket (section 11), checked against `eval/EvalMain.scala` and `eval/Evaluation.scala`. The statement "counted in overall" rests on the `EvalMain` note text and the code comment; the aggregation code was not traced in full.
4. Test counts refreshed to the orchestrator's observed run: core 511, hadoop 150, entity-resolution 88, spark 2, cross-module 214, dataset validation 43.
5. Three OPEN human decisions added to section 10 with no recommendation.

## Replayed vs not
- Replayed (read or grep of code and files): the code claims above.
- Not replayed: all `sbt` results (orchestrator's observation only), all ResolveMain, ReviewQueueMain and EvalMain runs, and any link check beyond path existence of named files.
