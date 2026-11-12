package scholarchain.rag.runtime

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.core.ids.StableIds
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.core.validation.Validation

/**
 * Phase 10, step d (review findings L3 and N1, human decision 6; VerificationReport and QueryAudit
 * version 2): the persisted verification records the action the answer actually applied, the hash
 * of the RENDERED shown text and the answer ordinal; the audit records one entry per drafted claim;
 * the composer's notes follow the status; and the audit stage writes the evidence index after the
 * bundle (human decision 4).
 *
 * Expected values are derived from the answer the user sees (its claim texts and their count of
 * sentences), not from the renderer's own split (review finding L4).
 */
class ShownActionPersistenceSpec extends AnyFunSuite with Matchers {
  import RuntimeFixtures.*

  private val noSemantic =
    SemanticOutcome(Vector.empty, None, Vector.empty, Map.empty, Vector.empty)

  private val SentenceEnd = "and 3 more."

  private val pairs = Vector(
    Ada -> Grace,
    Ada -> Edsger,
    Grace -> Edsger,
    Edsger -> Barbara,
    Barbara -> Alan,
    Alan -> Donald
  )

  private def hop(ev: String, x: String, y: String) =
    ClaimAssertion(ClaimCheckKind.PathHop, ev, Some(x), Some(y), None, None, None, None)

  /**
   * A bundle of six real direct-tie items, each with 13 supporting works, so each verified hop
   * renders one sentence of about 450 characters and six of them exceed the claim text limit.
   */
  private lazy val tieBundle: (PlannedQuery, EvidencePackage, Vector[String]) = {
    val p = planned("Who has the most distinct coauthors?", 930)
    val support = new FactSupport(config)
    val facts = pairs.zipWithIndex.map { case ((x, y), k) =>
      val works =
        (1 to 13).toVector.map(i => scholarchain.rag.embedding.RagFixtures.workId(k * 100 + i))
      support
        .graphFact(
          GraphFact.of(
            FactKind.DirectTie,
            Some(Window),
            ids = Map(FactKeys.Researcher -> x, FactKeys.ResearcherB -> y),
            numbers = Map(FactKeys.JointPublications -> 13.0),
            lists = Map(FactKeys.Works -> works)
          ),
          EvidenceType.GraphPath,
          x,
          SparkRun,
          graphPath = Some(Vector(x, y)),
          workIds = works
        )
        .fold(e => throw new AssertionError(e), identity)
    }
    val ev = EvidenceBuilderAgent
      .build(config, p.plan.queryId, facts, noSemantic, Vector.empty)
      .fold(e => throw new AssertionError(e), identity)
    // The item of hop k, found by its pair, independently of the bundle order.
    val ids = pairs.map { (x, y) =>
      ev.facts.collectFirst {
        case (id, f)
            if f.id(FactKeys.Researcher).contains(x) && f.id(FactKeys.ResearcherB).contains(y) =>
          id
      }.get
    }
    (p, ev, ids)
  }

  private val LongModelText = "MODEL-DRAFT-LONG-VERIFIED"
  private val PartialModelText = "MODEL-DRAFT-LONG-PARTIAL"

  /**
   * Draft order: 0 a VERIFIED claim too long to show whole; 1 an UNSUPPORTED claim (its one hop is
   * about another pair); 2 a VERIFIED one-hop claim; 3 a PARTIALLY_SUPPORTED claim too long to show
   * whole (six true hops and one about another pair).
   */
  private lazy val draft: DraftAnswer = {
    val ids = tieBundle._3
    val all = pairs.zip(ids).map { case ((x, y), id) => hop(id, x, y) }
    DraftAnswer(
      Vector(
        DraftClaim(LongModelText, ids, all),
        DraftClaim("MODEL-DRAFT-WRONG-PAIR", Vector(ids(0)), Vector(hop(ids(0), Grace, Donald))),
        DraftClaim("MODEL-DRAFT-SHORT", Vector(ids(0)), Vector(hop(ids(0), Ada, Grace))),
        DraftClaim(PartialModelText, ids, all :+ hop(ids(0), Grace, Donald))
      )
    )
  }

  private lazy val outcome: VerificationOutcome = {
    val (p, ev, _) = tieBundle
    ClaimVerificationAgent
      .verify(config, p.plan.queryId, ev.bundle, draft)
      .fold(e => throw new AssertionError(e), identity)
  }

  private lazy val answer: AnswerResponse = {
    val (p, ev, _) = tieBundle
    AnswerComposer
      .compose(
        config,
        p,
        ev,
        outcome,
        Map("answer_synthesis" -> "m"),
        Map("answer-synthesis" -> "1.1.0")
      )
      .fold(e => throw new AssertionError(e), identity)
  }

  private def sentences(text: String): Int =
    text.split(java.util.regex.Pattern.quote(SentenceEnd), -1).length - 1

  test("L3: a VERIFIED claim shown only in part is persisted as WEAKENED, not KEPT") {
    val r = outcome.report.results
    r.map(_.status) shouldBe Vector(
      VerificationStatus.Verified,
      VerificationStatus.Unsupported,
      VerificationStatus.Verified,
      VerificationStatus.PartiallySupported
    )
    r.map(_.action) shouldBe Vector(
      ClaimAction.Weakened,
      ClaimAction.Removed,
      ClaimAction.Kept,
      ClaimAction.Weakened
    )
    // The user sees fewer than the six verified sentences of claim 0, each whole.
    val shown0 = answer.claims(0).text
    shown0.length should be <= ClaimRenderer.MaxClaimTextChars
    sentences(shown0) should (be > 0 and be < pairs.size)
    shown0 should endWith(SentenceEnd)
    // The report round-trips and passes its own validator, with the version 2 shape.
    outcome.report.schemaVersion shouldBe VerificationReport.family.current
    Validation.validate(outcome.report).isRight shouldBe true
    Json.decode[VerificationReport](Json.encode(outcome.report).toOption.get) shouldBe
      Right(outcome.report)
    outcome.report.verifierVersion shouldBe "rag-verify-v3"
    // The in-memory views agree with the persisted action.
    outcome.reviews.map(_.shownAction) shouldBe r.map(_.action)
    outcome.records.map(_.action) shouldBe r.map(_.action)
    outcome.records.map(_.shownAction) shouldBe r.map(_.action)
  }

  test("N1: shown ordinals are dense 0..k-1 in draft order; a REMOVED claim takes none") {
    val r = outcome.report.results
    r.map(_.shownOrdinal) shouldBe Vector(Some(0), None, Some(1), Some(2))
    r.map(_.shownTextHash.isDefined) shouldBe Vector(true, false, true, true)
    answer.claims.map(_.ordinal) shouldBe Vector(0, 1, 2)
    answer.claims.size shouldBe r.count(_.action.shown)
  }

  test("N1: shownTextHash is the hash of the text shown, and differs from claimTextHash") {
    val r = outcome.report.results
    val shown = r.filter(_.action.shown)
    shown.zip(answer.claims).foreach { (v, c) =>
      v.shownTextHash shouldBe Some(StableIds.textHash(c.text))
      v.shownTextHash should not be Some(v.claimTextHash)
    }
    // claimTextHash stays the hash of the MODEL'S draft text, which is never shown.
    r.map(_.claimTextHash) shouldBe draft.claims.map(c => StableIds.textHash(c.text))
    answer.claims.foreach(_.text should not include "MODEL-DRAFT")
    VerificationReport.againstAnswer(outcome.report, answer) shouldBe empty
    // A report whose hash names another text is refused against the answer.
    val tampered = outcome.report.copy(results =
      r.updated(0, r(0).copy(shownTextHash = Some(StableIds.textHash("something else"))))
    )
    VerificationReport.againstAnswer(tampered, answer) should not be empty
  }

  test("L3: a VERIFIED and WEAKENED claim gets the length note only, never the partial note") {
    val c0 = answer.claims(0)
    val held = pairs.size - sentences(c0.text)
    c0.verificationStatus shouldBe VerificationStatus.Verified
    c0.uncertainty shouldBe Some(AnswerComposer.lengthUncertainty(held, pairs.size))
    c0.uncertainty.get should not include "shown only for the"
    // A KEPT claim has no uncertainty at all.
    answer.claims(1).uncertainty shouldBe None
    // A PARTIALLY_SUPPORTED claim that is also too long gets both notes.
    val c2 = answer.claims(2)
    c2.verificationStatus shouldBe VerificationStatus.PartiallySupported
    val held2 = pairs.size - sentences(c2.text)
    c2.uncertainty.get should include(
      s"shown only for the ${pairs.size} of ${pairs.size + 1} statement(s) the evidence supports"
    )
    c2.uncertainty.get should include(AnswerComposer.lengthUncertainty(held2, pairs.size))
    // L1 wording: a dropped sentence need not be a trailing one.
    answer.uncertainty.get should include(
      "shown only in part, as those of their whole sentences that fit the claim text limit"
    )
    answer.uncertainty.get should not include "leading whole sentences"
  }

  test("a shown claim whose recorded ordinal or shown text disagrees is refused by the composer") {
    val (p, ev, _) = tieBundle
    // Claim 0 is shown at answer ordinal 0; a record that says 1 is refused.
    val rv = outcome.reviews(0)
    rv.verification.shownOrdinal shouldBe Some(0)
    val wrongOrdinal = rv.copy(verification = rv.verification.copy(shownOrdinal = Some(1)))
    AnswerComposer
      .compose(config, p, ev, outcome.copy(reviews = Vector(wrongOrdinal)), Map.empty, Map.empty)
      .isLeft shouldBe true
    // Rendered sentences replaced without settling: the recorded hash names the old text.
    val unsettled = outcome.reviews(0).copy(rendered = outcome.reviews(2).rendered)
    AnswerComposer
      .compose(config, p, ev, outcome.copy(reviews = Vector(unsettled)), Map.empty, Map.empty)
      .isLeft shouldBe true
  }

  test("QueryAudit v2: claims mirror the report, tally the counts and pass againstAnswer") {
    val (p, ev, _) = tieBundle
    val in = AuditInput(
      p.plan.queryId,
      p.plan.question,
      QueryOutcome.Answered,
      Some(p.plan),
      Vector.empty,
      Some(ev),
      Some(outcome.report),
      Some(answer),
      Vector.empty,
      Map.empty,
      Map.empty,
      Map.empty,
      1_700_000_000_000L,
      1_700_000_000_005L,
      Map.empty
    )
    val audit = AuditStage.buildWith(config, in, bundlePersisted = true).toOption.get._1
    audit.schemaVersion shouldBe QueryAudit.family.current
    audit.claims shouldBe ClaimAuditEntry.fromReport(outcome.report)
    audit.claims.map(_.action) shouldBe Vector(
      ClaimAction.Weakened,
      ClaimAction.Removed,
      ClaimAction.Kept,
      ClaimAction.Weakened
    )
    VerificationStatus.values.foreach(s =>
      audit.verificationCounts.getOrElse(s.wire, 0L) shouldBe audit.claims.count(_.status == s)
    )
    QueryAudit.againstAnswer(audit, answer) shouldBe empty
    // Hashes only: neither the model's text nor the shown text is in the audit.
    val json = Json.encode(audit).toOption.get
    json should not include LongModelText
    json should not include PartialModelText
    answer.claims.foreach(c => json should not include c.text)
    // An audit that describes another answer is a contract defect, not a record.
    val other = answer.copy(claims = answer.claims.take(2))
    AuditStage
      .buildWith(config, in.copy(answer = Some(other)), bundlePersisted = true)
      .isLeft shouldBe true
  }

  // ---- The workflow: audit claims and the evidence index ----------------------------------------

  private def run(w: World, n: Int, q: String = "Who has the most distinct coauthors?") =
    workflow(w).run(queryId(n), q).fold(e => throw new AssertionError(e), identity)

  test("workflow: the persisted audit lists every drafted claim and matches the answer") {
    val w = world()
    val res = run(w, 931)
    res.outcome shouldBe QueryOutcome.Answered
    val report = res.verification.get.report
    res.audit.claims shouldBe ClaimAuditEntry.fromReport(report)
    res.audit.claims.size shouldBe res.draft.get.claims.size
    res.audit.claims.count(_.action.shown) shouldBe res.answer.get.claims.size
    VerificationStatus.values.foreach(s =>
      res.audit.verificationCounts.getOrElse(s.wire, 0L) shouldBe res.audit.claims.count(
        _.status == s
      )
    )
    QueryAudit.againstAnswer(res.audit, res.answer.get) shouldBe empty
    VerificationReport.againstAnswer(report, res.answer.get) shouldBe empty
    res.audit.metricVersions("verifierVersion") shouldBe "rag-verify-v3"
    // An identity abstention runs no verifier, so it records no claim.
    val abstained = run(world(), 932, "How many coauthors does Alan Turing have?")
    abstained.outcome shouldBe QueryOutcome.AbstainedIdentity
    abstained.audit.claims shouldBe empty
  }

  test("evidence index: one entry per bundle item, written after the bundle and before the audit") {
    var seen = Vector.empty[(Boolean, Boolean)]
    val holder = new Array[World](1)
    val index = new FakeEvidenceIndex(onWrite =
      e =>
        seen = seen :+ ((
          holder(0).bundles.rows.contains(e.bundleId),
          holder(0).audits.objects.contains((config.auditBucket, AuditStage.objectKey(e.queryId)))
        ))
    )
    val w = world().copy(index = index)
    holder(0) = w
    val res = run(w, 933)
    res.outcome shouldBe QueryOutcome.Answered
    val bundle = res.evidence.get.bundle
    val stored = w.bundles.rows(bundle.bundleId)
    index.rows.size shouldBe bundle.items.size
    index.rows.keySet shouldBe bundle.items.map(i => (i.evidenceId, bundle.bundleId)).toSet
    index.rows.values.foreach { e =>
      EvidenceIndex.againstBundle(e, stored) shouldBe empty
      Validation.validate(e).isRight shouldBe true
      e.queryId shouldBe queryId(933)
      e.indexedAt shouldBe res.audit.completedAt
      e.provenance.pipelineRunId shouldBe RuntimeRun
      e.provenance.transformationId shouldBe RuntimeTransformations.IndexEvidence
    }
    // Every entry was written with the bundle already stored and the audit not yet written.
    seen.size shouldBe bundle.items.size
    seen.distinct shouldBe Vector((true, false))
    res.auditWrite.indexEntries shouldBe bundle.items.size
    res.auditWrite.indexPersisted shouldBe true
    res.auditWrite.errors shouldBe empty
    res.auditWrite.complete shouldBe true
  }

  test("evidence index: a failed entry write leaves the audit written but incomplete") {
    var n = 0
    val index = new FakeEvidenceIndex(failWhen = _ => { n += 1; n == 2 })
    val w = world().copy(index = index)
    val res = run(w, 934)
    res.outcome shouldBe QueryOutcome.Answered
    res.answer should not be empty
    res.auditWrite.auditPersisted shouldBe true
    res.auditWrite.indexPersisted shouldBe false
    res.auditWrite.indexEntries shouldBe res.evidence.get.bundle.items.size - 1
    res.auditWrite.complete shouldBe false
    res.auditWrite.errors.mkString(" ") should include("evidence index incomplete: 1 of")
  }

  test("evidence index: no index store configured is not fatal and does not mark incomplete") {
    val w = world()
    val res = new CollaborationWorkflow(
      w.ports.copy(evidenceIndex = None),
      config,
      new LocalRuleModel(),
      new RuntimeClock.Stepping(1_700_000_000_000L, 1L)
    ).run(queryId(935), "Who has the most distinct coauthors?")
      .fold(e => throw new AssertionError(e), identity)
    res.outcome shouldBe QueryOutcome.Answered
    res.auditWrite.indexPersisted shouldBe false
    res.auditWrite.indexEntries shouldBe 0
    res.auditWrite.errors shouldBe empty
    res.auditWrite.complete shouldBe true
    w.index.calls shouldBe empty
  }

  test("evidence index: nothing is indexed when the bundle was not persisted") {
    val w = world()
    val res = new CollaborationWorkflow(
      w.ports.copy(bundles = None),
      config,
      new LocalRuleModel(),
      new RuntimeClock.Stepping(1_700_000_000_000L, 1L)
    ).run(queryId(936), "Who has the most distinct coauthors?")
      .fold(e => throw new AssertionError(e), identity)
    w.index.calls shouldBe empty
    res.auditWrite.indexPersisted shouldBe false
    res.auditWrite.complete shouldBe false
    res.auditWrite.errors.mkString(" ") should include("not persisted")
  }

  test("evidence index: a rerun with another stamp is accepted; a foreign stored entry is not") {
    val (_, ev, _) = tieBundle
    val bundle = ev.bundle
    val index = new FakeEvidenceIndex()
    val ports = RuntimePorts(new FakeGraph(), new FakeDirectory(), evidenceIndex = Some(index))
    val persisted = BundleWrite(Some(IdempotencyOutcome.Inserted), Vector.empty)
    val first =
      AuditStage.persistIndex(config, ports, Some(bundle), persisted, "2026-11-11T00:00:00Z")
    first shouldBe IndexWrite(bundle.items.size, persisted = true, Vector.empty)
    val stamps = index.rows.values.map(_.indexedAt).toSet
    // The same bundle indexed again later: CONFLICT on the stamp, read back, the same pointer.
    val again =
      AuditStage.persistIndex(config, ports, Some(bundle), persisted, "2026-11-12T00:00:00Z")
    again shouldBe IndexWrite(bundle.items.size, persisted = true, Vector.empty)
    index.rows.values.map(_.indexedAt).toSet shouldBe stamps
    // A stored entry under the same key that points at another query is refused.
    val k = index.rows.keys.head
    index.rows.update(k, index.rows(k).copy(queryId = queryId(937)))
    val foreign =
      AuditStage.persistIndex(config, ports, Some(bundle), persisted, "2026-11-13T00:00:00Z")
    foreign.persisted shouldBe false
    foreign.entries shouldBe bundle.items.size - 1
    foreign.errors.mkString(" ") should include("conflicts with a stored entry")
    // A bundle that was not persisted is not indexed, and that adds no error here.
    val notPersisted = BundleWrite(None, Vector("evidence bundle not written: x"))
    AuditStage.persistIndex(
      config,
      ports,
      Some(bundle),
      notPersisted,
      "2026-11-14T00:00:00Z"
    ) shouldBe
      IndexWrite.none
  }
}
