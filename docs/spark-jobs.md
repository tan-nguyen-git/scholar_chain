# Spark jobs reference (stage S06, Phase 6)

Status: DRAFT for the Phase 6 human approval gate. Written 2026-11-05 and last revised 2026-11-06 (revision 4) on branch `main`, base commit `ac129cb`. The Phase 6 work is UNCOMMITTED in the working tree (`git status` shows modified and untracked files under `modules/core`, `modules/entity-resolution`, `modules/spark`, `tests/` and `docs/`), so every statement below describes the working tree, not a commit. Re-date this file when Phase 6 is committed.

Revision 2 (2026-11-05, S19 part 3): this revision applies the text the owners handed over after code review 1. The review-1 findings are recorded in [`agent-runs/phase-06/review-findings.md`](agent-runs/phase-06/review-findings.md) and the repairs in [`agent-runs/phase-06/repairs.md`](agent-runs/phase-06/repairs.md). Every claim taken from those two files was re-checked against the current working tree by grep before it was written here; the code changed after revision 1 of this document (findings F3, F4, F5, F8, F9, F11), and the sections below describe the code as it now stands. Review-1 findings whose owner is not spark-engineer (F1, F2, F6, F7, F10, F12) are not described here; F7 and review-1 F2 are in [entity-resolution.md](entity-resolution.md).

Revision 3 (2026-11-05, S19 part 4): code review 2 reviewed the review-1 repairs and recorded fourteen new findings (N1 to N14, in the same `review-findings.md`). Three of them are against this document: **N1/N12 and N10**. This revision applies spark-engineer's review-2 repairs (N1, N2, N3, N4, N6, N8, N9) and corrects what this document claimed:

| Review-2 finding | What this document said in revision 2 | What it says now |
|---|---|---|
| N1 | the run "fails rather than write outputs" without an ER run link, backed by a "hard self-check" on the manifest entry | the self-check is GONE (it was tautological and was removed). The guarantee is now two REFUSALS before job 1 (sections 2.2, 2.8) |
| N2 | the manifest could name the Hadoop export run as the ER producer through a fallback | the fallback is gone (sections 2.2, 2.8) |
| N8 | a RESIDUAL self-contradicting sentence at `PathJobs.scala:158` | the sentence is repaired; the note is deleted (sections 2.1, 13) |
| N9 | the bounded collects are bounded "by construction" | bounded by a preceding counting pass, not by the call's own shape (section 2.5) |
| N4 | tracked frames are released "at the end of the run" | released in a `finally`, so on the failure path too — for every frame that outlives its job. Revision 3 added: "FOUR IN-JOB ITERATION FRAMES ARE STILL NOT COVERED on the failure path". SUPERSEDED IN REVISION 4: all four are now tracked (section 2.6) |
| N6 | the damping threshold was documented but its firing path untested | the threshold predicate is unit-tested across its boundary (sections 6.3, 8.13) |
| N10 | "the same key means the same code, configuration ... hence the same outputs" | that inference is WRONG and is replaced by a caveat with the observed counterexample (section 2.7) |
| N12 | the post-repair `sbt check` was "Not yet run" | the orchestrator has since observed it; quoted in section 12.1. Revision 3 added that a FURTHER check after the review-2 repairs was still due. SUPERSEDED IN REVISION 4: the orchestrator observed two more checks, both EXIT=0 (section 12.1) |

Every claim taken from `review-findings.md` or `repairs.md` was re-checked against the current working tree by grep before it was written here: `modules/spark` changed again after revision 2. Review-2 findings whose owner is not spark-engineer or documentation-engineer (N5 entity-resolution-engineer, N7 test-engineer, N13 human architect, N14 none) are not described here.

Revision 4 (2026-11-06, S19 part 5): code review 3 returned APPROVE WITH FINDINGS and named this document as the only blocking owner, with five items (R1 to R5) in this file. The cause of R1 to R4 is that revision 3 was written BEFORE a final spark-engineer round and before domain-engineer rewrote the core reproducibility-key scaladoc. The author re-verified every item against the working tree by grep on 2026-11-06 before writing, and re-read the run manifests on disk. Subsequent working-tree update (2026-11-06): spark-engineer addressed R6-R8; post-change `sbt -batch check` passed (exit 0, 1319 seconds / 21:59; all tests passed, dataset validation 43/43, no failures). Fresh evidence-based S13 review returned **APPROVE WITH FINDINGS**: it found no defect in R6-R8 and approves those repairs for closure based on the supplied source and tests. Caveat: the reviewer did not independently trace every cleanup/output path. Phase-level R9, historical R11 and the bounded EMR requirement remain open. R10 is now measured for one local 1k run only; it does not establish large-scale or EMR performance.

| Review-3 item | What this document said in revision 3 | What it says now |
|---|---|---|
| R1 (medium, the only overclaim about code) | the soft check `ER_RUN_LINK_MISSING` is live and reports 0 violations; the `CHECK_*` population "stays at 68" | the check was DELETED in the final round. It could only ever report zero violations, so it advertised a check that did not exist. Only the counter `ER_RUNS` remains, and the `CHECK_*` population is **67**, read from two post-deletion run manifests the reviewer did not have (sections 2.2, 2.8, 4, 10, 11.1) |
| R2 (stale) | "FOUR IN-JOB ITERATION FRAMES ARE STILL NOT COVERED on the failure path", quoting an `AnalyticsRun.scala` line-74 sentence | all four are now `track`ed; the quoted sentence no longer exists. The narrower R6 wording was updated by spark-engineer, full check passed (exit 0, 1319 seconds / 21:59; all tests passed, dataset validation 43/43, no failures); fresh S13 review found no defect in R6-R8 and approved closure based on supplied source/tests, though it did not independently trace every cleanup/output path (section 2.6) |
| R3 (stale) | an OPEN disagreement with the core `SparkRunManifest` scaladoc, quoting "Reproducible means: the same `reproducibilityKey` (same code, ...) yields the same outputs" | RESOLVED by domain-engineer. That text is gone; core now carries the corrected statement. The N10 caveat of this document is unchanged and still correct (section 2.7) |
| R4 (stale) | the post-review-2 `sbt check` was NOT YET RUN and no result was claimed | SUPERSEDED: the orchestrator observed `sbt -batch check` EXIT=0 twice, the second on the exact tree review 3 read (section 12.1) |
| R5 (cosmetic) | every `AnalyticsRun.scala` line citation, and several others, drifted 3 to 5 lines | re-derived by grep on 2026-11-06. Identifiers were all correct; only numbers moved |

Review-3 findings whose owner is NOT this document are tracked here with current status, not silently dropped. The spark-engineer updated the source for R6-R8; post-change `sbt -batch check` passed (exit 0, 1319 seconds / 21:59; all tests passed, dataset validation 43/43, no failures). Fresh evidence-based S13 review returned **APPROVE WITH FINDINGS**: it found no defect in R6-R8 and approves those repairs for closure based on the supplied source and tests. Caveat: the reviewer did not independently trace every cleanup/output path. Phase-level R9, historical R11 and the bounded EMR requirement remain open; R10 is measured only for the local 1k run. Section 13 records their status and evidence.

Author: documentation-engineer (S19 parts 2, 3, 4 and 5). The author did NOT run `sbt`, any Spark job, or any test in any revision. How each statement was established:

| Mark | Meaning |
|---|---|
| SOURCE | read in `modules/spark/src/main/scala/scholarchain/spark/*.scala` or `modules/core/.../model/Analytics.scala` and `Loading.scala` by the author, and names confirmed by grep |
| AGENT-REPORTED | a number or claim from `docs/agent-runs/phase-06/reports/NN-*.md` (summaries of the implementing agents' final reports). NOT independently replayed by the author |
| MANIFEST-READ | the author opened the gitignored run manifest `_spark-manifest.json` under `target/phase6-spark/` and read a value. This confirms that the file says so. It is not a replay of the run |
| UNVERIFIED | could not be checked against the source or an artifact |

**Phase 11 note (2026-11-11, documentation-engineer).** Only section 8 gained two items (14 and 15): the entity-resolution flags that Spark does not see (G2-1) and the checkpoint cost finding B7. The Spark module itself was not changed in Phase 11. The Phase 11 changes elsewhere are still UNCOMMITTED, and the human gate is open. *Updated 2026-11-11 (step g2):* the phase's one full `sbt check` has passed: LOG `target/phase11-logs/check.log` line 3818 `EXIT=0`, line 3816 "Total time: 1611 s (0:26:51.0)"; nine `Tests:` lines, all `failed 0`, 2990 succeeded, 4 canceled. Its sparkAnalytics line is line 1771 "Tests: succeeded 67, failed 0, canceled 0, ignored 0, pending 0", the Phase 10 count (project inferred from the `build.sbt` run order; [adversarial-testing.md](adversarial-testing.md) section 3.3). Nothing ran on EMR. No review verdict is final: the repair reviews were APPROVE WITH FINDINGS by reading, and the step e2 test tightening was not reviewed. The author ran no sbt. Phase 11 test and coverage report: [adversarial-testing.md](adversarial-testing.md).

Related documents: [Hadoop jobs](hadoop-jobs.md) (the J09 export Spark reads), [Entity resolution](entity-resolution.md) (the cluster assignments Spark reads), [agent system rules](agents.md).

## 1. The condition that applies to every number in this document

Every output of the Spark run is conditional on the entity-resolution policy `er-researcher-v1`, which is UNTUNED and UNVALIDATED (SOURCE: the `AlgorithmSpec` limitation strings of every algorithm say "Conditional on the unvalidated identity policy"; AGENT-REPORTED: `reports/03`, `06`). Concretely:

- No human gold labels exist. The Phase 5 labelled evaluation has not run (`docs/agent-runs/phase-06/prompt.md` section 1). The 420-item review queue exists but is unlabelled.
- The graph metrics here (edges, components, communities, k-core, paths, bridge measures, temporal deltas) are NOT validated against identity ground truth. A wrongly merged researcher can join two real components; a wrongly split one fragments a real collaborator.
- Finding F-C is OPEN (human decision pending). F-C is the entity-resolution rule that accepts equal suffix-less DBLP person labels at confidence 1.0 without verification. It directly affects over-merge risk in these cohorts. Section 11 shows the with/without comparison as an input to the human's decision. It is not a recommendation, and this document does not decide F-C. F-B and F-F are also still open (`reports/03`).
- The graph-correctness counts in section 10 test the graph against its own inputs (integrity, support, duplicates). They say nothing about whether the researchers are the right people. Do not read them as entity-resolution quality, and do not quote an entity-resolution number next to them.
- Every Spark output carries the identity policy version (a row field where the record has one, the `graph=<graphPolicyVersion>` path segment, and the run manifest). Spark refuses an assignment file whose records carry a different policy (SOURCE: `AnalyticsRun`, `IllegalStateException` "cluster assignments carry identity policy ..."). The policy label `er-researcher-v1-noFC` is a distinct policy, so its outputs live under a different `graph=` directory.

## 2. Run model

### 2.1 Jobs and files

One call to `AnalyticsRun.run` executes all eleven jobs in one Spark application and writes one run manifest (SOURCE). All windows are processed together: the window id is part of every join and group key, so there is no per-window loop.

| Job | Name | Scala object (file in `modules/spark/src/main/scala/scholarchain/spark/`) |
|---|---|---|
| J1 | Canonical researcher, work and authorship tables | `CanonicalTables` (`CanonicalTables.scala`) |
| J2 | Temporal weighted coauthorship graph | `CoauthorGraphBuilder` (`CoauthorGraphBuilder.scala`) |
| J3 | Per researcher and window metrics P, C, T, A, M, W | `CollaborationMetrics` (`CollaborationMetrics.scala`) |
| J4 | Connected components | `ConnectedComponents`, `GraphTables` (`GraphAnalytics.scala`) |
| J5 | Bounded path evidence and path-length estimates | `PathJobs`, `Bfs` (`PathJobs.scala`) |
| J6 | Communities | `Communities` (`Communities.scala`) |
| J7 | Bridge measures | `Bridges` (`Communities.scala`) |
| J8 | K-core | `KCore` (`GraphAnalytics.scala`) |
| J9 | Temporal analysis | `Temporal`, `TemporalTables` (`Temporal.scala`) |
| J10 | Semantic-context preparation | `SemanticSummaries` (`SemanticSummaries.scala`) |
| J11 | Graph export and load manifests | `GraphExport` (`GraphExport.scala`) |

Support: `ExportReader` (input verification), `OutputWriter` (Parquet writer and audit), `RunSupport.scala` (`RunContext` counters and invariants, `Prov`, `RecordRows`, `Lineage`), `Schemas.scala` (Spark schemas of the core records), `AnalyticsConfig.scala`, `AnalyticsMain` (command line), `RunReport` (per-window summary from a written run).

Execution order inside `AnalyticsRun.run` (SOURCE): J1, J2, J3 base, J4, J8, component records, J6, J7, J5, metrics assembly, k-core summaries, J9, J10, J11, per-window counters, Parquet writes, load manifests, sampled audit, run manifest.

R6-R8 from review 3 were updated by spark-engineer and the S13 reviewer found no defect in those repairs, approving them for closure based on the supplied source and tests. The reviewer did not independently trace every cleanup/output path. Post-change `sbt -batch check` passed (exit 0, 1319 seconds / 21:59; all tests passed, dataset validation 43/43, no failures). Phase-level R9, historical R11 and the bounded EMR requirement remain open. R10 is now measured for one local 1k run only; it does not establish large-scale or EMR performance. The items reviews 1 and 2 named are repaired. Review-1 finding F11 was repaired by spark-engineer and the author re-checked it by grep. The "step 2: jobs 1, 2, 3, 4 and 8" text is gone from the `AnalyticsRun` scaladoc (`grep -rn "step 2" modules/spark/src/main` returns nothing), and `ConnectedComponents`, `Communities`, `Bfs` and `PathJobs` now describe `Lineage.cut` as "an eager `Dataset.checkpoint` ... then rebuilt from the checkpointed RDD" (section 2.6), as does the `AlgorithmSpec` `lineage` parameter in a new run manifest (MANIFEST-READ, run 0014: `"lineage": "Lineage.cut every round (eager Dataset.checkpoint, then rebuilt from the checkpointed RDD)"`; run 0010 still carries the old "eager Dataset.checkpoint every round"). The residual that revision 2 of this document reported to spark-engineer, a sentence at `PathJobs.scala` line 158 that contradicted itself ("Only the tiny pair table is ever collected (never: the pair table stays a DataFrame)"), was repaired as review-2 finding N8. Verified by the author with `sed -n '150,160p' modules/spark/src/main/scala/scholarchain/spark/PathJobs.scala`, which now reads "No table is collected; only the `limit(20)` example rows of an invariant failure reach the driver." That agrees with the code's behaviour as described in sections 2.5 and 4.5. The author did not edit code.

### 2.2 Inputs and schema versions

All record schemas below are `schemaVersion` 1 (SOURCE: `SchemaFamily` in `Enums.scala` lists `current = 1`, `supported = Set(1)` for every family; the temporal families are v1 per `reports/09`). A line whose schema version the core codec does not support is rejected and counted, never guessed.

| Input | Record | Source | Read by |
|---|---|---|---|
| J09 family `work` | `WorkRecord` v1 | Hadoop J09 | `ExportReader` |
| J09 family `author-mention` | `AuthorMention` v1 | Hadoop J09 | `ExportReader` |
| J09 family `team` | `PublicationTeam` v1 | Hadoop J09 | `ExportReader` (counted and listed in the manifest; the jobs use the resolved teams computed in J3, not this table) |
| J09 family `pair-candidate` | `CoauthorPairCandidate` v1 | Hadoop J09 | `ExportReader`, J2 |
| J09 family `topic` | `Topic` v1 | Hadoop J09 | `ExportReader` |
| J09 family `institution` | `Institution` v1 | Hadoop J09 | `ExportReader` |
| `cluster-assignments.jsonl` | `ClusterAssignment` v1 | entity-resolution `ResolveMain` | `ExportReader.readJsonl` |

Export layout read (SOURCE, `AnalyticsConfig` scaladoc): `<root>/export/v1/<family>/dataset=<datasetId>/snapshot=<datasetVersion>/run=<runId>/`, bare core records plus `_manifest.json` per family. Details of the producer are in [hadoop-jobs.md section 8](hadoop-jobs.md).

Verification before any record is used (SOURCE, `ExportReader`): the family directory must hold a valid `_manifest.json` (otherwise `IllegalStateException`, "incomplete export"); the manifest must name the requested family and dataset snapshot; every part file the manifest counts must exist; the lines read per part file must equal `partitionRecordCounts(i)`. Any mismatch throws. Undecodable lines are counted, up to 20 reasons are kept, and each family's reject count becomes the invariant `INPUT_LINES_REJECTED_<family>`.

The assignment file has no manifest. It is cross-checked instead, and THREE of the four checks are REFUSALS: the run throws before job 1 and before any output is written (SOURCE: `AnalyticsRun.scala` lines 132-173, re-read by the author on 2026-11-06 after the final spark round).

| Condition | What happens |
|---|---|
| its records carry an identity policy other than the configured one | REFUSAL, `IllegalStateException` "cluster assignments carry identity policy ..., the run is configured for ..." (line 137) |
| the file holds NO VALID RECORD | REFUSAL, `IllegalStateException` "... holds no valid record ...: refusing to run, because every mention would become its own researcher" (line 156). This is the artifact a loudly-failed entity-resolution run leaves behind (review-2 finding N3): without the refusal Spark would complete and invent a one-mention researcher per mention at confidence 0.0 |
| NO ER RUN ID can be read from it | REFUSAL, `IllegalStateException` "no entity-resolution run id could be read from ...: refusing to run, because the run manifest could not link the outputs to an ER run" (line 168). The code marks this throw DEFENSIVE and explains why it cannot fire for valid records: core's `Provenance` validator requires a non-blank `pipelineRunId` on every record, so the run-id set can be empty only when the frame is empty, which the previous refusal already caught. It is kept so that the run id is never fabricated and so that an empty list gives an explanation rather than an index error (`AnalyticsRun.scala` lines 162-166, read by the author) |
| the file comes from MORE THAN ONE ER run | counted, not refused: the invariant `ASSIGNMENTS_FROM_MULTIPLE_RUNS` fires and the first run id in sorted order becomes the manifest's `producerRunId` |

Both the policy set and the run-id set are read through `boundedLabels`, so at most 8 distinct values are collected (section 2.5). Past those refusals, `ER_RUNS` records how many ER run ids were found (1 in runs 0016, 0017, 0018 and 0019: MANIFEST-READ).

`ER_RUN_LINK_MISSING` IS GONE (review-3 finding R1). Revisions 2 and 3 of this document described a soft check of that name as live. It was deleted in the final spark round, and the author verified the deletion on 2026-11-06: `grep -rn "ER_RUN_LINK_MISSING" modules/spark/` returns nothing, and the only surviving ER-RUN-LINK counter in the module is `ctx.count("ER_RUNS", erRuns.size.toLong)` at `AnalyticsRun.scala` line 173. (Three other counters describe the cluster-assignment input and are untouched by the deletion: `INPUT_RECORDS_CLUSTER_ASSIGNMENT` at line 123, `INPUT_LINES_REJECTED_CLUSTER_ASSIGNMENT` at lines 124-129 and `ASSIGNMENTS_FROM_MULTIPLE_RUNS` at lines 145-150, the last of which is the fourth row of the table above.) The deletion is the right outcome, not a loss of coverage: the check tested a value that the refusal above had already guaranteed, so it could only ever report zero violations, and reporting it advertised a check that did not exist. Do not read `CHECK_ER_RUN_LINK_MISSING_VIOLATIONS` in the older manifests as a live guarantee; the guarantee is the refusal.

Note on sequence: the refusals come after the input FRAMES are read and counted (that is how the run learns the file is empty or carries no run id) and before job 1, so before any output table, load manifest or run manifest is written. This document does NOT claim that the run refuses to read its inputs.

R8 (review 3) is updated in the current Spark source: its scaladoc now says assignment refusals happen after input frames have been read and their counts and identity labels inspected, and before output writes. This document's statement above remains the accurate order. The post-change `sbt -batch check` passed (exit 0, 1319 seconds / 21:59; all tests passed, dataset validation 43/43, no failures). S13 found no defect in R8 and approved the R6-R8 repairs for closure, with the caveat that it did not independently trace every cleanup/output path.

Spark does not import `hadoop` or `entityResolution` module code and never reparses raw data (SOURCE: `ExportReader` scaladoc; module rules in `CLAUDE.md`).

### 2.3 Windows

Windows are explicit closed year intervals (SOURCE: `Windows.plan`, core `TimeWindow`). `Windows.plan(yearlyFrom, yearlyTo, sinceYear)` produces one yearly snapshot per year (`year-<y>`) plus, if `since=` is given and not after `yearlyTo`, one closed range `since-<sinceYear>` covering `sinceYear..yearlyTo`. An open-ended request is resolved to an explicit end year, so no output has an open window.

- Inclusion rule for every window: `year-in-closed-range-undated-excluded-v1`. A work is in a window if its year lies in `[startYear, endYear]`. A work with no year is in no window (counted as `AUTHORSHIPS_WITHOUT_YEAR`).
- A work is evaluated once for each window that contains its year, so a yearly window and an overlapping range window both see it.
- Two windows with the same start and end year are refused by `AnalyticsConfig`, because a `CoauthorEdge` id is a function of the pair, the years and the policy only (see section 8, window-scoped edge ids).
- The window table `(windowId, startYear, endYear)` is the only broadcast table (section 2.5).

### 2.4 Output layout

SOURCE: `SparkOutput.tableDir` in `Loading.scala` and the `OutputWriter` scaladoc.

```text
<out>/analytics/v1/<table dir>/graph=<graphPolicyVersion>[/window=<windowId>]/run=<runId>/part-*.parquet
<out>/analytics/v1/<table dir>/graph=<graphPolicyVersion>/pair=<prevWindowId>_<nextWindowId>/run=<runId>/   (temporal tables only)
<out>/analytics/v1/_run/graph=<graphPolicyVersion>/run=<runId>/_spark-manifest.json
<out>/analytics/v1/_load/graph=<graphPolicyVersion>/run=<runId>/<target>-load-manifest.json
<out>/analytics/v1/_state/graph=<graphPolicyVersion>/run=<runId>/checkpoint     (default checkpoint directory)
```

- Format: Parquet. `<table dir>` values: `work`, `researcher`, `authorship`, `institution`, `topic`, `node`, `edge`, `coauthor-edge`, `researcher-metrics`, `component`, `component-summary`, `community-membership`, `community-summary`, `cross-community-edge`, `bridge-measure`, `k-core-summary`, `path-evidence`, `path-length-estimate`, `semantic-summary`, `temporal-delta`, `temporal-summary` (SOURCE: `OutputTable` enum; `venue` exists in the enum and is not produced).
- Partition columns: NONE. The window, the graph policy and the run id are directory segments, not Spark `partitionBy` columns, because `partitionBy` cannot make the run id the last segment. `OutputTableRef.partitionColumns` is therefore empty (SOURCE).
- Write mode is `errorifexists`: a rerun with the same run id fails instead of overwriting. The row count is read back from the written Parquet (`OUTPUT_COUNT_MISMATCH_<table>` if it differs).
- The path carries ONLY the graph policy, not the identity policy, so `graphPolicyVersion` must embed the identity policy or two policies would write into one directory tree. `AnalyticsConfig.validatePolicies()` therefore requires `graphPolicyVersion` to equal `graph-v1-<identityPolicyVersion>` or to end with `-<identityPolicyVersion>`, and refuses any other value (SOURCE: `AnalyticsConfig.scala` lines 101-109). It is called at the start of `AnalyticsRun.run` (line 91) and in the CLI (`AnalyticsMain` line 68), before any input is read, and NOT in the `AnalyticsConfig` constructor: a constructor-level refusal would break `tests/contracts/SparkNoDriverCollectSpec.scala`, which builds a config positionally with graph policy `"g"` and identity policy `"p"` (review-1 finding F5; the test file belongs to test-engineer, `repairs.md`).
- Deviation from the spec's recommended layout (spec after line 2275: `s3://scholarchain-graph/nodes/type=researcher/run_id=...`, `metrics/type=.../window=.../run_id=...`): the implemented layout is the core `SparkOutput` layout above, with a `graph=` policy segment and `run=` last. It also has no `type=` partition for nodes and edges: node and edge types are columns inside one `node` and one `edge` table. Whether the spec layout is required at Phase 7 is a decision for storage-engineer and the human. UNVERIFIED against any loader (none exists).
- Local runs write to a local filesystem path. The S3 bucket names in the spec are not used by Spark; `LoadNames` holds placeholder logical names (section 9.11).

### 2.5 Partitioning, shuffles, joins and driver memory, run-wide

SOURCE: `AnalyticsRun` scaladoc and the per-job scaladoc.

- Shuffle partitions: `spark.sql.shuffle.partitions` is set only if `shufflePartitions=` is passed; otherwise the Spark default applies. The recorded 1k runs passed `shufflePartitions=8` (AGENT-REPORTED, `agent-runs/phase-06/command-output.md`, "Spark local runs"; the value is not part of `configDigest`, see 2.7). Adaptive query execution is left at the Spark default. No `repartition` is called anywhere; the only partition operation is the output `coalesce`. The run used eight shuffle partitions but did not tune that value; it is not an EMR recommendation. The EMR setting remains UNVERIFIED (section 13).
- Output files per table: `coalesce(ceil(rows / rowsPerOutputFile))`, at least 1; `rowsPerOutputFile` defaults to 500000. A coalesce adds no shuffle. The 1k-cohort window tables are one file each (`partitionCount` 1 in the manifest, MANIFEST-READ for `WORKS` in run 0010).
- Broadcast: only the tiny window table is broadcast explicitly (`broadcast(windows)`). The edge table, authorship and team tables are never broadcast. J1's joins are shuffle joins with nothing broadcast by design; Spark's adaptive execution may still choose a broadcast by its own size estimate and the code does not rely on that.
- Driver memory: no table is collected, so the driver need does not grow with the graph (SOURCE claim by the code's authors). What reaches the driver, from a grep of `modules/spark/src/main` by the author: manifests and per-part-file line counts (a handful of rows per family); up to 20 example ids per invariant; one-row aggregates (`sum`, `count`); the distinct identity-policy labels, entity-resolution run ids and pair-candidate policy labels of the inputs; per-window or per-status grouped counts; one row per comparable window pair; and up to `auditSampleSize` (default 25) rows per output table for the audit.
- Every one of those collects is bounded (review-1 finding F9, repaired; the wording corrected for review-2 finding N9; SOURCE re-checked by the author). The three label collects in `AnalyticsRun` (lines 132, 141 and 174, for identity policies, ER run ids and pair-candidate policies) go through `boundedLabels` (`AnalyticsRun.scala` lines 768-775), which takes the distinct COUNT first as a one-row aggregate and throws above `MaxLabels = 8` ("`$distinctCount distinct $what, expected at most $MaxLabels; refusing to collect them`"), so the collect that follows returns at most 8 rows. FOR THESE THREE SITES THE BOUND COMES FROM THE PRECEDING COUNT, NOT FROM THE CALL'S OWN SHAPE: `boundedLabels` makes two separate passes over the same input (`df.distinct().count()`, then `df.distinct().collect()`), and the bound holds because that input is immutable between the two passes. The scaladoc now says the same ("so the collect below is bounded by the preceding count (not by its own shape; the two passes see the same immutable input)"). The other bounds ARE by construction: `limit(20)` example rows per invariant check, one row per window, per status or per part file, and at most 25 audit rows per table. The author found no `toLocalIterator` and no `collectAsList`. The graph, edge table and iterative-state frames are never collected: the iterative loops only call `count()` on a change flag. This is a grep result, not a memory measurement. `reports/10` makes the same claim (AGENT-REPORTED, "grep-based claim by the implementing agent"), and code review 1 reports the same from reading every collect in `modules/spark/src/main`: "no graph, edge or iterative-state frame collected", "no complete-graph driver collect" (`review-findings.md`; a read-only review, nothing was run). No driver heap size has been sized for any dataset.
- Each stage's driver and executor memory for the full data (50k-record DBLP cohort and above) is UNVERIFIED: nothing larger than the 1k cohort has been run (section 11).
- **R10 measured for one local bounded run (run 0021); this does not establish EMR or large-scale performance.** Orchestrator-inspected manifest and event summary for DBLP 1k, Spark 4.1.1, `master=local[4]`, `shufflePartitions=8`, identity policy `er-researcher-v1`:

| Measure | Run 0021 result |
|---|---:|
| Input works; author mentions/authorships; researchers | 1,000; 2,402 / 2,402; 1,614 |
| Window-scoped coauthor-edge rows | 2,161 across 23 windows (yearly snapshots plus overlapping range; rows can represent the same researcher pair in multiple windows) |
| Manifest status and invariants | `COMPLETED`; `invariantFailures=[]`; every `CHECK_*` counter is zero |
| Reconstructed stage DAG | 9,405 distinct nodes; 6,523 parent links; longest dependency depth 11; 0 unresolved parent IDs |
| Jobs, stages and partitions/tasks | 3,149 jobs started / ended; 3,150 submitted / 3,150 completed stage attempts; 4,998 scheduled partitions and 4,998 successful task attempts |
| Shuffle read | 122,745,093 bytes; 1,007,238 records |
| Shuffle write | 43,766,735 bytes; 425,300 records |
| Application / stage / executor time | 150,714 ms application elapsed; 83,149 ms summed stage duration (498 ms max); 66,715 ms executor runtime; 52,052,000,000 ns executor CPU; 2,075 ms GC |
| Spill | 0 memory bytes; 0 disk bytes |

The DAG is reconstructed from `SparkListenerJobStart` stage metadata and enriched with submitted/completed stage events; every referenced parent ID was present. Partition totals sum the task counts in submitted stage metadata; observed task attempts are from task-end events. Shuffle bytes/records sum Spark task-end metrics; application and stage durations follow the definitions in `event-summary.json`. These are measurements of a single local 1k run, not distributed scaling results. The 3,570,285,985-byte event log remains under ignored `target/phase6-spark-eventlogs/run-6a1b2c3d-0021-4000-8000-000000000021/eventlog_v2_local-1793979665262/`; the compact summary is `target/phase6-spark-event-metrics/run-6a1b2c3d-0021-4000-8000-000000000021/event-summary.json`. The event log is not copied into documentation.

The manifest records `codeVersion=sha256-ef402f791c07f5a3f59cbe81f96697813b78d8ed6ee16ebf41b1552bf4cabcc0`. The companion `target/phase6-spark-event-metrics/run-6a1b2c3d-0021-4000-8000-000000000021/source-sha256.list` is a sorted list of 110 `<SHA-256>  <relative-path>` entries; SHA-256 of the complete list file (verified with `shasum -a 256`) matches the `codeVersion` suffix. The list covers 14 core and 17 Spark main-source files, build inputs, and 73 generated files under `project/target` (including streams and class outputs). This is a bounded source/build fingerprint, not a clean Git-tree or artifact digest: it includes generated state and omits tests, docs, Hadoop source, and entity-resolution source. It cannot establish the precise tree that produced historical runs 0018/0019, so R11 remains open. R10 is closed for the requested DAG, partition/task, shuffle, timing and spill measurements on run 0021 only. The bounded local run does not close the separate EMR gate or demonstrate performance at larger dataset sizes.

### 2.6 Caching and lineage cutting

- Persisted frames use `MEMORY_AND_DISK`. Every frame that OUTLIVES ITS OWN JOB is registered with the run context and released in a `finally`, so those frames are unpersisted ON THE FAILURE PATH TOO (review-1 finding F3, repaired; narrowed by review-2 finding N4 and then repaired; SOURCE re-checked by the author on 2026-11-06). Two registration mechanisms, both in `RunSupport.scala` lines 50-85:
  - `RunContext.track(df)` for a frame: it is unpersisted by `releaseTracked()`. Sites found by grep: the four job results in `AnalyticsRun.scala` (`cc.result` line 216, `core.result` line 248, `lpa.result` line 301, `comm.members` line 322), the six `PathJobs` frames (lines 297, 301, 320, 353, 381, 527), the `Communities` cross-community edge frame (lines 274-275) and the `GraphTables` component frame (`GraphAnalytics.scala` lines 254-255).
  - `RunContext.onRelease(() => ...)` for a job result that owns several frames: `canon.release()` (line 200), `graph.release()` (line 203) and `metricsBase.release()` (line 207). The scaladoc states the reason: "The run calls `releaseTracked` in a `finally`, so a frame registered here is unpersisted on the failure path too."
  - `ctx.releaseTracked()` and the input-frame releases run in the `finally` of `AnalyticsRun.run` (lines 752-754, under the comment "N4: on the success and on the failure path"), after every table, load manifest and the run manifest have been written on the success path.
  - `releaseTracked` SWALLOWS non-fatal errors (`catch { case scala.util.control.NonFatal(_) => () }` around each unpersist and each release action) and is idempotent, so a failure while releasing cannot mask the original failure. Its scaladoc says "never throws: it runs in a `finally` and must not mask the original failure."
  - The per-round frames of the iterative loops are checkpointed rather than persisted, so they are not in this set; the checkpoint files stay in the run's `_state` directory as Spark-managed scratch. The checkpoint directory is NOT deleted by the run.
  - **THE FOUR IN-JOB ITERATION FRAMES ARE NOW TRACKED (review-3 finding R2; revision 3 of this document reported them as uncovered, which is STALE).** Revision 3 quoted an `AnalyticsRun` line-74 sentence, "Every persisted frame of the run is registered with the run context and released in a `finally`, so it is unpersisted on the failure path too", and said it was FALSE for four frames that a job persisted and unpersisted inline. In the final spark round all four were given to the run context, and the author verified each site by grep on 2026-11-06: the directed edge table of `Communities` (`Communities.scala` line 135, `val dir = track(`), the edge table of `ConnectedComponents` (`GraphAnalytics.scala` line 77, `val e = track(edges.select(...).persist(...))`), the directed edge table of `KCore` (`GraphAnalytics.scala` line 154, `val dir = track(`) and the remapped candidate table of `CoauthorGraphBuilder` (`CoauthorGraphBuilder.scala` line 110, `val mapped = ctx.track(`). Each is still unpersisted inline on the success path as well (`Communities.scala` line 191, `GraphAnalytics.scala` lines 119 and 204, `CoauthorGraphBuilder.scala` line 161), which is safe because `unpersist` is idempotent — the code says so in place (`CoauthorGraphBuilder.scala` lines 108-109). The iterative jobs receive the `track` function as a parameter, which is how a job that does not own the run context can register a frame. The quoted sentence no longer exists; the scaladoc is now the "Persist/checkpoint" bullet at `AnalyticsRun.scala` lines 74-78.
  - **R6 CLOSED BY S13 REVIEW; FULL CHECK PASSED.** The old scaladoc claimed every persisted frame was registered with the run context. The new wording distinguishes iterative frames registered as they are created from non-iterative builder results registered after the builder returns, and assigns a failure inside a builder to that builder's cleanup. It does not claim that the run context can release a result it has not received. The full check passed (`sbt -batch check`, exit 0, 1319 seconds / 21:59; all tests passed, dataset validation 43/43, no failures). S13 found no defect and approved the repairs for closure based on the supplied source/tests; it did not independently trace every cleanup/output path.
  - **R7 CLOSED BY S13 REVIEW; FULL CHECK PASSED.** Input cleanup now attempts every release. Non-fatal cleanup failures are suppressed onto an existing run failure; after successful work, the first cleanup failure is surfaced and later failures are suppressed onto it. Spark-owner regression tests cover both paths (agent-reported); the full check passed (exit 0, 1319 seconds / 21:59; all tests passed, dataset validation 43/43, no failures). S13 approved closure based on supplied source/tests; it did not independently trace every cleanup/output path.
- Iterative jobs (J4, J5 BFS and trace-back, J6, J8) cut the lineage every round with `Lineage.cut` (`RunSupport.scala` lines 187-195): an eager `Dataset.checkpoint` (`df.checkpoint(true)`) to the run's checkpoint directory, and then the frame is REBUILT from the checkpointed RDD (`createDataFrame(checkpointed.rdd, checkpointed.schema)`), so that neither the plan nor the optimizer's size estimate compounds over rounds.
- Why the rebuild and not the checkpoint alone: a checkpointed plan keeps the size statistics of the plan it replaced, and the optimizer multiplies the statistics of both join sides each round, so over many rounds the estimate grows as a power tower and planning hangs. Without the rebuild a 50-round loop hung in the optimizer: the `Lineage` scaladoc records "a 50-round label propagation that oscillates on a 2-node graph hung in `BigInteger.multiply` inside the optimizer" (AGENT-REPORTED in `reports/06`: it "hung or exhausted memory"). The rebuilt frame carries default statistics. This is a workaround for observed behaviour, not a general Spark recommendation.
- Checkpoint directory: `checkpointDir=` if given, otherwise `<out>/analytics/v1/_state/graph=<g>/run=<run>/checkpoint`. The files are Spark-managed run scratch. On EMR the checkpoint directory must be reliable storage (S3 or HDFS). Whether the default path on S3 works with the cluster's committer is UNVERIFIED (never run on EMR).

### 2.7 Run manifest and reproducibility key

SOURCE: `SparkRunManifest` in `Analytics.scala`; `AnalyticsRun` writes it at the end of the run to `<out>/analytics/v1/_run/graph=<g>/run=<id>/_spark-manifest.json`. Fields: `schemaVersion`, `runId`, `codeVersion`, `configDigest`, `reproducibilityKey`, `identityPolicyVersion`, `graphPolicyVersion`, `inputs` (name, uri, dataset snapshot, producer run id, record count, identity policy for the assignment input), `windows`, `seed`, `algorithms` (each an `AlgorithmSpec` with parameters, seed, determinism flag and limitations), `counts`, `invariantFailures`, `status`, `outputs` (every table with uri, format, record count, file count, window), `provenance`.

- `status` is `COMPLETED` when no invariant failed and `COMPLETED_WITH_INVARIANT_FAILURES` otherwise. Outputs are written in both cases. The core validator requires `invariantFailures` empty exactly when `COMPLETED`.
- `configDigest` is `StableIds.textHash` of `AnalyticsConfig.canonicalText`: export root, dataset, version and run; assignments path; identity and graph policy versions; windows with labels and inclusion rules; seed; `maxIterations`; `rowsPerOutputFile`; summary sizes and load names; and the path-job parameters.
- `reproducibilityKey` = `sha256:` + hash of ("scholarchain/spark-run/v1", code version, config digest, identity policy, graph policy, seed, sorted window ids, and for each input sorted by name: name, dataset id, version, producer run id). The run id and the record counts are excluded.

**CAVEAT, review-2 finding N10. AN EQUAL `reproducibilityKey` IS NOT EVIDENCE OF EQUAL CODE OR EQUAL OUTPUTS IN PHASE 6.** Revision 2 of this document inferred that "the same key means the same code, configuration, policies, seed, windows and inputs, hence the same outputs". That inference does not hold, and an observed Phase 6 counterexample refutes it:

- The key hashes `codeVersion`, which is a CALLER-SUPPLIED STRING passed as `code=` on the command line. Core validates it only as non-blank (`modules/core/.../model/Analytics.scala` line 1750, `nonBlank(m.codeVersion, "codeVersion")`, read by the author on 2026-11-06). Nothing derives it from the tree, the commit or a content hash, so it cannot detect that the code changed.
- COUNTEREXAMPLE (MANIFEST-READ by the author on 2026-11-05 with a read-only `python3 -I` script): runs 0010 and 0014 carry the SAME `reproducibilityKey` `sha256:6dc5949d7d53e00868d8c631244faa50c346ec4f7d7ead5d2037f1d48d8c37b2` and the same `configDigest`, because both were launched with `code=working-tree-on-ac129cb`. But the Spark code CHANGED between them (the review-1 repairs F3, F4, F5, F8, F9, F11) and the OUTPUTS DIFFER: run 0010's manifest holds 205 counters of which 66 are `CHECK_*`, run 0014's holds 208 of which 68 are `CHECK_*`. Runs 0011 and 0015 share `sha256:61da514bf608cbb5e...` in the same way.
- The key is not defective: it faithfully hashes what it was given. Review 2's ruling is that this is operator error, "a process/label problem, not a defect in the key's inputs ... Passing one literal label for two different uncommitted trees is operator error" (`review-findings.md`, reviewer ruling 2).
- CONVERSELY, a DIFFERENT key does not prove the code differs either: runs 0014 and 0016 have different keys only because a different `code=` label was passed (`working-tree-on-ac129cb` versus `working-tree-on-ac129cb-review2`), while their `configDigest` is byte-identical (`sha256:6ead8d7a22a37f...`, MANIFEST-READ for both). In that direction the label worked as intended, and it is the evidence for this caveat.
- **RECORD FOR PHASE 7: do not treat an equal Phase 6 `reproducibilityKey` as evidence of equal code. Any Phase 6 run comparison must compare the counters, the manifests or the outputs themselves, as sections 11.1 and 11.4 do.** The same applies to the record of runs 0010, 0011, 0014, 0015, 0016 and 0017: they are compared here counter by counter, never by key.
- The NARROW claim that is defensible is about the code VERSION LABEL, not the code: equal key means the same code LABEL, configuration, policies, seed, windows and inputs were recorded. Whether the outputs then match also depends on the declared determinism of the algorithms (all nine recorded algorithms declare `deterministic = true`) and on the label having been maintained honestly.
- RESOLVED, review-3 finding R3: THE CORE SCALADOC NO LONGER DISAGREES. Revisions 2 and 3 of this document reported an open disagreement with the core scaladoc of `SparkRunManifest`, which read "Reproducible means: the same `reproducibilityKey` (same code, configuration, policies, seed, windows and inputs) yields the same outputs, up to the declared non-determinism of algorithms with `deterministic = false`." Domain-engineer rewrote it. Verified by the author on 2026-11-06: `grep -rn "yields the same outputs" modules/core/src/main/` returns nothing, and `modules/core/src/main/scala/scholarchain/core/model/Analytics.scala` lines 1678-1689 now read "The key is a faithful hash of exactly those values, and of nothing else; `codeVersion` enters it as whatever string the caller passed. So equal keys mean equal INPUTS TO THE KEY, not equal code, and therefore not necessarily equal outputs; and different keys may still be the same code under two labels. The key cannot be read as a promise that two runs produced the same result", followed by "A commit SHA of a clean tree, or a content digest of the built artifact, is what makes the key meaningful." The same correction is carried in two more places: `Provenance.scala` lines 139-143 (`RunManifest`, "That is a statement about the key's inputs, not about the code or the outputs ... equal keys never by themselves promise equal results") and `StableIds.scala` lines 760-767 (`RunIds`, "That key compares the values it was given ...; it is not a promise of equal code or equal output"). The `codeVersion` parameter doc in `Analytics.scala` now says it is "validated as non-blank only" and that any label other than a commit SHA or artifact digest "weakens" the key. THE CAVEAT ABOVE IN THIS DOCUMENT IS UNCHANGED AND STILL CORRECT: core now agrees with it rather than contradicting it, and the Phase 6 counterexample (runs 0010 and 0014) is still the observed evidence for it. What is still open is not the documentation but the PROCESS item in the next bullet: nothing makes the `code=` label change when the tree changes.
- Not covered by the key: the Spark master and executor count, `shufflePartitions` (not in `canonicalText`; SOURCE), and `checkpointDir`. The claim that outputs are independent of partition count is made in the `Communities` scaladoc ("also across partition counts, since all choices are by value") and was NOT byte-compared across two runs of the same key (AGENT-REPORTED in `reports/08`: "Determinism not byte-compared across two runs"). Treat determinism as designed, not demonstrated.
- `codeVersion` in the recorded runs is one of three literals: `working-tree-on-ac129cb` (runs 0003 to 0015), `working-tree-on-ac129cb-review2` (runs 0016 and 0017) or `working-tree-on-ac129cb-review3` (runs 0018 and 0019) (MANIFEST-READ for all three), each meaning an uncommitted working tree on that base commit. It does not identify code, and a reproduction needs that working tree, which is not committed. The caveat above is the consequence.
- OPEN ITEM, NO OWNER ASSIGNED YET: make the `code=` label sensitive to the tree. spark-engineer DECLINED to harden `codeVersion` inside the Spark code and recommends a RUN-PROCEDURE RULE instead: computing it in Scala would mean shelling out to git from the job, and the value would differ between a packaged jar and a local run (AGENT-REPORTED, spark-engineer's review-2 handover; the author did not see a code change and found none by grep). So nothing in the code enforces a distinct label per distinct tree, and no owner has been assigned to the procedure rule. The orchestrator must route this before Phase 7 relies on the key.
- The manifest's `cluster-assignment` input is the link from an output row to the entity-resolution run (review-1 finding F4, section 2.8): it records the ER `producerRunId` and the `identityPolicyVersion` consumed. The run reads the distinct `provenance.pipelineRunId` values of the assignment file, reports `ASSIGNMENTS_FROM_MULTIPLE_RUNS` if there is more than one, and REFUSES TO RUN if there is none (section 2.2). THERE IS NO POST-MANIFEST SELF-CHECK. Revision 2 of this document described one; it was review-2 finding N1: the check tested fields that had been assigned unconditionally 45 lines earlier from the same values, so its throw was unreachable, while every output table had already been written by the time it ran. spark-engineer REMOVED it in repair N1 rather than leave a guarantee the code did not provide. The code now says so in place: "The manifest's cluster-assignment input carries erRunId and the identity policy by construction; the guarantee comes from the refusal above, not from a check here" (`AnalyticsRun.scala` lines 730-731, read by the author on 2026-11-06). ONLY THE COUNTER `ER_RUNS` REMAINS (line 173). The soft invariant `ER_RUN_LINK_MISSING`, which revisions 2 and 3 of this document described as still reporting, was DELETED in the final spark round and appears nowhere in `modules/spark` (review-3 finding R1, section 2.2). Nothing in the manifest now reports that a late check ran, because there is no late check: the evidence in the manifest is the recorded `producerRunId` and `identityPolicyVersion` themselves, which the refusal guaranteed.
- MANIFEST-READ: runs 0007 and 0010 (same policy) have different keys (`sha256:699a79d2c8a4...` and `sha256:6dc5949d7d53...`), consistent with the code or digest changing between steps; the author did not investigate why.

### 2.8 Provenance

Every derived record carries a `Provenance` (SOURCE: `Prov.of`): source references, the pipeline run id, a transformation id (for example `spark.canonical-authorship`, `spark.coauthor-edge`, `spark.connected-components`, `spark.communities`, `spark.temporal-delta`) and the code version. Aggregate records (components, k-core summaries, communities, paths, bridge measures, temporal rows, load manifests) carry a SNAPSHOT-LEVEL source reference `j09-export:<hadoop run id>`, not the individual source records (SOURCE: `aggregateSources` in `AnalyticsRun`; `reports/04` item 7). Record-level provenance exists for authorship, researcher, work-derived and edge rows (edges carry the pair-candidate sources and the supporting work ids). That is a limit of the current provenance depth: an aggregate cannot be traced to individual source records by its provenance alone.

Which run ids an output row carries (review-1 finding F4, with the review-2 repairs N1, N2 and N3; SOURCE, re-checked by the author; row provenance was NOT changed by any of the repairs): a row carries the SPARK run id (`provenance.pipelineRunId`) and, where the record has the field, the identity policy version. It does NOT carry the entity-resolution run id.

The RUN MANIFEST is the link. Its `cluster-assignment` input records the ER run id as `producerRunId` and the identity policy that was consumed. What makes that link reliable is a REFUSAL BEFORE ANY OUTPUT IS WRITTEN, not a check afterwards: the run throws when the cluster-assignment input holds no valid record, and when no ER run id can be read from it (the two `IllegalStateException` throws at `AnalyticsRun.scala` lines 156 and 168, before job 1; section 2.2). The manifest cannot be written without that link, because the manifest is built from the value the refusal guaranteed. The counter `ER_RUNS` records how many ER run ids were found. There is NO `CHECK_ER_RUN_LINK_MISSING_VIOLATIONS` counter in the reviewed tree: that check was deleted in the final spark round (review-3 finding R1, section 2.2), so it is not part of the evidence and must not be cited as one.

So the chain from a row to the ER run is row -> `runId` -> `_spark-manifest.json` -> `producerRunId`: ONE INDIRECTION, not a field on the row.

The fallback is gone. Revision 2 of this document did not mention it, but review 2 found one (finding N2): `erRuns.headOption.getOrElse(loc.runId)` had fabricated a plausible but WRONG producer id, namely the HADOOP EXPORT run, whenever no ER run id could be read. spark-engineer removed it in repair N2 and replaced it with the refusal. Evidence that it is gone (MANIFEST-READ by the author on 2026-11-05, run 0016, the first run with the real refusals): the `cluster-assignment` input holds `"producerRunId": "run-6a1b2c3d-0001-4000-8000-000000000001"` with `"identityPolicyVersion": "er-researcher-v1"` and `"recordCount": 2402`, while all SIX Hadoop inputs (`work`, `author-mention`, `team`, `pair-candidate`, `topic`, `institution`) hold `"producerRunId": "run-6a1b2c3d-0002-4000-8000-000000000002"`. The two ids are distinct, so the ER producer recorded in run 0016 is not the Hadoop export run. `"ER_RUNS": 1` in the same manifest. (Run 0016's manifest also carries `CHECK_ER_RUN_LINK_MISSING_VIOLATIONS` 0, but that counter was emitted by code that no longer exists and is NOT evidence of anything; the later runs 0018 and 0019 do not have it. Section 2.2.) The noFC run 0017 holds `...-0002` with `er-researcher-v1-noFC`; note that its ER run id happens to EQUAL the Hadoop export run id, so run 0017 alone would not distinguish the two cases, and run 0016 is the one to read. Run 0018, the later default run, holds the same `cluster-assignment` input as 0016 (`producerRunId` `...-0001`, `er-researcher-v1`, 2402 records) and `"ER_RUNS": 1`, so the same evidence holds on the later code (MANIFEST-READ, section 11.1). Runs 0014 and 0015 hold the same `producerRunId` values but predate the refusals and have no `ER_RUNS` counter (MANIFEST-READ).

Whether the ER run id should also be a row field is a schema v2 question and a human decision (`review-findings.md` F4, owner "spark-engineer, human decision"). A consumer that holds ONLY A ROW must fetch the manifest; nothing in a row identifies the ER run.

## 3. Metric definitions P, C, T, A, M, W

SOURCE: `CollaborationMetrics` scaladoc and core `ResearcherMetrics`. All are per (researcher, window), over the works whose year is in the window and over entity-resolution researcher ids.

| Symbol | Core field | Definition |
|---|---|---|
| P | `publicationCount` | distinct works of the researcher in the window |
| C | `distinctCoauthorCount` | distinct OTHER researchers who share at least one such work |
| T | `totalCoauthorOccurrences` | sum over the researcher's works of (teamSize - 1) |
| A | `averageCoauthorsPerPaper` | T / P |
| M | `maximumCoauthorsOnOnePaper` | max over the works of (teamSize - 1); every work reaching M is listed (the work ids responsible for M) |
| W | `weightedDegree` | sum of `jointPublicationCount` over the researcher's coauthor edges in the window |

- `teamSize` is the number of DISTINCT researchers on the work AFTER identity resolution: two mentions that resolve to one researcher count once. It is computed in Spark from the J1 authorship, not read from the Hadoop `PublicationTeam`, which carries the provisional `exact-v1` ids.
- P, C, T, A, M come from the resolved teams, not from the edge table. A team that Hadoop expanded into no pairs (oversize) still counts toward C and M. W comes from the edge table, so W <= T, with equality only if the graph lost nothing. Every component stays visible; there is no combined score.
- The row also holds `componentId`, `communityId`, `bridge` (participation coefficient) and `coreness`, assembled after J4, J7 and J8. `ResearcherMetrics` has no row-level window id or identity policy field (that would be a schema v2 change): the window is explicit by the years in the row and the partition path, and the policy by the `graph=` path segment and the manifest (`reports/02`, `reports/04`).
- Hand-checkable small-graph fixture (AGENT-REPORTED in `reports/04`): 9 works, 27 mentions, 18 researchers, windows yearly 2019 to 2021 plus range 2019-2021; edges per window 3, 5, 34, 37; one self-pair dropped. Fixture data only. The author did not read or run the fixture tests.

## 4. Per-job reference

Each job lists: inputs, outputs and schema version, window, partition columns and layout, repartition and coalesce, joins and broadcast, cache and checkpoint, shuffle boundaries, driver memory, invariants and counters. Layout and the output `coalesce` are as in section 2.4 and 2.5 unless the job says otherwise. All counters and `CHECK_<name>_VIOLATIONS` entries land in the manifest `counts`; a violation also adds an entry to `invariantFailures`.

Notation: a `CHECK_<name>_VIOLATIONS` counter exists for every check, with value 0 when it passes, so the report shows the check ran (SOURCE: `RunContext.check`). Counter populations, all MANIFEST-READ by the author (and matching the AGENT-REPORTED "no invariant failures"):

| Runs | Counters | of them `CHECK_*` | non-zero `CHECK_*` |
|---|---|---|---|
| 0010, 0011 (before the review-1 repairs) | 205 | 66 | none |
| 0014, 0015 (after the review-1 repairs) | 208 | 68 | none |
| 0016, 0017 (after the review-2 repairs) | 209 | 68 | none |
| 0018, 0019 (after the final round, CURRENT RECORD) | 208 | **67** | none |

How the population moved (all MANIFEST-READ; see section 11.1 for the counter-by-counter comparisons):

- The review-1 repairs added three counters, two of them checks: `COMMUNITY_DAMPING_EXCEEDS_THRESHOLD` (section 6.3) and `ER_RUN_LINK_MISSING`, plus `COMMUNITY_CONVERGED_WITH_DAMPING`, which is not a check. 66 `CHECK_*` to 68.
- The review-2 repairs added one counter, `ER_RUNS`, which is not a check. 68 `CHECK_*` unchanged, 208 counters to 209.
- The final round DELETED the check `ER_RUN_LINK_MISSING` (review-3 finding R1, section 2.2). 209 counters to 208 and 68 `CHECK_*` to **67**. Revision 3 of this document claimed the `CHECK_*` population "stays at 68"; that was true of the code that produced runs 0016 and 0017 and is FALSE of the reviewed tree.
- 67 is MANIFEST-READ, not inferred: runs 0018 and 0019 (`target/phase6-spark/dblp-1000-s8/`, read by the author on 2026-11-06 with a read-only `python3 -I` script) hold 208 counters each, of which 67 are `CHECK_*`, none non-zero, and `CHECK_ER_RUN_LINK_MISSING_VIOLATIONS` is ABSENT from both. The only difference between 0018 and 0016, and between 0019 and 0017, is that one absent counter: no counter is new, and no shared counter differs in value. See the caveat on those two runs' provenance in section 11.1.

### 4.1 J1: canonical tables (`CanonicalTables`)

| Item | Detail (SOURCE) |
|---|---|
| Inputs | `author-mention`, `work`, `topic`, `institution` (J09, v1), `ClusterAssignment` v1 |
| Outputs | `AUTHORSHIPS` (`AuthorshipRecord` v1), `CANONICAL_RESEARCHERS` (`CanonicalResearcher` v1), `WORKS` (`WorkRecord` v1, passed through unchanged), `TOPICS` (`Topic` v1), `INSTITUTIONS` (`Institution` v1). `VENUES` is NOT produced: J09 has no venue family and a `WorkRecord` carries only `venueId` |
| Window | none (global tables) |
| Partition / layout | no window segment: one directory per table under the run |
| Repartition / coalesce | none; output coalesce only |
| Joins | mention to assignment: shuffle hash join on `mentionId` (left join, so unassigned mentions survive). Mention to work year: shuffle join on `workId`. Nothing broadcast |
| Aggregation | researchers are a `groupBy(researcherId)`. The per-researcher collected lists (names, source refs) are bounded by the researcher's mention count. A researcher with very many mentions is a skew risk that lands in one task (documented, not observed) |
| Cache / checkpoint | flat authorship, authorship and researcher tables persisted `MEMORY_AND_DISK`; no checkpoint |
| Shuffles | mention-assignment join, mention-work join, researcher aggregation, plus the duplicate-assignment window function over `mentionId` and the group-bys of the checks |
| Driver | counts and up to 20 example ids |
| Counters | `MENTIONS`, `ASSIGNMENTS`, `AUTHORSHIPS`, `RESEARCHERS`, `RESEARCHERS_SINGLETON`, `RESEARCHERS_MERGED`, `RESEARCHERS_ORCID_ID`, `WORKS`, `TOPICS`, `INSTITUTIONS`, `MENTIONS_WITHOUT_ASSIGNMENT` |
| Invariants | `DUPLICATE_ASSIGNMENT_FOR_MENTION` (smallest `assignmentId` is used, deterministic), `MENTION_WITHOUT_ASSIGNMENT`, `ASSIGNMENT_WITHOUT_MENTION`, `AUTHORSHIP_POINTS_TO_MISSING_WORK`, `DUPLICATE_WORK_ID`, `AUTHORSHIP_POINTS_TO_MISSING_INSTITUTION`, `AUTHORSHIP_POINTS_TO_MISSING_RESEARCHER`, `MENTION_NOT_PRESERVED`, `AUTHORSHIP_RECORD_INVALID`, `RESEARCHER_RECORD_INVALID` |

Behaviour to know:
- Unresolved mentions are never merged or dropped. Entity resolution assigns every mention a researcher id (an UNRESOLVED or CONFLICT mention stays a one-mention researcher). If a mention still has no assignment, J1 makes it its own one-mention researcher id (`scholarChainResearcherId(policy, mentionId)`), sets `matchConfidence = 0.0`, keeps a self-assignment reference `asg:...`, and reports `MENTION_WITHOUT_ASSIGNMENT`.
- `matchDecisionId` of an authorship is the assignment's `decisionId` if present, else its `assignmentId` (`asg:`). Core accepts `md:` or `asg:` and recomputes an `asg:` value (`reports/02`).
- The canonical researcher's `displayName` is the most frequent raw name (ties by UTF-8 order); `orcid` is set only when the researcher id starts with `orcid:`; external ids are kept per dataset only when unambiguous.

### 4.2 J2: coauthor graph (`CoauthorGraphBuilder`)

| Item | Detail (SOURCE) |
|---|---|
| Inputs | `pair-candidate` (`CoauthorPairCandidate` v1), flat authorship from J1 |
| Outputs | `COAUTHOR_EDGES` (`CoauthorEdge` v1), one row per (window, researcher A, researcher B) |
| Window | all configured windows; each edge carries `windowStartYear` and `windowEndYear` and the path carries `window=` |
| Partition / layout | `.../coauthor-edge/graph=<g>/window=<w>/run=<id>/` |
| Repartition / coalesce | none; output coalesce only |
| Joins | two shuffle hash joins of candidates to authorship on `(workId, position)`. The authorship side is large and not broadcast. The window join is a broadcast nested-loop join with the tiny window table on `year BETWEEN startYear AND endYear` |
| Cache / checkpoint | the remapped candidate table, the occurrence table and the edge table are persisted `MEMORY_AND_DISK`; no checkpoint (no iteration) |
| Shuffles | 2 joins + 1 aggregation (`workId, A, B`) + 1 aggregation (`window, A, B`) |
| Skew | the heavy key is the pair with the most joint works; its `collect_list` of work ids is bounded by that pair's joint count |
| Driver | counts and up to 20 examples; the edge table is never collected |
| Counters | `PAIR_OCCURRENCES_RAW`, `PAIR_UNMAPPED`, `PAIR_SELF_DROPPED`, `PAIR_OCCURRENCES_REMAPPED`, `PAIR_OCCURRENCES_DISTINCT`, `PAIR_OCCURRENCES_COLLAPSED`, `COAUTHOR_EDGES`, and per window `COAUTHOR_EDGES_<WINDOW>` (for example `COAUTHOR_EDGES_YEAR_2015`) |
| Invariants | `PAIR_CANDIDATE_UNMAPPED`, `PAIR_YEAR_DISAGREES_WITH_WORK` (the candidate year was used), `COAUTHOR_EDGE_INVALID`, `COAUTHOR_EDGE_PAIR_ORDER`, `COAUTHOR_EDGE_WITHOUT_PROVENANCE`, `COAUTHOR_EDGE_TIME_WINDOW_INVALID`, `COAUTHOR_EDGE_DUPLICATE_ID`, `COAUTHOR_EDGE_ENDPOINT_MISSING_RESEARCHER`, `COAUTHOR_EDGE_SUPPORT_WORK_MISSING`, `COAUTHOR_EDGE_WITHOUT_SUPPORT` |

Algorithm:
1. A candidate carries the byline positions of its two researchers (`positionA`, `positionB`). `mentionId = hash(workId, position)` is one-to-one with `(workId, position)`, so the candidate's mentions are found by joining J1 on `(workId, position)`. The Hadoop `exact-v1` researcher ids on the candidate are NOT trusted or used.
2. A candidate whose two mentions resolve to ONE researcher is a self-pair created by identity resolution. It is dropped and counted (`PAIR_SELF_DROPPED`), never turned into an edge.
3. A candidate whose mention has no authorship row is counted (`PAIR_UNMAPPED`, an invariant failure).
4. The remapped pair is put in canonical order (smaller researcher id first, unsigned UTF-8 byte order, which is also Spark's string order) and collapsed to one occurrence per `(work, A, B)`: several `exact-v1` candidates of one work can map to one ER pair.
5. An occurrence joins every window containing its year and is aggregated to ONE edge per `(window, A, B)`: `jointPublicationCount` (distinct works), `firstCollaborationYear`, `lastCollaborationYear`, and all supporting work ids (`representativeWorkIds`; `supportingWorksRef` is absent).

Raw pair occurrences, collapsed distinct occurrences and edges are different quantities and are kept as separate counters. They must not be compared as if they were the same. A raw pair occurrence is not a distinct coauthor edge (also stated in [hadoop-jobs.md](hadoop-jobs.md)).

### 4.3 J3: collaboration metrics (`CollaborationMetrics`)

| Item | Detail (SOURCE) |
|---|---|
| Inputs | flat authorship (J1), `COAUTHOR_EDGES` (J2) |
| Outputs | `RESEARCHER_METRICS` (`ResearcherMetrics` v1) per window, assembled after J4, J7 and J8 so it also carries component id, community id, bridge value and coreness |
| Window | all configured windows; works join the broadcast window table on `year BETWEEN startYear AND endYear` |
| Partition / layout | `.../researcher-metrics/graph=<g>/window=<w>/run=<id>/` |
| Repartition / coalesce | none; output coalesce only |
| Joins | broadcast window join; a window function on `workId` (team size); a self join on `workId` with `r1 < r2` (team pairs); group by `(window, researcherId)`; group-bys of the pair table; left joins of distinct-coauthor and weighted-degree aggregates |
| Cache / checkpoint | memberships, team pairs and the base table persisted `MEMORY_AND_DISK`; no checkpoint |
| Shuffles | team-size window function, team-pair self join (cost: sum of n^2/2 over the teams, at most 124,750 pairs per work for the Hadoop cap of 500), per-researcher group by, pair group-bys, edge-versus-team comparison join |
| Skew | the heavy key is a large team (`workId`) in the self join, and a researcher with many works in the per-researcher list (bounded by P) |
| Driver | counts and up to 20 examples |
| Counters | `TEAM_MEMBERSHIPS`, `TEAM_WORKS`, `AUTHORSHIPS_WITHOUT_YEAR`, `MENTIONS_COLLAPSED_BY_IDENTITY`, `TEAM_PAIRS`, `RESEARCHER_WINDOWS`, `EDGES_WITH_FEWER_JOINT_THAN_TEAMS`, `TEAM_PAIRS_WITHOUT_CANDIDATE`, `RESEARCHER_WINDOWS_WITH_UNEDGED_COAUTHORS`, and per window `RESEARCHERS_<WINDOW>` |
| Invariants | `EDGE_NOT_SUPPORTED_BY_TEAMS` (every edge must be supported by the resolved teams), `RESEARCHER_METRICS_RECORD_INVALID` |

The three coverage counters (`TEAM_PAIRS_WITHOUT_CANDIDATE`, `EDGES_WITH_FEWER_JOINT_THAN_TEAMS`, `RESEARCHER_WINDOWS_WITH_UNEDGED_COAUTHORS`) measure what the Hadoop candidates did NOT cover. They are counters, not failures. They were 0 in the 1k cohort (MANIFEST-READ for runs 0005, 0007, 0008, 0010, 0011) because that cohort has no oversize team (`reports/05`: largest team 9, 0 oversize teams). They are expected to be non-zero where Hadoop's `maxTeamSize` cut applies. The oversize path has not been exercised on real data.

### 4.4 J4: connected components (`ConnectedComponents`, `GraphTables`)

| Item | Detail (SOURCE) |
|---|---|
| Inputs | nodes `(windowId, researcherId)` = researchers with at least one included work; edges `(windowId, a, b)` from `COAUTHOR_EDGES` |
| Outputs | `COMPONENTS` (`ConnectedComponent` v1), `COMPONENT_SUMMARIES` (`ComponentSummary` v1, one row per configured window, including windows with no researcher) |
| Window | all at once; window id in every join key |
| Partition / layout | `.../component/graph=<g>/window=<w>/...`, `.../component-summary/...` |
| Repartition / coalesce | none |
| Joins | per round: two joins of the edge table with the current labels (keys `(windowId, a)` and `(windowId, b)`), one `groupBy(windowId, researcherId).min(label)`, one left join back |
| Cache / checkpoint | the edge table is persisted once; every round is cut with `Lineage.cut` (an eager `Dataset.checkpoint` to the run's checkpoint directory, then the frame is rebuilt from the checkpointed RDD, so neither the plan nor the optimizer's size estimate compounds over rounds); result persisted and unpersisted at the end of the run |
| Shuffles | 3 per round |
| Convergence | rounds are about the diameter of the largest component plus one (min-label propagation is not logarithmic). Cap `maxIterations` (default 100); reaching it sets `converged = false` and the invariant `CONNECTED_COMPONENTS_NOT_CONVERGED` |
| Driver | one `count` of changed labels per round |
| Counters | `CONNECTED_COMPONENTS_ITERATIONS`, `COMPONENTS_<WINDOW>`, `SINGLETONS_<WINDOW>`, `OUTPUT_ROWS_COMPONENTS`, `OUTPUT_ROWS_COMPONENT_SUMMARIES` |
| Invariants | `CONNECTED_COMPONENTS_NOT_CONVERGED`, `EDGE_ENDPOINTS_IN_DIFFERENT_COMPONENTS`, `COMPONENT_MEMBERSHIP_CONSERVATION`, `COMPONENT_RECORD_INVALID`, `COMPONENT_SUMMARY_RECORD_INVALID` |

Researchers without an edge are not iterated: each is its own component, unioned at the end. The component is named by its smallest member (`StableIds.componentId(windowId, graphPolicy, smallestMemberId)`); rank 1 is the largest, ties by label. `largestComponentFraction` = largest size / researcher count of the window (0 for an empty window).

### 4.5 J5: bounded paths and path-length estimates (`PathJobs`, `Bfs`)

| Item | Detail (SOURCE) |
|---|---|
| Inputs | edge table `(windowId, a, b, ...)`, converged component labels from J4 (plus the `converged` flag), optional pairs file |
| Outputs | `PATH_EVIDENCE` (`PathEvidence` v1), `PATH_LENGTH_ESTIMATES` (`PathLengthEstimate` v1) |
| Window | per window; a path exists only inside one window |
| Partition / layout | `.../path-evidence/graph=<g>/window=<w>/...`, `.../path-length-estimate/...` |
| Repartition / coalesce | none |
| Joins | multi-source BFS: one round is a join of the frontier with the directed edge table plus an anti-join with the visited set (3 shuffles). The path is traced back from B by up to `pathMaxHops` joins of the pair keys with the visited set; hop evidence is a join with the edge table on `(windowId, smaller, larger)`. The window table is broadcast; the edge table is never broadcast or collected |
| State size | `(key, node)` for the selected sources only, where the key of the pair BFS is `windowId\|researcherA\|researcherB` (`PathJobs.scala` line 317): memory grows with (number of sources) x (nodes reached within the bound), not with the square of the graph. Never all-pairs. No table is collected: the BFS state is (pair, node) and stays a DataFrame; only the example rows of an invariant failure (at most 20) reach the driver |
| Cache / checkpoint | visited set and frontier cut with `Lineage.cut` every round (eager `Dataset.checkpoint` to the run's checkpoint directory, then rebuilt from the checkpointed RDD, so neither the plan nor the optimizer's size estimate compounds over rounds); trace-back also cuts lineage (a loop that did not, was a fixed defect: `reports/06` item 2); valid pairs persisted and registered with the run context for release (section 2.6) |
| Stop | at `maxHops`, when no frontier remains, or per key when its target is reached |
| Driver | counts, the status group-by (three rows at most) and at most 20 rejected-pair example strings (`limit(20).collect()`, `PathJobs.scala` lines 330-335). No table is collected |
| Counters | `PATH_PAIRS_REQUESTED`, `PATH_PAIRS_REJECTED`, `PATH_EVIDENCE`, `PATH_LENGTH_ESTIMATES`, `PATH_BFS_ROUNDS`, `PATH_ESTIMATE_BFS_ROUNDS`, `PATH_ESTIMATE_BFS_TRUNCATED` (1 if the estimate BFS hit the hop bound with a non-empty frontier), `PATH_STATUS_FOUND`, `PATH_STATUS_NO_PATH_WITHIN_BOUND`, `PATH_STATUS_DIFFERENT_COMPONENTS` (the status counters exist only for statuses that occurred) |
| Invariants | `PATH_PAIR_REJECTED`, `PATH_EVIDENCE_RECORD_INVALID`, `PATH_LENGTH_ESTIMATE_RECORD_INVALID` |

Pair selection. Either read from `pathPairs=<jsonl file>` (lines `{"windowId":..,"researcherA":..,"researcherB":..}`, any order within the pair; it is canonicalised) or, if no file is given, selected deterministically: in each window, for the `pathPairsPerWindow` (default 3) components of size at least 3 with the smallest `hash(seed, component)`, the two members with the smallest `hash(seed, researcherId)` form a pair. A pair whose researcher is not in the window's graph, or with A = B, is rejected, counted and reported.

The three statuses (core `PathEvidence`):
- `FOUND`: a path of at most `pathMaxHops` (default 6) edges exists and the stored path is a shortest one. Equal-length ties are broken by the smallest parent id (unsigned UTF-8 order) at the previous BFS level, applied backward from researcher B, so the result does not depend on partitioning.
- `DIFFERENT_COMPONENTS`: the converged component labels differ. This is exact, so it is only claimed when J4 converged.
- `NO_PATH_WITHIN_BOUND`: no path of at most `pathMaxHops` edges. A longer path may exist; this is never reported as "no path".

Path-length estimate. For every component of size at least `pathEstimateMinComponent` (default 3), the `pathEstimateSources` (default 5) members with the smallest `hash(seed, researcherId)` are BFS sources (at most `pathEstimateMaxHops`, default 20, hops). Stored: the mean hop distance and the `pathEstimatePercentile` quantile (default 0.9, an "effective diameter") of the distances from those sources to all other reached members, and the maximum observed distance. This is a sample of single-source distances. It is NOT an unbiased estimate of the all-pairs mean (the sources are chosen by hash, not uniformly at random), and `maxObservedDistance` is a lower bound of the component diameter. Distances beyond the hop bound are not seen.

Hop weights are not used (hop count only). Edge weights are ignored for paths.

### 4.6 J6: communities (`Communities`)

| Item | Detail (SOURCE) |
|---|---|
| Inputs | edges `(windowId, a, b, wt, edgeId)` where `wt = jointPublicationCount`; nodes |
| Outputs | `COMMUNITY_MEMBERSHIPS` (`CommunityMembership` v1), `COMMUNITY_SUMMARIES` (`CommunitySummary` v1), `CROSS_COMMUNITY_EDGES` (`CrossCommunityEdge` v1) |
| Window | all at once; per-window directories |
| Partition / layout | `.../community-membership/graph=<g>/window=<w>/...`, and likewise for the other two |
| Repartition / coalesce | none |
| Joins | per round: one join of the directed weighted edge table with the current labels (key `(windowId, v)`), two aggregations (`(windowId, u, label)` then `(windowId, u)`), one left join back |
| Cache / checkpoint | the directed edge table persisted once and unpersisted when the loop ends; each round cut with `Lineage.cut` (eager checkpoint, then rebuilt from the checkpointed RDD, section 2.6); result and membership frames persisted and unpersisted at the end of the run; the cross-community edge frame is registered with the run context |
| Shuffles | 4 per round |
| Skew | a hub's neighbour tally is one group of at most its degree rows |
| Driver | one `count` of changed labels per round |
| Counters | `COMMUNITY_ITERATIONS`, `COMMUNITY_DAMPED_RESEARCHERS`, `COMMUNITY_CONVERGED_WITH_DAMPING` (1 when the run converged with at least one frozen researcher, else 0; new with F8), `COMMUNITIES`, `CROSS_COMMUNITY_EDGES` |
| Invariants | `COMMUNITIES_NOT_CONVERGED`, `COMMUNITY_DAMPING_EXCEEDS_THRESHOLD` (new with F8, section 6.3), `COMMUNITY_MEMBERSHIP_CONSERVATION`, `COMMUNITY_SIZE_CONSERVATION`, `COMMUNITY_EDGE_ACCOUNTING` (internal plus cross-community edges equal the edge count), `COMMUNITY_MEMBERSHIP_RECORD_INVALID`, `COMMUNITY_SUMMARY_RECORD_INVALID`, `CROSS_COMMUNITY_EDGE_RECORD_INVALID` |

The method is described in section 6.3.

### 4.7 J7: bridge measures (`Bridges`)

| Item | Detail (SOURCE) |
|---|---|
| Inputs | edges `(windowId, a, b)`, the community membership from J6 |
| Outputs | `BRIDGE_MEASURES` (`BridgeMeasure` v1), per researcher and window; also feeds the `bridge` value in `RESEARCHER_METRICS` |
| Window / layout | per-window directories `.../bridge-measure/graph=<g>/window=<w>/...` |
| Joins | one join of the directed edge table with the membership, one aggregation `(windowId, u, community)` and one `(windowId, u)`, one left join to keep zero-degree researchers (3 shuffles); the window table is broadcast |
| Cache / checkpoint | membership frame persisted by `Communities.records`; no iteration, no checkpoint |
| Driver | counts only |
| Counters | `BRIDGE_MEASURES` |
| Invariants | `BRIDGE_CROSS_DEGREE_HANDSHAKE` (sum of cross-community degrees equals twice the cross-community edge count), `BRIDGE_MEASURE_RECORD_INVALID` |

Definitions are in section 5. No betweenness is computed.

### 4.8 J8: k-core (`KCore`, `GraphTables.kCoreSummaries`)

| Item | Detail (SOURCE) |
|---|---|
| Inputs | edges `(windowId, a, b)` (the simple undirected graph; weights ignored) |
| Outputs | coreness per researcher and window inside `RESEARCHER_METRICS`, and `K_CORE_SUMMARIES` (`KCoreSummary` v1, one row per window: maximum coreness, a map coreness to researcher count, and the algorithm spec) |
| Window / layout | `.../k-core-summary/graph=<g>/window=<w>/...` |
| Joins | per round: one join of the directed edge table with the current estimates, one `groupBy(windowId, u).collect_list`, one left join back |
| Cache / checkpoint | the directed edge table persisted once and unpersisted when the loop ends; each round cut with `Lineage.cut` (eager checkpoint, then rebuilt from the checkpointed RDD, section 2.6); result persisted and unpersisted at the end of the run |
| Shuffles | 3 per round |
| Skew | the heavy key is a researcher with a large degree; its neighbour list holds one int per neighbour |
| Convergence | cap `maxIterations`, `converged` flag |
| Driver | one `count` of changed estimates per round |
| Counters | `K_CORE_ITERATIONS` |
| Invariants | `K_CORE_NOT_CONVERGED`, `K_CORE_LOCAL_CERTIFICATE` (a researcher with coreness k must have at least k neighbours of coreness at least k), `K_CORE_SUMMARY_RECORD_INVALID` |

The h-index is a built-in SQL expression (`reverse(array_sort)` plus `filter(sequence(1, n), i -> s[i] >= i)`), so no UDF and no Scala 2 reflection is needed. The method is described in section 6.2.

### 4.9 J9: temporal analysis (`Temporal`, `TemporalTables`)

| Item | Detail (SOURCE) |
|---|---|
| Inputs | the run's metrics, bridge measure, component and community frames |
| Outputs | `TEMPORAL_DELTAS` (`WindowDelta` v1, one row per researcher in either window of a pair) and `TEMPORAL_SUMMARIES` (`WindowPairSummary` v1, one row per pair) |
| Windows compared | only CONSECUTIVE YEARLY SNAPSHOTS (y and y+1, both configured) whose `TimeWindow.comparable` is true (same inclusion rule). A range window such as `since-2015` overlaps its yearly snapshots and has a different extent, so it is never compared with another window |
| Partition / layout | pair-scoped: `.../temporal-delta/graph=<g>/pair=<prev>_<next>/run=<id>/` (`WindowPairKey` = `<prevWindowId>_<nextWindowId>`; unambiguous because window ids contain no underscore) |
| Joins | one self join of metrics on `researcherId` per window pair, two aggregations for the overlaps (key = component pair, community pair); the window-pair table is tiny and broadcast |
| Cache / checkpoint | none; the inputs are already persisted |
| Driver | the per-pair summary rows (one row per comparable pair) |
| Counters | `TEMPORAL_WINDOW_PAIRS`, `TEMPORAL_DELTAS`, `TEMPORAL_PAIR_SUMMARIES`, and per pair `TEMPORAL_<PREV>_TO_<NEXT>_RESEARCHERS_IN_BOTH` (for example `TEMPORAL_2010_TO_2011_RESEARCHERS_IN_BOTH`) |
| Invariants | `TEMPORAL_PAIR_SUMMARY_COUNT` (summaries equal comparable pairs), `TEMPORAL_DELTA_CONSERVATION` (delta rows equal both + prev-only + next-only), `TEMPORAL_DELTA_INVALID`, `TEMPORAL_PAIR_SUMMARY_INVALID` |

What a delta holds, per researcher present in both windows (`presence = BOTH`; `PREV_ONLY` and `NEXT_ONLY` rows are kept, with null deltas, so departures and arrivals are counted): change in distinct coauthors C, average team size A and maximum team size M; change in participation coefficient and in cross-community degree; the size of the researcher's component in each window and the Jaccard overlap of the two component member sets; and the Jaccard overlap of the researcher's community member sets. Every row carries the inclusion rule and a `limitation` text. Method and limits are in section 7.

Export. The temporal tables are written per pair and listed in the S3 load manifest only; the Neptune, DynamoDB and S3 Vectors manifests contain no pair table (SOURCE: `reports/09`, `reports/10`; unit-tested per `reports/10`, not replayed). The DynamoDB key design for them is left to storage-engineer.

### 4.10 J10: semantic-context preparation (`SemanticSummaries`)

| Item | Detail (SOURCE) |
|---|---|
| Inputs | persisted metrics, bridge, component, community frames and path evidence; canonical researchers; works |
| Outputs | `SEMANTIC_SUMMARIES` (`SemanticSummary` v1) with kinds `RESEARCHER_PROFILE`, `COMMUNITY`, `COLLABORATION_PATH`, `WORK` |
| Window / layout | one directory per window for the windowed kinds (`.../semantic-summary/graph=<g>/window=<w>/...`) and one directory without a window for works |
| Joins | shuffle joins of persisted frames on id columns; nothing broadcast except the window table; one window function for the top-N; text is built in `mapPartitions` |
| Cache / checkpoint | none beyond the inputs |
| Driver | counts only |
| Counters | `SEMANTIC_SUMMARIES_RESEARCHER_PROFILE`, `SEMANTIC_SUMMARIES_COMMUNITY`, `SEMANTIC_SUMMARIES_COLLABORATION_PATH`, `SEMANTIC_SUMMARIES_WORK`, `SEMANTIC_TOPIC_SUMMARIES` (always 0) |
| Invariants | `SEMANTIC_PROFILE_COUNT` (profiles equal the sum over windows of min(top-N, researchers)), `SEMANTIC_COMMUNITY_AND_PATH_COUNT`, `SEMANTIC_SUMMARY_INVALID`, `SEMANTIC_WORK_SUMMARY_INVALID` |

The text is rendered ONLY from computed columns and source records, as a deterministic function of the input row: no randomness, no model call, no invented metric. Each summary lists in `facts` every number or name it states and in `sourceRecordIds` the records it draws on (researchers, works, `cae:` edges, `cc:`, `cm:`, `pth:` ids), so a verifier can regenerate the text. Every summary states in its text that the identity policy is unvalidated.

Volume (a cap, not a sample): `RESEARCHER_PROFILE` covers the top `summaryResearchersPerWindow` (default 10) researchers of each window by distinct coauthors C, ties by researcher id; the others have no summary. `COMMUNITY` covers all communities of all windows. `COLLABORATION_PATH` covers all path-evidence rows. `WORK` covers the `summaryWorks` (default 20) works with the most author mentions, not windowed. `TOPIC`: none, because the DBLP cohort has no topics; this is counted, not invented. Embeddings are S08 (rag-engineer); this job does not embed.

### 4.11 J11: graph export and load manifests (`GraphExport`)

| Item | Detail (SOURCE) |
|---|---|
| Inputs | canonical researchers, works, topics, institutions, flat authorship, `COAUTHOR_EDGES`, the written table references |
| Outputs | `NODES` (`GraphNode` v1, no window), `EDGES` (`GraphEdge` v1: `AUTHORED` without a window, `COAUTHORED_WITH` one directory per window), four load manifests |
| Nodes | one `Researcher` node per canonical researcher, one `Work` node per work, one `Topic` and one `Institution` per exported topic and institution. `nodeId` is the entity's own stable id. `Venue` and `AuthorMention` nodes are NOT exported (no venue table; mentions are the supporting records of AUTHORED edges) |
| Edges | `AUTHORED` (researcher to work), one per (researcher, work), supported by the researcher's mention ids on that work. `COAUTHORED_WITH` built with `GraphEdge.fromCoauthorEdge`, carrying joint count, first and last year and window years as properties |
| Shuffles | one aggregation for AUTHORED (`researcherId, workId`); no shuffle for the node tables |
| Driver | counts; the load manifests are small JSON |
| Counters | `GRAPH_NODES`, `GRAPH_AUTHORED_EDGES`, `LOAD_MANIFESTS`, `OUTPUT_ROWS_<table>` per table, `AUDIT_ROWS_DECODED` |
| Invariants | `GRAPH_NODE_COUNT`, `GRAPH_AUTHORED_EDGE_COUNT`, `GRAPH_COAUTHORED_EDGE_COUNT`, `GRAPH_EDGE_IDS_SHARED_ACROSS_WINDOWS` (must be 0), `GRAPH_NODE_INVALID`, `GRAPH_AUTHORED_EDGE_INVALID`, `GRAPH_COAUTHORED_EDGE_INVALID`, `AUDIT_ROW_FAILED_CORE_DECODE`, `OUTPUT_COUNT_MISMATCH_<table>` |

Load manifests are MANIFESTS ONLY: Spark loads nothing. Paths: `<out>/analytics/v1/_load/graph=<g>/run=<id>/<target>-load-manifest.json` for Neptune (`NODES`, `EDGES`), DynamoDB (analytic tables), S3 Vectors (`SEMANTIC_SUMMARIES`) and S3 (all tables). They hold logical names from `LoadNames`, the written tables with their row counts READ BACK from the Parquet, the windows, and the policy versions. Four manifests were written in the recorded runs (`LOAD_MANIFESTS` = 4, MANIFEST-READ for runs 0010 and 0011). See section 9 for what is a placeholder.

## 5. Bridge, community and participation measures

SOURCE: `Bridges` scaladoc and core `BridgeMeasure`. With `k_s` the number of coauthors of researcher r in community s, and `degree = sum_s k_s` (distinct coauthors in the edge table):

| Measure | Definition |
|---|---|
| `crossCommunityDegree` | coauthors outside r's own community |
| `distinctCommunitiesConnected` | the number of OTHER communities among those coauthors |
| `participationCoefficient` | `1 - sum_s (k_s / degree)^2`; 0 when degree is 0 |

Limitations (recorded in the `AlgorithmSpec` of the run manifest and the scaladoc):
- Every value depends on the community method, its seed and its resolution; another assignment gives other values.
- A researcher with low degree has extreme coefficients: degree 1 always gives 0; degree 2 split across two communities gives 0.5. Hand-checked fixture value: a bridge endpoint has participation 0.375 (AGENT-REPORTED, `reports/06`).
- The measures count distinct coauthors and ignore the weight (joint publication count) of a tie.
- They say nothing about brokerage between components: a researcher in a one-community component has all-zero values.
- NO BETWEENNESS is computed (`approximateBetweenness` is absent). An unbiased sampled betweenness needs a Brandes accumulation per sampled source, which this step did not budget (SOURCE). Cross-community degree is a local count, not a shortest-path measure.
- Conditional on the unvalidated identity policy.

## 6. Algorithms and their limits

### 6.1 Connected components: min-label propagation (J4)

Every (window, researcher) is a node. The label starts as the researcher id; each round the label becomes the minimum of the node's own label and its neighbours' labels. At the fixed point every node of a component holds the smallest researcher id of that component (unsigned UTF-8 order), which is the `smallestMemberId` that names the component.
- Rounds are about the diameter of the largest component plus one, not logarithmic. A very long chain graph needs many rounds; the cap `maxIterations` (default 100) turns a non-converged run into the visible failure `CONNECTED_COMPONENTS_NOT_CONVERGED`, and a non-converged result is partial. Hence the status `DIFFERENT_COMPONENTS` in J5 is only claimed when this job converged.
- Components are those of the coauthor EDGE table of each window. A pair that Hadoop did not emit (oversize team) does not connect.
- A window is a snapshot of its own works; components of different windows are not tracked as the same component.
- An over-merged researcher can join two real components (identity policy unvalidated).

### 6.2 K-core: h-index iteration (J8)

Coreness of a researcher is the largest k such that the researcher is in the k-core of the window's simple undirected coauthor graph (edge weights ignored; a pair is one edge). Method of Montresor, De Pellegrini and Miorandi: start with `est(v) = degree(v)` and repeat `est(v) = min(est(v), h(estimates of neighbours))`, where h of a multiset is the largest h such that at least h values are at least h. The sequence is non-increasing and converges to the coreness.
- Coreness measures embedding in a dense subgraph. It does not measure influence or collaboration quality, and it ignores how many works support an edge.
- It is computed on the edge table only, so a researcher whose coauthors are missing from the Hadoop pair candidates has a lower coreness than the team implies.
- The result is checked by a local certificate (`K_CORE_LOCAL_CERTIFICATE`), which tests a necessary property, not the whole decomposition. Hand-checkable fixtures asserted per window coreness maps (AGENT-REPORTED, `reports/04`).

### 6.3 Communities: seeded semi-synchronous label propagation (J6)

SOURCE: `Communities` object and scaladoc.
- Every researcher with at least one coauthor starts with its own id as label.
- Each researcher belongs to one of two update classes, `pmod(hash(seed, researcherId), 2)`. Round r updates only the researchers of class `r mod 2`.
- An updating researcher takes the label with the largest total vote. Every neighbour votes for its label with the weight of the edge (the sum of `jointPublicationCount`). The researcher votes for its own label with weight 1 (a lazy self-vote). Ties go to the smallest label.
- Why the self-vote: without it, two adjacent researchers of one update class swap labels forever (observed on a single coauthor edge). With it, the larger of two tied labels yields.
- Oscillation damping: a researcher that has changed label `MaxMoves` = 8 times is FROZEN and stops changing (`Communities.scala` line 76 and the update condition `col("nm") < lit(MaxMoves)` at line 167). Even with the self-vote, adjacent researchers can still chase each other's labels (observed on the DBLP 1k cohort: no convergence in 100 rounds without damping, which is the failed run 0005 in section 11). The cap bounds the total number of label changes, so the run terminates. DAMPING IS A PRAGMATIC TERMINATION GUARANTEE, NOT A PRINCIPLED COMMUNITY PROPERTY (`reports/06`). A frozen researcher's community may not be locally optimal.
- Stop: `converged` means TWO CONSECUTIVE ROUNDS (one per update class) WITHOUT A CHANGE (`streak < 2` in the loop condition, `Communities.scala` line 145); otherwise `maxIterations` ends the loop with `converged = false` and the invariant `COMMUNITIES_NOT_CONVERGED`.
- What `converged` does and does not say, and the damping threshold (review-1 finding F8, repaired; SOURCE re-checked by the author). `converged = true` says only that the last two rounds changed nothing; frozen researchers can be part of that quiet state. The run therefore reports the damping separately and bounds it:
  - frozen researcher-windows are counted as `COMMUNITY_DAMPED_RESEARCHERS = n`;
  - below `Communities.MaxDampedFraction = 0.10` of the researcher-windows (`nodes`, the same population as the `RESEARCHER_WINDOWS` counter) the run is CONVERGED-WITH-DAMPING: the counter `COMMUNITY_CONVERGED_WITH_DAMPING = 1`, the `AlgorithmSpec` parameters `convergence` = `converged-with-damping`, `dampedResearchers` and `dampingThreshold`, and the status stays `COMPLETED`;
  - above the threshold it is the INVARIANT FAILURE `COMMUNITY_DAMPING_EXCEEDS_THRESHOLD` ("more than 10 % of researcher-windows were frozen by label-propagation damping"), which makes the run `COMPLETED_WITH_INVARIANT_FAILURES` (`AnalyticsRun.scala` lines 303-320).
  - The real 1k runs are below it: 64 of 2282 researcher-windows (2.8 %) in the default variant and 102 of 2472 (4.1 %) in noFC (MANIFEST-READ for `COMMUNITY_DAMPED_RESEARCHERS` 64 and 102 and `RESEARCHER_WINDOWS` 2282 and 2472 in runs 0014 and 0015; the percentages are the author's division of those two counters). MANIFEST-READ, run 0014: `COMMUNITY_CONVERGED_WITH_DAMPING` = 1, `CHECK_COMMUNITY_DAMPING_EXCEEDS_THRESHOLD_VIOLATIONS` = 0, `convergence` = `converged-with-damping`, `dampedResearchers` = `64`, `dampingThreshold` = `invariant failure above 10 % of researcher-windows`.
  - A run whose frozen-researcher share stays BELOW 10 % is reported as CONVERGED-WITH-DAMPING, which is a distinct, named state: not "clean convergence" and not an invariant failure. Both recorded variants are in it.
  - The threshold predicate `Communities.dampingExceedsThreshold(damped, researcherWindows)` is now UNIT-TESTED ACROSS ITS BOUNDARY (review-2 finding N6, repaired; SOURCE: `modules/spark/src/test/scala/scholarchain/spark/AnalyticsRunSpec.scala` lines 444-450, read by the author, not run). The asserted cases are `(0, 100)` false, `(10, 100)` false ("exactly 10 %, not above"), `(11, 100)` true, `(64, 2282)` false ("the real default run"), `(102, 2472)` false ("the real noFC run"), `(1, 0)` false, `(300, 2282)` true. Before that repair only the 0-violation case was asserted, so the FIRING path was untested. The predicate itself is `researcherWindows > 0L && damped.toDouble > MaxDampedFraction * researcherWindows.toDouble` (`Communities.scala` lines 93-94): the comparison is STRICTLY GREATER, so exactly 10 % passes, and a run of zero researcher-windows never exceeds the threshold. AGENT-REPORTED, not observed by the author: that these tests pass. The author ran no test.
  - THE 10 % THRESHOLD IS A DOCUMENTED JUDGEMENT, NOT DERIVED from any theory, experiment or gold standard (`repairs.md`: "The threshold is a judgement, not derived"; the `MaxDampedFraction` scaladoc says "10 % is well above that"). It was chosen above the observed 2.8 % and 4.1 %. Nothing establishes that a run just under it is a good partition or that one just over it is bad. A unit test of the boundary tests the PREDICATE, not the choice of 0.10.
  - Review-2 finding N14, informational, no owner required: the damping denominator is `nodes.count()`, the researcher-window population, which INCLUDES researcher-windows that can never be damped. The reviewer ruled it "moot on this cohort and accurately documented".
- Researchers without a coauthor are communities of one. A community is named by its smallest member (`StableIds.communityId` with the algorithm, version and seed).
- Determinism: no random numbers. The seed only picks the update class by hash, so equal input and seed should give equal output.
- Limits: label propagation finds A partition, not THE partition; another seed can give different communities on the same graph. NO seed comparison was done and NO modularity or community-quality check exists (`reports/06` open item). Small or sparse windows give many tiny communities. A community is not a research group and is not tracked across windows.

### 6.4 Paths and estimates (J5)

See 4.5. Limits: hop count only; edges only as Hadoop emitted pair candidates; a path inside one window is not evidence that two researchers know each other beyond the listed joint works; `NO_PATH_WITHIN_BOUND` is not "no path"; the seeded pair selection puts both endpoints in one component by construction, so on the real run FOUND for every pair says nothing about cross-component or long-path behaviour (`reports/06`).

### 6.5 No exact betweenness, no all-pairs paths, no collected graph

Stated in the `AlgorithmSpec`s and the scaladoc: betweenness is not computed; path work is bounded multi-source BFS from selected sources; the graph is never collected.

## 7. Temporal method (J9)

- Windows compared: consecutive yearly snapshots only, same inclusion rule. Range windows are never compared, and windows with different inclusion rules are not compared (`TimeWindow.comparable`).
- Per researcher present in both windows: change in C, A, M, participation coefficient and cross-community degree.
- Component change: the component sizes in each window and the Jaccard overlap `|P n N| / |P u N|` of the member sets P and N.
- Community change: communities are NOT tracked across windows. Community ids differ between windows because an id is named by the window's smallest member. The "community change" of a researcher is the Jaccard overlap between the member sets of the researcher's community in the previous and in the next window (1.0 = same members, always above 0 because the researcher is in both). It describes the researcher's surroundings, not a continuing community. THERE IS NO CROSS-WINDOW COMMUNITY TRACKING.
- Comparable windows only: each row carries the inclusion rule and a limitation text saying so, plus "A delta describes two windows of a sparse sample; a researcher absent from a window may simply have no work in it".
- On the 1k sample, almost no researcher appears in two consecutive years (2010 to 2011: 2, 2016 to 2017: 1, others 0, AGENT-REPORTED, `reports/08`), so the deltas are almost all arrivals and departures. The temporal output exists and is counted but is not a meaningful change measure on this sample (`reports/10`).

## 8. Known incompleteness

Stated plainly so that no later reader treats the graph as complete.

1. Hadoop oversize teams emit no pairs. J08 emits no pairs for a team above `maxTeamSize` (see [hadoop-jobs.md](hadoop-jobs.md)), so such a work adds no edge, no component link and no k-core support. J3 still counts those works for P, C, T, A and M because it uses the resolved teams. The 1k cohort has no oversize team (`reports/05`), so the gap counters were 0 there and this path is not exercised on real data (the cohort `large=30 max=500` setting is from `reports/05`).
2. A pair candidate names only the FIRST mention of each `exact-v1` researcher on a work. A second mention of the same `exact-v1` researcher is not paired (SOURCE: `AlgorithmSpecs.coauthorGraph`).
3. No venue table. J09 has no venue family; `VENUES` is not produced, `Venue` nodes are not exported (human decision recorded in `reports/08`: "No venue table (human decision)").
4. Topics and institutions are empty in the DBLP cohorts (DBLP carries none; J09 `topic` and `institution` counts are 0, MANIFEST-READ for the inputs). So there are no `HAS_TOPIC` edges, no topic or institution nodes, and no topic summaries.
5. Placeholders in the load manifests. Logical names (`scholarchain-graph`, `scholarchain-analytics`, `scholarchain-summaries`, `scholarchain-curated`, key prefix `analytics/v1/`), the embedding dimension 1024, the cosine metric, the DynamoDB key design and the Neptune `OPENCYPHER_CSV` choice are PLACEHOLDERS (SOURCE: `LoadNames` scaladoc; AGENT-REPORTED, `reports/08`). The files are Parquet; Phase 7 must convert. Untested with any loader.
6. Window-scoped `COAUTHORED_WITH` edge ids. `GraphEdge.edgeId` (`ge:`) originally had no window, so the same pair with identical supporting works got one id in every window (441 such ids in run 0009, AGENT-REPORTED). The human chose option (a), a window-scoped `ge:` id for windowed edge types (`reports/09`; recorded by the orchestrator, "not in `human-decision.md`"). `GRAPH_EDGE_IDS_SHARED_ACROSS_WINDOWS` is now an invariant (0 expected) and run 0010 holds 0 (AGENT-REPORTED `reports/10`; MANIFEST-READ: `CHECK_GRAPH_EDGE_IDS_SHARED_ACROSS_WINDOWS_VIOLATIONS` = 0 in run 0010). Consequences: (i) the earlier runs 0003 to 0009 carry the stale ids and must be regenerated before any Phase 7 use (`reports/10`); (ii) `CoauthorEdge` ids (`cae:`) are a function of pair, years and policy only, so `AnalyticsConfig` refuses two windows with the same year interval. A different `CoauthorEdge` per window with the same interval would need a core change.
7. Aggregate provenance is snapshot-level (`j09-export:<hadoop run id>`), section 2.8.
8. `ResearcherMetrics` has no row-level window id or identity policy version (schema v2 would be needed); both are carried by the path and the manifest.
9. Temporal results are not meaningful on the 1k sample (section 7).
10. The legacy envelope shim was removed (`reports/08`). The cross-module tests were migrated (`reports/07`). The old Spark half no longer consumes `BoundedLinkageRunner` output, so the linkage-envelope-to-Spark link is no longer exercised (`reports/07`, AGENT-REPORTED).
11. Discrepancy recorded, not resolved: the legacy `DblpMapReduce` accepts 5 works and 13 mentions (2 rejected) on the DBLP sample, while the J01 to J09 chain exports 7 works and 14 mentions from the same file (`reports/07`). Not investigated. This is a Hadoop-side question, not a Spark defect.
12. No output row carries the entity-resolution run id (review-1 finding F4, section 2.8). The run manifest is the link, and the run REFUSES TO WRITE ANY OUTPUT when the cluster-assignment file holds no valid record or no readable ER run id (review-2 repairs N1 and N3; the two refusals are before job 1, after the input frames are read and counted). But a consumer that holds only a row MUST FETCH THE MANIFEST: the row itself does not identify the ER run. Whether a row-level field is needed is a HUMAN DECISION.
13. The 10 % damping threshold of label propagation is a judgement, not a derived bound (section 6.3), and `converged = true` can include frozen researchers. A run that stays below the threshold with some frozen researchers is reported as converged-with-damping, a named state rather than clean convergence. The threshold PREDICATE is now unit-tested across its boundary (review-2 repair N6, section 6.3); the CHOICE of 0.10 is still untested and unjustified by anything but the observed 2.8 % and 4.1 %.
14. *Phase 11 (2026-11-11; uncommitted, human gate open; the phase's full `sbt check` passed, see the Phase 11 note at the top). Spark does not see the entity-resolution flags (finding G2-1, human decision 14, "Document as a limit").* Phase 11 made entity resolution flag a merged cluster whose ORCID is also asserted outside it (`CLUSTER_ORCID_DISPUTED`) and members chained into a cluster without being compared (`CLUSTER_CHAINED_PAIR_NOT_EVALUATED`, `CLUSTER_CHAINED_PAIR_UNRESOLVED`). These flags are written only to the ER `decisions.jsonl` and `run-summary.json` ([entity-resolution.md](entity-resolution.md) sections 7 and 9). Spark reads `ClusterAssignment`, which carries no flag. So J1 takes `matchConfidence` from the assignment's confidence (SOURCE, read 2026-11-11: `CanonicalTables.scala` line 158, `col("a_conf").as("matchConfidence")`) and `resolutionConfidence` as the minimum of it (line 240), and for a chained identity that value can still be 1.0 with no chain marker on the researcher row, the graph node, storage or the RAG runtime (review [report 17](agent-runs/phase-11/reports/17-code-reviewer-repair-review-G2.md), G2-1, by reading). A disputed ORCID shows downstream only as an `scr:` researcher id in place of `orcid:`. Carrying a flag would need a core contract change plus ER and Spark changes and regenerated outputs; none is made in Phase 11. The Spark module was not changed in Phase 11 (AUTHOR, `git status --short modules/spark` printed nothing on 2026-11-11; [STATE.md](agent-runs/phase-11/STATE.md) lists no spark repair).
15. *Phase 11 (2026-11-11), B7 (review [report 07](agent-runs/phase-11/reports/07-code-reviewer-pass-B.md), LOW):* checkpoint files are never deleted (already disclosed in section 2.6). On EMR with S3 as the output root every run would leave every iteration's state, an unbounded storage cost with no lifecycle rule. Owner of a lifecycle rule: infra-engineer; an optional cleanup step: spark-engineer. Not changed.

## 9. Placeholders and not-yet-decided items for Phase 7

- Venue table: none.
- Load manifest names and dimensions: placeholders (8.5).
- Neptune format and DynamoDB key design for pair-scoped temporal tables: not designed.
- Spec layout versus implemented layout: not reconciled (2.4).
- Loader convention for edge ids is now resolved by the window-scoped id (8.6), but no loader has consumed it.

## 10. Graph-correctness measures

The Phase 6 gate (spec lines 2086 to 2100, group 2 "Graph correctness") asks for referential integrity, duplicate rate, orphan rate, coauthor-edge support rate, known small-graph degree, component, path, community, bridge and k-core tests, and a sampled provenance audit. These are reported here as COUNTS FROM THE RUN, not as rates, and are SEPARATE from every entity-resolution number. The ER counts in [entity-resolution.md](entity-resolution.md) (accepts, rejects, clusters) say nothing about these, and these say nothing about identity correctness.

How each measure maps to the code (SOURCE; there is no counter literally named "orphan rate" or "duplicate rate"; the closest counts are listed and a rate would be a violation count divided by its table's row count, which no code computes):

| Measure | Counters in the run (each should be 0) |
|---|---|
| Referential integrity | `COAUTHOR_EDGE_ENDPOINT_MISSING_RESEARCHER`, `COAUTHOR_EDGE_SUPPORT_WORK_MISSING`, `AUTHORSHIP_POINTS_TO_MISSING_WORK`, `AUTHORSHIP_POINTS_TO_MISSING_RESEARCHER`, `AUTHORSHIP_POINTS_TO_MISSING_INSTITUTION`, `PAIR_CANDIDATE_UNMAPPED` |
| Duplicates | `COAUTHOR_EDGE_DUPLICATE_ID`, `DUPLICATE_WORK_ID`, `DUPLICATE_ASSIGNMENT_FOR_MENTION`, `GRAPH_EDGE_IDS_SHARED_ACROSS_WINDOWS`, `COAUTHOR_EDGE_PAIR_ORDER` |
| Orphans | `ASSIGNMENT_WITHOUT_MENTION`, `MENTION_WITHOUT_ASSIGNMENT`, `MENTION_NOT_PRESERVED`. A graph-level orphan-node check (a researcher with no edge) is not a violation counter; researcher-windows with no coauthor appear as `SINGLETONS_<WINDOW>` counts. Whether any dedicated orphan-node check exists is UNVERIFIED |
| Coauthor-edge support | `COAUTHOR_EDGE_WITHOUT_SUPPORT`, `EDGE_NOT_SUPPORTED_BY_TEAMS`, `COAUTHOR_EDGE_WITHOUT_PROVENANCE`, `COAUTHOR_EDGE_TIME_WINDOW_INVALID`, and the coverage counters `TEAM_PAIRS_WITHOUT_CANDIDATE`, `EDGES_WITH_FEWER_JOINT_THAN_TEAMS`, `RESEARCHER_WINDOWS_WITH_UNEDGED_COAUTHORS` (the last three measure the reverse direction, what the edges lack) |
| Small-graph correctness | unit and fixture tests (components, k-core, paths, communities, bridge); runtime certificates `EDGE_ENDPOINTS_IN_DIFFERENT_COMPONENTS`, `COMPONENT_MEMBERSHIP_CONSERVATION`, `K_CORE_LOCAL_CERTIFICATE`, `COMMUNITY_*_CONSERVATION`, `COMMUNITY_EDGE_ACCOUNTING`, `BRIDGE_CROSS_DEGREE_HANDSHAKE`. Fixtures: AGENT-REPORTED; the author did not run them |
| Sampled provenance audit | `AUDIT_ROWS_DECODED` and `AUDIT_ROW_FAILED_CORE_DECODE`: up to `auditSampleSize` (25) rows per output table are read back from the written Parquet, converted to JSON and decoded by the core codec, which re-validates provenance and derived ids |

The audit is a sample, not a proof. The code takes the first rows Spark returns (`limit(n)` on the table), not a random sample; whether those are representative is UNVERIFIED. Table-level full-scan checks (the `*_RECORD_INVALID` counters) validate every row with the core validators during the run.

Observed in the recorded runs (AGENT-REPORTED, `reports/06`, `08`, `10`): all these counters were 0 in runs 0003, 0004, 0007, 0008 (graph-correctness counts), and run 0009 and 0010/0011 reported no invariant failures. Audit rows decoded: 196 in run 0003 (`reports/06`), 421 in run 0009 (`reports/08`), 467 in runs 0010 and 0011 (`reports/10`), all with 0 failures. MANIFEST-READ: run 0010 and 0011 `AUDIT_ROWS_DECODED` = 467 and `CHECK_AUDIT_ROW_FAILED_CORE_DECODE_VIOLATIONS` = 0; all 66 `CHECK_*` counters of run 0010 equal 0. The same holds in runs 0014, 0015, 0016, 0017 and in the current runs 0018 and 0019 (MANIFEST-READ for all six: `AUDIT_ROWS_DECODED` = 467, `invariantFailures` empty, and no `CHECK_*` counter non-zero). The `CHECK_*` population is 68 in 0014 to 0017 and **67** in 0018 and 0019, because the final round deleted the check `ER_RUN_LINK_MISSING` (section 4 counter-population table, review-3 finding R1). The one check added at the review-1 repairs that survives is `COMMUNITY_DAMPING_EXCEEDS_THRESHOLD`.

A zero here means the graph is consistent with its inputs on this 1k sample. It does not mean the researchers are correctly identified, and it does not mean the graph is complete (section 8).

## 11. Real-run facts (DBLP 1k cohort)

Scope for all numbers in this section: the DBLP 1k cohort only (1000 works, 2402 mentions, years 1997 to 2018), local mode `local[4]`, one machine. No scaling claim and no timing claim is made or supported. All numbers are AGENT-REPORTED in the cited report unless marked MANIFEST-READ, and none was independently replayed by the author. All are conditional on `er-researcher-v1` and `er-researcher-v1-noFC`, both UNVALIDATED. Outputs live under the gitignored `target/` directories and are reproducible only from the uncommitted working tree.

Inputs (`reports/05`, AGENT-REPORTED; MANIFEST-READ for counts in the run manifest inputs): Hadoop J09 export run `run-6a1b2c3d-0002-4000-8000-000000000002`, dataset `dblp`, version `2026-11-01`: 1000 works, 2402 mentions, 1000 teams, 1996 pair candidates, 0 topics, 0 institutions. ER run `run-6a1b2c3d-0001-4000-8000-000000000001` (default) with 2402 assignments; `-0002` is the noFC ER run. Windows (MANIFEST-READ): 23, `year-1997` to `year-2018` plus `since-2015` (2015 to 2018). Seed 20261105 (the default).

### 11.1 Runs

| Run | Variant | What | Status |
|---|---|---|---|
| 0003 | default | jobs 1 to 4 and 8 | COMPLETED |
| 0004 | noFC | jobs 1 to 4 and 8 | COMPLETED |
| 0005 | default | jobs 1 to 8 | FAILED RUN: `COMPLETED_WITH_INVARIANT_FAILURES`, `COMMUNITIES_NOT_CONVERGED` |
| 0007 | default | jobs 1 to 8 after the fix | COMPLETED |
| 0008 | noFC | jobs 1 to 8 after the fix | COMPLETED |
| 0009 | default | jobs 1 to 11 | COMPLETED (stale `COAUTHORED_WITH` edge ids) |
| 0010 | default | jobs 1 to 11 with window-scoped edge ids | COMPLETED (superseded by 0014) |
| 0011 | noFC | jobs 1 to 11 with window-scoped edge ids | COMPLETED (superseded by 0015) |
| 0014 | default | jobs 1 to 11 after the review-1 repairs F3, F4, F5, F8, F9, F11 | COMPLETED (superseded by 0016) |
| 0015 | noFC | jobs 1 to 11 after the review-1 repairs | COMPLETED (superseded by 0017) |
| 0016 | default | jobs 1 to 11 after the review-2 repairs N1, N2, N3, N4, N6, N8, N9: the FIRST RUN WITH THE REAL REFUSALS | COMPLETED (superseded by 0018) |
| 0017 | noFC | jobs 1 to 11 after the review-2 repairs | COMPLETED (superseded by 0019) |
| 0018 | default | jobs 1 to 11 after the FINAL ROUND (frame tracking, deletion of the dead `ER_RUN_LINK_MISSING` check): the first run without that counter | COMPLETED. CURRENT RECORD |
| 0019 | noFC | jobs 1 to 11 after the final round | COMPLETED. CURRENT RECORD |

(Run 0006 is not described in any report; UNVERIFIED what it was. Run ids 0012 and 0013 are the entity-resolution review-1 F2 reruns, not Spark runs: `repairs.md`.) Statuses are AGENT-REPORTED, including 0018 and 0019, whose attribution is recorded in [`agent-runs/phase-06/command-output.md`](agent-runs/phase-06/command-output.md) (see the note below). MANIFEST-READ confirms the status for 0003, 0004, 0005, 0007, 0008, 0009, 0010, 0011, 0014, 0015, 0016, 0017, 0018 and 0019.

**Runs 0018 and 0019: attribution, and the narrower caveat that remains (review-3 finding R11).** Review 3 recorded that "no cohort run exists for the reviewed tree: runs 0016/0017 predate the final round, so the counter record is unchanged by inference, not by observation". That is superseded: two later runs exist. The author found their manifests on disk in revision 4 and reported the absence of a launch record as a gap; the gap was the record, not the runs.

- ATTRIBUTED (AGENT-REPORTED through the orchestrator, recorded in [`agent-runs/phase-06/command-output.md`](agent-runs/phase-06/command-output.md) and in its orchestrator note on the attribution): spark-engineer launched both in its FINAL REPAIR ROUND — the round that added the four `track` registrations (section 2.6) and deleted the never-firing `ER_RUN_LINK_MISSING` soft check (section 2.2) — using the recorded `AnalyticsMain` command form of section 12.1 with `code=working-tree-on-ac129cb-review3`, output `target/phase6-spark/dblp-1000-s8/` and run ids `run-6a1b2c3d-0018-4000-8000-000000000018` and `-0019-...-000000000019`. Its report states both exited 0, `COMPLETED`, no invariant failures, and exactly one counter gone versus 0016/0017. The orchestrator records that it did not launch them and did not observe their output directly, so spark-engineer's report is the source. That change set is the one review pass 3 then read, and the orchestrator's `sbt -batch check` EXIT=0 (786/150/104/56/274/43) ran on that tree afterwards (section 12.1).
- MANIFEST-READ by the author on 2026-11-06, independently of that report: `COMPLETED`, `invariantFailures` empty, 208 counters of which **67 are `CHECK_*`** and none non-zero, `CHECK_ER_RUN_LINK_MISSING_VIOLATIONS` absent, `ER_RUNS` 1, manifest modification times 2026-11-06 00:05:01 (0018) and 00:07:26 (0019), `codeVersion` `working-tree-on-ac129cb-review3`. **The 67 figure is MANIFEST-READ from these two attributed runs, not inferred by arithmetic.**
- CARRIED OPEN ITEM, on the narrower ground only. Nothing in the artifacts themselves ties them to the reviewed tree: `codeVersion` is a caller-supplied label that identifies no tree (section 2.7), so the match rests on spark-engineer's report and the orchestrator's check, not on the key or on any content digest. That is the ordinary consequence of the open `code=` item in section 2.7, not a defect of these two runs, and it is why this document does not call them a replay. It stays open until a tree-sensitive label or a committed tree makes the link checkable. Owner: orchestrator, for the `code=` label rule (section 13).

Runs 0018 and 0019 against 0016 and 0017 (MANIFEST-READ by the author on 2026-11-06, read-only `python3 -I` script):

- Both `COMPLETED`, `invariantFailures` empty, no non-zero `CHECK_*` counter among the 67.
- EVERY COUNTER IS IDENTICAL IN VALUE to run 0016 (for 0018) and to run 0017 (for 0019), with ONE subtraction: `CHECK_ER_RUN_LINK_MISSING_VIOLATIONS` is gone. No counter is new in 0018 or 0019, and no shared counter differs in value.
- All 21 output tables carry identical `recordCount` values between 0016 and 0018, and all seven manifest inputs are identical (the six J09 families at `producerRunId` `...-0002` and the `cluster-assignment` input at `...-0001`, `er-researcher-v1`, 2402 records).
- `configDigest` is byte-identical to 0016's (`sha256:6ead8d7a22a37f...` for 0018) and to 0017's (`sha256:0fb902b260b9a0...` for 0019). The `reproducibilityKey` differs again for the one reason given in section 2.7: a different `code=` label.
- **So every number in sections 11.2, 11.3 and 11.4 stands unchanged for 0018 and 0019, and the MANIFEST-READ marks in those sections may be read against them as well.** The chain of equality is now: 0010/0011 = 0014/0015 (plus three new counters) = 0016/0017 (plus `ER_RUNS`) = 0018/0019 (minus `CHECK_ER_RUN_LINK_MISSING_VIOLATIONS`).
- The runs were NOT replayed by the author, who ran no `sbt` command and no Spark job in this revision.

Runs 0016 and 0017 (MANIFEST-READ by the author on 2026-11-05, `target/phase6-spark/dblp-1000-s7/`, read-only `python3 -I` script):

- Both `COMPLETED`, `invariantFailures` empty, no non-zero `CHECK_*` counter among the 68.
- EVERY COUNTER IS IDENTICAL IN VALUE to run 0014 (for 0016) and to run 0015 (for 0017), with ONE addition: the new counter `ER_RUNS = 1`. The author's comparison found no counter present in 0014 and absent in 0016, no counter present in 0016 and absent in 0014 other than `ER_RUNS`, and no shared counter with a different value. The same holds for 0015 against 0017. **So the F-C with/without comparison in section 11.4 and every number in 11.2 and 11.3 stand unchanged, and the MANIFEST-READ marks there may be read against 0016 and 0017 as well.**
- `AUDIT_ROWS_DECODED` 467 in both; `COMMUNITY_DAMPED_RESEARCHERS` 64 (of `RESEARCHER_WINDOWS` 2282) and 102 (of 2472); `COMMUNITY_CONVERGED_WITH_DAMPING` 1 in both.
- The `configDigest` of 0016 is byte-identical to 0014's (`sha256:6ead8d7a22a37f...`) and 0017's to 0015's (`sha256:0fb902b260b9a0...`). Their `reproducibilityKey` nevertheless DIFFERS (0016 `sha256:87608ebe4bdb32a8...`, 0017 `sha256:45272ac832f17822...`), for ONE reason only: a different `code=` label was passed (`working-tree-on-ac129cb-review2` instead of `working-tree-on-ac129cb`). That is the evidence for the caveat in section 2.7 and the reason the runs here are compared counter by counter, never by key.
- The runs themselves were NOT replayed by the author: no `sbt` command and no Spark job was run while writing this revision (test-engineer held `sbt`). The launch is AGENT-REPORTED.

Why 0018 and 0019 supersede 0016 and 0017, which superseded 0014 and 0015, which in turn superseded 0010 and 0011: the Spark code changed at each repair round, so each older pair of manifests was written by code that no longer exists. 0014/0015 record the review-1 repairs but still carry the tautological post-manifest self-check that review 2 found unreachable (finding N1, section 2.7) and no `ER_RUNS` counter. 0016/0017 were the first produced by code with the real refusals, but they still carry the dead `ER_RUN_LINK_MISSING` check that the final round deleted (review-3 finding R1, section 2.2). Only 0018/0019 were produced by code without it — subject to the provenance caveat above, which is why they are not called a replay of the reviewed tree. In every round THE RESULTS DID NOT CHANGE: the counter comparisons above and below are the evidence. Why 0014 and 0015 superseded 0010 and 0011: the Spark code changed in the review-1 repairs, so the older manifests carry the inaccurate lineage text ("eager Dataset.checkpoint every round") and no convergence field. The RESULTS did not change. The runs themselves were NOT replayed by the author; what the author did on 2026-11-05 is a MANIFEST-READ comparison of the written manifests with a read-only `python3 -I` script: run 0010 and run 0014 hold 205 and 208 counters; the 205 shared counters are EQUAL IN VALUE without exception, and the three counters new in 0014 are `COMMUNITY_CONVERGED_WITH_DAMPING`, `CHECK_COMMUNITY_DAMPING_EXCEEDS_THRESHOLD_VIOLATIONS` and `CHECK_ER_RUN_LINK_MISSING_VIOLATIONS`. The same holds for 0011 against 0015. Both new runs are `COMPLETED` with `invariantFailures` empty and no non-zero `CHECK_*` counter. This matches the spark-engineer's report (`repairs.md`, AGENT-REPORTED: "All counters equal runs 0010/0011 apart from the three new ones"). Every number in sections 11.2, 11.3 and 11.4 therefore stands for 0014 and 0015 as well, and now also for 0016, 0017, 0018 and 0019, and the MANIFEST-READ marks in those sections may be read against any of the four pairs. The chain of equality is: 0010/0011 counters = 0014/0015 counters (plus three new) = 0016/0017 counters (plus `ER_RUNS`) = 0018/0019 counters (minus `CHECK_ER_RUN_LINK_MISSING_VIOLATIONS`).

Inputs of 0014, 0015, 0016, 0017, 0018 and 0019 (MANIFEST-READ, all six): the J09 export run `...-0002` for the six Hadoop families, and the ORIGINAL ER assignment files, `producerRunId` `run-6a1b2c3d-0001-...-0001` (default, 2402 records) and `...-0002` (noFC, 2402 records) — not the review-1 F2 rerun outputs 0012 and 0013. The entity-resolution-engineer reported the review-1 F2 reruns semantically identical to those files on all compared fields, "0 differences", so the Spark inputs needed no regeneration (AGENT-REPORTED, `repairs.md`; the author did not compare the assignment files).

The failed run 0005 is kept, not deleted (the Phase 6 work order forbids hiding failed runs). It is under `target/phase6-spark/dblp-1000-s3`. MANIFEST-READ: its manifest has status `COMPLETED_WITH_INVARIANT_FAILURES`, one invariant failure "label propagation did not converge within 100 iterations", and `COMMUNITY_ITERATIONS` = 100. Cause (AGENT-REPORTED, `reports/06`): label propagation oscillated and did not converge on real data. It was fixed with the self-vote and the oscillation damping; after the fix, runs 0007 and 0008 took 18 label-propagation rounds each (MANIFEST-READ: `COMMUNITY_ITERATIONS` = 18).

Defects found and fixed, all tested (AGENT-REPORTED, `reports/06`): (1) `Dataset.checkpoint` kept the replaced plan's size statistics, which compounded over rounds and hung or exhausted memory in the optimizer (fixed with `Lineage.cut`); (2) the path trace-back loop did not cut lineage (fixed); (3) label propagation oscillated and then failed to converge on real data (fixed with self-vote and damping).

Input checks (AGENT-REPORTED, `reports/06`; MANIFEST-READ for runs 0005, 0007, 0008, 0010, 0011): `PAIR_UNMAPPED` 0, `PAIR_SELF_DROPPED` 0, `PAIR_OCCURRENCES_RAW` 1996 equal to `PAIR_OCCURRENCES_DISTINCT` 1996, `MENTIONS_WITHOUT_ASSIGNMENT` 0. That self-pairs are 0 and raw equals distinct here is a property of this cohort and policy, not a guarantee: no case of a self-pair after identity resolution occurred on real data (it is covered by a fixture, `reports/04`).

### 11.2 Jobs 5 to 7 results

AGENT-REPORTED (`reports/06`), MANIFEST-READ where marked:

- Paths: 36 (default) and 34 (noFC) seeded pairs, all FOUND within the 6-hop bound, 0 rejected (MANIFEST-READ: `PATH_PAIRS_REQUESTED` 36/34 and `PATH_STATUS_FOUND` 36/34). All seeded pairs are in one component by construction, so this says nothing about cross-component or long-path behaviour on real data. Fixtures cover FOUND, NO_PATH_WITHIN_BOUND, DIFFERENT_COMPONENTS and tie-break determinism (AGENT-REPORTED).
- Path-length estimates: 333 (default) and 319 (noFC), 5 sampled sources per component of size at least 3, 20-hop cap (MANIFEST-READ: `PATH_LENGTH_ESTIMATES` 333/319; `PATH_ESTIMATE_BFS_TRUNCATED` 0).
- Communities: 886 (default) and 1045 (noFC); cross-community edges 83 and 76; researcher-windows damped (frozen) in label propagation: 64 of 2282 (2.8 %) and 102 of 2472 (4.1 %), both below the 10 % threshold, so both runs are converged-with-damping and `COMPLETED` (section 6.3). MANIFEST-READ: `COMMUNITY_DAMPED_RESEARCHERS` 64 and 102, `RESEARCHER_WINDOWS` 2282 and 2472, in runs 0010/0011, again in 0014/0015, again in 0016/0017 and again in 0018/0019; the percentages are the author's division of those counters.
- Bridge measures: crossCommunityDegree, distinctCommunitiesConnected, participationCoefficient; no betweenness.
- Singletons are 0 in every window: every researcher-window has at least one coauthor. Largest-component fractions are small because the 1k cohort is a work sample.

### 11.3 Jobs 9 to 11 results (run 0009 and 0010/0011)

AGENT-REPORTED (`reports/08`, `10`); items marked MANIFEST-READ confirmed against the manifests.

- Default run 0010: 2614 nodes (1614 researchers + 1000 works; topics and institutions 0), 2402 AUTHORED edges, 2161 COAUTHORED_WITH edges, 4 load manifests (MANIFEST-READ: `GRAPH_NODES` 2614, `GRAPH_AUTHORED_EDGES` 2402, `LOAD_MANIFESTS` 4).
- noFC run 0011: 2762 nodes, 2402 AUTHORED edges (MANIFEST-READ: `GRAPH_NODES` 2762).
- Semantic summaries (run 0009): 1062 = 120 researcher profiles (top 10 per window, 12 non-empty windows) + 886 communities + 36 paths + 20 works + 0 topics. MANIFEST-READ: `SEMANTIC_SUMMARIES_RESEARCHER_PROFILE` = 120 in run 0010.
- Temporal: 21 comparable consecutive-year pairs in both variants (MANIFEST-READ: `TEMPORAL_WINDOW_PAIRS` 21); 3516 (default) and 3819 (noFC) delta rows (MANIFEST-READ: `TEMPORAL_DELTAS` 3516/3819). Almost all deltas are arrivals and departures (section 7).
- Edge ids shared across windows: 441 in run 0009, 0 in run 0010 (AGENT-REPORTED; 0 MANIFEST-READ).
- `reports/10`: 85 counters identical to runs 0007/0008 for both variants (the agent compared every non-new counter), so the table in 11.4 is unchanged. The author did not repeat that comparison; the MANIFEST-READ spot checks in this document (researchers, edges, communities, cross-community edges, path counts) match between 0007 and 0010 and between 0008 and 0011.

### 11.4 F-C with/without comparison (input to the human's F-C decision, not a recommendation)

`default` = policy `er-researcher-v1`, `noFC` = policy `er-researcher-v1-noFC`, which skips ONLY the rule that accepts equal suffix-less DBLP person labels (F-C). Source: `reports/06` (AGENT-REPORTED, not replayed). The two ER variants produce different researcher ids; they are compared by `mentionId`, not by researcher id.

| Measure (DBLP 1k, local[4]) | default | noFC |
|---|---|---|
| researchers | 1614 | 1762 |
| merged researchers (2 or more mentions) | 378 | 352 |
| edges, sum over all windows | 2161 | 2177 |
| edges, range window since-2015 (2015 to 2018) | 441 | 443 |
| components, range window since-2015 | 160 | 195 |
| largest-component fraction, range window since-2015 | 0.02 | 0.02 |
| maximum coreness | identical in every window | identical in every window |
| distinct coauthors C maximum, range window since-2015 | 8 | 5 |
| communities (runs 0007 / 0008) | 886 | 1045 |
| cross-community edges | 83 | 76 |
| researcher-windows damped in label propagation | 64 of 2282 (2.8 %) | 102 of 2472 (4.1 %) |

MANIFEST-READ spot checks: researchers 1614/1762, merged 378/352, `COAUTHOR_EDGES` 2161/2177, communities 886/1045, cross-community edges 83/76, damped researchers 64/102. The author re-read all of these in runs 0014 and 0015, again in 0016 and 0017, and again in 0018 and 0019, and found the same values every time (see the full counter comparisons in 11.1). The rows for components, largest fraction, C maximum and coreness were not re-read from Parquet by the author.

Reading it (per `reports/06`): removing the F-C accepts raises the researcher and component counts, lowers the largest-component fraction in most windows (1997: 0.22 to 0.11; 2013: 0.20 to 0.13) and lowers the distinct-coauthor maximum C in most windows. The ER-side effect, for context (`reports/03`, AGENT-REPORTED): noFC removes 1748 EXACT_ID accepts, of which 853 return as probabilistic accepts, so it is a partial removal; the ER counts and the graph counts here are separate. Per-window rows are in the agent's report, not copied here. The table does not say which variant is closer to the truth: no identity ground truth exists. It shows only how much the graph depends on F-C. The "largest-component fraction 0.02" says the 1k work sample is mostly small disconnected pieces; do not extrapolate to the full DBLP graph.

## 12. How to run

### 12.1 Locally (bounded, no AWS)

THE RECORDED COMMAND FORM IS IN [`agent-runs/phase-06/command-output.md`](agent-runs/phase-06/command-output.md), section "Spark local runs". Read that file first; it is the orchestrator's record of what was actually invoked, marked agent-reported there. It gives the launch as

```text
sbt -batch "sparkAnalytics/Test/runMain scholarchain.spark.AnalyticsMain <common arguments> assignments=<ER dir>/cluster-assignments.jsonl identityPolicy=<policy> out=<out dir> run=<run id> [pathMaxHops=6 pathPairsPerWindow=3 pathEstimateSources=5]"
```

with the common arguments `exportRoot=<hadoop root>/hadoop/v1/export/dataset=dblp/snapshot=2026-11-01/run=run-6a1b2c3d-0002-4000-8000-000000000002 version=2026-11-01 exportRun=run-6a1b2c3d-0002-4000-8000-000000000002 yearlyFrom=1997 yearlyTo=2018 since=2015 code=working-tree-on-ac129cb master=local[4] shufflePartitions=8`, and it notes that the agent used absolute paths. Two things follow for the launch mechanism: it is the TEST configuration (`sparkAnalytics/Test/runMain`), which is consistent with `spark-sql` being a `Provided` dependency of `sparkAnalytics` (`build.sbt`) and with the Hadoop module's plain `runMain` failing for that reason (`NoClassDefFoundError`, `reports/05`); and a plain `sbt "sparkAnalytics/runMain ..."` is still UNVERIFIED and is expected to fail for the same reason. NOT REPLAYED BY THE AUTHOR: the author ran no `sbt` command (the orchestrator's full check was running), so the command above is agent-reported, not an observation of this document's author. A packaged, registered reproduction recipe is still a build-engineer follow-up (`docs/agents.md` section 8: no script is approved).

The template below is kept for the argument-by-argument explanation. It was assembled by the author from the `AnalyticsMain` scaladoc (SOURCE) and from the input paths and parameters found in the written run manifests (MANIFEST-READ). THIS TEMPLATE WAS NOT REPLAYED; where it differs in form from `command-output.md`, the recorded form above is the one that was run.

The ER step that produces the assignment file (recorded by the agent, both exit 0, AGENT-REPORTED; documented with the full details in [entity-resolution.md](entity-resolution.md)):

```text
sbt -batch "entityResolution/runMain scholarchain.entityresolution.ResolveMain cohort=... decided=... code=working-tree-on-ac129cb out=modules/entity-resolution/target/phase6-runs/dblp-1000/er-researcher-v1 run=run-6a1b2c3d-0001-4000-8000-000000000001"
```

The Hadoop J09 export (scratch launch, not a repository recipe, `reports/05`): `java -cp <hadoop/Test/fullClasspath> scholarchain.hadoop.runtime.JobMain job=dblp-extract|team|pairs|export ...`.

AnalyticsMain arguments (SOURCE, `AnalyticsMain` scaladoc and `main`; `key=value`):

| Argument | Required | Meaning |
|---|---|---|
| `exportRoot` | yes | the directory that contains `export/v1/...` of the Hadoop J09 run |
| `dataset` | no | J09 dataset id, default `dblp` |
| `version` | yes | J09 dataset snapshot, for example `2026-11-01` |
| `exportRun` | yes | J09 pipeline run id (the `run=` path segment) |
| `assignments` | yes | `cluster-assignments.jsonl` of ONE ER run (file, directory or glob, gzip allowed) |
| `out` | yes | output root; tables go under `<out>/analytics/v1/...` |
| `identityPolicy` | no | default `er-researcher-v1`; must equal the policy in the assignment file |
| `yearlyFrom`, `yearlyTo` | yes | yearly snapshot range, explicit |
| `since` | no | one extra range window `since..yearlyTo` |
| `code` | yes | code revision recorded in provenance |
| `run` | no | run id; a new one is generated if absent |
| `graphPolicy` | no | default `graph-v1-<identityPolicy>` |
| `pathMaxHops`, `pathPairs`, `pathPairsPerWindow`, `pathEstimateSources` | no | path job parameters (defaults 6, seeded selection, 3, 5) |
| `seed`, `maxIter`, `shufflePartitions`, `checkpoint`, `master` | no | seed default 20261105; `maxIter` default 100; `master=local[*]` is for local runs only, `spark-submit` supplies the master on a cluster |

Template for the default-policy run of the recorded shape. Parameter values are those found in manifests 0010, 0014, 0016 and 0018, which are identical apart from the `code=` label (0016 passed `code=working-tree-on-ac129cb-review2` and 0018 `code=working-tree-on-ac129cb-review3`, section 2.7): windows `year-1997` to `year-2018` plus `since-2015`, seed 20261105, dataset `dblp`, version `2026-11-01`, export run `run-6a1b2c3d-0002-4000-8000-000000000002`. The `exportRoot` is derived from the manifest input uri (`<exportRoot>/export/v1/work/...`) and is the path under the Hadoop module's gitignored `target/`. `<LAUNCH>` stands for the launch mechanism; the recorded one is `sbt -batch "sparkAnalytics/Test/runMain"` as quoted above (agent-reported, not replayed here):

```text
<LAUNCH> scholarchain.spark.AnalyticsMain \
  exportRoot=modules/hadoop/target/phase6-runs/dblp-1000/hadoop/v1/export/dataset=dblp/snapshot=2026-11-01/run=run-6a1b2c3d-0002-4000-8000-000000000002 \
  dataset=dblp version=2026-11-01 exportRun=run-6a1b2c3d-0002-4000-8000-000000000002 \
  assignments=modules/entity-resolution/target/phase6-runs/dblp-1000/er-researcher-v1/cluster-assignments.jsonl \
  out=<output root> identityPolicy=er-researcher-v1 \
  yearlyFrom=1997 yearlyTo=2018 since=2015 code=<revision> run=<new run id> master=local[4]
```

For the noFC comparison, use the assignment file of the `er-researcher-v1-noFC` ER run and `identityPolicy=er-researcher-v1-noFC`. Mixing a noFC assignment file with the default policy label is refused by the run.

Expected console output (SOURCE: `AnalyticsMain`): `RUN <runId> status=COMPLETED` (or `COMPLETED_WITH_INVARIANT_FAILURES`), `MANIFEST <path>`, one `COUNTER <name> <value>` line per counter, then either `no invariant failures` or one line per failure.

Per-window summary of a finished run (SOURCE: `RunReport`): `<LAUNCH> scholarchain.spark.RunReport manifest=<path of _spark-manifest.json> [master=local[*]]`. It reads the written Parquet tables and prints one `REPORT` row per window: researchers, edges, components, largest-component fraction, singletons, maximum coreness, and C and W quantiles (p50, p90, max).

Instrumented bounded local run 0021 used the same DBLP 1k export, `master=local[4]`, Spark 4.1.1 and `shufflePartitions=8`; its manifest is under `target/phase6-spark/dblp-1000-s9-eventlog/analytics/v1/_run/.../run=run-6a1b2c3d-0021-4000-8000-000000000021/_spark-manifest.json`. The compact `event-summary.json`, `stage-dag.jsonl`, and `stage-metrics.jsonl` are under `target/phase6-spark-event-metrics/run-6a1b2c3d-0021-4000-8000-000000000021/`; section 2.5 reports the observed metrics. The 3.57 GB event log is retained under ignored `target/phase6-spark-eventlogs/` and is not copied into the repository. This closes R10 for those local measurements only; it does not satisfy the separately required EMR run or establish performance beyond the 1k sample.

Repository gate (the author did not run it). `sbt check` is the definition of done (`CLAUDE.md`). Results, all quoted from [`agent-runs/phase-06/command-output.md`](agent-runs/phase-06/command-output.md):

- Agent-reported: `sbt -batch check` exit 0 with counts in log order core 786, hadoop 150, entity-resolution 99, spark 50, cross-module 222, dataset validation 43, none failed (`reports/10`; the module-to-count mapping was inferred from log order).
- Orchestrator-observed, on the tree as it stood when code review 1 began and BEFORE any review-1 fix: "**EXIT=0**. Total time 1229 s. Test lines in log order: 786, 150, 99, 50, 274, 43; failed 0, canceled 0, ignored 0, pending 0 in all six."
- Orchestrator-observed AFTER the review-1 fixes (review-2 finding N12: revision 2 of this document still recorded this as "Not yet run"; the orchestrator has since observed it and reported the result to the author): `sbt -batch check` **EXIT=0**, 1205 s, test lines in log order **786, 150, 104, 53, 274, 43**, failed 0 / canceled 0 / ignored 0 / pending 0, and `markTestRun` wrote the marker. This SATISFIES review-1 finding F1, and review 2 records it as satisfied ("F1 satisfied on the orchestrator's own run (EXIT=0, 786/150/104/53/274/43)", `review-findings.md`). Two counts moved against the pre-review baseline: entity-resolution 99 to 104 (the review-1 F2 repair's new `ClusterAssignmentSpec` tests) and spark 50 to 53 (the review-1 repairs' three new tests). The module-to-count mapping is inferred from log order, not labelled in the output. This is the ORCHESTRATOR's observation, quoted here; the author of this document did not run it.
- Orchestrator-observed AFTER the review-2 repairs, and again after the final round (review-3 finding R4; revision 3 of this document recorded this as "NOT YET RUN", which is SUPERSEDED). The orchestrator observed TWO further `sbt -batch check` runs, both **EXIT=0**, and recorded them in [`agent-runs/phase-06/command-output.md`](agent-runs/phase-06/command-output.md) under "Orchestrator-observed checks after the review-2 repairs", quoted here exactly: "Both run by the orchestrator, exit code captured right after the command." The first, "after N1, N2, N3, N4, N6, N8, N9 (spark) and N7 (tests)", exit **0**, "counts in log order" **786, 150, 104, 56, 274, 43**, noted as "spark 53 to 56 with the refusal, threshold-predicate and failure-path release tests; confirms the hardened collect allow-list spec passes". The second, "after the final repairs (spark frame tracking and the dead-check deletion, core reproducibility-key scaladoc)", exit **0**, counts in log order **786, 150, 104, 56, 274, 43**, with the note "log `orch-check4.log`; counts unchanged, as expected for structural and comment-only edits". The record adds: "Failed 0, canceled 0, ignored 0, pending 0 in all six projects on both runs. Per-module mapping inferred from log order. The second of these is the tree sent to review pass 3." THE SECOND RUN IS THEREFORE THE GATE RESULT FOR THE TREE THIS REVISION DESCRIBES. Both are the ORCHESTRATOR's observations, quoted here; the author of this document ran no `sbt` command in any revision, and the per-module mapping of the six counts is inferred from log order, not labelled in the output.
- Orchestrator-observed after the R6-R8 repairs: `sbt -batch check` **EXIT=0**, total time **1319 s (21:59)**; all tests passed, dataset validation **43/43**, no failures. This is the full-check result for the repaired working tree. S13 then returned APPROVE WITH FINDINGS, found no defect in R6-R8 and approved their closure based on supplied source/tests; it did not independently trace every cleanup/output path. These are the orchestrator's observations; the author of this document did not run `sbt`.

The full check has taken from about 20 to 22 minutes in later observed runs (1229 s, 1205 s, and 1319 s); the forked test JVM is heap-hungry (`reports/07`), and the heap setting is build-engineer's decision.

### 12.2 On EMR

STATUS: NOT RUN. NOTHING WAS STARTED. No EMR cluster, step, S3 object or AWS resource was created or used for Phase 6 (`reports/06`: "EMR run: BLOCKED-ON infra-engineer and the human, not started"). The dependency note: Spark is `Provided`; the build comments name `emr-spark-8.1.0` (Spark 4.1.1, Scala 2.13) as the intended runtime (`build.sbt` comments, read by the author; the label is not verified against AWS).

BLOCKED-ON OWNER: infra-engineer, for all of:
1. an EMR run script registered in the approved-script registry (`docs/agents.md` section 8: registry status EMPTY, no script or environment is approved);
2. Terraform for the EMR cluster, IAM and S3 locations, with a plan reviewed by the human; `terraform apply` is run by the human only;
3. human approval of the plan, cost and cluster size (`docs/agents.md` section 7, "Expensive scale change" and "Deployment");
4. the execution itself, by deploy-engineer through the S15 path (`.claude/commands/run-pipeline.md`), because any `emr-sample` or cloud run is S15, not part of S06.

What the EMR run needs that is not decided, all UNVERIFIED because nothing larger than the 1k local sample ran: input S3 locations of a J09 export and an assignment file (and a decision whether Hadoop ran on EMR first); the shuffle partition count (`shufflePartitions=`); a reliable checkpoint directory on S3 or HDFS and whether the default `_state` path works there; executor and driver memory; the heap needed for the heaviest keys (a large team in the J3 self join, a hub researcher in J6 and J8); whether the 100-round iteration cap is enough for components at scale (rounds are about the largest component's diameter); whether Spark 4.1.1 on the EMR image matches the compiled version. Skew and time are not measured. No timing or scaling claim can be made from this document.

## 13. Not verified (consolidated)

By the author, in this document:
- No code, test, `sbt` command or Spark job was run by the author. All AGENT-REPORTED values are as reported.
- MANIFEST-READ values: the author read `_spark-manifest.json` files under `target/phase6-spark/` (runs 0003, 0004, 0005, 0007, 0008, 0009, 0010, 0011 in revision 1; 0014 and 0015 in revision 2; 0010, 0014, 0015, 0016 and 0017 again in revision 3; 0014, 0015, 0016, 0017, 0018 and 0019 in revision 4; run 0021 in the current update) with a read-only script. These are gitignored artifacts that anyone can regenerate only from the uncommitted working tree. I did not verify that the Parquet tables on disk match the manifest.
- The AnalyticsMain launch command: the recorded form is in `agent-runs/phase-06/command-output.md` and is agent-reported; it was NOT replayed by the author, and the template in 12.1 was not replayed either. For runs 0016 and 0017 no launch record was available to the author beyond their manifests, so the `code=` label of those two is MANIFEST-READ and the rest of their command line is UNVERIFIED. For runs 0018 and 0019 the launch details — command form, run ids, output directory and label — ARE recorded, in `agent-runs/phase-06/command-output.md` (section 11.1); what the author did not see is spark-engineer's own report, which is the orchestrator's source for them.
- WHO LAUNCHED RUNS 0018 AND 0019: now ATTRIBUTED, AGENT-REPORTED. spark-engineer launched them in its final repair round; the command form, the `-review3` label, the output directory and the run ids are recorded in `agent-runs/phase-06/command-output.md`, together with the orchestrator's note that it did not launch them and did not observe their output directly (section 11.1). The author did not see spark-engineer's report itself and did not replay the runs.
- That the Spark code the author read by grep in revision 4 is BYTE-IDENTICAL to the code that produced runs 0018 and 0019: still not checkable from the artifacts. The manifests carry `codeVersion` `working-tree-on-ac129cb-review3`, which is a caller-supplied label and identifies no tree (section 2.7), and no committed tree or content digest exists to compare against. The link rests on spark-engineer's report and on the orchestrator's `sbt check` of that tree. Three independent facts are CONSISTENT with it — `ER_RUN_LINK_MISSING` is absent from the code and `CHECK_ER_RUN_LINK_MISSING_VIOLATIONS` from both manifests, `ER_RUNS` is present in both, and the manifest times fall in the final round — but consistency is not proof. The same caveat applied to 0016/0017 in revision 3 and is the carried R11 item (section 13 table).
- That no source-documentation drift remains in `modules/spark`: the author re-checked the items reviews 1, 2 and 3 named (F11, N8, N9, N1, R1, R2, R6, R7, R8) and recorded the state of each, but did not re-read every scaladoc line in the module. R6-R8 were updated in the working tree; S13 returned APPROVE WITH FINDINGS and approved these repairs for closure after finding no defect, based on supplied source/tests. The reviewer did not independently trace every cleanup/output path. The full check passed (exit 0, 1319 seconds / 21:59; all tests passed, dataset validation 43/43, no failures). Phase-level R9, historical R11 and EMR remain open. R10 is closed for the local 1k run metrics only.
- Earlier cohort runs 0018/0019 had no retained Spark event metrics. Run 0021 now measures a reconstructed stage DAG, submitted-stage partition/task counts, shuffle bytes/records, durations and spills for one DBLP 1k local execution (review-3 R10; section 2.5). The per-job "Shuffles" rows remain code-derived boundaries, not measurements. This local evidence closes R10 for the requested metrics only; EMR and larger-scale performance remain unverified.
- That the repaired code compiles and that the `dampingExceedsThreshold` and failure-path release tests pass: NO LONGER agent-reported only. The orchestrator's two observed `sbt -batch check` runs, both EXIT=0 with 0 failed in all six projects, cover it (section 12.1), and the second is the tree this revision describes. What remains unverified is the mapping of individual test names to those six counts: the log output is not labelled by module and the mapping is inferred from log order. The author ran no test.
- Cache occupancy was never measured. The earlier review found nine non-iterative builder frames registered only after their result returns (R6); the current `AnalyticsRun` scaladoc distinguishes those release actions from frames registered by iterative jobs and says builder-local cleanup owns a failure before return. Input cleanup now attempts every release and suppresses cleanup errors onto a primary run failure (R7). No measurement of cache occupancy at the end of a run, successful or failed, exists; the post-change full check passed (`sbt -batch check`, exit 0, 1319 seconds / 21:59; all tests passed, dataset validation 43/43, no failures); S13 approved the R6-R8 repairs for closure with the stated limitation that it did not independently trace every cleanup/output path.
- That Spark's output is deterministic across partition counts or reruns (designed, not byte-compared).
- That any listed `CHECK_*` counter is wired as the scaladoc describes beyond what the author read in the source.
- That the "Referential integrity / duplicate / orphan / support" mapping in section 10 matches what the human means by "rate": no rate is computed by the code.
- Run 0006 (no report).
- Test names and counts: from reports only.
- The EMR items in 12.2.
- The sampled audit's representativeness (it takes the first rows).
- The claim "driver memory does not grow with the graph" is a source reading, not a measurement.
- Whether the spec's S3 layout (`s3://scholarchain-graph/nodes/type=...`) must be matched.

Source-doc drift handoff after review 3: R6-R8 were updated in `AnalyticsRun.scala` by spark-engineer, passed the post-change full check (exit 0, 1319 seconds / 21:59; all tests passed, dataset validation 43/43, no failures), and were approved for closure by S13, which found no defect based on the supplied source/tests. The reviewer caveat is that it did not independently trace every cleanup/output path. Phase-level R9, historical R11 and EMR remain open. R10 is closed for the local 1k run metrics only. Items previously verified closed by the author on 2026-11-06 remain closed: the self-contradicting sentence at `PathJobs.scala` line 158 (review-2 N8); the "step 2" text and the `Dataset.checkpoint(eager)` strings (review-1 F11, gone by grep); and the line-74 sentence about every persisted frame, which no longer exists in that form (review-3 R2).

Review-3 findings and remaining phase gates. R6-R8 are included for closure history; R10 is closed for the measured local 1k run only. R9, historical R11 and EMR remain open. This document does not own these items.

| Item | Where | The claim or defect | Status and evidence | Owner |
|---|---|---|---|---|
| R6 | `modules/spark/.../AnalyticsRun.scala` | Earlier scaladoc implied all persisted frames are immediately tracked by the run context | CLOSED by S13: updated wording distinguishes iterative frames from builder results registered after return. Full check passed; review found no defect based on supplied source/tests, with the caveat that it did not independently trace every cleanup/output path. | spark-engineer |
| R7 | `modules/spark/.../AnalyticsRun.scala` | Earlier cleanup could let an input release failure mask a run failure | CLOSED by S13: every input release is attempted; cleanup failures are suppressed onto a primary run failure or surfaced after success. Cleanup regression tests were agent-reported and the full check passed. Review caveat: it did not independently trace every cleanup/output path. | spark-engineer |
| R8 | `modules/spark/.../AnalyticsRun.scala` | Earlier scaladoc said refusal occurs before any input use | CLOSED by S13: corrected timing says inputs are read, counted and identity labels inspected before refusal, which precedes output writes. Full check passed; review found no defect based on supplied source/tests, with the cleanup/output-path caveat above. | spark-engineer |
| R9 | `human-decision.md` | Human ratification and review status conflict | OPEN: it says nothing is ratified while also recording a signed approval, and marks code review APPROVE while the phase review returned findings. Human correction/ratification is required. | human |
| R10 | run 0021 manifest and event summary under ignored `target/` | stage DAG, partition/task counts, shuffle metrics, durations and spills | CLOSED for DBLP 1k on local[4] only: measured in run 0021 and summarized in section 2.5. This does not prove larger-scale or EMR behavior; the 3.57 GB event log remains in ignored `target/`. | orchestrator-inspected local run |
| R11 | no file | the link from historical runs 0018 and 0019 to the reviewed tree | OPEN: the runs are ATTRIBUTED: spark-engineer launched them in its final repair round, with the command form, label `working-tree-on-ac129cb-review3`, output directory and run ids recorded in `agent-runs/phase-06/command-output.md`, and the 67 `CHECK_*` figure is MANIFEST-READ from them. What remains open is only the narrower point: `codeVersion` is a caller-supplied label that identifies no tree, so the match to the reviewed tree rests on the agent's report and the orchestrator's check, not on the key (section 11.1) | orchestrator, as part of the `code=` label rule below |
| EMR | no approved script/environment | the specification requires a bounded EMR Spark run | OPEN: registry is empty and no run was launched; requires infra/deploy setup and human approval (sections 12.2 and docs/agents.md §8). | infra-engineer, deploy-engineer, human |
| — | no file | a rule that the `code=` label must change when the tree changes | spark-engineer declined to enforce it in Spark code and recommends a run-procedure rule; NO OWNER IS ASSIGNED (section 2.7) | orchestrator must route |

CLOSED since revision 3, for the record: the core `SparkRunManifest` scaladoc overclaim about the reproducibility key (review-3 R3; domain-engineer rewrote it, see section 2.7) and the four untracked in-job iteration frames (review-3 R2; spark-engineer tracked them, see section 2.6).

## 14. Reading order for a reviewer

1. Section 1 (the condition).
2. Section 11 (what actually ran) with section 13 (what is not verified).
3. Section 8 (known incompleteness) and section 10 (graph-correctness measures).
4. Sections 4 to 7 (per-job reference, definitions, algorithms).
