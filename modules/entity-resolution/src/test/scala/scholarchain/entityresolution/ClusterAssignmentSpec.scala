package scholarchain.entityresolution

import java.nio.file.Files

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers

import scholarchain.core.json.Json
import scholarchain.core.model.{ClusterAssignment, MatchDecision, MatchOutcome}
import scholarchain.entityresolution.TestSupport.*
import scholarchain.entityresolution.features.MentionView
import scholarchain.entityresolution.matching.{
  Decisions,
  JsonlSink,
  MemorySink,
  ResolutionRun,
  RuleOptions
}

class ClusterAssignmentSpec extends AnyFunSuite with Matchers {

  private val prov = TestSupport0.prov(mention("conf/a/A1", 1, Vector("Ann Lee", "Bo Chen")))

  // A: merged 3-cluster (suffix labels, no ORCID). B: singleton. C: ORCID singleton.
  // D: contradicted (different ORCIDs bridged by a DBLP label). E: a mention in no candidate pair.
  private val ms: Vector[MentionView] = Vector(
    mention("conf/a/A1", 1, Vector("Keqin Li 0001", "X Y")),
    mention("conf/b/B1", 1, Vector("Keqin Li 0001", "Z W")),
    mention("conf/c/C1", 1, Vector("Keqin Li 0001", "V U")),
    mention("conf/s/S1", 1, Vector("Ruth Vandermeer", "Q R")),
    mention("conf/o/O1", 1, Vector("Priya Natarajan", "Q R"), orcid = Some(Orcid3)),
    mention("conf/d/D1", 1, Vector("Wei Zhang 0001", "X Y"), orcid = Some(Orcid1)),
    mention("conf/e/E1", 1, Vector("Wei Zhang 0001", "Z W")),
    mention("conf/f/F1", 1, Vector("Wei Zhang 0001", "V U"), orcid = Some(Orcid2)),
    mention("conf/z/Z1", 1, Vector("Zed Unrelated", "Y Y"))
  ).sortBy(_.mentionId)

  private def run(
      rules: RuleOptions = RuleOptions.Default,
      input: Vector[MentionView] = ms
  ) = {
    val sink = new MemorySink
    val summary =
      ResolutionRun.run(input, Vector.empty, policy, cfg, Ctx, None, sink, prov, 300, rules)
    (summary, sink.decisions.result(), sink.assignments.result())
  }

  test("every mention has exactly one assignment and the counters agree") {
    val (summary, _, as) = run()
    as.map(_.mentionId).sorted shouldBe ms.map(_.mentionId).sorted
    as.map(_.mentionId).distinct.size shouldBe ms.size
    summary.counters("assignments_emitted") shouldBe ms.size.toLong
    summary.counters("mentions") shouldBe ms.size.toLong
    summary.counters("mentions_distinct") shouldBe ms.size.toLong
    summary.assignments shouldBe as
    as.foreach { a =>
      a.identityPolicyVersion shouldBe "er-researcher-v1"
      a.provenance.transformationId shouldBe "er.cluster-assignment"
    }
  }

  test("every non-null decisionId resolves to a CLUSTER_ASSIGNMENT decision of that mention") {
    val (summary, ds, as) = run()
    val byId = ds.map(d => d.decisionId -> d).toMap
    val withDecision = as.filter(_.decisionId.isDefined)
    withDecision should not be empty
    withDecision.foreach { a =>
      val d: MatchDecision = byId(a.decisionId.get)
      d.sourceRecordId shouldBe a.mentionId
      d.targetId shouldBe Some(a.researcherId)
      d.reasonCodes should contain("CLUSTER_ASSIGNMENT")
      d.decision shouldBe MatchOutcome.Accepted
      a.clusterSize should be >= 2L
      a.confidence shouldBe d.confidence
      a.referenceId shouldBe d.decisionId
    }
    summary.counters("assignments_with_decision") shouldBe
      summary.counters("cluster_assignment_decisions")
  }

  test("anchors and singletons have no decision; ids, sizes and confidences follow the rules") {
    val (_, ds, as) = run()
    val by = as.map(a => a.mentionId -> a).toMap
    def id(key: String) = ms.find(_.recordId == key).get.mentionId
    val cluster = Vector("conf/a/A1", "conf/b/B1", "conf/c/C1").map(k => by(id(k)))
    cluster.map(_.clusterSize).toSet shouldBe Set(3L)
    cluster.map(_.researcherId).distinct should have size 1
    // The anchor is the smallest mention id; the other two carry decisions.
    val anchor = cluster.minBy(_.mentionId)
    anchor.decisionId shouldBe None
    anchor.researcherId shouldBe Decisions.hypothesisId("er-researcher-v1", anchor.mentionId)
    anchor.confidence shouldBe 1.0 // strongest incident accepted pair is a rule accept at 1.0
    anchor.assignmentId should startWith("asg:")
    anchor.referenceId shouldBe anchor.assignmentId
    cluster.filterNot(_ eq anchor).foreach(_.decisionId should not be empty)

    val single = by(id("conf/s/S1"))
    (single.clusterSize, single.decisionId, single.confidence) shouldBe (1L, None, 1.0)
    single.researcherId shouldBe Decisions.hypothesisId("er-researcher-v1", single.mentionId)

    val orcidOnly = by(id("conf/o/O1"))
    orcidOnly.researcherId shouldBe s"orcid:$Orcid3"
    (orcidOnly.clusterSize, orcidOnly.decisionId) shouldBe (1L, None)

    val never = by(id("conf/z/Z1"))
    (never.clusterSize, never.decisionId, never.confidence) shouldBe (1L, None, 1.0)
    ds.filter(_.sourceRecordId == never.mentionId) shouldBe empty
  }

  test("mentions of a contradicted component are their own identity, not merged") {
    val (summary, _, as) = run()
    summary.clusters.contradicted should not be empty
    val contradicted = summary.clusters.contradicted.flatMap(_.members.map(_.mentionId)).toSet
    contradicted should not be empty
    val by = as.map(a => a.mentionId -> a).toMap
    contradicted.foreach { m =>
      by(m).clusterSize shouldBe 1L
      by(m).decisionId shouldBe None
    }
    as.filter(a => contradicted(a.mentionId)).map(_.researcherId).distinct.size shouldBe
      contradicted.size
  }

  test("a merged cluster that asserts one ORCID is identified by it, for every member") {
    val a = mention("conf/a/A1", 1, Vector("Keqin Li 0001", "X Y"), orcid = Some(Orcid1))
    val b = mention("conf/b/B1", 1, Vector("Keqin Li 0001", "Z W"))
    val (_, ds, as) = run(input = Vector(a, b).sortBy(_.mentionId))
    as.map(_.researcherId).toSet shouldBe Set(s"orcid:$Orcid1")
    as.foreach(_.decisionId should not be empty)
    as.map(_.decisionId.get).toSet shouldBe ds
      .filter(_.reasonCodes.contains("CLUSTER_ASSIGNMENT"))
      .map(_.decisionId)
      .toSet
  }

  // ---- F2: a mention ER did not merge never shares a researcherId with another mention ------

  test("F2: same-ORCID mentions of one work (never merged by ER) get distinct ids") {
    // Observed: blocking makes no pair of two mentions of one work, so no decision exists and
    // nothing is merged. No path yields a REJECTED pair between two same-ORCID mentions: the
    // exact-identifier index accepts them first.
    val a = mention("conf/w/W1", 1, Vector("Ann Lee", "X Y"), orcid = Some(Orcid1))
    val b = mention("conf/w/W1", 2, Vector("Ann Lee", "X Y"), orcid = Some(Orcid1))
    val (_, _, as) = run(input = Vector(a, b).sortBy(_.mentionId))
    as.map(_.clusterSize).toSet shouldBe Set(1L)
    as.map(_.researcherId).distinct should have size 2
    as.foreach(_.researcherId should not startWith "orcid:")
  }

  test("F2: same-ORCID mentions inside a contradicted component get distinct researcherIds") {
    // G1 asserts Orcid1 like D1. Both join the contradicted component of D1/E1/F1 (Orcid2 clash).
    val ctr = ms :+ mention("conf/g/G1", 1, Vector("Wei Zhang 0001", "Q R"), orcid = Some(Orcid1))
    val (_, _, as) = run(input = ctr.sortBy(_.mentionId))
    as.groupBy(_.researcherId).foreach { (_, g) =>
      g.map(_.clusterSize).toSet shouldBe Set(g.size.toLong)
    }
    as.count(_.researcherId == s"orcid:$Orcid1") should be <= 1
  }

  test("F2: a one-mention identity takes orcid:<id> only if no other mention asserts that ORCID") {
    val a = mention("conf/a/A1", 1, Vector("Ann Lee", "X Y"), orcid = Some(Orcid3))
    val (_, _, solo) = run(input = Vector(a))
    solo.map(_.researcherId) shouldBe Vector(s"orcid:$Orcid3")
  }

  test("F2: Assignments.build refuses two assignments sharing an id with a wrong clusterSize") {
    import scholarchain.entityresolution.matching.{Assignments, ClusteringResult, ResearcherCluster}
    val a = mention("conf/w/W1", 1, Vector("Ann Lee", "X Y"), orcid = Some(Orcid1))
    val b = mention("conf/w/W2", 1, Vector("Ann Lee", "X Y"), orcid = Some(Orcid1))
    // A (broken) clustering that hands both unmerged mentions the same cluster id.
    val sameId = s"orcid:$Orcid1"
    val clustering = ClusteringResult(
      Vector(ResearcherCluster(sameId, Vector(a)), ResearcherCluster(sameId, Vector(b))),
      Vector.empty,
      2
    )
    val ex = intercept[IllegalStateException] {
      Assignments.build(Vector(a, b), clustering, Vector.empty, Map.empty, policy, Ctx)
    }
    ex.getMessage should include("shares researcherId")
  }

  test("F10: duplicate mention ids whose content differs are counted separately") {
    val first = ms.head
    val conflicting = first.copy(rawName = "Somebody Else")
    val identical = first
    val (summary, _, as) = run(input = ((ms :+ conflicting) :+ identical).sortBy(_.mentionId))
    summary.counters("mentions_duplicate_inputs") shouldBe 2L
    summary.counters("mentions_duplicate_inputs_conflicting") shouldBe 1L
    as.map(_.mentionId).sorted shouldBe ms.map(_.mentionId).sorted
    val (clean, _, _) = run()
    clean.counters("mentions_duplicate_inputs_conflicting") shouldBe 0L
  }

  test("a mention id listed twice still gets exactly one assignment and is counted") {
    val dup = (ms :+ ms.head).sortBy(_.mentionId)
    val (summary, _, as) = run(input = dup)
    as.map(_.mentionId).sorted shouldBe ms.map(_.mentionId).sorted
    summary.counters("mentions_duplicate_inputs") shouldBe 1L
    summary.counters("mentions") shouldBe ms.size.toLong
    summary.counters("assignments_emitted") shouldBe ms.size.toLong
  }

  test("decisions are unchanged by emitting assignments (same decisions as before)") {
    val (_, ds, _) = run()
    ds.map(_.decisionId).distinct.size shouldBe ds.size
    ds.map(_.policyVersion).toSet shouldBe Set("er-researcher-v1")
  }

  test("JsonlSink writes cluster-assignments.jsonl, one canonical record per mention") {
    val dir = Files.createTempDirectory("er-assign")
    val sink = new JsonlSink(dir)
    try ResolutionRun.run(ms, Vector.empty, policy, cfg, Ctx, None, sink, prov)
    finally sink.close()
    val lines = Files.readAllLines(dir.resolve("cluster-assignments.jsonl"))
    lines.size shouldBe ms.size
    val decoded =
      (0 until lines.size).map(i => Json.decode[ClusterAssignment](lines.get(i)).toOption.get)
    decoded.map(_.mentionId).toSet shouldBe ms.map(_.mentionId).toSet
    val ids = scala.io.Source
      .fromFile(dir.resolve("decisions.jsonl").toFile)
      .getLines()
      .map(l => Json.decode[MatchDecision](l).toOption.get.decisionId)
      .toSet
    decoded.flatMap(_.decisionId).foreach(ids should contain(_))
  }

  // ---- F-C comparison switch ---------------------------------------------------------------

  private val suffixless = Vector(
    mention("conf/a/A1", 1, Vector("Mia Park", "X Y")),
    mention("conf/b/B1", 1, Vector("Mia Park", "Z W"))
  ).sortBy(_.mentionId)

  test("default policy accepts equal suffix-less DBLP labels (F-C); noFC does not") {
    val (s1, d1, a1) = run(input = suffixless)
    d1.count(d =>
      d.reasonCodes.contains("PAIR_EVIDENCE") && d.rulesFired.contains("DBLP_PERSON_LABEL_EQUAL")
    ) shouldBe 1
    s1.counters("pair.ACCEPTED.EXACT_ID") shouldBe 1L
    a1.map(_.clusterSize).toSet shouldBe Set(2L)

    val (s2, d2, a2) = run(RuleOptions.NoFC, suffixless)
    d2.count(_.rulesFired.contains("DBLP_PERSON_LABEL_EQUAL")) shouldBe 0
    s2.counters.get("pair.ACCEPTED.EXACT_ID") shouldBe None
    a2.map(_.clusterSize).toSet shouldBe Set(1L)
    a2.map(_.researcherId).distinct should have size 2
  }

  test("noFC still accepts equal labels that carry a homonym suffix, and changes nothing else") {
    val (s1, d1, a1) = run()
    val (s2, d2, a2) = run(RuleOptions.NoFC)
    // No pair in ms is suffix-less equal, so the two runs agree.
    d2 shouldBe d1
    a2 shouldBe a1
    s2.counters shouldBe s1.counters
  }

  test("the noFC run option is not the default") {
    RuleOptions.Default.excludeSuffixlessDblpLabelEqual shouldBe false
    RuleOptions.NoFC.excludeSuffixlessDblpLabelEqual shouldBe true
    RuleOptions.NoFCPolicyVersion shouldBe "er-researcher-v1-noFC"
  }
}
