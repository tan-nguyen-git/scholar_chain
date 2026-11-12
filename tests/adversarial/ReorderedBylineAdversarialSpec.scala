package scholarchain.adversarial

import java.nio.file.Files

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.core.model.*
import scholarchain.entityresolution.TestSupport
import scholarchain.entityresolution.features.MentionView
import scholarchain.hadoop.common.WorkLine
import scholarchain.hadoop.normalize.OpenAlexNormalizeLogic
import scholarchain.hadoop.testkit.Fx

import AdvSupport.*

/**
 * REORDERED AUTHOR LISTS (stage S12, Phase 11 step a, category 4).
 *
 * Existing order tests permute the order in which WORKS arrive (AdversarialTeamSpec) or follow one
 * researcher through canonical pair ordering (PairExpansionSpec). Here the BYLINE of one work is
 * permuted: within one source (DBLP), across two sources (DBLP and OpenAlex, the same four
 * ORCID-bearing authors in another order, from the OpenAlex sample in `datasets/samples`), through
 * Hadoop team and pair expansion (J01/J02 -> J07 -> J08), and into the entity-resolution mention
 * view and pair evaluation.
 *
 * EXPECTED, derived from the bylines the test writes (never from the code under test): the same set
 * of researchers, the same team size and mention count, the same canonical pair set, and the same
 * coauthor keys. The DOCUMENTED, deterministic differences are the byline positions (a mention's
 * position is where its name stands in that byline) and the ER feature `author_order_agreement` ("1 - |ra -
 * rb| with r = (position - 1) / (teamSize - 1)", FeatureCatalog), whose value the test computes by
 * hand.
 */
final class ReorderedBylineAdversarialSpec extends AnyFunSuite with Matchers {

  private final case class Expanded(
      team: PublicationTeam,
      positions: Vector[Int],
      pairs: Vector[CoauthorPairCandidate],
      works: Vector[WorkLine]
  ) {
    def pairSet: Set[(String, String)] = pairs.map(p => p.researcherA -> p.researcherB).toSet

    /** The byline position of each researcher, as the pair records state it. */
    def pairPositions: Map[String, Int] =
      pairs.flatMap(p => Vector(p.researcherA -> p.positionA, p.researcherB -> p.positionB)).toMap
  }

  private def expand(works: Vector[WorkLine], datasetId: String): Expanded = {
    // J07 expands only the configured team sources; both sources of this spec are enabled.
    val c = cfg(datasetId = datasetId)
      .copy(teamSources = Vector(SourceType.Dblp.wire, SourceType.OpenAlex.wire))
    val (teams, teamRejects, _) = runTeams(works, c)
    withClue(teamRejects.map(_.detail))(teamRejects shouldBe empty)
    teams.size shouldBe 1
    val (pairs, pairRejects, _) = runPairs(teams, c)
    pairRejects shouldBe empty
    Expanded(teams.head.team, teams.head.positions, pairs, works)
  }

  private def dblp(key: String, byline: Seq[String]): Expanded = {
    val (ws, rejects, _) = extractRecord(article(key, byline))
    rejects shouldBe empty
    expand(ws, "dblp")
  }

  private val Names = Vector("Ann Lee", "Bo Li", "Cy Dee", "Di Fox", "Ed Gu")

  test("one DBLP work, byline reversed or rotated: same researchers, team and pair set") {
    val orders = Vector(Names, Names.reverse, Names.drop(2) ++ Names.take(2))
    val runs = orders.map(o => o -> dblp("conf/g/Reorder1", o))
    val (_, base) = runs.head
    // The original byline lists researcher i at position i + 1: that fixes the name of each id.
    base.positions shouldBe Vector(1, 2, 3, 4, 5)
    val idOf: Map[String, String] = Names.zip(base.team.researcherIds).toMap
    idOf.values.toSet.size shouldBe 5
    runs.foreach { (order, r) =>
      withClue(order.mkString(", ")) {
        r.team.workId shouldBe "dblp:conf/g/Reorder1"
        r.team.researcherIds.toSet shouldBe base.team.researcherIds.toSet
        r.team.teamSize shouldBe 5
        r.team.mentionCount shouldBe 5
        r.pairs.size shouldBe 10
        r.pairSet shouldBe base.pairSet
        // Documented difference: the team lists researchers and positions in byline order.
        r.team.researcherIds shouldBe order.map(idOf)
        r.pairPositions shouldBe order.zipWithIndex.map((n, i) => idOf(n) -> (i + 1)).toMap
      }
    }
  }

  test(
    "the ER mention views of a reordered DBLP byline keep the same coauthor keys and team size"
  ) {
    val views = Vector(Names, Names.reverse).map { order =>
      val r = dblp("conf/g/Reorder2", order)
      val w = r.works.head.work
      MentionView.fromWork(w).map(v => v.rawName -> v).toMap
    }
    val (forward, reversed) = (views(0), views(1))
    forward.keySet shouldBe Names.toSet
    reversed.keySet shouldBe Names.toSet
    Names.foreach { n =>
      withClue(n) {
        reversed(n).coauthorKeys shouldBe forward(n).coauthorKeys
        reversed(n).coauthorKeys.size shouldBe 4
        reversed(n).teamSize shouldBe 5
        // Documented difference: the position, and so the mention id, follow the byline.
        forward(n).position shouldBe Names.indexOf(n) + 1
        reversed(n).position shouldBe Names.reverse.indexOf(n) + 1
      }
    }
  }

  // ---- DBLP vs OpenAlex -------------------------------------------------------------------------

  private val OpenAlexSample =
    repo.resolve("datasets/samples/openalex/work-10.1007_978-0-387-31439-6_249.json")

  private def openAlex(json: String): Expanded = {
    val em = new Fx.Capture
    new OpenAlexNormalizeLogic().map(cfg(datasetId = "openalex"), em, "w.json", 0L, json)
    val works = em.values("works").map(l => WorkLine.decode(l).fold(e => fail(e), identity))
    works.size shouldBe 1
    expand(works, "openalex")
  }

  /** The authorships of the sample in the order given by `order` (indexes into the sample). */
  private def sampleWith(order: Vector[Int]): (String, Vector[(String, String)]) = {
    val json = ujson.read(Files.readString(OpenAlexSample))
    val auths = json("authorships").arr.toVector
    json("authorships") = ujson.Arr.from(order.map(auths))
    val people = order.map { i =>
      val a = auths(i)
      a("raw_author_name").str -> a("author")("orcid").str.stripPrefix("https://orcid.org/")
    }
    (ujson.write(json), people)
  }

  test("the same OpenAlex work with its authorships reversed: same researchers and pair set") {
    val (forwardJson, people) = sampleWith(Vector(0, 1, 2, 3))
    val (reversedJson, _) = sampleWith(Vector(3, 2, 1, 0))
    people.size shouldBe 4
    val f = openAlex(forwardJson)
    val r = openAlex(reversedJson)
    r.team.workId shouldBe f.team.workId
    r.team.researcherIds.toSet shouldBe f.team.researcherIds.toSet
    r.team.teamSize shouldBe 4
    r.pairSet shouldBe f.pairSet
    r.pairs.size shouldBe 6
    r.team.researcherIds shouldBe f.team.researcherIds.reverse
  }

  test("DBLP and OpenAlex bylines of the same ORCID authors in another order: same researchers") {
    val (json, people) = sampleWith(Vector(0, 1, 2, 3))
    val oa = openAlex(json)
    // The same four people on a DBLP record, ORCIDs asserted, in a rotated order.
    val rotated = people.drop(1) ++ people.take(1)
    val xml =
      """<article key="journals/x/Reorder3">""" +
        rotated.map((n, o) => s"""<author orcid="$o">$n</author>""").mkString +
        "<title>Image inpainting.</title><year>2014</year></article>"
    val (ws, rejects, _) = extractRecord(xml)
    rejects shouldBe empty
    ws.head.work.authors.map(_.orcid) shouldBe rotated.map(p => Some(p._2))
    val db = expand(ws, "dblp")
    db.team.teamSize shouldBe 4
    // An asserted ORCID identifies the person in either source, whatever the order.
    db.team.researcherIds.toSet shouldBe oa.team.researcherIds.toSet
    db.pairSet shouldBe oa.pairSet
    // Documented difference: each source lists its own byline order.
    db.team.researcherIds shouldBe (oa.team.researcherIds.drop(1) ++ oa.team.researcherIds.take(1))
  }

  // ---- entity resolution -----------------------------------------------------------------------

  private def oa(key: String, pos: Int, names: Vector[String], orcid: Option[String] = None) =
    TestSupport.mention(key, pos, names, orcid, SourceType.OpenAlex, "openalex")

  test(
    "ER: permuting coauthors leaves the evaluation unchanged; moving the subject changes only author_order_agreement"
  ) {
    val a = oa("W100", 1, Vector("Wei Zhang", "Ann Lee", "Bo Li", "Cy Dee"))
    val b = oa("W200", 1, Vector("Wei Zhang", "Ann Lee", "Bo Li", "Eve Ng"))
    val coauthorsPermuted = oa("W200", 1, Vector("Wei Zhang", "Eve Ng", "Bo Li", "Ann Lee"))
    val subjectMoved = oa("W200", 4, Vector("Ann Lee", "Bo Li", "Eve Ng", "Wei Zhang"))

    val e = TestSupport.eval(a, b)
    val p = TestSupport.eval(a, coauthorsPermuted)
    (p.features, p.score, p.outcome, p.rulesFired) shouldBe (
      e.features,
      e.score,
      e.outcome,
      e.rulesFired
    )

    val m = TestSupport.eval(a, subjectMoved)
    val key = "author_order_agreement"
    // Hand-computed: ra = 0 / 3 = 0; rb = 0 / 3 = 0 before, 3 / 3 = 1 after.
    e.features.get(key) shouldBe Some(1.0)
    m.features.get(key) shouldBe Some(0.0)
    (m.features - key) shouldBe (e.features - key)
    // Deterministic, and lower agreement can never raise the score.
    TestSupport.eval(a, subjectMoved).score shouldBe m.score
    m.score should be <= e.score
  }

  test("ER: a shared ORCID is accepted whatever the byline order of either mention") {
    val orcid = Some(TestSupport.Orcid1)
    val a = oa("W300", 1, Vector("Wei Zhang", "Ann Lee", "Bo Li"), orcid)
    val bylines = Vector(
      1 -> Vector("Wei Zhang", "Cy Dee", "Di Fox"),
      3 -> Vector("Cy Dee", "Di Fox", "Wei Zhang"),
      2 -> Vector("Di Fox", "Wei Zhang", "Cy Dee")
    )
    val outcomes = bylines.map((pos, names) => TestSupport.eval(a, oa("W400", pos, names, orcid)))
    outcomes.map(_.outcome).distinct shouldBe Vector(MatchOutcome.Accepted)
    outcomes.map(_.rulesFired).distinct.size shouldBe 1
  }
}
