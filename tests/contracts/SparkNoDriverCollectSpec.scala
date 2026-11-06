package scholarchain.contracts

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}

import scala.jdk.CollectionConverters.*
import scala.util.matching.Regex

import org.scalatest.funsuite.AnyFunSuite
import scholarchain.adversarial.AdvSupport
import scholarchain.core.model.InvariantFailure
import scholarchain.spark.{AnalyticsConfig, AnalyticsRun, ExportLocation}

/**
 * Static guard over `modules/spark/src/main`: a Spark action that returns data to the driver
 * (`collect()`, `collectAsList`, `toLocalIterator`, `toPandas`, `take`, `head`, `first`, `show`,
 * ...) may appear only where the allow-list names the file, the exact call shape, how many calls,
 * and the bound on the rows returned. Any other call fails this test, so a new driver-side action
 * in Spark code needs a reviewed allow-list entry here (owner: test-engineer).
 *
 * The allow-list started from the table in the spark-engineer report 10 and was re-derived by grep
 * against the sources. A runtime counterpart (which actions a real run issues and the shape of
 * their plans) is in `AdversarialSparkInputSpec`.
 *
 * Limits of a static check, stated: it is text based. It cannot see a collect hidden behind a
 * helper defined elsewhere, a `.rdd.collect` rebuilt through another name, or a bound that holds
 * only by convention. The `trusted` flag marks an entry of that last kind; no entry carries it at
 * present, because every bound below is a literal limit, a one-row aggregate, a group key set, or
 * (for `AnalyticsRun.boundedLabels`) a guard the code enforces and the constants test re-checks.
 */
final class SparkNoDriverCollectSpec extends AnyFunSuite {
  private val root: Path =
    AdvSupport.repo.resolve("modules/spark/src/main/scala/scholarchain/spark")

  /** Driver-bound or driver-sized calls. `top(` and `tail(` are included for RDD/Dataset use. */
  private val Calls: Regex =
    ("""\.(collect|collectAsList|toLocalIterator|toPandas|takeAsList|takeSample|takeOrdered|take|""" +
      """head|first|tail|top|show|countByValue|countByKey|collectAsMap)\b\s*(\(\s*\)|\([^()]*\)|\()""").r

  /**
   * One permitted call shape. `shape` is matched against the call plus the 110 normalised
   * characters before it.
   */
  private final case class Allowed(
      file: String,
      shape: Regex,
      maxCount: Int,
      bound: String,
      trusted: Boolean = false
  )

  private val Limit20 = """\.limit\((20|Examples)\)\s*\.collect\(\)$""".r
  private val GroupCount =
    """\.groupBy\((\"[A-Za-z_]+\"|windowCol)\)\s*\.count\(\)\s*\.collect\(\)$""".r

  private val allowList: Vector[Allowed] = Vector(
    // ---- constant limit of 20 (InvariantFailure.MaxExamples / Examples) -----------------------------
    Allowed("CanonicalTables.scala", Limit20, 9, "limit(20)"),
    Allowed("CoauthorGraphBuilder.scala", Limit20, 10, "limit(20)"),
    Allowed("AnalyticsRun.scala", Limit20, 4, "limit(20)"),
    Allowed("CollaborationMetrics.scala", Limit20, 1, "limit(20)"),
    Allowed("PathJobs.scala", Limit20, 1, "limit(20)"),
    Allowed("ExportReader.scala", Limit20, 1, "limit(Examples), Examples = 20"),
    Allowed(
      "OutputWriter.scala",
      """\.limit\(remaining\)\s*\.collect\(\)$""".r,
      1,
      "limit(remaining), remaining starts at cfg.auditSampleSize (default 25) per table"
    ),
    // ---- one aggregate row ----------------------------------------------------------------------------
    Allowed("AnalyticsRun.scala", """\.agg\(sum\(c\)\)\s*\.head\(\)$""".r, 1, "one aggregate row"),
    Allowed(
      "CollaborationMetrics.scala",
      """\.agg\(sum\(\"mentions\"\)\)\s*\.head\(\)$""".r,
      1,
      "one aggregate row"
    ),
    // ---- grouped counts: one row per group key ---------------------------------------------------------
    Allowed(
      "AnalyticsRun.scala",
      GroupCount,
      4,
      "rows = distinct status (<= 3), kind (<= 5), window ids (config)"
    ),
    Allowed(
      "ExportReader.scala",
      GroupCount,
      1,
      "rows = part files read, declared by the export manifest"
    ),
    Allowed(
      "AnalyticsRun.scala",
      """temporalSummary\s*\.collect\(\)$""".r,
      1,
      "one row per comparable window pair; bounded by the configured windows"
    ),
    // ---- distinct values of one column: bounded in code by a preceding count check -----------------------
    Allowed(
      "AnalyticsRun.scala",
      """\.distinct\(\)\s*\.collect\(\)$""".r,
      1,
      "distinct identity-policy / ER run-id / pair-policy labels; guarded by a preceding count " +
        "check, at most AnalyticsRun.MaxLabels = 8 rows"
    ),
    // ---- the standalone report CLI, not part of AnalyticsRun --------------------------------------------
    Allowed(
      "RunReport.scala",
      """\.orderBy\(\"w\"\)\s*\.collect\(\)$""".r,
      1,
      "one row per window of a manifest"
    ),
    // ---- Scala string / collection take, not a Dataset action ------------------------------------------
    Allowed("ExportReader.scala", """reason\.take\(300\)$""".r, 1, "string prefix"),
    Allowed("OutputWriter.scala", """reason\.take\(200\)$""".r, 1, "string prefix"),
    Allowed("RunSupport.scala", """reason\.take\(500\)$""".r, 1, "string prefix"),
    Allowed(
      "RunSupport.scala",
      """examples\.take\(InvariantFailure\.MaxExamples\)$""".r,
      1,
      "Scala Seq, capped at 20"
    )
  )

  /** Every driver-bound call in `text` with its normalised context and line number. */
  private def callsIn(text: String): Vector[(Int, String)] =
    Calls.findAllMatchIn(text).toVector.map { m =>
      val line = text.substring(0, m.start).count(_ == '\n') + 1
      val before = text.substring(math.max(0, m.start - 400), m.start).replaceAll("\\s+", " ")
      val call = text.substring(m.start, m.end).replaceAll("\\s+", "")
      // statement context: the 110 characters before the call, whitespace collapsed, then the call itself
      (line, before.takeRight(110) + call)
    }

  private def sparkSources: Vector[Path] = {
    val s = Files.walk(root)
    try s.iterator().asScala.filter(_.toString.endsWith(".scala")).toVector.sortBy(_.toString)
    finally s.close()
  }

  /** Calls in `text` that no allow-list entry covers, honouring each entry's maximum count. */
  private def unexplained(file: String, text: String, list: Vector[Allowed]): Vector[String] = {
    val used = scala.collection.mutable.Map.empty[Allowed, Int].withDefaultValue(0)
    callsIn(text).flatMap { (line, ctx) =>
      val ok =
        list.find(a => a.file == file && a.shape.findFirstIn(ctx).isDefined && used(a) < a.maxCount)
      ok.foreach(a => used(a) += 1)
      if (ok.isDefined) None else Some(s"$file:$line  ${ctx.takeRight(100)}")
    }
  }

  test("no driver-bound Spark action in modules/spark/src/main outside the allow-list") {
    val files = sparkSources
    assert(files.size >= 14, s"expected the Spark main sources, found ${files.size}")
    val bad = files.flatMap(f =>
      unexplained(f.getFileName.toString, new String(Files.readAllBytes(f), UTF_8), allowList)
    )
    assert(bad.isEmpty, "driver-bound call(s) not in the allow-list:\n" + bad.mkString("\n"))
  }

  test(
    "every allow-list entry is still used at most as often as declared and at least once (no stale entry)"
  ) {
    val perFile = sparkSources
      .map(f => f.getFileName.toString -> new String(Files.readAllBytes(f), UTF_8))
      .toMap
    allowList.foreach { a =>
      val hits =
        callsIn(perFile.getOrElse(a.file, fail(s"allow-listed file ${a.file} does not exist")))
          .count((_, ctx) => a.shape.findFirstIn(ctx).isDefined)
      assert(hits >= 1, s"stale allow-list entry for ${a.file}: ${a.shape} (${a.bound})")
    }
  }

  test("the constant bounds named in the allow-list hold in the code") {
    assert(InvariantFailure.MaxExamples == 20)
    val reader = new String(Files.readAllBytes(root.resolve("ExportReader.scala")), UTF_8)
    assert("""private val Examples = 20\b""".r.findFirstIn(reader).isDefined)
    val writer = new String(Files.readAllBytes(root.resolve("OutputWriter.scala")), UTF_8)
    assert("""var remaining = cfg\.auditSampleSize\b""".r.findFirstIn(writer).isDefined)
    // the one distinct().collect() is bounded by the count check in AnalyticsRun.boundedLabels,
    // not by its own shape, so both the constant and the guard are re-checked here
    assert(
      AnalyticsRun.MaxLabels == 8,
      "MaxLabels changed; update the distinct().collect() bound in the allow-list"
    )
    val analytics =
      new String(Files.readAllBytes(root.resolve("AnalyticsRun.scala")), UTF_8)
        .replaceAll("\\s+", " ")
    val guard =
      ("""val distinctCount = df\.distinct\(\)\.count\(\) """ +
        """if \(distinctCount > MaxLabels\.toLong\) throw""").r
    assert(
      guard.findFirstIn(analytics).isDefined,
      "the count-then-throw guard before the distinct collect in boundedLabels is gone; the " +
        "allow-listed bound no longer holds"
    )
    assert(analytics.contains("refusing to collect them"))
    val cfg = AnalyticsConfig(
      ExportLocation("r", "dblp", "v", "run-aaaaaaaa-0000-4000-8000-000000000001"),
      "a",
      "o",
      "run-cccccccc-0000-4000-8000-000000000003",
      "c",
      "p",
      "g",
      Vector(scholarchain.core.model.TimeWindow.yearly(2020))
    )
    assert(
      cfg.auditSampleSize == 25,
      "the audit sample bound changed; re-review OutputWriter.audit"
    )
  }

  test("the scanner itself: it flags unlisted and over-count calls and accepts a listed one") {
    assert(unexplained("X.scala", "val rows = edges.collect()", allowList).size == 1)
    assert(
      unexplained("X.scala", "df.limit(20).collect()", allowList).size == 1,
      "a limit is only trusted in a listed file"
    )
    assert(unexplained("X.scala", "df.toLocalIterator()", allowList).size == 1)
    assert(unexplained("X.scala", "df.rdd.collectAsMap()", allowList).size == 1)
    assert(unexplained("X.scala", "val r = df.take(5)", allowList).size == 1)
    assert(unexplained("X.scala", "val r = df.head(1000000)", allowList).size == 1)
    assert(unexplained("X.scala", "df.first()", allowList).size == 1)
    assert(unexplained("X.scala", "df.show(1000)", allowList).size == 1)
    assert(unexplained("X.scala", "df.toPandas()", allowList).size == 1)
    assert(
      unexplained("PathJobs.scala", "x.select(a)\n  .limit(20)\n  .collect()", allowList).isEmpty
    )
    val twice = "a.limit(20).collect()\nb.limit(20).collect()"
    assert(
      unexplained("PathJobs.scala", twice, allowList).size == 1,
      "PathJobs allows exactly one such call"
    )
    assert(
      unexplained("PathJobs.scala", "df.limit(1000).collect()", allowList).size == 1,
      "an unlisted bound"
    )
    assert(unexplained("PathJobs.scala", "df.select(a).collect()", allowList).size == 1)
  }

  test(
    "module boundary: Spark main code imports no hadoop-module and no entity-resolution-module class"
  ) {
    sparkSources.foreach { f =>
      val text = new String(Files.readAllBytes(f), UTF_8)
      assert(
        """import\s+scholarchain\.(hadoop|entityresolution|storage|rag|services)\b""".r
          .findFirstIn(text)
          .isEmpty,
        s"${f.getFileName} imports a forbidden module"
      )
    }
  }
}
