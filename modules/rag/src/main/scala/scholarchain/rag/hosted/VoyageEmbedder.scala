package scholarchain.rag.hosted

import java.util.concurrent.atomic.AtomicLong

import scala.util.control.NonFatal

import scholarchain.core.model.{
  DistanceMetric,
  EmbeddingModelVersion,
  EmbeddingProviderKind,
  Provenance
}
import scholarchain.core.ports.{EmbeddingError, EmbeddingPort}
import scholarchain.core.validation.{Validated, Validation}

/**
 * Configuration of the Voyage AI embedder (Phase 15). The model and dimension default to the
 * project decision (`voyage-4-lite`, 256). `baseUrl` is overridable for a local stub server only.
 *
 * @param inputType
 *   Voyage `input_type`: `document` for stored text, `query` for a question. The `EmbeddingPort`
 *   has no such argument, so a query embedder is a second instance ([[VoyageEmbedder.forQueries]]).
 * @param maxTextsPerRequest
 *   texts per HTTP request, at most [[EmbeddingPort.MaxTextsPerCall]]; a larger `embed` call is
 *   split into several requests
 */
final case class VoyageConfig(
    modelId: String = VoyageConfig.DefaultModelId,
    dimension: Int = VoyageConfig.DefaultDimension,
    baseUrl: String = VoyageConfig.DefaultBaseUrl,
    inputType: String = "document",
    maxTextsPerRequest: Int = 128,
    timeoutMillis: Long = 30000L,
    retry: RetryPolicy = RetryPolicy()
)

object VoyageConfig {
  val DefaultModelId = "voyage-4-lite"
  val DefaultDimension = 256
  val DefaultBaseUrl = "https://api.voyageai.com/v1"
  val AllowedInputTypes: Set[String] = Set("document", "query")
}

/**
 * Counters of one embedder instance: HTTP requests (every attempt, retries included), texts,
 * provider-reported tokens, wall time.
 */
final class EmbeddingUsage {
  val requests = new AtomicLong
  val texts = new AtomicLong
  val totalTokens = new AtomicLong
  val latencyMillis = new AtomicLong
  val retries = new AtomicLong

  def snapshot: Map[String, Long] = Map(
    "requests" -> requests.get,
    "texts" -> texts.get,
    "totalTokens" -> totalTokens.get,
    "latencyMillis" -> latencyMillis.get,
    "retries" -> retries.get
  )
}

/**
 * The hosted [[EmbeddingPort]] on the Voyage AI embeddings endpoint. JDK HTTP only.
 *
 * The key comes from `apiKey`, an injected supplier (the service wires it from the environment
 * variable VOYAGE_API_KEY). It is never logged or put in an error. Every output is checked with
 * [[EmbeddingPort.checkOutput]] (count, 256 numbers each, finite) before it is returned.
 */
final class VoyageEmbedder private (
    val model: EmbeddingModelVersion,
    config: VoyageConfig,
    apiKey: () => Option[String],
    transport: HttpTransport,
    sleep: Long => Unit,
    log: String => Unit
) extends EmbeddingPort {

  val usage = new EmbeddingUsage

  private val url = config.baseUrl + "/embeddings"
  private val caller = new RetryingCaller(
    transport,
    config.retry,
    config.timeoutMillis,
    sleep,
    (attempt, detail) => {
      usage.retries.incrementAndGet()
      log(s"voyage embeddings retry, attempt $attempt: $detail")
    }
  )

  /** The same embedder with another `input_type` (and the same model record). */
  def forQueries: VoyageEmbedder =
    new VoyageEmbedder(model, config.copy(inputType = "query"), apiKey, transport, sleep, log)

  def embed(texts: Vector[String]): Either[EmbeddingError, Vector[Vector[Double]]] =
    if (texts == null || texts.exists(_ == null))
      Left(EmbeddingError.of(retryable = false, "a text is null"))
    else if (texts.size > EmbeddingPort.MaxTextsPerCall)
      Left(
        EmbeddingError.of(
          retryable = false,
          s"${texts.size} texts exceed the ${EmbeddingPort.MaxTextsPerCall} per call"
        )
      )
    else if (texts.exists(_.trim.isEmpty))
      Left(EmbeddingError.of(retryable = false, "a text is blank"))
    else if (texts.isEmpty) Right(Vector.empty)
    else {
      val batches = texts.grouped(config.maxTextsPerRequest).toVector
      val acc = Vector.newBuilder[Vector[Double]]
      var failure: Option[EmbeddingError] = None
      val it = batches.iterator
      while (failure.isEmpty && it.hasNext)
        requestBatch(it.next()) match {
          case Left(e) => failure = Some(e)
          case Right(vs) => acc ++= vs
        }
      failure match {
        case Some(e) => Left(e)
        case None => EmbeddingPort.checkOutput(model, texts, acc.result())
      }
    }

  private def requestBatch(
      batch: Vector[String]
  ): Either[EmbeddingError, Vector[Vector[Double]]] = {
    val body = ujson.write(
      ujson.Obj(
        "input" -> ujson.Arr.from(batch),
        "model" -> config.modelId,
        "input_type" -> config.inputType,
        "output_dimension" -> config.dimension,
        "output_dtype" -> "float",
        "truncation" -> false
      )
    )
    val started = System.nanoTime()
    val call = caller.run[(Vector[Vector[Double]], Long)](
      url,
      k => Map("authorization" -> s"Bearer $k"),
      body,
      apiKey,
      reply =>
        if (reply.status / 100 != 2) Left(caller.statusFailure(reply, "voyage"))
        else decode(reply.body, batch.size)
    )
    usage.latencyMillis.addAndGet((System.nanoTime() - started) / 1000000L)
    usage.requests.addAndGet(call.attempts.toLong)
    call.result match {
      case Left(f) => Left(EmbeddingError.of(f.retryable, f.detail))
      case Right((vectors, tokens)) =>
        usage.texts.addAndGet(batch.size.toLong)
        usage.totalTokens.addAndGet(tokens)
        Right(vectors)
    }
  }

  /** Decodes `{"data":[{"index":i,"embedding":[...]}],"usage":{"total_tokens":n}}`. */
  private def decode(
      text: String,
      expected: Int
  ): Either[CallFailure, (Vector[Vector[Double]], Long)] =
    try {
      val json = ujson.read(text)
      val data = json("data").arr.toVector
      if (data.size != expected)
        Left(FinalFailure(s"voyage returned ${data.size} embeddings for $expected texts"))
      else {
        val indexed = data.map { d =>
          val i = d("index").num.toInt
          val v = d("embedding").arr.toVector.map(_.num)
          (i, v)
        }
        val ordered = indexed.sortBy(_._1)
        if (ordered.map(_._1) != Vector.range(0, expected))
          Left(FinalFailure("voyage returned unexpected embedding indexes"))
        else {
          val tokens = json.obj.get("usage").flatMap(_.obj.get("total_tokens")).map(_.num.toLong)
          Right((ordered.map(_._2), tokens.getOrElse(0L)))
        }
      }
    } catch {
      case NonFatal(_) => Left(FinalFailure("voyage returned a response that could not be decoded"))
    }
}

object VoyageEmbedder {

  /** The label that vectors are stored under, for example `voyage-4-lite.v1-d256`. */
  def versionFor(dimension: Int): String = s"v1-d$dimension"

  /** The model record of this embedder, registered by the run in `provenance`. Validated. */
  def modelVersion(config: VoyageConfig, provenance: Provenance): Validated[EmbeddingModelVersion] =
    Validation.validate(
      EmbeddingModelVersion(
        EmbeddingModelVersion.family.current,
        config.modelId,
        versionFor(config.dimension),
        config.dimension,
        DistanceMetric.Cosine,
        EmbeddingProviderKind.Hosted,
        provenance
      )
    )

  /**
   * Builds the embedder. Left (a message, never a key) when the configuration is unusable: bad base
   * URL, bad batch size or input type, or an invalid model record (for example no provenance). The
   * key supplier is called only when a request is made.
   */
  def create(
      config: VoyageConfig,
      provenance: Provenance,
      apiKey: () => Option[String],
      transport: HttpTransport = new JdkHttpTransport(),
      sleep: Long => Unit = ms => Thread.sleep(ms),
      log: String => Unit = _ => ()
  ): Either[String, VoyageEmbedder] =
    for {
      base <- HttpsOnly.check(config.baseUrl)
      _ <- Either.cond(
        config.maxTextsPerRequest >= 1 && config.maxTextsPerRequest <= EmbeddingPort.MaxTextsPerCall,
        (),
        s"maxTextsPerRequest must be in [1, ${EmbeddingPort.MaxTextsPerCall}]"
      )
      _ <- Either.cond(
        VoyageConfig.AllowedInputTypes.contains(config.inputType),
        (),
        "inputType must be document or query"
      )
      _ <- Either.cond(config.timeoutMillis >= 1L, (), "timeoutMillis must be positive")
      _ <- Either.cond(apiKey != null, (), "the API key supplier is missing")
      m <- modelVersion(config, provenance).left.map(e => s"invalid model record: ${e.message}")
    } yield new VoyageEmbedder(
      m,
      config.copy(baseUrl = base),
      apiKey,
      transport,
      sleep,
      log
    )
}
