package scholarchain.hadoop.dblp

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path as NioPath}
import scala.jdk.CollectionConverters.*
import java.io.{BufferedReader, InputStreamReader}
import java.util.zip.GZIPInputStream

import org.apache.hadoop.fs.Path
import org.apache.hadoop.io.{LongWritable, Text}
import org.apache.hadoop.mapreduce.Job
import org.apache.hadoop.mapreduce.{
  Counter,
  InputSplit,
  OutputCommitter,
  TaskAttemptID,
  TaskID,
  TaskType
}
import org.scalatest.funsuite.AnyFunSuite

final class DblpMapReduceSpec extends AnyFunSuite {
  test("TextInputFormat normalizes authentic DBLP scale-cohort JSONL rows") {
    val gzipInput = java.nio.file.Paths
      .get("..", "..", "datasets/scale-cohorts/dblp-2026-11-01/dblp-1000.jsonl.gz")
      .toAbsolutePath
      .normalize
    val temp = Files.createTempDirectory("scholarchain-hadoop-cohort-")
    val inputFile = temp.resolve("cohort.jsonl")
    val outputDirectory = new Path(temp.resolve("output").toUri)
    val stream = new BufferedReader(
      new InputStreamReader(new GZIPInputStream(Files.newInputStream(gzipInput)), UTF_8)
    )
    val rows = Vector.newBuilder[String]
    try {
      var count = 0
      var line = stream.readLine()
      while (line != null && count < 5) {
        rows += line
        count += 1
        line = stream.readLine()
      }
    } finally stream.close()
    val inputRows = rows.result()
    Files.write(inputFile, inputRows.asJava, UTF_8)
    val expectedAuthors = inputRows.map(row => ujson.read(row)("authors").arr.size).sum
    val job = DblpMapReduce.configureCohort(
      new org.apache.hadoop.conf.Configuration(),
      new Path(inputFile.toUri),
      outputDirectory,
      maxSplitBytes = 512L
    )

    assert(job.waitForCompletion(true))
    assert(counter(job, DblpCounters.Ingestion.CohortLinesRead) == 5L)
    assert(counter(job, DblpCounters.Ingestion.WorksAccepted) == 5L)
    assert(counter(job, DblpCounters.Ingestion.AuthorsEmitted) == expectedAuthors.toLong)
    assert(counter(job, DblpCounters.Ingestion.WorksRejected) == 0L)
    val outputFiles = Files.list(temp.resolve("output"))
    val lines = try
      outputFiles
        .iterator()
        .asScala
        .filter(_.getFileName.toString.startsWith("part-m-"))
        .toVector
        .sortBy(_.getFileName.toString)
        .flatMap(file => Files.readAllLines(file, UTF_8).asScala)
    finally outputFiles.close()
    assert(lines.count(_.contains("\"type\":\"work\"")) == 5)
    assert(lines.count(_.contains("\"type\":\"author-mention\"")) == expectedAuthors)
    assert(lines.forall(_.contains("2026-11-01-scale")))
    deleteTree(temp)
  }

  test("DblpCohortRun entry point runs the cohort job and accepts every authentic row") {
    val gzipInput = java.nio.file.Paths
      .get("..", "..", "datasets/scale-cohorts/dblp-2026-11-01/dblp-1000.jsonl.gz")
      .toAbsolutePath
      .normalize
    val temp = Files.createTempDirectory("scholarchain-hadoop-cohort-run-")
    val inputFile = temp.resolve("cohort.jsonl")
    val reader = new BufferedReader(
      new InputStreamReader(new GZIPInputStream(Files.newInputStream(gzipInput)), UTF_8)
    )
    val rows =
      try Iterator.continually(reader.readLine()).takeWhile(_ != null).take(20).toVector
      finally reader.close()
    Files.write(inputFile, rows.asJava, UTF_8)
    val job = DblpCohortRun.run(
      new Path(inputFile.toUri),
      new Path(temp.resolve("output").toUri),
      "2026-11-01-scale",
      "run-00000000-0000-4000-8000-000000000002"
    )
    assert(counter(job, DblpCounters.Ingestion.CohortLinesRead) == 20L)
    assert(counter(job, DblpCounters.Ingestion.WorksAccepted) == 20L)
    assert(counter(job, DblpCounters.Ingestion.WorksRejected) == 0L)
    val written = Files
      .list(temp.resolve("output"))
      .iterator()
      .asScala
      .toVector
      .filter(_.getFileName.toString.startsWith("part-m-"))
      .flatMap(f => Files.readAllLines(f, UTF_8).asScala)
    assert(written.count(_.contains("\"type\":\"work\"")) == 20)
    assert(
      written.forall(_.contains("2026-11-01-scale")) && written.forall(
        _.contains("run-00000000-0000-4000-8000-000000000002")
      )
    )
  }

  test("mapper method emits normalized shared records when invoked directly") {
    val inputPath = java.nio.file.Paths
      .get("..", "..", "datasets/samples/dblp/dblp-2026-11-01-sample.xml")
      .toAbsolutePath
      .normalize
    val xml = Files.readString(inputPath, java.nio.charset.Charset.forName("ISO-8859-1"))
    val mapper = new DblpXmlMapper
    val configuration = new org.apache.hadoop.conf.Configuration()
    configuration.set("scholarchain.datasetVersion", "2026-11-01-sample")
    val split = new org.apache.hadoop.mapreduce.lib.input.FileSplit(
      new Path(inputPath.toUri),
      0L,
      Files.size(inputPath),
      Array.empty[String]
    )
    val attemptId = new TaskAttemptID(new TaskID("local", 0, TaskType.MAP, 0), 0)
    val counters = new org.apache.hadoop.mapreduce.Counters()
    val records = scala.collection.mutable.ArrayBuffer.empty[(Text, Text)]
    val reporter = new org.apache.hadoop.mapreduce.StatusReporter {
      override def getCounter(name: Enum[?]): Counter = counters.findCounter(name)
      override def getCounter(group: String, name: String): Counter =
        counters.findCounter(group, name)
      override def progress(): Unit = ()
      override def getProgress: Float = 0.0f
      override def setStatus(status: String): Unit = ()
    }
    val committer = new OutputCommitter {
      override def setupJob(context: org.apache.hadoop.mapreduce.JobContext): Unit = ()
      override def setupTask(context: org.apache.hadoop.mapreduce.TaskAttemptContext): Unit = ()
      override def needsTaskCommit(
          context: org.apache.hadoop.mapreduce.TaskAttemptContext
      ): Boolean = false
      override def commitTask(context: org.apache.hadoop.mapreduce.TaskAttemptContext): Unit = ()
      override def abortTask(context: org.apache.hadoop.mapreduce.TaskAttemptContext): Unit = ()
    }
    val reader = new org.apache.hadoop.mapreduce.RecordReader[LongWritable, Text] {
      override def initialize(
          split: InputSplit,
          context: org.apache.hadoop.mapreduce.TaskAttemptContext
      ): Unit = ()
      override def nextKeyValue(): Boolean = false
      override def getCurrentKey: LongWritable = new LongWritable(0L)
      override def getCurrentValue: Text = new Text(xml)
      override def getProgress: Float = 0.0f
      override def close(): Unit = ()
    }
    val writer = new org.apache.hadoop.mapreduce.RecordWriter[Text, Text] {
      override def write(key: Text, value: Text): Unit = records += key -> value
      override def close(context: org.apache.hadoop.mapreduce.TaskAttemptContext): Unit = ()
    }
    val context = new mapper.Context {
      private val delegate =
        new org.apache.hadoop.mapreduce.task.MapContextImpl[LongWritable, Text, Text, Text](
          configuration,
          attemptId,
          reader,
          writer,
          committer,
          reporter,
          split
        )
      override def getConfiguration: org.apache.hadoop.conf.Configuration =
        delegate.getConfiguration
      override def getTaskAttemptID: TaskAttemptID = delegate.getTaskAttemptID
      override def getStatus: String = delegate.getStatus
      override def setStatus(status: String): Unit = delegate.setStatus(status)
      override def progress(): Unit = delegate.progress()
      override def getProgress: Float = delegate.getProgress
      override def getCounter(name: Enum[?]): Counter = delegate.getCounter(name)
      override def getCounter(group: String, name: String): Counter =
        delegate.getCounter(group, name)
      override def getOutputCommitter: OutputCommitter = delegate.getOutputCommitter
      override def write(key: Text, value: Text): Unit = delegate.write(key, value)
      override def getInputSplit: InputSplit = delegate.getInputSplit
      override def nextKeyValue(): Boolean = delegate.nextKeyValue()
      override def getCurrentKey: LongWritable = delegate.getCurrentKey
      override def getCurrentValue: Text = delegate.getCurrentValue
      override def getJobID: org.apache.hadoop.mapreduce.JobID = delegate.getJobID
      override def getWorkingDirectory: Path = delegate.getWorkingDirectory
      override def getCredentials: org.apache.hadoop.security.Credentials = delegate.getCredentials
      override def getNumReduceTasks: Int = delegate.getNumReduceTasks
      override def getOutputKeyClass: Class[?] = delegate.getOutputKeyClass
      override def getOutputValueClass: Class[?] = delegate.getOutputValueClass
      override def getMapOutputKeyClass: Class[?] = delegate.getMapOutputKeyClass
      override def getMapOutputValueClass: Class[?] = delegate.getMapOutputValueClass
      override def getJobName: String = delegate.getJobName
      override def getJar: String = delegate.getJar
      override def getUser: String = delegate.getUser
      override def getCombinerClass: Class[? <: org.apache.hadoop.mapreduce.Reducer[?, ?, ?, ?]] =
        delegate.getCombinerClass
      override def getInputFormatClass: Class[? <: org.apache.hadoop.mapreduce.InputFormat[?, ?]] =
        delegate.getInputFormatClass
      override def getMapperClass: Class[? <: org.apache.hadoop.mapreduce.Mapper[?, ?, ?, ?]] =
        delegate.getMapperClass
      override def getReducerClass: Class[? <: org.apache.hadoop.mapreduce.Reducer[?, ?, ?, ?]] =
        delegate.getReducerClass
      override def getOutputFormatClass
          : Class[? <: org.apache.hadoop.mapreduce.OutputFormat[?, ?]] =
        delegate.getOutputFormatClass
      override def getPartitionerClass: Class[? <: org.apache.hadoop.mapreduce.Partitioner[?, ?]] =
        delegate.getPartitionerClass
      override def getSortComparator: org.apache.hadoop.io.RawComparator[?] =
        delegate.getSortComparator
      override def getCombinerKeyGroupingComparator: org.apache.hadoop.io.RawComparator[?] =
        delegate.getCombinerKeyGroupingComparator
      override def getGroupingComparator: org.apache.hadoop.io.RawComparator[?] =
        delegate.getGroupingComparator
      override def getProfileEnabled: Boolean = delegate.getProfileEnabled
      override def getProfileParams: String = delegate.getProfileParams
      override def getProfileTaskRange(
          isMap: Boolean
      ): org.apache.hadoop.conf.Configuration.IntegerRanges = delegate.getProfileTaskRange(isMap)
      override def getJobSetupCleanupNeeded: Boolean = delegate.getJobSetupCleanupNeeded
      override def getTaskCleanupNeeded: Boolean = delegate.getTaskCleanupNeeded
      override def getSymlink: Boolean = delegate.getSymlink
      override def getCacheArchives: Array[java.net.URI] = delegate.getCacheArchives
      override def getCacheFiles: Array[java.net.URI] = delegate.getCacheFiles
      override def getLocalCacheArchives: Array[Path] = delegate.getLocalCacheArchives
      override def getLocalCacheFiles: Array[Path] = delegate.getLocalCacheFiles
      override def getFileClassPaths: Array[Path] = delegate.getFileClassPaths
      override def getArchiveClassPaths: Array[Path] = delegate.getArchiveClassPaths
      override def getFileTimestamps: Array[String] = delegate.getFileTimestamps
      override def getArchiveTimestamps: Array[String] = delegate.getArchiveTimestamps
      override def getMaxMapAttempts: Int = delegate.getMaxMapAttempts
      override def getMaxReduceAttempts: Int = delegate.getMaxReduceAttempts
    }

    mapper.map(new LongWritable(0L), new Text(xml), context)
    assert(records.count(_._2.toString.contains("\"type\":\"work\"")) == 5)
    assert(records.count(_._2.toString.contains("\"type\":\"author-mention\"")) == 13)
    assert(records.count(_._2.toString.contains("\"type\":\"rejected-record\"")) == 2)
    assert(counters.findCounter("dblp", DblpCounters.Ingestion.FilesRead).getValue == 1L)
  }

  test("local MapReduce normalizes the bounded DBLP sample with deterministic counts and rejects") {
    val input = new Path(
      java.nio.file.Paths
        .get("..", "..", "datasets/samples/dblp/dblp-2026-11-01-sample.xml")
        .toAbsolutePath
        .normalize
        .toUri
    )
    val temp = Files.createTempDirectory("scholarchain-hadoop-dblp-")
    val output = new Path(temp.resolve("output").toUri)
    val job = DblpMapReduce.configure(new org.apache.hadoop.conf.Configuration(), input, output)

    assert(job.waitForCompletion(true))
    val part = temp.resolve("output/part-m-00000")
    val lines = Files.readAllLines(part, UTF_8).asScala.toVector
    assert(counter(job, DblpCounters.Ingestion.FilesRead) == 1L)
    assert(counter(job, DblpCounters.Ingestion.WorksAccepted) == 5L)
    assert(counter(job, DblpCounters.Ingestion.AuthorsEmitted) == 13L)
    assert(counter(job, DblpCounters.Ingestion.WorksRejected) == 2L)
    assert(counter(job, DblpCounters.Ingestion.InvalidOrcidAssertions) == 0L)

    assert(lines.size == 20) // five work records, thirteen author mentions, two rejected works
    assert(lines.count(_.contains("\"type\":\"work\"")) == 5)
    assert(lines.count(_.contains("\"type\":\"author-mention\"")) == 13)
    assert(lines.count(_.contains("\"type\":\"rejected-record\"")) == 2)
    def payload(line: String): ujson.Value = ujson.read(line.substring(line.indexOf('\t') + 1))
    val authorNames = lines
      .filter(_.contains("\"type\":\"author-mention\""))
      .map(line => payload(line)("record")("rawName").str)
    assert(authorNames.contains("Václav Hlavác"))
    assert(lines.exists(_.contains("FEWER_THAN_TWO_AUTHORS")))
    assert(
      lines.exists(_.contains("\"pipelineRunId\":\"run-00000000-0000-4000-8000-000000000001\""))
    )

    val secondOutput = new Path(temp.resolve("output-second").toUri)
    val secondJob =
      DblpMapReduce.configure(new org.apache.hadoop.conf.Configuration(), input, secondOutput)
    assert(secondJob.waitForCompletion(true))
    val secondPart = temp.resolve("output-second/part-m-00000")
    val outputBytes = Files.readAllBytes(part)
    assert(java.util.Arrays.equals(outputBytes, Files.readAllBytes(secondPart)))
    val digest = java.security.MessageDigest.getInstance("SHA-256").digest(outputBytes)
    println(s"DBLP_HADOOP_SAMPLE_OUTPUT_SHA256=${digest.map(b => f"${b & 0xff}%02x").mkString}")
    deleteTree(temp)
  }

  private def counter(job: Job, name: String): Long =
    job.getCounters.findCounter("dblp", name).getValue

  private def deleteTree(root: NioPath): Unit = {
    val paths = Files.walk(root)
    try
      paths
        .iterator()
        .asScala
        .toVector
        .sortBy(_.getNameCount)
        .reverse
        .foreach(Files.deleteIfExists(_))
    finally paths.close()
  }
}
