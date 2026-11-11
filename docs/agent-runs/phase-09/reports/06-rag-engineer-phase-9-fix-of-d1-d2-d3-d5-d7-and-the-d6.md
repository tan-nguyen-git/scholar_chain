# Report 06: rag-engineer

Source: final SubagentHandback report of subagent run, verbatim, assembled by the orchestrator (2026-11-11). Model output, not a human statement. Reports in this run: 1 handback(s) from this run; the last is shown.

Timestamp (UTC): 2026-11-11T15:09:43.857Z

---

STATUS: COMPLETE
OWNER: rag-engineer
WORK ORDER: Phase 9 fix of D1, D2, D3-D5, D7 and the D6 ripple (stage S10), in `modules/rag/**` only. `prompts/**` is unchanged.

FILES CREATED:
- /Users/roserobot456/Projects/scholar_chain/target/phase9-logs/rag-fix.sh (launch script, under target/)
- /Users/roserobot456/Projects/scholar_chain/target/phase9-logs/rag-fix.log (log of the final run)

FILES MODIFIED (all in the still-untracked runtime tree):
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/main/scala/scholarchain/rag/runtime/ClaimVerifier.scala
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/main/scala/scholarchain/rag/runtime/AnswerComposer.scala
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/main/scala/scholarchain/rag/runtime/AuditStage.scala
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/main/scala/scholarchain/rag/runtime/RuntimeConfig.scala
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/main/scala/scholarchain/rag/runtime/QueryPlanner.scala
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/main/scala/scholarchain/rag/runtime/LocalModels.scala
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/main/scala/scholarchain/rag/runtime/CollaborationWorkflow.scala
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/test/scala/scholarchain/rag/runtime/ClaimVerifierSpec.scala
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/test/scala/scholarchain/rag/runtime/CollaborationWorkflowSpec.scala
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/test/scala/scholarchain/rag/runtime/QueryPlannerSpec.scala

PER-DEFECT FIX:
- D1 (audit not persisted): The audit's own provenance now comes from `AuditStage.auditSources`.
  - It inlines every distinct bundle-item source when the base64 of the provenance JSON fits within the new `RuntimeLimits.maxAuditProvenanceChars`. The default is 1536, the same as the storage S3 cap; rag cannot import that constant, so the composition root has to set this value if the cap changes.
  - Over the budget, it falls back to run-level sources only: the query source plus `config.graphSources`.
  - Provenance back to the source record and the pipeline run is kept. The audit still names the runtime run, `graphRunIds`, `evidenceBundleId` and every evidence ID. The bundle, stored as content through `EvidenceBundleStore`, keeps each item's full provenance.
  - No core change was needed.
- D2 (EVIDENCE_LOOKUP never retrieves): core's EVIDENCE_LOOKUP allowlist can read works only by edge ID, and only DIRECT_COLLABORATION's allowlist has COAUTHOR_EDGE_BETWEEN.
  - So `QueryPlannerAgent.build` now adds DIRECT_COLLABORATION when the plan has EVIDENCE_LOOKUP, exactly two names, no path or direct operation, and room under maxOperations. This follows the existing Communities→Bridge addition.
  - The PathFinder then reads the edge and WORKS_SUPPORTING_COAUTHOR_EDGE through GraphGate. The result is bounded by graphLimit and typed. It returns a DIRECT_TIE fact with works, workIds, first and last year, and the Spark run.
  - The rule model's DIRECT_TIE claim now lists the supporting works (up to 240 characters, with no count written) and asserts the years.
- D3 to D5 (ClaimVerifier): new text checks.
  - A window ID in the text must be stated by an assertion or held by cited evidence. If not, it is CONFLICTED when the cited evidence holds windows, otherwise FAILED.
  - A community or component ID in the text must be the subject or object of an assertion.
  - A work ID in the text must be in the cited items' works.
  - A resolved researcher named in the text (from identity facts in the bundle) must be asserted or attributed.
  - A COAUTHOR_COUNT, TEAM_SIZE, BRIDGE_SCORE or NUMERIC_VALUE statement with an empty subjectId on a researcher's fact fails unless the text names that researcher, by ID or by resolved name.
  - A Community field statement with an objectId that the fact does not hold now fails, and the rule model sets the neighbour as objectId on COMMUNITY_TIE claims.
- D7 (decision 10): new `ClaimVerificationAgent.isNumericOrPath`: the text has a digit, "path" or "hop", or the claim has any assertion other than identity or title.
  - Such a claim that is UNSUPPORTED, or PARTIALLY_SUPPORTED with nothing to restate, is REMOVED and kept only in the report. Non-numeric unsupported claims stay LABELLED.
  - AnswerComposer counts removals separately. Summary: "N removed as contradicted, M removed as unsupported;". Uncertainty: "M numerical or path claim(s) were removed because the evidence does not support them; they are kept in the verification report only." "see each claim's label" now appears only when a shown claim is not verified.
  - Composing an answer that would show a numerical or path claim with no evidence is refused as a contract defect.
  - Audit counts still come from the report, so they include removed claims.
- D6 ripple: the verifier uses core `expectedStatus` unchanged. The workflow is ANSWERED only when a claim that is shown (not REMOVED) is VERIFIED or PARTIALLY_SUPPORTED. Specs are updated: a semantic-only number is now UNSUPPORTED and REMOVED, and EVIDENCE_EXISTS alone gives UNSUPPORTED.

COMMANDS RUN:
- `ps -axo pid,command | grep "[j]ava.*sbt"`: empty before each run.
- `nohup bash .../target/phase9-logs/rag-fix.sh` (runs `sbt --batch "rag/test" "rag/scalafmtCheck" "rag/Test/scalafmtCheck"`), then polled the log. Three runs; the first two had 1 failure each in my new D4 test, fixed in the verifier. No full `sbt check` was run, and no marker was written.
- Read-only greps.

TEST RESULTS (observed, final rag-fix.log):
```
[info] Total number of tests run: 195
[info] Suites: completed 14, aborted 0
[info] Tests: succeeded 195, failed 0, canceled 0, ignored 0, pending 0
[info] All tests passed.
[info] scalafmt: Checking 7 Scala sources (.../modules/rag)...
[success] Total time: 1 s
[info] scalafmt: Checking 3 Scala sources (.../modules/rag)...
[success] Total time: 0 s
EXIT=0
```
There was no "isn't formatted properly" line. A grep for storage, spark, hadoop, entityresolution or services imports in modules/rag found 0 matches.

VALIDATION RESULTS: I did not run the retrieval or groundedness benchmark. It lives in tests/ (test-engineer), and the work order allows only `rag/test`. No scores are claimed. The suites are `scholarchain-runtime-benchmark-known-graph` and the DBLP-1k suite, version 1.0.0, both PENDING_HUMAN_APPROVAL. No prompt changed, so there is no prompt evaluation effect to report.

ASSUMPTIONS (not observed):
- The real Neptune adapter returns `workId` rows for WORKS_SUPPORTING_COAUTHOR_EDGE. Per the comment in NeptuneStatements, the adapter splits the property; the rag fake does the same.
- The KnownGraph audits that passed storage before still fit within 1536, so they keep inlining all sources.
- The 4 failing DBLP audits fit once collapsed to the query source plus graphSources.

tests/ EXPECTATIONS LIKELY TO CHANGE (for test-engineer):
1. ClaimVerificationAdversarialSpec "a fabricated evidence ID is UNSUPPORTED, dropped from the answer claim and named" (around :281-303). The claim is now REMOVED, so `find(_.text.contains("[UNSUPPORTED]")).get` will throw. The fabricated ID is in the report's `missingEvidenceIds`.
2. ClaimVerificationAdversarialSpec :145 was flagged in the D6 ripple. By my reading, the text-only number change (60_003) stays PARTIALLY_SUPPORTED and WEAKENED. The window-in-text (60_007) and name-attributed (60_008) cases are now CONTRADICTED or REMOVED, and the test only asserts "not VERIFIED", so they should still pass.
3. RuntimeCrossModuleContractSpec :154-158 ("bundle sources ⊆ audit provenance sources") holds only while the audit fits the budget. On DBLP-scale bundles it should check against the persisted bundle, with the audit naming query plus graphSources.
4. Benchmark KG-29/30 and the DBLP-03/05/06/11 audit checks should now pass. A rerun of `crossModuleTests/test` is needed to confirm this.

RISKS:
- The budget duplicates the storage cap as a configurable default, so a smaller adapter cap needs a config change. A core port constant would be the cleaner home (optional domain-engineer follow-up).
- The collapsed audit drops the entity-resolution and semantic sources from its own provenance. They stay in the bundle; without a bundle store they are only reachable through evidence IDs.
- Name matching is whole-word and case-insensitive on resolved names only. An unresolved name in the text is caught only through the subject-less attribution rule.
- The answer-synthesis prompt v1 does not yet tell a real model to assert every ID, window, work and name it writes. A real model may get more claims removed or weakened. A v1.1.0 prompt with an evaluation is suggested.
- Planner-added DIRECT_COLLABORATION adds the Intensity glossary line to EVIDENCE_LOOKUP answers.

MANUAL ACTION REQUIRED: None beyond the phase flow: test-engineer reruns `crossModuleTests/test`, then code review.
SubagentStop is expected to block on the stale marker (rule 16.6). If it fires, it is that expected block, not a failure.

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: test-engineer reruns `crossModuleTests/test` and adjusts tests/ expectations 1 and 3; then code-reviewer (S13); then the one full `sbt check`.
