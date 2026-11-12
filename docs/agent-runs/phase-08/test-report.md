# Phase 8 test report (spec name: test-report.md)

Assembled by the orchestrator on 2026-11-11 from files already in this directory and from `git log`. It exists so the evidence appears under the file name the specification lists (`test-report.md`). Nothing here is new evidence: excerpts are verbatim, counts and hashes are read from the named files or from git, and where the original record is silent this file says so. The original files are unchanged and remain the authority (`command-output.md`, test-engineer files under `reports/`, and `STATE.md`). No human decision was edited.

No file under `reports/` is named as a test report.

Test-count lines found in `command-output.md` (verbatim, first 15):

- EXIT=1
- [info] Total number of tests run: 1045
- [info] Tests: succeeded 1045, failed 0, canceled 0, ignored 0, pending 0
- [info] Total number of tests run: 150
- [info] Tests: succeeded 150, failed 0, canceled 0, ignored 0, pending 0
- [info] Total number of tests run: 104
- [info] Tests: succeeded 104, failed 0, canceled 0, ignored 0, pending 0
- [info] Total number of tests run: 67
- [info] Tests: succeeded 67, failed 0, canceled 0, ignored 0, pending 0
- [info] Total number of tests run: 232
- [info] Tests: succeeded 232, failed 0, canceled 4, ignored 0, pending 0
- [info] Total number of tests run: 95
- [info] Tests: succeeded 95, failed 0, canceled 0, ignored 0, pending 0
- [info] Total number of tests run: 468
- [info] Tests: succeeded 468, failed 0, canceled 0, ignored 0, pending 0

Test-count lines found in `STATE.md` (verbatim, first 15):

- | 0.2 storage L1, L2 (+I2) | storage-engineer | DONE 2026-11-10 (uncommitted, 4 files in modules/storage). Orchestrator read `target/phase8-logs/storage-l1l2.log`: `storage/test` 180 succeeded, 0 failed, 4 canceled (AWS), EXIT=0. 
- | 0.3 spark I1 + fresh export | spark-engineer | DONE 2026-11-10 (test edit uncommitted). Orchestrator read logs: `sparkAnalytics/test` 67 succeeded, 0 failed, EXIT=0 (`target/phase8-logs/spark-i1.log`); export EXIT=0 (`spark-expo
- | a domain-engineer | DONE 2026-11-10 (uncommitted). Orchestrator read `target/phase8-logs/core-embedding.log`: `core/test` 1044 succeeded, 0 failed, EXIT=0. Additive only (Embedding.scala, EmbeddingPorts.scala, 7 goldens, Embeddi
- | c rag-engineer | DONE 2026-11-10 (uncommitted, new `modules/rag/src/**`, `prompts/` untouched). Orchestrator read `target/phase8-logs/rag-embedding.log`: `rag/test` 91 succeeded, 0 failed, EXIT=0; grep found no storage/spark imp
- | d storage-engineer | DONE 2026-11-10 (uncommitted, new `modules/storage/src/**/embedding/`). Orchestrator read `target/phase8-logs/storage-embedding.log`: `storage/test` 215 succeeded, 0 failed, 4 canceled (AWS), EXIT=0; no rag/
- | e test-engineer | TESTS WRITTEN, 4 FAIL (2026-11-10, uncommitted, 5 new files under `tests/`). Orchestrator read `target/phase8-logs/cross-module.log`: `crossModuleTests/test` 464 succeeded, 4 failed, EXIT=1 (313 existing + 155 
- | D1 fix, storage-engineer | DONE 2026-11-10 (uncommitted): `ModelVectorTargets.slug` now injective over case (`-u<hex>` suffix for cased labels). Orchestrator read `target/phase8-logs/storage-d1.log`: `storage/test` 216 succeeded
- | D3 core + rag fix | DONE 2026-11-10 (uncommitted). Orchestrator read logs: `core-d3.log` core/test 1045 succeeded, 0 failed, EXIT=0 (new signature `forItem(item, reason, detail, attempts, deadLetteredAt, provenance)`, required a
- | D2 + ledger + rounds + storage forItem sites, storage-engineer | DONE 2026-11-10 (uncommitted). Orchestrator read `storage-d2.log`: `storage/test` 229 succeeded, 0 failed, 4 canceled, EXIT=0 (14 new tests in `EmbeddingRepairSpec
- | tests forItem site + cross-module rerun, test-engineer | DONE 2026-11-10 (uncommitted). Orchestrator read `cross-module-2.log`: `crossModuleTests/test` **468 succeeded, 0 failed**, EXIT=0; the four previously failing tests (D1 x
- | R1, R2, R4 fix, storage-engineer | DONE 2026-11-10 (uncommitted). Orchestrator read `storage-r1.log`: `storage/test` 232 succeeded, 0 failed, 4 canceled, EXIT=0. `IngestionReport` now has `status` and `unembedded`; non-fatal exc
- | R7 rag test, rag-engineer | DONE 2026-11-10 (uncommitted, test only). Orchestrator read `rag-r7.log`: `rag/test` 95 succeeded, 0 failed, EXIT=0. The new test triggers the invalid dead-letter path through the public `now` clock i
- | **full `sbt check` #1** | **FAILED 2026-11-10 (EXIT=1, 1 s) at scalafmtCheck; no tests ran; `markTestRun` did not run.** Orchestrator read `target/phase8-logs/check.log`. Four files "isn't formatted properly!": `modules/rag/.../
- | format fix rag (ContextProducer) | DONE 2026-11-10. Orchestrator read `format-rag.log`: no "isn't formatted" lines, `rag/test` 95 succeeded, 0 failed, EXIT=0. Agent's diff check: only one `if` guard re-wrapped (line 79), tokens 
- | format fix storage (rerun) | DONE 2026-11-10. Orchestrator read `format-storage.log`: 0 "isn't formatted" lines, `storage/test` 232 succeeded, 0 failed, 4 canceled, EXIT=0. "Only wrapping changed" is the agent's inference (files
