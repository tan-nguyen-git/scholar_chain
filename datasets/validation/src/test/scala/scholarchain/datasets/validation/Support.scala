package scholarchain.datasets.validation

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path, Paths}
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

import scala.jdk.CollectionConverters.*

import org.snakeyaml.engine.v2.api.{Load, LoadSettings}

/** Repository paths. Tests never rely on the forked JVM's working directory. */
object Repo {
  lazy val root: Path = {
    val p = sys.props
      .get("scholarchain.repoRoot")
      .getOrElse(sys.error("JVM system property scholarchain.repoRoot is not set"))
    val path = Paths.get(p).toAbsolutePath.normalize
    require(Files.isRegularFile(path.resolve("build.sbt")), s"repoRoot $path has no build.sbt")
    path
  }

  def path(rel: String): Path = root.resolve(rel)

  def read(rel: String): String = new String(Files.readAllBytes(path(rel)), UTF_8)

  val DatasetIds: Vector[String] = Vector("dblp", "openalex", "orcid", "crossref")

  val Scripts: Vector[String] = DatasetIds.map(d => s"datasets/scripts/fetch-$d-sample.sh")

  val SampleMetadataFiles: Set[String] = Set("checksums.sha256", "sources.tsv", "SAMPLES.md")

  /** Same cap as SC_MAX_SAMPLE_FILE_BYTES in datasets/scripts/lib/sample-common.sh. */
  val MaxSampleFileBytes: Long = 524288L

  /** Total cap over all sample files (work order: under about 2 MB). */
  val MaxTotalSampleBytes: Long = 2000000L
}

object Hash {
  def sha256(p: Path): String = sha256(Files.readAllBytes(p))

  def sha256(bytes: Array[Byte]): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).map(b => f"${b & 0xff}%02x").mkString
}

/** YAML 1.2 loading through snakeyaml-engine, converted to Scala collections. */
object Yaml {
  def load(text: String): Any =
    toScala(new Load(LoadSettings.builder().build()).loadFromString(text))

  def toScala(v: Any): Any = v match {
    case m: java.util.Map[?, ?] =>
      m.asScala.toVector.map((k, x) => String.valueOf(k) -> toScala(x)).toMap
    case l: java.util.List[?] => l.asScala.toVector.map(toScala)
    case other => other
  }
}

/** Typed access into the parsed manifest. */
object Manifest {
  type Obj = Map[String, Any]

  lazy val text: String = Repo.read("datasets/dataset-manifest.yaml")

  lazy val root: Obj = Yaml.load(text) match {
    case m: Map[?, ?] => m.asInstanceOf[Obj]
    case other => sys.error(s"manifest root is not a mapping: $other")
  }

  lazy val datasets: Map[String, Obj] = root.get("datasets") match {
    case Some(m: Map[?, ?]) =>
      m.asInstanceOf[Map[String, Any]].map {
        case (k, v: Map[?, ?]) => k -> v.asInstanceOf[Obj]
        case (k, v) => sys.error(s"dataset $k is not a mapping: $v")
      }
    case other => sys.error(s"manifest has no datasets mapping: $other")
  }

  def get(o: Obj, dotted: String): Option[Any] =
    dotted.split('.').foldLeft(Option[Any](o)) {
      case (Some(m: Map[?, ?]), k) => m.asInstanceOf[Obj].get(k)
      case _ => None
    }

  def str(o: Obj, dotted: String): String = get(o, dotted) match {
    case Some(s: String) => s
    case other => sys.error(s"$dotted is not a string: $other")
  }

  def strings(o: Obj, dotted: String): Vector[String] = get(o, dotted) match {
    case Some(v: Vector[?]) => v.map(String.valueOf)
    case other => sys.error(s"$dotted is not a list: $other")
  }

  def long(o: Obj, dotted: String): Long = get(o, dotted) match {
    case Some(n: java.lang.Number) => n.longValue
    case other => sys.error(s"$dotted is not a number: $other")
  }

  /** Every (dotted path, leaf value) pair under a node. */
  def leaves(v: Any, prefix: String = ""): Vector[(String, Any)] = v match {
    case m: Map[?, ?] =>
      m.asInstanceOf[Obj]
        .toVector
        .flatMap((k, x) => leaves(x, if (prefix.isEmpty) k else s"$prefix.$k"))
    case l: Vector[?] => l.zipWithIndex.flatMap((x, i) => leaves(x, s"$prefix[$i]"))
    case other => Vector(prefix -> other)
  }
}

/** One sample directory: its checksum manifest, sources table and files. */
final case class SampleDir(dataset: String) {
  val dir: Path = Repo.path(s"datasets/samples/$dataset")

  lazy val checksums: Vector[(String, String)] = {
    val line = "^([0-9a-f]{64})  ([A-Za-z0-9._-]+)$".r
    Files.readAllLines(dir.resolve("checksums.sha256"), UTF_8).asScala.toVector.map {
      case line(sha, name) => name -> sha
      case other => sys.error(s"$dataset/checksums.sha256: malformed line '$other'")
    }
  }

  lazy val sourcesHeader: String =
    Files.readAllLines(dir.resolve("sources.tsv"), UTF_8).asScala.head

  lazy val sources: Vector[Vector[String]] =
    Files
      .readAllLines(dir.resolve("sources.tsv"), UTF_8)
      .asScala
      .toVector
      .drop(1)
      .map(
        _.split("\t", -1).toVector
      )

  def files: Vector[Path] =
    Files.list(dir).iterator.asScala.toVector.filter(Files.isRegularFile(_)).sortBy(_.toString)

  def sampleFiles: Vector[Path] =
    files.filterNot(p => Repo.SampleMetadataFiles.contains(p.getFileName.toString))
}

/** Runs a datasets script with no network: SCHOLARCHAIN_FORBID_NETWORK=1 and curl/wget stubs. */
object ScriptRunner {
  final case class Result(exit: Int, out: String, err: String, networkAttempted: Boolean)

  def run(
      script: String,
      args: Seq[String],
      samplesRoot: Option[Path] = None
  ): Result = {
    val work = Files.createTempDirectory("scholarchain-script-test")
    try {
      val stubs = Files.createDirectory(work.resolve("stub-bin"))
      val marker = work.resolve("network-attempted")
      for (tool <- Seq("curl", "wget")) {
        val stub = stubs.resolve(tool)
        Files.writeString(stub, "#!/bin/sh\ntouch \"$SC_TEST_MARKER\"\nexit 99\n")
        stub.toFile.setExecutable(true)
      }
      val tmp = Files.createDirectory(work.resolve("tmp"))
      val pb = new ProcessBuilder((Seq("bash", script) ++ args).asJava)
      pb.directory(Repo.root.toFile)
      val env = pb.environment()
      env.remove("SCHOLARCHAIN_CONTACT_MAILTO")
      env.remove("SCHOLARCHAIN_SAMPLES_ROOT")
      env.put("SCHOLARCHAIN_FORBID_NETWORK", "1")
      env.put("SC_TEST_MARKER", marker.toString)
      env.put("PATH", s"$stubs:${Option(env.get("PATH")).getOrElse("/usr/bin:/bin")}")
      env.put("TMPDIR", tmp.toString)
      samplesRoot.foreach(r => env.put("SCHOLARCHAIN_SAMPLES_ROOT", r.toString))
      val outFile = work.resolve("stdout")
      val errFile = work.resolve("stderr")
      pb.redirectOutput(outFile.toFile)
      pb.redirectError(errFile.toFile)
      val proc = pb.start()
      if (!proc.waitFor(120, TimeUnit.SECONDS)) {
        proc.destroyForcibly()
        sys.error(s"$script ${args.mkString(" ")} timed out")
      }
      Result(
        proc.exitValue,
        Files.readString(outFile),
        Files.readString(errFile),
        Files.exists(marker)
      )
    } finally deleteTree(work)
  }

  /** Copies datasets/samples/<dataset> into a fresh temporary samples root. */
  def copySamples(dataset: String): Path = {
    val root = Files.createTempDirectory("scholarchain-samples-copy")
    val target = Files.createDirectory(root.resolve(dataset))
    SampleDir(dataset).files.foreach(f => Files.copy(f, target.resolve(f.getFileName)))
    root
  }

  def deleteTree(p: Path): Unit =
    if (Files.exists(p)) {
      val all = Files.walk(p).iterator.asScala.toVector.sortBy(-_.getNameCount)
      all.foreach(Files.deleteIfExists)
    }
}

/**
 * The ORCID profile JSON files are git-ignored (see .gitignore, orcid json entry); only
 * checksums.sha256 is tracked. A fresh clone therefore lacks them. Only those files, named by the
 * tracked checksum list, may turn a test into a cancel. Every other dataset stays a hard assert.
 */
object IgnoredOrcid {

  /** ORCID files named in the tracked checksums.sha256 that are absent on this machine. */
  def missing: Vector[Path] = {
    val sd = SampleDir("orcid")
    sd.checksums.map((n, _) => sd.dir.resolve(n)).filterNot(Files.isRegularFile(_))
  }

  def absent: Boolean = missing.nonEmpty

  /**
   * Datasets whose files can be checked here: all of them, minus ORCID when its files are absent.
   */
  def checkable(ids: Vector[String]): Vector[String] =
    if (absent) ids.filterNot(_ == "orcid") else ids

  /** Cancels the running test when the ignored ORCID files are absent. */
  def assumePresent(): Unit =
    org.scalatest.Assertions.assume(
      missing.isEmpty,
      "the git-ignored ORCID sample files are absent on this machine (checksums.sha256 is " +
        s"tracked, the files are not): ${missing.mkString(", ")}; ORCID checks NOT run"
    )
}
