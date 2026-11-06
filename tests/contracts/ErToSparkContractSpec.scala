package scholarchain.contracts

import java.nio.file.Files

import org.apache.spark.sql.SparkSession
import org.scalatest.funsuite.AnyFunSuite
import scholarchain.contracts.RealPipeline.Run
import scholarchain.core.ids.StableIds
import scholarchain.core.model.*

/**
 * Cross-module contract: entity resolution (`ResolveMain`, real output) to Spark analytics (real
 * `AnalyticsRun`) over the real Hadoop J09 export. Nothing here is a stand-in: the assignments,
 * decisions, export and Spark tables all come from the producing modules, and every expectation is
 * recomputed in plain Scala from the producer files.
 *
 * Two inputs (see [[RealPipeline]]): `sample` is the checked-in DBLP sample, `rich` a small
 * synthetic DBLP file with merges so both `md:` and `asg:` references occur.
 */
final class ErToSparkContractSpec extends AnyFunSuite {
  private lazy val spark: SparkSession = SparkConsumerSupport.newSession("er-spark-contract")

  private def runs: Seq[Run] = Seq(RealPipeline.sample, RealPipeline.rich)

  private def mentionsOf(r: Run) =
    RealPipeline.exportRecords[AuthorMention](r, ExportFamily.AuthorMention)
  private def assignmentsOf(r: Run) =
    RealPipeline.jsonl[ClusterAssignment](r.assignmentFile)
  private def decisionsOf(r: Run) = RealPipeline.jsonl[MatchDecision](r.decisionFile)

  test("ER -> Spark: every Spark run on the real ER output completes with no invariant failure") {
    for (r <- runs)
      assert(
        r.result.manifest.status == SparkRunStatus.Completed &&
          r.result.manifest.invariantFailures.isEmpty,
        s"${r.name}: ${scholarchain.spark.AnalyticsRun.describe(r.result.manifest.invariantFailures)}"
      )
  }

  test(
    "every mention of the J09 export has exactly one ER assignment and no assignment is an orphan"
  ) {
    for (r <- runs) {
      val mentions = mentionsOf(r)
      val assigns = assignmentsOf(r)
      assert(mentions.nonEmpty, r.name)
      assert(
        mentions.map(_.mentionId).distinct.size == mentions.size,
        s"${r.name}: duplicate mention ids"
      )
      val byMention = assigns.groupBy(_.mentionId)
      assert(byMention.values.forall(_.size == 1), s"${r.name}: a mention has two assignments")
      assert(byMention.keySet == mentions.map(_.mentionId).toSet, s"${r.name}: mention sets differ")
      assert(assigns.size == mentions.size, r.name)
    }
  }

  test("ER run summary counters agree with the assignment file and with Spark input counters") {
    for (r <- runs) {
      val summary = ujson.read(Files.readString(r.erOut.resolve("run-summary.json")))
      val c = summary("counters")
      val assigns = assignmentsOf(r)
      assert(c("assignments_emitted").num.toLong == assigns.size.toLong, r.name)
      assert(
        c("assignments_with_decision").num.toLong == assigns.count(_.decisionId.isDefined).toLong,
        r.name
      )
      assert(c("mentions_distinct").num.toLong == mentionsOf(r).size.toLong, r.name)
      assert(summary("policyVersion").str == RealPipeline.ErPolicy, r.name)
      val k = r.result.manifest.counts
      assert(k("INPUT_RECORDS_CLUSTER_ASSIGNMENT") == assigns.size.toLong, r.name)
      assert(k("ASSIGNMENTS") == assigns.size.toLong, r.name)
      assert(
        k("MENTIONS") == mentionsOf(r).size.toLong && k("MENTIONS_WITHOUT_ASSIGNMENT") == 0L,
        r.name
      )
    }
  }

  test(
    "every non-null decisionId resolves to an ACCEPTED decision about the same mention and researcher"
  ) {
    for (r <- runs) {
      val decisions = decisionsOf(r).map(d => d.decisionId -> d).toMap
      assert(decisions.size == decisionsOf(r).size, s"${r.name}: duplicate decision ids")
      assignmentsOf(r).flatMap(a => a.decisionId.map(a -> _)).foreach { (a, did) =>
        val d = decisions.getOrElse(
          did,
          fail(s"${r.name}: decision $did of ${a.mentionId} not in decisions.jsonl")
        )
        assert(d.decision == MatchOutcome.Accepted, s"${r.name} $did")
        assert(d.sourceRecordId == a.mentionId, s"${r.name} $did sourceRecordId")
        assert(d.targetId.contains(a.researcherId), s"${r.name} $did targetId")
        assert(d.policyVersion == a.identityPolicyVersion, s"${r.name} $did policy")
        assert(a.clusterSize >= 2L, s"${r.name} $did clusterSize")
      }
    }
  }

  test(
    "all ER outputs and Spark inputs carry one identity policy, and assignment provenance names the ER run"
  ) {
    for (r <- runs) {
      val assigns = assignmentsOf(r)
      assert(assigns.map(_.identityPolicyVersion).toSet == Set(RealPipeline.ErPolicy), r.name)
      // the checked-in sample has no candidate pair, so its decision file is legitimately empty
      assert(decisionsOf(r).forall(_.policyVersion == RealPipeline.ErPolicy), r.name)
      assert(assigns.forall(_.provenance.pipelineRunId == RealPipeline.ErRunId), r.name)
      assert(assigns.forall(_.provenance.sources.nonEmpty), r.name)
      assert(r.result.manifest.identityPolicyVersion == RealPipeline.ErPolicy, r.name)
      val in = r.result.manifest.inputs.find(_.name == "cluster-assignment").get
      assert(
        in.producerRunId == RealPipeline.ErRunId && in.identityPolicyVersion.contains(
          RealPipeline.ErPolicy
        ),
        r.name
      )
    }
  }

  test(
    "Spark AuthorshipRecord.matchDecisionId equals ClusterAssignment.referenceId; asg: references recompute independently"
  ) {
    for (r <- runs) {
      val byMention = assignmentsOf(r).map(a => a.mentionId -> a).toMap
      val authorships = RealPipeline.table[AuthorshipRecord](spark, r, OutputTable.Authorships)
      assert(authorships.size == byMention.size, s"${r.name}: authorship count")
      assert(authorships.map(_.mentionId).toSet == byMention.keySet, r.name)
      authorships.foreach { au =>
        val a = byMention(au.mentionId)
        assert(au.matchDecisionId == a.referenceId, s"${r.name} ${au.mentionId}")
        assert(au.researcherId == a.researcherId, s"${r.name} ${au.mentionId} researcher")
        assert(au.identityPolicyVersion == a.identityPolicyVersion, r.name)
        assert(au.matchConfidence == a.confidence, s"${r.name} ${au.mentionId} confidence")
        a.decisionId match {
          case Some(d) => assert(au.matchDecisionId == d && d.startsWith("md:"), r.name)
          case None =>
            val expected = StableIds.unsafe(
              StableIds.clusterAssignmentId(a.identityPolicyVersion, a.mentionId, a.researcherId)
            )
            assert(au.matchDecisionId == expected && expected.startsWith("asg:"), r.name)
            assert(
              a.assignmentId == expected,
              s"${r.name}: ER assignmentId differs from the recompute"
            )
        }
      }
    }
  }

  test(
    "the rich input exercises both reference kinds (md: for non-anchors, asg: for anchors and singletons)"
  ) {
    val a = assignmentsOf(RealPipeline.rich)
    val withDecision = a.count(_.decisionId.isDefined)
    val merged = a.groupBy(_.researcherId).count(_._2.size >= 2)
    info(s"rich: assignments=${a.size} withDecision=$withDecision mergedClusters=$merged")
    assert(
      withDecision >= 1,
      "no merged cluster with a CLUSTER_ASSIGNMENT decision; md: path unexercised"
    )
    assert(a.exists(_.decisionId.isEmpty), "no asg: reference; asg: path unexercised")
    val authorships =
      RealPipeline.table[AuthorshipRecord](spark, RealPipeline.rich, OutputTable.Authorships)
    assert(authorships.exists(_.matchDecisionId.startsWith("md:")))
    assert(authorships.exists(_.matchDecisionId.startsWith("asg:")))
  }

  test(
    "CanonicalResearcher table is exactly the assignment researcher set with the assignment mention counts"
  ) {
    for (r <- runs) {
      val perResearcher =
        assignmentsOf(r).groupBy(_.researcherId).view.mapValues(_.size.toLong).toMap
      val rs = RealPipeline.table[CanonicalResearcher](spark, r, OutputTable.CanonicalResearchers)
      assert(rs.map(_.researcherId).toSet == perResearcher.keySet, r.name)
      assert(rs.size == perResearcher.size, s"${r.name}: duplicate researcher rows")
      rs.foreach(x =>
        assert(x.mentionCount == perResearcher(x.researcherId), s"${r.name} ${x.researcherId}")
      )
      assert(r.result.manifest.counts("RESEARCHERS") == perResearcher.size.toLong, r.name)
    }
  }

  test(
    "Spark coauthor edges equal an independent recompute from J09 pair candidates and ER assignments"
  ) {
    for (r <- runs) {
      val byMention = assignmentsOf(r).map(a => a.mentionId -> a.researcherId).toMap
      def rid(workId: String, pos: Int): String =
        byMention(StableIds.unsafe(StableIds.mentionId(workId, pos)))
      val pairs = RealPipeline.exportRecords[CoauthorPairCandidate](r, ExportFamily.PairCandidate)
      val resolved = pairs.map(p => (rid(p.workId, p.positionA), rid(p.workId, p.positionB), p))
      val selfDropped = resolved.count((a, b, _) => a == b)
      val expected: Map[(String, String), Set[String]] = resolved
        .filter((a, b, _) => a != b)
        .groupBy((a, b, _) => if (a < b) (a, b) else (b, a))
        .view
        .mapValues(_.map(_._3.workId).toSet)
        .toMap
      // the widest window holds every dated work
      val wide = r.windows.maxBy(w => w.endYear - w.startYear)
      val wid = AnalyticsConfigId.of(wide)
      val edges = RealPipeline
        .table[CoauthorEdge](spark, r, OutputTable.CoauthorEdges, Some(wid), onlyScoped = true)
      val actual = edges.map(e => (e.researcherA, e.researcherB) -> e).toMap
      assert(actual.size == edges.size, s"${r.name}: duplicate edge rows")
      assert(actual.keySet == expected.keySet, s"${r.name}: edge pair sets differ")
      expected.foreach { (pair, works) =>
        val e = actual(pair)
        assert(e.representativeWorkIds.toSet == works, s"${r.name} $pair works")
        assert(e.jointPublicationCount == works.size.toLong, s"${r.name} $pair joint")
      }
      assert(r.result.manifest.counts("PAIR_SELF_DROPPED") == selfDropped.toLong, r.name)
      assert(r.result.manifest.counts("PAIR_OCCURRENCES_RAW") == pairs.size.toLong, r.name)
      info(
        s"${r.name}: pairCandidates=${pairs.size} selfDropped=$selfDropped distinctEdges=${expected.size}"
      )
    }
  }

  test(
    "a mention preserved as its own researcher stays unmerged: distinct assignments never share a researcher unless ER merged them"
  ) {
    for (r <- runs) {
      val authorships = RealPipeline.table[AuthorshipRecord](spark, r, OutputTable.Authorships)
      val erClusters =
        assignmentsOf(r).groupBy(_.researcherId).view.mapValues(_.map(_.mentionId).toSet).toMap
      val sparkClusters =
        authorships.groupBy(_.researcherId).view.mapValues(_.map(_.mentionId).toSet).toMap
      assert(
        sparkClusters == erClusters,
        s"${r.name}: Spark merged or split a cluster that ER did not"
      )
    }
  }
}

/** The window id of a core window, for tests (the Spark helper is package-scoped to its config). */
private object AnalyticsConfigId {
  def of(w: TimeWindow): String = scholarchain.spark.AnalyticsConfig.idOf(w)
}
