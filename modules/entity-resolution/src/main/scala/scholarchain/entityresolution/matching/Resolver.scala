package scholarchain.entityresolution.matching

import scholarchain.core.ids.StableIds
import scholarchain.core.model.{
  IdentifierScheme,
  LinkKind,
  MatchMethod,
  MatchOutcome,
  MatchPath,
  MatchPolicy,
  SourceType
}
import scholarchain.entityresolution.features.{FeatureConfig, Features, MentionView, NameStats}

/** Outcome of one exact rule: which rule fired and what it decided. */
final case class RuleResult(
    outcome: MatchOutcome,
    method: MatchMethod,
    path: MatchPath,
    rule: String,
    reasons: Vector[String]
)

/**
 * The evaluation of one mention pair under a policy: features, policy score, outcome, and the rule
 * that fired. `source` and `target` are in canonical order (`source.mentionId < target.mentionId`).
 *
 * `confidence` is the policy score for PROBABILISTIC decisions, 1.0 for a rule that accepts or
 * rejects, 0.0 for CONFLICT, and the model's confidence for an adjudicated decision.
 */
final case class PairEvaluation(
    source: MentionView,
    target: MentionView,
    features: Map[String, Double],
    score: Double,
    outcome: MatchOutcome,
    method: MatchMethod,
    path: MatchPath,
    rulesFired: Vector[String],
    reasonCodes: Vector[String],
    confidence: Double,
    modelVersion: Option[String] = None,
    promptVersion: Option[String] = None
) {
  def candidateId: String =
    StableIds.unsafe(
      StableIds.candidateId(LinkKind.MentionToResearcher, source.mentionId, target.mentionId)
    )

  def rule: String = rulesFired.headOption.getOrElse("")
}

/**
 * Run-level switches of the exact rules. The default is policy er-researcher-v1 exactly as shipped.
 *
 * @param excludeSuffixlessDblpLabelEqual
 *   when true, the rule that accepts equal DBLP person labels WITHOUT a homonym suffix (rule F-C,
 *   `DBLP_PERSON_LABEL_EQUAL`) is skipped for such pairs, which then fall through to the remaining
 *   rules and the policy score. Equal labels that carry a suffix are still accepted. Only for the
 *   policy-tagged comparison run `er-researcher-v1-noFC`; never the default.
 */
final case class RuleOptions(excludeSuffixlessDblpLabelEqual: Boolean = false)

object RuleOptions {
  val Default: RuleOptions = RuleOptions()
  val NoFC: RuleOptions = RuleOptions(excludeSuffixlessDblpLabelEqual = true)

  /** Policy label of the F-C comparison run. */
  val NoFCPolicyVersion = "er-researcher-v1-noFC"
}

/**
 * Exact-identifier rules and the deterministic source-label and bibliographic-alignment rules.
 * Evaluated in order; the first rule that applies decides.
 *
 *   1. OWNER_MULTIPLE_VALUES: a mention asserts two or more values of one person-identifier scheme:
 *      CONFLICT.
 *   2. CROSS_SCHEME: the pair shares an identifier of one scheme and disagrees on another:
 *      CONFLICT.
 *   3. ORCID: shared ORCID is ACCEPTED, unless the surnames are incompatible or the DBLP labels
 *      contradict it (CONFLICT); different ORCIDs are REJECTED, unless the DBLP person labels are
 *      equal (CONFLICT).
 *   4. OpenAlex author ID / Semantic Scholar author ID shared: ACCEPTED, or CONFLICT on
 *      incompatible surnames. Different OpenAlex or Semantic Scholar author IDs decide nothing,
 *      because those sources split one person across IDs.
 *   5. DBLP person label: equal labels (case-sensitive, homonym suffix included) in one DBLP
 *      dataset are ACCEPTED; equal base names with different homonym suffixes are REJECTED.
 *   6. Bibliographic alignment: two datasets, a work linked by an exact work identifier, equal team
 *      size and byline position, equal surname and a compatible given name: ACCEPTED.
 *
 * A pair with different ORCIDs is REJECTED, not CONFLICT: ORCID names one person, so two ORCIDs
 * name two people. A CONFLICT means authoritative evidence contradicts itself.
 */
object ExactRules {

  private def conflict(rule: String, reasons: String*): Option[RuleResult] =
    Some(
      RuleResult(
        MatchOutcome.Conflict,
        MatchMethod.ExactIdentifier,
        MatchPath.ExactId,
        rule,
        reasons.toVector
      )
    )

  private def exact(outcome: MatchOutcome, rule: String, reasons: String*): Option[RuleResult] =
    Some(
      RuleResult(outcome, MatchMethod.ExactIdentifier, MatchPath.ExactId, rule, reasons.toVector)
    )

  private val personSchemes =
    Vector(IdentifierScheme.Orcid, IdentifierScheme.OpenAlex, IdentifierScheme.SemanticScholar)

  private def shared(a: MentionView, b: MentionView): Vector[IdentifierScheme] =
    personSchemes.filter(s => a.ids(s).intersect(b.ids(s)).nonEmpty)

  private def differing(a: MentionView, b: MentionView): Vector[IdentifierScheme] =
    personSchemes.filter(s =>
      a.ids(s).nonEmpty && b.ids(s).nonEmpty && a.ids(s).intersect(b.ids(s)).isEmpty
    )

  private def surnameCompatible(a: MentionView, b: MentionView): Boolean =
    Features.surnameMatch(a, b) > 0.0

  private def labelRelation(a: MentionView, b: MentionView): Option[String] =
    for {
      la <- a.dblpLabel
      lb <- b.dblpLabel if a.datasetId == b.datasetId
    } yield
      if (la == lb) "EQUAL"
      else if (
        a.name.full == b.name.full && a.name.dblpSuffix.isDefined && b.name.dblpSuffix.isDefined
      ) "DIFFERENT_SUFFIX"
      else "OTHER"

  private val rules: Vector[(MentionView, MentionView) => Option[RuleResult]] = Vector(
    (a, b) =>
      if (Vector(a, b).exists(m => personSchemes.exists(s => m.ids(s).size >= 2)))
        conflict("EXACT_ID_OWNER_MULTIPLE_VALUES", "OWNER_MULTIPLE_VALUES", "ID_DISAGREEMENT")
      else None,
    (a, b) =>
      if (shared(a, b).nonEmpty && differing(a, b).nonEmpty)
        conflict(
          "EXACT_ID_CROSS_SCHEME_DISAGREEMENT",
          "CROSS_SCHEME_DISAGREEMENT",
          "ID_DISAGREEMENT"
        )
      else None,
    (a, b) => {
      val s = IdentifierScheme.Orcid
      val rel = labelRelation(a, b)
      if (a.ids(s).intersect(b.ids(s)).nonEmpty) {
        if (!surnameCompatible(a, b))
          conflict("EXACT_ID_NAME_INCOMPATIBLE", "ORCID_SHARED", "SURNAME_INCOMPATIBLE")
        else if (rel.contains("DIFFERENT_SUFFIX"))
          conflict("EXACT_ID_ORCID_LABEL_DISAGREES", "ORCID_SHARED", "DBLP_LABEL_DIFFERENT_SUFFIX")
        else exact(MatchOutcome.Accepted, "EXACT_ID_ORCID", "ORCID_SHARED")
      } else if (a.ids(s).nonEmpty && b.ids(s).nonEmpty) {
        if (rel.contains("EQUAL"))
          conflict("EXACT_ID_LABEL_EQUAL_ORCID_DIFFERENT", "ORCID_DIFFERENT", "DBLP_LABEL_EQUAL")
        else exact(MatchOutcome.Rejected, "EXACT_ID_ORCID_DIFFERENT", "ORCID_DIFFERENT")
      } else None
    },
    (a, b) =>
      Vector(
        IdentifierScheme.OpenAlex -> ("EXACT_ID_OPENALEX_AUTHOR", "OPENALEX_AUTHOR_SHARED"),
        IdentifierScheme.SemanticScholar -> ("EXACT_ID_S2_AUTHOR", "S2_AUTHOR_SHARED")
      ).collectFirst {
        case (s, (rule, reason)) if a.ids(s).intersect(b.ids(s)).nonEmpty =>
          if (surnameCompatible(a, b)) exact(MatchOutcome.Accepted, rule, reason)
          else conflict("EXACT_ID_NAME_INCOMPATIBLE", reason, "SURNAME_INCOMPATIBLE")
      }.flatten,
    (a, b) =>
      labelRelation(a, b) match {
        case Some("EQUAL") =>
          exact(MatchOutcome.Accepted, "DBLP_PERSON_LABEL_EQUAL", "DBLP_LABEL_EQUAL")
        case Some("DIFFERENT_SUFFIX") =>
          exact(
            MatchOutcome.Rejected,
            "DBLP_PERSON_LABEL_DIFFERENT_SUFFIX",
            "DBLP_LABEL_DIFFERENT_SUFFIX"
          )
        case _ => None
      },
    (a, b) =>
      if (
        a.datasetId != b.datasetId && a.workKeys.intersect(b.workKeys).nonEmpty &&
        a.teamSize == b.teamSize && a.position == b.position &&
        Features.surnameMatch(a, b) == 1.0 &&
        !Features.givenNameCompat(a, b).contains(0.0) && !Features
          .initialsCompat(a, b)
          .contains(0.0)
      )
        Some(
          RuleResult(
            MatchOutcome.Accepted,
            MatchMethod.ExactBibliographic,
            MatchPath.DeterministicBibliographic,
            "BIBLIO_ALIGNED_POSITION_NAME",
            Vector("WORK_LINKED_BY_EXACT_ID", "BYLINE_POSITION_ALIGNED", "NAME_COMPATIBLE")
          )
        )
      else None
  )

  def apply(
      a: MentionView,
      b: MentionView,
      opts: RuleOptions = RuleOptions.Default
  ): Option[RuleResult] =
    rules.iterator
      .flatMap(_(a, b))
      .filterNot(r =>
        opts.excludeSuffixlessDblpLabelEqual && r.rule == "DBLP_PERSON_LABEL_EQUAL" &&
          a.name.dblpSuffix.isEmpty && b.name.dblpSuffix.isEmpty
      )
      .nextOption()

  /** True when this mention source is DBLP; used by callers that report label-rule coverage. */
  def isDblp(m: MentionView): Boolean = m.source == SourceType.Dblp
}

/** Scores a pair and applies the policy. Pure: the same inputs always give the same result. */
object Resolver {

  def ordered(a: MentionView, b: MentionView): (MentionView, MentionView) =
    if (scholarchain.core.json.Utf8Order.compare(a.mentionId, b.mentionId) <= 0) (a, b) else (b, a)

  def evaluate(
      x: MentionView,
      y: MentionView,
      policy: MatchPolicy,
      stats: NameStats,
      cfg: FeatureConfig,
      opts: RuleOptions = RuleOptions.Default
  ): PairEvaluation = {
    val (a, b) = ordered(x, y)
    val feats = Features.compute(a, b, stats, cfg)
    val score = PolicyStore.score(policy, feats)
    ExactRules(a, b, opts) match {
      case Some(r) =>
        PairEvaluation(
          a,
          b,
          feats,
          score,
          r.outcome,
          r.method,
          r.path,
          Vector(r.rule),
          r.reasons,
          if (r.outcome == MatchOutcome.Conflict) 0.0 else 1.0
        )
      case None =>
        val outcome = PolicyStore.classify(policy, score)
        PairEvaluation(
          a,
          b,
          feats,
          score,
          outcome,
          MatchMethod.Probabilistic,
          MatchPath.Probabilistic,
          Vector(s"POLICY_SCORE_${outcome.wire}"),
          Vector(s"SCORE_${outcome.wire}") ++ topFeatures(policy, feats),
          score
        )
    }
  }

  /** The three largest positive weighted contributions, as reason codes. */
  private def topFeatures(policy: MatchPolicy, feats: Map[String, Double]): Vector[String] =
    policy.featureWeights.toVector
      .map((k, w) => (k, w * feats.getOrElse(k, 0.0)))
      .filter(_._2 > 0.0)
      .sortBy((k, c) => (-c, k))
      .take(3)
      .map((k, _) => "FEATURE_" + k.toUpperCase(java.util.Locale.ROOT))
}
