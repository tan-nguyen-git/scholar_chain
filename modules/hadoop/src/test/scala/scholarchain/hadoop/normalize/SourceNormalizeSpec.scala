package scholarchain.hadoop.normalize

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Files

import scala.jdk.CollectionConverters.*

import org.scalatest.funsuite.AnyFunSuite
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.hadoop.common.*
import scholarchain.hadoop.testkit.Fx

final class SourceNormalizeSpec extends AnyFunSuite {
  private def run(
      logic: JsonNormalizeLogic,
      datasetId: String,
      ver: String,
      file: java.nio.file.Path
  ) = {
    val em = new Fx.Capture
    logic.map(
      Fx.cfg(datasetId = datasetId, version = ver),
      em,
      file.toString,
      0L,
      Files.readString(file, UTF_8)
    )
    em
  }
  private def works(em: Fx.Capture) =
    em.values("works").map(v => WorkLine.decode(v).toOption.get.work)

  private val oa = Fx.samples.resolve("openalex")
  private val cr = Fx.samples.resolve("crossref")
  private val oc = Fx.samples.resolve("orcid")

  test("OpenAlex work: source ids, ORCIDs, affiliations, topics and institutions are preserved") {
    val em = run(
      new OpenAlexNormalizeLogic,
      "openalex",
      "api-2026-11-04",
      oa.resolve("work-10.1007_978-0-387-31439-6_645.json")
    )
    val w = works(em).head
    assert(w.workId == "openalex:W4235673485" && w.sourceRecordId == "W4235673485")
    assert(w.doi.contains("10.1007/978-0-387-31439-6_645") && w.year.contains(2014))
    assert(w.authors.size == 2 && w.authors.map(_.position) == Vector(1, 2))
    val first = w.authors.head
    assert(
      first.orcid.contains("0000-0001-8079-2797") && first.sourceAuthorId.contains("A5057113537")
    )
    assert(first.affiliationIds == Vector("openalex:I159176309"))
    assert(first.rawName == "Peer Stelldinger" && first.normalizedName == "peer stelldinger")
    assert(
      w.provenance.sources == Vector(
        SourceRef(SourceType.OpenAlex, "openalex", "api-2026-11-04", "W4235673485")
      )
    )
    assert(em.counts(Ctr.Accepted) == 1 && em.counts(Ctr.Rejected) == 0)
    val topics = em.values("topics").map(Json.decode[Topic](_).toOption.get)
    assert(
      topics.nonEmpty && topics.forall(t =>
        t.taxonomy == "openalex-topics" && t.topicId.startsWith("openalex:T")
      )
    )
    val inst = em.values("institutions").map(Json.decode[Institution](_).toOption.get)
    assert(
      inst.exists(i => i.institutionId == "openalex:I159176309" && i.rorId.contains("00g30e956"))
    )
  }

  test("every OpenAlex sample work normalizes; author search results are rejected as unsupported") {
    val files = Files.list(oa).iterator().asScala.toVector.sortBy(_.getFileName.toString)
    val results = files.filter(_.getFileName.toString.endsWith(".json")).map { f =>
      f.getFileName.toString -> run(new OpenAlexNormalizeLogic, "openalex", "api-2026-11-04", f)
    }
    val (workFiles, authorFiles) = results.partition(_._1.startsWith("work-"))
    assert(workFiles.size == 5 && workFiles.forall(_._2.counts(Ctr.Accepted) == 1))
    assert(authorFiles.size == 5)
    authorFiles.foreach { case (_, em) =>
      assert(em.counts(Ctr.Accepted) == 0 && em.counts(Ctr.Rejected) == 1)
      val r = Json.decode[RejectedRecord](em.values("rejects").head).toOption.get
      assert(
        r.reason == RejectReason.UnsupportedRecordType && r.provenance.pipelineRunId == Fx.RunId
      )
    }
  }

  test("Crossref work: DOI-based id, author order, no invented ORCID") {
    val em = run(
      new CrossrefNormalizeLogic,
      "crossref",
      "api-2026-11-04",
      cr.resolve("10.1007_978-0-387-31439-6_645.json")
    )
    val w = works(em).head
    assert(w.workId == "doi:10.1007/978-0-387-31439-6_645" && w.source == SourceType.Crossref)
    assert(w.authors.map(_.rawName) == Vector("Peer Stelldinger", "Longin Jan Latecki"))
    assert(w.authors.forall(_.orcid.isEmpty) && w.year.contains(2014))
  }

  test("Crossref: five sample works accepted, malformed JSON and a message without DOI rejected") {
    val ok =
      Files.list(cr).iterator().asScala.filter(_.getFileName.toString.endsWith(".json")).toVector
    assert(
      ok.size == 5 && ok.forall(f =>
        run(new CrossrefNormalizeLogic, "crossref", "v", f).counts(Ctr.Accepted) == 1
      )
    )
    val tmp = Fx.tempDir("cr-bad-")
    try {
      val bad = tmp.resolve("bad.json")
      Files.writeString(bad, "{not json")
      val em = run(new CrossrefNormalizeLogic, "crossref", "v", bad)
      assert(
        em.counts(Ctr.Rejected) == 1 && em.counts(
          Ctr.rejectReason(RejectReason.MalformedRecord)
        ) == 1
      )
      val nodoi = tmp.resolve("nodoi.json")
      Files.writeString(nodoi, """{"message":{"title":["x"]}}""")
      val em2 = run(new CrossrefNormalizeLogic, "crossref", "v", nodoi)
      assert(em2.counts(Ctr.MissingKey) == 1 && em2.counts(Ctr.Rejected) == 1)
    } finally Fx.deleteTree(tmp)
  }

  test(
    "ORCID profile (skipped when the untracked payloads are absent): works keep the ORCID iD in ids"
  ) {
    val f = oc.resolve("0000-0001-8079-2797.json")
    assume(Files.isRegularFile(f), "ORCID payloads are not in git; skipped in a clean clone")
    val em = run(new OrcidNormalizeLogic, "orcid", "api-2026-11-04", f)
    val ws = works(em)
    assert(
      ws.nonEmpty && ws.forall(_.source == SourceType.Orcid) && _isOrcidKey(_.sourceRecordId, ws)
    )
    assert(ws.forall(_.provenance.sources.head.recordId.startsWith("0000-0001-8079-2797/work/")))
    assert(ws.forall(_.authors.isEmpty))
    assert(em.counts(Ctr.Accepted) == ws.size.toLong)
    assert(em.counts(Ctr.Rejected) == em.values("rejects").size.toLong)
  }

  private def _isOrcidKey(f: WorkRecord => String, ws: Vector[WorkRecord]): Boolean =
    ws.forall(w => f(w).startsWith("0000-0001-8079-2797/work/"))

  test(
    "ORCID: a work group without DOI is a visible MISSING_KEY reject; a bad profile id is rejected"
  ) {
    val em = new Fx.Capture
    val json =
      """{"orcid-identifier":{"path":"0000-0002-1825-0097"},"activities-summary":{"works":{"group":[
        |{"work-summary":[{"put-code":5,"title":{"title":{"value":"No doi here"}}}]},
        |{"external-ids":{"external-id":[{"external-id-type":"doi","external-id-value":"10.5555/abc"}]},
        | "work-summary":[{"put-code":6,"title":{"title":{"value":"With doi"}},"publication-date":{"year":{"value":"2021"}}}]}
        |]}}}""".stripMargin
    new OrcidNormalizeLogic().map(
      Fx.cfg(datasetId = "orcid", version = "v"),
      em,
      "p.json",
      0L,
      json
    )
    assert(
      works(em).map(_.workId) == Vector("doi:10.5555/abc") && works(em).head.year.contains(2021)
    )
    assert(em.counts(Ctr.MissingKey) == 1 && em.counts(Ctr.Rejected) == 1)
    val bad = new Fx.Capture
    new OrcidNormalizeLogic().map(
      Fx.cfg(datasetId = "orcid", version = "v"),
      bad,
      "p.json",
      0L,
      """{"orcid-identifier":{"path":"0000-0000-0000-0002"}}"""
    )
    assert(bad.counts(Ctr.rejectReason(RejectReason.MalformedIdentifier)) == 1)
  }

  test(
    "an invalid ORCID on an OpenAlex author is dropped from the mention with a visible reject line"
  ) {
    val json =
      """{"id":"https://openalex.org/W9","title":"T","doi":null,"publication_year":2020,
        |"authorships":[{"author":{"id":"https://openalex.org/A1","display_name":"Ann Lee","orcid":"https://orcid.org/0000-0000-0000-0000"},
        |"raw_author_name":"Ann Lee","institutions":[]}]}""".stripMargin
    val em = new Fx.Capture
    new OpenAlexNormalizeLogic().map(
      Fx.cfg(datasetId = "openalex", version = "v"),
      em,
      "w.json",
      0L,
      json
    )
    val w = works(em).head
    assert(w.authors.head.orcid.isEmpty && w.authors.head.sourceAuthorId.contains("A1"))
    assert(em.counts(Ctr.IdentifierAssertionsRejected) == 1 && em.values("rejects").size == 1)
    assert(em.counts(Ctr.Rejected) == 0)
  }

  test("name normalization: Unicode composition, case and white space") {
    assert(Names.normalize("  Marcelo   Bertalmío ") == "marcelo bertalmío")
    assert(Names.normalize("Bertalmío") == Names.normalize("Bertalmío")) // NFD vs NFC
    assert(Names.normalizeTitle("Digitization.") == "digitization")
  }

}
