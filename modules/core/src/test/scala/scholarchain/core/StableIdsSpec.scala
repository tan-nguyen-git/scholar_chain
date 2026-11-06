package scholarchain.core

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.core.ids.{CanonicalPair, IdKind, StableIds}
import scholarchain.core.json.Utf8Order
import scholarchain.core.model.*
import scholarchain.core.validation.{ErrorCode, Validation}

/**
 * Known-answer vectors for every stable ID formula. The expected values were computed by an
 * independent Python 3 implementation of the documented formulas (hashlib.sha256 over the
 * length-prefixed encoding), not by this Scala code.
 */
class StableIdsSpec extends AnyFunSuite with Matchers {
  import Fixtures.*

  private def r(e: Either[String, String]): String = e.fold(m => fail(m), identity)

  private val Hex = "[0-9a-f]{64}"

  test("encoding: enc(s) = decimal UTF-8 byte length, ':', bytes; fields are concatenated") {
    val bytes = StableIds.encodeFields("scholarchain/researcher/v1", Seq("er-v1", "k"))
    bytes.map(b => f"${b & 0xff}%02x").mkString shouldBe
      "32363a7363686f6c6172636861696e2f726573656172636865722f7631353a65722d7631313a6b"
    new String(bytes, "UTF-8") shouldBe "26:scholarchain/researcher/v15:er-v11:k"
  }

  test("encoding is injective across field boundaries (length-prefixed, no separator escaping)") {
    StableIds.hashFields("t", "ab", "c") should not be StableIds.hashFields("t", "a", "bc")
    StableIds.hashFields("t", "a:b") should not be StableIds.hashFields("t", "a", "b")
    StableIds.hashFields("t", "", "x") should not be StableIds.hashFields("t", "x", "")
  }

  test("textHash is SHA-256 of the exact UTF-8 bytes") {
    StableIds.textHash("") shouldBe
      "sha256:e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
    StableIds.textHash(ChunkText) shouldBe
      "sha256:f29bbb3d64ecb61075414015955d14ecbb69a8a32f49d4e3485e809add6b543d"
  }

  test("researcher ID: versioned ScholarChain identity ID vector") {
    r(StableIds.scholarChainResearcherId("er-v1", "fixture:ada-example")) shouldBe
      "scr:v1:b2e8e463e64e01efa219441f469328dfd439ebe60f8a0ff20d1a57c7953efc4b"
    ResearcherB shouldBe "scr:v1:b2e8e463e64e01efa219441f469328dfd439ebe60f8a0ff20d1a57c7953efc4b"
  }

  test(
    "researcher ID: a validated ORCID wins; otherwise the scr:v1 ID; malformed ORCID is an error"
  ) {
    r(StableIds.researcherId(Some("0000-0002-1825-0097"), "er-v1", "fixture:ada-example")) shouldBe
      "orcid:0000-0002-1825-0097"
    r(StableIds.researcherId(None, "er-v1", "fixture:ada-example")) shouldBe ResearcherB
    StableIds.researcherId(Some("0000-0002-1825-0098"), "er-v1", "k").isLeft shouldBe true
    StableIds.scholarChainResearcherId(" ", "k").isLeft shouldBe true
    StableIds.scholarChainResearcherId("er-v1", "").isLeft shouldBe true
    r(StableIds.scholarChainResearcherId("er-v2", "fixture:ada-example")) should not be ResearcherB
  }

  test("ORCID iD: ISO 7064 MOD 11-2 known-good and known-bad check characters") {
    val good = Seq("0000-0002-1825-0097", "0000-0001-5109-3700", "0000-0002-1694-233X")
    val bad = Seq(
      "0000-0002-1825-0098",
      "0000-0002-1694-2330",
      "0000-0001-5109-370X",
      "0000-0002-1825-009",
      "0000000218250097",
      "0000-0002-1825-009x"
    )
    good.foreach(o => withClue(o)(StableIds.isValidOrcid(o) shouldBe true))
    bad.foreach(o => withClue(o)(StableIds.isValidOrcid(o) shouldBe false))
    StableIds.orcidCheckChar("000000021694233") shouldBe 'X'
    StableIds.orcidCheckChar("000000021825009") shouldBe '7'
  }

  test("ORCID researcher ID accepts resolver URLs and normalizes a lowercase x") {
    r(StableIds.orcidResearcherId("https://orcid.org/0000-0002-1694-233x")) shouldBe
      "orcid:0000-0002-1694-233X"
    r(StableIds.orcidResearcherId("0000-0002-1825-0097")) shouldBe "orcid:0000-0002-1825-0097"
    StableIds.orcidResearcherId("https://orcid.org/0000-0002-1825-0098").isLeft shouldBe true
  }

  test(
    "work ID: namespace plus authoritative source ID, precedence DBLP > DOI > OpenAlex > arXiv"
  ) {
    r(StableIds.dblpWorkId("conf/example/CarberryE24")) shouldBe Work1
    r(StableIds.doiWorkId("https://doi.org/10.5555/Example.2024.1")) shouldBe
      "doi:10.5555/example.2024.1"
    r(StableIds.openAlexWorkId("https://openalex.org/W1234567")) shouldBe "openalex:W1234567"
    r(StableIds.arxivWorkId("arXiv:2101.00001v2")) shouldBe "arxiv:2101.00001"
    val doi = Some("10.5555/example.2024.1")
    r(StableIds.workId(Some("conf/example/CarberryE24"), doi, Some("W1"), None)) shouldBe Work1
    r(StableIds.workId(None, doi, Some("W1"), Some("2101.00001"))) shouldBe
      "doi:10.5555/example.2024.1"
    r(StableIds.workId(None, None, Some("W1"), Some("2101.00001"))) shouldBe "openalex:W1"
    r(StableIds.workId(None, None, None, Some("2101.00001"))) shouldBe "arxiv:2101.00001"
    StableIds.workId(None, None, None, None).isLeft shouldBe true
  }

  test("work ID: a present but malformed identifier is an error, never skipped") {
    StableIds.workId(Some("not a key"), Some("10.5555/x"), None, None).isLeft shouldBe true
    StableIds.workId(None, Some("11.5555/x"), Some("W1"), None).isLeft shouldBe true
  }

  test("author mention ID vectors") {
    r(StableIds.mentionId(Work1, 1)) shouldBe
      "mnt:1ecbe7bcbb62586a05f873a39a52999577cd60d1e596da95f2abe93d3739ffba"
    r(StableIds.mentionId(Work1, 2)) shouldBe
      "mnt:d8ee2597d9a70f25874c41bbc124d9c219748c713df7f5e11b53191abd38d04e"
    StableIds.mentionId(Work1, 0).isLeft shouldBe true
  }

  test("canonical pair: unsigned UTF-8 byte order, swapped input gives the same pair") {
    val p1 = CanonicalPair.of(ResearcherA, ResearcherB).fold(fail(_), identity)
    val p2 = CanonicalPair.of(ResearcherB, ResearcherA).fold(fail(_), identity)
    p1 shouldBe p2
    p1.a shouldBe ResearcherA
    p1.b shouldBe ResearcherB
    CanonicalPair.ordered(ResearcherA, ResearcherB).isRight shouldBe true
  }

  test("canonical pair: wrong order, self-pairs and malformed IDs are rejected") {
    CanonicalPair.ordered(ResearcherB, ResearcherA).isLeft shouldBe true
    CanonicalPair.of(ResearcherA, ResearcherA).isLeft shouldBe true
    CanonicalPair.of(ResearcherA, "orcid:0000-0002-1825-0098").isLeft shouldBe true
    CanonicalPair.of("Josiah Carberry", ResearcherA).isLeft shouldBe true
  }

  test("ordering rule is unsigned UTF-8 bytes (code points), not UTF-16 code units") {
    val bmpHigh = "～"
    val astral = "😀"
    Utf8Order.lt(bmpHigh, astral) shouldBe true
    (bmpHigh.compareTo(astral) > 0) shouldBe true
    Utf8Order.lt("orcid:0000-0002-1825-0097", "scr:v1:" + "0" * 64) shouldBe true
  }

  test("coauthor edge ID vectors: canonical pair + window + policy version") {
    val p = CanonicalPair.of(ResearcherB, ResearcherA).fold(fail(_), identity)
    r(StableIds.coauthorEdgeId(p, 2024, 2025, "graph-v1")) shouldBe
      "cae:361e98bde75cd15164a6f3c669bbfa2198eff5c69e8f9a33fabfff62121e642c"
    r(StableIds.coauthorEdgeId(p, 2020, 2025, "graph-v1")) shouldBe
      "cae:26de9b588b8a023526ac9a053a363ab5dc96d969ddd1d317622900653db5041f"
    r(StableIds.coauthorEdgeId(p, 2024, 2025, "graph-v2")) should not be
      r(StableIds.coauthorEdgeId(p, 2024, 2025, "graph-v1"))
    StableIds.coauthorEdgeId(p, 2026, 2025, "graph-v1").isLeft shouldBe true
    edge.edgeId shouldBe "cae:361e98bde75cd15164a6f3c669bbfa2198eff5c69e8f9a33fabfff62121e642c"
  }

  test("graph edge ID vectors: undirected endpoints are canonicalized, directed ones are not") {
    val support = Seq(Work2, Work1)
    val fwd = r(
      StableIds.graphEdgeId(
        EdgeType.CoauthoredWith,
        ResearcherA,
        ResearcherB,
        "graph-v1",
        support,
        Some((2024, 2025))
      )
    )
    val rev = r(
      StableIds.graphEdgeId(
        EdgeType.CoauthoredWith,
        ResearcherB,
        ResearcherA,
        "graph-v1",
        support,
        Some((2024, 2025))
      )
    )
    fwd shouldBe "ge:31572940ad9b274da17b3f038dc3ffea6ace326a1b860aef73370cf811ba5068"
    rev shouldBe fwd
    graphEdge.edgeId shouldBe fwd
    r(StableIds.graphEdgeId(EdgeType.Authored, ResearcherA, Work1, "graph-v1", Seq(Work1))) shouldBe
      "ge:b717c5a8a69517cd1f14847df3dfd4c981a85fe10870006f0052f29ea88127b5"
    r(StableIds.graphEdgeId(EdgeType.Authored, Work1, ResearcherA, "graph-v1", Seq(Work1))) should
      not be r(StableIds.graphEdgeId(EdgeType.Authored, ResearcherA, Work1, "graph-v1", Seq(Work1)))
  }

  test("graph edge ID: COAUTHORED_WITH is one edge per window; AUTHORED has no window") {
    val support = Seq(Work2, Work1)
    def ge(w: Option[(Int, Int)]) =
      StableIds.graphEdgeId(
        EdgeType.CoauthoredWith,
        ResearcherA,
        ResearcherB,
        "graph-v1",
        support,
        w
      )
    // known answers computed independently (python3 -I, tag scholarchain/graph-edge-windowed/v1)
    r(ge(Some((2024, 2024)))) shouldBe
      "ge:da8b0d4be562affcc2afe1f19a5bbdda553fbdaf63b34e49f80ae6de487e604e"
    r(ge(Some((2015, 2025)))) shouldBe
      "ge:400769d87e93ac14a3a3aa5faa9530c030d1da34abe5102fba2198da67cc2683"
    // the same pair and support in two windows has two IDs
    Set(
      r(ge(Some((2024, 2024)))),
      r(ge(Some((2015, 2025)))),
      r(ge(Some((2024, 2025))))
    ).size shouldBe 3
    // the ID formula before the window was added, recomputed here: tag graph-edge/v1, no window
    val sorted = Seq(Work1, Work2).sorted
    val oldFormula = "ge:" + StableIds.hashFields(
      StableIds.Tags.GraphEdge,
      (Seq("COAUTHORED_WITH", ResearcherA, ResearcherB, "graph-v1") ++
        (sorted.size.toString +: sorted))*
    )
    // sanity: this really is the formula that produced the pre-change golden id
    oldFormula shouldBe "ge:54a7a5df6d7b2e9063ac60ab08be89946a513189244af3c1267e6ba8f6374542"
    for (w <- Seq((2024, 2025), (2024, 2024), (2015, 2025)))
      r(ge(Some(w))) should not be oldFormula
    // a COAUTHORED_WITH edge carrying the old-formula id is rejected on validation
    Validation.validate(graphEdge.copy(edgeId = oldFormula)).left.map(_.codes) shouldBe
      Left(Set(ErrorCode.IdMismatch))
    // a window is required exactly for windowed types
    ge(None).isLeft shouldBe true
    ge(Some((2025, 2024))).isLeft shouldBe true
    StableIds
      .graphEdgeId(
        EdgeType.Authored,
        ResearcherA,
        Work1,
        "graph-v1",
        Seq(Work1),
        Some((2024, 2025))
      )
      .isLeft shouldBe true
    EdgeType.values.filter(_.windowed).toSeq shouldBe Seq(EdgeType.CoauthoredWith)
  }

  test("graph edge ID: source evidence is part of the ID; duplicates and order do not matter") {
    val a = r(
      StableIds.graphEdgeId(
        EdgeType.CoauthoredWith,
        ResearcherA,
        ResearcherB,
        "graph-v1",
        Seq(Work1, Work2, Work1),
        Some((2024, 2025))
      )
    )
    val b = r(
      StableIds.graphEdgeId(
        EdgeType.CoauthoredWith,
        ResearcherA,
        ResearcherB,
        "graph-v1",
        Seq(Work2, Work1),
        Some((2024, 2025))
      )
    )
    val c = r(
      StableIds.graphEdgeId(
        EdgeType.CoauthoredWith,
        ResearcherA,
        ResearcherB,
        "graph-v1",
        Seq(Work1),
        Some((2024, 2025))
      )
    )
    a shouldBe b
    c should not be a
    StableIds
      .graphEdgeId(
        EdgeType.CoauthoredWith,
        ResearcherA,
        ResearcherA,
        "graph-v1",
        Seq(Work1),
        Some((2024, 2025))
      )
      .isLeft shouldBe true
    StableIds
      .graphEdgeId(
        EdgeType.CoauthoredWith,
        ResearcherA,
        ResearcherB,
        "graph-v1",
        Seq.empty,
        Some((2024, 2025))
      )
      .isLeft shouldBe true
    StableIds
      .graphEdgeId(
        EdgeType.CoauthoredWith,
        ResearcherA,
        ResearcherB,
        "graph-v1",
        Seq(null),
        Some((2024, 2025))
      )
      .isLeft shouldBe true
  }

  test("chunk and profile ID vectors: entity, source version, document type, ordinal, text hash") {
    val th = StableIds.textHash(ChunkText)
    r(StableIds.chunkId(Work1, "dblp-2026-10-01", "abstract", Some(0), th)) shouldBe
      "chk:3eca05fbfd64dfb9512b191d92376e32f7ce3e472155bed80310dd07c963d90d"
    r(StableIds.chunkId(Work1, "dblp-2026-10-01", "abstract", None, th)) shouldBe
      "chk:5b6b910b5465558d1e31bb74ab955ee748bf0eafa893e2b2c265598d1cc648b0"
    r(
      StableIds.profileId(
        ResearcherA,
        "graph-v1",
        "researcher-profile",
        None,
        StableIds.textHash("Profile of Josiah Carberry.")
      )
    ) shouldBe "prf:98727e8f4799db6ab34b35c4285907c048fbf91a6cb436332515783dee5fcb66"
    StableIds.chunkId(Work1, "v", "abstract", Some(-1), th).isLeft shouldBe true
    StableIds.chunkId(Work1, "v", "abstract", None, "md5:abc").isLeft shouldBe true
  }

  test("path hash and evidence ID vectors") {
    StableIds.pathHash(path) shouldBe
      "sha256:1548af5d654e48cbcdcba8de9a14e615e61011f7b685cbe79d03b6f9038f47bd"
    textEvidence.evidenceId shouldBe
      "ev:40c9b3d583ebae646832aef7f9dcac49f7d9aca8054fdcb32078f2f4ceff7e67"
    pathEvidence.evidenceId shouldBe
      "ev:a4e4f0d39d875278e1d574f191d46aee6f2195819668fb64c41c0a7ec1941cb5"
  }

  test("bundle, claim, decision and snapshot ID vectors") {
    bundle.bundleId shouldBe "evb:fbd9339e1dd7a742c8282fcbfd5518a15139728bf6937061f626b6250ff6c525"
    r(StableIds.claimId(QueryId, 0)) shouldBe
      "clm:15b38e646b103d20b7a5ab2326574b6d1541ea10ab4ead7347c0f18f3778cb6b"
    r(StableIds.claimId(QueryId, 1)) shouldBe
      "clm:e46b6d25149e6b10964a563d7e3bda51c91a841269318fef9564b1c7efa8c4a4"
    decision.decisionId shouldBe
      "md:6f408ccab35c58a5c6da9e19e81c9ca4cd63bd7570fbc4d33658f29f2542488d"
    r(
      StableIds.decisionId(LinkKind.MentionToResearcher, mention1.mentionId, None, "er-v1", RunId)
    ) shouldBe
      "md:22a9e17553d32ce198d3f6fbfc8d0bb05a71e241519bef72c2d75aef4e274191"
    r(StableIds.snapshotId("dblp", "2026-10-01")) shouldBe
      "snap:c2dbfa3b7fc22f1f30b2cf965b6df9d7fecf1bdf17302c06bfd05f96d87eb0cc"
  }

  test("malformed IDs are rejected by the shape validator of each kind") {
    val bad: Seq[(IdKind, String)] = Seq(
      IdKind.Researcher -> "orcid:0000-0002-1825-0098",
      IdKind.Researcher -> "orcid:0000-0002-1825-009",
      IdKind.Researcher -> ("scr:v2:" + "0" * 64),
      IdKind.Researcher -> ("scr:v1:" + "A" * 64),
      IdKind.Researcher -> ("scr:v1:" + "0" * 63),
      IdKind.Researcher -> "Josiah Carberry",
      IdKind.Work -> "doi:10.5555/UPPER",
      IdKind.Work -> "dblp:",
      IdKind.Work -> "dblp:conf",
      IdKind.Work -> "openalex:W0123",
      IdKind.Work -> "conf/example/CarberryE24",
      IdKind.Work -> "arxiv:2101.00001v2",
      IdKind.Venue -> "issn:0317-8472",
      IdKind.Institution -> "ror:12345",
      IdKind.CoauthorEdge -> ("ge:" + "0" * 64),
      IdKind.GraphEdge -> ("cae:" + "0" * 64),
      IdKind.Evidence -> "ev:xyz",
      IdKind.Run -> "run-6ba7b810-9dad-11d1-80b4-00c04fd430c8",
      IdKind.Run -> "run-017f22e2-79b0-7cc3-98c4-dc0c0c07398f",
      IdKind.Run -> "run-1B4E28BA-2FA1-4D3B-A3F5-EF19B5A7633B",
      IdKind.Query -> RunId,
      IdKind.ContentHash -> ("sha1:" + "0" * 40)
    )
    for ((kind, id) <- bad) withClue(s"$kind '$id': ")(kind.isValid(id) shouldBe false)
    IdKind.values.foreach(k => k.isValid(null) shouldBe false)
  }

  test("well-formed IDs of every kind are accepted") {
    val good: Seq[(IdKind, String)] = Seq(
      IdKind.Researcher -> ResearcherA,
      IdKind.Researcher -> ResearcherB,
      IdKind.Work -> Work1,
      IdKind.Work -> "doi:10.5555/example.2024.1",
      IdKind.Work -> "openalex:W1234567",
      IdKind.Work -> "arxiv:2101.00001",
      IdKind.Work -> "arxiv:hep-th/9901001",
      IdKind.Venue -> "dblpvenue:conf/example",
      IdKind.Venue -> "openalex:S1234567",
      IdKind.Venue -> "issn:0317-8471",
      IdKind.Institution -> "ror:0abcdef12",
      IdKind.Institution -> "openalex:I1234567",
      IdKind.Topic -> "openalex:T10001",
      IdKind.Topic -> "topic:distributed-systems",
      IdKind.Mention -> mention1.mentionId,
      IdKind.CoauthorEdge -> edge.edgeId,
      IdKind.GraphEdge -> graphEdge.edgeId,
      IdKind.Chunk -> chunkId,
      IdKind.Evidence -> textEvidence.evidenceId,
      IdKind.Bundle -> bundle.bundleId,
      IdKind.Claim -> claim0.claimId,
      IdKind.Decision -> decision.decisionId,
      IdKind.Snapshot -> r(StableIds.snapshotId("dblp", "2026-10-01")),
      IdKind.Run -> RunId,
      IdKind.Query -> QueryId,
      IdKind.ContentHash -> chunkHash
    )
    for ((kind, id) <- good) withClue(s"$kind '$id': ")(kind.isValid(id) shouldBe true)
    s"${chunkHash.stripPrefix("sha256:")}".matches(Hex) shouldBe true
  }

  test("graph node type is recovered from the ID shape") {
    StableIds.nodeTypeOf(ResearcherA) shouldBe Some(NodeType.Researcher)
    StableIds.nodeTypeOf(mention1.mentionId) shouldBe Some(NodeType.AuthorMention)
    StableIds.nodeTypeOf(Work1) shouldBe Some(NodeType.Work)
    StableIds.nodeTypeOf("dblpvenue:conf/example") shouldBe Some(NodeType.Venue)
    StableIds.nodeTypeOf("ror:0abcdef12") shouldBe Some(NodeType.Institution)
    StableIds.nodeTypeOf("topic:distributed-systems") shouldBe Some(NodeType.Topic)
    StableIds.nodeTypeOf(chunkId) shouldBe Some(NodeType.TextChunk)
    StableIds.nodeTypeOf(r(StableIds.snapshotId("dblp", "2026-10-01"))) shouldBe
      Some(NodeType.DatasetSnapshot)
    StableIds.nodeTypeOf(edge.edgeId) shouldBe None
  }
}
