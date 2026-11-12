package scholarchain.hadoop.runtime

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.Path
import org.apache.hadoop.io.Text
import org.apache.hadoop.io.compress.GzipCodec
import org.apache.hadoop.mapred.JobConf
import org.apache.hadoop.mapreduce.lib.input.{
  FileInputFormat,
  KeyValueTextInputFormat,
  TextInputFormat
}
import org.apache.hadoop.mapreduce.lib.output.{
  FileOutputFormat,
  LazyOutputFormat,
  MultipleOutputs,
  TextOutputFormat
}
import org.apache.hadoop.mapreduce.{InputFormat, Job, Partitioner}
import scholarchain.core.model.SourceType
import scholarchain.hadoop.blocking.{
  BlockingMapper,
  BlockingPolicy,
  CandidateJoinMapper,
  CandidateJoinReducer,
  FallbackBlockReducer,
  PrimaryBlockReducer,
  ReblockMapper
}
import scholarchain.hadoop.common.*
import scholarchain.hadoop.exactid.{
  ExactIndexMapper,
  ExactIndexReducer,
  ExactJoinMapper,
  ExactJoinReducer
}
import scholarchain.hadoop.extract.{DblpCohortExtractLogic, DblpExtractLogic, DblpRecordInputFormat}
import scholarchain.hadoop.graphexport.{ExportMapper, ExportReducer}
import scholarchain.hadoop.normalize.{
  CrossrefNormalizeLogic,
  OpenAlexNormalizeLogic,
  OrcidNormalizeLogic
}
import scholarchain.hadoop.team.{PairMapper, PairReducer, TeamMapper, TeamReducer}

/**
 * THE rule for stage inputs, in one place. An input is identified by the name of its last path
 * segment (the output kind written by the upstream stage), and optionality is PER JOB.
 *
 *   - OPTIONAL for J09 (graph export) only: `pairs`, `topics`, `institutions`. These are outputs
 *     that are empty by nature; lazy output leaves no directory for them.
 *   - Every other input of every job is REQUIRED, whatever its directory is called: J01 and J02 raw
 *     inputs, `works` of J03, J07 and J09, `index` of J04, `teams` of J08 and J09. A required input
 *     that is absent is a missing or misspelled path and FAILS the stage. J03, J04, J07 and J08
 *     read no optional directory (`rejects` is never an input).
 *
 * FAIL-LOUD CONSEQUENCE (human decision, F-R1): a required input is also absent when its upstream
 * stage produced no output at all (an empty upstream stage leaves no directory under
 * LazyOutputFormat). That fails the downstream stage too, and the message says so. This is
 * deliberate: an empty required stage is indistinguishable from a wrong path, and failing is the
 * safe reading.
 *
 * Optional absent inputs are counted as `ABSENT_INPUTS` and listed in `_stage.json`.
 */
object InputRules {
  val NoOptional: Set[String] = Set.empty
  val ExportOptional: Set[String] = Set("pairs", "topics", "institutions")

  /**
   * J05 pass 2 reads the `reblock` output of pass 1. It is empty by nature when no primary block
   * was oversize (or the policy is RECORD_ONLY), so it may be absent, like J09's `pairs`.
   */
  val ReblockOptional: Set[String] = Set("reblock")

  /**
   * J06 reads `blocks` (required: no active block means nothing to join, and an empty required
   * upstream fails loudly, F-R1) and `fallback-blocks` (optional: pass 2 may have nothing to
   * write).
   */
  val JoinOptional: Set[String] = Set("fallback-blocks")

  /** Job configuration key prefix of the absent optional inputs: `<key>.count`, `<key>.0`, ... */
  val AbsentKey = "scholarchain.absentInputs"

  def isOptional(p: Path, optional: Set[String]): Boolean = optional.contains(p.getName)

  def exists(conf: Configuration, p: Path): Boolean = {
    val found = p.getFileSystem(conf).globStatus(p)
    found != null && found.nonEmpty
  }

  /** Fails with the names of every absent input that is required for this job. */
  def failIfRequiredAbsent(absent: Seq[Path], optional: Set[String] = NoOptional): Unit = {
    val required = absent.filterNot(isOptional(_, optional))
    if (required.nonEmpty)
      throw new IllegalStateException(
        "required input absent (missing or misspelled path, or an empty upstream stage that " +
          "wrote no output directory): " + required.mkString(", ")
      )
  }

  /** Stores the absent optional inputs one key per entry, so no path character can split them. */
  def setAbsent(conf: Configuration, absent: Seq[Path]): Unit = {
    // Display-only joined value, kept for readers of the old key; it is never parsed back.
    conf.set(AbsentKey, absent.mkString(","))
    conf.setInt(AbsentKey + ".count", absent.size)
    absent.zipWithIndex.foreach((p, i) => conf.set(s"$AbsentKey.$i", p.toString))
  }

  def absent(conf: Configuration): Seq[String] =
    (0 until conf.getInt(AbsentKey + ".count", 0)).map(i => conf.get(s"$AbsentKey.$i"))

  def absentCount(conf: Configuration): Int = conf.getInt(AbsentKey + ".count", 0)
}

/**
 * Job definitions J01 to J09. Every job: Hadoop new API, Provided Hadoop only, gzip-compressed
 * output and map output, named outputs through MultipleOutputs, no empty files (LazyOutputFormat).
 * Reduce jobs use `cfg.partitions` reducers and the SHA-256 partitioner.
 */
object Jobs {

  /** A configuration for a single-machine run: local runner, checksummed local file system. */
  def localConf(tmpDir: String): Configuration = {
    val c = new Configuration()
    c.set("mapreduce.framework.name", "local")
    c.set("fs.defaultFS", "file:///")
    c.set("hadoop.tmp.dir", tmpDir)
    c
  }

  private def build(
      conf: Configuration,
      cfg: RunConfig,
      name: String,
      logic: Class[?],
      input: Class[? <: InputFormat[?, ?]],
      inputs: Seq[Path],
      out: Path,
      mapper: Class[? <: org.apache.hadoop.mapreduce.Mapper[?, ?, ?, ?]],
      reducer: Option[(Class[? <: Partitioner[Text, Text]])]
  ): Job = {
    val c = new Configuration(conf)
    RunConfig.write(cfg, c)
    c.set(RunConfig.Keys.Logic, logic.getName)
    c.setBoolean("mapreduce.map.output.compress", true)
    c.setClass(
      "mapreduce.map.output.compress.codec",
      classOf[GzipCodec],
      classOf[org.apache.hadoop.io.compress.CompressionCodec]
    )
    val job = Job.getInstance(c, name)
    job.setJarByClass(classOf[OffsetMapperAdapter])
    // A legacy mapred.* class in a site config would silently bypass the new-API classes.
    job.getConfiguration.unset("mapred.mapper.class")
    job.getConfiguration.unset("mapred.reducer.class")
    val api = new JobConf(job.getConfiguration)
    api.setUseNewMapper(true)
    api.setUseNewReducer(true)
    job.getConfiguration.setBoolean("mapred.mapper.new-api", api.getUseNewMapper)
    job.getConfiguration.setBoolean("mapred.reducer.new-api", api.getUseNewReducer)

    job.setInputFormatClass(input)
    inputs.foreach(p => FileInputFormat.addInputPath(job, p))
    job.setMapperClass(mapper)
    job.setMapOutputKeyClass(classOf[Text])
    job.setMapOutputValueClass(classOf[Text])
    job.setOutputKeyClass(classOf[Text])
    job.setOutputValueClass(classOf[Text])
    LazyOutputFormat.setOutputFormatClass(job, classOf[TextOutputFormat[Text, Text]])
    MultipleOutputs.addNamedOutput(
      job,
      "out",
      classOf[TextOutputFormat[Text, Text]],
      classOf[Text],
      classOf[Text]
    )
    FileOutputFormat.setOutputPath(job, out)
    FileOutputFormat.setCompressOutput(job, true)
    FileOutputFormat.setOutputCompressorClass(job, classOf[GzipCodec])
    reducer match {
      case None => job.setNumReduceTasks(0)
      case Some(partitioner) =>
        job.setNumReduceTasks(cfg.partitions)
        job.setPartitionerClass(partitioner)
        job.setReducerClass(classOf[ReducerAdapter])
    }
    job
  }

  /** J01: DBLP XML (split-aware records) or JSONL cohort lines to works. Map-only. */
  def dblpExtract(
      conf: Configuration,
      cfg: RunConfig,
      inputs: Seq[Path],
      out: Path,
      cohort: Boolean = false,
      maxSplitBytes: Option[Long] = None
  ): Job = {
    // A-4: J01 reads DBLP only; any other or unknown dataset id would mislabel provenance.
    SourceTypes.requireDataset("dataset", cfg.datasetId, SourceType.Dblp, "job dblp-extract")
    InputRules.failIfRequiredAbsent(inputs.filterNot(InputRules.exists(conf, _)))
    val c = new Configuration(conf)
    maxSplitBytes.foreach(c.setLong("mapreduce.input.fileinputformat.split.maxsize", _))
    build(
      c,
      cfg,
      "scholarchain-J01-dblp-extract",
      if (cohort) classOf[DblpCohortExtractLogic] else classOf[DblpExtractLogic],
      if (cohort) classOf[TextInputFormat] else classOf[DblpRecordInputFormat],
      inputs,
      out,
      classOf[OffsetMapperAdapter],
      None
    )
  }

  /**
   * J02: one normalizer per source (`openalex`, `crossref`, `orcid`). Map-only. The run's dataset
   * id must be a known dataset id of the selected source (A-4), checked before anything else.
   */
  def sourceNormalize(
      conf: Configuration,
      cfg: RunConfig,
      source: String,
      inputs: Seq[Path],
      out: Path
  ): Job = {
    val selected: (Class[?], SourceType) = source match {
      case "openalex" => (classOf[OpenAlexNormalizeLogic], SourceType.OpenAlex)
      case "crossref" => (classOf[CrossrefNormalizeLogic], SourceType.Crossref)
      case "orcid" => (classOf[OrcidNormalizeLogic], SourceType.Orcid)
      case other => throw new IllegalArgumentException(s"no normalizer for source '$other'")
    }
    val logic = selected._1
    val sourceType = selected._2
    SourceTypes.requireDataset("dataset", cfg.datasetId, sourceType, s"source=$source")
    InputRules.failIfRequiredAbsent(inputs.filterNot(InputRules.exists(conf, _)))
    val job = build(
      conf,
      cfg,
      s"scholarchain-J02-normalize-$source",
      logic,
      classOf[WholeFileInputFormat],
      inputs,
      out,
      classOf[OffsetMapperAdapter],
      None
    )
    FileInputFormat.setInputPathFilter(job, classOf[JsonFileFilter])
    job
  }

  /**
   * Inputs of a downstream stage that exist, under the rule in [[InputRules]]. Lazy output leaves
   * no directory behind for an output kind that is empty by nature (no pairs, no rejects), so such
   * an OPTIONAL input may be absent; it is counted (`ABSENT_INPUTS`), named on stderr, and kept in
   * the job configuration key `scholarchain.absentInputs`. A REQUIRED input that is absent (a
   * misspelled or missing `works`, `index`, or `teams` path) fails the stage before it runs. When
   * no input exists (all optional), a fixed empty directory below `hadoop.tmp.dir` stands in, so
   * the job still runs, writes its empty parts, and counts zero.
   */
  def presentInputs(
      conf: Configuration,
      inputs: Seq[Path],
      optional: Set[String] = InputRules.NoOptional
  ): (Seq[Path], Seq[Path]) = {
    val (present, absent) = inputs.partition(InputRules.exists(conf, _))
    InputRules.failIfRequiredAbsent(absent, optional)
    absent.foreach(p => System.err.println(s"scholarchain: optional input $p is absent"))
    if (present.nonEmpty) (present, absent)
    else {
      val empty = new Path(conf.get("hadoop.tmp.dir", "/tmp"), "scholarchain-empty-input")
      empty.getFileSystem(conf).mkdirs(empty)
      (Seq(empty), absent)
    }
  }

  private def kv(
      conf: Configuration,
      cfg: RunConfig,
      name: String,
      logic: Class[?],
      mapper: Class[? <: org.apache.hadoop.mapreduce.Mapper[?, ?, ?, ?]],
      inputs: Seq[Path],
      out: Path,
      partitioner: Class[? <: Partitioner[Text, Text]],
      optional: Set[String] = InputRules.NoOptional
  ): Job = {
    val (present, absent) = presentInputs(conf, inputs, optional)
    val job = build(
      conf,
      cfg,
      name,
      logic,
      classOf[KeyValueTextInputFormat],
      present,
      out,
      mapper,
      Some(partitioner)
    )
    if (absent.nonEmpty) InputRules.setAbsent(job.getConfiguration, absent)
    job
  }

  /** J03 mapper class and reducer class are named separately: the reducer logic is set here. */
  private def withReducer(job: Job, reducer: Class[?]): Job = {
    job.getConfiguration.set(RunConfig.Keys.ReduceLogic, reducer.getName)
    job
  }

  def exactIndex(conf: Configuration, cfg: RunConfig, inputs: Seq[Path], out: Path): Job =
    withReducer(
      kv(
        conf,
        cfg,
        "scholarchain-J03-exact-identifier-index",
        classOf[ExactIndexMapper],
        classOf[KvMapperAdapter],
        inputs,
        out,
        classOf[PartitionKeyPartitioner]
      ),
      classOf[ExactIndexReducer]
    )

  def exactJoin(conf: Configuration, cfg: RunConfig, inputs: Seq[Path], out: Path): Job =
    withReducer(
      kv(
        conf,
        cfg,
        "scholarchain-J04-exact-identifier-join",
        classOf[ExactJoinMapper],
        classOf[KvMapperAdapter],
        inputs,
        out,
        classOf[PartitionKeyPartitioner]
      ),
      classOf[ExactJoinReducer]
    )

  def team(conf: Configuration, cfg: RunConfig, inputs: Seq[Path], out: Path): Job =
    withReducer(
      kv(
        conf,
        cfg,
        "scholarchain-J07-publication-team",
        classOf[TeamMapper],
        classOf[KvMapperAdapter],
        inputs,
        out,
        classOf[PartitionKeyPartitioner]
      ),
      classOf[TeamReducer]
    )

  def pairs(conf: Configuration, cfg: RunConfig, inputs: Seq[Path], out: Path): Job =
    withReducer(
      kv(
        conf,
        cfg,
        "scholarchain-J08-coauthor-pair-expansion",
        classOf[PairMapper],
        classOf[KvMapperAdapter],
        inputs,
        out,
        classOf[PartitionKeyPartitioner]
      ),
      classOf[PairReducer]
    )

  private def withPolicy(conf: Configuration, policyJson: String): Configuration = {
    BlockingPolicy.fromJson(policyJson) // fails fast on an invalid or unsupported policy
    val c = new Configuration(conf)
    c.set(BlockingPolicy.ConfKey, policyJson)
    c
  }

  /**
   * J05 pass 1: `works` to blocks. Secondary sort: the shuffle key is block + mention id + input
   * tag, partitioned and grouped by the block, so each reduce group is a sorted stream.
   */
  def blocking(
      conf: Configuration,
      cfg: RunConfig,
      policyJson: String,
      inputs: Seq[Path],
      out: Path
  ): Job = {
    val job = withReducer(
      kv(
        withPolicy(conf, policyJson),
        cfg,
        "scholarchain-J05-blocking-key",
        classOf[BlockingMapper],
        classOf[KvMapperAdapter],
        inputs,
        out,
        classOf[PartitionKeyPartitioner]
      ),
      classOf[PrimaryBlockReducer]
    )
    job.setGroupingComparatorClass(classOf[PartitionKeyGroupingComparator])
    job
  }

  /** J05 pass 2: members of oversize primary blocks to fallback-key blocks. */
  def reblock(
      conf: Configuration,
      cfg: RunConfig,
      policyJson: String,
      inputs: Seq[Path],
      out: Path
  ): Job = {
    val job = withReducer(
      kv(
        withPolicy(conf, policyJson),
        cfg,
        "scholarchain-J05-reblock-fallback",
        classOf[ReblockMapper],
        classOf[KvMapperAdapter],
        inputs,
        out,
        classOf[PartitionKeyPartitioner],
        InputRules.ReblockOptional
      ),
      classOf[FallbackBlockReducer]
    )
    job.setGroupingComparatorClass(classOf[PartitionKeyGroupingComparator])
    job
  }

  /** J06: blocks to MatchCandidate records. */
  def candidateJoin(
      conf: Configuration,
      cfg: RunConfig,
      policyJson: String,
      inputs: Seq[Path],
      out: Path
  ): Job =
    withReducer(
      kv(
        withPolicy(conf, policyJson),
        cfg,
        "scholarchain-J06-candidate-join",
        classOf[CandidateJoinMapper],
        classOf[KvMapperAdapter],
        inputs,
        out,
        classOf[PartitionKeyPartitioner],
        InputRules.JoinOptional
      ),
      classOf[CandidateJoinReducer]
    )

  /** J09. Writes `export/v1/...` below `out`; call [[exportManifests]] after it succeeds. */
  def graphExport(conf: Configuration, cfg: RunConfig, inputs: Seq[Path], out: Path): Job = {
    // A-4: the export snapshot's source type comes from this id (ExportManifests); refuse unknown.
    SourceTypes.requireKnown("exportDataset", cfg.exportDatasetId, "job export")
    withReducer(
      kv(
        conf,
        cfg,
        "scholarchain-J09-graph-candidate-export",
        classOf[ExportMapper],
        classOf[KvMapperAdapter],
        inputs,
        out,
        classOf[ExportPartitioner],
        InputRules.ExportOptional
      ),
      classOf[ExportReducer]
    )
  }

  /** Runs `job`; fails with the job name when it does not succeed. */
  def run(job: Job): Job = {
    if (!job.waitForCompletion(true)) sys.error(s"job failed: ${job.getJobName}")
    job
  }
}
