package scholarchain.core.model

import java.time.Instant

import scholarchain.core.ids.{IdKind, StableIds}
import scholarchain.core.json.{Codecs, Json, Utf8Order, WireEnum}
import scholarchain.core.json.Codecs.given
import scholarchain.core.validation.{ErrorCode, Validated, Validation, Validator}
import scholarchain.core.validation.Rules.*
import upickle.default.{ReadWriter, macroRW}
import upickle.implicits.allowUnknownKeys

import RecordSupport.*

// ---- Enums ----------------------------------------------------------------------------------------

/**
 * Evidence path that produced (or will produce) a linkage decision. Maps one to one onto
 * [[MatchMethod]]; `MatchMethod.HumanReview` has no path because humans only label gold data.
 */
enum MatchPath(val wire: String, val method: MatchMethod) extends WireEnum {
  case ExactId extends MatchPath("EXACT_ID", MatchMethod.ExactIdentifier)
  case DeterministicBibliographic
      extends MatchPath("DETERMINISTIC_BIBLIOGRAPHIC", MatchMethod.ExactBibliographic)
  case Probabilistic extends MatchPath("PROBABILISTIC", MatchMethod.Probabilistic)
  case LlmAdjudicated extends MatchPath("LLM_ADJUDICATED", MatchMethod.LlmAdjudication)
}

object MatchPath {
  given ReadWriter[MatchPath] = Codecs.wireEnum("MatchPath", values)
}

/** Which key a blocking job grouped records by. All keys are derived by normalization only. */
enum BlockingKeyKind(val wire: String, val description: String) extends WireEnum {
  case SurnameInitial
      extends BlockingKeyKind("SURNAME_INITIAL", "Normalized surname and first initial")
  case SurnameInitials
      extends BlockingKeyKind("SURNAME_INITIALS", "Normalized surname and all initials")
  case FullNameNormalized
      extends BlockingKeyKind("FULL_NAME_NORMALIZED", "Fully normalized name string")
  case SurnameCoauthor
      extends BlockingKeyKind("SURNAME_COAUTHOR", "Normalized surname and a coauthor's surname")
  case SurnameVenueYear
      extends BlockingKeyKind("SURNAME_VENUE_YEAR", "Normalized surname, venue and year")
  case SurnameAffiliation
      extends BlockingKeyKind("SURNAME_AFFILIATION", "Normalized surname and affiliation")
  case TitleSignature extends BlockingKeyKind("TITLE_SIGNATURE", "Normalized title token signature")
  case TitleYear extends BlockingKeyKind("TITLE_YEAR", "Normalized title signature and year")
}

object BlockingKeyKind {
  given ReadWriter[BlockingKeyKind] = Codecs.wireEnum("BlockingKeyKind", values)
}

/** What a blocking job does with a block larger than the policy's maximum block size. */
enum OversizePolicy(val wire: String, val description: String) extends WireEnum {
  case RecordOnly
      extends OversizePolicy(
        "RECORD_ONLY",
        "Emit no candidates from the block; write an OversizeBlock record"
      )
  case FallbackKeys
      extends OversizePolicy(
        "FALLBACK_KEYS",
        "Re-block the members with the policy's fallback key kinds; write an OversizeBlock record"
      )
}

object OversizePolicy {
  given ReadWriter[OversizePolicy] = Codecs.wireEnum("OversizePolicy", values)
}

/** Policy outcome recorded for an oversize block. Never silent: every oversize block is written. */
enum BlockDisposition(val wire: String, val description: String) extends WireEnum {
  case OversizeBlock
      extends BlockDisposition("OVERSIZE_BLOCK", "No candidates were emitted from this block")
  case OversizeReblocked
      extends BlockDisposition(
        "OVERSIZE_REBLOCKED",
        "Members were re-emitted under fallback keys; this block emitted no candidates"
      )
}

object BlockDisposition {
  given ReadWriter[BlockDisposition] = Codecs.wireEnum("BlockDisposition", values)
}

/** Review split. Tuning items may inform thresholds; evaluation items never may. */
enum SplitTag(val wire: String) extends WireEnum {
  case Tuning extends SplitTag("TUNING")
  case Evaluation extends SplitTag("EVALUATION")
}

object SplitTag {
  given ReadWriter[SplitTag] = Codecs.wireEnum("SplitTag", values)
}

/** A human gold verdict. */
enum GoldVerdict(val wire: String) extends WireEnum {
  case Same extends GoldVerdict("SAME")
  case Different extends GoldVerdict("DIFFERENT")
  case CannotDetermine extends GoldVerdict("CANNOT_DETERMINE")
}

object GoldVerdict {
  given ReadWriter[GoldVerdict] = Codecs.wireEnum("GoldVerdict", values)
}

/** Role of the human who labelled. There is deliberately no agent, model or system role. */
enum LabellerRole(val wire: String) extends WireEnum {
  case Annotator extends LabellerRole("HUMAN_ANNOTATOR")
  case Adjudicator extends LabellerRole("HUMAN_ADJUDICATOR")
  case DomainExpert extends LabellerRole("DOMAIN_EXPERT")
}

object LabellerRole {
  given ReadWriter[LabellerRole] = Codecs.wireEnum("LabellerRole", values)
}

/** Verdict the LLM may return for one candidate. */
enum AdjudicationVerdict(val wire: String) extends WireEnum {
  case Accept extends AdjudicationVerdict("ACCEPT")
  case Reject extends AdjudicationVerdict("REJECT")
  case Abstain extends AdjudicationVerdict("ABSTAIN")
}

object AdjudicationVerdict {
  given ReadWriter[AdjudicationVerdict] = Codecs.wireEnum("AdjudicationVerdict", values)
}

private[model] object ErSupport {
  val FeatureName = "[a-z][a-z0-9_]{0,63}".r
  val ReasonCode = "[A-Z][A-Z0-9_]*".r
  val UtcInstant =
    "[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(\\.[0-9]{1,9})?Z".r

  /**
   * Names that would smuggle a decision, a score, a threshold or a human label into matching
   * inputs. Matching inputs (candidate features, adjudication features) may not use them.
   */
  val ForbiddenFeatureNames: Set[String] = Set(
    "score",
    "confidence",
    "probability",
    "decision",
    "verdict",
    "match",
    "weight",
    "threshold",
    "outcome"
  )

  def forbiddenFeature(name: String): Boolean =
    ForbiddenFeatureNames.contains(name) || name.startsWith("gold") || name.startsWith("label") ||
      name.startsWith("split")

  def isInstant(s: String): Boolean =
    s != null && UtcInstant.matches(s) && scala.util.Try(Instant.parse(s)).isSuccess

  def featureMap(values: Map[String, Double], path: String): Errors =
    finiteMap(values, path) ++ Option(values).toVector.flatten.flatMap { (k, _) =>
      check(
        k != null && FeatureName.matches(k),
        s"$path.$k",
        ErrorCode.MalformedId,
        s"feature name must match ${FeatureName.regex}"
      ) ++ check(
        k == null || !forbiddenFeature(k),
        s"$path.$k",
        ErrorCode.Invariant,
        "feature name is reserved (score, decision, threshold, weight, label, gold, split)"
      )
    }

  def sortedDistinctStrings(values: Vector[String], path: String): Errors =
    if (values == null) ok
    else
      check(
        values == values.distinct.sorted(using Utf8Order.ordering),
        path,
        ErrorCode.Invariant,
        "must be distinct and sorted by unsigned UTF-8 order"
      )

  def dbl(d: Double): String = f"${java.lang.Double.doubleToLongBits(d)}%016x"

  def sha(tag: String, fields: Seq[String]): String =
    "sha256:" + StableIds.hashFields(tag, fields*)

  /** Kinds accepted for the candidate target of each link kind. */
  def targetKinds(k: LinkKind): Seq[IdKind] = k match {
    case LinkKind.MentionToResearcher => Seq(IdKind.Researcher, IdKind.Mention)
    case other => Seq(MatchDecision.kinds(other)._2)
  }
}

import ErSupport.*

// ---- MatchCandidate (J05, J06) ----------------------------------------------------------------------

/**
 * One blocking key that put a pair into a shared block.
 *
 * @param value
 *   the normalized key value (the shuffle key)
 * @param primary
 *   true for a primary key kind, false for a fallback key kind of the policy
 * @param blockSize
 *   members of the block at emission time; at least 2 (a block of one yields no pair)
 */
@allowUnknownKeys(false)
final case class BlockingKey(
    kind: BlockingKeyKind,
    value: String,
    primary: Boolean,
    blockSize: Long
)

object BlockingKey {
  given Validator[BlockingKey] = Validator.instance { k =>
    present(k.kind, "kind") ++ nonBlank(k.value, "value") ++
      check(
        k.blockSize >= 2L,
        "blockSize",
        ErrorCode.NumericRange,
        s"must be >= 2, got ${k.blockSize}"
      )
  }
  given ReadWriter[BlockingKey] = Codecs.validated(macroRW[BlockingKey])

  val ordering: Ordering[BlockingKey] =
    Ordering.by[BlockingKey, (String, String)](k => (k.kind.wire, k.value))(using
      Ordering.Tuple2(using Utf8Order.ordering, Utf8Order.ordering)
    )
}

/**
 * A pair of records that blocking brought together, with the keys that did so. A candidate is not a
 * decision: it carries no score, threshold, outcome or label. Entity resolution scores and decides.
 *
 * Endpoint kinds by `linkKind` (see [[MatchDecision.kinds]]): MENTION_TO_RESEARCHER has a mention
 * source and a researcher OR mention target; every other kind has same-kind endpoints. When both
 * endpoints are of one kind the pair is unordered and must be in canonical order (`sourceRecordId`
 * < `targetId`, unsigned UTF-8), so a pair has exactly one candidate ID.
 *
 * @param candidateId
 *   `StableIds.candidateId(linkKind, sourceRecordId, targetId)`; independent of run and policy
 * @param blockingKeys
 *   at least one, sorted by (kind, value), distinct
 * @param rawFeatures
 *   optional policy-free, deterministic inputs that a Hadoop job may compute (for example
 *   `year_distance`, `shared_coauthor_count`). Never weights, scores, decisions or labels. Names
 *   match `[a-z][a-z0-9_]*` and avoid the reserved names in [[ErSupport.ForbiddenFeatureNames]].
 */
@allowUnknownKeys(false)
final case class MatchCandidate(
    schemaVersion: Int,
    candidateId: String,
    linkKind: LinkKind,
    sourceRecordId: String,
    targetId: String,
    blockingKeys: Vector[BlockingKey],
    rawFeatures: Map[String, Double],
    provenance: Provenance
)

object MatchCandidate {
  val family: SchemaFamily = SchemaFamily.MatchCandidateV

  /** Validates the endpoint pair of a link kind; shared with [[AdjudicationRequest]]. */
  private[model] def endpointErrors(
      linkKind: LinkKind,
      source: String,
      target: String
  ): Errors =
    if (linkKind == null) ok
    else {
      val sk = MatchDecision.kinds(linkKind)._1
      val tks = targetKinds(linkKind)
      id(source, sk, "sourceRecordId") ++ anyId(target, tks, "targetId") ++
        check(source != target, "targetId", ErrorCode.Invariant, "a record cannot pair itself") ++
        (if (source != null && target != null && sk.isValid(source) && sk.isValid(target))
           check(
             Utf8Order.compare(source, target) < 0,
             "targetId",
             ErrorCode.PairOrder,
             "same-kind endpoints must be in canonical order (sourceRecordId < targetId)"
           )
         else ok)
    }

  given Validator[MatchCandidate] = Validator.instance { c =>
    val base = schemaVersion(c.schemaVersion, family) ++
      present(c.linkKind, "linkKind") ++
      endpointErrors(c.linkKind, c.sourceRecordId, c.targetId) ++
      nonEmpty(c.blockingKeys, "blockingKeys") ++
      eachNested(c.blockingKeys, "blockingKeys") ++
      distinct(c.blockingKeys, "blockingKeys") ++
      check(
        c.blockingKeys == null || c.blockingKeys.map(k => (k.kind, k.value)).distinct.size ==
          c.blockingKeys.size,
        "blockingKeys",
        ErrorCode.Invariant,
        "kind and value must be unique"
      ) ++
      check(
        c.blockingKeys == null || c.blockingKeys.exists(_ == null) ||
          c.blockingKeys.sorted(using BlockingKey.ordering) == c.blockingKeys,
        "blockingKeys",
        ErrorCode.Invariant,
        "must be sorted by (kind, value) in unsigned UTF-8 order"
      ) ++
      featureMap(c.rawFeatures, "rawFeatures") ++
      nested(c.provenance, "provenance") ++
      id(c.candidateId, IdKind.Candidate, "candidateId")
    if (base.nonEmpty) base
    else
      derived(
        c.candidateId,
        StableIds.candidateId(c.linkKind, c.sourceRecordId, c.targetId),
        "candidateId"
      )
  }
  given ReadWriter[MatchCandidate] = Codecs.validated(macroRW[MatchCandidate])

  /** Builds a candidate: sorts the keys, derives the ID, validates. */
  def create(
      linkKind: LinkKind,
      sourceRecordId: String,
      targetId: String,
      blockingKeys: Vector[BlockingKey],
      rawFeatures: Map[String, Double],
      provenance: Provenance
  ): Validated[MatchCandidate] =
    withId(StableIds.candidateId(linkKind, sourceRecordId, targetId), "candidateId") { cid =>
      MatchCandidate(
        family.current,
        cid,
        linkKind,
        sourceRecordId,
        targetId,
        Option(blockingKeys)
          .filter(_.forall(_ != null))
          .fold(blockingKeys)(
            _.sorted(using BlockingKey.ordering)
          ),
        rawFeatures,
        provenance
      )
    }
}

/**
 * An oversize block, written explicitly instead of being dropped (spec, J05: maximum block size,
 * fallback keys, counters and a policy for oversize groups).
 *
 * @param blockId
 *   `StableIds.blockId(linkKind, keyKind.wire, keyValue)`
 * @param blockSize
 *   members counted, which exceeds `maxBlockSize`
 * @param maxBlockSize
 *   the policy limit in force
 * @param policy
 *   the policy's oversize policy
 * @param fallbackKinds
 *   fallback key kinds applied, sorted by wire name, distinct; empty for RECORD_ONLY and required
 *   non-empty for OVERSIZE_REBLOCKED
 * @param sampleMemberIds
 *   at most [[OversizeBlock.MaxSample]] member record IDs, sorted, distinct, for audit
 * @param policyVersion
 *   version of the [[MatchPolicy]] that set `maxBlockSize`
 */
@allowUnknownKeys(false)
final case class OversizeBlock(
    schemaVersion: Int,
    blockId: String,
    linkKind: LinkKind,
    keyKind: BlockingKeyKind,
    keyValue: String,
    primary: Boolean,
    blockSize: Long,
    maxBlockSize: Long,
    policy: OversizePolicy,
    disposition: BlockDisposition,
    fallbackKinds: Vector[BlockingKeyKind],
    sampleMemberIds: Vector[String],
    policyVersion: String,
    provenance: Provenance
)

object OversizeBlock {
  val family: SchemaFamily = SchemaFamily.OversizeBlockV
  val MaxSample = 10

  given Validator[OversizeBlock] = Validator.instance { b =>
    val base = schemaVersion(b.schemaVersion, family) ++
      present(b.linkKind, "linkKind") ++
      present(b.keyKind, "keyKind") ++
      nonBlank(b.keyValue, "keyValue") ++
      check(
        b.maxBlockSize >= 2L,
        "maxBlockSize",
        ErrorCode.NumericRange,
        s"must be >= 2, got ${b.maxBlockSize}"
      ) ++
      check(
        b.blockSize > b.maxBlockSize,
        "blockSize",
        ErrorCode.Invariant,
        "must exceed maxBlockSize"
      ) ++
      present(b.policy, "policy") ++
      present(b.disposition, "disposition") ++
      present(b.fallbackKinds, "fallbackKinds") ++
      (if (b.fallbackKinds == null || b.disposition == null || b.policy == null) ok
       else {
         check(
           b.fallbackKinds == b.fallbackKinds.distinct.sortBy(_.wire)(using Utf8Order.ordering),
           "fallbackKinds",
           ErrorCode.Invariant,
           "must be distinct and sorted by wire name"
         ) ++ check(
           (b.disposition == BlockDisposition.OversizeReblocked) == b.fallbackKinds.nonEmpty,
           "fallbackKinds",
           ErrorCode.Invariant,
           "must be non-empty exactly when disposition is OVERSIZE_REBLOCKED"
         ) ++ check(
           b.policy == OversizePolicy.FallbackKeys ||
             b.disposition == BlockDisposition.OversizeBlock,
           "disposition",
           ErrorCode.Invariant,
           "OVERSIZE_REBLOCKED needs policy FALLBACK_KEYS"
         )
       }) ++
      nonBlankAll(b.sampleMemberIds, "sampleMemberIds") ++
      sortedDistinctStrings(b.sampleMemberIds, "sampleMemberIds") ++
      check(
        b.sampleMemberIds == null || b.sampleMemberIds.size <= MaxSample,
        "sampleMemberIds",
        ErrorCode.Invariant,
        s"at most $MaxSample ids"
      ) ++
      versionLabel(b.policyVersion, "policyVersion") ++
      nested(b.provenance, "provenance") ++
      id(b.blockId, IdKind.Block, "blockId")
    if (base.nonEmpty) base
    else derived(b.blockId, StableIds.blockId(b.linkKind, b.keyKind.wire, b.keyValue), "blockId")
  }
  given ReadWriter[OversizeBlock] = Codecs.validated(macroRW[OversizeBlock])

  def create(
      linkKind: LinkKind,
      keyKind: BlockingKeyKind,
      keyValue: String,
      primary: Boolean,
      blockSize: Long,
      maxBlockSize: Long,
      policy: OversizePolicy,
      disposition: BlockDisposition,
      fallbackKinds: Vector[BlockingKeyKind],
      sampleMemberIds: Vector[String],
      policyVersion: String,
      provenance: Provenance
  ): Validated[OversizeBlock] =
    withId(
      StableIds.blockId(linkKind, Option(keyKind).map(_.wire).orNull, keyValue),
      "blockId"
    ) { bid =>
      OversizeBlock(
        family.current,
        bid,
        linkKind,
        keyKind,
        keyValue,
        primary,
        blockSize,
        maxBlockSize,
        policy,
        disposition,
        fallbackKinds,
        sampleMemberIds,
        policyVersion,
        provenance
      )
    }
}

// ---- MatchPolicy -------------------------------------------------------------------------------------

/**
 * Band of scores that may be sent to the LLM. It lies strictly inside the unresolved region.
 *
 * @param lowerBound
 *   the unresolved lower bound: smallest adjudicated score
 * @param upperBound
 *   largest score (exclusive) that is adjudicated
 * @param maxItemsPerRun
 *   hard cap on adjudicated candidates in one run (bounded cost)
 */
@allowUnknownKeys(false)
final case class AdjudicationBand(
    enabled: Boolean,
    lowerBound: Double,
    upperBound: Double,
    maxItemsPerRun: Long
)

object AdjudicationBand {
  given Validator[AdjudicationBand] = Validator.instance { b =>
    confidence(b.lowerBound, "lowerBound") ++ confidence(b.upperBound, "upperBound") ++
      check(
        b.lowerBound < b.upperBound,
        "lowerBound",
        ErrorCode.Invariant,
        "must be below upperBound"
      ) ++
      check(
        b.maxItemsPerRun >= 0L,
        "maxItemsPerRun",
        ErrorCode.NumericRange,
        s"must be >= 0, got ${b.maxItemsPerRun}"
      )
  }
  given ReadWriter[AdjudicationBand] = Codecs.validated(macroRW[AdjudicationBand])
}

/**
 * Versioned match policy: thresholds are data. Scores are the weighted sum of features in [0, 1]
 * (weights sum to 1, so the score lies in [0, 1]).
 *
 * Regions (see [[MatchPolicy.classify]]): score >= `acceptThreshold` is ACCEPTED; score <=
 * `rejectThreshold` is REJECTED; the open interval between is UNRESOLVED. The adjudication band
 * lies inside that interval: rejectThreshold < lowerBound < upperBound <= acceptThreshold.
 *
 * A policy does not hide in provenance: `provenance.sources` names the dataset snapshot(s) the
 * policy applies to, with `recordId` = `policyVersion`.
 *
 * @param tunedOnSplit
 *   the split the thresholds were tuned on; never EVALUATION (leakage guard); None if untuned
 * @param primaryKeyKinds
 *   blocking key kinds used first; sorted by wire name, distinct, non-empty
 * @param fallbackKeyKinds
 *   used for oversize blocks under FALLBACK_KEYS; disjoint from primary kinds
 */
@allowUnknownKeys(false)
final case class MatchPolicy(
    schemaVersion: Int,
    policyVersion: String,
    linkKind: LinkKind,
    featureWeights: Map[String, Double],
    acceptThreshold: Double,
    rejectThreshold: Double,
    adjudication: AdjudicationBand,
    maxBlockSize: Long,
    oversizePolicy: OversizePolicy,
    primaryKeyKinds: Vector[BlockingKeyKind],
    fallbackKeyKinds: Vector[BlockingKeyKind],
    tunedOnSplit: Option[SplitTag],
    provenance: Provenance
)

object MatchPolicy {
  val family: SchemaFamily = SchemaFamily.MatchPolicyV
  val WeightTolerance = 1e-9

  private def kindsSorted(v: Vector[BlockingKeyKind], path: String): Errors =
    present(v, path) ++ (if (v == null) ok
                         else
                           check(
                             v == v.distinct.sortBy(_.wire)(using Utf8Order.ordering),
                             path,
                             ErrorCode.Invariant,
                             "must be distinct and sorted by wire name"
                           ))

  given Validator[MatchPolicy] = Validator.instance { p =>
    versionLabel(p.policyVersion, "policyVersion") ++
      schemaVersion(p.schemaVersion, family) ++
      present(p.linkKind, "linkKind") ++
      nonEmpty(Option(p.featureWeights).map(_.toVector).orNull, "featureWeights") ++
      featureMap(p.featureWeights, "featureWeights") ++
      Option(p.featureWeights).toVector.flatten.flatMap((k, w) =>
        check(w >= 0.0, s"featureWeights.$k", ErrorCode.NumericRange, s"must be >= 0, got $w")
      ) ++
      check(
        p.featureWeights == null || p.featureWeights.isEmpty ||
          math.abs(p.featureWeights.values.sum - 1.0) <= WeightTolerance,
        "featureWeights",
        ErrorCode.Invariant,
        "weights must sum to 1"
      ) ++
      confidence(p.acceptThreshold, "acceptThreshold") ++
      confidence(p.rejectThreshold, "rejectThreshold") ++
      check(
        p.rejectThreshold < p.acceptThreshold,
        "rejectThreshold",
        ErrorCode.Invariant,
        "must be below acceptThreshold"
      ) ++
      nested(p.adjudication, "adjudication") ++
      (if (p.adjudication == null) ok
       else
         check(
           p.rejectThreshold < p.adjudication.lowerBound &&
             p.adjudication.upperBound <= p.acceptThreshold,
           "adjudication",
           ErrorCode.Invariant,
           "must satisfy rejectThreshold < lowerBound < upperBound <= acceptThreshold"
         )) ++
      check(
        p.maxBlockSize >= 2L,
        "maxBlockSize",
        ErrorCode.NumericRange,
        s"must be >= 2, got ${p.maxBlockSize}"
      ) ++
      present(p.oversizePolicy, "oversizePolicy") ++
      kindsSorted(p.primaryKeyKinds, "primaryKeyKinds") ++
      kindsSorted(p.fallbackKeyKinds, "fallbackKeyKinds") ++
      nonEmpty(p.primaryKeyKinds, "primaryKeyKinds") ++
      check(
        p.primaryKeyKinds == null || p.fallbackKeyKinds == null ||
          p.primaryKeyKinds.intersect(p.fallbackKeyKinds).isEmpty,
        "fallbackKeyKinds",
        ErrorCode.Invariant,
        "must be disjoint from primaryKeyKinds"
      ) ++
      check(
        p.oversizePolicy != OversizePolicy.FallbackKeys || p.fallbackKeyKinds == null ||
          p.fallbackKeyKinds.nonEmpty,
        "fallbackKeyKinds",
        ErrorCode.Missing,
        "FALLBACK_KEYS needs at least one fallback key kind"
      ) ++
      present(p.tunedOnSplit, "tunedOnSplit") ++
      check(
        Option(p.tunedOnSplit).flatten != Some(SplitTag.Evaluation),
        "tunedOnSplit",
        ErrorCode.Invariant,
        "thresholds must not be tuned on the EVALUATION split"
      ) ++
      nested(p.provenance, "provenance")
  }
  given ReadWriter[MatchPolicy] = Codecs.validated(macroRW[MatchPolicy])

  /** Region of a score under the policy. Core only fixes the boundary semantics. */
  def classify(p: MatchPolicy, score: Double): MatchOutcome =
    if (score >= p.acceptThreshold) MatchOutcome.Accepted
    else if (score <= p.rejectThreshold) MatchOutcome.Rejected
    else MatchOutcome.Unresolved

  /** True when `score` is unresolved and inside the enabled adjudication band. */
  def inAdjudicationBand(p: MatchPolicy, score: Double): Boolean =
    p.adjudication.enabled && classify(p, score) == MatchOutcome.Unresolved &&
      score >= p.adjudication.lowerBound && score < p.adjudication.upperBound

  /** Canonical compact JSON of the policy (sorted keys, no whitespace). */
  def canonicalJson(p: MatchPolicy): Validated[String] = Json.encode(p)

  /** `sha256:` + hex SHA-256 of the canonical JSON; identifies the exact thresholds in force. */
  def digest(p: MatchPolicy): Validated[String] = canonicalJson(p).map(StableIds.textHash)
}

// ---- Review queue and gold labels --------------------------------------------------------------------

/**
 * One example in the human review queue. It carries NO label, NO score and NO decision, so a
 * reviewer is not anchored and the queue cannot leak a prediction. Labels live only in
 * [[GoldLabel]], keyed by `itemId`.
 *
 * @param itemId
 *   `StableIds.reviewItemId(candidateId)`
 * @param sourceRef
 *   the source record behind `sourceRecordId`; also in `provenance.sources`
 * @param targetRef
 *   the source record behind `targetId`; also in `provenance.sources`
 * @param matchPath
 *   the path that surfaced the pair, for per-path metrics
 * @param split
 *   TUNING or EVALUATION
 */
@allowUnknownKeys(false)
final case class ReviewItem(
    schemaVersion: Int,
    itemId: String,
    candidateId: String,
    linkKind: LinkKind,
    sourceRecordId: String,
    targetId: String,
    sourceRef: SourceRef,
    targetRef: SourceRef,
    matchPath: MatchPath,
    split: SplitTag,
    policyVersion: String,
    provenance: Provenance
)

object ReviewItem {
  val family: SchemaFamily = SchemaFamily.ReviewItemV

  given Validator[ReviewItem] = Validator.instance { r =>
    val base = schemaVersion(r.schemaVersion, family) ++
      id(r.candidateId, IdKind.Candidate, "candidateId") ++
      present(r.linkKind, "linkKind") ++
      MatchCandidate.endpointErrors(r.linkKind, r.sourceRecordId, r.targetId) ++
      nested(r.sourceRef, "sourceRef") ++
      nested(r.targetRef, "targetRef") ++
      present(r.matchPath, "matchPath") ++
      present(r.split, "split") ++
      versionLabel(r.policyVersion, "policyVersion") ++
      nested(r.provenance, "provenance") ++
      (if (r.provenance == null || r.provenance.sources == null || r.sourceRef == null) ok
       else
         check(
           r.provenance.sources.contains(r.sourceRef),
           "sourceRef",
           ErrorCode.Invariant,
           "must appear among provenance.sources"
         )) ++
      (if (r.provenance == null || r.provenance.sources == null || r.targetRef == null) ok
       else
         check(
           r.provenance.sources.contains(r.targetRef),
           "targetRef",
           ErrorCode.Invariant,
           "must appear among provenance.sources"
         )) ++
      id(r.itemId, IdKind.ReviewItem, "itemId")
    if (base.nonEmpty) base
    else
      derived(r.itemId, StableIds.reviewItemId(r.candidateId), "itemId") ++
        derived(
          r.candidateId,
          StableIds.candidateId(r.linkKind, r.sourceRecordId, r.targetId),
          "candidateId"
        )
  }
  given ReadWriter[ReviewItem] = Codecs.validated(macroRW[ReviewItem])

  def create(
      candidate: MatchCandidate,
      sourceRef: SourceRef,
      targetRef: SourceRef,
      matchPath: MatchPath,
      split: SplitTag,
      policyVersion: String,
      provenance: Provenance
  ): Validated[ReviewItem] =
    withId(StableIds.reviewItemId(candidate.candidateId), "itemId") { iid =>
      ReviewItem(
        family.current,
        iid,
        candidate.candidateId,
        candidate.linkKind,
        candidate.sourceRecordId,
        candidate.targetId,
        sourceRef,
        targetRef,
        matchPath,
        split,
        policyVersion,
        provenance
      )
    }
}

/**
 * A human gold label. Structurally separate from every matching input: no matching record
 * references this type, and it references a review item only by `itemId`. Only humans create it:
 * `labellerRole` has no non-human case and `provenance.transformationId` must start with `human.`.
 *
 * @param labelledAt
 *   ISO-8601 UTC instant
 * @param notes
 *   free text from the labeller; may be empty
 */
@allowUnknownKeys(false)
final case class GoldLabel(
    schemaVersion: Int,
    itemId: String,
    label: GoldVerdict,
    labellerRole: LabellerRole,
    labelledAt: String,
    notes: String,
    provenance: Provenance
)

object GoldLabel {
  val family: SchemaFamily = SchemaFamily.GoldLabelV
  val HumanTransformationPrefix = "human."

  given Validator[GoldLabel] = Validator.instance { g =>
    schemaVersion(g.schemaVersion, family) ++
      id(g.itemId, IdKind.ReviewItem, "itemId") ++
      present(g.label, "label") ++
      present(g.labellerRole, "labellerRole") ++
      check(
        isInstant(g.labelledAt),
        "labelledAt",
        ErrorCode.Invariant,
        "must be an ISO-8601 UTC instant"
      ) ++
      present(g.notes, "notes") ++
      nested(g.provenance, "provenance") ++
      check(
        g.provenance == null || g.provenance.transformationId == null ||
          g.provenance.transformationId.startsWith(HumanTransformationPrefix),
        "provenance.transformationId",
        ErrorCode.Invariant,
        s"must start with '$HumanTransformationPrefix' (labels are human-made)"
      )
  }
  given ReadWriter[GoldLabel] = Codecs.validated(macroRW[GoldLabel])
}

// ---- LLM adjudication ---------------------------------------------------------------------------------

/**
 * One candidate shown to the LLM.
 *
 * @param features
 *   policy features (same naming rules as [[MatchCandidate.rawFeatures]])
 * @param facts
 *   short display values rendered from source records (for example a name string or title), keyed
 *   by `[a-z][a-z0-9_]*`, each at most [[AdjudicationCandidate.MaxFactChars]] characters. The model
 *   may not return these as identifiers; its output is checked against `candidateId`s only.
 */
@allowUnknownKeys(false)
final case class AdjudicationCandidate(
    candidateId: String,
    targetId: String,
    features: Map[String, Double],
    facts: Map[String, String]
)

object AdjudicationCandidate {
  val MaxFactChars = 256

  given Validator[AdjudicationCandidate] = Validator.instance { c =>
    id(c.candidateId, IdKind.Candidate, "candidateId") ++ nonBlank(c.targetId, "targetId") ++
      featureMap(c.features, "features") ++
      present(c.facts, "facts") ++ Option(c.facts).toVector.flatten.flatMap { (k, v) =>
        check(
          k != null && FeatureName.matches(k),
          s"facts.$k",
          ErrorCode.MalformedId,
          s"fact name must match ${FeatureName.regex}"
        ) ++ nonBlank(v, s"facts.$k") ++ check(
          v == null || v.length <= MaxFactChars,
          s"facts.$k",
          ErrorCode.Invariant,
          s"at most $MaxFactChars characters"
        )
      }
  }
  given ReadWriter[AdjudicationCandidate] = Codecs.validated(macroRW[AdjudicationCandidate])
}

/**
 * Request for LLM adjudication of unresolved candidates of one source record. Only unresolved
 * candidates inside the policy's adjudication band are sent.
 *
 * Cache key: `sha256:` + H("scholarchain/adjudication-cache/v1", inputHash, promptVersion,
 * modelVersion, policyVersion). Input hash: `sha256:` + H("scholarchain/adjudication-input/v1",
 * linkKind.wire, sourceRecordId, count, then per candidate sorted by candidateId: candidateId,
 * targetId, count, (name, IEEE-754 bits as 16 hex digits) per feature sorted by name, count, (name,
 * value) per fact sorted by name). Fields outside the input (versions, provenance) are not in the
 * input hash, and versions enter the cache key.
 *
 * @param candidates
 *   at least one, distinct, sorted by candidateId
 */
@allowUnknownKeys(false)
final case class AdjudicationRequest(
    schemaVersion: Int,
    linkKind: LinkKind,
    sourceRecordId: String,
    candidates: Vector[AdjudicationCandidate],
    promptVersion: String,
    modelVersion: String,
    policyVersion: String,
    inputHash: String,
    cacheKey: String,
    provenance: Provenance
) {
  def candidateIds: Vector[String] = candidates.map(_.candidateId)
}

object AdjudicationRequest {
  val family: SchemaFamily = SchemaFamily.AdjudicationRequestV

  def computeInputHash(
      linkKind: LinkKind,
      sourceRecordId: String,
      candidates: Vector[AdjudicationCandidate]
  ): String = {
    val sorted = candidates.sortBy(_.candidateId)(using Utf8Order.ordering)
    val perCand = sorted.flatMap { c =>
      val fs = c.features.toVector.sortBy(_._1)(using Utf8Order.ordering)
      val ts = c.facts.toVector.sortBy(_._1)(using Utf8Order.ordering)
      Vector(c.candidateId, c.targetId, fs.size.toString) ++
        fs.flatMap((k, v) => Vector(k, dbl(v))) ++ Vector(ts.size.toString) ++
        ts.flatMap((k, v) => Vector(k, v))
    }
    sha(
      StableIds.Tags.AdjudicationInput,
      Vector(linkKind.wire, sourceRecordId, sorted.size.toString) ++ perCand
    )
  }

  def computeCacheKey(
      inputHash: String,
      promptVersion: String,
      modelVersion: String,
      policyVersion: String
  ): String = sha(
    StableIds.Tags.AdjudicationCache,
    Vector(inputHash, promptVersion, modelVersion, policyVersion)
  )

  given Validator[AdjudicationRequest] = Validator.instance { r =>
    val base = schemaVersion(r.schemaVersion, family) ++
      present(r.linkKind, "linkKind") ++
      (if (r.linkKind == null) ok
       else id(r.sourceRecordId, MatchDecision.kinds(r.linkKind)._1, "sourceRecordId")) ++
      nonEmpty(r.candidates, "candidates") ++
      eachNested(r.candidates, "candidates") ++
      (if (r.candidates == null || r.candidates.exists(_ == null)) ok
       else
         check(
           r.candidates.map(_.candidateId).distinct.size == r.candidates.size,
           "candidates",
           ErrorCode.Invariant,
           "candidate IDs must be distinct"
         ) ++ check(
           r.candidates.map(_.candidateId) ==
             r.candidates.map(_.candidateId).sorted(using Utf8Order.ordering),
           "candidates",
           ErrorCode.Invariant,
           "must be sorted by candidateId"
         ) ++ (if (r.linkKind == null) ok
               else
                 r.candidates.zipWithIndex.flatMap((c, i) =>
                   if (c.targetId == null) ok
                   else
                     anyId(c.targetId, targetKinds(r.linkKind), s"candidates[$i].targetId")
                 ))) ++
      versionLabel(r.promptVersion, "promptVersion") ++
      versionLabel(r.modelVersion, "modelVersion") ++
      versionLabel(r.policyVersion, "policyVersion") ++
      id(r.inputHash, IdKind.ContentHash, "inputHash") ++
      id(r.cacheKey, IdKind.ContentHash, "cacheKey") ++
      nested(r.provenance, "provenance")
    if (base.nonEmpty) base
    else {
      val h = computeInputHash(r.linkKind, r.sourceRecordId, r.candidates)
      derived(r.inputHash, Right(h), "inputHash") ++
        derived(
          r.cacheKey,
          Right(computeCacheKey(r.inputHash, r.promptVersion, r.modelVersion, r.policyVersion)),
          "cacheKey"
        )
    }
  }
  given ReadWriter[AdjudicationRequest] = Codecs.validated(macroRW[AdjudicationRequest])

  /** Sorts candidates, derives both hashes, validates. */
  def create(
      linkKind: LinkKind,
      sourceRecordId: String,
      candidates: Vector[AdjudicationCandidate],
      promptVersion: String,
      modelVersion: String,
      policyVersion: String,
      provenance: Provenance
  ): Validated[AdjudicationRequest] = {
    val sorted = candidates.sortBy(_.candidateId)(using Utf8Order.ordering)
    val inputHash =
      try computeInputHash(linkKind, sourceRecordId, sorted)
      catch { case _: NullPointerException => "" }
    val cacheKey =
      try computeCacheKey(inputHash, promptVersion, modelVersion, policyVersion)
      catch { case _: NullPointerException => "" }
    Validation.validate(
      AdjudicationRequest(
        family.current,
        linkKind,
        sourceRecordId,
        sorted,
        promptVersion,
        modelVersion,
        policyVersion,
        inputHash,
        cacheKey,
        provenance
      )
    )
  }
}

/** The verdict the model returns for one supplied candidate. */
@allowUnknownKeys(false)
final case class CandidateVerdict(
    candidateId: String,
    verdict: AdjudicationVerdict,
    confidence: Double,
    reasonCodes: Vector[String]
)

object CandidateVerdict {
  given Validator[CandidateVerdict] = Validator.instance { v =>
    id(v.candidateId, IdKind.Candidate, "candidateId") ++
      present(v.verdict, "verdict") ++
      confidence(v.confidence, "confidence") ++
      nonEmpty(v.reasonCodes, "reasonCodes") ++
      Option(v.reasonCodes).toVector.flatten.zipWithIndex.flatMap((c, i) =>
        matches(c, ReasonCode, "reason code", s"reasonCodes[$i]")
      )
  }
  given ReadWriter[CandidateVerdict] = Codecs.validated(macroRW[CandidateVerdict])
}

private[model] object VerdictSupport {
  def verdictErrors(verdicts: Vector[CandidateVerdict]): Errors =
    nonEmpty(verdicts, "verdicts") ++ eachNested(verdicts, "verdicts") ++
      (if (verdicts == null || verdicts.exists(_ == null)) ok
       else
         check(
           verdicts.map(_.candidateId).distinct.size == verdicts.size,
           "verdicts",
           ErrorCode.Invariant,
           "at most one verdict per candidate"
         ) ++ check(
           verdicts.map(_.candidateId) ==
             verdicts.map(_.candidateId).sorted(using Utf8Order.ordering),
           "verdicts",
           ErrorCode.Invariant,
           "must be sorted by candidateId"
         ))

  /** Every verdict names a supplied candidate; every supplied candidate has exactly one verdict. */
  def against(verdicts: Vector[CandidateVerdict], supplied: Vector[String]): Errors = {
    val got = verdicts.map(_.candidateId)
    val extra = got.filterNot(supplied.contains)
    val missing = supplied.filterNot(got.contains)
    check(
      extra.isEmpty,
      "verdicts",
      ErrorCode.Invariant,
      s"verdicts reference candidate IDs that were not supplied: ${extra.mkString(",")}"
    ) ++ check(
      missing.isEmpty,
      "verdicts",
      ErrorCode.Missing,
      s"no verdict for supplied candidate IDs: ${missing.mkString(",")}"
    )
  }
}

/**
 * The only JSON the model may return: strict, unknown keys rejected, no identifiers except the
 * candidate IDs it was given. Check with [[AdjudicationModelOutput.validateAgainst]] before use.
 */
@allowUnknownKeys(false)
final case class AdjudicationModelOutput(
    schemaVersion: Int,
    verdicts: Vector[CandidateVerdict]
)

object AdjudicationModelOutput {
  val family: SchemaFamily = SchemaFamily.AdjudicationModelOutputV

  given Validator[AdjudicationModelOutput] = Validator.instance { o =>
    schemaVersion(o.schemaVersion, family) ++ VerdictSupport.verdictErrors(o.verdicts)
  }
  given ReadWriter[AdjudicationModelOutput] = Codecs.validated(macroRW[AdjudicationModelOutput])

  /** Rejects an output that names an unsupplied candidate or skips a supplied one. */
  def validateAgainst(
      output: AdjudicationModelOutput,
      request: AdjudicationRequest
  ): Validated[AdjudicationModelOutput] =
    Validation.validate(output).flatMap { o =>
      val errs = VerdictSupport.against(o.verdicts, request.candidateIds)
      if (errs.isEmpty) Right(o)
      else Left(scholarchain.core.validation.ValidationErrors(errs))
    }
}

/**
 * A cached, replayable adjudication result: the validated model output bound to the request's cache
 * key. The offline stub and the replay cache both read and write this record.
 */
@allowUnknownKeys(false)
final case class AdjudicationResponse(
    schemaVersion: Int,
    cacheKey: String,
    verdicts: Vector[CandidateVerdict],
    promptVersion: String,
    modelVersion: String,
    policyVersion: String,
    provenance: Provenance
)

object AdjudicationResponse {
  val family: SchemaFamily = SchemaFamily.AdjudicationResponseV

  given Validator[AdjudicationResponse] = Validator.instance { r =>
    schemaVersion(r.schemaVersion, family) ++
      id(r.cacheKey, IdKind.ContentHash, "cacheKey") ++
      VerdictSupport.verdictErrors(r.verdicts) ++
      versionLabel(r.promptVersion, "promptVersion") ++
      versionLabel(r.modelVersion, "modelVersion") ++
      versionLabel(r.policyVersion, "policyVersion") ++
      nested(r.provenance, "provenance")
  }
  given ReadWriter[AdjudicationResponse] = Codecs.validated(macroRW[AdjudicationResponse])

  /**
   * Binds a model output to its request: checks the output references exactly the supplied
   * candidate IDs and copies cache key and versions from the request.
   */
  def create(
      request: AdjudicationRequest,
      output: AdjudicationModelOutput,
      provenance: Provenance
  ): Validated[AdjudicationResponse] =
    AdjudicationModelOutput.validateAgainst(output, request).flatMap { o =>
      Validation.validate(
        AdjudicationResponse(
          family.current,
          request.cacheKey,
          o.verdicts,
          request.promptVersion,
          request.modelVersion,
          request.policyVersion,
          provenance
        )
      )
    }

  /** Checks that a cached response answers `request` (same key, versions, candidate IDs). */
  def validateAgainst(
      response: AdjudicationResponse,
      request: AdjudicationRequest
  ): Validated[AdjudicationResponse] = {
    val errs =
      check(
        response.cacheKey == request.cacheKey,
        "cacheKey",
        ErrorCode.IdMismatch,
        s"expected ${request.cacheKey}"
      ) ++ check(
        response.promptVersion == request.promptVersion &&
          response.modelVersion == request.modelVersion &&
          response.policyVersion == request.policyVersion,
        "promptVersion",
        ErrorCode.Invariant,
        "prompt, model and policy versions must equal the request's"
      ) ++ VerdictSupport.against(response.verdicts, request.candidateIds)
    if (errs.isEmpty) Right(response)
    else Left(scholarchain.core.validation.ValidationErrors(errs))
  }
}
