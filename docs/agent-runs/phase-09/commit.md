# Phase 9 commit

The human ticked every box of `human-decision.md` and wrote "approved" on 2026-11-11, then gave the orchestrator permission in chat to fill in its text and to commit ("check human decision file, i give u permission to modify based on my choice here, after that create report folder like the other phase have, then commit the cahgne"). The orchestrator filled the blanks without changing any tick, assembled `reports/` (22 final subagent reports, verbatim), and created the commit. Nothing was pushed. The commit hash is recorded in a follow-up commit, as in Phases 6 to 8.

| Field | Value |
|---|---|
| Commit hash | `4038ed1` *(recorded by the orchestrator in the follow-up commit)* |
| Commit message | `phase-09: runtime collaboration-analysis agents` |
| Branch | `main` |
| Base | `286d3f5` (`phase-08: record commit hash`) |
| Pushed | No. No push is requested. |
| Human decision | Permission to fill in and commit given in chat, 2026-11-11. See `human-decision.md` (ticked by the human) and `STATE.md` decisions 1-17. |

## Scope

- **core (domain-engineer):** runtime contracts `model/RuntimeAgents.scala`; ports `LlmPort`, `ResearcherDirectoryPort`, `GraphQueries`; edits to `GraphStorePort` and `Enums`; five golden files (`PromptVersionRecord`, `QueryAudit`, `ResearcherResolution-ambiguous`, `ResearcherResolution-resolved`, `VerificationReport`); `RuntimeAgentContractSpec`, `RuntimeGraphQuerySpec`; test fixtures.
- **storage (storage-engineer):** `runtime/` (analytics read model, export, local analytics graph store), `directory/` (`NameSimilarity`, `LocalResearcherDirectory`), the eight approved read-only Neptune query templates with their statements and model, test fakes, tests.
- **rag (rag-engineer):** `modules/rag/.../runtime/`: query planner, researcher resolver, graph gate, graph agents, semantic context agent, evidence builder, answer synthesis, claim verifier, claim renderer (decision 16), answer composer, audit stage, local scripted models, collaboration workflow; `prompts/` (registry, query-planner v1, answer-synthesis v1 and v1.1); feature tests.
- **tests (test-engineer):** adversarial specs (abstention, claim verification, injection, semantic pointer, verifier wording, rendered answer, claim length), `contracts/RuntimeCrossModuleContractSpec`, end-to-end specs and the two benchmark suites (`tests/resources/benchmark/v1/known-graph.json`, `dblp-1k.json`, plus `derive/`).
- **Documentation:** `docs/runtime-agents.md`, and the Phase 9 run records (`prompt.md`, `STATE.md`, `human-decision.md`, `commit.md`).
- **Not in this commit by design:** `.claude/**`, `CLAUDE.md`, `docs/agents.md`, `build.sbt`, `project/`, `infra/` (all unchanged). `.claude/.last-test-run` and `target/**` are ignored.

## Evidence (observed by the orchestrator in `target/phase9-logs/check.log`)

- **`sbt check`:** the one full check, EXIT=0, 1433 s, completed 2026-11-11 13:09. Eight `Tests:` summaries, 0 failed: 1151, 150, 104, 67, 278 (4 canceled, AWS-tagged), 237, 598, 43. The project mapping is inferred from order and counts; the log does not label projects. No `[error]` lines. `markTestRun` wrote the marker.
- **Reviews (all read-only, by code reading):** #1, #2, #3 REJECT, each fixed; #4 APPROVE WITH FINDINGS (no blocking item). The reviewer ran nothing, so fixes outside the parts it re-read were not re-verified by review #4.
- **Benchmarks:** known graph 39 questions and DBLP 1k 14 questions. Approved by the human on 2026-11-11 (decision 17). Agent-reported results: known graph GRAPH 39/39, SEMANTIC recall 44/44 and precision 44/86; DBLP GRAPH 14/14, semantic not wired. The local rule model and the hash embedder show no real-model quality.
- **Stale-marker check (orchestrator, immediately before staging):** no `.scala` or `.sbt` file under `modules/`, `tests/`, `project/`, `datasets/` or `build.sbt` is newer than `.claude/.last-test-run` (13:09), and no sbt JVM was running.
- **Staging:** paths staged explicitly by directory (`modules/core`, `modules/rag`, `modules/storage`, `tests`, `prompts`, `docs/runtime-agents.md`, `docs/agent-runs/phase-08`, `docs/agent-runs/phase-09`), not `git add -A`. 110 files, including `docs/agent-runs/phase-09/reports/` (22 files) and the Phase 8 `human-decision.md` signature line (human ticked "commit it").
- **Secret scan (orchestrator):** the staged diff was grepped for AWS access key ids, private-key headers, GitHub and Slack token prefixes: no hit. A filename-pattern scan was not performed. This is a pattern grep, not a proof.

## Open items and deviations for the human

- **L3 (accepted, decision 17):** a fully verified claim shown only in part is persisted as VERIFIED and KEPT; the answer carries the WEAKENED note and the weakened action is in memory only. Recording WEAKENED and a rendered-text hash (N1) needs a core change.
- **Not fixed in Phase 9 (scheduled):** L1, L2, L4, L5, I1 from review #4; N2 (per-claim report not persisted); N6/N8; prompt 1.2.0 with an evaluation; F8 (core doc and maxHops); F9 (unbounded SHORTEST_COAUTHOR_PATH traversal, unverified on real Neptune); a loader for RuntimeProjection labels.
- **Tests and fakes:** `FakeNeptunedataClient` lacks SHORTEST_COAUTHOR_PATH (tests use a BFS stand-in); the over-length and audit tests rest on storage fakes, not real AWS.
- **Services:** the composition root must set `textPointerBuckets` (default empty, fail closed).
- **Cloud and wire form:** nothing contacted AWS; the S3 Vectors limits and filter wire form stay a human-manual check before any cloud write (decision 7).
- **Guard follow-up diff:** deferred (decision 8).

## Process episodes for the human (rule 16.4)

Recorded, not judged by the orchestrator. The human's judgement goes in `human-decision.md`.

- rag-engineer rewrote `ClaimVerifier.review` once with Python inside Bash (agent-reported; later rounds report Edit and Write only).
- Orchestrator: four untracked files (`ClaimWording.scala`, `ClaimWordingSpec`, `ClaimVerifierWordingSpec`, `ClaimVerifierStructuralSpec`) were removed with a plain `rm`, so they cannot be restored; they only tested the removed wording gate.
- Orchestrator: one `Edit` attempt on `docs/agents.md` (constitutional) failed harmlessly and was disclosed.

## Carried into Phase 10 and later

- **Code identity:** use the Phase 9 commit hash as the `code=` identity for future runs.
- **Carried conditions:** `er-researcher-v1` untuned and unvalidated, so identity confidence is UNCALIBRATED; the approved-script registry is empty.
