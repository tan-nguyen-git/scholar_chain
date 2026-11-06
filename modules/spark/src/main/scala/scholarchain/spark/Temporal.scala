package scholarchain.spark

import org.apache.spark.sql.{DataFrame, Row, SparkSession}
import org.apache.spark.sql.functions.*
import org.apache.spark.sql.types.*

import scholarchain.core.model.{TimeWindow, WindowKind}

/**
 * Job 9: temporal collaboration analysis across windows.
 *
 * Which windows are compared. Only CONSECUTIVE YEARLY SNAPSHOTS (year y and y+1, both configured)
 * whose `TimeWindow.comparable` is true (same inclusion rule). A range window (such as since-2015)
 * overlaps its yearly snapshots and has a different extent, so it is never compared with another
 * window. Each output row carries the `limitation` text, naming the inclusion rule.
 *
 * What is compared, per researcher present in both windows ("BOTH"; "PREV_ONLY" and "NEXT_ONLY"
 * rows are kept so departures and arrivals are counted, with null deltas):
 *   - change in distinct coauthors C, average team size A, maximum team size M;
 *   - change in participation coefficient and in cross-community degree;
 *   - component membership: size of the researcher's component in each window and the Jaccard
 *     overlap |P n N| / |P u N| of the two component member sets (P, N). The intersection counts
 *     researchers present in both windows that sit in the same component pair, which equals the
 *     true set intersection because a member of both sets is present in both windows;
 *   - community membership, by the same overlap method. Community ids differ between windows (an id
 *     is named by the window's smallest member), so communities are NOT tracked by id: the
 *     "community change" of a researcher is the Jaccard overlap between the member sets of the
 *     researcher's community in the previous and in the next window (1.0 = same members; always > 0
 *     because the researcher is in both sets). It describes the researcher's surroundings, not a
 *     continuing community.
 *
 * Export: [[TemporalTables]] turns the frames into core `WindowDelta` and `WindowPairSummary` rows,
 * written per pair (`pair=<prev>_<next>`) and listed in the S3 load manifest only.
 *
 * Operational notes: inputs are the metrics, bridge, component-summary and community-summary frames
 * of the run (already persisted); one self join of metrics on (researcherId) per window pair, two
 * aggregations for the overlaps (key = component pair, community pair). The window-pair table is
 * tiny and broadcast. Driver: counts only.
 */
object Temporal {

  /**
   * Pairs of consecutive comparable yearly windows, as `(prevWindowId, nextWindowId, limitation)`.
   */
  def windowPairs(windows: Vector[TimeWindow]): Vector[(String, String, String)] = {
    val yearly = windows.filter(_.kind == WindowKind.YearlySnapshot).sortBy(_.startYear)
    yearly.zip(yearly.drop(1)).collect {
      case (p, n) if n.startYear == p.startYear + 1 && TimeWindow.comparable(p, n) =>
        (
          AnalyticsConfig.idOf(p),
          AnalyticsConfig.idOf(n),
          s"consecutive yearly snapshots with the same inclusion rule ${p.inclusionRule}; " +
            "communities are not tracked by id across windows, community change is a member-set " +
            "overlap; conditional on the unvalidated identity policy"
        )
    }
  }

  /**
   * @param metrics
   *   ResearcherMetrics rows with `_w` (window id)
   * @param bridges
   *   BridgeMeasure rows with `_w`
   * @param components
   *   `(componentId, size)`
   * @param communities
   *   `(communityId, size)`
   * @return
   *   (researcher-level deltas, window-pair summary), both persisted by the caller if reused
   */
  def compute(
      spark: SparkSession,
      windows: Vector[TimeWindow],
      metrics: DataFrame,
      bridges: DataFrame,
      components: DataFrame,
      communities: DataFrame
  ): (DataFrame, DataFrame) = {
    val schema = StructType(
      Seq(
        StructField("prevW", StringType, true),
        StructField("nextW", StringType, true),
        StructField("limitation", StringType, true)
      )
    )
    val pairs = spark.createDataFrame(
      spark.sparkContext.parallelize(windowPairs(windows).map((p, n, l) => Row(p, n, l)), 1),
      schema
    )
    val compSize = components.select(col("componentId"), col("size").as("compSize"))
    val commSize = communities.select(col("communityId"), col("size").as("commSize"))
    val base = metrics
      .select(
        col(JsonRows.WindowCol).as("w"),
        col("researcherId"),
        col("distinctCoauthorCount").as("c"),
        col("averageCoauthorsPerPaper").as("a"),
        col("maximumCoauthorsOnOnePaper").as("m"),
        col("componentId"),
        col("communityId"),
        col("bridge.value").as("pc")
      )
      .join(
        bridges.select(
          col(JsonRows.WindowCol).as("w"),
          col("researcherId"),
          col("crossCommunityDegree").as("cross")
        ),
        Seq("w", "researcherId")
      )
      .join(compSize, Seq("componentId"))
      .join(commSize, Seq("communityId"))
    def side(tag: String): DataFrame =
      base.select(base.columns.map(c => col(c).as(s"${c}_$tag"))*)
    val prev = side("p")
    val next = side("n")
    val keys = pairs
      .join(prev.select(col("w_p"), col("researcherId_p").as("rid")), col("prevW") === col("w_p"))
      .select("prevW", "nextW", "limitation", "rid")
      .union(
        pairs
          .join(
            next.select(col("w_n"), col("researcherId_n").as("rid")),
            col("nextW") === col("w_n")
          )
          .select("prevW", "nextW", "limitation", "rid")
      )
      .distinct()
    val joined = keys
      .join(prev, col("prevW") === col("w_p") && col("rid") === col("researcherId_p"), "left")
      .join(next, col("nextW") === col("w_n") && col("rid") === col("researcherId_n"), "left")
    val both = col("c_p").isNotNull && col("c_n").isNotNull
    val withIds = joined.select(
      col("rid").as("researcherId"),
      col("prevW"),
      col("nextW"),
      col("limitation"),
      col("c_p"),
      col("c_n"),
      col("a_p"),
      col("a_n"),
      col("m_p"),
      col("m_n"),
      col("pc_p"),
      col("pc_n"),
      col("cross_p"),
      col("cross_n"),
      col("componentId_p"),
      col("componentId_n"),
      col("communityId_p"),
      col("communityId_n"),
      col("compSize_p"),
      col("compSize_n"),
      col("commSize_p"),
      col("commSize_n")
    )
    val compInter = withIds
      .filter(col("componentId_p").isNotNull && col("componentId_n").isNotNull)
      .groupBy("prevW", "componentId_p", "componentId_n")
      .agg(count(lit(1)).as("compInter"))
    val commInter = withIds
      .filter(col("communityId_p").isNotNull && col("communityId_n").isNotNull)
      .groupBy("prevW", "communityId_p", "communityId_n")
      .agg(count(lit(1)).as("commInter"))
    val deltas = withIds
      .join(compInter, Seq("prevW", "componentId_p", "componentId_n"), "left")
      .join(commInter, Seq("prevW", "communityId_p", "communityId_n"), "left")
      .select(
        col("prevW").as("prevWindowId"),
        col("nextW").as("nextWindowId"),
        col("researcherId"),
        when(both, lit("BOTH"))
          .when(col("c_p").isNotNull, lit("PREV_ONLY"))
          .otherwise(lit("NEXT_ONLY"))
          .as("presence"),
        when(both, col("c_n") - col("c_p")).as("deltaDistinctCoauthors"),
        when(both, col("a_n") - col("a_p")).as("deltaAverageTeamSize"),
        when(both, col("m_n") - col("m_p")).as("deltaMaxTeamSize"),
        when(both, col("pc_n") - col("pc_p")).as("deltaParticipation"),
        when(both, col("cross_n") - col("cross_p")).as("deltaCrossCommunityDegree"),
        col("compSize_p").as("componentSizePrev"),
        col("compSize_n").as("componentSizeNext"),
        when(
          both,
          col("compInter") / (col("compSize_p") + col("compSize_n") - col("compInter"))
        ).as("componentOverlap"),
        when(
          both,
          col("commInter") / (col("commSize_p") + col("commSize_n") - col("commInter"))
        ).as("communityOverlap"),
        col("limitation")
      )
    val agg = deltas
      .groupBy("prevWindowId", "nextWindowId")
      .agg(
        sum(when(col("presence") === "BOTH", 1L).otherwise(0L)).as("inBoth"),
        sum(when(col("presence") === "PREV_ONLY", 1L).otherwise(0L)).as("prevOnly"),
        sum(when(col("presence") === "NEXT_ONLY", 1L).otherwise(0L)).as("nextOnly"),
        avg("deltaDistinctCoauthors").as("meanDeltaC"),
        avg("deltaAverageTeamSize").as("meanDeltaA"),
        avg("deltaMaxTeamSize").as("meanDeltaM"),
        avg("deltaParticipation").as("meanDeltaPc"),
        avg("deltaCrossCommunityDegree").as("meanDeltaCross"),
        avg("componentOverlap").as("meanComponentOverlap"),
        avg("communityOverlap").as("meanCommunityOverlap")
      )
    // one row for EVERY comparable pair, also when both windows are empty (counts 0, means null)
    val summary = pairs
      .select(
        col("prevW").as("prevWindowId"),
        col("nextW").as("nextWindowId"),
        col("limitation")
      )
      .join(agg, Seq("prevWindowId", "nextWindowId"), "left")
      .select(
        col("prevWindowId"),
        col("nextWindowId"),
        coalesce(col("inBoth"), lit(0L)).as("inBoth"),
        coalesce(col("prevOnly"), lit(0L)).as("prevOnly"),
        coalesce(col("nextOnly"), lit(0L)).as("nextOnly"),
        col("meanDeltaC"),
        col("meanDeltaA"),
        col("meanDeltaM"),
        col("meanDeltaPc"),
        col("meanDeltaCross"),
        col("meanComponentOverlap"),
        col("meanCommunityOverlap"),
        col("limitation")
      )
    (deltas, summary)
  }
}

/** Core records of job 9. */
object TemporalTables {
  val TransformationId = "spark.temporal-delta"

  /** The pair key of every comparable pair, in order. */
  def pairKeys(windows: Vector[scholarchain.core.model.TimeWindow]): Vector[String] =
    Temporal
      .windowPairs(windows)
      .map((p, n, _) =>
        scholarchain.core.model.WindowPairKey
          .of(p, n)
          .fold(e => throw new IllegalArgumentException(e), k => k)
      )

  private def limitations(text: String): Vector[String] =
    Vector(
      text,
      "A delta describes two windows of a sparse sample; a researcher absent from a window may " +
        "simply have no work in it.",
      "Overlaps describe member sets of the researcher's component and community; communities " +
        "are not tracked by id."
    )

  def records(
      spark: SparkSession,
      ctx: RunContext,
      deltas: DataFrame,
      summary: DataFrame,
      sources: Vector[scholarchain.core.model.SourceRef]
  ): (RecordRows.Built, RecordRows.Built) = {
    import scala.util.control.NonFatal
    import scholarchain.core.model.{WindowDelta, WindowPairSummary, WindowPresence}
    import scholarchain.core.validation.Validation
    import upickle.default.writeJs
    val cfg = ctx.config
    val years = cfg.windows.map(w => AnalyticsConfig.idOf(w) -> w).toMap
    val identity = cfg.identityPolicyVersion
    val graph = cfg.graphPolicyVersion
    val runId = cfg.runId
    val code = cfg.codeVersion
    def key = concat_ws("_", col("prevWindowId"), col("nextWindowId")).as("pairKey")
    def optL(r: Row, c: String): Option[Long] =
      if (r.isNullAt(r.fieldIndex(c))) None else Some(r.getAs[Number](c).longValue())
    def optD(r: Row, c: String): Option[Double] =
      if (r.isNullAt(r.fieldIndex(c))) None else Some(r.getAs[Number](c).doubleValue())
    val d = RecordRows.build(
      spark,
      deltas.select(deltas.columns.map(col).toSeq :+ key*),
      Schemas.windowDelta,
      Some("pairKey")
    ) { row =>
      try {
        val p = years(row.getAs[String]("prevWindowId"))
        val n = years(row.getAs[String]("nextWindowId"))
        val presence = WindowPresence.values
          .find(_.wire == row.getAs[String]("presence"))
          .getOrElse(throw new IllegalArgumentException("unknown presence"))
        val rec = WindowDelta(
          WindowDelta.family.current,
          row.getAs[String]("researcherId"),
          row.getAs[String]("prevWindowId"),
          p.startYear,
          p.endYear,
          row.getAs[String]("nextWindowId"),
          n.startYear,
          n.endYear,
          identity,
          graph,
          presence,
          optL(row, "deltaDistinctCoauthors"),
          optD(row, "deltaAverageTeamSize"),
          optL(row, "deltaMaxTeamSize"),
          optD(row, "deltaParticipation"),
          optL(row, "deltaCrossCommunityDegree"),
          optL(row, "componentSizePrev"),
          optL(row, "componentSizeNext"),
          optD(row, "componentOverlap"),
          optD(row, "communityOverlap"),
          p.inclusionRule,
          limitations(row.getAs[String]("limitation")),
          Prov.of(sources, runId, TransformationId, code)
        )
        Validation.validate(rec).left.map(_.message).map(r => writeJs(r))
      } catch { case NonFatal(e) => Left(Option(e.getMessage).getOrElse(e.toString)) }
    }
    val s = RecordRows.build(
      spark,
      summary.select(summary.columns.map(col).toSeq :+ key*),
      Schemas.windowPairSummary,
      Some("pairKey")
    ) { row =>
      try {
        val p = years(row.getAs[String]("prevWindowId"))
        val n = years(row.getAs[String]("nextWindowId"))
        val rec = WindowPairSummary(
          WindowPairSummary.family.current,
          row.getAs[String]("prevWindowId"),
          p.startYear,
          p.endYear,
          row.getAs[String]("nextWindowId"),
          n.startYear,
          n.endYear,
          identity,
          graph,
          row.getAs[Long]("inBoth"),
          row.getAs[Long]("prevOnly"),
          row.getAs[Long]("nextOnly"),
          optD(row, "meanDeltaC"),
          optD(row, "meanDeltaA"),
          optD(row, "meanDeltaM"),
          optD(row, "meanDeltaPc"),
          optD(row, "meanDeltaCross"),
          optD(row, "meanComponentOverlap"),
          optD(row, "meanCommunityOverlap"),
          p.inclusionRule,
          limitations(row.getAs[String]("limitation")),
          Prov.of(sources, runId, TransformationId, code)
        )
        Validation.validate(rec).left.map(_.message).map(r => writeJs(r))
      } catch { case NonFatal(e) => Left(Option(e.getMessage).getOrElse(e.toString)) }
    }
    (d, s)
  }
}
