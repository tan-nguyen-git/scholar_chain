package scholarchain.storage

import org.scalatest.freespec.AnyFreeSpec
import org.scalatest.matchers.should.Matchers
import scholarchain.core.model.{
  IdempotencyCounts,
  LoadRejection,
  LoadReport,
  LoadTarget,
  OutputTable,
  VectorFilterField,
  VectorIndexName
}
import scholarchain.core.ports.ArtifactRegistryStore
import scholarchain.storage.dynamodb.{DynamoArtifactRegistryStore, DynamoServingTable}
import scholarchain.storage.fakes.{
  FakeDynamoDbClient,
  FakeNeptunedataClient,
  FakeS3Client,
  FakeS3VectorsClient
}
import scholarchain.storage.load.*
import scholarchain.storage.neptune.NeptuneGraphStore
import scholarchain.storage.parquet.TableRowSources
import scholarchain.storage.s3.S3ObjectStore
import scholarchain.storage.vectors.S3VectorsStore

/**
 * Loads the REAL fresh Spark export of step (e) through its own four load manifests, into the
 * in-memory SDK fakes, twice, and reports the counts, the idempotency outcomes, the rejections and
 * the observed rate.
 *
 * WHAT THIS MEASURES, AND WHAT IT DOES NOT. The adapters write into in-memory fakes of the SDK
 * client interfaces, so the elapsed time measures THIS MODULE: the Parquet reader, the core codecs,
 * the key derivation, the content hashing and the idempotency comparisons. It measures no AWS
 * service and no network, and the figures are not a capacity estimate for one. The export is the
 * bounded DBLP 1k cohort produced by a `local[4]` run on one laptop.
 *
 * WHY IT CANCELS RATHER THAN FAILS WITHOUT THE EXPORT. The export lives under the git-ignored
 * `target/phase7-spark/...`, so a fresh clone does not have it. On a machine that has it, these
 * tests RUN.
 *
 * NOTHING IS WRITTEN INTO THE EXPORT TREE. Every path here is read only; everything written goes
 * into the fakes.
 *
 * THE CARRIED CONDITIONS BIND EVERY NUMBER BELOW. The aggregate rows carry the snapshot-level
 * source reference `j09-export:<hadoop run id>`, which is not a resolvable source record; no output
 * row carries the entity-resolution run identifier, so the run manifest is the only link; and
 * identity policy `er-researcher-v1` is untuned with no human gold labels, so nothing loaded here
 * is validated identity truth.
 */
final class Phase7ExportLoadSpec extends AnyFreeSpec with Matchers {

  private val exportRoot =
    new java.io.File("target/phase7-spark/dblp-1000/analytics/v1").getAbsoluteFile

  private val loadDirectory = new java.io.File(
    exportRoot,
    "_load/graph=graph-v1-er-researcher-v1/run=run-7c0f1e2d-0101-4000-8000-000000000101"
  )

  private val sourceRunId = "run-7c0f1e2d-0101-4000-8000-000000000101"
  private val loadRunId = "run-2c5f39cb-4b7e-4f2a-9c1d-8e3a7b6d5c4f"
  private val identityPolicy = "er-researcher-v1"
  private val graphPolicy = "graph-v1-er-researcher-v1"

  private val graphName = "scholarchain-graph"
  private val analyticsTable = "scholarchain-analytics"
  private val curatedBucket = "scholarchain-curated"
  private val summariesBucket = "scholarchain-rag"
  private val vectorBucket = "scholarchain-summaries"
  private val graphBucket = "scholarchain-graph"

  private val rows = new TableRowSources()

  private def requireExport(): Unit =
    if (!loadDirectory.isDirectory)
      cancel(
        "the step (e) export is not on this machine; this test runs only where the fresh bounded " +
          "export exists"
      )

  private def context(): LoadContext = LoadContext(
    loadRunId = loadRunId,
    sourceRunId = sourceRunId,
    identityPolicyVersion = identityPolicy,
    graphPolicyVersion = graphPolicy,
    transformationVersion = "1.0.0",
    codeVersion = Some("phase-7-step-d"),
    clock = StorageClock.system
  )

  private def manifests(): LoadManifestSet =
    LoadManifests
      .readAll(loadDirectory.getAbsolutePath)
      .fold(error => fail(s"the manifests did not read: ${error.render}"), identity)

  /** Runs `body`, reporting the elapsed milliseconds with its result. */
  private def timed[A](body: => A): (A, Long) = {
    val start = System.nanoTime()
    val value = body
    (value, (System.nanoTime() - start) / 1000000L)
  }

  private def rate(rowCount: Long, millis: Long): String =
    if (millis <= 0L) "n/a" else f"${rowCount.toDouble * 1000.0 / millis.toDouble}%.0f rows/s"

  private def reasons(rejections: Vector[LoadRejection]): String =
    if (rejections.isEmpty) "none"
    else
      rejections
        .groupBy(_.reason.wire)
        .toVector
        .sortBy(_._1)
        .map((reason, group) => s"$reason=${group.size}")
        .mkString(", ")

  /** One line of evidence per loaded target, in the form the report quotes. */
  private def describe(label: String, report: LoadReport, millis: Long): Unit =
    info(
      s"$label: ${report.results.size} table results, rowsRead=${report.rowsRead}, " +
        s"rowsWritten=${report.rowsWritten}, rowsRejected=${report.rowsRejected}, " +
        s"isNoOp=${report.isNoOp}, ${millis} ms, ${rate(report.rowsRead, millis)}, " +
        s"rejections[${reasons(report.rejections)}]"
    )

  "the four manifests of the fresh export read, and the .crc sidecars beside them are ignored" in {
    requireExport()
    // The export writes a Hadoop checksum sidecar next to every manifest. A listing of the
    // directory therefore holds eight entries, four of them dotfiles.
    val everything = loadDirectory.list().toVector.sorted
    everything.count(_.startsWith(".")) should be >= 4
    val accepted = everything.filter(LoadManifests.isManifestFile)
    accepted.sorted shouldBe Vector(
      "dynamodb-load-manifest.json",
      "neptune-load-manifest.json",
      "s3-load-manifest.json",
      "s3-vectors-load-manifest.json"
    )
    LoadManifests.isManifestFile(".neptune-load-manifest.json.crc") shouldBe false
    LoadManifests.isManifestFile("_SUCCESS") shouldBe false

    val set = manifests()
    set.sourceRunId shouldBe sourceRunId
    set.neptune.graphName shouldBe graphName
    set.dynamoDb.tableName shouldBe analyticsTable
    set.s3.bucketName shouldBe curatedBucket
    set.s3Vectors.indexName shouldBe vectorBucket
    info(
      s"directory holds ${everything.size} entries, ${everything.count(_.startsWith("."))} of " +
        s"them dotfiles; ${accepted.size} manifests accepted"
    )
  }

  "the manifest counts of the fresh export are the figures step (e) reported" in {
    requireExport()
    val set = manifests()
    def refs(tables: Vector[scholarchain.core.model.OutputTableRef]): (Int, Long) =
      (tables.size, tables.map(_.recordCount).sum)

    refs(set.neptune.tables) shouldBe (25, 7177L)
    refs(set.dynamoDb.tables) shouldBe (254, 12810L)
    refs(set.s3.tables) shouldBe (349, 27988L)
    refs(set.s3Vectors.tables) shouldBe (24, 1062L)

    val nodes = set.neptune.tables.filter(_.table == OutputTable.Nodes)
    val edges = set.neptune.tables.filter(_.table == OutputTable.Edges)
    nodes.map(_.recordCount).sum shouldBe 2614L
    edges.map(_.recordCount).sum shouldBe 4563L
    edges.filter(_.windowId.isEmpty).map(_.recordCount).sum shouldBe 2402L
    edges.filter(_.windowId.isDefined).map(_.recordCount).sum shouldBe 2161L

    set.neptune.windowIds.size shouldBe 23
    set.neptune.windowIds should contain("yearly-1997")
    set.neptune.windowIds should contain("yearly-2018")
    set.neptune.windowIds should contain("range-2015-2018")
    set.s3Vectors.dimension shouldBe 1024
    set.s3Vectors.distanceMetric shouldBe scholarchain.core.model.DistanceMetric.Cosine
    set.s3Vectors.embeddingModelId shouldBe None

    Vector(set.neptune.tables, set.dynamoDb.tables, set.s3.tables, set.s3Vectors.tables).foreach {
      tables =>
        tables.map(_.format).distinct shouldBe Vector(scholarchain.core.model.TableFormat.Parquet)
        tables.map(_.partitionCount).distinct shouldBe Vector(1)
        tables.flatMap(_.partitionColumns) shouldBe empty
    }

    // The provenance of every manifest is snapshot level: its one source reference is the
    // j09 export of a Hadoop run, which is NOT a resolvable source record.
    Vector(
      set.neptune.provenance,
      set.dynamoDb.provenance,
      set.s3.provenance,
      set.s3Vectors.provenance
    )
      .foreach { provenance =>
        ProvenanceDepth.of(provenance) shouldBe ProvenanceDepth.Snapshot
        ProvenanceDepth.resolvableSourceRecordIds(provenance) shouldBe empty
        provenance.pipelineRunId shouldBe sourceRunId
      }
    info(
      "every manifest provenance is SNAPSHOT level (source reference " +
        s"${set.neptune.provenance.sources.head.recordId}), so it names no resolvable source record"
    )
  }

  "the graph loads the fresh export once, and the second load of the same export is a no-op" in {
    requireExport()
    val set = manifests()
    val client = new FakeNeptunedataClient
    val graph = new NeptuneGraphStore(graphName, client, loadRunId)
    val loader = new NeptuneLoader(graph, rows, context())

    val (first, firstMillis) = timed(
      loader
        .load(set.neptune)
        .fold(error => fail(s"the first load failed: ${error.render}"), identity)
    )
    describe("NEPTUNE pass 1", first, firstMillis)
    first.target shouldBe LoadTarget.Neptune
    first.sourceRunId shouldBe sourceRunId
    first.loadRunId shouldBe loadRunId
    first.rowsRead shouldBe 7177L
    first.rowsRejected shouldBe 0L
    first.rowsWritten shouldBe 7177L
    first.isNoOp shouldBe false
    client.nodes.size shouldBe 2614
    client.edges.size shouldBe 4563

    val (second, secondMillis) = timed(
      loader
        .load(set.neptune)
        .fold(error => fail(s"the second load failed: ${error.render}"), identity)
    )
    describe("NEPTUNE pass 2", second, secondMillis)
    second.isNoOp shouldBe true
    second.rowsRead shouldBe 7177L
    second.rowsWritten shouldBe 0L
    second.rowsRejected shouldBe 0L
    second.results.map(_.outcomes.unchanged).sum shouldBe 7177L
    second.results.map(_.outcomes.inserted).sum shouldBe 0L
    second.results.map(_.outcomes.conflict).sum shouldBe 0L
    client.nodes.size shouldBe 2614
    client.edges.size shouldBe 4563
  }

  "the analytics serving table loads the fresh export once, and reloads as a no-op" in {
    requireExport()
    val set = manifests()
    val client = new FakeDynamoDbClient("recordKey", Some("windowId"))
    val serving = new DynamoServingTable(analyticsTable, "recordKey", Some("windowId"), client)
    val loader = new DynamoDbAnalyticsLoader(serving, rows, context())

    val (first, firstMillis) = timed(
      loader
        .load(set.dynamoDb)
        .fold(error => fail(s"the first load failed: ${error.render}"), identity)
    )
    describe("DYNAMODB pass 1", first, firstMillis)
    first.rowsRead shouldBe 12810L
    first.rowsRejected shouldBe 0L
    first.isNoOp shouldBe false
    info(s"DYNAMODB items stored: ${client.size(analyticsTable)} for 12810 rows read")

    val (second, secondMillis) = timed(
      loader
        .load(set.dynamoDb)
        .fold(error => fail(s"the second load failed: ${error.render}"), identity)
    )
    describe("DYNAMODB pass 2", second, secondMillis)
    second.rowsWritten shouldBe 0L
    second.rowsRejected shouldBe 0L
    second.results.map(_.outcomes.inserted).sum shouldBe 0L
  }

  "the curated copy loads the fresh export once, and reloads as a no-op" in {
    requireExport()
    val set = manifests()
    val s3 = new FakeS3Client
    val objectStore = new S3ObjectStore(s3)
    val dynamo = new FakeDynamoDbClient()
    val registry: ArtifactRegistryStore =
      new DynamoArtifactRegistryStore("scholarchain-artifact-registry", dynamo)
    val loader = new S3CuratedLoader(objectStore, registry, rows, curatedBucket, context())

    val (first, firstMillis) = timed(
      loader.load(set.s3).fold(error => fail(s"the first load failed: ${error.render}"), identity)
    )
    describe("S3 CURATED pass 1", first, firstMillis)
    first.rowsRead shouldBe 27988L
    first.rowsRejected shouldBe 0L
    first.rowsWritten shouldBe 27988L
    first.isNoOp shouldBe false
    info(
      s"S3 CURATED objects written: ${s3.count(curatedBucket, "curated/v1/")}, " +
        s"artifacts registered: ${dynamo.size("scholarchain-artifact-registry")}"
    )

    val registered = dynamo.size("scholarchain-artifact-registry")
    val registryPuts = dynamo.putCalls.get()
    val (detailed, secondMillis) = timed(
      loader
        .loadDetailed(set.s3)
        .fold(error => fail(s"the second load failed: ${error.render}"), identity)
    )
    val second = detailed.report
    describe("S3 CURATED pass 2", second, secondMillis)
    second.isNoOp shouldBe true
    second.rowsWritten shouldBe 0L
    second.results.map(_.outcomes.unchanged).sum shouldBe 27988L
    // The rerun is a no-op for the artifact registry too: every registration is found unchanged
    // and none is written.
    detailed.registrations shouldBe IdempotencyCounts(0L, registered.toLong, 0L)
    detailed.unwrittenTables shouldBe empty
    dynamo.putCalls.get() shouldBe registryPuts
    info(s"S3 CURATED pass 2 registry: ${detailed.registrations}, 0 registry writes")
  }

  "the semantic text of the fresh export is stored once, and the vectors refuse to be invented" in {
    requireExport()
    val set = manifests()
    val s3 = new FakeS3Client
    val objectStore = new S3ObjectStore(s3)
    val vectorsClient = new FakeS3VectorsClient
    val vectors = new S3VectorsStore(vectorBucket, vectorsClient, objectStore, graphBucket)
    val loader = new S3VectorsLoader(objectStore, vectors, rows, summariesBucket, context())

    // THE EXPORT ON DISK PREDATES HUMAN DECISION 12. Its manifest still declares
    // identityPolicyVersion and graphPolicyVersion filterable, which no routed index can filter on,
    // so the consumer now refuses it before writing any text. The producer has since declared
    // `kind` only (GraphExport.VectorFilterableMetadata), and that is what is loaded below.
    val declaredOnDisk = set.s3Vectors.filterableMetadata
    if (declaredOnDisk.contains("identityPolicyVersion")) {
      val refused = loader.prepare(set.s3Vectors).left.toOption.get
      refused.detail should include("identityPolicyVersion")
      s3.putCalls.get() shouldBe 0
      info(
        s"the on-disk manifest declares ${declaredOnDisk.mkString(", ")} and is refused; it is " +
          "loaded with the producer's current declaration 'kind'"
      )
    }
    val currentManifest = set.s3Vectors.copy(filterableMetadata = Vector("kind"))

    val (firstPrepared, firstMillis) = timed(
      loader
        .prepare(currentManifest)
        .fold(error => fail(s"the first prepare failed: ${error.render}"), identity)
    )
    firstPrepared.filterFields shouldBe Vector(VectorFilterField.DocumentType)
    describe("SEMANTIC TEXT pass 1", firstPrepared.report, firstMillis)
    firstPrepared.report.rowsRead shouldBe 1062L
    firstPrepared.report.rowsRejected shouldBe 0L
    firstPrepared.records.size shouldBe 1062
    firstPrepared.records.foreach(_.embedding shouldBe None)
    info(
      s"SEMANTIC TEXT objects written: ${s3.count(summariesBucket, "semantic-context/v1/")} for " +
        s"${firstPrepared.records.size} prepared vector records, every one without an embedding"
    )

    val (secondPrepared, secondMillis) = timed(
      loader
        .prepare(currentManifest)
        .fold(error => fail(s"the second prepare failed: ${error.render}"), identity)
    )
    describe("SEMANTIC TEXT pass 2", secondPrepared.report, secondMillis)
    secondPrepared.report.isNoOp shouldBe true
    secondPrepared.report.rowsWritten shouldBe 0L

    // Stage S08 has produced no embeddings, so indexing refuses every record with its reason
    // rather than writing a placeholder vector.
    val byIndex = firstPrepared.records.groupBy(_.indexName)
    val indexReport = loader
      .index(
        VectorIndexName.ResearcherProfileV1,
        byIndex.getOrElse(VectorIndexName.ResearcherProfileV1, Vector.empty),
        set.s3Vectors.provenance
      )
      .fold(error => fail(s"indexing failed: ${error.render}"), identity)
    indexReport.rowsWritten shouldBe 0L
    indexReport.rowsRejected shouldBe indexReport.rowsRead
    indexReport.rejections.foreach(_.detail should include("stage S08"))
    vectorsClient.vectorCount(vectorBucket, VectorIndexName.ResearcherProfileV1.wire) shouldBe 0
    info(
      s"VECTOR INDEX: ${indexReport.rowsRead} records offered, 0 written, " +
        s"${indexReport.rowsRejected} refused for want of an embedding (stage S08); " +
        s"document classes present: ${byIndex.keys.toVector.map(_.wire).sorted.mkString(", ")}"
    )
  }

  "the bulk-load generator turns the fresh export into CSV files with the Spark identifiers" in {
    requireExport()
    val set = manifests()
    val s3 = new FakeS3Client
    val objectStore = new S3ObjectStore(s3)
    val writer = new NeptuneBulkLoadWriter(objectStore, rows, graphBucket, context())
    val (first, firstMillis) = timed(
      writer
        .generateAndStore(set.neptune)
        .fold(error => fail(s"the generation failed: ${error.render}"), identity)
    )
    first.fileSet.rowCount shouldBe 7177L
    first.fileSet.rejected shouldBe empty
    first.report.rowsRead shouldBe 7177L
    first.report.rowsRejected shouldBe 0L
    info(
      s"NEPTUNE BULK: ${first.fileSet.files.size} CSV files, ${first.fileSet.rowCount} rows, " +
        s"${firstMillis} ms, ${rate(first.fileSet.rowCount, firstMillis)}; labels " +
        first.fileSet.files.map(f => s"${f.elementClass}/${f.label}").distinct.sorted.mkString(", ")
    )
    val second = writer
      .generateAndStore(set.neptune)
      .fold(error => fail(s"the second generation failed: ${error.render}"), identity)
    second.writes.map(_.outcome.wire).distinct shouldBe Vector("UNCHANGED")
    first.fileSet.files.map(_.contentHash) shouldBe second.fileSet.files.map(_.contentHash)
  }
}
