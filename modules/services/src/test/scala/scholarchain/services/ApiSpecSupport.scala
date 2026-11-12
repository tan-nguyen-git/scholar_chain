package scholarchain.services

import scala.collection.mutable.ArrayBuffer
import scala.concurrent.duration.*

import org.apache.pekko.http.scaladsl.model.*
import org.apache.pekko.http.scaladsl.model.headers.RawHeader
import org.apache.pekko.http.scaladsl.testkit.{RouteTestTimeout, ScalatestRouteTest}
import org.scalatest.{BeforeAndAfterAll, Suite}
import org.scalatest.matchers.should.Matchers
import scholarchain.services.TestWorld.Harness
import scholarchain.services.api.ErrorBody

/** Shared helpers of the in-process route specs (pekko-http-testkit, no socket). */
trait ApiSpecSupport extends ScalatestRouteTest with Matchers with BeforeAndAfterAll {
  this: Suite =>

  override def testConfigSource: String =
    // ERROR: the testkit sends no Timeout-Access header, so every request would log a warning
    // about withRequestTimeoutResponse; the live-server spec exercises the real setting.
    "pekko.loglevel = ERROR\npekko.stdout-loglevel = ERROR"

  implicit val routeTimeout: RouteTestTimeout = RouteTestTimeout(30.seconds)

  private val opened = ArrayBuffer.empty[Harness]

  def open(
      syncMs: Int = 15000,
      jobMs: Int = 120000,
      llmDelayMillis: Long = 0L,
      settings: ServiceSettings = ServiceSettings.default,
      idempotencyTtlSeconds: Int = 86400
  ): Harness = synchronized {
    val h = TestWorld.harness(syncMs, jobMs, llmDelayMillis, settings, idempotencyTtlSeconds)
    opened += h
    h
  }

  override def afterAll(): Unit = {
    opened.foreach(_.close())
    super.afterAll()
  }

  def bearer(token: String): HttpHeader = RawHeader("Authorization", s"Bearer $token")
  val queryAuth: HttpHeader = bearer(TestWorld.QueryToken)
  val readAuth: HttpHeader = bearer(TestWorld.ReadToken)
  def newKey(): String = java.util.UUID.randomUUID().toString
  def keyHeader(k: String): HttpHeader = RawHeader("Idempotency-Key", k)
  def jsonEntity(s: String): RequestEntity = HttpEntity(ContentTypes.`application/json`, s)

  def queryBody(question: String, mode: String = "AUTO"): String =
    ujson.write(ujson.Obj("question" -> question, "mode" -> mode))

  def postQuery(body: String, headers: HttpHeader*): HttpRequest =
    Post("/v1/query", jsonEntity(body)).withHeaders(headers.toList)

  def bodyJson: ujson.Value = ujson.read(responseAs[String])

  /** The typed error body, checked against the response's ID headers. */
  def errorBody(): ErrorBody = {
    val raw = responseAs[String]
    val e = upickle.default.read[ErrorBody](raw)
    header("X-Request-Id").map(_.value) shouldBe Some(e.requestId)
    header("X-Trace-Id").map(_.value) shouldBe Some(e.traceId)
    e.traceId should fullyMatch regex "[0-9a-f]{32}"
    assertNoLeak(raw)
    e
  }

  /** Strings that must never appear in a response body or a metrics or health page. */
  def forbidden: Vector[String] = Vector(
    TestWorld.QueryToken,
    TestWorld.ReadToken,
    "Exception",
    "\tat ",
    "scholarchain.services.",
    "s3://",
    "/Users/",
    TestWorld.baseConfig.dynamodb.queryJobTable,
    TestWorld.baseConfig.dynamodb.idempotencyTable,
    TestWorld.baseConfig.dynamodb.evidenceIndexTable,
    TestWorld.runtime.auditBucket,
    "fixture outage",
    "fixture failure"
  )

  def assertNoLeak(text: String): Unit =
    forbidden.foreach(f => withClue(s"leaked '$f': ") { text.contains(f) shouldBe false })

  /** Polls the job until `done` holds or the time is up; returns the last job body. */
  def awaitJob(h: Harness, jobId: String, millis: Long = 15000L)(
      done: ujson.Value => Boolean
  ): ujson.Value = {
    val end = System.currentTimeMillis() + millis
    var last: ujson.Value = ujson.Null
    var finished = false
    while (!finished && System.currentTimeMillis() < end) {
      Get(s"/v1/jobs/$jobId").withHeaders(readAuth) ~> h.composition.routes.route ~> check {
        status shouldBe StatusCodes.OK
        last = bodyJson
      }
      if (done(last)) finished = true else Thread.sleep(50L)
    }
    withClue(s"job did not finish in time: $last") { finished shouldBe true }
    last
  }
}
