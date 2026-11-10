package scholarchain.core.ports

import scholarchain.core.ids.{IdKind, StableIds}
import scholarchain.core.json.Codecs
import scholarchain.core.json.Codecs.given
import scholarchain.core.model.{IdempotencyOutcome, ObjectPointer, Provenance}
import scholarchain.core.validation.{ErrorCode, Validator}
import scholarchain.core.validation.Rules.*
import upickle.default.{ReadWriter, macroRW}
import upickle.implicits.allowUnknownKeys

/**
 * One object in ordinary object storage, named by its logical bucket and its key.
 *
 * @param bucket
 *   logical bucket name from configuration (`storage.*`), never an ARN or endpoint
 */
@allowUnknownKeys(false)
final case class ObjectRef(bucket: String, objectKey: String) {
  def uri: String = s"s3://$bucket/$objectKey"

  /** The pointer to this object's content, as vector metadata and the artifact registry use it. */
  def pointer(contentHash: String): ObjectPointer = ObjectPointer(bucket, objectKey, contentHash)
}

object ObjectRef {
  given Validator[ObjectRef] = Validator.instance { r =>
    nonBlank(r.bucket, "bucket") ++ nonBlank(r.objectKey, "objectKey") ++
      (if (r.objectKey == null) ok
       else
         check(
           ObjectPointer.isValidKey(r.objectKey),
           "objectKey",
           ErrorCode.MalformedId,
           s"is not a valid object key: '${r.objectKey}'"
         ))
  }
  given ReadWriter[ObjectRef] = Codecs.validated(macroRW[ObjectRef])
}

/**
 * The bytes of one bounded object, with their content hash computed here so that a stored object
 * and its recorded hash cannot disagree.
 *
 * This port moves BOUNDED objects: manifests, run and load reports, generated text and profiles,
 * rejected-record files. Bulk table data is written by the job that produces it and read through
 * [[TableRowSourcePort]], never carried in memory through this type. The bound is
 * [[ObjectContent.MaxBytes]].
 */
final class ObjectContent private (private val data: Array[Byte]) {
  def sizeBytes: Long = data.length.toLong

  /** A copy of the bytes; the instance stays immutable. */
  def bytes: Array[Byte] = java.util.Arrays.copyOf(data, data.length)

  /** The bytes decoded as UTF-8 text. */
  def utf8: String = new String(data, java.nio.charset.StandardCharsets.UTF_8)

  /** `sha256:` + hex SHA-256 of the exact bytes. */
  val contentHash: String = "sha256:" + StableIds.sha256Hex(data)

  override def equals(other: Any): Boolean = other match {
    case o: ObjectContent => o.contentHash == contentHash && o.sizeBytes == sizeBytes
    case _ => false
  }
  override def hashCode: Int = contentHash.hashCode
  override def toString: String = s"ObjectContent($sizeBytes bytes, $contentHash)"
}

object ObjectContent {

  /** Largest object this port carries: 16 MiB. */
  val MaxBytes: Long = 16L * 1024L * 1024L

  def of(bytes: Array[Byte]): Either[String, ObjectContent] =
    if (bytes == null) Left("content is null")
    else if (bytes.length.toLong > MaxBytes)
      Left(s"content of ${bytes.length} bytes exceeds the bound of $MaxBytes bytes")
    else Right(new ObjectContent(java.util.Arrays.copyOf(bytes, bytes.length)))

  def utf8(text: String): Either[String, ObjectContent] =
    if (text == null) Left("content is null")
    else of(text.getBytes(java.nio.charset.StandardCharsets.UTF_8))
}

/**
 * A request to store one object.
 *
 * @param contentType
 *   media type of the bytes, for example `application/json`
 * @param provenance
 *   mandatory: which source records, which run and which transformation produced the object. The
 *   adapter stores it with the object, and [[StoredObject]] returns it unchanged.
 * @param ifAbsentOnly
 *   true to refuse an overwrite: a present key with other content yields
 *   [[IdempotencyOutcome.Conflict]] instead of a write. A loader sets it, because every object it
 *   writes is content-addressed or run-scoped and so never legitimately changes.
 */
final case class ObjectPutRequest(
    ref: ObjectRef,
    content: ObjectContent,
    contentType: String,
    provenance: Provenance,
    ifAbsentOnly: Boolean
)

object ObjectPutRequest {
  private val MediaType = "[a-z]+/[A-Za-z0-9.+-]+".r

  given Validator[ObjectPutRequest] = Validator.instance { r =>
    nested(r.ref, "ref") ++ present(r.content, "content") ++
      matches(r.contentType, MediaType, "media type", "contentType") ++
      nested(r.provenance, "provenance")
  }
}

/**
 * One stored version of one object key.
 *
 * @param versionId
 *   the store-assigned version of the key, when object versioning is enabled. The key itself is
 *   also versioned by convention (a run or a content hash appears in it), so a loader never depends
 *   on this field being present.
 */
@allowUnknownKeys(false)
final case class ObjectVersion(
    ref: ObjectRef,
    versionId: Option[String],
    contentHash: String,
    sizeBytes: Long
) {
  def pointer: ObjectPointer = ref.pointer(contentHash)
}

object ObjectVersion {
  given Validator[ObjectVersion] = Validator.instance { v =>
    nested(v.ref, "ref") ++ optNonBlank(v.versionId, "versionId") ++
      id(v.contentHash, IdKind.ContentHash, "contentHash") ++ nonNegative(v.sizeBytes, "sizeBytes")
  }
  given ReadWriter[ObjectVersion] = Codecs.validated(macroRW[ObjectVersion])
}

/** An object as read back: its version, its bytes, and the provenance stored with it. */
final case class StoredObject(
    version: ObjectVersion,
    content: ObjectContent,
    provenance: Provenance
)

object StoredObject {
  given Validator[StoredObject] = Validator.instance { s =>
    nested(s.version, "version") ++ present(s.content, "content") ++
      nested(s.provenance, "provenance") ++
      (if (s.version == null || s.content == null) ok
       else
         check(
           s.version.contentHash == s.content.contentHash,
           "version",
           ErrorCode.IdMismatch,
           "the recorded content hash differs from the hash of the bytes read"
         ))
  }
}

/** What a put did: the stored version, and whether anything was written. */
final case class ObjectWriteResult(version: ObjectVersion, outcome: IdempotencyOutcome)

object ObjectWriteResult {
  given Validator[ObjectWriteResult] = Validator.instance { r =>
    nested(r.version, "version") ++ present(r.outcome, "outcome")
  }
}

/**
 * One page of a listing under a key prefix.
 *
 * @param nextContinuationToken
 *   opaque token of the next page; `None` when the listing is complete
 */
final case class ObjectListing(
    bucket: String,
    keyPrefix: String,
    objects: Vector[ObjectVersion],
    nextContinuationToken: Option[String]
)

object ObjectListing {
  given Validator[ObjectListing] = Validator.instance { l =>
    nonBlank(l.bucket, "bucket") ++ present(l.keyPrefix, "keyPrefix") ++
      eachNested(l.objects, "objects") ++
      optNonBlank(l.nextContinuationToken, "nextContinuationToken")
  }
}

/**
 * Ordinary object storage: the authoritative store of raw snapshots, curated tables, graph export
 * files, generated text, reports and logs. It offers put, get, exists and list, and NOTHING that
 * destroys data.
 *
 * Idempotency: every key a loader writes is either content-addressed or run-scoped, so writing the
 * same object twice is an [[IdempotencyOutcome.Unchanged]] and a present key holding other bytes is
 * an [[IdempotencyOutcome.Conflict]] when `ifAbsentOnly` is set. The adapter compares content
 * hashes to decide, never object lengths.
 *
 * Provenance: a put carries a [[Provenance]] and a get returns it. For the Phase 6 AGGREGATE tables
 * that provenance is snapshot level (`j09-export:<hadoop run id>`), which is not a resolvable
 * source record, so this port never promises that a stored object can be traced to individual
 * source records; it promises only that what was stored is returned.
 */
trait ObjectStorePort {

  /** Stores one object and returns its version and the idempotency outcome. */
  def put(request: ObjectPutRequest): StorageResult[ObjectWriteResult]

  /** Reads one object; `versionId` selects a specific stored version. */
  def get(ref: ObjectRef, versionId: Option[String]): StorageResult[StoredObject]

  /** True when the key (or that version of it) exists. */
  def exists(ref: ObjectRef, versionId: Option[String]): StorageResult[Boolean]

  /**
   * Lists at most `maxKeys` objects under a key prefix of one logical bucket.
   *
   * @param continuationToken
   *   the token of a previous page, or `None` for the first page
   */
  def list(
      bucket: String,
      keyPrefix: String,
      maxKeys: Int,
      continuationToken: Option[String]
  ): StorageResult[ObjectListing]
}

object ObjectStorePort {

  /** Largest page a listing may request. */
  val MaxKeysPerPage = 1000
}
