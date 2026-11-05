package scholarchain.entityresolution

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import java.nio.file.Files

class DoiAuthorLinkageSpec extends AnyFunSuite with Matchers:
  private val doi = "10.1007/978-0-387-31439-6_249"
  private val orcid = "0000-0002-1023-8325"
  private val mention =
    WorkAuthorEvidence(doi, "dblp:conf/example/Author", "Ada Lovelace", Some(orcid))
  private val candidate = PersonEvidence("openalex:A1", "A. Lovelace", Some(orcid), Set(doi))

  test("accepts one exact ORCID on the DOI-confirmed work when the name is compatible") {
    val result = DoiAuthorLinkage.resolve(mention, doiConfirmedByMetadata = true, Seq(candidate))
    result.status shouldBe LinkStatus.Accepted
    result.targetOrcid shouldBe Some(orcid)
    result.matchedWorkDoi shouldBe doi
    result.reason shouldBe "doi_and_orcid_and_name_agree"
  }

  test("a DOI match without person identifier remains ambiguous") {
    val noIdentifier = mention.copy(orcid = None)
    val result = DoiAuthorLinkage.resolve(noIdentifier, true, Seq(candidate))
    result.status shouldBe LinkStatus.Ambiguous
    result.reason shouldBe "doi_selects_work_not_author"
  }

  test("a DBLP ORCID assertion joins to an ORCID profile without inventing a profile DOI") {
    val profile =
      PersonEvidence("orcid:" + orcid, "Ada Lovelace", Some(orcid), Set.empty, identityOnly = true)
    val result = DoiAuthorLinkage.resolve(mention, doiConfirmedByMetadata = true, Seq(profile))
    result.status shouldBe LinkStatus.Accepted
    result.reason shouldBe "dblp_orcid_profile_name_and_doi_agree"
    result.targetResearcherId shouldBe Some("orcid:" + orcid)
  }

  test("does not accept a name disagreement when the ORCID agrees") {
    val conflicting = candidate.copy(rawName = "Grace Hopper")
    val result = DoiAuthorLinkage.resolve(mention, true, Seq(conflicting))
    result.status shouldBe LinkStatus.Conflict
    result.reason shouldBe "orcid_matches_but_name_conflicts"
  }

  test("reports conflicting author ORCIDs from DOI-linked metadata") {
    val conflicting = candidate.copy(orcid = Some("0000-0002-1825-0097"))
    val result = DoiAuthorLinkage.resolve(mention, true, Seq(conflicting))
    result.status shouldBe LinkStatus.Conflict
    result.reason shouldBe "metadata_author_orcid_conflicts_with_dblp"
  }

  test("reports duplicate source profiles with the same ORCID as ambiguous") {
    val duplicate = candidate.copy(sourceRecordId = "openalex:A2")
    val result = DoiAuthorLinkage.resolve(mention, true, Seq(candidate, duplicate))
    result.status shouldBe LinkStatus.Ambiguous
    result.candidateRecordIds shouldBe Vector("openalex:A1", "openalex:A2")
  }

  test("does not equate DOI-only or unconfirmed DOI evidence with a person match") {
    val byDoiOnly = candidate.copy(orcid = None)
    DoiAuthorLinkage.resolve(mention, true, Seq(byDoiOnly)).status shouldBe LinkStatus.Missing
    DoiAuthorLinkage.resolve(mention, false, Seq(candidate)).status shouldBe LinkStatus.Unmatched
  }

  test("accepts a unique position-backed OpenAlex author ID without ORCID") {
    val noOrcid = WorkAuthorEvidence(doi, "dblp:work:1", "Ada Lovelace", None, position = 1)
    val openAlex =
      PersonEvidence("https://openalex.org/A123", "Ada Lovelace", None, Set(doi), Some(1))
    val result = DoiAuthorLinkage.resolve(noOrcid, true, Seq(openAlex))
    result.status shouldBe LinkStatus.Accepted
    result.targetOrcid shouldBe None
    result.targetResearcherId shouldBe defined
    result.identityMethod shouldBe "OPENALEX_AUTHOR_ID"
  }

  test("a name and DOI without matching OpenAlex position and stable ID cannot resolve a person") {
    val noOrcid = WorkAuthorEvidence(doi, "dblp:work:1", "Ada Lovelace", None, position = 1)
    val wrongPosition =
      PersonEvidence("https://openalex.org/A123", "Ada Lovelace", None, Set(doi), Some(2))
    val noStableId = PersonEvidence("crossref:some-record", "Ada Lovelace", None, Set(doi), Some(1))
    DoiAuthorLinkage
      .resolve(noOrcid, true, Seq(wrongPosition, noStableId))
      .status shouldBe LinkStatus.Ambiguous
  }

  test("normalizes DOI resolver URLs and compares names conservatively") {
    DoiAuthorLinkage.normalizeDoi("https://doi.org/10.1007/ABC") shouldBe "10.1007/abc"
    DoiAuthorLinkage.compatibleName("Ada Lovelace", "A. Lovelace") shouldBe true
    DoiAuthorLinkage.compatibleName("Ada Lovelace", "Grace Hopper") shouldBe false
    DoiAuthorLinkage.compatibleName("Marcelo Bertalmío", "Marcelo Bertalmio") shouldBe true
    DoiAuthorLinkage.exactName("Marcelo Bertalmío", "Marcelo Bertalmio") shouldBe true
    DoiAuthorLinkage.compatibleName("", "Unknown") shouldBe false
  }

  test("sample loading ignores top-level OpenAlex author-search arrays") {
    val sampleRoot = java.nio.file.Path.of("datasets", "samples")
    assume(Files.isDirectory(sampleRoot.resolve("openalex")))
    val temp = Files.createTempDirectory("linkage-openalex-array-")
    val input = Files.createFile(temp.resolve("empty.jsonl"))
    val output = temp.resolve("result.jsonl")
    try {
      val summary = BoundedLinkageRunner.run(
        input,
        sampleRoot,
        output,
        "2026-11-04T00:00:00Z"
      )
      summary.workCount shouldBe 0
      summary.mentionCount shouldBe 0
      Files.exists(output) shouldBe true
    } finally {
      val _ = Files.deleteIfExists(output)
      val _ = Files.deleteIfExists(input)
      val _ = Files.deleteIfExists(temp)
    }
  }
