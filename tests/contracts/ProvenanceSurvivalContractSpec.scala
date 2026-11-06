package scholarchain.contracts

import scala.collection.mutable

import org.apache.spark.sql.SparkSession
import org.scalatest.funsuite.AnyFunSuite
import scholarchain.contracts.RealPipeline.Run
import scholarchain.core.ids.StableIds
import scholarchain.core.model.*
import upickle.default.ReadWriter

/**
 * Provenance survival across the Hadoop -> ER -> Spark boundaries, audited on the real pipeline
 * output of [[RealPipeline]] (checked-in DBLP sample, and the small synthetic `rich` input).
 *
 * Sampling rule (deterministic, no randomness): the rows of a table are sorted by a stable key and
 * every ceil(n / 150)-th row is taken, so at most 150 rows per table. The inputs here are small, so
 * the stride is 1 and the audit is a census; the sample size per table is printed by each test
 * through `info`. The semantic-summary, metric and edge audits recompute their expectations from
 * the J09 export and the ER assignment file, not from Spark's own tables.
 */
final class ProvenanceSurvivalContractSpec extends AnyFunSuite {
  private lazy val spark: SparkSession = SparkConsumerSupport.newSession("provenance-contract")
  private val Cap = 150

  private def runs: Seq[Run] = Seq(RealPipeline.sample, RealPipeline.rich)

  private def sample[A](xs: Vector[A])(key: A => String): Vector[A] = {
    val sorted = xs.sortBy(key)
    val stride = math.max(1, math.ceil(sorted.size.toDouble / Cap).toInt)
    sorted.zipWithIndex.collect { case (x, i) if i % stride == 0 => x }
  }

  /** Everything the J09 export and the ER file say, recomputed in plain Scala. */
  private final class Truth(val r: Run) {
    val works: Map[String, WorkRecord] =
      RealPipeline.exportRecords[WorkRecord](r, ExportFamily.Work).map(w => w.workId -> w).toMap
    val mentions: Vector[AuthorMention] =
      RealPipeline.exportRecords[AuthorMention](r, ExportFamily.AuthorMention)
    val mentionIds: Set[String] = mentions.map(_.mentionId).toSet
    val researcherOf: Map[String, String] =
      RealPipeline
        .jsonl[ClusterAssignment](r.assignmentFile)
        .map(a => a.mentionId -> a.researcherId)
        .toMap
    val sourceIds: Set[(String, String, String)] =
      works.values
        .flatMap(_.provenance.sources)
        .map(s => (s.datasetId, s.datasetVersion, s.recordId))
        .toSet
    val snapshotPointer: String = s"j09-export:${r.hadoopRunId}"

    /** work id -> distinct researchers on it (the resolved team). */
    val team: Map[String, Set[String]] =
      mentions.groupBy(_.workId).view.mapValues(_.map(m => researcherOf(m.mentionId)).toSet).toMap
    def authors(workId: String, researcher: String): Boolean =
      mentions.exists(m => m.workId == workId && researcherOf(m.mentionId) == researcher)
    def recordIds(p: Provenance): Set[String] = p.sources.map(_.recordId).toSet
  }

  private val truths = mutable.Map.empty[String, Truth]
  private def truth(r: Run): Truth = truths.getOrElseUpdate(r.name, new Truth(r))

  private def tbl[A: ReadWriter](r: Run, t: OutputTable): Vector[A] =
    RealPipeline.table[A](spark, r, t)

  private def checkRunAndSnapshot(tr: Truth, label: String, p: Provenance): Unit = {
    assert(p.pipelineRunId == tr.r.sparkRunId, s"$label pipelineRunId ${p.pipelineRunId}")
    assert(p.transformationId.nonEmpty && p.transformationVersion.nonEmpty, label)
    assert(p.sources.nonEmpty, s"$label has no source")
    assert(
      p.sources.forall(s => s.datasetId == "dblp" && s.datasetVersion == "2026-11-01"),
      s"$label source dataset/version"
    )
  }

  test("every Spark run carries its own run id; it is neither the Hadoop nor the ER run id") {
    for (r <- runs) {
      assert(r.sparkRunId != r.hadoopRunId && r.sparkRunId != RealPipeline.ErRunId, r.name)
      assert(r.result.manifest.runId == r.sparkRunId, r.name)
      val in = r.result.manifest.inputs
      assert(
        in.exists(_.producerRunId == r.hadoopRunId),
        s"${r.name}: manifest lacks the Hadoop run"
      )
      assert(
        in.exists(_.producerRunId == RealPipeline.ErRunId),
        s"${r.name}: manifest lacks the ER run"
      )
    }
  }

  test(
    "COAUTHORED_WITH edge -> supporting works -> mentions -> assigned researchers, all present in the J09 export"
  ) {
    for (r <- runs) {
      val tr = truth(r)
      val all = tbl[CoauthorEdge](r, OutputTable.CoauthorEdges)
      val picked = sample(all)(e => e.edgeId)
      info(
        s"${r.name}: CoauthorEdge rows=${all.size} audited=${picked.size} (stride ${math.max(1, math.ceil(all.size.toDouble / Cap).toInt)})"
      )
      assert(picked.nonEmpty, r.name)
      picked.foreach { e =>
        val label = s"${r.name} edge ${e.edgeId}"
        checkRunAndSnapshot(tr, label, e.provenance)
        assert(
          e.provenance.sources.forall(s =>
            tr.sourceIds((s.datasetId, s.datasetVersion, s.recordId))
          ),
          s"$label: a source record is not in the export"
        )
        assert(e.representativeWorkIds.nonEmpty && e.supportingWorksRef.isEmpty, label)
        assert(
          e.representativeWorkIds.distinct.size == e.jointPublicationCount.toInt,
          s"$label joint count"
        )
        val supportSources = e.representativeWorkIds.flatMap { w =>
          assert(tr.works.contains(w), s"$label: supporting work $w not in the export")
          val y = tr.works(w).year.getOrElse(fail(s"$label: supporting work $w has no year"))
          assert(
            y >= e.windowStartYear && y <= e.windowEndYear,
            s"$label: work $w outside the window"
          )
          Seq(e.researcherA, e.researcherB).foreach { rid =>
            assert(tr.authors(w, rid), s"$label: $rid has no assigned mention on $w")
          }
          tr.recordIds(tr.works(w).provenance)
        }.toSet
        assert(
          tr.recordIds(e.provenance) == supportSources,
          s"$label: edge sources differ from its works' sources"
        )
        val years = e.representativeWorkIds.map(w => tr.works(w).year.get)
        assert(e.firstCollaborationYear == years.min && e.lastCollaborationYear == years.max, label)
      }
    }
  }

  test(
    "graph COAUTHORED_WITH edge rows point at an existing coauthor edge and at export works, with the Spark run id"
  ) {
    for (r <- runs) {
      val tr = truth(r)
      val ce = tbl[CoauthorEdge](r, OutputTable.CoauthorEdges).map(e => e.edgeId -> e).toMap
      val ge = tbl[GraphEdge](r, OutputTable.Edges).filter(_.edgeType == EdgeType.CoauthoredWith)
      val picked = sample(ge)(_.edgeId)
      info(s"${r.name}: GraphEdge COAUTHORED_WITH rows=${ge.size} audited=${picked.size}")
      assert(ge.size == ce.size, s"${r.name}: graph edge rows differ from coauthor edge rows")
      picked.foreach { g =>
        val label = s"${r.name} graph edge ${g.edgeId}"
        checkRunAndSnapshot(tr, label, g.provenance)
        val e =
          ce.getOrElse(g.properties("coauthorEdgeId"), fail(s"$label: coauthorEdgeId unresolved"))
        assert(g.fromId == e.researcherA && g.toId == e.researcherB, label)
        assert(g.supportingRecordIds.toSet == e.representativeWorkIds.toSet, label)
        assert(g.supportingRecordIds.forall(tr.works.contains), label)
        assert(tr.recordIds(g.provenance).subsetOf(tr.recordIds(e.provenance)), label)
      }
    }
  }

  test(
    "researcher metrics carry the Spark run, source records of the export, and equal an independent P/C/T/M recompute"
  ) {
    for (r <- runs) {
      val tr = truth(r)
      val metrics = tbl[ResearcherMetrics](r, OutputTable.ResearcherMetrics)
      var audited = 0
      r.windows.foreach { w =>
        val inWin = tr.works.values
          .filter(x => x.year.exists(y => y >= w.startYear && y <= w.endYear))
          .filter(x => tr.team.contains(x.workId)) // a work with no author mention has no team
          .toVector
        val teams = inWin.map(x => x.workId -> tr.team(x.workId)).toMap
        val expected = teams.values.flatten.toSet.map { rid =>
          val mine = teams.filter(_._2.contains(rid))
          val tc = mine.view.mapValues(_.size - 1).toMap
          val mx = tc.values.max
          rid -> (
            mine.size.toLong,
            mine.values.flatten.toSet.size.toLong - 1L,
            tc.values.sum.toLong,
            mx.toLong,
            tc.filter(_._2 == mx).keys.toVector.sorted
          )
        }.toMap
        val rows =
          metrics.filter(m => m.windowStartYear == w.startYear && m.windowEndYear == w.endYear)
        assert(
          rows.map(_.researcherId).toSet == expected.keySet,
          s"${r.name} ${w.label}: researcher set"
        )
        assert(rows.size == expected.size, s"${r.name} ${w.label}: duplicate metric rows")
        sample(rows)(_.researcherId).foreach { m =>
          audited += 1
          val label = s"${r.name} ${w.label} ${m.researcherId}"
          checkRunAndSnapshot(tr, label, m.provenance)
          assert(
            m.provenance.sources.forall(s =>
              tr.sourceIds((s.datasetId, s.datasetVersion, s.recordId))
            ),
            label
          )
          val (p, c, t, mx, ids) = expected(m.researcherId)
          assert(m.publicationCount == p && m.distinctCoauthorCount == c, s"$label P/C")
          assert(
            m.totalCoauthorOccurrences == t && m.maximumCoauthorsOnOnePaper == mx,
            s"$label T/M"
          )
          assert(m.maximumTeamWorkIds == ids, s"$label work ids responsible for M")
          assert(
            m.maximumTeamWorkIds.forall(w2 =>
              tr.works.contains(w2) && tr.authors(w2, m.researcherId)
            ),
            label
          )
          assert(m.graphPolicyVersion == r.cfg.graphPolicyVersion, label)
        }
      }
      info(s"${r.name}: ResearcherMetrics rows=${metrics.size} audited=$audited")
    }
  }

  test(
    "semantic summaries: Spark run id, policy statement, and every sourceRecordId exists in Spark's own output tables"
  ) {
    for (r <- runs) {
      val tr = truth(r)
      val universe: Set[String] =
        tbl[CanonicalResearcher](r, OutputTable.CanonicalResearchers).map(_.researcherId).toSet ++
          tbl[WorkRecord](r, OutputTable.Works).map(_.workId) ++
          tbl[ConnectedComponent](r, OutputTable.Components).map(_.componentId) ++
          tbl[CommunitySummary](r, OutputTable.CommunitySummaries).map(_.communityId) ++
          tbl[PathEvidence](r, OutputTable.PathEvidence).map(_.pathId) ++
          tbl[CoauthorEdge](r, OutputTable.CoauthorEdges).map(_.edgeId)
      val metrics = tbl[ResearcherMetrics](r, OutputTable.ResearcherMetrics)
        .map(m => (m.windowStartYear, m.windowEndYear, m.researcherId) -> m)
        .toMap
      val all = tbl[SemanticSummary](r, OutputTable.SemanticSummaries)
      val picked = sample(all)(_.summaryId)
      val kinds = all.groupBy(_.kind).view.mapValues(_.size).toMap
      info(s"${r.name}: SemanticSummary rows=${all.size} audited=${picked.size} kinds=$kinds")
      assert(
        all.nonEmpty && kinds.contains(SummaryKind.ResearcherProfile) && kinds.contains(
          SummaryKind.Work
        ),
        r.name
      )
      picked.foreach { s =>
        val label = s"${r.name} summary ${s.summaryId} (${s.kind})"
        checkRunAndSnapshot(tr, label, s.provenance)
        assert(s.sourceRecordIds.nonEmpty, s"$label: no source record id")
        s.sourceRecordIds.foreach(id =>
          assert(universe(id), s"$label: sourceRecordId $id is in no Spark output table")
        )
        assert(universe(s.subjectId), s"$label: subject ${s.subjectId} unknown")
        assert(
          s.identityPolicyVersion == RealPipeline.ErPolicy && s.graphPolicyVersion == r.cfg.graphPolicyVersion,
          label
        )
        assert(
          s.text.contains(RealPipeline.ErPolicy) || s.kind == SummaryKind.Work,
          s"$label: policy not stated in text"
        )
        s.kind match {
          case SummaryKind.ResearcherProfile =>
            val w = s.window.getOrElse(fail(s"$label: profile without window"))
            val m = metrics((w.startYear, w.endYear, s.subjectId))
            assert(s.facts("publicationCount") == m.publicationCount.toString, label)
            assert(s.facts("distinctCoauthorCount") == m.distinctCoauthorCount.toString, label)
            assert(
              s.facts("totalCoauthorOccurrences") == m.totalCoauthorOccurrences.toString,
              label
            )
            assert(
              s.facts("maximumCoauthorsOnOnePaper") == m.maximumCoauthorsOnOnePaper.toString,
              label
            )
            s.sourceRecordIds
              .filter(tr.works.contains)
              .foreach(wid =>
                assert(
                  tr.authors(wid, s.subjectId),
                  s"$label: work $wid not authored by the subject"
                )
              )
          case SummaryKind.Work =>
            assert(tr.works.contains(s.subjectId), label)
            assert(s.facts("authorMentions").toInt == tr.works(s.subjectId).authors.size, label)
          case _ => ()
        }
      }
    }
  }

  test(
    "aggregate tables: Spark run id on every record; source is an export record or the documented J09 snapshot pointer (mix reported)"
  ) {
    for (r <- runs) {
      val tr = truth(r)
      val mix = mutable.LinkedHashMap.empty[String, (Int, Int)]
      def audit[A: ReadWriter](t: OutputTable)(p: A => Provenance): Unit = {
        val rows = tbl[A](r, t)
        var recLevel = 0
        var snapshot = 0
        sample(rows)(x => ujson.write(upickle.default.writeJs(x)).hashCode.toString).foreach { x =>
          val prov = p(x)
          checkRunAndSnapshot(tr, s"${r.name} ${t.wire}", prov)
          prov.sources.foreach { s =>
            if (tr.sourceIds((s.datasetId, s.datasetVersion, s.recordId))) recLevel += 1
            else if (s.recordId == tr.snapshotPointer) snapshot += 1
            else
              fail(
                s"${r.name} ${t.wire}: source ${s.recordId} is neither an export record nor ${tr.snapshotPointer}"
              )
          }
        }
        mix(t.wire) = (recLevel, snapshot)
      }
      audit[AuthorshipRecord](OutputTable.Authorships)(_.provenance)
      audit[CanonicalResearcher](OutputTable.CanonicalResearchers)(_.provenance)
      audit[ResearcherMetrics](OutputTable.ResearcherMetrics)(_.provenance)
      audit[ConnectedComponent](OutputTable.Components)(_.provenance)
      audit[ComponentSummary](OutputTable.ComponentSummaries)(_.provenance)
      audit[KCoreSummary](OutputTable.KCoreSummaries)(_.provenance)
      audit[CommunityMembership](OutputTable.CommunityMemberships)(_.provenance)
      audit[CommunitySummary](OutputTable.CommunitySummaries)(_.provenance)
      audit[CrossCommunityEdge](OutputTable.CrossCommunityEdges)(_.provenance)
      audit[BridgeMeasure](OutputTable.BridgeMeasures)(_.provenance)
      audit[PathEvidence](OutputTable.PathEvidence)(_.provenance)
      audit[PathLengthEstimate](OutputTable.PathLengthEstimates)(_.provenance)
      audit[GraphNode](OutputTable.Nodes)(_.provenance)
      audit[GraphEdge](OutputTable.Edges)(_.provenance)
      audit[WindowDelta](OutputTable.TemporalDeltas)(_.provenance)
      audit[WindowPairSummary](OutputTable.TemporalSummaries)(_.provenance)
      info(
        s"${r.name}: source references per table (export-record, snapshot-pointer): " + mix
          .map((k, v) => s"$k=$v")
          .mkString(", ")
      )
      val snapshotOnly = mix.collect { case (k, (0, s)) if s > 0 => k }.toVector
      info(
        s"${r.name}: tables whose provenance is snapshot-level only: ${snapshotOnly.mkString(", ")}"
      )
    }
  }

  test(
    "the Works table is the J09 work export unchanged (producer provenance preserved, not rewritten)"
  ) {
    for (r <- runs) {
      val exported = RealPipeline.exportRecords[WorkRecord](r, ExportFamily.Work).sortBy(_.workId)
      val written = tbl[WorkRecord](r, OutputTable.Works).sortBy(_.workId)
      assert(written == exported, r.name)
      assert(written.forall(_.provenance.pipelineRunId == r.hadoopRunId), r.name)
    }
  }

  test(
    "collaboration paths trace hop by hop: nodes exist, each hop is a coauthor edge of the window, its works support it"
  ) {
    val r = RealPipeline.rich
    val tr = truth(r)
    val edges = tbl[CoauthorEdge](r, OutputTable.CoauthorEdges).map(e => e.edgeId -> e).toMap
    val researchers =
      tbl[CanonicalResearcher](r, OutputTable.CanonicalResearchers).map(_.researcherId).toSet
    val paths = tbl[PathEvidence](r, OutputTable.PathEvidence)
    info(
      s"rich: PathEvidence rows=${paths.size} statuses=${paths.groupBy(_.status).view.mapValues(_.size).toMap}"
    )
    assert(
      paths.nonEmpty,
      "the rich input has components of size >= 3 in some window; no path evidence produced"
    )
    paths.foreach { p =>
      val label = s"path ${p.pathId}"
      checkRunAndSnapshot(tr, label, p.provenance)
      assert(researchers(p.researcherA) && researchers(p.researcherB), label)
      assert(p.nodeIds.forall(researchers), label)
      if (p.status == PathStatus.Found) {
        assert(p.nodeIds.head == p.researcherA && p.nodeIds.last == p.researcherB, label)
        p.hops.foreach { h =>
          val e = edges.getOrElse(
            h.coauthorEdgeId,
            fail(s"$label: hop edge ${h.coauthorEdgeId} not in COAUTHOR_EDGES")
          )
          assert(
            e.windowStartYear == p.windowStartYear && e.windowEndYear == p.windowEndYear,
            label
          )
          assert(Set(e.researcherA, e.researcherB) == Set(h.fromId, h.toId), label)
          assert(
            h.workIds.toSet == e.representativeWorkIds.toSet && h.workIds.forall(tr.works.contains),
            label
          )
        }
      }
    }
    assert(StableIds.isWorkId(tr.works.keys.head))
  }
}
