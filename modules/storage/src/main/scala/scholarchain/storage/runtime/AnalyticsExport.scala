package scholarchain.storage.runtime

import scholarchain.core.model.*
import scholarchain.core.ports.{StorageError, StorageResult, TableRowSourcePort}
import scholarchain.storage.load.RunScope
import upickle.default.ReadWriter

/**
 * Reads the tables the local runtime reads serve from ONE Spark export run: the eight analytic
 * tables behind the runtime graph queries ([[AnalyticsReadModel]]) and the canonical researchers
 * and authorships behind the researcher directory
 * ([[scholarchain.storage.directory.LocalResearcherDirectory]]).
 *
 * READ ONLY, RUN SCOPED. Every reference must name `sourceRunId` in its path
 * ([[RunScope.checkAll]]), so rows of another run, such as the Phase 6 runs 0003 to 0009 with stale
 * identifiers, are refused before any row is read. Every row is decoded through its core codec, so
 * a row whose identifier does not match its own content is refused and counted, never served.
 */
object AnalyticsExport {

  /** The logical resource name in errors. */
  val Resource = "analytics-export"

  /** The tables this reader takes from a manifest; any other reference is ignored. */
  val Tables: Vector[OutputTable] = Vector(
    OutputTable.ResearcherMetrics,
    OutputTable.Components,
    OutputTable.ComponentSummaries,
    OutputTable.CommunityMemberships,
    OutputTable.CommunitySummaries,
    OutputTable.CrossCommunityEdges,
    OutputTable.BridgeMeasures,
    OutputTable.TemporalDeltas,
    OutputTable.CoauthorEdges,
    OutputTable.Nodes,
    OutputTable.CanonicalResearchers,
    OutputTable.Authorships
  )

  /**
   * What one table reference gave.
   *
   * @param rowsRejected
   *   rows read and refused (decode or contract failure, or a metrics row whose own years do not
   *   name the reference's window); `rejections` is a bounded sample of them
   */
  final case class TableRead(
      table: OutputTable,
      windowId: Option[String],
      rowsRead: Long,
      rowsRejected: Long,
      rejections: Vector[LoadRejection]
  )

  /** The decoded rows of one export run, and what each reference gave. */
  final case class Loaded(
      sourceRunId: String,
      tables: AnalyticsTables,
      researchers: Vector[CanonicalResearcher],
      authorships: Vector[AuthorshipRecord],
      reads: Vector[TableRead]
  ) {
    def rowsRead: Long = reads.map(_.rowsRead).sum
    def rowsRejected: Long = reads.map(_.rowsRejected).sum
  }

  /** The directory version of an export run, as the researcher directory reports it. */
  def directoryVersionOf(sourceRunId: String): String = s"spark-export:$sourceRunId"

  private def decode[A: ReadWriter](
      source: TableRowSourcePort,
      ref: OutputTableRef
  ): StorageResult[(Vector[A], TableRead)] =
    source.read(ref).flatMap { stream =>
      try
        TableRowSourcePort
          .decodeAll[A](stream)
          .map(d =>
            d.rows -> TableRead(
              ref.table,
              ref.windowId,
              d.rowsRead,
              d.rowsRead - d.rows.size.toLong,
              d.rejections
            )
          )
      finally stream.close()
    }

  /** Metrics rows whose own years name another window than the reference are refused. */
  private def inWindow(
      rows: Vector[ResearcherMetrics],
      read: TableRead
  ): (Vector[ResearcherMetrics], TableRead) =
    read.windowId match {
      case None => rows -> read
      case Some(window) =>
        val (kept, other) =
          rows.partition(m => AnalyticsReadModel.windowIdOf(m).toOption.contains(window))
        val refusals = other.zipWithIndex.map((m, i) =>
          LoadRejection(
            i.toLong,
            Option(m.researcherId),
            LoadRejectionReason.ValidationFailure,
            SafeText.sanitize(
              s"the metrics years ${m.windowStartYear}-${m.windowEndYear} do not name the " +
                s"reference window $window"
            )
          )
        )
        kept -> read.copy(
          rowsRejected = read.rowsRejected + other.size.toLong,
          rejections = (read.rejections ++ refusals).take(LoadReport.MaxRejectionSamples)
        )
    }

  /** Reads every reference of [[Tables]] among `refs`, after the run-scope check of all of them. */
  def read(
      source: TableRowSourcePort,
      sourceRunId: String,
      refs: Vector[OutputTableRef]
  ): StorageResult[Loaded] =
    if (source == null) Left(StorageError.invalidRequest(Resource, "the row source is missing"))
    else {
      val selected =
        Option(refs).getOrElse(Vector.empty).filter(r => r != null && Tables.contains(r.table))
      RunScope.checkAll(Resource, sourceRunId, selected).flatMap { _ =>
        selected.foldLeft[StorageResult[Loaded]](
          Right(Loaded(sourceRunId, AnalyticsTables(), Vector.empty, Vector.empty, Vector.empty))
        ) { (acc, ref) =>
          acc.flatMap { l =>
            val t = l.tables
            ref.table match {
              case OutputTable.ResearcherMetrics =>
                decode[ResearcherMetrics](source, ref).map { (rows, r) =>
                  val (kept, checked) = inWindow(rows, r)
                  l.copy(tables = t.copy(metrics = t.metrics ++ kept), reads = l.reads :+ checked)
                }
              case OutputTable.Components =>
                decode[ConnectedComponent](source, ref).map((rows, r) =>
                  l.copy(tables = t.copy(components = t.components ++ rows), reads = l.reads :+ r)
                )
              case OutputTable.ComponentSummaries =>
                decode[ComponentSummary](source, ref).map((rows, r) =>
                  l.copy(
                    tables = t.copy(componentSummaries = t.componentSummaries ++ rows),
                    reads = l.reads :+ r
                  )
                )
              case OutputTable.CommunityMemberships =>
                decode[CommunityMembership](source, ref).map((rows, r) =>
                  l.copy(tables = t.copy(memberships = t.memberships ++ rows), reads = l.reads :+ r)
                )
              case OutputTable.CommunitySummaries =>
                decode[CommunitySummary](source, ref).map((rows, r) =>
                  l.copy(
                    tables = t.copy(communitySummaries = t.communitySummaries ++ rows),
                    reads = l.reads :+ r
                  )
                )
              case OutputTable.CrossCommunityEdges =>
                decode[CrossCommunityEdge](source, ref).map((rows, r) =>
                  l.copy(
                    tables = t.copy(crossCommunityEdges = t.crossCommunityEdges ++ rows),
                    reads = l.reads :+ r
                  )
                )
              case OutputTable.BridgeMeasures =>
                decode[BridgeMeasure](source, ref).map((rows, r) =>
                  l.copy(
                    tables = t.copy(bridgeMeasures = t.bridgeMeasures ++ rows),
                    reads = l.reads :+ r
                  )
                )
              case OutputTable.TemporalDeltas =>
                decode[WindowDelta](source, ref).map((rows, r) =>
                  l.copy(
                    tables = t.copy(windowDeltas = t.windowDeltas ++ rows),
                    reads = l.reads :+ r
                  )
                )
              case OutputTable.CoauthorEdges =>
                decode[CoauthorEdge](source, ref).map((rows, r) =>
                  l.copy(
                    tables = t.copy(coauthorEdges = t.coauthorEdges ++ rows),
                    reads = l.reads :+ r
                  )
                )
              case OutputTable.Nodes =>
                decode[GraphNode](source, ref).map((rows, r) =>
                  l.copy(tables = t.copy(nodes = t.nodes ++ rows), reads = l.reads :+ r)
                )
              case OutputTable.CanonicalResearchers =>
                decode[CanonicalResearcher](source, ref).map((rows, r) =>
                  l.copy(researchers = l.researchers ++ rows, reads = l.reads :+ r)
                )
              case OutputTable.Authorships =>
                decode[AuthorshipRecord](source, ref).map((rows, r) =>
                  l.copy(authorships = l.authorships ++ rows, reads = l.reads :+ r)
                )
              case other =>
                Left(StorageError.invalidRequest(Resource, s"${other.wire} is not read here"))
            }
          }
        }
      }
    }
}
