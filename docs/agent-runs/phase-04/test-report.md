# Phase 4 test report (spec name: test-report.md)

Assembled by the orchestrator on 2026-11-11 from files already in this directory and from `git log`. It exists so the evidence appears under the file name the specification lists (`test-report.md`). Nothing here is new evidence: excerpts are verbatim, counts and hashes are read from the named files or from git, and where the original record is silent this file says so. The original files are unchanged and remain the authority (`command-output.md`, test-engineer files under `reports/`, and `STATE.md`). No human decision was edited.

No file under `reports/` is named as a test report.

Test-count lines found in `command-output.md` (verbatim, first 15):

- - `sbt -batch check` -> `EXIT=0`. Tests: core 322, hadoop 4, entity-resolution 11, spark 2, cross-module 4, dataset validation 43. Matches the Phase 3 expectation.
- - `sbt -batch check` -> `EXIT=0`. core 396, hadoop 4, ER 11, spark 2, cross-module 4, dataset 43.
- - `sbt -batch check` -> `EXIT=0`. core 396, hadoop 59, ER 11, spark 2, cross-module 4, dataset 43.
- - `sbt -batch check` -> `EXIT=0` (log: scratchpad `check-final1.txt`). core 399, hadoop 77, ER 11, spark 2, cross-module 96 (ignored 0), dataset validation 43.
- - `sbt -batch check` -> `EXIT=0` (scratchpad `check-final2.txt`). core 399, hadoop 84, ER 11, spark 2, cross-module 96 (ignored 0), dataset validation 43. The `markTestRun` task wrote the test marker.
- - `sbt -batch check` -> `EXIT=0` (scratchpad `check-final3.txt`). core 399, hadoop 95, ER 11, spark 2, cross-module 102 (ignored 0), dataset validation 43.
- - `sbt -batch check` -> `EXIT=0` (scratchpad `check-final4.txt`). core 399, hadoop 105, ER 11, spark 2, cross-module 108 (ignored 0), dataset validation 43.
