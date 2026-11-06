package scholarchain.spark

import scala.util.chaining.*
import scala.util.control.NonFatal

import org.apache.spark.sql.{DataFrame, Row, SparkSession}
import org.apache.spark.sql.functions.*
import org.apache.spark.storage.StorageLevel

import scholarchain.spark.Lineage.cutLineage

import scholarchain.core.ids.StableIds
import scholarchain.core.json.Utf8Order
import scholarchain.core.model.{
  AlgorithmSpec,
  BridgeMeasure,
  CommunityMembership,
  CommunitySummary,
  CrossCommunityEdge,
  SourceRef
}
import scholarchain.core.validation.Validation
import upickle.default.writeJs

/** Job 6 and 7 frames. `members` is `(windowId, researcherId, smallest)`, persisted. */
final case class CommunityResult(
    members: DataFrame,
    memberships: RecordRows.Built,
    summaries: RecordRows.Built,
    cross: RecordRows.Built,
    iterations: Int,
    converged: Boolean
)

/**
 * Job 6: communities by seeded semi-synchronous label propagation, on DataFrames, all windows at
 * once.
 *
 * Method. Every researcher with at least one coauthor starts with its own id as label. Each
 * researcher is put in one of two update classes by `pmod(hash(seed, researcherId), 2)`. Round r
 * updates only the researchers of class `r mod 2`: such a researcher takes the label with the
 * largest total vote, where every neighbour votes for its label with the weight of the edge (the
 * sum of `jointPublicationCount`) and the researcher votes for its own label with weight 1 (a lazy
 * self-vote). Ties go to the smallest label. Without the self-vote two adjacent researchers of one
 * update class swap labels forever (observed on a single coauthor edge); with it, the larger of two
 * tied labels yields. The run stops when both classes make a round without a change (`converged =
 * true`) or at `maxIterations` (`converged = false`, reported as an invariant failure). Researchers
 * without a coauthor are communities of one. The community is named by its smallest member
 * ([[StableIds.communityId]] with the algorithm, version and seed).
 *
 * Operational notes:
 *   - Input: edges `(windowId, a, b, wt, edgeId)` from COAUTHOR_EDGES. Output tables:
 *     COMMUNITY_MEMBERSHIPS, COMMUNITY_SUMMARIES, CROSS_COMMUNITY_EDGES (all per window).
 *   - Per round: one join of the directed weighted edge table with the current labels (key
 *     `(windowId, v)`), two aggregations (`(windowId, u, label)` then `(windowId, u)`), one left
 *     join back; 4 shuffles. The directed edge table is persisted once; the lineage is cut each
 *     round with `Lineage.cut` (eager `Dataset.checkpoint`, then rebuilt from the checkpointed
 *     RDD).
 *   - Determinism: no random numbers. The only seed use is the update-class hash, so equal input
 *     and seed give equal output (also across partition counts, since all choices are by value).
 *   - Skew: a hub's neighbour tally is one group of at most its degree rows.
 *   - Driver: one count of changed labels per round.
 */
object Communities {
  val AlgorithmName = "label-propagation-semi-synchronous"
  val AlgorithmVersion = "v1"
  val TransformationId = "spark.communities"

  /**
   * Oscillation damping: a researcher that has changed label this many times stops changing. Two
   * adjacent researchers of one update class can still chase each other's labels (observed on the
   * DBLP 1k cohort: no convergence in 100 rounds without damping); the cap bounds the total number
   * of label changes, so the run terminates. The number of frozen researchers is reported as
   * `COMMUNITY_DAMPED_RESEARCHERS`.
   */
  val MaxMoves = 8

  /**
   * Largest share of researcher-windows that damping may freeze before the run reports the
   * invariant failure `COMMUNITY_DAMPING_EXCEEDS_THRESHOLD`. The real 1k runs froze 2.8 % and 4.1
   * %; 10 % is well above that and means that a tenth of the communities is not at a
   * label-propagation fixed point. A run with some damping and below the threshold is reported as
   * "converged-with-damping" (counter `COMMUNITY_CONVERGED_WITH_DAMPING`, algorithm parameter
   * `convergence`).
   */
  val MaxDampedFraction = 0.10

  /**
   * True when `damped` frozen researchers are more than [[MaxDampedFraction]] of
   * `researcherWindows`, the number of (window, researcher) rows the run computed. A run of zero
   * researcher-windows never exceeds the threshold (there is nothing to freeze).
   */
  def dampingExceedsThreshold(damped: Long, researcherWindows: Long): Boolean =
    researcherWindows > 0L && damped.toDouble > MaxDampedFraction * researcherWindows.toDouble

  def spec(cfg: AnalyticsConfig, damped: Long = 0L): AlgorithmSpec = AlgorithmSpec(
    AlgorithmName,
    AlgorithmVersion,
    Map(
      "maxIterations" -> cfg.maxIterations.toString,
      "updateClasses" -> "2 (pmod(hash(seed, researcherId), 2)), alternating by round",
      "selfVote" -> "1",
      "weight" -> "jointPublicationCount",
      "tieBreak" -> "smallest label",
      "stop" -> "two consecutive rounds without a change",
      "damping" -> s"a researcher stops changing label after $MaxMoves changes",
      "dampedResearchers" -> damped.toString,
      "convergence" -> (if (damped > 0L) "converged-with-damping" else "converged"),
      "dampingThreshold" -> s"invariant failure above ${(MaxDampedFraction * 100).toInt} % of researcher-windows"
    ),
    Some(cfg.seed),
    deterministic = true,
    None,
    Vector(
      "Label propagation finds A partition, not THE partition: another seed (other update " +
        "classes) can give different communities on the same graph.",
      "Communities are conditional on the edge table of one window; a coauthor pair Hadoop did " +
        "not emit does not connect researchers.",
      "A researcher that changed label more than the damping cap is frozen (counted as " +
        "COMMUNITY_DAMPED_RESEARCHERS); its community may not be locally optimal.",
      "Small or sparse windows give many tiny communities; a community is not a research group " +
        "and is not tracked across windows.",
      "Conditional on the unvalidated identity policy " + cfg.identityPolicyVersion + "."
    )
  )

  /** `edges`: `(windowId, a, b, wt)`; `nodes`: `(windowId, researcherId)`. */
  def labels(
      nodes: DataFrame,
      edges: DataFrame,
      seed: Long,
      maxIterations: Int,
      track: DataFrame => DataFrame = identity
  ): IterativeResult = {
    val dir = track(
      edges
        .select(col("windowId"), col("a").as("u"), col("b").as("v"), col("wt"))
        .union(edges.select(col("windowId"), col("b").as("u"), col("a").as("v"), col("wt")))
        .persist(StorageLevel.MEMORY_AND_DISK)
    )
    val active = dir.select(col("windowId"), col("u").as("researcherId")).distinct()
    var cur = active.withColumn("label", col("researcherId")).withColumn("nm", lit(0))
    var streak = 0
    var round = 0
    while (streak < 2 && round < maxIterations) {
      val parity = round % 2
      val neighbourVotes = dir
        .join(
          cur.select(col("windowId"), col("researcherId").as("v"), col("label").as("lv")),
          Seq("windowId", "v")
        )
        .select(col("windowId"), col("u"), col("lv"), col("wt").as("s"))
      val selfVotes = cur.select(
        col("windowId"),
        col("researcherId").as("u"),
        col("label").as("lv"),
        lit(1L).as("s")
      )
      val best = neighbourVotes
        .unionByName(selfVotes)
        .groupBy("windowId", "u", "lv")
        .agg(sum("s").as("s"))
        .groupBy("windowId", "u")
        .agg(min_by(col("lv"), struct((-col("s")).as("ns"), col("lv"))).as("bestL"))
        .select(col("windowId"), col("u").as("researcherId"), col("bestL"))
      val moves = pmod(hash(lit(seed), col("researcherId")), lit(2)) === lit(parity) &&
        col("bestL").isNotNull && col("bestL") =!= col("label") && col("nm") < lit(MaxMoves)
      val next = cur
        .join(best, Seq("windowId", "researcherId"), "left")
        .select(
          col("windowId"),
          col("researcherId"),
          when(moves, col("bestL")).otherwise(col("label")).as("label"),
          (col("nm") + when(moves, lit(1)).otherwise(lit(0))).as("nm"),
          moves.as("chg")
        )
        .cutLineage()
      val changed = next.filter(col("chg")).count()
      streak = if (changed == 0L) streak + 1 else 0
      cur = next.select("windowId", "researcherId", "label", "nm")
      round += 1
    }
    val damped = cur.filter(col("nm") >= lit(MaxMoves)).count()
    val isolated = nodes
      .join(active, Seq("windowId", "researcherId"), "left_anti")
      .withColumn("label", col("researcherId"))
    val all = cur
      .select("windowId", "researcherId", "label")
      .unionByName(isolated)
      .persist(StorageLevel.MEMORY_AND_DISK)
    dir.unpersist(blocking = false)
    IterativeResult(all, round, streak >= 2, damped)
  }

  private def cid(cfg: AnalyticsConfig, windowId: String, smallest: String): String =
    StableIds.unsafe(
      StableIds.communityId(
        windowId,
        cfg.graphPolicyVersion,
        AlgorithmName,
        AlgorithmVersion,
        Some(cfg.seed),
        smallest
      )
    )

  /**
   * Membership, summary and cross-community tables.
   *
   * @param labels
   *   `(windowId, researcherId, label)` from [[labels]]
   * @param edges
   *   `(windowId, a, b, wt, edgeId)`
   */
  def records(
      spark: SparkSession,
      ctx: RunContext,
      labels: IterativeResult,
      edges: DataFrame,
      windows: DataFrame,
      sources: Vector[SourceRef]
  ): CommunityResult = {
    val cfg = ctx.config
    val spec0 = spec(cfg, labels.damped)
    val runId = cfg.runId
    val code = cfg.codeVersion
    val identity = cfg.identityPolicyVersion
    val graph = cfg.graphPolicyVersion
    val comm = labels.result
      .groupBy("windowId", "label")
      .agg(min("researcherId").as("smallest"), count(lit(1)).as("size"))
    val members = labels.result
      .join(comm.select("windowId", "label", "smallest"), Seq("windowId", "label"))
      .select("windowId", "researcherId", "smallest")
      .persist(StorageLevel.MEMORY_AND_DISK)

    def prov = Prov.of(sources, runId, TransformationId, code)

    val membershipIn = members.join(broadcast(windows), "windowId")
    val memberships =
      RecordRows.build(spark, membershipIn, Schemas.communityMembership, Some("windowId")) { row =>
        try {
          val w = row.getAs[String]("windowId")
          val rec = CommunityMembership(
            CommunityMembership.family.current,
            row.getAs[String]("researcherId"),
            cid(cfg, w, row.getAs[String]("smallest")),
            w,
            row.getAs[Int]("startYear"),
            row.getAs[Int]("endYear"),
            identity,
            graph,
            AlgorithmName,
            AlgorithmVersion,
            prov
          )
          Validation.validate(rec).left.map(_.message).map(r => writeJs(r))
        } catch { case NonFatal(e) => Left(Option(e.getMessage).getOrElse(e.toString)) }
      }

    val ma = members.select(
      col("windowId"),
      col("researcherId").as("a"),
      col("smallest").as("ca")
    )
    val mb = members.select(
      col("windowId"),
      col("researcherId").as("b"),
      col("smallest").as("cb")
    )
    val e2 = edges
      .join(ma, Seq("windowId", "a"))
      .join(mb, Seq("windowId", "b"))
      .persist(StorageLevel.MEMORY_AND_DISK)
      .pipe(ctx.track)
    val internal = e2
      .filter(col("ca") === col("cb"))
      .groupBy("windowId", "ca")
      .agg(count(lit(1)).as("ie"), sum("wt").as("iw"))
      .withColumnRenamed("ca", "smallest")
    val crossEnds = e2
      .filter(col("ca") =!= col("cb"))
      .select(col("windowId"), col("ca").as("smallest"), col("wt"))
      .union(
        e2.filter(col("ca") =!= col("cb"))
          .select(col("windowId"), col("cb").as("smallest"), col("wt"))
      )
      .groupBy("windowId", "smallest")
      .agg(count(lit(1)).as("ce"), sum("wt").as("cw"))
    val summaryIn = comm
      .select(col("windowId"), col("smallest"), col("size"))
      .join(internal, Seq("windowId", "smallest"), "left")
      .join(crossEnds, Seq("windowId", "smallest"), "left")
      .join(broadcast(windows), "windowId")
    val summaries =
      RecordRows.build(spark, summaryIn, Schemas.communitySummary, Some("windowId")) { row =>
        try {
          def l(n: String): Long =
            if (row.isNullAt(row.fieldIndex(n))) 0L else row.getAs[Number](n).longValue()
          val w = row.getAs[String]("windowId")
          val rec = CommunitySummary(
            CommunitySummary.family.current,
            cid(cfg, w, row.getAs[String]("smallest")),
            w,
            row.getAs[Int]("startYear"),
            row.getAs[Int]("endYear"),
            identity,
            graph,
            l("size"),
            row.getAs[String]("smallest"),
            l("ie"),
            l("iw"),
            l("ce"),
            l("cw"),
            spec0,
            prov
          )
          Validation.validate(rec).left.map(_.message).map(r => writeJs(r))
        } catch { case NonFatal(e) => Left(Option(e.getMessage).getOrElse(e.toString)) }
      }

    val crossIn = e2
      .filter(col("ca") =!= col("cb"))
      .select(
        col("windowId"),
        least(col("ca"), col("cb")).as("x"),
        greatest(col("ca"), col("cb")).as("y"),
        col("wt"),
        col("edgeId"),
        when(col("ca") < col("cb"), col("a")).otherwise(col("b")).as("xRes"),
        when(col("ca") < col("cb"), col("b")).otherwise(col("a")).as("yRes")
      )
      .groupBy("windowId", "x", "y")
      .agg(
        count(lit(1)).as("n"),
        sum("wt").as("wt"),
        countDistinct("xRes").as("bx"),
        countDistinct("yRes").as("by"),
        sort_array(collect_list("edgeId")).as("edgeIds")
      )
      .join(broadcast(windows), "windowId")
    val cross =
      RecordRows.build(spark, crossIn, Schemas.crossCommunityEdge, Some("windowId")) { row =>
        try {
          val w = row.getAs[String]("windowId")
          val ix = cid(cfg, w, row.getAs[String]("x"))
          val iy = cid(cfg, w, row.getAs[String]("y"))
          val bx = row.getAs[Long]("bx")
          val by = row.getAs[Long]("by")
          val (ca, cb, ba, bb) =
            if (Utf8Order.compare(ix, iy) < 0) (ix, iy, bx, by) else (iy, ix, by, bx)
          val rec = CrossCommunityEdge(
            CrossCommunityEdge.family.current,
            ca,
            cb,
            w,
            row.getAs[Int]("startYear"),
            row.getAs[Int]("endYear"),
            identity,
            graph,
            row.getAs[Long]("n"),
            row.getAs[Long]("wt"),
            ba,
            bb,
            row.getSeq[String](row.fieldIndex("edgeIds")).toVector,
            None,
            prov
          )
          Validation.validate(rec).left.map(_.message).map(r => writeJs(r))
        } catch { case NonFatal(e) => Left(Option(e.getMessage).getOrElse(e.toString)) }
      }
    CommunityResult(
      members,
      memberships,
      summaries,
      cross,
      labels.iterations,
      labels.converged
    )
  }
}

/**
 * Job 7: bridge measures per researcher and window, from the edge table and one community
 * assignment.
 *
 * Definitions (see core `BridgeMeasure`): with `k_s` the number of coauthors of researcher r in
 * community s and `degree = sum k_s` (distinct coauthors in the edge table):
 *   - `crossCommunityDegree` = coauthors outside r's own community;
 *   - `distinctCommunitiesConnected` = number of other communities among them;
 *   - `participationCoefficient` = 1 - sum_s (k_s / degree)^2, 0 for degree 0.
 * Betweenness is NOT computed (`approximateBetweenness` is absent): an unbiased sampled betweenness
 * needs a Brandes accumulation per sampled source, which this step does not budget.
 *
 * Limitations (also in the record's `AlgorithmSpec`): every value depends on the community method,
 * its seed and its resolution; a researcher with low degree has extreme coefficients (degree 1
 * gives 0, degree 2 split across two communities gives 0.5); the measures count coauthors, not the
 * importance of the ties; they say nothing about brokerage between components, since a researcher
 * of a one-community component has all-zero values; they are conditional on the unvalidated
 * identity policy.
 *
 * Operational notes: one join of the directed edge table with the membership, one aggregation
 * `(windowId, u, community)` and one `(windowId, u)`, one left join to keep zero-degree researchers
 * (3 shuffles); the membership frame is persisted by [[Communities.records]]. Driver: counts only.
 */
object Bridges {
  val AlgorithmName = "community-bridge-measures"
  val AlgorithmVersion = "v1"
  val TransformationId = "spark.bridge-measures"

  def spec(cfg: AnalyticsConfig): AlgorithmSpec = AlgorithmSpec(
    AlgorithmName,
    AlgorithmVersion,
    Map(
      "communityMethod" -> s"${Communities.AlgorithmName}/${Communities.AlgorithmVersion}",
      "seed" -> cfg.seed.toString,
      "measures" -> "crossCommunityDegree, distinctCommunitiesConnected, participationCoefficient",
      "betweenness" -> "not computed"
    ),
    Some(cfg.seed),
    deterministic = true,
    None,
    Vector(
      "Every measure depends on the community assignment (method, seed, resolution); a different " +
        "assignment gives different values.",
      "Degree counts distinct coauthors and ignores the weight of a tie; low degree gives " +
        "extreme participation coefficients (degree 1 is always 0).",
      "A researcher in a one-community component has all-zero values, so the measures do not " +
        "show brokerage between components.",
      "No betweenness is computed; cross-community degree is a local count, not a shortest-path " +
        "measure.",
      "Conditional on the unvalidated identity policy " + cfg.identityPolicyVersion + "."
    )
  )

  /**
   * @param edges
   *   `(windowId, a, b)`
   * @param members
   *   `(windowId, researcherId, smallest)`
   */
  def records(
      spark: SparkSession,
      ctx: RunContext,
      edges: DataFrame,
      members: DataFrame,
      windows: DataFrame,
      sources: Vector[SourceRef]
  ): RecordRows.Built = {
    val cfg = ctx.config
    val spec0 = spec(cfg)
    val runId = cfg.runId
    val code = cfg.codeVersion
    val identity = cfg.identityPolicyVersion
    val graph = cfg.graphPolicyVersion
    val dir = edges
      .select(col("windowId"), col("a").as("u"), col("b").as("v"))
      .union(edges.select(col("windowId"), col("b").as("u"), col("a").as("v")))
    val own = members.select(
      col("windowId"),
      col("researcherId").as("u"),
      col("smallest").as("cu")
    )
    val theirs = members.select(
      col("windowId"),
      col("researcherId").as("v"),
      col("smallest").as("cv")
    )
    val perCommunity = dir
      .join(theirs, Seq("windowId", "v"))
      .groupBy("windowId", "u", "cv")
      .agg(count(lit(1)).as("k"))
      .join(own, Seq("windowId", "u"))
    val stats = perCommunity
      .groupBy("windowId", "u")
      .agg(
        sum("k").as("deg"),
        sum(when(col("cv") =!= col("cu"), col("k")).otherwise(lit(0L))).as("cross"),
        sum(when(col("cv") =!= col("cu"), lit(1L)).otherwise(lit(0L))).as("distinctC"),
        sum(col("k") * col("k")).as("sumsq")
      )
      .withColumnRenamed("u", "researcherId")
    val in = members
      .join(stats, Seq("windowId", "researcherId"), "left")
      .join(broadcast(windows), "windowId")
    RecordRows.build(spark, in, Schemas.bridgeMeasure, Some("windowId")) { row =>
      try {
        def l(n: String): Long =
          if (row.isNullAt(row.fieldIndex(n))) 0L else row.getAs[Number](n).longValue()
        val w = row.getAs[String]("windowId")
        val deg = l("deg")
        val pc =
          if (deg == 0L) 0.0 else math.max(0.0, 1.0 - l("sumsq").toDouble / (deg.toDouble * deg))
        val rec = BridgeMeasure(
          BridgeMeasure.family.current,
          row.getAs[String]("researcherId"),
          StableIds.unsafe(
            StableIds.communityId(
              w,
              graph,
              Communities.AlgorithmName,
              Communities.AlgorithmVersion,
              Some(cfg.seed),
              row.getAs[String]("smallest")
            )
          ),
          w,
          row.getAs[Int]("startYear"),
          row.getAs[Int]("endYear"),
          identity,
          graph,
          deg,
          l("cross"),
          l("distinctC"),
          pc,
          None,
          spec0,
          Prov.of(sources, runId, TransformationId, code)
        )
        Validation.validate(rec).left.map(_.message).map(r => writeJs(r))
      } catch { case NonFatal(e) => Left(Option(e.getMessage).getOrElse(e.toString)) }
    }
  }

  // used by tests of the row type of a record
  private[spark] def unusedRow(r: Row): Row = r
}
