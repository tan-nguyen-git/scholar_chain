# Phase 17 human decision (final)

Drafted by the orchestrator on 2026-11-23 and completed on 2026-11-28 with the human architect's rulings and ratification, which are the human's own words in the "Ratification statement" section. The gate facts below were updated by the orchestrator on 2026-11-28 to match the final state (the orchestrator did not change any ruling or the ratification line). Items f to i stay OPEN.

## Gate facts (OBSERVED unless marked)

| Item | Fact |
|---|---|
| Scope run | Offline only (human decision 2, relayed 2026-11-23). No cloud call, no successful `plan.sh`, no cleanup rehearsal, no bounded-pipeline rerun. |
| Documentation | README, architecture, data-lineage, threat-model, service-limits, runbook, evaluation, final-report, demo-script, api-reference, deliverable-index, release-manifest. Final report and release manifest are under `docs/`, not `reports/` (human decision 1; `reports/**` is unowned). |
| Full checks | (1) `scripts/check.sh`, dirty tree, before the test fix: `exit=0`, sha `7c7e0b5b59b93519def624a00c9556a135b1b7b4`, `tree=dirty`, 1136 s; nine `Tests:` lines total 3388 succeeded, 0 failed, 4 canceled (project mapping INFERRED, cause of the 4 cancels unexplained); script tests 96 passed, 0 failed; tfsec 0 high, 17 lower severity. (2) Fresh clone at `7c3b067`: FAILED, exit 5 (1 test failed, 55 canceled). (3) Fresh clone at `d404074`: FAILED, exit 5 (8 `datasetValidation` tests failed, 56 canceled). No third clean-clone run at that time (rule 1, human decision); a third run was later authorized and PASSED, see (5) and item e3. (4) Main tree, human-run `sbt check` on 2026-11-28 after the test fix: `All tests passed`, `markTestRun` wrote the marker, 1092 s (last lines only reported in chat; per-project counts not seen by the orchestrator). Local data present, so it is not a clean checkout. (5) Fresh clone at `1ea04e3` (after the `datasetValidation` test repair), human-authorized override of rule 1: PASSED, `exit=0`, `tree=clean`, 3328 succeeded, 0 failed, 64 canceled, script tests 95/0/1, tfsec 0 high, 19 min 5 s. |
| Gate log anomaly | `check-gates/1-tool-versions.log` lines 6 to 8 hold a preflight FAIL line (`command at line 218 exited 141: head -n 1`) and an empty tfsec version, while the summary says preflight PASS. Probable SIGPIPE at `scripts/check.sh:218` (INFERRED). Disclosed in `docs/release-manifest.md`. Fix belongs to infra-engineer and would change the registered hash. |
| Reviews | Two code-reviewer passes, both APPROVE WITH FINDINGS. Pass 1: six findings, all repaired and verified by pass 2. Pass 2: three findings, repaired in round 2, repairs NOT re-reviewed. No unqualified APPROVE exists. |
| Commit | Phase 17 commits `8589c15`, `7c3b067`, `d404074`, `e9dc17c` on branch phase-13, plus the commit that adds this ratified record. Local tag `phase-17-final`. NOT pushed in Phase 17. Note: `origin/phase-13` already existed on GitHub at `50c94ec` when checked on 2026-11-28 (43 local commits ahead), so earlier phases were pushed at some point and the earlier phase records saying "never pushed" are out of date. |
| Spend | Phase 17 made no cloud call. Spend not ledger-confirmed. |

## Spec final gate (see `docs/release-manifest.md` section 9)

| Gate | Status |
|---|---|
| `sbt clean check` from a clean checkout | MET WITH CAVEATS (updated 2026-11-29): two fresh clones FAILED (exit 5, at `7c3b067` and at `d404074`); after a human-authorized override of rule 1 and a test repair, a third fresh clone at `1ea04e3` PASSED (exit 0, 3328 succeeded, 0 failed, 64 canceled, tree clean). Caveat: data-dependent tests cancel in a clone. The ratification line and conditions below were signed before this run (see item e3) |
| Terraform validates | OBSERVED by documentation agent, replay output not preserved |
| Archived plan matches deployed state | NOT MET (which 2026-11-21 plan was applied is UNVERIFIED) |
| README commands replayed | PARTIAL (offline commands only) |
| Bounded pipeline can be rerun | NOT RUN |
| Query and evidence examples work | PARTIAL |
| Final reviewer APPROVE | NOT MET as an unqualified APPROVE: documentation review APPROVE WITH FINDINGS twice, test fix APPROVE WITH FINDINGS; the last documentation edits after the second clean-clone run were not re-reviewed |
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
| e3 | Third fresh-clone check after a second test repair | The human authorized a test-side repair of the 8 `datasetValidation` tests and a third fresh-clone check as a logged override of rule 1 (RELAYED, 2026-11-28/29). Result: PASSED at `1ea04e3` (exit 0, 3328 succeeded, 0 failed, 64 canceled, tree clean). The clean-checkout gate is therefore MET WITH CAVEATS: data-dependent tests cancel in a clone, so ORCID sample content and the ORCID DOI enrichment path are verified only where the git-ignored files exist. See `repairs.md` D-2f and `docs/release-manifest.md`. Supersedes the "NOT MET" statements in item e, the gate row and condition 1 below, which describe the state before this run |
| e2 | Main-tree marker `.claude/.last-test-run` is stale for the d404074 test change | The human chose the clean-clone run as the one full check (RELAYED). The human may run `sbt check` in their own terminal to refresh it; nobody writes it by hand |
| f | Benchmark spot-check carried from Phase 16 (7 rows, rows 1, 5, 6, 7 need a raw-cohort check) | OPEN (no decision recorded) |
| g | Archive or delete `target/phase16-er-gold*` (about 7.5 GB, gitignored), after submission | OPEN (no decision recorded) |
| h | Follow-up for factory-engineer after ratification: `docs/agents.md` section 8 still says PROPOSED and EMPTY though commit `b338593` ratified the registry; script headers still read AUTHORED, NOT REGISTERED (R9) | OPEN, not started; needs a constitutional diff and ratification |
| i | Follow-up for infra-engineer: `scripts/check.sh:218` SIGPIPE robustness (changes the registered hash, needs a constitutional diff) | OPEN, not started |
| j | Follow-up for dataset-engineer: the 8 `datasetValidation` tests that fail in a clean clone because the git-ignored ORCID samples are absent; and who documents how to regenerate the git-ignored Phase 6 to 8 exports | OPEN, not started |
| k | Push of branch phase-13 and tag `phase-17-final`; instructor access | OPEN (the human decides; nothing pushed in Phase 17) |

## Ratification statement



Human architect's ratification: Approved

Date: Nov 28, 2026

Ratified scope: commits `8589c15`, `7c3b067`, `d404074` and `e9dc17c` (tag `phase-17-final`, local); the Phase 17 documentation set listed in `docs/release-manifest.md` section 10; the release manifest as a record that is complete only with the gaps it lists.

Conditions and disclosures carried with this approval (each is stated in `docs/release-manifest.md`):

1. The clean-checkout gate (`sbt clean check` from a clean checkout) is NOT MET: two fresh-clone `scripts/check.sh` runs failed with exit 5 (at `7c3b067` and at `d404074`), by the human's decision (rule 1, section 16) there was no third run.
2. A full `sbt check` passed in the main working tree on 2026-11-28 (human-run, last lines reported in chat: `All tests passed`, `markTestRun: wrote .claude/.last-test-run`, 1092 s), after the test fix. That is a full check with the git-ignored sample data present, not a clean checkout. Per-project counts of that run were not seen by the orchestrator.
3. Rulings D-1, D-2 and D-2b accepted. Student identity requirement waived (GitHub handle only). D19 (demo video) and D20 (cleanup inventory) NOT DONE. Cloud gates (archived plan versus deployed state, bounded-pipeline rerun, cleanup rehearsal) NOT RUN by scope decision.
4. Final reviewer verdict is APPROVE WITH FINDINGS, not an unqualified APPROVE; the last documentation edits were not re-reviewed.
5. Follow-ups, none done: factory-engineer (docs/agents.md section 8 wording and script headers), infra-engineer (`scripts/check.sh` line 218), dataset-engineer (8 `datasetValidation` tests that need the git-ignored ORCID samples), regeneration instructions for the git-ignored Phase 6 to 8 exports.

## Addendum, 2026-11-29: events after the ratification of Nov 28, 2026

Written by the orchestrator at the human architect's request ("do the human decision addendum", RELAYED in chat, 2026-11-29). The ratification line, its scope and conditions 1 to 5 above are unchanged; this addendum records what happened after them and what the human asked for. It does not replace the human's own signature. The human may edit or re-sign this section.

1. Third clean-clone check. After the ratification, the human authorized a test-side repair (commit `1ea04e3`) and a third fresh-clone `scripts/check.sh` run as a logged override of `docs/agents.md` section 16 rule 1. Result (OBSERVED, `repairs.md` D-2f): PASSED at `1ea04e3`, `exit=0`, `tree=clean`, 3328 succeeded, 0 failed, 64 canceled. Condition 1 above ("NOT MET") is superseded by this result: the clean-checkout gate is MET WITH CAVEATS. The caveat stands: 64 data-dependent tests cancel in a clone, so ORCID sample content and the ORCID DOI enrichment path are verified only where the git-ignored files exist. The ratified scope listed four commits; `1ea04e3` and the later documentation commits are not in it.
2. Main-tree marker. The human ran `sbt check` in the main tree after `1ea04e3`; the last lines in the log show `All tests passed` and `markTestRun` wrote `.claude/.last-test-run` (OBSERVED by the orchestrator, log `target/phase17-logs/main-tree-check-2.log`, only the last lines read, 1018 s).
3. Push and tag (item d and item k above, now decided by the human). The human asked for the push. OBSERVED 2026-11-29: branch `phase-13` and tag `phase-17-final` were pushed; the human ran the force-update that moved the tag to `6f15718`, and `git ls-remote origin` showed both refs at that hash. Branch head at the time of writing is `ef43f88` or later; read it with `git rev-parse phase-13`. The tag is behind the branch by documentation-only commits, as the docs state.
4. Visibility and instructor access. The human changed the repository to PUBLIC as the way to give the instructor access (RELAYED; OBSERVED `PUBLIC` with `gh repo view`). The instructor has not confirmed access. The human reported that a search of every commit for the human's own AWS account ID returned nothing (RELAYED; the ID is not recorded here). The orchestrator ran the project's secret-shape scan on the tracked files at `HEAD` (1588 files, 88 pattern hits, all reviewed in chat as fake example IDs and keys or non-ID numbers; the scan is a pattern grep, not proof) and checked history for `.env`, `.pem`, `.tfstate` and `.tfvars` files: only `infra/terraform/environments/course/course.example.tfvars` (placeholders) was ever added.
5. Review state. A re-review of the clean-checkout edits returned APPROVE WITH FINDINGS (findings on stale push status and tag wording, since repaired). The later documentation edits for push, tag and visibility were not re-reviewed. No unqualified APPROVE exists.
6. Still open: items f, g, h, i and j above; the demo video (D19), the cleanup inventory (D20) and the cloud gates remain NOT DONE.
