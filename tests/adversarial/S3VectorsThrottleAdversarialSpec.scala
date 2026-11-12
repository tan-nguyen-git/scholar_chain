package scholarchain.adversarial

import java.util.concurrent.atomic.AtomicInteger

import scala.collection.mutable.ArrayBuffer

import org.scalatest.funsuite.AnyFunSuite
import scholarchain.contracts.EmbeddingWiring
import scholarchain.core.Fixtures
import scholarchain.core.model.*
import scholarchain.core.ports.*
import scholarchain.core.validation.Validation
import scholarchain.endtoend.RuntimeWorlds.{Known, SemanticPorts, queryId}
import scholarchain.endtoend.{ServiceRouteSupport, ServiceWorlds}
import scholarchain.rag.runtime.{LocalRuleModel, RuntimeClock, WorkflowResult}
import scholarchain.services.{Backends, ServiceComposition, ServiceSettings}
import scholarchain.services.api.QueryResponse
import scholarchain.storage.RetryPolicy
import scholarchain.storage.embedding.EmbeddingKit
import scholarchain.storage.fakes.FakeS3VectorsClient
import scholarchain.storage.vectors.S3VectorsStore
import software.amazon.awssdk.awscore.exception.AwsErrorDetails
import software.amazon.awssdk.services.s3vectors.S3VectorsClient
import software.amazon.awssdk.services.s3vectors.model.*
import upickle.default.read

/**
 * S3 VECTORS THROTTLING AND TRANSIENT FAILURE (stage S12, Phase 11 step a, category 17).
 *
 * The existing tests throttle `putVectors` only, and only until it succeeds. Here a test-local
 * `S3VectorsClient` wrapper over storage's `FakeS3VectorsClient` fails `queryVectors` and
 * `getVectors` with the SDK's own exceptions (HTTP status and AWS error code set, a message that
 * holds an ARN, an endpoint, an account number and a marker), and the failure is followed from the
 * vector store, through the runtime's semantic context agent (inside the real workflow), to the
 * REST API.
 *
 * EXPECTED VALUES: the attempt bound is the `RetryPolicy` the test passes; the counts are the calls
 * the wrapper saw. Throttling (429, `TooManyRequestsException`) is LIMIT_EXCEEDED and a server
 * failure (500, 503) is TRANSIENT, both retryable, by the adapter's written rule. "Semantic context
 * alone never answers" (CollaborationWorkflow scaladoc): the graph answer of the same question with
 * a healthy vector store is the oracle for the answer under a vector outage.
 */
final class S3VectorsThrottleAdversarialSpec extends AnyFunSuite with ServiceRouteSupport {

  private val Internals =
    "Rate exceeded for arn:aws:s3vectors:us-east-1:123456789012:bucket/scholarchain-summaries " +
      "at https://s3vectors.us-east-1.api.aws SECRET-MARKER-4410"

  /**
   * Text no storage error or runtime gap may hold. The core `StorageError` contract allows the
   * failure's simple CLASS NAME in an operator-facing detail, so a class name is not listed here.
   */
  private val Leaks =
    Vector("arn:aws", "123456789012", "api.aws", "https://", "SECRET-MARKER-4410")

  /**
   * Text no API response body may hold: the above, plus class names, as the suite's existing rule
   * for client-facing text (`ServiceRouteSupport.forbidden`, "leak no internals (stack text, class
   * or file names ...)" in ServiceHttpAdversarialSpec).
   */
  private val ApiLeaks = Leaks ++ Vector("Exception")

  private def leaksIn(text: String): Vector[String] = Leaks.filter(text.contains)

  private def details(code: String) =
    AwsErrorDetails.builder.errorCode(code).errorMessage(Internals).serviceName("S3Vectors").build

  private def throttle(): Throwable =
    TooManyRequestsException.builder
      .message(Internals)
      .statusCode(429)
      .awsErrorDetails(details("TooManyRequestsException"))
      .build

  private def unavailable(): Throwable =
    ServiceUnavailableException.builder
      .message(Internals)
      .statusCode(503)
      .awsErrorDetails(details("ServiceUnavailableException"))
      .build

  private def internal(): Throwable =
    InternalServerException.builder
      .message(Internals)
      .statusCode(500)
      .awsErrorDetails(details("InternalServerException"))
      .build

  /** Per-operation failure injection over the storage fake; every call is counted. */
  private final class FlakyVectors(underlying: FakeS3VectorsClient) extends S3VectorsClient {
    val queryCalls = new AtomicInteger(0)
    val getCalls = new AtomicInteger(0)
    val putCalls = new AtomicInteger(0)
    @volatile var queryFailures: Int = 0
    @volatile var getFailures: Int = 0
    @volatile var failure: () => Throwable = () => throttle()
    def serviceName(): String = "s3vectors"
    def close(): Unit = ()
    override def createIndex(r: CreateIndexRequest): CreateIndexResponse = underlying.createIndex(r)
    override def getIndex(r: GetIndexRequest): GetIndexResponse = underlying.getIndex(r)
    override def putVectors(r: PutVectorsRequest): PutVectorsResponse = {
      putCalls.incrementAndGet()
      underlying.putVectors(r)
    }
    override def getVectors(r: GetVectorsRequest): GetVectorsResponse =
      if (getCalls.incrementAndGet() <= getFailures) throw failure()
      else underlying.getVectors(r)
    override def queryVectors(r: QueryVectorsRequest): QueryVectorsResponse =
      if (queryCalls.incrementAndGet() <= queryFailures) throw failure()
      else underlying.queryVectors(r)
  }

  private val Always = Int.MaxValue

  /** The known-graph descriptive corpus, ingested once into a rig of this suite. */
  private lazy val staged = EmbeddingWiring.stage(Known.corpus())
  private lazy val rig = {
    val r = EmbeddingWiring.rigFor(staged)
    val _ = EmbeddingWiring.ingest(r, staged)
    r
  }

  private def store(flaky: FlakyVectors, attempts: Int): S3VectorsStore =
    new S3VectorsStore(
      rig.targets.bucketFor(staged.embedder.model.label),
      flaky,
      rig.objects,
      EmbeddingKit.IdentityBucket,
      RetryPolicy(attempts, 0L, 0L)
    )

  private def profileQuery(text: String): VectorQuery =
    VectorQuery(
      VectorIndexName.ResearcherProfileV1,
      staged.embedder.embed(Vector(text)).fold(e => fail(e.render), _.head),
      3,
      VectorFilter.empty,
      includeMetadata = true
    )

  private def assertSafe(e: StorageError) = {
    withClue(e.render)(leaksIn(e.render) shouldBe empty)
    withClue(e.render)(Validation.validate(e).isRight shouldBe true)
  }

  // ---- the vector store -----------------------------------------------------------------------

  test("a throttled query is retried, then succeeds with the same matches as an unthrottled one") {
    val healthy = store(new FlakyVectors(rig.vectorsClient), 4)
      .query(profileQuery("Priya Raman"))
      .fold(e => fail(e.render), identity)
    val flaky = new FlakyVectors(rig.vectorsClient)
    flaky.queryFailures = 2
    val retried = store(flaky, 4)
      .query(profileQuery("Priya Raman"))
      .fold(e => fail(e.render), identity)
    flaky.queryCalls.get shouldBe 3
    healthy should not be empty
    retried.map(_.vectorKey) shouldBe healthy.map(_.vectorKey)
  }

  test("throttling that outlasts the retry bound is LIMIT_EXCEEDED after exactly the bound, safe") {
    val flaky = new FlakyVectors(rig.vectorsClient)
    flaky.queryFailures = Always
    val e = store(flaky, 4).query(profileQuery("Mira Okafor")).left.toOption.get
    e.kind shouldBe StorageErrorKind.LimitExceeded
    e.retryable shouldBe true
    flaky.queryCalls.get shouldBe 4
    assertSafe(e)
  }

  test("a 503 and a 500 on query are TRANSIENT (not throttling), retried to the bound, safe") {
    Vector[() => Throwable](() => unavailable(), () => internal()).foreach { f =>
      val flaky = new FlakyVectors(rig.vectorsClient)
      flaky.failure = f
      flaky.queryFailures = Always
      val e = store(flaky, 3).query(profileQuery("Kenji Watanabe")).left.toOption.get
      e.kind shouldBe StorageErrorKind.Transient
      flaky.queryCalls.get shouldBe 3
      assertSafe(e)
    }
  }

  test("throttled getVectors beyond the bound during an upsert: refused, nothing is written") {
    val vectors = new FakeS3VectorsClient
    val flaky = new FlakyVectors(vectors)
    val bucket = "scholarchain-summaries"
    val objects =
      new scholarchain.storage.s3.S3ObjectStore(new scholarchain.storage.fakes.FakeS3Client)
    val s = new S3VectorsStore(bucket, flaky, objects, "scholarchain-graph", RetryPolicy(3, 0L, 0L))
    val spec = Fixtures.vectorIndexSpec.copy(vectorBucket = bucket)
    s.createIndex(spec).fold(e => fail(e.render), identity)
    flaky.getFailures = Always
    val e = s.upsert(spec.indexName, Vector(Fixtures.vectorRecord)).left.toOption.get
    e.kind shouldBe StorageErrorKind.LimitExceeded
    flaky.getCalls.get shouldBe 3
    flaky.putCalls.get shouldBe 0
    vectors.vectorCount(bucket, spec.indexName.wire) shouldBe 0
    assertSafe(e)
  }

  // ---- the semantic context agent, inside the real workflow -----------------------------------

  private val Question = "How many distinct coauthors does Priya Raman have?"

  private def runWith(vectors: VectorStorePort, n: Int): WorkflowResult = {
    val base = Known.world(withSemantic = false)
    val w = base.copy(semantic = Some(SemanticPorts(vectors, staged.embedder, rig.objects, 0L)))
    w.workflow(new LocalRuleModel()).run(queryId(n), Question).fold(e => fail(e), identity)
  }

  test(
    "a vector outage past the bound: the agent reports a safe gap, no semantic item, same graph answer"
  ) {
    val healthy = runWith(store(new FlakyVectors(rig.vectorsClient), 3), 111_001)
    val flaky = new FlakyVectors(rig.vectorsClient)
    flaky.queryFailures = Always
    val r = runWith(store(flaky, 3), 111_002)
    // Non-vacuous: the healthy run did retrieve semantic context for this question.
    healthy.semantic.toVector.flatMap(_.items) should not be empty
    healthy.outcome shouldBe QueryOutcome.Answered
    val sem = r.semantic.getOrElse(fail("no semantic outcome recorded"))
    sem.items shouldBe empty
    sem.hits shouldBe empty
    sem.gaps.exists(g => g.contains("vector query failed") && g.contains("LIMIT_EXCEEDED")) shouldBe
      true
    (sem.gaps ++ r.evidence.toVector.flatMap(_.gaps)).foreach(g =>
      withClue(g)(leaksIn(g) shouldBe empty)
    )
    // Every planned index query stopped at the bound: calls are a multiple of 3, and not zero.
    flaky.queryCalls.get should be > 0
    (flaky.queryCalls.get % 3) shouldBe 0
    // The answer is the graph's: the same shown claims as with a healthy vector store.
    r.outcome shouldBe QueryOutcome.Answered
    r.answer.get.claims.map(_.text) shouldBe healthy.answer.get.claims.map(_.text)
    r.evidence.get.semanticEvidenceIds shouldBe empty
  }

  // ---- the REST API ---------------------------------------------------------------------------

  private val compositions = ArrayBuffer.empty[ServiceComposition]

  override def afterAll(): Unit = {
    compositions.foreach(c => scala.util.Try(c.close()))
    super.afterAll()
  }

  /** A composed service whose vector store is the throttled S3 Vectors adapter; its response. */
  private def throttledApiAnswer(): (Int, String, FlakyVectors) = {
    val flaky = new FlakyVectors(rig.vectorsClient)
    flaky.queryFailures = Always
    val world = Known.world(withSemantic = false)
    val composition = ServiceComposition
      .build(
        ServiceWorlds.config(),
        ServiceWorlds.knownRuntime,
        Backends(
          world.graph,
          world.directory,
          new LocalRuleModel(),
          world.stores.objects,
          world.stores.dynamo,
          Some(store(flaky, 3)),
          Some(staged.embedder),
          Some(rig.objects)
        ),
        ServiceWorlds.auth,
        ServiceSettings.default,
        RuntimeClock.system
      )
      .fold(e => fail(s"the composition did not build: $e"), identity)
    compositions += composition
    var seen: (Int, String) = (0, "")
    postQuery(queryBody(Question), queryAuth, keyHeader(newKey())) ~>
      composition.routes.route ~> check {
        seen = (status.intValue, responseAs[String])
      }
    (seen._1, seen._2, flaky)
  }

  test("over the API, a throttled vector store still answers from the graph and leaks no secret") {
    val (status, body, flaky) = throttledApiAnswer()
    withClue(body)(status shouldBe 200)
    val q = read[QueryResponse](body)
    q.outcome shouldBe "ANSWERED"
    q.answer.map(_.claims.nonEmpty) shouldBe Some(true)
    withClue(body)(leaksIn(body) shouldBe empty)
    Vector(ServiceWorlds.QueryToken, ServiceWorlds.ReadToken).foreach(t =>
      body should not include t
    )
    flaky.queryCalls.get should be > 0
  }

  test("over the API, the answer text names no SDK exception class of the vector outage") {
    val (status, body, _) = throttledApiAnswer()
    withClue(body)(status shouldBe 200)
    val shown = read[QueryResponse](body).answer.toVector
      .flatMap(a => a.summary +: (a.uncertainty.toVector ++ a.claims.map(_.text)))
    shown should not be empty
    shown.foreach(t => withClue(t)(ApiLeaks.filter(t.contains) shouldBe empty))
  }
}
