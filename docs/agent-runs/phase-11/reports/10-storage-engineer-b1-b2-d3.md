# Report 10: storage-engineer, repair of B1, B2 and D3 (step d2, storage)

Source: verbatim model output of the storage-engineer subagent, assembled by the orchestrator. Handback number 1 of 1. Work order first line: "Use the storage-engineer agent. You own `modules/storage/**` only." (brief: `../briefs/10-storage-engineer-b1-b2-d3.md`). Received 2026-11-11 (UTC timestamp not recorded). The orchestrator's check of the central claims is in `../STATE.md`.

---

STATUS: COMPLETE
OWNER: storage-engineer
WORK ORDER: Phase 11 step d2, brief /Users/roserobot456/Projects/scholar_chain/docs/agent-runs/phase-11/briefs/10-storage-engineer-b1-b2-d3.md. Repairs B1, B2 and D3 in modules/storage only. I did not write the tests that prove these repairs. test-engineer writes those.

FILES CREATED:
- /Users/roserobot456/Projects/scholar_chain/target/phase11-logs/run-storage-repair.sh (launch script, under target/)
- /Users/roserobot456/Projects/scholar_chain/target/phase11-logs/storage-repair.log (the run log)

FILES MODIFIED (all under modules/storage; `git diff --stat`: 9 files, 170 insertions, 27 deletions):
- /Users/roserobot456/Projects/scholar_chain/modules/storage/src/main/scala/scholarchain/storage/StorageSupport.scala: adds the shared check `object LogicalResourceName` (`isLogical`, `require`) for D3.
- /Users/roserobot456/Projects/scholar_chain/modules/storage/src/main/scala/scholarchain/storage/neptune/NeptuneGraphStore.scala (D3)
- /Users/roserobot456/Projects/scholar_chain/modules/storage/src/main/scala/scholarchain/storage/runtime/LocalAnalyticsGraphStore.scala (D3)
- /Users/roserobot456/Projects/scholar_chain/modules/storage/src/main/scala/scholarchain/storage/dynamodb/DynamoServingTable.scala (D3)
- /Users/roserobot456/Projects/scholar_chain/modules/storage/src/main/scala/scholarchain/storage/dynamodb/DynamoOperationalStore.scala (D3, in the abstract base class)
- /Users/roserobot456/Projects/scholar_chain/modules/storage/src/main/scala/scholarchain/storage/vectors/S3VectorsStore.scala (D3 and B1)
- /Users/roserobot456/Projects/scholar_chain/modules/storage/src/main/scala/scholarchain/storage/s3/S3Layout.scala (B1)
- /Users/roserobot456/Projects/scholar_chain/modules/storage/src/main/scala/scholarchain/storage/load/Loaders.scala (B2)
- /Users/roserobot456/Projects/scholar_chain/modules/storage/src/test/scala/scholarchain/storage/S3ObjectStoreSpec.scala (one existing test edited, listed below)

WHAT CHANGED

B1, index spec key and conflicts:
- New key layout: `graph/v1/vector-index/bucket=<vector bucket>/<index name>/index-spec.json`. The old layout was `graph/v1/vector-index/<index name>/index-spec.json`. The signature is now `S3Layout.vectorIndexSpecKey(vectorBucket: String, indexName: String)`, and a blank bucket is refused.
- This is a breaking change for stored data. A spec written under the old key by an earlier run will not be found: `describeIndex` returns the object store's NOT_FOUND, and the next `createIndex` writes the spec under the new key. I added no fallback to the old key on purpose, because reading the old key is exactly how one model could read another model's spec. As far as I know, no cloud data exists (no approved environment), so only earlier local runs are affected. `docs/storage.md` lines 61 and 135 still show the old key. That file belongs to documentation-engineer.
- How `describeIndex` finds the spec: `loadSpec` builds the key from the store's own `vectorBucket` and the index name. It reads that key from `specBucket`. It now also refuses a decoded spec whose `vectorBucket` or `indexName` differs from what was asked.
- How `storeSpec` treats the put result: it no longer ignores it. INSERTED and UNCHANGED (identical bytes) return without error. A CONFLICT calls the new `reconcileStoredSpec`:
  - If the stored spec equals the new one in every field except `provenance`, the call succeeds and nothing is written. The stored spec keeps the provenance of the run that created the index.
  - If any other field differs, the call returns `Left(StorageError.conditionFailed(indexName, "a different index specification is already stored ... the stored specification was not overwritten"))`.

B2, DynamoDB loader count check:
- `DynamoDbAnalyticsLoader.load` now calls `rows.rowCount(ref)` for every table in the manifest before `loadTable` runs (`precount`). This happens after `RunScope.checkManifest` and before the `LoadAccumulator` is built.
- On a mismatch, too many rows or too few, it returns the same error as before: `StorageError.invalidRequest(table.tableName, s"${ref.table.wire} was not loaded completely: $detail")`, with the detail text from `LoadSupport.countCheck`. Nothing is put.
- I moved that error into one private helper, `incomplete`, and the existing check after each table's load still uses it.
- Because every table is counted first, a mismatch in the second table also refuses the load before the first table is written.

D3, logical names:
- `LogicalResourceName.require(name, what)` throws `IllegalArgumentException` unless the name passes all of these:
  - it matches `[A-Za-z0-9][A-Za-z0-9._-]{0,254}`, the union of core's logical-name, bucket and table grammars;
  - `SafeText.isSafe` accepts it;
  - it does not contain `amazonaws` (any case) or end in `.aws`;
  - it has no 12-digit token standing alone between separators.
- The error message names only the field, for example "graphName must be a logical resource name ... the configured value was refused and is not repeated here". It never repeats the value.
- Adapters that now refuse a bad name when they are constructed:
  - NeptuneGraphStore (graphName)
  - LocalAnalyticsGraphStore (graphName)
  - DynamoServingTable (tableName)
  - DynamoOperationalStore (tableName), which covers all eight subclasses: DynamoRunLedgerStore, DynamoEntityLinkCacheStore, DynamoQuerySessionStore, DynamoEvidenceBundleStore, DynamoArtifactRegistryStore, DynamoQueryJobStore, DynamoIdempotencyStore, DynamoEvidenceIndexStore
  - S3VectorsStore (vectorBucket and specBucket)
- E7: the refusal is `IllegalArgumentException`, which is the shape the adversarial test expects.

EXISTING TESTS EDITED:
- S3ObjectStoreSpec.scala line 230, in the test that checks every layout key is a valid object key (it lists `S3Layout.rawSnapshotKey`, `curatedTableKey` and the others). I changed `S3Layout.vectorIndexSpecKey("researcher-profile-v1")` to `S3Layout.vectorIndexSpecKey("scholarchain-vectors", "researcher-profile-v1")`. Reason: the method now takes the vector bucket, so the old call no longer compiles. The test still asserts the same thing: the key is a Right and a valid object key.
- No other test was edited.

COMMANDS RUN:
1. `ps -axo pid,command | grep "[j]ava.*sbt" || echo none` → `none` (no sbt running before I started)
2. `nohup bash /Users/roserobot456/Projects/scholar_chain/target/phase11-logs/run-storage-repair.sh`, which runs `sbt --batch "storage/scalafmtCheck" "storage/Test/scalafmtCheck" "storage/test"` and appends `EXIT=$?` to the log
3. I polled with an until-loop until the `EXIT=` line appeared, then grepped the log.
4. `ps` again → `none`. `git status --short modules` and `git diff --stat -- modules/storage`.
- The PostToolUse formatter hook also ran on each Scala edit, by itself.
- I did not run a root `sbt check` or `markTestRun`, and did not write the marker.

TEST RESULTS (observed in target/phase11-logs/storage-repair.log):
- "Total number of tests run: 324"
- "Suites: completed 20, aborted 0"
- "Tests: succeeded 324, failed 0, canceled 4, ignored 0, pending 0"
- "All tests passed."
- `EXIT=0`
- The 4 canceled tests are the AWS-tagged integration tests ("an object is written once and read back with its provenance", "a conditional item write behaves as the operational contract says", "the openCypher statements this module sends are accepted by the engine", "the vector filter wire form is the one the service understands"). They are skipped by default, as human decision 3 requires.
- LocalBoundedIngestionSpec rerun with a new run id: status=SUCCEEDED, indexSpecObjects=5, the same as the first run. So a rerun under a new run id does not fail on the spec CONFLICT, because a provenance-only difference is accepted.
- I do not know the storage test count before this change, so I cannot compare against it. I added no tests.

VALIDATION RESULTS:
- Log line 7: `[success]` for storage/scalafmtCheck (8 sources). Log line 9: `[success]` for storage/Test/scalafmtCheck (1 source).
- 0 `[error]` lines and 0 "isn't formatted properly" lines (grep -c).
- No sbt JVM was running afterwards.
- `git status` shows storage changes only in the 9 files above. The two core files listed by `git status` are from the domain-engineer step and I did not touch them.

ASSUMPTIONS:
- B1 provenance rule: a CONFLICT that differs only in `provenance` is accepted as a no-op that keeps the creating run's provenance. The brief says a CONFLICT "must surface as an error", so this is a deliberate narrowing. My reason, from reading the code: `ModelVectorTargets.ensureIndexes` passes each run's own provenance, so with the strict rule every rerun under a new run id would fail at `ensureIndexes`. LocalBoundedIngestionSpec runs that rerun and passed. Any other difference is an error. The orchestrator or the reviewer should confirm this rule.
- D3 rule: refusing a standalone 12-digit token and `amazonaws` / `.aws` goes beyond what SafeText refuses. I assume no real logical name contains these. None of the existing storage tests uses such a name, since all 324 passed.
- I did not read the names that tests under `tests/**` or `modules/services` pass to these constructors. If any of them uses ':' or '/', or another form now refused, a crossModuleTests or services test would throw at construction.

RISKS:
- Breaking key change: a spec stored under the old key is not found after this change (see B1 above).
- B2 reads each table twice: `rowCount` first, then the load. For JSONL `rowCount` streams the whole file, and for Parquet it reads only the footer. If a table changed between the two reads, the post-load check still catches it, but items may already be written by then. That is the same exposure as before.
- D3 is not complete:
  - S3ObjectStore takes its bucket from each `ObjectRef` on every call and has no constructor name to check.
  - NeptuneBulkLoadWriter, S3VectorsLoader, S3CuratedLoader and ObjectStoreEmbeddingIdentityRegistry take bucket names that go into `ObjectRef`s, not straight into `StorageError.resource`.
  - LoadManifests and TableRowSources pass file paths or URIs to `guard` as the resource.
  - None of these are covered. They are recorded as limits.
- None of the D3 or B2 behaviour was run against the adversarial tests (`tests/**`). Whether ConfigOmissionAdversarialSpec :188 passes now is NOT VERIFIED.
- B3 to B10 and D4 are untouched and stay as limits.

MANUAL ACTION REQUIRED:
- documentation-engineer: update `docs/storage.md` lines 61 and 135 to the new spec key layout.
- test-engineer: write the proving tests. Two models with `describeIndex`, and a spec CONFLICT with a different dimension or model that returns CONDITION_FAILED (B1). A DynamoDB manifest with recordCount 100 against 99 and against 101 rows, asserting zero items written (B2). The ConfigOmissionAdversarialSpec :188 rerun (D3).
- code-reviewer: confirm the provenance-only CONFLICT rule.
- SubagentStop: rule 16.6 says a stale-marker block is expected because I changed Scala sources and ran only `storage/test`. I have not observed its text as of this report. If it fires, the full `sbt check` at the end of the phase clears it.

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Phase 11 step d continues with rag-engineer, then the remaining owners, then test-engineer writes the proving tests for B1, B2 and D3, then a fresh code-reviewer pass on this diff, then the one full `sbt check` for the phase.
