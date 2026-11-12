package scholarchain.adversarial

import java.util.concurrent.atomic.AtomicInteger

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.core.Fixtures
import scholarchain.core.model.QueryOutcome
import scholarchain.core.ports.*
import scholarchain.core.validation.Validation
import scholarchain.endtoend.RuntimeWorlds.{BfsPathGraph, Known, RecordingGraph, queryId}
import scholarchain.rag.runtime.LocalRuleModel
import scholarchain.storage.RetryPolicy
import scholarchain.storage.fakes.FakeNeptunedataClient
import scholarchain.storage.neptune.NeptuneGraphStore
import software.amazon.awssdk.awscore.exception.AwsErrorDetails
import software.amazon.awssdk.core.exception.ApiCallTimeoutException
import software.amazon.awssdk.services.neptunedata.NeptunedataClient
import software.amazon.awssdk.services.neptunedata.model.{
  ClientTimeoutException,
  ExecuteOpenCypherQueryRequest,
  ExecuteOpenCypherQueryResponse,
  TimeLimitExceededException
}

/**
 * NEPTUNE TIMEOUT INSIDE THE GRAPH ADAPTER (stage S12, Phase 11 step a, category 15).
 *
 * The existing timeout tests sit ABOVE the graph port (a sleeping port wrapper, the route timeout).
 * Here the timeout happens inside `NeptuneGraphStore`, at the SDK client: a test-local
 * `NeptunedataClient` wrapper (storage's `FakeNeptunedataClient` has only a throttle hook) throws
 * the SDK's own timeout exceptions, built the way the SDK unmarshals them (HTTP status and AWS
 * error code set), with a message that holds an ARN, an endpoint, an account number and a marker.
 *
 * EXPECTED VALUES come from the adapter's written contract (`AwsFailures` scaladoc: "a throttle and
 * a server failure always are [retried] ... everything else is reported as unclassified rather than
 * guessed at"; statuses 408 and 500 are in its retryable set), from the Neptune error table (query
 * timeout `TimeLimitExceededException` is HTTP 500, `ClientTimeoutException` is HTTP 408, both
 * retryable), and from the core contract of `StorageError` (no endpoint, ARN or account text). The
 * attempt count is the number of calls the wrapper counted, not a number the adapter reports.
 */
final class NeptuneTimeoutAdversarialSpec extends AnyFunSuite with Matchers {

  private val Internals =
    "query timed out on db-neptune-1.cluster-cxyz7731.us-east-1.neptune.amazonaws.com:8182 " +
      "for arn:aws:neptune-db:us-east-1:123456789012:cluster-ABCDEFGHIJ/* SECRET-MARKER-7731"

  /** Text that must never appear in an error, a gap or an audit. */
  private val Leaks = Vector(
    "amazonaws.com",
    "cluster-cxyz7731",
    ":8182",
    "arn:aws",
    "123456789012",
    "SECRET-MARKER-7731"
  )

  private def leaks(text: String): Vector[String] = Leaks.filter(text.contains)

  private def timeLimit(): Throwable =
    TimeLimitExceededException.builder
      .message(Internals)
      .detailedMessage(Internals)
      .code("TimeLimitExceededException")
      .statusCode(500)
      .awsErrorDetails(
        AwsErrorDetails.builder
          .errorCode("TimeLimitExceededException")
          .errorMessage(Internals)
          .serviceName("neptunedata")
          .build
      )
      .build

  private def clientTimeout(): Throwable =
    ClientTimeoutException.builder
      .message(Internals)
      .detailedMessage(Internals)
      .code("ClientTimeoutException")
      .statusCode(408)
      .awsErrorDetails(
        AwsErrorDetails.builder
          .errorCode("ClientTimeoutException")
          .errorMessage(Internals)
          .serviceName("neptunedata")
          .build
      )
      .build

  /**
   * A test-local SDK client: the first `failures` calls throw `failure()`, later calls reach the
   * known-graph fake. `calls` counts every call that reached this client.
   */
  private final class TimingOutClient(
      underlying: FakeNeptunedataClient,
      failures: Int,
      failure: () => Throwable
  ) extends NeptunedataClient {
    val calls = new AtomicInteger(0)
    def serviceName(): String = "neptunedata"
    def close(): Unit = ()
    override def executeOpenCypherQuery(
        request: ExecuteOpenCypherQueryRequest
    ): ExecuteOpenCypherQueryResponse = {
      val n = calls.incrementAndGet()
      if (n <= failures) throw failure()
      underlying.executeOpenCypherQuery(request)
    }
  }

  private val Always = Int.MaxValue

  private def store(client: NeptunedataClient, attempts: Int): NeptuneGraphStore =
    new NeptuneGraphStore(
      "scholarchain-graph",
      client,
      Fixtures.LoadRunId,
      RetryPolicy(attempts, 0L, 0L)
    )

  private def nodeRead(id: String): GraphRead =
    GraphRead
      .of(GraphQueryName.NodeById, Map("nodeId" -> GraphValue.Text(id)), 1)
      .fold(e => fail(e), identity)

  private def assertSafe(e: StorageError): org.scalatest.Assertion = {
    e.resource shouldBe "scholarchain-graph"
    withClue(e.render)(leaks(e.render) shouldBe empty)
    withClue(e.render)(Validation.validate(e).isRight shouldBe true)
  }

  test("a server-side query timeout (HTTP 500) is TRANSIENT, retried to the bound, and safe") {
    val client = new TimingOutClient(Known.neptune(), Always, () => timeLimit())
    val result = store(client, attempts = 3).read(nodeRead(Known.K.R1))
    val e = result.left.toOption.getOrElse(fail(s"a timed-out read returned $result"))
    e.kind shouldBe StorageErrorKind.Transient
    e.retryable shouldBe true
    // The bound: exactly maxAttempts calls reached the client, no more.
    client.calls.get shouldBe 3
    assertSafe(e)
  }

  test("a query timeout that clears before the bound returns the stored row after 3 calls") {
    val client = new TimingOutClient(Known.neptune(), 2, () => timeLimit())
    val result = store(client, attempts = 4).read(nodeRead(Known.K.R1))
    val rows = result.fold(e => fail(e.render), identity).rows
    rows.size shouldBe 1
    rows.head.values.get("nodeId") shouldBe Some(GraphValue.Text(Known.K.R1))
    client.calls.get shouldBe 3
  }

  test("a client timeout (HTTP 408 ClientTimeoutException) is TRANSIENT and retried to the bound") {
    val client = new TimingOutClient(Known.neptune(), Always, () => clientTimeout())
    val e = store(client, attempts = 2).read(nodeRead(Known.K.R2)).left.toOption.get
    e.kind shouldBe StorageErrorKind.Transient
    client.calls.get shouldBe 2
    assertSafe(e)
  }

  test(
    "an SDK ApiCallTimeoutException (the client's whole budget spent) is not retried and is safe"
  ) {
    // The SDK throws this after its own attempts are spent; it carries no status and no error code
    // and its retryable() is false, so under the adapter's rule it is unclassified, never retried.
    val client = new TimingOutClient(
      Known.neptune(),
      Always,
      () =>
        ApiCallTimeoutException.create(
          s"Client execution did not complete before the specified timeout: $Internals",
          new java.net.SocketTimeoutException(Internals)
        )
    )
    val e = store(client, attempts = 4).read(nodeRead(Known.K.R3)).left.toOption.get
    e.retryable shouldBe false
    client.calls.get shouldBe 1
    assertSafe(e)
  }

  test("an upsert whose existence read times out writes nothing and stops at the bound") {
    val fake = new FakeNeptunedataClient
    val client = new TimingOutClient(fake, Always, () => timeLimit())
    val e = store(client, attempts = 3).upsertNodes(Vector(Fixtures.node)).left.toOption.get
    e.kind shouldBe StorageErrorKind.Transient
    client.calls.get shouldBe 3
    fake.nodes shouldBe empty
    assertSafe(e)
  }

  test(
    "a query whose every Neptune call times out is not answered, and no gap or audit leaks internals"
  ) {
    val fake = Known.neptune()
    val client = new TimingOutClient(fake, Always, () => timeLimit())
    val adapter = store(client, attempts = 3)
    val base = Known.world(withSemantic = false)
    val w = base.copy(graph = new RecordingGraph(new BfsPathGraph(fake, adapter)))
    val r = w
      .workflow(new LocalRuleModel())
      .run(queryId(110_001), "How many distinct coauthors does Priya Raman have?")
      .fold(e => fail(e), identity)
    withClue(s"outcome ${r.outcome} failure ${r.failure}: ") {
      r.outcome should not be QueryOutcome.Answered
      r.answer shouldBe None
    }
    // Bounded: no more SDK calls than graph calls times the retry bound.
    client.calls.get should be > 0
    client.calls.get should be <= (w.config.limits.maxGraphCalls * 3)
    val texts = r.failure.toVector ++ r.evidence.toVector.flatMap(_.gaps) ++
      Vector(scholarchain.core.json.Json.encode(r.audit).fold(e => fail(e.message), identity))
    texts.foreach(t => withClue(t.take(400))(leaks(t) shouldBe empty))
  }
}
