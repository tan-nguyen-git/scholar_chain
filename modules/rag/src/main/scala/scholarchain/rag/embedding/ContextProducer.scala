package scholarchain.rag.embedding

import scholarchain.core.ids.StableIds
import scholarchain.core.model.{Provenance, SemanticContext, SemanticContextEntry, VectorRecord}
import scholarchain.core.validation.{ErrorCode, Validated, Validation}

/**
 * One retrieved text, as a retrieval step hands it to the context producer.
 *
 * @param record
 *   the stored vector record: key, index, metadata, text pointer and the model that embedded it
 * @param score
 *   the store's raw similarity score. It ranks, and is never a fact about a researcher
 * @param text
 *   the full text read through `record.textPointer`; it is checked against the pointer's hash
 * @param sourceRecordIds
 *   the records the text was generated from (the `sourceRecordIds` of its summary)
 */
final case class RetrievedText(
    record: VectorRecord,
    score: Double,
    text: String,
    sourceRecordIds: Vector[String]
)

/**
 * Builds the compact [[SemanticContext]] the synthesis agent reads.
 *
 * FORMAT. A ranked list, one line per entry: ordinal, document type, vector key, raw score, and a
 * one-line snippet. The key and pointer resolve it to the full text and the source records. The
 * first line says it is similarity only. [[promptBlock]] adds the rule that exact counts, shortest
 * paths, components and bridge metrics must come from the graph or metric stores and never from
 * this context.
 *
 * REFUSALS. A hit without provenance (a record with no sources or run), without source record ids,
 * or whose text does not hash to its pointer fails the whole context: nothing is shown that cannot
 * be traced.
 */
object ContextProducer {
  val TransformationId = "rag.semantic-context"
  val TransformationVersion = "rag-context-v1"

  /** The rule a prompt built from a context must carry. */
  val ExactFactsNotice: String =
    "Exact counts, shortest paths, connected components and bridge metrics are NOT answered from " +
      "this context. Read them from the graph or metric stores. The scores only rank similar " +
      "texts, and the researcher identities behind them are unvalidated."

  /** Context text for a prompt: the notice, then [[SemanticContext.render]]. */
  def promptBlock(context: SemanticContext): String =
    ExactFactsNotice + "\n" + context.render

  /** A one-line excerpt: whitespace collapsed, cut at `max` characters with a `...` marker. */
  def snippet(text: String, max: Int): String = {
    val one = SummaryRenderer.normalize(text)
    if (one.length <= max) one else one.take(math.max(max - 3, 1)).trim + "..."
  }

  def build(
      queryId: Option[String],
      hits: Vector[RetrievedText],
      retrievalRunId: String,
      codeVersion: Option[String]
  ): Validated[SemanticContext] =
    if (hits == null || hits.isEmpty)
      Failures.one("entries", ErrorCode.Missing, "a context needs at least one retrieved text")
    else
      hits.zipWithIndex
        .collectFirst {
          case (h, i) if h == null || h.record == null =>
            Failures.one[SemanticContext](s"hits[$i]", ErrorCode.Missing, "a hit has no record")
          case (h, i) if h.record.provenance == null =>
            Failures.one[SemanticContext](
              s"hits[$i].provenance",
              ErrorCode.Missing,
              "a hit without provenance is never shown"
            )
          case (h, i)
              if h.text == null || h.record.textPointer == null || StableIds.textHash(
                h.text
              ) != h.record.textPointer.contentHash =>
            Failures.one[SemanticContext](
              s"hits[$i].text",
              ErrorCode.IdMismatch,
              "the text does not hash to its pointer"
            )
        }
        .getOrElse(assemble(queryId, hits, retrievalRunId, codeVersion))

  private def assemble(
      queryId: Option[String],
      hits: Vector[RetrievedText],
      runId: String,
      codeVersion: Option[String]
  ): Validated[SemanticContext] = {
    // Highest score first, ties by key; one entry per key (the best); at most MaxEntries.
    val ranked = hits
      .sortBy(h => (-h.score, h.record.vectorKey))
      .foldLeft(Vector.empty[RetrievedText])((acc, h) =>
        if (acc.exists(_.record.vectorKey == h.record.vectorKey)) acc else acc :+ h
      )
      .take(SemanticContext.MaxEntries)
    val perSnippet =
      math.min(SemanticContext.MaxSnippetChars, SemanticContext.MaxTotalSnippetChars / ranked.size)
    val entries = ranked.zipWithIndex.map { (h, i) =>
      val r = h.record
      SemanticContextEntry(
        ordinal = i + 1,
        vectorKey = r.vectorKey,
        indexName = r.indexName,
        documentType = r.metadata.documentType,
        subjectId = r.metadata.subjectId,
        score = h.score,
        snippet = snippet(h.text, perSnippet),
        textPointer = r.textPointer,
        embeddingModelId = r.embeddingModelId.getOrElse(""),
        sourceRecordIds = h.sourceRecordIds.distinct
      )
    }
    val sources = ranked.flatMap(_.record.provenance.sources).distinct
    Provenance
      .create(sources, runId, TransformationId, TransformationVersion, codeVersion)
      .flatMap(p => SemanticContext.create(queryId, entries, p))
      .flatMap(Validation.validate(_))
  }
}
