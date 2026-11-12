package scholarchain.adversarial

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.core.ports.{LlmPort, ObjectRef}
import scholarchain.endtoend.RuntimeWorlds.{Known, World, queryId}
import scholarchain.rag.runtime.*

/**
 * PROVING TESTS FOR PHASE 11 FINDINGS C2 AND C3 (stage S12, step e), through the real workflow over
 * the known graph (RuntimeWorlds), with a scripted model so the drafts are exactly what each test
 * intends.
 *
 * C3 (code-reviewer pass C; HUMAN DECISION 11): a query is ANSWERED only if at least one SHOWN
 * claim states a collaboration fact; a query whose shown claims are identity, time-window or
 * identity-key statements only is ABSTAINED_EVIDENCE with the fixed text "no shown claim states a
 * collaboration fact; identity or time-window statements alone do not answer the question", and the
 * audit agrees with the returned result. The old rule answered as soon as any claim was shown.
 *
 * C2 (pass C): evidence cut to the model's context budget was told to the model only. Decided
 * (rag-engineer report 11): the answer's uncertainty says "<N> evidence items exceed the context
 * budget" and the audit's `metricVersions` has `evidenceOmittedForContextBudget` = N; neither holds
 * any evidence content. N is derived here from the request the model was sent with a full budget:
 * the budget is set to exactly the size of the graph evidence, so every semantic item, and only
 * those, is cut.
 */
final class AnswerRuleAndBudgetAdversarialSpec extends AnyFunSuite with Matchers {
  private val K = Known.K
  private val Priya = "How many distinct coauthors does Priya Raman have?"
  private val NoCollaborationFact =
    "no shown claim states a collaboration fact; identity or time-window statements alone do not " +
      "answer the question"

  private var next = 0
  private def nextId(base: Int): String = synchronized { next += 1; queryId(base + next) }

  /** A model that drafts with the local rule model and then replaces the claims. */
  private def scripted(claims: ujson.Value => Vector[ujson.Obj]): ScriptedLlmPort =
    new ScriptedLlmPort(
      LocalRuleModel.DefaultModel,
      req =>
        if (req.promptName != PromptRegistry.SynthesisName) new LocalRuleModel().respond(req)
        else {
          val draft = LocalRuleModel.synthesize(req.data)
          draft("claims") = ujson.Arr.from(claims(req.data))
          Right(ujson.write(draft))
        }
    )

  private def facts(data: ujson.Value): Vector[(String, ujson.Obj)] =
    data.obj("evidence").arr.toVector.map(e => e.obj("evidenceId").str -> e.obj("fact").obj)

  private def evidenceWhere(data: ujson.Value)(p: ujson.Obj => Boolean): (String, ujson.Obj) =
    facts(data).find((_, f) => p(f)).getOrElse(throw new AssertionError("no such evidence"))

  private def idOf(f: ujson.Obj, k: String): Option[String] = f("ids").obj.get(k).map(_.str)

  private def identity3(data: ujson.Value): (String, ujson.Obj) =
    evidenceWhere(data)(f =>
      f("fact").str == "RESEARCHER_IDENTITY" && idOf(f, "researcher").contains(K.R3)
    )

  private def metric3(data: ujson.Value): (String, ujson.Obj) =
    evidenceWhere(data)(f =>
      f("fact").str == "METRIC_VALUE" && idOf(f, "researcher").contains(K.R3) &&
        f("texts").obj.get("metric").map(_.str).contains("DISTINCT_COAUTHOR_COUNT")
    )

  private def assertion(
      kind: String,
      ev: String,
      subject: Option[String],
      field: Option[String] = None,
      value: Option[Double] = None,
      text: Option[String] = None,
      window: Option[String] = None
  ): ujson.Obj = {
    def o(v: Option[String]): ujson.Value = v.fold[ujson.Value](ujson.Null)(ujson.Str(_))
    ujson.Obj(
      "kind" -> kind,
      "evidenceId" -> ev,
      "subjectId" -> o(subject),
      "objectId" -> ujson.Null,
      "field" -> o(field),
      "value" -> value.fold[ujson.Value](ujson.Null)(ujson.Num(_)),
      "text" -> o(text),
      "windowId" -> o(window)
    )
  }

  private def claim(text: String, ev: String, as: Vector[ujson.Obj]): ujson.Obj =
    ujson.Obj("text" -> text, "evidenceIds" -> ujson.Arr(ev), "assertions" -> ujson.Arr.from(as))

  private def identityClaim(data: ujson.Value): ujson.Obj = {
    val (e3, _) = identity3(data)
    claim(
      "Priya Raman is the resolved researcher.",
      e3,
      Vector(assertion("RESEARCHER_IDENTITY", e3, subject = Some(K.R3), text = Some("Priya Raman")))
    )
  }

  private def windowClaim(data: ujson.Value): ujson.Obj = {
    val (m3, f) = metric3(data)
    val w = f.value.get("windowId").collect { case ujson.Str(s) => s }.getOrElse(K.Window)
    claim(
      s"The evidence holds for window $w.",
      m3,
      Vector(assertion("TIME_WINDOW", m3, subject = Some(K.R3), window = Some(w)))
    )
  }

  private def identityKeyClaim(data: ujson.Value): ujson.Obj = {
    val (e3, f) = identity3(data)
    val (key, value) = f("numbers").obj.toVector
      .collectFirst { case (k, ujson.Num(v)) => k -> v }
      .getOrElse(throw new AssertionError("the identity evidence holds no number"))
    claim(
      s"Priya Raman has $key $value.",
      e3,
      Vector(
        assertion("NUMERIC_VALUE", e3, subject = Some(K.R3), field = Some(key), value = Some(value))
      )
    )
  }

  private def countClaim(data: ujson.Value): ujson.Obj = {
    val (m3, _) = metric3(data)
    claim(
      "Priya Raman has 3 distinct coauthors.",
      m3,
      Vector(
        assertion(
          "COAUTHOR_COUNT",
          m3,
          subject = Some(K.R3),
          field = Some("DISTINCT_COAUTHOR_COUNT"),
          value = Some(3.0)
        )
      )
    )
  }

  /** The persisted audit of `r`, read back from the world's object store. */
  private def persistedAudit(w: World, r: WorkflowResult): QueryAudit = {
    val o = w.stores.objects
      .get(ObjectRef(w.config.auditBucket, AuditStage.objectKey(r.queryId)), None)
      .fold(e => fail(e.render), identity)
    Json.decode[QueryAudit](o.content.utf8).fold(e => fail(e.message), identity)
  }

  private def run(w: World, llm: LlmPort, q: String, base: Int): WorkflowResult =
    w.workflow(llm).run(nextId(base), q).fold(e => fail(e), identity)

  /** The audit agrees with the returned result: outcome, answer hash, claims, persisted copy. */
  private def auditAgrees(w: World, r: WorkflowResult): Unit = {
    r.audit.outcome shouldBe r.outcome
    r.audit.answerHash shouldBe r.answer.map(a => QueryAudit.answerHashOf(a).toOption.get)
    r.audit.claims.size shouldBe r.verification.map(_.reviews.size).getOrElse(0)
    persistedAudit(w, r) shouldBe r.audit
    ()
  }

  // ---- C3 -------------------------------------------------------------------------------------

  private val nonCollaboration: Vector[(String, ujson.Value => ujson.Obj)] = Vector(
    "identity-only" -> identityClaim,
    "time-window-only" -> windowClaim,
    "identity-key numeric-only" -> identityKeyClaim
  )

  test("C3: a shown identity, time-window or identity-key claim alone gives ABSTAINED_EVIDENCE") {
    nonCollaboration.foreach { (label, make) =>
      val w = Known.world(withSemantic = false)
      val r = run(w, scripted(d => Vector(make(d))), Priya, 151_000)
      withClue(s"$label: outcome ${r.outcome.wire}, failure ${r.failure}: ") {
        // Non-vacuous: the claim passed verification and is SHOWN (the old rule answered here).
        r.verification.map(_.reviews.count(_.shown)) shouldBe Some(1)
        r.outcome shouldBe QueryOutcome.AbstainedEvidence
        r.failure shouldBe Some(NoCollaborationFact)
        auditAgrees(w, r)
      }
    }
  }

  test("C3: one collaboration claim plus an identity claim stays ANSWERED") {
    val w = Known.world(withSemantic = false)
    val r = run(w, scripted(d => Vector(countClaim(d), identityClaim(d))), Priya, 152_000)
    withClue(s"outcome ${r.outcome.wire}, failure ${r.failure}: ") {
      r.outcome shouldBe QueryOutcome.Answered
      r.verification.map(_.reviews.count(_.shown)) shouldBe Some(2)
      r.answer.map(_.claims.size) shouldBe Some(2)
      auditAgrees(w, r)
    }
  }

  // ---- C3, one claim with several sentences (Phase 11 G1-5 c) ----------------------------------

  private def multiClaim(text: String, as: Vector[ujson.Value]): ujson.Obj =
    ujson.Obj(
      "text" -> text,
      "evidenceIds" -> ujson.Arr.from(as.map(_.obj("evidenceId").str).distinct.map(ujson.Str(_))),
      "assertions" -> ujson.Arr.from(as)
    )

  private def assertionsOf(c: ujson.Obj): Vector[ujson.Value] = c("assertions").arr.toVector

  test("C3 (G1-5 c): ONE claim with an identity sentence and a substantive sentence is ANSWERED") {
    val text = "Priya Raman is the resolved researcher and has 3 distinct coauthors."
    val w = Known.world(withSemantic = false)
    val r = run(
      w,
      scripted(d =>
        Vector(multiClaim(text, assertionsOf(identityClaim(d)) ++ assertionsOf(countClaim(d))))
      ),
      Priya,
      155_000
    )
    withClue(s"outcome ${r.outcome.wire}, failure ${r.failure}: ") {
      val rv = r.verification
        .flatMap(_.reviews.headOption)
        .getOrElse(fail("no review"))
      r.verification.map(_.reviews.size) shouldBe Some(1)
      // Non-vacuous: the one claim is shown with both sentences, one of them substantive and
      // one not.
      rv.shown shouldBe true
      rv.fitted.shown.size shouldBe 2
      rv.fitted.shown.count(_.substantive) shouldBe 1
      rv.fitted.notShown shouldBe empty
      r.outcome shouldBe QueryOutcome.Answered
      r.failure shouldBe None
      r.answer.map(_.claims.size) shouldBe Some(1)
      auditAgrees(w, r)
    }
  }

  /** Replaces the supporting works of every coauthorship edge of the fake (ClaimLength's rig). */
  private def withWorks(w: World)(works: (String, String) => Vector[String]): Unit =
    K.Edges.foreach { (a, b) =>
      val id = Known.edgeId(a, b)
      val e = w.neptune.edges(id)
      val ws = works(a, b)
      w.neptune.edges.update(
        id,
        e.copy(properties =
          e.properties ++ Map(
            "supportingRecordIds" -> ujson.Str(ws.mkString(" ")),
            "jointPublicationCount" -> ujson.Num(ws.size.toDouble)
          )
        )
      )
    }

  /** 12 work IDs of about 230 characters: a hop sentence listing 10 exceeds the claim limit. */
  private def hugeWorks(a: String, b: String): Vector[String] =
    (1 to 12).toVector.map(n =>
      f"dblp:journals/${"v" * 200}/E${a.takeRight(4)}${b.takeRight(4)}P$n%02d"
    )

  private val PathQ = "What is the shortest path between Mira Okafor and Lena Fischer?"

  /** The identity evidence of R1 and the PATH_HOP evidence of the hop R1 - R3. */
  private def identityPlusFirstHop(d: ujson.Obj, data: ujson.Value): Vector[ujson.Value] = {
    val (e1, f1) = evidenceWhere(data)(f =>
      f("fact").str == "RESEARCHER_IDENTITY" && idOf(f, "researcher").contains(K.R1)
    )
    val name = f1("texts").obj("displayName").str
    val (hop, _) = evidenceWhere(data)(f =>
      f("fact").str == "PATH_HOP" &&
        Set(idOf(f, "researcher"), idOf(f, "researcherB")).flatten == Set(K.R1, K.R3)
    )
    val hopStatements = d("claims").arr.toVector
      .flatMap(_.obj("assertions").arr.toVector)
      .filter(a => a.obj("evidenceId").str == hop && a.obj("kind").str == "PATH_HOP")
      .take(1)
    if (hopStatements.isEmpty) throw new AssertionError("the default draft has no R1-R3 hop")
    Vector(
      assertion("RESEARCHER_IDENTITY", e1, subject = Some(K.R1), text = Some(name))
    ) ++ hopStatements
  }

  test(
    "C3 (G1-5 c): a substantive sentence dropped by the claim text limit leaves only identity: " +
      "ABSTAINED_EVIDENCE"
  ) {
    val text = "Mira Okafor is the resolved researcher; the first hop and its works."
    def scriptedPath: ScriptedLlmPort =
      new ScriptedLlmPort(
        LocalRuleModel.DefaultModel,
        req =>
          if (req.promptName != PromptRegistry.SynthesisName) new LocalRuleModel().respond(req)
          else {
            val d = LocalRuleModel.synthesize(req.data)
            d("claims") = ujson.Arr(multiClaim(text, identityPlusFirstHop(d, req.data)))
            Right(ujson.write(d))
          }
      )
    // Control: with the ordinary works the hop sentence fits, so the same claim is ANSWERED.
    val wFit = Known.world(withSemantic = false)
    val fit = run(wFit, scriptedPath, PathQ, 156_000)
    withClue(s"control: outcome ${fit.outcome.wire}, failure ${fit.failure}: ") {
      val rv = fit.verification.flatMap(_.reviews.headOption).getOrElse(fail("no review"))
      rv.fitted.shown.size shouldBe 2
      rv.fitted.shown.count(_.substantive) shouldBe 1
      fit.outcome shouldBe QueryOutcome.Answered
    }
    // The attack: the R1 - R3 hop lists work IDs so long that its sentence alone exceeds
    // ClaimRenderer.MaxClaimTextChars, so `fit` drops it and only the identity sentence is shown.
    val w = Known.world(withSemantic = false)
    withWorks(w)((a, b) =>
      if (Set(a, b) == Set(K.R1, K.R3)) hugeWorks(a, b)
      else
        w.neptune
          .edges(Known.edgeId(a, b))
          .properties("supportingRecordIds")
          .str
          .split(" ")
          .toVector
    )
    val r = run(w, scriptedPath, PathQ, 157_000)
    withClue(s"outcome ${r.outcome.wire}, failure ${r.failure}: ") {
      r.verification.map(_.reviews.size) shouldBe Some(1)
      val rv = r.verification.flatMap(_.reviews.headOption).getOrElse(fail("no review"))
      // Preconditions: the claim verifies, the hop sentence is substantive and over the limit
      // alone, and it is the one sentence not shown; the identity sentence is shown.
      rv.shown shouldBe true
      rv.fitted.notShown.size shouldBe 1
      rv.fitted.notShown.head.substantive shouldBe true
      rv.fitted.notShown.head.text.length should be > ClaimRenderer.MaxClaimTextChars
      rv.fitted.shown.size shouldBe 1
      rv.fitted.shown.head.substantive shouldBe false
      rv.notShownForLength shouldBe 1
      // The rule: no shown sentence states a collaboration fact.
      r.outcome shouldBe QueryOutcome.AbstainedEvidence
      r.failure shouldBe Some(NoCollaborationFact)
      auditAgrees(w, r)
    }
  }

  // ---- C2 -------------------------------------------------------------------------------------

  private def synthesisData(llm: ScriptedLlmPort): ujson.Value =
    llm.requests
      .filter(_.promptName == PromptRegistry.SynthesisName)
      .lastOption
      .getOrElse(fail("the model was not asked to synthesize"))
      .data

  private def passthrough(): ScriptedLlmPort =
    new ScriptedLlmPort(LocalRuleModel.DefaultModel, req => new LocalRuleModel().respond(req))

  test("C2: evidence cut for the context budget is in the uncertainty and the audit, as a count") {
    // 1. Full budget: what the model is sent.
    val fullLlm = passthrough()
    val wFull = Known.world()
    val full = run(wFull, fullLlm, Priya, 153_000)
    full.outcome shouldBe QueryOutcome.Answered
    val data = synthesisData(fullLlm)
    val graphItems = data.obj("evidence").arr.toVector
    val semanticItems = data.obj("semanticContext").arr.toVector
    withClue("premise: the question retrieves semantic context")(semanticItems should not be empty)
    full.audit.metricVersions.keySet should not contain CollaborationWorkflow.OmittedForBudgetKey
    full.answer.flatMap(_.uncertainty).getOrElse("") should not include "exceed the context budget"
    // 2. A budget of exactly the graph evidence: every semantic item, and only those, is cut.
    val budget = graphItems.map(o => ujson.write(o).length).sum
    val n = semanticItems.size
    val config = Known.config.copy(limits = Known.config.limits.copy(maxEvidenceDataChars = budget))
    val w = Known.world(config = config)
    val llm = passthrough()
    val r = run(w, llm, Priya, 154_000)
    withClue(s"outcome ${r.outcome.wire}, failure ${r.failure}: ") {
      r.outcome shouldBe QueryOutcome.Answered
      synthesisData(llm).obj("semanticContext").arr shouldBe empty
      val u = r.answer.flatMap(_.uncertainty).getOrElse(fail("the answer shows no uncertainty"))
      u should include(s"$n evidence items exceed the context budget")
      r.audit.metricVersions.get(CollaborationWorkflow.OmittedForBudgetKey) shouldBe Some(
        n.toString
      )
      persistedAudit(w, r).metricVersions.get("evidenceOmittedForContextBudget") shouldBe
        Some(n.toString)
      // No evidence content in either: no omitted item's ID or text.
      val texts = u +: r.audit.metricVersions.values.toVector
      val ev = r.evidence.getOrElse(fail("no evidence package"))
      ev.semanticEvidenceIds.size shouldBe n
      ev.semanticEvidenceIds.foreach { id =>
        val snippet = ev.item(id).flatMap(_.text).getOrElse("")
        texts.foreach { t =>
          t should not include id
          if (snippet.length >= 12) { t should not include snippet.take(40); () }
        }
      }
    }
  }
}
