# Phase 7 — live state (handoff doc)

## RESUME HERE (updated 2026-11-10 ~15:15): Phase 7 is ready for human closure

**The tree is GREEN.** The full `sbt check` passed: EXIT=0 at 14:57:38, 1,779 tests, 0 failed, 4 canceled.

**The fresh re-review approved.** Report 08 gives APPROVE WITH FINDINGS, with conditions C1-C4 closed. The gate evidence lines in `human-decision.md` are filled in, and no box is ticked.

**Reports so far:** 06 (first review), 07 (owner reports of the repair wave), 08 (re-review).

**Remaining, all the human's:**
1. Tick the gates.
2. Answer the open-findings lines, including I7: the deleted line in the phase-06 `commit.md`.
3. Write the decision and ratification.
4. Decide on the staged formatter patch (decision 17).
5. Remove the nine junk directories.
6. Ask for the Phase 7 commit.

Phase 8 starts in a fresh session. It begins with the deferred hook fixes and storage L1/L2. The project is due about 2026-11-24.

The text below is the history of earlier states.

### (History) The tree was RED at 13:10. This is how it was fixed.

spark-engineer's `sbt check` **completed and FAILED** at 2026-11-10 13:10:26, `EXIT=1`, after
3626 s. It did not write the marker, which still reads `Nov 10 08:06:26`. spark-engineer itself was
then killed by a network error (`ENOTFOUND`) and never saw this result, so **no agent has reported
it.** Observed by the orchestrator from `<scratchpad>/check.log`.

**One test fails, and it is a real architectural rule, not a flake:**

```text
[info] - no driver-bound Spark action in modules/spark/src/main outside the allow-list *** FAILED ***
[info]   Vector("SemanticSummaries.scala:79  al r = in .agg( count(lit(1)).as("n"),
[info]   sum(when(keep, lit(0L)).otherwise(lit(1L))).as("d") ) .head()") was not empty
[info]   driver-bound call(s) not in the allow-list (SparkNoDriverCollectSpec.scala:157)
[error] (crossModuleTests / Test / test) sbt.TestsFailedException: Tests unsuccessful
[error] Total time: 3626 s (01:00:26.0), completed Nov 10, 2026, 1:10:26 PM
EXIT=1
```

Everything else passed: core 924, hadoop 150, entityResolution 104, **sparkAnalytics 63** (up from
58, so its 5 new drop tests pass), storage 156 (4 canceled), crossModuleTests **305 passed / 1
failed**, and datasetValidation did not run because the failure stopped the build.

**What happened, and the fix.** Implementing human decision 10 needed per-drop counters. To count
drops, `SemanticSummaries.scala:79` added an `.agg(...).head()` — and `.head()` is a **driver-bound
action**, which `tests/.../SparkNoDriverCollectSpec.scala` forbids in `modules/spark/src/main`
outside an explicit allow-list. The counter design is right and the human decided it; the
*mechanism* violates a standing rule.

Route to **spark-engineer** (fresh agent, Opus). It must choose one and justify it:
- accumulate the drop counts with a **Spark accumulator** or the run's existing counter mechanism,
  taking no driver-bound action, which is almost certainly the intended path; or
- if a driver-bound aggregation is genuinely necessary, add an allow-list entry **with the bound
  stated** — note the suite also asserts every allow-list entry is used and that its declared
  constant bounds hold, so a careless entry fails a different test.

It may not edit `tests/**` (test-engineer's). The failing test is the specification.

**Then, in order:**

1. Fix the above and get `sbt check` green. Then have spark-engineer report the producer change
   (its original report was never delivered).
2. **Step (h), code-reviewer**, fresh agent, Opus. The only remaining required step. It owns spec
   gate item 7, which no implementer may claim. Give it: this doc, reports 01 and 03-05, and
   `docs/storage.md`. Tell it to adjudicate **report 05's six findings**, especially finding 1
   (defect 7's test checks name acceptance, not that a filter actually selects) and finding 3
   (`identifierFact` now silently drops any malformed id, with no counter). Warn it that three of
   the seven step (f) defects were "the scaladoc claimed a validation the code never performed", so
   comments are not evidence.
3. **factory-engineer**, fresh agent, Opus, human-authorized hook fix. Scope: the formatter
   aggregation bug and its junk directories; the guard's S1 false positives, keeping secret-read
   denial intact; **and a `stop_hook_active` check in the test-stop hook, scoped so the main
   session's wait case passes while subagent stops stay strict** (a bare check would weaken a floor
   invariant, which is a blocked diff). Options only for anything that weakens an invariant. No
   self-ratification; needs the human's ratification and a session restart.
4. **Cleanups, bundled into one final `sbt check`:** test-engineer refreshes the stale
   "LEFT FAILING ON PURPOSE" comment above the defect-7 test (report 05 finding 4);
   documentation-engineer adds the spark producer change to `docs/storage.md`.
5. Orchestrator: fill the **evidence lines** of the eight gate items in `human-decision.md`. Never
   tick a box.

**Open question for the human, not yet answered:** the throughput figures in report 03 and
`docs/storage.md` were measured **before** the step (f) repair added per-row codec validation to the
serving and curated loaders. Nobody re-measured. Either run one more bounded load to get honest
numbers, or close the phase on correctness and leave the existing caveat in place.

**Nothing is committed.** The working tree holds all of Phase 7. `modules/storage/` is entirely
untracked, which also means the reviewer has no diff to read and must review whole files
(report 05 finding 5).

Purpose: a short, current summary so a FRESH agent can be started cheaply instead of resuming a
large one. Maintained by the orchestrator. Read this plus your own step's section; read the full
reports only if your step needs their detail.

Last updated: 2026-11-10, after the step (f) repair went green.

## Phase

Phase 7 = stage S07, storage adapters and loading. Work order: `prompt.md` (human decisions in
section 4, hard limits in section 6). Evidence: `command-output.md`, `reports/`,
`human-decision.md` (the human's file). Base commit `ebf885d`; nothing committed this phase.

## Step status

| step | owner | state |
|---|---|---|
| a | domain-engineer | DONE. `modules/core`: 6 storage ports, 4 operational records, vector types, 7 golden files. Its report was lost to a usage limit; verified instead by core 924 tests passing. Recorded as an evidence gap. |
| b | dependency-updater | DONE. Ledger: `awssdk 2.57.11`, `parquet 1.16.0`, security floors `snappy-java 1.1.10.9`, `aircompressor 2.0.3`. Report at `reports/dependencies/phase-07-storage-aws-parquet.md`. |
| c | build-engineer | DONE. `build.sbt` wiring. Found that `excludeDependencies`/`dependencyOverrides` are NOT inherited through `dependsOn`, so the floors were inert on `crossModuleTests`; and that a Runtime dep does not travel over `compile->compile`, so `services` had Hadoop's API half with no implementation. Fat jar 95.9 MB. |
| d | storage-engineer | DONE + addendum. 18 main + 15 test files. Real-export load: 49,037 rows, 0 errors, second pass a no-op. Throughput 6,941–23,077 rows/s against in-memory fakes. Reports 01 and 03. |
| e | spark-engineer | DONE. Fresh export `run-7c0f1e2d-0101-4000-8000-000000000101`, 138 s, 0 rejected records. All 208 counters and all four manifests **identical** to run-0021; `configDigest` byte-identical. Report 02. |
| f | test-engineer | DELIVERED as BLOCKED-ON. 32 tests over the real producer; 25 pass, **7 real defects found**. Report 04. |
| f-repair | storage-engineer | CODE DONE, VERIFIED GREEN; REPORT OUTSTANDING. All 7 fixed. Files: `load/AnalyticRows.scala` (new), `load/Loaders.scala`, `vectors/VectorMetadataCodec.scala`. `sbt check` passed 2026-11-10 08:06:26. The agent hit the usage limit before writing its report; wave 1b writes it from the diff. |
| spark-fix | spark-engineer | WAVE 1a. Human decision 10: stop emitting a WORK summary with no year and a COLLABORATION_PATH summary not FOUND; make the drops visible as counters. Expected no count change on the 1k cohort. |
| repair report | storage-engineer | WAVE 1b. Fresh agent, written from the diff and the observed test output. Becomes `reports/05-storage-repair.md`. |
| g | documentation-engineer | WAVE 2a. `docs/storage.md`, transcribed from reports 01-05. |
| h | code-reviewer | WAVE 2b. Read-only verdict; owns spec gate item 7, which no implementer may claim. |
| hooks | factory-engineer | WAVE 2c. The first attempt was cut off by the usage limit on its first step and changed nothing. Restarting fresh. Needs human ratification + session restart. |

## The seven defects of step (f) — acceptance criteria for the repair

Root cause of 1-3: `DynamoDbAnalyticsLoader` and `S3CuratedLoader` never decoded rows through the
core codec, although both scaladocs claimed they did.

1. Serving loader accepted a row whose identifier does not match its content (the shape of the stale
   COAUTHORED_WITH ids of Phase 6 runs 0003-0009, which must never be loaded).
2. Serving loader accepted a row with no provenance and stamped it with the load's own provenance.
3. Curated copy validated nothing; `rowsRejected` structurally always 0, and an invalid row was
   written to the curated prefix *and registered as valid*.
4. Manifest `sortKey` never checked.
5. No loader checked that a table reference belongs to the run its manifest names.
6. Venue sentinel: Spark writes `"none"` for a venue-less work; storage copied it into a validated
   venue-id field, so the whole paper summary was refused. Third instance of the step (d) failure
   mode. Fixed consumer-side.
7. `filterableMetadata` vocabulary mismatch. **Human decision: the consumer translates and
   enforces** (`modules/core` and the producer unchanged).

## Verification baseline

**Current green `sbt check`: 2026-11-10 08:06:26, EXIT=0, 1244 s.** It covers the repaired tree, and
no source is newer than the marker. Counts: core 924, hadoop 150, entityResolution 104,
sparkAnalytics 58, storage 156 (4 canceled), **crossModuleTests 306 (0 failed, 0 ignored)**,
datasetValidation 43. **Total 1,741 tests, 0 failed, 0 ignored.**

storage's 4 canceled tests are the bounded AWS integration tests, enabled only by
`-Dscholarchain-storage.integration=true`. That is intended.

(The earlier 02:24:39 green ran with 7 tests marked `ignore`. It is historical only.)

A full `sbt check` takes 20-45 minutes. **Never start sbt while another sbt is running**
(`pgrep -f "sbt-launch.jar"`).

## Human decisions already given (do not re-litigate)

1-8 in `prompt.md` section 4: real AWS SDK v2 low-level, no `dynamodb-enhanced`; `parquet-hadoop`
with a format-agnostic row-source port; in-memory fakes only, AWS integration tests disabled by
default; fresh bounded local Spark run as load input; both Neptune bulk-CSV and `neptunedata`
adapter; OpenSearch skipped; keep the implemented `SparkOutput` layout; fix logical names and the
DynamoDB key design, embedding dimension unset until Phase 8.

Given 2026-11-10 (`human-decision.md` items 9-11): consumer translates filterable metadata; producer
stops emitting unindexable summaries; `topic-institution-summary-v1` having no producer is an
accepted recorded gap carried into S08/S09.

## Open items the human must still resolve

- No approved vulnerability scanner exists, so the S21 gate can only be reported incomplete.
- The EMR runtime image carries vulnerable compression libraries no ledger pin can fix.
- `ResearcherMetricCache`: storage-engineer recommends not adding it; decision outstanding.
- **Service limits are unsourced and the S3 Vectors filter wire form is unverified.** Nine numeric
  bounds in `modules/storage` are module contracts, not transcribed limits, because documentation
  fetches were blocked by the guard hook. MANUAL ACTION before any cloud load.
- The `parquet-hadoop` 1.16.0 local-file vectored-read defect, worked around with
  `parquet.hadoop.vectored.io.enabled = false`; it did not appear in the Spark path.
- The two hook defects (factory-engineer diff in flight) and the test-stop tension.
- Two producer-emittable records with no valid core representation — decided (producer stops), not
  yet implemented.

## Carried conditions — bind every number in this phase

- `er-researcher-v1` is untuned with no human gold labels. Nothing loaded is validated identity
  truth. Phase 5 finding F-C is still open.
- `j09-export:<hadoop run id>` is snapshot-level provenance and NOT a resolvable source record.
- No output row carries the entity-resolution run id; the run manifest is the only link.
- Phase 6 runs 0003-0009 carry stale `COAUTHORED_WITH` edge ids and must not be loaded.
- The approved-script and approved-environment registry (`docs/agents.md` section 8) is EMPTY, so no
  cloud run, no EMR run and no registered-script run has happened or may happen.
- No AWS service has been contacted at any point in this phase.

## Known tooling defects

- Formatter hook prints "Formatting NOT confirmed" on every Scala write and leaves empty junk
  directories; the file is in fact formatted. Fix in flight.
- Dangerous-command guard gives text-match false positives (it has blocked a public documentation
  fetch and a heredoc whose comments merely contained "credential") and fails closed on `cd` prefixes
  and redirects to `$VARIABLE` paths. Use literal absolute paths and the Write/Edit tools. Fix in
  flight.
- The test-stop hook blocks a stop when any source is newer than the marker, which also blocks the
  orchestrator while a subagent holds the only permitted sbt.

## Operating notes for a fresh agent

- Never bypass a hook. Report a block as evidence.
- Never write `.claude/.last-test-run` by hand; only the `markTestRun` task writes it.
- One owner per artifact. If you need a change outside your tree, return `STATUS: BLOCKED-ON` with
  `BLOCKED-ON OWNER:` and the evidence.
- Report only commands actually run and their real outcomes. Separate observed output from
  assumption. Report failures.
- No commit, no push, unless the human asks in this session.

## Operating rules learned 2026-11-10 (carry into Phase 8 and later work orders)

These rules are not constitutional. To make them binding on every agent, they need a factory-engineer diff to `docs/agents.md`, ratified by the human.

1. **One full `sbt check` per phase.** Owners run only their module's tests (`sbt <project>/test`). The last owner, normally test-engineer, runs the single full check.
2. **Never two sbt JVMs at once.** Check with `ps -axo pid,command | grep "[j]ava.*sbt"`. `pgrep -f sbt-launch.jar` gives false hits from the shell wrappers of poll loops. A java process whose parent is the sbt JVM is a forked test JVM, not a second sbt.
3. **Long sbt runs:** write a launch script with the Write tool, run it under nohup, and log to `target/phase-logs/<name>.log` with a final EXIT line. Then poll the log. Do not redirect to the session scratchpad path, because guard D8 false-matches "claude" in it. A plain background command was cut off partway through.
4. **A hook block is evidence.** Never rephrase or restructure a command to get past one. Report it instead. In Phase 7, two agents worked around D8 this way, which broke this rule.
5. **The stop-hook loop.** While a subagent holds sbt, the test-stop hook blocks every orchestrator stop. Do not start a competing sbt to clear it. Wait for the agent's report. The scoped `stop_hook_active` fix is deferred to Phase 8 (human decision 17).
