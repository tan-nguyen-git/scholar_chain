# Phase 8 commit

The human gave the orchestrator permission in chat on 2026-11-10 ("check human desision now, I give you permission and commit if no modify needed"). The orchestrator filled `human-decision.md` (marking every entry it recorded), found no modification needed, and created the commit. Nothing was pushed. The commit hash is recorded in the follow-up commit, as in Phases 6 and 7.

| Field | Value |
|---|---|
| Commit hash | `see the follow-up commit "phase-08: record commit hash"` |
| Commit message | `phase-08: embedding generation and vector index population` |
| Branch | `main` |
| Base | `b257fda` (`phase-08 step 0: ratified guard, stop-hook and operating-rule changes`) |
| Pushed | No. No push was requested. |
| Human decision | Permission to check and commit given in chat, 2026-11-10. See `human-decision.md`; two gate boxes are left unticked on purpose and the process episodes are open for the human. |

## Scope

- **Step 0 carried work** (step 0 itself is already committed as `b257fda`; this commit holds only what followed it):
  - storage L1, L2, I2: the bulk writer's row-count check, `rejectedCount` including decode refusals, the gate-1 test using `isWritableKey`.
  - spark I1: the producer-side filterable test aligned with the consumer's rule.
  - the fresh local DBLP 1k export, run `run-8d1e2f3a-0301-4000-8000-000000000301`, under ignored `target/phase8-spark/` (the S08/S09 input; not committed).
- **core (domain-engineer):** embedding contracts `model/Embedding.scala` and `ports/EmbeddingPorts.scala`, seven new `SchemaFamily` cases, seven golden files, `EmbeddingContractSpec`. D3: `attempts` is the total failed embedder calls (new required `forItem` argument).
- **rag (rag-engineer), new module tree `modules/rag/src`:** summary renderer, chunker, `LocalHashEmbedder` (`local-hash.v1-d1024`), work builder, runner, context producer, retrieval smoke tests (plumbing only).
- **storage (storage-engineer):** `modules/storage/.../embedding/*`: manifest-driven queue, text store with content-addressed pointers, identity registry, model-versioned targets (D1 injective slug), batch processor, run ledger, ingestion driver; D2, ledger rules, R1, R2, R4.
- **tests (test-engineer):** `tests/contracts` and `tests/adversarial`: 155 new tests, including the real-export check.
- **Documentation:** `docs/embeddings.md`, and the Phase 8 run records (`prompt.md`, `STATE.md`, `human-decision.md`, `commit.md`, `reports/`, `staged/`).
- **Not in this commit by design:** `.claude/**`, `CLAUDE.md`, `docs/agents.md` (already committed in `b257fda`), `build.sbt` and `project/` (unchanged).

## Evidence verified immediately before the commit

- **`sbt check`:** check #2, EXIT=0, 1292 s, completed 2026-11-10 21:52. Eight `Tests:` summaries, 0 failed: 1045, 150, 104, 67, 232 (4 canceled, the AWS integration tests), 95, 468, 43. The project-to-count mapping is inferred (the log does not label projects). `services` printed no test line (probably no test sources; unconfirmed). Check #1 failed at scalafmtCheck only on four files, no tests ran (`target/phase8-logs/check.log`); the owners reformatted them and a reviewer approved the fix.
- **Marker:** `.claude/.last-test-run` is dated 21:52. The orchestrator checked, immediately before staging, that no `.scala` or `.sbt` file under `modules/`, `tests/`, `project/` or `build.sbt` is newer than the marker, and that no sbt JVM was running.
- **Reviews:** first review APPROVE WITH FINDINGS; fresh re-review APPROVE WITH FINDINGS (findings 1-3, D1, D3 closed, finding 4 partial); short re-review of R1, R2, R4, R7 APPROVE; review of the format fixes APPROVE WITH FINDINGS. All read-only, by code reading. Rows in `STATE.md`.
- **Staging:** paths staged explicitly by directory (`modules/core`, `modules/rag`, `modules/storage`, `modules/spark`, `tests`, `docs/embeddings.md`, `docs/agent-runs/phase-08`), not `git add -A`. 165 files (115 under `docs/agent-runs/phase-08`).
- **Secret scan of the committed content (orchestrator):** the only pattern hit is `AKIAIOSFODNN7EXAMPLE` in `tests/adversarial/EmbeddingAdversarialSpec.scala`, AWS's published documentation example key used as a leak-test fixture, not a real secret. A filename-pattern scan was blocked by guard S1 (false positive on the pattern text) and was not retried; it was not performed.
- **Unverified at commit time:** the project-to-count mapping; `services` test line; that the four format fixes changed whitespace only (no baseline); `scalafmtSbtCheck` not separately labelled in the log.

## Not committed

- `target/**`: logs under `target/phase8-logs/`, the Phase 8 Spark export, forked test output. Ignored local artifacts.
- `.claude/.last-test-run` (ignored marker).

## Process episodes for the human (rule 16.4)

Recorded, not judged by the orchestrator. The human's judgement goes in `human-decision.md`.

- storage-engineer, step d: an S1-blocked `sed -i`, then the same edit with the Edit tool.
- storage-engineer, repair: two Bash python string-replace edits on its own files (no hook blocked them).
- orchestrator brief: a scratchpad `cp` with a `$S` destination was blocked by D8; the optional step was dropped, not rephrased.
- orchestrator, at commit: a filename-pattern scan was blocked by S1 and skipped, not rephrased.
- decision 20: the orchestrator read "Continue" as approval to fix R1, R2, R4, R7.

## Carried into Phase 9 and later

- **Open confirmations:** instructor approval of the ~1,062-unit corpus; the human's manual check of the S3 Vectors limits and filter wire form before any cloud write (decision 6).
- **Cloud work:** ingestion of 10,000+ vectors after Phases 12 and 14; cloud realisation of decision 18 (a vector bucket per model, or a versioned index name; no "current model" pointer yet); bucket-name length and trailing-character rules (R8).
- **Scheduled review findings:** first-review findings 5-8 (crash window between write and register; `lookupAny` depends on caller-supplied labels; no current-model pointer; stale vectors after a template change), R3, R5, R6, and the `EmbeddingRunLedger.scala:34` comment. Fixing any source file needs a new full `sbt check`.
- **Guard follow-up diff (factory-engineer):** F1-F4, `>&word`, review-07 docs findings 1-4. Needs its own review and ratification.
- **Recorded gap:** `topic-institution-summary-v1` stays empty (decision 5(b)).
- **Carried conditions:** `er-researcher-v1` untuned and unvalidated (F-C open); `j09-export:<run>` is snapshot-level provenance; the approved-script registry is empty; no AWS service contacted.
- **Code identity:** use the hash recorded in the follow-up commit as the `code=` identity for any future run.
