package scholarchain.core.model

import scholarchain.core.ids.{IdKind, StableIds}
import scholarchain.core.json.{Codecs, WireEnum}
import scholarchain.core.json.Codecs.given
import scholarchain.core.validation.{
  ErrorCode,
  Validated,
  Validation,
  ValidationError,
  ValidationErrors,
  Validator
}
import scholarchain.core.validation.Rules.*
import upickle.default.{ReadWriter, macroRW}
import upickle.implicits.allowUnknownKeys

import AnalyticsSupport.*
import RecordSupport.*

// Phase 8 embedding contracts (stage S08 prerequisite, S09 consumer).
//
// WHAT THIS FILE FIXES.
//   1. The MODEL IDENTITY of an embedding: [[EmbeddingModelVersion]] records a model id, a model
//      version and the dimension of the vectors it produces. No cloud model is named anywhere in
//      core; the local deterministic test embedder of Phase 8 (human decision 1) and any later
//      hosted model are both described by the same record.
//   2. The WORK that embedding consumes and produces: [[EmbeddingWorkItem]] (one text to embed),
//      [[EmbeddingResult]] (the vector, or the proof that the text was unchanged),
//      [[EmbeddingDeadLetter]] (content that cannot be embedded, never dropped silently),
//      [[EmbeddingBatchManifest]] (the manifest-driven batch of human decision 4) and
//      [[EmbeddingBatchOutcome]] (what one batch produced).
//   3. THE KEY RULE: [[EmbeddingIdentity]] makes "the same vector key cannot silently refer to
//      different text" a pure function (content hash plus model version).
//   4. The COMPACT CONTEXT the synthesis agent reads: [[SemanticContext]]. It is similarity-ranked
//      text with provenance, never a source of exact counts, paths or metrics.
//
// The ports (`EmbeddingPort`, `EmbeddingQueuePort`) are in `scholarchain.core.ports`.
//
// RunLedger is UNCHANGED. A stage's retry and failure state is recorded in its `counters` under the
// names of [[EmbeddingLedgerCounters]], with `status = FAILED` and `rejectedCount` for a stage that
// failed. The reason for a failure of one item is in its [[EmbeddingDeadLetter]], not in the ledger.

/** The kind of provider behind an embedding model. */
enum EmbeddingProviderKind(val wire: String, val description: String) extends WireEnum {
  case LocalDeterministic
      extends EmbeddingProviderKind(
        "LOCAL_DETERMINISTIC",
        "A local embedder whose output is a pure function of the text; no network, no cost"
      )
  case Hosted
      extends EmbeddingProviderKind(
        "HOSTED",
        "A model served by an external endpoint; selected in a cloud phase"
      )
}

object EmbeddingProviderKind {
  given ReadWriter[EmbeddingProviderKind] = Codecs.wireEnum("EmbeddingProviderKind", values)
}

/**
 * Why a piece of content could not be embedded. The reasons differ in what may happen next. Content
 * and identity refusals (malformed, empty, oversize, hash mismatch, unknown index, key conflict)
 * and [[NonRetryableFailure]] cannot be fixed by running the same item again. [[RetriesExhausted]]
 * is a TRANSIENT failure that stopped only because one run reached its attempt limit; a later run
 * may resubmit the item. A dead letter is a record of the refusal, never a promise that the item is
 * never retried.
 */
enum DeadLetterReason(val wire: String, val description: String) extends WireEnum {
  case MalformedContent
      extends DeadLetterReason("MALFORMED_CONTENT", "The text holds control or invalid characters")
  case EmptyText extends DeadLetterReason("EMPTY_TEXT", "The text is missing or blank")
  case OversizeText
      extends DeadLetterReason("OVERSIZE_TEXT", "The text is longer than the contract allows")
  case ContentHashMismatch
      extends DeadLetterReason(
        "CONTENT_HASH_MISMATCH",
        "The text read from its pointer does not hash to the pointer's content hash"
      )
  case UnknownIndex
      extends DeadLetterReason("UNKNOWN_INDEX", "The work item names no required vector index")
  case KeyConflict
      extends DeadLetterReason(
        "KEY_CONFLICT",
        "The vector key already refers to different text"
      )
  case DimensionMismatch
      extends DeadLetterReason(
        "DIMENSION_MISMATCH",
        "The embedder returned a vector of the wrong width"
      )
  case NonFiniteEmbedding
      extends DeadLetterReason("NON_FINITE_EMBEDDING", "The embedder returned NaN or infinity")
  case RetriesExhausted
      extends DeadLetterReason(
        "RETRIES_EXHAUSTED",
        "A retryable failure kept failing until the attempt limit; a later run may resubmit it"
      )
  case NonRetryableFailure
      extends DeadLetterReason("NON_RETRYABLE_FAILURE", "A failure that a retry cannot fix")
}

object DeadLetterReason {
  given ReadWriter[DeadLetterReason] = Codecs.wireEnum("DeadLetterReason", values)
}

/** The state an embedding result reports for its work item. */
enum EmbeddingStatus(val wire: String, val description: String) extends WireEnum {
  case Embedded extends EmbeddingStatus("EMBEDDED", "A vector was produced")
  case SkippedUnchanged
      extends EmbeddingStatus(
        "SKIPPED_UNCHANGED",
        "The same text was already embedded under the same model version; no vector produced"
      )
}

object EmbeddingStatus {
  given ReadWriter[EmbeddingStatus] = Codecs.wireEnum("EmbeddingStatus", values)
}

/** Shared constants, ids and checks of the embedding records. */
private[model] object EmbeddingSupport {
  object Tags {
    val WorkItem = "scholarchain/embedding-work-item/v1"
    val Batch = "scholarchain/embedding-batch/v1"
    val DeadLetter = "scholarchain/embedding-dead-letter/v1"
    val Context = "scholarchain/semantic-context/v1"
  }

  def hashId(tag: String, fields: Seq[String]): String =
    "sha256:" + StableIds.hashFields(tag, fields*)

  /**
   * Profiles (`prf:`) stand for researcher and community documents, chunks (`chk:`) for the rest.
   */
  def keyKind(t: VectorDocumentType): IdKind = t match {
    case VectorDocumentType.ResearcherProfile | VectorDocumentType.CollaborationCommunity =>
      IdKind.Profile
    case _ => IdKind.Chunk
  }

  /** The vector key has the id shape its document class uses. */
  def vectorKey(key: String, t: VectorDocumentType, path: String): Errors =
    if (t == null) anyId(key, Seq(IdKind.Profile, IdKind.Chunk), path)
    else id(key, keyKind(t), path)

  def modelRef(modelId: String, modelVersion: String, dimension: Int): Errors = {
    val base =
      matches(
        modelId,
        EmbeddingModelVersion.ModelIdShape,
        "embedding model identifier",
        "modelId"
      ) ++
        versionLabel(modelVersion, "modelVersion") ++
        check(
          dimension >= 1 && dimension <= EmbeddingModelVersion.MaxDimension,
          "dimension",
          ErrorCode.NumericRange,
          s"must be in [1, ${EmbeddingModelVersion.MaxDimension}], got $dimension"
        )
    if (base.nonEmpty) base
    else
      check(
        EmbeddingModelVersion.label(modelId, modelVersion).length <=
          EmbeddingModelVersion.MaxLabelChars,
        "modelVersion",
        ErrorCode.Invariant,
        s"the model label is at most ${EmbeddingModelVersion.MaxLabelChars} characters"
      )
  }

  /** Index, document class and pointer agree with each other. */
  def target(
      index: VectorIndexName,
      t: VectorDocumentType,
      pointer: ObjectPointer,
      contentHash: String
  ): Errors =
    present(index, "indexName") ++ present(t, "documentType") ++
      (if (index == null || t == null) ok
       else
         check(
           index.documentType == t,
           "documentType",
           ErrorCode.Invariant,
           s"index ${index.wire} stores ${index.documentType.wire} documents"
         )) ++
      nested(pointer, "textPointer") ++
      id(contentHash, IdKind.ContentHash, "contentHash") ++
      (if (pointer == null) ok
       else
         check(
           pointer.contentHash == contentHash,
           "contentHash",
           ErrorCode.IdMismatch,
           "must equal textPointer.contentHash"
         ))

  def failed[A](path: String, code: ErrorCode, message: String): Validated[A] =
    Left(ValidationErrors(Vector(ValidationError(path, code, message))))
}

import EmbeddingSupport.*

// ---- Model version ---------------------------------------------------------------------------------

/**
 * One embedding model as a pipeline recorded it: who produced the vectors, which version, and how
 * wide they are. The dimension is part of the model, not of the index: an index is compatible with
 * a model only when the two agree ([[compatibleWith]]).
 *
 * @param modelId
 *   the model's name, letters, digits and `-` only (no `.`), at most 32 characters, so that the
 *   [[label]] `<modelId>.<modelVersion>` splits unambiguously at its first `.`
 * @param modelVersion
 *   version label of the model's weights or of the local algorithm. Any change to what the model
 *   outputs for the same text MUST change this value: it is half of the [[EmbeddingIdentity]].
 * @param dimension
 *   width of every vector it produces. The Phase 7 vector manifest declares 1024, and the model
 *   record, not core, decides the real value.
 * @param provenance
 *   the run and transformation that registered this model version
 */
@allowUnknownKeys(false)
final case class EmbeddingModelVersion(
    schemaVersion: Int,
    modelId: String,
    modelVersion: String,
    dimension: Int,
    distanceMetric: DistanceMetric,
    providerKind: EmbeddingProviderKind,
    provenance: Provenance
) {

  /**
   * The value stored in [[VectorRecord.embeddingModelId]] and [[VectorIndexSpec.embeddingModelId]].
   */
  def label: String = EmbeddingModelVersion.label(modelId, modelVersion)

  /** True when `spec` has this model's dimension and metric, and names no other model. */
  def compatibleWith(spec: VectorIndexSpec): Boolean =
    spec.dimension == dimension && spec.distanceMetric == distanceMetric &&
      Option(spec.embeddingModelId).flatten.forall(_ == label)
}

object EmbeddingModelVersion {
  val family: SchemaFamily = SchemaFamily.EmbeddingModelVersionV

  /**
   * A core contract cap, not a transcribed service limit: the service limits are confirmed by hand.
   */
  val MaxDimension = 16384
  val MaxLabelChars = 64
  val ModelIdShape = "[A-Za-z0-9][A-Za-z0-9-]{0,31}".r

  def label(modelId: String, modelVersion: String): String = s"$modelId.$modelVersion"

  given Validator[EmbeddingModelVersion] = Validator.instance { m =>
    schemaVersion(m.schemaVersion, family) ++
      modelRef(m.modelId, m.modelVersion, m.dimension) ++
      present(m.distanceMetric, "distanceMetric") ++
      present(m.providerKind, "providerKind") ++
      nested(m.provenance, "provenance")
  }
  given ReadWriter[EmbeddingModelVersion] = Codecs.validated(macroRW[EmbeddingModelVersion])
}

// ---- The key rule ---------------------------------------------------------------------------------

/**
 * What a loader must do with one incoming embedding, given what the index already holds for its
 * key.
 */
enum IdentityDecision(val wire: String, val description: String) extends WireEnum {
  case Insert extends IdentityDecision("INSERT", "The key is absent: embed and write")
  case SkipUnchanged
      extends IdentityDecision(
        "SKIP_UNCHANGED",
        "Same key, same text hash, same model version: nothing to do"
      )
  case ReEmbed
      extends IdentityDecision(
        "RE_EMBED",
        "Same key and text, different model version: the vector must be recomputed"
      )
  case Conflict
      extends IdentityDecision(
        "CONFLICT",
        "The key refers to a different text hash: refuse and dead-letter, never overwrite"
      )
}

/** One vector key holding more than one text hash inside one set of identities. */
final case class IdentityConflict(vectorKey: String, contentHashes: Vector[String])

/**
 * The identity of one embedded vector: its key, the hash of the exact text it was computed from,
 * and the model label that computed it.
 *
 * THE RULE. A vector key refers to exactly one text hash for ever. A different text hash under an
 * existing key is a [[IdentityDecision.Conflict]], which is refused and reported. The same text
 * hash under the same model label is [[IdentityDecision.SkipUnchanged]]. The same text hash under a
 * new model label is [[IdentityDecision.ReEmbed]]: the text did not change, the vector must. The
 * functions here are pure so that every adapter, and every local fake, applies the same rule.
 */
final case class EmbeddingIdentity(vectorKey: String, contentHash: String, embeddingModelId: String)

object EmbeddingIdentity {

  given Validator[EmbeddingIdentity] = Validator.instance { i =>
    anyId(i.vectorKey, Seq(IdKind.Profile, IdKind.Chunk), "vectorKey") ++
      id(i.contentHash, IdKind.ContentHash, "contentHash") ++
      versionLabel(i.embeddingModelId, "embeddingModelId")
  }

  /**
   * The decision for `incoming`, given the identity stored under the same key (if any). An
   * `existing` identity for a DIFFERENT key is a caller bug, and is answered with `Conflict` so
   * that nothing is written on the strength of it.
   */
  def decide(existing: Option[EmbeddingIdentity], incoming: EmbeddingIdentity): IdentityDecision =
    existing match {
      case None => IdentityDecision.Insert
      case Some(e) if e.vectorKey != incoming.vectorKey => IdentityDecision.Conflict
      case Some(e) if e.contentHash != incoming.contentHash => IdentityDecision.Conflict
      case Some(e) if e.embeddingModelId != incoming.embeddingModelId => IdentityDecision.ReEmbed
      case Some(_) => IdentityDecision.SkipUnchanged
    }

  /** The identity a stored vector carries, or `None` when it has no embedding yet. */
  def of(record: VectorRecord): Option[EmbeddingIdentity] =
    Option(record.embeddingModelId).flatten.map(label =>
      EmbeddingIdentity(record.vectorKey, record.textPointer.contentHash, label)
    )

  /** Every key that holds more than one distinct text hash. Empty means the set is consistent. */
  def findConflicts(identities: Seq[EmbeddingIdentity]): Vector[IdentityConflict] =
    identities
      .groupBy(_.vectorKey)
      .toVector
      .collect {
        case (key, group) if group.map(_.contentHash).distinct.size > 1 =>
          IdentityConflict(key, group.map(_.contentHash).distinct.sorted.toVector)
      }
      .sortBy(_.vectorKey)
}

// ---- Content checks -------------------------------------------------------------------------------

/** The pure checks that decide whether a text may be embedded at all. */
object EmbeddingContent {

  /** A core contract cap on one text, in characters. */
  val MaxTextChars = 32000

  /**
   * The reason `text` cannot be embedded, or `None` when it can. A missing or blank text is
   * [[DeadLetterReason.EmptyText]], a text over [[MaxTextChars]] is
   * [[DeadLetterReason.OversizeText]], and a text with a control character other than tab, newline
   * or carriage return, or with an unpaired surrogate, is [[DeadLetterReason.MalformedContent]].
   */
  def refusal(text: String): Option[DeadLetterReason] =
    if (text == null || text.trim.isEmpty) Some(DeadLetterReason.EmptyText)
    else if (text.length > MaxTextChars) Some(DeadLetterReason.OversizeText)
    else if (malformed(text)) Some(DeadLetterReason.MalformedContent)
    else None

  /** [[refusal]], then a check that the text hashes to the pointer's content hash. */
  def refusal(text: String, pointer: ObjectPointer): Option[DeadLetterReason] =
    refusal(text).orElse(
      if (pointer != null && StableIds.textHash(text) != pointer.contentHash)
        Some(DeadLetterReason.ContentHashMismatch)
      else None
    )

  private def malformed(text: String): Boolean = {
    var i = 0
    var bad = false
    while (!bad && i < text.length) {
      val c = text.charAt(i)
      if (Character.isHighSurrogate(c)) {
        if (i + 1 < text.length && Character.isLowSurrogate(text.charAt(i + 1))) i += 1
        else bad = true
      } else if (Character.isLowSurrogate(c)) bad = true
      else if (Character.isISOControl(c) && c != '\n' && c != '\t' && c != '\r') bad = true
      i += 1
    }
    bad
  }
}

// ---- Work items -----------------------------------------------------------------------------------

/**
 * One text to embed. The text itself is NOT here: it lives in ordinary object storage and the item
 * carries its pointer and the hash the text must have, exactly as [[VectorRecord]] does.
 *
 * @param workItemId
 *   `sha256:` + H("scholarchain/embedding-work-item/v1", vectorKey, indexName, contentHash,
 *   modelId, modelVersion). It does not cover `attempt` or `provenance`, so a retry is the SAME
 *   item.
 * @param vectorKey
 *   the stable vector key: the `summaryId` of the text. `prf:` for researcher and community
 *   documents, `chk:` for the other classes.
 * @param contentHash
 *   hash of the exact text; equals `textPointer.contentHash`
 * @param modelId
 *   with `modelVersion` and `dimension`, the model that must embed this item
 * @param attempt
 *   failed attempts so far; 0 for a fresh item
 * @param provenance
 *   source dataset id and version, the pipeline run and the transformation that prepared the item
 */
@allowUnknownKeys(false)
final case class EmbeddingWorkItem(
    schemaVersion: Int,
    workItemId: String,
    vectorKey: String,
    indexName: VectorIndexName,
    documentType: VectorDocumentType,
    textPointer: ObjectPointer,
    contentHash: String,
    modelId: String,
    modelVersion: String,
    dimension: Int,
    attempt: Int,
    provenance: Provenance
) {
  def modelLabel: String = EmbeddingModelVersion.label(modelId, modelVersion)
  def identity: EmbeddingIdentity = EmbeddingIdentity(vectorKey, contentHash, modelLabel)

  /** The same item after one more failed attempt. */
  def retried: EmbeddingWorkItem = copy(attempt = attempt + 1)
}

object EmbeddingWorkItem {
  val family: SchemaFamily = SchemaFamily.EmbeddingWorkItemV

  /** The id of an item, from the fields it covers. */
  def idOf(
      vectorKey: String,
      indexName: VectorIndexName,
      contentHash: String,
      modelId: String,
      modelVersion: String
  ): String =
    hashId(Tags.WorkItem, Seq(vectorKey, indexName.wire, contentHash, modelId, modelVersion))

  given Validator[EmbeddingWorkItem] = Validator.instance { w =>
    val base = schemaVersion(w.schemaVersion, family) ++
      id(w.workItemId, IdKind.ContentHash, "workItemId") ++
      vectorKey(w.vectorKey, w.documentType, "vectorKey") ++
      target(w.indexName, w.documentType, w.textPointer, w.contentHash) ++
      modelRef(w.modelId, w.modelVersion, w.dimension) ++
      nonNegative(w.attempt.toLong, "attempt") ++
      nested(w.provenance, "provenance")
    if (base.nonEmpty) base
    else
      derived(
        w.workItemId,
        Right(idOf(w.vectorKey, w.indexName, w.contentHash, w.modelId, w.modelVersion)),
        "workItemId"
      )
  }
  given ReadWriter[EmbeddingWorkItem] = Codecs.validated(macroRW[EmbeddingWorkItem])

  /** Computes `workItemId` and validates. The text pointer's hash becomes the content hash. */
  def create(
      vectorKey: String,
      indexName: VectorIndexName,
      textPointer: ObjectPointer,
      model: EmbeddingModelVersion,
      provenance: Provenance
  ): Validated[EmbeddingWorkItem] =
    if (indexName == null || textPointer == null || model == null)
      failed("$", ErrorCode.Missing, "index, text pointer and model are required")
    else
      Validation.validate(
        EmbeddingWorkItem(
          family.current,
          idOf(vectorKey, indexName, textPointer.contentHash, model.modelId, model.modelVersion),
          vectorKey,
          indexName,
          indexName.documentType,
          textPointer,
          textPointer.contentHash,
          model.modelId,
          model.modelVersion,
          model.dimension,
          0,
          provenance
        )
      )
}

/** The decision after one failed attempt of a work item. */
sealed trait EmbeddingRetryDecision

object EmbeddingRetryDecision {

  /** Try again: `next` is the item with its attempt count raised. */
  final case class Retry(next: EmbeddingWorkItem) extends EmbeddingRetryDecision

  /**
   * Stop for this run: send the item to the dead-letter path with this reason. The total failed
   * attempts to record is `item.attempt + 1` (see [[EmbeddingDeadLetter.forItem]]). Only
   * [[DeadLetterReason.NonRetryableFailure]] is permanent; [[DeadLetterReason.RetriesExhausted]]
   * may be resubmitted by a later run.
   */
  final case class DeadLetter(reason: DeadLetterReason) extends EmbeddingRetryDecision
}

/** The retry rule, as a pure function, so that every queue adapter counts attempts the same way. */
object EmbeddingRetry {
  val DefaultMaxAttempts = 3

  /**
   * The decision after `item` failed once. `item.attempt` counts the failures BEFORE this one. A
   * non-retryable failure is dead-lettered at once; a retryable one is retried until `maxAttempts`
   * failures have happened, then dead-lettered as [[DeadLetterReason.RetriesExhausted]].
   */
  def decide(
      item: EmbeddingWorkItem,
      retryable: Boolean,
      maxAttempts: Int = DefaultMaxAttempts
  ): EmbeddingRetryDecision =
    if (!retryable) EmbeddingRetryDecision.DeadLetter(DeadLetterReason.NonRetryableFailure)
    else if (item.attempt + 1 >= maxAttempts)
      EmbeddingRetryDecision.DeadLetter(DeadLetterReason.RetriesExhausted)
    else EmbeddingRetryDecision.Retry(item.retried)
}

// ---- Results --------------------------------------------------------------------------------------

/**
 * What embedding one work item produced.
 *
 * @param embedding
 *   present exactly when `status` is EMBEDDED, and exactly `dimension` finite numbers wide
 * @param attempt
 *   the attempt that succeeded (0 when the first try did)
 * @param completedAt
 *   UTC instant; the only non-deterministic field, kept apart from the vector
 */
@allowUnknownKeys(false)
final case class EmbeddingResult(
    schemaVersion: Int,
    workItemId: String,
    vectorKey: String,
    indexName: VectorIndexName,
    documentType: VectorDocumentType,
    textPointer: ObjectPointer,
    contentHash: String,
    modelId: String,
    modelVersion: String,
    dimension: Int,
    status: EmbeddingStatus,
    embedding: Option[Vector[Double]],
    attempt: Int,
    completedAt: String,
    provenance: Provenance
) {
  def modelLabel: String = EmbeddingModelVersion.label(modelId, modelVersion)
  def identity: EmbeddingIdentity = EmbeddingIdentity(vectorKey, contentHash, modelLabel)

  /**
   * The [[VectorRecord]] this result becomes once the caller supplies the filterable metadata. Only
   * an EMBEDDED result has a vector; a skipped one yields a `MISSING` error. The record carries
   * this result's provenance, and its validator checks the metadata against the index.
   */
  def toVectorRecord(metadata: VectorMetadata): Validated[VectorRecord] =
    embedding.filter(_ => status == EmbeddingStatus.Embedded) match {
      case None =>
        failed("embedding", ErrorCode.Missing, s"a ${status.wire} result has no vector to store")
      case Some(vector) =>
        Validation.validate(
          VectorRecord(
            VectorRecord.family.current,
            vectorKey,
            indexName,
            metadata,
            textPointer,
            Some(vector),
            Some(modelLabel),
            provenance
          )
        )
    }
}

object EmbeddingResult {
  val family: SchemaFamily = SchemaFamily.EmbeddingResultV

  given Validator[EmbeddingResult] = Validator.instance { r =>
    val vector = Option(r.embedding).flatten
    val base = schemaVersion(r.schemaVersion, family) ++
      id(r.workItemId, IdKind.ContentHash, "workItemId") ++
      vectorKey(r.vectorKey, r.documentType, "vectorKey") ++
      target(r.indexName, r.documentType, r.textPointer, r.contentHash) ++
      modelRef(r.modelId, r.modelVersion, r.dimension) ++
      present(r.status, "status") ++
      present(r.embedding, "embedding") ++
      (if (r.status == null) ok
       else
         check(
           (r.status == EmbeddingStatus.Embedded) == vector.isDefined,
           "embedding",
           ErrorCode.Invariant,
           "a vector is present exactly when the status is EMBEDDED"
         )) ++
      vector.toVector.flatMap(v =>
        check(
          v.size == r.dimension,
          "embedding",
          ErrorCode.Invariant,
          s"holds ${v.size} numbers, the model's dimension is ${r.dimension}"
        ) ++ v.zipWithIndex.flatMap((x, i) => finite(x, s"embedding[$i]"))
      ) ++
      nonNegative(r.attempt.toLong, "attempt") ++
      utcInstant(r.completedAt, "completedAt") ++
      nested(r.provenance, "provenance")
    if (base.nonEmpty) base
    else
      derived(
        r.workItemId,
        Right(
          EmbeddingWorkItem.idOf(r.vectorKey, r.indexName, r.contentHash, r.modelId, r.modelVersion)
        ),
        "workItemId"
      )
  }
  given ReadWriter[EmbeddingResult] = Codecs.validated(macroRW[EmbeddingResult])

  /** A result for `item`: EMBEDDED with `vector`, or SKIPPED_UNCHANGED with none. */
  def create(
      item: EmbeddingWorkItem,
      status: EmbeddingStatus,
      vector: Option[Vector[Double]],
      completedAt: String,
      provenance: Provenance
  ): Validated[EmbeddingResult] =
    Validation.validate(
      EmbeddingResult(
        family.current,
        item.workItemId,
        item.vectorKey,
        item.indexName,
        item.documentType,
        item.textPointer,
        item.contentHash,
        item.modelId,
        item.modelVersion,
        item.dimension,
        status,
        vector,
        item.attempt,
        completedAt,
        provenance
      )
    )
}

// ---- Dead letters ---------------------------------------------------------------------------------

/**
 * Content that could not be embedded, kept instead of dropped. At least one locator is present, so
 * a dead letter always names what it concerns; malformed content may have no valid work item, which
 * is why the work item, the key, the index and the pointer are each optional.
 *
 * @param deadLetterId
 *   `sha256:` + H("scholarchain/embedding-dead-letter/v1", reason, workItemId, vectorKey, pointer
 *   URI and hash, pipelineRunId); an absent field hashes as the empty string
 * @param attempts
 *   the TOTAL number of failed embedder calls, including the one that dead-lettered the item: 3
 *   after three failed calls, 1 for a final failure on the first call, 0 for a refusal made before
 *   any embedder call
 * @param detail
 *   operator-facing text with no endpoint, ARN or access material ([[SafeText]]), at most
 *   [[EmbeddingDeadLetter.MaxDetailChars]] characters
 */
@allowUnknownKeys(false)
final case class EmbeddingDeadLetter(
    schemaVersion: Int,
    deadLetterId: String,
    workItemId: Option[String],
    vectorKey: Option[String],
    indexName: Option[VectorIndexName],
    textPointer: Option[ObjectPointer],
    reason: DeadLetterReason,
    detail: String,
    attempts: Int,
    deadLetteredAt: String,
    provenance: Provenance
)

object EmbeddingDeadLetter {
  val family: SchemaFamily = SchemaFamily.EmbeddingDeadLetterV
  val MaxDetailChars = 500

  def idOf(
      reason: DeadLetterReason,
      workItemId: Option[String],
      vectorKey: Option[String],
      textPointer: Option[ObjectPointer],
      pipelineRunId: String
  ): String =
    hashId(
      Tags.DeadLetter,
      Seq(
        reason.wire,
        workItemId.getOrElse(""),
        vectorKey.getOrElse(""),
        textPointer.fold("")(p => p.uri + "#" + p.contentHash),
        pipelineRunId
      )
    )

  given Validator[EmbeddingDeadLetter] = Validator.instance { d =>
    val locators = Seq(
      Option(d.workItemId).flatten,
      Option(d.vectorKey).flatten,
      Option(d.textPointer).flatten
    )
    val base = schemaVersion(d.schemaVersion, family) ++
      id(d.deadLetterId, IdKind.ContentHash, "deadLetterId") ++
      optId(d.workItemId, IdKind.ContentHash, "workItemId") ++
      present(d.vectorKey, "vectorKey") ++
      Option(d.vectorKey).flatten.toVector.flatMap(k =>
        anyId(k, Seq(IdKind.Profile, IdKind.Chunk), "vectorKey")
      ) ++
      present(d.indexName, "indexName") ++
      optNested(d.textPointer, "textPointer") ++
      check(
        locators.exists(_.isDefined),
        "workItemId",
        ErrorCode.Missing,
        "a dead letter names a work item, a vector key or a text pointer"
      ) ++
      present(d.reason, "reason") ++
      SafeText.safeMessage(d.detail, "detail") ++
      check(
        d.detail == null || d.detail.length <= MaxDetailChars,
        "detail",
        ErrorCode.Invariant,
        s"at most $MaxDetailChars characters"
      ) ++
      nonNegative(d.attempts.toLong, "attempts") ++
      utcInstant(d.deadLetteredAt, "deadLetteredAt") ++
      nested(d.provenance, "provenance")
    if (base.nonEmpty) base
    else
      derived(
        d.deadLetterId,
        Right(
          idOf(
            d.reason,
            d.workItemId,
            d.vectorKey,
            d.textPointer,
            d.provenance.pipelineRunId
          )
        ),
        "deadLetterId"
      )
  }
  given ReadWriter[EmbeddingDeadLetter] = Codecs.validated(macroRW[EmbeddingDeadLetter])

  /**
   * Dead-letters a work item. The detail is sanitized and cut to [[MaxDetailChars]].
   *
   * `attempts` is the TOTAL number of failed embedder calls, INCLUDING the one that dead-lettered
   * the item: 3 after three failed calls, 1 for a final failure on the first call, 0 for a refusal
   * made before any embedder call. It is deliberately NOT derived from `item.attempt`, which counts
   * only the failures BEFORE the current one ([[EmbeddingRetry.decide]]); a caller that
   * dead-letters after a failed call passes `item.attempt + 1`.
   */
  def forItem(
      item: EmbeddingWorkItem,
      reason: DeadLetterReason,
      detail: String,
      attempts: Int,
      deadLetteredAt: String,
      provenance: Provenance
  ): Validated[EmbeddingDeadLetter] =
    build(
      Some(item.workItemId),
      Some(item.vectorKey),
      Some(item.indexName),
      Some(item.textPointer),
      reason,
      detail,
      attempts,
      deadLetteredAt,
      provenance
    )

  /**
   * Dead-letters content that has no valid work item, for example an unreadable manifest row. No
   * embedder call was made for it, so `attempts` is always 0.
   */
  def forContent(
      vectorKey: Option[String],
      indexName: Option[VectorIndexName],
      textPointer: Option[ObjectPointer],
      reason: DeadLetterReason,
      detail: String,
      deadLetteredAt: String,
      provenance: Provenance
  ): Validated[EmbeddingDeadLetter] =
    build(None, vectorKey, indexName, textPointer, reason, detail, 0, deadLetteredAt, provenance)

  private def build(
      workItemId: Option[String],
      vectorKey: Option[String],
      indexName: Option[VectorIndexName],
      textPointer: Option[ObjectPointer],
      reason: DeadLetterReason,
      detail: String,
      attempts: Int,
      at: String,
      provenance: Provenance
  ): Validated[EmbeddingDeadLetter] =
    if (reason == null || provenance == null)
      failed("$", ErrorCode.Missing, "reason and provenance are required")
    else
      Validation.validate(
        EmbeddingDeadLetter(
          family.current,
          idOf(reason, workItemId, vectorKey, textPointer, provenance.pipelineRunId),
          workItemId,
          vectorKey,
          indexName,
          textPointer,
          reason,
          SafeText.sanitize(detail).take(MaxDetailChars),
          attempts,
          at,
          provenance
        )
      )
}

// ---- Batches --------------------------------------------------------------------------------------

/**
 * The manifest of one embedding batch (human decision 4: a manifest-driven batch behind the queue
 * port). It lists the work items, sorted by `workItemId`, all for one model.
 *
 * @param batchId
 *   `sha256:` + H("scholarchain/embedding-batch/v1", modelId, modelVersion, dimension, workItemIds
 *   in order). Two batches of the same items under the same model have the same id, so submitting
 *   one twice is idempotent.
 */
@allowUnknownKeys(false)
final case class EmbeddingBatchManifest(
    schemaVersion: Int,
    batchId: String,
    modelId: String,
    modelVersion: String,
    dimension: Int,
    items: Vector[EmbeddingWorkItem],
    createdAt: String,
    provenance: Provenance
) {
  def modelLabel: String = EmbeddingModelVersion.label(modelId, modelVersion)
}

object EmbeddingBatchManifest {
  val family: SchemaFamily = SchemaFamily.EmbeddingBatchManifestV

  /** A core contract cap on one batch; a larger input is split into several batches. */
  val MaxItems = 1000

  def idOf(
      modelId: String,
      modelVersion: String,
      dimension: Int,
      workItemIds: Seq[String]
  ): String =
    hashId(
      Tags.Batch,
      Seq(modelId, modelVersion, dimension.toString, workItemIds.size.toString) ++ workItemIds
    )

  given Validator[EmbeddingBatchManifest] = Validator.instance { b =>
    val items = Option(b.items).getOrElse(Vector.empty)
    val base = schemaVersion(b.schemaVersion, family) ++
      id(b.batchId, IdKind.ContentHash, "batchId") ++
      modelRef(b.modelId, b.modelVersion, b.dimension) ++
      nonEmpty(b.items, "items") ++
      check(
        items.size <= MaxItems,
        "items",
        ErrorCode.Invariant,
        s"a batch holds at most $MaxItems items, got ${items.size}"
      ) ++
      eachNested(b.items, "items") ++
      sortedDistinct(items.map(_.workItemId), "items") ++
      check(
        items.map(_.vectorKey).distinct.size == items.size,
        "items",
        ErrorCode.Invariant,
        "a vector key appears in at most one item of a batch"
      ) ++
      items.zipWithIndex.flatMap((w, i) =>
        check(
          w.modelId == b.modelId && w.modelVersion == b.modelVersion && w.dimension == b.dimension,
          s"items[$i]",
          ErrorCode.Invariant,
          "every item names the batch's model, version and dimension"
        )
      ) ++
      utcInstant(b.createdAt, "createdAt") ++
      nested(b.provenance, "provenance")
    if (base.nonEmpty) base
    else
      derived(
        b.batchId,
        Right(idOf(b.modelId, b.modelVersion, b.dimension, items.map(_.workItemId))),
        "batchId"
      )
  }
  given ReadWriter[EmbeddingBatchManifest] = Codecs.validated(macroRW[EmbeddingBatchManifest])

  /** Sorts the items, computes `batchId` and validates. */
  def create(
      model: EmbeddingModelVersion,
      items: Vector[EmbeddingWorkItem],
      createdAt: String,
      provenance: Provenance
  ): Validated[EmbeddingBatchManifest] =
    if (model == null || items == null || items.exists(_ == null))
      failed("$", ErrorCode.Missing, "model and items are required")
    else {
      val sorted = items.sortBy(_.workItemId)
      Validation.validate(
        EmbeddingBatchManifest(
          family.current,
          idOf(model.modelId, model.modelVersion, model.dimension, sorted.map(_.workItemId)),
          model.modelId,
          model.modelVersion,
          model.dimension,
          sorted,
          createdAt,
          provenance
        )
      )
    }
}

/** The counter names an embedding stage writes into [[RunLedger.counters]] (UPPER_SNAKE_CASE). */
object EmbeddingLedgerCounters {
  val ItemsSubmitted = "ITEMS_SUBMITTED"
  val ItemsEmbedded = "ITEMS_EMBEDDED"
  val ItemsSkippedUnchanged = "ITEMS_SKIPPED_UNCHANGED"
  val ItemsRetried = "ITEMS_RETRIED"
  val ItemsDeadLettered = "ITEMS_DEAD_LETTERED"

  val All: Vector[String] =
    Vector(ItemsSubmitted, ItemsEmbedded, ItemsSkippedUnchanged, ItemsRetried, ItemsDeadLettered)
}

/**
 * What one batch produced: a result, a retry or a dead letter for every item, and nothing else.
 * [[EmbeddingBatchOutcome.reconcile]] proves that against the batch.
 *
 * @param retries
 *   the items to try again, each with its attempt count already raised. The caller resubmits them
 *   with [[EmbeddingBatchOutcome.retryBatch]].
 */
@allowUnknownKeys(false)
final case class EmbeddingBatchOutcome(
    schemaVersion: Int,
    batchId: String,
    results: Vector[EmbeddingResult],
    retries: Vector[EmbeddingWorkItem],
    deadLetters: Vector[EmbeddingDeadLetter],
    startedAt: String,
    finishedAt: String,
    provenance: Provenance
) {

  /** The [[RunLedger.counters]] of this outcome, named by [[EmbeddingLedgerCounters]]. */
  def counters: Map[String, Long] = {
    val embedded = results.count(_.status == EmbeddingStatus.Embedded).toLong
    val skipped = results.count(_.status == EmbeddingStatus.SkippedUnchanged).toLong
    Map(
      EmbeddingLedgerCounters.ItemsSubmitted -> (results.size + retries.size +
        deadLetters.count(_.workItemId.isDefined)).toLong,
      EmbeddingLedgerCounters.ItemsEmbedded -> embedded,
      EmbeddingLedgerCounters.ItemsSkippedUnchanged -> skipped,
      EmbeddingLedgerCounters.ItemsRetried -> retries.size.toLong,
      EmbeddingLedgerCounters.ItemsDeadLettered -> deadLetters.size.toLong
    )
  }
}

object EmbeddingBatchOutcome {
  val family: SchemaFamily = SchemaFamily.EmbeddingBatchOutcomeV

  given Validator[EmbeddingBatchOutcome] = Validator.instance { o =>
    val ids =
      Option(o.results).getOrElse(Vector.empty).map(_.workItemId) ++
        Option(o.retries).getOrElse(Vector.empty).map(_.workItemId) ++
        Option(o.deadLetters).getOrElse(Vector.empty).flatMap(_.workItemId)
    schemaVersion(o.schemaVersion, family) ++
      id(o.batchId, IdKind.ContentHash, "batchId") ++
      eachNested(o.results, "results") ++
      eachNested(o.retries, "retries") ++
      eachNested(o.deadLetters, "deadLetters") ++
      check(
        ids.distinct.size == ids.size,
        "results",
        ErrorCode.Invariant,
        "a work item has exactly one outcome: a result, a retry or a dead letter"
      ) ++
      utcInstant(o.startedAt, "startedAt") ++
      utcInstant(o.finishedAt, "finishedAt") ++
      (if (isUtcInstant(o.startedAt) && isUtcInstant(o.finishedAt))
         check(
           !java.time.Instant.parse(o.finishedAt).isBefore(java.time.Instant.parse(o.startedAt)),
           "finishedAt",
           ErrorCode.Invariant,
           "must not be before startedAt"
         )
       else ok) ++
      nested(o.provenance, "provenance")
  }
  given ReadWriter[EmbeddingBatchOutcome] = Codecs.validated(macroRW[EmbeddingBatchOutcome])

  /**
   * Checks the outcome against its batch: the batch id agrees, every item of the batch has exactly
   * one outcome, no outcome names an item the batch does not hold, each retry is its item with the
   * attempt raised by one, and each result agrees with its item's key, text hash and model. Dead
   * letters without a work item (refused rows) are allowed and not counted against the batch.
   */
  def reconcile(
      batch: EmbeddingBatchManifest,
      outcome: EmbeddingBatchOutcome
  ): Validated[EmbeddingBatchOutcome] =
    Validation.validate(outcome).flatMap { o =>
      val byId = batch.items.map(i => i.workItemId -> i).toMap
      val accounted =
        o.results.map(_.workItemId) ++ o.retries
          .map(_.workItemId) ++ o.deadLetters.flatMap(_.workItemId)
      val errors =
        check(
          o.batchId == batch.batchId,
          "batchId",
          ErrorCode.IdMismatch,
          s"outcome is for ${o.batchId}, the batch is ${batch.batchId}"
        ) ++
          byId.keySet.toVector.sorted
            .filterNot(accounted.contains)
            .map(i =>
              ValidationError("results", ErrorCode.Missing, s"work item $i has no outcome")
            ) ++
          accounted
            .filterNot(byId.contains)
            .map(i =>
              ValidationError("results", ErrorCode.Invariant, s"work item $i is not in the batch")
            ) ++
          o.retries.flatMap(r =>
            byId
              .get(r.workItemId)
              .toVector
              .flatMap(i =>
                check(
                  r == i.retried,
                  "retries",
                  ErrorCode.Invariant,
                  s"retry ${r.workItemId} must be the item with attempt ${i.attempt + 1}"
                )
              )
          ) ++
          o.results.flatMap(r =>
            byId
              .get(r.workItemId)
              .toVector
              .flatMap(i =>
                check(
                  r.identity == i.identity && r.dimension == i.dimension,
                  "results",
                  ErrorCode.Invariant,
                  s"result ${r.workItemId} disagrees with its item on key, text hash or model"
                )
              )
          )
      if (errors.isEmpty) Right(o) else Left(ValidationErrors(errors))
    }

  /** The batch of this outcome's retries, or `None` when nothing is to be retried. */
  def retryBatch(
      outcome: EmbeddingBatchOutcome,
      model: EmbeddingModelVersion,
      createdAt: String,
      provenance: Provenance
  ): Option[Validated[EmbeddingBatchManifest]] =
    if (outcome.retries.isEmpty) None
    else Some(EmbeddingBatchManifest.create(model, outcome.retries, createdAt, provenance))
}

// ---- Semantic context -----------------------------------------------------------------------------

/**
 * One retrieved text in a [[SemanticContext]]: a short excerpt, the key and pointer that resolve it
 * to the full text, and the records it was generated from.
 *
 * @param ordinal
 *   1-based rank in the context
 * @param score
 *   the store's raw similarity score; it ranks texts and is never a fact about the researcher
 * @param snippet
 *   one-line excerpt, at most [[SemanticContext.MaxSnippetChars]] characters
 * @param sourceRecordIds
 *   the records the text was generated from, as on [[SemanticSummary.sourceRecordIds]]; at least
 *   one
 */
@allowUnknownKeys(false)
final case class SemanticContextEntry(
    ordinal: Int,
    vectorKey: String,
    indexName: VectorIndexName,
    documentType: VectorDocumentType,
    subjectId: String,
    score: Double,
    snippet: String,
    textPointer: ObjectPointer,
    embeddingModelId: String,
    sourceRecordIds: Vector[String]
)

object SemanticContextEntry {
  given Validator[SemanticContextEntry] = Validator.instance { e =>
    positive(e.ordinal.toLong, "ordinal") ++
      vectorKey(e.vectorKey, e.documentType, "vectorKey") ++
      present(e.indexName, "indexName") ++ present(e.documentType, "documentType") ++
      (if (e.indexName == null || e.documentType == null) ok
       else
         check(
           e.indexName.documentType == e.documentType,
           "documentType",
           ErrorCode.Invariant,
           s"index ${e.indexName.wire} stores ${e.indexName.documentType.wire} documents"
         ) ++
           anyId(e.subjectId, VectorMetadata.subjectKinds(e.documentType), "subjectId")) ++
      finite(e.score, "score") ++
      nonBlank(e.snippet, "snippet") ++
      (if (e.snippet == null) ok
       else
         check(
           e.snippet.length <= SemanticContext.MaxSnippetChars,
           "snippet",
           ErrorCode.Invariant,
           s"at most ${SemanticContext.MaxSnippetChars} characters; the full text is behind textPointer"
         ) ++
           check(
             !e.snippet.exists(c => c == '\n' || c == '\r'),
             "snippet",
             ErrorCode.Invariant,
             "must be one line"
           )) ++
      nested(e.textPointer, "textPointer") ++
      versionLabel(e.embeddingModelId, "embeddingModelId") ++
      nonEmpty(e.sourceRecordIds, "sourceRecordIds") ++
      nonBlankAll(e.sourceRecordIds, "sourceRecordIds") ++
      distinct(e.sourceRecordIds, "sourceRecordIds")
  }
  given ReadWriter[SemanticContextEntry] = Codecs.validated(macroRW[SemanticContextEntry])
}

/**
 * The compact format in which retrieved text reaches the synthesis agent. It is a ranked list of
 * short excerpts, each with the key and object pointer that resolve it to its full text and the
 * source records it came from, plus the provenance of the retrieval that built it.
 *
 * WHAT IT IS NOT. A context is similarity-ranked text. Exact counts, shortest paths, components and
 * bridge metrics come from the graph and metric stores, never from a context: [[render]] says so in
 * its first line, so a prompt built from it carries the warning.
 *
 * @param contextId
 *   `sha256:` + H("scholarchain/semantic-context/v1", queryId, count, then vectorKey, contentHash
 *   and embeddingModelId of each entry in order)
 * @param queryId
 *   the query this context answers, when there is one
 */
@allowUnknownKeys(false)
final case class SemanticContext(
    schemaVersion: Int,
    contextId: String,
    queryId: Option[String],
    entries: Vector[SemanticContextEntry],
    provenance: Provenance
) {

  /** Deterministic one-line-per-entry text for a prompt. */
  def render: String = {
    val lines = entries.map { e =>
      val score = java.lang.String.format(java.util.Locale.ROOT, "%.4f", Double.box(e.score))
      s"[${e.ordinal}] ${e.documentType.wire} ${e.vectorKey} score=$score :: ${e.snippet}"
    }
    ("SEMANTIC-CONTEXT similarity only; not exact facts" +: lines).mkString("\n")
  }
}

object SemanticContext {
  val family: SchemaFamily = SchemaFamily.SemanticContextV
  val MaxEntries = 20
  val MaxSnippetChars = 600
  val MaxTotalSnippetChars = 8000

  def idOf(queryId: Option[String], entries: Seq[SemanticContextEntry]): String =
    hashId(
      Tags.Context,
      Seq(queryId.getOrElse(""), entries.size.toString) ++
        entries.flatMap(e => Seq(e.vectorKey, e.textPointer.contentHash, e.embeddingModelId))
    )

  given Validator[SemanticContext] = Validator.instance { c =>
    val entries = Option(c.entries).getOrElse(Vector.empty)
    val base = schemaVersion(c.schemaVersion, family) ++
      id(c.contextId, IdKind.ContentHash, "contextId") ++
      optId(c.queryId, IdKind.Query, "queryId") ++
      nonEmpty(c.entries, "entries") ++
      check(
        entries.size <= MaxEntries,
        "entries",
        ErrorCode.Invariant,
        s"at most $MaxEntries entries, got ${entries.size}"
      ) ++
      eachNested(c.entries, "entries") ++
      check(
        entries.map(_.ordinal) == (1 to entries.size).toVector,
        "entries",
        ErrorCode.Invariant,
        "ordinals run 1..n in order"
      ) ++
      check(
        entries.map(_.vectorKey).distinct.size == entries.size,
        "entries",
        ErrorCode.Invariant,
        "a vector key appears at most once"
      ) ++
      check(
        entries.map(e => Option(e.snippet).fold(0)(_.length)).sum <= MaxTotalSnippetChars,
        "entries",
        ErrorCode.Invariant,
        s"the snippets hold at most $MaxTotalSnippetChars characters in total"
      ) ++
      nested(c.provenance, "provenance")
    if (base.nonEmpty) base
    else derived(c.contextId, Right(idOf(c.queryId, entries)), "contextId")
  }
  given ReadWriter[SemanticContext] = Codecs.validated(macroRW[SemanticContext])

  /** Computes `contextId` and validates. */
  def create(
      queryId: Option[String],
      entries: Vector[SemanticContextEntry],
      provenance: Provenance
  ): Validated[SemanticContext] =
    if (entries == null || entries.exists(e => e == null || e.textPointer == null))
      failed("entries", ErrorCode.Missing, "every entry and its text pointer are required")
    else
      Validation.validate(
        SemanticContext(family.current, idOf(queryId, entries), queryId, entries, provenance)
      )
}
