package scholarchain.services

import scala.util.control.NonFatal

import scholarchain.core.config.ScholarChainConfigLoader
import scholarchain.core.ids.RunIds
import scholarchain.core.model.LlmModelRef
import scholarchain.core.ports.{LlmCompletion, LlmError, LlmFinishReason, LlmPort, LlmRequest}
import scholarchain.rag.hosted.{AnthropicConfig, AnthropicLlmPort, HttpTransport, JdkHttpTransport}
import scholarchain.rag.runtime.{
  CollaborationWorkflow,
  PromptRegistry,
  QueryPlannerAgent,
  RuntimeConfig,
  RuntimePorts,
  SynthesisReplyDiagnosis
}
import scholarchain.storage.RetryPolicy as StorageRetry
import scholarchain.storage.dynamodb.{
  DynamoEvidenceBundleStore,
  DynamoEvidenceIndexStore,
  DynamoQuerySessionStore,
  LocalDynamoDbClient
}

/**
 * A model port that forwards every request UNCHANGED to the port under it and reports, to `out`,
 * only the SHAPE of each answer-synthesis reply (Phase 15 diagnostic). It never passes a reply text
 * anywhere except to [[SynthesisReplyDiagnosis.diagnose]], whose `render` holds key names, JSON
 * types, counts and codes, never a value.
 *
 * For a synthesis request it prints the attempt number, the finish reason, the provider's token
 * counts and the rendered diagnosis. For a failed call (a Left) it prints only `LlmError.detail`,
 * with the key and the question removed first. Planner requests print nothing on success; a failed
 * planner call prints its redacted detail. The result is returned exactly as the port gave it.
 */
final class ShapeReportingLlm(
    underlying: LlmPort,
    out: String => Unit,
    secrets: Seq[String]
) extends LlmPort {

  def model: LlmModelRef = underlying.model

  private def scrub(detail: String): String =
    secrets.filter(_.nonEmpty).foldLeft(detail)((t, s) => t.replace(s, "[redacted]"))

  def complete(request: LlmRequest): Either[LlmError, LlmCompletion] = {
    val result = underlying.complete(request)
    val stage = request.promptName match {
      case PromptRegistry.SynthesisName => Some("synthesis")
      case PromptRegistry.PlannerName => Some("planner")
      case _ => None
    }
    stage.foreach { name =>
      result match {
        case Left(e) =>
          out(
            s"$name attempt=${request.attempt} LLM-ERROR retryable=${e.retryable} " +
              s"detail=${scrub(e.detail)}"
          )
        case Right(c) if name == "synthesis" =>
          def n(v: Option[Long]) = v.fold("n/a")(_.toString)
          out(
            s"synthesis attempt=${request.attempt} finishReason=${c.finishReason.wire} " +
              s"inputTokens=${n(c.inputTokens)} outputTokens=${n(c.outputTokens)}"
          )
          if (c.finishReason != LlmFinishReason.Completed)
            out("  note: the diagnosis below assumes a completed reply, this one is not")
          SynthesisReplyDiagnosis
            .diagnose(c.outputText)
            .render
            .linesIterator
            .foreach(l => out("  " + l))
        case Right(_) => ()
      }
    }
    result
  }
}

/**
 * Human-run diagnostic of the live answer-synthesis defect (Phase 15). It runs the REAL
 * [[CollaborationWorkflow]] locally over the baked analytics export with the REAL Anthropic model
 * and prints only the SHAPE of every synthesis reply. No test and no agent runs it against the real
 * provider.
 *
 * {{{
 * SynthesisDiagMain [<question>] --export-dir <dir> --spark-run <run ID> [--uri-prefix-map <from>=<to>]
 *   [--anthropic-model <id>]      (model env fallback SC_ANTHROPIC_MODEL; key ANTHROPIC_API_KEY)
 * }}}
 *
 * WIRING, as `Main` and `ServiceComposition` do it: the configuration (`SCHOLARCHAIN_CONFIG_FILE`),
 * `Main.loadExport` (local analytics graph store and local researcher directory over the export,
 * with the same `--uri-prefix-map`), `ServiceComposition.runtimeConfigFor` (the same limits, window
 * and text buckets), the local object store for audit and results, the DynamoDB bundle, session and
 * evidence-index adapters over the in-memory client, the production prompts (three synthesis
 * attempts, two planner attempts) and the production Anthropic adapter configuration
 * (`AnthropicConfig` defaults, including its own transport retry).
 *
 * WHAT DIFFERS FROM THE CLOUD RUN. (1) NO SEMANTIC RETRIEVAL: it would need the Voyage key and S3
 * Vectors with AWS credentials, so no vector store, embedder or text store is wired and the
 * SEMANTIC_CONTEXT stage finds nothing to add; the graph and evidence stages are the same, so the
 * synthesis request carries the same graph evidence but possibly fewer items than the cloud run
 * (whose semantic items, if any, are absent here). (2) No `Resilient*` breaker or timeout layer and
 * no job deadline around the ports. (3) No HTTP layer, no job, no idempotency record. The synthesis
 * prompt, schema and reply handling are the production ones.
 *
 * NO CLOUD CALL. The main refuses to run when the Voyage key variable or any AWS credential
 * variable is in the environment ([[ForbiddenEnv]], names only in the message), and it builds no
 * AWS client. The only network call is to the Anthropic API.
 *
 * STDOUT carries only: a header, per synthesis attempt the attempt number, finish reason, token
 * counts and the shape diagnosis, `planner: ok|rejected`, and `outcome=<code>`. Never the reply
 * text, the question, a claim or answer text, a researcher name, the prompt or the key.
 */
object SynthesisDiagMain {

  val DefaultQuestion = "How many coauthors does Jiawei Han 0001 have?"

  /**
   * Environment variable names whose presence refuses the run (a cloud or paid call could follow).
   */
  val ForbiddenEnv: Vector[String] = Vector(
    ServiceSettings.VoyageKeyEnv,
    "AWS_ACCESS_KEY_ID",
    "AWS_SECRET_ACCESS_KEY",
    "AWS_SESSION_TOKEN",
    "AWS_PROFILE",
    "AWS_DEFAULT_PROFILE",
    "AWS_ROLE_ARN",
    "AWS_WEB_IDENTITY_TOKEN_FILE",
    "AWS_SHARED_CREDENTIALS_FILE",
    "AWS_CONFIG_FILE",
    "AWS_CONTAINER_CREDENTIALS_RELATIVE_URI",
    "AWS_CONTAINER_CREDENTIALS_FULL_URI",
    "AWS_BEARER_TOKEN_BEDROCK"
  )

  val Usage: String =
    "usage: [<question>] --export-dir <dir> --spark-run <run ID> [--uri-prefix-map <from>=<to>] " +
      s"[--anthropic-model <id>] (env fallback ${ServiceSettings.AnthropicModelEnv}, no default); " +
      s"reads ${ServiceSettings.AnthropicKeyEnv} and SCHOLARCHAIN_CONFIG_FILE"

  /** What the workflow runs over: the local ports and the derived runtime configuration. */
  final case class Wiring(ports: RuntimePorts, runtime: RuntimeConfig)

  /** Builds the local wiring from the export, as `Main.start` and `ServiceComposition` do. */
  def localWiring(
      args: Main.Args,
      env: Map[String, String],
      props: Map[String, String],
      load: (Main.Args, scholarchain.core.config.ScholarChainConfig) => Either[
        String,
        Main.LocalData
      ] = Main.loadExport
  ): Either[String, Wiring] =
    for {
      config <- ScholarChainConfigLoader
        .load(env, props)
        .left
        .map(e => s"configuration: ${e.message}")
      data <- load(args, config)
      runtime <- ServiceComposition.runtimeConfigFor(
        config,
        RunIds.newRunId(),
        data.graphSources,
        args.sparkRunId,
        None
      )
    } yield {
      val dynamo = new LocalDynamoDbClient()
      val none = StorageRetry.none
      val d = config.dynamodb
      Wiring(
        RuntimePorts(
          data.graph,
          data.directory,
          None,
          None,
          None,
          Some(Main.localObjectStore()),
          Some(new DynamoEvidenceBundleStore(d.evidenceBundleTable, dynamo, none)),
          Some(new DynamoQuerySessionStore(d.querySessionTable, dynamo, none)),
          Some(new DynamoEvidenceIndexStore(d.evidenceIndexTable, dynamo, none))
        ),
        runtime
      )
    }

  /** The production Anthropic adapter configuration (defaults, including the transport retry). */
  def anthropic(
      transport: HttpTransport = new JdkHttpTransport()
  ): (String, Map[String, String]) => Either[String, LlmPort] =
    (modelId, env) =>
      AnthropicLlmPort
        .create(
          AnthropicConfig(modelId = modelId),
          () => env.get(ServiceSettings.AnthropicKeyEnv),
          transport
        )
        .left
        .map(_ => "the Anthropic port could not be built (check the model id)")

  private def parse(argv: Vector[String]): Either[String, (String, Main.Args, Option[String])] = {
    val (question, rest) = argv match {
      case q +: tail if !q.startsWith("--") => (q, tail)
      case other => (DefaultQuestion, other)
    }
    if (question.trim.isEmpty) Left(s"the question is empty; $Usage")
    else
      Main.parseArgs(rest).left.map(_ => s"arguments refused; $Usage").flatMap { a =>
        if (
          a.providers.isDefined || a.hostedTimeoutMillis.isDefined || a.hostedMaxAttempts.isDefined
        )
          Left(s"provider and hosted flags are not accepted here; $Usage")
        else Right((question, a, a.anthropicModel))
      }
  }

  /**
   * Runs the diagnostic; returns the exit code (0 the workflow ran to an outcome, 1 it failed
   * without one, 2 refused before any network call). Every output line goes through `out`.
   *
   * @param wiringFor
   *   builds the ports and runtime configuration (injectable so a test uses fixtures)
   * @param llmFor
   *   builds the model port from the model id and the environment
   */
  def run(
      argv: Vector[String],
      env: Map[String, String],
      props: Map[String, String],
      out: String => Unit,
      wiringFor: (Main.Args, Map[String, String], Map[String, String]) => Either[String, Wiring] =
        (a, e, p) => localWiring(a, e, p),
      llmFor: (String, Map[String, String]) => Either[String, LlmPort] = anthropic()
  ): Int = {
    val key = env.get(ServiceSettings.AnthropicKeyEnv).map(_.trim).filter(_.nonEmpty)
    val present = ForbiddenEnv.filter(env.contains)
    val setup = for {
      _ <- Either.cond(
        present.isEmpty,
        (),
        "these environment variables must not be set for this diagnostic (names only): " +
          present.mkString(", ")
      )
      parsed <- parse(argv)
      (question, args, flagModel) = parsed
      _ <- key.toRight(s"the environment variable ${ServiceSettings.AnthropicKeyEnv} is required")
      modelId <- flagModel
        .orElse(env.get(ServiceSettings.AnthropicModelEnv))
        .filter(HostedSettings.ModelId.matches)
        .toRight(
          s"the model id is required (${ServiceSettings.AnthropicModelFlag} or " +
            s"${ServiceSettings.AnthropicModelEnv})"
        )
      wiring <- wiringFor(args, env, props)
      _ <- QueryPlannerAgent
        .questionErrors(question, wiring.runtime.limits.maxQuestionChars)
        .toLeft(())
        .left
        .map(_ => "the question is refused (blank or too long)")
      llm <- llmFor(modelId, env)
    } yield (question, wiring, llm, key.getOrElse(""))

    setup match {
      case Left(why) =>
        out(s"synthesis-diag REFUSED before any network call: $why")
        2
      case Right((question, wiring, llm, secret)) =>
        out(
          "synthesis-diag: the real workflow over the local export and the real model; prints " +
            "reply SHAPES only"
        )
        out(
          "synthesis-diag: differs from the cloud run: NO semantic retrieval (no Voyage, no S3 " +
            "Vectors, no AWS), no resilience layer, no HTTP or job layer; production prompts " +
            "and retries"
        )
        val reporting = new ShapeReportingLlm(llm, out, Seq(secret, question))
        try {
          val workflow = new CollaborationWorkflow(wiring.ports, wiring.runtime, reporting)
          workflow.run(RunIds.newQueryId(), question) match {
            case Left(_) =>
              out("synthesis-diag FAILED: the workflow refused to start (configuration or id)")
              1
            case Right(r) =>
              out(s"planner: ${if (r.planned.isDefined) "ok" else "rejected"}")
              out(s"outcome=${r.outcome.wire}")
              0
          }
        } catch {
          case NonFatal(e) =>
            out(s"synthesis-diag FAILED error=${e.getClass.getSimpleName}")
            1
        }
    }
  }

  def main(argv: Array[String]): Unit = {
    val code = run(
      Option(argv).fold(Vector.empty[String])(_.toVector),
      sys.env,
      sys.props.toMap,
      line => println(line)
    )
    sys.exit(code)
  }
}
