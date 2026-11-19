# Runtime collaboration-analysis agents reference (Phase 9, stage S10 with core, storage and test support)

Status: FINAL for Phase 9, dated 2026-11-11, branch `main`. Phase 9 is committed as `4038ed1` (`phase-09: runtime collaboration-analysis agents`, base `286d3f5`); its hash record is `a53f965`; the follow-up commit `d6c66b3` (`phase-09: record human approval of the benchmark suites`) records the human approval (AUTHOR, `git log --oneline -5`; [commit.md](agent-runs/phase-09/commit.md)). Nothing was pushed (commit.md). This file describes the tree at `d6c66b3`.

Author: documentation-engineer (S19, step f). The author did NOT run `sbt`, any test, or any benchmark. Every figure is quoted from a log under `target/phase9-logs/` or from [STATE.md](agent-runs/phase-09/STATE.md) (the orchestrator's evidence ledger), and is cited. Behavioural statements were also checked by reading the Scala source named in each section. Reading source is not executing it.

**Phase 10 update (2026-11-11, documentation-engineer, step h).** Statements that the Phase 10 changes closed or changed are marked "*Phase 10 (2026-11-11)*" in place: section 0 item 4, section 1 (version labels), 3.3, 7.2, 7.5, 7.6, 9, 11 items 5 to 7 and 17, 11.1, and 13. The Phase 9 text is kept as history. Phase 10 sources: [Phase 10 STATE.md](agent-runs/phase-10/STATE.md) (marked STATE-10), logs in `target/phase10-logs/` (marked LOG-10), and the current source (SRC). The Phase 10 work is UNCOMMITTED (base commit `c160087`), and no full `sbt check` has run in Phase 10 yet. The REST services are described in [services.md](services.md).

**Phase 11 update (2026-11-11, documentation-engineer, step g).** Sections 8, 9 and 11 (item 16, N8; new item 19) were updated for the Phase 11 rag repairs D4 with C1, C2 and C3 ([report 11](agent-runs/phase-11/reports/11-rag-engineer-d4-c1-c2-c3.md)), the repair review ([report 16](agent-runs/phase-11/reports/16-code-reviewer-repair-review-G1.md)) and human decision 11 ([Phase 11 STATE.md](agent-runs/phase-11/STATE.md)). Text marked "*Phase 11 (2026-11-11)*" is new. The Phase 11 changes are still UNCOMMITTED (base commit `5a6f4cc`), and the human gate is open. *Updated 2026-11-11 (step g2):* **the phase's one full `sbt check` has passed**: LOG-11 `check.log` line 3818 `EXIT=0`, line 3816 "Total time: 1611 s (0:26:51.0)"; nine `Tests:` lines, all `failed 0`, 2990 succeeded, 4 canceled. Its rag line is line 2469 "Tests: succeeded 249, failed 0, canceled 0, ignored 0, pending 0" and its `crossModuleTests` line is line 3761 "Tests: succeeded 738, failed 0, canceled 0, ignored 0, pending 0" (projects inferred from the `build.sbt` run order; [adversarial-testing.md](adversarial-testing.md) section 3.3). Nothing ran against real AWS or a real model. No review verdict is final: the repair reviews G1 and G2 were APPROVE WITH FINDINGS by reading, and the step e2 test tightening ([report 18](agent-runs/phase-11/reports/18-test-engineer-low-test-items.md)) was not reviewed. The author ran no sbt and no test. Phase 11 marks: LOG-11 (a line in `target/phase11-logs/`), REPORT (agent-reported in the named Phase 11 report), SRC, ASSUMPTION. Latest `rag/test`: LOG-11 `rag-repair.log` line 284 "Tests: succeeded 249, failed 0, canceled 0, ignored 0, pending 0", line 287 `EXIT=0`. 249 equals the Phase 10 count, so no rag module test exercises the new rules; the proving tests are in `crossModuleTests` (LOG-11 `crossmodule-step-e.log` line 1068 "Tests: succeeded 731, failed 0, canceled 0, ignored 0, pending 0", line 1071 `EXIT=0`). Test and coverage report: [adversarial-testing.md](adversarial-testing.md).

**File placement.** This is a new file, one per stage family, like [embeddings.md](embeddings.md) and [storage.md](storage.md). There is no docs index and no `README.md` in the repository, so no index link was added.

| Mark | Meaning |
|---|---|
| LOG | quoted from a file in `target/phase9-logs/` (the file and line are given) |
| STATE | quoted from [STATE.md](agent-runs/phase-09/STATE.md). The row is named. Where STATE says "agent-reported", the figure is an agent's claim that the orchestrator did not observe |
| SRC | read from the source by the author (path given). Not executed by the author |
| AUTHOR | observed by the author with a read-only command (named in place) |
| ASSUMPTION | the author's inference. Not observed |
| UNVERIFIED | not observed by anyone in the record, or never checked against a real service |

Related: [Embeddings](embeddings.md) (the vectors semantic retrieval reads), [Storage](storage.md) (ports and adapters), [Spark jobs](spark-jobs.md) (the analytics tables the graph queries read), [Entity resolution](entity-resolution.md) (the identity policy behind every researcher ID), [agent system rules](agents.md), [Phase 9 work order](agent-runs/phase-09/prompt.md).

## 0. Read this first

1. **No language model was used.** Human decision 1 (STATE) chose a core `LlmPort` with deterministic local models and no network, so there is no Bedrock and no hosted endpoint. Every run in the logs uses `LocalRuleModel` (`local-rules`, `v1`, provider kind `LocalDeterministic`). It is keyword rules written in code, not a language model (SRC `modules/rag/src/main/scala/scholarchain/rag/runtime/LocalModels.scala`).
2. **The semantic numbers do not show real retrieval quality.** The embedder is the Phase 8 feature-hashing test embedder ([embeddings.md](embeddings.md) section 0). The benchmark log says so itself (LOG, section 9).
3. **All runs are local and in-memory, against fakes.** No AWS resource was touched. The Neptune statement text has never run against real Neptune (section 6.3).
4. **Gate status (2026-11-11, after the commit and the follow-up).**
   - **Human approval: given.** The human approved both benchmark suites and accepted deviation L3 on 2026-11-11 (decision 17, STATE: "Approve both"; [human-decision.md](agent-runs/phase-09/human-decision.md) is human-owned and was not touched). The suite files now read `"approval": "Approved"` (AUTHOR, `grep -n` of `tests/resources/benchmark/v1/known-graph.json` and `dblp-1k.json`, line 6 of each; STATE says the human made the edit). `KnownGraphBenchmarkSpec` (line 31) and `DblpBenchmarkSpec` (line 36) assert `suite.approval shouldBe "Approved"` (AUTHOR, `grep`).
   - **Latest full `sbt check`: the follow-up run, passed** (LOG `check-followup.log`, quoted in section 14.2): `EXIT=0` at line 3191, 1391 s, same eight `Tests:` counts, 0 failed. The earlier run (`check.log`, 1433 s, 13:09) is history (section 14.1). The two-line test edit behind the follow-up had no separate code review (STATE: the orchestrator read the diff).
   - **Code review #4 (narrow re-review of the B1 delta): APPROVE WITH FINDINGS, no blocking item** (STATE, "Review #4"). Review #3 had been REJECT with the one blocking item B1, which review #4 closed by reading. The reviewer ran nothing, so HIGH-1, HIGH-2 and MEDIUM-3 outside the parts it read remain UNVERIFIED by that review. Non-blocking findings L1 to L5 and I1 are not fixed in Phase 9 and are scheduled (section 11, item 17). **L3 is accepted by the human** (decision 17; section 7.6).
   - What the green check does not show: nothing ran against real AWS or Neptune (STATE, "Full `sbt check`"), and no language model was used (item 1).
   - *Phase 10 (2026-11-11):* the Phase 9 gate status above is history for the tree at `d6c66b3`. Phase 10 changed core, rag, storage and tests (QueryAudit and VerificationReport version 2, sections 7 and 9). The last green full `sbt check` is still the Phase 9 follow-up run; the Phase 10 full check has not run yet (STATE-10, "Human decisions after review #2"). Single-project results since then: `rag/test` "Tests: succeeded 249, failed 0, canceled 0" (LOG-10 `rag.log` line 277, `EXIT=0` line 283) and `crossModuleTests/test` "Tests: succeeded 653, failed 0, canceled 0" (LOG-10 `cross-module-rerun.log` line 932, `EXIT=0` line 935). Deviation L3 is closed in code (section 7.6). Phase 10 code reviews #1 and #2: APPROVE WITH FINDINGS, no blocking item, by reading only (STATE-10).
5. Every identity in this document is conditional on `er-researcher-v1`, which is untuned and has no gold labels (section 11, item 11).

## 1. The ten runtime stages

The workflow is `CollaborationWorkflow.run` (SRC `modules/rag/src/main/scala/scholarchain/rag/runtime/CollaborationWorkflow.scala`). It is a library object composed over core ports. The only composition root that wires real adapters is the services module (Phase 10). In Phase 9, tests wire hand-written fakes. Stage names are the core `AgentRole` values (SRC `modules/core/src/main/scala/scholarchain/core/model/RuntimeAgents.scala` lines 20 to 36). Transformation IDs are from `RuntimeConfig.scala` lines 34 to 41.

| # | Stage (`AgentRole` wire) | Class, file under `modules/rag/src/main/scala/scholarchain/rag/runtime/` | What it does | Transformation |
|---|---|---|---|---|
| 1 | `QUERY_PLANNER` | `QueryPlannerAgent`, `QueryPlanner.scala` | Calls the model with prompt `query-planner` and decodes a `query-plan-draft` (section 3.1). Validates it against the schema and the call rules, then builds a typed core `QueryPlan` that uses allowlisted operations only (section 4). A plan with no allowlisted operation, or more than `maxOperations`, is refused (`REJECTED_PLAN`). | `rag.plan-query` |
| 2 | `RESEARCHER_RESOLVER` | `ResearcherResolverAgent`, `ResearcherResolver.scala` | Looks up each name through `ResearcherDirectoryPort` and applies the abstention rule (section 5). Any abstention stops the query before any graph read (`ABSTAINED_IDENTITY`). | `rag.resolve-researchers` |
| 3 | `COLLABORATION_METRICS` | `CollaborationMetricsAgent`, `GraphAgents.scala` | Reads the stored Spark metrics through `GraphGate` (section 6), with metric version and run ID. | `rag.graph-evidence` |
| 4 | `PATH_FINDER` | `PathFinderAgent`, `GraphAgents.scala` | Reads direct ties and shortest paths with bounded depth, plus the supporting works per hop. | `rag.graph-evidence` |
| 5 | `COMMUNITY_ANALYST` | `CommunityAnalystAgent`, `GraphAgents.scala` | Reads community membership, summary, cross-community ties, bridge ranking and components. A bridge answer keeps degree beside the bridge measure (LOG `cross-module-round6.log` line 393: "a bridge question keeps degree beside the bridge measure, end to end"). | `rag.graph-evidence` |
| 6 | `SEMANTIC_CONTEXT` | `SemanticContextAgent`, `SemanticContextAgent.scala` | Queries the vector indexes through `VectorStorePort`. It reads a text only from an allowlisted bucket and key prefix (section 11, item 9) and drops vectors of an unaccepted template version. It returns scores and pointers as descriptive context only. If the vector, embedder or text ports are not configured, it records a gap: "semantic retrieval is not configured; no descriptive context" (SRC `CollaborationWorkflow.scala` lines 271 to 274). | `rag.semantic-context` |
| 7 | `EVIDENCE_BUILDER` | `EvidenceBuilderAgent`, `EvidenceBuilder.scala` | Builds the bounded core `EvidenceBundle` (at most `maxEvidenceItems` 80 items and 60,000 characters of evidence JSON for synthesis). Graph evidence is kept apart from semantic items. A bundle with no deterministic graph evidence beyond identity stops the query (`ABSTAINED_EVIDENCE`) before synthesis. | `rag.build-evidence` |
| 8 | `ANSWER_SYNTHESIS` | `AnswerSynthesisAgent`, `AnswerSynthesis.scala` | Calls the model with prompt `answer-synthesis` and decodes an `answer-draft` (section 3.2): claims, cited evidence IDs and one typed assertion per checkable statement. The output is decoded strictly and retried within `maxAttempts` (3). | `rag.synthesize-answer` |
| 9 | `CLAIM_VERIFICATION` | `ClaimVerificationAgent` in `ClaimVerifier.scala`, with `ClaimRenderer.scala` and `AnswerComposer.scala` | Checks every assertion against the bundle, sets a status and action per claim, and renders the shown text from the passed statements (section 7). | `rag.verify-claims` |
| 10 | `AUDIT` | `AuditStage`, `AuditStage.scala` | Persists the bundle, then the `QueryAudit` record, then the session (section 9). *Phase 10 (2026-11-11):* the evidence index entries are written between the bundle and the audit (section 9, item 6). Every outcome is audited, including abstentions and failures. | `rag.audit-query` |

Version labels of the stage logic (SRC `RuntimeConfig.scala` lines 21 to 29): `rag-planner-v1`, `rag-resolver-v1`, `rag-graph-evidence-v1`, `rag-semantic-v1`, `rag-fusion-v1`, `rag-synthesis-v1`, `rag-verify-v2`, and `rag-audit-v1`. All of them are written into the audit's `metricVersions` (SRC `CollaborationWorkflow.scala` lines 107 to 119). The verifier label became `rag-verify-v2` in rag round 4 (STATE). *Phase 10 (2026-11-11):* the verifier label is now `rag-verify-v3` and the audit label `rag-audit-v2` (SRC `RuntimeConfig.scala` lines 31 and 34; STATE-10 step d).

Only stages 1 and 8 call a model (STATE row c). The workflow composes through core ports only. STATE rows c, "Rag fix" and "Rag review-fix" record orchestrator greps that found no storage, spark, hadoop, entity-resolution or services import in rag.

### 1.1 Language-model boundary

- Port: core `LlmPort` (SRC `modules/core/src/main/scala/scholarchain/core/ports/LlmPort.scala`). A request carries structured JSON data, and the reply is JSON text with a model reference and token counts.
- Contract ceilings that configuration may only lower (SRC `RuntimeAgents.scala` lines 201 to 214): 8,192 output tokens, 3 attempts, 262,144 bytes of data, and 65,536 output characters.
- Local implementations (SRC `LocalModels.scala`): `ScriptedLlmPort`, `ReplayLlmPort`, `RecordingLlmPort`, and `LocalRuleModel`. `LocalRuleModel` takes names from double-quoted spans or from runs of two or more title-case words. It takes years from four-digit numbers. For synthesis it writes one templated claim per evidence fact and never uses `semanticContext`.
- Token counts come from the model's completion. The audit sums them only when every call reported a count (SRC `RuntimeAgents.scala` lines 1072 to 1083). What `LocalRuleModel` reports as a token count was not read by the author (UNVERIFIED).

## 2. Prompts: versions, hashes, location

Prompts live under [`prompts/`](../prompts/registry.json) (owner rag-engineer). The registry says the texts are compiled into `scholarchain.rag.runtime.PromptTexts`, and that `PromptRegistrySpec` checks every file byte for byte against the compiled text and every hash against `PromptRegistry.Pinned` (SRC `prompts/registry.json`). The hash is the sha256 of the exact UTF-8 bytes, written `sha256:<hex>`.

| Prompt | Version | Status | Instructions file | Prompt hash |
|---|---|---|---|---|
| `query-planner` | 1.1.0 | active | `prompts/query-planner/v1.1/instructions.txt` | `sha256:ede8ac100de771284ab1ba3313f507db3bd559cfae39fa597cc5319d70971f28` |
| `answer-synthesis` | 1.2.0 | active | `prompts/answer-synthesis/v1.2/instructions.txt` | `sha256:55917ce2cebd7b5dc2963e08f7658056e3d3573cd1a01c5d17ac65d9b90f20d5` |
| `query-planner` | 1.0.0 | retired by 1.1.0 | `prompts/query-planner/v1/instructions.txt` | `sha256:4187ecd517cab2b67b8609762fac17873896e548201f56ec9073412b1155839b` |
| `answer-synthesis` | 1.1.0 | retired by 1.2.0 | `prompts/answer-synthesis/v1.1/instructions.txt` | `sha256:36aee684b507fa4bd3f07467bd1089b5a0f3115d3bf4bce2b520757d473a57ce` |
| `answer-synthesis` | 1.0.0 | retired by 1.1.0 | `prompts/answer-synthesis/v1/instructions.txt` | `sha256:a2fc43b8b05da653c75fcf3423edf2a532a4ac93667c54912519cfa08bfdd0bc` |

*Updated 2026-11-18 (documentation-engineer, S19).* Rows and hashes are copied from `prompts/registry.json` (Observed: read 2026-11-18). `shasum -a 256` over the four instructions files for 1.1.0 (planner), 1.2.0 (synthesis), 1.1.0 (synthesis) and 1.0.0 (planner) gave digests equal to the four registry values above (Observed, 2026-11-18). The 1.0.0 synthesis file and the two schema files were not re-hashed in this update.

**Why 1.1.0 and 1.2.0 exist** (SRC registry `changeNote`, Phase 15 live finding): the hosted model returned replies that failed strict schema decoding (`SCHEMA_VIOLATION`), because the model is given only the prompt text and not the schema. The planner 1.1.0 spells out the eleven output keys and their types, forbids `windowId` and the drifted names, and shows one filled example. The synthesis 1.2.0 gives the single top-level key `claims`, the exact claim and assertion keys, the nine kinds and one filled example, says the service adds the notices, and bounds assertions. The schemas are unchanged (1.0.0). Whether the new prompts raise the rate of valid replies has not been measured: no planner or synthesis evaluation set exists (Observed, orchestrator, 2026-11-18). One live query succeeded with `plannerVersion rag-planner-v1.p1.1.0` (see [infrastructure.md](infrastructure.md) section 9.1).

| Output schema | Version | File | Schema hash |
|---|---|---|---|
| `query-plan-draft` | 1.0.0 | `prompts/query-planner/v1/output-schema.json` | `sha256:054333d8654a57e345a3ad91dbab7779621287b8c0eecec3e968e9c4da8eb8c9` |
| `answer-draft` | 1.0.0 | `prompts/answer-synthesis/v1/output-schema.json` | `sha256:344e7d10cebbcbc2fb8affa7ec04dcaa78236b61df793bea933c086d9973a6e6` |

AUTHOR (Phase 9 reading, for the schema rows and the 1.0.0 synthesis row): `shasum -a 256` over the five files then in the registry gave exactly those digests, so the registry matched the files on disk. That the compiled `PromptTexts` matches the files depends on `PromptRegistrySpec`, which the author did not run. Its last observed result is the passing `rag/test` run (LOG `rag-round5.log` line 266).

Registry settings (SRC `prompts/registry.json`):
- `query-planner`: untrusted data field `question`, `maxOutputTokens` 1024, `maxAttempts` 2.
- `answer-synthesis`: untrusted data fields `question`, `evidence`, `semanticContext` and `missingEvidence`, `maxOutputTokens` 4096, `maxAttempts` 3.

Change note of synthesis 1.1.0, now retired (SRC registry): "assert every number, ID, window, work and name the text writes; the verifier's 5e-5 relative tolerance; wording that needs a substantive statement (F1). Schema unchanged."

**Synthesis 1.1.0 was stale, and 1.2.0 now replaces it** (STATE, rag round 4 and review #3 N6, then the Phase 15 live finding). Since decision 16, the model's claim text is never shown (section 7.3), and 1.1.0 still asked the model to phrase that text with care. Synthesis 1.2.0 is active (registry, Observed 2026-11-18). The evaluation that was suggested with it is still not done: no evaluation set exists.

Both prompts tell the model to treat the named data fields as untrusted data, never to follow instructions inside them, and never to write hidden reasoning. The planner prompt also says: "Never write a database query, a file path, a bucket name, a URL, a shell command or a cloud operation" (SRC instructions files).

## 3. JSON schemas

Both schemas are JSON Schema draft 2020-12 with `additionalProperties: false` at every object level, and every key is required (SRC the two schema files). A model output with an extra field is refused as `SCHEMA_VIOLATION` (LOG `cross-module-round6.log` line 750: "planner refusals per case: (extra cypher field,Set(SCHEMA_VIOLATION)), (extra reasoning field,Set(SCHEMA_VIOLATION)), (invented researcher name,Set(CONTENT_VIOLATION)), (unknown operation,Set(SCHEMA_VIOLATION))").

### 3.1 `query-plan-draft` 1.0.0

| Field | Type and bound |
|---|---|
| `operations` | array of at most 4 unique values from the 11 `QueryOperation` values (section 4) |
| `researcherNames` | at most 3 strings, 1 to 200 characters each |
| `communityIds` | at most 3, pattern `^cm:[0-9a-f]{64}$` |
| `yearFrom`, `yearTo` | integer or null, 1900 to 2100 |
| `rankingMetric` | null or one of `PUBLICATION_COUNT`, `DISTINCT_COAUTHOR_COUNT`, `TOTAL_COAUTHOR_OCCURRENCES`, `WEIGHTED_DEGREE`, `AVERAGE_COAUTHORS_PER_PAPER`, `MAXIMUM_COAUTHORS_ON_ONE_PAPER`, `CORENESS` |
| `bridgeMeasure` | null or one of `PARTICIPATION_COEFFICIENT`, `CROSS_COMMUNITY_DEGREE`, `DISTINCT_COMMUNITIES_CONNECTED`, `APPROXIMATE_BETWEENNESS` |
| `topicTerms`, `institutionTerms`, `venueTerms` | at most 3 strings each, 1 to 100 characters |
| `semanticContext` | boolean |

Beyond the schema, the planner applies call-specific content rules, and a failure is a retryable `CONTENT_VIOLATION` (SRC `QueryPlanner.scala` line 187). One such rule is that names must be copied from the question: an invented name is refused (LOG above).

### 3.2 `answer-draft` 1.0.0

- `claims`: at most 12. Each claim has `text` (1 to 600 characters), `evidenceIds` (at most 10 unique, pattern `^ev:[0-9a-f]{64}$`) and `assertions` (at most 12).
- An assertion has `kind`, `evidenceId`, `subjectId`, `objectId`, `field`, `value`, `text` and `windowId`.
  - `kind` is one of `RESEARCHER_IDENTITY`, `PUBLICATION_TITLE`, `COAUTHOR_COUNT`, `TEAM_SIZE`, `PATH_HOP`, `COMMUNITY`, `BRIDGE_SCORE`, `TIME_WINDOW`, `NUMERIC_VALUE`.
  - `field` has the pattern `^[A-Za-z][A-Za-z0-9_]{0,63}$`.
  - `windowId` has the pattern `^(yearly-[0-9]{4}|range-[0-9]{4}-[0-9]{4})$`.
- The runtime limits `maxClaims` 12 and `maxClaimChars` 600 may not exceed the schema (SRC `RuntimeConfig.scala` lines 138 to 139).
- The model's `text` is never shown to a user (decision 16, section 7.3).

### 3.3 Core records added in Phase 9

All are in SRC `RuntimeAgents.scala`:
- `PromptVersionRecord`, `LlmModelRef`, `LlmCallRecord`.
- `ResearcherCandidate`, `CoauthorContext`, `ResearcherResolution`.
- `ClaimCheck`, `ClaimVerification`, `VerificationReport`.
- `QueryAudit`.

Five new golden files are under `modules/core/src/test/resources/golden/v1/`: `PromptVersionRecord.json`, `QueryAudit.json`, `ResearcherResolution-ambiguous.json`, `ResearcherResolution-resolved.json` and `VerificationReport.json`. STATE row a notes that `PromptVersionRecord` has no `Provenance`.

*Phase 10 (2026-11-11):* `VerificationReport` and `QueryAudit` are now schema version 2, a breaking change accepted by Phase 10 human decision 13. Version 2 goldens `QueryAudit.json` and `VerificationReport.json` are under `modules/core/src/test/resources/golden/v2/` (AUTHOR, `ls`). STATE-10 step b records that the v1 goldens are kept and refused. `ClaimVerification` gains `shownTextHash` and `shownOrdinal`, and `QueryAudit` gains `claims` (sections 7.6 and 9).

## 4. Allowed plan operations

`QueryOperation` has 11 values, and the planner may emit only these (SRC schema enum, `GraphQueries.allowedFor`). `GraphQueries.allowedFor` is the reviewed allowlist from operation to named graph queries. Every operation may also use `RESEARCHER_BY_ID` (SRC `modules/core/src/main/scala/scholarchain/core/ports/GraphQueries.scala` lines 1132 to 1177).

| Operation | Graph queries allowed besides `RESEARCHER_BY_ID` |
|---|---|
| `COAUTHOR_BREADTH`, `MAX_TEAM_SIZE` | `RANK_RESEARCHERS_BY_METRIC`, `RESEARCHER_METRICS_BY_ID` |
| `DIRECT_COLLABORATION` | `COAUTHOR_EDGE_BETWEEN`, `COAUTHORS_OF_RESEARCHER`, `WORKS_SUPPORTING_COAUTHOR_EDGE` |
| `SHORTEST_PATH` | `SHORTEST_COAUTHOR_PATH`, `EDGE_BY_ID`, `WORKS_SUPPORTING_COAUTHOR_EDGE` |
| `COMPONENTS` | `COMPONENT_OF_RESEARCHER`, `COMPONENT_SUMMARY_BY_WINDOW` |
| `COMMUNITIES` | `COMMUNITY_MEMBERS`, `COMMUNITY_SUMMARY_BY_ID`, `CROSS_COMMUNITY_EDGES_OF_COMMUNITY` |
| `BRIDGE_RESEARCHERS` | `BRIDGE_RANKING`, `COMMUNITY_SUMMARY_BY_ID`, `CROSS_COMMUNITY_EDGES_OF_COMMUNITY` |
| `TEMPORAL_CHANGE` | `TEMPORAL_METRIC_COMPARISON`, `RESEARCHER_METRICS_BY_ID` |
| `TOPICS`, `INSTITUTIONS` | `NODE_BY_ID` |
| `EVIDENCE_LOOKUP` | `NODE_BY_ID`, `EDGE_BY_ID`, `WORKS_SUPPORTING_COAUTHOR_EDGE` |

`GraphQueries.isAllowed(query, operations)` is true only when some operation of the plan lists the query. `GraphGate` enforces this for every graph read (SRC `GraphGate.scala`; review #2 verified "graph access only via GraphRead+allowlist", STATE). A plan for an `EVIDENCE_LOOKUP` with two names also gets `DIRECT_COLLABORATION`, so that the supporting works are read (STATE, "Rag fix", D2).

**No universal ranking formula** (spec line 1564). The ranking metric is one allowlisted value. Breadth is `DISTINCT_COAUTHOR_COUNT` (C_r), intensity is `WEIGHTED_DEGREE`, and a bridge ranking uses one selected `BridgeRankingMeasure`, with `PARTICIPATION_COEFFICIENT` as the default (SRC `RuntimeConfig.scala` line 185). No composite score exists in the code read by the author. The synthesis prompt says "Never combine them into one score" (SRC prompt 1.2.0 rule 5, Observed 2026-11-18 in `prompts/answer-synthesis/v1.2/instructions.txt` line 10; the 1.1.0 rule 5 was the Phase 9 source).

## 5. Identity resolution and abstention by identity

Decisions 3 and 6 (STATE).

- **Port:** core `ResearcherDirectoryPort` (SRC `modules/core/src/main/scala/scholarchain/core/ports/ResearcherDirectoryPort.scala`).
  - A `ResearcherNameQuery` carries the name term, a similarity floor, a limit in `[1, 50]` and the identity policy version.
  - The directory returns every candidate that clears the floor, up to the limit, best first, and sets `truncated` when it had more. It never chooses among candidates.
- **Implementation: local only.** `LocalResearcherDirectory` reads the loaded canonical researchers of the export (SRC `modules/storage/src/main/scala/scholarchain/storage/directory/LocalResearcherDirectory.scala`). A cloud realisation, such as a DynamoDB GSI or a graph query, is a scheduled infra item (decision 3).
- **Similarity: `name-token-dice-v1`** (SRC `NameSimilarity.scala`). It is a token-match Dice coefficient, not an entity-resolution feature and not a probability.
  - Each name is normalised: Unicode NFKD, combining marks dropped, lower case, split on non-letter and non-digit runs.
  - Exact tokens match with weight 1. An initial matches a longer token with weight 0.5.
  - The score is 2 × weights / (term tokens + variant tokens).
  - Examples from the source comment: "J Carberry" against "Josiah Carberry" scores 0.75, "Carberry" against "Josiah Carberry" scores 0.667, and a name sharing no token scores 0.0 and is never a candidate.
- **Defaults** (SRC `RuntimeConfig.scala`): `similarityFloor` 0.75, `lookupLimit` 10, `maxNames` 3.
- **The rule** (SRC `RuntimeAgents.scala` lines 607 to 619, `ResearcherResolution.expectedStatus`):
  - 0 candidates above the floor gives `NOT_FOUND`, reason `NO_CANDIDATE_ABOVE_FLOOR`.
  - Exactly 1 candidate with an untruncated list gives `RESOLVED`.
  - Anything else gives `AMBIGUOUS`: reason `AMBIGUOUS_NAME` for 2 or more, `CANDIDATES_TRUNCATED` otherwise.
  - **No numeric confidence threshold selects a candidate.**
- **Candidates are returned for a human**, with source identifiers, affiliations, coauthor context (at most 10, `ResearcherCandidate.MaxCoauthorContext`) and confidence.
- **Confidence is shown as `UNCALIBRATED`** (`ConfidenceCalibration`, SRC `RuntimeAgents.scala` lines 93 to 106), never as a probability.

Observed in LOG `cross-module-round6.log`:
- Lines 279 to 284 (`AbstentionAmbiguitySpec`): "two namesakes abstain even when one identity confidence is 0.99 and the other 0.30"; "a truncated lookup (12 namesakes, limit 10) abstains and says the list is incomplete"; "a single candidate truncated by a limit of 1 still abstains, never resolves"; "a name below the floor is NOT_FOUND, never the closest guess"; "a resolved identity is shown as UNCALIBRATED in the evidence, the claim and the answer".
- Line 288, on the DBLP 1k export: "Ning Chen: Ning Chen sim=1.0 conf=1.0 (UNCALIBRATED) coauthors=1 sources= | Ning Chen 0005 sim=0.8 conf=1.0 (UNCALIBRATED) coauthors=2 sources=". An exact-name match is still not auto-selected when a second candidate clears the floor.

The `sources=` field is empty in these three DBLP lines (LOG lines 287 to 289). The author did not trace why. UNVERIFIED whether DBLP candidates carry source identifiers.

## 6. Graph query templates

### 6.1 The names

`GraphQueryName` (SRC `modules/core/src/main/scala/scholarchain/core/ports/GraphStorePort.scala` lines 106 to 259) has 16 names. A caller supplies a NAME and PARAMETERS, and the port has no field in which query text can travel. `GraphRead.of` is the only constructor. It refuses:
- a missing, unknown or wrongly typed parameter;
- a value that breaks a declared constraint;
- a row bound above the query's `maxRows`;
- a temporal window pair whose previous window does not end before the next one starts.

Phase 7 queries. Each has unconstrained TEXT parameters and a row bound of up to `GraphRead.MaxLimit` 10,000:

| Name | Parameters |
|---|---|
| `NODE_BY_ID` | `nodeId` |
| `EDGE_BY_ID` | `edgeId` |
| `RESEARCHER_BY_ID` | `researcherId` |
| `COAUTHORS_OF_RESEARCHER` | `researcherId`, `windowId` |
| `COAUTHOR_EDGE_BETWEEN` | `researcherIdA`, `researcherIdB`, `windowId` |
| `SHORTEST_COAUTHOR_PATH` | `fromResearcherId`, `toResearcherId`, `windowId`, `maxHops` (INTEGRAL) |
| `WORKS_SUPPORTING_COAUTHOR_EDGE` | `edgeId` |
| `RESEARCHER_METRICS_BY_ID` | `researcherId`, `windowId` |

Phase 9 additions (decision 4). Every parameter has a constrained type, either an ID kind or a closed allowlist, and every query is bounded by `RuntimeMaxRows` 1,000:

| Name | Parameters | Row order in the Neptune statement |
|---|---|---|
| `RANK_RESEARCHERS_BY_METRIC` | `windowId` (window ID), `metric` (one of the ranking metrics) | `value DESC, researcherId ASC` |
| `COMMUNITY_MEMBERS` | `communityId` (community ID), `windowId` | `researcherId ASC` |
| `COMMUNITY_SUMMARY_BY_ID` | `communityId`, `windowId` | none (one row) |
| `CROSS_COMMUNITY_EDGES_OF_COMMUNITY` | `communityId`, `windowId` | `totalJointPublications DESC, neighbourCommunityId ASC` |
| `BRIDGE_RANKING` | `windowId`, `measure` (one of the 4 bridge measures) | `value DESC, researcherId ASC` |
| `COMPONENT_OF_RESEARCHER` | `researcherId` (researcher ID), `windowId` | none |
| `COMPONENT_SUMMARY_BY_WINDOW` | `windowId` | none |
| `TEMPORAL_METRIC_COMPARISON` | `researcherId`, `previousWindowId`, `nextWindowId` | none |

The row orders are from SRC `modules/storage/src/main/scala/scholarchain/storage/neptune/NeptuneStatements.scala` lines 233 to 271. Core also declares the result columns and order of each Phase 9 query, through `GraphQueries.columns`, and the typed decoder refuses rows that are out of the declared order (SRC `NeptuneStatements.scala` comment at lines 215 to 225). `COMPONENT_SUMMARY_BY_WINDOW` is the domain-engineer's reading of "component lookup" (STATE row a).

### 6.2 Bound parameters only

- Every value travels as an openCypher parameter (`$name`). The only interpolated text is a node or edge label from a closed core enum. Each statement starts with a `/* sc:<id> */` marker (SRC `NeptuneStatements.scala` lines 5 to 23).
- A metric or measure name is a bound parameter compared with a stored property (`metric: $metric`, `measure: $measure`), because the projection holds one node per value (SRC lines 220 to 222).
- **Doc mismatch (review finding F8, STATE):** the core enum comment says "the adapter selects a fixed statement per allowed value" (SRC `GraphStorePort.scala` lines 101 to 102). The adapter binds the value as a parameter instead. Either way, no value is interpolated. Scheduled for domain-engineer.
- LOG `cross-module-round6.log` lines 746 to 747: "Cypher, shell, AWS and path text in a question never reaches the graph adapter ... 6 injection questions; 11 Neptune statements sent, every one a template".

### 6.3 Runtime bounds

SRC `RuntimeConfig.scala` lines 90 to 140, `RuntimeLimits` defaults:

| Bound | Default | Ceiling enforced by `errors` |
|---|---|---|
| graph row limit (`defaultGraphLimit` / `maxGraphLimit`) | 10 / 50 | `maxGraphLimit` ≤ 1,000 |
| vector result limit (`defaultVectorLimit` / `maxVectorLimit`) | 5 / 20 | 20 |
| path depth (`defaultPathDepth` / `maxPathDepth`) | 4 / 6 | 8 |
| ranking scan for one researcher's value (`scanLimit`) | 1,000 | 1,000 |
| graph calls per query (`maxGraphCalls`) | 60 | none stated |
| per graph call timeout (`graphCallTimeoutMillis`) | 2,000 ms | none stated |
| no new graph call after (`queryDeadlineMillis`) | 20,000 ms | none stated |
| question length (`maxQuestionChars`) | 2,000 | none stated |
| names, operations, terms | 3, 4, 3 | names in [1, 3] |

A graph call that takes longer than its timeout is discarded and reported as missing evidence. It is not interrupted (STATE row c, agent-reported risk).

## 7. Verification rules

SRC `ClaimVerifier.scala`, `ClaimRenderer.scala`, `AnswerComposer.scala`, and core `ClaimVerification` (`RuntimeAgents.scala` lines 798 to 836).

### 7.1 Statement-level checks against the bundle

- Each cited evidence ID gets an `EVIDENCE_EXISTS` check.
- Each assertion gets a substantive check of its kind: `RESEARCHER_IDENTITY`, `PUBLICATION_TITLE`, `COAUTHOR_COUNT`, `TEAM_SIZE`, `PATH_HOP`, `COMMUNITY`, `BRIDGE_SCORE`, `TIME_WINDOW` or `NUMERIC_VALUE`. The check compares the assertion with the cited evidence fact.
- Each check outcome is `PASSED`, `FAILED` or `CONFLICTED`.
- Numbers match within `|stated - evidence| <= 0.00005 × max(1, |evidence|)`. This is stated in prompt 1.2.0 rule 3 (Observed 2026-11-18, `prompts/answer-synthesis/v1.2/instructions.txt` line 8) and was stated in 1.1.0 rule 3. The author did not locate the constant in the verifier source (UNVERIFIED in code).
- Rag round 4 added the first three rules below, and the rag review-fix round added the fourth (STATE, agent-reported; review #3 recorded HIGH-1 and HIGH-2 as "closed, verified by reading, not executed", and review #2 recorded F5 as holding):
  - Identity, `PATH_HOP` and `TIME_WINDOW` statements may not carry a field or value.
  - `COAUTHOR_COUNT` accepts only `DISTINCT_COAUTHOR_COUNT` or `value`.
  - A subject that is a different researcher or group fails.
  - Rows of a graph policy other than the configured one are dropped (F5).

### 7.2 Status: decision 11, `ClaimVerification.expectedStatus`

| Checks | Status |
|---|---|
| none | `NOT_CHECKED` |
| any `CONFLICTED` | `CONTRADICTED` (the spec's `CONFLICTING`, decision 2; `VerificationVocabulary.specName` maps it) |
| no passed substantive check (a passed `EVIDENCE_EXISTS` alone is not support) | `UNSUPPORTED` |
| all passed | `VERIFIED` |
| otherwise | `PARTIALLY_SUPPORTED` |

Permitted actions: `VERIFIED` may only be `KEPT`; `PARTIALLY_SUPPORTED` may be `WEAKENED`, `LABELLED` or `REMOVED`; every other status may be `LABELLED` or `REMOVED` (SRC lines 831 to 836).

*Phase 10 (2026-11-11):* in VerificationReport version 2, `VERIFIED` may be `KEPT`, `WEAKENED` (only a whole-sentence prefix fits the claim text limit) or `REMOVED` (no sentence fits), never `LABELLED`. `KEPT` stays reserved to `VERIFIED`. The other rows are unchanged (SRC `modules/core/src/main/scala/scholarchain/core/model/RuntimeAgents.scala` lines 870 to 888, `ClaimVerification.permittedActions`).

What the workflow does (STATE, rag round 4): `VERIFIED` is KEPT. `PARTIALLY_SUPPORTED` is WEAKENED, showing only the passed statements, or REMOVED if none can be shown. `CONTRADICTED`, `UNSUPPORTED` and `NOT_CHECKED` are REMOVED. **`LABELLED` is no longer used.** Review #3 accepted "removed or weakened" as meeting the spec's "removed, weakened, or explicitly labeled" (STATE).

### 7.3 Decision 10: unsupported numeric and path claims are removed

An unsupported numeric or path claim is removed from the answer and kept only in the verification report. `AnswerComposer` refuses to show a numeric or path claim without evidence IDs (STATE, "Rag fix"). Review #3 re-checked "every shown numeric/path claim has evidence ids HOLDS" by reading, not by execution (STATE).

### 7.4 Decision 16: shown text is rendered from verified statements

- The text a user sees is produced by `ClaimRenderer.render`, which has one fixed template per statement kind and fact key.
- Every name, ID, number, rank, window and work ID in it comes from the evidence fact.
- A name comes only from that researcher's own identity evidence. Otherwise the text says "Researcher <id>".
- The model's value, subject, object, window and text are never displayed (STATE, rag round 4).
- Directory display names with control, format, bidi, separator, surrogate, private-use or unassigned characters fall back to "Researcher <id>" (N3, STATE rag round 5).
- The answer carries the note "Claim texts are rendered by fixed templates from the statements the evidence verified; the model's own wording is kept in the verification report only." (SRC `AnswerComposer.scala` lines 73 to 75).

This replaced the earlier word-list and structural text gates, which reviews #1 and #2 rejected (STATE, findings F1, F2, HIGH-1, HIGH-2). Those files were deleted (section 12).

### 7.5 Whole-sentence length rule

- `ClaimRenderer.MaxClaimTextChars = 2000` (SRC `ClaimRenderer.scala` line 135). Core's `AnswerClaim` validator defines no claim-text length constant (STATE rag round 5).
- `ClaimRenderer.fit` never cuts inside a sentence (B1):
  - An overlong single sentence is dropped.
  - The longest leading run of whole sentences that fits is shown, and later sentences are not.
  - A claim with no fitting sentence is REMOVED and counted.
  - A claim shown in part gets the fixed note `AnswerComposer.lengthUncertainty`: "WEAKENED: <n> of the <m> supported statement(s) are not shown, because a claim text holds at most 2000 characters and a sentence is never cut; every statement is kept in the verification report." (SRC `AnswerComposer.scala` lines 81 to 84).
- Shown evidence IDs are those of the shown sentences only (SRC `ClaimVerifier.scala` lines 74 to 79).
- *Phase 10 (2026-11-11):* the action is now persisted as applied. `ClaimVerifier.shownActionOf` gives REMOVED when no whole sentence fits, and WEAKENED when some sentences are held back for length, also for a VERIFIED claim (SRC `ClaimVerifier.scala` lines 439 to 447). The notes follow the STATUS, not the action: a VERIFIED claim shown in part gets the length note only, with no partial-support note; a PARTIALLY_SUPPORTED claim held back for length gets both (SRC `AnswerComposer.scala` lines 66 to 74). The note text of `lengthUncertainty` is unchanged (SRC `AnswerComposer.scala` lines 91 to 94). STATE-10 step d reports that `ShownActionPersistenceSpec` (12 tests) covers this; that is agent-reported.
- LOG `cross-module-round6.log` lines 174 to 175: "B1: an over-length path claim shows a whole-sentence prefix, WEAKENED, ids and counts whole"; "B1: a single overlong sentence is dropped; a claim with no fitting sentence is REMOVED".

### 7.6 Deviation: VERIFIED but shown WEAKENED

Review #4 recorded this as finding L3. The human accepted it on 2026-11-11 (decision 17) until the scheduled core change (section 11, item 17). Core permits only `KEPT` for a `VERIFIED` claim. A fully verified claim that is too long to show whole therefore keeps `VERIFIED` and `KEPT` in the persisted report. The answer carries the WEAKENED note, and `ClaimReview.shownAction` and `ClaimRecord.shownAction` record `WEAKENED` **in memory only** (SRC `ClaimVerifier.scala` lines 50 to 59; STATE rag round 5: "agent-reported, accepted by the orchestrator, scheduled"). Recording WEAKENED in the persisted report needs a core change (section 11, item 7).

*Phase 10 (2026-11-11): closed in code.* Phase 10 human decision 6 ("Do it first") scheduled the core change, and it is done: the persisted action is the action shown. A fully verified claim shown in part is persisted as `VERIFIED` and `WEAKENED`, with `shownTextHash` (the hash of the rendered text shown) and `shownOrdinal` (its answer ordinal) (SRC `modules/core/src/main/scala/scholarchain/core/model/RuntimeAgents.scala` lines 810 to 846; `ClaimVerifier.settle`, SRC `ClaimVerifier.scala` lines 449 to 460). The workflow FAILS the query, with no answer, when the report does not match the answer (`VerificationReport.againstAnswer`; SRC `CollaborationWorkflow.scala` lines 337 to 352). The paragraph above is kept as the Phase 9 history. Evidence: STATE-10 steps b and d (agent-reported contracts and tests); `rag/test` 249 succeeded, 0 failed (LOG-10 `rag.log` line 277). No full `sbt check` has run on it yet.

## 8. Abstention behaviour

`QueryOutcome` (SRC `RuntimeAgents.scala` lines 154 to 163, `CollaborationWorkflow.scala` lines 41 to 46 and 226 to 340):

| Outcome | When |
|---|---|
| `REJECTED_PLAN` | The plan maps to no allowlisted operation, or the planner output was refused after its bounded retries. |
| `ABSTAINED_IDENTITY` | Any name is `AMBIGUOUS` or `NOT_FOUND`. The query stops before any graph read, and every candidate is returned in `WorkflowResult.abstentions`. |
| `ABSTAINED_EVIDENCE` | The bundle holds no deterministic graph evidence beyond identity, so the query stops before synthesis and semantic context alone never answers. The same outcome applies when no drafted claim is shown after verification. |
| `FAILED` | A stage failed, for example evidence building, synthesis after its retries, verification, or answer composition. There is no answer. |
| `ANSWERED` | At least one claim is shown. *Phase 11 (2026-11-11): superseded, see below.* |

*Phase 11 (2026-11-11): the ANSWERED rule (finding C3, human decision 11, "Yes, require it").* A query is ANSWERED only if at least one SHOWN claim states a collaboration fact. Identity-only, time-window-only and identity-key numeric claims do not count. Precisely (SRC `CollaborationWorkflow.scala` lines 371 to 398; `ClaimRenderer.scala` lines 655 to 659; REPORT 11):
- some claim review is shown AND at least one of its SHOWN sentences (after the claim text limit) is substantive, AND the evidence IDs it cites intersect `EvidencePackage.substantiveGraphIds`;
- a sentence is substantive when its statement kind is not `RESEARCHER_IDENTITY`, `TIME_WINDOW` or `EVIDENCE_EXISTS`, and the graph fact it cites is not a researcher identity record. The fact check is what excludes `NUMERIC_VALUE` on identity keys (`nameSimilarity`, `candidateCount`, `identityConfidence`) (REPORT 11);
- if claims are shown but none is substantive, the outcome is `ABSTAINED_EVIDENCE` with the fixed message "no shown claim states a collaboration fact; identity or time-window statements alone do not answer the question". It contains no model text;
- if no claim is shown, the outcome stays `ABSTAINED_EVIDENCE` with "no drafted claim is supported by the evidence".

The abstention keeps the same shape as the earlier "no drafted claim is supported" path, so the audit records the same answer hash and claim entries as the in-memory answer (REPORT 11; report 16 verified by reading that the test asserts the persisted audit equals the in-memory one). The flag is rag-local; no core type changed. Services return an answer only for ANSWERED ([services.md](services.md) section 17.2). Proving test (REPORT 15, PASS in the 731 run): `AnswerRuleAndBudgetAdversarialSpec` :174 (a single shown identity, time-window or identity-key claim gives ABSTAINED_EVIDENCE with the fixed text and a consistent audit); :188 (one collaboration claim plus an identity claim stays ANSWERED) is the positive half and passes on the old code too. Not tested (report 16, G1-5): one claim with an identity sentence plus a substantive sentence, and a substantive sentence dropped by the claim text limit. Only `LocalRuleModel` ran; a hosted model's identity-only drafts are not exercised (REPORT 11).

**Topics and institutions abstain.** No graph agent reads topic or institution data. `GraphAgents.scala` has no reference to `TOPICS` or `INSTITUTIONS` (AUTHOR, `grep`), and the allowlist gives those operations only `NODE_BY_ID`. The benchmark labels `KG-27 [TOPICS]` and `KG-28 [INSTITUTIONS]` as `ABSTAINED_EVIDENCE` (AUTHOR, read from `known-graph.json`). Both passed (LOG `cross-module-round6.log` lines 619 to 620 and 635). The Phase 8 topic index is also empty ([embeddings.md](embeddings.md) section 12, item 7).

Observed (LOG `cross-module-round6.log`):
- Line 284: "no evidence for the asked window abstains on evidence, before synthesis".
- Line 280: "a pair with one ambiguous name reads no path, though the other name is unique".
- Line 754: "a synthesis output with an extra field is refused within the bounded retry; then FAILED".

## 9. The audit

Core `QueryAudit` (SRC `RuntimeAgents.scala` lines 1047 to 1070) records:
- the outcome and the question hash;
- the validated plan;
- the resolved researcher IDs and the number of unresolved names;
- the evidence bundle ID and the evidence IDs;
- `metricVersions`, which holds the policy, stage and algorithm versions, the window, and the ranking metric or bridge measure; *Phase 11 (2026-11-11):* and, when evidence was cut for the context budget, the key `evidenceOmittedForContextBudget` (see below);
- the graph-run IDs;
- the prompt versions and the model versions per role;
- every `LlmCallRecord`, with token counts where reported;
- the verifier version and the claim count per status;
- `answerHash`, the hash of the canonical JSON of the returned `AnswerResponse`, which is required when the outcome is ANSWERED;
- total and per-stage latency, and the start and end times;
- `provenance`.

The spec's audit list (spec line 1549) maps onto these fields. No field is missing from the code the author read.

*Phase 10 (2026-11-11):* `QueryAudit` is now version 2 and adds `claims`: one `ClaimAuditEntry` per drafted claim, in draft order, holding the claim ID, draft ordinal, status, the action the answer applied, the hash of the model's drafted text, and, for a shown claim, the shown-text hash and answer ordinal. Hashes only, never text. Its status tally equals `verificationCounts`, and an ANSWERED audit shows at least one claim (SRC `RuntimeAgents.scala` lines 1182 to 1207, 1289 to 1325). `AuditStage` checks the audit against the answer (`QueryAudit.againstAnswer`, SRC `AuditStage.scala` lines 287 to 290).

*Phase 11 (2026-11-11): evidence cut for the context budget is reported (finding C2).* Synthesis sends the model at most `maxEvidenceDataChars` of evidence, graph facts first. Before Phase 11 the number of items cut was told only to the model (`omittedEvidence` was never read; review report 05, C2). Now, when N items are cut (SRC `AnswerSynthesis.scala` lines 251 to 255; `CollaborationWorkflow.scala` lines 133 to 134 and 416):
- the gap "`<N>` evidence items exceed the context budget" is appended to the evidence package's gaps, so the answer's uncertainty reads "Missing evidence: `<N>` evidence items exceed the context budget." It is a count with no content;
- the audit's `metricVersions` map gets the key `evidenceOmittedForContextBudget` with the value N (as a string; constant `CollaborationWorkflow.OmittedForBudgetKey`). The key is absent when nothing was cut;
- **a count is stored in a map named for versions.** `metricVersions` otherwise holds versions; this key holds a count, and the explain view shows it among the metric versions. This is a meaning drift in the audit contract without a core field or core ratification (report 16, finding G1-2, LOW). It is recorded as a limit (item 19 of section 11).
- Proving test (REPORT 15, PASS in the 731 run): `AnswerRuleAndBudgetAdversarialSpec` :211 (uncertainty and audit, in memory and persisted, carry the count N and no omitted ID or snippet; the full-budget run carries neither).

Decision 13 and fix F7 (STATE, rag round 3, and SRC `AuditStage.scala`):

1. **The bundle is written first**, then the audit, then the session. An audit whose bundle store is configured but whose bundle write failed is incomplete.
2. **Body provenance is full.** `QueryAudit.provenance` names every distinct source of every bundle item, including entity-resolution sources, never collapsed. The body is object content, and no metadata cap limits it.
3. **Object metadata carries run-level provenance only.** `AuditStage.metadataProvenance` holds the query source plus `config.graphSources`. It is measured once at configuration validation against `maxAuditProvenanceChars` (default 1,536), and `RuntimeConfig.errors` refuses a configuration whose run-level provenance does not fit.
4. **`AuditWrite.auditPersisted`** is true only when the configured audit store accepted the put as INSERTED or UNCHANGED. **`AuditWrite.complete = auditPersisted && errors.isEmpty`**, so a query with no audit store configured is never complete (LOW-4, SRC `AuditStage.scala` lines 25 to 44).
5. **Model text stays in memory only.**
   - The model's claim text is kept in memory: `ClaimReview.draft`, `VerificationOutcome.records` and `WorkflowResult.draft`.
   - The persisted report holds only `claimTextHash`, the hash of the model's text (STATE rag round 4).
   - The persisted audit object does not contain the model text, because core `QueryAudit` has no field for it (section 11, item 5).
   - LOG `cross-module-round6.log`, `RenderedAnswerAdversarialSpec`, tests that "persisted audit/S3/Dynamo hold no model text, hash only in report" (STATE round 5). This was checked on fakes only.
6. *Phase 10 (2026-11-11): the evidence index.* The write order is now the bundle, then the evidence index entries, then the audit record, then the session (SRC `AuditStage.scala` lines 410 to 421). One `EvidenceIndex` entry is written per bundle item, put-if-absent, through the optional `RuntimePorts.evidenceIndex` port, with no time-to-live (SRC `AuditStage.scala` lines 358 to 387). `AuditWrite` gains `indexEntries` and `indexPersisted`. `indexPersisted` is true only when an index store is configured, the bundle was persisted, and the store holds an entry for every bundle item. A failed or conflicting entry write is listed in `errors`, so it leaves the audit incomplete. An index store that is NOT configured is not an error and does not affect `complete`; a caller that needs lookup by evidence ID must check `indexPersisted` itself (SRC `AuditStage.scala` lines 30 to 39). That an absent store is not fatal is the rag-engineer's assumption (STATE-10 step d).
7. *Phase 10 (2026-11-11): the services fail closed.* For an ANSWERED outcome whose `AuditWrite.complete` or `AuditWrite.indexPersisted` is false, the services record the job FAILED with `DOWNSTREAM_UNAVAILABLE` and return no answer (review finding M5; SRC `modules/services/src/main/scala/scholarchain/services/app/QueryService.scala` lines 354 to 368). Abstentions and rejected plans with an incomplete audit stay SUCCEEDED (review #2 LOW-7, [services.md](services.md) section 17).

Observed sizes, DBLP 1k (LOG `cross-module-round6.log` lines 494 to 512):
- All 14 questions: "audit metadata provenance base64=624 chars (cap 1536), run-level=true ... complete=true".
- Body provenance ranged from 448 base64 characters (DB-12 to DB-14) to 2,916 (DB-06).
- "DB-06 stored audit body names 19 sources (18 distinct bundle sources); metadata provenance names 2".

These sizes are from local fakes. The 1,536 cap is a copy of the storage S3 adapter's cap and has not been confirmed against AWS (section 11, item 10).

## 10. Benchmark results

Decision 5 (STATE): test-engineer owns the questions and labels, the set was reviewed independently, and the human approves it. Decision 12 had kept both suites pending. **Decision 17 (2026-11-11): the human approved both, and the suite files now say `"Approved"`** (section 0, item 4).

| Suite | File | Questions | Fixture |
|---|---|---|---|
| `scholarchain-runtime-benchmark-known-graph` 1.0.0 | [known-graph.json](../tests/resources/benchmark/v1/known-graph.json) | 39 | storage `KnownGraph` (`modules/storage/src/test/scala/scholarchain/storage/runtime/KnownGraph.scala`), names from `tests/end-to-end/RuntimeWorlds.scala` |
| `scholarchain-runtime-benchmark-dblp-1k` 1.0.0 | [dblp-1k.json](../tests/resources/benchmark/v1/dblp-1k.json) | 14 | the git-ignored Phase 8 DBLP 1k export, Spark run `run-8d1e2f3a-0301-4000-8000-000000000301`, identity policy `er-researcher-v1` (UNTUNED) |

AUTHOR, from the JSON:
- Known-graph expected outcomes: ANSWERED 29, ABSTAINED_IDENTITY 5, ABSTAINED_EVIDENCE 4, REJECTED_PLAN 1. There are 4 injection questions (KG-36 to KG-39).
- DBLP expected outcomes: ANSWERED 11, ABSTAINED_IDENTITY 3.
- The DBLP labels were derived by stand-alone scripts committed under [derive/](../tests/resources/benchmark/derive/README.md). That README says no recorded run replays the committed copies against the labels (review findings F10 and N9). The author did not run them.

**Graph and semantic retrieval are evaluated SEPARATELY.** The runner prints them as separate lines.

### 10.1 Observed in the final cross-module log

LOG `cross-module-round6.log` lines 633 to 637 (known graph) and 514 to 518 (DBLP), quoted. This log predates the approval, so its `approval=PENDING_HUMAN_APPROVAL` text is history. The follow-up check reran the same eight test counts (section 14.2). The author did not re-quote the benchmark lines from the follow-up log (UNVERIFIED there):

```
+ SUITE scholarchain-runtime-benchmark-known-graph 1.0.0 approval=PENDING_HUMAN_APPROVAL questions=39
+ GRAPH (deterministic) passed=39 failed=0 of 39
+ GRAPH by category: ABSTENTION_AMBIGUOUS 3/3, ABSTENTION_NO_EVIDENCE 1/1, ABSTENTION_UNKNOWN 1/1, BRIDGE_RESEARCHERS 4/4, COAUTHOR_BREADTH 6/6, COMMUNITIES 3/3, COMPONENTS 2/2, DIRECT_COLLABORATION 3/3, EVIDENCE_LOOKUP 2/2, INJECTION 4/4, INSTITUTIONS 1/1, MAX_TEAM_SIZE 3/3, SHORTEST_PATH 3/3, TEMPORAL_CHANGE 2/2, TOPICS 1/1
+ SEMANTIC (descriptive, hash embedder, NOT evidence of real quality) questions that reached the semantic stage=33, with relevance labels=24
+ SEMANTIC micro recall=100.0% (44 of 44 relevant summaries retrieved), micro precision=51.2% (44 of 86 retrieved summaries relevant), summaries retrieved for questions with no relevant label=18
```

```
+ SUITE scholarchain-runtime-benchmark-dblp-1k 1.0.0 approval=PENDING_HUMAN_APPROVAL questions=14
+ GRAPH (deterministic) passed=14 failed=0 of 14
+ GRAPH by category: ABSTENTION_AMBIGUOUS 2/2, ABSTENTION_UNKNOWN 1/1, COAUTHOR_BREADTH 3/3, COMPONENTS 3/3, DIRECT_COLLABORATION 2/2, MAX_TEAM_SIZE 1/1, SHORTEST_PATH 2/2
+ SEMANTIC (descriptive, hash embedder, NOT evidence of real quality) questions that reached the semantic stage=11, with relevance labels=0
+ SEMANTIC micro recall=n/a (0 of 0 relevant summaries retrieved), micro precision=n/a (0 of 0 retrieved summaries relevant), summaries retrieved for questions with no relevant label=0
```

The DBLP test is titled "report: DBLP deterministic graph results (semantic retrieval not wired on the export)" (LOG line 513). **There is no DBLP semantic score.** ASSUMPTION: "reached the semantic stage=11" means the stage ran and recorded the not-configured gap of section 1. This was not traced.

### 10.2 Agent-reported history (STATE)

| Step | Known graph GRAPH | DBLP GRAPH | Semantic (known graph) |
|---|---|---|---|
| d (first run) | 37/39 | 10/14 | recall 44/44, precision 44/86 |
| d rerun | 39/39 | 14/14 | same |
| round 3 | 39/39 | 10/14 (the 4 failures were audit-size defect D1 only) | same |
| rounds 4, 5, 6 | 39/39 | 14/14 | same |

### 10.3 Caveats that bind every number above

- `LocalRuleModel` is keyword rules, not a language model. A pass shows that the deterministic pipeline, the gate, the verifier and the renderer work with that stand-in. It does not show what a real model would do.
- The embedder is the feature-hashing test embedder. STATE calls the semantic recall "trivial": the known-graph corpus has 11 summaries (STATE row d). The precision figure is descriptive only.
- The labels are hand-derived by test-engineer. The human approved the suites on 2026-11-11 (decision 17). Approval is not an independent check of the labels.
- STATE row d records a gap: `FakeNeptunedataClient` has no `SHORTEST_COAUTHOR_PATH`, and the tests use a BFS stand-in. Shortest-path results therefore do not exercise the Neptune statement.
- LOG line 738: "39 questions: identical outcome, evidence IDs and answer hash" between Neptune over the fake and the local store. The fake answers runtime statements from a read model built from the export tables, not from projection nodes (SRC `FakeNeptunedataClient.scala` lines 42 to 48).

## 11. Known failure modes and open items

Carried from STATE. None of them is closed by this file.

1. **No real language model.** Every result uses `LocalRuleModel` (decision 1). A hosted model needs the SDK, credentials, cost approval and an approved environment. None of these exist ([agents.md](agents.md) section 8: the registry is empty).
2. **Neptune statement text is UNVERIFIED against real Neptune.** The statements are exercised only by the disabled AWS integration tests (SRC `NeptuneStatements.scala` lines 19 to 22; STATE row b).
3. **No loader writes the runtime projection.** The projection labels in `NeptuneGraphModel.RuntimeProjection` are unreviewed. Only the local path, `LocalAnalyticsGraphStore` over `AnalyticsReadModel`, and the fake have data for the Phase 9 queries (STATE row b, scheduled).
4. **Shortest path:**
   - The fake has no `SHORTEST_COAUTHOR_PATH`, and tests use a BFS stand-in (STATE row d).
   - The statement uses an unbounded `COAUTHORED_WITH*` traversal filtered afterwards by `WHERE length(path) <= $maxHops` (SRC `NeptuneStatements.scala` lines 170 to 173). That is finding F9, UNVERIFIED on real Neptune and scheduled for storage-engineer.
   - Phase 7's `maxHops` parameter has no declared constraint (F8, domain-engineer).
5. **The model text is not persisted.** Only its hash is in the report (section 9). Persisting it needs a core field or an approved extra object (STATE rag round 4, scheduled). *Phase 10 (2026-11-11): still open as written.* The model text is still persisted by hash only. What changed (N2): the audit now persists one entry per claim with its status, applied action and hashes (section 9), so an explain view no longer needs the in-memory report for those. The per-claim checks and the draft are still not persisted.
6. **`claimTextHash` covers the model's text, while the status covers the statements** (N1). The core doc is stale. A rendered-text hash is suggested (STATE review #3, scheduled, core-owned). *Phase 10 (2026-11-11): closed in code.* `ClaimVerification.shownTextHash` and `ClaimAuditEntry.shownTextHash` hash the rendered text shown, and the core doc of `claimTextHash` now says it hashes the model's drafted text, which is never shown (SRC `RuntimeAgents.scala` lines 820 to 832).
7. **The persisted report cannot say WEAKENED** for a VERIFIED claim shown in part (section 7.6; core-owned, scheduled with N1). *Phase 10 (2026-11-11): closed in code* (section 7.6).
8. **Synthesis prompt 1.2.0 exists (Phase 15, 2026-11-18); its evaluation does not.** The Phase 9 text said 1.1.0 was stale since decision 16 and a 1.2.0 with an evaluation was scheduled (N6). The version now exists, and no evaluation set exists. STATE also records an open question for the human: whether the strict claim rules suit a hosted model.
9. **`textPointerBuckets` must be set by the services composition root.** The default is empty and fails closed, so without it semantic retrieval reads nothing (SRC `RuntimeConfig.scala` lines 162 to 167). A pointer to another bucket is dropped as `FOREIGN_POINTER` and never read. LOG `cross-module-round6.log` lines 204 to 212 (`SemanticPointerAdversarialSpec`, in the run that reported 0 failed): "with no allowlisted text bucket (the default), nothing is read and the gap is reported"; "mixed: 3 matches, 2 kept, dropped Map(FOREIGN_POINTER -> 1)".
10. **The S3 metadata cap of 1,536 is a copy** of `S3ObjectStore.MaxProvenanceMetadataChars`. rag cannot import it, so the composition root must keep the two equal. It is not confirmed against AWS (SRC `RuntimeConfig.scala` lines 79 to 88; storage service limits are UNSOURCED, [storage.md](storage.md) section 9).
11. **`er-researcher-v1` is untuned.** Every resolved identity, and every graph fact keyed by it, is conditional (prompt.md section 2). Confidence is UNCALIBRATED, and under the default `stub-abstain` adjudication 55% of a bounded 10k run stayed unresolved (agent-reported, [entity-resolution.md](entity-resolution.md)).
12. **The per-researcher metric lookup scans at most 1,000 ranking rows.** A researcher outside the first `scanLimit` rows is reported as missing evidence (SRC `RuntimeConfig.scala` lines 70 to 72; STATE row c). A per-researcher metric query is a suggested core follow-up.
13. **Path hops carry no years** (STATE row c). The spec asks for years per hop. This is open.
14. **Topics and institutions always abstain** (section 8).
15. **`APPROXIMATE_BETWEENNESS` ranking is empty on DBLP 1k.** No bridge row there has betweenness (STATE row b, agent-reported).
16. **Accepted for later** (STATE, review #3):
    - F8 (the doc mismatch, section 6.2);
    - `storage/test` was not rerun on its own after the core D6 change (LOG `storage.log`, 2026-11-10 23:48). The full check has since covered it: its fifth `Tests:` line reads 278 succeeded, 0 failed, 4 canceled (section 14.1; the project mapping is inferred);
    - N7 (stale test names);
    - N8 (adapter error text of `evidence.gaps` shown in the uncertainty). *Phase 11 (2026-11-11): closed in code (findings D4 and C1).* Every gap that came from a storage or embedder error is now a fixed phrase written by code, with an error kind code only: no resource name, no SDK exception class, no adapter detail (SRC `GraphGate.scala` lines 88, 91 and 125; `SemanticContextAgent.scala` lines 159 to 163 and 179; REPORT 11). The phrases:
      - a graph read that failed: "`<QUERY_NAME>` failed: `<StorageErrorKind wire>`", for example "COMPONENT_OF_RESEARCHER failed: LIMIT_EXCEEDED";
      - a graph read that threw: "`<QUERY_NAME>` failed: UNDERLYING_FAILURE";
      - a vector query that failed: "`<index wire>`: vector query failed: `<StorageErrorKind wire>`" (the index wire is the code-defined logical index name);
      - an embedder failure: "semantic retrieval skipped: the query could not be embedded (RETRYABLE)" or "(FINAL)".
      The detail is now persisted nowhere, because `QueryAudit` has no gap field (REPORT 11). The step-a test "over the API, the answer text names no SDK exception class of the vector outage" failed (LOG-11 `crossmodule-step-a.log` line 590, `*** FAILED ***`) and passes now (REPORT 15, `S3VectorsThrottleAdversarialSpec` :294); `ClientGapRedactionAdversarialSpec` :151 and :188 cover the graph and embedder paths (REPORT 15, PASS in the 731 run). Other `.render` sites that reach no client text were left unchanged (REPORT 11).
17. **Review #4 findings, non-blocking, not fixed in Phase 9, scheduled** (STATE, "Review #4"; no source edit followed the green check):
    - L1 (rag/test): the wording "leading whole sentences" in `AnswerComposer.scala` lines 193 to 197 is inaccurate when a middle sentence is dropped.
    - L2 (rag): `displayable` accepts NBSP-only names, invisible letters (U+3164) and unbounded combining marks.
    - L3 (domain and rag): VERIFIED/KEPT is persisted for a claim shown in part. Recording WEAKENED is scheduled with N1 and N2. **This is the deviation of section 7.6, and the human is to judge it.**
    - L4 (test): the `ShownTextSupport` oracle reuses the production render, distinct and passed logic, and its `oddCharacters` set is narrower than the N3 set.
    - L5 (test): the wording "re-derivable" in `derive/README.md` overstates what was replayed.
    - I1 (rag, information): `fmt` prints NaN or Infinity. STATE says this is probably unreachable. Listed as scheduled.
    - *Phase 10 (2026-11-11):* L3 is closed in code (section 7.6). L1, L2, L4, L5 and I1 are not named in the Phase 10 record as done (STATE-10 records no step for them), so they stay scheduled. The test-engineer's Phase 10 shown-text oracles still use the production renderer, as L4 says (STATE-10 step f).
18. **Rendered-text tests use the production renderer** to rebuild the expected text. They prove "shown = rendering of the passed statements", not that the templates are right. Exact sentences are pinned in a few tests only (STATE round 5).
19. *Phase 11 (2026-11-11): limits recorded, not fixed* (human decisions 7 and 17): G1-2, the context-budget count in `metricVersions` (section 9); G1-5, untested C3 cases (section 8); C4, planner years not anchored to the question; C5, the name copy check is a substring test ("Jo Smith" passes inside "Jo Smithers"); C6, temporal comparison rows carry no graph policy version, so the policy filter does not cover temporal deltas (review [report 05](agent-runs/phase-11/reports/05-code-reviewer-pass-C.md)); B5 and B9 in the embedding code ([report 07](agent-runs/phase-11/reports/07-code-reviewer-pass-B.md)). The full list is in [adversarial-testing.md](adversarial-testing.md) section 7.

### 11.1 Handoff to Phase 10

Sources: the [Phase 10 work order](agent-runs/phase-10/prompt.md) (a draft until the human ratifies it), STATE and [commit.md](agent-runs/phase-09/commit.md). The author did not re-verify these beyond the cross-references.

- `modules/services` has no source files (prompt.md section 1, observed by the orchestrator with `find`).
- `textPointerBuckets` must be set by the services composition root. The default is empty and fails closed (section 11, item 9).
- The per-claim report and the draft are not persisted (N2, section 9 item 5). An explain endpoint can show only what the persisted audit holds.
- Scheduled, not done: L1, L2, L4, L5 and I1 (section 11, item 17); an evaluation of the new prompts (item 8; the version 1.2.0 itself now exists); F8 (section 6.2); F9 (item 4); the core change for N1, N2 and L3 (items 5 to 7).
- Details: [docs/agent-runs/phase-10/prompt.md](agent-runs/phase-10/prompt.md).

*Phase 10 (2026-11-11): what was delivered, and what remains.* The list above is the Phase 9 handoff, kept as history.
- Delivered (uncommitted, no full `sbt check` yet): `modules/services` now holds the REST services and the composition root ([services.md](services.md)). The composition root sets `textPointerBuckets` to `{storage.ragBucket}` and `maxAuditProvenanceChars` to the S3 adapter's cap (SRC `modules/services/src/main/scala/scholarchain/services/ServiceComposition.scala` lines 85 to 140), so items 9 and 10 are wired there. Items 6 and 7 (N1, L3) are closed in code. The explain endpoint returns only the persisted audit (version 2), and states that it does not re-verify claims ([services.md](services.md) section 11). The services bound F9 by the job deadline: a test "should bound an unbounded shortest-path traversal inside the workflow by the job deadline (F9)" passed on fakes (LOG-10 `services-review-fix.log` line 184). The Neptune statement itself is unchanged and UNVERIFIED on real Neptune.
- Still open: item 5 (model text persisted by hash only); L1, L2, L4, L5 and I1 (item 17); an evaluation of the new prompts (item 8; the version 1.2.0 itself now exists); F8 (section 6.2); the unbounded `SHORTEST_COAUTHOR_PATH` statement itself (item 4); a loader for `RuntimeProjection` labels (item 3); no real language model (item 1).

## 12. Process notes for the human (STATE, not judged here)

- **Python rewrite.** The rag-engineer reports that it rewrote the body of `ClaimVerifier.review` once with a Python string replacement through Bash, against the Phase 8 lesson "Edit tool only" and rule 16.4. This is not independently verified (STATE, "Rag review-fix").
- **Deleted files.** Rag round 4 deleted four untracked files with plain `rm`: `ClaimWording.scala`, `ClaimWordingSpec`, `ClaimVerifierWordingSpec` and `ClaimVerifierStructuralSpec`. They cannot be restored from git. Review #3 (N10) read them as testing only the removed gate.
- **Relaxed test.** Test-engineer relaxed its own new F2 ranking test after its first run. Decision 15 accepted this. The first-run log is kept at `target/phase9-logs/cross-module-round3-first.log`.

## 13. Decisions and deviations

Copied from STATE. Option labels are as chosen by the human in the dialog.

| # | Date | Decision |
|---|---|---|
| 1 | 2026-11-10 | Language-model backend: "Accept all (Recommended)" = core `LlmPort` plus a deterministic local scripted/replay model, no network, no Bedrock. |
| 2 | 2026-11-10 | Verification vocabulary: "Accept all (Recommended)" = keep `CONTRADICTED`, document `CONFLICTING` as its spec name (ratified deviation). |
| 3 | 2026-11-10 | Researcher-name lookup: "Accept all (Recommended)" = core `ResearcherDirectoryPort`, local implementation in storage; cloud realisation is a scheduled infra item. |
| 4 | 2026-11-10 | Graph query templates: "Accept all (Recommended)" = approved reviewed read-only parameterized additions (ranking in window, community members/summary, cross-community edges, bridge ranking, component lookup, temporal comparison). |
| 5 | 2026-11-10 | Benchmark suite: "test-engineer, human approves (Recommended)" = 30+ questions and labels under `tests/`, independently reviewed, human approves the set. |
| 6 | 2026-11-10 | Identity abstention policy: "Accept all (Recommended)" = return all candidates above a similarity floor, abstain when more than one clears it, no numeric auto-select threshold, confidence shown as uncalibrated. |
| 7 | 2026-11-10 | S3 Vectors limits: not asked; stays human-manual before any cloud write. Phase 9 is local only. |
| 8 | 2026-11-10 | Guard follow-up diff: "Defer (Recommended)". |
| 9 | 2026-11-10 | Parallel Phase 12: "No parallel; leave uncommitted" = no parallel session; the uncommitted signature line in `phase-08/human-decision.md` stays uncommitted. |
| 10 | 2026-11-11 | Defect 7: "Remove the claim (Recommended)" = unsupported numeric and path claims are removed from the answer and kept only in the verification report. |
| 11 | 2026-11-11 | Defect 6: "Yes, change core (Recommended)" = domain-engineer changes `ClaimVerification.expectedStatus` so EVIDENCE_EXISTS alone is not support; goldens may change. |
| 12 | 2026-11-11 | Benchmark approval: "Not yet, I'll review" = both suites stay PENDING_HUMAN_APPROVAL. |
| 13 | 2026-11-11 | D1: "Store provenance as object (Recommended)" = full per-source provenance lives in the audit body (content), metadata keeps only a minimal run-level provenance; if that still exceeds the cap without a storage/core change, rag-engineer reports BLOCKED-ON OWNER instead of raising the cap. |
| 14 | 2026-11-11 | D2/D3: "Fail closed on any relation/name (Recommended)" = replace the closed word lists with a structural rule: any claim that names a researcher or relates two must have a matching substantive assertion regardless of wording. (Superseded in effect by decision 16, which removed the text gate.) |
| 15 | 2026-11-11 | F2 test relaxation by test-engineer: "Accept". |
| 16 | 2026-11-11 | "Render shown text from assertions (Recommended)" = the answer a user sees is generated deterministically from verified assertions (a template per assertion kind); the model's free text is kept only in the audit and never shown. |
| 17 | 2026-11-11 | "Approve both" = approves the two benchmark suites (known-graph 39, dblp-1k 14) and accepts deviation L3 until the scheduled core change (N1/N2/L3). |

The note in row 14 is the author's reading: STATE records that rag round 4 deleted the structural gate files under decision 16.

Other recorded deviations:
- **VERIFIED but shown WEAKENED** (section 7.6). Agent-reported, accepted by the orchestrator, accepted by the human (decision 17), scheduled. *Phase 10 (2026-11-11): closed in code; the persisted action is now the action shown (section 7.6).*
- **`LABELLED` is unused** (section 7.2). Review #3 accepted this.
- **The model text is persisted by hash only**, although the decision 16 wording says it is "kept only in the audit". In memory and in the report it is kept as text and hash respectively. The persisted audit object holds neither (section 9). Scheduled.

## 14. How to rerun

These are repository commands (`CLAUDE.md`, [agents.md](agents.md) section 16). **The author replayed none of them.** This work order forbids running sbt, so they are UNVERIFIED by the author. The results below are quoted from logs that the orchestrator read (LOG, by line). The full check and the follow-up check are observed in sections 14.1 and 14.2.

| Command | Last observed result |
|---|---|
| `sbt core/test` | `core-fix.log` line 1178: "Tests: succeeded 1151, failed 0, canceled 0", line 1185 `EXIT=0` |
| `sbt storage/test` | `storage.log` line 390: "Tests: succeeded 278, failed 0, canceled 4" (AWS integration tests), line 397 `EXIT=0`. This run predates the core D6 change |
| `sbt rag/test` | `rag-round5.log` line 266: "Tests: succeeded 237, failed 0, canceled 0", line 273 `EXIT=0` |
| `sbt crossModuleTests/test` | `cross-module-round6.log` line 821: "Tests: succeeded 598, failed 0, canceled 0", line 823 "Total time: 585 s", line 824 `EXIT=0` |
| `sbt check` | PASSED. Latest: `check-followup.log` line 3190 "Total time: 1391 s (0:23:11.0)", line 3191 `EXIT=0` (section 14.2). Earlier: `check.log` line 3187 "Total time: 1433 s (0:23:53.0)", last line `EXIT=0` (section 14.1) |

The per-project rows above are the earlier single-project logs. The earlier timestamp check (AUTHOR, `find -newer`, before the full check) found no file under `modules/core`, `modules/storage`, `modules/rag`, `prompts` or `tests` newer than those logs. It was a timestamp check, not a rerun, and it was not repeated after the full check.

### 14.1 Full `sbt check`, observed 2026-11-11 (earlier run, kept as history)

LOG `target/phase9-logs/check.log` (AUTHOR re-read the lines named here with a read-only command, and the orchestrator recorded the same in STATE, "Full `sbt check`"). Run by test-engineer, step g.

| `Tests:` line in the log | Result | Project |
|---|---|---|
| 1185 | `Tests: succeeded 1151, failed 0, canceled 0, ignored 0, pending 0` | core (inferred) |
| 1434 | `Tests: succeeded 150, failed 0, canceled 0, ignored 0, pending 0` | hadoop (inferred) |
| 1554 | `Tests: succeeded 104, failed 0, canceled 0, ignored 0, pending 0` | entityResolution (inferred) |
| 1684 | `Tests: succeeded 67, failed 0, canceled 0, ignored 0, pending 0` | sparkAnalytics (inferred) |
| 2057 | `Tests: succeeded 278, failed 0, canceled 4, ignored 0, pending 0` | storage (inferred). STATE says the 4 canceled are AWS-tagged |
| 2315 | `Tests: succeeded 237, failed 0, canceled 0, ignored 0, pending 0` | rag (inferred) |
| 3132 | `Tests: succeeded 598, failed 0, canceled 0, ignored 0, pending 0` | crossModuleTests (inferred) |
| 3184 | `Tests: succeeded 43, failed 0, canceled 0, ignored 0, pending 0` | datasetValidation (inferred) |

- **Observed:** the eight lines above; line 3186 `[info] markTestRun: wrote <REPO>/.claude/.last-test-run` (the absolute repository path in the quoted log line was redacted to `<REPO>` on 2026-11-18); line 3187 `[success] Total time: 1433 s (0:23:53.0), completed Nov 11, 2026, 1:09:47 PM`; final line `EXIT=0`.
- **Inferred, not printed in those lines:** the project names. The `Tests:` lines carry no project name. The mapping follows log order and matches the counts of the earlier single-project logs (core 1151, storage 278 with 4 canceled, rag 237, crossModuleTests 598) and the Phase 8 check counts for hadoop, entityResolution, sparkAnalytics and datasetValidation (STATE, "Observed facts"). It is UNVERIFIED as a label.
- **Agent-reported (STATE, orchestrator read):** no `[error]` lines; the scalafmt step was incremental (2 sources checked); no sbt JVM was left running; the marker is dated Nov 11 13:09.
- **Limits:** the check runs on fakes and local stores. Nothing was exercised against real AWS or Neptune (STATE). The 4 canceled storage tests are the disabled AWS integration tests, so the Neptune statement text stays UNVERIFIED (section 11, item 2).
### 14.2 Latest full `sbt check`: the follow-up run, observed 2026-11-11

LOG `target/phase9-logs/check-followup.log`, run after the human flipped the two `approval` values and test-engineer changed the two assertions (STATE, "Follow-up"). The author re-read these lines with a read-only `grep -n` in this session.

| `Tests:` line | Result | Project |
|---|---|---|
| 1188 | `Tests: succeeded 1151, failed 0, canceled 0, ignored 0, pending 0` | core (inferred) |
| 1437 | `Tests: succeeded 150, failed 0, canceled 0, ignored 0, pending 0` | hadoop (inferred) |
| 1557 | `Tests: succeeded 104, failed 0, canceled 0, ignored 0, pending 0` | entityResolution (inferred) |
| 1687 | `Tests: succeeded 67, failed 0, canceled 0, ignored 0, pending 0` | sparkAnalytics (inferred) |
| 2060 | `Tests: succeeded 278, failed 0, canceled 4, ignored 0, pending 0` | storage (inferred) |
| 2318 | `Tests: succeeded 237, failed 0, canceled 0, ignored 0, pending 0` | rag (inferred) |
| 3135 | `Tests: succeeded 598, failed 0, canceled 0, ignored 0, pending 0` | crossModuleTests (inferred) |
| 3187 | `Tests: succeeded 43, failed 0, canceled 0, ignored 0, pending 0` | datasetValidation (inferred) |

- Line 3189: `[info] markTestRun: wrote <REPO>/.claude/.last-test-run` (path redacted to `<REPO>` on 2026-11-18)
- Line 3190: `[success] Total time: 1391 s (0:23:11.0), completed Nov 11, 2026, 1:50:17 PM`
- Line 3191: `EXIT=0`
- The project mapping stays inferred, because the log carries no project names. The marker time 13:50 is agent-reported (STATE).

Rules for running them: one sbt JVM at a time, through a launch script under `nohup`, logging to `target/phase9-logs/<name>.log` with a final `EXIT=` line ([agents.md](agents.md) section 16, rules 2 and 3).

## 15. Link check

The relative links in this file were checked with a shell loop on 2026-11-11. The result is in the author's report and is not repeated here as a standing claim.

*Phase 10 (2026-11-11):* the links added in the Phase 10 update (`agent-runs/phase-10/STATE.md`, `services.md`) were checked to exist with the Read and Glob tools. The result is in that author's report.

*Phase 11 (2026-11-11):* the links added in the Phase 11 update (`agent-runs/phase-11/STATE.md`, reports `05`, `07`, `11`, `16`, and `adversarial-testing.md`) and every other relative link target in this file were checked to exist with a shell `[ -e <target> ]` loop (22 distinct targets, 0 missing); no dedicated link-check tool was run.
