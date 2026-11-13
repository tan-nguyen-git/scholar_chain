# Phase 12 full `sbt check` brief (test-engineer)

Stage S12 (exact pass and fail report). Written by the orchestrator 2026-11-12. The human asked: "Dont commit re view them and make sure sbt check pass". Phase 12 changed no Scala or sbt file (orchestrator observed: none newer than `.claude/.last-test-run`), so the Phase 11 marker is still valid, but the human wants a fresh full `sbt check` observed passing. `docs/agents.md` section 16 rules 1 to 3 and 5 apply. This is the one full check of the phase.

## Task
Run ONE full `sbt check` on the current working tree and report the exact result. Do not change any file except your launch script and the log.

## Procedure (follow exactly)
1. Check no sbt JVM runs: `ps -axo pid,command | grep "[j]ava.*sbt"` (do not use pgrep). If one runs, STOP and report it; do not start a second.
2. Write a launch script with the Write tool at the literal absolute path `/Users/roserobot456/Projects/scholar_chain/target/phase12-logs/run-check.sh` that `cd`s to `/Users/roserobot456/Projects/scholar_chain`, runs `sbt --batch check` with output appended to the literal absolute path `/Users/roserobot456/Projects/scholar_chain/target/phase12-logs/check.log`, and finally appends a line `EXIT=<code>` to that log. Use literal paths only (no `$VAR` write targets: the guard blocks them).
3. Start it under `nohup` in the background (`nohup bash /Users/roserobot456/Projects/scholar_chain/target/phase12-logs/run-check.sh > /dev/null 2>&1 &`). A full check took about 27 minutes in Phase 11. Poll the log with short until-loops (a foreground `sleep` is refused by the harness; use the Monitor tool or an until-loop). Do not start a second sbt.
4. When the log has an `EXIT=` line, read the tail yourself. Report the `EXIT=` value, every `Tests:` summary line, any `[error]`/`FAILED` lines, the `markTestRun` outcome, and whether `/Users/roserobot456/Projects/scholar_chain/.claude/.last-test-run` is now newer (`ls -l`). Never write the marker by hand.

## Rules
- A hook block is evidence: report the exact text; do not rephrase or restructure the command; return BLOCKED-ON.
- If the check FAILS: report the exact failing lines. Do NOT edit production or test code, do NOT change expected results, do NOT rerun more than once. Route the fix to the owner and stop.
- Do not touch `infra/`, `scripts/`, `docs/**`, `.claude/**`, `CLAUDE.md`. Avoid the words `.env`, `credentials`, `tfstate` and the apply/destroy command words in commands.
- ONE final structured report: STATUS (PASS or FAIL or BLOCKED), commands run with real outcomes, the log path, the `Tests:` lines, the `EXIT=` line, the marker timestamp, anything not observed.
