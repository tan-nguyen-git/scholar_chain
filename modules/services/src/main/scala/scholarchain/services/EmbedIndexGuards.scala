package scholarchain.services

import java.util.concurrent.atomic.{AtomicInteger, AtomicLong}

import scala.util.control.{ControlThrowable, NonFatal}

import scholarchain.core.ports.{
  EmbeddingError,
  EmbeddingPort,
  ObjectListing,
  ObjectPutRequest,
  ObjectRef,
  ObjectStorePort,
  ObjectWriteResult,
  StorageError,
  StorageResult,
  StoredObject
}
import scholarchain.core.model.EmbeddingModelVersion
import scholarchain.storage.AwsFailures
import scholarchain.storage.load.RunGuard
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3vectors.S3VectorsClient
import software.amazon.awssdk.services.s3vectors.model.{
  CreateIndexRequest,
  CreateIndexResponse,
  GetIndexRequest,
  GetIndexResponse,
  GetVectorsRequest,
  GetVectorsResponse,
  PutVectorsRequest,
  PutVectorsResponse,
  QueryVectorsRequest,
  QueryVectorsResponse
}

/**
 * Thrown to stop a run. A [[ControlThrowable]], so the `NonFatal` handlers of the embedding
 * processor, the driver and the storage adapters do not swallow it. The reason never holds a key, a
 * text or a response body.
 */
final class EmbedAbort(val reason: String) extends ControlThrowable

/** The token estimate: four characters per token, rounded up. Voyage reports the real count. */
object TokenEstimate {
  def of(text: String): Long = (text.length.toLong + 3L) / 4L
}

/**
 * The limits and counters of the Voyage side of one run.
 *
 *   - the estimated tokens of every text SENT are charged before the call, and a call that would
 *     take the total over `maxEstimatedTokens` is refused (abort);
 *   - the first 401 or 403 aborts the run at once;
 *   - `abortAfterErrors` failed calls abort the run.
 */
final class EmbedGuard(
    maxEstimatedTokens: Long,
    abortAfterErrors: Int,
    tokenFactor: Double = 1.0
) {
  private val callCount = new AtomicInteger(0)
  private val errorCount = new AtomicInteger(0)
  private val tokenCount = new AtomicLong(0L)

  def calls: Int = callCount.get
  def errors: Int = errorCount.get
  def estimatedTokensSent: Long = tokenCount.get

  def charge(texts: Vector[String]): Unit = {
    val add = texts.map(EmbedBatching.tokensOf(_, tokenFactor)).sum
    if (tokenCount.get + add > maxEstimatedTokens)
      throw new EmbedAbort(
        s"the next call would take the estimated tokens over --max-estimated-tokens " +
          s"$maxEstimatedTokens (sent so far ${tokenCount.get})"
      )
    tokenCount.addAndGet(add)
    callCount.incrementAndGet(): Unit
  }

  /**
   * Checks the total tokens Voyage REPORTED (its usage field, summed over the run) against the same
   * limit. The estimate is characters / 4 and an HTTP retry inside one call is not charged, so the
   * reported count can be higher; once it is over the limit the run aborts.
   */
  def checkReported(reportedTotal: Long): Unit =
    if (reportedTotal > maxEstimatedTokens)
      throw new EmbedAbort(
        s"Voyage reported $reportedTotal tokens, over --max-estimated-tokens $maxEstimatedTokens " +
          s"(estimated sent so far ${tokenCount.get})"
      )

  private val firstFailure = new java.util.concurrent.atomic.AtomicReference[Option[String]](None)

  /**
   * The detail of the first failed Voyage call, as the embedder produced it (key already removed).
   */
  def firstError: Option[String] = firstFailure.get

  def failure(detail: String): Unit = {
    firstFailure.compareAndSet(None, Some(detail.take(300)))
    val total = errorCount.incrementAndGet()
    EmbedGuard.Credentials.findFirstMatchIn(detail).foreach { m =>
      throw new EmbedAbort(
        s"stopped at the first Voyage rejection of the credentials (HTTP ${m.group(1)})"
      )
    }
    if (total >= abortAfterErrors)
      throw new EmbedAbort(s"$total errors reached the abort limit $abortAfterErrors")
  }
}

object EmbedGuard {
  val Credentials: scala.util.matching.Regex = "HTTP (401|403)".r
}

/** The embedder seen through an [[EmbedGuard]]; it adds no behavior of its own. */
final class GuardedEmbeddingPort(
    inner: EmbeddingPort,
    guard: EmbedGuard,
    reportedTokens: () => Long = () => 0L
) extends EmbeddingPort {
  def model: EmbeddingModelVersion = inner.model

  def embed(texts: Vector[String]): Either[EmbeddingError, Vector[Vector[Double]]] = {
    guard.charge(texts)
    val result =
      try inner.embed(texts)
      catch {
        case NonFatal(e) =>
          Left(
            EmbeddingError.of(
              retryable = false,
              s"embedder failed with ${e.getClass.getSimpleName}"
            )
          )
      }
    result.left.foreach(e => guard.failure(e.detail))
    if (result.isRight) guard.checkReported(reportedTokens())
    result
  }
}

/**
 * The S3 Vectors client seen through a [[RunGuard]]. It exposes only `getIndex`, `getVectors`,
 * `putVectors` and `queryVectors`. `createIndex` is REFUSED with an [[EmbedAbort]] that names the
 * index: the runner never creates an index, so a missing index stops the run. Every other operation
 * (a delete, a bucket operation) fails with the SDK interface's own
 * `UnsupportedOperationException`. The store above it writes a vector only when its key is absent.
 */
final class GuardedS3VectorsClient(inner: S3VectorsClient, guard: RunGuard)
    extends S3VectorsClient {
  private val puts = new AtomicInteger(0)

  def serviceName(): String = "s3vectors"
  def close(): Unit = ()

  /** The `putVectors` calls attempted through this wrapper. */
  def putAttempts: Int = puts.get

  private val written = new AtomicLong(0L)

  /** The vectors that `putVectors` calls through this wrapper wrote successfully. */
  def vectorsWritten: Long = written.get

  private def call[A](operation: String)(body: => A): A =
    try {
      val result = body
      guard.success()
      result
    } catch {
      case NonFatal(e) =>
        guard.failure(AwsFailures.classify("s3vectors", operation, e))
        throw e
    }

  override def createIndex(request: CreateIndexRequest): CreateIndexResponse =
    throw new EmbedAbort(
      s"refused to create index '${Option(request).map(_.indexName).getOrElse("?")}': the runner " +
        "only verifies existing indexes, so the index is missing or does not match; nothing was created"
    )

  override def getIndex(request: GetIndexRequest): GetIndexResponse =
    call("getIndex")(inner.getIndex(request))

  override def getVectors(request: GetVectorsRequest): GetVectorsResponse =
    call("getVectors")(inner.getVectors(request))

  override def putVectors(request: PutVectorsRequest): PutVectorsResponse = {
    puts.incrementAndGet()
    val response = call("putVectors")(inner.putVectors(request))
    written.addAndGet(Option(request.vectors()).fold(0)(_.size()).toLong)
    response
  }

  override def queryVectors(request: QueryVectorsRequest): QueryVectorsResponse =
    call("queryVectors")(inner.queryVectors(request))
}

/** An object store that refuses every call: the query stage touches no object. */
final class RefusingObjectStore extends ObjectStorePort {
  private def refused[A]: StorageResult[A] =
    Left(StorageError.invalidRequest("object-store", "this stage makes no object-store call"))

  def put(request: ObjectPutRequest): StorageResult[ObjectWriteResult] = refused
  def get(ref: ObjectRef, versionId: Option[String]): StorageResult[StoredObject] = refused
  def exists(ref: ObjectRef, versionId: Option[String]): StorageResult[Boolean] = refused
  def list(
      bucket: String,
      keyPrefix: String,
      maxKeys: Int,
      continuationToken: Option[String]
  ): StorageResult[ObjectListing] = refused
}

/**
 * Where the runner gets its cloud clients, and the only place it can. A dry run never calls it, so
 * a dry run cannot reach a service.
 */
trait EmbedClients {
  def s3(region: String): S3Client
  def s3Vectors(region: String): S3VectorsClient
  def close(): Unit
}

/** The default AWS credential chain, nothing else: no profile name, key or endpoint is set here. */
final class AwsEmbedClients extends EmbedClients {
  private var s3Client: Option[S3Client] = None
  private var vectorsClient: Option[S3VectorsClient] = None

  def s3(region: String): S3Client = synchronized {
    s3Client.getOrElse {
      val built = S3Client.builder.region(Region.of(region)).build
      s3Client = Some(built)
      built
    }
  }

  def s3Vectors(region: String): S3VectorsClient = synchronized {
    vectorsClient.getOrElse {
      val built = S3VectorsClient.builder.region(Region.of(region)).build
      vectorsClient = Some(built)
      built
    }
  }

  def close(): Unit = synchronized {
    s3Client.foreach(_.close())
    vectorsClient.foreach(_.close())
    s3Client = None
    vectorsClient = None
  }
}
