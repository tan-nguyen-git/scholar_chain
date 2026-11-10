package scholarchain.core.model

import scholarchain.core.ids.IdKind
import scholarchain.core.json.{Codecs, WireEnum}
import scholarchain.core.json.Codecs.given
import scholarchain.core.validation.{ErrorCode, Validator}
import scholarchain.core.validation.Rules.*
import upickle.default.{ReadWriter, macroRW}
import upickle.implicits.allowUnknownKeys

import AnalyticsSupport.*
import RecordSupport.*

// Phase 7 storage contracts, part 3 of 3: the vector-store contracts.
//
// THE GATE IS IN THE VALIDATOR, NOT IN PROSE. "Long text is not stuffed into vector metadata" is
// enforced three ways here:
//   1. [[VectorRecord]] has no text field at all. The text lives in ordinary object storage and
//      the record carries exactly one [[ObjectPointer]] to it (the spec's `textS3Uri` plus
//      `textHash`), which is REQUIRED, never optional.
//   2. [[VectorMetadata]] is a typed record of filterable values. The only free-form part is
//      `attributes`, whose keys and values are capped at [[VectorMetadata.MaxValueChars]]
//      characters, with at most [[VectorMetadata.MaxAttributeEntries]] entries.
//   3. The whole metadata record is capped at [[VectorMetadata.MaxTotalChars]] characters
//      ([[VectorMetadata.sizeChars]]).
// The caps are CORE CONTRACTS chosen to keep metadata compact. They are not transcribed service
// limits: capturing the current S3 Vectors limits from the service documentation is part of
// storage-engineer's report, and a service limit smaller than a cap here must be enforced there.

/**
 * The semantic unit one vector stands for. The wire value is the `documentType` metadata value of
 * the spec's example metadata.
 */
enum VectorDocumentType(val wire: String, val description: String) extends WireEnum {
  case ResearcherProfile
      extends VectorDocumentType("researcher-profile", "A generated researcher profile")
  case CollaborationCommunity
      extends VectorDocumentType("collaboration-community", "A generated community description")
  case PaperAbstract
      extends VectorDocumentType("paper-abstract", "One permitted abstract or paper summary")
  case CollaborationPath
      extends VectorDocumentType("collaboration-path", "A rendering of a verified coauthor path")
  case TopicInstitutionSummary
      extends VectorDocumentType("topic-institution-summary", "A topic or institution summary")
}

object VectorDocumentType {
  given ReadWriter[VectorDocumentType] = Codecs.wireEnum("VectorDocumentType", values)
}

/**
 * A filterable metadata field. The wire value is the field name in [[VectorMetadata]], so a filter
 * term and the metadata it selects on cannot drift apart.
 *
 * @param rangeCapable
 *   true for the numeric fields a [[VectorFilterRange]] may bound
 */
enum VectorFilterField(val wire: String, val rangeCapable: Boolean) extends WireEnum {
  case DocumentType extends VectorFilterField("documentType", false)
  case SubjectId extends VectorFilterField("subjectId", false)
  case ResearcherId extends VectorFilterField("researcherId", false)
  case CoResearcherId extends VectorFilterField("coResearcherId", false)
  case CommunityId extends VectorFilterField("communityId", false)
  case WorkId extends VectorFilterField("workId", false)
  case VenueId extends VectorFilterField("venueId", false)
  case TopicId extends VectorFilterField("topicId", false)
  case InstitutionId extends VectorFilterField("institutionId", false)
  case Source extends VectorFilterField("source", false)
  case WindowStartYear extends VectorFilterField("windowStartYear", true)
  case WindowEndYear extends VectorFilterField("windowEndYear", true)
  case PathLength extends VectorFilterField("pathLength", true)
  case IdentityPolicyVersion extends VectorFilterField("identityPolicyVersion", false)
  case GraphPolicyVersion extends VectorFilterField("graphPolicyVersion", false)
  case RunId extends VectorFilterField("runId", false)
}

object VectorFilterField {
  given ReadWriter[VectorFilterField] = Codecs.wireEnum("VectorFilterField", values)

  /** The fields every index must keep filterable: provenance and the document class. */
  val Always: Vector[VectorFilterField] = Vector(DocumentType, SubjectId, RunId)
}

/**
 * The five required vector indexes (spec, "S3 Vectors design"). The wire value is the index's
 * logical name, the same string configuration carries under `s3Vectors.indexes.*`. Population is
 * stage S09; this enum only fixes the names, the document class and the filter coverage.
 *
 * @param filterFields
 *   every metadata field the index must keep filterable, covering researcher, year window, source,
 *   topic, institution, community and document type wherever a record of that index carries them
 */
enum VectorIndexName(
    val wire: String,
    val documentType: VectorDocumentType,
    val filterFields: Vector[VectorFilterField]
) extends WireEnum {
  case ResearcherProfileV1
      extends VectorIndexName(
        "researcher-profile-v1",
        VectorDocumentType.ResearcherProfile,
        Vector(
          VectorFilterField.DocumentType,
          VectorFilterField.SubjectId,
          VectorFilterField.ResearcherId,
          VectorFilterField.WindowStartYear,
          VectorFilterField.WindowEndYear,
          VectorFilterField.TopicId,
          VectorFilterField.InstitutionId,
          VectorFilterField.Source,
          VectorFilterField.RunId
        )
      )
  case CollaborationCommunityV1
      extends VectorIndexName(
        "collaboration-community-v1",
        VectorDocumentType.CollaborationCommunity,
        Vector(
          VectorFilterField.DocumentType,
          VectorFilterField.SubjectId,
          VectorFilterField.CommunityId,
          VectorFilterField.WindowStartYear,
          VectorFilterField.WindowEndYear,
          VectorFilterField.TopicId,
          VectorFilterField.InstitutionId,
          VectorFilterField.Source,
          VectorFilterField.RunId
        )
      )
  case PaperAbstractV1
      extends VectorIndexName(
        "paper-abstract-v1",
        VectorDocumentType.PaperAbstract,
        Vector(
          VectorFilterField.DocumentType,
          VectorFilterField.SubjectId,
          VectorFilterField.WorkId,
          VectorFilterField.VenueId,
          VectorFilterField.TopicId,
          VectorFilterField.Source,
          VectorFilterField.WindowStartYear,
          VectorFilterField.WindowEndYear,
          VectorFilterField.RunId
        )
      )
  case CollaborationPathV1
      extends VectorIndexName(
        "collaboration-path-v1",
        VectorDocumentType.CollaborationPath,
        Vector(
          VectorFilterField.DocumentType,
          VectorFilterField.SubjectId,
          VectorFilterField.ResearcherId,
          VectorFilterField.CoResearcherId,
          VectorFilterField.PathLength,
          VectorFilterField.WindowStartYear,
          VectorFilterField.WindowEndYear,
          VectorFilterField.RunId
        )
      )
  case TopicInstitutionSummaryV1
      extends VectorIndexName(
        "topic-institution-summary-v1",
        VectorDocumentType.TopicInstitutionSummary,
        Vector(
          VectorFilterField.DocumentType,
          VectorFilterField.SubjectId,
          VectorFilterField.TopicId,
          VectorFilterField.InstitutionId,
          VectorFilterField.Source,
          VectorFilterField.WindowStartYear,
          VectorFilterField.WindowEndYear,
          VectorFilterField.RunId
        )
      )
}

object VectorIndexName {
  given ReadWriter[VectorIndexName] = Codecs.wireEnum("VectorIndexName", values)

  /** The index that stores one document class. */
  def of(documentType: VectorDocumentType): VectorIndexName =
    values.find(_.documentType == documentType).get
}

/**
 * The compact, filterable metadata stored next to one vector. It supports filtering, provenance and
 * source retrieval, and nothing else: the text itself is in ordinary object storage
 * ([[VectorRecord.textPointer]]).
 *
 * Exact collaboration counts, edge weights, communities, path hops and bridge scores are NOT
 * metadata: they come from the graph store, the operational tables or the Spark outputs, never from
 * vector similarity (spec, "S3 Vectors design").
 *
 * @param subjectId
 *   the identifier of the thing described: a researcher, community, work, path, topic or
 *   institution id, matching `documentType`
 * @param researcherId
 *   for a path, the FIRST researcher of the canonical pair; `coResearcherId` is the second, and the
 *   two are in canonical undirected order, as the path id is
 * @param windowStartYear
 *   closed window of the described graph state. For a paper this is the publication year in both
 *   fields.
 * @param attributes
 *   extra compact values; capped by [[VectorMetadata.MaxValueChars]] and
 *   [[VectorMetadata.MaxAttributeEntries]]. Never a place for text: use the text pointer.
 */
@allowUnknownKeys(false)
final case class VectorMetadata(
    documentType: VectorDocumentType,
    subjectId: String,
    researcherId: Option[String],
    coResearcherId: Option[String],
    communityId: Option[String],
    workId: Option[String],
    venueId: Option[String],
    topicId: Option[String],
    institutionId: Option[String],
    source: Option[SourceType],
    windowStartYear: Option[Int],
    windowEndYear: Option[Int],
    pathLength: Option[Int],
    identityPolicyVersion: String,
    graphPolicyVersion: String,
    runId: String,
    attributes: Map[String, String]
) {

  /** The value a filter term selects on, or `None` when this record does not carry the field. */
  def filterValue(field: VectorFilterField): Option[String] = field match {
    case VectorFilterField.DocumentType => Option(documentType).map(_.wire)
    case VectorFilterField.SubjectId => Option(subjectId)
    case VectorFilterField.ResearcherId => Option(researcherId).flatten
    case VectorFilterField.CoResearcherId => Option(coResearcherId).flatten
    case VectorFilterField.CommunityId => Option(communityId).flatten
    case VectorFilterField.WorkId => Option(workId).flatten
    case VectorFilterField.VenueId => Option(venueId).flatten
    case VectorFilterField.TopicId => Option(topicId).flatten
    case VectorFilterField.InstitutionId => Option(institutionId).flatten
    case VectorFilterField.Source => Option(source).flatten.map(_.wire)
    case VectorFilterField.WindowStartYear => Option(windowStartYear).flatten.map(_.toString)
    case VectorFilterField.WindowEndYear => Option(windowEndYear).flatten.map(_.toString)
    case VectorFilterField.PathLength => Option(pathLength).flatten.map(_.toString)
    case VectorFilterField.IdentityPolicyVersion => Option(identityPolicyVersion)
    case VectorFilterField.GraphPolicyVersion => Option(graphPolicyVersion)
    case VectorFilterField.RunId => Option(runId)
  }

  /** Total characters of every stored value, the measure the total cap applies to. */
  def sizeChars: Int = {
    val fields = VectorFilterField.values.toVector.flatMap(filterValue).map(_.length).sum
    val extra = Option(attributes)
      .getOrElse(Map.empty)
      .toVector
      .map((k, v) => Option(k).map(_.length).getOrElse(0) + Option(v).map(_.length).getOrElse(0))
      .sum
    fields + extra
  }
}

object VectorMetadata {

  /** Longest accepted attribute key or value. Anything longer belongs in the text store. */
  val MaxValueChars = 128
  val MaxAttributeEntries = 8
  val MaxTotalChars = 1024

  /** The fields a record of each document class must carry, besides the always-present ones. */
  def requiredFields(t: VectorDocumentType): Vector[VectorFilterField] = t match {
    case VectorDocumentType.ResearcherProfile =>
      Vector(
        VectorFilterField.ResearcherId,
        VectorFilterField.WindowStartYear,
        VectorFilterField.WindowEndYear
      )
    case VectorDocumentType.CollaborationCommunity =>
      Vector(
        VectorFilterField.CommunityId,
        VectorFilterField.WindowStartYear,
        VectorFilterField.WindowEndYear
      )
    case VectorDocumentType.PaperAbstract =>
      Vector(
        VectorFilterField.WorkId,
        VectorFilterField.WindowStartYear,
        VectorFilterField.WindowEndYear
      )
    case VectorDocumentType.CollaborationPath =>
      Vector(
        VectorFilterField.ResearcherId,
        VectorFilterField.CoResearcherId,
        VectorFilterField.PathLength,
        VectorFilterField.WindowStartYear,
        VectorFilterField.WindowEndYear
      )
    case VectorDocumentType.TopicInstitutionSummary => Vector.empty
  }

  /** The id shapes `subjectId` may take for each document class. */
  def subjectKinds(t: VectorDocumentType): Vector[IdKind] = t match {
    case VectorDocumentType.ResearcherProfile => Vector(IdKind.Researcher)
    case VectorDocumentType.CollaborationCommunity => Vector(IdKind.Community)
    case VectorDocumentType.PaperAbstract => Vector(IdKind.Work)
    case VectorDocumentType.CollaborationPath => Vector(IdKind.Path)
    case VectorDocumentType.TopicInstitutionSummary =>
      Vector(IdKind.Topic, IdKind.Institution)
  }

  private def capped(value: String, path: String): Errors =
    check(
      value == null || value.length <= MaxValueChars,
      path,
      ErrorCode.Invariant,
      s"at most $MaxValueChars characters, got ${Option(value).map(_.length).getOrElse(0)}; " +
        "long text belongs in the object store, referenced by VectorRecord.textPointer"
    )

  given Validator[VectorMetadata] = Validator.instance { m =>
    val t = m.documentType
    val attrs = Option(m.attributes).getOrElse(Map.empty)
    present(t, "documentType") ++
      (if (t == null) nonBlank(m.subjectId, "subjectId")
       else anyId(m.subjectId, subjectKinds(t), "subjectId")) ++
      optId(m.researcherId, IdKind.Researcher, "researcherId") ++
      optId(m.coResearcherId, IdKind.Researcher, "coResearcherId") ++
      optId(m.communityId, IdKind.Community, "communityId") ++
      optId(m.workId, IdKind.Work, "workId") ++
      optId(m.venueId, IdKind.Venue, "venueId") ++
      optId(m.topicId, IdKind.Topic, "topicId") ++
      optId(m.institutionId, IdKind.Institution, "institutionId") ++
      present(m.source, "source") ++
      optYear(m.windowStartYear, "windowStartYear") ++
      optYear(m.windowEndYear, "windowEndYear") ++
      check(
        Option(m.windowStartYear).flatten.isDefined == Option(m.windowEndYear).flatten.isDefined,
        "windowEndYear",
        ErrorCode.Invariant,
        "a window needs both years or neither"
      ) ++
      ((Option(m.windowStartYear).flatten, Option(m.windowEndYear).flatten) match {
        case (Some(s), Some(e)) =>
          check(
            s <= e,
            "windowStartYear",
            ErrorCode.TimeWindow,
            s"start year $s is after end year $e"
          )
        case _ => ok
      }) ++
      present(m.pathLength, "pathLength") ++
      Option(m.pathLength).flatten.toVector.flatMap(p => positive(p.toLong, "pathLength")) ++
      policies(m.identityPolicyVersion, m.graphPolicyVersion) ++
      id(m.runId, IdKind.Run, "runId") ++
      stringMap(m.attributes, "attributes") ++
      check(
        attrs.size <= MaxAttributeEntries,
        "attributes",
        ErrorCode.Invariant,
        s"at most $MaxAttributeEntries entries, got ${attrs.size}"
      ) ++
      attrs.toVector
        .sortBy(_._1)
        .flatMap((k, v) => capped(k, "attributes.<key>") ++ capped(v, s"attributes.$k")) ++
      check(
        m.sizeChars <= MaxTotalChars,
        "attributes",
        ErrorCode.Invariant,
        s"metadata holds ${m.sizeChars} characters, at most $MaxTotalChars are allowed; " +
          "long text belongs in the object store, referenced by VectorRecord.textPointer"
      ) ++
      (if (t == null) ok
       else
         requiredFields(t).flatMap(f =>
           check(
             m.filterValue(f).isDefined,
             f.wire,
             ErrorCode.Missing,
             s"${t.wire} metadata must carry ${f.wire}"
           )
         ) ++
           (if (t == VectorDocumentType.TopicInstitutionSummary)
              check(
                Option(m.topicId).flatten.isDefined || Option(m.institutionId).flatten.isDefined,
                "topicId",
                ErrorCode.Missing,
                "a topic-institution summary must carry topicId or institutionId"
              )
            else ok) ++
           (if (t == VectorDocumentType.CollaborationPath)
              (
                Option(m.researcherId).flatten,
                Option(m.coResearcherId).flatten
              ) match {
                case (Some(a), Some(b)) => pairOrder(a, b, "coResearcherId")
                case _ => ok
              }
            else ok))
  }
  given ReadWriter[VectorMetadata] = Codecs.validated(macroRW[VectorMetadata])
}

/**
 * One vector of one index: its stable key, its filterable metadata, the pointer to the text it was
 * generated from, and the embedding once stage S08 has produced one.
 *
 * @param vectorKey
 *   the stable key, equal to the [[SemanticSummary.summaryId]] of the text (`prf:` or `chk:`), so
 *   loading the same summary twice addresses the same vector
 * @param textPointer
 *   REQUIRED pointer to the authoritative text in ordinary object storage, with its content hash
 * @param embedding
 *   the vector itself; absent until embeddings exist (stage S08). Present exactly when
 *   `embeddingModelId` is present: a vector without its model is not auditable.
 */
@allowUnknownKeys(false)
final case class VectorRecord(
    schemaVersion: Int,
    vectorKey: String,
    indexName: VectorIndexName,
    metadata: VectorMetadata,
    textPointer: ObjectPointer,
    embedding: Option[Vector[Double]],
    embeddingModelId: Option[String],
    provenance: Provenance
) {
  def dimension: Option[Int] = Option(embedding).flatten.map(_.size)
}

object VectorRecord {
  val family: SchemaFamily = SchemaFamily.VectorRecordV

  /** Largest batch a vector upsert may carry; a larger batch is an invalid request. */
  val MaxBatchRecords = 500

  given Validator[VectorRecord] = Validator.instance { v =>
    val embedding = Option(v.embedding).flatten
    schemaVersion(v.schemaVersion, family) ++
      anyId(v.vectorKey, Seq(IdKind.Profile, IdKind.Chunk), "vectorKey") ++
      present(v.indexName, "indexName") ++
      nested(v.metadata, "metadata") ++
      (if (v.indexName == null || v.metadata == null) ok
       else
         check(
           v.metadata.documentType == v.indexName.documentType,
           "metadata",
           ErrorCode.Invariant,
           s"index ${v.indexName.wire} stores ${v.indexName.documentType.wire} documents"
         )) ++
      nested(v.textPointer, "textPointer") ++
      present(v.embedding, "embedding") ++
      embedding.toVector.flatMap(e =>
        check(e.nonEmpty, "embedding", ErrorCode.Missing, "must not be empty") ++
          e.zipWithIndex.flatMap((x, i) => finite(x, s"embedding[$i]"))
      ) ++
      optVersionLabel(v.embeddingModelId, "embeddingModelId") ++
      check(
        embedding.isDefined == Option(v.embeddingModelId).flatten.isDefined,
        "embeddingModelId",
        ErrorCode.Invariant,
        "an embedding and its model identifier are present together or not at all"
      ) ++
      nested(v.provenance, "provenance")
  }
  given ReadWriter[VectorRecord] = Codecs.validated(macroRW[VectorRecord])
}

/**
 * The specification of one vector index: where it lives, how wide its vectors are, how distance is
 * measured, and which metadata fields stay filterable.
 *
 * @param vectorBucket
 *   logical vector-bucket name from configuration, never an ARN or endpoint
 * @param filterableMetadataFields
 *   at least every field of [[VectorIndexName.filterFields]]; more is allowed
 */
@allowUnknownKeys(false)
final case class VectorIndexSpec(
    schemaVersion: Int,
    indexName: VectorIndexName,
    vectorBucket: String,
    dimension: Int,
    distanceMetric: DistanceMetric,
    filterableMetadataFields: Vector[VectorFilterField],
    embeddingModelId: Option[String],
    provenance: Provenance
)

object VectorIndexSpec {
  val family: SchemaFamily = SchemaFamily.VectorIndexSpecV

  given Validator[VectorIndexSpec] = Validator.instance { s =>
    val declared = Option(s.filterableMetadataFields).getOrElse(Vector.empty).toSet
    schemaVersion(s.schemaVersion, family) ++
      present(s.indexName, "indexName") ++
      LoadSupport.logicalName(s.vectorBucket, "vectorBucket") ++
      check(
        s.dimension >= 1,
        "dimension",
        ErrorCode.NumericRange,
        s"must be >= 1, got ${s.dimension}"
      ) ++
      present(s.distanceMetric, "distanceMetric") ++
      nonEmpty(s.filterableMetadataFields, "filterableMetadataFields") ++
      distinct(s.filterableMetadataFields, "filterableMetadataFields") ++
      (if (s.indexName == null) ok
       else
         check(
           s.indexName.filterFields.forall(declared.contains),
           "filterableMetadataFields",
           ErrorCode.Missing,
           s"index ${s.indexName.wire} must keep these fields filterable: " +
             s.indexName.filterFields.map(_.wire).mkString(", ")
         )) ++
      optVersionLabel(s.embeddingModelId, "embeddingModelId") ++
      nested(s.provenance, "provenance")
  }
  given ReadWriter[VectorIndexSpec] = Codecs.validated(macroRW[VectorIndexSpec])
}

/** A metadata equality filter: the field's value must be one of `values`. */
@allowUnknownKeys(false)
final case class VectorFilterTerm(field: VectorFilterField, values: Vector[String])

object VectorFilterTerm {
  given Validator[VectorFilterTerm] = Validator.instance { t =>
    present(t.field, "field") ++ nonEmpty(t.values, "values") ++
      nonBlankAll(t.values, "values") ++ distinct(t.values, "values") ++
      Option(t.values).toVector.flatten.zipWithIndex.flatMap((v, i) =>
        check(
          v.length <= VectorMetadata.MaxValueChars,
          s"values[$i]",
          ErrorCode.Invariant,
          s"at most ${VectorMetadata.MaxValueChars} characters"
        )
      )
  }
  given ReadWriter[VectorFilterTerm] = Codecs.validated(macroRW[VectorFilterTerm])
}

/** A closed numeric range on a range-capable metadata field; at least one bound is present. */
@allowUnknownKeys(false)
final case class VectorFilterRange(
    field: VectorFilterField,
    fromInclusive: Option[Long],
    toInclusive: Option[Long]
)

object VectorFilterRange {
  given Validator[VectorFilterRange] = Validator.instance { r =>
    present(r.field, "field") ++
      (if (r.field == null) ok
       else
         check(
           r.field.rangeCapable,
           "field",
           ErrorCode.Invariant,
           s"${r.field.wire} is not a numeric field"
         )) ++
      present(r.fromInclusive, "fromInclusive") ++ present(r.toInclusive, "toInclusive") ++
      check(
        Option(r.fromInclusive).flatten.isDefined || Option(r.toInclusive).flatten.isDefined,
        "fromInclusive",
        ErrorCode.Missing,
        "a range needs at least one bound"
      ) ++
      ((Option(r.fromInclusive).flatten, Option(r.toInclusive).flatten) match {
        case (Some(a), Some(b)) =>
          check(a <= b, "fromInclusive", ErrorCode.NumericRange, s"$a is greater than $b")
        case _ => ok
      })
  }
  given ReadWriter[VectorFilterRange] = Codecs.validated(macroRW[VectorFilterRange])
}

/**
 * A metadata filter: equality terms and numeric ranges, combined with AND. [[matches]] is the
 * filter semantics every adapter and every local fake must implement, so a test of a fake is a test
 * of the contract.
 */
@allowUnknownKeys(false)
final case class VectorFilter(terms: Vector[VectorFilterTerm], ranges: Vector[VectorFilterRange]) {

  /** True when `metadata` satisfies every term and every range. */
  def matches(metadata: VectorMetadata): Boolean =
    metadata != null &&
      Option(terms).getOrElse(Vector.empty).forall { t =>
        metadata.filterValue(t.field).exists(v => t.values.contains(v))
      } &&
      Option(ranges).getOrElse(Vector.empty).forall { r =>
        metadata.filterValue(r.field).flatMap(_.toLongOption).exists { v =>
          r.fromInclusive.forall(_ <= v) && r.toInclusive.forall(v <= _)
        }
      }

  /** Every field this filter selects on. */
  def fields: Vector[VectorFilterField] =
    (Option(terms).getOrElse(Vector.empty).map(_.field) ++
      Option(ranges).getOrElse(Vector.empty).map(_.field)).distinct
}

object VectorFilter {
  val empty: VectorFilter = VectorFilter(Vector.empty, Vector.empty)

  given Validator[VectorFilter] = Validator.instance { f =>
    val all = Option(f.terms).getOrElse(Vector.empty).map(_.field) ++
      Option(f.ranges).getOrElse(Vector.empty).map(_.field)
    eachNested(f.terms, "terms") ++ eachNested(f.ranges, "ranges") ++
      check(
        all.distinct.size == all.size,
        "terms",
        ErrorCode.Invariant,
        "a field may be filtered once"
      )
  }
  given ReadWriter[VectorFilter] = Codecs.validated(macroRW[VectorFilter])
}

/**
 * One similarity query: the query vector, how many matches to return, and the metadata filter. The
 * filter may only name fields the index keeps filterable ([[VectorIndexName.filterFields]]).
 */
@allowUnknownKeys(false)
final case class VectorQuery(
    indexName: VectorIndexName,
    queryVector: Vector[Double],
    topK: Int,
    filter: VectorFilter,
    includeMetadata: Boolean
)

object VectorQuery {
  val MaxTopK = 1000

  given Validator[VectorQuery] = Validator.instance { q =>
    present(q.indexName, "indexName") ++
      nonEmpty(q.queryVector, "queryVector") ++
      Option(q.queryVector).toVector.flatten.zipWithIndex.flatMap((x, i) =>
        finite(x, s"queryVector[$i]")
      ) ++
      positive(q.topK.toLong, "topK") ++
      check(
        q.topK <= MaxTopK,
        "topK",
        ErrorCode.NumericRange,
        s"must be <= $MaxTopK, got ${q.topK}"
      ) ++
      nested(q.filter, "filter") ++
      (if (q.indexName == null || q.filter == null) ok
       else
         q.filter.fields.flatMap(f =>
           check(
             q.indexName.filterFields.contains(f),
             "filter",
             ErrorCode.Invariant,
             s"index ${q.indexName.wire} does not keep ${f.wire} filterable"
           )
         ))
  }
  given ReadWriter[VectorQuery] = Codecs.validated(macroRW[VectorQuery])
}

/**
 * One match of a vector query.
 *
 * @param score
 *   the store's raw score for the index's [[DistanceMetric]]: cosine similarity lies in [-1, 1] and
 *   Euclidean distance is >= 0, so this contract requires only a finite number. Normalizing a score
 *   into a retrieval relevance is the fusion policy's job, not the store's.
 */
@allowUnknownKeys(false)
final case class VectorMatch(
    vectorKey: String,
    score: Double,
    metadata: Option[VectorMetadata],
    textPointer: Option[ObjectPointer]
)

object VectorMatch {
  given Validator[VectorMatch] = Validator.instance { m =>
    anyId(m.vectorKey, Seq(IdKind.Profile, IdKind.Chunk), "vectorKey") ++
      finite(m.score, "score") ++
      optNested(m.metadata, "metadata") ++
      optNested(m.textPointer, "textPointer")
  }
  given ReadWriter[VectorMatch] = Codecs.validated(macroRW[VectorMatch])
}

/**
 * The result of one batched vector upsert: how every accepted vector was written, and every vector
 * the batch refused. A refused vector is REPORTED, never silently dropped.
 */
@allowUnknownKeys(false)
final case class VectorBatchResult(
    indexName: VectorIndexName,
    requested: Long,
    outcomes: IdempotencyCounts,
    rejected: Vector[LoadRejection]
) {

  /** True when the batch wrote nothing and refused nothing. */
  def isNoOp: Boolean =
    Option(rejected).forall(_.isEmpty) && outcomes.isNoOp && outcomes.unchanged == requested
}

object VectorBatchResult {
  given Validator[VectorBatchResult] = Validator.instance { r =>
    present(r.indexName, "indexName") ++ nonNegative(r.requested, "requested") ++
      nested(r.outcomes, "outcomes") ++ eachNested(r.rejected, "rejected") ++
      (if (r.outcomes == null || r.rejected == null) ok
       else
         check(
           r.outcomes.total + r.rejected.size.toLong == r.requested,
           "outcomes",
           ErrorCode.Invariant,
           s"every requested vector is written or rejected: ${r.outcomes.total} outcomes and " +
             s"${r.rejected.size} rejections for ${r.requested} requested"
         )) ++
      check(
        r.requested <= VectorRecord.MaxBatchRecords,
        "requested",
        ErrorCode.Invariant,
        s"a batch holds at most ${VectorRecord.MaxBatchRecords} vectors, got ${r.requested}"
      )
  }
  given ReadWriter[VectorBatchResult] = Codecs.validated(macroRW[VectorBatchResult])
}
