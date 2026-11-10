# Phase 7 commit

The human approved Phase 7 in `human-decision.md`, dated 11/10/2026. On 2026-11-10 they told the orchestrator in chat to "fix human decision ... then commit". The orchestrator filled the remaining blanks, marking each entry *(recorded by the orchestrator)*, and then created the commit. Nothing was pushed.

| Field | Value |
|---|---|
| Commit hash | `806b679` |
| Commit message | `phase-07: storage adapters and loading` |
| Branch | `main` |
| Base | `ebf885d` (`phase-06: record commit hash`) |
| Pushed | No. No push was requested. |
| Human decision | Approved. See `human-decision.md`, dated 2026-11-10. |

## Scope

- **Storage adapters and loaders** in `modules/storage`:
  - S3 curated copy, with a registry.
  - Neptune: an openCypher bulk-CSV generator and a `neptunedata` adapter.
  - The DynamoDB serving table.
  - S3 Vectors.

  They use the low-level AWS SDK v2 and `parquet-hadoop`. Verification uses in-memory fakes, and the bounded AWS integration tests are disabled by default.
- **Core contracts** in `modules/core`: storage ports, operational records, vector types, and golden files.
- **Spark producer changes** for decisions 10 and 12:
  - The drop counters use `count()` actions, not a driver-bound action.
  - The producer no longer emits unindexable summaries.
  - The manifest declares only `kind` as filterable.
- **Tests:** adversarial and cross-module contract tests over the real producer.
- **Build:** the `build.sbt` wiring and the dependency ledger, with its security floors.
- **Documentation:** `docs/storage.md` and the Phase 7 run records (`prompt.md`, `STATE.md`, `command-output.md`, `human-decision.md`, reports 01-08).
- **Also included:** the human's own edit to `docs/agent-runs/phase-06/commit.md` (one line removed), which the human confirmed in finding I7.

## Evidence verified immediately before the commit

- **`sbt check`:** EXIT=0 at 2026-11-10 14:57:38, 1370 s. 1,779 tests, 0 failed, 0 ignored, 4 canceled; the 4 are the AWS integration tests. `markTestRun` wrote the marker at 14:57. No Scala source in `modules/` or `tests/` was newer than the marker at commit time.
- **Review:** APPROVE WITH FINDINGS (report 06). The fresh re-review (report 08) also gave APPROVE WITH FINDINGS, with conditions C1-C4 closed.
- **Staging:** paths were staged explicitly, not with `git add -A`. 90 files changed.

## Not committed

- `target/**`: the run logs, the local Spark export and the event logs. These are ignored local artifacts.
- The nine empty junk directories left by the formatter hook. Git does not track empty directories. The human removes them.
- The staged formatter-hook patch in the session scratchpad. It is ratified but not applied, and `.claude/hooks/` is unchanged.

## Carried into Phase 8

- **Hook fixes:**
  - Apply the formatter patch.
  - Guard S1/S2 and D8 false positives.
  - The scoped `stop_hook_active` check (decision 17).
  - Record the operating rules in `docs/agents.md`.
- **storage-engineer:** L1, the bulk writer's row-count check, and L2, the bulk manifest's `rejectedCount`. Both must land before any bulk load.
- **spark-engineer:** I1, aligning the producer-side filterable test.
- **Unconfirmed before any cloud load:** the S3 Vectors filter wire form and the service limits. No confirmer is named yet.
- **Recorded gap:** `topic-institution-summary-v1` has no producer (decision 11). It carries into S08 and S09.
- **Carried conditions:**
  - `er-researcher-v1` is untuned, and Phase 5 finding F-C is open.
  - The approved-script registry is empty.
  - No AWS service has been contacted.
- **Code identity:** use `806b679` as the `code=` identity for any future run.
