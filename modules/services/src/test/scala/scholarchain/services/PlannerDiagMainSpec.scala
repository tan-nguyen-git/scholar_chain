package scholarchain.services

import scala.collection.mutable

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import scholarchain.core.ids.StableIds
import scholarchain.core.model.{LlmModelRef, LlmProviderKind, WindowKind}
import scholarchain.core.ports.{LlmCompletion, LlmError, LlmFinishReason, LlmPort, LlmRequest}
import scholarchain.rag.hosted.{HttpReply, HttpTransport, TransportFailure}
import scholarchain.rag.runtime.PromptRegistry

/** The human-run planner diagnostic over a fake LlmPort and a fake transport: no network. */
final class PlannerDiagMainSpec extends AnyWordSpec with Matchers {

  private val apiKey = "gen-anthropic-" + java.util.UUID.randomUUID().toString
  private val model = "claude-test-model-1"
  private val question = "How many coauthors does QUESTION-MARKER Han 0001 have?"
  private val canary = "CANARY-VALUE-7c1e"
  private val env = Map(
    ServiceSettings.AnthropicKeyEnv -> apiKey,
    ServiceSettings.AnthropicModelEnv -> model
  )
  private val window = () => StableIds.windowId(WindowKind.FixedRange, 2015, 2025)

  private val ref = LlmModelRef(model, "v0", LlmProviderKind.Hosted)

  private val badReply = ujson.write(
    ujson.Obj(
      "operations" -> ujson.Arr(canary),
      "researcherNames" -> canary,
      "extraKey" -> canary
    )
  )

  private class FakePort(result: Either[LlmError, LlmCompletion]) extends LlmPort {
    val requests = mutable.ArrayBuffer.empty[LlmRequest]
    def model: LlmModelRef = ref
    def complete(request: LlmRequest): Either[LlmError, LlmCompletion] = {
      requests += request
      result
    }
  }

  private def completion(
      text: String,
      finish: LlmFinishReason = LlmFinishReason.Completed
  ): Either[LlmError, LlmCompletion] =
    Right(LlmCompletion(ref, text, finish, Some(321L), Some(45L), 7L))

  private final class Result(val code: Int, val text: String, val factoryCalls: Int)

  private def runIt(
      port: FakePort,
      e: Map[String, String] = env,
      argv: Vector[String] = Vector(question)
  ): Result = {
    val lines = mutable.ArrayBuffer.empty[String]
    var built = 0
    val code = PlannerDiagMain.run(
      argv,
      e,
      l => lines += l,
      window,
      (_, _) => { built += 1; Right(port) }
    )
    new Result(code, lines.mkString("\n"), built)
  }

  "PlannerDiagMain" should {

    "print only the shape: finish reason, token counts and the diagnosis" in {
      val port = new FakePort(completion(badReply))
      val r = runIt(port)
      r.code shouldBe 0
      r.text should include("finishReason=COMPLETED")
      r.text should include("inputTokens=321 outputTokens=45")
      r.text should include("decision=SCHEMA_VIOLATION")
      r.text should include("jsonObject=true")
      r.text should include("operations:array[1]")
      r.text should include("researcherNames:string")
      r.text should include("extraKey:string")
      r.text should include("unexpected=extraKey")
      port.requests.size shouldBe 1
    }

    "never print the reply value, the question, the system prompt or the apiKey" in {
      val r = runIt(new FakePort(completion(badReply)))
      r.text should not include canary
      r.text should not include "CANARY"
      r.text should not include "QUESTION-MARKER"
      r.text should not include question
      r.text should not include apiKey
      r.text should not include PromptRegistry.planner.instructions.take(40)
    }

    "print no part of a reply that is not JSON" in {
      val r = runIt(new FakePort(completion(s"Sure! $canary is the answer")))
      r.code shouldBe 0
      r.text should include("jsonObject=false")
      r.text should not include canary
      r.text should not include "Sure"
    }

    "build the production request: registered prompt, one attempt, question untrusted" in {
      val port = new FakePort(completion(badReply))
      runIt(port)
      val req = port.requests.head
      val planner = PromptRegistry.planner
      req.instructions shouldBe planner.instructions
      req.promptName shouldBe PromptRegistry.PlannerName
      req.promptVersion shouldBe PromptRegistry.PlannerVersion
      req.attempt shouldBe 1
      req.untrustedDataFields shouldBe PromptRegistry.PlannerUntrusted
      val data = ujson.read(req.dataJson)
      data("question").str shouldBe question
      data.obj.keySet should contain allOf (
        "allowedOperations",
        "rankingMetrics",
        "bridgeMeasures",
        "defaultWindowId"
      )
      data("defaultWindowId").str shouldBe window().toOption.get
    }

    "note an incomplete reply and still print no value" in {
      val r = runIt(new FakePort(completion(badReply, LlmFinishReason.Truncated)))
      r.code shouldBe 0
      r.text should include("finishReason=TRUNCATED")
      r.text should include("assumes a completed reply")
      r.text should not include canary
    }

    "fail closed when the apiKey variable is missing or blank, before any port is built" in {
      for (
        e <- Seq(env - ServiceSettings.AnthropicKeyEnv, env.updated("ANTHROPIC_API_KEY", "  "))
      ) {
        val port = new FakePort(completion(badReply))
        val r = runIt(port, e)
        r.code shouldBe 2
        r.factoryCalls shouldBe 0
        port.requests shouldBe empty
        r.text should include("REFUSED")
        r.text should include(ServiceSettings.AnthropicKeyEnv)
      }
    }

    "refuse without the question argument, or with a flag as the question, and repeat nothing" in {
      for (argv <- Seq(Vector.empty[String], Vector("--oops-sk-value"), Vector("", "x"))) {
        val port = new FakePort(completion(badReply))
        val r = runIt(port, env, argv)
        r.code shouldBe 2
        r.factoryCalls shouldBe 0
        port.requests shouldBe empty
        r.text should not include "oops-sk-value"
      }
    }

    "refuse when the model id is missing" in {
      val port = new FakePort(completion(badReply))
      val r = runIt(port, env - ServiceSettings.AnthropicModelEnv)
      r.code shouldBe 2
      port.requests shouldBe empty
    }

    "accept the model flag after the question" in {
      val port = new FakePort(completion(badReply))
      val r = runIt(
        port,
        env - ServiceSettings.AnthropicModelEnv,
        Vector(question, ServiceSettings.AnthropicModelFlag, "claude-flag-1")
      )
      r.code shouldBe 0
    }

    "refuse a blank or over-long question before any call, without echoing it" in {
      for (q <- Seq("   ", "x" * 2001)) {
        val port = new FakePort(completion(badReply))
        val r = runIt(port, env, Vector(q))
        r.code shouldBe 2
        port.requests shouldBe empty
        r.text.length should be < 300
      }
    }

    "print only the redacted detail of a failed completion, never the apiKey or the question" in {
      val detail = s"boom $apiKey and $question tail"
      val port = new FakePort(Left(LlmError.of(retryable = true, detail)))
      val r = runIt(port)
      r.code shouldBe 1
      r.text should include("planner-diag FAILED error=")
      r.text should include("boom")
      r.text should not include apiKey
      r.text should not include "QUESTION-MARKER"
      r.text should not include "finishReason"
      port.requests.size shouldBe 1
    }

    "end a thrown failure with the class name only" in {
      val port = new FakePort(completion(badReply)) {
        override def complete(request: LlmRequest) = throw new IllegalStateException(apiKey)
      }
      val r = runIt(port)
      r.code shouldBe 1
      r.text should include("IllegalStateException")
      r.text should not include apiKey
    }
  }

  "PlannerDiagMain through the real Anthropic adapter and a fake transport" should {

    final class Fake(status: Int, body: String) extends HttpTransport {
      val calls = mutable.ArrayBuffer.empty[(String, Map[String, String], String)]
      def postJson(
          url: String,
          headers: Map[String, String],
          b: String,
          timeoutMillis: Long
      ): Either[TransportFailure, HttpReply] = {
        calls += ((url, headers, b))
        Right(HttpReply(status, body, None))
      }
    }

    def runReal(f: Fake): Result = {
      val lines = mutable.ArrayBuffer.empty[String]
      val code = PlannerDiagMain.run(
        Vector(question),
        env,
        l => lines += l,
        window,
        PlannerDiagMain.anthropic(f)
      )
      new Result(code, lines.mkString("\n"), 0)
    }

    def okBody(text: String) = ujson.write(
      ujson.Obj(
        "content" -> ujson.Arr(ujson.Obj("type" -> "text", "text" -> text)),
        "stop_reason" -> "end_turn",
        "usage" -> ujson.Obj("input_tokens" -> 100, "output_tokens" -> 20)
      )
    )

    "make exactly one https call, print the shape and nothing of the reply" in {
      val f = new Fake(200, okBody(badReply))
      val r = runReal(f)
      r.code shouldBe 0
      f.calls.size shouldBe 1
      f.calls.head._1 shouldBe "https://api.anthropic.com/v1/messages"
      ujson.read(f.calls.head._3)("model").str shouldBe model
      r.text should include("inputTokens=100 outputTokens=20")
      r.text should include("decision=SCHEMA_VIOLATION")
      r.text should not include canary
      r.text should not include apiKey
      r.text should not include "QUESTION-MARKER"
    }

    "not retry a retryable 500, and print no body" in {
      val f = new Fake(500, "{\"error\":{\"type\":\"x\",\"message\":\"BODY-SECRET-TEXT\"}}")
      val r = runReal(f)
      r.code shouldBe 1
      f.calls.size shouldBe 1
      r.text should include("HTTP 500")
      r.text should not include "BODY-SECRET-TEXT"
    }

    "remove the apiKey from a 4xx detail that echoes it" in {
      val f = new Fake(
        400,
        ujson.write(
          ujson.Obj(
            "error" -> ujson.Obj(
              "type" -> "invalid_request_error",
              "message" -> s"bad $apiKey here"
            )
          )
        )
      )
      val r = runReal(f)
      r.code shouldBe 1
      f.calls.size shouldBe 1
      r.text should include("HTTP 400")
      r.text should not include apiKey
    }
  }
}
