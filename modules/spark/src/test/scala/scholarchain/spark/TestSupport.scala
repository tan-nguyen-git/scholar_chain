package scholarchain.spark

import java.io.{FileOutputStream, OutputStreamWriter}
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths}
import java.util.zip.GZIPOutputStream

import org.apache.spark.SparkConf
import org.apache.spark.sql.SparkSession

import scholarchain.core.ids.StableIds
import scholarchain.core.json.Json
import scholarchain.core.model.*
import upickle.default.ReadWriter

/** One local Spark session for all specs of the forked test JVM. */
object TestSpark {
  lazy val session: SparkSession = {
    val s = SparkSession
      .builder()
      .config(
        new SparkConf(false)
          .setMaster("local[2]")
          .setAppName("scholarchain-spark-tests")
          .set("spark.ui.enabled", "false")
          .set("spark.driver.host", "127.0.0.1")
          .set("spark.driver.bindAddress", "127.0.0.1")
          .set("spark.sql.shuffle.partitions", "4")
          .set("spark.default.parallelism", "2")
          .set("spark.sql.ui.retainedExecutions", "5")
          .set("spark.ui.retainedJobs", "20")
          .set("spark.ui.retainedStages", "20")
          .set("spark.sql.warehouse.dir", Files.createTempDirectory("spark-wh").toString)
      )
      .getOrCreate()
    s.sparkContext.setLogLevel("ERROR")
    s
  }
}

/** One author slot of a fixture work: the ER truth and what the exact-v1 policy called it. */
final case class Slot(person: String, exact: String)
object Slot {
  def apply(person: String): Slot = Slot(person, person)
}

/** A fixture work. `year` None models a work without a year (no team, no pair). */
final case class FixtureWork(key: String, year: Option[Int], slots: Vector[Slot])

/**
 * Writes inputs shaped exactly like the real ones: the Hadoop J09 export (bare core records, one
 * `_manifest.json` per family, part files named `part-NNNNN.jsonl[.gz]`) and the entity-resolution
 * `cluster-assignments.jsonl`. Nothing here parses raw publication data; the pair candidates are
 * built the way Hadoop J08 does (one per pair of distinct `exact-v1` researchers, with the byline
 * position of each researcher's FIRST mention).
 */
object Fixture {
  val HadoopRun = "run-aaaaaaaa-0000-4000-8000-000000000001"
  val ErRun = "run-bbbbbbbb-0000-4000-8000-000000000002"
  val SparkRun = "run-cccccccc-0000-4000-8000-000000000003"
  val Dataset = "dblp"
  val Version = "2026-11-01"
  val ErPolicy = "er-researcher-v1"
  val Parts = 2

  def ok[A](v: scholarchain.core.validation.Validated[A]): A =
    v.fold(e => throw new AssertionError(e.message), identity)

  def source(key: String): SourceRef = SourceRef(SourceType.Dblp, Dataset, Version, key)
  def prov(key: String, tid: String, run: String): Provenance =
    ok(Provenance.create(Vector(source(key)), run, tid, "v1", None))

  def workId(key: String): String = s"dblp:$key"
  def erId(person: String): String =
    StableIds.unsafe(StableIds.scholarChainResearcherId(ErPolicy, s"person:$person"))
  def exactId(name: String): String =
    StableIds.unsafe(StableIds.scholarChainResearcherId("exact-v1", s"dblp:name:$name"))
  def mentionId(key: String, position: Int): String =
    StableIds.unsafe(StableIds.mentionId(workId(key), position))

  /** What a run needs: where the inputs are and the paths to give the config. */
  final case class Inputs(root: Path, assignments: Path) {
    def location: ExportLocation = ExportLocation(root.toString, Dataset, Version, HadoopRun)
  }

  private def familyDir(root: Path, f: ExportFamily): Path =
    Paths.get(
      SparkExport
        .partitionDir(root.toString, f, Dataset, Version, HadoopRun)
        .fold(e => throw new AssertionError(e), identity)
    )

  private def writeLines(path: Path, lines: Seq[String], gzip: Boolean): Unit = {
    Files.createDirectories(path.getParent)
    val raw = new FileOutputStream(path.toFile)
    val out = if (gzip) new GZIPOutputStream(raw) else raw
    val w = new OutputStreamWriter(out, StandardCharsets.UTF_8)
    try lines.foreach(l => w.write(l + "\n"))
    finally w.close()
  }

  private def enc[A: ReadWriter](a: A): String =
    Json.encode(a).fold(e => throw new AssertionError(e.message), identity)

  /** Writes one family: lines are distributed over `Parts` parts by their work/partition key. */
  private def writeFamily(
      root: Path,
      family: ExportFamily,
      keyedLines: Seq[(String, String)],
      compression: ExportCompression,
      manifestCounts: Option[Vector[Long]] = None
  ): Unit = {
    val dir = familyDir(root, family)
    val byPart = keyedLines.groupBy((k, _) => SparkExport.partitionIndex(k, Parts))
    val counts = (0 until Parts).map { i =>
      val lines = byPart.getOrElse(i, Seq.empty).map(_._2).sorted
      writeLines(
        dir.resolve(SparkExport.partFileName(i, compression)),
        lines,
        compression == ExportCompression.Gzip
      )
      lines.size.toLong
    }.toVector
    val shown = manifestCounts.getOrElse(counts)
    val manifest = ExportManifest(
      ExportManifest.familyOf.current,
      family,
      SnapshotRef(SourceType.Dblp, Dataset, Version),
      compression,
      shown,
      shown.sum,
      prov("export", "hadoop.export", HadoopRun)
    )
    val _ = Files.writeString(dir.resolve(SparkExport.ManifestFileName), enc(manifest))
  }

  /**
   * @param skipAssignment
   *   mentions (workKey, position) that get NO cluster assignment
   * @param dropCandidates
   *   (workKey, exactA, exactB) candidates Hadoop did not emit
   * @param duplicateCandidates
   *   candidates written twice (each as an identical line pair)
   * @param extraBadLine
   *   an undecodable line appended to the work family
   */
  def write(
      root: Path,
      works: Seq[FixtureWork],
      skipAssignment: Set[(String, Int)] = Set.empty,
      dropCandidates: Set[(String, String, String)] = Set.empty,
      duplicateCandidates: Boolean = false,
      extraBadLine: Boolean = false,
      workCompression: ExportCompression = ExportCompression.Gzip
  ): Inputs = {
    val personCount = works.flatMap(_.slots.map(_.person)).groupBy(identity).view.mapValues(_.size)
    val workLines = Vector.newBuilder[(String, String)]
    val mentionLines = Vector.newBuilder[(String, String)]
    val teamLines = Vector.newBuilder[(String, String)]
    val pairLines = Vector.newBuilder[(String, String)]
    val assignmentLines = Vector.newBuilder[String]
    works.foreach { w =>
      val wid = workId(w.key)
      val p = prov(w.key, "hadoop.dblp-extract", HadoopRun)
      val mentions = w.slots.zipWithIndex.map { (slot, i) =>
        ok(
          AuthorMention.create(
            wid,
            i + 1,
            s"Name ${slot.person}",
            s"name ${slot.person}",
            None,
            None,
            Vector.empty,
            p
          )
        )
      }
      val record = WorkRecord(
        WorkRecord.family.current,
        wid,
        SourceType.Dblp,
        w.key,
        s"Title ${w.key}",
        s"title ${w.key}",
        w.year,
        None,
        None,
        None,
        mentions,
        None,
        p
      )
      workLines += wid -> enc(record)
      mentions.foreach(m => mentionLines += wid -> enc(m))
      w.slots.zipWithIndex.foreach { (slot, i) =>
        val mid = mentionId(w.key, i + 1)
        if (!skipAssignment.contains((w.key, i + 1))) {
          val a = ok(
            ClusterAssignment.create(
              mid,
              erId(slot.person),
              personCount(slot.person).toLong,
              None,
              1.0,
              ErPolicy,
              prov(w.key, "er.cluster-assignment", ErRun)
            )
          )
          assignmentLines += enc(a)
        }
      }
      w.year.foreach { y =>
        val firstPosition = w.slots.zipWithIndex
          .groupBy(_._1.exact)
          .view
          .mapValues(_.map(_._2 + 1).min)
          .toMap
        val exacts = w.slots.map(_.exact).distinct
        val team = PublicationTeam(
          PublicationTeam.family.current,
          wid,
          y,
          exacts.map(exactId),
          exacts.size,
          w.slots.size,
          "exact-v1",
          prov(w.key, "hadoop.team", HadoopRun)
        )
        teamLines += wid -> enc(team)
        for {
          i <- exacts.indices
          j <- (i + 1) until exacts.size
          if !dropCandidates.contains((w.key, exacts(i), exacts(j))) &&
            !dropCandidates.contains((w.key, exacts(j), exacts(i)))
        } {
          val c = ok(
            CoauthorPairCandidate.create(
              exactId(exacts(i)),
              exactId(exacts(j)),
              firstPosition(exacts(i)),
              firstPosition(exacts(j)),
              wid,
              y,
              exacts.size,
              "exact-v1",
              prov(w.key, "hadoop.pairs", HadoopRun)
            )
          )
          pairLines += wid -> enc(c)
          if (duplicateCandidates) pairLines += wid -> enc(c)
        }
      }
    }
    val bad = if (extraBadLine) Vector("dblp:bad" -> "{not json}") else Vector.empty
    writeFamily(root, ExportFamily.Work, workLines.result() ++ bad, workCompression)
    writeFamily(root, ExportFamily.AuthorMention, mentionLines.result(), ExportCompression.Gzip)
    writeFamily(root, ExportFamily.Team, teamLines.result(), ExportCompression.Gzip)
    writeFamily(root, ExportFamily.PairCandidate, pairLines.result(), ExportCompression.None)
    writeFamily(root, ExportFamily.Topic, Seq.empty, ExportCompression.Gzip)
    writeFamily(root, ExportFamily.Institution, Seq.empty, ExportCompression.Gzip)
    val assignmentPath = root.resolve("er").resolve("cluster-assignments.jsonl")
    writeLines(assignmentPath, assignmentLines.result(), gzip = false)
    Inputs(root, assignmentPath)
  }

  def tempDir(prefix: String): Path = Files.createTempDirectory(prefix)

  def config(
      in: Inputs,
      out: Path,
      windows: Vector[TimeWindow],
      runId: String = SparkRun,
      maxIterations: Int = 50,
      policy: String = ErPolicy
  ): AnalyticsConfig =
    AnalyticsConfig(
      in.location,
      in.assignments.toString,
      out.toString,
      runId,
      "test-code",
      policy,
      AnalyticsConfig.defaultGraphPolicy(policy),
      windows,
      maxIterations = maxIterations,
      shufflePartitions = Some(4)
    )

  /**
   * The hand-checkable corpus used by the run and builder specs (see the header of
   * [[AnalyticsRunSpec]] for the derived expectations).
   */
  val knownWorks: Vector[FixtureWork] = Vector(
    FixtureWork("conf/t/W1", Some(2019), Vector(Slot("P1"), Slot("P2"), Slot("P3"))),
    FixtureWork("conf/t/W2", Some(2020), Vector(Slot("P1"), Slot("P2"))),
    FixtureWork("conf/t/W3", Some(2020), Vector(Slot("P3"), Slot("P4"))),
    FixtureWork("conf/t/W4", Some(2020), Vector(Slot("P5"), Slot("P6"))),
    FixtureWork("conf/t/W5", Some(2020), Vector(Slot("P7"))),
    FixtureWork("conf/t/W6", Some(2021), Vector(Slot("P1"), Slot("P2"), Slot("P3"), Slot("P4"))),
    // P8 appears twice on W7 under two exact-v1 spellings; entity resolution merged them.
    FixtureWork(
      "conf/t/W7",
      Some(2020),
      Vector(Slot("P8", "P8a"), Slot("P8", "P8b"), Slot("P1"))
    ),
    // P10 is a one-mention researcher (an UNRESOLVED mention that stays unmerged).
    FixtureWork("conf/t/W8", Some(2020), Vector(Slot("P9"), Slot("P10"))),
    FixtureWork(
      "conf/t/W9",
      Some(2021),
      (11 to 18).toVector.map(i => Slot(s"P$i"))
    )
  )

  val knownWindows: Vector[TimeWindow] =
    Vector(
      TimeWindow.yearly(2019),
      TimeWindow.yearly(2020),
      TimeWindow.yearly(2021),
      TimeWindow.range(2019, 2021, "since-2019")
    )
}
