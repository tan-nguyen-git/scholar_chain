package scholarchain.adversarial

import java.nio.charset.StandardCharsets.UTF_8

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.core.Fixtures
import scholarchain.core.ids.StableIds
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.core.ports.*
import scholarchain.endtoend.RuntimeWorlds.Known
import scholarchain.storage.{RetryPolicy, StorageClock}
import scholarchain.storage.dynamodb.*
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
import scholarchain.storage.runtime.LocalAnalyticsGraphStore
import scholarchain.storage.s3.S3ObjectStore
import scholarchain.storage.vectors.S3VectorsStore

/**
 * PROVING TESTS FOR PHASE 11 FINDINGS B1, B2 AND D3 (stage S12, step e), through the production
 * storage adapters over storage's in-memory SDK fakes. No AWS, no network.
 *
 * B1 (code-reviewer pass B): the vector-index specification key had no vector bucket, and the put
 * outcome was discarded, so two embedding models (each with its own vector bucket) shared one
 * specification object and a different specification was silently not stored. Decided
 * (storage-engineer report 10): the key is scoped by vector bucket; a stored specification that
 * differs in any field other than `provenance` is CONDITION_FAILED and is not overwritten; an
 * identical rewrite and a provenance-only difference are accepted (a deliberate narrowing, for the
 * reviewer and the human to confirm), and the stored object keeps the creating run's provenance.
 *
 * B2 (pass B): the DynamoDB serving loader put rows before checking the manifest's row count, so a
 * refused load left items behind. Decided: every table is counted before the first put.
 *
 * D3 (step a; storage report 10): an adapter refuses, at construction, a resource name that is an
 * ARN, an endpoint, an AWS host or holds an account-shaped token, with an IllegalArgumentException
 * whose message never repeats the value (E7: that refusal shape is the decided one).
 */
final class VectorSpecLoadCountResourceNameAdversarialSpec extends AnyFunSuite with Matchers {

  // ---- B1 -------------------------------------------------------------------------------------

  private val specBucket = "scholarchain-graph"
  private val bucketA = "scholarchain-vectors-model-a"
  private val bucketB = "scholarchain-vectors-model-b"
  private val index = VectorIndexName.ResearcherProfileV1

  private val provA: Provenance = Fixtures.sparkProv
  private val provB: Provenance =
    Fixtures.sparkProv.copy(pipelineRunId = "run-7c0f1e2d-0101-4000-8000-000000000b01")

  private def spec(bucket: String, dim: Int, model: String, p: Provenance): VectorIndexSpec =
    S3VectorsLoader
      .specOf(index, bucket, dim, DistanceMetric.Cosine, Some(model), p)
      .fold(d => fail(d), identity)

  private final class Rig {
    val s3 = new FakeS3Client
    val objects = new S3ObjectStore(s3)
    val vectors = new FakeS3VectorsClient
    def store(bucket: String) = new S3VectorsStore(bucket, vectors, objects, specBucket)
    def specObjects: Map[(String, String), String] =
      s3.keys
        .filter((b, k) => b == specBucket && k.contains("vector-index"))
        .map(bk => bk -> new String(s3.stored(bk._1, bk._2).get.bytes, UTF_8))
        .toMap
  }

  test("B1: two models with their own vector buckets each describe their own spec and provenance") {
    val rig = new Rig
    val a = rig.store(bucketA)
    val b = rig.store(bucketB)
    a.createIndex(spec(bucketA, 3, "embed-a-v1", provA)).fold(e => fail(e.render), identity)
    b.createIndex(spec(bucketB, 4, "embed-b-v1", provB)).fold(e => fail(e.render), identity)
    val da = a.describeIndex(index).fold(e => fail(s"model A: ${e.render}"), identity)
    val db = b.describeIndex(index).fold(e => fail(s"model B: ${e.render}"), identity)
    (da.spec.vectorBucket, da.spec.dimension, da.spec.embeddingModelId) shouldBe
      (bucketA, 3, Some("embed-a-v1"))
    (db.spec.vectorBucket, db.spec.dimension, db.spec.embeddingModelId) shouldBe
      (bucketB, 4, Some("embed-b-v1"))
    da.spec.provenance shouldBe provA
    db.spec.provenance shouldBe provB
    // Two specification objects, one per vector bucket.
    rig.specObjects.size shouldBe 2
  }

  test("B1: a spec conflicting in a non-provenance field is CONDITION_FAILED and stores nothing") {
    val rig = new Rig
    val a = rig.store(bucketA)
    val original = spec(bucketA, 3, "embed-a-v1", provA)
    a.createIndex(original).fold(e => fail(e.render), identity)
    val before = rig.specObjects
    before.size shouldBe 1
    // Same dimension and metric (so the service index agrees), another embedding model.
    val other = spec(bucketA, 3, "embed-other-v9", provA)
    val e = a.createIndex(other).left.toOption.getOrElse(fail("a conflicting spec was accepted"))
    e.kind shouldBe StorageErrorKind.ConditionFailed
    rig.specObjects shouldBe before
    a.describeIndex(index).fold(x => fail(x.render), identity).spec shouldBe original
  }

  test("B1: an identical rewrite and a provenance-only difference are accepted; provenance kept") {
    val rig = new Rig
    val a = rig.store(bucketA)
    val original = spec(bucketA, 3, "embed-a-v1", provA)
    a.createIndex(original).fold(e => fail(e.render), identity)
    val before = rig.specObjects
    a.createIndex(original).fold(e => fail(s"identical rewrite: ${e.render}"), identity)
    a.createIndex(original.copy(provenance = provB))
      .fold(e => fail(s"provenance-only rewrite: ${e.render}"), identity)
    rig.specObjects shouldBe before
    a.describeIndex(index).fold(x => fail(x.render), identity).spec.provenance shouldBe provA
  }

  test("B1 (G1-5 b): a stored spec naming another vector bucket or index is refused by describe") {
    // The store reads the spec from its own bucket-scoped key and must refuse one whose content
    // names another vector bucket or another index (S3VectorsStore.loadSpec). The forged object is
    // written through the production object store over the S3 fake, at the exact key the store
    // reads, replacing the spec the store created.
    val forgeries = Vector(
      "another vector bucket" -> spec(bucketB, 3, "embed-a-v1", provA),
      "another index" -> S3VectorsLoader
        .specOf(
          VectorIndexName.PaperAbstractV1,
          bucketA,
          3,
          DistanceMetric.Cosine,
          Some("embed-a-v1"),
          provA
        )
        .fold(d => fail(d), identity)
    )
    forgeries.foreach { (label, forged) =>
      val rig = new Rig
      val a = rig.store(bucketA)
      a.createIndex(spec(bucketA, 3, "embed-a-v1", provA)).fold(e => fail(e.render), identity)
      // Control: before the forgery the index describes.
      a.describeIndex(index).fold(e => fail(s"$label, before: ${e.render}"), identity)
      val key = rig.specObjects.keys.toVector match {
        case Vector((_, k)) => k
        case other => fail(s"premise: one spec object, got $other")
      }
      val json = Json.encode(forged).fold(e => fail(e.message), identity)
      val content = ObjectContent.utf8(json).fold(m => fail(m), identity)
      rig.objects
        .put(
          ObjectPutRequest(
            ObjectRef(specBucket, key),
            content,
            "application/json",
            provA,
            ifAbsentOnly = false
          )
        )
        .fold(e => fail(e.render), identity)
      withClue(s"$label: premise, the stored object is the forgery: ") {
        rig.specObjects(specBucket -> key) shouldBe json
      }
      val e = a.describeIndex(index) match {
        case Left(err) => err
        case Right(d) => fail(s"$label: a spec naming ${d.spec.vectorBucket}/${d.spec.indexName}")
      }
      withClue(s"$label: ${e.render}: ") {
        e.kind shouldBe StorageErrorKind.InvalidRequest
        e.render should include("names another vector bucket or index")
      }
    }
  }

  // ---- B2 -------------------------------------------------------------------------------------

  private val analyticsTable = "scholarchain-analytics"
  private val root = java.nio.file.Files.createTempDirectory("sc-adv-b2-").toFile
  private val rows = new TableRowSources()

  private def context(): LoadContext = LoadContext(
    loadRunId = Fixtures.LoadRunId,
    sourceRunId = Fixtures.RunId,
    identityPolicyVersion = Fixtures.IdentityPolicy,
    graphPolicyVersion = Fixtures.GraphPolicy,
    transformationVersion = "1.0.0",
    codeVersion = Some("phase-11-step-e"),
    clock = StorageClock.stepping(java.time.Instant.parse("2026-11-11T00:00:00Z"), 1L)
  )

  private def jsonOf[A: upickle.default.ReadWriter](value: A): ujson.Obj =
    ujson.Obj.from(ujson.read(Json.encode(value).toOption.get).obj.toVector)

  /** A valid ORCID iD with the given 15 base digits (ISO 7064 MOD 11-2 check digit). */
  private def orcid(n: Int): String = {
    val base = f"000000020000$n%03d"
    val total = base.foldLeft(0)((t, c) => (t + (c - '0')) * 2)
    val check = (12 - total % 11) % 11
    val digits = base + (if (check == 10) "X" else check.toString)
    digits.grouped(4).mkString("-")
  }

  /** `n` metrics rows of distinct researchers (valid ORCID researcher ids). */
  private def metricRows(n: Int): Vector[ujson.Obj] =
    (1 to n).toVector.map { i =>
      val id = StableIds.orcidResearcherId(orcid(i)).fold(e => fail(e), identity)
      jsonOf(Fixtures.metrics.copy(researcherId = id))
    }

  /** A Parquet table under a `run=` segment, declared with `declared` rows. */
  private def table(
      name: String,
      outputTable: OutputTable,
      rowObjects: Vector[ujson.Obj],
      declared: Long
  ): OutputTableRef = {
    val dir = new java.io.File(new java.io.File(root, name), s"run=${Fixtures.RunId}")
    val _ = ParquetFixtures.writeTable(dir, 0, rowObjects)
    OutputTableRef(
      outputTable,
      dir.getAbsolutePath,
      TableFormat.Parquet,
      declared,
      1,
      Vector.empty,
      Some(Fixtures.WinRangeId)
    )
  }

  private def manifest(refs: Vector[OutputTableRef]) = DynamoDbLoadManifest(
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

  private def load(
      refs: Vector[OutputTableRef]
  ): (StorageResult[LoadReport], FakeDynamoDbClient) = {
    val client = new FakeDynamoDbClient("recordKey", Some("windowId"))
    val serving = new DynamoServingTable(analyticsTable, "recordKey", Some("windowId"), client)
    (new DynamoDbAnalyticsLoader(serving, rows, context()).load(manifest(refs)), client)
  }

  test("B2: recordCount 100 against 99 rows and against 101 rows is refused with ZERO items") {
    Vector(99, 101).foreach { actual =>
      val ref =
        table(s"b2-metrics-$actual", OutputTable.ResearcherMetrics, metricRows(actual), 100L)
      val (result, client) = load(Vector(ref))
      withClue(s"$actual rows declared as 100: ") {
        val e = result.left.toOption.getOrElse(fail("the load was accepted"))
        e.kind shouldBe StorageErrorKind.InvalidRequest
        e.detail should include("not loaded completely")
        client.size(analyticsTable) shouldBe 0
      }
    }
  }

  test("B2 control: the correct count (100 rows declared as 100) loads all 100 items") {
    val ref = table("b2-metrics-100", OutputTable.ResearcherMetrics, metricRows(100), 100L)
    val (result, client) = load(Vector(ref))
    val report = result.fold(e => fail(e.render), identity)
    report.rowsRead shouldBe 100L
    report.rowsWritten shouldBe 100L
    client.size(analyticsTable) shouldBe 100
  }

  test("B2: two tables where one count is wrong: nothing is written for the other table either") {
    // Both orders, so whichever table the loader takes first, the wrong one is also the second.
    val metricsOk = table("b2-two-metrics-ok", OutputTable.ResearcherMetrics, metricRows(3), 3L)
    val edgesBad =
      table("b2-two-edges-bad", OutputTable.CoauthorEdges, Vector(jsonOf(Fixtures.edge)), 2L)
    val metricsBad = table("b2-two-metrics-bad", OutputTable.ResearcherMetrics, metricRows(3), 4L)
    val edgesOk =
      table("b2-two-edges-ok", OutputTable.CoauthorEdges, Vector(jsonOf(Fixtures.edge)), 1L)
    Vector(Vector(metricsOk, edgesBad), Vector(edgesOk, metricsBad)).foreach { refs =>
      val (result, client) = load(refs)
      withClue(s"tables ${refs.map(r => s"${r.table.wire}:${r.recordCount}")}: ") {
        result.isLeft shouldBe true
        client.size(analyticsTable) shouldBe 0
      }
    }
    // Control: both counts right, both tables load.
    val (ok, client) = load(Vector(metricsOk, edgesOk))
    ok.fold(e => fail(e.render), identity).rowsWritten shouldBe 4L
    client.size(analyticsTable) shouldBe 4
  }

  // ---- D3 -------------------------------------------------------------------------------------

  private val Arn = "arn:aws:neptune-db:us-east-1:123456789012:cluster-ABCDEFGHIJ/*"
  private val Endpoint = "db-neptune-1.cluster-cxyz7731.us-east-1.neptune.amazonaws.com:8182"
  private val AwsHostName = "scholarchain-graph.s3.amazonaws.com"
  private val AccountName = "scholarchain-123456789012-graph"
  private val BadNames = Vector(Arn, Endpoint, AwsHostName, AccountName)

  /** Text of a bad name that a refusal message must never hold. */
  private def fragments(name: String): Vector[String] =
    Vector(name, "123456789012", "amazonaws", "cxyz7731", "ABCDEFGHIJ").filter(name.contains)

  /** Every adapter class the storage report lists, constructed with `name` as its resource. */
  private def adapters(name: String): Vector[(String, () => Any)] = {
    val dynamo = new FakeDynamoDbClient()
    val objects = new S3ObjectStore(new FakeS3Client)
    Vector(
      "NeptuneGraphStore" -> (() =>
        new NeptuneGraphStore(name, new FakeNeptunedataClient, Fixtures.LoadRunId, RetryPolicy.none)
      ),
      "LocalAnalyticsGraphStore" -> (() => new LocalAnalyticsGraphStore(name, Known.K.model)),
      "DynamoServingTable" -> (() =>
        new DynamoServingTable(name, "recordKey", Some("windowId"), new FakeDynamoDbClient())
      ),
      "DynamoRunLedgerStore" -> (() => new DynamoRunLedgerStore(name, dynamo)),
      "DynamoEntityLinkCacheStore" -> (() => new DynamoEntityLinkCacheStore(name, dynamo)),
      "DynamoQuerySessionStore" -> (() => new DynamoQuerySessionStore(name, dynamo)),
      "DynamoEvidenceBundleStore" -> (() => new DynamoEvidenceBundleStore(name, dynamo)),
      "DynamoArtifactRegistryStore" -> (() => new DynamoArtifactRegistryStore(name, dynamo)),
      "DynamoQueryJobStore" -> (() => new DynamoQueryJobStore(name, dynamo)),
      "DynamoIdempotencyStore" -> (() => new DynamoIdempotencyStore(name, dynamo)),
      "DynamoEvidenceIndexStore" -> (() => new DynamoEvidenceIndexStore(name, dynamo)),
      "S3VectorsStore(vectorBucket)" -> (() =>
        new S3VectorsStore(name, new FakeS3VectorsClient, objects, specBucket)
      ),
      "S3VectorsStore(specBucket)" -> (() =>
        new S3VectorsStore("scholarchain-vectors", new FakeS3VectorsClient, objects, name)
      )
    )
  }

  test(
    "D3: every adapter refuses an ARN, an endpoint, an AWS host and an account name, value-free"
  ) {
    val problems = for {
      name <- BadNames
      (what, build) <- adapters(name)
      p <- scala.util.Try(build()) match {
        case scala.util.Success(_) => Vector(s"$what accepted '$name'")
        case scala.util.Failure(e: IllegalArgumentException) =>
          val m = Option(e.getMessage).getOrElse("")
          fragments(name).filter(m.contains).map(f => s"$what: the refusal repeats '$f': '$m'")
        case scala.util.Failure(t) =>
          Vector(s"$what: '$name' refused with ${t.getClass.getSimpleName}, not IllegalArgument")
      }
    } yield p
    withClue(problems.mkString("\n", "\n", "\n"))(problems shouldBe empty)
  }

  test("D3 control: valid logical names still construct every adapter") {
    val problems = for {
      name <- Vector("scholarchain-graph", "scholarchain_analytics.v1", "Graph01")
      (what, build) <- adapters(name)
      p <- scala.util
        .Try(build())
        .failed
        .toOption
        .map(t => s"$what refused '$name': ${t.getClass.getSimpleName}: ${t.getMessage}")
    } yield p
    withClue(problems.mkString("\n", "\n", "\n"))(problems shouldBe empty)
  }
}
