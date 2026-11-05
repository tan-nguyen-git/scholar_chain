package scholarchain.entityresolution.eval

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path, Paths}

import scholarchain.core.json.Json
import scholarchain.core.model.{
  GoldLabel,
  MatchDecision,
  MatchPath,
  MatchPolicy,
  ReviewItem,
  SplitTag
}
import scholarchain.entityresolution.io.Jsonl
import scholarchain.entityresolution.matching.PolicyStore
import scholarchain.entityresolution.review.{Args, Split}

/**
 * Evaluates researcher-identity decisions against human gold labels.
 *
 * {{{
 * EvalMain items=<review-queue.jsonl> labels=<gold-labels.jsonl> decisions=<decisions.jsonl>
 *   split=<EVALUATION|TUNING> out=<dir> [policy=<policy.json>] [policy-new=<policy.json>]
 *   [seed=<split seed> tuning=<percent>] [max-errors=25]
 * }}}
 *
 * It refuses to run when the tuning and evaluation sets overlap, when a label names an unknown
 * item, when two labels of one item disagree, or when a labelled pair has no decision. It never
 * writes a label. Work resolution is not implemented and is not evaluated here.
 */
object EvalMain {

  private def decodeAll[A: upickle.default.ReadWriter](p: Path, what: String): Vector[A] = {
    val errs = Vector.newBuilder[String]
    val ok = Jsonl.lines(p).flatMap { (src, n, line) =>
      Json.decode[A](line) match {
        case Right(a) => Some(a)
        case Left(e) => errs += s"$what $src:$n ${e.message.take(160)}"; None
      }
    }
    val e = errs.result()
    if (e.nonEmpty) throw EvaluationRefused(e.take(10))
    ok
  }

  private def n(x: Int): ujson.Value = ujson.Num(x.toDouble)

  def build(
      items: Vector[ReviewItem],
      labels: Vector[GoldLabel],
      decisions: Vector[MatchDecision],
      split: SplitTag,
      policy: MatchPolicy,
      newPolicy: Option[MatchPolicy],
      seed: Option[(String, Int)],
      maxErrors: Int,
      command: String
  ): ujson.Value = {
    val (joined, jc) = Evaluation.join(
      items,
      labels,
      decisions,
      Some(split),
      seed.map((s, pct) => (i: ReviewItem) => Split.of(i.candidateId, s, pct))
    )
    val rep = Evaluation.report(joined)
    def item(j: Joined): ujson.Value =
      ujson.Obj(
        "itemId" -> j.item.itemId,
        "gold" -> j.label.label.wire,
        "outcome" -> j.decision.decision.wire,
        "decisionPath" -> Evaluation.decisionPath(j.decision).map(_.wire).getOrElse("HUMAN_REVIEW"),
        "samplingPath" -> j.item.matchPath.wire,
        "rulesFired" -> ujson.Arr.from(j.decision.rulesFired.map(ujson.Str(_))),
        "confidence" -> j.decision.confidence,
        "sourceRef" -> ujson
          .Obj("datasetId" -> j.item.sourceRef.datasetId, "recordId" -> j.item.sourceRef.recordId),
        "targetRef" -> ujson
          .Obj("datasetId" -> j.item.targetRef.datasetId, "recordId" -> j.item.targetRef.recordId),
        "features" -> ujson.Obj.from(
          j.decision.features.toVector.sortBy(_._1).map((k, v) => k -> ujson.Num(v))
        )
      )
    def byPath(m: Map[MatchPath, Metrics]): ujson.Value =
      ujson.Obj.from(m.toVector.sortBy(_._1.wire).map((k, v) => k.wire -> Metrics.toJson(v)))

    val errors = ujson.Obj(
      "falsePositivesTotal" -> n(rep.falsePositives.size),
      "falsePositives" -> ujson.Arr.from(rep.falsePositives.take(maxErrors).map(item)),
      "falseNegativesTotal" -> n(rep.falseNegatives.size),
      "falseNegatives" -> ujson.Arr.from(rep.falseNegatives.take(maxErrors).map(item)),
      "note" ->
        (if (rep.falsePositives.size < 10 || rep.falseNegatives.size < 10)
           s"fewer than ten available: ${rep.falsePositives.size} false positives, ${rep.falseNegatives.size} false negatives"
         else "at least ten of each available")
    )
    val sens = Evaluation.sensitivity(joined, policy).map { r =>
      ujson.Obj(
        "accept" -> r.accept,
        "reject" -> r.reject,
        "precision" -> r.metrics.precision.map(ujson.Num(_)).getOrElse(ujson.Null),
        "recall" -> r.metrics.recall.map(ujson.Num(_)).getOrElse(ujson.Null),
        "coverage" -> r.metrics.coverage.map(ujson.Num(_)).getOrElse(ujson.Null),
        "unresolvedRate" -> r.metrics.unresolvedRate.map(ujson.Num(_)).getOrElse(ujson.Null)
      )
    }
    val change = newPolicy.map { np =>
      val before = Evaluation.under(joined, policy)
      val after = Evaluation.under(joined, np)
      ujson.Obj(
        "oldPolicyVersion" -> policy.policyVersion,
        "newPolicyVersion" -> np.policyVersion,
        "differences" -> ujson.Arr.from(PolicyStore.diff(policy, np).map(ujson.Str(_))),
        "metricsOld" -> Metrics.toJson(before),
        "metricsNew" -> Metrics.toJson(after),
        "flippedItems" -> ujson.Arr.from(Evaluation.flips(joined, policy, np).map { (j, a, b) =>
          ujson.Obj(
            "itemId" -> j.item.itemId,
            "gold" -> j.label.label.wire,
            "old" -> a.wire,
            "new" -> b.wire
          )
        }),
        "warning" ->
          (if (split == SplitTag.Evaluation)
             "REPORT ONLY: this effect was computed on the EVALUATION split; thresholds must not be selected from it"
           else "computed on the TUNING split")
      )
    }
    ujson.Obj(
      "command" -> command,
      "split" -> split.wire,
      "policyVersion" -> policy.policyVersion,
      "policyDigest" -> PolicyStore.digest(policy),
      "policyTunedOnSplit" -> policy.tunedOnSplit.map(s => ujson.Str(s.wire)).getOrElse(ujson.Null),
      "joinCounters" -> ujson.Obj.from(jc.toVector.sortBy(_._1).map((k, v) => k -> n(v))),
      "labelledPairsUsed" -> n(rep.overall.n),
      "cannotDetermineExcluded" -> n(rep.overall.cannotDetermine),
      "meetsSpecMinimumOf200Labelled" -> (split == SplitTag.Evaluation && rep.overall.n >= 200),
      "researcherIdentity" -> ujson.Obj(
        "overall" -> Metrics.toJson(rep.overall),
        "byDecisionPath" -> byPath(rep.byDecisionPath),
        "bySamplingPath" -> byPath(rep.bySamplingPath),
        "humanReviewDecisions" -> rep.humanReview.map(Metrics.toJson).getOrElse(ujson.Null),
        "humanReviewNote" ->
          "human-review decisions are in overall only; never in a byDecisionPath row"
      ),
      "workResolution" -> "NOT IMPLEMENTED: only the J03/J04 exact-identifier outputs exist; not evaluated",
      "errorAnalysis" -> errors,
      "thresholdSensitivity" -> ujson.Arr.from(sens),
      "thresholdSensitivityWarning" ->
        (if (split == SplitTag.Evaluation)
           "REPORT ONLY: the sensitivity grid was computed on the EVALUATION split; thresholds must not be selected from it"
         else "computed on the TUNING split"),
      "thresholdChange" -> change.getOrElse(ujson.Null)
    )
  }

  def main(argv: Array[String]): Unit = {
    val a = Args.parse(argv)
    val split = a.getOrElse("split", "EVALUATION") match {
      case "EVALUATION" => SplitTag.Evaluation
      case "TUNING" => SplitTag.Tuning
      case other => sys.error(s"split must be EVALUATION or TUNING, got $other")
    }
    val policy = a
      .get("policy")
      .map(p => PolicyStore.fromFile(Paths.get(p)))
      .getOrElse(Right(PolicyStore.default))
      .fold(sys.error, identity)
    val newPolicy =
      a.get("policy-new").map(p => PolicyStore.fromFile(Paths.get(p)).fold(sys.error, identity))
    val seed = a.get("seed").map(s => (s, a.getOrElse("tuning", "30").toInt))
    try {
      val report = build(
        decodeAll[ReviewItem](Paths.get(Args.required(a, "items")), "item"),
        decodeAll[GoldLabel](Paths.get(Args.required(a, "labels")), "label"),
        decodeAll[MatchDecision](Paths.get(Args.required(a, "decisions")), "decision"),
        split,
        policy,
        newPolicy,
        seed,
        a.getOrElse("max-errors", "25").toInt,
        "EvalMain " + argv.mkString(" ")
      )
      val out = Paths.get(Args.required(a, "out"))
      Files.createDirectories(out)
      val text = ujson.write(report, indent = 2, sortKeys = true)
      Files.write(out.resolve("evaluation-report.json"), text.getBytes(UTF_8))
      println(text)
    } catch {
      case EvaluationRefused(reasons) =>
        System.err.println("EVALUATION REFUSED:\n  " + reasons.mkString("\n  "))
        sys.exit(2)
    }
  }
}
