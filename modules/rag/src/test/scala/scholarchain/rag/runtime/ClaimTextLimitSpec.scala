package scholarchain.rag.runtime

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.core.json.Json
import scholarchain.core.model.*

/**
 * Code review #3 (Phase 9): B1, a shown claim is never cut inside a sentence; N3, a directory
 * display name that is not printable text is never written; N4, a non-zero stored value is never
 * shown as zero; N5, the largest-team template never says "1 members" for a value of 0.
 */
class ClaimTextLimitSpec extends AnyFunSuite with Matchers with org.scalatest.LoneElement {
  import RuntimeFixtures.*

  private val noSemantic =
    SemanticOutcome(Vector.empty, None, Vector.empty, Map.empty, Vector.empty)

  private val Max = ClaimRenderer.MaxClaimTextChars

  private def a(
      kind: ClaimCheckKind,
      ev: String,
      subject: Option[String] = None,
      obj: Option[String] = None,
      field: Option[String] = None,
      value: Option[Double] = None
  ) = ClaimAssertion(kind, ev, subject, obj, field, value, None, None)

  /** The ranking bundle plus the identities of Ada and Grace. */
  private lazy val ranked: (PlannedQuery, EvidencePackage) = {
    val p = planned("Who has the most distinct coauthors?")
    val g = new GraphGate(
      new FakeGraph(),
      p.plan.operations,
      config.limits,
      new RuntimeClock.Stepping(0L, 1L)
    )
    val out = new CollaborationMetricsAgent(g, config).collect(p, Vector.empty)
    val resolver = new ResearcherResolverAgent(new FakeDirectory(), config)
    val support = new FactSupport(config)
    val identities = Vector("Ada Lovelace", "Grace Hopper").zipWithIndex.map { (n, i) =>
      val r = resolver.resolveOne(p.plan.queryId, i, n).toOption.get
      support.identity(r, r.candidates.head)
    }
    val ev = EvidenceBuilderAgent
      .build(config, p.plan.queryId, identities ++ out.facts, noSemantic, out.gaps)
      .fold(e => throw new AssertionError(e), identity)
    (p, ev)
  }

  /** The verified review of Ada's true coauthor count, and its outcome. */
  private lazy val base: VerificationOutcome = {
    val (p, ev) = ranked
    val id = ev.facts.toVector
      .sortBy(_._1)
      .collectFirst {
        case (i, f)
            if f.fact == FactKind.MetricValue && f.id(FactKeys.Researcher).contains(Ada) &&
              f.text(FactKeys.Metric).contains(CollaborationMetric.DistinctCoauthorCount.wire) =>
          i
      }
      .get
    val claim = DraftClaim(
      "model text",
      Vector(id),
      Vector(a(ClaimCheckKind.CoauthorCount, id, Some(Ada), value = Some(12.0)))
    )
    ClaimVerificationAgent
      .verify(config, p.plan.queryId, ev.bundle, DraftAnswer(Vector(claim)))
      .fold(e => throw new AssertionError(e), identity)
  }

  private val pairs = Vector(
    Ada -> Grace,
    Ada -> Edsger,
    Grace -> Edsger,
    Edsger -> Barbara,
    Barbara -> Alan,
    Alan -> Donald
  )

  /**
   * Real direct-tie sentences, each listing 10 of 13 supporting works ("and 3 more."), about 450
   * characters each, so six of them exceed the claim text limit. Statement k is given the k-th
   * evidence ID of the bundle, so the shown evidence can be traced per sentence.
   */
  private lazy val longSentences: Vector[RenderedStatement] = {
    val ids = ranked._2.bundle.items.map(_.evidenceId).sorted
    ids.size should be >= pairs.size
    pairs.zipWithIndex.map { case ((x, y), k) =>
      val works = (1 to 13).toVector.map(i => s"dblp:conf/example/Paper${k * 100 + i}")
      val tie = GraphFact.of(
        FactKind.DirectTie,
        Some(Window),
        ids = Map(FactKeys.Researcher -> x, FactKeys.ResearcherB -> y),
        numbers = Map(FactKeys.JointPublications -> 13.0),
        lists = Map(FactKeys.Works -> works)
      )
      val s = ClaimRenderer
        .render(
          a(ClaimCheckKind.PathHop, ids(k), Some(x), Some(y)),
          tie,
          ids(k),
          BundleNames(Map.empty)
        )
        .fold(e => throw new AssertionError(e), identity)
      s.text should endWith("and 3 more.")
      s.copy(evidenceIds = Vector(ids(k)))
    }
  }

  /**
   * The base review with `rendered` replaced, and one passed statement per sentence, settled at
   * answer ordinal 0 so that its persisted action, shown-text hash and ordinal describe what the
   * new sentences show (VerificationReport version 2).
   */
  private def withSentences(rs: Vector[RenderedStatement]): ClaimReview = {
    val r = base.reviews.head
    ClaimVerificationAgent
      .settle(
        r.copy(passed = Vector.fill(rs.map(_.statements).sum)(r.passed.head), rendered = rs),
        0
      )
      .fold(e => throw new AssertionError(e), identity)
  }

  private def compose(reviews: ClaimReview*): AnswerResponse = {
    val (p, ev) = ranked
    AnswerComposer
      .compose(
        config,
        p,
        ev,
        VerificationOutcome(base.report, reviews.toVector),
        Map("answer_synthesis" -> "m"),
        Map("answer-synthesis" -> "1.1.0")
      )
      .fold(e => throw new AssertionError(e), identity)
  }

  // ---- B1: whole sentences only ------------------------------------------------------------------

  test("B1: fit keeps the longest leading run of whole sentences and drops overlong ones") {
    def s(n: Int, c: Char) = RenderedStatement(c.toString * n, Vector.empty)
    val f = ClaimRenderer.fit(Vector(s(5, 'a'), s(11, 'b'), s(4, 'c'), s(3, 'd')), limit = 10)
    // 'b' alone exceeds 10 and is dropped; "aaaaa cccc" is 10 characters; 'd' would make 14.
    f.shown.map(_.text) shouldBe Vector("aaaaa", "cccc")
    f.notShown.map(_.text) shouldBe Vector("b" * 11, "ddd")
    ClaimRenderer.fit(Vector(s(11, 'x')), limit = 10).shown shouldBe empty
    // Merged sentences count every statement they were rendered from.
    val merged = ClaimRenderer.distinct(Vector(s(11, 'x'), s(11, 'x'), s(2, 'y')))
    ClaimRenderer.fit(merged, limit = 10).notShownStatements shouldBe 2
  }

  test("B1: a claim whose rendering exceeds the limit shows a whole-sentence prefix, WEAKENED") {
    val full = ClaimRenderer.join(longSentences)
    full.length should be > Max
    val review = withSentences(longSentences)
    val fitted = ClaimRenderer.fit(longSentences)
    val k = fitted.shown.size
    k should be > 0
    k should be < longSentences.size
    val answer = compose(review)
    val claim = answer.claims.loneElement
    claim.text shouldBe ClaimRenderer.join(longSentences.take(k))
    claim.text.length should be <= Max
    full should startWith(claim.text)
    // Never a partial number, ID or work ID: every shown sentence is complete, and the next
    // character of the full rendering starts a new sentence.
    claim.text should endWith("and 3 more.")
    full.charAt(claim.text.length) shouldBe ' '
    claim.text.split("(?<=more\\.) ").toVector shouldBe longSentences.take(k).map(_.text)
    longSentences.drop(k).foreach(s => claim.text should not include s.text)
    // VERIFIED statements, but the answer shows the claim WEAKENED with a fixed note that names
    // how many statements are not shown. Since VerificationReport version 2 (Phase 10, L3) the
    // persisted action is the shown one, WEAKENED, not KEPT.
    claim.verificationStatus shouldBe VerificationStatus.Verified
    review.verification.action shouldBe ClaimAction.Weakened
    review.shownAction shouldBe ClaimAction.Weakened
    review.notShownForLength shouldBe longSentences.size - k
    claim.uncertainty shouldBe Some(
      AnswerComposer.lengthUncertainty(longSentences.size - k, longSentences.size)
    )
    claim.uncertainty.get should include(s"${longSentences.size - k} of the ${longSentences.size}")
    answer.uncertainty.get should include(
      "shown only in part, as those of their whole sentences that fit the claim text limit"
    )
    // Evidence: exactly the items of the shown sentences, none of the dropped ones.
    claim.evidenceIds.toSet shouldBe longSentences.take(k).flatMap(_.evidenceIds).toSet
    // The full rendering stays in the in-memory records.
    val rec = VerificationOutcome(base.report, Vector(review)).records.loneElement
    rec.fullRendering shouldBe Some(full)
    rec.shownText shouldBe Some(claim.text)
    rec.shownAction shouldBe ClaimAction.Weakened
    rec.notShownForLength shouldBe longSentences.size - k
    rec.modelText shouldBe "model text"
  }

  test("B1: a single sentence longer than the limit is dropped, never shown cut") {
    val overlong = RenderedStatement(
      longSentences.map(_.text).mkString(" ").replace(". ", "; "),
      longSentences.head.evidenceIds
    )
    overlong.text.length should be > Max
    val short = longSentences(1)
    val review = withSentences(Vector(overlong, short))
    review.shownText shouldBe Some(short.text)
    review.shownEvidenceIds shouldBe short.evidenceIds
    review.notShownForLength shouldBe 1
    review.shownAction shouldBe ClaimAction.Weakened
    val claim = compose(review).claims.loneElement
    claim.text shouldBe short.text
    claim.uncertainty shouldBe Some(AnswerComposer.lengthUncertainty(1, 2))
    claim.evidenceIds should not contain overlong.evidenceIds.head
  }

  test("B1: a claim none of whose sentences fits is REMOVED and counted as such") {
    val overlong = RenderedStatement("w" * (Max + 1), longSentences.head.evidenceIds)
    val gone = withSentences(Vector(overlong))
    gone.shown shouldBe false
    gone.shownText shouldBe None
    gone.removedForLength shouldBe true
    gone.shownAction shouldBe ClaimAction.Removed
    gone.fullRendering shouldBe Some(overlong.text)
    val kept = base.reviews.head
    val answer = compose(kept, gone)
    answer.claims.map(_.text) shouldBe Vector(kept.shownText.get)
    answer.summary should include(
      "1 claim(s) shown, 0 removed as contradicted, 0 removed as unsupported, 1 removed as too long to show whole"
    )
    answer.uncertainty.get should include("1 claim(s) were removed because none of their sentences")
    answer.claims.foreach(_.text should not include "www")
  }

  test("B1: a claim within the limit is unchanged: KEPT, no uncertainty, full text") {
    val r = withSentences(longSentences.take(2))
    r.shownText shouldBe Some(ClaimRenderer.join(longSentences.take(2)))
    r.shownAction shouldBe ClaimAction.Kept
    r.verification.action shouldBe ClaimAction.Kept
    r.notShownForLength shouldBe 0
    compose(r).claims.loneElement.uncertainty shouldBe None
  }

  test("B1: two renders of an over-length claim are byte-identical") {
    def once(): String = Json.encode(compose(withSentences(longSentences))).toOption.get
    val first = once()
    once() shouldBe first
  }

  // ---- N3: display names -------------------------------------------------------------------------

  test("N3: names with control, format, bidi or separator characters are not displayable") {
    Vector("Ada Lovelace", "José Núñez", "李 小龍", "O'Brien-Smith").foreach(n =>
      withClue(n)(BundleNames.displayable(n) shouldBe true)
    )
    Vector(
      "",
      "   ",
      "Ada\u0000Lovelace",
      "Ada\nLovelace",
      "Ada\tLovelace",
      "Ada​Lovelace",
      "Ada ‮ecalevoL",
      "Ada ⁦Lovelace⁩",
      "Ada‏Lovelace",
      "Ada Lovelace",
      "Ada Lovelace",
      "Ada﻿Lovelace",
      "Ada\u0085Lovelace",
      "AdaLovelace",
      "Ada\ud800Lovelace"
    ).foreach(n =>
      withClue(n.map(c => f"U+${c.toInt}%04X").mkString(" "))(
        BundleNames.displayable(n) shouldBe false
      )
    )
  }

  test("N3: an unsafe directory name falls back to 'Researcher <id>' and adds no identity item") {
    val ev = "ev:" + "1" * 64
    val idItem = "ev:" + "2" * 64
    val tie = GraphFact.of(
      FactKind.DirectTie,
      Some(Window),
      ids = Map(FactKeys.Researcher -> Ada, FactKeys.ResearcherB -> Grace),
      numbers = Map(FactKeys.JointPublications -> 2.0)
    )
    Vector("Ada ‮ecalevoL", "  ", "Ada Lovelace", "Ada​Lovelace").foreach { bad =>
      val names = BundleNames(Map(Ada -> (bad, idItem)))
      names.name(Ada) shouldBe None
      names.evidenceOf(Ada) shouldBe None
      val s = ClaimRenderer
        .render(
          a(ClaimCheckKind.NumericValue, ev, field = Some(FactKeys.JointPublications)),
          tie,
          ev,
          names
        )
        .toOption
        .get
      s.text shouldBe s"Researcher $Ada and researcher $Grace have 2 joint publications in window $Window."
      s.evidenceIds shouldBe Vector(ev)
    }
    // A safe name is shown trimmed, with its identity item.
    val ok = BundleNames(Map(Ada -> ("  Ada Lovelace ", idItem)))
    ok.name(Ada) shouldBe Some("Ada Lovelace")
    ok.evidenceOf(Ada) shouldBe Some(idItem)
  }

  test("N3: an identity record with an unsafe name renders without the name") {
    val ev = "ev:" + "4" * 64
    val fact = GraphFact.of(
      FactKind.ResearcherIdentity,
      None,
      ids = Map(FactKeys.Researcher -> Ada),
      texts = Map(FactKeys.DisplayName -> "Ada‮Lovelace", FactKeys.IdentityPolicy -> Policy),
      numbers = Map(FactKeys.IdentityConfidence -> 0.9, "nameSimilarity" -> 0.8)
    )
    val names = BundleNames(Map.empty)
    def render(as: ClaimAssertion) = ClaimRenderer.render(as, fact, ev, names).toOption.get.text
    render(a(ClaimCheckKind.ResearcherIdentity, ev, Some(Ada))) shouldBe
      s"The question's name is resolved to researcher $Ada under identity policy $Policy; its " +
      "identity confidence 0.9000 is an uncalibrated score, not a probability."
    render(a(ClaimCheckKind.NumericValue, ev, field = Some(FactKeys.IdentityConfidence))) shouldBe
      s"Researcher $Ada has identity confidence 0.9000, an uncalibrated score, not a probability."
    render(a(ClaimCheckKind.NumericValue, ev, field = Some("nameSimilarity"))) shouldBe
      s"The question's name matched researcher $Ada with name similarity 0.8000."
  }

  // ---- N4: numbers -------------------------------------------------------------------------------

  test("N4: a small non-zero value is never shown as zero; ASCII digits only") {
    ClaimRenderer.fmt(0.9) shouldBe "0.9000"
    ClaimRenderer.fmt(12.0) shouldBe "12"
    ClaimRenderer.fmt(0.12345) shouldBe "0.1235"
    ClaimRenderer.fmt(0.00001234) shouldBe "0.00001234"
    ClaimRenderer.fmt(0.00001) shouldBe "0.00001"
    ClaimRenderer.fmt(-0.00002) shouldBe "-0.00002"
    ClaimRenderer.fmt(4.9e-5) shouldBe "0.000049"
    ClaimRenderer.fmt(Double.MinPositiveValue) shouldBe "4.941E-324"
    Vector(1e-5, 4.9e-5, 3e-9, 1e-13, Double.MinPositiveValue, -7e-7).foreach { v =>
      val s = ClaimRenderer.fmt(v)
      withClue(s"$v -> $s") {
        s.exists(c => c >= '1' && c <= '9') shouldBe true
        s.forall(c => c < 128) shouldBe true
        s.toDouble should not be 0.0
      }
    }
  }

  // ---- N5: largest team of 0 ---------------------------------------------------------------------

  test("N5: a MAXIMUM_COAUTHORS_ON_ONE_PAPER of 0 never reads as '1 members'") {
    val ev = "ev:" + "5" * 64
    def fact(v: Double) = GraphFact.of(
      FactKind.MetricValue,
      Some(Window),
      ids = Map(FactKeys.Researcher -> Ada),
      texts = Map(FactKeys.Metric -> CollaborationMetric.MaximumCoauthorsOnOnePaper.wire),
      numbers = Map(FactKeys.Value -> v)
    )
    def render(v: Double) = ClaimRenderer
      .render(
        a(
          ClaimCheckKind.TeamSize,
          ev,
          Some(Ada),
          field = Some("largestTeamSize"),
          value = Some(v + 1)
        ),
        fact(v),
        ev,
        BundleNames(Map.empty)
      )
      .toOption
      .get
      .text
    val zero = render(0.0)
    zero should not include "members"
    zero shouldBe
      s"Researcher $Ada has no coauthor on any paper in window $Window " +
      "(MAXIMUM_COAUTHORS_ON_ONE_PAPER 0: no works, or only single-author works)."
    render(7.0) shouldBe
      s"The largest author team of researcher $Ada has 8 members (MAXIMUM_COAUTHORS_ON_ONE_PAPER 7) in window $Window."
  }
}
