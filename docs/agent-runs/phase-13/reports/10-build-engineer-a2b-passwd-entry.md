# Report 10: build-engineer, step a2b (Dockerfile passwd and group entry for uid/gid 10001)

Source: subagent hand-back (handback 1 of 1), delivered 2026-11-13. First line of the brief: "Brief 10: build-engineer, step a2b (Phase 13): give the services image's runtime user an account entry". Timestamp: not recorded by the agent. Condensed by the orchestrator; agent-reported unless noted.

STATUS: COMPLETE (edit only). OWNER: build-engineer. No hook block reported. No sbt or Docker run. Only `packaging/Dockerfile` changed; `build.sbt` unchanged.

## Change (agent-reported)
Before `USER 10001:10001`, replacing the old "no user-management package" comment:
```
RUN printf '%s\n' 'scholarchain:x:10001:10001:ScholarChain services:/app:/sbin/nologin' >> /etc/passwd \
 && printf '%s\n' 'scholarchain:x:10001:' >> /etc/group
```
The comment now states what is true (shell `RUN` as root, no package, no password, `/sbin/nologin`, no sudo; why `/app` is the home; Hadoop scratch is `/tmp`). Unchanged: the single `FROM` line (line 10), `WORKDIR`, `COPY`, numeric `USER 10001:10001`, `ARG SOURCE_REVISION`, the revision `LABEL`, `ENTRYPOINT`. No ENV, ports, credentials, packages.

## Reading-only evidence (agent-reported)
The only production Hadoop `Configuration` is `StorageHadoopConfiguration.default` (`TableRowSources.scala:351-355`, sets only `parquet.hadoop.vectored.io.enabled=false`); nothing sets `user.home`, `hadoop.tmp.dir` or `HADOOP_USER_NAME`, nothing calls `UserGroupInformation` directly. `verifyLedger` reads lines matching `^\s*FROM\s+(\S+).*$` (`build.sbt:486-487`); the new lines are comments or the `RUN`, so exactly one `FROM` remains. `git diff --stat packaging/Dockerfile` also counts the earlier a2 label edit.

## Assumptions and risks
The cause is a hypothesis (JAAS Unix login needs a name for the uid; failure surfaces as `listStatus failed with IOException`), not observed in this image. `/app` is home (created by `WORKDIR`, root-owned, not writable by 10001); `/tmp` is the fallback if a write under the home appears. `/sbin/nologin` presumed present (inferred from the `nobody` entry), never executed (exec-form `ENTRYPOINT`). `/bin/sh` and `printf` assumed in the base image, confirmed when the image builds. If the cause is something else the same IOException returns and storage-engineer (loader owner) would need to expose the underlying exception text. Appending is not guarded against an existing 10001 entry (none in the pinned base image, observed by the orchestrator). The a2 and a2b Dockerfile edits are not checked by `sbt check` yet.

## Verification the agent asked the orchestrator to run
`./scripts/package.sh --allow-dirty` (expect OK exit 0); probes `docker run --rm --entrypoint id <image> -un` (expect `scholarchain`), `getent passwd 10001`, `getent group 10001`; `./scripts/smoke-test.sh --local` (expect `CHECK healthz PASS` if the hypothesis holds); end-of-phase `scripts/check.sh`.
