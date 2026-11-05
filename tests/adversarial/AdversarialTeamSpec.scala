package scholarchain.adversarial

import org.scalatest.BeforeAndAfterAll
import org.scalatest.funsuite.AnyFunSuite
import scholarchain.core.json.Utf8Order
import scholarchain.core.model.*
import scholarchain.hadoop.common.{Ctr, RunConfig}
import scholarchain.hadoop.testkit.Fx

import AdvSupport.*

/**
 * Giant teams: thresholds, n*(n-1)/2 counts, counters, OVERSIZE_TEAM rejects, no pairs above max.
 */
final class AdversarialTeamSpec extends AnyFunSuite with BeforeAndAfterAll {
  private val tmp = Fx.tempDir("adv-team-")
  override protected def afterAll(): Unit = { deleteTree(tmp); super.afterAll() }

  private def teamRun(n: Int, c: RunConfig) = {
    val (ws, wr, _) =
      extractRecord(article(s"conf/g/N$n", (1 to n).map(i => s"Author Number$i")), c)
    assert(wr.isEmpty && ws.size == 1, s"n=$n: ${wr.map(_.detail)}")
    val (teams, trs, tc) = runTeams(ws, c)
    assert(trs.isEmpty && teams.size == 1 && teams.head.team.teamSize == n)
    val (pairs, prs, pc) = runPairs(teams, c)
    (teams.head, pairs, prs, pc, tc)
  }

  test(
    "every team size 1..40 yields exactly n(n-1)/2 distinct canonical pairs with positions and provenance"
  ) {
    val c = cfg(large = 100, max = 200)
    for (n <- 1 to 40) {
      val (team, pairs, _, pc, _) = teamRun(n, c)
      val expected = n * (n - 1) / 2
      assert(pairs.size == expected, s"n=$n")
      assert(pc.getOrElse(Ctr.EmittedPair, 0L) == expected.toLong, s"n=$n")
      assert(pc.getOrElse(Ctr.ExpectedPairs, 0L) == expected.toLong, s"n=$n")
      assert(pairs.map(p => (p.researcherA, p.researcherB)).distinct.size == expected, s"n=$n")
      assert(
        pairs.forall(p => p.pair.isRight && Utf8Order.compare(p.researcherA, p.researcherB) < 0)
      )
      assert(
        pairs.forall(p =>
          p.positionA >= 1 && p.positionB >= 1 && p.positionA != p.positionB && p.positionA <= n && p.positionB <= n
        )
      )
      assert(pairs.forall(p => p.teamSize == n && p.workId == team.team.workId && p.year == 2020))
      assert(
        pairs.forall(p => p.provenance.pipelineRunId == RunId && p.provenance.sources.nonEmpty)
      )
      assert(
        pairs.flatMap(p => Seq(p.researcherA, p.researcherB)).toSet.size == (if (n >= 2) n else 0)
      )
    }
  }

  test(
    "thresholds large=30, max=500 (defaults): 30 is not oversize, 31 is counted but still expanded"
  ) {
    val (_, p30, r30, c30, _) = teamRun(30, cfg())
    assert(p30.size == 435 && r30.isEmpty && c30.getOrElse(Ctr.OversizeTeam, 0L) == 0L)
    val (_, p31, r31, c31, _) = teamRun(31, cfg())
    assert(p31.size == 465 && r31.isEmpty && c31(Ctr.OversizeTeam) == 1L)
  }

  test(
    "max=500: 500 members expand to 124750 pairs (counted oversize), 501 members emit no pair and an OVERSIZE_TEAM reject"
  ) {
    val (_, p500, r500, c500, _) = teamRun(500, cfg())
    assert(p500.size == 124750 && r500.isEmpty)
    assert(c500(Ctr.OversizeTeam) == 1L && c500(Ctr.EmittedPair) == 124750L)
    val (_, p501, r501, c501, _) = teamRun(501, cfg())
    assert(p501.isEmpty)
    assert(c501(Ctr.OversizeTeam) == 1L)
    assert(c501.getOrElse(Ctr.EmittedPair, 0L) == 0L && c501.getOrElse(Ctr.ExpectedPairs, 0L) == 0L)
    assert(r501.size == 1 && r501.head.reason == RejectReason.OversizeTeam)
    assert(c501(Ctr.Rejected) == 1L)
    assert(
      r501.head.recordKey.contains("dblp:conf/g/N501") && r501.head.provenance.sources.nonEmpty
    )
  }

  test(
    "an oversize reject keeps the whole line within the reject excerpt limit even for a 5000-member team"
  ) {
    val (_, pairs, rejects, counts, _) = teamRun(5000, cfg())
    assert(pairs.isEmpty && rejects.size == 1)
    assert(rejects.head.rawExcerpt.forall(_.length <= RejectedRecord.MaxExcerptChars))
    assert(counts(Ctr.OversizeTeam) == 1L)
  }

  test("custom thresholds at the exact boundary: large=3/max=5 over team sizes 1..8 (job-level)") {
    val c = cfg(partitions = 3, large = 3, max = 5)
    val body = (1 to 8)
      .map(n => article(s"conf/g/Job$n", (1 to n).map(i => s"Writer W${n}x$i")))
      .mkString("\n")
    val chain = new Chain(tmp.resolve("job"), dblpFile(tmp, "sizes.xml", body), c).run()
    assert(chain.ctr("J07", Ctr.Accepted) == 8L)
    assert(chain.ctr("J08", Ctr.Input) == 8L)
    assert(chain.ctr("J08", Ctr.OversizeTeam) == 5L) // sizes 4..8 exceed large=3
    assert(chain.ctr("J08", Ctr.Rejected) == 3L) // sizes 6..8 exceed max=5
    assert(chain.ctr("J08", Ctr.rejectReason(RejectReason.OversizeTeam)) == 3L)
    assert(chain.ctr("J08", Ctr.EmittedPair) == 20L) // 0+1+3+6+10
    assert(chain.ctr("J08", Ctr.ExpectedPairs) == 20L)
    val pairs = chain.pairRecords
    assert(pairs.size == 20 && pairs.map(_.teamSize).max == 5)
    assert(
      pairs.groupBy(_.workId).view.mapValues(_.size).toMap ==
        Map(
          "dblp:conf/g/Job2" -> 1,
          "dblp:conf/g/Job3" -> 3,
          "dblp:conf/g/Job4" -> 6,
          "dblp:conf/g/Job5" -> 10
        )
    )
    val rejects = Fx.lines(chain.pairs.resolve("rejects"))
    assert(rejects.size == 3)
    // export agrees: every team is exported, pairs only for non-oversize teams
    def manifest(f: ExportFamily) = scholarchain.core.json.Json
      .decode[ExportManifest](
        java.nio.file.Files
          .readString(exportDir(chain.exportOut, c, f).resolve(SparkExport.ManifestFileName))
      )
      .toOption
      .get
    assert(
      manifest(ExportFamily.Team).recordCount == 8L && manifest(
        ExportFamily.PairCandidate
      ).recordCount == 20L
    )
  }

  test(
    "repeated author names inside one byline count once: mentionCount 4, teamSize 3, 3 pairs, first positions"
  ) {
    val (_, pairs, _, pc, _) = {
      val (ws, _, _) =
        extractRecord(article("conf/g/Rep", Seq("Ann Lee", "Bo Li", "Ann Lee", "Cy Dee")))
      val (teams, _, _) = runTeams(ws, cfg())
      assert(teams.head.team.mentionCount == 4 && teams.head.team.teamSize == 3)
      assert(teams.head.positions == Vector(1, 2, 4))
      val (p, r, c) = runPairs(teams, cfg())
      (teams.head, p, r, c, ())
    }
    assert(pairs.size == 3 && pc(Ctr.EmittedPair) == 3L)
    assert(pairs.flatMap(p => Seq(p.positionA, p.positionB)).toSet == Set(1, 2, 4))
  }

  test(
    "oversize decision uses distinct researchers, not mentions: 502 mentions of 400 distinct names expand"
  ) {
    val names = (1 to 400).map(i => s"Writer W$i") ++ (1 to 102).map(i => s"Writer W$i")
    val (ws, _, _) = extractRecord(article("conf/g/Dist", names))
    val (teams, _, _) = runTeams(ws, cfg())
    assert(teams.head.team.mentionCount == 502 && teams.head.team.teamSize == 400)
    val (pairs, rejects, counts) = runPairs(teams, cfg())
    assert(rejects.isEmpty && pairs.size == 400 * 399 / 2)
    assert(counts(Ctr.OversizeTeam) == 1L)
  }

  test("team and pair output is independent of the order works arrive in") {
    val c = cfg()
    val ws = (3 to 9).flatMap(n =>
      extractRecord(article(s"conf/g/Ord$n", (1 to n).map(i => s"Writer W$i")))._1
    )
    val fwd = runTeams(ws, c)._1
    val rev = runTeams(ws.reverse, c)._1
    assert(fwd.map(_.team.workId).sorted == rev.map(_.team.workId).sorted)
    assert(fwd.sortBy(_.team.workId) == rev.sortBy(_.team.workId))
    val a = runPairs(fwd, c)._1.map(_.toString).sorted
    val b = runPairs(rev.reverse, c)._1.map(_.toString).sorted
    assert(a == b && a.size == (3 to 9).map(n => n * (n - 1) / 2).sum)
  }

  test(
    "a run in which no team has a pair still completes J09 with an empty pair export"
  ) {
    val body =
      article("conf/g/Solo1", Seq("Ann Lee")) + "\n" + article("conf/g/Solo2", Seq("Bo Li"))
    val chain = new Chain(tmp.resolve("solo"), dblpFile(tmp, "solo.xml", body), cfg()).run()
    val m = scholarchain.core.json.Json
      .decode[ExportManifest](
        java.nio.file.Files.readString(
          exportDir(chain.exportOut, chain.c, ExportFamily.PairCandidate)
            .resolve(SparkExport.ManifestFileName)
        )
      )
      .toOption
      .get
    assert(m.recordCount == 0L && chain.ctr("J08", Ctr.EmittedPair) == 0L)
  }
}
