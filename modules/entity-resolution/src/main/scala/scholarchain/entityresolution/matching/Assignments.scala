package scholarchain.entityresolution.matching

import scholarchain.core.ids.StableIds
import scholarchain.core.json.Utf8Order
import scholarchain.core.model.{
  ClusterAssignment,
  IdentifierScheme,
  MatchDecision,
  MatchPolicy,
  Provenance
}
import scholarchain.entityresolution.features.MentionView

/**
 * One [[ClusterAssignment]] per mention seen, so that anchors and singletons, which have no
 * CLUSTER_ASSIGNMENT decision, still carry a stable reference.
 *
 *   - researcherId: the Clusterer's own cluster id for a merged cluster (which is `orcid:<id>` only
 *     when no mention outside the cluster asserts that ORCID, A-2). For a one-mention identity
 *     (singleton, or a mention of a contradicted component, which is not merged) `orcid:<id>` only
 *     when the mention asserts exactly one ORCID AND no other mention in the run asserts that
 *     ORCID; otherwise the Clusterer's own id for it, the hypothesis id of the mention. So a
 *     mention ER did not merge never shares a researcherId with another mention (F2).
 *   - decisionId: the CLUSTER_ASSIGNMENT decision of a non-anchor member of a merged cluster; None
 *     for anchors and singletons. clusterSize >= 2 whenever it is present.
 *   - confidence: that decision's confidence; 1.0 for a singleton; for an anchor the strongest
 *     incident ACCEPTED pair confidence.
 *
 * Confidence of a decision-less row (singleton 1.0; anchor: strongest incident accepted pair) is a
 * policy constant or a rule confidence, NOT a calibrated probability. An anchor can inherit the F-C
 * rule confidence 1.0 (DBLP_PERSON_LABEL_EQUAL), which is not evidence of correctness either.
 * Consumers must not read it as P(correct).
 *
 * Callers pass distinct mentions (ResolutionRun de-duplicates by mention id). Reads no label. Pure
 * given its inputs. Fails loudly (IllegalStateException) when a member of a merged cluster has
 * neither a decision nor anchor status, and when two assignments share a researcherId while some
 * clusterSize disagrees with the number of mentions assigned to that id ("shares researcherId").
 */
object Assignments {
  val Transformation = "er.cluster-assignment"

  def build(
      mentions: IndexedSeq[MentionView],
      clustering: ClusteringResult,
      accepted: Vector[PairEvaluation],
      clusterDecisions: Map[String, MatchDecision],
      policy: MatchPolicy,
      ctx: RunContext
  ): Vector[ClusterAssignment] = {
    val bestAcceptedConfidence: Map[String, Double] =
      accepted
        .flatMap(e =>
          Vector(e.source.mentionId -> e.confidence, e.target.mentionId -> e.confidence)
        )
        .groupMapReduce(_._1)(_._2)(math.max)
    val orcidMentions: Map[String, Int] =
      mentions
        .flatMap(m => m.ids(IdentifierScheme.Orcid).toVector.map(_ -> m.mentionId))
        .distinct
        .groupMapReduce(_._1)(_ => 1)(_ + _)
    val out = for {
      c <- clustering.clusters
      m <- c.members
    } yield {
      val size = c.members.size.toLong
      val (researcherId, decision, confidence) =
        if (size > 1) {
          clusterDecisions.get(m.mentionId) match {
            case Some(d) => (c.researcherId, Some(d.decisionId), d.confidence)
            case None =>
              if (Decisions.hypothesisId(policy.policyVersion, m.mentionId) != c.researcherId)
                throw new IllegalStateException(
                  s"mention ${m.mentionId} is a non-anchor member of ${c.researcherId} without a decision"
                )
              (
                c.researcherId,
                None,
                bestAcceptedConfidence.getOrElse(
                  m.mentionId,
                  throw new IllegalStateException(
                    s"anchor ${m.mentionId} has no incident accepted pair"
                  )
                )
              )
          }
        } else {
          val id = m.ids(IdentifierScheme.Orcid).toVector.sorted match {
            case Vector(o) if orcidMentions.getOrElse(o, 0) == 1 =>
              StableIds.unsafe(StableIds.orcidResearcherId(o))
            case _ => c.researcherId
          }
          (id, None, 1.0)
        }
      val prov = Provenance
        .create(
          Vector(m.sourceRef),
          ctx.runId,
          Transformation,
          ctx.transformationVersion,
          ctx.codeVersion
        )
        .fold(e => throw new IllegalStateException(e.message), identity)
      ClusterAssignment
        .create(
          m.mentionId,
          researcherId,
          size,
          decision,
          math.min(1.0, math.max(0.0, confidence)),
          policy.policyVersion,
          prov
        )
        .fold(e => throw new IllegalStateException(s"invalid assignment: ${e.message}"), identity)
    }
    val bad = out
      .groupBy(_.researcherId)
      .filter((_, g) => g.exists(_.clusterSize != g.size.toLong))
    if (bad.nonEmpty)
      throw new IllegalStateException(
        "assignments share researcherId with a clusterSize that disagrees with the mentions " +
          "assigned: " + bad.toVector
            .sortBy(_._1)
            .take(5)
            .map((id, g) =>
              s"$id shares researcherId by ${g.size} mentions, clusterSize=" +
                g.map(_.clusterSize).distinct.sorted.mkString("/")
            )
            .mkString("; ")
      )
    out.sortBy(_.mentionId)(using Utf8Order.ordering)
  }
}
