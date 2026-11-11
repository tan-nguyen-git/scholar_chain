package scholarchain.core

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.core.ids.StableIds
import scholarchain.core.model.*
import scholarchain.core.ports.*
import scholarchain.core.validation.{ErrorCode, Validation, Validator}

/**
 * Module contract tests for the Phase 8 embedding contracts: the model-version record, the work
 * item, result, dead letter, batch and outcome records, the vector-key identity rule, the retry
 * rule, the semantic context and the two embedding ports. Wire-format tests of every record are in
 * [[WireFormatSpec]] through the golden files.
 */
class EmbeddingContractSpec extends AnyFunSuite with Matchers {
  import Fixtures.*

  private def codesOf[A: Validator](a: A): Set[ErrorCode] =
    Validation.validate(a).fold(_.codes, _ => Set.empty)

  private def valid[A: Validator](a: A): Boolean = Validation.isValid(a)

  private val Now = "2026-11-10T09:00:05Z"

  /** A second item: a paper abstract under a chunk key, in the same batch model. */
  private val paperText = "A selected paper about bounded collaboration graphs."
  private val paperHash = StableIds.textHash(paperText)
  private val paperKey: String =
    StableIds.unsafe(StableIds.chunkId(Work1, "graph-v1", "WORK", None, paperHash))
  private val paperPointer = ObjectPointer("scholarchain-rag", "papers/work1.json", paperHash)
  private val paperItem: EmbeddingWorkItem = ok(
    EmbeddingWorkItem.create(
      paperKey,
      VectorIndexName.PaperAbstractV1,
      paperPointer,
      embeddingModel,
      embedProv
    )
  )

  // ---- Model version -----------------------------------------------------------------------------

  test("a model version records id, version, dimension and provider, and has a stable label") {
    valid(embeddingModel) shouldBe true
    embeddingModel.label shouldBe "local-hash.1.0.0"
    valid(embeddingModel.copy(dimension = 1024)) shouldBe true
    valid(embeddingModel.copy(providerKind = EmbeddingProviderKind.Hosted)) shouldBe true
  }

  test("a model version refuses a bad dimension, id, version, metric or missing provenance") {
    codesOf(embeddingModel.copy(dimension = 0)) shouldBe Set(ErrorCode.NumericRange)
    codesOf(embeddingModel.copy(dimension = EmbeddingModelVersion.MaxDimension + 1)) shouldBe
      Set(ErrorCode.NumericRange)
    codesOf(embeddingModel.copy(modelId = "local.hash")) shouldBe Set(ErrorCode.MalformedId)
    codesOf(embeddingModel.copy(modelId = "")) should contain(ErrorCode.Blank)
    codesOf(embeddingModel.copy(modelVersion = "v 1")) shouldBe Set(ErrorCode.MalformedId)
    codesOf(embeddingModel.copy(modelVersion = "9" * 60)) shouldBe Set(ErrorCode.Invariant)
    codesOf(embeddingModel.copy(distanceMetric = null)) shouldBe Set(ErrorCode.Missing)
    codesOf(embeddingModel.copy(providerKind = null)) shouldBe Set(ErrorCode.Missing)
    codesOf(embeddingModel.copy(schemaVersion = 2)) shouldBe Set(ErrorCode.UnsupportedSchemaVersion)
    codesOf(embeddingModel.copy(provenance = null)) shouldBe Set(ErrorCode.Missing)
  }

  test("a model is compatible with an index only when dimension, metric and model agree") {
    val spec = vectorIndexSpec.copy(embeddingModelId = None)
    embeddingModel.compatibleWith(spec) shouldBe true
    embeddingModel.compatibleWith(spec.copy(embeddingModelId = Some(embeddingModel.label))) shouldBe
      true
    embeddingModel.compatibleWith(
      spec.copy(embeddingModelId = Some("other-model.2"))
    ) shouldBe false
    embeddingModel.compatibleWith(spec.copy(dimension = 1024)) shouldBe false
    embeddingModel.compatibleWith(spec.copy(distanceMetric = DistanceMetric.Euclidean)) shouldBe
      false
  }

  // ---- Work items --------------------------------------------------------------------------------

  test("a work item points at its text, names its model, and derives its id") {
    valid(embeddingItem) shouldBe true
    embeddingItem.contentHash shouldBe textPointer.contentHash
    embeddingItem.documentType shouldBe VectorDocumentType.ResearcherProfile
    embeddingItem.attempt shouldBe 0
    embeddingItem.provenance.pipelineRunId shouldBe EmbedRunId
    embeddingItem.provenance.transformationId shouldBe "rag.embed-summaries"
    embeddingItem.provenance.sources.map(_.datasetId).distinct shouldBe Vector("dblp")
    embeddingItem.modelLabel shouldBe embeddingModel.label
    valid(paperItem) shouldBe true
    paperItem.vectorKey should startWith("chk:")
  }

  test("a work item id covers key, index, text hash and model, and no more") {
    val other = ok(
      EmbeddingWorkItem.create(
        semanticSummary.summaryId,
        VectorIndexName.ResearcherProfileV1,
        textPointer,
        embeddingModel.copy(modelVersion = "2.0.0"),
        embedProv
      )
    )
    other.workItemId should not be embeddingItem.workItemId
    // a retry is the same item: the attempt count is outside the id
    embeddingItem.retried.workItemId shouldBe embeddingItem.workItemId
    valid(embeddingItem.retried) shouldBe true
    embeddingItem.retried.attempt shouldBe 1
    codesOf(embeddingItem.copy(modelVersion = "2.0.0")) shouldBe Set(ErrorCode.IdMismatch)
    codesOf(embeddingItem.copy(workItemId = StableIds.textHash("x"))) shouldBe
      Set(ErrorCode.IdMismatch)
  }

  test("a work item refuses a key, hash, pointer, index or provenance that disagree") {
    codesOf(embeddingItem.copy(contentHash = paperHash)) shouldBe Set(ErrorCode.IdMismatch)
    // a profile key under a paper-abstract document class: wrong index AND wrong key shape
    codesOf(embeddingItem.copy(documentType = VectorDocumentType.PaperAbstract)) shouldBe
      Set(ErrorCode.Invariant, ErrorCode.MalformedId)
    // a chunk key under a profile document class
    codesOf(embeddingItem.copy(vectorKey = paperKey)) shouldBe Set(ErrorCode.MalformedId)
    codesOf(embeddingItem.copy(vectorKey = RunId)) shouldBe Set(ErrorCode.MalformedId)
    codesOf(embeddingItem.copy(textPointer = null)) should contain(ErrorCode.Missing)
    codesOf(embeddingItem.copy(indexName = null)) should contain(ErrorCode.Missing)
    codesOf(embeddingItem.copy(attempt = -1)) shouldBe Set(ErrorCode.NumericRange)
    codesOf(embeddingItem.copy(dimension = 0)) shouldBe Set(ErrorCode.NumericRange)
    codesOf(embeddingItem.copy(schemaVersion = 9)) shouldBe Set(ErrorCode.UnsupportedSchemaVersion)
    codesOf(embeddingItem.copy(provenance = null)) shouldBe Set(ErrorCode.Missing)
  }

  test("create refuses a pointer whose key is not valid, instead of building a bad item") {
    EmbeddingWorkItem
      .create(RunId, VectorIndexName.ResearcherProfileV1, textPointer, embeddingModel, embedProv)
      .isLeft shouldBe true
    EmbeddingWorkItem
      .create(
        semanticSummary.summaryId,
        VectorIndexName.ResearcherProfileV1,
        null,
        embeddingModel,
        embedProv
      )
      .isLeft shouldBe true
  }

  // ---- The key rule ------------------------------------------------------------------------------

  test("the same key with the same text hash and model is skipped as unchanged") {
    val id = embeddingItem.identity
    EmbeddingIdentity.decide(Some(id), id) shouldBe IdentityDecision.SkipUnchanged
    EmbeddingIdentity.decide(None, id) shouldBe IdentityDecision.Insert
  }

  test("the same key with a different text hash is a conflict, never an overwrite") {
    val id = embeddingItem.identity
    val changedText = id.copy(contentHash = paperHash)
    EmbeddingIdentity.decide(Some(id), changedText) shouldBe IdentityDecision.Conflict
    // a model change does not hide a text change
    EmbeddingIdentity.decide(
      Some(id),
      changedText.copy(embeddingModelId = "local-hash.2.0.0")
    ) shouldBe IdentityDecision.Conflict
  }

  test("the same key and text under a new model version must be re-embedded") {
    val id = embeddingItem.identity
    EmbeddingIdentity.decide(
      Some(id),
      id.copy(embeddingModelId = "local-hash.2.0.0")
    ) shouldBe IdentityDecision.ReEmbed
  }

  test("an identity stored under another key is answered with a conflict") {
    val id = embeddingItem.identity
    EmbeddingIdentity.decide(Some(id.copy(vectorKey = paperKey)), id) shouldBe
      IdentityDecision.Conflict
  }

  test("a stored vector's identity is its key, its text hash and its model") {
    EmbeddingIdentity.of(vectorRecord) shouldBe Some(
      EmbeddingIdentity(vectorRecord.vectorKey, textPointer.contentHash, "embed-v1")
    )
    EmbeddingIdentity.of(vectorRecord.copy(embedding = None, embeddingModelId = None)) shouldBe None
    valid(embeddingItem.identity) shouldBe true
    codesOf(embeddingItem.identity.copy(vectorKey = "nope")) shouldBe Set(ErrorCode.MalformedId)
  }

  test("a set of identities is checked for a key that holds two texts") {
    val a = embeddingItem.identity
    val b = a.copy(contentHash = paperHash)
    val c = paperItem.identity
    EmbeddingIdentity.findConflicts(Vector(a, c)) shouldBe Vector.empty
    EmbeddingIdentity.findConflicts(Vector(a, a)) shouldBe Vector.empty
    EmbeddingIdentity.findConflicts(Vector(a, b, c)) shouldBe
      Vector(IdentityConflict(a.vectorKey, Vector(a.contentHash, paperHash).sorted))
  }

  // ---- Content checks ----------------------------------------------------------------------------

  test("content that cannot be embedded is classified before any model sees it") {
    EmbeddingContent.refusal(ChunkText) shouldBe None
    EmbeddingContent.refusal("line one\nline two\ttabbed\r\n") shouldBe None
    EmbeddingContent.refusal(null) shouldBe Some(DeadLetterReason.EmptyText)
    EmbeddingContent.refusal("   \n ") shouldBe Some(DeadLetterReason.EmptyText)
    EmbeddingContent.refusal("x" * (EmbeddingContent.MaxTextChars + 1)) shouldBe
      Some(DeadLetterReason.OversizeText)
    EmbeddingContent.refusal("x" * EmbeddingContent.MaxTextChars) shouldBe None
    EmbeddingContent.refusal("bad \u0000 byte") shouldBe Some(DeadLetterReason.MalformedContent)
    EmbeddingContent.refusal("bad \u001b escape") shouldBe Some(DeadLetterReason.MalformedContent)
    EmbeddingContent.refusal("lone \ud800 surrogate") shouldBe
      Some(DeadLetterReason.MalformedContent)
    EmbeddingContent.refusal("lone \udc00 surrogate") shouldBe
      Some(DeadLetterReason.MalformedContent)
    EmbeddingContent.refusal("pair 😀 ok") shouldBe None
  }

  test("text read from a pointer must hash to the pointer's content hash") {
    val pointer = ObjectPointer("scholarchain-rag", "t/a.txt", StableIds.textHash(ChunkText))
    EmbeddingContent.refusal(ChunkText, pointer) shouldBe None
    EmbeddingContent.refusal(ChunkText + " changed", pointer) shouldBe
      Some(DeadLetterReason.ContentHashMismatch)
    EmbeddingContent.refusal("", pointer) shouldBe Some(DeadLetterReason.EmptyText)
  }

  // ---- Retry rule --------------------------------------------------------------------------------

  test("a retryable failure is retried until the attempt limit, then dead-lettered") {
    EmbeddingRetry.decide(embeddingItem, retryable = true) shouldBe
      EmbeddingRetryDecision.Retry(embeddingItem.retried)
    val second = embeddingItem.retried
    EmbeddingRetry.decide(second, retryable = true) shouldBe
      EmbeddingRetryDecision.Retry(second.retried)
    EmbeddingRetry.decide(second.retried, retryable = true) shouldBe
      EmbeddingRetryDecision.DeadLetter(DeadLetterReason.RetriesExhausted)
    EmbeddingRetry.decide(embeddingItem, retryable = true, maxAttempts = 1) shouldBe
      EmbeddingRetryDecision.DeadLetter(DeadLetterReason.RetriesExhausted)
  }

  test("a failure that a retry cannot fix is dead-lettered at once") {
    EmbeddingRetry.decide(embeddingItem, retryable = false) shouldBe
      EmbeddingRetryDecision.DeadLetter(DeadLetterReason.NonRetryableFailure)
  }

  // ---- Results -----------------------------------------------------------------------------------

  test("an embedded result carries a vector of the model's width, a skipped one carries none") {
    valid(embeddingResult) shouldBe true
    embeddingResult.identity shouldBe embeddingItem.identity
    val skipped = ok(
      EmbeddingResult.create(embeddingItem, EmbeddingStatus.SkippedUnchanged, None, Now, embedProv)
    )
    valid(skipped) shouldBe true
    codesOf(embeddingResult.copy(embedding = None)) shouldBe Set(ErrorCode.Invariant)
    codesOf(skipped.copy(embedding = Some(Vector(0.1, 0.2, 0.3)))) shouldBe
      Set(ErrorCode.Invariant)
    codesOf(embeddingResult.copy(embedding = Some(Vector(0.1, 0.2)))) shouldBe
      Set(ErrorCode.Invariant)
    codesOf(embeddingResult.copy(embedding = Some(Vector(0.1, Double.NaN, 0.3)))) shouldBe
      Set(ErrorCode.NumericRange)
    codesOf(
      embeddingResult.copy(embedding = Some(Vector(0.1, Double.PositiveInfinity, 0.3)))
    ) shouldBe
      Set(ErrorCode.NumericRange)
  }

  test("a result refuses a wrong id, hash, time, model or missing provenance") {
    codesOf(embeddingResult.copy(modelId = "other-model")) shouldBe Set(ErrorCode.IdMismatch)
    codesOf(embeddingResult.copy(contentHash = paperHash)) shouldBe Set(ErrorCode.IdMismatch)
    codesOf(embeddingResult.copy(completedAt = "yesterday")) shouldBe Set(ErrorCode.Invariant)
    codesOf(embeddingResult.copy(status = null)) should contain(ErrorCode.Missing)
    codesOf(embeddingResult.copy(provenance = null)) shouldBe Set(ErrorCode.Missing)
  }

  test("an embedded result becomes a vector record with the model label and provenance") {
    val record = embeddingResult.toVectorRecord(vectorMetadata)
    record.isRight shouldBe true
    val r = record.toOption.get
    r.embeddingModelId shouldBe Some(embeddingModel.label)
    r.embedding shouldBe Some(Vector(0.125, -0.25, 0.5))
    r.textPointer shouldBe textPointer
    r.provenance shouldBe embedProv
    EmbeddingIdentity.of(r) shouldBe Some(embeddingResult.identity)
    // the metadata is checked against the index
    embeddingResult
      .toVectorRecord(vectorMetadata.copy(documentType = VectorDocumentType.PaperAbstract))
      .isLeft shouldBe true
  }

  test("a skipped result has no vector to turn into a record") {
    val skipped = ok(
      EmbeddingResult.create(embeddingItem, EmbeddingStatus.SkippedUnchanged, None, Now, embedProv)
    )
    skipped.toVectorRecord(vectorMetadata).fold(_.codes, _ => Set.empty) shouldBe
      Set(ErrorCode.Missing)
  }

  // ---- Dead letters ------------------------------------------------------------------------------

  test("a dead letter names what it concerns, why, and the run that refused it") {
    valid(embeddingDeadLetter) shouldBe true
    embeddingDeadLetter.reason shouldBe DeadLetterReason.MalformedContent
    embeddingDeadLetter.provenance.pipelineRunId shouldBe EmbedRunId
    embeddingDeadLetter.workItemId shouldBe None
    val forItem = ok(
      EmbeddingDeadLetter.forItem(
        embeddingItem.retried,
        DeadLetterReason.RetriesExhausted,
        "three transient failures",
        3,
        Now,
        embedProv
      )
    )
    forItem.workItemId shouldBe Some(embeddingItem.workItemId)
    forItem.attempts shouldBe 3
    forItem.deadLetterId should not be embeddingDeadLetter.deadLetterId
  }

  test("dead letter attempts is the total of failed embedder calls, including the last") {
    def letter(item: EmbeddingWorkItem, reason: DeadLetterReason, attempts: Int) =
      ok(EmbeddingDeadLetter.forItem(item, reason, "x", attempts, Now, embedProv))
    // three failed calls: the retry rule dead-letters on the third, item.attempt is 2 before it
    val third = embeddingItem.retried.retried
    EmbeddingRetry.decide(third, retryable = true) shouldBe
      EmbeddingRetryDecision.DeadLetter(DeadLetterReason.RetriesExhausted)
    letter(third, DeadLetterReason.RetriesExhausted, third.attempt + 1).attempts shouldBe 3
    // a final failure on the first call
    EmbeddingRetry.decide(embeddingItem, retryable = false) shouldBe
      EmbeddingRetryDecision.DeadLetter(DeadLetterReason.NonRetryableFailure)
    letter(
      embeddingItem,
      DeadLetterReason.NonRetryableFailure,
      embeddingItem.attempt + 1
    ).attempts shouldBe 1
    // a refusal before any embedder call
    letter(embeddingItem, DeadLetterReason.EmptyText, 0).attempts shouldBe 0
    EmbeddingDeadLetter
      .forContent(
        Some(semanticSummary.summaryId),
        None,
        None,
        DeadLetterReason.MalformedContent,
        "x",
        Now,
        embedProv
      )
      .map(_.attempts) shouldBe Right(0)
    // a negative count is refused
    EmbeddingDeadLetter
      .forItem(embeddingItem, DeadLetterReason.EmptyText, "x", -1, Now, embedProv)
      .isLeft shouldBe true
  }

  test("a dead letter id is derived, so the same refusal is the same letter") {
    val again = ok(
      EmbeddingDeadLetter.forContent(
        Some(semanticSummary.summaryId),
        Some(VectorIndexName.ResearcherProfileV1),
        Some(textPointer),
        DeadLetterReason.MalformedContent,
        "a different wording of the same refusal",
        "2026-11-10T10:00:00Z",
        embedProv
      )
    )
    again.deadLetterId shouldBe embeddingDeadLetter.deadLetterId
    codesOf(embeddingDeadLetter.copy(reason = DeadLetterReason.EmptyText)) shouldBe
      Set(ErrorCode.IdMismatch)
  }

  test("a dead letter with no locator, an unsafe detail or no provenance is refused") {
    codesOf(embeddingDeadLetter.copy(vectorKey = None, textPointer = None)) should contain(
      ErrorCode.Missing
    )
    codesOf(embeddingDeadLetter.copy(detail = "failed at https://example.invalid/x")) shouldBe
      Set(ErrorCode.Invariant)
    codesOf(embeddingDeadLetter.copy(detail = "")) should contain(ErrorCode.Blank)
    codesOf(embeddingDeadLetter.copy(detail = "x" * 501)) shouldBe Set(ErrorCode.Invariant)
    codesOf(embeddingDeadLetter.copy(attempts = -1)) shouldBe Set(ErrorCode.NumericRange)
    codesOf(embeddingDeadLetter.copy(vectorKey = Some("nope"))) shouldBe Set(ErrorCode.MalformedId)
    codesOf(embeddingDeadLetter.copy(provenance = null)) shouldBe Set(ErrorCode.Missing)
    EmbeddingDeadLetter
      .forContent(
        None,
        None,
        None,
        DeadLetterReason.MalformedContent,
        "unreadable row",
        Now,
        embedProv
      )
      .isLeft shouldBe true
  }

  test("a dead letter sanitizes the detail it is given and cuts it to the limit") {
    val letter = ok(
      EmbeddingDeadLetter.forItem(
        embeddingItem,
        DeadLetterReason.NonRetryableFailure,
        "refused by https://example.invalid/model " + "y" * 600,
        1,
        Now,
        embedProv
      )
    )
    letter.detail should not include "https://"
    letter.detail.length shouldBe EmbeddingDeadLetter.MaxDetailChars
  }

  // ---- Batches -----------------------------------------------------------------------------------

  test("a batch holds sorted items of one model and derives its id from them") {
    valid(embeddingBatch) shouldBe true
    val two = ok(
      EmbeddingBatchManifest.create(
        embeddingModel,
        Vector(embeddingItem, paperItem),
        Now,
        embedProv
      )
    )
    two.items.map(_.workItemId) shouldBe two.items.map(_.workItemId).sorted
    val swapped = ok(
      EmbeddingBatchManifest.create(
        embeddingModel,
        Vector(paperItem, embeddingItem),
        Now,
        embedProv
      )
    )
    swapped.batchId shouldBe two.batchId
    two.batchId should not be embeddingBatch.batchId
  }

  test("a batch refuses a stale id, a foreign model, a repeated key and an empty or huge list") {
    // the items changed but the id was not recomputed
    codesOf(embeddingBatch.copy(items = Vector(embeddingItem, paperItem))) shouldBe
      Set(ErrorCode.IdMismatch)
    codesOf(embeddingBatch.copy(batchId = StableIds.textHash("x"))) shouldBe
      Set(ErrorCode.IdMismatch)
    codesOf(embeddingBatch.copy(modelVersion = "2.0.0")) shouldBe Set(ErrorCode.Invariant)
    codesOf(embeddingBatch.copy(items = Vector.empty)) should contain(ErrorCode.Missing)
    codesOf(embeddingBatch.copy(items = Vector(embeddingItem, embeddingItem))) should contain(
      ErrorCode.Invariant
    )
    val sameKeyOtherText = embeddingItem.copy(contentHash = paperHash)
    sameKeyOtherText.vectorKey shouldBe embeddingItem.vectorKey
    val huge = Vector.fill(EmbeddingBatchManifest.MaxItems + 1)(embeddingItem)
    codesOf(embeddingBatch.copy(items = huge)) should contain(ErrorCode.Invariant)
    codesOf(embeddingBatch.copy(createdAt = "later")) shouldBe Set(ErrorCode.Invariant)
    codesOf(embeddingBatch.copy(provenance = null)) shouldBe Set(ErrorCode.Missing)
  }

  test("a batch cannot hold one vector key under two texts") {
    val a = embeddingItem
    val b = a.copy(
      textPointer = paperPointer,
      contentHash = paperHash,
      workItemId = EmbeddingWorkItem.idOf(
        a.vectorKey,
        a.indexName,
        paperHash,
        a.modelId,
        a.modelVersion
      )
    )
    valid(b) shouldBe true
    EmbeddingBatchManifest
      .create(embeddingModel, Vector(a, b), Now, embedProv)
      .fold(_.codes, _ => Set.empty) shouldBe Set(ErrorCode.Invariant)
  }

  // ---- Outcomes ----------------------------------------------------------------------------------

  test("an outcome accounts for its batch, and reports its counters for the run ledger") {
    valid(embeddingOutcome) shouldBe true
    EmbeddingBatchOutcome.reconcile(embeddingBatch, embeddingOutcome) shouldBe
      Right(embeddingOutcome)
    embeddingOutcome.counters shouldBe Map(
      "ITEMS_SUBMITTED" -> 1L,
      "ITEMS_EMBEDDED" -> 1L,
      "ITEMS_SKIPPED_UNCHANGED" -> 0L,
      "ITEMS_RETRIED" -> 0L,
      "ITEMS_DEAD_LETTERED" -> 1L
    )
    embeddingOutcome.counters.keySet shouldBe EmbeddingLedgerCounters.All.toSet
  }

  test("the outcome's counters are a valid run ledger, with retries and failure recorded") {
    val ok1 = runLedger.copy(counters = embeddingOutcome.counters, stageId = "rag.embed-summaries")
    valid(ok1) shouldBe true
    val failed = runLedger.copy(
      status = RunLedgerStatus.Failed,
      stageId = "rag.embed-summaries",
      counters = embeddingOutcome.counters,
      rejectedCount = embeddingOutcome.deadLetters.size.toLong
    )
    valid(failed) shouldBe true
  }

  test("an outcome refuses an item with two outcomes, a bad time or missing provenance") {
    codesOf(embeddingOutcome.copy(retries = Vector(embeddingItem.retried))) shouldBe
      Set(ErrorCode.Invariant)
    codesOf(embeddingOutcome.copy(finishedAt = "2026-11-10T08:00:00Z")) shouldBe
      Set(ErrorCode.Invariant)
    codesOf(embeddingOutcome.copy(provenance = null)) shouldBe Set(ErrorCode.Missing)
    codesOf(embeddingOutcome.copy(results = Vector(embeddingResult.copy(embedding = None)))) should
      contain(ErrorCode.Invariant)
  }

  test("reconcile finds a missing item, a stray item, a wrong batch and a wrong retry") {
    val two = ok(
      EmbeddingBatchManifest.create(
        embeddingModel,
        Vector(embeddingItem, paperItem),
        Now,
        embedProv
      )
    )
    val onlyOne = embeddingOutcome.copy(batchId = two.batchId, deadLetters = Vector.empty)
    EmbeddingBatchOutcome.reconcile(two, onlyOne).fold(_.codes, _ => Set.empty) shouldBe
      Set(ErrorCode.Missing)
    EmbeddingBatchOutcome.reconcile(embeddingBatch, onlyOne).fold(_.codes, _ => Set.empty) shouldBe
      Set(ErrorCode.IdMismatch)
    val stray = embeddingOutcome.copy(retries = Vector(paperItem.retried))
    EmbeddingBatchOutcome.reconcile(embeddingBatch, stray).fold(_.codes, _ => Set.empty) shouldBe
      Set(ErrorCode.Invariant)
    val wrongRetry = embeddingOutcome.copy(
      results = Vector.empty,
      retries = Vector(embeddingItem.retried.retried),
      deadLetters = Vector.empty
    )
    EmbeddingBatchOutcome
      .reconcile(embeddingBatch, wrongRetry)
      .fold(_.codes, _ => Set.empty) shouldBe Set(ErrorCode.Invariant)
  }

  test("a retried item goes into a follow-up batch with its attempt raised") {
    val retried = embeddingOutcome.copy(
      results = Vector.empty,
      retries = Vector(embeddingItem.retried),
      deadLetters = Vector.empty
    )
    EmbeddingBatchOutcome.reconcile(embeddingBatch, retried).isRight shouldBe true
    retried.counters("ITEMS_RETRIED") shouldBe 1L
    val next = EmbeddingBatchOutcome.retryBatch(retried, embeddingModel, Now, embedProv)
    next.map(_.map(_.items.map(_.attempt))) shouldBe Some(Right(Vector(1)))
    next.get.toOption.get.batchId shouldBe embeddingBatch.batchId
    EmbeddingBatchOutcome.retryBatch(embeddingOutcome, embeddingModel, Now, embedProv) shouldBe None
  }

  // ---- Semantic context --------------------------------------------------------------------------

  test("a semantic context ranks short excerpts and keeps their pointers and provenance") {
    valid(semanticContext) shouldBe true
    semanticContext.entries.head.textPointer shouldBe textPointer
    semanticContext.provenance.sources.nonEmpty shouldBe true
    semanticContext.entries.head.sourceRecordIds shouldBe semanticSummary.sourceRecordIds
  }

  test("a semantic context renders deterministically and says that it is not exact fact") {
    val text = semanticContext.render
    text.linesIterator.next() shouldBe "SEMANTIC-CONTEXT similarity only; not exact facts"
    text should include(
      s"[1] researcher-profile ${semanticSummary.summaryId} score=0.8700 :: In 2024-2025"
    )
    semanticContext.render shouldBe text
  }

  test("a semantic context refuses a long, multi-line or unsourced excerpt and bad ordinals") {
    val e = semanticContextEntry
    def ctx(entries: Vector[SemanticContextEntry]): SemanticContext =
      semanticContext.copy(
        entries = entries,
        contextId = SemanticContext.idOf(semanticContext.queryId, entries)
      )
    codesOf(ctx(Vector(e.copy(snippet = "x" * (SemanticContext.MaxSnippetChars + 1))))) shouldBe
      Set(ErrorCode.Invariant)
    codesOf(ctx(Vector(e.copy(snippet = "one\ntwo")))) shouldBe Set(ErrorCode.Invariant)
    codesOf(ctx(Vector(e.copy(snippet = "")))) should contain(ErrorCode.Blank)
    codesOf(ctx(Vector(e.copy(sourceRecordIds = Vector.empty)))) should contain(ErrorCode.Missing)
    codesOf(ctx(Vector(e.copy(ordinal = 2)))) shouldBe Set(ErrorCode.Invariant)
    codesOf(ctx(Vector(e.copy(score = Double.NaN)))) shouldBe Set(ErrorCode.NumericRange)
    codesOf(ctx(Vector(e.copy(subjectId = Work1)))) shouldBe Set(ErrorCode.MalformedId)
    codesOf(ctx(Vector(e.copy(indexName = VectorIndexName.PaperAbstractV1)))) shouldBe
      Set(ErrorCode.Invariant)
    codesOf(ctx(Vector(e, e.copy(ordinal = 2)))) shouldBe Set(ErrorCode.Invariant)
    codesOf(ctx(Vector.empty)) should contain(ErrorCode.Missing)
  }

  test("a semantic context is bounded in entries and in total excerpt size") {
    val e = semanticContextEntry
    def key(i: Int) =
      StableIds.unsafe(
        StableIds.profileId(ResearcherA, "graph-v1", s"RESEARCHER_PROFILE$i", None, paperHash)
      )
    val many = (1 to SemanticContext.MaxEntries + 1).toVector.map(i =>
      e.copy(ordinal = i, vectorKey = key(i))
    )
    def ctx(entries: Vector[SemanticContextEntry]): SemanticContext =
      semanticContext.copy(
        entries = entries,
        contextId = SemanticContext.idOf(semanticContext.queryId, entries)
      )
    codesOf(ctx(many)) should contain(ErrorCode.Invariant)
    val fat = (1 to SemanticContext.MaxEntries).toVector.map(i =>
      e.copy(ordinal = i, vectorKey = key(i), snippet = "x" * SemanticContext.MaxSnippetChars)
    )
    codesOf(ctx(fat)) shouldBe Set(ErrorCode.Invariant)
    valid(ctx(many.take(SemanticContext.MaxEntries))) shouldBe true
  }

  test("a semantic context id is derived and a context needs provenance") {
    codesOf(semanticContext.copy(contextId = StableIds.textHash("x"))) shouldBe
      Set(ErrorCode.IdMismatch)
    codesOf(semanticContext.copy(provenance = null)) shouldBe Set(ErrorCode.Missing)
    codesOf(semanticContext.copy(queryId = Some("qry-nope"))) shouldBe Set(ErrorCode.MalformedId)
    codesOf(semanticContext.copy(schemaVersion = 3)) shouldBe Set(
      ErrorCode.UnsupportedSchemaVersion
    )
    SemanticContext.create(None, semanticContext.entries, queryProv).isRight shouldBe true
    SemanticContext.create(None, Vector.empty, queryProv).isLeft shouldBe true
  }

  // ---- Ports -------------------------------------------------------------------------------------

  private final class FakeEmbedder(width: Int) extends EmbeddingPort {
    val model: EmbeddingModelVersion = embeddingModel
    def embed(texts: Vector[String]): Either[EmbeddingError, Vector[Vector[Double]]] =
      Right(texts.map(t => Vector.fill(width)(t.length.toDouble)))
  }

  test("an embedder's output is checked for count, width and finiteness before it is stored") {
    val texts = Vector("a", "bb")
    val good = new FakeEmbedder(3).embed(texts).toOption.get
    EmbeddingPort.checkOutput(embeddingModel, texts, good) shouldBe Right(good)
    EmbeddingPort
      .checkOutput(embeddingModel, texts, good.take(1))
      .left
      .map(_.retryable) shouldBe Left(false)
    EmbeddingPort
      .checkOutput(embeddingModel, texts, new FakeEmbedder(2).embed(texts).toOption.get)
      .left
      .map(_.detail) should matchPattern { case Left(d: String) if d.contains("dimension") => }
    EmbeddingPort
      .checkOutput(embeddingModel, Vector("a"), Vector(Vector(1.0, Double.NaN, 1.0)))
      .isLeft shouldBe true
  }

  test("an embedding error never carries an endpoint") {
    val e = EmbeddingError.of(retryable = true, "timeout calling https://example.invalid/model")
    e.detail should not include "https://"
    valid(e) shouldBe true
    codesOf(EmbeddingError(retryable = true, "see https://example.invalid")) shouldBe
      Set(ErrorCode.Invariant)
    e.render should startWith("[RETRYABLE]")
  }

  private final class FakeQueue extends EmbeddingQueuePort {
    private var pending = Vector.empty[EmbeddingBatchManifest]
    private var leased = Map.empty[String, EmbeddingBatchManifest]
    private var seen = Map.empty[String, EmbeddingBatchManifest]
    private var letters = Vector.empty[EmbeddingDeadLetter]

    def submit(batch: EmbeddingBatchManifest): StorageResult[BatchSubmission] =
      seen.get(batch.batchId) match {
        case Some(b) if b == batch =>
          Right(
            BatchSubmission(batch.batchId, IdempotencyOutcome.Unchanged, batch.items.size.toLong)
          )
        case Some(_) =>
          Right(
            BatchSubmission(batch.batchId, IdempotencyOutcome.Conflict, batch.items.size.toLong)
          )
        case None =>
          seen += batch.batchId -> batch
          pending :+= batch
          Right(
            BatchSubmission(batch.batchId, IdempotencyOutcome.Inserted, batch.items.size.toLong)
          )
      }
    def next(): StorageResult[Option[EmbeddingBatchManifest]] = {
      val head = pending.headOption
      head.foreach { b =>
        pending = pending.tail
        leased += b.batchId -> b
      }
      Right(head)
    }
    def acknowledge(outcome: EmbeddingBatchOutcome): StorageResult[Unit] =
      leased.get(outcome.batchId) match {
        case None => Left(StorageError.ConditionFailed("embedding-queue", "batch is not leased"))
        case Some(b) =>
          EmbeddingBatchOutcome
            .reconcile(b, outcome)
            .left
            .map(e => StorageError.InvalidRequest("embedding-queue", e.message))
            .map { o =>
              leased -= b.batchId
              letters ++= o.deadLetters
            }
      }
    def pendingBatches(): StorageResult[Long] = Right((pending.size + leased.size).toLong)
    def deadLetters(): StorageResult[Vector[EmbeddingDeadLetter]] = Right(letters)
  }

  test("the queue port supports an idempotent submit, a lease, and a reconciled acknowledge") {
    val q = new FakeQueue
    q.submit(embeddingBatch).map(_.outcome) shouldBe Right(IdempotencyOutcome.Inserted)
    q.submit(embeddingBatch).map(_.outcome) shouldBe Right(IdempotencyOutcome.Unchanged)
    q.pendingBatches() shouldBe Right(1L)
    q.acknowledge(embeddingOutcome).left.map(_.kind) shouldBe Left(StorageErrorKind.ConditionFailed)
    q.next() shouldBe Right(Some(embeddingBatch))
    q.next() shouldBe Right(None)
    // an outcome that drops an item is refused and the batch stays leased
    q.acknowledge(embeddingOutcome.copy(results = Vector.empty, deadLetters = Vector.empty))
      .left
      .map(_.kind) shouldBe Left(StorageErrorKind.InvalidRequest)
    q.pendingBatches() shouldBe Right(1L)
    q.acknowledge(embeddingOutcome) shouldBe Right(())
    q.pendingBatches() shouldBe Right(0L)
    q.deadLetters() shouldBe Right(Vector(embeddingDeadLetter))
    valid(BatchSubmission(embeddingBatch.batchId, IdempotencyOutcome.Inserted, 1L)) shouldBe true
  }

  // ---- Provenance is required everywhere ---------------------------------------------------------

  test("every embedding record without provenance fails validation") {
    codesOf(embeddingModel.copy(provenance = null)) shouldBe Set(ErrorCode.Missing)
    codesOf(embeddingItem.copy(provenance = null)) shouldBe Set(ErrorCode.Missing)
    codesOf(embeddingResult.copy(provenance = null)) shouldBe Set(ErrorCode.Missing)
    codesOf(embeddingDeadLetter.copy(provenance = null)) shouldBe Set(ErrorCode.Missing)
    codesOf(embeddingBatch.copy(provenance = null)) shouldBe Set(ErrorCode.Missing)
    codesOf(embeddingOutcome.copy(provenance = null)) shouldBe Set(ErrorCode.Missing)
    codesOf(semanticContext.copy(provenance = null)) shouldBe Set(ErrorCode.Missing)
  }

  test("every embedding schema family is registered at version 1") {
    val names = SchemaFamily.values.map(_.wire).toSet
    Seq(
      "EmbeddingModelVersion",
      "EmbeddingWorkItem",
      "EmbeddingResult",
      "EmbeddingDeadLetter",
      "EmbeddingBatchManifest",
      "EmbeddingBatchOutcome",
      "SemanticContext"
    ).foreach(n => names should contain(n))
  }
}
