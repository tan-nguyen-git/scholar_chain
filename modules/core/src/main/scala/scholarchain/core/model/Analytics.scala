package scholarchain.core.model

import scholarchain.core.ids.{CanonicalPair, IdKind, StableIds}
import scholarchain.core.json.{Codecs, Utf8Order, WireEnum}
import scholarchain.core.json.Codecs.given
import scholarchain.core.validation.{ErrorCode, Validated, Validation, Validator}
import scholarchain.core.validation.Rules.*
import upickle.default.{ReadWriter, macroRW}
import upickle.implicits.allowUnknownKeys

import RecordSupport.*

// Phase 6 contracts for the Spark graph analytics (stage S06): the identity input contract, time
// windows, components, communities, bridge measures, k-core, bounded paths, semantic summaries and
// the Spark run manifest. Load manifests are in Loading.scala.
//
// Conventions shared by all records here:
//   - `identityPolicyVersion`: the entity-resolution policy whose canonical researcher IDs the
//     record is computed over. Any version label is accepted, so a later policy (for example
//     `er-researcher-v2`) is a new value, not a new schema. Results under different identity
//     policies are different data and must not be mixed in one run (SparkRunManifest checks this).
//   - `graphPolicyVersion`: the graph-construction policy (it pins one identity policy, as
//     CoauthorEdge.policyVersion does).
//   - `windowId`, `windowStartYear`, `windowEndYear`: the explicit closed year window; windowId is
//     recomputed from the two years and its kind and must agree.
//   - Every record carries Provenance back to the source records and the Spark run.

// ---- Shared validation helpers ------------------------------------------------------------------

private[model] object AnalyticsSupport {

  def policies(identityPolicyVersion: String, graphPolicyVersion: String): Errors =
    versionLabel(identityPolicyVersion, "identityPolicyVersion") ++
      versionLabel(graphPolicyVersion, "graphPolicyVersion")

  /** windowId well-formed, years valid, and the id agrees with the two years. */
  def windowRef(windowId: String, start: Int, end: Int): Errors = {
    val base = id(windowId, IdKind.Window, "windowId") ++ window(start, end, "window")
    if (base.nonEmpty) base
    else
      StableIds.parseWindowId(windowId) match {
        case Some((_, s, e)) =>
          check(
            s == start && e == end,
            "windowId",
            ErrorCode.TimeWindow,
            s"windowId $windowId does not match window $start-$end"
          )
        case None => ok
      }
  }

  def unit(value: Double, path: String): Errors =
    finite(value, path) ++
      check(
        value >= 0.0 && value <= 1.0,
        path,
        ErrorCode.NumericRange,
        s"must be in [0, 1], got $value"
      )

  /** n*(n-1)/2, the number of possible undirected edges among n nodes. */
  def maxEdges(n: Long): BigInt = BigInt(n) * BigInt(math.max(n - 1L, 0L)) / 2

  def upperSnake(value: String, what: String, path: String): Errors =
    matches(value, "[A-Z][A-Z0-9_]*".r, what, path)

  def sortedDistinct(values: Vector[String], path: String): Errors = {
    val vs = Option(values).getOrElse(Vector.empty)
    distinct(values, path) ++
      check(
        vs == vs.sorted(using Utf8Order.ordering),
        path,
        ErrorCode.Invariant,
        "must be sorted by unsigned UTF-8 byte order"
      )
  }
}

import AnalyticsSupport.*

// ---- Identity input: the assignment of every mention ---------------------------------------------

/**
 * The resolved assignment of ONE author mention to ONE canonical researcher under one identity
 * policy. Entity resolution emits one for EVERY mention it saw, so Spark never has to infer a
 * researcher ID: it closes the gap that MatchDecision/CLUSTER_ASSIGNMENT exists only for non-anchor
 * members of merged clusters.
 *
 *   - merged-cluster member with a decision: `decisionId` = that CLUSTER_ASSIGNMENT decision
 *   - anchor of a merged cluster, singleton, or mention never in a candidate: `decisionId` absent
 *
 * The stable reference of the assignment is `assignmentId` (`asg:...`, a pure function of
 * identityPolicyVersion, mentionId and researcherId). [[AuthorshipRecord.matchDecisionId]] holds
 * `decisionId` when present, otherwise `assignmentId` ([[referenceId]]).
 *
 * @param clusterSize
 *   number of mentions assigned to `researcherId` under this policy (>= 1). >= 2 whenever
 *   `decisionId` is present.
 * @param decisionId
 *   the ACCEPTED MatchDecision that links this mention to `researcherId`, when one exists
 * @param confidence
 *   the emitter's confidence that the mention belongs to the researcher, in [0, 1]. For a member
 *   with a decision it is the decision's confidence. Otherwise its meaning is set by the emitting
 *   policy; it is recorded, never recomputed downstream.
 */
@allowUnknownKeys(false)
final case class ClusterAssignment(
    schemaVersion: Int,
    assignmentId: String,
    mentionId: String,
    researcherId: String,
    clusterSize: Long,
    decisionId: Option[String],
    confidence: Double,
    identityPolicyVersion: String,
    provenance: Provenance
) {

  /** The value an [[AuthorshipRecord]] stores as `matchDecisionId` for this assignment. */
  def referenceId: String = decisionId.getOrElse(assignmentId)
}

object ClusterAssignment {
  val family: SchemaFamily = SchemaFamily.ClusterAssignmentV

  given Validator[ClusterAssignment] = Validator.instance { a =>
    val base = schemaVersion(a.schemaVersion, family) ++
      id(a.mentionId, IdKind.Mention, "mentionId") ++
      id(a.researcherId, IdKind.Researcher, "researcherId") ++
      positive(a.clusterSize, "clusterSize") ++
      optId(a.decisionId, IdKind.Decision, "decisionId") ++
      check(
        Option(a.decisionId).flatten.isEmpty || a.clusterSize >= 2L,
        "clusterSize",
        ErrorCode.Invariant,
        "a mention with a cluster-assignment decision belongs to a merged cluster (size >= 2)"
      ) ++
      confidence(a.confidence, "confidence") ++
      versionLabel(a.identityPolicyVersion, "identityPolicyVersion") ++
      id(a.assignmentId, IdKind.Assignment, "assignmentId") ++
      nested(a.provenance, "provenance")
    if (base.nonEmpty) base
    else
      derived(
        a.assignmentId,
        StableIds.clusterAssignmentId(a.identityPolicyVersion, a.mentionId, a.researcherId),
        "assignmentId"
      )
  }
  given ReadWriter[ClusterAssignment] = Codecs.validated(macroRW[ClusterAssignment])

  /** Computes `assignmentId` and validates. */
  def create(
      mentionId: String,
      researcherId: String,
      clusterSize: Long,
      decisionId: Option[String],
      confidence: Double,
      identityPolicyVersion: String,
      provenance: Provenance
  ): Validated[ClusterAssignment] =
    withId(
      StableIds.clusterAssignmentId(identityPolicyVersion, mentionId, researcherId),
      "assignmentId"
    ) { aid =>
      ClusterAssignment(
        family.current,
        aid,
        mentionId,
        researcherId,
        clusterSize,
        decisionId,
        confidence,
        identityPolicyVersion,
        provenance
      )
    }
}

// ---- Time windows and algorithm descriptions -----------------------------------------------------

/** How a window was specified. */
enum WindowKind(val wire: String, val description: String) extends WireEnum {
  case YearlySnapshot
      extends WindowKind("YEARLY_SNAPSHOT", "One calendar year; start and end year are equal")
  case FixedRange
      extends WindowKind("FIXED_RANGE", "A closed range of years such as 2015-2025 (since 2015)")
}

object WindowKind {
  given ReadWriter[WindowKind] = Codecs.wireEnum("WindowKind", values)
}

/**
 * One closed year window, explicit in every output. A work is included when its publication year
 * lies in [startYear, endYear]; `inclusionRule` names the exact rule so two windows are compared
 * only when their rules agree ([[comparable]]). The rule label in use is
 * `year-in-closed-range-undated-excluded-v1`: works without a year are excluded.
 *
 * Open-ended requests such as "since 2015" are resolved to an explicit `endYear` before the run;
 * `label` keeps the human wording.
 *
 * @param label
 *   human label, for example `since-2015`
 */
@allowUnknownKeys(false)
final case class TimeWindow(
    kind: WindowKind,
    startYear: Int,
    endYear: Int,
    label: String,
    inclusionRule: String
) {
  def windowId: Either[String, String] = StableIds.windowId(kind, startYear, endYear)
}

object TimeWindow {
  val DefaultInclusionRule = "year-in-closed-range-undated-excluded-v1"

  given Validator[TimeWindow] = Validator.instance { w =>
    present(w.kind, "kind") ++ window(w.startYear, w.endYear, "window") ++
      (if (w.kind == WindowKind.YearlySnapshot)
         check(
           w.startYear == w.endYear,
           "window",
           ErrorCode.TimeWindow,
           "a yearly snapshot has one year"
         )
       else ok) ++
      nonBlank(w.label, "label") ++
      versionLabel(w.inclusionRule, "inclusionRule")
  }
  given ReadWriter[TimeWindow] = Codecs.validated(macroRW[TimeWindow])

  /**
   * True when two windows use the same inclusion rule, so their metrics may be compared. Differing
   * rules make a comparison invalid unless the limitation is stated.
   */
  def comparable(a: TimeWindow, b: TimeWindow): Boolean = a.inclusionRule == b.inclusionRule

  def yearly(year: Int): TimeWindow =
    TimeWindow(WindowKind.YearlySnapshot, year, year, s"year-$year", DefaultInclusionRule)

  def range(start: Int, end: Int, label: String): TimeWindow =
    TimeWindow(WindowKind.FixedRange, start, end, label, DefaultInclusionRule)
}

/**
 * The algorithm behind one analytic, with the parameters, approximation and limitations that a
 * consumer needs to interpret the numbers. Limitations are mandatory: an analytic without stated
 * limits is rejected.
 *
 * @param parameters
 *   every tunable parameter as a string, for example `maxIterations -> 20`
 * @param seed
 *   random seed, when the algorithm is randomized
 * @param deterministic
 *   true when equal input and parameters always give equal output (including ties); false for
 *   example for label propagation
 * @param approximation
 *   the approximation strategy (sampling scheme, bound) when the result is not exact; absent when
 *   exact
 * @param limitations
 *   at least one statement of what the measure does not show
 */
@allowUnknownKeys(false)
final case class AlgorithmSpec(
    algorithm: String,
    algorithmVersion: String,
    parameters: Map[String, String],
    seed: Option[Long],
    deterministic: Boolean,
    approximation: Option[String],
    limitations: Vector[String]
)

object AlgorithmSpec {
  given Validator[AlgorithmSpec] = Validator.instance { a =>
    nonBlank(a.algorithm, "algorithm") ++
      versionLabel(a.algorithmVersion, "algorithmVersion") ++
      stringMap(a.parameters, "parameters") ++
      present(a.seed, "seed") ++
      optNonBlank(a.approximation, "approximation") ++
      nonEmpty(a.limitations, "limitations") ++
      nonBlankAll(a.limitations, "limitations")
  }
  given ReadWriter[AlgorithmSpec] = Codecs.validated(macroRW[AlgorithmSpec])
}

// ---- Connected components ------------------------------------------------------------------------

/**
 * One connected component of the researcher coauthorship graph of one window. The graph's nodes are
 * the researchers with at least one included work in the window; a researcher without coauthors is
 * a component of size 1 (a singleton).
 *
 * @param componentId
 *   `StableIds.componentId(windowId, graphPolicyVersion, smallestMemberId)`
 * @param smallestMemberId
 *   the smallest member researcher ID by unsigned UTF-8 order
 * @param edgeCount
 *   COAUTHORED_WITH edges inside the component; between size - 1 (connected) and size*(size-1)/2
 * @param isLargest
 *   true for the component with the greatest size (ties broken by smaller `smallestMemberId`)
 */
@allowUnknownKeys(false)
final case class ConnectedComponent(
    schemaVersion: Int,
    componentId: String,
    windowId: String,
    windowStartYear: Int,
    windowEndYear: Int,
    identityPolicyVersion: String,
    graphPolicyVersion: String,
    size: Long,
    smallestMemberId: String,
    edgeCount: Long,
    isLargest: Boolean,
    provenance: Provenance
)

object ConnectedComponent {
  val family: SchemaFamily = SchemaFamily.ConnectedComponentV

  given Validator[ConnectedComponent] = Validator.instance { c =>
    val base = schemaVersion(c.schemaVersion, family) ++
      windowRef(c.windowId, c.windowStartYear, c.windowEndYear) ++
      policies(c.identityPolicyVersion, c.graphPolicyVersion) ++
      positive(c.size, "size") ++
      id(c.smallestMemberId, IdKind.Researcher, "smallestMemberId") ++
      nonNegative(c.edgeCount, "edgeCount") ++
      check(
        c.size < 1L || (BigInt(c.edgeCount) >= BigInt(c.size - 1L) &&
          BigInt(c.edgeCount) <= maxEdges(c.size)),
        "edgeCount",
        ErrorCode.Invariant,
        s"a connected component of ${c.size} researchers has between ${c.size - 1} and " +
          s"${maxEdges(c.size)} edges, got ${c.edgeCount}"
      ) ++
      id(c.componentId, IdKind.Component, "componentId") ++
      nested(c.provenance, "provenance")
    if (base.nonEmpty) base
    else
      derived(
        c.componentId,
        StableIds.componentId(c.windowId, c.graphPolicyVersion, c.smallestMemberId),
        "componentId"
      )
  }
  given ReadWriter[ConnectedComponent] = Codecs.validated(macroRW[ConnectedComponent])
}

/**
 * Component statistics of one window: how fragmented the graph is.
 *
 * @param researcherCount
 *   researchers in the window's graph (nodes with >= 1 included work)
 * @param largestComponentId
 *   present exactly when researcherCount > 0
 * @param largestComponentFraction
 *   largestComponentSize / researcherCount (0 when researcherCount is 0), within 1e-9
 * @param singletonCount
 *   components of size 1, that is, researchers with no coauthor in the window
 */
@allowUnknownKeys(false)
final case class ComponentSummary(
    schemaVersion: Int,
    windowId: String,
    windowStartYear: Int,
    windowEndYear: Int,
    identityPolicyVersion: String,
    graphPolicyVersion: String,
    researcherCount: Long,
    componentCount: Long,
    largestComponentId: Option[String],
    largestComponentSize: Long,
    largestComponentFraction: Double,
    singletonCount: Long,
    provenance: Provenance
)

object ComponentSummary {
  val family: SchemaFamily = SchemaFamily.ComponentSummaryV
  val Tolerance = 1e-9

  given Validator[ComponentSummary] = Validator.instance { s =>
    val n = s.researcherCount
    val expected = if (n == 0L) 0.0 else s.largestComponentSize.toDouble / n
    val largest = Option(s.largestComponentId).flatten
    val nonSingleton = s.componentCount - s.singletonCount
    schemaVersion(s.schemaVersion, family) ++
      windowRef(s.windowId, s.windowStartYear, s.windowEndYear) ++
      policies(s.identityPolicyVersion, s.graphPolicyVersion) ++
      nonNegative(n, "researcherCount") ++
      nonNegative(s.componentCount, "componentCount") ++
      nonNegative(s.largestComponentSize, "largestComponentSize") ++
      nonNegative(s.singletonCount, "singletonCount") ++
      optId(s.largestComponentId, IdKind.Component, "largestComponentId") ++
      check(
        largest.isDefined == (n > 0L),
        "largestComponentId",
        ErrorCode.Invariant,
        "must be present exactly when researcherCount > 0"
      ) ++
      check(
        (n == 0L) == (s.componentCount == 0L),
        "componentCount",
        ErrorCode.Invariant,
        "is 0 exactly when researcherCount is 0"
      ) ++
      check(
        s.componentCount <= n && s.largestComponentSize <= n,
        "componentCount",
        ErrorCode.Invariant,
        "component count and largest component size cannot exceed researcherCount"
      ) ++
      check(
        (n == 0L) || (s.largestComponentSize >= 1L && s.largestComponentSize * s.componentCount >= n),
        "largestComponentSize",
        ErrorCode.Invariant,
        "the largest component holds at least researcherCount / componentCount researchers"
      ) ++
      check(
        s.singletonCount <= s.componentCount &&
          BigInt(n) >= BigInt(s.singletonCount) + BigInt(2) * BigInt(math.max(nonSingleton, 0L)),
        "singletonCount",
        ErrorCode.Invariant,
        "singletons have size 1 and every other component has size >= 2"
      ) ++
      unit(s.largestComponentFraction, "largestComponentFraction") ++
      check(
        math.abs(s.largestComponentFraction - expected) <= Tolerance,
        "largestComponentFraction",
        ErrorCode.Invariant,
        s"must equal largestComponentSize / researcherCount = $expected"
      ) ++
      nested(s.provenance, "provenance")
  }
  given ReadWriter[ComponentSummary] = Codecs.validated(macroRW[ComponentSummary])
}

// ---- Communities ---------------------------------------------------------------------------------

/**
 * Community membership of one researcher in one window. Exactly one row per researcher per window
 * and method. `communityId` is named by the method, its version, its seed and the community's
 * smallest member ([[StableIds.communityId]]), so a different method never reuses an ID.
 */
@allowUnknownKeys(false)
final case class CommunityMembership(
    schemaVersion: Int,
    researcherId: String,
    communityId: String,
    windowId: String,
    windowStartYear: Int,
    windowEndYear: Int,
    identityPolicyVersion: String,
    graphPolicyVersion: String,
    algorithm: String,
    algorithmVersion: String,
    provenance: Provenance
)

object CommunityMembership {
  val family: SchemaFamily = SchemaFamily.CommunityMembershipV

  given Validator[CommunityMembership] = Validator.instance { m =>
    schemaVersion(m.schemaVersion, family) ++
      id(m.researcherId, IdKind.Researcher, "researcherId") ++
      id(m.communityId, IdKind.Community, "communityId") ++
      windowRef(m.windowId, m.windowStartYear, m.windowEndYear) ++
      policies(m.identityPolicyVersion, m.graphPolicyVersion) ++
      nonBlank(m.algorithm, "algorithm") ++
      versionLabel(m.algorithmVersion, "algorithmVersion") ++
      nested(m.provenance, "provenance")
  }
  given ReadWriter[CommunityMembership] = Codecs.validated(macroRW[CommunityMembership])
}

/**
 * One community of one window: its size and how its edges split into inside and across.
 *
 * @param size
 *   members (>= 1)
 * @param internalEdgeCount
 *   COAUTHORED_WITH edges with both ends inside; <= size*(size-1)/2
 * @param internalWeight
 *   sum of jointPublicationCount of those edges; 0 exactly when internalEdgeCount is 0, otherwise
 *   >= internalEdgeCount
 * @param crossCommunityEdgeCount
 *   edges with exactly one end inside
 * @param crossCommunityWeight
 *   sum of jointPublicationCount of those edges, with the same relation to the count
 * @param algorithm
 *   the method, parameters, seed, determinism and limitations; also fixes `communityId`
 */
@allowUnknownKeys(false)
final case class CommunitySummary(
    schemaVersion: Int,
    communityId: String,
    windowId: String,
    windowStartYear: Int,
    windowEndYear: Int,
    identityPolicyVersion: String,
    graphPolicyVersion: String,
    size: Long,
    smallestMemberId: String,
    internalEdgeCount: Long,
    internalWeight: Long,
    crossCommunityEdgeCount: Long,
    crossCommunityWeight: Long,
    algorithm: AlgorithmSpec,
    provenance: Provenance
)

object CommunitySummary {
  val family: SchemaFamily = SchemaFamily.CommunitySummaryV

  private def weightRelation(count: Long, weight: Long, path: String): Errors =
    check(
      (count == 0L && weight == 0L) || (count > 0L && weight >= count),
      path,
      ErrorCode.Invariant,
      s"weight $weight must be 0 when the count is 0 and >= the count $count otherwise"
    )

  given Validator[CommunitySummary] = Validator.instance { c =>
    val base = schemaVersion(c.schemaVersion, family) ++
      windowRef(c.windowId, c.windowStartYear, c.windowEndYear) ++
      policies(c.identityPolicyVersion, c.graphPolicyVersion) ++
      positive(c.size, "size") ++
      id(c.smallestMemberId, IdKind.Researcher, "smallestMemberId") ++
      nonNegative(c.internalEdgeCount, "internalEdgeCount") ++
      nonNegative(c.internalWeight, "internalWeight") ++
      nonNegative(c.crossCommunityEdgeCount, "crossCommunityEdgeCount") ++
      nonNegative(c.crossCommunityWeight, "crossCommunityWeight") ++
      check(
        c.size < 1L || BigInt(c.internalEdgeCount) <= maxEdges(c.size),
        "internalEdgeCount",
        ErrorCode.Invariant,
        s"at most ${maxEdges(c.size)} edges fit among ${c.size} members"
      ) ++
      weightRelation(c.internalEdgeCount, c.internalWeight, "internalWeight") ++
      weightRelation(c.crossCommunityEdgeCount, c.crossCommunityWeight, "crossCommunityWeight") ++
      nested(c.algorithm, "algorithm") ++
      id(c.communityId, IdKind.Community, "communityId") ++
      nested(c.provenance, "provenance")
    if (base.nonEmpty) base
    else
      derived(
        c.communityId,
        StableIds.communityId(
          c.windowId,
          c.graphPolicyVersion,
          c.algorithm.algorithm,
          c.algorithm.algorithmVersion,
          c.algorithm.seed,
          c.smallestMemberId
        ),
        "communityId"
      )
  }
  given ReadWriter[CommunitySummary] = Codecs.validated(macroRW[CommunitySummary])
}

/**
 * The coauthorship ties between two communities of one window, aggregated. `communityA` sorts
 * before `communityB` (unsigned UTF-8 order), so each unordered community pair has one row.
 *
 * @param coauthorEdgeCount
 *   COAUTHORED_WITH edges with one end in each community (>= 1)
 * @param totalJointPublications
 *   sum of their jointPublicationCount (>= coauthorEdgeCount)
 * @param boundaryResearchersA
 *   distinct researchers of A that have such an edge (1 .. coauthorEdgeCount)
 * @param representativeCoauthorEdgeIds
 *   some of those edges (`cae:...`), distinct, sorted, at most coauthorEdgeCount; the evidence
 *   behind this row
 * @param supportingEdgesRef
 *   pointer to the full edge list; required when fewer edges are listed than coauthorEdgeCount
 */
@allowUnknownKeys(false)
final case class CrossCommunityEdge(
    schemaVersion: Int,
    communityA: String,
    communityB: String,
    windowId: String,
    windowStartYear: Int,
    windowEndYear: Int,
    identityPolicyVersion: String,
    graphPolicyVersion: String,
    coauthorEdgeCount: Long,
    totalJointPublications: Long,
    boundaryResearchersA: Long,
    boundaryResearchersB: Long,
    representativeCoauthorEdgeIds: Vector[String],
    supportingEdgesRef: Option[String],
    provenance: Provenance
)

object CrossCommunityEdge {
  val family: SchemaFamily = SchemaFamily.CrossCommunityEdgeV

  given Validator[CrossCommunityEdge] = Validator.instance { e =>
    val reps = Option(e.representativeCoauthorEdgeIds).getOrElse(Vector.empty)
    schemaVersion(e.schemaVersion, family) ++
      id(e.communityA, IdKind.Community, "communityA") ++
      id(e.communityB, IdKind.Community, "communityB") ++
      check(
        e.communityA == null || e.communityB == null ||
          Utf8Order.compare(e.communityA, e.communityB) < 0,
        "communityB",
        ErrorCode.PairOrder,
        "communityA must sort strictly before communityB"
      ) ++
      windowRef(e.windowId, e.windowStartYear, e.windowEndYear) ++
      policies(e.identityPolicyVersion, e.graphPolicyVersion) ++
      positive(e.coauthorEdgeCount, "coauthorEdgeCount") ++
      check(
        e.totalJointPublications >= e.coauthorEdgeCount,
        "totalJointPublications",
        ErrorCode.Invariant,
        "each edge has at least one joint publication"
      ) ++
      check(
        e.boundaryResearchersA >= 1L && e.boundaryResearchersA <= e.coauthorEdgeCount &&
          e.boundaryResearchersB >= 1L && e.boundaryResearchersB <= e.coauthorEdgeCount,
        "boundaryResearchersA",
        ErrorCode.Invariant,
        "boundary researcher counts are between 1 and coauthorEdgeCount"
      ) ++
      nonEmpty(e.representativeCoauthorEdgeIds, "representativeCoauthorEdgeIds") ++
      ids(e.representativeCoauthorEdgeIds, IdKind.CoauthorEdge, "representativeCoauthorEdgeIds") ++
      sortedDistinct(e.representativeCoauthorEdgeIds, "representativeCoauthorEdgeIds") ++
      check(
        reps.size.toLong <= e.coauthorEdgeCount,
        "representativeCoauthorEdgeIds",
        ErrorCode.Invariant,
        s"holds ${reps.size} IDs but coauthorEdgeCount is ${e.coauthorEdgeCount}"
      ) ++
      optNonBlank(e.supportingEdgesRef, "supportingEdgesRef") ++
      check(
        reps.size.toLong == e.coauthorEdgeCount || Option(e.supportingEdgesRef).flatten.isDefined,
        "supportingEdgesRef",
        ErrorCode.Missing,
        "required when representativeCoauthorEdgeIds does not list every edge"
      ) ++
      nested(e.provenance, "provenance")
  }
  given ReadWriter[CrossCommunityEdge] = Codecs.validated(macroRW[CrossCommunityEdge])
}

// ---- Bridge, k-core ------------------------------------------------------------------------------

/**
 * Bridge measures of one researcher in one window, all computed on the window's graph and one
 * community assignment. Definitions:
 *
 *   - `degree`: distinct coauthors in the window (equals ResearcherMetrics.distinctCoauthorCount
 *     when graph construction excludes no work).
 *   - `crossCommunityDegree`: coauthors in a community other than the researcher's own.
 *   - `distinctCommunitiesConnected`: number of other communities those coauthors belong to.
 *   - `participationCoefficient`: 1 - sum over communities s of (k_s / degree)^2, where k_s is the
 *     number of coauthors in community s (own community included); 0 when degree is 0.
 *   - `approximateBetweenness`: sampled shortest-path betweenness within the component, when the
 *     run budgeted it; the sampling scheme is in `algorithm.approximation`.
 *
 * Checked: distinctCommunitiesConnected <= crossCommunityDegree <= degree; both are 0 together;
 * participationCoefficient is 0 when distinctCommunitiesConnected is 0 and at most 1 -
 * 1/(distinctCommunitiesConnected + 1) otherwise. The `algorithm.limitations` field states what the
 * measures do not show (they depend on the community method; low degree gives extreme coefficients;
 * sampled betweenness is an estimate).
 */
@allowUnknownKeys(false)
final case class BridgeMeasure(
    schemaVersion: Int,
    researcherId: String,
    communityId: String,
    windowId: String,
    windowStartYear: Int,
    windowEndYear: Int,
    identityPolicyVersion: String,
    graphPolicyVersion: String,
    degree: Long,
    crossCommunityDegree: Long,
    distinctCommunitiesConnected: Long,
    participationCoefficient: Double,
    approximateBetweenness: Option[Double],
    algorithm: AlgorithmSpec,
    provenance: Provenance
)

object BridgeMeasure {
  val family: SchemaFamily = SchemaFamily.BridgeMeasureV
  val Tolerance = 1e-9

  given Validator[BridgeMeasure] = Validator.instance { b =>
    val distinctC = b.distinctCommunitiesConnected
    val bound = 1.0 - 1.0 / (distinctC.toDouble + 1.0)
    schemaVersion(b.schemaVersion, family) ++
      id(b.researcherId, IdKind.Researcher, "researcherId") ++
      id(b.communityId, IdKind.Community, "communityId") ++
      windowRef(b.windowId, b.windowStartYear, b.windowEndYear) ++
      policies(b.identityPolicyVersion, b.graphPolicyVersion) ++
      nonNegative(b.degree, "degree") ++
      nonNegative(b.crossCommunityDegree, "crossCommunityDegree") ++
      nonNegative(distinctC, "distinctCommunitiesConnected") ++
      check(
        distinctC <= b.crossCommunityDegree && b.crossCommunityDegree <= b.degree,
        "crossCommunityDegree",
        ErrorCode.Invariant,
        "requires distinctCommunitiesConnected <= crossCommunityDegree <= degree"
      ) ++
      check(
        (distinctC == 0L) == (b.crossCommunityDegree == 0L),
        "distinctCommunitiesConnected",
        ErrorCode.Invariant,
        "is 0 exactly when crossCommunityDegree is 0"
      ) ++
      unit(b.participationCoefficient, "participationCoefficient") ++
      check(
        b.participationCoefficient <= bound + Tolerance,
        "participationCoefficient",
        ErrorCode.Invariant,
        s"cannot exceed 1 - 1/(distinctCommunitiesConnected + 1) = $bound"
      ) ++
      present(b.approximateBetweenness, "approximateBetweenness") ++
      Option(b.approximateBetweenness).flatten.toVector.flatMap(v =>
        finite(v, "approximateBetweenness") ++
          check(v >= 0.0, "approximateBetweenness", ErrorCode.NumericRange, s"must be >= 0, got $v")
      ) ++
      check(
        Option(b.approximateBetweenness).flatten.isEmpty ||
          (b.algorithm != null && Option(b.algorithm.approximation).flatten.isDefined),
        "algorithm.approximation",
        ErrorCode.Missing,
        "a sampled betweenness needs its approximation strategy"
      ) ++
      nested(b.algorithm, "algorithm") ++
      nested(b.provenance, "provenance")
  }
  given ReadWriter[BridgeMeasure] = Codecs.validated(macroRW[BridgeMeasure])
}

/**
 * Coreness distribution of one window. Coreness of a researcher is the largest k such that the
 * researcher is in the k-core of the window's simple undirected coauthor graph (edge weights
 * ignored); per-researcher values are in ResearcherMetrics.coreness.
 *
 * @param coreSizes
 *   map from k (decimal string) to the number of researchers whose coreness is exactly k; keys are
 *   in 0..maxCoreness and the key `maxCoreness` is present
 * @param researcherCount
 *   sum of coreSizes
 */
@allowUnknownKeys(false)
final case class KCoreSummary(
    schemaVersion: Int,
    windowId: String,
    windowStartYear: Int,
    windowEndYear: Int,
    identityPolicyVersion: String,
    graphPolicyVersion: String,
    maxCoreness: Int,
    coreSizes: Map[String, Long],
    researcherCount: Long,
    algorithm: AlgorithmSpec,
    provenance: Provenance
)

object KCoreSummary {
  val family: SchemaFamily = SchemaFamily.KCoreSummaryV

  given Validator[KCoreSummary] = Validator.instance { k =>
    val sizes = Option(k.coreSizes).getOrElse(Map.empty)
    val keys = sizes.keys.map(_.toIntOption)
    schemaVersion(k.schemaVersion, family) ++
      windowRef(k.windowId, k.windowStartYear, k.windowEndYear) ++
      policies(k.identityPolicyVersion, k.graphPolicyVersion) ++
      nonNegative(k.maxCoreness.toLong, "maxCoreness") ++
      present(k.coreSizes, "coreSizes") ++
      sizes.toVector.flatMap((key, n) => nonNegative(n, s"coreSizes.$key")) ++
      check(
        keys.forall(_.exists(x => x >= 0 && x <= k.maxCoreness)) &&
          sizes.keys.forall(key => key.toIntOption.exists(_.toString == key)),
        "coreSizes",
        ErrorCode.Invariant,
        s"keys must be canonical integers in 0..${k.maxCoreness}"
      ) ++
      check(
        k.researcherCount == 0L || sizes.get(k.maxCoreness.toString).exists(_ > 0L),
        "coreSizes",
        ErrorCode.Invariant,
        "the maxCoreness key must be present with a positive count"
      ) ++
      check(
        sizes.values.sum == k.researcherCount,
        "researcherCount",
        ErrorCode.Invariant,
        "must equal the sum of coreSizes"
      ) ++
      nested(k.algorithm, "algorithm") ++
      nested(k.provenance, "provenance")
  }
  given ReadWriter[KCoreSummary] = Codecs.validated(macroRW[KCoreSummary])
}

// ---- Temporal deltas between two windows ---------------------------------------------------------

/** Where a researcher appears in a window pair. */
enum WindowPresence(val wire: String, val description: String) extends WireEnum {
  case Both extends WindowPresence("BOTH", "Present in the previous and in the next window")
  case PrevOnly
      extends WindowPresence("PREV_ONLY", "Present only in the previous window (departure)")
  case NextOnly extends WindowPresence("NEXT_ONLY", "Present only in the next window (arrival)")
}

object WindowPresence {
  given ReadWriter[WindowPresence] = Codecs.wireEnum("WindowPresence", values)
}

/**
 * The key of an ordered window pair: `<previousWindowId>_<nextWindowId>`, for example
 * `yearly-2016_yearly-2017`. Window IDs consist of letters, digits and '-' only, so '_' cannot
 * occur inside one and the key splits unambiguously. The key is the `windowId` of an
 * [[OutputTableRef]] of a pair-scoped table ([[OutputTable.pairScoped]]) and the `pair=` path
 * segment ([[SparkOutput]]).
 */
object WindowPairKey {
  private val Separator = '_'

  /**
   * The key of a pair; both IDs well-formed and the previous window ends before the next starts.
   */
  def of(previousWindowId: String, nextWindowId: String): Either[String, String] =
    (StableIds.parseWindowId(previousWindowId), StableIds.parseWindowId(nextWindowId)) match {
      case (Some((_, _, prevEnd)), Some((_, nextStart, _))) =>
        if (prevEnd < nextStart) Right(s"$previousWindowId$Separator$nextWindowId")
        else Left(s"window $previousWindowId does not end before $nextWindowId starts")
      case (None, _) => Left(s"malformed window ID: '$previousWindowId'")
      case (_, None) => Left(s"malformed window ID: '$nextWindowId'")
    }

  /** The (previous, next) window IDs of a valid key. */
  def parse(key: String): Option[(String, String)] =
    if (key == null) None
    else
      key.split(Separator) match {
        case Array(a, b) if of(a, b).isRight => Some((a, b))
        case _ => None
      }

  def isValid(key: String): Boolean = parse(key).isDefined
}

/**
 * How ONE researcher changed between two non-overlapping windows. One record per researcher present
 * in at least one of the two windows, per ordered window pair (previous end year < next start
 * year). Both windows use `inclusionRule`, so the numbers are comparable; a pair with differing
 * rules is not emitted.
 *
 * Deltas are `next - previous` of the researcher's metrics in the two windows and exist exactly
 * when the researcher is in BOTH windows. A researcher only in one window has no delta (an arrival
 * or a departure is not a change of a metric); the window it appears in is given by `presence` and
 * the component size of that window.
 *
 * Overlaps are Jaccard overlaps |A and B| / |A or B| of researcher-ID member sets:
 * `componentOverlap` of the researcher's connected components, `communityOverlap` of the
 * researcher's communities. Communities are not tracked across windows by ID (a community ID
 * belongs to one window); the overlap of member sets is the only link, and it depends on the
 * community method. Both are present exactly when `presence` = BOTH, lie in (0, 1] (the researcher
 * is in both sets), and a component overlap is bounded by 1/(previousSize + nextSize - 1) <=
 * overlap <= min/max of the two sizes.
 *
 * @param previousWindowId
 *   the earlier window; with its years it must agree
 * @param distinctCoauthorsDelta
 *   change of distinct coauthors in the window ([[ResearcherMetrics.distinctCoauthorCount]])
 * @param averageCoauthorsPerPaperDelta
 *   change of the average number of coauthors per paper
 * @param maxCoauthorsPerPaperDelta
 *   change of the maximum number of coauthors on one paper
 * @param participationCoefficientDelta
 *   change of [[BridgeMeasure.participationCoefficient]], in [-1, 1]
 * @param crossCommunityDegreeDelta
 *   change of [[BridgeMeasure.crossCommunityDegree]]
 * @param componentSizePrevious
 *   size of the researcher's component in the previous window; present unless NEXT_ONLY
 * @param componentSizeNext
 *   size of the researcher's component in the next window; present unless PREV_ONLY
 * @param limitations
 *   at least one statement of what the delta does not show
 */
@allowUnknownKeys(false)
final case class WindowDelta(
    schemaVersion: Int,
    researcherId: String,
    previousWindowId: String,
    previousWindowStartYear: Int,
    previousWindowEndYear: Int,
    nextWindowId: String,
    nextWindowStartYear: Int,
    nextWindowEndYear: Int,
    identityPolicyVersion: String,
    graphPolicyVersion: String,
    presence: WindowPresence,
    distinctCoauthorsDelta: Option[Long],
    averageCoauthorsPerPaperDelta: Option[Double],
    maxCoauthorsPerPaperDelta: Option[Long],
    participationCoefficientDelta: Option[Double],
    crossCommunityDegreeDelta: Option[Long],
    componentSizePrevious: Option[Long],
    componentSizeNext: Option[Long],
    componentOverlap: Option[Double],
    communityOverlap: Option[Double],
    inclusionRule: String,
    limitations: Vector[String],
    provenance: Provenance
) {

  /** The key of the window pair ([[WindowPairKey]]). */
  def pairKey: Either[String, String] = WindowPairKey.of(previousWindowId, nextWindowId)
}

private[model] object TemporalSupport {
  val Tolerance = 1e-9

  /** `defined` agrees with `expected` (present exactly when expected). */
  def presentWhen(defined: Boolean, expected: Boolean, path: String, when: String): Errors =
    check(
      defined == expected,
      path,
      if (expected) ErrorCode.Missing else ErrorCode.Invariant,
      if (expected) s"is required when $when" else s"must be absent unless $when"
    )

  def optFinite(value: Option[Double], path: String): Errors =
    Option(value).flatten.toVector.flatMap(v => finite(v, path))

  def optUnit(value: Option[Double], path: String): Errors =
    Option(value).flatten.toVector.flatMap(v =>
      unit(v, path) ++ check(v > 0.0, path, ErrorCode.NumericRange, s"must be > 0, got $v")
    )

  def signedUnit(value: Option[Double], path: String): Errors =
    Option(value).flatten.toVector.flatMap(v =>
      finite(v, path) ++
        check(v >= -1.0 && v <= 1.0, path, ErrorCode.NumericRange, s"must be in [-1, 1], got $v")
    )

  def pair(
      previousWindowId: String,
      previousStart: Int,
      previousEnd: Int,
      nextWindowId: String,
      nextStart: Int,
      nextEnd: Int
  ): Errors =
    windowRef(previousWindowId, previousStart, previousEnd) ++
      windowRef(nextWindowId, nextStart, nextEnd) ++
      check(
        previousEnd < nextStart,
        "nextWindowStartYear",
        ErrorCode.TimeWindow,
        s"previous window ends in $previousEnd, which is not before the next start $nextStart"
      )
}

object WindowDelta {
  val family: SchemaFamily = SchemaFamily.WindowDeltaV

  given Validator[WindowDelta] = Validator.instance { d =>
    import TemporalSupport.*
    val both = d.presence == WindowPresence.Both
    val sizeP = Option(d.componentSizePrevious).flatten
    val sizeN = Option(d.componentSizeNext).flatten
    val overlap = Option(d.componentOverlap).flatten
    val sizes =
      for (p <- sizeP; n <- sizeN) yield (p, n)
    schemaVersion(d.schemaVersion, family) ++
      id(d.researcherId, IdKind.Researcher, "researcherId") ++
      pair(
        d.previousWindowId,
        d.previousWindowStartYear,
        d.previousWindowEndYear,
        d.nextWindowId,
        d.nextWindowStartYear,
        d.nextWindowEndYear
      ) ++
      policies(d.identityPolicyVersion, d.graphPolicyVersion) ++
      present(d.presence, "presence") ++
      (if (d.presence == null) ok
       else
         presentWhen(
           Option(d.distinctCoauthorsDelta).flatten.isDefined,
           both,
           "distinctCoauthorsDelta",
           "presence is BOTH"
         ) ++
           presentWhen(
             Option(d.averageCoauthorsPerPaperDelta).flatten.isDefined,
             both,
             "averageCoauthorsPerPaperDelta",
             "presence is BOTH"
           ) ++
           presentWhen(
             Option(d.maxCoauthorsPerPaperDelta).flatten.isDefined,
             both,
             "maxCoauthorsPerPaperDelta",
             "presence is BOTH"
           ) ++
           presentWhen(
             Option(d.participationCoefficientDelta).flatten.isDefined,
             both,
             "participationCoefficientDelta",
             "presence is BOTH"
           ) ++
           presentWhen(
             Option(d.crossCommunityDegreeDelta).flatten.isDefined,
             both,
             "crossCommunityDegreeDelta",
             "presence is BOTH"
           ) ++
           presentWhen(
             overlap.isDefined,
             both,
             "componentOverlap",
             "presence is BOTH"
           ) ++
           presentWhen(
             Option(d.communityOverlap).flatten.isDefined,
             both,
             "communityOverlap",
             "presence is BOTH"
           ) ++
           presentWhen(
             sizeP.isDefined,
             d.presence != WindowPresence.NextOnly,
             "componentSizePrevious",
             "the researcher is in the previous window"
           ) ++
           presentWhen(
             sizeN.isDefined,
             d.presence != WindowPresence.PrevOnly,
             "componentSizeNext",
             "the researcher is in the next window"
           )) ++
      present(d.distinctCoauthorsDelta, "distinctCoauthorsDelta") ++
      present(d.averageCoauthorsPerPaperDelta, "averageCoauthorsPerPaperDelta") ++
      present(d.maxCoauthorsPerPaperDelta, "maxCoauthorsPerPaperDelta") ++
      present(d.participationCoefficientDelta, "participationCoefficientDelta") ++
      present(d.crossCommunityDegreeDelta, "crossCommunityDegreeDelta") ++
      present(d.componentSizePrevious, "componentSizePrevious") ++
      present(d.componentSizeNext, "componentSizeNext") ++
      present(d.componentOverlap, "componentOverlap") ++
      present(d.communityOverlap, "communityOverlap") ++
      optFinite(d.averageCoauthorsPerPaperDelta, "averageCoauthorsPerPaperDelta") ++
      signedUnit(d.participationCoefficientDelta, "participationCoefficientDelta") ++
      sizeP.toVector.flatMap(n => positive(n, "componentSizePrevious")) ++
      sizeN.toVector.flatMap(n => positive(n, "componentSizeNext")) ++
      optUnit(d.componentOverlap, "componentOverlap") ++
      optUnit(d.communityOverlap, "communityOverlap") ++
      (sizes.zip(overlap) match {
        case Some(((p, n), o)) if p >= 1L && n >= 1L =>
          val lower = 1.0 / (p.toDouble + n.toDouble - 1.0)
          val upper = math.min(p, n).toDouble / math.max(p, n).toDouble
          check(
            o >= lower - Tolerance && o <= upper + Tolerance,
            "componentOverlap",
            ErrorCode.Invariant,
            s"must lie in [$lower, $upper] for component sizes $p and $n"
          )
        case _ => ok
      }) ++
      versionLabel(d.inclusionRule, "inclusionRule") ++
      nonEmpty(d.limitations, "limitations") ++
      nonBlankAll(d.limitations, "limitations") ++
      nested(d.provenance, "provenance")
  }
  given ReadWriter[WindowDelta] = Codecs.validated(macroRW[WindowDelta])
}

/**
 * Counts and mean deltas over all [[WindowDelta]] records of one window pair. Means are over the
 * researchers present in BOTH windows and are absent exactly when `bothCount` is 0. The mean
 * overlaps are means of the per-researcher Jaccard overlaps.
 */
@allowUnknownKeys(false)
final case class WindowPairSummary(
    schemaVersion: Int,
    previousWindowId: String,
    previousWindowStartYear: Int,
    previousWindowEndYear: Int,
    nextWindowId: String,
    nextWindowStartYear: Int,
    nextWindowEndYear: Int,
    identityPolicyVersion: String,
    graphPolicyVersion: String,
    bothCount: Long,
    prevOnlyCount: Long,
    nextOnlyCount: Long,
    meanDistinctCoauthorsDelta: Option[Double],
    meanAverageCoauthorsPerPaperDelta: Option[Double],
    meanMaxCoauthorsPerPaperDelta: Option[Double],
    meanParticipationCoefficientDelta: Option[Double],
    meanCrossCommunityDegreeDelta: Option[Double],
    meanComponentOverlap: Option[Double],
    meanCommunityOverlap: Option[Double],
    inclusionRule: String,
    limitations: Vector[String],
    provenance: Provenance
) {
  def pairKey: Either[String, String] = WindowPairKey.of(previousWindowId, nextWindowId)
}

object WindowPairSummary {
  val family: SchemaFamily = SchemaFamily.WindowPairSummaryV

  given Validator[WindowPairSummary] = Validator.instance { s =>
    import TemporalSupport.*
    val hasBoth = s.bothCount > 0L
    val means = Vector(
      "meanDistinctCoauthorsDelta" -> s.meanDistinctCoauthorsDelta,
      "meanAverageCoauthorsPerPaperDelta" -> s.meanAverageCoauthorsPerPaperDelta,
      "meanMaxCoauthorsPerPaperDelta" -> s.meanMaxCoauthorsPerPaperDelta,
      "meanParticipationCoefficientDelta" -> s.meanParticipationCoefficientDelta,
      "meanCrossCommunityDegreeDelta" -> s.meanCrossCommunityDegreeDelta,
      "meanComponentOverlap" -> s.meanComponentOverlap,
      "meanCommunityOverlap" -> s.meanCommunityOverlap
    )
    schemaVersion(s.schemaVersion, family) ++
      pair(
        s.previousWindowId,
        s.previousWindowStartYear,
        s.previousWindowEndYear,
        s.nextWindowId,
        s.nextWindowStartYear,
        s.nextWindowEndYear
      ) ++
      policies(s.identityPolicyVersion, s.graphPolicyVersion) ++
      nonNegative(s.bothCount, "bothCount") ++
      nonNegative(s.prevOnlyCount, "prevOnlyCount") ++
      nonNegative(s.nextOnlyCount, "nextOnlyCount") ++
      means.flatMap((name, v) =>
        present(v, name) ++
          (if (v == null) ok else presentWhen(v.isDefined, hasBoth, name, "bothCount > 0"))
      ) ++
      optFinite(s.meanDistinctCoauthorsDelta, "meanDistinctCoauthorsDelta") ++
      optFinite(s.meanAverageCoauthorsPerPaperDelta, "meanAverageCoauthorsPerPaperDelta") ++
      optFinite(s.meanMaxCoauthorsPerPaperDelta, "meanMaxCoauthorsPerPaperDelta") ++
      optFinite(s.meanCrossCommunityDegreeDelta, "meanCrossCommunityDegreeDelta") ++
      signedUnit(s.meanParticipationCoefficientDelta, "meanParticipationCoefficientDelta") ++
      optUnit(s.meanComponentOverlap, "meanComponentOverlap") ++
      optUnit(s.meanCommunityOverlap, "meanCommunityOverlap") ++
      versionLabel(s.inclusionRule, "inclusionRule") ++
      nonEmpty(s.limitations, "limitations") ++
      nonBlankAll(s.limitations, "limitations") ++
      nested(s.provenance, "provenance")
  }
  given ReadWriter[WindowPairSummary] = Codecs.validated(macroRW[WindowPairSummary])
}

// ---- Paths ---------------------------------------------------------------------------------------

/** Result of a bounded shortest-path search for one researcher pair. */
enum PathStatus(val wire: String, val description: String) extends WireEnum {
  case Found extends PathStatus("FOUND", "A shortest path of at most maxHops edges was found")
  case NoPathWithinBound
      extends PathStatus(
        "NO_PATH_WITHIN_BOUND",
        "No path of at most maxHops edges exists; a longer path may exist"
      )
  case DifferentComponents
      extends PathStatus("DIFFERENT_COMPONENTS", "The researchers are in different components")
}

object PathStatus {
  given ReadWriter[PathStatus] = Codecs.wireEnum("PathStatus", values)
}

/**
 * One edge step of a path, with the evidence of the tie.
 *
 * @param coauthorEdgeId
 *   the COAUTHORED_WITH edge used (`cae:...`)
 * @param workIds
 *   representative joint works of that edge, distinct, sorted, at least one
 */
@allowUnknownKeys(false)
final case class PathHop(
    fromId: String,
    toId: String,
    coauthorEdgeId: String,
    jointPublicationCount: Long,
    workIds: Vector[String]
)

object PathHop {
  given Validator[PathHop] = Validator.instance { h =>
    id(h.fromId, IdKind.Researcher, "fromId") ++
      id(h.toId, IdKind.Researcher, "toId") ++
      check(h.fromId != h.toId, "toId", ErrorCode.PairOrder, "a hop connects two researchers") ++
      id(h.coauthorEdgeId, IdKind.CoauthorEdge, "coauthorEdgeId") ++
      positive(h.jointPublicationCount, "jointPublicationCount") ++
      nonEmpty(h.workIds, "workIds") ++
      ids(h.workIds, IdKind.Work, "workIds") ++
      sortedDistinct(h.workIds, "workIds") ++
      check(
        h.workIds == null || h.workIds.size.toLong <= h.jointPublicationCount,
        "workIds",
        ErrorCode.Invariant,
        "cannot list more works than jointPublicationCount"
      )
  }
  given ReadWriter[PathHop] = Codecs.validated(macroRW[PathHop])
}

/**
 * Bounded path evidence between two researchers in one window, materialized for benchmark queries.
 * The pair is canonical (`researcherA` sorts before `researcherB`) and `nodeIds` run from A to B.
 * Found paths are shortest within the search, with ties broken as stated in `algorithm.parameters`
 * (`tieBreak`); the status never claims "no path" beyond `maxHops`.
 *
 * @param pathId
 *   `StableIds.pathId(windowId, graphPolicyVersion, pair, maxHops)`
 * @param hopCount
 *   edges on the path; present exactly when status is FOUND, and <= maxHops
 * @param nodeIds
 *   researcher IDs, hopCount + 1 distinct IDs from A to B when FOUND, else empty
 * @param hops
 *   one entry per edge, consecutive with `nodeIds`; empty unless FOUND
 * @param pathHash
 *   `StableIds.pathHash(nodeIds)` when FOUND
 */
@allowUnknownKeys(false)
final case class PathEvidence(
    schemaVersion: Int,
    pathId: String,
    researcherA: String,
    researcherB: String,
    windowId: String,
    windowStartYear: Int,
    windowEndYear: Int,
    identityPolicyVersion: String,
    graphPolicyVersion: String,
    status: PathStatus,
    maxHops: Int,
    hopCount: Option[Int],
    nodeIds: Vector[String],
    hops: Vector[PathHop],
    pathHash: Option[String],
    algorithm: AlgorithmSpec,
    provenance: Provenance
)

object PathEvidence {
  val family: SchemaFamily = SchemaFamily.PathEvidenceV

  given Validator[PathEvidence] = Validator.instance { p =>
    val nodes = Option(p.nodeIds).getOrElse(Vector.empty)
    val hopList = Option(p.hops).getOrElse(Vector.empty)
    val hopCount = Option(p.hopCount).flatten
    val found = p.status == PathStatus.Found
    val base = schemaVersion(p.schemaVersion, family) ++
      id(p.researcherA, IdKind.Researcher, "researcherA") ++
      id(p.researcherB, IdKind.Researcher, "researcherB") ++
      pairOrder(p.researcherA, p.researcherB, "researcherB") ++
      windowRef(p.windowId, p.windowStartYear, p.windowEndYear) ++
      policies(p.identityPolicyVersion, p.graphPolicyVersion) ++
      present(p.status, "status") ++
      check(p.maxHops >= 1, "maxHops", ErrorCode.NumericRange, s"must be >= 1, got ${p.maxHops}") ++
      present(p.hopCount, "hopCount") ++
      ids(p.nodeIds, IdKind.Researcher, "nodeIds") ++
      eachNested(p.hops, "hops") ++
      optId(p.pathHash, IdKind.ContentHash, "pathHash") ++
      nested(p.algorithm, "algorithm") ++
      (if (p.status == null) ok
       else if (found)
         check(
           hopCount.exists(h => h >= 1 && h <= p.maxHops) &&
             nodes.size == hopCount.getOrElse(0) + 1 && hopList.size == hopCount.getOrElse(0),
           "hopCount",
           ErrorCode.Invariant,
           "FOUND needs 1 <= hopCount <= maxHops, hopCount + 1 nodes and hopCount hops"
         ) ++
           check(
             nodes.distinct.size == nodes.size,
             "nodeIds",
             ErrorCode.Invariant,
             "a shortest path visits each researcher once"
           ) ++
           check(
             nodes.headOption.contains(p.researcherA) && nodes.lastOption.contains(p.researcherB),
             "nodeIds",
             ErrorCode.Invariant,
             "must run from researcherA to researcherB"
           ) ++
           check(
             hopList.zipWithIndex.forall((h, i) =>
               i + 1 < nodes.size && h.fromId == nodes(i) && h.toId == nodes(i + 1)
             ),
             "hops",
             ErrorCode.Invariant,
             "hop i must connect nodeIds(i) to nodeIds(i+1)"
           ) ++
           check(
             Option(p.pathHash).flatten.contains(StableIds.pathHash(nodes)),
             "pathHash",
             ErrorCode.IdMismatch,
             "must equal StableIds.pathHash(nodeIds)"
           )
       else
         check(
           hopCount.isEmpty && nodes.isEmpty && hopList.isEmpty &&
             Option(p.pathHash).flatten.isEmpty,
           "status",
           ErrorCode.Invariant,
           s"${p.status.wire} must have no hopCount, nodeIds, hops or pathHash"
         )) ++
      id(p.pathId, IdKind.Path, "pathId") ++
      nested(p.provenance, "provenance")
    if (base.nonEmpty) base
    else
      derived(
        p.pathId,
        CanonicalPair
          .ordered(p.researcherA, p.researcherB)
          .flatMap(c => StableIds.pathId(p.windowId, p.graphPolicyVersion, c, p.maxHops)),
        "pathId"
      )
  }
  given ReadWriter[PathEvidence] = Codecs.validated(macroRW[PathEvidence])
}

/**
 * Sampled path-length statistics of one component in one window. Never computed from all-pairs
 * shortest paths: the sampling scheme and seed are in `algorithm`.
 *
 * @param sampledSources
 *   BFS sources sampled in the component (>= 1, <= componentSize)
 * @param sampledPairs
 *   (source, target) pairs with a finite distance that entered the statistics (>= 1)
 * @param averagePathLength
 *   mean hop distance over the sampled pairs (>= 1)
 * @param effectiveDiameter
 *   the `percentile` quantile of the sampled distances (>= 1)
 * @param maxObservedDistance
 *   largest sampled distance, a lower bound of the true diameter
 */
@allowUnknownKeys(false)
final case class PathLengthEstimate(
    schemaVersion: Int,
    componentId: String,
    windowId: String,
    windowStartYear: Int,
    windowEndYear: Int,
    identityPolicyVersion: String,
    graphPolicyVersion: String,
    componentSize: Long,
    sampledSources: Long,
    sampledPairs: Long,
    averagePathLength: Double,
    effectiveDiameter: Double,
    percentile: Double,
    maxObservedDistance: Int,
    algorithm: AlgorithmSpec,
    provenance: Provenance
)

object PathLengthEstimate {
  val family: SchemaFamily = SchemaFamily.PathLengthEstimateV

  given Validator[PathLengthEstimate] = Validator.instance { e =>
    schemaVersion(e.schemaVersion, family) ++
      id(e.componentId, IdKind.Component, "componentId") ++
      windowRef(e.windowId, e.windowStartYear, e.windowEndYear) ++
      policies(e.identityPolicyVersion, e.graphPolicyVersion) ++
      check(
        e.componentSize >= 2L,
        "componentSize",
        ErrorCode.NumericRange,
        "a component needs 2 researchers to have path lengths"
      ) ++
      check(
        e.sampledSources >= 1L && e.sampledSources <= e.componentSize,
        "sampledSources",
        ErrorCode.Invariant,
        "between 1 and componentSize"
      ) ++
      positive(e.sampledPairs, "sampledPairs") ++
      finite(e.averagePathLength, "averagePathLength") ++
      finite(e.effectiveDiameter, "effectiveDiameter") ++
      check(
        e.percentile > 0.0 && e.percentile <= 1.0,
        "percentile",
        ErrorCode.NumericRange,
        s"must be in (0, 1], got ${e.percentile}"
      ) ++
      check(
        e.maxObservedDistance >= 1 && e.averagePathLength >= 1.0 &&
          e.averagePathLength <= e.maxObservedDistance.toDouble &&
          e.effectiveDiameter >= 1.0 && e.effectiveDiameter <= e.maxObservedDistance.toDouble,
        "averagePathLength",
        ErrorCode.Invariant,
        "path lengths are in [1, maxObservedDistance]"
      ) ++
      nested(e.algorithm, "algorithm") ++
      nested(e.provenance, "provenance")
  }
  given ReadWriter[PathLengthEstimate] = Codecs.validated(macroRW[PathLengthEstimate])
}

// ---- Semantic summaries --------------------------------------------------------------------------

/** What a semantic summary describes. Determines the shape of `subjectId`. */
enum SummaryKind(val wire: String, val description: String) extends WireEnum {
  case ResearcherProfile
      extends SummaryKind(
        "RESEARCHER_PROFILE",
        "A researcher in one window; subject: researcher ID"
      )
  case Community
      extends SummaryKind("COMMUNITY", "A community in one window; subject: community ID")
  case CollaborationPath
      extends SummaryKind("COLLABORATION_PATH", "A bounded path in one window; subject: path ID")
  case Work extends SummaryKind("WORK", "A selected paper; subject: work ID")
  case Topic extends SummaryKind("TOPIC", "A selected topic; subject: topic ID")

  /** True for kinds that describe a graph state and so need a window. */
  def windowed: Boolean = this match {
    case ResearcherProfile | Community | CollaborationPath => true
    case Work | Topic => false
  }
}

object SummaryKind {
  given ReadWriter[SummaryKind] = Codecs.wireEnum("SummaryKind", values)
}

/**
 * Text prepared for later embedding (S08). It is generated only from computed data and source
 * records: every number in `text` is also a fact in `facts`, and every record it draws on is in
 * `sourceRecordIds`, so a verifier can regenerate or check it. The text hash and the document ID
 * are recomputed on validation.
 *
 * @param summaryId
 *   `prf:` (researcher and community profiles) or `chk:` (the other kinds) document ID from
 *   `StableIds.profileId` / `chunkId` with entityId = subjectId, sourceVersion =
 *   `<graphPolicyVersion>` or `<graphPolicyVersion>/<windowId>`, documentType = kind.wire, no
 *   ordinal and textHash = `textHash`
 * @param window
 *   required exactly for the kinds with `windowed`
 * @param facts
 *   name to rendered value of every computed value used in the text; at least one
 * @param sourceRecordIds
 *   IDs of the computed and source records used (researchers, works, `cae:` edges, `cc:`, `cm:`,
 *   `pth:`), distinct, sorted, at least one
 */
@allowUnknownKeys(false)
final case class SemanticSummary(
    schemaVersion: Int,
    summaryId: String,
    kind: SummaryKind,
    subjectId: String,
    window: Option[TimeWindow],
    identityPolicyVersion: String,
    graphPolicyVersion: String,
    text: String,
    textHash: String,
    facts: Map[String, String],
    sourceRecordIds: Vector[String],
    generatorVersion: String,
    provenance: Provenance
)

object SemanticSummary {
  val family: SchemaFamily = SchemaFamily.SemanticSummaryV

  private def subjectKind(k: SummaryKind): Vector[IdKind] = k match {
    case SummaryKind.ResearcherProfile => Vector(IdKind.Researcher)
    case SummaryKind.Community => Vector(IdKind.Community)
    case SummaryKind.CollaborationPath => Vector(IdKind.Path)
    case SummaryKind.Work => Vector(IdKind.Work)
    case SummaryKind.Topic => Vector(IdKind.Topic)
  }

  /** The document ID of a summary, as defined on [[SemanticSummary.summaryId]]. */
  def documentId(
      kind: SummaryKind,
      subjectId: String,
      window: Option[TimeWindow],
      graphPolicyVersion: String,
      textHash: String
  ): Either[String, String] = {
    val windowPart = window.map(w => w.windowId).fold[Either[String, String]](Right(""))(identity)
    windowPart.flatMap { wid =>
      val sourceVersion = if (wid.isEmpty) graphPolicyVersion else s"$graphPolicyVersion/$wid"
      kind match {
        case SummaryKind.ResearcherProfile | SummaryKind.Community =>
          StableIds.profileId(subjectId, sourceVersion, kind.wire, None, textHash)
        case _ => StableIds.chunkId(subjectId, sourceVersion, kind.wire, None, textHash)
      }
    }
  }

  given Validator[SemanticSummary] = Validator.instance { s =>
    val win = Option(s.window).flatten
    val base = schemaVersion(s.schemaVersion, family) ++
      present(s.kind, "kind") ++
      (if (s.kind == null) ok
       else
         anyId(s.subjectId, subjectKind(s.kind), "subjectId") ++
           check(
             s.kind.windowed == win.isDefined,
             "window",
             ErrorCode.Invariant,
             s"${s.kind.wire} ${if (s.kind.windowed) "requires" else "must not have"} a window"
           )) ++
      present(s.window, "window") ++
      optNested(s.window, "window") ++
      policies(s.identityPolicyVersion, s.graphPolicyVersion) ++
      nonBlank(s.text, "text") ++
      id(s.textHash, IdKind.ContentHash, "textHash") ++
      (if (s.text != null) derived(s.textHash, Right(StableIds.textHash(s.text)), "textHash")
       else ok) ++
      stringMap(s.facts, "facts") ++
      check(
        s.facts == null || s.facts.nonEmpty,
        "facts",
        ErrorCode.Missing,
        "a summary must list the computed facts it states"
      ) ++
      nonEmpty(s.sourceRecordIds, "sourceRecordIds") ++
      nonBlankAll(s.sourceRecordIds, "sourceRecordIds") ++
      sortedDistinct(s.sourceRecordIds, "sourceRecordIds") ++
      versionLabel(s.generatorVersion, "generatorVersion") ++
      anyId(s.summaryId, Seq(IdKind.Profile, IdKind.Chunk), "summaryId") ++
      nested(s.provenance, "provenance")
    if (base.nonEmpty) base
    else
      derived(
        s.summaryId,
        documentId(s.kind, s.subjectId, win, s.graphPolicyVersion, s.textHash),
        "summaryId"
      )
  }
  given ReadWriter[SemanticSummary] = Codecs.validated(macroRW[SemanticSummary])

  /** Computes `textHash` and `summaryId`, sorts the source IDs, validates. */
  def create(
      kind: SummaryKind,
      subjectId: String,
      window: Option[TimeWindow],
      identityPolicyVersion: String,
      graphPolicyVersion: String,
      text: String,
      facts: Map[String, String],
      sourceRecordIds: Vector[String],
      generatorVersion: String,
      provenance: Provenance
  ): Validated[SemanticSummary] = {
    val hash = StableIds.textHash(Option(text).getOrElse(""))
    withId(documentId(kind, subjectId, window, graphPolicyVersion, hash), "summaryId") { sid =>
      SemanticSummary(
        family.current,
        sid,
        kind,
        subjectId,
        window,
        identityPolicyVersion,
        graphPolicyVersion,
        text,
        hash,
        facts,
        sourceRecordIds.distinct.sorted(using Utf8Order.ordering),
        generatorVersion,
        provenance
      )
    }
  }
}

// ---- Spark run manifest --------------------------------------------------------------------------

/** Outcome of a Spark analytics run that wrote its outputs. */
enum SparkRunStatus(val wire: String, val description: String) extends WireEnum {
  case Completed extends SparkRunStatus("COMPLETED", "All invariants held")
  case CompletedWithInvariantFailures
      extends SparkRunStatus(
        "COMPLETED_WITH_INVARIANT_FAILURES",
        "Outputs were written; at least one invariant failed and is listed"
      )
}

object SparkRunStatus {
  given ReadWriter[SparkRunStatus] = Codecs.wireEnum("SparkRunStatus", values)
}

/**
 * One input a Spark run consumed.
 *
 * @param name
 *   logical input, for example `pair-candidate`, `cluster-assignment`, `match-decision`
 * @param uri
 *   location (no credentials, no query string)
 * @param producerRunId
 *   the run that produced the input
 * @param identityPolicyVersion
 *   the identity policy of the input, when it has one; must equal the run's
 */
@allowUnknownKeys(false)
final case class AnalyticsInput(
    name: String,
    uri: String,
    snapshot: SnapshotRef,
    producerRunId: String,
    recordCount: Long,
    identityPolicyVersion: Option[String]
)

object AnalyticsInput {
  given Validator[AnalyticsInput] = Validator.instance { i =>
    matches(i.name, "[a-z][a-z0-9]*(-[a-z0-9]+)*".r, "input name", "name") ++
      LoadSupport.uri(i.uri, "uri") ++
      nested(i.snapshot, "snapshot") ++
      id(i.producerRunId, IdKind.Run, "producerRunId") ++
      nonNegative(i.recordCount, "recordCount") ++
      optVersionLabel(i.identityPolicyVersion, "identityPolicyVersion")
  }
  given ReadWriter[AnalyticsInput] = Codecs.validated(macroRW[AnalyticsInput])
}

/**
 * One violated invariant of a run.
 *
 * @param invariant
 *   upper-snake name, for example `AUTHORSHIP_POINTS_TO_MISSING_RESEARCHER`
 * @param count
 *   violating records (>= 1)
 * @param examples
 *   at most 20 example IDs
 */
@allowUnknownKeys(false)
final case class InvariantFailure(
    invariant: String,
    description: String,
    count: Long,
    examples: Vector[String]
)

object InvariantFailure {
  val MaxExamples = 20

  given Validator[InvariantFailure] = Validator.instance { f =>
    upperSnake(f.invariant, "invariant name", "invariant") ++
      nonBlank(f.description, "description") ++
      positive(f.count, "count") ++
      nonBlankAll(f.examples, "examples") ++
      check(
        f.examples == null || f.examples.size <= MaxExamples,
        "examples",
        ErrorCode.Invariant,
        s"at most $MaxExamples examples"
      )
  }
  given ReadWriter[InvariantFailure] = Codecs.validated(macroRW[InvariantFailure])
}

/**
 * Manifest of one Spark analytics run: what it ran on, and what it did.
 *
 * reproducibilityKey = `sha256:` + H("scholarchain/spark-run/v1", codeVersion, configDigest,
 * identityPolicyVersion, graphPolicyVersion, seed, list(sorted windowIds), list(for each input
 * sorted by name: name, datasetId, datasetVersion, producerRunId)). The run ID and record counts
 * are excluded.
 *
 * What the key does and does not guarantee. The key is a faithful hash of exactly those values, and
 * of nothing else; `codeVersion` enters it as whatever string the caller passed. So equal keys mean
 * equal INPUTS TO THE KEY, not equal code, and therefore not necessarily equal outputs; and
 * different keys may still be the same code under two labels. The key cannot be read as a promise
 * that two runs produced the same result.
 *
 * The key is only as meaningful as `codeVersion` is: its own contract is `nonBlank` and nothing
 * more (see the validator), so a label that does not identify the code - a dirty-working-tree
 * label, a branch name, a release channel - leaves the key unable to distinguish runs whose code
 * differed. A commit SHA of a clean tree, or a content digest of the built artifact, is what makes
 * the key meaningful. Determinism is a further and separate condition: algorithms with
 * `deterministic = false` may differ between two runs that agree on every key input.
 *
 * @param counts
 *   named non-negative counters, keys upper-snake (for example `COAUTHOR_EDGES`)
 * @param invariantFailures
 *   empty exactly when status is COMPLETED
 * @param seed
 *   the run's master seed; algorithm seeds derive from it
 * @param codeVersion
 *   the caller's label for the code that ran; validated as non-blank only. A commit SHA or an
 *   artifact digest makes [[SparkRunManifest.reproducibilityKey]] meaningful; any other label
 *   weakens it, as described above.
 */
@allowUnknownKeys(false)
final case class SparkRunManifest(
    schemaVersion: Int,
    runId: String,
    codeVersion: String,
    configDigest: String,
    reproducibilityKey: String,
    identityPolicyVersion: String,
    graphPolicyVersion: String,
    inputs: Vector[AnalyticsInput],
    windows: Vector[TimeWindow],
    seed: Long,
    algorithms: Vector[AlgorithmSpec],
    counts: Map[String, Long],
    invariantFailures: Vector[InvariantFailure],
    status: SparkRunStatus,
    outputs: Vector[OutputTableRef],
    provenance: Provenance
)

object SparkRunManifest {
  val family: SchemaFamily = SchemaFamily.SparkRunManifestV

  def computeReproducibilityKey(
      codeVersion: String,
      configDigest: String,
      identityPolicyVersion: String,
      graphPolicyVersion: String,
      seed: Long,
      windowIds: Seq[String],
      inputs: Seq[AnalyticsInput]
  ): String = {
    val wins = windowIds.distinct.sorted(using Utf8Order.ordering)
    val ins = inputs.sortBy(_.name)(using Utf8Order.ordering)
    val fields = Seq(codeVersion, configDigest, identityPolicyVersion, graphPolicyVersion) ++
      Seq(seed.toString, wins.size.toString) ++ wins ++ Seq(ins.size.toString) ++
      ins.flatMap(i =>
        Seq(i.name, i.snapshot.datasetId, i.snapshot.datasetVersion, i.producerRunId)
      )
    "sha256:" + StableIds.hashFields(StableIds.Tags.SparkRun, fields*)
  }

  given Validator[SparkRunManifest] = Validator.instance { m =>
    val windowIds = Option(m.windows).getOrElse(Vector.empty).flatMap(_.windowId.toOption)
    val inputList = Option(m.inputs).getOrElse(Vector.empty)
    val failures = Option(m.invariantFailures).getOrElse(Vector.empty)
    val base = schemaVersion(m.schemaVersion, family) ++
      id(m.runId, IdKind.Run, "runId") ++
      nonBlank(m.codeVersion, "codeVersion") ++
      id(m.configDigest, IdKind.ContentHash, "configDigest") ++
      id(m.reproducibilityKey, IdKind.ContentHash, "reproducibilityKey") ++
      policies(m.identityPolicyVersion, m.graphPolicyVersion) ++
      nonEmpty(m.inputs, "inputs") ++
      eachNested(m.inputs, "inputs") ++
      distinct(inputList.map(_.name), "inputs") ++
      check(
        inputList.forall(i =>
          Option(i.identityPolicyVersion).flatten.forall(_ == m.identityPolicyVersion)
        ),
        "inputs",
        ErrorCode.Invariant,
        "an input produced under another identity policy cannot be mixed into this run"
      ) ++
      nonEmpty(m.windows, "windows") ++
      eachNested(m.windows, "windows") ++
      distinct(windowIds, "windows") ++
      eachNested(m.algorithms, "algorithms") ++
      present(m.counts, "counts") ++
      Option(m.counts).toVector
        .flatMap(_.toVector)
        .flatMap((k, v) =>
          upperSnake(k, "counter name", s"counts.$k") ++ nonNegative(v, s"counts.$k")
        ) ++
      eachNested(m.invariantFailures, "invariantFailures") ++
      distinct(failures.map(_.invariant), "invariantFailures") ++
      present(m.status, "status") ++
      check(
        m.status == null || (m.status == SparkRunStatus.Completed) == failures.isEmpty,
        "status",
        ErrorCode.Invariant,
        "COMPLETED exactly when there are no invariant failures"
      ) ++
      nonEmpty(m.outputs, "outputs") ++
      eachNested(m.outputs, "outputs") ++
      nested(m.provenance, "provenance") ++
      check(
        m.provenance == null || m.provenance.pipelineRunId == m.runId,
        "provenance.pipelineRunId",
        ErrorCode.Invariant,
        "must equal runId"
      )
    if (base.nonEmpty) base
    else
      derived(
        m.reproducibilityKey,
        Right(
          computeReproducibilityKey(
            m.codeVersion,
            m.configDigest,
            m.identityPolicyVersion,
            m.graphPolicyVersion,
            m.seed,
            windowIds,
            inputList
          )
        ),
        "reproducibilityKey"
      )
  }
  given ReadWriter[SparkRunManifest] = Codecs.validated(macroRW[SparkRunManifest])

  /** Computes the reproducibility key and validates. */
  def create(
      runId: String,
      codeVersion: String,
      configDigest: String,
      identityPolicyVersion: String,
      graphPolicyVersion: String,
      inputs: Vector[AnalyticsInput],
      windows: Vector[TimeWindow],
      seed: Long,
      algorithms: Vector[AlgorithmSpec],
      counts: Map[String, Long],
      invariantFailures: Vector[InvariantFailure],
      outputs: Vector[OutputTableRef],
      provenance: Provenance
  ): Validated[SparkRunManifest] = {
    val key =
      try
        computeReproducibilityKey(
          codeVersion,
          configDigest,
          identityPolicyVersion,
          graphPolicyVersion,
          seed,
          windows.flatMap(_.windowId.toOption),
          inputs
        )
      catch { case _: NullPointerException => "" }
    Validation.validate(
      SparkRunManifest(
        family.current,
        runId,
        codeVersion,
        configDigest,
        key,
        identityPolicyVersion,
        graphPolicyVersion,
        inputs,
        windows,
        seed,
        algorithms,
        counts,
        invariantFailures,
        if (invariantFailures.isEmpty) SparkRunStatus.Completed
        else SparkRunStatus.CompletedWithInvariantFailures,
        outputs,
        provenance
      )
    )
  }
}
