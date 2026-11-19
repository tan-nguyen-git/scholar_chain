package scholarchain.services

import scala.collection.mutable

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import scholarchain.core.model.LlmModelRef
import scholarchain.core.ports.{LlmCompletion, LlmError, LlmFinishReason, LlmPort, LlmRequest}
import scholarchain.rag.runtime.{LocalRuleModel, PromptRegistry, RuntimeFixtures}

/** The human-run synthesis diagnostic over fakes and rag fixtures: no network, no AWS. */
final class SynthesisDiagMainSpec extends AnyWordSpec with Matchers {

  private val apiKey = "gen-anthropic-" + java.util.UUID.randomUUID().toString
  private val model = "claude-test-model-1"
  private val question = "How many coauthors does Ada Lovelace have?"
  private val canary = "CANARY-VALUE-7c1e"
  private val env = Map(
    ServiceSettings.AnthropicKeyEnv -> apiKey,
    ServiceSettings.AnthropicModelEnv -> model
  )
  private val exportArgs = Vector(
    "--export-dir",
    "/nowhere/export",
    "--spark-run",
    RuntimeFixtures.SparkRun
  )
  // The completions carry the model the port reports, as the real adapter's do.
  private val ref: LlmModelRef = new LocalRuleModel().model

  /** A reply with the wrong shape: unexpected keys, wrong types, the canary as every value. */
  private val badReply = ujson.write(
    ujson.Obj(
      "answer" -> canary,
      "claims" -> ujson.Arr(ujson.Obj("sentence" -> canary, "evidenceIds" -> canary))
    )
  )

  private def fixtureWiring: SynthesisDiagMain.Wiring = {
    val w = RuntimeFixtures.world()
    SynthesisDiagMain.Wiring(
      w.ports.copy(vectors = None, embedder = None, texts = None),
      RuntimeFixtures.config
    )
  }

  /** Planner requests go to the local rule model; synthesis requests to `synthesis`. */
  private final class ScriptedLlm(
      synthesis: LlmRequest => Either[LlmError, LlmCompletion],
      planner: Option[LlmRequest => Either[LlmError, LlmCompletion]] = None
  ) extends LlmPort {
    private val rules = new LocalRuleModel()
    val requests = mutable.ArrayBuffer.empty[LlmRequest]
    def model: LlmModelRef = rules.model
    def complete(request: LlmRequest): Either[LlmError, LlmCompletion] = {
      requests += request
      if (request.promptName == PromptRegistry.SynthesisName) synthesis(request)
      else planner.fold(rules.complete(request))(_(request))
    }
  }

  private def reply(
      text: String,
      finish: LlmFinishReason = LlmFinishReason.Completed
  ): Either[LlmError, LlmCompletion] =
    Right(LlmCompletion(ref, text, finish, Some(321L), Some(45L), 7L))

  private final class Result(
      val code: Int,
      val text: String,
      val wiringCalls: Int,
      val llmCalls: Int
  )

  private def runIt(
      llm: LlmPort,
      e: Map[String, String] = env,
      argv: Vector[String] = question +: exportArgs
  ): Result = {
    val lines = mutable.ArrayBuffer.empty[String]
    var wired = 0
    var built = 0
    val code = SynthesisDiagMain.run(
      argv,
      e,
      Map.empty,
      l => lines += l,
      (_, _, _) => { wired += 1; Right(fixtureWiring) },
      (_, _) => { built += 1; Right(llm) }
    )
    new Result(code, lines.mkString("\n"), wired, built)
  }

  private def noLeak(r: Result): Unit = {
    r.text should not include canary
    r.text should not include "CANARY"
    r.text should not include question
    r.text should not include "Ada"
    r.text should not include "Lovelace"
    r.text should not include apiKey
    r.text should not include PromptRegistry.synthesis.instructions.take(40)
    ()
  }

  "SynthesisDiagMain over the fixtures" should {

    "print only the shape of every synthesis attempt and the outcome code" in {
      val llm = new ScriptedLlm(_ => reply(badReply))
      val r = runIt(llm)
      r.code shouldBe 0
      val synthesisCalls = llm.requests.filter(_.promptName == PromptRegistry.SynthesisName)
      synthesisCalls.map(_.attempt) shouldBe Vector(1, 2, 3)
      r.text should include("synthesis attempt=1 finishReason=COMPLETED")
      r.text should include("synthesis attempt=2 finishReason=COMPLETED")
      r.text should include("synthesis attempt=3 finishReason=COMPLETED")
      r.text should include("inputTokens=321 outputTokens=45")
      r.text should include("decision=SCHEMA_VIOLATION")
      r.text should include("answer:string")
      r.text should include("claims:array[1]")
      r.text should include("note=content-rules-not-run")
      r.text should include("planner: ok")
      r.text should include("outcome=FAILED")
      noLeak(r)
    }

    "never print the reply value, the question, the prompt or the key" in {
      val r = runIt(new ScriptedLlm(_ => reply(s"Sure! $canary is the answer to: $question")))
      r.code shouldBe 0
      r.text should include("jsonObject=false")
      noLeak(r)
      r.text should not include "Sure"
    }

    "print only the redacted detail of a failed completion" in {
      val detail = s"boom $apiKey and $question tail"
      val llm = new ScriptedLlm(_ => Left(LlmError.of(retryable = false, detail)))
      val r = runIt(llm)
      r.code shouldBe 0
      r.text should include("LLM-ERROR")
      r.text should include("boom")
      r.text should include("[redacted]")
      r.text should include("outcome=FAILED")
      noLeak(r)
    }

    "note a truncated reply and still print no value" in {
      val r = runIt(new ScriptedLlm(_ => reply(badReply, LlmFinishReason.Truncated)))
      r.text should include("finishReason=TRUNCATED")
      r.text should include("assumes a completed reply")
      noLeak(r)
    }

    "run end to end with a valid reply and report ANSWERED" in {
      val llm = new ScriptedLlm(req => new LocalRuleModel().complete(req))
      val r = runIt(llm)
      r.code shouldBe 0
      r.text should include("synthesis attempt=1")
      r.text should include("decision=ACCEPTED_BY_SCHEMA")
      r.text should include("planner: ok")
      r.text should include("outcome=ANSWERED")
      llm.requests.count(_.promptName == PromptRegistry.SynthesisName) shouldBe 1
      noLeak(r)
    }

    "report a rejected planner and print no synthesis line" in {
      val llm =
        new ScriptedLlm(_ => reply(badReply), Some(_ => Left(LlmError.of(false, "planner down"))))
      val r = runIt(llm)
      r.text should include("planner attempt=1 LLM-ERROR")
      r.text should include("planner: rejected")
      r.text should include("outcome=REJECTED_PLAN")
      r.text should not include "synthesis attempt="
    }

    "use the default question when none is given" in {
      val llm = new ScriptedLlm(_ => reply(badReply), Some(_ => Left(LlmError.of(false, "x"))))
      runIt(llm, env, exportArgs).code shouldBe 0
      val data = ujson.read(llm.requests.head.dataJson)
      data("question").str shouldBe SynthesisDiagMain.DefaultQuestion
    }
  }

  "SynthesisDiagMain refusals" should {

    "refuse when the key variable is missing or blank, before wiring and before any port is built" in {
      for (
        e <- Seq(
          env - ServiceSettings.AnthropicKeyEnv,
          env.updated(ServiceSettings.AnthropicKeyEnv, "  ")
        )
      ) {
        val llm = new ScriptedLlm(_ => reply(badReply))
        val r = runIt(llm, e)
        r.code shouldBe 2
        r.wiringCalls shouldBe 0
        r.llmCalls shouldBe 0
        llm.requests shouldBe empty
        r.text should include("REFUSED")
        r.text should include(ServiceSettings.AnthropicKeyEnv)
      }
    }

    "refuse when the Voyage key or an AWS credential variable is present, naming the variable only" in {
      for (name <- SynthesisDiagMain.ForbiddenEnv) {
        val llm = new ScriptedLlm(_ => reply(badReply))
        val r = runIt(llm, env.updated(name, "VALUE-SHOULD-NOT-PRINT"))
        r.code shouldBe 2
        r.wiringCalls shouldBe 0
        r.llmCalls shouldBe 0
        llm.requests shouldBe empty
        r.text should include(name)
        r.text should not include "VALUE-SHOULD-NOT-PRINT"
      }
    }

    "refuse provider flags and unknown arguments, repeating nothing" in {
      val bad = Seq(
        question +: (exportArgs ++ Vector("--providers", "hosted")),
        question +: (exportArgs ++ Vector("--oops-sk-value")),
        Vector("   ") ++ exportArgs,
        Vector(question)
      )
      for (argv <- bad) {
        val llm = new ScriptedLlm(_ => reply(badReply))
        val r = runIt(llm, env, argv)
        r.code shouldBe 2
        r.llmCalls shouldBe 0
        r.text should not include "oops-sk-value"
      }
    }

    "refuse when the model id is missing" in {
      val llm = new ScriptedLlm(_ => reply(badReply))
      val r = runIt(llm, env - ServiceSettings.AnthropicModelEnv)
      r.code shouldBe 2
      llm.requests shouldBe empty
    }

    "refuse a failed wiring with its message and make no model call" in {
      val lines = mutable.ArrayBuffer.empty[String]
      var built = 0
      val code = SynthesisDiagMain.run(
        question +: exportArgs,
        env,
        Map.empty,
        l => lines += l,
        (_, _, _) => Left("the export could not be read"),
        (_, _) => { built += 1; Right(new ScriptedLlm(_ => reply(badReply))) }
      )
      code shouldBe 2
      built shouldBe 0
      lines.mkString("\n") should include("the export could not be read")
    }
  }

  "ShapeReportingLlm" should {

    def request(name: String): LlmRequest = {
      val p =
        if (name == PromptRegistry.SynthesisName) PromptRegistry.synthesis
        else PromptRegistry.planner
      LlmRequest
        .of(p.record, p.instructions, ujson.Obj("question" -> "q"), 2)
        .fold(e => throw new AssertionError(e.toString), identity)
    }

    "forward the request unchanged and return the result unchanged" in {
      val seen = mutable.ArrayBuffer.empty[LlmRequest]
      val answer = reply(badReply)
      val inner = new LlmPort {
        def model: LlmModelRef = ref
        def complete(r: LlmRequest): Either[LlmError, LlmCompletion] = { seen += r; answer }
      }
      val lines = mutable.ArrayBuffer.empty[String]
      val wrapper = new ShapeReportingLlm(inner, l => lines += l, Seq(apiKey))
      wrapper.model shouldBe ref
      val req = request(PromptRegistry.SynthesisName)
      val result = wrapper.complete(req)
      seen.size shouldBe 1
      (seen.head eq req) shouldBe true
      seen.head shouldBe req
      (result eq answer) shouldBe true
      lines.mkString("\n") should include("synthesis attempt=2")
      lines.mkString("\n") should not include canary
    }

    "print nothing for a successful planner call and forward it" in {
      val answer = reply(badReply)
      val inner = new LlmPort {
        def model: LlmModelRef = ref
        def complete(r: LlmRequest): Either[LlmError, LlmCompletion] = answer
      }
      val lines = mutable.ArrayBuffer.empty[String]
      val result =
        new ShapeReportingLlm(inner, l => lines += l, Seq.empty)
          .complete(request(PromptRegistry.PlannerName))
      (result eq answer) shouldBe true
      lines shouldBe empty
    }
  }

  "SynthesisDiagMain.localWiring" should {

    "wire the local graph and directory with no semantic adapters" in {
      val confPath = getClass.getResource("/config/scholarchain-test.conf").getPath
      val w = RuntimeFixtures.world()
      val args = Main
        .parseArgs(exportArgs)
        .fold(e => throw new AssertionError(e), identity)
      val wiring = SynthesisDiagMain.localWiring(
        args,
        Map("SCHOLARCHAIN_CONFIG_FILE" -> confPath),
        Map.empty,
        (_, _) => Right(Main.LocalData(w.graph, w.directory, RuntimeFixtures.config.graphSources))
      )
      val ok = wiring.fold(e => throw new AssertionError(e), identity)
      ok.ports.vectors shouldBe None
      ok.ports.embedder shouldBe None
      ok.ports.texts shouldBe None
      ok.ports.auditObjects should not be empty
      ok.ports.bundles should not be empty
      ok.runtime.graphSourceRunId shouldBe RuntimeFixtures.SparkRun
    }
  }
}
