package scholarchain.spark

import scala.util.chaining.*
import scala.util.control.NonFatal

import org.apache.spark.sql.{DataFrame, Row, SparkSession}
import org.apache.spark.sql.expressions.Window
import org.apache.spark.sql.functions.*
import org.apache.spark.sql.types.*
import org.apache.spark.storage.StorageLevel

import scholarchain.spark.Lineage.cutLineage

import scholarchain.core.ids.StableIds
import scholarchain.core.json.Utf8Order
import scholarchain.core.model.{
  AlgorithmSpec,
  PathEvidence,
  PathHop,
  PathLengthEstimate,
  PathStatus,
  SourceRef
}
import scholarchain.core.validation.Validation
import upickle.default.writeJs

/**
 * Result of a bounded breadth-first search from many sources at once.
 *
 * @param visited
 *   `(key, windowId, node, dist, parent)`: every node reached within the bound, with its hop
 *   distance and, for dist > 0, the smallest researcher id among its parents at the previous level
 * @param rounds
 *   frontier expansions executed
 * @param truncated
 *   true when the hop bound stopped a search whose frontier was not empty
 */
final case class BfsResult(visited: DataFrame, rounds: Int, truncated: Boolean)

/**
 * Bounded multi-source breadth-first search on DataFrames. A source is a `(key, windowId, node)`;
 * all sources of all windows are expanded together, one hop per round, so one round is a join of
 * the frontier with the directed edge table plus an anti-join with the visited set (3 shuffles).
 *
 * Operational notes:
 *   - Never all-pairs, and no table is collected: the state is `(key, node)` for the selected
 *     sources only, so memory grows with (number of sources) x (nodes reached within the bound),
 *     not with the square of the graph. The edge table is joined, never broadcast. Only the
 *     `limit(20)` example rows of an invariant failure reach the driver.
 *   - Lineage: the sources, the targets, the new nodes of every round (`fresh`) and the visited set
 *     are cut with `Lineage.cut` (an eager `Dataset.checkpoint`, then the frame is rebuilt from the
 *     checkpointed RDD so that optimizer size statistics do not compound); the frontier is a
 *     projection of the cut `fresh`, so no plan of any round contains a plan of an earlier round.
 *     The directed edge table is NOT cut here: the caller passes a table whose plan is small (one
 *     cut, shared by every BFS of the run). The visited set is coalesced to the shuffle partition
 *     count before it is cut, so its partition count (and the number of checkpoint files per round)
 *     does not grow with the rounds.
 *   - Stops at `maxHops`, when no frontier remains, or, with `targets`, per key when its target is
 *     reached (that key leaves the frontier; the other keys continue).
 *   - Tie-break: a node's parent is the smallest researcher id (unsigned UTF-8, which is Spark's
 *     string order) among its neighbours in the previous frontier, so the result does not depend on
 *     partitioning.
 */
object Bfs {

  /**
   * @param dir
   *   directed edges `(windowId, u, v)`; its plan must be small (cut by the caller)
   * @param sources
   *   `(key, windowId, node)`
   * @param targets
   *   optional `(key, target)`
   */
  def run(
      dir: DataFrame,
      sources: DataFrame,
      targets: Option[DataFrame],
      maxHops: Int
  ): BfsResult = {
    // The sources and targets are cut before any round: their plans (cached frames of the pair
    // selection, each nesting the plans of the frames it was built from) are otherwise part of every
    // plan of every round, and the explain string of an adaptive plan prints the current and the
    // initial plan at each nesting level (observed in the EMR run: 227 MB plan strings and a driver
    // heap exhaustion).
    val adj = dir.select(col("windowId"), col("u").as("node"), col("v").as("nbr"))
    val src = sources.select("key", "windowId", "node").cutLineage()
    val tgt = targets.map(_.select("key", "target").cutLineage())
    val parts = dir.sparkSession.conf.get("spark.sql.shuffle.partitions").toInt
    var visited = src
      .select(
        col("key"),
        col("windowId"),
        col("node"),
        lit(0).as("dist"),
        lit(null).cast(StringType).as("parent")
      )
      .cutLineage()
    var frontier = src
    var round = 0
    var more = frontier.limit(1).count() > 0
    while (more && round < maxHops) {
      round += 1
      val fresh = frontier
        .join(adj, Seq("windowId", "node"))
        .select(col("key"), col("windowId"), col("nbr").as("node"), col("node").as("parent"))
        .join(
          visited.select("key", "windowId", "node"),
          Seq("key", "windowId", "node"),
          "left_anti"
        )
        .groupBy("key", "windowId", "node")
        .agg(min("parent").as("parent"))
        .withColumn("dist", lit(round))
        .select("key", "windowId", "node", "dist", "parent")
        .cutLineage()
      visited = visited.unionByName(fresh).coalesce(parts).cutLineage()
      frontier = tgt match {
        case Some(t) =>
          val reached = fresh
            .join(t, fresh("key") === t("key") && fresh("node") === t("target"))
            .select(fresh("key").as("rk"))
            .distinct()
          fresh
            .join(reached, fresh("key") === reached("rk"), "left_anti")
            .select("key", "windowId", "node")
        case None => fresh.select("key", "windowId", "node")
      }
      more = frontier.limit(1).count() > 0
    }
    BfsResult(visited, round, more)
  }
}

/** Job 5 output frames. */
final case class PathResult(
    evidence: RecordRows.Built,
    estimates: RecordRows.Built,
    requested: Long,
    rejected: Long,
    rounds: Int,
    estimateRounds: Int,
    estimateTruncated: Boolean
)

/**
 * Job 5: bounded shortest-path evidence for selected researcher pairs and sampled path-length
 * statistics per component.
 *
 * Pairs. Either read from `pathPairsFile` (JSON lines `{"windowId":..,"researcherA":..,
 * "researcherB":..}`, any order within the pair; the pair is canonicalized) or, when no file is
 * given, selected deterministically: in every window, for the `pathPairsPerWindow` components of
 * size >= 3 with the smallest `hash(seed, component)`, the two members with the smallest
 * `hash(seed, researcherId)` form a pair. A pair with a researcher that is not in the window's
 * graph, or with A = B, is rejected, counted and reported as an invariant failure.
 *
 * Status. `FOUND`: a path of at most `pathMaxHops` edges exists and the stored path is a shortest
 * one (ties: see [[Bfs]], applied backward from researcher B). `DIFFERENT_COMPONENTS`: the
 * converged component labels differ (exact, so only claimed when the components job converged).
 * `NO_PATH_WITHIN_BOUND`: not found within `pathMaxHops`; a longer path may exist, and this is
 * never reported as "no path".
 *
 * Estimates. For every component of size >= `pathEstimateMinComponent`, the `pathEstimateSources`
 * members with the smallest `hash(seed, researcherId)` are BFS sources (at most
 * `pathEstimateMaxHops` hops); the mean hop distance and the `pathEstimatePercentile` quantile
 * (effective diameter) of the distances from those sources to all other reached members are stored.
 * This is a sample of single-source distances: never all-pairs, and no distance table is collected.
 * Distances beyond the hop bound are not seen (counted as `PATH_ESTIMATE_BFS_TRUNCATED`).
 *
 * Operational notes: BFS state and joins as in [[Bfs]]; the path is traced back from B by up to
 * `pathMaxHops` joins of the pair keys with the visited set; hop evidence is a join with the edge
 * table on `(windowId, smaller, larger)`. No table is collected; only the `limit(20)` example rows
 * of an invariant failure reach the driver. Driver: counts only.
 */
object PathJobs {
  val TransformationId = "spark.path-evidence"
  val EstimateTransformationId = "spark.path-length-estimate"

  def spec(cfg: AnalyticsConfig, seeded: Boolean): AlgorithmSpec = AlgorithmSpec(
    "bounded-multi-source-bfs",
    "v1",
    Map(
      "maxHops" -> cfg.pathMaxHops.toString,
      "tieBreak" -> "smallest parent id at the previous BFS level, traced back from researcherB",
      "pairSelection" -> (if (seeded) s"seeded (${cfg.pathPairsPerWindow} per window)" else "file"),
      "edgeWeightsUsed" -> "false (hop count)"
    ),
    if (seeded) Some(cfg.seed) else None,
    deterministic = true,
    None,
    Vector(
      "NO_PATH_WITHIN_BOUND means only that no path of at most maxHops edges exists; a longer " +
        "path may exist.",
      "A path is a shortest path in the window's edge table (hop count, unweighted); other " +
        "shortest paths of equal length may exist and the tie-break picks one.",
      "Paths use only coauthor edges that Hadoop emitted as pair candidates, and exist only " +
        "inside one window; the path is not evidence that the researchers know each other " +
        "beyond the listed joint works.",
      "Conditional on the unvalidated identity policy " + cfg.identityPolicyVersion + "."
    )
  )

  def estimateSpec(cfg: AnalyticsConfig): AlgorithmSpec = AlgorithmSpec(
    "sampled-single-source-bfs-distances",
    "v1",
    Map(
      "sourcesPerComponent" -> cfg.pathEstimateSources.toString,
      "minComponentSize" -> cfg.pathEstimateMinComponent.toString,
      "maxHops" -> cfg.pathEstimateMaxHops.toString,
      "percentile" -> cfg.pathEstimatePercentile.toString,
      "sourceSelection" -> "smallest hash(seed, researcherId) in the component"
    ),
    Some(cfg.seed),
    deterministic = true,
    Some(
      "sample of single-source BFS distances from a seeded subset of members; not all pairs " +
        "and not an unbiased estimate of the all-pairs mean"
    ),
    Vector(
      "The statistics describe distances FROM the sampled sources; sources are chosen by hash, " +
        "not uniformly at random, and small samples are noisy.",
      "maxObservedDistance is a lower bound of the component diameter, and distances beyond " +
        "the hop bound are not seen.",
      "Conditional on the unvalidated identity policy " + cfg.identityPolicyVersion + "."
    )
  )

  private val pairFileSchema = StructType(
    Seq(
      StructField("windowId", StringType, true),
      StructField("researcherA", StringType, true),
      StructField("researcherB", StringType, true)
    )
  )

  /** The requested pairs `(windowId, a, b)` with a < b, from the file or seeded selection. */
  def requestedPairs(
      spark: SparkSession,
      cfg: AnalyticsConfig,
      labels: DataFrame
  ): DataFrame =
    cfg.pathPairsFile match {
      case Some(file) =>
        spark.read
          .schema(pairFileSchema)
          .json(file)
          .select(
            col("windowId"),
            least(col("researcherA"), col("researcherB")).as("a"),
            greatest(col("researcherA"), col("researcherB")).as("b")
          )
          .distinct()
      case None =>
        val sizes = labels.groupBy("windowId", "label").agg(count(lit(1)).as("size"))
        val ranked = labels
          .join(sizes.filter(col("size") >= 3L), Seq("windowId", "label"))
          .withColumn(
            "rn",
            row_number().over(
              Window
                .partitionBy("windowId", "label")
                .orderBy(hash(lit(cfg.seed), col("researcherId")), col("researcherId"))
            )
          )
          .filter(col("rn") <= 2)
        val perComponent = ranked
          .groupBy("windowId", "label")
          .agg(
            max(when(col("rn") === 1, col("researcherId"))).as("x"),
            max(when(col("rn") === 2, col("researcherId"))).as("y")
          )
          .withColumn(
            "crn",
            row_number().over(
              Window
                .partitionBy("windowId")
                .orderBy(hash(lit(cfg.seed), col("label")), col("label"))
            )
          )
          .filter(col("crn") <= cfg.pathPairsPerWindow)
        perComponent.select(
          col("windowId"),
          least(col("x"), col("y")).as("a"),
          greatest(col("x"), col("y")).as("b")
        )
    }

  /**
   * @param edges
   *   `(windowId, a, b, edgeId, joint, works)`
   * @param labels
   *   component labels `(windowId, researcherId, label)`
   * @param componentsConverged
   *   whether the component labels are final
   */
  def run(
      spark: SparkSession,
      ctx: RunContext,
      edges: DataFrame,
      labels: DataFrame,
      componentsConverged: Boolean,
      windows: DataFrame,
      sources: Vector[SourceRef]
  ): PathResult = {
    val cfg = ctx.config
    val seeded = cfg.pathPairsFile.isEmpty
    // The edge table and the labels are cut by the caller (AnalyticsRun cuts every upstream frame
    // once, where it is created); here the edge table is persisted once and shared by the directed
    // table of every BFS and the hop evidence.
    val edgesCut = edges
      .select(col("windowId"), col("a"), col("b"), col("edgeId"), col("joint"), col("works"))
      .persist(StorageLevel.MEMORY_AND_DISK)
      .pipe(ctx.track)
    val dir = edgesCut
      .select(col("windowId"), col("a").as("u"), col("b").as("v"))
      .union(edgesCut.select(col("windowId"), col("b").as("u"), col("a").as("v")))
      .persist(StorageLevel.MEMORY_AND_DISK)
      .pipe(ctx.track)

    // ---- pairs ---------------------------------------------------------------------------
    val requested =
      requestedPairs(spark, cfg, labels)
        .cutLineage()
        .persist(StorageLevel.MEMORY_AND_DISK)
        .pipe(ctx.track)
    val la = labels.select(
      col("windowId"),
      col("researcherId").as("a"),
      col("label").as("la")
    )
    val lb = labels.select(
      col("windowId"),
      col("researcherId").as("b"),
      col("label").as("lb")
    )
    val joined = requested
      .join(la, Seq("windowId", "a"), "left")
      .join(lb, Seq("windowId", "b"), "left")
    val validPairs = joined
      .filter(col("la").isNotNull && col("lb").isNotNull && col("a") =!= col("b"))
      .withColumn("key", concat_ws("|", col("windowId"), col("a"), col("b")))
      .join(broadcast(windows), "windowId")
      .cutLineage()
      .persist(StorageLevel.MEMORY_AND_DISK)
      .pipe(ctx.track)
    val rejected = joined.filter(col("la").isNull || col("lb").isNull || col("a") === col("b"))
    val requestedCount = requested.count()
    val rejectedCount = rejected.count()
    ctx.count("PATH_PAIRS_REQUESTED", requestedCount)
    ctx.count("PATH_PAIRS_REJECTED", rejectedCount)
    ctx.check(
      "PATH_PAIR_REJECTED",
      "requested pairs with an endpoint outside the window's graph or with A = B",
      rejectedCount,
      rejected
        .select(concat_ws("|", col("windowId"), col("a"), col("b")))
        .limit(20)
        .collect()
        .toSeq
        .map(_.getString(0))
    )

    // ---- BFS from A, stop per pair when B is reached ----------------------------------------
    val bfs = Bfs.run(
      dir,
      validPairs.select(col("key"), col("windowId"), col("a").as("node")),
      Some(validPairs.select(col("key"), col("b").as("target"))),
      cfg.pathMaxHops
    )
    val visited = bfs.visited
    val found = visited
      .join(
        validPairs.select(col("key").as("pk"), col("b")),
        visited("key") === col("pk") && visited("node") === col("b")
      )
      .select(col("key"), col("windowId"), col("node"), col("dist").as("step"))
      .persist(StorageLevel.MEMORY_AND_DISK)
      .pipe(ctx.track)

    // ---- trace back from B -------------------------------------------------------------------
    val parentOf = visited.select(
      col("key"),
      col("windowId"),
      col("node"),
      col("parent")
    )
    var last = found.cutLineage()
    var pathNodes = last
    var hop = 0
    var go = last.filter(col("step") > 0).limit(1).count() > 0
    while (go && hop < cfg.pathMaxHops) {
      hop += 1
      last = last
        .filter(col("step") > 0)
        .join(parentOf, Seq("key", "windowId", "node"))
        .select(
          col("key"),
          col("windowId"),
          col("parent").as("node"),
          (col("step") - 1).as("step")
        )
        .cutLineage()
      pathNodes = pathNodes.unionByName(last)
      go = last.filter(col("step") > 0).limit(1).count() > 0
    }
    pathNodes = pathNodes.cutLineage().persist(StorageLevel.MEMORY_AND_DISK).pipe(ctx.track)

    val upper = pathNodes.select(
      col("key"),
      col("windowId"),
      col("step").as("s1"),
      col("node").as("toNode")
    )
    val lower =
      pathNodes.select(col("key").as("k2"), col("step").as("s0"), col("node").as("fromNode"))
    val edgeKeys = edgesCut.select(
      col("windowId").as("ew"),
      col("a").as("lo"),
      col("b").as("hi"),
      col("edgeId"),
      col("joint"),
      col("works")
    )
    val hopRows = upper
      .join(lower, upper("key") === lower("k2") && upper("s1") === lower("s0") + 1)
      .join(
        edgeKeys,
        upper("windowId") === edgeKeys("ew") &&
          least(col("fromNode"), col("toNode")) === edgeKeys("lo") &&
          greatest(col("fromNode"), col("toNode")) === edgeKeys("hi")
      )
      .select(
        col("key"),
        col("s0").as("step"),
        col("fromNode"),
        col("toNode"),
        col("edgeId"),
        col("joint"),
        col("works")
      )
    val hopsAgg = hopRows
      .groupBy("key")
      .agg(
        collect_list(
          struct(
            col("step"),
            col("fromNode"),
            col("toNode"),
            col("edgeId"),
            col("joint"),
            col("works")
          )
        ).as("hops")
      )
    val nodesAgg = pathNodes
      .groupBy("key")
      .agg(collect_list(struct(col("step"), col("node"))).as("nodes"))
    val foundDist = found.select(col("key").as("fk"), col("step").as("dist"))
    val statusIn = validPairs
      .join(foundDist, validPairs("key") === foundDist("fk"), "left")
      .join(nodesAgg.withColumnRenamed("key", "nk"), col("key") === col("nk"), "left")
      .join(hopsAgg.withColumnRenamed("key", "hk"), col("key") === col("hk"), "left")

    val runId = cfg.runId
    val code = cfg.codeVersion
    val identity = cfg.identityPolicyVersion
    val graph = cfg.graphPolicyVersion
    val maxHops = cfg.pathMaxHops
    val algo = spec(cfg, seeded)
    val evidence = RecordRows.build(spark, statusIn, Schemas.pathEvidence, Some("windowId")) {
      row =>
        try {
          val w = row.getAs[String]("windowId")
          val a = row.getAs[String]("a")
          val b = row.getAs[String]("b")
          val distIdx = row.fieldIndex("dist")
          val isFound = !row.isNullAt(distIdx)
          val status =
            if (isFound) PathStatus.Found
            else if (componentsConverged && row.getAs[String]("la") != row.getAs[String]("lb"))
              PathStatus.DifferentComponents
            else PathStatus.NoPathWithinBound
          val nodeIds =
            if (!isFound) Vector.empty[String]
            else
              row
                .getSeq[Row](row.fieldIndex("nodes"))
                .map(r => (r.getInt(0), r.getString(1)))
                .sortBy(_._1)
                .map(_._2)
                .toVector
          val hops =
            if (!isFound) Vector.empty[PathHop]
            else
              row
                .getSeq[Row](row.fieldIndex("hops"))
                .sortBy(_.getInt(0))
                .map { h =>
                  PathHop(
                    h.getString(1),
                    h.getString(2),
                    h.getString(3),
                    h.getLong(4),
                    h.getSeq[String](5).toVector.distinct.sorted(using Utf8Order.ordering)
                  )
                }
                .toVector
          val pair = scholarchain.core.ids.CanonicalPair
            .ordered(a, b)
            .fold(e => throw new IllegalArgumentException(e), p => p)
          val rec = PathEvidence(
            PathEvidence.family.current,
            StableIds.unsafe(StableIds.pathId(w, graph, pair, maxHops)),
            a,
            b,
            w,
            row.getAs[Int]("startYear"),
            row.getAs[Int]("endYear"),
            identity,
            graph,
            status,
            maxHops,
            if (isFound) Some(row.getInt(distIdx)) else None,
            nodeIds,
            hops,
            if (isFound) Some(StableIds.pathHash(nodeIds)) else None,
            algo,
            Prov.of(sources, runId, TransformationId, code)
          )
          Validation.validate(rec).left.map(_.message).map(r => writeJs(r))
        } catch { case NonFatal(e) => Left(Option(e.getMessage).getOrElse(e.toString)) }
    }

    // ---- sampled path lengths ----------------------------------------------------------------
    val sizes = labels.groupBy("windowId", "label").agg(count(lit(1)).as("size"))
    val sampled = labels
      .join(
        sizes.filter(col("size") >= cfg.pathEstimateMinComponent.toLong),
        Seq("windowId", "label")
      )
      .withColumn(
        "rn",
        row_number().over(
          Window
            .partitionBy("windowId", "label")
            .orderBy(hash(lit(cfg.seed), col("researcherId")), col("researcherId"))
        )
      )
      .filter(col("rn") <= cfg.pathEstimateSources)
      .withColumn("key", concat_ws("|", col("windowId"), col("researcherId")))
      .cutLineage()
      .persist(StorageLevel.MEMORY_AND_DISK)
      .pipe(ctx.track)
    val est = Bfs.run(
      dir,
      sampled.select(col("key"), col("windowId"), col("researcherId").as("node")),
      None,
      cfg.pathEstimateMaxHops
    )
    val pk = cfg.pathEstimatePercentile
    val stats = est.visited
      .filter(col("dist") >= 1)
      .join(
        sampled.select(col("key").as("sk"), col("label"), col("size")),
        col("key") === col("sk")
      )
      .groupBy("windowId", "label", "size")
      .agg(
        countDistinct("key").as("srcs"),
        count(lit(1)).as("pairs"),
        avg("dist").as("avgLen"),
        expr(s"percentile(dist, $pk)").as("effDiam"),
        max("dist").as("maxDist")
      )
      .join(broadcast(windows), "windowId")
    val eAlgo = estimateSpec(cfg)
    val estimates =
      RecordRows.build(spark, stats, Schemas.pathLengthEstimate, Some("windowId")) { row =>
        try {
          val w = row.getAs[String]("windowId")
          val rec = PathLengthEstimate(
            PathLengthEstimate.family.current,
            StableIds.unsafe(StableIds.componentId(w, graph, row.getAs[String]("label"))),
            w,
            row.getAs[Int]("startYear"),
            row.getAs[Int]("endYear"),
            identity,
            graph,
            row.getAs[Long]("size"),
            row.getAs[Long]("srcs"),
            row.getAs[Long]("pairs"),
            row.getAs[Double]("avgLen"),
            row.getAs[Double]("effDiam"),
            pk,
            row.getAs[Int]("maxDist"),
            eAlgo,
            Prov.of(sources, runId, EstimateTransformationId, code)
          )
          Validation.validate(rec).left.map(_.message).map(r => writeJs(r))
        } catch { case NonFatal(e) => Left(Option(e.getMessage).getOrElse(e.toString)) }
      }
    PathResult(
      evidence,
      estimates,
      requestedCount,
      rejectedCount,
      bfs.rounds,
      est.rounds,
      est.truncated
    )
  }
}
