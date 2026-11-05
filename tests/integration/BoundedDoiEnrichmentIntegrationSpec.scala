package scholarchain.integration

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.Path as HadoopPath
import org.apache.spark.SparkConf
import org.apache.spark.sql.SparkSession
import org.scalatest.BeforeAndAfterAll
import org.scalatest.funsuite.AnyFunSuite

import scholarchain.entityresolution.BoundedLinkageRunner
import scholarchain.hadoop.dblp.DblpMapReduce
import scholarchain.spark.{CoauthorGraphBuilder, GraphBuildConfig}

/** Local integration over authentic checked-in DBLP, OpenAlex, Crossref and ORCID records. */
final class BoundedDoiEnrichmentIntegrationSpec extends AnyFunSuite with BeforeAndAfterAll:
  private var spark: SparkSession = _

  override protected def beforeAll(): Unit =
    super.beforeAll()
    spark = SparkSession
      .builder()
      .config(
        new SparkConf(false)
          .setMaster("local[2]")
          .setAppName("scholarchain-bounded-enrichment-integration")
          .set("spark.ui.enabled", "false")
          .set("spark.driver.host", "127.0.0.1")
          .set("spark.driver.bindAddress", "127.0.0.1")
      )
      .getOrCreate()
    spark.sparkContext.setLogLevel("ERROR")

  override protected def afterAll(): Unit =
    try if spark != null then spark.stop()
    finally super.afterAll()

  test("authentic bounded DBLP sample enriches through linkage and Spark repeatably") {
    val root = java.nio.file.Paths.get("..").toAbsolutePath.normalize
    val dblp = root.resolve("datasets/samples/dblp/dblp-2026-11-01-sample.xml")
    val samples = root.resolve("datasets/samples")
    assert(Files.isRegularFile(dblp), s"missing authentic DBLP source sample: $dblp")
    assert(Files.isRegularFile(samples.resolve("orcid/checksums.sha256")))

    val temp = Files.createTempDirectory("scholarchain-bounded-enrichment-")
    try
      val hadoopOutput = temp.resolve("hadoop-output")
      val hadoopStarted = System.nanoTime()
      val job = DblpMapReduce.configure(
        new Configuration(),
        new HadoopPath(dblp.toUri),
        new HadoopPath(hadoopOutput.toUri),
        "2026-11-01-sample",
        "run-12345678-1234-4123-8123-123456789abc"
      )
      assert(job.waitForCompletion(true))
      assert(job.getCounters.findCounter("dblp", "WORKS_ACCEPTED").getValue == 5L)
      assert(job.getCounters.findCounter("dblp", "AUTHOR_MENTIONS_EMITTED").getValue == 13L)
      assert(job.getCounters.findCounter("dblp", "WORKS_REJECTED").getValue == 2L)
      val hadoopFinished = System.nanoTime()
      val partFiles = Files.list(hadoopOutput)
      val part =
        try partFiles.iterator().asScala.find(_.getFileName.toString.startsWith("part-")).get
        finally partFiles.close()
      println(
        s"S04_BOUNDED_SHA256=${sha256(Files.readAllBytes(part))}; " +
          s"localElapsedMillis=${(hadoopFinished - hadoopStarted) / 1000000L}"
      )

      val runOne = temp.resolve("linkage-one.jsonl")
      val runTwo = temp.resolve("linkage-two.jsonl")
      val fixedTimestamp = "2026-11-04T22:00:00Z"
      val linkageStarted = System.nanoTime()
      val first = BoundedLinkageRunner.run(hadoopOutput, samples, runOne, fixedTimestamp)
      val _ = BoundedLinkageRunner.run(hadoopOutput, samples, runTwo, fixedTimestamp)
      val linkageFinished = System.nanoTime()
      assert(first.workCount == 5)
      assert(first.mentionCount == 13)
      assert(Files.readAllBytes(runOne).sameElements(Files.readAllBytes(runTwo)))
      println(
        s"S05_BOUNDED_SHA256=${sha256(Files.readAllBytes(runOne))}; " +
          s"twoLocalRunsElapsedMillis=${(linkageFinished - linkageStarted) / 1000000L}"
      )

      val linkageLines = Files.readAllLines(runOne, UTF_8).asScala.toVector
      val envelopes = linkageLines.map(ujson.read(_))
      val outcomes = envelopes
        .filter(env => env("type").str == "linkage-result")
        .map(env => env("record")("status").str)
        .groupMapReduce(identity)(_ => 1)(_ + _)
      val teams = envelopes
        .filter(env => env("type").str == "publication-team")
        .map(env => env("record"))
      val coverage = envelopes
        .filter(env => env("type").str == "publication-team-coverage")
        .map(env => env("record"))

      println(
        s"S05_BOUNDED_OUTCOMES=${outcomes.toVector.sortBy(_._1).mkString(",")}; " +
          s"identityMethods=${first.identityMethodCounts.toVector.sortBy(_._1).mkString(",")}; " +
          s"teams=${teams.size}; orcidWorkDoi=${first.orcidWorkDoiCorroboratedCount}/" +
          s"${first.orcidWorkDoiCorroborationMissingCount}"
      )
      assert(outcomes.values.sum == 13)
      assert(outcomes == Map("Accepted" -> 13))
      assert(coverage.size == 5)
      assert(coverage.forall(record => !record("isPartial").bool))
      assert(coverage.forall(record => record("unresolvedMentionCount").num == 0))
      assert(first.orcidWorkDoiCorroboratedCount == 3)
      assert(first.orcidWorkDoiCorroborationMissingCount == 2)
      assert(first.publicationTeamCount == teams.size)
      assert(teams.size == 5)
      assert(teams.forall(team => team("researcherIds").arr.nonEmpty))

      val teamSources = teams.flatMap(_.obj("provenance")("sources").arr)
      val sourceTypes = teamSources.map(_("source").str).toSet
      assert(sourceTypes.contains("DBLP"))
      assert(sourceTypes.contains("OPENALEX"))
      assert(sourceTypes.contains("CROSSREF"))
      assert(sourceTypes.contains("ORCID"))
      assert(teams.forall(team => team("provenance")("pipelineRunId").str.nonEmpty))

      val teamLines =
        linkageLines.filter(line => ujson.read(line)("type").str == "publication-team")
      val sparkStarted = System.nanoTime()
      val graph = CoauthorGraphBuilder.fromJsonLines(
        spark.sparkContext.parallelize(teamLines, 2),
        GraphBuildConfig(
          1900,
          2100,
          "bounded-integration-v1",
          "run-12345678-1234-4123-8123-123456789abc",
          Some("phase-3-local-integration")
        )
      )
      try
        val sparkFinished = System.nanoTime()
        println(
          s"S06_BOUNDED_COUNTS=publications:${graph.counts.publications}," +
            s"authorIds:${graph.counts.authorIds},authorMentions:${graph.counts.authorMentions}," +
            s"publicationPairOccurrences:${graph.counts.publicationPairOccurrences}," +
            s"coauthorEdges:${graph.counts.coauthorEdges},rejected:${graph.counts.rejectedLines}; " +
            s"localElapsedMillis=${(sparkFinished - sparkStarted) / 1000000L}"
        )
        assert(graph.counts.publications == teams.size)
        assert(graph.counts.rejectedLines == 0L)
        assert(graph.counts.authorIds > 0L)
        assert(graph.counts.coauthorEdges > 0L)
      finally graph.release()
    finally deleteTree(temp)
  }

  private def deleteTree(root: Path): Unit =
    val paths = Files.walk(root)
    try
      paths
        .iterator()
        .asScala
        .toVector
        .sortBy(_.getNameCount)
        .reverse
        .foreach(Files.deleteIfExists(_))
    finally paths.close()

  private def sha256(bytes: Array[Byte]): String =
    java.security.MessageDigest
      .getInstance("SHA-256")
      .digest(bytes)
      .map(b => f"${b & 0xff}%02x")
      .mkString
