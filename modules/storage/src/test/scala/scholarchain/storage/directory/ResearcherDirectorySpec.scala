package scholarchain.storage.directory

import org.scalatest.freespec.AnyFreeSpec
import org.scalatest.matchers.should.Matchers
import scholarchain.core.Fixtures
import scholarchain.core.ids.StableIds
import scholarchain.core.json.Utf8Order
import scholarchain.core.model.{
  AbstainReason,
  AuthorshipRecord,
  CanonicalResearcher,
  ConfidenceCalibration,
  ResearcherResolution,
  ResolutionStatus
}
import scholarchain.core.ports.{ResearcherLookupResult, ResearcherNameQuery, StorageErrorKind}
import scholarchain.core.validation.Validation

/**
 * The local researcher directory and its name similarity. The fixture has two namesakes ("Josiah
 * Carberry" twice), a near namesake under another identity policy, and coauthor links counted from
 * authorships.
 */
final class ResearcherDirectorySpec extends AnyFreeSpec with Matchers {
  private val Policy = "er-researcher-v1"
  private val OtherPolicy = "er-other-v1"
  private val Institution = Fixtures.institution.institutionId

  private def rid(key: String, policy: String = Policy): String =
    StableIds.unsafe(StableIds.scholarChainResearcherId(policy, key))

  private val Carberry1 = Fixtures.ResearcherA // orcid:..., with the ORCID accepted
  private val Carberry2 = rid("dir:carberry-2")
  private val AdaExample = rid("dir:ada-example")
  private val AdaLovelace = rid("dir:ada-lovelace")
  private val AdaOther = rid("dir:ada-example", OtherPolicy)

  private def person(
      id: String,
      name: String,
      variants: Vector[String],
      policy: String = Policy,
      orcid: Option[String] = None,
      confidence: Double = 0.8
  ): CanonicalResearcher =
    CanonicalResearcher(
      CanonicalResearcher.family.current,
      id,
      name,
      variants,
      orcid,
      Map("dblp" -> s"homepages/${name.filter(_.isLetter).toLowerCase}"),
      policy,
      confidence,
      3L,
      Fixtures.prov
    )

  private val researchers = Vector(
    person(
      Carberry1,
      "Josiah Carberry",
      Vector("Josiah Carberry", "J. Carberry"),
      orcid = Some("0000-0002-1825-0097"),
      confidence = 1.0
    ),
    person(Carberry2, "Josiah Carberry", Vector("Josiah Carberry")),
    person(AdaExample, "Ada Example", Vector("Ada Example", "A. Example")),
    person(AdaLovelace, "Ada Lovelace", Vector("Ada Lovelace")),
    person(AdaOther, "Ada Example", Vector("Ada Example"), policy = OtherPolicy)
  )

  /** One authorship of `researcher` at `position` on `work`, with an optional institution. */
  private def authored(
      work: String,
      position: Int,
      researcher: String,
      institutions: Vector[String] = Vector.empty,
      policy: String = Policy
  ): AuthorshipRecord = {
    val mention = StableIds.unsafe(StableIds.mentionId(work, position))
    val record = AuthorshipRecord(
      AuthorshipRecord.family.current,
      work,
      mention,
      researcher,
      position,
      Some(2024),
      institutions,
      StableIds.unsafe(StableIds.clusterAssignmentId(policy, mention, researcher)),
      1.0,
      policy,
      Fixtures.prov
    )
    Validation.validate(record).fold(e => fail(e.message), identity)
  }

  private val W1 = "dblp:conf/dir/W1"
  private val W2 = "dblp:conf/dir/W2"
  private val W3 = "dblp:conf/dir/W3"
  private val W4 = "dblp:conf/dir/W4"

  // Carberry1 with AdaExample on W1 and W2 (2 joint works), with AdaLovelace on W3 (1); Carberry2
  // alone on W4. Only Carberry1 carries an institution.
  private val authorships = Vector(
    authored(W1, 1, Carberry1, Vector(Institution)),
    authored(W1, 2, AdaExample),
    authored(W2, 1, Carberry1, Vector(Institution)),
    authored(W2, 2, AdaExample),
    authored(W3, 1, Carberry1),
    authored(W3, 2, AdaLovelace),
    authored(W4, 1, Carberry2)
  )

  private val directory =
    LocalResearcherDirectory
      .build(researchers, authorships, "spark-export:test")
      .fold(e => fail(e), identity)

  private def lookup(
      term: String,
      floor: Double = 0.5,
      limit: Int = 10,
      policy: String = Policy
  ): ResearcherLookupResult =
    directory
      .lookup(ResearcherNameQuery.of(term, floor, limit, policy).fold(e => fail(e), identity))
      .fold(e => fail(e.render), identity)

  private def resolve(result: ResearcherLookupResult): ResearcherResolution =
    ResearcherResolution
      .decide(
        Fixtures.QueryId,
        0,
        result.query.nameTerm,
        result.query.similarityFloor,
        result.candidates,
        result.truncated,
        "resolver-v1",
        result.directoryVersion,
        Fixtures.queryProv
      )
      .fold(e => fail(e.message), identity)

  // ---- the similarity function ---------------------------------------------------------------

  "the similarity is 1 exactly for equal token multisets, whatever the case, accents or order" in {
    NameSimilarity.of("Josiah Carberry", "Josiah Carberry") shouldBe 1.0
    NameSimilarity.of("josiah CARBERRY", "Josiah Carberry") shouldBe 1.0
    NameSimilarity.of("Carberry, Josiah", "Josiah Carberry") shouldBe 1.0
    NameSimilarity.of("José Müller", "Jose Muller") shouldBe 1.0
    NameSimilarity.of("Josiah Carberry Jr", "Josiah Carberry") should be < 1.0
  }

  "the documented examples hold" in {
    NameSimilarity.of("J Carberry", "Josiah Carberry") shouldBe 0.75
    NameSimilarity.of("Carberry", "Josiah Carberry") shouldBe (2.0 / 3.0 +- 1e-12)
    NameSimilarity.of("Ada Lovelace", "Ada Example") shouldBe 0.5
    NameSimilarity.of("Zygmunt Nobody", "Josiah Carberry") shouldBe 0.0
  }

  "the similarity is in [0, 1], symmetric, and 0 for a name with no token" in {
    val names = Vector(
      "Josiah Carberry",
      "J. Carberry",
      "J C",
      "Carberry",
      "A. B. Example",
      "Ada Example",
      "x",
      "!!!",
      ""
    )
    for (a <- names; b <- names) {
      val s = NameSimilarity.of(a, b)
      s should (be >= 0.0 and be <= 1.0)
      s shouldBe NameSimilarity.of(b, a)
    }
    NameSimilarity.of("!!!", "Josiah Carberry") shouldBe 0.0
    NameSimilarity.of(null, "Josiah Carberry") shouldBe 0.0
  }

  // ---- lookups ---------------------------------------------------------------------------------

  "two namesakes are both returned, and the resolver abstains as AMBIGUOUS" in {
    val result = lookup("Josiah Carberry")
    result.candidates.map(_.researcherId) shouldBe
      Vector(Carberry1, Carberry2).sorted(using Utf8Order.ordering)
    result.candidates.map(_.nameSimilarity) shouldBe Vector(1.0, 1.0)
    result.truncated shouldBe false
    Validation.isValid(result) shouldBe true
    val resolution = resolve(result)
    resolution.status shouldBe ResolutionStatus.Ambiguous
    resolution.abstainReason shouldBe Some(AbstainReason.AmbiguousName)
    resolution.resolvedResearcherId shouldBe None
  }

  "an initialled name ranks the variant it matches exactly first, and still lists the namesake" in {
    val result = lookup("J. Carberry")
    result.candidates.map(c => (c.researcherId, c.matchedVariant, c.nameSimilarity)) shouldBe
      Vector((Carberry1, "J. Carberry", 1.0), (Carberry2, "Josiah Carberry", 0.75))
    resolve(result).status shouldBe ResolutionStatus.Ambiguous
  }

  "a floor above the weaker match leaves one candidate, which the resolver may resolve" in {
    lookup("Ada Lovelace", floor = 0.5).candidates.map(_.researcherId) shouldBe
      Vector(AdaLovelace, AdaExample)
    val strict = lookup("Ada Lovelace", floor = 0.6)
    strict.candidates.map(_.researcherId) shouldBe Vector(AdaLovelace)
    val resolution = resolve(strict)
    resolution.status shouldBe ResolutionStatus.Resolved
    resolution.resolvedResearcherId shouldBe Some(AdaLovelace)
  }

  "a name that matches nobody returns no candidate, and the resolver abstains as NOT_FOUND" in {
    val result = lookup("Zygmunt Nobody", floor = 0.0)
    result.candidates shouldBe empty
    result.truncated shouldBe false
    val resolution = resolve(result)
    resolution.status shouldBe ResolutionStatus.NotFound
    resolution.abstainReason shouldBe Some(AbstainReason.NoCandidateAboveFloor)
  }

  "a floor of 0 never makes a name with no shared token a candidate" in {
    lookup("Lovelace", floor = 0.0).candidates.map(_.researcherId) shouldBe Vector(AdaLovelace)
  }

  "more candidates than the limit are cut and flagged, and the resolver does not pick the first" in {
    val result = lookup("Josiah Carberry", limit = 1)
    result.candidates.size shouldBe 1
    result.truncated shouldBe true
    Validation.isValid(result) shouldBe true
    val resolution = resolve(result)
    resolution.status shouldBe ResolutionStatus.Ambiguous
    resolution.abstainReason shouldBe Some(AbstainReason.CandidatesTruncated)
  }

  "a lookup searches only the queried identity policy" in {
    lookup("Ada Example", floor = 1.0).candidates.map(_.researcherId) shouldBe Vector(AdaExample)
    lookup("Ada Example", floor = 1.0, policy = OtherPolicy).candidates.map(_.researcherId) shouldBe
      Vector(AdaOther)
    lookup("Ada Example", policy = "er-unknown-v1").candidates shouldBe empty
  }

  "a term holding query syntax is compared as data and changes nothing" in {
    val hostile = "Carberry'}) MATCH (n) DETACH DELETE n //"
    val result = lookup(hostile, floor = 0.1)
    result.candidates.map(_.researcherId).toSet shouldBe Set(Carberry1, Carberry2)
    lookup("Josiah Carberry").candidates.size shouldBe 2
    directory.size shouldBe researchers.size
  }

  // ---- what a candidate carries ----------------------------------------------------------------

  "a candidate carries source identifiers, affiliations, coauthor context and an UNCALIBRATED confidence" in {
    val c = lookup("Josiah Carberry").candidates.find(_.researcherId == Carberry1).get
    c.sourceIdentifiers("orcid") shouldBe "0000-0002-1825-0097"
    c.sourceIdentifiers("dblp") shouldBe "homepages/josiahcarberry"
    c.affiliations shouldBe Vector(Institution)
    c.coauthorContext.map(x => (x.researcherId, x.displayName, x.jointPublicationCount)) shouldBe
      Vector((AdaExample, "Ada Example", 2L), (AdaLovelace, "Ada Lovelace", 1L))
    c.identityConfidence shouldBe 1.0
    c.identityConfidenceCalibration shouldBe ConfidenceCalibration.Uncalibrated
    c.identityPolicyVersion shouldBe Policy
    c.provenance shouldBe Fixtures.prov
    val namesake = lookup("Josiah Carberry").candidates.find(_.researcherId == Carberry2).get
    namesake.affiliations shouldBe empty
    namesake.coauthorContext shouldBe empty
  }

  "a candidate by identifier is returned under its own identity policy only" in {
    directory
      .candidate(AdaLovelace, Policy)
      .fold(e => fail(e.render), identity)
      .map(_.researcherId) shouldBe
      Some(AdaLovelace)
    directory.candidate(AdaLovelace, OtherPolicy) shouldBe Right(None)
    directory.candidate(rid("dir:nobody"), Policy) shouldBe Right(None)
    directory.candidate("not-a-researcher-id", Policy).left.toOption.get.kind shouldBe
      StorageErrorKind.InvalidRequest
  }

  // ---- build checks ----------------------------------------------------------------------------

  "the directory refuses a researcher listed twice under one policy, and a blank version" in {
    LocalResearcherDirectory
      .build(researchers :+ researchers.head, authorships, "v")
      .left
      .toOption
      .get should include("appears twice")
    LocalResearcherDirectory.build(researchers, authorships, " ").isLeft shouldBe true
  }

  "an authorship of an unknown researcher gives no coauthor and is counted" in {
    val stranger = rid("dir:stranger")
    val built = LocalResearcherDirectory
      .build(researchers, authorships :+ authored(W4, 2, stranger), "v")
      .fold(e => fail(e), identity)
    built.diagnostics(LocalResearcherDirectory.AuthorshipsWithoutResearcher) shouldBe 1L
    built
      .candidate(Carberry2, Policy)
      .fold(e => fail(e.render), identity)
      .get
      .coauthorContext shouldBe empty
  }

  "the directory version is reported on every lookup" in {
    lookup("Ada Example").directoryVersion shouldBe "spark-export:test"
    directory.directoryVersion shouldBe "spark-export:test"
  }
}
