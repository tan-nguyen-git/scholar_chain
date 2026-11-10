package scholarchain.storage.vectors

import scala.jdk.CollectionConverters.*

import scholarchain.core.json.Json
import scholarchain.core.model.{
  ObjectPointer,
  VectorFilter,
  VectorFilterField,
  VectorIndexName,
  VectorMetadata,
  VectorRecord
}
import scholarchain.core.ports.{StorageError, StorageResult}
import scholarchain.storage.ProvenanceDepth
import software.amazon.awssdk.core.document.Document

/**
 * The metadata one vector carries, and the one place the Phase 7 gate "long text is not stuffed
 * into vector metadata" is ENFORCED rather than assumed.
 *
 * HOW THE GATE IS ENFORCED HERE, IN CODE.
 *   1. [[VectorRecord]] has no text field, so there is no text to copy. The only reference to the
 *      text is [[VectorRecord.textPointer]], which is REQUIRED, and this codec writes it as exactly
 *      three short values: [[TextBucketKey]], [[TextKeyKey]] and [[TextHashKey]].
 *   2. [[AllowedKeys]] is a closed set. [[encode]] refuses any key outside it, so no future field
 *      can quietly start carrying prose.
 *   3. Every value is capped at [[VectorMetadata.MaxValueChars]] characters and the whole record at
 *      [[MaxEncodedChars]]; anything longer is REFUSED with an invalid-request error naming the
 *      object store as the place the text belongs.
 *
 * HOW A FILTER WORKS. The range-capable fields ([[VectorFilterField.rangeCapable]]) are written as
 * NUMBERS so a numeric range selects on them; every other filterable field is written as a string.
 * The remaining keys are provenance and the text pointer, and they are declared NON-FILTERABLE to
 * the index ([[NonFilterableKeys]]), because nothing retrieves by them. Which fields a query may
 * filter on is the index's `filterFields`; [[checkDeclaredFilterable]] holds a manifest to it.
 */
object VectorMetadataCodec {

  /** The three keys that hold the pointer to the authoritative text in ordinary object storage. */
  val TextBucketKey = "textBucket"
  val TextKeyKey = "textKey"
  val TextHashKey = "textHash"

  /** Control and provenance keys. */
  val SchemaVersionKey = "schemaVersion"
  val IndexNameKey = "indexName"
  val EmbeddingModelIdKey = "embeddingModelId"
  val SourceRunIdKey = "sourceRunId"
  val TransformationIdKey = "transformationId"
  val ProvenanceDepthKey = "provenanceDepth"

  /** The prefix of a record's own compact `attributes` entries. */
  val AttributePrefix = "a_"

  /** The keys the index must NOT keep filterable: references and provenance detail. */
  val NonFilterableKeys: Vector[String] = Vector(
    TextBucketKey,
    TextKeyKey,
    TextHashKey,
    SchemaVersionKey,
    IndexNameKey,
    EmbeddingModelIdKey,
    SourceRunIdKey,
    TransformationIdKey,
    ProvenanceDepthKey
  )

  /** Every key this codec may write: the filterable core fields, the controls, and `a_` entries. */
  val AllowedKeys: Set[String] =
    VectorFilterField.values.map(_.wire).toSet ++ NonFilterableKeys.toSet

  /**
   * Longest encoded metadata this module writes, counted as the sum of the characters of every key
   * and value.
   *
   * It is the core cap [[VectorMetadata.MaxTotalChars]] plus a fixed allowance for the keys, the
   * text pointer and the provenance controls. It is a MODULE CONTRACT, not a transcribed service
   * limit: the current S3 Vectors metadata limits were NOT read in this session (no documentation
   * access), so this cap must be checked against the service quota before any cloud load, and a
   * smaller service limit replaces it.
   */
  val MaxEncodedChars: Int =
    VectorMetadata.MaxTotalChars + ObjectPointer.MaxKeyChars + ReferenceAllowanceChars

  /**
   * Longest NON-FILTERABLE reference value: an object key, which [[ObjectPointer.MaxKeyChars]]
   * bounds.
   *
   * The 128-character cap of [[VectorMetadata.MaxValueChars]] exists to keep PROSE out of
   * filterable metadata, and it applies to every filterable field and every `a_` attribute. It
   * cannot apply to [[TextKeyKey]], because a legitimate content-addressed object key is longer
   * than 128 characters (prefix, document class, subject segment and a 64-character hash). A key is
   * a reference, not text: it is declared non-filterable, nothing retrieves by it, and
   * [[isReferenceKey]] names the three keys this looser bound covers.
   */
  val MaxReferenceChars: Int = ObjectPointer.MaxKeyChars

  /** Room for the short control values beside the text pointer. */
  val ReferenceAllowanceChars = 512

  /** True for one of the three text-pointer keys, which carry a reference and never text. */
  def isReferenceKey(key: String): Boolean =
    key == TextBucketKey || key == TextKeyKey || key == TextHashKey

  /**
   * The PRODUCER's names for the filterable metadata, translated to the fields this codec writes.
   *
   * TWO VOCABULARIES MEET HERE, AND THE CONSUMER TRANSLATES (human architect's decision, Phase 7).
   * `S3VectorsLoadManifest.filterableMetadata` carries SEMANTIC SUMMARY field names - core's own
   * scaladoc gives `kind` and `windowId` as the examples - while this codec writes
   * [[VectorFilterField]] names. Nothing translated between them, so a manifest could declare
   * `kind` filterable while the index knew no such key and a filter term on it selected nothing.
   * This table is that translation, and it lives here because the decision put the duty on the
   * consumer: neither `modules/core` nor the producer changes.
   *
   * A name with no entry here is looked up as a [[VectorFilterField]] wire name. Translating is not
   * enough to be honoured: [[checkDeclaredFilterable]] also requires every translated field to be
   * in the `filterFields` of each routed index. `identityPolicyVersion` and `graphPolicyVersion`
   * translate (they are field names in both vocabularies) but no index keeps them filterable, so a
   * manifest declaring either is refused (human architect's decision 12, Phase 7).
   */
  val producerFilterNames: Map[String, Vector[VectorFilterField]] = Map(
    // A summary's `kind` is the document class the index stores.
    "kind" -> Vector(VectorFilterField.DocumentType),
    // A summary's `windowId` is written as the two year bounds a numeric range can select on.
    "windowId" -> Vector(VectorFilterField.WindowStartYear, VectorFilterField.WindowEndYear),
    "subjectId" -> Vector(VectorFilterField.SubjectId),
    "runId" -> Vector(VectorFilterField.RunId)
  )

  /**
   * The fields this codec writes for one DECLARED filterable name, or `None` when the name
   * translates to nothing. This is the translation only; whether an index lets a query filter on
   * the result is [[isHonouredBy]].
   */
  def honouredFilterFields(name: String): Option[Vector[VectorFilterField]] =
    Option(name).flatMap { declared =>
      VectorFilterField.values
        .find(_.wire == declared)
        .map(Vector(_))
        .orElse(producerFilterNames.get(declared))
    }

  /**
   * True when a query on `index` may filter on every field `name` translates to: the name
   * translates, and each translated field is in `index.filterFields`, which
   * [[scholarchain.core.model.VectorQuery]] enforces.
   */
  def isHonouredBy(index: VectorIndexName, name: String): Boolean =
    index != null && honouredFilterFields(name).exists(_.forall(index.filterFields.contains))

  /**
   * Refuses a manifest that declares a filterable name that is not honoured by EVERY index in
   * `routedIndexes`, and otherwise returns the translated fields.
   *
   * TWO WAYS TO BE FILTERABLE IN NAME ONLY, BOTH REFUSED.
   *   1. The name translates to nothing: no metadata key of that name is written, so a filter term
   *      on it would select nothing.
   *   2. The name translates to a field outside the `filterFields` of an index a summary can be
   *      routed to: a [[scholarchain.core.model.VectorQuery]] filtering on it is refused at query
   *      time, so the manifest's promise could never be used.
   *
   * @param resource
   *   the name the error is reported against (the manifest's index name)
   * @param routedIndexes
   *   every index a record of this manifest can be routed to; the caller derives it from the
   *   summary kinds, and an empty vector is refused because nothing could be checked
   */
  def checkDeclaredFilterable(
      resource: String,
      declared: Vector[String],
      routedIndexes: Vector[VectorIndexName]
  ): StorageResult[Vector[VectorFilterField]] = {
    val names = Option(declared).getOrElse(Vector.empty)
    val indexes = Option(routedIndexes).getOrElse(Vector.empty).filter(_ != null)
    val unknown = names.filter(honouredFilterFields(_).isEmpty).distinct.sorted
    val unfilterable = names
      .filterNot(unknown.contains)
      .flatMap(name =>
        indexes
          .filterNot(isHonouredBy(_, name))
          .map { index =>
            val fields = honouredFilterFields(name).getOrElse(Vector.empty).map(_.wire)
            s"$name (as ${fields.mkString("+")}) on ${index.wire}"
          }
      )
      .distinct
    if (indexes.isEmpty)
      Left(
        StorageError.invalidRequest(
          resource,
          "no routed index was given, so the declared filterable names cannot be checked"
        )
      )
    else if (unknown.nonEmpty)
      Left(
        StorageError.invalidRequest(
          resource,
          s"the manifest declares ${unknown.mkString(", ")} filterable and this consumer writes " +
            "no metadata key of that name, so a filter term on it would select nothing; the " +
            "names this consumer translates are " +
            (VectorFilterField.values
              .map(_.wire)
              .toVector ++ producerFilterNames.keys.toVector).distinct.sorted
              .mkString(", ")
        )
      )
    else if (unfilterable.nonEmpty)
      Left(
        StorageError.invalidRequest(
          resource,
          s"the manifest declares names that a routed index does not keep filterable: " +
            s"${unfilterable.mkString("; ")}; a query filtering on them would be refused"
        )
      )
    else
      Right(names.flatMap(name => honouredFilterFields(name).getOrElse(Vector.empty)).distinct)
  }

  /**
   * True for a key this codec WRITES. This is the strict set the encoder's gate uses: widening it
   * would let a new key carry prose into metadata.
   */
  def isWritableKey(key: String): Boolean =
    key != null && (AllowedKeys.contains(key) || key.startsWith(AttributePrefix))

  /**
   * True for a key this codec writes OR a producer name it honours by translation. A manifest
   * declares names in the producer's vocabulary, so this is the question a manifest check asks. The
   * encoder uses [[isWritableKey]], so accepting a translated name here cannot widen what is
   * written.
   */
  def isAllowedKey(key: String): Boolean =
    isWritableKey(key) || honouredFilterFields(key).isDefined

  /**
   * True for a filter-field name in either vocabulary: a key this codec writes, or a producer name
   * it translates, that is neither one of the [[NonFilterableKeys]] nor an `a_` attribute. It does
   * NOT say a [[scholarchain.core.model.VectorQuery]] may filter on it: that is [[isHonouredBy]]
   * for a given index.
   */
  def isFilterableKey(key: String): Boolean =
    key != null && !NonFilterableKeys.contains(key) && !key.startsWith(AttributePrefix) &&
      (isWritableKey(key) || honouredFilterFields(key).isDefined)

  // ---- encode -----------------------------------------------------------------------------------

  /**
   * The stored metadata of one vector as JSON, before it becomes a `Document`. Returning JSON first
   * keeps the whole gate check in one pure place that a test can read.
   */
  def encodeJson(record: VectorRecord): StorageResult[ujson.Obj] = {
    val resource = Option(record)
      .flatMap(r => Option(r.indexName))
      .map(_.wire)
      .getOrElse("vector-index")
    if (record == null) Left(StorageError.invalidRequest("vector-index", "the record is missing"))
    else if (record.metadata == null || record.textPointer == null)
      Left(
        StorageError.invalidRequest(
          resource,
          "a vector carries its metadata and a pointer to its text; neither is optional"
        )
      )
    else if (scholarchain.core.validation.Validation.validate(record.metadata).isLeft)
      Left(
        StorageError.invalidRequest(
          resource,
          "the metadata of this vector violates its contract: " +
            scholarchain.core.validation.Validation
              .validate(record.metadata)
              .left
              .toOption
              .map(_.message)
              .getOrElse("")
        )
      )
    else {
      val metadata = record.metadata
      val filterable: Vector[(String, ujson.Value)] =
        VectorFilterField.values.toVector.flatMap { field =>
          metadata.filterValue(field).map { value =>
            if (field.rangeCapable)
              field.wire -> (value.toLongOption
                .fold(ujson.Str(value): ujson.Value)(l => ujson.Num(l.toDouble)))
            else field.wire -> (ujson.Str(value): ujson.Value)
          }
        }
      val attributes: Vector[(String, ujson.Value)] =
        Option(metadata.attributes)
          .getOrElse(Map.empty)
          .toVector
          .sortBy(_._1)
          .map((key, value) => s"$AttributePrefix$key" -> (ujson.Str(value): ujson.Value))
      val controls: Vector[(String, ujson.Value)] = Vector(
        SchemaVersionKey -> (ujson.Num(record.schemaVersion.toDouble): ujson.Value),
        IndexNameKey -> (ujson.Str(record.indexName.wire): ujson.Value),
        TextBucketKey -> (ujson.Str(record.textPointer.bucket): ujson.Value),
        TextKeyKey -> (ujson.Str(record.textPointer.objectKey): ujson.Value),
        TextHashKey -> (ujson.Str(record.textPointer.contentHash): ujson.Value),
        SourceRunIdKey -> (ujson.Str(record.provenance.pipelineRunId): ujson.Value),
        TransformationIdKey -> (ujson.Str(record.provenance.transformationId): ujson.Value),
        ProvenanceDepthKey -> (ujson.Str(ProvenanceDepth.of(record.provenance).wire): ujson.Value)
      ) ++ Option(record.embeddingModelId).flatten.toVector.map(model =>
        EmbeddingModelIdKey -> (ujson.Str(model): ujson.Value)
      )
      val all = filterable ++ attributes ++ controls
      checked(resource, all).map(entries => ujson.Obj.from(entries))
    }
  }

  /** The gate: no unknown key, no oversize value, no oversize record. */
  private def checked(
      resource: String,
      entries: Vector[(String, ujson.Value)]
  ): StorageResult[Vector[(String, ujson.Value)]] = {
    val unknown = entries.map(_._1).filterNot(isWritableKey)
    val oversize = entries.collect {
      case (key, ujson.Str(value))
          if value.length > (if (isReferenceKey(key)) MaxReferenceChars
                             else VectorMetadata.MaxValueChars) =>
        key
    }
    val total = entries
      .map((key, value) =>
        key.length + (value match {
          case ujson.Str(s) => s.length
          case other => ujson.write(other).length
        })
      )
      .sum
    if (unknown.nonEmpty)
      Left(
        StorageError.invalidRequest(
          resource,
          s"vector metadata may not carry ${unknown.distinct.sorted.mkString(", ")}"
        )
      )
    else if (oversize.nonEmpty)
      Left(
        StorageError.invalidRequest(
          resource,
          s"${oversize.distinct.sorted.mkString(", ")} exceeds its character bound " +
            s"(${VectorMetadata.MaxValueChars} for a filterable value, $MaxReferenceChars for a " +
            "reference); long text belongs in the object store, referenced by the text pointer"
        )
      )
    else if (total > MaxEncodedChars)
      Left(
        StorageError.invalidRequest(
          resource,
          s"the metadata of this vector holds $total characters and at most $MaxEncodedChars are " +
            "allowed; long text belongs in the object store, referenced by the text pointer"
        )
      )
    else Right(entries)
  }

  /** The stored metadata of one vector as the service carries it. */
  def encode(record: VectorRecord): StorageResult[Document] =
    encodeJson(record).map(json => jsonToDocument(json))

  // ---- decode -----------------------------------------------------------------------------------

  /** The metadata of one stored vector, decoded through the core codec. */
  def decodeMetadata(resource: String, document: Document): StorageResult[VectorMetadata] =
    documentToJson(document) match {
      case Some(obj: ujson.Obj) =>
        val stored = obj.value
        def field(name: String): ujson.Value = stored.getOrElse(name, ujson.Null)
        def text(name: String): ujson.Value = field(name) match {
          case ujson.Num(n) if n == n.floor => ujson.Str(n.toLong.toString)
          case other => other
        }
        val attributes = ujson.Obj.from(
          stored.toVector
            .filter((key, _) => key.startsWith(AttributePrefix))
            .map((key, value) =>
              key.stripPrefix(AttributePrefix) -> (value match {
                case ujson.Str(s) => ujson.Str(s)
                case other => ujson.Str(ujson.write(other))
              })
            )
        )
        val rebuilt = ujson.Obj(
          "documentType" -> text(VectorFilterField.DocumentType.wire),
          "subjectId" -> text(VectorFilterField.SubjectId.wire),
          "researcherId" -> text(VectorFilterField.ResearcherId.wire),
          "coResearcherId" -> text(VectorFilterField.CoResearcherId.wire),
          "communityId" -> text(VectorFilterField.CommunityId.wire),
          "workId" -> text(VectorFilterField.WorkId.wire),
          "venueId" -> text(VectorFilterField.VenueId.wire),
          "topicId" -> text(VectorFilterField.TopicId.wire),
          "institutionId" -> text(VectorFilterField.InstitutionId.wire),
          "source" -> text(VectorFilterField.Source.wire),
          "windowStartYear" -> field(VectorFilterField.WindowStartYear.wire),
          "windowEndYear" -> field(VectorFilterField.WindowEndYear.wire),
          "pathLength" -> field(VectorFilterField.PathLength.wire),
          "identityPolicyVersion" -> text(VectorFilterField.IdentityPolicyVersion.wire),
          "graphPolicyVersion" -> text(VectorFilterField.GraphPolicyVersion.wire),
          "runId" -> text(VectorFilterField.RunId.wire),
          "attributes" -> attributes
        )
        Json
          .decode[VectorMetadata](ujson.write(rebuilt))
          .left
          .map(error =>
            StorageError.invalidRequest(
              resource,
              s"stored vector metadata does not decode: ${error.message}"
            )
          )
      case _ =>
        Left(StorageError.invalidRequest(resource, "stored vector metadata is not a map"))
    }

  /** The pointer to the text of one stored vector; absent when the three keys are not all there. */
  def decodeTextPointer(document: Document): Option[ObjectPointer] =
    documentToJson(document) match {
      case Some(obj: ujson.Obj) =>
        for {
          bucket <- obj.value.get(TextBucketKey).collect { case ujson.Str(s) => s }
          key <- obj.value.get(TextKeyKey).collect { case ujson.Str(s) => s }
          hash <- obj.value.get(TextHashKey).collect { case ujson.Str(s) => s }
        } yield ObjectPointer(bucket, key, hash)
      case _ => None
    }

  // ---- the filter -------------------------------------------------------------------------------

  /**
   * One metadata filter as the service carries it: an equality term becomes `{"$in": [...]}` and a
   * range becomes `{"$gte": from, "$lte": to}`, with the terms of several fields combined by AND
   * through `$and`.
   *
   * The OPERATOR NAMES were not confirmed against the service documentation in this session. The
   * semantics this module promises are [[VectorFilter.matches]], which every local fake implements
   * and every contract test checks; the wire rendering is exercised only by the bounded AWS
   * integration tests.
   */
  def encodeFilter(filter: VectorFilter): Option[Document] = {
    val terms = Option(filter).map(_.terms).getOrElse(Vector.empty).map { term =>
      ujson.Obj(
        term.field.wire -> ujson.Obj(
          "$in" -> ujson.Arr.from(
            term.values.map(value =>
              if (term.field.rangeCapable)
                value.toLongOption.fold(ujson.Str(value): ujson.Value)(l => ujson.Num(l.toDouble))
              else ujson.Str(value)
            )
          )
        )
      )
    }
    val ranges = Option(filter).map(_.ranges).getOrElse(Vector.empty).map { range =>
      ujson.Obj(
        range.field.wire -> ujson.Obj.from(
          range.fromInclusive.toVector.map(v => "$gte" -> (ujson.Num(v.toDouble): ujson.Value)) ++
            range.toInclusive.toVector.map(v => "$lte" -> (ujson.Num(v.toDouble): ujson.Value))
        )
      )
    }
    val all = terms ++ ranges
    if (all.isEmpty) None
    else if (all.size == 1) Some(jsonToDocument(all.head))
    else Some(jsonToDocument(ujson.Obj("$and" -> ujson.Arr.from(all))))
  }

  // ---- the Document bridge ----------------------------------------------------------------------

  /** One JSON value as a `Document`. Total for every shape this codec writes. */
  def jsonToDocument(value: ujson.Value): Document = value match {
    case obj: ujson.Obj =>
      Document.fromMap(obj.value.toVector.map((k, v) => k -> jsonToDocument(v)).toMap.asJava)
    case arr: ujson.Arr => Document.fromList(arr.value.toVector.map(jsonToDocument).asJava)
    case ujson.Str(s) => Document.fromString(s)
    case ujson.Num(n) =>
      if (n == n.floor && !n.isInfinite) Document.fromNumber(n.toLong)
      else Document.fromNumber(n)
    case ujson.Bool(b) => Document.fromBoolean(b)
    case ujson.Null => Document.fromNull()
  }

  /** The inverse of [[jsonToDocument]]; `None` for an absent document. */
  def documentToJson(document: Document): Option[ujson.Value] =
    Option(document).map { d =>
      if (d.isNull) ujson.Null
      else if (d.isString) ujson.Str(d.asString)
      else if (d.isBoolean) ujson.Bool(d.asBoolean)
      else if (d.isNumber) {
        val raw = d.asNumber.stringValue
        if (raw.contains('.') || raw.contains('e') || raw.contains('E'))
          ujson.Num(
            d.asNumber.doubleValue
          )
        else ujson.Num(d.asNumber.longValue.toDouble)
      } else if (d.isList) ujson.Arr.from(d.asList.asScala.toVector.flatMap(documentToJson))
      else if (d.isMap)
        ujson.Obj.from(d.asMap.asScala.toVector.flatMap((k, v) => documentToJson(v).map(k -> _)))
      else ujson.Null
    }
}
