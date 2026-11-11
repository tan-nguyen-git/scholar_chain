# Report 12: test-engineer

Source: final SubagentHandback report of subagent run, verbatim, assembled by the orchestrator (2026-11-11). Model output, not a human statement. Reports in this run: 1 handback(s) from this run; the last is shown.

Timestamp (UTC): 2026-11-11T17:05:07.766Z

---

STATUS: COMPLETE
OWNER: test-engineer
WORK ORDER: Phase 9 test-engineer round 4 (S12), `tests/**` only. (1) Update the DBLP measure test to measure `AuditWrite.metadataProvenance` against the 1536 cap and add a test that the stored audit body keeps traceability. (2) Rerun `crossModuleTests/test` and report on the 8 failures from round 3.

All 8 round-3 failures now pass. `crossModuleTests/test` ran 584 tests: 584 succeeded, 0 failed, EXIT=0. There are no new failures and no new defects to route.

FILES CREATED:
- /Users/roserobot456/Projects/scholar_chain/target/phase9-logs/run-cross-module-round4.sh: nohup launch script for `crossModuleTests/test`, ends with an `EXIT=` line.
- /Users/roserobot456/Projects/scholar_chain/target/phase9-logs/run-cross-module-round4-fmt.sh: launch script for `crossModuleTests/scalafmtCheck crossModuleTests/Test/scalafmtCheck`.
- Logs: /Users/roserobot456/Projects/scholar_chain/target/phase9-logs/cross-module-round4.log and /Users/roserobot456/Projects/scholar_chain/target/phase9-logs/cross-module-round4-fmt.log

FILES MODIFIED:
- /Users/roserobot456/Projects/scholar_chain/tests/end-to-end/DblpBenchmarkSpec.scala (edited with the Edit tool only; the PostToolUse formatter hook reformatted it):
  - The measure test is renamed "measure: DBLP audit metadata provenance size per question, within the cap, write complete".
    - It now measures `r.auditWrite.metadataProvenance` against `RuntimeLimits().maxAuditProvenanceChars` (1536).
    - It still asserts `auditWrite.complete` for every question.
    - It adds two stricter checks: the metadata provenance must be present, and it must equal `AuditStage.metadataProvenance(Dblp.config(l.graphSources), queryId(20_000+i))`.
    - The size of the body provenance is logged only, because no cap applies to object content.
    - The old comment about collapsing and the `itemSourcesDropped` column are removed.
  - New test "traceability: the stored DBLP audit body names every distinct bundle source".
    - It covers DB-03, DB-05, DB-06 and DB-11, each in a fresh DBLP world.
    - It reads the stored audit object back through `S3ObjectStore.get` and decodes it as `QueryAudit`.
    - It asserts that the body equals `r.audit` and that every distinct bundle-item source appears in `body.provenance.sources`.
    - It asserts that the stored object's metadata provenance equals `r.auditWrite.metadataProvenance`, and that `auditWrite.complete` holds.
  - Nothing else changed: no other expectations, no benchmark labels, no other files.

COMMANDS RUN:
- `ps -axo pid,command | grep "[j]ava.*sbt"` before each sbt run: no output, so no sbt was running.
- `nohup bash .../run-cross-module-round4.sh` (`sbt --batch crossModuleTests/test`)
- `nohup bash .../run-cross-module-round4-fmt.sh` (scalafmtCheck for main and test)
- I did not run a full `sbt check` and did not write the test marker.

TEST RESULTS (observed, cross-module-round4.log):
```
[info] Run completed in 8 minutes, 58 seconds.
[info] Total number of tests run: 584
[info] Suites: completed 40, aborted 0
[info] Tests: succeeded 584, failed 0, canceled 0, ignored 0, pending 0
[info] All tests passed.
EXIT=0
```
That is round 3's 583 tests plus the 1 new traceability test.

The 8 round-3 failures, all now passing:
- "DBLP 1k export: a named-researcher question ends in a verified answer and a stored audit": PASS
- DB-03 [COAUTHOR_BREADTH]: PASS
- DB-05 [DIRECT_COLLABORATION]: PASS
- DB-06 [DIRECT_COLLABORATION]: PASS
- DB-11 [SHORTEST_PATH]: PASS
- The measure test, now under its new name: PASS
- "F1: relation wording outside the explicit phrase list, one name, identity only": PASS ("3 out-of-list relation variants, 0 breaches")
- "F2: a name written in lower case or as a surname next to another's ID is not verified": PASS

The rest of `VerifierWordingAdversarialSpec` (11 tests) also passes: "15 relation variants, 0 breaches" and "11 ranking/ordinal/number variants, 0 breaches".

The new traceability test passes:
```
+ DB-03 stored audit body names 14 sources (13 distinct bundle sources); metadata provenance names 2
+ DB-05 stored audit body names 10 sources (9 distinct bundle sources); metadata provenance names 2
+ DB-06 stored audit body names 19 sources (18 distinct bundle sources); metadata provenance names 2
+ DB-11 stored audit body names 10 sources (9 distinct bundle sources); metadata provenance names 2
```

Measure output (observed):
- All 14 DBLP questions: metadata provenance base64 = 624 chars (cap 1536), run-level=true, complete=true.
- Body provenance base64 per question, with no cap: DB-01/02/07/08/09 624; DB-03 2268; DB-04 1344; DB-05 1796; DB-06 2916; DB-10 1480; DB-11 1752; DB-12/13/14 448.

Benchmark numbers (observed):
- Known graph (`scholarchain-runtime-benchmark-known-graph` 1.0.0, approval=PENDING_HUMAN_APPROVAL, 39 questions):
  - GRAPH passed=39 failed=0 of 39.
  - SEMANTIC (hash embedder, not evidence of real quality): 33 questions reached the semantic stage, 24 had relevance labels. Micro recall 100.0% (44 of 44), micro precision 51.2% (44 of 86). 18 summaries were retrieved for questions with no relevant label.
- DBLP (`scholarchain-runtime-benchmark-dblp-1k` 1.0.0, approval=PENDING_HUMAN_APPROVAL, 14 questions):
  - GRAPH passed=14 failed=0 of 14 (round 3 was 10/14).
  - SEMANTIC is not wired on the export: 11 questions reached the stage, 0 labels, recall and precision n/a, 0 retrieved.

VALIDATION RESULTS (observed, cross-module-round4-fmt.log): EXIT=0, and 0 lines contain "isn't formatted properly".
```
[info] scalafmt: Checking 1 Scala sources (/Users/roserobot456/Projects/scholar_chain/tests)...
[success] Total time: 1 s, completed Nov 11, 2026, 11:04:36 AM
EXIT=0
```

ASSUMPTIONS:
- I assume the DBLP world's `queryId(20_000+i)` matches the IDs `Benchmark.score` used. That is how `scored` builds them, and `run-level=true` on all 14 rows is consistent with it.
- The DBLP export (git-ignored) was present on this machine, so the DBLP tests ran rather than cancelled. Their 0-millisecond durations are because the results are lazily cached.
- Rag round 3 said DBLP metadata was "~624 chars (inferred)". That figure is now measured: 624 on every question.

RISKS:
- The stricter claim-wording rule (D2/D3) passes these adversarial tests. Its effect on how often a hosted model's correct free-wording claims get weakened or removed is not measured. This is the human-judgement item from rag round 3.
- The semantic results still come from a hash embedder, and DBLP semantic retrieval is not evaluated.
- Both benchmark suites remain PENDING_HUMAN_APPROVAL.

MANUAL ACTION REQUIRED:
- The human architect approves or rejects both benchmark suites.
- The human judges whether the stricter claim-wording rule is acceptable for hosted models.

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none. The SubagentStop stale-marker block is expected under section 16.6, because only `crossModuleTests/test` ran.

NEXT GATE: S13 code-reviewer review of the round-4 test changes and the rag round-3 fixes, then the phase's single full `sbt check` under section 16 rule 1.
