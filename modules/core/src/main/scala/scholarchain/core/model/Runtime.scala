package scholarchain.core.model

import java.time.Instant

import scholarchain.core.ids.{IdKind, StableIds}
import scholarchain.core.json.Codecs
import scholarchain.core.json.Codecs.given
import scholarchain.core.validation.{ErrorCode, Validated, Validator}
import scholarchain.core.validation.Rules.*
import upickle.default.{ReadWriter, macroRW}
import upickle.implicits.allowUnknownKeys

import RecordSupport.*

/**
 * One entity-linkage decision. It preserves everything the spec's Entity linkage policy requires:
 * source record ID, candidate target ID, features used, rules fired, model and prompt version (for
 * LLM adjudication), confidence, decision, reason codes, timestamp, run ID, and policy version.
 * Thresholds and matching rules belong to the entity-resolution policy, not to this contract.
 *
 * @param decisionId
 *   `StableIds.decisionId(linkKind, sourceRecordId, targetId, policyVersion, runId)`
 * @param targetId
 *   the evaluated candidate; required for ACCEPTED and REJECTED. UNRESOLVED (abstention) may have
 *   none. CONFLICT needs a target or at least one competing candidate.
 * @param competingCandidateIds
 *   other candidates considered; distinct, never containing targetId
 * @param reasonCodes
 *   upper-snake-case codes such as `ORCID_EXACT`; at least one
 * @param decidedAt
 *   ISO-8601 UTC instant, for example `2026-11-04T12:00:00Z`; not part of the decision ID
 * @param runId
 *   the run that made the decision; must equal provenance.pipelineRunId
 */
@allowUnknownKeys(false)
final case class MatchDecision(
    schemaVersion: Int,
    decisionId: String,
    linkKind: LinkKind,
    sourceRecordId: String,
    targetId: Option[String],
    competingCandidateIds: Vector[String],
    method: MatchMethod,
    features: Map[String, Double],
    rulesFired: Vector[String],
    modelVersion: Option[String],
    promptVersion: Option[String],
    confidence: Double,
    decision: MatchOutcome,
    reasonCodes: Vector[String],
    decidedAt: String,
    runId: String,
    policyVersion: String,
    provenance: Provenance
)

object MatchDecision {
  val family: SchemaFamily = SchemaFamily.MatchDecisionV
  private val ReasonCode = "[A-Z][A-Z0-9_]*".r
  private val UtcInstant =
    "[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(\\.[0-9]{1,9})?Z".r

  /** Accepted (source, target) ID kinds per link kind. */
  def kinds(k: LinkKind): (IdKind, IdKind) = k match {
    case LinkKind.MentionToResearcher => (IdKind.Mention, IdKind.Researcher)
    case LinkKind.WorkToWork => (IdKind.Work, IdKind.Work)
    case LinkKind.VenueToVenue => (IdKind.Venue, IdKind.Venue)
    case LinkKind.InstitutionToInstitution => (IdKind.Institution, IdKind.Institution)
  }

  private def isInstant(s: String): Boolean =
    s != null && UtcInstant.matches(s) && scala.util.Try(Instant.parse(s)).isSuccess

  given Validator[MatchDecision] = Validator.instance { d =>
    val target = Option(d.targetId).flatten
    val competing = Option(d.competingCandidateIds).getOrElse(Vector.empty)
    val base = schemaVersion(d.schemaVersion, family) ++
      present(d.linkKind, "linkKind") ++
      (if (d.linkKind == null) ok
       else {
         val (sk, tk) = kinds(d.linkKind)
         id(d.sourceRecordId, sk, "sourceRecordId") ++ optId(d.targetId, tk, "targetId") ++
           ids(d.competingCandidateIds, tk, "competingCandidateIds")
       }) ++
      check(
        !target.contains(d.sourceRecordId),
        "targetId",
        ErrorCode.Invariant,
        "a record cannot be linked to itself"
      ) ++
      distinct(d.competingCandidateIds, "competingCandidateIds") ++
      check(
        target.forall(t => !competing.contains(t)),
        "competingCandidateIds",
        ErrorCode.Invariant,
        "must not contain targetId"
      ) ++
      present(d.method, "method") ++
      finiteMap(d.features, "features") ++
      nonBlankAll(d.rulesFired, "rulesFired") ++
      distinct(d.rulesFired, "rulesFired") ++
      optVersionLabel(d.modelVersion, "modelVersion") ++
      optVersionLabel(d.promptVersion, "promptVersion") ++
      (if (d.method == MatchMethod.LlmAdjudication)
         check(
           Option(d.modelVersion).flatten.isDefined && Option(d.promptVersion).flatten.isDefined,
           "modelVersion",
           ErrorCode.Missing,
           "LLM_ADJUDICATION requires modelVersion and promptVersion"
         )
       else ok) ++
      confidence(d.confidence, "confidence") ++
      present(d.decision, "decision") ++
      (d.decision match {
        case MatchOutcome.Accepted | MatchOutcome.Rejected =>
          check(
            target.isDefined,
            "targetId",
            ErrorCode.Missing,
            s"${d.decision.wire} needs a target"
          )
        case MatchOutcome.Conflict =>
          check(
            target.isDefined || competing.nonEmpty,
            "targetId",
            ErrorCode.Missing,
            "CONFLICT needs a target or a competing candidate"
          )
        case _ => ok
      }) ++
      nonEmpty(d.reasonCodes, "reasonCodes") ++
      Option(d.reasonCodes).toVector.flatten.zipWithIndex.flatMap((c, i) =>
        matches(c, ReasonCode, "reason code", s"reasonCodes[$i]")
      ) ++
      check(
        isInstant(d.decidedAt),
        "decidedAt",
        ErrorCode.Invariant,
        "must be an ISO-8601 UTC instant"
      ) ++
      id(d.runId, IdKind.Run, "runId") ++
      versionLabel(d.policyVersion, "policyVersion") ++
      nested(d.provenance, "provenance") ++
      check(
        d.provenance == null || d.provenance.pipelineRunId == d.runId,
        "runId",
        ErrorCode.Invariant,
        "must equal provenance.pipelineRunId"
      ) ++
      id(d.decisionId, IdKind.Decision, "decisionId")
    if (base.nonEmpty) base
    else
      derived(
        d.decisionId,
        StableIds.decisionId(d.linkKind, d.sourceRecordId, target, d.policyVersion, d.runId),
        "decisionId"
      )
  }
  given ReadWriter[MatchDecision] = Codecs.validated(macroRW[MatchDecision])

  def create(
      linkKind: LinkKind,
      sourceRecordId: String,
      targetId: Option[String],
      competingCandidateIds: Vector[String],
      method: MatchMethod,
      features: Map[String, Double],
      rulesFired: Vector[String],
      modelVersion: Option[String],
      promptVersion: Option[String],
      confidence: Double,
      decision: MatchOutcome,
      reasonCodes: Vector[String],
      decidedAt: String,
      runId: String,
      policyVersion: String,
      provenance: Provenance
  ): Validated[MatchDecision] =
    withId(
      StableIds.decisionId(linkKind, sourceRecordId, targetId, policyVersion, runId),
      "decisionId"
    ) { did =>
      MatchDecision(
        family.current,
        did,
        linkKind,
        sourceRecordId,
        targetId,
        competingCandidateIds,
        method,
        features,
        rulesFired,
        modelVersion,
        promptVersion,
        confidence,
        decision,
        reasonCodes,
        decidedAt,
        runId,
        policyVersion,
        provenance
      )
    }
}

/**
 * One piece of evidence that a claim may cite.
 *
 * @param evidenceId
 *   `StableIds.evidenceId(evidenceType, anchorId, sourceVersion, ordinal, contentHash)`
 * @param anchorId
 *   ID of the cited thing; its shape depends on evidenceType: TEXT_CHUNK chunk ID,
 *   RESEARCHER_PROFILE profile ID, WORK_METADATA work ID, COAUTHOR_EDGE coauthor edge ID, METRIC
 *   researcher ID, MATCH_DECISION decision ID, GRAPH_PATH the first path node, COMMUNITY_SUMMARY
 *   any non-blank community ID
 * @param sourceVersion
 *   version of the cited source (dataset snapshot, graph run, or index version)
 * @param contentHash
 *   `StableIds.textHash(text)` for text evidence, `StableIds.pathHash(graphPath)` for paths
 * @param graphPath
 *   ordered node IDs (>= 2) for GRAPH_PATH evidence
 * @param text
 *   bounded excerpt, or None when only `textUri` is stored
 * @param score
 *   normalized retrieval relevance in [0, 1]
 */
@allowUnknownKeys(false)
final case class EvidenceItem(
    schemaVersion: Int,
    evidenceId: String,
    evidenceType: EvidenceType,
    anchorId: String,
    sourceVersion: String,
    ordinal: Option[Int],
    contentHash: String,
    workIds: Vector[String],
    graphPath: Option[Vector[String]],
    text: Option[String],
    textUri: Option[String],
    score: Double,
    provenance: Provenance
)

object EvidenceItem {
  val family: SchemaFamily = SchemaFamily.EvidenceItemV

  private def anchorKind(t: EvidenceType): Option[IdKind] = t match {
    case EvidenceType.TextChunk => Some(IdKind.Chunk)
    case EvidenceType.ResearcherProfile => Some(IdKind.Profile)
    case EvidenceType.WorkMetadata => Some(IdKind.Work)
    case EvidenceType.CoauthorEdge => Some(IdKind.CoauthorEdge)
    case EvidenceType.Metric => Some(IdKind.Researcher)
    case EvidenceType.MatchDecision => Some(IdKind.Decision)
    case EvidenceType.GraphPath | EvidenceType.CommunitySummary => None
  }

  given Validator[EvidenceItem] = Validator.instance { e =>
    val path = Option(e.graphPath).flatten
    val text = Option(e.text).flatten
    val base = schemaVersion(e.schemaVersion, family) ++
      present(e.evidenceType, "evidenceType") ++
      nonBlank(e.anchorId, "anchorId") ++
      Option(e.evidenceType)
        .flatMap(anchorKind)
        .toVector
        .flatMap(k => id(e.anchorId, k, "anchorId")) ++
      nonBlank(e.sourceVersion, "sourceVersion") ++
      present(e.ordinal, "ordinal") ++
      Option(e.ordinal).flatten.toVector.flatMap(o => nonNegative(o.toLong, "ordinal")) ++
      id(e.contentHash, IdKind.ContentHash, "contentHash") ++
      ids(e.workIds, IdKind.Work, "workIds") ++
      distinct(e.workIds, "workIds") ++
      present(e.graphPath, "graphPath") ++
      (if (e.evidenceType == EvidenceType.GraphPath)
         check(
           path.isDefined,
           "graphPath",
           ErrorCode.Missing,
           "GRAPH_PATH evidence needs graphPath"
         )
       else ok) ++
      path.toVector.flatMap { p =>
        check(p.size >= 2, "graphPath", ErrorCode.Invariant, "a path has at least two nodes") ++
          p.zipWithIndex.flatMap((n, i) =>
            check(
              StableIds.nodeTypeOf(n).isDefined,
              s"graphPath[$i]",
              ErrorCode.MalformedId,
              s"'$n' is not a graph node ID"
            )
          ) ++
          check(
            p.headOption.contains(e.anchorId),
            "anchorId",
            ErrorCode.Invariant,
            "must be the first path node"
          ) ++
          check(
            StableIds.pathHash(p) == e.contentHash,
            "contentHash",
            ErrorCode.IdMismatch,
            "must equal pathHash(graphPath)"
          )
      } ++
      present(e.text, "text") ++
      text.toVector.flatMap(t =>
        nonBlank(t, "text") ++
          check(
            path.isDefined || StableIds.textHash(t) == e.contentHash,
            "contentHash",
            ErrorCode.IdMismatch,
            "must equal textHash(text)"
          )
      ) ++
      optNonBlank(e.textUri, "textUri") ++
      (if (e.evidenceType == EvidenceType.TextChunk)
         check(
           text.isDefined || Option(e.textUri).flatten.isDefined,
           "text",
           ErrorCode.Missing,
           "TEXT_CHUNK evidence needs text or textUri"
         )
       else ok) ++
      confidence(e.score, "score") ++
      id(e.evidenceId, IdKind.Evidence, "evidenceId") ++
      nested(e.provenance, "provenance")
    if (base.nonEmpty) base
    else
      derived(
        e.evidenceId,
        StableIds.evidenceId(e.evidenceType, e.anchorId, e.sourceVersion, e.ordinal, e.contentHash),
        "evidenceId"
      )
  }
  given ReadWriter[EvidenceItem] = Codecs.validated(macroRW[EvidenceItem])

  def create(
      evidenceType: EvidenceType,
      anchorId: String,
      sourceVersion: String,
      ordinal: Option[Int],
      contentHash: String,
      workIds: Vector[String],
      graphPath: Option[Vector[String]],
      text: Option[String],
      textUri: Option[String],
      score: Double,
      provenance: Provenance
  ): Validated[EvidenceItem] =
    withId(
      StableIds.evidenceId(evidenceType, anchorId, sourceVersion, ordinal, contentHash),
      "evidenceId"
    ) { eid =>
      EvidenceItem(
        family.current,
        eid,
        evidenceType,
        anchorId,
        sourceVersion,
        ordinal,
        contentHash,
        workIds,
        graphPath,
        text,
        textUri,
        score,
        provenance
      )
    }
}

/**
 * The fused evidence retrieved for one query, in fusion rank order (best first).
 *
 * @param bundleId
 *   `StableIds.bundleId(queryId, fusionPolicyVersion, items.map(_.evidenceId))`
 */
@allowUnknownKeys(false)
final case class EvidenceBundle(
    schemaVersion: Int,
    bundleId: String,
    queryId: String,
    fusionPolicyVersion: String,
    items: Vector[EvidenceItem],
    provenance: Provenance
)

object EvidenceBundle {
  val family: SchemaFamily = SchemaFamily.EvidenceBundleV

  given Validator[EvidenceBundle] = Validator.instance { b =>
    val items = Option(b.items).getOrElse(Vector.empty)
    val base = schemaVersion(b.schemaVersion, family) ++
      id(b.queryId, IdKind.Query, "queryId") ++
      versionLabel(b.fusionPolicyVersion, "fusionPolicyVersion") ++
      eachNested(b.items, "items") ++
      check(
        items.map(i => if (i == null) null else i.evidenceId).distinct.size == items.size,
        "items",
        ErrorCode.Invariant,
        "evidence IDs must be distinct"
      ) ++
      id(b.bundleId, IdKind.Bundle, "bundleId") ++
      nested(b.provenance, "provenance")
    if (base.nonEmpty) base
    else
      derived(
        b.bundleId,
        StableIds.bundleId(b.queryId, b.fusionPolicyVersion, items.map(_.evidenceId)),
        "bundleId"
      )
  }
  given ReadWriter[EvidenceBundle] = Codecs.validated(macroRW[EvidenceBundle])

  def create(
      queryId: String,
      fusionPolicyVersion: String,
      items: Vector[EvidenceItem],
      provenance: Provenance
  ): Validated[EvidenceBundle] =
    withId(
      StableIds
        .bundleId(queryId, fusionPolicyVersion, Option(items).toVector.flatten.map(_.evidenceId)),
      "bundleId"
    ) { bid =>
      EvidenceBundle(family.current, bid, queryId, fusionPolicyVersion, items, provenance)
    }
}

/**
 * Filters of a query. Terms are the caller's strings, resolved to IDs during retrieval;
 * researcherIds are already-resolved IDs.
 */
@allowUnknownKeys(false)
final case class QueryConstraints(
    yearFrom: Option[Int],
    yearTo: Option[Int],
    topicTerms: Vector[String],
    institutionTerms: Vector[String],
    venueTerms: Vector[String],
    researcherIds: Vector[String]
)

object QueryConstraints {
  given Validator[QueryConstraints] = Validator.instance { c =>
    optYear(c.yearFrom, "yearFrom") ++
      optYear(c.yearTo, "yearTo") ++
      ((Option(c.yearFrom).flatten, Option(c.yearTo).flatten) match {
        case (Some(f), Some(t)) =>
          check(f <= t, "yearFrom", ErrorCode.TimeWindow, s"start year $f is after end year $t")
        case _ => ok
      }) ++
      nonBlankAll(c.topicTerms, "topicTerms") ++
      nonBlankAll(c.institutionTerms, "institutionTerms") ++
      nonBlankAll(c.venueTerms, "venueTerms") ++
      ids(c.researcherIds, IdKind.Researcher, "researcherIds") ++
      distinct(c.researcherIds, "researcherIds")
  }
  given ReadWriter[QueryConstraints] = Codecs.validated(macroRW[QueryConstraints])
}

/**
 * The normalized plan of one query. Limits come from the request bounded by configuration; this
 * contract only requires them to be positive.
 *
 * @param plannerVersion
 *   version label of the planning logic or prompt
 */
@allowUnknownKeys(false)
final case class QueryPlan(
    schemaVersion: Int,
    queryId: String,
    question: String,
    operations: Vector[QueryOperation],
    constraints: QueryConstraints,
    rankingMetric: Option[CollaborationMetric],
    graphLimit: Int,
    vectorLimit: Int,
    maxPathDepth: Int,
    plannerVersion: String,
    provenance: Provenance
)

object QueryPlan {
  val family: SchemaFamily = SchemaFamily.QueryPlanV

  given Validator[QueryPlan] = Validator.instance { q =>
    schemaVersion(q.schemaVersion, family) ++
      id(q.queryId, IdKind.Query, "queryId") ++
      nonBlank(q.question, "question") ++
      nonEmpty(q.operations, "operations") ++
      distinct(q.operations, "operations") ++
      nested(q.constraints, "constraints") ++
      present(q.rankingMetric, "rankingMetric") ++
      positive(q.graphLimit.toLong, "graphLimit") ++
      positive(q.vectorLimit.toLong, "vectorLimit") ++
      positive(q.maxPathDepth.toLong, "maxPathDepth") ++
      versionLabel(q.plannerVersion, "plannerVersion") ++
      nested(q.provenance, "provenance")
  }
  given ReadWriter[QueryPlan] = Codecs.validated(macroRW[QueryPlan])
}

/**
 * One verifiable statement of an answer.
 *
 * @param claimId
 *   `StableIds.claimId(queryId, ordinal)`
 * @param ordinal
 *   0-based position of the claim within the answer
 * @param evidenceIds
 *   cited evidence; non-empty for VERIFIED, PARTIALLY_SUPPORTED and CONTRADICTED
 * @param uncertainty
 *   required unless the claim is VERIFIED
 */
@allowUnknownKeys(false)
final case class AnswerClaim(
    schemaVersion: Int,
    claimId: String,
    queryId: String,
    ordinal: Int,
    text: String,
    evidenceIds: Vector[String],
    verificationStatus: VerificationStatus,
    confidence: Option[Double],
    uncertainty: Option[String],
    provenance: Provenance
)

object AnswerClaim {
  val family: SchemaFamily = SchemaFamily.AnswerClaimV

  given Validator[AnswerClaim] = Validator.instance { c =>
    val evidence = Option(c.evidenceIds).getOrElse(Vector.empty)
    val base = schemaVersion(c.schemaVersion, family) ++
      id(c.queryId, IdKind.Query, "queryId") ++
      nonNegative(c.ordinal.toLong, "ordinal") ++
      nonBlank(c.text, "text") ++
      ids(c.evidenceIds, IdKind.Evidence, "evidenceIds") ++
      distinct(c.evidenceIds, "evidenceIds") ++
      present(c.verificationStatus, "verificationStatus") ++
      (if (c.verificationStatus != null && c.verificationStatus.requiresEvidence)
         check(
           evidence.nonEmpty,
           "evidenceIds",
           ErrorCode.Missing,
           s"${c.verificationStatus.wire} claims must cite evidence"
         )
       else ok) ++
      optConfidence(c.confidence, "confidence") ++
      optNonBlank(c.uncertainty, "uncertainty") ++
      (if (c.verificationStatus != null && c.verificationStatus != VerificationStatus.Verified)
         check(
           Option(c.uncertainty).flatten.isDefined,
           "uncertainty",
           ErrorCode.Missing,
           "required unless the claim is VERIFIED"
         )
       else ok) ++
      id(c.claimId, IdKind.Claim, "claimId") ++
      nested(c.provenance, "provenance")
    if (base.nonEmpty) base
    else derived(c.claimId, StableIds.claimId(c.queryId, c.ordinal), "claimId")
  }
  given ReadWriter[AnswerClaim] = Codecs.validated(macroRW[AnswerClaim])

  def create(
      queryId: String,
      ordinal: Int,
      text: String,
      evidenceIds: Vector[String],
      verificationStatus: VerificationStatus,
      confidence: Option[Double],
      uncertainty: Option[String],
      provenance: Provenance
  ): Validated[AnswerClaim] =
    withId(StableIds.claimId(queryId, ordinal), "claimId") { cid =>
      AnswerClaim(
        family.current,
        cid,
        queryId,
        ordinal,
        text,
        evidenceIds,
        verificationStatus,
        confidence,
        uncertainty,
        provenance
      )
    }
}

/**
 * The domain answer to one query (the REST response is composed from it by the services module).
 *
 * @param claims
 *   claims in order; ordinals are exactly 0..n-1 and each claim's queryId is this queryId
 * @param evidenceIds
 *   every evidence ID cited by any claim, plus any other evidence shown; distinct
 * @param uncertainty
 *   overall uncertainty; required when any claim is not VERIFIED
 * @param modelVersions
 *   role (for example `synthesis`) to model version
 * @param promptVersions
 *   prompt name to prompt version
 */
@allowUnknownKeys(false)
final case class AnswerResponse(
    schemaVersion: Int,
    queryId: String,
    summary: String,
    claims: Vector[AnswerClaim],
    evidenceBundleId: String,
    evidenceIds: Vector[String],
    uncertainty: Option[String],
    modelVersions: Map[String, String],
    promptVersions: Map[String, String],
    provenance: Provenance
)

object AnswerResponse {
  val family: SchemaFamily = SchemaFamily.AnswerResponseV

  given Validator[AnswerResponse] = Validator.instance { r =>
    val claims = Option(r.claims).getOrElse(Vector.empty).filter(_ != null)
    val evidence = Option(r.evidenceIds).getOrElse(Vector.empty).toSet
    schemaVersion(r.schemaVersion, family) ++
      id(r.queryId, IdKind.Query, "queryId") ++
      nonBlank(r.summary, "summary") ++
      eachNested(r.claims, "claims") ++
      check(
        claims.forall(_.queryId == r.queryId),
        "claims",
        ErrorCode.Invariant,
        "every claim must belong to this queryId"
      ) ++
      check(
        claims.map(_.ordinal) == claims.indices.toVector,
        "claims",
        ErrorCode.Invariant,
        "claim ordinals must be exactly 0..n-1 in order"
      ) ++
      check(
        claims.flatMap(c => Option(c.evidenceIds).toVector.flatten).forall(evidence.contains),
        "evidenceIds",
        ErrorCode.Invariant,
        "must include every evidence ID cited by a claim"
      ) ++
      id(r.evidenceBundleId, IdKind.Bundle, "evidenceBundleId") ++
      ids(r.evidenceIds, IdKind.Evidence, "evidenceIds") ++
      distinct(r.evidenceIds, "evidenceIds") ++
      optNonBlank(r.uncertainty, "uncertainty") ++
      check(
        claims.forall(_.verificationStatus == VerificationStatus.Verified) ||
          Option(r.uncertainty).flatten.isDefined,
        "uncertainty",
        ErrorCode.Missing,
        "required when any claim is not VERIFIED"
      ) ++
      stringMap(r.modelVersions, "modelVersions") ++
      stringMap(r.promptVersions, "promptVersions") ++
      nested(r.provenance, "provenance")
  }
  given ReadWriter[AnswerResponse] = Codecs.validated(macroRW[AnswerResponse])
}
