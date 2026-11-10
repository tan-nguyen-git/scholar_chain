package scholarchain.storage

import org.scalatest.freespec.AnyFreeSpec
import org.scalatest.matchers.should.Matchers
import scholarchain.core.json.Json
import scholarchain.core.model.{
  CoauthorEdge,
  GraphEdge,
  GraphNode,
  NeptuneLoadManifest,
  OutputTable,
  OutputTableRef,
  S3VectorsLoadManifest,
  SemanticSummary
}
import scholarchain.core.ports.TableRowSourcePort
import scholarchain.storage.parquet.ParquetTableRowSource

/**
 * Reads the REAL Phase 6 bounded export, when it is on disk, through the production row source.
 *
 * WHY IT IS CONDITIONAL AND NOT SKIPPED. The Phase 6 export lives under the git-ignored
 * `target/phase6-spark/...`, so a fresh clone does not have it and these tests CANCEL rather than
 * fail; on a machine that has the export they RUN, and they are the only evidence in this module
 * that the reader reads the layout Spark actually wrote (`part-<index>-<uuid>-c000.snappy.parquet`
 * next to `_SUCCESS` and `.crc` files, window and policy as directory segments) rather than the
 * layout the convention describes.
 *
 * NOTHING IS LOADED HERE AND NOTHING IS WRITTEN. These tests only read.
 */
final class Phase6ExportSpec extends AnyFreeSpec with Matchers {
  private val exportRoot = new java.io.File(
    "target/phase6-spark/dblp-1000-s9-eventlog/analytics/v1"
  ).getAbsoluteFile

  private val loadDirectory = new java.io.File(
    exportRoot,
    "_load/graph=graph-v1-er-researcher-v1/run=run-6a1b2c3d-0021-4000-8000-000000000021"
  )

  private def requireExport(): Unit =
    if (!loadDirectory.isDirectory)
      cancel(
        s"the Phase 6 export is not on this machine (${loadDirectory.getName} is absent); " +
          "this test runs only where the bounded export exists"
      )

  private def manifestText(name: String): String =
    new String(
      java.nio.file.Files.readAllBytes(new java.io.File(loadDirectory, name).toPath),
      java.nio.charset.StandardCharsets.UTF_8
    )

  private val source = new ParquetTableRowSource()

  "the Neptune load manifest of run 0021 decodes and its tables are readable" in {
    requireExport()
    val manifest = Json.decode[NeptuneLoadManifest](manifestText("neptune-load-manifest.json"))
    manifest.isRight shouldBe true
    val valid = manifest.toOption.get
    valid.graphName shouldBe "scholarchain-graph"
    valid.identityPolicyVersion shouldBe "er-researcher-v1"
    val nodes = valid.tables.filter(_.table == OutputTable.Nodes)
    val edges = valid.tables.filter(_.table == OutputTable.Edges)
    nodes.size shouldBe 1
    edges.size should be >= 1
    // The row count in the manifest is the row count in the files.
    nodes.foreach(ref => source.rowCount(ref) shouldBe Right(ref.recordCount))
    edges.foreach(ref => source.rowCount(ref) shouldBe Right(ref.recordCount))
    info(
      s"run 0021 Neptune manifest: ${valid.tables.size} table references, " +
        s"${nodes.map(_.recordCount).sum} node rows, ${edges.map(_.recordCount).sum} edge rows " +
        s"across ${valid.windowIds.size} windows"
    )
  }

  "every node of the real export decodes into a core GraphNode" in {
    requireExport()
    val manifest = Json
      .decode[NeptuneLoadManifest](manifestText("neptune-load-manifest.json"))
      .toOption
      .get
    val ref = manifest.tables.find(_.table == OutputTable.Nodes).get
    val decoded = readAll[GraphNode](ref)
    decoded.rowsRead shouldBe ref.recordCount
    decoded.rejections shouldBe empty
    decoded.rows.map(_.nodeId).distinct.size shouldBe decoded.rows.size
    info(
      s"decoded ${decoded.rows.size} GraphNode rows with 0 rejections; node types: " +
        decoded.rows.map(_.nodeType.wire).distinct.sorted.mkString(", ")
    )
  }

  "every edge of the real export decodes, so its identifier matches its own content" in {
    requireExport()
    val manifest = Json
      .decode[NeptuneLoadManifest](manifestText("neptune-load-manifest.json"))
      .toOption
      .get
    val refs = manifest.tables.filter(_.table == OutputTable.Edges)
    val decoded = refs.map(readAll[GraphEdge])
    decoded.map(_.rowsRead).sum shouldBe refs.map(_.recordCount).sum
    decoded.flatMap(_.rejections) shouldBe empty
    val edges = decoded.flatMap(_.rows)
    // The core validator recomputes every edgeId from the edge's own content on decode, so zero
    // rejections across the whole export IS the statement "the identifiers match the Spark output".
    edges.map(_.edgeId).distinct.size shouldBe edges.size
    info(
      s"decoded ${edges.size} GraphEdge rows with 0 rejections; edge types: " +
        edges.map(_.edgeType.wire).distinct.sorted.mkString(", ")
    )
  }

  "every coauthor edge of the real export carries supporting works" in {
    requireExport()
    val manifest = Json
      .decode[NeptuneLoadManifest](manifestText("neptune-load-manifest.json"))
      .toOption
      .get
    val coauthorEdges = manifest.tables
      .filter(_.table == OutputTable.Edges)
      .flatMap(ref => readAll[GraphEdge](ref).rows)
      .filter(_.edgeType == scholarchain.core.model.EdgeType.CoauthoredWith)
    coauthorEdges.foreach(edge =>
      scholarchain.storage.neptune.NeptuneGraphModel.rejectionFor(0L, edge) shouldBe None
    )
    info(s"${coauthorEdges.size} COAUTHORED_WITH edges, all with supporting work evidence")
  }

  "the semantic summaries of the real export decode and carry text, not vectors" in {
    requireExport()
    val manifest = Json
      .decode[S3VectorsLoadManifest](manifestText("s3-vectors-load-manifest.json"))
      .toOption
      .get
    manifest.indexName shouldBe "scholarchain-summaries"
    manifest.embeddingModelId shouldBe None
    val nonEmpty = manifest.tables.filter(_.recordCount > 0L)
    val decoded = nonEmpty.map(readAll[SemanticSummary])
    decoded.flatMap(_.rejections) shouldBe empty
    val summaries = decoded.flatMap(_.rows)
    summaries.foreach(summary => summary.text.nonEmpty shouldBe true)
    info(
      s"decoded ${summaries.size} SemanticSummary rows; longest text " +
        s"${summaries.map(_.text.length).maxOption.getOrElse(0)} characters, which is why text " +
        "goes to the object store and only a pointer goes next to a vector"
    )
  }

  "a consolidated coauthor edge table of the real export decodes" in {
    requireExport()
    val coauthorDirectory = new java.io.File(
      exportRoot,
      "coauthor-edge/graph=graph-v1-er-researcher-v1/window=yearly-1997/" +
        "run=run-6a1b2c3d-0021-4000-8000-000000000021"
    )
    if (!coauthorDirectory.isDirectory) cancel("the coauthor-edge window directory is absent")
    val count = source
      .rowCount(
        OutputTableRef(
          OutputTable.CoauthorEdges,
          coauthorDirectory.getAbsolutePath,
          scholarchain.core.model.TableFormat.Parquet,
          0L,
          1,
          Vector.empty,
          Some("yearly-1997")
        )
      )
      .toOption
      .get
    val decoded = readAll[CoauthorEdge](
      OutputTableRef(
        OutputTable.CoauthorEdges,
        coauthorDirectory.getAbsolutePath,
        scholarchain.core.model.TableFormat.Parquet,
        count,
        1,
        Vector.empty,
        Some("yearly-1997")
      )
    )
    decoded.rejections shouldBe empty
    info(s"decoded $count CoauthorEdge rows of window yearly-1997 with 0 rejections")
  }

  private def readAll[A: upickle.default.ReadWriter](
      ref: OutputTableRef
  ): scholarchain.core.ports.DecodedRows[A] = {
    val stream = source.read(ref).toOption.get
    try TableRowSourcePort.decodeAll[A](stream).toOption.get
    finally stream.close()
  }
}
