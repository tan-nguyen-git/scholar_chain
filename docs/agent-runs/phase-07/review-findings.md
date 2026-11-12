# Phase 7 review findings

Assembled by the orchestrator on 2026-11-11 from files that already exist (the agent reports in `reports/`, the logs under `target/phase7-logs/`, `STATE.md`, `commit.md`). Excerpts are verbatim; nothing is summarised or reconstructed beyond what is said. This phase did not write a `review-findings.md` at the time; the findings are in the reviewer reports listed below.

The reviewers (code-reviewer) have no write tools and ran no command; their findings are by reading (see each report for what it could not verify).

| report | verdict line(s) |
|---|---|
| [06-code-review.md](reports/06-code-review.md) | **VERDICT: APPROVE WITH FINDINGS, with conditions.** The seven step (f) repairs are real in code. |
| [08-code-re-review.md](reports/08-code-re-review.md) | **VERDICT: APPROVE WITH FINDINGS.** |

## 06-code-review.md

Findings section, verbatim (lines 69-137 of the report):

> ## Findings, by severity
>
> ### H1, HIGH: human decision 9 is not fully implemented
>
> The producer declares `identityPolicyVersion` and `graphPolicyVersion` as filterable. Three things
> combine:
>
> - `honouredFilterFields` accepts any `VectorFilterField` wire name
>   (`VectorMetadataCodec.scala:133-139`).
> - No index's `filterFields` contains either name (`Vectors.scala:98-175`).
> - A `VectorQuery` filter on any field outside `filterFields` is refused (`Vectors.scala:648-657`,
>   `S3VectorsStore.scala:196-207`).
>
> The manifest's promise therefore holds in name only. The failure is loud at query time, not
> silent. Fixes needed:
>
> - storage-engineer checks each translated field against the routed index's `filterFields`.
> - The human, or domain-engineer, decides whether the policy versions belong in `filterFields`.
> - test-engineer replaces the name-only assertion with a real filter query that is shown to select
>   records.
>
> ### M1, MEDIUM: the capped rejection sample is used as the true count
>
> - `decodeAll` keeps at most 50 rejections (`TableRowSourcePort.scala:130-133, 147`), and
>   `LoadAccumulator.add` uses that sample's size as `rowsRejected` (`LoadContext.scala:132`).
> - `TableLoadResult` requires `outcomes.total == rowsRead - rowsRejected` (`Storage.scala:266`).
> - With more than 50 decode failures, the Neptune loader, `S3VectorsLoader.prepareTable` and
>   `NeptuneBulkLoadWriter.addClass` return a misleading "counts do not add up" error, after their
>   writes have already been sent.
> - Fix: count `rowsRead - rows.size`, and add a test with 51 malformed rows.
>
> ### M2, MEDIUM: no run-scope guard on Neptune
>
> - Affected code: `NeptuneLoader.scala:48-67, 181-207`.
> - The bulk files, the bulk manifest and the LoadReport are keyed by `context.sourceRunId`
>   (`NeptuneLoader.scala:196, 247, 273`).
> - The defect-5 test covers DynamoDB only.
> - Fix: add `RunScope.checkAll` to the Neptune loader and the bulk writer, plus a Neptune test.
>
> ### M3, MEDIUM: the serving item's `sourceRunId` attribute holds the load run id
>
> - The attribute is written at `DynamoServingTable.scala:73` from `LoadContext.scala:62`. The record
>   embedded in the item keeps its true provenance.
> - No test asserts this attribute.
> - Fix: write the source run id instead, and add a test.
>
> ### M4, MEDIUM: curated registration failures are not handled
>
> - The registry write's outcome is discarded (`Loaders.scala:777`).
> - `register` runs even after a Conflict (`Loaders.scala:723`, `S3ObjectStore.scala:63-64`).
> - The registry hash covers `registeredAt` (`DynamoItems.scala:191-196`, `Loaders.scala:765`), so a
>   rerun's registration is a Conflict that is silently swallowed. The "curated isNoOp" evidence
>   therefore says nothing about the registry.
> - Fix: skip registration on a Conflict, and surface the registry outcome in the counts.
>
> ### Low and info
>
> - **L1:** F3.
> - **L2:** F2.
> - **L3:** the stale comments in F4.
> - **L4:** when every row is refused, an empty curated object is still written and registered with
>   recordCount 0 (`Loaders.scala:697, 723`).
> - **L5:** loaders trust `LoadContext.sourceRunId` and never compare it with
>   `manifest.provenance.pipelineRunId` (`LoadManifests.scala:28`).
> - **L6 (INFO):** an edge's supporting work ids are present on the edge, but are not checked
>   against loaded Work nodes (`NeptuneStatements.scala:181-188`).
> - **L7 (INFO):** `checkAll` runs after the name and key checks, not first as report 05 says
>   (`Loaders.scala:58-88`).
>

## 08-code-re-review.md

Findings section, verbatim (lines 31-40 of the report):

> ## Findings re-checked
>
> - **H1: FIXED.** Every routed index shares DocumentType, SubjectId, WindowStartYear, WindowEndYear and RunId, so `kind`, `windowId`, `subjectId` and `runId` pass. No name the producer declares today is wrongly refused.
> - **M4: FIXED.** The registeredAt-hash concern is resolved:
>   - `sameRegistration` leaves out registeredAt, objectVersionId and provenance (`Loaders.scala:963-971`).
>   - A rerun makes zero registry puts (`LoaderReviewRepairSpec.scala:630-651`).
> - **L4: FIXED.** The zero-row assumption holds: an empty object is written only when the manifest promises 0 rows and the directory exists.
> - **F2, F3, L5: FIXED.** The real-export prepare reports 54 of 54 with 0 rejected.
> - **test-engineer integrity.** Every adversarial refusal asserts its reason, and positive controls exist. No weakened assertion was found in the current text. A before and after comparison is unverified, because there was no diff.
>
