package scholarchain.contracts

import java.nio.file.{Files, Paths}

import org.apache.spark.sql.SparkSession
import org.scalatest.funsuite.AnyFunSuite
import scholarchain.contracts.RealPipeline.Run
import scholarchain.core.json.Json
import scholarchain.core.model.*
import upickle.default.ReadWriter

/**
 * Spark -> Phase 7 boundary: the four load manifests written by a real `AnalyticsRun` agree with
 * the Parquet that was written, with the run manifest, and with the load-target rules (no pair
 * tables for Neptune, DynamoDB or S3 Vectors; temporal tables only in the S3 manifest).
 *
 * Inputs: the `rich` run of [[RealPipeline]] (three yearly windows and one range, so there are two
 * comparable window pairs and a COAUTHORED_WITH pair that appears in several windows) and the
 * single-window `sample` run (no comparable pair, so no temporal table).
 */
final class SparkToLoadManifestContractSpec extends AnyFunSuite {
  private lazy val spark: SparkSession = SparkConsumerSupport.newSession("load-manifest-contract")

  private def manifest[A: ReadWriter](r: Run, t: LoadTarget): A = {
    val path = SparkOutput
      .loadManifestPath(r.cfg.outputRoot, t, r.cfg.graphPolicyVersion, r.sparkRunId)
      .fold(e => fail(e), identity)
    assert(Files.isRegularFile(Paths.get(path)), s"${r.name}: missing $path")
    Json
      .decode[A](Files.readString(Paths.get(path)))
      .fold(e => fail(s"$path: ${e.message}"), identity)
  }

  private def runs: Seq[Run] = Seq(RealPipeline.sample, RealPipeline.rich)

  private def tablesOf(r: Run): Map[LoadTarget, Vector[OutputTableRef]] = Map(
    LoadTarget.Neptune -> manifest[NeptuneLoadManifest](r, LoadTarget.Neptune).tables,
    LoadTarget.DynamoDb -> manifest[DynamoDbLoadManifest](r, LoadTarget.DynamoDb).tables,
    LoadTarget.S3Vectors -> manifest[S3VectorsLoadManifest](r, LoadTarget.S3Vectors).tables,
    LoadTarget.S3 -> manifest[S3LoadManifest](r, LoadTarget.S3).tables
  )

  test(
    "every manifest table row count equals the Parquet row count on disk and the run manifest entry"
  ) {
    for (r <- runs; (target, tables) <- tablesOf(r)) {
      assert(tables.nonEmpty, s"${r.name} $target: empty manifest")
      val runRefs = r.result.manifest.outputs.map(o => (o.table, o.uri, o.windowId) -> o).toMap
      tables.foreach { ref =>
        val inRun = runRefs.getOrElse(
          (ref.table, ref.uri, ref.windowId),
          fail(s"${r.name} $target: ${ref.table} ${ref.uri} not in the run manifest")
        )
        assert(
          ref == inRun,
          s"${r.name} $target ${ref.table}: manifest ref differs from the run manifest ref"
        )
        val onDisk = spark.read.parquet(ref.uri).count()
        assert(
          ref.recordCount == onDisk,
          s"${r.name} $target ${ref.table} ${ref.windowId}: manifest ${ref.recordCount}, Parquet $onDisk"
        )
        val files = Paths.get(ref.uri).toFile.listFiles().count(_.getName.endsWith(".parquet"))
        assert(ref.partitionCount == files, s"${r.name} $target ${ref.table}: partitionCount")
      }
    }
  }

  test("run manifest OUTPUT_ROWS_<table> counters equal the sum of the table's Parquet rows") {
    for (r <- runs) {
      val k = r.result.manifest.counts
      r.result.manifest.outputs.groupBy(_.table).foreach { (t, refs) =>
        val disk = refs.map(ref => spark.read.parquet(ref.uri).count()).sum
        assert(k(s"OUTPUT_ROWS_${t.wire}") == disk, s"${r.name} ${t.wire}")
      }
    }
  }

  test("the S3 manifest lists every table the run wrote, exactly once each") {
    for (r <- runs) {
      val s3 = tablesOf(r)(LoadTarget.S3)
      assert(s3.toSet == r.result.manifest.outputs.toSet, r.name)
      assert(s3.size == s3.toSet.size, s"${r.name}: duplicate entry")
    }
  }

  test(
    "Neptune, DynamoDB and S3 Vectors manifests contain no pair table and no pair-scoped window key"
  ) {
    for (r <- runs; (target, tables) <- tablesOf(r) if target != LoadTarget.S3) {
      assert(!tables.exists(_.table.pairScoped), s"${r.name} $target: pair table")
      assert(!tables.exists(_.table == OutputTable.TemporalDeltas), s"${r.name} $target")
      assert(!tables.exists(_.table == OutputTable.TemporalSummaries), s"${r.name} $target")
      assert(
        !tables.flatMap(_.windowId).exists(WindowPairKey.isValid),
        s"${r.name} $target: a pair key as window id"
      )
    }
    assert(
      tablesOf(RealPipeline.rich)(LoadTarget.Neptune).map(_.table).toSet == Set(
        OutputTable.Nodes,
        OutputTable.Edges
      )
    )
    assert(
      tablesOf(RealPipeline.rich)(LoadTarget.S3Vectors).map(_.table).toSet == Set(
        OutputTable.SemanticSummaries
      )
    )
  }

  test(
    "temporal tables appear only in the S3 manifest, and exactly for the comparable window pairs"
  ) {
    val rich = RealPipeline.rich
    val s3 = tablesOf(rich)(LoadTarget.S3)
    val pairs = s3.filter(_.table.pairScoped)
    // yearly 2018, 2019, 2020 give 2 comparable consecutive pairs; the range window has no equal-rule partner
    val keys = pairs.filter(_.table == OutputTable.TemporalDeltas).flatMap(_.windowId).toSet
    info(s"rich: temporal delta pair keys in the S3 manifest: ${keys.toVector.sorted}")
    assert(keys.nonEmpty && keys.forall(WindowPairKey.isValid))
    assert(pairs.filter(_.table == OutputTable.TemporalSummaries).flatMap(_.windowId).toSet == keys)
    assert(rich.result.manifest.counts("TEMPORAL_WINDOW_PAIRS") == keys.size.toLong)
    val sampleS3 = tablesOf(RealPipeline.sample)(LoadTarget.S3)
    assert(
      sampleS3.forall(!_.table.pairScoped),
      "a single-window run has no comparable pair and writes no temporal table"
    )
    // the S3 manifest names both windows of every pair
    val s3m = manifest[S3LoadManifest](rich, LoadTarget.S3)
    keys.foreach { k =>
      val Array(prev, next) = k.split("_", 2)
      assert(
        s3m.windowIds.contains(prev) && s3m.windowIds.contains(next),
        s"pair $k not covered by windowIds"
      )
    }
  }

  test(
    "manifests carry the run's policy labels, the Spark run id in provenance, and a window list equal to the configuration"
  ) {
    for (r <- runs) {
      val cfgWindows = r.cfg.windowIds
      val n = manifest[NeptuneLoadManifest](r, LoadTarget.Neptune)
      val d = manifest[DynamoDbLoadManifest](r, LoadTarget.DynamoDb)
      val v = manifest[S3VectorsLoadManifest](r, LoadTarget.S3Vectors)
      val s = manifest[S3LoadManifest](r, LoadTarget.S3)
      Seq(
        (n.identityPolicyVersion, n.graphPolicyVersion, n.windowIds, n.provenance),
        (d.identityPolicyVersion, d.graphPolicyVersion, d.windowIds, d.provenance),
        (v.identityPolicyVersion, v.graphPolicyVersion, v.windowIds, v.provenance),
        (s.identityPolicyVersion, s.graphPolicyVersion, s.windowIds, s.provenance)
      ).foreach { (ip, gp, w, p) =>
        assert(ip == RealPipeline.ErPolicy && gp == r.cfg.graphPolicyVersion, r.name)
        assert(w == cfgWindows, s"${r.name}: windowIds")
        assert(p.pipelineRunId == r.sparkRunId && p.sources.nonEmpty, r.name)
      }
    }
  }

  test(
    "COAUTHORED_WITH graph edge ids are distinct across all window tables; AUTHORED ids never collide with them"
  ) {
    for (r <- runs) {
      val edges = RealPipeline.table[GraphEdge](spark, r, OutputTable.Edges)
      val co = edges.filter(_.edgeType == EdgeType.CoauthoredWith)
      val others = edges.filterNot(_.edgeType == EdgeType.CoauthoredWith)
      assert(
        co.map(_.edgeId).distinct.size == co.size,
        s"${r.name}: a COAUTHORED_WITH edge id repeats across windows"
      )
      assert(
        others.map(_.edgeId).distinct.size == others.size,
        s"${r.name}: duplicate non-coauthor edge id"
      )
      assert(co.map(_.edgeId).toSet.intersect(others.map(_.edgeId).toSet).isEmpty, r.name)
      assert(
        r.result.manifest.counts("CHECK_GRAPH_EDGE_IDS_SHARED_ACROSS_WINDOWS_VIOLATIONS") == 0L,
        r.name
      )
    }
    // a pair with the same supporting works in two windows must still get two ids (rich run: one yearly and the range window)
    val rich = RealPipeline.rich
    val co = RealPipeline
      .table[GraphEdge](spark, rich, OutputTable.Edges)
      .filter(_.edgeType == EdgeType.CoauthoredWith)
    val byPairAndWorks = co.groupBy(e => (e.fromId, e.toId, e.supportingRecordIds.toSet))
    val repeated = byPairAndWorks.filter(_._2.size >= 2)
    info(s"rich: pairs seen in >= 2 windows with identical supporting works: ${repeated.size}")
    assert(
      repeated.nonEmpty,
      "the rich input must contain a pair with identical support in a yearly and the range window"
    )
    repeated.values.foreach(es => assert(es.map(_.edgeId).distinct.size == es.size))
  }

  test("coauthor edge ids (cae:) are also distinct across the window tables") {
    for (r <- runs) {
      val ce = RealPipeline.table[CoauthorEdge](spark, r, OutputTable.CoauthorEdges)
      assert(ce.map(_.edgeId).distinct.size == ce.size, r.name)
    }
  }
}
