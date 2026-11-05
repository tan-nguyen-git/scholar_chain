package scholarchain.integration

import java.nio.file.{Files, Path as NioPath}

import org.apache.hadoop.mapreduce.Job
import org.scalatest.BeforeAndAfterAll
import org.scalatest.funsuite.AnyFunSuite
import scholarchain.adversarial.AdvSupport.*
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.hadoop.common.Ctr
import scholarchain.hadoop.runtime.{InputRules, Jobs, StageReport}
import scholarchain.hadoop.testkit.Fx

/**
 * Cross-module checks of Phase 4 repair R5 (per-job optional inputs, J02 year rule) and of the
 * documented F-R1 consequence (an empty upstream stage fails the downstream stage).
 */
final class R5InputRulesAndYearSpec extends AnyFunSuite with BeforeAndAfterAll {
  private val tmp: NioPath = Fx.tempDir("int-r5-")
  override protected def afterAll(): Unit = { deleteTree(tmp); super.afterAll() }

  private val c = cfg(partitions = 2, large = 1000, max = 2000)
  private val conf = Jobs.localConf(tmp.resolve("hadoop-tmp").toString)

  private def counters(job: Job): Map[String, Long] = StageReport.counters(job).toMap

  private lazy val j01: NioPath = {
    val in = dblpFile(
      tmp,
      "r5.xml",
      (1 to 6)
        .map(i =>
          article(
            s"conf/r5/W$i",
            Seq(s"Alpha Name$i", s"Beta Name$i", "Gamma Shared"),
            extra = s"<ee>https://doi.org/10.1000/r5$i</ee>"
          )
        )
        .mkString("\n")
    )
    val out = tmp.resolve("j01")
    Jobs.run(Jobs.dblpExtract(conf, c, Seq(hp(in)), hp(out)))
    out
  }

  private def mustFail(thunk: => Any, needle: String): Unit = {
    val e = intercept[IllegalStateException](thunk)
    assert(e.getMessage.contains(needle), e.getMessage)
  }

  // ---- F-R3: required directories named like optional ones ---------------------------------

  test("J07 fed a required directory literally named pairs or rejects fails when it is absent") {
    for (n <- Seq("pairs", "rejects", "topics", "institutions"))
      mustFail(
        Jobs.team(conf, c, Seq(hp(tmp.resolve("none").resolve(n))), hp(tmp.resolve("o-j07-" + n))),
        n
      )
    assert(!Files.exists(tmp.resolve("o-j07-pairs")) && !Files.exists(tmp.resolve("o-j07-rejects")))
  }

  test("J09 with an absent rejects or matches input fails, even beside a present works") {
    val works = hp(j01.resolve("works"))
    for (n <- Seq("rejects", "matches", "conflicts"))
      mustFail(
        Jobs.graphExport(
          conf,
          c,
          Seq(works, hp(tmp.resolve("none").resolve(n))),
          hp(tmp.resolve("o-j09-" + n))
        ),
        n
      )
  }

  test(
    "J09 with absent pairs, topics and institutions still completes; ABSENT_INPUTS == 1 for pairs"
  ) {
    val teamOut = tmp.resolve("j07-for-j09")
    Jobs.run(Jobs.team(conf, c, Seq(hp(j01.resolve("works"))), hp(teamOut)))
    val job = Jobs.run(
      Jobs.graphExport(
        conf,
        c,
        Seq(
          hp(j01.resolve("works")),
          hp(teamOut.resolve("teams")),
          hp(tmp.resolve("none").resolve("pairs"))
        ),
        hp(tmp.resolve("o-j09-ok"))
      )
    )
    assert(counters(job).getOrElse(Ctr.AbsentInputs, 0L) == 1L)
    val absent = InputRules.absent(job.getConfiguration)
    assert(absent.size == 1 && absent.head.endsWith("pairs"), absent.toString)
  }

  // ---- F-R1 consequence, pinned (documents current behavior, not a claim it is desirable) ----

  test("F-R1: J04 fails with 'empty upstream stage' when J03 wrote no index directory") {
    val in = dblpFile(
      tmp,
      "noids.xml",
      (1 to 4).map(i => article(s"conf/n/W$i", Seq(s"Solo Name$i", s"Duo Name$i"))).mkString("\n")
    )
    val a = tmp.resolve("noids-j01")
    Jobs.run(Jobs.dblpExtract(conf, c, Seq(hp(in)), hp(a)))
    val j03 = tmp.resolve("noids-j03")
    Jobs.run(Jobs.exactIndex(conf, c, Seq(hp(a.resolve("works"))), hp(j03)))
    assert(!Files.exists(j03.resolve("index")), "premise: J03 left no index directory")
    mustFail(
      Jobs.exactJoin(conf, c, Seq(hp(j03.resolve("index"))), hp(tmp.resolve("noids-j04"))),
      "empty upstream stage"
    )
  }

  // ---- F-R4: J02 year rule -----------------------------------------------------------------

  test(
    "J02 over the real bounded OpenAlex and Crossref samples: YEAR_UNPARSABLE == 0, counts unchanged"
  ) {
    val oa = Jobs.run(
      Jobs.sourceNormalize(
        conf,
        cfg("openalex", "api-2026-11-04"),
        "openalex",
        Seq(hp(repo.resolve("datasets/samples/openalex"))),
        hp(tmp.resolve("real-oa"))
      )
    )
    val cr = Jobs.run(
      Jobs.sourceNormalize(
        conf,
        cfg("crossref", "api-2026-11-04"),
        "crossref",
        Seq(hp(repo.resolve("datasets/samples/crossref"))),
        hp(tmp.resolve("real-cr"))
      )
    )
    val a = counters(oa)
    val b = counters(cr)
    assert(a.getOrElse(Ctr.YearUnparsable, 0L) == 0L && b.getOrElse(Ctr.YearUnparsable, 0L) == 0L)
    assert(a(Ctr.Input) == 10L && a(Ctr.Accepted) == 5L && a(Ctr.Rejected) == 5L, a.toString)
    assert(b(Ctr.Input) == 5L && b(Ctr.Accepted) == 5L, b.toString)
    // every reject line of the real OpenAlex run is the unsupported-type reject, none is a year
    val rejects =
      Fx.lines(tmp.resolve("real-oa/rejects")).map(Json.decode[RejectedRecord](_).toOption.get)
    assert(rejects.forall(_.reason == RejectReason.UnsupportedRecordType), rejects.toString)
  }

  test(
    "J02 synthetic bad years keep the works without a year and write one INVALID_VALUE line each"
  ) {
    val dir = tmp.resolve("bad-years")
    Files.createDirectories(dir)
    val years = Seq("\"abc\"", "2020.5", "99999", "\"٢٠٢٠\"")
    years.zipWithIndex.foreach { (y, i) =>
      Files.writeString(
        dir.resolve(s"work-bad$i.json"),
        s"""{"id":"https://openalex.org/W${100 + i}","title":"T$i","doi":null,"publication_year":$y,
           |"authorships":[{"author":{"id":"https://openalex.org/A1","display_name":"Ann Lee"},
           |"raw_author_name":"Ann Lee","institutions":[]}]}""".stripMargin
      )
    }
    val job = Jobs.run(
      Jobs.sourceNormalize(
        conf,
        cfg("openalex", "api-2026-11-04"),
        "openalex",
        Seq(hp(dir)),
        hp(tmp.resolve("bad-years-out"))
      )
    )
    val k = counters(job)
    assert(k(Ctr.YearUnparsable) == 4L, k.toString)
    assert(k(Ctr.Accepted) == 4L && k.getOrElse(Ctr.Rejected, 0L) == 0L, k.toString)
    val works = Fx.lines(tmp.resolve("bad-years-out/works"))
    assert(works.size == 4)
    assert(works.forall(_.contains("\"year\":null")), works.map(_.take(200)).toString)
    val rejects =
      Fx.lines(tmp.resolve("bad-years-out/rejects"))
        .map(Json.decode[RejectedRecord](_).toOption.get)
    assert(rejects.size == 4)
    assert(rejects.forall(r => r.reason == RejectReason.InvalidValue && r.detail.contains("year")))
  }
}
