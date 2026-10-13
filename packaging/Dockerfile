# ScholarChain services image, local build only (owner: build-engineer).
#
# Built by `sbt dockerLocal`, which stages target/docker-context/scholarchain-services.jar
# (the services assembly) and runs a local `docker build` tagged scholarchain-services:local.
# No push, no registry login, no cloud endpoint, no secrets, no credential ENV.
#
# Base image: mirrors container.base.image and container.base.image.digest in
# project/dependency-ledger.properties (tag AND digest). `sbt verifyLedger` checks this line.
FROM amazoncorretto:17.0.20-al2023-headless@sha256:4f71e8d1f2b346cb1c319b3e08b10321baecd04fd6e29d176be96a8c9510558c

WORKDIR /app
COPY scholarchain-services.jar /app/scholarchain-services.jar

# Non-root: a fixed numeric UID and GID, so no user-management package is installed in the image.
USER 10001:10001

# Percentage-based memory: the heap follows the container memory limit.
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75.0", "-XX:InitialRAMPercentage=50.0", "-XX:+ExitOnOutOfMemoryError", "-jar", "/app/scholarchain-services.jar"]
