package scholarchain.hadoop

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path as NioPath}

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.Path
import org.scalatest.funsuite.AnyFunSuite
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.hadoop.common.*
import scholarchain.hadoop.extract.{DblpCohortExtractLogic, DblpExtractLogic}
import scholarchain.hadoop.runtime.{InputRules, JobMain, Jobs, StageReport}
import scholarchain.hadoop.testkit.Fx

/**
 * Feature tests for Phase 4 repair R3: F1 (absent inputs), F4 (unparsable year), F5 (group size
 * counters), F6 (WORKS_WITHOUT_EXACT_ID), F-A (SKIPPED_UNKNOWN_ELEMENT counts top-level only).
 */
final class RepairR3Spec extends AnyFunSuite {
  private lazy val tmp: NioPath = Fx.tempDir("sc-r3-")
  private val conf = Jobs.localConf(Fx.tempDir("sc-r3-hadoop-").toString)
  private def hp(p: NioPath): Path = new Path(p.toUri)
  private val Header =
    "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<!DOCTYPE dblp SYSTEM \"dblp.dtd\">\n<dblp>\n"

  private def article(key: String, authors: Seq[String], year: String = "2020") =
    s"""<article key="$key">""" + authors.map(a => s"<author>$a</author>").mkString +
      s"<title>A Title.</title><year>$year</year></article>"

  private def file(rel: String, body: String): NioPath = {
    val f = tmp.resolve(rel)
    Files.createDirectories(f.getParent)
    Files.write(f, (Header + body + "\n</dblp>\n").getBytes(UTF_8))
    f
  }

  private def cfg(): RunConfig = Fx.cfg().copy(inputRoot = None)

  private def counters(job: org.apache.hadoop.mapreduce.Job): Map[String, Long] = {
    Jobs.run(job)
    StageReport.counters(job).toMap
  }

  private def j01(name: String, body: String): NioPath = {
    val out = tmp.resolve(name)
    Jobs.run(Jobs.dblpExtract(conf, cfg(), Seq(hp(file(name + ".xml", body))), hp(out)))
    out
  }

  private def failsNamingPath(thunk: => Any, path: NioPath): Unit = {
    val e = intercept[IllegalStateException](thunk)
    assert(e.getMessage.contains("required input absent"), e.getMessage)
    assert(e.getMessage.contains(path.getFileName.toString), e.getMessage)
  }

  // ---- F1 ---------------------------------------------------------------------------------

  test(
    "F1 rule: only J09 has optional inputs (pairs, topics, institutions); the rest are required"
  ) {
    Seq("pairs", "topics", "institutions").foreach(n =>
      assert(InputRules.isOptional(new Path("/x/" + n), InputRules.ExportOptional), n)
    )
    Seq("rejects", "matches", "conflicts", "works", "teams", "index", "raw", "dblp.xml").foreach(
      n => assert(!InputRules.isOptional(new Path("/x/" + n), InputRules.ExportOptional), n)
    )
  }

  test("F1: a missing or misspelled required input fails J01, J02, J03, J04, J07, J08 and J09") {
    val c = cfg()
    val nothing = tmp.resolve("f1-nothing")
    val works = nothing.resolve("works")
    val teams = nothing.resolve("teams")
    val index = nothing.resolve("index")
    val out = (n: String) => hp(tmp.resolve("f1-out-" + n))
    failsNamingPath(
      Jobs.dblpExtract(conf, c, Seq(hp(nothing.resolve("dblp.xml"))), out("j01")),
      nothing.resolve("dblp.xml")
    )
    failsNamingPath(
      Jobs.sourceNormalize(
        conf,
        c.copy(datasetId = "openalex"),
        "openalex",
        Seq(hp(nothing.resolve("oa"))),
        out("j02")
      ),
      nothing.resolve("oa")
    )
    failsNamingPath(Jobs.exactIndex(conf, c, Seq(hp(works)), out("j03")), works)
    failsNamingPath(Jobs.exactJoin(conf, c, Seq(hp(index)), out("j04")), index)
    failsNamingPath(Jobs.team(conf, c, Seq(hp(works)), out("j07")), works)
    failsNamingPath(Jobs.pairs(conf, c, Seq(hp(teams)), out("j08")), teams)
    failsNamingPath(Jobs.graphExport(conf, c, Seq(hp(works), hp(teams)), out("j09")), works)
  }

  test(
    "F1: J09 with works and teams but without pairs runs; ABSENT_INPUTS counts the absent pairs"
  ) {
    val a = j01(
      "f1-solo",
      article("conf/g/S1", Seq("Ann Lee")) + "\n" + article("conf/g/S2", Seq("Bo Li"))
    )
    val teamOut = tmp.resolve("f1-solo-j07")
    Jobs.run(Jobs.team(conf, cfg(), Seq(hp(a.resolve("works"))), hp(teamOut)))
    val missingPairs = tmp.resolve("f1-solo-j08/pairs")
    val job = Jobs.graphExport(
      conf,
      cfg(),
      Seq(hp(a.resolve("works")), hp(teamOut.resolve("teams")), hp(missingPairs)),
      hp(tmp.resolve("f1-solo-j09"))
    )
    val ctr = counters(job)
    assert(ctr(Ctr.AbsentInputs) == 1L, ctr.toString)
    assert(
      InputRules.absent(job.getConfiguration).map(_.endsWith("f1-solo-j08/pairs")) == Seq(true)
    )
    // but without teams the same stage fails
    failsNamingPath(
      Jobs.graphExport(
        conf,
        cfg(),
        Seq(hp(a.resolve("works")), hp(teamOut.resolve("no-teams")), hp(missingPairs)),
        hp(tmp.resolve("f1-solo-j09b"))
      ),
      teamOut.resolve("no-teams")
    )
  }

  test("F1: _stage.json lists the absent optional inputs; a missing required input fails JobMain") {
    val xml = file("f1-main.xml", article("conf/g/M1", Seq("Ann Lee")))
    val root = tmp.resolve("f1-main-root").toString
    val base = Array(s"root=$root", "run=" + Fx.RunId, s"tmp=${tmp.resolve("f1-main-tmp")}")
    JobMain.main(Array("job=dblp-extract", s"in=$xml") ++ base)
    def stage(job: String): NioPath =
      tmp.resolve(s"f1-main-root/hadoop/v1/$job/dataset=dblp/snapshot=2026-11-01/run=${Fx.RunId}")
    JobMain.main(Array("job=team", s"in=${stage("dblp-extract")}/works") ++ base)
    val missing = s"${stage("pairs")}/pairs"
    JobMain.main(
      Array(
        "job=export",
        s"in=${stage("dblp-extract")}/works,${stage("team")}/teams,$missing"
      ) ++ base
    )
    val report = ujson.read(Files.readString(stage("export").resolve("_stage.json")))
    assert(report("absentInputs").arr.map(_.str).toVector == Vector(missing))
    assert(report("counters")(Ctr.AbsentInputs).num == 1.0)
    val team = ujson.read(Files.readString(stage("team").resolve("_stage.json")))
    assert(team("absentInputs").arr.isEmpty)
    val e = intercept[IllegalStateException](
      JobMain.main(
        Array(
          "job=team",
          s"in=${stage("dblp-extract")}/wrks",
          "run=" + Fx.RunId.dropRight(1) + "d"
        ) ++
          Array(s"root=$root", s"tmp=${tmp.resolve("f1-main-tmp")}")
      )
    )
    assert(e.getMessage.contains("required input absent"))
  }

  // ---- F4 ---------------------------------------------------------------------------------

  test("F4: an unparsable or out-of-range DBLP year is a field-level INVALID_VALUE line, counted") {
    val bad = Seq("abc", "", "2020.5", "20201", "999", "-5", "99999999999999")
    val em = new Fx.Capture
    val logic = new DblpExtractLogic
    bad.zipWithIndex.foreach { (y, i) =>
      logic.map(Fx.cfg(), em, "/d/dblp.xml", i * 100L, article(s"journals/x/Y$i", Seq("A B"), y))
    }
    logic.map(Fx.cfg(), em, "/d/dblp.xml", 900L, article("journals/x/Ok", Seq("A B"), " 2020 "))
    logic.map(
      Fx.cfg(),
      em,
      "/d/dblp.xml",
      901L,
      """<article key="journals/x/None"><author>A B</author><title>T.</title></article>"""
    )
    assert(em.counts(Ctr.YearUnparsable) == bad.size.toLong)
    assert(em.counts(Ctr.Rejected) == 0L && em.counts(Ctr.Accepted) == bad.size + 2L)
    val works = em.values("works").map(v => WorkLine.decode(v).toOption.get)
    assert(works.size == bad.size + 2)
    assert(works.count(_.work.year.contains(2020)) == 1)
    assert(works.count(_.work.year.isEmpty) == bad.size + 1)
    val rejects = em.values("rejects").map(l => Json.decode[RejectedRecord](l).toOption.get)
    assert(rejects.size == bad.size)
    assert(rejects.forall(_.reason == RejectReason.InvalidValue))
    assert(rejects.forall(_.detail.contains("year")))
    assert(rejects.map(_.recordKey).toSet.flatten.size == bad.size)
  }

  test(
    "F4: the cohort reader reports a bad year the same way and keeps a null or absent year quiet"
  ) {
    def row(year: String) =
      s"""{"dblp_key":"journals/x/C","title":"T","record_type":"article"$year,"authors":[{"name":"A B"}]}"""
    val em = new Fx.Capture
    val logic = new DblpCohortExtractLogic
    Seq(
      ""","year":"abc"""",
      ""","year":2020.5""",
      ""","year":99999""",
      ""","year":true"""
    ).zipWithIndex.foreach((y, i) => logic.map(Fx.cfg(), em, "c.jsonl", i.toLong, row(y)))
    Seq("", ""","year":null""", ""","year":2021""", ""","year":"2022"""").zipWithIndex
      .foreach((y, i) => logic.map(Fx.cfg(), em, "c.jsonl", 10L + i, row(y)))
    assert(em.counts(Ctr.YearUnparsable) == 4L)
    assert(em.counts(Ctr.Rejected) == 0L && em.counts(Ctr.Accepted) == 8L)
    val years = em.values("works").map(v => WorkLine.decode(v).toOption.get.work.year)
    assert(years.flatten.sorted == Vector(2021, 2022))
  }

  // ---- F5 ---------------------------------------------------------------------------------

  test("F5: Ctr.withMaxGroupValues takes the maximum of the per-task counters") {
    val m = Ctr.withMaxGroupValues(
      Map(Ctr.maxGroupValuesOfTask(0) -> 3L, Ctr.maxGroupValuesOfTask(2) -> 17L, "X" -> 1L)
    )
    assert(m(Ctr.MaxGroupValues) == 17L && m("X") == 1L)
    assert(Ctr.withMaxGroupValues(Map("X" -> 1L)) == Map("X" -> 1L))
  }

  test("F5: J07 and J08 report the largest reduce group and the groups above the threshold") {
    val wide = article("conf/g/Wide", Seq("A One", "B Two", "C Three", "D Four", "E Five"))
    val body = wide + "\n" + article("conf/g/Pair1", Seq("A One", "B Two")) + "\n" +
      article("conf/g/Pair2", Seq("A One", "B Two"))
    val a = j01("f5", body)
    val small = new Configuration(conf)
    small.setInt("scholarchain.largeGroup.threshold", 3)
    val j7 = Jobs.team(small, cfg(), Seq(hp(a.resolve("works"))), hp(tmp.resolve("f5-j07")))
    val c7 = counters(j7)
    assert(c7(Ctr.MaxGroupValues) == 5L, c7.toString)
    assert(c7(Ctr.LargeGroupRecords) == 1L, c7.toString)
    val j8 =
      Jobs.pairs(small, cfg(), Seq(hp(tmp.resolve("f5-j07/teams"))), hp(tmp.resolve("f5-j08")))
    val c8 = counters(j8)
    assert(c8(Ctr.MaxGroupValues) >= 1L, c8.toString)
    assert(c8.getOrElse(Ctr.LargeGroupRecords, 0L) == 0L)
    // the default threshold (100) flags nothing here
    val j7d = Jobs.team(conf, cfg(), Seq(hp(a.resolve("works"))), hp(tmp.resolve("f5-j07d")))
    val c7d = counters(j7d)
    assert(c7d(Ctr.MaxGroupValues) == 5L && c7d.getOrElse(Ctr.LargeGroupRecords, 0L) == 0L)
    // output and spec counters are unchanged by tracking
    assert(c7d(Ctr.Input) == c7(Ctr.Input) && c7d(Ctr.Accepted) == c7(Ctr.Accepted))
  }

  // ---- F-A --------------------------------------------------------------------------------

  test("F-A: SKIPPED_UNKNOWN_ELEMENT counts a top-level unknown element once, not its children") {
    val body =
      "<foo><title>t</title></foo>\n" + article("journals/x/U1", Seq("Ann Lee")) + "\n" +
        "<bar a=\"x>y\"><baz/><baz>q</baz></bar>\n" + article("journals/x/U2", Seq("Bo Li")) +
        "\n<qux/>\n<deep><a><b><c>1</c></b></a></deep>\n" + article("journals/x/U3", Seq("Cy Dee"))
    val f = file("fa.xml", body)
    val seen = Seq(None, Some(25L), Some(61L), Some(90L), Some(1000L)).map { split =>
      val out = tmp.resolve(s"fa-${split.getOrElse(0L)}")
      val job = Jobs.dblpExtract(conf, cfg(), Seq(hp(f)), hp(out), maxSplitBytes = split)
      val ctr = counters(job)
      assert(ctr(Ctr.Accepted) == 3L && ctr(Ctr.Rejected) == 0L)
      ctr.getOrElse(Ctr.SkippedUnknownElement, 0L)
    }
    assert(seen.forall(_ == 4L), seen.toString) // foo, bar, qux, deep
  }
}
