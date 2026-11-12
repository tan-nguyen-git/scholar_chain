package scholarchain.storage.dynamodb

import scala.jdk.CollectionConverters.*

import scholarchain.core.ids.StableIds
import scholarchain.core.json.Json
import scholarchain.core.model.{KeySpec, OperationalTable, Provenance}
import scholarchain.core.ports.{ItemKey, StorageError, StorageResult}
import scholarchain.storage.{CompositeKey, ProvenanceDepth}
import software.amazon.awssdk.services.dynamodb.model.AttributeValue
import upickle.default.ReadWriter

/**
 * The key design of the eight operational tables (the five of Phase 7 and the three of the Phase 10
 * REST services), and the item shape every one of them stores.
 *
 * THE KEY DESIGN IS DECLARED HERE AND CHECKED BY CORE. Core fixes the IDENTITY FIELDS of each table
 * ([[OperationalTable.identityFields]]) and refuses a [[KeySpec]] that is not built from exactly
 * those fields; which field becomes the partition key and which becomes the sort key is this
 * module's decision, and [[designs]] is that decision:
 *
 * {{{
 * table               partition key fields          sort key fields   access pattern it serves
 * RUN_LEDGER          runId                         stageId           one stage of one run (get);
 *                                                                     the stages of one run in
 *                                                                     stageId order (query)
 * ENTITY_LINK_CACHE   linkKind, sourceRecordId      policyVersion     the cached decision for a
 *                                                                     source record under the
 *                                                                     identity policy in force
 *                                                                     (get); every policy version
 *                                                                     of one record (query)
 * QUERY_SESSION       queryId                       (none)            read and update one session
 * EVIDENCE_BUNDLE     bundleId                      (none)            read one bundle by its
 *                                                                     content-derived identifier
 * ARTIFACT_REGISTRY   bucket, objectKey             contentHash       is THIS content registered,
 *                                                                     and which run wrote it (get);
 *                                                                     every registered version of
 *                                                                     one key (query)
 * QUERY_JOB           jobId                         (none)            read and update one job
 * IDEMPOTENCY         keyHash                       (none)            read one record by its key
 *                                                                     hash in one point read
 * EVIDENCE_INDEX      evidenceId                    bundleId          the bundles that hold one
 *                                                                     evidence ID (bounded query);
 *                                                                     one (evidence, bundle) entry
 *                                                                     (get)
 * }}}
 *
 * THE STORED ATTRIBUTE NAMES ARE UNIFORM. Every table uses `pk` for the partition key and `sk` for
 * the sort key, so one table definition shape serves all eight and the infrastructure that creates
 * them does not need eight different schemas. The composite values are joined with
 * [[CompositeKey.Separator]], and a key part that already holds the separator is REFUSED, so two
 * items can never share one key.
 *
 * THE RECORD TRAVELS THROUGH ITS OWN CODEC. An item holds the record under the single attribute
 * [[RecordAttribute]], written from the record's canonical JSON ([[Json]]) and read back through
 * the same codec, so a stored item that decodes is always a valid core record and a round trip
 * cannot invent or drop a field. The remaining attributes are control data this module owns.
 */
object DynamoItems {

  /** The partition-key and sort-key attribute names of every operational table. */
  val PartitionKeyAttribute = "pk"
  val SortKeyAttribute = "sk"

  /** The attribute holding the core record. */
  val RecordAttribute = "record"

  /** Control attributes this module owns. */
  val ContentHashAttribute = "contentHash"
  val RevisionAttribute = "revision"
  val RecordTypeAttribute = "recordType"
  val SourceRunIdAttribute = "sourceRunId"
  val ProvenanceDepthAttribute = "provenanceDepth"

  /**
   * The time-to-live attribute. It is written ONLY for the tables whose rows are disposable or
   * rebuildable from durable data ([[OperationalTable.ttlField]]): the entity-link cache, which is
   * a projection of the match decisions in the curated store; the query sessions and the query
   * jobs, which hold no auditable claim; the idempotency records, which must expire
   * ([[TimeToLiveRequired]]); and the evidence index, which is a projection of the persisted
   * bundles. The run ledger, the evidence bundles and the artifact registry are audit records and
   * never carry one; writing a time-to-live on them is refused.
   *
   * The attribute always equals the record's own time-to-live field, so it is written from that
   * field and CHECKED against it on every read ([[verifiedRecordOf]]).
   */
  val TimeToLiveAttribute = "expiresAt"

  /**
   * The tables whose every item must carry a time-to-live. An idempotency record binds a key to a
   * request only for a bounded time, and its record field is required in core
   * ([[scholarchain.core.model.IdempotencyRecord.expiresAtEpochSeconds]]), so an item of this table
   * without the attribute is refused on write and on read.
   */
  val TimeToLiveRequired: Set[OperationalTable] = Set(OperationalTable.Idempotency)

  /** Every attribute name an item of an operational table may hold. */
  val Attributes: Vector[String] = Vector(
    PartitionKeyAttribute,
    SortKeyAttribute,
    RecordAttribute,
    ContentHashAttribute,
    RevisionAttribute,
    RecordTypeAttribute,
    SourceRunIdAttribute,
    ProvenanceDepthAttribute,
    TimeToLiveAttribute
  )

  /** The declared key design of each table. Core validates each one against its record contract. */
  val designs: Map[OperationalTable, KeySpec] = Map(
    OperationalTable.RunLedger ->
      KeySpec(OperationalTable.RunLedger, Vector("runId"), Vector("stageId")),
    OperationalTable.EntityLinkCache ->
      KeySpec(
        OperationalTable.EntityLinkCache,
        Vector("linkKind", "sourceRecordId"),
        Vector("policyVersion")
      ),
    OperationalTable.QuerySession ->
      KeySpec(OperationalTable.QuerySession, Vector("queryId"), Vector.empty),
    OperationalTable.EvidenceBundle ->
      KeySpec(OperationalTable.EvidenceBundle, Vector("bundleId"), Vector.empty),
    OperationalTable.ArtifactRegistry ->
      KeySpec(
        OperationalTable.ArtifactRegistry,
        Vector("bucket", "objectKey"),
        Vector("contentHash")
      ),
    OperationalTable.QueryJob ->
      KeySpec(OperationalTable.QueryJob, Vector("jobId"), Vector.empty),
    OperationalTable.Idempotency ->
      KeySpec(OperationalTable.Idempotency, Vector("keyHash"), Vector.empty),
    OperationalTable.EvidenceIndex ->
      KeySpec(OperationalTable.EvidenceIndex, Vector("evidenceId"), Vector("bundleId"))
  )

  /** The key design of one table. */
  def designOf(table: OperationalTable): KeySpec = designs(table)

  // ---- key derivation ---------------------------------------------------------------------------

  /** One JSON value as a key part; a shape that cannot be a key part is refused. */
  private def keyPart(
      resource: String,
      field: String,
      value: ujson.Value
  ): StorageResult[String] = value match {
    case ujson.Str(s) => Right(s)
    case ujson.Num(n) if n == n.floor && !n.isInfinite => Right(n.toLong.toString)
    case ujson.Num(n) => Right(n.toString)
    case ujson.Bool(b) => Right(b.toString)
    case ujson.Null =>
      Left(StorageError.invalidRequest(resource, s"identity field '$field' is absent"))
    case _ =>
      Left(
        StorageError.invalidRequest(
          resource,
          s"identity field '$field' is not a scalar, so it cannot be part of a key"
        )
      )
  }

  /**
   * The key of one record, derived from the table's identity fields ONLY.
   *
   * The record is rendered through its own codec first, so the fields read here are exactly the
   * record's own wire fields: a key cannot be built from a value the record does not hold.
   */
  def keyOf[A: ReadWriter](
      resource: String,
      table: OperationalTable,
      record: A
  ): StorageResult[ItemKey] = {
    val design = designOf(table)
    for {
      json <- Json
        .encode(record)
        .left
        .map(errors =>
          StorageError
            .invalidRequest(resource, s"the item is not a valid record: ${errors.message}")
        )
      fields = ujson.read(json).obj
      partitionParts <- design.partitionKeyFields.foldLeft[StorageResult[Vector[String]]](
        Right(Vector.empty)
      ) { (acc, field) =>
        acc.flatMap(seen =>
          keyPart(resource, field, fields.getOrElse(field, ujson.Null)).map(seen :+ _)
        )
      }
      sortParts <- design.sortKeyFields.foldLeft[StorageResult[Vector[String]]](
        Right(Vector.empty)
      ) { (acc, field) =>
        acc.flatMap(seen =>
          keyPart(resource, field, fields.getOrElse(field, ujson.Null)).map(seen :+ _)
        )
      }
      partition <- CompositeKey.join(resource, partitionParts)
      sort <-
        if (sortParts.isEmpty) Right(None)
        else CompositeKey.join(resource, sortParts).map(Some.apply)
    } yield ItemKey(partition, sort)
  }

  /** The key attributes of one item key, as the table stores them. */
  def keyAttributes(key: ItemKey): Map[String, AttributeValue] =
    Map(PartitionKeyAttribute -> AttributeValue.fromS(key.partitionValue)) ++
      key.sortValue.map(value => SortKeyAttribute -> AttributeValue.fromS(value))

  // ---- the item ---------------------------------------------------------------------------------

  /**
   * `sha256:` + a hash over the record's canonical JSON WITHOUT its `revision`, so a reload of the
   * same content at another revision is UNCHANGED rather than a conflict, and any other difference
   * is a CONFLICT.
   */
  def contentHashOf(recordJson: String): String = {
    val withoutRevision = ujson.read(recordJson) match {
      case o: ujson.Obj => ujson.Obj.from(o.value.toVector.filterNot((k, _) => k == "revision"))
      case other => other
    }
    StableIds.textHash(ujson.write(Json.canonicalize(withoutRevision)))
  }

  /**
   * One item: the record, its key, its content hash, its revision, and the provenance facts a
   * reader needs without decoding the record.
   *
   * The time-to-live is written only when the table permits one and the record carries a value in
   * its declared time-to-live field; a value on a table that permits none is refused, because an
   * audit row is not disposable.
   */
  def itemOf[A: ReadWriter](
      resource: String,
      table: OperationalTable,
      record: A,
      revision: Long,
      provenance: Provenance
  ): StorageResult[Map[String, AttributeValue]] =
    for {
      json <- Json
        .encode(record)
        .left
        .map(errors =>
          StorageError
            .invalidRequest(resource, s"the item is not a valid record: ${errors.message}")
        )
      key <- keyOf(resource, table, record)
      fields = ujson.read(json).obj
      ttl <- timeToLiveOf(resource, table, fields)
    } yield keyAttributes(key) ++ Map(
      RecordAttribute -> toAttribute(ujson.read(json)),
      ContentHashAttribute -> AttributeValue.fromS(contentHashOf(json)),
      RevisionAttribute -> AttributeValue.fromN(revision.toString),
      RecordTypeAttribute -> AttributeValue.fromS(table.recordType),
      SourceRunIdAttribute -> AttributeValue.fromS(provenance.pipelineRunId),
      ProvenanceDepthAttribute -> AttributeValue.fromS(ProvenanceDepth.of(provenance).wire)
    ) ++ ttl.map(seconds => TimeToLiveAttribute -> AttributeValue.fromN(seconds.toString))

  private def timeToLiveOf(
      resource: String,
      table: OperationalTable,
      fields: scala.collection.Map[String, ujson.Value]
  ): StorageResult[Option[Long]] = table.ttlField match {
    case None => Right(None)
    case Some(field) =>
      fields.getOrElse(field, ujson.Null) match {
        case ujson.Null if TimeToLiveRequired.contains(table) =>
          Left(
            StorageError.invalidRequest(
              resource,
              s"every ${table.wire} item expires, so the time-to-live field '$field' is required"
            )
          )
        case ujson.Null => Right(None)
        case ujson.Num(n) if n > 0.0 && n == n.floor && !n.isInfinite => Right(Some(n.toLong))
        case _ =>
          Left(
            StorageError.invalidRequest(
              resource,
              s"the time-to-live field '$field' must be a positive epoch-second value or absent"
            )
          )
      }
  }

  /**
   * The record a stored item holds, decoded through its own codec (so it passes its core validator)
   * and then CHECKED against the item that carried it. A stored item is refused when:
   *   - its record does not decode, or fails its core validator ([[recordOf]]);
   *   - its `pk` and `sk` attributes are not the key derived from the record's own identity fields,
   *     or not the key it was read under (`expected`), so a misplaced item is never returned as the
   *     item of another key;
   *   - its time-to-live attribute disagrees with the record's time-to-live field: present on an
   *     audit table, absent on a table whose items must expire ([[TimeToLiveRequired]]), absent
   *     where the record carries a value, present where it carries none, or a different value. An
   *     item whose control attribute disagrees with its record would expire at the wrong time, or
   *     never.
   *
   * @param expectedPartition
   *   the partition value the item was read under; with `expectedSort`, when a point read named one
   */
  def verifiedRecordOf[A: ReadWriter](
      resource: String,
      table: OperationalTable,
      item: Map[String, AttributeValue],
      expectedPartition: String,
      expectedSort: Option[Option[String]]
  ): StorageResult[A] =
    for {
      record <- recordOf[A](resource, item)
      derived <- keyOf(resource, table, record)
      stored = ItemKey(
        item.get(PartitionKeyAttribute).flatMap(a => Option(a.s)).getOrElse(""),
        item.get(SortKeyAttribute).flatMap(a => Option(a.s))
      )
      _ <-
        if (
          stored == derived && derived.partitionValue == expectedPartition &&
          expectedSort.forall(_ == derived.sortValue)
        ) Right(())
        else
          Left(
            StorageError.invalidRequest(
              resource,
              "the stored item's key is not the key of the record it holds or of the read"
            )
          )
      json <- Json
        .encode(record)
        .left
        .map(errors =>
          StorageError
            .invalidRequest(resource, s"the stored record does not re-encode: ${errors.message}")
        )
      expectedTtl <- timeToLiveOf(resource, table, ujson.read(json).obj)
      storedTtl = item.get(TimeToLiveAttribute).map(a => Option(a.n).flatMap(_.toLongOption))
      _ <-
        if (storedTtl == expectedTtl.map(Some.apply)) Right(())
        else
          Left(
            StorageError.invalidRequest(
              resource,
              s"the stored item's '$TimeToLiveAttribute' attribute does not match the record's " +
                "time-to-live field"
            )
          )
    } yield record

  /** The record an item holds, decoded through its own codec. */
  def recordOf[A: ReadWriter](
      resource: String,
      item: Map[String, AttributeValue]
  ): StorageResult[A] =
    item.get(RecordAttribute) match {
      case None =>
        Left(
          StorageError.invalidRequest(
            resource,
            s"the stored item carries no '$RecordAttribute' attribute"
          )
        )
      case Some(attribute) =>
        fromAttribute(attribute) match {
          case None =>
            Left(
              StorageError.invalidRequest(
                resource,
                s"the '$RecordAttribute' attribute is not a readable item map"
              )
            )
          case Some(value) =>
            Json
              .decode[A](ujson.write(value))
              .left
              .map(error =>
                StorageError.invalidRequest(
                  resource,
                  s"the stored item does not decode into its record: ${error.message}"
                )
              )
        }
    }

  /** The revision an item carries; 1 when the table is not revisioned and none was stored. */
  def revisionOf(item: Map[String, AttributeValue]): Long =
    item.get(RevisionAttribute).flatMap(a => Option(a.n)).flatMap(_.toLongOption).getOrElse(1L)

  /** The content hash an item carries, or the empty string when it holds none. */
  def contentHashOf(item: Map[String, AttributeValue]): String =
    item.get(ContentHashAttribute).flatMap(a => Option(a.s)).getOrElse("")

  // ---- the hand-written AttributeValue codec ----------------------------------------------------

  /**
   * One JSON value as an `AttributeValue`. The mapping is total and reversible for every shape the
   * core wire format produces: object to `M`, array to `L`, string to `S`, number to `N`, boolean
   * to `BOOL`, null to `NUL`. Nothing is dropped and nothing is widened, so a round trip through
   * DynamoDB returns the same canonical JSON.
   *
   * An empty list or map is written as an empty `L` or `M`, which DynamoDB stores, rather than
   * being omitted: an omitted field would be a MISSING decode error on read, never a silent
   * default.
   */
  def toAttribute(value: ujson.Value): AttributeValue = value match {
    case o: ujson.Obj =>
      AttributeValue.fromM(o.value.toVector.map((k, v) => k -> toAttribute(v)).toMap.asJava)
    case a: ujson.Arr => AttributeValue.fromL(a.value.toVector.map(toAttribute).asJava)
    case ujson.Str(s) => AttributeValue.fromS(s)
    case ujson.Num(n) =>
      AttributeValue.fromN(if (n == n.floor && !n.isInfinite) n.toLong.toString else n.toString)
    case ujson.Bool(b) => AttributeValue.fromBool(java.lang.Boolean.valueOf(b))
    case ujson.Null => AttributeValue.fromNul(java.lang.Boolean.TRUE)
  }

  /** The inverse of [[toAttribute]]; `None` for an attribute type this codec never writes. */
  def fromAttribute(attribute: AttributeValue): Option[ujson.Value] =
    if (attribute == null) None
    else if (attribute.hasM)
      Some(
        ujson.Obj.from(
          attribute.m.asScala.toVector.flatMap((k, v) => fromAttribute(v).map(k -> _))
        )
      )
    else if (attribute.hasL)
      Some(ujson.Arr.from(attribute.l.asScala.toVector.flatMap(fromAttribute)))
    else if (attribute.s != null) Some(ujson.Str(attribute.s))
    else if (attribute.n != null) Some(numberOf(attribute.n))
    else if (attribute.bool != null) Some(ujson.Bool(attribute.bool.booleanValue))
    else if (attribute.nul != null && attribute.nul.booleanValue) Some(ujson.Null)
    else None

  /**
   * A stored number as JSON. A `Long` whose magnitude exceeds 2^53 cannot be represented exactly by
   * `ujson.Num`, so it is given as a decimal string, exactly the form the project's wire convention
   * writes and accepts ([[Json]]).
   */
  private def numberOf(raw: String): ujson.Value =
    raw.toLongOption match {
      case Some(l) if math.abs(l) > (1L << 53) => ujson.Str(raw)
      case Some(l) => ujson.Num(l.toDouble)
      case None => raw.toDoubleOption.fold(ujson.Str(raw): ujson.Value)(ujson.Num.apply)
    }
}
