package scholarchain.storage

import org.scalatest.freespec.AnyFreeSpec
import org.scalatest.matchers.should.Matchers
import scholarchain.core.Fixtures
import scholarchain.core.ids.IdKind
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
import scholarchain.storage.s3.{S3Layout, S3ObjectStore}
import scholarchain.storage.vectors.{S3VectorsStore, VectorMetadataCodec}

/**
 * Feature tests of the Phase 7 code-review repair
 * (`docs/agent-runs/phase-07/reports/06-code-review.md` and human decisions 12 to 14). One section
 * per finding; each test drives the production loader over real Parquet tables written by the test,
 * into the in-memory SDK fakes. No AWS is contacted.
 */
final class LoaderReviewRepairSpec extends AnyFreeSpec with Matchers {
  private val graphName = "scholarchain-graph"
  private val analyticsTable = "scholarchain-analytics"
  private val curatedBucket = "scholarchain-curated"
  private val summariesBucket = "scholarchain-rag"
  private val vectorBucket = "scholarchain-summaries"
  private val graphBucket = "scholarchain-graph"
  private val registryTable = "scholarchain-artifact-registry"
  private val otherRun = "run-7c0f1e2d-0101-4000-8000-000000000101"

  private val root = java.nio.file.Files.createTempDirectory("sc-review-repair-spec").toFile
  private val rows = new TableRowSources()

  private def context(): LoadContext = LoadContext(
    loadRunId = Fixtures.LoadRunId,
    sourceRunId = Fixtures.RunId,
    identityPolicyVersion = Fixtures.IdentityPolicy,
    graphPolicyVersion = Fixtures.GraphPolicy,
    transformationVersion = "1.0.0",
    codeVersion = Some("git-0123abc"),
    clock = StorageClock.stepping(java.time.Instant.parse("2026-11-10T12:00:00Z"), 1L)
  )

  private def jsonOf[A: upickle.default.ReadWriter](value: A): ujson.Obj =
    ujson.Obj.from(ujson.read(Json.encode(value).toOption.get).obj.toVector)

  /** Writes one Parquet table under `<name>/run=<run>` and returns the reference naming it. */
  private def table(
      name: String,
      outputTable: OutputTable,
      windowId: Option[String],
      rowObjects: Vector[ujson.Obj],
      run: String = Fixtures.RunId
  ): OutputTableRef = {
    val directory = new java.io.File(root, s"$name/run=$run")
    val _ = ParquetFixtures.writeTable(directory, 0, rowObjects)
    OutputTableRef(
      outputTable,
      directory.getAbsolutePath,
      TableFormat.Parquet,
      rowObjects.size.toLong,
      1,
      Vector.empty,
      windowId
    )
  }

  private val nodeB: GraphNode =
    Fixtures.node.copy(nodeId = Fixtures.ResearcherB, label = "Ada Example")

  /** A node row that keeps its shape but whose identifier is not its own, so it cannot decode. */
  private def malformedNodeRow(i: Int): ujson.Obj = {
    val row = jsonOf(Fixtures.node)
    row("label") = s"Malformed $i"
    row("nodeId") = s"not-a-node-id-$i"
    row
  }

  /** A coauthor edge row whose identifier is well formed but not its own. */
  private def tamperedEdgeRow: ujson.Obj = {
    val row = jsonOf(Fixtures.edge)
    val id = Fixtures.edge.edgeId
    row("edgeId") = id.dropRight(1) + (if (id.last == 'a') 'b' else 'a')
    row
  }

  private def neptuneManifest(refs: Vector[OutputTableRef]) = NeptuneLoadManifest(
    NeptuneLoadManifest.family.current,
    graphName,
    NeptuneLoadFormat.OpenCypherCsv,
    Fixtures.IdentityPolicy,
    Fixtures.GraphPolicy,
    Vector(Fixtures.WinRangeId),
    refs,
    Fixtures.sparkProv
  )

  private def dynamoManifest(refs: Vector[OutputTableRef]) = DynamoDbLoadManifest(
    DynamoDbLoadManifest.family.current,
    analyticsTable,
    "recordKey",
    Some("windowId"),
    Fixtures.IdentityPolicy,
    Fixtures.GraphPolicy,
    Vector(Fixtures.WinRangeId),
    refs,
    Fixtures.sparkProv
  )

  private def vectorsManifest(refs: Vector[OutputTableRef], declared: Vector[String]) =
    S3VectorsLoadManifest(
      S3VectorsLoadManifest.family.current,
      vectorBucket,
      1024,
      DistanceMetric.Cosine,
      None,
      declared,
      Fixtures.IdentityPolicy,
      Fixtures.GraphPolicy,
      Vector(Fixtures.WinRangeId),
      refs,
      Fixtures.sparkProv
    )

  private def s3Manifest(refs: Vector[OutputTableRef]) = S3LoadManifest(
    S3LoadManifest.family.current,
    curatedBucket,
    "analytics/v1/",
    Fixtures.IdentityPolicy,
    Fixtures.GraphPolicy,
    Vector(Fixtures.WinRangeId),
    refs,
    Fixtures.sparkProv
  )

  private lazy val nodesRef =
    table("nodes", OutputTable.Nodes, None, Vector(jsonOf(Fixtures.node), jsonOf(nodeB)))
  private lazy val edgesRef =
    table("edges", OutputTable.Edges, Some(Fixtures.WinRangeId), Vector(jsonOf(Fixtures.graphEdge)))
  private lazy val metricsRef = table(
    "metrics",
    OutputTable.ResearcherMetrics,
    Some(Fixtures.WinRangeId),
    Vector(jsonOf(Fixtures.metrics))
  )

  // ---- H1 / decision 12: declared filterable names must be filterable on the routed index --------

  /**
   * A researcher profile of researcher B in the yearly 2024 window, distinct from the fixture's.
   */
  private lazy val profileB: SemanticSummary = Fixtures.ok(
    SemanticSummary.create(
      SummaryKind.ResearcherProfile,
      Fixtures.ResearcherB,
      Some(Fixtures.winYear),
      Fixtures.IdentityPolicy,
      Fixtures.GraphPolicy,
      "In 2024 the researcher published 1 work with 1 distinct coauthor.",
      Map("publicationCount" -> "1", "distinctCoauthorCount" -> "1"),
      Vector(Fixtures.Work1),
      "summary-v1",
      Fixtures.sparkProv
    )
  )

  /** A paper summary as the producer renders one, with the given facts. */
  private def paperSummary(facts: Map[String, String]): SemanticSummary = Fixtures.ok(
    SemanticSummary.create(
      SummaryKind.Work,
      Fixtures.Work1,
      None,
      Fixtures.IdentityPolicy,
      Fixtures.GraphPolicy,
      "Work dblp:conf/example/CarberryE24: \"T\", year 2024, 3 author mentions.",
      facts,
      Vector(Fixtures.Work1),
      "summary-v1",
      Fixtures.sparkProv
    )
  )

  private lazy val paper: SemanticSummary =
    paperSummary(Map("year" -> "2024", "venueId" -> Fixtures.venue.venueId))

  "H1: a declared policy-version name is refused, because no routed index can filter on it" in {
    val refused = VectorMetadataCodec
      .checkDeclaredFilterable(
        vectorBucket,
        Vector("kind", "identityPolicyVersion", "graphPolicyVersion"),
        S3VectorsLoader.routedIndexes
      )
      .left
      .toOption
      .get
    refused.kind shouldBe StorageErrorKind.InvalidRequest
    refused.detail should include("identityPolicyVersion")
    refused.detail should include("graphPolicyVersion")
    refused.detail should include(VectorIndexName.ResearcherProfileV1.wire)
    // The policy versions translate (they are field names in both vocabularies); translation alone
    // is not enough to be honoured.
    VectorMetadataCodec.honouredFilterFields("identityPolicyVersion") shouldBe
      Some(Vector(VectorFilterField.IdentityPolicyVersion))
    VectorIndexName.values.foreach(index =>
      VectorMetadataCodec.isHonouredBy(index, "identityPolicyVersion") shouldBe false
    )
    // A name that translates to nothing is refused too.
    VectorMetadataCodec
      .checkDeclaredFilterable(vectorBucket, Vector("nonsense"), S3VectorsLoader.routedIndexes)
      .isLeft shouldBe true
    // A field honoured by one index only is refused against all the routed indexes.
    VectorMetadataCodec
      .checkDeclaredFilterable(vectorBucket, Vector("venueId"), S3VectorsLoader.routedIndexes)
      .left
      .toOption
      .get
      .detail should include(VectorIndexName.ResearcherProfileV1.wire)
    // No routed index means nothing could be checked, which is refused rather than passed.
    VectorMetadataCodec
      .checkDeclaredFilterable(vectorBucket, Vector("kind"), Vector.empty)
      .isLeft shouldBe true
  }

  "H1: the producer's declared name 'kind' translates, and its translation is returned" in {
    S3VectorsLoader.routedIndexes.size shouldBe VectorIndexName.values.length
    VectorMetadataCodec.checkDeclaredFilterable(
      vectorBucket,
      Vector("kind"),
      S3VectorsLoader.routedIndexes
    ) shouldBe Right(Vector(VectorFilterField.DocumentType))
    VectorMetadataCodec.checkDeclaredFilterable(
      vectorBucket,
      Vector("kind", "windowId", "subjectId", "runId"),
      S3VectorsLoader.routedIndexes
    ) shouldBe Right(
      Vector(
        VectorFilterField.DocumentType,
        VectorFilterField.WindowStartYear,
        VectorFilterField.WindowEndYear,
        VectorFilterField.SubjectId,
        VectorFilterField.RunId
      )
    )
  }

  "H1: a manifest declaring the old three names is refused before any text is written" in {
    val ref = table(
      "h1-old-names",
      OutputTable.SemanticSummaries,
      Some(Fixtures.WinRangeId),
      Vector(jsonOf(Fixtures.semanticSummary))
    )
    val s3 = new FakeS3Client
    val objectStore = new S3ObjectStore(s3)
    val vectors =
      new S3VectorsStore(vectorBucket, new FakeS3VectorsClient, objectStore, graphBucket)
    val error = new S3VectorsLoader(objectStore, vectors, rows, summariesBucket, context())
      .prepare(
        vectorsManifest(Vector(ref), Vector("kind", "identityPolicyVersion", "graphPolicyVersion"))
      )
      .left
      .toOption
      .get
    error.detail should include("identityPolicyVersion")
    s3.putCalls.get() shouldBe 0
  }

  "H1: a filter on each declared name, through a real VectorQuery, selects exactly the records " +
    "it should" in {
      val declared = Vector("kind", "windowId", "subjectId", "runId")
      val ref = table(
        "h1-query",
        OutputTable.SemanticSummaries,
        Some(Fixtures.WinRangeId),
        Vector(jsonOf(Fixtures.semanticSummary), jsonOf(profileB), jsonOf(paper))
      )
      val s3 = new FakeS3Client
      val objectStore = new S3ObjectStore(s3)
      val vectorsClient = new FakeS3VectorsClient
      val vectors = new S3VectorsStore(vectorBucket, vectorsClient, objectStore, graphBucket)
      val loader = new S3VectorsLoader(objectStore, vectors, rows, summariesBucket, context())
      val prepared = loader
        .prepare(vectorsManifest(Vector(ref), declared))
        .fold(error => fail(error.render), identity)
      prepared.report.rowsRejected shouldBe 0L
      prepared.records.size shouldBe 3
      // The translated list is used, not discarded: it is what the filters below are built from.
      prepared.filterFields shouldBe Vector(
        VectorFilterField.DocumentType,
        VectorFilterField.WindowStartYear,
        VectorFilterField.WindowEndYear,
        VectorFilterField.SubjectId,
        VectorFilterField.RunId
      )

      // Stage S08 supplies embeddings; the test stands in for it with fixed vectors.
      val embedded = prepared.records.zipWithIndex.map((record, i) =>
        record.copy(
          embedding = Some(Vector(0.1 + i, 0.2, 0.3)),
          embeddingModelId = Some("embed-test-v1")
        )
      )
      embedded.groupBy(_.indexName).foreach { (index, group) =>
        val spec = S3VectorsLoader
          .specOf(
            index,
            vectorBucket,
            3,
            DistanceMetric.Cosine,
            Some("embed-test-v1"),
            Fixtures.sparkProv
          )
          .fold(detail => fail(detail), identity)
        val _ = vectors.createIndex(spec).fold(error => fail(error.render), identity)
        val written = vectors.upsert(index, group).fold(error => fail(error.render), identity)
        written.rejected shouldBe empty
      }

      def filterOn(field: VectorFilterField, value: String): VectorFilter =
        if (field.rangeCapable)
          VectorFilter(
            Vector.empty,
            Vector(VectorFilterRange(field, Some(value.toLong), Some(value.toLong)))
          )
        else VectorFilter(Vector(VectorFilterTerm(field, Vector(value))), Vector.empty)

      def query(index: VectorIndexName, filter: VectorFilter): Vector[String] =
        vectors
          .query(VectorQuery(index, Vector(0.1, 0.2, 0.3), 10, filter, includeMetadata = true))
          .fold(error => fail(error.render), identity)
          .map(_.vectorKey)
          .sorted

      var queries = 0
      for {
        field <- prepared.filterFields
        target <- embedded
      } {
        val value = target.metadata
          .filterValue(field)
          .getOrElse(fail(s"${target.vectorKey} has no ${field.wire} to filter on"))
        val expected = embedded
          .filter(r =>
            r.indexName == target.indexName && r.metadata.filterValue(field).contains(value)
          )
          .map(_.vectorKey)
          .sorted
        withClue(s"${field.wire} = $value on ${target.indexName.wire}: ") {
          val selected = query(target.indexName, filterOn(field, value))
          selected shouldBe expected
          selected should contain(target.vectorKey)
        }
        queries += 1
      }
      queries shouldBe prepared.filterFields.size * embedded.size

      // The filters SELECT: each one below excludes a record a filter-free query would return.
      val profiles = VectorIndexName.ResearcherProfileV1
      query(profiles, VectorFilter.empty).size shouldBe 2
      query(profiles, filterOn(VectorFilterField.SubjectId, Fixtures.ResearcherB)) shouldBe
        Vector(profileB.summaryId)
      query(profiles, filterOn(VectorFilterField.WindowEndYear, "2025")) shouldBe
        Vector(Fixtures.semanticSummary.summaryId)
      query(profiles, filterOn(VectorFilterField.DocumentType, "paper-abstract")) shouldBe empty
      query(profiles, filterOn(VectorFilterField.RunId, otherRun)) shouldBe empty
    }

  // ---- M1: the true rejected count, not the capped sample ----------------------------------------

  private val malformedCount = 55

  private lazy val nodesWithMalformedRef = table(
    "m1-nodes",
    OutputTable.Nodes,
    None,
    Vector(jsonOf(Fixtures.node), jsonOf(nodeB)) ++ (1 to malformedCount).map(malformedNodeRow)
  )

  "M1: the Neptune loader counts every one of more than 50 malformed rows" in {
    malformedCount should be > LoadReport.MaxRejectionSamples
    val client = new FakeNeptunedataClient
    val graph = new NeptuneGraphStore(graphName, client, Fixtures.LoadRunId)
    val report = new NeptuneLoader(graph, rows, context())
      .load(neptuneManifest(Vector(nodesWithMalformedRef, edgesRef)))
      .fold(error => fail(error.render), identity)
    val nodes = report.results.find(_.table == OutputTable.Nodes).get
    nodes.rowsRead shouldBe (2L + malformedCount)
    nodes.rowsRejected shouldBe malformedCount.toLong
    nodes.rowsWritten shouldBe 2L
    report.rowsRejected shouldBe malformedCount.toLong
    report.rejections.size shouldBe LoadReport.MaxRejectionSamples
    client.nodes.size shouldBe 2
    client.edges.size shouldBe 1
  }

  "M1: the bulk-load generator counts every one of more than 50 malformed rows" in {
    val s3 = new FakeS3Client
    val writer = new NeptuneBulkLoadWriter(new S3ObjectStore(s3), rows, graphBucket, context())
    val generated = writer
      .generateAndStore(neptuneManifest(Vector(nodesWithMalformedRef, edgesRef)))
      .fold(error => fail(error.render), identity)
    val nodes = generated.report.results.find(_.table == OutputTable.Nodes).get
    nodes.rowsRead shouldBe (2L + malformedCount)
    nodes.rowsRejected shouldBe malformedCount.toLong
    nodes.rowsWritten shouldBe 2L
    generated.report.rejections.size shouldBe LoadReport.MaxRejectionSamples
    generated.fileSet.nodeFiles.map(_.rowCount).sum shouldBe 2L
  }

  "L1: the bulk-load generator refuses a table whose row count differs from the manifest, and writes nothing" in {
    val s3 = new FakeS3Client
    val short = nodesRef.copy(recordCount = nodesRef.recordCount + 1L)
    val error = new NeptuneBulkLoadWriter(new S3ObjectStore(s3), rows, graphBucket, context())
      .generateAndStore(neptuneManifest(Vector(short, edgesRef)))
      .left
      .toOption
      .getOrElse(fail("a count mismatch was generated"))
    error.kind shouldBe StorageErrorKind.InvalidRequest
    error.detail should include("the manifest promises")
    s3.putCalls.get() shouldBe 0
  }

  "L2: the bulk manifest's rejectedCount includes every decode refusal, not only the sample" in {
    val s3 = new FakeS3Client
    val generated = new NeptuneBulkLoadWriter(new S3ObjectStore(s3), rows, graphBucket, context())
      .generateAndStore(neptuneManifest(Vector(nodesWithMalformedRef, edgesRef)))
      .fold(error => fail(error.render), identity)
    val manifest = ujson.read(generated.fileSet.manifestJson)
    manifest("rejectedCount").num.toLong shouldBe malformedCount.toLong
    manifest("rejectedCount").num.toLong shouldBe generated.report.rowsRejected
    manifest("rejections").arr.size shouldBe LoadReport.MaxRejectionSamples
  }

  "M1: the vector preparation counts every one of more than 50 malformed rows" in {
    val good = jsonOf(Fixtures.semanticSummary)
    val malformed = (1 to malformedCount).toVector.map { i =>
      val row = jsonOf(Fixtures.semanticSummary)
      row("summaryId") = s"not-a-summary-id-$i"
      row
    }
    val ref = table(
      "m1-summaries",
      OutputTable.SemanticSummaries,
      Some(Fixtures.WinRangeId),
      good +: malformed
    )
    val objectStore = new S3ObjectStore(new FakeS3Client)
    val vectors =
      new S3VectorsStore(vectorBucket, new FakeS3VectorsClient, objectStore, graphBucket)
    val prepared = new S3VectorsLoader(objectStore, vectors, rows, summariesBucket, context())
      .prepare(vectorsManifest(Vector(ref), Vector("kind")))
      .fold(error => fail(error.render), identity)
    prepared.report.rowsRead shouldBe (1L + malformedCount)
    prepared.report.rowsRejected shouldBe malformedCount.toLong
    prepared.report.rowsWritten shouldBe 1L
    prepared.report.rejections.size shouldBe LoadReport.MaxRejectionSamples
    prepared.records.size shouldBe 1
  }

  "M1: a rejection sample larger than the count it claims is a counting error" in {
    val accumulator = new LoadAccumulator(LoadTarget.Neptune, context())
    val rejection = LoadRejection(0L, None, LoadRejectionReason.DecodeFailure, "x")
    accumulator
      .addCounted(
        OutputTable.Nodes,
        None,
        graphName,
        2L,
        IdempotencyCounts(1L, 0L, 0L),
        1L,
        Vector(rejection, rejection)
      )
      .isLeft shouldBe true
  }

  // ---- M2 and L5: run scope on Neptune, and the manifest's own run --------------------------------

  private lazy val staleNodesRef = table(
    "m2-stale-nodes",
    OutputTable.Nodes,
    None,
    Vector(jsonOf(Fixtures.node), jsonOf(nodeB)),
    run = otherRun
  )

  "M2: the Neptune loader refuses a table reference of another run, and writes nothing" in {
    val client = new FakeNeptunedataClient
    val graph = new NeptuneGraphStore(graphName, client, Fixtures.LoadRunId)
    val error = new NeptuneLoader(graph, rows, context())
      .load(neptuneManifest(Vector(staleNodesRef, edgesRef)))
      .left
      .toOption
      .get
    error.kind shouldBe StorageErrorKind.InvalidRequest
    error.detail should include(otherRun)
    client.nodes shouldBe empty
    client.edges shouldBe empty
  }

  "M2: the bulk-load generator refuses a table reference of another run, and writes nothing" in {
    val s3 = new FakeS3Client
    val error = new NeptuneBulkLoadWriter(new S3ObjectStore(s3), rows, graphBucket, context())
      .generateAndStore(neptuneManifest(Vector(staleNodesRef, edgesRef)))
      .left
      .toOption
      .get
    error.detail should include(otherRun)
    s3.putCalls.get() shouldBe 0
  }

  "L5: every loader refuses a manifest produced by a run other than the one its context reads" in {
    val foreign = Fixtures.sparkProv.copy(pipelineRunId = otherRun)
    def refusedFor(result: StorageResult[?]): Unit = {
      val error = result.left.toOption.getOrElse(fail("a manifest of another run was loaded"))
      error.detail should include(otherRun)
      error.detail should include(Fixtures.RunId)
      ()
    }
    val client = new FakeNeptunedataClient
    refusedFor(
      new NeptuneLoader(
        new NeptuneGraphStore(graphName, client, Fixtures.LoadRunId),
        rows,
        context()
      )
        .load(neptuneManifest(Vector(nodesRef, edgesRef)).copy(provenance = foreign))
    )
    client.nodes shouldBe empty

    val bulkS3 = new FakeS3Client
    refusedFor(
      new NeptuneBulkLoadWriter(new S3ObjectStore(bulkS3), rows, graphBucket, context())
        .generateAndStore(neptuneManifest(Vector(nodesRef, edgesRef)).copy(provenance = foreign))
    )
    bulkS3.putCalls.get() shouldBe 0

    val dynamo = new FakeDynamoDbClient("recordKey", Some("windowId"))
    refusedFor(
      new DynamoDbAnalyticsLoader(
        new DynamoServingTable(analyticsTable, "recordKey", Some("windowId"), dynamo),
        rows,
        context()
      ).load(dynamoManifest(Vector(metricsRef)).copy(provenance = foreign))
    )
    dynamo.size(analyticsTable) shouldBe 0

    val summaries = table(
      "l5-summaries",
      OutputTable.SemanticSummaries,
      Some(Fixtures.WinRangeId),
      Vector(jsonOf(Fixtures.semanticSummary))
    )
    val vectorS3 = new FakeS3Client
    val vectorStore = new S3ObjectStore(vectorS3)
    val vectorLoader = new S3VectorsLoader(
      vectorStore,
      new S3VectorsStore(vectorBucket, new FakeS3VectorsClient, vectorStore, graphBucket),
      rows,
      summariesBucket,
      context()
    )
    refusedFor(
      vectorLoader.prepare(
        vectorsManifest(Vector(summaries), Vector("kind")).copy(provenance = foreign)
      )
    )
    refusedFor(vectorLoader.index(VectorIndexName.ResearcherProfileV1, Vector.empty, foreign))
    vectorS3.putCalls.get() shouldBe 0

    val curatedS3 = new FakeS3Client
    val registryClient = new FakeDynamoDbClient()
    refusedFor(
      new S3CuratedLoader(
        new S3ObjectStore(curatedS3),
        new DynamoArtifactRegistryStore(registryTable, registryClient),
        rows,
        curatedBucket,
        context()
      ).load(s3Manifest(Vector(nodesRef)).copy(provenance = foreign))
    )
    curatedS3.putCalls.get() shouldBe 0
    registryClient.size(registryTable) shouldBe 0
  }

  // ---- F2 / decision 14: a reference with no run= segment is refused -----------------------------

  "F2: RunScope refuses a table reference whose path names no run" in {
    val unscoped = nodesRef.copy(uri = "/data/analytics/v1/node/graph=graph-v1")
    val error = RunScope.check(graphName, Fixtures.RunId, unscoped).left.toOption.get
    error.kind shouldBe StorageErrorKind.InvalidRequest
    error.detail should include("no 'run=' segment")
    RunScope.check(graphName, Fixtures.RunId, unscoped.copy(uri = "/a/run=/b")).isLeft shouldBe true
    RunScope.check(graphName, Fixtures.RunId, nodesRef) shouldBe Right(())
  }

  "F2: a loader refuses a manifest that lists a reference with no run= segment" in {
    val directory = new java.io.File(root, "f2-unscoped-metrics")
    val _ = ParquetFixtures.writeTable(directory, 0, Vector(jsonOf(Fixtures.metrics)))
    val unscoped = metricsRef.copy(uri = directory.getAbsolutePath)
    val dynamo = new FakeDynamoDbClient("recordKey", Some("windowId"))
    val result = new DynamoDbAnalyticsLoader(
      new DynamoServingTable(analyticsTable, "recordKey", Some("windowId"), dynamo),
      rows,
      context()
    ).load(dynamoManifest(Vector(unscoped)))
    result.left.toOption.get.detail should include("no 'run=' segment")
    dynamo.size(analyticsTable) shouldBe 0
  }

  // ---- M3: the serving item's sourceRunId is the run that produced the row -----------------------

  "M3: a serving item's sourceRunId attribute holds the source run, and loadRunId the load run" in {
    val dynamo = new FakeDynamoDbClient("recordKey", Some("windowId"))
    val serving = new DynamoServingTable(analyticsTable, "recordKey", Some("windowId"), dynamo)
    val _ = new DynamoDbAnalyticsLoader(serving, rows, context())
      .load(dynamoManifest(Vector(metricsRef)))
      .fold(error => fail(error.render), identity)
    val item = dynamo.items(analyticsTable).head
    Fixtures.metrics.provenance.pipelineRunId should not be Fixtures.LoadRunId
    item(DynamoItems.SourceRunIdAttribute).s shouldBe Fixtures.metrics.provenance.pipelineRunId
    item(DynamoServingTable.LoadRunIdAttribute).s shouldBe Fixtures.LoadRunId
  }

  "M3: a record with no readable provenance.pipelineRunId is refused, not stamped with the load run" in {
    val record = jsonOf(Fixtures.metrics)
    record.value.remove("provenance")
    DynamoServingTable
      .sourceRunIdOf(analyticsTable, OutputTable.ResearcherMetrics, record)
      .left
      .toOption
      .get
      .detail should include("pipelineRunId")
  }

  // ---- M4: registration follows the object; a rerun writes nothing, registry included ------------

  private def curatedFixture() = {
    val s3 = new FakeS3Client
    val objectStore = new S3ObjectStore(s3)
    val dynamo = new FakeDynamoDbClient()
    val registry = new DynamoArtifactRegistryStore(registryTable, dynamo)
    (s3, objectStore, dynamo, registry)
  }

  "M4: a curated rerun is a true no-op, the artifact registry included" in {
    val (s3, objectStore, dynamo, registry) = curatedFixture()
    val loader = new S3CuratedLoader(objectStore, registry, rows, curatedBucket, context())
    val manifest = s3Manifest(Vector(nodesRef, metricsRef))

    val first = loader.loadDetailed(manifest).fold(error => fail(error.render), identity)
    first.registrations shouldBe IdempotencyCounts(2L, 0L, 0L)
    first.registrationsSkipped shouldBe 0L
    dynamo.size(registryTable) shouldBe 2
    val storedBefore = dynamo.items(registryTable).map(_.toString).sorted
    val registryPutsBefore = dynamo.putCalls.get()
    val objectPutsBefore = s3.putCalls.get()

    val second = loader.loadDetailed(manifest).fold(error => fail(error.render), identity)
    second.report.isNoOp shouldBe true
    second.registrations shouldBe IdempotencyCounts(0L, 2L, 0L)
    // Nothing was written: no object put, no registry put, and the registry items are byte for byte
    // the first run's, including their registeredAt.
    s3.putCalls.get() shouldBe objectPutsBefore
    dynamo.putCalls.get() shouldBe registryPutsBefore
    dynamo.items(registryTable).map(_.toString).sorted shouldBe storedBefore
  }

  "M4: an object put that finds other bytes under the key is not registered" in {
    val (_, objectStore, dynamo, registry) = curatedFixture()
    val key = S3Layout
      .curatedTableKey(OutputTable.Nodes, Fixtures.GraphPolicy, None, Fixtures.RunId, 0)
      .fold(error => fail(error.render), identity)
    val _ = objectStore
      .put(
        ObjectPutRequest(
          ObjectRef(curatedBucket, key),
          ObjectContent.utf8("{\"other\":\"bytes\"}\n").toOption.get,
          "application/x-ndjson",
          Fixtures.sparkProv,
          ifAbsentOnly = true
        )
      )
      .fold(error => fail(error.render), identity)
    val result = new S3CuratedLoader(objectStore, registry, rows, curatedBucket, context())
      .loadDetailed(s3Manifest(Vector(nodesRef)))
      .fold(error => fail(error.render), identity)
    result.registrationsSkipped shouldBe 1L
    result.registrations shouldBe IdempotencyCounts.empty
    result.report.results.head.outcomes.conflict shouldBe 2L
    dynamo.size(registryTable) shouldBe 0
  }

  "M4: a registry entry that disagrees with the object refuses the load and overwrites nothing" in {
    val (s3, objectStore, firstDynamo, firstRegistry) = curatedFixture()
    val _ = new S3CuratedLoader(objectStore, firstRegistry, rows, curatedBucket, context())
      .load(s3Manifest(Vector(nodesRef)))
      .fold(error => fail(error.render), identity)
    val listing = objectStore.list(curatedBucket, "curated/v1/", 10, None).toOption.get
    val registered = firstRegistry.byPointer(listing.objects.head.pointer).toOption.get.get
    firstDynamo.size(registryTable) shouldBe 1

    // A second registry already names the same object with another record count.
    val dynamo = new FakeDynamoDbClient()
    val registry = new DynamoArtifactRegistryStore(registryTable, dynamo)
    val _ = registry
      .write(registered.copy(recordCount = Some(99L)), WriteCondition.IfAbsent)
      .fold(error => fail(error.render), identity)
    val error = new S3CuratedLoader(objectStore, registry, rows, curatedBucket, context())
      .load(s3Manifest(Vector(nodesRef)))
      .left
      .toOption
      .get
    error.kind shouldBe StorageErrorKind.ConditionFailed
    registry.byPointer(registered.pointer).toOption.get.get.recordCount shouldBe Some(99L)
    s3.count(curatedBucket, "curated/v1/") shouldBe 1
  }

  // ---- L4: a table whose every row is refused is not written or registered -----------------------

  "L4: a curated table whose every row is refused writes no object and registers nothing" in {
    val (s3, objectStore, dynamo, registry) = curatedFixture()
    val refused = table(
      "l4-refused-edges",
      OutputTable.CoauthorEdges,
      Some(Fixtures.WinRangeId),
      Vector(tamperedEdgeRow, tamperedEdgeRow)
    )
    val result = new S3CuratedLoader(objectStore, registry, rows, curatedBucket, context())
      .loadDetailed(s3Manifest(Vector(refused, metricsRef)))
      .fold(error => fail(error.render), identity)
    result.unwrittenTables shouldBe Vector(refused)
    val edges = result.report.results.find(_.table == OutputTable.CoauthorEdges).get
    edges.rowsRead shouldBe 2L
    edges.rowsRejected shouldBe 2L
    edges.rowsWritten shouldBe 0L
    // Only the metrics table was written and registered.
    s3.count(curatedBucket, "curated/v1/") shouldBe 1
    dynamo.size(registryTable) shouldBe 1
    result.registrations shouldBe IdempotencyCounts(1L, 0L, 0L)
  }

  "L4: a table that holds no rows at all is written as one empty object, registered with 0" in {
    val (s3, objectStore, _, registry) = curatedFixture()
    val emptyRef = metricsRef.copy(recordCount = 0L)
    val emptySource = new TableRowSourcePort {
      def rowCount(ref: OutputTableRef): StorageResult[Long] = Right(0L)
      def read(ref: OutputTableRef): StorageResult[TableRowStream] = Right(new TableRowStream {
        def ref: OutputTableRef = emptyRef
        def next(): Option[StorageResult[TableRow]] = None
        def close(): Unit = ()
      })
    }
    val result = new S3CuratedLoader(objectStore, registry, emptySource, curatedBucket, context())
      .loadDetailed(s3Manifest(Vector(emptyRef)))
      .fold(error => fail(error.render), identity)
    result.unwrittenTables shouldBe empty
    result.registrations shouldBe IdempotencyCounts(1L, 0L, 0L)
    val listing = objectStore.list(curatedBucket, "curated/v1/", 10, None).toOption.get
    listing.objects.size shouldBe 1
    registry.byPointer(listing.objects.head.pointer).toOption.get.get.recordCount shouldBe Some(0L)
    s3.putCalls.get() shouldBe 1
  }

  // ---- F3 / decision 13: only the sentinel "none" is an absent identifier ------------------------

  "F3: only the producer's sentinel is absent; any other malformed identifier is refused" in {
    S3VectorsLoader.identifierFact(Map.empty, "venueId", IdKind.Venue) shouldBe Right(None)
    S3VectorsLoader.identifierFact(Map("venueId" -> "none"), "venueId", IdKind.Venue) shouldBe
      Right(None)
    S3VectorsLoader.identifierFact(
      Map("venueId" -> Fixtures.venue.venueId),
      "venueId",
      IdKind.Venue
    ) shouldBe Right(Some(Fixtures.venue.venueId))
    val refusal = S3VectorsLoader
      .identifierFact(Map("venueId" -> "venue:not-really"), "venueId", IdKind.Venue)
      .left
      .toOption
      .get
    refusal should include("venueId")
    refusal should include("venue:not-really")
    refusal should include("'none'")
    S3VectorsLoader
      .identifierFact(Map("institutionId" -> "NONE"), "institutionId", IdKind.Institution)
      .left
      .toOption
      .get should include("institutionId")
  }

  "F3: a summary with a malformed venue id is refused and counted by the load, with its reason" in {
    val bad = paperSummary(Map("year" -> "2024", "venueId" -> "venue:not-really"))
    val absent = paperSummary(Map("year" -> "2024", "venueId" -> "none"))
    S3VectorsLoader.recordOf(absent, summariesBucket, Fixtures.sparkProv).isRight shouldBe true
    S3VectorsLoader
      .recordOf(bad, summariesBucket, Fixtures.sparkProv)
      .left
      .toOption
      .get should include("venueId")

    val ref = table(
      "f3-summaries",
      OutputTable.SemanticSummaries,
      None,
      Vector(jsonOf(bad), jsonOf(Fixtures.semanticSummary))
    )
    val objectStore = new S3ObjectStore(new FakeS3Client)
    val vectors =
      new S3VectorsStore(vectorBucket, new FakeS3VectorsClient, objectStore, graphBucket)
    val prepared = new S3VectorsLoader(objectStore, vectors, rows, summariesBucket, context())
      .prepare(vectorsManifest(Vector(ref), Vector("kind")))
      .fold(error => fail(error.render), identity)
    prepared.report.rowsRejected shouldBe 1L
    prepared.report.rejections.head.recordId shouldBe Some(bad.summaryId)
    prepared.report.rejections.head.detail should include("venueId")
    prepared.records.map(_.vectorKey) shouldBe Vector(Fixtures.semanticSummary.summaryId)
  }
}
