package scholarchain.storage.embedding

import scala.collection.mutable

import scholarchain.core.model.{EmbeddingModelVersion, Provenance, VectorIndexName, VectorIndexSpec}
import scholarchain.core.ports.{StorageResult, VectorIndexDescription, VectorStorePort}

/**
 * Where the vectors of one embedding model live (human decision 18).
 *
 * RE-EMBEDDING NEVER OVERWRITES. The vector port refuses to replace a vector whose embedding
 * differs (it reports a CONFLICT), and core was not changed. So the vectors of a new model version
 * go to a NEW, model-versioned namespace and the old vectors stay as they were. The five index
 * names are a closed core enum ([[VectorIndexName]]), so the version cannot be added to the index
 * NAME without a core change. This class puts it in the LOGICAL VECTOR BUCKET name instead:
 *   - the baseline model label uses `baseBucket` unchanged (the bucket of configuration);
 *   - any other model label uses `<baseBucket>-<label>`, the label lower-cased with `.` kept.
 *
 * OPEN ITEM, NOT DECIDED HERE. A real vector bucket per model version is an infrastructure item
 * (infra-engineer, Terraform), and a model label inside the index name would be a core change
 * (domain-engineer). Either closes decision 18 for the cloud phase; the local fakes need neither.
 *
 * @param storeFor
 *   builds the vector store for a logical vector-bucket name
 */
final class ModelVectorTargets(
    baseBucket: String,
    baselineModelLabel: String,
    storeFor: String => VectorStorePort
) {
  private val stores = mutable.LinkedHashMap.empty[String, VectorStorePort]

  /** The logical vector bucket of a model label. */
  def bucketFor(modelLabel: String): String =
    if (modelLabel == baselineModelLabel) baseBucket
    else s"$baseBucket-${ModelVectorTargets.slug(modelLabel)}"

  /** The store of a model label; built once and reused. */
  def store(modelLabel: String): VectorStorePort = synchronized {
    stores.getOrElseUpdate(modelLabel, storeFor(bucketFor(modelLabel)))
  }

  /**
   * The read-by-key capability of a model's store, when the store has one (crash recovery). A store
   * without it (a test double) gets no recovery and behaves as before.
   */
  def lookup(modelLabel: String): Option[scholarchain.storage.vectors.ExistingVectorLookup] =
    store(modelLabel) match {
      case l: scholarchain.storage.vectors.ExistingVectorLookup => Some(l)
      case _ => None
    }

  /** Model labels a store was opened for, in first-use order. */
  def modelLabels: Vector[String] = synchronized(stores.keys.toVector)

  /**
   * Creates the model's index of every name (an existing identical index is UNCHANGED). The
   * dimension and metric are the model's, so an index and its model cannot disagree. An index that
   * stays empty, such as `topic-institution-summary-v1` (decision 5b), is created and reports 0.
   */
  def ensureIndexes(
      model: EmbeddingModelVersion,
      provenance: Provenance,
      indexes: Vector[VectorIndexName] = VectorIndexName.values.toVector
  ): StorageResult[Vector[VectorIndexDescription]] = {
    val target = store(model.label)
    indexes.foldLeft[StorageResult[Vector[VectorIndexDescription]]](Right(Vector.empty)) {
      (acc, index) =>
        acc.flatMap { done =>
          target
            .createIndex(
              VectorIndexSpec(
                VectorIndexSpec.family.current,
                index,
                target.vectorBucket,
                model.dimension,
                model.distanceMetric,
                index.filterFields,
                Some(model.label),
                provenance
              )
            )
            .map(done :+ _)
        }
    }
  }
}

object ModelVectorTargets {

  private val CaseSuffix = "-u[0-9a-f]+$".r

  /**
   * A label as a logical-name fragment: lower case, only `[a-z0-9._-]`, and INJECTIVE over the core
   * label alphabet `[A-Za-z0-9][A-Za-z0-9._-]{0,63}`. A label with no upper-case letter keeps its
   * readable lower-case form. A label with upper-case letters gets the suffix `-u<hex>`, the hex of
   * the bit mask of its upper-case positions, so `V2` and `v2` differ. A lower-case label that
   * already ends like such a suffix gets `-u0`, so it cannot collide with a cased label.
   */
  def slug(label: String): String = {
    val lower = label
      .toLowerCase(java.util.Locale.ROOT)
      .map(c => if (c.isLetterOrDigit && c < 128 || c == '.' || c == '-' || c == '_') c else '-')
    val mask = label.zipWithIndex.foldLeft(BigInt(0)) { case (m, (c, i)) =>
      if (c.isUpper) m.setBit(i) else m
    }
    if (mask != 0) s"$lower-u${mask.toString(16)}"
    else if (CaseSuffix.findFirstIn(lower).isDefined) s"$lower-u0"
    else lower
  }
}
