package scholarchain.endtoend

import java.nio.charset.StandardCharsets.UTF_8

import scala.collection.mutable.ArrayBuffer
import scala.concurrent.duration.*

import org.apache.pekko.http.scaladsl.model.*
import org.apache.pekko.http.scaladsl.model.headers.RawHeader
import org.apache.pekko.http.scaladsl.testkit.{RouteTestTimeout, ScalatestRouteTest}
import org.scalatest.{BeforeAndAfterAll, Suite}
import org.scalatest.matchers.should.Matchers
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.core.ports.ObjectRef
import scholarchain.endtoend.ServiceWorlds.Harness
import scholarchain.services.api.ErrorBody

/**
 * Shared helpers of the cross-module route specs (stage S12): in-process requests through the
 * composed services (pekko-http-testkit, no socket), typed-error checks, leak checks and the
 * persisted-state readers. Every expectation of a spec is written in the spec.
 */
trait ServiceRouteSupport extends ScalatestRouteTest with Matchers with BeforeAndAfterAll {
  this: Suite =>

  override def testConfigSource: String =
    "pekko.loglevel = ERROR\npekko.stdout-loglevel = ERROR"

  implicit val routeTimeout: RouteTestTimeout = RouteTestTimeout(30.seconds)

  private val opened = ArrayBuffer.empty[Harness]

  /** A composed known-graph service; closed after the suite. */
  def open(h: => Harness): Harness = synchronized {
    val x = h
    opened += x
    x
  }

  override def afterAll(): Unit = {
    opened.foreach(_.close())
    super.afterAll()
  }

  def bearer(token: String): HttpHeader = RawHeader("Authorization", s"Bearer $token")
  val queryAuth: HttpHeader = bearer(ServiceWorlds.QueryToken)
  val readAuth: HttpHeader = bearer(ServiceWorlds.ReadToken)
  def newKey(): String = java.util.UUID.randomUUID().toString
  def keyHeader(k: String): HttpHeader = RawHeader("Idempotency-Key", k)
  def jsonEntity(s: String): RequestEntity = HttpEntity(ContentTypes.`application/json`, s)

  def queryBody(question: String, mode: String = "AUTO"): String =
    ujson.write(ujson.Obj("question" -> question, "mode" -> mode))

  def postQuery(body: String, headers: HttpHeader*): HttpRequest =
    Post("/v1/query", jsonEntity(body)).withHeaders(headers.toList)

  def bodyJson: ujson.Value = ujson.read(responseAs[String])

  /**
   * Strings no error body, health, readiness or metrics page may show: the generated tokens, stack
   * and class text, store and bucket names, pointers, local paths and the fixtures' own failure
   * texts.
   */
  def forbidden(h: Harness): Vector[String] =
    Vector(
      ServiceWorlds.QueryToken,
      ServiceWorlds.ReadToken,
      "Exception",
      "\tat ",
      "scholarchain.",
      ".scala",
      "s3://",
      "/Users/",
      "/private/",
      "known-graph:",
      "fixture outage",
      "fixture failure",
      "DynamoDb",
      "Neptune",
      "pekko"
    ) ++ h.resourceNames

  def leaks(h: Harness, text: String): Vector[String] =
    forbidden(h).filter(f => text.contains(f))

  def assertNoLeak(h: Harness, text: String): Unit =
    withClue(s"leaked into '$text': ")(leaks(h, text) shouldBe empty)

  /**
   * The typed error body of the current response: decoded with the production codec, its IDs equal
   * the response headers, the trace ID is a W3C trace ID, and nothing forbidden is in it.
   */
  def typedError(h: Harness): ErrorBody = {
    val raw = responseAs[String]
    val e = upickle.default.read[ErrorBody](raw)
    header("X-Request-Id").map(_.value) shouldBe Some(e.requestId)
    header("X-Trace-Id").map(_.value) shouldBe Some(e.traceId)
    e.traceId should fullyMatch regex "[0-9a-f]{32}"
    e.requestId should fullyMatch regex "[A-Za-z0-9_-]{8,64}"
    assertNoLeak(h, raw)
    e
  }

  /** Polls the job until `done` holds or the time is up; returns the last job body. */
  def awaitJob(h: Harness, jobId: String, millis: Long = 20000L)(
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
      if (done(last)) finished = true else Thread.sleep(40L)
    }
    withClue(s"job did not finish in time: $last") { finished shouldBe true }
    last
  }

  /** Every DynamoDB table the composition writes. */
  def tables(h: Harness): Vector[String] = {
    val d = h.config.dynamodb
    Vector(
      d.queryJobTable,
      d.idempotencyTable,
      d.evidenceIndexTable,
      d.evidenceBundleTable,
      d.querySessionTable
    )
  }

  /** Every text persisted by the harness's stores: S3 object bodies and metadata, Dynamo items. */
  def persistedTexts(h: Harness): Vector[(String, String)] =
    h.world.stores.s3.keys.flatMap { (bucket, key) =>
      val o = h.world.stores.s3.stored(bucket, key).get
      Vector(s"$bucket/$key" -> new String(o.bytes, UTF_8)) ++
        o.metadata.toVector.map((k, v) => s"$bucket/$key#$k" -> v)
    } ++ tables(h).flatMap(t => h.world.stores.dynamo.items(t).map(i => t -> i.toString))

  /** The persisted audit object of a query, decoded with the core codec. */
  def storedAudit(h: Harness, queryId: String): QueryAudit = {
    val o = h.world.stores.objects
      .get(
        ObjectRef(h.runtime.auditBucket, scholarchain.rag.runtime.AuditStage.objectKey(queryId)),
        None
      )
      .fold(e => fail(e.render), identity)
    Json.decode[QueryAudit](o.content.utf8).fold(e => fail(e.message), identity)
  }

  /** The stored job records of the harness, decoded with the core codec through the adapter. */
  def storedJobs(h: Harness): Vector[QueryJob] =
    h.world.stores.dynamo
      .items(h.config.dynamodb.queryJobTable)
      .map { i =>
        val D = scholarchain.storage.dynamodb.DynamoItems
        val json = D.fromAttribute(i(D.RecordAttribute)).getOrElse(fail("no record attribute"))
        Json.decode[QueryJob](ujson.write(json)).fold(e => fail(e.message), identity)
      }
}
