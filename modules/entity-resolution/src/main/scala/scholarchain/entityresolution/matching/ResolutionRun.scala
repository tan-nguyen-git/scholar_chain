package scholarchain.entityresolution.matching

import java.io.{BufferedWriter, Closeable}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}

import scholarchain.core.json.Json
import scholarchain.core.model.{
  ExactIdentifierConflict,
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
}

/** Collects in memory; for tests and small runs. */
final class MemorySink extends DecisionSink {
  val decisions = Vector.newBuilder[MatchDecision]
  val blocks = Vector.newBuilder[OversizeBlock]
  def decision(d: MatchDecision): Unit = decisions += d
  def oversize(b: OversizeBlock): Unit = blocks += b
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
  def close(): Unit = { d.close(); o.close(); g.close() }
}

final case class RunSummary(
    policyVersion: String,
    policyDigest: String,
    featureSetVersion: String,
    counters: Map[String, Long],
    adjudication: Option[AdjudicationStats],
    clusters: ClusteringResult
)

/**
 * One local, bounded resolution run over mention views: candidates (exact-identifier index, then
 * blocking), evaluation, bounded adjudication, clustering, decisions. Deterministic for a fixed
 * input, policy, run context and adjudication cache. Reads no label.
 */
object ResolutionRun {

  private def key(a: String, b: String): (String, String) = (a, b)

  def run(
      mentions: Vector[MentionView],
      j04Conflicts: Vector[ExactIdentifierConflict],
      policy: MatchPolicy,
      cfg: FeatureConfig,
      ctx: RunContext,
      adjudicator: Option[AdjudicationService],
      sink: DecisionSink,
      provenance: Provenance,
      exactGroupCap: Int = 300
  ): RunSummary = {
    val stats = NameStats.of(mentions)
    val counters = scala.collection.mutable.TreeMap.empty[String, Long]
    def count(k: String, n: Long = 1L): Unit = counters(k) = counters.getOrElse(k, 0L) + n
    count("mentions", mentions.size.toLong)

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
    val eligibleForAdjudication =
      (e: PairEvaluation) => adjudicator.exists(_.isEligible(e))

    def settle(e: PairEvaluation): Unit = {
      count(s"pair.${e.outcome.wire}.${e.path.wire}")
      val k = key(e.source.mentionId, e.target.mentionId)
      e.outcome match {
        case MatchOutcome.Accepted => accepted(k) = e
        case MatchOutcome.Rejected => cannotLink += k
        case MatchOutcome.Conflict => cannotLink += k; conflictKeys += k
        case MatchOutcome.Unresolved => ()
      }
    }

    var pairsEvaluated = 0L
    candidates.foreach { (a, b) =>
      pairsEvaluated += 1
      val e = Resolver.evaluate(a, b, policy, stats, cfg)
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
    clustering.clusters.filter(_.members.size > 1).foreach { c =>
      Decisions
        .clusterAssignments(
          c,
          acceptedByCluster.getOrElse(c.researcherId, Vector.empty),
          policy,
          ctx
        )
        .foreach { d =>
          sink.decision(d)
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
    RunSummary(
      policy.policyVersion,
      PolicyStore.digest(policy),
      cfg.featureSetVersion,
      counters.toMap,
      adjStats,
      clustering
    )
  }
}
