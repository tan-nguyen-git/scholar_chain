package scholarchain.services.resilience

import scholarchain.core.model.*
import scholarchain.core.ports.*

// Decorators that put every downstream port call of the services (the workflow's calls included)
// behind its breaker, with bounded retries for idempotent reads only (Resilience). They add no
// behaviour of their own: every result is the underlying port's, or the breaker's refusal.

final class ResilientGraph(underlying: GraphStorePort, r: Resilience) extends GraphStorePort {
  def graphName: String = underlying.graphName
  def read(request: GraphRead): StorageResult[GraphResult] =
    r.read(Downstream.Graph)(underlying.read(request))
  def upsertNodes(nodes: Vector[GraphNode]): StorageResult[GraphUpsertResult] =
    r.write(Downstream.Graph)(underlying.upsertNodes(nodes))
  def upsertEdges(edges: Vector[GraphEdge]): StorageResult[GraphUpsertResult] =
    r.write(Downstream.Graph)(underlying.upsertEdges(edges))
}

final class ResilientDirectory(underlying: ResearcherDirectoryPort, r: Resilience)
    extends ResearcherDirectoryPort {
  def directoryVersion: String = underlying.directoryVersion
  def lookup(query: ResearcherNameQuery): StorageResult[ResearcherLookupResult] =
    r.read(Downstream.Directory)(underlying.lookup(query))
  def candidate(
      researcherId: String,
      identityPolicyVersion: String
  ): StorageResult[Option[ResearcherCandidate]] =
    r.read(Downstream.Directory)(underlying.candidate(researcherId, identityPolicyVersion))
}

final class ResilientVectors(underlying: VectorStorePort, r: Resilience) extends VectorStorePort {
  def vectorBucket: String = underlying.vectorBucket
  def createIndex(spec: VectorIndexSpec): StorageResult[VectorIndexDescription] =
    r.write(Downstream.Vectors)(underlying.createIndex(spec))
  def describeIndex(indexName: VectorIndexName): StorageResult[VectorIndexDescription] =
    r.read(Downstream.Vectors)(underlying.describeIndex(indexName))
  def upsert(
      indexName: VectorIndexName,
      vectors: Vector[VectorRecord]
  ): StorageResult[VectorBatchResult] =
    r.write(Downstream.Vectors)(underlying.upsert(indexName, vectors))
  def query(request: VectorQuery): StorageResult[Vector[VectorMatch]] =
    r.read(Downstream.Vectors)(underlying.query(request))
}

final class ResilientObjects(underlying: ObjectStorePort, r: Resilience, d: Downstream)
    extends ObjectStorePort {
  def put(request: ObjectPutRequest): StorageResult[ObjectWriteResult] =
    r.write(d)(underlying.put(request))
  def get(ref: ObjectRef, versionId: Option[String]): StorageResult[StoredObject] =
    r.read(d)(underlying.get(ref, versionId))
  def exists(ref: ObjectRef, versionId: Option[String]): StorageResult[Boolean] =
    r.read(d)(underlying.exists(ref, versionId))
  def list(
      bucket: String,
      keyPrefix: String,
      maxKeys: Int,
      continuationToken: Option[String]
  ): StorageResult[ObjectListing] =
    r.read(d)(underlying.list(bucket, keyPrefix, maxKeys, continuationToken))
}

final class ResilientEmbedder(underlying: EmbeddingPort, r: Resilience) extends EmbeddingPort {
  def model: EmbeddingModelVersion = underlying.model
  def embed(texts: Vector[String]): Either[EmbeddingError, Vector[Vector[Double]]] =
    r.call[EmbeddingError, Vector[Vector[Double]]](
      Downstream.Embedder,
      _.retryable,
      EmbeddingError.of(true, "circuit open"),
      _ => EmbeddingError.of(false, "the embedder call failed")
    )(underlying.embed(texts))
}

final class ResilientLlm(underlying: LlmPort, r: Resilience) extends LlmPort {
  def model: LlmModelRef = underlying.model
  def complete(request: LlmRequest): Either[LlmError, LlmCompletion] =
    r.call[LlmError, LlmCompletion](
      Downstream.Llm,
      _.retryable,
      LlmError.of(true, "circuit open"),
      _ => LlmError.of(false, "the model call failed")
    )(underlying.complete(request))
}

/** The shared part of the operational-table decorators. */
private[resilience] trait ResilientTable[A] extends OperationalStorePort[A] {
  protected def underlying: OperationalStorePort[A]
  protected def r: Resilience
  protected def d: Downstream
  def tableName: String = underlying.tableName
  def tableKeyDesign: KeySpec = underlying.tableKeyDesign
  def keyOf(item: A): StorageResult[ItemKey] = underlying.keyOf(item)
  def get(itemKey: ItemKey): StorageResult[Option[A]] = r.read(d)(underlying.get(itemKey))
  def write(item: A, condition: WriteCondition): StorageResult[WriteResult] =
    r.write(d)(underlying.write(item, condition))
  def queryPartition(
      partitionValue: String,
      sortValuePrefix: Option[String],
      limit: Int
  ): StorageResult[Vector[A]] =
    r.read(d)(underlying.queryPartition(partitionValue, sortValuePrefix, limit))
}

final class ResilientJobs(protected val underlying: QueryJobStore, protected val r: Resilience)
    extends QueryJobStore
    with ResilientTable[QueryJob] {
  protected val d: Downstream = Downstream.Jobs
  def byJobId(jobId: String): StorageResult[Option[QueryJob]] = r.read(d)(underlying.byJobId(jobId))
}

final class ResilientIdempotency(
    protected val underlying: IdempotencyStore,
    protected val r: Resilience
) extends IdempotencyStore
    with ResilientTable[IdempotencyRecord] {
  protected val d: Downstream = Downstream.Idempotency
  def byKeyHash(keyHash: String): StorageResult[Option[IdempotencyRecord]] =
    r.read(d)(underlying.byKeyHash(keyHash))
}

final class ResilientBundles(
    protected val underlying: EvidenceBundleStore,
    protected val r: Resilience
) extends EvidenceBundleStore
    with ResilientTable[EvidenceBundle] {
  protected val d: Downstream = Downstream.Bundles
  def byBundleId(bundleId: String): StorageResult[Option[EvidenceBundle]] =
    r.read(d)(underlying.byBundleId(bundleId))
}

final class ResilientSessions(
    protected val underlying: QuerySessionStore,
    protected val r: Resilience
) extends QuerySessionStore
    with ResilientTable[QuerySession] {
  protected val d: Downstream = Downstream.Sessions
  def byQueryId(queryId: String): StorageResult[Option[QuerySession]] =
    r.read(d)(underlying.byQueryId(queryId))
}

final class ResilientEvidenceIndex(
    protected val underlying: EvidenceIndexStore,
    protected val r: Resilience
) extends EvidenceIndexStore
    with ResilientTable[EvidenceIndex] {
  protected val d: Downstream = Downstream.EvidenceIndex
  def bundlesOf(evidenceId: String, limit: Int): StorageResult[Vector[EvidenceIndex]] =
    r.read(d)(underlying.bundlesOf(evidenceId, limit))
  def entry(evidenceId: String, bundleId: String): StorageResult[Option[EvidenceIndex]] =
    r.read(d)(underlying.entry(evidenceId, bundleId))
}
