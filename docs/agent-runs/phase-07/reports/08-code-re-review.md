# Phase 7 report 08: fresh code-reviewer re-review (stage S13)

The orchestrator assembled this from code-reviewer's final report of 2026-11-10, condensed. The reviewer used Read, Grep and Glob only, and had no diff, because `modules/storage` is untracked. It checked test results against `target/phase7-logs/check-final.log`.

STATUS: COMPLETE. Files created or modified: none.

**VERDICT: APPROVE WITH FINDINGS.**
- Conditions C1-C4 from report 06 are all closed.
- H1, M1-M4, F2, F3, L4 and L5 are fixed in code, with passing tests.
- No regression was found.
- Gate item 7 is supported.
- One condition remains for closing the phase, not for gate 7: P1, now done in report 07.

## Conditions

- **C1, H1 with a real filter test: CLOSED.**
  - `VectorMetadataCodec.scala:150-151, 170-218`.
  - `Loaders.scala:245-249, 262-266, 468`.
  - `GraphExport.scala:70`.
  - Tests: `LoaderReviewRepairSpec.scala:277-375` and `SparkExportToStorageLoadContractSpec.scala:505-652`, which ran 36 real queries.
- **C2, M1 with a test of more than 50 rejections: CLOSED.**
  - `LoadContext.scala:147-195`.
  - `NeptuneLoader.scala:127-129, 162-170, 251, 333, 341`.
  - `Loaders.scala:304-306, 386`.
  - Test: `LoaderReviewRepairSpec.scala:379-459`.
- **C3, M2 and M3: CLOSED.**
  - M2: `NeptuneLoader.scala:66-67, 213-218`, tested in `AdversarialStorageLoadSpec.scala:403-462` and the contract spec at `:702-747`.
  - M3: `DynamoServingTable.scala:71, 85-86, 246-262`.
- **C4, raw `sbt check` recorded: CLOSED.** It is in `command-output.md`.

## Findings re-checked

- **H1: FIXED.** Every routed index shares DocumentType, SubjectId, WindowStartYear, WindowEndYear and RunId, so `kind`, `windowId`, `subjectId` and `runId` pass. No name the producer declares today is wrongly refused.
- **M4: FIXED.** The registeredAt-hash concern is resolved:
  - `sameRegistration` leaves out registeredAt, objectVersionId and provenance (`Loaders.scala:963-971`).
  - A rerun makes zero registry puts (`LoaderReviewRepairSpec.scala:630-651`).
- **L4: FIXED.** The zero-row assumption holds: an empty object is written only when the manifest promises 0 rows and the directory exists.
- **F2, F3, L5: FIXED.** The real-export prepare reports 54 of 54 with 0 rejected.
- **test-engineer integrity.** Every adversarial refusal asserts its reason, and positive controls exist. No weakened assertion was found in the current text. A before and after comparison is unverified, because there was no diff.

## Gate items, as assessed

| Gate | Assessment | Evidence |
|---|---|---|
| 1 | SUPPORTED | `VectorMetadataCodec.scala:70-71, 314-358`; `Phase7GateSpec.scala:109-145` |
| 2 | SUPPORTED, the M2 caveat now closed | `NeptuneLoader.scala:104-107`; `Phase7GateSpec.scala:147-176` |
| 3 | SUPPORTED, L6 caveat open | `Phase7GateSpec.scala:178-198`; 153 edges traceable |
| 4 | SUPPORTED | `DynamoServingTable.scala:193-243`; `Phase7GateSpec.scala:203-252` |
| 5 | SUPPORTED, registry included | `LoaderReviewRepairSpec.scala:630-651`; `Phase7GateSpec.scala:254-283` |
| 6 | SUPPORTED | `AwsIntegrationSpec.scala:50-60`; `Phase7GateSpec.scala:285-291`; 4 tests CANCELED |
| 7 | SUPPORTED by this review | This report |
| 8 | SUPPORTED | `check-final.log`: EXIT=0, 1,779 tests, 0 failed, at 14:57:38 |

L6 is the gap left on gate 3: supporting work ids are present on each edge, but they are not checked against the loaded Work nodes.

## New findings

- **P1, MEDIUM, process.** No owner reports for the repair wave were recorded. Closed by the orchestrator in report 07.
- **L1, LOW, pre-existing. Owner: storage-engineer.** `NeptuneBulkLoadWriter.readAll` (`NeptuneLoader.scala:254-271`) never calls `countCheck`. A partial export would generate bulk files and report success. Fix this before any bulk load (S15/S16).
- **L2, LOW. Owner: storage-engineer.** The bulk-load manifest's `rejectedCount` leaves out decode refusals (`OpenCypherCsv.scala:336, 390`).
- **I1, INFO.** Filterable names are checked against all five indexes, so any filter name later added for one kind only will be refused. This fails closed. The producer-side test in `CommunityBridgePathSpec.scala:430-434` uses the weaker "some index" rule; spark-engineer may align it.
- **I2, INFO. Owner: storage-engineer.** The gate-1 test uses `isAllowedKey` (`Phase7GateSpec.scala:129`). It should use the strict `isWritableKey`.
- **I3, INFO.** `register` checks and then writes, so two loads running at once could get a false ConditionFailed. This fails closed.
- **I4, INFO.** A row's own run id is not compared with the run in its path. It is now labelled honestly (M3). No action is proposed without a decision.
- **I5, INFO.** The `rowIndex` of a vector-prepare refusal is the position among decoded rows, not the source row (`Loaders.scala:311-365`). It affects diagnosis only.
- **I6, INFO. Owner: documentation-engineer.** `docs/storage.md:233` and `:325` still say two things are unverified. Both are now verified.
- **I7, INFO.** `docs/agent-runs/phase-06/commit.md` has one uncommitted deleted line, and that file is human-owned. The human should confirm the edit.
- **Carried:** the real S3 Vectors filter wire form and the service limits remain UNVERIFIED.
