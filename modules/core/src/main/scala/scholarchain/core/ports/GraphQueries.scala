package scholarchain.core.ports

import scholarchain.core.ids.{IdKind, StableIds}
import scholarchain.core.json.{Codecs, Utf8Order, WireEnum}
import scholarchain.core.model.{CollaborationMetric, QueryOperation, WindowPairKey, WindowPresence}
import scholarchain.core.validation.{ErrorCode, Validation, Validator}
import scholarchain.core.validation.Rules.*
import upickle.default.ReadWriter

// Phase 9: typed parameters and typed result rows of the runtime graph queries (the last eight
// GraphQueryName cases). A caller builds a typed query, turns it into a GraphRead with `read`, and
// turns the adapter's GraphResult back into typed rows with `decode`, which refuses a row of the
// wrong shape, a row that does not answer the query (another window, metric or community) and rows
// out of the declared order. The adapter returns exactly the columns declared here.
//
// The rows carry no Provenance of their own: each carries `sourceRunId`, the Spark run that
// produced it, and the caller attaches a Provenance built from it when it turns a row into an
// EvidenceItem. The Phase 6 aggregate rows have snapshot-level sources (Storage.scala, rule 2), so
// a row's chain is row -> sourceRunId -> SparkRunManifest.

/**
 * The per-researcher metrics a ranking may use (spec: "there is no universal ranking formula"). A
 * ranking orders by ONE of these, highest first; ties are broken by the smaller researcher ID
 * (unsigned UTF-8 order). TEAM_SIZE and JOINT_PUBLICATION_COUNT are not per-researcher values, and
 * BRIDGE_SCORE has its own query ([[GraphQueryName.BridgeRanking]]).
 */
object RankingMetrics {
  val all: Vector[CollaborationMetric] = Vector(
    CollaborationMetric.PublicationCount,
    CollaborationMetric.DistinctCoauthorCount,
    CollaborationMetric.TotalCoauthorOccurrences,
    CollaborationMetric.WeightedDegree,
    CollaborationMetric.AverageCoauthorsPerPaper,
    CollaborationMetric.MaximumCoauthorsOnOnePaper,
    CollaborationMetric.Coreness
  )
  def isRankable(m: CollaborationMetric): Boolean = all.contains(m)
}

/**
 * The bridge measures a bridge ranking may order by. Definitions are those of
 * [[scholarchain.core.model.BridgeMeasure]]. None of them is direct degree: a bridge ranking row
 * carries `degree` next to the measure, so a consumer can tell a highly connected researcher from a
 * structural bridge.
 */
enum BridgeRankingMeasure(val wire: String, val description: String) extends WireEnum {
  case ParticipationCoefficient
      extends BridgeRankingMeasure(
        "PARTICIPATION_COEFFICIENT",
        "1 - sum over communities of (coauthors there / degree)^2"
      )
  case CrossCommunityDegree
      extends BridgeRankingMeasure(
        "CROSS_COMMUNITY_DEGREE",
        "Coauthors in a community other than the researcher's own"
      )
  case DistinctCommunitiesConnected
      extends BridgeRankingMeasure(
        "DISTINCT_COMMUNITIES_CONNECTED",
        "Number of other communities the researcher's coauthors belong to"
      )
  case ApproximateBetweenness
      extends BridgeRankingMeasure(
        "APPROXIMATE_BETWEENNESS",
        "Sampled shortest-path betweenness, when the run budgeted it"
      )
}

object BridgeRankingMeasure {
  given ReadWriter[BridgeRankingMeasure] = Codecs.wireEnum("BridgeRankingMeasure", values)
  def fromWire(s: String): Option[BridgeRankingMeasure] = values.find(_.wire == s)
}

/** One declared result column of a runtime query. An optional column may be absent from a row. */
final case class GraphColumnSpec(name: String, kind: GraphValueKind, required: Boolean)

/** Reads typed columns of one row and collects every problem; see [[TypedGraphQuery.rowOf]]. */
private[ports] final class RowReader(row: GraphRow) {
  private val values: Map[String, GraphValue] =
    Option(row).flatMap(r => Option(r.values)).getOrElse(Map.empty)
  private val problems = Vector.newBuilder[String]

  private def need[A](column: String, kind: GraphValueKind, read: GraphValue => Option[A]): A =
    values.get(column).flatMap(v => Option(v).flatMap(read)) match {
      case Some(a) => a
      case None =>
        problems += s"column $column must hold a ${kind.wire} value"
        null.asInstanceOf[A]
    }

  private def maybe[A](column: String, kind: GraphValueKind, read: GraphValue => Option[A]) =
    if (!values.contains(column)) None
    else Some(need(column, kind, read))

  private val asText: GraphValue => Option[String] = {
    case GraphValue.Text(v) => Some(v); case _ => None
  }
  private val asLong: GraphValue => Option[Long] = {
    case GraphValue.Integral(v) => Some(v); case _ => None
  }
  private val asDouble: GraphValue => Option[Double] = {
    case GraphValue.Decimal(v) => Some(v); case GraphValue.Integral(v) => Some(v.toDouble)
    case _ => None
  }
  private val asFlag: GraphValue => Option[Boolean] = {
    case GraphValue.Flag(v) => Some(v); case _ => None
  }

  def text(c: String): String = need(c, GraphValueKind.Text, asText)
  def optText(c: String): Option[String] = maybe(c, GraphValueKind.Text, asText)
  def integral(c: String): Long =
    Option(need[java.lang.Long](c, GraphValueKind.Integral, asLong(_).map(Long.box)))
      .fold(0L)(_.longValue)
  def optIntegral(c: String): Option[Long] = maybe(c, GraphValueKind.Integral, asLong)
  def decimal(c: String): Double =
    Option(need[java.lang.Double](c, GraphValueKind.Decimal, asDouble(_).map(Double.box)))
      .fold(0.0)(_.doubleValue)
  def optDecimal(c: String): Option[Double] = maybe(c, GraphValueKind.Decimal, asDouble)
  def flag(c: String): Boolean =
    Option(need[java.lang.Boolean](c, GraphValueKind.Flag, asFlag(_).map(Boolean.box)))
      .fold(false)(_.booleanValue)

  /** A delimited list column ([[GraphQueries.ListDelimiter]]); empty items are dropped. */
  def list(c: String): Vector[String] =
    Option(text(c)).toVector
      .flatMap(_.split(GraphQueries.ListDelimiter).toVector)
      .filter(_.nonEmpty)

  /** The validated row, or every problem found while reading and validating it. */
  def result[A](a: => A)(using Validator[A]): Either[String, A] = {
    val found = problems.result()
    if (found.nonEmpty) Left(found.mkString("; "))
    else Validation.validate(a).left.map(_.message)
  }
}

/** Builds a row from typed columns; absent options are left out. For adapters and fakes. */
private[ports] object RowWriter {
  def apply(entries: (String, Option[GraphValue])*): GraphRow =
    GraphRow(entries.collect { case (k, Some(v)) => k -> v }.toMap)
  def t(s: String): Option[GraphValue] = Some(GraphValue.Text(s))
  def i(v: Long): Option[GraphValue] = Some(GraphValue.Integral(v))
  def d(v: Double): Option[GraphValue] = Some(GraphValue.Decimal(v))
  def f(v: Boolean): Option[GraphValue] = Some(GraphValue.Flag(v))
}

/**
 * A runtime graph query with typed parameters and typed rows.
 *
 * @tparam R
 *   the row type
 */
sealed trait TypedGraphQuery[R] {
  def query: GraphQueryName
  def parameters: Map[String, GraphValue]
  def limit: Int

  /** Decodes one row; Left names every column or validation problem. */
  def rowOf(row: GraphRow): Either[String, R]

  /** Why a decoded row does not answer this query (another window, metric, ...), or None. */
  def mismatch(row: R): Option[String]

  /** Why the rows are out of the declared order, or None. */
  def orderViolation(rows: Vector[R]): Option[String] = None

  /** The read to hand to [[GraphStorePort.read]]; every declared constraint is checked. */
  final def read: Either[String, GraphRead] = GraphRead.of(query, parameters, limit)

  /**
   * The typed rows of a result. Refuses a result of another query, more rows than the limit, a
   * malformed row, a row that does not answer this query, and rows out of the declared order.
   * `result.truncated` is kept by the caller: a truncated ranking is a bounded answer.
   */
  final def decode(result: GraphResult): Either[String, Vector[R]] =
    if (result == null || result.query != query)
      Left(s"result is not a ${query.wire} result")
    else if (result.rows == null) Left("result rows are missing")
    else if (result.rows.size > limit)
      Left(s"${query.wire} returned ${result.rows.size} rows for a limit of $limit")
    else {
      val decoded = result.rows.zipWithIndex.map((r, i) => rowOf(r).left.map(e => s"row $i: $e"))
      decoded.collectFirst { case Left(e) => e } match {
        case Some(e) => Left(e)
        case None =>
          val rows = decoded.collect { case Right(r) => r }
          val firstMismatch = rows.zipWithIndex.iterator
            .flatMap((r, n) => mismatch(r).map(m => s"row $n: $m"))
            .nextOption()
          firstMismatch match {
            case Some(m) => Left(m)
            case None => orderViolation(rows).toLeft(rows)
          }
      }
    }
}

private[ports] object RowRules {
  def runId(v: String, path: String): Errors = id(v, IdKind.Run, path)

  /** `rows` sorted by `key` descending, then by `tie` ascending in unsigned UTF-8 order. */
  def descendingThenId[R](rows: Vector[R], key: R => Double, tie: R => String): Option[String] =
    rows
      .zip(rows.drop(1))
      .zipWithIndex
      .collectFirst {
        case ((a, b), i)
            if key(a) < key(b) || (key(a) == key(b) && Utf8Order.compare(tie(a), tie(b)) >= 0) =>
          s"rows ${i} and ${i + 1} are out of order (value descending, then ID ascending)"
      }

  def ascendingIds[R](rows: Vector[R], key: R => String): Option[String] =
    rows
      .zip(rows.drop(1))
      .zipWithIndex
      .collectFirst {
        case ((a, b), i) if Utf8Order.compare(key(a), key(b)) >= 0 =>
          s"rows ${i} and ${i + 1} are out of order (ID ascending, distinct)"
      }

  def atMostOne[R](rows: Vector[R]): Option[String] =
    if (rows.size <= 1) None else Some(s"expected at most one row, got ${rows.size}")

  /** n*(n-1)/2. */
  def maxEdges(n: Long): BigInt = BigInt(n) * BigInt(math.max(n - 1L, 0L)) / 2
}

import RowRules.*
import RowWriter.{d, f, i, t}

// ---- RANK_RESEARCHERS_BY_METRIC -----------------------------------------------------------------

/**
 * One researcher of a metric ranking. Rows are ordered by `value` descending, ties by the smaller
 * `researcherId`; the row position is the rank.
 *
 * @param value
 *   the stored Spark value of `metric` for the researcher in the window, never recomputed
 */
final case class RankedResearcherRow(
    researcherId: String,
    metric: CollaborationMetric,
    value: Double,
    windowId: String,
    graphPolicyVersion: String,
    sourceRunId: String
) {
  def toRow: GraphRow = RowWriter(
    "researcherId" -> t(researcherId),
    "metric" -> t(metric.wire),
    "value" -> d(value),
    "windowId" -> t(windowId),
    "graphPolicyVersion" -> t(graphPolicyVersion),
    "sourceRunId" -> t(sourceRunId)
  )
}

object RankedResearcherRow {
  val columns: Vector[GraphColumnSpec] = Vector(
    GraphColumnSpec("researcherId", GraphValueKind.Text, true),
    GraphColumnSpec("metric", GraphValueKind.Text, true),
    GraphColumnSpec("value", GraphValueKind.Decimal, true),
    GraphColumnSpec("windowId", GraphValueKind.Text, true),
    GraphColumnSpec("graphPolicyVersion", GraphValueKind.Text, true),
    GraphColumnSpec("sourceRunId", GraphValueKind.Text, true)
  )

  given Validator[RankedResearcherRow] = Validator.instance { r =>
    id(r.researcherId, IdKind.Researcher, "researcherId") ++
      present(r.metric, "metric") ++
      check(
        r.metric == null || RankingMetrics.isRankable(r.metric),
        "metric",
        ErrorCode.Invariant,
        "is not a ranking metric"
      ) ++
      finite(r.value, "value") ++
      check(r.value >= 0.0, "value", ErrorCode.NumericRange, s"must be >= 0, got ${r.value}") ++
      id(r.windowId, IdKind.Window, "windowId") ++
      versionLabel(r.graphPolicyVersion, "graphPolicyVersion") ++
      runId(r.sourceRunId, "sourceRunId")
  }

  def fromRow(row: GraphRow): Either[String, RankedResearcherRow] = {
    val r = RowReader(row)
    val metricWire = r.text("metric")
    val v = RankedResearcherRow(
      r.text("researcherId"),
      CollaborationMetric.values.find(_.wire == metricWire).orNull,
      r.decimal("value"),
      r.text("windowId"),
      r.text("graphPolicyVersion"),
      r.text("sourceRunId")
    )
    r.result(v)
  }
}

/** Researchers of one window ranked by one metric, highest first, at most `limit` rows. */
final case class RankResearchersQuery(windowId: String, metric: CollaborationMetric, limit: Int)
    extends TypedGraphQuery[RankedResearcherRow] {
  def query: GraphQueryName = GraphQueryName.RankResearchersByMetric
  def parameters: Map[String, GraphValue] = Map(
    "windowId" -> GraphValue.Text(windowId),
    "metric" -> GraphValue.Text(Option(metric).fold("")(_.wire))
  )
  def rowOf(row: GraphRow): Either[String, RankedResearcherRow] = RankedResearcherRow.fromRow(row)
  def mismatch(r: RankedResearcherRow): Option[String] =
    if (r.windowId != windowId) Some(s"window ${r.windowId} is not $windowId")
    else if (r.metric != metric) Some(s"metric ${r.metric.wire} is not ${metric.wire}")
    else None
  override def orderViolation(rows: Vector[RankedResearcherRow]): Option[String] =
    descendingThenId(rows, _.value, _.researcherId)
}

// ---- COMMUNITY_MEMBERS --------------------------------------------------------------------------

/** One member of a community; rows are ordered by `researcherId` ascending. */
final case class CommunityMemberRow(
    researcherId: String,
    communityId: String,
    windowId: String,
    algorithm: String,
    algorithmVersion: String,
    sourceRunId: String
) {
  def toRow: GraphRow = RowWriter(
    "researcherId" -> t(researcherId),
    "communityId" -> t(communityId),
    "windowId" -> t(windowId),
    "algorithm" -> t(algorithm),
    "algorithmVersion" -> t(algorithmVersion),
    "sourceRunId" -> t(sourceRunId)
  )
}

object CommunityMemberRow {
  val columns: Vector[GraphColumnSpec] = Vector(
    GraphColumnSpec("researcherId", GraphValueKind.Text, true),
    GraphColumnSpec("communityId", GraphValueKind.Text, true),
    GraphColumnSpec("windowId", GraphValueKind.Text, true),
    GraphColumnSpec("algorithm", GraphValueKind.Text, true),
    GraphColumnSpec("algorithmVersion", GraphValueKind.Text, true),
    GraphColumnSpec("sourceRunId", GraphValueKind.Text, true)
  )

  given Validator[CommunityMemberRow] = Validator.instance { r =>
    id(r.researcherId, IdKind.Researcher, "researcherId") ++
      id(r.communityId, IdKind.Community, "communityId") ++
      id(r.windowId, IdKind.Window, "windowId") ++
      nonBlank(r.algorithm, "algorithm") ++
      versionLabel(r.algorithmVersion, "algorithmVersion") ++
      runId(r.sourceRunId, "sourceRunId")
  }

  def fromRow(row: GraphRow): Either[String, CommunityMemberRow] = {
    val r = RowReader(row)
    val v = CommunityMemberRow(
      r.text("researcherId"),
      r.text("communityId"),
      r.text("windowId"),
      r.text("algorithm"),
      r.text("algorithmVersion"),
      r.text("sourceRunId")
    )
    r.result(v)
  }
}

final case class CommunityMembersQuery(communityId: String, windowId: String, limit: Int)
    extends TypedGraphQuery[CommunityMemberRow] {
  def query: GraphQueryName = GraphQueryName.CommunityMembers
  def parameters: Map[String, GraphValue] =
    Map("communityId" -> GraphValue.Text(communityId), "windowId" -> GraphValue.Text(windowId))
  def rowOf(row: GraphRow): Either[String, CommunityMemberRow] = CommunityMemberRow.fromRow(row)
  def mismatch(r: CommunityMemberRow): Option[String] =
    if (r.communityId != communityId) Some(s"community ${r.communityId} is not $communityId")
    else if (r.windowId != windowId) Some(s"window ${r.windowId} is not $windowId")
    else None
  override def orderViolation(rows: Vector[CommunityMemberRow]): Option[String] =
    ascendingIds(rows, _.researcherId)
}

// ---- COMMUNITY_SUMMARY_BY_ID --------------------------------------------------------------------

/** The summary of one community; the fields are those of the CommunitySummary record. */
final case class CommunitySummaryRow(
    communityId: String,
    windowId: String,
    size: Long,
    smallestMemberId: String,
    internalEdgeCount: Long,
    internalWeight: Long,
    crossCommunityEdgeCount: Long,
    crossCommunityWeight: Long,
    algorithm: String,
    algorithmVersion: String,
    graphPolicyVersion: String,
    sourceRunId: String
) {
  def toRow: GraphRow = RowWriter(
    "communityId" -> t(communityId),
    "windowId" -> t(windowId),
    "size" -> i(size),
    "smallestMemberId" -> t(smallestMemberId),
    "internalEdgeCount" -> i(internalEdgeCount),
    "internalWeight" -> i(internalWeight),
    "crossCommunityEdgeCount" -> i(crossCommunityEdgeCount),
    "crossCommunityWeight" -> i(crossCommunityWeight),
    "algorithm" -> t(algorithm),
    "algorithmVersion" -> t(algorithmVersion),
    "graphPolicyVersion" -> t(graphPolicyVersion),
    "sourceRunId" -> t(sourceRunId)
  )
}

object CommunitySummaryRow {
  val columns: Vector[GraphColumnSpec] = Vector(
    GraphColumnSpec("communityId", GraphValueKind.Text, true),
    GraphColumnSpec("windowId", GraphValueKind.Text, true),
    GraphColumnSpec("size", GraphValueKind.Integral, true),
    GraphColumnSpec("smallestMemberId", GraphValueKind.Text, true),
    GraphColumnSpec("internalEdgeCount", GraphValueKind.Integral, true),
    GraphColumnSpec("internalWeight", GraphValueKind.Integral, true),
    GraphColumnSpec("crossCommunityEdgeCount", GraphValueKind.Integral, true),
    GraphColumnSpec("crossCommunityWeight", GraphValueKind.Integral, true),
    GraphColumnSpec("algorithm", GraphValueKind.Text, true),
    GraphColumnSpec("algorithmVersion", GraphValueKind.Text, true),
    GraphColumnSpec("graphPolicyVersion", GraphValueKind.Text, true),
    GraphColumnSpec("sourceRunId", GraphValueKind.Text, true)
  )

  given Validator[CommunitySummaryRow] = Validator.instance { r =>
    id(r.communityId, IdKind.Community, "communityId") ++
      id(r.windowId, IdKind.Window, "windowId") ++
      positive(r.size, "size") ++
      id(r.smallestMemberId, IdKind.Researcher, "smallestMemberId") ++
      nonNegative(r.internalEdgeCount, "internalEdgeCount") ++
      nonNegative(r.internalWeight, "internalWeight") ++
      nonNegative(r.crossCommunityEdgeCount, "crossCommunityEdgeCount") ++
      nonNegative(r.crossCommunityWeight, "crossCommunityWeight") ++
      check(
        BigInt(r.internalEdgeCount) <= maxEdges(r.size),
        "internalEdgeCount",
        ErrorCode.Invariant,
        s"at most ${maxEdges(r.size)} edges fit among ${r.size} members"
      ) ++
      nonBlank(r.algorithm, "algorithm") ++
      versionLabel(r.algorithmVersion, "algorithmVersion") ++
      versionLabel(r.graphPolicyVersion, "graphPolicyVersion") ++
      runId(r.sourceRunId, "sourceRunId")
  }

  def fromRow(row: GraphRow): Either[String, CommunitySummaryRow] = {
    val r = RowReader(row)
    val v = CommunitySummaryRow(
      r.text("communityId"),
      r.text("windowId"),
      r.integral("size"),
      r.text("smallestMemberId"),
      r.integral("internalEdgeCount"),
      r.integral("internalWeight"),
      r.integral("crossCommunityEdgeCount"),
      r.integral("crossCommunityWeight"),
      r.text("algorithm"),
      r.text("algorithmVersion"),
      r.text("graphPolicyVersion"),
      r.text("sourceRunId")
    )
    r.result(v)
  }
}

final case class CommunitySummaryQuery(communityId: String, windowId: String)
    extends TypedGraphQuery[CommunitySummaryRow] {
  def query: GraphQueryName = GraphQueryName.CommunitySummaryById
  def limit: Int = 1
  def parameters: Map[String, GraphValue] =
    Map("communityId" -> GraphValue.Text(communityId), "windowId" -> GraphValue.Text(windowId))
  def rowOf(row: GraphRow): Either[String, CommunitySummaryRow] = CommunitySummaryRow.fromRow(row)
  def mismatch(r: CommunitySummaryRow): Option[String] =
    if (r.communityId != communityId) Some(s"community ${r.communityId} is not $communityId")
    else if (r.windowId != windowId) Some(s"window ${r.windowId} is not $windowId")
    else None
  override def orderViolation(rows: Vector[CommunitySummaryRow]): Option[String] =
    atMostOne(rows)
}

// ---- CROSS_COMMUNITY_EDGES_OF_COMMUNITY ---------------------------------------------------------

/**
 * The aggregated ties from `communityId` to one neighbouring community (the CrossCommunityEdge
 * record, seen from one side). Rows are ordered by `totalJointPublications` descending, ties by the
 * smaller `neighbourCommunityId`.
 *
 * @param boundaryResearchers
 *   researchers of `communityId` with at least one such tie
 * @param representativeCoauthorEdgeIds
 *   some of the tie edges (`cae:...`), distinct, sorted, at most coauthorEdgeCount; the evidence
 *   behind the row. Stored as one [[GraphQueries.ListDelimiter]]-delimited TEXT column.
 */
final case class CrossCommunityTieRow(
    communityId: String,
    neighbourCommunityId: String,
    windowId: String,
    coauthorEdgeCount: Long,
    totalJointPublications: Long,
    boundaryResearchers: Long,
    neighbourBoundaryResearchers: Long,
    representativeCoauthorEdgeIds: Vector[String],
    sourceRunId: String
) {
  def toRow: GraphRow = RowWriter(
    "communityId" -> t(communityId),
    "neighbourCommunityId" -> t(neighbourCommunityId),
    "windowId" -> t(windowId),
    "coauthorEdgeCount" -> i(coauthorEdgeCount),
    "totalJointPublications" -> i(totalJointPublications),
    "boundaryResearchers" -> i(boundaryResearchers),
    "neighbourBoundaryResearchers" -> i(neighbourBoundaryResearchers),
    "representativeCoauthorEdgeIds" -> t(
      representativeCoauthorEdgeIds.mkString(GraphQueries.ListDelimiter)
    ),
    "sourceRunId" -> t(sourceRunId)
  )
}

object CrossCommunityTieRow {
  val columns: Vector[GraphColumnSpec] = Vector(
    GraphColumnSpec("communityId", GraphValueKind.Text, true),
    GraphColumnSpec("neighbourCommunityId", GraphValueKind.Text, true),
    GraphColumnSpec("windowId", GraphValueKind.Text, true),
    GraphColumnSpec("coauthorEdgeCount", GraphValueKind.Integral, true),
    GraphColumnSpec("totalJointPublications", GraphValueKind.Integral, true),
    GraphColumnSpec("boundaryResearchers", GraphValueKind.Integral, true),
    GraphColumnSpec("neighbourBoundaryResearchers", GraphValueKind.Integral, true),
    GraphColumnSpec("representativeCoauthorEdgeIds", GraphValueKind.Text, true),
    GraphColumnSpec("sourceRunId", GraphValueKind.Text, true)
  )

  given Validator[CrossCommunityTieRow] = Validator.instance { r =>
    val reps = Option(r.representativeCoauthorEdgeIds).getOrElse(Vector.empty)
    id(r.communityId, IdKind.Community, "communityId") ++
      id(r.neighbourCommunityId, IdKind.Community, "neighbourCommunityId") ++
      check(
        r.communityId != r.neighbourCommunityId,
        "neighbourCommunityId",
        ErrorCode.PairOrder,
        "a community is not its own neighbour"
      ) ++
      id(r.windowId, IdKind.Window, "windowId") ++
      positive(r.coauthorEdgeCount, "coauthorEdgeCount") ++
      check(
        r.totalJointPublications >= r.coauthorEdgeCount,
        "totalJointPublications",
        ErrorCode.Invariant,
        "each edge has at least one joint publication"
      ) ++
      check(
        r.boundaryResearchers >= 1L && r.boundaryResearchers <= r.coauthorEdgeCount &&
          r.neighbourBoundaryResearchers >= 1L &&
          r.neighbourBoundaryResearchers <= r.coauthorEdgeCount,
        "boundaryResearchers",
        ErrorCode.Invariant,
        "boundary researcher counts are between 1 and coauthorEdgeCount"
      ) ++
      nonEmpty(r.representativeCoauthorEdgeIds, "representativeCoauthorEdgeIds") ++
      ids(r.representativeCoauthorEdgeIds, IdKind.CoauthorEdge, "representativeCoauthorEdgeIds") ++
      check(
        reps.distinct == reps && reps == reps.sorted(using Utf8Order.ordering),
        "representativeCoauthorEdgeIds",
        ErrorCode.Invariant,
        "must be distinct and sorted by unsigned UTF-8 byte order"
      ) ++
      check(
        reps.size.toLong <= r.coauthorEdgeCount,
        "representativeCoauthorEdgeIds",
        ErrorCode.Invariant,
        "cannot list more edges than coauthorEdgeCount"
      ) ++
      runId(r.sourceRunId, "sourceRunId")
  }

  def fromRow(row: GraphRow): Either[String, CrossCommunityTieRow] = {
    val r = RowReader(row)
    val v = CrossCommunityTieRow(
      r.text("communityId"),
      r.text("neighbourCommunityId"),
      r.text("windowId"),
      r.integral("coauthorEdgeCount"),
      r.integral("totalJointPublications"),
      r.integral("boundaryResearchers"),
      r.integral("neighbourBoundaryResearchers"),
      r.list("representativeCoauthorEdgeIds"),
      r.text("sourceRunId")
    )
    r.result(v)
  }
}

final case class CrossCommunityEdgesQuery(communityId: String, windowId: String, limit: Int)
    extends TypedGraphQuery[CrossCommunityTieRow] {
  def query: GraphQueryName = GraphQueryName.CrossCommunityEdgesOfCommunity
  def parameters: Map[String, GraphValue] =
    Map("communityId" -> GraphValue.Text(communityId), "windowId" -> GraphValue.Text(windowId))
  def rowOf(row: GraphRow): Either[String, CrossCommunityTieRow] = CrossCommunityTieRow.fromRow(row)
  def mismatch(r: CrossCommunityTieRow): Option[String] =
    if (r.communityId != communityId) Some(s"community ${r.communityId} is not $communityId")
    else if (r.windowId != windowId) Some(s"window ${r.windowId} is not $windowId")
    else None
  override def orderViolation(rows: Vector[CrossCommunityTieRow]): Option[String] =
    descendingThenId(rows, _.totalJointPublications.toDouble, _.neighbourCommunityId)
}

// ---- BRIDGE_RANKING -----------------------------------------------------------------------------

/**
 * One researcher of a bridge ranking. Rows are ordered by `value` descending, ties by the smaller
 * `researcherId`. `degree` is carried next to the measure so that high direct degree is never read
 * as structural bridge importance. For every measure except APPROXIMATE_BETWEENNESS, `value` equals
 * the matching column of the row.
 */
final case class BridgeRankingRow(
    researcherId: String,
    communityId: String,
    windowId: String,
    measure: BridgeRankingMeasure,
    value: Double,
    degree: Long,
    crossCommunityDegree: Long,
    distinctCommunitiesConnected: Long,
    participationCoefficient: Double,
    algorithm: String,
    algorithmVersion: String,
    sourceRunId: String
) {
  def toRow: GraphRow = RowWriter(
    "researcherId" -> t(researcherId),
    "communityId" -> t(communityId),
    "windowId" -> t(windowId),
    "measure" -> t(measure.wire),
    "value" -> d(value),
    "degree" -> i(degree),
    "crossCommunityDegree" -> i(crossCommunityDegree),
    "distinctCommunitiesConnected" -> i(distinctCommunitiesConnected),
    "participationCoefficient" -> d(participationCoefficient),
    "algorithm" -> t(algorithm),
    "algorithmVersion" -> t(algorithmVersion),
    "sourceRunId" -> t(sourceRunId)
  )
}

object BridgeRankingRow {
  val Tolerance = 1e-9

  val columns: Vector[GraphColumnSpec] = Vector(
    GraphColumnSpec("researcherId", GraphValueKind.Text, true),
    GraphColumnSpec("communityId", GraphValueKind.Text, true),
    GraphColumnSpec("windowId", GraphValueKind.Text, true),
    GraphColumnSpec("measure", GraphValueKind.Text, true),
    GraphColumnSpec("value", GraphValueKind.Decimal, true),
    GraphColumnSpec("degree", GraphValueKind.Integral, true),
    GraphColumnSpec("crossCommunityDegree", GraphValueKind.Integral, true),
    GraphColumnSpec("distinctCommunitiesConnected", GraphValueKind.Integral, true),
    GraphColumnSpec("participationCoefficient", GraphValueKind.Decimal, true),
    GraphColumnSpec("algorithm", GraphValueKind.Text, true),
    GraphColumnSpec("algorithmVersion", GraphValueKind.Text, true),
    GraphColumnSpec("sourceRunId", GraphValueKind.Text, true)
  )

  private def expected(r: BridgeRankingRow): Option[Double] = r.measure match {
    case BridgeRankingMeasure.ParticipationCoefficient => Some(r.participationCoefficient)
    case BridgeRankingMeasure.CrossCommunityDegree => Some(r.crossCommunityDegree.toDouble)
    case BridgeRankingMeasure.DistinctCommunitiesConnected =>
      Some(r.distinctCommunitiesConnected.toDouble)
    case _ => None
  }

  given Validator[BridgeRankingRow] = Validator.instance { r =>
    id(r.researcherId, IdKind.Researcher, "researcherId") ++
      id(r.communityId, IdKind.Community, "communityId") ++
      id(r.windowId, IdKind.Window, "windowId") ++
      present(r.measure, "measure") ++
      finite(r.value, "value") ++
      check(r.value >= 0.0, "value", ErrorCode.NumericRange, s"must be >= 0, got ${r.value}") ++
      nonNegative(r.degree, "degree") ++
      nonNegative(r.crossCommunityDegree, "crossCommunityDegree") ++
      nonNegative(r.distinctCommunitiesConnected, "distinctCommunitiesConnected") ++
      check(
        r.distinctCommunitiesConnected <= r.crossCommunityDegree &&
          r.crossCommunityDegree <= r.degree,
        "crossCommunityDegree",
        ErrorCode.Invariant,
        "requires distinctCommunitiesConnected <= crossCommunityDegree <= degree"
      ) ++
      finite(r.participationCoefficient, "participationCoefficient") ++
      check(
        r.participationCoefficient >= 0.0 && r.participationCoefficient <= 1.0,
        "participationCoefficient",
        ErrorCode.NumericRange,
        s"must be in [0, 1], got ${r.participationCoefficient}"
      ) ++
      (if (r.measure == null) ok
       else
         expected(r).toVector.flatMap(e =>
           check(
             math.abs(e - r.value) <= Tolerance,
             "value",
             ErrorCode.Invariant,
             s"must equal the row's ${r.measure.wire} column ($e)"
           )
         )) ++
      nonBlank(r.algorithm, "algorithm") ++
      versionLabel(r.algorithmVersion, "algorithmVersion") ++
      runId(r.sourceRunId, "sourceRunId")
  }

  def fromRow(row: GraphRow): Either[String, BridgeRankingRow] = {
    val r = RowReader(row)
    val measureWire = r.text("measure")
    val v = BridgeRankingRow(
      r.text("researcherId"),
      r.text("communityId"),
      r.text("windowId"),
      BridgeRankingMeasure.fromWire(measureWire).orNull,
      r.decimal("value"),
      r.integral("degree"),
      r.integral("crossCommunityDegree"),
      r.integral("distinctCommunitiesConnected"),
      r.decimal("participationCoefficient"),
      r.text("algorithm"),
      r.text("algorithmVersion"),
      r.text("sourceRunId")
    )
    r.result(v)
  }
}

final case class BridgeRankingQuery(windowId: String, measure: BridgeRankingMeasure, limit: Int)
    extends TypedGraphQuery[BridgeRankingRow] {
  def query: GraphQueryName = GraphQueryName.BridgeRanking
  def parameters: Map[String, GraphValue] = Map(
    "windowId" -> GraphValue.Text(windowId),
    "measure" -> GraphValue.Text(Option(measure).fold("")(_.wire))
  )
  def rowOf(row: GraphRow): Either[String, BridgeRankingRow] = BridgeRankingRow.fromRow(row)
  def mismatch(r: BridgeRankingRow): Option[String] =
    if (r.windowId != windowId) Some(s"window ${r.windowId} is not $windowId")
    else if (r.measure != measure) Some(s"measure ${r.measure.wire} is not ${measure.wire}")
    else None
  override def orderViolation(rows: Vector[BridgeRankingRow]): Option[String] =
    descendingThenId(rows, _.value, _.researcherId)
}

// ---- COMPONENT_OF_RESEARCHER --------------------------------------------------------------------

/** The connected component of one researcher; the fields are those of ConnectedComponent. */
final case class ComponentRow(
    componentId: String,
    researcherId: String,
    windowId: String,
    size: Long,
    edgeCount: Long,
    isLargest: Boolean,
    graphPolicyVersion: String,
    sourceRunId: String
) {
  def toRow: GraphRow = RowWriter(
    "componentId" -> t(componentId),
    "researcherId" -> t(researcherId),
    "windowId" -> t(windowId),
    "size" -> i(size),
    "edgeCount" -> i(edgeCount),
    "isLargest" -> f(isLargest),
    "graphPolicyVersion" -> t(graphPolicyVersion),
    "sourceRunId" -> t(sourceRunId)
  )
}

object ComponentRow {
  val columns: Vector[GraphColumnSpec] = Vector(
    GraphColumnSpec("componentId", GraphValueKind.Text, true),
    GraphColumnSpec("researcherId", GraphValueKind.Text, true),
    GraphColumnSpec("windowId", GraphValueKind.Text, true),
    GraphColumnSpec("size", GraphValueKind.Integral, true),
    GraphColumnSpec("edgeCount", GraphValueKind.Integral, true),
    GraphColumnSpec("isLargest", GraphValueKind.Flag, true),
    GraphColumnSpec("graphPolicyVersion", GraphValueKind.Text, true),
    GraphColumnSpec("sourceRunId", GraphValueKind.Text, true)
  )

  given Validator[ComponentRow] = Validator.instance { r =>
    id(r.componentId, IdKind.Component, "componentId") ++
      id(r.researcherId, IdKind.Researcher, "researcherId") ++
      id(r.windowId, IdKind.Window, "windowId") ++
      positive(r.size, "size") ++
      nonNegative(r.edgeCount, "edgeCount") ++
      check(
        r.size < 1L ||
          (BigInt(r.edgeCount) >= BigInt(r.size - 1L) && BigInt(r.edgeCount) <= maxEdges(r.size)),
        "edgeCount",
        ErrorCode.Invariant,
        s"a connected component of ${r.size} researchers has between ${r.size - 1} and " +
          s"${maxEdges(r.size)} edges, got ${r.edgeCount}"
      ) ++
      versionLabel(r.graphPolicyVersion, "graphPolicyVersion") ++
      runId(r.sourceRunId, "sourceRunId")
  }

  def fromRow(row: GraphRow): Either[String, ComponentRow] = {
    val r = RowReader(row)
    val v = ComponentRow(
      r.text("componentId"),
      r.text("researcherId"),
      r.text("windowId"),
      r.integral("size"),
      r.integral("edgeCount"),
      r.flag("isLargest"),
      r.text("graphPolicyVersion"),
      r.text("sourceRunId")
    )
    r.result(v)
  }
}

final case class ComponentOfResearcherQuery(researcherId: String, windowId: String)
    extends TypedGraphQuery[ComponentRow] {
  def query: GraphQueryName = GraphQueryName.ComponentOfResearcher
  def limit: Int = 1
  def parameters: Map[String, GraphValue] =
    Map("researcherId" -> GraphValue.Text(researcherId), "windowId" -> GraphValue.Text(windowId))
  def rowOf(row: GraphRow): Either[String, ComponentRow] = ComponentRow.fromRow(row)
  def mismatch(r: ComponentRow): Option[String] =
    if (r.researcherId != researcherId) Some(s"researcher ${r.researcherId} is not $researcherId")
    else if (r.windowId != windowId) Some(s"window ${r.windowId} is not $windowId")
    else None
  override def orderViolation(rows: Vector[ComponentRow]): Option[String] = atMostOne(rows)
}

// ---- COMPONENT_SUMMARY_BY_WINDOW ----------------------------------------------------------------

/** The component statistics of one window; the fields are those of ComponentSummary. */
final case class ComponentSummaryRow(
    windowId: String,
    researcherCount: Long,
    componentCount: Long,
    largestComponentId: Option[String],
    largestComponentSize: Long,
    largestComponentFraction: Double,
    singletonCount: Long,
    graphPolicyVersion: String,
    sourceRunId: String
) {
  def toRow: GraphRow = RowWriter(
    "windowId" -> t(windowId),
    "researcherCount" -> i(researcherCount),
    "componentCount" -> i(componentCount),
    "largestComponentId" -> largestComponentId.flatMap(t),
    "largestComponentSize" -> i(largestComponentSize),
    "largestComponentFraction" -> d(largestComponentFraction),
    "singletonCount" -> i(singletonCount),
    "graphPolicyVersion" -> t(graphPolicyVersion),
    "sourceRunId" -> t(sourceRunId)
  )
}

object ComponentSummaryRow {
  val Tolerance = 1e-9

  val columns: Vector[GraphColumnSpec] = Vector(
    GraphColumnSpec("windowId", GraphValueKind.Text, true),
    GraphColumnSpec("researcherCount", GraphValueKind.Integral, true),
    GraphColumnSpec("componentCount", GraphValueKind.Integral, true),
    GraphColumnSpec("largestComponentId", GraphValueKind.Text, false),
    GraphColumnSpec("largestComponentSize", GraphValueKind.Integral, true),
    GraphColumnSpec("largestComponentFraction", GraphValueKind.Decimal, true),
    GraphColumnSpec("singletonCount", GraphValueKind.Integral, true),
    GraphColumnSpec("graphPolicyVersion", GraphValueKind.Text, true),
    GraphColumnSpec("sourceRunId", GraphValueKind.Text, true)
  )

  given Validator[ComponentSummaryRow] = Validator.instance { r =>
    val n = r.researcherCount
    val expectedFraction = if (n == 0L) 0.0 else r.largestComponentSize.toDouble / n
    id(r.windowId, IdKind.Window, "windowId") ++
      nonNegative(n, "researcherCount") ++
      nonNegative(r.componentCount, "componentCount") ++
      nonNegative(r.largestComponentSize, "largestComponentSize") ++
      nonNegative(r.singletonCount, "singletonCount") ++
      optId(r.largestComponentId, IdKind.Component, "largestComponentId") ++
      check(
        Option(r.largestComponentId).flatten.isDefined == (n > 0L),
        "largestComponentId",
        ErrorCode.Invariant,
        "must be present exactly when researcherCount > 0"
      ) ++
      check(
        r.componentCount <= n && r.largestComponentSize <= n && r.singletonCount <= r.componentCount,
        "componentCount",
        ErrorCode.Invariant,
        "counts cannot exceed researcherCount, singletons cannot exceed componentCount"
      ) ++
      finite(r.largestComponentFraction, "largestComponentFraction") ++
      check(
        math.abs(r.largestComponentFraction - expectedFraction) <= Tolerance,
        "largestComponentFraction",
        ErrorCode.Invariant,
        s"must equal largestComponentSize / researcherCount = $expectedFraction"
      ) ++
      versionLabel(r.graphPolicyVersion, "graphPolicyVersion") ++
      runId(r.sourceRunId, "sourceRunId")
  }

  def fromRow(row: GraphRow): Either[String, ComponentSummaryRow] = {
    val r = RowReader(row)
    val v = ComponentSummaryRow(
      r.text("windowId"),
      r.integral("researcherCount"),
      r.integral("componentCount"),
      r.optText("largestComponentId"),
      r.integral("largestComponentSize"),
      r.decimal("largestComponentFraction"),
      r.integral("singletonCount"),
      r.text("graphPolicyVersion"),
      r.text("sourceRunId")
    )
    r.result(v)
  }
}

final case class ComponentSummaryQuery(windowId: String)
    extends TypedGraphQuery[ComponentSummaryRow] {
  def query: GraphQueryName = GraphQueryName.ComponentSummaryByWindow
  def limit: Int = 1
  def parameters: Map[String, GraphValue] = Map("windowId" -> GraphValue.Text(windowId))
  def rowOf(row: GraphRow): Either[String, ComponentSummaryRow] = ComponentSummaryRow.fromRow(row)
  def mismatch(r: ComponentSummaryRow): Option[String] =
    if (r.windowId != windowId) Some(s"window ${r.windowId} is not $windowId") else None
  override def orderViolation(rows: Vector[ComponentSummaryRow]): Option[String] = atMostOne(rows)
}

// ---- TEMPORAL_METRIC_COMPARISON -----------------------------------------------------------------

/**
 * How one researcher changed between two windows; the fields are those of WindowDelta. Deltas are
 * `next - previous` and are present exactly when `presence` is BOTH; an arrival or a departure has
 * no delta. Absent values are absent columns.
 */
final case class TemporalComparisonRow(
    researcherId: String,
    previousWindowId: String,
    nextWindowId: String,
    presence: WindowPresence,
    distinctCoauthorsDelta: Option[Long],
    averageCoauthorsPerPaperDelta: Option[Double],
    maxCoauthorsPerPaperDelta: Option[Long],
    participationCoefficientDelta: Option[Double],
    crossCommunityDegreeDelta: Option[Long],
    componentSizePrevious: Option[Long],
    componentSizeNext: Option[Long],
    inclusionRule: String,
    sourceRunId: String
) {
  def toRow: GraphRow = RowWriter(
    "researcherId" -> t(researcherId),
    "previousWindowId" -> t(previousWindowId),
    "nextWindowId" -> t(nextWindowId),
    "presence" -> t(presence.wire),
    "distinctCoauthorsDelta" -> distinctCoauthorsDelta.flatMap(i),
    "averageCoauthorsPerPaperDelta" -> averageCoauthorsPerPaperDelta.flatMap(d),
    "maxCoauthorsPerPaperDelta" -> maxCoauthorsPerPaperDelta.flatMap(i),
    "participationCoefficientDelta" -> participationCoefficientDelta.flatMap(d),
    "crossCommunityDegreeDelta" -> crossCommunityDegreeDelta.flatMap(i),
    "componentSizePrevious" -> componentSizePrevious.flatMap(i),
    "componentSizeNext" -> componentSizeNext.flatMap(i),
    "inclusionRule" -> t(inclusionRule),
    "sourceRunId" -> t(sourceRunId)
  )
}

object TemporalComparisonRow {
  val columns: Vector[GraphColumnSpec] = Vector(
    GraphColumnSpec("researcherId", GraphValueKind.Text, true),
    GraphColumnSpec("previousWindowId", GraphValueKind.Text, true),
    GraphColumnSpec("nextWindowId", GraphValueKind.Text, true),
    GraphColumnSpec("presence", GraphValueKind.Text, true),
    GraphColumnSpec("distinctCoauthorsDelta", GraphValueKind.Integral, false),
    GraphColumnSpec("averageCoauthorsPerPaperDelta", GraphValueKind.Decimal, false),
    GraphColumnSpec("maxCoauthorsPerPaperDelta", GraphValueKind.Integral, false),
    GraphColumnSpec("participationCoefficientDelta", GraphValueKind.Decimal, false),
    GraphColumnSpec("crossCommunityDegreeDelta", GraphValueKind.Integral, false),
    GraphColumnSpec("componentSizePrevious", GraphValueKind.Integral, false),
    GraphColumnSpec("componentSizeNext", GraphValueKind.Integral, false),
    GraphColumnSpec("inclusionRule", GraphValueKind.Text, true),
    GraphColumnSpec("sourceRunId", GraphValueKind.Text, true)
  )

  private def presentWhen(defined: Boolean, expected: Boolean, path: String): Errors =
    check(
      defined == expected,
      path,
      if (expected) ErrorCode.Missing else ErrorCode.Invariant,
      if (expected) "is required for this presence" else "must be absent for this presence"
    )

  given Validator[TemporalComparisonRow] = Validator.instance { r =>
    val both = r.presence == WindowPresence.Both
    id(r.researcherId, IdKind.Researcher, "researcherId") ++
      id(r.previousWindowId, IdKind.Window, "previousWindowId") ++
      id(r.nextWindowId, IdKind.Window, "nextWindowId") ++
      (if (!IdKind.Window.isValid(r.previousWindowId) || !IdKind.Window.isValid(r.nextWindowId))
         ok
       else
         WindowPairKey
           .of(r.previousWindowId, r.nextWindowId)
           .left
           .toOption
           .toVector
           .flatMap(e => check(false, "nextWindowId", ErrorCode.TimeWindow, e))) ++
      present(r.presence, "presence") ++
      (if (r.presence == null) ok
       else
         presentWhen(r.distinctCoauthorsDelta.isDefined, both, "distinctCoauthorsDelta") ++
           presentWhen(
             r.averageCoauthorsPerPaperDelta.isDefined,
             both,
             "averageCoauthorsPerPaperDelta"
           ) ++
           presentWhen(r.maxCoauthorsPerPaperDelta.isDefined, both, "maxCoauthorsPerPaperDelta") ++
           presentWhen(
             r.participationCoefficientDelta.isDefined,
             both,
             "participationCoefficientDelta"
           ) ++
           presentWhen(r.crossCommunityDegreeDelta.isDefined, both, "crossCommunityDegreeDelta") ++
           presentWhen(
             r.componentSizePrevious.isDefined,
             r.presence != WindowPresence.NextOnly,
             "componentSizePrevious"
           ) ++
           presentWhen(
             r.componentSizeNext.isDefined,
             r.presence != WindowPresence.PrevOnly,
             "componentSizeNext"
           )) ++
      r.averageCoauthorsPerPaperDelta.toVector.flatMap(
        finite(_, "averageCoauthorsPerPaperDelta")
      ) ++
      r.participationCoefficientDelta.toVector.flatMap(v =>
        finite(v, "participationCoefficientDelta") ++
          check(
            v >= -1.0 && v <= 1.0,
            "participationCoefficientDelta",
            ErrorCode.NumericRange,
            s"must be in [-1, 1], got $v"
          )
      ) ++
      r.componentSizePrevious.toVector.flatMap(positive(_, "componentSizePrevious")) ++
      r.componentSizeNext.toVector.flatMap(positive(_, "componentSizeNext")) ++
      versionLabel(r.inclusionRule, "inclusionRule") ++
      runId(r.sourceRunId, "sourceRunId")
  }

  def fromRow(row: GraphRow): Either[String, TemporalComparisonRow] = {
    val r = RowReader(row)
    val presenceWire = r.text("presence")
    val v = TemporalComparisonRow(
      r.text("researcherId"),
      r.text("previousWindowId"),
      r.text("nextWindowId"),
      WindowPresence.values.find(_.wire == presenceWire).orNull,
      r.optIntegral("distinctCoauthorsDelta"),
      r.optDecimal("averageCoauthorsPerPaperDelta"),
      r.optIntegral("maxCoauthorsPerPaperDelta"),
      r.optDecimal("participationCoefficientDelta"),
      r.optIntegral("crossCommunityDegreeDelta"),
      r.optIntegral("componentSizePrevious"),
      r.optIntegral("componentSizeNext"),
      r.text("inclusionRule"),
      r.text("sourceRunId")
    )
    r.result(v)
  }
}

final case class TemporalComparisonQuery(
    researcherId: String,
    previousWindowId: String,
    nextWindowId: String
) extends TypedGraphQuery[TemporalComparisonRow] {
  def query: GraphQueryName = GraphQueryName.TemporalMetricComparison
  def limit: Int = 1
  def parameters: Map[String, GraphValue] = Map(
    "researcherId" -> GraphValue.Text(researcherId),
    "previousWindowId" -> GraphValue.Text(previousWindowId),
    "nextWindowId" -> GraphValue.Text(nextWindowId)
  )
  def rowOf(row: GraphRow): Either[String, TemporalComparisonRow] =
    TemporalComparisonRow.fromRow(row)
  def mismatch(r: TemporalComparisonRow): Option[String] =
    if (r.researcherId != researcherId) Some(s"researcher ${r.researcherId} is not $researcherId")
    else if (r.previousWindowId != previousWindowId || r.nextWindowId != nextWindowId)
      Some(s"window pair ${r.previousWindowId}_${r.nextWindowId} is not the requested pair")
    else None
  override def orderViolation(rows: Vector[TemporalComparisonRow]): Option[String] =
    atMostOne(rows)
}

// ---- Declarations shared by the runtime queries -------------------------------------------------

object GraphQueries {

  /**
   * Separator of a list carried in one TEXT column. Equal to the storage adapter's delimiter for
   * supporting record IDs; no stable identifier contains a space.
   */
  val ListDelimiter = " "

  /** The declared result columns of a runtime query; empty for the Phase 7 queries. */
  def columns(query: GraphQueryName): Vector[GraphColumnSpec] = query match {
    case GraphQueryName.RankResearchersByMetric => RankedResearcherRow.columns
    case GraphQueryName.CommunityMembers => CommunityMemberRow.columns
    case GraphQueryName.CommunitySummaryById => CommunitySummaryRow.columns
    case GraphQueryName.CrossCommunityEdgesOfCommunity => CrossCommunityTieRow.columns
    case GraphQueryName.BridgeRanking => BridgeRankingRow.columns
    case GraphQueryName.ComponentOfResearcher => ComponentRow.columns
    case GraphQueryName.ComponentSummaryByWindow => ComponentSummaryRow.columns
    case GraphQueryName.TemporalMetricComparison => TemporalComparisonRow.columns
    case _ => Vector.empty
  }

  /** Queries every plan operation may use: a researcher's node. */
  private val common: Vector[GraphQueryName] = Vector(GraphQueryName.ResearcherById)

  /**
   * The reviewed allowlist from plan operation to the named graph queries it may run. A runtime
   * planner selects queries only from this list; an operation outside it runs no graph query.
   */
  def allowedFor(operation: QueryOperation): Vector[GraphQueryName] = common ++ (operation match {
    case QueryOperation.CoauthorBreadth | QueryOperation.MaxTeamSize =>
      Vector(GraphQueryName.RankResearchersByMetric, GraphQueryName.ResearcherMetricsById)
    case QueryOperation.DirectCollaboration =>
      Vector(
        GraphQueryName.CoauthorEdgeBetween,
        GraphQueryName.CoauthorsOfResearcher,
        GraphQueryName.WorksSupportingCoauthorEdge
      )
    case QueryOperation.ShortestPath =>
      Vector(
        GraphQueryName.ShortestCoauthorPath,
        GraphQueryName.EdgeById,
        GraphQueryName.WorksSupportingCoauthorEdge
      )
    case QueryOperation.Components =>
      Vector(GraphQueryName.ComponentOfResearcher, GraphQueryName.ComponentSummaryByWindow)
    case QueryOperation.Communities =>
      Vector(
        GraphQueryName.CommunityMembers,
        GraphQueryName.CommunitySummaryById,
        GraphQueryName.CrossCommunityEdgesOfCommunity
      )
    case QueryOperation.BridgeResearchers =>
      Vector(
        GraphQueryName.BridgeRanking,
        GraphQueryName.CommunitySummaryById,
        GraphQueryName.CrossCommunityEdgesOfCommunity
      )
    case QueryOperation.TemporalChange =>
      Vector(GraphQueryName.TemporalMetricComparison, GraphQueryName.ResearcherMetricsById)
    case QueryOperation.Topics | QueryOperation.Institutions => Vector(GraphQueryName.NodeById)
    case QueryOperation.EvidenceLookup =>
      Vector(
        GraphQueryName.NodeById,
        GraphQueryName.EdgeById,
        GraphQueryName.WorksSupportingCoauthorEdge
      )
  })

  /** True when `query` is on the allowlist of at least one of `operations`. */
  def isAllowed(query: GraphQueryName, operations: Vector[QueryOperation]): Boolean =
    operations.exists(op => allowedFor(op).contains(query))

  /** The window-pair key of a temporal comparison, for logging and evidence anchors. */
  def pairKey(q: TemporalComparisonQuery): Either[String, String] =
    WindowPairKey.of(q.previousWindowId, q.nextWindowId)

  /** True when `s` is a well-formed window ID, for planners that build a typed query. */
  def isWindowId(s: String): Boolean = StableIds.parseWindowId(s).isDefined
}
