package scholarchain.spark

import java.nio.file.{Files, Paths}

import org.apache.spark.sql.{DataFrame, SparkSession}
import org.apache.spark.sql.functions.*

import scholarchain.core.json.Json
import scholarchain.core.model.{OutputTable, SparkRunManifest}

/**
 * Prints a per-window summary of a finished run from its OWN written Parquet tables (never from
 * in-memory state): researchers, edges, components, largest-component fraction, singletons, max
 * coreness, and quantiles of the distinct coauthor count C and the weighted degree W.
 *
 * Arguments: `manifest=<path of _spark-manifest.json>` and optional `master=local[*]`. Every table
 * is aggregated by Spark; only one row per window reaches the driver. Quantiles are exact
 * (`percentile`).
 */
object RunReport {
  def main(args: Array[String]): Unit = {
    val kv = args.toVector
      .flatMap(a =>
        a.split("=", 2) match {
          case Array(k, v) => Some(k -> v)
          case _ => None
        }
      )
      .toMap
    val manifest = Json
      .decode[SparkRunManifest](Files.readString(Paths.get(kv("manifest"))))
      .fold(e => throw new IllegalStateException(e.message), identity)
    val builder = SparkSession.builder().appName("scholarchain-run-report")
    val spark = kv.get("master").fold(builder)(m => builder.master(m)).getOrCreate()
    spark.sparkContext.setLogLevel("ERROR")
    try {
      def table(t: OutputTable): DataFrame =
        manifest.outputs
          .filter(o => o.table == t && o.windowId.isDefined)
          .map(o => spark.read.parquet(o.uri).withColumn("w", lit(o.windowId.get)))
          .reduce(_.unionByName(_))
      val metrics = table(OutputTable.ResearcherMetrics)
      val edges = table(OutputTable.CoauthorEdges).groupBy("w").agg(count(lit(1)).as("edges"))
      val summary = table(OutputTable.ComponentSummaries).select(
        col("w"),
        col("researcherCount"),
        col("componentCount"),
        col("largestComponentSize"),
        col("largestComponentFraction"),
        col("singletonCount")
      )
      val core = table(OutputTable.KCoreSummaries).select(col("w"), col("maxCoreness"))
      val q = metrics
        .groupBy("w")
        .agg(
          expr("percentile(distinctCoauthorCount, array(0.5, 0.9))").as("cq"),
          max("distinctCoauthorCount").as("cmax"),
          expr("percentile(weightedDegree, array(0.5, 0.9))").as("wq"),
          max("weightedDegree").as("wmax")
        )
      val rows = summary
        .join(edges, Seq("w"), "left")
        .join(core, Seq("w"))
        .join(q, Seq("w"), "left")
        .orderBy("w")
        .collect()
      println(
        s"REPORT run=${manifest.runId} identityPolicy=${manifest.identityPolicyVersion} graph=${manifest.graphPolicyVersion}"
      )
      println(
        "REPORT window researchers edges components largestFraction singletons maxCoreness C(p50,p90,max) W(p50,p90,max)"
      )
      rows.foreach { r =>
        def d(i: String): String =
          if (r.isNullAt(r.fieldIndex(i))) "-" else f"${r.getAs[Number](i).doubleValue()}%.2f"
        def arr(i: String): String =
          if (r.isNullAt(r.fieldIndex(i))) "-,-"
          else r.getSeq[Double](r.fieldIndex(i)).map(x => f"$x%.2f").mkString(",")
        val edgesN = if (r.isNullAt(r.fieldIndex("edges"))) 0L else r.getAs[Long]("edges")
        println(
          s"REPORT ${r.getAs[String]("w")} ${r.getAs[Long]("researcherCount")} $edgesN " +
            s"${r.getAs[Long]("componentCount")} ${d("largestComponentFraction")} " +
            s"${r.getAs[Long]("singletonCount")} ${r.getAs[Int]("maxCoreness")} " +
            s"C(${arr("cq")},${d("cmax")}) W(${arr("wq")},${d("wmax")})"
        )
      }
    } finally spark.stop()
  }
}
