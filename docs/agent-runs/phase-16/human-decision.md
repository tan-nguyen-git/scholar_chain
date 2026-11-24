# Phase 16 human decision (final)

## Gate facts (OBSERVED unless marked)

| Item | Fact |
|---|---|
| Scope run | Groups 1, 2, 6 and 7 offline. Rule-derived benchmark `retrieval-answer-v1` (63 questions). No EMR, no Neptune, no live model calls. |
| Group 1, ER gold evaluation (v3) | n 165 (168 pairs, 3 CANNOT_DETERMINE excluded). tp 59, fp 0, fn 15, tn 42. Below the spec minimum of 200 (flag false). 32 suffix-dependent rows reported separately. Stub-abstain adjudication. Raw results frozen read-only with SHA256SUMS. |
| Group 1, first two attempts | v1 and v2 ran out of memory while sbt printed `[success]` and the log showed `EXIT=0`. Kept as superseded results. v3 filters decisions to the 168 labelled pairs (human-approved). Equivalence of filtered and full evaluation is argued, not tested. |
| Full check | First `scripts/check.sh` failed (exit 5) on `ServiceRequiredCasesSpec` case 7, an intermittent test. Fixed test-side (poll the store). Second `scripts/check.sh` exit 0. Rule 1 of section 16 holds: one retry, no third run. |
| Reviews | Four code-reviewer passes. Findings repaired by their owners. |
| Commit | `ecbbedb` (work), 120 files, 14117 insertions, 6 deletions; `c5d9437` (this record and `commit.md`). Branch phase-13, local only, never pushed. See `commit.md`. |
| Spend | USD 0 per the orchestrator brief, NOT ledger-confirmed. Dry-run records show `cloudCalls: 0`; no Phase 16 row exists in `docs/agent-runs/phase-15/cost-ledger.md`. No live API calls were made. |

## Decisions taken in chat (RELAYED from the human, 2026-11-23)

- Deadline is 2026-11-25.
- Run Phase 16 with the recommended defaults: groups 1, 2, 6, 7; rule-derived benchmark; no EMR, no Neptune.
- Fix the flaky test on the test side.
- Accepted the second manifest (keep disclosure).
- Gold labels: the human reviewed the model-suggested labels and corrected notes ("model-assisted, human-reviewed"). Per-pair review depth is relayed, not recorded per pair.
- Document the converter `labellerRole` value (`HUMAN_ANNOTATOR`) as a waiver: it overstates who annotated.
- Rerun group 1 with a larger heap once, then v3 with filtered decisions.
- Latency (group 5): skip, report as missing.
- Spot-check of the benchmark: model-reviewed, 7 rows, pending the human's confirmation.
- Large output `target/phase16-er-gold*` (about 7.5 GB, gitignored): kept for now.

## Not run (reported as such)

Groups 3 and 4 (retrieval and answer quality), group 2 real-data duplicate, orphan, edge-support and provenance audit, group 5 latency (p50, p95, p99), and clean-checkout success.

## Still pending the human

| # | Item |
|---|---|
| a | Confirm or override the model-reviewed 7-row benchmark spot-check (rows 1, 5, 6, 7 need a raw-cohort check). |
| b | Decide archive or delete of `target/phase16-er-gold*`, after submission. |
| c | Decide on push. Nothing is pushed. |
| d | Follow-ups for owners: the evaluator loads all decisions into memory; a failed `runMain` still ends with `[success]` and `EXIT=0`. |
| e | Small leftover: line 5 of `docs/phase-16-evaluation.md` says three review passes, it was four. |

## Ratification statement

Human architect's ratification: Approved

Date: Nov 23, 2026

Ratified scope: commits `ecbbedb` and `c5d9437`, the Phase 16 evaluation report and measured results for groups 1, 2, 6 and 7, and the benchmark `retrieval-answer-v1`. The pending items above stay open.
