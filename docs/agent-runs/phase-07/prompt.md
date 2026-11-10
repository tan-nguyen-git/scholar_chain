# Phase 7 work order

Phase: 7 (stage S07, storage adapters and loading)
Work order file: this file
Orchestrator session start (date): 2026-11-08
Spec work order: `../scholar_chain_spec.md` lines 1350-1434. Related spec text: "S3 Vectors design" lines 2295-2328, "Optional OpenSearch tier" lines 2328-2350, "Required technology stack" lines 407-435, "Required test inventory" lines 3088-3111.

## 1. The human's message, verbatim

```text
read ../scholar_chain_spec.md read ./docs/agent-runs/ and do task 7 flow the instruction of task
```

The human asked the orchestrator to read the specification and the phase records and to execute Phase 7 following the specification's own work order. The orchestrator recovered state, presented the Phase 7 briefing and the decisions below, and the human answered them before any implementation began.

## 2. State recovered before any change (observed by the orchestrator)

- `git log --oneline -5`: `ebf885d` phase-06: record commit hash; `106dfe4` phase-06: temporal coauthorship graph and Spark analytics; `ac129cb` phase-05: record commit hash; `8a92caa` phase-05 implementation; `8ba50e6` phase 4 human decision fix. Branch `main`.
- `git status --porcelain`: ` M docs/agent-runs/phase-06/commit.md` only. That is the human's own edit (one line removed). The orchestrator does not modify it.
- `modules/storage/` is empty. The sbt project `storage` exists in `build.sbt`, depends on `core`, and declares only `slf4j-api`.
- `modules/core` already holds the Phase 7 contracts Spark writes: `Loading.scala` with `OutputTable` (22 tables), `OutputTableRef`, the `SparkOutput` path layout, `LoadTarget`, `TableFormat` (PARQUET, JSONL), and `NeptuneLoadManifest`, `DynamoDbLoadManifest`, `S3VectorsLoadManifest`, `S3LoadManifest`, each with a validator and a golden file.
- `modules/core` has **no storage ports**. The only traits in core are `WireEnum` and `Validator`.
- `modules/core` has **no records** for the DynamoDB tables the spec names: `RunLedger`, `EntityLinkCache`, `QuerySession`, `ArtifactRegistry`. `EvidenceBundle` exists as a record (`Runtime.scala`) but no table design exists for it.
- Phase 6 run `run-6a1b2c3d-0021-...-0021` output is on disk under the git-ignored `target/phase6-spark/dblp-1000-s9-eventlog/analytics/v1/`, with all four load manifests. Every table reference is `PARQUET`, `partitionColumns` empty, `partitionCount` 1. The Neptune manifest lists 25 table references (NODES 2614 rows, AUTHORED EDGES 2402 rows, plus one windowed EDGES entry per window), 23 window ids (yearly-1997..yearly-2018 plus range-2015-2018), `graphPolicyVersion = graph-v1-er-researcher-v1`, `loadFormat = OPENCYPHER_CSV`, provenance `transformationId = spark.load-manifest`, source record id `j09-export:run-...-0002`.
- Phase 6 recorded placeholders for Phase 7 (`docs/spark-jobs.md` sections 8.5 and 9): logical names `scholarchain-graph`, `scholarchain-analytics`, `scholarchain-summaries`, `scholarchain-curated`, key prefix `analytics/v1/`, embedding dimension 1024, cosine metric, `OPENCYPHER_CSV`, and **no DynamoDB key design**. No loader has consumed any Phase 6 output.
- Maven Central probe by the orchestrator on 2026-11-08 (HTTP 200 for each `maven-metadata.xml`): `software.amazon.awssdk` artifacts `s3`, `dynamodb`, `dynamodb-enhanced`, `neptunedata`, `neptune`, `bom`, `url-connection-client`, `apache-client` all exist, latest version `2.57.11`; `s3vectors` exists, latest `2.57.11`, metadata `lastUpdated 20261106223421`. S3 Vectors therefore has a real SDK artifact; no hand-rolled HTTP client is needed. Exact pins are dependency-updater's decision with its own evidence.
- Baseline `sbt -batch check`: started by the orchestrator before any change. Result recorded in `command-output.md`.

### Carried conditions that constrain every Phase 7 number

- Identity policy `er-researcher-v1` is untuned and **unvalidated**: no human gold labels exist (carried from Phase 5). Every loaded researcher, edge and metric is conditional on that policy version. Nothing loaded may be presented as validated identity truth.
- Phase 5 decision F-C (equal suffix-less DBLP labels accepted at confidence 1.0) is still open: "keep and measure with labels". Over-merge risk carries into anything Phase 7 loads.
- Aggregate tables carry snapshot-level provenance `j09-export:<hadoop run id>`, not record-level source ids (Phase 6 human decision 2). `j09-export:<run>` is **not** a resolvable source record. A loader must not present it as one.
- No output row carries the entity-resolution run id. The run manifest is the only link. A loader that holds only a row must fetch the manifest.
- Phase 6 runs 0003-0009 carry stale `COAUTHORED_WITH` edge ids and must not be loaded.
- The approved-script and approved-environment registry in `docs/agents.md` section 8 is **EMPTY**. Every cloud run, registered-script run and multi-stage run is `BLOCKED-ON OWNER: infra-engineer` and the human.
- Clusterer same-ORCID collision: the Spark run fails loudly rather than producing an inconsistent identity (Phase 6 decision 6, carried into Phase 7 as a limitation).
- `datasets/samples/orcid/*.json` are git-ignored and must never be staged. A fresh clone fails `sbt check` until the rights decision is made.
- Known tooling defects: `format-scala.sh` path defect (writes "Formatting NOT confirmed" and leaves empty junk directories); `guard-dangerous.sh` D8/D9 text-match false positives; the guard fails closed on `cd` prefixes and redirects to `$VARIABLE` paths. Use literal paths and the Write/Edit tools. All constitutional items belong to factory-engineer and are out of scope here.

## 3. Scope: what Phase 7 must deliver (spec lines 1350-1434)

Owner of the adapters and loaders: storage-engineer (`modules/storage/**`). Ports are defined in `modules/core` by domain-engineer; storage-engineer implements them and defines none (`.claude/agents/storage-engineer.md`, law 1). `rag` and `services` reach storage only through core ports (CLAUDE.md).

Required adapters:

1. **Ordinary S3**: raw, curated, graph, semantic-context, reports and logs prefixes; versioned object keys and run manifests; content hashes and source references.
2. **Neptune**: bulk-loader manifests for Researcher, Work, Venue, Institution, Topic and selected context nodes; AUTHORED, COAUTHORED_WITH, PUBLISHED_IN, AFFILIATED_WITH, HAS_TOPIC, RESOLVES_TO, DERIVED_FROM, SUPPORTED_BY as the implemented graph model requires; coauthor-edge properties `jointPublicationCount`, `firstCollaborationYear`, `lastCollaborationYear`, the selected time window and an evidence pointer; researcher collaboration metrics for bounded runtime lookup where appropriate; idempotent identifiers and parameterized openCypher queries; read-only graph credentials for runtime services.
3. **DynamoDB**: `RunLedger`, `EntityLinkCache`, `QuerySession`, `EvidenceBundle`, `ArtifactRegistry`, and an optional `ResearcherMetricCache` only when the access pattern justifies it; explicit partition and sort keys; conditional writes for idempotency; TTL only where data is genuinely disposable.
4. **S3 Vectors**: vector-bucket and index abstractions for create and query; embeddings with stable vector keys and compact filterable metadata; long text and generated profiles in ordinary S3 with only references in vector metadata; metadata filters for researcher, year window, source, topic, institution, community and document type where service limits permit; batched writes, retries on transient failures, rejected vectors recorded.
5. **Optional OpenSearch**: see decision 6 below.

Required vector indexes (names, abstractions and metadata only; population is S09): `researcher-profile-v1`, `collaboration-community-v1`, `paper-abstract-v1`, `collaboration-path-v1`, `topic-institution-summary-v1`.

Required tests: serialization and deserialization; idempotent reload; missing and malformed metadata; duplicate vector keys; Neptune coauthor-edge endpoint and evidence validation; DynamoDB conditional-write behaviour; local fakes where possible; bounded AWS integration tests behind an explicit profile.

Report: schemas, keys, indexes, metadata fields, batch sizes, retry policy, idempotency strategy, service limits captured from current documentation, and cleanup procedures.

### Gate (spec)

- Long text is not stuffed into vector metadata.
- Neptune graph identifiers match Spark output identifiers.
- COAUTHORED_WITH edges can be traced to supporting work evidence.
- DynamoDB keys support the stated access patterns.
- Loaders are idempotent.
- AWS integration tests are bounded and separately enabled.
- The reviewer approves schema and failure-handling behaviour.
- `sbt check` passes (repository definition of done, CLAUDE.md).

## 4. Human decisions, answered 2026-11-08 before implementation

1. **AWS SDK scope.** Real AWS SDK v2, low-level. dependency-updater pins `software.amazon.awssdk` `s3`, `dynamodb`, `neptunedata`, `s3vectors` (2.57.x, exact, via the BOM); build-engineer adds them Compile-scope to `storage`. Hand-written `AttributeValue` maps and explicit conditional writes; **no** `dynamodb-enhanced` bean mapper. No AWS is contacted during `sbt check`.
2. **Parquet reading.** `org.apache.parquet:parquet-hadoop` is pinned by dependency-updater and added to `storage` (hadoop-client is already in the ledger). storage gets a format-agnostic row-source port with a Parquet reader, so the loaders consume real Phase 6 output. storage must not depend on `sparkAnalytics`.
3. **Local verification.** In-memory fakes of the SDK client interfaces only. Full contract, idempotency, retry and conditional-write coverage inside `sbt check`, no Docker, no new test dependency. Bounded AWS integration tests are written but disabled by default behind an explicit system property.
4. **Load-test input.** spark-engineer performs a fresh bounded local Spark run on the DBLP 1k cohort with a recorded command and a fresh run id; storage-engineer loads that output through its manifests into the fakes and reports counts and idempotency.
5. **Neptune.** Implement both an openCypher-CSV bulk-load file and manifest generator, and a parameterized `neptunedata` openCypher upsert and read adapter. No cluster is contacted.
6. **OpenSearch.** Skipped. The optional tier is not justified by a measured need. Recorded as a decision, not a gap.
7. **Layout.** Keep the implemented core `SparkOutput` layout; loaders read it as written. The deviation from the spec's recommended `nodes/type=.../run_id=...` layout is documented, not reshaped.
8. **Placeholders.** Phase 7 fixes the logical resource names and the DynamoDB key design in configuration and core and reports them. The embedding dimension stays unset until Phase 8 chooses a model (`S3VectorsLoadManifest.embeddingModelId` is already optional).

## 5. Routing (one owner per artifact, docs/agents.md section 3)

| Step | Owner | Deliverable |
|---|---|---|
| a | domain-engineer | `modules/core`: storage ports; records for `RunLedger`, `EntityLinkCache`, `QuerySession`, `ArtifactRegistry`, vector record and metadata types; module contract tests and golden files |
| b | dependency-updater | `project/dependency-ledger*`: AWS SDK v2 and parquet-hadoop pins with evidence |
| c | build-engineer | `build.sbt`: the new dependencies in the `storage` project |
| d | storage-engineer | `modules/storage`: S3, Neptune, DynamoDB and S3 Vectors adapters and loaders, idempotency, retries, rejected records, contract tests, bounded local load run |
| e | spark-engineer | fresh bounded local Spark run on the DBLP 1k cohort, command recorded (decision 4) |
| f | test-engineer | `tests/`: cross-module contract tests from Spark manifests to loaders, idempotent reload, malformed and duplicate-vector cases, conditional-write adversarial tests |
| g | documentation-engineer | `docs/storage.md`: schemas, keys, indexes, metadata fields, batch sizes, retry policy, idempotency strategy, service limits, cleanup |
| h | code-reviewer | independent read-only verdict |

Subagents do not invoke one another; all routing passes through the orchestrator. Implementation agents never review their own work. Phase 8 (embedding generation, rag-engineer) and Phase 9 (vector index population, storage-engineer) are out of scope.

## 6. Hard limits

- Local and bounded only. No AWS resources, no EMR run, no paid services, no full-corpus download, no real LLM calls, no cloud credentials.
- Constitutional files (`CLAUDE.md`, `docs/agents.md`, `.claude/**`, `.mcp.json`) are not edited. A blocking hook or permission is reported as `BLOCKED-ON` with evidence, never bypassed.
- No destructive data operation: no delete, truncate, index drop or bucket removal is part of a load.
- No secret value in any file, log, report or prompt. Environment variable and logical resource names only; never an ARN, endpoint or credential.
- Never two sbt processes at once. Wait until no `sbt-launch` process is running before starting a check.
- Record only commands actually run and their real outcomes. Separate observed output from assumptions. Report failed runs.
- Do not commit or push unless the human asks in this session.
- `human-decision.md` and `commit.md` belong to the human. The orchestrator may prepare a blank decision form and writes `commit.md` only when asked.
