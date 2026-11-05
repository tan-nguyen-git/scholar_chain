package scholarchain.entityresolution.review

import scala.collection.mutable

import scholarchain.core.ids.StableIds
import scholarchain.core.json.Utf8Order
import scholarchain.core.model.{
  LinkKind,
  MatchOutcome,
  MatchPath,
  MatchPolicy,
  Provenance,
  ReviewItem,
  SourceRef,
  SplitTag
}
import scholarchain.core.validation.Validation
import scholarchain.entityresolution.features.{FeatureConfig, MentionView, NameStats}
import scholarchain.entityresolution.matching.{Blocking, PairEvaluation, PolicyStore, Resolver}
import scholarchain.entityresolution.normalize.Normalize

/**
 * Deterministic TUNING/EVALUATION assignment. It depends only on the candidate ID and the seed, so
 * it is made BEFORE any pair is scored, and no score, decision or label can influence it.
 */
object Split {
  private val Tag = "scholarchain/er/review-split/v1"

  def of(candidateId: String, seed: String, tuningPercent: Int): SplitTag = {
    val n = java.lang.Long.parseLong(StableIds.hashFields(Tag, seed, candidateId).take(8), 16) % 100
    if (n < tuningPercent) SplitTag.Tuning else SplitTag.Evaluation
  }
}

/** A stratum: the match path that surfaced the pair, and a label inside the path. */
final case class Stratum(path: MatchPath, label: String) {
  def key: String = s"${path.wire}|$label"
}

object Strata {
  val ConflictPrefix = "CONFLICT/"

  /** Stratum of an evaluated pair. Uses system output only; never a label. */
  def of(e: PairEvaluation, policy: MatchPolicy): Stratum = {
    def lab(l: String) = Stratum(e.path, l)
    if (e.outcome == MatchOutcome.Conflict) lab(ConflictPrefix + e.rule)
    else
      e.rule match {
        case "EXACT_ID_ORCID" =>
          lab(
            if (
              Normalize.cleanDisplay(e.source.rawName) == Normalize.cleanDisplay(e.target.rawName)
            )
              "ORCID_EXACT/SAME_LABEL"
            else "ORCID_EXACT/DIFFERENT_LABEL"
          )
        case "EXACT_ID_ORCID_DIFFERENT" => lab("ORCID_DIFFERENT")
        case "DBLP_PERSON_LABEL_EQUAL" =>
          lab(
            if (e.source.name.dblpSuffix.isDefined) "DBLP_LABEL_EQUAL/SUFFIXED"
            else "DBLP_LABEL_EQUAL/UNSUFFIXED"
          )
        case "BIBLIO_ALIGNED_POSITION_NAME" => lab("BIBLIO_ALIGNED")
        case r if e.path != MatchPath.Probabilistic => lab(r)
        case _ =>
          e.outcome match {
            case MatchOutcome.Accepted => lab("SCORE_ACCEPT")
            case MatchOutcome.Rejected =>
              lab(
                if (e.features.getOrElse("surname_match", 0.0) > 0.0) "SCORE_REJECT/SURNAME_MATCH"
                else "SCORE_REJECT/SURNAME_DIFFERENT"
              )
            case _ =>
              if (MatchPolicy.inAdjudicationBand(policy, e.score))
                Stratum(MatchPath.LlmAdjudicated, "ADJUDICATION_BAND")
              else lab("SCORE_UNRESOLVED_BELOW_BAND")
          }
      }
  }
}

/**
 * Sampling plan. `quotas` is keyed by [[Stratum.key]]; a stratum that is not listed gets
 * `defaultConflictQuota` when it is a CONFLICT stratum and 0 otherwise. A shortfall in one stratum
 * is refilled round-robin from strata that still have pairs, until `target` is reached.
 */
final case class QueuePlan(
    target: Int,
    tuningPercent: Int,
    seed: String,
    quotas: Vector[(String, Int)],
    defaultConflictQuota: Int = 5,
    poolFactor: Int = 4
) {
  def quotaOf(s: Stratum): Int =
    quotas
      .find(_._1 == s.key)
      .map(_._2)
      .getOrElse(
        if (s.label.startsWith(Strata.ConflictPrefix)) defaultConflictQuota else 0
      )
}

object QueuePlan {
  val DefaultQuotas: Vector[(String, Int)] = Vector(
    "EXACT_ID|ORCID_EXACT/SAME_LABEL" -> 15,
    "EXACT_ID|ORCID_EXACT/DIFFERENT_LABEL" -> 40,
    "EXACT_ID|ORCID_DIFFERENT" -> 25,
    "EXACT_ID|DBLP_LABEL_EQUAL/UNSUFFIXED" -> 30,
    "EXACT_ID|DBLP_LABEL_EQUAL/SUFFIXED" -> 20,
    "EXACT_ID|DBLP_PERSON_LABEL_DIFFERENT_SUFFIX" -> 20,
    "DETERMINISTIC_BIBLIOGRAPHIC|BIBLIO_ALIGNED" -> 20,
    "PROBABILISTIC|SCORE_ACCEPT" -> 40,
    "PROBABILISTIC|SCORE_UNRESOLVED_BELOW_BAND" -> 40,
    "PROBABILISTIC|SCORE_REJECT/SURNAME_MATCH" -> 50,
    "PROBABILISTIC|SCORE_REJECT/SURNAME_DIFFERENT" -> 10,
    "LLM_ADJUDICATED|ADJUDICATION_BAND" -> 80
  )

  def default(seed: String, target: Int = 420, tuningPercent: Int = 30): QueuePlan =
    QueuePlan(target, tuningPercent, seed, DefaultQuotas)
}

/** Availability and selection for one (stratum, split) bucket. */
final case class BucketReport(
    stratum: String,
    split: String,
    available: Long,
    quota: Int,
    selected: Int
)

/** Display facts for the human reviewer. No score, decision, label or system-asserted field. */
final case class ItemContext(
    itemId: String,
    source: Side,
    target: Side
)

final case class Side(
    mentionId: String,
    sourceRef: SourceRef,
    name: String,
    position: Int,
    teamSize: Int,
    title: String,
    year: Option[Int],
    venueKey: Option[String],
    coauthors: Vector[String]
)

final case class QueueResult(
    items: Vector[ReviewItem],
    contexts: Vector[ItemContext],
    buckets: Vector[BucketReport],
    counters: Map[String, Long]
)

/**
 * Generates the label-free review queue of researcher-identity candidate pairs. Candidate pairs
 * come from the exact-identifier index and from bounded blocking over the supplied mentions. The
 * split is assigned from the candidate ID before the pair is scored; the pair is then scored only
 * to find its stratum; the sample inside each (stratum, split) bucket is the pairs with the
 * smallest deterministic hash. The queue carries source references, never a label or a score.
 */
final class ReviewQueueGenerator(
    policy: MatchPolicy,
    cfg: FeatureConfig,
    plan: QueuePlan,
    runId: String,
    transformationVersion: String,
    codeVersion: Option[String]
) {
  private val SelectTag = "scholarchain/er/review-select/v1"

  private final case class Pooled(priority: String, eval: PairEvaluation, split: SplitTag)

  def generate(mentions: Vector[MentionView]): QueueResult = {
    val stats = NameStats.of(mentions)
    val counters = mutable.TreeMap.empty[String, Long]
    def count(k: String, n: Long = 1L): Unit = counters(k) = counters.getOrElse(k, 0L) + n

    val seedProv = Provenance
      .create(
        Vector(mentions.head.sourceRef),
        runId,
        "er.review-queue",
        transformationVersion,
        codeVersion
      )
      .fold(e => throw new IllegalStateException(e.message), identity)
    val (exact, tooBig) = Blocking.exactIdentifierPairs(mentions, 300)
    count("exact_identifier_groups_over_cap", tooBig)
    val exactSet = exact.map((i, j) => (mentions(i).mentionId, mentions(j).mentionId)).toSet
    val blocking = Blocking.block(mentions, policy, seedProv)
    blocking.counters.foreach((k, v) => count(s"blocking.$k", v))
    count("oversize_blocks", blocking.oversize.size.toLong)

    val pairs: Iterator[(MentionView, MentionView)] =
      exact.iterator.map((i, j) => (mentions(i), mentions(j))) ++
        blocking.pairs.map(p => (p.a, p.b)).filterNot { (a, b) =>
          val (s, t) = Resolver.ordered(a, b)
          exactSet.contains((s.mentionId, t.mentionId))
        }

    val totals = mutable.Map.empty[(String, SplitTag), Long]
    val pools = mutable.Map.empty[(Stratum, SplitTag), mutable.TreeSet[(String, String)]]
    val kept = mutable.Map.empty[String, Pooled]
    val poolCap = (s: Stratum) => math.max(plan.quotaOf(s) * plan.poolFactor, 40)

    pairs.foreach { (x, y) =>
      val (a, b) = Resolver.ordered(x, y)
      val candidateId = StableIds.unsafe(
        StableIds.candidateId(LinkKind.MentionToResearcher, a.mentionId, b.mentionId)
      )
      // The split is fixed here, from the candidate ID alone, before scoring.
      val split = Split.of(candidateId, plan.seed, plan.tuningPercent)
      val e = Resolver.evaluate(a, b, policy, stats, cfg)
      val stratum = Strata.of(e, policy)
      count("pairs_scored")
      totals((stratum.key, split)) = totals.getOrElse((stratum.key, split), 0L) + 1L
      if (plan.quotaOf(stratum) > 0) {
        val prio = StableIds.hashFields(SelectTag, plan.seed, candidateId)
        val pool = pools.getOrElseUpdate((stratum, split), mutable.TreeSet.empty)
        if (pool.size < poolCap(stratum) || prio < pool.last._1) {
          pool += ((prio, candidateId))
          kept(candidateId) = Pooled(prio, e, split)
          if (pool.size > poolCap(stratum)) {
            val drop = pool.last
            pool -= drop
            kept -= drop._2
          }
        }
      }
    }

    val allocation = allocate(pools.keys.toVector, pools.view.mapValues(_.size).toMap)
    val chosen: Vector[Pooled] = allocation.toVector.flatMap { case ((st, sp), n) =>
      pools((st, sp)).toVector.take(n).map(p => kept(p._2))
    }
    val items = chosen.map(p => toItem(p, seedProv)).sortBy(_.itemId)(using Utf8Order.ordering)
    val byWork = mentions.groupBy(_.workId)
    val index = mentions.map(m => m.mentionId -> m).toMap
    val contexts = items.map(i => context(i, index, byWork))
    val reports = (totals.keys.map(_._1).toVector.distinct.sorted).flatMap { sk =>
      Vector(SplitTag.Tuning, SplitTag.Evaluation).map { sp =>
        val st = pools.keys.find(_._1.key == sk).map(_._1)
        val q = st.map(plan.quotaOf).getOrElse(0)
        BucketReport(
          sk,
          sp.wire,
          totals.getOrElse((sk, sp), 0L),
          quotaFor(q, sp),
          st.flatMap(s => allocation.get((s, sp))).getOrElse(0)
        )
      }
    }
    count("items_selected", items.size.toLong)
    QueueResult(items, contexts, reports, counters.toMap)
  }

  private def quotaFor(total: Int, sp: SplitTag): Int = {
    val t = (total * plan.tuningPercent + 50) / 100
    if (sp == SplitTag.Tuning) t else total - t
  }

  /** Quotas per bucket, then round-robin refill of any shortfall from buckets with spare pairs. */
  private def allocate(
      buckets: Vector[(Stratum, SplitTag)],
      poolSizes: Map[(Stratum, SplitTag), Int]
  ): Map[(Stratum, SplitTag), Int] = {
    val ordered = buckets.sortBy((s, sp) => (s.key, sp.wire))
    val base = ordered.map { b =>
      b -> math.min(quotaFor(plan.quotaOf(b._1), b._2), poolSizes(b))
    }.toMap
    val total = base.values.sum
    // Over target: scale every quota down (floor), then refill within the quotas.
    // Under target: keep the quotas, then refill from any stratum that still has pairs.
    val cap: Map[(Stratum, SplitTag), Int] = if (total > plan.target) base else poolSizes
    val alloc = mutable.Map.from(
      if (total > plan.target) base.map((b, v) => b -> (v.toLong * plan.target / total).toInt)
      else base
    )
    var remaining = plan.target - alloc.values.sum
    var progressed = true
    while (remaining > 0 && progressed) {
      progressed = false
      ordered.foreach { b =>
        if (remaining > 0 && alloc(b) < cap(b) && plan.quotaOf(b._1) > 0) {
          alloc(b) += 1
          remaining -= 1
          progressed = true
        }
      }
    }
    alloc.filter(_._2 > 0).toMap
  }

  private def toItem(p: Pooled, seedProv: Provenance): ReviewItem = {
    val e = p.eval
    val st = Strata.of(e, policy)
    val refs = Vector(e.source.sourceRef, e.target.sourceRef).distinct
      .sorted(using SourceRef.ordering)
    val prov = seedProv.copy(sources = refs)
    val cid = e.candidateId
    Validation
      .validate(
        ReviewItem(
          ReviewItem.family.current,
          StableIds.unsafe(StableIds.reviewItemId(cid)),
          cid,
          LinkKind.MentionToResearcher,
          e.source.mentionId,
          e.target.mentionId,
          e.source.sourceRef,
          e.target.sourceRef,
          st.path,
          p.split,
          policy.policyVersion,
          prov
        )
      )
      .fold(err => throw new IllegalStateException(err.message), identity)
  }

  private def context(
      item: ReviewItem,
      index: Map[String, MentionView],
      byWork: Map[String, Vector[MentionView]]
  ): ItemContext = {
    def side(id: String): Side = {
      val m = index(id)
      Side(
        m.mentionId,
        m.sourceRef,
        m.rawName,
        m.position,
        m.teamSize,
        m.title,
        m.year,
        m.venueKey,
        byWork(m.workId).sortBy(_.position).filter(_.mentionId != id).map(_.rawName)
      )
    }
    ItemContext(item.itemId, side(item.sourceRecordId), side(item.targetId))
  }
}

object PolicyUse {
  def digest(p: MatchPolicy): String = PolicyStore.digest(p)
}
