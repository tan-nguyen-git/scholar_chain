package scholarchain.core

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.core.config.ScholarChainConfig
import scholarchain.core.model.*
import scholarchain.core.validation.{ErrorCode, Validation, Validator}

/**
 * Module contract tests for the vector-store contracts: the five required index names, the
 * filterable-metadata coverage, the metadata size caps that keep long text out of metadata, and the
 * vector record, query and batch-result contracts.
 */
class VectorContractSpec extends AnyFunSuite with Matchers {
  import Fixtures.*

  private def codesOf[A: Validator](a: A): Set[ErrorCode] =
    Validation.validate(a).fold(_.codes, _ => Set.empty)

  private def valid[A: Validator](a: A): Boolean = Validation.isValid(a)

  // ---- Index names and document classes ----------------------------------------------------------

  test("the five required index names are declared exactly as the spec names them") {
    VectorIndexName.values.map(_.wire).toVector shouldBe Vector(
      "researcher-profile-v1",
      "collaboration-community-v1",
      "paper-abstract-v1",
      "collaboration-path-v1",
      "topic-institution-summary-v1"
    )
    VectorIndexName.values.map(_.documentType).distinct.length shouldBe
      VectorIndexName.values.length
    for (name <- VectorIndexName.values) withClue(name.wire) {
      VectorIndexName.of(name.documentType) shouldBe name
    }
  }

  test("the configured index names are the declared index names") {
    val configured = Vector(
      "s3Vectors.indexes.researchers",
      "s3Vectors.indexes.communities",
      "s3Vectors.indexes.abstracts",
      "s3Vectors.indexes.paths",
      "s3Vectors.indexes.topicInstitutions"
    )
    configured.foreach(k => ScholarChainConfig.KeyNames should contain(k))
  }

  test("every index keeps the required filter fields, and the always-filterable ones") {
    for (name <- VectorIndexName.values) withClue(name.wire) {
      name.filterFields.distinct.size shouldBe name.filterFields.size
      VectorFilterField.Always.foreach(f => name.filterFields should contain(f))
      VectorMetadata
        .requiredFields(name.documentType)
        .foreach(f => name.filterFields should contain(f))
    }
    val researcherFields = VectorIndexName.ResearcherProfileV1.filterFields
    researcherFields should contain(VectorFilterField.ResearcherId)
    researcherFields should contain(VectorFilterField.WindowStartYear)
    researcherFields should contain(VectorFilterField.Source)
    researcherFields should contain(VectorFilterField.TopicId)
    researcherFields should contain(VectorFilterField.InstitutionId)
    VectorIndexName.CollaborationCommunityV1.filterFields should contain(
      VectorFilterField.CommunityId
    )
  }

  test("every filter field names a metadata field, and only year and hop fields are ranges") {
    VectorFilterField.values.map(_.wire).distinct.length shouldBe VectorFilterField.values.length
    VectorFilterField.values.filter(_.rangeCapable).map(_.wire).toSet shouldBe
      Set("windowStartYear", "windowEndYear", "pathLength")
  }

  // ---- Metadata ----------------------------------------------------------------------------------

  test("metadata carries the filter values the spec asks for") {
    valid(vectorMetadata) shouldBe true
    vectorMetadata.filterValue(VectorFilterField.DocumentType) shouldBe Some("researcher-profile")
    vectorMetadata.filterValue(VectorFilterField.ResearcherId) shouldBe Some(ResearcherA)
    vectorMetadata.filterValue(VectorFilterField.WindowStartYear) shouldBe Some("2024")
    vectorMetadata.filterValue(VectorFilterField.Source) shouldBe Some("DBLP")
    vectorMetadata.filterValue(VectorFilterField.CommunityId) shouldBe None
    vectorMetadata.filterValue(VectorFilterField.RunId) shouldBe Some(RunId)
  }

  test("long text cannot be stuffed into metadata: a value at the cap is kept, one above refused") {
    val atCap = vectorMetadata.copy(attributes = Map("note" -> "x" * VectorMetadata.MaxValueChars))
    valid(atCap) shouldBe true
    val aboveCap =
      vectorMetadata.copy(attributes = Map("note" -> "x" * (VectorMetadata.MaxValueChars + 1)))
    codesOf(aboveCap) shouldBe Set(ErrorCode.Invariant)
    Validation
      .validate(aboveCap)
      .fold(_.message, _ => "") should include("VectorRecord.textPointer")
    val longKey =
      vectorMetadata.copy(attributes = Map(("k" * (VectorMetadata.MaxValueChars + 1)) -> "v"))
    codesOf(longKey) shouldBe Set(ErrorCode.Invariant)
  }

  test("metadata is bounded in entry count and in total size") {
    val tooMany = vectorMetadata.copy(attributes =
      (1 to VectorMetadata.MaxAttributeEntries + 1).map(i => s"k$i" -> "v").toMap
    )
    codesOf(tooMany) shouldBe Set(ErrorCode.Invariant)
    val tooLarge = vectorMetadata.copy(attributes =
      (1 to VectorMetadata.MaxAttributeEntries)
        .map(i => s"k$i" -> "x" * VectorMetadata.MaxValueChars)
        .toMap
    )
    tooLarge.sizeChars should be > VectorMetadata.MaxTotalChars
    codesOf(tooLarge) shouldBe Set(ErrorCode.Invariant)
    vectorMetadata.sizeChars should be <= VectorMetadata.MaxTotalChars
  }

  test("each document class must carry the metadata its queries filter on") {
    codesOf(vectorMetadata.copy(researcherId = None)) shouldBe Set(ErrorCode.Missing)
    codesOf(
      vectorMetadata.copy(windowStartYear = None, windowEndYear = None)
    ) shouldBe Set(ErrorCode.Missing)
    val community = vectorMetadata.copy(
      documentType = VectorDocumentType.CollaborationCommunity,
      subjectId = communityMembership.communityId,
      researcherId = None,
      communityId = Some(communityMembership.communityId)
    )
    valid(community) shouldBe true
    codesOf(community.copy(communityId = None)) shouldBe Set(ErrorCode.Missing)
    val topicMeta = vectorMetadata.copy(
      documentType = VectorDocumentType.TopicInstitutionSummary,
      subjectId = Fixtures.topic.topicId,
      researcherId = None,
      topicId = Some(Fixtures.topic.topicId)
    )
    valid(topicMeta) shouldBe true
    codesOf(topicMeta.copy(topicId = None, institutionId = None)) shouldBe Set(ErrorCode.Missing)
  }

  test("a path's two researchers are stored in canonical undirected order") {
    val pair = Vector(ResearcherA, ResearcherB).sorted
    val path = vectorMetadata.copy(
      documentType = VectorDocumentType.CollaborationPath,
      subjectId = coauthorPath.pathId,
      researcherId = Some(pair.head),
      coResearcherId = Some(pair.last),
      pathLength = Some(2)
    )
    valid(path) shouldBe true
    codesOf(
      path.copy(researcherId = Some(pair.last), coResearcherId = Some(pair.head))
    ) shouldBe Set(ErrorCode.PairOrder)
    codesOf(path.copy(pathLength = Some(0))) shouldBe Set(ErrorCode.NumericRange)
    codesOf(path.copy(pathLength = None)) shouldBe Set(ErrorCode.Missing)
  }

  test("metadata refuses a subject of the wrong shape, a bad window or a bad identifier") {
    codesOf(vectorMetadata.copy(subjectId = Work1)) shouldBe Set(ErrorCode.MalformedId)
    codesOf(vectorMetadata.copy(windowEndYear = None)) should contain(ErrorCode.Invariant)
    codesOf(
      vectorMetadata.copy(windowStartYear = Some(2025), windowEndYear = Some(2024))
    ) shouldBe Set(ErrorCode.TimeWindow)
    codesOf(vectorMetadata.copy(topicId = Some("not-a-topic-id"))) shouldBe
      Set(ErrorCode.MalformedId)
    codesOf(vectorMetadata.copy(runId = "run-x")) shouldBe Set(ErrorCode.MalformedId)
    codesOf(vectorMetadata.copy(graphPolicyVersion = "")) should contain(ErrorCode.Blank)
    codesOf(vectorMetadata.copy(documentType = null)) should contain(ErrorCode.Missing)
  }

  // ---- Vector records ----------------------------------------------------------------------------

  test("a vector record points at its text instead of carrying it") {
    valid(vectorRecord) shouldBe true
    vectorRecord.textPointer.uri should startWith("s3://scholarchain-rag/")
    vectorRecord.textPointer.contentHash shouldBe semanticSummary.textHash
    vectorRecord.dimension shouldBe Some(3)
    vectorRecord.vectorKey shouldBe semanticSummary.summaryId
    codesOf(vectorRecord.copy(textPointer = null)) shouldBe Set(ErrorCode.Missing)
    codesOf(
      vectorRecord.copy(textPointer =
        ObjectPointer("scholarchain-rag", "profiles/a.json", "not-a-hash")
      )
    ) shouldBe Set(ErrorCode.MalformedId)
  }

  test("a vector without its model, or a model without its vector, is refused") {
    valid(vectorRecord.copy(embedding = None, embeddingModelId = None)) shouldBe true
    codesOf(vectorRecord.copy(embeddingModelId = None)) shouldBe Set(ErrorCode.Invariant)
    codesOf(vectorRecord.copy(embedding = None)) shouldBe Set(ErrorCode.Invariant)
    codesOf(vectorRecord.copy(embedding = Some(Vector.empty))) shouldBe Set(ErrorCode.Missing)
    codesOf(vectorRecord.copy(embedding = Some(Vector(0.1, Double.NaN)))) shouldBe
      Set(ErrorCode.NumericRange)
  }

  test("a vector record must match the document class of its index") {
    codesOf(vectorRecord.copy(indexName = VectorIndexName.PaperAbstractV1)) shouldBe
      Set(ErrorCode.Invariant)
    codesOf(vectorRecord.copy(vectorKey = RunId)) shouldBe Set(ErrorCode.MalformedId)
    codesOf(vectorRecord.copy(schemaVersion = 7)) shouldBe
      Set(ErrorCode.UnsupportedSchemaVersion)
    codesOf(vectorRecord.copy(provenance = null)) shouldBe Set(ErrorCode.Missing)
  }

  // ---- Index specification -----------------------------------------------------------------------

  test("an index specification fixes the dimension, the metric and the filterable fields") {
    valid(vectorIndexSpec) shouldBe true
    codesOf(vectorIndexSpec.copy(dimension = 0)) shouldBe Set(ErrorCode.NumericRange)
    codesOf(vectorIndexSpec.copy(vectorBucket = "Not_A_Bucket")) shouldBe
      Set(ErrorCode.MalformedId)
    codesOf(
      vectorIndexSpec.copy(filterableMetadataFields = Vector(VectorFilterField.DocumentType))
    ) shouldBe Set(ErrorCode.Missing)
    codesOf(vectorIndexSpec.copy(filterableMetadataFields = Vector.empty)) should contain(
      ErrorCode.Missing
    )
    codesOf(
      vectorIndexSpec.copy(filterableMetadataFields =
        vectorIndexSpec.filterableMetadataFields :+ VectorFilterField.DocumentType
      )
    ) shouldBe Set(ErrorCode.Invariant)
    codesOf(vectorIndexSpec.copy(embeddingModelId = Some("bad model"))) shouldBe
      Set(ErrorCode.MalformedId)
    valid(
      vectorIndexSpec.copy(
        distanceMetric = DistanceMetric.Euclidean,
        filterableMetadataFields =
          vectorIndexSpec.filterableMetadataFields :+ VectorFilterField.VenueId
      )
    ) shouldBe true
  }

  // ---- Filters, queries and matches --------------------------------------------------------------

  test("a metadata filter selects exactly what its terms and ranges say") {
    val term = VectorFilterTerm(VectorFilterField.ResearcherId, Vector(ResearcherA, ResearcherB))
    val range = VectorFilterRange(VectorFilterField.WindowStartYear, Some(2020L), Some(2025L))
    val filter = VectorFilter(Vector(term), Vector(range))
    valid(filter) shouldBe true
    filter.matches(vectorMetadata) shouldBe true
    filter.fields shouldBe
      Vector(VectorFilterField.ResearcherId, VectorFilterField.WindowStartYear)
    VectorFilter(
      Vector(VectorFilterTerm(VectorFilterField.ResearcherId, Vector(ResearcherB))),
      Vector.empty
    ).matches(vectorMetadata) shouldBe false
    VectorFilter(Vector.empty, Vector(range.copy(fromInclusive = Some(2025L))))
      .matches(vectorMetadata) shouldBe false
    VectorFilter(
      Vector(VectorFilterTerm(VectorFilterField.CommunityId, Vector("cm:x"))),
      Vector.empty
    ).matches(vectorMetadata) shouldBe false
    VectorFilter.empty.matches(vectorMetadata) shouldBe true
    VectorFilter.empty.matches(null) shouldBe false
  }

  test("a filter refuses a repeated field, an empty term or a non-numeric range") {
    codesOf(
      VectorFilter(
        Vector(
          VectorFilterTerm(VectorFilterField.ResearcherId, Vector(ResearcherA)),
          VectorFilterTerm(VectorFilterField.ResearcherId, Vector(ResearcherB))
        ),
        Vector.empty
      )
    ) shouldBe Set(ErrorCode.Invariant)
    codesOf(VectorFilterTerm(VectorFilterField.ResearcherId, Vector.empty)) should contain(
      ErrorCode.Missing
    )
    codesOf(
      VectorFilterTerm(VectorFilterField.ResearcherId, Vector(ResearcherA, ResearcherA))
    ) shouldBe Set(ErrorCode.Invariant)
    codesOf(
      VectorFilterRange(VectorFilterField.ResearcherId, Some(1L), Some(2L))
    ) shouldBe Set(ErrorCode.Invariant)
    codesOf(VectorFilterRange(VectorFilterField.WindowStartYear, None, None)) shouldBe
      Set(ErrorCode.Missing)
    codesOf(
      VectorFilterRange(VectorFilterField.WindowStartYear, Some(2025L), Some(2024L))
    ) shouldBe Set(ErrorCode.NumericRange)
  }

  test("a query may only filter on fields its index keeps filterable") {
    val query = VectorQuery(
      VectorIndexName.ResearcherProfileV1,
      Vector(0.125, -0.25, 0.5),
      10,
      VectorFilter(
        Vector(VectorFilterTerm(VectorFilterField.ResearcherId, Vector(ResearcherA))),
        Vector.empty
      ),
      true
    )
    valid(query) shouldBe true
    codesOf(
      query.copy(filter =
        VectorFilter(
          Vector(VectorFilterTerm(VectorFilterField.VenueId, Vector("issn:0317-8471"))),
          Vector.empty
        )
      )
    ) shouldBe Set(ErrorCode.Invariant)
    codesOf(query.copy(topK = 0)) shouldBe Set(ErrorCode.NumericRange)
    codesOf(query.copy(topK = VectorQuery.MaxTopK + 1)) shouldBe Set(ErrorCode.NumericRange)
    codesOf(query.copy(queryVector = Vector.empty)) shouldBe Set(ErrorCode.Missing)
    codesOf(query.copy(queryVector = Vector(Double.PositiveInfinity))) shouldBe
      Set(ErrorCode.NumericRange)
  }

  test("a match carries the store's raw score and may carry metadata and the text pointer") {
    val m = VectorMatch(vectorRecord.vectorKey, 0.87, Some(vectorMetadata), Some(textPointer))
    valid(m) shouldBe true
    valid(m.copy(score = -1.0)) shouldBe true
    valid(m.copy(metadata = None, textPointer = None)) shouldBe true
    codesOf(m.copy(score = Double.NaN)) shouldBe Set(ErrorCode.NumericRange)
    codesOf(m.copy(vectorKey = "nope")) shouldBe Set(ErrorCode.MalformedId)
  }

  test("a batch result accounts for every requested vector and proves a no-op reload") {
    val written = VectorBatchResult(
      VectorIndexName.ResearcherProfileV1,
      3L,
      IdempotencyCounts(2L, 0L, 0L),
      Vector(loadRejection)
    )
    valid(written) shouldBe true
    written.isNoOp shouldBe false
    val reload = VectorBatchResult(
      VectorIndexName.ResearcherProfileV1,
      3L,
      IdempotencyCounts(0L, 3L, 0L),
      Vector.empty
    )
    valid(reload) shouldBe true
    reload.isNoOp shouldBe true
    codesOf(
      VectorBatchResult(
        VectorIndexName.ResearcherProfileV1,
        5L,
        IdempotencyCounts(1L, 1L, 0L),
        Vector.empty
      )
    ) shouldBe Set(ErrorCode.Invariant)
    codesOf(
      VectorBatchResult(
        VectorIndexName.ResearcherProfileV1,
        (VectorRecord.MaxBatchRecords + 1).toLong,
        IdempotencyCounts((VectorRecord.MaxBatchRecords + 1).toLong, 0L, 0L),
        Vector.empty
      )
    ) shouldBe Set(ErrorCode.Invariant)
  }
}
