# Report 08: service-engineer

Source: final SubagentHandback report of a subagent run, verbatim from the subagent transcript, assembled by the orchestrator (2026-11-11). Model output, not a human statement. Handback 2 of 4 from this run.

Work order (first line of the brief): Phase 10, step e (S11 REST services and runtime composition). Read, in this order: CLAUDE.

Timestamp (UTC): 2026-11-11T22:13:34.429Z

---

STATUS: COMPLETE
OWNER: service-engineer
WORK ORDER: Phase 10, step e follow-up. Wire the storage `LocalObjectStore` into the local Main, keep the token variable names as service constants, then re-verify.

`Main` now passes its object-store start-up check, binds 127.0.0.1 and answers `/healthz` and `/readyz`; a test observed this end to end and then stopped it. `sbt services/test` passed 60 of 60, and both services format checks passed.

FILES MODIFIED:
- /Users/roserobot456/Projects/scholar_chain/modules/services/src/main/scala/scholarchain/services/Main.scala
  - `localObjectStore()` now returns `new scholarchain.storage.s3.LocalObjectStore()`. The old stop that exited 2 is gone.
  - The start-up path is now `Main.start(argv, env, systemProperties, load = loadExport): Either[String, Running]`. It covers argument parsing, settings, the core config loader, `BearerAuth.fromEnvironment`, export loading, `runtimeConfigFor`, `ServiceComposition.build` and the loopback bind.
  - `Running` exposes `port` and `stop()`; `stop()` unbinds, closes the pools and terminates the actor system.
  - `main` only calls `start` and prints the result.
  - The export loader can be swapped, so tests can start Main without an export on disk.
- /Users/roserobot456/Projects/scholar_chain/modules/services/src/test/scala/scholarchain/services/TestWorld.scala
  - `harness(...)` gained `localObjects: Option[ObjectStorePort] = None`, which replaces the rag fake object store.

FILES CREATED:
- /Users/roserobot456/Projects/scholar_chain/modules/services/src/test/scala/scholarchain/services/LocalMainSpec.scala (4 tests):
  - **LocalObjectStore lifecycle:** builds the composition over `LocalObjectStore`, then runs POST ASYNC, the job to SUCCEEDED, and the result route. The answer is read back from the store and checked against its hash. The answer and audit objects exist (`store.exists` gives `Right(true)`), every evidence link returns 200 and explain returns 200. An identity abstention stores its candidates (`query-resolutions/v1/<queryId>.json` exists), and the result route returns both candidates from the store. `versionCount >= 4`.
  - **Main start-up:** `Main.start` with the core test configuration file, generated test tokens in `SC_API_QUERY_TOKEN` and `SC_API_READ_TOKEN`, and `--port 0`. The bound address is loopback and the port is above 0. `/healthz` gave 200 `{"status":"ok"}`. `/readyz` gave 200 with the `result-objects` check "ok". `/metrics` without a token gave 401. The server is then stopped.
  - **No tokens:** start-up refuses, and the message names `SC_API_QUERY_TOKEN`. The export loader is never reached.
  - **Missing export directory:** start-up refuses with a Left.
- /Users/roserobot456/Projects/scholar_chain/target/phase10-logs/run-services-c2.sh (launch script)

COMMANDS RUN:
- `ps -axo pid,command | grep "[j]ava.*sbt"` before each launch: empty both times.
- `sbt --batch "services/test" "services/scalafmtCheck" "services/Test/scalafmtCheck"`, run twice through the nohup script, logging to /Users/roserobot456/Projects/scholar_chain/target/phase10-logs/services-c2.log.
  - The first run passed (60/60, EXIT=0). My edit to remove two stray warm-up lines in LocalMainSpec missed, because the formatter hook had re-wrapped them; I re-read the lines and removed them.
  - The second run is the evidence below.
- No full `sbt check` was run. `.claude/.last-test-run` is unchanged (Nov 11 13:50). Only files under modules/services and the target log directory were written.

TEST RESULTS (observed, final run, services-c2.log):
```
[info] Tests: succeeded 60, failed 0, canceled 0, ignored 0, pending 0
[success] Total time: 9 s, completed Nov 11, 2026, 4:13:06 PM
[success] Total time: 0 s, completed Nov 11, 2026, 4:13:07 PM
[success] Total time: 0 s, completed Nov 11, 2026, 4:13:07 PM
EXIT=0
```
The two later `[success]` lines are `services/scalafmtCheck` and `services/Test/scalafmtCheck`. There is no "isn't formatted properly" line and no `[error]` or `[warn]` line.

Two log lines appear, both expected:
- `WARN o.a.h.u.NativeCodeLoader Unable to load native-hadoop library…` comes from the missing-export test, where the manifest reader uses the Hadoop file system.
- `WARN s.s.app.QueryService job=job-… the answer object was not stored` comes from the existing object-store failure test.

VALIDATION RESULTS:
- Format checks for main and test both passed (`[success]`, as above).
- No sbt JVM was left running after the run.

ASSUMPTIONS (not observed):
- Main was not started against a real analytics export directory; the test swaps in the fixture graph. The real `loadExport` path is unchanged from before and still unexecuted with real data.
- Locally, with no graph delegate behind `LocalAnalyticsGraphStore`, `NODE_BY_ID`, `COAUTHORS_OF_RESEARCHER` and the other Phase 7 queries are refused, and the routes would map that to 502 DOWNSTREAM_FAILED. Read from code only.

RISKS:
- Everything local is in memory: `LocalObjectStore`, `LocalDynamoDbClient`, and running jobs. It is all lost when the process stops.
- `LocalObjectStore` wraps `S3ObjectStore` with `RetryPolicy.default`, so object reads can be retried inside the adapter as well as by the services read retry. This stays bounded, but it is up to 4 × 2 attempts.

KNOWN LIMIT (human decision): the token variable NAMES `SC_API_QUERY_TOKEN` and `SC_API_READ_TOKEN` stay service constants in `ServiceSettings`. There is no core configuration key and no configuration version 4. The names cannot start with `SCHOLARCHAIN_`, because the core configuration loader refuses unknown `SCHOLARCHAIN_*` variables, and `ServiceSettings.validated` enforces that.

What still stops Main from starting:
- **Observed:** nothing on the tested path. Main starts with a valid configuration file, at least one well-formed token of 32 or more characters, and loadable data.
- **Assumed, from code:**
  - A real run needs `SCHOLARCHAIN_CONFIG_FILE` or the `SCHOLARCHAIN_*` variables, a token in `SC_API_QUERY_TOKEN` or `SC_API_READ_TOKEN`, and `--export-dir` pointing at a directory with all four load manifests, plus `--spark-run <run ID>`.
  - Without any of those, Main exits 2 and names the missing key or variable.
  - The packaged jar's start-up (assembly and Docker) was not run.

MANUAL ACTION REQUIRED: none for this follow-up. The open items from my first report (other than the two BLOCKED-ON items, now resolved) still stand.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none

NEXT GATE:
- test-engineer (step f) can also start the server with `Main.start(argv, env, props, load)`; `Running.port` and `Running.stop()` are available.
- Then code-reviewer, then the one full `sbt check`.
- SubagentStop is expected to block on the stale marker (rule 16.6). I did not observe its text before this handback.
