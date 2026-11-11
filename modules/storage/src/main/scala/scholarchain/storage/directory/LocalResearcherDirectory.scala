package scholarchain.storage.directory

import scala.collection.mutable

import scholarchain.core.ids.IdKind
import scholarchain.core.json.Utf8Order
import scholarchain.core.model.{
  AuthorshipRecord,
  CanonicalResearcher,
  CoauthorContext,
  ResearcherCandidate
}
import scholarchain.core.ports.*
import scholarchain.core.validation.Validation

/**
 * The local, in-memory [[ResearcherDirectoryPort]] over the canonical researchers of an export
 * (Phase 9 human decision 3). The cloud realisation (a serving-table index or a graph query) is a
 * scheduled infrastructure item.
 *
 * LOOKUP. The term is compared, as DATA, with every name variant and the display name of every
 * canonical researcher of the queried identity policy, by [[NameSimilarity]]. A researcher's score
 * is its best variant's score; `matchedVariant` is that variant (ties: the smaller variant in
 * unsigned UTF-8 order). A candidate is returned when its score is greater than 0 AND at least the
 * query's floor, so a name sharing no token with the term is never a candidate, even at floor 0.
 * Candidates are in [[ResearcherCandidate.ordering]]; at most `limit` are returned and `truncated`
 * says when more cleared the floor. The term never becomes query text of any kind.
 *
 * IT NEVER CHOOSES. Two namesakes with the same score are both returned; resolving or abstaining is
 * the resolver's rule ([[scholarchain.core.model.ResearcherResolution.decide]]), and no numeric
 * threshold here selects a candidate.
 *
 * WHAT A CANDIDATE CARRIES, all from the export and nothing invented:
 *   - source identifiers: the researcher's `externalIds` plus its accepted ORCID iD (`orcid`);
 *   - affiliations: the distinct institution IDs on the researcher's authorships, in unsigned UTF-8
 *     order;
 *   - coauthor context: the researchers sharing the most distinct works with it (works counted from
 *     the authorships, so overlapping windows are never counted twice), at most
 *     [[ResearcherCandidate.MaxCoauthorContext]], by joint works descending then ID; an authorship
 *     whose researcher is absent from the researcher table is left out and counted in
 *     [[diagnostics]], so no coauthor is shown without a known display name;
 *   - identity confidence: the stored entity-resolution `resolutionConfidence`, marked
 *     UNCALIBRATED. Policy `er-researcher-v1` is untuned and has no gold labels; the value is a
 *     score, not a probability.
 *
 * `candidate` returns one researcher by identifier; as no name was compared, its `matchedVariant`
 * is the display name and its `nameSimilarity` is 1.0.
 */
final class LocalResearcherDirectory private (
    val directoryVersion: String,
    val diagnostics: Map[String, Long],
    byPolicy: Map[String, Vector[LocalResearcherDirectory.Entry]],
    byId: Map[(String, String), LocalResearcherDirectory.Entry]
) extends ResearcherDirectoryPort {
  import LocalResearcherDirectory.*

  /** The number of canonical researchers held, over every identity policy. */
  def size: Int = byId.size

  def lookup(query: ResearcherNameQuery): StorageResult[ResearcherLookupResult] =
    if (query == null) Left(StorageError.invalidRequest(Resource, "the lookup is missing"))
    else {
      val term = NameSimilarity.tokens(query.nameTerm)
      val cleared = byPolicy
        .getOrElse(query.identityPolicyVersion, Vector.empty)
        .flatMap { entry =>
          val (variant, score) = entry.variants
            .map((v, tokens) => v -> NameSimilarity.score(term, tokens))
            .sortWith { (a, b) =>
              if (a._2 != b._2) a._2 > b._2 else Utf8Order.lt(a._1, b._1)
            }
            .head
          if (score > 0.0 && score >= query.similarityFloor)
            Some(entry.template.copy(matchedVariant = variant, nameSimilarity = score))
          else None
        }
        .sorted(using ResearcherCandidate.ordering)
      val result = ResearcherLookupResult(
        query,
        cleared.take(query.limit),
        cleared.size > query.limit,
        directoryVersion
      )
      Validation
        .validate(result)
        .left
        .map(e => StorageError.underlying(Resource, e.message, "ValidationErrors"))
    }

  def candidate(
      researcherId: String,
      identityPolicyVersion: String
  ): StorageResult[Option[ResearcherCandidate]] =
    if (!IdKind.Researcher.isValid(researcherId))
      Left(StorageError.invalidRequest(Resource, "the researcher identifier is malformed"))
    else if (identityPolicyVersion == null || identityPolicyVersion.trim.isEmpty)
      Left(StorageError.invalidRequest(Resource, "the identity policy version is blank"))
    else Right(byId.get((identityPolicyVersion, researcherId)).map(_.template))
}

object LocalResearcherDirectory {

  /** The logical resource name in errors. */
  val Resource = "researcher-directory"

  /**
   * Diagnostic key: authorships whose researcher is not in the directory under the authorship's
   * identity policy. They give no affiliation and no coauthor link, on either side.
   */
  val AuthorshipsWithoutResearcher = "AUTHORSHIPS_WITHOUT_RESEARCHER"

  /**
   * One researcher: its candidate with everything but the name match filled in, and its name
   * variants with their tokens.
   */
  private[directory] final case class Entry(
      template: ResearcherCandidate,
      variants: Vector[(String, Vector[String])]
  )

  /**
   * Builds the directory. Refuses a researcher that fails its core validator or appears twice under
   * one identity policy, a blank directory version, and a candidate that fails the core candidate
   * validator. Authorships of another identity policy than their researcher's are not used.
   */
  def build(
      researchers: Vector[CanonicalResearcher],
      authorships: Vector[AuthorshipRecord],
      directoryVersion: String
  ): Either[String, LocalResearcherDirectory] = {
    val people = Option(researchers).getOrElse(Vector.empty)
    val links = Option(authorships).getOrElse(Vector.empty).filter(_ != null)
    if (directoryVersion == null || directoryVersion.trim.isEmpty)
      Left("the directory version is blank")
    else {
      val invalid = people.zipWithIndex.iterator
        .flatMap((r, i) =>
          Validation.validate(r).left.toOption.map(e => s"researcher $i is invalid: ${e.message}")
        )
        .nextOption()
      val seen = mutable.HashSet.empty[(String, String)]
      val duplicate =
        people.find(r => !seen.add((r.identityPolicyVersion, r.researcherId)))
      (invalid, duplicate) match {
        case (Some(e), _) => Left(e)
        case (None, Some(r)) =>
          Left(s"researcher ${r.researcherId} appears twice under ${r.identityPolicyVersion}")
        case (None, None) => assemble(people, links, directoryVersion)
      }
    }
  }

  private def assemble(
      people: Vector[CanonicalResearcher],
      links: Vector[AuthorshipRecord],
      directoryVersion: String
  ): Either[String, LocalResearcherDirectory] = {
    val known = people.map(r => (r.identityPolicyVersion, r.researcherId) -> r).toMap
    val usable = links.filter(a => known.contains((a.identityPolicyVersion, a.researcherId)))
    val withoutResearcher = (links.size - usable.size).toLong

    val affiliations: Map[(String, String), Vector[String]] =
      usable
        .groupBy(a => (a.identityPolicyVersion, a.researcherId))
        .view
        .mapValues(
          _.flatMap(a => Option(a.institutionIds).getOrElse(Vector.empty)).distinct
            .sorted(using Utf8Order.ordering)
        )
        .toMap

    // Joint works per researcher pair, from the distinct researchers of each work.
    val joint = mutable.HashMap.empty[(String, String, String), Long]
    usable
      .groupBy(a => (a.identityPolicyVersion, a.workId))
      .toVector
      .foreach { case ((policy, _), team) =>
        val members = team.map(_.researcherId).distinct
        for (a <- members; b <- members if a != b)
          joint.update((policy, a, b), joint.getOrElse((policy, a, b), 0L) + 1L)
      }
    // Both ends of every pair are known researchers: `usable` keeps only those authorships.
    val context: Map[(String, String), Vector[CoauthorContext]] =
      joint.toVector
        .groupBy((k, _) => (k._1, k._2))
        .map { (key, pairs) =>
          val shown = pairs.map((k, n) => CoauthorContext(k._3, known((k._1, k._3)).displayName, n))
          key -> shown
            .sortWith((x, y) =>
              if (x.jointPublicationCount != y.jointPublicationCount)
                x.jointPublicationCount > y.jointPublicationCount
              else Utf8Order.lt(x.researcherId, y.researcherId)
            )
            .take(ResearcherCandidate.MaxCoauthorContext)
        }

    val entries = people.map { r =>
      val key = (r.identityPolicyVersion, r.researcherId)
      ResearcherCandidate
        .fromResearcher(
          r,
          r.displayName,
          1.0,
          affiliations.getOrElse(key, Vector.empty),
          context.getOrElse(key, Vector.empty)
        )
        .left
        .map(e => s"researcher ${r.researcherId} has no valid candidate: ${e.message}")
        .map { template =>
          val names = (Option(r.nameVariants).getOrElse(Vector.empty) :+ r.displayName).distinct
          Entry(template, names.map(n => n -> NameSimilarity.tokens(n)))
        }
    }
    entries.collectFirst { case Left(e) => e } match {
      case Some(e) => Left(e)
      case None =>
        val built = entries.collect { case Right(e) => e }
        Right(
          new LocalResearcherDirectory(
            directoryVersion,
            Map(AuthorshipsWithoutResearcher -> withoutResearcher),
            built.groupBy(_.template.identityPolicyVersion),
            built.map(e => (e.template.identityPolicyVersion, e.template.researcherId) -> e).toMap
          )
        )
    }
  }
}
