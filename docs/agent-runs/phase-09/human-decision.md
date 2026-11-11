# Phase 9 human decision

Owner: the human. The orchestrator prepared this blank form on 2026-11-10 and never ticks a box without the human's permission in chat. The human ticked every box and wrote "approved" on 2026-11-11, then gave the orchestrator permission in chat to fill in the text from the human's recorded choices ("check human decision file, i give u permission to modify based on my choice here"). The orchestrator changed no tick and no decision; it only filled the blanks below, from `STATE.md` and the human's chat answers. Where the human gave no separate text, this file says so.

## Section 5 decisions (the human's answers are recorded verbatim in `STATE.md`)
- [x] 1 Language-model backend: "Accept all (Recommended)". A core `LlmPort` plus a deterministic local scripted model; no network and no Bedrock in Phase 9.
- [x] 2 Verification vocabulary (`CONFLICTING` vs `CONTRADICTED`): "Accept all (Recommended)". Keep `CONTRADICTED`, which is the spec's `CONFLICTING`.
- [x] 3 Researcher-name lookup: "Accept all (Recommended)". `ResearcherDirectoryPort` in core, with a local storage implementation.
- [x] 4 Graph query templates approved: "Accept all (Recommended)". Eight new read-only parameterized `GraphQueryName` additions.
- [x] 5 Benchmark suite owner, location, approval: "test-engineer, human approves (Recommended)". Both suites (known graph 39 questions, DBLP 1k 14 questions) approved by the human on 2026-11-11 ("Approve both", decision 17). The `PENDING_HUMAN_APPROVAL` status inside the two JSON files is not yet changed (test-engineer territory; later step).
- [x] 6 Identity abstention policy: "Accept all (Recommended)". Abstain when more than one candidate clears the floor; confidence shown UNCALIBRATED.
- [x] 7 S3 Vectors limits and filter wire form (human confirms before any cloud write): not asked in Phase 9, because Phase 9 is local only and contacted no cloud service. It stays a human-manual check before any cloud write.
- [x] 8 Guard follow-up diff now or later: "Defer (Recommended)".
- [x] 9 Parallel Phase 12: "No parallel; leave uncommitted".

## Carried from Phase 8 (human to judge)
- [x] Rule 16.4 episodes recorded in `phase-08/human-decision.md`: ticked by the human; no separate text given.
- [x] Decision 20 (the orchestrator's reading of "Continue"): ticked by the human; no separate text given.
- [x] Uncommitted signature line in `phase-08/human-decision.md`: commit it? Ticked by the human; it is included in the Phase 9 commit.

## Gates (spec lines 1566-1574, plus CLAUDE.md)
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

## Open findings and carried items
- L3: a fully verified claim shown only in part is persisted as VERIFIED and KEPT; recording WEAKENED and a rendered-text hash (N1) needs a core change. Accepted by the human (decision 17).
- Scheduled, not fixed in Phase 9: review #4 findings L1, L2, L4, L5, I1; N2; prompt 1.2.0 with an evaluation; F8; F9; a loader for `RuntimeProjection` labels; `textPointerBuckets` must be set by the services composition root.
- The `PENDING_HUMAN_APPROVAL` status in the two benchmark JSON files is not yet flipped.
- Process episodes (rule 16.4), not judged by the orchestrator: rag-engineer's one Python-in-Bash rewrite of `ClaimVerifier.review`; the orchestrator's plain `rm` of four untracked files; the orchestrator's failed `Edit` attempt on `docs/agents.md`. See `commit.md`.

## Decision and ratification
- approved (the human, 2026-11-11)
