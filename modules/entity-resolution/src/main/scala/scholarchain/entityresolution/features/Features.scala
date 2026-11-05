package scholarchain.entityresolution.features

import scholarchain.entityresolution.normalize.{Normalize, Similarity}

/** Frequency of folded full names in the working universe, for the `name_rarity` feature. */
final case class NameStats(counts: Map[String, Int]) {
  def frequency(m: MentionView): Int = counts.getOrElse(m.name.full, 1).max(1)
}

object NameStats {
  val empty: NameStats = NameStats(Map.empty)

  def of(mentions: Iterable[MentionView]): NameStats =
    NameStats(
      mentions.foldLeft(Map.empty[String, Int])((acc, m) =>
        acc.updated(m.name.full, acc.getOrElse(m.name.full, 0) + 1)
      )
    )
}

/**
 * Pair features for researcher-identity resolution. Each value is in [0, 1] unless the catalog says
 * otherwise. A feature whose evidence is unavailable is OMITTED from the map: absent evidence
 * contributes 0 to the score (it never raises it) and the omission is visible in the decision.
 * Definitions are in [[FeatureCatalog]]. Nothing here reads a label, a score or a decision.
 */
object Features {

  def compute(
      a: MentionView,
      b: MentionView,
      stats: NameStats,
      cfg: FeatureConfig
  ): Map[String, Double] = {
    val out = scala.collection.mutable.LinkedHashMap.empty[String, Double]

    out("name_similarity") = nameSimilarity(a, b)
    out("surname_match") = surnameMatch(a, b)
    givenNameCompat(a, b).foreach(out("given_name_compat") = _)
    initialsCompat(a, b).foreach(out("initials_compat") = _)
    out("name_rarity") = nameRarity(stats.frequency(a).max(stats.frequency(b)))
    out("author_order_agreement") = 1.0 - math.abs(relPos(a) - relPos(b))

    if (a.teamSize > 1 && b.teamSize > 1) {
      val shared = a.coauthorKeys.intersect(b.coauthorKeys).size
      out("shared_coauthor_count") = shared.toDouble
      out("coauthor_overlap") = math.min(shared, cfg.coauthorSaturation).toDouble /
        cfg.coauthorSaturation
    }
    if (a.affiliations.nonEmpty && b.affiliations.nonEmpty)
      out("affiliation_compat") =
        if (a.affiliations.intersect(b.affiliations).nonEmpty) 1.0 else 0.0
    sharedExternalId(a, b).foreach(out("shared_external_id") = _)

    val ta = Normalize.titleTokens(a.title, cfg.stopwords)
    val tb = Normalize.titleTokens(b.title, cfg.stopwords)
    if (ta.nonEmpty && tb.nonEmpty) out("title_similarity") = Similarity.jaccard(ta, tb)

    for (ya <- a.year; yb <- b.year) {
      val d = math.abs(ya - yb)
      out("year_distance") = d.toDouble
      out("year_proximity") = 1.0 - math.min(d, cfg.yearWindow).toDouble / cfg.yearWindow
    }
    for (va <- a.venueKey; vb <- b.venueKey) out("venue_compat") = if (va == vb) 1.0 else 0.0
    for (ca <- a.citedWorks; cb <- b.citedWorks if ca.nonEmpty && cb.nonEmpty)
      out("citation_evidence") =
        math.min(ca.intersect(cb).size, cfg.citationSaturation).toDouble / cfg.citationSaturation
    out("source_reliability") = math.min(cfg.reliability(a.source), cfg.reliability(b.source))
    out.toMap
  }

  def relPos(m: MentionView): Double =
    if (m.teamSize <= 1) 0.0 else (m.position - 1).toDouble / (m.teamSize - 1)

  def nameRarity(frequency: Int): Double = 1.0 / (1.0 + math.log(frequency.max(1)) / math.log(2.0))

  private def sortedTokens(n: String): String = Normalize.tokens(n).sorted.mkString(" ")

  def nameSimilarity(a: MentionView, b: MentionView): Double = {
    val pairs = Seq((a.name, b.name), (a.nameDe, b.nameDe), (a.name, b.nameDe), (a.nameDe, b.name))
    pairs.map { (x, y) =>
      math.max(
        Similarity.jaroWinkler(x.full, y.full),
        Similarity.jaroWinkler(sortedTokens(x.full), sortedTokens(y.full))
      )
    }.max
  }

  /** Surname equality; containment of one surname among the other's tokens counts 0.7. */
  def surnameMatch(a: MentionView, b: MentionView): Double =
    if (a.surnameKeys.intersect(b.surnameKeys).nonEmpty) 1.0
    else {
      val ta = a.name.allTokens.toSet ++ a.nameDe.allTokens
      val tb = b.name.allTokens.toSet ++ b.nameDe.allTokens
      if (a.surnameKeys.exists(tb.contains) || b.surnameKeys.exists(ta.contains)) 0.7 else 0.0
    }

  def givenNameCompat(a: MentionView, b: MentionView): Option[Double] =
    (a.name.givenNames.headOption, b.name.givenNames.headOption) match {
      case (Some(x), Some(y)) =>
        Some(
          if (x == y) { if (x.length == 1) 0.6 else 1.0 }
          else if (x.length == 1 || y.length == 1) { if (x.head == y.head) 0.6 else 0.0 }
          else if (x.head != y.head) 0.0
          else if (Similarity.jaroWinkler(x, y) >= 0.9) 0.8
          else 0.0
        )
      case _ => None
    }

  def initialsCompat(a: MentionView, b: MentionView): Option[Double] = {
    val (ia, ib) = (a.name.initials, b.name.initials)
    if (ia.isEmpty || ib.isEmpty) None
    else if (ia == ib) Some(1.0)
    else if (ia.startsWith(ib) || ib.startsWith(ia)) Some(0.7)
    else if (ia.head == ib.head) Some(0.3)
    else Some(0.0)
  }

  /** 1 when a person identifier is shared, 0 when both have one of a scheme and they differ. */
  def sharedExternalId(a: MentionView, b: MentionView): Option[Double] = {
    val common = a.externalIds.keySet.intersect(b.externalIds.keySet)
    if (common.isEmpty) None
    else if (common.exists(s => a.ids(s).intersect(b.ids(s)).nonEmpty)) Some(1.0)
    else Some(0.0)
  }

  /**
   * The policy-free raw features a blocking join may attach to a MatchCandidate. Defined only from
   * the two mention records, with no name folding, so another module can compute them identically.
   */
  def rawFeatures(a: MentionView, b: MentionView): Map[String, Double] = {
    val out = scala.collection.mutable.LinkedHashMap.empty[String, Double]
    for (ya <- a.year; yb <- b.year) out("year_distance") = math.abs(ya - yb).toDouble
    for (va <- a.venueKey; vb <- b.venueKey) out("same_venue") = if (va == vb) 1.0 else 0.0
    sharedOrcid(a, b).foreach(out("same_orcid") = _)
    out("relative_position_distance") = math.abs(relPos(a) - relPos(b))
    out("shared_affiliation_count") = a.affiliations.intersect(b.affiliations).size.toDouble
    out("same_dataset") = if (a.datasetId == b.datasetId) 1.0 else 0.0
    out.toMap
  }

  private def sharedOrcid(a: MentionView, b: MentionView): Option[Double] = {
    val s = scholarchain.core.model.IdentifierScheme.Orcid
    if (a.ids(s).isEmpty || b.ids(s).isEmpty) None
    else Some(if (a.ids(s).intersect(b.ids(s)).nonEmpty) 1.0 else 0.0)
  }
}

/** A feature name with its written definition. */
final case class FeatureDef(
    name: String,
    definition: String,
    scored: Boolean,
    hadoopRaw: Boolean
)

/**
 * The single written definition of every feature (feature set `er-features-v1`). `hadoopRaw` marks
 * the policy-free raw features that J06 may compute into `MatchCandidate.rawFeatures`; every other
 * feature stays in this module. `scored` marks features that have a weight in the match policy.
 */
object FeatureCatalog {
  val all: Vector[FeatureDef] = Vector(
    FeatureDef(
      "name_similarity",
      "max over name variants (plain and German-umlaut-expanded fold) of Jaro-Winkler of the " +
        "folded full names `given... surname` and of their alphabetically sorted tokens (order-" +
        "insensitive). Always available.",
      scored = true,
      hadoopRaw = false
    ),
    FeatureDef(
      "surname_match",
      "1.0 when the folded surname keys (spaces removed; plain or German-expanded) are equal; 0.7 " +
        "when one surname is among the other name's tokens (compound surnames, swapped order); " +
        "else 0.0. Always available.",
      scored = true,
      hadoopRaw = false
    ),
    FeatureDef(
      "given_name_compat",
      "First given-name tokens x, y: 1.0 equal full names; 0.6 equal single letters, or an " +
        "initial against a full name with the same letter; 0.8 two full names with the same " +
        "first letter and Jaro-Winkler >= 0.9; else 0.0. Omitted when either name has no given " +
        "name.",
      scored = true,
      hadoopRaw = false
    ),
    FeatureDef(
      "initials_compat",
      "Initials strings ia, ib (first letter of each given token): 1.0 equal; 0.7 one is a " +
        "prefix of the other; 0.3 same first letter only; 0.0 otherwise. Omitted when either is " +
        "empty.",
      scored = true,
      hadoopRaw = false
    ),
    FeatureDef(
      "name_rarity",
      "1 / (1 + log2(n)) where n is the larger count, in the working universe, of mentions with " +
        "the same folded full name as either mention (n >= 1). Common names score low.",
      scored = true,
      hadoopRaw = false
    ),
    FeatureDef(
      "author_order_agreement",
      "1 - |ra - rb| with r = (position - 1) / (teamSize - 1), r = 0 when teamSize = 1.",
      scored = true,
      hadoopRaw = false
    ),
    FeatureDef(
      "shared_coauthor_count",
      "Number of shared coauthor keys; a coauthor key is `surnameKey|firstInitial` of another " +
        "mention on the same work. Omitted when either work has one author. Not scored; the raw " +
        "count behind coauthor_overlap.",
      scored = false,
      hadoopRaw = false
    ),
    FeatureDef(
      "coauthor_overlap",
      "min(shared_coauthor_count, coauthorSaturation) / coauthorSaturation (saturation 2 in " +
        "er-features-v1). Omitted when either work has one author.",
      scored = true,
      hadoopRaw = false
    ),
    FeatureDef(
      "affiliation_compat",
      "1.0 when the asserted institution ID sets intersect, 0.0 when both are non-empty and " +
        "disjoint. Omitted when either is empty.",
      scored = true,
      hadoopRaw = false
    ),
    FeatureDef(
      "shared_external_id",
      "Over schemes (ORCID, OpenAlex author, Semantic Scholar author) asserted on both mentions: " +
        "1.0 if any value is shared, 0.0 if every common scheme differs. Omitted when no scheme " +
        "is asserted on both.",
      scored = true,
      hadoopRaw = false
    ),
    FeatureDef(
      "title_similarity",
      "Jaccard of the title token sets (markup removed, folded, stop words removed). Omitted " +
        "when either set is empty.",
      scored = true,
      hadoopRaw = false
    ),
    FeatureDef(
      "year_distance",
      "|yearA - yearB| as a number of years. Omitted when either year is missing. Not scored.",
      scored = false,
      hadoopRaw = true
    ),
    FeatureDef(
      "year_proximity",
      "1 - min(year_distance, yearWindow) / yearWindow (window 10 in er-features-v1).",
      scored = true,
      hadoopRaw = false
    ),
    FeatureDef(
      "venue_compat",
      "1.0 when the venue keys are equal, 0.0 when both exist and differ. DBLP venue key is the " +
        "DBLP record key without its last path segment (`conf/cvpr/X14` gives `conf/cvpr`); other " +
        "sources use their venue ID. Omitted when either is missing.",
      scored = true,
      hadoopRaw = false
    ),
    FeatureDef(
      "citation_evidence",
      "min(shared cited works, citationSaturation) / citationSaturation (3). Omitted when " +
        "citation data are not available for both works (true for every current input).",
      scored = true,
      hadoopRaw = false
    ),
    FeatureDef(
      "source_reliability",
      "min over the two sources of the trust value in feature-config-v1.json. Recorded for audit; " +
        "weight 0 in policy er-researcher-v1 (trust is not evidence of identity).",
      scored = true,
      hadoopRaw = false
    ),
    FeatureDef(
      "same_venue",
      "RAW. 1.0 when the venue keys are equal, 0.0 when both exist and differ; same venue key " +
        "definition as venue_compat. Omitted when either is missing.",
      scored = false,
      hadoopRaw = true
    ),
    FeatureDef(
      "same_orcid",
      "RAW. 1.0 when both mentions assert the same normalized ORCID, 0.0 when both assert and " +
        "they differ. Omitted when either asserts none. Normalization: core ExactIdentifiers.",
      scored = false,
      hadoopRaw = true
    ),
    FeatureDef(
      "relative_position_distance",
      "RAW. |ra - rb| with r = (position - 1) / (teamSize - 1), r = 0 when teamSize = 1.",
      scored = false,
      hadoopRaw = true
    ),
    FeatureDef(
      "shared_affiliation_count",
      "RAW. Size of the intersection of the two mentions' affiliationIds.",
      scored = false,
      hadoopRaw = true
    ),
    FeatureDef(
      "same_dataset",
      "RAW. 1.0 when both mentions come from the same datasetId, else 0.0.",
      scored = false,
      hadoopRaw = true
    )
  )

  val names: Set[String] = all.map(_.name).toSet
  val hadoopRawNames: Vector[String] = all.filter(_.hadoopRaw).map(_.name).sorted
}
