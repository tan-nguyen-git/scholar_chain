package scholarchain.storage.embedding

import java.util.concurrent.atomic.AtomicInteger

import scholarchain.core.Fixtures
import scholarchain.core.ids.{CanonicalPair, StableIds}
import scholarchain.core.model.{
  DistanceMetric,
  EmbeddingModelVersion,
  EmbeddingProviderKind,
  EmbeddingWorkItem,
  ObjectPointer,
  SourceType,
  VectorDocumentType,
  VectorIndexName,
  VectorMetadata
}
import scholarchain.core.ports.{EmbeddingError, EmbeddingPort}
import scholarchain.core.validation.Validated
import scholarchain.storage.RetryPolicy
import scholarchain.storage.fakes.{FakeDynamoDbClient, FakeS3Client, FakeS3VectorsClient}
import scholarchain.storage.dynamodb.DynamoRunLedgerStore
import scholarchain.storage.s3.S3ObjectStore
import scholarchain.storage.vectors.S3VectorsStore

/** A tiny in-test embedder that implements the core port: a pure function of the text. */
final class TestEmbedder(val model: EmbeddingModelVersion) extends EmbeddingPort {
  val calls = new AtomicInteger(0)
  @volatile var transientFailures = 0
  @volatile var finalFailure = false

  def embed(texts: Vector[String]): Either[EmbeddingError, Vector[Vector[Double]]] = {
    calls.incrementAndGet()
    if (finalFailure) Left(EmbeddingError.of(retryable = false, "the model refused the input"))
    else if (transientFailures > 0) {
      transientFailures -= 1
      Left(EmbeddingError.of(retryable = true, "the model is busy"))
    } else Right(texts.map(vectorOf))
  }

  private def vectorOf(text: String): Vector[Double] = {
    val bytes = java.security.MessageDigest.getInstance("SHA-256").digest(text.getBytes("UTF-8"))
    val raw = Vector.tabulate(model.dimension)(i => (bytes(i % bytes.length) & 0xff) / 255.0 + 0.01)
    val norm = math.sqrt(raw.map(x => x * x).sum)
    raw.map(_ / norm)
  }
}

object TestEmbedder {
  def modelOf(version: String, dimension: Int): EmbeddingModelVersion =
    EmbeddingModelVersion(
      EmbeddingModelVersion.family.current,
      "test-embed",
      version,
      dimension,
      DistanceMetric.Cosine,
      EmbeddingProviderKind.LocalDeterministic,
      Fixtures.embedProv
    )
}

/** Hand-built core records for the storage tests; rag is not used. */
object EmbeddingKit {
  val TextBucket = "scholarchain-rag"
  val BaseVectorBucket = "scholarchain-summaries"
  val IdentityBucket = "scholarchain-graph"

  def model(version: String = "v1-d8", dimension: Int = 8): EmbeddingModelVersion =
    TestEmbedder.modelOf(version, dimension)

  private def hex(tag: String, n: Int): String =
    StableIds.sha256Hex(s"$tag:$n".getBytes("UTF-8"))

  private def researcher(n: Int): String =
    StableIds.unsafe(StableIds.scholarChainResearcherId("er-v1", s"fixture:r$n"))

  /** One document: the work item that embeds `text`, plus its filterable metadata. */
  final case class Doc(item: EmbeddingWorkItem, text: String, metadata: VectorMetadata) {
    def source: EmbeddingSource = EmbeddingSource(item, text)
  }

  def pointerOf(index: VectorIndexName, text: String): ObjectPointer = {
    val h = StableIds.textHash(text)
    ObjectPointer(TextBucket, s"embedding-text/${index.wire}/${h.stripPrefix("sha256:")}.txt", h)
  }

  /** The vector key of document `n` of `index`: `prf:` for profiles, `chk:` for the rest. */
  def keyOf(index: VectorIndexName, n: Int): String = index.documentType match {
    case VectorDocumentType.ResearcherProfile | VectorDocumentType.CollaborationCommunity =>
      "prf:" + hex(s"key-${index.wire}", n)
    case _ => "chk:" + hex(s"key-${index.wire}", n)
  }

  def metadataOf(index: VectorIndexName, n: Int): VectorMetadata = {
    val base = Fixtures.vectorMetadata.copy(
      documentType = index.documentType,
      researcherId = None,
      communityId = None,
      workId = None,
      topicId = None,
      institutionId = None,
      source = Some(SourceType.Dblp),
      windowStartYear = Some(2024),
      windowEndYear = Some(2025),
      pathLength = None,
      runId = Fixtures.RunId,
      attributes = Map.empty
    )
    index.documentType match {
      case VectorDocumentType.ResearcherProfile =>
        val r = researcher(n)
        base.copy(subjectId = r, researcherId = Some(r))
      case VectorDocumentType.CollaborationCommunity =>
        val c = "cm:" + hex("community", n)
        base.copy(subjectId = c, communityId = Some(c))
      case VectorDocumentType.PaperAbstract =>
        val w = s"dblp:conf/example/Paper$n"
        base.copy(subjectId = w, workId = Some(w))
      case VectorDocumentType.CollaborationPath =>
        val pair = CanonicalPair.of(researcher(2 * n), researcher(2 * n + 1)).toOption.get
        base.copy(
          subjectId = "pth:" + hex("path", n),
          researcherId = Some(pair.a),
          coResearcherId = Some(pair.b),
          pathLength = Some(2)
        )
      case VectorDocumentType.TopicInstitutionSummary =>
        throw new IllegalArgumentException("topic-institution-summary-v1 has no producer")
    }
  }

  def doc(
      index: VectorIndexName,
      n: Int,
      text: String,
      m: EmbeddingModelVersion = model()
  ): Doc = {
    val item = Fixtures.ok(
      EmbeddingWorkItem.create(
        keyOf(index, n),
        index,
        pointerOf(index, text),
        m,
        Fixtures.embedProv
      )
    )
    Doc(item, text, metadataOf(index, n))
  }

  /** A work item for the same document under another model (same key, text and pointer). */
  def reModeled(d: Doc, m: EmbeddingModelVersion): Doc =
    d.copy(item =
      Fixtures.ok(
        EmbeddingWorkItem.create(
          d.item.vectorKey,
          d.item.indexName,
          d.item.textPointer,
          m,
          Fixtures.embedProv
        )
      )
    )

  /** Every fake and adapter of one local run, wired the way the driver wants them. */
  final class Rig(val m: EmbeddingModelVersion = model(), identityInObjectStore: Boolean = false) {
    val s3 = new FakeS3Client
    val vectorsClient = new FakeS3VectorsClient
    val dynamo = new FakeDynamoDbClient
    val objects = new S3ObjectStore(s3, RetryPolicy.default)
    val texts = new EmbeddingTextStore(objects)
    val queue = new ManifestEmbeddingQueue
    val ledger = new DynamoRunLedgerStore("scholarchain-run-ledger", dynamo)
    val registry: EmbeddingIdentityRegistry =
      if (identityInObjectStore)
        new ObjectStoreEmbeddingIdentityRegistry(objects, IdentityBucket, Vector.empty)
      else new InMemoryEmbeddingIdentityRegistry
    val targets = new ModelVectorTargets(
      BaseVectorBucket,
      m.label,
      bucket => new S3VectorsStore(bucket, vectorsClient, objects, IdentityBucket, RetryPolicy.none)
    )
    val embedder = new TestEmbedder(m)
    private val metadata = scala.collection.mutable.Map.empty[String, VectorMetadata]
    private val clock = new AtomicInteger(0)
    val now: () => String = () =>
      java.time.Instant
        .parse("2026-11-10T10:00:00Z")
        .plusSeconds(clock.getAndIncrement().toLong)
        .toString

    def register(docs: Vector[Doc]): Unit =
      docs.foreach(d => metadata.update(d.item.workItemId, d.metadata))
    def metadataOf(item: EmbeddingWorkItem): Validated[VectorMetadata] =
      metadata
        .get(item.workItemId)
        .toRight(
          scholarchain.core.validation.ValidationErrors(
            Vector(
              scholarchain.core.validation.ValidationError(
                "metadata",
                scholarchain.core.validation.ErrorCode.Missing,
                "no metadata"
              )
            )
          )
        )

    def processorFor(port: EmbeddingPort = embedder, maxAttempts: Int = 3) =
      new EmbeddingBatchProcessor(port, texts, registry, targets, metadataOf, now, maxAttempts)

    def driver(
        port: EmbeddingPort = embedder,
        batchSize: Int = 200,
        withLedger: Boolean = true,
        maxAttempts: Int = 3
    ) =
      new EmbeddingIngestionDriver(
        queue,
        texts,
        processorFor(port, maxAttempts),
        targets,
        port.model,
        if (withLedger) Some(ledger) else None,
        now,
        batchSize,
        20,
        (bucket, index) => Some(vectorsClient.vectorCount(bucket, index.wire).toLong)
      )

    def ensureIndexes(): Unit =
      targets
        .ensureIndexes(m, Fixtures.embedProv)
        .fold(e => throw new AssertionError(e.render), _ => ())
  }
}
