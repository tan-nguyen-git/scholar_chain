package scholarchain.hadoop

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path as NioPath}

import scala.jdk.CollectionConverters.*

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.Path
import org.scalatest.funsuite.AnyFunSuite
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.hadoop.common.*
import scholarchain.hadoop.normalize.*
import scholarchain.hadoop.runtime.{InputRules, Jobs}
import scholarchain.hadoop.testkit.Fx

/** Feature tests for Phase 4 repair R5: F-R3 (per-job optional inputs), F-R4 (J02 year), F-R6. */
final class RepairR5Spec extends AnyFunSuite {
  private val tmp: NioPath = Fx.tempDir("sc-r5-")
  private val conf = Jobs.localConf(Fx.tempDir("sc-r5-hadoop-").toString)
  private def hp(p: NioPath): Path = new Path(p.toUri)
  private def cfg(): RunConfig = Fx.cfg().copy(inputRoot = None)
  private def out(n: String): Path = hp(tmp.resolve("out-" + n))

  // ---- F-R3 -------------------------------------------------------------------------------

  test("F-R3: optional names are per job; only J09 has any, and only pairs/topics/institutions") {
    assert(InputRules.NoOptional.isEmpty)
    assert(InputRules.ExportOptional == Set("pairs", "topics", "institutions"))
    val p = (n: String) => new Path("/x/" + n)
    Seq("pairs", "topics", "institutions").foreach(n =>
      assert(InputRules.isOptional(p(n), InputRules.ExportOptional), n)
    )
    Seq("rejects", "matches", "conflicts", "works", "teams").foreach(n =>
      assert(!InputRules.isOptional(p(n), InputRules.ExportOptional), n)
    )
    Seq("pairs", "rejects", "works").foreach(n =>
      assert(!InputRules.isOptional(p(n), InputRules.NoOptional), n)
    )
  }

  private def mustFail(thunk: => Any, name: String): Unit = {
    val e = intercept[IllegalStateException](thunk)
    assert(e.getMessage.contains("required input absent"), e.getMessage)
    assert(e.getMessage.contains("empty upstream stage"), e.getMessage)
    assert(e.getMessage.contains(name), e.getMessage): Unit
  }

  test("F-R3: an absent directory named pairs or rejects fails every job that does not list it") {
    val root = tmp.resolve("r3-none")
    def d(n: String) = hp(root.resolve("x").resolve(n))
    val c = cfg()
    // J07 given only an absent .../rejects (and J03/J04/J08/J01/J02 given absent pairs/rejects)
    mustFail(Jobs.team(conf, c, Seq(d("rejects")), out("j07")), "rejects")
    mustFail(Jobs.team(conf, c, Seq(d("pairs")), out("j07b")), "pairs")
    mustFail(Jobs.exactIndex(conf, c, Seq(d("topics")), out("j03")), "topics")
    mustFail(Jobs.exactJoin(conf, c, Seq(d("conflicts")), out("j04")), "conflicts")
    mustFail(Jobs.pairs(conf, c, Seq(d("pairs")), out("j08")), "pairs")
    mustFail(Jobs.dblpExtract(conf, c, Seq(d("rejects")), out("j01")), "rejects")
    mustFail(
      Jobs.sourceNormalize(
        conf,
        c.copy(datasetId = "openalex"),
        "openalex",
        Seq(d("pairs")),
        out("j02")
      ),
      "pairs"
    )
    // J09 does not list rejects, matches or conflicts either
    mustFail(Jobs.graphExport(conf, c, Seq(d("rejects")), out("j09r")), "rejects")
    mustFail(Jobs.graphExport(conf, c, Seq(d("matches")), out("j09m")), "matches")
  }

  test("F-R3: presentInputs honours the optional set it is given") {
    val absent = new Path(tmp.resolve("r3-pi/pairs").toUri)
    intercept[IllegalStateException](Jobs.presentInputs(conf, Seq(absent)))
    val (present, abs) = Jobs.presentInputs(conf, Seq(absent), InputRules.ExportOptional)
    assert(abs == Seq(absent) && present.size == 1)
  }

  // ---- F-R6 -------------------------------------------------------------------------------

  test("F-R6: absent paths survive a comma, a space and a count of one or more") {
    val c = new Configuration(false)
    assert(InputRules.absentCount(c) == 0 && InputRules.absent(c).isEmpty)
    val ps = Seq(new Path("/a,b/pairs"), new Path("/c d/topics"), new Path("/e/institutions"))
    InputRules.setAbsent(c, ps)
    assert(InputRules.absentCount(c) == 3)
    assert(InputRules.absent(c) == ps.map(_.toString))
  }

  // ---- F-R4 -------------------------------------------------------------------------------

  private def runLogic(logic: JsonNormalizeLogic, ds: String, json: String): Fx.Capture = {
    val em = new Fx.Capture
    logic.map(Fx.cfg(datasetId = ds, version = "v"), em, "w.json", 7L, json)
    em
  }
  private def works(em: Fx.Capture) =
    em.values("works").map(v => WorkLine.decode(v).toOption.get.work)

  private def files(dir: String, prefix: String): Vector[NioPath] = {
    val s = Files.list(Fx.samples.resolve(dir))
    try
      s.iterator().asScala.toVector.filter(_.getFileName.toString.startsWith(prefix)).sorted
    finally s.close()
  }

  test("F-R4: the real bounded OpenAlex and Crossref samples keep their years, no year lines") {
    val oa = files("openalex", "work-")
    val cr = files("crossref", "10.")
    assert(oa.nonEmpty && cr.nonEmpty)
    oa.foreach { f =>
      val em = runLogic(new OpenAlexNormalizeLogic, "openalex", Files.readString(f, UTF_8))
      assert(em.counts(Ctr.YearUnparsable) == 0L && em.counts(Ctr.Rejected) == 0L, f.toString)
      assert(works(em).head.year.isDefined, f.toString)
    }
    cr.foreach { f =>
      val em = runLogic(new CrossrefNormalizeLogic, "crossref", Files.readString(f, UTF_8))
      assert(em.counts(Ctr.YearUnparsable) == 0L && em.counts(Ctr.Rejected) == 0L, f.toString)
      assert(works(em).head.year.isDefined, f.toString)
    }
  }

  private val BadYears: Seq[(String, String)] = Seq(
    "\"abc\"" -> "abc",
    "\"\"" -> "",
    "2020.5" -> "2020.5",
    "99999" -> "99999",
    "999" -> "999",
    "-5" -> "-5",
    "\"٢٠٢٠\"" -> "٢٠٢٠",
    "true" -> "true"
  )

  private def checkBad(em: Fx.Capture, n: Int, label: String): Unit = {
    assert(em.counts(Ctr.YearUnparsable) == n.toLong, label)
    assert(em.counts(Ctr.Rejected) == 0L && em.counts(Ctr.Accepted) == n.toLong, label)
    val ws = works(em)
    assert(ws.size == n && ws.forall(_.year.isEmpty), label)
    val rejects = em.values("rejects").map(l => Json.decode[RejectedRecord](l).toOption.get)
    assert(rejects.size == n, label)
    assert(
      rejects.forall(r => r.reason == RejectReason.InvalidValue && r.detail.contains("year")),
      label
    )
  }

  private def oaWith(year: String) =
    s"""{"id":"https://openalex.org/W9","title":"T","doi":null,"publication_year":$year,
       |"authorships":[{"author":{"id":"https://openalex.org/A1","display_name":"Ann Lee"},
       |"raw_author_name":"Ann Lee","institutions":[]}]}""".stripMargin

  test("F-R4: OpenAlex bad years keep the work without a year, one INVALID_VALUE line each") {
    val em = new Fx.Capture
    BadYears.foreach(y =>
      new OpenAlexNormalizeLogic()
        .map(Fx.cfg(datasetId = "openalex", version = "v"), em, "w.json", 7L, oaWith(y._1))
    )
    checkBad(em, BadYears.size, "openalex")
  }

  test("F-R4: OpenAlex valid, string, null and absent years are quiet") {
    val em = new Fx.Capture
    val l = new OpenAlexNormalizeLogic()
    val c = Fx.cfg(datasetId = "openalex", version = "v")
    Seq("2020", "\"2021\"", "2020.0", "null").zipWithIndex.foreach((y, i) =>
      l.map(c, em, "w.json", i.toLong, oaWith(y))
    )
    l.map(c, em, "w.json", 9L, oaWith("1").replace("\"publication_year\":1,", ""))
    assert(em.counts(Ctr.YearUnparsable) == 0L && em.values("rejects").isEmpty)
    assert(works(em).map(_.year) == Vector(Some(2020), Some(2021), Some(2020), None, None))
  }

  private def crWith(parts: String) =
    s"""{"message":{"DOI":"10.5555/y","title":["T"],"issued":{"date-parts":$parts},
       |"author":[{"given":"Ann","family":"Lee"}]}}""".stripMargin

  test("F-R4: Crossref bad years keep the work without a year; null and empty parts are quiet") {
    val em = new Fx.Capture
    BadYears.foreach(y =>
      new CrossrefNormalizeLogic()
        .map(
          Fx.cfg(datasetId = "crossref", version = "v"),
          em,
          "w.json",
          7L,
          crWith(s"[[${y._1}]]")
        )
    )
    checkBad(em, BadYears.size, "crossref")
    val q = new Fx.Capture
    val l = new CrossrefNormalizeLogic()
    Seq("[[2020,5]]", "[[null]]", "[[]]", "[]").foreach(p =>
      l.map(Fx.cfg(datasetId = "crossref", version = "v"), q, "w.json", 1L, crWith(p))
    )
    assert(q.counts(Ctr.YearUnparsable) == 0L && q.values("rejects").isEmpty)
    assert(works(q).map(_.year) == Vector(Some(2020), None, None, None))
  }

  private def orcidWith(year: String) =
    s"""{"orcid-identifier":{"path":"0000-0002-1825-0097"},"activities-summary":{"works":{"group":[
       |{"external-ids":{"external-id":[{"external-id-type":"doi","external-id-value":"10.5555/abc"}]},
       | "work-summary":[{"put-code":6,"title":{"title":{"value":"With doi"}},
       |"publication-date":{"year":{"value":$year}}}]}]}}}""".stripMargin

  test("F-R4: ORCID bad years keep the work without a year; a valid year is kept") {
    val em = new Fx.Capture
    BadYears.foreach(y =>
      new OrcidNormalizeLogic()
        .map(Fx.cfg(datasetId = "orcid", version = "v"), em, "p.json", 7L, orcidWith(y._1))
    )
    checkBad(em, BadYears.size, "orcid")
    val ok = runLogic(new OrcidNormalizeLogic, "orcid", orcidWith("\"2021\""))
    assert(works(ok).head.year.contains(2021) && ok.counts(Ctr.YearUnparsable) == 0L)
  }

  test("F-R4: a bad year on a work rejected for another reason writes no year line") {
    val em =
      runLogic(new OpenAlexNormalizeLogic, "openalex", oaWith("\"abc\"").replace("\"T\"", "null"))
    assert(em.counts(Ctr.YearUnparsable) == 0L && em.counts(Ctr.Rejected) == 1L)
    assert(em.values("rejects").size == 1)
  }
}
