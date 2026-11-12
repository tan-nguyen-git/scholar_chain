# Phase 9 human gate (spec name: human-gate.md)

Assembled by the orchestrator on 2026-11-11 from files already in this directory and from `git log`. It exists so the evidence appears under the file name the specification lists (`human-gate.md`). Nothing here is new evidence: excerpts are verbatim, counts and hashes are read from the named files or from git, and where the original record is silent this file says so. The original files are unchanged and remain the authority (`human-decision.md` (human-owned) and `commit.md`). No human decision was edited.

The specification asks the human-gate file to state: what was reviewed; what was accepted or rejected; any manual changes; any remaining risk; the accepted commit hash (spec lines 2800-2806). Below, each item points to where this phase recorded it, with the recorded text quoted. Where the phase recorded nothing for an item the line says so; no text is invented.

## 1. What was reviewed

Reviewer findings: [review-findings.md](review-findings.md). Gates and scope as recorded:

### From `human-decision.md`: Gates (spec lines 1566-1574, plus CLAUDE.md)

Evidence below is what the orchestrator observed or what an agent reported, labelled as such. The human ticked these boxes.
- [x] User text cannot become arbitrary database code. Evidence: planner output is a typed plan over fixed read-only query templates; adversarial and injection specs (`RuntimeInjectionSpec`) passed in the full check (agent-reported design; observed `Tests: succeeded 598, failed 0` for the project holding them, `check.log` line 3132, mapping inferred). Review #3 and #4 held this by reading.
- [x] Ambiguous researcher names do not silently resolve to one identity. Evidence: abstention when more than one candidate clears the floor (decision 6); `AbstentionAmbiguitySpec` passed in the same full check; review #3 held this by reading.
- [x] Every numerical and path claim has evidence IDs. Evidence: shown claim text is rendered from verified statements with their evidence IDs (decision 16); `ClaimVerificationAdversarialSpec`, `RenderedAnswerAdversarialSpec`, `ClaimLengthAdversarialSpec` passed; review #3 held it by reading.
- [x] Unsupported claims are removed, weakened, or explicitly labelled. Evidence: UNSUPPORTED, CONTRADICTED and NOT_CHECKED claims are removed; PARTIALLY_SUPPORTED are weakened to the passed statements; review #3 accepted "removed or weakened" as satisfying the spec. Deviation L3 accepted (decision 17).
- [x] Prompt injection tests pass. Evidence: `RuntimeInjectionSpec` and `SemanticPointerAdversarialSpec` passed in the full check (`check.log`, `EXIT=0`).
- [x] Deterministic graph retrieval and semantic retrieval are evaluated separately. Evidence: the benchmark scores GRAPH and SEMANTIC separately (agent-reported: known graph GRAPH 39/39, SEMANTIC recall 44/44 and precision 44/86; DBLP GRAPH 14/14, semantic not wired). The local rule model and hash embedder show no real-model quality.
- [x] Benchmark suite (at least 30 versioned questions with labels) ran, and its results are reported. Evidence: known-graph 39 questions and DBLP 1k 14 questions (53 in all), versioned under `tests/resources/benchmark/v1/`; results in `docs/runtime-agents.md`; human approved both suites (decision 17).
- [x] `sbt check` passes. Evidence (observed by the orchestrator in `target/phase9-logs/check.log`): eight `Tests:` summaries, 0 failed (1151, 150, 104, 67, 278 with 4 canceled AWS-tagged, 237, 598, 43), no `[error]` lines, `markTestRun` wrote the marker (line 3186), `EXIT=0`, 1433 s, 2026-11-11 13:09.
- [x] Code review returns APPROVE. Evidence: review #4 returned APPROVE WITH FINDINGS with no blocking item (`reports/19-*`); reviews #1 to #3 were REJECT and were fixed. Review is by reading; the reviewer ran nothing.

### From `commit.md`: Scope

- **core (domain-engineer):** runtime contracts `model/RuntimeAgents.scala`; ports `LlmPort`, `ResearcherDirectoryPort`, `GraphQueries`; edits to `GraphStorePort` and `Enums`; five golden files (`PromptVersionRecord`, `QueryAudit`, `ResearcherResolution-ambiguous`, `ResearcherResolution-resolved`, `VerificationReport`); `RuntimeAgentContractSpec`, `RuntimeGraphQuerySpec`; test fixtures.
- **storage (storage-engineer):** `runtime/` (analytics read model, export, local analytics graph store), `directory/` (`NameSimilarity`, `LocalResearcherDirectory`), the eight approved read-only Neptune query templates with their statements and model, test fakes, tests.
- **rag (rag-engineer):** `modules/rag/.../runtime/`: query planner, researcher resolver, graph gate, graph agents, semantic context agent, evidence builder, answer synthesis, claim verifier, claim renderer (decision 16), answer composer, audit stage, local scripted models, collaboration workflow; `prompts/` (registry, query-planner v1, answer-synthesis v1 and v1.1); feature tests.
- **tests (test-engineer):** adversarial specs (abstention, claim verification, injection, semantic pointer, verifier wording, rendered answer, claim length), `contracts/RuntimeCrossModuleContractSpec`, end-to-end specs and the two benchmark suites (`tests/resources/benchmark/v1/known-graph.json`, `dblp-1k.json`, plus `derive/`).
- **Documentation:** `docs/runtime-agents.md`, and the Phase 9 run records (`prompt.md`, `STATE.md`, `human-decision.md`, `commit.md`).
- **Not in this commit by design:** `.claude/**`, `CLAUDE.md`, `docs/agents.md`, `build.sbt`, `project/`, `infra/` (all unchanged). `.claude/.last-test-run` and `target/**` are ignored.

### From `commit.md`: Evidence (observed by the orchestrator in `target/phase9-logs/check.log`)

- **`sbt check`:** the one full check, EXIT=0, 1433 s, completed 2026-11-11 13:09. Eight `Tests:` summaries, 0 failed: 1151, 150, 104, 67, 278 (4 canceled, AWS-tagged), 237, 598, 43. The project mapping is inferred from order and counts; the log does not label projects. No `[error]` lines. `markTestRun` wrote the marker.
- **Reviews (all read-only, by code reading):** #1, #2, #3 REJECT, each fixed; #4 APPROVE WITH FINDINGS (no blocking item). The reviewer ran nothing, so fixes outside the parts it re-read were not re-verified by review #4.
- **Benchmarks:** known graph 39 questions and DBLP 1k 14 questions. Approved by the human on 2026-11-11 (decision 17). Agent-reported results: known graph GRAPH 39/39, SEMANTIC recall 44/44 and precision 44/86; DBLP GRAPH 14/14, semantic not wired. The local rule model and the hash embedder show no real-model quality.
- **Stale-marker check (orchestrator, immediately before staging):** no `.scala` or `.sbt` file under `modules/`, `tests/`, `project/`, `datasets/` or `build.sbt` is newer than `.claude/.last-test-run` (13:09), and no sbt JVM was running.
- **Staging:** paths staged explicitly by directory (`modules/core`, `modules/rag`, `modules/storage`, `tests`, `prompts`, `docs/runtime-agents.md`, `docs/agent-runs/phase-08`, `docs/agent-runs/phase-09`), not `git add -A`. 110 files, including `docs/agent-runs/phase-09/reports/` (22 files) and the Phase 8 `human-decision.md` signature line (human ticked "commit it").
- **Secret scan (orchestrator):** the staged diff was grepped for AWS access key ids, private-key headers, GitHub and Slack token prefixes: no hit. A filename-pattern scan was not performed. This is a pattern grep, not a proof.

## 2. What was accepted or rejected

### From `human-decision.md`: Section 5 decisions (the human's answers are recorded verbatim in `STATE.md`)

- [x] 1 Language-model backend: "Accept all (Recommended)". A core `LlmPort` plus a deterministic local scripted model; no network and no Bedrock in Phase 9.
- [x] 2 Verification vocabulary (`CONFLICTING` vs `CONTRADICTED`): "Accept all (Recommended)". Keep `CONTRADICTED`, which is the spec's `CONFLICTING`.
- [x] 3 Researcher-name lookup: "Accept all (Recommended)". `ResearcherDirectoryPort` in core, with a local storage implementation.
- [x] 4 Graph query templates approved: "Accept all (Recommended)". Eight new read-only parameterized `GraphQueryName` additions.
- [x] 5 Benchmark suite owner, location, approval: "test-engineer, human approves (Recommended)". Both suites (known graph 39 questions, DBLP 1k 14 questions) approved by the human on 2026-11-11 ("Approve both", decision 17). The `PENDING_HUMAN_APPROVAL` status inside the two JSON files is not yet changed (test-engineer territory; later step).
- [x] 6 Identity abstention policy: "Accept all (Recommended)". Abstain when more than one candidate clears the floor; confidence shown UNCALIBRATED.
- [x] 7 S3 Vectors limits and filter wire form (human confirms before any cloud write): not asked in Phase 9, because Phase 9 is local only and contacted no cloud service. It stays a human-manual check before any cloud write.
- [x] 8 Guard follow-up diff now or later: "Defer (Recommended)".
- [x] 9 Parallel Phase 12: "No parallel; leave uncommitted".

### From `human-decision.md`: Decision and ratification

- approved (the human, 2026-11-11)

## 3. Manual changes

### From `commit.md / human-decision.md`: Process episodes for the human (rule 16.4)

Recorded, not judged by the orchestrator. The human's judgement goes in `human-decision.md`.

- rag-engineer rewrote `ClaimVerifier.review` once with Python inside Bash (agent-reported; later rounds report Edit and Write only).
- Orchestrator: four untracked files (`ClaimWording.scala`, `ClaimWordingSpec`, `ClaimVerifierWordingSpec`, `ClaimVerifierStructuralSpec`) were removed with a plain `rm`, so they cannot be restored; they only tested the removed wording gate.
- Orchestrator: one `Edit` attempt on `docs/agents.md` (constitutional) failed harmlessly and was disclosed.

## 4. Remaining risk

### From `human-decision.md / commit.md`: Carried from Phase 8 (human to judge)

- [x] Rule 16.4 episodes recorded in `phase-08/human-decision.md`: ticked by the human; no separate text given.
- [x] Decision 20 (the orchestrator's reading of "Continue"): ticked by the human; no separate text given.
- [x] Uncommitted signature line in `phase-08/human-decision.md`: commit it? Ticked by the human; it is included in the Phase 9 commit.

### From `human-decision.md / commit.md`: Open findings and carried items

- L3: a fully verified claim shown only in part is persisted as VERIFIED and KEPT; recording WEAKENED and a rendered-text hash (N1) needs a core change. Accepted by the human (decision 17).
- Scheduled, not fixed in Phase 9: review #4 findings L1, L2, L4, L5, I1; N2; prompt 1.2.0 with an evaluation; F8; F9; a loader for `RuntimeProjection` labels; `textPointerBuckets` must be set by the services composition root.
- The `PENDING_HUMAN_APPROVAL` status in the two benchmark JSON files is not yet flipped.
- Process episodes (rule 16.4), not judged by the orchestrator: rag-engineer's one Python-in-Bash rewrite of `ClaimVerifier.review`; the orchestrator's plain `rm` of four untracked files; the orchestrator's failed `Edit` attempt on `docs/agents.md`. See `commit.md`.

### From `human-decision.md / commit.md`: Open items and deviations for the human

- **L3 (accepted, decision 17):** a fully verified claim shown only in part is persisted as VERIFIED and KEPT; the answer carries the WEAKENED note and the weakened action is in memory only. Recording WEAKENED and a rendered-text hash (N1) needs a core change.
- **Not fixed in Phase 9 (scheduled):** L1, L2, L4, L5, I1 from review #4; N2 (per-claim report not persisted); N6/N8; prompt 1.2.0 with an evaluation; F8 (core doc and maxHops); F9 (unbounded SHORTEST_COAUTHOR_PATH traversal, unverified on real Neptune); a loader for RuntimeProjection labels.
- **Tests and fakes:** `FakeNeptunedataClient` lacks SHORTEST_COAUTHOR_PATH (tests use a BFS stand-in); the over-length and audit tests rest on storage fakes, not real AWS.
- **Services:** the composition root must set `textPointerBuckets` (default empty, fail closed).
- **Cloud and wire form:** nothing contacted AWS; the S3 Vectors limits and filter wire form stay a human-manual check before any cloud write (decision 7).
- **Guard follow-up diff:** deferred (decision 8).

### From `human-decision.md / commit.md`: Carried into Phase 10 and later

- **Code identity:** use the Phase 9 commit hash as the `code=` identity for future runs.
- **Carried conditions:** `er-researcher-v1` untuned and unvalidated, so identity confidence is UNCALIBRATED; the approved-script registry is empty.

## 5. Accepted commit hash

See [commit.txt](commit.txt) (from `git log`) and the hash row of [commit.md](commit.md).
