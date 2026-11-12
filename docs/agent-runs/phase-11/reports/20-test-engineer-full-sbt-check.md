# Report 20: test-engineer, the one full `sbt check` of Phase 11 (step i)

Source: verbatim model output of the test-engineer subagent, assembled by the orchestrator. Handback number 1 of 1. Work order first line: "Use the test-engineer agent. This is step i." (brief: `../briefs/19-test-engineer-full-sbt-check.md`). Received 2026-11-11 (UTC timestamp not recorded). The orchestrator re-read the log lines itself; see `../STATE.md` step i.

---

STATUS: COMPLETE
OWNER: test-engineer
WORK ORDER: Phase 11, S12, brief 19 (/Users/roserobot456/Projects/scholar_chain/docs/agent-runs/phase-11/briefs/19-test-engineer-full-sbt-check.md), step i: the one full `sbt check` of the phase under rule 16.1. It ran once and passed with EXIT=0.

FILES CREATED:
- /Users/roserobot456/Projects/scholar_chain/target/phase11-logs/run-check.sh (the launch script the brief asked for)
- /Users/roserobot456/Projects/scholar_chain/target/phase11-logs/check.log (the run log, written by the nohup redirect)
- /Users/roserobot456/Projects/scholar_chain/.claude/.last-test-run was rewritten by `sbt markTestRun` inside `check`. I did not write it.

FILES MODIFIED: none. Nothing under modules/, tests/, project/, datasets/, build.sbt or docs/ was changed.

COMMANDS RUN:
1. `ps -axo pid,command | grep "[j]ava.*sbt"`: printed nothing (grep exit 1), so no sbt JVM was running before the launch.
2. `nohup /bin/bash /Users/roserobot456/Projects/scholar_chain/target/phase11-logs/run-check.sh > /Users/roserobot456/Projects/scholar_chain/target/phase11-logs/check.log 2>&1 &`. The script does `cd` into the project, runs `sbt --batch check`, then prints `WALL_SECONDS=` and `EXIT=$CODE`.
3. Poll loops that grep check.log for `^EXIT=`. Two unbounded until-loops were moved to the background by the harness; both later finished with exit 0. After that I used bounded foreground loops (17 × 10 s each). No second sbt was started.
4. grep and sed over check.log to pull out the summary lines and count the `[error]` and `[warn]` lines.
5. `ls -l /Users/roserobot456/Projects/scholar_chain/.claude/.last-test-run`
6. `ps -axo pid,command | grep "[j]ava.*sbt"` after the run: printed nothing (exit 1), so no sbt JVM was left running.
7. grep and Read of build.sbt to get the project order (the `modules` Seq at lines 412-423).

TEST RESULTS (each `Tests:` line quoted with its log line number):
- L1272 `[info] Tests: succeeded 1236, failed 0, canceled 0, ignored 0, pending 0` belongs to core.
- L1521 `[info] Tests: succeeded 150, failed 0, canceled 0, ignored 0, pending 0` belongs to hadoop.
- L1641 `[info] Tests: succeeded 104, failed 0, canceled 0, ignored 0, pending 0` belongs to entityResolution.
- L1771 `[info] Tests: succeeded 67, failed 0, canceled 0, ignored 0, pending 0` belongs to sparkAnalytics.
- L2198 `[info] Tests: succeeded 324, failed 0, canceled 4, ignored 0, pending 0` belongs to storage.
- L2469 `[info] Tests: succeeded 249, failed 0, canceled 0, ignored 0, pending 0` belongs to rag.
- L2690 `[info] Tests: succeeded 79, failed 0, canceled 0, ignored 0, pending 0` belongs to services.
- L3761 `[info] Tests: succeeded 738, failed 0, canceled 0, ignored 0, pending 0` belongs to crossModuleTests.
- L3813 `[info] Tests: succeeded 43, failed 0, canceled 0, ignored 0, pending 0` belongs to datasetValidation.

The mapping is inferred. It follows the order of the `modules` Seq in build.sbt, which markTestRun uses as its test order. The log does not name the project on each `Tests:` line. The storage mapping has one extra check: the 4 canceled tests are in AwsIntegrationSpec, which is a storage suite.

Totals: 9 `Tests:` lines, 2990 succeeded, 0 failed, 4 canceled, 0 ignored, 0 pending. Each `Tests:` line is followed by "All tests passed."

The 4 canceled tests are all in AwsIntegrationSpec (storage). Each one gives the same reason: "the AWS integration tests are disabled; set -Dscholarchain-storage.integration=true and point at an approved environment to run them (AwsIntegrationSpec.scala:52)". The tests are:
- "an object is written once and read back with its provenance"
- "a conditional item write behaves as the operational contract says"
- "the openCypher statements this module sends are accepted by the engine"
- "the vector filter wire form is the one the service understands"

Skipping AWS tests by default is what role law 5 requires.

VALIDATION RESULTS (observed in check.log):
- `*** FAILED ***` lines: none.
- `[error]` lines: 0. `[warn]` lines: 0.
- "isn't formatted" lines: none. The scalafmt step logged "[info] scalafmt: Checking 2 Scala sources ..." and ended with [success].
- The verifyLedger lines all succeeded (sbt 1.13.0, scalafmt 3.11.5, Dockerfile base pin, scala 2.13.17).
- L3815 `[info] markTestRun: wrote /Users/roserobot456/Projects/scholar_chain/.claude/.last-test-run`
- L3816 `[success] Total time: 1611 s (0:26:51.0), completed Nov 11, 2026, 10:45:53 PM`
- L3817 `WALL_SECONDS=1616`, L3818 `EXIT=0`. The log starts with `START Wed Nov 11 22:18:57 CST 2026`.
- Marker: `-rw-r--r--@ 1 roserobot456  staff  281 Nov 11 22:45 /Users/roserobot456/Projects/scholar_chain/.claude/.last-test-run`. The modification time is Nov 11 22:45, which matches the end of the check.

ASSUMPTIONS:
- The project for each `Tests:` line is inferred from the build.sbt order, as noted above.
- The brief says no source changed since crossmodule-step-e2.log. That is the orchestrator's check; I did not re-verify it.

RISKS:
- The run took 1611 s, longer than Phase 10's 1418 s. This is information only.
- The 4 AWS integration tests in storage have not run against a real environment, because none is approved yet (docs/agents.md section 8 registry is empty).

MANUAL ACTION REQUIRED: none.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none. No hook blocked any command or write.
NEXT GATE: The orchestrator records the passing full `sbt check` (log /Users/roserobot456/Projects/scholar_chain/target/phase11-logs/check.log) as the Phase 11 definition-of-done evidence, then closes the phase (record of the code-review verdict and commit, by the human or orchestrator).
