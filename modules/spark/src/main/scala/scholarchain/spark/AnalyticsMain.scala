package scholarchain.spark

import org.apache.spark.sql.SparkSession

import scholarchain.core.ids.RunIds

/**
 * Command line entry of the Phase 6 Spark run (local bounded runs and `spark-submit`).
 *
 * Arguments are `key=value`:
 * {{{
 * exportRoot=<root>        Hadoop J09 root (the directory that contains export/v1/...)
 * dataset=dblp             J09 dataset id
 * version=2026-11-01       J09 dataset snapshot
 * exportRun=<run-id>       J09 pipeline run id (the run=... path segment)
 * assignments=<path>       cluster-assignments.jsonl of the entity-resolution run
 * out=<root>               output root (tables go under <root>/analytics/v1/...)
 * identityPolicy=er-researcher-v1
 * yearlyFrom=2010 yearlyTo=2025   yearly snapshots (explicit; no open-ended windows)
 * since=2015               also one range window since..yearlyTo (optional)
 * code=<revision>          code version recorded in provenance
 * run=<run-id>             optional; a new run id is generated if absent
 * graphPolicy=<label>      optional; default graph-v1-<identityPolicy>
 * pathMaxHops=6 pathPairs=<jsonl file of {windowId,researcherA,researcherB}; seeded selection if absent>
 * pathPairsPerWindow=3 pathEstimateSources=5
 * seed=<long> maxIter=<n> shufflePartitions=<n> checkpoint=<dir> master=local[*]
 * }}}
 * `master=` is only for local runs; `spark-submit` supplies the master on a cluster.
 */
object AnalyticsMain {
  def main(args: Array[String]): Unit = {
    val kv = args.toVector.flatMap { a =>
      a.split("=", 2) match {
        case Array(k, v) => Some(k -> v)
        case _ => None
      }
    }.toMap
    def req(k: String): String =
      kv.getOrElse(k, throw new IllegalArgumentException(s"missing argument $k=<value>"))
    val identity = kv.getOrElse("identityPolicy", "er-researcher-v1")
    val cfg0 = AnalyticsConfig(
      ExportLocation(
        req("exportRoot"),
        kv.getOrElse("dataset", "dblp"),
        req("version"),
        req("exportRun")
      ),
      req("assignments"),
      req("out"),
      kv.getOrElse("run", RunIds.newRunId()),
      req("code"),
      identity,
      kv.getOrElse("graphPolicy", AnalyticsConfig.defaultGraphPolicy(identity)),
      Windows.plan(req("yearlyFrom").toInt, req("yearlyTo").toInt, kv.get("since").map(_.toInt)),
      kv.get("seed").map(_.toLong).getOrElse(20261105L),
      kv.get("maxIter").map(_.toInt).getOrElse(100),
      kv.get("checkpoint"),
      kv.get("shufflePartitions").map(_.toInt)
    )
    val cfg = cfg0.copy(
      pathMaxHops = kv.get("pathMaxHops").map(_.toInt).getOrElse(cfg0.pathMaxHops),
      pathPairsFile = kv.get("pathPairs"),
      pathPairsPerWindow =
        kv.get("pathPairsPerWindow").map(_.toInt).getOrElse(cfg0.pathPairsPerWindow),
      pathEstimateSources =
        kv.get("pathEstimateSources").map(_.toInt).getOrElse(cfg0.pathEstimateSources)
    )
    cfg.validatePolicies()
    val builder = SparkSession.builder().appName("scholarchain-spark-analytics")
    val spark = kv.get("master").fold(builder)(m => builder.master(m)).getOrCreate()
    try {
      val result = AnalyticsRun.run(spark, cfg)
      println(s"RUN ${cfg.runId} status=${result.manifest.status.wire}")
      println(s"MANIFEST ${result.manifestPath}")
      result.manifest.counts.toVector.sortBy(_._1).foreach((k, v) => println(s"COUNTER $k $v"))
      println(AnalyticsRun.describe(result.manifest.invariantFailures))
    } finally spark.stop()
  }
}
