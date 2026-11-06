# Report 07: test-engineer, migration off the envelope API (S12 part 1)

Summarised by the orchestrator from the agent's final report. STATUS COMPLETE. Nothing committed. Only `tests/**` touched.

## Delivered

- `tests/contracts/HadoopExportContractSpec.scala` and `tests/integration/BoundedDoiEnrichmentIntegrationSpec.scala` migrated to the bare-J09 Spark API. New helper `tests/contracts/SparkConsumerSupport.scala` and `tests/resources/logback-test.xml`.
- Two obsolete tests removed (envelope-wrapped consumer, "OBSERVED interface gap"); replaced by 8 new ones: real Hadoop J01-J09 export reads with 0 rejects and manifest agreement; AnalyticsRun over the real export (raw pair occurrences equal Hadoop J08, nothing unmapped, edges equal distinct pairs, COMPLETED); manifest refusals (missing manifest, missing part, lost line, wrong family, wrong version); corrupted line counted not dropped; assignments under another identity policy refused; S05 envelope lines rejected.
- Grep of `tests/` for `LegacyEnvelopeGraphBuilder`, `fromJsonLines`, `GraphBuildConfig`, `GraphBuildResult`: empty (agent-reported). The shim can now be deleted by spark-engineer.

## Agent-reported validation

Final `sbt -batch check` exit 0 (856 s). Counts in log order: 745, 150, 99, 46, 222 (was 214), 43; none failed or ignored. Intermediate runs failed on test-side defects (Scala 3 keyword `export`, missing import, stale `.crc` sidecars, wrong message and counter-key text, OOM from Spark DEBUG logging in the forked JVM) and are fixed in test files.

## Observed discrepancy, for a decision

The legacy `DblpMapReduce` accepts 5 works / 13 mentions (rejects 2) on the DBLP sample; the J01-J09 chain exports 7 works / 14 mentions / 6 teams from the same file. Not investigated. Orchestrator/human to decide whether the legacy job and J01 are meant to disagree.

## Open

- The old Spark half no longer consumes `BoundedLinkageRunner` output, so the linkage-envelope-to-Spark link is no longer exercised.
- Contract-test ER stand-in is one researcher per normalized name; its edge-count equality holds because `exact-v1` is also one id per normalized name on this data.
- Several full AnalyticsRuns in one forked test JVM are heap-hungry. Heap setting is build-engineer's decision.
- Remaining S12 work (known graphs, adversarial cases, provenance survival, no-driver-collect) not started.
