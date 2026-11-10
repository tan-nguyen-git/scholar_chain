package scholarchain.spark

import java.nio.file.Files

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import upickle.default.ReadWriter

import scholarchain.core.ids.CanonicalPair
import scholarchain.core.json.Json
import scholarchain.core.model.*

/**
 * Human decision 10 (2026-11-10): the producer does not emit a semantic summary that has no valid
 * representation in core, and every such drop is a counter in the run manifest.
 *
 *   - WORK: a picked work with no publication year is dropped (core requires a window for every
 *     paper record). The top-N ranking is not refilled from lower-ranked works.
 *   - COLLABORATION_PATH: a path whose status is not FOUND is dropped (core requires a positive
 *     path length).
 *
 * Corpus (window 2020; `summaryWorks = 3`), ranked by author mentions, ties by work id:
 *   1. U1, no year, 5 authors X1..X5 -> candidate, DROPPED (no year)
 *   2. D1, 2020, 4 authors A1..A4 -> candidate, emitted
 *   3. U2, no year, 3 authors Z1..Z3 -> candidate, DROPPED (no year)
 *   4. D2, 2020, 2 authors C1 C2 -> not a candidate (rank 4 > 3): no refill
 * Hand-derived: work candidates 3, dropped 2, emitted 1. Paths requested in 2020: A1 to A4 (1 hop,
 * FOUND), A1 to C1 (DIFFERENT_COMPONENTS), giving path candidates 2, dropped 1, emitted 1.
 */
class SemanticSummaryDropSpec extends AnyFunSuite with Matchers {
  private val spark = TestSpark.session
  private val w = TimeWindow.yearly(2020)
  private val wid = "yearly-2020"

  private def work(key: String, year: Option[Int], names: String*): FixtureWork =
    FixtureWork(s"conf/d/$key", year, names.toVector.map(n => Slot(n)))

  private val corpus: Vector[FixtureWork] = Vector(
    work("U1", None, "X1", "X2", "X3", "X4", "X5"),
    work("D1", Some(2020), "A1", "A2", "A3", "A4"),
    work("U2", None, "Z1", "Z2", "Z3"),
    work("D2", Some(2020), "C1", "C2")
  )

  private def id(n: String): String = Fixture.erId(n)
  private def canon(a: String, b: String): (String, String) = {
    val p = CanonicalPair.of(id(a), id(b)).toOption.get
    (p.a, p.b)
  }

  private def run(
      works: Vector[FixtureWork],
      pairs: Seq[(String, String)],
      summaryWorks: Int
  ): RunResult = {
    val dir = Fixture.tempDir("drop")
    val in = Fixture.write(dir, works)
    val f = dir.resolve("pairs.jsonl")
    val lines = pairs.map((a, b) =>
      s"""{"windowId":"$wid","researcherA":"${id(a)}","researcherB":"${id(b)}"}"""
    )
    Files.writeString(f, lines.mkString("\n") + "\n")
    val cfg = Fixture
      .config(in, dir.resolve("out"), Vector(w))
      .copy(pathMaxHops = 3, pathPairsFile = Some(f.toString), summaryWorks = summaryWorks)
    AnalyticsRun.run(spark, cfg)
  }

  private def tableAt[A: ReadWriter](
      r: RunResult,
      t: OutputTable,
      window: Option[String]
  ): Vector[A] =
    r.manifest.outputs
      .find(o => o.table == t && o.windowId == window)
      .toVector
      .flatMap(o => spark.read.parquet(o.uri).collect().toVector)
      .map(row =>
        Json
          .decode[A](ujson.write(JsonRows.toJson(OutputKinds.of(t).get.schema, row)))
          .fold(e => throw new AssertionError(e.message), identity)
      )

  private lazy val r: RunResult = run(corpus, Seq(("A1", "A4"), ("A1", "C1")), summaryWorks = 3)

  private def summaries: Vector[SemanticSummary] =
    tableAt[SemanticSummary](r, OutputTable.SemanticSummaries, Some(wid)) ++
      tableAt[SemanticSummary](r, OutputTable.SemanticSummaries, None)

  test("the run completes: a drop is not a validation rejection and fails no invariant") {
    r.manifest.status shouldBe SparkRunStatus.Completed
    r.manifest.invariantFailures shouldBe empty
    val c = r.manifest.counts
    c("CHECK_SEMANTIC_SUMMARY_INVALID_VIOLATIONS") shouldBe 0L
    c("CHECK_SEMANTIC_WORK_SUMMARY_INVALID_VIOLATIONS") shouldBe 0L
    c("CHECK_SEMANTIC_WORK_COUNT_VIOLATIONS") shouldBe 0L
    c("CHECK_SEMANTIC_COMMUNITY_AND_PATH_COUNT_VIOLATIONS") shouldBe 0L
  }

  test("a picked work with no year is dropped and counted; the ranking is not refilled") {
    val c = r.manifest.counts
    c("WORKS") shouldBe 4L
    c(SemanticSummaries.WorkCandidates) shouldBe 3L
    c(SemanticSummaries.WorkDroppedNoYear) shouldBe 2L
    c("SEMANTIC_SUMMARIES_WORK") shouldBe 1L
    // the books balance: emitted + dropped = candidates = min(summaryWorks, WORKS)
    c("SEMANTIC_SUMMARIES_WORK") + c(SemanticSummaries.WorkDroppedNoYear) shouldBe
      c(SemanticSummaries.WorkCandidates)
    val works = summaries.filter(_.kind == SummaryKind.Work)
    works.map(_.subjectId) shouldBe Vector(Fixture.workId("conf/d/D1"))
    works.foreach { s =>
      s.facts("year").toIntOption shouldBe Some(2020)
      s.text should not include "no year"
    }
    // D2 (rank 4) did not take a dropped work's place
    works.map(_.subjectId) should not contain Fixture.workId("conf/d/D2")
  }

  test("a path that is not FOUND is dropped and counted; every emitted path has a length") {
    val c = r.manifest.counts
    c("PATH_EVIDENCE") shouldBe 2L
    c("PATH_STATUS_FOUND") shouldBe 1L
    c("PATH_STATUS_DIFFERENT_COMPONENTS") shouldBe 1L
    c(SemanticSummaries.PathCandidates) shouldBe 2L
    c(SemanticSummaries.PathDroppedNotFound) shouldBe 1L
    c("SEMANTIC_SUMMARIES_COLLABORATION_PATH") shouldBe 1L
    c("SEMANTIC_SUMMARIES_COLLABORATION_PATH") + c(SemanticSummaries.PathDroppedNotFound) shouldBe
      c(SemanticSummaries.PathCandidates)
    val paths = summaries.filter(_.kind == SummaryKind.CollaborationPath)
    paths.size shouldBe 1
    val p = paths.head
    (p.facts("researcherA"), p.facts("researcherB")) shouldBe canon("A1", "A4")
    p.facts("status") shouldBe "FOUND"
    p.facts("hopCount").toIntOption shouldBe Some(1)
    p.text should not include "different connected components"
    // the dropped path's evidence row is still written: only its summary is withheld
    val ev = tableAt[PathEvidence](r, OutputTable.PathEvidence, Some(wid))
    ev.map(_.status).toSet shouldBe Set(PathStatus.Found, PathStatus.DifferentComponents)
  }

  test(
    "the drop counters are recorded as 0 when nothing is dropped, and the limitation is stated"
  ) {
    val all = run(
      Vector(work("D1", Some(2020), "A1", "A2", "A3"), work("D2", Some(2020), "A3", "A4")),
      Seq(("A1", "A4")),
      summaryWorks = 20
    )
    all.manifest.status shouldBe SparkRunStatus.Completed
    val c = all.manifest.counts
    c(SemanticSummaries.WorkCandidates) shouldBe 2L
    c(SemanticSummaries.WorkDroppedNoYear) shouldBe 0L
    c(SemanticSummaries.PathCandidates) shouldBe 1L
    c(SemanticSummaries.PathDroppedNotFound) shouldBe 0L
    c("SEMANTIC_SUMMARIES_COLLABORATION_PATH") shouldBe 1L
    val spec = all.manifest.algorithms.find(_.algorithm == "graph-export-and-semantic-context").get
    spec.limitations.exists(l =>
      l.contains(SemanticSummaries.WorkDroppedNoYear) &&
        l.contains(SemanticSummaries.PathDroppedNotFound)
    ) shouldBe true
  }

  test("only-not-FOUND paths: no path summary is written, and the run still completes") {
    val none = run(
      Vector(work("D1", Some(2020), "A1", "A2"), work("D2", Some(2020), "C1", "C2")),
      Seq(("A1", "C1"), ("A2", "C2")),
      summaryWorks = 20
    )
    none.manifest.status shouldBe SparkRunStatus.Completed
    none.manifest.invariantFailures shouldBe empty
    val c = none.manifest.counts
    c(SemanticSummaries.PathCandidates) shouldBe 2L
    c(SemanticSummaries.PathDroppedNotFound) shouldBe 2L
    c.getOrElse("SEMANTIC_SUMMARIES_COLLABORATION_PATH", 0L) shouldBe 0L
    tableAt[SemanticSummary](none, OutputTable.SemanticSummaries, Some(wid))
      .filter(_.kind == SummaryKind.CollaborationPath) shouldBe empty
  }
}
