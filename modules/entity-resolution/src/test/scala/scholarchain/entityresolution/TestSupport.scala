package scholarchain.entityresolution

import scholarchain.core.model.{MatchPolicy, SourceType}
import scholarchain.entityresolution.features.{FeatureConfig, MentionView, NameStats}
import scholarchain.entityresolution.matching.{PairEvaluation, PolicyStore, Resolver, RunContext}
import scholarchain.entityresolution.normalize.Normalize

/** Builders shared by the module's feature tests. Synthetic data only. */
object TestSupport {
  val RunId = "run-1b4e28ba-2fa1-4d3b-a3f5-ef19b5a7633b"
  val Ctx: RunContext = RunContext(RunId, "2026-11-05T00:00:00Z", "er-test-v1", Some("test"))
  val Orcid1 = "0000-0002-1825-0097"
  val Orcid2 = "0000-0001-8079-2797"
  val Orcid3 = "0000-0002-1023-8325"

  val policy: MatchPolicy = PolicyStore.default
  val cfg: FeatureConfig = FeatureConfig.default

  /**
   * One mention of `names(pos - 1)` on a synthetic work. The work is `dblp:<key>` for DBLP, and the
   * source is any other source when `source` says so.
   */
  def mention(
      key: String,
      pos: Int,
      names: Vector[String],
      orcid: Option[String] = None,
      source: SourceType = SourceType.Dblp,
      dataset: String = "dblp",
      year: Option[Int] = Some(2015),
      title: String = "A study of things",
      venue: Option[String] = None,
      workKeys: Set[String] = Set.empty,
      sourceAuthorId: Option[String] = None,
      affiliations: Set[String] = Set.empty
  ): MentionView = {
    val workId =
      if (source == SourceType.Dblp) s"dblp:$key" else s"openalex:$key"
    MentionView
      .build(
        workId,
        pos,
        names,
        orcid,
        sourceAuthorId,
        affiliations,
        source,
        dataset,
        "v1",
        key,
        title,
        year,
        venue.orElse(if (source == SourceType.Dblp) Normalize.dblpVenueKey(key) else None),
        workKeys
      )
      .fold(m => throw new IllegalStateException(m), identity)
  }

  def eval(a: MentionView, b: MentionView, stats: NameStats = NameStats.empty): PairEvaluation =
    Resolver.evaluate(a, b, policy, stats, cfg)
}
