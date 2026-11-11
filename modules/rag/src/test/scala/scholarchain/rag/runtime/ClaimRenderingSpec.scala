package scholarchain.rag.runtime

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.core.ports.ObjectRef

/**
 * Human decision 16: the text a user sees is RENDERED from the statements that passed against the
 * bundle, one fixed template per statement kind; the model's own text is kept in the audit and the
 * verification report only. The first block replays every wording bypass of code review #2 (STATE
 * "Step e review #2": HIGH-1, HIGH-2, MEDIUM-3) and asserts the SHOWN text is exactly the
 * deterministic rendering and holds none of the model's smuggled words.
 */
class ClaimRenderingSpec extends AnyFunSuite with Matchers {
  import RuntimeFixtures.*

  private val noSemantic =
    SemanticOutcome(Vector.empty, None, Vector.empty, Map.empty, Vector.empty)

  /** Agent evidence for a question, plus resolved identity records for `names`. */
  private def evidence(
      question: String,
      researchers: Vector[String],
      names: Vector[String] = Vector.empty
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
    val resolver = new ResearcherResolverAgent(new FakeDirectory(), config)
    val support = new FactSupport(config)
    val identities = names.zipWithIndex.map { (n, i) =>
      val r = resolver.resolveOne(p.plan.queryId, i, n).toOption.get
      support.identity(r, r.candidates.head)
    }
    val ev = EvidenceBuilderAgent
      .build(config, p.plan.queryId, identities ++ out.facts, noSemantic, out.gaps)
      .fold(e => throw new AssertionError(e), identity)
    (p, ev)
  }

  private def outcome(p: PlannedQuery, ev: EvidencePackage, cs: DraftClaim*): VerificationOutcome =
    ClaimVerificationAgent
      .verify(config, p.plan.queryId, ev.bundle, DraftAnswer(cs.toVector))
      .fold(e => throw new AssertionError(e), identity)

  private def one(p: PlannedQuery, ev: EvidencePackage, c: DraftClaim): ClaimReview =
    outcome(p, ev, c).reviews.head

  private def a(
      kind: ClaimCheckKind,
      ev: String,
      subject: Option[String] = None,
      obj: Option[String] = None,
      field: Option[String] = None,
      value: Option[Double] = None,
      text: Option[String] = None,
      window: Option[String] = None
  ) = ClaimAssertion(kind, ev, subject, obj, field, value, text, window)

  private def factId(ev: EvidencePackage)(p: GraphFact => Boolean): String =
    ev.facts.toVector.sortBy(_._1).collectFirst { case (id, f) if p(f) => id }.get

  private def countId(ev: EvidencePackage, r: String): String =
    factId(ev)(f =>
      f.fact == FactKind.MetricValue && f.id(FactKeys.Researcher).contains(r) &&
        f.text(FactKeys.Metric).contains(CollaborationMetric.DistinctCoauthorCount.wire)
    )

  private def ruleDraft(p: PlannedQuery, ev: EvidencePackage): DraftAnswer = {
    val (data, _) =
      new AnswerSynthesisAgent(new LocalRuleModel(), config).requestData(p, ev, Vector.empty)
    Json
      .decode[DraftAnswer](ujson.write(LocalRuleModel.synthesize(data)))
      .fold(e => throw new AssertionError(e.message), identity)
  }

  /** The ranking bundle (no names resolved) plus the identities of Ada and Grace. */
  private lazy val ranked = evidence(
    "Who has the most distinct coauthors?",
    Vector.empty,
    Vector("Ada Lovelace", "Grace Hopper")
  )

  /** The ranking bundle with no identity at all (MEDIUM-3). */
  private lazy val bare = evidence("Who has the most distinct coauthors?", Vector.empty)

  private def adaShown(withName: Boolean): String =
    (if (withName) s"Ada Lovelace ($Ada)" else s"Researcher $Ada") +
      s" has 12 distinct coauthors (DISTINCT_COAUTHOR_COUNT) in window $Window."

  /** A claim whose only statement is Ada's true count, with the model's `text`. */
  private def adaCountClaim(ev: EvidencePackage, text: String): DraftClaim = {
    val id = countId(ev, Ada)
    DraftClaim(
      text,
      Vector(id),
      Vector(a(ClaimCheckKind.CoauthorCount, id, Some(Ada), value = Some(12.0)))
    )
  }

  /** The shown text is exactly `expected` and holds none of `smuggled` (case-insensitive). */
  private def shownExactly(r: ClaimReview, expected: String, smuggled: String*): Unit = {
    r.shownText shouldBe Some(expected)
    // IDs are removed first: a 64-hex ID may hold letters such as "ada" or digits such as "12".
    val low = Vector(Ada, Grace, Edsger, Barbara, Donald, CommA, CommE, Cc1, Cc2)
      .foldLeft(expected)((t, id) => t.replace(id, "<id>"))
      .toLowerCase(java.util.Locale.ROOT)
    smuggled.foreach(s => low should not include s.toLowerCase(java.util.Locale.ROOT))
  }

  // ---- HIGH-1: wording tricks in the model text ----------------------------------------------

  test("HIGH-1: underscore, colon and slash tokens never reach the shown text") {
    val (p, ev) = ranked
    Vector(
      "Ada Lovelace is the top-ranked/most-cited researcher, with 12 coauthors.",
      "Ada Lovelace is the most_connected researcher (12).",
      "Ada Lovelace: top:ranked, most/cited, 12 coauthors."
    ).foreach { t =>
      withClue(t) {
        val r = one(p, ev, adaCountClaim(ev, t))
        r.verification.status shouldBe VerificationStatus.Verified
        shownExactly(r, adaShown(withName = true), "top", "ranked", "most", "cited", "connected")
        r.modelText shouldBe t
      }
    }
  }

  test("HIGH-1: '#'-words, spaced letters and zero-width-split words never reach the shown text") {
    val (p, ev) = ranked
    Vector(
      "Ada Lovelace is #most connected, #1 overall.",
      "Ada Lovelace is t o p with 12 coauthors.",
      "Ada Lovelace is the m​ost connec​ted researcher.",
      "Ada Lovelace ranks fir​st."
    ).foreach { t =>
      withClue(t) {
        val r = one(p, ev, adaCountClaim(ev, t))
        shownExactly(r, adaShown(withName = true), "#", "most", "t o p", "first", "​", "rank")
      }
    }
  }

  test("HIGH-1: an identity statement carrying a value or a field fails and shows nothing") {
    val (p, ev) = ranked
    val idAda = factId(ev)(f =>
      f.fact == FactKind.ResearcherIdentity && f.id(FactKeys.Researcher).contains(Ada)
    )
    Vector(
      (
        "Ada Lovelace is the #1 researcher.",
        a(ClaimCheckKind.ResearcherIdentity, idAda, Some(Ada), value = Some(1.0))
      ),
      (
        "Ada Lovelace works with 12 researchers.",
        a(
          ClaimCheckKind.ResearcherIdentity,
          idAda,
          Some(Ada),
          field = Some("size"),
          value = Some(12.0)
        )
      ),
      (
        "Ada Lovelace leads the largest group.",
        a(ClaimCheckKind.ResearcherIdentity, idAda, Some(Ada), field = Some("size"))
      )
    ).foreach { (t, s) =>
      withClue(t) {
        val r = one(p, ev, DraftClaim(t, Vector(idAda), Vector(s)))
        r.verification.status shouldBe VerificationStatus.Unsupported
        r.verification.action shouldBe ClaimAction.Removed
        r.shownText shouldBe None
        r.failedDetails.mkString(" ") should include(
          "an identity statement carries only a researcher ID and a name"
        )
      }
    }
    // The bare identity statement is shown, as the identity template, and only that.
    val r = one(
      p,
      ev,
      DraftClaim(
        "Ada Lovelace, the #1 researcher with 12 researchers.",
        Vector(idAda),
        Vector(a(ClaimCheckKind.ResearcherIdentity, idAda, Some(Ada), text = Some("Ada Lovelace")))
      )
    )
    shownExactly(
      r,
      s"Ada Lovelace is resolved to researcher $Ada under identity policy $Policy; its identity " +
        "confidence 0.9000 is an uncalibrated score, not a probability.",
      "#1",
      "12"
    )
  }

  test("HIGH-1: non-ASCII digits and '12k' in the text change nothing that is shown") {
    val (p, ev) = ranked
    Vector(
      "Ada Lovelace has ١٢ coauthors.",
      "Ada Lovelace has 12k coauthors.",
      "Ada Lovelace has １２ coauthors."
    ).foreach { t =>
      withClue(t) {
        shownExactly(
          one(p, ev, adaCountClaim(ev, t)),
          adaShown(withName = true),
          "١",
          "12k",
          "１"
        )
      }
    }
    // A statement of 12000 for "12k" is contradicted by the stored 12 and removed.
    val id = countId(ev, Ada)
    val r = one(
      p,
      ev,
      DraftClaim(
        "Ada Lovelace has 12k coauthors.",
        Vector(id),
        Vector(a(ClaimCheckKind.CoauthorCount, id, Some(Ada), value = Some(12000.0)))
      )
    )
    r.verification.status shouldBe VerificationStatus.Contradicted
    r.shownText shouldBe None
  }

  // ---- HIGH-2: values are shown under the researcher or group the evidence names -------------

  test("HIGH-2: another researcher's value via an explicit subjectId is shown under its owner") {
    val (p, ev) = ranked
    val graceCount = countId(ev, Grace)
    val r = one(
      p,
      ev,
      DraftClaim(
        "Ada Lovelace has 9 distinct coauthors.",
        Vector(graceCount),
        Vector(a(ClaimCheckKind.CoauthorCount, graceCount, Some(Grace), value = Some(9.0)))
      )
    )
    r.verification.status shouldBe VerificationStatus.Verified
    shownExactly(
      r,
      s"Grace Hopper ($Grace) has 9 distinct coauthors (DISTINCT_COAUTHOR_COUNT) in window $Window.",
      "Ada",
      "Lovelace",
      Ada
    )
    // Naming Ada as the subject of Grace's value fails, and nothing is shown.
    val wrong = one(
      p,
      ev,
      DraftClaim(
        "Ada Lovelace has 9 distinct coauthors.",
        Vector(graceCount),
        Vector(a(ClaimCheckKind.CoauthorCount, graceCount, Some(Ada), value = Some(9.0)))
      )
    )
    wrong.verification.action shouldBe ClaimAction.Removed
    wrong.shownText shouldBe None
  }

  test("HIGH-2: a group value of an unrelated community is shown as that community's only") {
    val (p, ev) = evidence(
      "Which community does Edsger Dijkstra belong to?",
      Vector(Edsger),
      Vector("Ada Lovelace")
    )
    val summaryE = factId(ev)(f =>
      f.fact == FactKind.CommunitySummary && f.id(FactKeys.Community).contains(CommE)
    )
    val r = one(
      p,
      ev,
      DraftClaim(
        "Ada Lovelace's own community has 4 members.",
        Vector(summaryE),
        Vector(
          a(
            ClaimCheckKind.Community,
            summaryE,
            Some(CommE),
            field = Some("size"),
            value = Some(4.0)
          )
        )
      )
    )
    shownExactly(r, s"Community $CommE has 4 members in window $Window.", "Ada", "Lovelace", Ada)
    // The same value with Ada as its subject is not hers, so it fails and nothing is shown.
    val wrong = one(
      p,
      ev,
      DraftClaim(
        "Ada Lovelace's own community has 4 members.",
        Vector(summaryE),
        Vector(
          a(ClaimCheckKind.Community, summaryE, Some(Ada), field = Some("size"), value = Some(4.0))
        )
      )
    )
    wrong.verification.action shouldBe ClaimAction.Removed
    wrong.shownText shouldBe None
    wrong.failedDetails.mkString(" ") should include("another community")
  }

  // ---- MEDIUM-3: unresolved-name ranking answers ---------------------------------------------

  test("MEDIUM-3: in a ranking answer with no identity, name words of the text are never shown") {
    val (p, ev) = bare
    Vector(
      "lena fischer has the most coauthors.",
      "Dr. Fischer is number one with 12.",
      "Mira Okafor (top_ranked) has 12 coauthors."
    ).foreach { t =>
      withClue(t) {
        shownExactly(
          one(p, ev, adaCountClaim(ev, t)),
          adaShown(withName = false),
          "lena",
          "fischer",
          "mira",
          "okafor",
          "dr.",
          "most",
          "number one"
        )
      }
    }
  }

  // ---- one template per kind -------------------------------------------------------------------

  /** The shown text of the rule-model claim citing the first fact that matches `p`. */
  private def ruleShown(
      question: String,
      researchers: Vector[String],
      names: Vector[String] = Vector.empty
  )(p: GraphFact => Boolean): String = {
    val (pq, ev) = evidence(question, researchers, names)
    val id = factId(ev)(p)
    val c = ruleDraft(pq, ev).claims.find(_.evidenceIds.contains(id)).get
    val r = one(pq, ev, c)
    withClue(r.failedDetails)(r.verification.status shouldBe VerificationStatus.Verified)
    r.shownText.get
  }

  test("template: identity, coauthor count and ranking position") {
    val text = ruleShown("How many coauthors does Ada Lovelace have?", Vector(Ada)) { f =>
      f.fact == FactKind.MetricValue &&
      f.text(FactKeys.Metric).contains(CollaborationMetric.DistinctCoauthorCount.wire)
    }
    text shouldBe adaShown(withName = false) +
      s" Researcher $Ada is at position 1 of the returned DISTINCT_COAUTHOR_COUNT ranking in window $Window."
  }

  test("template: team size") {
    val text = ruleShown("Which researcher joined the largest team?", Vector.empty) { f =>
      f.fact == FactKind.MetricValue && f.id(FactKeys.Researcher).contains(Grace)
    }
    text should startWith(
      s"Researcher $Grace has at most 8 coauthors on one paper (MAXIMUM_COAUTHORS_ON_ONE_PAPER) in window $Window."
    )
  }

  test("template: path, path hops and hop count") {
    val text = ruleShown(
      "What is the shortest path between Ada Lovelace and Barbara Liskov?",
      Vector(Ada, Barbara),
      Vector("Ada Lovelace", "Barbara Liskov")
    )(_.fact == FactKind.Path)
    text should startWith(
      s"The shortest coauthorship path from Ada Lovelace ($Ada) to Barbara Liskov ($Barbara) has 2 hop(s) in window $Window: " +
        s"Ada Lovelace ($Ada) -> researcher $Edsger -> Barbara Liskov ($Barbara)."
    )
    text should include(
      s"Ada Lovelace ($Ada) and researcher $Edsger are consecutive on the shortest coauthorship path"
    )
  }

  test("template: direct tie with its supporting works, and no direct tie") {
    val tie = ruleShown("Did Ada Lovelace collaborate with Grace Hopper?", Vector(Ada, Grace))(
      _.fact == FactKind.DirectTie
    )
    tie should include(s"Researcher $Ada and researcher $Grace share a coauthorship edge")
    tie should include(s"Supporting works: $Work1, $Work2.")
    tie should include(s"Researcher $Ada and researcher $Grace have 4 joint publications")
    tie should include(s"Researcher $Ada and researcher $Grace first published together in 2024.")
    val none = ruleShown("Did Ada Lovelace collaborate with Barbara Liskov?", Vector(Ada, Barbara))(
      _.fact == FactKind.NoDirectTie
    )
    none should startWith(s"No coauthorship edge links researcher $Ada and researcher $Barbara")
    none should not include "share"
  }

  test("template: community summary, membership and component") {
    val summary =
      ruleShown("Which community does Edsger Dijkstra belong to?", Vector(Edsger))(f =>
        f.fact == FactKind.CommunitySummary && f.id(FactKeys.Community).contains(CommE)
      )
    summary should startWith(s"Community $CommE has 4 members in window $Window.")
    val component = ruleShown("Which connected component is Donald Knuth in?", Vector(Donald))(
      _.fact == FactKind.ComponentMembership
    )
    component should startWith(
      s"Researcher $Donald belongs to connected component $Cc2 in window $Window. " +
        s"Connected component $Cc2 of researcher $Donald has 2 researchers in window $Window."
    )
  }

  test("template: bridge score and the direct degree next to it") {
    val text = ruleShown("Who are the bridge researchers?", Vector.empty) { f =>
      f.fact == FactKind.BridgeValue && f.id(FactKeys.Researcher).contains(Edsger)
    }
    text should include(s"Researcher $Edsger has bridge measure ")
    text should include(
      s"Researcher $Edsger has direct degree 7 (direct coauthors, not a bridge measure) in window $Window."
    )
  }

  test("template: time window and temporal deltas") {
    val text = ruleShown(
      "How did Ada Lovelace's collaboration change from 2023 to 2024?",
      Vector(Ada)
    )(_.fact == FactKind.TemporalDelta)
    text should startWith(s"Researcher $Ada is compared between window $Prev and window $Next.")
    text should include(
      s"From window $Prev to window $Next, the distinct coauthor count (DISTINCT_COAUTHOR_COUNT) of researcher $Ada changed by +3."
    )
  }

  test("template: numeric values of the component summary") {
    val text = ruleShown("How many connected components are there?", Vector.empty)(
      _.fact == FactKind.ComponentWindowSummary
    )
    text shouldBe
      s"The coauthorship graph has 40 researchers in window $Window. " +
      s"The coauthorship graph has 5 connected components in window $Window. " +
      s"The largest connected component has 30 researchers in window $Window."
  }

  test("templates from synthetic facts: works are bounded, unknown keys and titles never render") {
    val ev = "ev:" + "1" * 64
    val works = (1 to 13).toVector.map(i => s"dblp:conf/example/Paper$i")
    val tie = GraphFact.of(
      FactKind.DirectTie,
      Some(Window),
      ids = Map(FactKeys.Researcher -> Ada, FactKeys.ResearcherB -> Grace),
      numbers = Map(FactKeys.JointPublications -> 13.0),
      lists = Map(FactKeys.Works -> works)
    )
    val names = BundleNames(Map(Ada -> ("Ada Lovelace", "ev:" + "2" * 64)))
    val hop = ClaimRenderer
      .render(a(ClaimCheckKind.PathHop, ev, Some(Grace), Some(Ada)), tie, ev, names)
      .toOption
      .get
    hop.text shouldBe
      s"Ada Lovelace ($Ada) and researcher $Grace share a coauthorship edge in window $Window. " +
      s"Supporting works: ${works.take(10).mkString(", ")} and 3 more."
    // The name's identity item is part of the shown claim's evidence.
    hop.evidenceIds shouldBe Vector(ev, "ev:" + "2" * 64)
    ClaimRenderer
      .render(a(ClaimCheckKind.NumericValue, ev, field = Some("most_connected")), tie, ev, names)
      .isLeft shouldBe true
    ClaimRenderer
      .render(a(ClaimCheckKind.PublicationTitle, ev, text = Some("A title")), tie, ev, names)
      .isLeft shouldBe true
  }

  test("template: a stored identity number renders under its own fixed phrase") {
    val (p, ev) = ranked
    val idAda = factId(ev)(f =>
      f.fact == FactKind.ResearcherIdentity && f.id(FactKeys.Researcher).contains(Ada)
    )
    val fact = GraphFact.fromItem(ev.item(idAda).get).toOption.get
    fact.number("candidateCount") shouldBe Some(1.0)
    val r = one(
      p,
      ev,
      DraftClaim(
        "x",
        Vector(idAda),
        Vector(
          a(
            ClaimCheckKind.NumericValue,
            idAda,
            Some(Ada),
            field = Some("candidateCount"),
            value = Some(1.0)
          )
        )
      )
    )
    r.shownText shouldBe Some("The question's name had 1 candidate(s) above the similarity floor.")
  }

  test("a statement that verifies but has no template FAILS, so its claim is not shown") {
    // A verified number of a key no template phrases: the check is FAILED with the reason.
    val ev = "ev:" + "3" * 64
    val fact = GraphFact.of(
      FactKind.CommunitySummary,
      Some(Window),
      ids = Map(FactKeys.Community -> CommE),
      numbers = Map("mostConnectedScore" -> 7.0)
    )
    ClaimVerificationAgent
      .compare(
        a(
          ClaimCheckKind.Community,
          ev,
          Some(CommE),
          field = Some("mostConnectedScore"),
          value = Some(7.0)
        ),
        fact
      )
      ._1 shouldBe CheckOutcome.Passed
    ClaimRenderer
      .render(
        a(
          ClaimCheckKind.Community,
          ev,
          Some(CommE),
          field = Some("mostConnectedScore"),
          value = Some(7.0)
        ),
        fact,
        ev,
        BundleNames(Map.empty)
      ) shouldBe Left("no fixed template renders this key of a COMMUNITY_SUMMARY record")
  }

  // ---- determinism and where the model's text goes --------------------------------------------

  test("two renders of the same bundle and statements are byte-identical, whatever the texts") {
    val (p, ev) = ranked
    val d = ruleDraft(p, ev)
    val reworded =
      DraftAnswer(d.claims.zipWithIndex.map((c, i) => c.copy(text = s"MODEL-TEXT-$i most_top #1")))
    def answer(draft: DraftAnswer): String = {
      val vo = ClaimVerificationAgent
        .verify(config, p.plan.queryId, ev.bundle, draft)
        .fold(e => throw new AssertionError(e), identity)
      val an = AnswerComposer
        .compose(
          config,
          p,
          ev,
          vo,
          Map("answer_synthesis" -> "m"),
          Map("answer-synthesis" -> "1.1.0")
        )
        .fold(e => throw new AssertionError(e), identity)
      Json.encode(an).toOption.get
    }
    val first = answer(d)
    answer(d) shouldBe first
    // The model's texts differ; what is shown does not.
    answer(reworded) shouldBe first
    first should not include "MODEL-TEXT"
  }

  test("the model's text is in the report records and the draft only, never in the answer") {
    val marker = "ZQX model wording: top_ranked #1 most-cited"
    val rules = new LocalRuleModel()
    val llm = new ScriptedLlmPort(
      rules.model,
      r =>
        rules.respond(r).map { out =>
          if (r.promptName != PromptRegistry.SynthesisName) out
          else {
            val j = ujson.read(out)
            j("claims").arr.foreach(c => c("text") = marker)
            ujson.write(j)
          }
        }
    )
    val w = world()
    val res =
      workflow(w, llm)
        .run(queryId(140), "How many coauthors does Ada Lovelace have?")
        .fold(e => throw new AssertionError(e), identity)
    res.outcome shouldBe QueryOutcome.Answered
    val answerJson = Json.encode(res.answer.get).toOption.get
    answerJson should not include "ZQX"
    answerJson should not include "top_ranked"
    res.answer.get.claims.foreach(_.text should not include "ZQX")
    // The report keeps what the model wrote beside what was shown.
    val records = res.verification.get.records
    records should not be empty
    records.foreach { rec =>
      rec.modelText shouldBe marker
      rec.modelTextHash shouldBe scholarchain.core.ids.StableIds.textHash(marker)
    }
    records.flatMap(_.shownText) shouldBe res.answer.get.claims.map(_.text)
    res.draft.get.claims.map(_.text).distinct shouldBe Vector(marker)
    // The persisted audit holds the answer hash, never the model text.
    val stored = w.audits
      .get(ObjectRef(config.auditBucket, AuditStage.objectKey(queryId(140))), None)
      .toOption
      .get
    stored.content.utf8 should not include "ZQX"
  }

  // ---- LOW-4: auditPersisted ----------------------------------------------------------------------

  test("LOW-4: complete only when the audit object was actually written") {
    val w = world()
    val res = workflow(w)
      .run(queryId(141), "How many coauthors does Ada Lovelace have?")
      .fold(e => throw new AssertionError(e), identity)
    res.auditWrite.auditPersisted shouldBe true
    res.auditWrite.complete shouldBe true
    // No audit store configured: nothing is written, so the audit is not complete.
    val noStore = new CollaborationWorkflow(
      w.ports.copy(auditObjects = None),
      config,
      new LocalRuleModel(),
      new RuntimeClock.Stepping(0L, 1L)
    ).run(queryId(142), "How many coauthors does Ada Lovelace have?")
      .fold(e => throw new AssertionError(e), identity)
    noStore.auditWrite.errors shouldBe empty
    noStore.auditWrite.auditPersisted shouldBe false
    noStore.auditWrite.complete shouldBe false
    // The same query ID again: the store reports a conflict, so it is not persisted either.
    val again = workflow(w)
      .run(queryId(141), "Who has the most distinct coauthors?")
      .fold(e => throw new AssertionError(e), identity)
    again.auditWrite.auditPersisted shouldBe false
    again.auditWrite.complete shouldBe false
  }
}
