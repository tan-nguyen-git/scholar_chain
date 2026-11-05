# dependency-updater, invocation 01 (Phase 3)

Work order (orchestrator to dependency-updater, 2026-11-04, summary): add `typesafe.config.version` (com.typesafe:config, Compile, core) and `snakeyaml.engine.version` (org.snakeyaml:snakeyaml-engine, Test only, datasetValidation) to `project/dependency-ledger.properties`; observe latest stable on Maven Central; confirm pure Java and Java 17 compatibility; write `reports/dependencies/phase-03-config-yaml.md`; do not edit build.sbt; run `sbt check`; no CVE-scan claim; fix N3 if trivial.

Final report (verbatim):

```text
STATUS: COMPLETE
OWNER: dependency-updater
WORK ORDER: Phase 3, dependency-updater invocation 01 (S21, ledger change request), 2026-11-04. Pin `com.typesafe:config` (Compile, core) and `org.snakeyaml:snakeyaml-engine` (Test only, datasetValidation) in the ledger, and fix Phase 2 item N3 if trivial.

FILES CREATED:
- /Users/roserobot456/Projects/scholar_chain/reports/dependencies/phase-03-config-yaml.md

FILES MODIFIED:
- /Users/roserobot456/Projects/scholar_chain/project/dependency-ledger.properties
  - Added `typesafe.config.version=1.4.9`, after logback in the Libraries section, with a comment giving coordinates, Compile scope, the core module, pure Java, no compile or runtime dependencies, and human decision 1.
  - Added `snakeyaml.engine.version=3.2`, with a comment giving coordinates, Test scope only, the datasetValidation project, pure Java, bytecode target Java 11, never on a production classpath, and human decision 2.
  - N3 fix 1: the header line "Every value was observed ... on 2026-10-13." now says every value was observed on 2026-10-13 except the two new keys, which were observed on Maven Central on 2026-11-04. The evidence line also names the new report.
  - N3 fix 2: the scala213 comment began with "Informational:", but `verifyLedger` enforces the value. It now reads "Enforced bound, not a dependency" and says that verifyLedger inside `sbt check` fails if sparkAnalytics resolves a newer scala-library.
  - No other key or value changed.
- Nothing outside my owned paths was edited. build.sbt was not touched.

COMMANDS RUN:
1. `curl -s https://repo1.maven.org/maven2/com/typesafe/config/maven-metadata.xml`: `<latest>1.4.9</latest>` `<release>1.4.9</release>`. The pre-releases 1.3.0-M1/M2/M3 and 1.3.5-RC1 are all older and were not chosen.
2. `curl -s https://repo1.maven.org/maven2/org/snakeyaml/snakeyaml-engine/maven-metadata.xml`: `<latest>3.2</latest>` `<release>3.2</release>`.
3. `curl -s` of both POMs (config-1.4.9.pom, snakeyaml-engine-3.2.pom).
4. Downloaded both JARs into the scratchpad. The SHA-1 of each matched the published `.jar.sha1`. I read the class-file major version of every class with unzip and od. Nothing was executed.
5. `sbt -batch check`, run twice: the second run captured the exit code.
6. OSV API queries (`POST https://api.osv.dev/v1/query`, ecosystem Maven) for both artifacts, plus a control query.
7. `curl -s` of the Typesafe Config NEWS.md and the snakeyaml-engine changes.xml (main branch).
Several Bash calls failed beforehand with "auto mode classifier gave no verdict". None of them ran, and none is reported as run.

TEST RESULTS:
On the first run I used `echo EXIT=${PIPESTATUS[0]}`, which printed `EXIT=` (empty, because zsh has no PIPESTATUS). The rerun with the output going to a scratchpad log and `echo $?` gave:
SBT_EXIT=0
[info] verifyLedger: .scalafmt.conf version = 3.11.5
[info] verifyLedger: packaging/Dockerfile FROM (found 1 FROM line(s)) = amazoncorretto:17.0.20-al2023-headless@sha256:4f71e8d1f2b346cb1c319b3e08b10321baecd04fd6e29d176be96a8c9510558c
[info] verifyLedger: sparkAnalytics Compile scala-library <= ledger scala213.runtime.version: resolved 2.13.17 <= 2.13.17
[success] Total time: 0 s, completed Nov 4, 2026, 1:23:16 PM
[success] Total time: 0 s, completed Nov 4, 2026, 1:23:17 PM
[success] Total time: 1 s, completed Nov 4, 2026, 1:23:17 PM
[info] markTestRun: wrote /Users/roserobot456/Projects/scholar_chain/.claude/.last-test-run
[success] Total time: 0 s, completed Nov 4, 2026, 1:23:17 PM
The new keys are unused until they are wired. This shows only that the ledger loads and the existing checks pass.

VALIDATION RESULTS:
- No approved scanner exists. No CVE scan was run or is claimed. I did a primary-source OSV lookup:
  - `com.typesafe:config` at 1.4.9: `{}`. Query without a version: no advisory IDs.
  - `org.snakeyaml:snakeyaml-engine` at 3.2: `{}`. Query without a version: no advisory IDs.
  - Control `org.yaml:snakeyaml` at 1.33: `"id":"GHSA-mjmj-j48q-9wg2"`. The query form works.
- Bytecode check:
  - config-1.4.9.jar: `181 base major=52` (Java 8).
  - snakeyaml-engine-3.2.jar: `225 base major=55` (Java 11). No META-INF/versions classes, despite `Multi-Release: true`.
  - Both are VERIFIED compatible with java.release=17.
- Pure Java: both artifactIds have no Scala suffix (`config`, `snakeyaml-engine`). Every dependency declared in either POM is `<scope>test</scope>`, so neither brings transitive Compile or Runtime dependencies. config's test-only deps include `_2.12` artifacts, which do not reach our classpath.

ASSUMPTIONS:
- typesafe.config.version: (absent) -> 1.4.9. New pin, not an upgrade. Release notes read: NEWS.md 1.4.5 through 1.4.9. 1.4.9 (2026-06-03) fixes line numbers (#850, #853) and adds opt-in unknown-key validation (#851). 1.4.8 fixes a 1.4.7 regression (#846). 1.4.6 adds list substitution from env vars (#833).
- snakeyaml.engine.version: (absent) -> 3.2. New pin. Release notes read: changes.xml. 3.2 (2026-10-03) is maintenance: TAB as whitespace (#99), comment-handling crash fixes (#97, #95, #92), `!!null` followed by an empty line now fails (#90), and `Node.isResolved()` added (#88).
- No major upgrade is involved.
- The OSV result is a point-in-time lookup in one database, not a graph scan.

RISKS:
1. snakeyaml-engine 3.2 lacks the fixes listed for the unreleased 3.3-SNAPSHOT: the code point limit enforced within a single long token, quadratic copying in StreamReader, and failing on recursive self-merge. These are resource-exhaustion classes. Exposure is low because the library is Test scope only and parses a repository-controlled file. Re-pin when 3.3 is released.
2. Typesafe Config is Compile scope in core, so it reaches every assembly (hadoop, spark, services jars).
   - build-engineer should confirm how `reference.conf` is merged under sbt-assembly.
   - EMR or Spark may supply their own `com.typesafe:config`. Its presence on the emr-spark-8.1.0 or EMR 7.13.0 classpath is UNVERIFIED and could cause a version conflict at runtime.
3. The vulnerability review stays formally incomplete because no approved scanner exists. This is the standing Phase 2 gap.
- Hadoop and Spark versions are unchanged and consistent. verifyLedger reports 2.13.17 <= 2.13.17.

MANUAL ACTION REQUIRED: None. No major upgrades await approval. The human may want to decide on approving a scanner (standing gap).

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none

NEXT GATE: build-engineer (S01) wires `com.typesafe:config` % typesafe.config.version into core (Compile) and `org.snakeyaml:snakeyaml-engine` % snakeyaml.engine.version into datasetValidation (Test only), then reruns `sbt check`. After that, code-reviewer (S13) reviews this ledger change. The S21 gate requires code review.
```

Orchestrator check: `git diff --stat` shows `project/dependency-ledger.properties | 25 ++++++++++++++++++++-----`; `grep` shows `typesafe.config.version=1.4.9` (line 71) and `snakeyaml.engine.version=3.2` (line 77).
