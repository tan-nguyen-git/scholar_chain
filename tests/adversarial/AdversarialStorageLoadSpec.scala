package scholarchain.adversarial

import org.scalatest.funsuite.AnyFunSuite
import scholarchain.core.Fixtures
import scholarchain.core.ids.{CanonicalPair, StableIds}
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.core.ports.*
import scholarchain.storage.StorageClock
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
 * ADVERSARIAL CASES ACROSS THE SPARK -> STORAGE BOUNDARY: input a producer can emit and a consumer
 * must refuse, rather than consume quietly.
 *
 * Every table here is a REAL Parquet directory written by the test and read through the production
 * row source, and every store is the production adapter over the in-memory SDK fake. No AWS is
 * contacted and no network is used.
 *
 * WHAT IT PROBES. A row whose identifier does not match its content (the stale COAUTHORED_WITH
 * identifiers of Phase 6 runs 0003-0009 are exactly this shape, and those runs must not be loaded);
 * a row with no provenance at all; a manifest key design the adapter does not implement; a table
 * reference naming another producing run, or naming no run at all, on every loader that keys by
 * run; two windows colliding on one serving key; duplicate vector keys; a batch over its bound; a
 * declared filterable name no index can filter on; an identifier fact that is neither valid nor the
 * producer's sentinel; and a conditional write that must not overwrite.
 *
 * EVERY REFUSAL IS CHECKED FOR ITS REASON, not only for being a refusal: a test that accepted any
 * `Left` would pass when the input is refused for an unrelated defect. Where a refusal could be
 * caused by something other than the defect under test, a POSITIVE CONTROL loads the same rows with
 * only the defect removed.
 */
final class AdversarialStorageLoadSpec extends AnyFunSuite {

  private val analyticsTable = "scholarchain-analytics"
  private val curatedBucket = "scholarchain-curated"
  private val graphName = "scholarchain-graph"
  private val graphBucket = "scholarchain-graph-bulk"
  private val vectorBucket = "scholarchain-summaries"
  private val summariesBucket = "scholarchain-rag"
  private val registryTable = "scholarchain-artifact-registry"

  /** A well-formed producing run that is NOT the run the fixtures' manifests name. */
  private val otherRun = "run-7c0f1e2d-0101-4000-8000-000000000101"

  /** The filterable list the producer declared before human decision 12 (Phase 7). */
  private val retiredFilterableList = Vector("kind", "identityPolicyVersion", "graphPolicyVersion")

  private val root = java.nio.file.Files.createTempDirectory("sc-adv-storage-").toFile
  private val rows = new TableRowSources()

  private def context(sourceRunId: String = Fixtures.RunId): LoadContext = LoadContext(
    loadRunId = Fixtures.LoadRunId,
    sourceRunId = sourceRunId,
    identityPolicyVersion = Fixtures.IdentityPolicy,
    graphPolicyVersion = Fixtures.GraphPolicy,
    transformationVersion = "1.0.0",
    codeVersion = Some("phase-7-step-f"),
    clock = StorageClock.stepping(java.time.Instant.parse("2026-11-10T00:00:00Z"), 1L)
  )

  private def jsonOf[A: upickle.default.ReadWriter](value: A): ujson.Obj =
    ujson.Obj.from(ujson.read(Json.encode(value).toOption.get).obj.toVector)

  /**
   * Writes one Parquet table directory holding the given row objects, and names it.
   *
   * The directory ends in a `run=<runSegment>` segment, as every path the Spark layout writes does
   * (`SparkOutput.tableDir`), so a load whose context reads `Fixtures.RunId` accepts it by default.
   * `runSegment = None` writes a path with NO `run=` segment, which human decision 14 (Phase 7)
   * requires the run-scope guard to refuse.
   */
  private def table(
      name: String,
      outputTable: OutputTable,
      windowId: Option[String],
      rowObjects: Vector[ujson.Obj],
      runSegment: Option[String] = Some(Fixtures.RunId)
  ): OutputTableRef = {
    val directory = runSegment.fold(new java.io.File(root, name))(run =>
      new java.io.File(new java.io.File(root, name), s"run=$run")
    )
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

  /** The fixture coauthor edge with an identifier that is well formed but not its own. */
  private def tamperedEdgeRow: ujson.Obj = {
    val row = jsonOf(Fixtures.edge)
    val id = Fixtures.edge.edgeId
    val last = id.last
    row("edgeId") = id.dropRight(1) + (if (last == 'a') 'b' else 'a')
    row
  }

  private def dynamoManifest(refs: Vector[OutputTableRef], windows: Vector[String]) =
    DynamoDbLoadManifest(
      DynamoDbLoadManifest.family.current,
      analyticsTable,
      "recordKey",
      Some("windowId"),
      Fixtures.IdentityPolicy,
      Fixtures.GraphPolicy,
      windows,
      refs,
      Fixtures.sparkProv
    )

  private def servingTable(client: FakeDynamoDbClient) =
    new DynamoServingTable(analyticsTable, "recordKey", Some("windowId"), client)

  /** The two fixture researcher nodes, so the fixture coauthor edge has both endpoints. */
  private def nodeRows: Vector[ujson.Obj] = Vector(
    jsonOf(Fixtures.node),
    jsonOf(Fixtures.node.copy(nodeId = Fixtures.ResearcherB, label = "B"))
  )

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

  private def vectorManifest(filterable: Vector[String], refs: Vector[OutputTableRef]) =
    S3VectorsLoadManifest(
      S3VectorsLoadManifest.family.current,
      vectorBucket,
      1024,
      DistanceMetric.Cosine,
      None,
      filterable,
      Fixtures.IdentityPolicy,
      Fixtures.GraphPolicy,
      Vector(Fixtures.WinRangeId),
      refs,
      Fixtures.sparkProv
    )

  // ---- a row that does not match its own content ------------------------------------------------

  // REGRESSION GUARD FOR STEP (f) DEFECT 1. Found 2026-11-10 (report 04), when this test failed
  // with "0 did not equal 1 rejections": DynamoDbAnalyticsLoader built items from the raw row and
  // never decoded it, so the tampered row became a serving item. storage-engineer repaired it in
  // the step (f) repair (report 05) by decoding every row through AnalyticRows.validate. The
  // expectation is unchanged; the refusal must also be for the identifier, not for another reason.
  test("the serving load refuses an analytic row whose identifier does not match its content") {
    // The loader's own contract: "Each row is decoded through its core codec, so a row that breaks
    // its contract is a LoadRejection and never an item." The core validator recomputes a coauthor
    // edge identifier from the row's content, so this row cannot be a valid CoauthorEdge.
    assert(
      Json.decode[CoauthorEdge](ujson.write(tamperedEdgeRow)).isLeft,
      "the fixture row must be invalid for this test to mean anything"
    )
    val ref = table(
      "adv-coauthor-edge",
      OutputTable.CoauthorEdges,
      Some(Fixtures.WinRangeId),
      Vector(tamperedEdgeRow)
    )
    val client = new FakeDynamoDbClient("recordKey", Some("windowId"))
    val report = new DynamoDbAnalyticsLoader(servingTable(client), rows, context())
      .load(dynamoManifest(Vector(ref), Vector(Fixtures.WinRangeId)))
      .fold(e => fail(e.render), identity)
    assert(
      report.rowsRejected == 1L,
      s"rejections: ${report.rejections.map(_.detail).mkString(" | ")}"
    )
    assert(report.rowsWritten == 0L)
    assert(client.size(analyticsTable) == 0, "an unvalidated row became a serving item")
    val rejection = report.rejections.head
    assert(rejection.reason == LoadRejectionReason.ValidationFailure, rejection.toString)
    assert(
      rejection.detail.contains("edgeId") && rejection.detail.contains("ID_MISMATCH"),
      s"the row was refused, but not for its identifier: ${rejection.detail}"
    )
  }

  // REGRESSION GUARD FOR STEP (f) DEFECT 2. Found 2026-11-10 (report 04), when this test failed
  // with "0 did not equal 1 rejections": the row was never decoded, so a row with no provenance
  // became an item carrying the LOAD's provenance, which a runtime claim could then cite. Repaired
  // by storage-engineer in the step (f) repair (report 05). The expectation is unchanged; the
  // refusal must name the missing provenance.
  test("the serving load refuses an analytic row that carries no provenance") {
    // Every graph element and every runtime claim carries provenance back to the run that produced
    // it (CLAUDE.md). A row with no provenance cannot become a serving item that a runtime claim
    // would then cite.
    val row = jsonOf(Fixtures.metrics)
    row.value.remove("provenance")
    val ref = table(
      "adv-no-provenance",
      OutputTable.ResearcherMetrics,
      Some(Fixtures.WinRangeId),
      Vector(row)
    )
    val client = new FakeDynamoDbClient("recordKey", Some("windowId"))
    val report = new DynamoDbAnalyticsLoader(servingTable(client), rows, context())
      .load(dynamoManifest(Vector(ref), Vector(Fixtures.WinRangeId)))
      .fold(e => fail(e.render), identity)
    assert(
      report.rowsRejected == 1L,
      s"rejections: ${report.rejections.map(_.detail).mkString(" | ")}"
    )
    assert(client.size(analyticsTable) == 0, "a row without provenance became a serving item")
    assert(
      report.rejections.head.detail.contains("provenance"),
      s"the row was refused, but not for its missing provenance: ${report.rejections.head.detail}"
    )
  }

  // REGRESSION GUARD FOR STEP (f) DEFECT 3. Found 2026-11-10 (report 04), when this test failed
  // with "0 did not equal 1 rejections": S3CuratedLoader canonicalized the raw row and never
  // decoded it, so an invalid row was copied into the curated prefix and registered as a valid
  // record. Repaired by storage-engineer in the step (f) repair (report 05). The expectation is
  // unchanged; the refusal must be for the identifier, and nothing may be registered for it.
  test("the curated copy refuses a row that does not decode, and copies nothing") {
    // Its own contract: "what lands in the curated prefix has been decoded by the core codec and is
    // known to be a valid record; a row that does not decode is a LoadRejection and is not copied."
    val ref = table(
      "adv-curated-edge",
      OutputTable.CoauthorEdges,
      Some(Fixtures.WinRangeId),
      Vector(tamperedEdgeRow)
    )
    val s3 = new FakeS3Client
    val objectStore = new S3ObjectStore(s3)
    val dynamo = new FakeDynamoDbClient()
    val registry = new DynamoArtifactRegistryStore(registryTable, dynamo)
    val manifest = S3LoadManifest(
      S3LoadManifest.family.current,
      curatedBucket,
      "analytics/v1/",
      Fixtures.IdentityPolicy,
      Fixtures.GraphPolicy,
      Vector(Fixtures.WinRangeId),
      Vector(ref),
      Fixtures.sparkProv
    )
    val report = new S3CuratedLoader(objectStore, registry, rows, curatedBucket, context())
      .load(manifest)
      .fold(e => fail(e.render), identity)
    assert(
      report.rowsRejected == 1L,
      s"rejections: ${report.rejections.map(_.detail).mkString(" | ")}"
    )
    assert(report.rowsWritten == 0L, "an invalid row was copied into the curated prefix")
    assert(
      report.rejections.head.detail.contains("ID_MISMATCH"),
      s"the row was refused, but not for its identifier: ${report.rejections.head.detail}"
    )
    // The loader's contract (review finding L4, repaired): a table whose every row is refused is
    // not written, and nothing is registered for it.
    assert(s3.count(curatedBucket, "") == 0, "an object was written for a fully refused table")
    assert(dynamo.size(registryTable) == 0, "a registration names an object of no valid record")
  }

  test("the graph load refuses a row whose identifier does not match its content") {
    val edgeRow = jsonOf(Fixtures.graphEdge)
    val id = Fixtures.graphEdge.edgeId
    edgeRow("edgeId") = id.dropRight(1) + (if (id.last == 'a') 'b' else 'a')
    val nodesRef = table("adv-node", OutputTable.Nodes, None, nodeRows)
    val edgesRef = table("adv-edge", OutputTable.Edges, Some(Fixtures.WinRangeId), Vector(edgeRow))
    val client = new FakeNeptunedataClient
    val graph = new NeptuneGraphStore(graphName, client, Fixtures.LoadRunId)
    val report = new NeptuneLoader(graph, rows, context())
      .load(neptuneManifest(Vector(nodesRef, edgesRef)))
      .fold(e => fail(e.render), identity)
    assert(report.rowsRejected == 1L)
    assert(client.edges.isEmpty, "a mismatched identifier was written under the wrong key")
    assert(
      report.rejections.head.detail.contains("ID_MISMATCH"),
      s"the edge was refused, but not for its identifier: ${report.rejections.head.detail}"
    )
  }

  // ---- manifest and key-design disagreement ------------------------------------------------------

  // REGRESSION GUARD FOR STEP (f) DEFECT 4. Found 2026-11-10 (report 04), when this test failed
  // with "result.isLeft was false": DynamoDbAnalyticsLoader.load checked the table name and the
  // partition key and ignored `sortKey`. Repaired by storage-engineer in the step (f) repair
  // (report 05). The expectation is unchanged; the refusal must name the sort key.
  test("a manifest whose sort key is not the one this adapter writes is refused") {
    // The manifest names the key design itself. The adapter checks the table name and the partition
    // key; a sort key it does not implement would make every item unreachable by the declared
    // access pattern, so it must be refused too.
    val ref = table(
      "adv-metrics-sort",
      OutputTable.ResearcherMetrics,
      Some(Fixtures.WinRangeId),
      Vector(jsonOf(Fixtures.metrics))
    )
    val client = new FakeDynamoDbClient("recordKey", Some("windowId"))
    val manifest =
      dynamoManifest(Vector(ref), Vector(Fixtures.WinRangeId)).copy(sortKey = Some("window"))
    val result = new DynamoDbAnalyticsLoader(servingTable(client), rows, context()).load(manifest)
    assert(result.isLeft, s"a manifest declaring sortKey 'window' was loaded as 'windowId'")
    val detail = result.left.toOption.get.detail
    assert(detail.contains("'window'") && detail.contains("'windowId'"), detail)
    assert(client.size(analyticsTable) == 0)
  }

  // ---- run scope ---------------------------------------------------------------------------------

  // REGRESSION GUARD FOR STEP (f) DEFECT 5 (DynamoDB). Found 2026-11-10 (report 04), when this
  // test failed with "result.isLeft was false rows of run run-7c0f1e2d-... were loaded under the
  // provenance of run-1b4e28ba-...": no loader compared a reference's `run=` segment with the run
  // its manifest names. Repaired by storage-engineer in the step (f) repair (report 05) with
  // RunScope. The expectation is unchanged; the refusal must be for the run, and nothing written.
  test("a table reference naming another producing run is refused, not relabelled as this run") {
    // The layout names the producing run in the path. A loader that reads another run's rows and
    // registers them as produced by this run falsifies provenance (CLAUDE.md), and the stale
    // COAUTHORED_WITH identifiers of Phase 6 runs 0003-0009 are exactly the rows this guards.
    val directory = SparkOutput
      .tableDir(
        root.getAbsolutePath + "/adv-other-run",
        OutputTable.ResearcherMetrics,
        Fixtures.GraphPolicy,
        Some(Fixtures.WinRangeId),
        otherRun
      )
      .fold(e => fail(e), identity)
    val file = new java.io.File(directory)
    val _ = ParquetFixtures.writeTable(file, 0, Vector(jsonOf(Fixtures.metrics)))
    val ref = OutputTableRef(
      OutputTable.ResearcherMetrics,
      file.getAbsolutePath,
      TableFormat.Parquet,
      1L,
      1,
      Vector.empty,
      Some(Fixtures.WinRangeId)
    )
    val client = new FakeDynamoDbClient("recordKey", Some("windowId"))
    val result = new DynamoDbAnalyticsLoader(servingTable(client), rows, context())
      .load(dynamoManifest(Vector(ref), Vector(Fixtures.WinRangeId)))
    assert(
      result.isLeft,
      s"rows of run $otherRun were loaded under the provenance of ${Fixtures.RunId}"
    )
    val detail = result.left.toOption.get.detail
    assert(detail.contains(otherRun) && detail.contains(Fixtures.RunId), detail)
    assert(detail.contains("another run"), detail)
    assert(client.size(analyticsTable) == 0 && client.putCalls.get == 0)
  }

  test("a table reference whose path names no run is refused, and a run-scoped copy loads") {
    // Human decision 14 (Phase 7): only the Spark layout is expected, and every path it writes is
    // run scoped, so a reference with no `run=` segment cannot be shown to belong to this run.
    val unscoped = table(
      "adv-no-run-segment",
      OutputTable.ResearcherMetrics,
      Some(Fixtures.WinRangeId),
      Vector(jsonOf(Fixtures.metrics)),
      runSegment = None
    )
    assert(!unscoped.uri.contains("run="), "the fixture path must carry no run segment")
    val client = new FakeDynamoDbClient("recordKey", Some("windowId"))
    val result = new DynamoDbAnalyticsLoader(servingTable(client), rows, context())
      .load(dynamoManifest(Vector(unscoped), Vector(Fixtures.WinRangeId)))
    val error = result.left.getOrElse(fail("a reference that names no run was loaded"))
    assert(error.kind == StorageErrorKind.InvalidRequest)
    assert(error.detail.contains("names no producing run"), error.detail)
    assert(client.size(analyticsTable) == 0 && client.putCalls.get == 0)

    // POSITIVE CONTROL: the same row under a run-scoped path loads, so the refusal above is the
    // path and nothing else.
    val scoped = table(
      "adv-no-run-segment-control",
      OutputTable.ResearcherMetrics,
      Some(Fixtures.WinRangeId),
      Vector(jsonOf(Fixtures.metrics))
    )
    val report = new DynamoDbAnalyticsLoader(servingTable(client), rows, context())
      .load(dynamoManifest(Vector(scoped), Vector(Fixtures.WinRangeId)))
      .fold(e => fail(e.render), identity)
    assert(report.rowsWritten == 1L && report.rowsRejected == 0L)
  }

  test(
    "a graph manifest with an edge table of another run is refused by the Neptune loader and " +
      "the bulk writer before anything is written, and the same rows of this run load"
  ) {
    // Review finding M2: the Neptune loader and the bulk writer key their files, bulk manifest and
    // report by the context's source run, so another run's rows would be stored as this run's.
    // The node table belongs to this run and only the edge table to another: a guard that ran per
    // table, after the nodes were loaded, would leave this run's nodes written.
    val nodesRef = table("adv-m2-nodes", OutputTable.Nodes, None, nodeRows)
    val foreignEdges = table(
      "adv-m2-edges",
      OutputTable.Edges,
      Some(Fixtures.WinRangeId),
      Vector(jsonOf(Fixtures.graphEdge)),
      runSegment = Some(otherRun)
    )
    val mixed = neptuneManifest(Vector(nodesRef, foreignEdges))

    val client = new FakeNeptunedataClient
    val graph = new NeptuneGraphStore(graphName, client, Fixtures.LoadRunId)
    val loaderError = new NeptuneLoader(graph, rows, context())
      .load(mixed)
      .left
      .getOrElse(fail(s"the Neptune loader loaded rows of $otherRun as ${Fixtures.RunId}"))
    assert(loaderError.detail.contains(otherRun), loaderError.detail)
    assert(loaderError.detail.contains("another run"), loaderError.detail)
    assert(client.nodes.isEmpty, "this run's nodes were written before the foreign table refused")
    assert(client.edges.isEmpty, "another run's edges were written")

    val s3 = new FakeS3Client
    val writerError = new NeptuneBulkLoadWriter(new S3ObjectStore(s3), rows, graphBucket, context())
      .generateAndStore(mixed)
      .left
      .getOrElse(fail(s"the bulk writer stored rows of $otherRun under ${Fixtures.RunId}"))
    assert(writerError.detail.contains(otherRun), writerError.detail)
    assert(writerError.detail.contains("another run"), writerError.detail)
    assert(s3.count(graphBucket, "") == 0, "a bulk-load file or manifest was written")

    // POSITIVE CONTROL: the same edge rows under this run's path load through both, so the two
    // refusals above are the run segment and nothing else.
    val ownEdges = table(
      "adv-m2-edges-control",
      OutputTable.Edges,
      Some(Fixtures.WinRangeId),
      Vector(jsonOf(Fixtures.graphEdge))
    )
    val own = neptuneManifest(Vector(nodesRef, ownEdges))
    val report = new NeptuneLoader(graph, rows, context())
      .load(own)
      .fold(e => fail(e.render), identity)
    withClue(report.rejections.map(_.detail).mkString(" | ")) {
      assert(report.rowsRejected == 0L && report.rowsWritten == 3L)
    }
    assert(client.nodes.size == 2 && client.edges.size == 1)
    val generated = new NeptuneBulkLoadWriter(new S3ObjectStore(s3), rows, graphBucket, context())
      .generateAndStore(own)
      .fold(e => fail(e.render), identity)
    assert(generated.report.rowsRejected == 0L)
    assert(s3.count(graphBucket, "") > 0)
  }

  test(
    "a graph manifest produced by another run is refused even when every path matches the context"
  ) {
    // The other half of the run-scope guard: a context built to read `otherRun` and paths that all
    // name `otherRun` still do not load a manifest whose provenance names `Fixtures.RunId`, or the
    // report would attribute the manifest's sources to the wrong run.
    val nodesRef = table("adv-m2-manifest-nodes", OutputTable.Nodes, None, nodeRows, Some(otherRun))
    val manifest = neptuneManifest(Vector(nodesRef))
    val client = new FakeNeptunedataClient
    val graph = new NeptuneGraphStore(graphName, client, Fixtures.LoadRunId)
    val error = new NeptuneLoader(graph, rows, context(sourceRunId = otherRun))
      .load(manifest)
      .left
      .getOrElse(fail("a manifest of another run was loaded"))
    assert(error.detail.contains("the manifest was produced by the run"), error.detail)
    assert(client.nodes.isEmpty)
    val s3 = new FakeS3Client
    val writerError =
      new NeptuneBulkLoadWriter(new S3ObjectStore(s3), rows, graphBucket, context(otherRun))
        .generateAndStore(manifest)
        .left
        .getOrElse(fail("the bulk writer stored a manifest of another run"))
    assert(writerError.detail.contains("the manifest was produced by the run"), writerError.detail)
    assert(s3.count(graphBucket, "") == 0)
  }

  test("two windows of one subject cannot collide on one serving key without being reported") {
    // RESEARCHER_METRICS rows carry no windowId field, so the sort key comes from the reference.
    // A reference with no window therefore maps every window of one researcher onto one key.
    val first = jsonOf(Fixtures.metrics)
    val second = jsonOf(Fixtures.metrics.copy(windowStartYear = 2024, windowEndYear = 2024))
    assert(!first.value.contains("windowId"))
    val ref =
      table("adv-window-collision", OutputTable.ResearcherMetrics, None, Vector(first, second))
    val client = new FakeDynamoDbClient("recordKey", Some("windowId"))
    val report = new DynamoDbAnalyticsLoader(servingTable(client), rows, context())
      .load(dynamoManifest(Vector(ref), Vector(Fixtures.WinRangeId)))
      .fold(e => fail(e.render), identity)
    assert(report.rowsRead == 2L)
    // Whatever the loader decides, it must not report success while losing a row: either it refuses
    // the second row or it counts a conflict, and the stored item is never overwritten.
    assert(report.rowsRejected + report.results.map(_.outcomes.conflict).sum >= 1L)
    assert(client.size(analyticsTable) == 1)
    val stored = client.items(analyticsTable).head
    assert(
      ujson.write(
        scholarchain.core.json.Json
          .canonicalize(DynamoItems.fromAttribute(stored(DynamoItems.RecordAttribute)).get)
      ) == ujson.write(scholarchain.core.json.Json.canonicalize(first)),
      "the first item was overwritten by the colliding row"
    )
  }

  // ---- the semantic tier -------------------------------------------------------------------------

  test("duplicate vector keys in one batch are refused and nothing is written twice") {
    val s3 = new FakeS3Client
    val objectStore = new S3ObjectStore(s3)
    val client = new FakeS3VectorsClient
    val vectors = new S3VectorsStore(vectorBucket, client, objectStore, "scholarchain-graph")
    val record = S3VectorsLoader
      .recordOf(Fixtures.semanticSummary, summariesBucket, Fixtures.sparkProv)
      .fold(detail => fail(detail), identity)
      .copy(embedding = Some(Vector(0.1, 0.2, 0.3)), embeddingModelId = Some("embed-test-v1"))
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
          .fold(detail => fail(detail), identity)
      )
      .fold(e => fail(e.render), identity)
    val result = vectors.upsert(index, Vector(record, record)).fold(e => fail(e.render), identity)
    assert(result.rejected.size == 1, s"rejected: ${result.rejected.map(_.detail).mkString(" | ")}")
    assert(result.outcomes.total + result.rejected.size.toLong == 2L)
    assert(client.vectorCount(vectorBucket, index.wire) == 1)
  }

  test("a vector batch over its bound is an invalid request and nothing is sent") {
    val s3 = new FakeS3Client
    val objectStore = new S3ObjectStore(s3)
    val client = new FakeS3VectorsClient
    val vectors = new S3VectorsStore(vectorBucket, client, objectStore, "scholarchain-graph")
    val record = S3VectorsLoader
      .recordOf(Fixtures.semanticSummary, summariesBucket, Fixtures.sparkProv)
      .fold(detail => fail(detail), identity)
    val oversize = (0 to VectorRecord.MaxBatchRecords).toVector.map(i =>
      record.copy(vectorKey =
        StableIds.unsafe(
          StableIds.profileId(
            Fixtures.ResearcherA,
            "v1",
            "researcher-profile",
            Some(i),
            Fixtures.semanticSummary.textHash
          )
        )
      )
    )
    assert(oversize.size == VectorRecord.MaxBatchRecords + 1)
    val error = vectors
      .upsert(VectorIndexName.ResearcherProfileV1, oversize)
      .left
      .getOrElse(fail("an oversize batch was accepted"))
    assert(error.kind == StorageErrorKind.InvalidRequest)
    assert(client.vectorCount(vectorBucket, VectorIndexName.ResearcherProfileV1.wire) == 0)
  }

  test("a graph upsert over its bound is an invalid request and nothing is sent") {
    val client = new FakeNeptunedataClient
    val graph = new NeptuneGraphStore(graphName, client, Fixtures.LoadRunId)
    val nodes = (0 to GraphStorePort.MaxUpsertBatch).toVector.map(i =>
      Fixtures.node.copy(
        nodeId = StableIds.unsafe(
          StableIds.scholarChainResearcherId(Fixtures.IdentityPolicy, s"person:n$i")
        ),
        label = s"Node $i"
      )
    )
    val error = graph.upsertNodes(nodes).left.getOrElse(fail("an oversize batch was accepted"))
    assert(error.kind == StorageErrorKind.InvalidRequest)
    assert(client.nodes.isEmpty)
  }

  test("a summary that cannot produce valid metadata is refused with its reason, never guessed") {
    // A collaboration path with no hop count under any name the consumer reads: the producer emits
    // one for a pair in different components, and VectorMetadata requires a positive pathLength.
    val pathId = StableIds.unsafe(
      StableIds.pathId(
        Fixtures.WinRangeId,
        Fixtures.GraphPolicy,
        CanonicalPair.of(Fixtures.ResearcherA, Fixtures.ResearcherB).fold(e => fail(e), identity),
        6
      )
    )
    val summary = Fixtures.ok(
      SemanticSummary.create(
        SummaryKind.CollaborationPath,
        pathId,
        Some(Fixtures.winRange),
        Fixtures.IdentityPolicy,
        Fixtures.GraphPolicy,
        "In 2024-2025 the two researchers are in different connected components.",
        Map(
          "researcherA" -> Fixtures.ResearcherA,
          "researcherB" -> Fixtures.ResearcherB,
          "status" -> "DIFFERENT_COMPONENTS",
          "maxHops" -> "6"
        ),
        Vector(Fixtures.ResearcherA, Fixtures.ResearcherB),
        "summary-v1",
        Fixtures.sparkProv
      )
    )
    val refusal = S3VectorsLoader
      .recordOf(summary, summariesBucket, Fixtures.sparkProv)
      .left
      .getOrElse(fail("a path summary with no length produced metadata anyway"))
    assert(refusal.contains("pathLength"), refusal)

    // And the refusal is reported by the load rather than dropped. The manifest declares the
    // producer's current filterable list (`GraphExport.VectorFilterableMetadata`, human decision
    // 12), so the only refusal in this load is the summary's own.
    val ref = table(
      "adv-summary",
      OutputTable.SemanticSummaries,
      Some(Fixtures.WinRangeId),
      Vector(jsonOf(summary))
    )
    val s3 = new FakeS3Client
    val objectStore = new S3ObjectStore(s3)
    val vectors =
      new S3VectorsStore(vectorBucket, new FakeS3VectorsClient, objectStore, "scholarchain-graph")
    val prepared = new S3VectorsLoader(objectStore, vectors, rows, summariesBucket, context())
      .prepare(vectorManifest(Vector("kind"), Vector(ref)))
      .fold(e => fail(e.render), identity)
    assert(prepared.records.isEmpty)
    assert(prepared.report.rowsRejected == 1L)
    assert(prepared.report.rejections.head.detail.contains("pathLength"))
  }

  test(
    "a vector manifest declaring the retired three-name filterable list is refused before any " +
      "text or vector is written"
  ) {
    // Human decision 12 (Phase 7): no index keeps `identityPolicyVersion` or `graphPolicyVersion`
    // filterable, so a manifest promising either is filterable in name only and is refused.
    val ref = table(
      "adv-retired-filterable",
      OutputTable.SemanticSummaries,
      Some(Fixtures.WinRangeId),
      Vector(jsonOf(Fixtures.semanticSummary))
    )
    val s3 = new FakeS3Client
    val objectStore = new S3ObjectStore(s3)
    val vectorsClient = new FakeS3VectorsClient
    val vectors = new S3VectorsStore(vectorBucket, vectorsClient, objectStore, "scholarchain-graph")
    val loader = new S3VectorsLoader(objectStore, vectors, rows, summariesBucket, context())

    val error = loader
      .prepare(vectorManifest(retiredFilterableList, Vector(ref)))
      .left
      .getOrElse(fail("the retired filterable list was accepted"))
    assert(error.kind == StorageErrorKind.InvalidRequest)
    assert(error.detail.contains("does not keep filterable"), error.detail)
    assert(error.detail.contains("identityPolicyVersion"), error.detail)
    assert(error.detail.contains("graphPolicyVersion"), error.detail)
    assert(!error.detail.contains("kind (as"), s"'kind' is honoured and was named: ${error.detail}")
    assert(vectorsClient.putCalls.get == 0, "a vector put was sent")
    assert(vectorsClient.createCalls.get == 0, "an index was created")
    assert(s3.count(summariesBucket, "") == 0, "a summary text was written")

    // Each retired name is refused on its own, not only in combination.
    Vector("identityPolicyVersion", "graphPolicyVersion").foreach { name =>
      val alone = loader
        .prepare(vectorManifest(Vector("kind", name), Vector(ref)))
        .left
        .getOrElse(fail(s"a manifest declaring '$name' filterable was accepted"))
      assert(alone.detail.contains(name), alone.detail)
    }
    // A name the consumer writes no metadata key for is refused too.
    val unknown = loader
      .prepare(vectorManifest(Vector("kind", "venue"), Vector(ref)))
      .left
      .getOrElse(fail("a manifest declaring an untranslated name was accepted"))
    assert(unknown.detail.contains("venue") && unknown.detail.contains("select nothing"))
    assert(vectorsClient.putCalls.get == 0 && s3.count(summariesBucket, "") == 0)

    // POSITIVE CONTROL: the producer's current list prepares the same row, and translates `kind`
    // into the field the codec writes.
    val prepared = loader
      .prepare(vectorManifest(Vector("kind"), Vector(ref)))
      .fold(e => fail(e.render), identity)
    assert(prepared.records.size == 1 && prepared.report.rowsRejected == 0L)
    assert(prepared.filterFields == Vector(VectorFilterField.DocumentType))
  }

  // ---- conditional writes ------------------------------------------------------------------------

  test("a conditional write over different content is a conflict and overwrites nothing") {
    val client = new FakeDynamoDbClient("recordKey", Some("windowId"))
    val serving = servingTable(client)
    val provenance = context()
      .provenanceFor(LoadContext.DynamoDbTransformation, Fixtures.sparkProv.sources)
      .fold(e => fail(e.render), identity)
    def put(record: ujson.Obj): IdempotencyOutcome = {
      val (item, key, window) = serving
        .itemOf(
          OutputTable.ResearcherMetrics,
          Some(Fixtures.WinRangeId),
          record,
          Fixtures.IdentityPolicy,
          Fixtures.GraphPolicy,
          Fixtures.LoadRunId,
          provenance
        )
        .fold(e => fail(e.render), identity)
      serving.putIfAbsent(item, key, window).fold(e => fail(e.render), identity)
    }
    val original = jsonOf(Fixtures.metrics)
    val changed =
      jsonOf(Fixtures.metrics.copy(publicationCount = 99L, totalCoauthorOccurrences = 99L))
    assert(put(original) == IdempotencyOutcome.Inserted)
    assert(put(original) == IdempotencyOutcome.Unchanged)
    assert(put(changed) == IdempotencyOutcome.Conflict)
    assert(client.size(analyticsTable) == 1)
    val stored = DynamoItems
      .fromAttribute(client.items(analyticsTable).head(DynamoItems.RecordAttribute))
      .get
    assert(
      ujson.write(scholarchain.core.json.Json.canonicalize(stored)) ==
        ujson.write(scholarchain.core.json.Json.canonicalize(original))
    )
  }

  test("an artifact registration cannot be replaced by a different content hash under one key") {
    val dynamo = new FakeDynamoDbClient()
    val registry = new DynamoArtifactRegistryStore(registryTable, dynamo)
    val item = ArtifactRegistry(
      ArtifactRegistry.family.current,
      ArtifactKind.OutputTable,
      curatedBucket,
      "curated/v1/researcher-metrics/part-00000.jsonl",
      "sha256:" + "a" * 64,
      None,
      128L,
      Some(OutputTable.ResearcherMetrics.recordType),
      Some(1L),
      Fixtures.RunId,
      "2026-11-10T00:00:00Z",
      Fixtures.sparkProv
    )
    def write(value: ArtifactRegistry): IdempotencyOutcome =
      registry.write(value, WriteCondition.IfAbsent).fold(e => fail(e.render), _.outcome)
    assert(write(item) == IdempotencyOutcome.Inserted)
    assert(write(item) == IdempotencyOutcome.Unchanged)
    val outcome = write(item.copy(sizeBytes = 999L))
    assert(outcome == IdempotencyOutcome.Conflict, s"outcome was $outcome")
    val stored = registry
      .byPointer(ObjectPointer(item.bucket, item.objectKey, item.contentHash))
      .fold(e => fail(e.render), identity)
      .getOrElse(fail("the registration disappeared"))
    assert(stored.sizeBytes == 128L, "a conflicting registration replaced the stored one")
  }

  // ---- missing and malformed manifests -----------------------------------------------------------

  /** A paper summary exactly as `SemanticSummaries.works` renders one, with the given facts. */
  private def paperSummary(facts: Map[String, String]): SemanticSummary = Fixtures.ok(
    SemanticSummary.create(
      SummaryKind.Work,
      Fixtures.Work1,
      None,
      Fixtures.IdentityPolicy,
      Fixtures.GraphPolicy,
      "Work dblp:conf/example/CarberryE24: \"T\", year 2024, venue id none, 3 author mentions.",
      facts,
      Vector(Fixtures.Work1),
      "summary-v1",
      Fixtures.sparkProv
    )
  )

  test("a paper summary with no publication year is refused loudly, never windowed by a guess") {
    // The producer renders a missing year as the text "no year" (SemanticSummaries.works), and
    // VectorMetadata requires a window for every paper-abstract record. Such a paper therefore has
    // no valid vector metadata: the refusal must name the field, so the gap is visible in a report
    // rather than being papered over with an invented year.
    val refusal = S3VectorsLoader
      .recordOf(
        paperSummary(
          Map(
            "workId" -> Fixtures.Work1,
            "title" -> "T",
            "year" -> "no year",
            "authorMentions" -> "3"
          )
        ),
        summariesBucket,
        Fixtures.sparkProv
      )
      .left
      .getOrElse(fail("a paper with no year produced a window anyway"))
    assert(refusal.contains("windowStartYear") || refusal.contains("windowEndYear"), refusal)
  }

  // REGRESSION GUARD FOR STEP (f) DEFECT 6. Found 2026-11-10 (report 04), when this test failed
  // with "the summary was refused: metadata.venueId [MALFORMED_ID]: is not a valid venue ID:
  // 'none'": `SemanticSummaries.works` renders an absent venue as the sentinel "none", and
  // `S3VectorsLoader.recordOf` copied it into the validated venue-id field, so every paper without
  // a venue was refused. Repaired consumer-side by storage-engineer in the step (f) repair (report
  // 05); human decision 13 then narrowed the repair to the sentinel only, which the next test
  // guards. The expectation is unchanged.
  test(
    "a paper summary whose venue is the producer's absent-value sentinel is loaded without a " +
      "fabricated venue id"
  ) {
    val summary = paperSummary(
      Map("workId" -> Fixtures.Work1, "title" -> "T", "year" -> "2024", "venueId" -> "none")
    )
    val record = S3VectorsLoader
      .recordOf(summary, summariesBucket, Fixtures.sparkProv)
      .fold(detail => fail(s"the summary was refused: $detail"), identity)
    assert(record.metadata.venueId.isEmpty, "the sentinel 'none' became a filterable venue id")
    assert(record.metadata.windowStartYear == Some(2024))
  }

  test(
    "a paper summary whose venue fact is neither a venue id nor the sentinel is refused and " +
      "counted, never loaded without its venue"
  ) {
    // Human decision 13 (Phase 7), sentinel only: dropping a malformed identifier silently would
    // load the paper with a filter field missing and no counter saying so (review finding F3).
    val malformed = Vector("None", "", "venue:", "dblp:conf/example")
    malformed.foreach { value =>
      val refusal = S3VectorsLoader
        .recordOf(
          paperSummary(
            Map("workId" -> Fixtures.Work1, "title" -> "T", "year" -> "2024", "venueId" -> value)
          ),
          summariesBucket,
          Fixtures.sparkProv
        )
        .left
        .getOrElse(fail(s"the venue fact '$value' was accepted"))
      assert(refusal.contains("venueId"), s"'$value': $refusal")
    }

    // Through the load: the refusal is counted, no text object is written for it, and the valid
    // paper beside it still prepares.
    val bad = paperSummary(
      Map("workId" -> Fixtures.Work1, "title" -> "T", "year" -> "2024", "venueId" -> "None")
    )
    val ref = table(
      "adv-malformed-venue",
      OutputTable.SemanticSummaries,
      Some(Fixtures.WinRangeId),
      Vector(jsonOf(bad), jsonOf(Fixtures.semanticSummary))
    )
    val s3 = new FakeS3Client
    val objectStore = new S3ObjectStore(s3)
    val vectors =
      new S3VectorsStore(vectorBucket, new FakeS3VectorsClient, objectStore, "scholarchain-graph")
    val prepared = new S3VectorsLoader(objectStore, vectors, rows, summariesBucket, context())
      .prepare(vectorManifest(Vector("kind"), Vector(ref)))
      .fold(e => fail(e.render), identity)
    assert(prepared.report.rowsRead == 2L)
    assert(prepared.report.rowsRejected == 1L, prepared.report.rejections.map(_.detail).toString)
    assert(prepared.report.rejections.head.recordId == Some(bad.summaryId))
    assert(prepared.report.rejections.head.detail.contains("venueId"))
    assert(prepared.records.map(_.vectorKey) == Vector(Fixtures.semanticSummary.summaryId))
    assert(s3.count(summariesBucket, "") == 1, "a text object was written for the refused paper")
  }

  test("a load-manifest directory that does not exist is reported, not treated as empty") {
    val error = LoadManifests
      .readAll(new java.io.File(root, "no-such-load-directory").getAbsolutePath)
      .left
      .getOrElse(fail("a missing directory loaded"))
    assert(error.kind == StorageErrorKind.NotFound)
  }

  test("a manifest file that does not decode into its manifest is reported with its name") {
    val directory = new java.io.File(root, "adv-broken-manifests")
    directory.mkdirs()
    LoadManifests.expectedFileNames.values.foreach { name =>
      java.nio.file.Files.write(
        new java.io.File(directory, name).toPath,
        "{\"schemaVersion\": 1}".getBytes(java.nio.charset.StandardCharsets.UTF_8)
      )
    }
    val error = LoadManifests
      .readAll(directory.getAbsolutePath)
      .left
      .getOrElse(fail("a malformed manifest set loaded"))
    assert(error.detail.contains("load-manifest.json"), error.detail)
  }
}
