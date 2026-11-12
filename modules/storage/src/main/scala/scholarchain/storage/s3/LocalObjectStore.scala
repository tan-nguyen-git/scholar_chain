package scholarchain.storage.s3

import java.security.MessageDigest
import java.util.Base64

import scala.jdk.CollectionConverters.*

import scholarchain.core.ports.*
import scholarchain.storage.RetryPolicy
import software.amazon.awssdk.awscore.exception.AwsErrorDetails
import software.amazon.awssdk.core.ResponseBytes
import software.amazon.awssdk.core.sync.{RequestBody, ResponseTransformer}
import software.amazon.awssdk.http.AbortableInputStream
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.model.{
  GetObjectRequest,
  GetObjectResponse,
  HeadObjectRequest,
  HeadObjectResponse,
  ListObjectsV2Request,
  ListObjectsV2Response,
  NoSuchKeyException,
  PutObjectRequest,
  PutObjectResponse,
  S3Exception,
  S3Object
}

/**
 * A local, in-memory [[ObjectStorePort]] for a local run with no AWS (Phase 10, step c2: the
 * services composition root wires it when no cloud environment is configured, so the audit, the
 * `query-answer/v1/<queryId>.json` record and the abstention candidates have somewhere to go).
 *
 * WHY A WRAPPED [[S3ObjectStore]] AND NOT A SECOND ADAPTER. Every call goes through the SAME
 * adapter a deployed service uses, over an in-memory `S3Client` ([[LocalS3Client]]). A local run
 * therefore applies exactly the same request validation, the same content-hash comparison
 * (INSERTED, UNCHANGED, CONFLICT), the same provenance metadata encoding and its
 * [[S3ObjectStore.MaxProvenanceMetadataChars]] cap, the same read-back hash check and the same page
 * bound. There is no second implementation of the port semantics to drift from the first.
 *
 * ATOMICITY. [[S3ObjectStore.put]] reads the key and then writes it. Every method here synchronizes
 * on this store, so the read and the write of one put are one step: two concurrent put-if-absent
 * writers of one key see exactly one INSERTED, and the other sees UNCHANGED or CONFLICT.
 *
 * NO DELETE. The port has no delete and the local client implements none: every other `S3Client`
 * operation is the interface default, which throws `UnsupportedOperationException`.
 *
 * State is held in memory only and is lost when the store is dropped. It is not durable storage and
 * MUST NOT back a deployed service.
 */
final class LocalObjectStore extends ObjectStorePort {

  private val client = new LocalS3Client
  private val adapter = new S3ObjectStore(client, RetryPolicy.default)

  def put(request: ObjectPutRequest): StorageResult[ObjectWriteResult] = synchronized {
    adapter.put(request)
  }

  def get(ref: ObjectRef, versionId: Option[String]): StorageResult[StoredObject] = synchronized {
    adapter.get(ref, versionId)
  }

  def exists(ref: ObjectRef, versionId: Option[String]): StorageResult[Boolean] = synchronized {
    adapter.exists(ref, versionId)
  }

  def list(
      bucket: String,
      keyPrefix: String,
      maxKeys: Int,
      continuationToken: Option[String]
  ): StorageResult[ObjectListing] = synchronized {
    adapter.list(bucket, keyPrefix, maxKeys, continuationToken)
  }

  /** The number of stored versions in one bucket; for local diagnostics and tests. */
  def versionCount(bucket: String): Int = synchronized(client.versionCount(bucket))
}

/**
 * The in-memory `S3Client` behind [[LocalObjectStore]]. It implements the five operations
 * [[S3ObjectStore]] uses and nothing else; every other operation, including every delete, is the
 * interface default and throws `UnsupportedOperationException`.
 *
 * Every put keeps its exact bytes, its user metadata and a new version id; an earlier version of a
 * key is kept, never removed, so a get or head by version id still finds it. A put whose SHA-256
 * checksum or content length disagrees with the bytes is refused, as the service refuses it.
 *
 * All operations synchronize on this client. It is package private: callers use
 * [[LocalObjectStore]].
 */
private[s3] final class LocalS3Client extends S3Client {
  import LocalS3Client.*

  /** Per (bucket, key), every version in write order; the last is the current one. */
  private val objects =
    scala.collection.mutable.TreeMap.empty[(String, String), Vector[Version]]
  private var nextVersion = 0L

  def serviceName(): String = "s3"
  def close(): Unit = ()

  def versionCount(bucket: String): Int = synchronized {
    objects.iterator.filter(_._1._1 == bucket).map(_._2.size).sum
  }

  private def lookup(bucket: String, key: String, versionId: Option[String]): Version =
    objects.get(bucket -> key).flatMap { versions =>
      versionId match {
        case None => versions.lastOption
        case Some(v) => versions.find(_.versionId == v)
      }
    } match {
      case Some(found) => found
      case None =>
        throw NoSuchKeyException.builder.message("the local store holds no such key").build
    }

  override def putObject(request: PutObjectRequest, body: RequestBody): PutObjectResponse =
    synchronized {
      val bytes = body.contentStreamProvider.newStream.readAllBytes()
      Option(request.contentLength).foreach(expected =>
        if (expected.longValue != bytes.length.toLong)
          throw badRequest("IncompleteBody", "the content length differs from the bytes sent")
      )
      Option(request.checksumSHA256).foreach(expected =>
        if (expected != sha256Base64(bytes))
          throw badRequest("BadDigest", "the SHA-256 checksum differs from the bytes sent")
      )
      nextVersion += 1
      val version = Version(
        s"local-$nextVersion",
        bytes,
        Option(request.metadata).map(_.asScala.toMap).getOrElse(Map.empty)
      )
      val key = request.bucket -> request.key
      objects.update(key, objects.getOrElse(key, Vector.empty) :+ version)
      PutObjectResponse.builder.versionId(version.versionId).build
    }

  override def headObject(request: HeadObjectRequest): HeadObjectResponse = synchronized {
    val found = lookup(request.bucket, request.key, Option(request.versionId))
    HeadObjectResponse.builder
      .versionId(found.versionId)
      .contentLength(java.lang.Long.valueOf(found.bytes.length.toLong))
      .metadata(found.metadata.asJava)
      .build
  }

  override def getObject[ReturnT](
      request: GetObjectRequest,
      transformer: ResponseTransformer[GetObjectResponse, ReturnT]
  ): ReturnT = synchronized {
    val found = lookup(request.bucket, request.key, Option(request.versionId))
    val response = GetObjectResponse.builder
      .versionId(found.versionId)
      .contentLength(java.lang.Long.valueOf(found.bytes.length.toLong))
      .metadata(found.metadata.asJava)
      .build
    transformer.transform(
      response,
      AbortableInputStream.create(new java.io.ByteArrayInputStream(found.bytes.clone()))
    )
  }

  override def getObjectAsBytes(request: GetObjectRequest): ResponseBytes[GetObjectResponse] =
    getObject(request, ResponseTransformer.toBytes[GetObjectResponse]())

  /**
   * Lists current versions in key order. The continuation token is the last key of the previous
   * page, so a page boundary does not move when another key is written between two pages.
   */
  override def listObjectsV2(request: ListObjectsV2Request): ListObjectsV2Response =
    synchronized {
      val prefix = Option(request.prefix).getOrElse("")
      val after = Option(request.continuationToken)
      val limit = Option(request.maxKeys).map(_.intValue).getOrElse(1000).max(1)
      val matching = objects.iterator
        .filter((key, _) =>
          key._1 == request.bucket && key._2.startsWith(prefix) && after.forall(key._2 > _)
        )
        .map((key, versions) => key._2 -> versions.last)
        .take(limit + 1)
        .toVector
      val page = matching.take(limit)
      val truncated = matching.size > limit
      ListObjectsV2Response.builder
        .contents(
          page
            .map((key, version) =>
              S3Object.builder
                .key(key)
                .size(java.lang.Long.valueOf(version.bytes.length.toLong))
                .build
            )
            .asJava
        )
        .isTruncated(java.lang.Boolean.valueOf(truncated))
        .nextContinuationToken(if (truncated) page.last._1 else null)
        .build
    }
}

private[s3] object LocalS3Client {

  /** One stored version: its exact bytes, its user metadata, and the id this client assigned. */
  final case class Version(versionId: String, bytes: Array[Byte], metadata: Map[String, String])

  def sha256Base64(bytes: Array[Byte]): String =
    Base64.getEncoder.encodeToString(MessageDigest.getInstance("SHA-256").digest(bytes))

  /** A refused request, as the service reports it: status 400 and an error code. */
  def badRequest(code: String, message: String): S3Exception =
    S3Exception.builder
      .message(message)
      .statusCode(400)
      .awsErrorDetails(
        AwsErrorDetails.builder.errorCode(code).errorMessage(message).serviceName("s3").build
      )
      .build
      .asInstanceOf[S3Exception]
}
