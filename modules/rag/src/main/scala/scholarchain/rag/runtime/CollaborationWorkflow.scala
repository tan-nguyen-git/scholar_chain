package scholarchain.rag.runtime

import scala.collection.mutable

import scholarchain.core.ids.IdKind
import scholarchain.core.model.*
import scholarchain.core.ports.LlmPort

/**
 * Everything one query produced. `audit` is always present: every outcome is audited.
 *
 * @param graphCalls
 *   every graph read the gate saw (query name, typed parameters, bounds, outcome)
 */
final case class WorkflowResult(
    queryId: String,
    outcome: QueryOutcome,
    planned: Option[PlannedQuery],
    resolutions: Vector[ResearcherResolution],
    evidence: Option[EvidencePackage],
    semantic: Option[SemanticOutcome],
    draft: Option[DraftAnswer],
    verification: Option[VerificationOutcome],
    answer: Option[AnswerResponse],
    audit: QueryAudit,
    auditWrite: AuditWrite,
    graphCalls: Vector[GraphCallRecord],
    failure: Option[String]
) {

  /** The candidates of every abstained name, for the caller to show (confidence UNCALIBRATED). */
  def abstentions: Vector[ResearcherResolution] = resolutions.filter(_.status.isAbstention)
}

/**
 * The runtime collaboration-analysis workflow (spec, Phase 9): planner, resolver, metrics, paths,
 * communities, semantic context, evidence, synthesis, verification and audit, composed over core
 * ports. This is a library object; the composition root that wires real adapters is the services
 * module (CLAUDE.md), and tests wire hand-written fakes.
 *
 * ABSTENTION. The workflow stops before any graph read when a name is AMBIGUOUS or NOT_FOUND
 * (ABSTAINED_IDENTITY, with every candidate in the result), and before synthesis when the bundle
 * holds no deterministic graph evidence beyond identity (ABSTAINED_EVIDENCE). Semantic context
 * alone never answers. A plan that maps to no allowlisted operation is REJECTED_PLAN. A failed
 * stage is FAILED. An answer with no shown claim that the evidence supports is ABSTAINED_EVIDENCE,
 * with every claim kept in the verification report for the record. So is an answer whose shown
 * claims state no collaboration fact (human decision 11, Phase 11 C3): a query is ANSWERED only
 * when at least one shown sentence is [[RenderedStatement.substantive]] and cites substantive graph
 * evidence ([[EvidencePackage.substantiveGraphIds]]).
 *
 * SHOWN TEXT (human decision 16). The answer's claim texts are rendered from verified statements
 * ([[ClaimRenderer]]); the model's own claim texts are in `draft` and in `verification.records`
 * (the report), never in `answer`.
 */
final class CollaborationWorkflow(
    ports: RuntimePorts,
    config: RuntimeConfig,
    llm: LlmPort,
    clock: RuntimeClock = RuntimeClock.system
) {
  private val planner = new QueryPlannerAgent(llm, config)
  private val resolver = new ResearcherResolverAgent(ports.directory, config)
  private val synthesis = new AnswerSynthesisAgent(llm, config)
  private val support = new FactSupport(config)

  private final class Run(val queryId: String, val question: String) {
    val started: Long = clock.nowMillis()
    val stages: mutable.LinkedHashMap[String, Long] = mutable.LinkedHashMap.empty
    val calls: mutable.ArrayBuffer[LlmCallRecord] = mutable.ArrayBuffer.empty
    val prompts: mutable.LinkedHashMap[String, String] = mutable.LinkedHashMap.empty
    val models: mutable.LinkedHashMap[String, String] = mutable.LinkedHashMap.empty

    def timed[A](role: AgentRole)(f: => A): A = {
      val t0 = clock.nowMillis()
      val a = f
      stages.update(
        role.wire,
        stages.getOrElse(role.wire, 0L) + math.max(clock.nowMillis() - t0, 0L)
      )
      a
    }

    def llmCall(prompt: RegisteredPrompt, records: Vector[LlmCallRecord]): Unit =
      if (records.nonEmpty) {
        calls ++= records
        prompts.update(prompt.record.promptName, prompt.record.promptVersion)
        models.update(prompt.record.role.wire, llm.model.label)
      }
  }

  /**
   * The versions the audit names. `observedGraphPolicyVersions` lists every graph policy a
   * policy-carrying graph row named, used or refused (review finding F5): a value other than the
   * configured `graphPolicyVersion` shows that the store held rows of another policy, which were
   * not used and are reported as gaps. `evidenceOmittedForContextBudget` (Phase 11 C2) is present
   * only when the synthesis left evidence items out of the model's context budget, and is their
   * count; the same count is a gap in the answer's uncertainty.
   */
  private def metricVersions(
      planned: Option[PlannedQuery],
      resolutions: Vector[ResearcherResolution],
      evidence: Option[EvidencePackage],
      observedPolicies: Vector[String],
      omittedForBudget: Int
  ): Map[String, String] = {
    val algorithms = evidence.toVector
      .flatMap(_.facts.values)
      .flatMap(f =>
        f.text(FactKeys.Algorithm).zip(f.text(FactKeys.AlgorithmVersion)).map((a, v) => s"$a@$v")
      )
      .distinct
      .sorted
    Map(
      "graphPolicyVersion" -> config.graphPolicyVersion,
      "identityPolicyVersion" -> config.identityPolicyVersion,
      "plannerVersion" -> RuntimeVersions.Planner,
      "resolverVersion" -> RuntimeVersions.Resolver,
      "graphEvidenceVersion" -> RuntimeVersions.GraphEvidence,
      "fusionPolicyVersion" -> RuntimeVersions.Fusion,
      "synthesisVersion" -> RuntimeVersions.Synthesis,
      "verifierVersion" -> RuntimeVersions.Verifier,
      "acceptedTemplateVersions" -> RuntimeProvenance
        .sortedDistinct(config.acceptedTemplateVersions)
        .mkString(",")
    ) ++
      planned.flatMap(_.plan.rankingMetric).map(m => "rankingMetric" -> m.wire) ++
      planned
        .filter(_.has(QueryOperation.BridgeResearchers))
        .map(p => "bridgeMeasure" -> p.bridgeMeasure.wire) ++
      planned.map(p => "windowId" -> p.windowId) ++
      resolutions.headOption.map(r => "directoryVersion" -> r.directoryVersion) ++
      (if (algorithms.isEmpty) None else Some("communityAlgorithms" -> algorithms.mkString(","))) ++
      (if (omittedForBudget <= 0) None
       else Some(CollaborationWorkflow.OmittedForBudgetKey -> omittedForBudget.toString)) ++
      (if (observedPolicies.isEmpty) None
       else
         Some(
           "observedGraphPolicyVersions" -> RuntimeProvenance
             .sortedDistinct(observedPolicies)
             .mkString(",")
         ))
  }

  /**
   * Runs one question. Left only when the query ID is malformed or the configuration is invalid, or
   * when the audit record itself cannot be built (a contract defect): every other failure is a
   * FAILED outcome with an audit.
   */
  def run(queryId: String, question: String): Either[String, WorkflowResult] =
    if (!IdKind.Query.isValid(queryId)) Left(s"'$queryId' is not a query ID")
    else
      config.validated.flatMap { _ =>
        val r = new Run(queryId, question)
        var planned: Option[PlannedQuery] = None
        var resolutions = Vector.empty[ResearcherResolution]
        var evidence: Option[EvidencePackage] = None
        var semantic: Option[SemanticOutcome] = None
        var draft: Option[DraftAnswer] = None
        var verification: Option[VerificationOutcome] = None
        var answer: Option[AnswerResponse] = None
        var gate: Option[GraphGate] = None
        var observedPolicies = Vector.empty[String]
        var omittedForBudget = 0

        def finish(
            outcome: QueryOutcome,
            failure: Option[String]
        ): Either[String, WorkflowResult] = {
          val auditInput = AuditInput(
            queryId,
            question,
            outcome,
            planned.map(_.plan),
            resolutions,
            evidence,
            verification.map(_.report),
            answer,
            r.calls.toVector,
            r.prompts.toMap,
            r.models.toMap,
            Map.empty,
            r.started,
            0L,
            Map.empty
          )
          // The audit's own stage latency covers assembling the record; persisting it cannot be
          // timed inside the record it writes.
          val auditStart = clock.nowMillis()
          val versions =
            metricVersions(planned, resolutions, evidence, observedPolicies, omittedForBudget)
          val end = clock.nowMillis()
          val stages = r.stages.toMap + (AgentRole.Audit.wire -> math.max(end - auditStart, 0L))
          // F7: the bundle is written first; an audit whose bundle was not persisted is marked
          // incomplete. Human decision 13: the audit body names every source, the object store
          // receives the run-level provenance only (AuditStage.metadataProvenance).
          val bundleWrite = AuditStage.persistBundle(ports, evidence.map(_.bundle))
          for {
            built <- AuditStage.buildWith(
              config,
              auditInput.copy(
                metricVersions = versions,
                completedMillis = end,
                stageLatencyMillis = stages
              ),
              bundleWrite.persisted
            )
          } yield {
            val (audit, sources) = built
            // Phase 10: the evidence index follows the bundle (only a persisted bundle is
            // indexed) and precedes the audit record; a failed entry leaves the audit incomplete.
            val indexWrite = AuditStage.persistIndex(
              config,
              ports,
              evidence.map(_.bundle),
              bundleWrite,
              audit.completedAt
            )
            val written =
              AuditStage.persistRecord(
                config,
                ports,
                audit,
                question,
                bundleWrite,
                sources.problems,
                indexWrite
              )
            WorkflowResult(
              queryId,
              outcome,
              planned,
              resolutions,
              evidence,
              semantic,
              draft,
              verification,
              answer,
              audit,
              written,
              gate.fold(Vector.empty[GraphCallRecord])(_.calls),
              failure
            )
          }
        }

        val planning = r.timed(AgentRole.QueryPlanner)(planner.plan(queryId, question))
        planning.call.foreach(c =>
          r.llmCall(PromptRegistry.planner, c.callRecords(PromptRegistry.planner.record, llm.model))
        )
        planning.planned match {
          case Left(reason) => finish(QueryOutcome.RejectedPlan, Some(reason))
          case Right(pq0) =>
            planned = Some(pq0)
            r.timed(AgentRole.ResearcherResolver)(resolver.resolve(queryId, pq0.names)) match {
              case Left(e) => finish(QueryOutcome.Failed, Some(e))
              case Right(ro) =>
                resolutions = ro.resolutions
                val plan = pq0.plan
                  .copy(constraints = pq0.plan.constraints.copy(researcherIds = ro.resolvedIds))
                val pq = pq0.copy(plan = plan)
                planned = Some(pq)
                if (!ro.allResolved)
                  finish(
                    QueryOutcome.AbstainedIdentity,
                    Some(
                      ro.abstained
                        .map(a =>
                          s"name ${a.ordinal + 1}: ${a.status.wire} (${a.candidates.size} candidate(s) above the floor)"
                        )
                        .mkString("; ")
                    )
                  )
                else {
                  val researchers = ro.resolutions.flatMap(_.resolvedResearcherId)
                  val g = new GraphGate(ports.graph, plan.operations, config.limits, clock)
                  gate = Some(g)
                  val metrics = r.timed(AgentRole.CollaborationMetrics)(
                    new CollaborationMetricsAgent(g, config).collect(pq, researchers.distinct)
                  )
                  val paths = r.timed(AgentRole.PathFinder)(
                    new PathFinderAgent(g, config).collect(pq, researchers)
                  )
                  val communities = r.timed(AgentRole.CommunityAnalyst)(
                    new CommunityAnalystAgent(g, config).collect(pq, researchers.distinct)
                  )
                  val sem = r.timed(AgentRole.SemanticContext)(
                    (ports.vectors, ports.embedder, ports.texts) match {
                      case (Some(v), Some(e), Some(t)) =>
                        new SemanticContextAgent(v, e, t, config)
                          .retrieve(queryId, pq, researchers.distinct)
                      case _ if pq.semantic =>
                        SemanticOutcome.gap(
                          "semantic retrieval is not configured; no descriptive context"
                        )
                      case _ =>
                        SemanticOutcome(Vector.empty, None, Vector.empty, Map.empty, Vector.empty)
                    }
                  )
                  semantic = Some(sem)
                  val graph = metrics ++ paths ++ communities
                  observedPolicies = graph.observedGraphPolicies
                  val identity = ro.resolvedCandidates.map((res, c) => support.identity(res, c))
                  r.timed(AgentRole.EvidenceBuilder)(
                    EvidenceBuilderAgent
                      .build(config, queryId, identity ++ graph.facts, sem, graph.gaps)
                  ) match {
                    case Left(e) => finish(QueryOutcome.Failed, Some(s"evidence: $e"))
                    case Right(ev0) =>
                      evidence = Some(ev0)
                      if (ev0.substantiveGraphIds.isEmpty)
                        finish(
                          QueryOutcome.AbstainedEvidence,
                          Some(
                            "no deterministic graph evidence answers the question" +
                              (if (ev0.gaps.isEmpty) "" else s": ${ev0.gaps.mkString("; ")}")
                          )
                        )
                      else {
                        val syn = r.timed(AgentRole.AnswerSynthesis)(
                          synthesis.synthesize(pq, ev0, ro.resolutions)
                        )
                        syn.call.foreach(c =>
                          r.llmCall(
                            PromptRegistry.synthesis,
                            c.callRecords(PromptRegistry.synthesis.record, llm.model)
                          )
                        )
                        // Phase 11 C2: evidence left out of the model's context budget is a
                        // reported gap, so the answer's uncertainty says so (a count, no
                        // content) and the audit names it (metricVersions). The bundle is
                        // unchanged: every item stays citable and persisted.
                        val ev = AnswerSynthesisAgent.withBudgetGap(ev0, syn.omittedEvidence)
                        evidence = Some(ev)
                        omittedForBudget = syn.omittedEvidence
                        syn.draft match {
                          case None => finish(QueryOutcome.Failed, syn.failure)
                          case Some(d) =>
                            draft = Some(d)
                            r.timed(AgentRole.ClaimVerification)(
                              ClaimVerificationAgent.verify(config, queryId, ev.bundle, d)
                            ) match {
                              case Left(e) => finish(QueryOutcome.Failed, Some(s"verification: $e"))
                              case Right(vo) =>
                                verification = Some(vo)
                                AnswerComposer.compose(
                                  config,
                                  pq,
                                  ev,
                                  vo,
                                  r.models.toMap.map((k, v) => k.toLowerCase -> v),
                                  r.prompts.toMap
                                ) match {
                                  case Left(e) => finish(QueryOutcome.Failed, Some(s"answer: $e"))
                                  case Right(a)
                                      if VerificationReport.againstAnswer(vo.report, a).nonEmpty =>
                                    // The persisted report must describe exactly what is shown
                                    // (VerificationReport version 2); a mismatch is a defect,
                                    // and no answer is returned.
                                    finish(
                                      QueryOutcome.Failed,
                                      Some(
                                        "answer: the answer disagrees with its verification " +
                                          "report: " + VerificationReport
                                            .againstAnswer(vo.report, a)
                                            .map(_.render)
                                            .mkString("; ")
                                      )
                                    )
                                  case Right(a) =>
                                    answer = Some(a)
                                    // Answered only when a claim is SHOWN: rendered from
                                    // statements that passed (EVIDENCE_EXISTS alone is none,
                                    // human decision 11; a removed claim is not shown, human
                                    // decision 10; the shown text is rendered, decision 16).
                                    // Phase 11 C3 (decision 11): a shown claim counts only when
                                    // one of its shown sentences states a collaboration fact
                                    // cited from substantive graph evidence; identity,
                                    // time-window and identity-key sentences alone do not.
                                    val substantive = ev.substantiveGraphIds.toSet
                                    val supported = vo.reviews.exists(rv =>
                                      rv.shownSubstantive &&
                                        rv.shownEvidenceIds.exists(substantive.contains)
                                    )
                                    if (supported) finish(QueryOutcome.Answered, None)
                                    else if (vo.reviews.exists(_.shown))
                                      finish(
                                        QueryOutcome.AbstainedEvidence,
                                        Some(
                                          "no shown claim states a collaboration fact; " +
                                            "identity or time-window statements alone do not " +
                                            "answer the question"
                                        )
                                      )
                                    else
                                      finish(
                                        QueryOutcome.AbstainedEvidence,
                                        Some("no drafted claim is supported by the evidence")
                                      )
                                }
                            }
                        }
                      }
                  }
                }
            }
        }
      }
}

object CollaborationWorkflow {

  /**
   * The audit's `metricVersions` key that records how many evidence items the synthesis left out of
   * the model's context budget (Phase 11 C2); absent when none was left out.
   */
  val OmittedForBudgetKey: String = "evidenceOmittedForContextBudget"
}
