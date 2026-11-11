package scholarchain.storage.neptune

import scholarchain.core.ids.StableIds
import scholarchain.core.json.Utf8Order
import scholarchain.core.model.{
  EdgeType,
  GraphEdge,
  GraphNode,
  LoadRejection,
  LoadRejectionReason,
  NodeType,
  Provenance,
  SafeText
}

/**
 * The property-graph shape ScholarChain stores, and the checks a graph element must pass before any
 * adapter writes it.
 *
 * WHAT THIS FILE FIXES.
 *   - The node labels and edge types that may be written: exactly the closed core enums
 *     [[NodeType]] and [[EdgeType]]. Nothing else can become a label, so the label that an
 *     openCypher statement interpolates is never caller-supplied text ([[NeptuneStatements]]).
 *   - The reserved property names the adapter owns, kept apart from a record's own `properties`
 *     map, which is stored under the [[PropertyPrefix]].
 *   - The CONTENT HASH that decides UNCHANGED against CONFLICT. It is computed over the stored
 *     content and the SOURCE identity of the element, and deliberately NOT over
 *     `provenance.pipelineRunId` or `provenance.codeVersion`: the same node exported by a later
 *     Spark run is the same node, so re-loading it is UNCHANGED rather than a conflict. A changed
 *     label, property, endpoint or supporting record does change the hash, and that is a CONFLICT a
 *     human decides about.
 *   - The COAUTHORED_WITH evidence rule the Phase 7 gate names: a coauthor edge that cannot be
 *     traced to supporting works is refused, never loaded.
 */
object NeptuneGraphModel {

  /** Prefix of a record's own `properties` entries, so they cannot shadow a reserved name. */
  val PropertyPrefix = "p_"

  /** Reserved properties of every stored node. */
  val NodeIdProperty = "nodeId"
  val NodeLabelProperty = "nodeLabel"

  /** Reserved properties of every stored edge. */
  val EdgeIdProperty = "edgeId"
  val EdgeTypeProperty = "edgeType"

  /** Reserved properties of every stored element. */
  val ContentHashProperty = "contentHash"
  val PolicyVersionProperty = "policyVersion"
  val LoadRunIdProperty = "loadRunId"
  val SourceRunIdProperty = "sourceRunId"
  val TransformationIdProperty = "transformationId"
  val ProvenanceDepthProperty = "provenanceDepth"
  val SourceRecordIdsProperty = "sourceRecordIds"

  /** Reserved properties of an edge that carries evidence. */
  val SupportingRecordIdsProperty = "supportingRecordIds"
  val EvidencePointerProperty = "evidencePointer"

  /** The window of a windowed edge, as the coauthor-edge gate requires it. */
  val WindowStartYearProperty = "windowStartYear"
  val WindowEndYearProperty = "windowEndYear"
  val WindowIdProperty = "windowId"

  /** Every name this adapter owns. A record property is prefixed, so the sets never intersect. */
  val ReservedProperties: Vector[String] = Vector(
    NodeIdProperty,
    NodeLabelProperty,
    EdgeIdProperty,
    EdgeTypeProperty,
    ContentHashProperty,
    PolicyVersionProperty,
    LoadRunIdProperty,
    SourceRunIdProperty,
    TransformationIdProperty,
    ProvenanceDepthProperty,
    SourceRecordIdsProperty,
    SupportingRecordIdsProperty,
    EvidencePointerProperty,
    WindowStartYearProperty,
    WindowEndYearProperty,
    WindowIdProperty
  )

  /**
   * The ANALYTIC PROJECTION the Phase 9 runtime read queries match (the last eight
   * [[scholarchain.core.ports.GraphQueryName]] cases). One node per declared result row of
   * [[scholarchain.core.ports.GraphQueries]], whose properties are exactly that row's declared
   * column names, so a statement returns `n.<column> AS <column>` and nothing is renamed.
   *
   * WHERE THE ROWS COME FROM. The Phase 6 Spark export tables, row for row, with no recomputation:
   * RESEARCHER_METRICS (one [[MetricValueLabel]] node per researcher, window and rankable metric,
   * and one [[ResearcherComponentLabel]] node per researcher and window, joined to COMPONENTS by
   * `componentId`), COMMUNITY_MEMBERSHIPS, COMMUNITY_SUMMARIES, CROSS_COMMUNITY_EDGES (one
   * [[CommunityTieLabel]] node per side of each community pair), BRIDGE_MEASURES (one
   * [[BridgeMeasureValueLabel]] node per researcher, window and measure that has a value),
   * COMPONENT_SUMMARIES and TEMPORAL_DELTAS. The in-memory realisation of the same mapping is
   * [[scholarchain.storage.runtime.AnalyticsReadModel]].
   *
   * NOT LOADED YET. No loader writes these labels, and the upsert path cannot: its labels are the
   * closed core [[NodeType]] values ([[isKnownNodeLabel]]), which these are not. Projecting the
   * export into Neptune is a scheduled item. Until it exists the statements below are exercised
   * against the local fake only, and their text is UNVERIFIED against a real Neptune.
   */
  object RuntimeProjection {
    val MetricValueLabel = "ResearcherMetricValue"
    val CommunityMemberLabel = "CommunityMember"
    val CommunitySummaryLabel = "CommunitySummary"
    val CommunityTieLabel = "CommunityTie"
    val BridgeMeasureValueLabel = "BridgeMeasureValue"
    val ResearcherComponentLabel = "ResearcherComponent"
    val ComponentSummaryLabel = "ComponentSummary"
    val WindowDeltaLabel = "WindowDelta"

    val labels: Vector[String] = Vector(
      MetricValueLabel,
      CommunityMemberLabel,
      CommunitySummaryLabel,
      CommunityTieLabel,
      BridgeMeasureValueLabel,
      ResearcherComponentLabel,
      ComponentSummaryLabel,
      WindowDeltaLabel
    )
  }

  /** The value every coauthor edge must carry so its supporting works can be read back. */
  val RequiredCoauthorProperties: Vector[String] = GraphEdge.CoauthorProperties

  /** The label of a node, which is always a closed core enum value. */
  def labelOf(node: GraphNode): String = node.nodeType.wire

  /** The relationship type of an edge, which is always a closed core enum value. */
  def typeOf(edge: GraphEdge): String = edge.edgeType.wire

  /** True for a label this adapter may interpolate into a statement. */
  def isKnownNodeLabel(label: String): Boolean = NodeType.values.exists(_.wire == label)

  /** True for a relationship type this adapter may interpolate into a statement. */
  def isKnownEdgeType(label: String): Boolean = EdgeType.values.exists(_.wire == label)

  /** The source-identity fields of a provenance: the parts that are not run specific. */
  private def sourceIdentity(provenance: Provenance): Vector[String] =
    if (provenance == null) Vector("")
    else
      Option(provenance.sources)
        .getOrElse(Vector.empty)
        .filter(_ != null)
        .map(s => s"${s.source.wire}|${s.datasetId}|${s.datasetVersion}|${s.recordId}")
        .sorted(using Utf8Order.ordering) ++
        Vector(provenance.transformationId, provenance.transformationVersion)

  private def propertyFields(properties: Map[String, String]): Vector[String] =
    Option(properties)
      .getOrElse(Map.empty)
      .toVector
      .sortBy(_._1)(using Utf8Order.ordering)
      .flatMap((k, v) => Vector(k, String.valueOf(v)))

  /**
   * `sha256:` + a hash over the stored content of one node: its identifier, label, display label,
   * every property, the policy version and the SOURCE identity of its provenance. The producing run
   * is excluded on purpose, so a later run that exports the same node reloads it as UNCHANGED.
   */
  def contentHashOf(node: GraphNode): String =
    "sha256:" + StableIds.hashFields(
      "scholarchain/storage/neptune-node/v1",
      (Vector(node.nodeId, node.nodeType.wire, node.label) ++
        propertyFields(node.properties) ++ sourceIdentity(node.provenance))*
    )

  /**
   * `sha256:` + a hash over the stored content of one edge: its identifier, type, endpoints, policy
   * version, supporting record identifiers, every property and the SOURCE identity of its
   * provenance. The producing run is excluded, as for a node.
   */
  def contentHashOf(edge: GraphEdge): String =
    "sha256:" + StableIds.hashFields(
      "scholarchain/storage/neptune-edge/v1",
      (Vector(edge.edgeId, edge.edgeType.wire, edge.fromId, edge.toId, edge.policyVersion) ++
        Option(edge.supportingRecordIds).getOrElse(Vector.empty) ++
        propertyFields(edge.properties) ++ sourceIdentity(edge.provenance))*
    )

  /**
   * The evidence pointer stored on an edge: the stable pointer to the full supporting-work list
   * when the record carries one, and otherwise the marker `inline:<n>` saying that all `n`
   * supporting records are stored on the edge itself. It is never empty, so a reader always learns
   * where the evidence is.
   */
  def evidencePointerOf(edge: GraphEdge): String =
    Option(edge.properties)
      .getOrElse(Map.empty)
      .get("supportingWorksRef")
      .filter(v => v != null && v.trim.nonEmpty)
      .getOrElse(s"inline:${Option(edge.supportingRecordIds).getOrElse(Vector.empty).size}")

  /**
   * Checks one edge against the Phase 7 coauthorship evidence gate. A COAUTHORED_WITH edge is
   * refused unless it carries supporting record identifiers, every property of
   * [[GraphEdge.CoauthorProperties]], and a window whose years are integers; those are exactly the
   * values [[scholarchain.core.ports.GraphQueryName.WorksSupportingCoauthorEdge]] reads back.
   *
   * The core validator already enforces this on decode, so a row read through the row source cannot
   * break it. This check exists because an adapter also accepts edges built in memory, and because
   * the gate must be refused in the adapter rather than assumed upstream.
   */
  def rejectionFor(rowIndex: Long, edge: GraphEdge): Option[LoadRejection] =
    if (edge == null)
      Some(
        LoadRejection(rowIndex, None, LoadRejectionReason.ValidationFailure, "the edge is missing")
      )
    else if (edge.edgeType != EdgeType.CoauthoredWith) None
    else {
      val properties = Option(edge.properties).getOrElse(Map.empty)
      val missing = RequiredCoauthorProperties.filterNot(properties.contains)
      val window = GraphEdge.windowOf(edge.edgeType, properties)
      val support = Option(edge.supportingRecordIds).getOrElse(Vector.empty)
      def refuse(reason: LoadRejectionReason, detail: String): Option[LoadRejection] =
        Some(LoadRejection(rowIndex, Option(edge.edgeId), reason, SafeText.sanitize(detail)))
      if (support.isEmpty)
        refuse(
          LoadRejectionReason.ValidationFailure,
          "a COAUTHORED_WITH edge without supporting record identifiers cannot be traced to the " +
            "works that support it"
        )
      else if (missing.nonEmpty)
        refuse(
          LoadRejectionReason.ValidationFailure,
          s"a COAUTHORED_WITH edge needs ${missing.mkString(", ")}"
        )
      else if (window.isEmpty)
        refuse(
          LoadRejectionReason.ValidationFailure,
          "the window of a COAUTHORED_WITH edge must be two integer years"
        )
      else None
    }

  /** Checks one node. A node has no evidence rule, so only a missing node is refused. */
  def rejectionFor(rowIndex: Long, node: GraphNode): Option[LoadRejection] =
    if (node == null)
      Some(
        LoadRejection(rowIndex, None, LoadRejectionReason.ValidationFailure, "the node is missing")
      )
    else None
}
