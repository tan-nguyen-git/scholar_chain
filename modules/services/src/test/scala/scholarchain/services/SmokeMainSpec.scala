package scholarchain.services

import scala.collection.mutable

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import scholarchain.rag.hosted.{HttpReply, HttpTransport, TransportFailure}

/** The live smoke entry point over a fake transport only: no network, generated keys. */
final class SmokeMainSpec extends AnyWordSpec with Matchers {

  private final class Fake(
      failVoyageWith: Option[Int] = None,
      failAnthropicWith: Option[Int] = None
  ) extends HttpTransport {
    val calls = mutable.ArrayBuffer.empty[(String, Map[String, String], String)]
    def postJson(
        url: String,
        headers: Map[String, String],
        body: String,
        timeoutMillis: Long
    ): Either[TransportFailure, HttpReply] = {
      calls += ((url, headers, body))
      if (url.contains("voyageai")) {
        failVoyageWith match {
          case Some(s) => Right(HttpReply(s, "{\"detail\":\"BODY-SECRET-TEXT\"}", None))
          case None =>
            val v = ujson.Arr.from((0 until 256).map(j => ujson.Num(j / 1000.0)))
            Right(
              HttpReply(
                200,
                ujson.write(
                  ujson.Obj(
                    "data" -> ujson.Arr(ujson.Obj("index" -> 0, "embedding" -> v)),
                    "usage" -> ujson.Obj("total_tokens" -> 3)
                  )
                ),
                None
              )
            )
        }
      } else {
        failAnthropicWith match {
          case Some(s) => Right(HttpReply(s, "{\"error\":\"BODY-SECRET-TEXT\"}", None))
          case None =>
            Right(
              HttpReply(
                200,
                ujson.write(
                  ujson.Obj(
                    "content" -> ujson.Arr(ujson.Obj("type" -> "text", "text" -> "REPLY-TEXT")),
                    "stop_reason" -> "end_turn",
                    "usage" -> ujson.Obj("input_tokens" -> 100, "output_tokens" -> 20)
                  )
                ),
                None
              )
            )
        }
      }
    }
  }

  private val aKey = "gen-anthropic-" + java.util.UUID.randomUUID().toString
  private val vKey = "gen-voyage-" + java.util.UUID.randomUUID().toString
  private val model = "claude-test-model-1"
  private val env = Map(
    ServiceSettings.AnthropicKeyEnv -> aKey,
    ServiceSettings.VoyageKeyEnv -> vKey,
    ServiceSettings.AnthropicModelEnv -> model
  )

  private def runIt(e: Map[String, String], f: Fake, argv: Vector[String] = Vector.empty) = {
    val lines = mutable.ArrayBuffer.empty[String]
    val code = SmokeMain.run(argv, e, l => lines += l, f)
    (code, lines.mkString("\n"), f)
  }

  "SmokeMain" should {
    "refuse before any network call when a key is missing, naming the variable only" in {
      for (missing <- Seq(ServiceSettings.AnthropicKeyEnv, ServiceSettings.VoyageKeyEnv)) {
        val (code, text, fake) = runIt(env - missing, new Fake)
        code shouldBe 2
        fake.calls shouldBe empty
        text should include("REFUSED")
        text should include(missing)
        text should not include aKey
        text should not include vKey
      }
    }

    "refuse before any network call when the model id is missing" in {
      val (code, _, fake) = runIt(env - ServiceSettings.AnthropicModelEnv, new Fake)
      code shouldBe 2
      fake.calls shouldBe empty
    }

    "refuse an unknown argument without repeating it" in {
      val (code, text, fake) = runIt(env, new Fake, Vector("--oops-sk-value"))
      code shouldBe 2
      fake.calls shouldBe empty
      text should not include "oops-sk-value"
    }

    "print the expected fields, make exactly two https calls with one attempt each" in {
      val (code, text, fake) = runIt(env, new Fake)
      code shouldBe 0
      fake.calls.map(_._1).toVector shouldBe Vector(
        "https://api.voyageai.com/v1/embeddings",
        "https://api.anthropic.com/v1/messages"
      )
      val voyageBody = ujson.read(fake.calls(0)._3)
      voyageBody("model").str shouldBe "voyage-4-lite"
      voyageBody("output_dimension").num.toInt shouldBe 256
      voyageBody("input").arr.map(_.str).toVector shouldBe Vector("smoke test")
      val claudeBody = ujson.read(fake.calls(1)._3)
      claudeBody("model").str shouldBe model
      claudeBody("max_tokens").num.toInt shouldBe 1024
      text should include("dimension=256")
      text should include("total_tokens=3")
      text should include("cost=free tier, not computed")
      text should include("input_tokens=100")
      text should include("output_tokens=20")
      text should include("reply_chars=10")
      text should include(s"model=$model")
      // 100 * 0.10 / 1e6 + 20 * 0.50 / 1e6 = 0.000020
      text should include("cost=ESTIMATE, unverified price assumption: 0.000020 USD")
    }

    "print no key, header, body, vector or reply text" in {
      val (_, text, _) = runIt(env, new Fake)
      text should not include aKey
      text should not include vKey
      text should not include "REPLY-TEXT"
      text should not include "authorization"
      text should not include "x-api-key"
      text should not include "0.001"
    }

    "stop after the first failure: a Voyage failure makes no Anthropic call and prints no body" in {
      val (code, text, fake) = runIt(env, new Fake(failVoyageWith = Some(401)))
      code shouldBe 1
      fake.calls.size shouldBe 1
      text should include("voyage-embedding FAILED http=401")
      text should not include "BODY-SECRET-TEXT"
      text should not include aKey
      text should not include vKey
    }

    "not retry: a retryable 500 from Anthropic is one attempt, then stop" in {
      val (code, text, fake) = runIt(env, new Fake(failAnthropicWith = Some(500)))
      code shouldBe 1
      fake.calls.size shouldBe 2
      text should include("anthropic-messages FAILED http=500")
      text should not include "BODY-SECRET-TEXT"
    }

    "compute the estimate from the unverified placeholder prices" in {
      SmokeMain.costUsd(1000000L, 1000000L) shouldBe (0.60 +- 1e-9)
    }
  }
}
