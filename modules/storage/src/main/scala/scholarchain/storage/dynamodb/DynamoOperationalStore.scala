package scholarchain.storage.dynamodb

import scala.jdk.CollectionConverters.*

import scholarchain.core.ids.IdKind
import scholarchain.core.model.{
  ArtifactRegistry,
  EntityLinkCache,
  EvidenceBundle,
  EvidenceIndex,
  IdempotencyOutcome,
  IdempotencyRecord,
  KeySpec,
  LinkKind,
  ObjectPointer,
  OperationalTable,
  Provenance,
  QueryJob,
  QuerySession,
  RunLedger
}
import scholarchain.core.ports.*
import scholarchain.core.validation.Validation
import scholarchain.storage.{AwsFailures, CompositeKey, LogicalResourceName, Retry, RetryPolicy}
import software.amazon.awssdk.services.dynamodb.DynamoDbClient
import software.amazon.awssdk.services.dynamodb.model.{
  AttributeValue,
  GetItemRequest,
  PutItemRequest,
  QueryRequest
}
import upickle.default.ReadWriter

/**
 * One operational key-value table over the AWS SDK v2 synchronous `DynamoDbClient`, with
 * hand-written `AttributeValue` maps and explicit conditional writes (Phase 7 human decision 1; the
 * enhanced bean mapper is deliberately not used).
 *
 * EVERY WRITE IS CONDITIONAL, AND A REFUSED WRITE IS AN OUTCOME, NOT A SURPRISE.
 *   - `IfAbsent` sends `attribute_not_exists(pk)`. When the item is already there, the adapter
 *     reads it and answers [[IdempotencyOutcome.Unchanged]] if the stored content equals what was
 *     offered and [[IdempotencyOutcome.Conflict]] if it differs. Nothing is overwritten either way.
 *   - `IfRevisionMatches(r)` sends `revision = :expected`, and the offered item must carry revision
 *     `r + 1`; anything else is an invalid request, because a lost update would otherwise be
 *     indistinguishable from an ordered one. A refusal is classified exactly as above.
 *   - An immutable table ([[OperationalTable.revisioned]] false) accepts only `IfAbsent`.
 *
 * THERE IS NO DELETE. The port offers none and this class implements none. Items leave a table only
 * through the table's own time-to-live, which exists for the five disposable or rebuildable tables
 * and is refused on the three audit tables ([[DynamoItems.TimeToLiveAttribute]]).
 *
 * READS ARE BOUNDED AND STRONGLY CONSISTENT. A point read sets `consistentRead`, so a read after a
 * conditional write cannot see a stale item and report the wrong outcome; a partition read is
 * bounded by [[OperationalStorePort.MaxQueryLimit]].
 */
abstract class DynamoOperationalStore[A](
    val tableName: String,
    client: DynamoDbClient,
    retryPolicy: RetryPolicy = RetryPolicy.default
)(using codec: ReadWriter[A])
    extends OperationalStorePort[A] {

  // The table name becomes StorageError.resource, so an endpoint or ARN is refused here, once,
  // for every operational store built on this class.
  LogicalResourceName.require(tableName, "tableName")

  private val retry = new Retry(retryPolicy)

  final def tableKeyDesign: KeySpec = DynamoItems.designOf(table)

  /** The revision the record carries; 1 for a table whose items are immutable. */
  protected def revisionOf(item: A): Long

  /** The provenance the record carries; never synthesized and never stripped. */
  protected def provenanceOf(item: A): Provenance

  final def keyOf(item: A): StorageResult[ItemKey] =
    if (item == null) Left(StorageError.invalidRequest(tableName, "the item is missing"))
    else DynamoItems.keyOf(tableName, table, item)

  /** An item key from raw identity values, for the typed lookups of each table. */
  protected final def keyFrom(
      partitionParts: Vector[String],
      sortParts: Vector[String]
  ): StorageResult[ItemKey] =
    for {
      partition <- CompositeKey.join(tableName, partitionParts)
      sort <-
        if (sortParts.isEmpty) Right(None)
        else CompositeKey.join(tableName, sortParts).map(Some.apply)
    } yield ItemKey(partition, sort)

  /**
   * A stored item is returned only when it decodes into a record that passes its core validator,
   * sits under the key derived from that record and requested by the read, and carries the
   * time-to-live its record declares ([[DynamoItems.verifiedRecordOf]]). Anything else is an
   * invalid-request error, never a half-read record.
   */
  final def get(itemKey: ItemKey): StorageResult[Option[A]] =
    validatedKey(itemKey).flatMap(key =>
      retry(readItem(key)).flatMap {
        case None => Right(None)
        case Some(item) =>
          DynamoItems
            .verifiedRecordOf[A](tableName, table, item, key.partitionValue, Some(key.sortValue))
            .map(Some.apply)
      }
    )

  final def write(item: A, condition: WriteCondition): StorageResult[WriteResult] =
    for {
      _ <- validatedItem(item)
      _ <- allowedCondition(condition)
      revision <- expectedRevision(item, condition)
      key <- keyOf(item)
      attributes <- DynamoItems.itemOf(tableName, table, item, revision, provenanceOf(item))
      _ <- permittedUpdate(key, item, condition)
      result <- retry(conditionalPut(key, attributes, condition, revision))
    } yield result

  /**
   * What an update of the stored `previous` to the offered `next` may not change, as core states it
   * for the record; empty when the update is permitted. The default permits every update that the
   * revision condition orders. A store whose record has a transition contract overrides it.
   */
  protected def updateErrors(
      previous: A,
      next: A
  ): Vector[scholarchain.core.validation.ValidationError] = Vector.empty

  /** True when [[updateErrors]] is overridden, so an update reads the stored item first. */
  protected def checksUpdates: Boolean = false

  /**
   * Refuses an `IfRevisionMatches(expected)` update that core's transition contract forbids, before
   * any write. The stored item is read; when it is at `expected`, `next` must pass [[updateErrors]]
   * against it. When it is absent or at another revision, the conditional put itself decides
   * (CONFLICT, UNCHANGED, or the condition failure), exactly as for every other store. Between this
   * read and the put, another writer can only move the revision, which makes the put's condition
   * fail, so a forbidden transition can never be written.
   */
  private def permittedUpdate(
      key: ItemKey,
      next: A,
      condition: WriteCondition
  ): StorageResult[Unit] = condition match {
    case WriteCondition.IfRevisionMatches(expected) if checksUpdates =>
      get(key).flatMap {
        case Some(previous) if revisionOf(previous) == expected =>
          val errors = updateErrors(previous, next)
          if (errors.isEmpty) Right(())
          else
            Left(
              StorageError.invalidRequest(
                tableName,
                "the update is not a permitted transition of the stored item: " +
                  scholarchain.core.validation.ValidationErrors(errors).message
              )
            )
        case _ => Right(())
      }
    case _ => Right(())
  }

  /** A typed lookup's identifier, checked against core's stable-identifier grammar. */
  protected final def requireId(
      kind: scholarchain.core.ids.IdKind,
      value: String,
      field: String
  ): StorageResult[String] =
    if (kind.isValid(value)) Right(value)
    else
      Left(
        StorageError.invalidRequest(
          tableName,
          s"$field is not a well-formed ${kind.label}"
        )
      )

  final def queryPartition(
      partitionValue: String,
      sortValuePrefix: Option[String],
      limit: Int
  ): StorageResult[Vector[A]] =
    if (partitionValue == null || partitionValue.trim.isEmpty)
      Left(StorageError.invalidRequest(tableName, "the partition value is blank"))
    else if (limit < 1 || limit > OperationalStorePort.MaxQueryLimit)
      Left(
        StorageError.invalidRequest(
          tableName,
          s"limit must be in [1, ${OperationalStorePort.MaxQueryLimit}], got $limit"
        )
      )
    else if (sortValuePrefix.isDefined && !tableKeyDesign.hasSortKey)
      Left(
        StorageError.invalidRequest(
          tableName,
          s"${table.wire} has no sort key, so no sort-value prefix can be given"
        )
      )
    else
      retry {
        val prefix = sortValuePrefix.filter(_.nonEmpty)
        val values =
          Map(":pk" -> AttributeValue.fromS(partitionValue)) ++
            prefix.map(p => ":sk" -> AttributeValue.fromS(p))
        val keyCondition =
          s"${DynamoItems.PartitionKeyAttribute} = :pk" +
            prefix.fold("")(_ => s" AND begins_with(${DynamoItems.SortKeyAttribute}, :sk)")
        AwsFailures
          .guard(tableName, "query") {
            client.query(
              QueryRequest.builder
                .tableName(tableName)
                .keyConditionExpression(keyCondition)
                .expressionAttributeValues(values.asJava)
                .limit(Integer.valueOf(limit))
                .consistentRead(java.lang.Boolean.TRUE)
                .scanIndexForward(java.lang.Boolean.TRUE)
                .build
            )
          }
          .flatMap(response =>
            response.items.asScala.toVector
              .foldLeft[StorageResult[Vector[A]]](Right(Vector.empty))((acc, item) =>
                acc.flatMap(seen =>
                  DynamoItems
                    .verifiedRecordOf[A](tableName, table, item.asScala.toMap, partitionValue, None)
                    .map(seen :+ _)
                )
              )
          )
      }

  // ---- internals --------------------------------------------------------------------------------

  private def validatedKey(itemKey: ItemKey): StorageResult[ItemKey] =
    if (itemKey == null) Left(StorageError.invalidRequest(tableName, "the item key is missing"))
    else
      Validation
        .validate(itemKey)
        .left
        .map(errors => StorageError.invalidRequest(tableName, errors.message))
        .flatMap(key =>
          if (key.sortValue.isDefined == tableKeyDesign.hasSortKey) Right(key)
          else
            Left(
              StorageError.invalidRequest(
                tableName,
                s"${table.wire} ${if (tableKeyDesign.hasSortKey) "needs" else "has no"} sort key"
              )
            )
        )

  private def validatedItem(item: A): StorageResult[A] =
    if (item == null) Left(StorageError.invalidRequest(tableName, "the item is missing"))
    else Right(item)

  private def allowedCondition(condition: WriteCondition): StorageResult[Unit] =
    condition match {
      case null => Left(StorageError.invalidRequest(tableName, "the write condition is missing"))
      case WriteCondition.IfAbsent => Right(())
      case WriteCondition.IfRevisionMatches(_) if table.revisioned => Right(())
      case WriteCondition.IfRevisionMatches(_) =>
        Left(
          StorageError.invalidRequest(
            tableName,
            s"${table.wire} holds immutable items, so put-if-absent is the only write"
          )
        )
    }

  /** The revision the offered item must carry under this condition. */
  private def expectedRevision(item: A, condition: WriteCondition): StorageResult[Long] = {
    val offered = if (table.revisioned) revisionOf(item) else 1L
    condition match {
      case WriteCondition.IfAbsent if !table.revisioned => Right(1L)
      case WriteCondition.IfAbsent if offered == 1L => Right(1L)
      case WriteCondition.IfAbsent =>
        Left(
          StorageError.invalidRequest(
            tableName,
            s"a first write of ${table.wire} carries revision 1, got $offered"
          )
        )
      case WriteCondition.IfRevisionMatches(expected) if offered == expected + 1L => Right(offered)
      case WriteCondition.IfRevisionMatches(expected) =>
        Left(
          StorageError.invalidRequest(
            tableName,
            s"a write conditional on revision $expected carries revision ${expected + 1L}, " +
              s"got $offered"
          )
        )
    }
  }

  private def readItem(key: ItemKey): StorageResult[Option[Map[String, AttributeValue]]] =
    AwsFailures
      .guard(tableName, "getItem") {
        client.getItem(
          GetItemRequest.builder
            .tableName(tableName)
            .key(DynamoItems.keyAttributes(key).asJava)
            .consistentRead(java.lang.Boolean.TRUE)
            .build
        )
      }
      .map(response =>
        if (response.hasItem && !response.item.isEmpty) Some(response.item.asScala.toMap) else None
      )

  private def conditionalPut(
      key: ItemKey,
      attributes: Map[String, AttributeValue],
      condition: WriteCondition,
      revision: Long
  ): StorageResult[WriteResult] = {
    val (expression, values) = condition match {
      case WriteCondition.IfAbsent =>
        (
          s"attribute_not_exists(${DynamoItems.PartitionKeyAttribute})",
          Map.empty[
            String,
            AttributeValue
          ]
        )
      case WriteCondition.IfRevisionMatches(expected) =>
        (
          s"${DynamoItems.RevisionAttribute} = :expected",
          Map(":expected" -> AttributeValue.fromN(expected.toString))
        )
    }
    val attempt = AwsFailures.guard(tableName, "putItem") {
      val builder = PutItemRequest.builder
        .tableName(tableName)
        .item(attributes.asJava)
        .conditionExpression(expression)
      if (values.nonEmpty) {
        val _ = builder.expressionAttributeValues(values.asJava)
      }
      client.putItem(builder.build)
      ()
    }
    attempt match {
      case Right(_) => Right(WriteResult(key, IdempotencyOutcome.Inserted, revision))
      case Left(error) if error.kind == StorageErrorKind.ConditionFailed =>
        readItem(key).flatMap {
          case None => Left(error)
          case Some(stored) =>
            val offeredHash = DynamoItems.contentHashOf(attributes)
            val storedHash = DynamoItems.contentHashOf(stored)
            val outcome =
              if (offeredHash.nonEmpty && offeredHash == storedHash) IdempotencyOutcome.Unchanged
              else IdempotencyOutcome.Conflict
            Right(WriteResult(key, outcome, DynamoItems.revisionOf(stored)))
        }
      case Left(error) => Left(error)
    }
  }
}

/** The run ledger: one item per (run, stage), revisioned, no time-to-live. */
final class DynamoRunLedgerStore(
    tableName: String,
    client: DynamoDbClient,
    retryPolicy: RetryPolicy = RetryPolicy.default
) extends DynamoOperationalStore[RunLedger](tableName, client, retryPolicy)
    with RunLedgerStore {
  protected def revisionOf(item: RunLedger): Long = item.revision
  protected def provenanceOf(item: RunLedger): Provenance = item.provenance

  def stagesOfRun(runId: String, limit: Int): StorageResult[Vector[RunLedger]] =
    queryPartition(runId, None, limit)

  def stage(runId: String, stageId: String): StorageResult[Option[RunLedger]] =
    keyFrom(Vector(runId), Vector(stageId)).flatMap(get)
}

/** The entity-link cache: one immutable item per (link kind, source record, policy version). */
final class DynamoEntityLinkCacheStore(
    tableName: String,
    client: DynamoDbClient,
    retryPolicy: RetryPolicy = RetryPolicy.default
) extends DynamoOperationalStore[EntityLinkCache](tableName, client, retryPolicy)
    with EntityLinkCacheStore {
  protected def revisionOf(item: EntityLinkCache): Long = 1L
  protected def provenanceOf(item: EntityLinkCache): Provenance = item.provenance

  def lookup(
      linkKind: LinkKind,
      sourceRecordId: String,
      policyVersion: String
  ): StorageResult[Option[EntityLinkCache]] =
    if (linkKind == null)
      Left(StorageError.invalidRequest(tableName, "the link kind is missing"))
    else
      keyFrom(Vector(linkKind.wire, sourceRecordId), Vector(policyVersion)).flatMap(get)
}

/** Query sessions: one revisioned, disposable item per query. */
final class DynamoQuerySessionStore(
    tableName: String,
    client: DynamoDbClient,
    retryPolicy: RetryPolicy = RetryPolicy.default
) extends DynamoOperationalStore[QuerySession](tableName, client, retryPolicy)
    with QuerySessionStore {
  protected def revisionOf(item: QuerySession): Long = item.revision
  protected def provenanceOf(item: QuerySession): Provenance = item.provenance

  def byQueryId(queryId: String): StorageResult[Option[QuerySession]] =
    keyFrom(Vector(queryId), Vector.empty).flatMap(get)
}

/** Evidence bundles: one immutable item per content-derived bundle identifier, no time-to-live. */
final class DynamoEvidenceBundleStore(
    tableName: String,
    client: DynamoDbClient,
    retryPolicy: RetryPolicy = RetryPolicy.default
) extends DynamoOperationalStore[EvidenceBundle](tableName, client, retryPolicy)
    with EvidenceBundleStore {
  protected def revisionOf(item: EvidenceBundle): Long = 1L
  protected def provenanceOf(item: EvidenceBundle): Provenance = item.provenance

  def byBundleId(bundleId: String): StorageResult[Option[EvidenceBundle]] =
    keyFrom(Vector(bundleId), Vector.empty).flatMap(get)
}

/** The artifact registry: one immutable item per (bucket, key, content hash). */
final class DynamoArtifactRegistryStore(
    tableName: String,
    client: DynamoDbClient,
    retryPolicy: RetryPolicy = RetryPolicy.default
) extends DynamoOperationalStore[ArtifactRegistry](tableName, client, retryPolicy)
    with ArtifactRegistryStore {
  protected def revisionOf(item: ArtifactRegistry): Long = 1L
  protected def provenanceOf(item: ArtifactRegistry): Provenance = item.provenance

  def byPointer(pointer: ObjectPointer): StorageResult[Option[ArtifactRegistry]] =
    if (pointer == null)
      Left(StorageError.invalidRequest(tableName, "the object pointer is missing"))
    else
      keyFrom(Vector(pointer.bucket, pointer.objectKey), Vector(pointer.contentHash)).flatMap(get)

  /** Every registered version of one object key, newest first is not promised: order is by hash. */
  def versionsOfKey(
      bucket: String,
      objectKey: String,
      limit: Int
  ): StorageResult[Vector[ArtifactRegistry]] =
    CompositeKey
      .join(tableName, Vector(bucket, objectKey))
      .flatMap(partition => queryPartition(partition, None, limit))
}

/**
 * Query jobs (Phase 10): one revisioned, disposable item per job, keyed by `jobId`.
 *
 * The first write is `IfAbsent` at revision 1. Every update is `IfRevisionMatches(r)` with a record
 * at `r + 1` that passes core's transition contract against the stored job
 * ([[scholarchain.core.model.QueryJob.transitionErrors]]): identity and creation fixed, a permitted
 * state move, `updatedAt` never going back. A forbidden transition is refused before any write; a
 * stale revision is a CONFLICT and leaves the stored job untouched. The time-to-live attribute is
 * written exactly when the job carries `expiresAtEpochSeconds`.
 */
final class DynamoQueryJobStore(
    tableName: String,
    client: DynamoDbClient,
    retryPolicy: RetryPolicy = RetryPolicy.default
) extends DynamoOperationalStore[QueryJob](tableName, client, retryPolicy)
    with QueryJobStore {
  protected def revisionOf(item: QueryJob): Long = item.revision
  protected def provenanceOf(item: QueryJob): Provenance = item.provenance

  override protected def checksUpdates: Boolean = true
  override protected def updateErrors(
      previous: QueryJob,
      next: QueryJob
  ): Vector[scholarchain.core.validation.ValidationError] =
    QueryJob.transitionErrors(previous, next)

  def byJobId(jobId: String): StorageResult[Option[QueryJob]] =
    requireId(IdKind.Job, jobId, "jobId")
      .flatMap(id => keyFrom(Vector(id), Vector.empty))
      .flatMap(get)
}

/**
 * Idempotency records (Phase 10): one immutable item per key hash, which must expire.
 *
 * `IfAbsent` is the only write. Of two writers racing on one new key exactly one is INSERTED; the
 * other is UNCHANGED when it offered the identical record, and CONFLICT otherwise (its record names
 * a different query and job), so it reads the winner's record with [[byKeyHash]] and decides again
 * ([[scholarchain.core.model.IdempotencyRecord.decide]]). Nothing is ever overwritten. The
 * time-to-live attribute is always written ([[DynamoItems.TimeToLiveRequired]]).
 */
final class DynamoIdempotencyStore(
    tableName: String,
    client: DynamoDbClient,
    retryPolicy: RetryPolicy = RetryPolicy.default
) extends DynamoOperationalStore[IdempotencyRecord](tableName, client, retryPolicy)
    with IdempotencyStore {
  protected def revisionOf(item: IdempotencyRecord): Long = 1L
  protected def provenanceOf(item: IdempotencyRecord): Provenance = item.provenance

  def byKeyHash(keyHash: String): StorageResult[Option[IdempotencyRecord]] =
    requireId(IdKind.IdempotencyKey, keyHash, "keyHash")
      .flatMap(id => keyFrom(Vector(id), Vector.empty))
      .flatMap(get)
}

/**
 * The evidence index (Phase 10): one immutable item per (evidence ID, bundle ID), partition key
 * `evidenceId` and sort key `bundleId`, so the bundles that hold one evidence ID are one bounded
 * partition read in bundle-ID order. `IfAbsent` is the only write; the time-to-live attribute is
 * written exactly when the entry carries `expiresAtEpochSeconds`. An entry is a pointer: the
 * evidence itself is read from the bundle through the bundle store.
 */
final class DynamoEvidenceIndexStore(
    tableName: String,
    client: DynamoDbClient,
    retryPolicy: RetryPolicy = RetryPolicy.default
) extends DynamoOperationalStore[EvidenceIndex](tableName, client, retryPolicy)
    with EvidenceIndexStore {
  protected def revisionOf(item: EvidenceIndex): Long = 1L
  protected def provenanceOf(item: EvidenceIndex): Provenance = item.provenance

  /** At most `limit` entries of one evidence ID, `limit` in [1, MaxQueryLimit]. */
  def bundlesOf(evidenceId: String, limit: Int): StorageResult[Vector[EvidenceIndex]] =
    requireId(IdKind.Evidence, evidenceId, "evidenceId")
      .flatMap(id => queryPartition(id, None, limit))

  def entry(evidenceId: String, bundleId: String): StorageResult[Option[EvidenceIndex]] =
    for {
      evidence <- requireId(IdKind.Evidence, evidenceId, "evidenceId")
      bundle <- requireId(IdKind.Bundle, bundleId, "bundleId")
      key <- keyFrom(Vector(evidence), Vector(bundle))
      found <- get(key)
    } yield found
}

object DynamoOperationalStores {

  /**
   * One store per operational table (eight since Phase 10), each named by the configuration key its
   * table declares. Over [[LocalDynamoDbClient]] this is the local, in-memory composition.
   */
  def all(
      client: DynamoDbClient,
      config: scholarchain.core.config.ScholarChainConfig,
      retryPolicy: RetryPolicy = RetryPolicy.default
  ): Map[OperationalTable, OperationalStorePort[?]] = Map(
    OperationalTable.RunLedger ->
      new DynamoRunLedgerStore(config.dynamodb.runLedgerTable, client, retryPolicy),
    OperationalTable.EntityLinkCache ->
      new DynamoEntityLinkCacheStore(config.dynamodb.entityLinkCacheTable, client, retryPolicy),
    OperationalTable.QuerySession ->
      new DynamoQuerySessionStore(config.dynamodb.querySessionTable, client, retryPolicy),
    OperationalTable.EvidenceBundle ->
      new DynamoEvidenceBundleStore(config.dynamodb.evidenceBundleTable, client, retryPolicy),
    OperationalTable.ArtifactRegistry ->
      new DynamoArtifactRegistryStore(config.dynamodb.artifactRegistryTable, client, retryPolicy),
    OperationalTable.QueryJob ->
      new DynamoQueryJobStore(config.dynamodb.queryJobTable, client, retryPolicy),
    OperationalTable.Idempotency ->
      new DynamoIdempotencyStore(config.dynamodb.idempotencyTable, client, retryPolicy),
    OperationalTable.EvidenceIndex ->
      new DynamoEvidenceIndexStore(config.dynamodb.evidenceIndexTable, client, retryPolicy)
  )
}
