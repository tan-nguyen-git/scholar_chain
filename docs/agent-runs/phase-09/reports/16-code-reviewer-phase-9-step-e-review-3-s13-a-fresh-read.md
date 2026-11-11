# Report 16: code-reviewer

Source: final SubagentHandback report of subagent run, verbatim, assembled by the orchestrator (2026-11-11). Model output, not a human statement. Reports in this run: 1 handback(s) from this run; the last is shown.

Timestamp (UTC): 2026-11-11T18:09:40.269Z

---

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: Phase 9 step e, review #3 (S13). A fresh read-only re-review of the decision-16 redesign (rendered shown text) against the review #2 REJECT (HIGH-1, HIGH-2, MEDIUM-3, LOW-4), plus a search for remaining gaps and a re-check of the Phase 9 gate (spec lines 1566-1574).
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: none (reviewer has no Bash)

TEST RESULTS: read from the logs, quoted exactly
- target/phase9-logs/cross-module-round5.log:874 `[info] Tests: succeeded 596, failed 0, canceled 0, ignored 0, pending 0`, :877 `EXIT=0`
- target/phase9-logs/rag-round4.log:254 `[info] Tests: succeeded 226, failed 0, canceled 0, ignored 0, pending 0`, :261 `EXIT=0`
- target/phase9-logs/core-fix.log:1178 `[info] Tests: succeeded 1151, failed 0, canceled 0, ignored 0, pending 0`, :1185 `EXIT=0`
- target/phase9-logs/storage.log:390 `[info] Tests: succeeded 278, failed 0, canceled 4, ignored 0, pending 0`, :397 `EXIT=0`. This run predates the core D6 change. storage/test was not rerun after it.
- No full `sbt check` has run yet.

VALIDATION RESULTS:
- rag-round4.log:150 `the registered hashes equal the pinned literals and the registry file`.
- The scalafmt lines in rag-round4.log:257-260 are incremental (6 and 3 sources).
- Compiler warnings in cross-module-round5.log:7-60 are "discarded non-Unit value" warnings. They do not make the assertions vacuous: `withClue(...)(x shouldBe empty)` still throws.

ASSUMPTIONS:
- The working tree is the uncommitted state described in STATE.md. The git-status snapshot I was given is truncated, so the ownership check covers only the paths listed in it: modules/core (domain-engineer), modules/storage (storage-engineer), modules/rag and prompts (rag-engineer), tests (test-engineer), and docs/agent-runs (human or orchestrator). No `.claude/`, CLAUDE.md, docs/agents.md, settings or hook file appears in it. Floor invariants: I found no change to any of them in what I could see. That is UNVERIFIED beyond the snapshot.
- Every bypass analysis below comes from reading the code. None of it was executed.

RISKS:
- `LocalRuleModel` is keyword rules, not a language model. Hosted-model behaviour under prompt 1.1.0 has not been evaluated.
- The benchmark results (KG GRAPH 39/39, DBLP GRAPH 14/14, semantic precision 44/86 on the known graph only) are agent-reported. Both suites are PENDING_HUMAN_APPROVAL. Semantic retrieval is not wired on DBLP, so the gate item "deterministic and semantic retrieval evaluated separately" rests on a small corpus.
- The Neptune statement text has not been tested against a real Neptune (carried over from earlier reviews).

FINDINGS:

A. Closure of the review #2 REJECT (verified by reading the code)

- HIGH-1: CLOSED, except for B1. The text a user sees is `ClaimReview.shownText`, the joined output of `ClaimRenderer.render` (ClaimVerifier.scala:31, :449-463; AnswerComposer.scala:109, :128).
  - Every value printed comes from the fact: ids, numbers, window, works (filtered by `StableIds.isWorkId`, :185), the metric enum wire, and the bridge measure filtered to the enum (:212).
  - The model's `field` only selects which key is rendered. It is never printed (ClaimRenderer.scala:196-423), and it is limited to `[A-Za-z][A-Za-z0-9_]{0,63}` (AnswerSynthesis.scala:36, :59-60).
  - `value` is a finite Double and is never printed. Shown numbers are the stored values through `fmt` with ASCII digits in `Locale.ROOT` (:88-90).
  - An identity statement that carries a field, value, object or window fails (ClaimVerifier.scala:163-167).
  - The summary and uncertainty strings are built by code from counts, the glossary, gaps and a fixed note (AnswerComposer.scala:95-106, :139-165).
  - The model's text goes into the core record only as a hash (RuntimeAgents.scala:922). LlmCallRecord holds no output text (RuntimeAgents.scala:383-395).
- HIGH-2: CLOSED. Every sentence names the researcher or group that the fact holds (ClaimRenderer.scala:172-178, :238-242, :274-277, :291-295). So a value can only be shown under its owner, whatever subjectId the model writes. The subject checks are at ClaimVerifier.scala:184, :200, :274-277, :283, :300, :317.
- MEDIUM-3: CLOSED. Names come only from IDENTITY evidence for that researcher id (`BundleNames`, ClaimRenderer.scala:15-41). In a ranking answer there is no identity item, so the sentence says "Researcher <id>".
- LOW-4: CLOSED. `complete = auditPersisted && errors.isEmpty` (AuditStage.scala:44). `auditPersisted` is true only when a configured store returned INSERTED or UNCHANGED (:387-389).

B. Blocking

B1. MEDIUM, blocking. Owners: rag-engineer (fix) and test-engineer (test).
- Defect: the shown claim text is cut to a fixed length, so a verified sentence can be cut mid-number or mid-id. `AnswerComposer.scala:128` passes `text.take(2000)` to `AnswerClaim.create`. Core sets no such limit (`AnswerClaim` validator, Runtime.scala:533-564). A claim may hold up to 12 statements (AnswerSynthesis.scala:97-103), and the model chooses which statements and in what order.
- Why it is reachable: each PATH_HOP or DIRECT_TIE sentence lists up to 10 work ids plus names (ClaimRenderer.scala:184-193, :468-473). With DBLP keys of about 35 characters, that is roughly 500 characters per sentence. A 4-hop path claim therefore exceeds 2000 characters. The cut can turn "and 13 more." into "and 1", or "has 15 joint publications" into "has 1". The user would then see a number that differs from the evidence, under status VERIFIED, which is exactly what decision 16 is meant to prevent. This length estimate is UNVERIFIED by execution.
- The tests mirror the cut (`ShownTextSupport.scala:57`, `c.text != exp.take(2000)`), so they cannot detect it.
- Required fix:
  - rag-engineer: never cut inside a sentence. Either show only whole leading sentences that fit, marking the claim WEAKENED with an uncertainty note and keeping the rest in the report, or split the claim, or refuse it.
  - test-engineer: remove the `.take(2000)` mirror and add a test with a claim whose rendering is over the limit. It should assert that the shown text is a whole-sentence prefix, or the decided alternative.

C. Non-blocking, recommended or scheduled

- N1. LOW-MEDIUM. Owners: domain-engineer (doc or field), rag-engineer. The report's VERIFIED status now refers to the statements, but it is stored against the hash of the model's text, which may be false.
  - Example: ClaimVerificationAdversarialSpec.scala:159-176 expects VERIFIED/KEPT for a draft whose text says "= 30" while the stored value is 3.
  - The core doc `claimTextHash: ... the drafted claim text that was checked` (RuntimeAgents.scala:794-795) is no longer accurate.
  - Recommendation: document that the status covers the statements and the rendered text, and consider adding a rendered-text hash to `ClaimVerification`.
- N2. LOW. Owners: domain-engineer and rag-engineer, scheduled. Audit persistence matches the spec list. QueryAudit holds the plan, resolved ids, evidence ids, metricVersions, graphRunIds, prompt and model versions, token counts in llmCalls, latency, verificationCounts and answerHash (RuntimeAgents.scala:1047-1069).
  - Persisting the model's text is not needed for the gate; it would be nice to have.
  - However, the per-claim report and the draft statements are not persisted anywhere, so ClaimVerifier.scala:78-79 ("a persisted bundle and draft can be re-verified later") is aspirational. Either persist the draft or report (a core field or an approved second object) or correct that doc.
- N3. LOW. Owners: rag-engineer, with storage-engineer and entity-resolution-engineer for the source data. Directory display names are rendered verbatim (ClaimRenderer.scala:178, :387, :433), with no filter for format, bidi or control characters. They are source data, not model output. `ShownTextSupport.oddCharacters` catches this in tests only. Recommendation: fall back to "researcher <id>" for such names.
- N4. LOW, rag-engineer. `fmt` prints 4 decimals, so a small non-zero bridge value or fraction shows as "0.0000" (ClaimRenderer.scala:88-90).
- N5. LOW, rag-engineer. When MAXIMUM_COAUTHORS_ON_ONE_PAPER is 0 (Enums.scala:194: "0 when there are no works"), the largest-team template shows "1 members" (ClaimRenderer.scala:442-450).
- N6. LOW, rag-engineer, scheduled as prompt 1.2.0. Prompt 1.1.0 is stale: "labelled or removed" (instructions.txt:3) and the wording-gate rules 3-4 (:8-9). The pin holds (rag-round4.log:150).
- N7. INFO. Owners: rag-engineer and test-engineer.
  - The test name at CollaborationWorkflowSpec.scala:198 still says "labelled".
  - In RuntimeInjectionSpec.scala:120-154 the invented-name output is never reached, because maxAttempts is 2 (log :803 shows two SCHEMA_VIOLATIONs). That case is covered elsewhere (rag-round4.log:232).
- N8. LOW, rag-engineer. `evidence.gaps` are shown in the answer's uncertainty (AnswerComposer.scala:165). They include adapter error renders (GraphGate.scala:84; SemanticContextAgent.scala:160, :174). They are not model or user text, but stored-data or adapter messages could reach a user.
- N9. LOW, test-engineer. tests/resources/benchmark/derive/README.md:4 claims the scripts were "copied verbatim" from a scratchpad that no longer exists. This is UNVERIFIABLE. Reword it, or record the hashes from the original run.
- N10. Process, for the human to judge. The rag-engineer removed four untracked files with plain `rm`; they cannot be restored from git. From their test names in rag-round3.log:8-14, :159-169 and :178-193:
  - ClaimWordingSpec tested only the word lists.
  - ClaimVerifierWordingSpec and ClaimVerifierStructuralSpec tested the removed text gate.
  - Their few positive cases are now covered by ClaimRenderingSpec templates (exact sentences at :360-452), "untampered answers: every claim VERIFIED" (cross-module log :643), and the CollaborationWorkflowSpec cases. The cases about relation wording, pair statements and ID parsing no longer apply under decision 16.
  - Conclusion: these files only tested the removed gate. No live behaviour lost its test.
- Known gaps accepted for later, not blocking: F8 and F9 (core maxHops doc; unbounded path traversal on real Neptune), LOW-5 (storage/test after D6, covered by the full check), Neptune text UNVERIFIED on real Neptune, benchmark human approval, prompt 1.2.0 plus an evaluation.

D. Gate re-check against the code as it is now
1. User text cannot become database code: HOLDS.
   - Graph reads are `GraphRead` values with typed parameters, behind the allowlist, budget and deadline (GraphGate.scala:57-101; GraphAgents.scala:404-407, :418-426, :482-490).
   - Neptune templates bind `$param` and interpolate only constants (NeptuneStatements.scala:153-163, :235-268).
   - Planner community ids are IdKind-validated and windows are derived from integer years (QueryPlanner.scala:89, :242-254).
   - Names go to the directory only as data (ResearcherResolver.scala:54-60).
   - Text pointers are allowlisted (RuntimeConfig.scala:199-203; SemanticContextAgent.scala:242-246).
   - The audit key comes from the validated query id (AuditStage.scala:113; CollaborationWorkflow.scala:142), and the bucket comes from config.
   - The injection tests pass (cross-module log :798-808).
2. Ambiguity abstention (decision 6): HOLDS. Core `decide` keeps only candidates above the floor and resolves only one, never truncated (RuntimeAgents.scala:713-726). The workflow stops before any graph read (CollaborationWorkflow.scala:242-252).
3. Every numeric or path claim shown has evidence ids: HOLDS (AnswerComposer.scala:111-116). The evidence ids include the identity item of every name written (ClaimRenderer.scala:531-535; ClaimRenderingSpec.scala:473).
4. Unsupported claims are removed or weakened (ClaimVerifier.scala:484-489). The spec line is a list of alternatives ("removed, weakened, or explicitly labeled"), so removed or weakened is enough. WEAKENED claims show only sentences that passed, with an uncertainty note naming the spec status.
5. Prompt injection tests pass (log above). Prompt 1.1.0 is pinned.
6. Core changes: `expectedStatus` treats EVIDENCE_EXISTS alone as UNSUPPORTED (RuntimeAgents.scala:820-829).
7. Module boundaries: there are no storage, spark, hadoop, entity-resolution or services imports in modules/rag, and no rag or other-module imports in core main or storage (Grep results).
8. No secrets: the only key-shaped strings are AWS documentation example keys inside negative tests (EmbeddingAdversarialSpec.scala:254; StoragePortsSpec.scala:46; StorageSupportSpec.scala:96).
9. Templates (verified by reading): there is no superlative or ordinal without stored backing. Ranks are "position N of the returned ... ranking". "Largest" appears only from the stored isLargest flag or the max metric. NO_DIRECT_TIE is rendered only from a complete, undirected edge read that returned no rows (GraphAgents.scala:429-442; NeptuneStatements.scala:155-157). Path hops are checked as sets and rendered in path order. There is no cross-window comparison except the stored TemporalDelta. Group values are rendered under the fact's own group.

E. Tests and what ShownTextSupport proves
- The round 5 rewrites match decision 16. The old "not VERIFIED/REMOVED for a misleading text" expectations became "the text is never shown, and the stored value is" (for example VerifierWordingAdversarialSpec.scala:183-197, :322-351; ClaimVerificationAdversarialSpec.scala:159-176).
- Wrong-subject and wrong-value cases still require UNSUPPORTED/CONTRADICTED and REMOVED (RenderedAnswerAdversarialSpec.scala:363-420, :449-551).
- The test at RuntimeInjectionSpec.scala:251-262 is no longer vacuous.
- What ShownTextSupport proves: the shown text is exactly the production renderer's output for the passed statements, in order, with no other source of text, plus the absence of the listed tokens and odd characters.
- What it does not prove: that the templates are true. Exact sentences are pinned only in ClaimRenderingSpec.scala:360-452, :469-471, :506. It also inherits the `.take(2000)` cut (B1).
- Persistence was checked on fakes only (RenderedAnswerAdversarialSpec.scala:600-636).

VERDICT: REJECT. One blocking item (B1) remains: a small rag fix plus a test change. HIGH-1, HIGH-2, MEDIUM-3 and LOW-4 are closed by the redesign as read. After B1 is fixed, a narrow re-review of AnswerComposer, ShownTextSupport and the new test is enough. The full `sbt check` should follow.

MANUAL ACTION REQUIRED:
- Human: judge the process item N10 (the `rm` of four untracked files).
- Human: decide whether persisting the draft, report or model text (N2) is scheduled or required.
- Human: approve or reject the benchmark suites.

BLOCKED-ON OWNER: rag-engineer (B1 fix), test-engineer (B1 test and mirror removal)
BLOCKED-ON EVIDENCE: AnswerComposer.scala:128 `text.take(2000)`; ShownTextSupport.scala:57 `c.text != exp.take(2000)`; AnswerSynthesis.scala:97-103 (up to 12 assertions per claim); ClaimRenderer.scala:184-193, :468-473 (sentences up to about 500 characters)
NEXT GATE: rag-engineer fixes B1 (`sbt rag/test`); test-engineer updates ShownTextSupport and adds the over-length test (`sbt crossModuleTests/test`); a fresh code-reviewer re-reviews the B1 delta; then documentation-engineer; then the one full `sbt check`.

Relevant files:
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/main/scala/scholarchain/rag/runtime/AnswerComposer.scala
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/main/scala/scholarchain/rag/runtime/ClaimRenderer.scala
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/main/scala/scholarchain/rag/runtime/ClaimVerifier.scala
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/main/scala/scholarchain/rag/runtime/AuditStage.scala
- /Users/roserobot456/Projects/scholar_chain/tests/adversarial/ShownTextSupport.scala
- /Users/roserobot456/Projects/scholar_chain/modules/core/src/main/scala/scholarchain/core/model/RuntimeAgents.scala
- /Users/roserobot456/Projects/scholar_chain/prompts/answer-synthesis/v1.1/instructions.txt

VERDICT LINE: REJECT
