package scholarchain.adversarial

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import java.util.concurrent.ConcurrentLinkedQueue

import scala.jdk.CollectionConverters.*

import org.apache.spark.sql.SparkSession
import org.apache.spark.sql.catalyst.plans.logical.LogicalPlan
import org.apache.spark.sql.execution.QueryExecution
import org.apache.spark.sql.util.QueryExecutionListener
import org.apache.spark.scheduler.{SparkListener, SparkListenerTaskEnd}
import org.scalatest.BeforeAndAfterAll
import org.scalatest.funsuite.AnyFunSuite
import scholarchain.contracts.{RealPipeline, SparkConsumerSupport}
import scholarchain.core.ids.StableIds
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.hadoop.testkit.Fx
import scholarchain.spark.*

/**
 * Adversarial inputs to the Spark analytics run. Two full `AnalyticsRun`s only (heap):
 *
 *   - Run A, policy `er-researcher-v2`: self-pairs after identity resolution, two spellings of one
 *     researcher on one work, every pair candidate written twice, separate (never merged)
 *     researchers behind one exact-v1 id, a singleton researcher, a 40-author team, an undated
 *     work, and an empty window. Expectations are recomputed from the fixture definition in plain
 *     Scala (an oracle), never read back from Spark.
 *   - Run B: a corrupted ER file (one mention without an assignment, one mention with two, one
 *     assignment for no mention).
 *
 * Fixtures are the Hadoop-shaped export and ER-shaped assignment writers of the spark module's own
 * test kit (`scholarchain.spark.Fixture`); the assignment file is rewritten under policy v2 for Run
 * A.
 */
final class AdversarialSparkInputSpec extends AnyFunSuite with BeforeAndAfterAll {
  private val tmp: Path = Fx.tempDir("adv-spark-")
  private lazy val spark: SparkSession = SparkConsumerSupport.newSession("adv-spark-inputs")
  private val V2 = "er-researcher-v2"

  // ---- driver-side action log (runtime guard for item 5) -----------------------------------------
  private final case class Action(func: String, root: String, at: String)
  private val actions = new ConcurrentLinkedQueue[Action]()
  private val resultBytes = new java.util.concurrent.atomic.AtomicLong(0L)
  private val maxTaskResultBytes = new java.util.concurrent.atomic.AtomicLong(0L)
  private val queryListener = new QueryExecutionListener {
    override def onSuccess(funcName: String, qe: QueryExecution, durationNs: Long): Unit = {
      // the listener bus is asynchronous, so the caller's frames are gone; the plan's columns identify the frame
      val at = qe.analyzed.output.map(_.name).mkString(",")
      val _ = actions.add(Action(funcName, boundedness(qe.analyzed), at))
    }
    override def onFailure(funcName: String, qe: QueryExecution, exception: Exception): Unit = ()
  }
  private val taskListener = new SparkListener {
    override def onTaskEnd(e: SparkListenerTaskEnd): Unit =
      Option(e.taskMetrics).foreach { m =>
        val _ = resultBytes.addAndGet(m.resultSize)
        maxTaskResultBytes.accumulateAndGet(m.resultSize, math.max)
      }
  }

  /**
   * "bounded" when the root of the analyzed plan, through projections, is a limit or an aggregate.
   */
  private def boundedness(p: LogicalPlan): String = p.nodeName match {
    case "GlobalLimit" | "LocalLimit" | "Limit" | "Aggregate" | "Deduplicate" | "Distinct" =>
      "bounded" // limited, or one row per group / distinct value
    case "Project" | "Sort" | "SubqueryAlias" | "Filter" if p.children.size == 1 =>
      boundedness(p.children.head)
    case other => s"unbounded:$other"
  }

  override protected def beforeAll(): Unit = {
    super.beforeAll()
    spark.listenerManager.register(queryListener)
    spark.sparkContext.addSparkListener(taskListener)
  }

  override protected def afterAll(): Unit =
    try {
      spark.listenerManager.unregister(queryListener)
      spark.sparkContext.removeSparkListener(taskListener)
      spark.stop()
    } finally {
      Fx.deleteTree(tmp)
      super.afterAll()
    }

  // ---- fixture A ----------------------------------------------------------------------------------
  private val worksA: Vector[FixtureWork] = Vector(
    FixtureWork("conf/a/A01", Some(2019), Vector(Slot("P1"), Slot("P2"), Slot("P3"))),
    FixtureWork("conf/a/A02", Some(2020), Vector(Slot("P1"), Slot("P2"))),
    FixtureWork("conf/a/A03", Some(2020), Vector(Slot("P1"), Slot("P2"))),
    // one researcher under two exact-v1 spellings: a self-pair after resolution, and two candidates
    // (P8a,P1) and (P8b,P1) that collapse into one occurrence
    FixtureWork("conf/a/A04", Some(2020), Vector(Slot("P8", "P8a"), Slot("P8", "P8b"), Slot("P1"))),
    // U1 and U2 are separate researchers (ER left them UNRESOLVED/CONFLICT) behind ONE exact-v1 id
    FixtureWork("conf/a/A05", Some(2020), Vector(Slot("U1", "WZ"), Slot("P4"))),
    FixtureWork("conf/a/A06", Some(2020), Vector(Slot("U2", "WZ"), Slot("P4"))),
    // two different researchers behind one exact-v1 id on ONE work: Hadoop emits no candidate
    FixtureWork("conf/a/A07", Some(2020), Vector(Slot("U3", "WZ"), Slot("U4", "WZ"))),
    FixtureWork("conf/a/A08", Some(2020), Vector(Slot("P9"))),
    FixtureWork("conf/a/A09", Some(2021), (1 to 40).map(i => Slot(f"G$i%02d")).toVector),
    FixtureWork("conf/a/A10", None, Vector(Slot("P1"), Slot("P2")))
  )
  private val windowsA = Vector(
    TimeWindow.yearly(1990), // empty window
    TimeWindow.yearly(2019),
    TimeWindow.yearly(2020),
    TimeWindow.yearly(2021),
    TimeWindow.range(2019, 2021, "since-2019")
  )

  private def personOf(w: FixtureWork): Map[String, String] =
    w.slots.groupBy(_.exact).view.mapValues(_.head.person).toMap // first mention of each exact id

  /** Pair candidates Hadoop emits for a work, mapped to ER persons, self-pairs dropped. */
  private def expectedPairs(w: FixtureWork): Set[(String, String)] = {
    val exacts = w.slots.map(_.exact).distinct
    val p = personOf(w)
    (for {
      i <- exacts.indices
      j <- (i + 1) until exacts.size
      a = Fixture.erId(p(exacts(i)))
      b = Fixture.erId(p(exacts(j)))
      if a != b
    } yield if (a < b) (a, b) else (b, a)).toSet
  }

  private def inWindow(w: TimeWindow)(fw: FixtureWork): Boolean =
    fw.year.exists(y => y >= w.startYear && y <= w.endYear)

  private def expectedEdges(w: TimeWindow): Map[(String, String), Set[String]] =
    worksA
      .filter(inWindow(w))
      .flatMap(fw => expectedPairs(fw).map(_ -> Fixture.workId(fw.key)))
      .groupBy(_._1)
      .view
      .mapValues(_.map(_._2).toSet)
      .toMap

  private def teamOf(fw: FixtureWork): Set[String] = fw.slots.map(s => Fixture.erId(s.person)).toSet

  private def components(
      nodes: Set[String],
      edges: Iterable[(String, String)]
  ): Vector[Set[String]] = {
    val parent = scala.collection.mutable.Map(nodes.map(n => n -> n).toSeq*)
    def find(x: String): String =
      if (parent(x) == x) x else { val r = find(parent(x)); parent(x) = r; r }
    edges.foreach((a, b) => parent(find(a)) = find(b))
    nodes.groupBy(find).values.toVector
  }

  private def rewritePolicy(file: Path, policy: String): Unit = {
    val lines = Files.readAllLines(file, UTF_8).asScala.toVector.filter(_.nonEmpty)
    val out = lines.map { l =>
      val a = Json.decode[ClusterAssignment](l).fold(e => fail(e.message), identity)
      val b = ClusterAssignment
        .create(
          a.mentionId,
          a.researcherId,
          a.clusterSize,
          a.decisionId,
          a.confidence,
          policy,
          a.provenance
        )
        .fold(e => fail(e.message), identity)
      Json.encode(b).fold(e => fail(e.message), identity)
    }
    Files.write(file, (out.mkString("\n") + "\n").getBytes(UTF_8))
  }

  private final case class Ran(result: RunResult, cfg: AnalyticsConfig, in: Fixture.Inputs)

  /** Result-size and action observations of Run A alone. */
  private var runAActions: Vector[Action] = Vector.empty
  private var runAResultBytes = 0L
  private var runAMaxTask = 0L

  private lazy val runA: Ran = {
    val root = Files.createDirectory(tmp.resolve("a"))
    val in = Fixture.write(root, worksA, duplicateCandidates = true)
    rewritePolicy(in.assignments, V2)
    val cfg = Fixture.config(in, root.resolve("out"), windowsA, policy = V2)
    actions.clear()
    resultBytes.set(0L)
    maxTaskResultBytes.set(0L)
    val result = AnalyticsRun.run(spark, cfg)
    runAActions = actions.asScala.toVector
    runAResultBytes = resultBytes.get()
    runAMaxTask = maxTaskResultBytes.get()
    spark.catalog.clearCache()
    Ran(result, cfg, in)
  }

  private def tableA[A: upickle.default.ReadWriter](
      t: OutputTable,
      w: Option[TimeWindow] = None
  ): Vector[A] =
    RealPipeline.tableFrom[A](
      spark,
      runA.result.manifest.outputs,
      t,
      w.map(AnalyticsConfig.idOf),
      onlyScoped = w.isDefined
    )

  private def counts = runA.result.manifest.counts

  // ---- tests on run A -----------------------------------------------------------------------------

  test("run A completes with no invariant failure under the later policy er-researcher-v2") {
    val m = runA.result.manifest
    assert(
      m.status == SparkRunStatus.Completed,
      AnalyticsRun.describe(m.invariantFailures)
    )
    assert(m.identityPolicyVersion == V2 && m.graphPolicyVersion == "graph-v1-er-researcher-v2")
    assert(
      m.outputs.forall(_.uri.contains("graph=graph-v1-er-researcher-v2")),
      "output path does not carry the graph policy"
    )
  }

  test("policy v2 reaches every record and no record or summary text mentions policy v1") {
    val authorships = tableA[AuthorshipRecord](OutputTable.Authorships)
    assert(authorships.nonEmpty && authorships.forall(_.identityPolicyVersion == V2))
    assert(
      tableA[CanonicalResearcher](OutputTable.CanonicalResearchers).forall(
        _.identityPolicyVersion == V2
      )
    )
    val sums = tableA[SemanticSummary](OutputTable.SemanticSummaries)
    assert(sums.nonEmpty)
    sums.foreach { s =>
      assert(
        s.identityPolicyVersion == V2 && s.graphPolicyVersion == "graph-v1-er-researcher-v2",
        s.summaryId
      )
      assert(
        !s.text.contains("er-researcher-v1") && !s.facts.values
          .exists(_.contains("er-researcher-v1")),
        s.summaryId
      )
      if (s.kind != SummaryKind.Work) assert(s.text.contains(V2), s.summaryId)
    }
    tableA[CoauthorEdge](OutputTable.CoauthorEdges).foreach(e =>
      assert(e.policyVersion == "graph-v1-er-researcher-v2")
    )
    assert(
      tableA[ConnectedComponent](OutputTable.Components).forall(c => c.identityPolicyVersion == V2)
    )
  }

  test(
    "coauthor edges equal the oracle in every window; none is a self-pair; pairs are canonical and aggregated"
  ) {
    for (w <- windowsA) {
      val expected = expectedEdges(w)
      val rows = tableA[CoauthorEdge](OutputTable.CoauthorEdges, Some(w))
      val actual = rows.map(e => (e.researcherA, e.researcherB) -> e).toMap
      assert(actual.size == rows.size, s"${w.label}: one pair twice")
      assert(actual.keySet == expected.keySet, s"${w.label}: pair set")
      assert(
        rows.forall(e => e.researcherA < e.researcherB),
        s"${w.label}: not canonical or a self-pair"
      )
      expected.foreach { (pair, works) =>
        assert(actual(pair).representativeWorkIds.toSet == works, s"${w.label} $pair")
        assert(actual(pair).jointPublicationCount == works.size.toLong, s"${w.label} $pair joint")
      }
    }
    // the joint count of P1-P2 is two distinct works, although each candidate was written twice
    val yearly2020 = tableA[CoauthorEdge](OutputTable.CoauthorEdges, Some(TimeWindow.yearly(2020)))
    val p12 = yearly2020
      .find(e => Set(e.researcherA, e.researcherB) == Set(Fixture.erId("P1"), Fixture.erId("P2")))
      .get
    assert(p12.jointPublicationCount == 2L && p12.representativeWorkIds.size == 2)
  }

  test("self-pairs, duplicate candidates and two spellings are counted, not turned into edges") {
    val candidates = worksA
      .filter(_.year.isDefined)
      .map(fw =>
        fw.slots.map(_.exact).distinct.size * (fw.slots.map(_.exact).distinct.size - 1) / 2
      )
      .sum
    assert(
      counts("PAIR_OCCURRENCES_RAW") == 2L * candidates,
      "every candidate line was written twice"
    )
    assert(counts("PAIR_SELF_DROPPED") == 2L, "A04's (P8a,P8b) candidate, twice")
    assert(counts("PAIR_UNMAPPED") == 0L)
    val remapped = counts("PAIR_OCCURRENCES_REMAPPED")
    val distinct = counts("PAIR_OCCURRENCES_DISTINCT")
    assert(remapped == 2L * candidates - 2L)
    assert(
      distinct == worksA.filter(_.year.isDefined).map(expectedPairs(_).size).sum.toLong,
      "one occurrence per (work, researcher pair)"
    )
    assert(counts("PAIR_OCCURRENCES_COLLAPSED") == remapped - distinct)
    assert(
      counts("MENTIONS_COLLAPSED_BY_IDENTITY") == 1L,
      "P8's two spellings count once in the team of A04"
    )
    // P8 on A04: team {P8, P1}, so one coauthor, not two
    val m = tableA[ResearcherMetrics](OutputTable.ResearcherMetrics, Some(TimeWindow.yearly(2020)))
      .find(_.researcherId == Fixture.erId("P8"))
      .get
    assert(
      m.publicationCount == 1L && m.distinctCoauthorCount == 1L && m.totalCoauthorOccurrences == 1L
    )
  }

  test(
    "metrics equal an oracle in every window, including the singleton, the 40-author team and the undated work"
  ) {
    for (w <- windowsA) {
      val rows = tableA[ResearcherMetrics](OutputTable.ResearcherMetrics, Some(w))
      val ws = worksA.filter(inWindow(w))
      val teams = ws.map(fw => Fixture.workId(fw.key) -> teamOf(fw)).toMap
      val people = teams.values.flatten.toSet
      assert(rows.map(_.researcherId).toSet == people, s"${w.label}: researcher set")
      rows.foreach { m =>
        val mine = teams.filter(_._2.contains(m.researcherId))
        val tc = mine.view.mapValues(_.size - 1).toMap
        assert(m.publicationCount == mine.size.toLong, s"${w.label} ${m.researcherId} P")
        assert(
          m.distinctCoauthorCount == (mine.values.flatten.toSet.size - 1).toLong,
          s"${w.label} ${m.researcherId} C"
        )
        assert(
          m.totalCoauthorOccurrences == tc.values.sum.toLong,
          s"${w.label} ${m.researcherId} T"
        )
        assert(
          m.maximumCoauthorsOnOnePaper == tc.values.max.toLong,
          s"${w.label} ${m.researcherId} M"
        )
        assert(
          m.maximumTeamWorkIds == tc.filter(_._2 == tc.values.max).keys.toVector.sorted,
          s"${w.label} ${m.researcherId} Mids"
        )
      }
    }
    assert(
      counts("AUTHORSHIPS_WITHOUT_YEAR") == 2L,
      "A10's two mentions have no year and belong to no window"
    )
    val all = tableA[ResearcherMetrics](OutputTable.ResearcherMetrics, Some(windowsA.last))
    val p1 = all.find(_.researcherId == Fixture.erId("P1")).get
    assert(!p1.maximumTeamWorkIds.contains(Fixture.workId("conf/a/A10")))
  }

  test("a singleton researcher is kept with zeros, in a component and a community of one") {
    val w = TimeWindow.yearly(2020)
    val p9 = Fixture.erId("P9")
    val m = tableA[ResearcherMetrics](OutputTable.ResearcherMetrics, Some(w))
      .find(_.researcherId == p9)
      .get
    assert(
      m.publicationCount == 1L && m.distinctCoauthorCount == 0L && m.totalCoauthorOccurrences == 0L
    )
    assert(
      m.maximumCoauthorsOnOnePaper == 0L && m.weightedDegree == 0.0 && m.averageCoauthorsPerPaper == 0.0
    )
    assert(m.coreness.contains(0) && m.componentId.nonEmpty && m.communityId.nonEmpty)
    val comp =
      tableA[ConnectedComponent](OutputTable.Components, Some(w)).find(_.smallestMemberId == p9).get
    assert(comp.size == 1L && comp.edgeCount == 0L)
    val comm = tableA[CommunityMembership](OutputTable.CommunityMemberships, Some(w))
      .find(_.researcherId == p9)
      .get
    val summary = tableA[CommunitySummary](OutputTable.CommunitySummaries, Some(w))
      .find(_.communityId == comm.communityId)
      .get
    assert(summary.size == 1L)
  }

  test(
    "researchers ER left separate stay separate nodes: U1, U2 behind one exact id, U3 and U4 on one work, with no merge and no phantom edge"
  ) {
    val ids = Seq("U1", "U2", "U3", "U4").map(Fixture.erId)
    assert(ids.distinct.size == 4)
    val researchers =
      tableA[CanonicalResearcher](OutputTable.CanonicalResearchers).map(_.researcherId).toSet
    assert(ids.forall(researchers))
    val w = TimeWindow.yearly(2020)
    val edges = tableA[CoauthorEdge](OutputTable.CoauthorEdges, Some(w)).map(e =>
      Set(e.researcherA, e.researcherB)
    )
    val p4 = Fixture.erId("P4")
    assert(
      edges.contains(Set(ids(0), p4)) && edges.contains(Set(ids(1), p4)),
      "U1-P4 and U2-P4 are two edges"
    )
    assert(!edges.contains(Set(ids(0), ids(1))), "U1-U2 were never on one work")
    assert(
      !edges.contains(Set(ids(2), ids(3))),
      "U3-U4 share a work but Hadoop emitted no candidate for them"
    )
    // the known gap is counted: the resolved team of A07 has a pair without a candidate, in the two windows holding 2020
    assert(counts("TEAM_PAIRS_WITHOUT_CANDIDATE") == 2L)
    val comps = tableA[ConnectedComponent](OutputTable.Components, Some(w))
    val sizeOf = comps.map(c => c.smallestMemberId -> c.size).toMap
    assert(
      sizeOf.getOrElse(ids(2), 0L) == 1L || sizeOf.getOrElse(ids(3), 0L) == 1L,
      "U3 or U4 is a singleton component"
    )
    // 3 people (U1, U2, P4) form a path in one component; U1 and U2 are in the same component through P4 but remain two nodes
    val metrics = tableA[ResearcherMetrics](OutputTable.ResearcherMetrics, Some(w))
      .map(m => m.researcherId -> m)
      .toMap
    assert(metrics(ids(0)).publicationCount == 1L && metrics(ids(1)).publicationCount == 1L)
    assert(metrics(ids(0)).componentId == metrics(ids(1)).componentId)
  }

  test(
    "a 40-author team is handled and counted: 780 edges, K40 coreness 39, one component and one community"
  ) {
    val w = TimeWindow.yearly(2021)
    assert(counts("COAUTHOR_EDGES_YEARLY_2021") == 780L)
    assert(counts("RESEARCHERS_YEARLY_2021") == 40L)
    val metrics = tableA[ResearcherMetrics](OutputTable.ResearcherMetrics, Some(w))
    assert(metrics.size == 40)
    metrics.foreach { m =>
      assert(
        m.distinctCoauthorCount == 39L && m.maximumCoauthorsOnOnePaper == 39L && m.totalCoauthorOccurrences == 39L,
        m.researcherId
      )
      assert(m.weightedDegree == 39.0 && m.coreness.contains(39), m.researcherId)
      assert(m.maximumTeamWorkIds == Vector(Fixture.workId("conf/a/A09")))
    }
    val cs = tableA[ComponentSummary](OutputTable.ComponentSummaries, Some(w)).head
    assert(
      cs.researcherCount == 40L && cs.componentCount == 1L && cs.largestComponentSize == 40L && cs.largestComponentFraction == 1.0 && cs.singletonCount == 0L
    )
    assert(
      tableA[CommunitySummary](OutputTable.CommunitySummaries, Some(w)).map(_.size) == Vector(40L)
    )
    assert(tableA[KCoreSummary](OutputTable.KCoreSummaries, Some(w)).head.maxCoreness == 39)
  }

  test("component summaries equal an independent union-find in every window") {
    for (w <- windowsA.filter(_.startYear >= 2019)) {
      val ws = worksA.filter(inWindow(w))
      val people = ws.flatMap(teamOf).toSet
      val comps = components(people, expectedEdges(w).keys)
      val s = tableA[ComponentSummary](OutputTable.ComponentSummaries, Some(w)).head
      assert(s.researcherCount == people.size.toLong, w.label)
      assert(s.componentCount == comps.size.toLong, w.label)
      assert(s.largestComponentSize == comps.map(_.size).max.toLong, w.label)
      assert(s.singletonCount == comps.count(_.size == 1).toLong, w.label)
      assert(
        math.abs(s.largestComponentFraction - comps.map(_.size).max.toDouble / people.size) < 1e-12,
        w.label
      )
    }
  }

  test(
    "an empty window is produced as an empty window: no rows, no failure, explicit in the manifest"
  ) {
    val w = TimeWindow.yearly(1990)
    val wid = AnalyticsConfig.idOf(w)
    assert(runA.result.manifest.windows.contains(w))
    assert(tableA[CoauthorEdge](OutputTable.CoauthorEdges, Some(w)).isEmpty)
    assert(tableA[ResearcherMetrics](OutputTable.ResearcherMetrics, Some(w)).isEmpty)
    assert(tableA[ConnectedComponent](OutputTable.Components, Some(w)).isEmpty)
    assert(tableA[PathEvidence](OutputTable.PathEvidence, Some(w)).isEmpty)
    val refs = runA.result.manifest.outputs.filter(_.windowId.contains(wid))
    // every table is written for the window; only the two per-window summary tables carry a row,
    // and that row states the zeros explicitly
    val summaryTables = Set(OutputTable.ComponentSummaries, OutputTable.KCoreSummaries)
    assert(refs.nonEmpty && refs.map(_.table).toSet.size == refs.size)
    refs.foreach { r =>
      val expected = if (summaryTables(r.table)) 1L else 0L
      assert(
        r.recordCount == expected,
        s"${r.table.wire}: ${r.recordCount} rows, expected $expected"
      )
    }
    val cs = tableA[ComponentSummary](OutputTable.ComponentSummaries, Some(w)).head
    assert(cs.researcherCount == 0L && cs.componentCount == 0L && cs.largestComponentSize == 0L)
    assert(
      cs.largestComponentId.isEmpty && cs.largestComponentFraction == 0.0 && cs.singletonCount == 0L
    )
    val ks = tableA[KCoreSummary](OutputTable.KCoreSummaries, Some(w)).head
    assert(ks.researcherCount == 0L && ks.maxCoreness == 0)
    assert(runA.result.manifest.counts.get("COAUTHOR_EDGES_YEARLY_1990").forall(_ == 0L))
  }

  test("identical-year windows are refused at configuration time, before any data is read") {
    val e = intercept[IllegalArgumentException] {
      Fixture.config(
        runA.in,
        tmp.resolve("never"),
        Vector(TimeWindow.yearly(2020), TimeWindow.range(2020, 2020, "again"))
      )
    }
    assert(e.getMessage.contains("colliding edge ids"), e.getMessage)
    intercept[IllegalArgumentException](
      Fixture.config(runA.in, tmp.resolve("never2"), Vector.empty)
    )
    intercept[IllegalArgumentException](
      Fixture.config(
        runA.in,
        tmp.resolve("never3"),
        Vector(TimeWindow.yearly(2020), TimeWindow.yearly(2020))
      )
    )
    assert(!Files.exists(tmp.resolve("never")) && !Files.exists(tmp.resolve("never2")))
  }

  test("a rerun into the same output root and run id is refused instead of overwriting") {
    // the output of run A, except Spark's run-scoped checkpoint scratch, before and after the refused rerun
    def snapshot(): Map[String, Long] =
      AdvSupport
        .listFiles(java.nio.file.Paths.get(runA.cfg.outputRoot))
        .filterNot(_.toString.contains("/_state/"))
        .filterNot(_.getFileName.toString.endsWith(".crc"))
        .map(p => p.toString -> Files.size(p))
        .toMap
    val before = snapshot()
    val manifestBefore = Files.readAllBytes(java.nio.file.Paths.get(runA.result.manifestPath))
    val e = intercept[Throwable](AnalyticsRun.run(spark, runA.cfg))
    assert(e.getMessage != null && e.getMessage.nonEmpty)
    assert(snapshot() == before, "a refused rerun changed the files of the first run")
    assert(
      java.util.Arrays.equals(
        Files.readAllBytes(java.nio.file.Paths.get(runA.result.manifestPath)),
        manifestBefore
      )
    )
  }

  // ---- runtime driver-collect guard (item 5) ---------------------------------------------------------

  test(
    "runtime guard: during run A every driver-bound Dataset action is a count or a bounded collect"
  ) {
    val _ = runA
    val byKind = runAActions.groupBy(a => (a.func, a.root)).view.mapValues(_.size).toMap
    info(
      s"run A Dataset actions by (function, plan root): ${byKind.toVector.sortBy(_._1.toString).mkString("; ")}"
    )
    info(s"run A driver-bound task result bytes: total=$runAResultBytes maxSingleTask=$runAMaxTask")
    val forbidden = Set("toLocalIterator", "collectAsList", "take", "takeAsList", "show", "tail")
    assert(
      runAActions.forall(a => !forbidden(a.func)),
      s"forbidden driver action: ${runAActions.filter(a => forbidden(a.func))}"
    )
    val toDriver =
      runAActions.filter(a => a.func == "collect" || a.func == "head" || a.func == "first")
    assert(toDriver.nonEmpty, "the listener saw no collect: the guard is not attached")
    // The one collect whose plan is a join rather than a limit or an aggregate is the per-window-pair
    // temporal summary: one row per comparable pair of configured windows (AnalyticsRun, temporalSummary).
    val temporalSummary = (a: Action) => a.at.startsWith("prevWindowId,nextWindowId,inBoth")
    val unbounded = toDriver.filter(_.root != "bounded").filterNot(temporalSummary)
    assert(
      unbounded.isEmpty,
      s"collect or head of a plan that is neither limited nor aggregated: $unbounded"
    )
    assert(toDriver.count(temporalSummary) <= 1, "the temporal summary is collected at most once")
    // These sizes are dominated by per-task bookkeeping and do not grow with the data at this scale, so
    // they only catch a gross collect (hundreds of kilobytes in one task); the plan check above is the guard.
    assert(runAMaxTask < 1000000L, s"one task returned $runAMaxTask bytes to the driver")
    assert(
      runAResultBytes < 50000000L,
      s"tasks returned $runAResultBytes bytes to the driver in total"
    )
  }

  // ---- run B: a corrupted ER file -------------------------------------------------------------------------

  private lazy val runB: Ran = {
    val root = Files.createDirectory(tmp.resolve("b"))
    val works = Vector(
      FixtureWork("conf/b/B1", Some(2020), Vector(Slot("Q1"), Slot("Q2"), Slot("Q3"))),
      FixtureWork("conf/b/B2", Some(2020), Vector(Slot("Q1"), Slot("Q3")))
    )
    val in = Fixture.write(root, works, skipAssignment = Set(("conf/b/B1", 2)))
    val prov = Fixture.prov("conf/b/B2", "er.cluster-assignment", Fixture.ErRun)
    def extra(mention: String, person: String) = {
      val a = ClusterAssignment
        .create(mention, Fixture.erId(person), 1L, None, 1.0, Fixture.ErPolicy, prov)
        .fold(e => fail(e.message), identity)
      Json.encode(a).fold(e => fail(e.message), identity)
    }
    val dup =
      extra(Fixture.mentionId("conf/b/B2", 2), "Q9") // second assignment for Q3's mention on B2
    val orphan = extra(Fixture.mentionId("conf/b/ZZ", 1), "Q8") // no such mention in the export
    Files.write(
      in.assignments,
      ("\n" + dup + "\n" + orphan + "\n").getBytes(UTF_8),
      java.nio.file.StandardOpenOption.APPEND
    )
    val cfg = Fixture.config(
      in,
      root.resolve("out"),
      Vector(TimeWindow.range(2019, 2021, "b-window")),
      runId = "run-cccccccc-0000-4000-8000-0000000000b2"
    )
    val result = AnalyticsRun.run(spark, cfg)
    spark.catalog.clearCache()
    Ran(result, cfg, in)
  }

  private def tableB[A: upickle.default.ReadWriter](t: OutputTable): Vector[A] =
    RealPipeline.tableFrom[A](spark, runB.result.manifest.outputs, t)

  test(
    "run B: a mention without an assignment, a duplicate assignment and an orphan assignment are reported as invariant failures"
  ) {
    val m = runB.result.manifest
    assert(m.status == SparkRunStatus.CompletedWithInvariantFailures)
    val failures = m.invariantFailures.map(f => f.invariant -> f.count).toMap
    assert(failures.get("MENTION_WITHOUT_ASSIGNMENT").contains(1L), failures.toString)
    assert(failures.get("DUPLICATE_ASSIGNMENT_FOR_MENTION").contains(1L), failures.toString)
    assert(failures.get("ASSIGNMENT_WITHOUT_MENTION").contains(1L), failures.toString)
    assert(m.counts("MENTIONS_WITHOUT_ASSIGNMENT") == 1L)
    assert(m.counts("PAIR_UNMAPPED") == 0L)
  }

  test(
    "run B: the unassigned mention becomes its own researcher with an asg: reference and confidence 0; nothing fans out or merges"
  ) {
    val authorships = tableB[AuthorshipRecord](OutputTable.Authorships)
    assert(
      authorships.size == 5 && authorships.map(_.mentionId).distinct.size == 5,
      "a duplicate assignment fanned the authorship out"
    )
    val mid = Fixture.mentionId("conf/b/B1", 2)
    val a = authorships.find(_.mentionId == mid).get
    val expectedResearcher =
      StableIds.unsafe(StableIds.scholarChainResearcherId(Fixture.ErPolicy, mid))
    assert(a.researcherId == expectedResearcher)
    assert(a.matchConfidence == 0.0)
    assert(
      a.matchDecisionId == StableIds.unsafe(
        StableIds.clusterAssignmentId(Fixture.ErPolicy, mid, expectedResearcher)
      )
    )
    assert(a.matchDecisionId.startsWith("asg:"))
    val rs = tableB[CanonicalResearcher](OutputTable.CanonicalResearchers)
    assert(rs.find(_.researcherId == expectedResearcher).get.mentionCount == 1L)
    // the researcher of the doubly assigned mention is one of the two candidates, and the orphan's researcher Q8 is not a node
    val dupMention = authorships.find(_.mentionId == Fixture.mentionId("conf/b/B2", 2)).get
    assert(Set(Fixture.erId("Q3"), Fixture.erId("Q9")).contains(dupMention.researcherId))
    assert(
      !rs.exists(_.researcherId == Fixture.erId("Q8")),
      "an orphan assignment created a researcher"
    )
  }
}
