package scholarchain.storage

import org.scalatest.freespec.AnyFreeSpec
import org.scalatest.matchers.should.Matchers
import scholarchain.core.Fixtures
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.core.ports.*
import scholarchain.storage.dynamodb.{DynamoArtifactRegistryStore, DynamoItems, DynamoServingTable}
import scholarchain.storage.fakes.{
  FakeDynamoDbClient,
  FakeNeptunedataClient,
  FakeS3Client,
  FakeS3VectorsClient,
  ParquetFixtures
}
import scholarchain.storage.load.*
import scholarchain.storage.neptune.NeptuneGraphStore
import scholarchain.storage.parquet.TableRowSources
import scholarchain.storage.s3.S3ObjectStore
import scholarchain.storage.vectors.S3VectorsStore

/**
 * The loaders, end to end: a real Parquet export written by the test, read through the production
 * row source, loaded into the in-memory SDK fakes, and then loaded AGAIN to prove the second pass
 * changes nothing.
 */
final class LoadersSpec extends AnyFreeSpec with Matchers {
  private val graphName = "scholarchain-graph"
  private val analyticsTable = "scholarchain-analytics"
  private val curatedBucket = "scholarchain-curated"
  private val summariesBucket = "scholarchain-rag"
  private val vectorBucket = "scholarchain-summaries"
  private val graphBucket = "scholarchain-graph"

  private val root = java.nio.file.Files.createTempDirectory("sc-loaders-spec").toFile

  private def context(): LoadContext = LoadContext(
    loadRunId = Fixtures.LoadRunId,
    sourceRunId = Fixtures.RunId,
    identityPolicyVersion = Fixtures.IdentityPolicy,
    graphPolicyVersion = Fixtures.GraphPolicy,
    transformationVersion = "1.0.0",
    codeVersion = Some("git-0123abc"),
    clock = StorageClock.stepping(java.time.Instant.parse("2026-11-09T12:00:00Z"), 1L)
  )

  private def jsonOf[A: upickle.default.ReadWriter](value: A): ujson.Obj =
    ujson.Obj.from(ujson.read(Json.encode(value).toOption.get).obj.toVector)

  private val nodeB: GraphNode =
    Fixtures.node.copy(nodeId = Fixtures.ResearcherB, label = "Ada Example")

  /**
   * Writes one table directory and returns the reference that names it. The directory ends in
   * `run=<source run>`, as every Spark output directory does, because a loader refuses a reference
   * that names no run (human decision 14).
   */
  private def table[A: upickle.default.ReadWriter](
      name: String,
      outputTable: OutputTable,
      windowId: Option[String],
      rows: Vector[A]
  ): OutputTableRef = {
    val directory = new java.io.File(root, s"$name/run=${Fixtures.RunId}")
    val _ = ParquetFixtures.writeTable(directory, 0, rows.map(jsonOf))
    OutputTableRef(
      outputTable,
      directory.getAbsolutePath,
      TableFormat.Parquet,
      rows.size.toLong,
      1,
      Vector.empty,
      windowId
    )
  }

  private lazy val nodesRef =
    table("node", OutputTable.Nodes, None, Vector(Fixtures.node, nodeB))
  private lazy val edgesRef =
    table("edge", OutputTable.Edges, Some(Fixtures.WinRangeId), Vector(Fixtures.graphEdge))
  private lazy val metricsRef = table(
    "researcher-metrics",
    OutputTable.ResearcherMetrics,
    Some(Fixtures.WinRangeId),
    Vector(Fixtures.metrics)
  )
  private lazy val summariesRef = table(
    "semantic-summary",
    OutputTable.SemanticSummaries,
    Some(Fixtures.WinRangeId),
    Vector(Fixtures.semanticSummary)
  )

  private lazy val neptuneManifest = NeptuneLoadManifest(
    NeptuneLoadManifest.family.current,
    graphName,
    NeptuneLoadFormat.OpenCypherCsv,
    Fixtures.IdentityPolicy,
    Fixtures.GraphPolicy,
    Vector(Fixtures.WinRangeId),
    Vector(nodesRef, edgesRef),
    Fixtures.sparkProv
  )

  private lazy val dynamoManifest = DynamoDbLoadManifest(
    DynamoDbLoadManifest.family.current,
    analyticsTable,
    "recordKey",
    Some("windowId"),
    Fixtures.IdentityPolicy,
    Fixtures.GraphPolicy,
    Vector(Fixtures.WinRangeId),
    Vector(metricsRef),
    Fixtures.sparkProv
  )

  private lazy val vectorsManifest = S3VectorsLoadManifest(
    S3VectorsLoadManifest.family.current,
    vectorBucket,
    1024,
    DistanceMetric.Cosine,
    None,
    // What the producer declares since human decision 12: `kind` only.
    Vector("kind"),
    Fixtures.IdentityPolicy,
    Fixtures.GraphPolicy,
    Vector(Fixtures.WinRangeId),
    Vector(summariesRef),
    Fixtures.sparkProv
  )

  private lazy val s3Manifest = S3LoadManifest(
    S3LoadManifest.family.current,
    curatedBucket,
    "analytics/v1/",
    Fixtures.IdentityPolicy,
    Fixtures.GraphPolicy,
    Vector(Fixtures.WinRangeId),
    Vector(nodesRef, metricsRef),
    Fixtures.sparkProv
  )

  private val rows = new TableRowSources()

  // ---- Neptune ----------------------------------------------------------------------------------

  "the Neptune loader loads a run once, and the second load of the same run is a no-op" in {
    val client = new FakeNeptunedataClient
    val graph = new NeptuneGraphStore(graphName, client, Fixtures.LoadRunId)
    val loader = new NeptuneLoader(graph, rows, context())

    val first = loader.load(neptuneManifest).toOption.get
    first.target shouldBe LoadTarget.Neptune
    first.loadRunId shouldBe Fixtures.LoadRunId
    first.sourceRunId shouldBe Fixtures.RunId
    first.resourceNames shouldBe Vector(graphName)
    first.rowsRead shouldBe 3L
    first.rowsWritten shouldBe 3L
    first.rowsRejected shouldBe 0L
    first.isNoOp shouldBe false
    first.provenance.pipelineRunId shouldBe Fixtures.LoadRunId
    first.provenance.transformationId shouldBe LoadContext.NeptuneTransformation

    val second = new NeptuneLoader(graph, rows, context()).load(neptuneManifest).toOption.get
    second.isNoOp shouldBe true
    second.rowsWritten shouldBe 0L
    second.rowsRead shouldBe 3L
    second.results.map(_.outcomes.unchanged).sum shouldBe 3L
    client.nodes.size shouldBe 2
    client.edges.size shouldBe 1
  }

  "the Neptune loader loads the nodes before the edges" in {
    val client = new FakeNeptunedataClient
    val graph = new NeptuneGraphStore(graphName, client, Fixtures.LoadRunId)
    val _ = new NeptuneLoader(graph, rows, context()).load(neptuneManifest).toOption.get
    val merges = client.calls
      .map(_._1)
      .filter(id =>
        id == scholarchain.storage.neptune.NeptuneStatements.NodeMergeId ||
          id == scholarchain.storage.neptune.NeptuneStatements.EdgeMergeId
      )
    merges.head shouldBe scholarchain.storage.neptune.NeptuneStatements.NodeMergeId
    merges.last shouldBe scholarchain.storage.neptune.NeptuneStatements.EdgeMergeId
  }

  "a manifest whose promised row count disagrees with the table stops the load" in {
    val client = new FakeNeptunedataClient
    val graph = new NeptuneGraphStore(graphName, client, Fixtures.LoadRunId)
    val wrong = neptuneManifest.copy(
      tables = Vector(nodesRef.copy(recordCount = 99L), edgesRef)
    )
    val error = new NeptuneLoader(graph, rows, context()).load(wrong).left.toOption.get
    error.kind shouldBe StorageErrorKind.InvalidRequest
    error.detail should include("the manifest promises 99 rows")
  }

  "a manifest for another graph is refused" in {
    val client = new FakeNeptunedataClient
    val graph = new NeptuneGraphStore(graphName, client, Fixtures.LoadRunId)
    new NeptuneLoader(graph, rows, context())
      .load(neptuneManifest.copy(graphName = "other-graph"))
      .isLeft shouldBe true
  }

  "the bulk-load generator stores its files and its manifest, idempotently" in {
    val s3 = new FakeS3Client
    val objectStore = new S3ObjectStore(s3)
    val writer = new NeptuneBulkLoadWriter(objectStore, rows, graphBucket, context())
    val first = writer.generateAndStore(neptuneManifest).toOption.get
    first.fileSet.rowCount shouldBe 3L
    first.writes.map(_.outcome).distinct shouldBe Vector(IdempotencyOutcome.Inserted)
    first.report.target shouldBe LoadTarget.S3
    first.report.rowsRead shouldBe 3L
    s3.count(graphBucket, "graph/v1/opencypher/") should be >= 3

    val second = writer.generateAndStore(neptuneManifest).toOption.get
    second.writes.map(_.outcome).distinct shouldBe Vector(IdempotencyOutcome.Unchanged)
    val manifestObject = objectStore.get(second.manifestRef, None).toOption.get
    ujson.read(manifestObject.content.utf8)("loadFormat").str shouldBe "OPENCYPHER_CSV"
  }

  // ---- DynamoDB ---------------------------------------------------------------------------------

  "the DynamoDB loader writes one serving item per analytic row, idempotently" in {
    val client = new FakeDynamoDbClient("recordKey", Some("windowId"))
    val serving = new DynamoServingTable(analyticsTable, "recordKey", Some("windowId"), client)
    val first =
      new DynamoDbAnalyticsLoader(serving, rows, context()).load(dynamoManifest).toOption.get
    first.target shouldBe LoadTarget.DynamoDb
    first.rowsRead shouldBe 1L
    first.rowsWritten shouldBe 1L
    client.size(analyticsTable) shouldBe 1

    val second = new DynamoDbAnalyticsLoader(serving, rows, context())
      .load(dynamoManifest)
      .toOption
      .get
    second.isNoOp shouldBe true
    second.rowsWritten shouldBe 0L
    client.size(analyticsTable) shouldBe 1

    val item = client.items(analyticsTable).head
    item("recordKey").s shouldBe
      s"${OutputTable.ResearcherMetrics.wire}#${Fixtures.metrics.researcherId}"
    item("windowId").s shouldBe Fixtures.WinRangeId
    item(DynamoServingTable.TableAttribute).s shouldBe OutputTable.ResearcherMetrics.wire
    item(DynamoItems.ProvenanceDepthAttribute).s shouldBe ProvenanceDepth.Record.wire
  }

  "a serving item is readable by the access pattern its key promises" in {
    val client = new FakeDynamoDbClient("recordKey", Some("windowId"))
    val serving = new DynamoServingTable(analyticsTable, "recordKey", Some("windowId"), client)
    val _ = new DynamoDbAnalyticsLoader(serving, rows, context()).load(dynamoManifest).toOption.get
    val key = s"${OutputTable.ResearcherMetrics.wire}#${Fixtures.metrics.researcherId}"
    val stored = serving.get(key, Some(Fixtures.WinRangeId)).toOption.get.get
    Json.decode[ResearcherMetrics](ujson.write(stored)) shouldBe Right(Fixtures.metrics)
    serving.get(key, Some("yearly-1999")) shouldBe Right(None)
  }

  "a manifest whose partition key is not the one this adapter writes is refused" in {
    val client = new FakeDynamoDbClient("recordKey", Some("windowId"))
    val serving = new DynamoServingTable(analyticsTable, "recordKey", Some("windowId"), client)
    new DynamoDbAnalyticsLoader(serving, rows, context())
      .load(dynamoManifest.copy(partitionKey = "somethingElse"))
      .isLeft shouldBe true
  }

  "every analytic table a DynamoDB load may carry has a declared identity" in {
    DynamoDbLoadManifest.Allowed.foreach(table =>
      withClue(s"${table.wire}: ")(
        DynamoServingTable.identityFields.contains(table) shouldBe true
      )
    )
  }

  // ---- the semantic tier ------------------------------------------------------------------------

  "the vector loader writes the text to the object store and keeps only a pointer beside it" in {
    val s3 = new FakeS3Client
    val objectStore = new S3ObjectStore(s3)
    val vectorsClient = new FakeS3VectorsClient
    val vectors =
      new S3VectorsStore(vectorBucket, vectorsClient, objectStore, graphBucket)
    val loader = new S3VectorsLoader(objectStore, vectors, rows, summariesBucket, context())

    val prepared = loader.prepare(vectorsManifest).toOption.get
    prepared.records.size shouldBe 1
    prepared.report.target shouldBe LoadTarget.S3
    prepared.report.rowsWritten shouldBe 1L
    s3.count(summariesBucket, "semantic-context/v1/") shouldBe 1

    val record = prepared.records.head
    record.vectorKey shouldBe Fixtures.semanticSummary.summaryId
    record.embedding shouldBe None
    record.textPointer.contentHash shouldBe Fixtures.semanticSummary.textHash
    val text = objectStore
      .get(
        ObjectRef(record.textPointer.bucket, record.textPointer.objectKey),
        None
      )
      .toOption
      .get
    text.content.utf8 shouldBe Fixtures.semanticSummary.text

    // Preparing the same export again rewrites nothing: the text key is content addressed.
    val again = loader.prepare(vectorsManifest).toOption.get
    again.report.isNoOp shouldBe true
  }

  "indexing a prepared record without an embedding reports the refusal, writes nothing" in {
    val s3 = new FakeS3Client
    val objectStore = new S3ObjectStore(s3)
    val vectorsClient = new FakeS3VectorsClient
    val vectors = new S3VectorsStore(vectorBucket, vectorsClient, objectStore, graphBucket)
    val loader = new S3VectorsLoader(objectStore, vectors, rows, summariesBucket, context())
    val prepared = loader.prepare(vectorsManifest).toOption.get
    val report = loader
      .index(VectorIndexName.ResearcherProfileV1, prepared.records, Fixtures.sparkProv)
      .toOption
      .get
    report.target shouldBe LoadTarget.S3Vectors
    report.rowsWritten shouldBe 0L
    report.rowsRejected shouldBe 1L
    report.rejections.head.detail should include("stage S08")
    vectorsClient.vectorCount(vectorBucket, VectorIndexName.ResearcherProfileV1.wire) shouldBe 0
  }

  "indexing the same embedded records twice is a no-op the second time" in {
    val s3 = new FakeS3Client
    val objectStore = new S3ObjectStore(s3)
    val vectorsClient = new FakeS3VectorsClient
    val vectors = new S3VectorsStore(vectorBucket, vectorsClient, objectStore, graphBucket)
    val loader = new S3VectorsLoader(objectStore, vectors, rows, summariesBucket, context())
    val prepared = loader.prepare(vectorsManifest).toOption.get
    // Stage S08 supplies the embeddings; the test stands in for it with a fixed vector.
    val embedded = prepared.records.map(record =>
      record.copy(embedding = Some(Vector(0.1, 0.2, 0.3)), embeddingModelId = Some("embed-test-v1"))
    )
    val index = VectorIndexName.ResearcherProfileV1
    val _ = vectors
      .createIndex(
        S3VectorsLoader
          .specOf(
            index,
            vectorBucket,
            3,
            DistanceMetric.Cosine,
            Some("embed-test-v1"),
            Fixtures.sparkProv
          )
          .toOption
          .get
      )
      .toOption
      .get
    val first = loader.index(index, embedded, Fixtures.sparkProv).toOption.get
    withClue(first.rejections.map(_.detail).mkString(" | "))(first.rowsWritten shouldBe 1L)
    first.rejections shouldBe empty
    val second = loader.index(index, embedded, Fixtures.sparkProv).toOption.get
    second.isNoOp shouldBe true
    vectorsClient.vectorCount(vectorBucket, index.wire) shouldBe 1
  }

  // The next two tests are regressions for defects the step (e) export exposed: every
  // COLLABORATION_PATH summary and every WORK summary of a real export was refused, because this
  // mapping read the wrong fact names. They run in a fresh clone, where the export is absent.

  "a path summary takes its length from the hop count the summary actually carries" in {
    // `hopCount` is the name the summary uses; `pathLength` is accepted as an alias.
    val facts = Map("researcherA" -> Fixtures.ResearcherA, "researcherB" -> Fixtures.ResearcherB)
    val withHopCount = facts + ("hopCount" -> "2")
    val withPathLength = facts + ("pathLength" -> "2")
    val neither = facts
    S3VectorsLoader.pathLengthOf(withHopCount) shouldBe Some(2)
    S3VectorsLoader.pathLengthOf(withPathLength) shouldBe Some(2)
    S3VectorsLoader.pathLengthOf(neither) shouldBe None
    // The hop count wins when both are present, because it is the summary's own name for it.
    S3VectorsLoader.pathLengthOf(facts + ("hopCount" -> "3") + ("pathLength" -> "9")) shouldBe
      Some(3)
  }

  "a paper summary takes its window from its publication year, in both fields" in {
    // SummaryKind.Work is not windowed, so a paper summary never carries a TimeWindow, while
    // VectorMetadata requires a window for every paper-abstract record.
    val paper = Fixtures.semanticSummary.copy(
      kind = SummaryKind.Work,
      subjectId = Fixtures.Work1,
      window = None,
      facts = Map("year" -> "2024", "venueId" -> Fixtures.venue.venueId)
    )
    val record = S3VectorsLoader
      .recordOf(paper, summariesBucket, Fixtures.sparkProv)
      .fold(detail => fail(s"the paper summary was refused: $detail"), identity)
    record.indexName shouldBe VectorIndexName.PaperAbstractV1
    record.metadata.windowStartYear shouldBe Some(2024)
    record.metadata.windowEndYear shouldBe Some(2024)
    record.metadata.workId shouldBe Some(Fixtures.Work1)
    record.metadata.venueId shouldBe Some(Fixtures.venue.venueId)
    // A paper summary with no year at all still cannot produce a window, and is refused.
    S3VectorsLoader
      .recordOf(
        paper.copy(facts = Map("venueId" -> Fixtures.venue.venueId)),
        summariesBucket,
        Fixtures.sparkProv
      )
      .isLeft shouldBe true
  }

  "a summary of a kind that needs a window it does not carry is refused with its reason" in {
    val windowless = Fixtures.semanticSummary.copy(window = None)
    S3VectorsLoader
      .recordOf(windowless, summariesBucket, Fixtures.sparkProv)
      .isLeft shouldBe true
  }

  "each summary kind maps to its required index" in {
    SummaryKind.values.foreach { kind =>
      val index = S3VectorsLoader.indexOf(kind)
      index.documentType shouldBe S3VectorsLoader.documentTypeOf(kind)
    }
    SummaryKind.values.map(S3VectorsLoader.indexOf).distinct.length shouldBe
      VectorIndexName.values.length
  }

  // ---- the curated copy -------------------------------------------------------------------------

  "the S3 loader copies rows as JSONL, registers every object, and is idempotent" in {
    val s3 = new FakeS3Client
    val objectStore = new S3ObjectStore(s3)
    val dynamo = new FakeDynamoDbClient()
    val registry = new DynamoArtifactRegistryStore("scholarchain-artifact-registry", dynamo)
    val loader = new S3CuratedLoader(objectStore, registry, rows, curatedBucket, context())

    val first = loader.load(s3Manifest).toOption.get
    first.target shouldBe LoadTarget.S3
    first.rowsRead shouldBe 3L
    first.rowsWritten shouldBe 3L
    s3.count(curatedBucket, "curated/v1/") shouldBe 2
    dynamo.size("scholarchain-artifact-registry") shouldBe 2

    val second = loader.load(s3Manifest).toOption.get
    second.isNoOp shouldBe true
    second.rowsWritten shouldBe 0L
    s3.count(curatedBucket, "curated/v1/") shouldBe 2
    dynamo.size("scholarchain-artifact-registry") shouldBe 2

    val listing = objectStore.list(curatedBucket, "curated/v1/", 10, None).toOption.get
    val copied = objectStore.get(listing.objects.head.ref, None).toOption.get
    copied.content.utf8.linesIterator.toVector.foreach(line =>
      ujson.read(line).obj.contains("schemaVersion") shouldBe true
    )
    val registered = registry.byPointer(listing.objects.head.pointer).toOption.get.get
    registered.artifactKind shouldBe ArtifactKind.OutputTable
    registered.producedByRunId shouldBe Fixtures.RunId
  }

  "a load report counts every row exactly once" in {
    val client = new FakeNeptunedataClient
    val graph = new NeptuneGraphStore(graphName, client, Fixtures.LoadRunId)
    val report = new NeptuneLoader(graph, rows, context()).load(neptuneManifest).toOption.get
    report.results.foreach { result =>
      result.outcomes.total shouldBe (result.rowsRead - result.rowsRejected)
      result.rowsWritten shouldBe result.outcomes.inserted
    }
    report.rejections.size.toLong should be <= report.rowsRejected
    Json.encode(report).isRight shouldBe true
  }

  "a load report carries the loader's own run and the Spark run it read" in {
    val client = new FakeNeptunedataClient
    val graph = new NeptuneGraphStore(graphName, client, Fixtures.LoadRunId)
    val report = new NeptuneLoader(graph, rows, context()).load(neptuneManifest).toOption.get
    report.provenance.sources shouldBe Fixtures.sparkProv.sources
    report.identityPolicyVersion shouldBe Fixtures.IdentityPolicy
    report.graphPolicyVersion shouldBe Fixtures.GraphPolicy
    report.startedAt shouldBe "2026-11-09T12:00:00Z"
    java.time.Instant.parse(report.finishedAt) should not be
      java.time.Instant.parse("2026-11-09T11:00:00Z")
  }

  "the carried conditions travel with every load" in {
    LoadContext.carriedConditions.size shouldBe 3
    LoadContext.carriedConditions.mkString(" ") should include("untuned")
    LoadContext.carriedConditions.mkString(" ") should include("j09-export")
    LoadContext.carriedConditions.mkString(" ") should include("entity-resolution run identifier")
  }

  "the tables of a manifest are ordered nodes first, then edges, then the rest" in {
    LoadSupport
      .ordered(Vector(metricsRef, edgesRef, nodesRef))
      .map(_.table) shouldBe Vector(
      OutputTable.Nodes,
      OutputTable.Edges,
      OutputTable.ResearcherMetrics
    )
  }
}
