package scholarchain.adversarial

import org.scalatest.BeforeAndAfterAll
import org.scalatest.funsuite.AnyFunSuite
import scholarchain.core.model.*
import scholarchain.hadoop.common.Ctr
import scholarchain.hadoop.testkit.Fx

import AdvSupport.*

/**
 * Common-name behaviour of the provisional exact-v1 identity. These tests record what the policy
 * does. They do not claim the outcome is correct entity resolution: exact-v1 merges every mention
 * that has the same normalized name and no id. That is a known limit until Phase 5.
 */
final class AdversarialIdentitySpec extends AnyFunSuite with BeforeAndAfterAll {
  private val tmp = Fx.tempDir("adv-id-")
  override protected def afterAll(): Unit = { deleteTree(tmp); super.afterAll() }

  private def manyWorks(n: Int): String =
    (1 to n)
      .map(i =>
        article(
          f"conf/c/W$i%04d",
          Seq("Wei Zhang", s"Coauthor Unique$i"),
          year = (1990 + i % 30).toString
        )
      )
      .mkString("\n")

  test(
    "OBSERVED: 300 works sharing the author name 'Wei Zhang' run without error and are deterministic"
  ) {
    val file = dblpFile(tmp, "common.xml", manyWorks(300))
    val one = new Chain(tmp.resolve("c1"), file, cfg(partitions = 4)).run()
    val two = new Chain(tmp.resolve("c2"), file, cfg(partitions = 4)).run(maxSplit = Some(2000L))
    assert(one.teams.size == 300 && one.pairRecords.size == 300)
    val weiIds = one.teams
      .flatMap(_.researcherIds)
      .groupBy(identity)
      .view
      .mapValues(_.size)
      .toMap
      .filter(_._2 == 300)
    println(
      s"OBSERVED common-name: 300 mentions of one name map to ${weiIds.size} researcher id(s) shared by all 300 works; distinct ids overall=${one.teams.flatMap(_.researcherIds).distinct.size}"
    )
    assert(one.pairRecords.forall(p => p.pair.isRight && p.teamSize == 2))
    assert(one.teams.forall(t => t.researcherIds.size == t.teamSize && t.mentionCount == 2))
    // determinism: split layout and repetition do not change the logical output of any stage
    one.stageDirs.zip(two.stageDirs).foreach { case ((n, a), (_, b)) =>
      assert(Fx.logicalChecksum(a) == Fx.logicalChecksum(b), n)
    }
    // raw pair occurrences are not distinct edges: 300 pair rows, 300 distinct (A,B) pairs here
    assert(one.pairRecords.map(p => (p.researcherA, p.researcherB)).distinct.size == 300)
  }

  test(
    "OBSERVED: the same two names co-occurring on many works give many raw pair occurrences of ONE distinct pair"
  ) {
    val body = (1 to 50)
      .map(i =>
        article(f"conf/c/P$i%03d", Seq("Wei Zhang", "Li Wang"), year = (2000 + i % 20).toString)
      )
      .mkString("\n")
    val chain = new Chain(tmp.resolve("occ"), dblpFile(tmp, "occ.xml", body), cfg()).run()
    assert(chain.pairRecords.size == 50)
    assert(chain.pairRecords.map(p => (p.researcherA, p.researcherB)).distinct.size == 1)
    assert(chain.ctr("J08", Ctr.EmittedPair) == 50L)
  }

  test(
    "DBLP homonym suffixes keep people apart; case and spacing variants of one name merge (exact-v1)"
  ) {
    val (ws, _, _) = extractRecord(
      article(
        "conf/c/Hom1",
        Seq("Wei Zhang 0001", "Wei Zhang 0002", "Wei Zhang", "WEI  ZHANG", "wei zhang 0001")
      )
    )
    val (teams, _, _) = runTeams(ws, cfg())
    val t = teams.head.team
    assert(t.mentionCount == 5 && t.teamSize == 3)
    assert(teams.head.positions == Vector(1, 2, 3))
  }

  test("one name twice on one byline is one researcher and yields no self-pair") {
    val (ws, _, _) = extractRecord(article("conf/c/Self1", Seq("Wei Zhang", "Wei Zhang")))
    val (teams, _, _) = runTeams(ws, cfg())
    assert(teams.head.team.teamSize == 1 && teams.head.team.mentionCount == 2)
    val (pairs, rejects, counts) = runPairs(teams, cfg())
    assert(pairs.isEmpty && rejects.isEmpty && counts(Ctr.TeamsWithoutPairs) == 1L)
  }

  test(
    "an asserted ORCID wins over the name: same ORCID under two spellings is one id, same name under two ORCIDs is two"
  ) {
    val o1 = "0000-0002-1825-0097"
    val o2 = "0000-0001-5109-3700"
    def team(key: String, authors: String) = {
      val xml = s"""<article key="$key">$authors<title>T</title><year>2020</year></article>"""
      val (ws, rs, _) = extractRecord(xml)
      assert(rs.isEmpty, rs)
      runTeams(ws, cfg())._1.head
    }
    val a = team("conf/c/O1", s"""<author orcid="$o1">Josiah Carberry</author>""")
    val b = team("conf/c/O2", s"""<author orcid="$o1">J. Carberry</author>""")
    assert(a.team.researcherIds == b.team.researcherIds)
    val c = team(
      "conf/c/O3",
      s"""<author orcid="$o1">Wei Zhang</author><author orcid="$o2">Wei Zhang</author>"""
    )
    assert(c.team.teamSize == 2 && c.team.mentionCount == 2)
  }

  test(
    "OBSERVED: an id-less mention joins the ORCID cluster of the same name only when exactly one exists in the work"
  ) {
    val o1 = "0000-0002-1825-0097"
    val o2 = "0000-0001-5109-3700"
    val (one, _, _) = extractRecord(
      article("conf/c/J1", Nil, extra = "").replace(
        "<title>",
        s"""<author orcid="$o1">Wei Zhang</author><author>Wei Zhang</author><title>"""
      )
    )
    val (two, _, _) = extractRecord(
      article("conf/c/J2", Nil, extra = "").replace(
        "<title>",
        s"""<author orcid="$o1">Wei Zhang</author><author orcid="$o2">Wei Zhang</author><author>Wei Zhang</author><title>"""
      )
    )
    val t1 = runTeams(one, cfg())._1.head.team
    val t2 = runTeams(two, cfg())._1.head.team
    println(
      s"OBSERVED id-less same-name: one-orcid team size=${t1.teamSize}, two-orcid team size=${t2.teamSize}"
    )
    assert(t1.teamSize == 1 && t1.mentionCount == 2)
    assert(t2.teamSize == 3 && t2.mentionCount == 3)
  }

  test(
    "researcher ids are independent of run id and partition count (same logical identity across runs)"
  ) {
    val file = dblpFile(tmp, "stable.xml", manyWorks(20))
    val a = new Chain(
      tmp.resolve("s1"),
      file,
      cfg(partitions = 2, runId = "run-11111111-1111-4111-8111-111111111111")
    ).run()
    val b = new Chain(
      tmp.resolve("s2"),
      file,
      cfg(partitions = 5, runId = "run-22222222-2222-4222-8222-222222222222")
    ).run()
    assert(
      a.teams.map(t => t.workId -> t.researcherIds).toMap == b.teams
        .map(t => t.workId -> t.researcherIds)
        .toMap
    )
    assert(
      a.pairRecords.map(p => (p.workId, p.researcherA, p.researcherB)).toSet == b.pairRecords
        .map(p => (p.workId, p.researcherA, p.researcherB))
        .toSet
    )
  }

  test(
    "repeated runs over the real DBLP sample are logically equivalent in every stage including the export"
  ) {
    val a = new Chain(tmp.resolve("rep1"), dblpSample, cfg()).run(maxSplit = Some(400L))
    val b = new Chain(tmp.resolve("rep2"), dblpSample, cfg()).run()
    val c = new Chain(tmp.resolve("rep3"), dblpSample, cfg()).run(maxSplit = Some(400L))
    a.stageDirs.zip(b.stageDirs).foreach { case ((n, x), (_, y)) =>
      assert(Fx.logicalChecksum(x) == Fx.logicalChecksum(y), s"split layout changed $n")
    }
    a.stageDirs.zip(c.stageDirs).foreach { case ((n, x), (_, y)) =>
      assert(Fx.rawChecksum(x) == Fx.rawChecksum(y), s"bytes changed $n")
    }
  }
}
