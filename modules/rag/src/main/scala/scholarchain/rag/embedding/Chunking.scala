package scholarchain.rag.embedding

import scholarchain.core.ids.StableIds
import scholarchain.core.model.{
  DeadLetterReason,
  EmbeddingContent,
  Provenance,
  TimeWindow,
  VectorIndexName
}
import scholarchain.core.validation.{ErrorCode, Validated, Validation}

/** One bounded piece of a longer text. Offsets are into the NORMALIZED text. */
final case class TextChunk(
    ordinal: Int,
    text: String,
    textHash: String,
    startOffset: Int,
    endOffset: Int
)

/**
 * The chunking policy for permitted abstracts or other longer text.
 *
 * BOUNDED. A chunk is at most `maxChars` characters, and an input is at most `maxInputChars` (so at
 * most about `maxInputChars / (maxChars - overlapChars)` chunks); a longer input is refused as
 * [[DeadLetterReason.OversizeText]], never truncated silently.
 *
 * DETERMINISTIC. The text is normalized first ([[SummaryRenderer.normalize]]). A chunk ends at the
 * last space inside the window when that space lies in its second half, otherwise it is cut at the
 * window end (never inside a surrogate pair). The next chunk starts `overlapChars` earlier, moved
 * forward to a word start. The same input and policy always give the same chunks.
 *
 * CONTENT-HASHED. Every chunk carries `StableIds.textHash` of its exact text, and its key is the
 * chunk id of (subject, source version, document type, ordinal, hash), so a chunk key refers to one
 * text only.
 */
final case class ChunkPolicy(maxChars: Int, overlapChars: Int, maxInputChars: Int) {
  require(maxChars >= 50, "maxChars must be at least 50")
  require(overlapChars >= 0 && overlapChars < maxChars / 2, "overlap must be below half a chunk")
  require(maxInputChars >= maxChars, "maxInputChars must be at least maxChars")

  /** Version label of this policy, recorded with the chunks' origin. */
  def version: String = s"chunk-v1-m$maxChars-o$overlapChars-i$maxInputChars"
}

object ChunkPolicy {
  val Default: ChunkPolicy = ChunkPolicy(maxChars = 1500, overlapChars = 150, maxInputChars = 60000)
}

object TextChunker {

  /** Splits `raw` by the policy. An empty, malformed or oversize input is refused with a reason. */
  def chunk(
      raw: String,
      policy: ChunkPolicy = ChunkPolicy.Default
  ): Either[DeadLetterReason, Vector[TextChunk]] =
    EmbeddingContent.refusal(raw) match {
      case Some(reason) => Left(reason)
      case None =>
        val text = SummaryRenderer.normalize(raw)
        if (text.isEmpty) Left(DeadLetterReason.EmptyText)
        else if (text.length > policy.maxInputChars) Left(DeadLetterReason.OversizeText)
        else Right(split(text, policy))
    }

  private def split(text: String, p: ChunkPolicy): Vector[TextChunk] = {
    val out = Vector.newBuilder[TextChunk]
    var start = 0
    var ordinal = 0
    var done = false
    while (!done) {
      val limit = math.min(start + p.maxChars, text.length)
      val end =
        if (limit == text.length) limit
        else {
          val space = text.lastIndexOf(' ', limit - 1)
          val cut = if (space > start + p.maxChars / 2) space else limit
          if (cut > start && Character.isHighSurrogate(text.charAt(cut - 1))) cut - 1 else cut
        }
      val piece = text.substring(start, end).trim
      if (piece.nonEmpty) {
        out += TextChunk(ordinal, piece, StableIds.textHash(piece), start, end)
        ordinal += 1
      }
      if (end >= text.length) done = true
      else {
        val back = end - p.overlapChars
        val wordStart =
          if (p.overlapChars == 0) end
          else {
            val sp = text.lastIndexOf(' ', back)
            if (sp > start) sp + 1 else end
          }
        start = if (wordStart > start) wordStart else end
        while (start < text.length && text.charAt(start) == ' ') start += 1
      }
    }
    out.result()
  }

  /**
   * Chunks of one permitted abstract as [[EmbeddableText]]s for the paper index. `window` is the
   * publication year window of the work; `provenance` is the source's, and a null one fails.
   */
  def abstractChunks(
      workId: String,
      window: TimeWindow,
      abstractText: String,
      sourceRecordIds: Vector[String],
      identityPolicyVersion: String,
      graphPolicyVersion: String,
      provenance: Provenance,
      policy: ChunkPolicy = ChunkPolicy.Default
  ): Validated[Vector[EmbeddableText]] =
    Validation.validate(provenance).flatMap { prov =>
      if (sourceRecordIds == null || sourceRecordIds.isEmpty)
        Failures.one("sourceRecordIds", ErrorCode.Missing, "a chunk needs its source records")
      else
        chunk(abstractText, policy) match {
          case Left(reason) =>
            Failures.one("text", ErrorCode.Invariant, s"abstract refused: ${reason.wire}")
          case Right(chunks) =>
            val sourceVersion =
              s"$graphPolicyVersion/${window.windowId.fold(identity, identity)}"
            val built = chunks.map { c =>
              StableIds
                .chunkId(workId, sourceVersion, "paper-abstract", Some(c.ordinal), c.textHash)
                .map { key =>
                  EmbeddableText(
                    vectorKey = key,
                    indexName = VectorIndexName.PaperAbstractV1,
                    subjectId = workId,
                    window = Some(window),
                    text = c.text,
                    textHash = c.textHash,
                    templateVersion = policy.version,
                    origin = s"chunk:${c.ordinal}",
                    sourceRecordIds = sourceRecordIds,
                    facts = Map.empty,
                    identityPolicyVersion = identityPolicyVersion,
                    graphPolicyVersion = graphPolicyVersion,
                    provenance = prov
                  )
                }
            }
            built.collectFirst { case Left(e) => e } match {
              case Some(e) => Failures.one("vectorKey", ErrorCode.MalformedId, e)
              case None => Right(built.collect { case Right(t) => t })
            }
        }
    }
}
