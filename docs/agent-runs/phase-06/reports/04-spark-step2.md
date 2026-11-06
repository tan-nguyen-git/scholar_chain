# Report 04: spark-engineer, step 2 (J1, J2, J3, J4, J8, run manifest)

Summarised by the orchestrator from the agent's final report. STATUS BLOCKED-ON (code and tests complete; real-data run blocked on hadoop-engineer). Nothing committed. No build, docs, tests, hadoop or entity-resolution files touched.

## Delivered (modules/spark)

Bare J09 reader with ExportManifest verification; J1 canonical tables; J2 coauthor edges (remap by `(workId, position)` to ER researcher id, self-pairs dropped and counted, canonical order, aggregation per window); J3 metrics P, C, T, A, M (+ work ids), W; J4 connected components (min-label propagation, checkpoint per round, cap 100 with converged flag); J8 k-core (h-index iteration); Parquet writer in the core layout; SparkRunManifest; `AnalyticsMain` CLI; counters and `CHECK_*_VIOLATIONS` invariants.

## Agent-reported validation

`sbt -batch check` final exit 0 (first full run failed with 8 compile errors in tests/, fixed by a shim). Counts in log order: 745, 150, 99, 36 (spark, was 2), 214, 43, none failed or ignored (mapping inferred). Spark tests: ExportReader 9, CanonicalTables 4, CoauthorGraphBuilder 7, GraphAlgorithms 8, AnalyticsRun 8.

Hand-checkable fixture (9 works, 27 mentions, 18 researchers, windows yearly 2019 to 2021 plus range 2019-2021): edges per window 3, 5, 34, 37; yearly-2020 5 components, largest fraction 0.3, 1 singleton; coreness maps per window asserted; raw pair occurrences 44, distinct work-pair 42, one self-pair dropped. Fixture data only, local[2]. No timing or scaling claim.

## Open

1. Shim: `LegacyEnvelopeGraphBuilder` plus a deprecated forwarder remain because `tests/contracts/HadoopExportContractSpec.scala` and `tests/integration/BoundedDoiEnrichmentIntegrationSpec.scala` still call the old API. test-engineer must migrate them, then spark-engineer deletes the shim. Human/orchestrator to accept the shim meanwhile.
2. No J09 export exists for the 1k cohort. hadoop-engineer must produce it (need: same cohort file, dataset dblp, version 2026-11-01, six families with `_manifest.json`).
3. VENUES table not produced (no venue family in J09). Decision needed.
4. Windows with identical year intervals collide on edge id (refused by config; core change would lift it).
5. Hadoop emits no pairs above `maxTeamSize`, so edges, components and k-core use candidate pairs only (documented gap; C and M use resolved teams).
6. `ResearcherMetrics` has no identityPolicyVersion; policy is in the path, manifest and graph policy id.
7. Provenance for aggregate records is snapshot-level (`j09-export:<hadoop run id>`).
8. Scratch logs referenced by the agent: `target/spark-check.log`, `target/spark-run.log`, `target/spark-test.log`.
9. `format-scala.sh` defect left empty junk dirs `modules/spark/{datasets,modules,tests}`; not deleted.
