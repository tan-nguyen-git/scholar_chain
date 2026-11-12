package scholarchain.rag.runtime

import scholarchain.core.ids.{IdKind, StableIds}
import scholarchain.core.json.{Codecs, Json}
import scholarchain.core.model.{ClaimCheckKind, ResearcherResolution}
import scholarchain.core.ports.{LlmPort, StructuredCall, StructuredOutput}
import scholarchain.core.validation.{ErrorCode, Validator}
import scholarchain.core.validation.Rules.*
import scholarchain.rag.embedding.ContextProducer
import upickle.default.{ReadWriter, macroRW}
import upickle.implicits.allowUnknownKeys

/**
 * One checkable statement of a drafted claim (schema `answer-draft` 1.0.0). The kind is a core
 * [[ClaimCheckKind]] other than EVIDENCE_EXISTS; the verifier compares the statement with the fact
 * of `evidenceId`.
 *
 * @param field
 *   the fact value the statement is about, for example `DISTINCT_COAUTHOR_COUNT`, `size` or `rank`
 * @param text
 *   a stated name or title, for identity and title statements
 */
@allowUnknownKeys(false)
final case class ClaimAssertion(
    kind: ClaimCheckKind,
    evidenceId: String,
    subjectId: Option[String],
    objectId: Option[String],
    field: Option[String],
    value: Option[Double],
    text: Option[String],
    windowId: Option[String]
)

object ClaimAssertion {
  private val Field = "[A-Za-z][A-Za-z0-9_]{0,63}".r

  private def bounded(v: Option[String], max: Int, path: String): Errors =
    present(v, path) ++ Option(v).flatten.toVector.flatMap(s =>
      nonBlank(s, path) ++
        check(
          s.length <= max && !s.exists(_.isControl),
          path,
          ErrorCode.Invariant,
          s"at most $max characters"
        )
    )

  given Validator[ClaimAssertion] = Validator.instance { a =>
    present(a.kind, "kind") ++
      check(
        a.kind != ClaimCheckKind.EvidenceExists,
        "kind",
        ErrorCode.Invariant,
        "EVIDENCE_EXISTS is the verifier's"
      ) ++
      id(a.evidenceId, IdKind.Evidence, "evidenceId") ++
      bounded(a.subjectId, 200, "subjectId") ++ bounded(a.objectId, 200, "objectId") ++
      present(a.field, "field") ++ Option(a.field).flatten.toVector
        .flatMap(matches(_, Field, "field", "field")) ++
      present(a.value, "value") ++ Option(a.value).flatten.toVector.flatMap(finite(_, "value")) ++
      bounded(a.text, 300, "text") ++
      optId(a.windowId, IdKind.Window, "windowId")
  }
  given ReadWriter[ClaimAssertion] = Codecs.validated(macroRW[ClaimAssertion])
}

/** One drafted claim: its text, the evidence it cites and its checkable statements. */
@allowUnknownKeys(false)
final case class DraftClaim(
    text: String,
    evidenceIds: Vector[String],
    assertions: Vector[ClaimAssertion]
)

object DraftClaim {
  val MaxTextChars = 600

  given Validator[DraftClaim] = Validator.instance { c =>
    nonBlank(c.text, "text") ++
      check(
        c.text == null || (c.text.length <= MaxTextChars && !c.text.exists(_.isControl)),
        "text",
        ErrorCode.Invariant,
        s"at most $MaxTextChars characters, one line"
      ) ++
      ids(c.evidenceIds, IdKind.Evidence, "evidenceIds") ++ distinct(
        c.evidenceIds,
        "evidenceIds"
      ) ++
      check(
        Option(c.evidenceIds).forall(_.size <= 10),
        "evidenceIds",
        ErrorCode.Invariant,
        "at most 10"
      ) ++
      eachNested(c.assertions, "assertions") ++
      check(
        Option(c.assertions).forall(_.size <= 12),
        "assertions",
        ErrorCode.Invariant,
        "at most 12"
      )
  }
  given ReadWriter[DraftClaim] = Codecs.validated(macroRW[DraftClaim])
}

/** The synthesis model's whole output. There is no field for reasoning. */
@allowUnknownKeys(false)
final case class DraftAnswer(claims: Vector[DraftClaim])

object DraftAnswer {
  given Validator[DraftAnswer] = Validator.instance { d =>
    eachNested(d.claims, "claims") ++
      check(
        Option(d.claims).forall(_.size <= 12),
        "claims",
        ErrorCode.Invariant,
        "at most 12 claims"
      )
  }
  given ReadWriter[DraftAnswer] = Codecs.validated(macroRW[DraftAnswer])
}

/** The synthesis call: the draft when one was accepted, every attempt, and what was left out. */
final case class SynthesisOutcome(
    draft: Option[DraftAnswer],
    call: Option[StructuredCall[DraftAnswer]],
    omittedEvidence: Int,
    failure: Option[String]
)

/**
 * AnswerSynthesisAgent (spec, Phase 9 item 8). Sends the evidence to the model as DATA and accepts
 * typed claims only.
 *
 * CONTROLS. The instructions are the registered prompt text (core refuses any other); the question,
 * the evidence facts, the semantic snippets and the gap list travel in data fields named by the
 * prompt's `untrustedDataFields`; the evidence is cut to the context budget
 * (`maxEvidenceDataChars`), graph facts first, and every omission is reported; the output is
 * decoded strictly and retried within the prompt's `maxAttempts`. Whether a claim is TRUE is not
 * decided here: the deterministic [[ClaimVerificationAgent]] decides it against the bundle.
 */
final class AnswerSynthesisAgent(llm: LlmPort, config: RuntimeConfig) {
  private val prompt = PromptRegistry.synthesis

  /** The data object and the number of evidence items left out by the context budget. */
  def requestData(
      planned: PlannedQuery,
      evidence: EvidencePackage,
      resolutions: Vector[ResearcherResolution]
  ): (ujson.Obj, Int) = {
    val budget = config.limits.maxEvidenceDataChars
    val graph = evidence.graphEvidenceIds.flatMap(id =>
      evidence.facts
        .get(id)
        .flatMap(f => Json.encode(f).toOption)
        .map(t => ujson.Obj("evidenceId" -> id, "fact" -> ujson.read(t)))
    )
    val semantic = evidence.semanticEvidenceIds.flatMap(id =>
      evidence
        .item(id)
        .map(it =>
          ujson.Obj(
            "evidenceId" -> id,
            "evidenceType" -> it.evidenceType.wire,
            "score" -> it.score,
            "snippet" -> it.text.getOrElse("")
          )
        )
    )
    val (kept, omitted) = (graph ++ semantic).foldLeft((Vector.empty[ujson.Obj], 0, 0)) {
      case ((acc, used, dropped), o) =>
        val size = ujson.write(o).length
        if (used + size <= budget) (acc :+ o, used + size, dropped) else (acc, used, dropped + 1)
    } match { case (acc, _, dropped) => (acc, dropped) }
    val data = ujson.Obj(
      "question" -> planned.plan.question,
      "operations" -> ujson.Arr.from(planned.plan.operations.map(o => ujson.Str(o.wire))),
      "windowId" -> planned.windowId,
      "rankingMetric" -> planned.plan.rankingMetric.fold[ujson.Value](ujson.Null)(m =>
        ujson.Str(m.wire)
      ),
      "bridgeMeasure" -> planned.bridgeMeasure.wire,
      "evidence" -> ujson.Arr.from(
        kept.filter(o => evidence.graphEvidenceIds.contains(o("evidenceId").str))
      ),
      "semanticContext" ->
        ujson.Arr.from(
          kept.filter(o => evidence.semanticEvidenceIds.contains(o("evidenceId").str))
        ),
      "exactFactsNotice" -> ContextProducer.ExactFactsNotice,
      "identityNotice" ->
        s"Identity confidence under ${config.identityPolicyVersion} is an UNCALIBRATED score, not a probability.",
      "resolvedResearchers" -> ujson.Arr.from(
        resolutions.flatMap(_.resolvedResearcherId).map(ujson.Str(_))
      ),
      "missingEvidence" -> ujson.Arr.from(
        AnswerSynthesisAgent.withBudgetGap(evidence, omitted).gaps.map(ujson.Str(_))
      )
    )
    (data, omitted)
  }

  /** Call-specific rules: claim and text bounds of this deployment. */
  def contentErrors(d: DraftAnswer): Errors =
    check(
      d.claims.size <= config.limits.maxClaims,
      "claims",
      ErrorCode.Invariant,
      "too many claims"
    ) ++
      d.claims.zipWithIndex.flatMap((c, i) =>
        check(
          c.text.length <= config.limits.maxClaimChars,
          s"claims[$i].text",
          ErrorCode.Invariant,
          "too long"
        )
      )

  def synthesize(
      planned: PlannedQuery,
      evidence: EvidencePackage,
      resolutions: Vector[ResearcherResolution]
  ): SynthesisOutcome = {
    val (data, omitted) = requestData(planned, evidence, resolutions)
    StructuredOutput
      .run[DraftAnswer](llm, prompt.record, prompt.instructions, data, contentErrors) match {
      case Left(e) => SynthesisOutcome(None, None, omitted, Some(s"synthesis request refused: $e"))
      case Right(call) =>
        val failure =
          if (call.accepted) None
          else
            Some(
              "no valid answer draft (" + call.attempts.lastOption
                .flatMap(a => a.rejection.map(_.reason.wire).orElse(a.error.map(_.render)))
                .getOrElse("no attempt") + ")"
            )
        SynthesisOutcome(call.value, Some(call), omitted, failure)
    }
  }
}

object AnswerSynthesisAgent {

  /**
   * The gap of evidence left out of the model's context budget: a fixed phrase with the count only,
   * no evidence content (Phase 11 C2). The same text is given to the model as missing evidence.
   */
  def budgetGap(omitted: Int): String = s"$omitted evidence items exceed the context budget"

  /** `evidence` with the context-budget gap appended when `omitted` is positive. */
  def withBudgetGap(evidence: EvidencePackage, omitted: Int): EvidencePackage =
    if (omitted <= 0) evidence else evidence.copy(gaps = evidence.gaps :+ budgetGap(omitted))

  /** The evidence IDs of a draft, for a quick check in tests. */
  def citedIds(d: DraftAnswer): Vector[String] = d.claims.flatMap(_.evidenceIds).distinct

  /** True for a well-formed evidence ID. */
  def isEvidenceId(s: String): Boolean = StableIds.isValid(IdKind.Evidence, s)
}
