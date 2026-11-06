# Report 11: test-engineer, S12 part 2 (adversarial and cross-module tests for Spark)

Summarised by the orchestrator from the agent's final report. STATUS COMPLETE. Nothing committed. Only `tests/**` touched; no production file changed; no production defect found.

## Agent-reported validation

`sbt -batch check` exit 0 (1256 s). Counts in log order 786, 150, 99, 50, 274 (was 222), 43; none failed, cancelled or ignored (mapping inferred). 52 new tests, about 6.7 minutes added to `check` (estimate). Orchestrator's own run: see `command-output.md`.

## New files (tests/)

`contracts/RealPipeline.scala` (shared helper: real Hadoop J01/J07/J08/J09, real `ResolveMain` with `adjudication=none`, real `AnalyticsRun`; inputs `sample` = checked-in 7-work DBLP file, and `rich` = a 10-work synthetic file the agent wrote to exercise merges, an ORCID pair, suffix names, a 12-author team and a solo author), `ErToSparkContractSpec` (10), `ProvenanceSurvivalContractSpec` (8), `SparkToLoadManifestContractSpec` (8), `SparkNoDriverCollectSpec` (5), `adversarial/AdversarialSparkInputSpec` (15), `adversarial/SparkAlgorithmOracleSpec` (6).

## What was shown (agent-reported)

- ER to Spark: one assignment per mention; every non-null decisionId resolves; Spark `matchDecisionId` equals `ClusterAssignment.referenceId`; both `md:` and `asg:` branches exercised on `rich` (31 assignments, 12 with a decision, 5 merged clusters). The 7-work sample yields no ER decisions, so only the `asg:` branch.
- Provenance: sampled audit (deterministic stride, at most 150 rows per table). Edges to works to mentions to researchers resolve; metrics equal an independent plain-Scala recompute; semantic-summary source ids exist in Spark's own tables.
- Adversarial: `er-researcher-v2` end to end; self-pairs, duplicate candidates, two spellings, 40-author team (780 edges, coreness 39), singleton, undated work, empty window, refused rerun, mention without assignment reported as an invariant failure.
- Oracles: components, k-core, BFS distances and tie-break, path lengths and label-propagation conservation match plain Scala union-find, peeling and BFS on 16 graphs.
- Manifests: table counts equal Parquet counts; temporal tables only in the S3 manifest; COAUTHORED_WITH ids distinct across windows (75 pairs in `rich` share supporting works across windows and still have distinct ids).
- No-driver-collect: static allow-list check plus a runtime listener guard. The agent re-derived 43 collect/head call sites by grep: no unlisted collect. `AnalyticsRun:120, 131, 144` (`distinct()` collects) are bounded by input values, not by a constant. The runtime guard is plan-shape based; the byte-size assertions are coarse at this scale.

## Findings for the owners

1. Aggregate Spark tables (components, summaries, communities, bridges, paths, temporal) carry only snapshot-level provenance (`j09-export:<hadoop run>`), not record-level source ids. The chain to source records resolves through ids and is tested. CLAUDE.md says every graph element and claim carries provenance back to the source record. Human decision needed whether snapshot-level suffices.
2. A refused rerun does the full computation before failing at the first write.
3. Not covered: real CONFLICT/UNRESOLVED decisions reaching Spark (Spark consumes assignments only; `adjudication=none` produced none); F-C variant `noFC` in tests; real 10k/50k cohorts.
4. Guard/format environment: `format-scala.sh` junk directories (including empty copies of test files under `modules/*/tests/`), a shared scratchpad overwritten by same-named logs, guard D8 false positive. Not bypassed.
