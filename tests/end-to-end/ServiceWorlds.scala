package scholarchain.endtoend

import java.security.SecureRandom
import java.util.concurrent.{CyclicBarrier, TimeUnit}
import java.util.concurrent.atomic.{AtomicInteger, AtomicLong, AtomicReference}

import software.amazon.awssdk.services.dynamodb.DynamoDbClient
import software.amazon.awssdk.services.dynamodb.model.*

import scholarchain.core.config.{ScholarChainConfig, ScholarChainConfigLoader}
import scholarchain.core.model.*
import scholarchain.core.ports.*
import scholarchain.endtoend.RuntimeWorlds.{Known, World}
import scholarchain.rag.runtime.{LocalRuleModel, RuntimeClock, RuntimeConfig}
import scholarchain.services.{Backends, BreakerSettings, ServiceComposition, ServiceSettings}
import scholarchain.services.http.BearerAuth

/**
 * TEST-ENGINEER WIRING (stage S12, Phase 10 step f) of the REST services over the KNOWN GRAPH and
 * the real cross-module objects, through the services composition root only
 * (`ServiceComposition.build`). Nothing here is production code and nothing here computes an
 * expected value; the specs derive their expectations from the hand-drawn known graph (see
 * [[RuntimeWorlds.Known]]) and the decided rules.
 *
 * WHAT IS REAL AND WHAT IS A STAND-IN.
 *   - Routes, auth, idempotency, jobs, breakers, evidence, explain: the services module, unchanged.
 *   - Workflow: rag's `CollaborationWorkflow`, built by the composition root, with rag's
 *     `LocalRuleModel` (keyword rules, NOT a language model) unless a spec scripts a model.
 *   - Graph: the known-graph world's `NeptuneGraphStore` over storage's `FakeNeptunedataClient`
 *     (runtime statements answered by `AnalyticsReadModel`), with the test BFS stand-in for
 *     SHORTEST_COAUTHOR_PATH (RuntimeWorlds). The Neptune fake does NOT implement
 *     COAUTHORS_OF_RESEARCHER; [[SwitchGraph]] answers it from the known-graph edges (a TEST
 *     STAND-IN, so the neighbourhood routes are exercised over the known graph, not a Neptune
 *     statement).
 *   - Jobs, idempotency, bundles, sessions, evidence index: storage's production DynamoDB adapters,
 *     built by the composition root, over storage's `FakeDynamoDbClient` (the world's client).
 *   - Audit and result objects: storage's `S3ObjectStore` over `FakeS3Client` (the world's store).
 *   - Semantic retrieval: the Phase 8 embedding wiring with the feature-hashing embedder.
 *   - Tokens: generated in this JVM, never a real credential.
 */
object ServiceWorlds {

  private val random = new SecureRandom()

  /** A generated test token (random hex, valid only inside this test JVM). */
  def generatedToken(): String = {
    val b = new Array[Byte](24)
    random.nextBytes(b)
    "e2e-" + b.map(x => f"${x & 0xff}%02x").mkString
  }

  val QueryToken: String = generatedToken()
  val ReadToken: String = generatedToken()

  val auth: BearerAuth =
    BearerAuth
      .of(Some(QueryToken), Some(ReadToken))
      .fold(e => throw new AssertionError(e), identity)

  /** The core test configuration (dummy, non-secret values; configuration version 3). */
  lazy val baseConfig: ScholarChainConfig = {
    val url = getClass.getResource("/config/scholarchain-test.conf")
    require(url != null, "the core test configuration is not on the classpath")
    ScholarChainConfigLoader
      .load(Map(ScholarChainConfigLoader.ConfigFileEnv -> url.getPath), Map.empty)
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

  /** A clock the test moves by hand (breaker periods, key expiry); readings never advance it. */
  final class ManualClock(start: Long) extends RuntimeClock {
    private val now = new AtomicLong(start)
    def nowMillis(): Long = now.get()
    def advance(millis: Long): Unit = { val _ = now.addAndGet(millis) }
  }

  /**
   * A DynamoDB client decorator with failure injection per table (the SDK's own service exception,
   * status 503 = TRANSIENT for the adapter), call counts per table, and an optional barrier that
   * holds the first `parties` GetItem calls on one table until all of them arrived (to force the
   * idempotency race deterministically).
   */
  final class FlakyDynamo(underlying: DynamoDbClient) extends DynamoDbClient {
    val failingTables = new AtomicReference[Set[String]](Set.empty)
    val calls = new AtomicInteger(0)
    private val perTable = new java.util.concurrent.ConcurrentHashMap[String, AtomicInteger]()
    private val barrier = new AtomicReference[Option[(String, CyclicBarrier)]](None)

    def serviceName(): String = "dynamodb"
    def close(): Unit = ()

    def callsOn(table: String): Int = Option(perTable.get(table)).fold(0)(_.get())

    /** Holds the next `parties` reads of `table` until all `parties` arrived (or 1.5 s passed). */
    def armReadBarrier(table: String, parties: Int): Unit =
      // One-shot: the barrier action disarms it, so later reads (a loser's re-read) never wait.
      barrier.set(
        Some(table -> new CyclicBarrier(parties, () => { tripped.set(true); barrier.set(None) }))
      )

    /** True once an armed barrier released all its parties together. */
    val tripped = new java.util.concurrent.atomic.AtomicBoolean(false)
    def disarm(): Unit = barrier.set(None)

    private def check(table: String): Unit = {
      calls.incrementAndGet()
      perTable.computeIfAbsent(table, _ => new AtomicInteger(0)).incrementAndGet()
      if (failingTables.get().contains(table))
        throw DynamoDbException.builder().statusCode(503).message("fixture outage").build()
    }

    /** Tables whose puts wait this long (milliseconds) before reaching the client. */
    val putDelay = new AtomicReference[Map[String, Long]](Map.empty)

    /**
     * Tables whose every put is sent TWICE (an ambiguous put the SDK retried): the first applies,
     * the second meets its own write and the client sees the second's answer (a condition failure
     * for a conditional put).
     */
    val duplicatePuts = new AtomicReference[Set[String]](Set.empty)

    override def putItem(request: PutItemRequest): PutItemResponse = {
      check(request.tableName)
      putDelay.get().get(request.tableName).foreach(ms => Thread.sleep(ms))
      if (duplicatePuts.get().contains(request.tableName)) {
        val _ = underlying.putItem(request)
      }
      underlying.putItem(request)
    }
    override def getItem(request: GetItemRequest): GetItemResponse = {
      check(request.tableName)
      barrier.get().foreach { (t, b) =>
        if (t == request.tableName)
          try { val _ = b.await(1500L, TimeUnit.MILLISECONDS) }
          catch { case _: Exception => () }
      }
      underlying.getItem(request)
    }
    override def query(request: QueryRequest): QueryResponse = {
      check(request.tableName)
      underlying.query(request)
    }
  }

  /**
   * The world's graph with an outage switch, a per-template slow-down, a read counter, and the
   * COAUTHORS_OF_RESEARCHER stand-in (rows from the known-graph edges of the bound window, in the
   * production row shape, ordered by coauthor ID as the reviewed statement orders them).
   */
  final class SwitchGraph(underlying: GraphStorePort) extends GraphStorePort {
    @volatile var failing: Boolean = false
    @volatile var slow: Set[GraphQueryName] = Set.empty
    @volatile var slowMillis: Long = 0L

    /** When set, every read THROWS this message (a port defect with internals in its text). */
    @volatile var throwing: Option[String] = None

    /** When set, every read blocks on this latch (a hung downstream). */
    @volatile var hang: Option[java.util.concurrent.CountDownLatch] = None
    val reads = new AtomicInteger(0)
    def graphName: String = underlying.graphName

    private def text(r: GraphRead, k: String) =
      r.parameters.get(k).collect { case GraphValue.Text(v) => v }

    def read(r: GraphRead): StorageResult[GraphResult] = {
      reads.incrementAndGet()
      if (slow.contains(r.query)) Thread.sleep(slowMillis)
      // A hang: the read blocks until the test releases the latch (at most 60 s, a safety bound).
      hang.foreach(l => l.await(60L, java.util.concurrent.TimeUnit.SECONDS))
      throwing.foreach(m => throw new IllegalStateException(m))
      if (failing) Left(StorageError.transient(graphName, "fixture outage"))
      else if (r.query == GraphQueryName.CoauthorsOfResearcher) {
        val who = text(r, "researcherId").getOrElse("")
        val window = text(r, "windowId").getOrElse("")
        val rows =
          if (window != Known.Window) Vector.empty
          else
            Known.K.Edges
              .collect {
                case (a, b) if a == who => b -> Known.edgeId(a, b)
                case (a, b) if b == who => a -> Known.edgeId(a, b)
              }
              .sortWith((x, y) => scholarchain.core.json.Utf8Order.lt(x._1, y._1))
              .map((other, edge) =>
                GraphRow(
                  Map(
                    "coauthorId" -> GraphValue.Text(other),
                    "edgeId" -> GraphValue.Text(edge),
                    "jointPublicationCount" -> GraphValue.Integral(1L),
                    "firstCollaborationYear" -> GraphValue.Integral(2024L),
                    "lastCollaborationYear" -> GraphValue.Integral(2024L),
                    "evidencePointer" -> GraphValue.Text(s"known-graph:$edge")
                  )
                )
              )
        Right(GraphResult(r.query, rows.take(r.limit), rows.size > r.limit))
      } else underlying.read(r)
    }
    def upsertNodes(nodes: Vector[GraphNode]): StorageResult[GraphUpsertResult] =
      underlying.upsertNodes(nodes)
    def upsertEdges(edges: Vector[GraphEdge]): StorageResult[GraphUpsertResult] =
      underlying.upsertEdges(edges)
  }

  /** An object store with an outage switch and a call counter. */
  final class SwitchObjects(underlying: ObjectStorePort) extends ObjectStorePort {
    @volatile var failing: Boolean = false
    val calls = new AtomicInteger(0)
    private def guard[A](f: => StorageResult[A]): StorageResult[A] = {
      calls.incrementAndGet()
      if (failing) Left(StorageError.transient("fixture-objects", "fixture outage")) else f
    }
    def put(request: ObjectPutRequest): StorageResult[ObjectWriteResult] = guard(
      underlying.put(request)
    )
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

  /** A model decorator that counts calls by prompt, can wait, and can fail. */
  final class CountingLlm(underlying: LlmPort, delayMillis: Long = 0L) extends LlmPort {
    val calls = new AtomicInteger(0)
    private val byPrompt = new java.util.concurrent.ConcurrentHashMap[String, AtomicInteger]()
    def model: LlmModelRef = underlying.model
    def callsOf(prompt: String): Int = Option(byPrompt.get(prompt)).fold(0)(_.get())
    def complete(request: LlmRequest): Either[LlmError, LlmCompletion] = {
      calls.incrementAndGet()
      byPrompt.computeIfAbsent(request.promptName, _ => new AtomicInteger(0)).incrementAndGet()
      if (delayMillis > 0L) Thread.sleep(delayMillis)
      underlying.complete(request)
    }
  }

  /** One composed service over one known-graph world, and the switches under it. */
  final case class Harness(
      composition: ServiceComposition,
      world: World,
      config: ScholarChainConfig,
      runtime: RuntimeConfig,
      dynamo: FlakyDynamo,
      graph: SwitchGraph,
      objects: SwitchObjects,
      llm: CountingLlm,
      clock: RuntimeClock
  ) {
    def close(): Unit = composition.close()

    /** Every logical resource name a response must never show. */
    def resourceNames: Vector[String] =
      Vector(
        config.dynamodb.queryJobTable,
        config.dynamodb.idempotencyTable,
        config.dynamodb.evidenceIndexTable,
        config.dynamodb.evidenceBundleTable,
        config.dynamodb.querySessionTable,
        runtime.auditBucket
      )
  }

  /** The default runtime of the known graph, as the e2e and contract specs run it. */
  def knownRuntime: RuntimeConfig = Known.config

  def known(
      syncMs: Int = 15000,
      jobMs: Int = 120000,
      idempotencyTtlSeconds: Int = 86400,
      llm: LlmPort = new LocalRuleModel(),
      llmDelayMillis: Long = 0L,
      settings: ServiceSettings = ServiceSettings.default,
      clock: RuntimeClock = RuntimeClock.system,
      withSemantic: Boolean = true,
      dynamoClient: Option[DynamoDbClient] = None
  ): Harness = {
    val world = Known.world(withSemantic = withSemantic)
    val cfg = config(syncMs, jobMs, idempotencyTtlSeconds)
    val dynamo = new FlakyDynamo(dynamoClient.getOrElse(world.stores.dynamo))
    val graph = new SwitchGraph(world.graph)
    val objects = new SwitchObjects(world.stores.objects)
    val model = new CountingLlm(llm, llmDelayMillis)
    val composition = ServiceComposition
      .build(
        cfg,
        knownRuntime,
        Backends(
          graph,
          world.directory,
          model,
          objects,
          dynamo,
          world.semantic.map(_.vectors),
          world.semantic.map(_.embedder),
          world.semantic.map(_.texts)
        ),
        auth,
        settings,
        clock
      )
      .fold(e => throw new AssertionError(s"the composition did not build: $e"), identity)
    Harness(composition, world, cfg, knownRuntime, dynamo, graph, objects, model, clock)
  }

  /** Settings with a small breaker (2 failures, `openMillis`, 1 trial) for the cycle tests. */
  def smallBreaker(openMillis: Long): ServiceSettings =
    ServiceSettings.default.copy(breaker = BreakerSettings(2, openMillis, 1))
}
