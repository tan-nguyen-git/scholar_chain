# Phase 7 report 06: code-reviewer, stage S13 read-only review of S07

The orchestrator assembled this from code-reviewer's final report of 2026-11-10. The content
follows that report. The reviewer had Read, Grep and Glob only, and ran no commands. It took the
13:44:58 `sbt check` counts from the work order. Their raw output is now recorded in
`command-output.md`.

STATUS: COMPLETE. OWNER: code-reviewer. Files created or modified: none.

**VERDICT: APPROVE WITH FINDINGS, with conditions.** The seven step (f) repairs are real in code.
Five are fully fixed, and defects 5 and 7 are partial. The Spark change for human decision 10 is
correct. Gate item 7 is not to be ticked until conditions C1-C4 close and a fresh reviewer
verifies the repair.

## Report 05's six findings

- **F1. CONFIRMED, and widened (see H1).**
  - The defect-7 test asserts only `isAllowedKey && isFilterableKey`
    (`tests/contracts/SparkExportToStorageLoadContractSpec.scala:482-489`).
  - The translated list from `checkDeclaredFilterable` is discarded, because it is bound with `_ <-`
    (`Loaders.scala:236-239`). The index filter set comes from `indexName.filterFields`
    (`Loaders.scala:559`).
  - Every translated target is in every index's `filterFields` (`core model/Vectors.scala:98-175`).
  - However, the producer also declares `identityPolicyVersion` and `graphPolicyVersion`, and
    neither field is in any index's `filterFields`.
- **F2. CONFIRMED, residual. LOW.** `RunScope` accepts a path with no `run=` segment
  (`AnalyticRows.scala:125-129, 147-157`). This needs a human decision only if non-Spark layouts
  are expected.
- **F3. CONFIRMED, with a narrower effect. LOW.** `identifierFact` drops a malformed id with no
  counter and no log (`Loaders.scala:433-438`).
  - On COLLABORATION_PATH, core requires both researcher ids, so a malformed one is refused, though
    with a misleading reason.
  - The real silent case is `venueId` on WORK, plus `institutionId` if it is ever emitted.
  - Recommended: treat only the producer's sentinel `"none"` (`SemanticSummaries.scala:339`) as
    absent, and refuse or count any other malformed id.
- **F4. CONFIRMED, and widened. LOW. Owner: test-engineer.** There are seven stale "LEFT FAILING
  ON PURPOSE" comments, not one:
  - `AdversarialStorageLoadSpec.scala:110, 143, 173, 247, 272, 597`
  - `SparkExportToStorageLoadContractSpec.scala:465`
- **F5. CONFIRMED, process only.** There is no diff to review, so the reviewer read whole files.
- **F6. CONFIRMED. INFO.** `identifierOf` uses a fixed field list (`AnalyticRows.scala:47-60`). It
  affects diagnosis only.

## The seven step (f) defects, traced through code, not comments

1. **Wrong identifier: FIXED.** Each row is validated (`Loaders.scala:127`) and decoded through the
   core codec (`AnalyticRows.scala:66-67`). The item is built from the re-encoded record
   (`Loaders.scala:137-141`).
2. **No provenance: FIXED.** Decoding refuses the row. Residual: see M3.
3. **Curated loader validated nothing: FIXED** (`Loaders.scala:640-652, 667-676`). Residual: see L4.
4. **sortKey: FIXED** (`Loaders.scala:77-85`).
5. **Run scope: PARTIAL.** The DynamoDB loader, vector prepare and curated loader check it. The
   Neptune loader and the bulk writer do not. See M2.
6. **Venue sentinel: FIXED** (`Loaders.scala:504, 433-438`).
7. **filterableMetadata: PARTIAL.** Translation and refusal exist
   (`VectorMetadataCodec.scala:118-173`), but a name that no index can filter on is still
   accepted. See H1.

## Spark change for human decision 10: CORRECT

- `keepCounted` makes two `count()` calls and no `.head()` (`SemanticSummaries.scala:83-88`).
  There is no allow-list entry for it.
- A null `keep` value is counted as dropped. `KeepCountedSpec.scala:49-69` covers this.
- The balance checks are at `AnalyticsRun.scala:529-556`. Further tests cover the change in
  `SemanticSummaryDropSpec.scala:90-177` and `CommunityBridgePathSpec.scala:418-426`.
- The limitation is stated at `GraphExport.scala:85-88`.
- No tracked file under `tests/**` was edited by spark-engineer.

## Findings, by severity

### H1, HIGH: human decision 9 is not fully implemented

The producer declares `identityPolicyVersion` and `graphPolicyVersion` as filterable. Three things
combine:

- `honouredFilterFields` accepts any `VectorFilterField` wire name
  (`VectorMetadataCodec.scala:133-139`).
- No index's `filterFields` contains either name (`Vectors.scala:98-175`).
- A `VectorQuery` filter on any field outside `filterFields` is refused (`Vectors.scala:648-657`,
  `S3VectorsStore.scala:196-207`).

The manifest's promise therefore holds in name only. The failure is loud at query time, not
silent. Fixes needed:

- storage-engineer checks each translated field against the routed index's `filterFields`.
- The human, or domain-engineer, decides whether the policy versions belong in `filterFields`.
- test-engineer replaces the name-only assertion with a real filter query that is shown to select
  records.

### M1, MEDIUM: the capped rejection sample is used as the true count

- `decodeAll` keeps at most 50 rejections (`TableRowSourcePort.scala:130-133, 147`), and
  `LoadAccumulator.add` uses that sample's size as `rowsRejected` (`LoadContext.scala:132`).
- `TableLoadResult` requires `outcomes.total == rowsRead - rowsRejected` (`Storage.scala:266`).
- With more than 50 decode failures, the Neptune loader, `S3VectorsLoader.prepareTable` and
  `NeptuneBulkLoadWriter.addClass` return a misleading "counts do not add up" error, after their
  writes have already been sent.
- Fix: count `rowsRead - rows.size`, and add a test with 51 malformed rows.

### M2, MEDIUM: no run-scope guard on Neptune

- Affected code: `NeptuneLoader.scala:48-67, 181-207`.
- The bulk files, the bulk manifest and the LoadReport are keyed by `context.sourceRunId`
  (`NeptuneLoader.scala:196, 247, 273`).
- The defect-5 test covers DynamoDB only.
- Fix: add `RunScope.checkAll` to the Neptune loader and the bulk writer, plus a Neptune test.

### M3, MEDIUM: the serving item's `sourceRunId` attribute holds the load run id

- The attribute is written at `DynamoServingTable.scala:73` from `LoadContext.scala:62`. The record
  embedded in the item keeps its true provenance.
- No test asserts this attribute.
- Fix: write the source run id instead, and add a test.

### M4, MEDIUM: curated registration failures are not handled

- The registry write's outcome is discarded (`Loaders.scala:777`).
- `register` runs even after a Conflict (`Loaders.scala:723`, `S3ObjectStore.scala:63-64`).
- The registry hash covers `registeredAt` (`DynamoItems.scala:191-196`, `Loaders.scala:765`), so a
  rerun's registration is a Conflict that is silently swallowed. The "curated isNoOp" evidence
  therefore says nothing about the registry.
- Fix: skip registration on a Conflict, and surface the registry outcome in the counts.

### Low and info

- **L1:** F3.
- **L2:** F2.
- **L3:** the stale comments in F4.
- **L4:** when every row is refused, an empty curated object is still written and registered with
  recordCount 0 (`Loaders.scala:697, 723`).
- **L5:** loaders trust `LoadContext.sourceRunId` and never compare it with
  `manifest.provenance.pipelineRunId` (`LoadManifests.scala:28`).
- **L6 (INFO):** an edge's supporting work ids are present on the edge, but are not checked
  against loaded Work nodes (`NeptuneStatements.scala:181-188`).
- **L7 (INFO):** `checkAll` runs after the name and key checks, not first as report 05 says
  (`Loaders.scala:58-88`).

## Phase 7 gate items, as assessed by the reviewer

1. **Long text is not in vector metadata: SUPPORTED.** See `VectorMetadataCodec.scala:68-69,
   215, 263-307` and the test at `Phase7GateSpec.scala:108`.
2. **Neptune identifiers match Spark identifiers: SUPPORTED, with the M2 caveat.** See
   `NeptuneLoader.scala:95`, `OpenCypherCsv.scala:283, 302-304`, `Phase7GateSpec.scala:146` and
   `AdversarialStorageLoadSpec.scala:213-243`.
3. **COAUTHORED_WITH edges trace to works: SUPPORTED, with the L6 caveat.** See
   `NeptuneGraphModel.scala:167-197` and `Phase7GateSpec.scala:177`.
4. **DynamoDB keys support the access patterns: SUPPORTED.** See
   `DynamoServingTable.scala:181-238` and `Phase7GateSpec.scala:202`.
5. **Loaders are idempotent: SUPPORTED for stored elements, NOT demonstrated for registry
   entries (M4).** See `Phase7GateSpec.scala:253` and report 03 section 3.
6. **AWS integration tests are bounded and separately enabled: SUPPORTED.** See
   `AwsIntegrationSpec.scala:50-64, 208-210` and `Phase7GateSpec.scala:284-289`.
7. **The reviewer approves schema and failure handling: NOT YET.**
8. **`sbt check` passes: reported to the reviewer, not verified by it.** The raw output is now in
   `command-output.md`.

## Boundaries

- storage depends on core only (`build.sbt:260-262`), and rag depends on core only
  (`build.sbt:291-294`).
- No forbidden imports were found by grep. Core main code imports no AWS, Parquet or Hadoop class.
- No ownership violation was found. No hook, settings or constitutional file is in the change set.
- Not reviewed in depth: the core config and enum edits.

## Conditions before gate item 7

- **C1:** H1 is fixed, with a real filter test.
- **C2:** M1 is fixed, with a test of more than 50 rejections.
- **C3:** M2 and M3 are fixed, or the human accepts each in writing.
- **C4:** the raw `sbt check` output is recorded. This is now done in `command-output.md`.

A fresh reviewer then verifies the repair.

**Human decisions requested by the reviewer:**

- whether the policy versions become index filter fields (H1);
- the sentinel-only policy for F3;
- whether non-Spark reference layouts must be guarded (F2).
