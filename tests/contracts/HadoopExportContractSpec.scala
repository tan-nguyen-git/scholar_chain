package scholarchain.contracts

import java.io.{BufferedReader, InputStreamReader}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path as NioPath}
import java.util.zip.GZIPInputStream

import scala.jdk.CollectionConverters.*

import org.apache.spark.SparkConf
import org.apache.spark.sql.SparkSession
import org.scalatest.BeforeAndAfterAll
import org.scalatest.funsuite.AnyFunSuite
import scholarchain.adversarial.AdvSupport
import scholarchain.adversarial.AdvSupport.*
import scholarchain.core.ids.CanonicalPair
import scholarchain.core.json.{Json, Utf8Order}
import scholarchain.core.model.*
import scholarchain.hadoop.testkit.Fx
import scholarchain.spark.{CoauthorGraphBuilder, GraphBuildConfig}
import upickle.default.ReadWriter

/**
 * Producer (Hadoop J01, J07, J08, J09) and consumer (core SparkExport / ExportManifest, and the
 * Spark coauthor graph builder) agreement over the real DBLP sample and a synthetic Unicode file.
 * Everything the consumer side needs is re-derived here independently of the producer's own
 * ExportManifests line counting.
 */
final class HadoopExportContractSpec extends AnyFunSuite with BeforeAndAfterAll {
  private val tmp = Fx.tempDir("contract-export-")
  private val Parts = 3
  private val C = cfg(partitions = Parts)

  private lazy val sample: Chain =
    new Chain(tmp.resolve("sample"), dblpSample, C).run(maxSplit = Some(400L))

  private lazy val synthetic: Chain = {
    val body = (1 to 40)
      .map { i =>
        article(
          f"conf/s/K$i%03d",
          (1 to (i % 7) + 1).map(j => s"Author 中$j") :+ "Jürgen 😀",
          title = s"Tést $i",
          year = (1995 + i % 25).toString,
          extra = s"<ee>doi:10.1000/s.$i</ee>"
        )
      }
      .mkString("\n")
    new Chain(tmp.resolve("syn"), dblpFile(tmp, "syn.xml", body), C).run()
  }

  override protected def afterAll(): Unit = { deleteTree(tmp); super.afterAll() }

  private def gzCount(p: NioPath): Long = {
    val r = new BufferedReader(
      new InputStreamReader(new GZIPInputStream(Files.newInputStream(p)), UTF_8)
    )
    try Iterator.continually(r.readLine()).takeWhile(_ != null).size.toLong
    finally r.close()
  }

  private def partLines(chain: Chain, f: ExportFamily): Vector[Vector[String]] =
    (0 until Parts).toVector.map { i =>
      Fx.gzLines(
        exportDir(chain.exportOut, chain.c, f).resolve(
          SparkExport.partFileName(i, ExportCompression.Gzip)
        )
      )
    }

  private def manifest(chain: Chain, f: ExportFamily): ExportManifest =
    Json
      .decode[ExportManifest](
        Files.readString(
          exportDir(chain.exportOut, chain.c, f).resolve(SparkExport.ManifestFileName)
        )
      )
      .toOption
      .get

  private def decoded[A: ReadWriter](chain: Chain, f: ExportFamily): Vector[A] =
    partLines(chain, f).flatten.map(l =>
      SparkExport.decodeLine[A](l).fold(m => fail(s"${f.wire}: $m: $l"), identity)
    )

  private def chains: Seq[(String, Chain)] =
    Seq("dblp sample" -> sample, "synthetic unicode" -> synthetic)

  test(
    "layout: each family has a manifest and exactly the declared gzip parts under export/v1/<dir>/dataset/snapshot/run"
  ) {
    for ((name, chain) <- chains; f <- ExportFamily.values) {
      val dir = exportDir(chain.exportOut, chain.c, f)
      assert(
        dir.toString.endsWith(s"export/v1/${f.dir}/dataset=dblp/snapshot=2026-11-01/run=$RunId"),
        name
      )
      val files = Files
        .list(dir)
        .iterator()
        .asScala
        .map(_.getFileName.toString)
        .filterNot(_.startsWith("."))
        .toSet
      val expected = (0 until Parts)
        .map(SparkExport.partFileName(_, ExportCompression.Gzip))
        .toSet + SparkExport.ManifestFileName
      assert(files == expected, s"$name ${f.wire}: $files")
    }
  }

  test(
    "manifest decodes through core ExportManifest and its counts equal independent part line counts"
  ) {
    for ((name, chain) <- chains; f <- ExportFamily.values) {
      val m = manifest(chain, f)
      assert(
        m.family == f && m.compression == ExportCompression.Gzip && m.partitionCount == Parts,
        s"$name ${f.wire}"
      )
      assert(m.snapshot.datasetId == "dblp" && m.snapshot.datasetVersion == "2026-11-01")
      val counted = (0 until Parts).map { i =>
        gzCount(
          exportDir(chain.exportOut, chain.c, f).resolve(
            SparkExport.partFileName(i, ExportCompression.Gzip)
          )
        )
      }.toVector
      assert(m.partitionRecordCounts == counted, s"$name ${f.wire}")
      assert(m.recordCount == counted.sum, s"$name ${f.wire}")
      assert(m.provenance.pipelineRunId == RunId && m.provenance.sources.nonEmpty)
    }
  }

  test(
    "expected record counts: sample 7 works / 14 mentions / 6 teams / 12 pairs; manifests agree with stage counters"
  ) {
    val s = sample
    assert(manifest(s, ExportFamily.Work).recordCount == 7L)
    assert(manifest(s, ExportFamily.AuthorMention).recordCount == 14L)
    assert(manifest(s, ExportFamily.Team).recordCount == 6L)
    assert(manifest(s, ExportFamily.PairCandidate).recordCount == 12L)
    assert(
      manifest(s, ExportFamily.Topic).recordCount == 0L && manifest(
        s,
        ExportFamily.Institution
      ).recordCount == 0L
    )
    assert(s.ctr("J09", "EXPORT_" + ExportFamily.PairCandidate.wire) == 12L)
  }

  test(
    "every exported line decodes and re-encodes to the identical canonical line (no blank lines)"
  ) {
    def check[A: ReadWriter](chain: Chain, f: ExportFamily): Unit =
      partLines(chain, f).flatten.foreach { l =>
        assert(l.nonEmpty && l == l.trim, s"${f.wire} blank or padded line")
        val a = SparkExport.decodeLine[A](l).fold(m => fail(m), identity)
        assert(SparkExport.encodeLine(a) == Right(l), s"${f.wire} not canonical")
      }
    for ((_, c) <- chains) {
      check[WorkRecord](c, ExportFamily.Work)
      check[AuthorMention](c, ExportFamily.AuthorMention)
      check[PublicationTeam](c, ExportFamily.Team)
      check[CoauthorPairCandidate](c, ExportFamily.PairCandidate)
    }
  }

  test(
    "provenance survives on every exported record, manifest and reject: source, run id, transformation"
  ) {
    def check(name: String, p: Provenance): Unit = {
      assert(p.sources.nonEmpty, name)
      assert(p.pipelineRunId == RunId, name)
      assert(p.transformationId.nonEmpty && p.transformationVersion.nonEmpty, name)
      assert(
        p.sources.forall(s =>
          s.datasetId == "dblp" && s.datasetVersion == "2026-11-01" && s.recordId.nonEmpty
        ),
        name
      )
    }
    for ((n, c) <- chains) {
      decoded[WorkRecord](c, ExportFamily.Work).foreach { w =>
        check(s"$n work ${w.workId}", w.provenance)
        w.authors.foreach(a => check(s"$n nested mention ${a.mentionId}", a.provenance))
      }
      decoded[AuthorMention](c, ExportFamily.AuthorMention).foreach(m =>
        check(s"$n mention", m.provenance)
      )
      decoded[PublicationTeam](c, ExportFamily.Team).foreach(t =>
        check(s"$n team ${t.workId}", t.provenance)
      )
      decoded[CoauthorPairCandidate](c, ExportFamily.PairCandidate).foreach(p =>
        check(s"$n pair ${p.workId}", p.provenance)
      )
      Fx.lines(c.dblp.resolve("rejects")).foreach { l =>
        check(
          s"$n reject",
          Json.decode[RejectedRecord](l).fold(e => fail(e.message), identity).provenance
        )
      }
    }
  }

  test("pair provenance traces to the source record of its own work") {
    for ((n, c) <- chains) {
      val works = decoded[WorkRecord](c, ExportFamily.Work).map(w => w.workId -> w).toMap
      decoded[CoauthorPairCandidate](c, ExportFamily.PairCandidate).foreach { p =>
        val w = works(p.workId)
        assert(
          p.provenance.sources
            .map(_.recordId)
            .toSet
            .subsetOf(w.provenance.sources.map(_.recordId).toSet),
          s"$n ${p.workId}"
        )
      }
    }
  }

  test(
    "pair order obeys core CanonicalPair (UTF-8 byte order) and positions are present and in range"
  ) {
    for ((n, c) <- chains) {
      val mentions = decoded[AuthorMention](c, ExportFamily.AuthorMention).groupBy(_.workId)
      val pairs = decoded[CoauthorPairCandidate](c, ExportFamily.PairCandidate)
      assert(pairs.nonEmpty, n)
      pairs.foreach { p =>
        assert(CanonicalPair.ordered(p.researcherA, p.researcherB).isRight, s"$n ${p}")
        assert(p.pair == CanonicalPair.ordered(p.researcherA, p.researcherB))
        assert(Utf8Order.compare(p.researcherA, p.researcherB) < 0)
        val positions = mentions(p.workId).map(_.position).toSet
        assert(
          positions.contains(p.positionA) && positions.contains(p.positionB),
          s"$n ${p.workId}"
        )
        assert(p.positionA != p.positionB)
      }
    }
  }

  test(
    "cross-family consistency: pairs per work = n(n-1)/2, members come from the team, ids resolve to works"
  ) {
    for ((n, c) <- chains) {
      val works = decoded[WorkRecord](c, ExportFamily.Work).map(_.workId).toSet
      val teams = decoded[PublicationTeam](c, ExportFamily.Team).map(t => t.workId -> t).toMap
      val mentions = decoded[AuthorMention](c, ExportFamily.AuthorMention)
      val pairs = decoded[CoauthorPairCandidate](c, ExportFamily.PairCandidate)
      assert(teams.keySet.subsetOf(works), n)
      assert(mentions.map(_.workId).toSet.subsetOf(works), n)
      assert(mentions.size == decoded[WorkRecord](c, ExportFamily.Work).map(_.authors.size).sum, n)
      val byWork = pairs.groupBy(_.workId)
      assert(byWork.keySet.subsetOf(teams.keySet), n)
      teams.foreach { (id, t) =>
        val expected = t.teamSize * (t.teamSize - 1) / 2
        assert(
          byWork.get(id).map(_.size).getOrElse(0) == expected,
          s"$n $id teamSize=${t.teamSize}"
        )
        byWork.getOrElse(id, Vector.empty).foreach { p =>
          assert(t.researcherIds.contains(p.researcherA) && t.researcherIds.contains(p.researcherB))
          assert(
            p.teamSize == t.teamSize && p.year == t.year && p.identityPolicyVersion == t.identityPolicyVersion
          )
        }
        assert(
          t.researcherIds.distinct.size == t.researcherIds.size && t.teamSize == t.researcherIds.size
        )
      }
    }
  }

  test(
    "partitioning contract: a record sits in part SHA-256(key) mod 3, so one work's records share a part number"
  ) {
    for ((n, c) <- chains) {
      def keys[A: ReadWriter](f: ExportFamily, key: A => String): Unit =
        partLines(c, f).zipWithIndex.foreach { (lines, i) =>
          lines.foreach { l =>
            val a = SparkExport.decodeLine[A](l).fold(m => fail(m), identity)
            assert(SparkExport.partitionIndex(key(a), Parts) == i, s"$n ${f.wire} line in part $i")
          }
        }
      keys[WorkRecord](ExportFamily.Work, _.workId)
      keys[AuthorMention](ExportFamily.AuthorMention, _.workId)
      keys[PublicationTeam](ExportFamily.Team, _.workId)
      keys[CoauthorPairCandidate](ExportFamily.PairCandidate, _.workId)
    }
  }

  test(
    "line order contract: lines in a part are sorted by partition key, then by line text, in UTF-8 byte order"
  ) {
    for ((n, c) <- chains) {
      def sorted(f: ExportFamily, key: String => String): Unit =
        partLines(c, f).foreach { lines =>
          val keyed = lines.map(l => (key(l), l))
          val expected =
            keyed.sorted(using Utf8Order.tuple3.on[(String, String)](t => (t._1, t._2, "")))
          assert(keyed == expected, s"$n ${f.wire}")
        }
      def workKey(l: String): String = ujson.read(l)("workId").str
      sorted(ExportFamily.AuthorMention, workKey)
      sorted(ExportFamily.Team, workKey)
      sorted(ExportFamily.PairCandidate, workKey)
      sorted(ExportFamily.Work, workKey)
    }
  }

  test(
    "idempotent path: rerunning the same run id into a new root gives byte-identical parts and manifests"
  ) {
    val again = new Chain(tmp.resolve("again"), dblpSample, C).run(maxSplit = Some(400L))
    for (f <- ExportFamily.values) {
      val a = exportDir(sample.exportOut, C, f)
      val b = exportDir(again.exportOut, C, f)
      val names = listFiles(a).map(p => a.relativize(p).toString).sorted
      assert(names == listFiles(b).map(p => b.relativize(p).toString).sorted)
      names.filter(_.endsWith(SparkExport.ManifestFileName)).foreach { m =>
        assert(
          Files.readString(a.resolve(m)) == Files.readString(b.resolve(m)),
          s"${f.wire} manifest"
        )
      }
      // gzip headers carry no timestamp from the JDK stream, so parts are comparable by content
      (0 until Parts).foreach { i =>
        val pf = SparkExport.partFileName(i, ExportCompression.Gzip)
        assert(Fx.gzLines(a.resolve(pf)) == Fx.gzLines(b.resolve(pf)), s"${f.wire} part $i")
      }
    }
  }

  test("a different run id yields a different directory and leaves the first run untouched") {
    val other = cfg(partitions = Parts, runId = "run-33333333-3333-4333-8333-333333333333")
    val before = Fx.rawChecksum(sample.exportOut)
    val ch = new Chain(tmp.resolve("other"), dblpSample, other).run()
    assert(
      exportDir(ch.exportOut, other, ExportFamily.Work) != exportDir(
        sample.exportOut,
        C,
        ExportFamily.Work
      )
    )
    assert(Fx.rawChecksum(sample.exportOut) == before)
    assert(manifest(ch, ExportFamily.Work).provenance.pipelineRunId == other.runId)
  }

  test(
    "Spark consumer: J09 team lines wrapped as S05 envelopes give Spark the same pair-occurrence count as J08"
  ) {
    val spark = SparkSession
      .builder()
      .config(
        new SparkConf(false)
          .setMaster("local[2]")
          .setAppName("scholarchain-hadoop-export-contract")
          .set("spark.ui.enabled", "false")
          .set("spark.driver.host", "127.0.0.1")
          .set("spark.driver.bindAddress", "127.0.0.1")
      )
      .getOrCreate()
    try {
      spark.sparkContext.setLogLevel("ERROR")
      for ((n, c) <- chains) {
        val lines = partLines(c, ExportFamily.Team).flatten.map(l =>
          """{"type":"publication-team","record":""" + l + "}"
        )
        val teams = decoded[PublicationTeam](c, ExportFamily.Team)
        val graph = CoauthorGraphBuilder.fromJsonLines(
          spark.sparkContext.parallelize(lines, 2),
          GraphBuildConfig(1900, 2100, "exact-v1", RunId, Some("contract-test"))
        )
        try {
          assert(graph.counts.rejectedLines == 0L, n)
          assert(graph.counts.publications == teams.size.toLong, n)
          val j08 = c.pairRecords.size.toLong
          assert(graph.counts.publicationPairOccurrences == j08, n)
          assert(
            graph.counts.publicationPairOccurrences == teams
              .map(t => t.teamSize.toLong * (t.teamSize - 1) / 2)
              .sum,
            n
          )
          assert(graph.counts.authorIds == teams.flatMap(_.researcherIds).distinct.size.toLong, n)
          assert(
            graph.counts.coauthorEdges == c.pairRecords
              .map(p => (p.researcherA, p.researcherB))
              .distinct
              .size
              .toLong,
            n
          )
        } finally graph.release()
      }
    } finally spark.stop()
  }

  test(
    "H-06: a run in which no team has a pair exports an empty pair family with manifest count 0"
  ) {
    val body =
      article("conf/g/Solo1", Seq("Ann Lee")) + "\n" + article("conf/g/Solo2", Seq("Bo Li"))
    val chain = new Chain(tmp.resolve("solo"), dblpFile(tmp, "solo.xml", body), C).run()
    val m = manifest(chain, ExportFamily.PairCandidate)
    assert(m.recordCount == 0L)
    assert(partLines(chain, ExportFamily.PairCandidate).forall(_.isEmpty))
    val files = Files
      .list(exportDir(chain.exportOut, chain.c, ExportFamily.PairCandidate))
      .iterator()
      .asScala
      .map(_.getFileName.toString)
      .filterNot(_.startsWith("."))
      .toSet
    assert(
      files == (0 until Parts)
        .map(SparkExport.partFileName(_, ExportCompression.Gzip))
        .toSet + SparkExport.ManifestFileName
    )
  }

  test("H-03: the Work export of a run with a conflicting duplicate key has unique workIds") {
    val a = article("journals/x/DupC", Seq("Ann Lee", "Bo Li"), title = "First.")
    val b = article("journals/x/DupC", Seq("Ann Lee", "Bo Li", "Cy Dee"), title = "Second.")
    val chain = new Chain(tmp.resolve("conf"), dblpFile(tmp, "conf.xml", a + "\n" + b), C).run()
    val ids = decoded[WorkRecord](chain, ExportFamily.Work).map(_.workId)
    assert(ids.nonEmpty && ids.distinct.size == ids.size)
    assert(manifest(chain, ExportFamily.Work).recordCount == ids.size.toLong)
  }

  test("OBSERVED interface gap: Spark's builder reads S05 envelopes, not bare J09 export lines") {
    val spark = SparkSession
      .builder()
      .config(
        new SparkConf(false)
          .setMaster("local[1]")
          .setAppName("scholarchain-bare-line")
          .set("spark.ui.enabled", "false")
          .set("spark.driver.host", "127.0.0.1")
          .set("spark.driver.bindAddress", "127.0.0.1")
      )
      .getOrCreate()
    try {
      val lines = partLines(sample, ExportFamily.Team).flatten
      val graph = CoauthorGraphBuilder.fromJsonLines(
        spark.sparkContext.parallelize(lines, 1),
        GraphBuildConfig(1900, 2100, "exact-v1", RunId, Some("contract-test"))
      )
      try {
        println(
          s"OBSERVED bare export lines into Spark builder: input=${graph.counts.inputLines} rejected=${graph.counts.rejectedLines}"
        )
        // Not an assertion about correctness: rejected lines are counted, never dropped silently.
        assert(graph.counts.inputLines == lines.size.toLong)
        assert(
          graph.counts.rejectedLines + graph.counts.publications + graph.counts.outsideWindowTeams == lines.size.toLong
        )
      } finally graph.release()
    } finally spark.stop()
  }
}
