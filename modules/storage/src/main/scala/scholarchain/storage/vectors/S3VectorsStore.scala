package scholarchain.storage.vectors

import scala.collection.mutable
import scala.jdk.CollectionConverters.*

import scholarchain.core.json.Json
import scholarchain.core.model.{
  DistanceMetric,
  IdempotencyCounts,
  IdempotencyOutcome,
  LoadRejection,
  LoadRejectionReason,
  ObjectPointer,
  VectorBatchResult,
  VectorIndexName,
  VectorIndexSpec,
  VectorMatch,
  VectorQuery,
  VectorRecord
}
import scholarchain.core.ports.*
import scholarchain.core.validation.Validation
import scholarchain.storage.s3.S3Layout
import scholarchain.storage.{AwsFailures, LogicalResourceName, Retry, RetryPolicy}
import software.amazon.awssdk.services.s3vectors.S3VectorsClient
import software.amazon.awssdk.services.s3vectors.model.{
  CreateIndexRequest,
  GetIndexRequest,
  GetVectorsRequest,
  MetadataConfiguration,
  PutInputVector,
  PutVectorsRequest,
  QueryVectorsRequest,
  VectorData
}

/**
 * The durable semantic retrieval tier over the AWS SDK v2 synchronous `s3vectors` client.
 *
 * WHAT IT STORES AND WHAT IT REFUSES TO STORE. A vector, its compact filterable metadata, and a
 * POINTER to the text it was generated from. Never the text: [[VectorMetadataCodec]] writes a
 * closed set of short keys and refuses anything outside it, so the Phase 7 gate "long text is not
 * stuffed into vector metadata" is a code path and not a convention. The authoritative text lives
 * in ordinary object storage under [[S3Layout.semanticTextKey]].
 *
 * IDEMPOTENCY. An upsert keys on [[VectorRecord.vectorKey]], which is the summary's own document
 * identifier. The adapter reads the stored vectors of the batch first, then:
 *   - an absent key is written, [[IdempotencyOutcome.Inserted]];
 *   - a present key whose embedding and metadata are the same is [[IdempotencyOutcome.Unchanged]]
 *     and is not sent;
 *   - a present key whose embedding or metadata differs is [[IdempotencyOutcome.Conflict]], is
 *     reported, and is left exactly as it was.
 *
 * REFUSED VECTORS ARE REPORTED, NEVER DROPPED. A duplicate key inside one batch, a record of the
 * wrong document class, a record whose metadata breaks the compactness contract and a record
 * without an embedding all appear in [[VectorBatchResult.rejected]] with a reason, and
 * `requested == outcomes.total + rejected.size` is enforced by the result's own validator.
 *
 * NO EMBEDDING, NO INDEX ENTRY. A vector without an embedding cannot be indexed, and stage S08
 * produces the embeddings; such a record is REFUSED with its reason rather than written as a
 * placeholder. The dimension of an index is therefore whatever the specification carries and is not
 * invented here (Phase 7 human decision 8).
 *
 * THE SPECIFICATION IS AUDITABLE. The service reports an index's dimension, metric and filterable
 * configuration but holds no provenance, so [[createIndex]] also stores the [[VectorIndexSpec]] as
 * an object and [[describeIndex]] reads it back and cross-checks the service against it. Every
 * stored element therefore carries provenance, including the index itself.
 */
final class S3VectorsStore(
    val vectorBucket: String,
    client: S3VectorsClient,
    objectStore: ObjectStorePort,
    specBucket: String,
    retryPolicy: RetryPolicy = RetryPolicy.default
) extends VectorStorePort
    with ExistingVectorLookup {
  import S3VectorsStore.*

  // The vector bucket becomes StorageError.resource and both buckets name stored objects, so an
  // endpoint or ARN is refused here, once.
  LogicalResourceName.require(vectorBucket, "vectorBucket")
  LogicalResourceName.require(specBucket, "specBucket")

  private val retry = new Retry(retryPolicy)

  def createIndex(spec: VectorIndexSpec): StorageResult[VectorIndexDescription] =
    for {
      valid <- validatedSpec(spec)
      existing <- retry(fetchIndex(valid.indexName))
      outcome <- existing match {
        case Some(found) if agrees(valid, found) => Right(IdempotencyOutcome.Unchanged)
        case Some(found) =>
          Left(
            StorageError.conditionFailed(
              valid.indexName.wire,
              s"an index of this name already has dimension ${found.dimension}, metric " +
                s"${found.distanceMetric} and ${found.nonFilterableKeys.size} non-filterable " +
                s"keys; the specification asks for dimension ${valid.dimension} and metric " +
                s"${valid.distanceMetric.wire}; nothing was changed and no vector was touched"
            )
          )
        case None => retry(create(valid)).map(_ => IdempotencyOutcome.Inserted)
      }
      _ <- storeSpec(valid)
    } yield VectorIndexDescription(
      valid,
      if (outcome == IdempotencyOutcome.Inserted) Some(0L)
      else existing.flatMap(_.vectorCount),
      outcome
    )

  def describeIndex(indexName: VectorIndexName): StorageResult[VectorIndexDescription] =
    if (indexName == null)
      Left(StorageError.invalidRequest(vectorBucket, "the index name is missing"))
    else
      for {
        found <- retry(fetchIndex(indexName)).flatMap {
          case Some(found) => Right(found)
          case None =>
            Left(StorageError.notFound(indexName.wire, "this index does not exist"))
        }
        spec <- loadSpec(indexName)
        _ <-
          if (agrees(spec, found)) Right(())
          else
            Left(
              StorageError.invalidRequest(
                indexName.wire,
                s"the stored specification asks for dimension ${spec.dimension} and metric " +
                  s"${spec.distanceMetric.wire} but the index reports dimension " +
                  s"${found.dimension} and metric ${found.distanceMetric}"
              )
            )
      } yield VectorIndexDescription(spec, found.vectorCount, IdempotencyOutcome.Unchanged)

  def upsert(
      indexName: VectorIndexName,
      vectors: Vector[VectorRecord]
  ): StorageResult[VectorBatchResult] = {
    val batch = Option(vectors).getOrElse(Vector.empty)
    if (indexName == null)
      Left(StorageError.invalidRequest(vectorBucket, "the index name is missing"))
    else if (batch.size > MaxBatchRecords)
      Left(
        StorageError.invalidRequest(
          indexName.wire,
          s"a batch holds at most $MaxBatchRecords vectors, got ${batch.size}"
        )
      )
    else {
      val rejected = mutable.ArrayBuffer.empty[LoadRejection]
      val accepted =
        mutable.ArrayBuffer.empty[(VectorRecord, software.amazon.awssdk.core.document.Document)]
      val seen = mutable.HashSet.empty[String]
      batch.zipWithIndex.foreach { (record, position) =>
        val index = position.toLong
        def refuse(reason: LoadRejectionReason, detail: String): Unit =
          rejected.append(
            LoadRejection(index, Option(record).flatMap(r => Option(r.vectorKey)), reason, detail)
          )
        if (record == null)
          rejected.append(
            LoadRejection(
              index,
              None,
              LoadRejectionReason.ValidationFailure,
              "the vector is missing"
            )
          )
        else if (!seen.add(record.vectorKey))
          refuse(
            LoadRejectionReason.DuplicateKey,
            "the same vector key appears twice in one batch"
          )
        else if (record.indexName != indexName)
          refuse(
            LoadRejectionReason.ValidationFailure,
            s"this vector belongs to index ${record.indexName.wire}, not ${indexName.wire}"
          )
        else if (Option(record.embedding).flatten.isEmpty)
          refuse(
            LoadRejectionReason.ValidationFailure,
            "a vector without an embedding cannot be indexed; stage S08 produces the embeddings"
          )
        else
          VectorMetadataCodec.encode(record) match {
            case Left(error) =>
              refuse(
                if (error.detail.contains("characters")) LoadRejectionReason.Oversize
                else LoadRejectionReason.ValidationFailure,
                error.detail
              )
            case Right(document) => accepted.append(record -> document)
          }
      }
      for {
        stored <- fetchVectors(indexName, accepted.toVector.map((r, _) => r.vectorKey))
        counts <- writeAbsent(indexName, accepted.toVector, stored, rejected)
      } yield VectorBatchResult(indexName, batch.size.toLong, counts, rejected.toVector)
    }
  }

  def lookupExisting(
      indexName: VectorIndexName,
      keys: Vector[String]
  ): StorageResult[Map[String, ExistingVector]] =
    if (indexName == null)
      Left(StorageError.invalidRequest(vectorBucket, "the index name is missing"))
    else
      fetchVectors(indexName, Option(keys).getOrElse(Vector.empty).distinct).map(
        _.map { (key, stored) =>
          val fields = stored.metadata.collect { case o: ujson.Obj => o.value }
          def text(name: String): Option[String] =
            fields.flatMap(_.get(name)).collect { case ujson.Str(s) => s }
          key -> ExistingVector(
            for {
              bucket <- text(VectorMetadataCodec.TextBucketKey)
              objectKey <- text(VectorMetadataCodec.TextKeyKey)
              hash <- text(VectorMetadataCodec.TextHashKey)
            } yield ObjectPointer(bucket, objectKey, hash),
            text(VectorMetadataCodec.EmbeddingModelIdKey),
            stored.embedding.size
          )
        }
      )

  def query(request: VectorQuery): StorageResult[Vector[VectorMatch]] =
    if (request == null) Left(StorageError.invalidRequest(vectorBucket, "the query is missing"))
    else
      Validation
        .validate(request)
        .left
        .map(errors =>
          StorageError.invalidRequest(
            Option(request.indexName).map(_.wire).getOrElse(vectorBucket),
            s"the query violates its contract: ${errors.message}"
          )
        )
        .flatMap(valid =>
          retry(
            AwsFailures
              .guard(valid.indexName.wire, "queryVectors") {
                val builder = QueryVectorsRequest.builder
                  .vectorBucketName(vectorBucket)
                  .indexName(valid.indexName.wire)
                  .topK(Integer.valueOf(valid.topK))
                  .queryVector(vectorDataOf(valid.queryVector))
                  .returnMetadata(java.lang.Boolean.valueOf(valid.includeMetadata))
                  .returnDistance(java.lang.Boolean.TRUE)
                VectorMetadataCodec.encodeFilter(valid.filter).foreach(f => builder.filter(f))
                client.queryVectors(builder.build)
              }
              .flatMap(response =>
                response.vectors.asScala.toVector
                  .foldLeft[StorageResult[Vector[VectorMatch]]](Right(Vector.empty)) {
                    (acc, found) =>
                      acc.flatMap { seen =>
                        val metadata =
                          if (!valid.includeMetadata || found.metadata == null) Right(None)
                          else
                            VectorMetadataCodec
                              .decodeMetadata(valid.indexName.wire, found.metadata)
                              .map(Some.apply)
                        metadata.map(m =>
                          seen :+ VectorMatch(
                            found.key,
                            Option(found.distance).map(_.doubleValue).getOrElse(0.0),
                            m,
                            Option(found.metadata).flatMap(VectorMetadataCodec.decodeTextPointer)
                          )
                        )
                      }
                  }
              )
          )
        )

  // ---- internals --------------------------------------------------------------------------------

  private def validatedSpec(spec: VectorIndexSpec): StorageResult[VectorIndexSpec] =
    if (spec == null)
      Left(StorageError.invalidRequest(vectorBucket, "the specification is missing"))
    else
      Validation
        .validate(spec)
        .left
        .map(errors =>
          StorageError.invalidRequest(
            Option(spec.indexName).map(_.wire).getOrElse(vectorBucket),
            s"the index specification violates its contract: ${errors.message}"
          )
        )
        .flatMap(valid =>
          if (valid.vectorBucket == vectorBucket) Right(valid)
          else
            Left(
              StorageError.invalidRequest(
                valid.indexName.wire,
                s"this store serves the vector bucket named in configuration, not " +
                  s"'${valid.vectorBucket}'"
              )
            )
        )

  private def agrees(spec: VectorIndexSpec, found: FoundIndex): Boolean =
    found.dimension.contains(spec.dimension) &&
      found.distanceMetric.exists(_.equalsIgnoreCase(spec.distanceMetric.wire)) &&
      found.nonFilterableKeys.toSet == VectorMetadataCodec.NonFilterableKeys.toSet

  private def fetchIndex(indexName: VectorIndexName): StorageResult[Option[FoundIndex]] =
    AwsFailures
      .guard(indexName.wire, "getIndex") {
        client.getIndex(
          GetIndexRequest.builder
            .vectorBucketName(vectorBucket)
            .indexName(indexName.wire)
            .build
        )
      } match {
      case Right(response) =>
        val index = response.index
        Right(
          Option(index).map(i =>
            FoundIndex(
              Option(i.dimension).map(_.intValue),
              Option(i.distanceMetricAsString),
              Option(i.metadataConfiguration)
                .map(c => c.nonFilterableMetadataKeys.asScala.toVector)
                .getOrElse(Vector.empty),
              None
            )
          )
        )
      case Left(error) if error.kind == StorageErrorKind.NotFound => Right(None)
      case Left(error) => Left(error)
    }

  private def create(spec: VectorIndexSpec): StorageResult[Unit] =
    AwsFailures.guard(spec.indexName.wire, "createIndex") {
      client.createIndex(
        CreateIndexRequest.builder
          .vectorBucketName(vectorBucket)
          .indexName(spec.indexName.wire)
          .dataType(VectorDataType)
          .dimension(Integer.valueOf(spec.dimension))
          .distanceMetric(metricOf(spec.distanceMetric))
          .metadataConfiguration(
            MetadataConfiguration.builder
              .nonFilterableMetadataKeys(VectorMetadataCodec.NonFilterableKeys.asJava)
              .build
          )
          .build
      )
      ()
    }

  /** Stores the specification, with its provenance, as a content-addressed, idempotent object. */
  private def storeSpec(spec: VectorIndexSpec): StorageResult[Unit] =
    for {
      json <- Json
        .encodePretty(spec)
        .left
        .map(errors =>
          StorageError.invalidRequest(spec.indexName.wire, s"invalid spec: ${errors.message}")
        )
      key <- S3Layout.vectorIndexSpecKey(vectorBucket, spec.indexName.wire)
      content <- ObjectContent
        .utf8(json)
        .left
        .map(reason => StorageError.invalidRequest(spec.indexName.wire, reason))
      written <- objectStore.put(
        ObjectPutRequest(
          ObjectRef(specBucket, key),
          content,
          "application/json",
          spec.provenance,
          ifAbsentOnly = true
        )
      )
      _ <- written.outcome match {
        case IdempotencyOutcome.Conflict => reconcileStoredSpec(spec)
        case _ => Right(())
      }
    } yield ()

  /**
   * A CONFLICT on the specification object is never ignored (Phase 11 finding B1). Different bytes
   * at this bucket-scoped key mean one of two things:
   *   - the stored specification agrees with `spec` in every field except `provenance`. That is a
   *     later run ensuring the same index: the stored object keeps the provenance of the run that
   *     CREATED the index, nothing is written, and the call succeeds;
   *   - any other field differs (dimension, metric, filterable fields, embedding model, bucket or
   *     schema version). The stored specification no longer describes what this call asked for, so
   *     the call fails with CONDITION_FAILED and nothing is overwritten.
   */
  private def reconcileStoredSpec(spec: VectorIndexSpec): StorageResult[Unit] =
    loadSpec(spec.indexName).flatMap { stored =>
      if (stored.copy(provenance = spec.provenance) == spec) Right(())
      else
        Left(
          StorageError.conditionFailed(
            spec.indexName.wire,
            "a different index specification is already stored for this index in this vector " +
              s"bucket (stored: dimension ${stored.dimension}, metric " +
              s"${stored.distanceMetric.wire}, model ${stored.embeddingModelId.getOrElse("(none)")}; " +
              s"asked: dimension ${spec.dimension}, metric ${spec.distanceMetric.wire}, model " +
              s"${spec.embeddingModelId.getOrElse("(none)")}); the stored specification was not " +
              "overwritten"
          )
        )
    }

  /**
   * Reads the specification of `indexName` in THIS store's vector bucket, from the bucket-scoped
   * key of [[S3Layout.vectorIndexSpecKey]], and refuses one that names another bucket.
   */
  private def loadSpec(indexName: VectorIndexName): StorageResult[VectorIndexSpec] =
    for {
      key <- S3Layout.vectorIndexSpecKey(vectorBucket, indexName.wire)
      stored <- objectStore.get(ObjectRef(specBucket, key), None)
      spec <- Json
        .decode[VectorIndexSpec](stored.content.utf8)
        .left
        .map(error =>
          StorageError.invalidRequest(
            indexName.wire,
            s"the stored index specification does not decode: ${error.message}"
          )
        )
      _ <-
        if (spec.vectorBucket == vectorBucket && spec.indexName == indexName) Right(())
        else
          Left(
            StorageError.invalidRequest(
              indexName.wire,
              "the stored index specification names another vector bucket or index"
            )
          )
    } yield spec

  private def fetchVectors(
      indexName: VectorIndexName,
      keys: Vector[String]
  ): StorageResult[Map[String, StoredVector]] =
    // GetVectors accepts at most MaxGetKeys keys per call (AWS S3 Vectors limits page), so the
    // lookup is cut into chunks, each retried on its own.
    keys.grouped(MaxGetKeys).foldLeft[StorageResult[Map[String, StoredVector]]](Right(Map.empty)) {
      (acc, chunk) => acc.flatMap(done => retry(fetchChunk(indexName, chunk)).map(done ++ _))
    }

  private def fetchChunk(
      indexName: VectorIndexName,
      keys: Vector[String]
  ): StorageResult[Map[String, StoredVector]] =
    AwsFailures
      .guard(indexName.wire, "getVectors") {
        client.getVectors(
          GetVectorsRequest.builder
            .vectorBucketName(vectorBucket)
            .indexName(indexName.wire)
            .keys(keys.asJava)
            .returnData(java.lang.Boolean.TRUE)
            .returnMetadata(java.lang.Boolean.TRUE)
            .build
        )
      }
      .map(response =>
        response.vectors.asScala.toVector.map { found =>
          found.key -> StoredVector(
            Option(found.data)
              .map(d => d.float32.asScala.toVector.map(_.floatValue))
              .getOrElse(Vector.empty),
            VectorMetadataCodec.documentToJson(found.metadata)
          )
        }.toMap
      )

  private def writeAbsent(
      indexName: VectorIndexName,
      accepted: Vector[(VectorRecord, software.amazon.awssdk.core.document.Document)],
      stored: Map[String, StoredVector],
      rejected: mutable.ArrayBuffer[LoadRejection]
  ): StorageResult[IdempotencyCounts] = {
    var unchanged = 0L
    var conflict = 0L
    val toWrite =
      mutable.ArrayBuffer.empty[(VectorRecord, software.amazon.awssdk.core.document.Document)]
    accepted.zipWithIndex.foreach { case ((record, document), position) =>
      stored.get(record.vectorKey) match {
        case None => toWrite.append(record -> document)
        case Some(existing) =>
          val sameEmbedding = embeddingOf(record).corresponds(existing.embedding)((a, b) => a == b)
          val sameMetadata =
            existing.metadata.contains(
              VectorMetadataCodec
                .documentToJson(document)
                .getOrElse(
                  ujson.Null
                )
            )
          if (sameEmbedding && sameMetadata) unchanged += 1L
          else {
            val _ = position
            conflict += 1L
          }
      }
    }
    // A CONFLICT IS COUNTED ONCE, AS AN OUTCOME. The result's validator requires
    // `outcomes.total + rejected.size == requested`, so a vector cannot appear in both places. A
    // conflict is a classified outcome with its own enum value, so it is counted in
    // `outcomes.conflict`; `rejected` holds the vectors refused BEFORE any comparison with the
    // store (a duplicate key, the wrong index, a missing embedding, metadata that breaks the
    // compactness contract). Nothing is dropped silently either way.
    val _ = rejected
    if (toWrite.isEmpty) Right(IdempotencyCounts(0L, unchanged, conflict))
    else
      // PutVectors accepts at most MaxPutVectors vectors per call, so the write is cut into
      // chunks, each retried on its own. A key is in exactly one chunk, so nothing is sent twice.
      toWrite.toVector
        .grouped(MaxPutVectors)
        .foldLeft[StorageResult[Unit]](Right(())) { (acc, chunk) =>
          acc.flatMap(_ => retry(putChunk(indexName, chunk)))
        }
        .map(_ => IdempotencyCounts(toWrite.size.toLong, unchanged, conflict))
  }

  private def putChunk(
      indexName: VectorIndexName,
      chunk: Vector[(VectorRecord, software.amazon.awssdk.core.document.Document)]
  ): StorageResult[Unit] =
    AwsFailures.guard(indexName.wire, "putVectors") {
      client.putVectors(
        PutVectorsRequest.builder
          .vectorBucketName(vectorBucket)
          .indexName(indexName.wire)
          .vectors(
            chunk.map { (record, document) =>
              PutInputVector.builder
                .key(record.vectorKey)
                .data(vectorDataOf(embeddingOf(record).map(_.toDouble)))
                .metadata(document)
                .build
            }.asJava
          )
          .build
      )
      ()
    }

  private def embeddingOf(record: VectorRecord): Vector[Float] =
    Option(record.embedding).flatten.getOrElse(Vector.empty).map(_.toFloat)

  private def vectorDataOf(values: Vector[Double]): VectorData =
    VectorData.fromFloat32(values.map(v => java.lang.Float.valueOf(v.toFloat)).asJava)
}

object S3VectorsStore {

  /** The `float32` data type every ScholarChain index uses. */
  val VectorDataType = "float32"

  /**
   * Largest batch one upsert accepts. It equals the core contract [[VectorRecord.MaxBatchRecords]]
   * (500), which is also the PutVectors limit below, so one upsert is one PutVectors call.
   */
  val MaxBatchRecords: Int = VectorRecord.MaxBatchRecords

  /**
   * AWS S3 Vectors limits
   * (docs.aws.amazon.com/AmazonS3/latest/userguide/s3-vectors-limitations.html, read by the
   * orchestrator's web agent on 2026-11-17, not re-read here): GetVectors takes at most 100 keys
   * per call and PutVectors at most 500 vectors per call. The documentation does NOT state what
   * PutVectors does with an existing key, so this adapter never relies on an overwrite: a present
   * key is compared first and is never sent again.
   */
  val MaxGetKeys: Int = 100
  val MaxPutVectors: Int = 500

  /** The metric name the service expects for a core [[DistanceMetric]]. */
  private[storage] def metricOf(metric: DistanceMetric): String = metric match {
    case DistanceMetric.Cosine => "cosine"
    case DistanceMetric.Euclidean => "euclidean"
  }

  /** What the service reported about one index. */
  private[vectors] final case class FoundIndex(
      dimension: Option[Int],
      distanceMetric: Option[String],
      nonFilterableKeys: Vector[String],
      vectorCount: Option[Long]
  )

  /** One stored vector, as the comparison for idempotency needs it. */
  private[vectors] final case class StoredVector(
      embedding: Vector[Float],
      metadata: Option[ujson.Value]
  )
}
