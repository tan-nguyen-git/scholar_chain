# Phase 3 review findings

## CURRENT STATUS (orchestrator, 2026-11-04, Claude takeover): read this first

The sections below are an append-only history. Where they conflict with this block, this block is current.

- **Latest independent verdict: S13 invocation 05, APPROVE WITH FINDINGS** (`reports/code-reviewer-05.md`), covering hadoop-engineer 02, these status edits, and whole-phase readiness. Ready for the human gate on condition that the human decides two items: (1) whether the S04 to S06 production code ships in the Phase 3 commit, and (2) the ORCID payload exclusion or rights. Open minor items 3 to 5 are hadoop-engineer's (thin test, counter printing, measurement process gaps); item 6 is C1.
- **Previous independent verdict: S13 invocation 04, APPROVE WITH FINDINGS** (`reports/code-reviewer-04.md`), reviewed against the professor's bounded-subset clarification (`professor-clarification-work-order.md`).
- **The ORCID acquisition blocker (invocation 01 BLOCKER, repair status "remains open", follow-ups 03 to 06) is RESOLVED for local Phase 3 validation.** The assignment does not require the five bulk-file XML records, so the criterion that produced the REJECT no longer applies. Invocation 01 and 03 REJECT verdicts remain correct as history for the criteria they used. The professor is not represented as approving the API method or its terms.
- **Finding 2 (test ownership) is RESOLVED**, verified by `reports/code-reviewer-03.md`.
- **Still open, MAJOR, non-blocking for local work:** redistribution rights for the API-derived ORCID JSON payloads (`datasets/samples/orcid/`) are unresolved. Do not commit or publish those payload files until the human confirms rights or excludes them from distributed repository contents. This needs a human decision.
- **Hadoop JSONL cohort ingestion is implemented** (`modules/hadoop`, with a test over authentic cohort JSONL). Wording in `reports/experiments/scale-v1-plan.md` and in earlier sections that calls S04, S05 or S06 "pending" or "not implemented" predates the integration smoke in `command-output.md` Section I.
- **Not done, and not claimed:** distributed (EMR) measurements, canonical author and edge counts for the 1k/10k/50k cohorts (they are DBLP-only; no identity resolution exists for them), and any scaling conclusion. AWS work is set aside at the human's instruction.
- **Scope note for the human:** the tree also holds Hadoop, entity-resolution and Spark production code (S04 to S06) that the spec schedules for Phases 4 to 6. It was added during Phase 3 takeover work. It passes `sbt check`, but it has not had a full Phase 3 review as a deliverable of this phase. See the decision list in the final report.

## S13 invocation 01 — REJECT

Reviewer report: `reports/code-reviewer-01.md`.

1. **BLOCKER — ORCID samples are not from the CC0 Public Data File.** The current five samples are ORCID Public API responses (`api-2026-11-04`), and the manifest says repository redistribution is unresolved. The reviewer requires an actual bounded excerpt from the official Public Data File, with source version, checksum, provenance, documentation, and validation updated. Owner: dataset-engineer; blocked on the human-provided excerpt.
2. **MAJOR — test ownership violation.** Codex authored `tests/contracts/SharedWireContractSpec.scala`, while `docs/agents.md` section 3 assigns `tests/**` to test-engineer. The test-engineer audited but did not adopt the file in invocation 01. Owner: test-engineer to materially adopt or re-author it, then rerun `sbt check`.

No floor-invariant weakening was evidenced in the files and reports the reviewer inspected, but the reviewer could not verify a complete diff. The review is not an approval. Required next gate: resolve both findings, rerun `sbt check`, then obtain a fresh S13 review.

## Repair status

- Finding 1 remains open: the human selected attachment of a small CC0 Public Data File excerpt, but no records have arrived. Dataset-engineer invocation 02 remains blocked.
- Finding 2 was verified as resolved by the S13 re-review in `reports/code-reviewer-03.md`: test-engineer invocation 02 re-authored and strengthened the test under `tests/**` and reran `sbt check` successfully.
- The re-review verdict remains **REJECT** because the ORCID sample is still API-derived. Once the excerpt is available and dataset-engineer completes S03, rerun `sbt check` and obtain a fresh full S13 review. The invocation 03 re-review was limited to the test ownership repair and the open ORCID finding; it did not reinspect the full repository.

## S13 follow-up — ORCID retrieval attempt

- Dataset-engineer invocation 03 attempted to reach the official Figshare article API and download host, but DNS resolution failed for `api.figshare.com` and `ndownloader.figshare.com` from the workspace. No dataset files were changed.
- ORCID's bulk-data documentation describes archive-based XML records without an individual-record endpoint; the current announcement offers full Figshare download or BigQuery exploration. BigQuery is outside this phase's local-only boundary.
- The screenshot verifies licensing/file metadata but contains no record excerpt. Finding 1 remains open; see `reports/dataset-engineer-03.md`. The phase is not ready for human approval or commit.

## S13 follow-up — network scope and alternative dataset assessment

- Dataset-engineer invocation 04 tested seven official hosts spanning ORCID, Figshare, DOI, DataCite, OpenAlex, and Crossref. Every bounded DNS/HEAD check failed with `curl: (6) Could not resolve host`; this is environment-wide, not Figshare-only. See `reports/dataset-engineer-04.md`.
- No single-record Public Data File route or usable HTTP range access could be verified. The current summary archive is 57,290,954,546 bytes; no full download was attempted.
- ROR is a CC0 individual-record source for institutions and can link through ROR IDs already present in affiliation metadata. It cannot substitute for ORCID person/work evidence and does not resolve the current API sample redistribution finding. No dataset selection was changed pending human decision.
- All other Phase 3 dataset artifacts remain as previously validated. No sample was acquired, so this invocation made no dataset changes and did not rerun tests. The last recorded `sbt check` passed before this investigation; a fresh check and independent review are required after actual sample changes.

## S13 follow-up — approved network retry and bounded range probe

- The earlier host resolution errors came from the restricted sandbox. With approved elevated access, the official Figshare article API returned valid metadata for article 34697766, its CC0 license, and the current 57,290,954,546-byte summaries asset. A 1 KiB Range request returned HTTP 206; a 1 MiB range was listed as a tar prefix and contained bucket `000` only. This distinguishes the earlier network restriction from an invalid URL, authentication failure, or unavailable data.
- The 2026 article description confirms record paths `ORCID_2026_10_summaries/<suffix>/<orcid>.xml`, without a `-summary` suffix. Required suffix buckets are 035, 147, 325, 532, and 797. No record-level endpoint or archive index was found. Reaching bucket 797 may require about 45.8 GB if bucket order is lexical and roughly uniform; this is explicitly an unverified estimate. No bulk transfer was started.
- 2025 and 2024 summary assets are smaller (46.33 GB and 38.96 GB) but still large, and the required IDs were not verified in either release. No snapshot change was made.
- The 2017 file is smaller (4.74 GB compressed), but official record submission metadata shows `0000-0001-8079-2797` was created on 2022-07-27, after the 2017-10-01 snapshot cutoff, so 2017 cannot satisfy the five-record sample. Four earlier creation dates do not prove visibility in that snapshot. No historical release substitution was made.
- Exact staged filenames and source members are in `reports/dataset-engineer-06.md`. No dataset files changed, so no repair test or fresh S13 review applies yet. The current-tree `sbt check` passed in this session, but the blocker remains open and the prior REJECT verdict stands.

## S13 follow-up — takeover acquisition attempt

- Dataset-engineer invocation 05 confirmed no local archive/extract exists and no official individual-record Public Data File endpoint is documented. Direct browser attempts for the Figshare article API, official download asset, and DOI also failed. This is consistent with earlier DNS errors; HTTP authentication and response status remain untested because the connection cannot be established.
- The only verified official file route is the 2026 Figshare article / summaries asset listed in `reports/dataset-engineer-05.md`. Obtaining five entries from it still requires reading the full 57.3 GB compressed archive; no download was attempted.
- The orchestrator ran current-tree `sbt -batch check` successfully (322 core, 3 cross-module, 40 dataset tests; exit 0). This is baseline validation only and does not resolve ORCID provenance. No source files changed, so no new independent review was requested. The prior S13 verdict remains REJECT until the five actual PFD records are incorporated.

## S13 invocation 04 — APPROVE WITH FINDINGS (revised criteria)

Reviewer report: `reports/code-reviewer-04.md`.

The professor's bounded-subset clarification removes the internal presumption that the five ORCID samples must come from bulk Public Data File XML. The assignment/spec does not require bulk XML or those five record IDs. The revised implementation uses authentic ORCID Public API profiles discovered from explicit DBLP author ORCID assertions on DOI-selected works. It does not claim that the professor approved the API route or its terms. The original invocation 01 REJECT and its historical evidence remain unchanged.

The reviewer accepted the local implementation against the revised criteria. The real-source integration processes 5 DBLP publications and 13 author mentions; accepts all 13 (8 via stable OpenAlex author IDs, 5 via ORCID); emits 5 complete publication teams; records 3/5 ORCID work-list DOI corroborations and 2 missing corroborations; and produces 12 local coauthor edges. This is a functional local smoke only, not distributed scaling evidence.

**MAJOR finding — ORCID payload redistribution rights are unresolved.** The API payload files are not CC0 Public Data File records. `datasets/samples/orcid/SAMPLES.md` records the public API terms and explicitly says those terms do not establish general redistribution rights. The reviewer approves local implementation with this limitation preserved, but the JSON payloads must not be committed or published until rights are confirmed or the payloads are excluded from the distributed repository contents. Owner: dataset-engineer for packaging; human architect for any rights decision.

Disposition: the bounded ORCID acquisition/enrichment implementation blocker is resolved for local Phase 3 validation; the sample redistribution gate remains open. No sample files were committed or published. The separate scale-performance task remains pending; local timings do not demonstrate distributed scalability.
