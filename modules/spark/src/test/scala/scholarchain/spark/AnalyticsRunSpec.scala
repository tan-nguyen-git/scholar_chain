package scholarchain.spark

import java.nio.file.{Files, Paths}

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import upickle.default.ReadWriter

import scholarchain.core.json.Json
import scholarchain.core.model.*

/**
 * End-to-end local run of jobs 1, 2, 3, 4 and 8 on the hand-checkable corpus [[Fixture.knownWorks]]
 * with four windows: yearly 2019, 2020, 2021 and the range 2019-2021.
 *
 * Hand-derived expectations (works W1..W9; P8 appears twice on W7 and entity resolution merged the
 * two exact-v1 spellings):
 * {{{
 * W1 2019 {P1,P2,P3}   W2 2020 {P1,P2}      W3 2020 {P3,P4}   W4 2020 {P5,P6}   W5 2020 {P7}
 * W6 2021 {P1,P2,P3,P4}  W7 2020 {P8,P8,P1}  W8 2020 {P9,P10}  W9 2021 {P11..P18}
 *
 * yearly-2019: 3 researchers, 3 edges, 1 component (size 3), coreness 2 for all three
 * yearly-2020: 10 researchers, 5 edges (1-2, 3-4, 5-6, 1-8, 9-10), components {1,2,8} {3,4} {5,6}
 *              {9,10} {7}: 5 components, largest fraction 3/10, 1 singleton, coreness 1 x9 and 0 x1
 * yearly-2021: 12 researchers, 34 edges (K4 + K8), 2 components, fraction 8/12, coreness 3 x4, 7 x8
 * range 2019-2021: 18 researchers, 37 distinct pairs, components {1,2,3,4,8} {5,6} {9,10} {7}
 *              {11..18}: 5 components, fraction 8/18, 1 singleton; coreness 0 x1, 1 x5, 3 x4, 7 x8
 * P1 range: P=4 (W1 W2 W6 W7), C=4 (P2 P3 P4 P8), T=2+1+3+1=7, A=1.75, M=3 on W6, W=3+2+1+1=7
 * P1 yearly-2020: P=2 (W2 W7), C=2, T=2, A=1, M=1 on W2 and W7, W=2
 * }}}
 */
class AnalyticsRunSpec extends AnyFunSuite with Matchers {
  private val spark = TestSpark.session

  private def table[A: ReadWriter](ref: OutputTableRef, kind: RecordKind): Vector[A] =
    spark.read.parquet(ref.uri).collect().toVector.map { r =>
      Json
        .decode[A](ujson.write(JsonRows.toJson(kind.schema, r)))
        .fold(e => throw new AssertionError(e.message), identity)
    }

  private def ref(r: RunResult, t: OutputTable, window: Option[String]): OutputTableRef =
    r.manifest.outputs.find(o => o.table == t && o.windowId == window).get

  private def c0(m: SparkRunManifest): Vector[String] =
    m.counts.toVector.sortBy(_._1).map((k, v) => s"$k=$v")

  private def runKnown(): (RunResult, AnalyticsConfig) = {
    val dir = Fixture.tempDir("run")
    val in = Fixture.write(dir, Fixture.knownWorks)
    val cfg = Fixture.config(in, dir.resolve("out"), Fixture.knownWindows)
    (AnalyticsRun.run(spark, cfg), cfg)
  }

  test("a complete run on the known corpus: counters, invariants, outputs, manifest") {
    val (result, cfg) = runKnown()
    val m = result.manifest
    m.status shouldBe SparkRunStatus.Completed
    m.invariantFailures shouldBe empty
    m.identityPolicyVersion shouldBe Fixture.ErPolicy
    m.graphPolicyVersion shouldBe "graph-v1-er-researcher-v1"
    m.windows.map(_.windowId.toOption.get) shouldBe
      Vector("yearly-2019", "yearly-2020", "yearly-2021", "range-2019-2021")
    m.windows.map(_.inclusionRule).toSet shouldBe Set(TimeWindow.DefaultInclusionRule)
    m.inputs.map(_.name) should contain allOf ("work", "pair-candidate", "cluster-assignment")
    m.inputs.find(_.name == "cluster-assignment").get.identityPolicyVersion shouldBe
      Some(Fixture.ErPolicy)
    m.inputs.find(_.name == "pair-candidate").get.recordCount shouldBe 44L
    m.algorithms.map(_.algorithm) should contain("k-core-h-index-iteration")
    m.algorithms.flatMap(_.limitations) should not be empty

    val c = m.counts
    // Observed output of this local bounded run, kept in the test log as run evidence.
    println("RUN_STATUS " + m.status.wire + " failures=" + m.invariantFailures.size)
    println("RUN_COUNTERS " + c0(m).mkString(","))
    println("RUN_ITERATIONS " + result.iterations)
    println(
      "RUN_OUTPUTS " + m.outputs
        .map(o =>
          s"${o.table.wire}@${o.windowId.getOrElse("-")}:${o.recordCount}rows/${o.partitionCount}files"
        )
        .mkString(" ")
    )
    // F4: the manifest is the checked link to the entity-resolution run and its identity policy
    val erInput = m.inputs.find(_.name == "cluster-assignment").get
    erInput.producerRunId shouldBe Fixture.ErRun
    erInput.identityPolicyVersion shouldBe Some(Fixture.ErPolicy)
    m.inputs.find(_.name == "work").get.producerRunId shouldBe Fixture.HadoopRun
    // F8: no damping in this graph; the flag and the threshold check are reported
    c("COMMUNITY_CONVERGED_WITH_DAMPING") shouldBe 0L
    c("CHECK_COMMUNITY_DAMPING_EXCEEDS_THRESHOLD_VIOLATIONS") shouldBe 0L
    c("ER_RUNS") shouldBe 1L
    m.algorithms
      .find(_.algorithm == Communities.AlgorithmName)
      .get
      .parameters("convergence") shouldBe
      "converged"
    c("PAIR_OCCURRENCES_RAW") shouldBe 44L
    c("PAIR_OCCURRENCES_DISTINCT") shouldBe 42L
    c("COAUTHOR_EDGES") shouldBe 79L
    c("COAUTHOR_EDGES_YEARLY_2019") shouldBe 3L
    c("COAUTHOR_EDGES_YEARLY_2020") shouldBe 5L
    c("COAUTHOR_EDGES_YEARLY_2021") shouldBe 34L
    c("COAUTHOR_EDGES_RANGE_2019_2021") shouldBe 37L
    c("RESEARCHERS_YEARLY_2020") shouldBe 10L
    c("RESEARCHERS_RANGE_2019_2021") shouldBe 18L
    c("COMPONENTS_YEARLY_2020") shouldBe 5L
    c("SINGLETONS_YEARLY_2020") shouldBe 1L
    c("TEAM_PAIRS_WITHOUT_CANDIDATE") shouldBe 0L
    c("EDGES_WITH_FEWER_JOINT_THAN_TEAMS") shouldBe 0L
    c("RESEARCHER_WINDOWS_WITH_UNEDGED_COAUTHORS") shouldBe 0L
    c("MENTIONS_COLLAPSED_BY_IDENTITY") shouldBe 1L
    c("AUDIT_ROWS_DECODED") should be > 0L
    c("CHECK_AUDIT_ROW_FAILED_CORE_DECODE_VIOLATIONS") shouldBe 0L
    result.iterations("CONNECTED_COMPONENTS") should be >= 1
    result.iterations("K_CORE") should be >= 1

    // the manifest file is at the core path and decodes with the core codec
    result.manifestPath shouldBe SparkOutput
      .runManifestPath(cfg.outputRoot, cfg.graphPolicyVersion, cfg.runId)
      .toOption
      .get
    val onDisk = Json
      .decode[SparkRunManifest](Files.readString(Paths.get(result.manifestPath)))
      .fold(e => throw new AssertionError(e.message), identity)
    onDisk.reproducibilityKey shouldBe m.reproducibilityKey

    // every output table exists in the core layout, window tables once per window
    m.outputs.filter(_.windowId.isEmpty).map(_.table).toSet shouldBe Set(
      OutputTable.Works,
      OutputTable.Topics,
      OutputTable.Institutions,
      OutputTable.Authorships,
      OutputTable.CanonicalResearchers,
      OutputTable.Nodes,
      OutputTable.Edges,
      OutputTable.SemanticSummaries
    )
    Seq(
      OutputTable.CoauthorEdges,
      OutputTable.ResearcherMetrics,
      OutputTable.Components,
      OutputTable.ComponentSummaries,
      OutputTable.KCoreSummaries
    ).foreach { t =>
      m.outputs.filter(_.table == t).flatMap(_.windowId).toSet shouldBe m.windows
        .map(_.windowId.toOption.get)
        .toSet
    }
    m.outputs.foreach { o =>
      Files.isDirectory(Paths.get(o.uri)) shouldBe true
      o.format shouldBe TableFormat.Parquet
      o.partitionCount should be >= 1
      o.uri should include(s"graph=${cfg.graphPolicyVersion}")
      o.uri should include(s"run=${cfg.runId}")
      o.windowId.foreach(w =>
        o.uri should include(if (o.table.pairScoped) s"pair=$w" else s"window=$w")
      )
    }
    ref(result, OutputTable.CanonicalResearchers, None).recordCount shouldBe 18L
    ref(result, OutputTable.Authorships, None).recordCount shouldBe 27L
    ref(result, OutputTable.CoauthorEdges, Some("range-2019-2021")).recordCount shouldBe 37L
  }

  test("component and k-core tables are right on the hand-checked windows") {
    val (result, _) = runKnown()
    def summary(w: String): ComponentSummary =
      table[ComponentSummary](
        ref(result, OutputTable.ComponentSummaries, Some(w)),
        OutputKinds.ComponentSum
      ).head
    def kcore(w: String): KCoreSummary =
      table[KCoreSummary](
        ref(result, OutputTable.KCoreSummaries, Some(w)),
        OutputKinds.KCoreSum
      ).head

    val s20 = summary("yearly-2020")
    s20.researcherCount shouldBe 10L
    s20.componentCount shouldBe 5L
    s20.largestComponentSize shouldBe 3L
    s20.largestComponentFraction shouldBe 0.3 +- 1e-9
    s20.singletonCount shouldBe 1L
    s20.identityPolicyVersion shouldBe Fixture.ErPolicy
    s20.windowStartYear shouldBe 2020
    val s19 = summary("yearly-2019")
    (s19.researcherCount, s19.componentCount, s19.largestComponentSize, s19.singletonCount) shouldBe
      (3L, 1L, 3L, 0L)
    val s21 = summary("yearly-2021")
    (s21.researcherCount, s21.componentCount, s21.largestComponentSize) shouldBe (12L, 2L, 8L)
    s21.largestComponentFraction shouldBe (8.0 / 12.0) +- 1e-9
    val sr = summary("range-2019-2021")
    (sr.researcherCount, sr.componentCount, sr.largestComponentSize, sr.singletonCount) shouldBe
      (18L, 5L, 8L, 1L)
    sr.largestComponentFraction shouldBe (8.0 / 18.0) +- 1e-9

    kcore("yearly-2019").coreSizes shouldBe Map("2" -> 3L)
    kcore("yearly-2020").coreSizes shouldBe Map("0" -> 1L, "1" -> 9L)
    kcore("yearly-2021").coreSizes shouldBe Map("3" -> 4L, "7" -> 8L)
    kcore("range-2019-2021").coreSizes shouldBe Map("0" -> 1L, "1" -> 5L, "3" -> 4L, "7" -> 8L)
    kcore("range-2019-2021").maxCoreness shouldBe 7
    kcore("yearly-2020").algorithm.limitations should not be empty

    val comps = table[ConnectedComponent](
      ref(result, OutputTable.Components, Some("yearly-2020")),
      OutputKinds.Component
    )
    comps.map(_.size).sorted shouldBe Vector(1L, 2L, 2L, 2L, 3L)
    comps.count(_.isLargest) shouldBe 1
    comps.find(_.isLargest).get.size shouldBe 3L
    comps.find(_.isLargest).get.edgeCount shouldBe 2L
    comps.foreach(_.graphPolicyVersion shouldBe "graph-v1-er-researcher-v1")
  }

  test("researcher metrics keep every component visible and match the hand-derived values") {
    val (result, _) = runKnown()
    def metrics(w: String): Map[String, ResearcherMetrics] =
      table[ResearcherMetrics](
        ref(result, OutputTable.ResearcherMetrics, Some(w)),
        OutputKinds.Metrics
      ).map(m => m.researcherId -> m).toMap

    val range = metrics("range-2019-2021")(Fixture.erId("P1"))
    range.publicationCount shouldBe 4L
    range.distinctCoauthorCount shouldBe 4L
    range.totalCoauthorOccurrences shouldBe 7L
    range.averageCoauthorsPerPaper shouldBe 1.75 +- 1e-9
    range.maximumCoauthorsOnOnePaper shouldBe 3L
    range.maximumTeamWorkIds shouldBe Vector("dblp:conf/t/W6")
    range.weightedDegree shouldBe 7.0 +- 1e-9
    range.coreness shouldBe Some(3)
    range.windowStartYear shouldBe 2019
    range.windowEndYear shouldBe 2021

    val y20 = metrics("yearly-2020")
    val p1 = y20(Fixture.erId("P1"))
    (p1.publicationCount, p1.distinctCoauthorCount, p1.totalCoauthorOccurrences) shouldBe (
      2L,
      2L,
      2L
    )
    p1.maximumCoauthorsOnOnePaper shouldBe 1L
    p1.maximumTeamWorkIds shouldBe Vector("dblp:conf/t/W2", "dblp:conf/t/W7")
    p1.weightedDegree shouldBe 2.0 +- 1e-9
    // P8 is on W7 twice but is one researcher: one paper, one coauthor
    val p8 = y20(Fixture.erId("P8"))
    (p8.publicationCount, p8.distinctCoauthorCount, p8.totalCoauthorOccurrences) shouldBe (
      1L,
      1L,
      1L
    )
    // P7 is alone: zero coauthors, still listed, component of size one, coreness 0
    val p7 = y20(Fixture.erId("P7"))
    (p7.publicationCount, p7.distinctCoauthorCount, p7.maximumCoauthorsOnOnePaper) shouldBe (
      1L,
      0L,
      0L
    )
    p7.coreness shouldBe Some(0)
    p7.weightedDegree shouldBe 0.0
    p7.maximumTeamWorkIds shouldBe Vector("dblp:conf/t/W5")
    // the three researchers of {P1, P2, P8} share one component id; P3 does not
    y20(Fixture.erId("P2")).componentId shouldBe p1.componentId
    p8.componentId shouldBe p1.componentId
    y20(Fixture.erId("P3")).componentId should not be p1.componentId
    // researchers without a work in the window are not nodes of it
    y20.contains(Fixture.erId("P11")) shouldBe false
    y20.size shouldBe 10
    y20.values.foreach { x =>
      x.provenance.pipelineRunId shouldBe Fixture.SparkRun
      x.provenance.sources should not be empty
    }
  }

  test("edges: canonical order, windows explicit, supporting works and provenance on every row") {
    val (result, cfg) = runKnown()
    val edges = table[CoauthorEdge](
      ref(result, OutputTable.CoauthorEdges, Some("range-2019-2021")),
      OutputKinds.Edge
    )
    edges.size shouldBe 37
    edges.foreach { e =>
      e.researcherA.compareTo(e.researcherB) should be < 0
      (e.windowStartYear, e.windowEndYear) shouldBe (2019, 2021)
      e.policyVersion shouldBe cfg.graphPolicyVersion
      e.representativeWorkIds.size.toLong shouldBe e.jointPublicationCount
      e.supportingWorksRef shouldBe None
      e.provenance.pipelineRunId shouldBe cfg.runId
    }
    edges
      .map(_.jointPublicationCount)
      .sum shouldBe 42L // 37 pairs; 1-2 has 3 works, 1-3, 2-3 and 3-4 have 2 each
  }

  test("a run under another identity policy than the assignments is refused") {
    val dir = Fixture.tempDir("pol")
    val in = Fixture.write(dir, Fixture.knownWorks)
    val cfg =
      Fixture.config(in, dir.resolve("out"), Fixture.knownWindows, policy = "er-researcher-v2")
    val e = intercept[IllegalStateException](AnalyticsRun.run(spark, cfg))
    e.getMessage should include("er-researcher-v1")
    e.getMessage should include("er-researcher-v2")
  }

  test("a mention without an assignment completes with a reported invariant failure") {
    val dir = Fixture.tempDir("miss")
    val works = Fixture.knownWorks
    val in = Fixture.write(dir, works, skipAssignment = Set(("conf/t/W8", 2)))
    val cfg = Fixture.config(in, dir.resolve("out"), Fixture.knownWindows)
    val r = AnalyticsRun.run(spark, cfg)
    r.manifest.status shouldBe SparkRunStatus.CompletedWithInvariantFailures
    r.manifest.invariantFailures.map(_.invariant) shouldBe Vector("MENTION_WITHOUT_ASSIGNMENT")
    r.manifest.invariantFailures.head.count shouldBe 1L
    r.manifest.invariantFailures.head.examples shouldBe Vector(Fixture.mentionId("conf/t/W8", 2))
    // preserved, not dropped, not merged: still 27 authorships and 18 researchers
    r.manifest.counts("AUTHORSHIPS") shouldBe 27L
    r.manifest.counts("RESEARCHERS") shouldBe 18L
  }

  test(
    "an oversize team that Hadoop expanded into no pairs still counts toward C and M, and is reported"
  ) {
    val dir = Fixture.tempDir("over")
    val team = Vector(Slot("A"), Slot("B"), Slot("C"))
    val works = Vector(FixtureWork("conf/t/B1", Some(2020), team))
    // Hadoop emitted only A-B and A-C: B-C is missing
    val in = Fixture.write(dir, works, dropCandidates = Set(("conf/t/B1", "B", "C")))
    val cfg = Fixture.config(in, dir.resolve("out"), Vector(TimeWindow.yearly(2020)))
    val r = AnalyticsRun.run(spark, cfg)
    r.manifest.status shouldBe SparkRunStatus.Completed
    r.manifest.counts("TEAM_PAIRS_WITHOUT_CANDIDATE") shouldBe 1L
    r.manifest.counts("COAUTHOR_EDGES") shouldBe 2L
    val metrics = table[ResearcherMetrics](
      ref(r, OutputTable.ResearcherMetrics, Some("yearly-2020")),
      OutputKinds.Metrics
    ).map(m => m.researcherId -> m).toMap
    val b = metrics(Fixture.erId("B"))
    b.distinctCoauthorCount shouldBe 2L // C counts B-C although no edge exists
    b.totalCoauthorOccurrences shouldBe 2L
    b.weightedDegree shouldBe 1.0 +- 1e-9 // W only has the A-B edge
    r.manifest.counts("RESEARCHER_WINDOWS_WITH_UNEDGED_COAUTHORS") shouldBe 2L // B and C
  }

  test("a window with no works is still written, explicitly empty") {
    val dir = Fixture.tempDir("empty")
    val in = Fixture.write(
      dir,
      Vector(FixtureWork("conf/t/E1", Some(2020), Vector(Slot("A"), Slot("B"))))
    )
    val cfg = Fixture.config(
      in,
      dir.resolve("out"),
      Vector(TimeWindow.yearly(2019), TimeWindow.yearly(2020))
    )
    val r = AnalyticsRun.run(spark, cfg)
    ref(r, OutputTable.CoauthorEdges, Some("yearly-2019")).recordCount shouldBe 0L
    val s = table[ComponentSummary](
      ref(r, OutputTable.ComponentSummaries, Some("yearly-2019")),
      OutputKinds.ComponentSum
    ).head
    (s.researcherCount, s.componentCount, s.largestComponentId, s.largestComponentFraction) shouldBe
      (0L, 0L, None, 0.0)
    table[KCoreSummary](
      ref(r, OutputTable.KCoreSummaries, Some("yearly-2019")),
      OutputKinds.KCoreSum
    ).head.researcherCount shouldBe 0L
  }

  test(
    "F5: a graph policy that does not embed the identity policy is refused before any input is read"
  ) {
    val dir = Fixture.tempDir("pol5")
    val in = Fixture.write(dir, Vector(FixtureWork("conf/t/Q1", Some(2020), Vector(Slot("A")))))
    val ok = Fixture.config(in, dir.resolve("out"), Vector(TimeWindow.yearly(2020)))
    noException should be thrownBy ok.validatePolicies()
    noException should be thrownBy ok
      .copy(graphPolicyVersion = "team-graph-" + Fixture.ErPolicy)
      .validatePolicies()
    val bad = ok.copy(graphPolicyVersion = "graph-v1")
    val e = intercept[IllegalArgumentException](bad.validatePolicies())
    e.getMessage should include(Fixture.ErPolicy)
    intercept[IllegalArgumentException](AnalyticsRun.run(spark, bad))
  }

  test("F8: the algorithm spec says converged-with-damping, and the threshold is documented") {
    val dir = Fixture.tempDir("damp")
    val in = Fixture.write(dir, Vector(FixtureWork("conf/t/Q2", Some(2020), Vector(Slot("A")))))
    val cfg = Fixture.config(in, dir.resolve("out"), Vector(TimeWindow.yearly(2020)))
    Communities.spec(cfg, 0L).parameters("convergence") shouldBe "converged"
    val damped = Communities.spec(cfg, 5L)
    damped.parameters("convergence") shouldBe "converged-with-damping"
    damped.parameters("dampedResearchers") shouldBe "5"
    damped.parameters("dampingThreshold") should include("10 %")
    Communities.MaxDampedFraction shouldBe 0.10
  }

  test("F9: the label sets collected by the run are bounded and fail clearly when exceeded") {
    import org.apache.spark.sql.Row
    import org.apache.spark.sql.types.{StringType, StructField, StructType}
    def frame(n: Int) = spark.createDataFrame(
      spark.sparkContext.parallelize((1 to n).map(i => Row(s"v$i")), 2),
      StructType(Seq(StructField("v", StringType, true)))
    )
    AnalyticsRun.boundedLabels(frame(2).union(frame(2)), "labels").sorted shouldBe Vector(
      "v1",
      "v2"
    )
    val e = intercept[IllegalStateException](
      AnalyticsRun.boundedLabels(frame(AnalyticsRun.MaxLabels + 1), "policy labels")
    )
    e.getMessage should include("refusing to collect")
  }

  test("N3: an empty cluster-assignment input is refused before any output is written") {
    val dir = Fixture.tempDir("empty-er")
    val works = Vector(FixtureWork("conf/t/E1", Some(2020), Vector(Slot("A"), Slot("B"))))
    // the artifact an entity-resolution run leaves when it fails its own invariant: decisions
    // written, cluster-assignments.jsonl empty
    val in = Fixture.write(dir, works, skipAssignment = Set(("conf/t/E1", 1), ("conf/t/E1", 2)))
    Files.size(in.assignments) shouldBe 0L
    val out = dir.resolve("out")
    val cfg = Fixture.config(in, out, Vector(TimeWindow.yearly(2020)))
    val e = intercept[IllegalStateException](AnalyticsRun.run(spark, cfg))
    e.getMessage should include("no valid record")
    e.getMessage should include("refusing to run")
    // no output was written. The checkpoint directory under analytics/v1/_state is run scratch and
    // is created when the Spark context's checkpoint dir is set, before the inputs are read.
    Seq(OutputTable.Works, OutputTable.CanonicalResearchers, OutputTable.CoauthorEdges).foreach {
      t =>
        val d = SparkOutput
          .tableDir(cfg.outputRoot, t, cfg.graphPolicyVersion, None, cfg.runId)
          .toOption
          .get
        Files.exists(Paths.get(d)) shouldBe false
    }
    Files.exists(
      Paths.get(
        SparkOutput.runManifestPath(cfg.outputRoot, cfg.graphPolicyVersion, cfg.runId).toOption.get
      )
    ) shouldBe false
  }

  test("N6: the damping threshold predicate and the invariant it feeds") {
    Communities.dampingExceedsThreshold(0L, 100L) shouldBe false
    Communities.dampingExceedsThreshold(10L, 100L) shouldBe false // exactly 10 %, not above
    Communities.dampingExceedsThreshold(11L, 100L) shouldBe true
    Communities.dampingExceedsThreshold(64L, 2282L) shouldBe false // the real default run
    Communities.dampingExceedsThreshold(102L, 2472L) shouldBe false // the real noFC run
    Communities.dampingExceedsThreshold(1L, 0L) shouldBe false
    Communities.dampingExceedsThreshold(300L, 2282L) shouldBe true

    // the wiring: a crossing count becomes a non-zero invariant with the damped count
    val dir = Fixture.tempDir("damp-wire")
    val in = Fixture.write(dir, Vector(FixtureWork("conf/t/D1", Some(2020), Vector(Slot("A")))))
    val ctx =
      new RunContext(Fixture.config(in, dir.resolve("out"), Vector(TimeWindow.yearly(2020))))
    def record(damped: Long, researcherWindows: Long): Unit =
      ctx.check(
        "COMMUNITY_DAMPING_EXCEEDS_THRESHOLD",
        "test",
        if (Communities.dampingExceedsThreshold(damped, researcherWindows)) damped else 0L,
        Seq.empty
      )
    record(64L, 2282L)
    ctx.counter("CHECK_COMMUNITY_DAMPING_EXCEEDS_THRESHOLD_VIOLATIONS") shouldBe 0L
    ctx.invariantFailures shouldBe empty
    record(300L, 2282L)
    ctx.counter("CHECK_COMMUNITY_DAMPING_EXCEEDS_THRESHOLD_VIOLATIONS") shouldBe 300L
    ctx.invariantFailures.map(_.invariant) shouldBe Vector("COMMUNITY_DAMPING_EXCEEDS_THRESHOLD")
  }

  test("N4: persisted frames are released even when the run fails after job 1") {
    val dir = Fixture.tempDir("rel")
    val in = Fixture.write(dir, Fixture.knownWorks)
    val out = dir.resolve("out")
    Files.createDirectories(out)
    // a run id whose output directory already exists makes the writer refuse mid-run, after the
    // jobs have persisted their frames
    val cfg = Fixture.config(in, out, Fixture.knownWindows)
    val taken = SparkOutput
      .tableDir(cfg.outputRoot, OutputTable.Works, cfg.graphPolicyVersion, None, cfg.runId)
      .toOption
      .get
    Files.createDirectories(Paths.get(taken))
    an[Exception] should be thrownBy AnalyticsRun.run(spark, cfg)
    spark.sparkContext.getPersistentRDDs.values.count(_.getStorageLevel.useMemory) shouldBe 0
  }

  test("input cleanup preserves a run failure and continues releasing remaining inputs") {
    val primary = new IllegalStateException("run failed")
    val cleanup = new IllegalArgumentException("input release failed")
    var remainingReleased = false

    AnalyticsRun.releaseAll(
      Seq(
        () => throw cleanup,
        () => remainingReleased = true
      ),
      Some(primary)
    )

    remainingReleased shouldBe true
    primary.getSuppressed.toVector shouldBe Vector(cleanup)
  }

  test("input cleanup reports failures after attempting every release on a successful run") {
    val first = new IllegalStateException("first release failed")
    val second = new IllegalArgumentException("second release failed")
    var remainingReleased = false

    val thrown = intercept[IllegalStateException] {
      AnalyticsRun.releaseAll(
        Seq(
          () => throw first,
          () => throw second,
          () => remainingReleased = true
        ),
        None
      )
    }

    thrown should be theSameInstanceAs first
    thrown.getSuppressed.toVector shouldBe Vector(second)
    remainingReleased shouldBe true
  }
}
