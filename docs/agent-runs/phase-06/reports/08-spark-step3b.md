# Report 08: spark-engineer, step 3b (shim removal, jobs 9, 10, 11)

Summarised by the orchestrator from the agent's final report. STATUS BLOCKED-ON domain-engineer (partial): everything implemented except the EXPORT of job 9. Nothing committed. Only `modules/spark` touched.

All figures agent-reported unless stated; conditional on `er-researcher-v1` (UNVALIDATED); DBLP 1k cohort; local[4]; no scaling or timing claim.

## Delivered

- Shim `LegacyEnvelopeGraphBuilder.scala` and the deprecated forwarder deleted. Grep of modules/ and tests/ for the old names is empty (agent-reported).
- `Temporal.scala` (job 9), `SemanticSummaries.scala` (job 10), `GraphExport.scala` (job 11: nodes, AUTHORED and COAUTHORED_WITH edges, Neptune/DynamoDB/S3 Vectors/S3 load manifests, manifests only).
- `sbt -batch check` exit 0. Counts in log order: 745, 150, 99, 50 (spark, was 46), 222, 43; none failed (mapping inferred). Orchestrator has not yet re-run check.

## Real run (default policy, run id run-6a1b2c3d-0009-4000-8000-000000000009, status COMPLETED, no invariant failures)

- 2614 nodes (1614 researchers + 1000 works; topics and institutions 0). 2402 AUTHORED edges, 2161 COAUTHORED_WITH, 4563 edge rows. 4 load manifests.
- 1062 semantic summaries: 120 researcher profiles (top 10 per window by distinct coauthors, 12 non-empty windows), 886 communities, 36 paths, 20 works, 0 topics.
- Temporal: 21 comparable consecutive-year pairs; almost no researcher appears in two consecutive years (2010-2011: 2, 2016-2017: 1, others 0), so deltas are almost all arrivals and departures.
- Audit: 421 sampled rows decoded through the core codec, 0 failures. All `CHECK_*_VIOLATIONS` 0.
- F-C pair not re-run (changes additive, numbers unchanged).

## Blockers and hazards

1. Core lacks a `WindowDelta` record and an `OutputTable` entry for window-pair data. Temporal output is computed and counted but NOT exported.
2. `GRAPH_EDGE_IDS_SHARED_ACROSS_WINDOWS = 441` in the real run: `GraphEdge.edgeId` has no window, so one pair appears with the same id in a yearly table and the since-2015 range table. A Phase 7 loader upserting by edgeId would merge window states. Core change or loader convention needed before Phase 7.
3. Load manifest logical names, embedding dimension 1024, COSINE metric, DynamoDB keys and Neptune `OPENCYPHER_CSV` are PLACEHOLDERS; files are Parquet, Phase 7 must convert. Untested with a loader.
4. Summary profile and work selection are documented criteria, not samples. Determinism not byte-compared across two runs.
5. No venue table (human decision). Label propagation damping unchanged (64 frozen researcher-windows). Heap-hungry test JVM; check takes about 12 minutes.
