package scholarchain.storage.fakes

import java.util.concurrent.atomic.AtomicInteger

import scala.jdk.CollectionConverters.*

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
 * An in-memory implementation of the SDK's own `S3Client` interface (Phase 7 human decision 3:
 * local fakes of the SDK client interfaces only; no container, no new test dependency, no AWS).
 *
 * It implements the five operations the adapter uses and nothing else, so an adapter that reaches
 * for a sixth fails loudly with the interface's own `UnsupportedOperationException` instead of
 * being silently tolerated. Every stored object keeps its bytes, its user metadata and its version,
 * so the adapter's content-hash comparison, its provenance round trip and its listing are all
 * exercised against real request and response objects.
 *
 * FAILURE INJECTION. [[failNextPuts]] makes the next puts fail with a retryable service error and
 * [[failNextHeads]] does the same for a head, so the retry policy is tested without waiting: the
 * adapter is built with a policy whose backoff is zero.
 */
final class FakeS3Client extends S3Client {
  import FakeS3Client.*

  private val objects = scala.collection.mutable.LinkedHashMap.empty[(String, String), StoredObject]
  private val versions = new AtomicInteger(0)
  private val remainingPutFailures = new AtomicInteger(0)
  private val remainingHeadFailures = new AtomicInteger(0)

  val putCalls = new AtomicInteger(0)
  val headCalls = new AtomicInteger(0)
  val getCalls = new AtomicInteger(0)
  val listCalls = new AtomicInteger(0)

  def serviceName(): String = "s3"
  def close(): Unit = ()

  /** Every key currently stored, in insertion order. */
  def keys: Vector[(String, String)] = objects.keys.toVector

  /** The stored object under one key, for a test that inspects what the adapter wrote. */
  def stored(bucket: String, key: String): Option[StoredObject] = objects.get(bucket -> key)

  /** How many objects are stored under one bucket and key prefix. */
  def count(bucket: String, prefix: String): Int =
    objects.count((k, _) => k._1 == bucket && k._2.startsWith(prefix))

  /** Replaces the bytes under a key WITHOUT changing its metadata, to forge a corrupt object. */
  def corrupt(bucket: String, key: String, bytes: Array[Byte]): Unit =
    objects.get(bucket -> key).foreach(o => objects.update(bucket -> key, o.copy(bytes = bytes)))

  /** Stores an object that carries no ScholarChain metadata, as a foreign writer would. */
  def putForeign(bucket: String, key: String, bytes: Array[Byte]): Unit =
    objects.update(bucket -> key, StoredObject(bytes, Map.empty, "foreign"))

  def failNextPuts(times: Int): Unit = remainingPutFailures.set(times)
  def failNextHeads(times: Int): Unit = remainingHeadFailures.set(times)

  /** Every head answers a bodiless 403, as S3 does for a missing key without s3:ListBucket. */
  @volatile var forbidHeads: Boolean = false

  /** A get of a MISSING key answers 403 AccessDenied, as S3 does without s3:ListBucket. */
  @volatile var forbidGets: Boolean = false

  /** When set, a get of a MISSING key throws this failure (for example a 500 or a throttle). */
  @volatile var missingGetFailure: Option[RuntimeException] = None

  override def putObject(request: PutObjectRequest, body: RequestBody): PutObjectResponse = {
    putCalls.incrementAndGet()
    if (remainingPutFailures.getAndDecrement() > 0) throw throttled("putObject")
    val bytes = body.contentStreamProvider.newStream.readAllBytes()
    val versionId = s"v${versions.incrementAndGet()}"
    objects.update(
      request.bucket -> request.key,
      StoredObject(
        bytes,
        Option(request.metadata).map(_.asScala.toMap).getOrElse(Map.empty),
        versionId
      )
    )
    PutObjectResponse.builder.versionId(versionId).build
  }

  override def headObject(request: HeadObjectRequest): HeadObjectResponse = {
    headCalls.incrementAndGet()
    if (forbidHeads) throw forbidden
    if (remainingHeadFailures.getAndDecrement() > 0) throw throttled("headObject")
    objects.get(request.bucket -> request.key) match {
      case None =>
        throw NoSuchKeyException.builder.message("the fake holds no such key").build
      case Some(stored) =>
        HeadObjectResponse.builder
          .versionId(stored.versionId)
          .contentLength(java.lang.Long.valueOf(stored.bytes.length.toLong))
          .metadata(stored.metadata.asJava)
          .build
    }
  }

  override def getObject[ReturnT](
      request: GetObjectRequest,
      transformer: ResponseTransformer[GetObjectResponse, ReturnT]
  ): ReturnT = {
    getCalls.incrementAndGet()
    if (forbidGets && !objects.contains(request.bucket -> request.key)) throw accessDenied
    if (!objects.contains(request.bucket -> request.key)) missingGetFailure.foreach(t => throw t)
    objects.get(request.bucket -> request.key) match {
      case None => throw NoSuchKeyException.builder.message("the fake holds no such key").build
      case Some(stored) =>
        val response = GetObjectResponse.builder
          .versionId(stored.versionId)
          .contentLength(java.lang.Long.valueOf(stored.bytes.length.toLong))
          .metadata(stored.metadata.asJava)
          .build
        transformer.transform(
          response,
          AbortableInputStream.create(new java.io.ByteArrayInputStream(stored.bytes))
        )
    }
  }

  override def getObjectAsBytes(request: GetObjectRequest): ResponseBytes[GetObjectResponse] =
    getObject(request, ResponseTransformer.toBytes[GetObjectResponse]())

  override def listObjectsV2(request: ListObjectsV2Request): ListObjectsV2Response = {
    listCalls.incrementAndGet()
    val matching = objects.toVector
      .filter((key, _) => key._1 == request.bucket && key._2.startsWith(request.prefix))
      .sortBy((key, _) => key._2)
    val start = Option(request.continuationToken).flatMap(_.toIntOption).getOrElse(0)
    val limit = Option(request.maxKeys).map(_.intValue).getOrElse(1000)
    val page = matching.slice(start, start + limit)
    val truncated = start + limit < matching.size
    ListObjectsV2Response.builder
      .contents(
        page
          .map((key, stored) =>
            S3Object.builder
              .key(key._2)
              .size(java.lang.Long.valueOf(stored.bytes.length.toLong))
              .build
          )
          .asJava
      )
      .isTruncated(java.lang.Boolean.valueOf(truncated))
      .nextContinuationToken(if (truncated) (start + limit).toString else null)
      .build
  }
}

object FakeS3Client {

  /** One stored object: its exact bytes, its user metadata, and the version the fake assigned. */
  final case class StoredObject(
      bytes: Array[Byte],
      metadata: Map[String, String],
      versionId: String
  )

  /** A real-shaped GET 403 with a body: AccessDenied, what S3 answers for a missing key. */
  def accessDenied: S3Exception =
    S3Exception.builder
      .message("Access Denied")
      .statusCode(403)
      .awsErrorDetails(
        software.amazon.awssdk.awscore.exception.AwsErrorDetails.builder
          .errorCode("AccessDenied")
          .errorMessage("Access Denied")
          .serviceName("s3")
          .build
      )
      .build
      .asInstanceOf[S3Exception]

  /** A real-shaped HEAD 403:status 403, no body, so only the generic error code "403". */
  def forbidden: S3Exception =
    S3Exception.builder
      .message("Forbidden")
      .statusCode(403)
      .awsErrorDetails(
        software.amazon.awssdk.awscore.exception.AwsErrorDetails.builder
          .errorCode("403")
          .errorMessage("Forbidden")
          .serviceName("s3")
          .build
      )
      .build
      .asInstanceOf[S3Exception]

  /** A retryable service failure, as the SDK reports a throttle. */
  def throttled(operation: String): S3Exception =
    S3Exception.builder
      .message(s"the fake throttled $operation")
      .statusCode(503)
      .awsErrorDetails(
        software.amazon.awssdk.awscore.exception.AwsErrorDetails.builder
          .errorCode("SlowDown")
          .errorMessage("slow down")
          .serviceName("s3")
          .build
      )
      .build
      .asInstanceOf[S3Exception]
}
