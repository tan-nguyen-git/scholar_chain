# ScholarChain REST API reference

Stage S19, documentation-engineer, 2026-11-23, for branch `phase-13` at commit `7c7e0b5`. API path version: `v1`.

Sources: the route table `modules/services/src/main/scala/scholarchain/services/http/RouteTable.scala` (read 2026-11-23), the examples under [`modules/services/src/test/resources/examples/`](../modules/services/src/test/resources/examples/) (the JSON bodies below are copied from those files), and [`docs/services.md`](services.md), which holds the full detail with source line references. This file does not re-derive that detail. Where it states a rule, the section of `docs/services.md` is named.

Checked on 2026-11-23: `jq empty` on all 15 example files printed no error. Not replayed: any live HTTP call (no service was started in this step). The examples are checked by `ContractExamplesSpec` in the services module and by `ServiceExamplesContractSpec` in `tests/contracts`, per [`docs/services.md`](services.md) section 15 (recorded, not re-run here).

## 1. Routes

Quoted from `RouteTable.scala` (`RouteTable.of`). Timeouts are the defaults of `RouteTimeouts.default` as listed in [`docs/services.md`](services.md) section 2.

| Method | Path | Scope | Purpose |
|---|---|---|---|
| GET | `/healthz` | none | Liveness of this process. Calls no dependency |
| GET | `/readyz` | none | Readiness: every probed downstream answers and no circuit breaker is open |
| GET | `/metrics` | read | Prometheus text, in-memory counters |
| POST | `/v1/query` | query | Submit a collaboration question |
| GET | `/v1/jobs/{jobId}` | read | Job state |
| GET | `/v1/jobs/{jobId}/result` | read | Query result of a job |
| GET | `/v1/evidence/{evidenceId}` | read | One evidence item from a persisted bundle |
| GET | `/v1/graph/nodes/{nodeId}` | read | One graph node |
| GET | `/v1/graph/nodes/{nodeId}/neighbors` | read | Coauthor neighbourhood of a researcher node |
| GET | `/v1/explain/{queryId}` | read | The persisted audit of a query |

Route timeouts, in milliseconds ([`docs/services.md`](services.md) section 2): `/readyz` 2,500 for the whole check (1,000 per probe); `/v1/query` is `operations.synchronousDeadlineMs` plus 2,000; job reads 2,000; evidence 3,000; graph node 3,000; neighbours 5,000; explain 3,000. A route that times out answers `504 TIMED_OUT`.

## 2. Authentication and headers

Source: [`docs/services.md`](services.md) section 7 and section 2.

- Scheme: `Authorization: Bearer <token>`. Two static tokens. The query token grants `query` and `read`. The read token grants `read` only.
- Token values come from the environment variables `SC_API_QUERY_TOKEN` and `SC_API_READ_TOKEN`, read at start-up. No value appears in this file or in the repository. A token must be 32 to 512 characters of the RFC 6750 `b64token` alphabet.
- No header, a repeated header, another scheme, or a malformed or unknown token gives `401` with `WWW-Authenticate: Bearer realm="scholarchain"`. A missing scope gives `403`.
- `/healthz` and `/readyz` need no token.
- `POST /v1/query` also needs `Content-Type: application/json`, a `Content-Length` (a chunked body is `411`), a body of at most 16,384 bytes by default, and exactly one `Idempotency-Key` header holding a UUID ([`docs/services.md`](services.md) sections 6 and 8).
- Every response carries `X-Request-Id` and `X-Trace-Id`. A successful replay carries `Idempotent-Replayed: true`. A `202` carries a `Location` header with the job link. A retryable `503` carries `Retry-After: 1`.

## 3. `POST /v1/query`

Request body ([`docs/services.md`](services.md) section 6): `{ "question": "<text>", "mode": "AUTO" | "ASYNC", "constraints": {} }`. `mode` and `constraints` are optional and `mode` defaults to `AUTO`. Any unknown field is `400 VALIDATION_FAILED`. Any known constraint name (`yearFrom`, `yearTo`, `windowId`, `topicTerms`, `institutionTerms`, `venueTerms`, `researcherIds`) is `422 UNSUPPORTED_QUERY_CONSTRAINT`. An empty `constraints` object is accepted.

`AUTO` waits up to the synchronous budget and answers `200`, or answers `202` if the workflow outlasts it. `ASYNC` answers `202` at once.

Request, `query-request.json`:

```json
{
  "question": "How many coauthors does Ada Lovelace have?",
  "mode": "AUTO"
}
```

Request, `query-request-async.json`:

```json
{
  "question": "How many coauthors does Ada Lovelace have?",
  "mode": "ASYNC",
  "constraints": {}
}
```

`202` response, `query-accepted.json`:

```json
{
  "queryId": "qry-6f1c2d3e-4a5b-4c6d-8e7f-9a0b1c2d3e4f",
  "jobId": "job-3c9a1f0e-7b2d-4e5f-9a8b-1c2d3e4f5a6b",
  "state": "ACCEPTED",
  "pollAfterMillis": 500,
  "links": {
    "job": "/v1/jobs/job-3c9a1f0e-7b2d-4e5f-9a8b-1c2d3e4f5a6b",
    "result": "/v1/jobs/job-3c9a1f0e-7b2d-4e5f-9a8b-1c2d3e4f5a6b/result",
    "explain": "/v1/explain/qry-6f1c2d3e-4a5b-4c6d-8e7f-9a0b1c2d3e4f"
  }
}
```

`200` response, `query-response-answered.json` (shortened here; the whole file is 5,456 bytes). Top-level fields in the file, in order: `queryId`, `jobId`, `state`, `outcome`, `answer`, `evidence`, `abstentions`, `abstentionsAvailable`, `identityConfidence`, `notes`, `links`. Each entry of `answer.claims` has `claimId`, `confidence`, `evidenceIds`, `ordinal`, `provenance`, `queryId`, `schemaVersion`, `text`, `uncertainty` and `verificationStatus` (`VERIFIED` and `PARTIALLY_SUPPORTED` appear in the example). Excerpt, copied with the middle removed where marked:

```json
{
  "queryId": "qry-6f1c2d3e-4a5b-4c6d-8e7f-9a0b1c2d3e4f",
  "jobId": "job-3c9a1f0e-7b2d-4e5f-9a8b-1c2d3e4f5a6b",
  "state": "SUCCEEDED",
  "outcome": "ANSWERED",
  "answer": {
    "claims": [
      {
        "claimId": "clm:15b38e646b103d20b7a5ab2326574b6d1541ea10ab4ead7347c0f18f3778cb6b",
        "confidence": 0.95,
        "evidenceIds": [
          "ev:40c9b3d583ebae646832aef7f9dcac49f7d9aca8054fdcb32078f2f4ceff7e67",
          "ev:a4e4f0d39d875278e1d574f191d46aee6f2195819668fb64c41c0a7ec1941cb5"
        ],
        "text": "Josiah Carberry has 1 distinct coauthor in the 2024 to 2025 window.",
        "verificationStatus": "VERIFIED"
      }
    ],
    "evidenceBundleId": "evb:fbd9339e1dd7a742c8282fcbfd5518a15139728bf6937061f626b6250ff6c525"
  },
  "evidence": [
    {
      "evidenceId": "ev:a4e4f0d39d875278e1d574f191d46aee6f2195819668fb64c41c0a7ec1941cb5",
      "href": "/v1/evidence/ev:a4e4f0d39d875278e1d574f191d46aee6f2195819668fb64c41c0a7ec1941cb5"
    }
  ],
  "identityConfidence": {
    "calibration": "UNCALIBRATED",
    "identityPolicyVersion": "er-v1"
  }
}
```

The excerpt keeps one claim, one evidence link and part of `identityConfidence`. It is shortened by this author and is not a complete valid response. Each claim and the answer carry `provenance` with `pipelineRunId`, `transformationId`, `transformationVersion` and `sources` (dataset ID, dataset version, record ID, source), as the full file shows. A query outcome that is not `ANSWERED` (`ABSTAINED_IDENTITY`, `ABSTAINED_EVIDENCE`, `REJECTED_PLAN`) is still a successful job whose result says the query was not answered ([`docs/services.md`](services.md) section 9).

Idempotency ([`docs/services.md`](services.md) section 8): the same key with the same normalized request replays the same job (`Idempotent-Replayed: true`). The same key with another question or another effective mode is `409 IDEMPOTENCY_CONFLICT`. A replay of a key whose job failed is `409 IDEMPOTENCY_KEY_FAILED`, and a retry needs a new key.

## 4. Jobs

`GET /v1/jobs/{jobId}` returns `state` (what a client should act on), `recordedState`, `stage`, timestamps, `deadlineAt`, `overdue`, `error`, a result summary and links. `GET /v1/jobs/{jobId}/result` returns `200` with the query response for a SUCCEEDED job and `202` for an ACCEPTED or RUNNING job. A FAILED job keeps the HTTP status of its error code (`TIMED_OUT` 504, `DOWNSTREAM_UNAVAILABLE` 503, `WORKFLOW_FAILED` 500, `INTERNAL_ERROR` 500; [`docs/services.md`](services.md) section 3.3).

`job-succeeded.json`:

```json
{
  "jobId": "job-3c9a1f0e-7b2d-4e5f-9a8b-1c2d3e4f5a6b",
  "queryId": "qry-6f1c2d3e-4a5b-4c6d-8e7f-9a0b1c2d3e4f",
  "state": "SUCCEEDED",
  "recordedState": "SUCCEEDED",
  "stage": "AUDIT",
  "createdAt": "2026-11-11T09:00:00Z",
  "updatedAt": "2026-11-11T09:00:03Z",
  "deadlineAt": "2026-11-11T09:02:00Z",
  "completedAt": "2026-11-11T09:00:03Z",
  "overdue": false,
  "error": null,
  "result": {
    "outcome": "ANSWERED",
    "evidenceBundleId": "evb:fbd9339e1dd7a742c8282fcbfd5518a15139728bf6937061f626b6250ff6c525",
    "answerHash": "sha256:3c33c9e12bf7c6035f7eb5ea5a20d48d5c5d90d7376fbecc42ea1d6bb5c27b69",
    "answerStored": true,
    "auditStored": true
  },
  "links": {
    "job": "/v1/jobs/job-3c9a1f0e-7b2d-4e5f-9a8b-1c2d3e4f5a6b",
    "result": "/v1/jobs/job-3c9a1f0e-7b2d-4e5f-9a8b-1c2d3e4f5a6b/result",
    "explain": "/v1/explain/qry-6f1c2d3e-4a5b-4c6d-8e7f-9a0b1c2d3e4f"
  }
}
```

A failed-job example is `job-failed-timed-out.json` (not copied here).

## 5. Evidence

`GET /v1/evidence/{evidenceId}` finds the persisted bundles that hold the evidence ID and returns the item from the persisted bundle ([`docs/services.md`](services.md) section 10). With no bundle found the answer is `404 EVIDENCE_NOT_FOUND`. `evidence.json` (a `GRAPH_PATH` item), shortened by removing the `provenance` object and the second `sourceRecords` entry, which the file has. Its remaining fields are as in the file:

```json
{
  "evidenceId": "ev:a4e4f0d39d875278e1d574f191d46aee6f2195819668fb64c41c0a7ec1941cb5",
  "evidenceType": "GRAPH_PATH",
  "anchorId": "orcid:0000-0002-1825-0097",
  "sourceVersion": "graph-v1",
  "contentHash": "sha256:1548af5d654e48cbcdcba8de9a14e615e61011f7b685cbe79d03b6f9038f47bd",
  "score": 0.5,
  "workIds": ["dblp:conf/example/CarberryE24"],
  "graphPath": [
    "orcid:0000-0002-1825-0097",
    "dblp:conf/example/CarberryE24",
    "scr:v1:b2e8e463e64e01efa219441f469328dfd439ebe60f8a0ff20d1a57c7953efc4b"
  ],
  "sourceUris": [
    { "source": "DBLP", "recordId": "conf/example/CarberryE24", "uri": "https://dblp.org/rec/conf/example/CarberryE24" }
  ],
  "bundleId": "evb:fbd9339e1dd7a742c8282fcbfd5518a15139728bf6937061f626b6250ff6c525",
  "queryId": "qry-6f1c2d3e-4a5b-4c6d-8e7f-9a0b1c2d3e4f",
  "bundlesHoldingIt": 1,
  "bundlesTruncated": false
}
```

The file also has `ordinal`, `scoreMeaning`, `textPointer`, `supportingContent`, `supportingContentOmitted`, `sourceRecords` and `provenance` (`pipelineRunId`, `transformationId` `spark.build-graph`).

## 6. Graph exploration

Source: [`docs/services.md`](services.md) section 12. `GET /v1/graph/nodes/{nodeId}` returns one node. `GET /v1/graph/nodes/{nodeId}/neighbors` accepts `windowId` (default the configured window), `depth` (must be 1; more is `422 UNSUPPORTED_GRAPH_REQUEST`), `edgeTypes` (only `COAUTHORED_WITH`), `limit` (default 20, maximum 50) and `cursor`. Only researcher nodes are supported. Ordering is by coauthor ID. The cursor is not signed.

`graph-node.json`:

```json
{
  "nodeId": "orcid:0000-0002-1825-0097",
  "nodeType": "Researcher",
  "properties": {
    "nodeLabel": "Researcher",
    "sourceRunId": "run-1b4e28ba-2fa1-4d3b-a3f5-ef19b5a7633b"
  },
  "neighbors": "/v1/graph/nodes/orcid:0000-0002-1825-0097/neighbors"
}
```

`graph-neighbors.json` has `nodeId`, `windowId` (`range-2015-2025`), `depth`, `edgeTypes`, `limit`, `items` (each with `nodeId`, `edgeType`, `edgeId`, `jointPublicationCount`, `firstCollaborationYear`, `lastCollaborationYear`), `nextCursor` and `scanTruncated`.

Limit recorded in [`docs/services.md`](services.md) section 14 (ASSUMPTION from source, not run): in the local `Main`, the two graph routes would answer `502 DOWNSTREAM_FAILED`, because the local graph store answers only the runtime analysis queries. Whether the deployed task answers them was not recorded.

## 7. Explain

`GET /v1/explain/{queryId}` returns what the persisted audit holds: outcome, timestamps, the validated query plan, stages, prompt and model versions, evidence IDs, score components, counters, per-claim entries with hashes only, the answer hash and provenance ([`docs/services.md`](services.md) section 11). It never returns model text. It does return the question text. An unknown query is `404 QUERY_NOT_FOUND`. Example: `explain.json` (not copied here).

## 8. Operations endpoints

`GET /healthz`, `health.json`: `{ "status": "ok" }`.

`GET /readyz`, ready, `readiness.json`:

```json
{
  "status": "ready",
  "checks": [
    { "name": "graph", "status": "ok", "breaker": "CLOSED" },
    { "name": "query-jobs", "status": "ok", "breaker": "CLOSED" },
    { "name": "language-model", "status": "not-probed", "breaker": "CLOSED" }
  ]
}
```

Not ready is `503` with the typed error fields plus `checks` (`readiness-failure.json`, `code` `NOT_READY`, `retryable` true). The model and embedder are not probed. Repeated `/readyz` calls can open a downstream breaker ([`docs/services.md`](services.md) section 13).

`GET /metrics` (read scope) returns Prometheus text. The metric names are `scholarchain_http_requests_total`, `scholarchain_http_request_duration_ms`, `scholarchain_breaker_state`, `scholarchain_breaker_rejections_total` and `scholarchain_workflow_refusals_total`.

## 9. Errors

Every error body has `code`, `message`, `requestId`, `traceId` and `retryable` (`error.json`):

```json
{
  "code": "IDEMPOTENCY_CONFLICT",
  "message": "this Idempotency-Key was used with a different request; use a new key",
  "requestId": "req-6b1f0c2d9e8a4b7c8d9e0f1a2b3c4d5e",
  "traceId": "4bf92f3577b34da6a3ce929d0e0e4736",
  "retryable": false
}
```

Status mapping, summarised from [`docs/services.md`](services.md) section 3.1, which lists every code with its source line:

| HTTP | Codes |
|---|---|
| 400 | `INVALID_ID`, `INVALID_JSON`, `VALIDATION_FAILED`, `MISSING_IDEMPOTENCY_KEY`, `INVALID_IDEMPOTENCY_KEY`, `MALFORMED_REQUEST`, `INVALID_HEADER` (declared, never emitted per the author of that section) |
| 401, 403 | `UNAUTHENTICATED`, `FORBIDDEN` |
| 404 | `NOT_FOUND`, `JOB_NOT_FOUND`, `EVIDENCE_NOT_FOUND`, `NODE_NOT_FOUND`, `QUERY_NOT_FOUND` |
| 405 | `METHOD_NOT_ALLOWED` |
| 409 | `IDEMPOTENCY_CONFLICT`, `IDEMPOTENCY_KEY_EXPIRED`, `IDEMPOTENCY_KEY_FAILED` |
| 411, 413, 414, 415, 431 | `LENGTH_REQUIRED`, `PAYLOAD_TOO_LARGE`, `URI_TOO_LONG`, `UNSUPPORTED_MEDIA_TYPE`, `HEADER_TOO_LARGE` |
| 422 | `UNSUPPORTED_QUERY_CONSTRAINT`, `UNSUPPORTED_GRAPH_REQUEST` |
| 500 | `INTERNAL_ERROR`, `WORKFLOW_FAILED` |
| 502 | `DOWNSTREAM_FAILED` |
| 503 (retryable) | `DOWNSTREAM_UNAVAILABLE`, `SERVICE_BUSY`, `NOT_READY` |
| 504 (retryable) | `TIMED_OUT` |

## 10. Notes and limits

- Provenance: every claim and evidence item in the examples carries `provenance` back to dataset ID, dataset version, record ID and `pipelineRunId`. The examples are test fixtures, not data from a real run.
- Identity confidence is UNCALIBRATED in every query response ([`docs/services.md`](services.md) section 0).
- The local `Main` wires a deterministic rule model and in-memory stores. The recorded cloud run used a hosted model, per [`docs/cloud-run-2026-11-18.md`](cloud-run-2026-11-18.md).
- Deployment preconditions that are not met (plain HTTP, Pekko HTTP 1.3.0, incomplete vulnerability review): [`docs/services.md`](services.md) section 17.1.
- Machine-readable specification: none. The repository has no OpenAPI or swagger file (`find . -path ./target -prune -o ( -iname "openapi*" -o -iname "swagger*" ) -print` printed nothing on 2026-11-23). The route list above comes from `RouteTable.scala`. This document and the example files are the route reference.
