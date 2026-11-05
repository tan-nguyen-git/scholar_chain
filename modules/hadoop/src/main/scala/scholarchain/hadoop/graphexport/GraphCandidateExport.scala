package scholarchain.hadoop.graphexport

import java.io.{BufferedReader, InputStreamReader, OutputStream}
import java.nio.charset.StandardCharsets.UTF_8
import java.util.zip.{GZIPInputStream, GZIPOutputStream}

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.{FileSystem, Path}
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.hadoop.common.*
import scholarchain.hadoop.extract.{KvMapLogic, ReduceLogic, TaskEnv}
import scholarchain.hadoop.team.TeamLine

object GraphExport {
  val Tx = "hadoop.graph-candidate-export"

  /** Families whose lines carry the tag of the input record they came from. */
  val Tagged: Set[ExportFamily] = Set(ExportFamily.Work, ExportFamily.AuthorMention)

  /**
   * Shuffle key: `<family dir>\u0001<part index, 5 digits>\u0001<partition key>\u0001<line>`. For
   * the [[Tagged]] families the last component is `<tag>\u0001<line>`, so that the lines of one
   * work sort by input record and the reducer meets the winning version of a work first.
   */
  def shuffleKey(
      family: ExportFamily,
      index: Int,
      partitionKey: String,
      line: String,
      tag: String = ""
  ): String =
    family.dir + Keys.Sep + f"$index%05d" + Keys.Sep + partitionKey + Keys.Sep +
      (if (Tagged.contains(family)) tag + Keys.Sep + line else line)

  /** Part index named in a shuffle key. */
  def indexOf(shuffleKey: String): Int = {
    val a = shuffleKey.indexOf(Keys.Sep)
    shuffleKey.substring(a + 1, a + 6).toInt
  }

  def familyOfDir(dir: String): ExportFamily =
    ExportFamily.values
      .find(_.dir == dir)
      .getOrElse(throw new IllegalStateException(s"unknown export family dir '$dir'"))

  /** Directory of a family below the export output root, relative to it. */
  def relativeDir(cfg: RunConfig, family: ExportFamily): String =
    SparkExport
      .partitionDir("r", family, cfg.exportDatasetId, cfg.exportDatasetVersion, cfg.runId)
      .fold(m => throw new IllegalArgumentException(m), identity)
      .stripPrefix("r/")
}

/**
 * J09 GraphCandidateExport, mapper. Input directories are told apart by name: `works`, `teams`,
 * `pairs`, `topics`, `institutions` (outputs of J01/J02, J07, J08, J02). Records whose primary
 * provenance snapshot differs from the configured export snapshot are counted and skipped. Strips
 * the intermediate envelopes: each export line is a bare core record (`SparkExport.encodeLine`).
 */
final class ExportMapper extends KvMapLogic {
  import GraphExport.*

  override def map(
      cfg: RunConfig,
      em: Emitter,
      inputFile: String,
      key: String,
      value: String
  ): Unit = {
    em.count(Ctr.Input, 1)
    val dir = inputFile.split('/').dropRight(1).lastOption.getOrElse("")
    def inSnapshot(p: Provenance): Boolean =
      p.sources.headOption.exists(s =>
        s.datasetId == cfg.exportDatasetId && s.datasetVersion == cfg.exportDatasetVersion
      )
    def put[A: upickle.default.ReadWriter](
        family: ExportFamily,
        record: A,
        pkey: String,
        tag: String = ""
    ): Unit =
      SparkExport.encodeLine(record) match {
        case Right(line) =>
          val idx = SparkExport.partitionIndex(pkey, cfg.partitions)
          em.emit("", shuffleKey(family, idx, pkey, line, tag), "")
        case Left(msg) => throw new IllegalStateException(s"cannot export ${family.wire}: $msg")
      }
    def fail(msg: String) = throw new IllegalStateException(s"$dir/$key: $msg")

    dir match {
      case "works" =>
        val wl = WorkLine.decode(value).fold(fail, identity)
        val w = wl.work
        if (!inSnapshot(w.provenance)) em.count(Ctr.SkippedOtherSnapshot, 1)
        else {
          put(ExportFamily.Work, w.copy(authors = w.authors), SparkExport.keyOf(w), wl.tag)
          w.authors.foreach(m => put(ExportFamily.AuthorMention, m, SparkExport.keyOf(m), wl.tag))
        }
      case "teams" =>
        val t = TeamLine.decode(value).fold(fail, _.team)
        if (!inSnapshot(t.provenance)) em.count(Ctr.SkippedOtherSnapshot, 1)
        else put(ExportFamily.Team, t, SparkExport.keyOf(t))
      case "pairs" =>
        val p = Json.decode[CoauthorPairCandidate](value).fold(e => fail(e.message), identity)
        if (!inSnapshot(p.provenance)) em.count(Ctr.SkippedOtherSnapshot, 1)
        else put(ExportFamily.PairCandidate, p, SparkExport.keyOf(p))
      case "topics" =>
        val t = Json.decode[Topic](value).fold(e => fail(e.message), identity)
        if (!inSnapshot(t.provenance)) em.count(Ctr.SkippedOtherSnapshot, 1)
        else put(ExportFamily.Topic, t, SparkExport.keyOf(t))
      case "institutions" =>
        val i = Json.decode[Institution](value).fold(e => fail(e.message), identity)
        if (!inSnapshot(i.provenance)) em.count(Ctr.SkippedOtherSnapshot, 1)
        else put(ExportFamily.Institution, i, SparkExport.keyOf(i))
      case other => fail(s"input directory '$other' is not an export source")
    }
  }
}

/**
 * J09 reducer. Reducer r writes part r of every family (empty parts included) straight into the
 * task work directory, so the output committer publishes the files atomically. Keys arrive sorted
 * by (family, part, partition key, line), which is the line order the export contract requires.
 * Identical lines collapse (DUPLICATE_RECORDS). Topic and Institution records with one id merge
 * into one record whose provenance lists every source.
 *
 * One workId is exported once. When several input records give the same workId, the record with the
 * lowest tag (the same winner J07 picks) is kept. A later Work line identical to the winner is a
 * DUPLICATE_RECORDS; a different one is a CONFLICT_RECORDS and an INVALID_VALUE RejectedRecord
 * (REJECTED_RECORDS). Author mentions of a non-winning version are not exported; each is counted as
 * SUPERSEDED_RECORDS, and the conflict itself is on record at the Work line.
 */
final class ExportReducer extends ReduceLogic {
  import GraphExport.*

  private var streams: Map[ExportFamily, OutputStream] = Map.empty
  private var pending: Option[(ExportFamily, String, String)] = None
  private var written: Map[ExportFamily, Long] = Map.empty

  /** Per tagged family: the work key last seen, its winning tag and (Work) its winning line. */
  private var winner: Map[ExportFamily, (String, String, String)] = Map.empty

  override def open(cfg: RunConfig, env: TaskEnv): Unit = {
    val fs = new Path(env.workDir).getFileSystem(env.hadoopConf)
    streams = ExportFamily.values.map { f =>
      val file = new Path(
        new Path(env.workDir, relativeDir(cfg, f)),
        SparkExport.partFileName(env.taskIndex, ExportCompression.Gzip)
      )
      f -> (new GZIPOutputStream(fs.create(file, true)): OutputStream)
    }.toMap
  }

  override def reduce(cfg: RunConfig, em: Emitter, key: String, values: Vector[String]): Unit = {
    val parts = key.split(Keys.Sep.toString, 4)
    val family = familyOfDir(parts(0))
    val pkey = parts(2)
    val (tag, line) =
      if (Tagged.contains(family)) {
        val i = parts(3).indexOf(Keys.Sep)
        (parts(3).substring(0, i), parts(3).substring(i + 1))
      } else ("", parts(3))
    em.count(Ctr.Duplicate, (values.size - 1).toLong)
    if (family == ExportFamily.Work) reduceWork(cfg, em, pkey, tag, line)
    else if (family == ExportFamily.AuthorMention) reduceMention(em, pkey, tag, line)
    else if (family == ExportFamily.Topic || family == ExportFamily.Institution) {
      pending match {
        case Some((f, k, prev)) if f == family && k == pkey =>
          em.count(Ctr.Duplicate, 1)
          pending = Some((f, k, merge(family, prev, line)))
        case _ =>
          flush(em)
          pending = Some((family, pkey, line))
      }
    } else {
      flush(em)
      write(em, family, line)
    }
  }

  private def reduceWork(
      cfg: RunConfig,
      em: Emitter,
      pkey: String,
      tag: String,
      line: String
  ): Unit =
    winner.get(ExportFamily.Work) match {
      case Some((k, _, first)) if k == pkey =>
        if (first == line) em.count(Ctr.Duplicate, 1)
        else {
          em.count(Ctr.Conflict, 1)
          val w = Json.decode[WorkRecord](line).fold(e => sys.error(e.message), identity)
          val (file, offset) = WorkLine.locationOfTag(tag)
          new RejectSink(cfg, Tx, em).reject(
            w.provenance.sources.head,
            RejectReason.InvalidValue,
            s"CONFLICT: ${w.workId} was already exported from another input record with different content; kept the version with the lowest tag"
              .take(300),
            file,
            Some(offset),
            Some(w.sourceRecordId),
            line
          )
        }
      case _ =>
        flush(em)
        winner = winner.updated(ExportFamily.Work, (pkey, tag, line))
        write(em, ExportFamily.Work, line)
    }

  private def reduceMention(em: Emitter, pkey: String, tag: String, line: String): Unit = {
    val current = winner.get(ExportFamily.AuthorMention) match {
      case Some((k, t, _)) if k == pkey => t
      case _ =>
        winner = winner.updated(ExportFamily.AuthorMention, (pkey, tag, ""))
        tag
    }
    if (current == tag) write(em, ExportFamily.AuthorMention, line)
    else em.count(Ctr.Superseded, 1)
  }

  override def close(cfg: RunConfig, em: Emitter): Unit = {
    flush(em)
    streams.values.foreach(_.close())
    streams = Map.empty
  }

  private def flush(em: Emitter): Unit = {
    pending.foreach { case (f, _, l) => write(em, f, l) }
    pending = None
  }

  private def write(em: Emitter, family: ExportFamily, line: String): Unit = {
    streams(family).write((line + "\n").getBytes(UTF_8))
    written = written.updated(family, written.getOrElse(family, 0L) + 1)
    em.count(Ctr.Accepted, 1)
    em.count("EXPORT_" + family.wire, 1)
  }

  private def merge(family: ExportFamily, a: String, b: String): String = {
    def sources(p: Provenance, q: Provenance) = Build.sources(p.sources ++ q.sources)
    family match {
      case ExportFamily.Topic =>
        val x = Json.decode[Topic](a).fold(e => sys.error(e.message), identity)
        val y = Json.decode[Topic](b).fold(e => sys.error(e.message), identity)
        Build.json(
          x.copy(provenance = x.provenance.copy(sources = sources(x.provenance, y.provenance))),
          "Topic"
        )
      case _ =>
        val x = Json.decode[Institution](a).fold(e => sys.error(e.message), identity)
        val y = Json.decode[Institution](b).fold(e => sys.error(e.message), identity)
        Build.json(
          x.copy(provenance = x.provenance.copy(sources = sources(x.provenance, y.provenance))),
          "Institution"
        )
    }
  }
}

/** Writes `_manifest.json` for each family after all part files are complete. */
object ExportManifests {

  /** Counts (and validates) every line of every part, then writes the manifests. */
  def write(conf: Configuration, outputRoot: String, cfg: RunConfig): Vector[ExportManifest] = {
    val fs = new Path(outputRoot).getFileSystem(conf)
    val source = SourceTypes.ofDataset(cfg.exportDatasetId)
    ExportFamily.values.toVector.map { family =>
      val dir = SparkExport
        .partitionDir(outputRoot, family, cfg.exportDatasetId, cfg.exportDatasetVersion, cfg.runId)
        .fold(m => throw new IllegalArgumentException(m), identity)
      val counts = (0 until cfg.partitions).toVector.map { i =>
        val part = new Path(dir, SparkExport.partFileName(i, ExportCompression.Gzip))
        if (!fs.exists(part)) throw new IllegalStateException(s"missing part file $part")
        countLines(fs, part, family)
      }
      val prov = Build.provenance(
        cfg,
        GraphExport.Tx,
        Seq(
          SourceRef(source, cfg.exportDatasetId, cfg.exportDatasetVersion, "export:" + family.dir)
        )
      )
      val manifest = ExportManifest(
        ExportManifest.familyOf.current,
        family,
        SnapshotRef(source, cfg.exportDatasetId, cfg.exportDatasetVersion),
        ExportCompression.Gzip,
        counts,
        counts.sum,
        prov
      )
      val json = Build.json(manifest, "ExportManifest")
      val out = fs.create(new Path(dir, SparkExport.ManifestFileName), true)
      try out.write((json + "\n").getBytes(UTF_8))
      finally out.close()
      manifest
    }
  }

  private def countLines(fs: FileSystem, part: Path, family: ExportFamily): Long = {
    val reader =
      new BufferedReader(new InputStreamReader(new GZIPInputStream(fs.open(part)), UTF_8))
    try {
      var n = 0L
      var line = reader.readLine()
      while (line != null) {
        val ok = family match {
          case ExportFamily.Work => SparkExport.decodeLine[WorkRecord](line).isRight
          case ExportFamily.AuthorMention => SparkExport.decodeLine[AuthorMention](line).isRight
          case ExportFamily.Team => SparkExport.decodeLine[PublicationTeam](line).isRight
          case ExportFamily.PairCandidate =>
            SparkExport.decodeLine[CoauthorPairCandidate](line).isRight
          case ExportFamily.Topic => SparkExport.decodeLine[Topic](line).isRight
          case ExportFamily.Institution => SparkExport.decodeLine[Institution](line).isRight
        }
        if (!ok) throw new IllegalStateException(s"invalid ${family.wire} line in $part")
        n += 1
        line = reader.readLine()
      }
      n
    } finally reader.close()
  }
}
