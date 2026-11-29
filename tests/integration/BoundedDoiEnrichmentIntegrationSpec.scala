package scholarchain.integration

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.Path as HadoopPath
import org.apache.spark.sql.SparkSession
import org.scalatest.BeforeAndAfterAll
import org.scalatest.funsuite.AnyFunSuite

import scholarchain.adversarial.AdvSupport
import scholarchain.contracts.SparkConsumerSupport
import scholarchain.adversarial.AdvSupport.Chain
import scholarchain.core.model.{ExportFamily, SparkRunStatus, TimeWindow}
import scholarchain.entityresolution.{BoundedLinkageRunner, ResolveMain}
import scholarchain.hadoop.dblp.DblpMapReduce
import scholarchain.spark.{AnalyticsConfig, AnalyticsRun, ExportLocation}

/** Local integration over authentic checked-in DBLP, OpenAlex, Crossref and ORCID records. */
final class BoundedDoiEnrichmentIntegrationSpec extends AnyFunSuite with BeforeAndAfterAll:
  private var spark: SparkSession = _

  override protected def beforeAll(): Unit =
    super.beforeAll()
    spark = SparkConsumerSupport.newSession("scholarchain-bounded-enrichment-integration")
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
    // The ORCID profile JSON files are git-ignored (datasets/samples/orcid/*.json); only their
    // checksum list is tracked. Without them the ORCID corroboration cannot run, so cancel.
    val orcidDir = samples.resolve("orcid")
    val missingOrcid = Files
      .readAllLines(orcidDir.resolve("checksums.sha256"), UTF_8)
      .asScala
      .map(_.trim)
      .filter(_.nonEmpty)
      .map(_.split("\\s+").last)
      .map(orcidDir.resolve)
      .filterNot(Files.isRegularFile(_))
      .toVector
    assume(
      missingOrcid.isEmpty,
      s"the git-ignored ORCID sample files are absent on this machine: ${missingOrcid.mkString(", ")}; " +
        "bounded DOI enrichment NOT run"
    )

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

      // Phase 6 migration: Spark no longer reads the S05 linkage envelopes. Its inputs are the
      // bare Hadoop J09 export (with manifests) and the entity-resolution cluster-assignments file,
      // both produced here from the same authentic DBLP sample by the real Hadoop and ER code.
      val exportVersion = "2026-11-01-sample"
      val hadoopRunId = "run-12345678-1234-4123-8123-123456789abc"
      val chain = new Chain(
        temp.resolve("j09-chain"),
        dblp,
        AdvSupport.cfg(version = exportVersion, partitions = 2, runId = hadoopRunId)
      ).run()
      val erOut = temp.resolve("er-out")
      ResolveMain.main(
        Array(
          s"works=${chain.dblp.resolve("works")}",
          s"out=$erOut",
          "adjudication=none",
          "run=run-1b4e28ba-2fa1-4d3b-a3f5-ef19b5a7633b",
          "decided=2026-11-05T00:00:00Z"
        )
      )
      val assignmentFile = erOut.resolve("cluster-assignments.jsonl")
      val assignmentLines = Files.readAllLines(assignmentFile, UTF_8).asScala.toVector
      val exportedMentions = chain.ctr("J09", "EXPORT_" + ExportFamily.AuthorMention.wire)
      val exportedWorks = chain.ctr("J09", "EXPORT_" + ExportFamily.Work.wire)
      val exportedTeams = chain.ctr("J09", "EXPORT_" + ExportFamily.Team.wire)
      println(
        s"S06_BOUNDED_J09=works:$exportedWorks,mentions:$exportedMentions,teams:$exportedTeams " +
          s"(legacy DblpMapReduce accepted 5 works / 13 mentions; linkage teams=${teams.size})"
      )
      assert(exportedMentions > 0L && exportedWorks > 0L)
      assert(
        assignmentLines.size.toLong == exportedMentions,
        "one ClusterAssignment per exported mention"
      )

      val sparkStarted = System.nanoTime()
      val cfg = AnalyticsConfig(
        ExportLocation(chain.exportOut.toString, "dblp", exportVersion, hadoopRunId),
        assignmentFile.toString,
        temp.resolve("spark-out").toString,
        "run-cccccccc-0000-4000-8000-000000000003",
        "phase-6-local-integration",
        "er-researcher-v1",
        AnalyticsConfig.defaultGraphPolicy("er-researcher-v1"),
        Vector(TimeWindow.range(1900, 2100, "all-years")),
        shufflePartitions = Some(4)
      )
      val result = AnalyticsRun.run(spark, cfg)
      val sparkFinished = System.nanoTime()
      val counts = result.manifest.counts
      println(
        s"S06_BOUNDED_COUNTS=status:${result.manifest.status.wire}," +
          s"works:${counts("INPUT_RECORDS_" + ExportFamily.Work.wire)},teams:${counts("INPUT_RECORDS_" + ExportFamily.Team.wire)}," +
          s"pairOccurrences:${counts("PAIR_OCCURRENCES_RAW")},coauthorEdges:${counts("COAUTHOR_EDGES")}; " +
          s"localElapsedMillis=${(sparkFinished - sparkStarted) / 1000000L}"
      )
      assert(
        result.manifest.status == SparkRunStatus.Completed,
        AnalyticsRun.describe(result.manifest.invariantFailures)
      )
      assert(counts("INPUT_RECORDS_" + ExportFamily.Work.wire) == exportedWorks)
      assert(counts("INPUT_RECORDS_" + ExportFamily.Team.wire) == exportedTeams)
      assert(counts("INPUT_RECORDS_CLUSTER_ASSIGNMENT") == exportedMentions)
      assert(counts("PAIR_UNMAPPED") == 0L)
      assert(counts("COAUTHOR_EDGES") > 0L)
      assert(result.manifest.identityPolicyVersion == "er-researcher-v1")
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
