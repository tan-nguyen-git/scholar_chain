package scholarchain.hadoop

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path as NioPath}

import org.apache.hadoop.fs.Path
import org.apache.hadoop.mapreduce.Job
import org.scalatest.funsuite.AnyFunSuite
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.hadoop.common.*
import scholarchain.hadoop.graphexport.ExportManifests
import scholarchain.hadoop.runtime.{Jobs, StageReport}
import scholarchain.hadoop.testkit.Fx

/**
 * Local-runner integration over the real bounded samples: J01 -> J02 -> J03 -> J04 -> J07 -> J08 ->
 * J09, with real shuffle, partitioners and reducers (Hadoop LocalJobRunner), then a repeat run.
 */
final class PipelineIntegrationSpec extends AnyFunSuite {

  private final class Chain(
      root: NioPath,
      partitions: Int = 3,
      dblpSplit: Option[Long] = Some(400L)
  ) {
    private val conf = Jobs.localConf(root.resolve("hadoop-tmp").toString)
    private def p(path: NioPath): Path = new Path(path.toUri)
    val counters = scala.collection.mutable.LinkedHashMap.empty[String, Map[String, Long]]
    val jobs = scala.collection.mutable.LinkedHashMap.empty[String, Job]

    private def done(name: String, job: Job): Unit = {
      Jobs.run(job)
      jobs(name) = job
      counters(name) = StageReport.counters(job).toMap
    }

    private def cfg(ds: String, ver: String) = Fx.cfg(ds, ver, partitions)
    val dblpVer = "2026-11-01"
    val apiVer = "api-2026-11-04"

    val dblp = root.resolve("j01-dblp")
    val openalex = root.resolve("j02-openalex")
    val crossref = root.resolve("j02-crossref")
    val orcid = root.resolve("j02-orcid")
    val orcidPresent: Boolean =
      Files.isRegularFile(Fx.samples.resolve("orcid/0000-0001-8079-2797.json"))
    val index = root.resolve("j03-index")
    val join = root.resolve("j04-join")
    val team = root.resolve("j07-team")
    val pairs = root.resolve("j08-pairs")
    val exportDblp = root.resolve("j09-dblp")
    val exportOpenAlex = root.resolve("j09-openalex")

    def run(): Unit = {
      done(
        "J01",
        Jobs.dblpExtract(
          conf,
          cfg("dblp", dblpVer),
          Seq(p(Fx.samples.resolve("dblp/dblp-2026-11-01-sample.xml"))),
          p(dblp),
          maxSplitBytes = dblpSplit
        )
      )
      done(
        "J02-openalex",
        Jobs.sourceNormalize(
          conf,
          cfg("openalex", apiVer),
          "openalex",
          Seq(p(Fx.samples.resolve("openalex"))),
          p(openalex)
        )
      )
      done(
        "J02-crossref",
        Jobs.sourceNormalize(
          conf,
          cfg("crossref", apiVer),
          "crossref",
          Seq(p(Fx.samples.resolve("crossref"))),
          p(crossref)
        )
      )
      if (orcidPresent)
        done(
          "J02-orcid",
          Jobs.sourceNormalize(
            conf,
            cfg("orcid", apiVer),
            "orcid",
            Seq(p(Fx.samples.resolve("orcid"))),
            p(orcid)
          )
        )
      val workDirs = Seq(dblp, openalex, crossref) ++ (if (orcidPresent) Seq(orcid) else Nil)
      val linkage = cfg("linkage", "sample")
      done(
        "J03",
        Jobs.exactIndex(conf, linkage, workDirs.map(d => p(d.resolve("works"))), p(index))
      )
      done("J04", Jobs.exactJoin(conf, linkage, Seq(p(index.resolve("index"))), p(join)))
      done(
        "J07",
        Jobs.team(conf, cfg("dblp", dblpVer), workDirs.map(d => p(d.resolve("works"))), p(team))
      )
      done("J08", Jobs.pairs(conf, cfg("dblp", dblpVer), Seq(p(team.resolve("teams"))), p(pairs)))
      val dblpExport = cfg("dblp", dblpVer)
      done(
        "J09-dblp",
        Jobs.graphExport(
          conf,
          dblpExport,
          Seq(p(dblp.resolve("works")), p(team.resolve("teams")), p(pairs.resolve("pairs"))),
          p(exportDblp)
        )
      )
      ExportManifests.write(conf, exportDblp.toString, dblpExport).foreach(_ => ())
      val oaExport = cfg("openalex", apiVer)
      done(
        "J09-openalex",
        Jobs.graphExport(
          conf,
          oaExport,
          Seq(
            p(openalex.resolve("works")),
            p(openalex.resolve("topics")),
            p(openalex.resolve("institutions"))
          ),
          p(exportOpenAlex)
        )
      )
      ExportManifests.write(conf, exportOpenAlex.toString, oaExport).foreach(_ => ())
    }

    def stageDirs: Vector[(String, NioPath)] =
      Vector(
        "dblp" -> dblp,
        "openalex" -> openalex,
        "crossref" -> crossref,
        "index" -> index,
        "join" -> join,
        "team" -> team,
        "pairs" -> pairs,
        "exportDblp" -> exportDblp,
        "exportOpenAlex" -> exportOpenAlex
      )
  }

  private def c(chain: Chain, job: String, name: String): Long =
    chain.counters(job).getOrElse(name, 0L)

  private lazy val tmp = Fx.tempDir("sc-pipeline-")
  private lazy val first = { val ch = new Chain(tmp.resolve("run1")); ch.run(); ch }

  test("J01 reads the DBLP sample through several splits: 7 works, no rejects, gzip output") {
    assert(first.jobs("J01").getNumReduceTasks == 0) // extraction is map-only by design
    assert(
      c(first, "J01", Ctr.Input) == 7 && c(first, "J01", Ctr.Accepted) == 7 && c(
        first,
        "J01",
        Ctr.Rejected
      ) == 0
    )
    assert(Fx.parts(first.dblp.resolve("works")).nonEmpty)
    assert(Fx.parts(first.dblp.resolve("works")).forall(_.getFileName.toString.endsWith(".gz")))
    assert(Fx.lines(first.dblp.resolve("works")).size == 7)
  }

  test(
    "J02 normalizes OpenAlex, Crossref and (when present) ORCID; unsupported records are rejected, not dropped"
  ) {
    assert(c(first, "J02-openalex", Ctr.Input) == 10 && c(first, "J02-openalex", Ctr.Accepted) == 5)
    assert(c(first, "J02-openalex", Ctr.Rejected) == 5)
    assert(c(first, "J02-openalex", Ctr.rejectReason(RejectReason.UnsupportedRecordType)) == 5)
    assert(Fx.lines(first.openalex.resolve("rejects")).size == 5)
    assert(c(first, "J02-crossref", Ctr.Input) == 5 && c(first, "J02-crossref", Ctr.Accepted) == 5)
    if (first.orcidPresent) assert(c(first, "J02-orcid", Ctr.Input) == 5): Unit
    val rejects =
      Fx.lines(first.openalex.resolve("rejects")).map(Json.decode[RejectedRecord](_).toOption.get)
    assert(
      rejects.forall(r =>
        r.snapshot.datasetVersion == "api-2026-11-04" && r.provenance.pipelineRunId == Fx.RunId
      )
    )
  }

  test("J03 and J04 are real MapReduce jobs: shuffle, SHA-256 partitioner, 3 reducers") {
    for (j <- Seq("J03", "J04", "J07", "J08", "J09-dblp")) {
      assert(first.jobs(j).getNumReduceTasks == 3, j)
      assert(first.jobs(j).getPartitionerClass.getSimpleName.endsWith("Partitioner"), j)
      val taskCounters = first.jobs(j).getCounters
      assert(
        taskCounters
          .findCounter(org.apache.hadoop.mapreduce.TaskCounter.REDUCE_INPUT_RECORDS)
          .getValue > 0,
        j
      )
      assert(
        taskCounters
          .findCounter(org.apache.hadoop.mapreduce.TaskCounter.MAP_OUTPUT_RECORDS)
          .getValue > 0,
        j
      )
    }
  }

  test("J03 index and J04 join: DOI and ORCID exact matches, no conflict on the sample") {
    val matches =
      Fx.lines(first.join.resolve("matches")).map(Json.decode[ExactIdentifierMatch](_).toOption.get)
    val doi = matches.filter(_.scheme == IdentifierScheme.Doi)
    assert(doi.size == 5, doi.map(_.indexKey))
    assert(
      doi.forall(m =>
        m.ownerIds.size >= 3 && m.ownerIds.exists(_.startsWith("dblp:")) && m.ownerIds.exists(
          _.startsWith("openalex:W")
        )
      )
    )
    val orcid = matches.filter(_.scheme == IdentifierScheme.Orcid)
    assert(
      orcid.size == 4,
      orcid.map(_.indexKey)
    ) // 4 of 5 DBLP ORCID assertions are echoed by OpenAlex
    assert(c(first, "J04", Ctr.Conflict) == 0)
    assert(c(first, "J04", Ctr.Accepted) == matches.size.toLong)
  }

  test(
    "J07 and J08: 6 teams, 12 pairs = sum n(n-1)/2 over 14 mentions, with positions and provenance"
  ) {
    assert(c(first, "J07", Ctr.Accepted) == 6)
    assert(c(first, "J07", Ctr.Rejected) == 1) // the sample's first record has no author
    assert(c(first, "J07", Ctr.SkippedOtherSource) > 0)
    val teams = Fx
      .lines(first.team.resolve("teams"))
      .map(l => scholarchain.hadoop.team.TeamLine.decodeOrFail(l.split("\t", 2)(1)))
    assert(teams.map(_.team.teamSize).sorted == Vector(1, 2, 2, 2, 3, 4))
    assert(teams.map(_.team.teamSize).max == 4)
    assert(c(first, "J08", Ctr.EmittedPair) == 12 && c(first, "J08", Ctr.ExpectedPairs) == 12)
    assert(c(first, "J08", Ctr.OversizeTeam) == 0)
    val pairs = Fx
      .lines(first.pairs.resolve("pairs"))
      .map(l => Json.decode[CoauthorPairCandidate](l.split("\t", 2)(1)).toOption.get)
    assert(
      pairs.size == 12 && pairs.forall(p =>
        p.researcherA < p.researcherB && p.positionA != p.positionB
      )
    )
    assert(pairs.forall(_.provenance.sources.head.datasetVersion == "2026-11-01"))
  }

  test("pair candidates equal the checked expected output") {
    val actual = Fx.lines(first.pairs.resolve("pairs")).map(_.split("\t", 2)(1)).sorted
    val expected = Files
      .readAllLines(
        java.nio.file.Paths.get("src/test/resources/expected/dblp-sample-pair-candidates.jsonl"),
        UTF_8
      )
      .toArray
      .toVector
      .map(_.toString)
    assert(actual == expected)
  }

  test("J09 writes the Spark export layout with parts, manifests and a record count that matches") {
    val counts = scala.collection.mutable.Map.empty[ExportFamily, Long]
    ExportFamily.values.foreach { f =>
      val dir = SparkExport
        .partitionDir(first.exportDblp.toString, f, "dblp", "2026-11-01", Fx.RunId)
        .toOption
        .get
      val manifestFile = java.nio.file.Paths.get(dir, SparkExport.ManifestFileName)
      val manifest = Json.decode[ExportManifest](Files.readString(manifestFile)).toOption.get
      assert(
        manifest.partitionCount == 3 && manifest.compression == ExportCompression.Gzip && manifest.family == f
      )
      (0 until 3).foreach(i =>
        assert(
          Files.isRegularFile(
            java.nio.file.Paths.get(dir, SparkExport.partFileName(i, ExportCompression.Gzip))
          )
        )
      )
      counts(f) = manifest.recordCount
    }
    assert(counts(ExportFamily.Work) == 7 && counts(ExportFamily.AuthorMention) == 14)
    assert(counts(ExportFamily.Team) == 6 && counts(ExportFamily.PairCandidate) == 12)
    assert(counts(ExportFamily.Topic) == 0 && counts(ExportFamily.Institution) == 0)
    // one work's records share a part index across families
    val workDir = SparkExport
      .partitionDir(first.exportDblp.toString, ExportFamily.Work, "dblp", "2026-11-01", Fx.RunId)
      .toOption
      .get
    (0 until 3).foreach { i =>
      val part =
        java.nio.file.Paths.get(workDir, SparkExport.partFileName(i, ExportCompression.Gzip))
      Fx.gzLines(part).foreach { l =>
        val w = SparkExport.decodeLine[WorkRecord](l).toOption.get
        assert(SparkExport.partitionIndex(w.workId, 3) == i)
      }
    }
  }

  test(
    "J09 OpenAlex export has topics and institutions merged by id, and J09 records skipped snapshots"
  ) {
    val topicDir = SparkExport
      .partitionDir(
        first.exportOpenAlex.toString,
        ExportFamily.Topic,
        "openalex",
        "api-2026-11-04",
        Fx.RunId
      )
      .toOption
      .get
    val manifest = Json
      .decode[ExportManifest](
        Files.readString(java.nio.file.Paths.get(topicDir, SparkExport.ManifestFileName))
      )
      .toOption
      .get
    assert(manifest.recordCount > 0)
    val topics = (0 until 3)
      .flatMap(i =>
        Fx.gzLines(
          java.nio.file.Paths.get(topicDir, SparkExport.partFileName(i, ExportCompression.Gzip))
        )
      )
      .map(SparkExport.decodeLine[Topic](_).toOption.get)
    assert(topics.map(_.topicId).distinct.size == topics.size) // one record per topic id
    assert(c(first, "J09-dblp", Ctr.SkippedOtherSnapshot) == 0)
  }

  test("repeat run with the same input and configuration is byte-identical in every stage") {
    val again =
      new Chain(tmp.resolve("run2"), dblpSplit = None) // different split layout, same logical input
    again.run()
    first.stageDirs.zip(again.stageDirs).foreach { case ((name, a), (_, b)) =>
      assert(Fx.logicalChecksum(a) == Fx.logicalChecksum(b), s"logical content differs in $name")
    }
    // same split layout: identical bytes
    val third = new Chain(tmp.resolve("run3"))
    third.run()
    first.stageDirs.zip(third.stageDirs).foreach { case ((name, a), (_, b)) =>
      assert(Fx.rawChecksum(a) == Fx.rawChecksum(b), s"bytes differ in $name")
    }
    println(
      "CHECKSUMS " + first.stageDirs
        .map((n, d) => s"$n=${Fx.logicalChecksum(d).take(16)}")
        .mkString(" ")
    )
    Fx.deleteTree(tmp)
  }
}
