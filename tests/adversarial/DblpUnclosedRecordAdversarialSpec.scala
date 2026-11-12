package scholarchain.adversarial

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path as NioPath}

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.mapreduce.lib.input.FileSplit
import org.apache.hadoop.mapreduce.task.TaskAttemptContextImpl
import org.apache.hadoop.mapreduce.{TaskAttemptID, TaskType}
import org.scalatest.BeforeAndAfterAll
import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.hadoop.common.WorkLine
import scholarchain.hadoop.extract.DblpRecordInputFormat
import scholarchain.hadoop.runtime.{Jobs, StageReport}
import scholarchain.hadoop.testkit.Fx

import AdvSupport.*

/**
 * PROVING TESTS FOR PHASE 11 FINDING A-1 (stage S12, step e): an unclosed DBLP record must not
 * swallow the records after it, and one record's buffered bytes are bounded.
 *
 * The finding (code-reviewer pass A, by reading): the old `readRecord` loop ended a record only on
 * its own close tag, so an unclosed record took every following record into one value (data loss)
 * and grew without bound (memory). The decided rule (hadoop-engineer report 13): a record ends at
 * its own close tag, at the NEXT record start tag, or at end of input; at most
 * `scholarchain.dblp.maxRecordBytes` bytes of one record are buffered, and an over-cap record is
 * one MALFORMED_RECORD reject and adds 1 to OVERSIZE_INPUT_RECORDS.
 *
 * Every expected value below is derived from the input this test writes and from that rule, never
 * from a run: which records are well formed, how many there are, and where the boundaries fall.
 */
final class DblpUnclosedRecordAdversarialSpec
    extends AnyFunSuite
    with Matchers
    with BeforeAndAfterAll {
  private val tmp: NioPath = Fx.tempDir("adv-a1-")
  override protected def afterAll(): Unit = { deleteTree(tmp); super.afterAll() }

  private val CapKey = "scholarchain.dblp.maxRecordBytes"
  private val OversizeCounter = "OVERSIZE_INPUT_RECORDS"
  private val OversizeMarker = "\u0000scholarchain:record-over-byte-cap:"

  /** One J01 run of `input` with `maxSplit`, under a configuration that may set the byte cap. */
  private def extractWith(
      input: NioPath,
      maxSplit: Option[Long],
      cap: Option[Long] = None
  ): Extracted = {
    val out = tmp.resolve("j01-" + java.util.UUID.randomUUID().toString.take(8))
    val conf = Jobs.localConf(tmp.resolve("hadoop-tmp").toString)
    cap.foreach(conf.setLong(CapKey, _))
    val job = Jobs.dblpExtract(conf, cfg(), Seq(hp(input)), hp(out), maxSplitBytes = maxSplit)
    Jobs.run(job)
    Extracted(
      out,
      Fx.lines(out.resolve("works")).map(l => WorkLine.decode(l.split("\t", 2)(1)).toOption.get),
      Fx.lines(out.resolve("rejects")).map(l => Json.decode[RejectedRecord](l).toOption.get),
      StageReport.counters(job).toMap
    )
  }

  /** The values the real input format hands out for `file` cut into exact `splitSize` splits. */
  private def values(file: NioPath, splitSize: Long, cap: Option[Long] = None): Vector[String] = {
    val len = Files.size(file)
    val conf = new Configuration()
    cap.foreach(conf.setLong(CapKey, _))
    (0L until len by splitSize).toVector.flatMap { start =>
      val split = new FileSplit(hp(file), start, math.min(splitSize, len - start), Array.empty)
      val ctx = new TaskAttemptContextImpl(conf, new TaskAttemptID("a1", 1, TaskType.MAP, 0, 0))
      val reader = new DblpRecordInputFormat().createRecordReader(split, ctx)
      reader.initialize(split, ctx)
      val out = Vector.newBuilder[String]
      try while (reader.nextKeyValue()) out += reader.getCurrentValue.toString
      finally reader.close()
      out.result()
    }
  }

  private def bytesBefore(text: String, needle: String): Long = {
    val i = text.indexOf(needle)
    assert(i >= 0, s"premise: '$needle' is in the file")
    text.substring(0, i).getBytes(UTF_8).length.toLong
  }

  private val B = article("conf/u/B1", Seq("Bea Novak", "Carl Ortiz"), title = "Valid B.")
  private val C = article("conf/u/C1", Seq("Dana Pike", "Eli Quinn"), title = "Valid C.")

  /** The reviewer's input: A unclosed, then B and C well formed. `tag` is A's record element. */
  private def reviewerInput(name: String, tag: String): (NioPath, String) = {
    val a =
      s"""<$tag key="conf/u/A1"><author>Ann Lee</author><title>Unclosed A.</title><year>2020</year>"""
    val body = a + "\n" + B + "\n" + C
    val f = dblpFile(tmp, name, body)
    (f, new String(Files.readAllBytes(f), UTF_8))
  }

  private val Tags = Vector("article", "inproceedings")

  test("A-1: unclosed A before valid B and C: 1 MALFORMED_RECORD, B and C kept, INPUT_RECORDS 3") {
    Tags.foreach { tag =>
      val (f, _) = reviewerInput(s"reviewer-$tag.xml", tag)
      val r = extractWith(f, None)
      withClue(
        s"A as <$tag>: works ${r.works.map(_.work.sourceRecordId)}, counters ${r.counters}"
      ) {
        r.works.map(_.work.sourceRecordId).sorted shouldBe Vector("conf/u/B1", "conf/u/C1")
        r.rejects.map(_.reason) shouldBe Vector(RejectReason.MalformedRecord)
        r.counters(scholarchain.hadoop.common.Ctr.Input) shouldBe 3L
        r.counters(scholarchain.hadoop.common.Ctr.Accepted) shouldBe 2L
        r.counters(scholarchain.hadoop.common.Ctr.Rejected) shouldBe 1L
      }
    }
  }

  test("A-1: the reader hands out A alone: B and C are separate values and A holds neither") {
    Tags.foreach { tag =>
      val (f, _) = reviewerInput(s"reader-$tag.xml", tag)
      val vs = values(f, Files.size(f) + 1)
      withClue(s"A as <$tag>: ${vs.map(_.take(60))}") {
        vs.size shouldBe 3
        val a = vs.filter(_.contains("conf/u/A1"))
        a.size shouldBe 1
        a.head should not include "conf/u/B1"
        a.head should not include "conf/u/C1"
        vs.count(_.contains("conf/u/B1")) shouldBe 1
        vs.count(_.contains("conf/u/C1")) shouldBe 1
      }
    }
  }

  test("A-1: same accepted set, reject set and counters for every split size, incl. inside A") {
    Tags.foreach { tag =>
      val (f, text) = reviewerInput(s"splits-$tag.xml", tag)
      val len = Files.size(f)
      val posA = bytesBefore(text, s"""<$tag key="conf/u/A1"""")
      val posB = bytesBefore(text, """<article key="conf/u/B1"""")
      // Premise for "a boundary exactly at B's start": with split size posB, Hadoop cuts the first
      // split at posB only when the file is longer than 1.1 * posB (FileInputFormat's slop).
      assert(len > (posB * 11) / 10 + 1, s"premise: file $len, B at $posB")
      val sizes = Vector(posA + 5, posA + 40, posB - 1, posB, posB + 1, 64L, 97L, 150L)
      val single = extractWith(f, None)
      def sig(r: Extracted) = (
        r.works.map(w => (w.work.sourceRecordId, w.work.title)).sorted,
        r.rejects.map(x => (x.reason.wire, x.offset)).sorted,
        Vector(
          scholarchain.hadoop.common.Ctr.Input,
          scholarchain.hadoop.common.Ctr.Accepted,
          scholarchain.hadoop.common.Ctr.Rejected
        ).map(k => k -> r.counters.getOrElse(k, 0L))
      )
      sizes.foreach { s =>
        val r = extractWith(f, Some(s))
        withClue(s"A as <$tag>, split size $s (A at $posA, B at $posB): ") {
          sig(r) shouldBe sig(single)
          r.works.map(_.work.sourceRecordId).sorted shouldBe Vector("conf/u/B1", "conf/u/C1")
          r.rejects.size shouldBe 1
          r.counters(scholarchain.hadoop.common.Ctr.Input) shouldBe 3L
        }
        // The exact-split reader: every record start is handed out once, whatever the boundaries.
        val vs = values(f, s)
        withClue(s"reader, A as <$tag>, split size $s: ${vs.map(_.take(40))}") {
          vs.size shouldBe 3
          Vector("conf/u/A1", "conf/u/B1", "conf/u/C1").foreach(k =>
            vs.count(_.contains(k)) shouldBe 1
          )
        }
      }
    }
  }

  test(
    "A-1: an over-cap record is exactly one reject, OVERSIZE_INPUT_RECORDS 1, the next is kept"
  ) {
    val cap = 256L
    val p = article("conf/o/P1", Seq("Pia Rossi"), title = "Before.")
    val big = article("conf/o/O1", Seq("Oleg Sato"), title = "Long " + ("x" * 600) + ".")
    val n = article("conf/o/N1", Seq("Nora Tal"), title = "After.")
    assert(big.getBytes(UTF_8).length > cap && p.length < cap && n.length < cap, "premise")
    val f = dblpFile(tmp, "over-cap.xml", Vector(p, big, n).mkString("\n"))
    val r = extractWith(f, None, Some(cap))
    withClue(s"works ${r.works.map(_.work.sourceRecordId)}, counters ${r.counters}") {
      r.works.map(_.work.sourceRecordId).sorted shouldBe Vector("conf/o/N1", "conf/o/P1")
      r.rejects.map(_.reason) shouldBe Vector(RejectReason.MalformedRecord)
      r.counters.getOrElse(OversizeCounter, 0L) shouldBe 1L
      r.counters(scholarchain.hadoop.common.Ctr.Input) shouldBe 3L
    }
    // Control: without the small cap the same record is an ordinary accepted work.
    val free = extractWith(f, None)
    free.works.map(_.work.sourceRecordId).sorted shouldBe Vector(
      "conf/o/N1",
      "conf/o/O1",
      "conf/o/P1"
    )
    free.counters.getOrElse(OversizeCounter, 0L) shouldBe 0L
  }

  test(
    "A-1 (G2-3): an over-cap record across a split boundary: same result for every split size"
  ) {
    // The rule is per record, not per split: the split in which a record STARTS reads it to its end
    // (own close tag, next record start, or end of input), whatever split boundary lies inside it.
    // So for every split size: P1 and N1 accepted, O1 one MALFORMED_RECORD reject, INPUT_RECORDS 3,
    // OVERSIZE_INPUT_RECORDS 1; and the reader hands out each record start exactly once, O1 as the
    // over-cap marker.
    val cap = 256L
    val p = article("conf/o/P2", Seq("Pia Rossi"), title = "Before.")
    val big = article("conf/o/O2", Seq("Oleg Sato"), title = "Long " + ("x" * 600) + ".")
    val n = article("conf/o/N2", Seq("Nora Tal"), title = "After.")
    assert(big.getBytes(UTF_8).length > cap && p.length < cap && n.length < cap, "premise")
    val f = dblpFile(tmp, "over-cap-splits.xml", Vector(p, big, n).mkString("\n"))
    val text = new String(Files.readAllBytes(f), UTF_8)
    val posO = bytesBefore(text, """<article key="conf/o/O2"""")
    val posN = bytesBefore(text, """<article key="conf/o/N2"""")
    // Every size below puts at least one split boundary strictly inside O2 (posO < b < posN), or
    // exactly at its start or at N2's start.
    val sizes =
      Vector(posO - 1, posO, posO + 1, posO + 7, posO + cap, posO + 300, posN - 1, posN, 64L, 150L)
    sizes.foreach(s =>
      assert(
        (s until Files.size(f) by s).exists(b => b >= posO && b <= posN),
        s"premise: split size $s has a boundary in [$posO, $posN]"
      )
    )
    sizes.foreach { s =>
      val r = extractWith(f, Some(s), Some(cap))
      withClue(
        s"split size $s (O2 at $posO, N2 at $posN): works " +
          s"${r.works.map(_.work.sourceRecordId)}, counters ${r.counters}: "
      ) {
        r.works.map(_.work.sourceRecordId).sorted shouldBe Vector("conf/o/N2", "conf/o/P2")
        r.rejects.map(_.reason) shouldBe Vector(RejectReason.MalformedRecord)
        r.counters(scholarchain.hadoop.common.Ctr.Input) shouldBe 3L
        r.counters(scholarchain.hadoop.common.Ctr.Accepted) shouldBe 2L
        r.counters(scholarchain.hadoop.common.Ctr.Rejected) shouldBe 1L
        r.counters.getOrElse(OversizeCounter, 0L) shouldBe 1L
      }
      val vs = values(f, s, Some(cap))
      withClue(s"reader, split size $s: ${vs.map(_.take(60))}: ") {
        vs.size shouldBe 3
        vs.count(_.startsWith(OversizeMarker)) shouldBe 1
        vs.count(_.contains("conf/o/P2")) shouldBe 1
        vs.count(_.contains("conf/o/N2")) shouldBe 1
        vs.filter(_.startsWith(OversizeMarker)).foreach(_ should not include "conf/o/N2")
      }
    }
  }

  test(
    "A-1: an unclosed record at end of input is one reject, and its buffer stays within the cap"
  ) {
    val cap = 128L
    val p = article("conf/e/P1", Seq("Pia Rossi"), title = "Kept.")
    val unclosed =
      """<article key="conf/e/U1">""" + (1 to 200).map(i => s"<author>Author N$i</author>").mkString
    assert(unclosed.getBytes(UTF_8).length > 10 * cap, "premise: far over the cap")
    val f = dblpFile(tmp, "unclosed-eof.xml", p + "\n" + unclosed)
    val r = extractWith(f, None, Some(cap))
    withClue(s"works ${r.works.map(_.work.sourceRecordId)}, counters ${r.counters}") {
      r.works.map(_.work.sourceRecordId) shouldBe Vector("conf/e/P1")
      r.rejects.map(_.reason) shouldBe Vector(RejectReason.MalformedRecord)
      r.counters(scholarchain.hadoop.common.Ctr.Input) shouldBe 2L
      r.counters.getOrElse(OversizeCounter, 0L) shouldBe 1L
    }
    // Bounded memory, asserted through the cap: the value handed out for U is the over-cap marker
    // with at most `cap` buffered bytes of the record, not the whole record.
    val vs = values(f, Files.size(f) + 1, Some(cap))
    vs.size shouldBe 2
    val u = vs.find(_.startsWith(OversizeMarker)).getOrElse(fail(s"no over-cap value: $vs"))
    val rest = u.stripPrefix(OversizeMarker)
    val (capText, prefix) = rest.splitAt(rest.indexOf(':'))
    capText shouldBe cap.toString
    prefix.drop(1).getBytes(UTF_8).length.toLong should be <= cap
  }
}
