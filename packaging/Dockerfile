# ScholarChain services image, local build only (owner: build-engineer).
#
# Built by `sbt dockerLocal`, which stages target/docker-context/scholarchain-services.jar
# (the services assembly) and runs a local `docker build` tagged scholarchain-services:local,
# with --build-arg SOURCE_REVISION=<revision> (see the LABEL below).
# No push, no registry login, no cloud endpoint, no secrets, no credential ENV.
#
# Base image: mirrors container.base.image and container.base.image.digest in
# project/dependency-ledger.properties (tag AND digest). `sbt verifyLedger` checks this line.
FROM amazoncorretto:17.0.20-al2023-headless@sha256:4f71e8d1f2b346cb1c319b3e08b10321baecd04fd6e29d176be96a8c9510558c

WORKDIR /app
COPY scholarchain-services.jar /app/scholarchain-services.jar
# Bounded export and non-secret config staged by `sbt dockerStageExport` (see build.sbt). Read-only
# for the non-root user. With no staged export both directories hold only an empty .keep file.
COPY export/ /app/export/
COPY config/ /app/config/
ENV SCHOLARCHAIN_CONFIG_FILE=/app/config/scholarchain.conf
EXPOSE 8080

# Non-root: a fixed numeric UID and GID. The account entry below gives that UID and GID a name,
# because Hadoop's UserGroupInformation login (used by the Parquet reader in modules/storage) looks
# up the process user's name, and the base image has no entry for 10001. The entry is appended to
# /etc/passwd and /etc/group as root by a plain shell `RUN`: no user-management package is
# installed. The account has no password (`x` with no shadow entry), the non-login shell
# /sbin/nologin (the shell the base image's own `nobody` entry uses), and no sudo. Its home is /app,
# which exists, is owned by root, and is not writable by 10001, so the home is never data storage.
# Hadoop's scratch default is hadoop.tmp.dir=/tmp/hadoop-${user.name}, under /tmp, not the home.
# Clash guard: before appending, the build fails if /etc/passwd already has a user named
# scholarchain or with UID 10001, or /etc/group a group named scholarchain or with GID 10001
# (possible after a base digest change), so a second entry is never added silently. The guard
# uses only shell built-ins (`read`, `[`), because the headless base image may lack grep and awk.
RUN while IFS=: read -r n _ u _ || [ -n "$n" ]; do \
      if [ "$n" = scholarchain ] || [ "$u" = 10001 ]; then \
        echo "Dockerfile: /etc/passwd already has user scholarchain or UID 10001; refusing a second entry." >&2; exit 1; \
      fi; \
    done < /etc/passwd \
 && while IFS=: read -r n _ g _ || [ -n "$n" ]; do \
      if [ "$n" = scholarchain ] || [ "$g" = 10001 ]; then \
        echo "Dockerfile: /etc/group already has group scholarchain or GID 10001; refusing a second entry." >&2; exit 1; \
      fi; \
    done < /etc/group \
 && printf '%s\n' 'scholarchain:x:10001:10001:ScholarChain services:/app:/sbin/nologin' >> /etc/passwd \
 && printf '%s\n' 'scholarchain:x:10001:' >> /etc/group
USER 10001:10001

# Source revision (OCI annotation). `sbt dockerLocal` passes the full 40-character commit SHA of
# HEAD when the git work tree is clean, `<sha>-dirty` when it has uncommitted or untracked changes,
# and `unknown` when git or the repository is unavailable. A plain `docker build` without the
# build argument also gets `unknown`. scripts/deploy.sh --skip-build accepts only a label equal
# to `git rev-parse HEAD`, so `unknown` and `<sha>-dirty` can never be deployed that way.
# Declared after FROM so it is a stage argument. An ARG is not persisted as an environment variable
# in the image, and the name avoids the SCHOLARCHAIN_ prefix the core configuration loader reserves.
ARG SOURCE_REVISION=unknown
LABEL org.opencontainers.image.revision="${SOURCE_REVISION}"

# Percentage-based memory: the heap follows the container memory limit.
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75.0", "-XX:InitialRAMPercentage=50.0", "-XX:+ExitOnOutOfMemoryError", "-jar", "/app/scholarchain-services.jar"]
