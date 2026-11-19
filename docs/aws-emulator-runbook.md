# AWS Emulator runbook: reproduce the local emulator work

Written 2026-11-18 by documentation-engineer (S19), branch `phase-13`, HEAD `222e17a`. It is the base for the human's written explanation for the optional course bonus. The human records the video.

Labels. **Observed** means someone saw the output; the source is named. **Assumed** means nobody saw it. The author of this file ran nothing. Every step below is a write-up of what other people ran. The companion evaluation is [aws-emulator.md](aws-emulator.md), and verbatim copies of the two scripts are in [aws-emulator-scripts.md](aws-emulator-scripts.md). `<REPO>` means the repository root on your machine.

## 1. Purpose and scope

- The course announced an optional +5 point bonus for using the AWS Emulator, with a written explanation and a video, both by the human (Observed: [aws-emulator.md](aws-emulator.md) section 1, from working-log entry 1). It does not change the project requirements.
- The emulator is a local program that answers AWS API calls. It is not a substitute for real AWS. Facts from its documentation, read by a web-fetch agent (Observed as an agent report, not independently checked): state is in memory; one Region and one account per emulator; IAM is not evaluated the way AWS does it; an operation that is not implemented returns HTTP 501; telemetry is on by default and `--telemetry off` turns it off. The running container's log showed telemetry ON (Observed, log entry 7).
- This runbook covers the emulator work done on 2026-11-18: image build, container start, a probe of which services answer, resource creation, and the storage integration test against the emulator.

## 2. Prerequisites

- macOS on arm64 and Docker. Observed: Docker server 29.8.0, arm64 machine (log entries 3 to 7, via [aws-emulator.md](aws-emulator.md) section 2).
- The `aws` CLI on PATH (Assumed: the scripts call it; its version was not recorded), `curl`, `sbt` and a JDK for the Scala run (the sbt run log shows "Homebrew Java 17.0.20.1"; Observed in `target/phase15-logs/emulator-storage-tests.log`).
- No sbt process running when you start the runner (the script refuses otherwise).

## 3. Download and image build

Observed (log entries 3 to 7; Dockerfile read by the author). The Dockerfile is in the orchestrator's session scratchpad, not in the repository. Its content:

```dockerfile
FROM public.ecr.aws/amazonlinux/amazonlinux:2023-minimal
ADD https://downloads.aws.com/aws-emulator/packages/aws-emulator/LTS/latest/aws-emulator-aarch64.rpm /tmp/aws-emulator.rpm
RUN rpm -i /tmp/aws-emulator.rpm && rm /tmp/aws-emulator.rpm \
    && mkdir -p /home/emulator && chown 1000 /home/emulator
USER 1000
ENV HOME=/home/emulator
EXPOSE 9297
ENTRYPOINT ["aws-emulator", "-b", "0.0.0.0"]
```

- The URL pattern is `https://downloads.aws.com/aws-emulator/packages/aws-emulator/LTS/latest/aws-emulator-<arch>.rpm`.
- arm64 caveat: the documentation page gives the x86_64 file name. The `aarch64` name was derived by swapping the architecture. That derivation is Assumed. The build succeeded with it.
- The RPM size was not recorded.
- **The package signature was NOT verified.** `rpm` warned `NOKEY` (the signing key was not imported), and the package was installed anyway.
- The user approved the download in chat before it was made.
- The build command is not recorded verbatim. A standard form, Assumed: `docker build -t aws-emulator <directory containing the Dockerfile>`. Observed result: image tag `aws-emulator`, arm64, 1,857,963,045 bytes.
- Inside the container the emulator listens on all addresses (`-b 0.0.0.0`). Safety comes from the host port binding in step 4.

## 4. Starting the container

The command prepared by the orchestrator:

```bash
docker run -d --name aws-emulator-sc --memory=2g --memory-swap=2g \
  -p 127.0.0.1:9297:9297 \
  -e HOME="$HOME" -v "$HOME/.aws/emulator:$HOME/.aws/emulator" \
  aws-emulator -p 9297
```

State plainly: this exact command was prepared by the orchestrator and was blocked by a hook (the secret-read guard `[S1-secret-read]`, because the mount path contains `.aws`). It was not worked around. The human started the container in their own terminal, and the exact command they typed was not captured. So the command above is the intended command, not a verified one.

Observed afterwards (log entries 6 and 7, [aws-emulator.md](aws-emulator.md) section 2):

- Container name `aws-emulator-sc`; `docker ps` showed Up.
- The host port is bound to `127.0.0.1:9297` only (loopback, not reachable from other machines).
- `https://127.0.0.1:9297/__admin/health` answered `ok`. The log said request authentication is enabled.
- The state directory `$HOME/.aws/emulator/9297` holds exactly four files: `ca.pem`, `config`, `emulator_credentials`, `truststore.p12` (the human's `ls`, relayed in the runner's header). Names only. No agent read their contents.
- Telemetry was ON in that container's log. To turn it off, add `--telemetry off` after the image name (from the documentation, Assumed to work with this image; not tried).

## 5. The probe script

Script: `target/phase15-logs/probe-emulator.sh`, copy in [aws-emulator-scripts.md](aws-emulator-scripts.md). Run it in your own terminal: `bash target/phase15-logs/probe-emulator.sh`.

What it does:

- Uses only the emulator's own state files for credentials and CA, unsets any real AWS keys or profile, and talks only to `https://127.0.0.1:9297`.
- Checks the health endpoint, then makes one call per service and prints `OK` or `FAIL` with the first 220 characters of the error. It creates throwaway resources named `sc-probe-*` and writes the output to `target/phase15-logs/emulator-probe.txt`.
- Calls probed: STS, S3 (create bucket, put, get, list), DynamoDB (create, describe, wait, put-item, get-item), S3 Vectors (create bucket, create index, put, query), Secrets Manager, KMS, Neptune and Neptune Graph, EMR, ECR, ECS (list or describe calls for the last five groups).

Results (Observed, [aws-emulator.md](aws-emulator.md) section 3, and `target/phase15-logs/emulator-probe.txt` read by the author, which holds the second run):

- First run: `s3 put-object` failed because of a probe bug (`--body /dev/null` is not a regular file). DynamoDB `put-item` and `get-item` returned `ResourceNotFoundException` right after `create-table` returned OK. Cause unknown then; inferred later (not re-tested) to be a short table-creation delay.
- Second run (probe fixed): health `ok`; OK for `sts get-caller-identity`, S3 create, put, get, list, DynamoDB describe, wait, put-item, get-item, S3 Vectors put-vectors and query-vectors, `kms list-keys`, `neptune describe-db-clusters`, `neptune-graph list-graphs`, `emr list-clusters`, `ecr describe-repositories`, `ecs list-clusters`.
- Four FAIL lines in the second run are harmless: `dynamodb create-table` (`ResourceInUseException`), `s3vectors create-vector-bucket` and `create-index` (`ConflictException`), `secretsmanager create-secret` (`ResourceExistsException`). All say "already exists", because the emulator keeps state in memory and the first run had created those resources.
- "OK" means only that the call returned success. It does not show the service behaves like AWS. The Neptune lines are control-plane list calls, not data-plane queries.

## 6. The resource-creation and test runner

Script: `target/phase15-logs/run-emulator-storage-tests.sh`, copy in [aws-emulator-scripts.md](aws-emulator-scripts.md). It was read in full by the author. Phases in order:

1. Setup and checks. Validates the endpoint (https, host exactly `127.0.0.1`, `localhost` or `[::1]`, no user info or path). Refuses to start if another sbt JVM runs. Finds the state directory, a credentials file (`credentials` or `emulator_credentials`), `truststore.p12` and a CA PEM (`ca.pem`, `ca.crt` or `ca-bundle.pem`); it checks paths only.
2. Isolation. Unsets AWS profile, key, token, container-credential, web-identity, role, endpoint, bearer-token and FIPS and dualstack variables. Disables EC2 metadata. Points the AWS CLI at the emulator's credentials, config (or `/dev/null`) and CA. Region is `us-east-1`.
3. Placeholder config. Writes a non-secret config to `target/phase15-logs/emulator-storage.placeholder.conf` with dummy values and the emulator resource names, and sets `SCHOLARCHAIN_CONFIG_FILE` to it.
4. Resource creation if absent (head or describe first, create only if missing, nothing is deleted): S3 buckets `emu-raw`, `emu-curated`, `emu-graph`, `emu-rag`; DynamoDB table `emu-run-ledger` (keys `pk` and `sk`, pay-per-request), then `wait table-exists` and a loop of up to 60 seconds until the status is `ACTIVE`; vector bucket `emu-vectors`. The vector index is created by the test itself.
5. Truststore password. Read from `EMULATOR_TRUSTSTORE_PASSWORD` if set, otherwise a hidden prompt ("input hidden, empty to omit"). Empty omits the password property. A password with a space, quote or backslash is refused. The script never invents a password.
6. Step 1, warm caches: `sbt --batch "storage/Test/compile"` under the normal trust (network allowed). Needed because the emulator trust options replace the JVM's default CA set, which would stop sbt downloading from Maven Central.
7. Step 2, the integration spec, offline: `sbt --batch -Dsbt.offline=true -Dscholarchain-storage.integration=true -Dscholarchain-storage.emulator-endpoint=<endpoint> "storage/testOnly scholarchain.storage.AwsIntegrationSpec"`, with the trust options passed as `JAVA_TOOL_OPTIONS` for that command only.
8. Summary. Redacts the password from the log, appends `EXIT=<code>`, prints the key result lines.

Safety properties (from the script's own text; the header describes intent, and the behavior was observed only in the one passing run below):

- Credential isolation: the only key source is the emulator's credentials file. That the AWS CLI and Java SDK honour those variables is Assumed.
- Refuses to run when `JAVA_TOOL_OPTIONS`, `JAVA_OPTS`, `SBT_OPTS` or `JDK_JAVA_OPTIONS` contain `-Daws.`.
- Proxy variables are removed from the script's environment and `NO_PROXY` is set for loopback. The warm-up is the one exception, if a proxy was set.
- The endpoint must be https and loopback only (the same rule as the Scala guard, section 7).
- An EXIT trap, which also runs on Ctrl-C and termination, replaces any occurrence of the password in the log with `*****`. While the run lasts, the password is visible in the second sbt process's environment.

Environment variables it honors: `EMULATOR_STATE_DIR` (default `$HOME/.aws/emulator/9297` if it exists, else `$HOME/.aws/emulator`), `EMULATOR_ENDPOINT` (default `https://127.0.0.1:9297`), and also `EMULATOR_CA_PEM`, `EMULATOR_AWS_PROFILE`, `EMULATOR_TRUSTSTORE_PASSWORD`.

Layout fix of 2026-11-18 (Observed: human, relayed by the orchestrator; [aws-emulator.md](aws-emulator.md) section 5). The first attempt failed with "no credentials file" because the script assumed a different layout. The human looked at the real directory (a directory named for the port, `9297`, with the four files above). The script was fixed to default to that directory and accept `emulator_credentials`. That fix was reviewed only by the orchestrator (four edited places read, `bash -n`), with no second code-reviewer pass.

Observed result (read by the author in `target/phase15-logs/emulator-storage-tests.log`):

```text
[info] - an object is written once and read back with its provenance (637 milliseconds)
[info] - a conditional item write behaves as the operational contract says (131 milliseconds)
[info] - the openCypher statements this module sends are accepted by the engine !!! CANCELED !!! (1 millisecond)
[info] - the vector filter wire form is the one the service understands (78 milliseconds)
[info] Total number of tests run: 3
[info] Tests: succeeded 3, failed 0, canceled 1, ignored 0, pending 0
[info] All tests passed.
EXIT=0
```

The Neptune test is canceled by design in emulator mode. The log timestamps are 10:15:33 PM (warm-up) to 10:15:37 PM (tests), 2026-11-18. The log was written by the human's own run. The log also contains a local file path in the "Picked up JAVA_TOOL_OPTIONS" line, so do not show that log on camera.

## 7. The repository change that points the storage adapters at the emulator

Observed by the author reading the source on 2026-11-18 (the earlier [aws-emulator.md](aws-emulator.md) section 4 covers the same files). Owner: storage-engineer; committed in `f963eef`.

- `modules/storage/src/main/scala/scholarchain/storage/EmulatorEndpoint.scala`: defines the JVM property `scholarchain-storage.emulator-endpoint` (`Property`). `resolve(integrationOn, value)` returns no override when integration is off; with it on, a value is validated by the guard (https, loopback host only), and an invalid value is an error.
- `modules/storage/src/main/scala/scholarchain/storage/AwsClients.scala`: `IntegrationProperty` is `scholarchain-storage.integration`. Overloads `s3(region, emulator)`, `dynamoDb(region, emulator)` and `s3Vectors(region, emulator)` take an `Option[java.net.URI]`. The `neptunedata(config)` factory has no emulator overload. Per the file header, S3 then uses path-style addressing and host-prefix injection is disabled on the S3, DynamoDB and S3 Vectors clients (the author read the header, not the full method bodies for each detail).
- `modules/storage/src/test/scala/scholarchain/storage/AwsIntegrationSpec.scala`: with both properties set, the Neptune test cancels (line 118 tests `integrationEnabled && emulatorEndpoint.isDefined`). Tests: `EmulatorEndpointSpec.scala` in the same test directory.
- The integration flag is the existing `-Dscholarchain-storage.integration=true`. Operator text is in [storage.md](storage.md) section 11.3.

## 8. Cleaning up

None of this costs money (everything is local). Commands to run in your own terminal:

```bash
docker stop aws-emulator-sc
docker rm aws-emulator-sc
docker rmi aws-emulator
```

- The emulator keeps state in memory, so the `emu-*` and `sc-probe-*` resources vanish when the container is removed (and, per the probe's own header, a container restart clears them). This was not tested.
- The state directory `$HOME/.aws/emulator/9297` is the human's to delete or keep. No agent touches it.
- The image can be removed with `docker rmi`. The Dockerfile is in a session scratchpad and may be gone; the build is repeatable from section 3.
- Not replayed: these cleanup commands were not run by the author.

## 9. Suggested outline for the written explanation and a short video

Written explanation, in this order:

1. What the emulator is and why it was used (section 1): optional bonus, local, in memory, not AWS.
2. How it was set up (sections 3 and 4): image build, loopback-only port, and the honest notes (signature unverified, start command done by the human after a hook blocked the agent's attempt).
3. What was probed (section 5), with the table of OK and "already exists" results.
4. What was changed in the code (section 7): one endpoint property, loopback and https only, off unless the integration flag is on.
5. The test result (section 6): 3 passed, 1 canceled by design, `EXIT=0`.
6. Limits (section 10).

Short video, suggested:

- Show: `docker ps` with `aws-emulator-sc` and the `127.0.0.1:9297` binding; the health endpoint answering `ok`; the probe output (it has no credentials); the runner's final summary lines; the Scala `EmulatorEndpoint.scala` guard; the cleanup.
- Keep out of frame: your AWS account number; your username and home path (the `Picked up JAVA_TOOL_OPTIONS` log line and the terminal prompt show it); any key, token or password, the contents of the four state files, and `.env` files; the `~/.aws` directory contents; the real AWS console or profile.

## 10. Limits and what was not tested

- Fidelity to real AWS for any service: not tested. Passing against the emulator says nothing about real S3, DynamoDB or S3 Vectors.
- Neptune: the openCypher test canceled, so nothing was exercised. EMR and ECS: only list calls were probed. No load, concurrency, failure, persistence-across-restart or performance test.
- Only `AwsIntegrationSpec` ran. No REST service route was run against the emulator.
- Review gaps: the layout fix to the runner script had no second code-reviewer pass. The ordered second reviewer pass (log entry 19) has no recorded verdict. The scripts were edited by agents that did not own them (they sit under `target/`, which is unowned), and a reviewer was asked to read them in full.
- Unverified: the RPM signature; the exact build and run commands the human typed; that the warm-up covers every dependency for the offline run (it did in the one run); the date conflict noted in [aws-emulator-scripts.md](aws-emulator-scripts.md).
- The run had no recorded commit; the storage code was committed in `f963eef`. That the run used that code is Assumed.

## 11. Where the scripts live

Both scripts are under `target/phase15-logs/`, which is git-ignored, so they are not in version control. [aws-emulator-scripts.md](aws-emulator-scripts.md) holds snapshots with their sha256. Moving them to a tracked location is a follow-up and was not done here. Owners: storage-engineer for a copy near the storage tests, or infra-engineer for anything under `scripts/**` (only infra-engineer may write there, and a new script would need registering under the rules in `docs/agents.md` section 8). That routing goes through the orchestrator.
