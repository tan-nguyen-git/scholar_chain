package scholarchain.adversarial

import java.io.ByteArrayOutputStream
import java.net.{InetSocketAddress, Socket, URI}
import java.net.http.{HttpClient, HttpRequest, HttpResponse}
import java.nio.charset.StandardCharsets.{ISO_8859_1, UTF_8}
import java.time.Duration

import scala.concurrent.Await
import scala.concurrent.duration.*

import org.apache.pekko.actor.ActorSystem
import org.apache.pekko.http.scaladsl.Http
import org.scalatest.BeforeAndAfterAll
import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.core.model.{QueryJobErrorCode, QueryJobState}
import scholarchain.endtoend.ServiceWorlds
import scholarchain.endtoend.ServiceWorlds.Harness
import scholarchain.rag.runtime.PromptRegistry
import scholarchain.services.{HttpServer, ServiceSettings}
import scholarchain.services.api.*
import upickle.default.read

/**
 * ADVERSARIAL TESTS OVER A REAL SOCKET (stage S12, Phase 10 step f): the composed services bound by
 * `HttpServer.bind` on 127.0.0.1, an ephemeral port, the production Pekko server settings
 * (`HttpServer.pekkoConfig`), stopped after the suite. Raw bytes are written to a plain socket so
 * the framing, header bytes and URI are exactly what an attacker sends; the concurrent race uses
 * the JDK HTTP client.
 */
final class ServiceSocketAdversarialSpec extends AnyFunSuite with Matchers with BeforeAndAfterAll {

  private final case class Live(h: Harness, system: ActorSystem, binding: Http.ServerBinding) {
    def port: Int = binding.localAddress.getPort
    def stop(): Unit = {
      Await.result(binding.unbind(), 10.seconds)
      h.close()
      val _ = Await.result(system.terminate(), 10.seconds)
    }
  }

  private val started = scala.collection.mutable.ArrayBuffer.empty[Live]

  private def live(h: => Harness): Live = synchronized {
    val harness = h
    val settings = ServiceSettings.default.copy(bindPort = 0)
    val system = ActorSystem(
      "socket-adversarial",
      HttpServer.pekkoConfig(settings, harness.config.operations.synchronousDeadlineMs.toLong)
    )
    val binding =
      Await.result(HttpServer.bind(harness.composition, settings)(using system), 30.seconds)
    binding.localAddress.getAddress.isLoopbackAddress shouldBe true
    val l = Live(harness, system, binding)
    started += l
    l
  }

  override def afterAll(): Unit = {
    started.foreach(l => scala.util.Try(l.stop()))
    super.afterAll()
  }

  // ---- a raw HTTP/1.1 exchange ------------------------------------------------------------------

  private final case class Raw(status: Int, headers: Vector[(String, String)], body: String) {
    def header(name: String): Option[String] =
      headers.collectFirst { case (n, v) if n.equalsIgnoreCase(name) => v }
  }

  private def raw(port: Int, request: Array[Byte]): Raw = {
    val s = new Socket()
    try {
      s.connect(new InetSocketAddress("127.0.0.1", port), 5000)
      s.setSoTimeout(15000)
      s.getOutputStream.write(request)
      s.getOutputStream.flush()
      val out = new ByteArrayOutputStream()
      val buf = new Array[Byte](8192)
      var n = 0
      var done = false
      while (!done) {
        n =
          try s.getInputStream.read(buf)
          catch { case _: java.net.SocketException => -1 }
        if (n < 0) done = true
        else {
          out.write(buf, 0, n)
          // Stop once one whole response (head and Content-Length body) has arrived.
          val text = new String(out.toByteArray, ISO_8859_1)
          val end = text.indexOf("\r\n\r\n")
          if (end >= 0) {
            val length = "(?im)^content-length:\\s*(\\d+)".r
              .findFirstMatchIn(text.substring(0, end))
              .map(_.group(1).toInt)
            if (length.exists(l => text.length - end - 4 >= l)) done = true
          }
        }
      }
      val text = new String(out.toByteArray, UTF_8)
      val end = text.indexOf("\r\n\r\n")
      withClue(s"no HTTP response head in '$text': ")(end should be >= 0)
      val lines = text.substring(0, end).split("\r\n").toVector
      val status = lines.head.split(' ')(1).toInt
      val headers = lines.tail.map { l =>
        val i = l.indexOf(':')
        l.substring(0, i).trim -> l.substring(i + 1).trim
      }
      Raw(status, headers, text.substring(end + 4))
    } finally s.close()
  }

  private def rawText(port: Int, request: String): Raw = raw(port, request.getBytes(UTF_8))

  private def auth(token: String) = s"Authorization: Bearer $token\r\n"

  private val Leaks =
    Vector("Exception", "\tat ", "scholarchain.", ".scala", "/Users/", "/private/")

  private def noLeak(h: Harness, r: Raw): Unit = {
    (Leaks ++ h.resourceNames ++ Vector(ServiceWorlds.QueryToken, ServiceWorlds.ReadToken))
      .foreach(x => withClue(s"'$x' in ${r.body}: ")(r.body.contains(x) shouldBe false))
    r.header("Server") shouldBe None
  }

  /** The typed error body of a raw response, with the IDs equal to the headers. */
  private def typed(r: Raw): ErrorBody = {
    val e = read[ErrorBody](r.body)
    r.header("X-Request-Id") shouldBe Some(e.requestId)
    r.header("X-Trace-Id") shouldBe Some(e.traceId)
    e.traceId should fullyMatch regex "[0-9a-f]{32}"
    e
  }

  private val Priya = "How many distinct coauthors does Priya Raman have?"
  private def body(q: String = Priya, mode: String = "AUTO") =
    ujson.write(ujson.Obj("question" -> q, "mode" -> mode))

  // ---- framing ----------------------------------------------------------------------------------

  test(
    "over the wire: chunked is 411, over the cap 413, wrong type 415, each typed; nothing runs"
  ) {
    val l = live(ServiceWorlds.known())
    val p = l.port
    val key = java.util.UUID.randomUUID().toString
    val payload = body()
    val chunk = f"${payload.getBytes(UTF_8).length}%x\r\n$payload\r\n0\r\n\r\n"
    val chunked = rawText(
      p,
      s"POST /v1/query HTTP/1.1\r\nHost: localhost\r\n${auth(ServiceWorlds.QueryToken)}" +
        s"Idempotency-Key: $key\r\nContent-Type: application/json\r\n" +
        s"Transfer-Encoding: chunked\r\nConnection: close\r\n\r\n$chunk"
    )
    withClue(chunked.body)(chunked.status shouldBe 411)
    typed(chunked).code shouldBe "LENGTH_REQUIRED"
    noLeak(l.h, chunked)
    val big = body("Q" * 20000)
    val tooLarge = rawText(
      p,
      s"POST /v1/query HTTP/1.1\r\nHost: localhost\r\n${auth(ServiceWorlds.QueryToken)}" +
        s"Idempotency-Key: ${java.util.UUID.randomUUID()}\r\nContent-Type: application/json\r\n" +
        s"Content-Length: ${big.length}\r\nConnection: close\r\n\r\n$big"
    )
    withClue(tooLarge.body)(tooLarge.status shouldBe 413)
    typed(tooLarge).code shouldBe "PAYLOAD_TOO_LARGE"
    noLeak(l.h, tooLarge)
    val text = rawText(
      p,
      s"POST /v1/query HTTP/1.1\r\nHost: localhost\r\n${auth(ServiceWorlds.QueryToken)}" +
        s"Idempotency-Key: ${java.util.UUID.randomUUID()}\r\nContent-Type: text/plain\r\n" +
        s"Content-Length: ${payload.length}\r\nConnection: close\r\n\r\n$payload"
    )
    text.status shouldBe 415
    typed(text).code shouldBe "UNSUPPORTED_MEDIA_TYPE"
    l.h.llm.calls.get shouldBe 0
    l.h.world.stores.dynamo.items(l.h.config.dynamodb.queryJobTable) shouldBe empty
  }

  // ---- raw bytes in the path and headers --------------------------------------------------------

  test("over the wire: traversal and control bytes in a path or header are refused, never echoed") {
    val l = live(ServiceWorlds.known())
    val p = l.port
    val reads = l.h.graph.reads.get
    val dynamo = l.h.dynamo.calls.get
    Vector(
      "/v1/evidence/../../../etc/passwd",
      "/v1/evidence/%2e%2e%2f%2e%2e%2fetc%2fpasswd",
      "/v1/jobs/..%5c..%5cpasswd/result",
      "/v1/explain/qry-00000000-0000-4000-8000-000000000001%00passwd",
      "/v1/graph/nodes/%0d%0aSet-Cookie:%20passwd=1"
    ).foreach { path =>
      val r = rawText(
        p,
        s"GET $path HTTP/1.1\r\nHost: localhost\r\n${auth(ServiceWorlds.ReadToken)}Connection: close\r\n\r\n"
      )
      withClue(s"$path -> ${r.status} ${r.body}: ") {
        Set(400, 404) should contain(r.status)
        r.body should not include "passwd"
        r.headers.exists(_._1.equalsIgnoreCase("set-cookie")) shouldBe false
        noLeak(l.h, r)
        val e = typed(r)
        Set("INVALID_ID", "NOT_FOUND") should contain(e.code)
      }
    }
    l.h.graph.reads.get shouldBe reads
    l.h.dynamo.calls.get shouldBe dynamo
    // Control bytes in a request-ID header: refused by the parser, or replaced and not echoed.
    val injected = "abc\u0001def\u007fghi"
    val r = rawText(
      p,
      s"GET /healthz HTTP/1.1\r\nHost: localhost\r\nX-Request-Id: $injected\r\n" +
        s"traceparent: 00-$injected-0000000000000001-01\r\nConnection: close\r\n\r\n"
    )
    withClue(s"${r.status} ${r.headers} ${r.body}") {
      Set(200, 400) should contain(r.status)
      r.body should not include injected
      r.headers.foreach((_, v) => v should not include "abc")
    }
  }

  test("GATE over the wire: parser-level refusals (URI or header too long, NUL) carry trace IDs") {
    // Spec gate "error responses include trace IDs". These requests fail in the HTTP parser, before
    // any route: the test states the gate for them too, and leaks nothing.
    val l = live(ServiceWorlds.known())
    val p = l.port
    val cases = Vector(
      "URI too long" -> s"GET /v1/evidence/${"a" * 5000} HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n",
      "header too long" -> s"GET /healthz HTTP/1.1\r\nHost: localhost\r\nX-Pad: ${"p" * 5000}\r\nConnection: close\r\n\r\n",
      "NUL in path" -> "GET /v1/evidence/ev\u0000x HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n"
    )
    val problems = cases.flatMap { (what, req) =>
      val r = rawText(p, req)
      noLeak(l.h, r)
      (if (r.status >= 400) Vector.empty else Vector(s"$what: status ${r.status}")) ++
        (if (r.header("X-Trace-Id").exists(_.matches("[0-9a-f]{32}"))) Vector.empty
         else
           Vector(s"$what: status ${r.status} without an X-Trace-Id header; body '${r.body}'")) ++
        (if (scala.util.Try(read[ErrorBody](r.body)).isSuccess) Vector.empty
         else Vector(s"$what: status ${r.status} without the typed error body"))
    }
    withClue(problems.mkString("\n", "\n", "\n"))(problems shouldBe empty)
  }

  // ---- the concurrent idempotency race ----------------------------------------------------------

  private val client: HttpClient =
    HttpClient
      .newBuilder()
      .version(HttpClient.Version.HTTP_1_1)
      .connectTimeout(Duration.ofSeconds(5))
      .build()

  private def post(
      port: Int,
      key: String,
      json: String
  ): java.util.concurrent.CompletableFuture[HttpResponse[String]] =
    client.sendAsync(
      HttpRequest
        .newBuilder(URI.create(s"http://127.0.0.1:$port/v1/query"))
        .timeout(Duration.ofSeconds(30))
        .header("Authorization", s"Bearer ${ServiceWorlds.QueryToken}")
        .header("Idempotency-Key", key)
        .header("Content-Type", "application/json")
        .POST(HttpRequest.BodyPublishers.ofString(json))
        .build(),
      HttpResponse.BodyHandlers.ofString()
    )

  test("a forced race of four same-key requests creates one running job and one record") {
    val l = live(ServiceWorlds.known())
    val h = l.h
    val key = java.util.UUID.randomUUID().toString
    // Hold the four idempotency reads until all four arrived: every request decides "new".
    h.dynamo.armReadBarrier(h.config.dynamodb.idempotencyTable, 4)
    val responses = Vector.fill(4)(post(l.port, key, body())).map(f => f.get())
    withClue("the four reads did not meet: the race was not forced")(
      h.dynamo.tripped.get shouldBe true
    )
    val parsed = responses.map { r =>
      withClue(r.body)(Set(200, 202) should contain(r.statusCode))
      val j = ujson.read(r.body)
      (j("queryId").str, j("jobId").str)
    }
    parsed.distinct.size shouldBe 1
    val jobId = parsed.head._2
    // Wait for the one job to finish, then count.
    val end = System.currentTimeMillis() + 20000L
    def stored = h.world.stores.dynamo.items(h.config.dynamodb.queryJobTable)
    def jobs = stored.map { i =>
      val D = scholarchain.storage.dynamodb.DynamoItems
      scholarchain.core.json.Json
        .decode[scholarchain.core.model.QueryJob](
          ujson.write(D.fromAttribute(i(D.RecordAttribute)).get)
        )
        .fold(e => fail(e.message), identity)
    }
    while (
      !jobs.find(_.jobId == jobId).exists(_.state.terminal) && System.currentTimeMillis() < end
    )
      Thread.sleep(50L)
    val all = jobs
    all.find(_.jobId == jobId).map(_.state) shouldBe Some(QueryJobState.Succeeded)
    // Every other job record is a loser's: failed, never run.
    all.filterNot(_.jobId == jobId).foreach { j =>
      j.state shouldBe QueryJobState.Failed
      j.error.map(_.code) shouldBe Some(QueryJobErrorCode.InternalError)
      j.stage.forall(_ == scholarchain.core.model.AgentRole.QueryPlanner) shouldBe true
    }
    h.llm.callsOf(PromptRegistry.PlannerName) shouldBe 1
    h.world.stores.dynamo.items(h.config.dynamodb.idempotencyTable).size shouldBe 1
    info(s"race: ${all.size} job records, 1 run, statuses ${responses.map(_.statusCode)}")
  }

  test("a forced race of one key with two different bodies: one is admitted, the other is 409") {
    val l = live(ServiceWorlds.known())
    val h = l.h
    val key = java.util.UUID.randomUUID().toString
    h.dynamo.armReadBarrier(h.config.dynamodb.idempotencyTable, 2)
    val responses = Vector(post(l.port, key, body()), post(l.port, key, body(mode = "ASYNC")))
      .map(_.get())
    h.dynamo.tripped.get shouldBe true
    val codes = responses.map(_.statusCode).sorted
    withClue(responses.map(_.body))(codes.count(c => c == 200 || c == 202) shouldBe 1)
    codes should contain(409)
    val conflict = responses.find(_.statusCode == 409).get
    read[ErrorBody](conflict.body).code shouldBe "IDEMPOTENCY_CONFLICT"
    conflict.body should not include Priya
    h.world.stores.dynamo.items(h.config.dynamodb.idempotencyTable).size shouldBe 1
  }
}
