# build-engineer, invocation 01 (S01 build skeleton)

Work order: as given by the orchestrator on 2026-10-13 (spec Phase 2 work order plus 11 orchestrator requirements, summarized in `../prompt.md`). Final report, verbatim:

I've created the ScholarChain sbt build, and `sbt check` passes twice in a row on the final build. `dockerLocal` was not run because the Docker daemon is down. Two things need a decision: sbt creates empty folders under `modules/` and `tests/` whenever the build loads, and EMR's Scala 2.13 library may be older than the one the Scala 3 library was compiled against.

```text
STATUS: COMPLETE
OWNER: build-engineer
WORK ORDER: Phase 2, stage S01. Create the ScholarChain sbt multi-project build (docs/agent-runs/phase-02/prompt.md plus the orchestrator's 11 requirements).

FILES CREATED:
- /Users/roserobot456/scholar_chain/build.sbt
- /Users/roserobot456/scholar_chain/project/build.properties
- /Users/roserobot456/scholar_chain/project/plugins.sbt
- /Users/roserobot456/scholar_chain/.scalafmt.conf
- /Users/roserobot456/scholar_chain/.gitignore
- /Users/roserobot456/scholar_chain/packaging/Dockerfile
- The marker /Users/roserobot456/scholar_chain/.claude/.last-test-run was written only by sbt markTestRun. I did not write it.

FILES MODIFIED: none outside the list above. project/dependency-ledger.properties was only read.

COMMANDS RUN (decisive lines quoted; all observed):
1. sbt --batch Test/compile, first try: FAILED, exit 1.
   [error] Modules were resolved with conflicting cross-version suffixes in ... "sparkAnalytics":
   [error]    org.scala-lang.modules:scala-xml _3, _2.13
   Cause: scalatest (Test scope) brings scala-xml_3 2.1.0 and Spark brings scala-xml_2.13 2.1.0, the same version.
   Fix: in sparkAnalytics, excludeDependencies += ExclusionRule("org.scala-lang.modules", "scala-xml_3").
2. sbt --batch Test/compile after the fix: [success], exit 0. The last run on the final build also exited 0.
3. sbt --batch projects: core, crossModuleTests, entityResolution, hadoop, rag, * root, services, sparkAnalytics, storage. Exit 0.
4. sbt check, first run on a fresh repo (the marker did not exist before: "ls: .claude/.last-test-run: No such file or directory"):
   [info] verifyLedger: project/build.properties sbt.version = 1.13.0
   [info] verifyLedger: running sbt version = 1.13.0
   [info] verifyLedger: .scalafmt.conf version = 3.11.5
   [info] verifyLedger: packaging/Dockerfile FROM (found 1 FROM line(s)) = amazoncorretto:17.0.20-al2023-headless@sha256:4f71e8d1...558c
   [info] No tests to run for core / Test / testQuick   (the same for all 8 projects)
   [info] markTestRun: wrote /Users/roserobot456/scholar_chain/.claude/.last-test-run
   EXIT=0
   Marker content: a comment line, utc=2026-10-13T21:08:14Z, sbt.version=1.13.0, scala.version=3.3.8, java.version=17.0.20.1, projects=core,hadoop,entityResolution,sparkAnalytics,storage,rag,services,crossModuleTests. No git data and no secrets.
5. sbt check, final build, run 1: CHECK_EXIT=0. Run 2: CHECK_EXIT=0. Final marker utc=2026-10-13T21:11:07Z.
   The check that the marker is newer than every .scala and .sbt file printed no paths.
6. Dependency evidence (sbt show <p>/projectDependencies), exit 0:
   core             List()
   hadoop           core compile->compile;test->test
   entityResolution core compile->compile;test->test
   sparkAnalytics   core compile->compile;test->test
   storage          core compile->compile;test->test
   rag              core compile->compile;test->test
   services         core, storage, rag (each compile->compile;test->test)
   crossModuleTests core, hadoop, entityresolution, sparkanalytics, storage, rag, services (each test->compile;test->test)
   root             List() (aggregate only)
   crossModuleTests Test/unmanagedSourceDirectories: tests/contracts, tests/integration, tests/end-to-end, tests/adversarial
7. Resolved classpaths (sbt show */dependencyClasspath), exit 0:
   - hadoop-client-api-3.4.2 and hadoop-client-runtime-3.4.2 everywhere. Spark's declared Hadoop 3.3.4 does not appear.
   - spark-sql_2.13-3.5.6, scala3-library_3-3.3.8, scala-library-2.13.18.
   - Only scala-xml_2.13-2.1.0 resolves; no _3 copy.
   - upickle_3-4.4.3, scalatest_3-3.2.20.
   - services: slf4j-api-2.0.17 in Compile; logback-classic-1.5.38 in Runtime only.
   - sparkAnalytics: scalacOptions -encoding utf8 -java-output-version 17 -deprecation -feature -unchecked -Wunused:all -Wvalue-discard; javacOptions --release 17 -encoding UTF-8; Test/fork true.
8. sbt packageJobs: exit 0.
   Built: target/modules/hadoop/scala-3.3.8/scholarchain-hadoop-jobs.jar (8,657,697 bytes)
   Built: target/modules/sparkAnalytics/scala-3.3.8/scholarchain-spark-jobs.jar (2,657,246 bytes)
   Contents: 0 org/apache/hadoop or org/apache/spark classes in either jar, and 0 logback classes.
   The Hadoop jar includes scala/collection/immutable/List.class (Scala 2.13 library). The Spark jar does not (excluded on purpose).
9. sbt clean packageJobs, determinism check: the SHA-1s match before and after clean.
   393c1e0cede85f1d2bd5d31eb064e87a7424db22  scholarchain-hadoop-jobs.jar
   9ec4cfb50402101f5741c179f691ff63d136e411  scholarchain-spark-jobs.jar
10. sbt services/assembly: exit 0. Built target/modules/services/scala-3.3.8/scholarchain-services.jar (logback classes: 206, slf4j Logger: 1).
11. docker info: exit 1.
   "failed to connect to the docker API at unix:///Users/roserobot456/.docker/run/docker.sock; ... connect: no such file or directory"
   So sbt dockerLocal was NOT RUN, as the work order requires.
12. Version-literal grep on the final build (grep -nE '[0-9]+\.[0-9]+\.[0-9]+|sha256:' over all six owned files) hits only the three mirrors:
   project/build.properties:1:sbt.version=1.13.0
   .scalafmt.conf:3:version = "3.11.5"
   packaging/Dockerfile:9:FROM amazoncorretto:17.0.20-al2023-headless@sha256:4f71e8d1...558c
   A wider two-part pattern also matched comments naming Scala binary lines ("Scala 2.13", "Scala 2.12") and the JVM percentages "75.0" and "50.0" in the Dockerfile. None of these is a dependency version.
13. Gate checks in a throwaway copy of the build under the scratchpad, so no test files went into other owners' trees:
   a. A deliberately failing core test, then sbt check:
      "deliberately failing test *** FAILED ***"
      "[error] (core / Test / test) sbt.TestsFailedException"
      CHECK_EXIT=1. No marker file was created.
   b. Standalone sbt markTestRun with the same failing test:
      "[error] (core / Test / testQuick) sbt.TestsFailedException"
      MARK_EXIT=1. No marker file was created.
   c. A passing core test plus a local Spark DataFrame smoke test (local[1], range/filter/count), then sbt check:
      "- local Spark runs a DataFrame job on JDK 17 from Scala 3 ... " passed.
      Each spec ran once (markTestRun's testQuick reran nothing). markTestRun wrote the marker. CHECK_EXIT=0.
   d. Wrong .scalafmt.conf version and an unpinned Dockerfile FROM, then sbt verifyLedger:
      "verifyLedger FAILED: .scalafmt.conf version: expected '3.11.5' ... found '0.0.1'; packaging/Dockerfile FROM ...: expected '...@sha256:4f71...' ... found 'amazoncorretto:17.0.20-al2023-headless'"
      VERIFY_EXIT=1.

TEST RESULTS: The repo has no test sources yet. Every project reports "Passed: Total 0, Failed 0, Errors 0, Passed 0". The behaviour with real tests (failure blocks the marker, success writes it, forked Spark on JDK 17 works) was shown only in the scratch copy (item 13).

VALIDATION RESULTS:
- Version ledger as consumed (project/dependency-ledger.properties):
  - sbt.version=1.13.0, scala3.version=3.3.8, java.release=17
  - plugin.sbt-scalafmt.version=2.6.2, plugin.sbt-assembly.version=2.5.0, scalafmt.version=3.11.5
  - upickle.version=4.4.3, scalatest.version=3.2.20, slf4j.version=2.0.17, logback.version=1.5.38
  - spark.version=3.5.6, hadoop.version=3.4.2
  - emr.release.label=emr-7.13.0 (informational, not consumed)
  - container.base.image=amazoncorretto:17.0.20-al2023-headless, container.base.image.digest=sha256:4f71e8d1f2b346cb1c319b3e08b10321baecd04fd6e29d176be96a8c9510558c
  - build.sbt and plugins.sbt load the file with java.util.Properties inside settings, so its location comes from baseDirectory, not the working directory. A missing key fails the build load with the key name.
- Module dependency graph (acyclic, as in CLAUDE.md):
  - core has no ScholarChain dependencies.
  - hadoop, entityResolution, sparkAnalytics, storage and rag depend on core only.
  - services depends on core, storage and rag.
  - crossModuleTests depends on all seven, Test scope only.
  - root aggregates all eight and has no sources.
- Scopes:
  - upickle: Compile, core.
  - scalatest: Test, every module project.
  - slf4j-api: Compile, in storage, rag and services. hadoop and sparkAnalytics get it through Provided Hadoop and Spark.
  - logback-classic: Runtime, services only.
  - spark-sql (for3Use2_13): Provided, sparkAnalytics.
  - hadoop-client-api and hadoop-client-runtime: Provided, in hadoop and sparkAnalytics, held at 3.4.2 by dependencyOverrides. runtime is Provided because EMR supplies it.
- Environment input surface: build.sbt and plugins.sbt read no environment variables (stated at the top of build.sbt). Outside the build definition, the sbt launcher honours JAVA_HOME, JAVA_OPTS and SBT_OPTS, and the docker CLI used by dockerLocal honours its own DOCKER_* variables.
- Tasks and aliases:
  - fmt = scalafmtAll; scalafmtSbt
  - check = scalafmtCheckAll; scalafmtSbtCheck; verifyLedger; compile; Test/compile; test; markTestRun
  - packageJobs = hadoop/assembly; sparkAnalytics/assembly
  - dockerLocal = services/assembly; dockerBuildLocal
  - markTestRun first runs Test/testQuick in all 8 projects. Run on its own, it reruns any test that failed, never ran, or whose code changed, so it cannot write the marker without a pass. Inside check it reruns nothing after test.
  - dockerBuildLocal checks `docker info` and fails with a clear message if Docker is down. It copies the services jar into target/docker-context and runs `docker build --file packaging/Dockerfile --tag scholarchain-services:local`. No push.
- Packaging:
  - Fixed jar names: scholarchain-hadoop-jobs.jar, scholarchain-spark-jobs.jar, scholarchain-services.jar.
  - Provided jars are left out.
  - module-info.class is discarded in merges.
  - The Hadoop job jar bundles the Scala 3 and Scala 2.13 libraries, because MapReduce has no Scala runtime.
  - The Spark job jar bundles the Scala 3 library only; EMR Spark supplies the 2.13 library.
  - Jars are byte-identical across a clean rebuild.
  - Dockerfile: FROM pinned by tag and digest, USER 10001:10001 (no package install needed), -XX:MaxRAMPercentage=75.0 and -XX:InitialRAMPercentage=50.0 in ENTRYPOINT, no ENV, no secrets.
  - No compose file (not justified yet).
- All build output goes to the root target/ (target/modules/<id>).
- Tests run serially across projects (Tags.limit(Tags.Test, 1)). hadoop, sparkAnalytics and crossModuleTests use forked, serial tests with JDK 17 --add-opens flags, -Duser.timezone=UTC and -Dfile.encoding=UTF-8.

ASSUMPTIONS:
- testQuick's change tracking is a sound basis for running markTestRun on its own.
- organization "scholarchain" and sbt's default artifact version 0.1.0-SNAPSHOT are fine (both unpublished).
- In the Dockerfile, the ENTRYPOINT runs java -jar. The services jar has no main class until S11, so the image would build but the container would not start yet.

RISKS:
1. Known gap (human decision 2): no empty top-level directories or .gitkeep files were created. But sbt's project loader itself creates empty modules/<module> folders and tests/ on every load. I confirmed this by removing them with rmdir and running `sbt projects`, which recreated them. They are empty and git does not show them; all build output is redirected to the root target/.
2. Scala 3 and Spark:
   - scala3-library 3.3.8 pulls scala-library 2.13.18 at build time. Spark 3.5.6 declares 2.13.8, and the 2.13 library on EMR is whatever EMR's Spark ships (not verified). If that is older than 2.13.18, Scala 3 code could hit missing methods at runtime. This needs an EMR sample run.
   - Spark typed encoders and spark.implicits do not work from Scala 3. Use the DataFrame, Row or Java API.
3. scala-xml_3 is excluded in sparkAnalytics. If a later change brings in another _3 or _2.13 duplicate, update will fail loudly; the fix is a matching exclusion.
4. crossModuleTests depends on sparkAnalytics and hadoop at test->compile. Provided Spark and Hadoop jars do not pass through that link, so cross-module Spark tests will need a Test-scoped Spark dependency there. The forked JVM flags are already set.
5. check runs every test under tests/**. tests/integration and tests/end-to-end must stay AWS-free, or be tagged and excluded, before test-engineer adds AWS-dependent tests.
6. The guard hook's text matching blocked two of my scratch commands: one mentioned `.env` (S1), and one used `cp` with a $variable destination (D8, fail closed). I rewrote them with the Write tool and literal paths. Nothing was bypassed.
7. Vulnerability review stays INCOMPLETE (ledger report section 6). This includes the base image.

MANUAL ACTION REQUIRED:
- Start Docker Desktop, then run `sbt dockerLocal` and record the output (NOT RUN here).
- Decide whether the empty base folders sbt creates (risk 1) are acceptable against human decision 2.

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: S13 code-reviewer read-only verdict on the six files above. Then dependency-updater or a human checks the EMR 7.13.0 scala-library 2.13 version (risk 2). Then test-engineer covers risks 4 and 5.
```
