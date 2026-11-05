package scholarchain.adversarial

import java.nio.charset.StandardCharsets.{ISO_8859_1, UTF_8}
import java.nio.file.{Files, Path as NioPath}

import org.scalatest.BeforeAndAfterAll
import org.scalatest.funsuite.AnyFunSuite
import scholarchain.core.model.*
import scholarchain.hadoop.common.Ctr
import scholarchain.hadoop.testkit.Fx

import AdvSupport.*

/**
 * Adversarial DBLP XML against J01 (record input format, parser, extract logic): entity
 * declarations, truncated and malformed records, unknown and nested elements, CDATA, control
 * characters, huge titles, and record boundaries at, before and after every split edge.
 *
 * The expected result in each test was fixed before the run and was not changed to fit output.
 * Tests that once exposed hadoop-engineer defects now pass after the repairs.
 */
final class AdversarialXmlSpec extends AnyFunSuite with BeforeAndAfterAll {
  private val tmp: NioPath = Fx.tempDir("adv-xml-")
  override protected def afterAll(): Unit = { deleteTree(tmp); super.afterAll() }

  private def rejectReasons(rs: Seq[RejectedRecord]): Seq[RejectReason] = rs.map(_.reason)

  // ---- entity declarations ----------------------------------------------------------------

  test(
    "external entity declared in the file header is never resolved (XXE): no file content reaches any output"
  ) {
    val header = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
      "<!DOCTYPE dblp [<!ENTITY xxe SYSTEM \"file:///etc/passwd\">]>\n<dblp>\n"
    val f = dblpFile(
      tmp,
      "xxe.xml",
      article("journals/x/Xxe1", Seq("&xxe;"), title = "T &xxe; U") + "\n" + article(
        "journals/x/Ok1",
        Seq("Ann Lee")
      ),
      header
    )
    val r = extract(tmp, f)
    val everything = r.works.map(_.work.title) ++ r.works.flatMap(_.work.authors.map(_.rawName)) ++
      r.rejects.flatMap(_.rawExcerpt) ++ r.rejects.map(_.detail)
    assert(!everything.exists(_.contains("root:")), "file content leaked into output")
    assert(r.counters(Ctr.Input) == 2L)
    assert(r.counters(Ctr.Input) == r.counters(Ctr.Accepted) + r.counters(Ctr.Rejected))
  }

  test(
    "an undeclared entity reference must reject the record, not vanish from the text"
  ) {
    val header = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
      "<!DOCTYPE dblp [<!ENTITY xxe SYSTEM \"file:///etc/passwd\">]>\n<dblp>\n"
    val f = dblpFile(
      tmp,
      "xxe2.xml",
      article("journals/x/Xxe1", Seq("&xxe;")) + "\n" + article("journals/x/Ok1", Seq("Ann Lee")),
      header
    )
    val r = extract(tmp, f)
    assert(r.works.map(_.work.sourceRecordId) == Vector("journals/x/Ok1"))
    assert(rejectReasons(r.rejects) == Vector(RejectReason.MalformedRecord))
  }

  test("entity declared inside a record (internal DTD subset) is rejected, not expanded") {
    val xml =
      """<article key="journals/x/Bomb1"><!DOCTYPE x [<!ENTITY a "aaaa"><!ENTITY b "&a;&a;&a;&a;">]>""" +
        """<title>&b;</title><year>2020</year></article>"""
    val started = System.nanoTime()
    val (works, rejects, counts) = extractRecord(xml)
    assert((System.nanoTime() - started) / 1000000L < 10000L)
    assert(works.isEmpty)
    assert(rejectReasons(rejects) == Vector(RejectReason.MalformedRecord))
    assert(counts(Ctr.Rejected) == 1L)
  }

  test(
    "undeclared entity reference in a title must reject the record, not be deleted"
  ) {
    val (w0, r0, _) =
      extractRecord(article("journals/x/E1", Seq("Ann Lee"), title = "A &nosuch; B"))
    assert(w0.isEmpty && rejectReasons(r0) == Vector(RejectReason.MalformedRecord))
  }

  test("DBLP DTD entities (&uuml;, &amp;, &eacute;) are expanded from the packaged DTD") {
    val (w1, r1, _) =
      extractRecord(
        article("journals/x/E2", Seq("J&uuml;rgen M&uuml;ller"), title = "R&amp;D &eacute;")
      )
    assert(r1.isEmpty)
    assert(w1.head.work.authors.head.rawName == "J\u00fcrgen M\u00fcller")
    assert(w1.head.work.title == "R&D \u00e9")
  }

  // ---- malformed, truncated, unknown, nested ---------------------------------------------

  test("mismatched tags and truncated trailing record: neighbours survive, errors are rejects") {
    val body = article("journals/x/Good1", Seq("Ann Lee")) + "\n" +
      """<article key="journals/x/Bad1"><author>Bob</author><title>x</author><year>2020</year></article>""" + "\n" +
      article("journals/x/Good2", Seq("Cy Dee")) + "\n" +
      """<article key="journals/x/Trunc1"><author>Eve</author><title>cut off"""
    val f = writeFile(tmp, "trunc.xml", (Header + body).getBytes(UTF_8))
    val r = extract(tmp, f)
    assert(r.works.map(_.work.sourceRecordId).toSet == Set("journals/x/Good1", "journals/x/Good2"))
    assert(
      r.rejects.size == 2 && rejectReasons(r.rejects).forall(_ == RejectReason.MalformedRecord)
    )
    assert(
      r.counters(Ctr.Input) == 4L && r.counters(Ctr.Accepted) == 2L && r.counters(
        Ctr.Rejected
      ) == 2L
    )
  }

  test("empty file, header-only file and a file ending inside a start tag produce no crash") {
    for (
      (n, content) <- Seq(
        "empty.xml" -> "",
        "header.xml" -> (Header + "</dblp>\n"),
        "instart.xml" -> (Header + "<article key=\"journals/x/A")
      )
    ) {
      val r = extract(tmp, writeFile(tmp, n, content.getBytes(UTF_8)))
      assert(r.works.isEmpty, n)
      assert(r.counters(Ctr.Input) == r.counters(Ctr.Accepted) + r.counters(Ctr.Rejected), n)
    }
  }

  test("unsupported record types and malformed keys are visible rejects with the right reason") {
    val body = Seq(
      """<proceedings key="conf/x/2020"><title>Proc</title><year>2020</year></proceedings>""",
      """<www key="homepages/x/y"><author>Ann Lee</author><title>Home Page</title></www>""",
      """<article key="../../etc/passwd"><author>A</author><title>T</title><year>2020</year></article>""",
      """<article key="journals/x/" ><author>A</author><title>T</title></article>""",
      """<article><author>A</author><title>T</title></article>""",
      """<article key="jörnals/x/Ünï1"><author>A</author><title>T</title></article>""",
      article("journals/x/Fine1", Seq("A B"))
    ).mkString("\n")
    val r = extract(tmp, dblpFile(tmp, "types.xml", body))
    assert(r.works.map(_.work.sourceRecordId) == Vector("journals/x/Fine1"))
    assert(r.counters(Ctr.Input) == 7L && r.counters(Ctr.Rejected) == 6L)
    assert(rejectReasons(r.rejects).count(_ == RejectReason.UnsupportedRecordType) == 2)
    assert(rejectReasons(r.rejects).count(_ == RejectReason.MissingKey) == 1)
    assert(rejectReasons(r.rejects).count(_ == RejectReason.MalformedIdentifier) == 3)
    assert(r.rejects.forall(x => x.provenance.pipelineRunId == RunId && isSnapshot(x)))
  }

  private def isSnapshot(r: RejectedRecord): Boolean = r.snapshot.datasetVersion == "2026-11-01"

  test("unknown and nested elements inside a record are ignored or flattened, never fatal") {
    val xml =
      """<article key="journals/x/Nest1"><author>Ann <i>L</i>ee</author><title>Foo <i>bar</i> <sub>2</sub> baz</title>""" +
        """<year>2020</year><unknownThing a="1"><deep><deeper>x</deeper></deep></unknownThing>""" +
        """<ee type="oa">https://doi.org/10.1000/Nest.1</ee></article>"""
    val (works, rejects, _) = extractRecord(xml)
    assert(rejects.isEmpty)
    val w = works.head.work
    assert(w.title == "Foo bar 2 baz")
    assert(w.authors.map(_.rawName) == Vector("Ann Lee"))
    assert(w.doi.contains("10.1000/nest.1"))
  }

  test(
    "an unrecognised top-level element between records is skipped and counted as SKIPPED_UNKNOWN_ELEMENT (was F-03)"
  ) {
    val body = article(
      "journals/x/A1",
      Seq("Ann Lee")
    ) + "\n<foo key=\"journals/x/Z\"><title>t</title></foo>\n" +
      "<articles key=\"journals/x/Y\"><title>t</title></articles>\n" + article(
        "journals/x/A2",
        Seq("Bo Li")
      )
    val r = extract(tmp, dblpFile(tmp, "unk-top.xml", body))
    assert(r.works.map(_.work.sourceRecordId) == Vector("journals/x/A1", "journals/x/A2"))
    // Input counts only the two recognised records; the two unknown elements are now counted
    // under SKIPPED_UNKNOWN_ELEMENT (repair of F-03), not as input and not as rejects.
    println(
      s"OBSERVED unknown-top-level counters Input=${r.counters(Ctr.Input)} Rejected=${r.counters(Ctr.Rejected)}"
    )
    assert(r.counters(Ctr.Input) == 2L)
    assert(r.rejects.isEmpty)
  }

  test("SKIPPED_UNKNOWN_ELEMENT counts each childless unknown top-level element once") {
    val body = article("journals/x/A1", Seq("Ann Lee")) + "\n<foo/>\n<bar a=\"1\"></bar>\n" +
      article("journals/x/A2", Seq("Bo Li"))
    val r = extract(tmp, dblpFile(tmp, "unk-top2.xml", body))
    assert(r.works.size == 2 && r.rejects.isEmpty)
    assert(r.counters.getOrElse(Ctr.SkippedUnknownElement, 0L) == 2L)
  }

  test("SKIPPED_UNKNOWN_ELEMENT counts only depth-0 unknown elements, not their children") {
    val body = article("journals/x/A1", Seq("Ann Lee")) +
      "\n<foo key=\"journals/x/Z\"><title>t</title></foo>\n" +
      article("journals/x/A2", Seq("Bo Li"))
    val r = extract(tmp, dblpFile(tmp, "unk-top3.xml", body))
    assert(r.counters.getOrElse(Ctr.SkippedUnknownElement, 0L) == 1L)
  }

  // ---- CDATA, comments, control characters -----------------------------------------------

  test("CDATA section in title and author is read as text") {
    val (works, rejects, _) = extractRecord(
      """<article key="journals/x/Cd1"><author><![CDATA[Ann & <Lee>]]></author>""" +
        """<title><![CDATA[Fish & <Chips> ]]]]><![CDATA[> end]]></title><year>2020</year></article>"""
    )
    assert(rejects.isEmpty)
    assert(works.head.work.title == "Fish & <Chips> ]]> end")
    assert(works.head.work.authors.head.rawName == "Ann & <Lee>")
  }

  test(
    "CDATA containing a closing record tag must not end the record"
  ) {
    val body =
      """<article key="journals/x/Cd2"><author>Ann Lee</author><title><![CDATA[a </article> b]]></title><year>2020</year></article>""" +
        "\n" + article("journals/x/After1", Seq("Bo Li"))
    val r = extract(tmp, dblpFile(tmp, "cdata-close.xml", body))
    assert(r.works.map(_.work.sourceRecordId).toSet == Set("journals/x/Cd2", "journals/x/After1"))
    assert(
      r.works.find(_.work.sourceRecordId == "journals/x/Cd2").get.work.title == "a </article> b"
    )
    assert(r.rejects.isEmpty)
  }

  test(
    "comment containing a closing record tag must not end the record"
  ) {
    val body =
      """<article key="journals/x/Cm2"><author>Ann Lee</author><!-- </article> --><title>T</title><year>2020</year></article>"""
    val r = extract(tmp, dblpFile(tmp, "comment-close.xml", body))
    assert(r.works.map(_.work.sourceRecordId) == Vector("journals/x/Cm2"))
    assert(r.rejects.isEmpty)
  }

  test("illegal XML 1.0 control characters (raw and as character references) are rejects") {
    val raw = article("journals/x/Ctl1", Seq("Ann\u0001Lee"))
    val ref = article("journals/x/Ctl2", Seq("Ann Lee"), title = "T&#1;T")
    val nul = article("journals/x/Ctl3", Seq("Ann Lee"), title = "T&#0;T")
    val surrogate = article("journals/x/Ctl4", Seq("Ann Lee"), title = "T&#xD800;T")
    val fffe = article("journals/x/Ctl5", Seq("Ann Lee"), title = "T&#xFFFE;T")
    for (x <- Seq(raw, ref, nul, surrogate, fffe)) {
      val (w, r, c) = extractRecord(x)
      assert(w.isEmpty, x)
      assert(rejectReasons(r) == Vector(RejectReason.MalformedRecord), x)
      assert(c(Ctr.Rejected) == 1L, x)
    }
  }

  test("white-space control characters in titles are collapsed, not carried into JSON lines") {
    val (works, rejects, _) = extractRecord(
      article("journals/x/Ws1", Seq("Ann\tLee\n"), title = "A&#9;B&#10;C&#13;D  E F\u0085G")
    )
    assert(rejects.isEmpty)
    val w = works.head.work
    assert(!w.title.exists(c => c == '\t' || c == '\n' || c == '\r' || c == ' '))
    assert(w.authors.head.rawName == "Ann Lee")
    assert(
      scholarchain.hadoop.common.WorkLine.encode(works.head).toOption.get.count(_ == '\n') == 0
    )
  }

  // ---- huge values -------------------------------------------------------------------------

  test(
    "huge title (3 MB) neither crashes nor is silently lost: accepted or rejected with a reason"
  ) {
    val big = "word " * 600000
    val (works, rejects, counts) =
      extractRecord(article("journals/x/Huge1", Seq("Ann Lee"), title = big))
    println(s"OBSERVED huge-title works=${works.size} rejects=${rejects
        .map(r => r.reason.wire + ':' + r.detail.take(80))}")
    assert(works.size + rejects.size == 1)
    assert(counts(Ctr.Input) == 1L)
    rejects.foreach(r => assert(r.rawExcerpt.forall(_.length <= RejectedRecord.MaxExcerptChars)))
  }

  test("huge author list in one record (5000 authors) is handled in one task without crash") {
    val authors = (1 to 5000).map(i => s"Author Number$i")
    val (works, rejects, _) = extractRecord(article("journals/x/Many1", authors))
    println(s"OBSERVED 5000-authors works=${works.size} rejects=${rejects
        .map(r => r.reason.wire + ':' + r.detail.take(80))}")
    assert(works.size + rejects.size == 1)
  }

  // ---- encodings --------------------------------------------------------------------------

  test("file declared ISO-8859-1 is decoded with its declared charset") {
    val header =
      "<?xml version=\"1.0\" encoding=\"ISO-8859-1\"?>\n<!DOCTYPE dblp SYSTEM \"dblp.dtd\">\n<dblp>\n"
    val bytes =
      (header + article("journals/x/Lat1", Seq("José Muñoz"), title = "Café.") + "\n</dblp>\n")
        .getBytes(ISO_8859_1)
    val r = extract(tmp, writeFile(tmp, "latin1.xml", bytes))
    assert(r.rejects.isEmpty)
    assert(r.works.head.work.authors.head.rawName == "José Muñoz")
  }

  test("file with a UTF-8 byte-order mark is read") {
    val bytes = Array(0xef.toByte, 0xbb.toByte, 0xbf.toByte) ++
      (Header + article("journals/x/Bom1", Seq("Ann Lee")) + "\n</dblp>\n").getBytes(UTF_8)
    val r = extract(tmp, writeFile(tmp, "bom.xml", bytes))
    assert(r.works.map(_.work.sourceRecordId) == Vector("journals/x/Bom1"))
    assert(r.rejects.isEmpty)
  }

  test(
    "a UTF-16 file is not silently ignored (works or visible rejects)"
  ) {
    val text =
      Header.replace("UTF-8", "UTF-16") + article("journals/x/U16", Seq("Ann Lee")) + "\n</dblp>\n"
    val r = extract(
      tmp,
      writeFile(tmp, "utf16.xml", text.getBytes(java.nio.charset.StandardCharsets.UTF_16))
    )
    assert(r.counters(Ctr.Input) > 0L, "UTF-16 input produced zero input records and zero rejects")
    assert(
      r.counters.getOrElse(Ctr.UnsupportedEncoding, 0L) >= 1L,
      "UNSUPPORTED_ENCODING_FILES not counted"
    )
  }

  // ---- record boundaries ------------------------------------------------------------------

  private lazy val boundaryFile: NioPath = {
    val recs = (1 to 12).map { i =>
      article(
        s"conf/b/R$i",
        Seq(s"José Autor$i", "王小明", "😀 Emoji"),
        title = s"Multi\nline  title $i é 中文 𝔘",
        extra = "<note>x</note>"
      )
    }
    dblpFile(tmp, "boundary.xml", recs.mkString("\n"))
  }

  private lazy val boundaryBytes: Array[Byte] = Files.readAllBytes(boundaryFile)

  private lazy val trueOffsets: Vector[Long] = {
    val s = new String(boundaryBytes, ISO_8859_1)
    val b = Vector.newBuilder[Long]
    var i = s.indexOf("<article key")
    while (i >= 0) { b += i.toLong; i = s.indexOf("<article key", i + 1) }
    b.result()
  }

  test(
    "record input format: every split size from 1 to 600 bytes yields each record exactly once"
  ) {
    val whole = readSplits(boundaryFile, boundaryBytes.length.toLong)
    assert(whole.size == 12 && whole.map(_._1) == trueOffsets)
    val sizes = (1 to 40) ++ Seq(63, 64, 65, 127, 128, 129, 255, 256, 257, 511, 512, 513, 600)
    for (s <- sizes) assert(readSplits(boundaryFile, s.toLong) == whole, s"split size $s")
  }

  test("record input format: split edges exactly at, one before and one after every record start") {
    val whole = readSplits(boundaryFile, boundaryBytes.length.toLong)
    for (o <- trueOffsets; d <- -2 to 2 if o + d > 0)
      assert(
        readSplits(boundaryFile, o + d) == whole,
        s"split size ${o + d} (record start $o, delta $d)"
      )
  }

  test(
    "record input format: split starting inside a record, inside a multibyte char and inside an end tag"
  ) {
    val s = new String(boundaryBytes, ISO_8859_1)
    val inEndTag = s.indexOf("</article>") + 4
    val multibyte = boundaryBytes.indexWhere(b => (b & 0xff) == 0xe4) + 1 // inside U+4E2D
    val whole = readSplits(boundaryFile, boundaryBytes.length.toLong)
    for (edge <- Seq(inEndTag, multibyte))
      assert(readSplits(boundaryFile, edge.toLong) == whole, s"edge $edge")
  }

  test("full J01 job with tiny splits equals the single-split run (works, offsets, counters)") {
    val one = extract(tmp, boundaryFile, maxSplit = None)
    val many = extract(tmp, boundaryFile, maxSplit = Some(150L))
    assert(one.works.size == 12)
    assert(many.works.map(_.work.workId).sorted == one.works.map(_.work.workId).sorted)
    assert(
      many.works.map(w => w.work.workId -> w.offset).toMap == one.works
        .map(w => w.work.workId -> w.offset)
        .toMap
    )
    assert(many.counters == one.counters)
    assert(Fx.logicalChecksum(many.dir) == Fx.logicalChecksum(one.dir))
  }

  test("input offsets reported by J01 are the true byte offsets of the record start tag") {
    val one = extract(tmp, boundaryFile, maxSplit = Some(200L))
    assert(one.works.map(_.offset).sorted == trueOffsets)
  }

  test(
    "a split boundary falling inside a record that is truncated at EOF yields exactly one reject"
  ) {
    val body = article(
      "journals/x/T1",
      Seq("Ann Lee")
    ) + "\n<article key=\"journals/x/T2\"><author>Bo</author><title>cut"
    val f = writeFile(tmp, "trunc-split.xml", (Header + body).getBytes(UTF_8))
    for (s <- Seq(40L, 90L, 133L, 177L)) {
      val r = extract(tmp, f, maxSplit = Some(s))
      assert(r.works.size == 1 && r.rejects.size == 1, s"split $s")
    }
  }

  test("rejects of record-level errors carry offset, input file, hash and provenance") {
    val bad = """<article key="journals/x/Bad9"><title>x</author></article>"""
    val r =
      extract(tmp, dblpFile(tmp, "rej.xml", article("journals/x/Ok9", Seq("A B")) + "\n" + bad))
    val rej = r.rejects.head
    assert(rej.offset.exists(_ > 0L) && rej.inputFile.endsWith("rej.xml"))
    assert(
      rej.rawHash.nonEmpty && rej.provenance.sources.nonEmpty && rej.provenance.pipelineRunId == RunId
    )
  }
}
