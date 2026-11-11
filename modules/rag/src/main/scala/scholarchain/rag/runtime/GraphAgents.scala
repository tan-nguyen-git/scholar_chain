package scholarchain.rag.runtime

import scholarchain.core.ids.StableIds
import scholarchain.core.model.{
  CollaborationMetric,
  EvidenceType,
  Provenance,
  QueryOperation,
  ResearcherCandidate,
  ResearcherResolution
}
import scholarchain.core.ports.*

/**
 * One deterministic fact with everything an EvidenceItem needs: its type, anchor, path, supporting
 * works, source version and provenance (source records and the producing pipeline run).
 */
final case class CollectedFact(
    fact: GraphFact,
    evidenceType: EvidenceType,
    anchorId: String,
    graphPath: Option[Vector[String]],
    workIds: Vector[String],
    sourceVersion: String,
    provenance: Provenance
) {
  def sourceRunId: String = provenance.pipelineRunId
}

/**
 * What one agent found, and every gap it met (missing, truncated, failed, timed-out or refused
 * reads).
 *
 * @param observedGraphPolicies
 *   every graph policy version a policy-carrying row named, whether its row was used or refused
 *   (review finding F5); the audit records them
 */
final case class AgentOutput(
    facts: Vector[CollectedFact],
    gaps: Vector[String],
    observedGraphPolicies: Vector[String] = Vector.empty
) {
  def ++(o: AgentOutput): AgentOutput =
    AgentOutput(
      facts ++ o.facts,
      gaps ++ o.gaps,
      (observedGraphPolicies ++ o.observedGraphPolicies).distinct
    )
}

object AgentOutput {
  val empty: AgentOutput = AgentOutput(Vector.empty, Vector.empty)
  def gap(g: String): AgentOutput = AgentOutput(Vector.empty, Vector(g))
  def of(f: Either[String, CollectedFact]): AgentOutput =
    f.fold(gap, x => AgentOutput(Vector(x), Vector.empty))
}

/** Builders shared by the graph agents. */
private[runtime] final class FactSupport(config: RuntimeConfig) {

  def provenance(sourceRunId: String): Either[String, Provenance] =
    RuntimeProvenance.of(
      config.graphSources,
      sourceRunId,
      RuntimeTransformations.GraphEvidence,
      RuntimeVersions.GraphEvidence,
      config.codeVersion
    )

  def graphFact(
      fact: GraphFact,
      evidenceType: EvidenceType,
      anchorId: String,
      sourceRunId: String,
      graphPath: Option[Vector[String]] = None,
      workIds: Vector[String] = Vector.empty
  ): Either[String, CollectedFact] =
    provenance(sourceRunId).map(p =>
      CollectedFact(
        fact.copy(texts = fact.texts + (FactKeys.SourceRun -> sourceRunId)),
        evidenceType,
        anchorId,
        graphPath,
        workIds,
        GraphFact.GraphSourcePrefix + sourceRunId,
        p
      )
    )

  /** The identity fact of one resolved name; its provenance is the entity-resolution record's. */
  def identity(r: ResearcherResolution, c: ResearcherCandidate): CollectedFact =
    CollectedFact(
      GraphFact.of(
        FactKind.ResearcherIdentity,
        None,
        ids = Map(FactKeys.Researcher -> c.researcherId),
        texts = Map(
          FactKeys.DisplayName -> c.displayName,
          FactKeys.MatchedVariant -> c.matchedVariant,
          FactKeys.Calibration -> c.identityConfidenceCalibration.wire,
          FactKeys.IdentityPolicy -> c.identityPolicyVersion
        ),
        numbers = Map(
          FactKeys.IdentityConfidence -> c.identityConfidence,
          "nameSimilarity" -> c.nameSimilarity,
          "candidateCount" -> r.candidates.size.toDouble
        )
      ),
      EvidenceType.Metric,
      c.researcherId,
      None,
      Vector.empty,
      GraphFact.IdentitySourcePrefix + r.directoryVersion,
      c.provenance
    )

  def bool(b: Boolean): Double = if (b) 1.0 else 0.0

  /**
   * The rows of the CONFIGURED graph policy (review finding F5). A row of another policy was
   * derived under other graph rules, so it is not used: it is reported as a gap. The returned
   * output carries those gaps and every policy observed, for the audit.
   */
  def ofPolicy[R](
      query: GraphQueryName,
      rows: Vector[R],
      policy: R => String,
      label: R => String
  ): (Vector[R], AgentOutput) = {
    val (kept, refused) = rows.partition(r => policy(r) == config.graphPolicyVersion)
    val gaps = refused.map(r =>
      s"${query.wire} row ${label(r)} has graph policy ${policy(r)}, not the configured " +
        s"${config.graphPolicyVersion}; it is not used"
    )
    (kept, AgentOutput(Vector.empty, gaps, rows.map(policy).distinct))
  }
}

/**
 * CollaborationMetricsAgent (spec, Phase 9 item 3). Returns EXACT stored Spark values with their
 * metric, window, graph policy and run: a ranking by one metric when no researcher is named, and
 * the named researchers' stored values otherwise. Breadth questions also return WEIGHTED_DEGREE,
 * and team-size questions AVERAGE_COAUTHORS_PER_PAPER, so that the answer can separate breadth from
 * intensity and the largest team from the typical one. Components and temporal deltas are read from
 * their own stored rows. Nothing is recomputed.
 *
 * A named researcher's value is found in a bounded ranking scan (`scanLimit` rows): no reviewed
 * runtime query reads one researcher's stored metrics directly. A researcher outside the scan is
 * reported as missing evidence, never estimated.
 */
final class CollaborationMetricsAgent(gate: GraphGate, config: RuntimeConfig) {
  private val support = new FactSupport(config)
  private val limits = config.limits

  def collect(planned: PlannedQuery, researchers: Vector[String]): AgentOutput = {
    val window = planned.windowId
    val metricOut =
      if (!planned.has(QueryOperation.CoauthorBreadth) && !planned.has(QueryOperation.MaxTeamSize))
        AgentOutput.empty
      else {
        val primary = planned.plan.rankingMetric.toVector
        val companions =
          if (researchers.isEmpty) Vector.empty
          else if (planned.has(QueryOperation.MaxTeamSize))
            Vector(
              CollaborationMetric.MaximumCoauthorsOnOnePaper,
              CollaborationMetric.AverageCoauthorsPerPaper
            )
          else
            Vector(CollaborationMetric.DistinctCoauthorCount, CollaborationMetric.WeightedDegree)
        val metrics = (primary ++ companions).distinct
        metrics
          .map(m => metricFacts(window, m, researchers, planned.plan.graphLimit))
          .foldLeft(AgentOutput.empty)(_ ++ _)
      }
    val componentOut =
      if (!planned.has(QueryOperation.Components)) AgentOutput.empty
      else if (researchers.isEmpty) componentSummary(window)
      else researchers.map(componentOf(window, _)).foldLeft(AgentOutput.empty)(_ ++ _)
    val temporalOut = (planned.comparison, researchers.headOption) match {
      case (Some((p, n)), Some(r)) if planned.has(QueryOperation.TemporalChange) =>
        temporal(r, p, n)
      case _ if planned.has(QueryOperation.TemporalChange) =>
        AgentOutput.gap("TEMPORAL_CHANGE needs one resolved researcher and two windows")
      case _ => AgentOutput.empty
    }
    metricOut ++ componentOut ++ temporalOut
  }

  private def metricFact(r: RankedResearcherRow, rank: Int): Either[String, CollectedFact] =
    support.graphFact(
      GraphFact.of(
        FactKind.MetricValue,
        Some(r.windowId),
        ids = Map(FactKeys.Researcher -> r.researcherId),
        texts = Map(FactKeys.Metric -> r.metric.wire, FactKeys.GraphPolicy -> r.graphPolicyVersion),
        numbers = Map(FactKeys.Value -> r.value, FactKeys.Rank -> rank.toDouble)
      ),
      EvidenceType.Metric,
      r.researcherId,
      r.sourceRunId
    )

  /** F5: a ranking holds only rows of the configured policy; positions are counted among them. */
  private def policy(
      rows: Vector[RankedResearcherRow]
  ): (Vector[RankedResearcherRow], AgentOutput) =
    support.ofPolicy(
      GraphQueryName.RankResearchersByMetric,
      rows,
      _.graphPolicyVersion,
      r => s"${r.researcherId}/${r.metric.wire}"
    )

  private def metricFacts(
      window: String,
      metric: CollaborationMetric,
      researchers: Vector[String],
      topK: Int
  ): AgentOutput =
    if (researchers.isEmpty)
      gate
        .typed(RankResearchersQuery(window, metric, topK))
        .map((rows, t) => (policy(rows), t)) match {
        case Left(e) => AgentOutput.gap(e)
        case Right(((rows, refused), _)) if rows.isEmpty =>
          refused ++ AgentOutput.gap(s"no stored ${metric.wire} values in window $window")
        case Right(((rows, refused), _)) =>
          rows.zipWithIndex
            .map((r, i) => AgentOutput.of(metricFact(r, i + 1)))
            .foldLeft(refused)(_ ++ _)
      }
    else
      gate
        .typed(RankResearchersQuery(window, metric, limits.scanLimit))
        .map((rows, t) => (policy(rows), t)) match {
        case Left(e) => AgentOutput.gap(e)
        case Right(((rows, refused), truncated)) =>
          refused ++ researchers
            .map { id =>
              rows.indexWhere(_.researcherId == id) match {
                case -1 if truncated =>
                  AgentOutput.gap(
                    s"$id is not within the first ${limits.scanLimit} rows of the ${metric.wire} " +
                      s"ranking in window $window; its value is not shown"
                  )
                case -1 =>
                  AgentOutput.gap(s"$id has no stored ${metric.wire} value in window $window")
                case i => AgentOutput.of(metricFact(rows(i), i + 1))
              }
            }
            .foldLeft(AgentOutput.empty)(_ ++ _)
      }

  private def componentOf(window: String, researcher: String): AgentOutput =
    gate.typed(ComponentOfResearcherQuery(researcher, window)) match {
      case Left(e) => AgentOutput.gap(e)
      case Right((all, _)) =>
        val (rows, refused) = support.ofPolicy(
          GraphQueryName.ComponentOfResearcher,
          all,
          _.graphPolicyVersion,
          c => s"${c.researcherId}/${c.componentId}"
        )
        refused ++ (rows.headOption match {
          case None => AgentOutput.gap(s"$researcher has no component row in window $window")
          case Some(c) =>
            AgentOutput.of(
              support.graphFact(
                GraphFact.of(
                  FactKind.ComponentMembership,
                  Some(c.windowId),
                  ids =
                    Map(FactKeys.Researcher -> c.researcherId, FactKeys.Component -> c.componentId),
                  texts = Map(FactKeys.GraphPolicy -> c.graphPolicyVersion),
                  numbers = Map(
                    FactKeys.Size -> c.size.toDouble,
                    FactKeys.EdgeCount -> c.edgeCount.toDouble,
                    "isLargest" -> support.bool(c.isLargest)
                  )
                ),
                EvidenceType.CommunitySummary,
                c.componentId,
                c.sourceRunId
              )
            )
        })
    }

  private def componentSummary(window: String): AgentOutput =
    gate.typed(ComponentSummaryQuery(window)) match {
      case Left(e) => AgentOutput.gap(e)
      case Right((all, _)) =>
        val (rows, refused) = support.ofPolicy(
          GraphQueryName.ComponentSummaryByWindow,
          all,
          _.graphPolicyVersion,
          s => s.windowId
        )
        refused ++ (rows.headOption match {
          case None => AgentOutput.gap(s"no component summary for window $window")
          case Some(s) =>
            AgentOutput.of(
              support.graphFact(
                GraphFact.of(
                  FactKind.ComponentWindowSummary,
                  Some(s.windowId),
                  ids = s.largestComponentId.map(FactKeys.Component -> _).toMap,
                  texts = Map(FactKeys.GraphPolicy -> s.graphPolicyVersion),
                  numbers = Map(
                    "researcherCount" -> s.researcherCount.toDouble,
                    "componentCount" -> s.componentCount.toDouble,
                    "largestComponentSize" -> s.largestComponentSize.toDouble,
                    "largestComponentFraction" -> s.largestComponentFraction,
                    "singletonCount" -> s.singletonCount.toDouble
                  )
                ),
                EvidenceType.CommunitySummary,
                s.windowId,
                s.sourceRunId
              )
            )
        })
    }

  private def temporal(researcher: String, prev: String, next: String): AgentOutput =
    gate.typed(TemporalComparisonQuery(researcher, prev, next)) match {
      case Left(e) => AgentOutput.gap(e)
      case Right((rows, _)) =>
        rows.headOption match {
          case None =>
            AgentOutput.gap(s"$researcher has no stored change between $prev and $next")
          case Some(t) =>
            val numbers = Vector(
              "distinctCoauthorsDelta" -> t.distinctCoauthorsDelta.map(_.toDouble),
              "averageCoauthorsPerPaperDelta" -> t.averageCoauthorsPerPaperDelta,
              "maxCoauthorsPerPaperDelta" -> t.maxCoauthorsPerPaperDelta.map(_.toDouble),
              "participationCoefficientDelta" -> t.participationCoefficientDelta,
              "crossCommunityDegreeDelta" -> t.crossCommunityDegreeDelta.map(_.toDouble),
              "componentSizePrevious" -> t.componentSizePrevious.map(_.toDouble),
              "componentSizeNext" -> t.componentSizeNext.map(_.toDouble)
            ).collect { case (k, Some(v)) => k -> v }.toMap
            AgentOutput.of(
              support.graphFact(
                GraphFact.of(
                  FactKind.TemporalDelta,
                  None,
                  ids = Map(
                    FactKeys.Researcher -> t.researcherId,
                    FactKeys.PreviousWindow -> t.previousWindowId,
                    FactKeys.NextWindow -> t.nextWindowId
                  ),
                  texts =
                    Map(FactKeys.Presence -> t.presence.wire, "inclusionRule" -> t.inclusionRule),
                  numbers = numbers
                ),
                EvidenceType.Metric,
                t.researcherId,
                t.sourceRunId
              )
            )
        }
    }
}

/**
 * PathFinderAgent (spec, Phase 9 item 4). Runs the reviewed, parameterized path queries for two
 * resolved researchers: the direct coauthorship edge, or the shortest coauthorship path with at
 * most `maxPathDepth` hops (never more than the configured ceiling). Every hop is checked (nodes,
 * edges and hop count agree, the endpoints are the two researchers, no node repeats) and gets its
 * own evidence with the edge, its joint-publication weight and its supporting works. An absent edge
 * or path from a complete read is evidence too (NO_DIRECT_TIE, NO_PATH).
 */
final class PathFinderAgent(gate: GraphGate, config: RuntimeConfig) {
  private val support = new FactSupport(config)
  private val run = config.graphSourceRunId

  def collect(planned: PlannedQuery, researchers: Vector[String]): AgentOutput =
    if (
      !planned.has(QueryOperation.DirectCollaboration) && !planned.has(QueryOperation.ShortestPath)
    )
      AgentOutput.empty
    else
      researchers match {
        case Vector(a, b) if a != b =>
          (if (planned.has(QueryOperation.DirectCollaboration)) direct(planned, a, b)
           else AgentOutput.empty) ++
            (if (planned.has(QueryOperation.ShortestPath)) shortest(planned, a, b)
             else AgentOutput.empty)
        case Vector(a, b) if a == b =>
          AgentOutput.gap("both names resolved to the same researcher; no pair to analyse")
        case _ => AgentOutput.gap("a path or direct-collaboration question needs two researchers")
      }

  private def text(row: GraphRow, c: String): Option[String] = row.text(c).filter(_.nonEmpty)

  /** Supporting works and the joint-publication count of one edge. */
  private def works(
      planned: PlannedQuery,
      edgeId: String
  ): Either[String, (Vector[String], Option[Long])] =
    gate
      .read(
        GraphRead.of(
          GraphQueryName.WorksSupportingCoauthorEdge,
          Map("edgeId" -> GraphValue.Text(edgeId)),
          planned.plan.graphLimit
        )
      )
      .map { res =>
        val ws = res.rows.flatMap(_.text("workId")).filter(StableIds.isWorkId).distinct
        (ws, res.rows.flatMap(_.integral(FactKeys.JointPublications)).headOption)
      }

  private def direct(planned: PlannedQuery, a: String, b: String): AgentOutput = {
    val w = planned.windowId
    gate.read(
      GraphRead.of(
        GraphQueryName.CoauthorEdgeBetween,
        Map(
          "researcherIdA" -> GraphValue.Text(a),
          "researcherIdB" -> GraphValue.Text(b),
          "windowId" -> GraphValue.Text(w)
        ),
        1
      )
    ) match {
      case Left(e) => AgentOutput.gap(e)
      case Right(res) if res.rows.isEmpty =>
        AgentOutput.of(
          support.graphFact(
            GraphFact.of(
              FactKind.NoDirectTie,
              Some(w),
              ids = Map(FactKeys.Researcher -> a, FactKeys.ResearcherB -> b),
              numbers = Map(FactKeys.JointPublications -> 0.0)
            ),
            EvidenceType.Metric,
            a,
            run
          )
        )
      case Right(res) =>
        val row = res.rows.head
        text(row, "edgeId") match {
          case None => AgentOutput.gap("the direct edge row has no edge ID")
          case Some(edge) =>
            val (ws, gap) = works(planned, edge) match {
              case Left(e) => (Vector.empty, Vector(e))
              case Right((x, _)) => (x, Vector.empty)
            }
            val numbers = Vector(
              FactKeys.JointPublications -> row.integral(FactKeys.JointPublications),
              FactKeys.FirstYear -> row.integral(FactKeys.FirstYear),
              FactKeys.LastYear -> row.integral(FactKeys.LastYear)
            ).collect { case (k, Some(v)) => k -> v.toDouble }.toMap
            AgentOutput(Vector.empty, gap) ++ AgentOutput.of(
              support.graphFact(
                GraphFact.of(
                  FactKind.DirectTie,
                  Some(w),
                  ids =
                    Map(FactKeys.Researcher -> a, FactKeys.ResearcherB -> b, FactKeys.Edge -> edge),
                  numbers = numbers,
                  lists = Map(FactKeys.Works -> ws)
                ),
                EvidenceType.GraphPath,
                a,
                run,
                graphPath = Some(Vector(a, b)),
                workIds = ws
              )
            )
        }
    }
  }

  private def shortest(planned: PlannedQuery, a: String, b: String): AgentOutput = {
    val w = planned.windowId
    val depth = math.min(planned.plan.maxPathDepth, config.limits.maxPathDepth)
    gate.read(
      GraphRead.of(
        GraphQueryName.ShortestCoauthorPath,
        Map(
          "fromResearcherId" -> GraphValue.Text(a),
          "toResearcherId" -> GraphValue.Text(b),
          "windowId" -> GraphValue.Text(w),
          "maxHops" -> GraphValue.Integral(depth.toLong)
        ),
        1
      )
    ) match {
      case Left(e) => AgentOutput.gap(e)
      case Right(res) if res.rows.isEmpty =>
        AgentOutput.of(
          support.graphFact(
            GraphFact.of(
              FactKind.NoPath,
              Some(w),
              ids = Map(FactKeys.Researcher -> a, FactKeys.ResearcherB -> b),
              numbers = Map(FactKeys.MaxHops -> depth.toDouble)
            ),
            EvidenceType.Metric,
            a,
            run
          )
        )
      case Right(res) =>
        val row = res.rows.head
        val nodes = text(row, "nodeIds").toVector.flatMap(_.split(" ").toVector).filter(_.nonEmpty)
        val edges = text(row, "edgeIds").toVector.flatMap(_.split(" ").toVector).filter(_.nonEmpty)
        val hops = row.integral(FactKeys.Hops).getOrElse(-1L)
        val problem =
          if (nodes.size < 2) Some("fewer than two nodes")
          else if (hops != nodes.size - 1L || edges.size != nodes.size - 1)
            Some(s"hops $hops, ${nodes.size} nodes and ${edges.size} edges disagree")
          else if (hops > depth) Some(s"$hops hops exceed the bound $depth")
          else if (nodes.head != a || nodes.last != b)
            Some("the endpoints are not the two researchers")
          else if (!nodes.forall(StableIds.isResearcherId)) Some("a node is not a researcher ID")
          else if (nodes.distinct.size != nodes.size) Some("a node repeats")
          else None
        problem match {
          case Some(p) => AgentOutput.gap(s"the shortest-path row was refused: $p")
          case None =>
            val pathFact = support.graphFact(
              GraphFact.of(
                FactKind.Path,
                Some(w),
                ids = Map(FactKeys.Researcher -> a, FactKeys.ResearcherB -> b),
                numbers = Map(FactKeys.Hops -> hops.toDouble, FactKeys.MaxHops -> depth.toDouble),
                lists = Map(FactKeys.Nodes -> nodes, FactKeys.Edges -> edges)
              ),
              EvidenceType.GraphPath,
              a,
              run,
              graphPath = Some(nodes)
            )
            val hopOut = nodes
              .zip(nodes.drop(1))
              .zip(edges)
              .map { case ((x, y), edge) =>
                works(planned, edge) match {
                  case Left(e) =>
                    AgentOutput.gap(s"hop $x - $y: $e")
                  case Right((ws, joint)) =>
                    AgentOutput.of(
                      support.graphFact(
                        GraphFact.of(
                          FactKind.PathHop,
                          Some(w),
                          ids = Map(
                            FactKeys.Researcher -> x,
                            FactKeys.ResearcherB -> y,
                            FactKeys.Edge -> edge
                          ),
                          numbers = joint.map(j => FactKeys.JointPublications -> j.toDouble).toMap,
                          lists = Map(FactKeys.Works -> ws)
                        ),
                        EvidenceType.GraphPath,
                        x,
                        run,
                        graphPath = Some(Vector(x, y)),
                        workIds = ws
                      )
                    )
                }
              }
              .foldLeft(AgentOutput.empty)(_ ++ _)
            AgentOutput.of(pathFact) ++ hopOut ++
              AgentOutput.gap("hop years are not returned by the allowlisted path queries")
        }
    }
  }
}

/**
 * CommunityAnalystAgent (spec, Phase 9 item 5). Reads the bridge ranking by the SELECTED bridge
 * measure, and community summaries, members and cross-community ties. Every bridge fact carries the
 * researcher's direct degree next to the bridge measure, so that high direct degree (many
 * coauthors) is never read as structural bridge importance (ties into other communities).
 */
final class CommunityAnalystAgent(gate: GraphGate, config: RuntimeConfig) {
  private val support = new FactSupport(config)
  private val limits = config.limits

  def collect(planned: PlannedQuery, researchers: Vector[String]): AgentOutput = {
    val w = planned.windowId
    val (bridgeOut, communitiesOfNamed) =
      if (!planned.has(QueryOperation.BridgeResearchers)) (AgentOutput.empty, Vector.empty)
      else bridges(planned, researchers)
    val communityOut =
      if (!planned.has(QueryOperation.Communities)) AgentOutput.empty
      else {
        val ids = (planned.communityIds ++ communitiesOfNamed).distinct.take(3)
        if (ids.isEmpty) AgentOutput.gap("no community could be identified for the question")
        else ids.map(c => community(planned, c, w)).foldLeft(AgentOutput.empty)(_ ++ _)
      }
    bridgeOut ++ communityOut
  }

  private def bridgeFact(r: BridgeRankingRow, rank: Int): Either[String, CollectedFact] =
    support.graphFact(
      GraphFact.of(
        FactKind.BridgeValue,
        Some(r.windowId),
        ids = Map(FactKeys.Researcher -> r.researcherId, FactKeys.Community -> r.communityId),
        texts = Map(
          FactKeys.Measure -> r.measure.wire,
          FactKeys.Algorithm -> r.algorithm,
          FactKeys.AlgorithmVersion -> r.algorithmVersion
        ),
        numbers = Map(
          FactKeys.Value -> r.value,
          FactKeys.Rank -> rank.toDouble,
          FactKeys.Degree -> r.degree.toDouble,
          "crossCommunityDegree" -> r.crossCommunityDegree.toDouble,
          "distinctCommunitiesConnected" -> r.distinctCommunitiesConnected.toDouble,
          "participationCoefficient" -> r.participationCoefficient
        )
      ),
      EvidenceType.Metric,
      r.researcherId,
      r.sourceRunId
    )

  private def bridges(
      planned: PlannedQuery,
      researchers: Vector[String]
  ): (AgentOutput, Vector[String]) = {
    val w = planned.windowId
    val m = planned.bridgeMeasure
    if (researchers.isEmpty)
      gate.typed(BridgeRankingQuery(w, m, planned.plan.graphLimit)) match {
        case Left(e) => (AgentOutput.gap(e), Vector.empty)
        case Right((rows, _)) if rows.isEmpty =>
          (AgentOutput.gap(s"no stored ${m.wire} bridge values in window $w"), Vector.empty)
        case Right((rows, _)) =>
          (
            rows.zipWithIndex
              .map((r, i) => AgentOutput.of(bridgeFact(r, i + 1)))
              .foldLeft(AgentOutput.empty)(_ ++ _),
            Vector.empty
          )
      }
    else
      gate.typed(BridgeRankingQuery(w, m, limits.scanLimit)) match {
        case Left(e) => (AgentOutput.gap(e), Vector.empty)
        case Right((rows, truncated)) =>
          val found = researchers.map(id => id -> rows.indexWhere(_.researcherId == id))
          val out = found
            .map {
              case (id, -1) if truncated =>
                AgentOutput.gap(
                  s"$id is not within the first ${limits.scanLimit} rows of the ${m.wire} ranking in window $w"
                )
              case (id, -1) => AgentOutput.gap(s"$id has no stored ${m.wire} value in window $w")
              case (_, i) => AgentOutput.of(bridgeFact(rows(i), i + 1))
            }
            .foldLeft(AgentOutput.empty)(_ ++ _)
          (out, found.collect { case (_, i) if i >= 0 => rows(i).communityId })
      }
  }

  private def community(planned: PlannedQuery, communityId: String, w: String): AgentOutput = {
    val summary = gate.typed(CommunitySummaryQuery(communityId, w)) match {
      case Left(e) => AgentOutput.gap(e)
      case Right((all, _)) =>
        val (rows, refused) = support.ofPolicy(
          GraphQueryName.CommunitySummaryById,
          all,
          _.graphPolicyVersion,
          s => s.communityId
        )
        refused ++ (rows.headOption match {
          case None => AgentOutput.gap(s"community $communityId has no summary in window $w")
          case Some(s) =>
            AgentOutput.of(
              support.graphFact(
                GraphFact.of(
                  FactKind.CommunitySummary,
                  Some(s.windowId),
                  ids = Map(
                    FactKeys.Community -> s.communityId,
                    "smallestMember" -> s.smallestMemberId
                  ),
                  texts = Map(
                    FactKeys.Algorithm -> s.algorithm,
                    FactKeys.AlgorithmVersion -> s.algorithmVersion,
                    FactKeys.GraphPolicy -> s.graphPolicyVersion
                  ),
                  numbers = Map(
                    FactKeys.Size -> s.size.toDouble,
                    "internalEdgeCount" -> s.internalEdgeCount.toDouble,
                    "internalWeight" -> s.internalWeight.toDouble,
                    "crossCommunityEdgeCount" -> s.crossCommunityEdgeCount.toDouble,
                    "crossCommunityWeight" -> s.crossCommunityWeight.toDouble
                  )
                ),
                EvidenceType.CommunitySummary,
                s.communityId,
                s.sourceRunId
              )
            )
        })
    }
    val ties = gate.typed(CrossCommunityEdgesQuery(communityId, w, planned.plan.graphLimit)) match {
      case Left(e) => AgentOutput.gap(e)
      case Right((rows, truncated)) =>
        rows
          .map(t =>
            AgentOutput.of(
              support.graphFact(
                GraphFact.of(
                  FactKind.CommunityTie,
                  Some(t.windowId),
                  ids = Map(
                    FactKeys.Community -> t.communityId,
                    FactKeys.Neighbour -> t.neighbourCommunityId
                  ),
                  numbers = Map(
                    "coauthorEdgeCount" -> t.coauthorEdgeCount.toDouble,
                    "totalJointPublications" -> t.totalJointPublications.toDouble,
                    "boundaryResearchers" -> t.boundaryResearchers.toDouble,
                    "neighbourBoundaryResearchers" -> t.neighbourBoundaryResearchers.toDouble
                  ),
                  lists = Map("representativeCoauthorEdges" -> t.representativeCoauthorEdgeIds)
                ),
                EvidenceType.CommunitySummary,
                t.communityId,
                t.sourceRunId
              )
            )
          )
          .foldLeft(
            if (truncated)
              AgentOutput.gap(
                s"community $communityId has more neighbouring communities than the ${planned.plan.graphLimit} shown"
              )
            else AgentOutput.empty
          )(_ ++ _)
    }
    val members = gate.typed(CommunityMembersQuery(communityId, w, planned.plan.graphLimit)) match {
      case Left(e) => AgentOutput.gap(e)
      case Right((rows, _)) if rows.isEmpty =>
        AgentOutput.gap(s"community $communityId lists no members in window $w")
      case Right((rows, truncated)) =>
        AgentOutput.of(
          support.graphFact(
            GraphFact.of(
              FactKind.CommunityMembers,
              Some(w),
              ids = Map(FactKeys.Community -> communityId),
              texts = Map(
                FactKeys.Algorithm -> rows.head.algorithm,
                FactKeys.AlgorithmVersion -> rows.head.algorithmVersion
              ),
              numbers = Map(
                FactKeys.MemberCount -> rows.size.toDouble,
                "truncated" -> support.bool(truncated)
              ),
              lists = Map(FactKeys.Members -> rows.map(_.researcherId))
            ),
            EvidenceType.CommunitySummary,
            communityId,
            rows.head.sourceRunId
          )
        )
    }
    summary ++ ties ++ members
  }
}
