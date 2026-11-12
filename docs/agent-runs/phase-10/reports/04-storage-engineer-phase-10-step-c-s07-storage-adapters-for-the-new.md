# Report 04: storage-engineer

Source: final SubagentHandback report of a subagent run, verbatim from the subagent transcript, assembled by the orchestrator (2026-11-11). Model output, not a human statement. Handback 1 of 1 from this run.

Work order (first line of the brief): Phase 10, step c (S07 storage adapters for the new core contracts). Read CLAUDE.md, docs/a

Timestamp (UTC): 2026-11-11T20:50:29.923Z

---

STATUS: COMPLETE
OWNER: storage-engineer
WORK ORDER: Phase 10, step c (S07): storage adapters for the new core contracts (QueryJobStore, IdempotencyStore, EvidenceIndexStore), repair of the storage breakpoints after core step b, and feature tests. Only `sbt storage/test` was run.

**Summary:** `storage/test` passes: 312 succeeded, 0 failed, 4 canceled, EXIT=0. The format checks show 0 "isn't formatted properly" lines. The three new stores follow the existing adapter pattern over `DynamoDbClient`. One thing I added beyond the brief: a main-scope `LocalDynamoDbClient` that services can use for a local run without AWS (open item 1).

FILES CREATED:
- /Users/roserobot456/Projects/scholar_chain/modules/storage/src/main/scala/scholarchain/storage/dynamodb/LocalDynamoDbClient.scala
  - An in-memory `DynamoDbClient` for local runs. `putItem`, `getItem` and `query` are synchronized, so concurrent conditional writes are decided one at a time.
  - It accepts only the two condition forms the stores send (`attribute_not_exists(<attr>)` and `<attr> = :expected`). An unconditional put or any other condition throws.
  - Every other operation, including delete, is the SDK default, which throws `UnsupportedOperationException`.
  - The shared `LocalDynamoDbClient.conditionHolds` function is also used by the test fake, so the condition logic exists in one place.
- /Users/roserobot456/Projects/scholar_chain/modules/storage/src/test/scala/scholarchain/storage/Phase10OperationalStoreSpec.scala (35 feature tests)

FILES MODIFIED:
- modules/storage/src/main/scala/scholarchain/storage/dynamodb/DynamoItems.scala
  - Added the three new key designs to `designs`: QUERY_JOB is pk `jobId` with no sort key; IDEMPOTENCY is pk `keyHash` with no sort key; EVIDENCE_INDEX is pk `evidenceId` with sort key `bundleId`.
  - New `TimeToLiveRequired = Set(Idempotency)`: an idempotency item without a TTL is refused on write and on read.
  - A TTL value must now be a whole positive number.
  - New `verifiedRecordOf`: a stored item is refused when its record fails to decode or fails its core validator, when its `pk`/`sk` is not the key derived from the record or not the key it was read under, or when its `expiresAt` attribute does not match the record's TTL field.
  - Doc table updated.
- modules/storage/src/main/scala/scholarchain/storage/dynamodb/DynamoOperationalStore.scala
  - `get` and `queryPartition` now use `verifiedRecordOf`. This applies to all 8 stores, including the 5 existing ones; see Risks.
  - New `updateErrors` / `checksUpdates` hook. For an `IfRevisionMatches(r)` update where the stored item is at `r`, the update must pass core's transition rules or it is refused before any write.
  - New `requireId`: the typed lookups check ids against core's stable-id grammar and refuse a bad id without calling the store.
  - New classes `DynamoQueryJobStore` (uses `QueryJob.transitionErrors`), `DynamoIdempotencyStore` and `DynamoEvidenceIndexStore` (`bundlesOf` reads one partition bounded by `limit`; `entry` is a point read).
  - `DynamoOperationalStores.all` now builds 8 stores, using `config.dynamodb.queryJobTable`, `idempotencyTable` and `evidenceIndexTable`.
- modules/storage/src/test/scala/scholarchain/storage/DynamoOperationalStoreSpec.scala: expectation changes, listed below.
- modules/storage/src/test/scala/scholarchain/storage/fakes/FakeDynamoDbClient.scala
  - `putItem`, `getItem` and `query` are now synchronized, which the concurrent race test needs.
  - It delegates condition evaluation to `LocalDynamoDbClient.conditionHolds`. It still accepts an unconditional put so tests can plant a malformed stored item.
  - Behaviour change: a revision condition with no `:expected` value now evaluates false. Before, it evaluated true when the stored item had no revision.
- modules/storage/src/main/scala/scholarchain/storage/dynamodb/DynamoServingTable.scala: comment only ("five operational tables" became "five since Phase 7, eight since Phase 10").

COMMANDS RUN:
1. `ps -axo pid,command | grep "[j]ava.*sbt"` before each run: printed nothing every time.
2. Launch script /Users/roserobot456/Projects/scholar_chain/target/phase10-logs/run-storage-test.sh, run under nohup: `sbt --batch "storage/test" "storage/scalafmtCheck" "storage/Test/scalafmtCheck"`, logged to /Users/roserobot456/Projects/scholar_chain/target/phase10-logs/storage.log, then `EXIT=<code>`. Polled with an until-loop.
   - Attempt 1 (log moved aside to target/phase10-logs/storage-attempt1.log): main compiled, test compile failed with 8 errors, `value newJobId is not a member of object scholarchain.core.ids.StableIds` (the helpers live in `RunIds`). EXIT=1. Fixed with the Edit tool.
   - Attempt 2 (moved aside to storage-attempt2.log): `Tests: succeeded 312, failed 0, canceled 4`, EXIT=0.
   - Attempt 3, the final log storage.log, rerun after the comment edit:
     ```
     [info] Suites: completed 19, aborted 0
     [info] Tests: succeeded 312, failed 0, canceled 4, ignored 0, pending 0
     [info] scalafmt: Checking 1 Scala sources (/Users/roserobot456/Projects/scholar_chain/modules/storage)...
     EXIT=0
     ```
     `grep -c "\[error\]"` printed 0, and `grep -c "isn't formatted properly"` printed 0.
3. `git diff --stat -- modules/storage` (before the comment edit): 4 files, 308 insertions, 39 deletions, plus the 2 new files.

TEST RESULTS (observed):
- Final run: 312 succeeded, 0 failed, 4 canceled, EXIT=0.
- The 4 canceled tests are the `AwsIntegrationSpec` tests, disabled by default ("an object is written once...", "a conditional item write...", "the openCypher statements...", "the vector filter wire form..."), each `!!! CANCELED !!!`.
- All 35 `Phase10OperationalStoreSpec` tests passed (seen in attempt 2). They cover:
  - **Key designs:** each matches its table (`keyDesignMatchesTable`), the exact designs, and keys derived from identity fields only.
  - **Query jobs:**
    - round trip; ACCEPTED, then RUNNING, then SUCCEEDED, at revisions 1, 2, 3;
    - a stale revision is CONFLICT and the stored job is unchanged; replaying the same update is UNCHANGED;
    - SUCCEEDED back to RUNNING is refused with no put; a changed `createdAt` is refused; a first write at revision 2 is refused;
    - TTL attribute present (`1796000000`) or absent to match the record;
    - read-back refusal for a RUNNING job without a stage and for a TTL attribute that does not match;
    - a malformed job id is refused with 0 gets.
  - **Idempotency:**
    - insert and read; TTL always present (`1794474000`); an item with its TTL removed is refused on read;
    - the same record twice is UNCHANGED;
    - race loser gets CONFLICT, then `decide` gives `Replay(winner)`;
    - 16 concurrent writers on the fake and 16 on the local client: exactly 1 INSERTED and 15 CONFLICT;
    - `IfRevisionMatches` is refused;
    - a record failing its validator (expiry equal to `createdAt`) is refused;
    - a raw key or malformed hash is refused with 0 gets.
  - **Evidence index:**
    - an entry for each item of the fixture bundle, each passing `againstBundle`;
    - `bundlesOf` returns entries in bundle-id order, limit 2 of 5 gives 2, and another evidence id is never listed;
    - limits 0, -1 and MaxQueryLimit+1 and malformed ids are refused with 0 queries and 0 gets;
    - same entry is UNCHANGED, changed content is CONFLICT;
    - TTL present or absent to match the record;
    - an item stored under the wrong key is refused, and an invalid `queryId` is refused.
  - **Local client:** `all()` over the test config gives 8 stores with `test-query-job`, `test-idempotency` and `test-evidence-index`; the same conditional behaviour as the fake; refusal of an unconditional put, an unknown condition, and `deleteItem` (UnsupportedOperationException).

EXPECTATION CHANGES (existing tests, each forced by the core step b change):
1. DynamoOperationalStoreSpec, "every declared key design satisfies its table's contract": the store list grew from 5 to 8 (added the three new stores). Reason: core now has 8 `OperationalTable` values, and the unchanged assertion `distinct.size shouldBe OperationalTable.values.length` needs all 8.
2. DynamoOperationalStoreSpec, "a key design uses exactly the identity fields" (`designOf` over every table): no edit was needed. It passes because the `designs` map now has all 8 tables.
3. DynamoOperationalStoreSpec TTL test: the list of tables allowed a TTL changed from `ENTITY_LINK_CACHE, QUERY_SESSION` to `ENTITY_LINK_CACHE, EVIDENCE_INDEX, IDEMPOTENCY, QUERY_JOB, QUERY_SESSION`. Reason: the three new core tables declare `ttlField = Some("expiresAtEpochSeconds")`. I added an assertion that the tables without a TTL are still exactly `ARTIFACT_REGISTRY, EVIDENCE_BUNDLE, RUN_LEDGER`.
No other existing test changed.

VALIDATION RESULTS:
- grep of modules/storage for `VerificationReport|QueryAudit|configVersion|ScholarChainConfig`: no references to schema v1 or config v2. The only config users are `S3Layout`, `AwsClients` and the disabled `AwsIntegrationSpec`, which read fields that are unchanged. No storage fixture or golden copy needed changing. `FakeNeptunedataClient` was not affected.
- No AWS call, no Terraform, no new AWS resource, no delete path.

ASSUMPTIONS (not observed):
- That real DynamoDB evaluates the conditions the same way the fake and local client do. This is unchanged from Phase 7 and only the disabled integration test covers it.
- That service-engineer will want `LocalDynamoDbClient` plus `DynamoOperationalStores.all` as the local wiring. The prompt asks for "local and DynamoDB-shaped adapters", and services tests can also use the test fake through `test->test`.

RISKS:
- The read-back check now also applies to the 5 Phase 7 stores. A stored item whose `pk`/`sk` or `expiresAt` does not match its record is refused where it used to be returned. All existing storage tests pass, but the `tests/` project and rag were not run. Any test there that plants such items could now see a refusal.
- The job-update transition check costs one extra consistent read per `IfRevisionMatches` write on the job table.
- `LocalDynamoDbClient` is memory-only and not durable. Its doc says it must not back a deployed service, but nothing enforces that.

MANUAL ACTION REQUIRED: none.

Open items for the orchestrator:
1. Confirm that a main-scope `LocalDynamoDbClient` is wanted (my addition). Without it, services has no in-memory operational store outside test scope.
2. docs/storage.md section 3.3 still says "five operational tables" and lists no new tables or TTL rules. That file belongs to documentation-engineer (step h).
3. SubagentStop will probably block on the stale `.claude/.last-test-run` marker (docs/agents.md 16.6). I changed Scala sources and ran only `storage/test`, as the rules require. I did not see the refusal text before handing back. I did not write the marker and did not run a full check.
4. Both `scalafmtCheck` tasks are incremental: they checked only changed sources (the final run printed "Checking 1 Scala sources"), not every storage file.

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: step d (rag-engineer, `sbt rag/test`), then services, then tests. code-reviewer (S13) should review this storage diff before the one full `sbt check` by test-engineer.
