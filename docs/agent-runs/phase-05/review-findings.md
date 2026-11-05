# Phase 5 review findings

Reviewer: code-reviewer (read-only, no commands). Verdict on the first pass: **APPROVE WITH FINDINGS**. Per the work order, APPROVE WITH FINDINGS passes the gate only if the human accepts the findings in writing. That acceptance has not been given.

Evidence given to the reviewer: file paths and the orchestrator's own `sbt -batch check` result (exit 0; core 511, hadoop 150, entity-resolution 85, spark 2, cross-module 214, dataset validation 43). The reviewer did not see raw output, so test claims are "quoted", not "verified".

## Verified by reading (reviewer)
- Exact-ID conflicts do not merge silently: ExactRules, `ResolutionRun.settle` cannot-link, `Clusterer.cluster` refusal and transitive-contradiction rewrite.
- LLM adjudication: only the PROBABILISTIC UNRESOLVED in-band pairs are sent; ABSTAIN keeps UNRESOLVED; strict schema; the decided pair is always the one sent; cap; cache key includes input hash, prompt, model, policy versions.
- No reference to GoldLabel or the eval package from matching, features, normalize, review, io or hadoop; split is a pure hash of candidateId and seed; policy `tunedOnSplit` is null; weights and thresholds disclosed as expert-set and untuned.
- No agent-created gold labels found in the repo.
- Evaluation is reported per decision path, per sampling path, per split, with confusion matrix; no numbers exist.
- Hadoop does not decide matches; module boundaries hold in build.sbt; reducer memory bounded; oversize blocks recorded.
- The failing adversarial test was not weakened; the code was fixed.

## Findings
| Id | Severity | Owner | Finding | Status |
|---|---|---|---|---|
| F-A | medium | entity-resolution-engineer | Threshold sensitivity grid emitted on the EVALUATION split without a warning | routed (work order 11) |
| F-B | medium | human + entity-resolution-engineer | Reviewer sees the DBLP numeric suffix that rule 5 trusts; labels for those strata are not independent of the rule | OPEN, needs human decision (label instructions; report these strata separately) |
| F-C | medium | human + entity-resolution-engineer | Rule 5 accepts equal suffix-less DBLP labels (e.g. "Wei Zhang") at confidence 1.0; unverified assumption | OPEN, needs human decision |
| F-D | low-medium | entity-resolution-engineer | Exact-identifier groups over the cap are only counted, no per-group record | routed (work order 11) |
| F-E | low | entity-resolution-engineer | `Evaluation.decisionPath` maps HumanReview to the exact-ID row | routed (work order 11) |
| F-F | low | human | Plain different ORCIDs give REJECTED, not CONFLICT | OPEN, needs human confirmation |
| F-G | low | orchestrator | No report existed for the documentation work orders | resolved by report 05 once written |
| F-H | low | human | Work resolution not implemented (accepted by human decision 4 at the start of the phase; disclosed) | recorded |

## Orchestrator check of items the reviewer could not verify
- `git status` (observed): changes are limited to modules/core, modules/entity-resolution, modules/hadoop, tests/, docs/hadoop-jobs.md, docs/entity-resolution.md and docs/agent-runs/phase-05/. No change under `modules/spark`, `.claude`, `CLAUDE.md`, `docs/agents.md` or `.mcp.json`. No `datasets/samples/orcid` path appears in git status.

## Re-review (after work orders 11 and 12)
Verdict: **APPROVE WITH FINDINGS**. Orchestrator-observed check: exit 0; core 511, hadoop 150, entity-resolution 88, spark 2, cross-module 214, dataset validation 43.

- F-A closed (EvalMain.scala:152-155; EvaluationSpec.scala:349-362).
- F-D closed (Blocking.scala:221-254, ResolutionRun.scala:98-100, BlockingClusterSpec.scala:272-322). Over-cap groups still emit no pairs, so conflicts inside them are still not evaluated; they are now auditable.
- F-E closed (Evaluation.scala:136, 262-275; EvaluationSpec.scala:364-392).
- Leakage re-check after the new sink code: GoldLabel referenced only by eval/Evaluation.scala and eval/EvalMain.scala in main code.
- Policy digest pinned by test (PolicyAndScoringSpec); the resource directory is untracked, so no git diff proves it is unchanged.

New low findings:
1. The over-cap test does not assert decisions are identical to pre-change behaviour (rests on code reading). Optional, entity-resolution-engineer.
2. `ExactGroupOverCap.toJson` is module-local plain ujson, not covered by core contract tests. Disclosed in code. Optional.
3. `reports/05-documentation-engineer.md` does not list the sections changed by documentation work orders 9 and 10 (marked UNVERIFIED honestly). Open for documentation-engineer; the content of `docs/hadoop-jobs.md` itself was not reviewed in this pass.
4. Reviewer did not read `docs/entity-resolution.md` lines 3 and 48 in full.

## Gate status
Not passed. APPROVE WITH FINDINGS requires the human's written acceptance, including the open human decisions F-B, F-C, F-F. No acceptance has been given. The human-labelled evaluation has not run and cannot until labels exist.
