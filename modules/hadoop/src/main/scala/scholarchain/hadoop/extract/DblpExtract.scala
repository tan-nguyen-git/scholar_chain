package scholarchain.hadoop.extract

import scholarchain.core.ids.StableIds
import scholarchain.core.model.*
import scholarchain.core.validation.Validation
import scholarchain.hadoop.common.*

/** Mapper logic: one input value per record or line, with its input file and byte offset. */
trait OffsetMapLogic {
  def map(cfg: RunConfig, em: Emitter, inputFile: String, offset: Long, value: String): Unit
}

/** Mapper logic over key/value text lines (`key<TAB>value`) written by an earlier job. */
trait KvMapLogic {

  /** Called once per task before the first record, with the job configuration. Default: nothing. */
  def open(cfg: RunConfig, conf: org.apache.hadoop.conf.Configuration): Unit = ()
  def map(cfg: RunConfig, em: Emitter, inputFile: String, key: String, value: String): Unit
}

/** What a reduce task tells its logic about where it runs. */
trait TaskEnv {

  /** Partition number of this reduce task. */
  def taskIndex: Int

  /** The task's work output directory; files written below it are committed with the task. */
  def workDir: String
  def hadoopConf: org.apache.hadoop.conf.Configuration
}

/** Reducer logic. `values` are the group's values in no defined order; sort before use. */
trait ReduceLogic {
  def open(cfg: RunConfig, env: TaskEnv): Unit = ()
  def reduce(cfg: RunConfig, em: Emitter, key: String, values: Vector[String]): Unit
  def close(cfg: RunConfig, em: Emitter): Unit = ()

  /** True when the runtime should publish group-size counters (hot-key visibility, J07 and J08). */
  def trackGroups: Boolean = false
}

/**
 * Reducer logic that consumes a group's values as a stream, so memory does not depend on the group
 * size. The runtime hands over the values lazily (Hadoop's own spill-backed iterator), in the
 * shuffle sort order of the full keys when the job sets a grouping comparator (secondary sort). A
 * stream logic must consume the iterator once and must not keep more values than its own bound.
 */
trait StreamReduceLogic extends ReduceLogic {
  def reduceStream(cfg: RunConfig, em: Emitter, key: String, values: Iterator[String]): Unit

  override def reduce(cfg: RunConfig, em: Emitter, key: String, values: Vector[String]): Unit =
    reduceStream(cfg, em, key, values.iterator)
}

/**
 * J01 DblpExtract (map-only). Input: complete DBLP record elements from [[DblpRecordInputFormat]].
 * Output `works`: key = workId, value = [[WorkLine]] JSON. Output `rejects`: RejectedRecord JSON.
 */
final class DblpExtractLogic extends OffsetMapLogic {
  private val parser = new DblpRecordParser

  override def map(
      cfg: RunConfig,
      em: Emitter,
      inputFile: String,
      offset: Long,
      value: String
  ): Unit = {
    em.count(Ctr.Input, 1)
    val file = Build.relativeInput(cfg, inputFile)
    val inputId = Build.inputId(cfg, inputFile)
    val sink = new RejectSink(cfg, DblpExtractLogic.Tx, em)
    val unsupported = value.startsWith(DblpRecordReader.UnsupportedMarker)
    val oversize = DblpRecordReader.oversize(value)
    val parsed =
      if (unsupported)
        Left(
          new IllegalArgumentException(
            "unsupported encoding: " + value.stripPrefix(DblpRecordReader.UnsupportedMarker)
          )
        )
      else if (oversize.isDefined)
        Left(
          new IllegalArgumentException(
            s"record exceeds the ${oversize.get._1}-byte cap of one DBLP record; " +
              "read on to its end without buffering; the excerpt is its first bytes"
          )
        )
      else
        try Right(parser.parseRecord(value))
        catch { case e: Exception => Left(e) }
    if (unsupported) em.count(Ctr.UnsupportedEncoding, 1)
    if (oversize.isDefined) em.count(Ctr.OversizeInputRecord, 1)
    parsed match {
      case Left(e) =>
        sink.reject(
          Build.sourceRef(cfg, s"offset:$offset"),
          RejectReason.MalformedRecord,
          s"${e.getClass.getSimpleName}: ${Option(e.getMessage).getOrElse("")}".take(300),
          file,
          Some(offset),
          None,
          if (unsupported) "" else oversize.fold(value)(_._2)
        )
      case Right(p) =>
        DblpExtractLogic.emit(cfg, em, sink, file, offset, value, p, inputId)
    }
  }
}

/** J01 over the deterministic JSONL cohort files (one DBLP record per line). */
final class DblpCohortExtractLogic extends OffsetMapLogic {
  override def map(
      cfg: RunConfig,
      em: Emitter,
      inputFile: String,
      offset: Long,
      value: String
  ): Unit = {
    em.count(Ctr.Input, 1)
    val file = Build.relativeInput(cfg, inputFile)
    val inputId = Build.inputId(cfg, inputFile)
    val sink = new RejectSink(cfg, DblpExtractLogic.Tx, em)
    val parsed =
      try Right(DblpExtractLogic.parseCohortRow(value))
      catch { case e: Exception => Left(e) }
    parsed match {
      case Left(e) =>
        sink.reject(
          Build.sourceRef(cfg, s"offset:$offset"),
          RejectReason.MalformedRecord,
          s"${e.getClass.getSimpleName}: ${Option(e.getMessage).getOrElse("")}".take(300),
          file,
          Some(offset),
          None,
          value
        )
      case Right(p) => DblpExtractLogic.emit(cfg, em, sink, file, offset, value, p, inputId)
    }
  }
}

object DblpExtractLogic {
  val Tx = "hadoop.dblp-extract"

  def parseCohortRow(line: String): DblpParse = {
    val row = ujson.read(line).obj
    def string(name: String): Option[String] =
      row.get(name).collect { case ujson.Str(v) => v.trim }.filter(_.nonEmpty)
    val key = string("dblp_key")
    // Absent or JSON null is "no year"; anything else that is not a valid year is reported.
    val yearText: Option[String] = row.get("year").flatMap {
      case ujson.Null => None
      case ujson.Str(v) => Some(v.trim)
      case ujson.Num(v) if v.isWhole && v.abs < 1e15 => Some(v.toLong.toString)
      case other => Some(ujson.write(other))
    }
    val (year, invalidYear) = DblpRecordParser.parseYear(yearText)
    val authors = row.get("authors") match {
      case Some(ujson.Arr(values)) =>
        values.toVector.map { v =>
          val a = v.obj
          val asserted =
            a.get("orcid").collect { case ujson.Str(o) => o.trim }.filter(_.nonEmpty)
          DblpAuthor(
            Names.clean(a.get("name").collect { case ujson.Str(n) => n }.getOrElse("")),
            asserted.filter(StableIds.isValidOrcid),
            asserted.filterNot(StableIds.isValidOrcid)
          )
        }
      case _ => Vector.empty
    }
    val tpe = string("record_type").getOrElse("unknown")
    if (key.isEmpty)
      DblpParse(Vector.empty, Vector(DblpReject(None, RejectReason.MissingKey, "no dblp_key")))
    else if (StableIds.dblpWorkId(key.get).isLeft)
      DblpParse(
        Vector.empty,
        Vector(
          DblpReject(key, RejectReason.MalformedIdentifier, s"malformed DBLP key '${key.get}'")
        )
      )
    else
      string("title") match {
        case None =>
          DblpParse(
            Vector.empty,
            Vector(DblpReject(key, RejectReason.MissingRequiredField, "no title"))
          )
        case Some(title) =>
          val doi = string("doi").flatMap(d => StableIds.normalizeDoi(d).toOption)
          DblpParse(
            Vector(
              DblpWork(
                key.get,
                tpe,
                Names.clean(title),
                year,
                None,
                doi,
                authors.filter(_.name.nonEmpty),
                invalidYear = invalidYear
              )
            ),
            Vector.empty
          )
      }
  }

  /** Emits works and rejects of one parsed input record. */
  def emit(
      cfg: RunConfig,
      em: Emitter,
      sink: RejectSink,
      file: String,
      offset: Long,
      raw: String,
      parsed: DblpParse,
      inputId: String = ""
  ): Unit = {
    parsed.rejects.foreach { r =>
      sink.reject(
        Build.sourceRef(cfg, r.recordKey.getOrElse(s"offset:$offset")),
        r.reason,
        r.detail,
        file,
        Some(offset),
        r.recordKey,
        raw
      )
    }
    parsed.works.foreach { w =>
      val ref = Build.sourceRef(cfg, w.key)
      build(cfg, em, sink, ref, file, offset, raw, w) match {
        case Left((reason, detail)) =>
          sink.reject(ref, reason, detail, file, Some(offset), Some(w.key), raw)
        case Right(work) =>
          WorkLine.encode(WorkLine(file, offset, work, inputId)) match {
            case Right(line) =>
              em.emit("works", work.workId, line)
              em.count(Ctr.Accepted, 1)
              if (w.doiAlternatesDropped > 0)
                em.count(Ctr.DoiAlternatesDropped, w.doiAlternatesDropped.toLong)
            case Left(msg) =>
              sink.reject(
                ref,
                RejectReason.SchemaFailure,
                msg,
                file,
                Some(offset),
                Some(w.key),
                raw
              )
          }
      }
    }
  }

  private def build(
      cfg: RunConfig,
      em: Emitter,
      sink: RejectSink,
      ref: SourceRef,
      file: String,
      offset: Long,
      raw: String,
      w: DblpWork
  ): Either[(RejectReason, String), WorkRecord] = {
    val prov = Build.provenance(cfg, Tx, Seq(ref))
    val workId = s"dblp:${w.key}"
    w.invalidYear.foreach { bad =>
      em.count(Ctr.YearUnparsable, 1)
      sink.line(
        ref,
        RejectReason.InvalidValue,
        s"field year: unparsable or out-of-range value '${bad.take(40)}' omitted from the work",
        file,
        Some(offset),
        Some(w.key),
        raw
      )
    }
    val mentions = w.authors.zipWithIndex.map { case (a, i) =>
      a.invalidOrcidAssertion.foreach { bad =>
        em.count(Ctr.IdentifierAssertionsRejected, 1)
        sink.line(
          ref,
          RejectReason.MalformedIdentifier,
          s"author position ${i + 1}: invalid ORCID assertion '$bad' omitted from the mention",
          file,
          Some(offset),
          Some(w.key),
          raw
        )
      }
      AuthorMention.create(
        workId,
        i + 1,
        a.name,
        Names.normalize(a.name),
        a.assertedOrcid,
        None,
        Vector.empty,
        prov
      )
    }
    mentions.collectFirst { case Left(e) => e } match {
      case Some(e) => Left((RejectReason.SchemaFailure, e.message))
      case None =>
        val work = WorkRecord(
          WorkRecord.family.current,
          workId,
          SourceType.Dblp,
          w.key,
          w.title,
          Names.normalizeTitle(w.title),
          w.year,
          DblpRecordParser.venueIdOf(w.key),
          w.doi,
          None,
          mentions.collect { case Right(m) => m },
          None,
          prov
        )
        Validation.validate(work).left.map(e => (RejectReason.SchemaFailure, e.message))
    }
  }
}
