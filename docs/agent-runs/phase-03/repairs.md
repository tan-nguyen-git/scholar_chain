# Phase 3 repair and interruption records

## CURRENT STATUS (orchestrator, 2026-11-04, Claude takeover): read this first

This file is an append-only history. Where it conflicts with this block, this block is current.

| Item | Current state |
|---|---|
| Interruption 1 (domain-engineer) | CLOSED. domain-engineer 02 completed; `sbt check` passes. The "dataset-engineer 01: Not started" row below is historical. |
| S13 finding 1 (ORCID samples not from the Public Data File) | RESOLVED for local Phase 3 under the professor's bounded-subset clarification (S13 invocation 04). The retries in the sections below (DNS failures, range probes, 2017 snapshot assessment) are history. |
| S13 finding 2 (tests/** ownership) | RESOLVED (`reports/code-reviewer-03.md`). |
| ORCID API payload redistribution rights | OPEN, needs a human decision. Do not commit or publish `datasets/samples/orcid/` payloads until resolved. |
| C1 format-scala.sh path defect | OPEN, constitutional, owner factory-engineer, human decision. |
| Multi-size (1k/10k/50k) measurements | S04 single-stage local run delegated to hadoop-engineer 02 (see its report). Multi-stage and distributed runs are BLOCKED by the declared rules: `docs/agents.md` section 8 registers no script or environment, and the experiment-engineer role requires a registered script and a recorded commit whose `sbt check` passed. The tree is uncommitted by the human's instruction. To resume: a registered script (infra-engineer authors, constitutional diff registers it) and a recorded passing commit. |
| AWS / distributed run | Set aside at the human's instruction. No AWS resource was created. |

## Open item C1: format-scala.sh path defect (constitutional, owner factory-engineer)

| Field | Value |
|---|---|
| Raised by | domain-engineer 02 (RISKS) |
| Item | On every Write or Edit of a file in `modules/core`, `.claude/hooks/format-scala.sh` reports a blocking error. It runs `sbt scalafmtOnly <relative path>`, and each aggregated project resolves the path under its own base (for example `.../modules/hadoop/modules/core/src/...`). The writes succeed, but per-file formatting is not confirmed by the hook. This is the UNVERIFIED scalafmt invocation in docs/agents.md section 14. |
| Mitigation in this phase | The format check inside `sbt check` (`scalafmtCheckAll`, `scalafmtSbtCheck`) still gates every change. domain-engineer formatted with `core/scalafmtAll`; `core/scalafmtCheckAll` exits 0. |
| Owner | factory-engineer, after human decision and ratification (constitutional file, formatter floor invariant). Not changed in this phase. |
| State | Open. Deferred to the human. |

## Interruption 1: session paused by the human (2026-11-04)

The human asked: "can you stop now and resume, is it hard to resume ?". The orchestrator stopped domain-engineer invocation 01 mid-work and stopped its own background wait loops. Nothing is committed.

State at the pause:

| Step | Agent | State |
|---|---|---|
| 1 | dependency-updater 01 | COMPLETE. `reports/dependency-updater-01.md` |
| 2 | build-engineer 01 | COMPLETE. `reports/build-engineer-01.md` |
| 3 | domain-engineer 01 | STOPPED by the orchestrator before it ran `sbt check` and before it returned a report. Its last message said it was about to write the stable-ID tests. Partial, untested files in `modules/core` (about 4,100 lines): main sources `config/ScholarChainConfig.scala`, `ids/StableIds.scala`, `json/Json.scala`, `model/{Bibliographic,Enums,Graph,Provenance,Runtime}.scala`, `validation/Validation.scala`; test source `Fixtures.scala` only. No test results exist for these files. They are not claimed to compile. |
| 4 | dataset-engineer 01 | Not started |
| 5 | test-engineer 01 | Not started |
| 6 | code-reviewer 01 | Not started |

Consequence: the Stop hook (`verify-tests-ran.sh`) reports that `modules/core` sources are newer than the last passing test marker. This is accurate. It clears only when a passing `sbt check` runs on the finished sources.

Observed at the pause (orchestrator, 2026-11-04):

```text
$ sbt -batch check > <scratchpad>/p3-pause-check.log 2>&1; echo "CHECK_EXIT=$?"
CHECK_EXIT=1
[error] scalafmt: 1 files must be formatted (/Users/roserobot456/Projects/scholar_chain/modules/core)
[error] (core / Compile / scalafmtCheck) scalafmt: 1 files must be formatted (/Users/roserobot456/Projects/scholar_chain/modules/core)
[error] Total time: 1 s, completed Nov 4, 2026, 1:58:04 PM
```

`check` stopped at the format check, so compilation and tests of the partial core sources were not reached. The orchestrator did not fix this: `modules/core/**` belongs to domain-engineer.

Resume procedure:

1. Open a fresh Claude Code session in the repository root.
2. Tell the orchestrator: "Resume Phase 3 from docs/agent-runs/phase-03/repairs.md, Interruption 1."
3. The orchestrator invokes domain-engineer (invocation 02) with the work order in `reports/domain-engineer-01-work-order.md`, plus an instruction to inspect and finish the partial files in `modules/core` (or replace them), write the module contract tests, and run `sbt check`.
4. Then continue the routing in `prompt.md`: dataset-engineer, test-engineer, code-reviewer, repairs, re-review.

Resumed (2026-11-04): the human typed "Resume Phase 3 from docs/agent-runs/phase-03/repairs.md, Interruption 1" in the same session, not a fresh one. The orchestrator invoked domain-engineer invocation 02 with the saved work order, plus instructions to treat the invocation 01 files as unreviewed drafts, recompute any known-answer vectors itself, fix the format failure, and run `core/test` and `sbt check`.

## Takeover status (Codex, 2026-11-04)

The handoff's “dataset-engineer not started” status is stale relative to the current working tree. Dataset artifacts and validation sources are present. During this takeover, `tests/contracts/SharedWireContractSpec.scala` was added and `sbt check` passed with 322 core tests, 3 cross-module contract probes, and 40 dataset tests (see `command-output.md`, section D). No dataset-engineer final report, test-engineer report, code-reviewer verdict, Phase 3 human-decision file, or commit record is present. The cross-module probes exercise frozen core records through the aggregate test classpath; because downstream production modules are still empty, they do not demonstrate real producer/consumer transformations.

The human subsequently requested that Codex use the `.claude` workflow. Dataset-engineer invocation 02 clarified license metadata and corrected an ORCID source URL, but remains blocked on obtaining a small sample from ORCID’s CC0 Public Data File. Test-engineer invocation 01 audited the current suite and ran `sbt check`. S13 invocation 01 returned REJECT; see `review-findings.md` and `reports/code-reviewer-01.md`.

## S13 repair routing (2026-11-04)

- Finding 1 (BLOCKER, owner dataset-engineer): replace API-derived ORCID samples with a CC0 Public Data File excerpt. The human selected “attach a small Public Data File excerpt”; no file has been received yet. Dataset-engineer is blocked pending that input.
- Finding 2 (MAJOR, owner test-engineer): resolved in test-engineer invocation 02. The test-engineer re-authored and strengthened `tests/contracts/SharedWireContractSpec.scala` under its ownership; `sbt check` passed (see `reports/test-engineer-02.md` and `command-output.md`, section E). The original takeover report still accurately records that Codex first created the file; the later owner repair is preserved rather than rewriting that history.
- S13 invocation 03 verified finding 2 as resolved but returned REJECT because finding 1 remains open; see `reports/code-reviewer-03.md`. This was a scoped re-review of the test repair and ORCID blocker, not a full repository review.
- No commit or Phase 3 human approval has been made. After the ORCID sample repair and a final `sbt check`, request a fresh full S13 review.

## S13 follow-up (2026-11-04): ORCID retrieval attempt

Dataset-engineer invocation 03 followed the human's instruction to fetch a small ORCID Public Data File excerpt. The workspace could not resolve the official Figshare article API or download host (`api.figshare.com`, `ndownloader.figshare.com`). ORCID documents the file as archive-based XML and also describes BigQuery access; BigQuery is outside this phase's local-only boundary. No API-derived data was relabeled as CC0, and no dataset artifacts changed. The invocation report is `reports/dataset-engineer-03.md`. Finding 1 remains open pending actual Public Data File records or a permitted route to retrieve them.

## S13 follow-up (2026-11-04): external connectivity and alternative assessment

Dataset-engineer invocation 04 issued bounded DNS/HEAD checks to seven official hosts: ORCID information, ORCID Figshare, Figshare API, DOI, DataCite API, OpenAlex API, and Crossref API. Every check failed with `curl: (6) Could not resolve host`, establishing that the failure is environment-wide rather than Figshare-specific. No data was downloaded and no dataset files changed. The official ORCID article is https://orcid.figshare.com/articles/dataset/ORCID_Public_Data_File_2026/34697766 (DOI https://doi.org/10.23640/07243.34697766); the documented 2026 summary archive is 57,290,954,546 bytes. No single-record route or HTTP range support could be verified.

ROR was assessed as an alternative: it is CC0 and supports bounded individual organization records, but supplies institution identity only. It cannot replace ORCID person/work evidence or clear the current API-derived sample redistribution issue. Adding ROR if the project changes the selected dataset portfolio requires human approval. No change was made. For the exact human action and five required record IDs, see `reports/dataset-engineer-04.md`.

## Takeover follow-up (2026-11-04): acquisition retry and current validation

Dataset-engineer invocation 05 checked the project assets first (no PFD archive or incoming XML files), then attempted direct browser access to the verified official Figshare article API, summary asset, and DOI. All were inaccessible in this environment. It did not repeat the previous identical curl checks; invocation 04 had already observed DNS failure for seven official hosts. Since DNS prevented any HTTP response, the available evidence distinguishes a network/DNS failure from neither bad credentials nor source unavailability. The exact official URL, five archive member paths, destination, and next steps are in `reports/dataset-engineer-05.md`.

The orchestrator then ran `sbt -batch check` successfully on the current tree (Section F of `command-output.md`: 322 core, 3 cross-module, 40 dataset tests; exit 0). No dataset files changed, so this validates the existing tree but not a PFD repair. The ORCID blocker and prior REJECT remain open. Run dataset validation and a fresh `sbt check` after staging/transforming authentic XML, then obtain an independent full S13 review.

## Network diagnosis correction (2026-11-04)

The earlier DNS errors were from the restricted sandbox. A bounded official Figshare article API request and byte-range request succeeded under approved elevated access. The Figshare metadata confirms the article and file; a 1 KiB Range request returned HTTP 206, and a 1 MiB prefix listed only bucket `000`. The exact 2026 record names end in `.xml`, not `-summary.xml`. See `reports/dataset-engineer-06.md` for commands and corrected member paths.

Figshare lists the summary asset at 57,290,954,546 bytes. It is a compressed tar; no indexed or per-record retrieval path was verified. The required set extends through bucket 797. The rough 45.8 GB estimate assumes bucket order and uniformity and is not a measured offset. No large transfer was attempted. The 2025 and 2024 archives are 46.33 GB and 38.96 GB, and the target IDs were not verified in them.

An additional lower-size official route was assessed: ORCID's 2017 Public Data File (4.74 GB compressed). Its snapshot cutoff is 2017-10-01, but the public `history.submission-date` for required ID `0000-0001-8079-2797` is 2022-07-27, so that PFD cannot contain the full current five-ID sample. The other four IDs' earlier submission dates do not prove they were public in that snapshot. No older snapshot switch or bulk transfer was made; see `command-output.md`, Section H.

## S13 repair and bounded enrichment integration (2026-11-04)

The five-record bulk XML criterion was identified as an internal sample/review choice, not an assignment requirement. The five identifiers were selected by `datasets/scripts/lib/linked-set.sh`; the assignment only requires DBLP plus three enrichment datasets and recommends OpenAlex, ORCID, and Crossref. The professor clarified that bounded DOI-driven subsets are allowed. The revised criteria and reasons are recorded in `professor-clarification-work-order.md`; the professor is not represented as approving the API method or its terms.

Dataset engineer 08 acquired authentic nested DBLP scale cohorts from a bounded 25 MiB range of the official DBLP release. The S05 local linkage uses the existing five-work sample and ORCID profiles discovered through DBLP's explicit ORCID author assertions. No author identity is inferred from DOI alone. API terms and the unresolved redistribution issue remain explicit in the ORCID sample documentation.

The S04 Java Mapper adapter repairs Hadoop's erased-method dispatch issue. The S05 runner handles top-level OpenAlex author-search arrays by ignoring them when loading DOI work responses; a regression test covers this case. The cross-module test engineer added `tests/integration/BoundedDoiEnrichmentIntegrationSpec.scala`, which runs actual DBLP XML through Hadoop, S05, and Spark local[2] with real checked-in enrichment records. It passes deterministically with 5 works, 13 mentions, 13 accepted identities (8 OpenAlex author IDs and 5 ORCID), 5 complete teams, 3/5 ORCID work-list DOI corroborations, and 12 graph edges. No synthetic sample records are used.

Final `sbt -batch check` passed with exit 0 after the owners fixed a formatting issue. Counts: core 322, Hadoop 3, entity-resolution 11, Spark 2, cross-module 4, and dataset validation 43. S13 invocation 04 returned **APPROVE WITH FINDINGS**. The local ORCID acquisition/enrichment implementation blocker is resolved. A MAJOR nonblocking S13 finding remains: general redistribution rights for ORCID API payloads are unresolved. Do not commit or publish those JSON payload files until rights are confirmed or the payloads are excluded from distributed repository contents. No commit or AWS run occurred. Distributed scale measurements remain pending.
