package scholarchain.hadoop.extract

import java.io.{BufferedInputStream, IOException, InputStream}
import java.nio.charset.Charset
import java.util.Locale

import org.apache.hadoop.fs.Path
import org.apache.hadoop.io.compress.CompressionCodecFactory
import org.apache.hadoop.io.{LongWritable, Text}
import org.apache.hadoop.mapreduce.lib.input.{FileInputFormat, FileSplit}
import org.apache.hadoop.mapreduce.{InputSplit, JobContext, RecordReader, TaskAttemptContext}
import scholarchain.hadoop.common.Ctr

/**
 * Split-aware reader of complete top-level DBLP records. A record belongs to the split that holds
 * the first byte of its start tag; the reader scans forward from the split start to the first
 * record start tag, and reads past the split end to finish its last record. Key = byte offset of
 * the record start in the (possibly decompressed) file; value = the record's XML text decoded with
 * the file's declared encoding.
 *
 * Record boundaries come from the element names the DBLP DTD allows below `<dblp>`
 * ([[DblpRecordParser.RecordTags]]); these never nest, and `<` never occurs unescaped in text. A
 * record ends at the first of: its own matching close tag; the next record start tag (a `<`
 * followed by a record element name and a delimiter, the same lexical test the split scan uses);
 * the end of input. A record that ends at the next record start tag is unclosed: its text (without
 * the next start tag) is handed out as one value, which fails to parse and becomes exactly one
 * counted MALFORMED_RECORD reject, and the next record is read normally. Because the reader that
 * owns an unclosed record stops at the same start tag at which a later split's scan resynchronizes,
 * every record is read by exactly one split, none twice and none lost, whatever the split
 * boundaries are, also when the unclosed record straddles a split boundary.
 *
 * Memory per record is bounded: at most [[DblpRecordReader.DefaultMaxRecordBytes]] bytes (4 MiB,
 * configurable with [[DblpRecordReader.MaxRecordBytesKey]]) of one record are buffered. A record
 * longer than that is still scanned to its end by the same rule, without buffering, and is handed
 * out as one over-cap marker value ([[DblpRecordReader.OversizeMarker]]) holding the buffered
 * prefix, which the extract job turns into one counted MALFORMED_RECORD reject
 * (`OVERSIZE_INPUT_RECORDS` +1).
 *
 * CDATA sections, comments and processing instructions are skipped as units, both between records
 * and inside a record, so a `</article>` or `<article ` inside one of them neither ends a record
 * nor starts one. (A split that begins inside such a construct cannot know that; it resynchronizes
 * at the next record start tag. DBLP does not use these constructs.)
 *
 * Files that are not ASCII-compatible (UTF-16, UTF-32, EBCDIC) or declare an unknown encoding
 * cannot be scanned byte-wise. They yield exactly one marker record (from the split at offset 0)
 * that the extract job turns into a counted RejectedRecord; they are never skipped silently.
 *
 * Compressed files are not splittable: one mapper reads the whole decompressed stream.
 */
final class DblpRecordInputFormat extends FileInputFormat[LongWritable, Text] {
  override protected def isSplitable(context: JobContext, file: Path): Boolean =
    new CompressionCodecFactory(context.getConfiguration).getCodec(file) == null

  override def createRecordReader(
      split: InputSplit,
      context: TaskAttemptContext
  ): RecordReader[LongWritable, Text] = new DblpRecordReader
}

final class DblpRecordReader extends RecordReader[LongWritable, Text] {
  import DblpRecordReader.*

  private val key = new LongWritable(0L)
  private val value = new Text()
  private var in: InputStream = _
  private var pos = 0L
  private var end = 0L
  private var start = 0L
  private var charset: Charset = _
  private var done = false
  private var context: TaskAttemptContext = _
  private var unsupported: Option[String] = None
  private var splitStart = 0L
  private var first = true
  private var pending: ByteBuf = _
  private var maxRecordBytes = DefaultMaxRecordBytes

  /** True when the `<` at offset `pos - 1` was consumed by [[readRecord]] as the next start. */
  private var carriedStart = false

  override def initialize(split: InputSplit, ctx: TaskAttemptContext): Unit = {
    val fs = split.asInstanceOf[FileSplit]
    val conf = ctx.getConfiguration
    context = ctx
    maxRecordBytes = maxRecordBytesOf(conf.getLong(MaxRecordBytesKey, DefaultMaxRecordBytes))
    splitStart = fs.getStart
    val path = fs.getPath
    val fileSystem = path.getFileSystem(conf)
    val codec = new CompressionCodecFactory(conf).getCodec(path)
    val head =
      if (codec == null) fileSystem.open(path) else codec.createInputStream(fileSystem.open(path))
    detectEncoding(head) match {
      case Right(cs) => charset = cs
      case Left(message) => unsupported = Some(message)
    }
    val raw = fileSystem.open(path)
    if (codec == null) {
      raw.seek(fs.getStart)
      pos = fs.getStart
      end = fs.getStart + fs.getLength
      in = new BufferedInputStream(raw, 1 << 16)
    } else {
      pos = 0L
      end = Long.MaxValue
      in = new BufferedInputStream(codec.createInputStream(raw), 1 << 16)
    }
    start = pos
  }

  override def nextKeyValue(): Boolean =
    if (done) false
    else if (unsupported.isDefined) {
      done = true
      if (splitStart == 0L) {
        key.set(0L)
        value.set(UnsupportedMarker + unsupported.get)
        true
      } else false
    } else {
      val begin = findStart(countUnknown = first && start == 0L || !first)
      first = false
      if (begin < 0) { done = true; false }
      else {
        key.set(begin)
        val (bytes, overCap) = readRecord()
        val text = new String(bytes, charset)
        value.set(if (overCap) s"$OversizeMarker$maxRecordBytes:$text" else text)
        true
      }
    }

  private def read(): Int = {
    val b = in.read()
    if (b >= 0) pos += 1
    b
  }

  private def countSkipped(): Unit =
    try
      if (context != null) context.getCounter(Ctr.Group, Ctr.SkippedUnknownElement).increment(1)
    catch { case _: RuntimeException => () }

  /** Reads up to `n` bytes without a way back; callers `mark` and `reset` around it. */
  private def peek(n: Int): Array[Byte] = {
    val out = new Array[Byte](n)
    var i = 0
    var b = 0
    while (i < n && b >= 0) {
      b = in.read()
      if (b >= 0) { out(i) = b.toByte; i += 1 }
    }
    java.util.Arrays.copyOf(out, i)
  }

  private def startsWith(head: Array[Byte], prefix: Array[Byte]): Boolean =
    head.length >= prefix.length && prefix.indices.forall(i => head(i) == prefix(i))

  /** Consumes bytes through the first occurrence of `term` (or to end of input). */
  private def skipPast(term: Array[Byte]): Unit = {
    val window = new Array[Int](term.length)
    var finished = false
    while (!finished) {
      val b = read()
      if (b < 0) finished = true
      else {
        var i = 0
        while (i < window.length - 1) { window(i) = window(i + 1); i += 1 }
        window(window.length - 1) = b
        finished = term.indices.forall(j => window(j) == (term(j) & 0xff))
      }
    }
  }

  /**
   * Offset of the next record start tag that begins before `end`, or -1. Leaves `<` consumed. With
   * `countUnknown`, start tags of elements that are not records (and not the root) are counted, and
   * scanning continues past `end` up to the next record start tag so that the gap after a record is
   * counted exactly once, by the split that owns the record before it.
   */
  private def findStart(countUnknown: Boolean): Long = {
    var result = -1L
    var scanning = true
    // Nesting depth of unknown elements inside the gap, so only a top-level unknown element is
    // counted and not its children. The gap after a record starts at depth 0 for every split
    // layout, so the count does not depend on the splits.
    var depth = 0
    var inTag = false // inside the start tag of an unknown element
    var quote = 0
    var prev = 0
    while (scanning) {
      val b =
        if (carriedStart) { carriedStart = false; '<'.toInt }
        else read()
      if (b < 0) scanning = false
      else if (inTag && b != '<') {
        if (quote != 0) { if (b == quote) quote = 0 }
        else if (b == '"' || b == '\'') quote = b
        else if (b == '>') {
          inTag = false
          if (prev != '/') depth += 1 // not a self-closing tag
        }
        prev = b
      } else if (b == '<') {
        inTag = false
        val at = pos - 1
        if (at >= end && !countUnknown) scanning = false
        else {
          in.mark(64)
          val before = pos
          val head = peek(9)
          in.reset()
          pos = before
          if (startsWith(head, PiStart.drop(1))) { read(); skipPast(PiEnd) }
          else if (startsWith(head, CommentStart.drop(1))) {
            (0 until 3).foreach(_ => read()); skipPast(CommentEnd)
          } else if (startsWith(head, CdataStart.drop(1))) {
            (0 until 8).foreach(_ => read()); skipPast(CdataEnd)
          } else if (head.nonEmpty && head(0) == '/') {
            if (depth > 0) depth -= 1 // end tag of an unknown element
          } else {
            val name = new StringBuilder
            in.mark(48)
            var c = read()
            while (c >= 0 && name.length < 24 && isNameByte(c)) {
              name.append(c.toChar); c = read()
            }
            val delimiterOk =
              c == ' ' || c == '>' || c == '\n' || c == '\r' || c == '\t' || c == '/'
            in.reset()
            pos = before
            if (delimiterOk && DblpRecordParser.RecordTags.contains(name.toString)) {
              scanning = false
              if (at < end) {
                result = at
                pending = new ByteBuf(maxRecordBytes)
                pending.write('<')
              }
            } else if (name.nonEmpty && name.toString != "dblp") {
              if (countUnknown && depth == 0) countSkipped()
              inTag = true; quote = 0; prev = 0
            }
          }
        }
      }
    }
    result
  }

  /**
   * With the `<` just consumed: whether a record element name and a delimiter follow (the lexical
   * test of [[findStart]]). Consumes nothing more.
   */
  private def recordStartFollows(): Boolean = {
    in.mark(64)
    val before = pos
    val name = new StringBuilder
    var c = read()
    while (c >= 0 && name.length < 24 && isNameByte(c)) { name.append(c.toChar); c = read() }
    in.reset()
    pos = before
    val delimiterOk = c == ' ' || c == '>' || c == '\n' || c == '\r' || c == '\t' || c == '/'
    delimiterOk && DblpRecordParser.RecordTags.contains(name.toString)
  }

  /**
   * Reads from just after the start `<` through the first of: the matching `</tag>`; the next
   * record start tag (the record is unclosed; that `<` is consumed but not kept, and
   * [[carriedStart]] hands it to the next [[findStart]]); end of input (truncated input is kept).
   * Keeps at most `maxRecordBytes` bytes; past that it scans on by the same rule without buffering
   * and reports `overCap = true`. Returns the kept bytes and `overCap`.
   */
  private def readRecord(): (Array[Byte], Boolean) = {
    val buf = pending
    val tail = new Tail
    tail.write('<')
    var count = 1L // bytes of the record seen so far, kept or not
    var overCap = false
    def put(b: Int): Unit = {
      if (!overCap) { if (buf.size < maxRecordBytes) buf.write(b) else overCap = true }
      tail.write(b)
      count += 1
    }
    val tag = new StringBuilder
    var c = read()
    while (c >= 0 && isNameByte(c)) { tag.append(c.toChar); put(c); c = read() }
    val close = ("</" + tag.toString + ">").getBytes(Charset.forName("US-ASCII"))
    var finished = false
    var last = c
    if (last == '<' && recordStartFollows()) { carriedStart = true; finished = true }
    var mode = 0 // 0 markup, 1 comment, 2 CDATA, 3 processing instruction
    var modeStart = 0L
    while (!finished && last >= 0) {
      put(last)
      mode match {
        case 0 =>
          if (last == '>') { if (tail.endsWith(close)) finished = true }
          else if (last == '-') {
            if (tail.endsWith(CommentStart)) { mode = 1; modeStart = count }
          } else if (last == '[') {
            if (tail.endsWith(CdataStart)) { mode = 2; modeStart = count }
          } else if (last == '?') {
            if (tail.endsWith(PiStart)) { mode = 3; modeStart = count }
          }
        case 1 =>
          if (last == '>' && count - modeStart >= CommentEnd.length && tail.endsWith(CommentEnd))
            mode = 0
        case 2 =>
          if (last == '>' && count - modeStart >= CdataEnd.length && tail.endsWith(CdataEnd))
            mode = 0
        case _ =>
          if (last == '>' && count - modeStart >= PiEnd.length && tail.endsWith(PiEnd))
            mode = 0
      }
      if (!finished) {
        last = read()
        if (last == '<' && mode == 0 && recordStartFollows()) {
          // The next record starts here: this record is unclosed and ends before this `<`.
          carriedStart = true
          finished = true
        }
      }
    }
    (buf.toByteArray, overCap)
  }

  override def getCurrentKey: LongWritable = key
  override def getCurrentValue: Text = value
  override def getProgress: Float =
    if (end == Long.MaxValue || end == start) (if (done) 1.0f else 0.0f)
    else math.min(1.0f, (pos - start).toFloat / (end - start).toFloat)
  override def close(): Unit = if (in != null) in.close()
}

object DblpRecordReader {

  /** Prefix of the marker value handed out for a file that cannot be scanned. */
  val UnsupportedMarker = "\u0000scholarchain:unsupported-encoding:"

  /**
   * Prefix of the marker value handed out for a record longer than the byte cap. The full value is
   * `OversizeMarker + <cap in bytes> + ":" + <the buffered first cap bytes of the record>`.
   */
  val OversizeMarker = "\u0000scholarchain:record-over-byte-cap:"

  /**
   * Byte cap of one buffered DBLP record: 4 MiB (4194304 bytes). The largest DBLP records (works
   * with thousands of authors) are a few hundred KiB, so a real record never reaches it.
   */
  val DefaultMaxRecordBytes: Int = 4 * 1024 * 1024

  /** Configuration key that overrides the cap (bytes, from [[MinMaxRecordBytes]] to 1 GiB). */
  val MaxRecordBytesKey = "scholarchain.dblp.maxRecordBytes"
  val MinMaxRecordBytes: Int = 64
  private val MaxMaxRecordBytes: Long = 1L << 30

  /** The cap for a configured value; a value out of range fails the task loudly. */
  def maxRecordBytesOf(configured: Long): Int = {
    require(
      configured >= MinMaxRecordBytes && configured <= MaxMaxRecordBytes,
      s"$MaxRecordBytesKey must be between $MinMaxRecordBytes and $MaxMaxRecordBytes bytes"
    )
    configured.toInt
  }

  /** `(cap, buffered prefix)` of an over-cap marker value, or None for any other value. */
  def oversize(value: String): Option[(Long, String)] =
    if (!value.startsWith(OversizeMarker)) None
    else {
      val rest = value.substring(OversizeMarker.length)
      val colon = rest.indexOf(':')
      Some((rest.substring(0, colon).toLong, rest.substring(colon + 1)))
    }

  private def ascii(s: String): Array[Byte] = s.getBytes(Charset.forName("US-ASCII"))
  private val CommentStart = ascii("<!--")
  private val CommentEnd = ascii("-->")
  private val CdataStart = ascii("<![CDATA[")
  private val CdataEnd = ascii("]]>")
  private val PiStart = ascii("<?")
  private val PiEnd = ascii("?>")

  private def isNameByte(c: Int): Boolean =
    (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '-' || c == '_'

  /**
   * Growable byte buffer. Its array never grows beyond `limit` bytes (the caller writes at most
   * `limit` bytes) or its initial 256 bytes.
   */
  private final class ByteBuf(limit: Int) {
    private var bytes = new Array[Byte](256)
    private var n = 0
    def size: Int = n
    def write(b: Int): Unit = {
      if (n == bytes.length)
        bytes = java.util.Arrays.copyOf(bytes, math.max(n + 1, math.min(n.toLong * 2, limit).toInt))
      bytes(n) = b.toByte
      n += 1
    }
    def toByteArray: Array[Byte] = java.util.Arrays.copyOf(bytes, n)
  }

  /**
   * The last [[Tail.Size]] bytes seen, for suffix tests that must keep working after the record
   * buffer has stopped at the cap. Every suffix tested (close tags of record names, CDATA, comment
   * and processing-instruction delimiters) is shorter than that.
   */
  private final class Tail {
    private val bytes = new Array[Byte](Tail.Size)
    private var n = 0L
    def write(b: Int): Unit = { bytes((n % Tail.Size).toInt) = b.toByte; n += 1 }
    def endsWith(suffix: Array[Byte]): Boolean =
      suffix.length <= Tail.Size && n >= suffix.length &&
        suffix.indices.forall { i =>
          bytes(((n - suffix.length + i) % Tail.Size).toInt) == suffix(i)
        }
  }
  private object Tail { val Size = 64 }

  private val Declared = "encoding\\s*=\\s*[\"']([A-Za-z0-9._-]+)[\"']".r

  /**
   * The charset to decode records with, or the reason the file cannot be scanned byte-wise. Looks
   * at byte-order marks and the NUL pattern of UTF-16 and UTF-32, then at the encoding named in the
   * XML declaration (first 256 bytes). UTF-8 when nothing is declared.
   */
  def detectEncoding(stream: InputStream): Either[String, Charset] =
    try {
      val head = new Array[Byte](256)
      var n = 0
      var r = stream.read(head, 0, head.length)
      while (r > 0 && n < head.length) {
        n += r; r = if (n < head.length) stream.read(head, n, head.length - n) else -1
      }
      def at(i: Int): Int = if (i < n) head(i) & 0xff else -1
      if (at(0) == 0xff && at(1) == 0xfe && at(2) == 0 && at(3) == 0)
        Left("UTF-32LE byte-order mark; only ASCII-compatible encodings can be scanned")
      else if (at(0) == 0 && at(1) == 0 && at(2) == 0xfe && at(3) == 0xff)
        Left("UTF-32BE byte-order mark; only ASCII-compatible encodings can be scanned")
      else if (at(0) == 0xfe && at(1) == 0xff)
        Left("UTF-16BE byte-order mark; only ASCII-compatible encodings can be scanned")
      else if (at(0) == 0xff && at(1) == 0xfe)
        Left("UTF-16LE byte-order mark; only ASCII-compatible encodings can be scanned")
      else if (n >= 2 && ((at(0) == 0) != (at(1) == 0)))
        Left("UTF-16 without byte-order mark; only ASCII-compatible encodings can be scanned")
      else if (n >= 4 && at(0) == 0 && at(1) == 0)
        Left("UTF-32 without byte-order mark; only ASCII-compatible encodings can be scanned")
      else {
        val offset = if (at(0) == 0xef && at(1) == 0xbb && at(2) == 0xbf) 3 else 0
        val text = new String(head, offset, n - offset, Charset.forName("ISO-8859-1"))
        val declaration =
          if (text.startsWith("<?xml")) text.substring(0, math.max(text.indexOf("?>"), 0)) else ""
        Declared.findFirstMatchIn(declaration).map(_.group(1)) match {
          case None => Right(Charset.forName("UTF-8"))
          case Some(name) =>
            val found =
              try Right(Charset.forName(name.toUpperCase(Locale.ROOT)))
              catch { case _: IllegalArgumentException => Left(s"unknown encoding '$name'") }
            found.flatMap { cs =>
              if (java.util.Arrays.equals("<?xml".getBytes(cs), ascii("<?xml"))) Right(cs)
              else Left(s"declared encoding '$name' is not ASCII-compatible")
            }
        }
      }
    } catch { case e: IOException => Left(s"cannot read the file head: ${e.getMessage}") }
    finally stream.close()
}
