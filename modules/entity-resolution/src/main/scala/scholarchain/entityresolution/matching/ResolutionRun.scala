package scholarchain.entityresolution.matching

import java.io.{BufferedWriter, Closeable}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}

import scholarchain.core.json.Json
import scholarchain.core.model.{
  ClusterAssignment,
  ExactIdentifierConflict,
  IdentifierScheme,
  MatchDecision,
  MatchOutcome,
  MatchPolicy,
  OversizeBlock,
  Provenance
}
import scholarchain.entityresolution.features.{FeatureConfig, MentionView, NameStats}

/** Where a run writes. Implementations must not reorder or filter. */
trait DecisionSink {
  def decision(d: MatchDecision): Unit
  def oversize(b: OversizeBlock): Unit

  /** Audit record for an exact-identifier group over the cap. */
  def overCapGroup(g: ExactGroupOverCap, policyVersion: String, provenance: Provenance): Unit

  /** One per mention seen; written after all decisions. */
  def assignment(a: ClusterAssignment): Unit
}

/** Collects in memory; for tests and small runs. */
final class MemorySink extends DecisionSink {
  val decisions = Vector.newBuilder[MatchDecision]
  val blocks = Vector.newBuilder[OversizeBlock]
  def decision(d: MatchDecision): Unit = decisions += d
  def oversize(b: OversizeBlock): Unit = blocks += b
  val assignments = Vector.newBuilder[ClusterAssignment]
  def assignment(a: ClusterAssignment): Unit = assignments += a
  val overCapGroups = Vector.newBuilder[ujson.Obj]
  def overCapGroup(g: ExactGroupOverCap, policyVersion: String, provenance: Provenance): Unit =
    overCapGroups += ExactGroupOverCap.toJson(g, policyVersion, provenance)
}

/**
 * Writes `decisions.jsonl`, `oversize-blocks.jsonl` and `exact-identifier-groups-over-cap.jsonl`
 * (one JSON record per line).
 */
final class JsonlSink(dir: Path) extends DecisionSink with Closeable {
  Files.createDirectories(dir)
  private val d: BufferedWriter = Files.newBufferedWriter(dir.resolve("decisions.jsonl"), UTF_8)
  private val o: BufferedWriter =
    Files.newBufferedWriter(dir.resolve("oversize-blocks.jsonl"), UTF_8)

  private val g: BufferedWriter =
    Files.newBufferedWriter(dir.resolve("exact-identifier-groups-over-cap.jsonl"), UTF_8)

  private def line[A: upickle.default.ReadWriter](w: BufferedWriter, a: A): Unit = {
    w.write(Json.encode(a).fold(e => throw new IllegalStateException(e.message), identity))
    w.newLine()
  }
  def decision(x: MatchDecision): Unit = line(d, x)
  def oversize(x: OversizeBlock): Unit = line(o, x)
  def overCapGroup(x: ExactGroupOverCap, policyVersion: String, provenance: Provenance): Unit = {
    g.write(ujson.write(ExactGroupOverCap.toJson(x, policyVersion, provenance)))
    g.newLine()
  }
  private val c: BufferedWriter =
    Files.newBufferedWriter(dir.resolve("cluster-assignments.jsonl"), UTF_8)
  def assignment(x: ClusterAssignment): Unit = line(c, x)
  def close(): Unit = { d.close(); o.close(); g.close(); c.close() }
}

final case class RunSummary(
    policyVersion: String,
    policyDigest: String,
    featureSetVersion: String,
    counters: Map[String, Long],
    adjudication: Option[AdjudicationStats],
    clusters: ClusteringResult,
    assignments: Vector[ClusterAssignment] = Vector.empty
)

/**
 * One local, bounded resolution run over mention views: candidates (exact-identifier index, then
 * blocking), evaluation, bounded adjudication, clustering, decisions. Deterministic for a fixed
 * input, policy, run context and adjudication cache. Reads no label.
 */
object ResolutionRun {

  private def key(a: String, b: String): (String, String) = (a, b)

  def run(
      inputMentions: Vector[MentionView],
      j04Conflicts: Vector[ExactIdentifierConflict],
      policy: MatchPolicy,
      cfg: FeatureConfig,
      ctx: RunContext,
      adjudicator: Option[AdjudicationService],
      sink: DecisionSink,
      provenance: Provenance,
      exactGroupCap: Int = 300,
      rules: RuleOptions = RuleOptions.Default
  ): RunSummary = {
    // A mention id listed twice is one mention: keep the first occurrence and count the rest.
    val mentions = {
      val seen = scala.collection.mutable.Set.empty[String]
      inputMentions.filter(m => seen.add(m.mentionId))
    }
    val stats = NameStats.of(mentions)
    val counters = scala.collection.mutable.TreeMap.empty[String, Long]
    def count(k: String, n: Long = 1L): Unit = counters(k) = counters.getOrElse(k, 0L) + n
    count("mentions", mentions.size.toLong)
    // Duplicates keep the first occurrence (unchanged behaviour). A duplicate whose content
    // differs is counted, not fatal: the run stays deterministic and the count is the audit.
    val firstById = mentions.map(m => m.mentionId -> m).toMap
    count(
      "mentions_duplicate_inputs_conflicting",
      inputMentions.count(m => firstById(m.mentionId) != m).toLong
    )
    count("mentions_duplicate_inputs", (inputMentions.size - mentions.size).toLong)

    val (exactPairs, overCap) = Blocking.exactIdentifierPairsAudited(mentions, exactGroupCap)
    count("exact_identifier_groups_over_cap", overCap.size.toLong)
    overCap.foreach(g => sink.overCapGroup(g, policy.policyVersion, provenance))
    val exactSet = exactPairs.map((i, j) => (mentions(i).mentionId, mentions(j).mentionId)).toSet
    val blocking = Blocking.block(mentions, policy, provenance)
    blocking.counters.foreach((k, v) => count(s"blocking.$k", v))
    blocking.oversize.foreach(sink.oversize)
    count("oversize_blocks_written", blocking.oversize.size.toLong)

    val candidates: Iterator[(MentionView, MentionView)] =
      exactPairs.iterator.map((i, j) => (mentions(i), mentions(j))) ++
        blocking.pairs.map(p => (p.a, p.b)).filterNot { (a, b) =>
          val (s, t) = Resolver.ordered(a, b)
          exactSet.contains(key(s.mentionId, t.mentionId))
        }

    val held = Vector.newBuilder[PairEvaluation]
    val accepted = scala.collection.mutable.LinkedHashMap.empty[(String, String), PairEvaluation]
    val cannotLink = Vector.newBuilder[(String, String)]
    val conflictKeys = scala.collection.mutable.Set.empty[(String, String)]
    val unresolvedKeys = Vector.newBuilder[(String, String)]
    val eligibleForAdjudication =
      (e: PairEvaluation) => adjudicator.exists(_.isEligible(e))

    def settle(e: PairEvaluation): Unit = {
      count(s"pair.${e.outcome.wire}.${e.path.wire}")
      val k = key(e.source.mentionId, e.target.mentionId)
      e.outcome match {
        case MatchOutcome.Accepted => accepted(k) = e
        case MatchOutcome.Rejected => cannotLink += k
        case MatchOutcome.Conflict => cannotLink += k; conflictKeys += k
        case MatchOutcome.Unresolved => unresolvedKeys += k
      }
    }

    var pairsEvaluated = 0L
    candidates.foreach { (a, b) =>
      pairsEvaluated += 1
      val e = Resolver.evaluate(a, b, policy, stats, cfg, rules)
      if (eligibleForAdjudication(e)) held += e
      else {
        settle(e)
        if (e.outcome != MatchOutcome.Accepted) sink.decision(Decisions.pair(e, policy, ctx))
      }
    }
    count("pairs_evaluated", pairsEvaluated)

    val heldAll = held.result()
    val (afterAdj, adjStats) = adjudicator match {
      case Some(svc) if heldAll.nonEmpty =>
        val (es, s) = svc.run(heldAll)
        (es, Some(s))
      case _ => (heldAll, adjudicator.map(_ => AdjudicationStats()))
    }
    afterAdj.foreach { e =>
      settle(e)
      if (e.outcome != MatchOutcome.Accepted) sink.decision(Decisions.pair(e, policy, ctx))
    }

    val clustering =
      Clusterer.cluster(mentions, accepted.keys, cannotLink.result(), policy)
    val contradictedIds = clustering.contradicted.flatMap(_.members.map(_.mentionId)).toSet
    val reasonsOf =
      clustering.contradicted.flatMap(c => c.members.map(_.mentionId -> c.reasons)).toMap

    accepted.values.foreach { e =>
      if (contradictedIds.contains(e.source.mentionId)) {
        val d = Decisions.transitiveConflict(e, reasonsOf(e.source.mentionId), policy, ctx)
        sink.decision(d)
        count("pair.CONFLICT.TRANSITIVE_CONTRADICTION")
        count("pair.ACCEPTED_downgraded")
      } else sink.decision(Decisions.pair(e, policy, ctx))
    }
    val assign = clustering.assignment
    val acceptedByCluster = accepted.values.toVector.groupBy(e => assign(e.source.mentionId))
    // A-3: member pairs of a merged cluster with no direct ACCEPTED pair. Each pair is evaluated
    // at most once, so for a member m of a cluster of size n: notEvaluated = (n - 1) - (accepted
    // pairs of m inside the cluster) - (UNRESOLVED pairs of m inside the cluster). A merged
    // cluster holds no REJECTED or CONFLICT pair. Cost O(mentions + evaluated pairs); no cap.
    val chained: Map[String, ChainedPairs] = {
      val mergedId: Map[String, String] = clustering.clusters
        .filter(_.members.size > 1)
        .flatMap(c => c.members.map(_.mentionId -> c.researcherId))
        .toMap
      def inside(keys: Iterable[(String, String)]): Map[String, Int] =
        keys.iterator
          .filter((s, t) => mergedId.get(s).exists(id => mergedId.get(t).contains(id)))
          .flatMap((s, t) => Iterator(s, t))
          .toVector
          .groupMapReduce(identity)(_ => 1)(_ + _)
      val acc = inside(accepted.keys.toSet)
      val unr = inside(unresolvedKeys.result().toSet)
      clustering.clusters
        .filter(_.members.size > 1)
        .flatMap { c =>
          val n = c.members.size
          c.members.map { m =>
            val a = acc.getOrElse(m.mentionId, 0)
            val u = unr.getOrElse(m.mentionId, 0)
            m.mentionId -> ChainedPairs(n - 1 - a - u, u)
          }
        }
        .toMap
    }
    val chainedPairsNotEvaluated = chained.values.map(_.notEvaluated.toLong).sum / 2
    val chainedPairsUnresolved = chained.values.map(_.unresolved.toLong).sum / 2
    count("cluster_member_pairs_not_evaluated", chainedPairsNotEvaluated)
    count("cluster_member_pairs_unresolved", chainedPairsUnresolved)
    count("mentions_chained_in_merged_clusters", chained.values.count(_.isChained).toLong)
    count(
      "clusters_merged_chained",
      clustering.clusters
        .filter(_.members.size > 1)
        .count(_.members.exists(m => chained(m.mentionId).isChained))
        .toLong
    )
    count("clusters_orcid_disputed", clustering.clusters.count(_.disputedOrcid.isDefined).toLong)
    val clusterDecisions = scala.collection.mutable.Map.empty[String, MatchDecision]
    clustering.clusters.filter(_.members.size > 1).foreach { c =>
      Decisions
        .clusterAssignments(
          c,
          acceptedByCluster.getOrElse(c.researcherId, Vector.empty),
          policy,
          ctx,
          chained
        )
        .foreach { d =>
          sink.decision(d)
          clusterDecisions(d.sourceRecordId) = d
          count("cluster_assignment_decisions")
        }
    }

    val seenConflictSources = conflictKeys.map(_._1).toSet
    j04Conflicts.foreach { c =>
      Decisions.fromJ04Conflict(c, _ => None, policy, ctx) match {
        case Some(d) if d.targetId.isDefined || !seenConflictSources.contains(d.sourceRecordId) =>
          sink.decision(d)
          count("j04_conflict_decisions")
        case Some(_) => count("j04_conflicts_already_decided_by_pair_rules")
        case None => count("j04_conflicts_not_person_disagreement")
      }
    }
    count("clusters_merged", clustering.clusters.count(_.members.size > 1).toLong)
    count("clusters_singleton", clustering.singletons.toLong)
    count("components_contradicted", clustering.contradicted.size.toLong)
    count(
      "mentions_in_merged_clusters",
      clustering.clusters.filter(_.members.size > 1).map(_.members.size).sum.toLong
    )
    val assignments = Assignments.build(
      mentions,
      clustering,
      accepted.values.toVector,
      clusterDecisions.toMap,
      policy,
      ctx
    )
    assignments.foreach(sink.assignment)
    count("assignments_emitted", assignments.size.toLong)
    count("assignments_with_decision", assignments.count(_.decisionId.isDefined).toLong)
    count(
      "assignments_without_decision_singleton",
      assignments.count(a => a.decisionId.isEmpty && a.clusterSize == 1L).toLong
    )
    count(
      "assignments_without_decision_anchor",
      assignments.count(a => a.decisionId.isEmpty && a.clusterSize >= 2L).toLong
    )
    count(
      "assignments_orcid_identity",
      assignments.count(_.researcherId.startsWith("orcid:")).toLong
    )
    // A-2 audit: ORCID values whose asserting mentions ended under two or more identities (merged
    // clusters with a disputed ORCID and one-mention identities that share an ORCID).
    val researcherOf = assignments.map(a => a.mentionId -> a.researcherId).toMap
    count(
      "orcids_split_across_identities",
      mentions
        .flatMap(m => m.ids(IdentifierScheme.Orcid).toVector.map(_ -> researcherOf(m.mentionId)))
        .groupMap(_._1)(_._2)
        .count(_._2.distinct.size > 1)
        .toLong
    )
    count("mentions_distinct", mentions.map(_.mentionId).distinct.size.toLong)
    if (
      assignments.size.toLong != counters("mentions_distinct") ||
      assignments.map(_.mentionId).toSet != mentions.map(_.mentionId).toSet ||
      counters("assignments_with_decision") != counters.getOrElse(
        "cluster_assignment_decisions",
        0L
      )
    )
      throw new IllegalStateException(
        s"cluster-assignment invariant failed: mentions=${counters("mentions")}, " +
          s"distinct=${counters("mentions_distinct")}, assignments=${assignments.size}, " +
          s"withDecision=${counters("assignments_with_decision")}, " +
          s"clusterDecisions=${counters.getOrElse("cluster_assignment_decisions", 0L)}"
      )
    RunSummary(
      policy.policyVersion,
      PolicyStore.digest(policy),
      cfg.featureSetVersion,
      counters.toMap,
      adjStats,
      clustering,
      assignments
    )
  }
}
