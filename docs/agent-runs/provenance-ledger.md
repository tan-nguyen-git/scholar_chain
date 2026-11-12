# Provenance ledger (Phases 0 to 11): DRAFT

Started by the orchestrator on 2026-11-11 under human decision 4 ("Yes, orchestrator-built"). Spec lines 2808-2813 require, per artifact, one of: agent-generated and accepted unchanged; agent-generated and repaired by another agent; agent-generated and manually edited; human-authored. This ledger is built only from `git log` (observed with `git log --reverse`, 26 commits at `5a6f4cc`) and from facts already written in the phase records that the orchestrator read in this session (the Phase 10 `STATE.md` and `commit.md`, `docs/runtime-agents.md`, `docs/agent-runs/evidence-audit.md`, the Phase 11 `STATE.md`). Where the record does not say, the cell says UNKNOWN. **It is not a finished classification: the human must fill the UNKNOWN cells and add every manual edit and human-authored item.** Nothing here was inferred from commit authorship: all 26 commits carry the author `tan-nguyen-git` (the repository owner commits what the agents produce), so authorship does not distinguish agent output from human edits.

## 1. Commits (observed, `git log --reverse --format='%h|%ad|%an|%s'`)

| Phase | Commit(s) | Date | Subject (verbatim) |
|---|---|---|---|
| 00 | eceeca4 | 2026-10-09 | phase-00 factory-engineer: add seed agent |
| 01 | 6f9eb78, bdfa81f | 2026-10-09, 10-13 | ScholarChain agent system (incl. phase-00 record); "fix report for phase 00 and 01, running probe for phase 01" |
| 02 | 4f89346, eaeebe8 | 2026-10-13 | "done with phase 2 all gate passed"; record commit hash |
| 03 | 67f0556, f45ea43 | 2026-11-04 | contracts, configuration, dataset manifests; record human decision and hash |
| 04 | b15f3f5, 587f0dd, 8ba50e6 | 2026-11-05 | Hadoop MapReduce ingestion...; record hash; "phase 4 human decision fix" |
| 05 | 8a92caa, ac129cb | 2026-11-05 | entity resolution policy...; record hash |
| 06 | 106dfe4, ebf885d | 2026-11-06 | temporal coauthorship graph and Spark analytics; record hash |
| 07 | 806b679, 8d908b1 | 2026-11-10 | storage adapters and loading; record hash |
| 08 | b257fda, 5bce742, 286d3f5 | 2026-11-10 | step 0 ratified guard, stop-hook and operating-rule changes; embedding generation and vector index population; record hash |
| 09 | 4038ed1, a53f965, d6c66b3, c160087 | 2026-11-11 | runtime collaboration-analysis agents; record hash; record human approval of the benchmark suites; finalize report |
| 10 | 52eaa35, f55d39d | 2026-11-11 | RESTful microservices over the runtime; record hash |
| docs | 5a6f4cc | 2026-11-11 | root README, spec-named agent-run evidence, Phase 11 prompt |
| 11 | none yet (uncommitted) | | |

## 2. Classification per phase and owner

Classes: **U** = agent-generated, accepted unchanged; **R** = agent-generated and repaired by another agent; **M** = agent-generated and manually edited (by the human or the orchestrator); **H** = human-authored; **?** = UNKNOWN from the record.

| Phase | Artifact (owner) | Class | Basis (what the record says) |
|---|---|---|---|
| 00-01 | `.claude/**`, `CLAUDE.md`, `docs/agents.md` (factory-engineer) | ? | The commit "fix report for phase 00 and 01" (bdfa81f) suggests a later correction; the record for what was edited, and by whom, was not read for this ledger. The human ratified the constitution (phase-01 `human-gate.md`). |
| 02 | `build.sbt`, `project/**`, `modules/core` first version (build-engineer, domain-engineer) | ? | Phase 02 has `repairs.md` (observed by `ls`); repair details were not read for this ledger. |
| 03 | `modules/core` contracts, `datasets/**` (domain-engineer, dataset-engineer) | ? | Phase 03 also holds `professor-clarification-work-order.md` and `claude-handoff-prompt.md` (observed by `ls`). Has `repairs.md`. Not read here. |
| 04 | `modules/hadoop/**` (hadoop-engineer) | ? | A commit "phase 4 human decision fix" (8ba50e6) edited the human decision record. Agent reports were not saved (evidence audit). |
| 05 | `modules/entity-resolution/**` | ? | No `repairs.md`. |
| 06 | `modules/spark/**` | ? | Has `repairs.md`. |
| 07 | `modules/storage/**` | ? | No `repairs.md`; has `STATE.md`. |
| 08 | embedding code in `modules/rag`, `modules/storage` | ? | `STATE.md` exists; the Phase 8 record was not read for this ledger. Step 0 (b257fda) is a constitutional change ratified by the human. |
| 09 | `modules/rag` runtime, `prompts/**`, core records, tests | R (partly), M | Per `docs/runtime-agents.md`: the rag-engineer reports it rewrote part of `ClaimVerifier.review` with a Python string replacement (agent-reported, section 12); rag round 4 deleted four untracked files with plain `rm`; the human flipped two `approval` values in the benchmark suite files and test-engineer changed two assertions (follow-up check, decision 17); a test-engineer relaxed its own F2 test and the human accepted it (decision 15). Review #3 and #4 findings were repaired by owners. |
| 10 | `modules/services`, core, storage, rag, tests (service-, domain-, storage-, rag-, test-engineer) | R | Per Phase 10 `STATE.md`: review #1 findings M1-M5, L1-L3 fixed by service-engineer after code-reviewer; step f gate failure fixed by service-engineer then re-run by test-engineer; the test-engineer report of step f2 did not reach the orchestrator. Open items recorded as limits, not fixed (decision 18). |
| 10 | `docs/services.md`, `docs/runtime-agents.md`, `docs/storage.md` (documentation-engineer) | U | Per Phase 10 `STATE.md` step h: documentation-engineer, then the one full check; no later edit recorded. |
| 10 | Phase 10 run records (`STATE.md`, `reports/`, `commit.md`) | M | Per Phase 10 `commit.md`: the orchestrator used `sed -i` and Python to edit its own run records and the `reports/` folder; reports 01-16 are verbatim subagent output assembled by the orchestrator, report 17 is a plain closing statement. |
| docs | root `README.md` (documentation-engineer), spec-named evidence files and `evidence-audit.md` (orchestrator) | ? | `README.md` came from a documentation-engineer run (`phase-11/reports/00-...`); whether the human edited it afterwards is not recorded. The spec-named files are orchestrator-assembled copies of existing records (per `evidence-audit.md`). |
| 11 | `tests/adversarial/*AdversarialSpec.scala` x7 (test-engineer) | U so far | `phase-11/reports/02-...`: 40 tests written by one agent; 5 deliberately failing. Not yet repaired. |
| 11 | `phase-11/STATE.md`, `briefs/`, `reports/01-08`, `tool-versions.md`, this ledger (orchestrator) | M | Orchestrator-written or assembled; reports are verbatim model output with an orchestrator header. |
| all | decisions, human-decision/human-gate records, commit approvals | H | Human-owned by rule (`docs/agents.md` section 3). Edits by the orchestrator to these files are disclosed per phase where recorded (Phase 10 `commit.md`: it added a date at the human's instruction). |

## 3. What the human must add

1. Manual edits made by hand to any file an agent produced (any phase), including the Phase 4 fix of `human-decision.md`.
2. Which items in phases 00-08 are U, R or M (the `?` cells), using the phase `repairs.md` and `STATE.md` records.
3. Any human-authored artifact (for example `docs/agent-runs/phase-03/professor-clarification-work-order.md`, the specification itself, the Phase 3 handoff prompt if you wrote it).
4. For Phase 11: the repairs that follow this review will add R entries; the orchestrator appends them.

## 4. Open gap

`.claude/settings.local.json` holds four allow entries (Phase 11 review finding F-1); `docs/agents.md` section 10 records one. Who added the other entries is UNKNOWN to the orchestrator. This is a human-authored or human-approved configuration item, not an agent artifact, and is listed here so it is not lost.
