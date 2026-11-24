# Service limits and Region availability

Stage S19 (Phase 17), documentation-engineer. Written 2026-11-23, HEAD `7c7e0b5b59b93519def624a00c9556a135b1b7b4`. The author read the stage documents and source references named below. The author contacted no AWS service, read no AWS documentation page and ran no command that returns a quota. **No AWS quota appears in this file as a fact.** The work order asks for "current verified limits"; the honest answer is that almost none of the limits the implementation uses are verified against AWS documentation. This file separates three classes and keeps them apart.

| Class | Meaning | Where |
|---|---|---|
| A. Observed on AWS | a behaviour or a number that someone saw in a real run in the `course` environment, Region `us-east-2`, as a document records | section 2 |
| B. Module contract, UNSOURCED | a number the implementers chose; not an AWS limit | sections 3 and 4 |
| C. Not checked | an AWS limit or availability that no one in the record looked up | section 5 |

Do not copy a class B number into an infrastructure design, a quota request or a cost estimate as if AWS stated it. This rule is the stage documents' own ([storage.md](storage.md) section 0 item 2 and section 9).

## 1. Region and environment

| Item | Value | Source |
|---|---|---|
| Approved environment | exactly one: `course` | [agents.md](agents.md) section 8 (the registry text is PROPOSED there; this file only quotes the environment table) |
| Region | `us-east-2` | [agents.md](agents.md) section 8 table; Terraform variable default `region = us-east-2`, "Human decision of 2026-11-12, replacing `us-east-1`" ([infrastructure.md](infrastructure.md) section 4) |
| Terraform root | `infra/terraform/environments/course` | [agents.md](agents.md) section 8 |
| AWS account | not recorded in the repository; supplied at run time through `TF_VAR_allowed_account_ids` | [agents.md](agents.md) section 8 |
| Region override | the scripts take the Region from `SC_OPS_AWS_REGION`, which is overridable; "Whether a different Region is refused is UNVERIFIED" | [agents.md](agents.md) section 8 |
| Terraform | `~> 1.17.0` (1.17.2 installed); AWS provider `= 6.73.0` | [infrastructure.md](infrastructure.md) section 2 |
| Budget | USD 25 cumulative across AWS, Anthropic and Voyage; AWS Budgets notifies only, at 10, 15 and 20 | [infrastructure.md](infrastructure.md) sections 4 and 8 |

Why the Region is `us-east-2`: the human chose it "after the provider message" ([infrastructure.md](infrastructure.md) section 9, quoting a pasted note). The documents do not record an availability check for any service in this Region before the choice. UNVERIFIED as a reason.

## 2. Class A: observed in `us-east-2`

Everything here is OBSERVED or RELAYED as the cited document states, for the dates given. It describes those dates and not a guarantee. Source quality: the observers were the orchestrator and the human in their sessions. The documentation author saw no raw terminal output.

### 2.1 Services that were used in the Region

| Service | What was observed | Source |
|---|---|---|
| S3 | A load of the 10,000-works Spark output: PUT 343,540, UNCHANGED 0, CONFLICT 0, ERROR 0, 574 write calls, 0 throttles (2026-11-17) | [cost-ledger.md](agent-runs/phase-15/cost-ledger.md), row "Stage A" (pasted by the human) |
| DynamoDB | Full load of the 10,000-works run in two parallel loader processes: 81,801 and 77,780 puts, 0 errors, 0 throttles, 25.7 and 25.9 rows per second, sequential GetItem plus PutItem at a 100 calls per second limiter. Slice: 26.39 rows per second | [cost-ledger.md](agent-runs/phase-15/cost-ledger.md), rows "Stage B" |
| S3 Vectors | `EmbedIndexMain` wrote 50 vectors in a test run, then a capped run wrote 2,191 vectors (50 skipped as unchanged, 0 dead-lettered, 0 retried) in 1 h 23 m; one retrieval returned 5 results | [cost-ledger.md](agent-runs/phase-15/cost-ledger.md), rows "Stage C" and "first real retrieval" |
| ECS Fargate | One task, 0.5 vCPU, 1 GiB, ARM64, from about 03:33Z to just after 03:36:46Z on 2026-11-19, about 5 minutes (computed, not billed). It ran and answered `/healthz` and `/v1/query` | [cloud-run-2026-11-18.md](cloud-run-2026-11-18.md) |
| EMR (Spark) | Clusters on `emr-spark-8.1.0` with 1 primary and 1 core `m5.xlarge` created and ran steps. Cluster `j-04672041CTG0LNKRG4LZ` ran its step to COMPLETED in about 37 minutes (relayed); `j-0076602SSP60ST42WDB` ran a scaled window; `j-04669483T1DVOL1CUP2P` ran three concurrent steps | [agents.md](agents.md) section 8 conditions; [emr-elasticity-attempt-2026-11.md](emr-elasticity-attempt-2026-11.md) sections 11, 18, 19 |
| Anthropic and Voyage | The container log read `hosted providers active (llm claude-haiku-5-5, embedder voyage-4-lite.v1-d256)`. These are external APIs, not AWS services and not Region-bound | [cloud-run-2026-11-18.md](cloud-run-2026-11-18.md) |
| Neptune | NOT used. "no Neptune clusters" in the ledger. No Neptune availability or capacity fact was observed | [cost-ledger.md](agent-runs/phase-15/cost-ledger.md) |
| Bedrock | Not used. "Bedrock quotas are 0" on the human's account, as the human pasted; no agent checked | [infrastructure.md](infrastructure.md) section 4 and 9 |

Observing a service used in the Region is not the same as a verified statement of availability or of a quota. Nothing in the table above records an AWS availability matrix.

### 2.2 EMR facts recorded from the 2026-11-19 to 2026-11-21 attempts

Sources: [emr-elasticity-attempt-2026-11.md](emr-elasticity-attempt-2026-11.md) and [agents.md](agents.md) section 8 (dated notes of 2026-11-20 and 2026-11-21). Labels are those documents' (Observed means the orchestrator saw it).

- Valid applications for the release label, from `describe-release-label` (Observed): `AmazonCloudWatchAgent`, `JupyterEnterpriseGateway`, `Livy`, `Spark`. `Hadoop` was refused as invalid ("Specified application: Hadoop is invalid") for `emr-spark-8.1.0` (section 2 attempt 1). The MapReduce cluster uses `emr-7.13.0` per the Terraform default ([infrastructure.md](infrastructure.md) section 4). No observed MapReduce EMR run is recorded in the documents read. UNVERIFIED.
- Managed policy tag requirement (strongly supported, not proven, section 3): the cluster and VPC needed the tag `for-use-with-amazon-emr-managed-policies = true` for `AmazonEMRServicePolicy_v2`.
- EMR created its own interface endpoint `emr-service-vpce` outside Terraform (section 2 attempt 2). It had to be deleted by hand before teardown ([emr-elasticity-attempt-2026-11.md](emr-elasticity-attempt-2026-11.md) section 19.6, RELAYED).
- Managed scaling: a policy with maximum equal to minimum was rejected by EMR ([infrastructure.md](infrastructure.md) section 4). The policy with min 1 and max 3 was accepted and attached in the 2026-11-20 window, and the cluster stayed at 1 core node throughout (section 18). In the 2026-11-21 window with step concurrency 3 the core nodes went from 1 to 3 and back to 1. n = 1 each, and the cause is INFERRED, not shown (section 19.7).
- Cluster ready time in the 2026-11-21 window: created 00:52:46, WAITING 00:57:07, 261.0 s (OBSERVED, COMPUTED, section 19.2).
- Idle auto-termination: the termination message read "Terminated according to the attached auto-termination policy after 2400 idle seconds" at 02:54:01Z on 2026-11-21. IsIdle read 1 from 02:11, so the offset of about 3 minutes from a 2400 s clock is unexplained ([agents.md](agents.md) section 8 dated note; section 19.2). An earlier window ended "after 1200 idle seconds" (section 18) and window 2 "after 1800 idle seconds" (section 15). Not a guarantee that the policy fires at that time or at all.
- Step durations (OBSERVED): scaled-window step COMPLETED in 2,228 s against 2,246.7 s for the fixed 1-core baseline (section 18). The concurrent window steps ended in 1,954.4 s, 2,710.3 s and 3,818.3 s, which include pending time and are not comparable (section 19.2 and 19.3).
- The earlier claim that an AWS Organizations policy denies EMR is RETRACTED. The simulation had been run without `aws:RequestedRegion = us-east-2`; with it, Organizations allows the EMR and EC2 actions ([agents.md](agents.md) section 8 correction dated 2026-11-20). "Any EMR run still needs the human to confirm EMR availability first."
- The managed-scaling algorithm, the 3-minute termination offset, and whether concurrent steps interfere are UNVERIFIED (section 19.7).

### 2.3 ECS Fargate and service facts recorded from the 2026-11-18 run

Source: [cloud-run-2026-11-18.md](cloud-run-2026-11-18.md) and [infrastructure.md](infrastructure.md) section 9.1.

- The task bound `0.0.0.0:8080` over plain HTTP. Health was `UNKNOWN` because no container health check is defined. `/healthz` returned 200.
- ASYNC `POST /v1/query`: 202; the result was available 17 seconds later (03:35:58 to 03:36:15 GMT); explain reported `latencyMillis` 13813 for that one query (n = 1, no percentile).
- The result body was 19,930 bytes (Content-Length), only 6,000 displayed.
- A curl timeout in the operator's shell was caused by a proxy setting; `--noproxy '*'` fixed it.
- Costs read by the human, unverified: AWS month to date USD 0.49 on 2026-11-18, and later readings in the cost ledger ([cost-ledger.md](agent-runs/phase-15/cost-ledger.md) row of 2026-11-23: USD 5.62, RELAYED screenshot). No Fargate line had appeared on 2026-11-18.

## 3. Class B: module contracts, UNSOURCED

These numbers are in code or configuration. The storage documents say none is an AWS limit. The storage engineer's attempts to read the S3 Vectors limitations page and the DynamoDB quotas page were "refused by the dangerous-command guard, and neither was bypassed" ([storage.md](storage.md) section 9). Observed refusal text from that source: `BLOCKED by guard-dangerous [S1-secret-read]: the request references a .env file, key, credential store, Terraform state, or secret directory`.

### 3.1 Storage adapters ([storage.md](storage.md) sections 7 and 9; [embeddings.md](embeddings.md) section 10)

| Bound | Value | Notes |
|---|---|---|
| Graph upsert batch | 500 (`GraphStorePort.MaxUpsertBatch`) | |
| Vector batch | 500 (`VectorRecord.MaxBatchRecords`, `S3VectorsStore.MaxBatchRecords`) | "current service limit was not read and must be confirmed before any cloud load" (code comment, per storage.md) |
| Listing page | 1,000 keys (`ObjectStorePort.MaxKeysPerPage`) | |
| Operational partition read | 1,000 items (`OperationalStorePort.MaxQueryLimit`) | |
| Object provenance metadata | 1,536 characters (`S3ObjectStore.MaxProvenanceMetadataChars`) | An earlier scaladoc citing "2 KB ... read 2026-11-09" was fabricated and removed; "Do not reintroduce a 2 KB figure" |
| Vector metadata | 128 characters per value, 1,024 total; encoded cap `MaxTotalChars + 1024 + 512` | |
| Bulk-load CSV part | 50,000 rows and 16 MiB | |
| Curated JSONL object | 5,000 rows | |
| Retry policy | `maxAttempts` 4, base 50 ms, max 2,000 ms, full jitter | observed only against fakes; "no real throttling was observed" in Phase 7 |
| Embedding batch | at most 1,000 items (`EmbeddingBatchManifest.MaxItems`) | |
| Embedding text | 32,000 characters (`EmbeddingContent.MaxTextChars`) | |
| Embedder call | 256 texts (`EmbeddingPort.MaxTextsPerCall`) | |
| Embedding dimension | at most 16,384 (`EmbeddingModelVersion.MaxDimension`) | The Terraform default `vector_dimension` is 256, matching Voyage `voyage-4-lite`; the Phase 7 manifest declares 1024 ([infrastructure.md](infrastructure.md) section 4) |
| Model label | at most 64 characters | |

Observed use inside these contracts is in section 2.1 (for example, the DynamoDB load ran at about 26 rows per second with no throttle). That shows the contract numbers did not fail in those runs. It does not validate them against AWS limits.

A smaller confirmed service limit "replaces the module value". The list of items the human or infra-engineer must confirm before any cloud load is in [storage.md](storage.md) section 9 ("MANUAL ACTION REQUIRED"): vectors per `PutVectors` request, metadata size per vector, permitted dimension range, user-metadata size per S3 object, and the DynamoDB item-size limit against the largest `record` attribute. Nobody recorded that this was done. The loads in section 2.1 ran without error, which is not that confirmation.

### 3.2 S3 Vectors wire form: UNVERIFIED

The filter wire form renders as `{field: {"$in": [...]}}`, `{"$gte": .., "$lte": ..}` and `$and`. The operator names "are from the implementer's memory and are not confirmed" ([storage.md](storage.md) section 9.2). A retrieval was run against the real service on 2026-11-18 ([cost-ledger.md](agent-runs/phase-15/cost-ledger.md)) with `--index collaboration-community-v1 --top-k 5`. The ledger row text read here does not say whether a filter was used. Whether the filter operators were exercised against the service is therefore UNVERIFIED by this author. The names `cosine`, `euclidean` and `float32`, and the Neptune openCypher text, are also unconfirmed ([storage.md](storage.md) section 9.1).

### 3.3 Services ([services.md](services.md) sections 2, 4, 6, 12)

Defaults from `ServiceSettings` and `HttpServer`; configuration-driven values have no built-in default in core configuration version 3. None is an AWS limit.

| Setting | Value |
|---|---|
| Body limit | 16,384 bytes (bound [1,024, 1,048,576]) |
| Question length | 2,000 code points (rag default) |
| URI, header value, header count | 4k, 4k, 64 |
| Connections, idle timeout | 256, 60 s |
| Route timeouts | each in [1, 60,000] ms: readiness 2,500 (probe 1,000), job read 2,000, evidence 3,000, graph node 3,000, neighbours 5,000, explain 3,000, store call 2,000 |
| Retries | idempotent reads only, 2 attempts, 25 ms backoff |
| Breaker | open after 5 consecutive failures, open 5,000 ms, 1 half-open trial |
| Pools and queues | blocking 16 threads and queue 64; workflow 4 threads and queue 16 |
| Neighbour scan, limit | 1,000 rows; default 20, maximum 50; depth 1 only |
| Evidence text | 4,000 characters, then the supporting content is omitted whole |
| Evidence bundle | 80 items, 60,000 characters of evidence JSON for synthesis |
| Plan operations | at most 4 |
| Model calls | ceilings 8,192 output tokens, 3 attempts, 262,144 bytes of data, 65,536 output characters; planner 1,024 output tokens and 2 attempts; synthesis 4,096 and 3 ([runtime-agents.md](runtime-agents.md) sections 1.1 and 2) |
| Job and idempotency TTLs | configuration keys `operations.queryJobTtlSeconds`, `operations.idempotencyTtlSeconds`; idempotency TTL must not exceed the job TTL |
| Test configuration values | `synchronousDeadlineMs` 15,000 and `jobDeadlineMs` 120,000 are test fixture values, "not a deployment decision" ([services.md](services.md) section 4.1) |

### 3.4 Terraform and script bounds (module contracts)

From [infrastructure.md](infrastructure.md) sections 4 and 6; the Terraform variables are bounded choices, and the prices are UNVERIFIED.

| Variable or bound | Value |
|---|---|
| `emr_core_instance_count` | default 1; hard maximum 4 core nodes; more needs human cost approval |
| `emr_managed_scaling_min` and `max` | 1 and 3 (Spark cluster only) |
| `emr_instance_type` | `m5.xlarge` |
| `emr_idle_timeout_seconds` | default 1800; module accepts 600 to 7,200 |
| `pipeline_step_timeout_seconds`, `pipeline_execution_timeout_seconds` | 7,200 and 14,400 |
| Bounded pipeline script | at most 12 Hadoop stages; `--timeout-seconds` at most 14,400; `--sample-size` 1 to 100,000, declared and recorded but NOT enforced |
| DynamoDB request ceilings | 100 read and 100 write units per table |
| `services_task_cpu`, `memory_mib` | 512 and 1,024; "an assumption and not a measurement" |
| Log retention | 30 days |
| Hadoop per-job counter limit | believed to be 120, UNVERIFIED ([hadoop-jobs.md](hadoop-jobs.md) section 3) |

Whether a Step Functions timeout cancels a running EMR step is UNVERIFIED ([infrastructure.md](infrastructure.md) section 7).

## 4. Prices

Every price in the project record is a list price as remembered by infra-engineer, and UNVERIFIED ([infrastructure.md](infrastructure.md) section 7). The recorded worst case is about USD 13.0 and "holds only if a Step Functions timeout cancels the running EMR step". Observed readings are in the cost ledger and are human-read, not bills ([cost-ledger.md](agent-runs/phase-15/cost-ledger.md)). The EMR concurrent-window report computes cost from an assumed USD 0.25 per node-hour ([emr-elasticity-attempt-2026-11.md](emr-elasticity-attempt-2026-11.md) section 19.5).

## 5. Class C: not checked

No one in the record looked up any of the following. Each is listed so a reader does not assume it was.

| Item | Status |
|---|---|
| S3 Vectors quotas: vectors per request, per index, indexes per bucket, metadata sizes, query rate, dimension range, Region availability | UNVERIFIED. The documentation page fetch was blocked (section 3). Use in `us-east-2` was observed (section 2.1), which is not an availability statement |
| DynamoDB: item size, partition throughput, on-demand ceilings, table count | UNVERIFIED |
| Neptune Serverless: Region availability, engine version `1.4.5.0`, parameter group family `neptune1.4`, capacity range `1` to `2.5` NCU | UNVERIFIED; never created ([infrastructure.md](infrastructure.md) sections 4 and 10 item 4) |
| EMR release label `emr-spark-8.1.0` availability | observed to launch clusters; the label was listed as UNVERIFIED against AWS before the runs ([infrastructure.md](infrastructure.md) section 4) |
| EMR service quotas (instances, vCPU), EC2 vCPU quota for the account, Fargate quota | UNVERIFIED. The runs stayed at 1 to 3 core nodes |
| ECS, ECR, Step Functions, KMS, Secrets Manager, CloudWatch quotas | UNVERIFIED |
| Neptune and S3 Vectors request throttling | not observed against real services; adapters tested against fakes ([storage.md](storage.md) section 7.2) |
| Bedrock quota | 0 on the human's account, as pasted; not checked, and Bedrock is not used |
| Anthropic and Voyage rate limits | not recorded in the documents read |
| S3 Vectors indexing service principal `indexing.s3vectors.amazonaws.com` and whether `kms:Decrypt` suffices | "Recalled from memory, UNVERIFIED; human confirms before the first apply (D11)" ([infrastructure.md](infrastructure.md) section 4) |
| Account-wide EBS default encryption in `us-east-2` | to be read by the human before enabling EMR ([infrastructure.md](infrastructure.md) section 10 item 3) |
| EMR AWS-owned bucket list for `us-east-2` | checked against an AWS page in a browser on 2026-11-18, with residual UNVERIFIED parts ([infra/terraform/README.md](../infra/terraform/README.md) "Accepted residuals") |

## 6. What would close the gaps

Not done, listed for the owners. They need current AWS documentation and, for some, a read-only AWS call. They are not agent actions in this phase (the scope of Phase 17 is offline).

1. Owner: infra-engineer or the human architect. Confirm the five items of [storage.md](storage.md) section 9 ("MANUAL ACTION REQUIRED") from current AWS documentation.
2. Owner: infra-engineer. Run the read-only checks listed in [infrastructure.md](infrastructure.md) section 10 item 4 (Neptune engine and family, EMR release label) and record the output.
3. Owner: the human architect. Record the account's EC2 vCPU, EMR and Fargate quotas in a document the agents may cite, without account identifiers.
4. Owner: storage-engineer. If a limit is smaller than a module value, replace the module value ([storage.md](storage.md) section 9).
