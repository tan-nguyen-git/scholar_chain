package scholarchain.entityresolution.matching

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}

import scholarchain.core.json.Json
import scholarchain.core.model.{LinkKind, MatchOutcome, MatchPolicy}
import scholarchain.entityresolution.features.FeatureCatalog

/**
 * Loads and validates the versioned match policy. The thresholds and weights live in the resource
 * `match-policy-researcher-v1.json` (canonical JSON of a core [[MatchPolicy]]), never in code.
 * Changing any number there without a new `policyVersion` fails the digest test.
 */
object PolicyStore {
  val ResourcePath = "/scholarchain/er/match-policy-researcher-v1.json"

  /** Decodes with core validation, then checks the policy fits this module. */
  def decode(json: String): Either[String, MatchPolicy] =
    Json.decode[MatchPolicy](json).left.map(_.message).flatMap(check)

  def check(p: MatchPolicy): Either[String, MatchPolicy] = {
    val scored = FeatureCatalog.all.filter(_.scored).map(_.name).toSet
    val unknown = p.featureWeights.keySet.diff(scored)
    if (p.linkKind != LinkKind.MentionToResearcher)
      Left(s"policy ${p.policyVersion}: only MENTION_TO_RESEARCHER is implemented")
    else if (unknown.nonEmpty)
      Left(s"policy ${p.policyVersion}: weights for unknown or unscored features: $unknown")
    else Right(p)
  }

  def fromResource(path: String = ResourcePath): Either[String, MatchPolicy] = {
    val in = getClass.getResourceAsStream(path)
    if (in == null) Left(s"policy resource not found: $path")
    else
      try decode(new String(in.readAllBytes(), UTF_8).trim)
      finally in.close()
  }

  def fromFile(path: Path): Either[String, MatchPolicy] =
    decode(new String(Files.readAllBytes(path), UTF_8).trim)

  /** The shipped policy. Throws when the resource is invalid: a broken policy must stop a run. */
  lazy val default: MatchPolicy =
    fromResource().fold(m => throw new IllegalStateException(m), identity)

  def canonical(p: MatchPolicy): String =
    MatchPolicy.canonicalJson(p).fold(e => throw new IllegalStateException(e.message), identity)

  /** `sha256:` digest of the canonical JSON: identifies the exact thresholds in force. */
  def digest(p: MatchPolicy): String =
    MatchPolicy.digest(p).fold(e => throw new IllegalStateException(e.message), identity)

  /**
   * Weighted sum of the available features, clamped to [0, 1]; an omitted feature contributes 0. A
   * non-finite feature value (NaN or infinite) is ignored and contributes 0, so it can never raise
   * a score, never produce NaN, and never by itself cause ACCEPT. A non-finite weight is likewise
   * ignored.
   */
  def score(p: MatchPolicy, features: Map[String, Double]): Double = {
    val total = p.featureWeights.iterator.map { (k, w) =>
      val v = features.getOrElse(k, 0.0)
      if (v.isNaN || v.isInfinite || w.isNaN || w.isInfinite) 0.0 else w * v
    }.sum
    math.min(1.0, math.max(0.0, total))
  }

  /** Region of a score; boundary semantics are core's [[MatchPolicy.classify]]. */
  def classify(p: MatchPolicy, score: Double): MatchOutcome = MatchPolicy.classify(p, score)

  /** Human-readable list of the differences between two policies (thresholds, band, weights). */
  def diff(a: MatchPolicy, b: MatchPolicy): Vector[String] = {
    def d(name: String, x: Any, y: Any): Vector[String] =
      if (x == y) Vector.empty else Vector(s"$name: $x -> $y")
    val weightKeys = (a.featureWeights.keySet ++ b.featureWeights.keySet).toVector.sorted
    d("policyVersion", a.policyVersion, b.policyVersion) ++
      d("acceptThreshold", a.acceptThreshold, b.acceptThreshold) ++
      d("rejectThreshold", a.rejectThreshold, b.rejectThreshold) ++
      d("adjudication", a.adjudication, b.adjudication) ++
      d("maxBlockSize", a.maxBlockSize, b.maxBlockSize) ++
      d("oversizePolicy", a.oversizePolicy, b.oversizePolicy) ++
      d("primaryKeyKinds", a.primaryKeyKinds, b.primaryKeyKinds) ++
      d("fallbackKeyKinds", a.fallbackKeyKinds, b.fallbackKeyKinds) ++
      weightKeys.flatMap(k =>
        d(s"weight.$k", a.featureWeights.getOrElse(k, 0.0), b.featureWeights.getOrElse(k, 0.0))
      )
  }
}
