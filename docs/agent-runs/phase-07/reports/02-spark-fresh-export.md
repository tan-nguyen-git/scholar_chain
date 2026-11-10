# Phase 7 step (e) — spark-engineer final report

Assembled by the orchestrator from spark-engineer's delivered report, 2026-11-09. This is the
agent's own account of its work; its findings, numbers and wording are unedited beyond this header
and heading formatting.

STATUS: COMPLETE
OWNER: spark-engineer
WORK ORDER: Phase 7 (stage S07) step (e) — one fresh bounded local Spark export on the DBLP 1k
cohort under a fresh run id, with the command recorded, so storage-engineer's load evidence rests on
reproducible output (human decision 4). S15-exempt local run of its own stage's code; no cloud, no
registered script.

## 1. Files

Created: none in the repository. All output is under the git-ignored `target/`:

- `target/phase7-spark/dblp-1000/` (19 MB output tree; root for `analytics/v1/...`)
- `target/phase7-spark-run.log` (full run log, 98k lines)

Modified: none. `git status --porcelain modules/spark` is empty. **No source was changed.** No defect
blocked the run, so the green Phase 6 tree was not touched.

## 2. Commands run

1. `pgrep -f "sbt-launch.jar"` → `NO SBT RUNNING` (checked before starting, per the hard limit).

2. The export, verbatim as run (single line, from the repository root, stdout and stderr to the log
   file):

```text
sbt -batch "sparkAnalytics/Test/runMain scholarchain.spark.AnalyticsMain exportRoot=/Users/roserobot456/Projects/scholar_chain/modules/hadoop/target/phase6-runs/dblp-1000/hadoop/v1/export/dataset=dblp/snapshot=2026-11-01/run=run-6a1b2c3d-0002-4000-8000-000000000002 dataset=dblp version=2026-11-01 exportRun=run-6a1b2c3d-0002-4000-8000-000000000002 assignments=/Users/roserobot456/Projects/scholar_chain/modules/entity-resolution/target/phase6-runs/dblp-1000/er-researcher-v1/cluster-assignments.jsonl out=/Users/roserobot456/Projects/scholar_chain/target/phase7-spark/dblp-1000 identityPolicy=er-researcher-v1 yearlyFrom=1997 yearlyTo=2018 since=2015 code=working-tree-on-ebf885d-phase07 run=run-7c0f1e2d-0101-4000-8000-000000000101 master=local[4] shufflePartitions=8" > /Users/roserobot456/Projects/scholar_chain/target/phase7-spark-run.log 2>&1
```

Observed outcome, quoted from the log:

```text
[info] RUN run-7c0f1e2d-0101-4000-8000-000000000101 status=COMPLETED
[info] MANIFEST /Users/roserobot456/Projects/scholar_chain/target/phase7-spark/dblp-1000/analytics/v1/_run/graph=graph-v1-er-researcher-v1/run=run-7c0f1e2d-0101-4000-8000-000000000101/_spark-manifest.json
[info] no invariant failures
[success] Total time: 138 s (0:02:18.0), completed Nov 9, 2026, 8:53:03 PM
```

Background task exit code 0. Spark context uptime 135,514 ms. (The `[error]` prefix on Spark's own
INFO lines is sbt routing stderr; there is no error in them.)

3. Read-only inspection of the four load manifests and the run manifest with a scratch Python script
   (`python3 -I`, reads JSON only), run against both the fresh tree and run-0021.

## 3. Run identity and output tree

Fresh run id: `run-7c0f1e2d-0101-4000-8000-000000000101` (valid `run-` + random-variant v4 UUID per
`RunIds`). It is **not** one of Phase 6 runs 0003–0009, and not 0021. Those stale-edge-id runs are
untouched; run-0021 was read only, for the comparison below.

Output tree (absolute): `target/phase7-spark/dblp-1000/analytics/v1/`

- Load manifests: `.../_load/graph=graph-v1-er-researcher-v1/run=run-7c0f1e2d-0101-4000-8000-000000000101/{neptune,dynamodb,s3,s3-vectors}-load-manifest.json`
- Run manifest: `.../_run/graph=graph-v1-er-researcher-v1/run=run-7c0f1e2d-0101-4000-8000-000000000101/_spark-manifest.json`
- Table directories (implemented `SparkOutput` layout, unchanged per human decision 7): `node edge work topic institution authorship researcher coauthor-edge researcher-metrics component component-summary community-membership community-summary cross-community-edge bridge-measure k-core-summary path-evidence path-length-estimate semantic-summary temporal-delta temporal-summary`, plus `_state` (checkpoint), `_run`, `_load`.

No tests were written or run in this step; it is a run, not a behaviour change. `sbt check` was not
re-run because no source changed. The marker stands at `utc=2026-11-09T22:05:21Z` and was not written
by hand; a `Test/runMain` does not write it.

## 4. Run manifest (observed)

- `status = "COMPLETED"`, `invariantFailures = []`, `counts` = 208 entries, `seed = 20261105`
- `runId = run-7c0f1e2d-0101-4000-8000-000000000101`, `codeVersion = working-tree-on-ebf885d-phase07`
- `identityPolicyVersion = er-researcher-v1`, `graphPolicyVersion = graph-v1-er-researcher-v1`
- `provenance`: `transformationId = spark.analytics-run`, `transformationVersion = v1`, `pipelineRunId = run-7c0f1e2d-0101-4000-8000-000000000101`, `schemaVersion = 1`, `sources[0] = {source: DBLP, datasetId: dblp, datasetVersion: 2026-11-01, recordId: "j09-export:run-6a1b2c3d-0002-4000-8000-000000000002"}`
- `configDigest = sha256:6ead8d7a22a37f009acc7abac30c082f8167b44c0bcf17e724df4c3d20b30b44` — **byte-identical to run-0021's configDigest**, i.e. the same configuration inputs.
- `reproducibilityKey = sha256:1c8ae6f83f13647547d6dfbdbd930c9ae6c2696a5b04cac471bb973a4e28d515` (run-0021: `sha256:01ef7a85...`). The keys differ because the key folds in the run id and code label; the configDigest, which does not, is equal.
- `inputs`: `work` 1000 rows, `author-mention` 2402, `team` 1000, `pair-candidate` 1996 (and the ER assignment file), all with `producerRunId = run-6a1b2c3d-0002-4000-8000-000000000002` and snapshot `DBLP/dblp/2026-11-01`.

## 5. Invariants and rejected records (observed)

- **All 67 `CHECK_*_VIOLATIONS` counters are 0**; a grep for any non-zero returned nothing. This includes `CHECK_GRAPH_NODE_INVALID`, `CHECK_GRAPH_AUTHORED_EDGE_INVALID`, `CHECK_GRAPH_COAUTHORED_EDGE_INVALID`, `CHECK_GRAPH_EDGE_IDS_SHARED_ACROSS_WINDOWS`, `CHECK_COAUTHOR_EDGE_PAIR_ORDER`, `CHECK_COAUTHOR_EDGE_TIME_WINDOW_INVALID`, `CHECK_COAUTHOR_EDGE_WITHOUT_PROVENANCE`, `CHECK_COAUTHOR_EDGE_WITHOUT_SUPPORT`, `CHECK_COAUTHOR_EDGE_SUPPORT_WORK_MISSING`, `CHECK_COAUTHOR_EDGE_DUPLICATE_ID`, `CHECK_COAUTHOR_EDGE_ENDPOINT_MISSING_RESEARCHER`, `CHECK_AUDIT_ROW_FAILED_CORE_DECODE`, and all seven `CHECK_INPUT_LINES_REJECTED_*`.
- **Rejected records: 0.** All seven input-rejection counters are 0; `PATH_PAIRS_REJECTED = 0`, `PAIR_UNMAPPED = 0`, `PAIR_SELF_DROPPED = 0`, `PATH_ESTIMATE_BFS_TRUNCATED = 0`, `MENTIONS_WITHOUT_ASSIGNMENT = 0`, `TEAM_PAIRS_WITHOUT_CANDIDATE = 0`, `EDGES_WITH_FEWER_JOINT_THAN_TEAMS = 0`, `RESEARCHER_WINDOWS_WITH_UNEDGED_COAUTHORS = 0`. No `*reject*` file was written anywhere under the output tree, consistent with the zero count.
- Sampled provenance audit: `AUDIT_ROWS_DECODED = 467`, `CHECK_AUDIT_ROW_FAILED_CORE_DECODE_VIOLATIONS = 0`. This reads up to 25 rows per table back out of the written Parquet and re-decodes them with the core codec, so provenance and derived ids are re-validated on 467 rows. It is a sample, not a proof; the full-scan `*_RECORD_INVALID` checks cover every row.
- Edge-id freshness: the window-scoped edge id is in force (`CHECK_GRAPH_EDGE_IDS_SHARED_ACROSS_WINDOWS_VIOLATIONS = 0`) and every GraphEdge row passed the core validator, which recomputes the id from the row's own content. This export therefore does not carry the stale `COAUTHORED_WITH` ids of runs 0003–0009.

## 6. Per-manifest table references, counts, windows, formats, provenance

| Manifest | Target / name | refs | total rows | format | partitionCount | partitionColumns | windowIds |
|---|---|---|---|---|---|---|---|
| `neptune-load-manifest.json` | `graphName = scholarchain-graph`, `loadFormat = OPENCYPHER_CSV` | **25** | 7,177 | PARQUET ×25 | 1 (all) | `[]` (all) | 23: `yearly-1997`..`yearly-2018` + `range-2015-2018` |
| `dynamodb-load-manifest.json` | `tableName = scholarchain-analytics`, `partitionKey = recordKey`, `sortKey = windowId` | **254** | **12,810** | PARQUET ×254 | 1 | `[]` | 23 (same list) |
| `s3-load-manifest.json` | `bucketName = scholarchain-curated`, `keyPrefix = analytics/v1/` | **349** | **27,988** | PARQUET ×349 | 1 | `[]` | 23 in the header; 44 distinct values across table refs (the 23 windows plus 21 temporal **pair** windows `yearly-1997_yearly-1998`..`yearly-2017_yearly-2018`) |
| `s3-vectors-load-manifest.json` | `indexName = scholarchain-summaries`, `dimension = 1024`, `distanceMetric = COSINE`, `embeddingModelId = null`, `filterableMetadata = [kind, identityPolicyVersion, graphPolicyVersion]` | **24** | **1,062** | PARQUET ×24 | 1 | `[]` | 23 |

All four manifests carry `schemaVersion = 1`, `identityPolicyVersion = er-researcher-v1`,
`graphPolicyVersion = graph-v1-er-researcher-v1`, and identical provenance:
`transformationId = spark.load-manifest`, `transformationVersion = v1`,
`pipelineRunId = run-7c0f1e2d-0101-4000-8000-000000000101`,
`codeVersion = working-tree-on-ebf885d-phase07`,
`sources[0].recordId = j09-export:run-6a1b2c3d-0002-4000-8000-000000000002`.

**Neptune breakdown:** `NODES` 1 ref / 2,614 rows (windowId null); `EDGES` 24 refs / 4,563 rows
total — of which one windowId-null ref carrying 2,402 rows (the AUTHORED export) and 23 windowed refs
summing **2,161** (COAUTHORED_WITH), e.g. `yearly-1997` 36.

**DynamoDB breakdown** (refs / rows): `RESEARCHER_METRICS` 23/**2,282**, `BRIDGE_MEASURES` 23/2,282,
`COMMUNITY_MEMBERSHIPS` 23/2,282, `COAUTHOR_EDGES` 23/2,161, `CANONICAL_RESEARCHERS` 1/1,614,
`COMMUNITY_SUMMARIES` 23/886, `COMPONENTS` 23/805, `PATH_LENGTH_ESTIMATES` 23/333,
`CROSS_COMMUNITY_EDGES` 23/83, `PATH_EVIDENCE` 23/36, `COMPONENT_SUMMARIES` 23/23,
`K_CORE_SUMMARIES` 23/23.

**S3 breakdown** adds: `EDGES` 24/4,563, `TEMPORAL_DELTAS` 21/3,516, `NODES` 1/2,614,
`AUTHORSHIPS` 1/2,402, `SEMANTIC_SUMMARIES` 24/1,062, `WORKS` 1/1,000, `TEMPORAL_SUMMARIES` 21/21,
`INSTITUTIONS` 1/0, `TOPICS` 1/0, plus the analytic tables above.

**Key run counters:** `GRAPH_NODES 2614`, `GRAPH_AUTHORED_EDGES 2402`, `OUTPUT_ROWS_EDGES 4563`,
`COAUTHOR_EDGES 2161`, `RESEARCHERS 1614` (`RESEARCHERS_MERGED 378`, `RESEARCHERS_SINGLETON 1236`,
`RESEARCHERS_ORCID_ID 140`), `WORKS 1000`, `RESEARCHER_WINDOWS 2282`, `COMMUNITIES 886`,
`OUTPUT_ROWS_SEMANTIC_SUMMARIES 1062`, `LOAD_MANIFESTS 4`, `ER_RUNS 1`,
`CONNECTED_COMPONENTS_ITERATIONS 5`, `COMMUNITY_ITERATIONS 18`, `K_CORE_ITERATIONS 2`,
`PATH_STATUS_FOUND 36`.

## 7. Count comparison against run-0021 — no difference anywhere

- Neptune 25 refs / NODES 2,614 / AUTHORED 2,402 / EDGES 4,563 across 23 windows / COAUTHORED_WITH 2,161: **matches**.
- SemanticSummary 1,062: **matches**. DynamoDB 12,810 rows / 254 refs / RESEARCHER_METRICS 2,282: **matches**. S3 27,988 rows / 349 refs: **matches**. `graphPolicyVersion` and `loadFormat`: **match**.
- The inspection script was run against run-0021's own manifests as well, and every manifest matches **reference for reference and table for table** (same refs count and same row count per table name in all four manifests), not just in the headline totals.
- Strongest form: the two 208-entry counter maps from the two `_spark-manifest.json` files were diffed. Output: `0021 counters: 208  phase7 counters: 208` / `DIFFERENCES: NONE - all 208 counters identical`.
- The `configDigest` is byte-identical between the two runs. So the only recorded differences are the run id, the `codeVersion` label, the output path, and the `reproducibilityKey` that folds those in. Nothing changed, and nothing was normalised: the numbers were read independently from the fresh manifests before the comparison.

## 8. Assumptions (stated as assumptions)

- That the inputs pointed at are the same DBLP 1k cohort inputs run-0021 used. Evidence for it, not proof: the same absolute export root and ER assignment file recorded in `docs/spark-jobs.md` section 12.1, the same `producerRunId` in `inputs`, and the identical `configDigest`. Both input trees live under the git-ignored `target/`, so neither is reproducible from a fresh clone — that limitation is unchanged by this step, and it belongs to the Hadoop and ER inputs, not to this export.
- That the per-table row counts in the manifests match the Parquet files on disk. The Parquet footers were not independently counted here; storage-engineer's run-0021 read did that and found them matching. The evidence here is the run's own full-scan validators plus the 467-row read-back audit.

## 9. Risks

- Everything in this export remains conditional on the untuned, unvalidated `er-researcher-v1`: no human gold labels exist, so no researcher, edge or metric here is validated identity truth, and Phase 5 decision F-C (equal suffix-less DBLP labels accepted at confidence 1.0) is still open, so over-merge risk carries into anything loaded from it.
- The aggregate tables' source reference is `j09-export:run-6a1b2c3d-0002-4000-8000-000000000002`, snapshot-level provenance and **not a resolvable source record**. A loader must not present it as one.
- No output row carries the entity-resolution run id; the run manifest (`ER_RUNS 1`) is the only link.
- The inputs and the output both live under the git-ignored `target/`. This step makes the export reproducible from a command recorded in this phase; it does **not** make it reproducible from a fresh clone. A registered reproduction script is still build-engineer or infra-engineer work (`docs/agents.md` section 8 is EMPTY).
- 1k sample, `master=local[4]`, 138 s. No throughput, scaling or EMR claim follows.

## 10. What was deliberately not done

- Changed no Spark source, no test, and no build file; nothing blocked the run, so Phase 6 stays as reviewed. No `sbt check` was re-run for its own sake.
- Did not reshape the `SparkOutput` layout (human decision 7), did not add a Venue table, did not touch the DynamoDB key design, did not set the embedding dimension or model id beyond what the code already writes.
- Did not run EMR, contact any AWS service, download any corpus, start a second sbt, write the test marker, stage `datasets/samples/orcid/*.json`, commit, or push. No file was written outside `target/` and the session scratchpad.
- Did not load anything into storage — that is storage-engineer's step. Run-0021's tree was read only; nothing was written to or deleted from it, and no Phase 6 run was modified.

## 11. Findings for the human architect

1. **The parquet-hadoop vectored-read defect did not appear in this run.** A grep for `EOFException`
   and `Read past End of File` in the 98k-line log returned **0 matches**, and the run's own audit read
   467 rows back out of the written Parquet from the local file system successfully. That is
   consistent with storage-engineer's diagnosis being specific to the standalone `parquet-hadoop`
   1.16.0 reader path: Spark 4.1.1's own vectorized Parquet reader does not use `RawLocalFileSystem`'s
   async vectored handler here. So the workaround is correctly scoped to `modules/storage` and nothing
   is needed in `modules/spark`. This is observation of absence, not proof that the Spark path can
   never hit it.
2. **No hook blocked anything in this step**, and the formatter hook did not fire because no Scala was
   written. Nothing was bypassed.
3. **Determinism datum worth recording:** the 208 counters and all four load manifests are identical
   between run-0021 and this fresh run, on identical inputs and an unchanged tree. That is a real
   reproducibility signal for the Phase 6 pipeline on this cohort, and it means Phase 7's existing
   run-0021-based read-only evidence is not invalidated — it is now backed by an export produced by a
   command recorded in this phase.
4. **Minor, spark-engineer's own:** the output directories contain Hadoop `.crc` sidecar dotfiles next
   to each manifest. Any loader listing a manifest directory must filter dotfiles; its inspection
   script tripped on `.neptune-load-manifest.json.crc` before it skipped non-`.json` names. Worth a
   line in storage-engineer's reader or in `docs/storage.md`.

BLOCKED-ON OWNER: none. BLOCKED-ON EVIDENCE: none. MANUAL ACTION REQUIRED: none from
spark-engineer.

NEXT GATE: step (d) follow-up — storage-engineer loads this export through its manifests into the
fakes and reports counts and idempotency; then step (f) test-engineer, step (g)
documentation-engineer, step (h) code-reviewer.
