# Agent-run evidence audit (Phases 0 to 10)

Assembled by the orchestrator on 2026-11-11, at the human's request ("fix the name of the file and add evidence"), from `ls` of `docs/agent-runs/phase-00` to `phase-10` and from `git log`. The professor grades this directory (spec lines 2786-2815, 3015, rubric row "Agentic factory and agent reproducibility"). This file states what exists, what was added, and what is still a gap. It is not a claim that the gaps are closed. Phase 11 (`phase-11/prompt.md`, sections 4 and 9) repeats and extends this audit.

## 1. What the specification asks for (spec lines 2788-2806)

Per phase: `prompt.md`, `agent-report.md`, `review-report.md` when applicable, `test-report.md` when applicable, `human-gate.md`, `repair-01.md` when applicable, `commit.txt`. The human-gate file states: what was reviewed, what was accepted or rejected, any manual changes, any remaining risk, the accepted commit hash.

## 2. What the project actually recorded

The in-repo contract, [README.md](README.md), names `work-order.md`, `reports/`, `command-output.md`, `review-findings.md`, `repairs.md`, `human-decision.md`, `commit.md`. The phases used `prompt.md` (the work order), `reports/`, `human-decision.md`, `commit.md`, and from Phase 7 on a `STATE.md` ledger. Observed with `ls` (2026-11-11):

| Phase | prompt | reports/ (files) | command-output | review-findings | repairs | STATE | human-decision | commit |
|---|---|---|---|---|---|---|---|---|
| 00 | yes | 2 | yes | yes | yes | no | yes | yes |
| 01 | yes | 5 | yes | yes | yes | no | yes | yes |
| 02 | yes | 8 | yes | yes | yes | no | yes | yes |
| 03 | yes | 25 | yes | yes | yes | no | yes | yes |
| 04 | yes | **none (no folder)** | yes | yes | yes | no | yes | yes |
| 05 | yes | 5 | yes | yes | **no** | no | yes | yes |
| 06 | yes | 12 | yes | yes | yes | no | yes | yes |
| 07 | yes | 8 | yes | **no** | **no** | yes | yes | yes |
| 08 | yes | 7 (+ `staged/` patches) | **no** | **no** | **no** | yes | yes | yes |
| 09 | yes | 22 | **no** | **no** | **no** | yes | yes | yes |
| 10 | yes | 17 | **no** | **no** | **no** | yes | yes | yes |

Phase 3 also holds `claude-handoff-prompt.md` and `professor-clarification-work-order.md`.

Table above is the state BEFORE the additions of section 3b.

## 3. What was added on 2026-11-11 (spec-named files)

For every phase 00 to 10 the orchestrator generated six files under the names the specification lists: `agent-report.md`, `review-report.md`, `test-report.md`, `human-gate.md`, `repair-01.md`, `commit.txt` (66 files). Each file says at its top that it is assembled from files already in the phase directory and from `git log`, that excerpts are verbatim, and that the original files remain the authority. What each contains:

- `commit.txt`: the accepted commits from `git show -s` (hash, date, author, subject), with a note for commits that are corrections or step commits, and the hash row of `commit.md`.
- `agent-report.md`: a table of the files in `reports/` with the `STATUS:` and `OWNER:` line read from each file; for Phase 4 it says there is no `reports/` folder and reconstructs nothing.
- `review-report.md`: the verdict lines found in `review-findings.md` and in the reviewer files under `reports/`, and the review entries of `STATE.md`; it says so where there is no review file.
- `test-report.md`: the test-related report files and the test-count lines (`Tests:`, `EXIT=`) found in `command-output.md` and `STATE.md`, verbatim.
- `repair-01.md`: the section titles of `repairs.md` (each section is one repair or BLOCKED-ON item), or, where the phase has no `repairs.md`, the lines of `STATE.md` that mention a fix or repair.
- `human-gate.md`: the five statements the specification asks for, each pointing to where the phase recorded it, with the recorded sections of `human-decision.md` and `commit.md` quoted verbatim; where the phase recorded nothing for an item the file says so.

### 3b. Missing records added later the same day

Assembled by the orchestrator from the existing agent reports, `STATE.md` and the local logs under `target/phaseN-logs/` (git-ignored; the excerpts are the durable copy):

- `phase-04/reports/README.md`: states that Phase 4 saved no agent hand-backs and points to the nearest records. No report text was reconstructed; whether the Phase 4 subagent transcripts still exist is unknown.
- `phase-07/review-findings.md`, `phase-08/review-findings.md`, `phase-09/review-findings.md`, `phase-10/review-findings.md`: one table of the code-reviewer reports with their verdict lines and, per report, the findings section copied verbatim (as a block quote) from the reviewer report; the disposition of each finding stays in `STATE.md` and `human-decision.md`. Reviewers read code and ran nothing, which each report states.
- `phase-08/command-output.md`, `phase-09/command-output.md`, `phase-10/command-output.md`: for every log under `target/phaseN-logs/`, the command line from its launch script and every line of the log matching a test-count, marker, failure or `EXIT=` pattern, verbatim and in log order, with the `[error]` line count. Full logs are not copied (very long, not in git). Phase 7 already had its `command-output.md`.
- The spec-named files of section 3 were regenerated after these additions so that `review-report.md` and `test-report.md` of Phases 7 to 10 and `agent-report.md` of Phase 4 point at them.

Not renamed: the existing files (`human-decision.md`, `commit.md`, `review-findings.md`, `repairs.md`, `prompt.md`) keep their names. The reasons, observed 2026-11-11: about 50 files reference those names (`grep`, excluding `target/` and `.git`), and one reference is a comment in `build.sbt` line 12 (`docs/agent-runs/phase-02/repairs.md`). Editing `build.sbt` makes `.claude/.last-test-run` stale and costs another full `sbt check` (about 24 minutes). The constitutional files (`CLAUDE.md`, `docs/agents.md`, `.claude/**`) do not contain those five file names (`grep`), so a rename is possible later, but it would rewrite references inside historical records the human owns. If the human wants the literal spec names, the safe time is after the last full `sbt check` of the project (Phase 17): rename with `git mv`, update the references mechanically, and record the rename here.

## 4. Gaps that remain (not hidden)

1. **Root `README.md`** was missing when this audit was written (observed with `ls`). A documentation-engineer run created `README.md` on 2026-11-11 (report: `phase-11/reports/00-documentation-engineer-root-readme.md`, brief: `phase-11/briefs/00-documentation-engineer-root-readme.md`). It contains the 18-row agent catalog and the `Reproducing the agentic workflow` section. Its sbt commands, in-session steps and probes were NOT replayed (the README says so) and are to be replayed in Phase 17; a read-only code-reviewer pass on its claims has not yet been run. The specification requires it, with an agent catalog (one row per submitted subagent: name, purpose, owned paths, tool fence, prerequisites, an exact example orchestrator instruction, the verification command, the expected report fields) and a subsection named `Reproducing the agentic workflow` (spec lines 818-836, 3014). Owner: documentation-engineer; final replay and polish in Phase 17.
2. **`docs/agent-runs/README.md` ownership.** `docs/agents.md` section 3 still lists factory-engineer for this file (Phase 1 seed) while section 9 and the README say documentation-engineer owns it from Phase 2 once the constitutional diff is ratified. Which agent may edit it (to describe the spec-name mapping above) is an open human decision; this file does not change that README.
3. **Phases 5, 7, 8, 9, 10 have no `repairs.md`.** `repair-01.md` points to the nearest records (`STATE.md` lines about fixes) and reconstructs nothing. Phase 4's `reports/` holds only a README saying no hand-backs were saved. The `review-findings.md` of Phases 7 to 10 and the `command-output.md` of Phases 8 to 10 were added on 2026-11-11 (section 3b) from the reports and local logs, not written at the time. Whether the missing Phase 4 reports can be recovered from transcripts is unknown.
4. **Agent briefs (the exact instruction given to each subagent) were not saved before Phase 11.** The phase `prompt.md` files are saved; the per-agent briefs inside a phase are not (Phase 11 prompt section 9.1 adds them). This limits how exactly a grader can replay one agent step.
5. **No tool and client version record** (spec line 816, deliverable D02): `claude` client version, model configuration when known, JVM, sbt, Scala, Terraform, AWS CLI. The Scala, sbt and library versions are in `project/dependency-ledger.properties`; the others are not recorded. Phase 11 step 0 collects the observable ones.
6. **No provenance classification** (spec lines 2808-2813): which artifacts were agent-generated and accepted unchanged, repaired by another agent, manually edited, or human-authored. Phase 11 decision 4 starts `provenance-ledger.md`. Manual edits by the human are not itemised in the phase records except where `commit.md` or `human-decision.md` mention them.
7. **Phase 11 and later phases** will need their own spec-named files; Phase 11 (`prompt.md` section 9.2) lists them.
8. **Process episodes** (hook blocks, refused commands, orchestrator edits of its own records) are recorded per phase in `commit.md` and `human-decision.md` for Phases 8 to 10 only; earlier phases recorded their repairs in `repairs.md`. They are not judged here.

## 4b. Phase 11 update (orchestrator, 2026-11-11, before the Phase 11 commit)

Observed changes against the gaps of section 4 (by `ls` and `git status` on 2026-11-11):
1. **Root `README.md`:** exists since commit `5a6f4cc`; updated in Phase 11 by documentation-engineer (findings F-2 to F-5 and F-7 of review pass F). Its commands and in-session steps are still NOT replayed (Phase 17 owns the replay).
2. **Per-agent briefs:** saved from Phase 11 on, in `phase-11/briefs/` (one file per subagent run, except `03-...` which holds the common text and six scope blocks for the six first-round reviewer passes). Briefs for Phases 0 to 10 do not exist and are not reconstructed.
3. **Tool and client version record:** `docs/agent-runs/tool-versions.md` (observed values; AWS CLI and Terraform NOT INSTALLED; model configuration UNKNOWN for Phases 0 to 10).
4. **Provenance classification:** `docs/agent-runs/provenance-ledger.md` is a DRAFT. Phases 9 to 11 are filled from records; phases 0 to 8 are UNKNOWN until the human fills them.
5. **Evidence index files:** `phase-NN/evidence-index.md` for phases 00 to 11 (human decision 1). No file renamed.
6. **Phase 11 records:** `phase-11/` holds `STATE.md`, `briefs/`, `reports/` (verbatim subagent output), `command-output.md`, `review-findings.md`, `repairs.md`, `evidence-index.md`; `human-decision.md` and `commit.md` stay with the human gate.
7. **Still open:** `repairs.md` is missing in Phases 5 and 7 to 10 (not reconstructed); Phase 4 saved no hand-backs; process episodes are recorded per phase for Phases 8 to 11 only; `docs/agent-runs/README.md` ownership is undecided; the extra `.claude/settings.local.json` allow entries (Phase 11 finding F-1) await the human (decision 10).

## 5. How a grader finds the evidence of one phase

Open `docs/agent-runs/phase-NN/`: `prompt.md` is the work order; `agent-report.md` indexes the agent reports in `reports/`; `review-report.md` and `test-report.md` index the reviewer and test evidence; `repair-01.md` indexes the repairs; `human-gate.md` is the human gate summary with `human-decision.md` as the human-owned record; `commit.txt` has the hashes. `STATE.md` (Phases 7 to 10) is the orchestrator's step ledger, labelling what the orchestrator observed and what an agent reported.
