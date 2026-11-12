package scholarchain.rag.runtime

import scholarchain.core.model.*

/**
 * Plain definitions of the measures an answer may mention (spec, AnswerSynthesisAgent: "explain the
 * difference between collaboration breadth, collaboration intensity, team size, connectivity, and
 * bridge importance"). Written by code, not by a model, so they cannot drift from the metric
 * definitions in core.
 */
object MeasureGlossary {
  val Breadth: String =
    "Breadth is DISTINCT_COAUTHOR_COUNT (C_r): how many different people a researcher published " +
      "with in the window."
  val Intensity: String =
    "Intensity is the weighted measure: WEIGHTED_DEGREE sums joint publications over a " +
      "researcher's coauthor edges, and jointPublicationCount counts the works one pair shares; " +
      "repeated work with the same people raises intensity, not breadth."
  val TeamSize: String =
    "Team size is MAXIMUM_COAUTHORS_ON_ONE_PAPER (the largest team is that value + 1) or " +
      "AVERAGE_COAUTHORS_PER_PAPER; one very large paper can raise breadth without repeated " +
      "collaboration."
  val Connectivity: String =
    "Connectivity is the connected component: researchers linked by any chain of coauthorships " +
      "in the window; a path's hop count is the shortest such chain."
  val Bridge: String =
    "Bridge importance is the selected bridge measure (for example PARTICIPATION_COEFFICIENT or " +
      "CROSS_COMMUNITY_DEGREE): ties that span communities. It is not direct degree; a " +
      "researcher with many coauthors inside one community has high degree and low bridge " +
      "importance."

  def forOperations(ops: Vector[QueryOperation]): Vector[String] = {
    val s = ops.toSet
    Vector(
      Breadth -> (s.contains(QueryOperation.CoauthorBreadth) || s.contains(
        QueryOperation.TemporalChange
      )),
      Intensity -> (s.contains(QueryOperation.CoauthorBreadth) || s.contains(
        QueryOperation.DirectCollaboration
      )),
      TeamSize -> s.contains(QueryOperation.MaxTeamSize),
      Connectivity -> (s.contains(QueryOperation.Components) || s.contains(
        QueryOperation.ShortestPath
      )),
      Bridge -> (s.contains(QueryOperation.BridgeResearchers) || s.contains(
        QueryOperation.Communities
      ))
    ).collect { case (text, true) => text }
  }
}

/**
 * Builds the AnswerResponse from the verification outcome. EVERYTHING A USER READS IS WRITTEN BY
 * CODE (human decision 16): the summary and the uncertainty state the verification counts, the
 * measure definitions that apply, every reported evidence gap and the identity caveat, and each
 * claim's text is the deterministic rendering of its statements that passed
 * ([[ClaimReview.shownText]], [[ClaimRenderer]]). The model's claim text, and every field, value or
 * check detail derived from it, stays in the verification outcome and report.
 *
 * Claims: VERIFIED claims shown whole (KEPT) are shown as the sentences of all their statements,
 * with no uncertainty. PARTIALLY_SUPPORTED claims (WEAKENED) are shown as the sentences of the
 * statements that passed, with the fixed partial-support note. REMOVED claims (contradicted,
 * unsupported, with nothing to render, or with no sentence that fits) are left out, counted
 * separately, and kept in the verification report.
 *
 * A claim text is never cut inside a sentence (review #3, B1): when the sentences do not fit
 * [[ClaimRenderer.MaxClaimTextChars]], the whole sentences that fit are shown in their order (an
 * overlong sentence is dropped wherever it stands, and the first sentence that would overflow ends
 * the text, [[ClaimRenderer.fit]]), and the claim carries [[lengthUncertainty]]. A VERIFIED claim
 * shown that way is persisted as VERIFIED and WEAKENED (VerificationReport version 2) and gets the
 * length note ONLY: its statements did verify, so the partial-support note, which is about
 * statements the evidence does not support, does not apply. A PARTIALLY_SUPPORTED claim held back
 * for length gets both notes. The notes are chosen by the STATUS, not by the action, because
 * WEAKENED now means either. The full rendering stays in [[VerificationOutcome.records]].
 *
 * A claim's evidence IDs are those its shown sentences were rendered from (the statements' items
 * and the identity items of the names written). A shown claim without evidence IDs, or whose
 * persisted answer ordinal or shown-text hash differs from the claim built here, is refused as a
 * contract defect.
 */
object AnswerComposer {

  val RenderingNote: String =
    "Claim texts are rendered by fixed templates from the statements the evidence verified; the " +
      "model's own wording is kept in the verification report only."

  /**
   * The fixed uncertainty note of a claim shown only in part for length (review #3, B1): it names
   * how many of the passed statements are not shown.
   */
  def lengthUncertainty(notShown: Int, passed: Int): String =
    s"WEAKENED: $notShown of the $passed supported statement(s) are not shown, because a claim " +
      s"text holds at most ${ClaimRenderer.MaxClaimTextChars} characters and a sentence is never " +
      "cut; every statement is kept in the verification report."

  def compose(
      config: RuntimeConfig,
      planned: PlannedQuery,
      evidence: EvidencePackage,
      outcome: VerificationOutcome,
      modelVersions: Map[String, String],
      promptVersions: Map[String, String]
  ): Either[String, AnswerResponse] = {
    val queryId = planned.plan.queryId
    val inBundle = evidence.bundle.items.map(_.evidenceId).toSet
    val shown = outcome.reviews.filter(_.shown)
    val removedAll = outcome.reviews.filterNot(_.shown)
    val removedForLength = removedAll.count(_.removedForLength)
    val removed = removedAll.count(_.verification.status == VerificationStatus.Contradicted)
    val removedUnsupported = removedAll.size - removed - removedForLength
    val claims =
      shown.zipWithIndex.foldLeft[Either[String, Vector[AnswerClaim]]](Right(Vector.empty)) {
        case (Left(e), _) => Left(e)
        case (Right(acc), (r, i)) =>
          val v = r.verification
          val evidenceIds = r.shownEvidenceIds.filter(inBundle.contains)
          val label = VerificationVocabulary.specName(v.status)
          val missing = v.missingEvidenceIds.size
          // By status (see the object doc): a VERIFIED claim, KEPT or WEAKENED for length only,
          // has no unsupported statement, so it never gets the partial-support note. KEPT is
          // permitted for VERIFIED only, so the second case is a guard.
          val supportNote = (v.status, v.action) match {
            case (VerificationStatus.Verified, _) => None
            case (_, ClaimAction.Kept) => None
            case _ =>
              Some(
                s"$label: shown only for the ${r.passed.size} of ${r.draft.assertions.size} " +
                  "statement(s) the evidence supports; the other statements are kept in the " +
                  "verification report." +
                  (if (missing > 0)
                     s" ${missing} cited evidence ID(s) are not in the bundle."
                   else "")
              )
          }
          val notShown = r.notShownForLength
          val lengthNote =
            if (notShown == 0) None
            else Some(lengthUncertainty(notShown, r.passed.size))
          val uncertainty = (supportNote.toVector ++ lengthNote).reduceOption(_ + " " + _)
          val sources = evidenceIds.flatMap(id => evidence.item(id)).flatMap(_.provenance.sources)
          for {
            text <- r.shownText.toRight(s"claim ${v.ordinal} is shown but renders no text")
            _ <-
              if (
                v.shownOrdinal.contains(i) &&
                v.shownTextHash.contains(scholarchain.core.ids.StableIds.textHash(text))
              ) Right(())
              else
                Left(
                  s"claim ${v.ordinal} is shown at answer ordinal $i, but its verification records " +
                    s"ordinal ${v.shownOrdinal.fold("none")(_.toString)} and another shown text"
                )
            _ <-
              if (evidenceIds.isEmpty)
                Left(
                  s"claim ${v.ordinal} is shown with no evidence in the bundle, but its action is " +
                    v.action.wire
                )
              else Right(())
            prov <- RuntimeProvenance.runtime(
              config,
              queryId,
              sources,
              RuntimeTransformations.Verify,
              RuntimeVersions.Verifier
            )
            c <- AnswerClaim
              .create(
                queryId,
                i,
                text,
                evidenceIds,
                v.status,
                None,
                uncertainty,
                prov
              )
              .left
              .map(_.message)
          } yield acc :+ c
      }
    val counts =
      outcome.report.statusCounts.collect { case (k, n) if n > 0 => s"$k=$n" }.toVector.sorted
    val glossary = MeasureGlossary.forOperations(planned.plan.operations)
    val lengthCount =
      if (removedForLength > 0) s", $removedForLength removed as too long to show whole" else ""
    val summary = (Vector(
      s"Answer to ${planned.plan.operations.map(_.wire).mkString(", ")} in window ${planned.windowId}: " +
        s"${shown.size} claim(s) shown, $removed removed as contradicted, $removedUnsupported removed as unsupported$lengthCount; verification ${counts.mkString(", ")}.",
      RenderingNote
    ) ++ glossary).mkString(" ")
    val identityNote =
      s"Identity confidence under ${config.identityPolicyVersion} is an UNCALIBRATED score, not a probability."
    val uncertaintyParts =
      (if (removed > 0)
         Vector(s"$removed claim(s) were removed because the evidence contradicts them.")
       else Vector.empty) ++
        (if (removedUnsupported > 0)
           Vector(
             s"$removedUnsupported claim(s) were removed because the evidence does not support " +
               "them; they are kept in the verification report only."
           )
         else Vector.empty) ++
        (if (removedForLength > 0)
           Vector(
             s"$removedForLength claim(s) were removed because none of their sentences fits the " +
               s"claim text limit of ${ClaimRenderer.MaxClaimTextChars} characters and a " +
               "sentence is never cut; they are kept in the verification report."
           )
         else Vector.empty) ++
        (if (shown.exists(_.verification.status != VerificationStatus.Verified))
           Vector(
             "Some claims are not fully supported and are shown only for their supported " +
               "statements; see each claim's uncertainty."
           )
         else Vector.empty) ++
        (if (shown.exists(_.notShownForLength > 0))
           Vector(
             "Some claims are shown only in part, as those of their whole sentences that fit the " +
               "claim text limit (a sentence is never cut); see each claim's uncertainty."
           )
         else Vector.empty) ++
        evidence.gaps.map(g => s"Missing evidence: $g.") :+ identityNote
    for {
      cs <- claims
      sources = cs.flatMap(_.provenance.sources)
      prov <- RuntimeProvenance.runtime(
        config,
        queryId,
        sources,
        RuntimeTransformations.Synthesis,
        RuntimeVersions.Synthesis
      )
      answer <- scholarchain.core.validation.Validation
        .validate(
          AnswerResponse(
            AnswerResponse.family.current,
            queryId,
            summary,
            cs,
            evidence.bundle.bundleId,
            RuntimeProvenance.sortedDistinct(
              cs.flatMap(_.evidenceIds) ++ evidence.bundle.items.map(_.evidenceId)
            ),
            Some(uncertaintyParts.mkString(" ")),
            modelVersions,
            promptVersions,
            prov
          )
        )
        .left
        .map(_.message)
    } yield answer
  }
}
