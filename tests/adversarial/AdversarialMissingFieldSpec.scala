package scholarchain.adversarial

import org.scalatest.funsuite.AnyFunSuite
import scholarchain.core.model.*
import scholarchain.hadoop.common.Ctr

import AdvSupport.*

/** Missing and odd optional fields in DBLP records, in J01 and J07. */
final class AdversarialMissingFieldSpec extends AnyFunSuite {

  test("no year, no venue, no DOI: J01 accepts the work with absent optional fields") {
    val xml =
      """<article key="journals/x/Min1"><author>Ann Lee</author><title>Only Title</title></article>"""
    val (w, r, c) = extractRecord(xml)
    assert(r.isEmpty && w.size == 1 && c(Ctr.Accepted) == 1L)
    assert(w.head.work.year.isEmpty && w.head.work.doi.isEmpty)
    assert(w.head.work.provenance.sources.nonEmpty && w.head.work.provenance.pipelineRunId == RunId)
  }

  test("J07 rejects a work without a year and a work without authors, with counted rejects") {
    val (a, _, _) = extractRecord(
      """<article key="journals/x/NoYear"><author>A B</author><title>T</title></article>"""
    )
    val (b, _, _) = extractRecord(
      """<article key="journals/x/NoAuth"><title>T</title><year>2020</year></article>"""
    )
    val (teams, rejects, counts) = runTeams(a ++ b, cfg())
    assert(teams.isEmpty)
    assert(rejects.map(_.reason) == Vector.fill(2)(RejectReason.MissingRequiredField))
    assert(counts(Ctr.Rejected) == 2L && counts.getOrElse(Ctr.Accepted, 0L) == 0L)
  }

  test("empty and whitespace-only titles or keys are rejected, not turned into empty works") {
    for (t <- Seq("<title/>", "<title>   </title>", "<title>\n\t</title>", "")) {
      val (w, r, _) = extractRecord(
        s"""<article key="journals/x/T0"><author>A B</author>$t<year>2020</year></article>"""
      )
      assert(w.isEmpty, t)
      assert(r.map(_.reason) == Vector(RejectReason.MissingRequiredField), t)
    }
    val (w, r, _) =
      extractRecord("""<article key="  "><author>A B</author><title>T</title></article>""")
    assert(w.isEmpty && r.map(_.reason) == Vector(RejectReason.MissingKey))
  }

  test(
    "empty and blank author elements are dropped, remaining authors keep byline positions 1..n"
  ) {
    val (w, r, _) = extractRecord(
      """<article key="journals/x/Au1"><author/><author>  </author><author>Ann Lee</author><author></author><author>Bo Li</author>""" +
        """<title>T</title><year>2020</year></article>"""
    )
    assert(r.isEmpty)
    assert(
      w.head.work.authors.map(a => a.position -> a.rawName) == Vector(1 -> "Ann Lee", 2 -> "Bo Li")
    )
  }

  test(
    "odd year values never crash; the work is kept without the year and one field reject is written"
  ) {
    for (y <- Seq("abc", "20201", "-5", "0", "99999999999999", "", "2020.5", "٢٠٢٠")) {
      val (w, r, c) = extractRecord(article("journals/x/Y1", Seq("A B"), year = y))
      assert(w.size == 1 && w.head.work.year.isEmpty, s"year '$y'")
      assert(r.size == 1 && r.head.reason == RejectReason.InvalidValue, s"year '$y'")
      assert(c(Ctr.Input) == 1L, s"year '$y'")
    }
    val (w, r, _) = extractRecord(article("journals/x/Y2", Seq("A B"), year = " 2020 "))
    assert(w.size == 1 && r.isEmpty)
    assert(w.head.work.year.contains(2020))
  }

  test(
    "an unparsable year keeps the work without a year, writes one INVALID_VALUE reject naming 'year', counts YEAR_UNPARSABLE and not REJECTED_RECORDS"
  ) {
    val (w, r, c) = extractRecord(article("journals/x/Y3", Seq("A B"), year = "abc"))
    assert(w.size == 1 && w.head.work.year.isEmpty)
    assert(r.size == 1 && r.head.reason == RejectReason.InvalidValue)
    assert(r.head.detail.contains("year"))
    assert(c(Ctr.YearUnparsable) == 1L)
    assert(c.getOrElse(Ctr.Rejected, 0L) == 0L)
  }

  test(
    "invalid ORCID assertion: author kept without ORCID, counted, a field-level reject line written, work not rejected"
  ) {
    val xml =
      """<article key="journals/x/Or1"><author orcid="0000-0002-1825-0098">Ann Lee</author>""" +
        """<author orcid="0000-0002-1825-0097">Bo Li</author><title>T</title><year>2020</year></article>"""
    val (w, r, c) = extractRecord(xml)
    assert(
      w.size == 1 && w.head.work.authors.map(_.orcid) == Vector(None, Some("0000-0002-1825-0097"))
    )
    assert(c(Ctr.IdentifierAssertionsRejected) == 1L)
    assert(r.size == 1 && r.head.reason == RejectReason.MalformedIdentifier)
    assert(c.getOrElse(Ctr.Rejected, 0L) == 0L) // a dropped field is not a rejected record
  }

  test("garbage in the ORCID attribute (URL, whitespace, injection text, huge) never crashes") {
    for (
      o <- Seq(
        "https://orcid.org/0000-0002-1825-0097",
        " ",
        "'; drop table--",
        "x" * 10000,
        "0000-0002-1694-233x"
      )
    ) {
      val (w, r, _) = extractRecord(
        s"""<article key="journals/x/Or2"><author orcid="$o">Ann Lee</author><title>T</title><year>2020</year></article>"""
      )
      assert(w.size == 1, o.take(40))
      println(
        s"OBSERVED orcid attr '${o.take(40)}' -> ${w.head.work.authors.head.orcid} rejectLines=${r.size}"
      )
    }
  }

  test("DOI extraction: only DOI-looking ee values; malformed DOI leaves the work without DOI") {
    val xml =
      """<article key="journals/x/Doi1"><author>A B</author><title>T</title><year>2020</year>""" +
        """<ee>https://example.org/paper.pdf</ee><ee>https://doi.org/10.1000/not a doi</ee>""" +
        """<ee>https://example.com/?u=doi.org/10.1/x</ee><ee> HTTPS://DOI.ORG/10.1000/XyZ.5 </ee></article>"""
    val (w, r, _) = extractRecord(xml)
    assert(r.isEmpty)
    println(s"OBSERVED doi with uppercase scheme -> ${w.head.work.doi}")
    assert(w.head.work.doi.forall(_ == "10.1000/xyz.5"))
  }
}
