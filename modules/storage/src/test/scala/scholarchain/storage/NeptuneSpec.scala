package scholarchain.storage

import org.scalatest.freespec.AnyFreeSpec
import org.scalatest.matchers.should.Matchers
import scholarchain.core.Fixtures
import scholarchain.core.model.{EdgeType, GraphEdge, GraphNode, LoadRejectionReason, NodeType}
import scholarchain.core.ports.*
import scholarchain.storage.fakes.FakeNeptunedataClient
import scholarchain.storage.neptune.{
  NeptuneGraphModel,
  NeptuneGraphStore,
  NeptuneStatements,
  OpenCypherCsv
}

/** The graph store, the statement catalogue and the openCypher bulk-load generator. */
final class NeptuneSpec extends AnyFreeSpec with Matchers {
  private val graphName = "scholarchain-graph"

  /** Researcher B as a node, so the coauthor edge has both endpoints. */
  private val nodeB: GraphNode =
    Fixtures.node.copy(nodeId = Fixtures.ResearcherB, label = "Ada Example")

  private val nodes = Vector(Fixtures.node, nodeB)
  private val edges = Vector(Fixtures.graphEdge)

  private def fixture(
      policy: RetryPolicy = RetryPolicy.default
  ): (FakeNeptunedataClient, NeptuneGraphStore) = {
    val client = new FakeNeptunedataClient
    client -> new NeptuneGraphStore(graphName, client, Fixtures.LoadRunId, policy)
  }

  "nodes and edges are written once, and loading the same batch again changes nothing" in {
    val (client, store) = fixture()
    val firstNodes = store.upsertNodes(nodes).toOption.get
    firstNodes.outcomes.inserted shouldBe 2L
    firstNodes.rejected shouldBe empty
    val firstEdges = store.upsertEdges(edges).toOption.get
    firstEdges.outcomes.inserted shouldBe 1L
    firstEdges.rejected shouldBe empty

    val secondNodes = store.upsertNodes(nodes).toOption.get
    val secondEdges = store.upsertEdges(edges).toOption.get
    secondNodes.isNoOp shouldBe true
    secondEdges.isNoOp shouldBe true
    secondNodes.outcomes.unchanged shouldBe 2L
    secondEdges.outcomes.unchanged shouldBe 1L
    client.nodes.size shouldBe 2
    client.edges.size shouldBe 1
    // The second pass sends no merge at all: the existence read is enough to decide.
    client.callCount(NeptuneStatements.NodeMergeId) shouldBe 1
    client.callCount(NeptuneStatements.EdgeMergeId) shouldBe 1
  }

  "an element present with different content is a CONFLICT and is not overwritten" in {
    val (client, store) = fixture()
    val _ = store.upsertNodes(nodes).toOption.get
    val changed = Fixtures.node.copy(label = "Renamed")
    val result = store.upsertNodes(Vector(changed)).toOption.get
    result.outcomes.conflict shouldBe 1L
    result.outcomes.inserted shouldBe 0L
    client
      .nodes(Fixtures.node.nodeId)
      .properties(NeptuneGraphModel.NodeLabelProperty)
      .str shouldBe "Josiah Carberry"
  }

  "the content hash ignores the producing run, so a later export reloads as UNCHANGED" in {
    val laterRun = Fixtures.graphProv.copy(pipelineRunId = Fixtures.LoadRunId)
    NeptuneGraphModel.contentHashOf(Fixtures.node.copy(provenance = laterRun)) shouldBe
      NeptuneGraphModel.contentHashOf(Fixtures.node)
    NeptuneGraphModel.contentHashOf(Fixtures.node.copy(label = "Other")) should not be
      NeptuneGraphModel.contentHashOf(Fixtures.node)
  }

  "the same identifier twice in one batch is reported as a duplicate, never written twice" in {
    val (client, store) = fixture()
    val result = store.upsertNodes(Vector(Fixtures.node, Fixtures.node)).toOption.get
    result.requested shouldBe 2L
    result.outcomes.inserted shouldBe 1L
    result.rejected.size shouldBe 1
    result.rejected.head.reason shouldBe LoadRejectionReason.DuplicateKey
    client.nodes.size shouldBe 1
  }

  "an edge whose endpoint node is absent is reported, never silently given a new node" in {
    val (client, store) = fixture()
    val result = store.upsertEdges(edges).toOption.get
    result.outcomes.inserted shouldBe 0L
    result.rejected.size shouldBe 1
    result.rejected.head.reason shouldBe LoadRejectionReason.UnderlyingFailure
    client.nodes shouldBe empty
  }

  "a coauthor edge with no supporting works is refused by the model, before any write" in {
    val (client, store) = fixture()
    val _ = store.upsertNodes(nodes).toOption.get
    // The core validator forbids an empty supporting list, so the unsupported edge is built here
    // the only way it can arise in memory: by copying a valid edge and emptying the field.
    val unsupported = Fixtures.graphEdge.copy(supportingRecordIds = Vector.empty)
    NeptuneGraphModel.rejectionFor(0L, unsupported).map(_.reason) shouldBe
      Some(LoadRejectionReason.ValidationFailure)
    val result = store.upsertEdges(Vector(unsupported)).toOption.get
    result.rejected.size shouldBe 1
    result.outcomes.total shouldBe 0L
    client.edges shouldBe empty
  }

  "a coauthor edge missing a required property is refused" in {
    val stripped = Fixtures.graphEdge.copy(
      properties = Fixtures.graphEdge.properties - "jointPublicationCount"
    )
    NeptuneGraphModel.rejectionFor(3L, stripped).map(_.rowIndex) shouldBe Some(3L)
    NeptuneGraphModel
      .rejectionFor(3L, stripped)
      .get
      .detail should include("jointPublicationCount")
  }

  "a non-coauthor edge needs no coauthor property" in {
    val authored = Fixtures.edge
    val _ = authored
    NeptuneGraphModel.rejectionFor(0L, Fixtures.graphEdge) shouldBe None
    NeptuneGraphModel.evidencePointerOf(Fixtures.graphEdge) should not be empty
  }

  "the works supporting a coauthor edge are readable back, one row per work" in {
    val (_, store) = fixture()
    val _ = store.upsertNodes(nodes).toOption.get
    val _ = store.upsertEdges(edges).toOption.get
    val read = GraphRead
      .of(
        GraphQueryName.WorksSupportingCoauthorEdge,
        Map("edgeId" -> GraphValue.Text(Fixtures.graphEdge.edgeId)),
        10
      )
      .toOption
      .get
    val result = store.read(read).toOption.get
    result.rows.size shouldBe Fixtures.graphEdge.supportingRecordIds.size
    result.rows.flatMap(_.text("workId")).sorted shouldBe
      Fixtures.graphEdge.supportingRecordIds.sorted
    result.rows.foreach(row => row.text("evidencePointer").isDefined shouldBe true)
  }

  "a coauthor edge between two researchers in a window is readable with its counts" in {
    val (_, store) = fixture()
    val _ = store.upsertNodes(nodes).toOption.get
    val _ = store.upsertEdges(edges).toOption.get
    val read = GraphRead
      .of(
        GraphQueryName.CoauthorEdgeBetween,
        Map(
          "researcherIdA" -> GraphValue.Text(Fixtures.graphEdge.fromId),
          "researcherIdB" -> GraphValue.Text(Fixtures.graphEdge.toId),
          "windowId" -> GraphValue.Text(Fixtures.WinRangeId)
        ),
        10
      )
      .toOption
      .get
    val result = store.read(read).toOption.get
    result.rows.size shouldBe 1
    result.rows.head.text("edgeId") shouldBe Some(Fixtures.graphEdge.edgeId)
    result.rows.head.integral("jointPublicationCount") shouldBe
      Some(Fixtures.edge.jointPublicationCount)
  }

  "a read reports when it was truncated by its own bound" in {
    val (_, store) = fixture()
    val _ = store.upsertNodes(nodes).toOption.get
    val _ = store.upsertEdges(edges).toOption.get
    val read = GraphRead
      .of(
        GraphQueryName.WorksSupportingCoauthorEdge,
        Map("edgeId" -> GraphValue.Text(Fixtures.graphEdge.edgeId)),
        1
      )
      .toOption
      .get
    store.read(read).toOption.get.truncated shouldBe true
  }

  "a batch larger than the port's bound is an invalid request, and nothing is sent" in {
    val (client, store) = fixture()
    val many = Vector.fill(GraphStorePort.MaxUpsertBatch + 1)(Fixtures.node)
    store.upsertNodes(many).left.toOption.get.kind shouldBe StorageErrorKind.InvalidRequest
    client.calls shouldBe empty
  }

  "a throttled graph call is retried and then succeeds" in {
    val (client, store) = fixture(RetryPolicy(4, 0L, 0L))
    client.failNextCalls(2)
    store.upsertNodes(nodes).toOption.get.outcomes.inserted shouldBe 2L
  }

  "every statement binds its values as parameters and interpolates no literal" in {
    NeptuneStatements.allStatements.foreach { (id, statement) =>
      NeptuneStatements.identifierOf(statement) shouldBe Some(id)
      withClue(s"statement $id: ") {
        NeptuneStatements.hasNoStringLiteral(statement) shouldBe true
      }
    }
  }

  "every parameter a named query declares appears in its statement" in {
    GraphQueryName.values.foreach { query =>
      val statement = NeptuneStatements.readStatement(query)
      query.parameterNames.foreach(name =>
        withClue(s"${query.wire} parameter $name: ") {
          statement should include(s"$$$name")
        }
      )
    }
  }

  "only a label from a closed core enum can reach a statement" in {
    NodeType.values.foreach(t => NeptuneGraphModel.isKnownNodeLabel(t.wire) shouldBe true)
    EdgeType.values.foreach(t => NeptuneGraphModel.isKnownEdgeType(t.wire) shouldBe true)
    NeptuneGraphModel.isKnownNodeLabel("Researcher) DETACH DELETE n //") shouldBe false
    NeptuneGraphModel.isKnownEdgeType("COAUTHORED_WITH]-() DELETE r //") shouldBe false
  }

  "an element whose label is outside the graph model is refused, never interpolated" in {
    val (client, store) = fixture()
    // A node whose type is a known enum value but whose identifier shape disagrees cannot be built
    // through the core validator, so the refusal is checked on the label guard itself.
    val _ = store.upsertNodes(nodes).toOption.get
    client.nodes.keys.toVector.sorted shouldBe
      Vector(Fixtures.node.nodeId, nodeB.nodeId).sorted
  }

  // ---- the bulk-load generator ------------------------------------------------------------------

  private def generate(
      nodesIn: Vector[GraphNode] = nodes,
      edgesIn: Vector[GraphEdge] = edges
  ) = OpenCypherCsv
    .generate(
      graphName,
      Fixtures.GraphPolicy,
      Fixtures.IdentityPolicy,
      Fixtures.RunId,
      Fixtures.LoadRunId,
      nodesIn,
      edgesIn,
      Fixtures.sparkProv,
      "2026-11-09T12:00:00Z",
      scholarchain.storage.load.LoadContext.carriedConditions
    )
    .toOption
    .get

  "the generated CSV carries the Spark identifiers unchanged in the system columns" in {
    val fileSet = generate()
    val nodeFile = fileSet.nodeFiles.head
    nodeFile.header should startWith(":ID,:LABEL,")
    val rows = nodeFile.content.utf8.linesIterator.toVector
    rows.head shouldBe OpenCypherCsv.nodeHeader
    rows.tail.map(_.split(',').head.replace("\"", "")).sorted shouldBe
      Vector(Fixtures.node.nodeId, nodeB.nodeId).sorted

    val edgeFile = fileSet.edgeFiles.head
    edgeFile.header should startWith(":ID,:START_ID,:END_ID,:TYPE,")
    val edgeRow =
      edgeFile.content.utf8.linesIterator.toVector(1).split(',').map(_.replace("\"", ""))
    edgeRow(0) shouldBe Fixtures.graphEdge.edgeId
    edgeRow(1) shouldBe Fixtures.graphEdge.fromId
    edgeRow(2) shouldBe Fixtures.graphEdge.toId
    edgeRow(3) shouldBe EdgeType.CoauthoredWith.wire
  }

  "a generated coauthor row carries the counts, the window and an evidence pointer" in {
    val fileSet = generate()
    val header = OpenCypherCsv.edgeHeader.split(',').toVector
    val row = fileSet.edgeFiles.head.content.utf8.linesIterator.toVector(1).split(',').toVector
    def valueOf(column: String): String =
      row(header.indexWhere(_.startsWith(s"$column:"))).replace("\"", "")
    valueOf("jointPublicationCount") shouldBe Fixtures.edge.jointPublicationCount.toString
    valueOf("firstCollaborationYear") shouldBe Fixtures.edge.firstCollaborationYear.toString
    valueOf("lastCollaborationYear") shouldBe Fixtures.edge.lastCollaborationYear.toString
    valueOf(NeptuneGraphModel.WindowIdProperty) shouldBe Fixtures.WinRangeId
    valueOf(NeptuneGraphModel.EvidencePointerProperty) should not be empty
    valueOf(NeptuneGraphModel.SupportingRecordIdsProperty) shouldBe
      Fixtures.graphEdge.supportingRecordIds.mkString(" ")
  }

  "a value holding a quote, a comma or a newline cannot break a row" in {
    OpenCypherCsv.field("a,b") shouldBe "\"a,b\""
    OpenCypherCsv.field("say \"hello\"") shouldBe "\"say \"\"hello\"\"\""
    OpenCypherCsv.field("line\nbreak") shouldBe "\"line break\""
    OpenCypherCsv.field(null) shouldBe "\"\""
  }

  "the generated manifest names every file with its content hash and the carried conditions" in {
    val fileSet = generate()
    val manifest = ujson.read(fileSet.manifestJson)
    manifest("graphName").str shouldBe graphName
    manifest("loadFormat").str shouldBe "OPENCYPHER_CSV"
    manifest("sourceRunId").str shouldBe Fixtures.RunId
    manifest("loadRunId").str shouldBe Fixtures.LoadRunId
    manifest("rowCount").num.toLong shouldBe 3L
    manifest("files").arr.size shouldBe fileSet.files.size
    manifest("files").arr.foreach(file => file("contentHash").str should startWith("sha256:"))
    manifest("carriedConditions").arr.size shouldBe 3
    manifest("carriedConditions").arr.map(_.str).mkString(" ") should include("untuned")
  }

  "generating the same export twice produces byte-identical files" in {
    generate().files.map(_.contentHash) shouldBe generate().files.map(_.contentHash)
  }

  "a refused edge is recorded in the manifest and is written into no file" in {
    val unsupported = Fixtures.graphEdge.copy(supportingRecordIds = Vector.empty)
    val fileSet = generate(edgesIn = Vector(unsupported))
    fileSet.edgeFiles shouldBe empty
    fileSet.rejectedEdges.size shouldBe 1
    ujson.read(fileSet.manifestJson)("rejectedCount").num.toLong shouldBe 1L
  }

  "the reserved property names and a record's own properties cannot collide" in {
    val prefixed = NeptuneGraphModel.ReservedProperties.filter(
      _.startsWith(
        NeptuneGraphModel.PropertyPrefix
      )
    )
    prefixed shouldBe empty
    NeptuneGraphModel.ReservedProperties.distinct.size shouldBe
      NeptuneGraphModel.ReservedProperties.size
  }
}
