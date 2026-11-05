package scholarchain.entityresolution

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers

import scholarchain.core.model.{
  BlockDisposition,
  BlockingKeyKind,
  IdentifierScheme,
  MatchOutcome,
  OversizePolicy,
  SourceType
}
import scholarchain.entityresolution.TestSupport.*
import scholarchain.entityresolution.features.{MentionView, NameStats}
import scholarchain.entityresolution.matching.{
  Blocking,
  Clusterer,
  Decisions,
  JsonlSink,
  MemorySink,
  Resolver,
  ResolutionRun
}

class BlockingClusterSpec extends AnyFunSuite with Matchers {

  private val prov = TestSupport0.prov(mention("conf/a/A1", 1, Vector("Ann Lee", "Bo Chen")))

  private def oa(key: String, names: Vector[String], pos: Int = 1, orcid: Option[String] = None) =
    mention(key, pos, names, orcid = orcid, source = SourceType.OpenAlex, dataset = "openalex")

  test("blocking keys come from normalization only and include transliteration variants") {
    val m = mention("conf/a/A1", 1, Vector("Hans Müller", "Bo Chen"))
    Blocking.keysFor(m, BlockingKeyKind.SurnameInitial) should contain allOf (
      "muller|h",
      "mueller|h"
    )
    Blocking.keysFor(m, BlockingKeyKind.SurnameCoauthor).exists(_.endsWith("|chen")) shouldBe true
    Blocking.keysFor(m, BlockingKeyKind.FullNameNormalized) should contain("hans muller")
    Blocking.keysFor(m, BlockingKeyKind.TitleSignature) shouldBe empty
  }

  test("each pair is emitted once, same-work pairs never, and every pair shares a key") {
    val ms = Vector(
      oa("W1", Vector("Ann Lee", "Bo Chen")),
      oa("W2", Vector("Ann Lee", "Cy Dee")),
      oa("W3", Vector("Ann Lee", "Di Eng")),
      oa("W1", Vector("Ann Lee", "Bo Chen"), pos = 2)
    ).sortBy(_.mentionId)
    val res = Blocking.block(ms, policy, prov)
    val pairs = res.pairs.toVector
    val ids = pairs.map(p => Set(p.a.mentionId, p.b.mentionId))
    ids.distinct.size shouldBe ids.size
    pairs.foreach(p => p.a.workId should not be p.b.workId)
    pairs.foreach(p => p.keys should not be empty)
    res.oversize shouldBe empty
  }

  test("an oversize block is recorded, re-blocked by fallback keys, and never silently dropped") {
    val tiny = policy.copy(maxBlockSize = 3)
    // Six "Lee A." mentions: one oversize SURNAME_INITIAL block. Two pairs share a coauthor.
    val ms = (1 to 6)
      .map { i =>
        oa(s"W$i", Vector("Ann Lee", if (i <= 2) "Bo Chen" else s"Person$i X"))
      }
      .toVector
      .sortBy(_.mentionId)
    val res = Blocking.block(ms, tiny, prov)
    val b = res.oversize.find(x => x.keyValue == "lee|a" && x.primary).get
    // The re-blocked members that are still too many are recorded too (never dropped).
    res.oversize.exists(x =>
      !x.primary && x.disposition == BlockDisposition.OversizeBlock
    ) shouldBe true
    b.blockSize shouldBe 6
    b.maxBlockSize shouldBe 3
    b.disposition shouldBe BlockDisposition.OversizeReblocked
    b.policy shouldBe OversizePolicy.FallbackKeys
    b.fallbackKinds shouldBe tiny.fallbackKeyKinds
    b.sampleMemberIds.size should be <= 6
    res.counters("oversize_primary_blocks") should be >= 1L
    val pairs = res.pairs.toVector
    pairs.map(p => (p.a.mentionId, p.b.mentionId)).distinct.size shouldBe pairs.size
    // Only the pair that shares a coauthor surname survives the fallback re-blocking.
    pairs.foreach(_.keys.exists(!_.primary) shouldBe true)
    pairs should not be empty
    pairs.size should be < 15
    // With RECORD_ONLY nothing is re-blocked, but the block is still written.
    val recordOnly = Blocking.block(ms, tiny.copy(oversizePolicy = OversizePolicy.RecordOnly), prov)
    recordOnly.pairs.toVector shouldBe empty
    recordOnly.oversize.forall(_.disposition == BlockDisposition.OversizeBlock) shouldBe true
    recordOnly.oversize.nonEmpty shouldBe true
  }

  test(
    "exact-identifier pairs exist even when names do not block together; huge groups are counted"
  ) {
    val a = mention("conf/a/A1", 1, Vector("Maria Rossi", "X Y"), orcid = Some(Orcid1))
    val b = mention("conf/b/B1", 1, Vector("Maria Bianchi", "Z W"), orcid = Some(Orcid1))
    val (pairs, tooBig) = Blocking.exactIdentifierPairs(Vector(a, b), 10)
    pairs shouldBe Vector((0, 1))
    tooBig shouldBe 0L
    val (none, big) = Blocking.exactIdentifierPairs(Vector(a, b), 1)
    none shouldBe empty
    big shouldBe 1L
  }

  test(
    "accepted pairs are clustered transitively; the cluster ID is a ScholarChain ID, not exact-v1"
  ) {
    val a = oa("W1", Vector("Ann Lee", "X Y"))
    val b = oa("W2", Vector("Ann Lee", "Z W"))
    val c = oa("W3", Vector("Ann Lee", "V U"))
    val ms = Vector(a, b, c).sortBy(_.mentionId)
    val res = Clusterer.cluster(
      ms,
      Vector((ms(0).mentionId, ms(1).mentionId), (ms(1).mentionId, ms(2).mentionId)),
      Vector.empty,
      policy
    )
    val merged = res.clusters.filter(_.members.size > 1)
    merged should have size 1
    merged.head.members.size shouldBe 3
    merged.head.researcherId should startWith("scr:v1:")
    merged.head.researcherId shouldBe Decisions.hypothesisId("er-researcher-v1", ms.head.mentionId)
    merged.head.researcherId shouldBe Decisions.hypothesisId(
      "er-researcher-v1",
      ms.map(_.mentionId).min
    )
    Decisions.hypothesisId("er-researcher-v1", ms.head.mentionId) should not be
      Decisions.hypothesisId("exact-v1", ms.head.mentionId)
    res.assignment.size shouldBe 3
  }

  test("an ORCID shared by the members names the cluster orcid:<iD>") {
    val a = oa("W1", Vector("Ann Lee", "X Y"), orcid = Some(Orcid1))
    val b = oa("W2", Vector("Ann Lee", "Z W"))
    val ms = Vector(a, b).sortBy(_.mentionId)
    val res =
      Clusterer.cluster(ms, Vector((ms(0).mentionId, ms(1).mentionId)), Vector.empty, policy)
    res.clusters.filter(_.members.size > 1).head.researcherId shouldBe s"orcid:$Orcid1"
  }

  test("a component with a rejected pair, two ORCIDs, or one work twice is not merged") {
    val a = oa("W1", Vector("Ann Lee", "X Y"))
    val b = oa("W2", Vector("Ann Lee", "Z W"))
    val c = oa("W3", Vector("Ann Lee", "V U"))
    val ms = Vector(a, b, c).sortBy(_.mentionId)
    val edges = Vector((ms(0).mentionId, ms(1).mentionId), (ms(1).mentionId, ms(2).mentionId))
    val withReject =
      Clusterer.cluster(ms, edges, Vector((ms(0).mentionId, ms(2).mentionId)), policy)
    withReject.clusters.count(_.members.size > 1) shouldBe 0
    withReject.contradicted.head.reasons should contain("REJECTED_OR_CONFLICT_PAIR_INSIDE")
    withReject.clusters should have size 3

    val o1 = oa("W4", Vector("Ann Lee", "X Y"), orcid = Some(Orcid1))
    val o2 = oa("W5", Vector("Ann Lee", "X Y"), orcid = Some(Orcid2))
    val two = Vector(o1, o2).sortBy(_.mentionId)
    Clusterer
      .cluster(two, Vector((two(0).mentionId, two(1).mentionId)), Vector.empty, policy)
      .contradicted
      .head
      .reasons should contain("DIFFERENT_ORCIDS_INSIDE")

    val s1 = oa("W6", Vector("Ann Lee", "Ann Lee"), pos = 1)
    val s2 = oa("W6", Vector("Ann Lee", "Ann Lee"), pos = 2)
    val same = Vector(s1, s2).sortBy(_.mentionId)
    Clusterer
      .cluster(same, Vector((same(0).mentionId, same(1).mentionId)), Vector.empty, policy)
      .contradicted
      .head
      .reasons should contain("SAME_WORK_INSIDE")
  }

  test(
    "a run: exact-ID conflict is never merged, transitive contradiction becomes CONFLICT decisions"
  ) {
    val conflictA = mention("conf/a/A1", 1, Vector("Alice Brown", "X Y"), orcid = Some(Orcid1))
    val conflictB = mention("conf/b/B1", 1, Vector("Carol White", "Z W"), orcid = Some(Orcid1))
    val sink = new MemorySink
    val summary = ResolutionRun.run(
      Vector(conflictA, conflictB).sortBy(_.mentionId),
      Vector.empty,
      policy,
      cfg,
      Ctx,
      None,
      sink,
      prov
    )
    summary.clusters.clusters.count(_.members.size > 1) shouldBe 0
    val ds = sink.decisions.result()
    ds.map(_.decision) shouldBe Vector(MatchOutcome.Conflict)
    ds.head.policyVersion shouldBe "er-researcher-v1"
    ds.head.rulesFired should contain("EXACT_ID_NAME_INCOMPATIBLE")

    // A=B and B=C accepted by DBLP labels; A and C carry different ORCIDs -> cannot be one person.
    val a = mention("conf/a/A1", 1, Vector("Wei Zhang", "X Y"), orcid = Some(Orcid1))
    val b = mention("conf/b/B1", 1, Vector("Wei Zhang", "Z W"))
    val c = mention("conf/c/C1", 1, Vector("Wei Zhang", "V U"), orcid = Some(Orcid2))
    val s2 = new MemorySink
    val sum2 = ResolutionRun.run(
      Vector(a, b, c).sortBy(_.mentionId),
      Vector.empty,
      policy,
      cfg,
      Ctx,
      None,
      s2,
      prov
    )
    val ds2 = s2.decisions.result()
    ds2.count(_.decision == MatchOutcome.Accepted) shouldBe 0
    sum2.clusters.clusters.count(_.members.size > 1) shouldBe 0
    sum2.clusters.contradicted should not be empty
    ds2.exists(_.rulesFired.contains("TRANSITIVE_CONTRADICTION")) shouldBe true
  }

  test(
    "a run: accepted pairs give cluster assignment decisions that link mentions to the researcher"
  ) {
    val ms = Vector(
      mention("conf/a/A1", 1, Vector("Keqin Li 0001", "X Y")),
      mention("conf/b/B1", 1, Vector("Keqin Li 0001", "Z W")),
      mention("conf/c/C1", 1, Vector("Keqin Li 0001", "V U"))
    ).sortBy(_.mentionId)
    val sink = new MemorySink
    val summary = ResolutionRun.run(ms, Vector.empty, policy, cfg, Ctx, None, sink, prov)
    val ds = sink.decisions.result()
    val cluster = summary.clusters.clusters.filter(_.members.size == 3)
    cluster should have size 1
    val rid = cluster.head.researcherId
    val assignments = ds.filter(_.reasonCodes.contains("CLUSTER_ASSIGNMENT"))
    assignments.map(_.sourceRecordId).toSet shouldBe ms.tail.map(_.mentionId).toSet
    assignments.foreach { d =>
      d.targetId shouldBe Some(rid)
      d.decision shouldBe MatchOutcome.Accepted
      d.features("cluster_size") shouldBe 3.0
      d.policyVersion shouldBe "er-researcher-v1"
    }
    ds.map(_.decisionId).distinct.size shouldBe ds.size
    summary.counters("pair.ACCEPTED.EXACT_ID") shouldBe 3L
    summary.policyDigest should startWith("sha256:")
  }

  test("evaluation is symmetric in argument order and pure") {
    val a = oa("W1", Vector("Ann Lee", "X Y"))
    val b = oa("W2", Vector("Ann Lee", "Z W"))
    Resolver.evaluate(a, b, policy, NameStats.empty, cfg) shouldBe Resolver.evaluate(
      b,
      a,
      policy,
      NameStats.empty,
      cfg
    )
  }

  test("identifier schemes of person IDs come from core ExactIdentifiers") {
    val m: MentionView = mention(
      "W1",
      1,
      Vector("Ann Lee", "X Y"),
      orcid = Some("https://orcid.org/" + Orcid1),
      source = SourceType.OpenAlex,
      dataset = "openalex",
      sourceAuthorId = Some("https://openalex.org/a77")
    )
    m.ids(IdentifierScheme.Orcid) shouldBe Set(Orcid1)
    m.ids(IdentifierScheme.OpenAlex) shouldBe Set("A77")
  }

  test("over-cap exact-identifier groups get an auditable record and the run writes it") {
    val ms = (1 to 4)
      .map(i => mention(s"conf/a/A$i", 1, Vector("Maria Rossi", "X Y"), orcid = Some(Orcid1)))
      .toVector
      .sortBy(_.mentionId)
    val (pairs, over) = Blocking.exactIdentifierPairsAudited(ms, 2)
    pairs shouldBe empty
    over should have size 1
    over.head.identifierScheme shouldBe "ORCID"
    over.head.identifierValue shouldBe Orcid1
    over.head.groupSize shouldBe 4
    over.head.cap shouldBe 2
    over.head.sampleMentionIds shouldBe ms.map(_.mentionId)
    Blocking.exactIdentifierPairs(ms, 2)._2 shouldBe 1L

    val sink = new MemorySink
    val summary = ResolutionRun.run(
      ms.toVector.sortBy(_.mentionId),
      Vector.empty,
      policy,
      cfg,
      Ctx,
      None,
      sink,
      prov,
      2
    )
    summary.counters("exact_identifier_groups_over_cap") shouldBe 1L
    val recs = sink.overCapGroups.result()
    recs should have size 1
    recs.head("groupSize").num shouldBe 4
    recs.head("policyVersion").str shouldBe policy.policyVersion
    recs.head("provenance")("pipelineRunId").str should not be empty

    val dir = java.nio.file.Files.createTempDirectory("overcap")
    val js = new JsonlSink(dir)
    ResolutionRun.run(
      ms.toVector.sortBy(_.mentionId),
      Vector.empty,
      policy,
      cfg,
      Ctx,
      None,
      js,
      prov,
      2
    )
    js.close()
    java.nio.file.Files
      .readAllLines(dir.resolve("exact-identifier-groups-over-cap.jsonl")) should have size 1
  }
}
