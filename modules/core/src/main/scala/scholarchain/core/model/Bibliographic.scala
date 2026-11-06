package scholarchain.core.model

import scholarchain.core.ids.{CanonicalPair, IdKind, StableIds}
import scholarchain.core.json.Codecs
import scholarchain.core.json.Codecs.given
import scholarchain.core.validation.{ErrorCode, ValidationError, Validated, Validation, Validator}
import scholarchain.core.validation.Rules.*
import upickle.default.{ReadWriter, macroRW}
import upickle.implicits.allowUnknownKeys

/** Helpers shared by record companions. */
private[model] object RecordSupport {

  /** Compares a stored derived ID with the recomputed one. */
  def derived(stored: String, recomputed: Either[String, String], path: String): Errors =
    recomputed match {
      case Left(reason) => Vector(ValidationError(path, ErrorCode.MalformedId, reason))
      case Right(expected) =>
        check(stored == expected, path, ErrorCode.IdMismatch, s"expected $expected, got $stored")
    }

  /** Turns an ID-function failure into a Validated failure at `path`. */
  def withId[A](r: Either[String, String], path: String)(
      build: String => A
  )(using Validator[A]): Validated[A] =
    r match {
      case Left(reason) =>
        Left(
          scholarchain.core.validation.ValidationErrors(
            Vector(ValidationError(path, ErrorCode.MalformedId, reason))
          )
        )
      case Right(idValue) => Validation.validate(build(idValue))
    }

  /** Checks canonical undirected order a < b of two researcher IDs. */
  def pairOrder(a: String, b: String, path: String): Errors =
    if (!StableIds.isResearcherId(a) || !StableIds.isResearcherId(b)) ok
    else
      CanonicalPair.ordered(a, b) match {
        case Left(reason) => Vector(ValidationError(path, ErrorCode.PairOrder, reason))
        case Right(_) => ok
      }
}

import RecordSupport.*

/**
 * One author position on one work, as the source states it (before identity resolution).
 *
 * @param mentionId
 *   `StableIds.mentionId(workId, position)`
 * @param position
 *   1-based byline position
 * @param orcid
 *   ORCID iD asserted by the source (`dddd-dddd-dddd-dddC`), checksum-valid; not yet an accepted
 *   identity
 * @param sourceAuthorId
 *   opaque author key of the source, for example a DBLP person key or an OpenAlex author ID
 * @param affiliationIds
 *   institution IDs asserted by the source for this mention
 */
@allowUnknownKeys(false)
final case class AuthorMention(
    schemaVersion: Int,
    mentionId: String,
    workId: String,
    position: Int,
    rawName: String,
    normalizedName: String,
    orcid: Option[String],
    sourceAuthorId: Option[String],
    affiliationIds: Vector[String],
    provenance: Provenance
)

object AuthorMention {
  val family: SchemaFamily = SchemaFamily.AuthorMentionV

  given Validator[AuthorMention] = Validator.instance { m =>
    schemaVersion(m.schemaVersion, family) ++
      id(m.workId, IdKind.Work, "workId") ++
      check(
        m.position >= 1,
        "position",
        ErrorCode.NumericRange,
        s"must be >= 1, got ${m.position}"
      ) ++
      id(m.mentionId, IdKind.Mention, "mentionId") ++
      (if (StableIds.isWorkId(m.workId) && m.position >= 1)
         derived(m.mentionId, StableIds.mentionId(m.workId, m.position), "mentionId")
       else ok) ++
      nonBlank(m.rawName, "rawName") ++
      nonBlank(m.normalizedName, "normalizedName") ++
      present(m.orcid, "orcid") ++
      Option(m.orcid).flatten.toVector.flatMap(o =>
        check(StableIds.isValidOrcid(o), "orcid", ErrorCode.MalformedId, s"invalid ORCID iD '$o'")
      ) ++
      optNonBlank(m.sourceAuthorId, "sourceAuthorId") ++
      ids(m.affiliationIds, IdKind.Institution, "affiliationIds") ++
      distinct(m.affiliationIds, "affiliationIds") ++
      nested(m.provenance, "provenance")
  }
  given ReadWriter[AuthorMention] = Codecs.validated(macroRW[AuthorMention])

  def create(
      workId: String,
      position: Int,
      rawName: String,
      normalizedName: String,
      orcid: Option[String],
      sourceAuthorId: Option[String],
      affiliationIds: Vector[String],
      provenance: Provenance
  ): Validated[AuthorMention] =
    withId(StableIds.mentionId(workId, position), "mentionId") { mid =>
      AuthorMention(
        family.current,
        mid,
        workId,
        position,
        rawName,
        normalizedName,
        orcid,
        sourceAuthorId,
        affiliationIds,
        provenance
      )
    }
}

/**
 * A normalized publication record from one source.
 *
 * @param workId
 *   stable work ID (`StableIds.workId` precedence: DBLP key > DOI > OpenAlex > arXiv). A DBLP
 *   record's workId is `dblp:` + sourceRecordId.
 * @param doi
 *   normalized lowercase DOI without resolver prefix
 * @param arxivId
 *   version-less arXiv ID without `arXiv:` prefix
 * @param authors
 *   author mentions in byline order; positions are exactly 1..n and each mention's workId equals
 *   this workId
 * @param abstractTextRef
 *   pointer (for example an S3 URI) to the abstract text, never the text itself
 */
@allowUnknownKeys(false)
final case class WorkRecord(
    schemaVersion: Int,
    workId: String,
    source: SourceType,
    sourceRecordId: String,
    title: String,
    normalizedTitle: String,
    year: Option[Int],
    venueId: Option[String],
    doi: Option[String],
    arxivId: Option[String],
    authors: Vector[AuthorMention],
    abstractTextRef: Option[String],
    provenance: Provenance
)

object WorkRecord {
  val family: SchemaFamily = SchemaFamily.WorkRecordV

  given Validator[WorkRecord] = Validator.instance { w =>
    val authors = Option(w.authors).getOrElse(Vector.empty)
    schemaVersion(w.schemaVersion, family) ++
      id(w.workId, IdKind.Work, "workId") ++
      present(w.source, "source") ++
      nonBlank(w.sourceRecordId, "sourceRecordId") ++
      (if (w.source == SourceType.Dblp && w.sourceRecordId != null)
         check(
           w.workId == s"dblp:${w.sourceRecordId}",
           "workId",
           ErrorCode.IdMismatch,
           s"a DBLP work's ID must be dblp:${w.sourceRecordId}"
         )
       else ok) ++
      nonBlank(w.title, "title") ++
      nonBlank(w.normalizedTitle, "normalizedTitle") ++
      optYear(w.year, "year") ++
      optId(w.venueId, IdKind.Venue, "venueId") ++
      present(w.doi, "doi") ++
      Option(w.doi).flatten.toVector.flatMap(d =>
        check(
          StableIds.isWorkId(s"doi:$d"),
          "doi",
          ErrorCode.MalformedId,
          s"must be a normalized lowercase DOI, got '$d'"
        )
      ) ++
      present(w.arxivId, "arxivId") ++
      Option(w.arxivId).flatten.toVector.flatMap(a =>
        check(StableIds.isWorkId(s"arxiv:$a"), "arxivId", ErrorCode.MalformedId, s"got '$a'")
      ) ++
      eachNested(w.authors, "authors") ++
      check(
        authors.map(a => if (a == null) -1 else a.position) == (1 to authors.size).toVector,
        "authors",
        ErrorCode.Invariant,
        "author positions must be exactly 1..n in order"
      ) ++
      check(
        authors.forall(a => a == null || a.workId == w.workId),
        "authors",
        ErrorCode.Invariant,
        "every author mention must reference this workId"
      ) ++
      optNonBlank(w.abstractTextRef, "abstractTextRef") ++
      nested(w.provenance, "provenance")
  }
  given ReadWriter[WorkRecord] = Codecs.validated(macroRW[WorkRecord])
}

/**
 * One resolved researcher identity.
 *
 * @param researcherId
 *   `orcid:<iD>` when entity resolution accepted an ORCID for this identity, otherwise
 *   `scr:v1:<hash>` (see `StableIds.researcherId`)
 * @param orcid
 *   the accepted ORCID iD; required and equal to the ID's suffix when researcherId is `orcid:`
 * @param nameVariants
 *   distinct name strings observed for this identity
 * @param externalIds
 *   source namespace to source author key, for example `openalex` to `A5023888391`
 * @param resolutionConfidence
 *   confidence in [0, 1] that all linked mentions are this one person
 * @param mentionCount
 *   number of author mentions resolved to this identity
 */
@allowUnknownKeys(false)
final case class CanonicalResearcher(
    schemaVersion: Int,
    researcherId: String,
    displayName: String,
    nameVariants: Vector[String],
    orcid: Option[String],
    externalIds: Map[String, String],
    identityPolicyVersion: String,
    resolutionConfidence: Double,
    mentionCount: Long,
    provenance: Provenance
)

object CanonicalResearcher {
  val family: SchemaFamily = SchemaFamily.CanonicalResearcherV

  given Validator[CanonicalResearcher] = Validator.instance { r =>
    schemaVersion(r.schemaVersion, family) ++
      id(r.researcherId, IdKind.Researcher, "researcherId") ++
      nonBlank(r.displayName, "displayName") ++
      nonEmpty(r.nameVariants, "nameVariants") ++
      nonBlankAll(r.nameVariants, "nameVariants") ++
      distinct(r.nameVariants, "nameVariants") ++
      present(r.orcid, "orcid") ++
      Option(r.orcid).flatten.toVector.flatMap(o =>
        check(StableIds.isValidOrcid(o), "orcid", ErrorCode.MalformedId, s"invalid ORCID iD '$o'")
      ) ++
      (if (r.researcherId != null && r.researcherId.startsWith("orcid:"))
         check(
           r.orcid.contains(r.researcherId.stripPrefix("orcid:")),
           "orcid",
           ErrorCode.IdMismatch,
           "an orcid: researcher ID requires the same accepted ORCID iD"
         )
       else ok) ++
      stringMap(r.externalIds, "externalIds") ++
      versionLabel(r.identityPolicyVersion, "identityPolicyVersion") ++
      confidence(r.resolutionConfidence, "resolutionConfidence") ++
      positive(r.mentionCount, "mentionCount") ++
      nested(r.provenance, "provenance")
  }
  given ReadWriter[CanonicalResearcher] = Codecs.validated(macroRW[CanonicalResearcher])
}

/**
 * The resolved link from one author mention to one canonical researcher.
 *
 * @param matchDecisionId
 *   the reference that created this link, one of two shapes. `md:...`: the ACCEPTED MatchDecision
 *   (CLUSTER_ASSIGNMENT or pair decision) that links the mention to the researcher. `asg:...`: the
 *   self-assignment reference [[scholarchain.core.ids.StableIds.clusterAssignmentId]] of
 *   (identityPolicyVersion, mentionId, researcherId), used when entity resolution emitted no
 *   decision for the mention (a singleton, or the anchor of a merged cluster). An `asg:` value is
 *   recomputed on validation and must match; the mapping mention to researcher is carried by the
 *   [[ClusterAssignment]] record. Accepting `asg:` widens the accepted values of an existing field
 *   (no field added, schemaVersion unchanged, golden `md:` records unchanged).
 * @param matchConfidence
 *   the confidence of that decision, or of the assignment for an `asg:` reference
 */
@allowUnknownKeys(false)
final case class AuthorshipRecord(
    schemaVersion: Int,
    workId: String,
    mentionId: String,
    researcherId: String,
    position: Int,
    year: Option[Int],
    institutionIds: Vector[String],
    matchDecisionId: String,
    matchConfidence: Double,
    identityPolicyVersion: String,
    provenance: Provenance
)

object AuthorshipRecord {
  val family: SchemaFamily = SchemaFamily.AuthorshipRecordV

  given Validator[AuthorshipRecord] = Validator.instance { a =>
    schemaVersion(a.schemaVersion, family) ++
      id(a.workId, IdKind.Work, "workId") ++
      id(a.mentionId, IdKind.Mention, "mentionId") ++
      check(
        a.position >= 1,
        "position",
        ErrorCode.NumericRange,
        s"must be >= 1, got ${a.position}"
      ) ++
      (if (StableIds.isWorkId(a.workId) && a.position >= 1 && a.mentionId != null)
         derived(a.mentionId, StableIds.mentionId(a.workId, a.position), "mentionId")
       else ok) ++
      id(a.researcherId, IdKind.Researcher, "researcherId") ++
      optYear(a.year, "year") ++
      ids(a.institutionIds, IdKind.Institution, "institutionIds") ++
      distinct(a.institutionIds, "institutionIds") ++
      anyId(a.matchDecisionId, Seq(IdKind.Decision, IdKind.Assignment), "matchDecisionId") ++
      (if (
         IdKind.Assignment.isValid(a.matchDecisionId) && StableIds.isValid(
           IdKind.Mention,
           a.mentionId
         ) && StableIds.isResearcherId(a.researcherId) && a.identityPolicyVersion != null &&
         a.identityPolicyVersion.trim.nonEmpty
       )
         derived(
           a.matchDecisionId,
           StableIds.clusterAssignmentId(a.identityPolicyVersion, a.mentionId, a.researcherId),
           "matchDecisionId"
         )
       else ok) ++
      confidence(a.matchConfidence, "matchConfidence") ++
      versionLabel(a.identityPolicyVersion, "identityPolicyVersion") ++
      nested(a.provenance, "provenance")
  }
  given ReadWriter[AuthorshipRecord] = Codecs.validated(macroRW[AuthorshipRecord])
}

/**
 * The resolved author team of one work.
 *
 * Definitions: `teamSize` is the number of distinct canonical researchers among the work's authors,
 * so `teamSize == researcherIds.size`. Each member has `teamSize - 1` coauthors on this work.
 * `mentionCount` is the number of author mentions on the work; it can exceed teamSize when two
 * mentions resolve to one researcher.
 *
 * @param researcherIds
 *   distinct researcher IDs in byline order of first appearance
 * @param year
 *   publication year; works without a year are not part of any window and have no team record
 */
@allowUnknownKeys(false)
final case class PublicationTeam(
    schemaVersion: Int,
    workId: String,
    year: Int,
    researcherIds: Vector[String],
    teamSize: Int,
    mentionCount: Int,
    identityPolicyVersion: String,
    provenance: Provenance
) {

  /** Coauthors per author on this work: teamSize - 1. */
  def coauthorsPerAuthor: Int = teamSize - 1
}

object PublicationTeam {
  val family: SchemaFamily = SchemaFamily.PublicationTeamV

  given Validator[PublicationTeam] = Validator.instance { t =>
    schemaVersion(t.schemaVersion, family) ++
      id(t.workId, IdKind.Work, "workId") ++
      year(t.year, "year") ++
      nonEmpty(t.researcherIds, "researcherIds") ++
      ids(t.researcherIds, IdKind.Researcher, "researcherIds") ++
      distinct(t.researcherIds, "researcherIds") ++
      check(
        t.researcherIds == null || t.teamSize == t.researcherIds.size,
        "teamSize",
        ErrorCode.Invariant,
        s"teamSize ${t.teamSize} must equal the number of distinct researcherIds"
      ) ++
      check(
        t.mentionCount >= t.teamSize,
        "mentionCount",
        ErrorCode.Invariant,
        s"mentionCount ${t.mentionCount} must be >= teamSize ${t.teamSize}"
      ) ++
      versionLabel(t.identityPolicyVersion, "identityPolicyVersion") ++
      nested(t.provenance, "provenance")
  }
  given ReadWriter[PublicationTeam] = Codecs.validated(macroRW[PublicationTeam])
}

/**
 * One coauthor pair observed on one work (the input of edge consolidation). `researcherA` and
 * `researcherB` are in canonical order (`CanonicalPair`): A < B by unsigned UTF-8 bytes, A != B.
 *
 * @param positionA
 *   1-based byline position of researcher A's first mention on the work
 * @param positionB
 *   1-based byline position of researcher B's first mention on the work; differs from positionA.
 *   Positions travel with their researcher when the pair is canonicalized.
 */
@allowUnknownKeys(false)
final case class CoauthorPairCandidate(
    schemaVersion: Int,
    researcherA: String,
    researcherB: String,
    positionA: Int,
    positionB: Int,
    workId: String,
    year: Int,
    teamSize: Int,
    identityPolicyVersion: String,
    provenance: Provenance
) {
  def pair: Either[String, CanonicalPair] = CanonicalPair.ordered(researcherA, researcherB)
}

object CoauthorPairCandidate {
  val family: SchemaFamily = SchemaFamily.CoauthorPairCandidateV

  given Validator[CoauthorPairCandidate] = Validator.instance { c =>
    schemaVersion(c.schemaVersion, family) ++
      id(c.researcherA, IdKind.Researcher, "researcherA") ++
      id(c.researcherB, IdKind.Researcher, "researcherB") ++
      pairOrder(c.researcherA, c.researcherB, "researcherB") ++
      check(
        c.positionA >= 1,
        "positionA",
        ErrorCode.NumericRange,
        s"must be >= 1, got ${c.positionA}"
      ) ++
      check(
        c.positionB >= 1,
        "positionB",
        ErrorCode.NumericRange,
        s"must be >= 1, got ${c.positionB}"
      ) ++
      check(
        c.positionA != c.positionB,
        "positionB",
        ErrorCode.Invariant,
        "two researchers cannot share one byline position"
      ) ++
      id(c.workId, IdKind.Work, "workId") ++
      year(c.year, "year") ++
      check(c.teamSize >= 2, "teamSize", ErrorCode.Invariant, "a pair needs teamSize >= 2") ++
      versionLabel(c.identityPolicyVersion, "identityPolicyVersion") ++
      nested(c.provenance, "provenance")
  }
  given ReadWriter[CoauthorPairCandidate] = Codecs.validated(macroRW[CoauthorPairCandidate])

  /**
   * Canonicalizes the pair (either argument order) and validates. `positionX` belongs to `x` and
   * `positionY` to `y`; both swap with the researchers when the pair is reordered.
   */
  def create(
      x: String,
      y: String,
      positionX: Int,
      positionY: Int,
      workId: String,
      year: Int,
      teamSize: Int,
      identityPolicyVersion: String,
      provenance: Provenance
  ): Validated[CoauthorPairCandidate] =
    CanonicalPair.of(x, y) match {
      case Left(reason) =>
        Left(
          scholarchain.core.validation.ValidationErrors(
            Vector(ValidationError("researcherB", ErrorCode.PairOrder, reason))
          )
        )
      case Right(p) =>
        val (posA, posB) = if (p.a == x) (positionX, positionY) else (positionY, positionX)
        Validation.validate(
          CoauthorPairCandidate(
            family.current,
            p.a,
            p.b,
            posA,
            posB,
            workId,
            year,
            teamSize,
            identityPolicyVersion,
            provenance
          )
        )
    }
}

/** A publication venue (conference, journal, ...). */
@allowUnknownKeys(false)
final case class Venue(
    schemaVersion: Int,
    venueId: String,
    name: String,
    venueType: Option[VenueType],
    issns: Vector[String],
    externalIds: Map[String, String],
    provenance: Provenance
)

object Venue {
  val family: SchemaFamily = SchemaFamily.VenueV

  given Validator[Venue] = Validator.instance { v =>
    schemaVersion(v.schemaVersion, family) ++
      id(v.venueId, IdKind.Venue, "venueId") ++
      nonBlank(v.name, "name") ++
      present(v.venueType, "venueType") ++
      present(v.issns, "issns") ++
      Option(v.issns).toVector.flatten.zipWithIndex.flatMap((s, i) =>
        check(StableIds.isValidIssn(s), s"issns[$i]", ErrorCode.MalformedId, s"invalid ISSN '$s'")
      ) ++
      distinct(v.issns, "issns") ++
      stringMap(v.externalIds, "externalIds") ++
      nested(v.provenance, "provenance")
  }
  given ReadWriter[Venue] = Codecs.validated(macroRW[Venue])
}

/**
 * A research institution.
 *
 * @param countryCode
 *   ISO 3166-1 alpha-2 code, upper case
 * @param rorId
 *   ROR ID local part (9 characters, starting with 0); equal to the ID suffix when institutionId is
 *   `ror:`
 */
@allowUnknownKeys(false)
final case class Institution(
    schemaVersion: Int,
    institutionId: String,
    name: String,
    countryCode: Option[String],
    rorId: Option[String],
    externalIds: Map[String, String],
    provenance: Provenance
)

object Institution {
  val family: SchemaFamily = SchemaFamily.InstitutionV
  private val Country = "[A-Z]{2}".r

  given Validator[Institution] = Validator.instance { i =>
    schemaVersion(i.schemaVersion, family) ++
      id(i.institutionId, IdKind.Institution, "institutionId") ++
      nonBlank(i.name, "name") ++
      present(i.countryCode, "countryCode") ++
      Option(i.countryCode).flatten.toVector.flatMap(c =>
        matches(c, Country, "ISO 3166-1 alpha-2 country code", "countryCode")
      ) ++
      present(i.rorId, "rorId") ++
      Option(i.rorId).flatten.toVector.flatMap(r =>
        matches(r, StableIds.RorShape, "ROR ID", "rorId")
      ) ++
      (if (i.institutionId != null && i.institutionId.startsWith("ror:"))
         check(
           i.rorId.contains(i.institutionId.stripPrefix("ror:")),
           "rorId",
           ErrorCode.IdMismatch,
           "a ror: institution ID requires the same rorId"
         )
       else ok) ++
      stringMap(i.externalIds, "externalIds") ++
      nested(i.provenance, "provenance")
  }
  given ReadWriter[Institution] = Codecs.validated(macroRW[Institution])
}

/**
 * A research topic from a named taxonomy.
 *
 * @param taxonomy
 *   taxonomy name, for example `openalex-topics`
 */
@allowUnknownKeys(false)
final case class Topic(
    schemaVersion: Int,
    topicId: String,
    name: String,
    taxonomy: String,
    taxonomyVersion: String,
    parentTopicId: Option[String],
    provenance: Provenance
)

object Topic {
  val family: SchemaFamily = SchemaFamily.TopicV

  given Validator[Topic] = Validator.instance { t =>
    schemaVersion(t.schemaVersion, family) ++
      id(t.topicId, IdKind.Topic, "topicId") ++
      nonBlank(t.name, "name") ++
      nonBlank(t.taxonomy, "taxonomy") ++
      nonBlank(t.taxonomyVersion, "taxonomyVersion") ++
      optId(t.parentTopicId, IdKind.Topic, "parentTopicId") ++
      check(
        t.parentTopicId == null || !t.parentTopicId.contains(t.topicId),
        "parentTopicId",
        ErrorCode.Invariant,
        "a topic cannot be its own parent"
      ) ++
      nested(t.provenance, "provenance")
  }
  given ReadWriter[Topic] = Codecs.validated(macroRW[Topic])
}
