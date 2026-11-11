package scholarchain.rag.embedding

import scholarchain.core.ids.StableIds
import scholarchain.core.model.{
  DeadLetterReason,
  EmbeddingBatchManifest,
  EmbeddingContent,
  EmbeddingDeadLetter,
  EmbeddingIdentity,
  EmbeddingModelVersion,
  EmbeddingWorkItem,
  ObjectPointer,
  Provenance,
  VectorDocumentType,
  VectorMetadata
}
import scholarchain.core.validation.{ErrorCode, Validated, Validation}

/**
 * What a preparation run needs.
 *
 * @param textBucket
 *   the LOGICAL bucket name of the ordinary text store (never an ARN or endpoint)
 * @param runId
 *   the `run-...` id of this embedding run: the run in every produced provenance
 * @param now
 *   the UTC instant stamped on dead letters and batches (injected, so a run is reproducible)
 */
final case class PrepareContext(
    model: EmbeddingModelVersion,
    textBucket: String,
    runId: String,
    codeVersion: Option[String],
    now: String
) {

  /** The provenance of what this run derives from `source`: the source's datasets, this run. */
  def provenanceFor(source: Provenance): Validated[Provenance] =
    Provenance.create(
      source.sources,
      runId,
      WorkBuilder.TransformationId,
      WorkBuilder.TransformationVersion,
      codeVersion
    )
}

/** A text, where it goes in object storage, and the work item that embeds it. */
final case class PreparedText(doc: EmbeddableText, pointer: ObjectPointer, item: EmbeddingWorkItem)

/**
 * @param duplicatesSkipped
 *   texts that were the same key and the same hash as an earlier text, kept once
 */
final case class PrepareResult(
    prepared: Vector[PreparedText],
    deadLetters: Vector[EmbeddingDeadLetter],
    duplicatesSkipped: Int
)

/**
 * Turns [[EmbeddableText]]s into [[EmbeddingWorkItem]]s: this stage produces text, hash and items.
 * Storing the text at the pointer is the storage stage's job (S09); nothing here writes to a store.
 *
 * EVERY INPUT HAS ONE OUTCOME. A text becomes a prepared item, is a duplicate of an earlier text,
 * or becomes a dead letter (blank, malformed, oversize, hash that does not match its text, or a
 * vector key that holds two different texts). Nothing is dropped silently.
 */
object WorkBuilder {
  val TransformationId = "rag.embed-summaries"
  val TransformationVersion = "rag-embed-v1"

  /** The key prefix of every embedded text: `<KeyPrefix><index>/<hash>.txt`. */
  val KeyPrefix = "embedding-text/"

  /** The content-addressed object key of a text: the same text is always at the same key. */
  def objectKey(doc: EmbeddableText): String =
    s"$KeyPrefix${doc.indexName.wire}/${doc.textHash.stripPrefix("sha256:")}.txt"

  def pointerOf(ctx: PrepareContext, doc: EmbeddableText): ObjectPointer =
    ObjectPointer(ctx.textBucket, objectKey(doc), doc.textHash)

  private def prepareAll(docs: Vector[EmbeddableText], ctx: PrepareContext): PrepareResult = {
    val conflicts =
      EmbeddingIdentity
        .findConflicts(docs.map(d => EmbeddingIdentity(d.vectorKey, d.textHash, ctx.model.label)))
        .map(_.vectorKey)
        .toSet
    val letters = Vector.newBuilder[EmbeddingDeadLetter]
    val seen = scala.collection.mutable.LinkedHashMap.empty[String, PreparedText]
    var duplicates = 0
    var conflictsSeen = Set.empty[String]

    def reject(d: EmbeddableText, reason: DeadLetterReason, detail: String): Unit = {
      val dl = for {
        prov <- Option(d.provenance).toRight(missingProvenance).flatMap(ctx.provenanceFor)
        letter <- EmbeddingDeadLetter.forContent(
          Option(d.vectorKey),
          Option(d.indexName),
          None,
          reason,
          detail,
          ctx.now,
          prov
        )
      } yield letter
      dl.foreach(letters += _)
      // A record that cannot even be dead-lettered (no provenance) is refused by prepare.
    }

    docs.foreach { d =>
      if (d.provenance == null) () // refused up front by prepare; never prepared here
      else if (conflicts(d.vectorKey)) {
        if (!conflictsSeen(d.vectorKey)) {
          conflictsSeen += d.vectorKey
          reject(d, DeadLetterReason.KeyConflict, "the vector key holds two different texts")
        }
      } else if (d.text == null || StableIds.textHash(d.text) != d.textHash)
        reject(d, DeadLetterReason.ContentHashMismatch, "the text does not match its hash")
      else
        EmbeddingContent.refusal(d.text) match {
          case Some(reason) => reject(d, reason, s"the text was refused: ${reason.wire}")
          case None =>
            if (seen.contains(d.vectorKey)) duplicates += 1
            else {
              val pointer = pointerOf(ctx, d)
              val made = for {
                prov <- ctx.provenanceFor(d.provenance)
                item <- EmbeddingWorkItem.create(d.vectorKey, d.indexName, pointer, ctx.model, prov)
              } yield PreparedText(d, pointer, item)
              made match {
                case Right(p) => seen.update(d.vectorKey, p)
                case Left(e) =>
                  reject(
                    d,
                    DeadLetterReason.NonRetryableFailure,
                    "work item invalid: " + e.codes.map(_.toString).toVector.sorted.mkString(",")
                  )
              }
            }
        }
    }
    PrepareResult(seen.values.toVector, letters.result(), duplicates)
  }

  private def missingProvenance =
    scholarchain.core.validation.ValidationErrors(
      Vector(
        scholarchain.core.validation
          .ValidationError("provenance", ErrorCode.Missing, "a text has no provenance")
      )
    )

  /**
   * [[prepareAll]] after a strict check: a text without provenance fails the whole call, because a
   * claim without provenance is not a text to embed (project law). This is the entry point.
   */
  def prepare(
      docs: Vector[EmbeddableText],
      ctx: PrepareContext
  ): Validated[PrepareResult] =
    docs.zipWithIndex
      .collectFirst {
        case (d, i) if d == null || d.provenance == null =>
          Failures.one[PrepareResult](
            s"docs[$i]",
            ErrorCode.Missing,
            "a text without provenance is never embedded"
          )
      }
      .getOrElse(
        Validation.validate(ctx.model).map(_ => prepareAll(docs, ctx))
      )

  /**
   * Batches of at most [[EmbeddingBatchManifest.MaxItems]] items, in work item id order. The
   * provenance of each batch holds every source of its items.
   */
  def batches(
      prepared: Vector[PreparedText],
      ctx: PrepareContext
  ): Validated[Vector[EmbeddingBatchManifest]] = {
    val groups =
      prepared.map(_.item).sortBy(_.workItemId).grouped(EmbeddingBatchManifest.MaxItems).toVector
    val made = groups.map { items =>
      val sources = items.flatMap(_.provenance.sources).distinct
      Provenance
        .create(sources, ctx.runId, TransformationId, TransformationVersion, ctx.codeVersion)
        .flatMap(p => EmbeddingBatchManifest.create(ctx.model, items, ctx.now, p))
    }
    made
      .collectFirst { case Left(e) => Left(e) }
      .getOrElse(Right(made.collect { case Right(b) => b }))
  }

  /**
   * The filterable metadata of a text, as the vector index of its document class requires. The
   * counts in the text are NOT metadata. `attributes` records the template version and the source
   * summary, so a vector leads back to what it came from.
   */
  def metadata(doc: EmbeddableText, ctx: PrepareContext): Validated[VectorMetadata] = {
    val f = doc.facts
    // A work summary has no window (SummaryKind.Work is not windowed), but a paper record needs
    // one: the publication year, as the core contract states. Never guessed: it is the year fact.
    val year = f.get("year").flatMap(_.toIntOption)
    val (startYear, endYear) = doc.window match {
      case Some(w) => (Some(w.startYear), Some(w.endYear))
      case None if doc.documentType == VectorDocumentType.PaperAbstract => (year, year)
      case None => (None, None)
    }
    val attrs = Map("templateVersion" -> doc.templateVersion, "origin" -> doc.origin)
    val base = VectorMetadata(
      documentType = doc.documentType,
      subjectId = doc.subjectId,
      researcherId = None,
      coResearcherId = None,
      communityId = None,
      workId = None,
      venueId = None,
      topicId = None,
      institutionId = None,
      source = doc.provenance.sources.headOption.map(_.source),
      windowStartYear = startYear,
      windowEndYear = endYear,
      pathLength = None,
      identityPolicyVersion = doc.identityPolicyVersion,
      graphPolicyVersion = doc.graphPolicyVersion,
      runId = ctx.runId,
      attributes = attrs
    )
    val typed = doc.documentType match {
      case VectorDocumentType.ResearcherProfile => base.copy(researcherId = Some(doc.subjectId))
      case VectorDocumentType.CollaborationCommunity => base.copy(communityId = Some(doc.subjectId))
      case VectorDocumentType.PaperAbstract => base.copy(workId = Some(doc.subjectId))
      case VectorDocumentType.CollaborationPath =>
        base.copy(
          researcherId = f.get("researcherA"),
          coResearcherId = f.get("researcherB"),
          pathLength = f.get("hopCount").flatMap(_.toIntOption)
        )
      case VectorDocumentType.TopicInstitutionSummary => base
    }
    Validation.validate(typed)
  }
}
