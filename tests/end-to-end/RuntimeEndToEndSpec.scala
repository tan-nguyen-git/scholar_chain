package scholarchain.endtoend

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.core.ports.ObjectRef
import scholarchain.rag.runtime.*

/**
 * BOUNDED END-TO-END FIXTURE (stage S12, spec test inventory "at least one end-to-end bounded
 * fixture"): question -> plan -> resolution -> graph evidence -> synthesis -> verification ->
 * answer -> audit, through the production adapters over their SDK fakes, and back: the audit
 * record, the evidence bundle and the query session are read from the stores they were written to
 * and compared with what the workflow returned. Run once on the known graph and once on the DBLP 1k
 * export (cancelled when the export is absent).
 */
final class RuntimeEndToEndSpec extends AnyFunSuite with Matchers {
  import RuntimeWorlds.*

  private def roundTrip(w: World, qid: String, question: String): WorkflowResult = {
    val r = w.workflow().run(qid, question).fold(e => fail(e), identity)
    withClue(s"${r.outcome.wire} ${r.failure.getOrElse("")}") {
      r.outcome shouldBe QueryOutcome.Answered
    }
    val answer = r.answer.get
    val bundle = r.evidence.get.bundle

    // The answer: every claim verified by the deterministic verifier, every claim cites evidence
    // that is in the bundle.
    answer.claims should not be empty
    answer.claims.foreach { c =>
      c.verificationStatus shouldBe VerificationStatus.Verified
      c.evidenceIds should not be empty
      c.evidenceIds.foreach(id => bundle.items.map(_.evidenceId) should contain(id))
    }
    VerificationReport.againstBundle(r.verification.get.report, bundle) shouldBe empty
    // Phase 10 (version 2): the report describes exactly the answer returned.
    r.verification.get.report.schemaVersion shouldBe 2
    VerificationReport.againstAnswer(r.verification.get.report, answer) shouldBe empty

    // The audit record, read back from the S3 adapter, is the one returned, byte for byte in JSON.
    val stored = w.stores.objects
      .get(ObjectRef(w.config.auditBucket, AuditStage.objectKey(qid)), None)
      .fold(e => fail(e.render), identity)
    Json.decode[QueryAudit](stored.content.utf8) shouldBe Right(r.audit)
    r.audit.schemaVersion shouldBe 2
    QueryAudit.againstAnswer(r.audit, answer) shouldBe empty
    stored.content.utf8 shouldBe Json.encode(r.audit).fold(e => fail(e.message), identity)
    w.stores.s3.keys shouldBe Vector(w.config.auditBucket -> AuditStage.objectKey(qid))

    // What the audit holds (spec, Audit stage).
    val a = r.audit
    a.plan.map(_.queryId) shouldBe Some(qid)
    a.resolvedResearcherIds shouldBe r.resolutions.flatMap(_.resolvedResearcherId).distinct
    a.evidenceBundleId shouldBe Some(bundle.bundleId)
    a.evidenceIds shouldBe bundle.items.map(_.evidenceId)
    a.graphRunIds should not be empty
    a.metricVersions.keySet should contain allOf ("graphPolicyVersion", "identityPolicyVersion")
    a.promptVersions shouldBe Map(
      PromptRegistry.PlannerName -> PromptRegistry.PlannerVersion,
      PromptRegistry.SynthesisName -> PromptRegistry.SynthesisVersion
    )
    a.modelVersions.values.toSet shouldBe Set(LocalRuleModel.DefaultModel.label)
    a.llmCalls.map(_.outcome).toSet shouldBe Set(LlmCallOutcome.Accepted)
    a.totalInputTokens.exists(_ > 0L) shouldBe true
    a.verifierVersion shouldBe Some(RuntimeVersions.Verifier)
    a.verificationCounts(VerificationStatus.Verified.wire) shouldBe answer.claims.size.toLong
    // Version 2 per-claim entries: every drafted claim here is VERIFIED and short (one work per
    // known-graph edge, a few DBLP works), so every one is shown whole: KEPT, at answer ordinal i,
    // with the hash of exactly the text shown there. Derived from the decided rule, not from
    // `ClaimAuditEntry.fromReport`.
    a.claims.size shouldBe answer.claims.size
    a.claims.zipWithIndex.foreach { (e, i) =>
      e.status shouldBe VerificationStatus.Verified
      e.action shouldBe ClaimAction.Kept
      e.shownOrdinal shouldBe Some(i)
      e.shownTextHash shouldBe Some(scholarchain.core.ids.StableIds.textHash(answer.claims(i).text))
      answer.claims(i).uncertainty shouldBe None
    }
    a.answerHash shouldBe QueryAudit.answerHashOf(answer).toOption
    // The answer hash is the hash of the canonical JSON the user receives.
    a.answerHash shouldBe Some(
      scholarchain.core.ids.StableIds
        .textHash(Json.encode(answer).fold(e => fail(e.message), identity))
    )
    a.stageLatencyMillis.keySet should contain(AgentRole.Audit.wire)

    // The bundle and the session, read back from the DynamoDB adapters.
    w.stores.bundles.byBundleId(bundle.bundleId) shouldBe Right(Some(bundle))
    w.stores.sessions.byQueryId(qid).map(_.map(_.status)) shouldBe
      Right(Some(QuerySessionStatus.Answered))
    w.stores.sessions.byQueryId(qid).map(_.flatMap(_.evidenceBundleId)) shouldBe
      Right(Some(bundle.bundleId))

    // Phase 10: the evidence index (written after the bundle, before the audit) links every item
    // of the bundle to it, and every entry checks against the stored bundle.
    r.auditWrite.indexPersisted shouldBe true
    r.auditWrite.indexEntries shouldBe bundle.items.size
    bundle.items.foreach { item =>
      val entries =
        w.stores.index.bundlesOf(item.evidenceId, 10).fold(e => fail(e.render), identity)
      val mine = entries.filter(_.bundleId == bundle.bundleId)
      withClue(item.evidenceId)(mine.size shouldBe 1)
      mine.head.queryId shouldBe qid
      mine.head.evidenceType shouldBe item.evidenceType
      EvidenceIndex.againstBundle(mine.head, bundle) shouldBe empty
    }

    // Re-verification from the STORED bundle alone gives the same report.
    val storedBundle = w.stores.bundles.byBundleId(bundle.bundleId).toOption.flatten.get
    ClaimVerificationAgent.verify(w.config, qid, storedBundle, r.draft.get).map(_.report) shouldBe
      Right(r.verification.get.report)
    r
  }

  test("known graph: a shortest-path question ends in a verified answer and a stored audit") {
    val w = Known.world()
    val r = roundTrip(
      w,
      queryId(30_001),
      "What is the shortest path between Mira Okafor and Lena Fischer?"
    )
    val path = r.evidence.get.facts.values.find(_.fact == FactKind.Path).get
    path.list(FactKeys.Nodes) shouldBe Vector(Known.K.R1, Known.K.R3, Known.K.R4, Known.K.R5)
    path.number(FactKeys.Hops) shouldBe Some(3.0)
    r.audit.graphRunIds shouldBe Vector(Known.SparkRun)
    r.audit.resolvedResearcherIds shouldBe Vector(Known.K.R1, Known.K.R5)
    info(
      s"known graph e2e: ${r.answer.get.claims.size} verified claims, " +
        s"${r.evidence.get.bundle.items.size} evidence items, ${r.graphCalls.size} graph reads"
    )
  }

  test("known graph: a bridge question keeps degree beside the bridge measure, end to end") {
    val w = Known.world()
    val r =
      roundTrip(w, queryId(30_002), "Who are the bridge researchers by participation coefficient?")
    val top = r.evidence.get.facts.values
      .filter(_.fact == FactKind.BridgeValue)
      .find(_.number(FactKeys.Rank).contains(1.0))
      .get
    top.id(FactKeys.Researcher) shouldBe Some(Known.K.R4)
    top.number(FactKeys.Degree) shouldBe Some(2.0)
    r.answer.get.summary should include("not direct degree")
  }

  test(
    "the same query run twice is idempotent in every store; a reused query ID never overwrites"
  ) {
    val w = Known.world()
    val qid = queryId(30_003)
    val q = "How many distinct coauthors does Priya Raman have?"
    val first = w.workflow().run(qid, q).fold(e => fail(e), identity)
    val second = w.workflow().run(qid, q).fold(e => fail(e), identity)
    first.auditWrite.auditOutcome shouldBe Some(IdempotencyOutcome.Inserted)
    second.auditWrite.auditOutcome shouldBe Some(IdempotencyOutcome.Unchanged)
    second.auditWrite.bundleOutcome shouldBe Some(IdempotencyOutcome.Unchanged)
    second.audit shouldBe first.audit
    val other = w.workflow().run(qid, "Who has the most publications?").fold(e => fail(e), identity)
    other.auditWrite.complete shouldBe false
    other.auditWrite.errors.mkString(" ") should include("another record holds this query's key")
    val stored = w.stores.objects
      .get(ObjectRef(w.config.auditBucket, AuditStage.objectKey(qid)), None)
      .fold(e => fail(e.render), identity)
    Json.decode[QueryAudit](stored.content.utf8) shouldBe Right(first.audit)
  }

  test("DBLP 1k export: a named-researcher question ends in a verified answer and a stored audit") {
    assume(
      Dblp.present,
      "the git-ignored Phase 8 DBLP 1k export is absent: DBLP end-to-end NOT run on this machine"
    )
    val w = Dblp.world(Dblp.loaded.get)
    val r = roundTrip(
      w,
      queryId(30_101),
      "How many distinct coauthors did \"Geoffrey I. Webb\" have between 2015 and 2018?"
    )
    r.audit.graphRunIds shouldBe Vector(Dblp.SparkRun)
    r.audit.resolvedResearcherIds shouldBe Vector("orcid:0000-0001-9963-5169")
    val identity = r.evidence.get.facts.values.find(_.fact == FactKind.ResearcherIdentity).get
    identity.text(FactKeys.Calibration) shouldBe Some(ConfidenceCalibration.Uncalibrated.wire)
    info(
      s"DBLP e2e: ${r.answer.get.claims.size} verified claims, " +
        s"${r.evidence.get.bundle.items.size} evidence items, ${r.graphCalls.size} graph reads, " +
        s"audit ${w.stores.s3.keys.size} object(s)"
    )
  }
}
