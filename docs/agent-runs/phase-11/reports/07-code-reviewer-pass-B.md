# Report 07: code-reviewer, PASS B (spark, storage, embeddings)

Source: verbatim model output of the code-reviewer subagent, assembled by the orchestrator. Handback number 1 of 1. Work order first line: "You are review PASS B." (brief: `../briefs/03-code-reviewer-passes-A-F.md`). Received 2026-11-11 (UTC timestamp not recorded). The reviewer ran nothing; every finding is by reading. The orchestrator's spot-check is in `../STATE.md`.

---

PASS B

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: Phase 11 step b, S13, Pass B (brief `docs/agent-runs/phase-11/briefs/03-code-reviewer-passes-A-F.md`). Scope: `modules/spark`, `modules/storage`, `modules/rag/src/main/scala/scholarchain/rag/embedding`, `docs/embeddings.md`. Focus items: 1 (correctness), 5 (distribution), 7 (idempotency and provenance), 12 (cost).
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: none. I have no Bash, so I ran no tests and no sbt. I found every finding by reading the code. No hook blocked anything I did.
TEST RESULTS: none were pasted, and I could not run any.
VALIDATION RESULTS: none were pasted.

**Carried conditions:** `er-researcher-v1` is untuned and unvalidated, and identity confidence is UNCALIBRATED. Every runtime and storage test uses fakes and local in-memory clients, with the rule-based or local-hash model. Nothing has run against real AWS.

## FILES READ (all under /Users/roserobot456/Projects/scholar_chain)

- **Context:** `CLAUDE.md`, `docs/agents.md` (it was in context), the brief, `docs/agent-runs/phase-11/prompt.md` section 3.2 and nearby, `STATE.md` (the D3 and D4 rows).
- **Spark:** `CoauthorGraphBuilder.scala`, `GraphAnalytics.scala`, `PathJobs.scala` (lines 20-544), `Communities.scala` (lines 36-235), `Temporal.scala` (lines 150-239), `ExportReader.scala` (lines 90-199), `AnalyticsRun.scala` (lines 70-109, 505-534, 815-844). I also searched the whole module for write modes, `collect`, `coalesce` and checkpoints.
- **Storage:**
  - Read: `load/Loaders.scala`, `load/LoadContext.scala`, `load/NeptuneLoader.scala`, `StorageSupport.scala`, `s3/S3ObjectStore.scala`, `vectors/S3VectorsStore.scala`, `dynamodb/DynamoServingTable.scala` (lines 60-180), `neptune/NeptuneStatements.scala` (lines 40-120), `neptune/NeptuneGraphStore.scala` (lines 150-290), `embedding/EmbeddingBatchProcessor.scala` (lines 55-234), `embedding/EmbeddingIdentityRegistry.scala` (lines 60-170), `embedding/ModelVectorTargets.scala`.
  - Searched: `DynamoItems.scala`, `TableRowSources.scala`, `S3Layout.scala`, `EmbeddingIngestionDriver.scala`.
- **Embedding (rag):** `EmbeddingRunner.scala`, `LocalHashEmbedder.scala`, `Chunking.scala`, `WorkBuilder.scala` (searched).
- **Docs:** `docs/embeddings.md` (lines 60-219), `docs/spark-jobs.md` (searched).
- **Tests:** `modules/storage/src/test/.../embedding/EmbeddingStorageSpec.scala` (lines 294-323, 500-520), `EmbeddingKit.scala:177-181`.
- **Core:** `Embedding.scala` (`reconcile`, `EmbeddingRetry`, `IdentityDecision`), `Provenance.scala:57`, `ObjectStorePort.scala:94-104`.

## FINDINGS

**B1, MEDIUM (item 7, provenance): an index spec is keyed by index name only, and a conflicting spec write is silently ignored.**
- **Evidence:**
  - `S3Layout.scala:211-218`: the key is `graph/v1/vector-index/<indexName>/index-spec.json`, with no vector bucket in it.
  - `S3VectorsStore.scala:340-348`: `storeSpec` does `_ <- objectStore.put(... ifAbsentOnly = true)` and discards the outcome. `S3ObjectStore.put` returns a CONFLICT as a `Right` (`S3ObjectStore.scala:63-64`).
  - `ModelVectorTargets.scala:36,40`: each model label gets its own vector bucket, but `storeFor` is supplied by the caller. The test kit gives every model the same spec bucket (`EmbeddingKit.scala:180`, `bucket => new S3VectorsStore(bucket, vectorsClient, objects, IdentityBucket, ...)`).
- **Failing input:** the existing scenario in `EmbeddingStorageSpec.scala:294-319`. It runs model `test-embed...d1024`, then model `v2-d16` in the same rig, and the driver calls `ensureIndexes` for each (`EmbeddingIngestionDriver.scala:280`). Then call `rig.targets.store(m2.label).describeIndex(ResearcherProfileV1)`.
- **Impact:** `createIndex` for m2 reports success, but its spec, and the spec's provenance, are never stored. `describeIndex` for m2 then loads m1's spec. Per `S3VectorsStore.scala:116-126` it returns `Left` ("stored specification asks for dimension 1024 ... index reports dimension 16"). If the dimensions are equal, it instead returns another bucket's spec, `embeddingModelId` and provenance as if they were m2's. This breaks the class's own claim that "every stored element therefore carries provenance, including the index itself" (`S3VectorsStore.scala:63-66`).
- **Not covered by tests:** the only `describeIndex` test uses one model (`EmbeddingStorageSpec.scala:512-519`).
- **Owner:** storage-engineer. The fix is to scope the spec key by vector bucket and treat a spec CONFLICT as an error. test-engineer writes the two-model test.

**B2, MEDIUM (items 1 and 7): the DynamoDB loader writes items before it checks the manifest's row count.**
- **Evidence:** `Loaders.scala:121-181` calls `table.putIfAbsent` for each row while it streams. `LoadSupport.countCheck` runs only afterwards (`Loaders.scala:185-192`) and returns `Left("... was not loaded completely")`. A footer-only row count exists (`TableRowSources.scala:36-59`, `rowCount`) and is not called first. By contrast, `NeptuneLoader.scala:105-121` checks the count before any upsert, and `S3CuratedLoader` buffers rows and checks before writing (`Loaders.scala:756-774`).
- **Failing input:** a manifest whose ref has `recordCount = 100` while the table holds 101 valid rows (or 99).
- **Impact:** every valid row becomes a serving-table item. The load then returns `Left`, so no `LoadReport` records those writes, and the runtime can serve rows from a table whose load was refused. No data is deleted.
- **Owner:** storage-engineer. The fix is to call `rows.rowCount(ref)` and refuse before the first write. test-engineer writes the test.

**B3, LOW (item 7, counts): a committed DynamoDB put that times out is reported as UNCHANGED.**
- **Evidence:** `DynamoServingTable.scala:101-121`. `retry { put ... match { ConditionFailed => readItem ... same hash => Unchanged } }`.
- **Failing input:** the first `putItem` commits but returns 500 or a timeout (retryable). The retry gets `ConditionalCheckFailed`, the hashes are equal, and the row is counted UNCHANGED.
- **Impact:** a first-time insert is counted as unchanged, so `rowsWritten` is understated. The data is correct.
- **Owner:** storage-engineer.

**B4, LOW (item 7): `ifAbsentOnly` is not enforced by the server.**
- **Evidence:** `S3ObjectStore.scala:59-67` does `head`, then an unconditional `putObject` (`S3ObjectStore.scala:213-222`, which has no if-none-match precondition). The port contract says `ifAbsentOnly` "refuse[s] an overwrite" (`ObjectStorePort.scala:94-97`).
- **Failing input:** two concurrent loaders write the same key with different bytes. Both heads see "absent", the last put wins, and both report INSERTED. The registry entry written by the first loader then names a hash that is not stored.
- **Impact:** the exposure is low today, because keys are run-scoped or content-addressed and the loaders are single-threaded.
- **Owner:** storage-engineer.

**B5, LOW (item 7): the vector `source` filter takes only the first source.**
- **Evidence:**
  - Storage takes the manifest-level source, not the summary's own: `Loaders.scala:551-555`, `Option(provenance.sources)...headOption.map(_.source).orElse(Some(SourceType.Dblp))`, where `provenance` is the load provenance built from `manifest.provenance.sources` (`Loaders.scala:267-270`).
  - rag does the same with the document's own sources: `WorkBuilder.scala:222`, `doc.provenance.sources.headOption.map(_.source)`.
- **Failing input:** a summary whose sources are [DBLP, OPENALEX]. A query filtered on `source = OPENALEX` misses it. In the storage path, every vector is tagged with the manifest's first source, whatever the summary's own source is.
- **Dead default:** the `orElse(Some(SourceType.Dblp))` default is a fabricated provenance value. It is unreachable today only because `Provenance` requires at least one source (`Provenance.scala:57`).
- **Impact:** harmless for the current DBLP-only corpus. This is an inference.
- **Owners:** storage-engineer and rag-engineer.

**B6, LOW (item 7, race): a Neptune MERGE that finds an existing element is counted INSERTED without a hash check.**
- **Evidence:** `NeptuneGraphStore.scala:247-265` counts every returned id as inserted. The MERGE returns `contentHash` (`NeptuneStatements.scala:84-85, 99-100`), and that value is not compared.
- **Failing input:** another loader creates the same `nodeId` with different content between the exists-read (`:223`) and the MERGE. `ON CREATE SET` does not fire, the id comes back, and the row is counted INSERTED instead of CONFLICT.
- **Owner:** storage-engineer.

**B7, LOW (item 12, cost): Spark checkpoint files are never cleaned up.**
- **Evidence:** `AnalyticsRun.scala:95-99` puts the default checkpoint directory under the output root (`_state/graph=.../run=.../checkpoint`). Components, k-core, label propagation and the BFS rounds checkpoint every round (`GraphAnalytics.scala:110,171,199`, `PathJobs.scala:84,102-103,362-381`). `docs/spark-jobs.md:181` already discloses "The checkpoint directory is NOT deleted by the run."
- **Impact:** on EMR with S3 as the output root, every run leaves a full copy of every iteration's state. That is unbounded storage cost with no lifecycle rule. I am confirming and grading a disclosed item, not reporting a new one.
- **Owner:** infra-engineer for an S3 lifecycle rule in Terraform. Optionally spark-engineer for a cleanup step.

**B8, LOW (items 12 and 1, retries): embedding retries have no backoff, and a thrown exception is never retried.**
- **Evidence:**
  - A search for `sleep`, backoff and throttling in `modules/storage/.../embedding` finds only comments, so the driver's retry rounds run back to back.
  - A thrown exception is always non-retryable: `EmbeddingBatchProcessor.scala:146-151` and `EmbeddingRunner.scala:152-157` both use `retryable = false`.
- **Failing input:**
  - A real embedder that returns throttle errors uses all 3 attempts (`Embedding.scala:517`) at once and ends in RETRIES_EXHAUSTED.
  - An SDK adapter that throws on a socket timeout is dead-lettered on its first attempt.
- **Impact:** pre-cloud only. It causes wasted paid calls and dead letters that should not happen.
- **Owners:** storage-engineer and rag-engineer.

**B9, LOW (item 1, diagnostics): `EmbeddingRunner` loses the reason when a skip result fails to build.**
- **Evidence:** `EmbeddingRunner.scala:91-93`, `EmbeddingResult.create(...).foreach(results += _)`, silently drops a `Left`.
- **Failing input:** an item decided as `SkipUnchanged` whose result fails validation.
- **Impact:** the item is not lost silently. `reconcile` (`Embedding.scala:1055-1058`) fails the whole batch with "work item X has no outcome", but the real validation reason is gone. The storage processor handles the same case properly (`EmbeddingBatchProcessor.scala:130-131`).
- **Owner:** rag-engineer.

**B10, LOW (item 7): the registry's object key is not one-to-one with the vector key.**
- **Evidence:** `EmbeddingIdentityRegistry.scala:94` builds the key with `vectorKey.replace(':', '-')`, which maps both `a:b` and `a-b` to the same object.
- **Impact:** it fails safe. `EmbeddingIdentity.decide` compares `vectorKey` and returns Conflict (`Embedding.scala:326`), so the effect is a false KEY_CONFLICT dead letter. I did not check whether the vector-key alphabet can actually produce both forms, so this is an inference.
- **Owner:** storage-engineer.

**Known items in my scope:**
- **D3 confirmed as LOW.** Every adapter passes its configured name straight into `AwsFailures.guard(resource, ...)` and `StorageError` (for example `S3VectorsStore.scala:211`, `DynamoServingTable.scala:102`).
- **The crash window is confirmed as already recorded** (`docs/embeddings.md:212`, item 5): `EmbeddingBatchProcessor.scala:182-217` upserts the vector before `registry.record`.

## VERIFIED-NO-FINDING (by reading)

- **Coauthor graph:** the remap is by `(workId, position)`. Self-pairs are dropped and counted, pairs are put in canonical order with `least`/`greatest`, occurrences are collapsed per work, and `joint` counts distinct works (`CoauthorGraphBuilder.scala:110-175`).
- **Connected components:** min-label propagation with a convergence flag and lineage cut each round. The edge count per component counts each edge once (`GraphAnalytics.scala:70-121, 240-246`).
- **k-core:** the h-index expression is correct, because `s` is sorted descending, so the filtered indexes form a prefix. Estimates never increase (`GraphAnalytics.scala:186-197`).
- **Label propagation:** no random numbers, tie goes to the smallest label, there is a self-vote, and the damping cap is reported (`Communities.scala:145-192`).
- **BFS:** the parent is the minimum parent, the search terminates, and a key stops once its target is reached. Trace-back is bounded by `pathMaxHops`. `DIFFERENT_COMPONENTS` is claimed only when the components converged (`PathJobs.scala:69-118, 453-457`).
- **Temporal overlap:** the formula is a Jaccard index over component sizes (`Temporal.scala:183-190`).
- **Spark outputs:** written with `errorifexists`, and `writeText` refuses to overwrite (`OutputWriter.scala:160`, `AnalyticsRun.scala:834`). Every driver `collect` is bounded (`limit(20)`, a per-window count, or `boundedLabels`).
- **Export reading:** only the parts listed in the manifest are read, and their counts are checked (`ExportReader.scala:111-121, 165-187`).
- **Chunking:** it terminates, because a cut is always at least `start + maxChars/2 - 1`. Oversize input is refused, not truncated (`Chunking.scala:63-98`).
- **Vectors:** `S3VectorsStore` never overwrites a differing vector (`writeAbsent`), refuses a vector without an embedding, and enforces the batch cap.
- **Retry:** it repeats only `retryable` errors (`StorageSupport.scala:82-93`). The adapters have no delete, truncate or drop operations.
- **Neptune loads:** nodes are loaded before edges. Edges match their endpoints and never create them. Statements bind their parameters, and labels are checked against `knownLabel` (`NeptuneGraphStore.scala:165-174`).
- **Load counts:** `LoadAccumulator` keeps the true refused count separate from the rejection sample.
- **`docs/embeddings.md` matches the code on:** the default of 3 attempts (`Embedding.scala:517`), the key form `embedding-text/<index>/<hex>.txt` (`WorkBuilder.scala:74-78`), the local-hash label and dimension, and that a model change goes to a new bucket and leaves the old vector.

## NOT VERIFIABLE BY READING

- Whether any of this behaves the same on real S3, S3 Vectors, DynamoDB or Neptune. Nothing has run in the cloud.
- Whether Neptune openCypher plans the label-less `MATCH (from {nodeId:..})` in `NeptuneStatements.scala:95-96` efficiently, and what that costs.
- Whether the default S3 checkpoint path works with the EMR committer (UNVERIFIED, `docs/spark-jobs.md:187`).
- The service limits: the batch of 500, the 1536-character metadata limit (`S3ObjectStore.scala:369`), and bucket-name length (R8).
- That the existing tests pass. I ran none, and no output was pasted to me.
- Whether `LocalObjectStore` reproduces B4's race. I did not read it in full.

## VERDICT: REQUEST_CHANGES

There are no CRITICAL or MAJOR findings. B1 (index provenance) and B2 (serving rows written by a refused load) are MEDIUM, and both affect correctness or provenance. Under decision 7 of the Phase 11 prompt, that puts them in the fix set. B3 to B10 are LOW, and decision 7 records them as limits rather than fixes.

MANUAL ACTION REQUIRED: none from me. The human decides whether the MEDIUM findings get fixed (decision 7).
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none

NEXT GATE: Phase 11 step c. The orchestrator groups findings by owner (storage-engineer: B1-B4, B6, B8, B10; rag-engineer: B5, B8, B9; infra-engineer: B7). In step d, storage-engineer fixes B1 and B2 and runs only `sbt storage/test`. test-engineer writes the tests that prove them: a two-model `describeIndex` test, and a DynamoDB load whose row count differs from the manifest. Then a fresh code-reviewer pass (step f) reviews the diff.
