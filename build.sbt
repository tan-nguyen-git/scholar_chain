// ScholarChain sbt multi-project build (stage S01, owner: build-engineer).
//
// Versions: every toolchain, plugin, and library version is read from
// project/dependency-ledger.properties (owner: dependency-updater). No version literal lives here.
// Tool-required mirrors of ledger values, checked by `verifyLedger` (run inside `check`):
//   project/build.properties  sbt.version
//   .scalafmt.conf            version
//   packaging/Dockerfile      FROM <container.base.image>@<container.base.image.digest>
// `verifyLedger` also fails when sparkAnalytics resolves a Compile scala-library newer than the
// ledger's scala213.runtime.version (the Scala 2.13 library the Spark runtime supplies).
//
// Split job runtimes (human decision, docs/agent-runs/phase-02/repairs.md Repair 1):
//   hadoop job jar  -> Amazon EMR emr.mapreduce.release.label (EMR 7.13.0, Hadoop supplied).
//                      MapReduce supplies no Scala, so this jar bundles the Scala 3 and 2.13 libraries.
//   spark job jar   -> emr.spark.release.label (emr-spark-8.1.0, Spark 4.1.1 on Scala 2.13).
//                      Spark supplies Spark, Hadoop, and scala-library (scala213.runtime.version), so
//                      this jar bundles the Scala 3 library but not scala-library.
//
// Environment input surface: this build definition reads NO environment variables.
// Outside the build definition, the sbt launcher honours JAVA_HOME, JAVA_OPTS, and SBT_OPTS, and the
// docker CLI invoked by `dockerLocal` honours its own DOCKER_* variables. The git CLI that
// `dockerLocal` runs to read the image revision label gets an environment with every GIT_*
// variable removed and user and system git configuration disabled (see `gitOutput`), so no GIT_*
// variable and no user or system git setting changes that label. None of them changes which
// projects, dependencies, or tasks this build defines.
//
// Aliases: fmt, check, packageJobs, dockerLocal. `sbt check` is the repository definition of done.
// No secrets, no cloud endpoints, no deployment procedures.

import java.time.Instant
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import scala.sys.process.{Process, ProcessLogger}

// ---- Keys -------------------------------------------------------------------------------------

lazy val ledger =
  settingKey[Map[String, String]]("Versions read from project/dependency-ledger.properties.")
lazy val verifyLedger =
  taskKey[Unit]("Fails when a tool-required mirror disagrees with the dependency ledger.")
lazy val markTestRun =
  taskKey[File]("Writes .claude/.last-test-run, only after every project's tests have passed.")
lazy val dockerBuildLocal =
  taskKey[Unit]("Builds packaging/Dockerfile locally as scholarchain-services:local. No push.")
lazy val dockerStageExport = inputKey[Unit](
  "dockerStageExport <analyticsV1Dir> <sparkRunId> <confFile>: stages the minimum bounded export " +
    "and a non-secret config under target/docker-stage for the next dockerLocal."
)

// ---- Ledger -----------------------------------------------------------------------------------

def loadLedger(file: File): Map[String, String] = {
  if (!file.isFile) sys.error(s"Dependency ledger not found: $file")
  val props = new java.util.Properties
  val in = new java.io.FileInputStream(file)
  try props.load(in)
  finally in.close()
  import scala.collection.JavaConverters._
  props.stringPropertyNames.asScala.map(k => k -> props.getProperty(k).trim).toMap
}

// ---- Source revision for the services image ---------------------------------------------------

// Seconds one git call may run before it is killed and treated as failed (label `unknown`).
// 30 s: `git status --porcelain --untracked-files=all` on this repository was observed to take
// about 0.02 s, so 30 s leaves a wide margin for a cold disk or a large untracked tree, while a
// git that hangs (a stuck lock, an fsmonitor hook, a slow network file system) cannot stall the
// build for longer than 30 s per call (three calls per revision, two revisions per dockerLocal).
val GitTimeoutSeconds = 30L

// Runs git in `base` and returns its trimmed stdout, or None when git is not on PATH, exits
// non-zero (for example a source tree that is not a git work tree), or runs longer than
// GitTimeoutSeconds (it is then killed). stdin is closed and stderr is discarded.
// Environment: every GIT_* variable inherited from sbt is removed, so GIT_DIR, GIT_WORK_TREE,
// GIT_INDEX_FILE, GIT_OBJECT_DIRECTORY, GIT_COMMON_DIR, GIT_CONFIG_PARAMETERS, GIT_CONFIG_COUNT and
// the rest cannot point git at another repository, index, or configuration. Then
// GIT_CONFIG_GLOBAL=/dev/null and GIT_CONFIG_NOSYSTEM=1 disable user and system configuration
// (for example status.showUntrackedFiles=no or a global excludes file), so only the repository's
// own .git/config and .git/info/exclude apply. `--no-optional-locks` keeps `git status` from
// rewriting the index, so the read takes no lock another git process could contend for.
def gitOutput(base: File, args: String*): Option[String] = {
  val cmd = Seq("git", "--no-optional-locks", "-C", base.getAbsolutePath) ++ args
  val pb = new java.lang.ProcessBuilder(cmd: _*)
  val env = pb.environment()
  env.keySet.toArray(Array.empty[String]).filter(_.startsWith("GIT_")).foreach(k => env.remove(k))
  env.put("GIT_CONFIG_GLOBAL", "/dev/null")
  env.put("GIT_CONFIG_NOSYSTEM", "1")
  val outFile = java.io.File.createTempFile("scholarchain-git-", ".out")
  try {
    pb.redirectOutput(outFile)
    pb.redirectError(java.lang.ProcessBuilder.Redirect.DISCARD)
    val started =
      try Some(pb.start())
      catch { case _: java.io.IOException => None }
    started.flatMap { p =>
      p.getOutputStream.close()
      if (!p.waitFor(GitTimeoutSeconds, java.util.concurrent.TimeUnit.SECONDS)) {
        p.destroyForcibly()
        None
      } else if (p.exitValue() == 0) Some(IO.read(outFile).trim)
      else None
    }
  } finally {
    outFile.delete()
    ()
  }
}

// The value of the image label org.opencontainers.image.revision, which scripts/deploy.sh
// --skip-build compares with `git rev-parse HEAD`:
//   <40-hex SHA>        HEAD, when `git status --porcelain --untracked-files=all
//                       --ignore-submodules=none` reports nothing (tracked changes, every untracked
//                       file, and submodule changes; files ignored by .gitignore are not reported,
//                       and target/ is ignored), so the jar was built from exactly that commit;
//   <40-hex SHA>-dirty  HEAD plus uncommitted or untracked changes (local builds still work);
//   unknown             git is missing, times out, the tree is not a git work tree, `base` is not
//                       the top level of its work tree, or HEAD is not a 40-hex SHA.
// Neither of the last two can equal a 40-hex SHA, so deploy.sh --skip-build refuses them.
// The explicit --untracked-files=all and --ignore-submodules=none override the repository's own
// status.showUntrackedFiles and diff.ignoreSubmodules settings too.
def sourceRevision(base: File): String = {
  val Sha = "^[0-9a-f]{40}$".r
  val isTopLevel = gitOutput(base, "rev-parse", "--show-toplevel").exists { top =>
    new File(top).getCanonicalPath == base.getCanonicalPath
  }
  if (!isTopLevel) "unknown"
  else
    gitOutput(base, "rev-parse", "--verify", "HEAD") match {
      case Some(sha @ Sha()) =>
        gitOutput(
          base,
          "status",
          "--porcelain",
          "--untracked-files=all",
          "--ignore-submodules=none"
        ) match {
          case Some("") => sha
          case Some(_) => s"$sha-dirty"
          case None => "unknown"
        }
      case _ => "unknown"
    }
}

def ledgerValue(l: Map[String, String], key: String): String =
  l.get(key)
    .filter(_.nonEmpty)
    .getOrElse(sys.error(s"Key '$key' is missing from project/dependency-ledger.properties"))

lazy val L: Def.Initialize[String => String] = Def.setting {
  val l = (ThisBuild / ledger).value
  (key: String) => ledgerValue(l, key)
}

ThisBuild / ledger := loadLedger(
  (ThisBuild / baseDirectory).value / "project" / "dependency-ledger.properties"
)
ThisBuild / scalaVersion := L.value("scala3.version")
ThisBuild / organization := "scholarchain"

// Tests run one project at a time so their output and ordering are deterministic.
Global / concurrentRestrictions += Tags.limit(Tags.Test, 1)

// ---- Shared settings --------------------------------------------------------------------------

// JDK 17 module flags that Spark 4.1 (and Hadoop) need in a forked local-mode JVM. This mirrors
// org.apache.spark.launcher.JavaModuleOptions in spark-launcher_2.13 4.1.1, except
// -Dio.netty.handler.ssl.defaultEndpointVerificationAlgorithm=NONE, which relaxes TLS hostname
// checks and is not needed by local tests. Spark 4.1 needs Java 17.0.11 or later.
lazy val jdk17SparkOpens = Seq(
  "-XX:+IgnoreUnrecognizedVMOptions",
  "--add-modules=jdk.incubator.vector",
  "--add-opens=java.base/java.lang=ALL-UNNAMED",
  "--add-opens=java.base/java.lang.invoke=ALL-UNNAMED",
  "--add-opens=java.base/java.lang.reflect=ALL-UNNAMED",
  "--add-opens=java.base/java.io=ALL-UNNAMED",
  "--add-opens=java.base/java.net=ALL-UNNAMED",
  "--add-opens=java.base/java.nio=ALL-UNNAMED",
  "--add-opens=java.base/java.util=ALL-UNNAMED",
  "--add-opens=java.base/java.util.concurrent=ALL-UNNAMED",
  "--add-opens=java.base/java.util.concurrent.atomic=ALL-UNNAMED",
  "--add-opens=java.base/jdk.internal.ref=ALL-UNNAMED",
  "--add-opens=java.base/sun.nio.ch=ALL-UNNAMED",
  "--add-opens=java.base/sun.nio.cs=ALL-UNNAMED",
  "--add-opens=java.base/sun.security.action=ALL-UNNAMED",
  "--add-opens=java.base/sun.util.calendar=ALL-UNNAMED",
  "--add-opens=java.security.jgss/sun.security.krb5=ALL-UNNAMED",
  "--enable-native-access=ALL-UNNAMED",
  "-Djdk.reflect.useDirectMethodHandle=false",
  "-Dio.netty.tryReflectionSetAccessible=true",
  "-Dio.netty.allocator.type=pooled"
)

lazy val commonSettings = Seq(
  // Build output goes under the root target/, so no directory is created in another owner's tree.
  target := (ThisBuild / baseDirectory).value / "target" / "modules" / thisProject.value.id,
  scalacOptions ++= Seq(
    "-encoding",
    "utf8",
    "-java-output-version",
    L.value("java.release"),
    "-deprecation",
    "-feature",
    "-unchecked",
    "-Wunused:all",
    "-Wvalue-discard"
  ),
  javacOptions ++= Seq("--release", L.value("java.release"), "-encoding", "UTF-8"),
  libraryDependencies += "org.scalatest" %% "scalatest" % L.value("scalatest.version") % Test,
  Test / testOptions += Tests.Argument(TestFrameworks.ScalaTest, "-oD")
)

// Forked test JVM for Hadoop and Spark code: JDK 17 opens, fixed time zone and encoding, serial.
lazy val forkedJvmTests = Seq(
  Test / fork := true,
  Test / parallelExecution := false,
  Test / javaOptions ++= jdk17SparkOpens ++ Seq("-Duser.timezone=UTC", "-Dfile.encoding=UTF-8")
)

lazy val slf4jApi = Def.setting("org.slf4j" % "slf4j-api" % L.value("slf4j.version"))

// Hadoop client artifacts, supplied by the job runtime (EMR 7.13.0 for MapReduce, emr-spark-8.1.0
// for Spark): Provided, pinned to the ledger version.
lazy val hadoopProvided = Seq(
  libraryDependencies ++= Seq(
    "org.apache.hadoop" % "hadoop-client-api" % L.value("hadoop.version") % Provided,
    "org.apache.hadoop" % "hadoop-client-runtime" % L.value("hadoop.version") % Provided
  ),
  // Spark 4.1.1's POM declares the same Hadoop as the ledger today. The override keeps both job
  // modules on the ledger value if Spark's transitive Hadoop ever differs from it.
  dependencyOverrides ++= Seq(
    "org.apache.hadoop" % "hadoop-client-api" % L.value("hadoop.version"),
    "org.apache.hadoop" % "hadoop-client-runtime" % L.value("hadoop.version")
  )
)

// Exclusion and version floors for the storage layer's AWS SDK and Parquet dependencies.
// sbt scopes `excludeDependencies` and `dependencyOverrides` per project: they are NOT inherited
// through `dependsOn`. Observed on 2026-11-09 with these settings declared only in `storage`:
//   services/Runtime/fullClasspath        netty-nio-client 2.57.11 + netty-* 4.1.138.Final,
//                                         snappy-java 1.1.10.7, aircompressor 2.0.2
//   crossModuleTests/Test/fullClasspath   netty-nio-client 2.57.11 on a netty-* 4.2.7.Final
//                                         classpath, snappy-java 1.1.10.8, aircompressor 2.0.2
// So every project that inherits these artifacts repeats the settings. This corrects the
// expectation in reports/dependencies/phase-07-storage-aws-parquet.md section 2.4, which assumed
// the exclusion in `storage` alone would clear the other two classpaths.
lazy val storageDependencyPolicy = Seq(
  // The storage adapters are synchronous only, so the SDK's async implementation is never loaded.
  // Excluding it drops the Netty 4.1.138.Final stack that netty-nio-client pins, which would
  // otherwise meet Spark 4.1.1's 4.2.7.Final on the crossModuleTests classpath, and it keeps
  // netty-nio-client itself off a classpath carrying a Netty it was not built against.
  // Reconsider only together with a Netty alignment decision, never silently.
  excludeDependencies += ExclusionRule("software.amazon.awssdk", "netty-nio-client"),
  dependencyOverrides ++= Seq(
    // Security floors, not feature changes: parquet-hadoop's transitive snappy-java 1.1.10.7
    // (Spark's 1.1.10.8) and aircompressor 2.0.2 are inside the affected range of the advisories
    // in report section 5, and this code feeds object-storage bytes into those decompressors.
    "org.xerial.snappy" % "snappy-java" % L.value("snappy.java.version"),
    "io.airlift" % "aircompressor" % L.value("aircompressor.version"),
    // The SDK manages slf4j-api 1.7.36 and Parquet 1.7.33. Make the ledger value the decided one
    // rather than relying on sbt's latest-revision ordering (report section 2.3).
    "org.slf4j" % "slf4j-api" % L.value("slf4j.version")
  )
)

def jobAssembly(jarName: String) = Seq(
  assembly / assemblyJarName := jarName,
  assembly / assemblyMergeStrategy := {
    val previous = (assembly / assemblyMergeStrategy).value
    (path: String) =>
      path match {
        case "module-info.class" => MergeStrategy.discard
        case p if p.startsWith("META-INF/versions/") && p.endsWith("module-info.class") =>
          MergeStrategy.discard
        // Third-party license and notice files bundled by shading jars. sbt-assembly 2.5.0 renames
        // the names its Assembly.isLicenseFile recognises, but not decorated ones such as
        // META-INF/FastDoubleParser-LICENSE, which both org.apache.parquet:parquet-jackson 1.16.0
        // and software.amazon.awssdk:third-party-jackson-core 2.57.11 ship with different
        // contents. Observed on 2026-11-09: `services/assembly` failed with "Deduplicate found
        // different file contents ... entry target = META-INF/FastDoubleParser-LICENSE". Rename
        // keeps every notice, each tagged with its source jar, so no attribution is dropped.
        case p
            if p.startsWith("META-INF/") &&
              Seq("LICENSE", "NOTICE").exists(p.split('/').last.toUpperCase.contains) =>
          MergeStrategy.rename
        case other => previous(other)
      }
  }
)

// ---- Projects ---------------------------------------------------------------------------------

lazy val core = project
  .in(file("modules/core"))
  .settings(
    commonSettings,
    // Typesafe Config (HOCON) is Compile scope here, so every module that depends on core gets it.
    // Assembled jars concatenate reference.conf: sbt-assembly 2.5.0's defaultMergeStrategy maps
    // reference.conf, reference-overrides.conf, and application.conf to MergeStrategy.concat, and
    // jobAssembly delegates every non-module-info path to that default.
    libraryDependencies ++= Seq(
      "com.lihaoyi" %% "upickle" % L.value("upickle.version"),
      "com.typesafe" % "config" % L.value("typesafe.config.version")
    )
  )

lazy val hadoop = project
  .in(file("modules/hadoop"))
  .dependsOn(core % "compile->compile;test->test")
  .settings(
    commonSettings,
    hadoopProvided,
    forkedJvmTests,
    // Runs on EMR 7.13.0 MapReduce, which supplies Hadoop but no Scala runtime, so the Scala 3
    // and Scala 2.13 libraries stay in this jar.
    jobAssembly("scholarchain-hadoop-jobs.jar")
  )

lazy val entityResolution = project
  .in(file("modules/entity-resolution"))
  .dependsOn(core % "compile->compile;test->test")
  .settings(commonSettings)

lazy val sparkAnalytics = project
  .in(file("modules/spark"))
  .dependsOn(core % "compile->compile;test->test")
  .settings(
    commonSettings,
    hadoopProvided,
    forkedJvmTests,
    libraryDependencies +=
      ("org.apache.spark" %% "spark-sql" % L.value("spark.version") % Provided)
        .cross(CrossVersion.for3Use2_13),
    // Cross-version guard: Spark 4.1.1 brings scala-xml_2.13 and scalatest (Test) brings
    // scala-xml_3. Without this exclusion sbt fails with "conflicting cross-version suffixes".
    // Keep only Spark's _2.13 build, which Scala 3 consumes, so suffixes never mix.
    excludeDependencies += ExclusionRule("org.scala-lang.modules", "scala-xml_3"),
    jobAssembly("scholarchain-spark-jobs.jar"),
    // Runs on emr-spark-8.1.0, which supplies Spark, Hadoop, and scala-library 2.13
    // (scala213.runtime.version; verifyLedger enforces the upper bound). Only the Scala 3 library
    // is bundled.
    assembly / assemblyExcludedJars := (assembly / fullClasspath).value.filter(
      _.data.getName.startsWith("scala-library-")
    )
  )

// Storage adapters for S3, Neptune, DynamoDB, and S3 Vectors, plus a standalone Parquet reader for
// Spark output. Every artifact, scope, exclusion, and override below comes from
// reports/dependencies/phase-07-storage-aws-parquet.md section 6 (reasoning in 2.3, 2.4, 3.3, 5).
lazy val storage = project
  .in(file("modules/storage"))
  .dependsOn(core % "compile->compile;test->test")
  .settings(
    commonSettings,
    libraryDependencies ++= Seq(
      slf4jApi.value,
      // AWS SDK v2 low-level service clients, synchronous only. Deliberately NOT dynamodb-enhanced:
      // DynamoDB access is hand-written AttributeValue maps with explicit conditional writes.
      // No sync HTTP client artifact is declared either, because the awssdk "services" parent POM
      // already supplies apache5-client at Runtime scope (report section 2.4).
      "software.amazon.awssdk" % "s3" % L.value("awssdk.version"),
      "software.amazon.awssdk" % "dynamodb" % L.value("awssdk.version"),
      "software.amazon.awssdk" % "neptunedata" % L.value("awssdk.version"),
      "software.amazon.awssdk" % "s3vectors" % L.value("awssdk.version"),
      // Reads Spark's Parquet output directly, so storage needs no dependency on sparkAnalytics
      // (which the module boundaries in CLAUDE.md forbid). Pinned to the Parquet version the
      // ledger's Spark actually writes, so the pinned reader can read those files.
      "org.apache.parquet" % "parquet-hadoop" % L.value("parquet.version"),
      // parquet-hadoop declares its own Hadoop dependencies Provided, so it supplies none. Unlike
      // the hadoop and sparkAnalytics modules, storage is consumed by services, which runs in the
      // packaging/Dockerfile container, and nothing there supplies Hadoop. Provided would compile
      // and then fail at runtime on org.apache.hadoop.conf.Configuration (report section 3.3).
      "org.apache.hadoop" % "hadoop-client-api" % L.value("hadoop.version"),
      // The shaded third-party implementation half. Test extends Runtime, so storage's own
      // Parquet-reading tests see it with no second Test declaration (report section 3.3).
      "org.apache.hadoop" % "hadoop-client-runtime" % L.value("hadoop.version") % Runtime
    ),
    storageDependencyPolicy
  )

lazy val rag = project
  .in(file("modules/rag"))
  .dependsOn(core % "compile->compile;test->test")
  .settings(commonSettings, libraryDependencies += slf4jApi.value)

lazy val services = project
  .in(file("modules/services"))
  .dependsOn(
    core % "compile->compile;test->test",
    storage % "compile->compile;test->test",
    rag % "compile->compile;test->test"
  )
  .settings(
    commonSettings,
    libraryDependencies ++= Seq(
      slf4jApi.value,
      "ch.qos.logback" % "logback-classic" % L.value("logback.version") % Runtime,
      // storage declares this Runtime, and a Runtime-scope library dependency does NOT travel over
      // a `compile->compile` project dependency: observed on 2026-11-09 that
      // services/Runtime/fullClasspath held hadoop-client-api 3.4.2 but no hadoop-client-runtime.
      // services is the deployable, and the packaging/Dockerfile container supplies no Hadoop, so
      // without this line the fat jar ships Hadoop's API half with none of its implementation.
      "org.apache.hadoop" % "hadoop-client-runtime" % L.value("hadoop.version") % Runtime,
      // HTTP server: Apache Pekko HTTP on Pekko (reports/dependencies/phase-10-services-http.md
      // section 7). pekko-http declares pekko-stream Provided, so pekko-stream, and pekko-actor at
      // the same value, are declared here. Every Pekko jar ships a reference.conf; the assembly
      // concatenates them through sbt-assembly's default reference.conf rule (see core).
      "org.apache.pekko" %% "pekko-actor" % L.value("pekko.version"),
      "org.apache.pekko" %% "pekko-stream" % L.value("pekko.version"),
      "org.apache.pekko" %% "pekko-http" % L.value("pekko.http.version"),
      // In-process route tests. pekko-http-testkit declares both Pekko testkits Provided.
      "org.apache.pekko" %% "pekko-http-testkit" % L.value("pekko.http.version") % Test,
      "org.apache.pekko" %% "pekko-stream-testkit" % L.value("pekko.version") % Test,
      "org.apache.pekko" %% "pekko-testkit" % L.value("pekko.version") % Test
    ),
    // Inherited from storage's Compile dependencies, so this project needs the same exclusion and
    // the same security floors; see storageDependencyPolicy for the observed reason.
    storageDependencyPolicy,
    jobAssembly("scholarchain-services.jar"),
    // Explicit launcher. modules/services holds three main objects (Main, EmbedIndexMain,
    // SmokeMain); without this the jar manifest names whichever class sbt-assembly finds.
    assembly / mainClass := Some("scholarchain.services.Main")
  )

// Test-only project: cross-module contract, integration, end-to-end, and adversarial tests.
// Owned by test-engineer (tests/**). It has no production sources and is never published or packaged.
lazy val crossModuleTests = project
  .in(file("tests"))
  .dependsOn(
    Seq(core, hadoop, entityResolution, sparkAnalytics, storage, rag, services)
      .map(p => p % "test->compile;test->test"): _*
  )
  .settings(
    commonSettings,
    forkedJvmTests,
    // Cross-module integration tests invoke local Hadoop/Spark APIs. Those job dependencies are
    // Provided in production modules, so declare them directly in Test scope here; this project
    // has no production classes and is never published or packaged.
    libraryDependencies ++= Seq(
      "org.apache.hadoop" % "hadoop-client-api" % L.value("hadoop.version") % Test,
      "org.apache.hadoop" % "hadoop-client-runtime" % L.value("hadoop.version") % Test,
      ("org.apache.spark" %% "spark-sql" % L.value("spark.version") % Test)
        .cross(CrossVersion.for3Use2_13)
    ),
    excludeDependencies += ExclusionRule("org.scala-lang.modules", "scala-xml_3"),
    // This project inherits storage's AWS SDK and Parquet artifacts and also reads Parquet in its
    // own tests, and it is the one classpath where Spark's Netty 4.2.7.Final meets them. Without
    // these settings here it resolved snappy-java 1.1.10.8 and aircompressor 2.0.2, both
    // vulnerable, and kept netty-nio-client 2.57.11 against a Netty it was not built against.
    storageDependencyPolicy,
    Compile / unmanagedSourceDirectories := Nil,
    Compile / unmanagedResourceDirectories := Nil,
    Test / unmanagedSourceDirectories := Seq(
      "contracts",
      "integration",
      "end-to-end",
      "adversarial"
    )
      .map(baseDirectory.value / _),
    Test / unmanagedResourceDirectories := Seq(baseDirectory.value / "resources"),
    publish / skip := true,
    publishLocal / skip := true,
    Compile / packageBin / publishArtifact := false,
    Compile / packageDoc / publishArtifact := false,
    Compile / packageSrc / publishArtifact := false
  )

// Test-only project: dataset manifest, sample, and script validation tests.
// Owned by dataset-engineer (datasets/**). No Compile sources or resources; never published or packaged.
// Layout: Test sources in datasets/validation/src/test/scala, Test resources in
// datasets/validation/src/test/resources (sbt standard layout). Build output goes under the root
// target/ (commonSettings), so the build creates nothing under datasets/.
// It depends on core test->compile only, so validators may reuse core's manifest types. core
// depends on nothing in ScholarChain, so there is no cycle, and nothing depends on this project.
// Repository path: the Test JVM is forked and receives -Dscholarchain.repoRoot=<absolute path of
// the build root>. Tests resolve datasets/ files (manifest, samples, scripts) against that property,
// for example new java.io.File(sys.props("scholarchain.repoRoot"), "datasets/dataset-manifest.yaml"),
// and run `bash datasets/scripts/...` with that directory as the process working directory. The
// forked JVM's own working directory is sbt's default for a forked test (the project base,
// datasets/validation); tests must not rely on it.
lazy val datasetValidation = project
  .in(file("datasets/validation"))
  .dependsOn(core % "test->compile")
  .settings(
    commonSettings,
    libraryDependencies +=
      "org.snakeyaml" % "snakeyaml-engine" % L.value("snakeyaml.engine.version") % Test,
    Test / fork := true,
    Test / parallelExecution := false,
    Test / javaOptions ++= Seq(
      s"-Dscholarchain.repoRoot=${(ThisBuild / baseDirectory).value.getAbsolutePath}",
      "-Duser.timezone=UTC",
      "-Dfile.encoding=UTF-8"
    ),
    Compile / unmanagedSourceDirectories := Nil,
    Compile / unmanagedResourceDirectories := Nil,
    publish / skip := true,
    publishLocal / skip := true,
    Compile / packageBin / publishArtifact := false,
    Compile / packageDoc / publishArtifact := false,
    Compile / packageSrc / publishArtifact := false
  )

// The single list of projects: root aggregates it, and markTestRun derives its test sequence from it.
lazy val modules: Seq[ProjectReference] =
  Seq(
    core,
    hadoop,
    entityResolution,
    sparkAnalytics,
    storage,
    rag,
    services,
    crossModuleTests,
    datasetValidation
  )

lazy val root = project
  .in(file("."))
  .aggregate(modules: _*)
  .settings(
    name := "scholarchain",
    publish / skip := true,
    publishLocal / skip := true,
    Compile / unmanagedSourceDirectories := Nil,
    Compile / unmanagedResourceDirectories := Nil,
    Test / unmanagedSourceDirectories := Nil,
    Test / unmanagedResourceDirectories := Nil,
    assembly / aggregate := false,
    verifyLedger := {
      val log = streams.value.log
      val l = (ThisBuild / ledger).value
      val base = (ThisBuild / baseDirectory).value

      val buildProps = new java.util.Properties
      val bpIn = new java.io.FileInputStream(base / "project" / "build.properties")
      try buildProps.load(bpIn)
      finally bpIn.close()
      val sbtMirror = Option(buildProps.getProperty("sbt.version")).map(_.trim)

      val FmtVersion = """^\s*version\s*=\s*"?([^"\s]+)"?\s*$""".r
      val fmtMirror = IO.readLines(base / ".scalafmt.conf").collectFirst { case FmtVersion(v) =>
        v
      }

      val FromLine = """^\s*FROM\s+(\S+).*$""".r
      val fromLines = IO.readLines(base / "packaging" / "Dockerfile").collect { case FromLine(i) =>
        i
      }
      val imageMirror = if (fromLines.size == 1) fromLines.headOption else None

      val checks = Seq(
        ("project/build.properties sbt.version", ledgerValue(l, "sbt.version"), sbtMirror),
        ("running sbt version", ledgerValue(l, "sbt.version"), Some(sbtVersion.value)),
        (".scalafmt.conf version", ledgerValue(l, "scalafmt.version"), fmtMirror),
        (
          s"packaging/Dockerfile FROM (found ${fromLines.size} FROM line(s))",
          s"${ledgerValue(l, "container.base.image")}@${ledgerValue(l, "container.base.image.digest")}",
          imageMirror
        )
      )
      val mirrorFailures = checks.collect {
        case (what, expected, actual) if !actual.contains(expected) =>
          s"$what: expected '$expected' from the ledger, found '${actual.getOrElse("<none>")}'"
      }

      // Upper bound: the Scala 2.13 library is backward but not forward binary compatible, so the
      // spark job may not compile against a scala-library newer than the Spark runtime supplies.
      val runtimeScala213 = ledgerValue(l, "scala213.runtime.version")
      val sparkScalaLibs = (sparkAnalytics / Compile / dependencyClasspath).value
        .flatMap(_.get(moduleID.key))
        .filter(m => m.organization == "org.scala-lang" && m.name == "scala-library")
        .map(_.revision)
        .distinct
      def numeric(v: String): Seq[Int] =
        v.split("[.-]").toSeq.map(p => scala.util.Try(p.toInt).getOrElse(-1))
      def newer(a: String, b: String): Boolean = {
        val (x, y) = (numeric(a), numeric(b))
        val n = x.size max y.size
        val c = x.padTo(n, 0).zip(y.padTo(n, 0)).find { case (i, j) => i != j }
        c.exists { case (i, j) => i > j } || numeric(a).contains(-1) || numeric(b).contains(-1)
      }
      val boundWhat = "sparkAnalytics Compile scala-library <= ledger scala213.runtime.version"
      val boundFailures =
        if (sparkScalaLibs.isEmpty) Seq(s"$boundWhat: no scala-library resolved for sparkAnalytics")
        else
          sparkScalaLibs.filter(newer(_, runtimeScala213)).map { v =>
            s"$boundWhat: resolved '$v' is newer than '$runtimeScala213' from the ledger"
          }

      val failures = mirrorFailures ++ boundFailures
      if (failures.nonEmpty)
        sys.error(("verifyLedger FAILED:" +: failures).mkString("\n  "))
      checks.foreach { case (what, expected, _) => log.info(s"verifyLedger: $what = $expected") }
      log.info(
        s"verifyLedger: $boundWhat: resolved ${sparkScalaLibs.mkString(",")} <= $runtimeScala213"
      )
    },
    // markTestRun runs the full `Test / test` of every project in `modules`, in list order, one
    // after another, and only then writes the marker. The sequence is derived from `modules`, so a
    // project added there is tested here with no second list to maintain. Any failure stops the
    // chain before the write task runs. This is the only place `check` runs tests, so tests run
    // once per `check` and a standalone `sbt markTestRun` is as strict as `check`'s test step.
    markTestRun := Def
      .sequential(
        modules.map(p => (p / Test / test): Def.Initialize[Task[Unit]]),
        Def.task {
          val marker = (ThisBuild / baseDirectory).value / ".claude" / ".last-test-run"
          val now =
            DateTimeFormatter.ISO_INSTANT.format(Instant.now().truncatedTo(ChronoUnit.SECONDS))
          val lines = Seq(
            "# Written by sbt markTestRun after every project's tests passed. Never edit by hand.",
            s"utc=$now",
            s"sbt.version=${sbtVersion.value}",
            s"scala.version=${scalaVersion.value}",
            s"java.version=${sys.props.getOrElse("java.version", "unknown")}",
            s"projects=${modules.map(_.asInstanceOf[LocalProject].project).mkString(",")}"
          )
          IO.write(marker, lines.mkString("", "\n", "\n"))
          streams.value.log.info(s"markTestRun: wrote $marker")
          marker
        }
      )
      .value,
    // The revision is read twice: once in the outer body of this dynamic task, which runs before
    // the inner task's dependency `services / assembly` compiles and packages the sources, and once
    // after that assembly. If the two differ (an edit, a new untracked file, or a commit made while
    // the jar was built), the task fails and no image is built, so the label cannot name a state
    // the jar was not built from. The `dockerLocal` alias also runs `services/assembly` first; the
    // assembly inside this task runs again after the first read, so an edit made between the two
    // is compiled into the jar and changes the second read. Not detected: a change made and then
    // fully reverted between the two reads, and a change to a file .gitignore ignores.
    // Usage: sbt "dockerStageExport <abs path of the export's analytics/v1 dir> <spark run id>
    //   <config file under modules/services/container>" dockerLocal
    // All three inputs are explicit; nothing is read from an implicit path or an environment
    // variable. Without a prior stage, dockerLocal builds an image with no export and no config.
    dockerStageExport := {
      val args = Def.spaceDelimited("<analyticsV1Dir> <sparkRunId> <confFile>").parsed
      val log = streams.value.log
      val base = (ThisBuild / baseDirectory).value
      args match {
        case Seq(src, run, conf) =>
          stageExport(log, base, target.value / "docker-stage", new File(src), run, new File(conf))
        case _ =>
          sys.error("dockerStageExport needs exactly: <analyticsV1Dir> <sparkRunId> <confFile>")
      }
    },
    dockerBuildLocal := Def.taskDyn {
      val base = (ThisBuild / baseDirectory).value
      val revisionBefore = sourceRevision(base)
      Def.task {
        val log = streams.value.log
        val jar = (services / assembly).value
        val dockerfile = base / "packaging" / "Dockerfile"
        val context = target.value / "docker-context"
        val revision = sourceRevision(base)
        if (revision != revisionBefore)
          sys.error(
            s"dockerLocal: the source revision changed while the services jar was built " +
              s"('$revisionBefore' before services/assembly, '$revision' after). " +
              "Stop editing or committing, then run sbt dockerLocal again. No image was built."
          )
        dockerImage(log, dockerfile, context, jar, revision, target.value / "docker-stage")
      }
    }.value
  )

// ---- Bounded export staging for the services image ----------------------------------------------

// Output-table directories (OutputTable.dir in modules/core) that Main's AnalyticsExport.Tables
// reads: the 12 tables researcher-metrics, component, component-summary, community-membership,
// community-summary, cross-community-edge, bridge-measure, temporal-delta, coauthor-edge, node,
// researcher, authorship. Main reads no other table (edge, work, topic, institution, path-*,
// semantic-summary, temporal-summary, k-core-summary stay out) and the four _load manifests.
val ExportTableDirs = Seq(
  "researcher-metrics",
  "component",
  "component-summary",
  "community-membership",
  "community-summary",
  "cross-community-edge",
  "bridge-measure",
  "temporal-delta",
  "coauthor-edge",
  "node",
  "researcher",
  "authorship"
)
val ExportMaxBytes = 150L * 1024 * 1024
val ExportRunPattern = "run-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"

// Copies the minimum export of one Spark run, and a config, into `stage` (rebuilt each call).
// Layout in `stage`: export/<relative path under analyticsV1Dir>, config/scholarchain.conf, STAGED.txt.
def stageExport(log: Logger, base: File, stage: File, src: File, run: String, conf: File): Unit = {
  import java.nio.file.{Files, Path}
  import scala.collection.JavaConverters._
  // Delete the previous stage FIRST: any refusal below then leaves no usable stage, so dockerImage
  // can never bake a stale export after a failed stage run.
  IO.delete(stage)
  if (!run.matches(ExportRunPattern)) sys.error("dockerStageExport: the run id is not a run id")
  if (!src.isAbsolute || !src.isDirectory || !(src / "_load").isDirectory)
    sys.error("dockerStageExport: <analyticsV1Dir> must be an absolute directory holding _load")
  val containerDir = (base / "modules" / "services" / "container").getCanonicalFile
  val confFile = (if (conf.isAbsolute) conf else base / conf.getPath).getCanonicalFile
  if (
    confFile.getParentFile != containerDir || !confFile.getName.endsWith(
      ".conf"
    ) || !confFile.isFile
  )
    sys.error("dockerStageExport: <confFile> must be a .conf file in modules/services/container")
  val srcPath = src.getCanonicalFile.toPath
  val loadDirs = (src / "_load").listFiles
    .filter(_.isDirectory)
    .toSeq
    .map(_ / s"run=$run")
    .filter(_.isDirectory)
  if (loadDirs.size != 1)
    sys.error(
      s"dockerStageExport: expected one _load/graph=*/run=$run directory, found ${loadDirs.size}"
    )
  val manifest = IO.read(loadDirs.head / "s3-load-manifest.json")
  // Whole-path-segment match (as Main's UriPrefixMap): the prefix must be followed by '/', so
  // /a/v1 does not match /a/v10/.... Whitespace around ':' is tolerated (compact manifests).
  val uriKey = "\"uri\"\\s*:\\s*\""
  val uriCount = uriKey.r.findAllIn(manifest).size
  val underSrc = (uriKey + java.util.regex.Pattern.quote(srcPath.toString + "/")).r
    .findAllIn(manifest)
    .size
  if (uriCount == 0 || uriCount != underSrc)
    sys.error(
      s"dockerStageExport: the s3 manifest has $uriCount table uris, $underSrc under " +
        s"$srcPath; --uri-prefix-map needs every one under the export directory"
    )
  val export = stage / "export"
  IO.createDirectory(export)
  def keep(file: Path): Boolean = {
    val rel = srcPath.relativize(file)
    val segs = rel.iterator.asScala.map(_.toString).toVector
    // NOFOLLOW_LINKS: a symlink (file or directory) under the export is never followed or copied.
    Files.isRegularFile(file, java.nio.file.LinkOption.NOFOLLOW_LINKS) && (
      (segs.headOption.contains("_load") && segs.contains(s"run=$run")) ||
        (segs.headOption.exists(ExportTableDirs.contains) && segs.contains(s"run=$run"))
    )
  }
  val files = Files.walk(srcPath).iterator.asScala.filter(keep).toVector
  files.foreach(f => IO.copyFile(f.toFile, export / srcPath.relativize(f).toString))
  val bytes = files.map(f => Files.size(f)).sum
  if (bytes > ExportMaxBytes)
    sys.error(
      s"dockerStageExport: the minimum export is $bytes bytes, over the $ExportMaxBytes limit"
    )
  IO.copyFile(confFile, stage / "config" / "scholarchain.conf")
  val graphDir = loadDirs.head.getParentFile.getName
  IO.write(
    stage / "STAGED.txt",
    Seq(
      s"source=$srcPath",
      s"sparkRunId=$run",
      s"config=${confFile.getName}",
      s"files=${files.size}",
      s"bytes=$bytes",
      "args=--export-dir /app/export/_load/" + graphDir + s"/run=$run --spark-run $run " +
        s"--uri-prefix-map $srcPath=/app/export"
    ).mkString("", "\n", "\n")
  )
  log.info(s"dockerStageExport: staged ${files.size} files, $bytes bytes, run $run, into $stage")
}

// Builds the services image from `jar` with the revision label `revision`. Used by dockerBuildLocal.
def dockerImage(
    log: Logger,
    dockerfile: File,
    context: File,
    jar: File,
    revision: String,
    stage: File
): Unit = {
  val dockerAvailable =
    try Process(Seq("docker", "info")).!(ProcessLogger(_ => (), _ => ())) == 0
    catch { case _: java.io.IOException => false }
  if (!dockerAvailable)
    sys.error(
      "dockerLocal: docker is not available ('docker info' failed or docker is not on PATH). " +
        "Start Docker and retry. No image was built."
    )
  IO.delete(context)
  IO.createDirectory(context)
  IO.copyFile(jar, context / "scholarchain-services.jar")
  // The staged export and config (dockerStageExport), or an empty placeholder when none is staged.
  IO.createDirectory(context / "export")
  IO.createDirectory(context / "config")
  IO.write(context / "export" / ".keep", "")
  IO.write(context / "config" / ".keep", "")
  if ((stage / "STAGED.txt").isFile) {
    IO.copyDirectory(stage / "export", context / "export")
    IO.copyDirectory(stage / "config", context / "config")
    IO.copyFile(stage / "STAGED.txt", context / "export" / "STAGED.txt")
    // The log names the run id and file count only: the host source path contains the OS user name.
    // STAGED.txt inside the image may still record that path (source= and the uri-prefix-map arg).
    val staged = IO.readLines(stage / "STAGED.txt")
    def field(k: String) = staged.collectFirst {
      case l if l.startsWith(k + "=") => l.drop(k.length + 1)
    }
    log.info(
      s"dockerLocal: baking the staged export: run ${field("sparkRunId").getOrElse("?")}, " +
        s"${field("files").getOrElse("?")} files"
    )
  } else log.info("dockerLocal: no staged export; the image carries none (mount one at run time).")
  if (revision == "unknown")
    log.warn(
      "dockerLocal: git or the repository is unavailable; the image revision label is " +
        "'unknown', so scripts/deploy.sh --skip-build will refuse this image."
    )
  else if (revision.endsWith("-dirty"))
    log.warn(
      "dockerLocal: the work tree has uncommitted or untracked changes; the image revision " +
        s"label is '$revision', so scripts/deploy.sh --skip-build will refuse this image."
    )
  val cmd = Seq(
    "docker",
    "build",
    "--file",
    dockerfile.getAbsolutePath,
    "--build-arg",
    s"SOURCE_REVISION=$revision",
    "--tag",
    "scholarchain-services:local",
    context.getAbsolutePath
  )
  log.info(s"dockerLocal: ${cmd.mkString(" ")}")
  val exit = Process(cmd).!(ProcessLogger(log.info(_), log.info(_)))
  if (exit != 0) sys.error(s"dockerLocal: docker build failed with exit code $exit")
  log.info(
    "dockerLocal: built scholarchain-services:local, org.opencontainers.image.revision=" +
      s"$revision (local only, not pushed)"
  )
}

// ---- Aliases ----------------------------------------------------------------------------------

addCommandAlias("fmt", "; scalafmtAll; scalafmtSbt")
// `check` runs the tests through markTestRun (full `Test / test` of every project, then the marker),
// so tests run once and the marker is written only after all of them pass.
addCommandAlias(
  "check",
  "; scalafmtCheckAll; scalafmtSbtCheck; verifyLedger; compile; Test/compile; markTestRun"
)
addCommandAlias("packageJobs", "; hadoop/assembly; sparkAnalytics/assembly")
addCommandAlias("dockerLocal", "; services/assembly; dockerBuildLocal")
