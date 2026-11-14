# Brief 29: documentation-engineer, README reproduction instructions (Phase 13 step f)

Scope: `README.md` and `docs/**` (not `docs/agents.md`, `docs/agent-runs/**`, `docs/incidents/**`). No script, sbt, Docker, Terraform or AWS command run by you except read-only `test -e`/grep. Do not touch Scala or sbt files (the test marker is current after the full check, report 28; do not make it stale).

## Task
Add to `README.md` a reproduction section for the Phase 13 offline workflow, using only facts observed in the reports under `docs/agent-runs/phase-13/reports/` and the script headers: `scripts/check.sh` (the one full check; runs in place, dirty-tree note), `scripts/package.sh` (jar plus local image, revision label), `scripts/smoke-test.sh --local` (container with the fixture mount, `--uri-prefix-map`), `scripts/run-experiment.sh` dry mode and the five manifests (all unapproved, G3 results), `scripts/archive-evidence.sh` (exit codes incl. 8; never run on real evidence), and `scripts/tests/run-script-tests.sh` (run with `bash`). Cite log names and lines only from files you read (`target/phase13-logs/check-full.log` line for the RESULT, `package.log` line 84, `smoke-local-4.log` line 49). Also fix the stale README line 121 ("None has been run") and, in `docs/infrastructure.md`, minors NEW-2 and NEW-3 of report 27 (cite by block or function name; "archive-evidence.sh not run on real evidence, executed by harness section D on synthetic trees"; exit 8; 96 tests).
State plainly: offline only, nothing registered, nothing deployed, cloud gates OPEN, tree was dirty during the check, 4 AWS tests canceled (reason inferred).

## Output
Report contract: files changed, link check result (`test -e` per target), what is observed vs assumed, assumptions. No claim without a source.
