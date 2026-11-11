# Phase 9 work order

Phase: 9 (runtime collaboration-analysis agents; there is no S-number for it in `docs/agents.md` section 6, the work falls under S10 "Runtime reasoning" owned by rag-engineer, with core, storage and test support)
Work order file: this file
Prepared by the orchestrator: 2026-11-10, at the end of the Phase 8 session, at the human's request ("rewrite the prompt for phase 9, read ../scholar_chain_spec read phase 7 phase 8 structure document everything")
Spec work order: `../scholar_chain_spec.md` lines 1484-1575. Related spec text:
- "Runtime agentic query workflow" and the worked example, lines 2590-2602; line 2386 ("the deterministic graph services are authoritative for counts, path hops, components, communities, and bridge metrics").
- "S3 Vectors design", lines 2295-2328.
- Dataset scope, line 465: at least 30 benchmark questions; evaluation data rules, lines 2128-2140.
- Required test inventory, lines 3088-3111 (RAG structured-output, prompt-injection and claim-verification tests are named there).
- Grading rows, line 3037 (runtime agentic analysis, 2.0 points) and line 3063 ("claim verifier absent or ceremonial: up to 1.5 points lost").

## 0. How to start the Phase 9 session

Start a fresh orchestrator session (rule 9, `docs/agents.md` section 2) and paste:

```text
Read ../scholar_chain_spec.md, docs/agent-runs/phase-08/STATE.md, docs/agent-runs/phase-08/commit.md and docs/agent-runs/phase-09/prompt.md, then run Phase 9 following that prompt. Start with section 4 (step 0), and ask me the section 5 decisions before any implementation.
```

The project is due about **2026-11-24**. The plan gives Phases 8 and 9 days 2-4. Phase 8 ran past its day. Phase 12 (Terraform, infra-engineer, `infra/terraform/**`) shares no files with Phase 9 and can run in its own session at the same time if the human wants it. Phase 10 (services) needs Phase 9's contracts.

## 1. State at the end of Phase 8 (observed by the orchestrator, 2026-11-10)

- `main` is at `286d3f5` (phase-08: record commit hash). The Phase 8 implementation commit is `5bce742`. Step 0 of Phase 8 is `b257fda`. Nothing has been pushed.
- **One uncommitted change:** `docs/agent-runs/phase-08/human-decision.md`. The human filled in the signature line (`Nov-10-2026`). The orchestrator did not touch it. The human decides whether to commit it.
- The last green `sbt check` is check #2 of Phase 8: `EXIT=0`, 1292 s, 2026-11-10 21:52. Eight `Tests:` summaries, 0 failed: 1045, 150, 104, 67, 232 (4 canceled, the AWS integration tests), 95, 468, 43. The project-to-count mapping is inferred. `services` printed no test line. Check #1 failed at scalafmtCheck only. `.claude/.last-test-run` is dated 21:52.
- **What Phase 8 delivered that Phase 9 builds on** (all read in this session unless marked):
  - core records already shaped for the runtime (`modules/core/.../model/Runtime.scala`): `EvidenceItem` (line 228), `EvidenceBundle` (379), `QueryConstraints` (435), `QueryPlan` (470), `AnswerClaim` (517), `AnswerResponse` (608). `QueryOperation` has 11 values in `Enums.scala` (COAUTHOR_BREADTH, MAX_TEAM_SIZE, DIRECT_COLLABORATION, SHORTEST_PATH, COMPONENTS, COMMUNITIES, BRIDGE_RESEARCHERS, TEMPORAL_CHANGE, TOPICS, INSTITUTIONS, EVIDENCE_LOOKUP).
  - core ports: `GraphStorePort` (read-only named queries, `GraphQueryName`), `VectorStorePort.query`, `OperationalStorePort` family (`QuerySessionStore`, `EvidenceBundleStore`, `RunLedgerStore`, `EntityLinkCacheStore`, `ArtifactRegistryStore`), `ObjectStorePort`, `EmbeddingPort`.
  - rag (`modules/rag/.../embedding/*`): summary renderer, chunker, `LocalHashEmbedder` (`local-hash.v1-d1024`), work builder, runner, `ContextProducer` (semantic context with the "exact facts are not answered from similarity" notice).
  - storage: `NeptuneGraphStore`, `S3VectorsStore`, the DynamoDB serving table, the embedding queue/text store/registry/ingestion driver; all verified against in-memory fakes only.
  - The fresh DBLP 1k export: `target/phase8-spark/dblp-1000/analytics/v1/`, run `run-8d1e2f3a-0301-4000-8000-000000000301`; 1,062 semantic rows (researcher profile 120, community 886, collaboration path 36, work 20; topic 0). It is git-ignored.
  - `docs/embeddings.md` describes Phase 8; `docs/storage.md`, `docs/entity-resolution.md`, `docs/spark-jobs.md` describe earlier phases.
- **What does NOT exist yet (observed by grep and listing, 2026-11-10); Phase 9 must create or decide each:**
  - **No text-generation (LLM) port in core, rag or storage.** A `ModelPort` exists only inside `modules/entity-resolution` for pair adjudication (`docs/entity-resolution.md` section on adjudication: stubs `AbstainStubModel`, `ScriptedStubModel`, `ReplayOnlyModel`; no network call anywhere). rag may not depend on entity-resolution, and that port is shaped for adjudication, not for general structured output.
  - **No `prompts/` directory** and no prompt or JSON-schema versioning. The ownership map assigns `prompts/**` to rag-engineer.
  - **No name-to-researcher lookup.** The serving table is keyed by `researcherId` (`docs/storage.md`), and the graph port has `RESEARCHER_BY_ID` only. The ResearcherResolverAgent cannot resolve a typed name through any existing port.
  - **The eight named graph queries are too few.** `GraphQueryName` today: NODE_BY_ID, EDGE_BY_ID, RESEARCHER_BY_ID, COAUTHORS_OF_RESEARCHER, COAUTHOR_EDGE_BETWEEN, SHORTEST_COAUTHOR_PATH, WORKS_SUPPORTING_COAUTHOR_EDGE, RESEARCHER_METRICS_BY_ID. There is nothing for ranking researchers by a metric, community membership or summaries, cross-community edges, bridge ranking, component lookup, or temporal comparison. Adding a query is a core change with a reviewed diff (the enum's own doc says so), plus an adapter template in storage.
  - **No runtime agent code** and **no benchmark-question suite** (the spec wants at least 30 versioned questions with relevance labels).
  - Spec/core naming mismatch: the spec's ClaimVerificationAgent returns `VERIFIED, PARTIALLY_SUPPORTED, UNSUPPORTED, or CONFLICTING`; core's `VerificationStatus` has `VERIFIED, PARTIALLY_SUPPORTED, UNSUPPORTED, CONTRADICTED, NOT_CHECKED`. See decision 2.

## 2. Carried conditions that bind every Phase 9 number

- `er-researcher-v1` is untuned and unvalidated, with no gold labels. Phase 5 finding F-C is open. Under the default `stub-abstain` adjudication, 55% of a bounded 10k run stayed UNRESOLVED (agent-reported, `docs/entity-resolution.md`). A `resolutionConfidence` of 1.0 may mean a mention nobody merged; a mention with no assignment is 0.0 in Spark. The resolver must treat identity confidence as uncalibrated and must not present it as a probability.
- No embedding or neighbour result is validated identity truth. The Phase 8 smoke tests prove plumbing, not semantic quality (the embedder is a feature-hashing bag of words).
- `j09-export:<run>` is snapshot-level provenance, not a resolvable source record. No output row carries the entity-resolution run id.
- Phase 6 runs 0003-0009 carry stale `COAUTHORED_WITH` ids and must not be used.
- **Unconfirmed before any cloud use:** the S3 Vectors filter wire form and service limits (decision 6 of Phase 8; the human confirms manually). Vector metadata filter operators in `VectorMetadataCodec.encodeFilter` are from memory (`docs/storage.md` line 277).
- The approved-script and approved-environment registry (`docs/agents.md` section 8) is EMPTY and no Terraform exists. No AWS write is possible through the approved path. Phase 9 is local only.
- Open Phase 8 items that touch Phase 9: instructor approval of the ~1,062-unit corpus is not recorded; reviewer finding 8 (stale vectors after a rag template change: retrieval should filter on `templateVersion`); decision 18's cloud realisation (no "current model" pointer) decides which bucket retrieval reads.

## 3. Scope (spec lines 1484-1575)

**Required runtime agents or stages (rag-engineer, `modules/rag/**` and `prompts/**`):**
1. QueryPlannerAgent: question -> typed `QueryPlan`; allowlisted operations only; never arbitrary Cypher or AWS operations from user text.
2. ResearcherResolverAgent: names -> canonical researcher IDs from the entity-resolution outputs; multiple candidates when ambiguous (source identifiers, affiliations, coauthor context, confidence); abstain rather than silently choose.
3. CollaborationMetricsAgent: Spark-computed metrics (publication count, distinct coauthors, total occurrences, average and maximum team size, weighted degree, component, community, bridge measure, coreness, time window) with metric version and run ID.
4. PathFinderAgent: bounded parameterized Neptune templates for direct collaborators and shortest paths; ids, edge weights, supporting publication IDs, years, provenance per hop; depth, result-count and timeout limits.
5. CommunityAnalystAgent: membership, size, cross-community edges, bridge metrics, neighbouring communities; separates high direct degree from structural bridge importance.
6. SemanticContextAgent: S3 Vectors indexes for profiles, communities, abstracts, topics, paths; scores and source pointers; similarity is never proof of an edge or a number.
7. EvidenceBuilderAgent: bounded `EvidenceBundle`; graph evidence kept separate from semantic context.
8. AnswerSynthesisAgent: concise analysis from the bundle; typed `AnswerClaim` records; every material claim cites evidence IDs; states uncertainty and missing evidence; explains breadth vs intensity vs team size vs connectivity vs bridge importance.
9. ClaimVerificationAgent: checks cited evidence exists and every identity, title, count, team-size claim, path hop, community claim, bridge score, window and number against the bundle; returns a status per claim.
10. Audit stage: persist QueryPlan, resolved researcher IDs, evidence IDs, metric versions, graph-run ID, prompt and model versions, token counts where available, latency, verification result, answer hash.

**Required controls:** version every prompt and JSON schema; validate every model output before use; bounded retry of malformed structured output; treat retrieved text as untrusted data, not instructions; context and token budgets; abstain when identity or evidence is insufficient; never expose hidden chain-of-thought.

**No universal ranking formula** (spec line 1564): distinct coauthors rank by `C_r`; strongest repeated collaboration uses the documented weighted measure; bridge researchers use the selected bridge metric; a composite score needs explicit components, normalization, weights, missing-data behaviour and a reason.

**Spec run line:** "Run sbt check and the benchmark-query suite." **Report:** prompt versions, schemas, allowed plan operations, identity-resolution behaviour, graph query templates, verification rules, abstention behaviour, benchmark results, known failure modes.

### Gate (spec lines 1566-1574)

- User text cannot become arbitrary database code.
- Ambiguous researcher names do not silently resolve to one identity.
- Every numerical and path claim has evidence IDs.
- Unsupported claims are removed, weakened, or explicitly labelled.
- Prompt injection tests pass.
- Deterministic graph retrieval and semantic retrieval are evaluated separately.
- Code review returns APPROVE.
- `sbt check` passes (CLAUDE.md definition of done), every behaviour change has feature tests, owners' reports use the required contract, reviewer verdicts are recorded.

## 4. Step 0: carried work, before any Phase 9 implementation

1. **Housekeeping (orchestrator + human):** the human decides whether to commit the uncommitted signature line in `docs/agent-runs/phase-08/human-decision.md`; the human judges the Phase 8 rule 16.4 episodes and decision 20 recorded there. These do not block step 0 but should not be left open without a decision.
2. **Optional constitutional diff (factory-engineer):** the scheduled guard follow-up (F1-F4, `>&word`, review-07 docs findings 1-4; `docs/agents.md` sections 13-14). It needs its own review, human ratification, a commit and a session restart, which is expensive against the deadline. Decision 8 asks the human whether to run it now or defer it again.
3. **Optional storage comment fix:** `EmbeddingRunLedger.scala:34` says a ledger row is "written once (revision 1)" while a FAILED row can be superseded. Comment only. Do it together with other storage edits in step b, not alone: any source edit makes the test marker stale.
4. **Check the working tree** with `git status --short` and `git log --oneline -5` and report it. Confirm no sbt JVM runs: `ps -axo pid,command | grep "[j]ava.*sbt"`.

## 5. Decisions the human must give before implementation

The orchestrator asks these first and records the answers verbatim in `STATE.md`, as in Phases 7 and 8. Each has a recommendation.

1. **Language-model backend for the runtime agents.** Core has no text-generation port.
   - **(a)** A new core `LlmPort` (structured JSON in, JSON text out, with model id, version and token counts) with a deterministic local scripted/replay model, no network. This keeps every gate testable locally and mirrors Phase 8 decision 1. Recommended.
   - **(b)** A Bedrock model now. The spec allows "Amazon Bedrock or an instructor-approved model endpoint". It needs the SDK module, credentials, cost approval and an approved environment, none of which exist.
   - The planner, answer synthesis and verifier then run deterministically in tests; a real model call is a later cloud step.
2. **Verification status vocabulary.** Spec: `VERIFIED, PARTIALLY_SUPPORTED, UNSUPPORTED, CONFLICTING`. Core: `... CONTRADICTED, NOT_CHECKED`. Choose: keep core's `CONTRADICTED` and document `CONFLICTING` as its spec name (no wire change); or rename (breaking change to goldens). Recommended: keep `CONTRADICTED`, document the mapping, and record it as a ratified deviation.
3. **Researcher-name lookup.** The resolver needs name -> candidates. Options: **(a)** a new core `ResearcherDirectoryPort` implemented in storage over the loaded canonical researchers (local in-memory/fixture from the export now; a DynamoDB GSI or a graph query later, which is an infra item); **(b)** a new named graph query `RESEARCHERS_BY_NAME_TERM`. Recommended: (a), with the cloud realisation recorded as a scheduled item.
4. **Graph query templates to add.** Approve a reviewed core `GraphQueryName` extension (and matching storage templates and fake support) for at least: ranking researchers by a metric in a window with a limit; community members and community summary; cross-community edges; bridge ranking; component lookup; temporal comparison of metrics across windows. Every one parameterized, bounded, read-only. Recommended: approve, with each query listed in the report and reviewed by code-reviewer.
5. **Benchmark suite ownership and shape.** The spec wants at least 30 versioned questions with relevance labels, covering coauthor breadth, maximum team size, direct collaboration, shortest paths, components, communities, bridge researchers, temporal change, topics, institutions and evidence, and says evaluation data must not be generated by the same prompt that produces the answers without independent review. `tests/**` is test-engineer's; `experiments/**` is experiment-engineer's. Recommended: test-engineer owns the question set and labels under `tests/` (hand-checkable against the Phase 6 known-graph fixture and the DBLP 1k export), reviewed independently; rag-engineer owns only the runner hook. Say whether the human or the instructor must approve the questions.
6. **Identity abstention policy.** Because `er-researcher-v1` is uncalibrated, choose how the resolver abstains: always return all candidates above a similarity floor and abstain when more than one exceeds it; use no numeric confidence threshold for auto-selection. Recommended: that rule, with the confidence shown as "uncalibrated" in the evidence.
7. **S3 Vectors limits and filter wire form.** Same as Phase 8 decision 6: the human confirms manually before any cloud write. Phase 9 stays local.
8. **Guard follow-up diff now or later** (step 0 item 2). Recommended: defer, the deadline is tight.
9. **Parallel Phase 12.** Run Terraform authoring in its own session at the same time? Recommended: yes if the human has a second session free, since it shares no files.

## 6. Routing (one owner per artifact, `docs/agents.md` section 3)

| Step | Owner | Deliverable |
|---|---|---|
| 0 | orchestrator / human / factory-engineer (optional) | Section 4. |
| a | domain-engineer | `modules/core`: `LlmPort` and its output-validation helpers (decision 1); runtime contracts that are missing (planner/resolver/verifier result records such as a resolution outcome with candidates, a verification report, a prompt and schema version record, an audit record shape if `QuerySession` plus `EvidenceBundle` are not enough); `ResearcherDirectoryPort` (decision 3); the approved `GraphQueryName` additions (decision 4); golden files and module contract tests. |
| b | storage-engineer | `modules/storage`: Neptune templates and local-fake support for the new queries; the researcher directory over the canonical researchers (local); optional comment fix; `sbt storage/test`. |
| c | rag-engineer | `modules/rag`, `prompts/`: the ten agents/stages; the deterministic scripted model; prompt and JSON-schema versioning; allowlisted plan operations; bounded structured-output retry; injection defences; token/context budgets; abstention; claim verification; the audit stage through core ports. No storage or spark import. |
| d | test-engineer | `tests/`: the benchmark suite and runner wiring (decision 5); prompt-injection tests; claim-verification tests (including one unsupported claim); abstention and ambiguity tests; a bounded end-to-end fixture from question to verified answer on the Phase 6 known graph and on the DBLP 1k export, run through core ports with the storage fakes; deterministic-vs-semantic evaluated separately; cross-module contracts. |
| e | code-reviewer | An independent read-only verdict on core, storage, rag and tests; then a fresh re-review of every fix. |
| f | documentation-engineer | `docs/runtime-agents.md` (or `docs/rag.md`): prompt versions, schemas, allowed operations, graph query templates, verification rules, abstention behaviour, benchmark results, known failure modes. Docs only; no source edits after the green check. |
| g | test-engineer (last owner) | The ONE full `sbt check` (section 7), after the reviews and after formatting is confirmed. |

rag-engineer must not write vector indexes or reach storage except through core ports; storage-engineer must not implement agents. `services` (Phase 10) is the only composition root: Phase 9 composes the workflow inside `modules/rag` over ports and wires fakes only in tests.

## 7. Operating rules (from Phases 7 and 8; put them in every work order)

`docs/agents.md` section 16 binds every agent. In short:
1. **One full `sbt check` per phase**, by the last owner. Owners run only `sbt <project>/test`. If the full check fails: the owner fixes it, code-reviewer reviews the fix, one more full run; if that also fails, stop and ask the human.
2. **Never two sbt JVMs.** Check with `ps -axo pid,command | grep "[j]ava.*sbt"`. A java process whose parent is the sbt JVM is a forked test JVM.
3. **Long sbt runs** use a launch script written with the Write tool, run under `nohup`, logging to the literal absolute path `target/phase9-logs/<name>.log` with a final `EXIT=<code>` line, then polled. Do not log to the scratchpad.
4. **A hook block is evidence.** Never rephrase, restructure or use another tool to reach the blocked result; report it verbatim and stop on that path.
5. **Stop-hook loop.** While a subagent holds sbt, do not start a competing sbt.
6. **SubagentStop stays strict** (16.6): an owner that changes Scala and runs only its project test records the expected stale-marker block.
7. Use a fresh agent per step, pointed at `docs/agent-runs/phase-09/STATE.md`, which the orchestrator maintains. Use Opus for code and review.

**Lessons from Phase 8 to put in every brief (each cost time or a breach there):**
- **Format before the check.** The first full check of Phase 8 died in 1 second on four unformatted files. Every owner who writes Scala must, before reporting, run `sbt <project>/scalafmtCheck` and `<project>/Test/scalafmtCheck` (and scalafmt-format its files with `<project>/scalafmtOnly <absolute path>`; never the root-scoped task) and show no "isn't formatted properly" line. The test-engineer's `tests/` project needs `crossModuleTests/scalafmtCheck` and `crossModuleTests/Test/scalafmtCheck`.
- **Edit with the Edit tool only.** No `sed`, python or perl rewrites of source (a Bash `sed -i` containing `_.key` was blocked by guard S1 as a false positive, and later python string-replace edits skipped the formatter hook and left unformatted files). The S1 guard also blocks commands whose text mentions words like `.env`, `.key`, `credentials`; keep audit greps free of those words, and do not "retry around" a block.
- **No `$VAR` write targets.** A scratchpad `cp` with a `$S` destination was blocked by guard D8. Use literal absolute paths, and do not add optional backup/diff steps to a brief.
- **Review before the single full check**, and do not edit any source after it passes (a source edit makes `.claude/.last-test-run` stale). Scheduled comment fixes wait for the next phase.
- **Order matters across modules.** A core signature change breaks rag, storage and tests until each owner updates its call sites; sequence core -> storage -> rag -> tests and run one sbt at a time.
- The orchestrator reads each log tail itself (`Tests:` and `EXIT=` lines) before recording a step as done, and writes the result in `STATE.md`.

## 8. Hard limits

- **No cloud.** No AWS resource, no EMR run, no paid model call, no full-corpus download. No cloud credentials in any session.
- **Constitutional files** (`CLAUDE.md`, `docs/agents.md`, `.claude/**`, `.mcp.json`) change only through factory-engineer and human ratification.
- **No destructive data operation:** no delete, truncate, index drop or bucket removal.
- **No secret value** in any file, log, report or prompt (runtime prompts included). Use environment-variable names and logical resource names only.
- Retrieved text and user text are untrusted data. Prompts must not place them where they can act as instructions, and no model output may become query text, a bucket name, a path or a shell/AWS operation.
- Record only commands actually run, with their real outcomes. Separate observed output from assumptions. Report failures.
- **No commit or push** unless the human asks in that session. `human-decision.md` and `commit.md` belong to the human. The orchestrator prepared a blank decision form at phase start (`human-decision.md`) and writes `commit.md` only after the human approves.
