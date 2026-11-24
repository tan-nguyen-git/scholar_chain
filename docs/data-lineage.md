# Data lineage: from source dataset to answer

Stage S19 (Phase 17), documentation-engineer. Written 2026-11-23, HEAD `7c7e0b5b59b93519def624a00c9556a135b1b7b4`. The author read the core provenance types and the stage documents. The author ran no pipeline, sbt, cloud or Terraform command and replayed no lineage query. Every field name below is quoted from core source (marked SRC with file) or from a stage document (marked DOC).

Related: [architecture.md](architecture.md) (diagram of the hops), [hadoop-jobs.md](hadoop-jobs.md), [entity-resolution.md](entity-resolution.md), [spark-jobs.md](spark-jobs.md), [storage.md](storage.md), [runtime-agents.md](runtime-agents.md), [services.md](services.md). The rule being documented comes from [`CLAUDE.md`](../CLAUDE.md): every graph element and every runtime claim carries provenance back to the source record and the pipeline run that produced it.

## 1. The provenance record (core)

SRC `modules/core/src/main/scala/scholarchain/core/model/Provenance.scala`:

```scala
final case class SourceRef(source: SourceType, datasetId: String, datasetVersion: String, recordId: String)

final case class Provenance(
    schemaVersion: Int,
    sources: Vector[SourceRef],      // at least one, distinct
    pipelineRunId: String,           // run-<uuid v4>
    transformationId: String,        // for example hadoop.normalize-dblp
    transformationVersion: String,
    codeVersion: Option[String]      // optional source revision, for example a git SHA
)
```

The validator (same file) requires: a supported schema version, a non-empty distinct `sources` list with each `SourceRef` valid (`datasetId` matching the dataset-identifier grammar, non-blank `datasetVersion` and `recordId`), a `pipelineRunId` of the run id kind, a `transformationId` matching the transformation grammar, a version label, and a non-blank `codeVersion` if present.

The run-level record is `RunManifest` (same file): `runId`, `codeVersion`, `configDigest`, `inputSnapshots` (`SnapshotRef`: `source`, `datasetId`, `datasetVersion`), `transformationIds`, `parentRunIds`, `reproducibilityKey`. Its scaladoc states the limit that matters for lineage: the key "is a statement about the key's inputs, not about the code or the outputs. `codeVersion` is a caller-supplied string validated as non-blank only" (SRC, lines 140 to 144 region, read). The Spark documentation records a counterexample from Phase 6 ([spark-jobs.md](spark-jobs.md) section 2.7: runs 0010 and 0014 share a key while their counters differ).

Summary of the three provenance fields the work order names:

| Field | Where it lives | Example value (from the documents) |
|---|---|---|
| dataset id and version | `Provenance.sources[i].datasetId` and `.datasetVersion` | `dblp`, `2026-11-01` (cloud-run claim provenance, [cloud-run-2026-11-18.md](cloud-run-2026-11-18.md)) |
| run id | `Provenance.pipelineRunId` | `run-57730a4b-3321-44a9-9992-4c96b40b5b1d` (same file, claim 0) |
| transformation id | `Provenance.transformationId` and `.transformationVersion` | `rag.verify-claims`, `rag-verify-v3` (same file) |

## 2. Hop by hop

```mermaid
flowchart LR
  A[Source dataset snapshot] --> B[Hadoop J01-J09 output]
  B --> C[Entity resolution]
  C --> D[Spark output + run manifest]
  B --> D
  D --> E[S3, DynamoDB, Neptune CSV, S3 Vectors]
  E --> F[EvidenceItem and EvidenceBundle]
  F --> G[Verified claims and AnswerResponse]
  G --> H[QueryAudit, evidence index]
```

### Hop 1. Source dataset

- The dataset manifest `datasets/dataset-manifest.yaml` names each dataset id and version. Versions seen in it (grep): DBLP `2026-11-01`, OpenAlex `2026-10-14`, ORCID `2026-10`, Crossref `2026-03`, and API snapshot versions `api-2026-11-04` (SRC, grep of `dataset_version`). The manifest holds 16 mentions of `sha256` (grep count). One DBLP entry reads `sha256: NOT_YET_OBSERVED` (line 104). The sample range checksum on line 107 is a recorded value. Whether every raw snapshot has an observed checksum is therefore not established by this author: UNVERIFIED.
- Samples are verified by `shasum -a 256 -c checksums.sha256` inside `datasets/samples/dblp` (manifest line 132 text, SRC).
- Fields set here: `datasetId`, `datasetVersion`. A record id is the dataset's own key (for DBLP the `key` attribute, turned into a work id by `StableIds.dblpWorkId`; [hadoop-jobs.md](hadoop-jobs.md) J01, DOC).

### Hop 2. Hadoop output

- Each `WorkRecord`, `AuthorMention`, `Topic`, `Institution`, `PublicationTeam`, `CoauthorPairCandidate`, `MatchCandidate`, `ExactIdentifierMatch` and `RejectedRecord` carries a core `Provenance`, built by `Build.provenance` with source references, the run id, a transformation id and version, and optional code version ([hadoop-jobs.md](hadoop-jobs.md) section 2, DOC).
- Transformation ids observed in `modules/hadoop/src/main` (SRC grep): `hadoop.dblp-extract`, `hadoop.normalize-openalex`, `hadoop.normalize-crossref`, `hadoop.normalize-orcid`, `hadoop.exact-identifier-index`, `hadoop.exact-identifier-join`, `hadoop.blocking-key`, `hadoop.blocking-reblock`, `hadoop.candidate-join`, `hadoop.publication-team`, `hadoop.coauthor-pair-expansion`, `hadoop.graph-candidate-export`.
- The stage directory carries lineage in its path: `<root>/hadoop/v1/<job>/dataset=<d>/snapshot=<v>/run=<runId>/`, and `_stage.json` records stage name, run id, dataset id and version, code and transformation versions, identity policy version, inputs, output and counters ([hadoop-jobs.md](hadoop-jobs.md) sections 2 and 3, DOC).
- The J09 export filters on provenance: records whose first provenance source is not the configured dataset and snapshot are skipped and counted `SKIPPED_OTHER_SNAPSHOT_RECORDS`. Topic and institution records with one id merge and keep every source in the provenance list (J09 text, DOC).
- Rejects keep lineage: a reject is a `RejectedRecord` with provenance (DOC section 2). A rejected record does not enter later stages.
- Limit: J09 exports in the layout `export/v1/<family>/dataset=<datasetId>/snapshot=<datasetVersion>/run=<runId>/` ([spark-jobs.md](spark-jobs.md) section 2.2, DOC). This `<runId>` is the Hadoop J09 run id and is what Spark later records as `j09-export:<hadoop run id>`.

### Hop 3. Entity resolution

- Inputs: Hadoop J03/J04 identifier outputs, J05/J06 candidates and the J09 mention and work families ([entity-resolution.md](entity-resolution.md) section 3, DOC).
- Every `MatchDecision` carries method, features, rules fired, model and prompt version when adjudicated, confidence, outcome, reason codes, `decidedAt`, run id, policy version, and provenance with the two source references, the run id and transformation `er.resolve-researcher` (J04-derived conflicts `er.j04-conflict`, adjudication requests `er.adjudication`) ([entity-resolution.md](entity-resolution.md) section 9, DOC). Transformation ids found in `modules/entity-resolution/src/main` (SRC grep): `er.resolve-researcher`, `er.cluster-assignment`, `er.adjudication`, `er.review-queue`.
- `ClusterAssignment` (transformation `er.cluster-assignment`) is the only ER record Spark reads. Provenance requires a non-blank `pipelineRunId`, which is how Spark reads the ER run id ([spark-jobs.md](spark-jobs.md) section 2.2, DOC).
- Provenance across this boundary is checked by `tests/contracts/ErDecisionProvenanceContractSpec.scala` (exists; DOC does not state it was replayed by the doc author).
- Identity is conditional on `er-researcher-v1`, untuned. A Phase 16 evaluation exists on 165 pairs with model-suggested, human-reviewed labels ([entity-resolution.md](entity-resolution.md) section 1; [reports/experiments/phase-16-er-gold-results-v1.md](../reports/experiments/phase-16-er-gold-results-v1.md)). Lineage of a researcher id is therefore "the output of policy `er-researcher-v1` at run X", not validated identity.

### Hop 4. Spark output

- Every derived record carries `Prov.of`: source references, the Spark run id (`provenance.pipelineRunId`), a transformation id and the code version. Transformation ids found in `modules/spark/src/main` (SRC grep): `spark.analytics-run`, `spark.canonical-researcher`, `spark.canonical-authorship`, `spark.coauthor-edge`, `spark.researcher-metrics`, `spark.connected-components`, `spark.communities`, `spark.bridge-measures`, `spark.k-core`, `spark.path-evidence`, `spark.path-length-estimate`, `spark.temporal-delta`, `spark.semantic-summary`, `spark.graph-node`, `spark.graph-edge`, `spark.load-manifest` ([spark-jobs.md](spark-jobs.md) section 2.8, DOC, for the meaning).
- Depth of provenance (DOC section 2.8): record-level for authorship, researcher, work-derived and edge rows (edges carry pair-candidate sources and supporting work ids). Aggregate records (components, k-core summaries, communities, paths, bridge measures, temporal rows, load manifests) carry a snapshot-level source reference `j09-export:<hadoop run id>`, "not the individual source records". "An aggregate cannot be traced to individual source records by its provenance alone."
- The run manifest `_spark-manifest.json` is the link to the ER run: its `cluster-assignment` input records `producerRunId` (the ER run) and `identityPolicyVersion`. A row carries the Spark run id and, where the record has the field, the identity policy; "It does NOT carry the entity-resolution run id" (DOC section 2.8). The chain is row, `runId`, `_spark-manifest.json`, `producerRunId`: one indirection.
- Manifest fields (DOC section 2.7, SRC `SparkRunManifest` in `Analytics.scala`): `schemaVersion`, `runId`, `codeVersion`, `configDigest`, `reproducibilityKey`, `identityPolicyVersion`, `graphPolicyVersion`, `inputs` (name, uri, dataset snapshot, producer run id, record count, identity policy), `windows`, `seed`, `algorithms`, `counts`, `invariantFailures`, `status`, `outputs`, `provenance`.
- Output path carries `graph=<graphPolicyVersion>`, `window=<id>` and `run=<runId>` (DOC section 2.4). The graph policy must embed the identity policy version (`AnalyticsConfig.validatePolicies`).
- Observed example (MANIFEST-READ per the document): run 0016's `cluster-assignment` input holds `producerRunId` `run-6a1b2c3d-0001-4000-8000-000000000001`, policy `er-researcher-v1`, 2402 records, while the six Hadoop inputs hold `producerRunId` `run-6a1b2c3d-0002-4000-8000-000000000002` ([spark-jobs.md](spark-jobs.md) section 2.8). This author did not re-open the manifest.

### Hop 5. Stores

All adapters take the Spark `_load` manifests as input ([storage.md](storage.md) section 1, DOC).

| Store | Provenance fields written | Source |
|---|---|---|
| S3 objects | closed set of five metadata fields: `sc-content-hash` (`sha256:<hex>`), `sc-provenance-b64`, `sc-pipeline-run-id`, `sc-transformation-id`, `sc-provenance-depth` (`RECORD` or `SNAPSHOT`). A put sends the SHA-256 as the object checksum, a get recomputes the hash and refuses a mismatch. Provenance metadata is capped at 1,536 characters (a module contract, not an AWS limit) | [storage.md](storage.md) sections 3.1 and 9 |
| Neptune graph elements | reserved node properties `nodeId`, `nodeLabel`, `contentHash`, `sourceRunId`, `loadRunId`, `transformationId`, `provenanceDepth`, `sourceRecordIds`. Reserved edge properties include `edgeId`, `edgeType`, `policyVersion`, `contentHash`, `supportingRecordIds`, `evidencePointer`, `windowId`, plus the same provenance properties. Generated as bulk CSV. NOT loaded to a Neptune cluster | [storage.md](storage.md) section 3.2; [cost-ledger.md](agent-runs/phase-15/cost-ledger.md) |
| DynamoDB serving table | `recordKey`, `windowId`, `outputTable`, `recordType`, `record`, `contentHash`, `identityPolicyVersion`, `graphPolicyVersion`, `sourceRunId`, `loadRunId`, `provenanceDepth` | [storage.md](storage.md) section 3.4 |
| DynamoDB operational tables | `pk`, `sk`, `record`, `contentHash`, `revision`, `recordType`, `sourceRunId`, `provenanceDepth`, optional `expiresAt` | [storage.md](storage.md) section 3.3 |
| S3 Vectors | key = `summaryId`; metadata `documentType`, `subjectId`, per-type ids, `source`, window years, `identityPolicyVersion`, `graphPolicyVersion`, `runId`; non-filterable `textBucket`, `textKey`, `textHash`, `embeddingModelId`, `sourceRunId`, `transformationId`, `provenanceDepth`. The text sits in a content-addressed object, `embedding-text/<indexName>/<hex of text hash>.txt`. Transformation `rag.embed-summaries`, `rag-embed-v1` | [embeddings.md](embeddings.md) sections 2 and 4 |

Limits recorded by the stage documents:

- `j09-export:<hadoop run id>` "is snapshot-level provenance and is NOT a resolvable source record". `ProvenanceDepth` classifies it `SNAPSHOT` and `resolvableSourceRecordIds` excludes it. On the fresh export all four manifests have an empty `resolvableSourceRecordIds` ([storage.md](storage.md) section 2).
- `LoadContext` has no `entityResolutionRunId` field. The run manifest is the only link ([storage.md](storage.md) section 2).
- The generated bulk-load manifest carries `carriedConditions` so a count cannot be separated from its qualifier ([storage.md](storage.md) section 2).
- Vector index specs: `describeIndex` reports the provenance of the run that CREATED the index, not the latest run that ensured it (human decision 15; [storage.md](storage.md) section 5).

### Hop 6. Evidence bundle

- `EvidenceItem` (SRC `modules/core/src/main/scala/scholarchain/core/model/Runtime.scala` lines 228 to 241) has `evidenceId`, `evidenceType`, `anchorId`, `sourceVersion`, `ordinal`, `contentHash`, `workIds`, `graphPath`, `text`, `textUri`, `score`, and `provenance: Provenance`. The `evidenceId` is `StableIds.evidenceId(evidenceType, anchorId, sourceVersion, ordinal, contentHash)`. `sourceVersion` is the version of the cited source: dataset snapshot, graph run or index version (scaladoc). The evidence types are TEXT_CHUNK, RESEARCHER_PROFILE, WORK_METADATA, COAUTHOR_EDGE, METRIC, MATCH_DECISION, GRAPH_PATH, COMMUNITY_SUMMARY (SRC `anchorKind` in the same file).
- `EvidenceBundle` (SRC `Runtime.scala` line 379 region) has `bundleId` (`StableIds.bundleId(queryId, fusionPolicyVersion, items.map(_.evidenceId))`), `queryId`, `fusionPolicyVersion`, `items`, `provenance`. Evidence ids within a bundle are checked distinct.
- The evidence builder keeps graph evidence apart from semantic items, bounds the bundle (80 items, 60,000 characters of evidence JSON for synthesis) and stops the query when no deterministic graph evidence beyond identity exists (`ABSTAINED_EVIDENCE`) ([runtime-agents.md](runtime-agents.md) section 1, stage 7, DOC). Semantic evidence is "descriptive context only".
- The semantic context producer fails the whole context for a hit without provenance, without source record ids, or whose text does not hash to its pointer ([embeddings.md](embeddings.md) section 1.2, DOC).

### Hop 7. Verified claims and answer

- `AnswerResponse` (SRC `Runtime.scala` lines 608 to 620): `queryId`, `summary`, `claims`, `evidenceBundleId`, `evidenceIds`, `uncertainty`, `modelVersions`, `promptVersions`, `provenance`. Every claim belongs to this `queryId`, claim ordinals are exactly 0..n-1, and `uncertainty` is required when any claim is not VERIFIED (validator, SRC).
- The claim verifier checks every typed assertion against the bundle, sets a status and an action per claim, and the shown text is rendered from the verified statements, not copied from the model ([runtime-agents.md](runtime-agents.md) sections 1 and 7, DOC). Transformation `rag.verify-claims`, version label `rag-verify-v3` ([runtime-agents.md](runtime-agents.md) section 1).
- Observed example (OBSERVED by the orchestrator on 2026-11-18, outputs cut at fixed lengths; [cloud-run-2026-11-18.md](cloud-run-2026-11-18.md)): the question "How many coauthors does Jiawei Han 0001 have?" returned outcome `ANSWERED`, `VERIFIED=3`. Claim 1 text was "has 9 distinct coauthors (DISTINCT_COAUTHOR_COUNT) in window range-2015-2025", status VERIFIED, with two evidence ids. Claim 0's provenance listed sources `DBLP`, `datasetId dblp`, `datasetVersion 2026-11-01`, plus `SCHOLARCHAIN_QUERY`, `pipelineRunId run-57730a4b-3321-44a9-9992-4c96b40b5b1d`, `transformationId rag.verify-claims`, `transformationVersion rag-verify-v3`. The researcher resolved to an `scr:v1:` id under `er-researcher-v1`. The number 9 was not checked against DBLP (same file).
- An evidence fetch of that run returned `evidenceType METRIC`, `anchorId scr:v1:bf51dba4...`, `sourceVersion identity:spark-export:run-f15a0000-0610-4000-8000-000000000610`, a `contentHash` and `sourceUris` to DBLP records (body cut at 700 characters).
- `sourceUris` are derived only from record identifiers with a public resolver (DBLP key, normalised Crossref DOI, arXiv id, ORCID iD with a valid check digit). A snapshot-level `j09-export:<run>` reference gets none ([services.md](services.md) section 10).

### Hop 8. Audit and lookup

- Persistence order: bundle, evidence index entries, `QueryAudit`, session ([runtime-agents.md](runtime-agents.md) section 9, DOC). Every outcome is audited, including abstentions and failures.
- `QueryAudit` version 2 (SRC `RuntimeAgents.scala` line 1301 region; [services.md](services.md) section 11): validated plan, stages and latency, prompt, model and metric versions, resolved researcher ids, bundle id and evidence ids, per-item score components, graph run ids, counters, verifier version, claim count per status, per-claim entries with hashes only (never text), model call records, answer hash, provenance.
- `GET /v1/evidence/{evidenceId}` reads the evidence index (`evidenceId`/`bundleId`), then the persisted bundle, then checks the entry against the bundle (`EvidenceIndex.againstBundle`) and returns the item from the persisted bundle. An index entry "is a pointer, never the evidence" ([services.md](services.md) section 10; [storage.md](storage.md) section 3.3).

## 3. Tracing one answer back (procedure, NOT replayed)

This procedure follows the fields above. It was not executed by the author. It is how a reader would walk the chain with the artifacts the system produces.

1. From the `AnswerResponse`, take `evidenceBundleId` and each claim's `evidenceIds`.
2. `GET /v1/evidence/{evidenceId}` returns the item with `sourceVersion`, `contentHash`, `anchorId`, `workIds`, `sourceUris` and `provenance` (`sources`, `pipelineRunId`, `transformationId`).
3. `GET /v1/explain/{queryId}` returns the graph run ids, prompt, model and metric versions, and claim hashes.
4. Take the Spark run id from `sourceVersion` or from the row provenance. Open `_run/graph=<g>/run=<id>/_spark-manifest.json`: it gives the Hadoop export run (`inputs[].producerRunId`), the ER run (`cluster-assignment` input `producerRunId`), the dataset snapshot, windows, seed and algorithm specs.
5. For a record-level row (authorship, edge), the row's `Provenance.sources` gives dataset id, version and record id. For an aggregate row (component, community, metric, path), only `j09-export:<hadoop run id>` is available, so the trace stops at the snapshot.
6. Open the Hadoop `_stage.json` of that run for counters and inputs, and the dataset manifest entry for the dataset id and version.

## 4. Where lineage is weaker than the claim in `CLAUDE.md`

| Gap | Effect | Source |
|---|---|---|
| Aggregate Spark rows carry snapshot-level provenance only | an aggregate answer fact cannot be traced to individual source records through provenance alone | [spark-jobs.md](spark-jobs.md) section 2.8 |
| The ER run id is not on any output row | a consumer holding only a row must fetch the run manifest | [spark-jobs.md](spark-jobs.md) section 2.8; [storage.md](storage.md) section 2 |
| `codeVersion` is a free label | an equal `reproducibilityKey` is not evidence of equal code | [spark-jobs.md](spark-jobs.md) section 2.7; SRC `Provenance.scala` |
| Disputed ORCID and chained-merge flags stop at ER output | Spark, storage and rag cannot see them; `resolutionConfidence` can be 1.0 for a chained identity | [entity-resolution.md](entity-resolution.md) section 9 (G2-1) |
| `ClusterAssignment.confidence` for a one-mention identity is the constant 1.0 | not a probability | [entity-resolution.md](entity-resolution.md) section 9 (F7) |
| Explain returns the question text and cursors are unsigned | information and tamper-evidence limits | [services.md](services.md) sections 11 and 12 |
| Hash fields give integrity, not authenticity | see [threat-model.md](threat-model.md) section 7 | |
| Neptune was never loaded | graph element provenance on Neptune is a design, not an observed result | [cost-ledger.md](agent-runs/phase-15/cost-ledger.md) |
| Provenance fields in S3 metadata are bounded at 1,536 characters | a long source list may not fit; behaviour on overflow was not checked by this author | [storage.md](storage.md) section 9 |
| Dataset checksums | the manifest has at least one `sha256: NOT_YET_OBSERVED` entry | `datasets/dataset-manifest.yaml` line 104 |
| Cross-module provenance tests | `ErDecisionProvenanceContractSpec` and the contract tests exist; this author did not run them | [adversarial-testing.md](adversarial-testing.md) |
