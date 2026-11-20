package scholarchain.spark

import java.nio.file.Files
import java.util.concurrent.atomic.{AtomicInteger, AtomicLong}

import scala.collection.mutable.ListBuffer

import org.apache.spark.scheduler.{SparkListener, SparkListenerEvent}
import org.apache.spark.sql.{DataFrame, Row}
import org.apache.spark.sql.execution.ui.{
  SparkListenerSQLAdaptiveExecutionUpdate,
  SparkListenerSQLExecutionStart
}
import org.apache.spark.sql.functions.col
import org.apache.spark.sql.types.*
import org.scalatest.BeforeAndAfterAll
import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers

import scholarchain.spark.Lineage.cutLineage

/**
 * The bounded BFS (job 5) and its plan size. The EMR run of 2026-11-19 died of a driver heap
 * exhaustion on plan strings of about 227 MB: the inputs of the BFS were cached frames that nest
 * the plans of the frames they were built from, and the explain string of an adaptive plan prints
 * the current and the initial plan at each nesting level. The plan tests record the explain string
 * of EVERY query that runs inside `Bfs.run` (the same string the event log and the UI store), not
 * only the final frame, which is always cut.
 */
class BfsLineageSpec extends AnyFunSuite with Matchers with BeforeAndAfterAll {
  private val spark = TestSpark.session
  private val cached = ListBuffer.empty[DataFrame]

  override protected def beforeAll(): Unit = {
    super.beforeAll()
    spark.sparkContext.setCheckpointDir(Files.createTempDirectory("ckpt").toString)
  }

  override protected def afterAll(): Unit = {
    cached.foreach(_.unpersist(blocking = false))
    super.afterAll()
  }

  private val dirSchema = StructType(
    Seq(
      StructField("windowId", StringType, true),
      StructField("u", StringType, true),
      StructField("v", StringType, true)
    )
  )
  private val srcSchema = StructType(
    Seq(
      StructField("key", StringType, true),
      StructField("windowId", StringType, true),
      StructField("node", StringType, true)
    )
  )
  private val tgtSchema = StructType(
    Seq(StructField("key", StringType, true), StructField("target", StringType, true))
  )

  private def frame(schema: StructType, rows: Seq[Row]): DataFrame =
    spark.createDataFrame(spark.sparkContext.parallelize(rows, 2), schema)

  /** Undirected edges of one window as the directed table the BFS expects. */
  private def directedIn(window: String, pairs: Seq[(String, String)]): Seq[Row] =
    pairs.flatMap((x, y) => Seq(Row(window, x, y), Row(window, y, x)))

  private def directed(pairs: (String, String)*): DataFrame =
    frame(dirSchema, directedIn("w", pairs))

  private def sourceFrame(node: String): DataFrame =
    frame(srcSchema, Seq(Row("k", "w", node)))

  private def targetFrame(node: String): DataFrame =
    frame(tgtSchema, Seq(Row("k", node)))

  /** `n` stacked cached frames: each cached frame nests the plan of the previous one. */
  private def deep(df: DataFrame, n: Int): DataFrame =
    (1 to n).foldLeft(df) { (acc, _) =>
      val next = acc.filter(col(acc.columns.head).isNotNull).cache()
      cached += next
      next
    }

  private def planChars(df: DataFrame): Int = df.queryExecution.optimizedPlan.toString.length

  private def visitedOf(r: BfsResult): Map[String, (Int, Option[String])] =
    r.visited
      .collect()
      .map(row => row.getString(2) -> (row.getInt(3) -> Option(row.getString(4))))
      .toMap

  /**
   * The explain strings (physicalPlanDescription) of every SQL execution that starts or updates.
   */
  private final class PlanRecorder extends SparkListener {
    val maxChars = new AtomicLong(0)
    val events = new AtomicInteger(0)
    private def see(text: String): Unit = {
      maxChars.accumulateAndGet(text.length.toLong, math.max(_, _))
      val _ = events.incrementAndGet()
    }
    override def onOtherEvent(event: SparkListenerEvent): Unit = event match {
      case e: SparkListenerSQLExecutionStart => see(e.physicalPlanDescription)
      case e: SparkListenerSQLAdaptiveExecutionUpdate => see(e.physicalPlanDescription)
      case _ => ()
    }

    /** The listener bus is asynchronous: wait until no event arrived for a while. */
    def settle(): Unit = {
      var last = -1
      var stable = 0
      var waited = 0
      while (stable < 4 && waited < 600) {
        Thread.sleep(250)
        waited += 1
        val now = events.get()
        if (now == last) stable += 1 else { stable = 0; last = now }
      }
    }
  }

  /** The largest explain string of any query of one `Bfs.run` (including its collect). */
  private def maxPlanOfRun(rounds: Int, withDeepInputs: Boolean): (Long, Int) = {
    val recorder = new PlanRecorder
    spark.sparkContext.addSparkListener(recorder)
    try {
      val raw = directed(path*)
      // The directed table is cut by the caller (PathJobs cuts the edge table once).
      val dir = if (withDeepInputs) deep(raw, 30).cutLineage() else raw
      val src = if (withDeepInputs) deep(sourceFrame("a"), 30) else sourceFrame("a")
      val tgt = if (withDeepInputs) deep(targetFrame("j"), 30) else targetFrame("j")
      val r = Bfs.run(dir, src, Some(tgt), rounds)
      r.visited.collect()
      recorder.settle()
      (recorder.maxChars.get(), r.rounds)
    } finally spark.sparkContext.removeSparkListener(recorder)
  }

  // A path a - b - ... - j of ten nodes.
  private val path = Seq("a" -> "b", "b" -> "c", "c" -> "d", "d" -> "e", "e" -> "f", "f" -> "g") ++
    Seq("g" -> "h", "h" -> "i", "i" -> "j")

  test("distances, parents and the stop at the target of a path") {
    val r = Bfs.run(directed(path*), sourceFrame("a"), Some(targetFrame("d")), 8)
    visitedOf(r) shouldBe Map(
      "a" -> (0 -> None),
      "b" -> (1 -> Some("a")),
      "c" -> (2 -> Some("b")),
      "d" -> (3 -> Some("c"))
    )
    r.rounds shouldBe 3
    r.truncated shouldBe false
  }

  test("the hop bound truncates a search whose frontier is not empty") {
    val r = Bfs.run(directed(path*), sourceFrame("a"), None, 2)
    visitedOf(r).keySet shouldBe Set("a", "b", "c")
    r.rounds shouldBe 2
    r.truncated shouldBe true
  }

  test("a node with two parents takes the smallest parent id") {
    val diamond = Seq("a" -> "y", "a" -> "x", "x" -> "z", "y" -> "z")
    val r = Bfs.run(directed(diamond*), sourceFrame("a"), None, 5)
    visitedOf(r)("z") shouldBe (2 -> Some("x"))
    r.truncated shouldBe false
  }

  test("several keys and windows: one key stops at its target while the others continue") {
    val dir = frame(dirSchema, directedIn("w1", path) ++ directedIn("w2", path))
    val sources = frame(
      srcSchema,
      Seq(Row("k1", "w1", "a"), Row("k2", "w2", "a"), Row("k3", "w1", "j"))
    )
    val targets = frame(tgtSchema, Seq(Row("k1", "c"))) // only k1 has a target
    val r = Bfs.run(dir, sources, Some(targets), 5)
    val byKey = r.visited
      .collect()
      .groupBy(_.getString(0))
      .map((k, rows) => k -> rows.map(row => row.getString(2) -> row.getInt(3)).toMap)
    byKey("k1") shouldBe Map("a" -> 0, "b" -> 1, "c" -> 2) // stopped at the target
    byKey("k2") shouldBe Map("a" -> 0, "b" -> 1, "c" -> 2, "d" -> 3, "e" -> 4, "f" -> 5)
    byKey("k3") shouldBe Map("j" -> 0, "i" -> 1, "h" -> 2, "g" -> 3, "f" -> 4, "e" -> 5)
    r.visited.collect().map(_.getString(1)).toSet shouldBe Set("w1", "w2") // windows do not mix
    r.rounds shouldBe 5
    r.truncated shouldBe true // k2 and k3 still have a frontier at the bound
  }

  test("the result does not depend on the lineage depth of the inputs") {
    val shallow = Bfs.run(directed(path*), sourceFrame("a"), Some(targetFrame("g")), 9)
    val nested = Bfs.run(
      deep(directed(path*), 20).cutLineage(),
      deep(sourceFrame("a"), 20),
      Some(deep(targetFrame("g"), 20)),
      9
    )
    visitedOf(nested) shouldBe visitedOf(shallow)
    (nested.rounds, nested.truncated) shouldBe (shallow.rounds, shallow.truncated)
  }

  test("the final frame has a small plan for inputs of deep lineage") {
    val bound = 4000
    val deepSrc = deep(sourceFrame("a"), 20)
    planChars(deepSrc) should be > bound // the deep input does carry a large plan
    val r = Bfs.run(deep(directed(path*), 20).cutLineage(), deepSrc, None, 9)
    planChars(r.visited) should be < bound
  }

  test("every query inside Bfs.run has a bounded plan, flat across rounds, for deep inputs") {
    // Green: 34379 chars at 2 and at 9 rounds (the deep inputs alone). Without the cuts in
    // Bfs.run: 83372 and 83326 chars (red).
    val bound = 50000L
    val (few, fewRounds) = maxPlanOfRun(2, withDeepInputs = true)
    val (many, manyRounds) = maxPlanOfRun(9, withDeepInputs = true)
    (fewRounds, manyRounds) shouldBe (2, 9)
    info(s"largest explain string: 2 rounds = $few chars, 9 rounds = $many chars")
    few should be < bound
    many should be < bound
    many should be <= few + few / 2 + 5000L // flat: no growth with the rounds
  }

  test("the visited set keeps a fixed partition count across rounds") {
    val parts = spark.conf.get("spark.sql.shuffle.partitions").toInt
    val r2 = Bfs.run(directed(path*), sourceFrame("a"), None, 2)
    val r9 = Bfs.run(directed(path*), sourceFrame("a"), None, 9)
    (r2.rounds, r9.rounds) shouldBe (2, 9)
    val (p2, p9) = (r2.visited.rdd.getNumPartitions, r9.visited.rdd.getNumPartitions)
    info(s"visited partitions: 2 rounds = $p2, 9 rounds = $p9 (shuffle partitions = $parts)")
    p9 should be <= parts
    p9 shouldBe p2 // no growth with the rounds; without the coalesce it is 2 + one per round
  }
}
