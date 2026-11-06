package scholarchain.spark

import scala.util.control.NonFatal

import org.apache.spark.sql.{DataFrame, Row, SparkSession}
import org.apache.spark.sql.functions.*
import org.apache.spark.storage.StorageLevel

import scholarchain.core.model.CoauthorEdge
import upickle.default.writeJs

/**
 * Job 2 result.
 *
 * @param edges
 *   valid `CoauthorEdge` rows (columns of [[Schemas.coauthorEdge]] plus `_w`, the window id);
 *   persisted
 * @param occurrences
 *   distinct (work, researcher pair) occurrences after identity remap, persisted; the pair
 *   occurrences that exist before window aggregation. NOT edges.
 */
final case class GraphResult(edges: DataFrame, occurrences: DataFrame) {
  def release(): Unit = {
    edges.unpersist(blocking = false)
    val _ = occurrences.unpersist(blocking = false)
  }
}

/**
 * Job 2: the temporal weighted coauthorship graph.
 *
 * Reads Hadoop J08/J09 `CoauthorPairCandidate` records (bare core records, see [[ExportReader]]),
 * which carry the provisional `exact-v1` researcher ids, and maps them onto the entity-resolution
 * researcher ids:
 *   - A candidate carries the byline positions of its two researchers on the work (`positionA`,
 *     `positionB`). `mentionId = hash(workId, position)` is one-to-one with `(workId, position)`,
 *     so the candidate's mentions are found by joining the flat authorship (job 1) on
 *     `(workId, position)`. The `exact-v1` ids are not trusted and not used.
 *   - A candidate whose two mentions resolve to ONE researcher is a self-pair created by identity
 *     resolution: it is dropped and counted (`PAIR_SELF_DROPPED`), never turned into an edge.
 *   - A candidate with a mention that has no authorship row is counted (`PAIR_UNMAPPED`) and is an
 *     invariant failure.
 *   - The remapped pair is put in canonical order (smaller researcher id first, unsigned UTF-8 byte
 *     order, which is also Spark's string order), and collapsed to one occurrence per
 *     `(work, researcher A, researcher B)`: several `exact-v1` candidates of one work can map to
 *     the same ER pair.
 *   - An occurrence joins every configured window with `year BETWEEN startYear AND endYear`
 *     (windows are tiny and broadcast), and is aggregated to ONE edge per `(window, A, B)` with
 *     `jointPublicationCount` (distinct works), first and last collaboration year, and ALL the
 *     supporting work ids (`representativeWorkIds`, so `supportingWorksRef` is absent).
 *
 * Counters kept apart on purpose: raw pair occurrences, collapsed distinct occurrences and edges
 * are different quantities and must not be compared as if they were the same.
 *
 * Known incompleteness (not a Spark defect): Hadoop J08 emits no pairs for a team above
 * `maxTeamSize`, and a candidate names only the FIRST mention of each `exact-v1` researcher on a
 * work. Pairs that exist among the ER-resolved team but not among the candidates are counted in job
 * 3 as `TEAM_PAIRS_WITHOUT_CANDIDATE`.
 *
 * Operational notes:
 *   - Input: pair-candidate (CoauthorPairCandidate v1), flat authorship (job 1). Output:
 *     COAUTHOR_EDGES (CoauthorEdge v1) per window. Window columns: `windowId` in the path
 *     (`SparkOutput.tableDir`), `windowStartYear`/`windowEndYear` in the rows. No Parquet partition
 *     columns.
 *   - Joins: two shuffle hash joins of candidates to authorship, keys `(workId, position)`; the
 *     authorship side is large and is not broadcast. The window join is a broadcast nested-loop
 *     join with the tiny window table.
 *   - Shuffles: 2 joins + 1 aggregation (`workId, A, B`) + 1 aggregation (`window, A, B`).
 *   - Skew: the final aggregation key is a researcher pair, so the heavy key is the pair with the
 *     most joint works; its `collect_list` of work ids is bounded by that pair's joint count.
 *   - Cache: the occurrence table and the edge table are persisted MEMORY_AND_DISK because jobs 3,
 *     4 and 8 and the writer re-read them. No checkpoint (no iteration here).
 *   - Driver: counts and up to 20 examples only; the edge table is never collected.
 */
object CoauthorGraphBuilder {
  val TransformationId = "spark.coauthor-edge"

  def build(
      spark: SparkSession,
      ctx: RunContext,
      pairs: DecodedInput,
      flat: DataFrame,
      windows: DataFrame
  ): GraphResult = {
    val cfg = ctx.config
    val runId = cfg.runId
    val codeVersion = cfg.codeVersion
    val graphPolicy = cfg.graphPolicyVersion

    val ka = flat.select(
      col("workId").as("a_work"),
      col("position").as("a_pos"),
      col("researcherId").as("rA"),
      col("year").as("yA")
    )
    val kb = flat.select(
      col("workId").as("b_work"),
      col("position").as("b_pos"),
      col("researcherId").as("rB")
    )
    val p = pairs.frame.select(
      col("workId").as("p_work"),
      col("positionA").as("p_posA"),
      col("positionB").as("p_posB"),
      col("year").as("pairYear"),
      col("provenance.sources").as("psources")
    )
    // Registered with the run context as well as unpersisted below, so a throw between the two
    // does not leave it cached (unpersist is idempotent).
    val mapped = ctx.track(
      p
        .join(ka, col("p_work") === col("a_work") && col("p_posA") === col("a_pos"), "left")
        .join(kb, col("p_work") === col("b_work") && col("p_posB") === col("b_pos"), "left")
        .persist(StorageLevel.MEMORY_AND_DISK)
    )

    val resolved = col("rA").isNotNull && col("rB").isNotNull
    val raw = pairs.valid
    val unmapped = mapped.filter(!resolved)
    val unmappedCount = unmapped.count()
    val selfPairs = mapped.filter(resolved && col("rA") === col("rB")).count()
    val kept = mapped.filter(resolved && col("rA") =!= col("rB"))
    val keptCount = kept.count()
    val yearMismatch =
      kept.filter(col("yA").isNotNull && col("yA") =!= col("pairYear"))

    val occurrences = kept
      .select(
        col("p_work").as("workId"),
        least(col("rA"), col("rB")).as("a"),
        greatest(col("rA"), col("rB")).as("b"),
        col("pairYear").as("year"),
        col("psources")
      )
      .groupBy("workId", "a", "b")
      .agg(
        min("year").as("year"),
        array_distinct(flatten(collect_list("psources"))).as("sources")
      )
      .persist(StorageLevel.MEMORY_AND_DISK)
    val distinctOccurrences = occurrences.count()

    ctx.count("PAIR_OCCURRENCES_RAW", raw)
    ctx.count("PAIR_UNMAPPED", unmappedCount)
    ctx.count("PAIR_SELF_DROPPED", selfPairs)
    ctx.count("PAIR_OCCURRENCES_REMAPPED", keptCount)
    ctx.count("PAIR_OCCURRENCES_DISTINCT", distinctOccurrences)
    ctx.count("PAIR_OCCURRENCES_COLLAPSED", keptCount - distinctOccurrences)
    ctx.check(
      "PAIR_CANDIDATE_UNMAPPED",
      "pair candidates whose mention (workId, position) has no authorship record",
      unmappedCount,
      unmapped.select("p_work").limit(20).collect().toSeq.map(_.getString(0))
    )
    ctx.check(
      "PAIR_YEAR_DISAGREES_WITH_WORK",
      "pair candidates whose year differs from the work's year; the candidate year was used",
      yearMismatch.count(),
      yearMismatch.select("p_work").limit(20).collect().toSeq.map(_.getString(0))
    )
    mapped.unpersist(blocking = false)

    val perWindow = occurrences
      .join(
        broadcast(windows),
        col("year") >= col("startYear") && col("year") <= col("endYear")
      )
      .groupBy("windowId", "startYear", "endYear", "a", "b")
      .agg(
        count(lit(1)).as("joint"),
        min("year").as("first"),
        max("year").as("last"),
        collect_list("workId").as("works"),
        array_distinct(flatten(collect_list("sources"))).as("sources")
      )
    val built = RecordRows.build(spark, perWindow, Schemas.coauthorEdge, Some("windowId")) { row =>
      try {
        val prov = Prov.of(
          Prov.sourcesOf(row.getSeq[Row](row.fieldIndex("sources"))),
          runId,
          TransformationId,
          codeVersion
        )
        CoauthorEdge
          .create(
            row.getAs[String]("a"),
            row.getAs[String]("b"),
            row.getAs[Int]("startYear"),
            row.getAs[Int]("endYear"),
            graphPolicy,
            row.getAs[Long]("joint"),
            row.getAs[Int]("first"),
            row.getAs[Int]("last"),
            row.getSeq[String](row.fieldIndex("works")).toVector,
            None,
            prov
          )
          .left
          .map(_.message)
          .map(e => writeJs(e))
      } catch { case NonFatal(e) => Left(Option(e.getMessage).getOrElse(e.toString)) }
    }
    val edges = built.valid.persist(StorageLevel.MEMORY_AND_DISK)
    ctx.count("COAUTHOR_EDGES", edges.count())
    ctx.check(
      "COAUTHOR_EDGE_INVALID",
      "edge rows rejected by the core validators",
      built.rejected.count(),
      built.rejected.limit(20).collect().toSeq.map(_.getString(0))
    )
    GraphResult(edges, occurrences)
  }

  /**
   * Checks of the written edge table: canonical pair order, provenance present, collaboration years
   * inside the window, unique edge ids, endpoints and supporting works exist.
   */
  def checkEdges(
      ctx: RunContext,
      edges: DataFrame,
      researchers: DataFrame,
      works: DataFrame
  ): Unit = {
    val badOrder = edges.filter(col("researcherA") >= col("researcherB"))
    ctx.check(
      "COAUTHOR_EDGE_PAIR_ORDER",
      "edges whose researcherA is not smaller than researcherB",
      badOrder.count(),
      badOrder.select("edgeId").limit(20).collect().toSeq.map(_.getString(0))
    )
    val noProv = edges.filter(
      col("provenance").isNull || size(col("provenance.sources")) < 1 ||
        col("provenance.pipelineRunId").isNull
    )
    ctx.check(
      "COAUTHOR_EDGE_WITHOUT_PROVENANCE",
      "edges without a source record or pipeline run",
      noProv.count(),
      noProv.select("edgeId").limit(20).collect().toSeq.map(_.getString(0))
    )
    val badYears = edges.filter(
      col("firstCollaborationYear") < col("windowStartYear") ||
        col("lastCollaborationYear") > col("windowEndYear") ||
        col("firstCollaborationYear") > col("lastCollaborationYear") ||
        col("windowStartYear") > col("windowEndYear")
    )
    ctx.check(
      "COAUTHOR_EDGE_TIME_WINDOW_INVALID",
      "edges whose collaboration years are outside or inverted in their window",
      badYears.count(),
      badYears.select("edgeId").limit(20).collect().toSeq.map(_.getString(0))
    )
    val dupIds = edges.groupBy("edgeId").count().filter(col("count") > 1)
    ctx.check(
      "COAUTHOR_EDGE_DUPLICATE_ID",
      "edge ids that occur more than once",
      dupIds.count(),
      dupIds.select("edgeId").limit(20).collect().toSeq.map(_.getString(0))
    )
    val rid = researchers.select(col("researcherId").as("rid"))
    val endpoints = edges
      .select(col("researcherA").as("rid"))
      .union(edges.select(col("researcherB").as("rid")))
      .distinct()
    val orphan = endpoints.join(rid, Seq("rid"), "left_anti")
    ctx.check(
      "COAUTHOR_EDGE_ENDPOINT_MISSING_RESEARCHER",
      "edge endpoints that are not in the researcher table",
      orphan.count(),
      orphan.limit(20).collect().toSeq.map(_.getString(0))
    )
    val supportWorks = edges.select(explode(col("representativeWorkIds")).as("wid")).distinct()
    val missingWorks =
      supportWorks.join(works.select(col("workId").as("wid")), Seq("wid"), "left_anti")
    ctx.check(
      "COAUTHOR_EDGE_SUPPORT_WORK_MISSING",
      "supporting work ids that are not in the work table",
      missingWorks.count(),
      missingWorks.limit(20).collect().toSeq.map(_.getString(0))
    )
    val unsupported = edges.filter(size(col("representativeWorkIds")) < 1)
    ctx.check(
      "COAUTHOR_EDGE_WITHOUT_SUPPORT",
      "edges with no supporting work id",
      unsupported.count(),
      unsupported.select("edgeId").limit(20).collect().toSeq.map(_.getString(0))
    )
  }
}
