package scholarchain.spark

import java.nio.file.Files

import org.apache.spark.sql.Row
import org.scalatest.BeforeAndAfterAll
import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers

import scholarchain.core.ids.CanonicalPair
import scholarchain.core.json.Json
import scholarchain.core.model.{CoauthorEdge, ExportFamily, TimeWindow}

/** Everything jobs 1 and 2 produce for one fixture, loaded through the real readers. */
final class Jobs12(
    val ctx: RunContext,
    val canon: CanonicalResult,
    val graph: GraphResult,
    val inputs: Vector[DecodedInput]
) {
  def edges: Vector[CoauthorEdge] =
    graph.edges
      .drop(JsonRows.WindowCol)
      .collect()
      .toVector
      .map { r =>
        Json
          .decode[CoauthorEdge](ujson.write(JsonRows.toJson(Schemas.coauthorEdge, r)))
          .fold(e => throw new AssertionError(e.message), identity)
      }
  def release(): Unit = {
    canon.release()
    graph.release()
    inputs.foreach(_.release())
  }
}

object Jobs12 {
  def run(cfg: AnalyticsConfig): Jobs12 = {
    val spark = TestSpark.session
    spark.sparkContext.setCheckpointDir(Files.createTempDirectory("ckpt").toString)
    val ctx = new RunContext(cfg)
    val fam = ExportReader.Families
      .map((f, k) => f -> ExportReader.readFamily(spark, cfg.exportInput, f, k))
      .toMap
    val assignments = ExportReader.readJsonl(spark, cfg.assignmentsPath, RecordKind.Assignment)
    val canon = CanonicalTables.build(
      spark,
      ctx,
      fam(ExportFamily.AuthorMention),
      fam(ExportFamily.Work),
      assignments,
      fam(ExportFamily.Topic),
      fam(ExportFamily.Institution)
    )
    val windows = Windows.frame(spark, cfg.windows)
    val graph =
      CoauthorGraphBuilder.build(spark, ctx, fam(ExportFamily.PairCandidate), canon.flat, windows)
    new Jobs12(ctx, canon, graph, fam.values.toVector :+ assignments)
  }
}

/**
 * Job 2 (and the pair remap of job 1) on hand-checkable corpora. The main corpus is
 * [[Fixture.knownWorks]]; the expectations below are derived by hand in [[AnalyticsRunSpec]].
 */
class CoauthorGraphBuilderSpec extends AnyFunSuite with Matchers with BeforeAndAfterAll {
  private def pairOf(a: String, b: String): (String, String) = {
    val p = CanonicalPair.of(Fixture.erId(a), Fixture.erId(b)).toOption.get
    (p.a, p.b)
  }
  private def edgeFor(edges: Vector[CoauthorEdge], w: TimeWindow, a: String, b: String) = {
    val (x, y) = pairOf(a, b)
    edges.find(e =>
      e.researcherA == x && e.researcherB == y && e.windowStartYear == w.startYear &&
        e.windowEndYear == w.endYear
    )
  }

  test("builds distinct undirected edges from bare J09 records and preserves run provenance") {
    val dir = Fixture.tempDir("g1")
    val in = Fixture.write(dir, Fixture.knownWorks)
    val job = Jobs12.run(Fixture.config(in, dir.resolve("out"), Fixture.knownWindows))
    try {
      val c = job.ctx.counts
      // raw pair occurrences are NOT edges: 44 candidates, 1 self-pair after identity remap, one
      // (P8,P1) occurrence collapsed into the other, 42 distinct (work, pair) occurrences
      c("PAIR_OCCURRENCES_RAW") shouldBe 44L
      c("PAIR_SELF_DROPPED") shouldBe 1L
      c("PAIR_OCCURRENCES_REMAPPED") shouldBe 43L
      c("PAIR_OCCURRENCES_DISTINCT") shouldBe 42L
      c("PAIR_OCCURRENCES_COLLAPSED") shouldBe 1L
      c("PAIR_UNMAPPED") shouldBe 0L
      // distinct edges per window: 3 + 5 + 34 + 37
      c("COAUTHOR_EDGES") shouldBe 79L
      job.ctx.invariantFailures shouldBe empty

      val edges = job.edges
      edges.map(_.edgeId).distinct.size shouldBe 79
      edges.foreach { e =>
        e.researcherA.compareTo(e.researcherB) should be < 0
        e.policyVersion shouldBe AnalyticsConfig.defaultGraphPolicy(Fixture.ErPolicy)
        e.provenance.pipelineRunId shouldBe Fixture.SparkRun
        e.provenance.transformationId shouldBe CoauthorGraphBuilder.TransformationId
        e.provenance.sources should not be empty
        e.firstCollaborationYear should be >= e.windowStartYear
        e.lastCollaborationYear should be <= e.windowEndYear
      }
      val range = TimeWindow.range(2019, 2021, "since-2019")
      val p12 = edgeFor(edges, range, "P1", "P2").get
      p12.jointPublicationCount shouldBe 3L
      p12.firstCollaborationYear shouldBe 2019
      p12.lastCollaborationYear shouldBe 2021
      p12.representativeWorkIds shouldBe Vector("W1", "W2", "W6").map(k => s"dblp:conf/t/$k")
      p12.provenance.sources.map(_.recordId).toSet should contain allOf ("conf/t/W1", "conf/t/W2")
      // the same pair in the 2020 snapshot has one joint work
      val p12y = edgeFor(edges, TimeWindow.yearly(2020), "P1", "P2").get
      p12y.jointPublicationCount shouldBe 1L
      p12y.firstCollaborationYear shouldBe 2020
      p12y.lastCollaborationYear shouldBe 2020
      // identity remap: P8 (two exact-v1 spellings) pairs with P1 once
      edgeFor(edges, TimeWindow.yearly(2020), "P8", "P1").get.jointPublicationCount shouldBe 1L
      // a pair that is not in a window is absent from it
      edgeFor(edges, TimeWindow.yearly(2020), "P1", "P3") shouldBe None
    } finally job.release()
  }

  test("a self-pair created by identity resolution is dropped and counted, never an edge") {
    val dir = Fixture.tempDir("g2")
    val works = Vector(
      FixtureWork("conf/t/S1", Some(2020), Vector(Slot("A", "A1"), Slot("A", "A2"))),
      FixtureWork("conf/t/S2", Some(2020), Vector(Slot("A", "A1"), Slot("B")))
    )
    val in = Fixture.write(dir, works)
    val job = Jobs12.run(
      Fixture.config(in, dir.resolve("out"), Vector(TimeWindow.yearly(2020)))
    )
    try {
      job.ctx.counts("PAIR_OCCURRENCES_RAW") shouldBe 2L
      job.ctx.counts("PAIR_SELF_DROPPED") shouldBe 1L
      job.ctx.counts("COAUTHOR_EDGES") shouldBe 1L
      job.edges.map(e => (e.researcherA, e.researcherB)) shouldBe Vector(pairOf("A", "B"))
    } finally job.release()
  }

  test("duplicate pair candidates are collapsed instead of counted twice") {
    val dir = Fixture.tempDir("g3")
    val works = Vector(
      FixtureWork("conf/t/D1", Some(2018), Vector(Slot("A"), Slot("B"))),
      FixtureWork("conf/t/D2", Some(2018), Vector(Slot("A"), Slot("B")))
    )
    val in = Fixture.write(dir, works, duplicateCandidates = true)
    val job = Jobs12.run(Fixture.config(in, dir.resolve("out"), Vector(TimeWindow.yearly(2018))))
    try {
      job.ctx.counts("PAIR_OCCURRENCES_RAW") shouldBe 4L
      job.ctx.counts("PAIR_OCCURRENCES_DISTINCT") shouldBe 2L
      job.ctx.counts("COAUTHOR_EDGES") shouldBe 1L
      val e = job.edges.head
      e.jointPublicationCount shouldBe 2L
      e.firstCollaborationYear shouldBe 2018
      e.lastCollaborationYear shouldBe 2018
    } finally job.release()
  }

  test("a pair candidate whose mention has no authorship row is counted and fails an invariant") {
    val dir = Fixture.tempDir("g4")
    val works = Vector(FixtureWork("conf/t/U1", Some(2018), Vector(Slot("A"), Slot("B"))))
    val in = Fixture.write(dir, works)
    // remove the mention family content: the candidate's (workId, position) finds no mention
    val job = {
      val cfg = Fixture.config(in, dir.resolve("out"), Vector(TimeWindow.yearly(2018)))
      val spark = TestSpark.session
      spark.sparkContext.setCheckpointDir(Files.createTempDirectory("ckpt").toString)
      val ctx = new RunContext(cfg)
      val pairs =
        ExportReader.readFamily(spark, cfg.exportInput, ExportFamily.PairCandidate, RecordKind.Pair)
      val flatEmpty = spark.createDataFrame(
        spark.sparkContext.parallelize(Seq.empty[Row], 1),
        org.apache.spark.sql.types.StructType(
          Seq(
            org.apache.spark.sql.types
              .StructField("workId", org.apache.spark.sql.types.StringType, true),
            org.apache.spark.sql.types
              .StructField("position", org.apache.spark.sql.types.IntegerType, true),
            org.apache.spark.sql.types
              .StructField("researcherId", org.apache.spark.sql.types.StringType, true),
            org.apache.spark.sql.types
              .StructField("year", org.apache.spark.sql.types.IntegerType, true)
          )
        )
      )
      val graph =
        CoauthorGraphBuilder.build(spark, ctx, pairs, flatEmpty, Windows.frame(spark, cfg.windows))
      (ctx, graph, pairs)
    }
    try {
      job._1.counts("PAIR_UNMAPPED") shouldBe 1L
      job._1.counts("COAUTHOR_EDGES") shouldBe 0L
      job._1.invariantFailures.map(_.invariant) should contain("PAIR_CANDIDATE_UNMAPPED")
    } finally {
      job._2.release()
      job._3.release()
    }
  }

  test("a giant team gives n(n-1)/2 edges and all of them are distinct pairs") {
    val dir = Fixture.tempDir("g5")
    val team = (1 to 12).toVector.map(i => Slot(f"G$i%02d"))
    val in = Fixture.write(dir, Vector(FixtureWork("conf/t/G1", Some(2022), team)))
    val job = Jobs12.run(Fixture.config(in, dir.resolve("out"), Vector(TimeWindow.yearly(2022))))
    try {
      job.ctx.counts("PAIR_OCCURRENCES_RAW") shouldBe 66L
      job.ctx.counts("COAUTHOR_EDGES") shouldBe 66L
      job.edges.map(_.jointPublicationCount).toSet shouldBe Set(1L)
    } finally job.release()
  }

  test("works without a year are in no window and add no edge") {
    val dir = Fixture.tempDir("g6")
    val works = Vector(
      FixtureWork("conf/t/N1", None, Vector(Slot("A"), Slot("B"))),
      FixtureWork("conf/t/N2", Some(2020), Vector(Slot("A"), Slot("C")))
    )
    val in = Fixture.write(dir, works)
    val job = Jobs12.run(Fixture.config(in, dir.resolve("out"), Vector(TimeWindow.yearly(2020))))
    try {
      job.ctx.counts("COAUTHOR_EDGES") shouldBe 1L
      job.edges.head.representativeWorkIds shouldBe Vector("dblp:conf/t/N2")
    } finally job.release()
  }

  test("two windows with the same year interval are refused (their edge ids would collide)") {
    val dir = Fixture.tempDir("g7")
    val in = Fixture.write(dir, Vector(FixtureWork("conf/t/X1", Some(2020), Vector(Slot("A")))))
    an[IllegalArgumentException] should be thrownBy Fixture.config(
      in,
      dir.resolve("out"),
      Vector(TimeWindow.yearly(2020), TimeWindow.range(2020, 2020, "only-2020"))
    )
  }

}
