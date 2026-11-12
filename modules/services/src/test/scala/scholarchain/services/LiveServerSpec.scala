package scholarchain.services

import scala.concurrent.Await
import scala.concurrent.duration.*

import org.apache.pekko.actor.ActorSystem
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model.*
import org.apache.pekko.http.scaladsl.model.headers.RawHeader
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.ByteString
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import scholarchain.services.api.ErrorBody

/**
 * The server bound to a real socket on 127.0.0.1 (an ephemeral port), with the production Pekko
 * settings ([[HttpServer.pekkoConfig]]); the binding and the actor system are stopped after the
 * spec. Covers what only a real connection shows: the parser-level body cap, a chunked body, the
 * absent `Server` header, and the loopback-only bind.
 */
final class LiveServerSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private val h = TestWorld.harness()
  private val settings = ServiceSettings.default.copy(bindPort = 0)
  private given system: ActorSystem =
    ActorSystem("services-live-spec", HttpServer.pekkoConfig(settings, 15000L))
  private val binding = Await.result(HttpServer.bind(h.composition, settings), 10.seconds)
  private val base = s"http://127.0.0.1:${binding.localAddress.getPort}"

  override def afterAll(): Unit = {
    Await.result(binding.unbind(), 10.seconds)
    h.close()
    Await.result(system.terminate(), 10.seconds)
    super.afterAll()
  }

  private def send(req: HttpRequest): (HttpResponse, String) = {
    val resp = Await.result(Http().singleRequest(req), 20.seconds)
    val body = Await.result(resp.entity.toStrict(10.seconds), 10.seconds).data.utf8String
    (resp, body)
  }

  private val auth = RawHeader("Authorization", s"Bearer ${TestWorld.QueryToken}")
  private def idemKey = RawHeader("Idempotency-Key", java.util.UUID.randomUUID().toString)

  "the live server" should {
    "bind to loopback only and answer liveness without a Server header" in {
      binding.localAddress.getAddress.isLoopbackAddress shouldBe true
      val (resp, body) = send(HttpRequest(uri = s"$base/healthz"))
      resp.status shouldBe StatusCodes.OK
      body shouldBe "{\"status\":\"ok\"}"
      resp.headers.exists(_.is("server")) shouldBe false
      resp.headers.exists(_.is("x-request-id")) shouldBe true
    }

    "answer a query over the socket" in {
      val (resp, body) = send(
        HttpRequest(
          HttpMethods.POST,
          s"$base/v1/query",
          Seq(auth, idemKey),
          HttpEntity(
            ContentTypes.`application/json`,
            "{\"question\":\"How many coauthors does Ada Lovelace have?\"}"
          )
        )
      )
      resp.status shouldBe StatusCodes.OK
      ujson.read(body)("outcome").str shouldBe "ANSWERED"
    }

    "refuse a chunked body with 411 and a body over the cap with 413, both typed" in {
      val chunked = HttpEntity.Chunked.fromData(
        ContentTypes.`application/json`,
        Source(Vector(ByteString("{\"question\":"), ByteString("\"Who?\"}")))
      )
      val (r1, b1) =
        send(HttpRequest(HttpMethods.POST, s"$base/v1/query", Seq(auth, idemKey), chunked))
      r1.status.intValue shouldBe 411
      upickle.default.read[ErrorBody](b1).code shouldBe "LENGTH_REQUIRED"
      val big = "{\"question\":\"" + ("x" * 20000) + "\"}"
      val (r2, b2) = send(
        HttpRequest(
          HttpMethods.POST,
          s"$base/v1/query",
          Seq(auth, idemKey),
          HttpEntity(ContentTypes.`application/json`, big)
        )
      )
      r2.status.intValue shouldBe 413
      upickle.default.read[ErrorBody](b2).code shouldBe "PAYLOAD_TOO_LARGE"
    }
  }

  "HttpServer.bind" should {
    "refuse a non-loopback host" in {
      val wide = ServiceSettings.default.copy(bindHost = "0.0.0.0", bindPort = 0)
      an[IllegalArgumentException] should be thrownBy Await.result(
        HttpServer.bind(h.composition, wide),
        5.seconds
      )
    }
  }
}
