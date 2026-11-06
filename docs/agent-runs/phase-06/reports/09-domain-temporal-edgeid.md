# Report 09: domain-engineer, temporal delta contracts and edge-id analysis

Summarised by the orchestrator from the agent's final report. STATUS COMPLETE. Only `modules/core/**` touched. Nothing committed.

## Part A (implemented, additive)

- `WindowDelta` and `WindowPairSummary` records (schema v1), `WindowPresence` (BOTH, PREV_ONLY, NEXT_ONLY), `WindowPairKey` (`<prevWindowId>_<nextWindowId>`, unambiguous because window ids contain no underscore), `OutputTable.TemporalDeltas` and `TemporalSummaries` (pair-scoped). Path: `<root>/analytics/v1/temporal-delta/graph=<g>/pair=<prev>_<next>/run=<id>`.
- `OutputTableRef.windowId` holds the pair key for the two pair tables (no new field, to avoid breaking existing manifest goldens).
- Load manifests: S3 accepts both new tables; Neptune, DynamoDB and S3 Vectors reject them (DynamoDB key design left to storage-engineer).
- Agent-reported checks: `core/test` 785 passed (was 745). First `check` failed `scalafmtCheck`; after `sbt fmt`, `check` exit 0. Counts in log order 785, 150, 99, 50, 222, 43, none failed (mapping inferred). Goldens produced from the Scala fixtures, not independently. Existing goldens unchanged.
- Validator choices beyond the work order: component sizes required per side, Jaccard overlap bounds. Spark may ask to relax.

## Part B (analysis only)

`GraphEdge.edgeId` (`ge:`) hashes edge type, endpoints, policy and supporting record ids; no window. Two windows share an id when the pair's supporting work ids are identical (the 441 in the real run). Options: (a) window-scoped `ge:` id for windowed edge types (breaking for COAUTHORED_WITH id values only; touches `GraphEdge.json`, two StableIdsSpec vectors, spark spec counts, `SharedWireContractSpec`); (a2) new GraphEdge field, schema v2 (not recommended); (b) keep id, composite (edgeId, windowId) in loaders; (c) use `cae:` as the coauthor graph edge identity. Agent recommends (a) before Phase 7 (no loaded data exists).

## Decision

The human replied "all recommended" in the session; the orchestrator is applying (a). Recorded here by the orchestrator, not in `human-decision.md`.
