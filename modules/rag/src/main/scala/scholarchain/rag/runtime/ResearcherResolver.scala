package scholarchain.rag.runtime

import scholarchain.core.model.{ResearcherCandidate, ResearcherResolution}
import scholarchain.core.ports.{
  ResearcherDirectoryPort,
  ResearcherLookupResult,
  ResearcherNameQuery
}
import scholarchain.core.validation.Validation

/** The resolutions of one question's names, in question order. */
final case class ResolutionOutcome(resolutions: Vector[ResearcherResolution]) {
  def abstained: Vector[ResearcherResolution] = resolutions.filter(_.status.isAbstention)
  def resolvedIds: Vector[String] = resolutions.flatMap(_.resolvedResearcherId).distinct
  def allResolved: Boolean = abstained.isEmpty

  /** The resolved candidate of each resolved name. */
  def resolvedCandidates: Vector[(ResearcherResolution, ResearcherCandidate)] =
    resolutions.flatMap(r =>
      r.resolvedResearcherId.flatMap(id => r.candidates.find(_.researcherId == id)).map(r -> _)
    )
}

/**
 * ResearcherResolverAgent (spec, Phase 9 item 2; Phase 9 human decision 6).
 *
 * THE RULE. Each name is looked up in the directory with the configured similarity floor. Every
 * candidate that clears the floor is returned, with its source identifiers, affiliations, coauthor
 * context and identity confidence. The name RESOLVES only when exactly one candidate clears the
 * floor and the lookup was complete; with two or more, or a truncated lookup, it is AMBIGUOUS, and
 * with none it is NOT_FOUND. Both are abstentions. No numeric threshold ever selects one of several
 * candidates, and the identity confidence is shown as UNCALIBRATED
 * ([[scholarchain.core.model.ConfidenceCalibration]]): `er-researcher-v1` has no gold labels.
 *
 * The name is untrusted text: it goes to the directory as a data value of a
 * [[ResearcherNameQuery]], never into a query string, and is stored in the resolution as data.
 */
final class ResearcherResolverAgent(directory: ResearcherDirectoryPort, config: RuntimeConfig) {

  def resolve(queryId: String, names: Vector[String]): Either[String, ResolutionOutcome] =
    names.zipWithIndex
      .foldLeft[Either[String, Vector[ResearcherResolution]]](Right(Vector.empty)) {
        case (Left(e), _) => Left(e)
        case (Right(acc), (name, i)) => resolveOne(queryId, i, name).map(acc :+ _)
      }
      .map(ResolutionOutcome(_))

  def resolveOne(
      queryId: String,
      ordinal: Int,
      name: String
  ): Either[String, ResearcherResolution] =
    for {
      query <- ResearcherNameQuery.of(
        name,
        config.similarityFloor,
        config.limits.lookupLimit,
        config.identityPolicyVersion
      )
      found <- directory.lookup(query).left.map(e => s"directory lookup failed: ${e.render}")
      checked <- Validation
        .validate[ResearcherLookupResult](found)
        .left
        .map(e => s"directory returned an invalid result: ${e.message}")
      prov <- RuntimeProvenance.runtime(
        config,
        queryId,
        checked.candidates.flatMap(_.provenance.sources),
        RuntimeTransformations.Resolve,
        RuntimeVersions.Resolver
      )
      resolution <- ResearcherResolution
        .decide(
          queryId,
          ordinal,
          name,
          config.similarityFloor,
          checked.candidates,
          checked.truncated,
          RuntimeVersions.Resolver,
          checked.directoryVersion,
          prov
        )
        .left
        .map(_.message)
    } yield resolution
}
