# build-engineer, invocation 01 (Phase 3)

Work order (orchestrator to build-engineer, 2026-11-04, summary): add `com.typesafe:config` (ledger key `typesafe.config.version`) to core in Compile scope; add test-only project `datasetValidation` at `datasets/validation` depending on `core % "test->compile"`, with snakeyaml-engine (ledger key `snakeyaml.engine.version`) in Test scope only and a stable repository-root path for tests; close Phase 2 N1 (derive markTestRun from `modules`, add datasetValidation); verify sbt-assembly merges `reference.conf` by concatenation; no version literals; create no files under other owners' trees; verify with clean, Test/compile, check, projects, and classpath shows.

Final report (verbatim):

```text
STATUS: COMPLETE
OWNER: build-engineer
WORK ORDER: Phase 3, build-engineer invocation 01 (stage S01, build structure), 2026-11-04. Items: add Typesafe Config to core; add the test-only project datasetValidation; derive markTestRun from `modules` (Phase 2 item N1); verify how sbt-assembly merges reference.conf; keep versions in the ledger; run the verification commands.

FILES CREATED:
- none. The build itself created no files and wrote nothing under datasets/, modules/ or tests/. One side effect: when sbt loads the build it creates the project base directory, so an empty `/Users/roserobot456/Projects/scholar_chain/datasets/validation/` directory now exists. It is untracked and contains nothing. See RISKS.

FILES MODIFIED:
- /Users/roserobot456/Projects/scholar_chain/build.sbt
  1. core: `libraryDependencies ++= Seq(upickle, "com.typesafe" % "config" % L.value("typesafe.config.version"))`, Compile scope. A comment records the reference.conf merge behaviour.
  2. New `lazy val datasetValidation = project.in(file("datasets/validation")).dependsOn(core % "test->compile")`:
     - commonSettings, which brings ScalaTest in Test scope and puts output under the root target/
     - `"org.snakeyaml" % "snakeyaml-engine" % L.value("snakeyaml.engine.version") % Test`
     - `Test / fork := true`, `Test / parallelExecution := false`
     - `Test / javaOptions ++= Seq(-Dscholarchain.repoRoot=<ThisBuild/baseDirectory absolute>, -Duser.timezone=UTC, -Dfile.encoding=UTF-8)`
     - Compile unmanaged source and resource dirs set to Nil, publish and publishLocal skipped, all Compile publishArtifact false
     - Standard Test layout. The build.sbt comments document the repoRoot contract.
  3. `modules` now ends with `crossModuleTests, datasetValidation`. It is the single list: root aggregates it, and markTestRun derives its sequence from it.
  4. markTestRun: `Def.sequential(modules.map(p => (p / Test / test): Def.Initialize[Task[Unit]]), Def.task { ...write marker... })`. The hand-maintained list is gone.

COMMANDS RUN (exit codes captured with `$?` right after sbt, or shown by sbt's own success or error line):
- `sbt -batch clean` -> "clean exit=0", "[success] Total time: 0 s"
- `sbt -batch "Test/compile"` -> "Test/compile exit=0", "[success] Total time: 3 s"
- `sbt -batch check` -> "check exit=0". Observed:
  - "scalafmt: Checking 2 Scala sources"
  - verifyLedger lines: sbt 1.13.0, scalafmt 3.11.5, Dockerfile FROM digest, "resolved 2.13.17 <= 2.13.17"
  - "[info] markTestRun: wrote /Users/roserobot456/Projects/scholar_chain/.claude/.last-test-run", "[success]"
- Negative probe (session-only `set`, no file change): `sbt -batch 'set datasetValidation / Test / test := sys.error("probe: injected datasetValidation test failure")' markTestRun` -> "negative markTestRun exit=1", "[error] java.lang.RuntimeException: probe: injected datasetValidation test failure". The marker mtime was 1793820479 (Nov 4 13:27:59) before and after, so the marker was not written. This also shows datasetValidation/Test/test is in the derived sequence.
- `sbt -batch projects` -> "projects exit=0". Listed: core, crossModuleTests, datasetValidation, entityResolution, hadoop, rag, * root, services, sparkAnalytics, storage.
- `sbt -batch "show core/Compile/dependencyClasspath"` -> "[info] * Attributed(.../com/typesafe/config/1.4.9/config-1.4.9.jar)", "[success]". The exit code came from the sbt success line: the guard blocked this command when I added `; echo rc=$?` after a `cd ... &&` prefix. See RISKS.
- `sbt -batch "show datasetValidation/Test/dependencyClasspath"; echo "rc=$?"` -> "rc=0". Classpath includes:
  - ".../org/snakeyaml/snakeyaml-engine/3.2/snakeyaml-engine-3.2.jar"
  - target/modules/core/.../classes
  - config-1.4.9.jar, transitively from core
  - scalatest 3.2.20
- `sbt -batch "show datasetValidation/Compile/dependencyClasspath" ...` (one run with several show commands) -> [success]. Results:
  - Compile classpath: no snakeyaml line.
  - Test/javaOptions: "-Dscholarchain.repoRoot=/Users/roserobot456/Projects/scholar_chain", "-Duser.timezone=UTC", "-Dfile.encoding=UTF-8".
  - Test/fork: true.
  - Test/unmanagedSourceDirectories: datasets/validation/src/test/{scala,scala-3,java}.
  - Test/unmanagedResourceDirectories: datasets/validation/src/test/resources.
  - target: /Users/roserobot456/Projects/scholar_chain/target/modules/datasetValidation.
  - publish/skip: true.
- Verifying reference.conf merging: I unzipped sbt-assembly_2.12_1.0-2.5.0.jar from the Coursier cache into the scratchpad and ran javap on it.
  - `MergeStrategy$.$anonfun$defaultMergeStrategy$1` first tests `Assembly$.isConfigFile(path)` and, if true, returns `MergeStrategy.concat()`.
  - `Assembly$.isConfigFile` lowercases the path and returns true for "reference.conf", "reference-overrides.conf", "application.conf", "rootdoc.txt" and "play.plugins".
  - So concatenation is already the default. `jobAssembly` discards only module-info.class and hands every other path to that default, so no change was needed. I did not change any runtime target.

TEST RESULTS:
- `sbt check` exit 0. No project has test sources yet, so every Test/test ran zero tests; for datasetValidation this is expected.
- The marker was written by markTestRun. Contents: "# Written by sbt markTestRun after every project's tests passed. Never edit by hand.", utc=2026-11-04T19:27:59Z, sbt.version=1.13.0, scala.version=3.3.7, java.version=17.0.20.1, projects=core,hadoop,entityResolution,sparkAnalytics,storage,rag,services,crossModuleTests,datasetValidation.
- Negative probe: one failing project test stops markTestRun with exit 1 before the marker write.

VALIDATION RESULTS:
- No version literal was added to build.sbt. Both new versions come from L.value(...) ledger keys, and I did not edit the ledger.
- Scopes: config is Compile (core only, and it reaches dependents transitively). snakeyaml-engine is Test only and not on the datasetValidation Compile classpath.
- No dependency cycle: datasetValidation depends on core test->compile, and nothing depends on datasetValidation.
- scalafmtSbtCheck passed inside check, so build.sbt is formatted.

ASSUMPTIONS:
- I kept `core % "test->compile"`. It lets validators reuse core's manifest types, core depends on nothing, and Test scope keeps it out of any production path. It costs nothing if unused. Not verified: whether dataset-engineer will actually use core types.
- The stable path is the system property `scholarchain.repoRoot` (absolute build root). The forked JVM's working directory is sbt's default for forked tests, the project base datasets/validation. Tests must resolve files and run `bash datasets/scripts/...` against the property, e.g. ProcessBuilder.directory(new File(sys.props("scholarchain.repoRoot"))). Nothing in the build stops tests from spawning processes.
- Not verified: whether emr-spark-8.1.0 or EMR 7.13.0 put their own com.typesafe:config on the job classpath.

RISKS:
- CLAUDE.md's module table (constitutional, owned by factory-engineer) does not list crossModuleTests or datasetValidation, and their dependency rules are not stated there. This is a deferred constitutional item for factory-engineer, not build-engineer.
- Empty directory: sbt creates each project's base directory when it loads the build, so an empty `datasets/validation/` now exists inside dataset-engineer's tree. It has no files, git does not track it, and it comes back on every sbt load. The same thing already happened for tests/ and modules/* in Phase 2.
- Typesafe Config is Compile scope in core, so it reaches the hadoop, sparkAnalytics and services jars transitively. If an EMR runtime ships a different com.typesafe:config, classpath order could pick that version. Not verified.
- The guard (guard-dangerous.sh D8) blocked several harmless read-only commands of the form `cd <repo> && sbt -batch "show <proj>/<Config>/<key>" ...; echo "...=$?"`, including some with redirects to literal scratchpad paths. The same command run without the `cd` prefix was allowed. I did not find which rule or token matched. This is a false positive in a constitutional hook, reported for factory-engineer and not fixed by me. It did not block any verification step.

MANUAL ACTION REQUIRED:
- Code review of build.sbt by code-reviewer (S13).
- Optional: factory-engineer adds crossModuleTests and datasetValidation to the CLAUDE.md module table, and looks at the D8 false positive above.

BLOCKED-ON OWNER: none

BLOCKED-ON EVIDENCE: none

NEXT GATE: code-reviewer verdict on /Users/roserobot456/Projects/scholar_chain/build.sbt. After that, domain-engineer (S02, HOCON configuration contracts in modules/core) and dataset-engineer (S03, which creates datasets/** including datasets/validation/src/test/scala and validators that read scholarchain.repoRoot). Each must pass `sbt check`.
```

Orchestrator check: `git diff --stat` shows `build.sbt | 76 +++++++++++++++++++++++++++++-------`; `grep` shows the config dependency at build.sbt:173, `lazy val datasetValidation` at build.sbt:284, and datasetValidation in `modules` at build.sbt:318. The code-reviewer verdict on build.sbt and the ledger is folded into the single Phase 3 review.
