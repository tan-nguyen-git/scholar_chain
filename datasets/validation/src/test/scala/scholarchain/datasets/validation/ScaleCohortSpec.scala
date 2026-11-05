package scholarchain.datasets.validation

import java.io.BufferedReader
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Files
import java.util.zip.GZIPInputStream

import scala.jdk.CollectionConverters.*

import org.scalatest.funsuite.AnyFunSuite

class ScaleCohortSpec extends AnyFunSuite {
  private val dir = Repo.path("datasets/scale-cohorts/dblp-2026-11-01")
  private val expected = Vector(
    "source-prefix-25m.gz" -> "fdfcc5608b44a6138b1def1bd4dfcbdc86fb0230dee8f3f7911957f8968cb126",
    "dblp-1000.jsonl.gz" -> "9c7c7153586c4e51cdf5f16059909d3494601742287a8847dda67ed2ca954fde",
    "dblp-10000.jsonl.gz" -> "9fd61f95ddc2b15c0504b4eef5ecab8cbf1a935f43f36785449e0f386c5438f1",
    "dblp-50000.jsonl.gz" -> "b90612028f006bd4e7534365d2eeb3fd9e8ca9db45f3038b58172a79d213ee68"
  )

  private def lines(name: String): Vector[String] = {
    val reader = new BufferedReader(
      new java.io.InputStreamReader(
        new GZIPInputStream(Files.newInputStream(dir.resolve(name))),
        UTF_8
      )
    )
    try Iterator.continually(reader.readLine()).takeWhile(_ != null).toVector
    finally reader.close()
  }

  test("scale-cohort source and derived files match their pinned SHA-256 values") {
    val recorded = Files.readAllLines(dir.resolve("checksums.sha256"), UTF_8).asScala.toVector
    val parsed = recorded.map { line =>
      val parts = line.split("  ", 2)
      assert(parts.length == 2, line)
      parts(1) -> parts(0)
    }
    assert(parsed == expected)
    expected.foreach { (name, sha) => assert(Hash.sha256(dir.resolve(name)) == sha, name) }
    assert(Files.size(dir.resolve("source-prefix-25m.gz")) == 25L * 1024 * 1024)
  }

  test(
    "scale cohorts are deterministic nested DOI-bearing multi-author records with measured counts"
  ) {
    val one = lines("dblp-1000.jsonl.gz")
    val ten = lines("dblp-10000.jsonl.gz")
    val fifty = lines("dblp-50000.jsonl.gz")
    assert(one.size == 1000 && ten.size == 10000 && fifty.size == 50000)
    assert(ten.take(1000) == one)
    assert(fifty.take(10000) == ten)

    val expectations = Vector(
      (one, 2402, 1996, 176),
      (ten, 28941, 38938, 5533),
      (fifty, 195000, 413585, 39022)
    )
    expectations.foreach { (rows, authorCount, pairCount, orcidCount) =>
      val records = rows.map(row => ujson.read(row))
      val authors = records.map(_("authors").arr.size)
      assert(records.forall(r => r("doi").str.startsWith("10.")))
      assert(authors.forall(_ >= 2))
      assert(records.map(_("dblp_key").str).distinct.size == rows.size)
      assert(records.map(_("doi").str).distinct.size == rows.size)
      assert(authors.sum == authorCount)
      assert(authors.map(n => n * (n - 1) / 2).sum == pairCount)
      assert(records.flatMap(_("authors").arr).count(a => a("orcid") != ujson.Null) == orcidCount)
    }
  }
}
