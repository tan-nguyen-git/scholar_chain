package scholarchain.core.ports

import scholarchain.core.model.{
  IdempotencyOutcome,
  VectorBatchResult,
  VectorIndexName,
  VectorIndexSpec,
  VectorMatch,
  VectorQuery,
  VectorRecord
}
import scholarchain.core.validation.Validator
import scholarchain.core.validation.Rules.*

/**
 * An index as the store reports it.
 *
 * @param vectorCount
 *   number of vectors in the index, when the store reports it
 * @param outcome
 *   [[IdempotencyOutcome.Inserted]] when this call created the index,
 *   [[IdempotencyOutcome.Unchanged]] when an identical index already existed
 */
final case class VectorIndexDescription(
    spec: VectorIndexSpec,
    vectorCount: Option[Long],
    outcome: IdempotencyOutcome
)

object VectorIndexDescription {
  given Validator[VectorIndexDescription] = Validator.instance { d =>
    nested(d.spec, "spec") ++ present(d.vectorCount, "vectorCount") ++
      Option(d.vectorCount).flatten.toVector.flatMap(c => nonNegative(c, "vectorCount")) ++
      present(d.outcome, "outcome")
  }
}

/**
 * The durable semantic retrieval tier: vector indexes under one logical vector bucket.
 *
 * WHAT IT IS NOT. It does not hold text ([[VectorRecord.textPointer]] points at the object store),
 * and it is not a source of exact facts: collaboration counts, edge weights, communities, path hops
 * and bridge scores come from the graph store, the operational tables or the Spark outputs, never
 * from similarity (spec, "S3 Vectors design").
 *
 * IDEMPOTENCY. `upsert` keys on [[VectorRecord.vectorKey]], which is the summary's document id, so
 * loading the same batch twice yields [[IdempotencyOutcome.Unchanged]] for every vector. A key
 * present with a different embedding or different metadata is a [[IdempotencyOutcome.Conflict]] and
 * is reported in the result, not overwritten.
 *
 * REFUSED VECTORS ARE REPORTED. Every vector a batch does not write appears in
 * [[VectorBatchResult.rejected]] with its reason. Dropping a vector silently is a contract
 * violation, and `requested == outcomes.total + rejected.size` is enforced by the result's
 * validator.
 *
 * RETRIES. An adapter retries only errors whose [[StorageErrorKind.retryable]] is true, and each
 * retry is the same idempotent upsert, so a retried batch cannot double-write.
 *
 * BATCHES. At most [[VectorRecord.MaxBatchRecords]] vectors per call; a larger batch is an
 * [[StorageError.InvalidRequest]]. That bound is a core contract, not a transcribed service limit:
 * the current S3 Vectors limits belong in storage-engineer's report, and a smaller service limit is
 * enforced there.
 */
trait VectorStorePort {

  /** The logical vector bucket from configuration (`s3Vectors.vectorBucket`). */
  def vectorBucket: String

  /**
   * Creates the index when it is absent, and reports the existing one when it is already there with
   * the same specification. An index of that name with a DIFFERENT dimension, metric or filterable
   * fields is a [[StorageError.ConditionFailed]]: nothing is changed and no vector is touched.
   */
  def createIndex(spec: VectorIndexSpec): StorageResult[VectorIndexDescription]

  /** Describes one index; [[StorageError.NotFound]] when it does not exist. */
  def describeIndex(indexName: VectorIndexName): StorageResult[VectorIndexDescription]

  /** Upserts one bounded batch of vectors into one index. */
  def upsert(
      indexName: VectorIndexName,
      vectors: Vector[VectorRecord]
  ): StorageResult[VectorBatchResult]

  /** Runs one similarity query with its metadata filter. */
  def query(request: VectorQuery): StorageResult[Vector[VectorMatch]]
}
