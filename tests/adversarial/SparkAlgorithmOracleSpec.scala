package scholarchain.adversarial

import java.nio.file.Files

import scala.collection.mutable

import org.apache.spark.sql.{DataFrame, Row, SparkSession}
import org.apache.spark.sql.functions.lit
import org.apache.spark.sql.types.*
import org.scalatest.BeforeAndAfterAll
import org.scalatest.funsuite.AnyFunSuite
import scholarchain.contracts.SparkConsumerSupport
import scholarchain.spark.{Bfs, Communities, ConnectedComponents, KCore}

/**
 * Independent oracle checks of the Spark graph algorithms. Each graph is a "window" of one shared
 * DataFrame, so every algorithm runs once over all graphs. The reference results come from plain
 * Scala (union-find, peeling, breadth-first search) written here and unrelated to the Spark code.
 *
 * Graphs: path, star, clique with a tail (lollipop), two components plus an isolated node, ring,
 * barbell, and ten seeded random graphs of 12 nodes. The algorithm entry points are called directly
 * with small DataFrames, not through `AnalyticsRun`.
 */
final class SparkAlgorithmOracleSpec extends AnyFunSuite with BeforeAndAfterAll {
  private lazy val spark: SparkSession =
    SparkConsumerSupport.newSession("algorithm-oracle", cores = 2)

  override protected def beforeAll(): Unit = {
    super.beforeAll()
    spark.sparkContext.setCheckpointDir(Files.createTempDirectory("oracle-ckpt").toString)
  }

  override protected def afterAll(): Unit =
    try spark.stop()
    finally super.afterAll()

  private final case class G(nodes: Vector[String], edges: Vector[(String, String)]) {
    val adj: Map[String, Set[String]] = {
      val m = mutable.Map(nodes.map(_ -> Set.empty[String]).toSeq*)
      edges.foreach { (a, b) => m(a) += b; m(b) += a }
      m.toMap
    }
  }

  private def clique(ns: Seq[String]): Vector[(String, String)] =
    (for { i <- ns.indices; j <- i + 1 until ns.size } yield (ns(i), ns(j))).toVector
  private def canon(e: (String, String)): (String, String) = if (e._1 < e._2) e else (e._2, e._1)

  private val graphs: Vector[(String, G)] = {
    val path = G(
      (1 to 6).map(i => f"n$i%02d").toVector,
      (1 to 5).map(i => (f"n$i%02d", f"n${i + 1}%02d")).toVector
    )
    val star = G((0 to 6).map(i => s"s$i").toVector, (1 to 6).map(i => ("s0", s"s$i")).toVector)
    val cl = (1 to 5).map(i => s"c$i")
    val lollipop = G(
      (cl ++ Seq("t1", "t2", "t3")).toVector,
      clique(cl) ++ Vector(("c1", "t1"), ("t1", "t2"), ("t2", "t3"))
    )
    val two = G(
      Vector("x1", "x2", "x3", "y1", "y2", "y3", "y4", "z1"),
      clique(Seq("x1", "x2", "x3")) ++ Vector(("y1", "y2"), ("y2", "y3"), ("y3", "y4"))
    )
    val ring =
      G((1 to 6).map(i => s"r$i").toVector, (1 to 6).map(i => (s"r$i", s"r${i % 6 + 1}")).toVector)
    val barbell = G(
      (Seq("a1", "a2", "a3", "a4", "m1", "m2", "b1", "b2", "b3", "b4")).toVector,
      clique(Seq("a1", "a2", "a3", "a4")) ++ clique(Seq("b1", "b2", "b3", "b4")) ++
        Vector(("a1", "m1"), ("m1", "m2"), ("m2", "b1"))
    )
    val random = (0 until 10).map { seed =>
      val rnd = new java.util.Random(1000L + seed)
      val ns = (0 until 12).map(i => f"q$i%02d").toVector
      val es = (0 until 16)
        .flatMap { _ =>
          val a = ns(rnd.nextInt(12)); val b = ns(rnd.nextInt(12))
          if (a == b) None else Some(canon((a, b)))
        }
        .distinct
        .toVector
      s"rnd$seed" -> G(ns, es)
    }
    (Vector(
      "path" -> path,
      "star" -> star,
      "lollipop" -> lollipop,
      "two" -> two,
      "ring" -> ring,
      "barbell" -> barbell
    ) ++ random)
      .map((n, g) => n -> g.copy(edges = g.edges.map(canon)))
  }

  private val nodeSchema = StructType(
    Seq(StructField("windowId", StringType, true), StructField("researcherId", StringType, true))
  )
  private val edgeSchema = StructType(
    Seq(
      StructField("windowId", StringType, true),
      StructField("a", StringType, true),
      StructField("b", StringType, true)
    )
  )

  private def nodesDf: DataFrame =
    spark.createDataFrame(
      spark.sparkContext.parallelize(graphs.flatMap((w, g) => g.nodes.map(n => Row(w, n))), 3),
      nodeSchema
    )
  private def edgesDf: DataFrame =
    spark.createDataFrame(
      spark.sparkContext
        .parallelize(graphs.flatMap((w, g) => g.edges.map((a, b) => Row(w, a, b))), 3),
      edgeSchema
    )

  // ---- plain Scala references ------------------------------------------------------------------------

  private def refComponents(g: G): Map[String, String] = {
    val label = mutable.Map.empty[String, String]
    g.nodes.sorted.foreach { n =>
      if (!label.contains(n)) {
        val stack = mutable.Stack(n)
        label(n) = n
        while (stack.nonEmpty) {
          val u = stack.pop();
          g.adj(u).foreach(v => if (!label.contains(v)) { label(v) = n; stack.push(v) })
        }
      }
    }
    label.toMap
  }

  /** Coreness by repeated removal of a minimum-degree node. */
  private def refCoreness(g: G): Map[String, Int] = {
    val deg = mutable.Map(g.adj.view.mapValues(_.size).toSeq*)
    val rest = mutable.Set(g.nodes*)
    val core = mutable.Map.empty[String, Int]
    var k = 0
    while (rest.nonEmpty) {
      val v = rest.minBy(n => (deg(n), n))
      k = math.max(k, deg(v))
      core(v) = k
      rest -= v
      g.adj(v).filter(rest).foreach(u => deg(u) -= 1)
    }
    core.toMap
  }

  private def refBfs(g: G, src: String, maxHops: Int): Map[String, Int] = {
    val dist = mutable.Map(src -> 0)
    var frontier = Vector(src)
    var d = 0
    while (frontier.nonEmpty && d < maxHops) {
      d += 1
      frontier = frontier.flatMap(g.adj).distinct.filterNot(dist.contains)
      frontier.foreach(dist(_) = d)
    }
    dist.toMap
  }

  // ---- the shared Spark results ------------------------------------------------------------------------

  private lazy val cc = ConnectedComponents.labels(nodesDf, edgesDf, 50)
  private lazy val kc = KCore.coreness(nodesDf, edgesDf, 50)

  private def asMap(df: DataFrame, valueCol: String): Map[(String, String), String] =
    df.collect()
      .map(r =>
        (r.getAs[String]("windowId"), r.getAs[String]("researcherId")) -> r
          .getAs[Any](valueCol)
          .toString
      )
      .toMap

  test("oracle self-check: hand-known coreness and components of the named graphs") {
    val by = graphs.toMap
    assert(refCoreness(by("path")).values.toSet == Set(1))
    assert(refCoreness(by("star")).values.toSet == Set(1))
    assert(refCoreness(by("ring")).values.toSet == Set(2))
    assert(refCoreness(by("lollipop")).filter(_._1.startsWith("c")).values.toSet == Set(4))
    assert(refCoreness(by("lollipop")).filter(_._1.startsWith("t")).values.toSet == Set(1))
    assert(refCoreness(by("barbell")).filter(_._1.matches("[ab][1-4]")).values.toSet == Set(3))
    assert(refCoreness(by("two"))("z1") == 0 && refCoreness(by("two"))("x1") == 2)
    assert(refComponents(by("two")).values.toSet == Set("x1", "y1", "z1"))
  }

  test("connected components equal union-find on every graph, with the smallest member as label") {
    assert(cc.converged)
    val actual = asMap(cc.result, "label")
    val expected = graphs.flatMap((w, g) => refComponents(g).map((n, l) => (w, n) -> l)).toMap
    assert(actual.size == expected.size, "researcher-windows without exactly one label")
    val diff = expected.filter((k, v) => actual.get(k).contains(v) == false)
    assert(diff.isEmpty, s"differing nodes: ${diff.take(5)}")
    val randomComponents =
      graphs.filter(_._1.startsWith("rnd")).map((_, g) => refComponents(g).values.toSet.size)
    info(s"random graphs: components per graph = $randomComponents")
  }

  test("k-core equals the peeling algorithm on every graph") {
    assert(kc.converged)
    val actual = asMap(kc.result, "coreness")
    val expected =
      graphs.flatMap((w, g) => refCoreness(g).map((n, c) => (w, n) -> c.toString)).toMap
    assert(actual.size == expected.size)
    val diff = expected.filter((k, v) => actual.get(k).contains(v) == false)
    assert(diff.isEmpty, s"differing nodes: ${diff.take(5)}")
  }

  private def directed: DataFrame = {
    val e = edgesDf
    e.select(e("windowId"), e("a").as("u"), e("b").as("v"))
      .union(e.select(e("windowId"), e("b").as("u"), e("a").as("v")))
  }

  test(
    "bounded BFS from every node gives the plain-BFS distance, the hop bound and the smallest-parent tie-break"
  ) {
    val maxHops = 4
    val sources = spark.createDataFrame(
      spark.sparkContext
        .parallelize(graphs.flatMap((w, g) => g.nodes.map(n => Row(s"$w|$n", w, n))), 3),
      StructType(
        Seq(
          StructField("key", StringType, true),
          StructField("windowId", StringType, true),
          StructField("node", StringType, true)
        )
      )
    )
    val r = Bfs.run(directed, sources, None, maxHops)
    val rows = r.visited
      .collect()
      .map(x => (x.getString(0), x.getString(2), x.getInt(3), Option(x.getString(4))))
    val actual = rows.map((k, n, d, p) => (k, n) -> (d, p)).toMap
    assert(actual.size == rows.length, "a node was visited twice for one source")
    val expected = graphs.flatMap { (w, g) =>
      g.nodes.flatMap { s =>
        val dist = refBfs(g, s, maxHops)
        dist.map { (n, d) =>
          val parent =
            if (d == 0) None else Some(g.adj(n).filter(u => dist.get(u).contains(d - 1)).min)
          (s"$w|$s", n) -> (d, parent)
        }
      }
    }.toMap
    assert(
      actual.keySet == expected.keySet,
      s"visited sets differ: ${(actual.keySet -- expected.keySet).take(3)} / ${(expected.keySet -- actual.keySet).take(3)}"
    )
    val diff = expected.filter((k, v) => actual(k) != v)
    assert(
      diff.isEmpty,
      s"differing (source,node): ${diff.take(5)} vs ${diff.take(5).keys.map(actual)}"
    )
    info(
      s"BFS rounds=${r.rounds} truncated=${r.truncated} (hop bound $maxHops, ${graphs.size} graphs, ${sources.count()} sources)"
    )
    assert(
      r.truncated,
      "path and ring graphs have eccentricity above 4, so the bound must have cut a search"
    )
  }

  test(
    "shortest-path length between selected pairs equals plain BFS; unreachable and beyond-bound pairs never report a target"
  ) {
    val maxHops = 6
    val pairs = graphs.flatMap { (w, g) =>
      val ns = g.nodes
      Vector((ns.head, ns.last), (ns(1), ns(ns.size - 2)), (ns.head, ns(ns.size / 2)))
        .filter(p => p._1 != p._2)
        .map(p => (w, p._1, p._2))
    }
    val src = spark.createDataFrame(
      spark.sparkContext.parallelize(pairs.map((w, a, b) => Row(s"$w|$a|$b", w, a)), 2),
      StructType(
        Seq(
          StructField("key", StringType, true),
          StructField("windowId", StringType, true),
          StructField("node", StringType, true)
        )
      )
    )
    val tgt = spark.createDataFrame(
      spark.sparkContext.parallelize(pairs.map((w, a, b) => Row(s"$w|$a|$b", b)), 2),
      StructType(Seq(StructField("key", StringType, true), StructField("target", StringType, true)))
    )
    val r = Bfs.run(directed, src, Some(tgt), maxHops)
    val found = r.visited.collect().map(x => (x.getString(0), x.getString(2)) -> x.getInt(3)).toMap
    var reachable = 0
    var unreachable = 0
    pairs.foreach { (w, a, b) =>
      val key = s"$w|$a|$b"
      val g = graphs.toMap.apply(w)
      val d = refBfs(g, a, maxHops).get(b)
      d match {
        case Some(len) =>
          reachable += 1;
          assert(
            found.get((key, b)).contains(len),
            s"$key: expected length $len, got ${found.get((key, b))}"
          )
        case None =>
          unreachable += 1;
          assert(
            !found.contains((key, b)),
            s"$key: reported a path the reference BFS does not find within $maxHops hops"
          )
      }
    }
    info(s"pairs=${pairs.size} reachableWithinBound=$reachable notReachable=$unreachable")
    assert(unreachable >= 1 && reachable >= 1, "the pair set must contain both cases")
  }

  private def weighted: DataFrame = edgesDf.withColumn("wt", lit(1L))

  test(
    "label propagation conserves nodes: every researcher in exactly one community, label from its own component, isolated nodes alone, deterministic across partitioning"
  ) {
    val seed = 20261105L
    val lpa = Communities.labels(nodesDf, weighted, seed, 60)
    val labels = asMap(lpa.result, "label")
    info(s"communities: converged=${lpa.converged} rounds=${lpa.iterations} damped=${lpa.damped}")
    val all = graphs.flatMap((w, g) => g.nodes.map(n => (w, n))).toSet
    assert(labels.keySet == all, "membership is not exactly the set of researcher-windows")
    graphs.foreach { (w, g) =>
      val comp = refComponents(g)
      g.nodes.foreach { n =>
        val l = labels((w, n))
        assert(g.nodes.contains(l), s"$w/$n: label $l is not a node of the graph")
        assert(comp(l) == comp(n), s"$w/$n: community label $l lies in another connected component")
        if (g.adj(n).isEmpty)
          assert(l == n, s"$w/$n: an isolated researcher must be a community of one")
      }
      // communities partition the researchers: sizes sum to the node count, and every connected component holds at least one
      val sizes = g.nodes.groupBy(n => labels((w, n))).values.map(_.size)
      assert(sizes.sum == g.nodes.size, w)
      assert(sizes.size >= comp.values.toSet.size, s"$w: fewer communities than components")
    }
    assert(lpa.converged, "label propagation did not converge on a 12-node graph within 60 rounds")
    val again = Communities.labels(nodesDf.repartition(5), weighted.repartition(1), seed, 60)
    assert(
      asMap(again.result, "label") == labels,
      "same input and seed gave a different partition under another partitioning"
    )
  }
}
