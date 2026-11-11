package scholarchain.rag.embedding

import scholarchain.core.Fixtures.ok
import scholarchain.core.model.*

/**
 * An in-memory EXACT cosine search, in test code only. rag has no storage dependency, so this is
 * not a store: it is the smallest thing that can answer "which stored vector is nearest".
 */
final class InMemoryCosineIndex {
  private val rows = scala.collection.mutable.LinkedHashMap.empty[String, VectorRecord]

  def add(r: VectorRecord): Unit = rows.update(r.vectorKey, r)
  def size: Int = rows.size

  private def cosine(a: Vector[Double], b: Vector[Double]): Double = {
    val dot = a.zip(b).map((x, y) => x * y).sum
    val na = math.sqrt(a.map(x => x * x).sum)
    val nb = math.sqrt(b.map(x => x * x).sum)
    if (na == 0 || nb == 0) 0.0 else dot / (na * nb)
  }

  /** The `k` nearest records of one index, best first, ties by vector key. */
  def search(
      index: VectorIndexName,
      query: Vector[Double],
      k: Int
  ): Vector[(VectorRecord, Double)] =
    rows.values.toVector
      .filter(_.indexName == index)
      .map(r => r -> cosine(r.embedding.get, query))
      .sortBy((r, s) => (-s, r.vectorKey))
      .take(k)
}

/** The whole S08 path over summaries, with the local embedder. */
final case class PipelineRun(
    embedder: LocalHashEmbedder,
    ctx: PrepareContext,
    docs: Vector[EmbeddableText],
    prepared: PrepareResult,
    outcomes: Vector[EmbeddingBatchOutcome],
    records: Vector[VectorRecord],
    texts: Map[String, String]
) {
  def index: InMemoryCosineIndex = {
    val i = new InMemoryCosineIndex
    records.foreach(i.add)
    i
  }

  def docOf(key: String): EmbeddableText = docs.find(_.vectorKey == key).get
  def embedText(text: String): Vector[Double] = embedder.embed(Vector(text)).toOption.get.head
}

object Pipeline {

  def run(
      summaries: Vector[SemanticSummary],
      embedder: LocalHashEmbedder = RagFixtures.embedder()
  ): PipelineRun = {
    val ctx = RagFixtures.context(embedder)
    val docs = summaries.map(s => ok(SummaryRenderer.render(s)))
    val prepared = ok(WorkBuilder.prepare(docs, ctx))
    val texts = prepared.prepared.map(p => p.pointer.objectKey -> p.doc.text).toMap
    val byItem = prepared.prepared.map(p => p.item.workItemId -> p).toMap
    val batches = ok(WorkBuilder.batches(prepared.prepared, ctx))
    val outcomes = batches.map { b =>
      ok(
        EmbeddingRunner.run(
          embedder,
          b,
          p => texts.get(p.objectKey),
          _ => None,
          () => RagFixtures.Now,
          b.provenance
        )
      )
    }
    val records = outcomes.flatMap(_.results).map { r =>
      val p = byItem(r.workItemId)
      ok(r.toVectorRecord(ok(WorkBuilder.metadata(p.doc, ctx))))
    }
    PipelineRun(embedder, ctx, docs, prepared, outcomes, records, texts)
  }
}
