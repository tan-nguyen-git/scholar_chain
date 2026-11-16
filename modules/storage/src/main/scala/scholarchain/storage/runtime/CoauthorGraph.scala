package scholarchain.storage.runtime

import scala.collection.mutable

import scholarchain.core.ids.StableIds
import scholarchain.core.json.Utf8Order
import scholarchain.core.model.*
import scholarchain.core.ports.*
import scholarchain.core.validation.Validation
import scholarchain.storage.ProvenanceDepth
import scholarchain.storage.neptune.NeptuneGraphModel

/**
 * The coauthorship graph of one Spark export run, held in memory so the local graph store can
 * answer the read templates that need the graph itself and not an analytic table:
 *
 *   - NODE_BY_ID: the NODES table.
 *   - COAUTHORS_OF_RESEARCHER: COAUTHOR_EDGES, seen from one endpoint, in one window.
 *   - COAUTHOR_EDGE_BETWEEN and WORKS_SUPPORTING_COAUTHOR_EDGE: COAUTHOR_EDGES. The path template
 *     needs them to present each hop's supporting works, so they are answered with the same data.
 *   - SHORTEST_COAUTHOR_PATH: a bounded breadth-first search over COAUTHOR_EDGES of one window.
 *
 * COLUMNS are the ones the Neptune statements return ([[scholarchain.storage.neptune
 * .NeptuneStatements]]), so a caller cannot tell the two stores apart. Every row also carries
 * `sourceRunId`, the `provenance.pipelineRunId` of the record it comes from, and (nodes and edges)
 * `sourceRecordIds`, the source records behind it, space separated. A path row carries
 * `sourceRunId` of its first hop and `sourceRunIds`, one run per hop in path order; and the hop
 * edges, whose own rows carry the source records, are named in `edgeIds`.
 *
 * DETERMINISM. Neighbours are visited in unsigned UTF-8 order of their identifier and the search
 * keeps the first parent that reaches a node, so among several shortest paths the answer is the one
 * whose node identifier sequence is smallest. The same export always gives the same path.
 *
 * BOUNDS. A path search refuses `maxHops` outside [1, [[CoauthorGraph.MaxPathHops]]] and never
 * expands a node beyond that depth. Every other template is a lookup.
 *
 * READ ONLY. Nothing here writes, deletes or changes a store.
 */
final class CoauthorGraph private (
    nodes: Map[String, GraphNode],
    edgesById: Map[String, CoauthorEdge],
    // window -> researcher -> (neighbour id, edge) sorted by neighbour id
    adjacency: Map[String, Map[String, Vector[(String, CoauthorEdge)]]],
    /** Why the tables were refused as a graph, or None. A refused graph serves nothing. */
    val refusal: Option[String] = None
) {
  import CoauthorGraph.*

  /** True when the NODES or COAUTHOR_EDGES table held rows, so the templates can be served. */
  def isLoaded: Boolean = nodes.nonEmpty || edgesById.nonEmpty

  def nodeCount: Int = nodes.size
  def edgeCount: Int = edgesById.size

  /** The window identifiers that hold at least one edge, in unsigned UTF-8 order. */
  def windowIds: Vector[String] = adjacency.keys.toVector.sorted(using Utf8Order.ordering)

  /** True for a template this graph answers. */
  def answers(query: GraphQueryName): Boolean = GraphTemplates.contains(query)

  /** True when the table behind a template was loaded, and the graph was not refused. */
  def serves(query: GraphQueryName): Boolean =
    refusal.isEmpty && query != null && answers(query) &&
      (if (query == GraphQueryName.NodeById) nodes.nonEmpty else edgesById.nonEmpty)

  /** The rows of one graph template, at most `limit`, and whether more existed. */
  def select(
      query: GraphQueryName,
      parameters: Map[String, GraphValue],
      limit: Int
  ): Either[String, (Vector[GraphRow], Boolean)] =
    if (query == null || !answers(query)) Left("not a coauthor graph template")
    else if (!serves(query))
      Left(s"${query.wire} is not available: its export table was not loaded or was refused")
    else if (limit < 1) Left(s"limit must be >= 1, got $limit")
    else {
      val params = Option(parameters).getOrElse(Map.empty)
      def text(name: String): Either[String, String] = params.get(name) match {
        case Some(GraphValue.Text(v)) if v != null => Right(v)
        case _ => Left(s"${query.wire} needs the TEXT parameter $name")
      }
      def bounded(rows: Vector[GraphRow]) = (rows.take(limit), rows.size > limit)
      // takes `limit` before building rows, so a large adjacency list is not fully mapped
      def boundedMap[A](all: Vector[A])(f: A => GraphRow) =
        (all.take(limit).map(f), all.size > limit)
      query match {
        case GraphQueryName.NodeById =>
          for (id <- text("nodeId")) yield bounded(nodes.get(id).toVector.map(nodeRow))
        case GraphQueryName.CoauthorsOfResearcher =>
          for (r <- text("researcherId"); w <- text("windowId"))
            yield boundedMap(adjacency.get(w).flatMap(_.get(r)).getOrElse(Vector.empty))(
              (other, e) => coauthorRow(other, e)
            )
        case GraphQueryName.CoauthorEdgeBetween =>
          for (a <- text("researcherIdA"); b <- text("researcherIdB"); w <- text("windowId"))
            yield bounded(
              adjacency
                .get(w)
                .flatMap(_.get(a))
                .flatMap(_.find(_._1 == b))
                .toVector
                .map((_, e) => betweenRow(e))
            )
        case GraphQueryName.WorksSupportingCoauthorEdge =>
          for (id <- text("edgeId"))
            yield bounded(edgesById.get(id).toVector.flatMap(worksRows))
        case GraphQueryName.ShortestCoauthorPath =>
          for {
            from <- text("fromResearcherId")
            to <- text("toResearcherId")
            w <- text("windowId")
            hops <- params.get("maxHops") match {
              case Some(GraphValue.Integral(v)) if v >= 1L && v <= MaxPathHops.toLong =>
                Right(v.toInt)
              case Some(GraphValue.Integral(v)) =>
                Left(s"maxHops must be in [1, $MaxPathHops], got $v")
              case _ => Left(s"${query.wire} needs the INTEGRAL parameter maxHops")
            }
            _ <-
              if (from == to) Left("the two researchers of a path must differ") else Right(())
          } yield bounded(path(from, to, w, hops).toVector)
        case other => Left(s"${other.wire} is not a coauthor graph template")
      }
    }

  /** The shortest path of at most `maxHops` hops as one row, or None when there is none. */
  private def path(from: String, to: String, windowId: String, maxHops: Int): Option[GraphRow] =
    adjacency.get(windowId).flatMap { window =>
      if (!window.contains(from) || !window.contains(to)) None
      else {
        // node -> (parent, edge that reached it)
        val parent = mutable.HashMap.empty[String, (String, CoauthorEdge)]
        val seen = mutable.HashSet(from)
        var frontier = Vector(from)
        var depth = 0
        var found = false
        while (!found && frontier.nonEmpty && depth < maxHops) {
          val next = Vector.newBuilder[String]
          val it = frontier.iterator
          while (!found && it.hasNext) {
            val node = it.next()
            val adj = window.getOrElse(node, Vector.empty).iterator
            while (!found && adj.hasNext) {
              val (other, edge) = adj.next()
              if (seen.add(other)) {
                parent.update(other, (node, edge))
                if (other == to) found = true else next += other
              }
            }
          }
          frontier = next.result()
          depth += 1
        }
        if (!found) None
        else {
          val steps = Iterator
            .iterate[Option[(String, CoauthorEdge)]](parent.get(to))(
              _.flatMap((p, _) => parent.get(p))
            )
            .takeWhile(_.isDefined)
            .flatten
            .toVector
            .reverse // (parent, edge) from the first hop to the last
          val nodeIds = steps.map(_._1) :+ to
          val edges = steps.map(_._2)
          val runs = edges.map(_.provenance.pipelineRunId)
          Some(
            GraphRow(
              Map(
                "nodeIds" -> GraphValue.Text(nodeIds.mkString(Delimiter)),
                "edgeIds" -> GraphValue.Text(edges.map(_.edgeId).mkString(Delimiter)),
                "hops" -> GraphValue.Integral(edges.size.toLong),
                "sourceRunId" -> GraphValue.Text(runs.head),
                "sourceRunIds" -> GraphValue.Text(runs.mkString(Delimiter))
              )
            )
          )
        }
      }
    }
}

object CoauthorGraph {

  /** The logical resource name in errors. */
  val Resource = "coauthor-graph"

  /** The largest hop count a path search accepts, equal to the runtime's own ceiling. */
  val MaxPathHops = 8

  /** The separator inside a list-valued column, as the Neptune adapter uses. */
  val Delimiter = " "

  /** The read templates this graph answers. */
  val GraphTemplates: Set[GraphQueryName] = Set(
    GraphQueryName.NodeById,
    GraphQueryName.CoauthorsOfResearcher,
    GraphQueryName.CoauthorEdgeBetween,
    GraphQueryName.WorksSupportingCoauthorEdge,
    GraphQueryName.ShortestCoauthorPath
  )

  val empty: CoauthorGraph = new CoauthorGraph(Map.empty, Map.empty, Map.empty)

  /** A graph that serves nothing, and says why. */
  def refused(reason: String): CoauthorGraph =
    new CoauthorGraph(Map.empty, Map.empty, Map.empty, Some(reason))

  /**
   * Like [[build]], but a failed check gives a [[refused]] graph instead of an error, so one bad
   * row costs the graph templates only and never the runtime queries of the same model.
   */
  def buildOrRefuse(
      edges: Vector[CoauthorEdge],
      nodes: Vector[GraphNode],
      expectedGraphPolicy: Option[String]
  ): CoauthorGraph =
    build(edges, nodes, expectedGraphPolicy).fold(refused, identity)

  /** The window identifier of an edge: `yearly-Y` for one year, else `range-A-B`. */
  def windowIdOf(e: CoauthorEdge): Either[String, String] =
    StableIds.windowId(
      if (e.windowStartYear == e.windowEndYear) WindowKind.YearlySnapshot
      else WindowKind.FixedRange,
      e.windowStartYear,
      e.windowEndYear
    )

  private def sourceRecords(p: Provenance, fallback: Vector[String]): Vector[String] = {
    val resolvable = ProvenanceDepth.resolvableSourceRecordIds(p)
    (if (resolvable.nonEmpty) resolvable else fallback).distinct.sorted(using Utf8Order.ordering)
  }

  private def evidencePointer(e: CoauthorEdge): String =
    e.supportingWorksRef
      .filter(_.trim.nonEmpty)
      .getOrElse(s"inline:${e.representativeWorkIds.size}")

  private def text(v: String): GraphValue = GraphValue.Text(v)

  private def nodeRow(n: GraphNode): GraphRow =
    GraphRow(
      Map(
        "nodeId" -> text(n.nodeId),
        "nodeLabel" -> text(n.label),
        "contentHash" -> text(NeptuneGraphModel.contentHashOf(n)),
        "sourceRunId" -> text(n.provenance.pipelineRunId),
        "provenanceDepth" -> text(ProvenanceDepth.of(n.provenance).wire),
        "sourceRecordIds" -> text(
          sourceRecords(n.provenance, Vector.empty).mkString(Delimiter)
        )
      )
    )

  private def edgeSourceColumns(e: CoauthorEdge): Map[String, GraphValue] =
    Map(
      "sourceRunId" -> text(e.provenance.pipelineRunId),
      "sourceRecordIds" -> text(
        sourceRecords(e.provenance, e.representativeWorkIds).mkString(Delimiter)
      )
    )

  private def coauthorRow(other: String, e: CoauthorEdge): GraphRow =
    GraphRow(
      Map(
        "coauthorId" -> text(other),
        "edgeId" -> text(e.edgeId),
        "jointPublicationCount" -> GraphValue.Integral(e.jointPublicationCount),
        "firstCollaborationYear" -> GraphValue.Integral(e.firstCollaborationYear.toLong),
        "lastCollaborationYear" -> GraphValue.Integral(e.lastCollaborationYear.toLong),
        "evidencePointer" -> text(evidencePointer(e))
      ) ++ edgeSourceColumns(e)
    )

  private def betweenRow(e: CoauthorEdge): GraphRow =
    GraphRow(
      Map(
        "edgeId" -> text(e.edgeId),
        "jointPublicationCount" -> GraphValue.Integral(e.jointPublicationCount),
        "firstCollaborationYear" -> GraphValue.Integral(e.firstCollaborationYear.toLong),
        "lastCollaborationYear" -> GraphValue.Integral(e.lastCollaborationYear.toLong),
        "windowStartYear" -> GraphValue.Integral(e.windowStartYear.toLong),
        "windowEndYear" -> GraphValue.Integral(e.windowEndYear.toLong),
        "evidencePointer" -> text(evidencePointer(e))
      ) ++ edgeSourceColumns(e)
    )

  /** One row per listed supporting work, in unsigned UTF-8 order, as the Neptune adapter does. */
  private def worksRows(e: CoauthorEdge): Vector[GraphRow] =
    e.representativeWorkIds.sorted(using Utf8Order.ordering).map { w =>
      GraphRow(
        Map(
          "edgeId" -> text(e.edgeId),
          "workId" -> text(w),
          "evidencePointer" -> text(evidencePointer(e)),
          "jointPublicationCount" -> GraphValue.Integral(e.jointPublicationCount)
        ) ++ edgeSourceColumns(e)
      )
    }

  /**
   * Builds the graph, or names the first check that refused it: every record passes its core
   * validator, an edge or node identifier appears once, every edge has a window, and every edge is
   * coauthored by the graph policy of the others.
   */
  def build(
      edges: Vector[CoauthorEdge],
      nodes: Vector[GraphNode],
      expectedGraphPolicy: Option[String] = None
  ): Either[String, CoauthorGraph] = {
    // A row repeated exactly (a table referenced twice) is one row; a clash on the id is not.
    val es = Option(edges).getOrElse(Vector.empty).distinct
    val ns = Option(nodes).getOrElse(Vector.empty).distinct
    def firstInvalid[A: scholarchain.core.validation.Validator](
        table: String,
        rows: Vector[A]
    ): Either[String, Unit] =
      rows.zipWithIndex.iterator
        .flatMap((r, i) =>
          Validation.validate(r).left.toOption.map(e => s"$table row $i is invalid: ${e.message}")
        )
        .nextOption()
        .toLeft(())
    def firstDuplicate(table: String, ids: Vector[String]): Either[String, Unit] = {
      val seen = mutable.HashSet.empty[String]
      ids.find(i => !seen.add(i)).toLeft(()).left.map(i => s"$table holds $i more than once")
    }
    for {
      _ <- firstInvalid("COAUTHOR_EDGES", es)
      _ <- firstInvalid("NODES", ns)
      _ <- firstDuplicate("COAUTHOR_EDGES", es.map(_.edgeId))
      _ <- firstDuplicate("NODES", ns.map(_.nodeId))
      _ <-
        es.map(_.policyVersion).distinct match {
          case v if v.size > 1 =>
            Left(s"COAUTHOR_EDGES mix ${v.size} graph policies (${v.sorted.mkString(", ")})")
          case v if v.nonEmpty && expectedGraphPolicy.exists(p => v != Vector(p)) =>
            Left(
              s"COAUTHOR_EDGES hold graph policy ${v.head} but the analytic tables hold " +
                expectedGraphPolicy.get
            )
          case _ => Right(())
        }
      windowed <- es.foldLeft[Either[String, Vector[(String, CoauthorEdge)]]](Right(Vector.empty)) {
        (acc, e) =>
          acc.flatMap(v => windowIdOf(e).map(w => v :+ (w -> e)))
      }
    } yield {
      val half = windowed.flatMap { (w, e) =>
        Vector((w, e.researcherA, e.researcherB, e), (w, e.researcherB, e.researcherA, e))
      }
      val adjacency = half
        .groupBy(_._1)
        .view
        .mapValues(
          _.groupBy(_._2).view
            .mapValues(_.map(h => (h._3, h._4)).sortBy(_._1)(using Utf8Order.ordering))
            .toMap
        )
        .toMap
      new CoauthorGraph(
        ns.map(n => n.nodeId -> n).toMap,
        es.map(e => e.edgeId -> e).toMap,
        adjacency
      )
    }
  }
}
