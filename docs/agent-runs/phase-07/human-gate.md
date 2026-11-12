# Phase 7 human gate (spec name: human-gate.md)

Assembled by the orchestrator on 2026-11-11 from files already in this directory and from `git log`. It exists so the evidence appears under the file name the specification lists (`human-gate.md`). Nothing here is new evidence: excerpts are verbatim, counts and hashes are read from the named files or from git, and where the original record is silent this file says so. The original files are unchanged and remain the authority (`human-decision.md` (human-owned) and `commit.md`). No human decision was edited.

The specification asks the human-gate file to state: what was reviewed; what was accepted or rejected; any manual changes; any remaining risk; the accepted commit hash (spec lines 2800-2806). Below, each item points to where this phase recorded it, with the recorded text quoted. Where the phase recorded nothing for an item the line says so; no text is invented.

## 1. What was reviewed

Reviewer findings: [review-findings.md](review-findings.md). Gates and scope as recorded:

### From `human-decision.md`: Phase 7 gate, from the specification (lines 1424-1434)

Tick a box only after you have checked it yourself. The orchestrator fills in the evidence line; it does not tick the box.

- [x] Long text is not stuffed into vector metadata. Evidence:
  - `VectorRecord` has no text field, and the metadata key set is closed and capped (`modules/storage/.../vectors/VectorMetadataCodec.scala:70-71, 314-358`).
  - Gate test: `Phase7GateSpec.scala:109-145`, passed in `target/phase7-logs/check-final.log`.
  - Reviewer: SUPPORTED (reports 06 and 08).
- [x] Neptune graph identifiers match Spark output identifiers. Evidence:
  - Rows are decoded through the core codec and ids are copied unchanged (`NeptuneLoader.scala:104-107`, `OpenCypherCsv.scala:283, 302-304`).
  - Tests: `Phase7GateSpec.scala:147-176`, plus the contract test over the real producer (30 nodes, 184 edges).
  - The run-scope gap M2 is closed (report 08).
- [x] COAUTHORED_WITH edges can be traced to supporting work evidence. Evidence:
  - Code: `NeptuneGraphModel.scala:167-197`. Test: `Phase7GateSpec.scala:178-198`.
  - Contract log: "153 COAUTHORED_WITH edges, every one traceable".
  - **Caveat L6, still open:** supporting work ids are present on each edge, but are not checked against the loaded Work nodes.
- [x] DynamoDB keys support the stated access patterns. Evidence:
  - Key design: `DynamoServingTable.scala:193-243`. The manifest sort key is checked (`Loaders.scala:77-85`).
  - Tests: `Phase7GateSpec.scala:203-252`, and the contract test (346 rows, 346 items).
  - Reviewer: SUPPORTED.
- [x] Loaders are idempotent. Evidence:
  - Storage: `S3ObjectStore.scala:58-68` and `DynamoServingTable.scala:83-111`.
  - Registry, which now counts too (M4): `Loaders.scala:870-885, 963-971`.
  - Tests: `Phase7GateSpec.scala:254-283` and `LoaderReviewRepairSpec.scala:630-651`.
  - Real-export pass 2 is a no-op on every target, registry included (report 07 C).
- [x] AWS integration tests are bounded and separately enabled. Evidence:
  - The flag is `-Dscholarchain-storage.integration=true` (`AwsIntegrationSpec.scala:50-60`). Test: `Phase7GateSpec.scala:285-291`.
  - The 4 tests are CANCELED by default in the final gate run.
  - No AWS service was contacted in this phase.
- [x] The reviewer approves schema and failure-handling behaviour. Evidence:
  - The first review (report 06) gave APPROVE WITH FINDINGS, with conditions C1-C4.
  - The fresh re-review (report 08) gave APPROVE WITH FINDINGS. C1-C4 are closed and H1, M1-M4, F2, F3, L4 and L5 are fixed. No HIGH or MEDIUM code defect is open.
  - What remains is LOW and INFO (L1, L2, I1-I7); see the open findings below.
- [x] `sbt check` passes (CLAUDE.md definition of done). Evidence:
  - The full `sbt -Dsbt.color=false check` gave EXIT=0, completed 2026-11-10 14:57:38, in 1370 s.
  - Tests: 1,779 run, 0 failed, 0 ignored, and 4 canceled (the AWS integration tests).
  - `markTestRun` wrote the marker at 14:57.
  - Raw lines are in `command-output.md` ("Review repairs and the final gate run"). The log is `target/phase7-logs/check-final.log`.

### From `commit.md`: Scope

- **Storage adapters and loaders** in `modules/storage`:
  - S3 curated copy, with a registry.
  - Neptune: an openCypher bulk-CSV generator and a `neptunedata` adapter.
  - The DynamoDB serving table.
  - S3 Vectors.

  They use the low-level AWS SDK v2 and `parquet-hadoop`. Verification uses in-memory fakes, and the bounded AWS integration tests are disabled by default.
- **Core contracts** in `modules/core`: storage ports, operational records, vector types, and golden files.
- **Spark producer changes** for decisions 10 and 12:
  - The drop counters use `count()` actions, not a driver-bound action.
  - The producer no longer emits unindexable summaries.
  - The manifest declares only `kind` as filterable.
- **Tests:** adversarial and cross-module contract tests over the real producer.
- **Build:** the `build.sbt` wiring and the dependency ledger, with its security floors.
- **Documentation:** `docs/storage.md` and the Phase 7 run records (`prompt.md`, `STATE.md`, `command-output.md`, `human-decision.md`, reports 01-08).
- **Also included:** the human's own edit to `docs/agent-runs/phase-06/commit.md` (one line removed), which the human confirmed in finding I7.

### From `commit.md`: Evidence verified immediately before the commit

- **`sbt check`:** EXIT=0 at 2026-11-10 14:57:38, 1370 s. 1,779 tests, 0 failed, 0 ignored, 4 canceled; the 4 are the AWS integration tests. `markTestRun` wrote the marker at 14:57. No Scala source in `modules/` or `tests/` was newer than the marker at commit time.
- **Review:** APPROVE WITH FINDINGS (report 06). The fresh re-review (report 08) also gave APPROVE WITH FINDINGS, with conditions C1-C4 closed.
- **Staging:** paths were staged explicitly, not with `git add -A`. 90 files changed.

## 2. What was accepted or rejected

### From `human-decision.md`: Decisions you already gave, 2026-11-08, recorded before implementation

These were answered in chat before any agent wrote code and are recorded verbatim in `prompt.md` section 4. Confirm, correct or replace each one.

1. **AWS SDK scope.** Real AWS SDK v2, low-level: `s3`, `dynamodb`, `neptunedata`, `s3vectors`, hand-written `AttributeValue` maps and explicit conditional writes, no `dynamodb-enhanced`. Confirm / correct: Confirmed, covered by the final "Approved" *(recorded by the orchestrator)*.
2. **Parquet reading.** `parquet-hadoop` in `modules/storage`, pinned to the writer version, with a format-agnostic row-source port. Confirm / correct: Confirmed, covered by the final "Approved" *(recorded by the orchestrator)*.
3. **Local verification.** In-memory fakes of the SDK client interfaces only; no Docker, no new test dependency; bounded AWS integration tests written but disabled by default behind an explicit system property. Confirm / correct: Confirmed, covered by the final "Approved" *(recorded by the orchestrator)*.
4. **Load-test input.** A fresh bounded local Spark run on the DBLP 1k cohort, command recorded, loaded through the manifests into the fakes. Confirm / correct: Confirmed, covered by the final "Approved" *(recorded by the orchestrator)*.
5. **Neptune.** Both an openCypher-CSV bulk-load generator and a parameterized `neptunedata` adapter. No cluster contacted. Confirm / correct: Confirmed, covered by the final "Approved" *(recorded by the orchestrator)*.
6. **OpenSearch.** Skipped; the optional tier is not justified by a measured need. Confirm / correct: Confirmed, covered by the final "Approved" *(recorded by the orchestrator)*.
7. **Layout.** Keep the implemented core `SparkOutput` layout; document the deviation from the spec's recommended `nodes/type=.../run_id=...` layout rather than reshaping Phase 6 output. Confirm / correct: Confirmed, covered by the final "Approved" *(recorded by the orchestrator)*.
8. **Placeholders.** Phase 7 fixes the logical resource names and the DynamoDB key design; the embedding dimension stays unset until Phase 8 chooses a model. Confirm / correct: Confirmed, covered by the final "Approved" *(recorded by the orchestrator)*.

### From `human-decision.md`: Decisions raised during the phase that still need you

Filled in by the orchestrator as they arise. Nothing here is decided by an agent.

1. **No approved vulnerability scanner exists.** `docs/agents.md` section 10's allow list names no scanner, so the S21 dependency gate can only be reported as incomplete. What dependency-updater did instead: an OSV.dev advisory lookup on 2026-11-08 over a closure derived by hand from POMs, not a scanner run against a resolved classpath. Options: (a) accept the advisory-lookup limitation as a recorded finding; (b) have factory-engineer add an approved scanner in a constitutional diff, which needs ratification and a session restart. Decide: Approved
2. **The EMR runtime image carries vulnerable compression libraries that no ledger pin can fix.** `emr-spark-8.1.0` ships `snappy-java` 1.1.10.8 (inside CVE-2026-93451, CVE-2026-108106, CVE-2026-116590, fixed in 1.1.10.9) and `aircompressor` 2.0.2 (CVE-2025-67721, fixed in 2.0.3). `sparkAnalytics` consumes both as Provided. The ledger floors protect `modules/storage` only. This belongs to the runtime image, so it is yours or infra-engineer's. Decide: Approved
3. **`ResearcherMetricCache` table.** The specification makes it optional, "when justified by access patterns". The orchestrator deferred it rather than defining it speculatively; storage-engineer reports whether its access-pattern analysis justifies it. Decide: Approved. Read as accepting storage-engineer's recommendation not to add the table now *(recorded by the orchestrator)*.
4. **Service limits are unsourced, and the S3 Vectors filter wire form is a guess.** storage-engineer quotes no service limit, because both of its documentation fetches were refused by the dangerous-command guard's secret-read rule as text-match false positives (refusal text quoted in `reports/01-storage-adapters.md` section 11). Every numeric bound the module enforces is therefore a module contract, stated as such in the code: 500 per graph upsert, 500 per vector batch, 1000 keys per listing page, 1000 items per partition read, 1536 metadata characters, 50,000 rows and 16 MiB per CSV part, 5,000 rows per JSONL object. Separately, the vector metadata filter operators (`$in`, `$gte`, `$lte`, `$and`) are from memory and unverified — storage-engineer names this the single highest-risk unverified assumption in the module. Before any cloud load, someone must confirm from current documentation: (a) max vectors per `PutVectors`, (b) max total and filterable metadata size per vector, (c) permitted dimension range, (d) max user metadata per object, (e) the item-size limit against the largest `record` attribute written. Who confirms these, and do you want a constitutional diff so documentation fetches stop being blocked? Decide: Approved. The "Approved" does not name who confirms the limits. The confirmation stays open and carries into Phase 8, together with the deferred guard fix (item 17) *(recorded by the orchestrator)*.

5. **A real `parquet-hadoop` 1.16.0 defect on local files, already worked around.** Reading a Parquet part file from the local file system through the Hadoop vectored read path fails with `java.io.EOFException: Read past End of File` from `RawLocalFileSystem$AsyncHandler.completed`, before any row is produced. The footer read is unaffected, so a row count succeeds while the row read fails. `StorageHadoopConfiguration.default` now sets `parquet.hadoop.vectored.io.enabled = false`. The setting changes how bytes are read, not which. **This is not storage-specific: any module reading these local exports with this Parquet version will hit it.** Accept the workaround as the project default, or route it further? Decide: Approved

6. **Two hook defects, both constitutional and both factory-engineer's.** (a) The Scala formatter hook reports "Formatting NOT confirmed" on *every* Scala write — about forty times in this one run — because it invokes a per-project task with a repo-relative path from the root, so nine of ten projects fail to resolve it and the hook reads the non-zero exit as failure. The file is in fact formatted (`sbt fmt` and the passing `scalafmtCheckAll` confirm it), and the failures leave empty junk directories in other owners' trees. (b) The dangerous-command guard's secret-read rule blocked three commands that touched no secret: two fetches of public AWS documentation and one heredoc whose Scala *comments* contained the word "credential". The orchestrator hit the same class of false positive today writing a phase record. Neither was bypassed. These need a factory-engineer diff, your ratification and a session restart. Authorize? Decide: Approved

7. **A convention worth recording for other owners.** `ScholarChainConfigLoader` treats any unknown `scholarchain.*` system property as a validation error, so a test or tool flag under that prefix makes configuration loading fail in exactly the run that sets it. storage-engineer's integration flag is therefore `scholarchain-storage.integration` (hyphen, outside the configuration namespace). Record as a project convention? Decide: Approved

8. **Seven defects found by step (f), five of them in code that had already passed a green gate.** test-engineer wrote 32 cross-module and adversarial tests over the *real* producer (the `RealPipeline` `rich` run executes the real Hadoop jobs, `ResolveMain` and Spark `AnalyticsRun` in the test JVM, then loads through the real storage loaders). 25 pass, 7 fail, all 7 real defects in `modules/storage`. Root cause of three of them: `DynamoDbAnalyticsLoader` and `S3CuratedLoader` never decode rows through the core codec although both scaladocs claim they do, so a stale-identifier row becomes a serving item, a row with no provenance is stamped with the load's own provenance, and `S3CuratedLoader.rowsRejected` is structurally always 0 while an invalid row is written to the curated prefix *and registered as valid*. Also: the manifest `sortKey` is never checked; no loader checks a table reference belongs to the run its manifest names (the guard that would stop a stale-run directory loading as fresh). Full evidence in `reports/04-cross-module-contract-tests.md`. Six were routed to storage-engineer for repair on 2026-11-10, with the seventh decided below. Accept the repairs when `sbt check` is green again, or route further: Approved

9. **Decided by the human architect, 2026-11-10 — `filterableMetadata` vocabulary disagreement.** The producer and core's scaladoc use `SemanticSummary` field names (`kind`, `windowId`); the storage consumer writes `VectorFilterField` names (`documentType`, `windowStartYear`); nothing translated, so `kind` was filterable in name only and a runtime filter on it would select nothing. **Decision: the consumer translates and enforces.** `modules/storage` maps the declared summary field names onto the filter-field names it writes, and refuses a manifest declaring a name it cannot honour. `modules/core` and the Spark producer are unchanged; the translation table is storage's responsibility. Routed to storage-engineer as part of the step (f) repair.

10. **Decided by the human architect, 2026-11-10 — two producer-emittable summaries with no valid core representation.** A WORK summary with no publication year (core requires a window for `paper-abstract`) and a COLLABORATION_PATH summary whose status is not FOUND (core requires a positive `pathLength`) are today refused loudly and counted at load time, leaving those subjects permanently absent from retrieval. **Decision: the producer stops emitting them.** spark-engineer does not emit a summary it knows cannot be indexed, so the absence becomes visible upstream in the Spark counters rather than as load-time rejections. Core's invariants are **not** relaxed. storage-engineer's refuse-and-count behaviour stays as a backstop. To be routed to spark-engineer after the storage repair lands, so the two do not contend for sbt.

11. **Decided by the human architect, 2026-11-10 — `topic-institution-summary-v1` has no producer.** `SummaryKind.Topic` exists and storage maps it, but the Spark run emits only four summary kinds, so one of the five spec-required vector indexes would be empty after S09. **Decision: accept as a recorded gap**, carried into S08 (embedding generation) and S09 (vector index population) rather than widening Phase 7 into graph-analytics work. The five index names remain as the spec requires; no deviation is ratified.

12. **Decided by the human architect, 2026-11-10: review finding H1 (`reports/06-code-review.md`).** The producer declares `identityPolicyVersion` and `graphPolicyVersion` as filterable, but no vector index lists either one as a filter field. **Decision: the producer stops declaring them.** spark-engineer removes the two names from the declared filterable list. storage-engineer refuses any declared name that the routed index's `filterFields` cannot honour. `modules/core` is unchanged.

13. **Decided by the human architect, 2026-11-10: review finding F3.** **Decision: sentinel only.** storage treats only the producer's sentinel `"none"` as an absent identifier. Any other malformed `venueId` or `institutionId` is refused and counted, not silently dropped.

14. **Decided by the human architect, 2026-11-10: review finding F2.** **Decision: refuse.** A table reference with no `run=` segment is refused by `RunScope`. Only the Spark layout is expected.

15. **Decided by the human architect, 2026-11-10: the throughput figures.** **Decision: close on correctness with the caveat.** No re-measurement. The caveat stays in report 03 and `docs/storage.md`: the figures were measured before per-row codec validation was added to the loaders.

16. **Authorized by the human architect in chat, 2026-11-10: item 6, the hook fix.** factory-engineer was started on the formatter, guard S1/S2 and D8 false positives, and a scoped `stop_hook_active` check. It still needs your ratification and a session restart. Ratify: Approved. Only the formatter patch exists. It is staged in the session scratchpad and is **not applied**: `.claude/hooks/format-scala.sh` in the tree is unchanged. It takes effect only after the human applies it and restarts the session. Items 2-4 are deferred (item 17) *(recorded by the orchestrator)*.

17. **Decided by the human architect in chat, 2026-11-10: the remaining hook items are deferred to Phase 8.** factory-engineer drafted and tested only the formatter fix: 11 of 11 cases pass, and the patch is staged in the session scratchpad, not in the tree. A safety classifier stopped the run before items 2-4: narrowing guard S1/S2, narrowing guard D8, and the scoped `stop_hook_active` check in the test-stop hook. **Decision: those three are deferred to Phase 8.** Reproduced false-positive cases are in factory-engineer's report as regression tests. You still need to remove the nine empty junk directories by hand, and to decide whether to apply the formatter patch.

18. No further items. The phase is closed *(recorded by the orchestrator)*.

### From `human-decision.md`: Open findings: accept, reject or route

Filled in from the review reports (`reports/06-code-review.md` and `reports/08-code-re-review.md`). Each line is accept / reject / route to an owner. The orchestrator's suggestion follows each one; it is not a decision.

- [x] **L1, LOW.** `NeptuneBulkLoadWriter.readAll` has no row-count check, so a partial export generates bulk files and reports success. *Suggestion: route to storage-engineer early in Phase 8, before any bulk load (S15/S16).* Accepted: route to storage-engineer early in Phase 8 *(recorded by the orchestrator)*.
- [x] **L2, LOW.** The bulk-load manifest's `rejectedCount` leaves out decode refusals. *Suggestion: route to storage-engineer together with L1.* Accepted: route with L1 in Phase 8 *(recorded by the orchestrator)*.
- [x] **L6, gate 3 caveat.** An edge's supporting work ids are not checked against the loaded Work nodes. *Suggestion: accept as a recorded caveat, or route to storage-engineer.* Accepted as a recorded caveat on gate 3 *(recorded by the orchestrator)*.
- [x] **I1.** Filterable names must be honoured by all five indexes (fail-closed), and the producer-side test uses the weaker "some index" rule. *Suggestion: accept, and spark-engineer aligns the test in Phase 8.* Accepted. spark-engineer aligns the test in Phase 8 *(recorded by the orchestrator)*.
- [x] **I2, I3, I5, INFO.** I2: the gate-1 test uses `isAllowedKey`, not the strict `isWritableKey`. I3: a check-then-write race between concurrent registrations, which fails closed. I5: the `rowIndex` in vector-prepare refusals is a diagnostic-only offset. *Suggestion: accept, and fix opportunistically.* Accepted, to be fixed opportunistically *(recorded by the orchestrator)*.
- [x] **I4, INFO.** A row's own run id is not compared with the run in its path. *Suggestion: accept, with no action.* Accepted, no action *(recorded by the orchestrator)*.
- [x] **I6, INFO.** `docs/storage.md:233` and `:325` call two things unverified that are now verified. *Suggestion: documentation-engineer refreshes them before the commit.* Done: documentation-engineer refreshed both lines on 2026-11-10 *(recorded by the orchestrator)*.
- [x] **I7.** `docs/agent-runs/phase-06/commit.md` has one uncommitted deleted line: the "Owner: human architect. Prepared by the orchestrator…" line. That file is yours. *Please confirm that you made this edit, or have it restored.* Confirmed by the human's tick: the edit is the human's and is kept *(recorded by the orchestrator)*.
- [x] **Hook workarounds.** Two agents got past guard D8 blocks this phase, one with a launch script and one with `cd` plus a relative path. No constitutional file was written. The rule is now written down in STATE.md's operating rules. *Suggestion: accept, recorded as a process finding.* Accepted as a process finding *(recorded by the orchestrator)*.
- [x] **Carried, UNVERIFIED.** The real S3 Vectors filter wire form and the service limits (item 4 above) remain unverified. Confirm them before any cloud load. Accepted as carried and open. No confirmer is named yet, so this carries into Phase 8 *(recorded by the orchestrator)*.

### From `human-decision.md`: Decision

Decision: Approved

Ratification statement: Approved

Date: 11/10/2026

## 3. Manual changes

### From `commit.md / human-decision.md`: Not committed

- `target/**`: the run logs, the local Spark export and the event logs. These are ignored local artifacts.
- The nine empty junk directories left by the formatter hook. Git does not track empty directories. The human removes them.
- The staged formatter-hook patch in the session scratchpad. It is ratified but not applied, and `.claude/hooks/` is unchanged.

## 4. Remaining risk

### From `human-decision.md / commit.md`: Open findings: accept, reject or route

Filled in from the review reports (`reports/06-code-review.md` and `reports/08-code-re-review.md`). Each line is accept / reject / route to an owner. The orchestrator's suggestion follows each one; it is not a decision.

- [x] **L1, LOW.** `NeptuneBulkLoadWriter.readAll` has no row-count check, so a partial export generates bulk files and reports success. *Suggestion: route to storage-engineer early in Phase 8, before any bulk load (S15/S16).* Accepted: route to storage-engineer early in Phase 8 *(recorded by the orchestrator)*.
- [x] **L2, LOW.** The bulk-load manifest's `rejectedCount` leaves out decode refusals. *Suggestion: route to storage-engineer together with L1.* Accepted: route with L1 in Phase 8 *(recorded by the orchestrator)*.
- [x] **L6, gate 3 caveat.** An edge's supporting work ids are not checked against the loaded Work nodes. *Suggestion: accept as a recorded caveat, or route to storage-engineer.* Accepted as a recorded caveat on gate 3 *(recorded by the orchestrator)*.
- [x] **I1.** Filterable names must be honoured by all five indexes (fail-closed), and the producer-side test uses the weaker "some index" rule. *Suggestion: accept, and spark-engineer aligns the test in Phase 8.* Accepted. spark-engineer aligns the test in Phase 8 *(recorded by the orchestrator)*.
- [x] **I2, I3, I5, INFO.** I2: the gate-1 test uses `isAllowedKey`, not the strict `isWritableKey`. I3: a check-then-write race between concurrent registrations, which fails closed. I5: the `rowIndex` in vector-prepare refusals is a diagnostic-only offset. *Suggestion: accept, and fix opportunistically.* Accepted, to be fixed opportunistically *(recorded by the orchestrator)*.
- [x] **I4, INFO.** A row's own run id is not compared with the run in its path. *Suggestion: accept, with no action.* Accepted, no action *(recorded by the orchestrator)*.
- [x] **I6, INFO.** `docs/storage.md:233` and `:325` call two things unverified that are now verified. *Suggestion: documentation-engineer refreshes them before the commit.* Done: documentation-engineer refreshed both lines on 2026-11-10 *(recorded by the orchestrator)*.
- [x] **I7.** `docs/agent-runs/phase-06/commit.md` has one uncommitted deleted line: the "Owner: human architect. Prepared by the orchestrator…" line. That file is yours. *Please confirm that you made this edit, or have it restored.* Confirmed by the human's tick: the edit is the human's and is kept *(recorded by the orchestrator)*.
- [x] **Hook workarounds.** Two agents got past guard D8 blocks this phase, one with a launch script and one with `cd` plus a relative path. No constitutional file was written. The rule is now written down in STATE.md's operating rules. *Suggestion: accept, recorded as a process finding.* Accepted as a process finding *(recorded by the orchestrator)*.
- [x] **Carried, UNVERIFIED.** The real S3 Vectors filter wire form and the service limits (item 4 above) remain unverified. Confirm them before any cloud load. Accepted as carried and open. No confirmer is named yet, so this carries into Phase 8 *(recorded by the orchestrator)*.

### From `human-decision.md / commit.md`: Carried conditions that Phase 7 cannot close

These are stated so that no number in this phase is read as more than it is.

- [x] Identity policy `er-researcher-v1` is untuned and unvalidated; no gold labels exist. Everything Phase 7 loads is conditional on that policy version and is not validated identity truth.
- [x] Phase 5 finding F-C (equal suffix-less DBLP labels accepted at confidence 1.0) is still open: "keep and measure with labels". The over-merge risk carries into anything loaded.
- [x] Phase 6 aggregate tables carry snapshot-level provenance `j09-export:<hadoop run id>`, which is not a resolvable source record. No loader may present it as one.
- [x] No output row carries the entity-resolution run id; the run manifest is the only link.
- [x] The approved-script and approved-environment registry (`docs/agents.md` section 8) is EMPTY, so no AWS load, no EMR run and no registered-script run happened. Phase 7 evidence is local fakes plus a real local Spark export.
- [x] Known tooling defects carried from earlier phases: the `format-scala.sh` path defect and its empty junk directories; `guard-dangerous.sh` D8/D9 text-match false positives (one new instance this session: D8 blocked a monitor script that only read the test-marker path with `stat`); the missing `crossModuleTests` and `datasetValidation` rows in the CLAUDE.md project table. All constitutional, all factory-engineer's.

### From `human-decision.md / commit.md`: Carried into Phase 8

- **Hook fixes:**
  - Apply the formatter patch.
  - Guard S1/S2 and D8 false positives.
  - The scoped `stop_hook_active` check (decision 17).
  - Record the operating rules in `docs/agents.md`.
- **storage-engineer:** L1, the bulk writer's row-count check, and L2, the bulk manifest's `rejectedCount`. Both must land before any bulk load.
- **spark-engineer:** I1, aligning the producer-side filterable test.
- **Unconfirmed before any cloud load:** the S3 Vectors filter wire form and the service limits. No confirmer is named yet.
- **Recorded gap:** `topic-institution-summary-v1` has no producer (decision 11). It carries into S08 and S09.
- **Carried conditions:**
  - `er-researcher-v1` is untuned, and Phase 5 finding F-C is open.
  - The approved-script registry is empty.
  - No AWS service has been contacted.
- **Code identity:** use `806b679` as the `code=` identity for any future run.

## 5. Accepted commit hash

See [commit.txt](commit.txt) (from `git log`) and the hash row of [commit.md](commit.md).
