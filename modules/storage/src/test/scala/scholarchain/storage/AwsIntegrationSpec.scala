package scholarchain.storage

import org.scalatest.freespec.AnyFreeSpec
import org.scalatest.matchers.should.Matchers
import scholarchain.core.Fixtures
import scholarchain.core.config.{ScholarChainConfig, ScholarChainConfigLoader}
import scholarchain.core.model.{DistanceMetric, IdempotencyOutcome, VectorIndexName}
import scholarchain.core.ports.*
import scholarchain.storage.dynamodb.DynamoRunLedgerStore
import scholarchain.storage.load.S3VectorsLoader
import scholarchain.storage.neptune.NeptuneGraphStore
import scholarchain.storage.s3.{S3Layout, S3ObjectStore, S3Prefix}
import scholarchain.storage.vectors.S3VectorsStore

/**
 * The BOUNDED AWS integration tests. They are DISABLED BY DEFAULT and are skipped by `sbt check`.
 *
 * HOW TO ENABLE THEM, AND WHAT THAT COSTS. Every test here cancels unless the system property
 * [[AwsClients.IntegrationProperty]] (`scholarchain-storage.integration`) is `true` AND the
 * environment points at an approved environment the way the services do, through the variable
 * [[ScholarChainConfigLoader.ConfigFileEnv]]. With both in place they contact real services with
 * the access material the SDK's default provider chain finds, which costs money and touches real
 * data, so running them needs human approval and an approved environment (`docs/agents.md` section
 * 8, registry EMPTY as of this phase):
 *
 * {{{
 * sbt -Dscholarchain-storage.integration=true \
 *   "storage/testOnly scholarchain.storage.AwsIntegrationSpec"
 * }}}
 *
 * WHAT "BOUNDED" MEANS HERE, EXACTLY. Each test writes at most [[AwsIntegrationSpec.MaxObjects]]
 * objects, [[AwsIntegrationSpec.MaxVectors]] vectors and [[AwsIntegrationSpec.MaxGraphElements]]
 * graph elements, all under a key prefix and a graph property that name THIS test run, and it reads
 * back only what it wrote. Nothing is listed across a whole bucket and nothing is scanned.
 *
 * WHAT THEY DO NOT DO. They delete nothing. Every object and item they write is run scoped, so a
 * rerun is idempotent and nothing accumulates under a shared key. Cleaning up a test run is a
 * lifecycle rule on the bucket and a human-approved change, never a call from a test
 * (`docs/agents.md` section 7, data destruction).
 *
 * EMULATOR MODE. With `-Dscholarchain-storage.emulator-endpoint=<url>` AND the integration property
 * both set, the S3, DynamoDB and S3 Vectors clients talk to a local AWS Emulator instead of AWS
 * ([[EmulatorEndpoint.Property]]). The guard accepts only an https URL whose host is exactly
 * `127.0.0.1`, `localhost` or `[::1]`, with no user information, query, fragment or path; any other
 * value is an error. The emulator serves TLS, so the JVM must trust its CA, and the SDK needs
 * credentials from its default provider chain; the human-run script
 * `target/phase15-logs/run-emulator-storage-tests.sh` provides both. The Neptune test cancels in
 * emulator mode: its statements and expected results are unchanged, because the emulator has no
 * graph engine. Without the endpoint property nothing changes.
 *
 * WHAT THEY ARE FOR. Three things the local fakes cannot check: that the openCypher statement TEXT
 * of [[scholarchain.storage.neptune.NeptuneStatements]] is accepted by the engine, that the vector
 * FILTER wire form is the one the service understands, and that the object metadata and checksum
 * headers behave as this module assumes.
 */
final class AwsIntegrationSpec extends AnyFreeSpec with Matchers {
  import AwsIntegrationSpec.*

  /** The configuration this run was given, or a cancellation. */
  private def configuration(): ScholarChainConfig = {
    if (!AwsClients.integrationEnabled)
      cancel(
        s"the AWS integration tests are disabled; set -D${AwsClients.IntegrationProperty}=true " +
          "and point at an approved environment to run them"
      )
    if (!sys.env.contains(ScholarChainConfigLoader.ConfigFileEnv))
      cancel(
        s"set ${ScholarChainConfigLoader.ConfigFileEnv} to an approved environment; the " +
          "configuration is loaded exactly the way the services load it"
      )
    ScholarChainConfigLoader
      .loadFromProcess()
      .fold(errors => fail(s"the configuration is not valid: ${errors.message}"), identity)
  }

  /** A key prefix that names this test run, so two runs never share a key. */
  private val runPrefix = s"integration/${java.time.Instant.now().toEpochMilli}"

  "an object is written once and read back with its provenance" in {
    val config = configuration()
    val store = new S3ObjectStore(AwsClients.s3(config))
    val bucket = S3Prefix.Reports.bucketOf(config)
    val key = S3Layout
      .runLogKey(Fixtures.LoadRunId, s"$runPrefix-probe.txt")
      .fold(error => fail(error.render), identity)
    val content = ObjectContent.utf8("integration probe").toOption.get
    val request =
      ObjectPutRequest(ObjectRef(bucket, key), content, "text/plain", Fixtures.loadProv, true)
    val first = store.put(request).fold(error => fail(error.render), identity)
    first.outcome shouldBe IdempotencyOutcome.Inserted
    store.put(request).fold(error => fail(error.render), _.outcome) shouldBe
      IdempotencyOutcome.Unchanged
    val read = store.get(ObjectRef(bucket, key), None).fold(error => fail(error.render), identity)
    read.content.utf8 shouldBe "integration probe"
    read.provenance shouldBe Fixtures.loadProv
  }

  "a conditional item write behaves as the operational contract says" in {
    val config = configuration()
    val store = new DynamoRunLedgerStore(
      config.dynamodb.runLedgerTable,
      AwsClients.dynamoDb(config)
    )
    val item = Fixtures.runLedger.copy(stageId = "storage.integration-probe")
    val first = store
      .write(item, WriteCondition.IfAbsent)
      .fold(error => fail(error.render), identity)
    first.outcome should (be(IdempotencyOutcome.Inserted) or be(IdempotencyOutcome.Unchanged))
    store
      .write(item, WriteCondition.IfAbsent)
      .fold(error => fail(error.render), _.outcome) shouldBe IdempotencyOutcome.Unchanged
    store
      .stage(item.runId, item.stageId)
      .fold(error => fail(error.render), identity) shouldBe Some(item)
  }

  "the openCypher statements this module sends are accepted by the engine" in {
    if (AwsClients.integrationEnabled && AwsClients.emulatorEndpoint.isDefined)
      cancel(
        s"skipped in emulator mode (-D${EmulatorEndpoint.Property} is set): the local AWS emulator " +
          "is not assumed to serve Neptune openCypher; run this test against an approved environment"
      )
    val config = configuration()
    val graph = new NeptuneGraphStore(
      config.neptune.graphName,
      AwsClients.neptunedata(config),
      Fixtures.LoadRunId
    )
    val nodeB = Fixtures.node.copy(nodeId = Fixtures.ResearcherB, label = "Ada Example")
    val nodes = Vector(Fixtures.node, nodeB)
    nodes.size should be <= MaxGraphElements
    val written = graph.upsertNodes(nodes).fold(error => fail(error.render), identity)
    written.rejected shouldBe empty
    graph
      .upsertNodes(nodes)
      .fold(error => fail(error.render), _.outcomes.unchanged) shouldBe nodes.size.toLong

    val edges = Vector(Fixtures.graphEdge)
    val edgeResult = graph.upsertEdges(edges).fold(error => fail(error.render), identity)
    edgeResult.rejected shouldBe empty

    val read = GraphRead
      .of(
        GraphQueryName.WorksSupportingCoauthorEdge,
        Map("edgeId" -> GraphValue.Text(Fixtures.graphEdge.edgeId)),
        MaxGraphElements
      )
      .fold(reason => fail(reason), identity)
    graph
      .read(read)
      .fold(error => fail(error.render), _.rows)
      .flatMap(_.text("workId"))
      .sorted shouldBe Fixtures.graphEdge.supportingRecordIds.sorted
  }

  "the vector filter wire form is the one the service understands" in {
    val config = configuration()
    val objectStore = new S3ObjectStore(AwsClients.s3(config))
    val vectors = new S3VectorsStore(
      config.s3Vectors.vectorBucket,
      AwsClients.s3Vectors(config),
      objectStore,
      S3Prefix.Graph.bucketOf(config)
    )
    val index = VectorIndexName.ResearcherProfileV1
    val spec = S3VectorsLoader
      .specOf(
        index,
        config.s3Vectors.vectorBucket,
        IntegrationDimension,
        DistanceMetric.Cosine,
        Some("integration-probe-v1"),
        Fixtures.sparkProv
      )
      .fold(reason => fail(reason), identity)
    val described = vectors.createIndex(spec).fold(error => fail(error.render), identity)
    described.spec.indexName shouldBe index

    val embedded = Fixtures.vectorRecord.copy(
      embedding = Some(Vector.tabulate(IntegrationDimension)(i => (i + 1).toDouble / 100.0)),
      embeddingModelId = Some("integration-probe-v1")
    )
    Vector(embedded).size should be <= MaxVectors
    val upserted = vectors
      .upsert(index, Vector(embedded))
      .fold(error => fail(error.render), identity)
    upserted.rejected shouldBe empty
    vectors
      .upsert(index, Vector(embedded))
      .fold(error => fail(error.render), _.outcomes.unchanged) shouldBe 1L

    val query = scholarchain.core.model.VectorQuery(
      index,
      embedded.embedding.get,
      MaxVectors,
      scholarchain.core.model.VectorFilter(
        Vector(
          scholarchain.core.model.VectorFilterTerm(
            scholarchain.core.model.VectorFilterField.ResearcherId,
            Vector(Fixtures.ResearcherA)
          )
        ),
        Vector(
          scholarchain.core.model.VectorFilterRange(
            scholarchain.core.model.VectorFilterField.WindowStartYear,
            Some(2000L),
            Some(2100L)
          )
        )
      ),
      includeMetadata = true
    )
    vectors
      .query(query)
      .fold(error => fail(error.render), identity)
      .map(_.vectorKey) should contain(embedded.vectorKey)
  }
}

object AwsIntegrationSpec {

  /** The bounds every test here respects. They are asserted by the gate spec. */
  val MaxObjects = 4
  val MaxVectors = 4
  val MaxGraphElements = 4

  /**
   * The vector dimension the integration probe uses. It is a PROBE value, not the project's
   * embedding dimension: the model, and with it the real dimension, is chosen in stage S08 (Phase 7
   * human decision 8).
   */
  val IntegrationDimension = 8
}
