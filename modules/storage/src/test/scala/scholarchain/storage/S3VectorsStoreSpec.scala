package scholarchain.storage

import org.scalatest.freespec.AnyFreeSpec
import org.scalatest.matchers.should.Matchers
import scholarchain.core.Fixtures
import scholarchain.core.model.{
  DistanceMetric,
  IdempotencyOutcome,
  LoadRejectionReason,
  ObjectPointer,
  VectorFilter,
  VectorFilterField,
  VectorFilterRange,
  VectorFilterTerm,
  VectorIndexName,
  VectorMetadata,
  VectorQuery,
  VectorRecord
}
import scholarchain.core.ports.*
import scholarchain.storage.fakes.{FakeS3Client, FakeS3VectorsClient}
import scholarchain.storage.s3.S3ObjectStore
import scholarchain.storage.vectors.{S3VectorsStore, VectorMetadataCodec}

/**
 * The vector tier: the index abstractions, the batched idempotent upsert, the filtered query, and
 * the gate that keeps long text out of vector metadata.
 */
final class S3VectorsStoreSpec extends AnyFreeSpec with Matchers {
  private val vectorBucket = "scholarchain-summaries"
  private val specBucket = "scholarchain-graph"

  private def fixture(policy: RetryPolicy = RetryPolicy.default) = {
    val s3 = new FakeS3Client
    val objectStore = new S3ObjectStore(s3, policy)
    val vectorsClient = new FakeS3VectorsClient
    (
      s3,
      vectorsClient,
      new S3VectorsStore(vectorBucket, vectorsClient, objectStore, specBucket, policy)
    )
  }

  private val spec = Fixtures.vectorIndexSpec.copy(vectorBucket = vectorBucket)
  private val record = Fixtures.vectorRecord

  "an index is created once, and creating it again reports UNCHANGED" in {
    val (_, client, store) = fixture()
    val first = store.createIndex(spec).toOption.get
    first.outcome shouldBe IdempotencyOutcome.Inserted
    first.vectorCount shouldBe Some(0L)
    val second = store.createIndex(spec).toOption.get
    second.outcome shouldBe IdempotencyOutcome.Unchanged
    client.createCalls.get() shouldBe 1
    client.indexCount shouldBe 1
  }

  "an index of the same name with another dimension is refused and nothing is touched" in {
    val (_, client, store) = fixture()
    client.preCreate(vectorBucket, spec.indexName.wire, 1024, "cosine")
    val error = store.createIndex(spec).left.toOption.get
    error.kind shouldBe StorageErrorKind.ConditionFailed
    error.detail should include("no vector was touched")
    client.createCalls.get() shouldBe 0
  }

  "the index specification is stored with its provenance and read back by describe" in {
    val (s3, _, store) = fixture()
    val _ = store.createIndex(spec).toOption.get
    val described = store.describeIndex(spec.indexName).toOption.get
    described.spec shouldBe spec
    described.spec.provenance shouldBe spec.provenance
    s3.count(specBucket, "graph/v1/vector-index/") shouldBe 1
  }

  "describing an index that does not exist is NOT_FOUND" in {
    val (_, _, store) = fixture()
    store
      .describeIndex(VectorIndexName.PaperAbstractV1)
      .left
      .toOption
      .get
      .kind shouldBe StorageErrorKind.NotFound
  }

  "a vector is written once, and upserting the same batch again changes nothing" in {
    val (_, client, store) = fixture()
    val _ = store.createIndex(spec).toOption.get
    val first = store.upsert(spec.indexName, Vector(record)).toOption.get
    first.outcomes.inserted shouldBe 1L
    first.rejected shouldBe empty
    val second = store.upsert(spec.indexName, Vector(record)).toOption.get
    second.isNoOp shouldBe true
    second.outcomes.unchanged shouldBe 1L
    client.putCalls.get() shouldBe 1
    client.vectorCount(vectorBucket, spec.indexName.wire) shouldBe 1
  }

  "a vector key present with another embedding is a CONFLICT and is left untouched" in {
    val (_, client, store) = fixture()
    val _ = store.createIndex(spec).toOption.get
    val _ = store.upsert(spec.indexName, Vector(record)).toOption.get
    val changed = record.copy(embedding = Some(Vector(0.9, 0.1, 0.0)))
    val result = store.upsert(spec.indexName, Vector(changed)).toOption.get
    result.outcomes.conflict shouldBe 1L
    result.outcomes.inserted shouldBe 0L
    client.putCalls.get() shouldBe 1
    client
      .storedVector(vectorBucket, spec.indexName.wire, record.vectorKey)
      .get
      .embedding
      .map(_.toDouble) shouldBe record.embedding.get
  }

  "the same vector key twice in one batch is reported as a duplicate" in {
    val (_, _, store) = fixture()
    val _ = store.createIndex(spec).toOption.get
    val result = store.upsert(spec.indexName, Vector(record, record)).toOption.get
    result.requested shouldBe 2L
    result.outcomes.inserted shouldBe 1L
    result.rejected.map(_.reason) shouldBe Vector(LoadRejectionReason.DuplicateKey)
  }

  "a vector without an embedding is refused with its reason, never written as a placeholder" in {
    val (_, client, store) = fixture()
    val _ = store.createIndex(spec).toOption.get
    val unembedded = record.copy(embedding = None, embeddingModelId = None)
    val result = store.upsert(spec.indexName, Vector(unembedded)).toOption.get
    result.outcomes.total shouldBe 0L
    result.rejected.size shouldBe 1
    result.rejected.head.detail should include("stage S08")
    client.putCalls.get() shouldBe 0
  }

  "a vector of another index is refused rather than written into the wrong index" in {
    val (_, _, store) = fixture()
    val _ = store.createIndex(spec).toOption.get
    val other = record.copy(
      indexName = VectorIndexName.PaperAbstractV1,
      metadata = record.metadata.copy(
        documentType = scholarchain.core.model.VectorDocumentType.PaperAbstract
      )
    )
    val result = store.upsert(spec.indexName, Vector(other)).toOption.get
    result.rejected.size shouldBe 1
    result.rejected.head.reason shouldBe LoadRejectionReason.ValidationFailure
  }

  "a batch larger than the bound is an invalid request and nothing is sent" in {
    val (_, client, store) = fixture()
    val many = Vector.tabulate(S3VectorsStore.MaxBatchRecords + 1)(_ => record)
    store.upsert(spec.indexName, many).left.toOption.get.kind shouldBe
      StorageErrorKind.InvalidRequest
    client.putCalls.get() shouldBe 0
  }

  "a throttled upsert is retried and then succeeds" in {
    val (_, client, store) = fixture(RetryPolicy(4, 0L, 0L))
    val _ = store.createIndex(spec).toOption.get
    client.failNextPuts(2)
    store.upsert(spec.indexName, Vector(record)).toOption.get.outcomes.inserted shouldBe 1L
    client.putCalls.get() shouldBe 3
  }

  "a query returns the matching vectors with their metadata and text pointer" in {
    val (_, _, store) = fixture()
    val _ = store.createIndex(spec).toOption.get
    val _ = store.upsert(spec.indexName, Vector(record)).toOption.get
    val query = VectorQuery(
      spec.indexName,
      record.embedding.get,
      5,
      VectorFilter(
        Vector(
          VectorFilterTerm(VectorFilterField.ResearcherId, Vector(Fixtures.ResearcherA))
        ),
        Vector(VectorFilterRange(VectorFilterField.WindowStartYear, Some(2020L), Some(2030L)))
      ),
      includeMetadata = true
    )
    val matches = store.query(query).toOption.get
    matches.size shouldBe 1
    matches.head.vectorKey shouldBe record.vectorKey
    matches.head.metadata.get.subjectId shouldBe record.metadata.subjectId
    matches.head.textPointer shouldBe Some(record.textPointer)
    matches.head.score should be > 0.9
  }

  "a filter that excludes the stored vector returns nothing" in {
    val (_, _, store) = fixture()
    val _ = store.createIndex(spec).toOption.get
    val _ = store.upsert(spec.indexName, Vector(record)).toOption.get
    val query = VectorQuery(
      spec.indexName,
      record.embedding.get,
      5,
      VectorFilter(
        Vector.empty,
        Vector(VectorFilterRange(VectorFilterField.WindowStartYear, Some(1990L), Some(1991L)))
      ),
      includeMetadata = true
    )
    store.query(query).toOption.get shouldBe empty
  }

  "a query naming a field the index does not keep filterable is refused" in {
    val (_, _, store) = fixture()
    val query = VectorQuery(
      VectorIndexName.ResearcherProfileV1,
      Vector(0.1, 0.2, 0.3),
      5,
      VectorFilter(
        Vector(VectorFilterTerm(VectorFilterField.PathLength, Vector("2"))),
        Vector.empty
      ),
      includeMetadata = true
    )
    store.query(query).left.toOption.get.kind shouldBe StorageErrorKind.InvalidRequest
  }

  // ---- the gate: long text never reaches vector metadata ---------------------------------------

  "the encoded metadata holds only the closed set of allowed keys" in {
    val encoded = VectorMetadataCodec.encodeJson(record).toOption.get
    encoded.value.keys.foreach(key =>
      withClue(s"key $key: ")(VectorMetadataCodec.isAllowedKey(key) shouldBe true)
    )
    // The text itself is nowhere in the metadata; only the three pointer values are.
    encoded.value.keys.toVector should contain allElementsOf Vector(
      VectorMetadataCodec.TextBucketKey,
      VectorMetadataCodec.TextKeyKey,
      VectorMetadataCodec.TextHashKey
    )
    ujson.write(encoded) should not include Fixtures.semanticSummary.text
  }

  "an oversize metadata value is refused, and the reason names the object store" in {
    val long = "x" * (VectorMetadata.MaxValueChars + 1)
    val oversize = record.copy(
      metadata = record.metadata.copy(attributes = Map("abstract" -> long))
    )
    val error = VectorMetadataCodec.encodeJson(oversize).left.toOption.get
    error.kind shouldBe StorageErrorKind.InvalidRequest
    error.detail should include("long text belongs in the object store")
  }

  "an oversize metadata record is refused by the upsert and reported as OVERSIZE" in {
    val (_, client, store) = fixture()
    val _ = store.createIndex(spec).toOption.get
    // Eight attributes at the per-value cap pass the per-value check and break the total cap.
    val attributes = (0 until VectorMetadata.MaxAttributeEntries)
      .map(i => s"k$i" -> ("y" * VectorMetadata.MaxValueChars))
      .toMap
    val oversize = record.copy(metadata = record.metadata.copy(attributes = attributes))
    val result = store.upsert(spec.indexName, Vector(oversize)).toOption.get
    result.rejected.size shouldBe 1
    result.rejected.head.reason shouldBe LoadRejectionReason.Oversize
    client.putCalls.get() shouldBe 0
  }

  "the index declares the reference and provenance keys as not filterable" in {
    val (_, client, store) = fixture()
    val _ = store.createIndex(spec).toOption.get
    val stored = client.indexCount
    stored shouldBe 1
    VectorMetadataCodec.NonFilterableKeys should contain(VectorMetadataCodec.TextKeyKey)
    VectorMetadataCodec.NonFilterableKeys should contain(VectorMetadataCodec.TextHashKey)
    VectorMetadataCodec.isFilterableKey(VectorMetadataCodec.TextKeyKey) shouldBe false
    VectorFilterField.values.foreach(field =>
      VectorMetadataCodec.isFilterableKey(field.wire) shouldBe true
    )
  }

  "metadata round trips through the document form" in {
    val document = VectorMetadataCodec.encode(record).toOption.get
    VectorMetadataCodec.decodeMetadata("index", document) shouldBe Right(record.metadata)
    VectorMetadataCodec.decodeTextPointer(document) shouldBe Some(record.textPointer)
  }

  "malformed stored metadata is refused rather than half read" in {
    val broken = VectorMetadataCodec.jsonToDocument(
      ujson.Obj(VectorFilterField.SubjectId.wire -> ujson.Str("not-a-researcher-id"))
    )
    VectorMetadataCodec
      .decodeMetadata("index", broken)
      .left
      .toOption
      .get
      .kind shouldBe StorageErrorKind.InvalidRequest
    VectorMetadataCodec.decodeTextPointer(broken) shouldBe None
  }

  "a range filter selects on a numeric field, and a term filter on a text field" in {
    val filter = VectorFilter(
      Vector(VectorFilterTerm(VectorFilterField.DocumentType, Vector("researcher-profile"))),
      Vector(VectorFilterRange(VectorFilterField.WindowEndYear, Some(2025L), Some(2025L)))
    )
    filter.matches(record.metadata) shouldBe true
    val other = VectorFilter(
      Vector.empty,
      Vector(VectorFilterRange(VectorFilterField.WindowEndYear, Some(2026L), None))
    )
    other.matches(record.metadata) shouldBe false
    // The fake decodes the wire filter back into the contract, so the two cannot drift apart.
    FakeS3VectorsClient
      .decodeFilter(VectorMetadataCodec.encodeFilter(filter))
      .matches(record.metadata) shouldBe true
    FakeS3VectorsClient
      .decodeFilter(VectorMetadataCodec.encodeFilter(other))
      .matches(record.metadata) shouldBe false
  }

  "every required index name, document class and filter field is covered" in {
    VectorIndexName.values.map(_.wire).toVector shouldBe Vector(
      "researcher-profile-v1",
      "collaboration-community-v1",
      "paper-abstract-v1",
      "collaboration-path-v1",
      "topic-institution-summary-v1"
    )
    VectorIndexName.values.foreach { index =>
      index.filterFields should contain(VectorFilterField.DocumentType)
      index.filterFields should contain(VectorFilterField.SubjectId)
      index.filterFields should contain(VectorFilterField.RunId)
      index.filterFields.foreach(field =>
        VectorMetadataCodec.isFilterableKey(field.wire) shouldBe true
      )
    }
  }

  "a vector record cannot carry text at all, only a required pointer to it" in {
    // The compiler enforces this: VectorRecord has no text field. What a test can check is that the
    // pointer is required and that it names an object key, so there is somewhere for text to live.
    record.textPointer shouldBe a[ObjectPointer]
    ObjectPointer.isValidKey(record.textPointer.objectKey) shouldBe true
    classOf[VectorRecord].getDeclaredFields.map(_.getName) should not contain "text"
  }

  "the metric name of each core distance metric is fixed" in {
    DistanceMetric.values.map(S3VectorsStore.metricOf).toVector shouldBe
      Vector("cosine", "euclidean")
  }
}
