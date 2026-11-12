package scholarchain.services

import scala.concurrent.{Await, Future}
import scala.concurrent.duration.*

import org.apache.pekko.http.scaladsl.model.*
import org.scalatest.wordspec.AnyWordSpec
import scholarchain.core.ports.GraphQueryName
import scholarchain.rag.runtime.RuntimeFixtures
import scholarchain.services.api.QueryRequest
import scholarchain.services.app.Submission
import scholarchain.services.http.BearerAuth

/**
 * Timeouts, downstream failures, the bounded workflow pool and the idempotency edge cases through
 * the services surface: a non-retryable downstream failure is 502, a slow graph read is bounded by
 * its route timeout (504), an unbounded traversal inside the workflow (finding F9) is bounded by
 * the job deadline and interrupted, two racing requests with one key share one job, a spent key is
 * 409, and a full pool is 503.
 */
final class ResilienceApiSpec extends AnyWordSpec with ApiSpecSupport {

  private val adaQuestion = "How many coauthors does Ada Lovelace have?"

  "a downstream that refuses the request" should {
    "map to 502 DOWNSTREAM_FAILED, not retryable" in {
      val h = open()
      h.dynamo.failStatus.set(400)
      h.dynamo.failingTables.set(Set(TestWorld.baseConfig.dynamodb.queryJobTable))
      Get("/v1/jobs/job-00000000-0000-4000-8000-000000000001").withHeaders(readAuth) ~>
        h.composition.routes.route ~> check {
          status shouldBe StatusCodes.BadGateway
          val e = errorBody()
          e.code shouldBe "DOWNSTREAM_FAILED"
          e.retryable shouldBe false
        }
    }
  }

  "the route timeout" should {
    "bound a slow neighbourhood read with 504 TIMED_OUT" in {
      val fast = ServiceSettings.default.copy(
        timeouts = ServiceSettings.default.timeouts.copy(graphNeighborsMillis = 150L)
      )
      val h = open(settings = fast)
      h.graph.slow = Set(GraphQueryName.CoauthorsOfResearcher)
      h.graph.slowMillis = 2000L
      val started = System.nanoTime()
      Get(s"/v1/graph/nodes/${RuntimeFixtures.Ada}/neighbors").withHeaders(readAuth) ~>
        h.composition.routes.route ~> check {
          status shouldBe StatusCodes.GatewayTimeout
          val e = errorBody()
          e.code shouldBe "TIMED_OUT"
          e.retryable shouldBe true
        }
      (System.nanoTime() - started) / 1000000L should be < 1500L
    }

    "bound an unbounded shortest-path traversal inside the workflow by the job deadline (F9)" in {
      val h = open(syncMs = 100, jobMs = 500)
      h.graph.slow = Set(GraphQueryName.ShortestCoauthorPath)
      h.graph.slowMillis = 10000L
      var jobId = ""
      val q = "What is the shortest path between Ada Lovelace and Barbara Liskov?"
      postQuery(
        queryBody(q),
        queryAuth,
        keyHeader(newKey())
      ) ~> h.composition.routes.route ~> check {
        status shouldBe StatusCodes.Accepted
        jobId = bodyJson("jobId").str
      }
      val started = System.currentTimeMillis()
      val job = awaitJob(h, jobId, 5000L)(_("recordedState").str == "FAILED")
      job("error")("code").str shouldBe "TIMED_OUT"
      (System.currentTimeMillis() - started) should be < 5000L
      // The workflow thread blocked in the traversal was interrupted at the deadline.
      val end = System.currentTimeMillis() + 2000L
      while (h.graph.interrupted.get() == 0 && System.currentTimeMillis() < end) Thread.sleep(20L)
      h.graph.interrupted.get() should be >= 1
    }
  }

  "the bounded workflow pool" should {
    "refuse a query with 503 SERVICE_BUSY when every worker and queue slot is taken" in {
      val one = ServiceSettings.default.copy(workflowThreads = 1, workflowQueue = 0)
      val h = open(llmDelayMillis = 1500L, settings = one)
      postQuery(queryBody(adaQuestion, "ASYNC"), queryAuth, keyHeader(newKey())) ~>
        h.composition.routes.route ~> check {
          status shouldBe StatusCodes.Accepted
        }
      postQuery(queryBody(adaQuestion, "ASYNC"), queryAuth, keyHeader(newKey())) ~>
        h.composition.routes.route ~> check {
          status shouldBe StatusCodes.ServiceUnavailable
          header("Retry-After").map(_.value) shouldBe Some("1")
          val e = errorBody()
          e.code shouldBe "SERVICE_BUSY"
          e.retryable shouldBe true
        }
    }
  }

  "idempotency edge cases" should {
    "give two racing requests with one key one job" in {
      val h = open(llmDelayMillis = 200L)
      val key = newKey()
      val req = QueryRequest.parse(queryBody(adaQuestion, "ASYNC"), 2000).toOption.get
      given scala.concurrent.ExecutionContext = scala.concurrent.ExecutionContext.global
      val both = Future.sequence(
        Vector.fill(2)(
          Future(h.composition.queries.submit(BearerAuth.QueryPrincipal, key, req)).flatten
        )
      )
      val results = Await.result(both, 20.seconds)
      val jobIds = results.map {
        case Right(Submission.Pending(a, _)) => a.jobId
        case Right(Submission.Done(r, _)) => r.jobId
        case other => fail(s"unexpected $other")
      }
      jobIds.distinct.size shouldBe 1
    }

    "refuse a spent key after its time-to-live with 409, never running it again" in {
      val h = open(idempotencyTtlSeconds = 1)
      val key = newKey()
      postQuery(
        queryBody(adaQuestion),
        queryAuth,
        keyHeader(key)
      ) ~> h.composition.routes.route ~> check {
        status shouldBe StatusCodes.OK
      }
      val calls = h.llm.calls.get()
      Thread.sleep(2100L)
      postQuery(
        queryBody(adaQuestion),
        queryAuth,
        keyHeader(key)
      ) ~> h.composition.routes.route ~> check {
        status shouldBe StatusCodes.Conflict
        errorBody().code shouldBe "IDEMPOTENCY_KEY_EXPIRED"
      }
      h.llm.calls.get() shouldBe calls
    }
  }
}
