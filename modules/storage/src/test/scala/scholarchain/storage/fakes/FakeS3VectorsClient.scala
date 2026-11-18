package scholarchain.storage.fakes

import java.util.concurrent.atomic.AtomicInteger

import scala.jdk.CollectionConverters.*

import scholarchain.core.model.{
  VectorFilter,
  VectorFilterField,
  VectorFilterRange,
  VectorFilterTerm
}
import scholarchain.storage.vectors.VectorMetadataCodec
import software.amazon.awssdk.core.document.Document
import software.amazon.awssdk.services.s3vectors.S3VectorsClient
import software.amazon.awssdk.services.s3vectors.model.{
  CreateIndexRequest,
  CreateIndexResponse,
  GetIndexRequest,
  GetIndexResponse,
  GetOutputVector,
  GetVectorsRequest,
  GetVectorsResponse,
  Index,
  MetadataConfiguration,
  NotFoundException,
  PutVectorsRequest,
  PutVectorsResponse,
  QueryOutputVector,
  QueryVectorsRequest,
  QueryVectorsResponse,
  S3VectorsException,
  TooManyRequestsException,
  VectorData
}

/**
 * An in-memory implementation of the SDK's own `S3VectorsClient` interface.
 *
 * WHAT IT IMPLEMENTS FAITHFULLY. Index creation and description, vector upsert, vector fetch by
 * key, and a similarity query whose FILTER semantics are the core contract
 * [[scholarchain.core.model.VectorFilter.matches]]: the fake decodes the stored metadata back into
 * a [[scholarchain.core.model.VectorMetadata]] and applies the filter to it, so a test of this fake
 * is a test of the contract rather than of a transport detail. The similarity itself is a cosine
 * score over the stored embeddings, computed here, so the ordering of matches is checkable.
 *
 * WHAT IT DOES NOT CLAIM. The exact wire form of a filter document and the service's own scoring
 * are NOT verified by this fake; only the bounded AWS integration tests can do that.
 */
final class FakeS3VectorsClient extends S3VectorsClient {
  import FakeS3VectorsClient.*

  private val indexes = scala.collection.mutable.LinkedHashMap.empty[(String, String), StoredIndex]
  private val vectors =
    scala.collection.mutable.LinkedHashMap.empty[(String, String, String), StoredVector]
  private val remainingPutFailures = new AtomicInteger(0)

  val createCalls = new AtomicInteger(0)
  val getIndexCalls = new AtomicInteger(0)
  val putCalls = new AtomicInteger(0)
  val getVectorsCalls = new AtomicInteger(0)
  val queryCalls = new AtomicInteger(0)

  /** Vectors actually written (summed over calls), and how many times each key was written. */
  val writes = new AtomicInteger(0)
  val writesByKey = scala.collection.mutable.HashMap.empty[String, Int]

  /** The size of every accepted putVectors and getVectors call, in call order. */
  val putSizes = scala.collection.mutable.ArrayBuffer.empty[Int]
  val getSizes = scala.collection.mutable.ArrayBuffer.empty[Int]

  def serviceName(): String = "s3vectors"
  def close(): Unit = ()

  def indexCount: Int = indexes.size
  def vectorCount(bucket: String, index: String): Int =
    vectors.count((key, _) => key._1 == bucket && key._2 == index)
  def storedVector(bucket: String, index: String, key: String): Option[StoredVector] =
    vectors.get((bucket, index, key))

  /**
   * Pre-creates an index with another dimension, to test the refusal of a changed specification.
   */
  def preCreate(bucket: String, index: String, dimension: Int, metric: String): Unit =
    indexes.update((bucket, index), StoredIndex(dimension, metric, Vector.empty))

  def failNextPuts(times: Int): Unit = remainingPutFailures.set(times)

  override def createIndex(request: CreateIndexRequest): CreateIndexResponse = {
    createCalls.incrementAndGet()
    indexes.update(
      request.vectorBucketName -> request.indexName,
      StoredIndex(
        Option(request.dimension).map(_.intValue).getOrElse(0),
        request.distanceMetricAsString,
        Option(request.metadataConfiguration)
          .map(_.nonFilterableMetadataKeys.asScala.toVector)
          .getOrElse(Vector.empty)
      )
    )
    CreateIndexResponse.builder.build
  }

  override def getIndex(request: GetIndexRequest): GetIndexResponse =
    indexes.get(request.vectorBucketName -> request.indexName) match {
      case None =>
        getIndexCalls.incrementAndGet()
        throw NotFoundException.builder.message("the fake holds no such index").build
      case Some(stored) =>
        getIndexCalls.incrementAndGet()
        GetIndexResponse.builder
          .index(
            Index.builder
              .vectorBucketName(request.vectorBucketName)
              .indexName(request.indexName)
              .dimension(Integer.valueOf(stored.dimension))
              .distanceMetric(stored.metric)
              .metadataConfiguration(
                MetadataConfiguration.builder
                  .nonFilterableMetadataKeys(stored.nonFilterableKeys.asJava)
                  .build
              )
              .build
          )
          .build
    }

  override def putVectors(request: PutVectorsRequest): PutVectorsResponse = {
    putCalls.incrementAndGet()
    // The service limit, enforced like the service: the whole call is refused, nothing is written.
    if (request.vectors.size > MaxPutVectors)
      throw validationError(
        s"1 validation error detected: Value at 'vectors' failed to satisfy constraint: " +
          s"Member must have length less than or equal to $MaxPutVectors"
      )
    if (remainingPutFailures.getAndDecrement() > 0) throw throttled()
    putSizes.synchronized(putSizes += request.vectors.size)
    request.vectors.asScala.foreach { input =>
      writes.incrementAndGet()
      writesByKey.synchronized {
        writesByKey.update(input.key, writesByKey.getOrElse(input.key, 0) + 1)
      }
      vectors.update(
        (request.vectorBucketName, request.indexName, input.key),
        StoredVector(
          Option(input.data)
            .map(_.float32.asScala.toVector.map(_.floatValue))
            .getOrElse(
              Vector.empty
            ),
          input.metadata
        )
      )
    }
    PutVectorsResponse.builder.build
  }

  override def getVectors(request: GetVectorsRequest): GetVectorsResponse = {
    getVectorsCalls.incrementAndGet()
    if (request.keys.size > MaxGetKeys)
      throw validationError(
        s"1 validation error detected: Value at 'keys' failed to satisfy constraint: " +
          s"Member must have length less than or equal to $MaxGetKeys"
      )
    getSizes.synchronized(getSizes += request.keys.size)
    val found = request.keys.asScala.toVector.flatMap(key =>
      vectors
        .get((request.vectorBucketName, request.indexName, key))
        .map(stored =>
          GetOutputVector.builder
            .key(key)
            .data(
              VectorData.fromFloat32(stored.embedding.map(java.lang.Float.valueOf).asJava)
            )
            .metadata(stored.metadata)
            .build
        )
    )
    GetVectorsResponse.builder.vectors(found.asJava).build
  }

  override def queryVectors(request: QueryVectorsRequest): QueryVectorsResponse = {
    queryCalls.incrementAndGet()
    val filter = decodeFilter(Option(request.filter))
    val query = Option(request.queryVector)
      .map(_.float32.asScala.toVector.map(_.floatValue.toDouble))
      .getOrElse(Vector.empty)
    val matching = vectors.toVector
      .filter((key, _) => key._1 == request.vectorBucketName && key._2 == request.indexName)
      .filter((_, stored) =>
        VectorMetadataCodec
          .decodeMetadata(request.indexName, stored.metadata)
          .fold(_ => false, metadata => filter.matches(metadata))
      )
      .map((key, stored) => key._3 -> cosine(query, stored.embedding.map(_.toDouble)))
      .sortBy(-_._2)
      .take(Option(request.topK).map(_.intValue).getOrElse(10))
    QueryVectorsResponse.builder
      .vectors(
        matching
          .map((key, score) =>
            QueryOutputVector.builder
              .key(key)
              .distance(java.lang.Float.valueOf(score.toFloat))
              .metadata(
                vectors((request.vectorBucketName, request.indexName, key)).metadata
              )
              .build
          )
          .asJava
      )
      .build
  }
}

object FakeS3VectorsClient {
  final case class StoredIndex(dimension: Int, metric: String, nonFilterableKeys: Vector[String])
  final case class StoredVector(embedding: Vector[Float], metadata: Document)

  /** Cosine similarity; 0 when either vector is empty, so an unembedded vector never ranks. */
  def cosine(a: Vector[Double], b: Vector[Double]): Double = {
    if (a.isEmpty || b.isEmpty || a.size != b.size) 0.0
    else {
      val dot = a.zip(b).map((x, y) => x * y).sum
      val na = math.sqrt(a.map(x => x * x).sum)
      val nb = math.sqrt(b.map(x => x * x).sum)
      if (na == 0.0 || nb == 0.0) 0.0 else dot / (na * nb)
    }
  }

  /**
   * Reads a filter document back into the core [[VectorFilter]], so the fake applies the CONTRACT
   * semantics rather than a transport guess. An unknown operator fails the test.
   */
  def decodeFilter(document: Option[Document]): VectorFilter =
    document.flatMap(VectorMetadataCodec.documentToJson) match {
      case None => VectorFilter.empty
      case Some(obj: ujson.Obj) =>
        val clauses =
          obj.value
            .get("$and")
            .collect { case a: ujson.Arr => a.value.toVector }
            .getOrElse(
              Vector(obj: ujson.Value)
            )
        val terms = scala.collection.mutable.ArrayBuffer.empty[VectorFilterTerm]
        val ranges = scala.collection.mutable.ArrayBuffer.empty[VectorFilterRange]
        clauses.foreach {
          case clause: ujson.Obj =>
            clause.value.foreach { (fieldName, condition) =>
              val field = VectorFilterField.values
                .find(_.wire == fieldName)
                .getOrElse(
                  throw new IllegalArgumentException(s"unknown filter field '$fieldName'")
                )
              condition match {
                case c: ujson.Obj =>
                  c.value.foreach {
                    case ("$in", values: ujson.Arr) =>
                      terms.append(
                        VectorFilterTerm(
                          field,
                          values.value.toVector.map {
                            case ujson.Str(s) => s
                            case ujson.Num(n) if n == n.floor => n.toLong.toString
                            case other => ujson.write(other)
                          }
                        )
                      )
                    case ("$gte", ujson.Num(n)) =>
                      ranges.append(VectorFilterRange(field, Some(n.toLong), None))
                    case ("$lte", ujson.Num(n)) =>
                      ranges.append(VectorFilterRange(field, None, Some(n.toLong)))
                    case (operator, _) =>
                      throw new IllegalArgumentException(s"unknown filter operator '$operator'")
                  }
                case other =>
                  throw new IllegalArgumentException(s"unsupported condition ${ujson.write(other)}")
              }
            }
          case other =>
            throw new IllegalArgumentException(s"unsupported filter clause ${ujson.write(other)}")
        }
        // Two ranges on one field are merged, because the contract allows one range per field.
        val merged = ranges.toVector
          .groupBy(_.field)
          .toVector
          .map((field, rs) =>
            VectorFilterRange(
              field,
              rs.flatMap(_.fromInclusive).maxOption,
              rs.flatMap(_.toInclusive).minOption
            )
          )
        VectorFilter(terms.toVector, merged)
      case Some(_) => VectorFilter.empty
    }

  /** The AWS S3 Vectors limits the fake enforces (service documentation, limits page). */
  val MaxGetKeys = 100
  val MaxPutVectors = 500

  /** A real-shaped 400 ValidationException: status 400, error code and message, not retryable. */
  def validationError(message: String): S3VectorsException =
    S3VectorsException.builder
      .message(message)
      .statusCode(400)
      .awsErrorDetails(
        software.amazon.awssdk.awscore.exception.AwsErrorDetails.builder
          .errorCode("ValidationException")
          .errorMessage(message)
          .serviceName("s3vectors")
          .build
      )
      .build
      .asInstanceOf[S3VectorsException]

  def throttled(): TooManyRequestsException =
    TooManyRequestsException.builder
      .message("the fake throttled putVectors")
      .statusCode(429)
      .awsErrorDetails(
        software.amazon.awssdk.awscore.exception.AwsErrorDetails.builder
          .errorCode("TooManyRequestsException")
          .errorMessage("slow down")
          .serviceName("s3vectors")
          .build
      )
      .build
      .asInstanceOf[TooManyRequestsException]
}
