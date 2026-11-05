package scholarchain.hadoop.team

import org.scalatest.funsuite.AnyFunSuite
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.hadoop.common.*
import scholarchain.hadoop.extract.DblpRecordParser
import scholarchain.hadoop.testkit.Fx

/**
 * Hand-checkable pair generation: papers of 1, 2, 3, 5 authors, a repeated author, a giant team.
 */
final class PairExpansionSpec extends AnyFunSuite {
  private val cfg = Fx.cfg(large = 30, max = 100)

  private def work(
      id: String,
      names: Seq[String],
      orcids: Map[Int, String] = Map.empty
  ): WorkLine = {
    val xml = new StringBuilder(s"""<article key="journals/t/$id">""")
    names.zipWithIndex.foreach { case (n, i) =>
      val o = orcids.get(i + 1).map(v => s""" orcid="$v"""").getOrElse("")
      xml.append(s"<author$o>$n</author>")
    }
    xml.append("<title>T</title><year>2020</year></article>")
    val em = new Fx.Capture
    new scholarchain.hadoop.extract.DblpExtractLogic()
      .map(cfg, em, "in.xml", 7L, xml.toString)
    WorkLine.decode(em.values("works").head).toOption.get
  }

  /** Runs J07 mapper+reducer logic for one work: returns teams and captured counters. */
  private def teamOf(w: WorkLine): (Vector[TeamLine], Fx.Capture) = {
    val m = new Fx.Capture
    new TeamMapper().map(cfg, m, "works/part", w.work.workId, WorkLine.encode(w).toOption.get)
    val r = new Fx.Capture
    val rows = m.rows("").filter(_._1 == w.work.workId).map(_._2)
    if (rows.nonEmpty) new TeamReducer().reduce(cfg, r, w.work.workId, rows)
    (r.values("teams").map(TeamLine.decodeOrFail), r)
  }

  private def pairsOf(
      t: TeamLine,
      c: RunConfig = cfg
  ): (Vector[CoauthorPairCandidate], Fx.Capture) = {
    val m = new Fx.Capture
    new PairMapper().map(c, m, "teams/part", t.team.workId, TeamLine.encode(t))
    val grouped = m.rows("").groupBy(_._1).toVector.sortBy(_._1)
    val r = new Fx.Capture
    grouped.foreach((k, vs) => new PairReducer().reduce(c, r, k, vs.map(_._2)))
    (
      r.values("pairs").map(Json.decode[CoauthorPairCandidate](_).toOption.get),
      m.counts.foldLeft(r)((acc, kv) => { acc.count(kv._1, kv._2); acc })
    )
  }

  for ((n, expected) <- Seq(1 -> 0, 2 -> 1, 3 -> 3, 5 -> 10)) {
    test(s"a paper with $n author(s) yields $expected pair(s) = n*(n-1)/2") {
      val names = (1 to n).map(i => s"Author $i")
      val (teams, _) = teamOf(work(s"P$n", names))
      val team = teams.head
      assert(team.team.teamSize == n && team.team.mentionCount == n)
      assert(team.positions == (1 to n).toVector)
      val (pairs, c) = pairsOf(team)
      assert(pairs.size == expected)
      assert(c.counts(Ctr.EmittedPair) == expected && c.counts(Ctr.ExpectedPairs) == expected)
      // every pair is canonical, distinct, and carries work id, year, positions, provenance
      pairs.foreach { p =>
        assert(p.researcherA < p.researcherB && p.pair.isRight)
        assert(p.workId == s"dblp:journals/t/P$n" && p.year == 2020 && p.teamSize == n)
        assert(p.positionA != p.positionB && p.positionA >= 1 && p.positionB <= n)
        assert(p.provenance.sources.head.recordId == s"journals/t/P$n")
        assert(p.provenance.pipelineRunId == Fx.RunId && p.identityPolicyVersion == "exact-v1")
      }
      assert(pairs.map(p => (p.researcherA, p.researcherB)).distinct.size == expected)
    }
  }

  test("pair positions follow the researcher through canonical reordering") {
    val (teams, _) = teamOf(work("Pos", Seq("Zed Zulu", "Amy Able")))
    val team = teams.head
    val (pairs, _) = pairsOf(team)
    val p = pairs.head
    val byId = team.team.researcherIds.zip(team.positions).toMap
    assert(byId(p.researcherA) == p.positionA && byId(p.researcherB) == p.positionB)
  }

  test("a repeated author counts once: A, B, A has two researchers, mentions 3, one pair") {
    val (teams, _) = teamOf(work("Rep", Seq("Ann Lee", "Bo Chen", "Ann Lee")))
    val t = teams.head
    assert(t.team.teamSize == 2 && t.team.mentionCount == 3)
    assert(t.positions == Vector(1, 2)) // first mention of each researcher
    assert(pairsOf(t)._1.size == 1)
  }

  test("a repeated author is never paired with herself even with an ORCID on one mention") {
    val (teams, _) =
      teamOf(work("Rep2", Seq("Ann Lee", "Bo Chen", "Ann Lee"), Map(3 -> "0000-0002-1023-8325")))
    assert(teams.head.team.teamSize == 2)
    assert(pairsOf(teams.head)._1.forall(p => p.researcherA != p.researcherB))
  }

  test("two different ORCIDs under one name are two researchers") {
    val (teams, _) = teamOf(
      work(
        "Orc",
        Seq("Wei Zhang", "Wei Zhang"),
        Map(1 -> "0000-0002-1023-8325", 2 -> "0000-0001-8079-2797")
      )
    )
    assert(teams.head.team.teamSize == 2)
  }

  test("provisional identity is source-derived and stable; ORCID wins over the name") {
    val a = work("Id1", Seq("Ann Lee", "Bo Chen"), Map(1 -> "0000-0002-1023-8325"))
    val b = work("Id2", Seq("Annie Lee", "Bo Chen"), Map(1 -> "0000-0002-1023-8325"))
    val ta = teamOf(a)._1.head.team.researcherIds
    val tb = teamOf(b)._1.head.team.researcherIds
    assert(ta.head == tb.head) // same ORCID, different spelling: same cluster key
    assert(ta(1) == tb(1)) // same exact normalized name in the same source
    assert(ta.head.startsWith("scr:v1:"))
    assert(
      ta.head == ProvisionalIdentity.researcherId("exact-v1", "orcid:0000-0002-1023-8325")
    )
  }

  test("a duplicate input record for one work id is counted and the lowest tag wins") {
    val w = work("Dup", Seq("Ann Lee", "Bo Chen"))
    val m = new Fx.Capture
    val mapper = new TeamMapper()
    mapper.map(cfg, m, "works/a", w.work.workId, WorkLine.encode(w).toOption.get)
    mapper.map(cfg, m, "works/b", w.work.workId, WorkLine.encode(w.copy(offset = 99L)).toOption.get)
    val r = new Fx.Capture
    new TeamReducer().reduce(cfg, r, w.work.workId, m.rows("").map(_._2))
    assert(r.counts(Ctr.Duplicate) == 1 && r.values("teams").size == 1)
  }

  test("works without authors or year are rejected by J07, other sources are skipped and counted") {
    val none = work("None", Seq("A"))
    val noAuthors = none.copy(work = none.work.copy(authors = Vector.empty))
    val m = new Fx.Capture
    new TeamMapper().map(cfg, m, "works/a", "k", WorkLine.encode(noAuthors).toOption.get)
    assert(m.counts(Ctr.Rejected) == 1 && m.values("rejects").nonEmpty)
    val noYear = none.copy(work = none.work.copy(year = None))
    new TeamMapper().map(cfg, m, "works/a", "k", WorkLine.encode(noYear).toOption.get)
    assert(m.counts(Ctr.Rejected) == 2)
    val other = none.work.copy(
      source = SourceType.OpenAlex,
      workId = "openalex:W1",
      sourceRecordId = "W1",
      authors = Vector.empty
    )
    new TeamMapper().map(
      cfg,
      m,
      "works/a",
      "k",
      WorkLine.encode(none.copy(work = other)).toOption.get
    )
    assert(m.counts(Ctr.SkippedOtherSource) == 1 && m.counts(Ctr.Rejected) == 2)
  }

  test("giant team: above the large threshold it is counted and still expanded") {
    val n = 40
    val (teams, _) = teamOf(work("Big", (1 to n).map(i => s"Person $i")))
    val (pairs, c) = pairsOf(teams.head)
    assert(pairs.size == n * (n - 1) / 2 && pairs.size == 780)
    assert(c.counts(Ctr.OversizeTeam) == 1 && c.counts(Ctr.Rejected) == 0)
  }

  test("giant team: above max team size it is rejected with OVERSIZE_TEAM and emits no pairs") {
    val n = 120
    val (teams, _) = teamOf(work("Huge", (1 to n).map(i => s"Person $i")))
    val m = new Fx.Capture
    new PairMapper().map(cfg, m, "teams/part", "k", TeamLine.encode(teams.head))
    assert(m.rows("").isEmpty)
    assert(m.counts(Ctr.OversizeTeam) == 1 && m.counts(Ctr.Rejected) == 1)
    val reject = Json.decode[RejectedRecord](m.values("rejects").head).toOption.get
    assert(
      reject.reason == RejectReason.OversizeTeam && reject.recordKey.contains(
        "dblp:journals/t/Huge"
      )
    )
    assert(m.counts(Ctr.rejectReason(RejectReason.OversizeTeam)) == 1)
  }

  test("identical pairs for one work collapse in the reducer and are counted as duplicates") {
    val (teams, _) = teamOf(work("Pd", Seq("Ann Lee", "Bo Chen")))
    val m = new Fx.Capture
    new PairMapper().map(cfg, m, "teams/part", "k", TeamLine.encode(teams.head))
    val (k, v) = m.rows("").head
    val r = new Fx.Capture
    new PairReducer().reduce(cfg, r, k, Vector(v, v))
    assert(r.counts(Ctr.Duplicate) == 1 && r.values("pairs").size == 1)
  }

  test("venue id derivation") {
    assert(DblpRecordParser.venueIdOf("conf/osdi/DeanG04").contains("dblpvenue:conf/osdi"))
    assert(DblpRecordParser.venueIdOf("homepages/x").isEmpty)
  }
}
