package scholarchain.spark

import java.nio.charset.StandardCharsets

import org.apache.hadoop.fs.Path
import org.apache.spark.sql.{DataFrame, SparkSession}
import org.apache.spark.sql.functions.*
import org.apache.spark.storage.StorageLevel

import scala.util.chaining.*

import scholarchain.spark.Lineage.cutLineage

import scholarchain.core.ids.StableIds
import scholarchain.core.json.Json
import scholarchain.core.model.{
  AnalyticsInput,
  ExportFamily,
  InvariantFailure,
  OutputTable,
  OutputTableRef,
  Provenance,
  SnapshotRef,
  SourceRef,
  SparkOutput,
  SparkRunManifest
}

/**
 * What a finished run returns.
 *
 * @param manifestPath
 *   where `_spark-manifest.json` was written
 * @param iterations
 *   rounds used by each iterative algorithm, keyed `CONNECTED_COMPONENTS` and `K_CORE`
 */
final case class RunResult(
    manifest: SparkRunManifest,
    manifestPath: String,
    iterations: Map[String, Int]
)

/**
 * The Phase 6 Spark run: jobs 1 to 11 (canonical tables, coauthor graph, metrics, components,
 * k-core, communities, bridges, paths, temporal deltas, semantic summaries, graph export), output
 * tables, invariant checks, load manifests and the run manifest, as one reproducible run.
 *
 * Row-to-ER-run link: rows carry the Spark run id and the identity policy version, not the
 * entity-resolution run id. The run manifest is the link: its `cluster-assignment` input records
 * the ER run id (`producerRunId`, read from the provenance of the consumed assignments) and the
 * identity policy. The link is guaranteed by a REFUSAL before any output is written: after the
 * input families have been read and their counts and identity labels inspected, the run throws when
 * the cluster-assignment input holds no valid record. A second, DEFENSIVE throw covers an
 * assignment without a readable run id; core's Provenance validator makes that unreachable for
 * valid records, and it is kept only so that the run id is never fabricated. Nothing downstream
 * re-checks the manifest, because the manifest is built from the same values.
 *
 * Identity: every output is conditional on the entity-resolution policy named in the config
 * (`er-researcher-v1` is provisional and has no human-validated labels). The policy version is on
 * every record that has a field for it, in every table path (`graph=<graphPolicyVersion>`), and in
 * the run manifest. Spark never reparses raw data; its only inputs are the J09 export files and the
 * ER cluster-assignment file.
 *
 * Job order and data flow (all windows at once, window id in every join key):
 * {{{
 * J09 families + cluster-assignments --(ExportReader)--> decoded, verified frames
 *   job 1 CanonicalTables        -> flat authorship, AUTHORSHIPS, CANONICAL_RESEARCHERS, WORKS, TOPICS, INSTITUTIONS
 *   job 2 CoauthorGraphBuilder   -> COAUTHOR_EDGES
 *   job 3 CollaborationMetrics   -> per (window, researcher) P, C, T, A, M, W (assembled after 4 and 8)
 *   job 4 ConnectedComponents    -> CONNECTED_COMPONENTS, COMPONENT_SUMMARIES
 *   job 8 KCore                  -> coreness in RESEARCHER_METRICS, K_CORE_SUMMARIES
 * }}}
 *
 * Operational notes (also in the scaladoc of each job):
 *   - Shuffle partitions: `spark.sql.shuffle.partitions` is set from `shufflePartitions` when
 *     given; adaptive query execution is left at the Spark default. No repartition is called except
 *     the output `coalesce`.
 *   - Broadcast: only the tiny window table. The edge table, authorship and team tables are never
 *     broadcast.
 *   - Persist/checkpoint: see the jobs. Iterative jobs register persisted frames with the run
 *     context as they are created. Non-iterative builders return result objects whose release
 *     actions the run registers immediately after each builder returns; those results are released
 *     in the run's `finally`, including when a later job fails. A failure inside a builder before
 *     it returns is handled by that builder's own cleanup. The jobs also unpersist their own
 *     intermediate frames on the success path.
 *   - Run-level cuts: the node table (`nodes`), the edge table of jobs 4 and 8 (`edgesN`) and the
 *     wide edge table of jobs 6, 7 and 5 (`edgeFull`) are projections of persisted frames of jobs 1
 *     to 3. Each is cut ONCE with `Lineage.cut` (an eager checkpoint, rebuilt from the checkpointed
 *     RDD), then persisted and registered with the run context, so that no plan of a later job
 *     nests the lineage of the graph builder (the explain strings of the record builds were up to
 *     84 MB on the 10k cohort without it). The cuts keep the partition count of their source.
 *   - Driver memory: counters, up to 20 example ids per invariant, one row per window for the
 *     per-window counters, the manifests, and up to `auditSampleSize` rows per table for the audit.
 *     No table is collected, so the driver memory need does not grow with the graph.
 *   - Inputs and outputs are listed in the run manifest with record counts.
 */
object AnalyticsRun {
  val RunTransformationId = "spark.analytics-run"

  private def counterKey(prefix: String, windowId: String): String =
    s"${prefix}_${windowId.toUpperCase.replace('-', '_')}"

  def run(spark: SparkSession, cfg: AnalyticsConfig): RunResult = {
    cfg.validatePolicies()
    val ctx = new RunContext(cfg)
    val checkpoint = cfg.checkpointDir.getOrElse(
      s"${cfg.outputRoot.stripSuffix("/")}/analytics/${SparkOutput.Version}/_state/" +
        s"graph=${cfg.graphPolicyVersion}/run=${cfg.runId}/checkpoint"
    )
    spark.sparkContext.setCheckpointDir(checkpoint)
    cfg.shufflePartitions.foreach(n => spark.conf.set("spark.sql.shuffle.partitions", n.toString))

    // ---- inputs ----------------------------------------------------------------------------
    val loc = cfg.exportInput
    val families =
      ExportReader.Families.map((f, k) => f -> ExportReader.readFamily(spark, loc, f, k)).toMap
    val assignments = ExportReader.readJsonl(spark, cfg.assignmentsPath, RecordKind.Assignment)
    val allInputs = families.values.toVector :+ assignments
    var runFailure: Throwable = null
    try {
      val workIn = families(ExportFamily.Work)
      val mentionIn = families(ExportFamily.AuthorMention)
      val teamIn = families(ExportFamily.Team)
      val pairIn = families(ExportFamily.PairCandidate)
      val topicIn = families(ExportFamily.Topic)
      val instIn = families(ExportFamily.Institution)

      families.foreach { (family, in) =>
        ctx.count(s"INPUT_RECORDS_${family.wire}", in.valid)
        ctx.check(
          s"INPUT_LINES_REJECTED_${family.wire}",
          s"lines of the ${family.wire} export rejected by the core codec",
          in.rejected,
          in.rejectExamples
        )
      }
      ctx.count("INPUT_RECORDS_CLUSTER_ASSIGNMENT", assignments.valid)
      ctx.check(
        "INPUT_LINES_REJECTED_CLUSTER_ASSIGNMENT",
        "lines of the cluster-assignment file rejected by the core codec",
        assignments.rejected,
        assignments.rejectExamples
      )

      // Results under different identity policies must not be mixed.
      val policies = boundedLabels(
        assignments.frame.select("identityPolicyVersion"),
        "identity policy labels of the cluster assignments"
      ).toSet
      if (policies.nonEmpty && policies != Set(cfg.identityPolicyVersion))
        throw new IllegalStateException(
          s"cluster assignments carry identity policy ${policies.toVector.sorted.mkString(",")}, " +
            s"the run is configured for ${cfg.identityPolicyVersion}"
        )
      val erRuns = boundedLabels(
        assignments.frame.select(col("provenance.pipelineRunId")),
        "entity-resolution run ids of the cluster assignments"
      ).sorted
      ctx.check(
        "ASSIGNMENTS_FROM_MULTIPLE_RUNS",
        "cluster assignments come from more than one entity-resolution run",
        if (erRuns.size > 1) erRuns.size.toLong else 0L,
        erRuns
      )
      // REFUSAL, before any output is written (N1, N3). An entity-resolution run that failed its
      // own invariants leaves a complete decisions file and an EMPTY cluster-assignments file
      // behind; without these two throws Spark would complete and invent a one-mention researcher
      // per mention with confidence 0.0, and no output row could be linked to an ER run.
      if (assignments.valid == 0L)
        throw new IllegalStateException(
          s"cluster-assignment input ${assignments.uri} holds no valid record " +
            s"(${assignments.rawLines} lines read, ${assignments.rejected} rejected): refusing to " +
            "run, because every mention would become its own researcher. Check that the " +
            "entity-resolution run completed and wrote cluster-assignments.jsonl."
        )
      // DEFENSIVE (FIND-1): with valid records this cannot fire, because core's Provenance
      // validator requires a non-blank pipelineRunId on every record, so `erRuns` can only be
      // empty when the frame is empty, which the refusal above already caught. It is kept because
      // `erRunId` must never be fabricated (review-2 N2) and a silent `head` on an empty list
      // would be an ArrayIndexOutOfBounds instead of an explanation.
      val erRunId: String = erRuns.headOption.getOrElse(
        throw new IllegalStateException(
          s"no entity-resolution run id could be read from ${assignments.uri}: refusing to run, " +
            "because the run manifest could not link the outputs to an ER run"
        )
      )
      ctx.count("ER_RUNS", erRuns.size.toLong)
      val pairPolicies = boundedLabels(
        pairIn.frame.select("identityPolicyVersion"),
        "identity policy labels of the pair candidates"
      )

      val exportSnapshot: SnapshotRef = workIn.manifest.map(_.snapshot).get
      val aggregateSources = Vector(
        SourceRef(
          exportSnapshot.source,
          exportSnapshot.datasetId,
          exportSnapshot.datasetVersion,
          s"j09-export:${loc.runId}"
        )
      )
      val windows = Windows.frame(spark, cfg.windows)

      // ---- job 1 -----------------------------------------------------------------------------
      val canon = CanonicalTables.build(
        spark,
        ctx,
        mentionIn,
        workIn,
        assignments,
        topicIn,
        instIn
      )
      ctx.onRelease(() => canon.release())
      // ---- job 2 -----------------------------------------------------------------------------
      val graph = CoauthorGraphBuilder.build(spark, ctx, pairIn, canon.flat, windows)
      ctx.onRelease(() => graph.release())
      CoauthorGraphBuilder.checkEdges(ctx, graph.edges, canon.researchers, canon.works)
      // ---- job 3 (base) ----------------------------------------------------------------------
      val metricsBase = CollaborationMetrics.compute(ctx, canon.flat, graph.edges, windows)
      ctx.onRelease(() => metricsBase.release())
      // The node and edge tables of jobs 4 to 8 are cut ONCE, here: they are projections of
      // persisted frames, and a persisted frame nests the plan of everything it was built from, so
      // without the cut the plan of every later job (components, k-core, communities, bridges,
      // paths and their record builds) carries the whole lineage of the graph builder (observed in
      // the 10k cohort: explain strings of 84 MB).
      val nodes = metricsBase.base
        .select("windowId", "researcherId")
        .cutLineage()
        .persist(StorageLevel.MEMORY_AND_DISK)
        .pipe(ctx.track)
      val edgesN = graph.edges
        .select(
          col("_w").as("windowId"),
          col("researcherA").as("a"),
          col("researcherB").as("b")
        )
        .cutLineage()
        .persist(StorageLevel.MEMORY_AND_DISK)
        .pipe(ctx.track)
      // ---- job 4 -----------------------------------------------------------------------------
      val cc = ConnectedComponents.labels(nodes, edgesN, cfg.maxIterations, ctx.track)
      val _ = ctx.track(cc.result)
      ctx.count("CONNECTED_COMPONENTS_ITERATIONS", cc.iterations.toLong)
      ctx.check(
        "CONNECTED_COMPONENTS_NOT_CONVERGED",
        s"connected components did not converge within ${cfg.maxIterations} iterations",
        if (cc.converged) 0L else 1L,
        Seq.empty
      )
      val splitEdges = edgesN
        .join(
          cc.result.select(col("windowId"), col("researcherId").as("a"), col("label").as("la")),
          Seq("windowId", "a")
        )
        .join(
          cc.result.select(col("windowId"), col("researcherId").as("b"), col("label").as("lb")),
          Seq("windowId", "b")
        )
        .filter(col("la") =!= col("lb"))
      ctx.check(
        "EDGE_ENDPOINTS_IN_DIFFERENT_COMPONENTS",
        "edges whose two endpoints carry different component labels",
        splitEdges.count(),
        Seq.empty
      )
      ctx.check(
        "COMPONENT_MEMBERSHIP_CONSERVATION",
        "researcher-windows without exactly one component label",
        math.abs(cc.result.count() - nodes.count()),
        Seq.empty
      )
      // ---- job 8 -----------------------------------------------------------------------------
      val core = KCore.coreness(nodes, edgesN, cfg.maxIterations, ctx.track)
      val _ = ctx.track(core.result)
      ctx.count("K_CORE_ITERATIONS", core.iterations.toLong)
      ctx.check(
        "K_CORE_NOT_CONVERGED",
        s"k-core did not converge within ${cfg.maxIterations} iterations",
        if (core.converged) 0L else 1L,
        Seq.empty
      )
      val dir = edgesN
        .select(col("windowId"), col("a").as("u"), col("b").as("v"))
        .union(edgesN.select(col("windowId"), col("b").as("u"), col("a").as("v")))
      val own = core.result.select(
        col("windowId"),
        col("researcherId").as("u"),
        col("coreness").as("cu")
      )
      val theirs = core.result.select(
        col("windowId"),
        col("researcherId").as("v"),
        col("coreness").as("cv")
      )
      val certificate = dir
        .join(own, Seq("windowId", "u"))
        .join(theirs, Seq("windowId", "v"))
        .groupBy("windowId", "u", "cu")
        .agg(sum(when(col("cv") >= col("cu"), 1L).otherwise(0L)).as("supporters"))
        .filter(col("supporters") < col("cu"))
      ctx.check(
        "K_CORE_LOCAL_CERTIFICATE",
        "researchers with coreness k that have fewer than k neighbours of coreness >= k",
        certificate.count(),
        Seq.empty
      )

      // ---- records ---------------------------------------------------------------------------
      val (components, componentSummaries) =
        GraphTables.componentRecords(spark, ctx, cc.result, edgesN, windows, aggregateSources)
      val componentIds = components.valid
        .select(col("windowId"), col("smallestMemberId").as("label"), col("componentId"))
      val componentOfResearcher = cc.result
        .join(componentIds, Seq("windowId", "label"))
        .select("windowId", "researcherId", "componentId")
      // ---- jobs 6, 7 and 5 -------------------------------------------------------------------
      val edgeFull = graph.edges
        .select(
          col("_w").as("windowId"),
          col("researcherA").as("a"),
          col("researcherB").as("b"),
          col("jointPublicationCount").as("wt"),
          col("jointPublicationCount").as("joint"),
          col("edgeId"),
          col("representativeWorkIds").as("works")
        )
        .cutLineage()
        .persist(StorageLevel.MEMORY_AND_DISK)
        .pipe(ctx.track)
      val lpa = Communities.labels(nodes, edgeFull, cfg.seed, cfg.maxIterations, ctx.track)
      val _ = ctx.track(lpa.result)
      ctx.count("COMMUNITY_ITERATIONS", lpa.iterations.toLong)
      ctx.count("COMMUNITY_DAMPED_RESEARCHERS", lpa.damped)
      ctx.check(
        "COMMUNITIES_NOT_CONVERGED",
        s"label propagation did not converge within ${cfg.maxIterations} iterations",
        if (lpa.converged) 0L else 1L,
        Seq.empty
      )
      ctx.count(
        "COMMUNITY_CONVERGED_WITH_DAMPING",
        if (lpa.converged && lpa.damped > 0L) 1L else 0L
      )
      ctx.check(
        "COMMUNITY_DAMPING_EXCEEDS_THRESHOLD",
        s"more than ${(Communities.MaxDampedFraction * 100).toInt} % of researcher-windows were " +
          "frozen by label-propagation damping",
        if (Communities.dampingExceedsThreshold(lpa.damped, nodes.count())) lpa.damped else 0L,
        Seq.empty
      )
      val comm = Communities.records(spark, ctx, lpa, edgeFull, windows, aggregateSources)
      val _ = ctx.track(comm.members)
      val bridges = Bridges.records(spark, ctx, edgesN, comm.members, windows, aggregateSources)
      val paths = PathJobs.run(
        spark,
        ctx,
        edgeFull,
        cc.result,
        cc.converged,
        windows,
        aggregateSources
      )
      def total(df: DataFrame, c: String): Long = {
        val r = df.agg(sum(c)).head()
        if (r.isNullAt(0)) 0L else r.getAs[Number](0).longValue()
      }
      val communityCount = comm.summaries.valid.count()
      val crossCount = comm.cross.valid.count()
      ctx.count("COMMUNITIES", communityCount)
      ctx.count("CROSS_COMMUNITY_EDGES", crossCount)
      ctx.count("BRIDGE_MEASURES", bridges.valid.count())
      ctx.count("PATH_EVIDENCE", paths.evidence.valid.count())
      ctx.count("PATH_LENGTH_ESTIMATES", paths.estimates.valid.count())
      ctx.count("PATH_BFS_ROUNDS", paths.rounds.toLong)
      ctx.count("PATH_ESTIMATE_BFS_ROUNDS", paths.estimateRounds.toLong)
      ctx.count("PATH_ESTIMATE_BFS_TRUNCATED", if (paths.estimateTruncated) 1L else 0L)
      paths.evidence.valid.groupBy("status").count().collect().foreach { r =>
        ctx.count(s"PATH_STATUS_${r.getString(0)}", r.getLong(1))
      }
      val edgeTotal = graph.edges.count()
      ctx.check(
        "COMMUNITY_MEMBERSHIP_CONSERVATION",
        "researcher-windows without exactly one community",
        math.abs(comm.members.count() - nodes.count()),
        Seq.empty
      )
      ctx.check(
        "COMMUNITY_SIZE_CONSERVATION",
        "sum of community sizes differs from the number of researcher-windows",
        math.abs(total(comm.summaries.valid, "size") - nodes.count()),
        Seq.empty
      )
      ctx.check(
        "COMMUNITY_EDGE_ACCOUNTING",
        "internal plus cross-community edges differ from the edge count",
        math.abs(
          total(comm.summaries.valid, "internalEdgeCount") +
            total(comm.cross.valid, "coauthorEdgeCount") - edgeTotal
        ),
        Seq.empty
      )
      ctx.check(
        "BRIDGE_CROSS_DEGREE_HANDSHAKE",
        "sum of cross-community degrees differs from twice the cross-community edges",
        math.abs(
          total(bridges.valid, "crossCommunityDegree") -
            2L * total(comm.cross.valid, "coauthorEdgeCount")
        ),
        Seq.empty
      )
      val communityBridge = bridges.valid.select(
        col(JsonRows.WindowCol).as("windowId"),
        col("researcherId"),
        col("communityId"),
        col("participationCoefficient").as("pc")
      )
      val metrics = CollaborationMetrics.records(
        spark,
        ctx,
        metricsBase.base,
        componentOfResearcher,
        core.result.select("windowId", "researcherId", "coreness"),
        communityBridge
      )
      val kcoreSummaries = GraphTables.kCoreSummaries(
        spark,
        ctx,
        core.result,
        windows,
        aggregateSources,
        AlgorithmSpecs.kCore(cfg)
      )
      Seq(
        ("COMPONENT_RECORD_INVALID", components),
        ("COMPONENT_SUMMARY_RECORD_INVALID", componentSummaries),
        ("RESEARCHER_METRICS_RECORD_INVALID", metrics),
        ("K_CORE_SUMMARY_RECORD_INVALID", kcoreSummaries),
        ("COMMUNITY_MEMBERSHIP_RECORD_INVALID", comm.memberships),
        ("COMMUNITY_SUMMARY_RECORD_INVALID", comm.summaries),
        ("CROSS_COMMUNITY_EDGE_RECORD_INVALID", comm.cross),
        ("BRIDGE_MEASURE_RECORD_INVALID", bridges),
        ("PATH_EVIDENCE_RECORD_INVALID", paths.evidence),
        ("PATH_LENGTH_ESTIMATE_RECORD_INVALID", paths.estimates)
      ).foreach { (name, built) =>
        ctx.check(
          name,
          s"rows rejected by the core validators ($name)",
          built.rejected.count(),
          built.rejected.limit(20).collect().toSeq.map(_.getString(0))
        )
      }

      // ---- jobs 9, 10, 11 ----------------------------------------------------------------------
      val componentSizes = components.valid.select("componentId", "size")
      val (temporalDeltas, temporalSummary) = Temporal.compute(
        spark,
        cfg.windows,
        metrics.valid,
        bridges.valid,
        componentSizes,
        comm.summaries.valid.select("communityId", "size")
      )
      temporalSummary.collect().foreach { r =>
        val k = counterKey(
          "TEMPORAL",
          r.getString(0).stripPrefix("yearly-") + "_TO_" + r.getString(1).stripPrefix("yearly-")
        )
        ctx.count(s"${k}_RESEARCHERS_IN_BOTH", r.getLong(2))
      }
      ctx.count("TEMPORAL_WINDOW_PAIRS", Temporal.windowPairs(cfg.windows).size.toLong)
      val (deltaRows, pairSummaryRows) =
        TemporalTables.records(spark, ctx, temporalDeltas, temporalSummary, aggregateSources)
      Seq(
        ("TEMPORAL_DELTA_INVALID", deltaRows),
        ("TEMPORAL_PAIR_SUMMARY_INVALID", pairSummaryRows)
      ).foreach { (name, built) =>
        ctx.check(
          name,
          s"rows rejected by the core validators ($name)",
          built.rejected.count(),
          built.rejected.limit(20).collect().toSeq.map(_.getString(0))
        )
      }
      val deltaCount = deltaRows.valid.count()
      ctx.count("TEMPORAL_DELTAS", deltaCount)
      ctx.count("TEMPORAL_PAIR_SUMMARIES", pairSummaryRows.valid.count())
      ctx.check(
        "TEMPORAL_PAIR_SUMMARY_COUNT",
        "pair summaries differ from the number of comparable window pairs",
        math.abs(ctx.counter("TEMPORAL_PAIR_SUMMARIES") - ctx.counter("TEMPORAL_WINDOW_PAIRS")),
        Seq.empty
      )
      ctx.check(
        "TEMPORAL_DELTA_CONSERVATION",
        "delta rows differ from the researcher counts (both + prev-only + next-only) in the summaries",
        math.abs(
          deltaCount - (total(pairSummaryRows.valid, "bothCount") +
            total(pairSummaryRows.valid, "prevOnlyCount") +
            total(pairSummaryRows.valid, "nextOnlyCount"))
        ),
        Seq.empty
      )
      val summaries = SemanticSummaries.windowed(
        spark,
        ctx,
        canon.researchers,
        metrics.valid,
        bridges.valid,
        componentSizes,
        comm.summaries.valid,
        paths.evidence.valid,
        aggregateSources
      )
      val workSummaries = SemanticSummaries.works(spark, ctx, canon.works, aggregateSources)
      val nodeRows = GraphExport.nodes(
        spark,
        ctx,
        canon.researchers,
        canon.works,
        canon.topics,
        canon.institutions
      )
      val authoredRows = GraphExport.authoredEdges(spark, ctx, canon.flat)
      val coauthoredRows = GraphExport.coauthoredEdges(spark, ctx, graph.edges)
      Seq(
        ("SEMANTIC_SUMMARY_INVALID", summaries),
        ("SEMANTIC_WORK_SUMMARY_INVALID", workSummaries),
        ("GRAPH_NODE_INVALID", nodeRows),
        ("GRAPH_AUTHORED_EDGE_INVALID", authoredRows),
        ("GRAPH_COAUTHORED_EDGE_INVALID", coauthoredRows)
      ).foreach { (name, built) =>
        ctx.check(
          name,
          s"rows rejected by the core validators ($name)",
          built.rejected.count(),
          built.rejected.limit(20).collect().toSeq.map(_.getString(0))
        )
      }
      summaries.valid.groupBy("kind").count().collect().foreach { r =>
        ctx.count(s"SEMANTIC_SUMMARIES_${r.getString(0)}", r.getLong(1))
      }
      ctx.count("SEMANTIC_SUMMARIES_WORK", workSummaries.valid.count())
      ctx.count("SEMANTIC_TOPIC_SUMMARIES", 0L)
      val expectedProfiles = nodes
        .groupBy("windowId")
        .count()
        .collect()
        .map(r => math.min(r.getLong(1), cfg.summaryResearchersPerWindow.toLong))
        .sum
      ctx.check(
        "SEMANTIC_PROFILE_COUNT",
        "researcher profiles differ from min(top-N, researchers) summed over windows",
        math.abs(ctx.counter("SEMANTIC_SUMMARIES_RESEARCHER_PROFILE") - expectedProfiles),
        Seq.empty
      )
      // The books balance: every path-evidence row is a path candidate, and every candidate is
      // either emitted or dropped as not FOUND. Likewise every picked work is emitted or dropped as
      // undated, and the picked works are min(summaryWorks, WORKS).
      val pathEmitted = ctx.counter("SEMANTIC_SUMMARIES_COLLABORATION_PATH")
      val pathCandidates = ctx.counter(SemanticSummaries.PathCandidates)
      ctx.check(
        "SEMANTIC_COMMUNITY_AND_PATH_COUNT",
        "community summaries differ from the communities, or path summaries emitted plus dropped " +
          "(not FOUND) differ from the path candidates, or the candidates from the path evidence rows",
        math.abs(ctx.counter("SEMANTIC_SUMMARIES_COMMUNITY") - ctx.counter("COMMUNITIES")) +
          math.abs(
            pathEmitted + ctx.counter(SemanticSummaries.PathDroppedNotFound) - pathCandidates
          ) +
          math.abs(pathCandidates - ctx.counter("PATH_EVIDENCE")),
        Seq.empty
      )
      val workCandidates = ctx.counter(SemanticSummaries.WorkCandidates)
      ctx.check(
        "SEMANTIC_WORK_COUNT",
        "work summaries emitted plus dropped (no year) differ from the work candidates, or the " +
          "candidates from min(summaryWorks, WORKS)",
        math.abs(
          ctx.counter("SEMANTIC_SUMMARIES_WORK") +
            ctx.counter(SemanticSummaries.WorkDroppedNoYear) - workCandidates
        ) +
          math.abs(workCandidates - math.min(cfg.summaryWorks.toLong, ctx.counter("WORKS"))),
        Seq.empty
      )
      val nodeCount = nodeRows.valid.count()
      ctx.count("GRAPH_NODES", nodeCount)
      ctx.check(
        "GRAPH_NODE_COUNT",
        "node rows differ from researchers + works + topics + institutions",
        math.abs(
          nodeCount - (ctx.counter("RESEARCHERS") + ctx.counter("WORKS") + ctx.counter("TOPICS") +
            ctx.counter("INSTITUTIONS"))
        ),
        Seq.empty
      )
      val authoredCount = authoredRows.valid.count()
      ctx.count("GRAPH_AUTHORED_EDGES", authoredCount)
      ctx.check(
        "GRAPH_AUTHORED_EDGE_COUNT",
        "AUTHORED edges differ from distinct (researcher, work) pairs of the authorship",
        math.abs(authoredCount - canon.flat.select("researcherId", "workId").distinct().count()),
        Seq.empty
      )
      ctx.check(
        "GRAPH_COAUTHORED_EDGE_COUNT",
        "COAUTHORED_WITH graph edges differ from the coauthor edge rows",
        math.abs(coauthoredRows.valid.count() - ctx.counter("COAUTHOR_EDGES")),
        Seq.empty
      )
      val sharedIds = coauthoredRows.valid.groupBy("edgeId").count().filter(col("count") > 1)
      ctx.check(
        "GRAPH_EDGE_IDS_SHARED_ACROSS_WINDOWS",
        "COAUTHORED_WITH graph edge ids that occur in more than one window",
        sharedIds.count(),
        sharedIds.select("edgeId").limit(20).collect().toSeq.map(_.getString(0))
      )

      // ---- per-window counters ---------------------------------------------------------------
      def perWindow(prefix: String, df: DataFrame, windowCol: String): Unit =
        df.groupBy(windowCol).count().collect().foreach { r =>
          ctx.count(counterKey(prefix, r.getString(0)), r.getLong(1))
        }
      perWindow("COAUTHOR_EDGES", graph.edges, JsonRows.WindowCol)
      perWindow("RESEARCHERS", nodes, "windowId")
      perWindow("COMPONENTS", components.valid, JsonRows.WindowCol)
      perWindow("SINGLETONS", components.valid.filter(col("size") === 1L), JsonRows.WindowCol)

      // ---- write -----------------------------------------------------------------------------
      val writer = new OutputWriter(spark, ctx)
      val windowIds = cfg.windowIds
      writer.write(OutputTable.Works, None, canon.works, Schemas.work)
      writer.write(OutputTable.Topics, None, canon.topics, Schemas.topic)
      writer.write(OutputTable.Institutions, None, canon.institutions, Schemas.institution)
      writer.write(OutputTable.Authorships, None, canon.authorship, Schemas.authorship)
      writer.write(
        OutputTable.CanonicalResearchers,
        None,
        canon.researchers,
        Schemas.canonicalResearcher
      )
      writer.writeWindows(OutputTable.CoauthorEdges, graph.edges, Schemas.coauthorEdge, windowIds)
      writer.writeWindows(
        OutputTable.ResearcherMetrics,
        metrics.valid,
        Schemas.researcherMetrics,
        windowIds
      )
      writer.writeWindows(
        OutputTable.Components,
        components.valid,
        Schemas.connectedComponent,
        windowIds
      )
      writer.writeWindows(
        OutputTable.ComponentSummaries,
        componentSummaries.valid,
        Schemas.componentSummary,
        windowIds
      )
      writer.writeWindows(
        OutputTable.KCoreSummaries,
        kcoreSummaries.valid,
        Schemas.kCoreSummary,
        windowIds
      )
      Seq(
        (OutputTable.CommunityMemberships, comm.memberships, Schemas.communityMembership),
        (OutputTable.CommunitySummaries, comm.summaries, Schemas.communitySummary),
        (OutputTable.CrossCommunityEdges, comm.cross, Schemas.crossCommunityEdge),
        (OutputTable.BridgeMeasures, bridges, Schemas.bridgeMeasure),
        (OutputTable.PathEvidence, paths.evidence, Schemas.pathEvidence),
        (OutputTable.PathLengthEstimates, paths.estimates, Schemas.pathLengthEstimate)
      ).foreach { (table, built, schema) =>
        writer.writeWindows(table, built.valid, schema, windowIds)
      }
      val pairKeys = TemporalTables.pairKeys(cfg.windows)
      writer.writeWindows(
        OutputTable.TemporalDeltas,
        deltaRows.valid,
        Schemas.windowDelta,
        pairKeys
      )
      writer.writeWindows(
        OutputTable.TemporalSummaries,
        pairSummaryRows.valid,
        Schemas.windowPairSummary,
        pairKeys
      )
      writer.write(OutputTable.Nodes, None, nodeRows.valid, Schemas.graphNode)
      writer.write(OutputTable.Edges, None, authoredRows.valid, Schemas.graphEdge)
      writer.writeWindows(OutputTable.Edges, coauthoredRows.valid, Schemas.graphEdge, windowIds)
      writer.writeWindows(
        OutputTable.SemanticSummaries,
        summaries.valid,
        Schemas.semanticSummary,
        windowIds
      )
      writer.write(
        OutputTable.SemanticSummaries,
        None,
        workSummaries.valid,
        Schemas.semanticSummary
      )
      val loadPaths = GraphExport.loadManifests(
        spark,
        cfg,
        writer.refs,
        aggregateSources,
        (p, t) => writeText(spark, p, t)
      )
      ctx.count("LOAD_MANIFESTS", loadPaths.size.toLong)
      val outputs = writer.refs
      outputs.groupBy(_.table).foreach { (table, refs) =>
        ctx.count(s"OUTPUT_ROWS_${table.wire}", refs.map(_.recordCount).sum)
      }

      val (audited, auditFailures) = writer.audit()
      ctx.count("AUDIT_ROWS_DECODED", audited)
      ctx.check(
        "AUDIT_ROW_FAILED_CORE_DECODE",
        "sampled Parquet rows that do not decode as valid core records",
        auditFailures.size.toLong,
        auditFailures
      )

      // ---- manifest --------------------------------------------------------------------------
      val manifestInputs = {
        def input(name: String, in: DecodedInput, producer: String, policy: Option[String]) =
          AnalyticsInput(name, in.uri, exportSnapshot, producer, in.valid, policy)
        def producerOf(in: DecodedInput): String =
          in.manifest.map(_.provenance.pipelineRunId).getOrElse(loc.runId)
        Vector(
          input("work", workIn, producerOf(workIn), None),
          input("author-mention", mentionIn, producerOf(mentionIn), None),
          input("team", teamIn, producerOf(teamIn), None),
          input("pair-candidate", pairIn, producerOf(pairIn), None),
          input("topic", topicIn, producerOf(topicIn), None),
          input("institution", instIn, producerOf(instIn), None),
          // erRunId, never the Hadoop export run: a missing ER run id already failed the run above.
          input("cluster-assignment", assignments, erRunId, Some(cfg.identityPolicyVersion))
        )
      }
      val algorithms = Vector(
        AlgorithmSpecs.coauthorGraph(cfg, pairPolicies),
        AlgorithmSpecs.researcherMetrics(cfg),
        AlgorithmSpecs.connectedComponents(cfg),
        AlgorithmSpecs.kCore(cfg),
        Communities.spec(cfg, lpa.damped),
        Bridges.spec(cfg),
        PathJobs.spec(cfg, cfg.pathPairsFile.isEmpty),
        PathJobs.estimateSpec(cfg),
        GraphExport.spec(cfg)
      )
      val provenance = Provenance
        .create(
          aggregateSources,
          cfg.runId,
          RunTransformationId,
          Prov.TransformationVersion,
          Some(cfg.codeVersion)
        )
        .fold(e => throw new IllegalStateException(e.message), identity)
      val manifest = SparkRunManifest
        .create(
          cfg.runId,
          cfg.codeVersion,
          StableIds.textHash(cfg.canonicalText),
          cfg.identityPolicyVersion,
          cfg.graphPolicyVersion,
          manifestInputs,
          cfg.windows,
          cfg.seed,
          algorithms,
          ctx.counts,
          ctx.invariantFailures,
          outputs,
          provenance
        )
        .fold(e => throw new IllegalStateException(s"run manifest invalid: ${e.message}"), identity)
      // The manifest's cluster-assignment input carries erRunId and the identity policy by
      // construction; the guarantee comes from the refusal above, not from a check here.
      val manifestPath = SparkOutput
        .runManifestPath(cfg.outputRoot, cfg.graphPolicyVersion, cfg.runId)
        .fold(e => throw new IllegalArgumentException(e), identity)
      writeText(
        spark,
        manifestPath,
        Json
          .encodePretty(manifest)
          .fold(e => throw new IllegalStateException(e.message), identity)
      )

      RunResult(
        manifest,
        manifestPath,
        Map(
          "CONNECTED_COMPONENTS" -> cc.iterations,
          "K_CORE" -> core.iterations,
          "COMMUNITIES" -> lpa.iterations
        )
      )
    } catch {
      case error: Throwable =>
        runFailure = error
        throw error
    } finally {
      // N4: on the success and on the failure path.
      releaseAll(
        (() => ctx.releaseTracked()) +: allInputs.map(input => () => input.release()),
        Option(runFailure)
      )
    }
  }

  /**
   * Runs every cleanup action even if one fails. Cleanup errors are suppressed onto an existing run
   * failure so they cannot replace it; after a successful run the first cleanup error is thrown and
   * any later cleanup errors are attached to it.
   */
  private[spark] def releaseAll(
      releaseActions: Seq[() => Unit],
      runFailure: Option[Throwable]
  ): Unit = {
    var cleanupFailure: Throwable = null
    releaseActions.foreach { release =>
      try release()
      catch {
        case scala.util.control.NonFatal(error) =>
          runFailure match {
            case Some(primary) =>
              if (primary ne error) primary.addSuppressed(error)
            case None =>
              if (cleanupFailure == null) cleanupFailure = error
              else if (cleanupFailure ne error) cleanupFailure.addSuppressed(error)
          }
      }
    }
    if (runFailure.isEmpty && cleanupFailure != null) throw cleanupFailure
  }

  /** Largest number of distinct labels (policy versions, run ids) the driver will collect. */
  val MaxLabels = 8

  /**
   * The distinct string values of a one-column frame. The count is taken first (one aggregate) and
   * more than [[MaxLabels]] distinct values fail the run with a clear error instead of collecting
   * an unbounded set, so the collect below is bounded by the preceding count (not by its own shape;
   * the two passes see the same immutable input).
   */
  private[spark] def boundedLabels(df: DataFrame, what: String): Vector[String] = {
    val distinctCount = df.distinct().count()
    if (distinctCount > MaxLabels.toLong)
      throw new IllegalStateException(
        s"$distinctCount distinct $what, expected at most $MaxLabels; refusing to collect them"
      )
    df.distinct().collect().map(_.getString(0)).toVector
  }

  private def writeText(spark: SparkSession, path: String, text: String): Unit = {
    val p = new Path(path)
    val fs = p.getFileSystem(spark.sparkContext.hadoopConfiguration)
    if (fs.exists(p)) throw new IllegalStateException(s"refusing to overwrite $path")
    val out = fs.create(p, false)
    try out.write(text.getBytes(StandardCharsets.UTF_8))
    finally out.close()
  }

  /** The invariant failures as plain text, for the console report. */
  def describe(failures: Vector[InvariantFailure]): String =
    if (failures.isEmpty) "no invariant failures"
    else failures.map(f => s"${f.invariant}: ${f.count} (${f.description})").mkString("\n")

  /** Output table refs by table, for tests and reports. */
  def byTable(refs: Vector[OutputTableRef]): Map[OutputTable, Vector[OutputTableRef]] =
    refs.groupBy(_.table)
}
