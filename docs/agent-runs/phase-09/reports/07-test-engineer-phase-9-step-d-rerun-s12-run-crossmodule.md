# Report 07: test-engineer

Source: final SubagentHandback report of subagent run, verbatim, assembled by the orchestrator (2026-11-11). Model output, not a human statement. Reports in this run: 1 handback(s) from this run; the last is shown.

Timestamp (UTC): 2026-11-11T15:21:28.653Z

---

STATUS: COMPLETE
OWNER: test-engineer
WORK ORDER: Phase 9 step d rerun (S12). Run `crossModuleTests/test` only after the D1 to D7 fixes. Update only the expectations that encoded the behaviour human decisions 10 and 11 replaced.

Summary: the rerun is fully green. 566 tests ran, 566 passed, 0 failed (the first run had 554 passed and 12 failed). I changed one test. Every other expectation and every benchmark label is unchanged.

FILES CREATED:
- /Users/roserobot456/Projects/scholar_chain/target/phase9-logs/run-cross-module-rerun.sh (launch script)
- /Users/roserobot456/Projects/scholar_chain/target/phase9-logs/run-cross-module-rerun-fmt.sh (format-check launch script)
- Logs: /Users/roserobot456/Projects/scholar_chain/target/phase9-logs/cross-module-rerun.log and /Users/roserobot456/Projects/scholar_chain/target/phase9-logs/cross-module-rerun-fmt.log

FILES MODIFIED:
- /Users/roserobot456/Projects/scholar_chain/tests/adversarial/ClaimVerificationAdversarialSpec.scala: one test changed, under decision 10.
  - Old name and expectation: "a fabricated evidence ID is UNSUPPORTED, dropped from the answer claim and named". The claim was expected in the answer, labelled `[UNSUPPORTED]`, with the fabricated ID named in its uncertainty.
  - New name: "a fabricated evidence ID is UNSUPPORTED, the numeric claim is removed, the ID is named".
  - Its assertions:
    - the drafted claim is numeric or path;
    - its status is UNSUPPORTED and its action is REMOVED;
    - `missingEvidenceIds` equals exactly the fabricated ID, both in the review and in the persisted `VerificationReport.results`;
    - no shown answer claim contains the draft text or cites the fabricated ID;
    - the summary contains "1 removed as unsupported", and the uncertainty contains "removed because the evidence does not support them";
    - the audit count is UNSUPPORTED = 1;
    - the shared `answerGates` (unchanged) still hold.
  - A code comment cites decision 10.
- I did not change RuntimeCrossModuleContractSpec "provenance survives storage row -> rag evidence -> answer claim -> audit", lines 154-158. It passes unchanged, because the known-graph audit fits the 1536-character budget. D1 is a defect fix, not decision 10 or 11, so relaxing the bundle-sources-subset-of-audit assertion would have weakened it with no authority.
  - Risk: if the fixture's provenance ever grows past the budget, this assertion fails by design. That would be a question for the human, not a test edit.
- I needed no edit for decision 11. "a number citing only semantic context is not verified: similarity is not proof" still expects UNSUPPORTED, and it now passes.
- I edited no production code and no benchmark JSON. Both suites still read `approval=PENDING_HUMAN_APPROVAL` (decision 12).

COMMANDS RUN:
- `ps -axo pid,command | grep "[j]ava.*sbt"`: empty before each run.
- `nohup bash .../run-cross-module-rerun.sh`, which runs `sbt --batch crossModuleTests/test`.
- `nohup bash .../run-cross-module-rerun-fmt.sh`, which runs `sbt --batch crossModuleTests/scalafmtCheck crossModuleTests/Test/scalafmtCheck`.
- I did not run the full `sbt check` and did not write the marker.

TEST RESULTS (observed, cross-module-rerun.log):
```
[info] Run completed in 8 minutes, 55 seconds.
[info] Total number of tests run: 566
[info] Suites: completed 38, aborted 0
[info] Tests: succeeded 566, failed 0, canceled 0, ignored 0, pending 0
[info] All tests passed.
[success] Total time: 541 s (0:09:01.0), completed Nov 11, 2026, 9:20:27 AM
EXIT=0
```
`grep FAILED` matched only two test names that contain the word, at lines 485 and 753. Both passed.

Each of the 12 tests that failed before now passes (the file has no expectation changes except the one above):
- DBLP end-to-end audit check: "DBLP 1k export: a named-researcher question ends in a verified answer and a stored audit" (line 429).
- DB-03, DB-05, DB-06, DB-11 (lines 501, 503, 504, 509).
- KG-29 and KG-30 [EVIDENCE_LOOKUP] (lines 620-621). Semantic stage for each: relevant=3, retrieved=4, relevantRetrieved=3.
- The three claim-text checks (D3-D5):
  - "a window changed only in the claim TEXT is not VERIFIED"
  - "a value attributed by NAME to another researcher, with no subject ID, is not VERIFIED"
  - "a community ID swapped in the claim TEXT is not VERIFIED"
- "a number citing only semantic context is not verified: similarity is not proof" (D6).
- The changed fabricated-ID test (D7).
- "provenance survives storage row -> rag evidence -> answer claim -> audit" (line 739), unchanged, also passes.

Refreshed benchmark numbers (observed):
- Known graph: suite 1.0.0, PENDING_HUMAN_APPROVAL, 39 questions. GRAPH (deterministic) passed 39, failed 0 (was 37/39). Every category is full, including EVIDENCE_LOOKUP 2/2 and INJECTION 4/4. SEMANTIC: recall 100.0% (44 of 44), precision 51.2% (44 of 86), and 18 summaries retrieved for questions with no relevant label. 33 questions reached the semantic stage and 24 of them have labels.
- DBLP 1k: suite 1.0.0, PENDING_HUMAN_APPROVAL, 14 questions. GRAPH passed 14, failed 0 (was 10/14). Export rows read 16175, rejected 0, graph rows in the fake 7177. Semantic retrieval is not wired on the export: recall and precision are n/a, and 11 questions reached the semantic stage with 0 labels.

VALIDATION RESULTS (observed, cross-module-rerun-fmt.log):
```
[info] scalafmt: Checking 1 Scala sources (/Users/roserobot456/Projects/scholar_chain/tests)...
[success] Total time: 1 s, completed Nov 11, 2026, 9:20:55 AM
EXIT=0
```
`grep -c "formatted properly"` returned 0. The format hook also ran after my Edit.

ASSUMPTIONS:
- The format check covered 1 source. I take this to be scalafmt's incremental cache, with the other files unchanged since the first run's green check. The full `sbt check` will check them all.
- The known-graph audit fitting the 1536-character budget is inferred from the provenance test passing. I did not measure the character count.
- The semantic numbers come from the hash embedder over the local corpus. They do not show real-model quality.

RISKS:
- RuntimeCrossModuleContractSpec lines 154-158 depend on the audit fitting the budget (see above).
- rag-engineer's open risk still stands: answer-synthesis prompt v1 does not tell a real model to assert every ID, window, work and name it writes.
- Known gap: FakeNeptunedataClient has no SHORTEST_COAUTHOR_PATH, so the tests use a BFS stand-in.
- The SubagentStop stale-marker block is expected under rule 16.6, because only `crossModuleTests/test` ran.

MANUAL ACTION REQUIRED: The human still has to approve both benchmark suites, which stay PENDING_HUMAN_APPROVAL (decision 12).

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none. No hook block was seen.
NEXT GATE: step e, independent review by code-reviewer of the core, rag and tests changes, including this test edit against decision 10. Then step f (docs) and step g, the one full `sbt check`.
