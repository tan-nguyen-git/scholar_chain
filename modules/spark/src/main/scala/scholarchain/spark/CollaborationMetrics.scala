package scholarchain.spark

import scala.util.control.NonFatal

import org.apache.spark.sql.{DataFrame, Row, SparkSession}
import org.apache.spark.sql.expressions.Window
import org.apache.spark.sql.functions.*
import org.apache.spark.storage.StorageLevel

import scholarchain.core.json.Utf8Order
import scholarchain.core.model.{BridgeScore, ResearcherMetrics}
import upickle.default.writeJs

/**
 * Job 3 intermediate result.
 *
 * @param base
 *   one row per (window, researcher with >= 1 included work): `windowId, startYear, endYear,
 *   researcherId, works (array of struct(tc, workId)), sources, C, W, edgeDegree`
 * @param teamPairs
 *   distinct researcher pairs that share >= 1 work per window, with the number of shared works
 * @param memberships
 *   one row per (work, researcher) with the work's resolved team size
 */
final case class MetricsBase(base: DataFrame, teamPairs: DataFrame, memberships: DataFrame) {
  def release(): Unit = {
    base.unpersist(blocking = false)
    teamPairs.unpersist(blocking = false)
    val _ = memberships.unpersist(blocking = false)
  }
}

/**
 * Job 3: collaboration breadth and team-size statistics per researcher and window.
 *
 * Definitions (core `ResearcherMetrics`), all over the works whose year is in the window and the ER
 * researcher ids:
 *   - P = distinct works; C = distinct other researchers sharing >= 1 such work; T = sum over the
 *     works of (teamSize - 1); A = T / P; M = max over the works of (teamSize - 1), with every work
 *     reaching M listed; W = sum of `jointPublicationCount` over the researcher's coauthor edges.
 *   - `teamSize` is the number of DISTINCT researchers on the work after identity resolution: two
 *     mentions that resolve to one researcher count once. It is computed here from the job 1
 *     authorship, not read from the Hadoop `PublicationTeam` (which carries `exact-v1` ids).
 *   - C comes from the resolved teams, not from the edge table, so a team that Hadoop expanded into
 *     no pairs (oversize) still counts toward C and M. W comes from the edge table, so W <= T, with
 *     equality only if the graph lost nothing. Every component stays visible; there is no combined
 *     score.
 *
 * Cross-checks against the edge table (jobs 2): every edge must be supported by the resolved teams
 * (`EDGE_NOT_SUPPORTED_BY_TEAMS` is an invariant failure otherwise). Team pairs without a
 * candidate, edges with fewer joint works than the teams, and researcher-windows with coauthors
 * that have no edge are reported as counters (`TEAM_PAIRS_WITHOUT_CANDIDATE`,
 * `EDGES_WITH_FEWER_JOINT_THAN_TEAMS`, `RESEARCHER_WINDOWS_WITH_UNEDGED_COAUTHORS`), because they
 * measure what the Hadoop candidates did not cover.
 *
 * Operational notes:
 *   - Input: flat authorship (job 1), COAUTHOR_EDGES (job 2). Output: RESEARCHER_METRICS
 *     (ResearcherMetrics v1) per window, assembled after components and k-core.
 *   - Windows: the tiny window table is broadcast and joined on `year BETWEEN startYear AND
 *     endYear`, so every work is evaluated once per window that contains its year (a yearly window
 *     and an overlapping range window both see it). Works without a year are in no window.
 *   - Shuffles: a window function on `workId` (team size), a self join on `workId` (team pairs;
 *     cost is the sum of n^2/2 over the teams, at most 124,750 per work for the Hadoop cap of 500),
 *     a group by `(window, researcherId)` and group bys of the pair table.
 *   - Skew: the heavy key is a large team (`workId`) in the self join and a researcher with many
 *     works in the per-researcher list (bounded by P).
 *   - Cache: memberships, team pairs and the base table are persisted MEMORY_AND_DISK.
 *   - Driver: counts and up to 20 examples only.
 */
object CollaborationMetrics {
  val TransformationId = "spark.researcher-metrics"

  /** Team memberships and the window-expanded per-researcher aggregates. */
  def compute(
      ctx: RunContext,
      flat: DataFrame,
      edges: DataFrame,
      windows: DataFrame
  ): MetricsBase = {
    val byWork = Window.partitionBy("workId")
    val memberships = flat
      .filter(col("year").isNotNull)
      .groupBy("workId", "year", "researcherId")
      .agg(
        array_distinct(flatten(collect_list("sources"))).as("sources"),
        count(lit(1)).as("mentions")
      )
      .withColumn("teamSize", count(lit(1)).over(byWork))
      .persist(StorageLevel.MEMORY_AND_DISK)
    val membershipCount = memberships.count()
    ctx.count("TEAM_MEMBERSHIPS", membershipCount)
    ctx.count("TEAM_WORKS", memberships.select("workId").distinct().count())
    ctx.count("AUTHORSHIPS_WITHOUT_YEAR", flat.filter(col("year").isNull).count())
    val mentionsTotal = memberships.agg(sum("mentions")).head().getLong(0)
    ctx.count("MENTIONS_COLLAPSED_BY_IDENTITY", mentionsTotal - membershipCount)

    val inWindow = memberships.join(
      broadcast(windows),
      col("year") >= col("startYear") && col("year") <= col("endYear")
    )
    val grouped = inWindow
      .groupBy("windowId", "startYear", "endYear", "researcherId")
      .agg(
        collect_list(struct((col("teamSize") - 1).as("tc"), col("workId"))).as("works"),
        array_distinct(flatten(collect_list("sources"))).as("sources")
      )

    val m1 = memberships.select(col("workId"), col("year"), col("researcherId").as("r1"))
    val m2 = memberships.select(col("workId").as("w2"), col("researcherId").as("r2"))
    val teamPairs = m1
      .join(m2, col("workId") === col("w2") && col("r1") < col("r2"))
      .select(col("year"), col("r1").as("a"), col("r2").as("b"))
      .join(broadcast(windows), col("year") >= col("startYear") && col("year") <= col("endYear"))
      .groupBy("windowId", "a", "b")
      .agg(count(lit(1)).as("teamJoint"))
      .persist(StorageLevel.MEMORY_AND_DISK)
    val teamPairCount = teamPairs.count()
    ctx.count("TEAM_PAIRS", teamPairCount)

    val distinctCoauthors = teamPairs
      .select(col("windowId"), col("a").as("researcherId"))
      .union(teamPairs.select(col("windowId"), col("b").as("researcherId")))
      .groupBy("windowId", "researcherId")
      .agg(count(lit(1)).as("C"))
    val edgeRows = edges.select(
      col("_w").as("windowId"),
      col("researcherA").as("researcherId"),
      col("jointPublicationCount").as("j")
    )
    val edgeRowsB = edges.select(
      col("_w").as("windowId"),
      col("researcherB").as("researcherId"),
      col("jointPublicationCount").as("j")
    )
    val weighted = edgeRows
      .union(edgeRowsB)
      .groupBy("windowId", "researcherId")
      .agg(sum("j").as("W"), count(lit(1)).as("edgeDegree"))

    val base = grouped
      .join(distinctCoauthors, Seq("windowId", "researcherId"), "left")
      .join(weighted, Seq("windowId", "researcherId"), "left")
      .withColumn("C", coalesce(col("C"), lit(0L)))
      .withColumn("W", coalesce(col("W"), lit(0L)))
      .withColumn("edgeDegree", coalesce(col("edgeDegree"), lit(0L)))
      .persist(StorageLevel.MEMORY_AND_DISK)
    ctx.count("RESEARCHER_WINDOWS", base.count())

    // Cross-checks between the edge table (Hadoop candidates) and the resolved teams.
    val e = edges.select(
      col("_w").as("windowId"),
      col("researcherA").as("a"),
      col("researcherB").as("b"),
      col("jointPublicationCount").as("joint"),
      col("edgeId")
    )
    val edgeVsTeam = e.join(teamPairs, Seq("windowId", "a", "b"), "left")
    val unsupported =
      edgeVsTeam.filter(col("teamJoint").isNull || col("joint") > col("teamJoint"))
    ctx.check(
      "EDGE_NOT_SUPPORTED_BY_TEAMS",
      "edges with more joint works than the resolved teams contain, or a pair the teams do not have",
      unsupported.count(),
      unsupported.select("edgeId").limit(20).collect().toSeq.map(_.getString(0))
    )
    ctx.count(
      "EDGES_WITH_FEWER_JOINT_THAN_TEAMS",
      edgeVsTeam.filter(col("teamJoint").isNotNull && col("joint") < col("teamJoint")).count()
    )
    ctx.count(
      "TEAM_PAIRS_WITHOUT_CANDIDATE",
      teamPairs.join(e.select("windowId", "a", "b"), Seq("windowId", "a", "b"), "left_anti").count()
    )
    ctx.count(
      "RESEARCHER_WINDOWS_WITH_UNEDGED_COAUTHORS",
      base.filter(col("C") > col("edgeDegree")).count()
    )

    MetricsBase(base, teamPairs, memberships)
  }

  /**
   * Assembles `ResearcherMetrics` rows from the base table, the component id of each (window,
   * researcher) and its coreness. `communityId` and `bridge` are absent in this step.
   *
   * @param components
   *   `(windowId, researcherId, componentId)`
   * @param coreness
   *   `(windowId, researcherId, coreness)`
   * @param communityBridge
   *   `(windowId, researcherId, communityId, pc)` from job 6 and 7
   */
  def records(
      spark: SparkSession,
      ctx: RunContext,
      base: DataFrame,
      components: DataFrame,
      coreness: DataFrame,
      communityBridge: DataFrame
  ): RecordRows.Built = {
    val cfg = ctx.config
    val runId = cfg.runId
    val codeVersion = cfg.codeVersion
    val graphPolicy = cfg.graphPolicyVersion
    val joined = base
      .join(components, Seq("windowId", "researcherId"), "left")
      .join(coreness, Seq("windowId", "researcherId"), "left")
      .join(communityBridge, Seq("windowId", "researcherId"), "left")
    RecordRows.build(spark, joined, Schemas.researcherMetrics, Some("windowId")) { row =>
      try {
        val works = row.getSeq[Row](row.fieldIndex("works"))
        val teamCoauthors = works.map(w => w.getLong(0))
        val p = works.size.toLong
        val t = teamCoauthors.sum
        val m = if (teamCoauthors.isEmpty) 0L else teamCoauthors.max
        val maxIds = works
          .filter(_.getLong(0) == m)
          .map(_.getString(1))
          .toVector
          .sorted(using Utf8Order.ordering)
        val prov = Prov.of(
          Prov.sourcesOf(row.getSeq[Row](row.fieldIndex("sources"))),
          runId,
          TransformationId,
          codeVersion
        )
        val corenessIdx = row.fieldIndex("coreness")
        val rec = ResearcherMetrics(
          ResearcherMetrics.family.current,
          row.getAs[String]("researcherId"),
          row.getAs[Int]("startYear"),
          row.getAs[Int]("endYear"),
          graphPolicy,
          p,
          row.getAs[Long]("C"),
          t,
          ResearcherMetrics.expectedAverage(t, p),
          m,
          maxIds,
          row.getAs[Long]("W").toDouble,
          Option(row.getAs[String]("componentId")).getOrElse(""),
          Option(row.getAs[String]("communityId")),
          if (row.isNullAt(row.fieldIndex("pc"))) None
          else
            Some(
              BridgeScore(
                "participation-coefficient",
                Bridges.AlgorithmVersion,
                row.getAs[Double]("pc")
              )
            ),
          if (row.isNullAt(corenessIdx)) None else Some(row.getInt(corenessIdx)),
          prov
        )
        scholarchain.core.validation.Validation
          .validate(rec)
          .left
          .map(_.message)
          .map(r => writeJs(r))
      } catch { case NonFatal(e) => Left(Option(e.getMessage).getOrElse(e.toString)) }
    }
  }
}
