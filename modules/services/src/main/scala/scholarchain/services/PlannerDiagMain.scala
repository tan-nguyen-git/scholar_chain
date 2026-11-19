package scholarchain.services

import scala.util.control.NonFatal

import scholarchain.core.config.ScholarChainConfigLoader
import scholarchain.core.ids.{StableIds, RunIds}
import scholarchain.core.model.WindowKind
import scholarchain.core.ports.{LlmFinishReason, LlmPort, LlmRequest}
import scholarchain.rag.hosted.{
  AnthropicConfig,
  AnthropicLlmPort,
  HttpTransport,
  JdkHttpTransport,
  RetryPolicy
}
import scholarchain.rag.runtime.{
  PlannerReplyDiagnosis,
  PromptRegistry,
  QueryPlannerAgent,
  RuntimeConfig
}

/**
 * Human-run diagnostic of the live planner defect (Phase 15). It sends the production planner
 * request ONCE to the real Anthropic model and prints only the SHAPE of the reply. No test and no
 * agent runs it against the real provider.
 *
 * {{{
 * PlannerDiagMain <question> [--anthropic-model <id>]    (env fallback SC_ANTHROPIC_MODEL)
 * }}}
 *
 * REQUEST. Built exactly as `QueryPlannerAgent` builds it: [[PromptRegistry.planner]] (record and
 * instructions), `QueryPlannerAgent.requestData` (question, allowed operations, ranking metrics,
 * bridge measures, default window) and `LlmRequest.of` with attempt 1. The default window comes
 * from the loaded configuration (`SCHOLARCHAIN_CONFIG_FILE`), as in the service. The adapter
 * (AnthropicLlmPort) puts the instructions in `system` and the data in the two delimited blocks, as
 * in production. Attempts are fixed at 1: no retry.
 *
 * KEY. Read only from the environment variable named by [[ServiceSettings.AnthropicKeyEnv]]. If it
 * is missing or blank the run is refused before any network call. The wrapper script, not this
 * main, prompts for it.
 *
 * STDOUT carries only: the finish reason, the provider-reported input and output token counts and
 * `PlannerReplyDiagnosis.diagnose(outputText).render` (decision code, key names with JSON types,
 * missing and unexpected key names, error codes, scrubbed error paths). It never prints the reply
 * text or any substring of it, the question, the system prompt, the request body or the key. The
 * reply text is passed to the diagnosis and nowhere else.
 *
 * FAILED COMPLETION. Only `LlmError.detail` is printed. The adapter builds it from a fixed status
 * phrase and, for a 4xx reply, the provider's own short `error.type` only (the provider
 * `error.message` is never copied); the key is removed first, control characters are stripped and
 * the text is capped at 200 characters (see `RetryingCaller` and `Redactor` in rag). It holds no
 * reply content of a successful call. As a second guard this main also removes the key and the
 * question from the detail before printing.
 */
object PlannerDiagMain {

  val Usage = "usage: <question> [--anthropic-model <id>] (env fallback SC_ANTHROPIC_MODEL, " +
    s"no default); reads ${ServiceSettings.AnthropicKeyEnv}"

  /** Builds the one-attempt Anthropic port. A Left names variables and flags only. */
  def anthropic(
      transport: HttpTransport = new JdkHttpTransport()
  ): (String, Map[String, String]) => Either[String, LlmPort] =
    (modelId, env) =>
      AnthropicLlmPort
        .create(
          AnthropicConfig(modelId = modelId, retry = RetryPolicy(maxAttempts = 1)),
          () => env.get(ServiceSettings.AnthropicKeyEnv),
          transport
        )
        .left
        .map(_ => "the Anthropic port could not be built (check the model id)")

  /** The default window of the service configuration, as `ServiceComposition` computes it. */
  def configuredWindow(
      env: Map[String, String],
      props: Map[String, String]
  ): Either[String, String] =
    ScholarChainConfigLoader
      .load(env, props)
      .left
      .map(_ => "the configuration could not be loaded (set SCHOLARCHAIN_CONFIG_FILE)")
      .flatMap(c =>
        StableIds.windowId(WindowKind.FixedRange, c.graph.windowStartYear, c.graph.windowEndYear)
      )

  private def parse(argv: Vector[String]): Either[String, (String, Option[String])] =
    argv match {
      case Vector(q) if q.nonEmpty && !q.startsWith("--") => Right((q, None))
      case Vector(q, ServiceSettings.AnthropicModelFlag, m)
          if q.nonEmpty && !q.startsWith("--") && HostedSettings.ModelId.matches(m) =>
        Right((q, Some(m)))
      case _ => Left(s"arguments refused (the question is required); $Usage")
    }

  /** Removes the key and the question from a text before it is printed. */
  private def scrub(detail: String, secrets: Seq[String]): String =
    secrets.filter(_.nonEmpty).foldLeft(detail)((t, s) => t.replace(s, "[redacted]"))

  /**
   * Runs the diagnostic; returns the exit code (0 the call completed, 1 the call failed, 2 refused
   * before any network call). Every output line goes through `out`.
   */
  def run(
      argv: Vector[String],
      env: Map[String, String],
      out: String => Unit,
      window: () => Either[String, String] = () => configuredWindow(sys.env, sys.props.toMap),
      llmFor: (String, Map[String, String]) => Either[String, LlmPort] = anthropic()
  ): Int = {
    val key = env.get(ServiceSettings.AnthropicKeyEnv).map(_.trim).filter(_.nonEmpty)
    val setup = for {
      parsed <- parse(argv)
      (question, flagModel) = parsed
      _ <- key.toRight(s"the environment variable ${ServiceSettings.AnthropicKeyEnv} is required")
      modelId <- flagModel
        .orElse(env.get(ServiceSettings.AnthropicModelEnv))
        .filter(HostedSettings.ModelId.matches)
        .toRight(
          s"the model id is required (${ServiceSettings.AnthropicModelFlag} or " +
            s"${ServiceSettings.AnthropicModelEnv})"
        )
      windowId <- window()
      llm <- llmFor(modelId, env)
      config = RuntimeConfig(
        RunIds.newRunId(),
        "diagnostic",
        "diagnostic",
        windowId,
        Vector.empty,
        RunIds.newRunId(),
        "diagnostic"
      )
      _ <- QueryPlannerAgent.questionErrors(question, config.limits.maxQuestionChars).toLeft(())
      data = new QueryPlannerAgent(llm, config).requestData(question)
      planner = PromptRegistry.planner
      request <- LlmRequest.of(planner.record, planner.instructions, data, 1)
    } yield (llm, request, question, key.getOrElse(""))

    setup match {
      case Left(why) =>
        out(s"planner-diag REFUSED before any network call: $why")
        2
      case Right((llm, request, question, secret)) =>
        out("planner-diag: one attempt, no retry; prints the shape of the reply only")
        try {
          llm.complete(request) match {
            case Left(e) =>
              out(s"planner-diag FAILED error=${scrub(e.detail, Seq(secret, question))}")
              1
            case Right(c) =>
              def n(v: Option[Long]) = v.fold("n/a")(_.toString)
              out(s"finishReason=${c.finishReason.wire}")
              out(s"inputTokens=${n(c.inputTokens)} outputTokens=${n(c.outputTokens)}")
              if (c.finishReason != LlmFinishReason.Completed)
                out("note: the diagnosis below assumes a completed reply, this one is not")
              out(PlannerReplyDiagnosis.diagnose(c.outputText).render)
              0
          }
        } catch {
          case NonFatal(e) =>
            out(s"planner-diag FAILED error=${e.getClass.getSimpleName}")
            1
        }
    }
  }

  def main(argv: Array[String]): Unit = {
    val code = run(
      Option(argv).fold(Vector.empty[String])(_.toVector),
      sys.env,
      line => println(line)
    )
    sys.exit(code)
  }
}
