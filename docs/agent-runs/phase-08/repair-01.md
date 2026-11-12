# Phase 8 repairs (spec name: repair-01.md)

Assembled by the orchestrator on 2026-11-11 from files already in this directory and from `git log`. It exists so the evidence appears under the file name the specification lists (`repair-NN.md`). Nothing here is new evidence: excerpts are verbatim, counts and hashes are read from the named files or from git, and where the original record is silent this file says so. The original files are unchanged and remain the authority (`repairs.md` and `STATE.md`). No human decision was edited.

This phase has no `repairs.md`.

Repairs in this phase were recorded in the orchestrator's ledger [STATE.md](STATE.md) and in the agent reports. Lines of `STATE.md` that mention a fix or repair (verbatim start, first 14):

- | c rag-engineer | DONE 2026-11-10 (uncommitted, new `modules/rag/src/**`, `prompts/` untouched). Orchestrator read `target/phase8-logs/rag-embedding.log`: `rag/test` 91 succeeded, 0 failed, EXIT=0; g
- | D1 fix, storage-engineer | DONE 2026-11-10 (uncommitted): `ModelVectorTargets.slug` now injective over case (`-u<hex>` suffix for cased labels). Orchestrator read `target/phase8-logs/storage-d1.log`
- | g code-reviewer (first pass) | DONE 2026-11-10: **APPROVE WITH FINDINGS** (read-only; no logs/diffs/reports seen, nothing executed). No boundary, ownership, secret or floor-invariant violation found
- | D3 core + rag fix | DONE 2026-11-10 (uncommitted). Orchestrator read logs: `core-d3.log` core/test 1045 succeeded, 0 failed, EXIT=0 (new signature `forItem(item, reason, detail, attempts, deadLetter
- | D2 + ledger + rounds + storage forItem sites, storage-engineer | DONE 2026-11-10 (uncommitted). Orchestrator read `storage-d2.log`: `storage/test` 229 succeeded, 0 failed, 4 canceled, EXIT=0 (14 new
- | R1, R2, R4 fix, storage-engineer | DONE 2026-11-10 (uncommitted). Orchestrator read `storage-r1.log`: `storage/test` 232 succeeded, 0 failed, 4 canceled, EXIT=0. `IngestionReport` now has `status` a
- | format fix rag (ContextProducer) | DONE 2026-11-10. Orchestrator read `format-rag.log`: no "isn't formatted" lines, `rag/test` 95 succeeded, 0 failed, EXIT=0. Agent's diff check: only one `if` guard
- | format fix storage (rerun) | DONE 2026-11-10. Orchestrator read `format-storage.log`: 0 "isn't formatted" lines, `storage/test` 232 succeeded, 0 failed, 4 canceled, EXIT=0. "Only wrapping changed" i
- | format fix tests (EmbeddingAdversarialSpec) | DONE 2026-11-10. Orchestrator read `format-tests.log`: 0 "isn't formatted", scalafmtCheck + Test/scalafmtCheck success, EXIT=0; cross-module tests NOT r
- | review of the format fixes (rule 16.1) | DONE 2026-11-10: **APPROVE WITH FINDINGS**; nothing blocks the second check. Read all four files fully: balanced, no truncation, no python leftovers in `Embe
- | f documentation-engineer | DONE 2026-11-10. New `docs/embeddings.md` (239 lines, 14 sections; orchestrator checked: exists, headings, the word "unverified" appears 5 times, NO .scala file is newer t
- | g re-review (fresh code-reviewer) | DONE 2026-11-10: **APPROVE WITH FINDINGS** (read-only, read log summary lines, no diffs). First-review findings 1, 2, 3 and D1, D3 CLOSED; finding 4 PARTIALLY clo
