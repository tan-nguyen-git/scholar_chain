# Phase 8 work order

Phase: 8 (stage S08 embedding generation, and stage S09 vector index population)
Work order file: this file
Prepared by the orchestrator: 2026-11-10, at the end of the Phase 7 session, at the human's request ("prepare a prompt for phase 8")
Spec work order: `../scholar_chain_spec.md` lines 1434-1484. Related spec text:
- "S3 Vectors design", lines 2295-2328.
- "Required technology stack", lines 407-435. Line 423: LLM and embeddings use "Amazon Bedrock or an instructor-approved model endpoint".
- "Required test inventory", lines 3088-3111. Line 3115: an embedding worker sends malformed content to a dead-letter queue.
- Experiment C, "embedding backlog", lines 2024-2026.

## 0. How to start the Phase 8 session

Start a fresh orchestrator session (rule 9, `docs/agents.md` section 2) and paste:

```text
Read ../scholar_chain_spec.md, docs/agent-runs/phase-07/STATE.md, docs/agent-runs/phase-07/commit.md and docs/agent-runs/phase-08/prompt.md, then run Phase 8 following that prompt. Start with section 4 (step 0), and ask me the section 5 decisions before any implementation.
```

The project is due about **2026-11-24**. The plan gives Phase 8 about two days, which is days 2-4 of the two-week plan, shared with Phase 9. Phase 12 (Terraform, infra-engineer, `infra/terraform/**`) shares no files with Phase 8. If the human wants it, Phase 12 can run at the same time in its own session.

## 1. State at the end of Phase 7 (observed by the orchestrator, 2026-11-10)

- `main` is at `8d908b1` (phase-07: record commit hash). The Phase 7 implementation commit is `806b679`. Nothing has been pushed.
- **One uncommitted change:** `.claude/hooks/format-scala.sh`.
  - The human installed the ratified formatter fix (Phase 7 human decision 16).
  - The orchestrator checked the installed file: byte-identical to the reviewed patch (`cmp`), `bash -n` passes, and it is executable.
  - The orchestrator ran it live on `modules/spark/.../GraphExport.scala`. The hook exited 0, the file was unchanged, and no junk directory was created.
  - The human removed the nine old junk directories, and the orchestrator confirmed they are gone.
  - It is not committed. `docs/agents.md` section 14 still calls the scalafmt invocation UNVERIFIED.
- The last green `sbt check` was EXIT=0 at 2026-11-10 14:57:38, with 1,779 tests, 0 failed and 4 canceled. Those 4 are the AWS integration tests, which are disabled by default.
- **What Phase 7 delivered that Phase 8 builds on:**
  - core ports and types: `VectorRecord`, `VectorIndexName` with the five indexes and their `filterFields`, `VectorQuery`, `VectorIndexSpec`, `RunLedger`, `ArtifactRegistry`.
  - storage: `S3VectorsStore`, `S3VectorsLoader` (`prepare` and `index`), `VectorMetadataCodec`, the S3 object store, and the DynamoDB operational store.
  - The Spark producer emits four of the five summary kinds. The S3 Vectors manifest declares `filterableMetadata = ["kind"]`.
  - The embedding dimension is still unset (Phase 7 decision 8). `S3VectorsLoadManifest.embeddingModelId` is optional.
- **What the bounded corpus yields:** the latest real export, from the DBLP 1k cohort, produced 1,062 semantic text rows. The contract fixture produced 54 summaries. Both are far below the spec's 10,000 vectors. See decision 3.

## 2. Carried conditions that bind every Phase 8 number

- `er-researcher-v1` is untuned and unvalidated, with no gold labels. Phase 5 finding F-C is open. No embedding or neighbour result is validated identity truth.
- `j09-export:<run>` is snapshot-level provenance. It is not a resolvable source record.
- No output row carries the entity-resolution run id. The run manifest is the only link.
- Phase 6 runs 0003-0009 carry stale `COAUTHORED_WITH` ids and must not be used.
- The on-disk export `target/phase7-spark/.../run-...0101` predates decision 12. Its vector manifest still declares the retired three-name list, so storage now refuses it. Use a fresh export.
- `topic-institution-summary-v1` has no producer (Phase 7 decision 11). See decision 5.
- **UNVERIFIED and still unconfirmed:** the S3 Vectors filter wire form and the service limits (Phase 7 decision 4). The limits are max vectors per `PutVectors`, metadata size, dimension range, user metadata per object, and item size. They must be confirmed from current documentation before any cloud write.
- The approved-script and approved-environment registry (`docs/agents.md` section 8) is EMPTY. No Terraform exists yet (Phase 12). So no AWS write can happen through the approved path today. See decision 2.

## 3. Scope (spec lines 1434-1484)

**rag-engineer (S08), `modules/rag/**` and `prompts/**`:**
- deterministic rendering templates for researcher profiles, community profiles, collaboration paths and representative-paper summaries;
- chunking policies for permitted abstracts or longer text;
- embedding model versioning;
- retrieval smoke tests with known expected researcher, topic or community neighbours;
- a compact semantic-context format for the synthesis agent.

**storage-engineer (S09), `modules/storage/**`:**
- a bounded embedding work queue, either SQS or a manifest-driven batch design;
- vector write batches through the S3 Vectors API;
- authoritative source text and generated profile documents stored in ordinary S3;
- compact metadata: vector key, researcher or community id, time window, topic or institution ids, document type, source dataset, model version, text hash, run id;
- unchanged text skipped by content hash plus model version;
- failures and retry counts recorded in `RunLedger`.

**Required indexes:** `researcher-profile-v1`, `collaboration-community-v1`, `paper-abstract-v1`, `collaboration-path-v1`, `topic-institution-summary-v1`.

**Report:** throughput, rejected records, duplicate handling, query latency samples, index counts, metadata schema, embedding model version, and cost and object counts.

### Gate (spec)

- The same vector key cannot silently refer to different text.
- The embedding model version is stored.
- Source text or generated profile content can be fetched from the vector result through its ordinary S3 pointer.
- Retrieval smoke tests pass.
- Exact counts, shortest paths, components and bridge metrics come from graph or metric stores, not vector similarity.
- Cost and object counts are reported.
- `sbt check` passes (CLAUDE.md definition of done), and the reviewer approves.

## 4. Step 0: carried work, before any S08 or S09 work

These steps are first because constitutional changes need ratification and a session restart before they take effect. They also remove the hook friction that cost hours in Phase 7.

1. **factory-engineer, constitutional diff:**
   - **(a) Formatter note.** Update `docs/agents.md` section 14 to describe the verified formatter invocation (`<project>/scalafmtOnly <absolute path>`, and exit 2 while another sbt runs). Include the installed `.claude/hooks/format-scala.sh` in the diff, so the human commits both together.
   - **(b) Deferred guard and stop-hook fixes** (Phase 7 decision 17):
     - Narrow guard S1/S2. It false-matches `.aws` in `docs.aws.amazon.com`, and heredoc bodies that mention `~/.aws/credentials` or `sys.env.get`.
     - Narrow guard D8/D9. They false-match `claude` in scratchpad paths, `$VAR` redirect targets, and `$VAR` `cp` arguments (D9 blocked a scratchpad-only `cp` on 2026-11-10).
     - Add a scoped `stop_hook_active` check: the main session's Stop may pass while a subagent holds sbt, and SubagentStop stays strict.
     - The reproduced false positives are in the Phase 7 factory-engineer reports. Use them as regression probes. Every dangerous case must still block.
     - A safety classifier stopped the previous attempt at this. Give **options with trade-offs** for anything that could weaken a floor invariant, and implement only what keeps every invariant intact.
   - **(c) Binding rules.** Move the operating rules from `docs/agent-runs/phase-07/STATE.md` ("Operating rules learned 2026-11-10") into `docs/agents.md`, so they bind every agent.
   - **(d) CLAUDE.md.** Add the missing `crossModuleTests` and `datasetValidation` rows to the CLAUDE.md project table (a carried defect).
   - **Then:** the human ratifies, commits and restarts the session.
2. **storage-engineer, Phase 7 findings L1 and L2:**
   - L1: add a row-count check (`countCheck`) to `NeptuneBulkLoadWriter.readAll`.
   - L2: make the bulk manifest's `rejectedCount` include decode refusals.
   - Tests for both. Optionally I2: the gate-1 test uses `isWritableKey`.
3. **spark-engineer, Phase 7 finding I1:** align the producer-side filterable test in `CommunityBridgePathSpec` with the consumer's rule that every routed index must honour each name. Then make a **fresh bounded local export** of the DBLP 1k cohort, recorded as the Phase 8 input.

## 5. Decisions the human must give before implementation

The orchestrator asks these first and records the answers verbatim here, as in Phase 7.

1. **Embedding model.** Which Bedrock embedding model, or instructor-approved endpoint, model id, version and dimension?
   - The orchestrator does not assert a model id from memory. The chosen id and dimension must be confirmed from current documentation.
   - Suggested default: no model is called in Phase 8. A deterministic local test embedder lives behind a core embedding port, with a recorded model id and version. This lets every gate except the cloud items run locally.
2. **AWS scope.** The spec asks for a bounded AWS ingestion of at least 10,000 vectors. No Terraform and no approved environment exist. Choose one:
   - **(a)** Phase 8 is local only. Cloud ingestion moves to after Phase 12 and Phase 14, recorded as a scheduled item, not a gap.
   - **(b)** The human provisions resources through Terraform first. That means doing Phase 12 early.
   - Console-created resources are forbidden (CLAUDE.md).
   - Suggested default: (a), given the deadline.
3. **Corpus size.** The 1k cohort yields about 1,000 semantic units, not 10,000. Choose one:
   - **(a)** Ask the instructor to approve a smaller corpus, as the spec allows.
   - **(b)** Use a larger cohort. dataset-engineer has scale cohorts; check their counts first.
4. **Work queue.** SQS, or a manifest-driven batch? Suggested default: a manifest-driven batch behind a queue port. An SQS adapter can come later for Experiment C.
5. **`topic-institution-summary-v1`.** Choose one:
   - **(a)** spark-engineer adds a producer now (Phase 6 analytics work).
   - **(b)** Keep the index empty and record the gap.
   - The spec requires all five indexes.
6. **Service limits.** Who confirms the S3 Vectors limits and filter wire form, and when? This was carried open from Phase 7 decision 4. If step 0(b) lands, documentation fetches should stop being blocked.
7. **Bedrock SDK.** If decision 1 picks Bedrock, do dependency-updater and build-engineer add the `bedrockruntime` SDK module now, behind disabled integration tests, or not until a cloud phase?

## 6. Routing (one owner per artifact, `docs/agents.md` section 3)

| Step | Owner | Deliverable |
|---|---|---|
| 0 | factory-engineer | Section 4 item 1. Needs ratification and a restart. |
| 0 | storage-engineer, spark-engineer | Section 4 items 2 and 3, including the fresh export. |
| a | domain-engineer | `modules/core`: embedding port; embedding work-item and result records; model-version record; semantic-context record; `RunLedger` retry and failure fields if missing; golden files and contract tests. |
| b | dependency-updater, build-engineer | Only if decision 7 needs a new SDK module. |
| c | rag-engineer | `modules/rag`, `prompts`: templates, chunking, model versioning, the deterministic test embedder or the chosen provider behind the port, retrieval smoke tests with known neighbours, the semantic-context format. |
| d | storage-engineer | `modules/storage`: work queue or batch; S3 text store with pointers; content-hash plus model-version skip; vector write batches; `RunLedger` failures and retries; a dead-letter path for malformed content; local bounded ingestion into the fakes, with counts and throughput. |
| e | test-engineer | `tests/`: cross-module contracts from the Spark summaries through embedding to the vector index; adversarial tests (same key with different text refused, malformed content sent to the dead-letter path, model-version change re-embeds, a pointer always resolves); then the single full `sbt check`. |
| f | documentation-engineer | `docs/embeddings.md`, or a section in `docs/storage.md`: metadata schema, model versioning, index counts, the cost model, and the limits status. |
| g | code-reviewer | An independent read-only verdict. Then a fresh re-review if there are conditions. |

rag-engineer must not write vector indexes, and storage-engineer must not generate embeddings (carve-out 6). rag reaches storage only through core ports.

## 7. Operating rules (from Phase 7; put them in every work order)

1. Run **one full `sbt check` per phase.** Owners run only their own module's tests (`sbt <project>/test`), and the last owner runs the full check.
2. **Never run two sbt JVMs at once.** Check with `ps -axo pid,command | grep "[j]ava.*sbt"`. `pgrep -f sbt-launch.jar` gives false hits from poll-loop shells.
3. **Long sbt runs** use a launch script written with the Write tool, run under nohup, logging to `target/phase8-logs/<name>.log` with a final EXIT line, then polled. Do not redirect to the session scratchpad.
4. **A hook block is evidence.** Never rephrase or restructure a command to get past one; report it.
5. **Stop-hook loop.** While a subagent holds sbt, the orchestrator waits for the agent's report and does not start a competing sbt.
6. Use a fresh agent per step, pointed at a Phase 8 `STATE.md` that the orchestrator maintains. Use Opus for code and review, and Sonnet for writing from existing evidence.

## 8. Hard limits

- **No cloud.** No AWS resource, no EMR run, no paid model call, and no full-corpus download, unless decision 2 says otherwise and an approved script and environment exist. No cloud credentials in any session.
- **Constitutional files** (`CLAUDE.md`, `docs/agents.md`, `.claude/**`, `.mcp.json`) change only through factory-engineer and human ratification (step 0).
- **No destructive data operation:** no delete, truncate, index drop or bucket removal.
- **No secret value** in any file, log, report or prompt. Use environment-variable names and logical resource names only.
- Record only commands actually run, with their real outcomes. Separate observed output from assumptions. Report failures.
- **No commit or push** unless the human asks in that session. `human-decision.md` and `commit.md` belong to the human. The orchestrator prepares a blank decision form at phase start.
