package scholarchain.hadoop.runtime

import java.io.{ByteArrayOutputStream, IOException}
import java.nio.charset.StandardCharsets.UTF_8

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.{Path, PathFilter}
import org.apache.hadoop.io.compress.CompressionCodecFactory
import org.apache.hadoop.io.{LongWritable, Text}
import org.apache.hadoop.mapreduce.lib.input.{FileInputFormat, FileSplit}
import org.apache.hadoop.mapreduce.lib.output.{FileOutputFormat, MultipleOutputs}
import org.apache.hadoop.mapreduce.{
  InputSplit,
  JobContext,
  MapContext,
  Partitioner,
  RecordReader,
  ReduceContext,
  TaskAttemptContext,
  TaskInputOutputContext
}
import scholarchain.hadoop.common.*
import scholarchain.hadoop.extract.{
  KvMapLogic,
  OffsetMapLogic,
  ReduceLogic,
  StreamReduceLogic,
  TaskEnv
}
import scholarchain.hadoop.graphexport.GraphExport

/**
 * Emitter over a task context. `output == ""` writes the shuffle (or, in a map-only job, nothing:
 * map-only jobs use named outputs only). Named outputs go to `<output>/part-<m|r>-NNNNN.gz` below
 * the job output directory through MultipleOutputs, gzip-compressed with the job.
 */
final class MosEmitter(
    mos: MultipleOutputs[Text, Text],
    ctx: TaskInputOutputContext[?, ?, Text, Text]
) extends Emitter {
  override def emit(output: String, key: String, value: String): Unit =
    if (output.isEmpty) ctx.write(new Text(key), new Text(value))
    else
      mos.write(
        "out",
        if (key == null) null.asInstanceOf[Text] else new Text(key),
        new Text(value),
        output + "/part"
      )

  override def count(name: String, n: Long): Unit =
    ctx.getCounter(Ctr.Group, name).increment(n)

  def close(): Unit = mos.close()
}

final class OffsetTask(logic: OffsetMapLogic, cfg: RunConfig, em: MosEmitter, file: String) {
  def map(offset: Long, value: String): Unit = logic.map(cfg, em, file, offset, value)
  def close(): Unit = em.close()
}

final class KvTask(logic: KvMapLogic, cfg: RunConfig, em: MosEmitter, file: String) {
  def map(key: String, value: String): Unit = logic.map(cfg, em, file, key, value)
  def close(): Unit = em.close()
}

final class ReduceTask(
    logic: ReduceLogic,
    cfg: RunConfig,
    em: MosEmitter,
    taskIndex: Int = 0,
    largeGroupThreshold: Int = ReduceTask.DefaultLargeGroup
) {
  private var maxGroup = 0L

  /** Task 0 reports the optional inputs that were absent, so the job counter is the real count. */
  def countAbsentInputs(n: Int): Unit = if (taskIndex == 0 && n > 0) em.count(Ctr.AbsentInputs, n)

  def reduce(key: Text, values: java.lang.Iterable[Text]): Unit = logic match {
    case s: StreamReduceLogic => reduceStream(s, key, values)
    case _ => reduceBuffered(key, values)
  }

  /**
   * Streaming path: the values are handed over lazily, one `Text` at a time, so the task never
   * materializes the group. The key is read before the first value because a grouping comparator
   * makes Hadoop advance the key object while the values are consumed.
   */
  private def reduceStream(
      s: StreamReduceLogic,
      key: Text,
      values: java.lang.Iterable[Text]
  ): Unit = {
    val first = key.toString
    val it = values.iterator()
    var seen = 0L
    val counting = new Iterator[String] {
      override def hasNext: Boolean = it.hasNext
      override def next(): String = { seen += 1; it.next().toString }
    }
    s.reduceStream(cfg, em, first, counting)
    while (counting.hasNext) { counting.next(); () } // a stream logic must not leave values unread
    if (s.trackGroups) {
      maxGroup = math.max(maxGroup, seen)
      if (seen > largeGroupThreshold) em.count(Ctr.LargeGroupRecords, 1)
    }
  }

  private def reduceBuffered(key: Text, values: java.lang.Iterable[Text]): Unit = {
    val b = Vector.newBuilder[String]
    val it = values.iterator()
    while (it.hasNext) b += it.next().toString
    val vs = b.result()
    if (logic.trackGroups) {
      maxGroup = math.max(maxGroup, vs.size.toLong)
      if (vs.size > largeGroupThreshold) em.count(Ctr.LargeGroupRecords, 1)
    }
    logic.reduce(cfg, em, key.toString, vs)
  }
  def close(): Unit = {
    logic.close(cfg, em)
    if (logic.trackGroups && maxGroup > 0) em.count(Ctr.maxGroupValuesOfTask(taskIndex), maxGroup)
    em.close()
  }
}

object ReduceTask {

  /** Configuration key of the hot-key threshold: groups with more values are counted. */
  val LargeGroupKey = "scholarchain.largeGroup.threshold"
  val DefaultLargeGroup = 100
}

/** Called from the thin Java adapters, which exist only to give Hadoop concrete erased classes. */
object Glue {
  private def logic[A](conf: Configuration, key: String): A =
    Class
      .forName(conf.get(key))
      .getDeclaredConstructor()
      .newInstance()
      .asInstanceOf[A]

  private def inputFile(ctx: MapContext[?, ?, ?, ?]): String = ctx.getInputSplit match {
    case f: FileSplit => f.getPath.toString
    case other => other.toString
  }

  def offsetTask(ctx: MapContext[?, ?, Text, Text]): OffsetTask =
    new OffsetTask(
      logic[OffsetMapLogic](ctx.getConfiguration, RunConfig.Keys.Logic),
      RunConfig.read(ctx.getConfiguration),
      new MosEmitter(new MultipleOutputs[Text, Text](ctx), ctx),
      inputFile(ctx)
    )

  def kvTask(ctx: MapContext[?, ?, Text, Text]): KvTask = {
    val l = logic[KvMapLogic](ctx.getConfiguration, RunConfig.Keys.Logic)
    val cfg = RunConfig.read(ctx.getConfiguration)
    l.open(cfg, ctx.getConfiguration)
    new KvTask(
      l,
      cfg,
      new MosEmitter(new MultipleOutputs[Text, Text](ctx), ctx),
      inputFile(ctx)
    )
  }

  def reduceTask(ctx: ReduceContext[?, ?, Text, Text]): ReduceTask = {
    val cfg = RunConfig.read(ctx.getConfiguration)
    val l = logic[ReduceLogic](ctx.getConfiguration, RunConfig.Keys.ReduceLogic)
    val env = new TaskEnv {
      override def taskIndex: Int = ctx.getTaskAttemptID.getTaskID.getId
      override def workDir: String = FileOutputFormat.getWorkOutputPath(ctx).toString
      override def hadoopConf: Configuration = ctx.getConfiguration
    }
    l.open(cfg, env)
    val task = new ReduceTask(
      l,
      cfg,
      new MosEmitter(new MultipleOutputs[Text, Text](ctx), ctx),
      env.taskIndex,
      ctx.getConfiguration.getInt(ReduceTask.LargeGroupKey, ReduceTask.DefaultLargeGroup)
    )
    task.countAbsentInputs(InputRules.absentCount(ctx.getConfiguration))
    task
  }
}

/**
 * Partition strategy for J03, J04, J07 and J08: SHA-256 of the partition key (the shuffle key up to
 * `\u0001`), as `SparkExport.partitionIndex`. The hash is stable across JVMs and Hadoop versions,
 * unlike `hashCode`, so the same key lands in the same reducer in every run.
 */
final class PartitionKeyPartitioner extends Partitioner[Text, Text] {
  override def getPartition(key: Text, value: Text, numPartitions: Int): Int =
    PartitionKeyPartitioner.partition(key.toString, numPartitions)
}

object PartitionKeyPartitioner {
  def partition(shuffleKey: String, numPartitions: Int): Int =
    scholarchain.core.model.SparkExport
      .partitionIndex(Keys.partitionKeyOf(shuffleKey), numPartitions)
}

/**
 * Grouping comparator for secondary sort (J05): two keys are in one reduce group when the parts
 * before `\u0001` are equal, while the shuffle still sorts by the full key. The comparison is the
 * unsigned UTF-8 byte order that `Text` itself uses, so groups are contiguous in the sorted stream.
 */
final class PartitionKeyGroupingComparator
    extends org.apache.hadoop.io.WritableComparator(classOf[Text], true) {
  override def compare(
      a: org.apache.hadoop.io.WritableComparable[?],
      b: org.apache.hadoop.io.WritableComparable[?]
  ): Int =
    scholarchain.core.json.Utf8Order.compare(
      Keys.partitionKeyOf(a.toString),
      Keys.partitionKeyOf(b.toString)
    )
}

/** J09 partitioner: the part index is part of the shuffle key, so reducer r writes part r. */
final class ExportPartitioner extends Partitioner[Text, Text] {
  override def getPartition(key: Text, value: Text, numPartitions: Int): Int =
    ExportPartitioner.partition(key.toString, numPartitions)
}

object ExportPartitioner {
  def partition(shuffleKey: String, numPartitions: Int): Int = {
    val idx = GraphExport.indexOf(shuffleKey)
    if (idx >= numPartitions)
      throw new IllegalStateException(s"part index $idx outside $numPartitions reducers")
    idx
  }
}

/** Keeps `*.json` and `*.json.gz` files (and directories) when scanning a source directory. */
final class JsonFileFilter extends PathFilter {
  override def accept(path: Path): Boolean = {
    val n = path.getName
    n.endsWith(".json") || n.endsWith(".json.gz") || !n.contains(".")
  }
}

/**
 * One whole file per record, for source dumps where a file is one JSON document. Not splittable.
 * Key = 0, value = the file text decoded as UTF-8. Files over `scholarchain.wholeFile.maxBytes`
 * (default 32 MiB) fail the task rather than being buffered.
 */
final class WholeFileInputFormat extends FileInputFormat[LongWritable, Text] {
  override protected def isSplitable(context: JobContext, file: Path): Boolean = false
  override def createRecordReader(
      split: InputSplit,
      context: TaskAttemptContext
  ): RecordReader[LongWritable, Text] = new WholeFileReader
}

final class WholeFileReader extends RecordReader[LongWritable, Text] {
  private val key = new LongWritable(0L)
  private val value = new Text()
  private var ready = false
  private var served = false

  override def initialize(split: InputSplit, context: TaskAttemptContext): Unit = {
    val fs = split.asInstanceOf[FileSplit]
    val conf = context.getConfiguration
    val limit = conf.getLong(RunConfig.Keys.WholeFileMaxBytes, 32L * 1024 * 1024)
    val path = fs.getPath
    val raw = path.getFileSystem(conf).open(path)
    val codec = new CompressionCodecFactory(conf).getCodec(path)
    val in = if (codec == null) raw else codec.createInputStream(raw)
    try {
      val out = new ByteArrayOutputStream()
      val buf = new Array[Byte](8192)
      var n = in.read(buf)
      while (n >= 0) {
        out.write(buf, 0, n)
        if (out.size() > limit) throw new IOException(s"$path exceeds the whole-file limit $limit")
        n = in.read(buf)
      }
      value.set(new String(out.toByteArray, UTF_8))
      ready = true
    } finally in.close()
  }

  override def nextKeyValue(): Boolean =
    if (ready && !served) { served = true; true }
    else false
  override def getCurrentKey: LongWritable = key
  override def getCurrentValue: Text = value
  override def getProgress: Float = if (served) 1.0f else 0.0f
  override def close(): Unit = ()
}
