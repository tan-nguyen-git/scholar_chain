package scholarchain.services

import scala.collection.mutable

import org.scalatest.wordspec.AnyWordSpec
import scholarchain.core.config.ScholarChainConfigLoader
import scholarchain.core.model.LlmProviderKind
import scholarchain.rag.hosted.{HttpReply, HttpTransport, TransportFailure}
import scholarchain.rag.runtime.RuntimeFixtures

/**
 * The hosted-provider wiring of the composition root, over a fake transport only: no network, no
 * real key. Keys here are generated per run and are checked to be absent from every message.
 */
final class HostedWiringSpec extends AnyWordSpec with ApiSpecSupport {

  private final class Fake extends HttpTransport {
    val calls = mutable.ArrayBuffer.empty[String]
    def postJson(
        url: String,
        headers: Map[String, String],
        body: String,
        timeoutMillis: Long
    ): Either[TransportFailure, HttpReply] = {
      calls += url
      val v = ujson.Arr.from((0 until 256).map(j => ujson.Num(j / 1000.0)))
      Right(
        HttpReply(
          200,
          ujson.write(
            ujson.Obj(
              "data" -> ujson.Arr(ujson.Obj("index" -> 0, "embedding" -> v)),
              "usage" -> ujson.Obj("total_tokens" -> 5)
            )
          ),
          None
        )
      )
    }
  }

  private val configPath = getClass.getResource("/config/scholarchain-test.conf").getPath
  private val model = "test-model-id-1"

  private def baseEnv =
    Map(
      ScholarChainConfigLoader.ConfigFileEnv -> configPath,
      ServiceSettings.QueryTokenEnv -> TestWorld.generatedToken(),
      ServiceSettings.ReadTokenEnv -> TestWorld.generatedToken()
    )

  private def argv(extra: String*): Vector[String] =
    Vector("--export-dir", "/x", "--spark-run", RuntimeFixtures.SparkRun, "--port", "0") ++ extra

  private val w = RuntimeFixtures.world()
  private val load: (Main.Args, scholarchain.core.config.ScholarChainConfig) => Either[
    String,
    Main.LocalData
  ] =
    (_, _) => Right(Main.LocalData(w.graph, w.directory, TestWorld.runtime.graphSources))

  "the provider selector" should {
    "default to local, and parse local and hosted" in {
      ServiceSettings.default.hosted shouldBe HostedSettings.local
      ProviderMode.parse("local") shouldBe Some(ProviderMode.Local)
      ProviderMode.parse(" Hosted ") shouldBe Some(ProviderMode.Hosted)
      ProviderMode.parse("cloud") shouldBe None
      Main.parseArgs(argv()).toOption.get.providers shouldBe None
    }

    "parse the hosted flags and refuse bad values without repeating them" in {
      val ok = Main
        .parseArgs(
          argv(
            "--providers",
            "hosted",
            "--anthropic-model",
            model,
            "--hosted-timeout-ms",
            "20000",
            "--hosted-max-attempts",
            "2"
          )
        )
        .toOption
        .get
      ok.providers shouldBe Some(ProviderMode.Hosted)
      ok.anthropicModel shouldBe Some(model)
      ok.hostedTimeoutMillis shouldBe Some(20000L)
      ok.hostedMaxAttempts shouldBe Some(2)
      val bad = Main.parseArgs(argv("--providers", "sk-secret-looking")).left.toOption.get
      bad should include("--providers must be local or hosted")
      bad should not include "sk-secret-looking"
      Main.parseArgs(argv("--anthropic-model", "bad model!")).isLeft shouldBe true
      Main.parseArgs(argv("--hosted-timeout-ms", "abc")).isLeft shouldBe true
    }

    "validate the hosted settings" in {
      HostedSettings(ProviderMode.Hosted, None, None, None).errors should not be empty
      HostedSettings(ProviderMode.Hosted, Some(model), None, None).errors shouldBe empty
      HostedSettings(ProviderMode.Hosted, Some(model), Some(5L), None).errors should not be empty
      HostedSettings(ProviderMode.Hosted, Some(model), None, Some(9)).errors should not be empty
      HostedSettings(ProviderMode.Local, Some(model), None, None).errors should not be empty
    }
  }

  "Main.start" should {
    "refuse hosted providers without keys, naming the variables and no value" in {
      val secretish = "model-sk-ant-should-not-appear"
      val r = Main.start(
        argv("--providers", "hosted", "--anthropic-model", secretish),
        baseEnv,
        Map.empty,
        load,
        _ => (),
        new Fake
      )
      val msg = r.left.toOption.getOrElse(fail("hosted without keys must not start"))
      msg should include(ServiceSettings.AnthropicKeyEnv)
      msg should include(ServiceSettings.VoyageKeyEnv)
      msg should not include secretish
    }

    "refuse hosted providers without a model id" in {
      val r = Main.start(
        argv("--providers", "hosted"),
        baseEnv + (ServiceSettings.AnthropicKeyEnv -> "k1") + (ServiceSettings.VoyageKeyEnv -> "k2"),
        Map.empty,
        load,
        _ => (),
        new Fake
      )
      r.left.toOption.get should include("model id is required")
    }

    "refuse an unknown SC_PROVIDERS value" in {
      val r =
        Main.start(argv(), baseEnv + (ServiceSettings.ProvidersEnv -> "nope"), Map.empty, load)
      r.left.toOption.get should include(ServiceSettings.ProvidersEnv)
    }

    "keep the local rule model by default" in {
      val running = Main
        .start(argv(), baseEnv, Map.empty, load)
        .fold(e => fail(s"did not start: $e"), identity)
      try {
        running.hosted shouldBe None
        running.composition.settings.hosted shouldBe HostedSettings.local
      } finally running.stop()
    }

    "start hosted over a fake transport, take the env fallbacks, and log usage without keys" in {
      val anthropicKey = TestWorld.generatedToken()
      val voyageKey = TestWorld.generatedToken()
      val env = baseEnv ++ Map(
        ServiceSettings.AnthropicKeyEnv -> anthropicKey,
        ServiceSettings.VoyageKeyEnv -> voyageKey,
        ServiceSettings.ProvidersEnv -> "hosted",
        ServiceSettings.AnthropicModelEnv -> model
      )
      val lines = mutable.ArrayBuffer.empty[String]
      val fake = new Fake
      val running = Main
        .launch(argv(), env, Map.empty, line => lines += line, load, fake)
        .fold(code => fail(s"refused with $code: ${lines.mkString(" | ")}"), identity)
      try {
        val h = running.hosted.getOrElse(fail("hosted providers expected"))
        h.llm.model.providerKind shouldBe LlmProviderKind.Hosted
        h.llm.model.modelId shouldBe model
        h.queryEmbedder.model.label shouldBe HostedProviders.ExpectedEmbeddingLabel
        h.queryEmbedder.model.dimension shouldBe 256
        h.queryEmbedder.model.provenance.pipelineRunId shouldBe running.composition.runtime.runtimeRunId
        h.queryEmbedder.embed(Vector("who coauthors with Ada")).isRight shouldBe true
        fake.calls.toVector shouldBe Vector("https://api.voyageai.com/v1/embeddings")
        h.queryEmbedder.usage.snapshot("requests") shouldBe 1L
        h.documentEmbedder.usage.snapshot("requests") shouldBe 0L
        h.usageLine should include("requests=1")
        h.usageLine should include("httpAttempts=0")
      } finally {
        running.stop()
      }
      val all = lines.mkString("\n")
      all should include("hosted providers active")
      all should include("hosted usage llm[")
      all should include("requests=1")
      all should not include anthropicKey
      all should not include voyageKey
    }

    "ignore a stray SC_ANTHROPIC_MODEL when the mode is local (default)" in {
      val running = Main
        .start(argv(), baseEnv + (ServiceSettings.AnthropicModelEnv -> model), Map.empty, load)
        .fold(e => fail(s"did not start: $e"), identity)
      try running.hosted shouldBe None
      finally running.stop()
    }

    "keep refusing an explicit hosted flag in local mode, without repeating its value" in {
      val r = Main.start(argv("--anthropic-model", model), baseEnv, Map.empty, load)
      val msg = r.left.toOption.getOrElse(fail("must be refused"))
      msg should include("provider mode is local")
      msg should not include model
      Main
        .start(argv("--providers", "local", "--hosted-max-attempts", "2"), baseEnv, Map.empty, load)
        .isLeft shouldBe true
    }

    "let the explicit --providers local beat SC_PROVIDERS=hosted" in {
      val env = baseEnv + (ServiceSettings.ProvidersEnv -> "hosted")
      val running = Main
        .start(argv("--providers", "local"), env, Map.empty, load)
        .fold(e => fail(s"did not start: $e"), identity)
      try running.hosted shouldBe None
      finally running.stop()
    }

    "let the --anthropic-model flag beat SC_ANTHROPIC_MODEL, and --providers beat SC_PROVIDERS" in {
      val env = baseEnv ++ Map(
        ServiceSettings.AnthropicKeyEnv -> TestWorld.generatedToken(),
        ServiceSettings.VoyageKeyEnv -> TestWorld.generatedToken(),
        ServiceSettings.ProvidersEnv -> "local",
        ServiceSettings.AnthropicModelEnv -> "env-model"
      )
      val running = Main
        .start(
          argv("--providers", "hosted", "--anthropic-model", "arg-model"),
          env,
          Map.empty,
          load,
          _ => (),
          new Fake
        )
        .fold(e => fail(s"did not start: $e"), identity)
      try running.hosted.get.llm.model.modelId shouldBe "arg-model"
      finally running.stop()
    }
  }
}
