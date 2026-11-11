package scholarchain.contracts

import scholarchain.core.Fixtures
import scholarchain.core.model.*
import scholarchain.core.validation.{ErrorCode, Validated, ValidationError, ValidationErrors}
import scholarchain.rag.embedding.*
import scholarchain.storage.embedding.*
import scholarchain.storage.embedding.EmbeddingKit.Rig

/**
 * Shared wiring for the Phase 8 cross-module tests (stage S12).
 *
 * The producer chain is REAL code from three modules and nothing is stubbed except the AWS clients:
 * Spark `SemanticSummary` records (core record, produced by the Spark module and read back from its
 * Parquet or built to its fact keys) -> `rag` `SummaryRenderer` and `WorkBuilder` -> core
 * `EmbeddingWorkItem` -> `storage` queue, batch processor and ingestion driver -> the S3 Vectors
 * store over the in-memory SDK fake. rag and storage do not import each other (module boundary);
 * this file, in the test-only project, is the composition.
 *
 * Reuses the owners' test kits through `test->test` (`RagFixtures`, `EmbeddingKit`): it is the same
 * set of fakes the owners use, so a disagreement found here is a real producer/consumer
 * disagreement.
 */
object EmbeddingWiring {

  def ok[A](v: Validated[A]): A = Fixtures.ok(v)

  private def missing(path: String, why: String): ValidationErrors =
    ValidationErrors(Vector(ValidationError(path, ErrorCode.Missing, why)))

  /** One rendering and preparation of a set of summaries, before any storage. */
  final case class Staged(
      embedder: LocalHashEmbedder,
      ctx: PrepareContext,
      summaries: Vector[SemanticSummary],
      docs: Vector[EmbeddableText],
      prepared: PrepareResult
  ) {
    def sources: Vector[EmbeddingSource] =
      prepared.prepared.map(p => EmbeddingSource(p.item, p.doc.text))
    def byItem: Map[String, PreparedText] = prepared.prepared.map(p => p.item.workItemId -> p).toMap
    def summaryById: Map[String, SemanticSummary] = summaries.map(s => s.summaryId -> s).toMap

    /**
     * The provenance of the storage run: every source of every prepared text, this embedding run.
     */
    def runProvenance: Provenance =
      ok(
        Provenance.create(
          prepared.prepared.flatMap(_.item.provenance.sources).distinct,
          ctx.runId,
          "storage.embed-vectors",
          "v1",
          None
        )
      )
  }

  def stage(
      summaries: Vector[SemanticSummary],
      embedder: LocalHashEmbedder = RagFixtures.embedder()
  ): Staged = {
    val ctx = RagFixtures.context(embedder)
    val docs = summaries.map(s => ok(SummaryRenderer.render(s)))
    Staged(embedder, ctx, summaries, docs, ok(WorkBuilder.prepare(docs, ctx)))
  }

  /** A storage rig whose baseline model is the embedder's, so its vectors go to the base bucket. */
  def rigFor(staged: Staged, identityInObjectStore: Boolean = false): Rig =
    new Rig(staged.embedder.model, identityInObjectStore)

  /** The metadata function a composition root would pass: rag's `WorkBuilder.metadata`. */
  def ragMetadata(staged: Staged): EmbeddingWorkItem => Validated[VectorMetadata] = item =>
    staged.byItem
      .get(item.workItemId)
      .toRight(missing("metadata", "no prepared text for this work item"))
      .flatMap(p => WorkBuilder.metadata(p.doc, staged.ctx))

  def driverFor(rig: Rig, staged: Staged, batchSize: Int = 200): EmbeddingIngestionDriver = {
    val processor = new EmbeddingBatchProcessor(
      staged.embedder,
      rig.texts,
      rig.registry,
      rig.targets,
      ragMetadata(staged),
      rig.now
    )
    new EmbeddingIngestionDriver(
      rig.queue,
      rig.texts,
      processor,
      rig.targets,
      staged.embedder.model,
      Some(rig.ledger),
      rig.now,
      batchSize,
      20,
      (bucket, index) => Some(rig.vectorsClient.vectorCount(bucket, index.wire).toLong)
    )
  }

  /**
   * A driver for a RESTARTED worker process: the same stores (object store, vector store, identity
   * registry, ledger) and a NEW in-memory queue. This is how the owners' own rerun test works
   * (`LocalBoundedIngestionSpec`), and it is the case in which the content-hash skip, not queue
   * idempotency, decides what is embedded again.
   */
  def restartedDriverFor(
      rig: Rig,
      staged: Staged,
      batchSize: Int = 200
  ): EmbeddingIngestionDriver = {
    val processor = new EmbeddingBatchProcessor(
      staged.embedder,
      rig.texts,
      rig.registry,
      rig.targets,
      ragMetadata(staged),
      rig.now
    )
    new EmbeddingIngestionDriver(
      new ManifestEmbeddingQueue,
      rig.texts,
      processor,
      rig.targets,
      staged.embedder.model,
      Some(rig.ledger),
      rig.now,
      batchSize,
      20,
      (bucket, index) => Some(rig.vectorsClient.vectorCount(bucket, index.wire).toLong)
    )
  }

  def reingestAfterRestart(rig: Rig, staged: Staged, runId: String): IngestionReport =
    restartedDriverFor(rig, staged)
      .run(runId, staged.sources, staged.runProvenance)
      .fold(e => throw new AssertionError("ingestion failed: " + e.render), identity)

  def ingest(rig: Rig, staged: Staged, runId: String = RagFixtures.EmbedRun): IngestionReport =
    driverFor(rig, staged)
      .run(runId, staged.sources, staged.runProvenance)
      .fold(e => throw new AssertionError("ingestion failed: " + e.render), identity)

  /** The nearest matches of a document's own text, from the model's store, metadata included. */
  def nearest(rig: Rig, staged: Staged, doc: EmbeddableText, k: Int = 3): Vector[VectorMatch] = {
    val vector = staged.embedder.embed(Vector(doc.text)).toOption.get.head
    rig.targets
      .store(staged.embedder.model.label)
      .query(VectorQuery(doc.indexName, vector, k, VectorFilter.empty, includeMetadata = true))
      .fold(e => throw new AssertionError("query failed: " + e.render), identity)
  }
}
