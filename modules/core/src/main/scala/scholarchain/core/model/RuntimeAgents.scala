package scholarchain.core.model

import scholarchain.core.ids.{IdKind, StableIds}
import scholarchain.core.json.{Codecs, Json, Utf8Order, WireEnum}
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

// Phase 9 contracts of the runtime collaboration-analysis workflow (spec, Phase 9): the agent roles,
// the language-model reference and prompt version records, researcher-name resolution with
// abstention, the claim verification report, and the audit record of one query. The port that runs
// a model is `scholarchain.core.ports.LlmPort`; the port that looks names up is
// `scholarchain.core.ports.ResearcherDirectoryPort`. Core calls no model and no network.

// ---- Enumerations -------------------------------------------------------------------------------

/** The stages of the runtime workflow (spec, Phase 9, items 1 to 10). */
enum AgentRole(val wire: String, val description: String) extends WireEnum {
  case QueryPlanner extends AgentRole("QUERY_PLANNER", "Question to typed QueryPlan")
  case ResearcherResolver
      extends AgentRole("RESEARCHER_RESOLVER", "Names to canonical researcher IDs, or abstain")
  case CollaborationMetrics
      extends AgentRole("COLLABORATION_METRICS", "Stored Spark metrics with version and run ID")
  case PathFinder extends AgentRole("PATH_FINDER", "Bounded coauthor paths and direct ties")
  case CommunityAnalyst
      extends AgentRole("COMMUNITY_ANALYST", "Communities, cross-community ties and bridges")
  case SemanticContext
      extends AgentRole("SEMANTIC_CONTEXT", "Descriptive vector context; never proof of a fact")
  case EvidenceBuilder extends AgentRole("EVIDENCE_BUILDER", "The bounded EvidenceBundle")
  case AnswerSynthesis extends AgentRole("ANSWER_SYNTHESIS", "Typed claims citing evidence IDs")
  case ClaimVerification
      extends AgentRole("CLAIM_VERIFICATION", "A status for every claim against the bundle")
  case Audit extends AgentRole("AUDIT", "The persisted audit record of one query")
}

object AgentRole {
  given ReadWriter[AgentRole] = Codecs.wireEnum("AgentRole", values)
}

/** Where a language model runs. */
enum LlmProviderKind(val wire: String, val description: String) extends WireEnum {
  case LocalDeterministic
      extends LlmProviderKind(
        "LOCAL_DETERMINISTIC",
        "A local scripted or replay model; output is a pure function of the request; no network"
      )
  case Hosted
      extends LlmProviderKind("HOSTED", "A model served by an external endpoint; a cloud phase")
}

object LlmProviderKind {
  given ReadWriter[LlmProviderKind] = Codecs.wireEnum("LlmProviderKind", values)
}

/**
 * Result of resolving one user-supplied researcher name (Phase 9 human decision 6). The resolver
 * returns every candidate whose name similarity clears the similarity floor. It resolves only when
 * exactly one candidate clears the floor and the lookup was complete; with more than one it
 * ABSTAINS, whatever the confidences. No numeric threshold selects a candidate.
 */
enum ResolutionStatus(val wire: String, val description: String) extends WireEnum {
  case Resolved extends ResolutionStatus("RESOLVED", "Exactly one candidate cleared the floor")
  case Ambiguous
      extends ResolutionStatus("AMBIGUOUS", "More than one candidate may match; abstained")
  case NotFound extends ResolutionStatus("NOT_FOUND", "No candidate cleared the floor; abstained")

  def isAbstention: Boolean = this != Resolved
}

object ResolutionStatus {
  given ReadWriter[ResolutionStatus] = Codecs.wireEnum("ResolutionStatus", values)
}

/** Why a resolution abstained. */
enum AbstainReason(val wire: String, val description: String) extends WireEnum {
  case AmbiguousName
      extends AbstainReason("AMBIGUOUS_NAME", "Two or more candidates cleared the similarity floor")
  case CandidatesTruncated
      extends AbstainReason(
        "CANDIDATES_TRUNCATED",
        "The directory had more candidates than the lookup limit; the list is incomplete"
      )
  case NoCandidateAboveFloor
      extends AbstainReason("NO_CANDIDATE_ABOVE_FLOOR", "No candidate cleared the similarity floor")
}

object AbstainReason {
  given ReadWriter[AbstainReason] = Codecs.wireEnum("AbstainReason", values)
}

/**
 * Whether a confidence value is a calibrated probability. The identity policy `er-researcher-v1` is
 * untuned and has no gold labels, so its confidences are UNCALIBRATED and must be shown as such,
 * never as a probability.
 */
enum ConfidenceCalibration(val wire: String, val description: String) extends WireEnum {
  case Uncalibrated
      extends ConfidenceCalibration("UNCALIBRATED", "A score, not a probability; not validated")
  case Calibrated extends ConfidenceCalibration("CALIBRATED", "Validated against labelled data")
}

object ConfidenceCalibration {
  given ReadWriter[ConfidenceCalibration] = Codecs.wireEnum("ConfidenceCalibration", values)
}

/** What one verification check compared (spec, ClaimVerificationAgent). */
enum ClaimCheckKind(val wire: String, val description: String) extends WireEnum {
  case EvidenceExists extends ClaimCheckKind("EVIDENCE_EXISTS", "The cited evidence ID is present")
  case ResearcherIdentity
      extends ClaimCheckKind("RESEARCHER_IDENTITY", "A named researcher is the resolved identity")
  case PublicationTitle extends ClaimCheckKind("PUBLICATION_TITLE", "A title matches the work")
  case CoauthorCount extends ClaimCheckKind("COAUTHOR_COUNT", "A coauthor count matches")
  case TeamSize extends ClaimCheckKind("TEAM_SIZE", "A team-size statement matches")
  case PathHop extends ClaimCheckKind("PATH_HOP", "A path hop matches the path evidence")
  case Community extends ClaimCheckKind("COMMUNITY", "A community statement matches")
  case BridgeScore extends ClaimCheckKind("BRIDGE_SCORE", "A bridge measure matches")
  case TimeWindow extends ClaimCheckKind("TIME_WINDOW", "A stated window matches the evidence")
  case NumericValue extends ClaimCheckKind("NUMERIC_VALUE", "Any other number matches")
}

object ClaimCheckKind {
  given ReadWriter[ClaimCheckKind] = Codecs.wireEnum("ClaimCheckKind", values)
}

/** Result of one check. */
enum CheckOutcome(val wire: String, val description: String) extends WireEnum {
  case Passed extends CheckOutcome("PASSED", "The bundle supports the checked statement")
  case Failed extends CheckOutcome("FAILED", "The bundle does not support it (absent or missing)")
  case Conflicted extends CheckOutcome("CONFLICTED", "The bundle contradicts it")
}

object CheckOutcome {
  given ReadWriter[CheckOutcome] = Codecs.wireEnum("CheckOutcome", values)
}

/**
 * What the answer actually did with a claim (spec gate: "unsupported claims are removed, weakened,
 * or explicitly labeled"). Since VerificationReport and QueryAudit version 2 (Phase 10, L3) this is
 * the SHOWN action, not a verifier intention: a VERIFIED claim shown only as a whole-sentence
 * prefix (claim text limit) is WEAKENED, and one with no sentence that fits is REMOVED. Only a
 * VERIFIED claim may be KEPT. [[ClaimVerification.permittedActions]] is the rule.
 */
enum ClaimAction(val wire: String, val description: String) extends WireEnum {

  /** True when the claim reaches the answer: every action except REMOVED. */
  def shown: Boolean = this != ClaimAction.Removed

  case Kept
      extends ClaimAction("KEPT", "Shown whole: every verified statement; only for VERIFIED claims")
  case Weakened
      extends ClaimAction(
        "WEAKENED",
        "Shown in part: only the supported statements, or a whole-sentence prefix of them"
      )
  case Labelled extends ClaimAction("LABELLED", "Kept with an explicit uncertainty label")
  case Removed extends ClaimAction("REMOVED", "Dropped from the answer")
}

object ClaimAction {
  given ReadWriter[ClaimAction] = Codecs.wireEnum("ClaimAction", values)
}

/** How one query ended. */
enum QueryOutcome(val wire: String, val description: String) extends WireEnum {
  case Answered extends QueryOutcome("ANSWERED", "An answer with verified claims was returned")
  case AbstainedIdentity
      extends QueryOutcome("ABSTAINED_IDENTITY", "A researcher name could not be resolved")
  case AbstainedEvidence
      extends QueryOutcome("ABSTAINED_EVIDENCE", "The evidence was insufficient to answer")
  case RejectedPlan
      extends QueryOutcome("REJECTED_PLAN", "No allowlisted plan could be built for the question")
  case Failed extends QueryOutcome("FAILED", "A stage failed; no answer")
}

object QueryOutcome {
  given ReadWriter[QueryOutcome] = Codecs.wireEnum("QueryOutcome", values)
}

/** Outcome of one language-model call attempt. */
enum LlmCallOutcome(val wire: String, val description: String) extends WireEnum {
  case Accepted extends LlmCallOutcome("ACCEPTED", "The output passed every validation")
  case RejectedOutput
      extends LlmCallOutcome("REJECTED_OUTPUT", "The output was malformed or failed validation")
  case FailedRetryable
      extends LlmCallOutcome("FAILED_RETRYABLE", "The call failed; the same call may succeed")
  case FailedFinal extends LlmCallOutcome("FAILED_FINAL", "The call failed; a retry cannot help")
}

object LlmCallOutcome {
  given ReadWriter[LlmCallOutcome] = Codecs.wireEnum("LlmCallOutcome", values)
}

/**
 * Spec names of verification statuses. The spec's ClaimVerificationAgent returns VERIFIED,
 * PARTIALLY_SUPPORTED, UNSUPPORTED or CONFLICTING. Core keeps the wire name CONTRADICTED for the
 * spec's CONFLICTING (Phase 9 human decision 2, a ratified naming deviation, no wire change).
 */
object VerificationVocabulary {
  def specName(s: VerificationStatus): String = s match {
    case VerificationStatus.Contradicted => "CONFLICTING"
    case other => other.wire
  }
  def fromSpecName(name: String): Option[VerificationStatus] =
    if (name == "CONFLICTING") Some(VerificationStatus.Contradicted)
    else VerificationStatus.values.find(s => s.wire == name && s != VerificationStatus.Contradicted)
}

// ---- Limits -------------------------------------------------------------------------------------

/** Contract ceilings of the language-model boundary. Configuration may only lower them. */
object LlmLimits {

  /** Largest output-token budget one call may ask for. */
  val MaxOutputTokens = 8192

  /** Most attempts of one structured call, the first included (bounded retry). */
  val MaxAttempts = 3

  /** Largest canonical JSON data payload of one call, in UTF-8 bytes. */
  val MaxDataBytes = 262144

  /** Longest model output text accepted for validation, in characters. */
  val MaxOutputChars = 65536
}

private[model] object RuntimeSupport {
  val CodePattern = "[A-Z][A-Z0-9_]*".r

  def noControl(value: String, path: String): Errors =
    check(
      value == null || !value.exists(c => c.isControl),
      path,
      ErrorCode.Invariant,
      "must not contain control characters"
    )

  def maxLength(value: String, max: Int, path: String): Errors =
    check(
      value == null || value.length <= max,
      path,
      ErrorCode.Invariant,
      s"must be at most $max characters"
    )

  def range(value: Long, lo: Long, hi: Long, path: String): Errors =
    check(
      value >= lo && value <= hi,
      path,
      ErrorCode.NumericRange,
      s"must be in [$lo, $hi], got $value"
    )

  def optNonNegative(value: Option[Long], path: String): Errors =
    present(value, path) ++ Option(value).flatten.toVector.flatMap(nonNegative(_, path))

  def longMap(values: Map[String, Long], path: String): Errors =
    present(values, path) ++ Option(values).toVector.flatten.flatMap { (k, v) =>
      nonBlank(k, s"$path.<key>") ++ nonNegative(v, s"$path.$k")
    }
}

import RuntimeSupport.*

// ---- Language model and prompt version records --------------------------------------------------

/**
 * The model behind an [[scholarchain.core.ports.LlmPort]]. Every call result and every audit record
 * names it.
 */
@allowUnknownKeys(false)
final case class LlmModelRef(modelId: String, modelVersion: String, providerKind: LlmProviderKind) {
  def label: String = s"$modelId@$modelVersion"
}

object LlmModelRef {
  given Validator[LlmModelRef] = Validator.instance { m =>
    versionLabel(m.modelId, "modelId") ++ versionLabel(m.modelVersion, "modelVersion") ++
      present(m.providerKind, "providerKind")
  }
  given ReadWriter[LlmModelRef] = Codecs.validated(macroRW[LlmModelRef])
}

/**
 * The registered version of one prompt and its output JSON schema (spec: "version every prompt and
 * JSON schema"). The prompt and schema TEXTS live under `prompts/` (rag-engineer); this record pins
 * them by content hash, so a call can prove it sent exactly the registered instructions
 * ([[scholarchain.core.ports.LlmRequest.of]] recomputes `promptHash`).
 *
 * It carries no Provenance: like [[RunManifest]] it is a version record of repository content, not
 * a value derived from source records, and it bears no claim. Every runtime record that a prompt
 * helps produce names the prompt version (AnswerResponse.promptVersions, QueryAudit).
 *
 * @param promptName
 *   lower-case identifier, for example `query-planner`
 * @param promptHash
 *   `StableIds.textHash(instructions)` of the exact instruction text
 * @param outputSchemaName
 *   lower-case identifier of the output JSON schema, for example `query-plan-output`
 * @param outputSchemaHash
 *   `StableIds.textHash` of the exact schema document
 * @param untrustedDataFields
 *   top-level keys of the call's data object that carry untrusted text (the user question,
 *   retrieved text); an implementation must present them to the model as quoted data, never as
 *   instructions
 * @param maxOutputTokens
 *   output-token budget per call, in [1, LlmLimits.MaxOutputTokens]
 * @param maxAttempts
 *   bounded retry of malformed output, in [1, LlmLimits.MaxAttempts], the first attempt included
 */
@allowUnknownKeys(false)
final case class PromptVersionRecord(
    schemaVersion: Int,
    role: AgentRole,
    promptName: String,
    promptVersion: String,
    promptHash: String,
    outputSchemaName: String,
    outputSchemaVersion: String,
    outputSchemaHash: String,
    untrustedDataFields: Vector[String],
    maxOutputTokens: Int,
    maxAttempts: Int
)

object PromptVersionRecord {
  val family: SchemaFamily = SchemaFamily.PromptVersionRecordV

  given Validator[PromptVersionRecord] = Validator.instance { p =>
    schemaVersion(p.schemaVersion, family) ++
      present(p.role, "role") ++
      matches(p.promptName, TransformationId, "prompt name", "promptName") ++
      versionLabel(p.promptVersion, "promptVersion") ++
      id(p.promptHash, IdKind.ContentHash, "promptHash") ++
      matches(p.outputSchemaName, TransformationId, "schema name", "outputSchemaName") ++
      versionLabel(p.outputSchemaVersion, "outputSchemaVersion") ++
      id(p.outputSchemaHash, IdKind.ContentHash, "outputSchemaHash") ++
      nonBlankAll(p.untrustedDataFields, "untrustedDataFields") ++
      distinct(p.untrustedDataFields, "untrustedDataFields") ++
      range(p.maxOutputTokens.toLong, 1L, LlmLimits.MaxOutputTokens.toLong, "maxOutputTokens") ++
      range(p.maxAttempts.toLong, 1L, LlmLimits.MaxAttempts.toLong, "maxAttempts")
  }
  given ReadWriter[PromptVersionRecord] = Codecs.validated(macroRW[PromptVersionRecord])

  /** Builds a record from the exact prompt and schema texts, hashing both. */
  def create(
      role: AgentRole,
      promptName: String,
      promptVersion: String,
      instructions: String,
      outputSchemaName: String,
      outputSchemaVersion: String,
      outputSchemaDocument: String,
      untrustedDataFields: Vector[String],
      maxOutputTokens: Int,
      maxAttempts: Int
  ): Validated[PromptVersionRecord] =
    if (instructions == null || outputSchemaDocument == null)
      Left(
        ValidationErrors(
          Vector(
            scholarchain.core.validation
              .ValidationError("instructions", ErrorCode.Missing, "prompt and schema are required")
          )
        )
      )
    else
      Validation.validate(
        PromptVersionRecord(
          family.current,
          role,
          promptName,
          promptVersion,
          StableIds.textHash(instructions),
          outputSchemaName,
          outputSchemaVersion,
          StableIds.textHash(outputSchemaDocument),
          untrustedDataFields,
          maxOutputTokens,
          maxAttempts
        )
      )
}

/**
 * One language-model call attempt, as the audit stage records it. Token counts are those the model
 * reported, absent when it reported none.
 *
 * @param rejectionCode
 *   upper-snake-case reason the output was refused (for example `NOT_A_JSON_OBJECT`); present
 *   exactly when the outcome is REJECTED_OUTPUT
 */
@allowUnknownKeys(false)
final case class LlmCallRecord(
    role: AgentRole,
    promptName: String,
    promptVersion: String,
    modelId: String,
    modelVersion: String,
    attempt: Int,
    outcome: LlmCallOutcome,
    rejectionCode: Option[String],
    inputTokens: Option[Long],
    outputTokens: Option[Long],
    latencyMillis: Long
)

object LlmCallRecord {
  given Validator[LlmCallRecord] = Validator.instance { c =>
    val code = Option(c.rejectionCode).flatten
    present(c.role, "role") ++
      matches(c.promptName, TransformationId, "prompt name", "promptName") ++
      versionLabel(c.promptVersion, "promptVersion") ++
      versionLabel(c.modelId, "modelId") ++
      versionLabel(c.modelVersion, "modelVersion") ++
      range(c.attempt.toLong, 1L, LlmLimits.MaxAttempts.toLong, "attempt") ++
      present(c.outcome, "outcome") ++
      present(c.rejectionCode, "rejectionCode") ++
      code.toVector.flatMap(matches(_, CodePattern, "rejection code", "rejectionCode")) ++
      check(
        c.outcome == null || code.isDefined == (c.outcome == LlmCallOutcome.RejectedOutput),
        "rejectionCode",
        ErrorCode.Invariant,
        "must be present exactly when the outcome is REJECTED_OUTPUT"
      ) ++
      optNonNegative(c.inputTokens, "inputTokens") ++
      optNonNegative(c.outputTokens, "outputTokens") ++
      nonNegative(c.latencyMillis, "latencyMillis")
  }
  given ReadWriter[LlmCallRecord] = Codecs.validated(macroRW[LlmCallRecord])
}

// ---- Researcher resolution ----------------------------------------------------------------------

/** One coauthor shown next to a candidate, to help a human tell namesakes apart. */
@allowUnknownKeys(false)
final case class CoauthorContext(
    researcherId: String,
    displayName: String,
    jointPublicationCount: Long
)

object CoauthorContext {
  given Validator[CoauthorContext] = Validator.instance { c =>
    id(c.researcherId, IdKind.Researcher, "researcherId") ++
      nonBlank(c.displayName, "displayName") ++
      positive(c.jointPublicationCount, "jointPublicationCount")
  }
  given ReadWriter[CoauthorContext] = Codecs.validated(macroRW[CoauthorContext])
}

/**
 * One canonical researcher that may be the person a name refers to (spec, ResearcherResolverAgent:
 * "source identifiers, affiliations, coauthor context, and confidence used for disambiguation").
 *
 * @param matchedVariant
 *   the name variant of the researcher that the term matched
 * @param nameSimilarity
 *   similarity of the term to `matchedVariant` in [0, 1], computed by the directory; it ranks
 *   candidates and is compared with the similarity floor, never used to pick one
 * @param sourceIdentifiers
 *   source name to identifier, for example `orcid` and `dblp` (a DBLP homepage key)
 * @param affiliations
 *   institution IDs or names seen on the researcher's mentions; distinct
 * @param coauthorContext
 *   up to [[ResearcherCandidate.MaxCoauthorContext]] frequent coauthors, by jointPublicationCount
 *   descending then researcherId; never the candidate itself
 * @param identityConfidence
 *   the entity-resolution confidence of the identity, as stored; see
 *   `identityConfidenceCalibration`
 * @param provenance
 *   the provenance of the canonical researcher record (the entity-resolution run)
 */
@allowUnknownKeys(false)
final case class ResearcherCandidate(
    researcherId: String,
    displayName: String,
    matchedVariant: String,
    nameSimilarity: Double,
    sourceIdentifiers: Map[String, String],
    affiliations: Vector[String],
    coauthorContext: Vector[CoauthorContext],
    mentionCount: Long,
    identityConfidence: Double,
    identityConfidenceCalibration: ConfidenceCalibration,
    identityPolicyVersion: String,
    provenance: Provenance
)

object ResearcherCandidate {
  val MaxCoauthorContext = 10

  /** Candidate order: nameSimilarity descending, then researcherId by unsigned UTF-8 order. */
  val ordering: Ordering[ResearcherCandidate] = Ordering.fromLessThan { (a, b) =>
    if (a.nameSimilarity != b.nameSimilarity) a.nameSimilarity > b.nameSimilarity
    else Utf8Order.lt(a.researcherId, b.researcherId)
  }

  given Validator[ResearcherCandidate] = Validator.instance { c =>
    val context = Option(c.coauthorContext).getOrElse(Vector.empty).filter(_ != null)
    val contextKeys = context.map(x => (-x.jointPublicationCount, x.researcherId))
    id(c.researcherId, IdKind.Researcher, "researcherId") ++
      nonBlank(c.displayName, "displayName") ++
      nonBlank(c.matchedVariant, "matchedVariant") ++
      confidence(c.nameSimilarity, "nameSimilarity") ++
      stringMap(c.sourceIdentifiers, "sourceIdentifiers") ++
      nonBlankAll(c.affiliations, "affiliations") ++
      distinct(c.affiliations, "affiliations") ++
      eachNested(c.coauthorContext, "coauthorContext") ++
      check(
        context.size <= MaxCoauthorContext,
        "coauthorContext",
        ErrorCode.Invariant,
        s"at most $MaxCoauthorContext coauthors"
      ) ++
      check(
        context.map(_.researcherId).distinct.size == context.size &&
          !context.exists(_.researcherId == c.researcherId),
        "coauthorContext",
        ErrorCode.Invariant,
        "coauthors are distinct and never the candidate itself"
      ) ++
      check(
        contextKeys == contextKeys.sortWith((x, y) =>
          x._1 < y._1 || (x._1 == y._1 && Utf8Order.lt(x._2, y._2))
        ),
        "coauthorContext",
        ErrorCode.Invariant,
        "must be sorted by jointPublicationCount descending, then researcherId"
      ) ++
      positive(c.mentionCount, "mentionCount") ++
      confidence(c.identityConfidence, "identityConfidence") ++
      present(c.identityConfidenceCalibration, "identityConfidenceCalibration") ++
      versionLabel(c.identityPolicyVersion, "identityPolicyVersion") ++
      nested(c.provenance, "provenance")
  }
  given ReadWriter[ResearcherCandidate] = Codecs.validated(macroRW[ResearcherCandidate])

  /**
   * A candidate from a canonical researcher record. The ORCID iD, when accepted, is added to the
   * source identifiers under `orcid`. The confidence is marked UNCALIBRATED: no identity policy in
   * this project has been calibrated.
   */
  def fromResearcher(
      researcher: CanonicalResearcher,
      matchedVariant: String,
      nameSimilarity: Double,
      affiliations: Vector[String],
      coauthorContext: Vector[CoauthorContext]
  ): Validated[ResearcherCandidate] =
    if (researcher == null)
      Validation.validate(null.asInstanceOf[ResearcherCandidate])
    else
      Validation.validate(
        ResearcherCandidate(
          researcher.researcherId,
          researcher.displayName,
          matchedVariant,
          nameSimilarity,
          Option(researcher.externalIds).getOrElse(Map.empty) ++
            Option(researcher.orcid).flatten.map("orcid" -> _),
          affiliations,
          coauthorContext,
          researcher.mentionCount,
          researcher.resolutionConfidence,
          ConfidenceCalibration.Uncalibrated,
          researcher.identityPolicyVersion,
          researcher.provenance
        )
      )
}

/**
 * The resolution of ONE researcher name of a question (Phase 9 human decision 6).
 *
 * The rule is part of the contract and is checked on every record:
 *   - every candidate clears the floor (`nameSimilarity >= similarityFloor`), and the candidates
 *     are in [[ResearcherCandidate.ordering]], distinct, under one identity policy;
 *   - RESOLVED exactly when one candidate is listed and the lookup was complete; the resolved ID is
 *     that candidate's;
 *   - AMBIGUOUS when two or more are listed (reason AMBIGUOUS_NAME), or when the lookup was
 *     truncated (reason CANDIDATES_TRUNCATED), whatever the confidences;
 *   - NOT_FOUND when none is listed (reason NO_CANDIDATE_ABOVE_FLOOR).
 *
 * No numeric threshold selects among candidates. The term is the caller's untrusted text, stored as
 * data only.
 *
 * @param ordinal
 *   0-based position of the name among the question's names
 * @param candidatesTruncated
 *   true when the directory held more candidates above the floor than it returned
 * @param resolverVersion
 *   version label of the resolver logic
 * @param directoryVersion
 *   version of the directory that answered (for example the export run it was loaded from)
 */
@allowUnknownKeys(false)
final case class ResearcherResolution(
    schemaVersion: Int,
    queryId: String,
    ordinal: Int,
    nameTerm: String,
    status: ResolutionStatus,
    resolvedResearcherId: Option[String],
    abstainReason: Option[AbstainReason],
    candidates: Vector[ResearcherCandidate],
    candidatesTruncated: Boolean,
    similarityFloor: Double,
    resolverVersion: String,
    directoryVersion: String,
    provenance: Provenance
)

object ResearcherResolution {
  val family: SchemaFamily = SchemaFamily.ResearcherResolutionV
  val MaxNameTermLength = 200

  /** The status the rule requires for `count` listed candidates. */
  def expectedStatus(count: Int, truncated: Boolean): ResolutionStatus =
    if (count == 0) ResolutionStatus.NotFound
    else if (count == 1 && !truncated) ResolutionStatus.Resolved
    else ResolutionStatus.Ambiguous

  /** The abstain reason the rule requires, or None when it resolves. */
  def expectedReason(count: Int, truncated: Boolean): Option[AbstainReason] =
    expectedStatus(count, truncated) match {
      case ResolutionStatus.Resolved => None
      case ResolutionStatus.NotFound => Some(AbstainReason.NoCandidateAboveFloor)
      case ResolutionStatus.Ambiguous =>
        Some(if (count >= 2) AbstainReason.AmbiguousName else AbstainReason.CandidatesTruncated)
    }

  /** A name term the resolver accepts: non-blank, bounded, no control character. */
  def nameTermErrors(term: String, path: String = "nameTerm"): Errors =
    nonBlank(term, path) ++ maxLength(term, MaxNameTermLength, path) ++ noControl(term, path)

  given Validator[ResearcherResolution] = Validator.instance { r =>
    val cands = Option(r.candidates).getOrElse(Vector.empty).filter(_ != null)
    val n = cands.size
    val resolved = Option(r.resolvedResearcherId).flatten
    val reason = Option(r.abstainReason).flatten
    schemaVersion(r.schemaVersion, family) ++
      id(r.queryId, IdKind.Query, "queryId") ++
      nonNegative(r.ordinal.toLong, "ordinal") ++
      nameTermErrors(r.nameTerm) ++
      present(r.status, "status") ++
      optId(r.resolvedResearcherId, IdKind.Researcher, "resolvedResearcherId") ++
      present(r.abstainReason, "abstainReason") ++
      eachNested(r.candidates, "candidates") ++
      confidence(r.similarityFloor, "similarityFloor") ++
      check(
        cands.forall(_.nameSimilarity >= r.similarityFloor),
        "candidates",
        ErrorCode.Invariant,
        "every candidate must clear the similarity floor"
      ) ++
      check(
        cands.map(_.researcherId).distinct.size == n,
        "candidates",
        ErrorCode.Invariant,
        "candidate researcher IDs must be distinct"
      ) ++
      check(
        cands == cands.sorted(using ResearcherCandidate.ordering),
        "candidates",
        ErrorCode.Invariant,
        "must be sorted by nameSimilarity descending, then researcherId"
      ) ++
      check(
        cands.map(_.identityPolicyVersion).distinct.size <= 1,
        "candidates",
        ErrorCode.Invariant,
        "candidates of one resolution share one identity policy"
      ) ++
      check(
        n > 0 || !r.candidatesTruncated,
        "candidatesTruncated",
        ErrorCode.Invariant,
        "an empty lookup cannot be truncated"
      ) ++
      check(
        r.status == null || r.status == expectedStatus(n, r.candidatesTruncated),
        "status",
        ErrorCode.Invariant,
        s"must be ${expectedStatus(n, r.candidatesTruncated).wire} for $n candidate(s)" +
          (if (r.candidatesTruncated) " from a truncated lookup" else "") +
          "; no threshold may select one of several candidates"
      ) ++
      check(
        resolved == (if (r.status == ResolutionStatus.Resolved) cands.headOption.map(_.researcherId)
                     else None),
        "resolvedResearcherId",
        ErrorCode.Invariant,
        "is the single candidate's ID when RESOLVED and absent otherwise"
      ) ++
      check(
        reason == expectedReason(n, r.candidatesTruncated),
        "abstainReason",
        ErrorCode.Invariant,
        s"must be ${expectedReason(n, r.candidatesTruncated).fold("absent")(_.wire)}"
      ) ++
      versionLabel(r.resolverVersion, "resolverVersion") ++
      nonBlank(r.directoryVersion, "directoryVersion") ++
      nested(r.provenance, "provenance")
  }
  given ReadWriter[ResearcherResolution] = Codecs.validated(macroRW[ResearcherResolution])

  /**
   * Applies the rule: keeps the candidates that clear the floor, orders them, and derives the
   * status, the resolved ID and the abstain reason. A candidate below the floor is dropped, never
   * selected.
   */
  def decide(
      queryId: String,
      ordinal: Int,
      nameTerm: String,
      similarityFloor: Double,
      candidates: Vector[ResearcherCandidate],
      truncated: Boolean,
      resolverVersion: String,
      directoryVersion: String,
      provenance: Provenance
  ): Validated[ResearcherResolution] = {
    val kept = Option(candidates)
      .getOrElse(Vector.empty)
      .filter(c => c != null && c.nameSimilarity >= similarityFloor)
      .sorted(using ResearcherCandidate.ordering)
    val tr = truncated && kept.nonEmpty
    val status = expectedStatus(kept.size, tr)
    Validation.validate(
      ResearcherResolution(
        family.current,
        queryId,
        ordinal,
        nameTerm,
        status,
        if (status == ResolutionStatus.Resolved) kept.headOption.map(_.researcherId) else None,
        expectedReason(kept.size, tr),
        kept,
        tr,
        similarityFloor,
        resolverVersion,
        directoryVersion,
        provenance
      )
    )
  }
}

// ---- Claim verification -------------------------------------------------------------------------

/**
 * One check of one claim against the bundle.
 *
 * @param evidenceId
 *   the evidence item the check read; absent only for an EVIDENCE_EXISTS check that found the claim
 *   cites no evidence at all
 * @param detail
 *   a short operator-facing statement of what was compared, for example `stated 3, evidence 3`
 */
@allowUnknownKeys(false)
final case class ClaimCheck(
    kind: ClaimCheckKind,
    outcome: CheckOutcome,
    evidenceId: Option[String],
    detail: String
)

object ClaimCheck {
  val MaxDetailLength = 1000

  given Validator[ClaimCheck] = Validator.instance { c =>
    present(c.kind, "kind") ++ present(c.outcome, "outcome") ++
      optId(c.evidenceId, IdKind.Evidence, "evidenceId") ++
      check(
        Option(c.evidenceId).flatten.isDefined ||
          (c.kind == ClaimCheckKind.EvidenceExists && c.outcome == CheckOutcome.Failed),
        "evidenceId",
        ErrorCode.Missing,
        "required unless an EVIDENCE_EXISTS check failed because nothing is cited"
      ) ++
      nonBlank(c.detail, "detail") ++ maxLength(c.detail, MaxDetailLength, "detail")
  }
  given ReadWriter[ClaimCheck] = Codecs.validated(macroRW[ClaimCheck])
}

/**
 * The verification of one drafted claim. The status is DERIVED from the checks
 * ([[ClaimVerification.expectedStatus]]) and the record is refused when it disagrees, so a verifier
 * cannot label a claim VERIFIED without passing checks:
 *   - no check: NOT_CHECKED;
 *   - any CONFLICTED check: CONTRADICTED (the spec's CONFLICTING);
 *   - no substantive check (any kind but EVIDENCE_EXISTS) PASSED: UNSUPPORTED, so a claim whose
 *     only passing checks are EVIDENCE_EXISTS is not supported (human decision 11);
 *   - otherwise, every check PASSED: VERIFIED;
 *   - otherwise (a substantive check PASSED and some check FAILED): PARTIALLY_SUPPORTED.
 *
 * Unless NOT_CHECKED, every cited evidence ID has an EVIDENCE_EXISTS check, and a claim citing
 * nothing has a failed EVIDENCE_EXISTS check without an evidence ID. `missingEvidenceIds` are the
 * cited IDs whose EVIDENCE_EXISTS check failed.
 *
 * WHAT WAS SHOWN (VerificationReport version 2, Phase 10, review findings L3 and N1). The status
 * says what the checks found; `action` says what the ANSWER did, and the two `shown*` fields pin
 * the text the user saw:
 *   - `action` is the action actually applied ([[ClaimVerification.permittedActions]]): a VERIFIED
 *     claim shown whole is KEPT, one shown only as a whole-sentence prefix is WEAKENED, and one
 *     with nothing that can be shown is REMOVED;
 *   - `shownTextHash` is `StableIds.textHash` of the exact text shown (the AnswerClaim text), and
 *     `shownOrdinal` the AnswerClaim ordinal it was shown at; both are present exactly when the
 *     action is not REMOVED ([[ClaimAction.shown]]).
 *
 * @param claimId
 *   `StableIds.claimId(queryId, ordinal)` of the DRAFTED claim; `ordinal` is its draft position
 * @param claimTextHash
 *   `StableIds.textHash` of the MODEL'S drafted claim text. The checks read the claim's statements,
 *   not this text, and this text is never shown (Phase 9 human decision 16); the hash only lets a
 *   reviewer match the report to the draft kept in memory. The shown text is `shownTextHash`.
 * @param action
 *   the action the answer applied (see above)
 * @param shownTextHash
 *   `StableIds.textHash` of the text shown for this claim; `None` exactly when REMOVED
 * @param shownOrdinal
 *   the ordinal of the AnswerClaim that shows this claim; `None` exactly when REMOVED. Answer
 *   ordinals are dense, so they differ from draft ordinals once a claim is removed.
 */
@allowUnknownKeys(false)
final case class ClaimVerification(
    claimId: String,
    ordinal: Int,
    claimTextHash: String,
    citedEvidenceIds: Vector[String],
    missingEvidenceIds: Vector[String],
    checks: Vector[ClaimCheck],
    status: VerificationStatus,
    action: ClaimAction,
    shownTextHash: Option[String],
    shownOrdinal: Option[Int]
)

object ClaimVerification {

  /**
   * True for a check that compares a statement of the claim with the evidence, that is every kind
   * except EVIDENCE_EXISTS. A passed EVIDENCE_EXISTS check only shows the cited ID is in the
   * bundle, not that the evidence supports the claim, so it never counts as support (human decision
   * 11).
   */
  def isSubstantive(check: ClaimCheck): Boolean =
    check != null && check.kind != null && check.kind != ClaimCheckKind.EvidenceExists

  def expectedStatus(checks: Vector[ClaimCheck]): VerificationStatus = {
    val cs = Option(checks).getOrElse(Vector.empty).filter(_ != null)
    val outcomes = cs.map(_.outcome)
    val supported = cs.exists(c => isSubstantive(c) && c.outcome == CheckOutcome.Passed)
    if (outcomes.isEmpty) VerificationStatus.NotChecked
    else if (outcomes.contains(CheckOutcome.Conflicted)) VerificationStatus.Contradicted
    else if (!supported) VerificationStatus.Unsupported
    else if (outcomes.forall(_ == CheckOutcome.Passed)) VerificationStatus.Verified
    else VerificationStatus.PartiallySupported
  }

  /**
   * The actions an answer may apply to a claim of each status (VerificationReport version 2):
   *   - VERIFIED: KEPT (every statement shown whole), WEAKENED (only a whole-sentence prefix fits
   *     the claim text limit, so some verified statements are not shown) or REMOVED (no sentence
   *     fits). Never LABELLED: a verified claim needs no uncertainty label.
   *   - PARTIALLY_SUPPORTED: WEAKENED (only the supported statements are shown), LABELLED or
   *     REMOVED. Never KEPT.
   *   - UNSUPPORTED, CONTRADICTED, NOT_CHECKED: LABELLED or REMOVED. Never KEPT or WEAKENED.
   *
   * Version 1 allowed only KEPT for VERIFIED, so a verified claim shown in part had to be persisted
   * as KEPT (Phase 9 deviation L3). KEPT remains reserved to VERIFIED.
   */
  def permittedActions(status: VerificationStatus): Set[ClaimAction] = status match {
    case VerificationStatus.Verified =>
      Set(ClaimAction.Kept, ClaimAction.Weakened, ClaimAction.Removed)
    case VerificationStatus.PartiallySupported =>
      Set(ClaimAction.Weakened, ClaimAction.Labelled, ClaimAction.Removed)
    case _ => Set(ClaimAction.Labelled, ClaimAction.Removed)
  }

  /**
   * The rules every per-claim record that states a shown action follows ([[ClaimVerification]] and
   * [[ClaimAuditEntry]]): the action is permitted for the status, and the shown-text hash and the
   * answer ordinal are present exactly when the action shows the claim.
   */
  private[model] def shownRules(
      status: VerificationStatus,
      action: ClaimAction,
      shownTextHash: Option[String],
      shownOrdinal: Option[Int]
  ): Errors = {
    val hash = Option(shownTextHash).flatten
    val at = Option(shownOrdinal).flatten
    present(status, "status") ++
      present(action, "action") ++
      check(
        status == null || action == null || permittedActions(status).contains(action),
        "action",
        ErrorCode.Invariant,
        s"a ${Option(status).fold("?")(_.wire)} claim must be " +
          Option(status).fold("")(s =>
            permittedActions(s).map(_.wire).toVector.sorted.mkString(" or ")
          )
      ) ++
      optId(shownTextHash, IdKind.ContentHash, "shownTextHash") ++
      present(shownOrdinal, "shownOrdinal") ++
      at.toVector.flatMap(o => nonNegative(o.toLong, "shownOrdinal")) ++
      (if (action == null) ok
       else
         check(
           hash.isDefined == action.shown,
           "shownTextHash",
           if (action.shown) ErrorCode.Missing else ErrorCode.Invariant,
           if (action.shown) s"a ${action.wire} claim is shown, so its shown text hash is required"
           else "a REMOVED claim is not shown and has no shown text hash"
         ) ++
           check(
             at.isDefined == action.shown,
             "shownOrdinal",
             if (action.shown) ErrorCode.Missing else ErrorCode.Invariant,
             if (action.shown) s"a ${action.wire} claim is shown, so its answer ordinal is required"
             else "a REMOVED claim is not shown and has no answer ordinal"
           ))
  }

  /**
   * Shown ordinals of the shown claims, in draft order, must be exactly 0..k-1: the answer shows
   * the claims that were not removed, densely, in the order they were drafted.
   */
  private[model] def shownOrdinalsDense(
      shown: Vector[(ClaimAction, Option[Int])],
      path: String
  ): Errors = {
    val ordinals = shown.collect { case (a, o) if a != null && a.shown => Option(o).flatten }
    check(
      ordinals.forall(_.isDefined) && ordinals.flatten == ordinals.indices.toVector,
      path,
      ErrorCode.Invariant,
      "the answer ordinals of the shown claims must be exactly 0..k-1 in draft order"
    )
  }

  given Validator[ClaimVerification] = Validator.instance { v =>
    val checks = Option(v.checks).getOrElse(Vector.empty).filter(_ != null)
    val cited = Option(v.citedEvidenceIds).getOrElse(Vector.empty)
    val missing = Option(v.missingEvidenceIds).getOrElse(Vector.empty)
    val existence = checks.filter(_.kind == ClaimCheckKind.EvidenceExists)
    val failedExistence =
      existence.filter(_.outcome == CheckOutcome.Failed).flatMap(_.evidenceId).distinct
    val expected = expectedStatus(checks)
    id(v.claimId, IdKind.Claim, "claimId") ++
      nonNegative(v.ordinal.toLong, "ordinal") ++
      id(v.claimTextHash, IdKind.ContentHash, "claimTextHash") ++
      ids(v.citedEvidenceIds, IdKind.Evidence, "citedEvidenceIds") ++
      distinct(v.citedEvidenceIds, "citedEvidenceIds") ++
      ids(v.missingEvidenceIds, IdKind.Evidence, "missingEvidenceIds") ++
      distinct(v.missingEvidenceIds, "missingEvidenceIds") ++
      eachNested(v.checks, "checks") ++
      check(
        missing.forall(cited.contains),
        "missingEvidenceIds",
        ErrorCode.Invariant,
        "every missing evidence ID must be a cited one"
      ) ++
      check(
        checks.flatMap(_.evidenceId).forall(cited.contains),
        "checks",
        ErrorCode.Invariant,
        "a check may only read cited evidence"
      ) ++
      (if (checks.isEmpty) ok
       else
         check(
           cited.forall(e => existence.exists(_.evidenceId.contains(e))),
           "checks",
           ErrorCode.Missing,
           "every cited evidence ID needs an EVIDENCE_EXISTS check"
         ) ++
           check(
             cited.nonEmpty || existence
               .exists(c => c.evidenceId.isEmpty && c.outcome == CheckOutcome.Failed),
             "checks",
             ErrorCode.Missing,
             "a claim citing no evidence needs a failed EVIDENCE_EXISTS check"
           ) ++
           check(
             missing.sorted(using Utf8Order.ordering) ==
               failedExistence.sorted(using Utf8Order.ordering),
             "missingEvidenceIds",
             ErrorCode.Invariant,
             "must be exactly the cited IDs whose EVIDENCE_EXISTS check failed"
           )) ++
      present(v.status, "status") ++
      check(
        v.status == null || v.status == expected,
        "status",
        ErrorCode.Invariant,
        s"the checks give ${expected.wire}"
      ) ++
      shownRules(v.status, v.action, v.shownTextHash, v.shownOrdinal)
  }
  given ReadWriter[ClaimVerification] = Codecs.validated(macroRW[ClaimVerification])

  /**
   * Derives the status from the checks; the caller passes the action the answer applied and, for a
   * shown claim, the exact text shown and its answer ordinal.
   *
   * @param claimText
   *   the MODEL'S drafted text; only its hash is kept (`claimTextHash`)
   * @param shownText
   *   the exact text the answer shows (the AnswerClaim text); `None` for a REMOVED claim. Only its
   *   hash is kept (`shownTextHash`).
   * @param shownOrdinal
   *   the AnswerClaim ordinal; `None` for a REMOVED claim
   */
  def create(
      claimId: String,
      ordinal: Int,
      claimText: String,
      citedEvidenceIds: Vector[String],
      missingEvidenceIds: Vector[String],
      checks: Vector[ClaimCheck],
      action: ClaimAction,
      shownText: Option[String],
      shownOrdinal: Option[Int]
  ): Validated[ClaimVerification] = {
    val shown = Option(shownText).flatten
    val blankShown = shown.toVector.flatMap(t => nonBlank(t, "shownText"))
    Validation
      .validate(
        ClaimVerification(
          claimId,
          ordinal,
          Option(claimText).fold("")(StableIds.textHash),
          citedEvidenceIds,
          missingEvidenceIds,
          checks,
          expectedStatus(checks),
          action,
          shown.map(StableIds.textHash),
          Option(shownOrdinal).flatten
        )
      )
      .flatMap(v => if (blankShown.isEmpty) Right(v) else Left(ValidationErrors(blankShown)))
  }
}

/**
 * The verification report of one answer draft: a status per claim (spec, ClaimVerificationAgent).
 * Results are in claim order, ordinals exactly 0..n-1, each claimId derived from queryId and
 * ordinal, and the answer ordinals of the shown results exactly 0..k-1 in that order.
 * [[VerificationReport.againstBundle]] checks the report against the bundle it names and
 * [[VerificationReport.againstAnswer]] against the answer it describes.
 *
 * Version 2 (Phase 10): each result records the action actually applied and the hash and answer
 * ordinal of the text actually shown ([[ClaimVerification]]). Version 1 is not supported.
 */
@allowUnknownKeys(false)
final case class VerificationReport(
    schemaVersion: Int,
    queryId: String,
    evidenceBundleId: String,
    verifierVersion: String,
    results: Vector[ClaimVerification],
    provenance: Provenance
) {

  /** Claims per status, keyed by the status wire name; every status present. */
  def statusCounts: Map[String, Long] = {
    val rs = Option(results).getOrElse(Vector.empty)
    VerificationStatus.values.toVector.map(s => s.wire -> rs.count(_.status == s).toLong).toMap
  }
}

object VerificationReport {
  val family: SchemaFamily = SchemaFamily.VerificationReportV

  given Validator[VerificationReport] = Validator.instance { r =>
    val rs = Option(r.results).getOrElse(Vector.empty).filter(_ != null)
    val base = schemaVersion(r.schemaVersion, family) ++
      id(r.queryId, IdKind.Query, "queryId") ++
      id(r.evidenceBundleId, IdKind.Bundle, "evidenceBundleId") ++
      versionLabel(r.verifierVersion, "verifierVersion") ++
      eachNested(r.results, "results") ++
      check(
        rs.map(_.ordinal) == rs.indices.toVector,
        "results",
        ErrorCode.Invariant,
        "result ordinals must be exactly 0..n-1 in order"
      ) ++
      ClaimVerification.shownOrdinalsDense(rs.map(v => (v.action, v.shownOrdinal)), "results") ++
      nested(r.provenance, "provenance")
    if (base.nonEmpty || !IdKind.Query.isValid(r.queryId)) base
    else
      rs.zipWithIndex.flatMap((v, i) =>
        check(
          StableIds.claimId(r.queryId, v.ordinal).toOption.contains(v.claimId),
          s"results[$i].claimId",
          ErrorCode.IdMismatch,
          "must equal claimId(queryId, ordinal)"
        )
      )
  }
  given ReadWriter[VerificationReport] = Codecs.validated(macroRW[VerificationReport])

  /**
   * Checks a report against the bundle it names: the bundle ID agrees, each result's missing IDs
   * are exactly its cited IDs absent from the bundle, and no check other than a failed
   * EVIDENCE_EXISTS reads an ID absent from the bundle.
   */
  def againstBundle(report: VerificationReport, bundle: EvidenceBundle): Errors = {
    val present = Option(bundle.items).getOrElse(Vector.empty).map(_.evidenceId).toSet
    check(
      report.evidenceBundleId == bundle.bundleId && report.queryId == bundle.queryId,
      "evidenceBundleId",
      ErrorCode.IdMismatch,
      "the report must name this bundle and its query"
    ) ++ report.results.zipWithIndex.flatMap { (v, i) =>
      val absent = v.citedEvidenceIds.filterNot(present.contains)
      check(
        absent.toSet == v.missingEvidenceIds.toSet,
        s"results[$i].missingEvidenceIds",
        ErrorCode.Invariant,
        s"cited IDs absent from the bundle are ${absent.mkString(",")}"
      ) ++ check(
        v.checks.forall(c =>
          c.evidenceId.forall(present.contains) ||
            (c.kind == ClaimCheckKind.EvidenceExists && c.outcome == CheckOutcome.Failed)
        ),
        s"results[$i].checks",
        ErrorCode.Invariant,
        "a passed or conflicted check must read evidence that is in the bundle"
      )
    }
  }

  /**
   * Checks a report against the answer it describes: same query and bundle; the answer holds
   * exactly one claim per shown result; the claim at each shown result's answer ordinal has that
   * result's status and exactly the shown text (its hash equals `shownTextHash`); and a shown claim
   * whose action is not KEPT carries an uncertainty, so a WEAKENED or LABELLED claim always says so
   * in the answer.
   */
  def againstAnswer(report: VerificationReport, answer: AnswerResponse): Errors = {
    val claims = Option(answer.claims).getOrElse(Vector.empty)
    val shown = report.results.filter(v => v.action != null && v.action.shown)
    check(
      report.queryId == answer.queryId && report.evidenceBundleId == answer.evidenceBundleId,
      "evidenceBundleId",
      ErrorCode.IdMismatch,
      "the report and the answer must name the same query and bundle"
    ) ++ check(
      shown.size == claims.size,
      "results",
      ErrorCode.Invariant,
      s"the report shows ${shown.size} claim(s) but the answer holds ${claims.size}"
    ) ++ report.results.zipWithIndex.flatMap { (v, i) =>
      Option(v.shownOrdinal).flatten.filter(_ < claims.size).toVector.flatMap { k =>
        ClaimAuditEntry.matchesAnswerClaim(
          v.status,
          v.action,
          v.shownTextHash,
          claims(k),
          s"results[$i]"
        )
      }
    }
  }
}

// ---- Audit --------------------------------------------------------------------------------------

/**
 * The persisted summary of one drafted claim (QueryAudit version 2, Phase 10, findings L3, N1, N2):
 * what the checks found and what the answer did with the claim. It holds hashes only, never text:
 * not the model's text (Phase 9 human decision 16), not the shown text (the answer holds it), and
 * no check detail. It is a projection of one [[ClaimVerification]] ([[ClaimAuditEntry.of]]), so an
 * explain view can state each claim's status and shown action without the in-memory report.
 *
 * @param ordinal
 *   the draft position; `claimId` is `StableIds.claimId(queryId, ordinal)`
 * @param claimTextHash
 *   hash of the model's drafted text ([[ClaimVerification.claimTextHash]])
 * @param shownTextHash
 *   hash of the text shown; `None` exactly when REMOVED
 * @param shownOrdinal
 *   the AnswerClaim ordinal; `None` exactly when REMOVED
 */
@allowUnknownKeys(false)
final case class ClaimAuditEntry(
    claimId: String,
    ordinal: Int,
    status: VerificationStatus,
    action: ClaimAction,
    claimTextHash: String,
    shownTextHash: Option[String],
    shownOrdinal: Option[Int]
)

object ClaimAuditEntry {

  given Validator[ClaimAuditEntry] = Validator.instance { e =>
    id(e.claimId, IdKind.Claim, "claimId") ++
      nonNegative(e.ordinal.toLong, "ordinal") ++
      id(e.claimTextHash, IdKind.ContentHash, "claimTextHash") ++
      ClaimVerification.shownRules(e.status, e.action, e.shownTextHash, e.shownOrdinal)
  }
  given ReadWriter[ClaimAuditEntry] = Codecs.validated(macroRW[ClaimAuditEntry])

  /** The audit entry of one verified claim: the same status, action and hashes. */
  def of(v: ClaimVerification): ClaimAuditEntry =
    ClaimAuditEntry(
      v.claimId,
      v.ordinal,
      v.status,
      v.action,
      v.claimTextHash,
      v.shownTextHash,
      v.shownOrdinal
    )

  /** The audit entries of a report, in claim order. */
  def fromReport(report: VerificationReport): Vector[ClaimAuditEntry] =
    Option(report.results).getOrElse(Vector.empty).map(of)

  /**
   * One shown claim against the AnswerClaim at its answer ordinal: equal status, the shown-text
   * hash of exactly that claim's text, and an uncertainty unless the claim is KEPT.
   */
  private[model] def matchesAnswerClaim(
      status: VerificationStatus,
      action: ClaimAction,
      shownTextHash: Option[String],
      claim: AnswerClaim,
      path: String
  ): Errors =
    if (claim == null) Vector(ValidationError(path, ErrorCode.Missing, "no answer claim"))
    else
      check(
        claim.verificationStatus == status,
        s"$path.status",
        ErrorCode.Invariant,
        s"the answer shows this claim as ${Option(claim.verificationStatus).fold("?")(_.wire)}"
      ) ++ check(
        claim.text != null && Option(shownTextHash).flatten
          .contains(StableIds.textHash(claim.text)),
        s"$path.shownTextHash",
        ErrorCode.IdMismatch,
        "must equal textHash of the answer claim's text"
      ) ++ check(
        action == ClaimAction.Kept || Option(claim.uncertainty).flatten.isDefined,
        s"$path.action",
        ErrorCode.Missing,
        s"a ${Option(action).fold("?")(_.wire)} claim must carry an uncertainty in the answer"
      )
}

/**
 * The audit record of one query (spec, Audit stage): the plan, resolved researcher IDs, evidence
 * IDs, metric versions, graph-run IDs, prompt and model versions, token counts where available,
 * latency, the verification result and the answer hash. QuerySession holds only operational state
 * and EvidenceBundle only evidence, so neither is enough on its own.
 *
 * @param plan
 *   the validated plan; absent only when planning was rejected or failed
 * @param questionHash
 *   `StableIds.textHash(question)`; equals the plan's question hash when a plan is present
 * @param unresolvedNameCount
 *   names the resolver abstained on; at least 1 when the outcome is ABSTAINED_IDENTITY
 * @param metricVersions
 *   version name to version, for example `graphPolicyVersion`, `identityPolicyVersion`,
 *   `bridgeAlgorithmVersion`
 * @param graphRunIds
 *   the Spark runs whose rows were read; distinct
 * @param promptVersions
 *   prompt name to version; holds every prompt named by `llmCalls`
 * @param modelVersions
 *   role wire name to model label
 * @param verificationCounts
 *   claims per verification status wire name; present when an answer was verified
 * @param claims
 *   (version 2) one [[ClaimAuditEntry]] per drafted claim, in draft order: status, the action the
 *   answer applied, the model-text hash, and the shown-text hash and answer ordinal of a shown
 *   claim. Empty when no verification ran; otherwise its status tally equals `verificationCounts`
 *   for every status, and an ANSWERED audit shows at least one claim.
 * @param answerHash
 *   [[QueryAudit.answerHashOf]] of the returned AnswerResponse; required when ANSWERED
 * @param stageLatencyMillis
 *   role wire name to time spent, each at most `latencyMillis`
 */
@allowUnknownKeys(false)
final case class QueryAudit(
    schemaVersion: Int,
    queryId: String,
    outcome: QueryOutcome,
    questionHash: String,
    plan: Option[QueryPlan],
    resolvedResearcherIds: Vector[String],
    unresolvedNameCount: Int,
    evidenceBundleId: Option[String],
    evidenceIds: Vector[String],
    metricVersions: Map[String, String],
    graphRunIds: Vector[String],
    promptVersions: Map[String, String],
    modelVersions: Map[String, String],
    llmCalls: Vector[LlmCallRecord],
    verifierVersion: Option[String],
    verificationCounts: Map[String, Long],
    claims: Vector[ClaimAuditEntry],
    answerHash: Option[String],
    latencyMillis: Long,
    stageLatencyMillis: Map[String, Long],
    startedAt: String,
    completedAt: String,
    provenance: Provenance
) {

  /** Sum of reported input tokens; None when any call reported none. */
  def totalInputTokens: Option[Long] = QueryAudit.total(llmCalls.map(_.inputTokens))

  /** Sum of reported output tokens; None when any call reported none. */
  def totalOutputTokens: Option[Long] = QueryAudit.total(llmCalls.map(_.outputTokens))
}

object QueryAudit {
  val family: SchemaFamily = SchemaFamily.QueryAuditV

  private[model] def total(values: Vector[Option[Long]]): Option[Long] =
    if (values.forall(_.isDefined)) Some(values.flatten.sum) else None

  /** `StableIds.textHash` of the canonical compact JSON of the answer. */
  def answerHashOf(answer: AnswerResponse): Either[ValidationErrors, String] =
    Json.encode(answer).map(StableIds.textHash)

  /**
   * Checks an audit against the answer it records: the answer hash matches, the bundle and query
   * agree, the answer holds exactly one claim per shown entry, and each shown entry agrees with the
   * AnswerClaim at its answer ordinal (status, shown-text hash, uncertainty unless KEPT). This is
   * what lets an explain view state a persisted claim's shown action truthfully.
   */
  def againstAnswer(audit: QueryAudit, answer: AnswerResponse): Errors = {
    val claims = Option(answer.claims).getOrElse(Vector.empty)
    val entries = Option(audit.claims).getOrElse(Vector.empty)
    val shown = entries.filter(e => e.action != null && e.action.shown)
    check(
      answerHashOf(answer).toOption.exists(h => Option(audit.answerHash).flatten.contains(h)),
      "answerHash",
      ErrorCode.IdMismatch,
      "must equal answerHashOf(answer)"
    ) ++ check(
      audit.queryId == answer.queryId &&
        Option(audit.evidenceBundleId).flatten.contains(answer.evidenceBundleId),
      "evidenceBundleId",
      ErrorCode.IdMismatch,
      "the audit and the answer must name the same query and bundle"
    ) ++ check(
      shown.size == claims.size,
      "claims",
      ErrorCode.Invariant,
      s"the audit shows ${shown.size} claim(s) but the answer holds ${claims.size}"
    ) ++ entries.zipWithIndex.flatMap { (e, i) =>
      Option(e.shownOrdinal).flatten.filter(_ < claims.size).toVector.flatMap { k =>
        ClaimAuditEntry.matchesAnswerClaim(
          e.status,
          e.action,
          e.shownTextHash,
          claims(k),
          s"claims[$i]"
        )
      }
    }
  }

  given Validator[QueryAudit] = Validator.instance { a =>
    val plan = Option(a.plan).flatten
    val calls = Option(a.llmCalls).getOrElse(Vector.empty).filter(_ != null)
    val prompts = Option(a.promptVersions).getOrElse(Map.empty)
    val counts = Option(a.verificationCounts).getOrElse(Map.empty)
    val stages = Option(a.stageLatencyMillis).getOrElse(Map.empty)
    val answered = a.outcome == QueryOutcome.Answered
    val entries = Option(a.claims).getOrElse(Vector.empty).filter(_ != null)
    val verified = Option(a.verifierVersion).flatten.isDefined
    schemaVersion(a.schemaVersion, family) ++
      id(a.queryId, IdKind.Query, "queryId") ++
      present(a.outcome, "outcome") ++
      id(a.questionHash, IdKind.ContentHash, "questionHash") ++
      optNested(a.plan, "plan") ++
      plan.toVector.flatMap(p =>
        check(p.queryId == a.queryId, "plan.queryId", ErrorCode.IdMismatch, "must equal queryId") ++
          check(
            p.question == null || StableIds.textHash(p.question) == a.questionHash,
            "questionHash",
            ErrorCode.IdMismatch,
            "must equal textHash(plan.question)"
          )
      ) ++
      check(
        plan.isDefined || a.outcome == QueryOutcome.RejectedPlan || a.outcome == QueryOutcome.Failed,
        "plan",
        ErrorCode.Missing,
        "required unless the plan was rejected or the query failed"
      ) ++
      ids(a.resolvedResearcherIds, IdKind.Researcher, "resolvedResearcherIds") ++
      distinct(a.resolvedResearcherIds, "resolvedResearcherIds") ++
      nonNegative(a.unresolvedNameCount.toLong, "unresolvedNameCount") ++
      check(
        a.outcome != QueryOutcome.AbstainedIdentity || a.unresolvedNameCount >= 1,
        "unresolvedNameCount",
        ErrorCode.Invariant,
        "an identity abstention names at least one unresolved name"
      ) ++
      optId(a.evidenceBundleId, IdKind.Bundle, "evidenceBundleId") ++
      ids(a.evidenceIds, IdKind.Evidence, "evidenceIds") ++
      distinct(a.evidenceIds, "evidenceIds") ++
      stringMap(a.metricVersions, "metricVersions") ++
      ids(a.graphRunIds, IdKind.Run, "graphRunIds") ++
      distinct(a.graphRunIds, "graphRunIds") ++
      stringMap(a.promptVersions, "promptVersions") ++
      stringMap(a.modelVersions, "modelVersions") ++
      eachNested(a.llmCalls, "llmCalls") ++
      check(
        calls.forall(c => prompts.get(c.promptName).contains(c.promptVersion)),
        "promptVersions",
        ErrorCode.Invariant,
        "must hold the version of every prompt a call used"
      ) ++
      optVersionLabel(a.verifierVersion, "verifierVersion") ++
      longMap(a.verificationCounts, "verificationCounts") ++
      check(
        counts.keySet.forall(k => VerificationStatus.values.exists(_.wire == k)),
        "verificationCounts",
        ErrorCode.Invariant,
        "keys must be verification status wire names"
      ) ++
      check(
        Option(a.verifierVersion).flatten.isDefined == counts.nonEmpty,
        "verifierVersion",
        ErrorCode.Invariant,
        "present exactly when verification counts are recorded"
      ) ++
      eachNested(a.claims, "claims") ++
      check(
        entries.map(_.ordinal) == entries.indices.toVector,
        "claims",
        ErrorCode.Invariant,
        "claim ordinals must be exactly 0..n-1 in draft order"
      ) ++
      (if (!IdKind.Query.isValid(a.queryId)) ok
       else
         entries.zipWithIndex.flatMap((e, i) =>
           check(
             StableIds.claimId(a.queryId, e.ordinal).toOption.contains(e.claimId),
             s"claims[$i].claimId",
             ErrorCode.IdMismatch,
             "must equal claimId(queryId, ordinal)"
           )
         )) ++
      ClaimVerification.shownOrdinalsDense(
        entries.map(e => (e.action, e.shownOrdinal)),
        "claims"
      ) ++
      check(
        verified || entries.isEmpty,
        "claims",
        ErrorCode.Invariant,
        "claims are recorded only when verification ran"
      ) ++
      (if (!verified) ok
       else
         check(
           VerificationStatus.values
             .forall(s => counts.getOrElse(s.wire, 0L) == entries.count(_.status == s).toLong),
           "verificationCounts",
           ErrorCode.Invariant,
           "must equal the per-status tally of claims"
         )) ++
      optId(a.answerHash, IdKind.ContentHash, "answerHash") ++
      (if (!answered) ok
       else
         check(
           Option(a.evidenceBundleId).flatten.isDefined && Option(a.answerHash).flatten.isDefined &&
             counts.nonEmpty,
           "outcome",
           ErrorCode.Missing,
           "an ANSWERED query records its bundle, its answer hash and its verification"
         ) ++
           check(
             entries.exists(e => e.action != null && e.action.shown),
             "claims",
             ErrorCode.Missing,
             "an ANSWERED query shows at least one claim"
           )) ++
      nonNegative(a.latencyMillis, "latencyMillis") ++
      longMap(a.stageLatencyMillis, "stageLatencyMillis") ++
      check(
        stages.keySet.forall(k => AgentRole.values.exists(_.wire == k)),
        "stageLatencyMillis",
        ErrorCode.Invariant,
        "keys must be agent role wire names"
      ) ++
      check(
        stages.values.forall(_ <= a.latencyMillis),
        "stageLatencyMillis",
        ErrorCode.Invariant,
        "no stage takes longer than the whole query"
      ) ++
      utcInstant(a.startedAt, "startedAt") ++ utcInstant(a.completedAt, "completedAt") ++
      (if (isUtcInstant(a.startedAt) && isUtcInstant(a.completedAt))
         check(
           !java.time.Instant.parse(a.completedAt).isBefore(java.time.Instant.parse(a.startedAt)),
           "completedAt",
           ErrorCode.Invariant,
           "must not be before startedAt"
         )
       else ok) ++
      nested(a.provenance, "provenance")
  }
  given ReadWriter[QueryAudit] = Codecs.validated(macroRW[QueryAudit])
}
