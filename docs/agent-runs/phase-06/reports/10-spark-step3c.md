# Report 10: spark-engineer, step 3c (temporal export, edge-id update, reruns, driver-collect check)

Summarised by the orchestrator from the agent's final report. STATUS COMPLETE. Nothing committed. Only `modules/spark` touched.

All figures agent-reported unless stated; conditional on `er-researcher-v1` and `er-researcher-v1-noFC` (UNVALIDATED); DBLP 1k cohort; local[4]; no scaling or timing claim.

## Delivered

- Temporal output written as core `WindowDelta` and `WindowPairSummary` per comparable pair (`pair=<prev>_<next>` directory; S3 manifest only, both windows in `windowIds`; Neptune/DynamoDB/S3 Vectors manifests contain no pair table; unit-tested).
- `GRAPH_EDGE_IDS_SHARED_ACROSS_WINDOWS` is now an invariant (0 expected). Obsolete scaladoc replaced. Multi-window test: the same pair with the same works in `yearly-2020` and `range-2019-2020` gets two different edge ids.
- `sbt -batch check` exit 0; counts in log order 786, 150, 99, 50, 222, 43, none failed (mapping inferred). Spark test count unchanged at 50 (assertions added to existing tests). Orchestrator has NOT yet re-run check.

## Real reruns (jobs 1-11, 1k cohort)

- Default: run `run-6a1b2c3d-0010-4000-8000-000000000010`, noFC: `-0011`. Both COMPLETED, no invariant failures. Earlier runs (0003 to 0009) kept; they carry stale COAUTHORED_WITH edge ids and must be regenerated before any Phase 7 use. Run 0005 stays as the failed run.
- Default / noFC: 2614 / 2762 nodes; 2402 / 2402 AUTHORED edges; temporal: 21 / 21 comparable pairs and 3516 / 3819 delta rows; semantic summaries 1062 (default); 467 / 467 audit rows decoded through the core codec, 0 failures; shared edge ids across windows 0 (was 441).
- Agent compared every non-new counter with runs 0007/0008: 85 counters identical for both variants, so the F-C comparison table in report 06 is unchanged.

## Driver-collect self-check (agent grep of modules/spark/src/main)

No `toLocalIterator` or `collectAsList`. Collects are: invariant example ids with `limit(20)`; one-row aggregates; distinct policy/run-id labels (a handful of rows); per-window or per-part-file rows; one summary row per comparable pair; at most `auditSampleSize` (25) sampled audit rows per table. The graph, edge table and iterative-state frames are never collected (only `count()` of change flags). The full file:line table is in the agent's final report. This is a grep-based claim by the implementing agent, not independent evidence; the reviewer and test-engineer are to check it.

## Open

- Temporal results on this sample are mostly arrivals and departures (very few researchers span consecutive years); not meaningful change measures.
- Label propagation damping (64 / 102 frozen researcher-windows) unchanged. Load-manifest names, 1024 dimension and DynamoDB keys remain placeholders.
- Format hook defect and junk dirs unchanged. Guard D8 false positives on two commands (re-run with literal paths).
