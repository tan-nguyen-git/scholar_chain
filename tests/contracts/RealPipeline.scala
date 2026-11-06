package scholarchain.contracts

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path as NioPath}

import org.apache.spark.sql.SparkSession
import scholarchain.adversarial.AdvSupport
import scholarchain.adversarial.AdvSupport.*
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.entityresolution.ResolveMain
import scholarchain.hadoop.testkit.Fx
import scholarchain.spark.{AnalyticsRun, ExportLocation, JsonRows, OutputKinds, RunResult}
import upickle.default.ReadWriter

/**
 * The real producer chain for cross-module contract tests, run once per test JVM: authentic or
 * synthetic DBLP XML through the REAL Hadoop jobs J01, J07, J08 and J09, then the REAL
 * `ResolveMain` (entity resolution, policy `er-researcher-v1`, no adjudication), then the REAL
 * Spark `AnalyticsRun`. No stand-in assignment writer is used anywhere in this object.
 *
 * Two inputs:
 *   - `sample`: the checked-in DBLP sample (7 works, all 2014), the same file the integration spec
 *     uses. It has almost no repeated names, so it exercises mostly singletons.
 *   - `rich`: a small synthetic DBLP file written here, with repeated labels and an ORCID so that
 *     entity resolution produces merged clusters (both `md:` and `asg:` references).
 */
object RealPipeline {

  final case class Run(
      name: String,
      root: NioPath,
      chain: Chain,
      erOut: NioPath,
      sparkOut: NioPath,
      cfg: scholarchain.spark.AnalyticsConfig,
      result: RunResult
  ) {
    def windows: Vector[TimeWindow] = cfg.windows
    def hadoopRunId: String = chain.c.runId
    def sparkRunId: String = cfg.runId
    def location: ExportLocation = cfg.exportInput
    def assignmentFile: NioPath = erOut.resolve("cluster-assignments.jsonl")
    def decisionFile: NioPath = erOut.resolve("decisions.jsonl")
  }

  val ErRunId = "run-1b4e28ba-2fa1-4d3b-a3f5-ef19b5a7633b"
  val ErPolicy: String = SparkConsumerSupport.ErPolicy

  private val base: NioPath = Fx.tempDir("real-pipeline-")

  def cleanup(): Unit = Fx.deleteTree(base)

  /**
   * The synthetic file: repeated labels (merge), an ORCID pair, DBLP numeric suffixes, a big team,
   * a solo.
   */
  private def richXml: String = {
    def a(name: String) = s"<author>$name</author>"
    def ao(name: String, orcid: String) = s"""<author orcid="$orcid">$name</author>"""
    def art(key: String, year: Int, authors: Seq[String]) =
      s"""<article key="$key">${authors.mkString}<title>Title $key.</title><year>$year</year></article>"""
    val orcid = "0000-0002-1825-0097"
    val big = (1 to 12).map(i => a(f"Pat Team$i%02d"))
    Seq(
      art("journals/x/R01", 2018, Seq(a("Ann Lee"), a("Bo Chen"), a("Cy Dun"))),
      art("journals/x/R02", 2018, Seq(a("Ann Lee"), a("Bo Chen"))),
      art("journals/x/R03", 2019, Seq(a("Ann Lee"), a("Cy Dun"), a("Eva Roy"))),
      art("journals/x/R04", 2019, Seq(a("Bo Chen"), a("Eva Roy"))),
      art("journals/x/R05", 2019, Seq(a("Wei Zhang 0001"), a("Ann Lee"))),
      art("journals/x/R06", 2019, Seq(a("Wei Zhang 0002"), a("Bo Chen"))),
      art("journals/x/R07", 2020, Seq(ao("Jane Doe", orcid), a("Ann Lee"))),
      art("journals/x/R08", 2020, Seq(ao("Jane Q. Doe", orcid), a("Bo Chen"))),
      art("journals/x/R09", 2020, big),
      art("journals/x/R10", 2020, Seq(a("Solo Author")))
    ).mkString("\n")
  }

  private def hadoopCfg = AdvSupport.cfg(partitions = 2)

  private def exportChain(name: String, input: NioPath): Chain =
    new Chain(base.resolve(name).resolve("hadoop"), input, hadoopCfg).run()

  private def erRun(name: String, chain: Chain): NioPath = {
    val out = base.resolve(name).resolve("er")
    ResolveMain.main(
      Array(
        s"works=${chain.dblp.resolve("works")}",
        s"out=$out",
        "adjudication=none",
        s"run=$ErRunId",
        "decided=2026-11-05T00:00:00Z"
      )
    )
    out
  }

  private def build(name: String, input: NioPath, windows: Vector[TimeWindow]): Run = {
    val chain = exportChain(name, input)
    val er = erRun(name, chain)
    val loc = ExportLocation(chain.exportOut.toString, "dblp", "2026-11-01", chain.c.runId)
    val sparkOut = base.resolve(name).resolve("spark")
    val cfg =
      SparkConsumerSupport.config(loc, er.resolve("cluster-assignments.jsonl"), sparkOut, windows)
    val spark = SparkConsumerSupport.newSession(s"real-pipeline-$name")
    val result = AnalyticsRun.run(spark, cfg)
    spark.catalog.clearCache()
    Run(name, base.resolve(name), chain, er, sparkOut, cfg, result)
  }

  lazy val sample: Run =
    build("sample", dblpSample, Vector(TimeWindow.range(1900, 2100, "all-years")))

  lazy val rich: Run = {
    val input = AdvSupport.writeFile(base.resolve("rich-in"), "rich.xml", wrapDblp(richXml))
    build(
      "rich",
      input,
      Vector(
        TimeWindow.yearly(2018),
        TimeWindow.yearly(2019),
        TimeWindow.yearly(2020),
        TimeWindow.range(2018, 2020, "rich-all")
      )
    )
  }

  private def wrapDblp(body: String): Array[Byte] =
    (AdvSupport.Header + body + "\n</dblp>\n").getBytes(UTF_8)

  // ---- readers ---------------------------------------------------------------------------------

  def jsonl[A: ReadWriter](path: NioPath): Vector[A] =
    Files
      .readAllLines(path, UTF_8)
      .toArray(new Array[String](0))
      .toVector
      .filter(_.nonEmpty)
      .map(l =>
        Json.decode[A](l).fold(e => throw new AssertionError(s"$path: ${e.message}"), identity)
      )

  def exportRecords[A: ReadWriter](run: Run, family: ExportFamily): Vector[A] =
    Fx.lines(exportDir(run.chain.exportOut, run.chain.c, family))
      .map(l =>
        SparkExport
          .decodeLine[A](l)
          .fold(m => throw new AssertionError(s"${family.wire}: $m"), identity)
      )

  /** Rows of one written output table, decoded through the core codec. */
  def table[A: ReadWriter](
      spark: SparkSession,
      run: Run,
      t: OutputTable,
      windowId: Option[String] = None,
      onlyScoped: Boolean = false
  ): Vector[A] = tableFrom[A](spark, run.result.manifest.outputs, t, windowId, onlyScoped)

  /** As [[table]], from any run manifest's output list. */
  def tableFrom[A: ReadWriter](
      spark: SparkSession,
      outputs: Vector[OutputTableRef],
      t: OutputTable,
      windowId: Option[String] = None,
      onlyScoped: Boolean = false
  ): Vector[A] = {
    val kind = OutputKinds.of(t).getOrElse(throw new AssertionError(s"no decoder for $t"))
    outputs
      .filter(o => o.table == t && (!onlyScoped || o.windowId == windowId))
      .flatMap { ref =>
        spark.read
          .parquet(ref.uri)
          .collect()
          .toVector
          .map { r =>
            Json
              .decode[A](ujson.write(JsonRows.toJson(kind.schema, r)))
              .fold(e => throw new AssertionError(s"${t.wire}: ${e.message}"), identity)
          }
      }
  }
}
