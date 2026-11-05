package scholarchain.entityresolution

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers

import scholarchain.core.model.SourceType
import scholarchain.entityresolution.TestSupport.*
import scholarchain.entityresolution.features.{FeatureCatalog, Features, NameStats}
import scholarchain.entityresolution.normalize.{Normalize, Similarity}

class NormalizeAndFeaturesSpec extends AnyFunSuite with Matchers {

  test("name parsing: order, punctuation, initials, particles, suffix, diacritics") {
    val n = Normalize.parseName("Müller, Hans-Peter")
    n.givenNames shouldBe Vector("hans", "peter")
    n.surname shouldBe "muller"
    Normalize.parseName("J.K. Rowling").givenNames shouldBe Vector("j", "k")
    Normalize.parseName("J.K. Rowling").initials shouldBe "jk"
    val v = Normalize.parseName("Ludwig van der Berg")
    v.surname shouldBe "van der berg"
    v.surnameKey shouldBe "vanderberg"
    val d = Normalize.parseName("Wei Zhang 0003")
    d.dblpSuffix shouldBe Some("0003")
    d.full shouldBe "wei zhang"
    Normalize.parseName("Plato").surname shouldBe "plato"
    Normalize.parseName("   ").surname shouldBe ""
  }

  test("transliteration: German umlauts, dotless i, stroke letters, sharp s") {
    Normalize.surnameKeys("Hans Müller") should contain allOf ("muller", "mueller")
    Normalize.surnameKeys("Hans Mueller") should contain("mueller")
    Normalize.fold("Bertalmı́o") shouldBe "bertalmio"
    Normalize.fold("Hlaváč Søren Łukasz Straße") shouldBe "hlavac soren lukasz strasse"
    val a = mention("conf/x/A1", 1, Vector("Hans Müller", "B C"))
    val b = mention(
      "W1",
      1,
      Vector("Hans Mueller", "D E"),
      source = SourceType.OpenAlex,
      dataset = "openalex"
    )
    Features.surnameMatch(a, b) shouldBe 1.0
    Features.nameSimilarity(a, b) should be >= 0.99
  }

  test("name order inversion and compound surnames are recognized, not equal") {
    val a = mention("conf/x/A1", 1, Vector("Wei Zhang", "B C"))
    val b = mention("conf/y/B1", 1, Vector("Zhang Wei", "D E"))
    Features.surnameMatch(a, b) shouldBe 0.7
    Features.nameSimilarity(a, b) shouldBe 1.0
    val c = mention("conf/x/C1", 1, Vector("Bernabé Dorronsoro Díaz", "B C"))
    val d = mention("conf/y/D1", 1, Vector("Bernabé Dorronsoro", "D E"))
    Features.surnameMatch(c, d) shouldBe 0.7
  }

  test("title markup and DOI prefixes are normalized") {
    Normalize.normalizeTitle("The <i>Power</i> of \\emph{Graphs}: $O(n)$ Time.") shouldBe
      "the power of graphs o n time"
    Normalize.doi("https://doi.org/10.1007/ABC.1") shouldBe Some("10.1007/abc.1")
    Normalize.doi("doi:10.1007/abc.1") shouldBe Some("10.1007/abc.1")
    Normalize.doi("not a doi") shouldBe None
    Normalize.dblpVenueKey("conf/cvpr/Foo14") shouldBe Some("conf/cvpr")
    Normalize.dblpVenueKey("single") shouldBe None
  }

  test("Jaro-Winkler and Jaccard behave on known values") {
    Similarity.jaroWinkler("martha", "marhta") should be(0.961 +- 0.001)
    Similarity.jaroWinkler("", "") shouldBe 1.0
    Similarity.jaroWinkler("abc", "") shouldBe 0.0
    Similarity.jaccard(Set(1, 2, 3), Set(2, 3, 4)) shouldBe 0.5
    Similarity.jaccard(Set.empty[Int], Set.empty[Int]) shouldBe 0.0
  }

  test("given-name and initials features: full, initial, conflict, missing") {
    def pair(x: String, y: String) = (
      mention("conf/x/A1", 1, Vector(x, "P Q")),
      mention("conf/y/B1", 1, Vector(y, "R S"))
    )
    val (a, b) = pair("John Smith", "John Smith")
    Features.givenNameCompat(a, b) shouldBe Some(1.0)
    val (c, d) = pair("J. Smith", "John Smith")
    Features.givenNameCompat(c, d) shouldBe Some(0.6)
    Features.initialsCompat(c, d) shouldBe Some(1.0)
    val (e, f) = pair("Wei Zhang", "Wen Zhang")
    Features.givenNameCompat(e, f) shouldBe Some(0.0)
    val (g, h) = pair("Mohammed Ali", "Mohamed Ali")
    Features.givenNameCompat(g, h) shouldBe Some(0.8)
    val (i, j) = pair("Plato", "Plato")
    Features.givenNameCompat(i, j) shouldBe None
    Features.initialsCompat(i, j) shouldBe None
    val (k, l) = pair("John A. Smith", "John Smith")
    Features.initialsCompat(k, l) shouldBe Some(0.7)
  }

  test("coauthor overlap saturates; features are omitted when evidence is unavailable") {
    val a = mention("conf/x/A1", 1, Vector("Ann Lee", "Bo Chen", "Cy Dee", "Di Eng"))
    val b = mention("conf/y/B1", 2, Vector("Bo Chen", "Ann Lee", "Cy Dee", "Di Eng"))
    val f = Features.compute(a, b, NameStats.empty, cfg)
    f("shared_coauthor_count") shouldBe 3.0
    f("coauthor_overlap") shouldBe 1.0
    val solo1 = mention("conf/x/S1", 1, Vector("Ann Lee"))
    val solo2 = mention("conf/y/S2", 1, Vector("Ann Lee"))
    val g = Features.compute(solo1, solo2, NameStats.empty, cfg)
    g.keySet should not contain "coauthor_overlap"
    g.keySet should not contain "citation_evidence"
    g.keySet should not contain "affiliation_compat"
    val noYear = mention("conf/z/Z1", 1, Vector("Ann Lee"), year = None)
    Features.compute(solo1, noYear, NameStats.empty, cfg).keySet should not contain "year_proximity"
  }

  test("year, venue, affiliation, external id, citation and source reliability features") {
    val a = mention(
      "conf/cvpr/A1",
      1,
      Vector("Ann Lee", "Bo Chen"),
      year = Some(2010),
      affiliations = Set("I1")
    )
    val b = mention(
      "conf/cvpr/B1",
      1,
      Vector("Ann Lee", "Di Eng"),
      year = Some(2015),
      affiliations = Set("I1", "I2")
    )
    val f = Features.compute(a, b, NameStats.empty, cfg)
    f("year_distance") shouldBe 5.0
    f("year_proximity") shouldBe 0.5
    f("venue_compat") shouldBe 1.0
    f("affiliation_compat") shouldBe 1.0
    f("source_reliability") shouldBe 1.0
    val c = mention("conf/iccv/C1", 1, Vector("Ann Lee", "Di Eng"), affiliations = Set("I9"))
    val g = Features.compute(a, c, NameStats.empty, cfg)
    g("venue_compat") shouldBe 0.0
    g("affiliation_compat") shouldBe 0.0
    val o = mention(
      "W1",
      1,
      Vector("Ann Lee", "Bo Chen"),
      source = SourceType.OpenAlex,
      dataset = "openalex"
    )
    Features.compute(a, o, NameStats.empty, cfg)("source_reliability") shouldBe 0.8
    val withCites = a.copy(citedWorks = Some(Set("w1", "w2", "w3")))
    val withCites2 = b.copy(citedWorks = Some(Set("w2", "w3", "w9")))
    Features.compute(withCites, withCites2, NameStats.empty, cfg)("citation_evidence") should be(
      2.0 / 3 +- 1e-9
    )
    val o1 =
      a.copy(externalIds = Map(scholarchain.core.model.IdentifierScheme.Orcid -> Set(Orcid1)))
    val o2 =
      b.copy(externalIds = Map(scholarchain.core.model.IdentifierScheme.Orcid -> Set(Orcid2)))
    Features.sharedExternalId(o1, o2) shouldBe Some(0.0)
    Features.sharedExternalId(o1, o1) shouldBe Some(1.0)
    Features.sharedExternalId(a, b) shouldBe None
  }

  test("name rarity: common names score lower than rare names") {
    Features.nameRarity(1) shouldBe 1.0
    Features.nameRarity(2) shouldBe 0.5
    Features.nameRarity(500) should be < Features.nameRarity(3)
    val m = mention("conf/x/A1", 1, Vector("Wei Zhang", "B C"))
    NameStats(Map(m.name.full -> 120)).frequency(m) shouldBe 120
    NameStats.empty.frequency(m) shouldBe 1
  }

  test("every computed feature is catalogued; raw features are exactly the catalogued raw names") {
    val a = mention(
      "conf/cvpr/A1",
      1,
      Vector("Ann Lee", "Bo Chen"),
      orcid = Some(Orcid1),
      affiliations = Set("I1")
    )
    val b = mention(
      "conf/cvpr/B1",
      2,
      Vector("Bo Chen", "Ann Lee"),
      orcid = Some(Orcid1),
      affiliations = Set("I1")
    )
    val all =
      Features.compute(a, b, NameStats.empty, cfg).keySet ++ Features.rawFeatures(a, b).keySet
    all.diff(FeatureCatalog.names) shouldBe empty
    Features.rawFeatures(a, b).keySet shouldBe FeatureCatalog.hadoopRawNames.toSet
    FeatureCatalog.hadoopRawNames shouldBe Vector(
      "relative_position_distance",
      "same_dataset",
      "same_orcid",
      "same_venue",
      "shared_affiliation_count",
      "year_distance"
    )
    // No feature name may smuggle a decision, score, threshold, weight or label (core rule).
    FeatureCatalog.names.foreach { n =>
      n should fullyMatch regex "[a-z][a-z0-9_]{0,63}"
      n should not startWith "gold"
      n should not startWith "label"
      n should not startWith "split"
      Set(
        "score",
        "confidence",
        "probability",
        "decision",
        "verdict",
        "match",
        "weight",
        "threshold",
        "outcome"
      ) should not contain n
    }
  }

  test("every scored catalogue feature has a policy weight or is documented as unweighted") {
    val weighted = policy.featureWeights.keySet
    val scored = FeatureCatalog.all.filter(_.scored).map(_.name).toSet
    weighted.diff(scored) shouldBe empty
    scored.diff(weighted) shouldBe empty
    FeatureCatalog.all.foreach(_.definition should not be empty)
  }

  test("comma form keeps a trailing particle with the surname, as the given-first form does") {
    val a = Normalize.parseName("Beethoven, Ludwig van")
    a.surnameKey shouldBe "vanbeethoven"
    a.surnameKey shouldBe Normalize.parseName("Ludwig van Beethoven").surnameKey
    a.givenNames shouldBe Vector("ludwig")
    Normalize.parseName("Berg, Ludwig van der").surnameKey shouldBe
      Normalize.parseName("Ludwig van der Berg").surnameKey
    // A sole given token is never taken from the given part.
    Normalize.parseName("Beethoven, van").givenNames shouldBe Vector("van")
    Normalize.parseName("Beethoven, van").surnameKey shouldBe "beethoven"
    // No particle: unchanged.
    Normalize.parseName("Müller, Hans-Peter").surname shouldBe "muller"
  }
}
