package scholarchain.services

import scala.collection.mutable

import org.apache.pekko.http.scaladsl.model.*
import org.scalatest.wordspec.AnyWordSpec
import scholarchain.core.model.{LlmModelRef, LlmProviderKind}
import scholarchain.core.ports.{LlmCompletion, LlmError, LlmPort, LlmRequest}
import scholarchain.rag.hosted.{HttpReply, HttpTransport, TransportFailure}
import scholarchain.rag.runtime.LocalRuleModel

/**
 * Queries through the composition with a hosted-kind LLM: the hosted adapter over a fake transport
 * (failure paths, breaker, config values reaching the adapter, key redaction) and a hosted-looking
 * wrapper of the local rule model (the note derived from the provider kind). No network, no real
 * key.
 */
final class HostedQuerySpec extends AnyWordSpec with ApiSpecSupport {

  private val question = "How many coauthors does Ada Lovelace have?"
  private val localNoteText = "deterministic local rule model"

  /** The local rule model, reporting a hosted model reference. */
  private final class HostedLooking extends LlmPort {
    private val inner = new LocalRuleModel()
    val model: LlmModelRef = LlmModelRef("test-hosted", "v1", LlmProviderKind.Hosted)
    def complete(r: LlmRequest): Either[LlmError, LlmCompletion] =
      inner.complete(r).map(_.copy(model = model))
  }

  /** Replies with one status and a body that may echo the key; records url and timeout. */
  private final class Echo(status: Int, echoKey: Option[String]) extends HttpTransport {
    val urls = mutable.ArrayBuffer.empty[String]
    val timeouts = mutable.ArrayBuffer.empty[Long]
    def postJson(
        url: String,
        headers: Map[String, String],
        body: String,
        timeoutMillis: Long
    ): Either[TransportFailure, HttpReply] = synchronized {
      urls += url
      timeouts += timeoutMillis
      val echoed = echoKey.getOrElse("")
      Right(HttpReply(status, s"""{"error":{"message":"bad key $echoed"}}""", None))
    }
    def count: Int = synchronized(urls.size)
  }

  private def hosted(
      transport: HttpTransport,
      key: String,
      attempts: Int,
      timeout: Long,
      log: String => Unit
  ): HostedProviders =
    HostedProviders
      .build(
        HostedSettings(ProviderMode.Hosted, Some("test-model-id-1"), Some(timeout), Some(attempts)),
        Map(ServiceSettings.AnthropicKeyEnv -> key, ServiceSettings.VoyageKeyEnv -> key),
        TestWorld.runtime.graphSources,
        TestWorld.runtime.runtimeRunId,
        log,
        transport
      )
      .fold(e => fail(e), identity)

  private def run(h: TestWorld.Harness): (StatusCode, String) = {
    var out: (StatusCode, String) = (StatusCodes.OK, "")
    postQuery(queryBody(question), queryAuth, keyHeader(newKey())) ~> h.composition.routes.route ~>
      check { out = (status, responseAs[String]) }
    out
  }

  "the answer notes" should {
    "carry the local-model note by default, and drop it when the wired model is hosted" in {
      val local = open()
      val (ls, lb) = run(local)
      ls shouldBe StatusCodes.OK
      lb should include(localNoteText)

      val h = TestWorld.harness(llmOverride = Some(new HostedLooking))
      try {
        val (hs, hb) = run(h)
        hs shouldBe StatusCodes.OK
        ujson.read(hb)("outcome").str shouldBe "ANSWERED"
        hb should not include localNoteText
        h.llm.calls.get() should be > 0
      } finally h.close()
    }
  }

  "a hosted provider that answers 401 with the key echoed" should {
    "never put the key in the response, the logs or the usage line" in {
      val key = TestWorld.generatedToken()
      val logs = mutable.ArrayBuffer.empty[String]
      val t = new Echo(401, Some(key))
      val p =
        hosted(
          t,
          key,
          attempts = 1,
          timeout = 20000L,
          line => logs.synchronized { logs += line; () }
        )
      val h = TestWorld.harness(llmOverride = Some(p.llm))
      try {
        val (_, body) = run(h)
        t.count should be > 0
        body should not include key
        assertNoLeak(body)
        p.llm.usage.snapshot("failures") should be > 0L
        (logs.toVector :+ p.usageLine).foreach(_ should not include key)
      } finally h.close()
    }
  }

  "a hosted provider that keeps failing with a retryable 503" should {
    "pass the timeout and attempts to the adapter, and open the breaker so the provider is not called" in {
      val key = TestWorld.generatedToken()
      val t = new Echo(503, Some(key))
      val p = hosted(t, key, attempts = 2, timeout = 20000L, _ => ())
      val h = TestWorld.harness(llmOverride = Some(p.llm))
      try {
        (1 to 8).foreach { _ =>
          val (_, body) = run(h)
          body should not include key
        }
        val calls = p.llm.usage.snapshot("calls")
        calls should be > 0L
        // Each LLM call made exactly the configured two attempts, each with the configured timeout.
        p.llm.usage.snapshot("httpAttempts") shouldBe calls * 2
        t.timeouts.toSet shouldBe Set(20000L)
        t.urls.toSet shouldBe Set("https://api.anthropic.com/v1/messages")
        // The breaker (5 consecutive failures) is open: more queries add no provider call.
        val before = t.count
        (1 to 3).foreach(_ => run(h))
        t.count shouldBe before
      } finally h.close()
    }
  }
}
