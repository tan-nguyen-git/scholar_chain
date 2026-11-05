package scholarchain.entityresolution

/*
 * LEGACY (Phase 3 draft, reviewed in Phase 5). Superseded by the Phase 5 pipeline in the
 * `normalize`, `features`, `matching`, `review`, `eval` and `io` packages: versioned policy as data
 * (`match-policy-researcher-v1.json`), exact rules reusing core `ExactIdentifiers`, scored features,
 * clustering and core `MatchDecision` output, reading the Phase 4 job outputs. This file is kept
 * only because `tests/integration/BoundedDoiEnrichmentIntegrationSpec` still depends on it; it reads
 * the legacy `{"type","record"}` line format that only the retained legacy `DblpMapReduce` writes.
 * Do not extend it. Remove it with that test once the test is migrated (route: test-engineer).
 */

import java.text.Normalizer

import scholarchain.core.ids.StableIds

/** Evidence for one author asserted on a DOI-selected bibliographic work. */
final case class WorkAuthorEvidence(
    workDoi: String,
    sourceRecordId: String,
    rawName: String,
    orcid: Option[String],
    position: Int = 0
)

/** A person candidate returned by a linked source such as OpenAlex or ORCID. */
final case class PersonEvidence(
    sourceRecordId: String,
    rawName: String,
    orcid: Option[String],
    workDois: Set[String],
    position: Option[Int] = None,
    identityOnly: Boolean = false
)

enum LinkStatus:
  case Accepted, Unmatched, Ambiguous, Missing, Conflict

/** Auditable author linkage result. A DOI selects a work; it never establishes person identity. */
final case class AuthorLinkResult(
    status: LinkStatus,
    targetOrcid: Option[String],
    candidateRecordIds: Vector[String],
    matchedWorkDoi: String,
    reason: String,
    targetResearcherId: Option[String] = None,
    identityMethod: String = "UNRESOLVED"
)

/** Conservative linkage for the bounded DBLP/OpenAlex/Crossref/ORCID sample. */
object DoiAuthorLinkage:
  val PolicyVersion = "doi-author-link-v1"

  /**
   * Resolve a mention only after confirming its DOI work. Person identity uses an asserted ORCID
   * joined to matching profile/work evidence, or a unique stable OpenAlex author ID with compatible
   * name and byline position. DOI-only and name-only evidence never accepts a person match.
   */
  def resolve(
      mention: WorkAuthorEvidence,
      doiConfirmedByMetadata: Boolean,
      candidates: Seq[PersonEvidence]
  ): AuthorLinkResult =
    val doi = normalizeDoi(mention.workDoi)
    val matchingWorkCandidates =
      candidates.filter(c => !c.identityOnly && c.workDois.exists(d => normalizeDoi(d) == doi))
    val profileCandidates = candidates.filter(_.identityOnly)
    val nameCandidates =
      matchingWorkCandidates.filter(c => compatibleName(mention.rawName, c.rawName))
    val identified = nameCandidates.filter(_.orcid.exists(StableIds.isValidOrcid))
    val mentionOrcid = mention.orcid.filter(StableIds.isValidOrcid)
    val exactOrcid =
      mentionOrcid.toVector.flatMap(o => matchingWorkCandidates.filter(_.orcid.contains(o)))
    val exactProfile =
      mentionOrcid.toVector.flatMap(o => profileCandidates.filter(_.orcid.contains(o)))

    if doi.isEmpty then
      result(doi, LinkStatus.Missing, None, Vector.empty, "missing_or_invalid_doi")
    else if !doiConfirmedByMetadata then
      result(
        doi,
        LinkStatus.Unmatched,
        None,
        ids(matchingWorkCandidates),
        "doi_not_confirmed_by_metadata"
      )
    else if mentionOrcid.isEmpty then
      val openAlexMatches = matchingWorkCandidates.filter(c =>
        isStableOpenAlexId(c.sourceRecordId) && c.position.contains(mention.position) &&
          compatibleName(mention.rawName, c.rawName)
      )
      if openAlexMatches.size == 1 then
        val candidate = openAlexMatches.head
        val researcherId = StableIds.unsafe(
          StableIds.researcherId(None, PolicyVersion, s"openalex:${candidate.sourceRecordId}")
        )
        result(
          doi,
          LinkStatus.Accepted,
          None,
          ids(openAlexMatches),
          "unique_openalex_id_name_and_position_agree"
        ).copy(targetResearcherId = Some(researcherId), identityMethod = "OPENALEX_AUTHOR_ID")
      else if openAlexMatches.size > 1 then
        result(
          doi,
          LinkStatus.Ambiguous,
          None,
          ids(openAlexMatches),
          "multiple_openalex_authors_match_name_and_position"
        )
      else if matchingWorkCandidates.isEmpty then
        result(doi, LinkStatus.Missing, None, Vector.empty, "no_person_identifier_or_work_link")
      else
        result(
          doi,
          LinkStatus.Ambiguous,
          None,
          ids(matchingWorkCandidates),
          "doi_selects_work_not_author"
        )
    else if exactOrcid.size > 1 then
      if exactOrcid.exists(c => !compatibleName(mention.rawName, c.rawName)) then
        result(
          doi,
          LinkStatus.Conflict,
          mentionOrcid,
          ids(exactOrcid),
          "orcid_matches_but_name_conflicts"
        )
      else
        result(
          doi,
          LinkStatus.Ambiguous,
          mentionOrcid,
          ids(exactOrcid),
          "multiple_person_profiles_share_orcid"
        )
    else if exactOrcid.size == 1 && !compatibleName(mention.rawName, exactOrcid.head.rawName) then
      result(
        doi,
        LinkStatus.Conflict,
        mentionOrcid,
        ids(exactOrcid),
        "orcid_matches_but_name_conflicts"
      )
    else if identified.exists(_.orcid != mentionOrcid) then
      result(
        doi,
        LinkStatus.Conflict,
        mentionOrcid,
        ids(identified.filter(_.orcid != mentionOrcid)),
        "metadata_author_orcid_conflicts_with_dblp"
      )
    else if exactOrcid.size == 1 then
      result(
        doi,
        LinkStatus.Accepted,
        mentionOrcid,
        ids(exactOrcid),
        "doi_and_orcid_and_name_agree"
      )
        .copy(targetResearcherId = Some(s"orcid:${mentionOrcid.get}"), identityMethod = "ORCID")
    else if exactProfile.size > 1 then
      result(
        doi,
        LinkStatus.Ambiguous,
        mentionOrcid,
        ids(exactProfile),
        "multiple_orcid_profiles_for_asserted_id"
      )
    else if exactProfile.size == 1 && !compatibleName(mention.rawName, exactProfile.head.rawName)
    then
      result(
        doi,
        LinkStatus.Conflict,
        mentionOrcid,
        ids(exactProfile),
        "orcid_profile_name_conflicts_with_dblp"
      )
    else if exactProfile.size == 1 && identified.exists(_.orcid != mentionOrcid) then
      result(
        doi,
        LinkStatus.Conflict,
        mentionOrcid,
        ids(identified.filter(_.orcid != mentionOrcid)),
        "metadata_author_orcid_conflicts_with_dblp"
      )
    else if exactProfile.size == 1 then
      result(
        doi,
        LinkStatus.Accepted,
        mentionOrcid,
        ids(exactProfile),
        "dblp_orcid_profile_name_and_doi_agree"
      )
        .copy(targetResearcherId = Some(s"orcid:${mentionOrcid.get}"), identityMethod = "ORCID")
    else if identified.nonEmpty then
      result(
        doi,
        LinkStatus.Conflict,
        mentionOrcid,
        ids(identified),
        "metadata_author_orcid_conflicts_with_dblp"
      )
    else
      result(
        doi,
        LinkStatus.Missing,
        mentionOrcid,
        ids(nameCandidates),
        "candidate_has_no_valid_orcid"
      )

  /**
   * Conservative name compatibility: exact normalized full name, or same family and given initial.
   */
  def compatibleName(left: String, right: String): Boolean =
    val a = normalizeName(left)
    val b = normalizeName(right)
    if a.isEmpty || b.isEmpty then false
    else if a == b then true
    else
      val aParts = a.split(" ").toVector
      val bParts = b.split(" ").toVector
      aParts.last == bParts.last && aParts.head.head == bParts.head.head

  /** Exact full-name comparison after Unicode decomposition and diacritic removal. */
  def exactName(left: String, right: String): Boolean =
    val a = normalizeName(left)
    val b = normalizeName(right)
    a.nonEmpty && a == b

  def isStableOpenAlexId(id: String): Boolean =
    id != null && id.matches("https://openalex\\.org/A[0-9]+")

  def normalizeDoi(value: String): String =
    val normalized = Option(value)
      .map(_.trim.toLowerCase(java.util.Locale.ROOT))
      .map(_.replaceFirst("^https?://(dx\\.)?doi\\.org/", ""))
      .map(_.stripPrefix("doi:"))
      .getOrElse("")
    if normalized.matches("10\\.[0-9]{4,9}/[^\\s]+") then normalized else ""

  private def normalizeName(value: String): String =
    Option(value)
      .map(v => Normalizer.normalize(v, Normalizer.Form.NFKD).replaceAll("\\p{M}+", ""))
      .map(_.toLowerCase(java.util.Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim)
      .map(_.replaceAll("\\s+", " "))
      .getOrElse("")

  private def ids(items: Seq[PersonEvidence]): Vector[String] =
    items.map(_.sourceRecordId).distinct.sorted.toVector

  private def result(
      doi: String,
      status: LinkStatus,
      target: Option[String],
      ids: Vector[String],
      reason: String
  ): AuthorLinkResult = AuthorLinkResult(status, target, ids, doi, reason)
