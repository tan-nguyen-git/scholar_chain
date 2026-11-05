# Phase 4 command output (orchestrator-observed)

Only commands the orchestrator ran itself are listed as verified. Agent-reported commands are in `reports/`.

## A. Baseline (start of session, before any change)

- `git status`: clean on `main`; HEAD `f45ea43`.
- `sbt -batch check` -> `EXIT=0`. Tests: core 322, hadoop 4, entity-resolution 11, spark 2, cross-module 4, dataset validation 43. Matches the Phase 3 expectation.

## B. After domain-engineer (core contracts)

- `sbt -batch check` -> `EXIT=0`. core 396, hadoop 4, ER 11, spark 2, cross-module 4, dataset 43.

## C. After hadoop-engineer (J01-J04, J07-J09)

- `sbt -batch check` -> `EXIT=0`. core 396, hadoop 59, ER 11, spark 2, cross-module 4, dataset 43.
- `git status` showed no staged ORCID payloads.

## D. After repairs (D-01, H-01..H-06) and test-engineer flip

- `sbt -batch check` -> `EXIT=0` (log: scratchpad `check-final1.txt`). core 399, hadoop 77, ER 11, spark 2, cross-module 96 (ignored 0), dataset validation 43.

## E. Decisions recorded from the human (this session)

- Scope: J01, J02, J03, J04, J07, J08, J09 in scope. J05 and J06 deferred to Phase 5. Codec: Gzip.

## F. Not run / not claimed

- No EMR, no AWS, no registered script, no multi-stage script run by an agent beyond single-stage local runs of hadoop-engineer's own code.
- Local timings and single-machine runs are not scaling or distributed evidence.
- Later entries (R2 repair, final check, review) are appended below.

## G. After repair R2 (JobMain derives run/snapshot output path) and doc update

- `sbt -batch check` -> `EXIT=0` (scratchpad `check-final2.txt`). core 399, hadoop 84, ER 11, spark 2, cross-module 96 (ignored 0), dataset validation 43. The `markTestRun` task wrote the test marker.
- The Stop hook had blocked once because the R2 edits postdated the marker; this check refreshed it.
## H. After round 2 repairs (F1, F4, F5, F6, F-A, F8, F9, F10, R4)

- `sbt -batch check` -> `EXIT=0` (scratchpad `check-final3.txt`). core 399, hadoop 95, ER 11, spark 2, cross-module 102 (ignored 0), dataset validation 43.
- An earlier test-engineer run was red (1 failure: Arabic-Indic digit year accepted); fixed in R4 and re-verified above.
- Guard notes: a wait-loop command using `cd` and a redirect was blocked by D8 (false positive, rewritten without `cd`/redirects); no guard bypassed.

## I. After round 3 repairs (F-R1, F-R3, F-R4, F-R5, F-R6)

- `sbt -batch check` -> `EXIT=0` (scratchpad `check-final4.txt`). core 399, hadoop 105, ER 11, spark 2, cross-module 108 (ignored 0), dataset validation 43.

- Guard note (earlier): `guard-dangerous.sh` D7 blocked an orchestrator Bash heredoc that only mentioned the marker path in prose (text-match false positive). Not bypassed; the Edit tool was used instead.
