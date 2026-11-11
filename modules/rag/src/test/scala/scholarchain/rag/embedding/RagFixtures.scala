package scholarchain.rag.embedding

import scholarchain.core.Fixtures
import scholarchain.core.Fixtures.ok
import scholarchain.core.ids.{CanonicalPair, StableIds}
import scholarchain.core.model.*

/**
 * Summaries shaped like the Spark job 10 output (`SemanticSummaries.scala`): the same kinds, the
 * same fact keys, the same unvalidated-identity statement. All people and works are FICTIONAL. The
 * texts here are the Spark texts; the rag templates do not read them, only the facts.
 */
object RagFixtures {
  import Fixtures.{GraphPolicy, IdentityPolicy, WinRangeId, labelPropagation, sparkProv, winRange}

  val Window = "2024-2025 (2024-2025)"
  val Now = "2026-11-10T10:00:00Z"
  val EmbedRun = "run-4e7b51ed-6c6a-4d9f-9e3f-a05c9d8f7e61"

  def researcherId(name: String): String =
    StableIds.unsafe(StableIds.scholarChainResearcherId(IdentityPolicy, "fixture:" + name))

  def statement(identity: String = IdentityPolicy): String =
    SummaryRenderer.unvalidatedStatement(identity)

  private def create(
      kind: SummaryKind,
      subject: String,
      window: Option[TimeWindow],
      text: String,
      facts: Map[String, String],
      ids: Vector[String],
      prov: Provenance = sparkProv
  ): SemanticSummary =
    ok(
      SemanticSummary.create(
        kind,
        subject,
        window,
        IdentityPolicy,
        GraphPolicy,
        text,
        facts,
        ids,
        "semantic-v1",
        prov
      )
    )

  def researcher(
      name: String,
      pubs: Int = 5,
      coauthors: Int = 3,
      prov: Provenance = sparkProv
  ): SemanticSummary = {
    val id = researcherId(name)
    val facts = Map(
      "researcherId" -> id,
      "displayName" -> name,
      "window" -> Window,
      "publicationCount" -> pubs.toString,
      "distinctCoauthorCount" -> coauthors.toString,
      "totalCoauthorOccurrences" -> (coauthors + 2).toString,
      "averageCoauthorsPerPaper" -> "2.5000",
      "maximumCoauthorsOnOnePaper" -> "4",
      "weightedDegree" -> "6.0000",
      "componentSize" -> "40",
      "coreness" -> "2",
      "communitySize" -> "9",
      "participationCoefficient" -> "0.3750",
      "crossCommunityDegree" -> "1"
    )
    create(
      SummaryKind.ResearcherProfile,
      id,
      Some(winRange),
      s"Researcher $name ($id) in window $Window: $pubs publications. ${statement()}",
      facts,
      Vector(id, Fixtures.Work1),
      prov
    )
  }

  def communityId(smallest: String): String =
    StableIds.unsafe(
      StableIds.communityId(
        WinRangeId,
        GraphPolicy,
        labelPropagation.algorithm,
        labelPropagation.algorithmVersion,
        labelPropagation.seed,
        smallest
      )
    )

  def community(smallestName: String, size: Int = 9): SemanticSummary = {
    val smallest = researcherId(smallestName)
    val id = communityId(smallest)
    val facts = Map(
      "communityId" -> id,
      "window" -> Window,
      "size" -> size.toString,
      "smallestMemberId" -> smallest,
      "internalEdgeCount" -> "14",
      "internalWeight" -> "21",
      "crossCommunityEdgeCount" -> "3",
      "crossCommunityWeight" -> "4"
    )
    create(
      SummaryKind.Community,
      id,
      Some(winRange),
      s"Community $id in window $Window has $size researchers. ${statement()}",
      facts,
      Vector(id, smallest)
    )
  }

  def path(nameA: String, nameB: String, hops: Int = 2): SemanticSummary = {
    val pair = CanonicalPair.of(researcherId(nameA), researcherId(nameB)).fold(sys.error, identity)
    val (a, b) = (pair.a, pair.b)
    val id = StableIds.unsafe(StableIds.pathId(WinRangeId, GraphPolicy, pair, 6))
    val (nameOfA, nameOfB) =
      if (a == researcherId(nameA)) (nameA, nameB) else (nameB, nameA)
    val facts = Map(
      "pathId" -> id,
      "window" -> Window,
      "researcherA" -> a,
      "researcherB" -> b,
      "nameA" -> nameOfA,
      "nameB" -> nameOfB,
      "status" -> "FOUND",
      "maxHops" -> "6",
      "hopCount" -> hops.toString
    )
    create(
      SummaryKind.CollaborationPath,
      id,
      Some(winRange),
      s"In window $Window, between $nameOfA and $nameOfB: a path was found. ${statement()}",
      facts,
      Vector(id, a, b)
    )
  }

  def workId(n: Int): String = s"dblp:conf/example/Paper$n"

  def work(n: Int, title: String, year: Int = 2024): SemanticSummary = {
    val id = workId(n)
    val facts = Map(
      "workId" -> id,
      "title" -> title,
      "year" -> year.toString,
      "venueId" -> "none",
      "authorMentions" -> "4"
    )
    create(
      SummaryKind.Work,
      id,
      None,
      s"Work $id: \"$title\", year $year.",
      facts,
      Vector(id)
    )
  }

  /** A small corpus: six researchers, three communities, three paths, three works. */
  val names: Vector[String] =
    Vector(
      "Ada Lovelace",
      "Grace Hopper",
      "Edsger Dijkstra",
      "Barbara Liskov",
      "Alan Turing",
      "Donald Knuth"
    )

  def corpus: Vector[SemanticSummary] =
    names.zipWithIndex.map((n, i) => researcher(n, pubs = 3 + i, coauthors = 2 + i)) ++
      Vector("Ada Lovelace", "Edsger Dijkstra", "Alan Turing").zipWithIndex
        .map((n, i) => community(n, size = 5 + i)) ++
      Vector(
        path("Ada Lovelace", "Grace Hopper"),
        path("Edsger Dijkstra", "Barbara Liskov", hops = 3),
        path("Alan Turing", "Donald Knuth", hops = 1)
      ) ++
      Vector(
        work(1, "Notes on the analytical engine"),
        work(2, "A note on two problems in connexion with graphs"),
        work(3, "The art of computer programming volume one")
      )

  val modelProv: Provenance = Fixtures.embedProv

  def embedder(dimension: Int = LocalHashEmbedder.DefaultDimension): LocalHashEmbedder =
    ok(LocalHashEmbedder.create(dimension, modelProv))

  def context(e: LocalHashEmbedder): PrepareContext =
    PrepareContext(e.model, "scholarchain-rag", EmbedRun, Some("git-0123abc"), Now)
}
