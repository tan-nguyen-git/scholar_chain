# Phase 3 dependency ledger change: Typesafe Config and SnakeYAML Engine

Owner: dependency-updater. Stage: S21 (ledger change request). Date: 2026-11-04.
Work order: Phase 3, dependency-updater invocation 01, from the orchestrator (main session).
Decision source: `docs/agent-runs/phase-03/prompt.md`, "Human architect decisions before execution", items 1 and 2.

Scope: only `project/dependency-ledger.properties` changed. `build.sbt` and `project/*` were not touched. build-engineer wires the dependencies next.

## 1. Changes to the ledger

| Key | Old | New | Coordinates | Scope and user | Reason |
|---|---|---|---|---|---|
| `typesafe.config.version` | (absent) | `1.4.9` | `com.typesafe:config` | Compile, `core` | Human decision 1: HOCON configuration loader |
| `snakeyaml.engine.version` | (absent) | `3.2` | `org.snakeyaml:snakeyaml-engine` | Test only, `datasetValidation` | Human decision 2: YAML 1.2 parser for the manifest validation tests |

These are new pins, not upgrades. No major-version upgrade is involved.

Comment-only changes (Phase 2 open item N3):

1. Header line "Every value was observed on Maven Central or Docker Hub on 2026-10-13." now reads that every value was observed on 2026-10-13 except `typesafe.config.version` and `snakeyaml.engine.version`, which were observed on Maven Central on 2026-11-04. The evidence line now also names this report.
2. The `scala213.runtime.version` comment started with "Informational", but `verifyLedger` in `build.sbt` (lines 316-338) enforces it as an upper bound. It now reads "Enforced bound, not a dependency" and says which check enforces it. The value `2.13.17` did not change.

No other key or value changed.

## 2. Observed versions (Maven Central, 2026-11-04)

Command: `curl -s https://repo1.maven.org/maven2/com/typesafe/config/maven-metadata.xml`

```text
    <latest>1.4.9</latest>
    <release>1.4.9</release>
    ...
      <version>1.4.8</version>
      <version>1.4.9</version>
    </versions>
    <lastUpdated>20260603152425</lastUpdated>
```

The version list also contains `1.3.0-M1`/`-M2`/`-M3`, `1.3.5-RC1`, and two hash-suffixed `1.1.0-*` builds. None of them is newer than 1.4.9, and none was chosen. 1.4.9 is the highest stable version.

Command: `curl -s https://repo1.maven.org/maven2/org/snakeyaml/snakeyaml-engine/maven-metadata.xml`

```text
    <latest>3.2</latest>
    <release>3.2</release>
    ...
      <version>3.1.1</version>
      <version>3.2</version>
    </versions>
    <lastUpdated>20261003104237</lastUpdated>
```

There are no pre-release versions in the list. 3.2 is the highest stable version.

## 3. POM checks: pure Java, dependencies, bytecode level

Commands: `curl -s https://repo1.maven.org/maven2/com/typesafe/config/1.4.9/config-1.4.9.pom` and `curl -s https://repo1.maven.org/maven2/org/snakeyaml/snakeyaml-engine/3.2/snakeyaml-engine-3.2.pom`

`com.typesafe:config:1.4.9`:

- The artifactId is `config`, with no `_2.13` or `_3` suffix, so it is a plain Java artifact. Description: "configuration library for JVM languages using HOCON files". License: Apache-2.0.
- It has three declared dependencies, and all three are `<scope>test</scope>`: `config-test-lib_2.12`, `lift-json_2.12`, and `junit-interface`. Nothing transitive reaches Compile or Runtime. The `_2.12` artifacts are test-only for the library's own build and do not enter our classpath.
- Bytecode level: the POM declares no compiler source or target. UNVERIFIED from the POM. See section 4.

`org.snakeyaml:snakeyaml-engine:3.2`:

- The artifactId is `snakeyaml-engine`, with no Scala suffix, so it is a plain Java artifact. Description: "Core YAML 1.2 parser and emitter for Java". License: Apache License, Version 2.0.
- Its declared dependencies (junit-jupiter, guava, jmh) are all `<scope>test</scope>`. Nothing transitive reaches Compile or Runtime.
- Bytecode level: the POM declares `<maven.compiler.source>11</maven.compiler.source>` and `<maven.compiler.target>11</maven.compiler.target>`, and the bundle plugin sets `<Multi-Release>true</Multi-Release>`. A Java 11 target is compatible with `java.release=17`. Because the JAR is multi-release, classes under `META-INF/versions/N/` could target a higher N. See section 4.

## 4. Class-file version check (observed)

I downloaded both JARs from Maven Central into the session scratchpad, outside the repository, and checked them against the published `.jar.sha1`. I then read the class-file major version (bytes 7-8) of every `.class` entry. Nothing was executed.

```text
config published sha1: fc87584fea1adcf5df899e58501a470329e59b52
fc87584fea1adcf5df899e58501a470329e59b52  .../jars-config/config-1.4.9.jar
yaml published sha1: d633f92a2bd4df3572f371ed6ae645570f9ac519
d633f92a2bd4df3572f371ed6ae645570f9ac519  .../jars-yaml/snakeyaml-engine-3.2.jar
== .../config-1.4.9.jar
 181 base major=52
== .../snakeyaml-engine-3.2.jar
 225 base major=55
```

(The script also printed a `0` line per class. That came from an empty trailing line in the `od` output, not from extra classes.)

- `config-1.4.9.jar`: 181 classes, all major 52 (Java 8). Compatible with `java.release=17`. VERIFIED.
- `snakeyaml-engine-3.2.jar`: 225 classes, all major 55 (Java 11). No class sits under `META-INF/versions/`, so the multi-release flag adds no higher-level classes. Compatible with `java.release=17`. VERIFIED.

## 5. Release notes read

- Typesafe Config, `NEWS.md` from https://raw.githubusercontent.com/lightbend/config/main/NEWS.md, entries 1.4.5 through 1.4.9. 1.4.9 (June 3, 2026) fixes origin line numbers after newline separators (#850), adds opt-in unknown-key validation for ConfigBeanFactory (#851), and fixes a wrong line number for objects after a multiline string (#853). 1.4.8 fixes a regression introduced in 1.4.7 (#846). 1.4.6 adds list substitution from environment variables (#833), which is relevant to the env-plus-HOCON loader.
- SnakeYAML Engine, `src/changes/changes.xml` from https://codeberg.org/snakeyaml/snakeyaml-engine/raw/branch/main/src/changes/changes.xml. Title: "YAML 1.2 parser and emitter for Java 11+". 3.2 (2026-10-03, Maintenance) accepts TAB as whitespace (#99) and fixes several comment-handling ClassCastException and IndexOutOfBoundsException bugs (#97, #95, #92). It also makes parsing fail on `!!null` followed by an empty line (#90) and adds `Node.isResolved()` (#88). The unreleased `3.3-SNAPSHOT` ("in GIT") lists fixes that 3.2 does NOT have: the code point limit is enforced while reading a single long token, quadratic copying in StreamReader is avoided, and a recursive self-merge now fails. See Risks.

## 6. Vulnerability review

No approved scanner exists. Phase 2 accepted this. No CVE scan was run, and none is claimed. What I checked, on 2026-11-04, from a primary advisory source:

- OSV API `POST https://api.osv.dev/v1/query`, ecosystem `Maven`:
  - `com.typesafe:config` at version `1.4.9`: response `{}`. Query without a version: no advisory IDs.
  - `org.snakeyaml:snakeyaml-engine` at version `3.2`: response `{}`. Query without a version: no advisory IDs.
  - Control query `org.yaml:snakeyaml` at `1.33`: returned `"id":"GHSA-mjmj-j48q-9wg2"`. This shows the query form returns advisories when they exist.

This is a point-in-time lookup in one advisory database, not a scan of the resolved dependency graph. The gap from Phase 2 remains: there is no approved scanner, so the vulnerability review is still formally incomplete.

## 7. `sbt check` (observed)

Command: `cd /Users/roserobot456/Projects/scholar_chain && sbt -batch check`, run on the changed ledger. The first run's exit code was not captured (zsh has no `PIPESTATUS`). I reran it with the output going to a scratchpad log and then printed `$?`:

```text
SBT_EXIT=0
[info] verifyLedger: .scalafmt.conf version = 3.11.5
[info] verifyLedger: packaging/Dockerfile FROM (found 1 FROM line(s)) = amazoncorretto:17.0.20-al2023-headless@sha256:4f71e8d1f2b346cb1c319b3e08b10321baecd04fd6e29d176be96a8c9510558c
[info] verifyLedger: sparkAnalytics Compile scala-library <= ledger scala213.runtime.version: resolved 2.13.17 <= 2.13.17
[success] Total time: 0 s, completed Nov 4, 2026, 1:23:16 PM
[success] Total time: 0 s, completed Nov 4, 2026, 1:23:17 PM
[success] Total time: 1 s, completed Nov 4, 2026, 1:23:17 PM
[info] markTestRun: wrote /Users/roserobot456/Projects/scholar_chain/.claude/.last-test-run
[success] Total time: 0 s, completed Nov 4, 2026, 1:23:17 PM
```

The new keys are not read by `build.sbt` yet. This run shows only that the ledger still loads and the existing checks pass.

## 8. Status

COMPLETE for the ledger change. Open items: build-engineer wiring (next gate), code review (S21 gate), and the standing no-scanner gap.

## 9. Risks

1. snakeyaml-engine 3.2 lacks the unreleased 3.3 hardening against oversized single tokens and recursive self-merges, which are resource-exhaustion classes. The exposure is low because the library is Test scope only and parses a repository-controlled manifest. Re-pin when 3.3 is released.
2. Typesafe Config is Compile scope in `core`, so it reaches every module's runtime classpath and every job and service assembly. Check for a shading or merge conflict when build-engineer wires it: `reference.conf` files are merged by sbt-assembly's default `MergeStrategy.concat`, and EMR or Spark may supply their own copy of `com.typesafe:config`. Whether a copy exists on the emr-spark-8.1.0 classpath is UNVERIFIED.
3. The vulnerability review is a point-in-time OSV lookup, not an approved scan.
