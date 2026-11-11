package scholarchain.rag.runtime

import scholarchain.core.ids.StableIds
import scholarchain.core.model.{EvidenceBundle, EvidenceItem, SemanticContext}

/**
 * The evidence of one query. The bundle is the persisted, citable record; the two ID lists keep
 * DETERMINISTIC GRAPH EVIDENCE (identity, metrics, paths, components, communities, bridges) apart
 * from DESCRIPTIVE SEMANTIC CONTEXT (vector-retrieved text), so the two can be evaluated, shown and
 * verified separately.
 *
 * @param gaps
 *   every missing, truncated, failed, timed-out or dropped piece of evidence, in plain words
 */
final case class EvidencePackage(
    bundle: EvidenceBundle,
    graphEvidenceIds: Vector[String],
    semanticEvidenceIds: Vector[String],
    facts: Map[String, GraphFact],
    gaps: Vector[String],
    semanticContext: Option[SemanticContext],
    graphRunIds: Vector[String]
) {

  /** Graph evidence other than identity: what an answer can actually be built on. */
  def substantiveGraphIds: Vector[String] =
    graphEvidenceIds.filter(id => facts.get(id).exists(_.fact != FactKind.ResearcherIdentity))

  def item(id: String): Option[EvidenceItem] = bundle.items.find(_.evidenceId == id)
}

/**
 * EvidenceBuilderAgent (spec, Phase 9 item 7). Assembles a BOUNDED EvidenceBundle: graph facts
 * first, in the order the agents produced them, then semantic items by score, at most
 * `maxEvidenceItems` in total. Every item carries its own provenance (the source records and the
 * pipeline run that produced it): graph rows name their Spark run, identity facts their
 * entity-resolution record, semantic texts the provenance stored with the text. A fact that does
 * not fit is reported as a gap, never dropped silently.
 */
object EvidenceBuilderAgent {

  def build(
      config: RuntimeConfig,
      queryId: String,
      facts: Vector[CollectedFact],
      semantic: SemanticOutcome,
      gaps: Vector[String]
  ): Either[String, EvidencePackage] = {
    val cap = config.limits.maxEvidenceItems
    val keptFacts = facts.take(cap)
    val factGap =
      if (facts.size > cap)
        Vector(s"${facts.size - cap} graph facts exceed the evidence bound $cap")
      else Vector.empty
    val graphItems =
      keptFacts.zipWithIndex.foldLeft[Either[String, Vector[(EvidenceItem, GraphFact)]]](
        Right(Vector.empty)
      ) {
        case (Left(e), _) => Left(e)
        case (Right(acc), (cf, i)) =>
          for {
            text <- GraphFact.encode(cf.fact)
            item <- EvidenceItem
              .create(
                cf.evidenceType,
                cf.anchorId,
                cf.sourceVersion,
                Some(i),
                cf.graphPath.map(StableIds.pathHash).getOrElse(StableIds.textHash(text)),
                cf.workIds,
                cf.graphPath,
                Some(text),
                None,
                1.0,
                cf.provenance
              )
              .left
              .map(e => s"graph evidence ${cf.fact.fact.wire}: ${e.message}")
          } yield acc :+ (item -> cf.fact)
      }
    val room = math.max(cap - keptFacts.size, 0)
    val semanticItems = semantic.items.take(room)
    val semanticGap =
      if (semantic.items.size > room)
        Vector(s"${semantic.items.size - room} semantic items exceed the evidence bound $cap")
      else Vector.empty
    for {
      gi <- graphItems
      items = (gi.map(_._1) ++ semanticItems).foldLeft(Vector.empty[EvidenceItem])((acc, it) =>
        if (acc.exists(_.evidenceId == it.evidenceId)) acc else acc :+ it
      )
      prov <- RuntimeProvenance.runtime(
        config,
        queryId,
        items.flatMap(_.provenance.sources),
        RuntimeTransformations.Evidence,
        RuntimeVersions.Fusion
      )
      bundle <- EvidenceBundle
        .create(queryId, RuntimeVersions.Fusion, items, prov)
        .left
        .map(_.message)
    } yield EvidencePackage(
      bundle,
      gi.map(_._1.evidenceId),
      semanticItems.map(_.evidenceId).filter(id => items.exists(_.evidenceId == id)),
      gi.map((it, f) => it.evidenceId -> f).toMap,
      gaps ++ factGap ++ semantic.gaps ++ semanticGap,
      semantic.context,
      RuntimeProvenance.sortedDistinct(
        keptFacts.filter(_.sourceVersion.startsWith(GraphFact.GraphSourcePrefix)).map(_.sourceRunId)
      )
    )
  }
}
