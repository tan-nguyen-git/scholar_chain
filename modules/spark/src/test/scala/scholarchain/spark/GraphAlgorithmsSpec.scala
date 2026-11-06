package scholarchain.spark

import java.nio.file.Files

import org.apache.spark.sql.{DataFrame, Row}
import org.apache.spark.sql.types.*
import org.scalatest.BeforeAndAfterAll
import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers

/**
 * Connected components (job 4) and k-core (job 8) on graphs small enough to check by hand. The node
 * names sort in the same order as their letters, so the smallest member of a component is its first
 * letter.
 */
class GraphAlgorithmsSpec extends AnyFunSuite with Matchers with BeforeAndAfterAll {
  private val spark = TestSpark.session

  override protected def beforeAll(): Unit = {
    super.beforeAll()
    spark.sparkContext.setCheckpointDir(Files.createTempDirectory("ckpt").toString)
  }

  private val nodeSchema = StructType(
    Seq(
      StructField("windowId", StringType, true),
      StructField("researcherId", StringType, true)
    )
  )
  private val edgeSchema = StructType(
    Seq(
      StructField("windowId", StringType, true),
      StructField("a", StringType, true),
      StructField("b", StringType, true)
    )
  )

  private def nodes(window: String, names: String*): DataFrame =
    spark.createDataFrame(
      spark.sparkContext.parallelize(names.map(n => Row(window, n)), 2),
      nodeSchema
    )
  private def edges(window: String, pairs: (String, String)*): DataFrame =
    spark.createDataFrame(
      spark.sparkContext.parallelize(pairs.map((x, y) => Row(window, x, y)), 2),
      edgeSchema
    )

  private def labelsOf(df: DataFrame, valueCol: String): Map[(String, String), String] =
    df.collect().map(r => (r.getString(0), r.getString(1)) -> r.getAs[Any](valueCol).toString).toMap

  test("components: two components and a singleton, smallest member is the label") {
    val n = nodes("w1", "a", "b", "c", "d", "e", "f")
    val e = edges("w1", "a" -> "b", "b" -> "c", "d" -> "e")
    val r = ConnectedComponents.labels(n, e, 20)
    r.converged shouldBe true
    labelsOf(r.result, "label") shouldBe Map(
      ("w1", "a") -> "a",
      ("w1", "b") -> "a",
      ("w1", "c") -> "a",
      ("w1", "d") -> "d",
      ("w1", "e") -> "d",
      ("w1", "f") -> "f"
    )
  }

  test("components: windows are independent, the same researcher can sit in different components") {
    val n = nodes("w1", "a", "b", "c").union(nodes("w2", "b", "c", "d"))
    val e = edges("w1", "a" -> "b").union(edges("w2", "c" -> "d"))
    val r = ConnectedComponents.labels(n, e, 20)
    val m = labelsOf(r.result, "label")
    m(("w1", "a")) shouldBe "a"
    m(("w1", "b")) shouldBe "a"
    m(("w1", "c")) shouldBe "c"
    m(("w2", "b")) shouldBe "b"
    m(("w2", "c")) shouldBe "c"
    m(("w2", "d")) shouldBe "c"
    m.size shouldBe 6
  }

  test("components: a long path converges to the smallest label, a star in one round pair") {
    val letters = ('a' to 'j').map(_.toString)
    val path = letters.zip(letters.tail)
    val r = ConnectedComponents.labels(nodes("w", letters*), edges("w", path*), 50)
    r.converged shouldBe true
    labelsOf(r.result, "label").values.toSet shouldBe Set("a")
    val star = ConnectedComponents.labels(
      nodes("w", "a", "b", "c", "d", "z"),
      edges("w", "z" -> "a", "z" -> "b", "z" -> "c", "z" -> "d"),
      50
    )
    star.converged shouldBe true
    labelsOf(star.result, "label").values.toSet shouldBe Set("a")
  }

  test("components: the iteration cap is reported as not converged and labels stay partial") {
    val letters = ('a' to 'j').map(_.toString)
    val path = letters.zip(letters.tail)
    val r = ConnectedComponents.labels(nodes("w", letters*), edges("w", path*), 2)
    r.converged shouldBe false
    r.iterations shouldBe 2
    labelsOf(r.result, "label").values.toSet.size should be > 1
  }

  test("components: no edges means every researcher is its own component") {
    val r = ConnectedComponents.labels(nodes("w", "a", "b"), edges("w"), 5)
    r.converged shouldBe true
    labelsOf(r.result, "label") shouldBe Map(("w", "a") -> "a", ("w", "b") -> "b")
  }

  test("k-core: triangle with a pendant and an isolated node") {
    val n = nodes("w", "a", "b", "c", "d", "e")
    val e = edges("w", "a" -> "b", "a" -> "c", "b" -> "c", "a" -> "d")
    val r = KCore.coreness(n, e, 20)
    r.converged shouldBe true
    labelsOf(r.result, "coreness") shouldBe Map(
      ("w", "a") -> "2",
      ("w", "b") -> "2",
      ("w", "c") -> "2",
      ("w", "d") -> "1",
      ("w", "e") -> "0"
    )
  }

  test("k-core: K4 with a tail (the tail needs several rounds to settle)") {
    val n = nodes("w", "a", "b", "c", "d", "e", "f", "g")
    val e = edges(
      "w",
      "a" -> "b",
      "a" -> "c",
      "a" -> "d",
      "b" -> "c",
      "b" -> "d",
      "c" -> "d",
      "d" -> "e",
      "e" -> "f",
      "f" -> "g"
    )
    val r = KCore.coreness(n, e, 20)
    r.converged shouldBe true
    val m = labelsOf(r.result, "coreness")
    Seq("a", "b", "c", "d").foreach(x => m(("w", x)) shouldBe "3")
    Seq("e", "f", "g").foreach(x => m(("w", x)) shouldBe "1")
    val capped = KCore.coreness(n, e, 1)
    capped.converged shouldBe false
  }

  test("k-core: windows are independent") {
    val n = nodes("w1", "a", "b", "c").union(nodes("w2", "a", "b", "c"))
    val e =
      edges("w1", "a" -> "b", "b" -> "c", "a" -> "c").union(edges("w2", "a" -> "b", "b" -> "c"))
    val m = labelsOf(KCore.coreness(n, e, 20).result, "coreness")
    Seq("a", "b", "c").foreach { x =>
      m(("w1", x)) shouldBe "2"
      m(("w2", x)) shouldBe "1"
    }
  }

  private def cliquePairs(names: Seq[String]): Seq[(String, String)] =
    for { i <- names.indices; j <- i + 1 until names.size } yield (names(i), names(j))

  test("communities: two 4-cliques joined by one edge converge to two communities") {
    val left = Seq("a", "b", "c", "d")
    val right = Seq("e", "f", "g", "h")
    val n = nodes("w", (left ++ right)*)
    val pairs = cliquePairs(left) ++ cliquePairs(right) :+ ("d" -> "e")
    val e = edges("w", pairs*).withColumn("wt", org.apache.spark.sql.functions.lit(1L))
    val r = Communities.labels(n, e, 20261105L, 50)
    val m = labelsOf(r.result, "label")
    info(s"labels=$m iterations=${r.iterations} converged=${r.converged}")
    r.converged shouldBe true
    left.map(x => m(("w", x))).distinct.size shouldBe 1
    right.map(x => m(("w", x))).distinct.size shouldBe 1
    m(("w", "a")) should not be m(("w", "e"))
  }

  test("communities: a single edge converges (no endless label swap) and a star is one community") {
    val r = Communities.labels(
      nodes("w", "a", "b"),
      edges("w", "a" -> "b").withColumn("wt", org.apache.spark.sql.functions.lit(1L)),
      7L,
      50
    )
    r.converged shouldBe true
    labelsOf(r.result, "label").values.toSet.size shouldBe 1
    val star = Communities.labels(
      nodes("w", "a", "b", "c", "d", "z"),
      edges("w", "z" -> "a", "z" -> "b", "z" -> "c", "z" -> "d")
        .withColumn("wt", org.apache.spark.sql.functions.lit(1L)),
      7L,
      50
    )
    star.converged shouldBe true
    labelsOf(star.result, "label").values.toSet.size shouldBe 1
  }
}
