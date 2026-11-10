# Dependency evidence: Phase 7 storage layer (AWS SDK v2 and Parquet)

- Stage: S21 (dependency version maintenance), in service of S07 (storage adapters and loaders).
- Owner: dependency-updater. Work order: `docs/agent-runs/phase-07/prompt.md`, step (b), human decisions 1 and 2.
- Observation date for every value and every URL in this report: **2026-11-08**.
- Ledger changed: `project/dependency-ledger.properties` (version values only; four new keys, one header
  comment extended, no existing value touched).
- Method: read-only HTTP GET of Maven Central `maven-metadata.xml`, `.pom` and `.jar` files; read-only
  inspection of the Phase 6 Parquet files already on disk; read-only POST query to the OSV advisory API.
  **No `sbt` process was started by this agent** (see section 7).

---

## 1. New ledger keys

| Key | Value | Artifact(s) it governs | Scope build-engineer must use |
|---|---|---|---|
| `awssdk.version` | `2.57.11` | `software.amazon.awssdk:s3`, `:dynamodb`, `:neptunedata`, `:s3vectors` (and the `bom`, if imported) | Compile, `storage` only |
| `parquet.version` | `1.16.0` | `org.apache.parquet:parquet-hadoop` | Compile, `storage` only |
| `snappy.java.version` | `1.1.10.9` | `org.xerial.snappy:snappy-java` | `dependencyOverrides` (security floor) |
| `aircompressor.version` | `2.0.3` | `io.airlift:aircompressor` | `dependencyOverrides` (security floor) |

No key was added for `dynamodb-enhanced` (ruled out by human decision 1), for a sync HTTP client
(section 3), or for any Parquet sub-module (section 4).

## 2. AWS SDK v2: evidence and decisions

### 2.1 Version existence (observed)

`curl` of `https://repo1.maven.org/maven2/software/amazon/awssdk/<artifact>/maven-metadata.xml`,
HTTP 200 for each:

```
s3                    latest/release 2.57.11  lastUpdated 20261106223422
dynamodb              latest/release 2.57.11  lastUpdated 20261106223406
neptunedata           latest/release 2.57.11  lastUpdated 20261106223414
s3vectors             latest/release 2.57.11  lastUpdated 20261106223421
bom                   latest/release 2.57.11  lastUpdated 20261106223404
url-connection-client latest/release 2.57.11
apache-client         latest/release 2.57.11
netty-nio-client      latest/release 2.57.11
```

Jars fetched and inspected: `s3-2.57.11.jar`, `dynamodb-2.57.11.jar`, `neptunedata-2.57.11.jar`,
`s3vectors-2.57.11.jar`, `sdk-core-2.57.11.jar`, `utils-2.57.11.jar`,
`third-party-jackson-core-2.57.11.jar` (HTTP 200 each). No release is a SNAPSHOT, RC, milestone or
alpha. `2.57.11` is a patch release of the same 2.x line, so pinning it is not a major upgrade and
needs no human approval beyond decision 1, which already names "2.57.x, exact".

### 2.2 BOM import versus individual pins — decision: **one ledger key, individual declarations**

Observed from
`https://repo1.maven.org/maven2/software/amazon/awssdk/s3/2.57.11/s3-2.57.11.pom` and its parents
(`services-2.57.11.pom`, `aws-sdk-java-pom-2.57.11.pom`): every awssdk module declares its siblings
at `${awsjavasdk.version}`, and `aws-sdk-java-pom` sets `awsjavasdk.version = ${project.version}`.
Consequence: the whole awssdk transitive closure of a 2.57.11 client is already 2.57.11. The BOM adds
nothing to *coherence* here; it only centralises the number, which the ledger key already does.

Against the BOM: a Maven `<dependencyManagement>` **import** has no plain `libraryDependencies` form
in sbt, and whether sbt 1.13.0 / coursier honours a BOM import for this build is **UNVERIFIED** — I
could not test it, because testing it means running sbt, which this work order forbids (section 7).
Recommendation therefore: declare the four artifacts individually, all reading `awssdk.version`.
That is functionally equivalent to the BOM for this dependency set, is verifiable by reading
`build.sbt`, and keeps the single-ledger rule intact. If build-engineer later wants the literal BOM
import, it needs no new key: the BOM artifact version is `awssdk.version` too.

### 2.3 Transitive closure of the four clients (observed from the POMs)

Common to all four, inherited from `software.amazon.awssdk:services:2.57.11` (Compile unless noted):
`sdk-core`, `auth`, `http-auth`, `http-auth-spi`, `http-auth-aws`, `identity-spi`, `http-client-spi`,
`regions`, `annotations`, `utils`, `aws-core`, `metrics-spi`, `json-utils`, `endpoints-spi`,
`retries-spi`, plus **`apache5-client` (Runtime)** and **`netty-nio-client` (Runtime)**.

Per client:

- `s3`: `aws-xml-protocol` (→ `aws-query-protocol`), `protocol-core`, `arns`, `profiles`, `crt-core`,
  `checksums`, `checksums-spi`, `retries-spi`. `software.amazon.awssdk.crt:aws-crt` is
  `optional=true`, so the native CRT library is **not** pulled in.
- `dynamodb`: `aws-json-protocol`, `protocol-core`, `profiles`, `retries-spi`, `http-auth-aws`.
- `neptunedata`: `protocol-core`, `aws-json-protocol`, `http-auth-aws`.
- `s3vectors`: `protocol-core`, `aws-json-protocol`, `http-auth-aws`.

Third-party artifacts the SDK actually introduces:

| Artifact | Version | How | Collision with an existing ScholarChain classpath? |
|---|---|---|---|
| `org.slf4j:slf4j-api` | 1.7.36 (SDK's managed value) | Compile, via `utils`, `sdk-core`, `regions` | **No conflict, but it must lose.** Ledger `slf4j.version=2.0.17`; `spark-parent_2.13` 4.1.1 also declares 2.0.17. sbt's latest-revision conflict manager resolves to 2.0.17, and `storage` already declares `slf4j-api` directly at the ledger value. slf4j 2.0.x keeps the 1.7 caller API, so SDK classes compiled against 1.7.36 link against 2.0.17. Recommend an explicit `dependencyOverrides` entry so this is decided by the ledger, not by comparison order. |
| `org.reactivestreams:reactive-streams` | 1.0.4 | Compile, via `utils`, `sdk-core`, `http-client-spi` | New to the repository; nothing else declares it. No conflict. |
| `software.amazon.awssdk:third-party-jackson-core` | 2.57.11 | Compile, via `json-utils`, `aws-json-protocol` | **No Jackson conflict.** Inspected the jar: every class is under `software/amazon/awssdk/thirdparty/jackson`, and the jar contains **0** `com/fasterxml` entries. Spark 4.1.1's Jackson (`fasterxml.jackson.version 2.20.0`) and Hadoop 3.4.2's (shaded as `org.apache.hadoop.shaded.com.fasterxml.jackson`) never meet it. |
| `org.apache.httpcomponents.client5:httpclient5` / `.core5:httpcore5` | 5.6.4 / 5.4.3 | Runtime, via `apache5-client` | No conflict. Spark 4.1.1 declares `commons.httpclient.version 4.5.14` under `org.apache.httpcomponents` with the `org.apache.http` package; client5 is a different groupId *and* a different package (`org.apache.hc`). They coexist. |
| `io.netty:netty-{common,buffer,transport,codec,codec-http,codec-http2,handler,resolver,transport-classes-epoll}` | **4.1.138.Final** | Runtime, via `netty-nio-client` | **Real conflict risk.** `spark-parent_2.13` 4.1.1 sets `netty.version = 4.2.7.Final`. In the `crossModuleTests` project Spark is Test scope and `storage`'s Runtime deps are on the test classpath, so both lines meet and latest-revision resolves to Netty 4.2.7.Final, against which `netty-nio-client` 2.57.11 was not built. See 2.4. |
| `software.amazon.awssdk.crt:aws-crt` | 0.50.0 | **optional, not pulled** | n/a |

Nothing in this closure introduces Hadoop, Spark, Scala, upickle or typesafe-config, so the
`core` module's existing libraries (upickle 4.4.3, typesafe-config 1.4.9) are untouched, and
`verifyLedger`'s `scala213.runtime.version` bound is unaffected (all SDK artifacts are plain Java).

### 2.4 Sync HTTP client — decision: **no new pin; keep the transitive `apache5-client`, exclude `netty-nio-client`**

Observed: the `services` parent POM already supplies a synchronous implementation
(`apache5-client`, Runtime) *and* an asynchronous one (`netty-nio-client`, Runtime). So the
transitive default is correct for synchronous `S3Client`, `DynamoDbClient`, `NeptunedataClient` and
`S3VectorsClient`: the SDK's `ServiceLoader` lookup of `SdkHttpService` finds exactly one sync
implementation and no builder code is needed.

`url-connection-client` was considered and rejected as the pin: it is smaller (only
`utils`/`annotations`/`http-client-spi`), but it is `HttpURLConnection`-based with no connection
pool, which is the wrong trade for batched S3 / S3 Vectors / DynamoDB writes, and choosing it would
force every client builder to set `httpClient` explicitly once more than one implementation is on
the classpath. `apache-client` (HttpClient 4.x) was also rejected: the SDK's own parent now defaults
to `apache5-client`, so pinning the 4.x client would move *away* from the tested default.

Exclusion recommended instead: drop `software.amazon.awssdk:netty-nio-client`. The storage adapters
are synchronous only (human decision 1 and 5), so nothing loads the async implementation, and
removing it deletes the whole Netty 4.1.138 stack from the `storage`, `services` and
`crossModuleTests` classpaths — which removes the 4.1 / 4.2 Netty collision with Spark described
above, and shrinks the `services` assembly. If a future stage needs an async AWS client, the
exclusion must be reconsidered **with** a Netty alignment decision, not silently dropped.

## 3. Parquet: evidence and decisions

### 3.1 Which Parquet version the Spark runtime writes — three independent observations

1. `https://repo1.maven.org/maven2/org/apache/spark/spark-parent_2.13/4.1.1/spark-parent_2.13-4.1.1.pom`
   (HTTP 200) declares `<parquet.version>1.16.0</parquet.version>`, alongside `java.version 17`,
   `hadoop.version 3.4.2`, `scala.version 2.13.17` — all three matching this ledger.
2. `https://repo1.maven.org/maven2/org/apache/spark/spark-sql_2.13/4.1.1/spark-sql_2.13-4.1.1.pom`
   (HTTP 200) depends on `org.apache.parquet:parquet-hadoop:1.16.0` at `compile` scope (and
   `parquet-column`, `parquet-common`, `parquet-encoding`, `parquet-format-structures` 1.16.0,
   `parquet-jackson` 1.16.0 runtime).
3. **Primary evidence from the artefacts themselves.** The Phase 6 output on disk
   (`target/phase6-spark/...`, git-ignored) consists of `*.snappy.parquet` files whose footer
   carries:

   ```
   org.apache.spark.version
   4.1.1
   parquet-mr version 1.16.0 (build 402c3810c372d29603e181771acebfecc71bef61)
   ```

   observed with `strings -a` on
   `target/phase6-spark/dblp-1000-s3b/er-researcher-v1-noFC/analytics/v1/work/.../part-00000-...-c000.snappy.parquet`.

So `parquet.version=1.16.0` is the writer version, not an inference. This is also the pairing
`emr-spark-8.1.0` is built from, and the files are Snappy-compressed (filename suffix plus the
`.snappy.parquet` convention Spark uses for its default
`spark.sql.parquet.compression.codec=snappy`).

Note on currency: Maven Central's `parquet-hadoop` metadata reports `latest/release 1.18.1`
(versions 1.17.0, 1.17.1, 1.18.0, 1.18.1 exist). The ledger deliberately pins **1.16.0**, the writer
version, not the newest, because the requirement is "readable by the pinned reader" and newer
readers would be an unforced compatibility bet. This is recorded so a future bump is a conscious
decision.

### 3.2 What `parquet-hadoop` 1.16.0 drags in (observed from its POM)

```
compile : org.apache.parquet:parquet-column:1.16.0
          org.apache.parquet:parquet-common:1.16.0  (-> parquet-format-structures:1.16.0)
          org.apache.parquet:parquet-format-structures:1.16.0
          org.xerial.snappy:snappy-java:1.1.10.7
          io.airlift:aircompressor:2.0.2
          com.github.luben:zstd-jni:1.5.7-3
          commons-pool:commons-pool:1.6
          org.slf4j:slf4j-api:1.7.33
runtime : org.apache.parquet:parquet-jackson:1.16.0
provided: org.apache.hadoop:hadoop-client:3.3.0, hadoop-common:3.3.0,
          hadoop-mapreduce-client-core:3.3.0, hadoop-annotations:3.3.0
test    : parquet-column, jts-core, guava, mockito-all, slf4j-simple, okhttp, commons-io, junit, easymock
```

`parquet-column` adds `parquet-encoding:1.16.0`, `slf4j-api:1.7.33` and
`org.locationtech.jts:jts-core:1.20.0` (Compile, for the GEOMETRY logical type).
`parquet-format-structures` declares `libthrift:0.22.0` **provided** and ships Thrift relocated
inside its own jar (`shaded/parquet/org/apache/thrift/...`, observed in the jar listing), so no
Thrift pin and no Thrift conflict.

Answers to the specific questions in the work order:

- **Hadoop:** `parquet-hadoop` does **not** drag in a different Hadoop. Its Hadoop dependencies are
  `provided`, so Maven/sbt does not propagate them. `modules/storage` must supply Hadoop itself.
- **Jackson:** no `com.fasterxml.jackson` arrives. `parquet-jackson` is Parquet's own shaded Jackson
  and is `runtime` scope.
- **Avro:** none. `parquet-avro` is not a dependency of `parquet-hadoop`, and Hadoop's own Avro is
  shaded (`org.apache.hadoop.shaded.org.apache.avro`, observed in `hadoop-client-runtime-3.4.2.jar`).
- **Overlaps with Spark in the `tests` project** (Spark Test + storage Compile/Runtime):
  `snappy-java` 1.1.10.7 (Parquet) vs 1.1.10.8 (Spark `snappy.version`), `zstd-jni` 1.5.7-3
  (Parquet) vs 1.5.7-6 (Spark), `aircompressor` 2.0.2 in both. All are patch-level differences
  within one line; latest-revision resolution is safe. The security floors in section 5 raise
  `snappy-java` and `aircompressor` above *both* values, which also removes the ambiguity.

### 3.3 Hadoop scope for `modules/storage` — **Compile + Runtime, not Provided**

`hadoop-client-api` / `hadoop-client-runtime` 3.4.2 are already in the ledger (`hadoop.version`) and
are `Provided` for `hadoop` and `sparkAnalytics` because EMR supplies them. `modules/storage` is
different: it is consumed by `services`, which runs in the `amazoncorretto:17.0.20-al2023-headless`
container, and **nothing there supplies Hadoop**. `Provided` would compile and then fail at runtime
with `NoClassDefFoundError: org/apache/hadoop/conf/Configuration`.

Recommended for `storage`:

- `"org.apache.hadoop" % "hadoop-client-api" % hadoop.version` — **Compile** (holds the API classes
  the Parquet reader needs: verified that `hadoop-client-api-3.4.2.jar` contains unrelocated
  `org/apache/hadoop/fs/Path.class`, `fs/FileSystem.class`, `conf/Configuration.class`,
  `io/compress/CompressionCodec.class`, 9240 `org/apache/hadoop/*` entries).
- `"org.apache.hadoop" % "hadoop-client-runtime" % hadoop.version` — **Runtime** (the shaded
  third-party implementation half). sbt's `Test` configuration extends `Runtime`, so storage's own
  Parquet-reading tests see it; no separate Test declaration is needed.

`parquet-hadoop` was compiled against Hadoop 3.3.0 and is used here against 3.4.2. The combination
is not speculative: Spark 4.1.1 itself pairs `parquet-hadoop` 1.16.0 with `hadoop.version` 3.4.2,
and the Phase 6 files were produced by exactly that pairing.

### 3.4 Is any extra Parquet artifact required? **No**

Verified inside `parquet-hadoop-1.16.0.jar`:
`org/apache/parquet/hadoop/ParquetFileReader.class`, `ParquetReader.class`, `CodecFactory.class`,
`example/GroupReadSupport.class`, `example/ExampleParquetWriter.class`. A standalone reader
(`ParquetFileReader` for footers and schema, `ParquetReader` + `GroupReadSupport` for rows) needs
nothing beyond `parquet-hadoop` and its transitive `parquet-column` / `-common` / `-encoding` /
`-format-structures`. The Snappy and Zstd codecs Phase 6 could have written are both transitive
Compile dependencies, so no codec artifact needs its own pin either — only the version floors in
section 5.

## 4. Java 17 confirmation (observed, exhaustive)

Every class file in every jar fetched was read and its class-file major version counted (not
sampled). Java 17 accepts up to major 61:

```
s3-2.57.11.jar                        2350 classes  max major 52
dynamodb-2.57.11.jar                  1664 classes  max major 52
neptunedata-2.57.11.jar                807 classes  max major 52
s3vectors-2.57.11.jar                  404 classes  max major 52
sdk-core-2.57.11.jar                   768 classes  max major 52
utils-2.57.11.jar                      166 classes  max major 52
parquet-hadoop-1.16.0.jar              696 classes  max major 52  (11 classes at 49)
parquet-column-1.16.0.jar             1881 classes  max major 52  (11 classes at 49)
parquet-common-1.16.0.jar              106 classes  max major 52
parquet-format-structures-1.16.0.jar   498 classes  max major 52
snappy-java-1.1.10.9.jar                40 classes  max major 52
aircompressor-2.0.2.jar                125 classes  max major 52
aircompressor-2.0.3.jar                124 classes  max major 52
```

No `META-INF/versions/` multi-release directory in any of them. Corroborating POM evidence:
`aws-sdk-java-pom` 2.57.11 sets `jre.version 1.8`; `aircompressor` 2.0.2 and 2.0.3 both set
`air.java.version 1.8`. Nothing here requires a JVM newer than `java.release=17`.

## 5. Vulnerability review

**Scanner status: the work order names no approved scanner, so per role law 4 this review is
reported as INCOMPLETE.** What was done instead, and its limits, is stated exactly.

Source used: the OSV.dev advisory API (`POST https://api.osv.dev/v1/querybatch`, HTTP 200, and
`GET https://api.osv.dev/v1/vulns/<id>` for each hit), queried for the Maven coordinates of the
pinned artifacts and of their Compile/Runtime transitive closure, on 2026-11-08.

Clear (no OSV entries for the queried version):
`software.amazon.awssdk:s3`, `:dynamodb`, `:neptunedata`, `:s3vectors`, `:sdk-core`, `:utils`,
`:auth`, `:regions`, `:third-party-jackson-core`, `:netty-nio-client`, `:apache5-client`,
`:url-connection-client` (all 2.57.11); `org.apache.parquet:parquet-hadoop`, `:parquet-column`,
`:parquet-common`, `:parquet-encoding`, `:parquet-format-structures`, `:parquet-jackson` (1.16.0);
`org.apache.hadoop:hadoop-client-api`, `:hadoop-client-runtime` (3.4.2); `org.slf4j:slf4j-api`
2.0.17; `org.reactivestreams:reactive-streams` 1.0.4; `javax.annotation:javax.annotation-api` 1.3.2;
`org.apache.httpcomponents.client5:httpclient5` 5.6.4; `org.apache.httpcomponents.core5:httpcore5`
5.4.3; `io.netty:netty-codec-http2` and `:netty-handler` 4.1.138.Final;
`com.github.luben:zstd-jni` 1.5.7-3 and 1.5.7-6; `commons-pool:commons-pool` 1.6;
`org.locationtech.jts:jts-core` 1.20.0.

Findings, both in Parquet's transitive compression stack, both fixed by a version pin:

| Advisory | Alias / severity | Affected | Fixed in | Action |
|---|---|---|---|---|
| GHSA-gwq9-9ffj-mvrv — "snappy-java: Heap buffer overflow in `Snappy.uncompress*Array` typed-array methods" | CVE-2026-93451, HIGH | `org.xerial.snappy:snappy-java` `[0, 1.1.10.9)` | 1.1.10.9 | pin `snappy.java.version=1.1.10.9` |
| GHSA-q233-g92q-qxp6 — "snappy-java: Unbounded memory allocation from attacker-declared uncompressed length" | CVE-2026-108106, HIGH | same range | 1.1.10.9 | same pin |
| GHSA-xqrx-qh46-34m7 — "snappy-java: JVM crash from unchecked ranges in `Snappy.arrayCopy` and `SnappyOutputStream.rawWrite`" | CVE-2026-116590, MODERATE | same range | 1.1.10.9 | same pin |
| GHSA-vx9q-rhv9-3jvg — "aircompressor Snappy and LZ4 Java-based decompressor implementation can leak information from reused output buffer" | CVE-2025-67721, HIGH | `io.airlift:aircompressor` `[0, 2.0.3)` | 2.0.3 | pin `aircompressor.version=2.0.3` |

Exposure, stated plainly: these are decompression defects, and `modules/storage` will feed
Snappy-compressed Parquet bytes that came from object storage into exactly those code paths, so the
finding is relevant rather than theoretical. Both transitive defaults (`snappy-java` 1.1.10.7 from
`parquet-hadoop`, and 1.1.10.8 as declared by `spark-parent_2.13` 4.1.1; `aircompressor` 2.0.2) are
inside the affected ranges. `1.1.10.9` is the **lowest** version clearing all three snappy
advisories (verified: OSV returns no entries for 1.1.10.9, and returns all three for 1.1.10.8);
`1.1.10.12` is the current latest and is also clear, and is noted as the next option if a later
advisory lands. Both pins stay inside the same patch line, so neither is a major upgrade.

Limits of this review, explicitly:

- No approved scanner was named in the work order, so this is an advisory-database lookup, not a
  scanner run. **The vulnerability review is incomplete** until an approved scanner is named and
  run against the resolved classpath.
- OSV coverage of Maven is good but not complete, and I queried the closure I derived by hand from
  POMs, not a resolved `sbt dependencyTree` (sbt must not be started here). An artifact I did not
  list was not checked.
- The EMR-supplied Spark 4.1.1 runtime carries its **own** `snappy-java` 1.1.10.8 and
  `aircompressor` 2.0.2 on the cluster classpath. The ledger cannot fix that; `sparkAnalytics`
  consumes them as `Provided`. That residual exposure belongs to the runtime image, not to this
  ledger, and is recorded as a risk.
- I asserted no "no vulnerabilities" claim beyond "OSV returned no entries for this exact version on
  2026-11-08".

## 6. What build-engineer must add to the `storage` project in `build.sbt`

Version literals stay out of `build.sbt`; every number below is `L.value("<ledger key>")`.

```
// storage, Compile
"software.amazon.awssdk" % "s3"           % L.value("awssdk.version"),
"software.amazon.awssdk" % "dynamodb"     % L.value("awssdk.version"),
"software.amazon.awssdk" % "neptunedata"  % L.value("awssdk.version"),
"software.amazon.awssdk" % "s3vectors"    % L.value("awssdk.version"),
"org.apache.parquet"     % "parquet-hadoop" % L.value("parquet.version"),
"org.apache.hadoop"      % "hadoop-client-api" % L.value("hadoop.version"),
// storage, Runtime
"org.apache.hadoop"      % "hadoop-client-runtime" % L.value("hadoop.version") % Runtime,
```

| Item | Scope | Reason |
|---|---|---|
| `awssdk` `s3`, `dynamodb`, `neptunedata`, `s3vectors` | Compile, `storage` only | Human decision 1. No `dynamodb-enhanced`. |
| `parquet-hadoop` | Compile, `storage` only | Human decision 2: read Phase 6 Parquet without depending on `sparkAnalytics`. |
| `hadoop-client-api` | **Compile** | `parquet-hadoop` declares Hadoop `provided`; the services container supplies none. Section 3.3. |
| `hadoop-client-runtime` | **Runtime** | Shaded implementation half; `Test` extends `Runtime`, so storage tests get it. Section 3.3. |
| `excludeDependencies += ExclusionRule("software.amazon.awssdk", "netty-nio-client")` | `storage` | The adapters are sync-only. Removes the Netty 4.1.138 stack and the 4.1-vs-Spark-4.2.7 collision on the `crossModuleTests` classpath. Section 2.4. |
| `dependencyOverrides += "org.xerial.snappy" % "snappy-java" % L.value("snappy.java.version")` | `storage` (and `crossModuleTests` if it reads Parquet) | Security floor, section 5. Transitive default 1.1.10.7 is vulnerable. |
| `dependencyOverrides += "io.airlift" % "aircompressor" % L.value("aircompressor.version")` | same | Security floor, section 5. Transitive default 2.0.2 is vulnerable. |
| `dependencyOverrides += "org.slf4j" % "slf4j-api" % L.value("slf4j.version")` | `storage` | The SDK manages `slf4j-api` 1.7.36 and Parquet 1.7.33; make the ledger's 2.0.17 the decided value rather than relying on latest-revision ordering. Section 2.3. |
| Do **not** add a sync HTTP client artifact | — | `apache5-client` already arrives Runtime-scope from the awssdk `services` parent. Section 2.4. |

Two things for build-engineer to confirm (outside my ownership, and **UNVERIFIED** here because I
may not run sbt):

1. **`services` assembly merge strategy.** Both the AWS SDK jars and the Hadoop client jars carry
   `META-INF/services/*` provider files (observed: `hadoop-client-api-3.4.2.jar` has
   `META-INF/services/org.apache.hadoop.fs.FileSystem`, `...security.SecurityInfo` and more; the SDK
   jars carry `META-INF/services/` entries, including the `SdkHttpService` lookup the sync client
   depends on). `jobAssembly` currently only discards `module-info.class` and delegates everything
   else to sbt-assembly's default. If that default does not concatenate `META-INF/services`, the
   `services` fat jar will fail at runtime with "Unable to load an HTTP implementation" or a missing
   `FileSystem` scheme. Please verify and, if needed, add the merge rule.
2. **Assembly size.** Adding `hadoop-client-api` (19 MB) + `hadoop-client-runtime` (29 MB) + the AWS
   SDK to the `services` jar is a large jump in artefact size. That is a packaging consequence of
   decision 2, not a ledger problem, but it should be a conscious acceptance.

## 7. Verification status of this change — read this before reporting the gate met

- **I did not run `sbt check`, `sbt verifyLedger` or any other sbt task.** The work order forbids it
  (another agent holds sbt; a second launcher would collide). No sbt output is quoted anywhere in
  this report, and none should be attributed to me.
- The ledger change is inert on its own: `build.sbt` does not yet read these four keys, and
  `verifyLedger` only checks the `project/build.properties`, `.scalafmt.conf` and
  `packaging/Dockerfile` mirrors plus the `sparkAnalytics` scala-library bound — none of which this
  change touches. The file was validated only as a `java.util.Properties` file: 23 keys parse, the
  four new keys read back as `2.57.11`, `1.16.0`, `1.1.10.9`, `2.0.3`, and no value contains a
  range, `+`, `latest`, `SNAPSHOT`, milestone, RC, preview or alpha.
- The S21 gate for this change is met by the **orchestrator-observed `sbt -batch check`** after
  build-engineer wires the dependencies into `build.sbt` in step (c), recorded in
  `docs/agent-runs/phase-07/command-output.md`. Until that output exists, resolution of these pins is
  unverified.
- `git diff` on the ledger: 60 insertions, 1 deletion; the single deleted line is the header comment
  line that was extended with the 2026-11-08 observation date and this report's path. No existing
  value changed.

## 8. Evidence URLs (all observed 2026-11-08, HTTP 200)

```
https://repo1.maven.org/maven2/software/amazon/awssdk/{s3,dynamodb,neptunedata,s3vectors,bom,
    url-connection-client,apache-client,netty-nio-client,aws-crt-client}/maven-metadata.xml
https://repo1.maven.org/maven2/software/amazon/awssdk/{s3,dynamodb,neptunedata,s3vectors}/2.57.11/<a>-2.57.11.pom
https://repo1.maven.org/maven2/software/amazon/awssdk/services/2.57.11/services-2.57.11.pom
https://repo1.maven.org/maven2/software/amazon/awssdk/aws-sdk-java-pom/2.57.11/aws-sdk-java-pom-2.57.11.pom
https://repo1.maven.org/maven2/software/amazon/awssdk/{utils,json-utils,sdk-core,http-client-spi,auth,
    regions,aws-json-protocol,aws-xml-protocol,third-party-jackson-core,url-connection-client,
    apache5-client,netty-nio-client}/2.57.11/<a>-2.57.11.pom
https://repo1.maven.org/maven2/software/amazon/awssdk/{s3,dynamodb,neptunedata,s3vectors,sdk-core,utils,
    third-party-jackson-core}/2.57.11/<a>-2.57.11.jar
https://repo1.maven.org/maven2/org/apache/spark/spark-parent_2.13/4.1.1/spark-parent_2.13-4.1.1.pom
https://repo1.maven.org/maven2/org/apache/spark/spark-sql_2.13/4.1.1/spark-sql_2.13-4.1.1.pom
https://repo1.maven.org/maven2/org/apache/parquet/parquet-hadoop/maven-metadata.xml
https://repo1.maven.org/maven2/org/apache/parquet/{parquet-hadoop,parquet-column,parquet-common,
    parquet-format-structures}/1.16.0/<a>-1.16.0.{pom,jar}
https://repo1.maven.org/maven2/org/xerial/snappy/snappy-java/maven-metadata.xml
https://repo1.maven.org/maven2/org/xerial/snappy/snappy-java/1.1.10.9/snappy-java-1.1.10.9.jar
https://repo1.maven.org/maven2/io/airlift/aircompressor/maven-metadata.xml
https://repo1.maven.org/maven2/io/airlift/aircompressor/{2.0.2,2.0.3}/aircompressor-<v>.{pom,jar}
https://api.osv.dev/v1/querybatch                          (POST, read-only query)
https://api.osv.dev/v1/vulns/{GHSA-gwq9-9ffj-mvrv,GHSA-q233-g92q-qxp6,GHSA-xqrx-qh46-34m7,
    GHSA-vx9q-rhv9-3jvg}
```

Local artefacts inspected read-only (not fetched): the Phase 6 Parquet output under the git-ignored
`target/phase6-spark/`, and the cached
`hadoop-client-api-3.4.2.jar` / `hadoop-client-runtime-3.4.2.jar` in the Coursier cache.

No AWS endpoint, account id, ARN, credential or secret value appears in this report or in the
ledger.
