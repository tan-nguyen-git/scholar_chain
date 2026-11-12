# Dependency evidence: Phase 10 services HTTP layer (Apache Pekko HTTP)

- Stage: S21 (dependency version maintenance), in service of S11 (REST services, `modules/services`).
- Owner: dependency-updater. Work order: Phase 10 step a1, `docs/agent-runs/phase-10/prompt.md`
  sections 5, 7, 8, and `docs/agent-runs/phase-10/STATE.md` human decision 1 (2026-11-11).
- Observation date for every value and URL in this report: **2026-11-11** (`date -u` at the start:
  `Wed Nov 11 19:57:45 UTC 2026`).
- Ledger changed: `project/dependency-ledger.properties` (two new keys, one new comment section, and
  the header comment extended; no existing value touched).
- Method: read-only HTTP GET of Maven Central `maven-metadata.xml` and `.pom` files; Maven 3.9.12
  `dependency:tree` and `dependency:copy-dependencies` on throwaway POMs in the session scratchpad
  (outside the repository); read-only scan of the downloaded jars; read-only POST to the OSV.dev
  advisory API; Pekko and Pekko HTTP release notes and security pages. **No `sbt` process was
  started by this agent** (section 8).

---

## 1. Decision

**Apache Pekko HTTP 1.3.0 on Apache Pekko 1.7.1**, with request and response bodies handled as
strings or bytes and encoded and decoded by upickle (the single JSON library). The circuit breaker
is hand-written in `modules/services`, so no breaker library is added. The in-process test client is
`pekko-http-testkit` (`ScalatestRouteTest`).

| Key | Value | Artifacts it governs | Scope |
|---|---|---|---|
| `pekko.version` | `1.7.1` | `org.apache.pekko:pekko-actor_3`, `pekko-stream_3` | Compile, `services` only |
| `pekko.version` | `1.7.1` | `org.apache.pekko:pekko-testkit_3`, `pekko-stream-testkit_3` | Test, `services` only |
| `pekko.http.version` | `1.3.0` | `org.apache.pekko:pekko-http_3` (brings `pekko-http-core_3`, `pekko-parsing_3`) | Compile, `services` only |
| `pekko.http.version` | `1.3.0` | `org.apache.pekko:pekko-http-testkit_3` | Test, `services` only |

Why this stack, against each constraint in the work order:

1. **Scala 3.3.7 and the scala-library bound.** Every POM in the resolved Pekko closure declares
   `scala3-library_3` 3.3.7 or lower (section 3.2). The highest is 3.3.7 (`pekko-actor`,
   `pekko-stream`, `ssl-config-core`, the testkits), so the Scala 3 library stays at
   `scala3.version` and `scala-library` stays at 2.13.16 (what `scala3-library_3` 3.3.7 declares).
   The ledger rule is not touched.
   - How `verifyLedger` enforces the bound (read from `build.sbt` lines 463-485): it fails only when
     **sparkAnalytics** `Compile / dependencyClasspath` resolves a `scala-library` newer than
     `scala213.runtime.version` (2.13.17). It does **not** inspect `services` or `crossModuleTests`.
     So a 2.13.18 arriving through `services` would *not* fail `verifyLedger`. It would still break the
     ledger's stated rule (`scala3.version` comment: do not exceed a scala-library newer than the
     Spark runtime's), and it would raise the Scala runtime library of `services` and of the
     `crossModuleTests` classpath that also runs Spark. Under role law and refusal boundary
     ("changing the runtime Scala version without approval"), I do not pick a version that does that.
2. **One JSON library.** Pekko HTTP's core needs no JSON codec. `pekko-http-core`'s POM lists
   `spray-json` only at `test` scope, and no JSON artifact is in the resolved Compile closure
   (section 3.1). Routes can take `entity(as[String])` (or `ByteString`), decode with
   `upickle.default.read`, and complete with `HttpEntity(ContentTypes.\`application/json\`, upickle.default.write(x))`.
   That uses only built-in String and ByteString marshallers. No second codec is needed, and none
   is added.
3. **Assembly and the Hadoop-free container.** The closure has no `META-INF/services` files, no
   `module-info.class`, and no multi-release directory. It has no duplicate class across jars.
   `reference.conf` must be concatenated, which the current merge strategy already does. See
   section 5.
4. **Java 17.** Every class file is major 52 (Java 8) or 55 (Java 11), so none needs a newer JVM
   than `java.release=17` (section 3.3). The Pekko 1.7.x release notes state "Apache Pekko 1.7.x
   releases support Java 8 and above".
5. **In-process test client, localhost only.** `pekko-http-testkit_3-1.3.0.jar` contains
   `org/apache/pekko/http/scaladsl/testkit/ScalatestRouteTest.class` and `RouteTest.class`. These
   run a `Route` against a request entirely in-process, with no socket. If a test needs a real
   socket, `Http().newServerAt("127.0.0.1", 0)` and the `Http().singleRequest` client are both in
   `pekko-http-core` already (`scaladsl/Http.class`, `HttpExt.class` observed), so no extra client
   artifact is needed.
6. **Few transitive dependencies.** The Compile closure is 8 artifacts beyond the Scala libraries
   and `config`, against 26 for http4s (section 2). It contains no Netty, no Jackson, no slf4j, and
   no `org.scala-lang.modules`. Built-in support exists for timeouts (`TimeoutDirectives`,
   `pekko.http.server.request-timeout`) and bearer-token authentication (`SecurityDirectives`).
7. **Maintained, stable.** Pekko 1.7.1 and Pekko HTTP 1.3.0 are final releases (not RC, milestone
   or SNAPSHOT) of Apache Software Foundation projects with releases in 2026 (`lastUpdated`
   20261105205934 and 20261014074844 in the metadata). Apache License 2.0.

## 2. Alternatives rejected

| Candidate | Observed fact | Why rejected |
|---|---|---|
| **Pekko HTTP 1.4.2** (latest stable, also 1.4.0 and 1.4.1) | Each POM declares `scala3-library_3` **3.3.8**. `scala3-library_3` 3.3.8 declares `scala-library` **2.13.18**. | It raises the Scala library above `scala3.version` and above `scala213.runtime.version`, which is a Scala runtime change. That needs human approval (section 4). The hardening fixes in 1.4.1 and 1.4.2 are the reason to reconsider it. |
| **http4s 0.23.37** (Ember server, DSL, client) | 1 + 26 resolved artifacts (Maven tree, section 3.1), including cats, cats-effect, fs2, log4cats, ip4s, idna4s, scodec-bits, vault, hpack, and slf4j-api **1.7.36**. `fs2-core_3`/`fs2-io_3` 3.14.0 declare `scala3-library_3` **3.3.8**. Maven resolved `cats-effect-kernel` 3.7.0 next to `cats-effect-std` 3.7.1 (mixed patch levels in one closure). | Highest-version resolution (coursier, which sbt uses) would raise `scala3-library_3` to 3.3.8, the same problem as Pekko HTTP 1.4.x. It also has about three times the transitive surface and adds a second effect system to the codebase. |
| **http4s 0.23.38** (latest 0.23.x) | `http4s-ember-server_3` POM declares `scala3-library_3` 3.3.8. | Same Scala bound problem. |
| **http4s 1.0.0-M49** | Milestone. | The ledger forbids milestones. |
| **Pekko HTTP 2.0.0-M2, Pekko 2.0.0** | Milestone, and a new major line. | Milestone forbidden. A major line needs human approval (role law 2), and Pekko HTTP 1.x is built for Pekko 1.x. |
| **JDK `com.sun.net.httpserver`** | Option (b) in prompt section 5. | Human decision 1 chose a mainstream library. |
| **Other Scala HTTP libraries (for example cask, Tapir, ZIO HTTP)** | Not observed. | Human decision 1 names http4s or Pekko HTTP. I did not evaluate these, and I make no claim about them. |

## 3. Evidence

### 3.1 Resolved closures (Maven 3.9.12 `dependency:tree`, scratchpad POMs, observed)

The Pekko probe POM declared `scala3-library_3` 3.3.7 and `config` 1.4.9 (the ledger values),
`pekko-http_3` 1.3.0, `pekko-stream_3` 1.7.1, and in test scope `pekko-http-testkit_3` 1.3.0,
`pekko-stream-testkit_3` 1.7.1 and `pekko-testkit_3` 1.7.1. Output, verbatim:

```
scratch:pekko-probe:jar:0
+- org.scala-lang:scala3-library_3:jar:3.3.7:compile
|  \- org.scala-lang:scala-library:jar:2.13.16:compile
+- com.typesafe:config:jar:1.4.9:compile
+- org.apache.pekko:pekko-http_3:jar:1.3.0:compile
|  \- org.apache.pekko:pekko-http-core_3:jar:1.3.0:compile
|     +- org.apache.pekko:pekko-parsing_3:jar:1.3.0:compile
|     \- org.parboiled:parboiled_3:jar:2.5.1:compile
+- org.apache.pekko:pekko-stream_3:jar:1.7.1:compile
|  +- org.apache.pekko:pekko-actor_3:jar:1.7.1:compile
|  +- org.apache.pekko:pekko-protobuf-v3_3:jar:1.7.1:compile
|  +- org.reactivestreams:reactive-streams:jar:1.0.4:compile
|  \- com.typesafe:ssl-config-core_3:jar:0.7.1:compile
+- org.apache.pekko:pekko-http-testkit_3:jar:1.3.0:test
+- org.apache.pekko:pekko-stream-testkit_3:jar:1.7.1:test
\- org.apache.pekko:pekko-testkit_3:jar:1.7.1:test
```

The http4s probe declared `scala3-library_3` 3.3.7, `http4s-ember-server_3` and `http4s-dsl_3`
0.23.37, and `http4s-client_3` 0.23.37 (test). Output, verbatim:

```
scratch:http4s-probe:jar:0
+- org.scala-lang:scala3-library_3:jar:3.3.7:compile
|  \- org.scala-lang:scala-library:jar:2.13.16:compile
+- org.http4s:http4s-ember-server_3:jar:0.23.37:compile
|  +- org.http4s:http4s-ember-core_3:jar:0.23.37:compile
|  |  +- org.typelevel:log4cats-core_3:jar:2.8.0:compile
|  |  \- com.twitter:hpack:jar:1.0.2:compile
|  +- org.http4s:http4s-server_3:jar:0.23.37:compile
|  \- org.typelevel:log4cats-slf4j_3:jar:2.8.0:compile
|     +- org.slf4j:slf4j-api:jar:1.7.36:compile
|     \- org.typelevel:cats-effect_3:jar:3.7.0:compile
|        +- org.typelevel:cats-effect-kernel_3:jar:3.7.0:compile
|        \- org.typelevel:cats-mtl_3:jar:1.6.0:compile
+- org.http4s:http4s-dsl_3:jar:0.23.37:compile
|  \- org.http4s:http4s-core_3:jar:0.23.37:compile
|     +- org.typelevel:case-insensitive_3:jar:1.5.0:compile
|     +- org.typelevel:cats-core_3:jar:2.13.0:compile
|     |  \- org.typelevel:cats-kernel_3:jar:2.13.0:compile
|     +- org.typelevel:cats-effect-std_3:jar:3.7.1:compile
|     +- org.typelevel:cats-parse_3:jar:1.1.0:compile
|     +- org.http4s:http4s-crypto_3:jar:0.2.5:compile
|     +- co.fs2:fs2-core_3:jar:3.14.0:compile
|     +- co.fs2:fs2-io_3:jar:3.14.0:compile
|     +- com.comcast:ip4s-core_3:jar:3.8.0:compile
|     |  \- org.typelevel:idna4s-core_3:jar:0.1.0:compile
|     |     \- org.typelevel:cats-collections-core_3:jar:0.9.10:compile
|     |        \- org.typelevel:algebra_3:jar:2.13.0:compile
|     +- org.typelevel:literally_3:jar:1.2.0:compile
|     +- org.scodec:scodec-bits_3:jar:1.2.5:compile
|     +- org.typelevel:vault_3:jar:3.7.0:compile
|     \- org.log4s:log4s_3:jar:1.10.0:compile
\- org.http4s:http4s-client_3:jar:0.23.37:test
```

Caveat: Maven uses nearest-wins resolution and sbt (coursier) uses highest-version resolution. The
Maven tree shows *which* artifacts arrive, not necessarily the version sbt picks. That is why
section 3.2 reads the declared versions from every POM.

### 3.2 Declared Scala library per resolved POM (read from `~/.m2`, observed)

Pekko closure:

```
org.apache.pekko:pekko-http_3:1.3.0             -> scala3-library_3=3.3.6
org.apache.pekko:pekko-http-core_3:1.3.0        -> scala3-library_3=3.3.6
org.apache.pekko:pekko-parsing_3:1.3.0          -> scala3-library_3=3.3.6
org.parboiled:parboiled_3:2.5.1                 -> scala3-library_3=3.3.1
org.apache.pekko:pekko-stream_3:1.7.1           -> scala3-library_3=3.3.7
org.apache.pekko:pekko-actor_3:1.7.1            -> scala3-library_3=3.3.7
org.apache.pekko:pekko-protobuf-v3_3:1.7.1      -> (none)
org.reactivestreams:reactive-streams:1.0.4      -> (none)
com.typesafe:ssl-config-core_3:0.7.1            -> scala3-library_3=3.3.7
org.apache.pekko:pekko-http-testkit_3:1.3.0     -> scala3-library_3=3.3.6
org.apache.pekko:pekko-stream-testkit_3:1.7.1   -> scala3-library_3=3.3.7
org.apache.pekko:pekko-testkit_3:1.7.1          -> scala3-library_3=3.3.7
```

No POM in the Pekko closure declares any `org.scala-lang.modules` artifact. Maximum: 3.3.7.

http4s closure, the entries above 3.3.7 only: `co.fs2:fs2-core_3:3.14.0 -> 3.3.8`,
`co.fs2:fs2-io_3:3.14.0 -> 3.3.8`.

Pekko HTTP version survey (`pekko-http-core_3` POM, observed):

```
pekko-http_3 1.3.0: scala3-library_3 3.3.6  pekko-stream_3 1.1.5 (provided)
pekko-http_3 1.4.0: scala3-library_3 3.3.8  pekko-stream_3 1.1.5 (provided)
pekko-http_3 1.4.1: scala3-library_3 3.3.8  pekko-stream_3 1.1.5 (provided)
pekko-http_3 1.4.2: scala3-library_3 3.3.8  pekko-stream_3 1.1.5 (provided)
scala3-library_3 3.3.7 -> scala-library 2.13.16
scala3-library_3 3.3.8 -> scala-library 2.13.18
```

http4s survey (`http4s-ember-server_3` POM): 0.23.33 to 0.23.37 declare 3.3.6; 0.23.38 declares 3.3.8.

Pekko core survey (`pekko-actor_3` POM): 1.1.5 -> 3.3.4 and config 1.4.3; 1.2.1 -> 3.3.6 and config
1.4.5; 1.3.0 to 1.4.0 -> 3.3.7 and config 1.4.5; 1.5.0 to 1.6.0 -> 3.3.7 and config 1.4.6; **1.7.0
and 1.7.1 -> 3.3.7 and config 1.4.9**. 1.7.1 is the newest 1.x, and its `config` equals the ledger's
`typesafe.config.version`, so Pekko adds no second Typesafe Config version. (`ssl-config-core_3`
0.7.1 declares config 1.4.5, which the 1.4.9 declared by core and Pekko overrides under
highest-version resolution.)

Compatibility of Pekko HTTP 1.3.0 with Pekko 1.7.1: the Pekko HTTP 1.3.x release notes say "you
should use Pekko 1.1.x jars (or later 1.x releases) where possible ... Pekko HTTP 1.3 jars are built
with Pekko 1.1 jars". Pekko HTTP declares `pekko-stream` as `provided`, so the application chooses
the Pekko version, and 1.7.1 is a later 1.x release.

### 3.3 Jar scan (downloaded with `dependency:copy-dependencies` into the scratchpad, observed)

```
config-1.4.9.jar: classes=181 max_major=52
parboiled_3-2.5.1.jar: classes=309 max_major=52
pekko-actor_3-1.7.1.jar: classes=1887 max_major=55 majors={52: 1886, 55: 1}
pekko-http-core_3-1.3.0.jar: classes=2139 max_major=52
pekko-http-testkit_3-1.3.0.jar: classes=50 max_major=52
pekko-http_3-1.3.0.jar: classes=855 max_major=52
pekko-parsing_3-1.3.0.jar: classes=5 max_major=52
pekko-protobuf-v3_3-1.7.1.jar: classes=755 max_major=52
pekko-stream-testkit_3-1.7.1.jar: classes=79 max_major=52
pekko-stream_3-1.7.1.jar: classes=2676 max_major=55 majors={52: 2638, 55: 38}
pekko-testkit_3-1.7.1.jar: classes=114 max_major=52
reactive-streams-1.0.4.jar: classes=13 max_major=50
ssl-config-core_3-0.7.1.jar: classes=91 max_major=52
(multi_release=False for every jar)
```

Package roots: every Pekko jar is under `org/apache/pekko`. `pekko-protobuf-v3` is Protobuf
relocated under `org/apache/pekko`, so it does not collide with Spark's or Hadoop's Protobuf.
`parboiled_3` is under `org/parboiled2`. `ssl-config-core_3` is under `com/typesafe/sslconfig`, and
`pekko-stream_3` carries only the distinct subpackage `com/typesafe/sslconfig/pekko`.

Jar sizes of the Compile additions (bytes): pekko-stream 7293601, pekko-http-core 5846298,
pekko-actor 5498080, pekko-http 2567029, pekko-protobuf-v3 1926660, parboiled 933840,
ssl-config-core 303385, pekko-parsing 13987. That is about 24.4 MB of jars added to the
`services` fat JAR. `reactive-streams` 1.0.4 and `config` 1.4.9 are already on that classpath.

## 4. Trade-off that needs a human decision: Pekko HTTP 1.3.0 versus 1.4.2

Release notes read (https://pekko.apache.org/docs/pekko-http/current/release-notes/releases-1.4.html,
HTTP 200): 1.4.1 and 1.4.2 are described as "hardening changes to the HTTP parsing and rendering
code". The server-relevant items that 1.3.0 therefore lacks:

- "Parse Content-Length as digits with surrounding whitespace only (PR1243)" (1.4.1)
- "Prevent CRLF injection through chunk trailers and extensions (PR1270)" (1.4.1)
- "Count repeated Connection headers towards max-header-count (PR1268)" (1.4.1)
- "Drop rendered headers containing NUL as well as CR and LF (PR1272)" (1.4.1)
- "Reject whitespace between chunk-size digits (PR1257)" (1.4.2)
- "Reject a message whose Transfer-Encoding value cannot be parsed (PR1267)" (1.4.2)
- "Start each multipart part with its own header state (PR1279)" (1.4.2)
- HTTP/2 items (PR1247, PR1259, PR1271, PR1281, PR1297); HTTP/2 is off unless
  `pekko.http.server.enable-http2` is set.

No OSV advisory exists for `pekko-http-core_3` 1.3.0 (section 6), and the Pekko HTTP security page
lists none. The fixes are still the kind that matter for request smuggling behind a load balancer.
They are not proven exploitable in 1.3.0, and I make no claim that they are.

The options for the human architect:

- **(A) Keep 1.3.0 (what this ledger now says).** No Scala runtime change. Accept the hardening gap,
  with the mitigations Pekko's own security model recommends ("should not be exposed to the public
  internet directly"): put the service behind the load balancer, and have service-engineer keep
  HTTP/2 off, cap `max-content-length`, and reject chunked request bodies if the API does not need
  them.
- **(B) Use 1.4.2 and accept `scala3-library_3` 3.3.8 / `scala-library` 2.13.18** on the `services`
  and `crossModuleTests` classpaths. This is a Scala runtime change. `scala3.version` would stay
  3.3.7 for compilation, but the library on the classpath would be newer than the compiler and
  than the Spark runtime's 2.13.17. If that applies, the `crossModuleTests` Spark tests would run on
  a scala-library newer than EMR ships. Whether sbt 1.13.0 overrides a transitive
  `scala3-library_3` back to `scalaVersion` is **UNVERIFIED** (I did not run sbt).
- **(C) Raise `scala3.version` to 3.3.8 for the whole build.** The ledger forbids this today
  because of the Spark runtime bound, and it would fail `verifyLedger` for `sparkAnalytics`. Not
  recommended.

Recommendation: (A) now, and revisit (B) when either a Pekko HTTP 1.4.x built on Scala 3.3.7 or
lower appears (none observed) or an advisory against 1.3.0 is published.

## 5. Assembly merge notes for build-engineer (`jobAssembly`, `build.sbt` lines 176-199)

Observed resources in the Pekko closure, other than classes and `MANIFEST.MF`:

```
reference.conf: pekko-actor, pekko-http-core, pekko-http-testkit, pekko-http, pekko-stream-testkit,
                pekko-stream, pekko-testkit, ssl-config-core
version.conf: pekko-actor only
pekko-http-version.conf: pekko-http-core only
META-INF/LICENSE, META-INF/NOTICE: every Pekko jar
META-INF/LICENSE_pekko-protobuf-v3-assembly-1.7.1, META-INF/NOTICE_pekko-protobuf-v3-assembly-1.7.1,
META-INF/COPYING.protobuf, META-INF/COPYING.protobuf_pekko-protobuf-v3-assembly-1.7.1: pekko-protobuf-v3 only
```

- **`reference.conf` is the critical one.** Pekko loads its defaults from every `reference.conf` on
  the classpath. If the fat JAR kept only one, the server would fail at startup with a missing-config
  error. `build.sbt` already relies on sbt-assembly 2.5.0's `defaultMergeStrategy` mapping
  `reference.conf` to `MergeStrategy.concat` (comment at lines 207-210), and `jobAssembly` delegates
  that path to the default. No new rule should be needed. Running `services/assembly` and starting
  the jar is the only proof, and it is **UNVERIFIED** here. The 8 Test-scope and Compile-scope copies
  listed above include test jars. Only the 5 Compile copies (actor, stream, http-core, http,
  ssl-config-core) reach the assembly, along with core's existing Typesafe Config usage.
- `version.conf` and `pekko-http-version.conf` each come from one jar, so there is no conflict.
  `pekko-actor`'s `reference.conf` includes `version.conf` by classpath name, so it must stay at the
  jar root (the default keeps it).
- `META-INF/LICENSE` and `META-INF/NOTICE` differ across jars. The existing rule at lines 192-195
  renames any `META-INF/` path whose last segment contains LICENSE or NOTICE, so this is covered.
  `META-INF/COPYING.protobuf*` matches neither word, but each name exists in one jar only, so
  deduplication is safe.
- No duplicate class path exists across the 15 jars (checked by listing every non-directory entry
  and counting repeats; only `reference.conf` and the LICENSE/NOTICE pair repeat).
- No `META-INF/services/*` file and no `module-info.class` in any Pekko jar.
- `reactive-streams` 1.0.4 is already on the `services` classpath through the AWS SDK at the same
  version, so it is the same jar and deduplication is identical.
- No Netty, no Jackson, and no Hadoop in this closure. The Hadoop-free container gains nothing it
  must supply. Spark's parent POM (`spark-parent_2.13-4.1.1.pom`, coursier cache) contains 0
  matches for `pekko|parboiled|ssl-config|akka`, so `crossModuleTests` should see no `_2.13`/`_3`
  suffix conflict from these artifacts.

## 6. Vulnerability review

**Scanner status: the work order names no approved scanner, so under role law 4 this review is
INCOMPLETE.** No scanner tool is installed: `which` found none of `osv-scanner`, `trivy`, `grype`,
`dependency-check`, `cs`, `coursier` (only `mvn`). What was done instead:

OSV.dev batch query (`POST https://api.osv.dev/v1/querybatch`, HTTP 200) for these exact versions:
`pekko-http_3`, `pekko-http-core_3`, `pekko-parsing_3`, `pekko-http-testkit_3` 1.3.0;
`pekko-http_3`, `pekko-http-core_3`, `pekko-parsing_3` 1.4.2; `pekko-http-core_2.13` 1.3.0;
`pekko-actor_3`, `pekko-stream_3`, `pekko-protobuf-v3_3`, `pekko-testkit_3`,
`pekko-stream-testkit_3`, `pekko-actor_2.13` 1.7.1; `ssl-config-core_3` 0.7.1; `parboiled_3` 2.5.1;
`reactive-streams` 1.0.4; `config` 1.4.9; `scala3-library_3` 3.3.7; `scala-library` 2.13.16;
`http4s-ember-server_3`, `http4s-ember-core_3`, `http4s-core_3` 0.23.37. Response, verbatim:

```
{"results":[{},{},{},{},{},{},{},{},{},{},{},{},{},{},{},{},{},{},{},{},{},{},{}]}
HTTP 200
```

Positive control and package-wide lookup (no version: all advisories for the package), same API:
`snappy-java` 1.1.10.8, `pekko-http-core_3`, `pekko-http-core_2.13`, `pekko-actor_3`,
`pekko-actor_2.13`, `pekko-stream_2.13`, `ssl-config-core_2.13`. Response, verbatim:

```
{"results":[{"vulns":[{"id":"GHSA-gwq9-9ffj-mvrv","modified":"2026-10-27T15:47:24.498155Z"},{"id":"GHSA-q233-g92q-qxp6","modified":"2026-10-27T15:47:24.815707Z"},{"id":"GHSA-xqrx-qh46-34m7","modified":"2026-10-27T15:47:25.122359Z"}]},{},{},{},{},{},{}]}
HTTP 200
```

The control returns the three known snappy advisories, so the API answers. OSV holds **no**
advisory for any version of those Pekko or ssl-config package names.

Project security pages read (HTTP 200): https://pekko.apache.org/docs/pekko-http/current/security.html
lists no advisory and states the security model quoted in section 4.
https://pekko.apache.org/docs/pekko/current/security/index.html lists no advisory on that page.

Findings: **none recorded** for the chosen versions in OSV on 2026-11-11. That is the full claim.
The hardening gap in section 4 is a known-fix gap without an advisory, and it is reported as a risk.

Limits, explicitly:

- No approved scanner, and no scan of a resolved sbt classpath. The closure checked is the Maven
  closure in section 3.1, not `sbt services/dependencyTree`.
- I did not open the Apache Announce mailing list archive (which Pekko names as the advisory
  channel) or the "Pekko security announcements" subpage linked from the Pekko security index.
- Transitive versions sbt may pick differently from Maven (for example `config` 1.4.9 against
  ssl-config's 1.4.5) were not separately queried except as listed.

## 7. What build-engineer must add to the `services` project in `build.sbt`

Add to `services` `libraryDependencies` only, with no other change. Version literals stay out of
`build.sbt`.

```scala
// services, Compile: HTTP server (Apache Pekko HTTP on Pekko). pekko-http declares pekko-stream
// Provided, so pekko-stream (and pekko-actor, kept at the same version) must be declared here.
"org.apache.pekko" %% "pekko-actor"          % L.value("pekko.version"),
"org.apache.pekko" %% "pekko-stream"         % L.value("pekko.version"),
"org.apache.pekko" %% "pekko-http"           % L.value("pekko.http.version"),
// services, Test: in-process route tests (ScalatestRouteTest). pekko-http-testkit declares both
// Pekko testkits Provided, so they must be declared here too.
"org.apache.pekko" %% "pekko-http-testkit"   % L.value("pekko.http.version") % Test,
"org.apache.pekko" %% "pekko-stream-testkit" % L.value("pekko.version") % Test,
"org.apache.pekko" %% "pekko-testkit"        % L.value("pekko.version") % Test
```

With `scalaVersion` 3.3.7, `%%` resolves the `_3` artifacts listed in section 1.

Not to add: no JSON integration module (`pekko-http-spray-json` and similar; upickle is used through
String and ByteString), no `pekko-slf4j` (no ledger key exists for it, and adding it later is a new
ledger request), no circuit-breaker library, no `excludeDependencies` or `dependencyOverrides`, and
no merge-rule change unless `services/assembly` proves otherwise (section 5).

Things build-engineer should confirm when it runs `sbt services/test` (UNVERIFIED here):

1. `sbt services/update` resolves `scala3-library_3` 3.3.7 and `scala-library` 2.13.16 for
   `services`, and `crossModuleTests` gets no conflicting cross-version suffix error.
2. `services/assembly` builds, and the fat JAR's `reference.conf` contains Pekko's
   `pekko.http.server` block.
3. `pekko-http-testkit` 1.3.0 was built against scalatest 3.2.19 (test scope in its POM). The ledger
   pins 3.2.20, a patch of the same 3.2 line. A compile or linkage error from `ScalatestRouteTest`
   would point here.

## 8. Verification status

- **I did not run `sbt check` or any sbt task.** The work order forbids it. Role law 3 (`sbt check`
  on the changed tree) is therefore not met by me. It is met by build-engineer's `sbt services/test`
  and the phase's one full `sbt check` (prompt section 6, step i).
- The ledger change is inert until `build.sbt` reads the two new keys. Validation done: the file was
  parsed with `java.util.Properties` (the same loader `build.sbt` uses). Result: `keys=25`,
  `pekko.version=1.7.1`, `pekko.http.version=1.3.0`, `scala3.version=3.3.7`,
  `typesafe.config.version=1.4.9`, `bad=0` (no empty value, range, `+`, `latest`, SNAPSHOT,
  milestone, RC, preview, alpha or beta).
- `git diff --stat`: `project/dependency-ledger.properties | 32 +++++++++++++++++++++++++++++++-`,
  `1 file changed, 31 insertions(+), 1 deletion(-)`. The deleted line is the header line extended
  with the 2026-11-11 observation date.

## 9. Evidence URLs (observed 2026-11-11, HTTP 200)

```
https://repo1.maven.org/maven2/org/apache/pekko/{pekko-http_3,pekko-http-testkit_3,pekko-stream_3,pekko-actor_3}/maven-metadata.xml
https://repo1.maven.org/maven2/org/http4s/{http4s-ember-server_3,http4s-server_3,http4s-dsl_3}/maven-metadata.xml
https://repo1.maven.org/maven2/org/apache/pekko/pekko-http_3/1.4.2/pekko-http_3-1.4.2.pom
https://repo1.maven.org/maven2/org/apache/pekko/pekko-http-core_3/{1.3.0,1.4.0,1.4.1,1.4.2}/pekko-http-core_3-<v>.pom
https://repo1.maven.org/maven2/org/apache/pekko/pekko-actor_3/{1.1.5,1.2.1,1.3.0,1.4.0,1.5.0,1.6.0,1.7.0,1.7.1}/pekko-actor_3-<v>.pom
https://repo1.maven.org/maven2/org/apache/pekko/{pekko-stream_3,pekko-protobuf-v3_3,pekko-testkit_3,pekko-stream-testkit_3}/1.7.1/<a>-1.7.1.pom
https://repo1.maven.org/maven2/org/apache/pekko/{pekko-http_3,pekko-parsing_3,pekko-http-testkit_3}/1.3.0/<a>-1.3.0.pom
https://repo1.maven.org/maven2/org/http4s/http4s-ember-server_3/{0.23.33..0.23.38}/http4s-ember-server_3-<v>.pom
https://repo1.maven.org/maven2/org/scala-lang/scala3-library_3/{3.3.7,3.3.8}/scala3-library_3-<v>.pom
https://repo1.maven.org/maven2/com/typesafe/ssl-config-core_3/0.7.1/ssl-config-core_3-0.7.1.pom
https://repo1.maven.org/maven2/com/typesafe/ssl-config-core_3/maven-metadata.xml   (latest 0.7.2; 0.7.1 kept, as declared by pekko-stream 1.7.1)
https://repo1.maven.org/maven2/org/parboiled/parboiled_3/maven-metadata.xml       (latest 2.5.1)
https://pekko.apache.org/docs/pekko-http/current/release-notes/releases-1.3.html
https://pekko.apache.org/docs/pekko-http/current/release-notes/releases-1.4.html
https://pekko.apache.org/docs/pekko/current/release-notes/releases-1.7.html
https://pekko.apache.org/docs/pekko-http/current/security.html
https://pekko.apache.org/docs/pekko/current/security/index.html
https://api.osv.dev/v1/querybatch   (POST, read-only query)
```

The GitHub releases API for `apache/pekko-http` returned HTTP 200 with an empty list, so the release
notes were read from the project documentation site instead.

No AWS endpoint, account id, credential or secret value appears in this report or in the ledger.
