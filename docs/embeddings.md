# Embedding generation and vector index population reference (stages S08 and S09, Phase 8)

Status: DRAFT for the Phase 8 human gate. Written 2026-11-10 on branch `main`, base commit `b257fda`. The Phase 8 work is UNCOMMITTED (`modules/rag/`, `modules/storage/.../embedding/`, the core embedding files and the new `tests/` files are untracked or modified in the working tree), so this file describes the working tree, not a commit. Re-date it when Phase 8 is committed.

Author: documentation-engineer (S19, step f). The author did NOT run `sbt`, any test, or any load. Every figure is quoted from a log under `target/phase8-logs/` or from `docs/agent-runs/phase-08/STATE.md` (the evidence ledger), and is cited. Behavioural statements were additionally checked by reading the Scala source named in each section. Source reading is not execution.

**File placement.** This is a new file, not a section of [storage.md](storage.md). Reason: the repo keeps one reference file per stage family (`hadoop-jobs.md`, `entity-resolution.md`, `spark-jobs.md`, `storage.md`), and this topic spans rag and storage. There is no docs index and no `README.md` in the repository, so no index link was added.

| Mark | Meaning |
|---|---|
| LOG | quoted from a file in `target/phase8-logs/` (the file and line are given) |
| STATE | quoted from [STATE.md](agent-runs/phase-08/STATE.md), the orchestrator's ledger. The row is named |
| SRC | read from the Scala source by the author (path given). Not executed by the author |
| UNVERIFIED | not read and not observed by the author, or never checked against a real service |

Related: [Storage](storage.md) (ports, vector index names, metadata translation), [Spark jobs](spark-jobs.md) (producer of the summaries embedded here), [agent system rules](agents.md).

## 0. Read this first

1. **No model, no cloud service and no AWS SDK call was used.** The embedder is a local deterministic test embedder (human decision 1, STATE). Cloud ingestion is out of Phase 8 scope (decision 2, STATE).
2. **The embeddings are not semantic.** `LocalHashEmbedder` is a signed feature-hashing bag of words (SRC `modules/rag/src/main/scala/scholarchain/rag/embedding/LocalHashEmbedder.scala`). The smoke tests validate plumbing, not retrieval quality (STATE row c).
3. **Every number in section 8 is local, in-memory, single thread, with a trivial or hash embedder.** No cloud throughput, latency or cost is implied. The log says so itself (LOG `check2.log` line 1680).
4. **No embedding result is validated identity truth.** The summaries are produced under `er-researcher-v1`, which is untuned and unvalidated (section 11).
5. Section 12 lists what is NOT done.

## 1. What was built, per module

All files are SRC unless marked.

### 1.1 core (domain-engineer)

- `modules/core/src/main/scala/scholarchain/core/model/Embedding.scala`: `EmbeddingModelVersion`, `EmbeddingWorkItem`, `EmbeddingResult`, `EmbeddingDeadLetter`, `EmbeddingBatchManifest`, `EmbeddingBatchOutcome`, `EmbeddingIdentity` (the key rule), `EmbeddingRetry`, `EmbeddingContent` (text checks), `EmbeddingLedgerCounters`, `SemanticContext`.
- `modules/core/src/main/scala/scholarchain/core/ports/EmbeddingPorts.scala`: `EmbeddingPort` (turns text into vectors under one model version) and `EmbeddingQueuePort`, plus `EmbeddingError`.
- Seven golden files under `modules/core/src/test/resources/golden/v1/` and `EmbeddingContractSpec.scala` (file names from the working-tree listing; STATE row a).
- `RunLedger` is unchanged. Retries and failures are recorded as counters (SRC `Embedding.scala` header comment; decision 18, STATE).

### 1.2 rag (rag-engineer), package `scholarchain.rag.embedding`

| File | Contents |
|---|---|
| `Rendering.scala` | `EmbeddableText`; `SummaryRenderer`, template version `rag-render-v1`. Renders Spark semantic summaries to text, a pure function of the summary `facts`. A fact the template needs but the summary lacks is an error |
| `Chunking.scala` | `TextChunker`: bounded, deterministic chunks of longer text; an over-long input is refused as OVERSIZE_TEXT, never truncated silently |
| `LocalHashEmbedder.scala` | model id `local-hash`, algorithm version `v1`, default dimension 1024, so the label is `local-hash.v1-d1024`; cosine; provider kind `LocalDeterministic` |
| `WorkBuilder.scala` | `prepare` (texts to work items, duplicates, dead letters), `batches` (at most 1000 items per batch), `metadata` (filterable metadata). Transformation id `rag.embed-summaries`, version `rag-embed-v1` |
| `EmbeddingRunner.scala` | embeds one batch with an `EmbeddingPort`; every item gets one result, retry or dead letter; output goes through `EmbeddingPort.checkOutput` |
| `ContextProducer.scala` | builds the compact `SemanticContext`; a hit without provenance, without source record ids, or whose text does not hash to its pointer fails the whole context |

rag reaches the queue and stores only through core ports. STATE row c records an orchestrator grep that found no storage or spark import in rag.

### 1.3 storage (storage-engineer), package `scholarchain.storage.embedding`

| File | Contents |
|---|---|
| `ManifestEmbeddingQueue.scala` | local in-memory `EmbeddingQueuePort`; manifest-driven (section 7) |
| `EmbeddingTextStore.scala` | writes each text at its content-addressed pointer |
| `EmbeddingIdentityRegistry.scala` | remembers which text hash each vector key was embedded from, and under which model, because `VectorStorePort` has no read by key. A vector is registered after it is written |
| `ModelVectorTargets.scala` | one vector store (logical vector bucket) per model label (section 5) |
| `EmbeddingBatchProcessor.scala` | one leased batch to its outcome: read text, decide with the key rule, embed through the injected `EmbeddingPort`, write, register. Reconciles the outcome with the batch |
| `EmbeddingRunLedger.scala` | run status and counters in the unchanged `RunLedger` (section 6) |
| `EmbeddingIngestionDriver.scala` | submits batches, processes rounds, retries, reports (`IngestionReport` carries `status` and `unembedded`) |

STATE row d records an orchestrator check that storage imports no rag or spark code (only a bucket-name string matched).

## 2. Metadata schema of an embedded vector

SRC `WorkBuilder.metadata`, `Embedding.scala`, `EmbeddingResult.toVectorRecord`.

- **Vector key**: the `summaryId` of the text. `prf:` for researcher and community documents, `chk:` for the others. In rag the key derives from the hash of the text, so one key cannot refer to two texts (`Rendering.scala` comment). A changed template or fact therefore gives a new key (see section 12, finding 8).
- **Text pointer**: `ObjectPointer(textBucket, objectKey, textHash)` with object key `embedding-text/<indexName>/<hex of text hash>.txt`. Content-addressed: the same text is always at the same key. The text itself is not in the vector record.
- **Content hash**: `sha256:` hash of the exact text; equals the pointer's content hash (validated).
- **Model label**: `<modelId>.<modelVersion>`, stored in `VectorRecord.embeddingModelId`.
- **Provenance**: on the work item, result, dead letter, batch and vector record. It is the source summary's dataset sources, this embedding run id and transformation `rag.embed-summaries` / `rag-embed-v1`.
- **Filterable metadata** (`VectorMetadata`): `documentType`, `subjectId`, per-type ids (`researcherId`/`coResearcherId` and `pathLength` for paths, `communityId`, `workId`), `source`, window years (a paper uses its publication year, taken from the `year` fact and never guessed), `identityPolicyVersion`, `graphPolicyVersion`, `runId`, and `attributes`.
- **`attributes`**: `templateVersion` (for example `rag-render-v1`) and `origin` (`summary:<summaryId>` or `chunk:<ordinal>`). Counts in the text are NOT metadata.
- The `kind` filter and its translation to document type are described in [storage.md section 6.1](storage.md). Not repeated here.

## 3. Model versioning

SRC `Embedding.scala`, `EmbeddingModelVersion`.

- The label is `<modelId>.<modelVersion>`. `modelId` is letters, digits and `-` only (no `.`), at most 32 characters, so the label splits at its first `.`. The label is at most 64 characters.
- The **dimension is part of the model record**, not of the index. An index is compatible with a model only when dimension and metric agree (`compatibleWith`).
- The local embedder encodes the dimension in the version: `local-hash.v1-d1024`. Any change to the algorithm must change `AlgorithmVersion`.
- The Phase 7 vector manifest declares dimension 1024 (STATE row 0.3: "dimension 1024, embeddingModelId null").

## 4. The key rule: `EmbeddingIdentity.decide`

SRC `Embedding.scala` lines 308 to 330. Identity is (vector key, content hash, model label). Given the identity already stored under the key:

| Stored identity | Decision | Action |
|---|---|---|
| none | `Insert` | embed and write |
| same key, same text hash, same model label | `SkipUnchanged` | nothing embedded or written |
| same key, same text hash, different model label | `ReEmbed` | recompute the vector into the new model's store (section 5) |
| same key, different text hash (or a stored identity for another key) | `Conflict` | refuse, dead-letter as KEY_CONFLICT, never overwrite |

`EmbeddingIdentityRegistry` extends the rule across models: a different text hash under a key that any model label holds is refused as a conflict (SRC `EmbeddingIdentityRegistry.scala` comment).

## 5. Decision 18: re-embedding goes to a model-versioned vector bucket

Human decision 18 (STATE): re-embedding writes to a new model-versioned namespace; no core `VectorStorePort` change. The vector port refuses to replace a vector whose embedding differs.

As built (SRC `ModelVectorTargets.scala`):

- The baseline model label uses the configured base bucket unchanged. Any other label uses `<baseBucket>-<slug(label)>`.
- The index names are a closed core enum (`VectorIndexName`), so the model version cannot go into the index name without a core change. It goes into the logical vector bucket name.
- `slug` is lower case with only `[a-z0-9._-]`. It is injective over the core label alphabet: a label with upper-case letters gets the suffix `-u<hex>` (the hex of the bit mask of its upper-case positions), so `V2` and `v2` differ. A lower-case label that already ends like such a suffix gets `-u0`. This repaired defect D1 (STATE rows e and "D1 fix"; LOG `storage-d1.log`, 216 succeeded, 0 failed).
- `ensureIndexes` creates all five indexes for a model with that model's dimension and metric. An index that stays empty is created and reports 0.

**Unresolved for the cloud (STATE rows d and g).** A real vector bucket per model version is infrastructure work (infra-engineer, Terraform), or a versioned index name is a core change (domain-engineer). There is no "current model" pointer, so a reader cannot tell which bucket holds the current vectors (reviewer finding 7). The local fakes need neither.

## 6. Retries, dead letters and the ledger

SRC `Embedding.scala`, `EmbeddingRunLedger.scala`.

- **Retry**: `EmbeddingRetry.decide`, default 3 attempts. A non-retryable failure is dead-lettered at once as NON_RETRYABLE_FAILURE. A retryable one is retried, then dead-lettered as RETRIES_EXHAUSTED. RETRIES_EXHAUSTED is not permanent: a later run may resubmit the item.
- **Dead-letter reasons**: MALFORMED_CONTENT, EMPTY_TEXT, OVERSIZE_TEXT, CONTENT_HASH_MISMATCH, UNKNOWN_INDEX, KEY_CONFLICT, DIMENSION_MISMATCH, NON_FINITE_EMBEDDING, RETRIES_EXHAUSTED, NON_RETRYABLE_FAILURE.
- **`attempts` (decision 19, D3)**: the total number of failed embedder calls, including the one that dead-lettered the item: 3 after three failed calls, 1 for a final failure on the first call, 0 for a refusal before any embedder call. The caller passes `item.attempt + 1` (`EmbeddingDeadLetter.forItem` takes `attempts` as a required argument).
- **Dead-letter detail** is sanitized and cut to 500 characters. It holds no endpoint, ARN or access material.
- **Ledger status rule** (`EmbeddingRunLedger.statusOf`): FAILED when any dead letter has a reason that is not an input refusal (input refusals: MALFORMED_CONTENT, EMPTY_TEXT, OVERSIZE_TEXT, CONTENT_HASH_MISMATCH, UNKNOWN_INDEX, KEY_CONFLICT), or when a submitted item is still unembedded. Otherwise SUCCEEDED.
- **Immutable SUCCEEDED rows**: a later write for a run id whose row is SUCCEEDED is UNCHANGED. A FAILED row is replaced at revision+1 by a later attempt, except that an identical rerun, or a FAILED rerun that did no work, leaves it unchanged.
- **Counters**: ITEMS_SUBMITTED counts each distinct work item once across all rounds. ITEMS_EMBEDDED, ITEMS_SKIPPED_UNCHANGED, ITEMS_RETRIED, ITEMS_DEAD_LETTERED add up over rounds.
- **Known comment defect**: the `EmbeddingRunLedger.scala:34` comment says the row "is written once (revision 1)", but a FAILED row is superseded at revision+1. The code is right and the comment is wrong. Scheduled (section 12).

## 7. The queue

SRC `ManifestEmbeddingQueue.scala`.

- Manifest-driven (human decision 4), local, in-memory, behind `EmbeddingQueuePort`. The batch is its `EmbeddingBatchManifest`. An SQS adapter is a later item (STATE decision 4).
- Submit is idempotent on the batch id. A work item id does not cover `attempt`, so a retry batch has the same batch id as the batch it failed in. The queue therefore keys a round by batch id plus a digest of the items' attempt counts.
- **Exhausted-epoch round key**: once a round of a batch id was acknowledged with a RETRIES_EXHAUSTED dead letter, the round key gets a `#<epoch>` suffix, so the same logical batch can be resubmitted as a fresh round and the exhausted items are not lost (defect D2, decision 19).
- Only one un-acknowledged round of a batch id may exist. A second is a `ConditionFailed` error.
- Nothing is deleted or purged. `releaseLease` returns a leased batch to pending. State ends with the process. The queue and the identity registry are not durable (STATE row d).

## 8. Observed counts (LOCAL, in-memory, trivial embedder)

Every row below is a local run against in-memory fakes. None touched AWS.

### 8.1 Real Spark export, cross-module check (test-engineer)

Source: `tests/contracts/RealExportEmbeddingContractSpec.scala`; LOG `target/phase8-logs/check2.log` (the full `sbt check` that passed). Embedder: `local-hash.v1-d1024`. Input: the export of run `run-8d1e2f3a-0301-4000-8000-000000000301` (STATE row 0.3).

LOG, quoted:

```
1062 rows (manifest promises 1062); COLLABORATION_PATH=36, COMMUNITY=886, RESEARCHER_PROFILE=120, WORK=20
sources received=1062 duplicatesCollapsed=0
text objects inserted=1062 unchanged=0 refusedBeforeEmbedding=0
batches submitted=6 resubmittedUnchanged=0 rounds=6
ledger counters ITEMS_DEAD_LETTERED=0 ITEMS_EMBEDDED=1062 ITEMS_RETRIED=0 ITEMS_SKIPPED_UNCHANGED=0 ITEMS_SUBMITTED=1062
vectors held by index (store) collaboration-community-v1=886 collaboration-path-v1=36 paper-abstract-v1=20 researcher-profile-v1=120 topic-institution-summary-v1=0
object counts indexSpecObjects=5 textObjects=1062 textObjectsWrittenThisRun=1062
```

(`cross-module-2.log` lines 514 to 528 carry the same figures. The `elapsed` line differs per run: 498 ms in `cross-module-2.log`, about 2,100 items/s.) Rendered text length min/max 177/618 characters (`cross-module-2.log`).

**Rerun skipped all.** The spec asserts that a second run in the same stores has `ITEMS_EMBEDDED` 0 and `ITEMS_SKIPPED_UNCHANGED` equal to the number of summaries (SRC `RealExportEmbeddingContractSpec.scala` lines 174 to 178). The assertion passed in the run (468 tests, 0 failed, `check2.log` line 2624). The rerun's printed counters are not in the real-export log block; the printed rerun block belongs to the synthetic run below.

### 8.2 Synthetic bounded run (storage-engineer)

Source: `modules/storage/src/test/scala/scholarchain/storage/embedding/LocalBoundedIngestionSpec.scala`. Its test embedder labels itself `test-embed.v1-d1024` in the log, not `local-hash`. The corpus is SYNTHETIC: 1,078 sources, including 10 collapsed duplicates and 6 refused rows.

LOG `target/phase8-logs/check2.log` lines 1657 to 1680, run 1:

```
run run-6a9d73af-8f8c-4ebd-9a51-c27ebfa19a83 model test-embed.v1-d1024 status=SUCCEEDED unembedded=0
sources received=1078 duplicatesCollapsed=10
text objects inserted=1062 unchanged=0 refusedBeforeEmbedding=6
ledger counters ITEMS_DEAD_LETTERED=6 ITEMS_EMBEDDED=1062 ITEMS_RETRIED=0 ITEMS_SKIPPED_UNCHANGED=0 ITEMS_SUBMITTED=1062
dead letters by reason KEY_CONFLICT=2 MALFORMED_CONTENT=4
elapsed=495ms throughput=2145.5 items/s (local fakes only)
```

Rerun with a new run id: `ITEMS_EMBEDDED=0`, `ITEMS_SKIPPED_UNCHANGED=1062`, `ITEMS_DEAD_LETTERED=6`, `textObjectsWrittenThisRun=0`, `elapsed=147ms throughput=7224.5 items/s`. Final line: `object counts: text objects=1062 index-spec objects=5 vectors=1062 ledger rows=2 (DynamoDB)`.

**Throughput figure 2,878 items/s.** This is from the earlier, pre-repair run in `target/phase8-logs/storage-embedding.log` line 256 (369 ms, STATE row d). The final passing check (`check2.log`) shows 2,145.5 items/s for the same synthetic shape. Both are one in-memory single-thread timing on one laptop. They are not comparable across runs, and are not a performance claim. The log line itself says "(local fakes only)".

## 9. Cost model inputs only

Object counts of one bounded local ingestion of the 1,062-unit corpus (LOG, sections 8.1 and 8.2):

| Input | Count |
|---|---|
| text objects | 1,062 |
| vector index specs | 5 (one is empty by decision 5(b)) |
| vectors | 1,062 |
| ledger rows | 2 in the synthetic run (one per run id); the real-export log block does not print a ledger-row count |

This file states no price, no request count, no storage size and no cloud figure. Those are UNVERIFIED and would need the limits of section 10 first. A cost estimate needs the human's approval (`agents.md` section 7).

## 10. Limits status

- **S3 Vectors service limits and the filter wire form are UNVERIFIED.** Human decision 6 (STATE): the human confirms them from current AWS docs before any cloud write.
- **The core caps are contract caps, not service limits** (STATE row a, open item 3): 500 vectors per upsert (`VectorRecord.MaxBatchRecords`, SRC `Vectors.scala:433`), 1,000 items per embedding batch (`EmbeddingBatchManifest.MaxItems`), 32,000 characters per text (`EmbeddingContent.MaxTextChars`), dimension at most 16,384 (`EmbeddingModelVersion.MaxDimension`), 256 texts per embedder call (`EmbeddingPort.MaxTextsPerCall`), 64 characters per model label. Do not copy these into an infrastructure design as if AWS stated them.
- **R8 (reviewer, INFO)**: the bucket name `<baseBucket>-<slug(label)>` can become long, and its length and trailing characters were not checked against S3 Vectors bucket-name rules, including the 63-character limit as a concern. UNVERIFIED. Scheduled.
- **Decision 18 cloud realisation** is unresolved (section 5).

## 11. Carried conditions

1. `er-researcher-v1` is untuned and unvalidated. The researcher, community and path texts end with a statement that the identity policy is unvalidated, naming the policy version (SRC `Rendering.scala`).
2. Provenance is snapshot-level: `j09-export:<run>`. A vector leads back to the Spark export run and the summary, not to individual source records beyond `sourceRecordIds` on the summary (reviewer finding 9: upstream Spark run only via `origin`).
3. The smoke tests validate plumbing, not semantic quality (STATE row c).
4. No embedding result is validated identity truth. A context is similarity-ranked text. Exact counts, paths, components and bridge metrics come from the graph and metric stores (SRC `Embedding.scala`, `SemanticContext` comment).
5. Counts in the real-export check are agent and test reported for the export content. The orchestrator read the manifest (dimension 1024, `filterableMetadata=["kind"]`, STATE row 0.3).

## 12. Scheduled items (not Phase 8 done)

From STATE. Each is open; none is closed by this file.

1. Cloud ingestion of 10,000+ vectors, after Phases 12 and 14 (decision 2).
2. Instructor approval of the about 1,062-unit corpus is still NOT recorded (decision 3).
3. Reviewer findings 5 to 8: (5) the crash window, vector written before registered, is safe only for deterministic embedders; (6) `lookupAny` depends on caller-supplied model labels; (7) no current-model pointer for decision 18 in the cloud; (8) stale vectors after a template change, because the key derives from the text hash and storage has no delete.
4. Re-review items R3 (retries lost if a retry submit fails after acknowledge), R5 (`attempts` wording for pre-call refusals of an already-retried item), R6 (earlier rounds' keys change after an exhausted round; extra work, no double embedding), R8 (bucket-name rules, section 10).
5. The `EmbeddingRunLedger.scala:34` comment fix (section 6).
6. Follow-up constitutional diff: guard gaps F1 to F4 and `>&word`, and review-07 docs findings 1 to 4 (STATE, "Scheduled follow-up").
7. `topic-institution-summary-v1` is empty by decision 5(b): the gap is recorded, not a defect. Real export rows have no topic row (SRC `RealExportEmbeddingContractSpec.scala` line 114).
8. S3 Vectors limits and filter wire form: the human confirms before any cloud write (decision 6).
9. Optional reviewer LOW items: `getSimpleName` vs `getName` in a catch block, and `invalidRequest` as a mild misclassification (STATE, short re-review row).

Process notes for the human (STATE, not judged here): two rule 16.4 episodes (a storage `sed -i` blocked by S1 then redone with the Edit tool; python string edits in the storage repair) and the backup-copy command blocked by D8.

## 13. Commands to reproduce

These commands appear in `docs/agents.md`, `CLAUDE.md`, STATE or the logs. **None was replayed by the author**: running sbt was out of scope for this step, and a new run would make the test marker stale. They are marked UNVERIFIED by the author. The orchestrator's observed results are in the logs named.

| Command | Observed result (LOG, by the orchestrator, not the author) |
|---|---|
| `sbt rag/test` | `rag-r7.log`: 95 succeeded, 0 failed, EXIT=0 |
| `sbt storage/test` | `storage-r1.log` and `format-storage.log`: 232 succeeded, 0 failed, 4 canceled (AWS), EXIT=0 |
| `sbt crossModuleTests/test` | `cross-module-2.log`: 468 succeeded, 0 failed, EXIT=0 |
| `sbt check` | `check2.log` line 2680: EXIT=0 (eight `Tests:` summaries, all 0 failed: 1045, 150, 104, 67, 232, 95, 468, 43). The project-to-count mapping is inferred, the log does not label projects (STATE row "full sbt check #2") |

An earlier `sbt check` (#1) failed at `scalafmtCheck` on four files and ran no tests (STATE). The second passed. Any source edit after 21:52 makes the marker stale again. The author edited no source.

Rules for running them: one sbt JVM at a time, with a launch script and a log under `target/phase<N>-logs/` (`docs/agents.md` section 16, rules 2 and 3).

## 14. Link check

Relative links in this file were checked with `ls` after writing. The result is in the author's report, not repeated here as a standing claim.
