package scholarchain.core

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.core.ids.{ExactIdentifiers, StableIds}
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.core.validation.{ErrorCode, Validation, Validator}

/** Module contract tests for the Phase 4 ingestion contracts: rejects, exact IDs, Spark export. */
class IngestionContractSpec extends AnyFunSuite with Matchers {
  import Fixtures.*
  import TestSupport.*

  private def n(s: IdentifierScheme, raw: String) = ExactIdentifiers.normalize(s, raw)

  // ---- RejectedRecord ---------------------------------------------------------------------------

  test("reject: fromRaw hashes the whole raw text and bounds the excerpt") {
    val raw = "x" * 2000
    val r = ok(
      RejectedRecord.fromRaw(
        RejectReason.SchemaFailure,
        "d",
        snapshot,
        "f.xml",
        Some(0L),
        None,
        raw,
        keepExcerpt = true,
        prov
      )
    )
    r.rawExcerpt.get.length shouldBe RejectedRecord.MaxExcerptChars
    r.rawHash shouldBe StableIds.textHash(raw)
    val none = ok(
      RejectedRecord.fromRaw(
        RejectReason.MissingKey,
        "d",
        snapshot,
        "f.xml",
        None,
        Some("k"),
        raw,
        keepExcerpt = false,
        prov
      )
    )
    none.rawExcerpt shouldBe None
  }

  private def excerptOf(raw: String) = ok(
    RejectedRecord.fromRaw(
      RejectReason.SchemaFailure,
      "d",
      snapshot,
      "f.xml",
      Some(0L),
      None,
      raw,
      keepExcerpt = true,
      prov
    )
  ).rawExcerpt.get

  test("reject: truncation never splits a surrogate pair at the 512 boundary") {
    val raw = "a" * 511 + "\uD83D\uDE00" + "tail"
    val e = excerptOf(raw)
    e shouldBe "a" * 511
    e.length should be <= RejectedRecord.MaxExcerptChars
    RejectedRecord.hasLoneSurrogate(e) shouldBe false
    val fits = excerptOf("a" * 510 + "\uD83D\uDE00" + "tail")
    fits.length shouldBe 512
    fits.endsWith("\uD83D\uDE00") shouldBe true
  }

  test("reject: lone surrogates in raw input are replaced, hash still covers the original") {
    val raw = "ab\uD800cd\uDC00"
    val e = excerptOf(raw)
    e shouldBe "ab\uFFFDcd\uFFFD"
    val r = ok(
      RejectedRecord.fromRaw(
        RejectReason.SchemaFailure,
        "d",
        snapshot,
        "f.xml",
        Some(0L),
        None,
        raw,
        keepExcerpt = true,
        prov
      )
    )
    r.rawHash shouldBe StableIds.textHash(raw)
  }

  test("reject: validator rejects a lone surrogate in rawExcerpt") {
    codesOf(rejected.copy(rawExcerpt = Some("a\uD83D"))) should contain(ErrorCode.Invariant)
    codesOf(rejected.copy(rawExcerpt = Some("\uDE00b"))) should contain(ErrorCode.Invariant)
    codesOf(rejected.copy(rawExcerpt = Some("\uD83D\uDE00"))) should not contain ErrorCode.Invariant
  }

  test("reject: needs offset or key, a non-negative offset, and a snapshot present in provenance") {
    codesOf(rejected.copy(offset = None, recordKey = None)) should contain(ErrorCode.Invariant)
    codesOf(rejected.copy(offset = Some(-1L))) should contain(ErrorCode.NumericRange)
    codesOf(rejected.copy(snapshot = snapshot.copy(datasetVersion = "other"))) should contain(
      ErrorCode.Invariant
    )
    codesOf(rejected.copy(rawExcerpt = Some("y" * 513))) should contain(ErrorCode.Invariant)
    codesOf(rejected.copy(rawHash = "sha256:abc")) should contain(ErrorCode.MalformedId)
    codesOf(rejected.copy(detail = " ")) should contain(ErrorCode.Blank)
  }

  test("reject: reason is a closed set; unknown names fail decoding") {
    val bad = set(golden("RejectedRecord"), "reason", ujson.Str("WHATEVER"))
    Json.decode[RejectedRecord](bad).fold(_.codes, _ => Set.empty) shouldBe Set(
      ErrorCode.MalformedJson
    )
    RejectReason.values.map(_.wire).distinct.length shouldBe RejectReason.values.length
  }

  // ---- Exact identifier normalization -----------------------------------------------------------

  test("normalize: DOI, arXiv, ORCID, OpenAlex, Semantic Scholar known answers") {
    n(IdentifierScheme.Doi, " HTTPS://doi.org/10.5555/Example.2024.1 ".toLowerCase.trim) shouldBe
      Right("10.5555/example.2024.1")
    n(IdentifierScheme.Doi, "doi:10.1000/ABC") shouldBe Right("10.1000/abc")
    n(IdentifierScheme.Arxiv, "arXiv:2101.00001v3") shouldBe Right("2101.00001")
    n(IdentifierScheme.Arxiv, "hep-th/9901001v2") shouldBe Right("hep-th/9901001")
    n(IdentifierScheme.Orcid, "https://orcid.org/0000-0002-1825-0097") shouldBe
      Right("0000-0002-1825-0097")
    n(IdentifierScheme.Orcid, "0000-0002-1694-233x") shouldBe Right("0000-0002-1694-233X")
    n(IdentifierScheme.OpenAlex, "https://openalex.org/w2741809807") shouldBe Right("W2741809807")
    n(IdentifierScheme.OpenAlex, "A5023888391") shouldBe Right("A5023888391")
    val sha = "0123456789abcdef0123456789abcdef01234567"
    n(IdentifierScheme.SemanticScholar, sha.toUpperCase) shouldBe Right(s"paper:$sha")
    n(IdentifierScheme.SemanticScholar, "CorpusId:12345") shouldBe Right("corpus:12345")
    n(IdentifierScheme.SemanticScholar, "author:99") shouldBe Right("author:99")
  }

  test("normalize: malformed values of every scheme are errors") {
    for (
      (s, raw) <- Seq(
        IdentifierScheme.Doi -> "not-a-doi",
        IdentifierScheme.Doi -> "",
        IdentifierScheme.Arxiv -> "21.1",
        IdentifierScheme.Orcid -> "0000-0002-1825-0098",
        IdentifierScheme.OpenAlex -> "I123",
        IdentifierScheme.OpenAlex -> "W0123",
        IdentifierScheme.SemanticScholar -> "abc",
        IdentifierScheme.SemanticScholar -> "corpus:0"
      )
    ) withClue(s"$s '$raw': ")(n(s, raw).isLeft shouldBe true)
    ExactIdentifiers.normalize(IdentifierScheme.Doi, null).isLeft shouldBe true
  }

  test("normalize is idempotent and keys parse back") {
    val samples = Seq(
      IdentifierScheme.Doi -> "10.5555/example.2024.1",
      IdentifierScheme.Arxiv -> "2101.00001",
      IdentifierScheme.Orcid -> "0000-0002-1825-0097",
      IdentifierScheme.OpenAlex -> "W2741809807",
      IdentifierScheme.SemanticScholar -> "corpus:12345"
    )
    for ((s, v) <- samples) {
      n(s, v) shouldBe Right(v)
      val k = ExactIdentifiers.keyOfNormalized(s, v).fold(m => fail(m), identity)
      k shouldBe s"${s.keyPrefix}:$v"
      ExactIdentifiers.parseKey(k) shouldBe Right((s, v))
      ExactIdentifiers.indexKey(s, v) shouldBe Right(k)
    }
    ExactIdentifiers.parseKey("nope:1").isLeft shouldBe true
    ExactIdentifiers.keyOfNormalized(IdentifierScheme.Doi, "10.5555/UPPER").isLeft shouldBe true
  }

  test(
    "owner kinds: DOI/arXiv/OpenAlex W/S2 paper are works; ORCID/OpenAlex A/S2 author mentions"
  ) {
    def k(s: IdentifierScheme, v: String) = ExactIdentifiers.ownerKindOf(s, v)
    k(IdentifierScheme.Doi, "10.1/x") shouldBe Right(IdentifierOwnerKind.Work)
    k(IdentifierScheme.OpenAlex, "W1") shouldBe Right(IdentifierOwnerKind.Work)
    k(IdentifierScheme.OpenAlex, "A1") shouldBe Right(IdentifierOwnerKind.AuthorMention)
    k(IdentifierScheme.Orcid, "0000-0002-1825-0097") shouldBe Right(
      IdentifierOwnerKind.AuthorMention
    )
    k(IdentifierScheme.SemanticScholar, "author:7") shouldBe Right(
      IdentifierOwnerKind.AuthorMention
    )
    k(IdentifierScheme.SemanticScholar, "corpus:7") shouldBe Right(IdentifierOwnerKind.Work)
    k(IdentifierScheme.Doi, "NOT").isLeft shouldBe true
  }

  // ---- Index entry, match, conflict -------------------------------------------------------------

  test("index entry: create normalizes the raw value and derives key and owner kind") {
    indexEntry.indexKey shouldBe "doi:10.5555/example.2024.1"
    indexEntry.value shouldBe "10.5555/example.2024.1"
    indexEntry.ownerKind shouldBe IdentifierOwnerKind.Work
    val mention = ok(
      ExactIdentifierIndexEntry.create(
        IdentifierScheme.Orcid,
        "https://orcid.org/0000-0002-1825-0097",
        mention1.mentionId,
        prov
      )
    )
    mention.ownerKind shouldBe IdentifierOwnerKind.AuthorMention
    codes(
      ExactIdentifierIndexEntry.create(IdentifierScheme.Doi, "bad", Work1, prov)
    ) should contain(ErrorCode.MalformedId)
  }

  test("index entry: key, value, owner kind and owner ID shape are cross-checked") {
    codesOf(indexEntry.copy(indexKey = "doi:10.5555/other")) should contain(ErrorCode.IdMismatch)
    codesOf(indexEntry.copy(value = "10.5555/UPPER")) should contain(ErrorCode.MalformedId)
    codesOf(indexEntry.copy(ownerKind = IdentifierOwnerKind.AuthorMention)) should contain(
      ErrorCode.Invariant
    )
    codesOf(indexEntry.copy(ownerId = mention1.mentionId)) should contain(ErrorCode.MalformedId)
    codesOf(indexEntry.copy(provenance = null)) should contain(ErrorCode.Missing)
  }

  test("match: needs two or more distinct owners sorted by UTF-8 order") {
    exactMatch.ownerIds shouldBe Vector(Work1, "openalex:W2741809807")
    codesOf(exactMatch.copy(ownerIds = Vector(Work1))) should contain(ErrorCode.Invariant)
    codesOf(exactMatch.copy(ownerIds = exactMatch.ownerIds.reverse)) should contain(
      ErrorCode.Invariant
    )
    codesOf(exactMatch.copy(ownerIds = Vector(Work1, Work1))) should contain(ErrorCode.Invariant)
    codesOf(exactMatch.copy(ownerIds = Vector(Work1, ResearcherA))) should contain(
      ErrorCode.MalformedId
    )
  }

  test("conflict: shape depends on the conflict kind; keys and owners are sorted") {
    exactConflict.indexKeys shouldBe Vector(
      "doi:10.5555/example.2024.1",
      "doi:10.5555/example.2024.2"
    )
    codesOf(exactConflict.copy(ownerIds = Vector(Work1, Work2))) should contain(ErrorCode.Invariant)
    codesOf(exactConflict.copy(indexKeys = Vector("doi:10.5555/example.2024.1"))) should contain(
      ErrorCode.Invariant
    )
    codesOf(exactConflict.copy(indexKeys = exactConflict.indexKeys.reverse)) should contain(
      ErrorCode.Invariant
    )
    codesOf(exactConflict.copy(indexKeys = Vector("doi:10.5555/a", "arxiv:2101.00001"))) should
      contain(ErrorCode.Invariant)
    val dup = ok(
      ExactIdentifierConflict.create(
        ConflictKind.SameSourceDuplicateKey,
        IdentifierScheme.Doi,
        IdentifierOwnerKind.Work,
        Vector("doi:10.5555/example.2024.1"),
        Vector(Work2, Work1),
        "two DBLP records share a DOI",
        prov
      )
    )
    dup.ownerIds shouldBe Vector(Work1, Work2)
    val cross = ExactIdentifierConflict.create(
      ConflictKind.CrossSchemeDisagreement,
      IdentifierScheme.Arxiv,
      IdentifierOwnerKind.Work,
      Vector("arxiv:2101.00001", "arxiv:2101.00002"),
      Vector(Work1, "openalex:W1"),
      "joined by DOI, arXiv IDs differ",
      graphProv
    )
    cross.isRight shouldBe true
  }

  // ---- Spark export -----------------------------------------------------------------------------

  test("export: six families with stable directory names and line types") {
    ExportFamily.values.map(f => f.dir -> f.lineType).toVector shouldBe Vector(
      "work" -> "WorkRecord",
      "author-mention" -> "AuthorMention",
      "team" -> "PublicationTeam",
      "pair-candidate" -> "CoauthorPairCandidate",
      "topic" -> "Topic",
      "institution" -> "Institution"
    )
  }

  test("export: partition directory carries family, dataset, snapshot and run ID") {
    SparkExport.partitionDir(
      "s3://bucket/curated/",
      ExportFamily.Team,
      "dblp",
      "2026-10-01",
      RunId
    ) shouldBe Right(
      s"s3://bucket/curated/export/v1/team/dataset=dblp/snapshot=2026-10-01/run=$RunId"
    )
    SparkExport.partitionDir("r", ExportFamily.Work, "dblp", "../x", RunId).isLeft shouldBe true
    SparkExport.partitionDir("r", ExportFamily.Work, "d/b", "1", RunId).isLeft shouldBe true
    SparkExport.partitionDir("r", ExportFamily.Work, "dblp", "1", "run-1").isLeft shouldBe true
    SparkExport.partitionDir(" ", ExportFamily.Work, "dblp", "1", RunId).isLeft shouldBe true
    SparkExport.partFileName(7, ExportCompression.Gzip) shouldBe "part-00007.jsonl.gz"
    SparkExport.partFileName(12345, ExportCompression.None) shouldBe "part-12345.jsonl"
  }

  test("export: partitionIndex is deterministic, in range, and spreads keys") {
    val keys = (1 to 200).map(i => s"dblp:conf/example/K$i")
    val idx = keys.map(SparkExport.partitionIndex(_, 8))
    idx.forall(i => i >= 0 && i < 8) shouldBe true
    idx shouldBe keys.map(SparkExport.partitionIndex(_, 8))
    idx.distinct.size shouldBe 8
    SparkExport.partitionIndex(Work1, 1) shouldBe 0
    // SHA-256("dblp:conf/example/CarberryE24") starts with the bytes pinned below.
    val h = java.security.MessageDigest
      .getInstance("SHA-256")
      .digest(Work1.getBytes("UTF-8"))
    val expected =
      (((h(0) & 0x7f) << 24) | ((h(1) & 0xff) << 16) | ((h(2) & 0xff) << 8) | (h(3) & 0xff)) % 16
    SparkExport.partitionIndex(Work1, 16) shouldBe expected
    an[IllegalArgumentException] should be thrownBy SparkExport.partitionIndex("k", 0)
  }

  test("export: partition keys of work, mention, team and pair share the work ID") {
    SparkExport.keyOf(work) shouldBe Work1
    SparkExport.keyOf(mention1) shouldBe Work1
    SparkExport.keyOf(team) shouldBe Work1
    SparkExport.keyOf(pairCandidate) shouldBe Work1
  }

  test("export: lines are single-line canonical JSON that round-trip and reject invalid lines") {
    val line = SparkExport.encodeLine(pairCandidate).fold(m => fail(m), identity)
    line should not include "\n"
    SparkExport.decodeLine[CoauthorPairCandidate](line) shouldBe Right(pairCandidate)
    SparkExport.decodeLine[WorkRecord](SparkExport.encodeLine(work).getOrElse(fail())) shouldBe
      Right(work)
    SparkExport
      .decodeLine[CoauthorPairCandidate](line.replace("\"positionA\":1", "\"positionA\":0"))
      .isLeft shouldBe true
    SparkExport.encodeLine(pairCandidate.copy(provenance = null)).isLeft shouldBe true
  }

  test("export manifest: counts must add up and partitions must exist") {
    codesOf(exportManifest.copy(recordCount = 9L)) should contain(ErrorCode.Invariant)
    codesOf(exportManifest.copy(partitionRecordCounts = Vector.empty, recordCount = 0L)) should
      contain(ErrorCode.Missing)
    codesOf(exportManifest.copy(partitionRecordCounts = Vector(-1L, 9L))) should contain(
      ErrorCode.NumericRange
    )
    exportManifest.partitionCount shouldBe 3
  }

  // ---- CoauthorPairCandidate positions and order ------------------------------------------------

  test("pair candidate: positions follow their researcher when the pair is canonicalized") {
    val ab = ok(
      CoauthorPairCandidate.create(ResearcherA, ResearcherB, 1, 2, Work1, 2024, 2, "er-v1", prov)
    )
    val ba = ok(
      CoauthorPairCandidate.create(ResearcherB, ResearcherA, 2, 1, Work1, 2024, 2, "er-v1", prov)
    )
    ab shouldBe ba
    (ab.researcherA, ab.positionA, ab.researcherB, ab.positionB) shouldBe
      (ResearcherA, 1, ResearcherB, 2)
    // "orcid:" sorts before "scr:" by UTF-8 bytes, so the orcid researcher is A even at position 3.
    val late = ok(
      CoauthorPairCandidate.create(ResearcherB, ResearcherA, 1, 3, Work1, 2024, 3, "er-v1", prov)
    )
    (late.researcherA, late.positionA, late.researcherB, late.positionB) shouldBe
      (ResearcherA, 3, ResearcherB, 1)
  }

  test("pair candidate: positions must be >= 1 and distinct; work, year and provenance required") {
    codesOf(pairCandidate.copy(positionA = 0)) should contain(ErrorCode.NumericRange)
    codesOf(pairCandidate.copy(positionB = pairCandidate.positionA)) should contain(
      ErrorCode.Invariant
    )
    codesOf(pairCandidate.copy(year = 99)) should contain(ErrorCode.TimeWindow)
    codesOf(pairCandidate.copy(provenance = null)) should contain(ErrorCode.Missing)
    val swapped = set(
      set(golden("CoauthorPairCandidate"), "researcherA", ujson.Str(ResearcherB)),
      "researcherB",
      ujson.Str(ResearcherA)
    )
    Json.decode[CoauthorPairCandidate](swapped).fold(_.codes, _ => Set.empty) should contain(
      ErrorCode.PairOrder
    )
    val noPos = without(golden("CoauthorPairCandidate"), "positionA")
    Json.decode[CoauthorPairCandidate](noPos).fold(_.codes, _ => Set.empty) shouldBe Set(
      ErrorCode.Missing
    )
  }

  private def codesOf[A: Validator](a: A): Set[ErrorCode] = codes(Validation.validate(a))
}
