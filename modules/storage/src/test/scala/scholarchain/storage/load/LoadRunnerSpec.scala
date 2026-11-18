package scholarchain.storage.load

import java.io.{ByteArrayOutputStream, PrintStream}
import java.nio.file.{Files, Path}
import java.util.concurrent.atomic.AtomicInteger

import scala.jdk.CollectionConverters.*

import org.scalatest.freespec.AnyFreeSpec
import org.scalatest.matchers.should.Matchers
import scholarchain.core.Fixtures
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.core.ports.*
import scholarchain.storage.StorageClock
import scholarchain.storage.fakes.{FakeDynamoDbClient, FakeS3Client, ParquetFixtures}
import scholarchain.storage.s3.S3ObjectStore
import software.amazon.awssdk.services.dynamodb.DynamoDbClient
import software.amazon.awssdk.services.dynamodb.model.{
  AttributeValue,
  DeleteItemRequest,
  PutItemRequest
}
import software.amazon.awssdk.services.s3.S3Client

/**
 * The operator load runner, against the in-memory SDK fakes only: no network, no AWS, no
 * credential. A real Parquet export is written by the test, so the runner reads it through its own
 * manifest and row-source code exactly as it will on the operator's machine.
 */
final class LoadRunnerSpec extends AnyFreeSpec with Matchers {

  private val Region = "us-east-2"
  private val Curated = "real-curated"
  private val Graph = "real-graph"
  private val Rag = "real-rag"
  private val VectorBucket = "real-vectors"
  private val Analytics = "real-analytics"
  private val Registry = "real-registry"

  private val baseEnv = Map(
    LoadEnv.Region -> Region,
    LoadEnv.CuratedBucket -> Curated,
    LoadEnv.GraphBucket -> Graph,
    LoadEnv.RagBucket -> Rag,
    LoadEnv.VectorBucket -> VectorBucket,
    LoadEnv.AnalyticsTable -> Analytics,
    LoadEnv.RegistryTable -> Registry
  )

  // ---- the export the runner reads ----------------------------------------------------------------

  private val root: Path = Files.createTempDirectory("sc-load-runner-spec")
  private val analyticsRoot = root.resolve("analytics/v1")

  private def jsonOf[A: upickle.default.ReadWriter](value: A): ujson.Obj =
    ujson.Obj.from(ujson.read(Json.encode(value).toOption.get).obj.toVector)

  private def table[A: upickle.default.ReadWriter](
      name: String,
      outputTable: OutputTable,
      windowId: Option[String],
      rows: Vector[A]
  ): OutputTableRef = {
    val directory = analyticsRoot.resolve(s"$name/run=${Fixtures.RunId}").toFile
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

  private val nodeB = Fixtures.node.copy(nodeId = Fixtures.ResearcherB, label = "Ada Example")
  private val nodesRef = table("node", OutputTable.Nodes, None, Vector(Fixtures.node, nodeB))
  private val edgesRef =
    table("edge", OutputTable.Edges, Some(Fixtures.WinRangeId), Vector(Fixtures.graphEdge))
  private val metricsRef = table(
    "researcher-metrics",
    OutputTable.ResearcherMetrics,
    Some(Fixtures.WinRangeId),
    Vector(Fixtures.metrics)
  )
  private val summariesRef = table(
    "semantic-summary",
    OutputTable.SemanticSummaries,
    Some(Fixtures.WinRangeId),
    Vector(Fixtures.semanticSummary)
  )

  private val manifestNames = Map(
    "analytics" -> "scholarchain-analytics",
    "curated" -> "scholarchain-curated",
    "vectors" -> "scholarchain-summaries"
  )

  private val manifestDirectory = analyticsRoot
    .resolve(s"_load/graph=${Fixtures.GraphPolicy}/run=${Fixtures.RunId}")

  private def writeManifest[A: upickle.default.ReadWriter](target: LoadTarget, value: A): Unit = {
    Files.createDirectories(manifestDirectory)
    val _ = Files.writeString(
      manifestDirectory.resolve(LoadManifests.fileNameOf(target)),
      Json.encode(value).toOption.get
    )
  }

  writeManifest(
    LoadTarget.Neptune,
    NeptuneLoadManifest(
      NeptuneLoadManifest.family.current,
      "scholarchain-graph",
      NeptuneLoadFormat.OpenCypherCsv,
      Fixtures.IdentityPolicy,
      Fixtures.GraphPolicy,
      Vector(Fixtures.WinRangeId),
      Vector(nodesRef, edgesRef),
      Fixtures.sparkProv
    )
  )
  writeManifest(
    LoadTarget.DynamoDb,
    DynamoDbLoadManifest(
      DynamoDbLoadManifest.family.current,
      manifestNames("analytics"),
      "recordKey",
      Some("windowId"),
      Fixtures.IdentityPolicy,
      Fixtures.GraphPolicy,
      Vector(Fixtures.WinRangeId),
      Vector(metricsRef),
      Fixtures.sparkProv
    )
  )
  writeManifest(
    LoadTarget.S3,
    S3LoadManifest(
      S3LoadManifest.family.current,
      manifestNames("curated"),
      "analytics/v1/",
      Fixtures.IdentityPolicy,
      Fixtures.GraphPolicy,
      Vector(Fixtures.WinRangeId),
      Vector(nodesRef, metricsRef),
      Fixtures.sparkProv
    )
  )
  writeManifest(
    LoadTarget.S3Vectors,
    S3VectorsLoadManifest(
      S3VectorsLoadManifest.family.current,
      manifestNames("vectors"),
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
  )

  // ---- harness --------------------------------------------------------------------------------------

  /** Hands out fakes and counts how often a client was asked for. */
  private final class FakeClients(val s3Fake: FakeS3Client, val dynamoFake: FakeDynamoDbClient)
      extends LoadClients {
    val asked = new AtomicInteger(0)
    def s3(region: String): S3Client = { asked.incrementAndGet(); s3Fake }
    def dynamoDb(region: String): DynamoDbClient = { asked.incrementAndGet(); dynamoFake }
    def close(): Unit = ()
  }

  private def serving = new FakeDynamoDbClient("recordKey", Some("windowId"))
  private def registryOnly = new FakeDynamoDbClient("pk", Some("sk"))

  private def options(stage: String, extra: String*): LoadOptions =
    LoadOptions
      .parse(
        Vector(
          "--stage",
          stage,
          "--load-run-id",
          Fixtures.LoadRunId,
          "--export-root",
          root.toString
        ) ++ extra
      ) match {
      case Right(LoadCommand.Run(parsed)) => parsed
      case other => fail(s"the arguments did not parse: $other")
    }

  private def runner(
      env: Map[String, String],
      clients: LoadClients
  ): LoadRunner =
    new LoadRunner(
      env,
      clients,
      StorageClock.stepping(java.time.Instant.parse("2026-11-17T12:00:00Z"), 1L),
      () => System.nanoTime(),
      _ => ()
    )

  private def count(result: RunResult, stage: String, kind: String, what: String): Long =
    result.report("counts")(stage)(kind)(what).num.toLong

  private def total(result: RunResult, what: String): Long =
    result.report("totals")(what).num.toLong

  private def status(result: RunResult): String = result.report("status").str

  private def manifestBytes(): Vector[Array[Byte]] =
    LoadTarget.values.toVector.map(t =>
      Files.readAllBytes(manifestDirectory.resolve(LoadManifests.fileNameOf(t)))
    )

  // ---- arguments ------------------------------------------------------------------------------------

  "the default is a dry run, and --execute is the only switch to real writes" in {
    options("dynamo").execute shouldBe false
    options("dynamo").mode shouldBe "DRY_RUN"
    options("dynamo", "--dry-run").execute shouldBe false
    options("dynamo", "--execute").execute shouldBe true
    LoadOptions
      .parse(
        Vector("--stage", "dynamo", "--load-run-id", Fixtures.LoadRunId, "--export-root", "x") ++
          Vector("--dry-run", "--execute")
      )
      .left
      .toOption
      .get should include("cannot be combined")
  }

  "the help text names the stages, the dry-run default and the missing vector canary" in {
    val help = LoadOptions.help
    LoadStage.values.foreach(stage => help should include(stage.wire))
    help should include("DRY RUN")
    help should include("NO vector part")
    help should include("--abort-after-errors")
    help should include("--rate-limit-per-second")
  }

  "bad arguments are refused without echoing a value" in {
    LoadOptions.parse(Vector("--stage", "delete-everything")).isLeft shouldBe true
    LoadOptions
      .parse(Vector("--stage", "canary", "--load-run-id", "not-a-run"))
      .left
      .toOption
      .get should not include "not-a-run"
    LoadOptions
      .parse(Vector("--stage", "dynamo", "--load-run-id", Fixtures.LoadRunId))
      .left
      .toOption
      .get should include("--export-root is required")
    LoadOptions.parse(Vector("--bogus")).isLeft shouldBe true
  }

  // ---- dry run --------------------------------------------------------------------------------------

  "a dry run writes nothing and builds no cloud client, for every stage" in {
    LoadStage.values.foreach { stage =>
      val clients = new FakeClients(new FakeS3Client, serving)
      val result = runner(baseEnv, clients).run(options(stage.wire))
      withClue(s"${stage.wire}: ${result.text}") {
        status(result) shouldBe "COMPLETE"
        result.report("mode").str shouldBe "DRY_RUN"
        result.report("putMeansWouldWrite").bool shouldBe true
        total(result, "PUT") should be > 0L
      }
      clients.asked.get shouldBe 0
      clients.s3Fake.putCalls.get shouldBe 0
      clients.s3Fake.headCalls.get shouldBe 0
      clients.dynamoFake.putCalls.get shouldBe 0
      clients.dynamoFake.getCalls.get shouldBe 0
      clients.s3Fake.keys shouldBe empty
    }
  }

  "a run without --execute never asks for a client, and with --execute it does" in {
    val dry = new FakeClients(new FakeS3Client, serving)
    val _ = runner(baseEnv, dry).run(options("canary"))
    dry.asked.get shouldBe 0

    val live = new FakeClients(new FakeS3Client, serving)
    val result = runner(baseEnv, live).run(options("canary", "--execute"))
    status(result) shouldBe "COMPLETE"
    result.report("mode").str shouldBe "EXECUTE"
    live.asked.get should be > 0
    live.s3Fake.putCalls.get shouldBe 1
  }

  // ---- canary ---------------------------------------------------------------------------------------

  "the canary is one object and one item with a read-back, and nothing else" in {
    val clients = new FakeClients(new FakeS3Client, serving)
    val result = runner(baseEnv, clients).run(options("canary", "--execute"))
    withClue(result.text) {
      status(result) shouldBe "COMPLETE"
      count(result, "canary", "S3_OBJECT", "PUT") shouldBe 1L
      count(result, "canary", "DYNAMO_ITEM", "PUT") shouldBe 1L
      total(result, "ERROR") shouldBe 0L
    }
    clients.s3Fake.keys shouldBe Vector(
      Curated -> s"reports/v1/load/canary/run=${Fixtures.LoadRunId}/canary.json"
    )
    clients.s3Fake.putCalls.get shouldBe 1
    clients.s3Fake.listCalls.get shouldBe 0
    val items = clients.dynamoFake.items(Analytics)
    items.size shouldBe 1
    items.head("recordKey").s shouldBe s"CANARY#${Fixtures.LoadRunId}"
    items.head("windowId").s shouldBe "all"
    items.head("loadRunId").s shouldBe Fixtures.LoadRunId
    clients.dynamoFake.putCalls.get shouldBe 1
    clients.dynamoFake.getCalls.get should be >= 1

    val notes = result.report("notes").arr.map(_.str).mkString(" ")
    notes should include("no vector part")
    val stored = new S3ObjectStore(clients.s3Fake)
      .get(
        ObjectRef(Curated, s"reports/v1/load/canary/run=${Fixtures.LoadRunId}/canary.json"),
        None
      )
      .toOption
      .get
    stored.provenance.pipelineRunId shouldBe Fixtures.LoadRunId
    stored.provenance.transformationId shouldBe LoadRunner.CanaryTransformation
    stored.provenance.sources.head.datasetId shouldBe LoadRunner.CanaryDatasetId
  }

  "the canary needs no export" in {
    val result = runner(baseEnv, new FakeClients(new FakeS3Client, serving))
      .run(
        LoadOptions
          .parse(Vector("--stage", "canary", "--load-run-id", Fixtures.LoadRunId))
          .toOption
          .collect { case LoadCommand.Run(o) => o }
          .get
      )
    status(result) shouldBe "COMPLETE"
  }

  "a rerun is UNCHANGED everywhere" in {
    val s3 = new FakeS3Client
    val dynamo = serving
    val first = runner(baseEnv, new FakeClients(s3, dynamo)).run(options("canary", "--execute"))
    count(first, "canary", "S3_OBJECT", "PUT") shouldBe 1L
    val second = runner(baseEnv, new FakeClients(s3, dynamo)).run(options("canary", "--execute"))
    count(second, "canary", "S3_OBJECT", "PUT") shouldBe 0L
    count(second, "canary", "S3_OBJECT", "UNCHANGED") shouldBe 1L
    count(second, "canary", "DYNAMO_ITEM", "UNCHANGED") shouldBe 1L
    status(second) shouldBe "COMPLETE"
    dynamo.size(Analytics) shouldBe 1
  }

  "a CONFLICT is left alone and reported, in object storage and in the table" in {
    val s3 = new FakeS3Client
    val dynamo = serving
    val key = s"reports/v1/load/canary/run=${Fixtures.LoadRunId}/canary.json"
    val foreign = ObjectContent.utf8("someone else wrote this").toOption.get
    new S3ObjectStore(s3)
      .put(
        ObjectPutRequest(ObjectRef(Curated, key), foreign, "text/plain", Fixtures.sparkProv, false)
      )
      .toOption
      .get
    val foreignItem = Map(
      "recordKey" -> AttributeValue.fromS(s"CANARY#${Fixtures.LoadRunId}"),
      "windowId" -> AttributeValue.fromS("all"),
      "contentHash" -> AttributeValue.fromS("sha256:" + "0" * 64)
    )
    dynamo.putItem(
      PutItemRequest.builder.tableName(Analytics).item(foreignItem.asJava).build
    )

    val result = runner(baseEnv, new FakeClients(s3, dynamo)).run(options("canary", "--execute"))
    count(result, "canary", "S3_OBJECT", "CONFLICT") shouldBe 1L
    count(result, "canary", "DYNAMO_ITEM", "CONFLICT") shouldBe 1L
    count(result, "canary", "S3_OBJECT", "PUT") shouldBe 0L
    status(result) shouldBe "COMPLETE_WITH_ISSUES"
    result.exitCode shouldBe 1
    new S3ObjectStore(s3).get(ObjectRef(Curated, key), None).toOption.get.content.utf8 shouldBe
      "someone else wrote this"
    dynamo.items(Analytics).head("contentHash").s shouldBe "sha256:" + "0" * 64
    dynamo.size(Analytics) shouldBe 1
  }

  // ---- stages ---------------------------------------------------------------------------------------

  "the dynamo stage writes the serving items, and a rerun is UNCHANGED" in {
    val dynamo = serving
    val first = runner(baseEnv, new FakeClients(new FakeS3Client, dynamo))
      .run(options("dynamo", "--execute"))
    withClue(first.text) {
      status(first) shouldBe "COMPLETE"
      count(first, "dynamo", "RESEARCHER_METRICS", "PUT") shouldBe 1L
      count(first, "dynamo", "RESEARCHER_METRICS", "rowsRead") shouldBe 1L
    }
    dynamo.size(Analytics) shouldBe 1
    dynamo.items(Analytics).head("loadRunId").s shouldBe Fixtures.LoadRunId

    val second = runner(baseEnv, new FakeClients(new FakeS3Client, dynamo))
      .run(options("dynamo", "--execute"))
    count(second, "dynamo", "RESEARCHER_METRICS", "PUT") shouldBe 0L
    count(second, "dynamo", "RESEARCHER_METRICS", "UNCHANGED") shouldBe 1L
    dynamo.size(Analytics) shouldBe 1
  }

  "the s3 stage writes curated objects and registers them, and a rerun is UNCHANGED" in {
    val s3 = new FakeS3Client
    val registry = registryOnly
    val first = runner(baseEnv, new FakeClients(s3, registry)).run(options("s3", "--execute"))
    withClue(first.text) {
      status(first) shouldBe "COMPLETE"
      count(first, "s3", "NODES", "PUT") shouldBe 2L
      count(first, "s3", "RESEARCHER_METRICS", "PUT") shouldBe 1L
      count(first, "s3", "REGISTRY", "PUT") shouldBe 2L
    }
    s3.keys.map(_._1).distinct shouldBe Vector(Curated)
    registry.size(Registry) shouldBe 2

    val second = runner(baseEnv, new FakeClients(s3, registry)).run(options("s3", "--execute"))
    count(second, "s3", "NODES", "PUT") shouldBe 0L
    count(second, "s3", "NODES", "UNCHANGED") shouldBe 2L
    count(second, "s3", "REGISTRY", "UNCHANGED") shouldBe 2L
    total(second, "ERROR") shouldBe 0L
  }

  "the neptune-csv stage writes only objects into the graph bucket, and a rerun is UNCHANGED" in {
    val s3 = new FakeS3Client
    val first = runner(baseEnv, new FakeClients(s3, registryOnly))
      .run(options("neptune-csv", "--execute"))
    withClue(first.text) {
      status(first) shouldBe "COMPLETE"
      count(first, "neptune-csv", "FILE_SET", "PUT") shouldBe 2L
    }
    s3.keys.map(_._1).distinct shouldBe Vector(Graph)
    val second = runner(baseEnv, new FakeClients(s3, registryOnly))
      .run(options("neptune-csv", "--execute"))
    count(second, "neptune-csv", "FILE_SET", "PUT") shouldBe 0L
    count(second, "neptune-csv", "FILE_SET", "UNCHANGED") shouldBe 2L
  }

  "the vectors-text stage writes text objects into the rag bucket and prepares records only" in {
    val s3 = new FakeS3Client
    val first = runner(baseEnv, new FakeClients(s3, registryOnly))
      .run(options("vectors-text", "--execute"))
    withClue(first.text) {
      status(first) shouldBe "COMPLETE"
      count(first, "vectors-text", "SEMANTIC_SUMMARIES", "PUT") shouldBe 1L
    }
    s3.keys.map(_._1).distinct shouldBe Vector(Rag)
    s3.keys.head._2 should startWith("semantic-context/v1/")
    first.report("notes").arr.map(_.str).mkString(" ") should include(
      "no embedding was created and no vector or index was written"
    )
    val second = runner(baseEnv, new FakeClients(s3, registryOnly))
      .run(options("vectors-text", "--execute"))
    count(second, "vectors-text", "SEMANTIC_SUMMARIES", "UNCHANGED") shouldBe 1L
    count(second, "vectors-text", "SEMANTIC_SUMMARIES", "PUT") shouldBe 0L
  }

  // ---- overrides --------------------------------------------------------------------------------------

  "overrides are applied in memory, recorded, and never touch the manifests on disk" in {
    val before = manifestBytes()
    val dynamo = serving
    val result = runner(baseEnv, new FakeClients(new FakeS3Client, dynamo))
      .run(options("dynamo", "--execute"))
    val applied = result.report("overrides").arr.toVector
    applied.size shouldBe 1
    applied.head("manifest").str shouldBe "DYNAMODB"
    applied.head("field").str shouldBe "tableName"
    applied.head("manifestValue").str shouldBe manifestNames("analytics")
    applied.head("appliedValue").str shouldBe Analytics
    applied.head("source").str shouldBe s"env ${LoadEnv.AnalyticsTable}"
    dynamo.size(Analytics) shouldBe 1
    dynamo.size(manifestNames("analytics")) shouldBe 0

    val s3Result = runner(baseEnv, new FakeClients(new FakeS3Client, registryOnly))
      .run(options("s3"))
    s3Result.report("overrides").arr.head("appliedValue").str shouldBe Curated

    manifestBytes().zip(before).foreach((now, was) => now.toSeq shouldBe was.toSeq)
  }

  "the manifest's dimension 1024 drives nothing: it is replaced by the model's 256 and recorded" in {
    val result = runner(baseEnv, new FakeClients(new FakeS3Client, registryOnly))
      .run(options("vectors-text"))
    status(result) shouldBe "COMPLETE"
    val dimension = result.report("overrides").arr.find(_("field").str == "dimension").get
    dimension("manifestValue").str shouldBe "1024"
    dimension("appliedValue").str shouldBe "256"
    result.report("notes").arr.map(_.str).mkString(" ") should include(
      s"${LoadSettings.ExpectedEmbeddingLabel}, dimension 256"
    )
  }

  "the vectors-text stage refuses a model label or dimension that disagrees" in {
    val labelClients = new FakeClients(new FakeS3Client, registryOnly)
    val wrongLabel = runner(
      baseEnv + (LoadEnv.VectorModelLabel -> "voyage-4-lite.v1-d1024"),
      labelClients
    ).run(options("vectors-text", "--execute"))
    status(wrongLabel) shouldBe "REFUSED"
    wrongLabel.report("refusal").str should include("vector model label")
    wrongLabel.exitCode shouldBe 2
    labelClients.asked.get shouldBe 0

    val wrongDimension = new FakeClients(new FakeS3Client, registryOnly)
    val refused = runner(baseEnv + (LoadEnv.VectorDimension -> "1024"), wrongDimension)
      .run(options("vectors-text", "--execute"))
    status(refused) shouldBe "REFUSED"
    refused.report("refusal").str should include("vector dimension")
    wrongDimension.s3Fake.putCalls.get shouldBe 0
    wrongDimension.asked.get shouldBe 0

    val explicit = runner(
      baseEnv ++ Map(
        LoadEnv.VectorModelLabel -> LoadSettings.ExpectedEmbeddingLabel,
        LoadEnv.VectorDimension -> "256"
      ),
      new FakeClients(new FakeS3Client, registryOnly)
    ).run(options("vectors-text"))
    status(explicit) shouldBe "COMPLETE"
  }

  "a stage whose name is not configured is refused and says which variable names it" in {
    val result =
      runner(baseEnv - LoadEnv.AnalyticsTable, new FakeClients(new FakeS3Client, serving))
        .run(options("dynamo"))
    status(result) shouldBe "REFUSED"
    result.report("refusal").str should include(LoadEnv.AnalyticsTable)
    val noRegion = runner(baseEnv - LoadEnv.Region, new FakeClients(new FakeS3Client, serving))
      .run(options("canary", "--execute"))
    status(noRegion) shouldBe "REFUSED"
  }

  "a bucket name that looks like an account or an endpoint is refused and not repeated" in {
    val result = runner(
      baseEnv + (LoadEnv.CuratedBucket -> "curated-123456789012"),
      new FakeClients(new FakeS3Client, serving)
    ).run(options("canary"))
    status(result) shouldBe "REFUSED"
    result.text should not include "123456789012"
  }

  // ---- limits ---------------------------------------------------------------------------------------

  "a run aborts after N errors and stops calling the service" in {
    val dynamo = serving
    dynamo.failNextPuts(100)
    val result = runner(baseEnv, new FakeClients(new FakeS3Client, dynamo))
      .run(
        options("dynamo", "--execute", "--abort-after-errors", "2", "--abort-after-throttles", "50")
      )
    status(result) shouldBe "ABORTED"
    result.exitCode shouldBe 4
    result.report("abortReason").str should include("2 errors")
    dynamo.putCalls.get shouldBe 2
    result.report("guard")("writeCallsAttempted").num.toInt shouldBe 2
    dynamo.size(Analytics) shouldBe 0
  }

  "a run aborts on a throttle streak" in {
    val dynamo = serving
    dynamo.failNextPuts(100)
    val result = runner(baseEnv, new FakeClients(new FakeS3Client, dynamo))
      .run(
        options(
          "dynamo",
          "--execute",
          "--abort-after-errors",
          "100",
          "--abort-after-throttles",
          "3"
        )
      )
    status(result) shouldBe "ABORTED"
    result.report("abortReason").str should include("3 throttles in a row")
    dynamo.putCalls.get shouldBe 3
  }

  "retries are capped by --max-attempts" in {
    val dynamo = serving
    dynamo.failNextPuts(100)
    val result = runner(baseEnv, new FakeClients(new FakeS3Client, dynamo))
      .run(
        options(
          "dynamo",
          "--execute",
          "--max-attempts",
          "1",
          "--abort-after-errors",
          "100",
          "--abort-after-throttles",
          "100"
        )
      )
    dynamo.putCalls.get shouldBe 1
    status(result) shouldBe "FAILED"
  }

  "an execute run whose row cap would truncate a curated object is refused before any write" in {
    val clients = new FakeClients(new FakeS3Client, registryOnly)
    val result =
      runner(baseEnv, clients).run(options("s3", "--execute", "--max-rows-per-table", "1"))
    status(result) shouldBe "REFUSED"
    result.report("refusal").str should include("would truncate NODES")
    clients.s3Fake.putCalls.get shouldBe 0
    clients.dynamoFake.putCalls.get shouldBe 0

    val dry = runner(baseEnv, new FakeClients(new FakeS3Client, registryOnly))
      .run(options("s3", "--max-rows-per-table", "1"))
    status(dry) shouldBe "COMPLETE"
    dry.report("notes").arr.map(_.str).mkString(" ") should include("row cap 1 truncates NODES(2)")
  }

  "the neptune-csv stage refuses a truncating row cap under --execute, before any client exists" in {
    val clients = new FakeClients(new FakeS3Client, registryOnly)
    val result = runner(baseEnv, clients)
      .run(options("neptune-csv", "--execute", "--max-rows-per-table", "1"))
    status(result) shouldBe "REFUSED"
    result.report("refusal").str should include("would truncate NODES")
    result.exitCode shouldBe 2
    clients.asked.get shouldBe 0
    clients.s3Fake.putCalls.get shouldBe 0
    clients.s3Fake.keys shouldBe empty
  }

  "every refusal under --execute happens before any client object is created" in {
    def refusedWith(
        env: Map[String, String],
        stage: String,
        extra: String*
    ): (RunResult, FakeClients) = {
      val clients = new FakeClients(new FakeS3Client, serving)
      val result = runner(env, clients).run(options(stage, ("--execute" +: extra)*))
      (result, clients)
    }
    val cases = Vector(
      "missing curated bucket" -> refusedWith(baseEnv - LoadEnv.CuratedBucket, "canary"),
      "missing analytics table" -> refusedWith(baseEnv - LoadEnv.AnalyticsTable, "dynamo"),
      "missing registry table" -> refusedWith(baseEnv - LoadEnv.RegistryTable, "s3"),
      "missing graph bucket" -> refusedWith(baseEnv - LoadEnv.GraphBucket, "neptune-csv"),
      "missing rag bucket" -> refusedWith(baseEnv - LoadEnv.RagBucket, "vectors-text"),
      "empty selection" -> refusedWith(baseEnv, "dynamo", "--tables", "NODES"),
      "s3 truncation" -> refusedWith(baseEnv, "s3", "--max-rows-per-table", "1")
    )
    cases.foreach { (name, outcome) =>
      val (result, clients) = outcome
      withClue(s"$name: ${result.text}") {
        status(result) should (be("REFUSED") or be("FAILED"))
        clients.asked.get shouldBe 0
        clients.s3Fake.putCalls.get shouldBe 0
        clients.dynamoFake.putCalls.get shouldBe 0
      }
    }
  }

  "the row cap bounds a row-keyed stage" in {
    val dynamo = serving
    val result = runner(baseEnv, new FakeClients(new FakeS3Client, dynamo))
      .run(options("dynamo", "--execute", "--max-rows-per-table", "1"))
    status(result) shouldBe "COMPLETE"
    count(result, "dynamo", "RESEARCHER_METRICS", "rowsRead") shouldBe 1L
  }

  "the table and window allow-lists select what is loaded" in {
    val only = runner(baseEnv, new FakeClients(new FakeS3Client, registryOnly))
      .run(options("s3", "--tables", "NODES"))
    only.report("counts")("s3").obj.keys.toSet shouldBe Set("NODES", "REGISTRY")

    val none = runner(baseEnv, new FakeClients(new FakeS3Client, registryOnly))
      .run(options("s3", "--windows", "yearly-1999"))
    status(none) shouldBe "COMPLETE"
    none.report("counts")("s3").obj.keys.toSet should not contain "RESEARCHER_METRICS"

    val empty = runner(baseEnv, new FakeClients(new FakeS3Client, registryOnly))
      .run(options("dynamo", "--tables", "NODES"))
    status(empty) shouldBe "REFUSED"
    LoadOptions
      .parse(
        Vector("--stage", "s3", "--load-run-id", Fixtures.LoadRunId, "--export-root", "x") ++
          Vector("--tables", "NOT_A_TABLE")
      )
      .isLeft shouldBe true
  }

  // ---- guards ---------------------------------------------------------------------------------------

  "the window allow-list keeps a matching window and refuses a run that selects nothing" in {
    val matching = runner(baseEnv, new FakeClients(new FakeS3Client, serving))
      .run(options("dynamo", "--execute", "--windows", Fixtures.WinRangeId))
    withClue(matching.text) {
      status(matching) shouldBe "COMPLETE"
      count(matching, "dynamo", "RESEARCHER_METRICS", "PUT") shouldBe 1L
    }
    val other = new FakeClients(new FakeS3Client, serving)
    val none = runner(baseEnv, other)
      .run(options("dynamo", "--execute", "--windows", "yearly-1999"))
    status(none) shouldBe "REFUSED"
    none.report("refusal").str should include("select no table")
    other.asked.get shouldBe 0
    other.dynamoFake.putCalls.get shouldBe 0
  }

  "the dynamo stage and the canary stamp the transformation and the source dataset" in {
    val dynamo = serving
    val _ = runner(baseEnv, new FakeClients(new FakeS3Client, dynamo))
      .run(options("dynamo", "--execute"))
    val item = dynamo.items(Analytics).head
    item("transformationId").s shouldBe LoadContext.DynamoDbTransformation
    item("sourceDatasetId").s should not be empty
    item("sourceDatasetVersion").s should not be empty

    val canaryDynamo = serving
    val _ = runner(baseEnv, new FakeClients(new FakeS3Client, canaryDynamo))
      .run(options("canary", "--execute"))
    val canary = canaryDynamo.items(Analytics).head
    canary("transformationId").s shouldBe LoadRunner.CanaryTransformation
    canary("sourceDatasetId").s shouldBe LoadRunner.CanaryDatasetId
    canary("sourceDatasetVersion").s shouldBe LoadRunner.CanaryDatasetVersion
  }

  "a HEAD that answers 403 stops the canary with a safe error naming the permission to check" in {
    val s3 = new FakeS3Client
    s3.forbidHeads = true
    val dynamo = serving
    val result = runner(baseEnv, new FakeClients(s3, dynamo)).run(options("canary", "--execute"))
    withClue(result.text) {
      status(result) should (be("FAILED") or be("ABORTED"))
      result.exitCode should (be(3) or be(4))
      result.text should include("s3:ListBucket")
      result.text should include("curated bucket")
      result.text should not include Curated
      result.text should not include Analytics
      result.clean shouldBe true
    }
    s3.putCalls.get shouldBe 0
    s3.keys shouldBe empty
    dynamo.putCalls.get shouldBe 0
    dynamo.size(Analytics) shouldBe 0
  }

  "the guarded DynamoDB client refuses an unconditional put and writes nothing" in {
    val inner = serving
    val guarded = new GuardedDynamoDbClient(inner, new RunGuard(5, 5), None)
    val item = Map(
      "recordKey" -> AttributeValue.fromS("k"),
      "windowId" -> AttributeValue.fromS("all")
    ).asJava
    val unconditional = PutItemRequest.builder.tableName(Analytics).item(item).build
    val refusal = the[LoadAbort] thrownBy guarded.putItem(unconditional)
    refusal.reason should not include Analytics
    inner.putCalls.get shouldBe 0
    inner.size(Analytics) shouldBe 0
    guarded.putAttempts shouldBe 0
  }

  "the guarded DynamoDB client refuses an overwrite-style condition and writes nothing" in {
    val inner = serving
    val guarded = new GuardedDynamoDbClient(inner, new RunGuard(5, 5), None)
    val item = Map(
      "recordKey" -> AttributeValue.fromS("k"),
      "windowId" -> AttributeValue.fromS("all")
    ).asJava
    Vector(
      "attribute_exists(recordKey)",
      "revision = :expected",
      "attribute_not_exists(recordKey) OR attribute_exists(recordKey)",
      "attribute_not_exists(recordKey); something",
      "   "
    ).foreach { condition =>
      val request =
        PutItemRequest.builder.tableName(Analytics).item(item).conditionExpression(condition).build
      withClue(condition) { an[LoadAbort] should be thrownBy guarded.putItem(request) }
    }
    inner.putCalls.get shouldBe 0
    inner.size(Analytics) shouldBe 0

    val allowed = PutItemRequest.builder
      .tableName(Analytics)
      .item(item)
      .conditionExpression("attribute_not_exists(recordKey)")
      .build
    guarded.putItem(allowed)
    inner.size(Analytics) shouldBe 1
    guarded.putAttempts shouldBe 1
  }

  "the guarded DynamoDB client exposes no delete" in {
    val guarded = new GuardedDynamoDbClient(serving, new RunGuard(5, 5), None)
    an[UnsupportedOperationException] should be thrownBy
      guarded.deleteItem(DeleteItemRequest.builder.tableName("t").build)
  }

  "the rate limiter spaces calls at the configured rate" in {
    var now = 0L
    var slept = Vector.empty[Long]
    val limiter = new RateLimiter(2, () => now, nanos => { slept :+= nanos; now += nanos })
    (1 to 4).foreach(_ => limiter.acquire())
    slept shouldBe Vector(500000000L, 500000000L, 500000000L)
  }

  "the refusing vector store refuses everything" in {
    val store = new RefusingVectorStore("some-bucket")
    store.describeIndex(VectorIndexName.ResearcherProfileV1).left.toOption.get.kind shouldBe
      StorageErrorKind.InvalidRequest
    store.upsert(VectorIndexName.ResearcherProfileV1, Vector.empty).isLeft shouldBe true
  }

  // ---- the report -------------------------------------------------------------------------------------

  "the report holds no secret-like text, even when the environment does" in {
    val hostile = baseEnv ++ Map(
      "AWS_ACCESS_KEY_ID" -> "AKIAABCDEFGHIJKLMNOP",
      "AWS_SECRET_ACCESS_KEY" -> "wJalrXUtnFEMI-K7MDENG-bPxRfiCYEXAMPLEKEY",
      "AWS_PROFILE" -> "operator-private-profile",
      "AWS_ACCOUNT" -> "210987654321"
    )
    LoadStage.values.foreach { stage =>
      val result =
        runner(hostile, new FakeClients(new FakeS3Client, serving)).run(options(stage.wire))
      result.clean shouldBe true
      LoadRunReport.violation(result.text) shouldBe None
      result.text should not include "AKIA"
      result.text should not include "operator-private-profile"
      result.text should not include "210987654321"
      result.text should not include "wJalrXUtnFEMI"
    }
  }

  "a report that does match a secret-like pattern is withheld" in {
    val (text, clean) = LoadRunReport.checked(
      ujson.Obj("loadRunId" -> Fixtures.LoadRunId, "leak" -> "AKIAABCDEFGHIJKLMNOP")
    )
    clean shouldBe false
    text should not include "AKIAABCDEFGHIJKLMNOP"
    text should include("REPORT_WITHHELD")
    LoadRunReport.violation("see https://example.invalid/x").isDefined shouldBe true
    LoadRunReport.violation("arn:aws:s3:::bucket").isDefined shouldBe true
    LoadRunReport.violation("run-7c0f1e2d-0101-4000-8000-000000000101") shouldBe None
  }

  // The pre-fix pattern: a bare 12-digit run, which also matched the fraction of a decimal number.
  private val OldAccountPattern = "(?<![0-9A-Za-z-])[0-9]{12}(?![0-9A-Za-z-])".r

  private def elapsedRunner(millis: Long): LoadRunner = {
    val ticks = new AtomicInteger(0)
    new LoadRunner(
      baseEnv,
      new FakeClients(new FakeS3Client, serving),
      StorageClock.stepping(java.time.Instant.parse("2026-11-17T12:00:00Z"), 1L),
      () => if (ticks.getAndIncrement() == 0) 0L else millis * 1000000L,
      _ => ()
    )
  }

  "a legitimate decimal report field no longer withholds the report, and an account stays caught" in {
    // 17 significant digits: a five-digit integer part and a twelve-digit fraction
    val rate = "13310.898756075462"
    OldAccountPattern.findFirstIn(s"""{"rowsReadPerSecond": $rate}""").isDefined shouldBe true
    LoadRunReport.violation(s"""{"rowsReadPerSecond": $rate}""") shouldBe None
    LoadRunReport.violation("""{"share": 0.123456789012}""") shouldBe None
    LoadRunReport.violation("""{"share": 123456789012.5}""") shouldBe None
    LoadRunReport
      .checked(ujson.Obj("loadRunId" -> Fixtures.LoadRunId, "rate" -> 13310.89875607546))
      ._2 shouldBe true

    LoadRunReport.violation("""{"account": "123456789012"}""") shouldBe Some(
      "an account-shaped number"
    )
    LoadRunReport.violation("owner 123456789012 here") shouldBe Some("an account-shaped number")
    LoadRunReport.violation("account 123456789012.") shouldBe Some("an account-shaped number")
    LoadRunReport.violation("a 123456789012, b") shouldBe Some("an account-shaped number")
    LoadRunReport.violation("bucket.123456789012/key") shouldBe Some("an account-shaped number")
    LoadRunReport.violation("arn:aws:iam::123456789012:root") shouldBe Some("an ARN")
    LoadRunReport.violation("""{"note": "id=123456789012"}""") shouldBe Some(
      "an account-shaped number"
    )
    // more or fewer than twelve digits are not account shaped
    LoadRunReport.violation("1234567890123") shouldBe None
    LoadRunReport.violation("12345678901") shouldBe None
  }

  "the throughput is rounded so it carries no long digit tail" in {
    LoadRunReport.rate(103270L, 0L) shouldBe 0.0
    LoadRunReport.rate(103270L, 5338L) shouldBe 19346.2
    val longTail = "[0-9]+\\.[0-9]{3,}".r
    (100L to 3000L).foreach { ms =>
      val text = ujson.write(ujson.Num(LoadRunReport.rate(412345L, ms)))
      longTail.findFirstIn(text) shouldBe None
    }
  }

  "a real-data-shaped dynamo and s3 dry run passes the checker at every elapsed time" in {
    // counts in the hundreds of thousands and throughput with a 12-digit fraction used to make
    // the whole report REPORT_WITHHELD (exit 5) at random; the unrounded rate is searched for here
    val big = Counts(put = 412345L, unchanged = 0L, conflict = 0L, error = 0L, rowsRead = 412345L)
    val b = new ReportBuilder(options("s3"), "2026-11-17T12:00:00Z")
    b.add("s3", "AUTHORSHIPS", big)
    b.add("s3", "REGISTRY", Counts(put = 330L))
    val guard = new RunGuard(20, 5)
    val bigReport = b.build("2026-11-17T12:00:05Z", 5338L, guard, 0)
    LoadRunReport.checked(bigReport)._2 shouldBe true

    Vector("dynamo", "s3").foreach { stage =>
      val first = runner(baseEnv, new FakeClients(new FakeS3Client, serving)).run(options(stage))
      val rows = total(first, "rowsRead")
      val unlucky = (1L to 200000L).find { ms =>
        OldAccountPattern.findFirstIn(ujson.write(ujson.Num(rows * 1000.0 / ms.toDouble))).isDefined
      }
      withClue(s"$stage: rows read $rows") {
        unlucky should not be empty
        val result = elapsedRunner(unlucky.get).run(options(stage))
        result.clean shouldBe true
        result.exitCode shouldBe 0
        status(result) shouldBe "COMPLETE"
        result.text should not include "REPORT_WITHHELD"
        LoadRunReport.violation(result.text) shouldBe None
        total(result, "PUT") should be > 0L
      }
    }
  }

  "the report carries the counts per stage and table kind and the provenance anchors" in {
    val result = runner(baseEnv, new FakeClients(new FakeS3Client, serving)).run(options("dynamo"))
    result.report("schema").str shouldBe "scholarchain.load-run-report.v1"
    result.report("loadRunId").str shouldBe Fixtures.LoadRunId
    result.report("sourceRunId").str shouldBe Fixtures.RunId
    result.report("graphPolicyVersion").str shouldBe Fixtures.GraphPolicy
    result.report("counts")("dynamo")("RESEARCHER_METRICS").obj.keys.toSet shouldBe
      Set("PUT", "UNCHANGED", "CONFLICT", "ERROR", "rowsRead")
    result.report("limits")("maxRowsPerTable").num.toLong shouldBe
      LoadOptions.DefaultMaxRowsPerTable
  }

  // ---- LoadMain ---------------------------------------------------------------------------------------

  private def main(
      args: Vector[String],
      clients: LoadClients,
      env: Map[String, String] = baseEnv
  ) = {
    val out = new ByteArrayOutputStream()
    val err = new ByteArrayOutputStream()
    val code = LoadMain.run(
      args,
      env,
      clients,
      new PrintStream(out, true, "UTF-8"),
      new PrintStream(err, true, "UTF-8"),
      Some(runner(env, clients))
    )
    (code, out.toString("UTF-8"), err.toString("UTF-8"))
  }

  "LoadMain prints the report, writes --report-out once, and never overwrites it" in {
    val directory = Files.createTempDirectory("sc-load-main-spec")
    val file = directory.resolve("report.json")
    val clients = new FakeClients(new FakeS3Client, serving)
    val args = Vector(
      "--stage",
      "canary",
      "--load-run-id",
      Fixtures.LoadRunId,
      "--report-out",
      file.toString
    )
    val (code, out, _) = main(args, clients)
    code shouldBe 0
    ujson.read(out)("status").str shouldBe "COMPLETE"
    ujson.read(Files.readString(file))("loadRunId").str shouldBe Fixtures.LoadRunId

    val before = Files.readString(file)
    val (again, _, err) = main(args, clients)
    again shouldBe 2
    err should include("already exists")
    Files.readString(file) shouldBe before
    clients.asked.get shouldBe 0
  }

  "LoadMain exits 5 and writes no --report-out when the report matches a secret-like pattern" in {
    val directory = Files.createTempDirectory("sc-load-main-withheld")
    val file = directory.resolve("report.json")
    val clients = new FakeClients(new FakeS3Client, registryOnly)
    val env = baseEnv + (LoadEnv.CuratedBucket -> "my-secretaccess-bucket")
    val (code, out, err) = main(
      Vector(
        "--stage",
        "s3",
        "--load-run-id",
        Fixtures.LoadRunId,
        "--export-root",
        root.toString,
        "--report-out",
        file.toString
      ),
      clients,
      env
    )
    code shouldBe 5
    out should include("REPORT_WITHHELD")
    out should not include "secretaccess"
    err should include("withheld")
    Files.exists(file) shouldBe false
    clients.asked.get shouldBe 0
  }

  "the help text carries the first-run advice and the put-if-absent rule" in {
    LoadOptions.help should include("--tables and a low --max-rows-per-table")
    LoadOptions.help should include("REAL resource names")
    LoadOptions.help should include("attribute_not_exists")
  }

  "LoadMain --help exits 0 and a bad argument exits 2" in {
    val clients = new FakeClients(new FakeS3Client, serving)
    val (code, out, _) = main(Vector("--help"), clients)
    code shouldBe 0
    out should include("NO vector part")
    val (bad, _, err) = main(Vector("--stage"), clients)
    bad shouldBe 2
    err should include("needs a value")
    clients.asked.get shouldBe 0
  }
}
