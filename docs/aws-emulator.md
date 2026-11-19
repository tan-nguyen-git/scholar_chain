# AWS Emulator evaluation (Phase 15, optional course bonus)

Written 2026-11-18 by documentation-engineer (S19), on branch `phase-13`, HEAD `222e17a`. The storage change described here was committed in `f963eef` (Observed: orchestrator, 2026-11-18).

Labels. **Observed** means the orchestrator saw the output; the source is the working log `target/phase15-logs/emulator-log.md` (git-ignored, entries 1 to 15 read by the author; entries 16 to 19 were never saved to that file and come from the orchestrator's work order of 2026-11-18). **Assumed** means nobody saw it. The author ran nothing for this document.

A step-by-step reproduction guide is in [aws-emulator-runbook.md](aws-emulator-runbook.md), and snapshots of the two scripts are in [aws-emulator-scripts.md](aws-emulator-scripts.md).

## Status in one paragraph

The emulator-backed storage run was done by the human on 2026-11-18 (evening, local time) and passed: 3 tests succeeded, 0 failed, 1 canceled by design (Neptune), `EXIT=0`. Source: `target/phase15-logs/emulator-storage-tests.log`, read by the author, plus the human's on-screen report relayed in the orchestrator's work order. Section 7 has the result and what it does and does not show. It shows the adapters work against the emulator. It does not show fidelity to real AWS.

## 1. What it is

The AWS Emulator is a local program that answers AWS API calls. Facts from the product documentation, read by a web-fetch agent (log entry 2, Observed: agent report, not independently checked):

- State is in memory. One Region and one account per emulator.
- IAM is not evaluated the way AWS does it.
- An operation that is not implemented returns HTTP 501.
- S3 is path-style only, and the SDK feature that injects a host prefix must be disabled.
- Telemetry is on by default; `--telemetry off` or `EMULATOR_TELEMETRY=off` turns it off. The log of the running container showed telemetry ON (Observed, entry 7).
- Licence per its README: source CC0, `vendor/` Apache-2.0 (entry 2).
- The documentation gives no per-service support list and no fidelity scores. Support for S3, DynamoDB, S3 Vectors, Neptune and EMR was not confirmed by the documents (entry 2). Release notes mention fixes for several services; that they are implemented is Assumed.

Why it was looked at: the course announced an optional +5 point bonus for using it, with a written explanation and a YouTube video, both by the human. It does not change the project requirements (entry 1). This file is the written source material only. It is not the video script.

## 2. What was downloaded, and how

All Observed, log entries 3 to 7, except where marked.

- Machine: macOS, arm64, Docker server 29.8.0, no sbt running.
- The user approved the download in chat. The package `aws-emulator-aarch64.rpm` was fetched from the vendor's download site (`downloads.aws.com`, path `aws-emulator/packages/aws-emulator/LTS/latest/`) by a `docker build` `ADD` line.
- The aarch64 file name was derived by swapping the architecture in the x86_64 name that the documentation page gives. That derivation is Assumed; the build succeeded with it.
- The RPM size was not recorded.
- **The package signature was NOT verified.** `rpm` warned that the signing key was not imported (`NOKEY`). The package was installed unverified.
- Image: tag `aws-emulator`, arm64, 1,857,963,045 bytes. The Dockerfile lives outside the repository (the orchestrator's scratchpad), copied from the documentation page with only the RPM name changed. It is not committed.
- First start attempt by the agent was blocked by the secret-read guard `[S1-secret-read]`, because the documented run command mounts a state directory under the home directory's `.aws` folder. It was not worked around. The user started the container in their own terminal: name `aws-emulator-sc`, host port `127.0.0.1:9297`. `docker ps` showed Up, `GET /__admin/health` returned `ok`, and the log said request authentication is enabled. The container listens on all addresses inside the container; the host port is bound to loopback only.
- The emulator's generated test credentials and CA live in its state directory. Agents cannot read that directory, and no credential or key material appears in this document.

## 3. Probe results

The probe script `target/phase15-logs/probe-emulator.sh` was run by the user. Output was pasted into chat. "OK" means only that the call returned success, not that the service behaves like AWS.

First run (entry 9, Observed). Answered OK: `sts get-caller-identity`, `s3 create-bucket`, `s3 list-objects-v2`, `dynamodb create-table`, `s3vectors create-vector-bucket`, `create-index`, `put-vectors`, `query-vectors`, `secretsmanager create-secret`, `kms list-keys`, `neptune describe-db-clusters`, `neptune-graph list-graphs`, `emr list-clusters`, `ecr describe-repositories`, `ecs list-clusters`. Failures:

- `s3 put-object` failed because of a bug in the probe (`--body /dev/null` is not a regular file). Not an emulator result.
- `dynamodb put-item` and `get-item` returned `ResourceNotFoundException` right after `create-table` returned OK. Cause unknown at that time.

Second run, probe fixed (entries 10 and 13, Observed). OK: `sts`, `s3 create-bucket`, `put-object`, `get-object`, `list-objects-v2`, `dynamodb describe-table`, `wait table-exists`, `put-item`, `get-item`, `s3vectors put-vectors`, `query-vectors`, `kms`, `neptune`, `neptune-graph`, `emr`, `ecr`, `ecs` list calls. `create-table`, `create-vector-bucket`, `create-index` and `create-secret` failed with "already exists", because the emulator keeps state in memory between runs and the first run had created them. Not an emulator fault.

Inference (entry 13, not re-tested): the earlier `ResourceNotFoundException` was probably a short table-creation delay. An immediate write after `create-table` was not re-tested. Adapters must wait for the table before writing.

Not shown by the probes: that any operation behaves like AWS, and any Neptune data-plane call. `neptune describe-db-clusters` and `neptune-graph list-graphs` are control-plane list calls. The storage-engineer study (entry 12, agent report, not independently checked) expected `executeOpenCypherQuery` to be likely 501 on the emulator. That is Assumed.

## 4. What was changed in the repository

Owner: storage-engineer. Committed in `f963eef`. The study that motivated it is entry 12 (agent report). Files read by the author on 2026-11-18:

- `modules/storage/src/main/scala/scholarchain/storage/EmulatorEndpoint.scala` (new). The JVM property is `scholarchain-storage.emulator-endpoint`. `parse` accepts only an `https` URL whose host is exactly `127.0.0.1`, `localhost` or `[::1]` (compared whole, lower-cased), with no user information, query, fragment or path beyond `/`. A refusal names the rule and never echoes the offered value. `resolve` returns an endpoint only when the integration property is `true` and the endpoint property is set; a bad value is an error, not silently dropped. With the integration property absent the endpoint property is ignored.
- `modules/storage/src/main/scala/scholarchain/storage/AwsClients.scala`. Overloads `s3(region, emulator)`, `dynamoDb(region, emulator)` and `s3Vectors(region, emulator)` take an optional endpoint. Per the file's own header: with an endpoint, S3 uses path-style addressing and host-prefix injection is disabled on the S3, DynamoDB and S3 Vectors clients; the Neptune client is not affected; with no endpoint the clients are built as before. The header says it opens no connection and makes no call. That "built as before" is the file's claim. The code reviewer could not run `git`, so it did not verify it (entry 15).
- `modules/storage/src/test/scala/scholarchain/storage/EmulatorEndpointSpec.scala` (new) and `AwsIntegrationSpec.scala`. In emulator mode the Neptune test cancels (it is skipped with the message "skipped in emulator mode"), and the S3, DynamoDB and S3 Vectors tests run against the endpoint.
- The integration flag is the existing `-Dscholarchain-storage.integration=true`. The operator-facing text is in [storage.md](storage.md) section 11.3.

Test counts, from the orchestrator's reading of storage test logs (entries 14 and 18, Observed):

| Round | Command | Result |
|---|---|---|
| 1 (36 new tests, entry 14) | `sbt storage/test` | 447 passed, 0 failed, 4 canceled, EXIT=0 |
| 2 (8 new refusal cases, entry 18) | `sbt storage/test` | 454 passed, 0 failed, 4 canceled, EXIT=0 |

The 4 canceled are the 4 AWS integration tests, skipped because the integration property is unset in a normal run ([storage.md](storage.md) section 11.3). So these counts say nothing about the emulator run. The 8 new refusal cases of round 2 were: trailing dot, percent-encoded host, unicode lookalike, IPv6 zone, two long-form `::1` forms, empty user information, non-numeric port. All were refused, and the guard was not changed (agent report, entry 18). Long-form `::1` is refused because the guard compares with the literal `[::1]`, a safe default.

## 5. Review history

- Entry 15, code-reviewer: CHANGES-REQUESTED, no blocker in the Scala code. Findings on the script: not every real AWS environment variable was unset (could sign with real keys, medium); replacing the JVM trust set might break sbt on a cold cache (medium, unverified); password redaction only on normal exit; stale header comments; some missing test cases.
- Entry 16, round 1: the resumed agent ran as `general-purpose`, so the write-scope hook `[O1-one-writer]` refused its Scala edits (the hook working as designed). It fixed findings 1 to 4 in the human-run script (credential isolation, warm-up compile before the trust-store change, EXIT-trap redaction, header comment). `bash -n` passed per its own report. The script was not executed.
- Entry 17: findings 5 and 6 were re-ordered from a fresh storage-engineer. The script edits were made by a non-owner agent under `target/` (unowned), so the next reviewer must read the script in full.
- Entry 18, round 2: findings 5 and 6 done (section 4).
- Entry 19: a second code-reviewer pass was ordered, with the whole script to be read in full. **Its verdict is not recorded in this document.** Unverified.
- Layout correction after the first run attempt (2026-11-18, Observed: human, relayed by the orchestrator). The script failed once with "no credentials file", because it assumed a different state directory layout (default `.../emulator` and a file named `credentials`). The human looked at the real layout: a directory named `9297` (the port) holding `ca.pem`, `config`, `emulator_credentials` and `truststore.p12`. The script was then fixed to default to the `9297` directory and to accept `emulator_credentials`. **Review limitation:** this fix was reviewed only by the orchestrator, who read the four edited places and ran `bash -n`. There was no second code-reviewer pass on it. The fix is under `target/` and is not committed.

## 6. How the run is meant to work, and its limits

From the header of the runner script (read by the author; the header describes intent, not observed behavior):

- It is for the human to run in their own terminal. The agent that wrote it never read the emulator state directory.
- Inputs are read at run time: the emulator state directory (credentials, an optional config, a CA PEM, a PKCS12 truststore), the endpoint (default `https://127.0.0.1:9297`), and the truststore password (never invented; asked for with hidden input if unset).
- Credential isolation: AWS profile, key, token, endpoint and similar variables are unset, so the only source of keys is the emulator's credentials file. That the AWS CLI and the Java SDK honour those variables is Assumed.
- The storage tests are not forked, so the test JVM is the sbt JVM. The trust options go to the second sbt command only, through `JAVA_TOOL_OPTIONS`, which replaces that JVM's default CA set. The script therefore first runs `storage/Test/compile` under normal trust, then runs the tests offline. That the warm-up covers every dependency is Assumed.
- The truststore password reaches the JVM start-up message in the log; an EXIT trap replaces it with `*****`. While the run lasts it is visible in that process's environment. The script itself says that if the password is a real secret, it should not be used.
- Signed requests must not pass a proxy; the script sets `NO_PROXY` for loopback and removes proxy variables.
- It creates only if absent and deletes nothing in AWS. The files it overwrites are its own, under `target/phase15-logs/`.

What was not tested or is not covered:

- Any Neptune data-plane behavior. The Neptune test canceled in the emulator run (section 7), so openCypher was not exercised.
- Behavior of the emulator compared with real AWS for any service. The probes and the section 7 run show that the adapters' calls succeed against the emulator, nothing more.
- Persistence: the emulator keeps state in memory, in one Region and one account. Nothing was tested across an emulator restart.
- Any other test class, and any service route (REST) against the emulator. Only `AwsIntegrationSpec` ran.
- The RPM signature, and the vendor's telemetry setting for this container.
- The cloud run of 2026-11-18 did not use the emulator. See [infrastructure.md](infrastructure.md) section 9 for what was observed in the cloud.

## 7. Results of the emulator-backed storage run

**STATUS: DONE, PASSED (Observed, human-run).** The human ran the fixed runner script in their own terminal on 2026-11-18, evening local time. The author did not run it. The log file `target/phase15-logs/emulator-storage-tests.log` (redacted, git-ignored) was read by the author; the on-screen account of the resources and of the earlier failed attempt comes from the human via the orchestrator's work order.

| Field | Value |
|---|---|
| Date and time of the run | 2026-11-18, log timestamps 10:15:33 PM (warm-up) to 10:15:37 PM (tests), local time (Observed: log lines 6 and 28) |
| Commit | Not recorded in the log. HEAD when this was written is `222e17a`; the storage code under test was committed in `f963eef`. That the run used that code is Assumed. The runner script is under `target/` and not committed. |
| Log path | `target/phase15-logs/emulator-storage-tests.log` |
| `AwsIntegrationSpec`: S3 test | "an object is written once and read back with its provenance": succeeded (637 ms) (log line 18) |
| `AwsIntegrationSpec`: DynamoDB conditional write | "a conditional item write behaves as the operational contract says": succeeded (131 ms) (log line 19) |
| `AwsIntegrationSpec`: S3 Vectors filter | "the vector filter wire form is the one the service understands": succeeded (78 ms) (log line 22) |
| `AwsIntegrationSpec`: Neptune test | "the openCypher statements this module sends are accepted by the engine": CANCELED, 1 ms, "skipped in emulator mode (-Dscholarchain-storage.emulator-endpoint is set)" (log lines 20 and 21). By design. |
| Totals | "Total number of tests run: 3", "Tests: succeeded 3, failed 0, canceled 1, ignored 0, pending 0", "All tests passed." (log lines 24, 26, 27) |
| Final `EXIT=` line | `EXIT=0` (log line 29) |

Run shape (Observed: log and human). The script first created the resources if absent in the emulator: S3 buckets `emu-raw`, `emu-curated`, `emu-graph`, `emu-rag`; DynamoDB table `emu-run-ledger`; vector bucket `emu-vectors`. The first run attempt that got that far printed "created" for them; a second run printed "present". Step 1 warmed the sbt caches under normal trust (log line 6, `[success]`). Step 2 ran `AwsIntegrationSpec` offline under the emulator trust store (log lines 7 and 8 show the trust-store options picked up; the log shows only the file name and type, no password). The script asked for the trust-store password with a hidden prompt, the human pressed Enter (omitted it), and the tests passed, so no password was needed (Observed: human).

What this shows:

- The adapters' S3 put and get with provenance, the DynamoDB conditional write, and the S3 Vectors filter wire form each work against the emulator, through the endpoint override described in section 4.
- The tests are the same `AwsIntegrationSpec` cases that are used for real AWS. They ran here because the emulator-endpoint property was set together with the integration property (the Neptune skip message in log line 21 shows the property was set).
- The endpoint override, the path-style and host-prefix settings, and the TLS trust set-up were sufficient for these three tests.

What this does not show:

- Fidelity to real AWS. Passing against the emulator says nothing about how real S3, DynamoDB or S3 Vectors behave. These tests have not been run against real AWS in this phase by this document's evidence.
- Neptune. The openCypher test canceled, so no Neptune behavior was exercised.
- Durability. The emulator keeps state in memory, in one Region and one account.
- Anything beyond the three small tests (single object, single conditional write, one vector filter). No load, concurrency or failure behavior.
- That the script's fix was independently reviewed. See section 5.
