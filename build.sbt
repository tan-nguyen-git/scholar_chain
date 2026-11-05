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
// docker CLI invoked by `dockerLocal` honours its own DOCKER_* variables. None of them changes
// which projects, dependencies, or tasks this build defines.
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

def jobAssembly(jarName: String) = Seq(
  assembly / assemblyJarName := jarName,
  assembly / assemblyMergeStrategy := {
    val previous = (assembly / assemblyMergeStrategy).value
    (path: String) =>
      path match {
        case "module-info.class" => MergeStrategy.discard
        case p if p.startsWith("META-INF/versions/") && p.endsWith("module-info.class") =>
          MergeStrategy.discard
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

lazy val storage = project
  .in(file("modules/storage"))
  .dependsOn(core % "compile->compile;test->test")
  .settings(commonSettings, libraryDependencies += slf4jApi.value)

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
      "ch.qos.logback" % "logback-classic" % L.value("logback.version") % Runtime
    ),
    jobAssembly("scholarchain-services.jar")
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
    dockerBuildLocal := {
      val log = streams.value.log
      val jar = (services / assembly).value
      val base = (ThisBuild / baseDirectory).value
      val dockerfile = base / "packaging" / "Dockerfile"
      val context = target.value / "docker-context"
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
      val cmd = Seq(
        "docker",
        "build",
        "--file",
        dockerfile.getAbsolutePath,
        "--tag",
        "scholarchain-services:local",
        context.getAbsolutePath
      )
      log.info(s"dockerLocal: ${cmd.mkString(" ")}")
      val exit = Process(cmd).!(ProcessLogger(log.info(_), log.info(_)))
      if (exit != 0) sys.error(s"dockerLocal: docker build failed with exit code $exit")
      log.info("dockerLocal: built scholarchain-services:local (local only, not pushed)")
    }
  )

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
