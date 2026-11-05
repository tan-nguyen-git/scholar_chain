package scholarchain.hadoop

import org.scalatest.funsuite.AnyFunSuite
import scholarchain.hadoop.extract.DblpRecordParser

/** Phase 4 repair R4: only plain ASCII-digit years in [1000, 9999] are accepted. */
final class RepairR4Spec extends AnyFunSuite {
  test("non-ASCII digit years are rejected as invalid values") {
    val arabicIndic = "٢٠٢٠"
    val fullwidth = "２０２０"
    val devanagari = "२०२०"
    for (t <- Seq(arabicIndic, fullwidth, devanagari))
      assert(DblpRecordParser.parseYear(Some(t)) == ((None, Some(t))), t)
  }

  test("ASCII years are accepted after trimming; other forms are rejected") {
    assert(DblpRecordParser.parseYear(Some(" 2020 ")) == ((Some(2020), None)))
    assert(DblpRecordParser.parseYear(None) == ((None, None)))
    for (t <- Seq("+2020", "-2020", "999", "10000", "2020.5", "", "abc"))
      assert(DblpRecordParser.parseYear(Some(t))._1.isEmpty, t)
  }
}
