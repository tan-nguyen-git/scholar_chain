package scholarchain.adversarial

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path as NioPath, Paths}

import scala.collection.mutable
import scala.jdk.CollectionConverters.*

import org.apache.hadoop.fs.Path
import org.apache.hadoop.mapreduce.lib.input.FileSplit
import org.apache.hadoop.mapreduce.task.TaskAttemptContextImpl
import org.apache.hadoop.mapreduce.{Job, TaskAttemptID, TaskType}
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.hadoop.common.*
import scholarchain.hadoop.extract.{DblpExtractLogic, DblpRecordInputFormat}
import scholarchain.hadoop.graphexport.ExportManifests
import scholarchain.hadoop.runtime.{Jobs, StageReport}
import scholarchain.hadoop.testkit.Fx

/**
 * Shared helpers for the adversarial and contract tests. Forked tests of this project run with the
 * working directory `tests/`, so the repository root is `..` (the hadoop testkit `Fx.repo` assumes
 * `modules/hadoop` and is not used for paths).
 */
object AdvSupport {
  val repo: NioPath = Paths.get("..").toAbsolutePath.normalize
  val dblpSample: NioPath = repo.resolve("datasets/samples/dblp/dblp-2026-11-01-sample.xml")
  val RunId: String = Fx.RunId

  def cfg(
      datasetId: String = "dblp",
      version: String = "2026-11-01",
      partitions: Int = 3,
      large: Int = 30,
      max: Int = 500,
      runId: String = RunId
  ): RunConfig =
    RunConfig(
      datasetId,
      version,
      runId,
      Some("adversarial-test"),
      "1.0.0",
      "exact-v1",
      large,
      max,
      partitions,
      Vector("DBLP"),
      None,
      datasetId,
      version
    )

  def hp(p: NioPath): Path = new Path(p.toUri)

  def writeFile(dir: NioPath, name: String, bytes: Array[Byte]): NioPath = {
    val f = dir.resolve(name)
    Files.createDirectories(f.getParent)
    Files.write(f, bytes)
    f
  }

  def dblpFile(dir: NioPath, name: String, body: String, header: String = Header): NioPath =
    writeFile(dir, name, (header + body + "\n</dblp>\n").getBytes(UTF_8))

  val Header: String =
    "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<!DOCTYPE dblp SYSTEM \"dblp.dtd\">\n<dblp>\n"

  def article(
      key: String,
      authors: Seq[String],
      title: String = "A Title.",
      year: String = "2020",
      extra: String = ""
  ): String =
    s"""<article key="$key">""" + authors.map(a => s"<author>$a</author>").mkString +
      s"<title>$title</title><year>$year</year>$extra</article>"

  /** Records the real input format hands out for one file cut into splits of `splitSize` bytes. */
  def readSplits(file: NioPath, splitSize: Long): Vector[(Long, String)] = {
    val len = Files.size(file)
    val conf = new org.apache.hadoop.conf.Configuration()
    val fmt = new DblpRecordInputFormat
    (0L until len by splitSize).toVector.flatMap { start =>
      val split =
        new FileSplit(hp(file), start, math.min(splitSize, len - start), Array.empty[String])
      val ctx = new TaskAttemptContextImpl(conf, new TaskAttemptID("adv", 1, TaskType.MAP, 0, 0))
      val reader = fmt.createRecordReader(split, ctx)
      reader.initialize(split, ctx)
      val out = Vector.newBuilder[(Long, String)]
      try
        while (reader.nextKeyValue())
          out += (reader.getCurrentKey.get -> reader.getCurrentValue.toString)
      finally reader.close()
      out.result()
    }
  }

  /** Output of one J01 run. */
  final case class Extracted(
      dir: NioPath,
      works: Vector[WorkLine],
      rejects: Vector[RejectedRecord],
      counters: Map[String, Long]
  )

  def extract(
      dir: NioPath,
      input: NioPath,
      c: RunConfig = cfg(),
      maxSplit: Option[Long] = None
  ): Extracted = {
    val out = dir.resolve("j01-" + java.util.UUID.randomUUID().toString.take(8))
    val conf = Jobs.localConf(dir.resolve("hadoop-tmp").toString)
    val job = Jobs.dblpExtract(conf, c, Seq(hp(input)), hp(out), maxSplitBytes = maxSplit)
    Jobs.run(job)
    Extracted(
      out,
      Fx.lines(out.resolve("works")).map(l => WorkLine.decode(l.split("\t", 2)(1)).toOption.get),
      Fx.lines(out.resolve("rejects")).map(l => Json.decode[RejectedRecord](l).toOption.get),
      StageReport.counters(job).toMap
    )
  }

  /** In-memory J01 for one record (no Hadoop runtime). */
  def extractRecord(
      xml: String,
      c: RunConfig = cfg(),
      file: String = "in.xml",
      offset: Long = 7L
  ): (Vector[WorkLine], Vector[RejectedRecord], Map[String, Long]) = {
    val em = new Fx.Capture
    new DblpExtractLogic().map(c, em, file, offset, xml)
    (
      em.values("works").map(WorkLine.decode(_).toOption.get),
      em.values("rejects").map(Json.decode[RejectedRecord](_).toOption.get),
      em.counts.toMap
    )
  }

  /** All stages from a DBLP XML file through the J09 export, with counters per stage. */
  final class Chain(root: NioPath, input: NioPath, val c: RunConfig) {
    val counters: mutable.LinkedHashMap[String, Map[String, Long]] = mutable.LinkedHashMap.empty
    val dblp: NioPath = root.resolve("j01")
    val team: NioPath = root.resolve("j07")
    val pairs: NioPath = root.resolve("j08")
    val exportOut: NioPath = root.resolve("j09")
    val index: NioPath = root.resolve("j03")
    val join: NioPath = root.resolve("j04")
    private val conf = Jobs.localConf(root.resolve("hadoop-tmp").toString)

    private def done(name: String, job: Job): Unit = {
      Jobs.run(job)
      counters(name) = StageReport.counters(job).toMap
    }

    def run(maxSplit: Option[Long] = None, withIdentifiers: Boolean = false): Chain = {
      done("J01", Jobs.dblpExtract(conf, c, Seq(hp(input)), hp(dblp), maxSplitBytes = maxSplit))
      val works = hp(dblp.resolve("works"))
      done("J07", Jobs.team(conf, c, Seq(works), hp(team)))
      done("J08", Jobs.pairs(conf, c, Seq(hp(team.resolve("teams"))), hp(pairs)))
      done(
        "J09",
        Jobs.graphExport(
          conf,
          c,
          Seq(works, hp(team.resolve("teams")), hp(pairs.resolve("pairs"))),
          hp(exportOut)
        )
      )
      ExportManifests.write(conf, exportOut.toString, c).foreach(_ => ())
      if (withIdentifiers) {
        done("J03", Jobs.exactIndex(conf, c, Seq(works), hp(index)))
        done("J04", Jobs.exactJoin(conf, c, Seq(hp(index.resolve("index"))), hp(join)))
      }
      this
    }

    def ctr(stage: String, name: String): Long = counters(stage).getOrElse(name, 0L)

    def teams: Vector[PublicationTeam] =
      Fx.lines(team.resolve("teams"))
        .map(l => scholarchain.hadoop.team.TeamLine.decodeOrFail(l.split("\t", 2)(1)).team)

    def pairRecords: Vector[CoauthorPairCandidate] =
      Fx.lines(pairs.resolve("pairs"))
        .map(l => Json.decode[CoauthorPairCandidate](l.split("\t", 2)(1)).toOption.get)

    def stageDirs: Vector[(String, NioPath)] =
      Vector("j01" -> dblp, "j07" -> team, "j08" -> pairs, "j09" -> exportOut)
  }

  def exportDir(root: NioPath, c: RunConfig, f: ExportFamily): NioPath =
    Paths.get(
      SparkExport
        .partitionDir(root.toString, f, c.exportDatasetId, c.exportDatasetVersion, c.runId)
        .fold(m => throw new IllegalStateException(m), identity)
    )

  def merged(a: Map[String, Long], b: Map[String, Long]): Map[String, Long] =
    (a.keySet ++ b.keySet).map(k => k -> (a.getOrElse(k, 0L) + b.getOrElse(k, 0L))).toMap

  /** J07 mapper and reducer logic over `works`, grouped by work id as the shuffle would. */
  def runTeams(
      works: Seq[WorkLine],
      c: RunConfig
  ): (Vector[scholarchain.hadoop.team.TeamLine], Vector[RejectedRecord], Map[String, Long]) = {
    val m = new Fx.Capture
    works.foreach(w =>
      new scholarchain.hadoop.team.TeamMapper()
        .map(c, m, "works/part", w.work.workId, WorkLine.encode(w).toOption.get)
    )
    val r = new Fx.Capture
    m.rows("").groupBy(_._1).toVector.sortBy(_._1).foreach { (k, vs) =>
      new scholarchain.hadoop.team.TeamReducer().reduce(c, r, k, vs.map(_._2))
    }
    (
      r.values("teams").map(scholarchain.hadoop.team.TeamLine.decodeOrFail),
      (m.values("rejects") ++ r.values("rejects")).map(Json.decode[RejectedRecord](_).toOption.get),
      merged(m.counts.toMap, r.counts.toMap)
    )
  }

  /** J08 mapper and reducer logic over team lines. */
  def runPairs(
      teams: Seq[scholarchain.hadoop.team.TeamLine],
      c: RunConfig
  ): (Vector[CoauthorPairCandidate], Vector[RejectedRecord], Map[String, Long]) = {
    val m = new Fx.Capture
    teams.foreach(t =>
      new scholarchain.hadoop.team.PairMapper()
        .map(c, m, "teams/part", t.team.workId, scholarchain.hadoop.team.TeamLine.encode(t))
    )
    val r = new Fx.Capture
    m.rows("").groupBy(_._1).toVector.sortBy(_._1).foreach { (k, vs) =>
      new scholarchain.hadoop.team.PairReducer().reduce(c, r, k, vs.map(_._2))
    }
    (
      r.values("pairs").map(Json.decode[CoauthorPairCandidate](_).toOption.get),
      m.values("rejects").map(Json.decode[RejectedRecord](_).toOption.get),
      merged(m.counts.toMap, r.counts.toMap)
    )
  }

  def rawBytes(p: NioPath): Array[Byte] = Files.readAllBytes(p)

  def deleteTree(p: NioPath): Unit = Fx.deleteTree(p)

  def listFiles(dir: NioPath): Vector[NioPath] =
    if (!Files.exists(dir)) Vector.empty
    else {
      val s = Files.walk(dir)
      try s.iterator().asScala.filter(Files.isRegularFile(_)).toVector
      finally s.close()
    }
}
