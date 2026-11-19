# Storage adapters and loaders reference (stage S07, Phase 7)

Status: DRAFT for the Phase 7 human approval gate. Written 2026-11-10 on branch `main`, base commit `ebf885d`. The Phase 7 work is UNCOMMITTED (`modules/storage/` is entirely untracked), so every statement below describes the working tree, not a commit. Re-date this file when Phase 7 is committed.

Author: documentation-engineer (S19, step g), updated 2026-11-10 after the code review (report 06) and human decisions 10 to 15. The author did NOT run `sbt`, any test, or any load. Every figure below is quoted from a Phase 7 report and cited. Behavioural statements in sections 6, 6.1, 6.2, 8.1 and 12 were additionally checked by reading the current Scala source (file and line given); the author did not execute it. Statements elsewhere are the reporting agent's statement about code.

**Verification gap, stated plainly.** A full `sbt check` now covers the storage repairs: EXIT=0, 2026-11-10 14:57:38, 1,779 tests, 0 failed, 4 canceled (the 4 AWS integration tests, disabled by default), quoted from [command-output.md](agent-runs/phase-07/command-output.md). The author did not run it. The earlier gap (the 13:44:58 green run pre-dated the 14:13 to 14:22 edits to `load/`) is closed by that run. A fresh review verdict is in [report 08](agent-runs/phase-07/reports/08-code-re-review.md): APPROVE WITH FINDINGS. Gates are not ticked here; the human ticks them. Statements in section 8.1 and the other source-read sections remain read from source, not executed by the author.

**Phase 10 update (2026-11-11, documentation-engineer, step h).** Sections 3.3, 3.5, 4, 10 and 13 were updated for the Phase 10 storage changes (three new operational tables, read-back verification on all eight stores, `LocalDynamoDbClient`, `LocalObjectStore`, configuration version 3). The Phase 10 work is UNCOMMITTED; base commit `c160087`. Phase 10 sources are marked SRC (read by the author, not executed), STATE ([Phase 10 STATE.md](agent-runs/phase-10/STATE.md), the orchestrator's ledger) and LOG (a file in `target/phase10-logs/`). The author ran no sbt and no test. The latest `storage/test` run is `storage-c2.log` line 433: "Tests: succeeded 324, failed 0, canceled 4, ignored 0, pending 0", line 439 `EXIT=0`. No full `sbt check` has run in Phase 10 yet. Everything else in this file is the Phase 7 text, unchanged. The REST services that use these stores are described in [services.md](services.md).

**Phase 11 update (2026-11-11, documentation-engineer, step g).** Sections 3.1, 5, 7.4 (new), 12 and 14 were updated for the Phase 11 storage repairs B1, B2 and D3 ([report 10](agent-runs/phase-11/reports/10-storage-engineer-b1-b2-d3.md)), the repair review ([report 16](agent-runs/phase-11/reports/16-code-reviewer-repair-review-G1.md)) and human decisions 15 and 16 ([Phase 11 STATE.md](agent-runs/phase-11/STATE.md)). The Phase 11 changes are still UNCOMMITTED (base commit `5a6f4cc`), and the human gate is open. *Updated 2026-11-11 (step g2):* **the phase's one full `sbt check` has passed**: LOG `check.log` line 3818 `EXIT=0`, line 3816 "Total time: 1611 s (0:26:51.0)"; nine `Tests:` lines, all `failed 0`, 2990 succeeded, 4 canceled. Its storage line is line 2198 "Tests: succeeded 324, failed 0, canceled 4, ignored 0, pending 0" and its `crossModuleTests` line is line 3761 "Tests: succeeded 738, failed 0, canceled 0, ignored 0, pending 0" (projects inferred from the `build.sbt` run order; [adversarial-testing.md](adversarial-testing.md) section 3.3). The 4 canceled tests are the AWS-tagged integration tests; nothing ran against real AWS. No review verdict is final: the repair reviews G1 and G2 were APPROVE WITH FINDINGS by reading, and the step e2 test tightening ([report 18](agent-runs/phase-11/reports/18-test-engineer-low-test-items.md)) was not reviewed. The author ran no sbt and no test. Marks used for Phase 11 text: LOG (a line in `target/phase11-logs/`), REPORT (agent-reported in the named Phase 11 report, not replayed by the author), SRC (read by the author in the current source, not executed), ASSUMPTION. The latest `storage/test` run: LOG `storage-repair.log` line 448 "Tests: succeeded 324, failed 0, canceled 4, ignored 0, pending 0", line 451 `EXIT=0`. The proving tests are in `crossModuleTests`: LOG `crossmodule-step-e.log` line 1068 "Tests: succeeded 731, failed 0, canceled 0, ignored 0, pending 0", line 1071 `EXIT=0`. The Phase 11 test and coverage report is [adversarial-testing.md](adversarial-testing.md).

| Mark | Meaning |
|---|---|
| REPORT-01 to REPORT-05 | quoted from `docs/agent-runs/phase-07/reports/0N-*.md`, with the section number. Agent-reported, not replayed by the author |
| ORCH-OBSERVED | the orchestrator observed the output; recorded in [`command-output.md`](agent-runs/phase-07/command-output.md) |
| UNSOURCED | a module contract chosen by the implementer, not read from any AWS documentation |
| UNVERIFIED | never checked against a real service |

Sources: [01 storage adapters](agent-runs/phase-07/reports/01-storage-adapters.md), [03 fresh-export load](agent-runs/phase-07/reports/03-storage-fresh-export-load.md), [04 cross-module contract tests](agent-runs/phase-07/reports/04-cross-module-contract-tests.md), [05 storage repair](agent-runs/phase-07/reports/05-storage-repair.md), [handoff state](agent-runs/phase-07/STATE.md), [human decisions](agent-runs/phase-07/human-decision.md). Related: [Spark jobs](spark-jobs.md) (the producer of the files loaded here), [Entity resolution](entity-resolution.md), [Hadoop jobs](hadoop-jobs.md), [agent system rules](agents.md).

## 0. Read this first

1. **No AWS service was contacted at any point in Phase 7.** All adapters were exercised against in-memory fakes of the AWS SDK client interfaces. Nothing is evidenced about real service behaviour (REPORT-01 section 15, REPORT-03 section 7).
2. **Every service limit in this document is an UNSOURCED module contract.** See section 9. None is an AWS service limit. Do not copy any of these numbers into an infrastructure design, a quota request or a cost estimate as if AWS stated it.
3. **The S3 Vectors filter operators (`$in`, `$gte`, `$lte`, `$and`) are UNVERIFIED.** A cloud load must not proceed on them as written (section 9.2).
4. **Throughput figures come from in-memory fakes on one laptop.** They measure adapter and codec code, not AWS (section 11).
5. The carried conditions in section 2 qualify every count.

## 1. What this module is

`modules/storage` implements the ports that `modules/core` defines, over four AWS SDK v2 low-level clients (S3, DynamoDB, Neptune data, S3 Vectors) and a Parquet reader (REPORT-01 section 1). It has no dependency on Spark or Hadoop code: a test asserts that `AnalyticsRun` and `SparkSession` throw `ClassNotFoundException` on the storage test classpath (REPORT-01 section 14). It consumes the Phase 6 output as files and the four `_load` manifests, as [spark-jobs.md](spark-jobs.md) describes.

Human decisions that shape it (`prompt.md` section 4, summarised in [STATE.md](agent-runs/phase-07/STATE.md)): real SDK v2 low-level clients with no `dynamodb-enhanced`; `parquet-hadoop` behind a format-agnostic row-source port; in-memory fakes only, AWS integration tests disabled by default; a fresh bounded local Spark run as load input; both a Neptune bulk-CSV generator and a `neptunedata` adapter.

### 1.1 Decision 7: the implemented `SparkOutput` layout is kept

The human architect decided (human-decision.md, decision 7, 2026-11-08) to keep the implemented core `SparkOutput` layout and to document the deviation from the specification's recommended `nodes/type=.../run_id=...` layout, rather than reshape Phase 6 output. The reader therefore adapts to what Spark wrote: it lists the directory and takes `*.parquet` entries that do not start with `.` or `_`, in name order, because the observed output is `part-<index>-<uuid>-c000.snappy.parquet` next to `_SUCCESS` and `.crc` files, not the `part-00000.parquet` of the convention (REPORT-01 section 16). The manifest reader selects each of the four manifests by its exact expected name, so the `.crc` dotfiles beside them are excluded by construction (REPORT-03 section 6).

### 1.2 Decision 6: OpenSearch skipped

The optional OpenSearch tier is not implemented, by human decision 6, "not justified by a measured need". It is recorded as a decision, not a gap (REPORT-01 section 16).

## 2. Carried conditions (bind every number below)

- `er-researcher-v1` is UNTUNED and has no human gold labels. Nothing loaded or readable through these adapters is validated identity truth. Phase 5 finding F-C is still open (STATE.md). The counts say what was moved, not that the identities are right (REPORT-03 section 7).
- `j09-export:<hadoop run id>` is snapshot-level provenance and is NOT a resolvable source record. `ProvenanceDepth` classifies it `SNAPSHOT` and `resolvableSourceRecordIds` excludes it, so no adapter writes it under a name meaning "source record". On the fresh export, all four manifests have an empty `resolvableSourceRecordIds` (REPORT-03 section 2).
- No output row carries the entity-resolution run id. `LoadContext` deliberately has no `entityResolutionRunId` field; the run manifest is the only link (REPORT-01 section 15).
- These statements travel into the generated bulk-load manifest as `carriedConditions` so a count cannot be separated from its qualifier (REPORT-01 section 15).
- Phase 6 runs 0003 to 0009 carry stale `COAUTHORED_WITH` edge ids and must never be loaded (STATE.md).
- The approved-script and approved-environment registry ([agents.md](agents.md) section 8) is EMPTY. No cloud run has happened or may happen.
- No AWS service was contacted.

## 3. Schemas

### 3.1 Ordinary object storage (S3)

Six key prefixes, each reading its logical bucket from configuration: `raw` uses `storage.rawBucket`, `curated` uses `storage.curatedBucket`, `graph` uses `storage.graphBucket`, `semantic-context` uses `storage.ragBucket`, and `reports` and `logs` use `storage.curatedBucket` (REPORT-01 section 4). Keys:

- `raw/v1/<datasetId>/<datasetVersion>/<relative path>`
- `curated/v1/<table dir>/graph=<policy>/[window=<id>/]run=<runId>/part-<NNNNN>.jsonl`
- `graph/v1/opencypher/graph=<policy>/run=<runId>/<nodes|edges>/<label>-part-<NNNNN>.csv` and `.../bulk-load-manifest.json`
- `graph/v1/vector-index/bucket=<vector bucket>/<index name>/index-spec.json` (since Phase 11, finding B1; SRC `modules/storage/src/main/scala/scholarchain/storage/s3/S3Layout.scala` lines 206 and 216 to 224. The earlier key `graph/v1/vector-index/<index name>/index-spec.json` had no vector bucket in it. This is a BREAKING change for any spec stored under the old key: it is not found, and there is no fallback to the old key, on purpose. REPORT 10: "reading the old key is exactly how one model could read another model's spec"; no cloud data exists, so only earlier local runs are affected. See section 5.)
- `semantic-context/v1/<documentType>/<subject>/<content hash hex>.txt` (content addressed)
- `reports/v1/load/<target>/run=<loadRunId>/<target>-load-report.json`
- `logs/v1/run=<runId>/<name>`

An identifier outside the key alphabet (`A-Za-z0-9._=/-`) becomes `<sanitized>.<16 hex of sha256(original)>`, so two identifiers differing only in a forbidden character cannot collapse onto one key.

Object metadata is a closed set of five fields: `sc-content-hash` (`sha256:<hex>`), `sc-provenance-b64`, `sc-pipeline-run-id`, `sc-transformation-id`, `sc-provenance-depth` (`RECORD` or `SNAPSHOT`). A put also sends the SHA-256 as the object checksum; a get recomputes the hash and refuses an object whose recorded hash disagrees with the bytes read (REPORT-01 section 4).

### 3.2 Graph (Neptune)

Node labels and relationship types are the closed core enums `NodeType` and `EdgeType`. Reserved node properties: `nodeId`, `nodeLabel`, `contentHash`, `sourceRunId`, `loadRunId`, `transformationId`, `provenanceDepth`, `sourceRecordIds`. Reserved edge properties: `edgeId`, `edgeType`, `policyVersion`, `contentHash`, `supportingRecordIds`, `evidencePointer`, `windowId`, `windowStartYear`, `windowEndYear`, and for coauthor edges `jointPublicationCount`, `firstCollaborationYear`, `lastCollaborationYear`, `coauthorEdgeId`, plus the same four provenance properties. A record's own `properties` map is stored under the prefix `p_` so it cannot shadow a reserved name. Supporting work ids are stored as one space-delimited string rather than a list property, so no list-property behaviour of the engine is relied on (REPORT-01 section 4).

The openCypher statement text is UNVERIFIED against a real Neptune; it is exercised only by a disabled integration test (REPORT-01 section 17, assumptions).

### 3.3 Operational items (DynamoDB)

Uniform shape across the eight operational tables (five since Phase 7, three added in Phase 10): `pk` (S), `sk` (S, only where the design has a sort key), `record` (M, the core record written from its canonical JSON), `contentHash` (S), `revision` (N), `recordType` (S), `sourceRunId` (S), `provenanceDepth` (S), and `expiresAt` (N) only where a time-to-live is permitted (REPORT-01 section 4; for Phase 10, SRC `modules/storage/src/main/scala/scholarchain/storage/dynamodb/DynamoItems.scala` lines 61 to 108).

**Phase 10 tables (updated 2026-11-11).** Core configuration version 3 adds the closed `OperationalTable` cases `QUERY_JOB`, `IDEMPOTENCY` and `EVIDENCE_INDEX` (SRC `modules/core/src/main/scala/scholarchain/core/model/Operational.scala` lines 151 to 188), each with its own store in `DynamoOperationalStore.scala` (SRC lines 452 to 536):

| Table | Record | Config key | Keys (`pk` / `sk`) | Written how | Time-to-live |
|---|---|---|---|---|---|
| `QUERY_JOB` | `QueryJob` | `dynamodb.queryJobTable` | `jobId` / none | revisioned: first write `IfAbsent` at revision 1, every update `IfRevisionMatches(r)` with a record at `r + 1` that passes core `QueryJob.transitionErrors` against the stored job, checked before any write; a stale revision is a CONFLICT and the stored job is untouched | permitted; written exactly when the job carries `expiresAtEpochSeconds` |
| `IDEMPOTENCY` | `IdempotencyRecord` | `dynamodb.idempotencyTable` | `keyHash` / none | immutable: `IfAbsent` only; of two writers on one new key exactly one is INSERTED, the other UNCHANGED (identical record) or CONFLICT | REQUIRED on every item (`DynamoItems.TimeToLiveRequired`); an item without it is refused on write and on read |
| `EVIDENCE_INDEX` | `EvidenceIndex` | `dynamodb.evidenceIndexTable` | `evidenceId` / `bundleId` | immutable: `IfAbsent` only; `bundlesOf(evidenceId, limit)` is one bounded partition read in bundle-ID order | permitted; written exactly when the entry carries `expiresAtEpochSeconds` |

An index entry is a pointer, never the evidence: the services read the item from the persisted bundle and check the entry against it (SRC `modules/core/src/main/scala/scholarchain/core/model/QueryJobs.scala` lines 540 to 646). rag writes the entries without a time-to-live (SRC `modules/rag/src/main/scala/scholarchain/rag/runtime/AuditStage.scala` line 369). The idempotency record holds no raw key, no request body and no status (human decision 13 of Phase 10, STATE step b).

**Read-back verification on all eight stores (Phase 10).** Every point read and every partition read of every operational store decodes the record through its core codec and then checks it against the item that carried it (SRC `DynamoOperationalStore.scala` lines 92 to 101 and 224; `DynamoItems.verifiedRecordOf`, `DynamoItems.scala` lines 288 to 349). An item is refused when its `pk` and `sk` are not the key derived from the record's own identity fields or not the key it was read under, or when its `expiresAt` disagrees with the record's time-to-live field: present on an audit table, absent where the record carries a value or where the table requires one, present where the record carries none, or a different value. STATE step c records this as a risk: the check now also applies to the five Phase 7 stores, and rag and tests were not run against it at the time. Later runs passed: `rag/test` 249 succeeded (LOG `rag.log` line 277) and `crossModuleTests/test` 653 succeeded, 0 failed (LOG `cross-module-rerun.log` line 932).

**Configuration version 3** (SRC `modules/core/src/main/scala/scholarchain/core/config/ScholarChainConfig.scala` lines 154 to 168): `CurrentVersion = 3`, and only version 3 is supported. It adds six REQUIRED keys: `dynamodb.queryJobTable`, `dynamodb.idempotencyTable`, `dynamodb.evidenceIndexTable`, `operations.jobDeadlineMs`, `operations.queryJobTtlSeconds`, `operations.idempotencyTtlSeconds`. A version 2 file is refused, as a version 1 file was refused by version 2. The loader requires `jobDeadlineMs >= synchronousDeadlineMs` and `idempotencyTtlSeconds <= queryJobTtlSeconds`, "a replay must find its job" (lines 645 to 664). The bearer token variable names are not configuration keys (human decision 14 of Phase 10, [services.md](services.md) section 7).

### 3.4 Analytics serving items (DynamoDB)

`recordKey` (S), `windowId` (S), `outputTable` (S), `recordType` (S), `record` (M), `contentHash` (S), `identityPolicyVersion`, `graphPolicyVersion`, `sourceRunId`, `loadRunId`, `provenanceDepth` (REPORT-01 section 4).

### 3.5 Local in-memory clients (Phase 10, added 2026-11-11)

Two main-scope classes let the services composition root run with no AWS (STATE steps c and c2). Both are **memory-only, lose their state when dropped, and must not back a deployed service** (their own scaladocs say so).

- **`LocalDynamoDbClient`** (SRC `modules/storage/src/main/scala/scholarchain/storage/dynamodb/LocalDynamoDbClient.scala` lines 17 to 42). An in-memory implementation of the SDK's own `DynamoDbClient` interface, so the same `DynamoOperationalStore` adapters run unchanged over it: the same key derivation, item shape, conditional writes and read-back checks. `putItem` evaluates the two condition forms the adapters send and refuses an unconditional put or any other expression. `getItem` is a point read; `query` reads one partition in sort-key order up to the limit. Every other operation throws `UnsupportedOperationException`: no delete, no update expression, no batch write, no table operation. All three operations synchronize on the client, so two concurrent put-if-absent writers of one key see exactly one INSERTED. The author found no time-to-live handling in it (AUTHOR, `grep` for `ttl`, `TTL` and `expires` found nothing), so a local item never expires (ASSUMPTION from that grep). STATE step c: added beyond the brief; the orchestrator accepted it as needed for the composition root.
- **`LocalObjectStore`** (SRC `modules/storage/src/main/scala/scholarchain/storage/s3/LocalObjectStore.scala`). A no-argument `ObjectStorePort` that wraps the real `S3ObjectStore` over a private in-memory S3 client, so the request validation, the content-hash comparison (INSERTED, UNCHANGED, CONFLICT), the provenance metadata encoding and its 1,536-character cap, the read-back hash check and the page bound are those of the deployed adapter. Every method synchronizes on the store, so a put's read and write are one step. No delete. Memory is unbounded (STATE step c2). STATE step c2 records 12 new tests and the agent assumption that its "AuditStage port" test checks the port at the key layout only, not rag's `AuditStage`.

## 4. Partition and sort keys per table

Core fixes the identity fields; which field becomes which key half was storage-engineer's decision. A test asserts that partition plus sort equals exactly the table's identity fields for every table (REPORT-01 section 5).

| Table | Partition key fields | Sort key fields | Access pattern served |
|---|---|---|---|
| RUN_LEDGER | `runId` | `stageId` | one stage of one run (get); the stages of one run in order (query) |
| ENTITY_LINK_CACHE | `linkKind`, `sourceRecordId` | `policyVersion` | the cached decision for a source record under the policy in force (point read); every policy version of one record (query) |
| QUERY_SESSION | `queryId` | none | read and update one session |
| EVIDENCE_BUNDLE | `bundleId` | none | read one bundle by its content-derived identifier |
| ARTIFACT_REGISTRY | `bucket`, `objectKey` | `contentHash` | is this content registered and which run wrote it (get); every registered version of one key (query) |
| QUERY_JOB (Phase 10) | `jobId` | none | read and update one job (SRC `DynamoItems.scala` lines 130 to 131) |
| IDEMPOTENCY (Phase 10) | `keyHash` | none | look up one key hash (SRC lines 132 to 133) |
| EVIDENCE_INDEX (Phase 10) | `evidenceId` | `bundleId` | the bundles that hold one evidence ID (bounded query); one entry (get) (SRC lines 134 to 135) |

Stored attribute names are uniformly `pk` and `sk`. Composite values join with `#`; a key part containing `#` is refused (REPORT-01 section 5).

**Analytics serving table `scholarchain-analytics`.** Partition key `recordKey = <table wire name>#<identity values>`, sort key `windowId` (the row's own `windowId`, else the manifest reference's window, else `all`). Both attribute names come from the Phase 6 manifest. The loader refuses a manifest whose partition key differs, and, after the step (f) repair, one whose sort key differs (section 8, defect 4). Identity fields per analytic table: CANONICAL_RESEARCHERS `researcherId`; COAUTHOR_EDGES `edgeId`; RESEARCHER_METRICS `researcherId`; COMPONENTS `componentId`; COMPONENT_SUMMARIES whole table (one row per window); COMMUNITY_MEMBERSHIPS `researcherId`; COMMUNITY_SUMMARIES `communityId`; CROSS_COMMUNITY_EDGES `communityA` plus `communityB`; BRIDGE_MEASURES `researcherId`; K_CORE_SUMMARIES whole table; PATH_EVIDENCE `pathId`; PATH_LENGTH_ESTIMATES `componentId` (REPORT-01 section 5).

**Time to live.** *Corrected 2026-11-13 (Phase 12 repair 4, C-10):* the statement that follows was true at Phase 7 and is superseded. As of Phase 10, `OperationalTable.ttlField` is defined (`Some("expiresAtEpochSeconds")`) for FIVE tables: ENTITY_LINK_CACHE, QUERY_SESSION, QUERY_JOB, IDEMPOTENCY and EVIDENCE_INDEX (`Operational.scala` lines 120, 129, 158, 172, 186, READ by this author, not executed). Storage-engineer should confirm. There is no name mismatch with Terraform: `expiresAtEpochSeconds` is the core record field name (the value of `OperationalTable.ttlField`, used to read the field from the record), while the stored DynamoDB attribute is `DynamoItems.TimeToLiveAttribute = "expiresAt"` (`modules/storage/src/main/scala/scholarchain/storage/dynamodb/DynamoItems.scala` line 87, and `timeToLiveOf` at lines 261 to 286), which equals the TTL attribute `expiresAt` in the Terraform dynamodb module (`infra/terraform/modules/dynamodb/main.tf` line 31); all READ, not executed. Original Phase 7 text: `expiresAt` is written only for ENTITY_LINK_CACHE and QUERY_SESSION, the two rebuildable tables whose `OperationalTable.ttlField` is defined. The three audit tables (run ledger, evidence bundles, artifact registry) carry none, and a value on them is refused. The serving table has none (REPORT-01 section 5).

*Updated 2026-11-11 for Phase 10:* the three Phase 10 tables also define `ttlField` (`expiresAtEpochSeconds`), so five tables now permit `expiresAt`: ENTITY_LINK_CACHE, QUERY_SESSION, QUERY_JOB, IDEMPOTENCY and EVIDENCE_INDEX. IDEMPOTENCY requires it on every item. The three audit tables still carry none (SRC `modules/core/src/main/scala/scholarchain/core/model/Operational.scala` lines 105 to 188; `DynamoItems.scala` lines 75 to 95). The stored value is checked against the record on every read (section 3.3).

Observed key behaviour on real data: 12,810 serving items stored for 12,810 rows read, with no key collisions across 254 table references (REPORT-03 section 2). That is against in-memory fakes.

## 5. Vector index names

The five required `VectorIndexName`s, asserted in order by test: `researcher-profile-v1`, `collaboration-community-v1`, `paper-abstract-v1`, `collaboration-path-v1`, `topic-institution-summary-v1` (REPORT-01 section 6).

- `createIndex` is idempotent. An index of the same name with a different dimension, metric or filterable configuration is a `ConditionFailed`, with nothing changed.
- The service holds no provenance for an index, so `createIndex` also stores the `VectorIndexSpec` as an object under `graph/v1/vector-index/bucket=<vector bucket>/<name>/index-spec.json`, and `describeIndex` cross-checks the service against it. *Updated 2026-11-11 for Phase 11 (finding B1):*
  - **Key scoped by vector bucket.** Each model's vector bucket has its own spec object, so two models no longer share one key (SRC `S3Layout.scala` line 216, `vectorIndexSpecKey(vectorBucket, indexName)`). `describeIndex` reads the key built from the store's own `vectorBucket` and refuses a stored spec that names another vector bucket or index: "the stored index specification names another vector bucket or index" (SRC `vectors/S3VectorsStore.scala` lines 391 to 413).
  - **The spec write outcome is used (the CONFLICT rule).** Before Phase 11 the put outcome was discarded (review report 07, B1). Now INSERTED and UNCHANGED succeed. A CONFLICT reads the stored spec: if it equals the new spec in every field except `provenance`, the call succeeds and nothing is written; if any other field differs (dimension, metric, filterable fields, embedding model, bucket or schema version) the call fails with CONDITION_FAILED, "a different index specification is already stored for this index in this vector bucket ... the stored specification was not overwritten" (SRC `S3VectorsStore.scala` lines 354 to 385; the comparison is `stored.copy(provenance = spec.provenance) == spec` at line 372).
  - **Creation provenance.** Because a provenance-only difference is an accepted no-op, the stored spec, and so `describeIndex`, reports the provenance of the run that CREATED the index, not of the latest run that ensured it. Under a newer source dataset version with the same model, the spec does not show the newer version. This is human decision 15 ("Accept, document it", [STATE.md](agent-runs/phase-11/STATE.md)); the reviewer called it "safe enough to accept" (report 16, decision 1). Per-vector provenance is the record of contents (ASSUMPTION of the reviewer, not verified). Reason for the narrowing (REPORT 10): `ModelVectorTargets.ensureIndexes` passes each run's own provenance, so the strict rule would fail every rerun under a new run id.
  - **Known limit G1-3 (report 16, LOW, by reading).** `createIndex` creates the service index before the spec CONFLICT is seen (SRC `S3VectorsStore.scala` line 100, then `storeSpec` at line 102). If a spec object outlived its index (index deleted out of band) and the new spec differs, the index is created and the call then fails with CONDITION_FAILED, leaving an index with no matching spec. The failure is visible, not silent. Recovery needs the stale spec object deleted, which is data destruction and the human's decision ([agents.md](agents.md) section 7).
- **The embedding dimension is unset.** No embedding was generated and no dimension was invented (human decision 8); `VectorRecord.embedding` stays `None` after `prepare`, and the store refuses an unembedded record naming "stage S08". The integration probe uses dimension 8 and says it is a probe value (REPORT-01 section 16).
- The fresh-export load asserted dimension 1024 and COSINE on the manifest and `embeddingModelId = null` (REPORT-03 section 2). That is what the manifest declares, not a project decision on the dimension.
- **`topic-institution-summary-v1` has no producer.** `SummaryKind.Topic` exists and the consumer maps it, but the Spark run emits only four kinds (COLLABORATION_PATH, COMMUNITY, RESEARCHER_PROFILE, WORK), so this index would be empty after S09. The human accepted this as a recorded gap carried into S08 and S09 (decision 11 per STATE.md; REPORT-04 section 9 item 3).
- On the fresh export, the vector **index** load wrote nothing: 120 `researcher-profile-v1` records offered, 0 written, 120 refused, every rejection detail naming "stage S08" (REPORT-03 section 4). That is the correct outcome while no embedding exists.

## 6. Metadata fields (vectors)

**Filterable vocabulary**, the 16 `VectorFilterField` wire names the codec can write (REPORT-01 section 7): `documentType`, `subjectId`, `researcherId`, `coResearcherId`, `communityId`, `workId`, `venueId`, `topicId`, `institutionId`, `source`, `windowStartYear`, `windowEndYear`, `pathLength`, `identityPolicyVersion`, `graphPolicyVersion`, `runId`. Range-capable fields are written as numbers. Compact `a_<key>` attributes are also written.

**Which of these a query may filter on is set per index, not by this list.** Each `VectorIndexName` carries its own `filterFields` (`modules/core/.../model/Vectors.scala:93-175`). Reading those five lists, neither `identityPolicyVersion` nor `graphPolicyVersion` appears in any index's `filterFields`. A manifest may therefore not declare either as filterable (section 6.1, human decision 12).

**Declared non-filterable** to the index: `textBucket`, `textKey`, `textHash`, `schemaVersion`, `indexName`, `embeddingModelId`, `sourceRunId`, `transformationId`, `provenanceDepth`. `AllowedKeys` is a closed set and `encodeJson` refuses any key outside it.

**Long text is not stored in vector metadata** (spec gate 1). The text lives in ordinary object storage under the content-addressed `semantic-context/v1/...` key; the vector metadata holds only a three-value pointer (`textBucket`, `textKey`, `textHash`). `VectorRecord` has no `text` field. The longest `SemanticSummary.text` in the earlier Phase 6 run-0021 export is 1,254 characters, against the 128-character filterable cap (REPORT-01 section 14, gate 1).

Bounds (UNSOURCED module contracts, section 9): a filterable value or attribute is capped at 128 characters; the three text-pointer keys are capped at 1024; the whole encoded record at `MaxTotalChars + 1024 + 512`; the core caps (8 attribute entries, 1024 total characters) are enforced in the adapter (REPORT-01 section 7).

### 6.1 The `filterableMetadata` translation table (human decision 9, report 05 defect 7)

The Spark producer declares `filterableMetadata` using `SemanticSummary` field names; the storage consumer writes `VectorFilterField` names. Nothing translated, so `kind` was filterable in name only and a filter on it selected nothing (REPORT-04 section 6). The human decided that the consumer translates and enforces; `modules/core` and the producer are unchanged (REPORT-05 defect 7). `VectorMetadataCodec.producerFilterNames`:

| Producer name | Codec fields written |
|---|---|
| `kind` | `DocumentType` |
| `windowId` | `WindowStartYear` and `WindowEndYear` |
| `subjectId` | `SubjectId` |
| `runId` | `RunId` |

- A name that already equals a `VectorFilterField` wire name translates to itself (`VectorMetadataCodec.scala:137-143`). `identityPolicyVersion` and `graphPolicyVersion` translate that way, but see the next bullet.
- **Translating is not enough; every routed index must be able to filter on it** (human decision 12, review finding H1). `checkDeclaredFilterable` (`VectorMetadataCodec.scala:170-222`) refuses a manifest in three cases: no routed index is given; a declared name translates to nothing; or a declared name translates to a field that is outside the `filterFields` of any routed index, naming the name, its translated fields and the index. `isHonouredBy` (`VectorMetadataCodec.scala:150-151`) is the per-index test.
- The routed indexes are the index of every `SummaryKind`, because a summary manifest's rows may be of any kind (`S3VectorsLoader.routedIndexes`, `Loaders.scala:468`). That set includes `topic-institution-summary-v1`.
- `S3VectorsLoader.prepare` calls `checkDeclaredFilterable` before any record is prepared, and now keeps the translated field list in `Prepared.filterFields` (`Loaders.scala:262-266, 278`; the case class at `Loaders.scala:245`) instead of discarding it. It runs after `RunScope.checkManifest` and before any text write.
- The encoder's closed key set and caps are unchanged; honouring a translated name does not widen what is written (`isWritableKey` is the encoder's gate, `isAllowedKey` the manifest check).

What is still not shown: the contract test for this defect asserted name acceptance, not that a filter term selects records (review finding F1, [report 06](agent-runs/phase-07/reports/06-code-review.md)). The author did not re-read `tests/**` and cannot say whether it was replaced. See section 12, item 1.

### 6.2 What the Spark producer declares and drops (human decisions 10 and 12)

Verified in `modules/spark/src/main/scala/scholarchain/spark/`:

- **Filterable declaration.** The S3 Vectors manifest declares `filterableMetadata = Vector("kind")` only (`GraphExport.scala:64-70`, used at `GraphExport.scala:329`). `identityPolicyVersion` and `graphPolicyVersion` are still written on every summary, as plain non-filterable fields (stated in the `GraphExport.scala:64-70` comment; the author did not separately trace where the summary writes them).
- **A WORK summary with no publication year is not emitted.** `keepCounted(ctx, picked, col("year").isNotNull, WorkCandidates, WorkDroppedNoYear)` (`SemanticSummaries.scala:330`).
- **A COLLABORATION_PATH summary whose status is not FOUND is not emitted.** `keepCounted(... col("status") === lit(PathStatus.Found.wire), PathCandidates, PathDroppedNotFound)` (`SemanticSummaries.scala:261-267`).
- **The drops are visible as four Spark counters** (`SemanticSummaries.scala:52-61`):

| Counter | Meaning |
|---|---|
| `SEMANTIC_WORK_SUMMARY_CANDIDATES` | works picked by the top-N author-mention ranking |
| `SEMANTIC_WORK_SUMMARIES_DROPPED_NO_YEAR` | picked works not emitted because they have no year |
| `SEMANTIC_PATH_SUMMARY_CANDIDATES` | path-evidence rows (with both researcher names) considered |
| `SEMANTIC_PATH_SUMMARIES_DROPPED_NOT_FOUND` | path candidates not emitted because the status is not FOUND |

- **Mechanism.** `keepCounted` (`SemanticSummaries.scala:76-90`) takes two `count()` actions, `in.count()` and `in.filter(keep).count()`, records the candidates and `n - k` as the dropped count through `ctx.count`, and returns the filtered frame. It takes no `.head()`, `.collect()` or other driver-bound row action; each `count()` returns one Long. A row where `keep` evaluates to null is counted as dropped, because the dropped count is `candidates - kept` over the same filter. The scaladoc records that a Spark accumulator was rejected because it is not exact under stage retry or repeated evaluation; that is the author's reading of a comment, not a tested claim.
- **Books balance, checked in the run.** `AnalyticsRun.scala:529-556` registers two checks: `SEMANTIC_COMMUNITY_AND_PATH_COUNT` (path emitted + dropped = candidates, and candidates = `PATH_EVIDENCE`) and `SEMANTIC_WORK_COUNT` (work emitted + dropped = candidates, and candidates = `min(summaryWorks, WORKS)`).
- **Observed result of the change.** The orchestrator observed `sbt check` EXIT=0 at 13:44:58 with sparkAnalytics 66 tests and crossModuleTests 306, total 1,749 tests, 0 failed, 4 canceled ([command-output.md](agent-runs/phase-07/command-output.md)). The author has NOT seen the counter values of any export run made after this change; no report records one. The earlier expectation of "no count change on the 1k cohort" (STATE.md) is an expectation, not an observation.
- **Not claimed.** The fresh-export figures in section 11 were taken before this change. This document does not say what the new counters read on that cohort.
- Core's invariants are not relaxed (human decision 10). The load-time refuse-and-count in storage stays as a backstop.

## 7. Batch sizes, retry policy and idempotency

### 7.1 Batch sizes

All are UNSOURCED module contracts (section 9); REPORT-01 section 8 states "Every one of these is a module contract chosen here, not a transcribed service limit".

| Operation | Bound |
|---|---|
| Graph upsert | `GraphStorePort.MaxUpsertBatch` = 500 per call. A larger batch is an invalid request and nothing is sent |
| Vector upsert | `S3VectorsStore.MaxBatchRecords` = `VectorRecord.MaxBatchRecords` = 500 |
| Object listing | `ObjectStorePort.MaxKeysPerPage` = 1000 per page |
| Operational partition read | `OperationalStorePort.MaxQueryLimit` = 1000 |
| Bulk-load CSV | at most `OpenCypherCsv.MaxRowsPerFile` = 50,000 rows per file and never more than `ObjectContent.MaxBytes` = 16 MiB |
| Curated JSONL copy | `S3CuratedLoader.maxRowsPerObject` = 5,000 rows per object |

### 7.2 Retry policy

`RetryPolicy(maxAttempts = 4, baseBackoffMillis = 50, maxBackoffMillis = 2000)` is the default on every adapter. Exponential backoff with full jitter: attempt n waits a random duration in `[0, min(2000, 50 * 2^(n-2))]`, so the ceiling schedule for a four-attempt call is 50, 100, 200 ms. This is asserted with the sleep recorded and not taken. A retry happens exactly when `StorageErrorKind.retryable` is true, which is true for `TRANSIENT` and `LIMIT_EXCEEDED` and false for the other four. Classification uses the SDK's own error metadata and the exception class name, never a message match. Operator-facing details carry no endpoint, host-with-port, ARN or access material (asserted) (REPORT-01 section 9).

The retry schedule is the module's own choice. It was observed only against fakes that inject failures; no real throttling was observed.

### 7.3 Idempotency strategy

Four mechanisms, one per store, all keyed on identifiers the upstream already computed (REPORT-01 section 10).

1. **Objects.** Compare content hashes, never lengths: absent is `Inserted`; present with the same hash is `Unchanged` and not written; present with another hash and `ifAbsentOnly` is `Conflict`, stored object untouched.
2. **Graph.** Classify, then create. One existence read per label returns stored content hashes for the batch. Same hash is `Unchanged` and not sent; another hash is `Conflict`, reported, stored element left alone; only absent ids are sent with `MERGE ... ON CREATE SET`. The content hash excludes `provenance.pipelineRunId` and `codeVersion`, so the same node exported by a later Spark run reloads as `Unchanged`.
3. **Operational and serving items.** Every write is conditional. `IfAbsent` sends `attribute_not_exists(pk)`; `IfRevisionMatches(r)` sends `revision = :expected` and requires the offered item to carry `r + 1`. On a refusal the adapter reads the stored item and answers `Unchanged` if its content hash matches, else `Conflict`. The content hash excludes `revision` only.
4. **Vectors.** `GetVectors` for the batch's keys, then compare embedding and metadata: absent `Inserted`; equal `Unchanged`, not sent; different `Conflict`, counted and left untouched.

A conflict is counted once, in `outcomes.conflict`. `rejected` holds elements refused before comparison with the store. `LoadReport.isNoOp` is true exactly when every table load wrote nothing, refused nothing and found every row unchanged.

**Observed on the fresh export (fakes):** second pass of every loader was a no-op: NEPTUNE 7,177 unchanged, DYNAMODB 12,810 unchanged, S3 curated 27,988 unchanged, S3 semantic text 1,062 unchanged, all with 0 inserted, 0 conflict, 0 rejected, and the fakes held identical contents after both passes (REPORT-03 section 3). That evidences the logic. It does not evidence behaviour of real DynamoDB conditional writes or real Neptune `MERGE`.

### 7.4 Phase 11 repairs: count before write (B2) and logical resource names (D3)

Added 2026-11-11. The Phase 11 changes are uncommitted and the human gate is open. The phase's full `sbt check` passed (updated 2026-11-11; LOG `check.log` line 3818 `EXIT=0`; see the Phase 11 update note at the top of this file).

**B2, the DynamoDB serving loader checks every row count before the first write.** Before Phase 11, `DynamoDbAnalyticsLoader` put each row while streaming and compared the manifest's `recordCount` only afterwards, so a refused load left serving items behind (review report 07, B2). Now `load` counts every table the manifest lists, with `rows.rowCount(ref)`, before the `LoadAccumulator` is built and before any item is put; a mismatch on any table (too many rows or too few) refuses the whole load with the same error as before, "`<table>` was not loaded completely: `<detail>`" (SRC `modules/storage/src/main/scala/scholarchain/storage/load/Loaders.scala` lines 99 to 131). So a wrong count in the second table also refuses the load before the first table is written (REPORT 10). The check after each table's load is kept (SRC `Loaders.scala` line 210). Cost (REPORT 10): each table is read twice, once to count (a full stream for JSONL, the footer only for Parquet) and once to load; if a table changed between the two reads, the post-load check catches it but items may already be written, the same exposure as before. Proving tests (REPORT 15, all PASS in the 731 run): `VectorSpecLoadCountResourceNameAdversarialSpec` :199 (recordCount 100 against 99 and against 101 rows, zero items written) and :222 (one wrong count of two tables, nothing written for either, both orders). The Neptune and curated loaders already checked before writing (review report 07, B2).

**D3, `LogicalResourceName`: adapters refuse a resource name that is not logical.** The name an adapter is built with becomes `StorageError.resource`, and core's contract says a resource is a logical name, never an endpoint, ARN or URL. Before Phase 11 an adapter accepted any string (step-a defect D3, [report 02](agent-runs/phase-11/reports/02-test-engineer-gap-tests.md)). The rule (SRC `modules/storage/src/main/scala/scholarchain/storage/StorageSupport.scala` lines 203 to 246) accepts a name only when it:

1. matches `[A-Za-z0-9][A-Za-z0-9._-]{0,254}` (so no `:`, `/`, `@` or whitespace);
2. passes `SafeText.isSafe`;
3. does not contain `amazonaws` (any case) and does not end in `.aws`;
4. holds no 12-digit token standing alone between separators (`(^|[._-])[0-9]{12}($|[._-])`, line 224).

A refused name throws `IllegalArgumentException` at construction. The message names only the field, for example "graphName must be a logical resource name ... the configured value was refused and is not repeated here" (lines 241 to 244). Adapters that call it (SRC, `grep` of `LogicalResourceName.require`): `NeptuneGraphStore` and `LocalAnalyticsGraphStore` (`graphName`), `DynamoServingTable` and the base class `DynamoOperationalStore` (`tableName`, so all eight operational stores), and `S3VectorsStore` (`vectorBucket` and `specBucket`). Proving test (REPORT 15): `VectorSpecLoadCountResourceNameAdversarialSpec` :284, covering 13 constructions, with the control :302.

**Not covered by D3 (REPORT 10, recorded limits):** `S3ObjectStore` takes its bucket from each `ObjectRef` and has no constructor name to check; `NeptuneBulkLoadWriter`, `S3VectorsLoader`, `S3CuratedLoader` and `ObjectStoreEmbeddingIdentityRegistry` take bucket names that go into `ObjectRef`s; `LoadManifests` and `TableRowSources` pass file paths or URIs as the resource. The reviewer adds that `Main.scala` still renders `LoadManifests` errors whose resource is a file path (report 16, D3 row).

**Naming rule and its consequence (finding G1-1, human decision 16, "Forbid, document as a naming rule").** Rules 3 and 4 are stricter than core's configuration grammar. Core accepts, for example, a table `scholarchain-jobs-<12 digits>` or a vector bucket `scholarchain-vectors-<12 digits>` (SRC `modules/core/src/main/scala/scholarchain/core/config/ScholarChainConfig.scala` lines 325 and 332, the bucket and table patterns, which do not exclude digits or `amazonaws`). By design, the storage check then refuses such a name:

- **Resource names with an account-ID suffix (a standalone 12-digit token) or containing `amazonaws` are forbidden.** Appending the account ID is a common way to make S3 bucket names unique; it is not allowed here. **Phase 12 Terraform naming must avoid both forms.**
- **Known limit:** because configuration validation accepts the name and the adapter throws, `Main.start` can throw `IllegalArgumentException` from the service composition instead of returning its documented `Left` ("Left when any check fails", SRC `modules/services/src/main/scala/scholarchain/services/Main.scala` lines 98 to 101). It still fails closed and the message carries no value (report 16, G1-1). See [services.md](services.md) section 17.

## 8. The seven defects found by cross-module tests, and their repairs

Step (f) tests ran the real Hadoop, entity-resolution and Spark producers into the real storage loaders over fakes. They found 7 defects (REPORT-04 section 1); storage-engineer repaired all 7 (REPORT-05). Orchestrator-observed result after the repair: `sbt check` EXIT=0, 2026-11-10 08:06:26, storage 156 succeeded with 4 canceled, `crossModuleTests` 306 succeeded with 0 failed and 0 ignored, 1,741 tests in total with 0 failed ([command-output.md section 7](agent-runs/phase-07/command-output.md)). The author did not re-run it.

| # | Defect | Repair |
|---|---|---|
| 1 | Serving loader accepted a row whose identifier did not match its content (the shape of the stale ids of runs 0003 to 0009) | `AnalyticRows.validate` decodes every row through the core codec before an item is built |
| 2 | Serving loader accepted a row with no provenance and stamped it with the load's own | the same validation refuses a row with none |
| 3 | Curated copy validated nothing; `rowsRejected` was always 0 | each row is validated; refusals are counted and not written or registered |
| 4 | Manifest `sortKey` never checked | the loader returns an invalid-request error if the manifest sort key differs from the adapter's |
| 5 | No check that a table reference belongs to the run its manifest names | `RunScope` refuses a reference whose `run=` path segment differs, or that has none, and a manifest produced by another run (section 8.1) |
| 6 | Venue sentinel `"none"` refused the whole paper summary | consumer-side: `identifierFact` treats only the sentinel `"none"` as absent and refuses any other malformed id (section 8.1) |
| 7 | `filterableMetadata` vocabulary mismatch | the translation table in section 6.1, plus the per-index check added after review (section 6.1) |

### 8.1 Behaviour after the code review (report 06) and human decisions 12 to 14

The code reviewer found the repairs partial on defects 5 and 7 and raised findings H1, M1 to M4 and F2, F3 ([report 06](agent-runs/phase-07/reports/06-code-review.md)). The source now contains the changes below. Each was read in the current files; none was executed by the author; the full `sbt check` of 2026-11-10 14:57:38 covers them (see the verification gap at the top). Paths are under `modules/storage/src/main/scala/scholarchain/storage/`.

| Topic | Behaviour in the current code | Where |
|---|---|---|
| Declared filter names | Translated, and refused unless every routed index can filter on the translated fields (human decision 12; review H1) | `vectors/VectorMetadataCodec.scala:137-222`; `load/Loaders.scala:262-266, 468` |
| Table reference with no `run=` segment | Refused (human decision 14; review F2). The error says the reference "names no producing run" | `load/AnalyticRows.scala:148-168` |
| Table reference naming another run | Refused | `load/AnalyticRows.scala:148-177` |
| Manifest produced by another run | Refused when `manifest.provenance.pipelineRunId` differs from `LoadContext.sourceRunId` (review L5) | `load/AnalyticRows.scala:188-200` |
| Which loaders run `RunScope.checkManifest` | DynamoDB serving, S3 Vectors `prepare`, curated S3, Neptune `load`, and the Neptune bulk writer `generateAndStore` (review M2) | `load/Loaders.scala:89, 256, 699`; `load/NeptuneLoader.scala:66, 213` |
| Vector `index` step | Checks the manifest's run only (`checkManifestRun`); it takes no table references | `load/Loaders.scala:399-407` |
| `rowsRejected` | The true count. `TableLoadResult` count is passed by `addCounted(... rowsRejected, rejectionSample)`; callers pass `rowsRead` minus decoded rows, not the sample size. A sample longer than the claimed count is refused as a counting error. The rejection sample is capped at `LoadReport.MaxRejectionSamples = 50` (review M1) | `load/LoadContext.scala:140-175`; `load/Loaders.scala:301-309, 386`; `load/NeptuneLoader.scala:128-131, 162-170, 373-381`; `modules/core/.../model/Storage.scala:323` |
| DynamoDB serving item attributes | `sourceRunId` is the record's own `provenance.pipelineRunId`; `loadRunId` is the load run. A record with no readable `provenance.pipelineRunId` is refused (review M3) | `dynamodb/DynamoServingTable.scala:51-87, 246-262` |
| Curated loader and a Conflict | No registration after a Conflict: `register` returns `None` and the tally counts it as skipped (review M4) | `load/Loaders.scala:864-870`, `RegistrationTally` at `load/Loaders.scala:974-988` |
| Curated loader reports registry outcomes | `CuratedLoad(report, registrations, registrationsSkipped, unwrittenTables)`: registry INSERTED and UNCHANGED counts, objects skipped, and tables with no object written | `load/Loaders.scala:938-955` |
| Curated table whose every row was refused | No object is written and none registered; the table goes into `unwrittenTables` and is reported with its rejections (review L4) | `load/Loaders.scala:770-774` |
| `identifierFact` | Only the producer's sentinel `"none"` is treated as absent. A valid id is kept. Any other value is refused with a message naming the fact, which becomes the summary's rejection in the load report (human decision 13; review F3) | `load/Loaders.scala:471-501` |

Registry rerun (review M4, finding I6), read in code and test: `sameRegistration` (`load/Loaders.scala:963-971`) compares kind, bucket, object key, content hash, size, record type, record count and producing run, and excludes `registeredAt`, the object version and the registering load's provenance (doc comment `Loaders.scala:957-962`). `register` returns `Unchanged` without a put when the stored entry matches (`Loaders.scala:876-877`), and refuses with a disagreement otherwise (`:878`). The test "M4: a curated rerun is a true no-op, the artifact registry included" (`LoaderReviewRepairSpec.scala:630-651`) asserts registrations `IdempotencyCounts(0L, 2L, 0L)` on the rerun, no new registry put, and registry items identical to the first run including `registeredAt`. The author read these lines; the test result is covered by the 14:57:38 `sbt check`, not by an author run. The curated loader counts through `LoadAccumulator.add`, which uses the full rejection list's size as the count (`load/LoadContext.scala:120-135`), so its count is not the capped sample.

Defects 1 to 3 share one root cause: `DynamoDbAnalyticsLoader` and `S3CuratedLoader` never decoded rows through the core codec although their scaladocs said they did (REPORT-04 section 6, REPORT-05). This is stated here because a reader trusting a scaladoc would have been misled.

Two further disclosures from REPORT-05: the report could not use `git diff` because `modules/storage/` is untracked, so "what changed" is inferred from comments and test names; and the author of REPORT-05 did not verify that the Neptune loader calls `RunScope` (REPORT-05 defect 5). Defect 2: REPORT-05 did not verify whether the row's own validated provenance is retained when the item is built with the load's provenance argument.

Earlier, an over-strict mapping in `S3VectorsLoader.recordOf` refused 56 of 1,062 summaries on the first fresh-export load (36 COLLABORATION_PATH read under the wrong fact name `pathLength` instead of `hopCount`, and 20 WORK summaries with no `window`). It was fixed and re-measured at 1,062 of 1,062 mapping cleanly (REPORT-03 section 5). That was storage's own defect, not the producer's.

## 9. Service limits: UNSOURCED

**No service limit is quoted anywhere in this module or this document.** The storage-engineer read no current AWS service documentation. Both attempts to fetch the S3 Vectors limitations page and the DynamoDB quotas page were refused by the dangerous-command guard, and neither was bypassed (REPORT-01 section 11). Observed refusal text:

```text
BLOCKED by guard-dangerous [S1-secret-read]: the request references a .env file, key,
credential store, Terraform state, or secret directory
```

Consequently every number below is a module contract chosen by the implementer, not an AWS limit:

| Bound | Value | Where it appears |
|---|---|---|
| Graph upsert batch | 500 | section 7.1 |
| Vector batch | 500 | section 7.1 |
| Listing page | 1000 keys | section 7.1 |
| Operational partition read | 1000 items | section 7.1 |
| Object provenance metadata | 1536 characters (`S3ObjectStore.MaxProvenanceMetadataChars`) | REPORT-01 section 2, 11 |
| Vector metadata | 128 per value; 1024 total; encoded cap `MaxTotalChars + 1024 + 512` | section 6 |
| CSV part | 50,000 rows, 16 MiB | section 7.1 |
| JSONL object | 5,000 rows | section 7.1 |

Three bounds (vector batch, vector metadata, object metadata) carry a code comment saying the current service limit was not read and must be confirmed before any cloud load, and that a smaller service limit replaces the module value (REPORT-01 section 11).

**A correction recorded in the source report.** An earlier scaladoc on `MaxProvenanceMetadataChars` claimed "the documented service limit ... is 2 KB (Amazon S3 User Guide ... read 2026-11-09)". That page was not read. The citation was fabricated and was removed; the value 1536 is unchanged (REPORT-01 section 2). Do not reintroduce a 2 KB figure from this history.

What was verified offline is the SDK API surface only: the four 2.57.11 service jars were inspected with `javap` (REPORT-01 section 11). That is API shape, not a quota.

**MANUAL ACTION REQUIRED before any cloud load** (REPORT-01 section 11): confirm from current documentation (a) the maximum vectors per `PutVectors` request; (b) the maximum total and filterable metadata size per vector; (c) the permitted dimension range; (d) the maximum user-metadata size per S3 object; (e) the DynamoDB item-size limit against the largest `record` attribute written. Owner: infra-engineer or the human architect. Where a confirmed limit is smaller than the module value, the module value changes.

### 9.1 Other unverified assumptions

Stated as assumptions in REPORT-01 (assumptions paragraph): that the service accepts `cosine` and `euclidean` as metric names and `float32` as the data type, and that Neptune accepts the openCypher statements in `NeptuneStatements` as written. Each is exercised only by a disabled integration test.

### 9.2 The S3 Vectors filter wire form: UNVERIFIED

`VectorMetadataCodec.encodeFilter` renders an equality term as `{field: {"$in": [...]}}`, a range as `{field: {"$gte": .., "$lte": ..}}`, and several fields under `$and`. The operator names `$in`, `$gte`, `$lte` and `$and` are from the implementer's memory and are not confirmed (REPORT-01 section 11). The module promises the core semantics `VectorFilter.matches`; the fake decodes the wire filter back and applies it, so tests of the fake test the contract, not the wire form. The wire rendering is exercised only by the disabled integration test "the vector filter wire form is the one the service understands". **A cloud load must not proceed on these operators as written.** REPORT-01 calls this the single highest-risk unverified assumption in the module (section 17 item 4).

## 10. Cleanup procedures

There are none inside this module, by design (REPORT-01 section 12).

- No port or adapter offers delete, truncate, drop, remove or purge. `Phase7GateSpec` reflects over the method names of the five core ports and four adapters and asserts none contains those words. (That is the Phase 7 test as reported. The author did not check whether it was extended to the three Phase 10 stores. By reading, `LocalDynamoDbClient` and `LocalObjectStore` implement no delete, section 3.5.)
- Rows leave a table only through its own time-to-live, which exists for the two rebuildable tables and is refused on the three audit tables. Since Phase 10 the time-to-live also exists for the query job, idempotency and evidence index tables (section 4).
- A conflicting element is reported and left alone, never replaced.
- The bulk-load generator writes files and a manifest and starts no loader job.
- The integration tests delete nothing. Everything they write is run scoped under a prefix naming that test run, bounded to at most 4 objects, 4 vectors and 4 graph elements, so a rerun is idempotent.

**The cleanup procedure for a test run, a stale load or a bucket is a lifecycle rule or a Terraform change.** infra-engineer authors it and the human architect applies it ([agents.md](agents.md) section 7, data destruction). No such change exists yet. This document does not invent one.

## 11. Observed results

### 11.1 Throughput: in-memory fakes on one laptop, not AWS

Caveat that governs every figure in this table: a `local[4]` Spark export of the bounded DBLP 1k cohort, loaded into in-memory fakes of the SDK client interfaces on one laptop. It measures the Parquet reader, core codecs, key derivation, hashing and idempotency comparison. It measures no AWS service, no network and no throttling, and it is NOT a capacity estimate for any service (REPORT-03 section 4).

Export `run-7c0f1e2d-0101-4000-8000-000000000101`. **Throughput caveat (human decision 15, 2026-11-10):** these figures were measured before per-row codec validation was added to the serving and curated loaders. They were NOT re-measured; the human decided to close the phase on correctness with this caveat. They are not the speed of the code as it now is.

| Target | Rows | Pass 1 | Pass 2 | Rejections |
|---|---|---|---|---|
| NEPTUNE | 7,177 | 1,034 ms, 6,941 rows/s | 325 ms, 22,083 rows/s | 0 |
| DYNAMODB | 12,810 | 1,363 ms, 9,398 rows/s | 1,435 ms, 8,927 rows/s | 0 |
| S3 curated | 27,988 | 1,329 ms, 21,059 rows/s | 1,195 ms, 23,421 rows/s | 0 |
| S3 semantic text | 1,062 | 229 ms, 4,638 rows/s | 166 ms, 6,398 rows/s | 0 |
| Neptune bulk CSV | 7,177 | 311 ms, 23,077 rows/s | none | 0 |

Total 49,037 rows across the four targets with 0 errors and 0 rejections, as reported by REPORT-03 section 4. Per-table counts: 2,614 nodes, 4,563 relationships (2,402 AUTHORED, 2,161 COAUTHORED_WITH), 12,810 serving items, 349 curated objects with 349 registered artifacts, 1,062 text objects and 1,062 prepared vector records with no embedding, and 4 bulk-load CSV files (REPORT-03 section 2).

### 11.2 Gate evidence

Report 01 section 14 maps each of the eight spec gate items to a test. Gate 7, reviewer approval of schema and failure handling, is not the implementer's to claim. code-reviewer's verdict is "APPROVE WITH FINDINGS, with conditions" and states gate item 7 is not to be ticked until conditions C1 to C4 close and a fresh reviewer verifies the repair ([report 06](agent-runs/phase-07/reports/06-code-review.md)). It is not ticked here; the human ticks gates. Gate 8 `sbt check` is cited in section 8 above, from the orchestrator's observation.

REPORT-01 section 14, gate 8, quotes an earlier check ("1,700 tests"). That is superseded by the orchestrator-observed 1,741 (08:06:26) and then by 1,749 at 13:44:58 (1,749 tests, 0 failed, 0 ignored, 4 canceled, [command-output.md](agent-runs/phase-07/command-output.md)). The 1,749 run predates the storage edits noted at the top of this file.

### 11.3 The integration-test property

The bounded AWS integration tests (4 tests, one per adapter) run only when the system property **`-Dscholarchain-storage.integration=true`** is set and the environment names an approved environment through `SCHOLARCHAIN_CONFIG_FILE`. Otherwise they cancel, which is why `sbt check` reports "canceled 4" for storage. The name avoids the `scholarchain.` prefix because `ScholarChainConfigLoader` treats an unknown system property under that prefix as a validation error. A test asserts the exact name (REPORT-01 section 3). No environment is approved, so these tests have never run against AWS.

*Phase 15 update, 2026-11-18 (documentation-engineer; source `modules/storage/src/main/scala/scholarchain/storage/EmulatorEndpoint.scala` and `AwsClients.scala`, read that day).* An optional second property, **`-Dscholarchain-storage.emulator-endpoint=<url>`**, points the S3, DynamoDB and S3 Vectors clients at a local AWS Emulator. It takes effect only when `-Dscholarchain-storage.integration=true` is also set; with the integration property absent it is ignored. The value must be an `https` URL whose host is exactly `127.0.0.1`, `localhost` or `[::1]`, with no user information, query, fragment or path; any other value is an error and is not echoed. With an endpoint, S3 uses path-style addressing and host-prefix injection is disabled on those three clients. The Neptune client is unaffected, and the Neptune integration test cancels in emulator mode. The emulator serves TLS, so the test JVM must trust its CA. The human-run runner is `target/phase15-logs/run-emulator-storage-tests.sh` (git-ignored). **That run was done by the human on 2026-11-18 and passed** (Observed, human-run; log `target/phase15-logs/emulator-storage-tests.log`): 3 tests succeeded, 0 failed, 1 canceled (the Neptune test, by design in emulator mode), `EXIT=0`. It shows the S3 put and get with provenance, the DynamoDB conditional write and the S3 Vectors filter wire form work against the emulator. It does not show fidelity to real AWS, and Neptune was not exercised. `sbt storage/test` after the change reported 454 passed, 0 failed, 4 canceled, EXIT=0 (orchestrator, entry 18 of the emulator log); the 4 canceled are still the 4 integration tests. Details and limits: [aws-emulator.md](aws-emulator.md).

## 12. Known limitations

These began as report 05's open findings 1 to 3. Items 1 to 4 are restated below as they stand against the current code after the code review (report 06) and human decisions 10 to 14. Nothing here marks a gate item as passed.

1. **Filter selection is still not shown by a test the author has seen.** The review (F1) found the defect 7 contract test asserted only `isAllowedKey && isFilterableKey` (`tests/contracts/SparkExportToStorageLoadContractSpec.scala:482-489`, per report 06), so it showed name acceptance and not that a filter term on `kind` selects records. Report 06 asks test-engineer to replace it with a real filter query. The author did not read `tests/**` and cannot say whether that was done. What the code now does is stricter than at review time: `checkDeclaredFilterable` refuses a name no routed index can filter on, and the translated field list is kept in `Prepared.filterFields` (section 6.1). The index spec's filterable set still comes from `indexName.filterFields`, not from the manifest's declaration (`load/Loaders.scala:628`).
2. **A reference with no `run=` segment is refused** (human decision 14), as is a reference naming another run and a manifest produced by another run, on the DynamoDB, vector `prepare`, curated, Neptune and bulk-writer paths (section 8.1). The protection assumes the Spark layout: only run-scoped Spark output loads. A layout that does not put `run=<runId>` in a path segment is refused and cannot be loaded, by design.
3. **`identifierFact` refuses a malformed id other than the sentinel** (human decision 13). Only `"none"` is treated as absent. The refusal becomes the summary's rejection in the load report (`load/Loaders.scala:471-501`). A test refuses a non-sentinel malformed `institutionId`: `identifierFact(Map("institutionId" -> "NONE"), "institutionId", IdKind.Institution)` returns a refusal that includes `institutionId` (`LoaderReviewRepairSpec.scala:768-772`), alongside the `venueId` case at `:760-767`. The author read these lines.
4. **Two summaries with no valid core representation are no longer emitted by the producer** (human decision 10): a WORK summary with no publication year and a COLLABORATION_PATH summary whose status is not FOUND. The drops are counted by four Spark counters (section 6.2). The load-time refuse-and-count in storage stays as a backstop. No export run after this change is recorded, so no counter value is quoted. The gap that `topic-institution-summary-v1` has no producer is recorded in section 5 (human decision 11) and carried into S08 and S09.
5. **The `parquet-hadoop` 1.16.0 local-file vectored-read defect** (`EOFException: Read past End of File`) is worked around with `parquet.hadoop.vectored.io.enabled = false`. It did not appear in the Spark path. Any module reading these local exports with this version will hit it (REPORT-01 section 17 item 1).
6. **Runtime image and scanner.** STATE.md lists, as open human items, no approved vulnerability scanner and an EMR runtime image carrying vulnerable compression libraries that no ledger pin can fix. They are not storage-module items and are cited only as context.
7. **No diff for review.** `modules/storage/` is untracked, so review needs whole files (REPORT-05 finding 5).
8. **Phase 11 limits (added 2026-11-11).** Recorded as limits under human decisions 7 and 17, not fixed: G1-3 (index created before the spec CONFLICT is seen, section 5); D3 not covering the object store, loaders, registry and manifest paths (section 7.4); the account-ID and `amazonaws` naming rule and the `Main.start` throw (section 7.4); creation provenance on the index spec (section 5); and the LOW review findings B3 to B10 of [report 07](agent-runs/phase-11/reports/07-code-reviewer-pass-B.md), listed in [adversarial-testing.md](adversarial-testing.md) section 7.
9. **Stale test comments.** Report 06 (F4) found seven "LEFT FAILING ON PURPOSE" comments in `tests/**`, not one: `AdversarialStorageLoadSpec.scala:110, 143, 173, 247, 272, 597` and `SparkExportToStorageLoadContractSpec.scala:465`. The tests pass. The files are owned by test-engineer. STATE.md lists the refresh as outstanding; the author did not check whether it was done.

## 13. `ResearcherMetricCache`: a recommendation awaiting the human's decision

This is storage-engineer's analysis and recommendation. It is NOT a decision. The decision is outstanding (STATE.md, open items). The table was not created, and `DynamoDbConfig` in core carries only the five tables, so adding it later is a core change with a reviewed diff (REPORT-01 section 13). *Updated 2026-11-11:* since Phase 10 `DynamoDbConfig` carries eight tables (section 3.3); `ResearcherMetricCache` is still not one of them (SRC `ScholarChainConfig.scala` lines 46 to 55).

- **The access pattern:** collaboration metrics of researcher X in window W, as a bounded point read inside `operations.synchronousDeadlineMs`.
- **What already answers it.** (1) The serving table: `recordKey = RESEARCHER_METRICS#<researcherId>`, sort key `windowId`, one point read of a row Spark precomputed. A test demonstrates the read returning a `ResearcherMetrics` equal to the input. (2) The graph query `GraphQueryName.ResearcherMetricsById`, which aggregates at query time: strictly more expensive, useful as a cross-check.
- **Size, from the run-0021 manifests:** RESEARCHER_METRICS is 2,282 rows across 23 windows. The whole serving load for that run is 12,810 rows across 254 references. The fresh run reproduces 12,810 rows (REPORT-03 section 2).
- **Analysis.** A separate cache table would hold the same row under the same key for the same single access pattern. At 2,282 rows the serving table holds the entire population, so a subset cache reduces neither reads nor size. All metrics are precomputed for every window, so a write-through cache has nothing to add. Costs: a sixth table to create and secure, a second loader path, a second place a reload can leave a stale number, and a second source of truth for a figure already conditional on an untuned identity policy.
- **Recommendation to accept or reject:** do not add `ResearcherMetricCache` now. Revisit only on a measured latency failure of the serving-table read, or if S10 computes metrics at query time.
- **Limit of the evidence.** No latency was measured against DynamoDB. The 9,398 rows/s figure in REPORT-03 is for fakes and is no basis for a latency budget. REPORT-03 says it reinforces the recommendation; this document notes that the reinforcement is about key design, not latency.

Whatever is decided, every metric row is conditional on the untuned `er-researcher-v1` (section 2).

## 14. Link check

Run by the author on 2026-11-10 after the update: every relative Markdown link target in this file was tested for existence with a shell `-e` check. All 12 distinct targets exist: `agent-runs/phase-07/STATE.md`, `command-output.md`, `human-decision.md`, reports `01`, `03`, `04`, `05`, `06`, `agents.md`, `entity-resolution.md`, `hadoop-jobs.md`, `spark-jobs.md`. No broken link. Section anchors were not used. No link-check tool exists in the repository tooling that the author found; the shell check is the method. Command replay: none. This document has no reproduction commands, and `sbt` was not run; the `sbt check` results are cited from `command-output.md`.

Phase 10 update (2026-11-11): two links were added, `agent-runs/phase-10/STATE.md` and `services.md`. Both targets were checked to exist with the Read and Glob tools (no shell `-e` check this time). Command replay: none.

Phase 11 update (2026-11-11): links added to `agent-runs/phase-11/STATE.md`, `agent-runs/phase-11/reports/02-...`, `07-...`, `10-...`, `16-...`, and `adversarial-testing.md`. Every relative link target in this file was checked to exist with a shell `[ -e <target> ]` loop (21 distinct targets, 0 missing); no dedicated link-check tool was run. Command replay: none.

## 15. Contradictions and gaps in the sources

- REPORT-01 section 15 says step (e) "has not run" and no fresh-export load exists. That is superseded by REPORT-03, which loaded the fresh export. This document uses REPORT-03 figures.
- REPORT-01 gate 8 quotes 1,700 tests; the latest orchestrator-observed total is 1,749 (section 11.2).
- REPORT-01 sections 2 and 11 correctly describe the service limits as unsourced, but REPORT-03 describes "dimension 1024" as asserted on the manifest. No source records who chose 1024 or on what basis. Human decision 8 left the dimension unset until Phase 8.
- The seven defects of report 04 and the 7-ignored-test history: report 04 section 3 describes an earlier green with 7 ignored tests. That is historical and is not used here.
