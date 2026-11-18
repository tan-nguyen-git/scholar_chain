package scholarchain.storage.load

import java.util.concurrent.atomic.AtomicInteger

import scala.util.control.{ControlThrowable, NonFatal}

import scholarchain.core.model.{
  OutputTableRef,
  VectorBatchResult,
  VectorIndexName,
  VectorIndexSpec,
  VectorMatch,
  VectorQuery,
  VectorRecord
}
import scholarchain.core.ports.*
import scholarchain.storage.AwsFailures
import software.amazon.awssdk.services.dynamodb.DynamoDbClient
import software.amazon.awssdk.services.dynamodb.model.{
  GetItemRequest,
  GetItemResponse,
  PutItemRequest,
  PutItemResponse
}

/**
 * Thrown by [[RunGuard]] to stop a run. It is a [[ControlThrowable]], so neither the adapters'
 * `NonFatal` handlers nor [[scholarchain.storage.Retry]] swallow it: it unwinds through the loader
 * (whose `finally` closes the open row stream) to [[LoadRunner]], which reports ABORTED.
 */
final class LoadAbort(val reason: String) extends ControlThrowable

/**
 * Counts the failures of one run and stops it at a limit: after `abortAfterErrors` failures in all,
 * or after `abortAfterThrottles` throttles in a row. A refused conditional write (the expected
 * CONFLICT and UNCHANGED path) and a missing element are not failures.
 */
final class RunGuard(abortAfterErrors: Int, abortAfterThrottles: Int) {
  private val errorCount = new AtomicInteger(0)
  private val throttleStreak = new AtomicInteger(0)
  private val throttleTotal = new AtomicInteger(0)

  def errors: Int = errorCount.get
  def throttles: Int = throttleTotal.get

  def success(): Unit = throttleStreak.set(0)

  def failure(error: StorageError): Unit =
    error.kind match {
      case StorageErrorKind.ConditionFailed | StorageErrorKind.NotFound => success()
      case kind =>
        val total = errorCount.incrementAndGet()
        if (kind == StorageErrorKind.LimitExceeded) {
          throttleTotal.incrementAndGet()
          val streak = throttleStreak.incrementAndGet()
          if (streak >= abortAfterThrottles)
            throw new LoadAbort(s"$streak throttles in a row (limit $abortAfterThrottles)")
        } else throttleStreak.set(0)
        if (total >= abortAfterErrors)
          throw new LoadAbort(s"$total errors reached the abort limit $abortAfterErrors")
    }
}

/** Spaces calls so that at most `perSecond` start in one second. Time sources are injected. */
final class RateLimiter(
    perSecond: Int,
    nanoTime: () => Long = () => System.nanoTime(),
    sleepNanos: Long => Unit = nanos => Thread.sleep(nanos / 1000000L, (nanos % 1000000L).toInt)
) {
  private val spacing = 1000000000L / perSecond.toLong
  private var nextAllowed = Long.MinValue

  def acquire(): Unit = {
    val wait = synchronized {
      val now = nanoTime()
      val start = math.max(now, nextAllowed)
      nextAllowed = start + spacing
      start - now
    }
    if (wait > 0L) sleepNanos(wait)
  }
}

/** The object store seen through a [[RunGuard]]; it adds no behavior of its own. */
final class GuardedObjectStore(inner: ObjectStorePort, guard: RunGuard) extends ObjectStorePort {
  private val writes = new AtomicInteger(0)

  /** The puts attempted through this wrapper. */
  def putAttempts: Int = writes.get

  private def watch[A](result: StorageResult[A]): StorageResult[A] = {
    result match {
      case Left(error) => guard.failure(error)
      case Right(_) => guard.success()
    }
    result
  }

  def put(request: ObjectPutRequest): StorageResult[ObjectWriteResult] = {
    writes.incrementAndGet()
    watch(inner.put(request))
  }
  def get(ref: ObjectRef, versionId: Option[String]): StorageResult[StoredObject] =
    watch(inner.get(ref, versionId))
  def exists(ref: ObjectRef, versionId: Option[String]): StorageResult[Boolean] =
    watch(inner.exists(ref, versionId))
  def list(
      bucket: String,
      keyPrefix: String,
      maxKeys: Int,
      continuationToken: Option[String]
  ): StorageResult[ObjectListing] =
    watch(inner.list(bucket, keyPrefix, maxKeys, continuationToken))
}

/**
 * The DynamoDB client seen through a [[RunGuard]] and an optional [[RateLimiter]]. It exposes only
 * `putItem` and `getItem`, which are all the serving table and the registry use, so a call to any
 * other operation (a delete, a table operation) fails with the SDK interface's own
 * `UnsupportedOperationException`.
 */
final class GuardedDynamoDbClient(
    inner: DynamoDbClient,
    guard: RunGuard,
    limiter: Option[RateLimiter]
) extends DynamoDbClient {
  private val puts = new AtomicInteger(0)

  def serviceName(): String = "dynamodb"
  def close(): Unit = ()

  /** The `putItem` calls attempted through this wrapper. */
  def putAttempts: Int = puts.get

  private def call[A](operation: String)(body: => A): A = {
    limiter.foreach(_.acquire())
    try {
      val result = body
      guard.success()
      result
    } catch {
      case NonFatal(e) =>
        guard.failure(AwsFailures.classify("dynamodb", operation, e))
        throw e
    }
  }

  /**
   * FAIL CLOSED: a put whose condition is absent, or is anything but
   * `attribute_not_exists(<name>)`, is refused before it reaches the inner client, so the runner
   * can never overwrite an item even if a caller forgets the condition. The refusal names no table,
   * key or value.
   */
  override def putItem(request: PutItemRequest): PutItemResponse = {
    val condition = Option(request).flatMap(r => Option(r.conditionExpression)).map(_.trim)
    if (!condition.exists(c => GuardedDynamoDbClient.AbsentOnly.matches(c)))
      throw new LoadAbort(
        "refused a DynamoDB put without an attribute_not_exists condition; the load runner " +
          "never overwrites an item"
      )
    puts.incrementAndGet()
    call("putItem")(inner.putItem(request))
  }

  override def getItem(request: GetItemRequest): GetItemResponse =
    call("getItem")(inner.getItem(request))
}

object GuardedDynamoDbClient {

  /** The only condition a runner put may carry: the key attribute must be absent. */
  val AbsentOnly: scala.util.matching.Regex = "attribute_not_exists\\(\\s*[A-Za-z0-9_#.]+\\s*\\)".r
}

/**
 * Serves at most `maxRows` rows of each table and reports the capped row count, so a loader's own
 * count check holds against a manifest whose table references were capped the same way
 * ([[LoadRunner.select]]).
 */
final class BoundedRowSource(inner: TableRowSourcePort, maxRows: Long) extends TableRowSourcePort {

  def rowCount(ref: OutputTableRef): StorageResult[Long] =
    inner.rowCount(ref).map(count => math.min(count, maxRows))

  def read(ref: OutputTableRef): StorageResult[TableRowStream] =
    inner.read(ref).map { stream =>
      new TableRowStream {
        private var served = 0L
        def ref: OutputTableRef = stream.ref
        def next(): Option[StorageResult[TableRow]] =
          if (served >= maxRows) None
          else {
            served += 1L
            stream.next()
          }
        def close(): Unit = stream.close()
      }
    }
}

/**
 * The vector store the runner hands to the loader. Preparation never touches it, and the runner
 * never indexes, so every call is refused: no vector, index or bucket operation is reachable.
 */
final class RefusingVectorStore(val vectorBucket: String) extends VectorStorePort {
  private def refused[A](operation: String): StorageResult[A] =
    Left(
      StorageError.invalidRequest(
        vectorBucket,
        s"the load runner never calls the vector store ($operation); index population is a " +
          "later stage"
      )
    )

  def createIndex(spec: VectorIndexSpec): StorageResult[VectorIndexDescription] =
    refused("createIndex")
  def describeIndex(indexName: VectorIndexName): StorageResult[VectorIndexDescription] =
    refused("describeIndex")
  def upsert(
      indexName: VectorIndexName,
      vectors: Vector[VectorRecord]
  ): StorageResult[VectorBatchResult] = refused("upsert")
  def query(request: VectorQuery): StorageResult[Vector[VectorMatch]] = refused("query")
}
