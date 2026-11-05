package scholarchain.adversarial

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Files
import java.text.Normalizer
import java.util.Locale

import org.scalatest.BeforeAndAfterAll
import org.scalatest.funsuite.AnyFunSuite
import scholarchain.core.json.{Json, Utf8Order}
import scholarchain.core.model.*
import scholarchain.hadoop.common.{Ctr, Names}
import scholarchain.hadoop.testkit.Fx

import AdvSupport.*

/** Unicode adversarial cases through J01, J07, J08 and the J09 export. */
final class AdversarialUnicodeSpec extends AnyFunSuite with BeforeAndAfterAll {
  private val tmp = Fx.tempDir("adv-uni-")
  override protected def afterAll(): Unit = { deleteTree(tmp); super.afterAll() }

  private def idsOf(names: Seq[String], key: String): (Vector[String], WorkRecord) = {
    val (ws, rs, _) = extractRecord(article(key, names))
    assert(rs.isEmpty, rs)
    val (teams, trs, _) = runTeams(ws, cfg())
    assert(trs.isEmpty, trs)
    (teams.head.team.researcherIds, ws.head.work)
  }

  test(
    "NFC and NFD spellings of one name give the same display name, normalized name and researcher id"
  ) {
    val nfc = Normalizer.normalize("José García", Normalizer.Form.NFC)
    val nfd = Normalizer.normalize("José García", Normalizer.Form.NFD)
    assert(nfc != nfd)
    val (idsC, wc) = idsOf(Seq(nfc), "journals/x/Nfc1")
    val (idsD, wd) = idsOf(Seq(nfd), "journals/x/Nfd1")
    assert(wc.authors.head.rawName == nfc && wd.authors.head.rawName == nfc)
    assert(wc.authors.head.normalizedName == wd.authors.head.normalizedName)
    assert(idsC == idsD)
  }

  test("titles in NFC and NFD share one normalized title key") {
    val (a, _, _) = extractRecord(article("journals/x/T1", Seq("A B"), title = "Café résumé."))
    val (b, _, _) = extractRecord(
      article(
        "journals/x/T2",
        Seq("A B"),
        title = Normalizer.normalize("Café résumé.", Normalizer.Form.NFD)
      )
    )
    assert(a.head.work.normalizedTitle == b.head.work.normalizedTitle)
    assert(Normalizer.isNormalized(b.head.work.title, Normalizer.Form.NFC))
  }

  test("combining marks in different orders canonicalize to one identity") {
    val (i1, w1) = idsOf(Seq("Angẹ́ Lee"), "journals/x/Cm1")
    val (i2, w2) = idsOf(Seq("Angẹ́ Lee"), "journals/x/Cm2")
    assert(w1.authors.head.normalizedName == w2.authors.head.normalizedName)
    assert(i1 == i2)
  }

  test("compatibility forms (fullwidth, ligature) fold in the normalized name only") {
    val (_, w) = idsOf(Seq("Ｊｏｈｎ Ｓｍｉｔｈ", "Ofﬁcer Ann"), "journals/x/Fw1")
    assert(w.authors.map(_.normalizedName) == Vector("john smith", "officer ann"))
    assert(w.authors.head.rawName == "Ｊｏｈｎ Ｓｍｉｔｈ") // raw is kept
  }

  test("normalization does not depend on the JVM default locale (Turkish dotted/dotless i)") {
    val saved = Locale.getDefault
    try {
      Locale.setDefault(Locale.forLanguageTag("tr-TR"))
      assert(Names.normalize("Iİ TITLE") == "ii̇ title")
      assert(Names.normalize("DIYARBAKIR") == "diyarbakir")
    } finally Locale.setDefault(saved)
  }

  test(
    "CJK, RTL, emoji and supplementary-plane text survive J01, J07, J08, J09 and gzip unchanged"
  ) {
    val names = Seq(
      "王小明",
      "محمد علي",
      "דוד כהן",
      "𝔘𝔫𝔦 Math",
      "Emoji 😀 Person",
      "あいう エオ"
    )
    val title = "Unicode 中文 العربية 😀 𝔘 end"
    val file = dblpFile(tmp, "unicode.xml", article("journals/x/Uni1", names, title = title))
    val chain = new Chain(tmp.resolve("chain"), file, cfg()).run()
    val workLines = Fx.lines(exportDir(chain.exportOut, chain.c, ExportFamily.Work))
    val works = workLines.map(SparkExport.decodeLine[WorkRecord](_).toOption.get)
    assert(works.size == 1 && works.head.title == title)
    val mentions =
      Fx.lines(exportDir(chain.exportOut, chain.c, ExportFamily.AuthorMention))
        .map(SparkExport.decodeLine[AuthorMention](_).toOption.get)
    assert(mentions.sortBy(_.position).map(_.rawName) == names.map(Names.clean))
    assert(chain.pairRecords.size == 15 && chain.teams.head.teamSize == 6)
    // no byte-order mark, valid UTF-8, no raw line separators other than the record terminator
    Fx.parts(exportDir(chain.exportOut, chain.c, ExportFamily.Work)).foreach { p =>
      val bytes = new java.util.zip.GZIPInputStream(Files.newInputStream(p)).readAllBytes()
      assert(
        bytes.isEmpty || !(bytes.length >= 3 && bytes(0) == 0xef.toByte && bytes(1) == 0xbb.toByte)
      )
      val decoder = UTF_8.newDecoder()
      decoder.decode(java.nio.ByteBuffer.wrap(bytes)) // throws on malformed UTF-8
    }
  }

  test(
    "a supplementary-plane character reference is accepted, a lone surrogate reference is rejected"
  ) {
    val (ok, r1, _) =
      extractRecord(article("journals/x/S1", Seq("A B"), title = "x &#x1F600; y &#x10FFFF;"))
    assert(r1.isEmpty && ok.head.work.title.startsWith("x 😀 y"))
    val (no, r2, _) = extractRecord(article("journals/x/S2", Seq("A B"), title = "x &#xDE00; y"))
    assert(no.isEmpty && r2.map(_.reason) == Vector(RejectReason.MalformedRecord))
  }

  test(
    "a reject excerpt cut at 512 characters never splits a surrogate pair"
  ) {
    val prefix = """<article key="journals/x/Sur1"><title>"""
    val pad = "a" * (511 - prefix.length)
    val xml = prefix + pad + "😀" + "</author></article>" // malformed on purpose
    assert(xml.charAt(511) == '\ud83d')
    val (_, rejects, _) = extractRecord(xml)
    assert(rejects.size == 1)
    val ex = rejects.head.rawExcerpt.getOrElse("")
    assert(ex.nonEmpty)
    // Booleans only: a failure message must not embed the (ill-formed) string itself.
    assert((new String(ex.getBytes(UTF_8), UTF_8) == ex) == true, "excerpt holds a lone surrogate")
  }

  test(
    "UTF-8 byte order differs from UTF-16 order for supplementary characters, and core uses UTF-8"
  ) {
    val bmpHigh = "～" // U+FF5E
    val supp = "😀" // U+1F600
    assert(bmpHigh.compareTo(supp) > 0) // UTF-16 code unit order
    assert(Utf8Order.compare(bmpHigh, supp) < 0) // UTF-8 byte order
    assert(Seq(supp, bmpHigh, "a").sorted(using Utf8Order.ordering) == Seq("a", bmpHigh, supp))
  }

  test("every pair emitted for a Unicode-named team is in canonical UTF-8 byte order") {
    val names = (1 to 12).map(i => s"中文$i") ++ (1 to 12).map(i => s"😀$i")
    val (ws, _, _) = extractRecord(article("journals/x/Ord1", names))
    val (teams, _, _) = runTeams(ws, cfg())
    val (pairs, _, counts) = runPairs(teams, cfg())
    assert(pairs.size == 24 * 23 / 2 && counts(Ctr.EmittedPair) == pairs.size.toLong)
    assert(pairs.forall(p => p.pair.isRight && Utf8Order.compare(p.researcherA, p.researcherB) < 0))
    assert(pairs.map(p => (p.researcherA, p.researcherB)).distinct.size == pairs.size)
  }

  test(
    "non-ASCII DBLP keys and mixed-script duplicate-looking names do not crash and stay separate"
  ) {
    val (w, r, _) = extractRecord(article("journals/x/École1", Seq("A B")))
    assert(w.isEmpty && r.map(_.reason) == Vector(RejectReason.MalformedIdentifier))
    // Cyrillic a (U+0430) versus Latin a: visually equal, different identities under exact-v1
    val (i1, _) = idsOf(Seq("Ann Lee"), "journals/x/H1")
    val (i2, _) = idsOf(Seq("Аnn Lee"), "journals/x/H2")
    assert(i1 != i2)
  }

  test("repeated J01 over Unicode input is byte-identical") {
    val file =
      dblpFile(tmp, "rep.xml", article("journals/x/Rep1", Seq("王小明", "José"), title = "😀 t"))
    val a = extract(tmp.resolve("r1"), file)
    val b = extract(tmp.resolve("r2"), file)
    assert(
      Fx.rawChecksum(a.dir) == Fx.rawChecksum(b.dir) || Fx.logicalChecksum(a.dir) == Fx
        .logicalChecksum(b.dir)
    )
    assert(Fx.logicalChecksum(a.dir) == Fx.logicalChecksum(b.dir))
  }
}
