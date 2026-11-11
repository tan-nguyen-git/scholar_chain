package scholarchain.core.ports

import scholarchain.core.model.{ResearcherCandidate, ResearcherResolution}
import scholarchain.core.validation.{ErrorCode, Validator}
import scholarchain.core.validation.Rules.*

// The researcher-name directory (Phase 9 human decision 3). The runtime resolver turns a typed name
// into candidates through this port; storage implements it over the loaded canonical researchers
// (a local implementation now; a cloud realisation is a scheduled infrastructure item).

/**
 * One name lookup. The constructor is private: [[ResearcherNameQuery.of]] checks the term, the
 * floor and the bound.
 *
 * @param nameTerm
 *   the caller's text, untrusted: an implementation compares it as data and never builds a query
 *   string from it
 * @param similarityFloor
 *   only candidates whose name similarity is at least this value are returned, in [0, 1]
 * @param limit
 *   most candidates returned, in [1, [[ResearcherNameQuery.MaxLimit]]]
 * @param identityPolicyVersion
 *   the identity policy whose canonical researchers are searched
 */
final case class ResearcherNameQuery private (
    nameTerm: String,
    similarityFloor: Double,
    limit: Int,
    identityPolicyVersion: String
)

object ResearcherNameQuery {
  val MaxLimit = 50

  def of(
      nameTerm: String,
      similarityFloor: Double,
      limit: Int,
      identityPolicyVersion: String
  ): Either[String, ResearcherNameQuery] = {
    val errs = ResearcherResolution.nameTermErrors(nameTerm) ++
      confidence(similarityFloor, "similarityFloor") ++
      check(
        limit >= 1 && limit <= MaxLimit,
        "limit",
        ErrorCode.NumericRange,
        s"must be in [1, $MaxLimit], got $limit"
      ) ++
      versionLabel(identityPolicyVersion, "identityPolicyVersion")
    if (errs.nonEmpty) Left(errs.map(_.render).mkString("; "))
    else Right(new ResearcherNameQuery(nameTerm, similarityFloor, limit, identityPolicyVersion))
  }
}

/**
 * The candidates one lookup found.
 *
 * @param candidates
 *   every candidate whose similarity clears the floor, up to the limit, in
 *   [[ResearcherCandidate.ordering]]
 * @param truncated
 *   true when more candidates clear the floor than were returned; a resolver then abstains
 * @param directoryVersion
 *   what the directory holds, for example the export run it was loaded from
 */
final case class ResearcherLookupResult(
    query: ResearcherNameQuery,
    candidates: Vector[ResearcherCandidate],
    truncated: Boolean,
    directoryVersion: String
)

object ResearcherLookupResult {
  given Validator[ResearcherLookupResult] = Validator.instance { r =>
    val cands = Option(r.candidates).getOrElse(Vector.empty).filter(_ != null)
    present(r.query, "query") ++
      eachNested(r.candidates, "candidates") ++
      (if (r.query == null) ok
       else
         check(
           cands.size <= r.query.limit,
           "candidates",
           ErrorCode.Invariant,
           s"at most ${r.query.limit} candidates"
         ) ++
           check(
             cands.forall(c =>
               c.nameSimilarity >= r.query.similarityFloor &&
                 c.identityPolicyVersion == r.query.identityPolicyVersion
             ),
             "candidates",
             ErrorCode.Invariant,
             "every candidate clears the floor under the queried identity policy"
           )) ++
      check(
        cands.map(_.researcherId).distinct.size == cands.size &&
          cands == cands.sorted(using ResearcherCandidate.ordering),
        "candidates",
        ErrorCode.Invariant,
        "candidates are distinct and sorted by nameSimilarity descending, then researcherId"
      ) ++
      check(
        cands.nonEmpty || !r.truncated,
        "truncated",
        ErrorCode.Invariant,
        "an empty lookup cannot be truncated"
      ) ++
      nonBlank(r.directoryVersion, "directoryVersion")
  }
}

/**
 * Looks researcher names up among the canonical researchers of one identity policy.
 *
 * CONTRACT. Read-only. `lookup` compares the term with every name variant of every canonical
 * researcher by the implementation's documented similarity in [0, 1] and returns the candidates
 * that clear the floor, best first, with `truncated` set when it had more. It NEVER chooses among
 * candidates: choosing, and abstaining, is the resolver's rule
 * ([[scholarchain.core.model.ResearcherResolution]]). The identity confidence of a candidate is the
 * stored entity-resolution value and is uncalibrated. `candidate` returns one researcher by ID, for
 * a caller that already holds a resolved ID.
 */
trait ResearcherDirectoryPort {

  /** What the directory holds, for example the export run it was loaded from. */
  def directoryVersion: String

  def lookup(query: ResearcherNameQuery): StorageResult[ResearcherLookupResult]

  def candidate(
      researcherId: String,
      identityPolicyVersion: String
  ): StorageResult[Option[ResearcherCandidate]]
}
