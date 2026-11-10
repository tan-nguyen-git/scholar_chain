package scholarchain.spark

import scala.util.control.NonFatal

import org.apache.spark.sql.{DataFrame, Row, SparkSession}
import org.apache.spark.sql.expressions.Window
import org.apache.spark.sql.functions.*

import scholarchain.core.ids.StableIds
import scholarchain.core.model.{PathStatus, SemanticSummary, SourceRef, SummaryKind, TimeWindow}
import upickle.default.writeJs

/**
 * Job 10: semantic-context preparation. Text for a later embedding stage (S08), rendered ONLY from
 * computed columns and source records.
 *
 * Every summary lists in `facts` each number or name it states (rendered exactly as in the text)
 * and in `sourceRecordIds` the records it draws on (researchers, works, `cae:` edges, `cc:`, `cm:`,
 * `pth:` ids), so a verifier can regenerate the text. The text is a deterministic function of the
 * input row: no randomness, no model call, no invented metric. Every summary carries the identity
 * policy version and, in its text, a statement that the identity policy is unvalidated.
 *
 * Volume (documented, configurable):
 *   - RESEARCHER_PROFILE: the top `summaryResearchersPerWindow` researchers of EACH window by
 *     distinct coauthors C (ties by researcher id). A cap, not a sample: the other researchers have
 *     no summary.
 *   - COMMUNITY: ALL communities of all windows.
 *   - COLLABORATION_PATH: the path-evidence rows whose status is FOUND. A path that is not FOUND
 *     (`DIFFERENT_COMPONENTS`, `NO_PATH_WITHIN_BOUND`) has no length, and core requires a positive
 *     path length for every collaboration-path record, so it is not emitted. Candidates and drops
 *     are counted ([[PathCandidates]], [[PathDroppedNotFound]]); emitted + dropped = candidates.
 *   - WORK: the `summaryWorks` works with the most author mentions (ties by work id); not windowed.
 *     A picked work with no publication year is not emitted, because core requires a window for
 *     every paper record and a missing year is never guessed. The ranking is NOT refilled from
 *     lower-ranked works: candidates and drops are counted ([[WorkCandidates]],
 *     [[WorkDroppedNoYear]]); emitted + dropped = candidates.
 *   - TOPIC: none. The DBLP cohort has no topics (topic export empty), so no topic summary exists;
 *     this is counted as `SEMANTIC_TOPIC_SUMMARIES = 0`, not invented.
 *
 * Operational notes: joins of the persisted metrics, bridge, component and community frames on id
 * columns (shuffle joins, nothing broadcast except the window table); one window function for the
 * top-N; text is built in `mapPartitions`. Output table SEMANTIC_SUMMARIES: one directory per
 * window for the windowed kinds and one directory without a window for works. Driver: counts only.
 */
object SemanticSummaries {
  val GeneratorVersion = "semantic-v1"
  val TransformationId = "spark.semantic-summary"

  /**
   * Path-evidence rows (with both researcher names) considered for a COLLABORATION_PATH summary.
   */
  val PathCandidates = "SEMANTIC_PATH_SUMMARY_CANDIDATES"

  /** Path candidates not emitted because their status is not FOUND (no positive path length). */
  val PathDroppedNotFound = "SEMANTIC_PATH_SUMMARIES_DROPPED_NOT_FOUND"

  /** Works picked by the top-N author-mention ranking, considered for a WORK summary. */
  val WorkCandidates = "SEMANTIC_WORK_SUMMARY_CANDIDATES"

  /** Work candidates not emitted because the work has no publication year (no window). */
  val WorkDroppedNoYear = "SEMANTIC_WORK_SUMMARIES_DROPPED_NO_YEAR"

  /**
   * Records the candidates and the rows `keep` rejects as counters, and returns only the kept rows.
   * A drop is a deliberate non-emission, not a validation rejection.
   *
   * Mechanism: two `count()` actions, the run's standard counter mechanism (see [[RunContext]]).
   * Each returns one Long to the driver and no row, so no driver-bound row action is taken. A Spark
   * accumulator was rejected: it would be incremented lazily inside a later write, and it is
   * re-incremented when a stage is retried or a frame is evaluated more than once (the valid and
   * rejected halves of a built table are separate actions), so its value would not be exact. The
   * dropped count is `candidates - kept`, where `kept` is `in.filter(keep)`, the same filter that
   * is returned; a row where `keep` is null is therefore counted as dropped, matching the filter,
   * so emitted + dropped = candidates holds by construction.
   */
  private[spark] def keepCounted(
      ctx: RunContext,
      in: DataFrame,
      keep: org.apache.spark.sql.Column,
      candidates: String,
      dropped: String
  ): DataFrame = {
    val kept = in.filter(keep)
    val n = in.count()
    val k = kept.count()
    ctx.count(candidates, n)
    ctx.count(dropped, n - k)
    kept
  }

  def unvalidated(identity: String): String =
    s"The researcher identities come from entity-resolution policy $identity, which has not been " +
      "validated against labelled data; researchers may be wrongly merged or split."

  private def fmt(d: Double): String = f"$d%.4f"

  private def build(
      spark: SparkSession,
      ctx: RunContext,
      in: DataFrame,
      windowCol: Option[String],
      sources: Vector[SourceRef]
  )(render: Row => (SummaryKind, String, String, Map[String, String], Vector[String])) = {
    val cfg = ctx.config
    val byId = cfg.windows.map(w => AnalyticsConfig.idOf(w) -> w).toMap
    val identity = cfg.identityPolicyVersion
    val graph = cfg.graphPolicyVersion
    val runId = cfg.runId
    val code = cfg.codeVersion
    RecordRows.build(spark, in, Schemas.semanticSummary, windowCol) { row =>
      try {
        val (kind, subject, text, facts, ids) = render(row)
        val window: Option[TimeWindow] = windowCol.map(c => byId(row.getAs[String](c)))
        SemanticSummary
          .create(
            kind,
            subject,
            window,
            identity,
            graph,
            text,
            facts,
            ids,
            GeneratorVersion,
            Prov.of(sources, runId, TransformationId, code)
          )
          .left
          .map(_.message)
          .map(r => writeJs(r))
      } catch { case NonFatal(e) => Left(Option(e.getMessage).getOrElse(e.toString)) }
    }
  }

  /** Windowed summaries (researcher, community, path), one frame with `_w`. */
  def windowed(
      spark: SparkSession,
      ctx: RunContext,
      researchers: DataFrame,
      metrics: DataFrame,
      bridges: DataFrame,
      componentSizes: DataFrame,
      communities: DataFrame,
      paths: DataFrame,
      sources: Vector[SourceRef]
  ): RecordRows.Built = {
    val cfg = ctx.config
    val identity = cfg.identityPolicyVersion
    val n = cfg.summaryResearchersPerWindow
    val statement = unvalidated(identity)
    val byId = cfg.windows.map(w => AnalyticsConfig.idOf(w) -> w).toMap
    def label(id: String): String = {
      val w = byId(id)
      s"${w.label} (${w.startYear}-${w.endYear})"
    }

    // ---- researcher profiles ---------------------------------------------------------------------
    val profileIn = metrics
      .join(researchers.select(col("researcherId"), col("displayName")), "researcherId")
      .join(
        bridges.select(
          col(JsonRows.WindowCol),
          col("researcherId"),
          col("crossCommunityDegree").as("cross")
        ),
        Seq(JsonRows.WindowCol, "researcherId")
      )
      .join(componentSizes.select(col("componentId"), col("size").as("compSize")), "componentId")
      .join(
        communities.select(col("communityId"), col("size").as("commSize")),
        "communityId"
      )
      .withColumn(
        "rk",
        row_number().over(
          Window
            .partitionBy(JsonRows.WindowCol)
            .orderBy(col("distinctCoauthorCount").desc, col("researcherId"))
        )
      )
      .filter(col("rk") <= n)
      .withColumnRenamed(JsonRows.WindowCol, "wid")
    val profiles = build(spark, ctx, profileIn, Some("wid"), sources) { row =>
      val w = label(row.getAs[String]("wid"))
      val id = row.getAs[String]("researcherId")
      val name = row.getAs[String]("displayName")
      val bridge = row.getAs[Row]("bridge")
      val coreIdx = row.fieldIndex("coreness")
      val coreness = if (row.isNullAt(coreIdx)) "unknown" else row.getInt(coreIdx).toString
      val facts = Map(
        "researcherId" -> id,
        "displayName" -> name,
        "window" -> w,
        "publicationCount" -> row.getAs[Long]("publicationCount").toString,
        "distinctCoauthorCount" -> row.getAs[Long]("distinctCoauthorCount").toString,
        "totalCoauthorOccurrences" -> row.getAs[Long]("totalCoauthorOccurrences").toString,
        "averageCoauthorsPerPaper" -> fmt(row.getAs[Double]("averageCoauthorsPerPaper")),
        "maximumCoauthorsOnOnePaper" -> row.getAs[Long]("maximumCoauthorsOnOnePaper").toString,
        "weightedDegree" -> fmt(row.getAs[Double]("weightedDegree")),
        "componentSize" -> row.getAs[Long]("compSize").toString,
        "coreness" -> coreness,
        "communitySize" -> row.getAs[Long]("commSize").toString,
        "participationCoefficient" -> fmt(bridge.getAs[Double]("value")),
        "crossCommunityDegree" -> row.getAs[Long]("cross").toString
      )
      val text =
        s"Researcher $name ($id) in window $w: ${facts("publicationCount")} publications, " +
          s"${facts("distinctCoauthorCount")} distinct coauthors, ${facts("totalCoauthorOccurrences")} " +
          s"coauthor occurrences, ${facts("averageCoauthorsPerPaper")} coauthors per paper on " +
          s"average, at most ${facts("maximumCoauthorsOnOnePaper")} coauthors on one paper, weighted " +
          s"degree ${facts("weightedDegree")}. The researcher is in a component of " +
          s"${facts("componentSize")} researchers with coreness $coreness, and in a community of " +
          s"${facts("communitySize")} researchers (participation coefficient " +
          s"${facts("participationCoefficient")}, ${facts("crossCommunityDegree")} coauthors in other " +
          s"communities). $statement"
      val ids = Vector(id, row.getAs[String]("componentId"), row.getAs[String]("communityId")) ++
        row.getSeq[String](row.fieldIndex("maximumTeamWorkIds"))
      (SummaryKind.ResearcherProfile, id, text, facts, ids)
    }

    // ---- communities -----------------------------------------------------------------------------
    val communityIn =
      communities.withColumnRenamed(JsonRows.WindowCol, "wid")
    val communityRows = build(spark, ctx, communityIn, Some("wid"), sources) { row =>
      val w = label(row.getAs[String]("wid"))
      val id = row.getAs[String]("communityId")
      val smallest = row.getAs[String]("smallestMemberId")
      val facts = Map(
        "communityId" -> id,
        "window" -> w,
        "size" -> row.getAs[Long]("size").toString,
        "smallestMemberId" -> smallest,
        "internalEdgeCount" -> row.getAs[Long]("internalEdgeCount").toString,
        "internalWeight" -> row.getAs[Long]("internalWeight").toString,
        "crossCommunityEdgeCount" -> row.getAs[Long]("crossCommunityEdgeCount").toString,
        "crossCommunityWeight" -> row.getAs[Long]("crossCommunityWeight").toString
      )
      val text =
        s"Community $id in window $w has ${facts("size")} researchers (smallest member id " +
          s"$smallest), ${facts("internalEdgeCount")} coauthor edges inside it (total joint " +
          s"publications ${facts("internalWeight")}) and ${facts("crossCommunityEdgeCount")} edges " +
          s"to other communities (total joint publications ${facts("crossCommunityWeight")}). " +
          "Communities are specific to this window and are not tracked across windows. " + statement
      (SummaryKind.Community, id, text, facts, Vector(id, smallest))
    }

    // ---- collaboration paths -----------------------------------------------------------------------
    val nameA = researchers.select(
      col("researcherId").as("researcherA"),
      col("displayName").as("nameA")
    )
    val nameB = researchers.select(
      col("researcherId").as("researcherB"),
      col("displayName").as("nameB")
    )
    val pathCandidates = paths
      .join(nameA, "researcherA")
      .join(nameB, "researcherB")
      .withColumnRenamed(JsonRows.WindowCol, "wid")
    // Only a FOUND path has a positive length; any other status has no valid core representation
    // as a collaboration-path record, so it is counted as dropped and not emitted.
    val pathIn = keepCounted(
      ctx,
      pathCandidates,
      col("status") === lit(PathStatus.Found.wire),
      PathCandidates,
      PathDroppedNotFound
    )
    val pathRows = build(spark, ctx, pathIn, Some("wid"), sources) { row =>
      val w = label(row.getAs[String]("wid"))
      val id = row.getAs[String]("pathId")
      val a = row.getAs[String]("researcherA")
      val b = row.getAs[String]("researcherB")
      val status = row.getAs[String]("status")
      val maxHops = row.getAs[Int]("maxHops")
      val hops = row.getSeq[Row](row.fieldIndex("hops"))
      // Defensive: the filter above admits FOUND only, and a FOUND path always has hops. A row that
      // breaks either is a validation rejection (counted by SEMANTIC_SUMMARY_INVALID), never text.
      require(
        status == PathStatus.Found.wire && hops.nonEmpty,
        s"collaboration-path summary $id needs status FOUND and at least one hop (status $status)"
      )
      val facts = Map(
        "pathId" -> id,
        "window" -> w,
        "researcherA" -> a,
        "researcherB" -> b,
        "nameA" -> row.getAs[String]("nameA"),
        "nameB" -> row.getAs[String]("nameB"),
        "status" -> status,
        "maxHops" -> maxHops.toString,
        "hopCount" -> hops.size.toString
      )
      val subject = s"${facts("nameA")} ($a) and ${facts("nameB")} ($b)"
      val steps = hops.map { h =>
        s"${h.getString(0)} and ${h.getString(1)} share ${h.getLong(3)} joint publication(s) " +
          s"(edge ${h.getString(2)}, works ${h.getSeq[String](4).mkString(", ")})"
      }
      val body = s"a shortest coauthorship path of ${hops.size} hop(s) was found (search bound " +
        s"$maxHops hops): ${steps.mkString("; ")}."
      val text = s"In window $w, between $subject: $body $statement"
      val nodeIds = row.getSeq[String](row.fieldIndex("nodeIds"))
      val ids = Vector(id, a, b) ++ nodeIds ++ hops.map(_.getString(2)) ++
        hops.flatMap(_.getSeq[String](4))
      (SummaryKind.CollaborationPath, id, text, facts, ids)
    }
    val all = Seq(profiles, communityRows, pathRows)
    RecordRows.Built(
      all.map(_.valid).reduce(_.unionByName(_)),
      all.map(_.rejected).reduce(_.unionByName(_))
    )
  }

  /** WORK summaries: the works with the most author mentions; no window. */
  def works(
      spark: SparkSession,
      ctx: RunContext,
      workTable: DataFrame,
      sources: Vector[SourceRef]
  ): RecordRows.Built = {
    val cfg = ctx.config
    val picked = workTable
      .withColumn("nAuthors", size(col("authors")))
      .withColumn(
        "rk",
        row_number().over(Window.orderBy(col("nAuthors").desc, col("workId")))
      )
      .filter(col("rk") <= cfg.summaryWorks)
    // A work with no publication year has no window, and core requires one for every paper record;
    // the year is never guessed, so the work is counted as dropped and not emitted.
    val dated = keepCounted(ctx, picked, col("year").isNotNull, WorkCandidates, WorkDroppedNoYear)
    build(spark, ctx, dated, None, sources) { row =>
      val id = row.getAs[String]("workId")
      val yearIdx = row.fieldIndex("year")
      // Defensive: the filter above admits dated works only. A null here is a validation
      // rejection (counted by SEMANTIC_WORK_SUMMARY_INVALID), never a rendered sentinel.
      require(!row.isNullAt(yearIdx), s"work summary $id needs a publication year")
      val year = row.getInt(yearIdx).toString
      val venueIdx = row.fieldIndex("venueId")
      val venue = if (row.isNullAt(venueIdx)) "none" else row.getString(venueIdx)
      val title = row.getAs[String]("title")
      val facts = Map(
        "workId" -> id,
        "title" -> title,
        "year" -> year,
        "venueId" -> venue,
        "authorMentions" -> row.getAs[Int]("nAuthors").toString
      )
      val text =
        s"Work $id: \"$title\", year $year, venue id $venue, ${facts("authorMentions")} author " +
          "mentions in the source record (counted before identity resolution)."
      (SummaryKind.Work, id, text, facts, Vector(id))
    }
  }

  /** Identity check used by tests: the stable id kind of a work subject. */
  private[spark] def isWork(id: String): Boolean = StableIds.isWorkId(id)
}
