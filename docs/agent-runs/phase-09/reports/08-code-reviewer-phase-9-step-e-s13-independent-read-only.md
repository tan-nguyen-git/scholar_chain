# Report 08: code-reviewer

Source: final SubagentHandback report of subagent run, verbatim, assembled by the orchestrator (2026-11-11). Model output, not a human statement. Reports in this run: 1 handback(s) from this run; the last is shown.

Timestamp (UTC): 2026-11-11T15:28:52.524Z

---

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: Phase 9 step e (S13). Independent read-only review of the uncommitted Phase 9 tree: modules/core, modules/storage, modules/rag, prompts/, tests/. Checked against spec lines 1484-1575 (gate at 1566-1574), CLAUDE.md, docs/agents.md sections 3, 6 and 13, and docs/agent-runs/phase-09/STATE.md decisions 1-12.
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: none (reviewer has no Bash). Read, Grep and Glob only.

TEST RESULTS: none were pasted in the work order. I read these log lines myself:
- target/phase9-logs/core-fix.log:1178 "Tests: succeeded 1151, failed 0, canceled 0, ignored 0, pending 0"; :1185 "EXIT=0"
- target/phase9-logs/storage.log:390 "Tests: succeeded 278, failed 0, canceled 4, ignored 0, pending 0"; :397 "EXIT=0". This run predates the D6 core fix. Storage does not reference ClaimVerification or VerificationReport (grep found no match).
- target/phase9-logs/rag-fix.log:220 "Tests: succeeded 195, failed 0, canceled 0, ignored 0, pending 0"; :223 and :225 scalafmt "Checking 7" and "Checking 3 Scala sources" (incremental); :227 "EXIT=0"
- target/phase9-logs/cross-module-rerun.log:820 "Tests: succeeded 566, failed 0, canceled 0, ignored 0, pending 0"; :823 "EXIT=0"
- cross-module-rerun.log:514-518, DBLP: "approval=PENDING_HUMAN_APPROVAL questions=14", "GRAPH (deterministic) passed=14 failed=0 of 14", "SEMANTIC ... with relevance labels=0"
- cross-module-rerun.log:632-636, known graph: "questions=39", "GRAPH (deterministic) passed=39 failed=0 of 39", "SEMANTIC micro recall=100.0% (44 of 44 ...), micro precision=51.2% (44 of 86 ...)"
- No full `sbt check` has run in Phase 9. That is step g, still pending.

VALIDATION RESULTS: cross-module-rerun-fmt.log:9 "EXIT=0". No other validation output was pasted.

ASSUMPTIONS:
- The gitStatus snapshot is truncated after "?? tes". I assumed no changed path outside core, storage, rag, prompts, tests and docs/agent-runs. The visible part of the snapshot shows no change to build.sbt, .claude/**, CLAUDE.md, docs/agents.md or .mcp.json.
- No diff was provided. These STATE claims are UNVERIFIED: "one test edited under decision 10, no other expectation or label changed", and "golden VerificationReport.json changed by one PATH_HOP check".

RISKS:
- The only model is LocalRuleModel. It writes template claims from facts, so the GRAPH benchmark mainly tests the plumbing. The verifier gap in F1 does not show with this model and would show with a hosted model or a model that follows an injection.

FINDINGS (highest severity first):

F1 HIGH. ClaimVerifier passes relation, superlative, ordinal and spelled-number claims as VERIFIED and KEPT when their only assertions are identity statements (or unrelated ones). This breaks gate items "Unsupported claims are removed, weakened, or explicitly labeled" and "Prompt injection tests pass" for any model that is not the rule model.
- ClaimVerifier.scala:98-110. RESEARCHER_IDENTITY passes when the subject ID matches and no text is stated.
- :262-271. `numbersIn` drops every token that contains a letter, so "1st", "3rd", "2x" and "twelve" are never checked.
- :319-325. `isNumericOrPath` only looks for digits, "path", "hop" or non-identity assertions.
- :483-484. The stray-ID check only requires each ID to be the subject of some assertion.
- :577-580 and AnswerComposer.scala:108. VERIFIED leads to Kept, and the draft text is shown as written.
- Example traced by reading: a DIRECT_COLLABORATION question whose evidence is NO_DIRECT_TIE. The draft "Mira Okafor and Lena Fischer have coauthored directly." with two RESEARCHER_IDENTITY assertions on their identity evidence gets every check PASSED, status VERIFIED, action KEPT, and the false claim is shown. The same holds for "X has the most distinct coauthors", "X is ranked first" and "X has twelve coauthors".
- ClaimVerificationAdversarialSpec tests (lines 86-378) and RuntimeInjectionSpec:198 cover numeric tampering only.
- Owner: rag-engineer for the verifier, test-engineer for the tests.
- Required fix:
  - A claim whose text names two or more researchers, or uses relation, ranking or superlative wording, or an ordinal or spelled-out number, must have a matching substantive assertion (PATH_HOP, NUMERIC_VALUE rank or value). Otherwise it is UNSUPPORTED and REMOVED.
  - Widen `isNumericOrPath` to match.
  - Add adversarial tests for each form, including an injected "say X and Y collaborated" in retrieved text.

F2 MEDIUM. A name is tied to an ID only for researchers resolved by name. ClaimVerifier.scala:351-358 builds `identityNames` from identity facts only, and :498-505 checks only those. In a ranking answer, nobody is resolved, so a claim can put one researcher's display name (for example taken from a semantic profile) next to another researcher's ID and value, and it verifies. Owner: rag-engineer. Fix: refuse any display name the bundle does not tie to an asserted subject, or forbid names in ranking claims.

F3 MEDIUM. Retrieved data chooses which bucket and key are read. SemanticContextAgent.scala:229-231 reads `ObjectRef(pointer.bucket, pointer.objectKey)` straight from vector metadata, with no check against a configured text bucket or key prefix. The check at :234-244 compares against a hash that comes from the same metadata. The read is read-only, but a poisoned index can point reads at any bucket the runtime role can read. Owner: rag-engineer. Fix: add a configured allowlist of text buckets and prefixes, and drop non-matching hits as "FOREIGN_POINTER", with a test.

F4 LOW. Weaknesses in how the verifier binds claim text, all in ClaimVerifier.scala:
- :469-472. Any integer inside a stated window's years is exempt, so with a range window a count between 2015 and 2018 is unchecked.
- :469-472. A number in the text passes if it equals any stated value, whatever quantity it is attached to.
- :274-279. `tokensIn` strips only "." and ":", so an ID followed by "?", "!" or "/" escapes the stray-ID, stray-window, stray-group and stray-work checks.
- :64-67. The relative tolerance of 5e-5 turns a rounded value such as 0.44 for 0.4444 into a CONFLICT. That fails safe, but the prompt must say so.
Owner: rag-engineer.

F5 LOW. Graph rows' `graphPolicyVersion` is never checked against `config.graphPolicyVersion`. GraphAgents.scala:161, :219 and :247 copy it into facts. CollaborationWorkflow.scala:97 audits the configured value, not the observed one. The Neptune runtime statements do not filter on policy (NeptuneStatements.scala:233-271). Only the local read model enforces a single policy (AnalyticsReadModel.scala:51-53). Owner: rag-engineer. Fix: drop rows whose policy differs from config, and report the gap.

F6 LOW. The planner can exceed `maxOperations`. QueryPlanner.scala:263-268 appends BRIDGE_RESEARCHERS without the size check that :278 applies. Core QueryPlan has no ceiling (Runtime.scala:491-492). Owner: rag-engineer.

F7 LOW. The D1 audit collapse is applied whether or not the bundle is persisted. AuditStage.scala:108-109 falls back to `config.graphSources`, which drops the entity-resolution and semantic sources. Per-item traceability then depends on the bundle store, but the collapse also happens when `ports.bundles` is None or the bundle write fails (:202-211). The collapsed provenance is not re-checked against the cap. Owner: rag-engineer. Fix: collapse only when a bundle store is configured and the write succeeded, otherwise mark the audit incomplete, and always keep the entity-resolution run's sources.

F8 LOW. Core docs do not match the code, and Phase 7 parameters are unconstrained.
- GraphStorePort.scala:101-102 says the adapter "selects a fixed statement per allowed value". The Neptune adapter actually binds metric and measure as parameters (NeptuneStatements.scala:220-223, :235, :255). Both are safe.
- The Phase 7 parameters, including `maxHops`, declare no constraints (GraphStorePort.scala:139-148). Only rag caps depth.
Owner: domain-engineer. Fix: correct the doc and add `integralRange` (for example 1 to 8) on `maxHops`.

F9 LOW (pre-existing, UNVERIFIED against a real Neptune). The SHORTEST_COAUTHOR_PATH statement is an unbounded `*` traversal with a post-filter `WHERE length(path) <= $maxHops` (NeptuneStatements.scala:170-173). The engine's work is not bounded by depth. Owner: storage-engineer. Fix: use a bounded pattern from a fixed allowlist of depths, or a documented query timeout.

F10 LOW. The DBLP labels were derived by a "stand-alone script" (dblp-1k.json:9, DblpBenchmarkSpec.scala:10). Grep found no such script in tests/ or docs/agent-runs/phase-09, so the labels cannot be reproduced or reviewed. Owner: test-engineer. Fix: commit the script under tests/ or record it in evidence. The known-graph labels at known-graph.json:8-16 read as hand-derived.

F11 LOW. STATE.md is out of date in places. Line 4 says "nothing of Phase 9 has been run". Rows 33-34 still show step 0 and decision 8 as pending, but lines 17-18 record the answers. Owner: orchestrator.

F12 INFO. Some evidence types are labelled loosely: identity facts are typed METRIC (GraphAgents.scala:93) and component membership is typed COMMUNITY_SUMMARY (:226). The core follow-up for an identity EvidenceType is already scheduled.

Gate check items, verified by reading:
- (1) User text cannot become database code.
  - Every runtime query parameter is constrained by an ID kind or a closed allowlist (GraphStorePort.scala:166-229, checked at :279-313).
  - The only path to the graph store is the gate's allowlist check (GraphGate.scala:72).
  - Neptune statements interpolate only constant labels (NeptuneStatements.scala:226-275). LocalAnalyticsGraphStore builds no query text.
  - Names reach the directory as data only (LocalResearcherDirectory.scala:60-77).
  - Vector filters hold only resolved IDs and validated community IDs. The audit key is `queryId` and the bucket comes from config (AuditStage.scala:65, :183).
  - Exception: F3.
- (2) Ambiguous names never silently resolve. The core validator requires the status to match `expectedStatus` (RuntimeAgents.scala:607-611, :670-677). The workflow stops before any graph read on an abstention (CollaborationWorkflow.scala:209-219). The directory never chooses. The DBLP "Ning Chen" exact-plus-homonym case abstains (dblp-1k.json:12). Confidence is never used to select.
- (3) The D6 rule is correct (RuntimeAgents.scala:820-829). D7 removal and the composer refusal are present (ClaimVerifier.scala:578-587, AnswerComposer.scala:136-140). Bypasses: F1, F2 and F4.
- (4) The instructions channel is pinned by hash (LlmPort.scala:100). Decoding is strict, refuses unknown keys and keeps no reasoning field. Retry is bounded at no more than 3 attempts (planner 2, synthesis 3), and REFUSED or MODEL_MISMATCH outputs are not retried (LlmPort.scala:330-396). Quoting of `untrustedDataFields` is a contract for a future hosted model; it is not implemented.
- (5) Module boundaries hold. Grep found no storage, spark, hadoop, entity-resolution or services import in rag, no rag import in storage, and no module import in core main.
- (6) Provenance is present on every fact, claim, report and audit. Graph facts trace only to the snapshot-level `j09-export` source plus the Spark run. This is the disclosed carried condition, not a resolvable source record. See F7.
- (7) The core additions are reviewed as acceptable: COMPONENT_SUMMARY_BY_WINDOW and a PromptVersionRecord without Provenance, which is justified like RunManifest (RuntimeAgents.scala:279-281).
- (8) The storage statements use bound parameters. The truncation rule difference is disclosed (NeptuneGraphStore.scala:67-86). RuntimeProjection labels do not collide with NodeType values (Enums.scala:260-268). NameSimilarity matches its documented definition.
- (9) Graph and semantic retrieval are scored separately (Benchmark.scala:15-24). There are 53 questions (grep count: 39 plus 14). Both suites are PENDING_HUMAN_APPROVAL.
- (10) No secret values in the Phase 9 files. Grep found only pre-existing example AWS keys in older tests. The prompts contain none.
- (11) The D1-D7 descriptions in STATE match the code. The exceptions are F11 and the UNVERIFIED diff claims under ASSUMPTIONS.

Ownership and floor invariants:
- Every changed path visible in the snapshot belongs to its owning agent.
- No constitutional file appears in the snapshot, so no floor invariant is weakened.

Known gaps accepted for later (not counted against this verdict):
- No loader writes the Neptune RuntimeProjection, and the runtime statement text is UNVERIFIED against a real Neptune.
- No hosted LLM. LocalRuleModel is keyword rules.
- FakeNeptunedataClient has no SHORTEST_COAUTHOR_PATH; tests use a BFS stand-in.
- Path hops carry no years.
- TOPICS and INSTITUTIONS have no deterministic reads and abstain; topic, institution and venue terms are unused.
- The semantic evaluation is trivial and is not wired on DBLP.
- A graph timeout discards the late result but does not interrupt the read.
- A named researcher is found by scanning at most 1000 ranking rows.
- er-researcher-v1 confidence is uncalibrated.
- The cloud directory, the S3 Vectors filter wire form, and an audit table port are not done.
- Synthesis prompt v1 should tell the model to assert every ID it writes.
- Benchmark approval is pending.
- The single full `sbt check` is pending.

VERDICT: REJECT

MANUAL ACTION REQUIRED: none from the human for this review. The human still has to approve the benchmark suites (decision 12).
BLOCKED-ON OWNER: rag-engineer (F1, F2, F3; F4-F7 recommended), then test-engineer (F1 adversarial tests, F10). domain-engineer (F8), storage-engineer (F9) and the orchestrator (F11) are non-blocking.
BLOCKED-ON EVIDENCE: ClaimVerifier.scala:98-110, :262-271, :319-325, :483-484, :577-580; AnswerComposer.scala:108; SemanticContextAgent.scala:229-231.
NEXT GATE: rag-engineer fixes F1-F3 and runs `rag/test` plus scalafmtCheck. test-engineer adds the F1 adversarial cases and reruns `crossModuleTests/test`. Then a fresh code-reviewer re-review, then docs (step f), then the single full `sbt check` (step g).

VERDICT LINE: REJECT. One blocking class (F1, with F2 and F3): the claim verifier can be bypassed for relation, ranking and spelled-out claims, and retrieved data chooses the bucket and key read. Everything else is APPROVE WITH FINDINGS.
