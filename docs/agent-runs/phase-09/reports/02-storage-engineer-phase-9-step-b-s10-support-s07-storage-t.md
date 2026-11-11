# Report 02: storage-engineer

Source: final SubagentHandback report of subagent run, verbatim, assembled by the orchestrator (2026-11-11). Model output, not a human statement. Reports in this run: 1 handback(s) from this run; the last is shown.

Timestamp (UTC): 2026-11-11T05:49:46.122Z

---

I've finished step b. `storage/test` passes and the storage format checks are clean. Nothing in core was edited, no full `sbt check` was run, and the test marker was not written.

STATUS: COMPLETE
OWNER: storage-engineer
WORK ORDER: Phase 9 step b (S10 support; S07 storage templates and local adapters). Neptune templates for the 8 new runtime queries, local fake support, a local `ResearcherDirectoryPort`, and the `EmbeddingRunLedger.scala:34` comment fix. Writes stayed in `modules/storage/**`, apart from the launch script under `target/`.

FILES CREATED:
- /Users/roserobot456/Projects/scholar_chain/modules/storage/src/main/scala/scholarchain/storage/runtime/AnalyticsReadModel.scala: `AnalyticsTables` and `AnalyticsReadModel` (in-memory answers for the 8 runtime queries).
- /Users/roserobot456/Projects/scholar_chain/modules/storage/src/main/scala/scholarchain/storage/runtime/AnalyticsExport.scala: reads the export tables for one run (run-scope checked, decoded through core codecs, rejections counted).
- /Users/roserobot456/Projects/scholar_chain/modules/storage/src/main/scala/scholarchain/storage/runtime/LocalAnalyticsGraphStore.scala: a local `GraphStorePort`. The 8 runtime queries go to the read model; other reads and upserts go to an optional delegate, and are refused when there is none.
- /Users/roserobot456/Projects/scholar_chain/modules/storage/src/main/scala/scholarchain/storage/directory/NameSimilarity.scala: the similarity function, version `name-token-dice-v1`.
- /Users/roserobot456/Projects/scholar_chain/modules/storage/src/main/scala/scholarchain/storage/directory/LocalResearcherDirectory.scala: the local `ResearcherDirectoryPort`.
- /Users/roserobot456/Projects/scholar_chain/modules/storage/src/test/scala/scholarchain/storage/runtime/KnownGraph.scala: a small hand-checkable graph (5 researchers, 2 communities, 1 component; values listed in its scaladoc).
- /Users/roserobot456/Projects/scholar_chain/modules/storage/src/test/scala/scholarchain/storage/runtime/RuntimeGraphQueriesSpec.scala (26 tests)
- /Users/roserobot456/Projects/scholar_chain/modules/storage/src/test/scala/scholarchain/storage/runtime/RuntimeExportSpec.scala (4 tests; cancels if the DBLP 1k export is absent)
- /Users/roserobot456/Projects/scholar_chain/modules/storage/src/test/scala/scholarchain/storage/directory/ResearcherDirectorySpec.scala (17 tests)
- /Users/roserobot456/Projects/scholar_chain/target/phase9-logs/run-storage-test.sh (launch script)

FILES MODIFIED:
- `neptune/NeptuneStatements.scala`: the exhaustive match now covers the 8 runtime queries.
  - Each template has a marker and matches one projection label on bound parameters only.
  - The RETURN columns are generated from core `GraphQueries.columns(query)`, so they always equal the declared columns.
  - Ordering is the declared order (for example `ORDER BY value DESC, researcherId ASC`), and every template ends with `LIMIT $limit`.
  - Metric and measure names are bound (`metric: $metric`, `measure: $measure`). The projection holds one node per value, so nothing is interpolated and no per-value statement is needed.
- `neptune/NeptuneGraphModel.scala`: new `RuntimeProjection` with 8 labels (`ResearcherMetricValue`, `CommunityMember`, `CommunitySummary`, `CommunityTie`, `BridgeMeasureValue`, `ResearcherComponent`, `ComponentSummary`, `WindowDelta`). The upsert path cannot write them, because `isKnownNodeLabel` accepts only core `NodeType` values.
- `neptune/NeptuneGraphStore.scala`: runtime queries now ask for one row beyond the bound, return at most `limit` rows, and set `truncated` only when more rows existed. The 8 Phase 7 queries keep their existing rule (a full page counts as truncated).
- `embedding/EmbeddingRunLedger.scala`: comment only. The old text said the row is "written once"; it now says the row is first written at revision 1, a SUCCEEDED row is never replaced, and a FAILED row can be superseded.
- `test/.../fakes/FakeNeptunedataClient.scala`: new `analytics: Option[AnalyticsReadModel]` and dispatch for the 8 runtime statement IDs. It answers from the read model using the bound parameters and the bound `$limit`. A runtime statement sent while `analytics` is unset fails the test.

COMMANDS RUN:
- `ps -axo pid,command | grep "[j]ava.*sbt"`: no output, so no sbt was running.
- `nohup bash target/phase9-logs/run-storage-test.sh`, which runs `sbt --batch "storage/test" "storage/scalafmtCheck" "storage/Test/scalafmtCheck"` and logs to /Users/roserobot456/Projects/scholar_chain/target/phase9-logs/storage.log.
- Log polled with grep. `git status --short modules/storage` and `git diff --stat modules/storage` run read-only.

TEST RESULTS (observed in storage.log):
```
[info] Total number of tests run: 278
[info] Suites: completed 18, aborted 0
[info] Tests: succeeded 278, failed 0, canceled 4, ignored 0, pending 0
[info] All tests passed.
[success] Total time: 24 s, completed Nov 10, 2026, 11:48:09 PM
[info] scalafmt: Checking 9 Scala sources (/Users/roserobot456/Projects/scholar_chain/modules/storage)...
[success] Total time: 1 s, completed Nov 10, 2026, 11:48:10 PM
[info] scalafmt: Checking 5 Scala sources (/Users/roserobot456/Projects/scholar_chain/modules/storage)...
[success] Total time: 0 s, completed Nov 10, 2026, 11:48:11 PM
EXIT=0
```
- The 4 canceled tests are the AWS integration tests, which are off by default.
- `grep -c "isn't formatted"` on the log returns 0.
- The two generic tests named in the work order now pass in NeptuneSpec: "every statement binds its values as parameters and interpolates no literal" and "every parameter a named query declares appears in its statement".
- Compile warnings: only 2 unused-import warnings in `FakeNeptunedataClient.scala` (`CollectionConverters`, `Document`). Both imports are already in HEAD; my edit did not add them.

VALIDATION RESULTS (observed `info` lines from RuntimeExportSpec on the Phase 8 DBLP 1k export, run-8d1e2f3a-0301-4000-8000-000000000301):

| Table | References | Rows read | Rows rejected |
|---|---|---|---|
| RESEARCHER_METRICS | 23 | 2282 | 0 |
| COMPONENTS | 23 | 805 | 0 |
| COMPONENT_SUMMARIES | 23 | 23 | 0 |
| COMMUNITY_MEMBERSHIPS | 23 | 2282 | 0 |
| COMMUNITY_SUMMARIES | 23 | 886 | 0 |
| CROSS_COMMUNITY_EDGES | 23 | 83 | 0 |
| BRIDGE_MEASURES | 23 | 2282 | 0 |
| TEMPORAL_DELTAS | 21 | 3516 | 0 |
| CANONICAL_RESEARCHERS | 1 | 1614 | 0 |
| AUTHORSHIPS | 1 | 2402 | 0 |
| Total | | 16175 | 0 |

- Read model: `windows=23, window pairs=14, diagnostics=(BRIDGE_ROWS_WITHOUT_BETWEENNESS,2282), (METRICS_WITHOUT_COMPONENT,0), (METRICS_WITHOUT_CORENESS,0)`. So no bridge row in this export has a sampled betweenness, and an APPROXIMATE_BETWEENNESS ranking is empty on it.
- `544 typed runtime reads compared through Neptune-over-fake and the local store`: identical results both ways, all decoded by the core typed queries.
- Directory: `1614 researchers from 1614 rows, 2402 authorships; 25 display-name lookups at floor 0.8, 0 returned more than one candidate; diagnostics=(AUTHORSHIPS_WITHOUT_RESEARCHER,0)`.
- All counts are local and in-memory. They say nothing about any AWS service.

Where the rows come from (decided here). Nothing is computed from the graph and nothing is invented; a row exists only when its source row is in the export:

| Query | Source table |
|---|---|
| RANK_RESEARCHERS_BY_METRIC | RESEARCHER_METRICS (stored value; window from the record's years; CORENESS only where present) |
| COMMUNITY_MEMBERS | COMMUNITY_MEMBERSHIPS |
| COMMUNITY_SUMMARY_BY_ID | COMMUNITY_SUMMARIES (method and version from its algorithm spec) |
| CROSS_COMMUNITY_EDGES_OF_COMMUNITY | CROSS_COMMUNITY_EDGES, seen from either side (the boundary counts swap with the side) |
| BRIDGE_RANKING | BRIDGE_MEASURES (APPROXIMATE_BETWEENNESS only where present; degree carried beside the measure) |
| COMPONENT_OF_RESEARCHER | RESEARCHER_METRICS `componentId` joined to COMPONENTS of the same window; a missing component gives no row and is counted in a diagnostic |
| COMPONENT_SUMMARY_BY_WINDOW | COMPONENT_SUMMARIES |
| TEMPORAL_METRIC_COMPARISON | TEMPORAL_DELTAS |

Every row's `sourceRunId` is its source record's `provenance.pipelineRunId`. The model refuses to build on an invalid record, on mixed graph or identity policies, on a duplicated row identity, or on a derived row that fails its core validator.

The similarity function (NameSimilarity, `name-token-dice-v1`):
- Normalisation: NFKD, combining marks dropped, lower-cased (root locale), split on anything that is not a letter or digit.
- Matching: tokens are compared as multisets, order ignored. Exact token matches count 1. A one-letter initial matched to a longer token that starts with it counts 0.5; the term's initials are matched first, then the variant's.
- Score: Dice, `2*sum/(|T|+|V|)`, in [0, 1]. It is 1 exactly when the token multisets are equal, and 0 when either side has no token.
- Lookup: a candidate is returned only when its score is above 0 and at least the floor, so a name sharing no token is never a candidate, even at floor 0. Candidates are sorted by the core `ResearcherCandidate.ordering`; `truncated` is set when more than `limit` cleared the floor. The term is compared only as data. The directory never chooses a candidate.
- Each candidate carries:
  - source identifiers: `externalIds` plus the accepted `orcid`;
  - affiliations: the distinct institution IDs from the researcher's authorships;
  - coauthor context: up to 10 researchers by distinct joint works counted from authorships, so overlapping windows are not double-counted;
  - identity confidence: `resolutionConfidence`, marked `UNCALIBRATED`.
- Tests cover namesakes (AMBIGUOUS through `ResearcherResolution.decide`), no match (NOT_FOUND), the truncated case (CANDIDATES_TRUNCATED), policy isolation, and a hostile term.

ASSUMPTIONS (not observed):
- The Neptune runtime statement text is UNVERIFIED against a real Neptune. The fake dispatches on the statement marker and parameters; it does not parse openCypher or hold projection nodes.
- No loader writes the `RuntimeProjection` labels yet. Until one exists, Neptune has no data for these 8 queries, and only the local path (`LocalAnalyticsGraphStore` over `AnalyticsReadModel`) has data.
- For the ID tie-breaks I assume every stored ID is ASCII, so the engine's string order matches core's unsigned UTF-8 order. If it does not, core's decoder refuses the rows; they are not silently misordered.
- `candidate(id, policy)` returns `nameSimilarity = 1.0` and `matchedVariant = displayName`, because no name is compared on an ID lookup. This is documented in the scaladoc.

RISKS:
- Nobody has reviewed the projection schema (labels and properties) yet; code-reviewer should look at it in step e.
- The Phase 7 queries still flag a full page as truncated, even when exactly `limit` rows exist. Only the 8 runtime queries were changed to look ahead one row.
- No bridge row in the export has a betweenness value, so APPROXIMATE_BETWEENNESS rankings are empty on the DBLP 1k data.
- Directory affiliations are institution IDs, not names.
- Every identity is conditional on the untuned `er-researcher-v1` policy. The directory exercise shows the lookup works, not that the identities are right.
- No rag or spark import was added. Tests in `tests/` can use these classes, because `crossModuleTests` depends on storage `test->test`.

MANUAL ACTION REQUIRED:
- Schedule a reviewed loader (storage) that projects the analytic tables into Neptune under `RuntimeProjection`, and a cloud realisation of the directory (infra item, decision 3). Both are deferred, not done.
- SubagentStop: per section 16.6 I expect the stale-marker block, because I changed Scala sources and ran only `storage/test`. It fires after this hand-off, so I cannot quote its text here; the orchestrator should record it.

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: step c (rag-engineer) consumes `GraphStorePort` and `ResearcherDirectoryPort` through core only; then step e code review of these storage files, then the single full `sbt check` in step g.
