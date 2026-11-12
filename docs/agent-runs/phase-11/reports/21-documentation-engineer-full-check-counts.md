# Report 21: documentation-engineer, the full `sbt check` result recorded in the docs (step g2)

Source: verbatim model output of the documentation-engineer subagent, assembled by the orchestrator. Handback number 1 of 1. Work order first line: "Use the documentation-engineer agent. Update only statements that said the full check had not run, and the counts." (brief: `../briefs/20-documentation-engineer-full-check-counts.md`). Received 2026-11-11 (UTC timestamp not recorded). The orchestrator's check of the central claims is in `../STATE.md`.

---

STATUS: COMPLETE
OWNER: documentation-engineer
WORK ORDER: Phase 11, S19, step g2, brief /Users/roserobot456/Projects/scholar_chain/docs/agent-runs/phase-11/briefs/20-documentation-engineer-full-check-counts.md. I recorded the passing full `sbt check` and its counts in the docs. I changed docs only and ran no sbt.

FILES CREATED: none

FILES MODIFIED (each sentence I changed is listed):
- /Users/roserobot456/Projects/scholar_chain/docs/adversarial-testing.md
  1. Line 3, status. I replaced "The Phase 11 work is UNCOMMITTED, and the phase's one full `sbt check` has NOT run yet ... this file does not anticipate that result." The new text says:
     - Phase 11 is still UNCOMMITTED and the human gate is open.
     - The full check passed: check.log L3815, L3816 and L3818; nine `Tests:` lines, all `failed 0`; 2990 succeeded, 4 canceled.
     - Step e2 added 7 tests, so `crossModuleTests` now has 738 (731 + 7).
     - No review verdict is final: G1 and G2 were APPROVE WITH FINDINGS by reading, and the e2 test changes were not reviewed.
     - The new text links brief 20 and reports 18 and 20.
  2. Section 1. I added an "e2" row (crossmodule-step-e2.log L112, L114 and L117, which read 47/47 and EXIT=0, not reviewed) and an "i" row (the full check). The "still open" row now reads "the human gate, the commit; F-1".
  3. Section 2 intro. I added sentences saying the e2 tests passed in the targeted run (e2 log L114), and that the full check ran all 738 with 0 failed (check.log L3761).
  4. Coverage matrix. I changed only the rows whose weak-test note report 18 closed. Each one now says "not reviewed".
     - Row 1: an over-cap record across a split, :202, G2-3.
     - Row 5: the UNRESOLVED chain, :310 and premise :290, G2-3.
     - Row 11: a spec naming another bucket or index, :124, G1-5 b.
     - Row 14: the C3 mixed case :210 and the dropped-sentence case :284-285, G1-5 c. The note adds that :210 is a guard the old rule also passes.
     - Row 21: the E1 test now names both keys, but report 18 says that assertion does not separate old code from new (G1-5 a). The `dataset=` half of the A-4 test was tightened and a `root=` test was added (G2-2).
     - The "After Phase 11" verdicts are unchanged.
  5. Section 3.1. The sparkAnalytics and datasetValidation cells changed from "not run in Phase 11" to "no single-project run in Phase 11; 67 (or 43) in the full check".
  6. Section 3.2:
     - The heading now ends "then 738".
     - Two table rows were added: the e2 targeted run, and the full-check crossModuleTests run (check.log L3759 to L3761).
     - Added "731 + 7 = 738" with its breakdown (G2-2 1, G2-3 3, G1-5 b 1, G1-5 c 2).
     - Added the per-spec counts in check.log (my own awk count): VectorSpec 9, AnswerRule 5, DatasetArgument 8, DisputedOrcid 9, DblpUnclosed 6, ConfigOmission 10. That gives 85 = 78 + 7. The per-directory table was not recounted for 738, and the text says so.
  7. I replaced "No full `sbt check` in Phase 11 yet ..." with a new section 3.3:
     - A table of the nine lines with the inferred project and the Phase 10 count for each.
     - L3815, L3816 and L3818.
     - 0 `[error]`, 0 `[warn]` and 0 `*** FAILED ***` lines.
     - 2990 = 2897 + 8 + 85.
     - Run time: 1611 s now, against 1418 s for the Phase 10 check.
     - The 4 canceled tests are the AWS-tagged `AwsIntegrationSpec` tests; a canceled test is not a pass, and nothing ran against real AWS.
  8. Section 6. I kept the weak-spots bullet and appended an "Updated" sentence. It says step e2 added tests, they pass in the full check, they were not reviewed, and the new G1-5 a assertion does not separate old code from new.
  9. Section 6. "The full `sbt check` has not run" became "The full `sbt check` passed ... local run on fakes ... 4 AWS tests canceled, not passed".
  10. Section 7.2. The G1-5, G2-2 and G2-3 status cells now read "routed to step e2; tests added (or tightened) (REPORT 18), not reviewed".
  11. Section 8. I added a step g2 line on how the counts and links were checked.
- /Users/roserobot456/Projects/scholar_chain/docs/storage.md
  - Line 11: I replaced "UNCOMMITTED ... **The phase's full `sbt check` has NOT run yet.**". The new text says Phase 11 is still UNCOMMITTED, the human gate is open, and the full check passed (L3818, L3816; 2990/4). It quotes storage L2198 (324, canceled 4) and crossModuleTests L3761 (738), and notes the mapping is inferred. It adds that the 4 canceled tests are AWS-tagged, that no review verdict is final, and links report 18.
  - Section 7.4: "The Phase 11 changes are uncommitted and the full `sbt check` has not run." became "... uncommitted and the human gate is open. The phase's full `sbt check` passed (... L3818 `EXIT=0`; see the Phase 11 update note at the top of this file)."
- /Users/roserobot456/Projects/scholar_chain/docs/services.md
  - Line 9: the same replacement, quoting services L2690 (79) and L3761 (738).
  - Line 495 heading: "(...; uncommitted; the full `sbt check` has not run)" became "(...; uncommitted, human gate open; the full `sbt check` passed, ... L3818 `EXIT=0`, see the header note)".
- /Users/roserobot456/Projects/scholar_chain/docs/runtime-agents.md
  - Line 9: the same replacement, quoting rag L2469 (249) and L3761 (738).
- /Users/roserobot456/Projects/scholar_chain/docs/hadoop-jobs.md
  - Line 7: the same replacement, quoting hadoop L1521 (150) and L3761. It says G2 was APPROVE WITH FINDINGS and that the e2 tests for A-1 and A-4 were not reviewed.
- /Users/roserobot456/Projects/scholar_chain/docs/entity-resolution.md
  - Line 16: the same replacement, quoting ER L1641 (104) and L3761. It says G2 was APPROVE WITH FINDINGS and that the e2 UNRESOLVED test was not reviewed.
- /Users/roserobot456/Projects/scholar_chain/docs/spark-jobs.md
  - Line 43: "The Phase 11 changes elsewhere are UNCOMMITTED, and the phase's full `sbt check` has NOT run yet." became "still UNCOMMITTED, and the human gate is open" plus a sentence saying the full check passed. That sentence quotes sparkAnalytics L1771 (67), notes the mapping is inferred and that no verdict is final.
  - Item 14 prefix: "(2026-11-11; uncommitted; the phase's full `sbt check` has NOT run)" became "(2026-11-11; uncommitted, human gate open; the phase's full `sbt check` passed, see the Phase 11 note at the top)".
- /Users/roserobot456/Projects/scholar_chain/README.md
  - Line 10, status row: "... UNCOMMITTED, and the Phase 11 full `sbt check` has NOT run yet" became "still UNCOMMITTED, and the human gate is open. The Phase 11 full `sbt check` has passed on that uncommitted tree".
  - Section 2:
    - The "Latest crossModuleTests run" bullet is now "after step e: 731", followed by step e2 (report 18, e2 log L114 47/0) and "now has 738".
    - The bullet "The Phase 11 full `sbt check` has NOT run yet" now says it passed, that Phase 11 is still UNCOMMITTED with the human gate open, and that no review verdict is final.
    - I added a "Last full `sbt check` (Phase 11, uncommitted tree)" block: EXIT=0, 1611 s, 22:45; the nine counts; 2990 succeeded and 4 canceled; the cited lines; 0 error, warn and FAILED lines; the inferred mapping; the 4 canceled AWS tests.
    - The Phase 10 block heading is now "Previous full `sbt check` (recorded, Phase 10)". Its content is unchanged.
  - Line 113, "Not done yet" table: "the full `sbt check`, the human gate and the commit are still to come" became "... step e2 test tightening and the full `sbt check` (passed, section 2) done; the human gate and the commit are still to come".
  - Line 339, evidence map: the report count "18 (`00` to `17` ...)" became "21 (`00` to `20` ..., step g2)", and "the full `sbt check` has not run" became "the full `sbt check` passed (report 20); uncommitted, human gate open".
  - Line 417, section 11: "(uncommitted, full `sbt check` not yet run)" became "(uncommitted, human gate open; the full `sbt check` passed, section 2)".
  - Section 13: I added a "Phase 11 full-check update (step g2, brief 20)" bullet.
- No residual limit was removed anywhere.

COMMANDS RUN (all read-only):
- `grep -n "Tests:"`, `grep -c "\[error\]"`, `grep -c "\[warn\]"`, `grep -c "\*\*\* FAILED \*\*\*"`, `sed -n '3812,3820p'`, `sed -n '3757,3762p;2194,2199p'` and `head -3` on target/phase11-logs/check.log.
- `grep -n "Tests:\|Total number\|EXIT="` on crossmodule-step-e2.log.
- An awk count of the `- ` test lines under six suite headings in check.log.
- Reads and greps of build.sbt (lines 408-425), reports 18 and 20, STATE.md, phase-10/human-gate.md, and the eight docs files.
- `git status --short`.
- A `[ -e ]` link loop over the eight files.

TEST RESULTS (command replay; I ran no sbt or test command):
- check.log `Tests:` lines, as observed:
  - `1272:[info] Tests: succeeded 1236, failed 0, canceled 0, ignored 0, pending 0`
  - `1521:... succeeded 150, failed 0, canceled 0 ...`
  - `1641:... succeeded 104, failed 0, canceled 0 ...`
  - `1771:... succeeded 67, failed 0, canceled 0 ...`
  - `2198:... succeeded 324, failed 0, canceled 4 ...`
  - `2469:... succeeded 249, failed 0, canceled 0 ...`
  - `2690:... succeeded 79, failed 0, canceled 0 ...`
  - `3761:... succeeded 738, failed 0, canceled 0 ...`
  - `3813:... succeeded 43, failed 0, canceled 0 ...`
- `grep -c` printed 0, 0 and 0 for `[error]`, `[warn]` and `*** FAILED ***`.
- Other check.log lines:
  - L3759: "Total number of tests run: 738"
  - L3760: "Suites: completed 64, aborted 0"
  - L3815: "[info] markTestRun: wrote /Users/roserobot456/Projects/scholar_chain/.claude/.last-test-run"
  - L3816: "[success] Total time: 1611 s (0:26:51.0), completed Nov 11, 2026, 10:45:53 PM"
  - L3817: "WALL_SECONDS=1616"
  - L3818: "EXIT=0"
- crossmodule-step-e2.log: "112:[info] Total number of tests run: 47", "114:[info] Tests: succeeded 47, failed 0, canceled 0, ignored 0, pending 0", "117:EXIT=0".
- Suite counts in check.log: "VectorSpecLoadCountResourceNameAdversarialSpec 2944 9", "AnswerRuleAndBudgetAdversarialSpec 3384 5", "DatasetArgumentAdversarialSpec 3531 8", "DisputedOrcidAndChainedClusterAdversarialSpec 3683 9", "ConfigOmissionAdversarialSpec 3704 10", "DblpUnclosedRecordAdversarialSpec 3715 6".
- Arithmetic: 1236+150+104+67+324+249+79+738+43 = 2990.

VALIDATION RESULTS (link check output, quoted):
- README.md: 86 distinct targets, 0 missing
- docs/adversarial-testing.md: 33 distinct targets, 0 missing
- docs/storage.md: 22 distinct targets, 0 missing
- docs/services.md: 16 distinct targets, 0 missing
- docs/runtime-agents.md: 23 distinct targets, 0 missing
- docs/hadoop-jobs.md: 7 distinct targets, 0 missing
- docs/entity-resolution.md: 11 distinct targets, 0 missing
- docs/spark-jobs.md: 10 distinct targets, 0 missing
- Anchors were not checked, and no dedicated link-check tool was run.
- A final grep found no remaining Phase 11 "has not run" sentence. The hits that remain in services.md L31, runtime-agents.md L34 and spark-jobs.md L18, L29, L772 and L773 are earlier-phase history.

ASSUMPTIONS:
- The project for each `Tests:` line is inferred from the `modules` order in build.sbt (lines 412-423). The docs say so.
- "7 new tests" means the tests report 18 marks [NEW]. The awk suite counts agree.
- I counted 2990 = 2897 + 8 (core, report 09) + 85 (crossModuleTests, 653 to 738) myself from the per-project numbers.

RISKS:
- Beyond the brief's literal list, I also updated three things in adversarial-testing.md so the file does not contradict itself: the section 6 weak-spots bullet (kept, with a sentence appended), the section 7.2 status cells, and the section 3.1 spark and datasetValidation cells. The orchestrator may revert them if it reads the brief more narrowly.
- I left runtime-agents.md section 11 item 19 ("G1-5, untested C3 cases (section 8)") unchanged, as a residual limit under the brief. It is now partly stale, because report 18 added C3 tests. The orchestrator should decide whether to update it.
- The e2 test changes (report 18) have not been reviewed. Every doc says so.

MANUAL ACTION REQUIRED: none from this step. The human gate and the commit remain open.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none. No hook blocked any command or write.
NEXT GATE: The orchestrator reviews these doc changes, then the Phase 11 human gate and the commit.
