package scholarchain.storage.embedding

import scala.collection.mutable

import scholarchain.core.model.{EmbeddingIdentity, IdempotencyOutcome, ObjectPointer, Provenance}
import scholarchain.core.ports.{
  ObjectContent,
  ObjectPutRequest,
  ObjectRef,
  ObjectStorePort,
  StorageError,
  StorageErrorKind,
  StorageResult
}

/**
 * What the loader knows about which text each vector key was embedded from, and under which model.
 *
 * WHY IT EXISTS. [[scholarchain.core.ports.VectorStorePort]] has no read by key, so the rule
 * [[EmbeddingIdentity.decide]] (insert, skip, re-embed, conflict) has nothing to compare with. The
 * registry is that memory. A vector is registered AFTER it is written, so a crash between the two
 * only makes the next run write the same vector again (an UNCHANGED upsert), never skip a vector
 * that is not there.
 *
 * THE KEY RULE HOLDS ACROSS MODELS. A key refers to one text hash for ever: [[record]] refuses (as
 * CONFLICT) a different text hash under a key that any model label already holds.
 */
trait EmbeddingIdentityRegistry {

  /** The identity of `vectorKey` under exactly this model label, if any. */
  def lookup(vectorKey: String, modelLabel: String): StorageResult[Option[EmbeddingIdentity]]

  /** The identity of `vectorKey` under any model label, if any. */
  def lookupAny(vectorKey: String): StorageResult[Option[EmbeddingIdentity]]

  /**
   * Registers an identity: INSERTED when new, UNCHANGED when identical, CONFLICT when the key
   * already holds a different text hash. A conflict changes nothing.
   */
  def record(identity: EmbeddingIdentity, provenance: Provenance): StorageResult[IdempotencyOutcome]

  /** The decision input for an incoming identity: its own model's entry, else any model's. */
  final def existingFor(incoming: EmbeddingIdentity): StorageResult[Option[EmbeddingIdentity]] =
    lookup(incoming.vectorKey, incoming.embeddingModelId).flatMap {
      case some @ Some(_) => Right(some)
      case None => lookupAny(incoming.vectorKey)
    }
}

/** A registry in memory, for the local run and for tests. */
final class InMemoryEmbeddingIdentityRegistry extends EmbeddingIdentityRegistry {
  private val byKeyAndModel = mutable.LinkedHashMap.empty[(String, String), EmbeddingIdentity]

  def lookup(vectorKey: String, modelLabel: String): StorageResult[Option[EmbeddingIdentity]] =
    synchronized(Right(byKeyAndModel.get((vectorKey, modelLabel))))

  def lookupAny(vectorKey: String): StorageResult[Option[EmbeddingIdentity]] =
    synchronized(Right(byKeyAndModel.collectFirst { case ((k, _), v) if k == vectorKey => v }))

  def record(
      identity: EmbeddingIdentity,
      provenance: Provenance
  ): StorageResult[IdempotencyOutcome] = synchronized {
    val any = byKeyAndModel.collectFirst { case ((k, _), v) if k == identity.vectorKey => v }
    if (any.exists(_.contentHash != identity.contentHash)) Right(IdempotencyOutcome.Conflict)
    else if (byKeyAndModel.contains((identity.vectorKey, identity.embeddingModelId)))
      Right(IdempotencyOutcome.Unchanged)
    else {
      byKeyAndModel.update((identity.vectorKey, identity.embeddingModelId), identity)
      Right(IdempotencyOutcome.Inserted)
    }
  }

  def size: Int = synchronized(byKeyAndModel.size)
}

/**
 * A durable registry in ordinary object storage: one small object per (model label, vector key) at
 * `embedding-identity/v1/<model label>/<key>.json`, written `ifAbsentOnly`. It carries the
 * provenance of the run that wrote the vector. `knownModelLabels` names the labels [[lookupAny]]
 * searches; a label first used later is added by [[record]].
 *
 * COST NOTE. This is one extra small object per vector. It is counted in the ingestion report's
 * object counts (`identityObjects`).
 */
final class ObjectStoreEmbeddingIdentityRegistry(
    objects: ObjectStorePort,
    bucket: String,
    knownModelLabels: Vector[String]
) extends EmbeddingIdentityRegistry {
  private val labels = mutable.LinkedHashSet.from(knownModelLabels)

  private def keyOf(vectorKey: String, modelLabel: String): String =
    s"embedding-identity/v1/$modelLabel/${vectorKey.replace(':', '-')}.json"

  private def ref(vectorKey: String, modelLabel: String): StorageResult[ObjectRef] = {
    val key = keyOf(vectorKey, modelLabel)
    if (ObjectPointer.isValidKey(key)) Right(ObjectRef(bucket, key))
    else
      Left(StorageError.invalidRequest("embedding-identity", "the identity key is not a valid key"))
  }

  def lookup(vectorKey: String, modelLabel: String): StorageResult[Option[EmbeddingIdentity]] =
    ref(vectorKey, modelLabel).flatMap { r =>
      objects.get(r, None) match {
        case Left(e) if e.kind == StorageErrorKind.NotFound => Right(None)
        case Left(e) => Left(e)
        case Right(stored) =>
          try {
            val json = ujson.read(stored.content.utf8)
            Right(
              Some(
                EmbeddingIdentity(
                  json("vectorKey").str,
                  json("contentHash").str,
                  json("embeddingModelId").str
                )
              )
            )
          } catch {
            case _: Exception =>
              Left(
                StorageError.invalidRequest(
                  "embedding-identity",
                  "a stored identity object does not decode"
                )
              )
          }
      }
    }

  def lookupAny(vectorKey: String): StorageResult[Option[EmbeddingIdentity]] =
    synchronized(labels.toVector).foldLeft[StorageResult[Option[EmbeddingIdentity]]](Right(None)) {
      (acc, label) =>
        acc.flatMap {
          case found @ Some(_) => Right(found)
          case None => lookup(vectorKey, label)
        }
    }

  def record(
      identity: EmbeddingIdentity,
      provenance: Provenance
  ): StorageResult[IdempotencyOutcome] =
    for {
      any <- lookupAny(identity.vectorKey)
      outcome <-
        if (any.exists(_.contentHash != identity.contentHash))
          Right(IdempotencyOutcome.Conflict)
        else
          for {
            r <- ref(identity.vectorKey, identity.embeddingModelId)
            body = ujson.Obj(
              "vectorKey" -> identity.vectorKey,
              "contentHash" -> identity.contentHash,
              "embeddingModelId" -> identity.embeddingModelId
            )
            content <- ObjectContent
              .utf8(ujson.write(body))
              .left
              .map(StorageError.invalidRequest("embedding-identity", _))
            written <- objects.put(
              ObjectPutRequest(r, content, "application/json", provenance, ifAbsentOnly = true)
            )
          } yield {
            synchronized(labels += identity.embeddingModelId)
            written.outcome
          }
    } yield outcome
}
