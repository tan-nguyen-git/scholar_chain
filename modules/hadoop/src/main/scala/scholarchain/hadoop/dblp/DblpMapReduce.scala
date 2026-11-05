package scholarchain.hadoop.dblp

import java.util.Locale

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.Path
import org.apache.hadoop.io.{LongWritable, Text}
import org.apache.hadoop.mapreduce.{Job, MapContext}
import org.apache.hadoop.mapreduce.lib.output.FileOutputFormat
import org.apache.hadoop.mapreduce.lib.output.TextOutputFormat
import org.apache.hadoop.mapred.JobConf

import scholarchain.core.model.*
import scholarchain.core.ids.StableIds
import scholarchain.core.validation.Validation
import upickle.default.writeJs
import ujson.*

object DblpCounters {
  object Ingestion {
    val FilesRead = "FILES_READ"
    val WorksAccepted = "WORKS_ACCEPTED"
    val AuthorsEmitted = "AUTHOR_MENTIONS_EMITTED"
    val WorksRejected = "WORKS_REJECTED"
    val InvalidOrcidAssertions = "INVALID_ORCID_ASSERTIONS"
    val CohortLinesRead = "COHORT_LINES_READ"
  }
}

/**
 * LEGACY draft (Phase 3 takeover), superseded by the J01 to J09 jobs in the other packages of this
 * module. Kept only because `tests/integration` and the entity-resolution tests still run it; its
 * output format, counters and strict filter (two or more authors, a DOI) are frozen. New work uses
 * `scholarchain.hadoop.extract.DblpExtractLogic` via `scholarchain.hadoop.runtime.Jobs`.
 *
 * Mapper business logic. The Java adapter supplies the erased bridge required by Hadoop's
 * Mapper.run.
 */
object DblpMapperLogic {
  def mapRecord(
      key: LongWritable,
      value: Text,
      context: MapContext[LongWritable, Text, Text, Text]
  ): Unit = {
    import DblpCounters.Ingestion.*
    context.getCounter("dblp", FilesRead).increment(1)
    val inputOffset = key.get
    val inputFile = context.getInputSplit match {
      case split: org.apache.hadoop.mapreduce.lib.input.FileSplit => split.getPath.toString
      case other => other.toString
    }
    val parsed = try DblpXmlParser.parse(value.toString)
    catch {
      case e: Exception =>
        emitRejected(
          context,
          inputFile,
          inputOffset,
          None,
          "MALFORMED_XML",
          e.getClass.getSimpleName
        )
        context.getCounter("dblp", WorksRejected).increment(1)
        return
    }

    emitParsed(parsed, context, inputFile, inputOffset)
  }

  /** Maps one deterministic source-derived DBLP cohort JSONL row (UTF-8, one record per line). */
  def mapCohortLine(
      key: LongWritable,
      value: Text,
      context: MapContext[LongWritable, Text, Text, Text]
  ): Unit = {
    import DblpCounters.Ingestion.*
    context.getCounter("dblp", CohortLinesRead).increment(1)
    val inputOffset = key.get
    val inputFile = context.getInputSplit match {
      case split: org.apache.hadoop.mapreduce.lib.input.FileSplit => split.getPath.toString
      case other => other.toString
    }
    val parsed = try {
      val row = ujson.read(value.toString).obj
      def string(name: String): Option[String] = row.get(name).collect { case Str(v) => v }
      val recordKey = string("dblp_key").filter(_.nonEmpty)
      val title = string("title").map(_.trim).filter(_.nonEmpty)
      val doi = string("doi").flatMap(raw => StableIds.normalizeDoi(raw).toOption)
      val year = row.get("year").flatMap {
        case Str(v) => v.toIntOption
        case Num(v) if v.isWhole && v >= Int.MinValue && v <= Int.MaxValue => Some(v.toInt)
        case _ => None
      }
      val recordType = string("record_type").filter(_.nonEmpty).getOrElse("unknown")
      val authors = (row.get("authors") match {
        case Some(Arr(values)) =>
          values.toVector.map { value =>
            val author = value.obj
            val name = author.get("name").collect { case Str(v) => v.trim }.getOrElse("")
            val asserted = author.get("orcid").collect { case Str(v) => v.trim }.filter(_.nonEmpty)
            ParsedAuthor(
              name,
              asserted.filter(StableIds.isValidOrcid),
              asserted.exists(o => !StableIds.isValidOrcid(o))
            )
          }
        case _ => Vector.empty
      }).filter(_.name.nonEmpty)

      val reason =
        if (recordKey.isEmpty) Some("MISSING_DBLP_KEY")
        else if (title.isEmpty) Some("MISSING_TITLE")
        else if (doi.isEmpty) Some("MISSING_OR_INVALID_DOI")
        else if (year.isEmpty) Some("MISSING_OR_INVALID_YEAR")
        else if (authors.size < 2) Some("FEWER_THAN_TWO_AUTHORS")
        else None
      reason match {
        case Some(code) => ParseResult(Vector.empty, Vector(RejectedWork(recordKey, code)))
        case None =>
          ParseResult(
            Vector(ParsedWork(recordKey.get, recordType, title.get, year, None, doi.get, authors)),
            Vector.empty
          )
      }
    } catch {
      case e: Exception =>
        ParseResult(
          Vector.empty,
          Vector(RejectedWork(None, s"MALFORMED_COHORT_JSON:${e.getClass.getSimpleName}"))
        )
    }
    emitParsed(parsed, context, inputFile, inputOffset)
  }

  private def emitParsed(
      parsed: ParseResult,
      context: MapContext[LongWritable, Text, Text, Text],
      inputFile: String,
      inputOffset: Long
  ): Unit = {
    import DblpCounters.Ingestion.*
    val datasetVersion =
      context.getConfiguration.get("scholarchain.datasetVersion", "2026-11-01-sample")
    val runId = context.getConfiguration.get(
      "scholarchain.pipelineRunId",
      "run-00000000-0000-4000-8000-000000000001"
    )
    val codeVersion = Option(context.getConfiguration.get("scholarchain.codeVersion"))
    val transformationVersion =
      context.getConfiguration.get("scholarchain.transformationVersion", "1.0.0")

    parsed.rejected.foreach { rejected =>
      emitRejected(context, inputFile, inputOffset, rejected.recordKey, rejected.reason, "")
      context.getCounter("dblp", WorksRejected).increment(1)
    }

    parsed.works.foreach { parsedWork =>
      val workId = s"dblp:${parsedWork.dblpKey}"
      val provenance = Provenance.create(
        Vector(SourceRef(SourceType.Dblp, "dblp", datasetVersion, parsedWork.dblpKey)),
        runId,
        "hadoop.normalize-dblp",
        transformationVersion,
        codeVersion
      )
      val normalizedAuthors = parsedWork.authors.zipWithIndex.map { case (author, i) =>
        // DBLP person keys are not part of this sample's author elements; do not turn names into
        // pseudo-identifiers because homonyms are possible.
        val sourceId = None
        if (author.hadInvalidOrcidAssertion) {
          context.getCounter("dblp", InvalidOrcidAssertions).increment(1)
          emitRejected(
            context,
            inputFile,
            inputOffset,
            Some(parsedWork.dblpKey),
            "INVALID_ORCID_ASSERTION",
            s"author-position=${i + 1}; invalid assertion omitted from normalized mention"
          )
        }
        AuthorMention
          .create(
            workId,
            i + 1,
            author.name,
            normalizeName(author.name),
            author.assertedOrcid,
            sourceId,
            Vector.empty,
            provenance.toOption.get
          )
          .toOption
          .get
      }
      val record = WorkRecord(
        WorkRecord.family.current,
        workId,
        SourceType.Dblp,
        parsedWork.dblpKey,
        parsedWork.title,
        normalizeTitle(parsedWork.title),
        parsedWork.year,
        None,
        Some(parsedWork.doi),
        None,
        normalizedAuthors,
        None,
        provenance.toOption.get
      )
      Validation.validate(record) match {
        case Left(errors) =>
          emitRejected(
            context,
            inputFile,
            inputOffset,
            Some(parsedWork.dblpKey),
            "SHARED_RECORD_INVALID",
            errors.toString
          )
          context.getCounter("dblp", WorksRejected).increment(1)
        case Right(valid) =>
          context.write(
            new Text(s"work:${parsedWork.dblpKey}"),
            new Text(
              Obj(
                "type" -> Str("work"),
                "inputFile" -> Str(inputFile),
                "inputOffset" -> Num(inputOffset.toDouble),
                "record" -> writeJs(valid)
              ).toString
            )
          )
          context.getCounter("dblp", WorksAccepted).increment(1)
          valid.authors.foreach { author =>
            context.write(
              new Text(s"author:${parsedWork.dblpKey}:${author.position}"),
              new Text(
                Obj(
                  "type" -> Str("author-mention"),
                  "inputFile" -> Str(inputFile),
                  "inputOffset" -> Num(inputOffset.toDouble),
                  "record" -> writeJs(author)
                ).toString
              )
            )
            context.getCounter("dblp", AuthorsEmitted).increment(1)
          }
      }
    }
  }

  private def emitRejected(
      context: MapContext[LongWritable, Text, Text, Text],
      inputFile: String,
      inputOffset: Long,
      key: Option[String],
      reason: String,
      detail: String
  ): Unit = {
    val record = Obj(
      "type" -> Str("rejected-record"),
      "inputFile" -> Str(inputFile),
      "inputOffset" -> Num(inputOffset.toDouble),
      "recordKey" -> key.map(Str(_)).getOrElse(Null),
      "reasonCode" -> Str(reason),
      "detail" -> Str(detail)
    )
    context.write(new Text(s"reject:${key.getOrElse("file")}:$reason"), new Text(record.toString))
  }

  private def normalizeName(name: String): String =
    name.trim.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ")

  private def normalizeTitle(title: String): String = normalizeName(title)
}

object DblpMapReduce {
  def configure(
      configuration: Configuration,
      input: Path,
      output: Path,
      datasetVersion: String = "2026-11-01-sample",
      pipelineRunId: String = "run-00000000-0000-4000-8000-000000000001"
  ): Job = {
    configuration.set("mapreduce.framework.name", "local")
    configuration.set("fs.defaultFS", "file:///")
    configuration.set("scholarchain.datasetVersion", datasetVersion)
    configuration.set("scholarchain.pipelineRunId", pipelineRunId)
    configuration.setLong("scholarchain.hadoop.maxInputBytes", 1024L * 1024)
    val job = Job.getInstance(configuration, "scholarchain-dblp-normalize")
    job.setJarByClass(classOf[DblpXmlMapper])
    // A legacy mapred.mapper.class in a site/default Hadoop config forces compatibility mode and
    // silently bypasses Job.setMapperClass. Clear it and affirm the new API on the submitted conf.
    job.getConfiguration.unset("mapred.mapper.class")
    job.getConfiguration.unset("mapred.reducer.class")
    val apiConfig = new JobConf(job.getConfiguration)
    apiConfig.setUseNewMapper(true)
    apiConfig.setUseNewReducer(true)
    job.getConfiguration.setBoolean("mapred.mapper.new-api", apiConfig.getUseNewMapper)
    job.getConfiguration.setBoolean("mapred.reducer.new-api", apiConfig.getUseNewReducer)
    job.setInputFormatClass(classOf[DblpXmlInputFormat])
    job.setMapOutputKeyClass(classOf[Text])
    job.setMapOutputValueClass(classOf[Text])
    job.setOutputKeyClass(classOf[Text])
    job.setOutputValueClass(classOf[Text])
    job.setOutputFormatClass(classOf[TextOutputFormat[Text, Text]])
    job.setNumReduceTasks(0)
    job.setMapperClass(classOf[DblpXmlMapper])
    job.getConfiguration.set("mapreduce.job.map.class", classOf[DblpXmlMapper].getName)
    org.apache.hadoop.mapreduce.lib.input.FileInputFormat.addInputPath(job, input)
    FileOutputFormat.setOutputPath(job, output)
    job
  }

  /**
   * Configures TextInputFormat for decompressed UTF-8 JSONL cohort files (not the `.gz` archive).
   */
  def configureCohort(
      configuration: Configuration,
      input: Path,
      output: Path,
      datasetVersion: String = "2026-11-01-scale",
      pipelineRunId: String = "run-00000000-0000-4000-8000-000000000001",
      maxSplitBytes: Long = 1024L * 1024
  ): Job = {
    configuration.set("mapreduce.framework.name", "local")
    configuration.set("fs.defaultFS", "file:///")
    configuration.set("scholarchain.datasetVersion", datasetVersion)
    configuration.set("scholarchain.pipelineRunId", pipelineRunId)
    val job = Job.getInstance(configuration, "scholarchain-dblp-jsonl-normalize")
    job.setJarByClass(classOf[DblpCohortMapper])
    job.getConfiguration.unset("mapred.mapper.class")
    job.getConfiguration.unset("mapred.reducer.class")
    val apiConfig = new JobConf(job.getConfiguration)
    apiConfig.setUseNewMapper(true)
    apiConfig.setUseNewReducer(true)
    job.getConfiguration.setBoolean("mapred.mapper.new-api", apiConfig.getUseNewMapper)
    job.getConfiguration.setBoolean("mapred.reducer.new-api", apiConfig.getUseNewReducer)
    job.getConfiguration.setLong("mapreduce.input.fileinputformat.split.maxsize", maxSplitBytes)
    job.setInputFormatClass(classOf[org.apache.hadoop.mapreduce.lib.input.TextInputFormat])
    job.setMapOutputKeyClass(classOf[Text])
    job.setMapOutputValueClass(classOf[Text])
    job.setOutputKeyClass(classOf[Text])
    job.setOutputValueClass(classOf[Text])
    job.setOutputFormatClass(classOf[TextOutputFormat[Text, Text]])
    job.setNumReduceTasks(0)
    job.setMapperClass(classOf[DblpCohortMapper])
    org.apache.hadoop.mapreduce.lib.input.FileInputFormat.addInputPath(job, input)
    FileOutputFormat.setOutputPath(job, output)
    job
  }

  def main(args: Array[String]): Unit = {
    require(args.length == 2, "usage: DblpMapReduce <input-xml> <output-dir>")
    val job = configure(new Configuration(), new Path(args(0)), new Path(args(1)))
    if (!job.waitForCompletion(true)) sys.error("DBLP MapReduce job failed")
    job.getCounters
      .getGroup("dblp")
      .forEach(c => println(s"COUNTER dblp ${c.getName} ${c.getValue}"))
  }
}

/**
 * Local single-machine entry point for the JSONL cohort job. Prints counters as `COUNTER` lines.
 */
object DblpCohortRun {
  def run(input: Path, output: Path, datasetVersion: String, runId: String): Job = {
    val job =
      DblpMapReduce.configureCohort(new Configuration(), input, output, datasetVersion, runId)
    if (!job.waitForCompletion(true)) sys.error("DBLP cohort MapReduce job failed")
    job
  }

  def main(args: Array[String]): Unit = {
    require(
      args.length == 4,
      "usage: DblpCohortRun <input-jsonl> <output-dir> <datasetVersion> <pipelineRunId>"
    )
    val job = run(new Path(args(0)), new Path(args(1)), args(2), args(3))
    val counters = job.getCounters
    counters.getGroup("dblp").forEach(c => println(s"COUNTER dblp ${c.getName} ${c.getValue}"))
    val task = org.apache.hadoop.mapreduce.TaskCounter.values()
    task.foreach { t =>
      val value = counters.findCounter(t).getValue
      if (value != 0L) println(s"COUNTER task ${t.name} $value")
    }
  }
}
