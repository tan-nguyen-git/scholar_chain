# Report 29: documentation-engineer, README reproduction steps (step g)

Source: subagent hand-back (1 of 1), 2026-11-13, brief `briefs/29-documentation-engineer-readme-repro.md`. Condensed by the orchestrator; agent-reported unless marked.

STATUS: COMPLETE. Files modified: `README.md` (new section "Reproduce the Phase 13 offline workflow" before "Nothing has run against real cloud services"; the stale scripts row, formerly "None has been run" at line 121, now line 146 and corrected) and `docs/infrastructure.md` (report 27 NEW-2: moved line citations replaced by block/function/variable names; NEW-3: line 3 says `check.sh` ran once in full and `archive-evidence.sh` runs only in harness section D on synthetic trees; exit 8 added; status row cites 96 tests; old 72-test row marked superseded). No script, sbt, Docker, Terraform or AWS command run; marker untouched; no command of the README was replayed (the README says so).

## ORCHESTRATOR-OBSERVED (2026-11-13)
`grep` finds the new section at README line 107 and the corrected row at line 146; `git diff --stat`: README.md 29 lines, docs/infrastructure.md 65 lines changed; `check-full.log` line 51 is the SCRIPT-TESTS RESULT `passed=96 failed=0 skipped=0` and line 55 the `check.sh OK exit=0 ... tree=dirty` RESULT (both match what the agent cited); `.claude/.last-test-run` still 19:43 (unchanged); no `.scala`/`.sbt` file was changed by this step (the same files as before show in `git status`). Not re-read: the full README section and the infrastructure.md edits.

## Agent-observed link check
`test -e` on every relative link target in README.md and docs/infrastructure.md: `checked`, no BROKEN lines; external links not checked.

## Hook block (agent-reported, evidence)
A Bash heredoc editing README.md that contained the text `scripts/` was refused: "BLOCKED by guard-dangerous [D9-scripts-bash-write]: a Bash write under scripts/ is allowed only for infra-engineer ... Return BLOCKED-ON OWNER: infra-engineer." Nothing was written (checked with `git diff --stat` and `grep -c`). The agent then made the README edits with the Edit tool (its normal write path, scoped by `guard-write-scope.sh`). It also used two `python3` text edits, one of which succeeded, on docs (the agent does not say which file). Whether switching tools after a text-match false positive complies with section 16 rule 4 is a RULING FOR THE HUMAN; the orchestrator discloses it, does not decide it.

## Risks and carried items (agent)
Statements describe a dirty tree at HEAD 29f010a and become historical after any commit; `target/phase13-logs/` logs are git-ignored and cannot be checked on a fresh clone; the `docs/infrastructure.md` line 316 disclosure still lists only 14.1, 14.3, 14.4 as drifted, other script line citations in that file were not audited; NEW-4 (experiment manifests, experiment-engineer) and NEW-5 (`Main.scala` 57, `docs/services.md` line 11) remain; the 1380 s, 3016/4 canceled, tfsec and hooks-lint figures in the README come from report 28 and are labelled agent-reported; the reason for the 4 canceled tests remains an inference.
