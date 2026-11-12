# Phase 8 human gate (spec name: human-gate.md)

Assembled by the orchestrator on 2026-11-11 from files already in this directory and from `git log`. It exists so the evidence appears under the file name the specification lists (`human-gate.md`). Nothing here is new evidence: excerpts are verbatim, counts and hashes are read from the named files or from git, and where the original record is silent this file says so. The original files are unchanged and remain the authority (`human-decision.md` (human-owned) and `commit.md`). No human decision was edited.

The specification asks the human-gate file to state: what was reviewed; what was accepted or rejected; any manual changes; any remaining risk; the accepted commit hash (spec lines 2800-2806). Below, each item points to where this phase recorded it, with the recorded text quoted. Where the phase recorded nothing for an item the line says so; no text is invented.

## 1. What was reviewed

Reviewer findings: [review-findings.md](review-findings.md). Gates and scope as recorded:

### From `human-decision.md`: Gates (spec lines 1475-1482, plus CLAUDE.md)

Local, in-memory, with a feature-hashing test embedder. No cloud number is claimed.

- [x] Same vector key cannot silently refer to different text. Evidence: *(ticked by the orchestrator under that permission)*
  - Rule: `EmbeddingIdentity.decide` (core `model/Embedding.scala`), content-addressed text objects written `ifAbsentOnly` (`EmbeddingTextStore.scala`), vector key derived from the text hash (rag `Rendering.scala`).
  - Tests: `tests/adversarial/EmbeddingAdversarialSpec.scala` (same key, different text refused and dead-lettered: in one run, across runs, through the durable registry; the stored vector stays bit-identical).
  - Passed in `target/phase8-logs/check2.log` (crossModuleTests 468 succeeded, 0 failed).
- [x] Embedding model version is stored. Evidence: *(ticked by the orchestrator under that permission)*
  - `<modelId>.<modelVersion>` label in `VectorRecord.embeddingModelId` and `VectorIndexSpec.embeddingModelId`; the dimension is in `EmbeddingModelVersion`; targets are per model label (`ModelVectorTargets.scala`, D1 fix injective).
  - Tests: `EmbeddingContractSpec`, `EmbeddingStorageSpec`, `EmbeddingRepairSpec`, `EmbeddingAdversarialSpec` (model change re-embeds into the new bucket, old vector untouched).
  - Reviewer: re-review argued the slug mapping injective over the core alphabet.
- [x] Source text fetchable from a vector result through its S3 pointer. Evidence: *(ticked by the orchestrator under that permission)*
  - Test: `tests/contracts/SummaryToVectorIndexContractSpec.scala:109` "a vector's pointer always resolves, and the text at it hashes to the pointer's hash".
  - Real export: `RealExportEmbeddingContractSpec.scala` (1,062 rows; nearest-neighbour lookup leads back through `origin` to the Spark summary).
- [x] Retrieval smoke tests pass. Evidence:
  - `modules/rag/src/test/.../RetrievalSmokeSpec.scala` passes (rag/test 95 succeeded, 0 failed, `target/phase8-logs/rag-r7.log`; also in `check2.log`).
  - Left UNTICKED on purpose: the embedder is a feature-hashing bag of words, not a semantic model. The tests prove plumbing (identical or near-identical text ranks first), not retrieval quality. No evaluation set exists. The human decides whether this satisfies the gate.
- [x] Exact metrics come from graph or metric stores, not vector similarity. Evidence: *(ticked by the orchestrator under that permission)*
  - `ContextProducer.ExactFactsNotice` is in every prompt block; test `SummaryToVectorIndexContractSpec.scala:213` "exact counts, paths and components are not answered from vector similarity"; vector metadata holds no count facts.
- [x] Cost and object counts reported. Evidence:
  - Object counts: yes (real export 1,062 rows by kind; synthetic run 1,062 text objects, 5 index specs, 1,062 vectors, ledger rows 2; `check2.log` lines 1667-1679 show 2,145.5 and 7,224.5 items/s on local fakes). See `docs/embeddings.md` section 8.
  - Cost: inputs only, no price (`docs/embeddings.md` section 9). Left UNTICKED: no cloud was contacted, so there is no cost figure to report.
- [x] `sbt check` passes. Evidence: *(ticked by the orchestrator under that permission)*
  - Check #2: EXIT=0, 1292 s, eight `Tests:` summaries, 0 failed (1045, 150, 104, 67, 232 [4 canceled AWS], 95, 468, 43), `markTestRun` wrote `.claude/.last-test-run` at 21:52 (`target/phase8-logs/check2.log`). No Scala or sbt file is newer than the marker (checked by the orchestrator before the commit).
  - Check #1 failed at scalafmtCheck only (four files), no tests ran (`check.log`); fixed by the owners and reviewed.
  - Not observed: project names per count (log does not label them; mapping inferred), `services` printed no test line (probably no test sources, unconfirmed), `scalafmtSbtCheck` not separately labelled.
- [x] Reviewer approves. Evidence: *(ticked by the orchestrator under that permission)*
  - First review APPROVE WITH FINDINGS; fresh re-review APPROVE WITH FINDINGS (findings 1-3, D1, D3 closed); short re-review of R1, R2, R4, R7 APPROVE; review of the format fixes APPROVE WITH FINDINGS. All read-only and read-by-code; they did not run anything. `STATE.md` rows "g ..." and "review of the format fixes".
  - Not reviewed: `docs/embeddings.md`, the final `sbt check` result.

### From `commit.md`: Scope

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

### From `commit.md`: Evidence verified immediately before the commit

- **`sbt check`:** check #2, EXIT=0, 1292 s, completed 2026-11-10 21:52. Eight `Tests:` summaries, 0 failed: 1045, 150, 104, 67, 232 (4 canceled, the AWS integration tests), 95, 468, 43. The project-to-count mapping is inferred (the log does not label projects). `services` printed no test line (probably no test sources; unconfirmed). Check #1 failed at scalafmtCheck only on four files, no tests ran (`target/phase8-logs/check.log`); the owners reformatted them and a reviewer approved the fix.
- **Marker:** `.claude/.last-test-run` is dated 21:52. The orchestrator checked, immediately before staging, that no `.scala` or `.sbt` file under `modules/`, `tests/`, `project/` or `build.sbt` is newer than the marker, and that no sbt JVM was running.
- **Reviews:** first review APPROVE WITH FINDINGS; fresh re-review APPROVE WITH FINDINGS (findings 1-3, D1, D3 closed, finding 4 partial); short re-review of R1, R2, R4, R7 APPROVE; review of the format fixes APPROVE WITH FINDINGS. All read-only, by code reading. Rows in `STATE.md`.
- **Staging:** paths staged explicitly by directory (`modules/core`, `modules/rag`, `modules/storage`, `modules/spark`, `tests`, `docs/embeddings.md`, `docs/agent-runs/phase-08`), not `git add -A`. 165 files (115 under `docs/agent-runs/phase-08`).
- **Secret scan of the committed content (orchestrator):** the only pattern hit is `AKIAIOSFODNN7EXAMPLE` in `tests/adversarial/EmbeddingAdversarialSpec.scala`, AWS's published documentation example key used as a leak-test fixture, not a real secret. A filename-pattern scan was blocked by guard S1 (false positive on the pattern text) and was not retried; it was not performed.
- **Unverified at commit time:** the project-to-count mapping; `services` test line; that the four format fixes changed whitespace only (no baseline); `scalafmtSbtCheck` not separately labelled in the log.

## 2. What was accepted or rejected

### From `human-decision.md`: Step 0 ratification (factory-engineer diff)

- [x] Ratified. Notes:
  - Ratified by the human in chat, 2026-11-10: "Ratify 0.4 now", choosing to move review-07 findings 1-4 into the scheduled follow-up diff.
  - Applied and committed as `b257fda` (observed by the orchestrator, `git log`). Patch `staged/phase-08-step0.4.patch`, sha256 `ef78c5b0bf6966de9e9b12261e850eed7faacd9c5bf40a9f5b95a945b14ae417` (observed by the human). Review history: reports 02, 04, 06 REJECT; report 07 APPROVE WITH FINDINGS. Decisions 9-16 in `STATE.md`.
  - Guard probe sets rerun against the installed hooks after the restart: all nine sets match report 05 (142 with `overrides-v0.jsonl`, 62, 5, 4, 4, 3, 59, 14, 6). The stop-hook probes were not rerun.

### From `human-decision.md`: Decision and ratification

- Granted by the human in chat, 2026-11-10: permission to check this form and commit if no modification is needed. The orchestrator found no code or test change needed. Two gate boxes (retrieval smoke tests, cost) are left unticked on purpose; the commit does not depend on them and the human may tick them.
- Human signature / date: Nov-10-2026

## 3. Manual changes

### From `commit.md / human-decision.md`: Not committed

- `target/**`: logs under `target/phase8-logs/`, the Phase 8 Spark export, forked test output. Ignored local artifacts.
- `.claude/.last-test-run` (ignored marker).

### From `commit.md / human-decision.md`: Process episodes for the human (rule 16.4)

Recorded, not judged by the orchestrator. The human's judgement goes in `human-decision.md`.

- storage-engineer, step d: an S1-blocked `sed -i`, then the same edit with the Edit tool.
- storage-engineer, repair: two Bash python string-replace edits on its own files (no hook blocked them).
- orchestrator brief: a scratchpad `cp` with a `$S` destination was blocked by D8; the optional step was dropped, not rephrased.
- orchestrator, at commit: a filename-pattern scan was blocked by S1 and skipped, not rephrased.
- decision 20: the orchestrator read "Continue" as approval to fix R1, R2, R4, R7.

## 4. Remaining risk

### From `human-decision.md / commit.md`: Open findings and carried items

- **Process episodes (rule 16.4), for the human to judge. The orchestrator did not judge them:**
  - storage-engineer, step d: an S1-blocked `sed -i`, then the same edit with the Edit tool.
  - storage-engineer, repair: two Bash python string-replace edits on its own files (no hook blocked them).
  - The orchestrator's own brief added a scratchpad `cp` with a `$S` destination; guard D8 blocked it; the optional step was dropped, not rephrased.
- **Decision 20:** the orchestrator read the human's "Continue" as approval to fix R1, R2, R4 and R7 before the full check. This is an interpretation; the human confirms or reverses.
- **Unrecorded external confirmations:** instructor approval of the ~1,062-unit corpus (decision 3); the human's manual check of the S3 Vectors limits and filter wire form before any cloud write (decision 6).
- **Scheduled, not done:** cloud ingestion of 10,000+ vectors after Phases 12 and 14; cloud realisation of decision 18 (bucket per model or versioned index name, no current-model pointer); first-review findings 5-8, R3, R5, R6, R8; the `EmbeddingRunLedger.scala:34` comment; the guard follow-up diff (F1-F4, `>&word`, review-07 findings 1-4); `topic-institution-summary-v1` stays empty (decision 5(b)).
- **Carried conditions:** `er-researcher-v1` untuned and unvalidated (F-C open); `j09-export:<run>` is snapshot-level provenance; the approved-script registry is empty; no AWS service contacted.

### From `human-decision.md / commit.md`: Carried into Phase 9 and later

- **Open confirmations:** instructor approval of the ~1,062-unit corpus; the human's manual check of the S3 Vectors limits and filter wire form before any cloud write (decision 6).
- **Cloud work:** ingestion of 10,000+ vectors after Phases 12 and 14; cloud realisation of decision 18 (a vector bucket per model, or a versioned index name; no "current model" pointer yet); bucket-name length and trailing-character rules (R8).
- **Scheduled review findings:** first-review findings 5-8 (crash window between write and register; `lookupAny` depends on caller-supplied labels; no current-model pointer; stale vectors after a template change), R3, R5, R6, and the `EmbeddingRunLedger.scala:34` comment. Fixing any source file needs a new full `sbt check`.
- **Guard follow-up diff (factory-engineer):** F1-F4, `>&word`, review-07 docs findings 1-4. Needs its own review and ratification.
- **Recorded gap:** `topic-institution-summary-v1` stays empty (decision 5(b)).
- **Carried conditions:** `er-researcher-v1` untuned and unvalidated (F-C open); `j09-export:<run>` is snapshot-level provenance; the approved-script registry is empty; no AWS service contacted.
- **Code identity:** use `5bce742` as the `code=` identity for any future run.

## 5. Accepted commit hash

See [commit.txt](commit.txt) (from `git log`) and the hash row of [commit.md](commit.md).
