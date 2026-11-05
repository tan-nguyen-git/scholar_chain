package scholarchain.entityresolution.eval

import scholarchain.core.model.{
  GoldLabel,
  GoldVerdict,
  MatchDecision,
  MatchMethod,
  MatchOutcome,
  MatchPath,
  MatchPolicy,
  ReviewItem,
  SplitTag
}
import scholarchain.entityresolution.matching.{Decisions, PolicyStore}

/** A review item joined to its human label and to the system decision for the same pair. */
final case class Joined(item: ReviewItem, label: GoldLabel, decision: MatchDecision)

/** Why an evaluation run refuses to start. */
final case class EvaluationRefused(reasons: Vector[String])
    extends Exception(reasons.mkString("; "))

/**
 * Metrics of one group of labelled pairs.
 *
 * Definitions (gold SAME is the positive class; CANNOT_DETERMINE labels are excluded and only
 * counted):
 *   - tp: gold SAME, ACCEPTED. fp: gold DIFFERENT, ACCEPTED.
 *   - fn: gold SAME and not ACCEPTED (REJECTED, UNRESOLVED or CONFLICT: every abstention on a true
 *     match is a miss for recall; `fnRejected` isolates the wrong rejections).
 *   - tn: gold DIFFERENT, REJECTED.
 *   - precision = tp / (tp + fp); recall = tp / (tp + fn); f1 = harmonic mean.
 *   - recallDecided = tp / (tp + fnRejected): recall among pairs the system decided.
 *   - coverage = (ACCEPTED + REJECTED) / n; unresolvedRate = UNRESOLVED / n; conflictRate =
 *     CONFLICT / n.
 *   - matrix: every (gold, outcome) cell.
 */
final case class Metrics(
    n: Int,
    cannotDetermine: Int,
    tp: Int,
    fp: Int,
    fn: Int,
    fnRejected: Int,
    tn: Int,
    matrix: Map[(GoldVerdict, MatchOutcome), Int],
    precision: Option[Double],
    recall: Option[Double],
    f1: Option[Double],
    recallDecided: Option[Double],
    coverage: Option[Double],
    unresolvedRate: Option[Double],
    conflictRate: Option[Double]
)

object Metrics {
  private def ratio(a: Int, b: Int): Option[Double] = if (b == 0) None else Some(a.toDouble / b)

  /** Computes metrics from (gold, outcome) observations. */
  def of(obs: Seq[(GoldVerdict, MatchOutcome)]): Metrics = {
    val decided = obs.filter(_._1 != GoldVerdict.CannotDetermine)
    val cell = decided.groupBy(identity).view.mapValues(_.size).toMap
    def c(g: GoldVerdict, o: MatchOutcome): Int = cell.getOrElse((g, o), 0)
    val tp = c(GoldVerdict.Same, MatchOutcome.Accepted)
    val fp = c(GoldVerdict.Different, MatchOutcome.Accepted)
    val fnRej = c(GoldVerdict.Same, MatchOutcome.Rejected)
    val fn = fnRej + c(GoldVerdict.Same, MatchOutcome.Unresolved) +
      c(GoldVerdict.Same, MatchOutcome.Conflict)
    val tn = c(GoldVerdict.Different, MatchOutcome.Rejected)
    val n = decided.size
    val acc = decided.count(_._2 == MatchOutcome.Accepted)
    val rej = decided.count(_._2 == MatchOutcome.Rejected)
    val p = ratio(tp, tp + fp)
    val r = ratio(tp, tp + fn)
    Metrics(
      n,
      obs.size - n,
      tp,
      fp,
      fn,
      fnRej,
      tn,
      cell,
      p,
      r,
      for (x <- p; y <- r if x + y > 0.0) yield 2 * x * y / (x + y),
      ratio(tp, tp + fnRej),
      ratio(acc + rej, n),
      ratio(decided.count(_._2 == MatchOutcome.Unresolved), n),
      ratio(decided.count(_._2 == MatchOutcome.Conflict), n)
    )
  }

  def toJson(m: Metrics): ujson.Value = {
    def o(x: Option[Double]): ujson.Value = x.map(ujson.Num(_)).getOrElse(ujson.Null)
    ujson.Obj(
      "n" -> m.n,
      "cannotDetermineExcluded" -> m.cannotDetermine,
      "tp" -> m.tp,
      "fp" -> m.fp,
      "fn" -> m.fn,
      "fnRejected" -> m.fnRejected,
      "tn" -> m.tn,
      "precision" -> o(m.precision),
      "recall" -> o(m.recall),
      "f1" -> o(m.f1),
      "recallDecided" -> o(m.recallDecided),
      "coverage" -> o(m.coverage),
      "unresolvedRate" -> o(m.unresolvedRate),
      "conflictRate" -> o(m.conflictRate),
      "confusionMatrix" -> ujson.Obj.from(
        for {
          g <- Vector(GoldVerdict.Same, GoldVerdict.Different)
        } yield g.wire -> ujson.Obj.from(
          MatchOutcome.values.toVector.map(out =>
            out.wire -> ujson.Num(m.matrix.getOrElse((g, out), 0).toDouble)
          )
        )
      )
    )
  }
}

/**
 * Evaluation of the researcher-identity decisions against human gold labels. This object is the
 * only code that reads labels; no matching code imports it.
 */
object Evaluation {

  /** Path of the rung that decided, from the decision's method. */
  def decisionPath(d: MatchDecision): Option[MatchPath] = d.method match {
    case MatchMethod.ExactIdentifier => Some(MatchPath.ExactId)
    case MatchMethod.ExactBibliographic => Some(MatchPath.DeterministicBibliographic)
    case MatchMethod.Probabilistic => Some(MatchPath.Probabilistic)
    case MatchMethod.LlmAdjudication => Some(MatchPath.LlmAdjudicated)
    case MatchMethod.HumanReview => None // no rung path: reported separately, never in a row
  }

  /**
   * Refuses to run when the tuning and evaluation sets overlap: an item ID that appears with both
   * splits, a pair (candidate ID) that appears under two item IDs of different splits, or a
   * duplicate item ID with a different split. `recomputed` optionally checks every item's split
   * against the deterministic assignment.
   */
  def checkSplits(
      items: Seq[ReviewItem],
      recomputed: Option[ReviewItem => SplitTag] = None
  ): Vector[String] = {
    val bySplit = items.groupBy(_.split).view.mapValues(_.map(_.itemId).toSet).toMap
    val tuning = bySplit.getOrElse(SplitTag.Tuning, Set.empty[String])
    val eval = bySplit.getOrElse(SplitTag.Evaluation, Set.empty[String])
    val candidates = items.groupBy(_.candidateId).filter(_._2.map(_.split).distinct.size > 1)
    Vector(
      Option.when(tuning.intersect(eval).nonEmpty)(
        s"tuning and evaluation item IDs overlap: ${tuning.intersect(eval).toVector.sorted.take(5)}"
      ),
      Option.when(candidates.nonEmpty)(
        s"${candidates.size} candidate pair(s) appear in both splits"
      ),
      recomputed.flatMap { f =>
        val bad = items.filter(i => f(i) != i.split)
        Option.when(bad.nonEmpty)(
          s"${bad.size} item(s) have a split that differs from the deterministic assignment"
        )
      }
    ).flatten
  }

  /**
   * Joins items, labels and decisions. Refuses (EvaluationRefused) on: split overlap, a label for
   * an unknown item, two labels with different verdicts for one item (needs a human decision), an
   * item whose pair has no decision. `splitFilter` keeps only that split.
   */
  def join(
      items: Seq[ReviewItem],
      labels: Seq[GoldLabel],
      decisions: Seq[MatchDecision],
      splitFilter: Option[SplitTag],
      recomputedSplit: Option[ReviewItem => SplitTag] = None
  ): (Vector[Joined], Map[String, Int]) = {
    val errors = Vector.newBuilder[String]
    errors ++= checkSplits(items, recomputedSplit)
    val itemById = items.groupBy(_.itemId).view.mapValues(_.head).toMap
    val unknown = labels.map(_.itemId).filterNot(itemById.contains).distinct
    if (unknown.nonEmpty)
      errors += s"${unknown.size} label(s) for unknown item IDs: ${unknown.take(3)}"
    val conflicting = labels.groupBy(_.itemId).filter(_._2.map(_.label).distinct.size > 1)
    if (conflicting.nonEmpty)
      errors += s"${conflicting.size} item(s) have contradictory labels; a human must resolve them: ${conflicting.keys.toVector.sorted.take(3)}"
    val errs = errors.result()
    if (errs.nonEmpty) throw EvaluationRefused(errs)

    val byKey: Map[(String, String), Vector[MatchDecision]] =
      decisions
        .filter(_.targetId.isDefined)
        .groupBy(d => (d.sourceRecordId, d.targetId.get))
        .view
        .mapValues(_.toVector)
        .toMap
    val policyVersions = decisions.map(_.policyVersion).distinct
    if (policyVersions.size > 1)
      throw EvaluationRefused(Vector(s"decisions from several policy versions: $policyVersions"))
    val pv = policyVersions.headOption
    val labelByItem = labels.groupBy(_.itemId).view.mapValues(_.head).toMap
    var missing = 0
    var unlabelled = 0
    var filtered = 0
    val joined = items.toVector.sortBy(_.itemId).flatMap { i =>
      if (splitFilter.exists(_ != i.split)) { filtered += 1; None }
      else
        labelByItem.get(i.itemId) match {
          case None => unlabelled += 1; None
          case Some(l) =>
            val target = pv.map(Decisions.hypothesisId(_, i.targetId))
            val cand = target.flatMap(t => byKey.get((i.sourceRecordId, t))).toVector.flatten
            cand.find(_.reasonCodes.contains("PAIR_EVIDENCE")).orElse(cand.headOption) match {
              case Some(d) => Some(Joined(i, l, d))
              case None => missing += 1; None
            }
        }
    }
    if (missing > 0)
      throw EvaluationRefused(
        Vector(
          s"$missing labelled item(s) have no decision for their pair (run the resolver on the same mentions first)"
        )
      )
    (
      joined,
      Map(
        "unlabelled_items" -> unlabelled,
        "other_split_items" -> filtered,
        "labelled_joined" -> joined.size
      )
    )
  }

  final case class Report(
      overall: Metrics,
      byDecisionPath: Map[MatchPath, Metrics],
      bySamplingPath: Map[MatchPath, Metrics],
      bySplit: Map[SplitTag, Metrics],
      falsePositives: Vector[Joined],
      falseNegatives: Vector[Joined],
      humanReview: Option[Metrics] = None
  )

  def report(joined: Vector[Joined]): Report = {
    def m(js: Seq[Joined]): Metrics = Metrics.of(js.map(j => (j.label.label, j.decision.decision)))
    def group(k: Joined => MatchPath): Map[MatchPath, Metrics] =
      joined.groupBy(k).view.mapValues(m).toMap
    val fp = joined
      .filter(j =>
        j.label.label == GoldVerdict.Different && j.decision.decision == MatchOutcome.Accepted
      )
      .sortBy(j => (-j.decision.confidence, j.item.itemId))
    val fn = joined
      .filter(j =>
        j.label.label == GoldVerdict.Same && j.decision.decision != MatchOutcome.Accepted
      )
      .sortBy(j => (j.decision.decision.wire, j.item.itemId))
    val humanJoined = joined.filter(j => decisionPath(j.decision).isEmpty)
    Report(
      m(joined),
      joined
        .flatMap(j => decisionPath(j.decision).map(_ -> j))
        .groupBy(_._1)
        .view
        .mapValues(x => m(x.map(_._2)))
        .toMap,
      group(_.item.matchPath),
      joined.groupBy(_.item.split).view.mapValues(m).toMap,
      fp,
      fn,
      Option.when(humanJoined.nonEmpty)(m(humanJoined))
    )
  }

  /** Outcome of a pair's decision under another policy; rule and LLM decisions are fixed. */
  def outcomeUnder(d: MatchDecision, policy: MatchPolicy): MatchOutcome =
    if (d.method != MatchMethod.Probabilistic) d.decision
    else PolicyStore.classify(policy, PolicyStore.score(policy, d.features))

  /** Metrics of the joined set if `policy` had been in force (probabilistic decisions rescored). */
  def under(joined: Vector[Joined], policy: MatchPolicy): Metrics =
    Metrics.of(joined.map(j => (j.label.label, outcomeUnder(j.decision, policy))))

  /** Items whose outcome differs between two policies. */
  def flips(
      joined: Vector[Joined],
      a: MatchPolicy,
      b: MatchPolicy
  ): Vector[(Joined, MatchOutcome, MatchOutcome)] =
    joined.flatMap { j =>
      val (x, y) = (outcomeUnder(j.decision, a), outcomeUnder(j.decision, b))
      Option.when(x != y)((j, x, y))
    }

  final case class SensitivityRow(accept: Double, reject: Double, metrics: Metrics)

  /** Grid of accept and reject thresholds with the policy's weights; band untouched. */
  def sensitivity(joined: Vector[Joined], base: MatchPolicy): Vector[SensitivityRow] = {
    val accepts = (55 to 90 by 5).map(_ / 100.0)
    val rejects = (20 to 45 by 5).map(_ / 100.0)
    for {
      a <- accepts.toVector
      r <- rejects.toVector if r < a
    } yield {
      val p = base.copy(
        acceptThreshold = a,
        rejectThreshold = r,
        adjudication = base.adjudication.copy(
          lowerBound = math.max(r + 0.01, base.adjudication.lowerBound).min(a - 0.01),
          upperBound = a
        )
      )
      SensitivityRow(a, r, under(joined, p))
    }
  }
}
