package scholarchain.spark

import org.apache.spark.rdd.RDD
import org.apache.spark.storage.StorageLevel

import scala.util.control.NonFatal

import scholarchain.core.ids.CanonicalPair
import scholarchain.core.json.{Json, Utf8Order}
import scholarchain.core.model.{CoauthorEdge, Provenance, PublicationTeam, SourceRef}

/** Explicit parameters for a reproducible graph-construction run. */
final case class GraphBuildConfig(
    windowStartYear: Int,
    windowEndYear: Int,
    policyVersion: String,
    pipelineRunId: String,
    codeVersion: Option[String]
) {
  require(windowStartYear <= windowEndYear, "windowStartYear must be <= windowEndYear")
  require(policyVersion != null && policyVersion.trim.nonEmpty, "policyVersion must be non-empty")
  require(pipelineRunId != null && pipelineRunId.trim.nonEmpty, "pipelineRunId must be non-empty")
}

/**
 * Rejected JSONL row, retained so malformed or unsupported upstream data is never dropped silently.
 */
final case class RejectedTeamLine(lineNumber: Long, rawLine: String, reason: String)

/** Counts are observed from input and output RDD actions, not estimated from file size. */
final case class GraphBuildCounts(
    inputLines: Long,
    rejectedLines: Long,
    outsideWindowTeams: Long,
    publications: Long,
    authorIds: Long,
    authorMentions: Long,
    publicationPairOccurrences: Long,
    coauthorEdges: Long
)

/**
 * Spark graph result. The returned RDDs are persisted so callers can write/inspect them without
 * repeating the JSON decode and pair-aggregation work; call `release()` when finished.
 */
final class GraphBuildResult private[spark] (
    val edges: RDD[CoauthorEdge],
    val rejected: RDD[RejectedTeamLine],
    val counts: GraphBuildCounts,
    private val cachedInput: RDD[String]
) {
  def release(): Unit = {
    edges.unpersist(blocking = false)
    rejected.unpersist(blocking = false)
    cachedInput.unpersist(blocking = false)
  }
}

private final case class PairEvidence(
    workYears: Map[String, Set[Int]],
    sources: Set[SourceRef]
)

private final case class ParsedTeam(lineNumber: Long, rawLine: String, team: PublicationTeam)

/**
 * Consumes S05 JSONL envelopes of the form `{"type":"publication-team","record":...}` emitted after
 * accepted identity links. It does not parse DBLP XML or infer person identity. One consolidated
 * edge is emitted for each canonical researcher pair in the configured closed year window.
 */
object CoauthorGraphBuilder {
  val TransformationId = "spark.coauthor-graph"
  val TransformationVersion = "v1"

  def fromJsonLines(lines: RDD[String], config: GraphBuildConfig): GraphBuildResult = {
    val cachedLines = lines.persist(StorageLevel.MEMORY_AND_DISK)
    val indexed = cachedLines.zipWithIndex().map { case (line, index) => (index + 1L, line) }
    val decoded = indexed
      .map { case (lineNumber, line) =>
        decodeEnvelope(line) match {
          case Right(team) => Right(ParsedTeam(lineNumber, line, team))
          case Left(reason) => Left(RejectedTeamLine(lineNumber, line, reason))
        }
      }
      .persist(StorageLevel.MEMORY_AND_DISK)

    val duplicateChecked = decoded
      .flatMap(_.toOption)
      .map(record => record.team.workId -> record)
      .groupByKey()
      .flatMap { case (workId, records) =>
        val groupedRecords = records.toVector.sortBy(_.lineNumber)
        if (groupedRecords.size == 1) Iterator(Right(groupedRecords.head.team))
        else
          groupedRecords.iterator.map(record =>
            Left(
              RejectedTeamLine(
                record.lineNumber,
                record.rawLine,
                s"duplicate PublicationTeam for workId $workId"
              )
            )
          )
      }
      .persist(StorageLevel.MEMORY_AND_DISK)
    val rejected = (
      decoded.flatMap(_.left.toOption) ++ duplicateChecked.flatMap(_.left.toOption)
    ).persist(StorageLevel.MEMORY_AND_DISK)
    val validTeams = duplicateChecked.flatMap(_.toOption).persist(StorageLevel.MEMORY_AND_DISK)
    val selectedTeams = validTeams
      .filter(t => t.year >= config.windowStartYear && t.year <= config.windowEndYear)
      .persist(StorageLevel.MEMORY_AND_DISK)

    val inputCount = cachedLines.count()
    val rejectedCount = rejected.count()
    val validCount = validTeams.count()
    val selectedCount = selectedTeams.count()
    val publicationCount = selectedTeams.map(_.workId).distinct().count()
    val authorCount = selectedTeams.flatMap(_.researcherIds).distinct().count()
    val mentionCount = selectedTeams.map(_.mentionCount.toLong).fold(0L)(_ + _)

    val pairEvidence = selectedTeams
      .flatMap { team =>
        val authors = team.researcherIds.distinct.sorted(using Utf8Order.ordering)
        for {
          i <- authors.indices
          j <- (i + 1) until authors.size
          pair <- CanonicalPair.ordered(authors(i), authors(j)).toOption
        } yield (
          (pair.a, pair.b),
          PairEvidence(Map(team.workId -> Set(team.year)), team.provenance.sources.toSet)
        )
      }
      .persist(StorageLevel.MEMORY_AND_DISK)

    val rawPairCount = pairEvidence.count()
    val grouped = pairEvidence.reduceByKey { (left, right) =>
      val years = (left.workYears.keySet ++ right.workYears.keySet).iterator.map { workId =>
        workId -> (left.workYears
          .getOrElse(workId, Set.empty) ++ right.workYears.getOrElse(workId, Set.empty))
      }.toMap
      PairEvidence(years, left.sources ++ right.sources)
    }

    val edges = grouped
      .map { case ((authorA, authorB), evidence) =>
        val conflictingYearWork = evidence.workYears.collectFirst {
          case (workId, years) if years.size != 1 => workId
        }
        require(
          conflictingYearWork.isEmpty,
          s"conflicting publication years for ${conflictingYearWork.getOrElse("")}"
        )
        val workYears = evidence.workYears.toVector
          .map { case (workId, years) => workId -> years.head }
          .sortBy(_._1)(using Utf8Order.ordering)
        val sourceRefs = evidence.sources.toVector.sorted(using SourceRef.ordering)
        val provenance = Provenance
          .create(
            sourceRefs,
            config.pipelineRunId,
            TransformationId,
            TransformationVersion,
            config.codeVersion
          )
          .fold(errors => throw new IllegalArgumentException(errors.message), identity)
        CoauthorEdge
          .create(
            authorA,
            authorB,
            config.windowStartYear,
            config.windowEndYear,
            config.policyVersion,
            workYears.size.toLong,
            workYears.map(_._2).min,
            workYears.map(_._2).max,
            workYears.map(_._1),
            None,
            provenance
          )
          .fold(errors => throw new IllegalArgumentException(errors.message), identity)
      }
      .persist(StorageLevel.MEMORY_AND_DISK)

    val edgeCount = edges.count()
    val counts = GraphBuildCounts(
      inputCount,
      rejectedCount,
      validCount - selectedCount,
      publicationCount,
      authorCount,
      mentionCount,
      rawPairCount,
      edgeCount
    )
    decoded.unpersist(blocking = false)
    duplicateChecked.unpersist(blocking = false)
    validTeams.unpersist(blocking = false)
    selectedTeams.unpersist(blocking = false)
    pairEvidence.unpersist(blocking = false)
    new GraphBuildResult(edges, rejected, counts, cachedLines)
  }

  private def decodeEnvelope(line: String): Either[String, PublicationTeam] =
    try
      ujson.read(line) match
        case envelope: ujson.Obj if envelope.value.keySet == Set("type", "record") =>
          envelope.value.get("type") match
            case Some(ujson.Str("publication-team")) =>
              Json.decode[PublicationTeam](ujson.write(envelope("record"))).left.map(_.message)
            case Some(ujson.Str(other)) => Left(s"unsupported envelope type '$other'")
            case _ => Left("envelope field 'type' must be a string")
        case _: ujson.Obj => Left("envelope must contain exactly 'type' and 'record'")
        case _ => Left("envelope must be a JSON object")
    catch case NonFatal(error) => Left(Option(error.getMessage).getOrElse(error.toString))
}
