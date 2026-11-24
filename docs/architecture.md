# ScholarChain architecture

Stage S19 (Phase 17), documentation-engineer. Written 2026-11-23 on branch `phase-13`, HEAD `7c7e0b5b59b93519def624a00c9556a135b1b7b4` (the working tree had only the untracked `docs/agent-runs/phase-17/` at the start of this work). This file describes the repository at that commit. It was written by reading the stage documents and a few source files. The author ran no sbt, Docker, cloud or Terraform command.

How each statement is marked:

| Mark | Meaning |
|---|---|
| DOC | quoted or summarised from a stage document under `docs/`; that document carries the original evidence marks |
| SRC | read in a source file by the author in this session (file named) |
| OBSERVED | an output someone saw; the source file is named and the observer is as that file states |
| NOT IMPLEMENTED | stated by the source as not built |
| UNVERIFIED | nobody in the record has observed it |

The module rules below are quoted in substance from [`CLAUDE.md`](../CLAUDE.md). The agent system is described in [`agents.md`](agents.md), which this file references and does not restate.

## 1. Module boundaries

Source: `CLAUDE.md`, section "Module dependency boundaries" (DOC). `services` dependencies were also read in the build description of [services.md](services.md) section 5 (DOC).

| sbt project | Source root | May depend on |
|---|---|---|
| core | `modules/core` | nothing in ScholarChain |
| hadoop | `modules/hadoop` | core |
| entityResolution | `modules/entity-resolution` | core |
| sparkAnalytics | `modules/spark` | core |
| storage | `modules/storage` | core |
| rag | `modules/rag` | core |
| services | `modules/services` | core, storage, rag |
| crossModuleTests | `tests` | all, test scope only |
| datasetValidation | `datasets/validation` | core, test scope only |

```mermaid
flowchart LR
  core[core: records, ids, ports, config]
  hadoop --> core
  entityResolution --> core
  sparkAnalytics --> core
  storage --> core
  rag --> core
  services --> core
  services --> storage
  services --> rag
```

Consequences that shape the design (all from `CLAUDE.md`):

- Hadoop, entity resolution and Spark never import each other. Spark reads Hadoop and entity-resolution outputs as files under contracts in core ([spark-jobs.md](spark-jobs.md) section 2.2, DOC).
- `rag` reaches storage only through core ports. `services` is the only composition root.
- Where two modules need the same computation, they implement it twice and agree through golden vectors. The example is the J05 blocking key and the entity-resolution module ([hadoop-jobs.md](hadoop-jobs.md) J05 "Parity and tests", DOC).

## 2. Build-time pipeline (batch)

```mermaid
flowchart TD
  DS[(Datasets: DBLP XML, OpenAlex, Crossref, ORCID samples; DBLP scale cohorts)]
  J01[J01 DblpExtract, map-only]
  J02[J02 SourceNormalize, map-only]
  J03[J03 ExactIdentifierIndex]
  J04[J04 ExactIdentifierJoin]
  J05[J05 BlockingKey, 2 passes]
  J06[J06 CandidateJoin]
  J07[J07 PublicationTeam]
  J08[J08 CoauthorPairExpansion]
  J09[J09 GraphCandidateExport]
  ER[entity-resolution: ResolveMain, local JVM]
  SP[Spark AnalyticsRun J1..J11]
  S3[(S3 curated and graph buckets)]
  DDB[(DynamoDB serving table)]
  NEP[(Neptune bulk CSV, not loaded)]
  VEC[(S3 Vectors)]
  EMB[rag embedding, S3 Vectors indexing]
  DS --> J01 & J02
  J01 --> J03 & J05 & J07
  J02 --> J03 & J05 & J07
  J03 --> J04
  J05 --> J06
  J07 --> J08
  J01 & J02 & J07 & J08 --> J09
  J04 --> ER
  J06 --> ER
  ER -- cluster-assignments.jsonl --> SP
  J09 -- export/v1 families --> SP
  SP -- Parquet + _load manifests --> S3
  S3 --> DDB
  S3 --> NEP
  SP -- semantic summaries --> EMB --> VEC
```

Edges are those documented in [hadoop-jobs.md](hadoop-jobs.md) section 1 and 4, [entity-resolution.md](entity-resolution.md) section 3 and [spark-jobs.md](spark-jobs.md) section 2 (DOC). Two edges deserve care:

- J09 does not take J06 candidates or match decisions as input. "J06 output is not wired into J09" ([hadoop-jobs.md](hadoop-jobs.md) section 1, DOC). The entity-resolution module consumes J03/J04 identifiers and J05/J06 candidates itself.
- The edge S3 to Neptune is a generated bulk-load CSV and manifest only. The generator "starts no loader job" ([storage.md](storage.md) section 10, DOC), and no Neptune cluster was loaded (section 6 below).

## 3. Hadoop job chain

Source of all rows: [hadoop-jobs.md](hadoop-jobs.md) sections 1 to 4, which was written against the code and test source (DOC). Hadoop 'new' `mapreduce` API. Shuffle key and value types are `Text`. No combiner. Gzip map and job output. Counters live in group `ScholarChain`. Every reject is a core `RejectedRecord` JSON line in the named output `rejects`, carrying provenance (DOC section 2).

Local layout of a stage directory: `<root>/hadoop/v1/<job>/dataset=<d>/snapshot=<v>/run=<runId>/`, with `_stage.json` holding counters and inputs (DOC section 3). An existing output directory is refused ("output exists, refusing to overwrite"). The S3 layout is "ASSUMED, not exercised" for the Hadoop stage itself (DOC section 3).

| Job | Input | Map output key / value | Reducer output | Main counters (DOC) | Rejects | Transformation id (SRC grep of `modules/hadoop/src/main`) |
|---|---|---|---|---|---|---|
| J01 DblpExtract, 0 reducers | DBLP XML (split-aware reader) or JSONL cohort lines | no shuffle. Named output `works`: key `workId`, value `WorkLine` JSON | none | `INPUT_RECORDS`, `ACCEPTED_RECORDS`, `REJECTED_RECORDS`, `YEAR_UNPARSABLE`, `OVERSIZE_INPUT_RECORDS` (only when nonzero) | `MALFORMED_RECORD`, `UNSUPPORTED_RECORD_TYPE`, `MISSING_KEY`, `MALFORMED_IDENTIFIER`, `MISSING_REQUIRED_FIELD`, `SCHEMA_FAILURE`; record byte cap 4 MiB | `hadoop.dblp-extract` (the string `hadoop.normalize-dblp` also occurs in `modules/hadoop` or core source; its use was not traced) |
| J02 SourceNormalize, 0 reducers | OpenAlex, Crossref, ORCID JSON files (whole-file input) | named outputs `works`, `topics`, `institutions` (OpenAlex only), `rejects` | none | as J01 | as J01 | `hadoop.normalize-openalex`, `-crossref`, `-orcid` |
| J03 ExactIdentifierIndex | `works` of J01 and J02 | key: index key `<scheme>:<normalized value>`; value `IndexRow` | `index`: one row per (key, owner) | `WORKS_WITHOUT_EXACT_ID`, `DUPLICATE_RECORDS` | `SCHEMA_FAILURE` | `hadoop.exact-identifier-index` |
| J04 ExactIdentifierJoin | J03 `index` | `<indexKey>\u0001K` and `<ownerId>\u0001O` | `matches` (`ExactIdentifierMatch`), `conflicts` (three kinds) | `CONFLICT_RECORDS`, `SAME_SOURCE_MENTION_KEY_GROUPS` | none (conflicts are records) | `hadoop.exact-identifier-join` |
| J05 BlockingKey, 2 passes | `works`; pass 2 reads `reblock` | `<kind>:<P or F>:<escaped value>\u0001<mention id>\u0001<tag>`; value `Member` JSON | `blocks`, `oversize`, `reblock`; pass 2 `fallback-blocks`, `oversize` | `BLOCKS`, `ACTIVE_BLOCKS`, `SINGLETON_BLOCKS`, `OVERSIZE_BLOCK_RECORDS`, `LARGEST_BLOCK` | `MISSING_KEY`, `INVALID_VALUE` (`CONFLICT:`) | `hadoop.blocking-key`, `hadoop.blocking-reblock` |
| J06 CandidateJoin | J05 `blocks`, optional `fallback-blocks` | `<source mention>\u0001<target mention>` | `candidates`: core `MatchCandidate`, no score | `PAIR_OCCURRENCES`, `CANDIDATES_EMITTED`, `SAME_WORK_PAIRS_DROPPED` | `SCHEMA_FAILURE` | `hadoop.candidate-join` |
| J07 PublicationTeam | `works` | key `workId`; value mention row | `teams`: `TeamLine` with core `PublicationTeam` | `LARGE_GROUP_RECORDS`, `MAX_GROUP_VALUES`, `SKIPPED_OTHER_SOURCE_RECORDS` | `MISSING_REQUIRED_FIELD` (no authors or no year), `INVALID_VALUE` (`CONFLICT:`) | `hadoop.publication-team` |
| J08 CoauthorPairExpansion | J07 `teams` | `<workId>\u0001<researcherA>\u0001<researcherB>`; value `CoauthorPairCandidate` | `pairs`, smallest value of each group | `EXPECTED_PAIRS`, `EMITTED_PAIRS`, `OVERSIZE_AUTHOR_TEAMS`, `TEAMS_WITHOUT_PAIRS` | `OVERSIZE_TEAM` (team above `maxTeamSize`, default 500) | `hadoop.coauthor-pair-expansion` |
| J09 GraphCandidateExport | `works`, `teams`, optional `pairs`, `topics`, `institutions` | `<family>\u0001<part, 5 digits>\u0001<partition key>\u0001<line>`; empty value | `export/v1/<family>/...` part files plus `_manifest.json` | `EXPORT_<FAMILY>`, `SUPERSEDED_RECORDS`, `ABSENT_INPUTS` | `INVALID_VALUE` (`CONFLICT:`) | `hadoop.graph-candidate-export` |

Notes:

- Partitioning (DOC section 3): J03 to J08 use `PartitionKeyPartitioner` (first four bytes of the SHA-256 of the part of the key before the first `\u0001`, modulo reducers). J09 uses `ExportPartitioner`. Default reducers `partitions=4`.
- A required input that does not exist fails the stage. An empty upstream stage that wrote no directory therefore fails the next stage. This is a recorded human decision (F-R1) and an open limit, not an empty success (DOC section 3).
- Identity inside Hadoop is the provisional policy `exact-v1` (DOC section 5). Hadoop "emits candidates and decides nothing" (J05 text).
- The export families read by Spark are `work`, `author-mention`, `team`, `pair-candidate`, `topic`, `institution` ([spark-jobs.md](spark-jobs.md) section 2.2, DOC).
- Not implemented in Hadoop (DOC section 1): normalizers for arXiv, Semantic Scholar, OpenCitations and Papers With Code. Semantic Scholar identifier keys exist in core but no mapper emits them (J03 text).
- Hadoop on a cluster: the documents read record EMR runs of the Spark application only (section 7). This author found no observed record of the Hadoop jobs J01 to J09 running on an EMR MapReduce cluster in the documents read. UNVERIFIED. The per-job counter limit of Hadoop (the counters `MAX_GROUP_VALUES_R<task>` and `LARGEST_BLOCK_R<task>` add one counter per reducer) is also UNVERIFIED against a cluster ([hadoop-jobs.md](hadoop-jobs.md) section 3, DOC).

## 4. Entity resolution (between Hadoop and Spark)

Source: [entity-resolution.md](entity-resolution.md) (DOC). A local JVM program (`ResolveMain`), not a Hadoop or Spark job. Link kind implemented: `MENTION_TO_RESEARCHER` only. Policy `er-researcher-v1`: accept 0.70, reject 0.35, adjudication band [0.45, 0.70), `maxBlockSize` 300, expert-set and untuned (`tunedOnSplit` null). Clustering is union-find over accepted pairs with contradiction handling (`TRANSITIVE_CONTRADICTION`). Outputs: `decisions.jsonl` (core `MatchDecision`), `cluster-assignments.jsonl` (core `ClusterAssignment`, the only ER record Spark reads), `run-summary.json`, review queue.

NOT IMPLEMENTED or not exercised (DOC section 2 and 8):

- Work resolution, institution, venue and topic resolution.
- Model adjudication. The default is the abstaining stub; "No real model call has been made".

## 5. Spark jobs

Source: [spark-jobs.md](spark-jobs.md) section 2 to 4 (DOC). One call of `AnalyticsRun.run` runs eleven jobs in one Spark application and writes one run manifest. Windows are explicit closed year intervals: one `year-<y>` per year plus an optional `since-<year>` range.

| Job | Name | Object |
|---|---|---|
| J1 | canonical researcher, work, authorship tables | `CanonicalTables` |
| J2 | temporal weighted coauthorship graph | `CoauthorGraphBuilder` |
| J3 | per researcher and window metrics P, C, T, A, M, W | `CollaborationMetrics` |
| J4 | connected components (min-label propagation) | `ConnectedComponents`, `GraphTables` |
| J5 | bounded path evidence and path-length estimates | `PathJobs`, `Bfs` |
| J6 | communities (seeded label propagation) | `Communities` |
| J7 | bridge measures | `Bridges` |
| J8 | k-core | `KCore` |
| J9 | temporal analysis | `Temporal`, `TemporalTables` |
| J10 | semantic-context preparation | `SemanticSummaries` |
| J11 | graph export and load manifests | `GraphExport` |

Output layout (DOC section 2.4): `<out>/analytics/v1/<table dir>/graph=<graphPolicyVersion>[/window=<id>]/run=<runId>/part-*.parquet`, plus `_run/` (run manifest `_spark-manifest.json`), `_load/` (four load manifests) and `_state/` (checkpoints). Write mode is `errorifexists`. This is a recorded deviation from the spec's `nodes/type=...` layout (human decision 7 of Phase 7, [storage.md](storage.md) section 1.1, DOC).

NOT IMPLEMENTED or not done (DOC): exact betweenness, all-pairs paths (spark-jobs.md section 6.5); the `venue` output table exists in the enum and is not produced (section 2.4); a Spark producer for the `topic-institution-summary-v1` index summaries (storage.md section 5).

## 6. Stores

| Store | Adapter in repository | What the documents say was done | NOT done |
|---|---|---|---|
| S3 (raw, curated, graph, rag buckets) | `modules/storage/.../s3/S3ObjectStore.scala`, `S3Layout.scala` | OBSERVED (cost ledger, Phase 15): S3 load of the 10,000-works Spark run, PUT 343,540, ERROR 0 ([cost-ledger.md](agent-runs/phase-15/cost-ledger.md) row "Stage A", pasted by the human) | Full DBLP load |
| DynamoDB (8 operational tables + serving table) | `.../dynamodb/DynamoOperationalStore.scala`, `DynamoServingTable.scala` | OBSERVED (same ledger): DynamoDB full load of the 10,000-works run in two parallel loader processes, 0 errors | The deployed service did not read DynamoDB (below) |
| Neptune (openCypher) | `.../neptune/NeptuneGraphStore.scala`, `OpenCypherCsv.scala` | Bulk-CSV generator and adapter exist. Statement text "UNVERIFIED against a real Neptune" ([storage.md](storage.md) section 3.2). The human accepted it as a documented residual ([phase-15 human-decision.md](agent-runs/phase-15/human-decision.md)). The cost ledger reads "no Neptune clusters" | No Neptune cluster was loaded or queried |
| S3 Vectors | `.../vectors/S3VectorsStore.scala` | OBSERVED (ledger): `EmbedIndexMain` embedded and wrote 2,191 vectors (50 skipped as unchanged, 2,241 total) with Voyage `voyage-4-lite`, 256 dimensions, and one retrieval returned 5 results | The `topic-institution-summary-v1` index has no producer; the filter wire form `$in`, `$gte`, `$lte`, `$and` is UNVERIFIED ([storage.md](storage.md) section 9.2) |
| OpenSearch | none | NOT IMPLEMENTED. Human decision 6: "not justified by a measured need" ([storage.md](storage.md) section 1.2) | |
| AWS Glue Data Catalog | none | NOT deployed: "no job reads a Glue table" ([infrastructure.md](infrastructure.md) section 2) | |
| Amazon Bedrock | IAM behind `enable_bedrock`, default false | Not used. Anthropic and Voyage APIs are used instead ([infrastructure.md](infrastructure.md) section 9) | |

Port structure: `modules/core/.../ports/` holds `ObjectStorePort`, `OperationalStorePort`, `GraphStorePort`, `GraphQueries`, `VectorStorePort`, `EmbeddingPorts`, `LlmPort`, `ResearcherDirectoryPort`, `TableRowSourcePort`, `StorageError` (SRC, directory listing). No adapter offers delete, truncate or purge ([storage.md](storage.md) section 10, DOC).

## 7. Compute and infrastructure (build side)

- Infrastructure is Terraform under `infra/terraform`, environment `course`, Region `us-east-2`, 11 modules (`compute`, `data-lake`, `dynamodb`, `emr`, `foundation`, `identity`, `neptune`, `network`, `observability`, `vectors`, `workflow`: SRC, directory listing). Neptune, both EMR clusters and the service task are off by default ([infrastructure.md](infrastructure.md) sections 2 and 4, DOC). Apply and destroy are the human's alone ([agents.md](agents.md) section 7).
- EMR Spark: OBSERVED (relayed through [infrastructure.md](infrastructure.md) section 9.1): the third Spark window on 2026-11-19 completed, 259 tables, equal to the local output after run-id normalisation. A scaled window on 2026-11-20 showed no scale-out. A concurrent-jobs window on 2026-11-21 showed core nodes 1 to 3 to 1 ([emr-elasticity-attempt-2026-11.md](emr-elasticity-attempt-2026-11.md) sections 18 and 19, n = 1 each, cause INFERRED). The 50k and 100,000-works cloud runs were not run.
- The bounded pipeline is a Step Functions state machine plus the script `run-bounded-pipeline.sh` ([infrastructure.md](infrastructure.md) sections 2 and 6, DOC).

## 8. Runtime query path

Source: [runtime-agents.md](runtime-agents.md) section 1, [services.md](services.md) sections 2, 10, 11 (DOC), and `ServiceComposition.scala`, `Main.scala` (SRC, header comments read).

```mermaid
flowchart TD
  C[Client] -->|POST /v1/query, bearer token, Idempotency-Key| API[services: Pekko HTTP routes]
  API --> QS[QueryService: idempotency, job record, deadlines]
  QS --> WF[rag CollaborationWorkflow]
  WF --> P1[1 QueryPlanner: LLM call 1, schema + allowlist]
  P1 --> P2[2 ResearcherResolver: abstain on ambiguity]
  P2 --> P3[3 CollaborationMetrics]
  P2 --> P4[4 PathFinder]
  P2 --> P5[5 CommunityAnalyst]
  P3 & P4 & P5 -->|named graph templates, bound parameters| G[(GraphStorePort)]
  P2 --> P6[6 SemanticContext, descriptive only]
  P6 --> V[(VectorStorePort: S3 Vectors)]
  P3 & P4 & P5 & P6 --> P7[7 EvidenceBuilder: bounded EvidenceBundle]
  P7 --> P8[8 AnswerSynthesis: LLM call 2, strict decode]
  P8 --> P9[9 ClaimVerifier: every assertion vs bundle]
  P9 --> P10[10 Audit: bundle, evidence index, QueryAudit, session]
  P10 --> QS --> API
  API --> EV[GET /v1/evidence/id: evidence index, then persisted bundle]
  API --> EX[GET /v1/explain/queryId: persisted audit]
```

Facts about the path (DOC unless marked):

- Ten stages. Only stages 1 and 8 call a language model ([runtime-agents.md](runtime-agents.md) section 1). Shown claim text is rendered from verified statements, not copied from the model (section 7.4 of that file).
- Routes: `GET /healthz`, `GET /readyz`, `GET /metrics`, `POST /v1/query`, `GET /v1/jobs/{jobId}`, `GET /v1/jobs/{jobId}/result`, `GET /v1/evidence/{evidenceId}`, `GET /v1/graph/nodes/{nodeId}`, `GET /v1/graph/nodes/{nodeId}/neighbors`, `GET /v1/explain/{queryId}` ([services.md](services.md) section 2). The full route reference is a separate Phase 17 deliverable.
- Twelve downstreams each sit behind a circuit breaker ([services.md](services.md) section 4.3).
- Language model: two modes exist in code. The deterministic `LocalRuleModel` (no model, keyword rules) ran in every test and benchmark ([runtime-agents.md](runtime-agents.md) section 0). Hosted providers (Anthropic `claude-haiku-5-5` and Voyage `voyage-4-lite.v1-d256`) were active in the single cloud run of 2026-11-18, OBSERVED in the container log ([cloud-run-2026-11-18.md](cloud-run-2026-11-18.md)). `AnthropicLlmPort.scala`, `VoyageEmbedder.scala` and `HostedProviders.scala` exist (SRC, listing).
- What the cloud run served: one Fargate task with a baked export (a 10k stand-in), one replica, in-memory job state, no Neptune or DynamoDB reads ([infrastructure.md](infrastructure.md) section 9.1). The code comments of `ServiceComposition.scala` (lines 34 to 39, SRC) say the local composition uses `LocalDynamoDbClient` and `LocalAnalyticsGraphStore`, and a deployment would pass real adapters through `Backends`. The documents record no run of the services over real DynamoDB and Neptune adapters. UNVERIFIED.
- The service state in local and in the 2026-11-18 cloud run was lost at stop ([services.md](services.md) section 14).

## 9. What was NOT implemented or not exercised

| Item | Status | Source |
|---|---|---|
| OpenSearch tier | NOT IMPLEMENTED, human decision | [storage.md](storage.md) section 1.2 |
| Glue Data Catalog | not deployed | [infrastructure.md](infrastructure.md) section 2 |
| Neptune live load and query | never run | cost ledger, phase 15 |
| Full-text pipeline | NOT IMPLEMENTED | [adversarial-testing.md](adversarial-testing.md) category 12 |
| Work, institution, venue, topic resolution | NOT IMPLEMENTED | [entity-resolution.md](entity-resolution.md) section 2 |
| Model adjudication in entity resolution | stub only | [entity-resolution.md](entity-resolution.md) section 8 |
| arXiv, Semantic Scholar, OpenCitations, PWC normalizers | NOT IMPLEMENTED | [hadoop-jobs.md](hadoop-jobs.md) section 1 |
| `topic-institution-summary-v1` vectors | no producer | [storage.md](storage.md) section 5 |
| Exact betweenness, all-pairs paths | NOT IMPLEMENTED | [spark-jobs.md](spark-jobs.md) section 6.5 |
| 50k and 100,000-works cloud runs, demonstrated elasticity beyond one window | not run | [emr-elasticity-attempt-2026-11.md](emr-elasticity-attempt-2026-11.md) sections 18, 19.7 |
| Load balancer, TLS, production `logback.xml` | none documented | [services.md](services.md) section 17.1 |
| Planner and synthesis evaluation sets for the hosted model | none | [runtime-agents.md](runtime-agents.md) section 2 |

## 10. Known disagreements in the sources

- [infrastructure.md](infrastructure.md) section 9 says Claude Haiku 4.5 in the Phase 12 text and `claude-haiku-5-5` in the observed container log. The observed value is `claude-haiku-5-5` (its section 9 text says so).
- `docs/agents.md` section 8 notes that the script headers still say AUTHORED, NOT REGISTERED. This is a constitutional matter and is not edited here.
- The stage documents describe an earlier working tree in places (for example [spark-jobs.md](spark-jobs.md) "UNCOMMITTED in the working tree" at commit `ac129cb`). Their statements were not re-verified against HEAD `7c7e0b5` by this author.
