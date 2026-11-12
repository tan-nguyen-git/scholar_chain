package scholarchain.adversarial

import java.util.concurrent.CountDownLatch

import scala.concurrent.{Await, Future}
import scala.concurrent.duration.*

import org.apache.pekko.http.scaladsl.model.*
import org.apache.pekko.http.scaladsl.server.Route
import org.scalatest.funsuite.AnyFunSuite
import scholarchain.core.model.*
import scholarchain.core.ports.{LlmCompletion, LlmError, LlmPort, LlmRequest}
import scholarchain.endtoend.{ServiceRouteSupport, ServiceWorlds}
import scholarchain.endtoend.RuntimeWorlds.Known
import scholarchain.endtoend.ServiceWorlds.{Harness, ManualClock}
import scholarchain.rag.runtime.{LocalRuleModel, PromptRegistry}
import scholarchain.services.{RouteTimeouts, ServiceSettings}
import scholarchain.services.api.*
import scholarchain.services.app.{ExplainService, ResultStore}
import scholarchain.services.resilience.Downstream
import upickle.default.read

/**
 * THE CODE-REVIEW FIXES OF PHASE 10, TESTED ACROSS MODULES (stage S12, step f2; reviewer finding L5
 * asked for these tests): M1 bounded blocking pool and readiness re-probe suppression, M2 a hung
 * call (and a hung half-open trial) counts as a breaker failure and cannot lock the breaker, M3 a
 * replayed key of a failed job is `409 IDEMPOTENCY_KEY_FAILED` with no Retry-After, M4 an admission
 * that times out still runs its job, M5 an answer whose audit or evidence index is incomplete fails
 * closed, L1 a result that arrives after the deadline is never a success, L2 an ambiguous
 * (repeated) put that the store answers UNCHANGED is the same write.
 *
 * Wiring: ServiceWorlds (services composition over the known graph, storage's DynamoDB and S3
 * adapters on their fakes, rag's workflow). Expectations come from the decided behaviour listed in
 * the step f2 work order, not from the services code.
 *
 * TIMING. Hangs are latches the test releases, never sleeps. Route timeouts used: 300 ms (M2), 1500
 * ms (M1), 200 ms admission (M4, with a 600 ms put delay: margin 400 ms), 250 ms job deadline with
 * a 600 ms model delay (M3, margin 350 ms). Breaker periods and the L1 deadline use a manual clock,
 * so they do not depend on wall time.
 */
final class ServiceReviewFixesSpec extends AnyFunSuite with ServiceRouteSupport {
  private val K = Known.K
  private val Priya = "How many distinct coauthors does Priya Raman have?"

  private def route(h: Harness) = h.composition.routes.route

  private final case class Seen(status: Int, body: String, headers: Seq[HttpHeader]) {
    def header(n: String): Option[String] = headers.find(_.is(n.toLowerCase)).map(_.value)
  }

  private def send(h: Harness, req: HttpRequest): Seen = {
    var s: Seen = null
    req ~> route(h) ~> check { s = Seen(status.intValue, responseAs[String], headers) }
    s
  }

  /** Concurrent requests through the composed route (each its own future). */
  private def concurrently(h: Harness, reqs: Vector[HttpRequest]): Vector[Seen] = {
    val fn = Route.toFunction(route(h))
    given scala.concurrent.ExecutionContext = system.dispatcher
    val fs = reqs.map(r =>
      fn(r).flatMap(resp =>
        resp.entity
          .toStrict(20.seconds)
          .map(e => Seen(resp.status.intValue, e.data.utf8String, resp.headers))
      )
    )
    Await.result(Future.sequence(fs), 60.seconds)
  }

  private def waitUntil(millis: Long)(cond: => Boolean): Boolean = {
    val end = System.currentTimeMillis() + millis
    while (!cond && System.currentTimeMillis() < end) Thread.sleep(25L)
    cond
  }

  private def gauge(h: Harness): Int = {
    val m = send(h, Get("/metrics").withHeaders(readAuth)).body
    "scholarchain_breaker_state\\{downstream=\"graph\"\\} (\\d)".r
      .findFirstMatchIn(m)
      .map(_.group(1).toInt)
      .getOrElse(fail(s"no graph breaker gauge in $m"))
  }

  // ---- M1: the bounded blocking pool -----------------------------------------------------------

  test("M1: a hung downstream fills 2 threads and 2 queue slots; the rest are 503 SERVICE_BUSY") {
    val settings = ServiceSettings.default.copy(
      blockingThreads = 2,
      blockingQueue = 2,
      timeouts = RouteTimeouts.default.copy(graphNodeMillis = 1500L)
    )
    val h = open(ServiceWorlds.known(settings = settings))
    val latch = new CountDownLatch(1)
    h.graph.hang = Some(latch)
    val seen =
      try concurrently(h, Vector.fill(10)(Get(s"/v1/graph/nodes/${K.R3}").withHeaders(readAuth)))
      finally ()
    val codes = seen.map(s => s.status -> read[ErrorBody](s.body).code)
    withClue(s"responses: $codes\n") {
      // Decided: 2 running + 2 queued time out (504); the other 6 are refused at once (503).
      codes.count(_ == (503 -> "SERVICE_BUSY")) shouldBe 6
      codes.count(_ == (504 -> "TIMED_OUT")) shouldBe 4
    }
    seen.filter(_.status == 503).foreach { s =>
      read[ErrorBody](s.body).retryable shouldBe true
      s.header("Retry-After") should not be empty
      assertNoLeak(h, s.body)
    }
    // The 2 queued requests were removed when their route timed out: they never called the graph.
    latch.countDown()
    h.graph.hang = None
    waitUntil(3000L)(false)
    h.graph.reads.get shouldBe 2
    // The pool is free again.
    send(h, Get(s"/v1/graph/nodes/${K.R3}").withHeaders(readAuth)).status shouldBe 200
  }

  test("M1: /readyz does not queue a second probe of a downstream whose probe still runs") {
    val h = open(ServiceWorlds.known())
    val latch = new CountDownLatch(1)
    h.graph.hang = Some(latch)
    val before = h.graph.reads.get
    val first = send(h, Get("/readyz"))
    first.status shouldBe 503
    read[ReadinessFailure](first.body).checks.find(_.name == "graph").map(_.status) shouldBe
      Some("timed-out")
    val second = send(h, Get("/readyz"))
    second.status shouldBe 503
    read[ReadinessFailure](second.body).checks.find(_.name == "graph").map(_.status) shouldBe
      Some("still-running")
    h.graph.reads.get - before shouldBe 1
    assertNoLeak(h, first.body + second.body)
    latch.countDown()
    h.graph.hang = None
    withClue("readiness never recovered after the hung probe finished: ") {
      waitUntil(10000L)(send(h, Get("/readyz")).status == 200) shouldBe true
    }
  }

  // ---- M2: hangs count as breaker failures; a hung half-open trial cannot lock it --------------

  test("M2: hung calls open the breaker, a hung half-open trial re-opens it, and it still closes") {
    val clock = new ManualClock(1_800_000_000_000L)
    val openMillis = 60000L
    val settings = ServiceWorlds
      .smallBreaker(openMillis)
      .copy(timeouts = RouteTimeouts.default.copy(graphNodeMillis = 300L))
    val h = open(ServiceWorlds.known(clock = clock, settings = settings))
    val breaker = h.composition.resilience.breaker(Downstream.Graph)
    val node = Get(s"/v1/graph/nodes/${K.R3}").withHeaders(readAuth)
    val latch = new CountDownLatch(1)
    h.graph.hang = Some(latch)
    // CLOSED: two hung calls, each given up by its route, are two failures: the threshold.
    (1 to 2).foreach(_ => send(h, node).status shouldBe 504)
    gauge(h) shouldBe 1
    breaker.abandoned should be >= 2L
    // HALF_OPEN: the one trial hangs too; its route gives up, it counts as a failure, OPEN again.
    clock.advance(openMillis)
    gauge(h) shouldBe 2
    send(h, node).status shouldBe 504
    gauge(h) shouldBe 1
    breaker.trialsInFlight shouldBe 0
    // The hung calls return late, successfully: their verdicts were already given; nothing moves.
    latch.countDown()
    h.graph.hang = None
    waitUntil(500L)(false)
    gauge(h) shouldBe 1
    // HALF_OPEN again; a healthy trial closes it.
    clock.advance(openMillis)
    gauge(h) shouldBe 2
    send(h, node).status shouldBe 200
    gauge(h) shouldBe 0
  }

  // ---- M3: a replayed key of a failed job ------------------------------------------------------

  test("M3: replaying the key of a TIMED_OUT job is 409 IDEMPOTENCY_KEY_FAILED, no Retry-After") {
    val h = open(ServiceWorlds.known(syncMs = 50, jobMs = 250, llmDelayMillis = 600L))
    val key = newKey()
    val first = send(h, postQuery(queryBody(Priya), queryAuth, keyHeader(key)))
    first.status shouldBe 202
    val jobId = read[AcceptedResponse](first.body).jobId
    awaitJob(h, jobId)(_("state").str == "FAILED")("error")("code").str shouldBe "TIMED_OUT"
    val runs = h.llm.callsOf(PromptRegistry.PlannerName)
    val replay = send(h, postQuery(queryBody(Priya), queryAuth, keyHeader(key)))
    withClue(replay.body) {
      replay.status shouldBe 409
      val e = read[ErrorBody](replay.body)
      e.code shouldBe "IDEMPOTENCY_KEY_FAILED"
      e.retryable shouldBe false
      replay.header("Retry-After") shouldBe None
      replay.header("X-Trace-Id") shouldBe Some(e.traceId)
      replay.body should not include key
      assertNoLeak(h, replay.body)
    }
    h.llm.callsOf(PromptRegistry.PlannerName) shouldBe runs
    // The result route still states the job's own failure.
    send(h, Get(s"/v1/jobs/$jobId/result").withHeaders(readAuth)).status shouldBe 504
  }

  test("M3: replaying the key of a job that FAILED on a dependency is also 409, not 503") {
    val h = open(ServiceWorlds.known())
    h.dynamo.failingTables.set(Set(h.config.dynamodb.evidenceIndexTable))
    val key = newKey()
    val first = send(h, postQuery(queryBody(Priya), queryAuth, keyHeader(key)))
    first.status shouldBe 503
    read[ErrorBody](first.body).code shouldBe "DOWNSTREAM_UNAVAILABLE"
    h.dynamo.failingTables.set(Set.empty)
    val replay = send(h, postQuery(queryBody(Priya), queryAuth, keyHeader(key)))
    replay.status shouldBe 409
    read[ErrorBody](replay.body).code shouldBe "IDEMPOTENCY_KEY_FAILED"
    replay.header("Retry-After") shouldBe None
    // A new key runs the query again, now successfully.
    send(h, postQuery(queryBody(Priya), queryAuth, keyHeader(newKey()))).status shouldBe 200
  }

  // ---- M4: admission timeout ---------------------------------------------------------------------

  test("M4: an admission that times out still runs its job; a replay returns that job") {
    val settings =
      ServiceSettings.default.copy(timeouts = RouteTimeouts.default.copy(storeCallMillis = 200L))
    val h = open(ServiceWorlds.known(settings = settings))
    h.dynamo.putDelay.set(Map(h.config.dynamodb.idempotencyTable -> 600L))
    val key = newKey()
    val first = send(h, postQuery(queryBody(Priya), queryAuth, keyHeader(key)))
    withClue(first.body)(first.status shouldBe 504)
    read[ErrorBody](first.body).code shouldBe "TIMED_OUT"
    h.dynamo.putDelay.set(Map.empty)
    // The admission went on: one job, one record naming it, and the job runs to the end.
    withClue("the admitted job never finished: ") {
      waitUntil(20000L)(storedJobs(h).exists(_.state.terminal)) shouldBe true
    }
    val jobs = storedJobs(h)
    jobs.size shouldBe 1
    jobs.head.state shouldBe QueryJobState.Succeeded
    h.world.stores.dynamo.items(h.config.dynamodb.idempotencyTable).size shouldBe 1
    val replay = send(h, postQuery(queryBody(Priya), queryAuth, keyHeader(key)))
    withClue(replay.body)(replay.status shouldBe 200)
    read[QueryResponse](replay.body).jobId shouldBe jobs.head.jobId
    replay.header("Idempotent-Replayed") shouldBe Some("true")
    h.llm.callsOf(PromptRegistry.PlannerName) shouldBe 1
  }

  // ---- M5: fail closed on an incomplete audit or evidence index ---------------------------------

  private def failsClosed(h: Harness): Unit = {
    val r = send(h, postQuery(queryBody(Priya), queryAuth, keyHeader(newKey())))
    withClue(r.body) {
      r.status shouldBe 503
      val e = read[ErrorBody](r.body)
      e.code shouldBe "DOWNSTREAM_UNAVAILABLE"
      ujson.read(r.body).obj.keySet should not contain "answer"
      ujson.read(r.body).obj.keySet should not contain "evidence"
      assertNoLeak(h, r.body)
    }
    val jobs = storedJobs(h)
    jobs.size shouldBe 1
    val j = jobs.head
    j.state shouldBe QueryJobState.Failed
    j.error.map(_.code) shouldBe Some(QueryJobErrorCode.DownstreamUnavailable)
    j.result.flatMap(_.answer) shouldBe None
    h.world.stores.s3.keys.map(_._2) should not contain ResultStore.answerKey(j.queryId)
    val result = send(h, Get(s"/v1/jobs/${j.jobId}/result").withHeaders(readAuth))
    result.status shouldBe 503
    ujson.read(result.body).obj.keySet should not contain "answer"
  }

  test("M5: an answer whose evidence index was not written fails closed: no answer, no links") {
    val h = open(ServiceWorlds.known())
    h.dynamo.failingTables.set(Set(h.config.dynamodb.evidenceIndexTable))
    failsClosed(h)
  }

  test("M5: an answer whose audit object was not written fails closed: no answer, no links") {
    val h = open(ServiceWorlds.known())
    h.objects.failing = true
    failsClosed(h)
  }

  // ---- L1: completion against the deadline -----------------------------------------------------

  test(
    "L1: a workflow that finishes after the job deadline is never SUCCEEDED; explain is qualified"
  ) {
    val clock = new ManualClock(1_800_000_000_000L)
    val jobMs = 120000
    // The model call takes (on the manual clock) longer than the whole job deadline.
    val late = new LlmPort {
      private val base = new LocalRuleModel()
      def model: LlmModelRef = base.model
      def complete(r: LlmRequest): Either[LlmError, LlmCompletion] = {
        if (r.promptName == PromptRegistry.SynthesisName) clock.advance(jobMs + 1000L)
        base.complete(r)
      }
    }
    val h = open(ServiceWorlds.known(jobMs = jobMs, llm = late, clock = clock))
    val key = newKey()
    val r = send(h, postQuery(queryBody(Priya), queryAuth, keyHeader(key)))
    withClue(r.body) {
      r.status shouldBe 504
      read[ErrorBody](r.body).code shouldBe "TIMED_OUT"
    }
    val jobs = storedJobs(h)
    jobs.size shouldBe 1
    val j = jobs.head
    j.state shouldBe QueryJobState.Failed
    j.error.map(_.code) shouldBe Some(QueryJobErrorCode.TimedOut)
    j.result.flatMap(_.answer) shouldBe None
    val view = read[JobView](send(h, Get(s"/v1/jobs/${j.jobId}").withHeaders(readAuth)).body)
    view.state shouldBe "FAILED"
    view.recordedState shouldBe "FAILED"
    send(h, Get(s"/v1/jobs/${j.jobId}/result").withHeaders(readAuth)).status shouldBe 504
    send(h, postQuery(queryBody(Priya), queryAuth, keyHeader(key))).status shouldBe 409
    // The audit may record the workflow's outcome; explain says it is not the job's state.
    val x = send(h, Get(s"/v1/explain/${j.queryId}").withHeaders(readAuth))
    if (x.status == 200)
      read[ExplainResponse](x.body).notes.headOption shouldBe Some(ExplainService.AuditNotJobNote)
    else x.status shouldBe 404
  }

  // ---- L2: an ambiguous put answered UNCHANGED -------------------------------------------------

  test("L2: every job and key put sent twice (the second sees UNCHANGED) still answers once") {
    val h = open(ServiceWorlds.known())
    h.dynamo.duplicatePuts.set(
      Set(h.config.dynamodb.queryJobTable, h.config.dynamodb.idempotencyTable)
    )
    val key = newKey()
    val r = send(h, postQuery(queryBody(Priya), queryAuth, keyHeader(key)))
    withClue(r.body)(r.status shouldBe 200)
    val q = read[QueryResponse](r.body)
    q.outcome shouldBe "ANSWERED"
    val jobs = storedJobs(h)
    jobs.map(_.jobId) shouldBe Vector(q.jobId)
    // ACCEPTED (1) -> RUNNING (2) -> SUCCEEDED (3): three writes, each stored once.
    jobs.head.state shouldBe QueryJobState.Succeeded
    jobs.head.revision shouldBe 3L
    h.world.stores.dynamo.items(h.config.dynamodb.idempotencyTable).size shouldBe 1
    val replay = send(h, postQuery(queryBody(Priya), queryAuth, keyHeader(key)))
    replay.status shouldBe 200
    read[QueryResponse](replay.body).jobId shouldBe q.jobId
    h.llm.callsOf(PromptRegistry.PlannerName) shouldBe 1
  }
}
