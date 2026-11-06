package scholarchain.spark

import org.apache.spark.sql.{DataFrame, Row, SparkSession}
import org.apache.spark.sql.types.*

import scholarchain.core.ids.IdKind
import scholarchain.core.model.TimeWindow

/**
 * Where a Hadoop J09 export lives: `<root>/export/v1/<family>/dataset=<datasetId>/snapshot=
 * <datasetVersion>/run=<runId>/` ([[scholarchain.core.model.SparkExport.partitionDir]]).
 */
final case class ExportLocation(
    root: String,
    datasetId: String,
    datasetVersion: String,
    runId: String
)

/**
 * Parameters of one Spark analytics run. Everything that can change an output is here and is folded
 * into the run manifest's `configDigest`, so a run is reproducible from its manifest.
 *
 * @param exportInput
 *   the Hadoop J09 export (bare core records plus `_manifest.json`)
 * @param assignmentsPath
 *   `cluster-assignments.jsonl` of ONE entity-resolution run (file, directory or glob; gzip ok)
 * @param identityPolicyVersion
 *   the entity-resolution policy that produced the assignments, for example `er-researcher-v1`.
 *   Every output row and the manifest carry it. Spark refuses an assignment file under another
 *   policy: results under different identity policies are different data.
 * @param graphPolicyVersion
 *   the graph-construction policy label; it pins the identity policy (CoauthorEdge.policyVersion)
 * @param windows
 *   the explicit year windows (yearly snapshots plus ranges), resolved to closed year intervals
 * @param maxIterations
 *   cap for the iterative algorithms (components, k-core); a run that hits it reports
 *   `converged = false` as an invariant failure
 * @param checkpointDir
 *   reliable-storage directory for lineage cutting; defaults to the run-scoped `_state` directory
 * @param rowsPerOutputFile
 *   target rows per Parquet file when a table is coalesced for writing
 * @param auditSampleSize
 *   rows sampled per output table for the core-codec provenance audit
 */
final case class AnalyticsConfig(
    exportInput: ExportLocation,
    assignmentsPath: String,
    outputRoot: String,
    runId: String,
    codeVersion: String,
    identityPolicyVersion: String,
    graphPolicyVersion: String,
    windows: Vector[TimeWindow],
    seed: Long = 20261105L,
    maxIterations: Int = 100,
    checkpointDir: Option[String] = None,
    shufflePartitions: Option[Int] = None,
    rowsPerOutputFile: Long = 500000L,
    auditSampleSize: Int = 25,
    pathMaxHops: Int = 6,
    pathPairsFile: Option[String] = None,
    pathPairsPerWindow: Int = 3,
    pathEstimateSources: Int = 5,
    pathEstimateMaxHops: Int = 20,
    pathEstimateMinComponent: Int = 3,
    pathEstimatePercentile: Double = 0.9,
    summaryResearchersPerWindow: Int = 10,
    summaryWorks: Int = 20,
    loadNames: LoadNames = LoadNames()
) {
  require(IdKind.Run.isValid(runId), s"malformed run id '$runId'")
  require(windows.nonEmpty, "at least one window is required")
  require(maxIterations >= 1, "maxIterations must be >= 1")
  require(rowsPerOutputFile >= 1L, "rowsPerOutputFile must be >= 1")
  require(pathMaxHops >= 1 && pathEstimateMaxHops >= 1, "path hop bounds must be >= 1")
  require(pathPairsPerWindow >= 0 && pathEstimateSources >= 1, "invalid path sampling sizes")
  require(
    pathEstimatePercentile > 0.0 && pathEstimatePercentile <= 1.0,
    "pathEstimatePercentile must be in (0, 1]"
  )
  require(
    windows.flatMap(w => w.windowId.toOption).distinct.size == windows.size,
    "windows must be distinct and well formed"
  )
  // A CoauthorEdge id is a function of (pair, startYear, endYear, policy) and has no window id, so
  // two windows with the same year interval would produce colliding edge ids.
  require(
    windows.map(w => (w.startYear, w.endYear)).distinct.size == windows.size,
    "two windows with the same start and end year would give colliding edge ids"
  )

  /**
   * Refuses a graph policy that does not name the identity policy it pins: the graph policy must
   * equal `graph-v1-<identityPolicyVersion>` or end with `-<identityPolicyVersion>`. Output paths
   * carry only `graph=<graphPolicyVersion>`, so a graph label that hides the identity policy would
   * let results under different identity policies share a path. Checked by `AnalyticsRun.run` and
   * `AnalyticsMain` before any input is read (not in the constructor, which also builds configs
   * that are never run).
   */
  def validatePolicies(): Unit = {
    require(identityPolicyVersion.trim.nonEmpty, "identityPolicyVersion is blank")
    require(
      graphPolicyVersion == AnalyticsConfig.defaultGraphPolicy(identityPolicyVersion) ||
        graphPolicyVersion.endsWith(s"-$identityPolicyVersion"),
      s"graphPolicyVersion '$graphPolicyVersion' must embed the identity policy " +
        s"'$identityPolicyVersion' (for example ${AnalyticsConfig.defaultGraphPolicy(identityPolicyVersion)})"
    )
  }

  /** The window identifiers in configuration order. */
  def windowIds: Vector[String] = windows.map(w => AnalyticsConfig.idOf(w))

  /** Canonical text of every setting that affects results; hashed into `configDigest`. */
  def canonicalText: String =
    Seq(
      s"export=${exportInput.root}|${exportInput.datasetId}|${exportInput.datasetVersion}|${exportInput.runId}",
      s"assignments=$assignmentsPath",
      s"identityPolicyVersion=$identityPolicyVersion",
      s"graphPolicyVersion=$graphPolicyVersion",
      s"windows=${windows.map(w => s"${AnalyticsConfig.idOf(w)}/${w.label}/${w.inclusionRule}").mkString(",")}",
      s"seed=$seed",
      s"maxIterations=$maxIterations",
      s"rowsPerOutputFile=$rowsPerOutputFile",
      s"summaries=$summaryResearchersPerWindow|$summaryWorks|$loadNames",
      s"path=$pathMaxHops|${pathPairsFile.getOrElse("")}|$pathPairsPerWindow|$pathEstimateSources|" +
        s"$pathEstimateMaxHops|$pathEstimateMinComponent|$pathEstimatePercentile"
    ).mkString("\n")
}

/**
 * Logical resource names written into the load manifests (never ARNs, endpoints or credentials).
 * The defaults are PLACEHOLDERS: the real names and the embedding dimension come from the storage
 * and embedding stages (S07, S08); Spark only writes them into manifests.
 */
final case class LoadNames(
    graphName: String = "scholarchain-graph",
    dynamoTable: String = "scholarchain-analytics",
    vectorIndex: String = "scholarchain-summaries",
    bucket: String = "scholarchain-curated",
    keyPrefix: String = "analytics/v1/",
    embeddingDimension: Int = 1024
)

object AnalyticsConfig {
  def idOf(w: TimeWindow): String =
    w.windowId.fold(e => throw new IllegalArgumentException(e), identity)

  /** The conventional graph policy label for an identity policy: `graph-v1-<identity policy>`. */
  def defaultGraphPolicy(identityPolicyVersion: String): String =
    s"graph-v1-$identityPolicyVersion"
}

/** Builders of the explicit window set. */
object Windows {

  /**
   * Yearly snapshots for `yearlyFrom..yearlyTo` plus, when `sinceYear` is given, the closed range
   * `sinceYear..yearlyTo` labelled `since-<sinceYear>`. An open-ended request such as "since 2015"
   * is resolved to an explicit end year here, so no output has an open window.
   */
  def plan(yearlyFrom: Int, yearlyTo: Int, sinceYear: Option[Int]): Vector[TimeWindow] = {
    require(yearlyFrom <= yearlyTo, s"yearlyFrom $yearlyFrom is after yearlyTo $yearlyTo")
    val yearly = (yearlyFrom to yearlyTo).map(TimeWindow.yearly).toVector
    val range = sinceYear.filter(_ <= yearlyTo).toVector.map { s =>
      TimeWindow.range(s, yearlyTo, s"since-$s")
    }
    yearly ++ range
  }

  /**
   * The windows as a tiny DataFrame `(windowId, startYear, endYear)`; always broadcast in joins.
   * Works join it on `year BETWEEN startYear AND endYear`.
   */
  def frame(spark: SparkSession, windows: Vector[TimeWindow]): DataFrame = {
    val schema = StructType(
      Seq(
        StructField("windowId", StringType, nullable = true),
        StructField("startYear", IntegerType, nullable = true),
        StructField("endYear", IntegerType, nullable = true)
      )
    )
    val rows = windows.map(w => Row(AnalyticsConfig.idOf(w), w.startYear, w.endYear))
    spark.createDataFrame(spark.sparkContext.parallelize(rows, 1), schema)
  }
}
