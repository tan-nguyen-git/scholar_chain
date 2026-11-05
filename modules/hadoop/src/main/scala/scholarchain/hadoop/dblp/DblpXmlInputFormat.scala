package scholarchain.hadoop.dblp

import java.io.ByteArrayOutputStream
import java.nio.charset.Charset

import org.apache.hadoop.fs.Path
import org.apache.hadoop.io.{LongWritable, Text}
import org.apache.hadoop.mapreduce.InputSplit
import org.apache.hadoop.mapreduce.JobContext
import org.apache.hadoop.mapreduce.RecordReader
import org.apache.hadoop.mapreduce.TaskAttemptContext
import org.apache.hadoop.mapreduce.lib.input.FileInputFormat
import org.apache.hadoop.mapreduce.lib.input.FileSplit

/**
 * Bounded whole-file input for the local integration fixture. The size cap intentionally prevents
 * this starter from buffering a full DBLP release in one mapper; production-scale work needs a
 * streaming, split-aware XML input format before larger inputs are run.
 */
final class DblpXmlInputFormat extends FileInputFormat[LongWritable, Text] {
  override protected def isSplitable(context: JobContext, file: Path): Boolean = false

  override def createRecordReader(
      split: InputSplit,
      context: TaskAttemptContext
  ): RecordReader[LongWritable, Text] = new DblpWholeFileRecordReader
}

final class DblpWholeFileRecordReader extends RecordReader[LongWritable, Text] {
  private val key = new LongWritable(0L)
  private val value = new Text()
  private var loaded = false
  private var available = false

  override def initialize(split: InputSplit, context: TaskAttemptContext): Unit = {
    val fileSplit = split.asInstanceOf[FileSplit]
    val limit = context.getConfiguration.getLong("scholarchain.hadoop.maxInputBytes", 1024L * 1024)
    require(fileSplit.getLength <= limit, s"input exceeds bounded whole-file limit ($limit bytes)")
    val in = fileSplit.getPath.getFileSystem(context.getConfiguration).open(fileSplit.getPath)
    val out = new ByteArrayOutputStream(math.min(fileSplit.getLength, limit).toInt)
    try {
      val buffer = new Array[Byte](8192)
      var n = in.read(buffer)
      while (n >= 0) {
        out.write(buffer, 0, n)
        n = in.read(buffer)
      }
    } finally in.close()

    // DBLP exports declare ISO-8859-1. Convert once to Unicode before handing XML to the parser.
    value.set(new String(out.toByteArray, Charset.forName("ISO-8859-1")))
    available = true
    loaded = true
  }

  override def nextKeyValue(): Boolean = {
    if (available) {
      available = false
      true
    } else false
  }

  override def getCurrentKey: LongWritable = key
  override def getCurrentValue: Text = value
  override def getProgress: Float = if (loaded) 1.0f else 0.0f
  override def close(): Unit = ()
}
