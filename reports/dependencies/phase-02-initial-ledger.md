# Phase 2 initial dependency ledger (S21 seed)

- Owner: dependency-updater
- Date: 2026-10-13
- Work order: `docs/agent-runs/phase-02/prompt.md`, routing item 1. S21 ledger change request from the orchestrator, approved by the human architect on 2026-10-13.
- Ledger: `project/dependency-ledger.properties` (new file, 15 keys)
- Status of gates: `sbt check` NOT RUN (no `build.sbt` exists yet; it is the next gate, after build-engineer S01). Vulnerability review INCOMPLETE (no scanner named in the work order, none installed).
- Superseded in part by **Revision 2 (2026-10-13)** at the end of this file: split runtimes, Spark 4.1.1, Scala 3.3.7, new and removed keys, `sbt check` passed. Sections 1 to 7 below are the original seed record and are kept unchanged as history.

## 1. Ledger entries

This is a seed, so every entry's old version is "none". All values are exact. No ranges, `+`, latest, SNAPSHOT, RC, milestone, or alpha values.

| Key | Version | Coordinates | Scope | Mirrored by build-engineer into |
|---|---|---|---|---|
| `sbt.version` | 1.13.0 | `org.scala-sbt:sbt` | build tool | `project/build.properties` |
| `scala3.version` | 3.3.8 | `org.scala-lang:scala3-library_3` | all modules | |
| `java.release` | 17 | (bytecode target) | all modules | |
| `plugin.sbt-scalafmt.version` | 2.6.2 | `org.scalameta:sbt-scalafmt` (sbt 1.x, `_2.12_1.0`) | sbt plugin | |
| `plugin.sbt-assembly.version` | 2.5.0 | `com.eed3si9n:sbt-assembly` (sbt 1.x, `_2.12_1.0`) | sbt plugin | |
| `scalafmt.version` | 3.11.5 | `org.scalameta:scalafmt-core` | formatter | `.scalafmt.conf` |
| `upickle.version` | 4.4.3 | `com.lihaoyi:upickle_3` | Compile | |
| `scalatest.version` | 3.2.20 | `org.scalatest:scalatest_3` | Test | |
| `slf4j.version` | 2.0.17 | `org.slf4j:slf4j-api` | Compile | |
| `logback.version` | 1.5.38 | `ch.qos.logback:logback-classic` | Runtime | |
| `spark.version` | 3.5.6 | `org.apache.spark:spark-*_2.13`, via `CrossVersion.for3Use2_13` | Provided | |
| `hadoop.version` | 3.4.2 | `org.apache.hadoop:hadoop-client-api`, `hadoop-client-runtime` | Provided | |
| `emr.release.label` | emr-7.13.0 | informational, not a dependency | none | |
| `container.base.image` | `amazoncorretto:17.0.20-al2023-headless` | Docker Hub official image | services container | `packaging/Dockerfile` |
| `container.base.image.digest` | `sha256:4f71e8d1f2b346cb1c319b3e08b10321baecd04fd6e29d176be96a8c9510558c` | multi-arch index digest of the tag above | optional digest pin | `packaging/Dockerfile` (optional) |

## 2. Selection rationale

- sbt 1.13.0: highest stable `1.x.y` in `org/scala-sbt/sbt/maven-metadata.xml` (sorted: `1.12.13 1.12.14 1.12.15 1.13.0`). The overall `<release>` is `2.1.0-RC1`, which is excluded (sbt 2 line and an RC).
- Scala 3.3.8: highest stable `3.3.x` (sorted: `3.3.5 3.3.6 3.3.7 3.3.8`). `3.3.9-RC1` and `3.3.9-RC2` exist and are excluded. The overall `<release>` is `3.10.0`, a non-LTS line, excluded by the work order.
- sbt-scalafmt 2.6.2 and sbt-assembly 2.5.0: latest in their `_2.12_1.0` (sbt 1.x) metadata. POM `sbtVersion` is `1.0` for both. sbt-scalafmt 2.6.2 is compiled against `sbt 1.12.9`; sbt-assembly 2.5.0 against `sbt 1.5.8`.
- scalafmt-core 3.11.5: latest release in `scalafmt-core_2.13` metadata. sbt-scalafmt 2.6.2 depends on `scalafmt-dynamic-core 3.11.4`, which downloads the core version named in `.scalafmt.conf`, so 3.11.5 there is supported by design.
- upickle 4.4.3: latest stable in `upickle_3` metadata. Its POM depends on `scala3-library_3 3.3.7`, so it is built on the 3.3 LTS line and is compatible with 3.3.8.
- scalatest 3.2.20: highest stable `3.2.x`. `3.3.0-alpha.1`, `3.3.0-alpha.2`, and `3.3.0-SNAP4` (the metadata `<release>`) are excluded as pre-releases. Its POM depends on `scala3-library_3 3.1.3`, compatible with 3.3.8.
- logback-classic 1.5.38 with slf4j-api 2.0.17: the logback-parent 1.5.38 POM declares `<slf4j.version>2.0.17</slf4j.version>`, so the pair is the exact combination logback was built and tested with. The newer 1.6.x line (latest 1.6.5, declares slf4j 2.0.19) was not chosen because I could not read its release notes from the allowed sources. The 1.5 line is still maintained (1.5.38 published 2026-07-09). Both lines declare `<jdk.version>11</jdk.version>`, so both run on Java 17. `slf4j-api 2.1.0-alpha*` is excluded.
- Spark 3.5.6 and Hadoop 3.4.2: fixed by the work order to match EMR 7.13.0. These are NOT the latest patches. Spark `3.5.7`, `3.5.8`, `3.5.9` and Hadoop `3.4.3` exist on Maven Central and are deliberately not used (law 5: they must match the runtime).
- Container base image: `17.0.20-al2023-headless` is the newest exact 17.x al2023 headless tag on Docker Hub. The floating tag `17-al2023-headless` currently points to the same digest; the floating tag is not used.

## 3. Observed evidence

All commands ran on 2026-10-13 against `https://repo1.maven.org/maven2` and `https://hub.docker.com/v2`. Output is quoted as observed.

### 3.1 maven-metadata.xml fetches (all HTTP 200)

```text
== org/scala-sbt/sbt HTTP 200
== org/scala-lang/scala3-library_3 HTTP 200
== org/scalameta/sbt-scalafmt_2.12_1.0 HTTP 200
== com/eed3si9n/sbt-assembly_2.12_1.0 HTTP 200
== org/scalameta/scalafmt-core_2.13 HTTP 200
== com/lihaoyi/upickle_3 HTTP 200
== org/scalatest/scalatest_3 HTTP 200
== org/slf4j/slf4j-api HTTP 200
== ch/qos/logback/logback-classic HTTP 200
== org/apache/spark/spark-sql_2.13 HTTP 200
== org/apache/hadoop/hadoop-client-api HTTP 200
== org/apache/hadoop/hadoop-client-runtime HTTP 200
```

Version lists extracted from that metadata:

```text
sbt 1.x stable sorted: 1.12.13 1.12.14 1.12.15 1.13.0
scala3 3.3.x stable sorted: 3.3.5 3.3.6 3.3.7 3.3.8
sbt-scalafmt: 2.5.3 2.5.4 2.5.5 2.5.6 2.6.0 2.6.1 2.6.2
sbt-assembly: 2.2.0 2.3.0 2.3.1 2.4.0 2.4.1 2.4.2 2.5.0
scalafmt-core: 3.10.7 3.11.0 3.11.1 3.11.2 3.11.3 3.11.4 3.11.5
upickle_3: 4.3.0 4.3.1 4.3.2 4.4.0 4.4.1 4.4.2-RC 4.4.2-RC2 4.4.2 4.4.3
scalatest_3 stable: 3.2.18 3.2.19 3.2.20
slf4j 2.0 stable: 2.0.18 2.0.19 2.0.20
logback 1.5 stable sorted: 1.5.36 1.5.37 1.5.38
logback 1.6: 1.6.0 1.6.1 1.6.2 1.6.3 1.6.4 1.6.5
spark-sql_2.13 3.5.x: 3.5.0 3.5.1 3.5.2 3.5.3 3.5.4 3.5.5 3.5.6 3.5.7 3.5.8 3.5.9
hadoop-client-api 3.4.x: 3.4.0 3.4.1 3.4.2 3.4.3
hadoop-client-runtime 3.4.x: 3.4.0 3.4.1 3.4.2 3.4.3
```

### 3.2 Exact artifact checks (HTTP HEAD)

```text
org/scala-sbt/sbt/1.13.0/sbt-1.13.0.pom                                                    200
org/scala-sbt/sbt-launch/1.13.0/sbt-launch-1.13.0.jar                                      200
org/scala-lang/scala3-library_3/3.3.8/scala3-library_3-3.3.8.pom                           200
org/scala-lang/scala3-compiler_3/3.3.8/scala3-compiler_3-3.3.8.pom                         200
org/scalameta/scalafmt-core_2.13/3.11.5/scalafmt-core_2.13-3.11.5.pom                      200
com/lihaoyi/upickle_3/4.4.3/upickle_3-4.4.3.pom                                            200
org/scalatest/scalatest_3/3.2.20/scalatest_3-3.2.20.pom                                    200
org/slf4j/slf4j-api/2.0.17/slf4j-api-2.0.17.pom                                            200
ch/qos/logback/logback-classic/1.5.38/logback-classic-1.5.38.pom                           200
org/apache/spark/spark-sql_2.13/3.5.6/spark-sql_2.13-3.5.6.pom                             200
org/apache/spark/spark-core_2.13/3.5.6/spark-core_2.13-3.5.6.pom                           200
org/apache/hadoop/hadoop-client-api/3.4.2/hadoop-client-api-3.4.2.pom                      200
org/apache/hadoop/hadoop-client-runtime/3.4.2/hadoop-client-runtime-3.4.2.pom              200
org/scalameta/sbt-scalafmt_2.12_1.0/2.6.2/sbt-scalafmt_2.12_1.0-2.6.2.pom                  200
com/eed3si9n/sbt-assembly_2.12_1.0/2.5.0/sbt-assembly_2.12_1.0-2.5.0.pom                   200
org/scalameta/sbt-scalafmt_2.12_1.0/2.6.2/sbt-scalafmt_2.12_1.0-2.6.2.jar                  200
com/eed3si9n/sbt-assembly_2.12_1.0/2.5.0/sbt-assembly_2.12_1.0-2.5.0.jar                   200
```

Note: a first HEAD check of the sbt plugins used the wrong file name (`sbt-scalafmt-2.6.2.pom`, `sbt-assembly-2.5.0.pom`) and returned 404. sbt plugin files carry the `_2.12_1.0` suffix in the file name. The corrected paths above returned 200.

### 3.3 POM details used for compatibility

```text
--- upickle deps scala3:
            <artifactId>scala3-library_3</artifactId>
            <version>3.3.7</version>
--- scalatest scala3:
            <artifactId>scala3-library_3</artifactId>
            <version>3.1.3</version>
--- logback 1.6.5 slf4j / jdk:
    <jdk.version>11</jdk.version>
    <slf4j.version>2.0.19</slf4j.version>
--- logback 1.5.38 slf4j / jdk:
    <jdk.version>11</jdk.version>
    <slf4j.version>2.0.17</slf4j.version>
--- spark 3.5.6 key props:
        <scala.version>2.12.18</scala.version>
        <scala.binary.version>2.13</scala.binary.version>
        <scala.version>2.13.8</scala.version>
    <scala.binary.version>2.13</scala.binary.version>
    <java.version>1.8</java.version>
    <hadoop.version>3.3.4</hadoop.version>
    <slf4j.version>2.0.7</slf4j.version>
--- sbt-scalafmt 2.6.2:
        <scalaVersion>2.12</scalaVersion>
        <sbtVersion>1.0</sbtVersion>
            <artifactId>sbt</artifactId>
            <version>1.12.9</version>
            <artifactId>scalafmt-dynamic-core_2.12</artifactId>
            <version>3.11.4</version>
--- sbt-assembly 2.5.0:
        <scalaVersion>2.12</scalaVersion>
        <sbtVersion>1.0</sbtVersion>
            <artifactId>sbt</artifactId>
            <version>1.5.8</version>
            <artifactId>sbt2-compat_2.12_1.0</artifactId>
            <version>0.1.0</version>
```

### 3.4 Publish dates (Maven Central Last-Modified)

```text
org/scala-sbt/sbt/1.13.0/sbt-1.13.0.pom                       Thu, 20 Aug 2026 22:56:49 GMT
org/scala-sbt/sbt/1.12.15/sbt-1.12.15.pom                     Fri, 07 Aug 2026 01:37:54 GMT
org/scala-lang/scala3-library_3/3.3.8/...pom                  Wed, 10 Jun 2026 14:07:59 GMT
org/scalameta/scalafmt-core_2.13/3.11.5/...pom                Mon, 27 Jul 2026 12:58:42 GMT
com/lihaoyi/upickle_3/4.4.3/...pom                            Sat, 14 Feb 2026 05:16:48 GMT
org/scalatest/scalatest_3/3.2.20/...pom                       Wed, 25 Mar 2026 13:53:45 GMT
ch/qos/logback/logback-classic/1.5.38/...pom                  Thu, 09 Jul 2026 08:55:33 GMT
org/slf4j/slf4j-api/2.0.17/...pom                             Tue, 25 Feb 2025 16:43:14 GMT
org/scalameta/sbt-scalafmt_2.12_1.0/2.6.2/...pom              Fri, 17 Jul 2026 20:52:38 GMT
com/eed3si9n/sbt-assembly_2.12_1.0/2.5.0/...pom               Thu, 27 Aug 2026 01:38:27 GMT
```

### 3.5 Docker Hub (`library/amazoncorretto`)

Tag list filtered by `al2023-headless` and prefix `17` (newest four shown):

```text
17.0.20-al2023-headless 2026-10-05T20:49:58.55615Z sha256:4f71e8d1f2b346cb1c319b3e08b10321baecd04fd6e29d176be96a8c9510558c
17-al2023-headless 2026-10-05T20:49:25.614753Z sha256:4f71e8d1f2b346cb1c319b3e08b10321baecd04fd6e29d176be96a8c9510558c
17.0.19-al2023-headless 2026-07-18T02:49:50.691601Z sha256:b49ecffea7ad2b8bd7c98ad5ea4227ac7d677134015146afaced5233b91b5047
17.0.18-al2023-headless 2026-04-15T23:50:19.553412Z sha256:19a08bdd9c4d30abfa83cc79a1ced8fcd988d1b890b20904948f293047aa5878
```

Tag detail for the chosen tag:

```text
17.0.20-al2023-headless active sha256:4f71e8d1f2b346cb1c319b3e08b10321baecd04fd6e29d176be96a8c9510558c
  amd64 linux sha256:c83ec24cce2bcfea77fb4f900c4332b22f3934c9d114e3a9e39b09d5202aca0c
  arm64 linux sha256:da70d138fd215d7b192eb257134772f3ce79bc92365783dbf0e4eaa5da81d1d2
  unknown unknown sha256:3a130d1d45de31ec9a2c2ef9cf46fb2ec482cf8e199af935f889f7b9d558e70a
  unknown unknown sha256:ba1cab689c196aedb8a729babca39f300f084c5fcc30891bd0b12aac5ba84f58
```

The two `unknown` entries are most likely attestation manifests (assumption, not verified).

### 3.6 Ledger load check

The ledger was loaded with `java.util.Properties` in jshell (`openjdk version "17.0.20.1" 2026-08-18`):

```text
container.base.image=amazoncorretto:17.0.20-al2023-headless
container.base.image.digest=sha256:4f71e8d1f2b346cb1c319b3e08b10321baecd04fd6e29d176be96a8c9510558c
emr.release.label=emr-7.13.0
hadoop.version=3.4.2
java.release=17
logback.version=1.5.38
plugin.sbt-assembly.version=2.5.0
plugin.sbt-scalafmt.version=2.6.2
sbt.version=1.13.0
scala3.version=3.3.8
scalafmt.version=3.11.5
scalatest.version=3.2.20
slf4j.version=2.0.17
spark.version=3.5.6
upickle.version=4.4.3
count=15
--- forbidden-form scan (values only):
no forbidden forms found
```

## 4. Not verified

- EMR 7.13.0 component versions (Spark 3.5.6-amzn-2, Hadoop 3.4.2-amzn-0) are taken from the work order. I could not check them against AWS release documentation because the guard hook blocks the AWS documentation host. Under law 5 the ledger matches the work order. Confirming that the work order matches the real EMR release is a human check.
- Release notes: the work order allows Maven Central and Docker Hub only, so I read no upstream release notes (GitHub releases, project sites). Version choices rest on metadata, POM contents, and publish dates. Release notes have not been reviewed for any entry.
- Corretto patch: the tag name says 17.0.20. The local JDK reports `17.0.20.1`. I did not check which exact Corretto build the image contains.

## 5. Compatibility risks

1. Scala 3 consuming Spark 2.13 artifacts. `CrossVersion.for3Use2_13` places `scala-library 2.13.x` (Spark 3.5.6 declares 2.13.8) on the classpath next to `scala3-library_3`. This is supported, but:
   - Spark's typed Dataset encoders (`Encoders.product`, `spark.implicits._`) rely on Scala 2 `TypeTag` reflection, which Scala 3 does not provide. Use the DataFrame or Row API, Java bean encoders, or explicit encoders. The work order already says to prefer Java or DataFrame APIs.
   - Do not mix `_3` and `_2.13` builds of the same library on one classpath. sbt reports a conflicting cross-version suffix error. Candidates here are Spark's transitive Scala 2.13 libraries, such as `scala-parser-combinators`, `scala-xml`, and `json4s`, against any `_3` equivalents.
   - The Scala 2.13 library version on the EMR runtime classpath is fixed by EMR's Spark build, not by this ledger.
2. Hadoop and Spark on JDK 17. Spark 3.5 supports Java 17 but needs `--add-opens` and `--add-exports` JVM flags for local mode. EMR 7.x sets these on the cluster. Spark's POM targets `java.version 1.8`, which loads on 17. The ledger's `java.release=17` means job JARs need a Java 17 runtime, which EMR 7.x provides (per work order).
3. Hadoop version skew inside Spark. The Spark 3.5.6 POM declares `hadoop.version 3.3.4`, so `spark-sql` brings Hadoop 3.3.4 client artifacts while the ledger pins Hadoop 3.4.2. Both are Provided, and EMR supplies 3.4.2 at runtime. Even so, build-engineer should make sure the Provided Hadoop resolves to 3.4.2 in each module, through explicit dependencies or eviction, and should not shade Hadoop into job assemblies.
4. ScalaTest with Spark later. Local-mode Spark tests in sbt need forked test JVMs (`Test / fork := true`) with the JDK 17 `--add-opens` flags. Provided Spark and Hadoop jars must be on the Test classpath, which they are by default for Provided. Spark brings `log4j-slf4j2-impl` and log4j2, which can compete with the logback Runtime backend for SLF4J binding in tests. Expect a "multiple providers" warning, or exclude one in Test. This is not in scope for Phase 2.
5. Logging backends at runtime. On EMR, Spark and Hadoop provide log4j2 bindings. A logback-classic dependency inside a job assembly would conflict. Recommendation: exclude logback-classic from the Hadoop and Spark job assemblies, and use it only in services.
6. sbt 1.13.0 is a new minor release (published 2026-08-20). The two plugins were compiled against sbt 1.12.9 and 1.5.8. The sbt 1.x binary-compatibility promise covers this, but it is not proven until build-engineer's `sbt Test/compile` runs. If it fails, 1.12.15 is the fallback, which is a minor-version change and needs approval.
7. The installed launcher is sbt 2.0.10, and it boots this 1.x project through `project/build.properties`. This is per the work order, not verified here.
8. scalafmt version mirroring: `.scalafmt.conf` `version` must equal `scalafmt.version`. sbt-scalafmt downloads that exact core version at first use, which needs network access to Maven Central.

## 6. Vulnerability review

INCOMPLETE. The work order names no approved scanner, and none was found locally:

```text
command -v trivy osv-scanner grype dependency-check snyk  ->  (no output)
scanner lookup exit: 1
```

No CVE results were produced, and none are claimed. The approved scanner must be named in a later work order, and the review repeated for every entry, including the container image.

The following comes from my own knowledge, NOT a scan, and is unverified. Treat it as a pointer for the real review. Logback 1.5.x had published advisories fixed in releases earlier than 1.5.38. Spark 3.5.6 and Hadoop 3.4.2 are pinned to the runtime and cannot be patched independently of the EMR release.

## 7. Major upgrades awaiting approval

None proposed. Newer lines observed but not adopted: sbt 2.x, Scala 3.10.x (non-LTS), logback 1.6.x, Spark 4.x, Hadoop 3.5.x. Adopting any of them needs human architect approval. Spark and Hadoop also need an EMR release change.

---

## Revision 2 (2026-10-13): split runtimes, Spark 4.x (S21, invocation 02)

- Owner: dependency-updater
- Work order: orchestrator ledger change request, stage S21, invocation 02. It implements `docs/agent-runs/phase-02/repairs.md` Repair 1 (code-reviewer F1) and code-reviewer F7. The human architect approved it in session on 2026-10-13, including the major upgrade to Spark 4.x.
- Human decisions applied: Spark jobs target the AWS runtime for Apache Spark `emr-spark-8.1.0` (Spark 4.1.1-amzn-0, Scala 2.13.17, Java 17 default). MapReduce jobs stay on `emr-7.13.0` (Hadoop 3.4.2). The runtimes are split.
- Status of gates: `sbt check` PASSED on the changed tree (exit 0, R2.5). Vulnerability review: NOT RUN. The human architect accepted the scanner gap for Phase 2 (repairs.md, BLOCKED-ON 1), so it is not blocking. No CVE result is claimed.

### R2.1 Key changes (old → new)

| Key | Old | New | Reason |
|---|---|---|---|
| `spark.version` | 3.5.6 | 4.1.1 | F1: EMR 7.x Spark is a Scala 2.12 build, so `spark-sql_2.13` cannot run there. The human chose emr-spark-8.1.0 (Spark 4.1.1-amzn-0). This is a major upgrade, approved by the human. |
| `scala3.version` | 3.3.8 | 3.3.7 | Scala 2.13 runtime alignment (R2.3). 3.3.8 pulls in scala-library 2.13.18, which is newer than the runtime's 2.13.17. 3.3.7 pulls in 2.13.16. This is a patch-level change within the 3.3 LTS line. |
| `emr.release.label` | emr-7.13.0 | removed | Replaced by the two runtime labels below. No build file reads it: grep of build.sbt, project/*.sbt, packaging/ and .scalafmt.conf for `emr.` returned exit 1. |
| `emr.mapreduce.release.label` | (none) | emr-7.13.0 | New, informational. Runtime for the hadoop module. |
| `emr.spark.release.label` | (none) | emr-spark-8.1.0 | New, informational. Runtime for the sparkAnalytics module. |
| `scala213.runtime.version` | (none) | 2.13.17 | New, informational. The scala-library that the Spark runtime supplies, and the upper bound for build-time resolution in sparkAnalytics. |

Unchanged: `sbt.version` 1.13.0, `java.release` 17, `plugin.sbt-scalafmt.version` 2.6.2, `plugin.sbt-assembly.version` 2.5.0, `scalafmt.version` 3.11.5, `upickle.version` 4.4.3, `scalatest.version` 3.2.20, `slf4j.version` 2.0.17, `logback.version` 1.5.38, `hadoop.version` 3.4.2, `container.base.image`, `container.base.image.digest`. Key count: 15 → 17.

Comment-only changes (F7): the header now says that `packaging/Dockerfile` mirrors the FROM line as `<container.base.image>@<container.base.image.digest>` and that verifyLedger enforces both. The digest comment no longer says "optional pinning". It now says the digest is required and enforced. The header also records the split runtimes.

### R2.2 Spark 4.1.1 evidence (Maven Central, observed)

```text
spark-sql_2.13 metadata HTTP 200
4.0.0 4.0.0-preview1 4.0.0-preview2 4.0.1 4.0.2 4.0.3 4.0.4 4.1.0 4.1.0-preview1 4.1.0-preview2 4.1.0-preview3 4.1.0-preview4 4.1.1 4.1.2 4.1.3 4.2.0 4.2.0-preview1 4.2.0-preview2 4.2.0-preview3 4.2.0-preview4 4.2.0-preview5
    <latest>4.2.0-preview5</latest>
    <release>4.2.0-preview5</release>
org/apache/spark/spark-sql_2.13/4.1.1/spark-sql_2.13-4.1.1.pom                   200 Fri, 02 Jan 2026 14:39:52 GMT
org/apache/spark/spark-sql_2.13/4.1.1/spark-sql_2.13-4.1.1.jar                   200 Fri, 02 Jan 2026 14:39:55 GMT
org/apache/spark/spark-core_2.13/4.1.1/spark-core_2.13-4.1.1.pom                 200 Fri, 02 Jan 2026 14:40:59 GMT
org/apache/spark/spark-parent_2.13/4.1.1/spark-parent_2.13-4.1.1.pom             200 Fri, 02 Jan 2026 14:41:04 GMT
```

spark-parent_2.13 4.1.1 POM properties. Each key occurs exactly once in the POM, so no profile overrides it:

```text
3273:    <log4j.version>2.24.3</log4j.version>
3297:    <java.version>17</java.version>
3325:    <scala.binary.version>2.13</scala.binary.version>
3344:    <slf4j.version>2.0.17</slf4j.version>
3355:    <java.minimum.version>17.0.11</java.minimum.version>
3392:    <hadoop.version>3.4.2</hadoop.version>
3407:    <scala.version>2.13.17</scala.version>
```

spark-core_2.13 4.1.1 POM (direct dependencies):

```text
<dependency> <groupId>org.apache.hadoop</groupId> <artifactId>hadoop-client-api</artifactId> <version>3.4.2</version> <scope>compile</scope> </dependency>
<artifactId>scala-library</artifactId> <version>2.13.17</version> <scope>compile</scope>
```

For comparison, spark-parent 4.1.2 and 4.1.3 declare the same slf4j 2.0.17, hadoop 3.4.2, and scala 2.13.17. Spark 4.1.2, 4.1.3, and 4.2.0 exist upstream but are not used, because law 5 requires the ledger to match the runtime (4.1.1-amzn-0). The `-preview` builds are excluded as pre-releases.

### R2.3 Scala 2.13 runtime alignment

scala-library dependency of each scala3-library_3 3.3.x POM (observed):

```text
3.3.4: scala-library 2.13.14
3.3.5: scala-library 2.13.15
3.3.6: scala-library 2.13.16
3.3.7: scala-library 2.13.16
3.3.8: scala-library 2.13.18
```

```text
org/scala-lang/scala3-library_3/3.3.7/scala3-library_3-3.3.7.pom         200 Thu, 09 Oct 2025 08:32:19 GMT
org/scala-lang/scala3-compiler_3/3.3.7/scala3-compiler_3-3.3.7.pom       200 Thu, 09 Oct 2025 08:32:19 GMT
org/scala-lang/scala-library/2.13.17/scala-library-2.13.17.pom           200 Tue, 30 Sep 2025 07:19:40 GMT
```

Options considered:

- (a) Keep 3.3.8. scala3-library 3.3.8 and our code would compile against scala-library 2.13.18 and run on the runtime's 2.13.17. The 2.13 library is not forward binary compatible, so a member added in 2.13.18 could fail at runtime with `NoSuchMethodError`. Rejected.
- (b) Use 3.3.7, the highest stable 3.3.x whose scala-library (2.13.16) is at most 2.13.17. **Chosen.** In sparkAnalytics, the build resolves scala-library to max(2.13.16 from Scala 3, 2.13.17 from Spark) = 2.13.17, which equals the runtime exactly (observed in R2.5). Nothing on the classpath was compiled against a newer 2.13 library. upickle 4.4.3 is itself built on scala3-library 3.3.7, so it now matches exactly. One `scala3.version` still serves every module.
- (c) Keep 3.3.8 and force scala-library 2.13.17 through a ledger key. This still runs scala3-library 3.3.8 bytecode, compiled against 2.13.18, on a 2.13.17 library, so it hides the risk instead of removing it. Rejected as the main fix. `scala213.runtime.version=2.13.17` is still recorded as an informational upper bound, so build-engineer can add an optional guard (R2.7).

Cost of (b): Scala 3.3.8's fixes are given up until a 3.3.x patch on scala-library ≤ 2.13.17 appears, or until the Spark runtime moves to 2.13.18 or later. I did not read the 3.3.8 release notes (Maven Central only), so I cannot list what is lost.

### R2.4 Hadoop: one key or two

- spark-core_2.13 4.1.1 depends on `hadoop-client-api` 3.4.2 directly, and spark-parent 4.1.1 declares `hadoop.version` 3.4.2. EMR 7.13.0 (MapReduce) ships Hadoop 3.4.2 according to the work order. The two values are the same, so **one `hadoop.version=3.4.2` serves both modules**. No `spark.hadoop.version` key is needed. Adding one would only create a second value that can drift.
- UNVERIFIED: the Hadoop version inside emr-spark-8.1.0. I did not find it, and I could not read AWS documentation (Maven Central only, plus the guard hook). No EMR value is invented here.
- Recommendation: the Provided Spark-side Hadoop should use 3.4.2, the version Spark 4.1.1 is built and tested with. That is already the ledger value. If the human later confirms that emr-spark-8.1.0 ships a different Hadoop, split the key then (`spark.hadoop.version`), and build-engineer wires it into sparkAnalytics only.
- Observed: both modules resolve `hadoop-client-api-3.4.2` and `hadoop-client-runtime-3.4.2` (R2.5).

### R2.5 `sbt check` on the changed tree (observed)

Command: `sbt -batch check`, run in the repository root. Exit code: **0**.

```text
[info] welcome to sbt 1.13.0 (Homebrew Java 17.0.20.1)
[info] scalafmt: Checking 2 Scala sources (/Users/roserobot456/scholar_chain)...
[success] Total time: 1 s, completed Oct 13, 2026, 4:20:02 PM
[info] verifyLedger: project/build.properties sbt.version = 1.13.0
[info] verifyLedger: running sbt version = 1.13.0
[info] verifyLedger: .scalafmt.conf version = 3.11.5
[info] verifyLedger: packaging/Dockerfile FROM (found 1 FROM line(s)) = amazoncorretto:17.0.20-al2023-headless@sha256:4f71e8d1f2b346cb1c319b3e08b10321baecd04fd6e29d176be96a8c9510558c
[success] Total time: 0 s, completed Oct 13, 2026, 4:20:02 PM
[success] Total time: 13 s, completed Oct 13, 2026, 4:20:15 PM
[success] Total time: 1 s, completed Oct 13, 2026, 4:20:16 PM
[success] Total time: 0 s, completed Oct 13, 2026, 4:20:16 PM
[info] Passed: Total 0, Failed 0, Errors 0, Passed 0
[info] No tests to run for core / Test / testQuick
...(the same two lines for hadoop, entityResolution, sparkAnalytics, storage, rag, services, crossModuleTests)
[info] markTestRun: wrote /Users/roserobot456/scholar_chain/.claude/.last-test-run
[success] Total time: 0 s, completed Oct 13, 2026, 4:20:16 PM
sbt check exit: 0
```

Test marker content, as written by the sbt `markTestRun` task:

```text
utc=2026-10-13T21:20:16Z
sbt.version=1.13.0
scala.version=3.3.7
java.version=17.0.20.1
projects=core,hadoop,entityResolution,sparkAnalytics,storage,rag,services,crossModuleTests
```

There are 0 tests in every project, so this run proves that dependency resolution and compilation work. It does not prove runtime behavior.

Resolved classpaths: `sbt -batch "export sparkAnalytics/Compile/dependencyClasspath" "export hadoop/Compile/dependencyClasspath" "export services/Runtime/fullClasspath"`, exit 0. Selected jars:

```text
sparkAnalytics Compile: hadoop-client-api-3.4.2 hadoop-client-runtime-3.4.2 log4j-slf4j2-impl-2.24.3 scala-library-2.13.17 scala-xml_2.13-2.4.0 scala3-library_3-3.3.7 slf4j-api-2.0.17 spark-core_2.13-4.1.1 spark-sql_2.13-4.1.1
hadoop Compile:         hadoop-client-api-3.4.2 hadoop-client-runtime-3.4.2 scala-library-2.13.16 scala3-library_3-3.3.7 slf4j-api-1.7.36
services Runtime:       logback-classic-1.5.38 scala-library-2.13.16 scala3-library_3-3.3.7 slf4j-api-2.0.17
```

### R2.6 slf4j and logback

spark-parent 4.1.1 declares `slf4j.version` 2.0.17. logback-parent 1.5.38 declares 2.0.17 (section 3.3). The ledger has 2.0.17. All three agree, so slf4j and logback are unchanged. Observed: services resolves `slf4j-api-2.0.17` with `logback-classic-1.5.38`. sparkAnalytics resolves `slf4j-api-2.0.17` with Spark's `log4j-slf4j2-impl-2.24.3`. Observation, not a ledger issue: the hadoop module resolves `slf4j-api-1.7.36` as a Provided transitive dependency of the Hadoop client. `slf4j.version` is not wired into hadoop, and EMR supplies logging at runtime.

### R2.7 Risks and follow-ups

1. Major upgrade, Spark 3.5 → 4.1. I read no release notes or migration guides (Maven Central only). Spark 4 requires Java 17+ (`java.minimum.version` 17.0.11) and Scala 2.13 only. ANSI SQL mode is on by default in Spark 4.0, which is my own knowledge, not verified. No Spark code exists yet, so nothing breaks today. spark-engineer must read the Spark 4.0 and 4.1 migration guides before S06.
2. emr-spark-8.1.0 component versions (Spark 4.1.1-amzn-0, Scala 2.13.17, Java 17) come from the orchestrator's verification in repairs.md. I did not check them myself. Its Hadoop version is UNVERIFIED.
3. Scala 3.3.7 is one patch behind the newest 3.3.x. When the Spark runtime moves to scala-library ≥ 2.13.18, a later S21 run can return to 3.3.8 or later.
4. For build-engineer (optional, not required for the gate): the comment at build.sbt:122, "Spark's POM declares an older Hadoop", is now stale. Spark 4.1.1 declares 3.4.2, so the overrides are harmless no-ops. build-engineer may also add a verifyLedger check that the scala-library resolved in sparkAnalytics is ≤ `scala213.runtime.version`.
5. Packaging and deployment must send the hadoop assembly to an EMR 7.13.0 cluster and the spark assembly to emr-spark-8.1.0. That belongs to infra-engineer and deploy-engineer, not the ledger.
6. Vulnerability review not run (scanner gap accepted for Phase 2). Spark 4.1.1 is pinned to the runtime and cannot be patched separately.
