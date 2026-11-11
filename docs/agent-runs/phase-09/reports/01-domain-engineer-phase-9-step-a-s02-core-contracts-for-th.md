# Report 01: domain-engineer

Source: final SubagentHandback report of subagent run, verbatim, assembled by the orchestrator (2026-11-11). Model output, not a human statement. Reports in this run: 1 handback(s) from this run; the last is shown.

Timestamp (UTC): 2026-11-11T05:31:46.304Z

---

STATUS: COMPLETE
OWNER: domain-engineer
WORK ORDER: Phase 9 step a (S02 core contracts for the S10 runtime agents). Delivered human decisions 1, 2, 3, 4 and 6 from docs/agent-runs/phase-09/STATE.md: an `LlmPort` with output-validation and bounded-retry helpers, the missing runtime contract records, `ResearcherDirectoryPort`, eight new `GraphQueryName` cases with typed parameter and result records, golden files, and module contract tests. I ran only `sbt core/test` and the core format checks. Nothing was committed or pushed.

FILES CREATED:
- /Users/roserobot456/Projects/scholar_chain/modules/core/src/main/scala/scholarchain/core/model/RuntimeAgents.scala
- /Users/roserobot456/Projects/scholar_chain/modules/core/src/main/scala/scholarchain/core/ports/LlmPort.scala
- /Users/roserobot456/Projects/scholar_chain/modules/core/src/main/scala/scholarchain/core/ports/ResearcherDirectoryPort.scala
- /Users/roserobot456/Projects/scholar_chain/modules/core/src/main/scala/scholarchain/core/ports/GraphQueries.scala
- /Users/roserobot456/Projects/scholar_chain/modules/core/src/test/scala/scholarchain/core/RuntimeAgentContractSpec.scala (36 tests)
- /Users/roserobot456/Projects/scholar_chain/modules/core/src/test/scala/scholarchain/core/RuntimeGraphQuerySpec.scala (16 tests)
- Golden files in /Users/roserobot456/Projects/scholar_chain/modules/core/src/test/resources/golden/v1/: PromptVersionRecord.json, ResearcherResolution-ambiguous.json, ResearcherResolution-resolved.json, VerificationReport.json, QueryAudit.json
- Not committed, under target/ (git-ignored):
  - /Users/roserobot456/Projects/scholar_chain/target/phase9-logs/run-core-test.sh and run-core-fmt.sh (launch scripts)
  - core.log and core-fmt.log in the same folder
  - /Users/roserobot456/Projects/scholar_chain/target/phase9-golden/*.json (the generator output)
- Created and then deleted: a temporary generator test, modules/core/src/test/scala/scholarchain/core/Phase9GoldenDump.scala. It wrote the five golden candidates to target/phase9-golden. I reviewed them, wrote them into resources with the Write tool, checked with `cmp` that each pair is byte-identical (all 5 printed "identical"), and deleted the generator with a single-file `rm` before the final run.

FILES MODIFIED:
- modules/core/src/main/scala/scholarchain/core/ports/GraphStorePort.scala:
  - The `GraphParamSpec` doc and the `GraphQueryName` enum doc changed (flagged for code review).
  - The `GraphRead` doc changed.
  - `GraphParamSpec` gained 3 fields with defaults.
  - Added 8 enum cases, plus `isRuntimeQuery`, `maxRows`, `GraphQueryName.RuntimeMaxRows = 1000` and `RuntimeQueries`.
  - `GraphRead.of` gained constraint, row-bound and window-pair checks.
  - `GraphRow` gained `decimal` and `flag`.
- modules/core/src/main/scala/scholarchain/core/model/Enums.scala: added SchemaFamily cases `PromptVersionRecordV`, `ResearcherResolutionV`, `VerificationReportV` and `QueryAuditV`, all at 1 / {1}. Added a doc comment on `VerificationStatus.Contradicted` (decision 2). No wire change.
- modules/core/src/test/scala/scholarchain/core/Fixtures.scala: added a Phase 9 fixture section.
- modules/core/src/test/scala/scholarchain/core/TestSupport.scala: added 5 WireCases.

New types and ports:
- **model/RuntimeAgents.scala**
  - Enums: `AgentRole` (10 roles), `LlmProviderKind`, `ResolutionStatus` (RESOLVED, AMBIGUOUS, NOT_FOUND), `AbstainReason`, `ConfidenceCalibration` (UNCALIBRATED, CALIBRATED), `ClaimCheckKind` (10 kinds), `CheckOutcome`, `ClaimAction` (KEPT, WEAKENED, LABELLED, REMOVED), `QueryOutcome`, `LlmCallOutcome`.
  - Objects: `VerificationVocabulary` (CONTRADICTED is the spec's CONFLICTING) and `LlmLimits` (8192 output tokens, 3 attempts, 256 KiB data, 65536 output chars).
  - Nested records: `LlmModelRef`, `LlmCallRecord`, `CoauthorContext`, `ResearcherCandidate` (with `fromResearcher` and `ordering`), `ClaimCheck`, `ClaimVerification` (with `expectedStatus`, `permittedActions` and `create`).
  - Top-level wire records:
    - `PromptVersionRecord`: pins the prompt and output-schema texts by hash, and holds `untrustedDataFields`, `maxOutputTokens` and `maxAttempts`.
    - `ResearcherResolution`: the `decide` method applies decision 6.
    - `VerificationReport`: `statusCounts` and `againstBundle`.
    - `QueryAudit`: `answerHashOf`, `totalInputTokens` and `totalOutputTokens`.
- **ports/LlmPort.scala**
  - The `LlmPort` trait: `model`, and `complete(LlmRequest): Either[LlmError, LlmCompletion]`.
  - `LlmRequest.of` (private constructor) refuses any instructions whose textHash is not the prompt's `promptHash`. All per-call content travels in a canonical `data` JSON object.
  - Also `LlmCompletion`, `LlmError`, `LlmFinishReason` and `OutputRejection` (8 reasons, each with a retryable flag).
  - `StructuredOutput.parse`: accepts exactly one strict JSON object, refuses unknown keys, and applies an optional call-specific rule.
  - `StructuredOutput.run`: retries within `prompt.maxAttempts`; a final error, REFUSED or MODEL_MISMATCH is never retried. `StructuredCall.callRecords` produces the audit records.
- **ports/ResearcherDirectoryPort.scala**
  - `ResearcherDirectoryPort`: `directoryVersion`, `lookup(ResearcherNameQuery)` and `candidate(id, policy)`.
  - `ResearcherNameQuery.of`: limit at most 50, floor in [0, 1], bounded term.
  - `ResearcherLookupResult` with a validator.
- **ports/GraphQueries.scala**
  - `RankingMetrics`, `BridgeRankingMeasure`, `GraphColumnSpec` and the sealed `TypedGraphQuery[R]` (`read` and `decode`).
  - Typed queries: RankResearchersQuery, CommunityMembersQuery, CommunitySummaryQuery, CrossCommunityEdgesQuery, BridgeRankingQuery, ComponentOfResearcherQuery, ComponentSummaryQuery, TemporalComparisonQuery.
  - Typed rows: RankedResearcherRow, CommunityMemberRow, CommunitySummaryRow, CrossCommunityTieRow, BridgeRankingRow, ComponentRow, ComponentSummaryRow, TemporalComparisonRow.
  - `GraphQueries.columns`, the `allowedFor(QueryOperation)` allowlist, `isAllowed` and `ListDelimiter = " "`.

GraphQueryName additions. Every one is read-only, has at most 1000 rows, and has every parameter constrained:
1. RANK_RESEARCHERS_BY_METRIC(windowId: window ID, metric: allowlist of PUBLICATION_COUNT, DISTINCT_COAUTHOR_COUNT, TOTAL_COAUTHOR_OCCURRENCES, WEIGHTED_DEGREE, AVERAGE_COAUTHORS_PER_PAPER, MAXIMUM_COAUTHORS_ON_ONE_PAPER, CORENESS). Order: value descending, then researcherId.
2. COMMUNITY_MEMBERS(communityId: cm ID, windowId). Order: researcherId ascending.
3. COMMUNITY_SUMMARY_BY_ID(communityId, windowId). At most 1 row.
4. CROSS_COMMUNITY_EDGES_OF_COMMUNITY(communityId, windowId). Order: totalJointPublications descending, then neighbourCommunityId.
5. BRIDGE_RANKING(windowId, measure: allowlist of PARTICIPATION_COEFFICIENT, CROSS_COMMUNITY_DEGREE, DISTINCT_COMMUNITIES_CONNECTED, APPROXIMATE_BETWEENNESS). The row also carries degree. Order: value descending, then researcherId.
6. COMPONENT_OF_RESEARCHER(researcherId: researcher ID, windowId). At most 1 row.
7. COMPONENT_SUMMARY_BY_WINDOW(windowId). At most 1 row. This is my reading of "component lookup" beside item 6; please review it.
8. TEMPORAL_METRIC_COMPARISON(researcherId, previousWindowId, nextWindowId). `GraphRead.of` requires the previous window to end before the next one starts. At most 1 row.

COMMANDS RUN:
- Before each sbt run: `ps -axo pid,command | grep "[j]ava.*sbt"`. Each time it printed nothing (`ps-exit=1`).
- `nohup bash .../target/phase9-logs/run-core-test.sh`, which runs `sbt --batch core/test`. Run 1, with the generator present and no goldens, was expected to fail. Run 2 is the final run.
- `nohup bash .../target/phase9-logs/run-core-fmt.sh`, which runs `sbt --batch core/scalafmtCheck core/Test/scalafmtCheck`.
- `cmp` on the 5 goldens, the single-file `rm` of the generator, and greps of the call sites.
- I did not run any `core/scalafmtOnly` by hand. The PostToolUse formatter hook ran after every write, and the check below confirms the result.

TEST RESULTS (observed in core.log):
- Run 1 (expected failure): `Tests: succeeded 1045, failed 53` and `EXIT=1`. The only failing suite was `scholarchain.core.WireFormatSpec`: the cases for the not-yet-written goldens failed, and so did the canonical-form test that reads every golden. No compile errors and no `[warn]` lines.
- Run 2 (final), which ran after the generator was removed:
```
[info] Total number of tests run: 1149
[info] Suites: completed 14, aborted 0
[info] Tests: succeeded 1149, failed 0, canceled 0, ignored 0, pending 0
[info] All tests passed.
EXIT=0
```
- Run 2 suite counts: RuntimeAgentContractSpec 36 and RuntimeGraphQuerySpec 16, counted from the log. Grepping run 2 for `[error]` and `[warn]` found nothing.

VALIDATION RESULTS (core-fmt.log):
```
[info] scalafmt: Checking 6 Scala sources (.../modules/core)...
[success] Total time: 2 s
[info] scalafmt: Checking 4 Scala sources (.../modules/core)...
[success] Total time: 0 s
EXIT=0
```
`grep -c "formatted properly"` printed 0, so no "isn't formatted properly" line.

ASSUMPTIONS:
- Every change is additive on the wire:
  - New schema families and new enum values.
  - No existing field, wire name or golden changed. All the old goldens still pass byte for byte.
  - `GraphParamSpec` gained fields with defaults. This is source-compatible for construction. I found no pattern match on it outside core.
- `PromptVersionRecord` carries no Provenance, like `RunManifest` and `AdjudicationModelOutput`. It is a hash-pinned version record of repository content and bears no claim. Adding a SourceType for prompts would have touched exhaustive matches in other modules. Every claim-bearing new record does carry Provenance and has the provenance wire tests: ResearcherResolution, its candidates, VerificationReport and QueryAudit.
- The runtime graph rows carry `sourceRunId` instead of a Provenance. rag builds the EvidenceItem provenance from it (row, then run, then SparkRunManifest, following the existing snapshot-level rule).
- Decision 6 is enforced in the record validator. Any stored resolution that picks one of several candidates is refused. The similarity floor is a parameter, not a core constant.
- A ClaimVerification status is derived from its checks, and only a VERIFIED claim may be KEPT.

RISKS (downstream modules affected):
- **storage (breaks until step b).** `NeptuneStatements.readStatement` matches exhaustively on GraphQueryName. With the 8 new cases it has no branch for them: at least a non-exhaustive-match compile warning, and certainly a runtime MatchError for the new names. Affected call sites:
  - modules/storage/src/main/scala/scholarchain/storage/neptune/NeptuneStatements.scala:108 (readStatement) and :202-203 (allStatements iterates GraphQueryName.values).
  - NeptuneGraphStore.scala:66 and :71 (`read` of a new query).
  - The test NeptuneSpec.scala:199 ("every statement binds its values as parameters") and :208-209 ("every parameter a named query declares appears in its statement") will fail.
  - FakeNeptunedataClient.scala:72, :99 and :126 match only Phase 7 ids, so they are unaffected but have no fake for the new queries.
  - `sbt storage/test` and the full `sbt check` will fail until storage-engineer adds the 8 templates and the fake support. I did not run storage; this is read from the code.
- **storage also implements `ResearcherDirectoryPort`.** Its similarity function is unspecified beyond [0, 1]. Choosing it is close to entity-match policy, so review is advised.
- The Neptune graph model stores no community, bridge, component or window-delta data today. storage must decide where these rows come from (the Phase 6 export tables).
- **rag** must use `LlmRequest.of`, `StructuredOutput`, the typed queries and `GraphQueries.allowedFor`. The allowlist is a reviewed core default; if rag needs a different mapping, that is a core change.
- **tests/contracts:** no exhaustive matches on the changed enums were found.
- `ShortestCoauthorPath.maxHops` and the other Phase 7 parameters are still unconstrained, which keeps their behaviour unchanged. Bounding them would be a later behaviour change.
- The enum doc changes in GraphStorePort.scala need code review.

MANUAL ACTION REQUIRED: none.
BLOCKED-ON OWNER: none.
BLOCKED-ON EVIDENCE: none. I changed Scala sources and ran only `sbt core/test`, so SubagentStop may block on the stale `.claude/.last-test-run`. That block is expected under rule 16.6. Its text had not appeared when I wrote this report. I did not write the marker.
NEXT GATE: step b (storage-engineer: Neptune templates and fakes for the 8 queries, and a local `ResearcherDirectoryPort`; `sbt storage/test`). After that: code-reviewer (S13) on this diff, including the GraphQueryName doc changes and the allowlist. Then the single full `sbt check` by the phase's last owner.
