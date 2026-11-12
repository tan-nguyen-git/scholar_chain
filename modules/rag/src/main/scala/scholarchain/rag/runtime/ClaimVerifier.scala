package scholarchain.rag.runtime

import scholarchain.core.ids.StableIds
import scholarchain.core.model.*
import scholarchain.core.validation.Validation

/**
 * The verification of one drafted claim: the model's draft (kept for the audit and the report
 * only), the core verification record, the statements that passed, and the sentences rendered from
 * them ([[ClaimRenderer]]). Only `rendered` can reach a user (human decision 16).
 *
 * WHAT WAS SHOWN IS PERSISTED (VerificationReport version 2, Phase 10, review findings L3 and N1).
 * `intended` is the action the STATUS allows before the claim text limit: KEPT for VERIFIED,
 * WEAKENED (or REMOVED, with nothing to render) for PARTIALLY_SUPPORTED, REMOVED otherwise. The
 * claim text limit then decides what the answer actually shows ([[ClaimVerificationAgent.settle]]),
 * and THAT is `verification.action`: a VERIFIED claim shown whole is KEPT, one shown only as some
 * of its whole sentences is WEAKENED, and one with no sentence that fits is REMOVED. For a shown
 * claim `verification.shownTextHash` is the hash of [[shownText]] (the rendered text, not the
 * model's; `claimTextHash` stays the hash of the model's draft) and `verification.shownOrdinal` its
 * answer ordinal, dense over the shown claims in draft order.
 *
 * @param intended
 *   the action the status allows before the claim text limit (see above)
 */
final case class ClaimReview(
    draft: DraftClaim,
    verification: ClaimVerification,
    passed: Vector[ClaimAssertion],
    rendered: Vector[RenderedStatement],
    intended: ClaimAction
) {
  def failedDetails: Vector[String] =
    verification.checks
      .filter(_.outcome != CheckOutcome.Passed)
      .map(c => s"${c.kind.wire} ${c.outcome.wire}: ${c.detail}")

  private def showable: Boolean =
    intended == ClaimAction.Kept || intended == ClaimAction.Weakened

  /**
   * The rendered sentences split by the claim text limit ([[ClaimRenderer.fit]]): only whole
   * sentences are shown (review #3, B1).
   */
  lazy val fitted: FittedClaim = ClaimRenderer.fit(rendered)

  /**
   * True when the claim is shown: its persisted action is KEPT or WEAKENED. A settled review
   * ([[ClaimVerificationAgent.settle]]) is shown exactly when its status allows showing it and at
   * least one whole rendered sentence fits the claim text limit.
   */
  def shown: Boolean = verification.action.shown

  /**
   * True when the claim is shown and at least one of its SHOWN sentences states a collaboration
   * fact ([[RenderedStatement.substantive]], human decision 11, Phase 11 C3). A claim shown only as
   * identity, time-window or identity-key sentences is shown but not substantive.
   */
  def shownSubstantive: Boolean = shown && fitted.shown.exists(_.substantive)

  /**
   * How many statements that passed are not shown because their sentences do not fit the claim text
   * limit; 0 for a claim whose status does not allow showing it.
   */
  def notShownForLength: Int = if (showable) fitted.notShownStatements else 0

  /**
   * True for a claim whose status allows showing it but none of whose rendered sentences fits the
   * claim text limit: it is REMOVED from the answer and kept in the report.
   */
  def removedForLength: Boolean = showable && rendered.nonEmpty && fitted.shown.isEmpty

  /**
   * What the answer did with the claim: the persisted `verification.action` (since Phase 10 the
   * report records the shown action, so this no longer differs from it).
   */
  def shownAction: ClaimAction = verification.action

  /**
   * The text a user sees: the whole sentences rendered from the passed statements that fit the
   * claim text limit; None when the claim is not shown. Its hash is `verification.shownTextHash`.
   */
  def shownText: Option[String] = if (shown) Some(ClaimRenderer.join(fitted.shown)) else None

  /**
   * Every sentence rendered from the passed statements, before the claim text limit: report and
   * in-memory audit only. Equal to [[shownText]] when nothing is held back for length.
   */
  def fullRendering: Option[String] =
    if (rendered.nonEmpty) Some(ClaimRenderer.join(rendered)) else None

  /**
   * The evidence of the shown text: the items of its shown statements and of the names they write;
   * a sentence that is not shown adds no evidence ID.
   */
  def shownEvidenceIds: Vector[String] =
    if (shown) fitted.shown.flatMap(_.evidenceIds).distinct else Vector.empty

  /** The model's own claim text: audit and verification report only, never shown. */
  def modelText: String = draft.text
}

/**
 * One line of the verification report as a reviewer reads it: what the MODEL wrote (audit only)
 * next to what the user was SHOWN (rendered from verified statements), with the status and action.
 * `fullRendering` is every sentence rendered from the passed statements, before the claim text
 * limit; `action` is the persisted action, which since VerificationReport version 2 is what the
 * answer did with the claim (WEAKENED when sentences were held back for length, also for a VERIFIED
 * claim); `shownAction` equals it and is kept for readers of the Phase 9 shape; `notShownForLength`
 * counts the statements held back.
 */
final case class ClaimRecord(
    claimId: String,
    ordinal: Int,
    modelText: String,
    modelTextHash: String,
    shownText: Option[String],
    status: VerificationStatus,
    action: ClaimAction,
    fullRendering: Option[String] = None,
    shownAction: ClaimAction = ClaimAction.Removed,
    notShownForLength: Int = 0
)

/** The report and the per-claim reviews the composer needs. */
final case class VerificationOutcome(report: VerificationReport, reviews: Vector[ClaimReview]) {

  /**
   * The model's original text of every claim beside the text shown for it (human decision 16): the
   * model's text is kept here and in the report (as `claimTextHash`) only.
   */
  def records: Vector[ClaimRecord] =
    reviews.map(r =>
      ClaimRecord(
        r.verification.claimId,
        r.verification.ordinal,
        r.modelText,
        r.verification.claimTextHash,
        r.shownText,
        r.verification.status,
        r.verification.action,
        r.fullRendering,
        r.shownAction,
        r.notShownForLength
      )
    )
}

/**
 * ClaimVerificationAgent (spec, Phase 9 item 9). DETERMINISTIC: no model is called. Each drafted
 * claim is checked against the evidence bundle only, so a persisted bundle and draft can be
 * re-verified later with the same result.
 *
 * HUMAN DECISION 16: THE MODEL'S TEXT IS NEVER SHOWN. The text a user sees is rendered by
 * [[ClaimRenderer]] from the claim's statements that PASSED, one fixed template per statement kind,
 * with every name, ID, number, window and work read from the evidence. The model's claim text is
 * not parsed, classified or shown: it is kept in the draft, the [[VerificationOutcome.records]] and
 * (as its hash) in the verification report, for reviewers. A wording trick in the text
 * (underscores, `#`-words, zero-width or spaced letters, non-ASCII digits, `12k`, a name next to
 * another researcher's value) therefore changes nothing a user reads. There is no word list.
 *
 * RULES, for every claim:
 *   1. EVIDENCE_EXISTS for every cited ID: passed when the bundle holds it. A claim citing nothing
 *      gets a failed check with no ID.
 *   2. Every statement must rely on a cited ID that is in the bundle, and that item must be
 *      DETERMINISTIC GRAPH OR IDENTITY evidence ([[GraphFact.fromItem]]). Semantic context never
 *      supports an identity, a number, a path hop, a community or a bridge score.
 *   3. The statement is compared with the item's fact, by kind ([[compare]]). A stated subject must
 *      be an ID the fact holds (the fact's researcher for a researcher value, the fact's own
 *      community or component, or that group's researcher, for a group value); a statement whose
 *      subject is another researcher or group fails. An identity statement carries a researcher ID
 *      and at most the resolved name: a field, value, object or window on it fails. Each kind
 *      accepts only the fields its templates render. Numbers compare within the relative
 *      [[Tolerance]]. A stated window is also checked. Equal: PASSED; a different value for the
 *      same subject: CONFLICTED; no basis: FAILED.
 *   4. A statement that passed is RENDERED ([[ClaimRenderer.render]]); one with no fixed template
 *      fails instead. The rendered sentence names the researcher or group THE FACT names, so a
 *      value is always shown under its own researcher or group, whatever the model wrote.
 *   5. A claim with no statement makes no checkable statement and cannot be VERIFIED.
 *
 * The status follows from the checks ([[ClaimVerification.expectedStatus]]; EVIDENCE_EXISTS alone
 * is no support, human decision 11), and the intended action from the status: VERIFIED is KEPT and
 * shown as the sentences of all its statements; PARTIALLY_SUPPORTED is WEAKENED and shown as the
 * sentences of the statements that passed, or REMOVED when none did; CONTRADICTED (the spec's
 * CONFLICTING), UNSUPPORTED and NOT_CHECKED claims are REMOVED and kept in the report only (human
 * decision 10; with nothing to render, no claim is LABELLED any more).
 *
 * The PERSISTED action is the one the answer applies after the claim text limit ([[settle]]): a
 * claim shown as only some of its whole sentences is WEAKENED, also when VERIFIED, and a claim with
 * no sentence that fits is REMOVED. Each shown claim records the hash of its rendered text and its
 * answer ordinal, 0..k-1 over the shown claims in draft order (VerificationReport version 2).
 */
object ClaimVerificationAgent {

  /**
   * RELATIVE tolerance of a numeric comparison: a stated value `s` equals the evidence value `e`
   * when `|s - e| <= 5e-5 * max(1, |e|)`, so four decimal places are enough below 1 and a large
   * value must be copied to five significant digits. The answer-synthesis prompt (1.1.0, rule 3)
   * states the same rule (review finding F4).
   */
  val Tolerance = 5e-5

  def same(a: Double, b: Double): Boolean =
    math.abs(a - b) <= Tolerance * math.max(1.0, math.abs(b))

  private type Outcome = (CheckOutcome, String)
  private def pass(d: String): Outcome = (CheckOutcome.Passed, d)
  private def fail(d: String): Outcome = (CheckOutcome.Failed, d)
  private def conflict(d: String): Outcome = (CheckOutcome.Conflicted, d)

  private def fmt(v: Double): String = ClaimRenderer.fmt(v)

  private def compareNumber(stated: Option[Double], found: Option[Double], what: String): Outcome =
    (stated, found) match {
      case (None, _) => fail(s"$what: the assertion states no value")
      case (_, None) => fail(s"$what: the evidence holds no such value")
      case (Some(s), Some(f)) if same(s, f) => pass(s"$what: stated ${fmt(s)}, evidence ${fmt(f)}")
      case (Some(s), Some(f)) => conflict(s"$what: stated ${fmt(s)}, evidence ${fmt(f)}")
    }

  private def norm(s: String): String = QueryPlannerAgent.normalize(s)

  private def subjectIs(a: ClaimAssertion, id: Option[String]): Boolean =
    a.subjectId.isEmpty || a.subjectId == id

  private def windowsOf(f: GraphFact): Vector[String] =
    f.windowId.toVector ++ f.id(FactKeys.PreviousWindow) ++ f.id(FactKeys.NextWindow)

  private val BridgeMeasures: Set[String] =
    scholarchain.core.ports.BridgeRankingMeasure.values.map(_.wire).toSet

  /** Compares one assertion with one fact. */
  def compare(a: ClaimAssertion, f: GraphFact): Outcome = {
    val researcher = f.id(FactKeys.Researcher)
    a.kind match {
      case ClaimCheckKind.ResearcherIdentity =>
        if (f.fact != FactKind.ResearcherIdentity) fail("the evidence is not an identity record")
        else if (a.subjectId.isEmpty) fail("the assertion names no researcher ID")
        else if (a.subjectId != researcher)
          conflict(s"the name resolved to ${researcher.getOrElse("?")}")
        else if (
          a.field.isDefined || a.value.isDefined || a.objectId.isDefined || a.windowId.isDefined
        )
          // HIGH-1: an identity statement says who, not what; it carries no free field or value.
          fail("an identity statement carries only a researcher ID and a name")
        else
          a.text match {
            case Some(t)
                if !Vector(f.text(FactKeys.DisplayName), f.text(FactKeys.MatchedVariant)).flatten
                  .exists(n => norm(n) == norm(t)) =>
              conflict("the stated name is not the resolved researcher's name")
            case _ => pass("identity matches the resolved researcher")
          }

      case ClaimCheckKind.CoauthorCount =>
        if (
          f.fact != FactKind.MetricValue || !f
            .text(FactKeys.Metric)
            .contains(CollaborationMetric.DistinctCoauthorCount.wire)
        )
          fail("the evidence is not a stored DISTINCT_COAUTHOR_COUNT")
        else if (!subjectIs(a, researcher)) fail("the evidence is about another researcher")
        else if (
          a.field
            .exists(x => x != CollaborationMetric.DistinctCoauthorCount.wire && x != FactKeys.Value)
        )
          fail("a coauthor count states DISTINCT_COAUTHOR_COUNT only")
        else compareNumber(a.value, f.number(FactKeys.Value), "DISTINCT_COAUTHOR_COUNT")

      case ClaimCheckKind.TeamSize =>
        val metric = f.text(FactKeys.Metric)
        val teamMetrics = Set(
          CollaborationMetric.MaximumCoauthorsOnOnePaper.wire,
          CollaborationMetric.AverageCoauthorsPerPaper.wire
        )
        if (f.fact != FactKind.MetricValue || !metric.exists(teamMetrics.contains))
          fail("the evidence is not a stored team-size metric")
        else if (!subjectIs(a, researcher)) fail("the evidence is about another researcher")
        else
          a.field match {
            case Some("largestTeamSize")
                if metric.contains(CollaborationMetric.MaximumCoauthorsOnOnePaper.wire) =>
              compareNumber(a.value, f.number(FactKeys.Value).map(_ + 1.0), "largest team size")
            case Some(other) if other != FactKeys.Value && !metric.contains(other) =>
              fail(s"the evidence holds ${metric.getOrElse("?")}, not $other")
            case _ =>
              compareNumber(a.value, f.number(FactKeys.Value), metric.getOrElse("team size"))
          }

      case ClaimCheckKind.PathHop =>
        if (a.field.isDefined || a.value.isDefined)
          fail("a path hop states two researchers, not a field or value")
        else
          (a.subjectId, a.objectId) match {
            case (Some(x), Some(y)) =>
              val pair = Set(x, y)
              val factPair = Set(researcher, f.id(FactKeys.ResearcherB)).flatten
              f.fact match {
                case FactKind.Path =>
                  val nodes = f.list(FactKeys.Nodes)
                  val hops = nodes.zip(nodes.drop(1)).map((p, q) => Set(p, q))
                  if (hops.contains(pair)) pass("consecutive nodes of the path")
                  else conflict("the two researchers are not consecutive on the path")
                case FactKind.PathHop | FactKind.DirectTie =>
                  if (factPair == pair) pass("the edge joins the two researchers")
                  else fail("the evidence is about another pair")
                case FactKind.NoPath | FactKind.NoDirectTie =>
                  if (factPair == pair) conflict("the evidence records no such connection")
                  else fail("the evidence is about another pair")
                case _ => fail("the evidence is not a path or an edge")
              }
            case _ => fail("a path hop needs a subject and an object")
          }

      case ClaimCheckKind.Community =>
        a.field match {
          case None =>
            if (a.value.isDefined) fail("a membership statement states no value")
            else
              (a.subjectId, a.objectId) match {
                case (Some(r), Some(c)) =>
                  f.fact match {
                    case FactKind.BridgeValue if researcher.contains(r) =>
                      if (f.id(FactKeys.Community).contains(c))
                        pass("the researcher's stored community")
                      else conflict("the researcher's stored community is another one")
                    case FactKind.ComponentMembership if researcher.contains(r) =>
                      if (f.id(FactKeys.Component).contains(c))
                        pass("the researcher's stored component")
                      else conflict("the researcher's stored component is another one")
                    case FactKind.CommunityMembers if f.id(FactKeys.Community).contains(c) =>
                      if (f.list(FactKeys.Members).contains(r)) pass("listed among the members")
                      else if (f.number("truncated").contains(0.0))
                        conflict("not among the complete member list")
                      else fail("not among the bounded member list")
                    case _ => fail("the evidence states no membership of this researcher")
                  }
                case _ => fail("a membership statement needs a researcher and a community")
              }
          case Some(field) =>
            val communities = Set(f.id(FactKeys.Community), f.id(FactKeys.Component)).flatten
            val isCommunityFact = Set(
              FactKind.CommunitySummary,
              FactKind.CommunityTie,
              FactKind.CommunityMembers,
              FactKind.ComponentMembership,
              FactKind.ComponentWindowSummary
            ).contains(f.fact)
            if (!isCommunityFact) fail("the evidence is not a community or component record")
            // HIGH-2: a group value is the value of the fact's OWN group; its subject is that group
            // or the researcher whose group it is (a component membership).
            else if (a.subjectId.exists(s => !communities.contains(s) && !researcher.contains(s)))
              fail("the evidence is about another community")
            else if (a.objectId.exists(o => !f.ids.values.toSet.contains(o)))
              fail("the evidence is about another pair of communities")
            else compareNumber(a.value, f.number(field), field)
        }

      case ClaimCheckKind.BridgeScore =>
        if (f.fact != FactKind.BridgeValue) fail("the evidence is not a stored bridge measure")
        else if (!subjectIs(a, researcher)) fail("the evidence is about another researcher")
        else {
          val measure = f.text(FactKeys.Measure)
          a.field match {
            case None | Some(FactKeys.Value) =>
              compareNumber(a.value, f.number(FactKeys.Value), measure.getOrElse("bridge"))
            case Some(m) if measure.contains(m) =>
              compareNumber(a.value, f.number(FactKeys.Value), m)
            case Some(m) if BridgeMeasures.contains(m) =>
              fail(s"the evidence holds ${measure.getOrElse("?")}, not $m")
            case Some(other) => compareNumber(a.value, f.number(other), other)
          }
        }

      case ClaimCheckKind.TimeWindow =>
        if (a.field.isDefined || a.value.isDefined)
          fail("a window statement states a window, not a field or value")
        else if (a.subjectId.exists(s => !f.ids.values.toSet.contains(s)))
          fail("the evidence is about another subject")
        else
          a.windowId match {
            case None => fail("the assertion states no window")
            case Some(w) =>
              val ws = windowsOf(f)
              if (ws.isEmpty) fail("the evidence holds no window")
              else if (ws.contains(w)) pass(s"window $w")
              else conflict(s"the evidence holds window ${ws.mkString(" and ")}, not $w")
          }

      case ClaimCheckKind.NumericValue =>
        a.field match {
          case None => fail("a numeric statement needs a field")
          case Some(field) =>
            val ids = f.ids.values.toSet ++ f.windowId
            if (a.subjectId.exists(s => !ids.contains(s)))
              fail("the evidence is about another subject")
            else {
              val found =
                f.number(field)
                  .orElse(
                    if (
                      f.text(FactKeys.Metric)
                        .contains(field) || f.text(FactKeys.Measure).contains(field)
                    )
                      f.number(FactKeys.Value)
                    else None
                  )
              compareNumber(a.value, found, field)
            }
        }

      case ClaimCheckKind.PublicationTitle =>
        fail("titles are supported only by WORK_METADATA evidence, which this bundle does not hold")

      case ClaimCheckKind.EvidenceExists => fail("EVIDENCE_EXISTS is not an assertion kind")
    }
  }

  /** The window check of a statement that states a window next to another kind. */
  private def windowCheck(a: ClaimAssertion, f: GraphFact): Vector[ClaimCheck] =
    a.windowId match {
      case Some(w) if a.kind != ClaimCheckKind.TimeWindow =>
        val ws = windowsOf(f)
        val (o, d) =
          if (ws.isEmpty) fail("the evidence holds no window")
          else if (ws.contains(w)) pass(s"window $w")
          else conflict(s"the evidence holds window ${ws.mkString(" and ")}, not $w")
        Vector(
          ClaimCheck(
            ClaimCheckKind.TimeWindow,
            o,
            Some(a.evidenceId),
            s"stated $w: $d".take(ClaimCheck.MaxDetailLength)
          )
        )
      case _ => Vector.empty
    }

  /** One statement's checks, and its rendered sentence when every check passed and it renders. */
  private final case class Checked(
      assertion: ClaimAssertion,
      checks: Vector[ClaimCheck],
      rendered: Option[RenderedStatement]
  )

  /**
   * The action the answer applies to a claim whose status allows `intended`, after the claim text
   * limit: REMOVED when the status does not allow showing it or no whole sentence fits, WEAKENED
   * when some sentences are held back for length (also for a VERIFIED claim), otherwise `intended`.
   */
  def shownActionOf(intended: ClaimAction, fitted: FittedClaim): ClaimAction =
    if (intended != ClaimAction.Kept && intended != ClaimAction.Weakened) ClaimAction.Removed
    else if (fitted.shown.isEmpty) ClaimAction.Removed
    else if (fitted.notShown.nonEmpty) ClaimAction.Weakened
    else intended

  /**
   * Records in the review's verification what the answer shows (VerificationReport version 2): the
   * action after the claim text limit ([[shownActionOf]]), and for a shown claim the hash of its
   * RENDERED shown text ([[ClaimReview.shownText]]) and the answer ordinal `nextShownOrdinal`. The
   * status, checks and the model-text hash are unchanged. A REMOVED claim takes no ordinal.
   */
  def settle(review: ClaimReview, nextShownOrdinal: Int): Either[String, ClaimReview] = {
    val v = review.verification
    val action = shownActionOf(review.intended, review.fitted)
    val text =
      if (action.shown) Some(ClaimRenderer.join(review.fitted.shown)) else None
    ClaimVerification
      .create(
        v.claimId,
        v.ordinal,
        review.draft.text,
        v.citedEvidenceIds,
        v.missingEvidenceIds,
        v.checks,
        action,
        text,
        if (action.shown) Some(nextShownOrdinal) else None
      )
      .left
      .map(_.message)
      .map(settled => review.copy(verification = settled))
  }

  /**
   * Verifies one claim, renders the statements that passed and settles what is shown ([[settle]]):
   * a shown claim gets the answer ordinal `nextShownOrdinal`.
   */
  def review(
      queryId: String,
      ordinal: Int,
      claim: DraftClaim,
      bundle: EvidenceBundle,
      nextShownOrdinal: Int
  ): Either[String, ClaimReview] =
    assess(queryId, ordinal, claim, bundle).flatMap(settle(_, nextShownOrdinal))

  /**
   * Verifies one claim and renders the statements that passed. The verification it returns is
   * provisional: REMOVED, with nothing shown, until [[settle]] records what the answer shows.
   */
  private def assess(
      queryId: String,
      ordinal: Int,
      claim: DraftClaim,
      bundle: EvidenceBundle
  ): Either[String, ClaimReview] = {
    val present = bundle.items.map(i => i.evidenceId -> i).toMap
    val names = BundleNames.of(bundle)
    val cited = claim.evidenceIds.distinct
    val firstCited = cited.find(present.contains)
    val existence =
      if (cited.isEmpty)
        Vector(
          ClaimCheck(
            ClaimCheckKind.EvidenceExists,
            CheckOutcome.Failed,
            None,
            "the claim cites no evidence"
          )
        )
      else
        cited.map(id =>
          if (present.contains(id))
            ClaimCheck(
              ClaimCheckKind.EvidenceExists,
              CheckOutcome.Passed,
              Some(id),
              "in the bundle"
            )
          else
            ClaimCheck(
              ClaimCheckKind.EvidenceExists,
              CheckOutcome.Failed,
              Some(id),
              "not in the bundle"
            )
        )
    val checked: Vector[Checked] = claim.assertions.map { a =>
      if (!cited.contains(a.evidenceId))
        Checked(
          a,
          Vector(
            ClaimCheck(
              ClaimCheckKind.EvidenceExists,
              CheckOutcome.Failed,
              None,
              s"a ${a.kind.wire} statement relies on evidence the claim does not cite"
            )
          ),
          None
        )
      else
        present.get(a.evidenceId) match {
          case None =>
            // Only a failed EVIDENCE_EXISTS may name an ID absent from the bundle
            // (VerificationReport.againstBundle); the failed existence check of this cited ID
            // already records it, and the statement has no basis, so it adds no check of its own.
            Checked(a, Vector.empty, None)
          case Some(item) =>
            GraphFact.fromItem(item) match {
              case Left(_) =>
                Checked(
                  a,
                  Vector(
                    ClaimCheck(
                      a.kind,
                      CheckOutcome.Failed,
                      Some(a.evidenceId),
                      s"${item.evidenceType.wire} evidence is not deterministic graph evidence; similarity is not proof"
                    )
                  ),
                  None
                )
              case Right(f) =>
                val (o, d) = compare(a, f)
                val window = windowCheck(a, f)
                val allPassed =
                  o == CheckOutcome.Passed && window.forall(_.outcome == CheckOutcome.Passed)
                // Rule 4: a statement is shown only when it also renders; one with no fixed
                // template is FAILED, so it is never support for a shown claim.
                val rendering =
                  if (allPassed) Some(ClaimRenderer.render(a, f, a.evidenceId, names)) else None
                val (outcome, detail) = rendering match {
                  case Some(Left(why)) => (CheckOutcome.Failed, s"$d; but $why")
                  case _ => (o, d)
                }
                Checked(
                  a,
                  ClaimCheck(
                    a.kind,
                    outcome,
                    Some(a.evidenceId),
                    detail.take(ClaimCheck.MaxDetailLength)
                  ) +: window,
                  rendering.flatMap(_.toOption)
                )
            }
        }
    }
    val noStatement =
      if (claim.assertions.nonEmpty) Vector.empty
      else
        firstCited.toVector.map(id =>
          ClaimCheck(
            ClaimCheckKind.NumericValue,
            CheckOutcome.Failed,
            Some(id),
            "the claim makes no checkable statement, so nothing can be shown"
          )
        )
    val checks = existence ++ checked.flatMap(_.checks) ++ noStatement
    val good = checked.filter(c => c.checks.nonEmpty && c.rendered.isDefined)
    val passed = good.map(_.assertion)
    val rendered = ClaimRenderer.distinct(good.flatMap(_.rendered))
    val status = ClaimVerification.expectedStatus(checks)
    val intended = status match {
      case VerificationStatus.Verified => ClaimAction.Kept
      case VerificationStatus.PartiallySupported =>
        if (rendered.nonEmpty) ClaimAction.Weakened else ClaimAction.Removed
      case _ => ClaimAction.Removed
    }
    for {
      cid <- StableIds.claimId(queryId, ordinal)
      v <- ClaimVerification
        .create(
          cid,
          ordinal,
          claim.text,
          cited,
          cited.filterNot(present.contains),
          checks,
          ClaimAction.Removed,
          None,
          None
        )
        .left
        .map(_.message)
    } yield ClaimReview(claim, v, passed, rendered, intended)
  }

  /**
   * Verifies every claim of a draft and builds the report. The shown claims get the answer ordinals
   * 0..k-1 in draft order, the ordinals [[AnswerComposer]] gives their AnswerClaims.
   */
  def verify(
      config: RuntimeConfig,
      queryId: String,
      bundle: EvidenceBundle,
      draft: DraftAnswer
  ): Either[String, VerificationOutcome] =
    for {
      reviews <- draft.claims.zipWithIndex
        .foldLeft[Either[String, Vector[ClaimReview]]](Right(Vector.empty)) {
          case (Left(e), _) => Left(e)
          case (Right(acc), (c, i)) =>
            review(queryId, i, c, bundle, acc.count(_.shown)).map(acc :+ _)
        }
      citedSources = reviews
        .flatMap(_.verification.citedEvidenceIds)
        .flatMap(id => bundle.items.find(_.evidenceId == id))
        .flatMap(_.provenance.sources)
      prov <- RuntimeProvenance.runtime(
        config,
        queryId,
        citedSources,
        RuntimeTransformations.Verify,
        RuntimeVersions.Verifier
      )
      report <- Validation
        .validate(
          VerificationReport(
            VerificationReport.family.current,
            queryId,
            bundle.bundleId,
            RuntimeVersions.Verifier,
            reviews.map(_.verification),
            prov
          )
        )
        .left
        .map(_.message)
      _ <- {
        val e = VerificationReport.againstBundle(report, bundle)
        if (e.isEmpty) Right(()) else Left(e.map(_.render).mkString("; "))
      }
    } yield VerificationOutcome(report, reviews)
}
