package scholarchain.core.model

import scholarchain.core.ids.{CanonicalPair, IdKind, StableIds}
import scholarchain.core.json.{Codecs, Utf8Order}
import scholarchain.core.json.Codecs.given
import scholarchain.core.validation.{
  ErrorCode,
  ValidationError,
  ValidationErrors,
  Validated,
  Validator
}
import scholarchain.core.validation.Rules.*
import upickle.default.{ReadWriter, macroRW}
import upickle.implicits.allowUnknownKeys

import RecordSupport.*

/**
 * One consolidated, undirected coauthorship relation in one graph window. Duplicate pairs are
 * consolidated deterministically: exactly one edge per (canonical pair, window, policyVersion), and
 * its ID is a pure function of those values.
 *
 * Definitions:
 *   - `jointPublicationCount`: number of distinct works with a year in the window on which both
 *     researchers are authors; >= 1.
 *   - `firstCollaborationYear` / `lastCollaborationYear`: smallest and largest year of those works;
 *     both inside the window, first <= last.
 *   - edge weight, for WEIGHTED_DEGREE, is `jointPublicationCount`.
 *
 * @param edgeId
 *   `StableIds.coauthorEdgeId(pair, windowStartYear, windowEndYear, policyVersion)`
 * @param researcherA
 *   the canonically smaller researcher ID (unsigned UTF-8 byte order)
 * @param researcherB
 *   the canonically larger researcher ID; never equal to researcherA
 * @param policyVersion
 *   graph-construction policy version (it pins the identity policy it consumed)
 * @param representativeWorkIds
 *   distinct supporting work IDs, sorted by unsigned UTF-8 byte order; at most
 *   jointPublicationCount of them
 * @param supportingWorksRef
 *   stable pointer (for example an S3 URI) to the full supporting work list; required when
 *   representativeWorkIds holds fewer than jointPublicationCount IDs
 */
@allowUnknownKeys(false)
final case class CoauthorEdge(
    schemaVersion: Int,
    edgeId: String,
    researcherA: String,
    researcherB: String,
    windowStartYear: Int,
    windowEndYear: Int,
    policyVersion: String,
    jointPublicationCount: Long,
    firstCollaborationYear: Int,
    lastCollaborationYear: Int,
    representativeWorkIds: Vector[String],
    supportingWorksRef: Option[String],
    provenance: Provenance
) {
  def pair: Either[String, CanonicalPair] = CanonicalPair.ordered(researcherA, researcherB)
}

object CoauthorEdge {
  val family: SchemaFamily = SchemaFamily.CoauthorEdgeV

  given Validator[CoauthorEdge] = Validator.instance { e =>
    val reps = Option(e.representativeWorkIds).getOrElse(Vector.empty)
    val windowErrors = window(e.windowStartYear, e.windowEndYear, "window")
    val base = schemaVersion(e.schemaVersion, family) ++
      id(e.researcherA, IdKind.Researcher, "researcherA") ++
      id(e.researcherB, IdKind.Researcher, "researcherB") ++
      pairOrder(e.researcherA, e.researcherB, "researcherB") ++
      windowErrors ++
      versionLabel(e.policyVersion, "policyVersion") ++
      positive(e.jointPublicationCount, "jointPublicationCount") ++
      window(e.firstCollaborationYear, e.lastCollaborationYear, "collaborationYears") ++
      check(
        e.firstCollaborationYear >= e.windowStartYear && e.lastCollaborationYear <= e.windowEndYear,
        "collaborationYears",
        ErrorCode.TimeWindow,
        s"collaboration years ${e.firstCollaborationYear}-${e.lastCollaborationYear} must lie " +
          s"inside the window ${e.windowStartYear}-${e.windowEndYear}"
      ) ++
      check(
        e.firstCollaborationYear == e.lastCollaborationYear || e.jointPublicationCount >= 2,
        "jointPublicationCount",
        ErrorCode.Invariant,
        "two distinct collaboration years need at least two joint works"
      ) ++
      nonEmpty(e.representativeWorkIds, "representativeWorkIds") ++
      ids(e.representativeWorkIds, IdKind.Work, "representativeWorkIds") ++
      distinct(e.representativeWorkIds, "representativeWorkIds") ++
      check(
        reps == reps.sorted(using Utf8Order.ordering),
        "representativeWorkIds",
        ErrorCode.Invariant,
        "must be sorted by unsigned UTF-8 byte order"
      ) ++
      check(
        reps.size.toLong <= e.jointPublicationCount,
        "representativeWorkIds",
        ErrorCode.Invariant,
        s"holds ${reps.size} IDs but jointPublicationCount is ${e.jointPublicationCount}"
      ) ++
      optNonBlank(e.supportingWorksRef, "supportingWorksRef") ++
      check(
        reps.size.toLong == e.jointPublicationCount ||
          Option(e.supportingWorksRef).flatten.isDefined,
        "supportingWorksRef",
        ErrorCode.Missing,
        "required when representativeWorkIds does not list every joint work"
      ) ++
      id(e.edgeId, IdKind.CoauthorEdge, "edgeId") ++
      nested(e.provenance, "provenance")
    if (base.nonEmpty) base
    else
      derived(
        e.edgeId,
        CanonicalPair
          .ordered(e.researcherA, e.researcherB)
          .flatMap(p =>
            StableIds.coauthorEdgeId(p, e.windowStartYear, e.windowEndYear, e.policyVersion)
          ),
        "edgeId"
      )
  }
  given ReadWriter[CoauthorEdge] = Codecs.validated(macroRW[CoauthorEdge])

  /** Canonicalizes the pair, computes the edge ID, sorts the representative IDs, validates. */
  def create(
      x: String,
      y: String,
      windowStartYear: Int,
      windowEndYear: Int,
      policyVersion: String,
      jointPublicationCount: Long,
      firstCollaborationYear: Int,
      lastCollaborationYear: Int,
      representativeWorkIds: Vector[String],
      supportingWorksRef: Option[String],
      provenance: Provenance
  ): Validated[CoauthorEdge] =
    CanonicalPair.of(x, y) match {
      case Left(reason) =>
        Left(ValidationErrors(Vector(ValidationError("researcherB", ErrorCode.PairOrder, reason))))
      case Right(p) =>
        withId(
          StableIds.coauthorEdgeId(p, windowStartYear, windowEndYear, policyVersion),
          "edgeId"
        ) { eid =>
          CoauthorEdge(
            family.current,
            eid,
            p.a,
            p.b,
            windowStartYear,
            windowEndYear,
            policyVersion,
            jointPublicationCount,
            firstCollaborationYear,
            lastCollaborationYear,
            representativeWorkIds.distinct.sorted(using Utf8Order.ordering),
            supportingWorksRef,
            provenance
          )
        }
    }
}

/** Score of the configured bridge algorithm, with the algorithm's name and version. */
@allowUnknownKeys(false)
final case class BridgeScore(algorithm: String, algorithmVersion: String, value: Double)

object BridgeScore {
  given Validator[BridgeScore] = Validator.instance { b =>
    nonBlank(b.algorithm, "algorithm") ++
      versionLabel(b.algorithmVersion, "algorithmVersion") ++
      finite(b.value, "value")
  }
  given ReadWriter[BridgeScore] = Codecs.validated(macroRW[BridgeScore])
}

/**
 * Spark-computed collaboration measures of one researcher in one closed year window
 * [windowStartYear, windowEndYear]. All counts use canonical researcher IDs and the works whose
 * year lies in the window. Definitions (also in [[CollaborationMetric]]):
 *
 *   - `publicationCount`: distinct works in the window that the researcher authored.
 *   - `distinctCoauthorCount`: distinct other researchers sharing >= 1 such work.
 *   - `totalCoauthorOccurrences`: sum over those works of (teamSize - 1); a coauthor on k shared
 *     works counts k times.
 *   - `averageCoauthorsPerPaper`: totalCoauthorOccurrences / publicationCount (0 when no works).
 *   - `maximumCoauthorsOnOnePaper`: max over those works of (teamSize - 1) (0 when no works); the
 *     largest team has this value + 1 members. `maximumTeamWorkIds` lists the works reaching it.
 *   - `weightedDegree`: sum of jointPublicationCount over the researcher's COAUTHORED_WITH edges in
 *     the window. Equals totalCoauthorOccurrences when graph construction excludes no work, and is
 *     never larger.
 *
 * Checked invariants: counts >= 0; maximumCoauthorsOnOnePaper <= distinctCoauthorCount <=
 * totalCoauthorOccurrences <= maximumCoauthorsOnOnePaper * publicationCount; average consistent
 * within 1e-9 relative; weightedDegree <= totalCoauthorOccurrences.
 */
@allowUnknownKeys(false)
final case class ResearcherMetrics(
    schemaVersion: Int,
    researcherId: String,
    windowStartYear: Int,
    windowEndYear: Int,
    graphPolicyVersion: String,
    publicationCount: Long,
    distinctCoauthorCount: Long,
    totalCoauthorOccurrences: Long,
    averageCoauthorsPerPaper: Double,
    maximumCoauthorsOnOnePaper: Long,
    maximumTeamWorkIds: Vector[String],
    weightedDegree: Double,
    componentId: String,
    communityId: Option[String],
    bridge: Option[BridgeScore],
    coreness: Option[Int],
    provenance: Provenance
)

object ResearcherMetrics {
  val family: SchemaFamily = SchemaFamily.ResearcherMetricsV
  val AverageTolerance = 1e-9

  def expectedAverage(totalCoauthorOccurrences: Long, publicationCount: Long): Double =
    if (publicationCount == 0L) 0.0 else totalCoauthorOccurrences.toDouble / publicationCount

  given Validator[ResearcherMetrics] = Validator.instance { m =>
    val pubs = m.publicationCount
    val dist = m.distinctCoauthorCount
    val total = m.totalCoauthorOccurrences
    val maxC = m.maximumCoauthorsOnOnePaper
    val maxWorks = Option(m.maximumTeamWorkIds).getOrElse(Vector.empty)
    val expectedAvg = expectedAverage(total, pubs)
    schemaVersion(m.schemaVersion, family) ++
      id(m.researcherId, IdKind.Researcher, "researcherId") ++
      window(m.windowStartYear, m.windowEndYear, "window") ++
      versionLabel(m.graphPolicyVersion, "graphPolicyVersion") ++
      nonNegative(pubs, "publicationCount") ++
      nonNegative(dist, "distinctCoauthorCount") ++
      nonNegative(total, "totalCoauthorOccurrences") ++
      nonNegative(maxC, "maximumCoauthorsOnOnePaper") ++
      check(
        dist <= total,
        "distinctCoauthorCount",
        ErrorCode.Invariant,
        s"distinctCoauthorCount $dist exceeds totalCoauthorOccurrences $total"
      ) ++
      check(
        maxC <= dist,
        "maximumCoauthorsOnOnePaper",
        ErrorCode.Invariant,
        s"maximumCoauthorsOnOnePaper $maxC exceeds distinctCoauthorCount $dist"
      ) ++
      check(
        maxC <= total,
        "maximumCoauthorsOnOnePaper",
        ErrorCode.Invariant,
        s"maximumCoauthorsOnOnePaper $maxC exceeds totalCoauthorOccurrences $total"
      ) ++
      check(
        BigInt(total) <= BigInt(maxC) * BigInt(pubs),
        "totalCoauthorOccurrences",
        ErrorCode.Invariant,
        s"totalCoauthorOccurrences $total exceeds maximumCoauthorsOnOnePaper * publicationCount"
      ) ++
      finite(m.averageCoauthorsPerPaper, "averageCoauthorsPerPaper") ++
      check(
        math.abs(m.averageCoauthorsPerPaper - expectedAvg) <=
          AverageTolerance * math.max(1.0, expectedAvg),
        "averageCoauthorsPerPaper",
        ErrorCode.Invariant,
        s"must equal totalCoauthorOccurrences / publicationCount = $expectedAvg"
      ) ++
      ids(m.maximumTeamWorkIds, IdKind.Work, "maximumTeamWorkIds") ++
      distinct(m.maximumTeamWorkIds, "maximumTeamWorkIds") ++
      check(
        (pubs == 0L) == maxWorks.isEmpty && maxWorks.size.toLong <= pubs,
        "maximumTeamWorkIds",
        ErrorCode.Invariant,
        "must be non-empty exactly when publicationCount > 0, and hold at most publicationCount IDs"
      ) ++
      finite(m.weightedDegree, "weightedDegree") ++
      check(
        m.weightedDegree >= 0.0 && m.weightedDegree <= total.toDouble,
        "weightedDegree",
        ErrorCode.Invariant,
        s"weightedDegree ${m.weightedDegree} must be in [0, totalCoauthorOccurrences $total]"
      ) ++
      nonBlank(m.componentId, "componentId") ++
      optNonBlank(m.communityId, "communityId") ++
      optNested(m.bridge, "bridge") ++
      present(m.coreness, "coreness") ++
      Option(m.coreness).flatten.toVector.flatMap(c => nonNegative(c.toLong, "coreness")) ++
      nested(m.provenance, "provenance")
  }
  given ReadWriter[ResearcherMetrics] = Codecs.validated(macroRW[ResearcherMetrics])
}

/**
 * One graph node. `nodeId` is the entity's own stable ID, and its shape must match `nodeType`
 * (`StableIds.nodeTypeOf`).
 */
@allowUnknownKeys(false)
final case class GraphNode(
    schemaVersion: Int,
    nodeId: String,
    nodeType: NodeType,
    label: String,
    properties: Map[String, String],
    provenance: Provenance
)

object GraphNode {
  val family: SchemaFamily = SchemaFamily.GraphNodeV

  given Validator[GraphNode] = Validator.instance { n =>
    schemaVersion(n.schemaVersion, family) ++
      present(n.nodeType, "nodeType") ++
      nonBlank(n.nodeId, "nodeId") ++
      (if (n.nodeId == null || n.nodeType == null) ok
       else
         check(
           StableIds.nodeTypeOf(n.nodeId).contains(n.nodeType),
           "nodeId",
           ErrorCode.MalformedId,
           s"'${n.nodeId}' is not a valid ${n.nodeType.wire} node ID"
         )) ++
      nonBlank(n.label, "label") ++
      stringMap(n.properties, "properties") ++
      nested(n.provenance, "provenance")
  }
  given ReadWriter[GraphNode] = Codecs.validated(macroRW[GraphNode])
}

/**
 * One graph edge. Endpoint node types must be allowed by `edgeType`. For undirected types
 * (COAUTHORED_WITH) `fromId < toId` in canonical order; storage may add a direction, but the
 * logical edge is one. Self-loops are rejected.
 *
 * COAUTHORED_WITH edges must carry the properties `coauthorEdgeId`, `jointPublicationCount`,
 * `firstCollaborationYear`, `lastCollaborationYear`, `windowStartYear` and `windowEndYear`; their
 * supporting record IDs are the work IDs (or a stable pointer).
 *
 * Breaking change within schemaVersion 1, deliberate and made before any load: the COAUTHORED_WITH
 * edge ID formula now includes the window, and `windowStartYear` and `windowEndYear` became
 * required properties. Nothing had been persisted or loaded; any earlier output with old-formula
 * IDs (or without the window properties) must be regenerated and now fails validation. Consumers,
 * in particular the Phase 7 loaders, must treat COAUTHORED_WITH edge IDs as window-scoped (one edge
 * per window). The human approved this in session ("all recommended").
 *
 * @param edgeId
 *   `StableIds.graphEdgeId(edgeType, fromId, toId, policyVersion, supportingRecordIds, window)`.
 *   COAUTHORED_WITH edges are one per window: the ID includes the `windowStartYear` and
 *   `windowEndYear` properties (required), so one pair has a different ID in every window table.
 *   Other edge types have no window and no window in their ID.
 * @param supportingRecordIds
 *   source evidence of the edge; distinct and sorted by unsigned UTF-8 byte order
 */
@allowUnknownKeys(false)
final case class GraphEdge(
    schemaVersion: Int,
    edgeId: String,
    edgeType: EdgeType,
    fromId: String,
    toId: String,
    policyVersion: String,
    supportingRecordIds: Vector[String],
    properties: Map[String, String],
    provenance: Provenance
)

object GraphEdge {
  val family: SchemaFamily = SchemaFamily.GraphEdgeV
  val CoauthorProperties: Vector[String] =
    Vector(
      "coauthorEdgeId",
      "jointPublicationCount",
      "firstCollaborationYear",
      "lastCollaborationYear",
      "windowStartYear",
      "windowEndYear"
    )

  /**
   * The window of a windowed edge from its `windowStartYear` and `windowEndYear` properties; absent
   * for edge types that are not windowed or when the properties are not integers.
   */
  def windowOf(edgeType: EdgeType, props: Map[String, String]): Option[(Int, Int)] =
    if (edgeType == null || !edgeType.windowed || props == null) None
    else
      for {
        s <- props.get("windowStartYear").flatMap(_.toIntOption)
        e <- props.get("windowEndYear").flatMap(_.toIntOption)
      } yield (s, e)

  private def coauthorProperties(props: Map[String, String]): Errors = {
    val missing = CoauthorProperties.filterNot(props.contains)
    if (missing.nonEmpty)
      Vector(
        ValidationError(
          "properties",
          ErrorCode.Missing,
          s"COAUTHORED_WITH requires ${missing.mkString(", ")}"
        )
      )
    else {
      val joint = props("jointPublicationCount").toLongOption
      val first = props("firstCollaborationYear").toIntOption
      val last = props("lastCollaborationYear").toIntOption
      val winStart = props("windowStartYear").toIntOption
      val winEnd = props("windowEndYear").toIntOption
      id(props("coauthorEdgeId"), IdKind.CoauthorEdge, "properties.coauthorEdgeId") ++
        check(
          joint.exists(_ >= 1L),
          "properties.jointPublicationCount",
          ErrorCode.NumericRange,
          "must be an integer >= 1"
        ) ++
        check(
          first.isDefined && last.isDefined,
          "properties",
          ErrorCode.Invariant,
          "collaboration years must be integers"
        ) ++
        check(
          winStart.isDefined && winEnd.isDefined,
          "properties",
          ErrorCode.Invariant,
          "windowStartYear and windowEndYear must be integers"
        ) ++
        ((winStart, winEnd) match {
          case (Some(s), Some(e)) => window(s, e, "properties.window")
          case _ => ok
        }) ++
        ((first, last) match {
          case (Some(f), Some(l)) =>
            window(f, l, "properties.collaborationYears") ++
              ((winStart, winEnd) match {
                case (Some(s), Some(e)) =>
                  check(
                    f >= s && l <= e,
                    "properties.collaborationYears",
                    ErrorCode.TimeWindow,
                    s"collaboration years $f-$l must lie inside the window $s-$e"
                  )
                case _ => ok
              })
          case _ => ok
        })
    }
  }

  given Validator[GraphEdge] = Validator.instance { e =>
    val support = Option(e.supportingRecordIds).getOrElse(Vector.empty)
    val fromType = StableIds.nodeTypeOf(e.fromId)
    val toType = StableIds.nodeTypeOf(e.toId)
    val base = schemaVersion(e.schemaVersion, family) ++
      present(e.edgeType, "edgeType") ++
      nonBlank(e.fromId, "fromId") ++
      nonBlank(e.toId, "toId") ++
      (if (e.edgeType == null) ok
       else
         check(
           fromType.exists(e.edgeType.from.contains),
           "fromId",
           ErrorCode.MalformedId,
           s"'${e.fromId}' is not a valid source node for ${e.edgeType.wire}"
         ) ++
           check(
             toType.exists(e.edgeType.to.contains),
             "toId",
             ErrorCode.MalformedId,
             s"'${e.toId}' is not a valid target node for ${e.edgeType.wire}"
           ) ++
           check(e.fromId != e.toId, "toId", ErrorCode.PairOrder, "self-loops are not allowed") ++
           (if (e.edgeType.undirected && e.fromId != null && e.toId != null)
              check(
                Utf8Order.compare(e.fromId, e.toId) < 0,
                "toId",
                ErrorCode.PairOrder,
                s"undirected ${e.edgeType.wire} requires fromId < toId in canonical order"
              )
            else ok) ++
           (if (e.edgeType == EdgeType.CoauthoredWith && e.properties != null)
              coauthorProperties(e.properties)
            else ok)) ++
      versionLabel(e.policyVersion, "policyVersion") ++
      nonEmpty(e.supportingRecordIds, "supportingRecordIds") ++
      nonBlankAll(e.supportingRecordIds, "supportingRecordIds") ++
      distinct(e.supportingRecordIds, "supportingRecordIds") ++
      check(
        support == support.sorted(using Utf8Order.ordering),
        "supportingRecordIds",
        ErrorCode.Invariant,
        "must be sorted by unsigned UTF-8 byte order"
      ) ++
      stringMap(e.properties, "properties") ++
      id(e.edgeId, IdKind.GraphEdge, "edgeId") ++
      nested(e.provenance, "provenance")
    if (base.nonEmpty) base
    else
      derived(
        e.edgeId,
        StableIds.graphEdgeId(
          e.edgeType,
          e.fromId,
          e.toId,
          e.policyVersion,
          support,
          windowOf(e.edgeType, e.properties)
        ),
        "edgeId"
      )
  }
  given ReadWriter[GraphEdge] = Codecs.validated(macroRW[GraphEdge])

  /** Orders undirected endpoints, sorts support, computes the edge ID, validates. */
  def create(
      edgeType: EdgeType,
      fromId: String,
      toId: String,
      policyVersion: String,
      supportingRecordIds: Vector[String],
      properties: Map[String, String],
      provenance: Provenance
  ): Validated[GraphEdge] = {
    val (f, t) =
      if (
        edgeType.undirected && fromId != null && toId != null &&
        Utf8Order.compare(fromId, toId) > 0
      ) (toId, fromId)
      else (fromId, toId)
    val support = supportingRecordIds.distinct.sorted(using Utf8Order.ordering)
    val win = windowOf(edgeType, properties)
    withId(StableIds.graphEdgeId(edgeType, f, t, policyVersion, support, win), "edgeId") { eid =>
      GraphEdge(family.current, eid, edgeType, f, t, policyVersion, support, properties, provenance)
    }
  }

  /** The GraphEdge view of a CoauthorEdge, supported by its representative work IDs. */
  def fromCoauthorEdge(e: CoauthorEdge, provenance: Provenance): Validated[GraphEdge] =
    create(
      EdgeType.CoauthoredWith,
      e.researcherA,
      e.researcherB,
      e.policyVersion,
      e.representativeWorkIds,
      Map(
        "coauthorEdgeId" -> e.edgeId,
        "jointPublicationCount" -> e.jointPublicationCount.toString,
        "firstCollaborationYear" -> e.firstCollaborationYear.toString,
        "lastCollaborationYear" -> e.lastCollaborationYear.toString,
        "windowStartYear" -> e.windowStartYear.toString,
        "windowEndYear" -> e.windowEndYear.toString
      ) ++ e.supportingWorksRef.map("supportingWorksRef" -> _),
      provenance
    )
}
