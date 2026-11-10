package scholarchain.spark

import scala.util.control.NonFatal

import org.apache.spark.sql.{DataFrame, Row, SparkSession}
import org.apache.spark.sql.functions.*

import scholarchain.core.json.{Json, Utf8Order}
import scholarchain.core.model.{
  CoauthorEdge,
  DistanceMetric,
  DynamoDbLoadManifest,
  EdgeType,
  GraphEdge,
  GraphNode,
  LoadTarget,
  NeptuneLoadFormat,
  NeptuneLoadManifest,
  NodeType,
  OutputTable,
  OutputTableRef,
  Provenance,
  S3LoadManifest,
  S3VectorsLoadManifest,
  SourceRef
}
import scholarchain.core.validation.Validation
import upickle.default.{ReadWriter, writeJs}

/**
 * Job 11, graph export: GraphNode and GraphEdge tables, and the load manifests.
 *
 * Tables (Parquet, core layout):
 *   - NODES, no window: one `Researcher` node per canonical researcher, one `Work` node per work,
 *     one `Topic` and one `Institution` node per exported topic and institution (none in the DBLP
 *     cohort). `nodeId` is the entity's own stable id. Venue and AuthorMention nodes are not
 *     exported (no venue table; mentions are the supporting records of AUTHORED edges).
 *   - EDGES, no window: `AUTHORED` (researcher to work), one per (researcher, work), supported by
 *     the researcher's mention ids on that work.
 *   - EDGES, one directory per window: `COAUTHORED_WITH` built with `GraphEdge.fromCoauthorEdge`,
 *     so the edge carries the joint count, first and last year and the window years as properties.
 *
 * Edge ids: COAUTHORED_WITH `GraphEdge.edgeId` is window-scoped in core, so the same researcher
 * pair with the same supporting works has a different id in each window. The run checks this as the
 * invariant `GRAPH_EDGE_IDS_SHARED_ACROSS_WINDOWS` (must be 0).
 *
 * Load manifests (manifests only, nothing is loaded): Neptune (NODES and EDGES), DynamoDB (analytic
 * tables), S3 Vectors (SEMANTIC_SUMMARIES) and S3 (all tables), written by
 * `SparkOutput.loadManifestPath`. They hold logical names from [[LoadNames]] (placeholders), the
 * written tables with their row counts READ BACK from the Parquet files, the windows, and the
 * identity and graph policy versions. The embedding dimension is a placeholder until the embedding
 * stage fixes it.
 *
 * Operational notes: node and edge rows are built in `mapPartitions` from persisted frames; one
 * aggregation for AUTHORED (`researcherId, workId`); no shuffle for the node tables. Driver:
 * counts.
 */
object GraphExport {
  val NodeTransformation = "spark.graph-node"
  val EdgeTransformation = "spark.graph-edge"
  val ManifestTransformation = "spark.load-manifest"

  /**
   * The SemanticSummary fields the S3 Vectors load manifest declares filterable. Only `kind` is
   * declared (human decision 12, Phase 7): no vector index's `filterFields` contains
   * `identityPolicyVersion` or `graphPolicyVersion`, so a filter on either would be refused at
   * query time. Both policy versions are still written on every summary as plain, non-filterable
   * fields.
   */
  val VectorFilterableMetadata: Vector[String] = Vector("kind")

  private def fail(e: Throwable): Left[String, ujson.Value] =
    Left(Option(e.getMessage).getOrElse(e.toString))

  private def sourcesOf(row: Row, col: String): Vector[SourceRef] =
    Prov.sourcesOf(row.getSeq[Row](row.fieldIndex(col)))

  def spec(cfg: AnalyticsConfig): scholarchain.core.model.AlgorithmSpec =
    scholarchain.core.model.AlgorithmSpec(
      "graph-export-and-semantic-context",
      "v1",
      Map(
        "summaryResearchersPerWindow" -> cfg.summaryResearchersPerWindow.toString,
        "summaryWorks" -> cfg.summaryWorks.toString,
        "temporalWindows" -> "consecutive yearly snapshots only"
      ),
      None,
      deterministic = true,
      None,
      Vector(
        "Researcher profile summaries cover only the top researchers by distinct coauthors per " +
          "window, work summaries only the works with most author mentions; topics are empty in " +
          "the DBLP cohort and no topic summary exists.",
        "A work summary is not emitted for a picked work with no publication year, and a " +
          "collaboration-path summary is not emitted for a path whose status is not FOUND; core " +
          "has no valid representation for either. Both are counted " +
          s"(${SemanticSummaries.WorkDroppedNoYear}, ${SemanticSummaries.PathDroppedNotFound}).",
        "Summaries and graph rows are conditional on the unvalidated identity policy " +
          cfg.identityPolicyVersion + ".",
        "Temporal deltas compare consecutive yearly snapshots only and are written per window pair."
      )
    )

  /** Node rows of all four node types. */
  def nodes(
      spark: SparkSession,
      ctx: RunContext,
      researchers: DataFrame,
      works: DataFrame,
      topics: DataFrame,
      institutions: DataFrame
  ): RecordRows.Built = {
    val cfg = ctx.config
    val runId = cfg.runId
    val code = cfg.codeVersion
    val identity = cfg.identityPolicyVersion
    def node(
        row: Row,
        id: String,
        tpe: NodeType,
        label: String,
        props: Map[String, String]
    ): Either[String, ujson.Value] =
      try {
        val prov =
          Prov.of(sourcesOf(row, "sources"), runId, NodeTransformation, code)
        Validation
          .validate(
            GraphNode(GraphNode.family.current, id, tpe, label, props, prov)
          )
          .left
          .map(_.message)
          .map(n => writeJs(n))
      } catch { case NonFatal(e) => fail(e) }
    def opt(row: Row, c: String): Option[String] =
      if (row.isNullAt(row.fieldIndex(c))) None else Some(row.get(row.fieldIndex(c)).toString)

    val r = researchers.withColumn("sources", col("provenance.sources"))
    val researcherNodes = RecordRows.build(spark, r, Schemas.graphNode, None) { row =>
      node(
        row,
        row.getAs[String]("researcherId"),
        NodeType.Researcher,
        row.getAs[String]("displayName"),
        Map(
          "identityPolicyVersion" -> identity,
          "mentionCount" -> row.getAs[Long]("mentionCount").toString,
          "resolutionConfidence" -> row.getAs[Double]("resolutionConfidence").toString
        ) ++ opt(row, "orcid").map("orcid" -> _)
      )
    }
    val w = works.withColumn("sources", col("provenance.sources"))
    val workNodes = RecordRows.build(spark, w, Schemas.graphNode, None) { row =>
      node(
        row,
        row.getAs[String]("workId"),
        NodeType.Work,
        row.getAs[String]("title"),
        Map("source" -> row.getAs[String]("source")) ++ opt(row, "year").map("year" -> _) ++
          opt(row, "venueId").map("venueId" -> _) ++ opt(row, "doi").map("doi" -> _)
      )
    }
    val t = topics.withColumn("sources", col("provenance.sources"))
    val topicNodes = RecordRows.build(spark, t, Schemas.graphNode, None) { row =>
      node(
        row,
        row.getAs[String]("topicId"),
        NodeType.Topic,
        row.getAs[String]("name"),
        Map("taxonomy" -> row.getAs[String]("taxonomy"))
      )
    }
    val i = institutions.withColumn("sources", col("provenance.sources"))
    val institutionNodes = RecordRows.build(spark, i, Schemas.graphNode, None) { row =>
      node(
        row,
        row.getAs[String]("institutionId"),
        NodeType.Institution,
        row.getAs[String]("name"),
        Map.empty
      )
    }
    val all = Seq(researcherNodes, workNodes, topicNodes, institutionNodes)
    RecordRows.Built(
      all.map(_.valid).reduce(_.unionByName(_)),
      all.map(_.rejected).reduce(_.unionByName(_))
    )
  }

  /**
   * AUTHORED edges.
   *
   * @param flat
   *   flat authorship `(researcherId, workId, mentionId, position, year, sources, ...)`
   */
  def authoredEdges(spark: SparkSession, ctx: RunContext, flat: DataFrame): RecordRows.Built = {
    val cfg = ctx.config
    val runId = cfg.runId
    val code = cfg.codeVersion
    val graph = cfg.graphPolicyVersion
    val grouped = flat
      .groupBy("researcherId", "workId")
      .agg(
        collect_list("mentionId").as("mentions"),
        min("position").as("position"),
        min("year").as("year"),
        array_distinct(flatten(collect_list("sources"))).as("sources")
      )
    RecordRows.build(spark, grouped, Schemas.graphEdge, None) { row =>
      try {
        val yearIdx = row.fieldIndex("year")
        val props = Map("firstPosition" -> row.getInt(row.fieldIndex("position")).toString) ++
          (if (row.isNullAt(yearIdx)) Map.empty else Map("year" -> row.getInt(yearIdx).toString))
        GraphEdge
          .create(
            EdgeType.Authored,
            row.getAs[String]("researcherId"),
            row.getAs[String]("workId"),
            graph,
            row.getSeq[String](row.fieldIndex("mentions")).toVector,
            props,
            Prov.of(sourcesOf(row, "sources"), runId, EdgeTransformation, code)
          )
          .left
          .map(_.message)
          .map(e => writeJs(e))
      } catch { case NonFatal(e) => fail(e) }
    }
  }

  /** COAUTHORED_WITH edges of all windows, `_w` = window id. `edges` are the CoauthorEdge rows. */
  def coauthoredEdges(spark: SparkSession, ctx: RunContext, edges: DataFrame): RecordRows.Built = {
    val cfg = ctx.config
    val runId = cfg.runId
    val code = cfg.codeVersion
    RecordRows.build(
      spark,
      edges.withColumn("srcs", col("provenance.sources")),
      Schemas.graphEdge,
      Some(JsonRows.WindowCol)
    ) { row =>
      try {
        val ce = Json
          .decode[CoauthorEdge](ujson.write(JsonRows.toJson(Schemas.coauthorEdge, row)))
          .left
          .map(_.message)
        ce.flatMap { e =>
          GraphEdge
            .fromCoauthorEdge(e, Prov.of(sourcesOf(row, "srcs"), runId, EdgeTransformation, code))
            .left
            .map(_.message)
            .map(g => writeJs(g))
        }
      } catch { case NonFatal(e) => fail(e) }
    }
  }

  /** Writes the four load manifests; returns their paths. */
  def loadManifests(
      spark: SparkSession,
      cfg: AnalyticsConfig,
      refs: Vector[OutputTableRef],
      sources: Vector[SourceRef],
      write: (String, String) => Unit
  ): Vector[String] = {
    val names = cfg.loadNames
    val windowIds = cfg.windowIds
    val prov: Provenance =
      Prov.of(sources, cfg.runId, ManifestTransformation, cfg.codeVersion)
    def path(t: LoadTarget): String = scholarchain.core.model.SparkOutput
      .loadManifestPath(cfg.outputRoot, t, cfg.graphPolicyVersion, cfg.runId)
      .fold(e => throw new IllegalArgumentException(e), identity)
    def emit[A: ReadWriter](
        target: LoadTarget,
        a: scholarchain.core.validation.Validated[A]
    ): String = {
      val v = a.fold(
        e => throw new IllegalStateException(s"$target manifest invalid: ${e.message}"),
        identity
      )
      val p = path(target)
      write(p, Json.encodePretty(v).fold(e => throw new IllegalStateException(e.message), identity))
      p
    }
    def only(allowed: Set[OutputTable]): Vector[OutputTableRef] = refs.filter(r => allowed(r.table))
    val idPolicy = cfg.identityPolicyVersion
    val graph = cfg.graphPolicyVersion
    Vector(
      emit(
        LoadTarget.Neptune,
        Validation.validate(
          NeptuneLoadManifest(
            NeptuneLoadManifest.family.current,
            names.graphName,
            NeptuneLoadFormat.OpenCypherCsv,
            idPolicy,
            graph,
            windowIds,
            only(Set(OutputTable.Nodes, OutputTable.Edges)),
            prov
          )
        )
      ),
      emit(
        LoadTarget.DynamoDb,
        Validation.validate(
          DynamoDbLoadManifest(
            DynamoDbLoadManifest.family.current,
            names.dynamoTable,
            "recordKey",
            Some("windowId"),
            idPolicy,
            graph,
            windowIds,
            only(DynamoDbLoadManifest.Allowed),
            prov
          )
        )
      ),
      emit(
        LoadTarget.S3Vectors,
        Validation.validate(
          S3VectorsLoadManifest(
            S3VectorsLoadManifest.family.current,
            names.vectorIndex,
            names.embeddingDimension,
            DistanceMetric.Cosine,
            None,
            VectorFilterableMetadata,
            idPolicy,
            graph,
            windowIds,
            only(Set(OutputTable.SemanticSummaries)),
            prov
          )
        )
      ),
      emit(
        LoadTarget.S3,
        Validation.validate(
          S3LoadManifest(
            S3LoadManifest.family.current,
            names.bucket,
            names.keyPrefix,
            idPolicy,
            graph,
            windowIds,
            refs.sortBy(r => (r.table.wire, r.windowId.getOrElse("")))(using
              Ordering.Tuple2(Utf8Order.ordering, Utf8Order.ordering)
            ),
            prov
          )
        )
      )
    )
  }
}
