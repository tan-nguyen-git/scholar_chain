# Report 09: domain-engineer, repair of D1 / D-1 / E1 (step d1, core)

Source: verbatim model output of the domain-engineer subagent, assembled by the orchestrator. Handback number 1 of 1. Work order first line: "Use the domain-engineer agent. You own `modules/core/**` only." (brief: `../briefs/09-domain-engineer-config-echo.md`). Received 2026-11-11 (UTC timestamp not recorded). The orchestrator's check of the central claims is in `../STATE.md`.

---

STATUS: COMPLETE
OWNER: domain-engineer
WORK ORDER: Phase 11 step d1 (S02 repair), brief /Users/roserobot456/Projects/scholar_chain/docs/agent-runs/phase-11/briefs/09-domain-engineer-config-echo.md. Repairs D1, D-1 and E1, the configuration error sites that repeated the rejected value.

FILES CREATED:
- /Users/roserobot456/Projects/scholar_chain/target/phase11-logs/run-core-repair.sh (launch script, under target/)
- /Users/roserobot456/Projects/scholar_chain/target/phase11-logs/core-repair.log (run log, ends in EXIT=0)

FILES MODIFIED:
- /Users/roserobot456/Projects/scholar_chain/modules/core/src/main/scala/scholarchain/core/config/ScholarChainConfig.scala
- /Users/roserobot456/Projects/scholar_chain/modules/core/src/test/scala/scholarchain/core/ConfigSpec.scala
(`git status --short modules` shows only these two files. `git diff --stat`: 2 files changed, 227 insertions, 25 deletions.)

DECISION (shared rule or config layer): I fixed this in the config layer only. The shared `Rules.matches`, `Rules.id`, `Rules.anyId` and `Rules.utcInstant` in `Validation.scala` are unchanged, so no record validator, golden or contract expectation is affected. `ScholarChainConfigLoader.validate` now uses its own helpers, which never include the value: `matches`, `versionLabel`, `bucket`, `table`, `pos`, `nonNegative`, `confidence`, `year` and `window`. Each one has the same condition, error path and ErrorCode as the shared rule it replaces. Only the message text changed. It imports only `check`, `nonBlank`, `MinYear`, `MaxYear` and `VersionLabel` from `Rules`, so a call that quotes a value cannot reach the shared rules by accident.
Consequence: `Rules.id`, `Rules.anyId` and `Rules.utcInstant` still quote values in record validation. That is not a configuration path (see RISKS).

MESSAGES CHANGED (old fragment -> new text). The key is always in the error path, and `render` prints it:
1. `Validation.scala:155`, as used by config through `matches`, `bucket`, `table` and `versionLabel`: `is not a valid <what>: '<value>'` -> `is not a valid <what>`. Applies to application.region, storage.*Bucket, neptune.graphName, neptune.endpoint, every dynamodb.* table, s3Vectors.*, entityResolution.policyVersion, retrieval.fusionPolicyVersion, graph.policyVersion and bridge.algorithmVersion.
2. `:567-568` distinctValues: `every operational table needs its own name: k1=v1, k2=v2, ...` -> `every operational table needs its own name; these keys share one: <keys that share a name>`. The error path stays `dynamodb.runLedgerTable`.
3. `:590` port: `must be in [1, 65535], got <port>` -> `must be in [1, 65535]`.
4. `:449` file load: `cannot load <path>: <library message>` -> `cannot load the configuration file named by SCHOLARCHAIN_CONFIG_FILE: it is not valid HOCON, or a substitution in it cannot be resolved`. The library message is no longer forwarded.
5. `:464` wrong type: `wrong type: <library message>` -> `wrong type: expected a string | a 32-bit integer | a 64-bit integer | a number`. The library message is no longer forwarded.
6. Other value-echo sites in the same file, outside the brief's list. I made them value-free because they break the same rule:
   - `:407`: `configuration file not found: <path>` -> `the configuration file named by SCHOLARCHAIN_CONFIG_FILE is not found`.
   - `:437`: `unknown configuration key in <path>` -> `unknown configuration key in the file named by SCHOLARCHAIN_CONFIG_FILE`.
   - configVersion: `configuration version <v> is not supported; supported: 3` -> `configuration version is not supported; supported: 3`.
   - Confidence: `must be a number in [0, 1], got <v>` -> `must be a number in [0, 1]`.
   - pos and nonNegative: `must be > 0, got <v>` and `must be >= 0, got <v>` -> `must be > 0` and `must be >= 0`.
   - Year: `year <v> is outside [1000, 9999]` -> `must be a year in [1000, 9999]`.
   - Window: `start year <s> is after end year <e>` -> `start year must not be after end year`.
   - Thresholds: `rejectThreshold <r> must be < acceptThreshold <a>` -> `rejectThreshold must be < acceptThreshold`.
   - Job deadline: `jobDeadlineMs <j> must be >= synchronousDeadlineMs <s>` -> `jobDeadlineMs must be >= synchronousDeadlineMs`.
   - Idempotency window: `idempotencyTtlSeconds <i> must be <= queryJobTtlSeconds <q>: a replay must find its job` -> the same sentence without the two numbers.

EXISTING TESTS WHOSE EXPECTATIONS CHANGED: none.
- I searched `modules`, `tests` and `datasets` test sources for the old fragments: "is not a valid", "got ", "not supported", "cannot load", "wrong type", "own name", "configuration file not found", "unknown configuration key in", "must be an ISO", "outside [", "is after end", "must be >= ", "must be < ", "must be <= ". I excluded `ConfigOmissionAdversarialSpec`, as the brief asks.
- No test asserts on any changed configuration message. The hits were test names, comments, or other modules' own messages, for example `EmbeddingRepairSpec:299` and the comment at `AdversarialStorageLoadSpec:818` about a record validator. The only existing ConfigSpec message assertions ("refusing to read a .env* file", and the missing-keys message that lists keys and env names) are untouched and still pass.

GOLDENS OR CONTRACTS CHANGED: none. The config schema, key names, configVersion, SupportedVersions, the digest, what is validated, error paths and ErrorCodes are all unchanged. The pinned digest test still passes.

NEW TESTS (ConfigSpec, 8 tests). Each puts a marker inside the rejected value and asserts that the refusal names the key and does not contain the marker:
- a malformed string value is refused by key and shape, without the value. Covers 8 keys, including `neptune.endpoint = svc-user:PWMARKQ7Z@...`, and checks that neither the user information nor "svc-user" is repeated.
- two tables with the same name are refused by key, without any table name. queryJobTable = idempotencyTable = `ops-MARKDUP21X`. Checks that both keys are named and that none of the other six table values appears.
- an out-of-range port and other numeric refusals do not echo the number: port 70493, graphLimit, maxWorkflowRetries, acceptThreshold 1.73519, configVersion 40919.
- cross-field refusals name the keys and the rule, without the values: rejectThreshold, jobDeadlineMs, idempotencyTtlSeconds, window start after end, and an end year out of range.
- a wrong value type is refused by key and expected type, without the value: port, and a double.
- an unparsable configuration file is refused without file text or its path (the :449 parse branch).
- an unresolvable substitution `${SC_MARKSUBST_TOKEN}` is refused without the variable name or the file path (the :449 resolve branch).
- a missing file and an unknown file key are refused without the file path (:407, :437).

COMMANDS RUN:
- Read-only: the brief, STATE.md, the D-1 / E1 / D1 sections of reports 06, 04 and 02, source reads with `cat -n`/`sed -n`, and greps over `modules`, `tests` and `datasets` for old fragments.
- `ps -axo pid,command | grep "[j]ava.*sbt" || echo none` -> `none`, before the start and again after the run.
- `nohup bash /Users/roserobot456/Projects/scholar_chain/target/phase11-logs/run-core-repair.sh > /Users/roserobot456/Projects/scholar_chain/target/phase11-logs/core-repair.log 2>&1 &`. The script runs `sbt --batch "core/scalafmtCheck" "core/Test/scalafmtCheck" "core/test"` and then `echo "EXIT=$?"`. I waited for the EXIT line with an until-loop.
- `git status --short modules` and `git diff --stat`.
- Not run: the root `sbt check`, any other project's tests, and any write to `.claude/.last-test-run`.

TEST RESULTS (observed in core-repair.log):
```
[info] scalafmt: Checking 1 Scala sources (/Users/roserobot456/Projects/scholar_chain/modules/core)...
[success] Total time: 1 s, completed Nov 11, 2026, 8:40:49 PM
[info] scalafmt: Checking 1 Scala sources (/Users/roserobot456/Projects/scholar_chain/modules/core)...
[success] Total time: 0 s, completed Nov 11, 2026, 8:40:49 PM
...
[info] Total number of tests run: 1236
[info] Suites: completed 15, aborted 0
[info] Tests: succeeded 1236, failed 0, canceled 0, ignored 0, pending 0
[info] All tests passed.
[success] Total time: 5 s, completed Nov 11, 2026, 8:40:54 PM
EXIT=0
```
- All 8 new ConfigSpec tests are listed as passing (log lines 174-181).
- `grep -c "isn't formatted"` on the log -> 0.

VALIDATION RESULTS: core/scalafmtCheck and core/Test/scalafmtCheck [success]. core/test 1236/1236 passed, EXIT=0. No sbt JVM was left running.

ASSUMPTIONS:
- The `Validation.scala:155/:225/:245/:178` echo matters for D1 only where the config loader reaches it. Config reaches only `matches`, which is now replaced in the config layer. `id`, `anyId` and `utcInstant` are not called by the config loader (checked by reading `validate`). Per the brief, record-validator text is out of scope for a narrow fix.
- The file path in SCHOLARCHAIN_CONFIG_FILE is treated as a configuration value that may carry a secret, so I removed it from :407 and :437 as well. That goes slightly beyond the listed sites.
- The new tests would fail on the old code: old `matches`, distinctValues, the port check and the getMessage paths all put the value or the file text into the message. This is by reading. I did not run the new tests against the old code (no mutation run).
- I did not check what Typesafe Config puts in its exception messages. It does not matter now, because none is forwarded.

RISKS:
- Downstream modules affected: services (`Main.scala:115/163` prints `e.message`, which is now value-free, so ConfigOmissionAdversarialSpec :58, :73 and :138 are expected to pass). Also anything that displays configuration errors. The change is message text only, not a contract field change (non-breaking, no wire or schema change).
- NOT VERIFIED: I did not run `tests/**`, including ConfigOmissionAdversarialSpec, which I did not read, as the brief requires. I did not write the tests that prove the repair in `tests/`; test-engineer reruns them. I did not run the other modules' tests.
- Residual, not in scope: the shared `Rules.matches`, `id`, `anyId` and `utcInstant` (and confidence, positive, year and window) still quote values when they validate records. Any future config check that calls `Rules.*` directly instead of the local helpers would reintroduce the echo. The scaladoc on `validate` states the rule.
- Operators now get less detail. The message names the key and the rule but not the bad value, so an operator must inspect their own input.
- D-6, D-7, C6, D3 and the D2 pass-through in services were not touched.
- SubagentStop is strict (rule 16.6). I changed Scala and ran only core/test, so the stale-marker block is expected when this run ends. I did not observe its text before handing back, so I cannot quote it. Only the full `sbt check` clears it.

MANUAL ACTION REQUIRED: none from the human for this step. The orchestrator should route test-engineer to rerun ConfigOmissionAdversarialSpec, and code-reviewer to review this diff.

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none

NEXT GATE: code-reviewer (S13) reviews this diff. test-engineer reruns ConfigOmissionAdversarialSpec :58, :73 and :138 and the other crossModuleTests. Then comes the phase's single full `sbt check` (step i), which also clears the expected SubagentStop marker block.
