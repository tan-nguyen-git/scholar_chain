package scholarchain.services.app

import java.nio.charset.StandardCharsets.UTF_8
import java.util.Base64

import scholarchain.core.ids.{IdKind, StableIds}
import scholarchain.core.json.Utf8Order
import scholarchain.core.model.EdgeType
import scholarchain.core.ports.{GraphQueryName, GraphRead, GraphStorePort, GraphValue}
import scholarchain.services.ServiceSettings
import scholarchain.services.api.*

/**
 * The Graph exploration API. Every read is one REVIEWED named template of the core graph port,
 * built with `GraphRead.of` (which checks every parameter against the core declaration); no query
 * text exists here, and no request value is anything but a bound parameter.
 *
 *   - a node: `NODE_BY_ID`, one row;
 *   - a neighbourhood: `COAUTHORS_OF_RESEARCHER` for one researcher and one window, ONE read
 *     bounded by `neighborScanLimit` rows, from which a page of at most `neighborPageMax` items is
 *     cut after an opaque cursor (the last coauthor ID of the previous page, in unsigned UTF-8
 *     order). Depth is bounded to 1 and the edge types to a closed allowlist; a deeper
 *     neighbourhood would need a traversal, which is not a services concern and is refused as
 *     unsupported.
 */
final class GraphExplorer(
    graph: GraphStorePort,
    defaultWindowId: String,
    settings: ServiceSettings
) {
  import GraphExplorer.*

  private def invalid(m: String) = ApiError(ApiErrorCode.ValidationFailed, m)

  /** A graph node ID: one of the core node ID shapes. */
  def validNodeId(nodeId: String): Either[ApiError, String] =
    if (StableIds.nodeTypeOf(nodeId).isDefined) Right(nodeId)
    else Left(ApiError(ApiErrorCode.InvalidId, "the node ID is not a well-formed graph node ID"))

  def node(nodeId: String): Either[ApiError, GraphNodeResponse] =
    for {
      id <- validNodeId(nodeId)
      read <- GraphRead
        .of(GraphQueryName.NodeById, Map("nodeId" -> GraphValue.Text(id)), 1)
        .left
        .map(_ => QueryService.internal)
      result <- graph.read(read).left.map(QueryService.storeError)
      row <- result.rows
        .find(_.text("nodeId").contains(id))
        .toRight(ApiError(ApiErrorCode.NodeNotFound, "no graph node has this ID"))
    } yield GraphNodeResponse(
      id,
      StableIds.nodeTypeOf(id).fold("UNKNOWN")(_.wire),
      NodeColumns.flatMap(c => row.values.get(c).map(v => c -> v.render)).toMap,
      s"/v1/graph/nodes/${encodeSegment(id)}/neighbors"
    )

  /** The validated parameters of a neighbourhood request. */
  final case class NeighborQuery(
      windowId: String,
      depth: Int,
      edgeTypes: Vector[String],
      limit: Int,
      after: Option[String]
  )

  def parseNeighborParams(params: Map[String, String]): Either[ApiError, NeighborQuery] = {
    def int(name: String, default: Int): Either[ApiError, Int] =
      params.get(name) match {
        case None => Right(default)
        case Some(v) if v.length <= 6 && v.forall(_.isDigit) && v.nonEmpty => Right(v.toInt)
        case Some(_) => Left(invalid(s"$name must be a positive integer"))
      }
    for {
      _ <-
        if (params.keySet.forall(NeighborParams.contains)) Right(())
        else
          Left(invalid(s"unknown query parameter; allowed: ${NeighborParams.mkString(", ")}"))
      windowId <- params.get("windowId") match {
        case None => Right(defaultWindowId)
        case Some(w) if IdKind.Window.isValid(w) => Right(w)
        case Some(_) => Left(invalid("windowId must be a window ID such as range-2015-2025"))
      }
      depth <- int("depth", 1)
      _ <-
        if (depth < 1) Left(invalid("depth must be at least 1"))
        else if (depth > settings.maxDepth)
          Left(
            ApiError(
              ApiErrorCode.UnsupportedGraphRequest,
              s"depth must be at most ${settings.maxDepth}: a deeper neighbourhood needs a " +
                "reviewed traversal template"
            )
          )
        else Right(())
      edgeTypes <- params.get("edgeTypes") match {
        case None => Right(AllowedEdgeTypes)
        case Some(v) =>
          val names = v.split(",", -1).toVector.map(_.trim)
          if (names.isEmpty || names.exists(n => !AllowedEdgeTypes.contains(n)))
            Left(invalid(s"edgeTypes must list values of: ${AllowedEdgeTypes.mkString(", ")}"))
          else Right(names.distinct)
      }
      limit <- int("limit", settings.neighborPageDefault)
      _ <-
        if (limit >= 1 && limit <= settings.neighborPageMax) Right(())
        else Left(invalid(s"limit must be in [1, ${settings.neighborPageMax}]"))
      after <- params.get("cursor") match {
        case None => Right(None)
        case Some(c) => decodeCursor(c, windowId).map(Some(_))
      }
    } yield NeighborQuery(windowId, depth, edgeTypes, limit, after)
  }

  def neighbors(nodeId: String, q: NeighborQuery): Either[ApiError, NeighborsResponse] =
    for {
      id <- validNodeId(nodeId)
      _ <-
        if (StableIds.isResearcherId(id)) Right(())
        else
          Left(
            ApiError(
              ApiErrorCode.UnsupportedGraphRequest,
              "neighbourhoods are answered for researcher nodes only"
            )
          )
      read <- GraphRead
        .of(
          GraphQueryName.CoauthorsOfResearcher,
          Map("researcherId" -> GraphValue.Text(id), "windowId" -> GraphValue.Text(q.windowId)),
          settings.neighborScanLimit
        )
        .left
        .map(_ => QueryService.internal)
      result <- graph.read(read).left.map(QueryService.storeError)
    } yield {
      val all = result.rows
        .flatMap { r =>
          r.text("coauthorId").filter(StableIds.isResearcherId).map { other =>
            NeighborView(
              other,
              EdgeType.CoauthoredWith.wire,
              r.text("edgeId"),
              r.integral("jointPublicationCount"),
              r.integral("firstCollaborationYear"),
              r.integral("lastCollaborationYear")
            )
          }
        }
        .distinctBy(_.nodeId)
        .sortWith((a, b) => Utf8Order.lt(a.nodeId, b.nodeId))
      val remaining = q.after.fold(all)(c => all.filter(n => Utf8Order.lt(c, n.nodeId)))
      val page = remaining.take(q.limit)
      val next =
        if (remaining.size > page.size) page.lastOption.map(n => encodeCursor(q.windowId, n.nodeId))
        else None
      NeighborsResponse(id, q.windowId, q.depth, q.edgeTypes, q.limit, page, next, result.truncated)
    }

  private def decodeCursor(cursor: String, windowId: String): Either[ApiError, String] = {
    val bad = invalid("cursor is not valid for this request")
    if (cursor.length > MaxCursorChars || !CursorShape.matches(cursor)) Left(bad)
    else
      scala.util
        .Try(new String(Base64.getUrlDecoder.decode(cursor), UTF_8))
        .toOption
        .map(_.split('|').toVector) match {
        case Some(Vector(CursorVersion, w, last))
            if w == windowId && StableIds.isResearcherId(last) =>
          Right(last)
        case _ => Left(bad)
      }
  }
}

object GraphExplorer {

  /** The node columns of the reviewed `NODE_BY_ID` template that a response may show. */
  val NodeColumns: Vector[String] =
    Vector("nodeLabel", "contentHash", "sourceRunId", "provenanceDepth")

  /** The edge types a neighbourhood may follow: the coauthorship edge of the reviewed template. */
  val AllowedEdgeTypes: Vector[String] = Vector(EdgeType.CoauthoredWith.wire)

  val NeighborParams: Vector[String] = Vector("windowId", "depth", "edgeTypes", "limit", "cursor")

  private val CursorVersion = "v1"
  private val MaxCursorChars = 400
  private val CursorShape = "[A-Za-z0-9_-]+".r

  def encodeCursor(windowId: String, lastId: String): String =
    Base64.getUrlEncoder.withoutPadding.encodeToString(
      s"$CursorVersion|$windowId|$lastId".getBytes(UTF_8)
    )

  /** A path segment with '/' and '%' percent-encoded, for a link to a node whose ID holds them. */
  def encodeSegment(id: String): String =
    id.flatMap {
      case '/' => "%2F"
      case '%' => "%25"
      case c => c.toString
    }
}
