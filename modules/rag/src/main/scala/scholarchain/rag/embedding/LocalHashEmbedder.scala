package scholarchain.rag.embedding

import java.nio.charset.StandardCharsets.UTF_8
import java.security.MessageDigest

import scholarchain.core.model.{
  DistanceMetric,
  EmbeddingModelVersion,
  EmbeddingProviderKind,
  Provenance
}
import scholarchain.core.ports.{EmbeddingError, EmbeddingPort}
import scholarchain.core.validation.{Validated, Validation}

/**
 * The deterministic LOCAL test embedder (human decision 1). No model is called and no network is
 * used. It is NOT a semantic model: it is a signed feature-hashing bag of lower-cased word tokens
 * and token pairs, L2-normalized. Two texts that share words get a high cosine, and identical texts
 * get exactly the same vector. It validates the plumbing (work items, results, keys, model
 * versions, retrieval and context) and says nothing about retrieval quality.
 *
 * The model version label encodes the dimension, because a different dimension is a different
 * output for the same text ([[EmbeddingModelVersion]] requires that). Any change to the algorithm
 * below MUST change [[LocalHashEmbedder.AlgorithmVersion]].
 */
final class LocalHashEmbedder private (val model: EmbeddingModelVersion) extends EmbeddingPort {
  private val dim = model.dimension

  def embed(texts: Vector[String]): Either[EmbeddingError, Vector[Vector[Double]]] =
    if (texts.size > EmbeddingPort.MaxTextsPerCall)
      Left(
        EmbeddingError.of(
          retryable = false,
          s"${texts.size} texts exceed the ${EmbeddingPort.MaxTextsPerCall} per call"
        )
      )
    else if (texts.exists(_ == null))
      Left(EmbeddingError.of(retryable = false, "a text is null"))
    else Right(texts.map(vectorOf))

  private def bucket(feature: String): (Int, Double) = {
    val h = MessageDigest.getInstance("SHA-256").digest(feature.getBytes(UTF_8))
    val v = ((h(0) & 0xff) << 24) | ((h(1) & 0xff) << 16) | ((h(2) & 0xff) << 8) | (h(3) & 0xff)
    val index = java.lang.Integer.remainderUnsigned(v, dim)
    val sign = if ((h(4) & 1) == 0) 1.0 else -1.0
    (index, sign)
  }

  private def vectorOf(text: String): Vector[Double] = {
    val tokens = LocalHashEmbedder.tokens(text)
    val features =
      if (tokens.isEmpty) Vector("\u0000empty:" + text -> 1.0)
      else
        tokens.map(t => ("u:" + t) -> 1.0) ++
          tokens.zip(tokens.drop(1)).map((a, b) => ("b:" + a + " " + b) -> 0.5)
    val acc = new Array[Double](dim)
    features.foreach { (f, w) =>
      val (i, s) = bucket(f)
      acc(i) += s * w
    }
    val norm = math.sqrt(acc.map(x => x * x).sum)
    if (norm == 0.0) {
      // Cancelling features: fall back to one fixed basis direction per text, never a zero vector.
      val (i, _) = bucket("\u0000zero:" + text)
      acc(i) = 1.0
      acc.toVector
    } else acc.toVector.map(_ / norm)
  }
}

object LocalHashEmbedder {
  val ModelId = "local-hash"
  val AlgorithmVersion = "v1"

  /** The width of the Phase 7 vector manifest (one export-wide declaration). */
  val DefaultDimension = 1024

  def versionFor(dimension: Int): String = s"$AlgorithmVersion-d$dimension"

  /** Lower-cased runs of letters and digits. */
  def tokens(text: String): Vector[String] =
    text.toLowerCase(java.util.Locale.ROOT).split("[^\\p{L}\\p{N}]+").toVector.filter(_.nonEmpty)

  /**
   * The model record of this embedder for `dimension`, registered by the run in `provenance`.
   * Cosine is the metric. The record is validated.
   */
  def modelVersion(
      dimension: Int = DefaultDimension,
      provenance: Provenance
  ): Validated[EmbeddingModelVersion] =
    Validation.validate(
      EmbeddingModelVersion(
        EmbeddingModelVersion.family.current,
        ModelId,
        versionFor(dimension),
        dimension,
        DistanceMetric.Cosine,
        EmbeddingProviderKind.LocalDeterministic,
        provenance
      )
    )

  /**
   * An embedder for `dimension`. Fails when the model record is invalid (for example no
   * provenance).
   */
  def create(
      dimension: Int = DefaultDimension,
      provenance: Provenance
  ): Validated[LocalHashEmbedder] =
    modelVersion(dimension, provenance).map(new LocalHashEmbedder(_))
}
