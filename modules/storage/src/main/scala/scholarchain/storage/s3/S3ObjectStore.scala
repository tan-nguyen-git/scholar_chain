package scholarchain.storage.s3

import java.nio.charset.StandardCharsets.UTF_8
import java.util.Base64

import scala.jdk.CollectionConverters.*

import scholarchain.core.json.Json
import scholarchain.core.model.{IdempotencyOutcome, Provenance}
import scholarchain.core.ports.*
import scholarchain.core.validation.Validation
import scholarchain.storage.{AwsFailures, ProvenanceDepth, Retry, RetryPolicy}
import software.amazon.awssdk.core.sync.RequestBody
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.model.{
  GetObjectRequest,
  HeadObjectRequest,
  ListObjectsV2Request,
  PutObjectRequest
}

/**
 * Ordinary object storage over the AWS SDK v2 synchronous `S3Client`.
 *
 * IDEMPOTENCY. Every key a loader writes is run scoped or content addressed ([[S3Layout]]), so this
 * adapter decides an outcome by comparing CONTENT HASHES and never object lengths:
 *   - key absent: the object is written, [[IdempotencyOutcome.Inserted]];
 *   - key present with the same hash: nothing is written, [[IdempotencyOutcome.Unchanged]];
 *   - key present with another hash and `ifAbsentOnly`: nothing is written,
 *     [[IdempotencyOutcome.Conflict]]. The stored object is left exactly as it was. This adapter
 *     has no delete and no truncate, and replacing differing content is a human decision.
 *
 * PROVENANCE. A put stores the object's [[Provenance]] as canonical JSON, base64 encoded, in the
 * user metadata of the object, together with its pipeline run, its transformation and its
 * [[ProvenanceDepth]]. A get returns that provenance unchanged. The depth is stored because the
 * Phase 6 aggregate tables carry the snapshot-level reference `j09-export:<hadoop run id>`, which
 * is NOT a resolvable source record: a reader of a stored object can therefore tell the two apart
 * instead of assuming record-level provenance.
 *
 * INTEGRITY. A put sends the SHA-256 of the exact bytes as the object's checksum, so the service
 * verifies the upload, and a get recomputes the hash and refuses an object whose recorded hash
 * disagrees with the bytes read.
 *
 * NO ENDPOINT, NO ACCESS MATERIAL. The client arrives already wired; this class knows only the
 * LOGICAL bucket names that [[ObjectRef]] carries.
 */
final class S3ObjectStore(
    client: S3Client,
    retryPolicy: RetryPolicy = RetryPolicy.default
) extends ObjectStorePort {
  import S3ObjectStore.*

  private val retry = new Retry(retryPolicy)

  def put(request: ObjectPutRequest): StorageResult[ObjectWriteResult] =
    for {
      valid <- validatedPut(request)
      metadata <- metadataOf(valid)
      existing <- retry(head(valid.ref))
      result <- existing match {
        case Some(stored) if stored.contentHash == valid.content.contentHash =>
          Right(ObjectWriteResult(stored, IdempotencyOutcome.Unchanged))
        case Some(stored) if valid.ifAbsentOnly =>
          Right(ObjectWriteResult(stored, IdempotencyOutcome.Conflict))
        case _ =>
          retry(write(valid, metadata))
            .map(version => ObjectWriteResult(version, IdempotencyOutcome.Inserted))
      }
    } yield result

  def get(ref: ObjectRef, versionId: Option[String]): StorageResult[StoredObject] =
    validatedRef(ref).flatMap(_ => retry(read(ref, versionId)))

  def exists(ref: ObjectRef, versionId: Option[String]): StorageResult[Boolean] =
    validatedRef(ref).flatMap(_ =>
      retry(
        versionId match {
          case None => head(ref).map(_.isDefined)
          case Some(v) =>
            absentAsNone(
              AwsFailures.guard(ref.bucket, "headObject") {
                client.headObject(
                  HeadObjectRequest.builder
                    .bucket(ref.bucket)
                    .key(ref.objectKey)
                    .versionId(v)
                    .build
                )
              }
            ).map(_.isDefined)
        }
      )
    )

  def list(
      bucket: String,
      keyPrefix: String,
      maxKeys: Int,
      continuationToken: Option[String]
  ): StorageResult[ObjectListing] =
    if (bucket == null || bucket.trim.isEmpty)
      Left(StorageError.invalidRequest("object-store", "bucket is blank"))
    else if (keyPrefix == null) Left(StorageError.invalidRequest(bucket, "keyPrefix is missing"))
    else if (maxKeys < 1 || maxKeys > ObjectStorePort.MaxKeysPerPage)
      Left(
        StorageError.invalidRequest(
          bucket,
          s"maxKeys must be in [1, ${ObjectStorePort.MaxKeysPerPage}], got $maxKeys"
        )
      )
    else
      retry {
        for {
          page <- AwsFailures.guard(bucket, "listObjectsV2") {
            val builder = ListObjectsV2Request.builder
              .bucket(bucket)
              .prefix(keyPrefix)
              .maxKeys(Integer.valueOf(maxKeys))
            continuationToken.foreach(token => builder.continuationToken(token))
            client.listObjectsV2(builder.build)
          }
          versions <- page.contents.asScala.toVector
            .foldLeft[StorageResult[Vector[ObjectVersion]]](Right(Vector.empty)) { (acc, obj) =>
              acc.flatMap(seen =>
                head(ObjectRef(bucket, obj.key)).flatMap {
                  case Some(v) => Right(seen :+ v)
                  case None =>
                    Left(
                      StorageError.notFound(
                        bucket,
                        s"listed key '${S3Layout.segment(obj.key)}' was gone when its metadata " +
                          "was read"
                      )
                    )
                }
              )
            }
        } yield ObjectListing(
          bucket,
          keyPrefix,
          versions,
          Option(page.nextContinuationToken).filter(_ => page.isTruncated)
        )
      }

  // ---- internals --------------------------------------------------------------------------------

  private def validatedPut(request: ObjectPutRequest): StorageResult[ObjectPutRequest] =
    if (request == null) Left(StorageError.invalidRequest("object-store", "request is missing"))
    else
      Validation
        .validate(request)
        .left
        .map(errors =>
          StorageError.invalidRequest(
            Option(request.ref).map(_.bucket).getOrElse("object-store"),
            s"the put request violates its contract: ${errors.message}"
          )
        )

  private def validatedRef(ref: ObjectRef): StorageResult[ObjectRef] =
    if (ref == null) Left(StorageError.invalidRequest("object-store", "ref is missing"))
    else
      Validation
        .validate(ref)
        .left
        .map(errors => StorageError.invalidRequest(String.valueOf(ref.bucket), errors.message))

  /** Turns a NOT_FOUND into an absent value; every other failure stays a failure. */
  private def absentAsNone[A](result: StorageResult[A]): StorageResult[Option[A]] = result match {
    case Right(value) => Right(Some(value))
    case Left(error) if error.kind == StorageErrorKind.NotFound => Right(None)
    case Left(error) => Left(error)
  }

  /** The user metadata of one put: the content hash, the provenance and its depth. */
  private def metadataOf(request: ObjectPutRequest): StorageResult[Map[String, String]] =
    Json
      .encode(request.provenance)
      .left
      .map(errors =>
        StorageError.invalidRequest(request.ref.bucket, s"invalid provenance: ${errors.message}")
      )
      .flatMap { json =>
        val encoded = Base64.getEncoder.encodeToString(json.getBytes(UTF_8))
        if (encoded.length > MaxProvenanceMetadataChars)
          Left(
            StorageError.invalidRequest(
              request.ref.bucket,
              s"the provenance of this object needs ${encoded.length} metadata characters and at " +
                s"most $MaxProvenanceMetadataChars fit; reduce the number of source references or " +
                "store them as a referenced object"
            )
          )
        else
          Right(
            Map(
              MetaContentHash -> request.content.contentHash,
              MetaProvenance -> encoded,
              MetaPipelineRunId -> request.provenance.pipelineRunId,
              MetaTransformationId -> request.provenance.transformationId,
              MetaProvenanceDepth -> ProvenanceDepth.of(request.provenance).wire
            )
          )
      }

  private def write(
      request: ObjectPutRequest,
      metadata: Map[String, String]
  ): StorageResult[ObjectVersion] =
    AwsFailures.guard(request.ref.bucket, "putObject") {
      val bytes = request.content.bytes
      val response = client.putObject(
        PutObjectRequest.builder
          .bucket(request.ref.bucket)
          .key(request.ref.objectKey)
          .contentType(request.contentType)
          .contentLength(java.lang.Long.valueOf(bytes.length.toLong))
          .checksumSHA256(base64Sha256(request.content.contentHash))
          .metadata(metadata.asJava)
          .build,
        RequestBody.fromBytes(bytes)
      )
      ObjectVersion(
        request.ref,
        Option(response.versionId),
        request.content.contentHash,
        bytes.length.toLong
      )
    }

  private def head(ref: ObjectRef): StorageResult[Option[ObjectVersion]] =
    absentAsNone(
      AwsFailures.guard(ref.bucket, "headObject") {
        client.headObject(HeadObjectRequest.builder.bucket(ref.bucket).key(ref.objectKey).build)
      }
    ).flatMap {
      case None => Right(None)
      case Some(response) =>
        val metadata = Option(response.metadata).map(_.asScala.toMap).getOrElse(Map.empty)
        metadata.get(MetaContentHash) match {
          case Some(hash) =>
            Right(
              Some(
                ObjectVersion(
                  ref,
                  Option(response.versionId),
                  hash,
                  Option(response.contentLength).map(_.longValue).getOrElse(0L)
                )
              )
            )
          case None =>
            Left(
              StorageError.invalidRequest(
                ref.bucket,
                s"the stored object '${S3Layout.segment(ref.objectKey)}' carries no " +
                  s"$MetaContentHash metadata, so it was not written by ScholarChain and its " +
                  "content cannot be compared"
              )
            )
        }
    }

  private def read(ref: ObjectRef, versionId: Option[String]): StorageResult[StoredObject] =
    for {
      bytes <- AwsFailures.guard(ref.bucket, "getObject") {
        val builder = GetObjectRequest.builder.bucket(ref.bucket).key(ref.objectKey)
        versionId.foreach(v => builder.versionId(v))
        client.getObjectAsBytes(builder.build)
      }
      content <- ObjectContent
        .of(bytes.asByteArray)
        .left
        .map(reason => StorageError.invalidRequest(ref.bucket, reason))
      response = bytes.response
      metadata = Option(response.metadata).map(_.asScala.toMap).getOrElse(Map.empty)
      _ <- metadata.get(MetaContentHash) match {
        case Some(hash) if hash == content.contentHash => Right(())
        case Some(_) =>
          Left(
            StorageError.invalidRequest(
              ref.bucket,
              s"the recorded content hash of '${S3Layout.segment(ref.objectKey)}' differs from " +
                "the hash of the bytes read"
            )
          )
        case None =>
          Left(
            StorageError.invalidRequest(
              ref.bucket,
              s"the stored object '${S3Layout.segment(ref.objectKey)}' carries no " +
                s"$MetaContentHash metadata"
            )
          )
      }
      provenance <- decodeProvenance(ref, metadata)
    } yield StoredObject(
      ObjectVersion(ref, Option(response.versionId), content.contentHash, content.sizeBytes),
      content,
      provenance
    )

  private def decodeProvenance(
      ref: ObjectRef,
      metadata: Map[String, String]
  ): StorageResult[Provenance] =
    metadata.get(MetaProvenance) match {
      case None =>
        Left(
          StorageError.invalidRequest(
            ref.bucket,
            s"the stored object '${S3Layout.segment(ref.objectKey)}' carries no " +
              s"$MetaProvenance metadata; every stored object carries its provenance"
          )
        )
      case Some(encoded) =>
        val decoded =
          try Right(new String(Base64.getDecoder.decode(encoded), UTF_8))
          catch {
            case _: IllegalArgumentException =>
              Left(
                StorageError.invalidRequest(ref.bucket, s"$MetaProvenance metadata is not base64")
              )
          }
        decoded.flatMap(json =>
          Json
            .decode[Provenance](json)
            .left
            .map(error =>
              StorageError.invalidRequest(
                ref.bucket,
                s"stored provenance does not decode: ${error.message}"
              )
            )
        )
    }
}

object S3ObjectStore {

  /** User-metadata keys. S3 lower-cases metadata key names, so every name here is lower case. */
  val MetaContentHash = "sc-content-hash"
  val MetaProvenance = "sc-provenance-b64"
  val MetaPipelineRunId = "sc-pipeline-run-id"
  val MetaTransformationId = "sc-transformation-id"
  val MetaProvenanceDepth = "sc-provenance-depth"

  /** Every metadata key this adapter writes. Nothing else is stored next to an object. */
  val MetadataKeys: Vector[String] = Vector(
    MetaContentHash,
    MetaProvenance,
    MetaPipelineRunId,
    MetaTransformationId,
    MetaProvenanceDepth
  )

  /**
   * Longest base64 provenance this adapter stores in object metadata.
   *
   * THIS IS A MODULE CONTRACT, NOT A TRANSCRIBED SERVICE LIMIT. The service does bound the total
   * size of user-defined object metadata, and that bound is smaller than what a long provenance
   * needs, which is why this cap exists and why exceeding it is an invalid request rather than a
   * truncation. The CURRENT value of the service bound was NOT read in this session: no service
   * documentation was reachable from here (the attempt was refused by the dangerous-command guard),
   * so quoting a number for it would be unsourced. Before any cloud load, infra-engineer or the
   * human architect confirms the current bound, and a smaller one replaces this value.
   */
  val MaxProvenanceMetadataChars = 1536

  /** `sha256:<hex>` as the base64 digest the checksum header carries. */
  private[storage] def base64Sha256(contentHash: String): String = {
    val hex = contentHash.stripPrefix("sha256:")
    val bytes = hex.grouped(2).map(pair => Integer.parseInt(pair, 16).toByte).toArray
    Base64.getEncoder.encodeToString(bytes)
  }
}
