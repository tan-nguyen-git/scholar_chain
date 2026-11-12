package scholarchain.hadoop.runtime

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Paths}

import org.apache.hadoop.fs.Path
import org.apache.hadoop.mapreduce.Job
import scholarchain.core.ids.RunIds
import scholarchain.hadoop.common.*
import scholarchain.hadoop.graphexport.ExportManifests

/** Counters of the ScholarChain group of a finished job, spec set first (zero when absent). */
object StageReport {
  def counters(job: Job): Vector[(String, Long)] = {
    val group = job.getCounters.getGroup(Ctr.Group)
    val seen = scala.jdk.CollectionConverters
      .IteratorHasAsScala(group.iterator())
      .asScala
      .map(c => c.getName -> c.getValue)
      .toMap
    val seenAll =
      scholarchain.hadoop.blocking.BlockCtr.withLargestBlock(Ctr.withMaxGroupValues(seen))
    val spec = Ctr.SpecSet.map(n => n -> seenAll.getOrElse(n, 0L))
    val extra = seenAll.filterNot((n, _) => Ctr.SpecSet.contains(n)).toVector.sortBy(_._1)
    spec ++ extra
  }

  def json(
      name: String,
      cfg: RunConfig,
      inputs: Seq[String],
      output: String,
      reducers: Int,
      counters: Vector[(String, Long)],
      absentInputs: Seq[String] = Seq.empty
  ): String =
    ujson.write(
      ujson.Obj(
        "stage" -> name,
        "pipelineRunId" -> cfg.runId,
        "datasetId" -> cfg.datasetId,
        "datasetVersion" -> cfg.datasetVersion,
        "codeVersion" -> cfg.codeVersion.fold[ujson.Value](ujson.Null)(ujson.Str(_)),
        "transformationVersion" -> cfg.transformationVersion,
        "identityPolicyVersion" -> cfg.identityPolicyVersion,
        "inputs" -> ujson.Arr.from(inputs.map(ujson.Str(_))),
        "absentInputs" -> ujson.Arr.from(absentInputs.map(ujson.Str(_))),
        "output" -> output,
        "reducers" -> reducers,
        "codec" -> "gzip",
        "counters" -> ujson.Obj.from(counters.map((n, v) => n -> ujson.Num(v.toDouble)))
      ),
      indent = 2
    )
}

/** Resolves and guards the stage output directory (idempotent layout, never overwrites). */
object OutputLocation {

  /**
   * `root=` derives the directory through [[OutputPaths.stageDir]]. An explicit `out=` is accepted
   * only when it holds the consecutive segments `dataset=<d>/snapshot=<v>/run=<runId>` of this run
   * and no `..` or empty segment. Exactly one of the two must be given.
   */
  def resolve(stage: String, cfg: RunConfig, root: Option[String], out: Option[String]): String =
    (root, out) match {
      case (Some(r), None) =>
        OutputPaths.stageDir(r, stage, cfg.datasetId, cfg.datasetVersion, cfg.runId)
      case (None, Some(o)) =>
        require(
          scholarchain.core.ids.IdKind.Run.isValid(cfg.runId),
          s"malformed run id: ${cfg.runId}"
        )
        val segs = o.stripPrefix("file:").split("/", -1).toVector
        require(!segs.contains(".."), s"out contains '..': $o")
        require(!segs.drop(1).dropRight(1).contains(""), s"out contains an empty segment: $o")
        val want =
          Vector(
            s"dataset=${cfg.datasetId}",
            s"snapshot=${cfg.datasetVersion}",
            s"run=${cfg.runId}"
          )
        require(
          segs.sliding(3).contains(want),
          s"out must contain ${want.mkString("/")} segments: $o"
        )
        o
      case (Some(_), Some(_)) => sys.error("give either root= or out=, not both")
      case (None, None) => sys.error("missing argument root=... (or out=... with run segments)")
    }

  /** Fails loudly when the directory exists; a rerun needs a new run id. */
  def requireFresh(output: String): java.nio.file.Path = {
    val fs = Paths.get(output.stripPrefix("file:"))
    require(!Files.exists(fs), s"output exists, refusing to overwrite: $fs")
    fs
  }
}

/**
 * Command line for a single-stage local run of one job: `JobMain job=<name> key=value ...`. Jobs:
 * dblp-extract, normalize, exact-index, exact-join, team, pairs, export, blocking (J05 pass 1),
 * reblock (J05 pass 2), candidates (J06); the last three need `matchPolicy=<path>`, the path of a
 * file holding the MatchPolicy JSON (the file is read; the JSON is not passed inline). Writes the
 * job output, `_stage.json` (run, snapshot, inputs, counters), and prints `COUNTER` lines. It
 * refuses to overwrite an existing output directory.
 *
 * Output: `root=<dir>` writes to `<root>/hadoop/v1/<job>/dataset=<d>/snapshot=<v>/run=<runId>`; an
 * explicit `out=<dir>` is accepted instead only if it contains those dataset/snapshot/run segments.
 *
 * Keys: in (comma separated paths), root, out, dataset, version, run (default: a new run id),
 * source (normalize), partitions, large, max, inputRoot, tmp, code, exportDataset, exportVersion,
 * cohort, maxSplit, policy (identity policy version, default `RunConfig.DefaultIdentityPolicy`),
 * transformationVersion (default `1.0.0`), teamSources (comma separated source names for the team
 * job, default `DBLP`), matchPolicy (file path, see above).
 *
 * Dataset rules (A-4): `dataset` and `version` default to `dblp` and `2026-11-01`, except for
 * `normalize`, which must give both; its `dataset` must be the dataset id of `source` (`openalex`,
 * `crossref`, `orcid`). `dblp-extract` accepts only `dataset=dblp`, and `export` only a known
 * `exportDataset` (default: `dataset`). An unknown dataset id is refused, never read as DBLP.
 */
object JobMain {
  def main(args: Array[String]): Unit = {
    val a = args
      .flatMap(s =>
        s.split("=", 2) match {
          case Array(k, v) => Some(k -> v)
          case _ => None
        }
      )
      .toMap
    def need(k: String): String = a.getOrElse(k, sys.error(s"missing argument $k=..."))
    val job = need("job")
    // A-4: a normalize run names its dataset and snapshot; no default could be right for it. The
    // other jobs keep their defaults; Jobs.* refuses a dataset id that does not fit the job.
    def needForNormalize(k: String): String =
      a.getOrElse(
        k,
        sys.error(
          s"missing argument $k=... (required by job=normalize; dataset ids: " +
            s"openalex, crossref, orcid, matching source=)"
        )
      )
    val ds = if (job == "normalize") needForNormalize("dataset") else a.getOrElse("dataset", "dblp")
    val ver =
      if (job == "normalize") needForNormalize("version") else a.getOrElse("version", "2026-11-01")
    val cfg = RunConfig(
      ds,
      ver,
      a.getOrElse("run", RunIds.newRunId()),
      a.get("code"),
      a.getOrElse("transformationVersion", "1.0.0"),
      a.getOrElse("policy", RunConfig.DefaultIdentityPolicy),
      a.get("large").map(_.toInt).getOrElse(30),
      a.get("max").map(_.toInt).getOrElse(500),
      a.get("partitions").map(_.toInt).getOrElse(4),
      a.getOrElse("teamSources", "DBLP").split(",").toVector,
      a.get("inputRoot"),
      a.getOrElse("exportDataset", ds),
      a.getOrElse("exportVersion", ver)
    )
    val tmp = a.getOrElse("tmp", System.getProperty("java.io.tmpdir") + "/scholarchain-hadoop")
    val conf = Jobs.localConf(tmp)
    val inputs = need("in").split(",").toVector.map(new Path(_))
    val outStr = OutputLocation.resolve(job, cfg, a.get("root"), a.get("out"))
    val out = new Path(outStr)
    val outFs = OutputLocation.requireFresh(outStr)

    def policyJson: String =
      Files.readString(Paths.get(need("matchPolicy")), UTF_8)
    val j = job match {
      case "dblp-extract" =>
        Jobs.dblpExtract(
          conf,
          cfg,
          inputs,
          out,
          a.get("cohort").contains("true"),
          a.get("maxSplit").map(_.toLong)
        )
      case "normalize" => Jobs.sourceNormalize(conf, cfg, need("source"), inputs, out)
      case "exact-index" => Jobs.exactIndex(conf, cfg, inputs, out)
      case "exact-join" => Jobs.exactJoin(conf, cfg, inputs, out)
      case "team" => Jobs.team(conf, cfg, inputs, out)
      case "pairs" => Jobs.pairs(conf, cfg, inputs, out)
      case "export" => Jobs.graphExport(conf, cfg, inputs, out)
      case "blocking" => Jobs.blocking(conf, cfg, policyJson, inputs, out)
      case "reblock" => Jobs.reblock(conf, cfg, policyJson, inputs, out)
      case "candidates" => Jobs.candidateJoin(conf, cfg, policyJson, inputs, out)
      case other => sys.error(s"unknown job '$other'")
    }
    Jobs.run(j)
    if (job == "export") ExportManifests.write(conf, out.toString, cfg).foreach(_ => ())
    val counters = StageReport.counters(j)
    val report = StageReport.json(
      j.getJobName,
      cfg,
      inputs.map(_.toString),
      out.toString,
      j.getNumReduceTasks,
      counters,
      InputRules.absent(j.getConfiguration)
    )
    Files.writeString(outFs.resolve("_stage.json"), report + "\n", UTF_8)
    println(s"STAGE ${j.getJobName} run=${cfg.runId} reducers=${j.getNumReduceTasks}")
    counters.foreach((n, v) => println(s"COUNTER $n $v"))
  }
}
