package scholarchain.services

import java.io.ByteArrayOutputStream
import java.net.{InetSocketAddress, Socket}
import java.nio.charset.StandardCharsets.ISO_8859_1

import scala.concurrent.Await
import scala.concurrent.duration.*

import org.apache.pekko.actor.ActorSystem
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import scholarchain.services.api.{ApiErrorCode, ErrorBody}
import scholarchain.services.http.TypedParsingErrorHandler

/**
 * Requests the HTTP parser refuses before any route runs, sent as RAW BYTES over a real socket
 * (127.0.0.1, ephemeral port, production Pekko settings): an over-long URI (414), an over-long
 * header (431) and a NUL in the request target (400). Each must carry generated request and trace
 * IDs in headers and in the typed error body, and nothing of the parser's text, the configured
 * limits or the input.
 */
final class ParserRefusalSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private val h = TestWorld.harness()
  private val settings = ServiceSettings.default.copy(bindPort = 0)
  private given system: ActorSystem =
    ActorSystem("services-parser-spec", HttpServer.pekkoConfig(settings, 15000L))
  private val binding = Await.result(HttpServer.bind(h.composition, settings), 10.seconds)
  private val port = binding.localAddress.getPort

  override def afterAll(): Unit = {
    Await.result(binding.unbind(), 10.seconds)
    h.close()
    Await.result(system.terminate(), 10.seconds)
    super.afterAll()
  }

  /** Sends raw request bytes and reads the whole response (the server closes after a refusal). */
  private def raw(request: String): (Int, Map[String, String], String) = {
    val s = new Socket()
    try {
      s.connect(new InetSocketAddress("127.0.0.1", port), 5000)
      s.setSoTimeout(10000)
      s.getOutputStream.write(request.getBytes(ISO_8859_1))
      s.getOutputStream.flush()
      val out = new ByteArrayOutputStream()
      val buf = new Array[Byte](8192)
      var n = s.getInputStream.read(buf)
      while (n >= 0) {
        out.write(buf, 0, n)
        n = s.getInputStream.read(buf)
      }
      val text = new String(out.toByteArray, ISO_8859_1)
      val split = text.indexOf("\r\n\r\n")
      val head = text.substring(0, split).split("\r\n").toVector
      val status = head.head.split(' ')(1).toInt
      val headers = head.tail.map { l =>
        val i = l.indexOf(':')
        l.substring(0, i).trim.toLowerCase -> l.substring(i + 1).trim
      }.toMap
      (status, headers, text.substring(split + 4))
    } finally s.close()
  }

  private def checkRefusal(
      request: String,
      status: Int,
      code: ApiErrorCode,
      forbidden: Seq[String]
  ): Unit = {
    val (got, headers, body) = raw(request)
    got shouldBe status
    headers.get("content-type") shouldBe Some("application/json")
    val e = upickle.default.read[ErrorBody](body)
    e.code shouldBe code.wire
    e.retryable shouldBe false
    headers.get("x-request-id") shouldBe Some(e.requestId)
    headers.get("x-trace-id") shouldBe Some(e.traceId)
    e.requestId should startWith("req-")
    e.traceId should fullyMatch regex "[0-9a-f]{32}"
    e.message shouldBe TypedParsingErrorHandler.codeAndMessage(status)._2
    (Seq(
      "configured",
      "limit",
      "Illegal",
      "Invalid input",
      "\u0000",
      "4096",
      "4k",
      "8192",
      "exceeds"
    ) ++ forbidden)
      .foreach(f => withClue(s"leaked '$f': ") { body.contains(f) shouldBe false })
  }

  "a request the parser refuses" should {
    "get 414 URI_TOO_LONG with generated IDs and no parser text for an over-long URI" in {
      val longPath = "/v1/jobs/" + ("a" * 5000)
      checkRefusal(
        s"GET $longPath HTTP/1.1\r\nHost: 127.0.0.1\r\nX-Request-Id: client-req-0001\r\n\r\n",
        414,
        ApiErrorCode.UriTooLong,
        Seq("aaaaaaaaaa", "client-req-0001", "5009")
      )
    }

    "get 431 HEADER_TOO_LARGE with generated IDs and no parser text for an over-long header" in {
      checkRefusal(
        s"GET /healthz HTTP/1.1\r\nHost: 127.0.0.1\r\nX-Fill: ${"b" * 5000}\r\n\r\n",
        431,
        ApiErrorCode.HeaderTooLarge,
        Seq("bbbbbbbbbb", "X-Fill", "x-fill")
      )
    }

    "get 400 MALFORMED_REQUEST with generated IDs and no parser text for a NUL in the path" in {
      checkRefusal(
        "GET /v1/jobs/job\u0000x HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n",
        400,
        ApiErrorCode.MalformedRequest,
        Seq("job", "request-target")
      )
    }

    "still let well-formed requests through the routes" in {
      val (status, headers, body) =
        raw("GET /healthz HTTP/1.1\r\nHost: 127.0.0.1\r\nConnection: close\r\n\r\n")
      status shouldBe 200
      body shouldBe "{\"status\":\"ok\"}"
      headers.contains("x-trace-id") shouldBe true
    }
  }

  "the parser refusal mapping" should {
    "name a fixed code per status and a generic one otherwise" in {
      TypedParsingErrorHandler.codeAndMessage(414)._1 shouldBe ApiErrorCode.UriTooLong
      TypedParsingErrorHandler.codeAndMessage(431)._1 shouldBe ApiErrorCode.HeaderTooLarge
      TypedParsingErrorHandler.codeAndMessage(413)._1 shouldBe ApiErrorCode.PayloadTooLarge
      TypedParsingErrorHandler.codeAndMessage(400)._1 shouldBe ApiErrorCode.MalformedRequest
      TypedParsingErrorHandler.codeAndMessage(505)._1 shouldBe ApiErrorCode.MalformedRequest
    }
  }
}
