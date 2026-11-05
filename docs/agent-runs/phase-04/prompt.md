# Phase 4 work order

Prepared by the Phase 3 orchestrator on 2026-11-04 at the human's request, for the human to paste into a FRESH Claude Code session started from the repository root. The spec's own work order is at `../scholar_chain_spec.md` lines 1107-1198, with the detailed Hadoop requirements at lines 2192-2245. The prompt between the rules below is what the human pastes. Record the human's actual first message verbatim here if it differs.

---

We are continuing ScholarChain. Phase 3 (contracts, configuration, dataset manifests) is ratified and committed as 67f05566af65ab45a860dfa6b837e7fa5adde8e3. You are the main orchestrator in a fresh session. Follow ../scholar_chain_spec.md and the repository's approved agentic workflow. Your objective is **Phase 4: raw ingestion and Hadoop MapReduce (stage S04)**. Do not start Phase 5 (entity resolution) or Phase 6 (Spark).

## 1. Recover state first (do not trust this prompt or any status line as proof)

Read: ../scholar_chain_spec.md (Phase 4 at lines 1107-1198, "Detailed Hadoop requirements" at 2192-2245, and the Phase 3 contracts it depends on), CLAUDE.md, docs/agents.md, .claude/agents/hadoop-engineer.md, test-engineer.md and code-reviewer.md, the settings and hooks, and these Phase 3 records: docs/agent-runs/phase-03/human-decision.md, commit.md, review-findings.md (read the CURRENT STATUS block first), repairs.md, and reports/hadoop-engineer-01.md, reports/hadoop-engineer-02.md and reports/code-reviewer-05.md.

Then check the real repository: `git status`, `git log --oneline -5`, and run `sbt -batch check` yourself, capturing the exit code. Expected baseline from Phase 3: exit 0, tests core 322, hadoop 4, entity-resolution 11, spark 2, cross-module 4, dataset validation 43. If it differs, report the difference before changing anything. Preserve all unrelated changes. Never reset, clean or force anything.

Known facts at the start of Phase 4 (verify each; they are claims from the previous session):
- `modules/hadoop` already contains DBLP code written during Phase 3 takeover, committed but NOT reviewed as a Phase 4 deliverable: `DblpXmlInputFormat`, `DblpXmlParser`, `DblpXmlMapper` and `DblpCohortMapper` (Java adapters), `DblpMapReduce` (with `DblpCounters`, `configure`, `configureCohort`, and `DblpCohortRun`), a bundled DBLP DTD, and 4 tests. **Both existing jobs are map-only (`setNumReduceTasks(0)`).** There is no reducer, partitioner, combiner, compression, reject output, blocking, exact-identifier join, publication-team job or pair-expansion job in Hadoop yet. Treat the existing code as a draft to review and extend, not as a finished Phase 4.
- Spark (`modules/spark`) and entity resolution (`modules/entity-resolution`) also contain early code. Do not edit them. They are other owners' artifacts and other phases.
- The ORCID API payload files `datasets/samples/orcid/*.json` are NOT in git (redistribution rights unresolved; a local rule in `.git/info/exclude` hides them). Never stage, commit or publish them. A fresh clone fails `sbt check` until this is resolved; if you are in a clone without them, report that as an environment fact rather than a regression.
- Real inputs available locally: the DBLP sample and DTD under `datasets/samples/dblp/`, the nested DBLP cohorts (1k/10k/50k JSONL) under `datasets/scale-cohorts/dblp-2026-11-01/`, and bounded real OpenAlex and Crossref samples under `datasets/samples/`. No full corpus is downloaded. Do not download one.
- Phase 3 local measurement, for context only: S04 on the three cohorts accepted 1,000 / 10,000 / 50,000 works and 2,402 / 28,941 / 195,000 author occurrences with identical output across repeats. Single machine, serial local runner: not scaling evidence.

## 2. Scope: what Phase 4 must deliver (from the spec; the gaps are what matter)

Owner for the Hadoop code and its tests: hadoop-engineer (`modules/hadoop/**`). Use the spec's job chain as the structure (J01 DblpExtractJob, J02 SourceNormalizeJob, J03 ExactIdentifierIndexJob, J04 ExactIdentifierJoinJob, J05 BlockingKeyJob, J06 CandidateJoinJob, J07 PublicationTeamJob, J08 CoauthorPairExpansionJob, J09 GraphCandidateExportJob). The spec requires, at minimum for the gate, **at least two real MapReduce jobs**: map-only extraction jobs do not demonstrate MapReduce, so the gate needs jobs with real shuffle, partitioning and reducers (the team and pair-expansion job and an identifier index or blocking job are the natural candidates). Decide with the human which of J02 to J06 are in scope for this phase given the bounded local samples; do not silently drop any, record each as done, deferred with reason, or out of scope.

Required, per the spec:
1. DBLP extraction that never splits a record across mappers (tested against entity declarations, multiline titles, Unicode, missing optional fields, repeated authors, records near split boundaries), emitting valid `WorkRecord` and `AuthorMention` with provenance.
2. One normalizer per selected dataset (OpenAlex, Crossref, ORCID) mapping into the Phase 3 core contracts without losing source IDs, and versioned reject outputs for malformed or unsupported records.
3. Exact identifier normalization and keys (DOI, arXiv, ORCID, OpenAlex, and others selected) with duplicate and conflict counters.
4. Bounded blocking with a maximum block size, fallback keys and an explicit oversize policy. A larger reducer is not a policy.
5. Deterministic candidate features emitted as `MatchCandidate` records (the feature definitions are entity-resolution-engineer's domain: do not invent match policy or thresholds; agree the record shape through the orchestrator).
6. Publication-team extraction, author-paper records, and unordered coauthor pair candidates for papers with two or more authors (n*(n-1)/2 before consolidation), carrying work ID, year, author position and provenance on every pair, with counters for unusually large teams. Pair order must follow the core `CanonicalPair` rule (UTF-8 byte order); use core, never reimplement it.
7. Partitioned Spark-ready export files under a documented contract. Spark must not import hadoop code, so the contract is files whose formats are defined in core; if core needs a new or changed record, route it to domain-engineer through the orchestrator.

Required operational behavior: Hadoop counters for input, accepted, rejected, duplicate, conflict, oversize block, oversize author team, emitted pair, missing key and schema failure; an explicit partition strategy; idempotent output paths that contain run ID and dataset snapshot; no mutable shared state across tasks; compressed intermediate output; deterministic output for deterministic input; unit tests for parsers, pair generation, normalization and key functions; local or mini-cluster integration tests for representative jobs. Document every job's mapper and reducer contract (input format, key/value, combiner, partitioner, reducer I/O, counters, reject conditions, reducer count, S3 prefixes, codec, idempotency rule, test fixture): the documentation is owned by documentation-engineer unless you route otherwise, so ask for it as its own work order.

Out of scope for this phase and for hadoop-engineer: the bounded EMR smoke-run script (infra-engineer authors, a constitutional diff registers it, deploy-engineer runs it), any AWS resource, any paid service, Spark, entity-resolution policy.

## 3. Workflow and ownership (the repository rules apply; do not relax them)

- Before implementation, explain briefly: what Phase 4 creates, how Spark/storage/runtime use it, which agent owns each deliverable, and any decision that genuinely needs the human (for example which of J02 to J06 are in this phase, and the compression codec). Wait for the human's answers.
- Execute separate delegated work orders through the orchestrator; subagents do not call each other. One owner per artifact (docs/agents.md section 3). An agent asked to edit another owner's artifact declines and names the owner.
- Delegate: hadoop-engineer (`modules/hadoop/**`); domain-engineer if a core record or contract must change (`modules/core/**`); dependency-updater then build-engineer if a new library is needed (version ledger first); test-engineer for adversarial XML, Unicode, missing-field, duplicate-ID, common-name and giant-team cases and cross-module producer/consumer contract tests (`tests/**`); documentation-engineer for the job-contract documentation; code-reviewer (read-only, independent) for the verdict. Implementation agents never review their own work. The reviewer cannot run commands, so paste the diffs, test output and reports into its work order.
- Route review findings to the original owners, rerun the affected checks and obtain another review until the gate passes.
- Run `sbt -batch check` yourself after each owner's change and capture the exit code right after the command (zsh has no PIPESTATUS). The guard hook fails closed on redirects to `$VARIABLE` paths and on some heredocs or `cd` forms that mention protected paths; use literal paths, the Write/Edit tools, and no `cd` prefix. Do not bypass a guard: report it as a false positive.
- Run the local bounded pipeline on real bounded samples. This is a single-stage local run of the stage owner's own code (docs/agents.md S15 note). A run of several stages together, a registered-script run, and every cloud run need deploy-engineer, an approved registered script, and human approval. Do not start one.

## 4. Hard limits

- Local and bounded only. No AWS resources, no paid services, no full-corpus download, no EMR.
- Do not edit constitutional files (CLAUDE.md, docs/agents.md, .claude/**, .mcp.json). If a hook or permission blocks needed work, return BLOCKED-ON with the evidence. Phase 3 left these open for factory-engineer and the human: the `format-scala.sh` path defect (writes to module files report an error and leave empty folders; `sbt check` still enforces formatting), the missing `crossModuleTests` and `datasetValidation` rows in the CLAUDE.md project table, and guard text-match false positives.
- Do not commit or push. Do not stage `datasets/samples/orcid/*.json`.
- Record only commands actually run and their real outcomes. Separate observed output from assumptions. Never present a local timing as scaling or distributed evidence. Do not equate raw pair occurrences with distinct coauthor edges.
- Keep phase records under `docs/agent-runs/phase-04/`: this prompt as `prompt.md`, each agent report under `reports/`, `command-output.md`, `review-findings.md`, `repairs.md`. `human-decision.md` and `commit.md` are the human's: do not write a ratification or approval.

## 5. Gate (spec) and what to show me at the end

Gate: at least two real MapReduce jobs execute (shuffle and reducers, not collection operations disguised as MapReduce); the DBLP parser handles record boundaries correctly; pair generation passes hand-checkable papers with 1, 2, 3 and larger author lists; counters and reject outputs are visible; repeated runs on the same input produce equivalent logical output; sample results contain provenance; test-engineer adds adversarial XML, Unicode, missing-field, duplicate-ID, common-name and giant-team cases; code-reviewer returns APPROVE (APPROVE WITH FINDINGS only if I accept the findings).

At the end report: files changed and purpose; actual validation results and the reviewer verdict; the job graph with each mapper and reducer key-value contract; partition counts; counters; rejected records; output paths; the maximum observed team size, the largest pair expansion and the largest blocking group (observed on the bounded samples, with the input named); which of J01 to J09 are done, deferred or out of scope; open findings; and whether Phase 4 is ready for my approval. Stop at the human approval gate before committing or starting Phase 5.

---
