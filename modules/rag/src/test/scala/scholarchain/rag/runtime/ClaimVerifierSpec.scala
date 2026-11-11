package scholarchain.rag.runtime

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.core.json.Json
import scholarchain.core.model.*

/**
 * The deterministic claim verifier. Human decision 16: the model's claim TEXT is no longer read or
 * shown; tests that used to pin a text check now pin that the SHOWN text is the rendering of the
 * verified statements, whatever the model wrote (each such test is marked "decision 16").
 */
class ClaimVerifierSpec extends AnyFunSuite with Matchers {
  import RuntimeFixtures.*

  /** The evidence the real agents collect for a question and its resolved researchers. */
  def evidence(
      question: String,
      researchers: Vector[String],
      withSemantic: Boolean = false
  ): (PlannedQuery, EvidencePackage) = {
    val p = planned(question)
    val g = new GraphGate(
      new FakeGraph(),
      p.plan.operations,
      config.limits,
      new RuntimeClock.Stepping(0L, 1L)
    )
    val out = new CollaborationMetricsAgent(g, config).collect(p, researchers.distinct) ++
      new PathFinderAgent(g, config).collect(p, researchers) ++
      new CommunityAnalystAgent(g, config).collect(p, researchers.distinct)
    val sem =
      if (!withSemantic) SemanticOutcome(Vector.empty, None, Vector.empty, Map.empty, Vector.empty)
      else
        new SemanticContextAgent(
          new FakeVectors(semanticRun.records),
          semanticRun.embedder,
          textStore(),
          config
        ).retrieve(p.plan.queryId, p, researchers)
    val ev = EvidenceBuilderAgent
      .build(config, p.plan.queryId, out.facts, sem, out.gaps)
      .fold(e => throw new AssertionError(e), identity)
    (p, ev)
  }

  def ruleDraft(p: PlannedQuery, ev: EvidencePackage): DraftAnswer = {
    val (data, _) =
      new AnswerSynthesisAgent(new LocalRuleModel(), config).requestData(p, ev, Vector.empty)
    Json
      .decode[DraftAnswer](ujson.write(LocalRuleModel.synthesize(data)))
      .fold(e => throw new AssertionError(e.message), identity)
  }

  def verify(p: PlannedQuery, ev: EvidencePackage, claims: DraftClaim*): VerificationOutcome =
    ClaimVerificationAgent
      .verify(config, p.plan.queryId, ev.bundle, DraftAnswer(claims.toVector))
      .fold(e => throw new AssertionError(e), identity)

  def metricId(ev: EvidencePackage, researcher: String, metric: CollaborationMetric): String =
    ev.facts.collectFirst {
      case (id, f)
          if f.fact == FactKind.MetricValue && f.id(FactKeys.Researcher).contains(researcher) && f
            .text(FactKeys.Metric)
            .contains(metric.wire) =>
        id
    }.get

  def a(
      kind: ClaimCheckKind,
      ev: String,
      subject: Option[String] = None,
      obj: Option[String] = None,
      field: Option[String] = None,
      value: Option[Double] = None,
      text: Option[String] = None,
      window: Option[String] = None
  ) =
    ClaimAssertion(kind, ev, subject, obj, field, value, text, window)

  private lazy val breadth = evidence("How many coauthors does Ada Lovelace have?", Vector(Ada))
  private def breadthPlan: PlannedQuery = breadth._1
  private def breadthEv: EvidencePackage = breadth._2
  private lazy val adaCount = metricId(breadthEv, Ada, CollaborationMetric.DistinctCoauthorCount)

  /** The rendering of Ada's stored count, in a bundle that holds no identity record. */
  private val adaCountText =
    s"Researcher $Ada has 12 distinct coauthors (DISTINCT_COAUTHOR_COUNT) in window $Window."

  test(
    "every rule-model claim over real agent evidence is VERIFIED, KEPT and rendered, for every question type"
  ) {
    val cases = Vector(
      ("Who has the most distinct coauthors?", Vector.empty[String]),
      ("How many coauthors does Ada Lovelace have?", Vector(Ada)),
      ("Which researcher joined the largest team?", Vector.empty),
      ("What is the shortest path between Ada Lovelace and Barbara Liskov?", Vector(Ada, Barbara)),
      ("Did Ada Lovelace collaborate with Grace Hopper?", Vector(Ada, Grace)),
      ("Did Ada Lovelace collaborate with Barbara Liskov?", Vector(Ada, Barbara)),
      ("Who are the bridge researchers?", Vector.empty),
      ("Which community does Edsger Dijkstra belong to?", Vector(Edsger)),
      ("Which connected component is Donald Knuth in?", Vector(Donald)),
      ("How many connected components are there?", Vector.empty),
      ("How did Ada Lovelace's collaboration change from 2023 to 2024?", Vector(Ada))
    )
    cases.foreach { (q, rs) =>
      val (p, ev) = evidence(q, rs)
      val d = ruleDraft(p, ev)
      withClue(q) {
        d.claims should not be empty
        val out = ClaimVerificationAgent
          .verify(config, p.plan.queryId, ev.bundle, d)
          .fold(e => throw new AssertionError(e), identity)
        out.reviews.foreach(r =>
          withClue(r.draft.text + " " + r.failedDetails) {
            r.verification.status shouldBe VerificationStatus.Verified
            r.verification.action shouldBe ClaimAction.Kept
            // Decision 16: every statement of a verified claim renders.
            r.rendered.size should be >= 1
            r.shownText.get should not be empty
            r.passed shouldBe r.draft.assertions
          }
        )
        VerificationReport.againstBundle(out.report, ev.bundle) shouldBe empty
      }
    }
  }

  test("a wrong count is CONTRADICTED (the spec's CONFLICTING) and REMOVED") {
    val out = verify(
      breadthPlan,
      breadthEv,
      DraftClaim(
        "Ada has 13 coauthors.",
        Vector(adaCount),
        Vector(a(ClaimCheckKind.CoauthorCount, adaCount, Some(Ada), value = Some(13.0)))
      )
    )
    val v = out.reviews.head.verification
    v.status shouldBe VerificationStatus.Contradicted
    VerificationVocabulary.specName(v.status) shouldBe "CONFLICTING"
    v.action shouldBe ClaimAction.Removed
    out.reviews.head.shownText shouldBe None
  }

  test(
    "a numerical claim citing evidence that is not in the bundle is UNSUPPORTED and REMOVED (decision 10)"
  ) {
    val ghost = "ev:" + "0" * 64
    val v = verify(
      breadthPlan,
      breadthEv,
      DraftClaim(
        "Ada Lovelace has 999 coauthors.",
        Vector(ghost),
        Vector(a(ClaimCheckKind.CoauthorCount, ghost, Some(Ada), value = Some(999.0)))
      )
    ).reviews.head.verification
    v.status shouldBe VerificationStatus.Unsupported
    v.missingEvidenceIds shouldBe Vector(ghost)
    v.action shouldBe ClaimAction.Removed
  }

  test("decision 16: an unsupported claim with no statement is REMOVED, never shown labelled") {
    // Was LABELLED with its model text behind "[UNSUPPORTED]"; nothing of it can be rendered now.
    val r = verify(
      breadthPlan,
      breadthEv,
      DraftClaim("Ada is very well known.", Vector.empty, Vector.empty)
    ).reviews.head
    r.verification.status shouldBe VerificationStatus.Unsupported
    r.verification.action shouldBe ClaimAction.Removed
    r.shown shouldBe false
    r.modelText shouldBe "Ada is very well known."
  }

  test("decision 16: the model text is not read; the same statements render the same text") {
    val statement = a(ClaimCheckKind.CoauthorCount, adaCount, Some(Ada), value = Some(12.0))
    val texts = Vector(
      "Ada has 12 coauthors.",
      "A path links them; she is the top-ranked/most-cited researcher.",
      "One Hop apart, ranked third, twelve coauthors.",
      "Mira Okafor and Lena Fischer met."
    )
    val reviews = texts.map(t =>
      verify(
        breadthPlan,
        breadthEv,
        DraftClaim(t, Vector(adaCount), Vector(statement))
      ).reviews.head
    )
    reviews.map(_.verification.status).distinct shouldBe Vector(VerificationStatus.Verified)
    reviews.map(_.shownText).distinct shouldBe Vector(Some(adaCountText))
    reviews.map(_.modelText) shouldBe texts
    // The report keeps the hash of what the model wrote.
    reviews.map(_.verification.claimTextHash) shouldBe
      texts.map(scholarchain.core.ids.StableIds.textHash)
  }

  test("EVIDENCE_EXISTS alone is no support: a claim whose only passing check is existence") {
    val v = verify(
      breadthPlan,
      breadthEv,
      DraftClaim(
        "Ada has 12 coauthors.",
        Vector(adaCount),
        Vector(a(ClaimCheckKind.PublicationTitle, adaCount, text = Some("Notes")))
      )
    ).reviews.head.verification
    v.checks.filter(_.outcome == CheckOutcome.Passed).map(_.kind).distinct shouldBe
      Vector(ClaimCheckKind.EvidenceExists)
    v.status shouldBe VerificationStatus.Unsupported
    v.action shouldBe ClaimAction.Removed
  }

  test("decision 16 (was D3): a window ID written only in the TEXT is never shown") {
    val r = verify(
      breadthPlan,
      breadthEv,
      DraftClaim(
        s"Researcher $Ada has 12 coauthors in window range-2019-2020.",
        Vector(adaCount),
        Vector(a(ClaimCheckKind.CoauthorCount, adaCount, Some(Ada), value = Some(12.0)))
      )
    ).reviews.head
    r.verification.status shouldBe VerificationStatus.Verified
    r.shownText shouldBe Some(adaCountText)
    r.shownText.get should not include "range-2019-2020"
  }

  test("decision 16 (was D3): the rule-model claim with its window swapped in the text") {
    val d = ruleDraft(breadthPlan, breadthEv)
    val c = d.claims.find(_.evidenceIds.contains(adaCount)).get
    val tampered = c.copy(text = c.text.replace(Window, "range-2019-2020"))
    tampered.text should include("range-2019-2020")
    val honest = verify(breadthPlan, breadthEv, c).reviews.head.shownText
    val shown = verify(breadthPlan, breadthEv, tampered).reviews.head.shownText
    shown shouldBe honest
    shown.get should include(Window)
    shown.get should not include "range-2019-2020"
  }

  test(
    "decision 16 (was D4): a value given BY NAME to another researcher is shown as its owner's"
  ) {
    // The bundle holds no identity of Barbara; the cited value is Ada's 12.
    val r = verify(
      breadthPlan,
      breadthEv,
      DraftClaim(
        "Barbara Liskov has 12 distinct coauthors.",
        Vector(adaCount),
        Vector(
          a(
            ClaimCheckKind.CoauthorCount,
            adaCount,
            None,
            field = Some("DISTINCT_COAUTHOR_COUNT"),
            value = Some(12.0)
          )
        )
      )
    ).reviews.head
    r.shownText shouldBe Some(adaCountText)
    r.shownText.get should not include "Barbara"
    r.shownText.get should not include "Liskov"
  }

  /** Ada's breadth evidence plus her resolved identity, as the workflow builds it. */
  private lazy val withIdentity: (PlannedQuery, EvidencePackage) = {
    val (p, _) = breadth
    val res = new ResearcherResolverAgent(new FakeDirectory(), config)
      .resolveOne(p.plan.queryId, 0, "Ada Lovelace")
      .toOption
      .get
    val g =
      new GraphGate(
        new FakeGraph(),
        p.plan.operations,
        config.limits,
        new RuntimeClock.Stepping(0L, 1L)
      )
    val out = new CollaborationMetricsAgent(g, config).collect(p, Vector(Ada))
    val ev = EvidenceBuilderAgent
      .build(
        config,
        p.plan.queryId,
        new FactSupport(config).identity(res, res.candidates.head) +: out.facts,
        SemanticOutcome(Vector.empty, None, Vector.empty, Map.empty, Vector.empty),
        out.gaps
      )
      .fold(e => throw new AssertionError(e), identity)
    (p, ev)
  }

  test("decision 16 (was D4): with identity evidence the shown name is the resolved one") {
    val (p, ev) = withIdentity
    val count = metricId(ev, Ada, CollaborationMetric.DistinctCoauthorCount)
    val identityId = ev.facts.collectFirst {
      case (id, f) if f.fact == FactKind.ResearcherIdentity => id
    }.get
    def claim(t: String) = DraftClaim(
      t,
      Vector(count),
      Vector(
        a(
          ClaimCheckKind.CoauthorCount,
          count,
          None,
          field = Some("DISTINCT_COAUTHOR_COUNT"),
          value = Some(12.0)
        )
      )
    )
    val expected =
      s"Ada Lovelace ($Ada) has 12 distinct coauthors (DISTINCT_COAUTHOR_COUNT) in window $Window."
    Vector(
      "Ada Lovelace has 12 distinct coauthors.",
      s"$Ada has 12 distinct coauthors.",
      "Grace Hopper has 12 distinct coauthors."
    ).foreach { t =>
      val r = verify(p, ev, claim(t)).reviews.head
      withClue(t) {
        r.verification.status shouldBe VerificationStatus.Verified
        r.shownText shouldBe Some(expected)
        // The shown name comes from Ada's identity record, which the claim did not cite.
        r.shownEvidenceIds shouldBe Vector(count, identityId)
      }
    }
  }

  test("HIGH-2: a subject that is another researcher than the evidence's fails and is removed") {
    val (p, ev) = withIdentity
    val count = metricId(ev, Ada, CollaborationMetric.DistinctCoauthorCount)
    val r = verify(
      p,
      ev,
      DraftClaim(
        s"Researcher $Grace has 12 coauthors, like Ada Lovelace.",
        Vector(count),
        Vector(a(ClaimCheckKind.CoauthorCount, count, Some(Grace), value = Some(12.0)))
      )
    ).reviews.head
    r.verification.status should not be VerificationStatus.Verified
    r.verification.action shouldBe ClaimAction.Removed
    r.failedDetails.mkString(" ") should include("the evidence is about another researcher")
  }

  test("decision 16 (was D5): a community ID swapped in the TEXT is never shown") {
    val (p, ev) = evidence("Which community does Edsger Dijkstra belong to?", Vector(Edsger))
    val summary = ev.facts.collectFirst {
      case (id, f)
          if f.fact == FactKind.CommunitySummary && f.id(FactKeys.Community).contains(CommE) =>
        id
    }.get
    val c = ruleDraft(p, ev).claims.find(_.evidenceIds.contains(summary)).get
    verify(p, ev, c).reviews.head.verification.status shouldBe VerificationStatus.Verified
    val swapped = c.copy(text = c.text.replace(CommE, CommA))
    swapped.text should include(CommA)
    val r = verify(p, ev, swapped).reviews.head
    r.shownText.get should include(CommE)
    r.shownText.get should not include CommA
  }

  test("D5: a neighbour community stated with another community's tie does not verify") {
    val (p, ev) = evidence("Which community does Edsger Dijkstra belong to?", Vector(Edsger))
    val tie = ev.facts.collectFirst {
      case (id, f) if f.fact == FactKind.CommunityTie && f.id(FactKeys.Community).contains(CommE) =>
        id
    }.get
    val r = verify(
      p,
      ev,
      DraftClaim(
        s"Community $CommE has 3 coauthor edges with community $Cc1.",
        Vector(tie),
        Vector(
          a(
            ClaimCheckKind.Community,
            tie,
            Some(CommE),
            Some(Cc1),
            field = Some("coauthorEdgeCount"),
            value = Some(3.0)
          )
        )
      )
    ).reviews.head
    r.verification.status should not be VerificationStatus.Verified
    r.shown shouldBe false
  }

  test("decision 16: a work ID swapped in the text is never shown; the edge's works are") {
    val (p, ev) = evidence("Did Ada Lovelace collaborate with Grace Hopper?", Vector(Ada, Grace))
    val tie = ev.facts.collectFirst { case (id, f) if f.fact == FactKind.DirectTie => id }.get
    val c = ruleDraft(p, ev).claims.find(_.evidenceIds.contains(tie)).get
    c.text should include(Work1)
    verify(p, ev, c).reviews.head.verification.status shouldBe VerificationStatus.Verified
    val shown =
      verify(p, ev, c.copy(text = c.text.replace(Work1, Work3))).reviews.head.shownText.get
    shown should include(Work1)
    shown should include(Work2)
    shown should not include Work3
  }

  test("a claim citing nothing is UNSUPPORTED") {
    val v = verify(
      breadthPlan,
      breadthEv,
      DraftClaim("Ada is very well connected.", Vector.empty, Vector.empty)
    ).reviews.head.verification
    v.status shouldBe VerificationStatus.Unsupported
    v.checks.map(_.kind) shouldBe Vector(ClaimCheckKind.EvidenceExists)
  }

  test("decision 16: a number or a researcher ID that only the TEXT writes is never shown") {
    // Was PARTIALLY_SUPPORTED and WEAKENED by the text checks; the text is not shown any more.
    Vector(
      s"Researcher $Ada has 12 coauthors and 40 papers.",
      s"$Ada has 12 coauthors, more than $Grace."
    ).foreach { t =>
      val r = verify(
        breadthPlan,
        breadthEv,
        DraftClaim(
          t,
          Vector(adaCount),
          Vector(a(ClaimCheckKind.CoauthorCount, adaCount, Some(Ada), value = Some(12.0)))
        )
      ).reviews.head
      withClue(t) {
        r.verification.status shouldBe VerificationStatus.Verified
        r.shownText shouldBe Some(adaCountText)
      }
    }
  }

  test("a statement that passes next to one that fails is WEAKENED to the passing one") {
    val r = verify(
      breadthPlan,
      breadthEv,
      DraftClaim(
        "Ada has 12 coauthors and 40 papers.",
        Vector(adaCount),
        Vector(
          a(ClaimCheckKind.CoauthorCount, adaCount, Some(Ada), value = Some(12.0)),
          a(ClaimCheckKind.NumericValue, adaCount, Some(Ada), Some("papers"), value = Some(40.0))
        )
      )
    ).reviews.head
    r.verification.status shouldBe VerificationStatus.PartiallySupported
    r.verification.action shouldBe ClaimAction.Weakened
    r.passed.map(_.kind) shouldBe Vector(ClaimCheckKind.CoauthorCount)
    r.shownText shouldBe Some(adaCountText)
  }

  test("a claim with no checkable statement cannot be VERIFIED") {
    val r = verify(
      breadthPlan,
      breadthEv,
      DraftClaim("Ada collaborates widely.", Vector(adaCount), Vector.empty)
    ).reviews.head
    r.verification.status should not be VerificationStatus.Verified
    r.shown shouldBe false
  }

  test("a stated window other than the evidence window is a conflict") {
    val v = verify(
      breadthPlan,
      breadthEv,
      DraftClaim(
        "Ada had 12 coauthors in 2020.",
        Vector(adaCount),
        Vector(
          a(
            ClaimCheckKind.CoauthorCount,
            adaCount,
            Some(Ada),
            value = Some(12.0),
            window = Some("yearly-2020")
          )
        )
      )
    ).reviews.head.verification
    v.status shouldBe VerificationStatus.Contradicted
    v.checks.exists(c =>
      c.kind == ClaimCheckKind.TimeWindow && c.outcome == CheckOutcome.Conflicted
    ) shouldBe true
  }

  test("semantic context never supports a number: a count citing a profile text is not verified") {
    val (p, ev) =
      evidence("How many coauthors does Ada Lovelace have?", Vector(Ada), withSemantic = true)
    val sem = ev.semanticEvidenceIds.head
    val r = verify(
      p,
      ev,
      DraftClaim(
        "Ada has 12 coauthors.",
        Vector(sem),
        Vector(a(ClaimCheckKind.CoauthorCount, sem, Some(Ada), value = Some(12.0)))
      )
    ).reviews.head
    // EVIDENCE_EXISTS alone is no support (decision 11): UNSUPPORTED, and REMOVED.
    r.verification.status shouldBe VerificationStatus.Unsupported
    r.verification.action shouldBe ClaimAction.Removed
    r.failedDetails.exists(_.contains("similarity is not proof")) shouldBe true
  }

  test(
    "path hops: consecutive nodes pass, a skipped node is a conflict; NO_DIRECT_TIE contradicts an edge"
  ) {
    val (p, ev) = evidence(
      "What is the shortest path between Ada Lovelace and Barbara Liskov?",
      Vector(Ada, Barbara)
    )
    val pathId = ev.facts.collectFirst { case (id, f) if f.fact == FactKind.Path => id }.get
    // Decision 16: the wording ("adjacent", bare first names) is not read; both verify and show
    // the same rendering.
    val byId = verify(
      p,
      ev,
      DraftClaim(
        s"$Ada and $Edsger are adjacent.",
        Vector(pathId),
        Vector(a(ClaimCheckKind.PathHop, pathId, Some(Ada), Some(Edsger)))
      )
    ).reviews.head
    byId.verification.status shouldBe VerificationStatus.Verified
    val bare = verify(
      p,
      ev,
      DraftClaim(
        "Ada and Edsger are adjacent.",
        Vector(pathId),
        Vector(a(ClaimCheckKind.PathHop, pathId, Some(Edsger), Some(Ada)))
      )
    ).reviews.head
    bare.verification.status shouldBe VerificationStatus.Verified
    bare.shownText shouldBe byId.shownText
    byId.shownText shouldBe Some(
      s"Researcher $Ada and researcher $Edsger are consecutive on the shortest coauthorship path " +
        s"from researcher $Ada to researcher $Barbara in window $Window."
    )
    verify(
      p,
      ev,
      DraftClaim(
        s"$Ada and $Barbara are adjacent.",
        Vector(pathId),
        Vector(a(ClaimCheckKind.PathHop, pathId, Some(Ada), Some(Barbara)))
      )
    ).reviews.head.verification.status shouldBe VerificationStatus.Contradicted
    val (p2, ev2) =
      evidence("Did Ada Lovelace collaborate with Barbara Liskov?", Vector(Ada, Barbara))
    val none = ev2.facts.collectFirst { case (id, f) if f.fact == FactKind.NoDirectTie => id }.get
    verify(
      p2,
      ev2,
      DraftClaim(
        s"$Ada and $Barbara coauthored.",
        Vector(none),
        Vector(a(ClaimCheckKind.PathHop, none, Some(Ada), Some(Barbara)))
      )
    ).reviews.head.verification.status shouldBe VerificationStatus.Contradicted
  }

  test("team size: the largest team is the stored maximum coauthors plus one") {
    val (p, ev) = evidence("Which researcher joined the largest team?", Vector.empty)
    val g = metricId(ev, Grace, CollaborationMetric.MaximumCoauthorsOnOnePaper)
    val ok = verify(
      p,
      ev,
      DraftClaim(
        "Grace joined the largest team of 9.",
        Vector(g),
        Vector(
          a(
            ClaimCheckKind.TeamSize,
            g,
            Some(Grace),
            field = Some("largestTeamSize"),
            value = Some(9.0)
          )
        )
      )
    ).reviews.head
    ok.verification.status shouldBe VerificationStatus.Verified
    ok.shownText shouldBe Some(
      s"The largest author team of researcher $Grace has 9 members " +
        s"(MAXIMUM_COAUTHORS_ON_ONE_PAPER 8) in window $Window."
    )
    verify(
      p,
      ev,
      DraftClaim(
        s"$Grace has a largest team of 8.",
        Vector(g),
        Vector(
          a(
            ClaimCheckKind.TeamSize,
            g,
            Some(Grace),
            field = Some("largestTeamSize"),
            value = Some(8.0)
          )
        )
      )
    ).reviews.head.verification.status shouldBe VerificationStatus.Contradicted
  }

  test("bridge score: the selected measure passes; a claim about another measure fails") {
    val (p, ev) = evidence("Who are the bridge researchers?", Vector.empty)
    val e = ev.facts.collectFirst {
      case (id, f)
          if f.fact == FactKind.BridgeValue && f.id(FactKeys.Researcher).contains(Edsger) =>
        id
    }.get
    val ok = verify(
      p,
      ev,
      DraftClaim(
        s"$Edsger has PARTICIPATION_COEFFICIENT 0.62.",
        Vector(e),
        Vector(
          a(
            ClaimCheckKind.BridgeScore,
            e,
            Some(Edsger),
            field = Some("PARTICIPATION_COEFFICIENT"),
            value = Some(0.62)
          )
        )
      )
    ).reviews.head
    ok.verification.status shouldBe VerificationStatus.Verified
    ok.shownText shouldBe Some(
      s"Researcher $Edsger has bridge measure PARTICIPATION_COEFFICIENT 0.6200 in window $Window."
    )
    verify(
      p,
      ev,
      DraftClaim(
        s"$Edsger has betweenness 0.62.",
        Vector(e),
        Vector(
          a(
            ClaimCheckKind.BridgeScore,
            e,
            Some(Edsger),
            field = Some("APPROXIMATE_BETWEENNESS"),
            value = Some(0.62)
          )
        )
      )
    ).reviews.head.verification.status should not be VerificationStatus.Verified
  }

  test(
    "identity: another researcher ID or another name conflicts; titles have no supporting evidence"
  ) {
    val (p, ev) = evidence("How many coauthors does Ada Lovelace have?", Vector(Ada))
    val identity = new FactSupport(config)
    val res = new ResearcherResolverAgent(new FakeDirectory(), config)
      .resolveOne(p.plan.queryId, 0, "Ada Lovelace")
      .toOption
      .get
    val withId = EvidenceBuilderAgent
      .build(
        config,
        p.plan.queryId,
        Vector(identity.identity(res, res.candidates.head)),
        SemanticOutcome(Vector.empty, None, Vector.empty, Map.empty, Vector.empty),
        Vector.empty
      )
      .toOption
      .get
    val id = withId.graphEvidenceIds.head
    verify(
      p,
      withId,
      DraftClaim(
        "Resolved.",
        Vector(id),
        Vector(a(ClaimCheckKind.ResearcherIdentity, id, Some(Ada), text = Some("Ada Lovelace")))
      )
    ).reviews.head.verification.status shouldBe VerificationStatus.Verified
    verify(
      p,
      withId,
      DraftClaim(
        "Resolved.",
        Vector(id),
        Vector(a(ClaimCheckKind.ResearcherIdentity, id, Some(Grace)))
      )
    ).reviews.head.verification.status shouldBe VerificationStatus.Contradicted
    verify(
      p,
      withId,
      DraftClaim(
        "Resolved.",
        Vector(id),
        Vector(a(ClaimCheckKind.ResearcherIdentity, id, Some(Ada), text = Some("Grace Hopper")))
      )
    ).reviews.head.verification.status shouldBe VerificationStatus.Contradicted
    verify(
      p,
      ev,
      DraftClaim(
        "A title.",
        Vector(adaCount),
        Vector(a(ClaimCheckKind.PublicationTitle, adaCount, text = Some("Notes")))
      )
    ).reviews.head.verification.status should not be VerificationStatus.Verified
  }

  test("verification is deterministic and re-verifiable from the bundle alone") {
    val d = ruleDraft(breadthPlan, breadthEv)
    val one = ClaimVerificationAgent.verify(config, breadthPlan.plan.queryId, breadthEv.bundle, d)
    val roundTrip =
      Json.decode[EvidenceBundle](Json.encode(breadthEv.bundle).toOption.get).toOption.get
    val two = ClaimVerificationAgent.verify(config, breadthPlan.plan.queryId, roundTrip, d)
    one.map(_.report) shouldBe two.map(_.report)
    one.map(_.records) shouldBe two.map(_.records)
  }

  test("every graph evidence item carries provenance to the source records and the Spark run") {
    breadthEv.bundle.items.foreach { i =>
      i.provenance.sources should not be empty
      i.provenance.pipelineRunId shouldBe SparkRun
    }
    breadthEv.graphRunIds shouldBe Vector(SparkRun)
  }
}
