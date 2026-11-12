# Phase 3 human gate (spec name: human-gate.md)

Assembled by the orchestrator on 2026-11-11 from files already in this directory and from `git log`. It exists so the evidence appears under the file name the specification lists (`human-gate.md`). Nothing here is new evidence: excerpts are verbatim, counts and hashes are read from the named files or from git, and where the original record is silent this file says so. The original files are unchanged and remain the authority (`human-decision.md` (human-owned) and `commit.md`). No human decision was edited.

The specification asks the human-gate file to state: what was reviewed; what was accepted or rejected; any manual changes; any remaining risk; the accepted commit hash (spec lines 2800-2806). Below, each item points to where this phase recorded it, with the recorded text quoted. Where the phase recorded nothing for an item the line says so; no text is invented.

## 1. What was reviewed

Reviewer findings: [review-findings.md](review-findings.md). Gates and scope as recorded:

### From `human-decision.md`: Phase 3 gate, from the specification

Evidence for each line is in `command-output.md` (sections C to J) and `review-findings.md`.

- [x] Every record has provenance. Evidence: 20 of 21 record families carry Provenance and tests reject missing or empty provenance for each. `RunManifest` has none by design (it is the root that `Provenance.pipelineRunId` points to).
- [x] Wire-format contract tests pass. Evidence: 22 frozen golden JSON files, 322 core tests, 4 cross-module tests; `sbt -batch check` exit 0.
- [x] Dataset manifest validation passes. Evidence: 43 dataset-validation tests; `sbt -batch check` exit 0.
- [x] Sample scripts do not silently fetch large files. Evidence: hard record, byte, time and request caps; full downloads refused; `--dry-run` and `--offline-check` tested with network access forbidden.
- [x] Pair ordering and time-window tests pass. Evidence: part of the 322 core tests (pair ordering by UTF-8 byte order, self-pairs rejected, start year after end year rejected).
- [x] The reviewer verified that no dataset license, identifier or source is invented. Evidence: S13 invocation 05 returned APPROVE WITH FINDINGS (`reports/code-reviewer-05.md`). Its own limit: it relied on the orchestrator's pasted `sbt check` summaries and did not decode the `.gz` or ORCID files.
- [x] `sbt check` passes on the committed tree. Evidence: exit 0 at takeover and again after the last code change. Caveat: a fresh clone fails until the ORCID payload decision is resolved (see below).

## 2. What was accepted or rejected

### From `human-decision.md`: Decisions made during the phase (2026-11-04)

1. Configuration library: Typesafe Config (HOCON), Compile scope in core, pinned 1.4.9.
2. Manifest validation runs in a new test-only sbt project `datasetValidation`, with snakeyaml-engine 3.2 in Test scope only. This also closed Phase 2 item N1 (markTestRun now derives its project list from one module list).
3. Datasets: DBLP plus OpenAlex, ORCID and Crossref.
4. ORCID: the professor clarified that bounded DOI-driven subsets are allowed. The professor is NOT recorded as approving the API method, its terms, or redistribution. The ORCID samples are authentic Public API records, not CC0 Public Data File records.
5. Commit scope, chosen by the human on 2026-11-04: the five ORCID payload JSON files are excluded from the commit; the early Hadoop, entity-resolution and Spark code (S04 to S06) is included.
6. AWS work is set aside. No AWS resource was created and no paid service was run.

### From `human-decision.md`: Open items I accept carrying forward (edit as you see fit)

- [x] ORCID payload redistribution rights are unresolved (S13 MAJOR finding). Decide: confirm the rights and commit the files, or have dataset-engineer change the dataset-validation and integration tests so they do not depend on them. Do not push the payloads before this is decided.
- [x] The S04 to S06 code was committed under Phase 3 without a Phase 3 review of its algorithms. Re-review it in Phases 4 to 6 against each stage's own gate.
- [x] Distributed and multi-stage runs are not done. The 1k/10k/50k measurements are an S04-only local functional run (1,000 / 10,000 / 50,000 works accepted, counts match the cohort README). They show no scaling behavior. No canonical author or edge counts exist for those cohorts. To run more: a registered script (infra-engineer authors it, a constitutional diff registers it) and a recorded passing commit (`67f0556` now satisfies the commit part).
- [x] hadoop-engineer minor items: the new `DblpCohortRun` test checks only 20 rows from one cohort (its name overstates that); `main` prints every Hadoop counter and several read 0 under the local runner; the nine measurement runs happened before a formatting-only reformat.
- [x] Constitutional items for factory-engineer, for you to decide later:
  - `format-scala.sh` runs `scalafmtOnly` with a relative path that each project resolves under its own base, so it errors on module writes and leaves empty folders (open item C1 in `repairs.md`). The `sbt check` format gate still catches unformatted code.
  - `CLAUDE.md` does not list `crossModuleTests` or `datasetValidation` in its project table.
  - Guard hook text-match false positives (heredocs and redirects that mention protected paths).
- [x] Carried from Phase 2: F3 and F4 (AWS-test exclusion and Spark/Hadoop on the cross-module classpath) before S12; the vulnerability scanner gap (no approved scanner; OSV lookup only for the two new libraries); Typesafe Config may clash with a copy on the EMR classpath (unverified).
- [x] Crossref March 2026 public data file: snapshot date, byte-exact size and checksum are unverified. OpenAlex publishes no per-file checksums. No full-snapshot checksum was observed for any dataset.

### From `human-decision.md`: Decision

Decision: Approved

Ratification statement: Phase 3 approved. I reviewed the contracts, the dataset manifest, the review verdicts and the evidence in docs/agent-runs/phase-03/. I ratify the decisions above on 2026-11-04. Commit 67f05566af65ab45a860dfa6b837e7fa5adde8e3 is recorded in commit.md. I will start Phase 4 in a fresh Claude Code session.

## 3. Manual changes

The phase records have no separate manual-changes section. Edits by the human to agent output, if any, are not itemised here; see the provenance ledger planned in Phase 11 (`docs/agent-runs/provenance-ledger.md`) for the cross-phase classification.

## 4. Remaining risk

### From `human-decision.md / commit.md`: Open items I accept carrying forward (edit as you see fit)

- [x] ORCID payload redistribution rights are unresolved (S13 MAJOR finding). Decide: confirm the rights and commit the files, or have dataset-engineer change the dataset-validation and integration tests so they do not depend on them. Do not push the payloads before this is decided.
- [x] The S04 to S06 code was committed under Phase 3 without a Phase 3 review of its algorithms. Re-review it in Phases 4 to 6 against each stage's own gate.
- [x] Distributed and multi-stage runs are not done. The 1k/10k/50k measurements are an S04-only local functional run (1,000 / 10,000 / 50,000 works accepted, counts match the cohort README). They show no scaling behavior. No canonical author or edge counts exist for those cohorts. To run more: a registered script (infra-engineer authors it, a constitutional diff registers it) and a recorded passing commit (`67f0556` now satisfies the commit part).
- [x] hadoop-engineer minor items: the new `DblpCohortRun` test checks only 20 rows from one cohort (its name overstates that); `main` prints every Hadoop counter and several read 0 under the local runner; the nine measurement runs happened before a formatting-only reformat.
- [x] Constitutional items for factory-engineer, for you to decide later:
  - `format-scala.sh` runs `scalafmtOnly` with a relative path that each project resolves under its own base, so it errors on module writes and leaves empty folders (open item C1 in `repairs.md`). The `sbt check` format gate still catches unformatted code.
  - `CLAUDE.md` does not list `crossModuleTests` or `datasetValidation` in its project table.
  - Guard hook text-match false positives (heredocs and redirects that mention protected paths).
- [x] Carried from Phase 2: F3 and F4 (AWS-test exclusion and Spark/Hadoop on the cross-module classpath) before S12; the vulnerability scanner gap (no approved scanner; OSV lookup only for the two new libraries); Typesafe Config may clash with a copy on the EMR classpath (unverified).
- [x] Crossref March 2026 public data file: snapshot date, byte-exact size and checksum are unverified. OpenAlex publishes no per-file checksums. No full-snapshot checksum was observed for any dataset.

## 5. Accepted commit hash

See [commit.txt](commit.txt) (from `git log`) and the hash row of [commit.md](commit.md).
