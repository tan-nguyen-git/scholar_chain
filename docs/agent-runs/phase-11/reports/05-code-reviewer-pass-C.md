# Report 05: code-reviewer, PASS C (rag runtime and prompts)

Source: verbatim model output of the code-reviewer subagent, assembled by the orchestrator. Handback number 1 of 1. Work order first line: "You are review PASS C." (brief: `../briefs/03-code-reviewer-passes-A-F.md`). Received 2026-11-11 (UTC timestamp not recorded). The reviewer ran nothing; every finding is by reading. The orchestrator's spot-check of C1, C2 and C3 is in `../STATE.md`.

---

PASS C

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: Phase 11 step b (S13), brief docs/agent-runs/phase-11/briefs/03-code-reviewer-passes-A-F.md, COMMON TEXT plus the Pass C scope only: the modules/rag runtime and prompts/. I focused on items 1, 4 and 8 and graded D4.
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: none. I have no Bash, so every finding below comes from reading files. I ran no test, no sbt and no grep through a shell.
TEST RESULTS: none pasted in this work order. STATE.md records step a as "Tests: succeeded 688, failed 5", EXIT=1. I quote that and did not verify it.
VALIDATION RESULTS: none pasted.

FILES READ
- /Users/roserobot456/Projects/scholar_chain/docs/agent-runs/phase-11/briefs/03-code-reviewer-passes-A-F.md
- /Users/roserobot456/Projects/scholar_chain/docs/agent-runs/phase-11/STATE.md
- /Users/roserobot456/Projects/scholar_chain/docs/agent-runs/phase-11/prompt.md (section 3.2)
- rag runtime, read in full: QueryPlanner.scala, CollaborationWorkflow.scala, ClaimVerifier.scala, ClaimRenderer.scala, AnswerComposer.scala, AnswerSynthesis.scala, SemanticContextAgent.scala, ResearcherResolver.scala, EvidenceBuilder.scala, GraphGate.scala, PromptRegistry.scala
- rag runtime, read in part: GraphAgents.scala lines 100-360 plus a grep of every gap site; AuditStage.scala lines 300-530
- Prompts: prompts/registry.json, prompts/query-planner/v1/instructions.txt, prompts/answer-synthesis/v1.1/instructions.txt
- Context outside the scope: core StorageError.scala (lines 60-150), core GraphQueries.scala (lines 160-220 and 940-979), storage StorageSupport.scala (lines 170-201), services QueryService.scala (lines 340-410), tests/adversarial/S3VectorsThrottleAdversarialSpec.scala (lines 255-302), docs/runtime-agents.md (sections 7.6, 8 and 11)

ASSUMPTIONS
- Base commit is 5a6f4cc plus the uncommitted test files under tests/adversarial. No rag or prompts file is modified in that diff (STATE.md step a: "no production file touched").
- Owners follow docs/agents.md section 3: modules/rag/** and prompts/** belong to rag-engineer, modules/core/** to domain-engineer, modules/storage/** to storage-engineer.

RISKS (carried conditions, stated not hidden)
- er-researcher-v1 is untuned and unvalidated. Identity confidence is UNCALIBRATED. Every resolved identity, and every graph fact keyed by it, depends on that.
- Every runtime test uses fakes, local in-memory clients and the rule-based LocalRuleModel. Nothing ran against real AWS or a hosted model. A hosted model may produce drafts that LocalRuleModel never does, which matters for C3 and C5.

FINDINGS (all by reading; observed facts are quoted, inferences are labelled)

D4 (recorded already; graded here, scope confirmed). Grade: LOW on its own, MEDIUM together with D3 (inference). Owner: rag-engineer.
- Observed:
  - SemanticContextAgent.scala:174 builds `s"${index.wire}: vector query failed: ${e.render}"`.
  - core StorageError.scala:84 defines `render` as `s"[${kind.wire}] $resource: $detail"`.
  - storage StorageSupport.scala:182 builds every classified detail as `s"$operation failed with $cls" + code...`, so the SDK class name is always in the detail.
  - The gap reaches the client through AnswerComposer.scala:223, `evidence.gaps.map(g => s"Missing evidence: $g.")`, then `uncertainty` at line 245. QueryService.scala:371 and 400 return only ANSWERED answers, so an answer that is partly answered carries the gap.
- Inference: D3 lets an ARN or endpoint stand as `resource`, and `render` writes `resource` verbatim. Together, D3 and D4 can show an ARN (account ID) to the API client. Grade D4 MEDIUM if D3 is not fixed first.
- This is the same class as N8, which was "accepted for later" in Phase 9 (docs/runtime-agents.md:448).

C1 (sibling sites of D4, not in the D4 record). Severity: LOW, same class as D4 and N8. Owner: rag-engineer.
- Files and lines:
  - GraphGate.scala:84 `port.read(r).left.map(e => s"$name failed: ${e.render}")`
  - GraphGate.scala:85 `catch { case NonFatal(e) => Left(s"$name failed: ${e.getClass.getSimpleName}") }`
  - SemanticContextAgent.scala:160 `...could not be embedded (${e.render})`
- Observed: GraphAgents turns every gate Left into a gap (`case Left(e) => AgentOutput.gap(e)` at lines 225, 237, 257, 292, 328, 428, 493, 635, 648, 667, 708 and 744). EvidenceBuilder.scala:108 carries those gaps into `ev.gaps`, which AnswerComposer.scala:223 shows.
- Failing input: a question with two operations, for example COAUTHOR_BREADTH plus COMPONENTS for one named researcher. COMPONENT_OF_RESEARCHER is throttled by Neptune and the ranking read succeeds. The outcome is ANSWERED, and `uncertainty` contains "Missing evidence: COMPONENT_OF_RESEARCHER failed: [LIMIT_EXCEEDED] <resource>: read failed with <SdkExceptionClass> (...)".
- Impact: the internal SDK class name, and with D3 the resource ARN, reach the client.
- Test coverage, observed: the D4 test (S3VectorsThrottleAdversarialSpec:294) covers only the vector path.
- Required fix: one fix for D4 that replaces adapter error text with a fixed, code-written gap phrase at all three sites (GraphGate:84-85 and SemanticContextAgent:160 and :174). Keep the detail in the audit only. test-engineer should add a graph-store-failure variant of the :294 test.

C2 (context-budget omission not reported to the user or the audit). Severity: MEDIUM. Owner: rag-engineer.
- Files and lines:
  - AnswerSynthesis.scala:139-140, whose doc says "the evidence is cut to the context budget (`maxEvidenceDataChars`), graph facts first, and every omission is reported"
  - AnswerSynthesis.scala:172-176 (the omission happens), 199-200 (it is told to the model only) and 243 (`SynthesisOutcome(..., omitted, ...)`)
- Observed: `omittedEvidence` is never read anywhere in modules/. My Grep for `omittedEvidence` found only its declaration at AnswerSynthesis.scala:129. CollaborationWorkflow.scala:309-319 uses `syn.call`, `syn.draft` and `syn.failure` only. AuditInput (CollaborationWorkflow.scala:160-176) has no omitted-evidence field.
- Failing input: a bundle whose graph-fact JSON exceeds 60000 chars (the default at RuntimeConfig.scala:112), for example COMMUNITIES with large member lists plus a bridge ranking. Some graph facts are never shown to the model. The answer's uncertainty and the audit do not say that evidence was cut.
- Impact: unreported uncertainty. The answer may omit the facts that answer the question, and the user and auditor cannot see why. The doc claim is not supported by the code.
- Required fix: carry `omittedEvidence` into `ev.gaps` or the composer's uncertainty and into the audit. Add a feature test in modules/rag.

C3 (ANSWERED with no substantive claim). Severity: MEDIUM. Owner: rag-engineer.
- Files and lines: CollaborationWorkflow.scala:358-359 `val supported = vo.reviews.exists(_.shown)` then `if (supported) finish(QueryOutcome.Answered, None)`. Compare EvidencePackage.substantiveGraphIds (EvidenceBuilder.scala:26-27), which excludes identity before synthesis only.
- Observed: ClaimVerifier.scala:228-245 passes a RESEARCHER_IDENTITY statement, and ClaimRenderer.scala:511-521 renders it as "X is resolved to researcher <id> ...". TIME_WINDOW (ClaimVerifier.scala:367-380, ClaimRenderer.scala:607-616) renders "The cited ... evidence holds for window X". NUMERIC_VALUE on identity keys (`nameSimilarity`, `candidateCount`, ClaimRenderer.scala:474-479) also renders. None of these states a collaboration fact.
- Failing input: "How many distinct coauthors does Ada Lovelace have?" The model drafts claim 1 as an identity-only statement and claim 2 with a wrong DISTINCT_COAUTHOR_COUNT (CONTRADICTED, removed). Result: outcome ANSWERED, one shown claim that only restates the identity.
- Impact: the API reports ANSWERED for a response that answers nothing. This is the identity-alone analogue of human decision 11 (EVIDENCE_EXISTS alone is no support). docs/runtime-agents.md section 8 ("ANSWERED: At least one claim is shown") describes the code accurately, so this is a design gap, not a doc mismatch.
- Not verified by reading: whether any test pins this case. LocalRuleModel always writes one claim per fact, so local tests are unlikely to hit it (inference).
- Required fix: require at least one shown claim with a statement on a substantive (non-identity) fact for ANSWERED. Otherwise return ABSTAINED_EVIDENCE.

C4 (planner years not anchored to the question). Severity: LOW. Owner: rag-engineer.
- Files and lines: QueryPlanner.scala:188-240 (`contentErrors` checks names and terms with `copied(...)`, but `yearFrom` and `yearTo` only for order and the 1900-2100 range). prompts/query-planner/v1/instructions.txt:9 says "Years are four-digit numbers written in the question."
- Failing input: "Who has the most coauthors?" The model returns yearFrom=1990 and yearTo=1990. The window becomes yearly-1990 (lines 242-253) instead of the default window, and the answer is for a year the user never wrote.
- Impact, partly mitigated (observed): the summary names the window (AnswerComposer.scala:188), so this is wrong scope, not a hidden one.
- Required fix: add a contentErrors rule that each stated year occurs as a four-digit token in the question.

C5 (copy check is a substring test, not a term test). Severity: LOW. Owner: rag-engineer.
- Files and lines: QueryPlanner.scala:190-197 `q.contains(normalize(v))`. The class doc at lines 133-135 claims "a model cannot introduce a name ... the user did not write".
- Failing input: the question "Shortest path between Marta Kowalski and Jo Smithers?" with a model draft of researcherNames ["Marta Kowalski", "Jo Smith"]. "jo smith" is a substring of "jo smithers", so the check passes. If exactly one directory candidate named "Jo Smith" clears the floor, the path is computed for a different person.
- Mitigation, observed: the rendered text shows the resolved display name from identity evidence (ClaimRenderer.scala:258-261).
- Impact: a wrong-identity answer when the model misbehaves. The control is weaker than documented.
- Required fix: match on token boundaries, for example normalized whole-word sequences.

C6 (information, contract scope). Severity: LOW. Owner: domain-engineer (contract), rag-engineer (doc).
- Observed: core GraphQueries.scala:949-963, TemporalComparisonRow, has no graphPolicyVersion field. GraphAgents.scala:326-360 (temporal) therefore applies no `ofPolicy` filter.
- Impact: the F5 policy guarantee and `observedGraphPolicyVersions` (CollaborationWorkflow.scala:88-93, "policy-carrying" rows) do not cover temporal deltas. A delta derived under another graph policy would be shown as current.
- Required fix: add the policy to the row contract, or state the limit in docs/runtime-agents.md section 11.

Confirmed known items, not re-reported:
- docs/runtime-agents.md:436 records "Prompt 1.1.0 is stale" (N6). Observed: prompts/answer-synthesis/v1.1/instructions.txt:3 still says claims "are labelled or removed", while ClaimVerifier.scala:178 says "no claim is LABELLED any more". This is consistent with that known item.

VERIFIED-NO-FINDING (by reading)
- Model text is never shown. AnswerComposer builds claim text only from `r.shownText` (line 142), which comes from ClaimRenderer templates over fact values (ClaimRenderer.scala:248-631). Names come from identity evidence only and pass through `displayable` (lines 36-45). Hash and ordinal agreement is enforced (AnswerComposer:143-152, CollaborationWorkflow:337-351).
- Semantic context never supports a fact. ClaimVerifier.scala:553-566 fails non-graph items. SemanticContextAgent checks metadata, template, policy, pointer allowlist (F3, lines 242-246), content hash and provenance before reading or using text. Semantic-only bundles abstain (CollaborationWorkflow:300-307).
- The planner draft is strict. `@allowUnknownKeys(false)` is set, enums are closed, and terms are bounded with control characters refused (QueryPlanner.scala:33-98). Graph reads go only through the GraphGate allowlist, call budget, deadline and timeout (GraphGate.scala:72-100). No question text becomes query text.
- Identity abstention: AMBIGUOUS or NOT_FOUND stops before any graph read (CollaborationWorkflow:252-262). Resolution delegates to core `ResearcherResolution.decide`, and no threshold picks among candidates (ResearcherResolver.scala:24-37, 72-85).
- Verifier subject binding: the renderer names the fact's own researcher or group, so a value cannot be shown under another subject. Kind and field acceptance in the verifier and the renderer agree for every case I traced: COAUTHOR_COUNT, TEAM_SIZE with largestTeamSize, PATH_HOP on Path, DirectTie and PathHop facts, COMMUNITY membership and field, BRIDGE_SCORE, TIME_WINDOW and NUMERIC_VALUE.
- Evidence IDs are unique per graph fact because the ordinal goes into the hash (EvidenceBuilder.scala:68; StableIds.scala:534-541), so the bundle and the `facts` map cannot diverge.
- The prompt registry and the pinned hashes agree across registry.json:11-15, 25-29, 41 and PromptRegistry.scala:40-60. The untrusted-field lists agree.
- The audit writes the bundle first, then the index, then the record. The index is written only after a persisted bundle, and a failure marks the audit incomplete (AuditStage.scala:310-423). Services fail closed on an incomplete audit (QueryService.scala:354-368).
- Ownership: Pass C found no changed file under modules/rag or prompts in the current diff (STATE.md step a).

NOT VERIFIABLE BY READING
- Whether the 5 failing tests fail for the stated reasons. That is Pass E's scope. I read only S3VectorsThrottleAdversarialSpec:281-301.
- Whether any existing test pins the C3 identity-only ANSWERED case, the C2 budget omission or the C1 graph-gap leak. I did not search every test.
- Whether real Neptune or S3 Vectors SDK exceptions match the classes assumed in C1 and D4. Nothing ran against AWS.
- Hosted-model behaviour for C3, C4 and C5. Only LocalRuleModel exists.
- GraphAgents.scala lines 1-99 and 360-760, and AuditStage.scala lines 1-299, beyond their gap sites. I did not read them line by line.

VERDICT: REQUEST_CHANGES. The required changes are limited to:
1. C1 together with D4, as one fix across all three gap sites.
2. C2.
3. C3.
C4, C5 and C6 are LOW and may be scheduled under human decision 7. There are no CRITICAL or MAJOR findings.

MANUAL ACTION REQUIRED: the human decides whether C3 changes the ANSWERED definition, because docs/runtime-agents.md section 8 documents the current rule.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Step d. The orchestrator routes C1, C2 and C3 (and D4) to rag-engineer, C6 to domain-engineer, and a C1 graph-path test to test-engineer. After the repairs, a fresh code-reviewer reads the diff. Then one full `sbt check` runs, by the last owner (docs/agents.md 16.1).
