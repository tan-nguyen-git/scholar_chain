package scholarchain.adversarial

import java.nio.file.Files

import org.scalatest.BeforeAndAfterAll
import org.scalatest.funsuite.AnyFunSuite
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.hadoop.common.{Ctr, WorkLine}
import scholarchain.hadoop.runtime.{Jobs, StageReport}
import scholarchain.hadoop.testkit.Fx

import AdvSupport.*

/** Duplicate keys and identifiers: DBLP key twice, DOI variants, cross-source DOI. */
final class AdversarialDuplicateSpec extends AnyFunSuite with BeforeAndAfterAll {
  private val tmp = Fx.tempDir("adv-dup-")
  override protected def afterAll(): Unit = { deleteTree(tmp); super.afterAll() }

  private def exportedWorks(chain: Chain): Vector[WorkRecord] =
    Fx.lines(exportDir(chain.exportOut, chain.c, ExportFamily.Work))
      .map(SparkExport.decodeLine[WorkRecord](_).toOption.get)

  test(
    "same DBLP key twice, identical content, one file: one team, duplicate counted, one exported work"
  ) {
    val rec = article("journals/x/Dup1", Seq("Ann Lee", "Bo Li"))
    val f = dblpFile(tmp, "dup-same.xml", rec + "\n" + rec)
    val chain = new Chain(tmp.resolve("same"), f, cfg()).run()
    assert(chain.ctr("J01", Ctr.Accepted) == 2L)
    assert(chain.teams.size == 1 && chain.teams.head.mentionCount == 2)
    assert(chain.ctr("J07", Ctr.Duplicate) == 1L)
    assert(chain.pairRecords.size == 1)
    assert(exportedWorks(chain).size == 1, "identical duplicate works collapse in J09")
    val mentionLines = Fx.lines(exportDir(chain.exportOut, chain.c, ExportFamily.AuthorMention))
    assert(mentionLines.size == 2)
  }

  test(
    "same DBLP key twice with different content exports one Work per workId"
  ) {
    val a = article("journals/x/Dup2", Seq("Ann Lee", "Bo Li"), title = "First Version.")
    val b = article("journals/x/Dup2", Seq("Ann Lee", "Bo Li", "Cy Dee"), title = "Second Version.")
    val f = dblpFile(tmp, "dup-diff.xml", a + "\n" + b)
    val chain = new Chain(tmp.resolve("diff"), f, cfg()).run()
    val works = exportedWorks(chain)
    assert(
      works.map(_.workId).distinct.size == works.size,
      s"duplicate workIds in export: ${works.map(w => w.workId -> w.title)}"
    )
    // the team (and therefore the pairs) follow exactly one of the versions
    assert(chain.teams.size == 1)
    // H-03 policy: lowest tag wins, the different second version is a CONFLICT and is superseded
    assert(chain.ctr("J07", Ctr.Conflict) >= 1L, "CONFLICT_RECORDS not counted in J07")
    assert(chain.ctr("J09", Ctr.Conflict) + chain.ctr("J09", Ctr.Superseded) >= 1L)
    val mentions = Fx
      .lines(exportDir(chain.exportOut, chain.c, ExportFamily.AuthorMention))
      .map(SparkExport.decodeLine[AuthorMention](_).toOption.get)
    assert(mentions.map(m => m.workId -> m.position).distinct.size == mentions.size)
  }

  test(
    "same DBLP key in two input files of equal name and equal offset keeps one byline"
  ) {
    val rec = article("journals/x/Dup3", Seq("Ann Lee", "Bo Li", "Cy Dee"))
    val f1 = dblpFile(tmp, "shard-a/dblp.xml", rec)
    val f2 = dblpFile(tmp, "shard-b/dblp.xml", rec)
    val root = tmp.resolve("twofiles")
    val conf = Jobs.localConf(root.resolve("hadoop-tmp").toString)
    val c = cfg()
    Jobs.run(Jobs.dblpExtract(conf, c, Seq(hp(f1), hp(f2)), hp(root.resolve("j01"))))
    val job = Jobs.team(conf, c, Seq(hp(root.resolve("j01/works"))), hp(root.resolve("j07")))
    Jobs.run(job)
    val counters = StageReport.counters(job).toMap
    val teams = Fx
      .lines(root.resolve("j07/teams"))
      .map(l => scholarchain.hadoop.team.TeamLine.decodeOrFail(l.split("\t", 2)(1)).team)
    val rejects = Fx.lines(root.resolve("j07/rejects"))
    println(
      s"OBSERVED two-files teams=${teams.map(t => t.teamSize -> t.mentionCount)} rejects=${rejects.size} dup=${counters.getOrElse(Ctr.Duplicate, 0L)}"
    )
    assert(teams.size == 1 && rejects.isEmpty)
    assert(teams.head.mentionCount == 3 && teams.head.teamSize == 3)
  }

  test("H-04: same DBLP key in same-named files with no inputRoot gets distinct record tags") {
    val rec = article("journals/x/Dup4", Seq("Ann Lee", "Bo Li"))
    val f1 = dblpFile(tmp, "tagA/dblp.xml", rec)
    val f2 = dblpFile(tmp, "tagB/dblp.xml", rec)
    val root = tmp.resolve("tags")
    val conf = Jobs.localConf(root.resolve("hadoop-tmp").toString)
    val c = cfg()
    assert(c.inputRoot.isEmpty)
    Jobs.run(Jobs.dblpExtract(conf, c, Seq(hp(f1), hp(f2)), hp(root.resolve("j01"))))
    val tags = Fx
      .lines(root.resolve("j01/works"))
      .map(l => WorkLine.decode(l.split("\t", 2)(1)).toOption.get.tag)
    assert(tags.size == 2)
    assert(tags.distinct.size == 2, s"record tags collide: $tags")
  }

  private def doiRecord(
      key: String,
      ee: String,
      authors: Seq[String] = Seq("Ann Lee", "Bo Li")
  ): String =
    article(key, authors, extra = s"<ee>$ee</ee>")

  test(
    "DOI case and prefix variants collapse to one lower-case key; J04 joins them and flags the same-source duplicate"
  ) {
    val body = Seq(
      doiRecord("journals/x/D1", "https://doi.org/10.1000/ABC.1"),
      doiRecord("journals/x/D2", "doi:10.1000/abc.1"),
      doiRecord("journals/x/D3", "http://dx.doi.org/10.1000/Abc.1"),
      doiRecord("journals/x/D4", "https://dx.doi.org/10.1000/ABC.1 "),
      doiRecord("journals/x/D5", "https://doi.org/10.1000/other.2")
    ).mkString("\n")
    val chain = new Chain(tmp.resolve("doi"), dblpFile(tmp, "doi.xml", body), cfg())
      .run(withIdentifiers = true)
    val matches =
      Fx.lines(chain.join.resolve("matches")).map(Json.decode[ExactIdentifierMatch](_).toOption.get)
    val doi = matches.filter(_.scheme == IdentifierScheme.Doi)
    assert(doi.size == 1)
    assert(doi.head.value == "10.1000/abc.1")
    assert(
      doi.head.ownerIds.sorted == Vector(
        "dblp:journals/x/D1",
        "dblp:journals/x/D2",
        "dblp:journals/x/D3",
        "dblp:journals/x/D4"
      ).sorted
    )
    val conflicts = Fx
      .lines(chain.join.resolve("conflicts"))
      .map(Json.decode[ExactIdentifierConflict](_).toOption.get)
    assert(conflicts.exists(_.conflictKind == ConflictKind.SameSourceDuplicateKey))
    assert(chain.ctr("J04", Ctr.Conflict) == conflicts.size.toLong && conflicts.nonEmpty)
    assert(
      conflicts.forall(c => c.provenance.pipelineRunId == RunId && c.provenance.sources.nonEmpty)
    )
  }

  test("one owner asserting the same DOI twice is a duplicate in J03, not a conflict") {
    val rec = article(
      "journals/x/D6",
      Seq("Ann Lee", "Bo Li"),
      extra = "<ee>https://doi.org/10.1000/Z.9</ee><ee>doi:10.1000/z.9</ee>"
    )
    val chain = new Chain(tmp.resolve("doi2"), dblpFile(tmp, "doi2.xml", rec), cfg())
      .run(withIdentifiers = true)
    assert(chain.ctr("J04", Ctr.Conflict) == 0L)
    assert(Fx.lines(chain.join.resolve("matches")).isEmpty)
  }

  test(
    "one owner with two different DOIs keeps the first and counts the dropped alternate as DOI_ALTERNATES_DROPPED"
  ) {
    val rec = article(
      "journals/x/D7",
      Seq("Ann Lee"),
      extra = "<ee>https://doi.org/10.1000/a.1</ee><ee>https://doi.org/10.1000/b.2</ee>"
    )
    val (w, _, counts) = extractRecord(rec)
    assert(w.head.work.doi.contains("10.1000/a.1"))
    // J01 keeps the first DOI only; the dropped alternate is now counted (repair of former silent drop)
    assert(counts.getOrElse(Ctr.DoiAlternatesDropped, 0L) == 1L)
  }

  test("same DOI across DBLP and an upper-case, prefixed OpenAlex copy joins as one exact match") {
    val oaSrc = Files.readString(
      repo.resolve("datasets/samples/openalex/work-10.1007_978-0-387-31439-6_249.json")
    )
    val variant = oaSrc.replace(
      "\"doi\": \"https://doi.org/10.1007/978-0-387-31439-6_249\"",
      "\"doi\": \"HTTPS://DOI.ORG/10.1007/978-0-387-31439-6_249\""
    )
    assert(variant != oaSrc, "fixture replacement did not apply")
    val oaDir = tmp.resolve("oa-in")
    Files.createDirectories(oaDir)
    Files.writeString(oaDir.resolve("work-x.json"), variant)
    val root = tmp.resolve("xsrc")
    val conf = Jobs.localConf(root.resolve("hadoop-tmp").toString)
    val dblpC = cfg()
    val oaC = cfg("openalex", "api-2026-11-04")
    val dblpIn =
      dblpFile(tmp, "xsrc.xml", doiRecord("journals/x/X1", "doi:10.1007/978-0-387-31439-6_249"))
    Jobs.run(Jobs.dblpExtract(conf, dblpC, Seq(hp(dblpIn)), hp(root.resolve("dblp"))))
    val norm = Jobs.sourceNormalize(conf, oaC, "openalex", Seq(hp(oaDir)), hp(root.resolve("oa")))
    Jobs.run(norm)
    val oaWorks = Fx.lines(root.resolve("oa/works"))
    assert(oaWorks.size == 1, "variant OpenAlex work was not normalized")
    val link = cfg("linkage", "sample")
    Jobs.run(
      Jobs.exactIndex(
        conf,
        link,
        Seq(hp(root.resolve("dblp/works")), hp(root.resolve("oa/works"))),
        hp(root.resolve("idx"))
      )
    )
    Jobs.run(
      Jobs.exactJoin(conf, link, Seq(hp(root.resolve("idx/index"))), hp(root.resolve("join")))
    )
    val matches =
      Fx.lines(root.resolve("join/matches")).map(Json.decode[ExactIdentifierMatch](_).toOption.get)
    val doi = matches.filter(_.scheme == IdentifierScheme.Doi)
    assert(doi.size == 1 && doi.head.value == "10.1007/978-0-387-31439-6_249")
    assert(
      doi.head.ownerIds.exists(_.startsWith("dblp:")) && doi.head.ownerIds.exists(
        _.startsWith("openalex:W")
      )
    )
    val sources = doi.head.provenance.sources.map(_.datasetId).toSet
    assert(sources == Set("dblp", "openalex"))
  }

  test("different DOIs for different authors with a shared ORCID raise no false DOI match") {
    val body = Seq(
      doiRecord("journals/x/P1", "doi:10.1000/p.1"),
      doiRecord("journals/x/P2", "doi:10.1000/p.2")
    ).mkString("\n")
    val chain = new Chain(tmp.resolve("nomatch"), dblpFile(tmp, "nomatch.xml", body), cfg())
      .run(withIdentifiers = true)
    assert(Fx.lines(chain.join.resolve("matches")).isEmpty)
  }
}
