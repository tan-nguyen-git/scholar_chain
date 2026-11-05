# Phase 5 command output (orchestrator-run only)

Only commands the orchestrator itself ran are listed. Agent-run commands are in their reports. Raw logs were written to `/private/tmp/claude-501/` (session scratch, not kept in the repo).

| # | Command | Context | Exit | Observed |
|---|---|---|---|---|
| 1 | `git status --short`, `git log --oneline -5` | start of phase | 0 | only `docs/agent-runs/phase-05/` untracked; HEAD 8ba50e6 |
| 2 | `sbt -batch check` | baseline | 0 | tests per project as the Phase 4 baseline; markTestRun wrote the marker |
| 3 | `sbt -batch check` | after domain-engineer (WO1) | 0 | core 511, hadoop 105, entity-resolution 11, spark 2, cross-module 108, dataset validation 43 |
| 4 | `sbt -batch check` | after entity-resolution (WO2) | 0 | core 511, hadoop 105, entity-resolution 83, spark 2, cross-module 108, dataset validation 43 |
| 5 | `sbt -batch check` | after hadoop J05/J06 (WO3) | 0 | hadoop 143 |
| 6 | `sbt -batch check` | test-engineer mid-run (WO4) | 1 | adversarial test failing on comma-form particle names; reported, not hidden |
| 7 | `sbt -batch check` | after F1/F2 fix (WO5) | 0 | entity-resolution 85, cross-module 213 |
| 8 | `sbt -batch check` | after v2 vectors and repoint (WO7, WO8) | 0 | hadoop 150, cross-module 214 |
| 9 | `sbt -batch check` | after review fixes (WO11) | 0 | entity-resolution 88; core 511, hadoop 150, spark 2, cross-module 214, dataset validation 43; none failed or ignored |

Notes:
- Test counts per project are taken from the order of `Total number of tests run` lines in the log; the log does not label projects, so the mapping is by position (core, hadoop, entity-resolution, spark, cross-module, dataset validation).
- Run 6 failed while test-engineer was still authoring; the underlying defect (F1) was real and fixed by the owner, not by editing the test.
- The final evaluation (precision, recall, F1, confusion matrices) has NOT been run: there are no human gold labels.
- No cloud, AWS, network model call or commit was made.
