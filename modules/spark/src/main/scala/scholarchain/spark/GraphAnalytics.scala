package scholarchain.spark

import scala.util.control.NonFatal

import scala.util.chaining.*

import org.apache.spark.sql.{DataFrame, SparkSession}
import org.apache.spark.sql.expressions.Window
import org.apache.spark.sql.functions.*
import org.apache.spark.storage.StorageLevel

import scholarchain.spark.Lineage.cutLineage

import scholarchain.core.ids.StableIds
import scholarchain.core.model.{
  AlgorithmSpec,
  ComponentSummary,
  ConnectedComponent,
  KCoreSummary,
  SourceRef
}
import scholarchain.core.validation.Validation
import upickle.default.writeJs

/**
 * Result of an iterative graph algorithm.
 *
 * @param result
 *   the persisted result frame
 * @param iterations
 *   rounds executed (the last round is the one that found no change when converged)
 * @param converged
 *   false when the iteration cap was reached first; the result is then partial and the run reports
 *   an invariant failure
 */
final case class IterativeResult(
    result: DataFrame,
    iterations: Int,
    converged: Boolean,
    damped: Long = 0L
)

/**
 * Job 4: connected components by min-label propagation on DataFrames, over all windows at once.
 *
 * Every (window, researcher) is a node; the label starts as the researcher id and each round
 * becomes the minimum of its own label and its neighbours' labels. At the fixed point every node of
 * a component holds the smallest researcher id of that component (unsigned UTF-8 order), which is
 * exactly the `smallestMemberId` that names the component ([[StableIds.componentId]]).
 *
 * Operational notes:
 *   - Input: `nodes (windowId, researcherId)` = researchers with >= 1 included work, and `edges
 *     (windowId, a, b)` = COAUTHOR_EDGES. The window id is part of every join key, so one run
 *     handles all windows without a per-window loop.
 *   - Per round: two joins of the edge table with the current labels (key `(windowId, a)` and
 *     `(windowId, b)`), one `groupBy(windowId, researcherId).min(label)`, one left join back, i.e.
 *     3 shuffles. Researchers without an edge are not iterated: they are their own component and
 *     are unioned at the end.
 *   - Persist and lineage: the edge table is persisted MEMORY_AND_DISK once and handed to `track`
 *     (the run passes `RunContext.track`), so it is unpersisted even when a round throws; the
 *     success path unpersists it here as well (unpersist is idempotent). Each round's result is cut
 *     with `Lineage.cut` (an eager `Dataset.checkpoint` to the run's checkpoint directory, then the
 *     frame is rebuilt from the checkpointed RDD), so neither the plan nor the optimizer's size
 *     estimate grows with the round number. Checkpoint files are Spark-managed run scratch.
 *   - Convergence: the number of rounds is about the diameter of the largest component plus one
 *     (min-label propagation is not logarithmic). The cap is `maxIterations`; reaching it sets
 *     `converged = false`.
 *   - Driver: one `count` of changed labels per round. No label is collected.
 */
object ConnectedComponents {
  def labels(
      nodes: DataFrame,
      edges: DataFrame,
      maxIterations: Int,
      track: DataFrame => DataFrame = identity
  ): IterativeResult = {
    // Note: when `edges` already has exactly these columns and is itself persisted (AnalyticsRun
    // passes the cut, persisted `edgesN`), Spark treats this projection as the same cached plan:
    // observed in a local probe, `unpersist` of the projection set the storage level of the
    // persisted base to none. So the `e.unpersist` below drops the cache of `edgesN`; later users
    // re-read it from the checkpoint files, which costs time but not correctness.
    val e = track(edges.select("windowId", "a", "b").persist(StorageLevel.MEMORY_AND_DISK))
    val active = e
      .select(col("windowId"), col("a").as("researcherId"))
      .union(e.select(col("windowId"), col("b").as("researcherId")))
      .distinct()
    var cur = active.withColumn("label", col("researcherId"))
    var changed = 1L
    var rounds = 0
    while (changed > 0L && rounds < maxIterations) {
      val toB = e
        .join(
          cur.select(col("windowId"), col("researcherId").as("a"), col("label").as("nl")),
          Seq("windowId", "a")
        )
        .select(col("windowId"), col("b").as("researcherId"), col("nl"))
      val toA = e
        .join(
          cur.select(col("windowId"), col("researcherId").as("b"), col("label").as("nl")),
          Seq("windowId", "b")
        )
        .select(col("windowId"), col("a").as("researcherId"), col("nl"))
      val best = toB
        .union(toA)
        .groupBy("windowId", "researcherId")
        .agg(min("nl").as("ml"))
      val next = cur
        .join(best, Seq("windowId", "researcherId"), "left")
        .select(
          col("windowId"),
          col("researcherId"),
          least(col("label"), coalesce(col("ml"), col("label"))).as("label"),
          (coalesce(col("ml"), col("label")) < col("label")).as("chg")
        )
        .cutLineage()
      changed = next.filter(col("chg")).count()
      cur = next.select("windowId", "researcherId", "label")
      rounds += 1
    }
    val isolated = nodes
      .join(active, Seq("windowId", "researcherId"), "left_anti")
      .withColumn("label", col("researcherId"))
    val all = cur.unionByName(isolated).persist(StorageLevel.MEMORY_AND_DISK)
    e.unpersist(blocking = false)
    IterativeResult(all, rounds, changed == 0L)
  }
}

/**
 * Job 8: k-core decomposition (coreness) by distributed h-index iteration.
 *
 * Coreness of a researcher is the largest k such that the researcher is in the k-core of the
 * window's simple undirected coauthor graph (edge weights ignored; a pair is one edge). The method
 * is the h-index iteration of Montresor, De Pellegrini and Miorandi: start with
 * `est(v) = degree(v)` and repeat `est(v) = min(est(v), h(est of neighbours))`, where h of a
 * multiset is the largest h such that at least h values are >= h. The sequence is non-increasing
 * and converges to the coreness.
 *
 * Operational notes:
 *   - Input/keys as for [[ConnectedComponents]]; all windows at once, window id in every key.
 *   - Per round: one join of the directed edge table with the current estimates, one
 *     `groupBy(windowId, u).collect_list` and one left join back (3 shuffles). The h-index is a
 *     built-in SQL expression (`reverse(array_sort)` plus
 *     `filter(sequence(1, n), i -> s[i] >= i)`), so no UDF and no Scala 2 reflection is needed.
 *   - Persist and lineage: the directed edge table is persisted once and handed to `track` (as in
 *     [[ConnectedComponents]], so a mid-loop throw does not leave it cached); each round's estimate
 *     frame is cut with `Lineage.cut`. Iteration cap `maxIterations` with a `converged` flag.
 *   - Skew: the heavy key is a researcher with a large degree; its neighbour list holds one int per
 *     neighbour.
 *   - Driver: one count of changed estimates per round.
 */
object KCore {
  def coreness(
      nodes: DataFrame,
      edges: DataFrame,
      maxIterations: Int,
      track: DataFrame => DataFrame = identity
  ): IterativeResult = {
    val dir = track(
      edges
        .select(col("windowId"), col("a").as("u"), col("b").as("v"))
        .union(edges.select(col("windowId"), col("b").as("u"), col("a").as("v")))
        .persist(StorageLevel.MEMORY_AND_DISK)
    )
    val degree = dir
      .groupBy("windowId", "u")
      .agg(count(lit(1)).cast("int").as("deg"))
      .select(col("windowId"), col("u").as("researcherId"), col("deg"))
    var cur = nodes
      .join(degree, Seq("windowId", "researcherId"), "left")
      .select(
        col("windowId"),
        col("researcherId"),
        coalesce(col("deg"), lit(0)).as("coreness")
      )
      .cutLineage()
    var changed = 1L
    var rounds = 0
    while (changed > 0L && rounds < maxIterations) {
      val neighbours = dir
        .join(
          cur.select(
            col("windowId"),
            col("researcherId").as("v"),
            col("coreness").as("nest")
          ),
          Seq("windowId", "v")
        )
        .groupBy("windowId", "u")
        .agg(collect_list("nest").as("ns"))
        .withColumn("s", expr("reverse(array_sort(ns))"))
        .withColumn("h", expr("size(filter(sequence(1, size(s)), i -> element_at(s, i) >= i))"))
        .select(col("windowId"), col("u").as("researcherId"), col("h"))
      val next = cur
        .join(neighbours, Seq("windowId", "researcherId"), "left")
        .select(
          col("windowId"),
          col("researcherId"),
          when(col("h").isNotNull, least(col("coreness"), col("h")))
            .otherwise(col("coreness"))
            .as("coreness"),
          (col("h").isNotNull && col("h") < col("coreness")).as("chg")
        )
        .cutLineage()
      changed = next.filter(col("chg")).count()
      cur = next.select("windowId", "researcherId", "coreness")
      rounds += 1
    }
    dir.unpersist(blocking = false)
    IterativeResult(cur.persist(StorageLevel.MEMORY_AND_DISK), rounds, changed == 0L)
  }
}

/** Component and k-core output tables. */
object GraphTables {
  val ComponentTransformation = "spark.connected-components"
  val KCoreTransformation = "spark.k-core"

  /**
   * `CONNECTED_COMPONENTS` and `COMPONENT_SUMMARIES` rows.
   *
   * @param labels
   *   `(windowId, researcherId, label)`
   * @param edges
   *   `(windowId, a, b)`
   * @param windows
   *   the window table `(windowId, startYear, endYear)`
   * @param sources
   *   snapshot-level provenance of the aggregates
   */
  def componentRecords(
      spark: SparkSession,
      ctx: RunContext,
      labels: DataFrame,
      edges: DataFrame,
      windows: DataFrame,
      sources: Vector[SourceRef]
  ): (RecordRows.Built, RecordRows.Built) = {
    val cfg = ctx.config
    val runId = cfg.runId
    val codeVersion = cfg.codeVersion
    val identity = cfg.identityPolicyVersion
    val graph = cfg.graphPolicyVersion
    val sizes = labels.groupBy("windowId", "label").agg(count(lit(1)).as("size"))
    val edgeCounts = edges
      .join(
        labels.select(col("windowId"), col("researcherId").as("a"), col("label")),
        Seq("windowId", "a")
      )
      .groupBy("windowId", "label")
      .agg(count(lit(1)).as("edgeCount"))
    val comps = sizes
      .join(edgeCounts, Seq("windowId", "label"), "left")
      .withColumn("edgeCount", coalesce(col("edgeCount"), lit(0L)))
      .withColumn(
        "rank",
        row_number().over(Window.partitionBy("windowId").orderBy(col("size").desc, col("label")))
      )
      .persist(StorageLevel.MEMORY_AND_DISK)
      .pipe(ctx.track)

    val withWindow = comps.join(broadcast(windows), "windowId")
    val componentRows =
      RecordRows.build(spark, withWindow, Schemas.connectedComponent, Some("windowId")) { row =>
        try {
          val windowId = row.getAs[String]("windowId")
          val label = row.getAs[String]("label")
          val rec = ConnectedComponent(
            ConnectedComponent.family.current,
            StableIds.unsafe(StableIds.componentId(windowId, graph, label)),
            windowId,
            row.getAs[Int]("startYear"),
            row.getAs[Int]("endYear"),
            identity,
            graph,
            row.getAs[Long]("size"),
            label,
            row.getAs[Long]("edgeCount"),
            row.getAs[Int]("rank") == 1,
            Prov.of(sources, runId, ComponentTransformation, codeVersion)
          )
          Validation.validate(rec).left.map(_.message).map(r => writeJs(r))
        } catch { case NonFatal(e) => Left(Option(e.getMessage).getOrElse(e.toString)) }
      }

    val perWindow = comps
      .groupBy("windowId")
      .agg(
        sum("size").as("researcherCount"),
        count(lit(1)).as("componentCount"),
        sum(when(col("size") === 1L, 1L).otherwise(0L)).as("singletonCount"),
        max(when(col("rank") === 1, col("size"))).as("largestSize"),
        max(when(col("rank") === 1, col("label"))).as("largestLabel")
      )
    val summaryIn = windows.join(perWindow, Seq("windowId"), "left")
    val summaryRows =
      RecordRows.build(spark, summaryIn, Schemas.componentSummary, Some("windowId")) { row =>
        try {
          val windowId = row.getAs[String]("windowId")
          def long(name: String): Long =
            if (row.isNullAt(row.fieldIndex(name))) 0L else row.getAs[Number](name).longValue()
          val n = long("researcherCount")
          val largestLabel = Option(row.getAs[String]("largestLabel"))
          val largestSize = long("largestSize")
          val rec = ComponentSummary(
            ComponentSummary.family.current,
            windowId,
            row.getAs[Int]("startYear"),
            row.getAs[Int]("endYear"),
            identity,
            graph,
            n,
            long("componentCount"),
            largestLabel.map(l => StableIds.unsafe(StableIds.componentId(windowId, graph, l))),
            largestSize,
            if (n == 0L) 0.0 else largestSize.toDouble / n,
            long("singletonCount"),
            Prov.of(sources, runId, ComponentTransformation, codeVersion)
          )
          Validation.validate(rec).left.map(_.message).map(r => writeJs(r))
        } catch { case NonFatal(e) => Left(Option(e.getMessage).getOrElse(e.toString)) }
      }
    (componentRows, summaryRows)
  }

  /** `K_CORE_SUMMARIES` rows, one per configured window. */
  def kCoreSummaries(
      spark: SparkSession,
      ctx: RunContext,
      coreness: DataFrame,
      windows: DataFrame,
      sources: Vector[SourceRef],
      spec: AlgorithmSpec
  ): RecordRows.Built = {
    val cfg = ctx.config
    val runId = cfg.runId
    val codeVersion = cfg.codeVersion
    val identity = cfg.identityPolicyVersion
    val graph = cfg.graphPolicyVersion
    val sizes = coreness
      .groupBy("windowId", "coreness")
      .agg(count(lit(1)).as("n"))
      .groupBy("windowId")
      .agg(
        map_from_entries(collect_list(struct(col("coreness").cast("string"), col("n")))).as("sizes")
      )
    val in = windows.join(sizes, Seq("windowId"), "left")
    RecordRows.build(spark, in, Schemas.kCoreSummary, Some("windowId")) { row =>
      try {
        val idx = row.fieldIndex("sizes")
        val sizesMap: Map[String, Long] =
          if (row.isNullAt(idx)) Map.empty
          else row.getMap[String, Long](idx).toMap
        val maxK = if (sizesMap.isEmpty) 0 else sizesMap.keys.map(_.toInt).max
        val rec = KCoreSummary(
          KCoreSummary.family.current,
          row.getAs[String]("windowId"),
          row.getAs[Int]("startYear"),
          row.getAs[Int]("endYear"),
          identity,
          graph,
          maxK,
          sizesMap,
          sizesMap.values.sum,
          spec,
          Prov.of(sources, runId, KCoreTransformation, codeVersion)
        )
        Validation.validate(rec).left.map(_.message).map(r => writeJs(r))
      } catch { case NonFatal(e) => Left(Option(e.getMessage).getOrElse(e.toString)) }
    }
  }
}

/** The algorithm descriptions recorded in the run manifest and in `KCoreSummary`. */
object AlgorithmSpecs {
  def connectedComponents(cfg: AnalyticsConfig): AlgorithmSpec = AlgorithmSpec(
    "connected-components-min-label",
    "v1",
    Map(
      "maxIterations" -> cfg.maxIterations.toString,
      "lineage" -> "Lineage.cut every round (eager Dataset.checkpoint, then rebuilt from the checkpointed RDD)"
    ),
    None,
    deterministic = true,
    None,
    Vector(
      "Components are those of the coauthor EDGE table of each window; a coauthor pair that " +
        "Hadoop did not emit (oversize team, see TEAM_PAIRS_WITHOUT_CANDIDATE) does not connect.",
      "Components are conditional on the identity policy " + cfg.identityPolicyVersion +
        ", which is unvalidated: an over-merged researcher can join two real components.",
      "A window is a snapshot of its own works; components of different windows are not " +
        "tracked as the same component."
    )
  )

  def kCore(cfg: AnalyticsConfig): AlgorithmSpec = AlgorithmSpec(
    "k-core-h-index-iteration",
    "v1",
    Map(
      "maxIterations" -> cfg.maxIterations.toString,
      "graph" -> "simple undirected coauthor graph of the window, weights ignored"
    ),
    None,
    deterministic = true,
    None,
    Vector(
      "Coreness measures embedding in a dense subgraph; it does not measure influence or " +
        "collaboration quality, and it ignores how many works support an edge.",
      "Coreness is computed on the edge table only, so researchers whose coauthors are missing " +
        "from the Hadoop pair candidates have a lower coreness than their teams imply.",
      "Conditional on the unvalidated identity policy " + cfg.identityPolicyVersion + "."
    )
  )

  def coauthorGraph(cfg: AnalyticsConfig, pairIdentityPolicies: Seq[String]): AlgorithmSpec =
    AlgorithmSpec(
      "coauthor-graph-remap",
      "v1",
      Map(
        "windows" -> cfg.windowIds.mkString(","),
        "pairCandidateIdentityPolicy" -> pairIdentityPolicies.sorted.mkString(","),
        "remapKey" -> "(workId, position) of the candidate's two mentions"
      ),
      None,
      deterministic = true,
      None,
      Vector(
        "A pair candidate names the first mention of each exact-v1 researcher on a work; a second " +
          "mention of the same exact-v1 researcher is not paired.",
        "Hadoop emits no pairs for a team above its maximum team size, so such a work adds no edge.",
        "Edge counts are conditional on the unvalidated identity policy " +
          cfg.identityPolicyVersion + "; pair occurrences are not distinct edges."
      )
    )

  def researcherMetrics(cfg: AnalyticsConfig): AlgorithmSpec = AlgorithmSpec(
    "researcher-collaboration-metrics",
    "v1",
    Map("windows" -> cfg.windowIds.mkString(",")),
    None,
    deterministic = true,
    None,
    Vector(
      "P, C, T, A, M come from resolved teams (distinct researchers per work); W comes from the " +
        "edge table, so W can be smaller than T.",
      "Two windows share the inclusion rule year-in-closed-range-undated-excluded-v1; works " +
        "without a year are in no window.",
      "Conditional on the unvalidated identity policy " + cfg.identityPolicyVersion + "."
    )
  )
}
