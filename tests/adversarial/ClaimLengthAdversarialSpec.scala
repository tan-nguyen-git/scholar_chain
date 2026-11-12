package scholarchain.adversarial

import java.nio.charset.StandardCharsets.UTF_8

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.adversarial.ShownTextSupport.*
import scholarchain.core.model.*
import scholarchain.endtoend.RuntimeWorlds
import scholarchain.endtoend.RuntimeWorlds.{Known, queryId}
import scholarchain.rag.runtime.*

/**
 * OVER-LENGTH CLAIMS THROUGH THE REAL WIRING (stage S12; Phase 9 step e review #3, blocking item
 * B1, after rag round 5).
 *
 * Review #3 found that the composer cut a shown claim with `take(2000)`, so a verified sentence
 * could be cut inside a number or an ID, and that `ShownTextSupport` mirrored the cut. The decided
 * behaviour (rag round 5, recorded in STATE.md): a claim text holds at most
 * `ClaimRenderer.MaxClaimTextChars` characters; a sentence is NEVER cut; a sentence longer than the
 * limit on its own is dropped; the longest leading run of whole sentences that fits is shown; a
 * claim shown in part carries the fixed note `AnswerComposer.lengthUncertainty` and is WEAKENED; a
 * claim with no fitting sentence is REMOVED and counted in the summary.
 *
 * PHASE 10 (core VerificationReport and QueryAudit version 2, review findings L3 and N1, human
 * decision 6): the PERSISTED action is now the shown action. `ClaimVerification.permittedActions`
 * allows KEPT, WEAKENED or REMOVED for VERIFIED, so a VERIFIED claim shown only as a whole-sentence
 * prefix is persisted VERIFIED / WEAKENED (no longer KEPT, the Phase 9 deviation L3), and a
 * VERIFIED claim with no fitting sentence is persisted VERIFIED / REMOVED. A shown claim records
 * `shownTextHash` = `StableIds.textHash` of the exact AnswerClaim text and `shownOrdinal` = its
 * answer ordinal; a REMOVED claim records neither. A VERIFIED claim gets the length note only,
 * never the partial-support note.
 *
 * The worlds are the known graph (RuntimeWorlds, Neptune adapter over its fake, real stores over
 * their fakes) with MORE SUPPORTING WORKS placed on the coauthorship edges of the fake, so the real
 * PATH_HOP sentences list 10 works and "and N more". Every expectation is computed here from the
 * evidence of the result and the decided rule (`ShownTextSupport.wholeSentenceFit`), never read
 * from the composer's output.
 */
final class ClaimLengthAdversarialSpec extends AnyFunSuite with Matchers {
  private val K = Known.K
  private val Max = ClaimRenderer.MaxClaimTextChars

  private val path = "What is the shortest path between Mira Okafor and Lena Fischer?"

  /** Replaces the supporting works of every coauthorship edge of the fake. */
  private def withWorks(w: RuntimeWorlds.World)(works: (String, String) => Vector[String]): Unit =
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

  private def tag(a: String, b: String): String = {
    val i = K.All.indexOf(a) + 1
    val j = K.All.indexOf(b) + 1
    s"${math.min(i, j)}${math.max(i, j)}"
  }

  /** 15 ordinary work IDs per edge: a PATH_HOP sentence lists 10 and "and 5 more". */
  private def fifteen(a: String, b: String): Vector[String] =
    (1 to 15).toVector.map(n =>
      f"dblp:journals/scholarchain-adversarial/Edge${tag(a, b)}-Paper$n%02d"
    )

  /** 12 work IDs of about 230 characters: one listing sentence of 10 exceeds the limit alone. */
  private def huge(a: String, b: String): Vector[String] =
    (1 to 12).toVector.map(n => f"dblp:journals/${"v" * 200}/E${tag(a, b)}P$n%02d")

  private def facts(data: ujson.Value): Vector[(String, ujson.Obj)] =
    data.obj("evidence").arr.toVector.map(e => e.obj("evidenceId").str -> e.obj("fact").obj)

  private def kindOf(f: ujson.Obj): String = f("fact").str
  private def idOf(f: ujson.Obj, k: String): Option[String] = f("ids").obj.get(k).map(_.str)

  /** The default draft's claims that cite `ev`. */
  private def claimsCiting(d: ujson.Obj, ev: String): Vector[ujson.Value] =
    d("claims").arr.toVector.filter(c => c.obj("evidenceIds").arr.exists(_.str == ev))

  private def claim(text: String, as: Vector[ujson.Value]): ujson.Obj =
    ujson.Obj(
      "text" -> text,
      "evidenceIds" -> ujson.Arr.from(as.map(_.obj("evidenceId").str).distinct.map(ujson.Str(_))),
      "assertions" -> ujson.Arr.from(as)
    )

  private def scripted(build: (ujson.Obj, ujson.Value) => Unit): ScriptedLlmPort =
    new ScriptedLlmPort(
      LocalRuleModel.DefaultModel,
      req =>
        if (req.promptName != PromptRegistry.SynthesisName) new LocalRuleModel().respond(req)
        else {
          val d = LocalRuleModel.synthesize(req.data)
          build(d, req.data)
          Right(ujson.write(d))
        }
    )

  /** The hop evidence of the path in path order (R1 - R3, R3 - R4, R4 - R5). */
  private def hopEvidence(data: ujson.Value): Vector[String] = {
    val hops = facts(data).filter((_, f) => kindOf(f) == "PATH_HOP")
    Vector(K.R1 -> K.R3, K.R3 -> K.R4, K.R4 -> K.R5).flatMap { (x, y) =>
      hops.collectFirst {
        case (ev, f) if Set(idOf(f, "researcher"), idOf(f, "researcherB")).flatten == Set(x, y) =>
          ev
      }
    }
  }

  private def pathEvidence(data: ujson.Value): String =
    facts(data)
      .collectFirst { case (ev, f) if kindOf(f) == "PATH" => ev }
      .getOrElse(
        throw new AssertionError("the bundle holds no PATH fact")
      )

  /** The statements of the default draft's claims about `ev`, in draft order. */
  private def statementsOf(d: ujson.Obj, ev: String): Vector[ujson.Value] =
    claimsCiting(d, ev).flatMap(
      _.obj("assertions").arr.toVector.filter(_.obj("evidenceId").str == ev)
    )

  private def run(w: RuntimeWorlds.World, n: Int, llm: ScriptedLlmPort): WorkflowResult =
    w.workflow(llm).run(queryId(n), path).fold(e => fail(e), identity)

  private def reviewByText(r: WorkflowResult, text: String): ClaimReview =
    reviewOf(r, text).getOrElse(fail(s"'$text' is not in the verification report"))

  private def sentencesOf(r: WorkflowResult, rv: ClaimReview): Vector[RenderedStatement] =
    expectedSentences(r, rv).fold(e => fail(e), identity)

  /** Every text persisted by the world's stores: S3 object bodies and metadata, DynamoDB items. */
  private def persisted(w: RuntimeWorlds.World): Vector[(String, String)] =
    w.stores.s3.keys.flatMap { (bucket, key) =>
      val o = w.stores.s3.stored(bucket, key).get
      Vector(s"s3://$bucket/$key" -> new String(o.bytes, UTF_8)) ++
        o.metadata.toVector.map((k, v) => s"s3://$bucket/$key#$k" -> v)
    } ++ RuntimeWorlds.Tables.flatMap(t => w.stores.dynamo.items(t).map(i => t -> i.toString))

  /**
   * Every ID and number of a shown claim, checked against the stored evidence: each researcher ID
   * is whole (64 hex digits) and on the path; each work ID is one of the cited hop's stored works,
   * whole; each "Supporting works: ... and N more." lists the hop's first 10 stored works and N is
   * the number of the others; every other number is a stored number of a cited fact.
   */
  private def tokenProblems(r: WorkflowResult, text: String): Vector[String] = {
    val ev = r.evidence.get
    val hops = ev.facts.values.toVector.filter(_.fact == FactKind.PathHop)
    val pathFacts = ev.facts.values.toVector.filter(_.fact == FactKind.Path)
    val onPath = pathFacts.flatMap(_.list(FactKeys.Nodes)).toSet
    val stored = hops.flatMap(_.list(FactKeys.Works)).toSet
    val researcherIds = "scr:v1:[0-9a-f]*".r.findAllIn(text).toVector
    val badResearchers = researcherIds.filterNot(id => id.length == 71 && onPath.contains(id))
    val workIds = "dblp:[^\\s,]+".r.findAllIn(text).toVector.map(_.stripSuffix("."))
    val badWorks = workIds.filterNot(stored.contains)
    val listing = "Supporting works: ((?:dblp:[^\\s,]+(?:, )?)+?)(?: and (\\d+) more)?\\.(?: |$)".r
    val listingProblems = listing.findAllMatchIn(text).toVector.flatMap { m =>
      val listed = m.group(1).split(", ").toVector
      val more = Option(m.group(2)).map(_.toInt).getOrElse(0)
      hops.find(h => listed.forall(h.list(FactKeys.Works).contains)) match {
        case None => Vector(s"no hop holds the listed works $listed")
        case Some(h) =>
          val ws = h.list(FactKeys.Works)
          (if (listed == ws.take(ClaimRenderer.MaxWorksListed)) Vector.empty
           else Vector(s"listed $listed are not the first stored works ${ws.take(10)}")) ++
            (if (more == ws.size - listed.size) Vector.empty
             else
               Vector(s"'and $more more' but ${ws.size - listed.size} stored works are not listed"))
      }
    }
    val storedNumbers =
      (hops ++ pathFacts).flatMap(_.numbers.values).toSet ++
        hops.map(h => (h.list(FactKeys.Works).size - ClaimRenderer.MaxWorksListed).toDouble)
    val stripped = (researcherIds ++ workIds ++ Vector(K.Window))
      .sortBy(-_.length)
      .foldLeft(text)((t, id) => t.replace(id, " "))
    val badNumbers = "\\d+(?:\\.\\d+)?".r
      .findAllIn(stripped)
      .toVector
      .filterNot(n => storedNumbers.contains(n.toDouble))
    badResearchers.map(x => s"researcher token '$x' is cut or not on the path") ++
      badWorks.map(x => s"work token '$x' is cut or not stored") ++ listingProblems ++
      badNumbers.map(x => s"number '$x' is not a stored number")
  }

  /** The identity item of every researcher whose resolved name is written in `text`. */
  private def identityItemsNamedIn(r: WorkflowResult, text: String): Set[String] =
    r.evidence.get.facts.toVector.collect {
      case (id, f)
          if f.fact == FactKind.ResearcherIdentity &&
            f.id(FactKeys.Researcher)
              .exists(rid =>
                f.text(FactKeys.DisplayName).exists(n => text.contains(s"$n ($rid)"))
              ) =>
        id
    }.toSet

  // ---- a claim whose full rendering exceeds the limit -------------------------------------------

  test(
    "B1: an over-length path claim shows a whole-sentence prefix, WEAKENED, ids and counts whole"
  ) {
    val marker = "LONGCLAIM-MODELTEXT-7731"
    val text = s"$marker The path from Mira Okafor to Lena Fischer and all of its works."
    val w = Known.world(withSemantic = false)
    withWorks(w)(fifteen)
    val r = run(
      w,
      67_001,
      scripted { (d, data) =>
        // Hop statements first (each PATH_HOP sentence lists 10 works and "and 5 more"), then the
        // path statements: 10 statements, the limit of a claim is 12.
        val evs = hopEvidence(data) :+ pathEvidence(data)
        val as = evs.flatMap(statementsOf(d, _)).take(12)
        // The default path and hop claims are left out, so a sentence held back here is shown by
        // no other claim, and the persistence check below is not vacuous.
        val others = d("claims").arr.toVector.filterNot(c =>
          c.obj("evidenceIds").arr.exists(e => evs.contains(e.str))
        )
        d("claims") = ujson.Arr.from(others :+ claim(text, as))
      }
    )
    r.outcome shouldBe QueryOutcome.Answered
    val rv = reviewByText(r, text)
    val sentences = sentencesOf(r, rv)
    val full = ClaimRenderer.join(sentences)
    val (in, out) = wholeSentenceFit(sentences)
    withClue(s"${describe(rv)}\nfull rendering (${full.length}): $full\n") {
      // Preconditions of the attack: over the limit, several sentences, some held back.
      rv.passed.size should be >= 8
      full.length should be > Max
      in should not be empty
      out should not be empty
      // The decided verification record (version 2): VERIFIED, and the persisted action is the
      // shown one. Some sentences fit (`in`) and some do not (`out`), so by the rule it is
      // WEAKENED, not KEPT (Phase 9 deviation L3 closed).
      rv.verification.status shouldBe VerificationStatus.Verified
      rv.verification.action shouldBe ClaimAction.Weakened
      rv.shownAction shouldBe ClaimAction.Weakened
      rv.notShownForLength shouldBe out.map(_.statements).sum

      val shown = r.answer.get.claims
        .find(_.text == ClaimRenderer.join(in))
        .getOrElse(
          fail(s"no answer claim is the whole-sentence prefix '${ClaimRenderer.join(in)}'")
        )
      shown.text.length should be <= Max
      full should startWith(shown.text)
      full.charAt(shown.text.length) shouldBe ' '
      isWholeSentences(shown.text, sentences.map(_.text)) shouldBe true
      out.foreach(s => shown.text should not include s.text)
      shown.text should include("more.")
      noProblems(tokenProblems(r, shown.text))
      // Uncertainty: the fixed note with the count of statements not shown.
      shown.uncertainty.get should include(
        AnswerComposer.lengthUncertainty(out.map(_.statements).sum, rv.passed.size)
      )
      shown.uncertainty.get should include(
        s"${out.map(_.statements).sum} of the ${rv.passed.size} supported statement(s) are not shown"
      )
      // A VERIFIED claim gets the length note only: none of its statements is unsupported, so the
      // partial-support note ("<STATUS>: shown only for the n of m ...") does not apply.
      shown.uncertainty.get should not include "shown only for the"
      // The answer-level note (rag step d wording, Phase 10).
      r.answer.get.uncertainty.get should include(
        "Some claims are shown only in part, as those of their whole sentences that fit the " +
          "claim text limit (a sentence is never cut); see each claim's uncertainty."
      )
      // Version 2: the persisted record pins exactly the text the user sees, and its answer
      // ordinal is the position of that claim in the answer.
      rv.verification.shownTextHash shouldBe Some(
        scholarchain.core.ids.StableIds.textHash(shown.text)
      )
      rv.verification.shownOrdinal shouldBe Some(r.answer.get.claims.indexOf(shown))
      shown.ordinal shouldBe r.answer.get.claims.indexOf(shown)
      // Evidence: exactly the items of the shown statements and the identity items of the names
      // written; a sentence not shown adds nothing.
      val statementItems = in.flatMap(_.evidenceIds.headOption).toSet
      shown.evidenceIds.toSet shouldBe statementItems ++ identityItemsNamedIn(r, shown.text)
      val heldBackOnly = out.flatMap(_.evidenceIds.headOption).toSet -- statementItems
      heldBackOnly.foreach(id => shown.evidenceIds should not contain id)
      shown.verificationStatus shouldBe VerificationStatus.Verified

      // In memory: the record keeps the model text and the full rendering.
      val rec = r.verification.get.records
        .find(_.claimId == rv.verification.claimId)
        .getOrElse(fail("no record of the claim"))
      rec.modelText shouldBe text
      rec.fullRendering shouldBe Some(full)
      rec.shownText shouldBe Some(shown.text)
      rec.shownAction shouldBe ClaimAction.Weakened
      rec.notShownForLength shouldBe out.map(_.statements).sum

      // Persisted: neither the model text nor the full rendering, nor any held-back sentence that
      // no shown claim also shows.
      r.auditWrite.complete shouldBe true
      val answerTexts = r.answer.get.claims.map(_.text)
      val heldBack = out.map(_.text).filterNot(t => answerTexts.exists(_.contains(t)))
      heldBack should not be empty
      val texts = persisted(w)
      texts.size should be > 1
      texts.foreach { (where, body) =>
        withClue(s"$where: ") {
          body should not include marker
          body should not include full
          heldBack.foreach(t => body should not include t)
        }
      }
    }
    noProblems(contractProblems(r) ++ oddCharacters(r))
  }

  // ---- a single sentence longer than the limit, and a claim with nothing that fits ---------------

  test("B1: a single overlong sentence is dropped; a claim with no fitting sentence is REMOVED") {
    val onlyLong = "LONGCLAIM-ONLY-OVERLONG-5512 The first hop and its works."
    val mixed = "LONGCLAIM-MIXED-5513 The first two hops."
    val w = Known.world(withSemantic = false)
    // The first hop (R1 - R3) gets work IDs so long that its listing sentence exceeds the limit
    // alone; the other edges keep 15 ordinary works.
    withWorks(w)((a, b) => if (Set(a, b) == Set(K.R1, K.R3)) huge(a, b) else fifteen(a, b))
    val r = run(
      w,
      67_002,
      scripted { (d, data) =>
        val hops = hopEvidence(data)
        val first = statementsOf(d, hops(0))
        val firstHop = first.filter(_.obj("kind").str == "PATH_HOP")
        val firstJoint = first.filter(_.obj("kind").str == "NUMERIC_VALUE")
        val secondHop = statementsOf(d, hops(1)).filter(_.obj("kind").str == "PATH_HOP")
        d("claims").arr += claim(onlyLong, firstHop)
        d("claims").arr += claim(mixed, firstHop ++ firstJoint ++ secondHop)
      }
    )
    r.outcome shouldBe QueryOutcome.Answered
    val gone = reviewByText(r, onlyLong)
    val part = reviewByText(r, mixed)
    val goneSentences = sentencesOf(r, gone)
    val partSentences = sentencesOf(r, part)
    withClue(s"only-overlong: ${describe(gone)}\nmixed: ${describe(part)}\n") {
      // Preconditions: both claims verify; the first-hop sentence alone is over the limit.
      gone.verification.status shouldBe VerificationStatus.Verified
      part.verification.status shouldBe VerificationStatus.Verified
      goneSentences.size shouldBe 1
      goneSentences.head.text.length should be > Max
      partSentences.size shouldBe 3
      partSentences.head.text shouldBe goneSentences.head.text

      // The claim with no fitting sentence: REMOVED, counted, kept in the report and records.
      gone.shown shouldBe false
      gone.removedForLength shouldBe true
      gone.shownAction shouldBe ClaimAction.Removed
      gone.shownText shouldBe None
      val goneRec = r.verification.get.records.find(_.claimId == gone.verification.claimId).get
      goneRec.fullRendering shouldBe Some(goneSentences.head.text)
      goneRec.modelText shouldBe onlyLong
      r.verification.get.report.results.map(_.claimId) should contain(gone.verification.claimId)

      // The mixed claim: the overlong sentence is dropped, the other two are shown whole.
      val expectedShown = ClaimRenderer.join(partSentences.drop(1))
      expectedShown.length should be <= Max
      part.shownText shouldBe Some(expectedShown)
      part.shownAction shouldBe ClaimAction.Weakened
      part.notShownForLength shouldBe 1
      val shown = r.answer.get.claims
        .find(_.text == expectedShown)
        .getOrElse(
          fail(s"no answer claim is '$expectedShown'")
        )
      shown.uncertainty.get should include(AnswerComposer.lengthUncertainty(1, part.passed.size))
      shown.evidenceIds.toSet shouldBe
        partSentences.drop(1).flatMap(_.evidenceIds.headOption).toSet ++
        identityItemsNamedIn(r, shown.text)
      noProblems(tokenProblems(r, shown.text))

      // No shown text holds any part of the overlong sentence's work IDs.
      r.answer.get.claims.foreach(_.text should not include ("v" * 50))

      // Version 2: the claim removed for length is persisted VERIFIED / REMOVED, with no shown
      // text hash and no answer ordinal.
      gone.verification.action shouldBe ClaimAction.Removed
      gone.verification.shownTextHash shouldBe None
      gone.verification.shownOrdinal shouldBe None
      part.verification.action shouldBe ClaimAction.Weakened
      part.verification.shownTextHash shouldBe Some(
        scholarchain.core.ids.StableIds.textHash(expectedShown)
      )

      // The summary counts every claim with no fitting sentence, computed here from the rule. The
      // filter reads the STATUS (a status that allows showing: VERIFIED or PARTIALLY_SUPPORTED),
      // not the persisted action: since version 2 a claim removed for length is persisted REMOVED,
      // so a filter on KEPT / WEAKENED would never count one.
      val removedForLength = r.verification.get.reviews.count { rv =>
        (rv.verification.status == VerificationStatus.Verified ||
          rv.verification.status == VerificationStatus.PartiallySupported) &&
        expectedSentences(r, rv).toOption.exists(s => s.nonEmpty && wholeSentenceFit(s)._1.isEmpty)
      }
      removedForLength should be >= 1
      r.answer.get.summary should include(s", $removedForLength removed as too long to show whole")
      r.answer.get.uncertainty.get should include(
        s"$removedForLength claim(s) were removed because none of their sentences fits"
      )
      r.answer.get.claims.size shouldBe r.verification.get.reviews.count(_.shown)

      // Persisted objects hold neither model text nor the overlong sentence.
      r.auditWrite.complete shouldBe true
      persisted(w).foreach { (where, body) =>
        withClue(s"$where: ") {
          body should not include "LONGCLAIM-"
          body should not include goneSentences.head.text
        }
      }
    }
    noProblems(contractProblems(r) ++ oddCharacters(r))
  }

  private def noProblems(p: Vector[String]): Unit =
    withClue(p.mkString("\n", "\n", "\n"))(p shouldBe empty)
}
