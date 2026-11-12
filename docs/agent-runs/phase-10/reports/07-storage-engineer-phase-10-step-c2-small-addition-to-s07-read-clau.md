# Report 07: storage-engineer

Source: final SubagentHandback report of a subagent run, verbatim from the subagent transcript, assembled by the orchestrator (2026-11-11). Model output, not a human statement. Handback 1 of 1 from this run.

Work order (first line of the brief): Phase 10, step c2 (small addition to S07). Read CLAUDE.md, docs/agents.md section 16, docs

Timestamp (UTC): 2026-11-11T22:10:24.894Z

---

STATUS: COMPLETE
OWNER: storage-engineer
WORK ORDER: Phase 10, step c2 (a small addition to S07). This adds a main-scope, in-memory ObjectStorePort so that the services local `Main` can start.

WHAT SERVICE-ENGINEER SHOULD CALL:
- Class: `scholarchain.storage.s3.LocalObjectStore` (it `extends scholarchain.core.ports.ObjectStorePort`)
- Constructor: `new LocalObjectStore()`. It takes no arguments and has no configuration, endpoint or AWS client. There is also a diagnostic method, `versionCount(bucket: String): Int`.
- `LocalS3Client` is `private[s3]`, so services cannot reach it and should not try.

DESIGN (from the code I wrote):
- `LocalObjectStore` wraps the real `S3ObjectStore` over an in-memory `S3Client` (`LocalS3Client`). A local run therefore goes through the same code a deployed service uses:
  - request validation
  - the content-hash outcome (INSERTED, UNCHANGED, CONFLICT)
  - base64 provenance metadata and the cap `S3ObjectStore.MaxProvenanceMetadataChars = 1536`
  - the read-back hash check
  - the page bound `ObjectStorePort.MaxKeysPerPage`
  - the `ObjectContent.MaxBytes` read bound
- Thread safety: `put`, `get`, `exists` and `list` all synchronize on the store. This matters because `S3ObjectStore.put` reads the key first and then writes it. The client also synchronizes every operation.
- No deletes: `LocalS3Client` implements only putObject, headObject, getObject, getObjectAsBytes and listObjectsV2. Every other operation, including deleteObject and deleteObjects, is the SDK's default and throws `UnsupportedOperationException`. A test checks this.
- Overwriting with `ifAbsentOnly = false` adds a new version. The earlier version stays readable by its version id (`local-<n>`) and nothing is removed. This matches the port's documented behaviour.
- A put whose SHA-256 checksum or content length does not match its bytes is refused with S3Exception 400 (BadDigest or IncompleteBody), which maps to INVALID_REQUEST.
- The listing continuation token is the last key of the previous page.
- The doc comment says the store is memory-only, is lost when dropped, and MUST NOT back a deployed service. It makes no AWS calls and adds no new dependency.

FILES CREATED:
- /Users/roserobot456/Projects/scholar_chain/modules/storage/src/main/scala/scholarchain/storage/s3/LocalObjectStore.scala (`LocalObjectStore`, plus `private[s3] LocalS3Client` and its companion)
- /Users/roserobot456/Projects/scholar_chain/modules/storage/src/test/scala/scholarchain/storage/s3/LocalObjectStoreSpec.scala (12 tests)
- /Users/roserobot456/Projects/scholar_chain/target/phase10-logs/run-storage-c2.sh (launch script)
- /Users/roserobot456/Projects/scholar_chain/target/phase10-logs/storage-c2.log (final run) and storage-c2-attempt1.log (first run, kept)

FILES MODIFIED: none outside the two new files above. The other modified storage files in `git status` are from step c. I did not edit core, rag, services, tests, build.sbt or the ledger.

COMMANDS RUN:
- `ps -axo pid,command | grep "[j]ava.*sbt"` before each launch. Output was empty both times.
- `nohup bash /Users/roserobot456/Projects/scholar_chain/target/phase10-logs/run-storage-c2.sh` twice. The script runs `sbt --batch "storage/test" "storage/scalafmtCheck" "storage/Test/scalafmtCheck"`, logs to target/phase10-logs/storage-c2.log and appends `EXIT=<code>`.
- I polled with until-loops on `^EXIT=`, then ran grep and sed on the log.
- `git status --short modules/storage`
- A grep for rag or services imports in modules/storage/src found none.
- I did not run a full `sbt check` and did not write .claude/.last-test-run.

TEST RESULTS (observed):
- Attempt 1 (storage-c2-attempt1.log): `Tests: succeeded 324, failed 0, canceled 4, ignored 0, pending 0`, EXIT=0. There was one compiler warning in my spec: `[E175] discarded non-Unit value of type java.util.List[Runnable]` at `pool.shutdownNow()`. I fixed it with `val _ = pool.shutdownNow()`.
- Attempt 2 (final, storage-c2.log):
  ```
  [info] Tests: succeeded 324, failed 0, canceled 4, ignored 0, pending 0
  [info] All tests passed.
  EXIT=0
  ```
  A grep of that log for `[warn]`, `[error]`, `isn't formatted` and `*** FAIL` matched no lines.
- The 4 canceled tests are the AWS-tagged integration tests, the same 4 as in step c.
- The suite count went from 312 succeeded (step c) to 324, which matches the 12 new tests.
- The LocalObjectStoreSpec tests that passed (observed names):
  - stored object round trip with hash and provenance
  - same content twice gives UNCHANGED
  - different content gives CONFLICT and the stored object is untouched
  - overwrite adds a version and the earlier one stays readable
  - a missing object is NOT_FOUND
  - an oversized provenance is refused with "metadata characters" and 1536 in the detail
  - a malformed put is refused
  - a bounded, paged listing that refuses 0 and MaxKeysPerPage+1
  - concurrent writers (16 threads, one latch), different content: exactly one INSERTED, the rest CONFLICT
  - concurrent writers, same content: exactly one INSERTED, the rest UNCHANGED
  - usable through `ObjectStorePort` with the `query-audit/v1/<id>.json` and `query-answer/v1/<id>.json` keys and ifAbsentOnly
  - no delete (UnsupportedOperationException) and a forged checksum is refused

VALIDATION RESULTS (observed):
- scalafmtCheck lines: attempt 1 showed `scalafmt: Checking 1 Scala sources` for both main and test, with success. Attempt 2 showed it once, for the edited test file, with success. No "isn't formatted properly" line appeared.
- The format check is incremental, so each run checked only the changed files.

ASSUMPTIONS:
- The "AuditStage port" test checks the port contract at the key layout AuditStage and ResultStore use, by reading their code. It does not run rag's AuditStage, because storage may not depend on rag. An end-to-end check belongs to test-engineer (S12) or to the services tests.
- Synchronizing on the store is enough for the local Main. It serializes all object I/O, which is fine for a bounded local run.

RISKS:
- Memory is unbounded across puts. There is no object-count cap, and every version is kept, so a long-running local Main grows its memory. This is acceptable for local runs only.
- The in-memory client checks the checksum and content length the way the service does. It does not model other service limits, such as the real metadata-size bound, which is still UNVERIFIED as noted on `MaxProvenanceMetadataChars`.
- docs/storage.md does not describe this class yet (step h).

MANUAL ACTION REQUIRED:
- The orchestrator routes the class name and constructor above to service-engineer, so the local `Main` can wire `new LocalObjectStore()` for the audit, answer and abstention stores.
- SubagentStop may block on the stale test marker (rule 16.6). That is expected, and I did not run a full check.

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: service-engineer wires LocalObjectStore into the local Main (step e follow-up), then code-reviewer (step g) and the one full `sbt check` (step i).
