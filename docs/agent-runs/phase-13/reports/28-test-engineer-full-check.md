# Report 28: test-engineer, the one full check (decision 7)

Source: subagent hand-back (1 of 1), 2026-11-13, brief `briefs/28-test-engineer-full-check.md`. Condensed by the orchestrator; agent-reported unless marked ORCHESTRATOR-OBSERVED.

STATUS: COMPLETE. The check ran once, was not repeated, no hook block, no AWS contact, no hand-written marker, nothing committed, stashed or pushed. Created: `tests/run-full-check.sh` (launch script), logs under `target/phase13-logs/` (`check-full.log`, `check-full-gates/`).

## Result (observed by the agent)
- `SCHOLARCHAIN RESULT check.sh OK exit=0 sha=29f010ac17b853f7e6630aa2670913b9d665236d tree=dirty`, `EXIT=0`; `failed_blocking_gates=0`.
- Gates: 1 preflight PASS; 2 constitution-json PASS; 3 shell-syntax PASS; 4 shellcheck-scripts PASS (hooks lint ADVISORY: 13 findings, 2 error or warning, owner factory-engineer); 5 terraform-fmt PASS; 6 terraform-validate PASS; 7 tfsec ADVISORY only (45 results, untriaged: data-lake 24 high, 8 medium, 4 low; dynamodb 6 medium; identity 1 high; network 1 medium; compute 1 low; others 0); 8 sbt-check PASS in 1380 s (scalafmt check, verifyLedger, compile, tests, markTestRun); 9 script-tests `passed=96 failed=0 skipped=0`.
- Nine `Tests:` lines: 1236, 150, 104, 67, 324 (canceled 4), 249, 105, 738, 43 succeeded; 0 failed; total 3016 succeeded, 0 failed, 4 canceled.
- The 4 CANCELED tests sit under `AwsIntegrationSpec` (DynamoDB adapter): "an object is written once and read back with its provenance", "a conditional item write behaves as the operational contract says", "the openCypher statements this module sends are accepted by the engine", "the vector filter wire form is the one the service understands". AWS-tagged tests skipped by default is an INFERENCE (position, 0 ms); the cancel reason text was not read. Not mapped to an sbt project.
- Marker `.claude/.last-test-run`: mtime before 1794593705, after 1794620588 (Nov 13 19:43:08), written by sbt `markTestRun` inside the check (log line `markTestRun: wrote ...`).

## ORCHESTRATOR-OBSERVED (2026-11-13)
Read `target/phase13-logs/check-full.log` tail: `RESULT check.sh OK exit=0 sha=29f010ac... tree=dirty`, `EXIT=0`; `grep "Tests:"` on the gate log gave the nine lines above (log lines 1275, 1524, 1644, 1774, 2201 [canceled 4], 2472, 2748, 3819, 3871); `ls -l .claude/.last-test-run` shows Nov 13 19:43; `check-summary.txt` has `failed_blocking_gates=0` and the ADVISORY lines above. Not re-read: the other gate logs.

## Limits (agent, confirmed by the orchestrator's reading of the header facts)
- NOT a clean clone: `check.sh` runs in place and refuses another repository; the run covered the dirty tree (HEAD 29f010ac plus the uncommitted Phase 13 work). It does not prove committed HEAD alone passes.
- The marker is current for the tree as of 19:43:08; any later source edit makes it stale (this report and STATE.md are docs, not tracked sources checked by the hook).
- tfsec findings untriaged (decision 9: advisory); `archive-evidence.sh` still unrun on real evidence; every cloud gate stays OPEN; NEW-1 to NEW-4 carried as disclosed limits.
- The `sleep 90; tail` command was refused by the Bash tool's sleep rule; the agent used an until-loop instead (not a hook block).
