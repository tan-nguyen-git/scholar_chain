# Brief 19: test-engineer, the ONE full `sbt check` of Phase 11 (step i)

Phase 11 (S12), rule 16.1: the one full `sbt check` of the phase, run by the last owner, after the reviews and after the docs. Given by the orchestrator on 2026-11-11. No source has changed since the targeted run `target/phase11-logs/crossmodule-step-e2.log` (orchestrator check: no `.scala` or `.sbt` file under modules, tests, project, datasets or build.sbt is newer than that log; docs are not source).

---

Use the test-engineer agent. This is step i. You change NO file under `modules/`, `tests/`, `project/`, `datasets/`, `build.sbt` or `docs/`. Your whole task is to run `sbt check` once and report exactly what happened.

## Task
1. Check there is no sbt JVM: `ps -axo pid,command | grep "[j]ava.*sbt"`. It must print nothing. If one runs, STOP and report.
2. Write a launch script with the Write tool at `/Users/roserobot456/Projects/scholar_chain/target/phase11-logs/run-check.sh` that runs `cd /Users/roserobot456/Projects/scholar_chain` and then `sbt --batch check` and then `echo "EXIT=$?"`, so the log ends with an `EXIT=<code>` line. Run it under `nohup` with output to the literal absolute path `/Users/roserobot456/Projects/scholar_chain/target/phase11-logs/check.log`. Poll with an until-loop (a foreground `sleep` is refused) for the `EXIT=` line. The run takes about 24 minutes (Phase 10: 1418 s). While it runs, do not start another sbt and do not edit any file. If the main-session Stop hook blocks during the run, that is expected and not your concern.
3. When it ends, read the log yourself: the `Tests:` lines in order (there should be nine, one per test project; list each count and which project it is by build.sbt run order, say that the mapping is inferred), any `*** FAILED ***` lines, the count of `[error]` and `[warn]` lines, any "isn't formatted" line, the line `markTestRun: wrote /Users/roserobot456/Projects/scholar_chain/.claude/.last-test-run`, the total time and the `EXIT=` line.
4. Then run `ls -l /Users/roserobot456/Projects/scholar_chain/.claude/.last-test-run` and report its modification time. Do not write, touch or edit the marker.

## If the check fails
Do NOT fix anything and do NOT run sbt again. Report the exact failing tests (file, test name, message), the owning agent for each (per `docs/agents.md` section 3), and the log path. The orchestrator will route the fix to the owner, have it reviewed, and (rule 16.1) allow exactly ONE more full check; if that also fails, it stops and asks the human.

## Rules
- A hook block is evidence: report it verbatim, do not rephrase or route around it. Never write `rm` in any command. Do not use the words ".env", ".key" or "credentials" in a command or grep (say "token"). Literal absolute paths only; no `$VAR` write targets.
- Record only commands you ran and what you observed. Never report a command as successful unless you saw its successful output.
- ONE structured final report at the very end (STATUS, OWNER, WORK ORDER, FILES CREATED, FILES MODIFIED (none expected), COMMANDS RUN, TEST RESULTS with each `Tests:` line quoted, VALIDATION RESULTS, ASSUMPTIONS, RISKS, MANUAL ACTION REQUIRED, BLOCKED-ON OWNER, BLOCKED-ON EVIDENCE, NEXT GATE).
