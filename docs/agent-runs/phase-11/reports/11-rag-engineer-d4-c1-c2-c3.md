# Report 11: rag-engineer, repair of D4 with C1, C2 and C3 (step d3, rag)

Source: verbatim model output of the rag-engineer subagent, assembled by the orchestrator. Handback number 1 of 1. Work order first line: "Use the rag-engineer agent. You own `modules/rag/**` and `prompts/**` only." (brief: `../briefs/11-rag-engineer-d4-c1-c2-c3.md`). Received 2026-11-11 (UTC timestamp not recorded). The orchestrator's check of the central claims is in `../STATE.md`.

---

STATUS: COMPLETE
OWNER: rag-engineer
WORK ORDER: Phase 11, step d3 (repair round 1, rag). Brief /Users/roserobot456/Projects/scholar_chain/docs/agent-runs/phase-11/briefs/11-rag-engineer-d4-c1-c2-c3.md. Repairs D4 together with C1, plus C2 and C3 (human decision 11). Stage S10.

FILES CREATED:
- /Users/roserobot456/Projects/scholar_chain/target/phase11-logs/run-rag-repair.sh (the launch script; build output directory, not source)
- /Users/roserobot456/Projects/scholar_chain/target/phase11-logs/rag-repair.log (the run log)

FILES MODIFIED (all production code in modules/rag; `git diff --stat -- modules/rag`: 6 files, 128 insertions, 21 deletions):
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/main/scala/scholarchain/rag/runtime/GraphGate.scala (D4/C1)
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/main/scala/scholarchain/rag/runtime/SemanticContextAgent.scala (D4/C1)
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/main/scala/scholarchain/rag/runtime/AnswerSynthesis.scala (C2)
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/main/scala/scholarchain/rag/runtime/CollaborationWorkflow.scala (C2, C3)
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/main/scala/scholarchain/rag/runtime/ClaimRenderer.scala (C3)
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/main/scala/scholarchain/rag/runtime/ClaimVerifier.scala (C3)
No changes to prompts/**, core, storage, services, tests/** or docs/. No existing test edited.

COMMANDS RUN:
- `ps -axo pid,command | grep "[j]ava.*sbt" || echo none` before the run printed `none`, and after the run printed `none`.
- `nohup bash /Users/roserobot456/Projects/scholar_chain/target/phase11-logs/run-rag-repair.sh`. It runs `sbt --batch "rag/scalafmtCheck" "rag/Test/scalafmtCheck" "rag/test"`, logs to /Users/roserobot456/Projects/scholar_chain/target/phase11-logs/rag-repair.log, and appends `EXIT=<code>`. Polled with an until-loop.
- Read-only greps and seds over modules/rag, modules/core and modules/services. `git status --short` and `git diff --stat`.
- The PostToolUse formatter hook ran after each Edit. It reported that it reformatted GraphGate.scala, ClaimRenderer.scala and CollaborationWorkflow.scala.
- I did not run a root `sbt check` and did not write the marker.

TEST RESULTS (observed in rag-repair.log):
- "Total number of tests run: 249"
- "Suites: completed 17, aborted 0"
- "Tests: succeeded 249, failed 0, canceled 0, ignored 0, pending 0"
- "All tests passed."
- `EXIT=0`
- grep counts: 0 `[error]` lines, 0 "isn't formatted" lines.
- I did not observe the rag test count from before my change, so I cannot confirm 249 is unchanged. I added no tests.
- No existing rag test changed outcome under C3, so I edited none.

VALIDATION RESULTS:
- Format: the log shows "scalafmt: Checking 6 Scala sources (.../modules/rag)..." then two `[success]` lines, for rag/scalafmtCheck and rag/Test/scalafmtCheck.
- Retrieval and groundedness evaluation on a fixed evaluation set: NOT RUN. The brief limits me to rag/test and the format checks. No groundedness score is claimed.
- No prompt text changed. The model-facing missing-evidence text for the context budget is byte-identical to before.

EXACT NEW GAP PHRASES (D4 + C1). Each is a fixed phrase written by code. The answer shows each gap as "Missing evidence: <gap>."
- Graph read error (GraphGate, through new `GraphGate.failedGap`): `<QUERY_NAME> failed: <StorageErrorKind wire>`, for example `COMPONENT_OF_RESEARCHER failed: LIMIT_EXCEEDED`.
- Graph read that threw: `<QUERY_NAME> failed: UNDERLYING_FAILURE`. The exception class is no longer included.
- Vector query error: `<index wire>: vector query failed: <StorageErrorKind wire>`, for example `...: vector query failed: LIMIT_EXCEEDED`. Both substrings that the E2 test (:212) asserts are kept. The index wire is the code-defined logical index name, not the deployment resource.
- Embedder error: `semantic retrieval skipped: the query could not be embedded (RETRYABLE)`, or `(FINAL)`. EmbeddingError has no kind enum, so its retryable class is the kind code.
- The audit never persisted the full detail (QueryAudit has no gap field), so the detail is now nowhere. No field was added.
- Other `.render` sites that I checked and LEFT UNCHANGED, because they produce neither a gap nor client-visible text: ResearcherResolver.scala:60, QueryPlanner.scala:177, AnswerSynthesis.scala:240 and CollaborationWorkflow `.render`. These go only to `WorkflowResult.failure`, and a grep of modules/services found no reader of `.failure`. Also AuditStage.scala:293/317/396-405/469/513 (audit write problems, no services reader found) and EmbeddingRunner (S08 batch). The decode error in `GraphGate.typed` (core decode text) and SemanticContextAgent:169 (core validation text) are core messages, not adapter text, and also stay as they were.

SUBSTANTIVE-CLAIM RULE FOR C3:
- A query is ANSWERED only if some review has both of these:
  - (a) `shownSubstantive`: the claim is shown, and at least one of its SHOWN sentences (`fitted.shown`, after the claim text limit) is `RenderedStatement.substantive`.
  - (b) its `shownEvidenceIds` intersect `EvidencePackage.substantiveGraphIds`.
- A sentence is substantive when `ClaimRenderer.isSubstantive(kind, fact)` holds. That means the statement kind is not RESEARCHER_IDENTITY, TIME_WINDOW or EVIDENCE_EXISTS, AND the cited graph fact is not a RESEARCHER_IDENTITY record.
- The fact check is what excludes NUMERIC_VALUE on identity keys (nameSimilarity, candidateCount, identityConfidence).
- The flag is set at render time and OR-merged in `ClaimRenderer.distinct`. It is a rag-local field with default false. No core type changed.
- If claims are shown but none is substantive, the outcome is ABSTAINED_EVIDENCE with the fixed failure text "no shown claim states a collaboration fact; identity or time-window statements alone do not answer the question". That text contains no model text.
- This path keeps the same shape as the existing "no drafted claim is supported" ABSTAINED_EVIDENCE path. `answer`, `verification` and `draft` are all set, and `againstAnswer` has already been checked. The audit therefore records the same answer hash and claim entries as the in-memory answer.
- Core QueryAudit validation only constrains ANSWERED, so the change needs nothing from core.
- Services return only ANSWERED answers (STATE.md, QueryService:371/400; not re-read by me).

HOW C2 REACHES THE ANSWER AND THE AUDIT:
- After synthesis, `AnswerSynthesisAgent.withBudgetGap(ev0, syn.omittedEvidence)` appends the gap `<N> evidence items exceed the context budget` to `EvidencePackage.gaps`. The bundle itself is unchanged.
- The workflow stores that package and passes it to the verifier and the composer. The answer's uncertainty therefore reads "Missing evidence: <N> evidence items exceed the context budget." This is a count with no content.
- Audit: when N > 0, the existing `QueryAudit.metricVersions` map gets a key `evidenceOmittedForContextBudget` -> "N" (constant `CollaborationWorkflow.OmittedForBudgetKey`).
- The answer hash in the audit also covers the uncertainty text.
- No new core field.
- `requestData` now builds the model's missingEvidence through the same helper, so the text is identical to before.

ASSUMPTIONS:
- Client-visible text means the AnswerResponse, and the explain view of the audit. I found by grep that services read neither `WorkflowResult.failure` nor the audit write problems. I did not read services beyond grep.
- `metricVersions` is shown through ExplainService (ExplainService.scala:54). The new key carries only a count.

RISKS:
- Untested by design. The proving tests belong to test-engineer.
- A hosted model's identity-only drafts are not exercised; only LocalRuleModel runs.
- The E2 test (tests/adversarial S3VectorsThrottleAdversarialSpec :212/:281/:294) was not run by me. The kept substrings should satisfy :212, and :294 should now pass. Not verified.
- Any test under tests/** or modules/services that asserts the old gap text (resource, class name, embedder detail) or an exact metricVersions map with budget omission would now fail. Not checked, because I may not read tests/**.

MANUAL ACTION REQUIRED: none from me. SubagentStop stale-marker block: not yet observed at the time of writing. If it appears, it is the expected rule 16.6 block, and my rag/test result is above.

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none

NEXT GATE:
- test-engineer writes the proving tests:
  - graph-store failure and graph-read exception to the API with no class or resource name
  - embedder failure with RETRYABLE/FINAL only
  - context-budget omission in uncertainty plus the metricVersions key
  - identity-only, time-window-only and identity-key-only shown claims giving ABSTAINED_EVIDENCE, with the audit consistent
  - test-engineer then reruns S3VectorsThrottleAdversarialSpec.
- code-reviewer reviews this diff.
- documentation-engineer must update:
  - docs/runtime-agents.md section 8: ANSWERED requires a shown substantive sentence under the rule above, plus the new abstention failure text.
  - The runtime-agents.md text on gaps and missing evidence: fixed gap phrases and no adapter detail. This closes the N8 note near line 448.
  - The C2 reporting: uncertainty gap plus the metricVersions key `evidenceOmittedForContextBudget`.
- Then the one full `sbt check` by the last owner.
