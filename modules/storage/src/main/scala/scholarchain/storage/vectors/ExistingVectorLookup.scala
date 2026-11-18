package scholarchain.storage.vectors

import scholarchain.core.model.{ObjectPointer, VectorIndexName}
import scholarchain.core.ports.StorageResult

/**
 * What a stored vector says about itself, for the crash-recovery check of the embedding processor.
 * It holds no embedding bits and no run identifier: the recovery check must not depend on either.
 *
 * @param textPointer
 *   the pointer to the text the vector was made from, when all three pointer keys are stored
 * @param embeddingModelId
 *   the model label stored with the vector
 * @param dimension
 *   the number of components of the stored embedding
 */
final case class ExistingVector(
    textPointer: Option[ObjectPointer],
    embeddingModelId: Option[String],
    dimension: Int
)

/**
 * A READ-ONLY capability of a vector adapter, local to the storage module. It is NOT a port: core's
 * [[scholarchain.core.ports.VectorStorePort]] has no read by key and core was not changed. A vector
 * store that offers it is found by [[scholarchain.storage.embedding.ModelVectorTargets.lookup]];
 * one that does not simply gets no crash recovery.
 */
trait ExistingVectorLookup {

  /**
   * The vectors that exist under `keys` in `indexName`; an absent key is absent from the map. An
   * implementation splits the keys into calls that respect the service limit.
   */
  def lookupExisting(
      indexName: VectorIndexName,
      keys: Vector[String]
  ): StorageResult[Map[String, ExistingVector]]
}
