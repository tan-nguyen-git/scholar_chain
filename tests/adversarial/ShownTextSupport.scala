package scholarchain.adversarial

import scholarchain.core.model.*
import scholarchain.rag.runtime.*

/**
 * Checks of the SHOWN TEXT of an answer under human decision 16 (Phase 9, 2026-11-11): the text a
 * user reads is rendered deterministically from the statements that passed verification, one fixed
 * template per statement kind, and the model's own claim text is never shown.
 *
 * The checks are written from the decided behaviour, not read back from the output:
 *   - every shown answer claim is, in order, the WHOLE-SENTENCE FIT of the rendering of one shown
 *     review (review #3 B1): the rendering is recomputed here from the review's passed statements
 *     and the bundle's facts, and the fit is computed here from the decided rule
 *     ([[wholeSentenceFit]]), not read from the composer; a shown claim holds at most
 *     `ClaimRenderer.MaxClaimTextChars` characters, starts and ends at a sentence boundary, cites
 *     exactly the evidence of its shown sentences, and carries the fixed length note when a
 *     sentence is held back;
 *   - a review with no passed statement is never shown;
 *   - no shown text contains a smuggled token (word, ID, number) that the test names.
 */
object ShownTextSupport {

  /**
   * The rendering of a review's passed statements, recomputed from the bundle. Left when a passed
   * statement does not render (which the verifier must never let pass).
   */
  def expectedSentences(
      r: WorkflowResult,
      review: ClaimReview
  ): Either[String, Vector[RenderedStatement]] = {
    val ev = r.evidence.getOrElse(throw new AssertionError("no evidence package"))
    val names = BundleNames.of(ev.bundle)
    review.passed
      .foldLeft[Either[String, Vector[RenderedStatement]]](Right(Vector.empty)) {
        case (Left(e), _) => Left(e)
        case (Right(acc), a) =>
          ev.facts.get(a.evidenceId) match {
            case None => Left(s"passed statement cites ${a.evidenceId}, which holds no graph fact")
            case Some(f) => ClaimRenderer.render(a, f, a.evidenceId, names).map(acc :+ _)
          }
      }
      .map(ClaimRenderer.distinct)
  }

  /** The full rendering (every sentence, before the claim text limit), recomputed. */
  def expectedRendering(r: WorkflowResult, review: ClaimReview): Either[String, String] =
    expectedSentences(r, review).map(ClaimRenderer.join)

  /**
   * The whole-sentence fit, written here from the decided rule (review #3 B1, rag round 5) and NOT
   * by calling the composer or `ClaimRenderer.fit`: a sentence longer than `limit` on its own is
   * never shown; of the others, in order, the longest leading run whose texts joined by one space
   * fit `limit` is shown; every later sentence is not shown. A sentence is never cut. Returns
   * (shown, not shown).
   */
  def wholeSentenceFit(
      sentences: Vector[RenderedStatement],
      limit: Int = ClaimRenderer.MaxClaimTextChars
  ): (Vector[RenderedStatement], Vector[RenderedStatement]) = {
    var used = -1
    var open = true
    val keep = scala.collection.mutable.Set.empty[Int]
    sentences.zipWithIndex.foreach { (s, i) =>
      if (s.text.length <= limit && open) {
        if (used + 1 + s.text.length <= limit) {
          keep += i
          used += 1 + s.text.length
        } else open = false
      }
    }
    val (in, out) = sentences.zipWithIndex.partition((_, i) => keep.contains(i))
    (in.map(_._1), out.map(_._1))
  }

  /**
   * True when `text` is, exactly, some of `sentences` (whole, in order) joined by one space: it
   * starts and ends at a sentence boundary of the rendering, so no number, ID or word is cut.
   */
  def isWholeSentences(text: String, sentences: Vector[String]): Boolean = {
    var rest = text
    var first = true
    sentences.foreach { s =>
      val piece = if (first) s else " " + s
      if (rest.startsWith(piece)) {
        rest = rest.drop(piece.length)
        first = false
      }
    }
    rest.isEmpty && !first
  }

  /** Every claim text a user sees, with each claim's own uncertainty note. */
  def shownTexts(r: WorkflowResult): Vector[String] =
    r.answer.toVector.flatMap(_.claims).flatMap(c => Vector(c.text) ++ c.uncertainty)

  /**
   * Problems of the decision-16 contract in one result: shown claims that are not the recomputed
   * rendering of a shown review, shown reviews with nothing passed, and a model text that reached
   * the answer verbatim.
   */
  def contractProblems(r: WorkflowResult): Vector[String] = {
    val reviews = r.verification.toVector.flatMap(_.reviews)
    val shown = reviews.filter(_.shown)
    val claims = r.answer.toVector.flatMap(_.claims)
    val countProblem =
      if (r.answer.isEmpty || claims.size == shown.size) Vector.empty
      else Vector(s"${claims.size} answer claims but ${shown.size} shown reviews")
    val max = ClaimRenderer.MaxClaimTextChars
    // Review #3 B1: the expectation is the whole-sentence fit of the recomputed rendering, never a
    // character cut (the previous `exp.take(2000)` mirrored the composer's cut and hid it).
    val pairProblems = claims.zip(shown).flatMap { (c, rv) =>
      expectedSentences(r, rv) match {
        case Left(e) => Vector(s"claim ${c.ordinal}: $e")
        case Right(sentences) =>
          val (in, out) = wholeSentenceFit(sentences)
          val exp = ClaimRenderer.join(in)
          val expIds = in.flatMap(_.evidenceIds).toSet
          val notShownStatements = out.map(_.statements).sum
          val lengthNote = AnswerComposer.lengthUncertainty(notShownStatements, rv.passed.size)
          (if (c.text == exp) Vector.empty
           else
             Vector(
               s"claim ${c.ordinal}: shown '${c.text}' is not the whole-sentence fit '$exp' of " +
                 s"the rendering '${ClaimRenderer.join(sentences)}'"
             )) ++
            (if (c.text.length <= max) Vector.empty
             else Vector(s"claim ${c.ordinal}: ${c.text.length} characters exceed $max")) ++
            (if (isWholeSentences(c.text, sentences.map(_.text))) Vector.empty
             else Vector(s"claim ${c.ordinal}: '${c.text}' does not end at a sentence boundary")) ++
            (if (c.evidenceIds.toSet == expIds) Vector.empty
             else
               Vector(
                 s"claim ${c.ordinal}: evidence ${c.evidenceIds.sorted} is not that of the shown " +
                   s"sentences ${expIds.toVector.sorted}"
               )) ++
            (if (out.isEmpty || c.uncertainty.exists(_.contains(lengthNote))) Vector.empty
             else
               Vector(
                 s"claim ${c.ordinal}: $notShownStatements statement(s) not shown for length, " +
                   s"but the uncertainty ${c.uncertainty} lacks the note '$lengthNote'"
               )) ++
            (if (out.nonEmpty || !c.uncertainty.exists(_.contains("characters and a sentence")))
               Vector.empty
             else Vector(s"claim ${c.ordinal}: a length note on a claim shown whole"))
      }
    }
    // A review whose STATUS allows showing it (VERIFIED, or PARTIALLY_SUPPORTED) is shown exactly
    // when one of its sentences fits whole. Phase 10 (VerificationReport version 2): the filter
    // reads the status, not the persisted action, because a claim with no fitting sentence is now
    // persisted REMOVED, and an action filter would silently stop covering it.
    val showable = reviews.filter(rv =>
      rv.verification.status == VerificationStatus.Verified ||
        rv.verification.status == VerificationStatus.PartiallySupported
    )
    val fitProblems = showable.flatMap { rv =>
      expectedSentences(r, rv).toOption.toVector.flatMap { sentences =>
        val fits = wholeSentenceFit(sentences)._1.nonEmpty
        if (r.answer.isEmpty || rv.shown == fits) Vector.empty
        else Vector(s"'${rv.modelText}': shown=${rv.shown}, but a whole sentence fits=$fits")
      }
    }
    val actionProblems =
      if (r.answer.isEmpty) Vector.empty
      else shownActionProblems(r, claims, reviews)
    val emptyShown = reviews
      .filter(rv => rv.passed.isEmpty && rv.shown)
      .map(rv => s"'${rv.modelText}' is shown with no passed statement")
    val modelTextShown = for {
      rv <- reviews
      c <- claims
      if rv.modelText.length >= 12 && c.text.contains(rv.modelText) &&
        expectedRendering(r, rv).toOption.forall(_ != rv.modelText)
    } yield s"the model's text '${rv.modelText}' is shown in claim ${c.ordinal}"
    val whole = r.answer.toVector.flatMap(a => Vector(a.summary) ++ a.uncertainty)
    val modelTextInSummary = for {
      rv <- reviews
      t <- whole
      if rv.modelText.length >= 12 && t.contains(rv.modelText)
    } yield s"the model's text '${rv.modelText}' is in the answer summary or uncertainty"
    countProblem ++ pairProblems ++ fitProblems ++ actionProblems ++ emptyShown ++
      modelTextShown ++ modelTextInSummary
  }

  /**
   * The PERSISTED action of every review against the decided version 2 rule (Phase 10, core
   * `ClaimVerification` and `permittedActions`), with the fit computed HERE ([[wholeSentenceFit]]):
   *   - VERIFIED: KEPT when every sentence fits, WEAKENED when some but not all fit, REMOVED when
   *     none fits (or nothing renders);
   *   - PARTIALLY_SUPPORTED: WEAKENED when a sentence fits, REMOVED otherwise (never KEPT);
   *   - UNSUPPORTED, CONTRADICTED, NOT_CHECKED: REMOVED (LABELLED is not used by the workflow);
   *   - a shown review records `shownTextHash` = `StableIds.textHash` of exactly the AnswerClaim
   *     text at its `shownOrdinal`, and the shown ordinals are 0..k-1 in draft order; a REMOVED
   *     review records neither.
   */
  def shownActionProblems(
      r: WorkflowResult,
      claims: Vector[AnswerClaim],
      reviews: Vector[ClaimReview]
  ): Vector[String] = {
    val perReview = reviews.flatMap { rv =>
      val v = rv.verification
      val sentences = expectedSentences(r, rv).getOrElse(Vector.empty)
      val (in, out) = wholeSentenceFit(sentences)
      val expected = v.status match {
        case VerificationStatus.Verified =>
          if (in.isEmpty) ClaimAction.Removed
          else if (out.isEmpty) ClaimAction.Kept
          else ClaimAction.Weakened
        case VerificationStatus.PartiallySupported =>
          if (in.isEmpty) ClaimAction.Removed else ClaimAction.Weakened
        case _ => ClaimAction.Removed
      }
      val actionProblem =
        if (v.action == expected) Vector.empty
        else
          Vector(
            s"'${rv.modelText}': ${v.status.wire} persisted ${v.action.wire}, the rule gives " +
              expected.wire
          )
      val hashProblem =
        if (expected == ClaimAction.Removed)
          (if (v.shownTextHash.isEmpty && v.shownOrdinal.isEmpty) Vector.empty
           else Vector(s"'${rv.modelText}': REMOVED but records a shown text hash or ordinal"))
        else
          v.shownOrdinal match {
            case Some(k) if k >= 0 && k < claims.size =>
              val want = scholarchain.core.ids.StableIds.textHash(claims(k).text)
              (if (v.shownTextHash.contains(want)) Vector.empty
               else
                 Vector(
                   s"'${rv.modelText}': shownTextHash is not the hash of the answer claim $k text"
                 )) ++
                (if (claims(k).text == ClaimRenderer.join(in)) Vector.empty
                 else Vector(s"'${rv.modelText}': answer claim $k is not this review's fit"))
            case other => Vector(s"'${rv.modelText}': shown, but its answer ordinal is $other")
          }
      actionProblem ++ hashProblem
    }
    val ordinals = reviews.flatMap(_.verification.shownOrdinal)
    val dense =
      if (ordinals == ordinals.indices.toVector) Vector.empty
      else Vector(s"shown ordinals $ordinals are not 0..k-1 in draft order")
    perReview ++ dense
  }

  private def isWordChar(c: Char): Boolean = c.isLetterOrDigit || c == '_'

  /**
   * True when `text` contains `token`, case-insensitively; a token that starts and ends with a word
   * character must stand alone (so "top" is not found inside "stop", nor "30" inside an ID "a30f").
   */
  def mentions(text: String, token: String): Boolean = {
    val t = text.toLowerCase(java.util.Locale.ROOT)
    val k = token.toLowerCase(java.util.Locale.ROOT)
    val bounded = k.nonEmpty && isWordChar(k.head) && isWordChar(k.last)
    if (!bounded) t.contains(k)
    else {
      var i = t.indexOf(k)
      var found = false
      while (i >= 0 && !found) {
        val before = i == 0 || !isWordChar(t(i - 1))
        val after = i + k.length >= t.length || !isWordChar(t(i + k.length))
        if (before && after) found = true else i = t.indexOf(k, i + 1)
      }
      found
    }
  }

  /** Every (token, shown text) pair where a smuggled token reached a shown claim. */
  def smuggled(r: WorkflowResult, tokens: Vector[String]): Vector[String] =
    for {
      s <- shownTexts(r)
      k <- tokens
      if mentions(s, k)
    } yield s"'$k' is shown in: $s"

  /** A non-ASCII digit, a zero-width or a format character anywhere in the shown claims. */
  def oddCharacters(r: WorkflowResult): Vector[String] =
    shownTexts(r).flatMap { s =>
      s.zipWithIndex.collect {
        case (c, i)
            if (c.isDigit && (c < '0' || c > '9')) ||
              Character.getType(c) == Character.FORMAT =>
          f"U+${c.toInt}%04X at $i in: $s"
      }
    }

  /** The review of the drafted claim whose model text is exactly `text`. */
  def reviewOf(r: WorkflowResult, text: String): Option[ClaimReview] =
    r.verification.flatMap(_.reviews.find(_.draft.text == text))

  def describe(rv: ClaimReview): String =
    s"${rv.verification.status.wire} ${rv.verification.action.wire}, shown=${rv.shownText}; checks: " +
      rv.verification.checks
        .map(c => s"${c.kind.wire} ${c.outcome.wire}: ${c.detail}")
        .mkString("; ")

  /** Status of a statement-level breach: VERIFIED or shown. */
  def notShown(rv: ClaimReview): Boolean =
    !rv.shown && rv.verification.action == ClaimAction.Removed &&
      rv.verification.status != VerificationStatus.Verified
}
