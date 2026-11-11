package scholarchain.storage.neptune

import scholarchain.core.ports.{GraphQueries, GraphQueryName}

/**
 * Every openCypher statement this module sends, named and in one place.
 *
 * TWO RULES HOLD FOR EVERY STATEMENT HERE.
 *   1. NO VALUE IS EVER INTERPOLATED. Every value travels as an openCypher parameter (`$name`), so
 *      no caller-supplied string becomes part of a statement. The port offers no field in which
 *      query text can travel ([[GraphQueryName]]), and this object is the only place statement text
 *      exists.
 *   2. THE ONLY INTERPOLATED TEXT IS A LABEL from a closed core enum. openCypher cannot
 *      parameterize a label or a relationship type, so [[nodeMergeStatement]] and
 *      [[edgeMergeStatement]] place one there, and both refuse anything that is not a
 *      [[scholarchain.core.model.NodeType]] or [[scholarchain.core.model.EdgeType]] wire value
 *      ([[NeptuneGraphModel.isKnownNodeLabel]]).
 *
 * Each statement starts with a marker comment `/* sc:<id> */`. The marker is what makes the
 * statements testable without a cluster: a local fake dispatches on the identifier and on the bound
 * parameters, rather than parsing openCypher. The statement TEXT itself is exercised only by the
 * bounded AWS integration tests, which are disabled by default.
 */
object NeptuneStatements {

  /** The statement identifiers this module uses, besides the named read queries. */
  val NodeExistsId = "node-exists"
  val EdgeExistsId = "edge-exists"
  val NodeMergeId = "node-merge"
  val EdgeMergeId = "edge-merge"

  /** The marker comment that names a statement. */
  def marker(id: String): String = s"/* sc:$id */"

  /** The statement identifier of a read query: its wire name, lower-cased with dashes. */
  def readId(query: GraphQueryName): String = query.wire.toLowerCase.replace('_', '-')

  /** Extracts the identifier from a statement built here; `None` when the marker is absent. */
  def identifierOf(statement: String): Option[String] =
    Option(statement).flatMap { text =>
      val open = text.indexOf("/* sc:")
      val close = text.indexOf(" */", open)
      if (open < 0 || close < 0) None else Some(text.substring(open + 6, close))
    }

  /** True when no `'` or `"` appears outside the marker comment, so no literal was interpolated. */
  def hasNoStringLiteral(statement: String): Boolean =
    Option(statement).forall(text => !text.contains('\'') && !text.contains('"'))

  // ---- existence reads --------------------------------------------------------------------------

  /**
   * The stored content hash of each named node of one label. The identifiers are bound as one list
   * parameter, so a batch of 500 is one statement with one parameter.
   */
  def nodeExistsStatement(label: String): String =
    s"""${marker(NodeExistsId)}
       |UNWIND $$ids AS id
       |MATCH (n:$label { ${NeptuneGraphModel.NodeIdProperty}: id })
       |RETURN n.${NeptuneGraphModel.NodeIdProperty} AS id,
       |       n.${NeptuneGraphModel.ContentHashProperty} AS contentHash""".stripMargin

  /** The stored content hash of each named relationship of one type. */
  def edgeExistsStatement(edgeType: String): String =
    s"""${marker(EdgeExistsId)}
       |UNWIND $$ids AS id
       |MATCH ()-[r:$edgeType { ${NeptuneGraphModel.EdgeIdProperty}: id }]->()
       |RETURN r.${NeptuneGraphModel.EdgeIdProperty} AS id,
       |       r.${NeptuneGraphModel.ContentHashProperty} AS contentHash""".stripMargin

  // ---- idempotent writes ------------------------------------------------------------------------

  /**
   * Creates the absent nodes of one label. `MERGE` on the stable `nodeId` makes a repeated send a
   * no-op even if two loaders race, and `ON CREATE SET` means an existing node is never rewritten:
   * the adapter has already classified a present node as UNCHANGED or CONFLICT and does not send
   * it.
   */
  def nodeMergeStatement(label: String): String =
    s"""${marker(NodeMergeId)}
       |UNWIND $$rows AS row
       |MERGE (n:$label { ${NeptuneGraphModel.NodeIdProperty}: row.${NeptuneGraphModel.NodeIdProperty} })
       |ON CREATE SET n += row.properties
       |RETURN n.${NeptuneGraphModel.NodeIdProperty} AS id,
       |       n.${NeptuneGraphModel.ContentHashProperty} AS contentHash""".stripMargin

  /**
   * Creates the absent relationships of one type between nodes that already exist. The endpoints
   * are matched, never created: a dangling endpoint means the node batch was not loaded, which is
   * reported as a refused edge rather than silently inventing a node.
   */
  def edgeMergeStatement(edgeType: String): String =
    s"""${marker(EdgeMergeId)}
       |UNWIND $$rows AS row
       |MATCH (from { ${NeptuneGraphModel.NodeIdProperty}: row.fromId })
       |MATCH (to { ${NeptuneGraphModel.NodeIdProperty}: row.toId })
       |MERGE (from)-[r:$edgeType { ${NeptuneGraphModel.EdgeIdProperty}: row.${NeptuneGraphModel.EdgeIdProperty} }]->(to)
       |ON CREATE SET r += row.properties
       |RETURN r.${NeptuneGraphModel.EdgeIdProperty} AS id,
       |       r.${NeptuneGraphModel.ContentHashProperty} AS contentHash""".stripMargin

  // ---- the named read queries -------------------------------------------------------------------

  /**
   * The statement of one named read. Every parameter the query declares
   * ([[GraphQueryName.parameters]]) appears as an openCypher parameter and nowhere else.
   */
  def readStatement(query: GraphQueryName): String = {
    val head = marker(readId(query))
    val nodeId = NeptuneGraphModel.NodeIdProperty
    val edgeId = NeptuneGraphModel.EdgeIdProperty
    val windowId = NeptuneGraphModel.WindowIdProperty
    query match {
      case GraphQueryName.NodeById =>
        s"""$head
           |MATCH (n { $nodeId: $$nodeId })
           |RETURN n.$nodeId AS nodeId,
           |       n.${NeptuneGraphModel.NodeLabelProperty} AS nodeLabel,
           |       n.${NeptuneGraphModel.ContentHashProperty} AS contentHash,
           |       n.${NeptuneGraphModel.SourceRunIdProperty} AS sourceRunId,
           |       n.${NeptuneGraphModel.ProvenanceDepthProperty} AS provenanceDepth
           |LIMIT $$limit""".stripMargin
      case GraphQueryName.EdgeById =>
        s"""$head
           |MATCH ()-[r { $edgeId: $$edgeId }]->()
           |RETURN r.$edgeId AS edgeId,
           |       r.${NeptuneGraphModel.EdgeTypeProperty} AS edgeType,
           |       r.${NeptuneGraphModel.ContentHashProperty} AS contentHash,
           |       r.${NeptuneGraphModel.EvidencePointerProperty} AS evidencePointer,
           |       r.${NeptuneGraphModel.SourceRunIdProperty} AS sourceRunId,
           |       r.${NeptuneGraphModel.ProvenanceDepthProperty} AS provenanceDepth
           |LIMIT $$limit""".stripMargin
      case GraphQueryName.ResearcherById =>
        s"""$head
           |MATCH (n:Researcher { $nodeId: $$researcherId })
           |RETURN n.$nodeId AS researcherId,
           |       n.${NeptuneGraphModel.NodeLabelProperty} AS nodeLabel,
           |       n.${NeptuneGraphModel.SourceRunIdProperty} AS sourceRunId
           |LIMIT $$limit""".stripMargin
      case GraphQueryName.CoauthorsOfResearcher =>
        s"""$head
           |MATCH (a:Researcher { $nodeId: $$researcherId })
           |      -[r:COAUTHORED_WITH { $windowId: $$windowId }]-
           |      (b:Researcher)
           |RETURN b.$nodeId AS coauthorId,
           |       r.$edgeId AS edgeId,
           |       r.jointPublicationCount AS jointPublicationCount,
           |       r.firstCollaborationYear AS firstCollaborationYear,
           |       r.lastCollaborationYear AS lastCollaborationYear,
           |       r.${NeptuneGraphModel.EvidencePointerProperty} AS evidencePointer
           |ORDER BY coauthorId
           |LIMIT $$limit""".stripMargin
      case GraphQueryName.CoauthorEdgeBetween =>
        s"""$head
           |MATCH (a:Researcher { $nodeId: $$researcherIdA })
           |      -[r:COAUTHORED_WITH { $windowId: $$windowId }]-
           |      (b:Researcher { $nodeId: $$researcherIdB })
           |RETURN r.$edgeId AS edgeId,
           |       r.jointPublicationCount AS jointPublicationCount,
           |       r.firstCollaborationYear AS firstCollaborationYear,
           |       r.lastCollaborationYear AS lastCollaborationYear,
           |       r.${NeptuneGraphModel.WindowStartYearProperty} AS windowStartYear,
           |       r.${NeptuneGraphModel.WindowEndYearProperty} AS windowEndYear,
           |       r.${NeptuneGraphModel.EvidencePointerProperty} AS evidencePointer
           |LIMIT $$limit""".stripMargin
      case GraphQueryName.ShortestCoauthorPath =>
        s"""$head
           |MATCH (a:Researcher { $nodeId: $$fromResearcherId }),
           |      (b:Researcher { $nodeId: $$toResearcherId })
           |MATCH path = shortestPath(
           |  (a)-[:COAUTHORED_WITH* { $windowId: $$windowId }]-(b)
           |)
           |WHERE length(path) <= $$maxHops
           |RETURN [n IN nodes(path) | n.$nodeId] AS nodeIds,
           |       [r IN relationships(path) | r.$edgeId] AS edgeIds,
           |       length(path) AS hops
           |LIMIT $$limit""".stripMargin
      // The supporting work identifiers are stored as ONE delimited string property, not as a
      // list property, so this statement depends on no list-valued-property behaviour of the
      // engine. The adapter splits the value and returns one row per supporting work.
      case GraphQueryName.WorksSupportingCoauthorEdge =>
        s"""$head
           |MATCH ()-[r:COAUTHORED_WITH { $edgeId: $$edgeId }]-()
           |RETURN r.$edgeId AS edgeId,
           |       r.${NeptuneGraphModel.SupportingRecordIdsProperty} AS supportingRecordIds,
           |       r.${NeptuneGraphModel.EvidencePointerProperty} AS evidencePointer,
           |       r.jointPublicationCount AS jointPublicationCount
           |LIMIT $$limit""".stripMargin
      case GraphQueryName.ResearcherMetricsById =>
        s"""$head
           |MATCH (n:Researcher { $nodeId: $$researcherId })
           |      -[r:COAUTHORED_WITH { $windowId: $$windowId }]-
           |      (:Researcher)
           |RETURN n.$nodeId AS researcherId,
           |       count(r) AS distinctCoauthorCount,
           |       sum(r.jointPublicationCount) AS weightedDegree
           |LIMIT $$limit""".stripMargin
      case runtime => runtimeReadStatement(runtime)
    }
  }

  // ---- the Phase 9 runtime read queries ---------------------------------------------------------

  /**
   * The RETURN clause of a runtime query: every column [[GraphQueries.columns]] declares, read from
   * the projection node property of the same name, in the declared order. Deriving it from the core
   * declaration means a statement cannot return a column the decoder does not expect, or miss one.
   */
  private def returnDeclared(alias: String, query: GraphQueryName): String =
    GraphQueries
      .columns(query)
      .map(c => s"$alias.${c.name} AS ${c.name}")
      .mkString("RETURN ", ",\n       ", "")

  /**
   * The statement of one Phase 9 runtime query. Each one MATCHes one label of the analytic
   * projection ([[NeptuneGraphModel.RuntimeProjection]]) on bound parameters only, returns the
   * declared columns, orders as [[GraphQueries]] declares and is bounded by `$limit`.
   *
   * An allowlisted metric or measure NAME is a bound parameter compared with a stored property
   * (`metric: $metric`, `measure: $measure`), because the projection holds one node per value: no
   * value is interpolated and no per-value statement is needed. Every identifier the stores hold is
   * ASCII, so the engine's string order and the unsigned UTF-8 order core declares agree for the ID
   * tie-breaks; the typed decoder refuses rows out of the declared order whatever the engine does.
   */
  private def runtimeReadStatement(query: GraphQueryName): String = {
    val head = marker(readId(query))
    val p = NeptuneGraphModel.RuntimeProjection
    def body(matchClause: String, orderBy: Option[String]): String =
      (Vector(head, matchClause, returnDeclared("x", query)) ++ orderBy.toVector ++
        Vector("LIMIT $limit")).mkString("\n")
    query match {
      case GraphQueryName.RankResearchersByMetric =>
        body(
          s"MATCH (x:${p.MetricValueLabel} { windowId: $$windowId, metric: $$metric })",
          Some("ORDER BY value DESC, researcherId ASC")
        )
      case GraphQueryName.CommunityMembers =>
        body(
          s"MATCH (x:${p.CommunityMemberLabel} { communityId: $$communityId, windowId: $$windowId })",
          Some("ORDER BY researcherId ASC")
        )
      case GraphQueryName.CommunitySummaryById =>
        body(
          s"MATCH (x:${p.CommunitySummaryLabel} { communityId: $$communityId, windowId: $$windowId })",
          None
        )
      case GraphQueryName.CrossCommunityEdgesOfCommunity =>
        body(
          s"MATCH (x:${p.CommunityTieLabel} { communityId: $$communityId, windowId: $$windowId })",
          Some("ORDER BY totalJointPublications DESC, neighbourCommunityId ASC")
        )
      case GraphQueryName.BridgeRanking =>
        body(
          s"MATCH (x:${p.BridgeMeasureValueLabel} { windowId: $$windowId, measure: $$measure })",
          Some("ORDER BY value DESC, researcherId ASC")
        )
      case GraphQueryName.ComponentOfResearcher =>
        body(
          s"MATCH (x:${p.ResearcherComponentLabel} " +
            "{ researcherId: $researcherId, windowId: $windowId })",
          None
        )
      case GraphQueryName.ComponentSummaryByWindow =>
        body(s"MATCH (x:${p.ComponentSummaryLabel} { windowId: $$windowId })", None)
      case GraphQueryName.TemporalMetricComparison =>
        body(
          s"MATCH (x:${p.WindowDeltaLabel} { researcherId: $$researcherId, " +
            "previousWindowId: $previousWindowId, nextWindowId: $nextWindowId })",
          None
        )
      case other =>
        throw new IllegalArgumentException(s"${other.wire} is not a runtime read query")
    }
  }

  /** Every statement this object can produce, for the no-literal and marker checks of the tests. */
  def allStatements: Vector[(String, String)] =
    GraphQueryName.values.toVector.map(q => readId(q) -> readStatement(q)) ++
      Vector(
        NodeExistsId -> nodeExistsStatement("Researcher"),
        EdgeExistsId -> edgeExistsStatement("COAUTHORED_WITH"),
        NodeMergeId -> nodeMergeStatement("Researcher"),
        EdgeMergeId -> edgeMergeStatement("COAUTHORED_WITH")
      )
}
