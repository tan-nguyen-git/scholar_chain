package scholarchain.storage

import org.scalatest.freespec.AnyFreeSpec
import org.scalatest.matchers.should.Matchers
import scholarchain.core.Fixtures
import scholarchain.core.json.Json
import scholarchain.core.model.{
  CoauthorEdge,
  GraphEdge,
  GraphNode,
  OutputTable,
  OutputTableRef,
  ResearcherMetrics,
  SemanticSummary,
  TableFormat
}
import scholarchain.core.ports.{RowCodec, StorageErrorKind, TableRowSourcePort}
import scholarchain.storage.fakes.ParquetFixtures
import scholarchain.storage.parquet.{ParquetJson, ParquetTableRowSource, TableRowSources}

/**
 * The Parquet row source, against REAL Parquet files written by the test and read back through the
 * core codecs. This is the serialization-and-deserialization coverage the Phase 7 test inventory
 * asks for on the reading side.
 */
final class ParquetTableRowSourceSpec extends AnyFreeSpec with Matchers {
  private val temporary = java.nio.file.Files.createTempDirectory("sc-parquet-spec").toFile

  private def json[A: upickle.default.ReadWriter](value: A): ujson.Obj =
    ujson.read(Json.encode(value).toOption.get).obj.pipeTo(o => ujson.Obj.from(o.toVector))

  extension [A](self: A) private def pipeTo[B](f: A => B): B = f(self)

  private def refOf(dir: java.io.File, table: OutputTable, count: Long): OutputTableRef =
    OutputTableRef(
      table,
      dir.getAbsolutePath,
      TableFormat.Parquet,
      count,
      1,
      Vector.empty,
      None
    )

  "a written table is read back row for row" in {
    val dir = new java.io.File(temporary, "nodes-roundtrip")
    val rows = Vector(json(Fixtures.node), json(Fixtures.node.copy(label = "Another Label")))
    val _ = ParquetFixtures.writeTable(dir, 0, rows)
    val source = new ParquetTableRowSource()
    val stream = source.read(refOf(dir, OutputTable.Nodes, 2L)).toOption.get
    val decoded =
      try TableRowSourcePort.decodeAll[GraphNode](stream).toOption.get
      finally stream.close()
    decoded.rowsRead shouldBe 2L
    decoded.rejections shouldBe empty
    decoded.rows.map(_.nodeId) shouldBe Vector(Fixtures.node.nodeId, Fixtures.node.nodeId)
    decoded.rows.map(_.label) shouldBe Vector(Fixtures.node.label, "Another Label")
  }

  "a record with nested records, lists and string maps survives the round trip" in {
    val dir = new java.io.File(temporary, "edges-nested")
    // A graph edge carries a nested provenance record, a list of supporting record ids and a
    // string-to-string property map, so one row exercises all three nested Parquet shapes.
    val _ = ParquetFixtures.writeTable(dir, 0, Vector(json(Fixtures.graphEdge)))
    val source = new TableRowSources()
    val stream = source.read(refOf(dir, OutputTable.Edges, 1L)).toOption.get
    val decoded =
      try TableRowSourcePort.decodeAll[GraphEdge](stream).toOption.get
      finally stream.close()
    decoded.rows.size shouldBe 1
    val edge = decoded.rows.head
    edge shouldBe Fixtures.graphEdge
    edge.properties shouldBe Fixtures.graphEdge.properties
    edge.supportingRecordIds shouldBe Fixtures.graphEdge.supportingRecordIds
    edge.provenance shouldBe Fixtures.graphEdge.provenance
  }

  "an absent optional field reads back as None, not as an empty string" in {
    val dir = new java.io.File(temporary, "metrics-optional")
    val withoutCommunity = Fixtures.metrics.copy(communityId = None, bridge = None, coreness = None)
    val _ = ParquetFixtures.writeTable(dir, 0, Vector(json(withoutCommunity)))
    val source = new ParquetTableRowSource()
    val stream = source.read(refOf(dir, OutputTable.ResearcherMetrics, 1L)).toOption.get
    val decoded =
      try TableRowSourcePort.decodeAll[ResearcherMetrics](stream).toOption.get
      finally stream.close()
    decoded.rows.head.communityId shouldBe None
    decoded.rows.head.bridge shouldBe None
    decoded.rows.head.coreness shouldBe None
  }

  "a row whose identifier does not match its content is rejected, never returned" in {
    val dir = new java.io.File(temporary, "edges-stale-id")
    // This is the stale COAUTHORED_WITH edge identifier of Phase 6 runs 0003 to 0009: the row looks
    // well formed but its edgeId was computed by the old formula. The core validator recomputes the
    // identifier, so the row cannot be loaded under the wrong key.
    val stale = json(Fixtures.graphEdge).pipeTo(o =>
      ujson.Obj.from(
        o.value.toVector.map((k, v) =>
          if (k == "edgeId") k -> (ujson.Str("ge:" + "0" * 64): ujson.Value) else k -> v
        )
      )
    )
    val _ = ParquetFixtures.writeTable(dir, 0, Vector(stale, json(Fixtures.graphEdge)))
    val source = new ParquetTableRowSource()
    val stream = source.read(refOf(dir, OutputTable.Edges, 2L)).toOption.get
    val decoded =
      try TableRowSourcePort.decodeAll[GraphEdge](stream).toOption.get
      finally stream.close()
    decoded.rowsRead shouldBe 2L
    decoded.rows.size shouldBe 1
    decoded.rejections.size shouldBe 1
    decoded.rejections.head.reason.wire shouldBe "VALIDATION_FAILURE"
  }

  "the row count comes from the file footers" in {
    val dir = new java.io.File(temporary, "summaries-count")
    val rows = Vector(json(Fixtures.semanticSummary))
    val _ = ParquetFixtures.writeTable(dir, 0, rows)
    val _ = ParquetFixtures.writeTable(dir, 1, rows)
    val source = new ParquetTableRowSource()
    source.rowCount(refOf(dir, OutputTable.SemanticSummaries, 2L)) shouldBe Right(2L)
    val stream = source.read(refOf(dir, OutputTable.SemanticSummaries, 2L)).toOption.get
    val decoded =
      try TableRowSourcePort.decodeAll[SemanticSummary](stream).toOption.get
      finally stream.close()
    decoded.rowsRead shouldBe 2L
  }

  "markers and checksum files in a Spark output directory are not read as data" in {
    ParquetTableRowSource.isPartFile("part-00000-abc-c000.snappy.parquet") shouldBe true
    ParquetTableRowSource.isPartFile("_SUCCESS") shouldBe false
    ParquetTableRowSource.isPartFile(".part-00000-abc-c000.snappy.parquet.crc") shouldBe false
    ParquetTableRowSource.isPartFile("part-00000.jsonl") shouldBe false
  }

  "a table directory that does not exist is NOT_FOUND, with no host or path in the message" in {
    val source = new ParquetTableRowSource()
    val missing = refOf(new java.io.File(temporary, "absent"), OutputTable.Nodes, 0L)
    val error = source.read(missing).left.toOption.get
    error.kind shouldBe StorageErrorKind.NotFound
    error.resource should not include temporary.getAbsolutePath
  }

  "a reference of another format is refused rather than guessed at" in {
    val dir = new java.io.File(temporary, "format-mismatch")
    dir.mkdirs()
    val source = new ParquetTableRowSource()
    val jsonlRef = refOf(dir, OutputTable.Nodes, 0L).copy(format = TableFormat.Jsonl)
    source.read(jsonlRef).left.toOption.get.kind shouldBe StorageErrorKind.InvalidRequest
  }

  "a long integer beyond exact double range is given as its decimal digits" in {
    ParquetJson.integerOf(12L) shouldBe ujson.Num(12.0)
    ParquetJson.integerOf((1L << 53) + 1L) shouldBe ujson.Str(((1L << 53) + 1L).toString)
  }

  "a coauthor edge row decodes with its evidence intact" in {
    val dir = new java.io.File(temporary, "coauthor-edges")
    val _ = ParquetFixtures.writeTable(dir, 0, Vector(json(Fixtures.edge)))
    val source = new ParquetTableRowSource()
    val stream = source.read(refOf(dir, OutputTable.CoauthorEdges, 1L)).toOption.get
    val decoded =
      try TableRowSourcePort.decodeAll[CoauthorEdge](stream).toOption.get
      finally stream.close()
    decoded.rows.head.representativeWorkIds shouldBe Fixtures.edge.representativeWorkIds
    decoded.rows.head.jointPublicationCount shouldBe Fixtures.edge.jointPublicationCount
  }

  "a row encodes back to the same record through the row codec" in {
    val row = RowCodec.encode(Fixtures.node).toOption.get
    RowCodec.decode[GraphNode](row) shouldBe Right(Fixtures.node)
  }
}
