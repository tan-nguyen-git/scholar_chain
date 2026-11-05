package scholarchain.entityresolution.features

import scholarchain.core.ids.{ExactIdentifiers, StableIds}
import scholarchain.core.model.{AuthorMention, IdentifierScheme, SourceRef, SourceType, WorkRecord}
import scholarchain.entityresolution.normalize.{Normalize, ParsedName}

/**
 * Everything the matching code may know about one author mention. Built only from source records
 * (works and their mentions); it carries no score, decision or label.
 *
 * @param externalIds
 *   authoritative person identifiers asserted for this mention, normalized by core
 *   `ExactIdentifiers` (ORCID; OpenAlex author `A...` and Semantic Scholar `author:...` ids only
 *   when the source is OpenAlex or Semantic Scholar)
 * @param affiliations
 *   institution IDs asserted for this mention
 * @param coauthorKeys
 *   `surnameKey|firstInitial` of every other mention on the same work
 * @param workKeys
 *   exact-identifier index keys of the work (`doi:...`, `arxiv:...`, `openalex:W...`)
 * @param citedWorks
 *   cited work IDs when citation data exist for the work, None when they are not available
 */
final case class MentionView(
    mentionId: String,
    workId: String,
    position: Int,
    teamSize: Int,
    rawName: String,
    source: SourceType,
    datasetId: String,
    datasetVersion: String,
    recordId: String,
    externalIds: Map[IdentifierScheme, Set[String]],
    affiliations: Set[String],
    coauthorKeys: Set[String],
    title: String,
    year: Option[Int],
    venueKey: Option[String],
    workKeys: Set[String],
    citedWorks: Option[Set[String]]
) {
  lazy val name: ParsedName = Normalize.parseName(rawName)
  lazy val nameDe: ParsedName = Normalize.parseName(rawName, germanExpand = true)
  lazy val surnameKeys: Set[String] = Set(name.surnameKey, nameDe.surnameKey).filter(_.nonEmpty)

  def sourceRef: SourceRef = SourceRef(source, datasetId, datasetVersion, recordId)

  /** The DBLP person label (display name with its homonym suffix) when the source is DBLP. */
  def dblpLabel: Option[String] =
    if (source == SourceType.Dblp) Some(Normalize.cleanDisplay(rawName)) else None

  def ids(scheme: IdentifierScheme): Set[String] = externalIds.getOrElse(scheme, Set.empty)
}

object MentionView {

  /** `surnameKey|firstInitial` of a name: the coauthor comparison key. */
  def coauthorKey(rawName: String): String = {
    val n = Normalize.parseName(rawName)
    s"${n.surnameKey}|${n.firstInitial}"
  }

  private def personIds(
      m: AuthorMention,
      source: SourceType
  ): Map[IdentifierScheme, Set[String]] = {
    val orcid = m.orcid.flatMap(o => ExactIdentifiers.normalize(IdentifierScheme.Orcid, o).toOption)
    val sourceId = m.sourceAuthorId.flatMap { a =>
      source match {
        case SourceType.OpenAlex =>
          ExactIdentifiers
            .normalize(IdentifierScheme.OpenAlex, a)
            .toOption
            .filter(_.startsWith("A"))
            .map(IdentifierScheme.OpenAlex -> _)
        case SourceType.SemanticScholar =>
          ExactIdentifiers
            .normalize(IdentifierScheme.SemanticScholar, a)
            .toOption
            .filter(_.startsWith("author:"))
            .map(IdentifierScheme.SemanticScholar -> _)
        case _ => None
      }
    }
    (orcid.map(IdentifierScheme.Orcid -> Set(_)).toVector ++
      sourceId.map((s, v) => s -> Set(v)).toVector).toMap
  }

  def workKeys(w: WorkRecord): Set[String] =
    (w.doi.flatMap(d => ExactIdentifiers.indexKey(IdentifierScheme.Doi, d).toOption) ++
      w.arxivId.flatMap(a => ExactIdentifiers.indexKey(IdentifierScheme.Arxiv, a).toOption) ++
      (if (w.workId.startsWith("openalex:"))
         ExactIdentifiers
           .indexKey(IdentifierScheme.OpenAlex, w.workId.stripPrefix("openalex:"))
           .toOption
       else None)).toSet

  /** Views of every mention of `w`. The work must have been validated by core. */
  def fromWork(w: WorkRecord, citedWorks: Option[Set[String]] = None): Vector[MentionView] = {
    val ref = w.provenance.sources.head
    val venue =
      if (w.source == SourceType.Dblp) Normalize.dblpVenueKey(w.sourceRecordId) else w.venueId
    val keys = workKeys(w)
    w.authors.map { m =>
      MentionView(
        m.mentionId,
        w.workId,
        m.position,
        w.authors.size,
        m.rawName,
        w.source,
        ref.datasetId,
        ref.datasetVersion,
        w.sourceRecordId,
        personIds(m, w.source),
        m.affiliationIds.toSet,
        w.authors.filter(_.position != m.position).map(o => coauthorKey(o.rawName)).toSet,
        w.title,
        w.year,
        venue,
        keys,
        citedWorks
      )
    }
  }

  /** Direct construction for adapters that have no `WorkRecord` (cohort rows, API samples). */
  def build(
      workId: String,
      position: Int,
      names: Vector[String],
      orcid: Option[String],
      sourceAuthorId: Option[String],
      affiliations: Set[String],
      source: SourceType,
      datasetId: String,
      datasetVersion: String,
      recordId: String,
      title: String,
      year: Option[Int],
      venueKey: Option[String],
      workKeys: Set[String]
  ): Either[String, MentionView] =
    StableIds.mentionId(workId, position).map { mid =>
      val stub = AuthorMentionStub(orcid, sourceAuthorId)
      MentionView(
        mid,
        workId,
        position,
        names.size,
        names(position - 1),
        source,
        datasetId,
        datasetVersion,
        recordId,
        personIdsOf(stub, source),
        affiliations,
        names.zipWithIndex.collect { case (n, i) if i != position - 1 => coauthorKey(n) }.toSet,
        title,
        year,
        venueKey,
        workKeys,
        None
      )
    }

  private final case class AuthorMentionStub(orcid: Option[String], sourceAuthorId: Option[String])

  private def personIdsOf(s: AuthorMentionStub, source: SourceType) = {
    val orcid = s.orcid.flatMap(o => ExactIdentifiers.normalize(IdentifierScheme.Orcid, o).toOption)
    val sid = s.sourceAuthorId.flatMap { a =>
      source match {
        case SourceType.OpenAlex =>
          ExactIdentifiers
            .normalize(IdentifierScheme.OpenAlex, a)
            .toOption
            .filter(_.startsWith("A"))
            .map(IdentifierScheme.OpenAlex -> _)
        case _ => None
      }
    }
    (orcid.map(IdentifierScheme.Orcid -> Set(_)).toVector ++
      sid.map((sc, v) => sc -> Set(v)).toVector).toMap
  }
}
