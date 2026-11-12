package scholarchain.hadoop.common

import java.text.Normalizer
import java.util.Locale

import org.apache.hadoop.conf.Configuration
import scholarchain.core.json.{Json, Utf8Order}
import scholarchain.core.model.*

/** Where a logic class sends its output. `output == ""` is the job's main (shuffle) output. */
trait Emitter {

  /** Writes `value` (preceded by `key` and a tab when `key` is non-null) to `output`. */
  def emit(output: String, key: String, value: String): Unit

  /** Adds `n` to the counter `name` of group [[Ctr.Group]]. */
  def count(name: String, n: Long): Unit
}

/** Counter names. Every job uses group [[Ctr.Group]]; the names below are the spec set. */
object Ctr {
  val Group = "ScholarChain"
  val Input = "INPUT_RECORDS"
  val Accepted = "ACCEPTED_RECORDS"
  val Rejected = "REJECTED_RECORDS"
  val Duplicate = "DUPLICATE_RECORDS"
  val Conflict = "CONFLICT_RECORDS"
  val OversizeBlock = "OVERSIZE_BLOCK_RECORDS"
  val OversizeTeam = "OVERSIZE_AUTHOR_TEAMS"
  val EmittedPair = "EMITTED_PAIRS"
  val MissingKey = "MISSING_KEY_RECORDS"
  val SchemaFailure = "SCHEMA_FAILURE_RECORDS"

  /** Detail counters (not part of the spec set). */
  val ExpectedPairs = "EXPECTED_PAIRS"
  val IdentifierAssertionsRejected = "IDENTIFIER_ASSERTIONS_REJECTED"
  val SkippedOtherSource = "SKIPPED_OTHER_SOURCE_RECORDS"
  val SkippedOtherSnapshot = "SKIPPED_OTHER_SNAPSHOT_RECORDS"
  val TeamsWithoutPairs = "TEAMS_WITHOUT_PAIRS"
  val Superseded = "SUPERSEDED_RECORDS"
  val SkippedUnknownElement = "SKIPPED_UNKNOWN_ELEMENT"
  val DoiAlternatesDropped = "DOI_ALTERNATES_DROPPED"
  val UnsupportedEncoding = "UNSUPPORTED_ENCODING_FILES"

  /**
   * J01: DBLP XML records longer than the reader's byte cap (`scholarchain.dblp.maxRecordBytes`,
   * default 4 MiB). Each is also one MALFORMED_RECORD reject.
   */
  val OversizeInputRecord = "OVERSIZE_INPUT_RECORDS"

  /**
   * J04: key groups of AUTHOR_MENTION owners in which one dataset gives one person identifier to
   * two or more mentions. This is normal (one person's works repeat the ORCID or author id), so it
   * is counted here and not reported as a SAME_SOURCE_DUPLICATE_KEY conflict.
   */
  val SameSourceMentionKeyGroups = "SAME_SOURCE_MENTION_KEY_GROUPS"

  /** J03: works that carry no exact identifier (kept, not rejected). Not a reject counter. */
  val WorksWithoutExactId = "WORKS_WITHOUT_EXACT_ID"

  /** J01: a DBLP year that is unparsable or outside the core range; the work is kept without it. */
  val YearUnparsable = "YEAR_UNPARSABLE"

  /** Optional stage inputs that were absent (empty by nature). Required absent inputs fail. */
  val AbsentInputs = "ABSENT_INPUTS"

  /** Reduce groups with more values than `scholarchain.largeGroup.threshold` (J07, J08). */
  val LargeGroupRecords = "LARGE_GROUP_RECORDS"

  /**
   * Largest reduce group (number of values) of the job. A Hadoop counter is summed across tasks, so
   * each reduce task publishes its own maximum as `MAX_GROUP_VALUES_R<task, 5 digits>` and the job
   * value `MAX_GROUP_VALUES` is the maximum of those, computed by [[withMaxGroupValues]] (applied
   * by `StageReport.counters`).
   */
  val MaxGroupValues = "MAX_GROUP_VALUES"
  def maxGroupValuesOfTask(task: Int): String = f"${MaxGroupValues}_R$task%05d"

  /** `counters` plus `MAX_GROUP_VALUES` = max of the per-task counters, when any exist. */
  def withMaxGroupValues(counters: Map[String, Long]): Map[String, Long] = {
    val perTask = counters.collect { case (n, v) if n.startsWith(MaxGroupValues + "_R") => v }
    if (perTask.isEmpty) counters else counters.updated(MaxGroupValues, perTask.max)
  }
  def rejectReason(r: RejectReason): String = "REJECT_" + r.wire

  val SpecSet: Vector[String] = Vector(
    Input,
    Accepted,
    Rejected,
    Duplicate,
    Conflict,
    OversizeBlock,
    OversizeTeam,
    EmittedPair,
    MissingKey,
    SchemaFailure
  )
}

/** Configuration keys and the immutable per-run configuration read from a Hadoop Configuration. */
final case class RunConfig(
    datasetId: String,
    datasetVersion: String,
    runId: String,
    codeVersion: Option[String],
    transformationVersion: String,
    identityPolicyVersion: String,
    largeTeamThreshold: Int,
    maxTeamSize: Int,
    partitions: Int,
    teamSources: Vector[String],
    inputRoot: Option[String],
    exportDatasetId: String,
    exportDatasetVersion: String
)

object RunConfig {
  object Keys {
    val DatasetId = "scholarchain.datasetId"
    val DatasetVersion = "scholarchain.datasetVersion"
    val RunId = "scholarchain.pipelineRunId"
    val CodeVersion = "scholarchain.codeVersion"
    val TransformationVersion = "scholarchain.transformationVersion"
    val IdentityPolicyVersion = "scholarchain.identityPolicyVersion"
    val LargeTeamThreshold = "scholarchain.team.largeThreshold"
    val MaxTeamSize = "scholarchain.team.maxSize"
    val Partitions = "scholarchain.partitions"
    val TeamSources = "scholarchain.team.sources"
    val InputRoot = "scholarchain.inputRoot"
    val ExportDatasetId = "scholarchain.export.datasetId"
    val ExportDatasetVersion = "scholarchain.export.datasetVersion"
    val Logic = "scholarchain.logic"
    val ReduceLogic = "scholarchain.reduceLogic"
    val Source = "scholarchain.source"
    val WholeFileMaxBytes = "scholarchain.wholeFile.maxBytes"
  }

  val DefaultRunId = "run-00000000-0000-4000-8000-000000000001"
  val DefaultIdentityPolicy = "exact-v1"

  def read(c: Configuration): RunConfig = {
    import Keys.*
    val ds = c.get(DatasetId, "dblp")
    val ver = c.get(DatasetVersion, "2026-11-01")
    RunConfig(
      ds,
      ver,
      c.get(RunId, DefaultRunId),
      Option(c.get(CodeVersion)).filter(_.trim.nonEmpty),
      c.get(TransformationVersion, "1.0.0"),
      c.get(IdentityPolicyVersion, DefaultIdentityPolicy),
      c.getInt(LargeTeamThreshold, 30),
      c.getInt(MaxTeamSize, 500),
      c.getInt(Partitions, 4),
      c.get(TeamSources, "DBLP").split(",").map(_.trim).filter(_.nonEmpty).toVector,
      Option(c.get(InputRoot)).filter(_.trim.nonEmpty),
      c.get(ExportDatasetId, ds),
      c.get(ExportDatasetVersion, ver)
    )
  }

  def write(cfg: RunConfig, c: Configuration): Unit = {
    import Keys.*
    c.set(DatasetId, cfg.datasetId)
    c.set(DatasetVersion, cfg.datasetVersion)
    c.set(RunId, cfg.runId)
    cfg.codeVersion.foreach(c.set(CodeVersion, _))
    c.set(TransformationVersion, cfg.transformationVersion)
    c.set(IdentityPolicyVersion, cfg.identityPolicyVersion)
    c.setInt(LargeTeamThreshold, cfg.largeTeamThreshold)
    c.setInt(MaxTeamSize, cfg.maxTeamSize)
    c.setInt(Partitions, cfg.partitions)
    c.set(TeamSources, cfg.teamSources.mkString(","))
    cfg.inputRoot.foreach(c.set(InputRoot, _))
    c.set(ExportDatasetId, cfg.exportDatasetId)
    c.set(ExportDatasetVersion, cfg.exportDatasetVersion)
  }
}

/**
 * Dataset id to source type, for the datasets this stage reads. Known ids only: an unknown id is
 * refused, never mapped to a default source.
 */
object SourceTypes {
  val Known: Vector[(String, SourceType)] = Vector(
    "dblp" -> SourceType.Dblp,
    "openalex" -> SourceType.OpenAlex,
    "orcid" -> SourceType.Orcid,
    "crossref" -> SourceType.Crossref,
    "semantic-scholar" -> SourceType.SemanticScholar,
    "arxiv" -> SourceType.Arxiv
  )

  /** The known dataset ids of `source`, comma separated. */
  def idsOf(source: SourceType): String =
    Known.collect { case (id, t) if t == source => id }.mkString(", ")

  /** The source type of a known dataset id; Left names the allowed ids (not the given value). */
  def lookup(datasetId: String): Either[String, SourceType] =
    Known
      .collectFirst { case (id, t) if id == datasetId => t }
      .toRight(s"unknown dataset id; allowed dataset ids: ${Known.map(_._1).mkString(", ")}")

  /** Total over the known ids only. An unknown id fails (IllegalArgumentException). */
  def ofDataset(datasetId: String): SourceType =
    lookup(datasetId).fold(m => throw new IllegalArgumentException(m), identity)

  /**
   * Job argument check: refuses (IllegalArgumentException) a dataset id that is unknown or is not a
   * dataset of `expected`. The message names the argument, the job context, and the allowed ids.
   */
  def requireDataset(
      argument: String,
      datasetId: String,
      expected: SourceType,
      context: String
  ): Unit =
    lookup(datasetId) match {
      case Right(t) if t == expected => ()
      case _ =>
        throw new IllegalArgumentException(
          s"argument $argument=: dataset id not allowed for $context; " +
            s"allowed dataset ids: ${idsOf(expected)}"
        )
    }

  /** Job argument check: refuses (IllegalArgumentException) an unknown dataset id. */
  def requireKnown(argument: String, datasetId: String, context: String): Unit =
    lookup(datasetId) match {
      case Right(_) => ()
      case Left(_) =>
        throw new IllegalArgumentException(
          s"argument $argument=: unknown dataset id for $context; " +
            s"allowed dataset ids: ${Known.map(_._1).mkString(", ")}"
        )
    }
}

/** Name normalization shared by every normalizer: NFKC, lower case, collapsed white space. */
object Names {
  def normalize(s: String): String =
    Normalizer
      .normalize(s, Normalizer.Form.NFKC)
      .toLowerCase(Locale.ROOT)
      .replaceAll("[\\p{Z}\\s]+", " ")
      .trim

  /** Title key: [[normalize]] without a final period (DBLP titles end with one). */
  def normalizeTitle(s: String): String = normalize(s).stripSuffix(".").trim

  /** NFC form with trimmed, collapsed white space; keeps case. For display names. */
  def clean(s: String): String =
    Normalizer.normalize(s, Normalizer.Form.NFC).replaceAll("[\\p{Z}\\s]+", " ").trim
}

/** Builders for provenance and rejects. A failure here is a configuration bug and fails loudly. */
object Build {
  def sources(refs: Seq[SourceRef]): Vector[SourceRef] =
    refs.distinct.sorted(using SourceRef.ordering).toVector

  def provenance(cfg: RunConfig, tx: String, refs: Seq[SourceRef]): Provenance =
    Provenance.create(
      sources(refs),
      cfg.runId,
      tx,
      cfg.transformationVersion,
      cfg.codeVersion
    ) match {
      case Right(p) => p
      case Left(e) => throw new IllegalStateException(s"cannot build provenance: ${e.message}")
    }

  def sourceRef(cfg: RunConfig, recordId: String): SourceRef =
    SourceRef(SourceTypes.ofDataset(cfg.datasetId), cfg.datasetId, cfg.datasetVersion, recordId)

  /** Input path relative to `scholarchain.inputRoot` when it lies under it, else the file name. */
  def relativeInput(cfg: RunConfig, path: String): String = {
    val normalized = path.stripPrefix("file:")
    cfg.inputRoot
      .map(_.stripPrefix("file:").stripSuffix("/"))
      .filter(r => normalized.startsWith(r + "/"))
      .map(r => normalized.substring(r.length + 1))
      .getOrElse(normalized.substring(normalized.lastIndexOf('/') + 1))
  }

  /**
   * Disambiguator of an input file for record tags. Empty when the file lies under
   * `scholarchain.inputRoot` (its relative path is already unique); otherwise the first 16 hex
   * digits of the SHA-256 of the fully qualified path, so same-named files of different directories
   * never share a tag. Independent of the run id and of the split layout.
   */
  def inputId(cfg: RunConfig, path: String): String = {
    val normalized = path.stripPrefix("file:")
    val underRoot = cfg.inputRoot
      .map(_.stripPrefix("file:").stripSuffix("/"))
      .exists(r => normalized.startsWith(r + "/"))
    if (underRoot) ""
    else
      java.security.MessageDigest
        .getInstance("SHA-256")
        .digest(normalized.getBytes(java.nio.charset.StandardCharsets.UTF_8))
        .take(8)
        .map(b => f"${b & 0xff}%02x")
        .mkString
  }

  def json[A: upickle.default.ReadWriter](a: A, what: String): String =
    Json.encode(a) match {
      case Right(s) => s
      case Left(e) => throw new IllegalStateException(s"invalid $what: ${e.message}")
    }

  def sortUtf8(values: Iterable[String]): Vector[String] =
    values.toVector.sorted(using Utf8Order.ordering)
}

/** Writes a versioned RejectedRecord and counts it. */
final class RejectSink(cfg: RunConfig, tx: String, em: Emitter) {

  def reject(
      ref: SourceRef,
      reason: RejectReason,
      detail: String,
      inputFile: String,
      offset: Option[Long],
      recordKey: Option[String],
      raw: String
  ): Unit = {
    line(ref, reason, detail, inputFile, offset, recordKey, raw)
    em.count(Ctr.Rejected, 1)
    em.count(Ctr.rejectReason(reason), 1)
    reason match {
      case RejectReason.MissingKey => em.count(Ctr.MissingKey, 1)
      case RejectReason.SchemaFailure => em.count(Ctr.SchemaFailure, 1)
      case _ => ()
    }
  }

  /** Writes a reject line without counting the record as rejected (field-level drops). */
  def line(
      ref: SourceRef,
      reason: RejectReason,
      detail: String,
      inputFile: String,
      offset: Option[Long],
      recordKey: Option[String],
      raw: String
  ): Unit = {
    val prov = Build.provenance(cfg, tx, Seq(ref))
    val key = recordKey.filter(_.trim.nonEmpty)
    val off = if (key.isEmpty) Some(offset.getOrElse(0L)) else offset
    RejectedRecord.fromRaw(
      reason,
      if (detail.trim.isEmpty) reason.description else detail,
      SnapshotRef(ref.source, ref.datasetId, ref.datasetVersion),
      inputFile,
      off,
      key,
      raw,
      keepExcerpt = true,
      prov
    ) match {
      case Right(r) => em.emit("rejects", null, Build.json(r, "RejectedRecord"))
      case Left(e) =>
        throw new IllegalStateException(s"cannot build RejectedRecord: ${e.message}")
    }
  }
}

/** A normalized work with the input location it was read from (private intermediate format). */
final case class WorkLine(
    inputFile: String,
    offset: Long,
    work: WorkRecord,
    inputId: String = ""
) {

  /**
   * Identity of the input record this work came from:
   * `<relative file>#<offset, 20 digits>#<inputId>`, so that tags sort by file and then numerically
   * by offset. Used to pick one version of a work that appears more than once; the lowest tag
   * (UTF-8 order) wins.
   */
  def tag: String = inputFile + "#" + f"$offset%020d" + "#" + inputId
}

object WorkLine {

  /** SHA-256 (hex) of the canonical JSON of the work; equal for identical copies of a record. */
  def digest(w: WorkRecord): String =
    java.security.MessageDigest
      .getInstance("SHA-256")
      .digest(Build.json(w, "WorkRecord").getBytes(java.nio.charset.StandardCharsets.UTF_8))
      .map(b => f"${b & 0xff}%02x")
      .mkString

  /** Input file and offset named in a [[WorkLine.tag]]. */
  def locationOfTag(tag: String): (String, Long) = {
    val last = tag.lastIndexOf('#')
    val prev = tag.lastIndexOf('#', last - 1)
    (tag.substring(0, prev), tag.substring(prev + 1, last).toLong)
  }

  def encode(w: WorkLine): Either[String, String] =
    Json.encode(w.work).left.map(_.message).map { wj =>
      "{\"inputFile\":" + ujson.write(ujson.Str(w.inputFile)) + ",\"offset\":" + w.offset +
        (if (w.inputId.isEmpty) "" else ",\"inputId\":" + ujson.write(ujson.Str(w.inputId))) +
        ",\"work\":" + wj + "}"
    }

  def decode(value: String): Either[String, WorkLine] =
    try {
      val o = ujson.read(value).obj
      Json
        .decode[WorkRecord](ujson.write(o("work")))
        .left
        .map(_.message)
        .map(w =>
          WorkLine(
            o("inputFile").str,
            o("offset").num.toLong,
            w,
            o.get("inputId").map(_.str).getOrElse("")
          )
        )
    } catch { case e: Exception => Left(s"unreadable work line: ${e.getMessage}") }
}

/** Shuffle-key helpers. The partition key is the part of a shuffle key before [[Sep]]. */
object Keys {
  val Sep = '\u0001'
  def partitionKeyOf(key: String): String = {
    val i = key.indexOf(Sep)
    if (i < 0) key else key.substring(0, i)
  }
}

/** Idempotent output layout: the run id and the dataset snapshot are path segments. */
object OutputPaths {
  private val Segment = "[A-Za-z0-9][A-Za-z0-9._-]*".r

  def stageDir(
      root: String,
      stage: String,
      datasetId: String,
      datasetVersion: String,
      runId: String
  ): String = {
    require(root.trim.nonEmpty, "root is blank")
    require(Segment.matches(stage), s"unsafe stage: $stage")
    require(Segment.matches(datasetId), s"unsafe dataset id: $datasetId")
    require(Segment.matches(datasetVersion) && !datasetVersion.contains(".."), "unsafe version")
    require(scholarchain.core.ids.IdKind.Run.isValid(runId), s"malformed run id: $runId")
    s"${root.stripSuffix("/")}/hadoop/v1/$stage/dataset=$datasetId/snapshot=$datasetVersion/run=$runId"
  }
}
