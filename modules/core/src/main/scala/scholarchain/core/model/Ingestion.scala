package scholarchain.core.model

import scholarchain.core.ids.{ExactIdentifiers, IdKind, StableIds}
import scholarchain.core.json.{Codecs, Json, Utf8Order, WireEnum}
import scholarchain.core.json.Codecs.given
import scholarchain.core.validation.{ErrorCode, Validated, Validation, ValidationError, Validator}
import scholarchain.core.validation.Rules.*
import upickle.default.{ReadWriter, macroRW}
import upickle.implicits.allowUnknownKeys

// ---- Reject outputs (all ingestion jobs) --------------------------------------------------------

/** Closed set of reasons an ingestion job refuses a source record. */
enum RejectReason(val wire: String, val description: String) extends WireEnum {
  case MalformedRecord
      extends RejectReason(
        "MALFORMED_RECORD",
        "Record cannot be parsed (bad XML or JSON, encoding)"
      )
  case UnsupportedRecordType
      extends RejectReason("UNSUPPORTED_RECORD_TYPE", "Record type is outside the selected set")
  case MissingKey extends RejectReason("MISSING_KEY", "Record has no usable source key")
  case MissingRequiredField
      extends RejectReason("MISSING_REQUIRED_FIELD", "A required field such as title is absent")
  case MalformedIdentifier
      extends RejectReason("MALFORMED_IDENTIFIER", "A DOI, ORCID, arXiv or other ID is malformed")
  case InvalidValue extends RejectReason("INVALID_VALUE", "A field value is out of range")
  case SchemaFailure
      extends RejectReason("SCHEMA_FAILURE", "The built record failed core validation")
  case OversizeTeam extends RejectReason("OVERSIZE_TEAM", "Author team exceeds the configured cap")
}

object RejectReason {
  given ReadWriter[RejectReason] = Codecs.wireEnum("RejectReason", values)
}

/**
 * One source record that an ingestion job refused, written to the job's versioned reject output.
 *
 * @param detail
 *   human-readable explanation (for example the validation message)
 * @param snapshot
 *   the dataset snapshot the record was read from; must appear among `provenance.sources`
 * @param inputFile
 *   input path or file name relative to the snapshot root
 * @param offset
 *   byte offset of the record in `inputFile`, when known
 * @param recordKey
 *   the source key (for example a DBLP key), when one could be read. At least one of `offset` and
 *   `recordKey` is present. For provenance, use the key or `offset:<n>` as `recordId`.
 * @param rawExcerpt
 *   the first [[RejectedRecord.MaxExcerptChars]] characters of the raw record, when kept
 * @param rawHash
 *   `sha256:` + hex SHA-256 of the exact UTF-8 bytes of the whole raw record
 * @param provenance
 *   carries the pipeline run ID and the rejecting transformation
 */
@allowUnknownKeys(false)
final case class RejectedRecord(
    schemaVersion: Int,
    reason: RejectReason,
    detail: String,
    snapshot: SnapshotRef,
    inputFile: String,
    offset: Option[Long],
    recordKey: Option[String],
    rawExcerpt: Option[String],
    rawHash: String,
    provenance: Provenance
)

object RejectedRecord {
  val family: SchemaFamily = SchemaFamily.RejectedRecordV
  val MaxExcerptChars = 512

  given Validator[RejectedRecord] = Validator.instance { r =>
    schemaVersion(r.schemaVersion, family) ++
      present(r.reason, "reason") ++
      nonBlank(r.detail, "detail") ++
      nested(r.snapshot, "snapshot") ++
      nonBlank(r.inputFile, "inputFile") ++
      present(r.offset, "offset") ++
      Option(r.offset).flatten.toVector.flatMap(o =>
        check(o >= 0L, "offset", ErrorCode.NumericRange, s"must be >= 0, got $o")
      ) ++
      optNonBlank(r.recordKey, "recordKey") ++
      check(
        r.offset == null || r.recordKey == null || r.offset.isDefined || r.recordKey.isDefined,
        "recordKey",
        ErrorCode.Invariant,
        "at least one of offset and recordKey is required"
      ) ++
      present(r.rawExcerpt, "rawExcerpt") ++
      Option(r.rawExcerpt).flatten.toVector.flatMap(e =>
        check(
          e.length <= MaxExcerptChars,
          "rawExcerpt",
          ErrorCode.Invariant,
          s"at most $MaxExcerptChars characters, got ${e.length}"
        )
      ) ++
      Option(r.rawExcerpt).flatten.toVector.flatMap(e =>
        check(
          !hasLoneSurrogate(e),
          "rawExcerpt",
          ErrorCode.Invariant,
          "must not contain an unpaired UTF-16 surrogate"
        )
      ) ++
      id(r.rawHash, IdKind.ContentHash, "rawHash") ++
      nested(r.provenance, "provenance") ++
      (if (r.snapshot == null || r.provenance == null || r.provenance.sources == null) ok
       else
         check(
           r.provenance.sources.exists(s =>
             s.datasetId == r.snapshot.datasetId && s.datasetVersion == r.snapshot.datasetVersion
           ),
           "snapshot",
           ErrorCode.Invariant,
           "snapshot must appear among provenance.sources"
         ))
  }
  given ReadWriter[RejectedRecord] = Codecs.validated(macroRW[RejectedRecord])

  private[core] def hasLoneSurrogate(s: String): Boolean = {
    var i = 0
    var lone = false
    while (!lone && i < s.length) {
      val c = s.charAt(i)
      if (
        Character
          .isHighSurrogate(c) && i + 1 < s.length && Character.isLowSurrogate(s.charAt(i + 1))
      )
        i += 2
      else {
        lone = Character.isSurrogate(c)
        i += 1
      }
    }
    lone
  }

  /**
   * Truncates to at most `max` chars without splitting a surrogate pair (a dangling high surrogate
   * is dropped) and replaces any other unpaired surrogate with U+FFFD, so the excerpt is valid
   * Unicode.
   */
  def boundedExcerpt(raw: String, max: Int = MaxExcerptChars): String = {
    val cut = raw.take(max)
    val safe =
      if (cut.nonEmpty && Character.isHighSurrogate(cut.last) && raw.length > cut.length) cut.init
      else cut
    if (!hasLoneSurrogate(safe)) safe
    else {
      val sb = new StringBuilder(safe.length)
      var i = 0
      while (i < safe.length) {
        val c = safe.charAt(i)
        if (
          Character.isHighSurrogate(c) && i + 1 < safe.length && Character.isLowSurrogate(
            safe.charAt(i + 1)
          )
        ) {
          sb.append(c).append(safe.charAt(i + 1)); i += 2
        } else {
          sb.append(if (Character.isSurrogate(c)) '\uFFFD' else c); i += 1
        }
      }
      sb.toString
    }
  }

  /** Builds a reject from the raw record text: hashes the whole text, keeps a bounded excerpt. */
  def fromRaw(
      reason: RejectReason,
      detail: String,
      snapshot: SnapshotRef,
      inputFile: String,
      offset: Option[Long],
      recordKey: Option[String],
      raw: String,
      keepExcerpt: Boolean,
      provenance: Provenance
  ): Validated[RejectedRecord] =
    Validation.validate(
      RejectedRecord(
        family.current,
        reason,
        detail,
        snapshot,
        inputFile,
        offset,
        recordKey,
        if (keepExcerpt) Some(boundedExcerpt(raw)) else None,
        StableIds.textHash(raw),
        provenance
      )
    )
}

// ---- Exact identifiers (J03, J04) ---------------------------------------------------------------

/** Identifier schemes handled by exact-identifier matching. */
enum IdentifierScheme(val wire: String, val keyPrefix: String) extends WireEnum {
  case Doi extends IdentifierScheme("DOI", "doi")
  case Arxiv extends IdentifierScheme("ARXIV", "arxiv")
  case Orcid extends IdentifierScheme("ORCID", "orcid")
  case OpenAlex extends IdentifierScheme("OPENALEX", "openalex")
  case SemanticScholar extends IdentifierScheme("SEMANTIC_SCHOLAR", "s2")
}

object IdentifierScheme {
  given ReadWriter[IdentifierScheme] = Codecs.wireEnum("IdentifierScheme", values)
}

/** What an identifier is attached to. Work owners use work IDs; mention owners use mention IDs. */
enum IdentifierOwnerKind(val wire: String) extends WireEnum {
  case Work extends IdentifierOwnerKind("WORK")
  case AuthorMention extends IdentifierOwnerKind("AUTHOR_MENTION")
}

object IdentifierOwnerKind {
  given ReadWriter[IdentifierOwnerKind] = Codecs.wireEnum("IdentifierOwnerKind", values)
  def idKind(k: IdentifierOwnerKind): IdKind = k match {
    case Work => IdKind.Work
    case AuthorMention => IdKind.Mention
  }
}

/** Why identifier evidence is contradictory (J04). */
enum ConflictKind(val wire: String, val description: String) extends WireEnum {
  case SameSourceDuplicateKey
      extends ConflictKind(
        "SAME_SOURCE_DUPLICATE_KEY",
        "One source dataset gives the same identifier to two or more owners"
      )
  case OwnerMultipleValues
      extends ConflictKind(
        "OWNER_MULTIPLE_VALUES",
        "One owner carries two or more different values of one scheme"
      )
  case CrossSchemeDisagreement
      extends ConflictKind(
        "CROSS_SCHEME_DISAGREEMENT",
        "Owners joined by one scheme carry different values of another scheme"
      )
}

object ConflictKind {
  given ReadWriter[ConflictKind] = Codecs.wireEnum("ConflictKind", values)
}

private[model] object ExactSupport {
  def sortedDistinct(values: Vector[String], path: String): Errors =
    if (values == null) ok
    else
      check(
        values == values.distinct.sorted(using Utf8Order.ordering),
        path,
        ErrorCode.Invariant,
        "must be distinct and sorted by unsigned UTF-8 order"
      )

  /** Checks index key `key` against `scheme`; returns the normalized value when valid. */
  def keyErrors(key: String, scheme: IdentifierScheme, path: String): Errors =
    nonBlank(key, path) ++ (if (key == null || scheme == null) ok
                            else
                              ExactIdentifiers.parseKey(key) match {
                                case Left(msg) =>
                                  Vector(ValidationError(path, ErrorCode.MalformedId, msg))
                                case Right((s, _)) =>
                                  check(
                                    s == scheme,
                                    path,
                                    ErrorCode.Invariant,
                                    s"key scheme ${s.wire} differs from ${scheme.wire}"
                                  )
                              })
}

import ExactSupport.*

/**
 * One row of the J03 exact-identifier index: an identifier asserted by a source record, keyed for
 * the J04 join.
 *
 * @param indexKey
 *   `scheme.keyPrefix + ":" + value` (see [[ExactIdentifiers]]); the shuffle key
 * @param value
 *   normalized identifier value
 * @param ownerKind
 *   what the identifier is attached to; must agree with scheme and value
 * @param ownerId
 *   the work ID or author mention ID that asserts the identifier
 */
@allowUnknownKeys(false)
final case class ExactIdentifierIndexEntry(
    schemaVersion: Int,
    indexKey: String,
    scheme: IdentifierScheme,
    value: String,
    ownerKind: IdentifierOwnerKind,
    ownerId: String,
    provenance: Provenance
)

object ExactIdentifierIndexEntry {
  val family: SchemaFamily = SchemaFamily.ExactIdentifierIndexEntryV

  given Validator[ExactIdentifierIndexEntry] = Validator.instance { e =>
    schemaVersion(e.schemaVersion, family) ++
      present(e.scheme, "scheme") ++
      present(e.ownerKind, "ownerKind") ++
      nonBlank(e.value, "value") ++
      (if (e.scheme == null || e.value == null) ok
       else if (!ExactIdentifiers.isNormalized(e.scheme, e.value))
         Vector(
           ValidationError(
             "value",
             ErrorCode.MalformedId,
             s"not a normalized ${e.scheme.wire} value: '${e.value}'"
           )
         )
       else
         check(
           e.indexKey == s"${e.scheme.keyPrefix}:${e.value}",
           "indexKey",
           ErrorCode.IdMismatch,
           s"expected ${e.scheme.keyPrefix}:${e.value}"
         ) ++
           ExactIdentifiers
             .ownerKindOf(e.scheme, e.value)
             .fold(
               _ => ok,
               k => check(e.ownerKind == k, "ownerKind", ErrorCode.Invariant, s"must be ${k.wire}")
             )) ++
      (if (e.ownerKind == null) ok
       else id(e.ownerId, IdentifierOwnerKind.idKind(e.ownerKind), "ownerId")) ++
      nested(e.provenance, "provenance")
  }
  given ReadWriter[ExactIdentifierIndexEntry] = Codecs.validated(macroRW[ExactIdentifierIndexEntry])

  /** Normalizes `rawValue`, derives the key, and validates. */
  def create(
      scheme: IdentifierScheme,
      rawValue: String,
      ownerId: String,
      provenance: Provenance
  ): Validated[ExactIdentifierIndexEntry] =
    ExactIdentifiers.normalize(scheme, rawValue).flatMap { v =>
      ExactIdentifiers.ownerKindOf(scheme, v).map((v, _))
    } match {
      case Left(msg) =>
        Left(
          scholarchain.core.validation.ValidationErrors(
            Vector(ValidationError("value", ErrorCode.MalformedId, msg))
          )
        )
      case Right((v, kind)) =>
        Validation.validate(
          ExactIdentifierIndexEntry(
            family.current,
            s"${scheme.keyPrefix}:$v",
            scheme,
            v,
            kind,
            ownerId,
            provenance
          )
        )
    }
}

/**
 * A J04 exact match: two or more distinct owners that assert the same normalized identifier. Entity
 * resolution turns it into a `MatchDecision` with method `EXACT_IDENTIFIER`; J04 itself makes no
 * identity decision.
 *
 * @param ownerIds
 *   at least two distinct owners, sorted by unsigned UTF-8 order
 */
@allowUnknownKeys(false)
final case class ExactIdentifierMatch(
    schemaVersion: Int,
    indexKey: String,
    scheme: IdentifierScheme,
    value: String,
    ownerKind: IdentifierOwnerKind,
    ownerIds: Vector[String],
    provenance: Provenance
)

object ExactIdentifierMatch {
  val family: SchemaFamily = SchemaFamily.ExactIdentifierMatchV

  given Validator[ExactIdentifierMatch] = Validator.instance { m =>
    schemaVersion(m.schemaVersion, family) ++
      present(m.scheme, "scheme") ++
      present(m.ownerKind, "ownerKind") ++
      nonBlank(m.value, "value") ++
      (if (m.scheme == null || m.value == null) ok
       else if (!ExactIdentifiers.isNormalized(m.scheme, m.value))
         Vector(
           ValidationError(
             "value",
             ErrorCode.MalformedId,
             s"not a normalized ${m.scheme.wire} value: '${m.value}'"
           )
         )
       else
         check(
           m.indexKey == s"${m.scheme.keyPrefix}:${m.value}",
           "indexKey",
           ErrorCode.IdMismatch,
           s"expected ${m.scheme.keyPrefix}:${m.value}"
         ) ++
           ExactIdentifiers
             .ownerKindOf(m.scheme, m.value)
             .fold(
               _ => ok,
               k => check(m.ownerKind == k, "ownerKind", ErrorCode.Invariant, s"must be ${k.wire}")
             )) ++
      nonEmpty(m.ownerIds, "ownerIds") ++
      (if (m.ownerKind == null) ok
       else ids(m.ownerIds, IdentifierOwnerKind.idKind(m.ownerKind), "ownerIds")) ++
      sortedDistinct(m.ownerIds, "ownerIds") ++
      check(
        m.ownerIds == null || m.ownerIds.size >= 2,
        "ownerIds",
        ErrorCode.Invariant,
        "a match needs at least two owners"
      ) ++
      nested(m.provenance, "provenance")
  }
  given ReadWriter[ExactIdentifierMatch] = Codecs.validated(macroRW[ExactIdentifierMatch])

  /** Sorts and de-duplicates `owners`, derives the key from the normalized value, validates. */
  def create(
      scheme: IdentifierScheme,
      value: String,
      ownerKind: IdentifierOwnerKind,
      owners: Seq[String],
      provenance: Provenance
  ): Validated[ExactIdentifierMatch] =
    Validation.validate(
      ExactIdentifierMatch(
        family.current,
        s"${scheme.keyPrefix}:$value",
        scheme,
        value,
        ownerKind,
        owners.distinct.sorted(using Utf8Order.ordering).toVector,
        provenance
      )
    )
}

/**
 * A J04 exact conflict: identifier evidence that contradicts itself. Counted by the J04 conflict
 * counter and sent to entity resolution; never resolved inside Hadoop.
 *
 * Shape by kind:
 *   - SAME_SOURCE_DUPLICATE_KEY: exactly one index key, two or more owners
 *   - OWNER_MULTIPLE_VALUES: exactly one owner, two or more index keys, all of `scheme`
 *   - CROSS_SCHEME_DISAGREEMENT: two or more owners and two or more index keys, all of `scheme`
 *     (the scheme whose values disagree); the joining scheme is named in `detail`
 *
 * @param indexKeys
 *   distinct index keys, sorted by unsigned UTF-8 order
 * @param ownerIds
 *   distinct owners, sorted by unsigned UTF-8 order
 */
@allowUnknownKeys(false)
final case class ExactIdentifierConflict(
    schemaVersion: Int,
    conflictKind: ConflictKind,
    scheme: IdentifierScheme,
    ownerKind: IdentifierOwnerKind,
    indexKeys: Vector[String],
    ownerIds: Vector[String],
    detail: String,
    provenance: Provenance
)

object ExactIdentifierConflict {
  val family: SchemaFamily = SchemaFamily.ExactIdentifierConflictV

  given Validator[ExactIdentifierConflict] = Validator.instance { c =>
    val nKeys = Option(c.indexKeys).map(_.size).getOrElse(0)
    val nOwners = Option(c.ownerIds).map(_.size).getOrElse(0)
    schemaVersion(c.schemaVersion, family) ++
      present(c.conflictKind, "conflictKind") ++
      present(c.scheme, "scheme") ++
      present(c.ownerKind, "ownerKind") ++
      nonBlank(c.detail, "detail") ++
      nonEmpty(c.indexKeys, "indexKeys") ++
      nonEmpty(c.ownerIds, "ownerIds") ++
      Option(c.indexKeys).toVector.flatten.zipWithIndex.flatMap((k, i) =>
        keyErrors(k, c.scheme, s"indexKeys[$i]")
      ) ++
      (if (c.ownerKind == null) ok
       else ids(c.ownerIds, IdentifierOwnerKind.idKind(c.ownerKind), "ownerIds")) ++
      sortedDistinct(c.indexKeys, "indexKeys") ++
      sortedDistinct(c.ownerIds, "ownerIds") ++
      (c.conflictKind match {
        case null => ok
        case ConflictKind.SameSourceDuplicateKey =>
          check(
            nKeys == 1 && nOwners >= 2,
            "conflictKind",
            ErrorCode.Invariant,
            "needs exactly one index key and two or more owners"
          )
        case ConflictKind.OwnerMultipleValues =>
          check(
            nKeys >= 2 && nOwners == 1,
            "conflictKind",
            ErrorCode.Invariant,
            "needs exactly one owner and two or more index keys"
          )
        case ConflictKind.CrossSchemeDisagreement =>
          check(
            nKeys >= 2 && nOwners >= 2,
            "conflictKind",
            ErrorCode.Invariant,
            "needs two or more owners and two or more index keys"
          )
      }) ++
      nested(c.provenance, "provenance")
  }
  given ReadWriter[ExactIdentifierConflict] = Codecs.validated(macroRW[ExactIdentifierConflict])

  /** Sorts and de-duplicates keys and owners, then validates. */
  def create(
      kind: ConflictKind,
      scheme: IdentifierScheme,
      ownerKind: IdentifierOwnerKind,
      indexKeys: Seq[String],
      ownerIds: Seq[String],
      detail: String,
      provenance: Provenance
  ): Validated[ExactIdentifierConflict] =
    Validation.validate(
      ExactIdentifierConflict(
        family.current,
        kind,
        scheme,
        ownerKind,
        indexKeys.distinct.sorted(using Utf8Order.ordering).toVector,
        ownerIds.distinct.sorted(using Utf8Order.ordering).toVector,
        detail,
        provenance
      )
    )
}

// ---- Spark export contract (J09) ----------------------------------------------------------------

/**
 * The partitioned export families that Hadoop J09 writes and Spark reads. Each family is a set of
 * JSONL part files whose lines are one record type; see [[SparkExport]] for layout.
 *
 * @param dir
 *   directory name of the family in the export path
 * @param lineType
 *   simple name of the core record type on each line
 * @param partitionKey
 *   the record field hashed to choose the part file
 */
enum ExportFamily(val wire: String, val dir: String, val lineType: String, val partitionKey: String)
    extends WireEnum {
  case Work extends ExportFamily("WORK", "work", "WorkRecord", "workId")
  case AuthorMention
      extends ExportFamily("AUTHOR_MENTION", "author-mention", "AuthorMention", "workId")
  case Team extends ExportFamily("TEAM", "team", "PublicationTeam", "workId")
  case PairCandidate
      extends ExportFamily("PAIR_CANDIDATE", "pair-candidate", "CoauthorPairCandidate", "workId")
  case Topic extends ExportFamily("TOPIC", "topic", "Topic", "topicId")
  case Institution
      extends ExportFamily("INSTITUTION", "institution", "Institution", "institutionId")
}

object ExportFamily {
  given ReadWriter[ExportFamily] = Codecs.wireEnum("ExportFamily", values)
}

/** Compression of the part files of one export. */
enum ExportCompression(val wire: String, val suffix: String) extends WireEnum {
  case None extends ExportCompression("NONE", "")
  case Gzip extends ExportCompression("GZIP", ".gz")
}

object ExportCompression {
  given ReadWriter[ExportCompression] = Codecs.wireEnum("ExportCompression", values)
}

/**
 * Written as `_manifest.json` next to the part files of one export family after all parts are
 * complete. A reader treats a partition directory without a valid manifest as incomplete.
 *
 * @param snapshot
 *   the primary dataset snapshot of the exported records; equals the path's `dataset` and
 *   `snapshot`
 * @param partitionRecordCounts
 *   record count per part file; index i is part i; the length is the partition count
 * @param recordCount
 *   sum of `partitionRecordCounts`
 */
@allowUnknownKeys(false)
final case class ExportManifest(
    schemaVersion: Int,
    family: ExportFamily,
    snapshot: SnapshotRef,
    compression: ExportCompression,
    partitionRecordCounts: Vector[Long],
    recordCount: Long,
    provenance: Provenance
) {
  def partitionCount: Int = partitionRecordCounts.size
}

object ExportManifest {
  val familyOf: SchemaFamily = SchemaFamily.ExportManifestV

  given Validator[ExportManifest] = Validator.instance { m =>
    schemaVersion(m.schemaVersion, familyOf) ++
      present(m.family, "family") ++
      present(m.compression, "compression") ++
      nested(m.snapshot, "snapshot") ++
      nonEmpty(m.partitionRecordCounts, "partitionRecordCounts") ++
      Option(m.partitionRecordCounts).toVector.flatten.zipWithIndex.flatMap((n, i) =>
        nonNegative(n, s"partitionRecordCounts[$i]")
      ) ++
      check(
        m.partitionRecordCounts == null || m.partitionRecordCounts.sum == m.recordCount,
        "recordCount",
        ErrorCode.Invariant,
        "must equal the sum of partitionRecordCounts"
      ) ++
      nested(m.provenance, "provenance")
  }
  given ReadWriter[ExportManifest] = Codecs.validated(macroRW[ExportManifest])
}

/**
 * Path layout, line format, and partition function of the Hadoop-to-Spark export.
 *
 * Path of one part file:
 * {{{
 * <root>/export/v1/<family.dir>/dataset=<datasetId>/snapshot=<datasetVersion>/run=<runId>/part-<NNNNN>.jsonl[.gz]
 * <root>/export/v1/<family.dir>/dataset=<datasetId>/snapshot=<datasetVersion>/run=<runId>/_manifest.json
 * }}}
 * `<root>` is a URI or path prefix (for example `s3://bucket/curated`). The run ID and dataset
 * snapshot are in the path, so a rerun writes a new directory and never overwrites another run;
 * rerunning with the same run ID rewrites the same directory with identical content (idempotent).
 *
 * Line format: UTF-8, no BOM, one canonical compact JSON record per line (`Json.encode`), each line
 * terminated by `\n`, no blank lines. Every line is a complete, validated record of
 * `family.lineType`, so it carries `schemaVersion` and provenance. Readers decode with
 * `Json.decode`, which rejects invalid lines. Lines inside a part file are sorted by partition key,
 * then by the line text (unsigned UTF-8), so equal logical output gives byte-identical files.
 *
 * Partitioning: part index = [[partitionIndex]] of the family's `partitionKey` field value, with
 * the same partition count for the whole family. Work, author-mention, team and pair-candidate
 * share the key `workId`, so one work's records land in the same-numbered part of each family.
 */
object SparkExport {
  val Version = "v1"
  val ManifestFileName = "_manifest.json"
  private val Segment = "[A-Za-z0-9][A-Za-z0-9._-]*".r

  /** Directory of one family for one dataset snapshot and run. */
  def partitionDir(
      root: String,
      family: ExportFamily,
      datasetId: String,
      datasetVersion: String,
      runId: String
  ): Either[String, String] =
    if (root == null || root.trim.isEmpty) Left("root is blank")
    else if (!Segment.matches(String.valueOf(datasetId))) Left(s"unsafe dataset ID: '$datasetId'")
    else if (!Segment.matches(String.valueOf(datasetVersion)) || datasetVersion.contains(".."))
      Left(s"unsafe dataset version: '$datasetVersion'")
    else if (!IdKind.Run.isValid(runId)) Left(s"malformed run ID: '$runId'")
    else
      Right(
        s"${root.stripSuffix("/")}/export/$Version/${family.dir}/dataset=$datasetId/" +
          s"snapshot=$datasetVersion/run=$runId"
      )

  /** `part-00000.jsonl` or `part-00000.jsonl.gz`. */
  def partFileName(index: Int, compression: ExportCompression): String =
    f"part-$index%05d.jsonl${compression.suffix}"

  /**
   * Part index of `key` among `partitionCount` parts: the first four bytes of SHA-256 of the key's
   * UTF-8 bytes as a non-negative 31-bit integer, modulo `partitionCount`.
   */
  def partitionIndex(key: String, partitionCount: Int): Int = {
    require(partitionCount >= 1, "partitionCount must be >= 1")
    val h = java.security.MessageDigest
      .getInstance("SHA-256")
      .digest(key.getBytes(java.nio.charset.StandardCharsets.UTF_8))
    val n = ((h(0) & 0x7f) << 24) | ((h(1) & 0xff) << 16) | ((h(2) & 0xff) << 8) | (h(3) & 0xff)
    n % partitionCount
  }

  /** The partition key value of a record of each family. */
  def keyOf(w: WorkRecord): String = w.workId
  def keyOf(m: AuthorMention): String = m.workId
  def keyOf(t: PublicationTeam): String = t.workId
  def keyOf(p: CoauthorPairCandidate): String = p.workId
  def keyOf(t: Topic): String = t.topicId
  def keyOf(i: Institution): String = i.institutionId

  /** One export line without its terminating newline. Fails if the record is invalid. */
  def encodeLine[A: ReadWriter](a: A): Either[String, String] =
    Json.encode(a).left.map(_.message)

  /** Decodes and validates one line (without newline). */
  def decodeLine[A: ReadWriter](line: String): Either[String, A] =
    Json.decode[A](line).left.map(_.message)
}
