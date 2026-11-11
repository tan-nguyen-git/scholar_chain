# Report 03: rag-engineer

Source: final SubagentHandback report of subagent run, verbatim, assembled by the orchestrator (2026-11-11). Model output, not a human statement. Reports in this run: 1 handback(s) from this run; the last is shown.

Timestamp (UTC): 2026-11-11T06:26:21.012Z

---

STATUS: COMPLETE
OWNER: rag-engineer
WORK ORDER: Phase 9 step c (S10 runtime reasoning). I built the ten runtime agents and stages, the deterministic local models behind core `LlmPort`, versioned prompts and schemas, and feature tests, all in `modules/rag/**` and `prompts/**`. The rag code imports only core: a grep of every rag import for storage, spark, hadoop, entity-resolution and services returned no match (exit 1). No sbt was running before any of my launches. I ran no full `sbt check` and never wrote `.claude/.last-test-run`.

FILES CREATED:
- /Users/roserobot456/Projects/scholar_chain/prompts/registry.json
- /Users/roserobot456/Projects/scholar_chain/prompts/query-planner/v1/instructions.txt, output-schema.json
- /Users/roserobot456/Projects/scholar_chain/prompts/answer-synthesis/v1/instructions.txt, output-schema.json
- Under /Users/roserobot456/Projects/scholar_chain/modules/rag/src/main/scala/scholarchain/rag/runtime/:
  - PromptTexts, PromptRegistry
  - RuntimeConfig (config, limits, clock, ports bundle, provenance helpers)
  - GraphFacts
  - QueryPlanner
  - ResearcherResolver
  - GraphGate
  - GraphAgents (CollaborationMetricsAgent, PathFinderAgent, CommunityAnalystAgent)
  - SemanticContextAgent, EvidenceBuilder, AnswerSynthesis
  - ClaimVerifier, AnswerComposer (also holds MeasureGlossary)
  - AuditStage, LocalModels, CollaborationWorkflow
  - Each file is `<Name>.scala`.
- Under /Users/roserobot456/Projects/scholar_chain/modules/rag/src/test/scala/scholarchain/rag/runtime/:
  - RuntimeFixtures (hand-written in-memory fakes of the core ports)
  - PromptRegistrySpec, QueryPlannerSpec, ResearcherResolverSpec, GraphAgentsSpec
  - SemanticContextAgentSpec (also holds RuntimeFixturesSemantic)
  - ClaimVerifierSpec, CollaborationWorkflowSpec
- Launch scripts: /Users/roserobot456/Projects/scholar_chain/target/phase9-logs/run-rag-compile.sh, run-rag-test.sh

FILES MODIFIED: none. Core, storage and the Phase 8 rag files are unchanged.

COMMANDS RUN:
- The sbt check `ps -axo pid,command | grep "[j]ava.*sbt"` before each launch: empty every time.
- `nohup bash target/phase9-logs/run-rag-compile.sh` (`sbt --batch rag/Test/compile`): EXIT=0, three unused-symbol warnings, which I then fixed.
- `nohup bash target/phase9-logs/run-rag-test.sh` (`sbt --batch "rag/test" "rag/scalafmtCheck" "rag/Test/scalafmtCheck"`), three times:
  - Run 1: EXIT=1, `Tests: succeeded 175, failed 3`. Two verifier tests failed on one defect: a failed non-existence check named an evidence ID missing from the bundle, which core's `VerificationReport.againstBundle` forbids. The third failure was a wrong expectation in my scan test. I fixed both.
  - Run 2: `Tests: succeeded 178, failed 0`, EXIT=0.
  - Run 3, after two doc-comment edits: EXIT=0.
- `shasum -a 256` on the four prompt files; grep, ls and git status for inspection.
- `rm -f /dev/null.x`: an unneeded command I typed by mistake. It names a path that does not exist and changed nothing.

TEST RESULTS (observed, /Users/roserobot456/Projects/scholar_chain/target/phase9-logs/rag.log, final run):
```
[info] Suites: completed 14, aborted 0
[info] Tests: succeeded 178, failed 0, canceled 0, ignored 0, pending 0
[info] All tests passed.
[success] Total time: 4 s, completed Nov 11, 2026, 12:25:17 AM
[info] scalafmt: Checking 2 Scala sources (/Users/roserobot456/Projects/scholar_chain/modules/rag)...
[success] Total time: 1 s, completed Nov 11, 2026, 12:25:18 AM
[success] Total time: 0 s, completed Nov 11, 2026, 12:25:18 AM
EXIT=0
```
- Test count: Phase 8 had 95 rag tests; this run had 178, so 83 are new.
- Formatting: run 2 checked 16 main and 8 test sources, and run 3 re-checked the 2 sources I edited after run 2. No run printed an "isn't formatted properly" line.

VALIDATION RESULTS:
- **Prompt versions.**
  - `query-planner` 1.0.0: promptHash sha256:4187ecd5…839b; schema `query-plan-draft` 1.0.0, sha256:054333d8…b8c9; untrusted field `question`; maxOutputTokens 1024; maxAttempts 2.
  - `answer-synthesis` 1.0.0: promptHash sha256:a2fc43b8…0bd; schema `answer-draft` 1.0.0, sha256:344e7d10…a6e6; untrusted fields `question`, `evidence`, `semanticContext`, `missingEvidence`; maxOutputTokens 4096; maxAttempts 3.
  - PromptRegistrySpec passed: each compiled text matches its file byte for byte, and each hash matches `PromptRegistry.Pinned` and registry.json.
  - Only these two stages call a model. Resolution, metrics, paths, communities, evidence assembly, verification and audit are deterministic code.
- **Schemas.** `PlanDraft` and `DraftAnswer`/`DraftClaim`/`ClaimAssertion` decode strictly: an unknown key, a missing key or an unknown enum value is refused. Because unknown keys are refused, a model cannot add a reasoning field, and a test confirms that rejection.
- **Allowed plan operations.** The planner may choose any of the 11 `QueryOperation` values. Graph reads go only through `GraphGate`, which sends a query only if it is on `GraphQueries.allowedFor` for one of the plan's operations. It also enforces a call budget (60), a deadline (20 s from the start of graph retrieval) and a per-call timeout (2 s; a slower result is discarded and reported as a gap).
  - Every planner term must appear in the question; name-count and metric-fit rules are checked too.
  - A Communities question that names a researcher adds BridgeResearchers automatically, because the bridge row is the only reviewed query that returns a researcher's community.
- **Identity behaviour (decision 6).** The resolver uses `ResearcherDirectoryPort` and `ResearcherResolution.decide`, with similarity floor 0.75 and lookup limit 10.
  - One candidate above the floor resolves the name. Two or more, or a truncated lookup, gives AMBIGUOUS. None gives NOT_FOUND.
  - Confidence is never used to choose, and is always shown as UNCALIBRATED. Tested: two "Alan Turing" namesakes with confidences 0.99 and 0.4 still abstain.
  - The name goes to the directory only as data; a test confirms it arrives verbatim.
- **Query templates used.** RANK_RESEARCHERS_BY_METRIC, BRIDGE_RANKING, COMMUNITY_SUMMARY_BY_ID, CROSS_COMMUNITY_EDGES_OF_COMMUNITY, COMMUNITY_MEMBERS, COMPONENT_OF_RESEARCHER, COMPONENT_SUMMARY_BY_WINDOW, TEMPORAL_METRIC_COMPARISON, COAUTHOR_EDGE_BETWEEN, SHORTEST_COAUTHOR_PATH (maxHops = min(plan depth, 6)), WORKS_SUPPORTING_COAUTHOR_EDGE. All are typed and parameterized.
  - A test confirms no user text reaches a graph parameter: parameter keys are limited to typed IDs, windows, maxHops and allowlisted metric or measure names.
- **No universal ranking formula.**
  - Breadth: DISTINCT_COAUTHOR_COUNT (C_r).
  - Strongest repeated collaboration: WEIGHTED_DEGREE.
  - Team size: MAXIMUM_COAUTHORS_ON_ONE_PAPER.
  - Bridges: the selected bridge measure, default PARTICIPATION_COEFFICIENT.
  - A named breadth question also returns WEIGHTED_DEGREE, so breadth and intensity appear side by side.
  - Every bridge fact carries direct degree, so degree is never read as bridge importance.
- **Verification rules (deterministic, against the bundle only).**
  - Every cited ID gets an EVIDENCE_EXISTS check.
  - An assertion may rely only on graph or identity evidence. Semantic items are never read as facts.
  - Checks per kind: identity, coauthor count, team size (largest team = max + 1), path hop (contradicted by NO_PATH or NO_DIRECT_TIE), community or component, bridge score, time window, generic number. Titles always fail because no WORK_METADATA evidence exists.
  - Every number written in a claim's text must be asserted, apart from years inside a stated window. Every researcher ID written must be an assertion subject or object.
  - A claim with no assertion cannot be VERIFIED.
  - Actions: VERIFIED is KEPT. PARTIALLY_SUPPORTED is WEAKENED to the statements that passed, or LABELLED if none can be restated. UNSUPPORTED is LABELLED `[UNSUPPORTED]`. CONTRADICTED (spec name CONFLICTING) is REMOVED from the answer and kept in the report.
  - Tested: the rule model's claims verify for 11 question types, verifying the same bundle twice gives the same report, and `againstBundle` returns no errors.
- **Abstention.**
  - ABSTAINED_IDENTITY: any name not resolved; no graph read happens, and every candidate is returned.
  - ABSTAINED_EVIDENCE: no graph evidence beyond identity (synthesis is not called), or no claim VERIFIED or PARTIALLY_SUPPORTED. Semantic context alone never answers.
  - REJECTED_PLAN: no allowlisted operation, including an injection question.
  - FAILED: a stage failed, including model output still malformed after the retry limit.
  - Every outcome is audited.
- **Audit.** A `QueryAudit` is written as JSON to `query-audit/v1/<queryId>.json` in the audit bucket through `ObjectStorePort`, put-if-absent. The bundle goes through `EvidenceBundleStore` (put-if-absent) and the session through `QuerySessionStore`. A test confirms the stored audit equals the one returned.
- **Deliberately unsupported claim.** Tested: a claim citing a non-existent evidence ID with "999 coauthors" is labelled `[UNSUPPORTED]` and counted in the audit, and the answer's uncertainty mentions it.
- **Injection tests passed** for the question, a quoted name, retrieved text, a model reasoning field, prose or a code fence around the JSON, and an unknown operation.
- **Benchmark and groundedness scores: none.** No fixed evaluation set exists yet; by decision 5 it belongs to test-engineer in step d. The in-module tests are feature tests, not an evaluation.

ASSUMPTIONS:
- The deterministic models are in rag main so services and the benchmark can run without cloud:
  - `LocalRuleModel`: keyword rules, not a language model; its quality says nothing about a real model.
  - `ScriptedLlmPort`, `ReplayLlmPort`, `RecordingLlmPort`.
  - Token counts from the local models are estimates (characters / 4).
- Core has no identity evidence type, so identity facts travel as METRIC items anchored on the researcher ID, with a `identity:` source version.
- Graph facts are canonical JSON in the evidence item's text, which lets a stored bundle be re-verified without the stores.
- Rows from the Phase 7 queries carry no run ID, so their provenance uses `config.graphSourceRunId`. Every graph row's sources are the configured snapshot-level `graphSources`.
- Semantic provenance is the provenance stored with the text object. Vector scores are mapped to [0, 1] as (s+1)/2 for cosine and 1/(1+d) for Euclidean.
- Prompt texts are compiled into the code. `prompts/` is the reviewed source, and PromptRegistrySpec enforces that the two agree.

RISKS:
- A named researcher's stored metric or bridge value is found by scanning a ranking of at most 1000 rows; researchers beyond that are reported as missing. A per-researcher runtime query would need domain-engineer.
- Path hops have no years, because the allowlisted queries do not return them (reported as a gap).
- The Phase 7 queries need a Neptune-backed delegate behind `LocalAnalyticsGraphStore`. Without one, DIRECT_COLLABORATION and SHORTEST_PATH are refused and reported as gaps.
- Qualitative or comparative wording ("most", "strongest") is only as checked as its assertions.
- The rule model takes names from double quotes or title-case runs.
- The timeout discards a late result but does not interrupt the synchronous port.

MANUAL ACTION REQUIRED: none. The orchestrator should expect the SubagentStop stale-marker block (rule 16.6). I cannot see its text before this report, so it is not recorded here.

BLOCKED-ON OWNER: none.

BLOCKED-ON EVIDENCE: none.

NEXT GATE: test-engineer step d (the 30+ question benchmark, cross-module and end-to-end tests over the storage fakes, deterministic and semantic retrieval evaluated separately). Then code-reviewer step e, then the one full `sbt check` in step g. Optional core follow-ups for domain-engineer: a per-researcher metric query, an identity EvidenceType, and an audit-record table port.
