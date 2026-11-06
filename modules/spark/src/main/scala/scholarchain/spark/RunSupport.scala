package scholarchain.spark

import scala.collection.mutable

import org.apache.spark.sql.{DataFrame, Row, SparkSession}
import org.apache.spark.sql.types.*

import scholarchain.core.model.{InvariantFailure, Provenance, SourceRef, SourceType}
import scholarchain.core.json.Utf8Order
import scholarchain.core.validation.Validation

/**
 * Counters and invariant failures of one run. Lives on the driver and holds only numbers and at
 * most 20 example identifiers per failure. Every value comes from a Spark action (`count`, a tiny
 * grouped aggregate), never from collecting a table.
 */
final class RunContext(val config: AnalyticsConfig) {
  private val counters = mutable.LinkedHashMap.empty[String, Long]
  private val failures = mutable.LinkedHashMap.empty[String, InvariantFailure]

  /** Records a counter. Names are upper snake case; a repeated name is overwritten. */
  def count(name: String, value: Long): Unit = {
    counters.update(name, value)
  }

  def counter(name: String): Long = counters.getOrElse(name, 0L)

  def counts: Map[String, Long] = counters.toMap

  /**
   * Records an invariant failure when `count` > 0; a zero count is only a passing check and is
   * counted as `CHECK_<name>_VIOLATIONS = 0` so the report shows the check ran.
   */
  def check(name: String, description: String, count: Long, examples: => Seq[String]): Unit = {
    counters.update(s"CHECK_${name}_VIOLATIONS", count)
    if (count > 0L)
      failures.update(
        name,
        InvariantFailure(
          name,
          description,
          count,
          examples.take(InvariantFailure.MaxExamples).toVector
        )
      )
  }

  def invariantFailures: Vector[InvariantFailure] = failures.values.toVector

  private val tracked = mutable.ArrayBuffer.empty[DataFrame]

  /** Registers a persisted frame so that [[releaseTracked]] unpersists it at the end of the run. */
  def track(df: DataFrame): DataFrame = {
    tracked += df
    df
  }

  private val releases = mutable.ArrayBuffer.empty[() => Unit]

  /**
   * Registers a release action (for example the `release()` of a job result) to run with
   * [[releaseTracked]]. The run calls [[releaseTracked]] in a `finally`, so a frame registered here
   * is unpersisted on the failure path too.
   */
  def onRelease(f: () => Unit): Unit = {
    releases += f
  }

  /**
   * Unpersists every tracked frame and runs every registered release action. Idempotent, and never
   * throws: it runs in a `finally` and must not mask the original failure.
   */
  def releaseTracked(): Unit = {
    tracked.foreach { d =>
      try {
        val _ = d.unpersist(blocking = false)
      } catch { case scala.util.control.NonFatal(_) => () }
    }
    tracked.clear()
    releases.foreach { f =>
      try f()
      catch { case scala.util.control.NonFatal(_) => () }
    }
    releases.clear()
  }
}

/** Provenance helpers shared by the jobs. */
object Prov {

  /** The `SourceRef`s of `rows` (Spark rows of [[Schemas.sourceRef]]), distinct and sorted. */
  def sourcesOf(rows: scala.collection.Seq[Row]): Vector[SourceRef] =
    rows
      .map { r =>
        SourceRef(
          SourceType.values
            .find(_.wire == r.getAs[String]("source"))
            .getOrElse(throw new IllegalArgumentException(s"unknown source ${r.get(0)}")),
          r.getAs[String]("datasetId"),
          r.getAs[String]("datasetVersion"),
          r.getAs[String]("recordId")
        )
      }
      .toVector
      .distinct
      .sorted(using SourceRef.ordering)

  /** Spark provenance of a derived record: its sources, this run, and the transformation. */
  def of(
      sources: Vector[SourceRef],
      runId: String,
      transformationId: String,
      codeVersion: String
  ): Provenance =
    Validation
      .validate(
        Provenance(
          Provenance.family.current,
          sources,
          runId,
          transformationId,
          TransformationVersion,
          Some(codeVersion)
        )
      )
      .fold(e => throw new IllegalArgumentException(e.message), identity)

  val TransformationVersion = "v1"
}

/**
 * Builds typed tables from rows, validating every record with the core validators.
 *
 * Operational notes: a `mapPartitions` over the input rows, no shuffle, no collect. A record that
 * fails core validation becomes a row with `_err` set instead of failing the task, so the run can
 * report the violation count and examples.
 */
object RecordRows {

  /** The output of [[build]]: valid rows (record columns plus `_w`) and rejected reasons. */
  final case class Built(valid: DataFrame, rejected: DataFrame)

  /**
   * @param windowCol
   *   name of the input column that holds the window id, copied to `_w`; None for global tables
   * @param f
   *   builds the record JSON of one input row, or the reason it cannot be built
   */
  def build(spark: SparkSession, in: DataFrame, schema: StructType, windowCol: Option[String])(
      f: Row => Either[String, ujson.Value]
  ): Built = {
    val wide = Schemas.withInternal(schema)
    val n = schema.fields.length
    val windowIndex = windowCol.map(c => in.schema.fieldIndex(c))
    val rdd = in.rdd.mapPartitions { it =>
      it.map { row =>
        val w = windowIndex.map(i => row.getString(i)).orNull
        f(row) match {
          case Right(json) =>
            Row.fromSeq(JsonRows.toRow(schema, json).toSeq ++ Seq(null, w))
          case Left(reason) =>
            Row.fromSeq(Seq.fill(n)(null) ++ Seq(reason.take(500), w))
        }
      }
    }
    val all = spark.createDataFrame(rdd, wide)
    val valid = all.filter(all(JsonRows.ErrCol).isNull).drop(JsonRows.ErrCol)
    val rejected = all.filter(all(JsonRows.ErrCol).isNotNull).select(JsonRows.ErrCol)
    Built(valid, rejected)
  }

  /** The Utf8-ordered distinct values. */
  def sortedDistinct(values: Iterable[String]): Vector[String] =
    values.toVector.distinct.sorted(using Utf8Order.ordering)
}

/**
 * Cuts the lineage of an iterative computation.
 *
 * `Dataset.checkpoint` alone is not enough: the checkpointed plan keeps the size statistics of the
 * plan it replaced, and the optimizer multiplies the statistics of the two sides of every join.
 * Over many rounds the estimated size grows as a power tower, and planning a later round slows to a
 * crawl (observed: a 50-round label propagation that oscillates on a 2-node graph hung in
 * `BigInteger.multiply` inside the optimizer). The frame is therefore checkpointed to reliable
 * storage and then rebuilt from the checkpointed RDD, which carries default statistics.
 */
object Lineage {
  extension (df: org.apache.spark.sql.DataFrame)
    def cutLineage(): org.apache.spark.sql.DataFrame = cut(df)

  def cut(df: org.apache.spark.sql.DataFrame): org.apache.spark.sql.DataFrame = {
    val checkpointed = df.checkpoint(true)
    df.sparkSession.createDataFrame(checkpointed.rdd, checkpointed.schema)
  }
}
