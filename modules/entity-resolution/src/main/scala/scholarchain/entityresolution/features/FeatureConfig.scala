package scholarchain.entityresolution.features

import java.nio.charset.StandardCharsets.UTF_8

import scholarchain.core.model.SourceType

/**
 * Parameters of the feature functions. They are data (a versioned resource), not constants in the
 * code. A change to any of them is a new `featureSetVersion` and is reported like a threshold
 * change.
 *
 * @param coauthorSaturation
 *   shared coauthors at which `coauthor_overlap` reaches 1
 * @param citationSaturation
 *   shared cited works at which `citation_evidence` reaches 1
 * @param yearWindow
 *   year distance at which `year_proximity` reaches 0
 * @param sourceReliability
 *   trust of each source family in [0, 1], keyed by `SourceType.wire`
 */
final case class FeatureConfig(
    featureSetVersion: String,
    coauthorSaturation: Int,
    citationSaturation: Int,
    yearWindow: Int,
    sourceReliability: Map[String, Double],
    stopwords: Set[String]
) {
  def reliability(s: SourceType): Double = sourceReliability.getOrElse(s.wire, 0.5)
}

object FeatureConfig {
  val ResourcePath = "/scholarchain/er/feature-config-v1.json"

  def parse(json: String): FeatureConfig = {
    val o = ujson.read(json).obj
    FeatureConfig(
      o("featureSetVersion").str,
      o("coauthorSaturation").num.toInt,
      o("citationSaturation").num.toInt,
      o("yearWindow").num.toInt,
      o("sourceReliability").obj.map((k, v) => k -> v.num).toMap,
      o("stopwords").arr.map(_.str).toSet
    )
  }

  def fromResource(path: String = ResourcePath): FeatureConfig = {
    val in = getClass.getResourceAsStream(path)
    require(in != null, s"feature config resource not found: $path")
    try parse(new String(in.readAllBytes(), UTF_8))
    finally in.close()
  }

  lazy val default: FeatureConfig = fromResource()
}
