# Phase 11 review findings

Assembled by the orchestrator on 2026-11-11 from the reviewer and test-engineer reports in `reports/` (nothing here is a new finding). Every finding below came from a read-only code-reviewer pass (passes A to F in `reports/03` to `reports/08`, repair review passes G1 and G2 in `reports/16` and `reports/17`) or from the new adversarial tests (`reports/02`). **All reviewer findings are by reading: the reviewers ran nothing.** "Orchestrator check" means the orchestrator read the cited line or ran a read-only grep (details in `STATE.md`); it does not mean the failure scenario was executed. Severity is the reviewer's grade. Status values: FIXED (code changed, see `repairs.md`), RECORDED AS LIMIT (decision 7 or a later human decision), ESCALATED TO THE HUMAN, OPEN. The full `sbt check` passed after the repairs (`command-output.md`, step i; `reports/20`).

Carried conditions that bind every row: `er-researcher-v1` is untuned and unvalidated, identity confidence is UNCALIBRATED; every test runs on fakes, local clients and the rule-based local model; nothing ran against real AWS (4 AWS-tagged storage tests canceled).

## 1. Findings fixed in Phase 11 (human decision 13: all MAJOR and MEDIUM)

| ID | Sev | Where (file:line at review time) | Failing input | Impact | Owner | Status and rerun evidence |
|---|---|---|---|---|---|---|
| A-1 | MAJOR | `modules/hadoop/.../extract/DblpRecordInputFormat.scala` `readRecord` loop (~235, ~239) | Unclosed `<article>` followed by valid `<inproceedings>` and `<article>` records | The unclosed record swallows the next records (data loss, split-dependent counters) and is unbounded in memory | hadoop-engineer | FIXED (repair d5, `reports/13`). Proving tests `DblpUnclosedRecordAdversarialSpec` (5 + 1 in e2). Check log L258 `hadoop/test` 150 pass; full check L3761 738 pass |
| A-2 | MEDIUM | `entity-resolution/.../matching/Decisions.scala` ~326-329, `Assignments.scala` ~114-128 | Two clusters each asserting one shared ORCID | Both take `orcid:o`, `Assignments.build` throws, whole ER run aborts | entity-resolution-engineer | FIXED (d6, `reports/14`). `DisputedOrcidAndChainedClusterAdversarialSpec` |
| A-3 | MEDIUM | `Decisions.scala` ~280-345, `Blocking.scala` ~100-108 | Common name, oversize block, fallback keys: M2 and M3 never compared but merged via M1 | Single-link chaining, invisible in the confidence | entity-resolution-engineer | PARTLY FIXED, deliberately: chained members are FLAGGED (reason codes, features, counters), NOT prevented. Flag does not reach `ClusterAssignment` (G2-1, limit below) |
| A-4 | MEDIUM | `hadoop/.../runtime/JobMain.scala` ~129-130, `Common.scala` `SourceTypes.ofDataset` | `normalize source=openalex` with no `dataset=`; a misspelled id | Wrong dataset id and version in provenance; unknown id silently becomes DBLP | hadoop-engineer | FIXED (d5). `DatasetArgumentAdversarialSpec`. Open question: `version=` default for other jobs (limit below) |
| B1 | MEDIUM | `storage/.../s3/S3Layout.scala` ~211-218, `vectors/S3VectorsStore.scala` ~340-348 | Two embedding models in one run | Second model's index spec and provenance never stored; `describeIndex` reads the other model's spec | storage-engineer | FIXED with a deliberate narrowing: a spec conflict that differs only in provenance is an accepted no-op (human decision 15). BREAKING for specs under the old key, no fallback. `VectorSpecLoadCountResourceNameAdversarialSpec` |
| B2 | MEDIUM | `storage/.../load/Loaders.scala` ~121-185 | Manifest `recordCount` 100 against 99 or 101 rows | Rows written before the count check; load refused after writes | storage-engineer | FIXED (count checked for every table before the first put). Same spec |
| C2 | MEDIUM | `rag/.../AnswerSynthesis.scala:129` (`omittedEvidence` never read) | Evidence over the context budget | Cut evidence not reported in the answer or audit | rag-engineer | FIXED (gap text and `metricVersions["evidenceOmittedForContextBudget"]`; G1-2: a count stored in a map named for versions, documented) |
| C3 | MEDIUM | `rag/.../CollaborationWorkflow.scala:358-359` | A shown identity-only claim | Query reported ANSWERED with no collaboration fact | rag-engineer | FIXED per human decision 11. `AnswerRuleAndBudgetAdversarialSpec` |
| D1 / D-1 / E1 | MEDIUM | `core/.../validation/Validation.scala:155`; `core/.../config/ScholarChainConfig.scala` ~449, 464, 567-568, 590 | Malformed or duplicate config value (for example an endpoint with user information) | Rejected value repeated in the error, reaches operator stderr | domain-engineer | FIXED in the config layer (value-free messages; shared `Rules.*` unchanged, so record validators still echo). Step-a tests `ConfigOmissionAdversarialSpec` :58, :73 failed, now pass |
| D2 / E3 | MEDIUM | `services/Main.scala:115,163` | Same input via `Main.start` | Echo reached stderr | domain-engineer (source), service-engineer (pass-through) | FIXED as a consequence of D1; optional defence in depth in `Main` NOT done |
| D-3 | MEDIUM | `services/HttpServer.scala:40-41` | Malformed `Authorization` header | Pekko's own WARNING log carries the parser error line (executed control in `PekkoHeaderLoggingAdversarialSpec` observed the header value logged under Pekko defaults) | service-engineer | FIXED (five Pekko parsing keys set off) |
| D3 | LOW (graded) | storage adapters take any resource name | ARN-shaped or endpoint-shaped name | Name reported in `StorageError.resource` | storage-engineer | FIXED for 13 constructions (`LogicalResourceName`); other bucket-taking classes remain a limit |
| D4 / C1 / E4 | LOW (graded) | `rag/.../SemanticContextAgent.scala:174`, `:160`; `GraphGate.scala:84-85` | Throttled vector store, graph read, embedder | SDK exception class (and resource) in the client-facing answer text | rag-engineer | FIXED (fixed phrases with the error kind code) |
| D-4 | LOW | `services/.../QueryRequest.scala:113` | Same key, body with and without `"mode":"AUTO"` | False `409 IDEMPOTENCY_CONFLICT` | service-engineer | FIXED (normalized fingerprint) |

## 2. Findings from the repair review (G1, G2) and the test tightening

| ID | Sev | Finding | Owner | Status |
|---|---|---|---|---|
| G2-1 | MEDIUM | A-2/A-3 flags reach only ER `decisions.jsonl` and counters; `ClusterAssignment`, Spark, storage and the RAG runtime do not see them; `resolutionConfidence` can still be up to 1.0 | entity-resolution-engineer, domain-engineer | RECORDED AS LIMIT by human decision 14 |
| G1-1 | LOW | D3 refuses names with a 12-digit token or `amazonaws`; core config accepts them, so `Main.start` can throw instead of returning an error | domain-engineer or service-engineer | RECORDED AS LIMIT by human decision 16 (forbidden by design; Phase 12 Terraform must avoid such names) |
| G1-2 | LOW | A count is stored in `QueryAudit.metricVersions` | rag-engineer | RECORDED AS LIMIT (documented) |
| G1-3 | LOW | `createIndex` can leave an index with no matching spec if the spec object outlived the index | storage-engineer | RECORDED AS LIMIT |
| G1-4, G2-4 | LOW | Stale docs | documentation-engineer | FIXED (step g) |
| G1-5, G2-2, G2-3 | LOW | Weak or missing positive tests | test-engineer | FIXED in step e2 (`reports/18`); these test changes were NOT reviewed afterwards |
| G2-5 | LOW | Over-cap reject hash identifies the 4 MiB prefix, not the record | hadoop-engineer | RECORDED AS LIMIT (documented) |

## 3. Findings recorded as limits (decision 7) or escalated

| ID | Sev | Finding | Status |
|---|---|---|---|
| F-1 | MAJOR | `.claude/settings.local.json` allows `git apply *`, `python3 -I -` and a `grep -nE` entry beyond the recorded `git add *` (`docs/agents.md` section 10); impact scenario is inferred, not executed | ESCALATED. Human decision 10: "I remove them myself". The orchestrator read the file after the full check and the entries were still present (see `STATE.md`); not edited by any agent |
| F-2, F-3, F-4, F-5, F-7 | LOW | README inconsistencies | FIXED by documentation-engineer in step g |
| F-6 | LOW | STATE stale | FIXED by the orchestrator (and again before the end of the phase) |
| F-8 | LOW | `.gitignore` lacks `*.p12`, `*.pfx`, `*.jks`, `id_rsa*` and similar | RECORDED AS LIMIT (build-engineer) |
| F-C | MAJOR (reviewer's grade while `er-researcher-v1` is unvalidated) | Suffix-less equal DBLP labels accepted at confidence 1.0 | Already a disclosed limit in `docs/entity-resolution.md`; not changed |
| A-5, A-6, A-7 | LOW | Silent drop of empty authors; cohort path vs XML path drift; split-leak in the review queue | RECORDED AS LIMIT |
| B3-B10 | LOW | DynamoDB UNCHANGED count, `ifAbsentOnly` not server-enforced, first-source vector filter, Neptune MERGE race, Spark checkpoints never cleaned (B7, cost), embedding retry without backoff, skip-result reason lost, registry key not one-to-one | RECORDED AS LIMIT |
| C4, C5, C6 | LOW | Planner years not anchored to the question; substring name-copy check; temporal rows carry no graph policy version | RECORDED AS LIMIT |
| D-5, D-6, D-7 | LOW | `StorageError` factories pass `resource` through; `.env*` check is case-sensitive and ignores symlinks; HOCON substitution reaches `SC_API_*` | RECORDED AS LIMIT |
| E2, E5-E9 | LOW | Test coupling and timing notes | E5/E6 fixed by test-engineer in step e; the others recorded |
| Phase 10 limits | various | `docs/services.md` section 17 (Pekko HTTP 1.3.0 parser gaps, vulnerability review incomplete, review #2 MEDIUM-1/2, LOW-1 to LOW-8) | RECORDED AS LIMITS (decision 18 of Phase 10), not changed |

## 4. What the reviewers could not verify

All "fails on the old code" claims except D1, D2, D3 (one test), D4 (observed failing in step a) and D-3 (an executed control) are reasoning only. Nothing was executed against real AWS, Neptune, S3 Vectors, a hosted language model or a full DBLP release; the effect of A-2 and A-3 on the 1k, 10k and 50k cohorts was not measured; the per-`<` lookahead cost of the new DBLP reader was not measured.

## 5. Verdicts recorded

Passes A to F (first review): REQUEST_CHANGES each. Repair review G1: APPROVE (role contract APPROVE WITH FINDINGS). G2: APPROVE (role contract APPROVE WITH FINDINGS). No reviewer wrote production code (the reviewers had Read, Grep and Glob only; orchestrator check: `git status` shows no reviewer-authored file). The post-review test tightening (`reports/18`) and the docs (`reports/19`, and the follow-up in `reports/21` when it returns) were not reviewed by a code-reviewer.
