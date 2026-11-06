package scholarchain.contracts

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path as NioPath}

import org.apache.spark.SparkConf
import org.apache.spark.sql.SparkSession
import scholarchain.core.ids.StableIds
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.spark.{AnalyticsConfig, ExportLocation}

/** Shared helpers for tests whose consumer side is the Spark analytics module. */
object SparkConsumerSupport {
  val ErPolicy = "er-researcher-v1"
  val SparkRun = "run-cccccccc-0000-4000-8000-000000000003"
  val ErRun = "run-bbbbbbbb-0000-4000-8000-000000000002"

  def newSession(name: String, cores: Int = 2): SparkSession = {
    val s = SparkSession
      .builder()
      .config(
        new SparkConf(false)
          .setMaster(s"local[$cores]")
          .setAppName(name)
          .set("spark.ui.enabled", "false")
          .set("spark.driver.host", "127.0.0.1")
          .set("spark.driver.bindAddress", "127.0.0.1")
          .set("spark.sql.shuffle.partitions", "4")
          .set("spark.default.parallelism", "2")
          .set("spark.sql.ui.retainedExecutions", "5")
          .set("spark.ui.retainedJobs", "20")
          .set("spark.ui.retainedStages", "20")
          .set("spark.sql.warehouse.dir", Files.createTempDirectory("spark-wh-").toString)
      )
      .getOrCreate()
    // Without this the forked test JVM logs at DEBUG and the iterative jobs exhaust the heap.
    s.sparkContext.setLogLevel("ERROR")
    s
  }

  /**
   * Test-side stand-in for entity resolution: one ClusterAssignment per exported mention, one
   * researcher per distinct normalized name. Provenance is taken from the mention itself. The file
   * is the same shape `ResolveMain` writes (`cluster-assignments.jsonl`, bare records).
   */
  def writeNameAssignments(mentions: Seq[AuthorMention], target: NioPath): Long = {
    val size = mentions.groupBy(_.normalizedName).view.mapValues(_.size.toLong).toMap
    val lines = mentions.sortBy(_.mentionId).map { m =>
      val rid = StableIds.unsafe(
        StableIds.scholarChainResearcherId(ErPolicy, s"person:${m.normalizedName}")
      )
      val prov = Provenance
        .create(m.provenance.sources, ErRun, "er.cluster-assignment", "v1", None)
        .fold(e => throw new AssertionError(e.message), identity)
      val a = ClusterAssignment
        .create(m.mentionId, rid, size(m.normalizedName), None, 1.0, ErPolicy, prov)
        .fold(e => throw new AssertionError(e.message), identity)
      Json.encode(a).fold(e => throw new AssertionError(e.message), identity)
    }
    Files.createDirectories(target.getParent)
    Files.write(target, (lines.mkString("\n") + "\n").getBytes(UTF_8))
    lines.size.toLong
  }

  def config(
      exportLoc: ExportLocation,
      assignments: NioPath,
      out: NioPath,
      windows: Vector[TimeWindow],
      policy: String = ErPolicy
  ): AnalyticsConfig =
    AnalyticsConfig(
      exportLoc,
      assignments.toString,
      out.toString,
      SparkRun,
      "contract-test",
      policy,
      AnalyticsConfig.defaultGraphPolicy(policy),
      windows,
      shufflePartitions = Some(4)
    )
}
