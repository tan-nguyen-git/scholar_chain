package scholarchain.services

import java.security.SecureRandom
import java.util.concurrent.atomic.{AtomicInteger, AtomicReference}

import software.amazon.awssdk.services.dynamodb.DynamoDbClient
import software.amazon.awssdk.services.dynamodb.model.*

import scholarchain.core.config.{ScholarChainConfig, ScholarChainConfigLoader}
import scholarchain.core.model.*
import scholarchain.core.ports.*
import scholarchain.rag.runtime.{LocalRuleModel, RuntimeConfig, RuntimeFixtures}
import scholarchain.services.http.BearerAuth
import scholarchain.storage.dynamodb.LocalDynamoDbClient

/**
 * Bounded test fixtures for the services: the rag runtime fixtures (a FICTIONAL collaboration
 * graph, directory, vectors and texts, rag test scope), the storage module's in-memory DynamoDB
 * client under the real DynamoDB adapters, and generated test tokens. No real credential, no AWS,
 * no socket (except in the one live-server spec, which binds to 127.0.0.1 and stops it).
 */
object TestWorld {

  private val random = new SecureRandom()

  /** A generated test token: random hex, valid only inside this test JVM. */
  def generatedToken(): String = {
    val b = new Array[Byte](24)
    random.nextBytes(b)
    "test-" + b.map(x => f"${x & 0xff}%02x").mkString
  }

  val QueryToken: String = generatedToken()
  val ReadToken: String = generatedToken()

  val auth: BearerAuth =
    BearerAuth
      .of(Some(QueryToken), Some(ReadToken))
      .fold(e => throw new AssertionError(e), identity)

  /** The core test configuration (dummy, non-secret values; configuration version 3). */
  lazy val baseConfig: ScholarChainConfig = {
    val path = getClass.getResource("/config/scholarchain-test.conf").getPath
    ScholarChainConfigLoader
      .load(Map(ScholarChainConfigLoader.ConfigFileEnv -> path), Map.empty)
      .fold(e => throw new AssertionError(e.message), identity)
  }

  def config(
      syncMs: Int = 15000,
      jobMs: Int = 120000,
      idempotencyTtlSeconds: Int = 86400
  ): ScholarChainConfig =
    baseConfig.copy(
      operations = baseConfig.operations.copy(
        synchronousDeadlineMs = syncMs,
        jobDeadlineMs = jobMs,
        idempotencyTtlSeconds = idempotencyTtlSeconds
      )
    )

  /** The rag fixtures' runtime configuration; it already allowlists the fixture text bucket. */
  val runtime: RuntimeConfig = RuntimeFixtures.config

  /** Thread-safe view of a fixture object store (the fixture's map is not synchronized). */
  final class SyncObjects(underlying: ObjectStorePort) extends ObjectStorePort {
    @volatile var failing: Boolean = false

    /** Runs before every put (for example to move a test clock). */
    @volatile var onPut: ObjectPutRequest => Unit = _ => ()
    private def guard[A](f: => StorageResult[A]): StorageResult[A] = synchronized {
      if (failing) Left(StorageError.transient("fixture-objects", "fixture failure")) else f
    }
    def put(request: ObjectPutRequest): StorageResult[ObjectWriteResult] = guard {
      onPut(request)
      underlying.put(request)
    }
    def get(ref: ObjectRef, versionId: Option[String]): StorageResult[StoredObject] =
      guard(underlying.get(ref, versionId))
    def exists(ref: ObjectRef, versionId: Option[String]): StorageResult[Boolean] =
      guard(underlying.exists(ref, versionId))
    def list(
        bucket: String,
        keyPrefix: String,
        maxKeys: Int,
        continuationToken: Option[String]
    ): StorageResult[ObjectListing] = guard(
      underlying.list(bucket, keyPrefix, maxKeys, continuationToken)
    )
  }

  /**
   * The in-memory DynamoDB client of the storage module, with failure injection per table: a call
   * on a failing table throws the SDK's own service exception with `failStatus` (503 by default,
   * which the storage adapter classifies as TRANSIENT; 400 is INVALID_REQUEST).
   */
  final class FlakyDynamo(underlying: LocalDynamoDbClient) extends DynamoDbClient {
    val failingTables = new AtomicReference[Set[String]](Set.empty)
    val failStatus = new AtomicInteger(503)
    val calls = new AtomicInteger(0)

    /** Every call waits this long first. */
    @volatile var delayMillis: Long = 0L

    /**
     * A put on these tables is applied, then sent a second time (an ambiguous, retried put): the
     * second one meets its own write, and the adapter reads it back as UNCHANGED.
     */
    val doublePutTables = new AtomicReference[Set[String]](Set.empty)
    def serviceName(): String = "dynamodb"
    def close(): Unit = ()
    private def check(table: String): Unit = {
      if (delayMillis > 0L) Thread.sleep(delayMillis)
      calls.incrementAndGet()
      if (failingTables.get().contains(table))
        throw DynamoDbException
          .builder()
          .statusCode(failStatus.get())
          .message("fixture outage")
          .build()
    }
    override def putItem(request: PutItemRequest): PutItemResponse = {
      check(request.tableName)
      if (doublePutTables.get().contains(request.tableName)) {
        val _ = underlying.putItem(request)
      }
      underlying.putItem(request)
    }
    override def getItem(request: GetItemRequest): GetItemResponse = {
      check(request.tableName)
      underlying.getItem(request)
    }
    override def query(request: QueryRequest): QueryResponse = {
      check(request.tableName)
      underlying.query(request)
    }
  }

  /** A model that waits before answering, and counts its calls. */
  final class SlowLlm(underlying: LlmPort, delayMillis: Long) extends LlmPort {
    val calls = new AtomicInteger(0)
    def model: LlmModelRef = underlying.model
    def complete(request: LlmRequest): Either[LlmError, LlmCompletion] = {
      calls.incrementAndGet()
      if (delayMillis > 0L) Thread.sleep(delayMillis)
      underlying.complete(request)
    }
  }

  /** A graph that answers the exploration templates from fixture rows and delegates the rest. */
  final class ExplorableGraph(
      underlying: GraphStorePort,
      nodes: Map[String, GraphRow],
      coauthors: Map[String, Vector[GraphRow]]
  ) extends GraphStorePort {
    @volatile var failing: Boolean = false

    /** Reads of these templates wait `slowMillis` first (an unbounded traversal stand-in). */
    @volatile var slow: Set[GraphQueryName] = Set.empty
    @volatile var slowMillis: Long = 0L
    val reads = new AtomicInteger(0)
    val interrupted = new AtomicInteger(0)
    def graphName: String = underlying.graphName
    private def text(r: GraphRead, k: String) =
      r.parameters.get(k).collect { case GraphValue.Text(v) => v }
    def read(r: GraphRead): StorageResult[GraphResult] = {
      reads.incrementAndGet()
      if (slow.contains(r.query))
        try Thread.sleep(slowMillis)
        catch {
          case e: InterruptedException =>
            interrupted.incrementAndGet()
            throw e
        }
      if (failing) Left(StorageError.transient(graphName, "fixture outage"))
      else
        r.query match {
          case GraphQueryName.NodeById =>
            Right(GraphResult(r.query, text(r, "nodeId").flatMap(nodes.get).toVector, false))
          case GraphQueryName.CoauthorsOfResearcher =>
            val rows = text(r, "researcherId").flatMap(coauthors.get).getOrElse(Vector.empty)
            Right(GraphResult(r.query, rows.take(r.limit), rows.size > r.limit))
          case _ => underlying.read(r)
        }
    }
    def upsertNodes(nodes: Vector[GraphNode]): StorageResult[GraphUpsertResult] =
      underlying.upsertNodes(nodes)
    def upsertEdges(edges: Vector[GraphEdge]): StorageResult[GraphUpsertResult] =
      underlying.upsertEdges(edges)
  }

  /** One composed test service and the fixtures under it. */
  final case class Harness(
      composition: ServiceComposition,
      dynamo: FlakyDynamo,
      objects: SyncObjects,
      graph: ExplorableGraph,
      llm: SlowLlm,
      world: RuntimeFixtures.World
  ) {
    def close(): Unit = composition.close()
  }

  /** Coauthor rows of Ada Lovelace for the exploration routes: seven fixture coauthors. */
  val adaCoauthors: Vector[String] =
    (1 to 7).toVector.map(i => RuntimeFixtures.rid(s"Fixture Coauthor $i"))

  def coauthorRow(id: String, i: Int): GraphRow =
    GraphRow(
      Map(
        "coauthorId" -> GraphValue.Text(id),
        "edgeId" -> GraphValue.Text("ge:" + f"$i%064x"),
        "jointPublicationCount" -> GraphValue.Integral(i.toLong),
        "firstCollaborationYear" -> GraphValue.Integral(2015L + i),
        "lastCollaborationYear" -> GraphValue.Integral(2020L + i),
        "evidencePointer" -> GraphValue.Text("s3://fixture-bucket/never-shown")
      )
    )

  def harness(
      syncMs: Int = 15000,
      jobMs: Int = 120000,
      llmDelayMillis: Long = 0L,
      settings: ServiceSettings = ServiceSettings.default,
      idempotencyTtlSeconds: Int = 86400,
      localObjects: Option[ObjectStorePort] = None,
      llmOverride: Option[LlmPort] = None,
      clock: scholarchain.rag.runtime.RuntimeClock = scholarchain.rag.runtime.RuntimeClock.system
  ): Harness = {
    val world = RuntimeFixtures.world()
    val nodes = Map(
      RuntimeFixtures.Ada -> GraphRow(
        Map(
          "nodeId" -> GraphValue.Text(RuntimeFixtures.Ada),
          "nodeLabel" -> GraphValue.Text("Researcher"),
          "sourceRunId" -> GraphValue.Text(RuntimeFixtures.SparkRun)
        )
      )
    )
    val graph = new ExplorableGraph(
      world.graph,
      nodes,
      Map(
        RuntimeFixtures.Ada -> adaCoauthors.reverse.zipWithIndex.map((id, i) => coauthorRow(id, i))
      )
    )
    val dynamo = new FlakyDynamo(new LocalDynamoDbClient())
    // The audit and result objects: the rag fixture store, or a given store (LocalObjectStore).
    val objects = new SyncObjects(localObjects.getOrElse(world.audits))
    val llm = new SlowLlm(llmOverride.getOrElse(new LocalRuleModel()), llmDelayMillis)
    val composition = ServiceComposition
      .build(
        config(syncMs, jobMs, idempotencyTtlSeconds),
        runtime,
        Backends(
          graph,
          world.directory,
          llm,
          objects,
          dynamo,
          Some(world.vectors),
          Some(RuntimeFixtures.semanticRun.embedder),
          Some(world.texts)
        ),
        auth,
        settings,
        clock
      )
      .fold(e => throw new AssertionError(e), identity)
    Harness(composition, dynamo, objects, graph, llm, world)
  }
}
