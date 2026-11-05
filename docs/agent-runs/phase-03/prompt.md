# Phase 3 work order

Source: `scholar_chain_spec.md`, section "Phase 3: define contracts, configuration, and dataset manifests" (spec lines 1051-1105). The human architect pasted the work order below into a fresh orchestrator session on 2026-11-04. It extends the spec's work order (adds test-engineer and code-reviewer work orders and the end-of-phase report items). Both are recorded so a replay can use either one.

## Human prompt to the orchestrator (verbatim, 2026-11-04)

```text
We are continuing ScholarChain. I have completed Phase 2: the Scala 3 multi-project build and repository skeleton. You are the main orchestrator. Follow scholar_chain_spec.md and the repository's approved agentic workflow.

Your objective is to complete Phase 3: contracts, configuration, and dataset manifests. Do not start Phase 4.

First, read:
- scholar_chain_spec.md, especially Phases 2 and 3
- CLAUDE.md
- docs/agents.md
- Relevant .claude/agents definitions, settings, and hooks
- Existing build files, version ledger, and Phase 2 reports

Check the actual repository state. Treat my statement that Phase 2 is finished as a status report, not proof that its gate passed. Verify the build, module boundaries, and available review evidence. Preserve unrelated changes. Report any missing gate evidence accurately and route necessary repairs to the owning agent.

Before implementation, explain briefly:
1. What Phase 3 creates.
2. How its outputs will be used by Hadoop, Spark, storage, and runtime services.
3. Which agent owns each deliverable.
4. Any unresolved decisions that genuinely require my input.

Execute separate delegated work orders, respecting the approved one-writer ownership map.

Dataset-engineer:
- Create datasets/dataset-manifest.yaml for DBLP plus at least three real enrichment datasets.
- Verify source information and license terms; do not invent identifiers, licenses, checksums, snapshot dates, or source details.
- Include the Phase 3 manifest fields required by the spec: source, license, snapshot, format, size estimate, S3 prefixes, checksums, subset rule, schema, linkage keys, update method, limitations, privacy notes, and validation commands.
- Create bounded, idempotent download and sample-generation scripts under datasets/scripts.
- Never download a full corpus by default.
- Create small, legally redistributable representative samples and schema notes.
- Clearly distinguish real source samples from synthetic test fixtures. Record unresolved source-access questions honestly.

Domain-engineer:
- Implement all Phase 3 immutable Scala domain records listed in the spec, including publication, researcher, authorship, team, pair, graph, metric, provenance, matching, evidence, query, and answer contracts.
- Define required enums and versioned serialization contracts using the JSON library already selected in Phase 2.
- Implement stable IDs according to the spec, including canonical undirected pair ordering, graph-window and policy versions where required, and timestamp-independent unique run IDs.
- Define metric meanings explicitly so publication counts, distinct coauthors, total coauthor occurrences, weighted degree, team size, and coauthors per paper cannot be confused.
- Implement configuration loading from environment variables plus versioned HOCON or YAML files, with documented precedence.
- Do not hardcode deployment values, thresholds, model IDs, graph windows, or algorithm parameters.
- Validate provenance, confidence ranges, schema versions, IDs, pair ordering, and time windows.

Test-engineer:
- Own tests according to the approved ownership map.
- Independently test stable IDs, serialization round trips, frozen JSON wire examples, schema versions, configuration precedence, and invalid input rejection.
- Test pair ordering, invalid time windows, manifest validation, and bounded/idempotent sample scripts.
- Use meaningful assertions and deterministic fixtures.

Code-reviewer:
- Review independently without modifying production code.
- Check Phase 3 acceptance criteria, ownership boundaries, provenance, metric definitions, ID semantics, source/license accuracy, and bounded download behavior.
- Return an explicit verdict with file references and actionable findings.

Run the required validation, including sbt check. Record only commands actually executed and their real outcomes. Route review findings to the original owners, then rerun affected checks and obtain another review.

Keep phase work orders, agent reports, validation results, review findings, repair history, and human-gate evidence under docs/agent-runs/ according to the repository convention. Do not fabricate approval or silently change constitutional files.

Keep this phase local and bounded. Do not provision AWS resources or run paid services.

At the end, show me:
- Files changed and their purpose
- Actual validation results and reviewer verdict
- Sample serialized records
- Stable ID formulas and pair canonicalization rules
- Configuration precedence and schema versions
- Selected datasets, linkage keys, and unresolved questions
- A short explanation of the important design choices that I should be able to defend in class
- Whether Phase 3 is ready for my approval

Stop at the human approval gate before committing the accepted phase or beginning Phase 4.
```

Follow-up message (verbatim): `the read me is in ../spec.md`. No `../spec.md` exists; the orchestrator used `../scholar_chain_spec.md`.

## Spec work order (verbatim from the spec)

```text
Use the dataset-engineer and domain-engineer, in separate delegated work orders, to create the ScholarChain data contracts and dataset manifest.

Dataset-engineer work:
- Create datasets/dataset-manifest.yaml for DBLP and every selected enrichment dataset.
- Include source, license, snapshot, format, size estimate, S3 prefixes, checksums, subset rule, schema, linkage keys, update method, limitations, privacy notes, and validation commands.
- Create bounded download and sample-generation scripts under datasets/scripts.
- Create representative legal sample files under datasets/samples, small enough for the repository.
- Create schema notes under datasets/schemas.
- Scripts must be idempotent and must not download a full corpus by default.

Domain-engineer work:
- Create immutable Scala domain records for WorkRecord, AuthorMention, CanonicalResearcher, AuthorshipRecord, PublicationTeam, CoauthorPairCandidate, CoauthorEdge, ResearcherMetrics, Venue, Institution, Topic, Provenance, MatchDecision, GraphNode, GraphEdge, EvidenceItem, EvidenceBundle, QueryPlan, AnswerClaim, and AnswerResponse.
- Define stable researcher, work, edge, evidence, and run ID functions.
- Define enums for source type, match outcome, evidence type, collaboration metric, query operation, and verification status.
- Define a configuration loader using environment variables plus versioned HOCON or YAML files. Do not hardcode bucket names, endpoints, thresholds, model IDs, AWS account IDs, graph windows, or bridge-algorithm parameters.
- Create serialization and schema-version tests.
- Freeze representative JSON wire examples in contract tests.
- Add validation that rejects missing provenance, invalid confidence ranges, unsupported schema versions, malformed stable IDs, invalid undirected pair ordering, and time windows where start year exceeds end year.

Run sbt check.
Report sample serialized records, stable ID formulas, pair canonicalization rule, configuration precedence, schema versions, and known unresolved dataset questions.
```

Required stable ID principles (spec):

```text
work ID: namespace plus authoritative source ID when available
researcher ID: canonical external identifier when validated, otherwise a versioned ScholarChain identity ID
coauthor edge ID: hash of canonical ordered researcher IDs plus graph-window and policy version
chunk or profile ID: hash of entity ID, source version, document type, ordinal when needed, and text hash
graph edge ID: hash of edge type, canonical endpoints, policy version, and source evidence
run ID: timestamp-independent unique identifier stored with an immutable run manifest
```

Gate (spec):

- Every record has provenance.
- Wire-format contract tests pass.
- Dataset manifest validation passes.
- Sample scripts do not silently fetch large files.
- Pair ordering and time-window tests pass.
- The reviewer verifies that no dataset license, identifier, or source is invented.

## Human architect decisions before execution (2026-11-04, answers to the orchestrator's questions)

1. Configuration library: "Typesafe Config/HOCON (Recommended)". Add `com.typesafe:config` to core in Compile scope. dependency-updater pins it; build-engineer wires it.
2. Manifest validation: "New test-only sbt project (Recommended)". build-engineer adds a test-only project `datasetValidation` rooted at `datasets/validation`, owned by dataset-engineer, with snakeyaml-engine in Test scope only, run inside `sbt check`. This requires closing Phase 2 item N1 now. The CLAUDE.md project-table gap becomes a deferred constitutional item for factory-engineer.
3. Datasets: "OpenAlex+ORCID+Crossref (Recommended)". DBLP plus OpenAlex, ORCID, and Crossref. Samples are a few dozen real records from free public endpoints, never full snapshots.

## Routing (orchestrator)

Sequential, because every agent's `sbt check` and the SubagentStop hook observe the whole tree.

1. dependency-updater (S21): ledger entries for `com.typesafe:config` and `org.snakeyaml:snakeyaml-engine`.
2. build-engineer (S01): wire config into core, add `datasetValidation`, close N1.
3. domain-engineer (S02): `modules/core/**`.
4. dataset-engineer (S03): `datasets/**`.
5. test-engineer (S12): `tests/**`.
6. code-reviewer (S13): read-only verdict.
7. Repairs routed to owners, then re-review.

The work order sent to each agent is recorded at the top of its report in `reports/`.
