package scholarchain.spark

import scala.util.control.NonFatal

import org.apache.spark.sql.{DataFrame, Row, SparkSession}
import org.apache.spark.sql.expressions.Window
import org.apache.spark.sql.functions.*
import org.apache.spark.sql.types.*
import org.apache.spark.storage.StorageLevel

import scholarchain.core.ids.StableIds
import scholarchain.core.json.Utf8Order
import scholarchain.core.model.{AuthorshipRecord, CanonicalResearcher}
import scholarchain.core.validation.Validation
import upickle.default.writeJs

/**
 * Job 1 result.
 *
 * @param flat
 *   internal flat authorship (one row per author mention) used by the later jobs; persisted
 * @param authorship
 *   valid `AuthorshipRecord` rows (columns of [[Schemas.authorship]] plus `_w` = null)
 * @param researchers
 *   valid `CanonicalResearcher` rows
 * @param works
 *   the J09 `WorkRecord` rows, passed through unchanged
 */
final case class CanonicalResult(
    flat: DataFrame,
    authorship: DataFrame,
    researchers: DataFrame,
    works: DataFrame,
    topics: DataFrame,
    institutions: DataFrame
) {
  def release(): Unit = {
    flat.unpersist(blocking = false)
    authorship.unpersist(blocking = false)
    val _ = researchers.unpersist(blocking = false)
  }
}

/**
 * Job 1: canonical researcher, work, authorship, topic and institution tables.
 *
 * Inputs: the J09 `work`, `author-mention`, `topic` and `institution` families and the entity
 * resolution `ClusterAssignment` file ([[ExportReader]]). Spark never reparses raw data and never
 * infers a researcher id: it joins each author mention to its assignment.
 *
 * Unresolved mentions: entity resolution assigns EVERY mention a researcher id (an UNRESOLVED or
 * CONFLICT mention stays a one-mention researcher; it is not merged). A mention for which no
 * assignment exists is still preserved: it becomes its own one-mention researcher
 * (`scholarChainResearcherId(identityPolicyVersion, mentionId)`), keeps the self-assignment
 * reference `asg:...`, gets `matchConfidence = 0.0`, and is reported as the invariant failure
 * `MENTION_WITHOUT_ASSIGNMENT`. Nothing is dropped and nothing is merged.
 *
 * Operational notes:
 *   - Output tables: AUTHORSHIPS (AuthorshipRecord v1), CANONICAL_RESEARCHERS (CanonicalResearcher
 *     v1), WORKS (WorkRecord v1), TOPICS (Topic v1), INSTITUTIONS (Institution v1). No window, no
 *     Parquet partition columns; one directory per table under the run (SparkOutput.tableDir).
 *     VENUES is not produced: J09 has no venue family and a `WorkRecord` carries only `venueId`.
 *   - Join strategy: mention to assignment is a shuffle hash join on `mentionId` (a left join, so
 *     unassigned mentions survive); mention to work is a shuffle join on `workId`. Neither side is
 *     assumed small, so nothing is broadcast. Spark may broadcast a small side by its own size
 *     estimate (AQE); the code does not rely on it.
 *   - Aggregation: researchers are a `groupBy(researcherId)`. The per-researcher collected lists
 *     (names, source references) are bounded by the researcher's mention count; a researcher with
 *     very many mentions is a skew risk that lands in one task (documented, not yet observed).
 *   - Cache/persist: the flat authorship, authorship and researcher tables are persisted
 *     MEMORY_AND_DISK (each is read by several later jobs and the writer). No checkpoint.
 *   - Driver: counts and up to 20 example ids only.
 */
object CanonicalTables {
  val AuthorshipTransformation = "spark.canonical-authorship"
  val ResearcherTransformation = "spark.canonical-researcher"

  private def fld(n: String, t: DataType) = StructField(n, t, nullable = true)

  private val flatSchema = StructType(
    Seq(
      fld("workId", StringType),
      fld("mentionId", StringType),
      fld("researcherId", StringType),
      fld("position", IntegerType),
      fld("rawName", StringType),
      fld("sourceAuthorId", StringType),
      fld("institutionIds", ArrayType(StringType)),
      fld("matchDecisionId", StringType),
      fld("matchConfidence", DoubleType),
      fld("sources", ArrayType(Schemas.sourceRef)),
      fld("assigned", BooleanType)
    )
  )

  private def guarded(f: => ujson.Value): Either[String, ujson.Value] =
    try Right(f)
    catch { case NonFatal(e) => Left(Option(e.getMessage).getOrElse(e.toString)) }

  def build(
      spark: SparkSession,
      ctx: RunContext,
      mentions: DecodedInput,
      works: DecodedInput,
      assignments: DecodedInput,
      topics: DecodedInput,
      institutions: DecodedInput
  ): CanonicalResult = {
    val cfg = ctx.config
    val policy = cfg.identityPolicyVersion
    val runId = cfg.runId
    val codeVersion = cfg.codeVersion

    val m = mentions.frame.select(
      col("mentionId"),
      col("workId"),
      col("position"),
      col("rawName"),
      col("sourceAuthorId"),
      col("affiliationIds").as("institutionIds"),
      col("provenance.sources").as("m_sources")
    )
    val aAll = assignments.frame.select(
      col("mentionId"),
      col("researcherId").as("a_rid"),
      col("decisionId"),
      col("assignmentId"),
      col("confidence").as("a_conf"),
      col("provenance.sources").as("a_sources")
    )
    // Duplicate assignments for one mention are an input error; keep the smallest assignmentId so
    // the run is deterministic, and report the violation.
    val ranked = aAll.withColumn(
      "_rn",
      row_number().over(Window.partitionBy("mentionId").orderBy(col("assignmentId")))
    )
    val a = ranked.filter(col("_rn") === 1).drop("_rn")
    val dupAssignments = aAll.groupBy("mentionId").count().filter(col("count") > 1)
    ctx.check(
      "DUPLICATE_ASSIGNMENT_FOR_MENTION",
      "a mention has more than one ClusterAssignment; the smallest assignmentId was used",
      dupAssignments.count(),
      dupAssignments.select("mentionId").limit(20).collect().toSeq.map(_.getString(0))
    )

    val joined = m.join(a, Seq("mentionId"), "left")
    val assigned = joined
      .filter(col("a_rid").isNotNull)
      .select(
        col("workId"),
        col("mentionId"),
        col("a_rid").as("researcherId"),
        col("position"),
        col("rawName"),
        col("sourceAuthorId"),
        col("institutionIds"),
        coalesce(col("decisionId"), col("assignmentId")).as("matchDecisionId"),
        col("a_conf").as("matchConfidence"),
        array_distinct(array_union(col("m_sources"), col("a_sources"))).as("sources"),
        lit(true).as("assigned")
      )
    val unassignedIn = joined
      .filter(col("a_rid").isNull)
      .select(
        col("workId"),
        col("mentionId"),
        col("position"),
        col("rawName"),
        col("sourceAuthorId"),
        col("institutionIds"),
        col("m_sources")
      )
    val unassignedRdd = unassignedIn.rdd.mapPartitions { it =>
      it.map { r =>
        val mentionId = r.getAs[String]("mentionId")
        val rid = StableIds.unsafe(StableIds.scholarChainResearcherId(policy, mentionId))
        val asg = StableIds.unsafe(StableIds.clusterAssignmentId(policy, mentionId, rid))
        Row(
          r.getAs[String]("workId"),
          mentionId,
          rid,
          r.getAs[Int]("position"),
          r.getAs[String]("rawName"),
          r.getAs[String]("sourceAuthorId"),
          r.getSeq[String](r.fieldIndex("institutionIds")),
          asg,
          0.0,
          r.getSeq[Row](r.fieldIndex("m_sources")),
          false
        )
      }
    }
    val unassigned = spark.createDataFrame(unassignedRdd, flatSchema)

    val worksAgg = works.frame
      .groupBy("workId")
      .agg(min("year").as("year"), count(lit(1)).as("_n"))
    val workYear = worksAgg.select(col("workId"), col("year"), lit(true).as("workPresent"))
    val flat = assigned
      .unionByName(unassigned)
      .join(workYear, Seq("workId"), "left")
      .persist(StorageLevel.MEMORY_AND_DISK)

    // ---- authorship ------------------------------------------------------------------------
    val authBuilt = RecordRows.build(spark, flat, Schemas.authorship, None) { row =>
      guarded {
        val yearIdx = row.fieldIndex("year")
        val year = if (row.isNullAt(yearIdx)) None else Some(row.getInt(yearIdx))
        val prov = Prov.of(
          Prov.sourcesOf(row.getSeq[Row](row.fieldIndex("sources"))),
          runId,
          AuthorshipTransformation,
          codeVersion
        )
        val rec = AuthorshipRecord(
          AuthorshipRecord.family.current,
          row.getAs[String]("workId"),
          row.getAs[String]("mentionId"),
          row.getAs[String]("researcherId"),
          row.getAs[Int]("position"),
          year,
          row.getSeq[String](row.fieldIndex("institutionIds")).toVector,
          row.getAs[String]("matchDecisionId"),
          row.getAs[Double]("matchConfidence"),
          policy,
          prov
        )
        Validation
          .validate(rec)
          .fold(e => throw new IllegalArgumentException(e.message), writeJs(_))
      }
    }
    val authorship = authBuilt.valid.drop(JsonRows.WindowCol).persist(StorageLevel.MEMORY_AND_DISK)

    // ---- researchers -----------------------------------------------------------------------
    val perResearcher = flat
      .groupBy("researcherId")
      .agg(
        count(lit(1)).as("mentionCount"),
        min("matchConfidence").as("minConf"),
        collect_list("rawName").as("names"),
        array_distinct(flatten(collect_list("sources"))).as("sources"),
        collect_set(
          when(
            col("sourceAuthorId").isNotNull,
            concat_ws(
              "\u0001",
              col("sources").getItem(0).getField("datasetId"),
              col("sourceAuthorId")
            )
          )
        ).as("extIds")
      )
    val resBuilt = RecordRows.build(spark, perResearcher, Schemas.canonicalResearcher, None) {
      row =>
        guarded {
          val rid = row.getAs[String]("researcherId")
          val names = row.getSeq[String](row.fieldIndex("names"))
          val freq = names.groupBy(identity).toVector.map((n, v) => n -> v.size)
          val display = freq
            .sortWith((x, y) => x._2 > y._2 || (x._2 == y._2 && Utf8Order.lt(x._1, y._1)))
            .head
            ._1
          val ext = row
            .getSeq[String](row.fieldIndex("extIds"))
            .map(s => s.split("\u0001", 2))
            .collect { case Array(ds, key) => ds -> key }
            .groupBy(_._1)
            .collect { case (ds, ks) if ks.map(_._2).distinct.size == 1 => ds -> ks.head._2 }
          val prov = Prov.of(
            Prov.sourcesOf(row.getSeq[Row](row.fieldIndex("sources"))),
            runId,
            ResearcherTransformation,
            codeVersion
          )
          val rec = CanonicalResearcher(
            CanonicalResearcher.family.current,
            rid,
            display,
            RecordRows.sortedDistinct(names),
            if (rid.startsWith("orcid:")) Some(rid.stripPrefix("orcid:")) else None,
            ext,
            policy,
            row.getAs[Double]("minConf"),
            row.getAs[Long]("mentionCount"),
            prov
          )
          Validation
            .validate(rec)
            .fold(e => throw new IllegalArgumentException(e.message), writeJs(_))
        }
    }
    val researchers =
      resBuilt.valid.drop(JsonRows.WindowCol).persist(StorageLevel.MEMORY_AND_DISK)

    // ---- counters and referential integrity --------------------------------------------------
    val mentionCount = mentions.valid
    val authorshipCount = authorship.count()
    val researcherCount = researchers.count()
    ctx.count("MENTIONS", mentionCount)
    ctx.count("ASSIGNMENTS", assignments.valid)
    ctx.count("AUTHORSHIPS", authorshipCount)
    ctx.count("RESEARCHERS", researcherCount)
    ctx.count("RESEARCHERS_SINGLETON", researchers.filter(col("mentionCount") === 1L).count())
    ctx.count("RESEARCHERS_MERGED", researchers.filter(col("mentionCount") >= 2L).count())
    ctx.count("RESEARCHERS_ORCID_ID", researchers.filter(col("orcid").isNotNull).count())
    ctx.count("WORKS", works.valid)
    ctx.count("TOPICS", topics.valid)
    ctx.count("INSTITUTIONS", institutions.valid)

    val unassignedCount = unassignedIn.count()
    ctx.count("MENTIONS_WITHOUT_ASSIGNMENT", unassignedCount)
    ctx.check(
      "MENTION_WITHOUT_ASSIGNMENT",
      "author mentions with no ClusterAssignment; each was kept as its own one-mention researcher",
      unassignedCount,
      unassignedIn.select("mentionId").limit(20).collect().toSeq.map(_.getString(0))
    )
    val orphanAssign = assignments.frame
      .select("mentionId")
      .join(m.select("mentionId"), Seq("mentionId"), "left_anti")
    ctx.check(
      "ASSIGNMENT_WITHOUT_MENTION",
      "ClusterAssignments whose mention is not in the author-mention export",
      orphanAssign.count(),
      orphanAssign.limit(20).collect().toSeq.map(_.getString(0))
    )
    val noWork = flat.filter(col("workPresent").isNull)
    ctx.check(
      "AUTHORSHIP_POINTS_TO_MISSING_WORK",
      "author mentions whose work is not in the work export",
      noWork.count(),
      noWork.select("mentionId").limit(20).collect().toSeq.map(_.getString(0))
    )
    val dupWorks = worksAgg.filter(col("_n") > 1)
    ctx.check(
      "DUPLICATE_WORK_ID",
      "work ids that occur more than once in the work export",
      dupWorks.count(),
      dupWorks.select("workId").limit(20).collect().toSeq.map(_.getString(0))
    )
    val missingInst = flat
      .select(explode(col("institutionIds")).as("iid"))
      .distinct()
      .join(institutions.frame.select(col("institutionId").as("iid")), Seq("iid"), "left_anti")
    ctx.check(
      "AUTHORSHIP_POINTS_TO_MISSING_INSTITUTION",
      "institution ids on mentions that are not in the institution export",
      missingInst.count(),
      missingInst.limit(20).collect().toSeq.map(_.getString(0))
    )
    val missingResearcher = authorship
      .select("researcherId")
      .distinct()
      .join(researchers.select("researcherId"), Seq("researcherId"), "left_anti")
    ctx.check(
      "AUTHORSHIP_POINTS_TO_MISSING_RESEARCHER",
      "authorship records whose researcher is not in the researcher table",
      missingResearcher.count(),
      missingResearcher.limit(20).collect().toSeq.map(_.getString(0))
    )
    ctx.check(
      "MENTION_NOT_PRESERVED",
      "author mentions that did not become an authorship record",
      math.max(mentionCount - authorshipCount, 0L),
      Seq.empty
    )
    ctx.check(
      "AUTHORSHIP_RECORD_INVALID",
      "authorship rows rejected by the core validators",
      authBuilt.rejected.count(),
      authBuilt.rejected.limit(20).collect().toSeq.map(_.getString(0))
    )
    ctx.check(
      "RESEARCHER_RECORD_INVALID",
      "researcher rows rejected by the core validators",
      resBuilt.rejected.count(),
      resBuilt.rejected.limit(20).collect().toSeq.map(_.getString(0))
    )

    CanonicalResult(flat, authorship, researchers, works.frame, topics.frame, institutions.frame)
  }
}
