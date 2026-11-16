package scholarchain.entityresolution.matching

import scholarchain.core.ids.{ExactIdentifiers, StableIds}
import scholarchain.core.json.Utf8Order
import scholarchain.core.model.{
  ConflictKind,
  ExactIdentifierConflict,
  IdentifierOwnerKind,
  IdentifierScheme,
  LinkKind,
  MatchDecision,
  MatchMethod,
  MatchOutcome,
  MatchPolicy,
  Provenance,
  SourceRef
}
import scholarchain.entityresolution.features.MentionView

/** Run-level inputs of decision building. `decidedAt` is an ISO-8601 UTC instant. */
final case class RunContext(
    runId: String,
    decidedAt: String,
    transformationVersion: String,
    codeVersion: Option[String]
)

/**
 * A researcher identity formed from mentions linked by ACCEPTED pairs.
 *
 * `disputedOrcid` is set on a merged cluster whose members assert exactly one ORCID that is ALSO
 * asserted by a mention outside the cluster (A-2). Such a cluster does not take `orcid:<iD>`; its
 * id is the hypothesis id of its smallest mention, and its CLUSTER_ASSIGNMENT decisions carry the
 * reason code [[Clusterer.OrcidDisputedReason]]. Module-local field, not a core record.
 */
final case class ResearcherCluster(
    researcherId: String,
    members: Vector[MentionView],
    disputedOrcid: Option[String] = None
)

/**
 * Per member of a merged cluster: how many other members it is joined to WITHOUT its own ACCEPTED
 * pair (A-3, single-link chaining). `notEvaluated`: pairs never evaluated (no shared block, no
 * shared identifier). `unresolved`: pairs evaluated UNRESOLVED. A merged cluster contains no
 * REJECTED or CONFLICT pair (the Clusterer would have reported it as contradicted).
 */
final case class ChainedPairs(notEvaluated: Int, unresolved: Int) {
  def isChained: Boolean = notEvaluated > 0 || unresolved > 0
}

/** A connected set of ACCEPTED pairs that contradicts other evidence; it is not merged. */
final case class ContradictedComponent(members: Vector[MentionView], reasons: Vector[String])

final case class ClusteringResult(
    clusters: Vector[ResearcherCluster],
    contradicted: Vector[ContradictedComponent],
    singletons: Int
) {
  def assignment: Map[String, String] =
    clusters.flatMap(c => c.members.map(_.mentionId -> c.researcherId)).toMap
}

/**
 * Builds core MatchDecisions from pair evaluations and clusters.
 *
 * Because a core MatchDecision links a mention to a RESEARCHER, a pair decision for mentions (s, t)
 * targets the hypothesis researcher of `t`: the ID that `t` would have as a one-mention identity
 * (`hypothesisId`). ACCEPTED there means "s is the researcher that t is". Cluster decisions then
 * link each member of a merged cluster to the cluster's researcher ID.
 */
object Decisions {
  val Transformation = "er.resolve-researcher"

  /** The researcher ID a mention has as a one-mention identity under `policyVersion`. */
  def hypothesisId(policyVersion: String, mentionId: String): String =
    StableIds.unsafe(StableIds.scholarChainResearcherId(policyVersion, mentionId))

  private def provenance(refs: Seq[SourceRef], ctx: RunContext, tx: String): Provenance =
    Provenance
      .create(
        refs.distinct.sorted(using SourceRef.ordering).toVector,
        ctx.runId,
        tx,
        ctx.transformationVersion,
        ctx.codeVersion
      )
      .fold(e => throw new IllegalStateException(e.message), identity)

  private def make(
      source: String,
      target: Option[String],
      competing: Vector[String],
      method: MatchMethod,
      features: Map[String, Double],
      rules: Vector[String],
      model: Option[String],
      prompt: Option[String],
      confidence: Double,
      outcome: MatchOutcome,
      reasons: Vector[String],
      policy: MatchPolicy,
      ctx: RunContext,
      prov: Provenance
  ): MatchDecision =
    MatchDecision
      .create(
        LinkKind.MentionToResearcher,
        source,
        target,
        competing,
        method,
        features,
        rules.distinct,
        model,
        prompt,
        math.min(1.0, math.max(0.0, confidence)),
        outcome,
        reasons.distinct,
        ctx.decidedAt,
        ctx.runId,
        policy.policyVersion,
        prov
      )
      .fold(e => throw new IllegalStateException(s"invalid decision: ${e.message}"), identity)

  /** One decision for one evaluated pair. */
  def pair(e: PairEvaluation, policy: MatchPolicy, ctx: RunContext): MatchDecision =
    make(
      e.source.mentionId,
      Some(hypothesisId(policy.policyVersion, e.target.mentionId)),
      Vector.empty,
      e.method,
      e.features,
      e.rulesFired,
      e.modelVersion,
      e.promptVersion,
      e.confidence,
      e.outcome,
      e.reasonCodes :+ "PAIR_EVIDENCE",
      policy,
      ctx,
      provenance(Seq(e.source.sourceRef, e.target.sourceRef), ctx, Transformation)
    )

  private val methodRank: Map[MatchMethod, Int] = Map(
    MatchMethod.ExactIdentifier -> 4,
    MatchMethod.ExactBibliographic -> 3,
    MatchMethod.LlmAdjudication -> 2,
    MatchMethod.Probabilistic -> 1
  )

  /**
   * One ACCEPTED decision per member of a merged cluster, linking it to the cluster's researcher
   * ID. Its evidence is the strongest ACCEPTED pair that touches the member (highest method rank,
   * then confidence); `cluster_size` is added to the features. The anchor member (the one whose
   * hypothesis ID is the cluster ID) gets no decision.
   *
   * Made explicit, never silent (outcome unchanged, ACCEPTED):
   *   - A-3: a member joined to some other member without a direct ACCEPTED pair (see
   *     [[ChainedPairs]]) gets reason code `CLUSTER_CHAINED_PAIR_NOT_EVALUATED` with feature
   *     `cluster_pairs_not_evaluated`, and/or `CLUSTER_CHAINED_PAIR_UNRESOLVED` with feature
   *     `cluster_pairs_unresolved` (the per-member pair counts). Of any such pair at most one side
   *     is the anchor, so every such pair is visible in at least one decision. The confidence is
   *     still the strongest incident pair; it says nothing about the chained pairs.
   *   - A-2: a cluster with `disputedOrcid` adds reason code `CLUSTER_ORCID_DISPUTED`.
   */
  def clusterAssignments(
      cluster: ResearcherCluster,
      accepted: Vector[PairEvaluation],
      policy: MatchPolicy,
      ctx: RunContext,
      chained: Map[String, ChainedPairs] = Map.empty
  ): Vector[MatchDecision] = {
    val ids = cluster.members.map(_.mentionId).toSet
    cluster.members.sortBy(_.mentionId)(using Utf8Order.ordering).flatMap { m =>
      if (hypothesisId(policy.policyVersion, m.mentionId) == cluster.researcherId) None
      else {
        val incident = accepted.filter(e =>
          ids.contains(e.source.mentionId) &&
            (e.source.mentionId == m.mentionId || e.target.mentionId == m.mentionId)
        )
        incident
          .sortBy(e => (-methodRank(e.method), -e.confidence, e.candidateId))
          .headOption
          .map { best =>
            val chain = chained.getOrElse(m.mentionId, ChainedPairs(0, 0))
            val chainFeatures =
              (if (chain.notEvaluated > 0)
                 Map("cluster_pairs_not_evaluated" -> chain.notEvaluated.toDouble)
               else Map.empty) ++
                (if (chain.unresolved > 0)
                   Map("cluster_pairs_unresolved" -> chain.unresolved.toDouble)
                 else Map.empty)
            val extraReasons =
              (if (chain.notEvaluated > 0) Vector(Clusterer.ChainedNotEvaluatedReason)
               else Vector.empty) ++
                (if (chain.unresolved > 0) Vector(Clusterer.ChainedUnresolvedReason)
                 else Vector.empty) ++
                cluster.disputedOrcid.map(_ => Clusterer.OrcidDisputedReason).toVector
            make(
              m.mentionId,
              Some(cluster.researcherId),
              Vector.empty,
              best.method,
              best.features ++ chainFeatures + ("cluster_size" -> cluster.members.size.toDouble),
              best.rulesFired :+ "CLUSTER_CONNECTED_COMPONENT",
              best.modelVersion,
              best.promptVersion,
              best.confidence,
              MatchOutcome.Accepted,
              (best.reasonCodes.filterNot(_ == "PAIR_EVIDENCE") :+ "CLUSTER_ASSIGNMENT") ++
                extraReasons,
              policy,
              ctx,
              provenance(
                cluster.members.map(_.sourceRef),
                ctx,
                Transformation
              )
            )
          }
      }
    }
  }

  /** CONFLICT replacing an ACCEPTED pair whose component contradicts other evidence. */
  def transitiveConflict(
      e: PairEvaluation,
      reasons: Vector[String],
      policy: MatchPolicy,
      ctx: RunContext
  ): MatchDecision =
    make(
      e.source.mentionId,
      Some(hypothesisId(policy.policyVersion, e.target.mentionId)),
      Vector.empty,
      e.method,
      e.features,
      e.rulesFired :+ "TRANSITIVE_CONTRADICTION",
      e.modelVersion,
      e.promptVersion,
      0.0,
      MatchOutcome.Conflict,
      (e.reasonCodes :+ "TRANSITIVE_CONTRADICTION") ++ reasons,
      policy,
      ctx,
      provenance(Seq(e.source.sourceRef, e.target.sourceRef), ctx, Transformation)
    )

  /**
   * A CONFLICT decision from a J04 conflict whose owners are author mentions. Returns None for
   * conflicts that are not a disagreement about a person: work-owner conflicts (work resolution is
   * out of scope) and SAME_SOURCE_DUPLICATE_KEY on mentions (one source repeating a person
   * identifier across that person's works is normal; name compatibility is checked by the pair
   * rules).
   */
  def fromJ04Conflict(
      c: ExactIdentifierConflict,
      refs: String => Option[SourceRef],
      policy: MatchPolicy,
      ctx: RunContext
  ): Option[MatchDecision] =
    if (c.ownerKind != IdentifierOwnerKind.AuthorMention) None
    else
      c.conflictKind match {
        case ConflictKind.SameSourceDuplicateKey => None
        case ConflictKind.OwnerMultipleValues =>
          val owner = c.ownerIds.head
          val competing = c.indexKeys.map(k => competingId(policy, k)).distinct.sorted
          Some(
            make(
              owner,
              None,
              competing.toVector,
              MatchMethod.ExactIdentifier,
              Map.empty,
              Vector("J04_OWNER_MULTIPLE_VALUES"),
              None,
              None,
              0.0,
              MatchOutcome.Conflict,
              Vector("OWNER_MULTIPLE_VALUES", "ID_DISAGREEMENT"),
              policy,
              ctx,
              provenance(
                c.provenance.sources ++ refs(owner).toVector,
                ctx,
                "er.j04-conflict"
              )
            )
          )
        case ConflictKind.CrossSchemeDisagreement =>
          val owners = c.ownerIds
          val src = owners.head
          val others = owners.tail.map(o => hypothesisId(policy.policyVersion, o))
          Some(
            make(
              src,
              others.headOption,
              others.drop(1),
              MatchMethod.ExactIdentifier,
              Map.empty,
              Vector("J04_CROSS_SCHEME_DISAGREEMENT"),
              None,
              None,
              0.0,
              MatchOutcome.Conflict,
              Vector("CROSS_SCHEME_DISAGREEMENT", "ID_DISAGREEMENT"),
              policy,
              ctx,
              provenance(c.provenance.sources, ctx, "er.j04-conflict")
            )
          )
      }

  /** Researcher-shaped ID standing for one identifier value in a conflict. */
  def competingId(policy: MatchPolicy, indexKey: String): String =
    ExactIdentifiers.parseKey(indexKey) match {
      case Right((IdentifierScheme.Orcid, v)) => StableIds.unsafe(StableIds.orcidResearcherId(v))
      case _ => hypothesisId(policy.policyVersion, indexKey)
    }
}

/** Union-find clustering of ACCEPTED pairs with explicit contradiction checks. */
object Clusterer {

  /** Reason code on CLUSTER_ASSIGNMENT decisions of a cluster whose ORCID is disputed (A-2). */
  val OrcidDisputedReason = "CLUSTER_ORCID_DISPUTED"

  /** Reason code: the member shares the cluster with a mention it was never compared to (A-3). */
  val ChainedNotEvaluatedReason = "CLUSTER_CHAINED_PAIR_NOT_EVALUATED"

  /** Reason code: the member shares the cluster with a mention its pair was UNRESOLVED with. */
  val ChainedUnresolvedReason = "CLUSTER_CHAINED_PAIR_UNRESOLVED"

  /** Cannot-link pairs indexed once by mention, in both directions (performance only). */
  def indexCannotLinks(pairs: Iterable[(String, String)]): Map[String, Set[String]] =
    pairs.iterator
      .flatMap((a, b) => Iterator((a, b), (b, a)))
      .toVector
      .groupMap(_._1)(_._2)
      .view
      .mapValues(_.toSet)
      .toMap

  /**
   * True when some cannot-link pair has both mentions in `ids`. Same result as scanning every pair,
   * but costs the size of the component, not the size of the whole cannot-link set.
   */
  def hasCannotLinkInside(ids: Set[String], index: Map[String, Set[String]]): Boolean =
    ids.exists(m => index.get(m).exists(partners => partners.exists(ids.contains)))

  /**
   * Merges mentions connected by ACCEPTED pairs. A connected component is NOT merged, and is
   * reported as contradicted, when it contains (a) a pair evaluated REJECTED or CONFLICT, (b) two
   * mentions asserting different ORCIDs, or (c) two mentions of one work. Every mention of a
   * contradicted component stays its own identity.
   *
   * A merged cluster's ID is `orcid:<iD>` when its members assert exactly one ORCID AND no mention
   * outside the cluster asserts that ORCID (A-2). When a mention outside the cluster (in another
   * merged cluster, a contradicted component, or a singleton) also asserts it, the ORCID is
   * disputed: the cluster takes the hypothesis ID of its smallest mention ID, keeps its members,
   * and records `disputedOrcid`. Otherwise the ID is the hypothesis ID of its smallest mention ID.
   * So no two identities share an `orcid:` id and a disputed ORCID never aborts the run.
   */
  def cluster(
      mentions: IndexedSeq[MentionView],
      accepted: Iterable[(String, String)],
      cannotLink: Iterable[(String, String)],
      policy: MatchPolicy
  ): ClusteringResult = {
    val index = mentions.map(_.mentionId).zipWithIndex.toMap
    val parent = Array.tabulate(mentions.size)(identity)
    def find(x: Int): Int = {
      var r = x
      while (parent(r) != r) r = parent(r)
      var c = x
      while (parent(c) != r) { val n = parent(c); parent(c) = r; c = n }
      r
    }
    accepted.foreach { (x, y) =>
      val (a, b) = (find(index(x)), find(index(y)))
      if (a != b) parent(math.max(a, b)) = math.min(a, b)
    }
    val comps = mentions.indices.groupBy(find).values.map(_.sorted.toVector).toVector
    val cannot = Clusterer.indexCannotLinks(cannotLink)
    // Every distinct mention asserting each ORCID, over the whole run (A-2).
    val orcidHolders: Map[String, Set[String]] =
      mentions
        .flatMap(m => m.ids(IdentifierScheme.Orcid).toVector.map(_ -> m.mentionId))
        .groupMap(_._1)(_._2)
        .view
        .mapValues(_.toSet)
        .toMap

    val results = comps.sortBy(_.head).map { idx =>
      val ms = idx.map(mentions(_)).sortBy(_.mentionId)(using Utf8Order.ordering)
      if (ms.size == 1) Left(ms.head)
      else {
        val ids = ms.map(_.mentionId).toSet
        val orcids = ms.flatMap(_.ids(IdentifierScheme.Orcid)).distinct
        val reasons = Vector(
          if (Clusterer.hasCannotLinkInside(ids, cannot))
            Some("REJECTED_OR_CONFLICT_PAIR_INSIDE")
          else None,
          if (orcids.size >= 2) Some("DIFFERENT_ORCIDS_INSIDE") else None,
          if (ms.map(_.workId).distinct.size < ms.size) Some("SAME_WORK_INSIDE") else None
        ).flatten
        if (reasons.nonEmpty) Right(Left(ContradictedComponent(ms, reasons)))
        else {
          val hypothesis = Decisions.hypothesisId(policy.policyVersion, ms.head.mentionId)
          val cluster = orcids match {
            case Vector(o) if orcidHolders.getOrElse(o, Set.empty).subsetOf(ids) =>
              ResearcherCluster(StableIds.unsafe(StableIds.orcidResearcherId(o)), ms)
            case Vector(o) => ResearcherCluster(hypothesis, ms, disputedOrcid = Some(o))
            case _ => ResearcherCluster(hypothesis, ms)
          }
          Right(Right(cluster))
        }
      }
    }
    val merged = results.collect { case Right(Right(c)) => c }
    val contradicted = results.collect { case Right(Left(c)) => c }
    val singles = results.collect { case Left(m) => m }
    val singletonClusters = (singles ++ contradicted.flatMap(_.members)).map(m =>
      ResearcherCluster(Decisions.hypothesisId(policy.policyVersion, m.mentionId), Vector(m))
    )
    ClusteringResult(
      (merged ++ singletonClusters).sortBy(_.researcherId)(using Utf8Order.ordering),
      contradicted,
      singletonClusters.size
    )
  }
}
