# Phase 6 test report (spec name: test-report.md)

Assembled by the orchestrator on 2026-11-11 from files already in this directory and from `git log`. It exists so the evidence appears under the file name the specification lists (`test-report.md`). Nothing here is new evidence: excerpts are verbatim, counts and hashes are read from the named files or from git, and where the original record is silent this file says so. The original files are unchanged and remain the authority (`command-output.md`, test-engineer files under `reports/`, and `STATE.md`). No human decision was edited.

Test-engineer or test-related reports under `reports/`:

- [07-test-migration.md](reports/07-test-migration.md) (STATUS: (no STATUS line))
- [11-test-engineer-s12-part2.md](reports/11-test-engineer-s12-part2.md) (STATUS: (no STATUS line))

Test-count lines found in `command-output.md` (verbatim, first 15):

- `sbt -batch check` run by the orchestrator, exit code captured right after the command: **EXIT=0**. Total time 1229 s. Test lines in log order: 786, 150, 99, 50, 274, 43; failed 0, canceled 0, ignored 0, pending 0 in all six. The 
- `sbt -batch check` run by the orchestrator on the repaired tree, exit code captured right after the command: **EXIT=0**. Total time 1205 s, completed 2026-11-05 19:32. Test lines in log order: 786, 150, 104, 53, 274, 43; failed 0,
