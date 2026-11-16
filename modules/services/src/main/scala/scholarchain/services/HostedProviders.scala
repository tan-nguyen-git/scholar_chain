package scholarchain.services

import scholarchain.core.model.{Provenance, SourceRef}
import scholarchain.rag.hosted.{
  AnthropicConfig,
  AnthropicLlmPort,
  HttpTransport,
  JdkHttpTransport,
  RetryPolicy,
  VoyageConfig,
  VoyageEmbedder
}

/**
 * The hosted providers of one process (Phase 15): the Anthropic LLM port and the Voyage embedder
 * (`voyage-4-lite`, 256 dimensions), built by the composition root.
 *
 * KEYS. The key suppliers read the environment variables named by [[ServiceSettings.VoyageKeyEnv]]
 * and [[ServiceSettings.AnthropicKeyEnv]] at call time. No key is read from a file, stored, logged
 * or put in an error: start-up errors name the variable only.
 *
 * @param documentEmbedder
 *   the index-time instance (`input_type` document)
 * @param queryEmbedder
 *   the query-time instance (`input_type` query), the one to wire as the query embedder
 */
final class HostedProviders private (
    val llm: AnthropicLlmPort,
    val documentEmbedder: VoyageEmbedder,
    val queryEmbedder: VoyageEmbedder
) {

  /** One log line of the usage counters. Counters only: no key, no text, no model response. */
  def usageLine: String = {
    def render(m: Map[String, Long]): String =
      m.toVector.sortBy(_._1).map((k, v) => s"$k=$v").mkString(" ")
    s"scholarchain-services: hosted usage llm[${render(llm.usage.snapshot)}] " +
      s"embedderQuery[${render(queryEmbedder.usage.snapshot)}] " +
      s"embedderDocument[${render(documentEmbedder.usage.snapshot)}]"
  }
}

object HostedProviders {

  /** The label the vector index `embeddingModelId` must carry. */
  val ExpectedEmbeddingLabel = "voyage-4-lite.v1-d256"

  /** Transformation identifier and version of the embedder's model record provenance. */
  val EmbedderTransformationId = "voyage-embedding"
  val EmbedderTransformationVersion = "v1"

  /**
   * Builds both providers, or Left with a sanitized message that names variables and flags only. A
   * missing or blank key, or a missing model id, is refused here, at start-up.
   *
   * @param runId
   *   the pipeline run id of this composition (the runtime run id), recorded in the embedder model
   *   record's provenance
   */
  def build(
      settings: HostedSettings,
      env: Map[String, String],
      sources: Vector[SourceRef],
      runId: String,
      log: String => Unit,
      transport: HttpTransport = new JdkHttpTransport()
  ): Either[String, HostedProviders] = {
    val missing = Vector(ServiceSettings.AnthropicKeyEnv, ServiceSettings.VoyageKeyEnv)
      .filterNot(n => env.get(n).exists(_.trim.nonEmpty))
    val retry = settings.maxAttempts.fold(RetryPolicy())(a => RetryPolicy(maxAttempts = a))
    for {
      _ <- settings.errors match {
        case e if e.nonEmpty => Left(e.mkString("; "))
        case _ if settings.mode != ProviderMode.Hosted =>
          Left("hosted providers requested but the provider mode is local")
        case _ => Right(())
      }
      _ <- Either.cond(
        missing.isEmpty,
        (),
        s"hosted providers need these environment variables set (names only): ${missing.mkString(", ")}"
      )
      model <- settings.anthropicModelId.toRight("the Anthropic model id is required")
      provenance <- Provenance
        .create(
          sources,
          runId,
          EmbedderTransformationId,
          EmbedderTransformationVersion,
          None
        )
        .left
        .map(e => s"embedder provenance: ${e.message}")
      voyageBase = VoyageConfig(retry = retry)
      voyageConfig = settings.timeoutMillis.fold(voyageBase)(t =>
        voyageBase.copy(timeoutMillis = t)
      )
      embedder <- VoyageEmbedder
        .create(
          voyageConfig,
          provenance,
          () => env.get(ServiceSettings.VoyageKeyEnv),
          transport,
          log = log
        )
        .left
        .map(e => s"embedder: $e")
      _ <- Either.cond(
        embedder.model.label == ExpectedEmbeddingLabel && embedder.model.dimension == 256,
        (),
        s"the embedder model label must be $ExpectedEmbeddingLabel with 256 dimensions"
      )
      anthropicBase = AnthropicConfig(modelId = model, retry = retry)
      anthropicConfig = settings.timeoutMillis.fold(anthropicBase)(t =>
        anthropicBase.copy(timeoutMillis = t)
      )
      llm <- AnthropicLlmPort
        .create(
          anthropicConfig,
          () => env.get(ServiceSettings.AnthropicKeyEnv),
          transport,
          log = log
        )
        .left
        .map(e => s"llm: $e")
    } yield new HostedProviders(llm, embedder, embedder.forQueries)
  }
}
