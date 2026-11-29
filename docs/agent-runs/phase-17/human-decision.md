# Phase 17 human decision (DRAFT, not ratified)

Drafted by the orchestrator on 2026-11-23 for the human architect to complete. Every ruling and the ratification statement below are blank on purpose. Nothing here is a decision until the human fills it in.

## Gate facts (OBSERVED unless marked)

| Item | Fact |
|---|---|
| Scope run | Offline only (human decision 2, relayed 2026-11-23). No cloud call, no successful `plan.sh`, no cleanup rehearsal, no bounded-pipeline rerun. |
| Documentation | README, architecture, data-lineage, threat-model, service-limits, runbook, evaluation, final-report, demo-script, api-reference, deliverable-index, release-manifest. Final report and release manifest are under `docs/`, not `reports/` (human decision 1; `reports/**` is unowned). |
| Full check | `scripts/check.sh` once, first run: `exit=0`, sha `7c7e0b5b59b93519def624a00c9556a135b1b7b4`, `tree=dirty`, 1136 s. Nine `Tests:` lines total 3388 succeeded, 0 failed, 4 canceled (project mapping INFERRED, cause of the 4 cancels unexplained). Script tests 96 passed, 0 failed. tfsec 0 high, 17 lower severity. |
| Gate log anomaly | `check-gates/1-tool-versions.log` lines 6 to 8 hold a preflight FAIL line (`command at line 218 exited 141: head -n 1`) and an empty tfsec version, while the summary says preflight PASS. Probable SIGPIPE at `scripts/check.sh:218` (INFERRED). Disclosed in `docs/release-manifest.md`. Fix belongs to infra-engineer and would change the registered hash. |
| Reviews | Two code-reviewer passes, both APPROVE WITH FINDINGS. Pass 1: six findings, all repaired and verified by pass 2. Pass 2: three findings, repaired in round 2, repairs NOT re-reviewed. No unqualified APPROVE exists. |
| Commit | `8589c15`, branch phase-13, local only, never pushed. |
| Spend | Phase 17 made no cloud call. Spend not ledger-confirmed. |

## Spec final gate (see `docs/release-manifest.md` section 9)

| Gate | Status |
|---|---|
| `sbt clean check` from a clean checkout | NOT RUN (the full check passed on a dirty tree) |
| Terraform validates | OBSERVED by documentation agent, replay output not preserved |
| Archived plan matches deployed state | NOT MET (which 2026-11-21 plan was applied is UNVERIFIED) |
| README commands replayed | PARTIAL (offline commands only) |
| Bounded pipeline can be rerun | NOT RUN |
| Query and evidence examples work | PARTIAL |
| Final reviewer APPROVE | NOT MET (APPROVE WITH FINDINGS twice) |
| Cleanup script rehearsed | NOT RUN |
| Release manifest complete | NOT MET (written with gaps) |
| D19 demo video, D20 cleanup inventory | NOT DONE |

## Decisions taken in chat (RELAYED from the human, 2026-11-23)

- Final report and release manifest placed under `docs/`.
- Offline-only scope.
- Commit `8589c15` requested ("can you do it").

## Rulings requested from the human (fill in)

| # | Item | Facts | Ruling (accept / follow-up / reject) | Note |
|---|---|---|---|---|
| D-1 | `./scripts/plan.sh --help` run by documentation-engineer, not the named executor (deploy-engineer) | Exit 2, argument-parse refusal, no cloud effect visible; full output not preserved. See `repairs.md` and `docs/runbook.md` section 1.1 | ACCEPTED (RELAYED in chat, 2026-11-28) | No follow-up |
| D-2 | README edit by Edit tool after a Bash heredoc was blocked by `guard-dangerous [D8-constitution-bash-write]` (false positive on a non-constitutional file; docs/agents.md section 14, rule 4 of section 16) | Agent did not rephrase the command | ACCEPTED (RELAYED in chat, 2026-11-28) | No follow-up |
| D-2b | `sed -i` through Bash on `docs/deliverable-index.md` (own scope) against the brief's "Edit tools only" | Disclosed by the agent, low | ACCEPTED (RELAYED in chat, 2026-11-28) | No follow-up |

## Other items pending the human

| # | Item | Decision |
|---|---|---|
| a | Student name and university email in README (spec line 2155). Not invented. | Keep the GitHub handle only; the spec requirement for a name and email is waived by the human (RELAYED, 2026-11-28) |
| b | D19 demo video: record, or accept as not done | Recorded as NOT DONE (RELAYED); record it from `docs/demo-script.md` if the course needs it |
| c | D20 cleanup inventory: bounded rehearsal with a cost estimate, or accept as not done | Recorded as NOT DONE (RELAYED); no cloud cleanup was run |
| d | Tag and push (D01: submitted tag, instructor access) | Local tag only, no push (RELAYED). Instructor access is not set up by this phase |
| e | Clean-checkout `sbt clean check` (about 20 to 25 minutes, offline) | Run twice in fresh clones, both FAILED (exit 5): at 7c3b067 (1 test failed, 55 canceled) and, after the ORCID test fix d404074 (human-approved, relayed), at d404074 (8 `datasetValidation` tests failed, 56 canceled). Rule 1: after the second failure the orchestrator stopped; the human chose ACCEPT AND DOCUMENT, no third run (RELAYED, 2026-11-29). The gate is NOT MET. Cause (INFERRED): git-ignored ORCID and export sample data absent from a clone. See `repairs.md` D-2e and `docs/release-manifest.md` |
| e2 | Main-tree marker `.claude/.last-test-run` is stale for the d404074 test change | The human chose the clean-clone run as the one full check (RELAYED). The human may run `sbt check` in their own terminal to refresh it; nobody writes it by hand |
| f | Benchmark spot-check carried from Phase 16 (7 rows, rows 1, 5, 6, 7 need a raw-cohort check) | ______ |
| g | Archive or delete `target/phase16-er-gold*` (about 7.5 GB, gitignored), after submission | ______ |
| h | Follow-up for factory-engineer after ratification: `docs/agents.md` section 8 still says PROPOSED and EMPTY though commit `b338593` ratified the registry; script headers still read AUTHORED, NOT REGISTERED (R9) | ______ |
| i | Follow-up for infra-engineer: `scripts/check.sh:218` SIGPIPE robustness (changes the registered hash, needs a constitutional diff) | ______ |

## Ratification statement

Human architect's ratification: ______

Date: ______

Ratified scope: ______
