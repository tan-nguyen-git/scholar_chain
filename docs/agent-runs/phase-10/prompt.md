# Phase 10 work order

Phase: 10 (RESTful microservices over the runtime; there is no S-number for the whole phase in `docs/agents.md` section 6, the work falls under S11 "REST services and runtime composition" owned by service-engineer, with core, storage, build and test support)
Work order file: this file
Prepared by the orchestrator: 2026-11-11, at the end of the Phase 9 session, at the human's request ("write a phase 10 prompt"). It is a DRAFT until the human ratifies it in the Phase 10 session.
Spec work order: `../scholar_chain_spec.md` lines 1576-1659. Related spec text: the runtime agentic query workflow and worked example (lines 2590-2602), the required test inventory (lines 3088-3111), and the grading row for services (search the spec for "service" in the grading section; not re-read when this file was written, UNVERIFIED).

## 0. How to start the Phase 10 session

Start a fresh orchestrator session (rule 9, `docs/agents.md` section 2) and paste:

```text
Read ../scholar_chain_spec.md, docs/agent-runs/phase-09/STATE.md, docs/agent-runs/phase-09/commit.md, docs/runtime-agents.md and docs/agent-runs/phase-10/prompt.md, then run Phase 10 following that prompt. Start with section 4 (step 0), and ask me the section 5 decisions before any implementation.
```

The project is due about **2026-11-24** (see the deadline note in the orchestrator memory). Phase 12 (Terraform, infra-engineer, `infra/terraform/**`) shares no files with Phase 10 and can run in its own session at the same time if the human wants it.

## 1. State at the end of Phase 9 (observed by the orchestrator, 2026-11-11)

- `main` is at `d6c66b3` (phase-09: record human approval of the benchmark suites). The Phase 9 implementation commit is `4038ed1`, its hash record is `a53f965`. Nothing has been pushed. The working tree was clean.
- The last green `sbt check` is the Phase 9 follow-up check: `EXIT=0`, 1391 s, 2026-11-11 13:50 (`target/phase9-logs/check-followup.log`). Eight `Tests:` summaries, 0 failed: 1151, 150, 104, 67, 278 (4 canceled, AWS-tagged), 237, 598, 43. The project-to-count mapping is inferred (the log does not label projects). `.claude/.last-test-run` is dated 13:50.
- **`modules/services` has no source files** (observed with `find`, 2026-11-11). The sbt project `services` exists in `build.sbt` (line 296): it depends on core, storage and rag, declares only `slf4j-api` and `logback-classic` (Runtime) plus the Hadoop runtime jar and the assembly settings. **No HTTP framework, JSON-over-HTTP library or test client is declared.** `sbt dockerLocal` builds `scholarchain-services:local` from `packaging/`.
- **What Phase 9 delivered that Phase 10 builds on** (`docs/runtime-agents.md` is the report):
  - `CollaborationWorkflow(ports: RuntimePorts, config: RuntimeConfig, llm: LlmPort, clock)` in `modules/rag/.../runtime/`, with `run(queryId, question): Either[String, WorkflowResult]`. `WorkflowResult` carries the outcome, plan, resolutions (with abstention candidates), evidence package, semantic outcome, draft, verification, `answer: Option[AnswerResponse]`, `audit: QueryAudit`, `auditWrite`, the graph calls and a failure. It is a library object; the composition root is services.
  - Core ports: `GraphStorePort` (read-only named queries, now with the eight Phase 9 additions), `VectorStorePort`, `LlmPort`, `ResearcherDirectoryPort`, `EmbeddingPort`, `ObjectStorePort`, the `OperationalStorePort` family (`QuerySessionStore`, `EvidenceBundleStore`, `RunLedgerStore`, `EntityLinkCacheStore`, `ArtifactRegistryStore`).
  - Local adapters: `LocalAnalyticsGraphStore`, `LocalResearcherDirectory`, `LocalRuleModel` (deterministic keyword rules, not a language model), `LocalHashEmbedder`; Neptune and S3 Vectors adapters verified against in-memory fakes only.
  - Core records for the API surface: `QueryPlan`, `EvidenceBundle`, `EvidenceItem`, `AnswerResponse`, `AnswerClaim`, `QueryAudit`, `VerificationReport`, `PromptVersionRecord`. The audit stores the bundle first, then the `QueryAudit` object; `AuditWrite.auditPersisted` says whether it landed.
- **What does NOT exist yet (observed by listing and grep, 2026-11-11); Phase 10 must create or decide each:**
  - **Any HTTP code, route, server, request or response model, error model, trace or request id handling, idempotency record, job record or job store, authentication, circuit breaker, health or metrics endpoint.** Core has `QuerySessionStore` for sessions; whether it can hold a job state, an idempotency key and a result link is UNVERIFIED (read `Runtime.scala` and `OperationalStorePort.scala` first).
  - **No evidence lookup by evidence id through a port.** `EvidenceBundleStore.byBundleId` exists; the spec's `GET /v1/evidence/{evidenceId}` needs a way from an evidence id to its item (via the bundle, or a graph `EVIDENCE_LOOKUP` template). Decide in step 0.
  - **No composition root.** `textPointerBuckets` in `RuntimeConfig` defaults to empty (fail closed); the services composition root must set it, or semantic text pointers are refused.
  - **No real language model.** The runtime uses the deterministic local scripted model; a Bedrock call is a later cloud step (Phase 9 decision 1).

## 2. Carried conditions that bind every Phase 10 number and claim

- `er-researcher-v1` is untuned and unvalidated; identity confidence is UNCALIBRATED and the API must keep saying so wherever it shows a confidence.
- Phase 9 deviation L3 (human-accepted): a fully verified claim shown only in part is persisted as VERIFIED and KEPT; the answer carries the WEAKENED note. The `explain` endpoint must not claim more than the persisted audit holds: the per-claim report and draft are **not persisted** (review finding N2), and the audit holds an answer hash and status counts, not claim text. Do not promise per-claim re-verification in the API.
- The local rule model and hash embedder show no real-model or semantic quality. Benchmark numbers (known graph GRAPH 39/39, DBLP GRAPH 14/14, semantic precision 44/86) are plumbing evidence only.
- Scheduled, not done: prompt 1.2.0 with an evaluation; review #4 findings L1, L2, L4, L5, I1; core change to persist WEAKENED and a rendered-text hash (N1/N2/L3); F8; F9 (unbounded `SHORTEST_COAUTHOR_PATH` traversal, unverified on real Neptune; a services timeout must bound it); a loader for `RuntimeProjection` labels.
- `FakeNeptunedataClient` lacks `SHORTEST_COAUTHOR_PATH`; tests use a BFS stand-in. Real-Neptune statement text is unverified.
- **Unconfirmed before any cloud use:** the S3 Vectors filter wire form and limits (human-manual check). The approved-script and approved-environment registry (`docs/agents.md` section 8) is EMPTY and no Terraform exists. Phase 10 is local only: no deploy, no AWS call.

## 3. Scope (spec lines 1576-1659)

**Required services (service-engineer, `modules/services/**`):**
1. Query API: `POST /v1/query`; validate; create the query id and an idempotency record; start the synchronous or asynchronous Graph-RAG workflow; return the answer or a job reference.
2. Jobs API: `GET /v1/jobs/{jobId}`, `GET /v1/jobs/{jobId}/result`; state, timestamps, stage, errors, result link.
3. Evidence API: `GET /v1/evidence/{evidenceId}`; provenance, source record, source URI, graph path or text pointer, compact supporting content.
4. Graph exploration API: `GET /v1/graph/nodes/{nodeId}`, `GET /v1/graph/nodes/{nodeId}/neighbors`; bounded depth, edge types, result count and timeout.
5. Explain and audit API: `GET /v1/explain/{queryId}`; QueryPlan, stages executed, prompt versions, model versions, evidence ids, score components, counters, verification status; never hidden chain-of-thought.
6. Operations: `GET /healthz`, `GET /readyz`, `GET /metrics` when the deployment model permits it.

**Required HTTP behaviour:** JSON contracts; path-based versioning; request ids and trace ids; `Idempotency-Key` on POST; pagination or cursoring for neighbourhoods; timeouts, bounded retries, circuit breakers; a typed error model; authentication and authorization appropriate to the course deployment; no secrets or raw credentials in responses or logs; thin routes (application logic in services and ports).

**Required tests (spec lines 1640-1650):** successful synchronous query; asynchronous path; invalid JSON; unsupported query constraint; missing evidence; idempotent repeated request; timeout and downstream failure; unauthorized request; health vs readiness distinction; full query-to-evidence lifecycle with fakes.

**Spec run line:** "Run sbt check." **Report:** route table, status-code mapping, timeout policy, dependency graph, authentication method, exact test counts.

### Gate (spec lines 1654-1659)

- Routes do not embed retrieval algorithms.
- Error responses include trace ids.
- Health checks do not expose secrets.
- Request and response examples match contract tests.
- At least one end-to-end API test reaches an evidence-backed answer using bounded fixtures.
- Code review returns APPROVE; `sbt check` passes (CLAUDE.md definition of done), every behaviour change has feature tests, reports use the required contract, reviewer verdicts are recorded.

## 4. Step 0: carried work, before any Phase 10 implementation

1. **Check the working tree** with `git status --short` and `git log --oneline -5` and report it. Confirm no sbt JVM runs: `ps -axo pid,command | grep "[j]ava.*sbt"`. Confirm `.claude/.last-test-run` is newer than every source file.
2. **Read the contracts the API sits on** (`modules/core/.../model/Runtime.scala`, `RuntimeAgents.scala`, `ports/OperationalStorePort.scala`, `ports/GraphStorePort.scala`, `ports/GraphQueries.scala`) and report whether a job, an idempotency key and an evidence-id lookup can be expressed with them (the answer decides decisions 3 and 4 below).
3. **Optional constitutional diff (factory-engineer):** the deferred guard follow-up (F1-F4, `>&word`, review-07 docs findings 1-4). Still needs its own review, human ratification, a commit and a session restart. Decision 9 asks whether to do it now or defer again.

## 5. Decisions the human must give before implementation

The orchestrator asks these first and records the answers verbatim in `STATE.md`, as in Phases 7 to 9. Each has a recommendation.

1. **HTTP stack.** `services` declares no HTTP library. Options: **(a)** a small, mainstream Scala 3 server (for example http4s or Pekko HTTP, with a JSON codec) plus its in-process test client; **(b)** the JDK's built-in `com.sun.net.httpserver` with hand-written routing (no new dependency, but more code and no circuit breaker library). Adding a dependency is build-engineer (`build.sbt`) plus dependency-updater (the ledger) work, needs a vulnerability review, and must keep the assembly and the Hadoop-free container working. Recommended: (a), with the exact library and version chosen by build-engineer from the dependency ledger rules and approved here. The agent must not guess versions.
2. **Authentication and authorization for the course deployment.** Options: **(a)** a static API key or bearer token read from an environment variable name (value only from AWS Secrets Manager at deploy time; a non-secret placeholder locally), with two scopes (read, query); **(b)** Cognito/JWT. Recommended: (a). Never a secret value in a file, log or response.
3. **Job and idempotency state.** **(a)** New core records and ports (domain-engineer): a `QueryJob` record (state, stage, timestamps, result pointer, error) and an idempotency record, backed by the existing `QuerySessionStore` or a new operational table; storage-engineer adds the local and DynamoDB-shaped adapter. **(b)** Keep jobs and idempotency inside `modules/services` with an in-memory store only (no durability). Recommended: (a) if step 0 item 2 shows `QuerySession` cannot carry them, otherwise reuse it; (b) is acceptable only if the human accepts non-durable jobs and an explicit known limit in the report.
4. **Evidence lookup.** **(a)** Resolve an evidence id through the persisted `EvidenceBundle` (needs the id-to-bundle link; may need a core field or an index record); **(b)** add an `EVIDENCE_LOOKUP` graph template (a core `GraphQueryName` change, with a storage template and fake support). Recommended: decide from step 0 item 2; prefer (a) because audits already persist the bundle.
5. **Synchronous vs asynchronous query.** The local workflow is fast; the real one will not be. Recommended: synchronous below a configured time budget, otherwise a job (202 with a job reference), with the budget in configuration.
6. **Close L3/N1 now?** The core change to persist WEAKENED and a rendered-text hash touches the wire format and needs a schema-version decision. Recommended: do it first in this phase (it fixes what `explain` can truthfully say), as its own small domain-engineer, rag-engineer, test-engineer step inside the one full check, or defer it again and document the limit in the API.
7. **Circuit breaker and retry policy.** Recommended: a small in-module breaker (closed, open, half-open) around each downstream port call, bounded retries only for idempotent reads, a per-route timeout table, and the timeouts reported in the route table.
8. **S3 Vectors limits and filter wire form.** Same as Phase 8 decision 6 and Phase 9 decision 7: the human confirms manually before any cloud write. Phase 10 stays local.
9. **Guard follow-up diff now or later** (step 0 item 3). Recommended: defer, the deadline is tight.
10. **Parallel Phase 12.** Run Terraform authoring in its own session at the same time? Recommended: yes if the human has a second session free; it shares no files.

## 6. Routing (one owner per artifact, `docs/agents.md` section 3)

| Step | Owner | Deliverable |
|---|---|---|
| 0 | orchestrator / human / factory-engineer (optional) | Section 4. |
| a | build-engineer, then dependency-updater (ledger) | Only if decision 1 adds a library: `build.sbt` dependency lines and the ledger version values, `sbt services/test` compiles; vulnerability review. Skip if no dependency is added. |
| b | domain-engineer | `modules/core`: job and idempotency records and ports (decision 3), error and trace-id contracts shared across modules if any, the evidence lookup contract (decision 4), the L3/N1 change if decision 6 says now; goldens and module contract tests. |
| c | storage-engineer | `modules/storage`: local and DynamoDB-shaped adapters for the new ports (job, idempotency, evidence index if any); `sbt storage/test`. |
| d | rag-engineer | Only if decision 6 says now: persist the real shown action and the rendered-text hash; `sbt rag/test`. |
| e | service-engineer | `modules/services`: routes (thin), request and response models, typed error model with trace ids, auth, idempotency, job handling, graph exploration with bounds and cursors, explain/audit mapping, health/readiness/metrics, the composition root (sets `textPointerBuckets`, wires local adapters, the scripted model and, later, the real ones), circuit breaker and timeouts; API feature tests; `sbt services/test`. No retrieval algorithm in a route. |
| f | test-engineer | `tests/`: the ten required tests through the HTTP surface with fakes, request and response example contract tests, an end-to-end test from `POST /v1/query` to `GET /v1/evidence/...` on the known graph, adversarial HTTP tests (oversized body, bad ids, path traversal in ids, header injection, missing or wrong credentials, error bodies leaking internals); cross-module contracts. |
| g | code-reviewer | An independent read-only verdict on core, storage, services and tests; then a fresh re-review of every fix. |
| h | documentation-engineer | `docs/services.md`: route table, status-code mapping, timeout policy, dependency graph, authentication method, exact test counts, known limits, request and response examples. Docs only; no source edits after the green check. |
| i | test-engineer (last owner) | The ONE full `sbt check` (section 7), after the reviews and after formatting is confirmed. |

service-engineer must not implement storage adapters, agents or Hadoop or Spark algorithms; `services` is the only composition root (`CLAUDE.md`).

## 7. Operating rules (from Phases 7 to 9; put them in every work order)

`docs/agents.md` section 16 binds every agent. In short:
1. **One full `sbt check` per phase**, by the last owner. Owners run only `sbt <project>/test`. If the full check fails: the owner fixes it, code-reviewer reviews the fix, one more full run; if that also fails, stop and ask the human.
2. **Never two sbt JVMs.** Check with `ps -axo pid,command | grep "[j]ava.*sbt"`. A java process whose parent is the sbt JVM is a forked test JVM.
3. **Long sbt runs** use a launch script written with the Write tool, run under `nohup`, logging to the literal absolute path `target/phase10-logs/<name>.log` with a final `EXIT=<code>` line, then polled with until-loops (a foreground `sleep` is refused). Do not log to the scratchpad.
4. **A hook block is evidence.** Never rephrase, restructure or use another tool to reach the blocked result; report it verbatim and stop on that path.
5. **Stop-hook loop.** While a subagent holds sbt, do not start a competing sbt, and do not repeat status messages every turn; wait for the report.
6. **SubagentStop stays strict** (16.6): an owner that changes Scala and runs only its project test records the expected stale-marker block.
7. Use a fresh agent per step, pointed at `docs/agent-runs/phase-10/STATE.md`, which the orchestrator maintains. Use Opus for code and review.

**Lessons from Phases 8 and 9 to put in every brief:**
- **Format before the check.** Every owner who writes Scala runs `sbt <project>/scalafmtCheck` and `<project>/Test/scalafmtCheck`, formats its files with `<project>/scalafmtOnly <absolute path>` (never the root-scoped task), and shows no "isn't formatted properly" line. The `tests/` project needs `crossModuleTests/scalafmtCheck` and `crossModuleTests/Test/scalafmtCheck`.
- **Edit with the Edit tool only.** No `sed`, python or perl rewrites of source (they skip the formatter hook; one such rewrite in Phase 9 was flagged as a breach). Guard S1 blocks commands whose text mentions words like `.env`, `.key`, `credentials`; keep audit greps free of those words. Do not delete files with `rm`: a deleted untracked file is not restorable; move it aside or ask.
- **No `$VAR` write targets**; literal absolute paths only; no optional backup steps in a brief.
- **Review before the single full check, and do not edit any source after it passes** (a source edit, even a two-line test assertion, makes `.claude/.last-test-run` stale and costs a second full check of about 24 minutes; the Phase 9 approval edit did).
- **Design for the reviewer's usual findings.** Shown or returned text must come from verified data, never be cut mid-sentence or mid-id; every error body and log line must be free of secrets and internals; every number or path in a response needs its evidence ids; derive expected values in tests independently of the production code (review finding L4).
- **Order matters across modules.** A core signature change breaks storage, rag, services and tests until each owner updates its call sites; sequence core, storage, rag, services, tests and run one sbt at a time.
- The orchestrator reads each log tail itself (`Tests:` and `EXIT=` lines) before recording a step as done, and writes the result in `STATE.md`. It does not tick `human-decision.md` and does not flip statuses in files the human owns without permission.

## 8. Hard limits

- **No cloud.** No AWS resource, no deploy, no paid model call, no real credentials in any session. A server started in a test binds to localhost only and is stopped by the test.
- **Constitutional files** (`CLAUDE.md`, `docs/agents.md`, `.claude/**`, `.mcp.json`) change only through factory-engineer and human ratification.
- **No destructive data operation.**
- **No secret value** in any file, log, report, prompt, response body or header. Use environment-variable names and logical resource names only. Authentication material in tests is a generated test value kept in the test fixtures, never a real credential.
- Request text, headers, path segments and query strings are untrusted data. No request value may become query text, a bucket name, a file path, a shell or AWS operation, or a log-format string; ids are validated against the stable-identifier grammar from core before use.
- Record only commands actually run, with their real outcomes. Separate observed output from assumptions. Report failures.
- **No commit or push** unless the human asks in that session. `human-decision.md` and `commit.md` belong to the human; the orchestrator prepares a blank decision form at phase start and writes `commit.md` only after the human approves.
