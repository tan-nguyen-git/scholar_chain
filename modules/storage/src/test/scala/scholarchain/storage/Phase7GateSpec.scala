package scholarchain.storage

import org.scalatest.freespec.AnyFreeSpec
import org.scalatest.matchers.should.Matchers
import scholarchain.core.Fixtures
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.core.ports.*
import scholarchain.storage.dynamodb.*
import scholarchain.storage.fakes.{
  FakeDynamoDbClient,
  FakeNeptunedataClient,
  FakeS3Client,
  FakeS3VectorsClient,
  ParquetFixtures
}
import scholarchain.storage.load.*
import scholarchain.storage.neptune.{NeptuneGraphModel, NeptuneGraphStore}
import scholarchain.storage.parquet.TableRowSources
import scholarchain.storage.s3.S3ObjectStore
import scholarchain.storage.vectors.{S3VectorsStore, VectorMetadataCodec}

/**
 * One test per Phase 7 gate item, named so the human's gate checklist can be ticked against a test
 * name instead of against prose. Each test is evidence for exactly one line of the gate.
 *
 * The eighth gate item, `sbt check` passing, is not a test: it is the command, and its observed
 * output belongs in the report.
 */
final class Phase7GateSpec extends AnyFreeSpec with Matchers {
  private val graphName = "scholarchain-graph"
  private val curatedBucket = "scholarchain-curated"
  private val summariesBucket = "scholarchain-rag"
  private val vectorBucket = "scholarchain-summaries"
  private val root = java.nio.file.Files.createTempDirectory("sc-gate-spec").toFile
  private val rows = new TableRowSources()

  private def context() = LoadContext(
    Fixtures.LoadRunId,
    Fixtures.RunId,
    Fixtures.IdentityPolicy,
    Fixtures.GraphPolicy,
    "1.0.0",
    Some("git-0123abc"),
    StorageClock.stepping(java.time.Instant.parse("2026-11-09T12:00:00Z"), 1L)
  )

  private def jsonOf[A: upickle.default.ReadWriter](value: A): ujson.Obj =
    ujson.Obj.from(ujson.read(Json.encode(value).toOption.get).obj.toVector)

  private val nodeB = Fixtures.node.copy(nodeId = Fixtures.ResearcherB, label = "Ada Example")

  private def tableRef[A: upickle.default.ReadWriter](
      name: String,
      table: OutputTable,
      windowId: Option[String],
      values: Vector[A]
  ): OutputTableRef = {
    // Run scoped, as every Spark output directory is: a reference naming no run is refused.
    val directory = new java.io.File(root, s"$name/run=${Fixtures.RunId}")
    val _ = ParquetFixtures.writeTable(directory, 0, values.map(jsonOf))
    OutputTableRef(
      table,
      directory.getAbsolutePath,
      TableFormat.Parquet,
      values.size.toLong,
      1,
      Vector.empty,
      windowId
    )
  }

  private lazy val nodesRef =
    tableRef("node", OutputTable.Nodes, None, Vector(Fixtures.node, nodeB))
  private lazy val edgesRef =
    tableRef("edge", OutputTable.Edges, Some(Fixtures.WinRangeId), Vector(Fixtures.graphEdge))
  private lazy val summariesRef = tableRef(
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

  private lazy val vectorsManifest = S3VectorsLoadManifest(
    S3VectorsLoadManifest.family.current,
    vectorBucket,
    1024,
    DistanceMetric.Cosine,
    None,
    Vector("kind"),
    Fixtures.IdentityPolicy,
    Fixtures.GraphPolicy,
    Vector(Fixtures.WinRangeId),
    Vector(summariesRef),
    Fixtures.sparkProv
  )

  "gate 1: long text is not stuffed into vector metadata" in {
    val s3 = new FakeS3Client
    val objectStore = new S3ObjectStore(s3)
    val vectorsClient = new FakeS3VectorsClient
    val vectors = new S3VectorsStore(vectorBucket, vectorsClient, objectStore, curatedBucket)
    val loader = new S3VectorsLoader(objectStore, vectors, rows, summariesBucket, context())
    val prepared = loader.prepare(vectorsManifest).toOption.get
    val record = prepared.records.head
    val metadata = VectorMetadataCodec.encodeJson(record).toOption.get

    // (a) The text is in the object store, byte for byte.
    objectStore
      .get(ObjectRef(record.textPointer.bucket, record.textPointer.objectKey), None)
      .toOption
      .get
      .content
      .utf8 shouldBe Fixtures.semanticSummary.text

    // (b) The metadata holds the pointer and no text.
    ujson.write(metadata) should not include Fixtures.semanticSummary.text
    metadata.value.keys.foreach(VectorMetadataCodec.isWritableKey(_) shouldBe true)
    metadata.value(VectorMetadataCodec.TextHashKey).str shouldBe Fixtures.semanticSummary.textHash

    // (c) A record cannot even hold text: the type has no such field.
    classOf[VectorRecord].getDeclaredFields.map(_.getName) should not contain "text"

    // (d) A filterable value longer than the cap is refused with a reason.
    VectorMetadataCodec
      .encodeJson(
        record.copy(
          metadata = record.metadata.copy(
            attributes = Map("abstract" -> ("x" * (VectorMetadata.MaxValueChars + 1)))
          )
        )
      )
      .isLeft shouldBe true
  }

  "gate 2: Neptune graph identifiers match the Spark output identifiers" in {
    val client = new FakeNeptunedataClient
    val graph = new NeptuneGraphStore(graphName, client, Fixtures.LoadRunId)
    val report = new NeptuneLoader(graph, rows, context()).load(neptuneManifest).toOption.get
    report.rowsRejected shouldBe 0L

    // The identifiers in the graph are exactly the identifiers in the Parquet rows.
    val sparkNodeIds = Vector(Fixtures.node.nodeId, nodeB.nodeId).sorted
    client.nodes.keys.toVector.sorted shouldBe sparkNodeIds
    client.edges.keys.toVector shouldBe Vector(Fixtures.graphEdge.edgeId)

    // And the identifiers are not taken on trust: the core validator recomputes each one from the
    // row's own content, so a row carrying a stale identifier never reaches the graph.
    val stale = ujson.Obj.from(
      jsonOf(Fixtures.graphEdge).value.toVector.map((k, v) =>
        if (k == "edgeId") k -> (ujson.Str("ge:" + "0" * 64): ujson.Value) else k -> v
      )
    )
    val staleDirectory = new java.io.File(root, s"edge-stale/run=${Fixtures.RunId}")
    val _ = ParquetFixtures.writeTable(staleDirectory, 0, Vector(stale))
    val staleRef = edgesRef.copy(uri = staleDirectory.getAbsolutePath, recordCount = 1L)
    val staleClient = new FakeNeptunedataClient
    val staleGraph = new NeptuneGraphStore(graphName, staleClient, Fixtures.LoadRunId)
    val staleReport = new NeptuneLoader(staleGraph, rows, context())
      .load(neptuneManifest.copy(tables = Vector(nodesRef, staleRef)))
      .toOption
      .get
    staleReport.rowsRejected shouldBe 1L
    staleClient.edges shouldBe empty
  }

  "gate 3: COAUTHORED_WITH edges can be traced to supporting work evidence" in {
    val client = new FakeNeptunedataClient
    val graph = new NeptuneGraphStore(graphName, client, Fixtures.LoadRunId)
    val _ = new NeptuneLoader(graph, rows, context()).load(neptuneManifest).toOption.get
    val read = GraphRead
      .of(
        GraphQueryName.WorksSupportingCoauthorEdge,
        Map("edgeId" -> GraphValue.Text(Fixtures.graphEdge.edgeId)),
        100
      )
      .toOption
      .get
    val works = store(graph, read).rows.flatMap(_.text("workId"))
    works.sorted shouldBe Fixtures.graphEdge.supportingRecordIds.sorted
    works should not be empty

    // An edge that could not be traced is refused rather than loaded.
    NeptuneGraphModel
      .rejectionFor(0L, Fixtures.graphEdge.copy(supportingRecordIds = Vector.empty))
      .isDefined shouldBe true
  }

  private def store(graph: GraphStorePort, read: GraphRead): GraphResult =
    graph.read(read).toOption.get

  "gate 4: the DynamoDB keys support the stated access patterns" in {
    val fake = new FakeDynamoDbClient()
    // (a) The five operational tables: each declared design satisfies its contract in core, and
    // each typed lookup is one point read.
    val ledger = new DynamoRunLedgerStore("t-run-ledger", fake)
    val cache = new DynamoEntityLinkCacheStore("t-link-cache", fake)
    val sessions = new DynamoQuerySessionStore("t-session", fake)
    val bundles = new DynamoEvidenceBundleStore("t-bundle", fake)
    val registry = new DynamoArtifactRegistryStore("t-registry", fake)
    Vector(ledger, cache, sessions, bundles, registry).foreach(port =>
      OperationalStorePort.keyDesignMatchesTable(port) shouldBe empty
    )

    val _ = ledger.write(Fixtures.runLedger, WriteCondition.IfAbsent).toOption.get
    ledger
      .stage(Fixtures.runLedger.runId, Fixtures.runLedger.stageId)
      .toOption
      .get
      .isDefined
      .shouldBe(true)
    ledger.stagesOfRun(Fixtures.runLedger.runId, 10).toOption.get.size shouldBe 1

    val _ = cache.write(Fixtures.entityLinkCache, WriteCondition.IfAbsent).toOption.get
    cache
      .lookup(
        Fixtures.entityLinkCache.linkKind,
        Fixtures.entityLinkCache.sourceRecordId,
        Fixtures.entityLinkCache.policyVersion
      )
      .toOption
      .get
      .isDefined shouldBe true

    val _ = sessions
      .write(Fixtures.querySession.copy(revision = 1L), WriteCondition.IfAbsent)
      .toOption
      .get
    sessions.byQueryId(Fixtures.QueryId).toOption.get.isDefined shouldBe true

    val _ = bundles.write(Fixtures.bundle, WriteCondition.IfAbsent).toOption.get
    bundles.byBundleId(Fixtures.bundle.bundleId).toOption.get.isDefined shouldBe true

    val _ = registry.write(Fixtures.artifactRegistry, WriteCondition.IfAbsent).toOption.get
    registry.byPointer(Fixtures.artifactRegistry.pointer).toOption.get.isDefined shouldBe true

    // (b) The analytics serving table: "the row of THIS subject in THIS window" is one point read.
    DynamoDbLoadManifest.Allowed.foreach(table =>
      DynamoServingTable.identityFields.contains(table) shouldBe true
    )
  }

  "gate 5: the loaders are idempotent" in {
    val neptuneClient = new FakeNeptunedataClient
    val graph = new NeptuneGraphStore(graphName, neptuneClient, Fixtures.LoadRunId)
    val loader = new NeptuneLoader(graph, rows, context())
    val first = loader.load(neptuneManifest).toOption.get
    val second = loader.load(neptuneManifest).toOption.get
    first.isNoOp shouldBe false
    second.isNoOp shouldBe true
    second.rowsWritten shouldBe 0L
    second.results.foreach(_.outcomes.unchanged should be > 0L)

    val s3 = new FakeS3Client
    val objectStore = new S3ObjectStore(s3)
    val dynamo = new FakeDynamoDbClient()
    val registry = new DynamoArtifactRegistryStore("t-registry", dynamo)
    val s3Manifest = S3LoadManifest(
      S3LoadManifest.family.current,
      curatedBucket,
      "analytics/v1/",
      Fixtures.IdentityPolicy,
      Fixtures.GraphPolicy,
      Vector(Fixtures.WinRangeId),
      Vector(nodesRef),
      Fixtures.sparkProv
    )
    val curated = new S3CuratedLoader(objectStore, registry, rows, curatedBucket, context())
    curated.load(s3Manifest).toOption.get.isNoOp shouldBe false
    curated.load(s3Manifest).toOption.get.isNoOp shouldBe true
    s3.putCalls.get() shouldBe 1
  }

  "gate 6: the AWS integration tests are bounded and separately enabled" in {
    AwsClients.IntegrationProperty shouldBe "scholarchain-storage.integration"
    AwsClients.integrationEnabled shouldBe false
    AwsIntegrationSpec.MaxObjects should be <= 8
    AwsIntegrationSpec.MaxVectors should be <= 8
    AwsIntegrationSpec.MaxGraphElements should be <= 8
  }

  "gate 7: schema and failure handling are reviewable from the code, not from prose" in {
    // Every stored shape is named in one place, so a reviewer can read the schema without running
    // anything: the operational item attributes, the graph properties, the vector metadata keys and
    // the object metadata keys.
    DynamoItems.Attributes.distinct.size shouldBe DynamoItems.Attributes.size
    NeptuneGraphModel.ReservedProperties.distinct.size shouldBe
      NeptuneGraphModel.ReservedProperties.size
    VectorMetadataCodec.AllowedKeys.nonEmpty shouldBe true
    S3ObjectStore.MetadataKeys.distinct.size shouldBe S3ObjectStore.MetadataKeys.size
    // Every failure kind a caller must distinguish is reachable from the classification.
    StorageErrorKind.values.length shouldBe 6
    StorageErrorKind.values.filter(_.retryable).map(_.wire).toVector.sorted shouldBe
      Vector("LIMIT_EXCEEDED", "TRANSIENT")
  }

  "the storage module reaches no Spark class, as the module boundaries require" in {
    // modules/storage must not depend on sparkAnalytics (CLAUDE.md). If it did, this class would
    // be on the test classpath.
    an[ClassNotFoundException] should be thrownBy Class.forName("scholarchain.spark.AnalyticsRun")
    an[ClassNotFoundException] should be thrownBy Class.forName("org.apache.spark.sql.SparkSession")
  }

  "no load path offers a delete, a truncate or an index drop" in {
    val portMethods = Vector(
      classOf[ObjectStorePort],
      classOf[GraphStorePort],
      classOf[VectorStorePort],
      classOf[OperationalStorePort[?]],
      classOf[TableRowSourcePort]
    ).flatMap(_.getMethods.map(_.getName))
    val forbidden = Vector("delete", "truncate", "drop", "remove", "purge")
    portMethods.foreach(name =>
      forbidden.foreach(word =>
        withClue(s"port method $name: ")(name.toLowerCase should not include word)
      )
    )
    // And neither do the adapters this module adds on top of them.
    val adapterMethods = Vector(
      classOf[S3ObjectStore],
      classOf[NeptuneGraphStore],
      classOf[S3VectorsStore],
      classOf[DynamoServingTable]
    ).flatMap(_.getMethods.map(_.getName))
    adapterMethods.foreach(name =>
      forbidden.foreach(word =>
        withClue(s"adapter method $name: ")(name.toLowerCase should not include word)
      )
    )
  }
}
