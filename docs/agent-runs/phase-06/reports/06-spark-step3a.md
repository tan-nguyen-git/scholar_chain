# Report 06: spark-engineer, step 3a (real runs, jobs 5, 6, 7)

Summarised by the orchestrator from the agent's final report. STATUS COMPLETE for step 3a; step 3b not started. Nothing committed. Only `modules/spark` touched.

All figures below are agent-reported unless stated. All are conditional on the identity policies `er-researcher-v1` and `er-researcher-v1-noFC`, which are UNVALIDATED. DBLP 1k cohort only (1000 works, 2402 mentions, years 1997-2018), local[4]. No scaling or timing claim.

## Validation

`sbt -batch check` exit 0 (agent log `target/spark-check.log`). Counts in log order 745, 150, 99, 46, 214, 43, none failed (mapping inferred). Spark tests 46 (was 36). Orchestrator has NOT yet re-run check independently.

## Real runs (commands in the agent's report; outputs under gitignored `target/phase6-spark/`)

- Jobs 1-4, 8: default run `run-6a1b2c3d-0003`, noFC run `-0004`, both COMPLETED, no invariant failures.
- Jobs 1-8: run `-0005` (default) finished COMPLETED_WITH_INVARIANT_FAILURES (`COMMUNITIES_NOT_CONVERGED`). FAILED RUN, kept under `target/phase6-spark/dblp-1000-s3`. After the fix: `-0007` default and `-0008` noFC COMPLETED, no invariant failures.
- Input checks: PAIR_UNMAPPED 0, PAIR_SELF_DROPPED 0, PAIR_OCCURRENCES_RAW 1996 = DISTINCT 1996, MENTIONS_WITHOUT_ASSIGNMENT 0.

## F-C comparison (input to the human's F-C decision, not a recommendation)

| | default | noFC |
|---|---|---|
| researchers | 1614 | 1762 |
| merged researchers | 378 | 352 |
| edges, sum over windows | 2161 | 2177 |
| edges, range 2015-2018 | 441 | 443 |
| components, range 2015-2018 | 160 | 195 |
| largest-component fraction, range 2015-2018 | 0.02 | 0.02 |
| max coreness | identical in every window | identical |
| distinct coauthors C max, range 2015-2018 | 8 | 5 |
| communities (run 7 / 8) | 886 | 1045 |
| cross-community edges | 83 | 76 |
| researcher-windows damped in label propagation | 64 of 2282 | 102 of 2472 |

Per-window rows are in the agent's report. Removing F-C accepts raises researcher and component counts, lowers the largest-component fraction in most windows (1997: 0.22 to 0.11; 2013: 0.20 to 0.13), and lowers C max in most windows. Largest-component fractions are small because the 1k cohort is a work sample. Singletons are 0 in every window (every researcher-window has at least one coauthor).

## Jobs 5, 6, 7

- Paths: 36 / 34 seeded pairs, all FOUND within the 6-hop bound, 0 rejected. All seeded pairs are in one component by construction, so this says nothing about cross-component or long-path behaviour on real data. Fixtures cover FOUND, NO_PATH_WITHIN_BOUND, DIFFERENT_COMPONENTS and tie-break determinism. 333 / 319 path-length estimates (5 sampled sources per component of size >= 3, 20-hop cap).
- Communities: seeded semi-synchronous label propagation, 18 rounds, with a self-vote and oscillation damping (a researcher freezes after 8 changes). Damping is a pragmatic termination guarantee, not a principled community property.
- Bridge measures: crossCommunityDegree, distinctCommunitiesConnected, participationCoefficient. No betweenness (not budgeted, stated in the AlgorithmSpec). Hand-checked fixture values: bridge endpoints have participation 0.375.

## Defects found and fixed (all tested)

1. `Dataset.checkpoint` kept the replaced plan's size statistics, which compounded over rounds and hung or exhausted memory in the optimizer. Fixed with `Lineage.cut` (checkpoint then rebuild from the RDD).
2. Path trace-back loop did not cut lineage. Fixed.
3. Label propagation oscillated, then failed to converge on real data (the failed run above). Fixed with a self-vote and damping.

## Graph-correctness counts (all 0 violations in runs 0003, 0004, 0007, 0008)

Referential integrity, duplicate edge ids, pair order, window validity, provenance on edges, edge support by resolved teams, component conservation, same-component endpoints, k-core local certificate, community conservation, edge accounting, bridge handshake, and a sampled Parquet audit through the core codec (196 rows in run 0003, 0 failures). The audit is a sample.

## Open

- Legacy envelope shim still present; test-engineer must migrate `tests/contracts/HadoopExportContractSpec.scala` and `tests/integration/BoundedDoiEnrichmentIntegrationSpec.scala`.
- Step 3b (temporal deltas, semantic summaries, load manifests) not done.
- No label propagation seed comparison; no modularity or community-quality check.
- Guard D8 false positives on two Bash commands; re-run with literal paths. `format-scala.sh` defect and junk dirs `modules/spark/{datasets,modules,tests}` unchanged.
- EMR run: BLOCKED-ON infra-engineer and the human, not started.
