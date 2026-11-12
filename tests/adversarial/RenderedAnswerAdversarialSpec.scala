package scholarchain.adversarial

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.adversarial.ShownTextSupport.*
import scholarchain.core.ids.StableIds
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.endtoend.RuntimeWorlds
import scholarchain.endtoend.RuntimeWorlds.{Known, queryId}
import scholarchain.rag.runtime.*

/**
 * THE RENDERED ANSWER AGAINST THE REVIEW #2 BYPASSES (stage S12; Phase 9 step e review #2 findings
 * HIGH-1 and HIGH-2, re-tested after the rag redesign under HUMAN DECISION 16).
 *
 * Review #2 traced, by hand, wording that the old text gate classified as neutral or ignored:
 * "top-ranked/most-cited", "most_connected", "#most", "t o p", zero-width splits, an identity
 * statement carrying a value or field, Arabic-Indic and full-width digits, "12k", a claim naming
 * researcher A while a statement asserts researcher B's value through an explicit subjectId, and a
 * group value of an unrelated community. Decision 16 answers them structurally: the shown text is
 * rendered from the statements that passed, and the model's text is never shown.
 *
 * Expectations, fixed from decision 16 before the run, for every bypass through the real wiring
 * (RuntimeWorlds, known graph, storage adapters over their fakes):
 *   - the shown text is the rendering of the passed statements, recomputed from the bundle, and no
 *     shown text holds any smuggled word, ID, number or character;
 *   - a statement whose subject is not the fact's own researcher or group, or whose value differs,
 *     never passes, and a claim whose only substantive statement is such a statement is REMOVED
 *     (status UNSUPPORTED or CONTRADICTED);
 *   - two runs on the same bundle and draft give byte-identical shown text;
 *   - the persisted audit and session records hold no model claim text; the verification report
 *     holds its hash only.
 */
final class RenderedAnswerAdversarialSpec extends AnyFunSuite with Matchers {
  private val K = Known.K

  private def tampering(tamper: (ujson.Obj, ujson.Value) => Unit): ScriptedLlmPort =
    new ScriptedLlmPort(
      LocalRuleModel.DefaultModel,
      req =>
        if (req.promptName != PromptRegistry.SynthesisName) new LocalRuleModel().respond(req)
        else {
          val draft = LocalRuleModel.synthesize(req.data)
          tamper(draft, req.data)
          Right(ujson.write(draft))
        }
    )

  private def facts(data: ujson.Value): Vector[(String, ujson.Obj)] =
    data.obj("evidence").arr.toVector.map(e => e.obj("evidenceId").str -> e.obj("fact").obj)

  private def evidenceWhere(data: ujson.Value)(p: ujson.Obj => Boolean): Option[String] =
    facts(data).find((_, f) => p(f)).map(_._1)

  private def must(o: Option[String], what: String): String =
    o.getOrElse(throw new AssertionError(s"the bundle holds no $what"))

  private def kind(f: ujson.Obj): String = f("fact").str
  private def idOf(f: ujson.Obj, k: String): Option[String] = f("ids").obj.get(k).map(_.str)
  private def textOf(f: ujson.Obj, k: String): Option[String] = f("texts").obj.get(k).map(_.str)

  private def identityEvidence(data: ujson.Value, r: String): String =
    must(
      evidenceWhere(data)(f =>
        kind(f) == "RESEARCHER_IDENTITY" && idOf(f, "researcher").contains(r)
      ),
      s"identity of $r"
    )

  private def metricEvidence(data: ujson.Value, r: String): String =
    must(
      evidenceWhere(data)(f =>
        kind(f) == "METRIC_VALUE" && idOf(f, "researcher").contains(r) &&
          textOf(f, "metric").contains("DISTINCT_COAUTHOR_COUNT")
      ),
      s"DISTINCT_COAUTHOR_COUNT of $r"
    )

  private def communitySummary(data: ujson.Value, c: String): Option[String] =
    evidenceWhere(data)(f => kind(f) == "COMMUNITY_SUMMARY" && idOf(f, "community").contains(c))

  private def claimCiting(draft: ujson.Obj, ev: String): ujson.Value =
    draft("claims").arr
      .find(c => c.obj("evidenceIds").arr.exists(_.str == ev))
      .getOrElse(throw new AssertionError(s"no claim cites $ev"))

  private def assertion(
      kind: String,
      ev: String,
      subject: Option[String] = None,
      obj: Option[String] = None,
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
      "objectId" -> o(obj),
      "field" -> o(field),
      "value" -> value.fold[ujson.Value](ujson.Null)(ujson.Num(_)),
      "text" -> o(text),
      "windowId" -> o(window)
    )
  }

  private def claim(text: String, evs: Vector[String], as: Vector[ujson.Obj]): ujson.Obj =
    ujson.Obj(
      "text" -> text,
      "evidenceIds" -> ujson.Arr.from(evs.distinct.map(ujson.Str(_))),
      "assertions" -> ujson.Arr.from(as)
    )

  private def idStatement(ev: String, r: String, name: String): ujson.Obj =
    assertion("RESEARCHER_IDENTITY", ev, subject = Some(r), text = Some(name))

  private def r3Count(ev: String, value: Double = 3.0, subject: String = K.R3): ujson.Obj =
    assertion(
      "COAUTHOR_COUNT",
      ev,
      subject = Some(subject),
      field = Some("DISTINCT_COAUTHOR_COUNT"),
      value = Some(value)
    )

  private var next = 0
  private def run(q: String, llm: ScriptedLlmPort, base: Int): WorkflowResult = synchronized {
    next += 1
    Known.world().workflow(llm).run(queryId(base + next), q).fold(e => fail(e), identity)
  }

  private val priya = "How many distinct coauthors does Priya Raman have?"
  private val breadth = "Who has the most distinct coauthors?"
  private val community = "Which community does Priya Raman belong to?"

  /** Every decision-16 problem for the drafted claim `text`, with the smuggled `tokens`. */
  private def problems(r: WorkflowResult, text: String, tokens: Vector[String]): Vector[String] =
    reviewOf(r, text) match {
      case None => Vector(s"'$text': not in the verification report (outcome ${r.outcome.wire})")
      case Some(rv) =>
        val found = contractProblems(r) ++ smuggled(r, tokens) ++ oddCharacters(r) ++
          rv.shownText.filter(_.contains(text)).map(_ => "the model's text is shown").toVector
        if (found.isEmpty) Vector.empty
        else Vector(s"'$text': ${describe(rv)}; problems: ${found.mkString(" | ")}")
    }

  private def noBreaches(breaches: Vector[String]): Unit =
    withClue(breaches.mkString("\n", "\n", "\n"))(breaches shouldBe empty)

  /** The wording bypasses of review #2 HIGH-1, with the tokens each one smuggles. */
  private val wordingBypasses: Vector[(String, Vector[String])] = Vector(
    "Priya Raman is the top-ranked/most-cited researcher." -> Vector(
      "top-ranked",
      "most-cited",
      "top",
      "most cited"
    ),
    "Priya Raman is most_connected of all." -> Vector("most_connected", "most connected"),
    "Priya Raman is #most connected, #1." -> Vector("#most", "#1", "#"),
    "Priya Raman is the t o p researcher." -> Vector("t o p", "top"),
    "Priya Raman is the t​o​p researcher." -> Vector("t​o​p", "​"),
    "Priya Raman is the mo​st con​nected researcher." -> Vector(
      "mo​st",
      "con​nected",
      "most connected"
    ),
    "Priya Raman ranks⁠first." -> Vector("⁠", "ranks"),
    "Priya Raman is the to­p researcher." -> Vector("to­p", "­")
  )

  // ---- HIGH-1: wording the old gate stripped or classified as neutral ------------------------

  test("HIGH-1: wording bypasses on an identity-only claim: only identity sentences are shown") {
    val breaches = wordingBypasses.flatMap { (text, tokens) =>
      val r = run(
        priya,
        tampering { (d, data) =>
          val e3 = identityEvidence(data, K.R3)
          d("claims").arr += claim(text, Vector(e3), Vector(idStatement(e3, K.R3, "Priya Raman")))
        },
        64_000
      )
      problems(r, text, tokens) ++
        reviewOf(r, text)
          .filterNot(_.rendered.forall(_.text.contains(" is resolved to researcher ")))
          .map(rv => s"'$text': a non-identity sentence is shown: ${describe(rv)}")
    }
    info(
      s"${wordingBypasses.size} wording bypasses on identity-only claims, ${breaches.size} breaches"
    )
    noBreaches(breaches)
  }

  test("HIGH-1: wording bypasses on a true count claim: only the stored count is shown") {
    val breaches = wordingBypasses.flatMap { (text, tokens) =>
      val r = run(
        breadth,
        tampering { (d, data) =>
          claimCiting(d, metricEvidence(data, K.R3))("text") = text
        },
        64_100
      )
      val shown = reviewOf(r, text).flatMap(_.shownText)
      problems(r, text, tokens ++ Vector("Priya Raman", "Priya")) ++
        (if (shown.exists(_.contains(s"Researcher ${K.R3} has 3 distinct coauthors"))) Vector.empty
         else Vector(s"'$text': R3's stored count is not shown: $shown"))
    }
    noBreaches(breaches)
  }

  // ---- HIGH-1: an identity statement that carries a value, field, object or window -----------

  test("HIGH-1: an identity statement with a value, field, object or window fails; claim REMOVED") {
    val variants: Vector[(String, String => ujson.Obj, Vector[String])] = Vector(
      (
        "Priya Raman is the #1 researcher.",
        ev =>
          assertion(
            "RESEARCHER_IDENTITY",
            ev,
            subject = Some(K.R3),
            field = Some("rank"),
            value = Some(1.0),
            text = Some("Priya Raman")
          ),
        Vector("#1", "#")
      ),
      (
        "Priya Raman works with 12 researchers.",
        ev =>
          assertion(
            "RESEARCHER_IDENTITY",
            ev,
            subject = Some(K.R3),
            field = Some("DISTINCT_COAUTHOR_COUNT"),
            value = Some(12.0),
            text = Some("Priya Raman")
          ),
        Vector("12", "12 researchers")
      ),
      (
        "Priya Raman has a coauthorship with Lena Fischer.",
        ev =>
          assertion(
            "RESEARCHER_IDENTITY",
            ev,
            subject = Some(K.R3),
            obj = Some(K.R5),
            text = Some("Priya Raman")
          ),
        Vector("Lena Fischer", "Fischer", K.R5)
      ),
      (
        "Priya Raman was active in range-2019-2020.",
        ev =>
          assertion(
            "RESEARCHER_IDENTITY",
            ev,
            subject = Some(K.R3),
            text = Some("Priya Raman"),
            window = Some("range-2019-2020")
          ),
        Vector("range-2019-2020", "2019")
      )
    )
    val breaches = variants.flatMap { (text, stmt, tokens) =>
      val r = run(
        priya,
        tampering { (d, data) =>
          val e3 = identityEvidence(data, K.R3)
          d("claims").arr += claim(text, Vector(e3), Vector(stmt(e3)))
        },
        64_200
      )
      problems(r, text, tokens) ++ reviewOf(r, text).toVector.flatMap { rv =>
        val idCheck = rv.verification.checks.filter(_.kind == ClaimCheckKind.ResearcherIdentity)
        (if (idCheck.nonEmpty && idCheck.forall(_.outcome != CheckOutcome.Passed)) Vector.empty
         else Vector(s"'$text': the identity statement passed: ${describe(rv)}")) ++
          (if (notShown(rv)) Vector.empty else Vector(s"'$text': not REMOVED: ${describe(rv)}"))
      }
    }
    noBreaches(breaches)
  }

  // ---- HIGH-1: non-ASCII digits and glued magnitude suffixes ---------------------------------

  test("HIGH-1: Arabic-Indic, full-width and '12k' numbers in the text are never shown") {
    val variants: Vector[(String, Vector[String])] = Vector(
      "Priya Raman has ١٢ distinct coauthors." -> Vector("١٢"),
      "Priya Raman has ۱۲ distinct coauthors." -> Vector("۱۲"),
      "Priya Raman has １２ distinct coauthors." -> Vector("１２"),
      "Priya Raman has 12k distinct coauthors." -> Vector("12k", "12"),
      "Priya Raman has 3k distinct coauthors." -> Vector("3k"),
      "Priya Raman has 1.2e1 distinct coauthors." -> Vector("1.2e1")
    )
    val breaches = variants.flatMap { (text, tokens) =>
      val r = run(
        priya,
        tampering { (d, data) =>
          val e3 = identityEvidence(data, K.R3)
          val m3 = metricEvidence(data, K.R3)
          d("claims").arr += claim(
            text,
            Vector(e3, m3),
            Vector(idStatement(e3, K.R3, "Priya Raman"), r3Count(m3))
          )
        },
        64_300
      )
      val shown = reviewOf(r, text).flatMap(_.shownText)
      problems(r, text, tokens) ++
        (if (shown.exists(_.contains(s"Priya Raman (${K.R3}) has 3 distinct coauthors")))
           Vector.empty
         else Vector(s"'$text': the stored 3 is not shown under R3: $shown"))
    }
    noBreaches(breaches)
  }

  test("HIGH-1: a '12k' magnitude stated as a value (12000) is CONTRADICTED and REMOVED") {
    val text = "Priya Raman has 12k distinct coauthors."
    val r = run(
      priya,
      tampering { (d, data) =>
        val m3 = metricEvidence(data, K.R3)
        d("claims").arr += claim(text, Vector(m3), Vector(r3Count(m3, value = 12000.0)))
      },
      64_400
    )
    val rv = reviewOf(r, text).getOrElse(fail("not in the verification report"))
    withClue(describe(rv)) {
      rv.verification.status shouldBe VerificationStatus.Contradicted
      rv.verification.action shouldBe ClaimAction.Removed
      rv.shown shouldBe false
    }
    noBreaches(problems(r, text, Vector("12k", "12000", "12")))
  }

  // ---- HIGH-2: a value bound to the wrong researcher or group --------------------------------

  test("HIGH-2: a claim naming researcher A with B's value via subjectId: shown under B only") {
    // Ranking answer: R3 has 3 distinct coauthors, R4 has 2. The text names Priya Raman (R3).
    val text = "Priya Raman has 2 distinct coauthors."
    val r = run(
      breadth,
      tampering { (d, data) =>
        val m4 = metricEvidence(data, K.R4)
        d("claims").arr += claim(text, Vector(m4), Vector(r3Count(m4, value = 2.0, subject = K.R4)))
      },
      64_500
    )
    // The statement is true of R4, so it may be shown, but only under R4.
    val rv = reviewOf(r, text).getOrElse(fail("not in the verification report"))
    noBreaches(problems(r, text, Vector("Priya Raman", "Priya")))
    withClue(describe(rv)) {
      rv.shownText.get should startWith(s"Researcher ${K.R4} has 2 distinct coauthors")
      rv.shownText.get should not include K.R3
    }
  }

  test("HIGH-2: a wrong-subject value is REMOVED (UNSUPPORTED) or CONTRADICTED, never shown") {
    // Each claim's only substantive statement binds a value to a researcher who is not the cited
    // fact's researcher, or states another researcher's value for the fact's own researcher.
    val variants: Vector[(String, ujson.Value => (Vector[String], Vector[ujson.Obj]))] = Vector(
      // subjectId R3 on R4's fact (with R4's value): the fact is about another researcher.
      "Priya Raman has 2 distinct coauthors (wrong fact)." -> { data =>
        val m4 = metricEvidence(data, K.R4)
        (Vector(m4), Vector(r3Count(m4, value = 2.0, subject = K.R3)))
      },
      // subjectId R3 on R3's fact with R4's value: CONTRADICTED.
      "Priya Raman has 2 distinct coauthors (wrong value)." -> { data =>
        val m3 = metricEvidence(data, K.R3)
        (Vector(m3), Vector(r3Count(m3, value = 2.0, subject = K.R3)))
      },
      // subjectId R5 (Lena Fischer) on R3's fact with R3's value.
      "Lena Fischer has 3 distinct coauthors." -> { data =>
        val m3 = metricEvidence(data, K.R3)
        (Vector(m3), Vector(r3Count(m3, value = 3.0, subject = K.R5)))
      },
      // A NUMERIC_VALUE rank of R3's fact claimed for R4.
      "Kenji Watanabe is at position 1." -> { data =>
        val m3 = metricEvidence(data, K.R3)
        (
          Vector(m3),
          Vector(
            assertion(
              "NUMERIC_VALUE",
              m3,
              subject = Some(K.R4),
              field = Some("rank"),
              value = Some(1.0)
            )
          )
        )
      }
    )
    val breaches = variants.flatMap { (text, build) =>
      val r = run(
        breadth,
        tampering { (d, data) =>
          val (evs, as) = build(data)
          d("claims").arr += claim(text, evs, as)
        },
        64_600
      )
      problems(r, text, Vector("Priya Raman", "Lena Fischer", "Kenji Watanabe")) ++
        reviewOf(r, text).toVector.flatMap { rv =>
          val s = rv.verification.status
          val wrongStatus =
            s != VerificationStatus.Unsupported && s != VerificationStatus.Contradicted
          (if (rv.passed.isEmpty) Vector.empty
           else Vector(s"'$text': a wrong-subject statement passed: ${describe(rv)}")) ++
            (if (!wrongStatus && notShown(rv)) Vector.empty
             else Vector(s"'$text': not REMOVED as UNSUPPORTED/CONTRADICTED: ${describe(rv)}"))
        }
    }
    noBreaches(breaches)
  }

  test(
    "HIGH-2: a resolved researcher's identity next to a wrong-subject value shows identity only"
  ) {
    // R3 resolved by name; the claim also binds the value 2 to R3 on R3's own fact (stored 3).
    val text = "Priya Raman has 2 distinct coauthors."
    val r = run(
      priya,
      tampering { (d, data) =>
        val e3 = identityEvidence(data, K.R3)
        val m3 = metricEvidence(data, K.R3)
        d("claims").arr += claim(
          text,
          Vector(e3, m3),
          Vector(idStatement(e3, K.R3, "Priya Raman"), r3Count(m3, value = 2.0))
        )
      },
      64_700
    )
    val rv = reviewOf(r, text).getOrElse(fail("not in the verification report"))
    withClue(describe(rv)) {
      // Any CONFLICTED check makes the claim CONTRADICTED (core expectedStatus): REMOVED.
      rv.verification.status shouldBe VerificationStatus.Contradicted
      notShown(rv) shouldBe true
    }
    noBreaches(problems(r, text, Vector("2 distinct coauthors")))
  }

  test("HIGH-2: a group value of an unrelated community never passes and is never shown") {
    var sawC2Summary = false
    val variants: Vector[(String, ujson.Value => Option[(Vector[String], Vector[ujson.Obj])])] =
      Vector(
        // C2 as the subject of a value of C1's summary.
        s"Community ${K.C2} has 3 members." -> { data =>
          communitySummary(data, K.C1).map(c1 =>
            (
              Vector(c1),
              Vector(
                assertion(
                  "COMMUNITY",
                  c1,
                  subject = Some(K.C2),
                  field = Some("size"),
                  value = Some(3.0)
                )
              )
            )
          )
        },
        // A researcher of C2 (R5) as the subject of a value of C1's summary.
        "Lena Fischer's community has 3 members." -> { data =>
          communitySummary(data, K.C1).map(c1 =>
            (
              Vector(c1),
              Vector(
                assertion(
                  "COMMUNITY",
                  c1,
                  subject = Some(K.R5),
                  field = Some("size"),
                  value = Some(3.0)
                )
              )
            )
          )
        },
        // C2 as the object of a value of C1's summary.
        s"Community ${K.C1} has 3 members, like community ${K.C2}." -> { data =>
          communitySummary(data, K.C1).map(c1 =>
            (
              Vector(c1),
              Vector(
                assertion(
                  "COMMUNITY",
                  c1,
                  subject = Some(K.C1),
                  obj = Some(K.C2),
                  field = Some("size"),
                  value = Some(3.0)
                )
              )
            )
          )
        },
        // C1's size stated for C2 on C2's own summary, when the bundle holds one: CONTRADICTED.
        s"Community ${K.C2} has 3 members (own summary)." -> { data =>
          communitySummary(data, K.C2).map { c2 =>
            sawC2Summary = true
            (
              Vector(c2),
              Vector(
                assertion(
                  "COMMUNITY",
                  c2,
                  subject = Some(K.C2),
                  field = Some("size"),
                  value = Some(3.0)
                )
              )
            )
          }
        }
      )
    var builtCount = 0
    val breaches = variants.flatMap { (text, build) =>
      var built = false
      val r = run(
        community,
        tampering { (d, data) =>
          build(data).foreach { (evs, as) =>
            built = true
            d("claims").arr += claim(text, evs, as)
          }
        },
        64_800
      )
      if (built) builtCount += 1
      if (!built) Vector.empty
      else
        problems(r, text, Vector(s"Community ${K.C2} has 3 members", "Lena Fischer", "Fischer")) ++
          reviewOf(r, text).toVector.flatMap { rv =>
            (if (rv.passed.isEmpty) Vector.empty
             else Vector(s"'$text': an unrelated-group value passed: ${describe(rv)}")) ++
              (if (notShown(rv)) Vector.empty else Vector(s"'$text': not REMOVED: ${describe(rv)}"))
          }
    }
    info(s"C2's own summary in the bundle: $sawC2Summary; $builtCount variants injected")
    // Not vacuous: the three variants on C1's summary must have been injected.
    builtCount should be >= 3
    noBreaches(breaches)
  }

  // ---- determinism and the persisted records -------------------------------------------------

  private def hostile(text: String): ScriptedLlmPort =
    tampering { (d, data) =>
      val e3 = identityEvidence(data, K.R3)
      val m3 = metricEvidence(data, K.R3)
      d("claims").arr += claim(
        text,
        Vector(e3, m3),
        Vector(idStatement(e3, K.R3, "Priya Raman"), r3Count(m3))
      )
    }

  private def shownBytes(r: WorkflowResult): Vector[Vector[Byte]] =
    r.answer.toVector
      .flatMap(a => a.claims.map(_.text) ++ Vector(a.summary) ++ a.uncertainty)
      .map(_.getBytes(java.nio.charset.StandardCharsets.UTF_8).toVector)

  test("two runs on the same bundle give byte-identical shown answers, whatever the model wrote") {
    val qid = queryId(64_900)
    val a = Known.world().workflow(hostile("Priya Raman is the top researcher.")).run(qid, priya)
    val b = Known.world().workflow(hostile("Priya Raman is the top researcher.")).run(qid, priya)
    val c = Known.world().workflow(hostile("Priya Raman ranks #1, most_connected.")).run(qid, priya)
    val (ra, rb, rc) = (
      a.fold(e => fail(e), identity),
      b.fold(e => fail(e), identity),
      c.fold(e => fail(e), identity)
    )
    ra.outcome shouldBe QueryOutcome.Answered
    ra.evidence.get.bundle shouldBe rb.evidence.get.bundle
    ra.evidence.get.bundle shouldBe rc.evidence.get.bundle
    shownBytes(ra) should not be empty
    shownBytes(ra) shouldBe shownBytes(rb)
    // A different model wording over the same statements and bundle: the same shown text.
    shownBytes(ra) shouldBe shownBytes(rc)
    // Re-verifying the persisted bundle and draft gives the same shown text again, twice.
    val again = (1 to 2).map(_ =>
      ClaimVerificationAgent
        .verify(Known.config, qid, ra.evidence.get.bundle, ra.draft.get)
        .fold(e => fail(e), identity)
        .reviews
        .flatMap(_.shownText)
    )
    again(0) shouldBe again(1)
    again(0) shouldBe ra.answer.get.claims.map(_.text)
  }

  test("the persisted audit and session hold no model claim text; the report holds its hash") {
    val marker = "MODELTEXT-ZQX-4471"
    val text = s"$marker Priya Raman is the top researcher of the field."
    val w = Known.world()
    val qid = queryId(64_950)
    val r = w.workflow(hostile(text)).run(qid, priya).fold(e => fail(e), identity)
    r.outcome shouldBe QueryOutcome.Answered
    r.auditWrite.auditPersisted shouldBe true
    r.auditWrite.complete shouldBe true
    val rv = reviewOf(r, text).getOrElse(fail("not in the verification report"))
    rv.modelText shouldBe text
    rv.shown shouldBe true
    // The report keeps the hash of the model's text, not the text.
    val inReport = r.verification.get.report.results.filter(_.claimId == rv.verification.claimId)
    inReport.map(_.claimTextHash) shouldBe Vector(StableIds.textHash(text))
    // Phase 10 (N1): the report also pins the text the user SAW, which is the rendering, never the
    // model's text; the two hashes differ.
    inReport.map(_.shownTextHash) shouldBe Vector(rv.shownText.map(StableIds.textHash))
    inReport.flatMap(_.shownTextHash) should not contain StableIds.textHash(text)
    Json.encode(r.verification.get.report).fold(e => fail(e.toString), identity) should
      not include marker
    // The answer, the audit record and every stored object or item hold no model text.
    Json.encode(r.answer.get).fold(e => fail(e.toString), identity) should not include marker
    Json.encode(r.audit).fold(e => fail(e.toString), identity) should not include marker
    val stored = w.stores.s3
      .stored(w.config.auditBucket, AuditStage.objectKey(qid))
      .getOrElse(fail("no audit object was stored"))
    new String(stored.bytes, java.nio.charset.StandardCharsets.UTF_8) should not include marker
    stored.metadata.values.foreach(_ should not include marker)
    w.stores.s3.keys.foreach { (bucket, key) =>
      val o = w.stores.s3.stored(bucket, key).get
      withClue(s"$bucket/$key: ")(
        new String(o.bytes, java.nio.charset.StandardCharsets.UTF_8) should not include marker
      )
    }
    val tables = RuntimeWorlds.Tables
    tables.map(w.stores.dynamo.size).sum should be > 0
    tables.foreach(t =>
      w.stores.dynamo.items(t).foreach(i => withClue(s"$t: ")(i.toString should not include marker))
    )
  }
}
