package scholarchain.hadoop.testkit

import java.io.{BufferedReader, InputStreamReader}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path as NioPath, Paths}
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

import scala.collection.mutable
import scala.jdk.CollectionConverters.*

import scholarchain.hadoop.common.{Emitter, RunConfig}

/** Test helpers: capturing emitter, run configs, temp dirs, reading gzip job output. */
object Fx {
  val RunId = "run-12345678-1234-4123-8123-123456789abc"

  /** Repository root; forked tests run in modules/hadoop. */
  val repo: NioPath = Paths.get("..", "..").toAbsolutePath.normalize
  val samples: NioPath = repo.resolve("datasets/samples")

  def cfg(
      datasetId: String = "dblp",
      version: String = "2026-11-01",
      partitions: Int = 3,
      large: Int = 30,
      max: Int = 500,
      sources: Vector[String] = Vector("DBLP")
  ): RunConfig =
    RunConfig(
      datasetId,
      version,
      RunId,
      Some("test-code"),
      "1.0.0",
      "exact-v1",
      large,
      max,
      partitions,
      sources,
      Some(samples.toString),
      datasetId,
      version
    )

  final class Capture extends Emitter {
    val out = mutable.ArrayBuffer.empty[(String, String, String)]
    val counts = mutable.Map.empty[String, Long].withDefaultValue(0L)
    override def emit(output: String, key: String, value: String): Unit =
      out += ((output, key, value))
    override def count(name: String, n: Long): Unit = counts(name) = counts(name) + n
    def values(output: String): Vector[String] = out.filter(_._1 == output).map(_._3).toVector
    def rows(output: String): Vector[(String, String)] =
      out.filter(_._1 == output).map(r => r._2 -> r._3).toVector
  }

  def tempDir(prefix: String): NioPath = Files.createTempDirectory(prefix)

  def deleteTree(p: NioPath): Unit =
    if (Files.exists(p)) {
      val s = Files.walk(p)
      try s.iterator().asScala.toVector.reverse.foreach(Files.delete)
      finally s.close()
    }

  def gzLines(file: NioPath): Vector[String] = {
    val r = new BufferedReader(
      new InputStreamReader(new GZIPInputStream(Files.newInputStream(file)), UTF_8)
    )
    try Iterator.continually(r.readLine()).takeWhile(_ != null).toVector
    finally r.close()
  }

  /** All part files below `dir`, sorted by relative path. */
  def parts(dir: NioPath, glob: String = ".gz"): Vector[NioPath] = {
    if (!Files.exists(dir)) Vector.empty
    else {
      val s = Files.walk(dir)
      try
        s.iterator()
          .asScala
          .filter(p => Files.isRegularFile(p) && p.getFileName.toString.endsWith(glob))
          .toVector
          .sortBy(p => dir.relativize(p).toString)
      finally s.close()
    }
  }

  /** Decompressed lines of every `.gz` below `dir`, in file order then line order. */
  def lines(dir: NioPath): Vector[String] = parts(dir).flatMap(gzLines)

  def sha256(bytes: Array[Byte]): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).map(b => f"${b & 0xff}%02x").mkString

  /** SHA-256 over the relative names and raw bytes of all `.gz` files below `dir`. */
  def rawChecksum(dir: NioPath): String = {
    val md = MessageDigest.getInstance("SHA-256")
    parts(dir).foreach { p =>
      md.update(dir.relativize(p).toString.getBytes(UTF_8))
      md.update(Files.readAllBytes(p))
    }
    md.digest().map(b => f"${b & 0xff}%02x").mkString
  }

  /** SHA-256 over the sorted decompressed lines of all `.gz` below `dir` (logical content). */
  def logicalChecksum(dir: NioPath): String =
    sha256(lines(dir).sorted.mkString("\n").getBytes(UTF_8))
}
