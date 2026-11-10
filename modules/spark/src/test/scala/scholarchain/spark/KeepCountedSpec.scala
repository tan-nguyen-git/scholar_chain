package scholarchain.spark

import org.apache.spark.sql.{DataFrame, Row}
import org.apache.spark.sql.functions.col
import org.apache.spark.sql.types.{DataType, IntegerType, StringType, StructField, StructType}
import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers

import scholarchain.core.model.TimeWindow

/**
 * `SemanticSummaries.keepCounted`, the drop counter of human decision 10, in isolation: the
 * candidates and drops it records must be exact and must balance against the rows it returns,
 * including rows where the keep predicate is null (a null-status path or a null year), which the
 * returned filter drops and the counter must therefore count as dropped.
 *
 * Frames are built from `Row`s and an explicit nullable schema, because Scala 3 has no
 * TypeTag-derived product encoders for `toDF` or `.as[...]`.
 */
class KeepCountedSpec extends AnyFunSuite with Matchers {
  private val spark = TestSpark.session

  private def ctx(): RunContext =
    new RunContext(
      AnalyticsConfig(
        ExportLocation("r", "dblp", "v", "run-aaaaaaaa-0000-4000-8000-000000000001"),
        "a",
        "o",
        "run-cccccccc-0000-4000-8000-000000000003",
        "c",
        "p",
        "g",
        Vector(TimeWindow.yearly(2020))
      )
    )

  private def frame(second: String, secondType: DataType, rows: Seq[Row]): DataFrame = {
    val schema = StructType(
      Seq(
        StructField("id", StringType, nullable = false),
        StructField(second, secondType, nullable = true)
      )
    )
    val list = new java.util.ArrayList[Row]()
    rows.foreach(r => list.add(r))
    spark.createDataFrame(list, schema)
  }

  test("candidates, drops (null keep counted as dropped) and kept rows balance exactly") {
    val c = ctx()
    val in = frame(
      "status",
      StringType,
      Seq(
        Row("p1", "FOUND"),
        Row("p2", "DIFFERENT_COMPONENTS"),
        Row("p3", "FOUND"),
        Row("p4", "NO_PATH_WITHIN_BOUND"),
        Row("p5", null)
      )
    ).repartition(3)
    val kept = SemanticSummaries.keepCounted(c, in, col("status") === "FOUND", "CAND", "DROP")
    c.counter("CAND") shouldBe 5L
    c.counter("DROP") shouldBe 3L
    val rows = kept.collect()
    rows.map(_.getString(0)).sorted shouldBe Array("p1", "p3")
    rows.exists(_.isNullAt(1)) shouldBe false
    (c.counter("CAND") - c.counter("DROP")) shouldBe kept.count()
  }

  test("deterministic: a second evaluation records the same counters") {
    val in = frame(
      "year",
      IntegerType,
      (1 to 50).map(i => Row(s"w$i", if (i % 7 == 0) null else Integer.valueOf(2020)))
    )
    val runs = (1 to 2).map { _ =>
      val c = ctx()
      val k = SemanticSummaries.keepCounted(c, in, col("year").isNotNull, "CAND", "DROP")
      (c.counter("CAND"), c.counter("DROP"), k.count())
    }
    runs.distinct shouldBe Vector((50L, 7L, 43L))
  }

  test("empty input: both counters are recorded as zero, not left absent") {
    val c = ctx()
    val in = frame("year", IntegerType, Seq.empty)
    val k = SemanticSummaries.keepCounted(c, in, col("year").isNotNull, "CAND", "DROP")
    c.counts.get("CAND") shouldBe Some(0L)
    c.counts.get("DROP") shouldBe Some(0L)
    k.count() shouldBe 0L
  }
}
