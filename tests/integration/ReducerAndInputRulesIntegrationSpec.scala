package scholarchain.integration

import java.nio.file.{Files, Path as NioPath}

import org.apache.hadoop.mapreduce.{Job, JobCounter, TaskCounter}
import org.scalatest.BeforeAndAfterAll
import org.scalatest.funsuite.AnyFunSuite
import scholarchain.adversarial.AdvSupport.*
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.hadoop.common.Ctr
import scholarchain.hadoop.runtime.{ExportPartitioner, Jobs, PartitionKeyPartitioner, StageReport}
import scholarchain.hadoop.testkit.Fx

/**
 * Cross-module checks of the reduce stages J03, J04, J07, J08, J09 on the real local runner:
 * launched reducers equal the configured count, the partitioner classes are exact, records spread
 * over more than one reducer partition, and the input rules (required inputs fail, optional `pairs`
 * may be absent and is counted).
 */
final class ReducerAndInputRulesIntegrationSpec extends AnyFunSuite with BeforeAndAfterAll {
  private val tmp: NioPath = Fx.tempDir("int-reducers-")
  override protected def afterAll(): Unit = { deleteTree(tmp); super.afterAll() }

  private val Reducers = 4
  private val c = cfg(partitions = Reducers, large = 1000, max = 2000)
  private val conf = Jobs.localConf(tmp.resolve("hadoop-tmp").toString)

  private def launchedReduces(job: Job): Long =
    job.getCounters.findCounter(JobCounter.TOTAL_LAUNCHED_REDUCES).getValue

  private def nonEmptyParts(dir: NioPath): Int =
    listFiles(dir).count(f => f.getFileName.toString.endsWith(".gz") && Fx.gzLines(f).nonEmpty)

  /**
   * 60 works with 4 authors each. Works i and i+30 share one DOI, so J03 has rows and J04 has
   * matches.
   */
  private lazy val input: NioPath = {
    val body = (1 to 60)
      .map(i =>
        article(
          s"conf/r/W$i",
          (0 until 4).map(k => s"Writer Name${(i + k * 7) % 53}"),
          title = s"Title $i.",
          extra = s"<ee>https://doi.org/10.1000/r${(i - 1) % 30 + 1}</ee>"
        )
      )
      .mkString("\n")
    dblpFile(tmp, "many.xml", body)
  }

  private final case class Run(
      j01: NioPath,
      j03: NioPath,
      j04: NioPath,
      j07: NioPath,
      j08: NioPath,
      j09: NioPath,
      jobs: Map[String, Job]
  )

  private lazy val run: Run = {
    val root = tmp.resolve("run")
    val j01 = root.resolve("j01")
    val works = hp(j01.resolve("works"))
    Jobs.run(Jobs.dblpExtract(conf, c, Seq(hp(input)), hp(j01)))
    val j03 = root.resolve("j03")
    val j03Job = Jobs.run(Jobs.exactIndex(conf, c, Seq(works), hp(j03)))
    val j04 = root.resolve("j04")
    val j04Job = Jobs.run(Jobs.exactJoin(conf, c, Seq(hp(j03.resolve("index"))), hp(j04)))
    val j07 = root.resolve("j07")
    val j07Job = Jobs.run(Jobs.team(conf, c, Seq(works), hp(j07)))
    val j08 = root.resolve("j08")
    val j08Job = Jobs.run(Jobs.pairs(conf, c, Seq(hp(j07.resolve("teams"))), hp(j08)))
    val j09 = root.resolve("j09")
    val j09Job = Jobs.run(
      Jobs.graphExport(
        conf,
        c,
        Seq(works, hp(j07.resolve("teams")), hp(j08.resolve("pairs"))),
        hp(j09)
      )
    )
    scholarchain.hadoop.graphexport.ExportManifests.write(conf, j09.toString, c).foreach(_ => ())
    Run(
      j01,
      j03,
      j04,
      j07,
      j08,
      j09,
      Map("J03" -> j03Job, "J04" -> j04Job, "J07" -> j07Job, "J08" -> j08Job, "J09" -> j09Job)
    )
  }

  private def gzCount(dirs: NioPath*): Long =
    dirs.map(d => listFiles(d).count(_.getFileName.toString.endsWith(".gz"))).sum.toLong

  /**
   * The local runner does not populate TOTAL_LAUNCHED_REDUCES (observed 0 for every job), so the
   * launched reducer count is proven through SHUFFLED_MAPS, which the runner sets to (map tasks) x
   * (reduce tasks): one unsplittable gzip file is one map task. When the runner does populate
   * TOTAL_LAUNCHED_REDUCES it must equal the configured count.
   */
  test(
    "J03, J04, J07, J08, J09 have the configured reducers and maps x reducers shuffled maps"
  ) {
    val works = run.j01.resolve("works")
    val inputs = Map(
      "J03" -> gzCount(works),
      "J04" -> gzCount(run.j03.resolve("index")),
      "J07" -> gzCount(works),
      "J08" -> gzCount(run.j07.resolve("teams")),
      "J09" -> gzCount(works, run.j07.resolve("teams"), run.j08.resolve("pairs"))
    )
    for ((name, job) <- run.jobs) {
      assert(job.getNumReduceTasks == Reducers, name)
      val launched = launchedReduces(job)
      assert(launched == 0L || launched == Reducers.toLong, name)
      val shuffled = job.getCounters.findCounter(TaskCounter.SHUFFLED_MAPS).getValue
      assert(inputs(name) > 0L, name)
      assert(shuffled == inputs(name) * Reducers, s"$name shuffled=$shuffled maps=${inputs(name)}")
    }
  }

  test(
    "exact partitioner classes: PartitionKeyPartitioner for J03/J04/J07/J08, ExportPartitioner for J09"
  ) {
    for (n <- Seq("J03", "J04", "J07", "J08"))
      assert(run.jobs(n).getPartitionerClass eq classOf[PartitionKeyPartitioner], n)
    assert(run.jobs("J09").getPartitionerClass eq classOf[ExportPartitioner])
  }

  test("J03, J04, J07 and J08 output spreads over more than one reducer partition") {
    assert(nonEmptyParts(run.j03.resolve("index")) > 1)
    assert(nonEmptyParts(run.j04) > 1)
    assert(nonEmptyParts(run.j07.resolve("teams")) > 1)
    assert(nonEmptyParts(run.j08.resolve("pairs")) > 1)
  }

  test(
    "J09 pair-candidate manifest has more than one non-zero partition and sums to the record count"
  ) {
    val m = Json
      .decode[ExportManifest](
        Files.readString(
          exportDir(run.j09, c, ExportFamily.PairCandidate).resolve(SparkExport.ManifestFileName)
        )
      )
      .toOption
      .get
    assert(m.recordCount == 60L * 6L)
    assert(m.partitionRecordCounts.sum == m.recordCount)
    assert(m.partitionRecordCounts.count(_ > 0L) > 1, m.partitionRecordCounts.toString)
  }

  test("a misspelled required works path fails J07 and J09; a misspelled teams path fails J09") {
    val good = hp(run.j01.resolve("works"))
    val bad = hp(run.j01.resolve("wrks"))
    val teams = hp(run.j07.resolve("teams"))
    val pairs = hp(run.j08.resolve("pairs"))
    val e1 = intercept[IllegalStateException](
      Jobs.team(conf, c, Seq(bad), hp(tmp.resolve("bad-j07")))
    )
    assert(e1.getMessage.contains("wrks"))
    val e2 = intercept[IllegalStateException](
      Jobs.graphExport(conf, c, Seq(bad, teams, pairs), hp(tmp.resolve("bad-j09a")))
    )
    assert(e2.getMessage.contains("wrks"))
    val e3 = intercept[IllegalStateException](
      Jobs.graphExport(
        conf,
        c,
        Seq(good, hp(run.j07.resolve("tems")), pairs),
        hp(tmp.resolve("bad-j09b"))
      )
    )
    assert(e3.getMessage.contains("tems"))
    assert(!Files.exists(tmp.resolve("bad-j07")) && !Files.exists(tmp.resolve("bad-j09a")))
  }

  test("a missing optional pairs input still completes J09 and counts ABSENT_INPUTS == 1") {
    val out = tmp.resolve("nopairs-j09")
    val job = Jobs.run(
      Jobs.graphExport(
        conf,
        c,
        Seq(
          hp(run.j01.resolve("works")),
          hp(run.j07.resolve("teams")),
          hp(run.j08.resolve("absent-dir").resolve("pairs"))
        ),
        hp(out)
      )
    )
    val counters = StageReport.counters(job).toMap
    assert(counters.getOrElse(Ctr.AbsentInputs, 0L) == 1L)
    val absent = scholarchain.hadoop.runtime.InputRules.absent(job.getConfiguration)
    assert(absent.size == 1 && absent.head.endsWith("pairs"), absent.toString)
  }
}
