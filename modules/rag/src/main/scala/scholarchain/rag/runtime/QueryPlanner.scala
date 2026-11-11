package scholarchain.rag.runtime

import java.util.Locale

import scholarchain.core.ids.{IdKind, StableIds}
import scholarchain.core.json.Codecs
import scholarchain.core.json.Codecs.given
import scholarchain.core.model.{
  CollaborationMetric,
  QueryConstraints,
  QueryOperation,
  QueryPlan,
  ResearcherResolution
}
import scholarchain.core.ports.{
  BridgeRankingMeasure,
  RankingMetrics,
  StructuredCall,
  StructuredOutput
}
import scholarchain.core.ports.LlmPort
import scholarchain.core.validation.{ErrorCode, Validation, Validator}
import scholarchain.core.validation.Rules.*
import upickle.default.{ReadWriter, macroRW}
import upickle.implicits.allowUnknownKeys

/**
 * The planner model's output (schema `query-plan-draft` 1.0.0, `prompts/query-planner/v1`). It
 * holds LABELS from closed enums and terms COPIED from the question; it holds no query text, path,
 * bucket or operation of any store. Unknown keys, missing keys, unknown enum names and wrong types
 * are refused by the strict codec, so a model cannot add a field such as hidden reasoning.
 */
@allowUnknownKeys(false)
final case class PlanDraft(
    operations: Vector[QueryOperation],
    researcherNames: Vector[String],
    communityIds: Vector[String],
    yearFrom: Option[Int],
    yearTo: Option[Int],
    rankingMetric: Option[CollaborationMetric],
    bridgeMeasure: Option[BridgeRankingMeasure],
    topicTerms: Vector[String],
    institutionTerms: Vector[String],
    venueTerms: Vector[String],
    semanticContext: Boolean
)

object PlanDraft {
  val MinYear = 1900
  val MaxYear = 2100
  val MaxTermChars = 100

  private def terms(values: Vector[String], path: String): Errors =
    nonBlankAll(values, path) ++ distinct(values, path) ++
      check(Option(values).forall(_.size <= 3), path, ErrorCode.Invariant, "at most 3 terms") ++
      Option(values).toVector.flatten.zipWithIndex.flatMap((t, i) =>
        check(
          t == null || (t.length <= MaxTermChars && !t.exists(_.isControl)),
          s"$path[$i]",
          ErrorCode.Invariant,
          s"at most $MaxTermChars characters, no control character"
        )
      )

  private def year(y: Option[Int], path: String): Errors =
    present(y, path) ++ Option(y).flatten.toVector.flatMap(v =>
      check(v >= MinYear && v <= MaxYear, path, ErrorCode.NumericRange, s"$v is not a year")
    )

  given Validator[PlanDraft] = Validator.instance { d =>
    present(d.operations, "operations") ++ distinct(d.operations, "operations") ++
      check(
        Option(d.operations).forall(_.size <= 4),
        "operations",
        ErrorCode.Invariant,
        "at most 4 operations"
      ) ++
      present(d.researcherNames, "researcherNames") ++
      distinct(d.researcherNames, "researcherNames") ++
      check(
        Option(d.researcherNames).forall(_.size <= 3),
        "researcherNames",
        ErrorCode.Invariant,
        "at most 3 names"
      ) ++
      Option(d.researcherNames).toVector.flatten.zipWithIndex.flatMap((n, i) =>
        ResearcherResolution.nameTermErrors(n, s"researcherNames[$i]")
      ) ++
      ids(d.communityIds, IdKind.Community, "communityIds") ++ distinct(
        d.communityIds,
        "communityIds"
      ) ++
      year(d.yearFrom, "yearFrom") ++ year(d.yearTo, "yearTo") ++
      present(d.rankingMetric, "rankingMetric") ++ present(d.bridgeMeasure, "bridgeMeasure") ++
      terms(d.topicTerms, "topicTerms") ++ terms(d.institutionTerms, "institutionTerms") ++
      terms(d.venueTerms, "venueTerms")
  }
  given ReadWriter[PlanDraft] = Codecs.validated(macroRW[PlanDraft])
}

/**
 * A validated plan plus the planner's typed details that QueryPlan has no field for.
 *
 * @param names
 *   researcher names copied from the question; untrusted text, used only as data for the directory
 * @param windowId
 *   the window every graph read uses
 * @param comparison
 *   previous and next window of a temporal comparison
 */
final case class PlannedQuery(
    plan: QueryPlan,
    names: Vector[String],
    windowId: String,
    comparison: Option[(String, String)],
    bridgeMeasure: BridgeRankingMeasure,
    communityIds: Vector[String],
    semantic: Boolean
) {
  def has(op: QueryOperation): Boolean = plan.operations.contains(op)
}

/** The planner's result: a plan, or a rejection, with every model attempt for the audit. */
final case class PlanningOutcome(
    planned: Either[String, PlannedQuery],
    call: Option[StructuredCall[PlanDraft]]
)

/**
 * QueryPlannerAgent (spec, Phase 9 item 1). The model classifies; this code decides.
 *
 * WHAT A MODEL CAN AND CANNOT DO. The model returns a [[PlanDraft]]: closed-enum operations, a
 * closed-enum metric and measure, and terms copied from the question. Every term must occur in the
 * question (case- and whitespace-insensitive), so a model cannot introduce a name, an identifier or
 * text the user did not write. The plan's graph reads are then chosen by code from the reviewed
 * allowlist ([[scholarchain.core.ports.GraphQueries.allowedFor]]) with typed parameters; neither
 * the question nor any model output becomes query text, a path, a bucket name or an operation.
 *
 * No universal ranking formula: COAUTHOR_BREADTH ranks by the metric the question asks for, by
 * default DISTINCT_COAUTHOR_COUNT (C_r); "strongest repeated collaboration" is WEIGHTED_DEGREE;
 * MAX_TEAM_SIZE ranks by MAXIMUM_COAUTHORS_ON_ONE_PAPER; bridges use the selected bridge measure.
 */
final class QueryPlannerAgent(llm: LlmPort, config: RuntimeConfig) {
  import QueryPlannerAgent.*

  private val prompt = PromptRegistry.planner
  private val limits = config.limits

  /** The data object of the planner call. The question is the only untrusted field. */
  def requestData(question: String): ujson.Obj = ujson.Obj(
    "question" -> question,
    "allowedOperations" -> ujson.Arr.from(
      QueryOperation.values.toVector.map(o => ujson.Str(o.wire))
    ),
    "rankingMetrics" -> ujson.Arr.from(RankingMetrics.all.map(m => ujson.Str(m.wire))),
    "bridgeMeasures" ->
      ujson.Arr.from(BridgeRankingMeasure.values.toVector.map(m => ujson.Str(m.wire))),
    "defaultWindowId" -> config.defaultWindowId
  )

  def plan(queryId: String, question: String): PlanningOutcome =
    questionErrors(question, limits.maxQuestionChars) match {
      case Some(e) => PlanningOutcome(Left(e), None)
      case None =>
        StructuredOutput.run[PlanDraft](
          llm,
          prompt.record,
          prompt.instructions,
          requestData(question),
          d => contentErrors(question, d)
        ) match {
          case Left(e) => PlanningOutcome(Left(s"planner request refused: $e"), None)
          case Right(call) =>
            call.value match {
              case None =>
                val last = call.attempts.lastOption
                  .flatMap(a => a.rejection.map(_.reason.wire).orElse(a.error.map(_.render)))
                  .getOrElse("no attempt")
                PlanningOutcome(Left(s"no valid plan draft ($last)"), Some(call))
              case Some(d) if d.operations.isEmpty =>
                PlanningOutcome(Left("the question maps to no allowlisted operation"), Some(call))
              case Some(d) => PlanningOutcome(build(queryId, question, d), Some(call))
            }
        }
    }

  /** Call-specific rules a decoded draft must pass; a failure is a retryable CONTENT_VIOLATION. */
  def contentErrors(question: String, d: PlanDraft): Errors = {
    val q = normalize(question)
    def copied(values: Vector[String], path: String): Errors =
      values.zipWithIndex.flatMap((v, i) =>
        check(
          q.contains(normalize(v)),
          s"$path[$i]",
          ErrorCode.Invariant,
          "is not written in the question"
        )
      )
    val names = d.researcherNames.size
    val ops = d.operations
    def needs(op: QueryOperation, ok: Boolean, what: String): Errors =
      check(!ops.contains(op) || ok, "researcherNames", ErrorCode.Invariant, s"${op.wire} $what")
    copied(d.researcherNames, "researcherNames") ++ copied(d.communityIds, "communityIds") ++
      copied(d.topicTerms, "topicTerms") ++ copied(d.institutionTerms, "institutionTerms") ++
      copied(d.venueTerms, "venueTerms") ++
      check(names <= limits.maxNames, "researcherNames", ErrorCode.Invariant, "too many names") ++
      check(ops.size <= limits.maxOperations, "operations", ErrorCode.Invariant, "too many") ++
      needs(QueryOperation.DirectCollaboration, names == 2, "needs exactly two names") ++
      needs(QueryOperation.ShortestPath, names == 2, "needs exactly two names") ++
      needs(QueryOperation.TemporalChange, names == 1, "needs exactly one name") ++
      needs(QueryOperation.CoauthorBreadth, names <= 1, "takes at most one name") ++
      needs(QueryOperation.MaxTeamSize, names <= 1, "takes at most one name") ++
      needs(QueryOperation.Components, names <= 1, "takes at most one name") ++
      needs(QueryOperation.BridgeResearchers, names <= 1, "takes at most one name") ++
      needs(
        QueryOperation.Communities,
        names <= 1 && (names == 1 || d.communityIds.nonEmpty),
        "needs one name or a community ID"
      ) ++
      ((d.yearFrom, d.yearTo) match {
        case (Some(a), Some(b)) =>
          check(a <= b, "yearFrom", ErrorCode.TimeWindow, s"$a is after $b")
        case _ => ok
      }) ++
      check(
        !ops.contains(QueryOperation.TemporalChange) ||
          d.yearFrom.zip(d.yearTo).exists((a, b) => a < b),
        "yearFrom",
        ErrorCode.TimeWindow,
        "TEMPORAL_CHANGE needs two different years"
      ) ++
      d.rankingMetric.toVector.flatMap(m =>
        check(
          metricAllowed(ops, m),
          "rankingMetric",
          ErrorCode.Invariant,
          s"${m.wire} is not a ranking metric of the planned operations"
        )
      )
  }

  private def windowOf(d: PlanDraft): Either[String, String] = {
    val (defStart, defEnd) = config.defaultYears
    val (from, to) = (d.yearFrom, d.yearTo) match {
      case (Some(a), Some(b)) => (a, b)
      case (Some(a), None) => (a, math.max(a, defEnd))
      case (None, Some(b)) => (math.min(defStart, b), b)
      case (None, None) => (defStart, defEnd)
    }
    if (d.yearFrom.isEmpty && d.yearTo.isEmpty) Right(config.defaultWindowId)
    else if (from == to)
      StableIds.windowId(scholarchain.core.model.WindowKind.YearlySnapshot, from, to)
    else StableIds.windowId(scholarchain.core.model.WindowKind.FixedRange, from, to)
  }

  private def build(
      queryId: String,
      question: String,
      d: PlanDraft
  ): Either[String, PlannedQuery] = {
    // A community question about a named researcher finds the researcher's community through the
    // bridge-ranking row, which carries it; no other reviewed query returns a researcher's community.
    val ops0 =
      if (
        d.operations.contains(QueryOperation.Communities) && d.communityIds.isEmpty &&
        !d.operations.contains(QueryOperation.BridgeResearchers)
      ) d.operations :+ QueryOperation.BridgeResearchers
      else d.operations
    // An evidence lookup over exactly two named researchers ("which works support the
    // collaboration of X and Y") needs their coauthorship edge: the reviewed EVIDENCE_LOOKUP
    // allowlist reads works by edge ID only, and only DIRECT_COLLABORATION's allowlist finds the
    // edge of a pair (COAUTHOR_EDGE_BETWEEN). The edge's supporting works and years are then
    // collected by the PathFinder as graph evidence, through the gate.
    val ops =
      if (
        ops0.contains(QueryOperation.EvidenceLookup) && d.researcherNames.size == 2 &&
        !ops0.contains(QueryOperation.DirectCollaboration) &&
        !ops0.contains(QueryOperation.ShortestPath) && ops0.size < limits.maxOperations
      ) ops0 :+ QueryOperation.DirectCollaboration
      else ops0
    val metric = d.rankingMetric.orElse(defaultMetric(ops))
    val comparison =
      if (!ops.contains(QueryOperation.TemporalChange)) Right(None)
      else
        for {
          a <- d.yearFrom.toRight("TEMPORAL_CHANGE needs yearFrom")
          b <- d.yearTo.toRight("TEMPORAL_CHANGE needs yearTo")
          p <- StableIds.windowId(scholarchain.core.model.WindowKind.YearlySnapshot, a, a)
          n <- StableIds.windowId(scholarchain.core.model.WindowKind.YearlySnapshot, b, b)
        } yield Some((p, n))
    // F6: the operation ceiling holds for the final plan, added operations included. A community
    // question about a named researcher NEEDS the bridge read, so a plan that cannot add it within
    // the ceiling is refused (not trimmed: dropping a requested operation would answer another
    // question); the evidence-lookup addition above is made only when it fits.
    val ceiling =
      if (ops.size <= limits.maxOperations) Right(())
      else
        Left(
          s"the plan needs ${ops.size} operations (${ops.map(_.wire).mkString(", ")}), above the " +
            s"ceiling of ${limits.maxOperations}" +
            (if (ops.size > d.operations.size)
               s"; ${QueryOperation.BridgeResearchers.wire} is required to find a named researcher's community"
             else "")
        )
    for {
      _ <- ceiling
      window <- windowOf(d)
      cmp <- comparison
      prov <- RuntimeProvenance.runtime(
        config,
        queryId,
        Vector.empty,
        RuntimeTransformations.Plan,
        RuntimeVersions.Planner
      )
      plan <- Validation
        .validate(
          QueryPlan(
            QueryPlan.family.current,
            queryId,
            question,
            ops,
            QueryConstraints(
              d.yearFrom,
              d.yearTo,
              d.topicTerms,
              d.institutionTerms,
              d.venueTerms,
              Vector.empty
            ),
            metric,
            limits.defaultGraphLimit,
            limits.defaultVectorLimit,
            limits.defaultPathDepth,
            s"${RuntimeVersions.Planner}.p${PromptRegistry.PlannerVersion}",
            prov
          )
        )
        .left
        .map(_.message)
    } yield PlannedQuery(
      plan,
      d.researcherNames,
      window,
      cmp,
      d.bridgeMeasure.getOrElse(config.defaultBridgeMeasure),
      d.communityIds,
      d.semanticContext
    )
  }
}

object QueryPlannerAgent {

  /** Lower case, whitespace collapsed: the form in which a copied term is compared. */
  def normalize(s: String): String =
    Option(s).getOrElse("").toLowerCase(Locale.ROOT).trim.split("\\s+").mkString(" ")

  /** Why a question cannot be planned at all, before any model call. */
  def questionErrors(question: String, maxChars: Int): Option[String] =
    if (question == null || question.trim.isEmpty) Some("the question is blank")
    else if (question.length > maxChars) Some(s"the question exceeds $maxChars characters")
    else if (question.exists(c => c.isControl && c != '\n' && c != '\t'))
      Some("the question contains a control character")
    else None

  val BreadthMetrics: Set[CollaborationMetric] = Set(
    CollaborationMetric.DistinctCoauthorCount,
    CollaborationMetric.WeightedDegree,
    CollaborationMetric.TotalCoauthorOccurrences,
    CollaborationMetric.PublicationCount,
    CollaborationMetric.Coreness,
    CollaborationMetric.AverageCoauthorsPerPaper
  )
  val TeamMetrics: Set[CollaborationMetric] =
    Set(
      CollaborationMetric.MaximumCoauthorsOnOnePaper,
      CollaborationMetric.AverageCoauthorsPerPaper
    )

  def metricAllowed(ops: Vector[QueryOperation], m: CollaborationMetric): Boolean =
    RankingMetrics.isRankable(m) &&
      ((ops.contains(QueryOperation.CoauthorBreadth) && BreadthMetrics.contains(m)) ||
        (ops.contains(QueryOperation.MaxTeamSize) && TeamMetrics.contains(m)) ||
        (ops.contains(QueryOperation.TemporalChange) && BreadthMetrics.contains(m)))

  /** The metric a ranking uses when the question names none: C_r for breadth. */
  def defaultMetric(ops: Vector[QueryOperation]): Option[CollaborationMetric] =
    if (ops.contains(QueryOperation.CoauthorBreadth))
      Some(CollaborationMetric.DistinctCoauthorCount)
    else if (ops.contains(QueryOperation.MaxTeamSize))
      Some(CollaborationMetric.MaximumCoauthorsOnOnePaper)
    else None
}
