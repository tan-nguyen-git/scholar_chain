package scholarchain.hadoop.extract

import java.nio.charset.Charset
import java.nio.file.Files
import java.util.zip.GZIPOutputStream

import scala.jdk.CollectionConverters.*

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.Path
import org.apache.hadoop.mapreduce.lib.input.FileInputFormat
import org.apache.hadoop.mapreduce.task.TaskAttemptContextImpl
import org.apache.hadoop.mapreduce.{Job, TaskAttemptID}
import org.scalatest.funsuite.AnyFunSuite
import scholarchain.core.json.Json
import scholarchain.core.model.{RejectedRecord, RejectReason}
import scholarchain.hadoop.common.*
import scholarchain.hadoop.testkit.Fx

final class DblpExtractSpec extends AnyFunSuite {
  private val parser = new DblpRecordParser

  private def record(body: String, tag: String = "article", id: String = "journals/x/Rec1") =
    s"""<$tag mdate="2020-01-01" key="$id">$body</$tag>"""

  test("parser resolves DTD entities, joins multiline titles and keeps Unicode") {
    val p = parser.parseRecord(
      record(
        "<author>Marcelo Bertalm&iacute;o</author><author>Zo&euml; Ångström</author>\n" +
          "<title>Inpainting\n  and <i>more</i>.</title><year>2014</year><journal>J. X</journal>\n" +
          "<ee>https://doi.org/10.1007/ABC.1</ee>",
        id = "journals/tse/Bertalmio14"
      )
    )
    assert(p.rejects.isEmpty)
    val w = p.works.head
    assert(w.title == "Inpainting and more.")
    assert(w.authors.map(_.name) == Vector("Marcelo Bertalmío", "Zoë Ångström"))
    assert(w.doi.contains("10.1007/abc.1"))
    assert(w.year.contains(2014))
    assert(DblpRecordParser.venueIdOf(w.key).contains("dblpvenue:journals/tse"))
  }

  test("parser keeps missing optional fields as None and rejects with a reason") {
    val p = parser.parseRecord(record("<author>A B</author><title>T.</title>"))
    assert(p.works.head.year.isEmpty && p.works.head.doi.isEmpty && p.works.head.venueName.isEmpty)
    val noTitle = parser.parseRecord(record("<author>A B</author>"))
    assert(noTitle.rejects.map(_.reason) == Vector(RejectReason.MissingRequiredField))
    val www =
      parser.parseRecord(
        """<www key="homepages/x/y"><author>A</author><title>Home Page</title></www>"""
      )
    assert(www.rejects.map(_.reason) == Vector(RejectReason.UnsupportedRecordType))
    val badId = parser.parseRecord(record("<title>T</title>", id = "nokey"))
    assert(badId.rejects.map(_.reason) == Vector(RejectReason.MalformedIdentifier))
  }

  test("repeated authors stay in byline order; an invalid ORCID assertion is kept apart") {
    val p = parser.parseRecord(
      record(
        "<author orcid=\"0000-0002-1023-8325\">A B</author><author>C D</author><author>A B</author>" +
          "<author orcid=\"0000-0000-0000-0000\">E F</author><title>T.</title>"
      )
    )
    val a = p.works.head.authors
    assert(a.map(_.name) == Vector("A B", "C D", "A B", "E F"))
    assert(a.head.assertedOrcid.contains("0000-0002-1023-8325"))
    assert(a(3).assertedOrcid.isEmpty && a(3).invalidOrcidAssertion.contains("0000-0000-0000-0000"))
  }

  test("malformed XML raises so the mapper can write a MALFORMED_RECORD reject") {
    assertThrows[Exception](parser.parseRecord("<article key=\"a/b/c\"><title>x</article>"))
  }

  test("record tags equal the DBLP DTD's top-level element list") {
    val dtd = scala.io.Source
      .fromInputStream(getClass.getResourceAsStream(DblpRecordParser.DtdResource), "UTF-8")
      .mkString
    val model = "(?s)<!ELEMENT dblp \\(([^)]*)\\)\\*>".r.findFirstMatchIn(dtd).get.group(1)
    val tags = model.split("\\|").map(_.trim).filter(_.nonEmpty).toVector
    assert(tags == DblpRecordParser.RecordTags)
  }

  test("mapper logic emits works with provenance and rejects as RejectedRecord, with counters") {
    val logic = new DblpExtractLogic
    val em = new Fx.Capture
    val cfg = Fx.cfg()
    logic.map(
      cfg,
      em,
      "/data/dblp.xml",
      100L,
      record("<author>A B</author><title>T.</title><year>2020</year>")
    )
    logic.map(
      cfg,
      em,
      "/data/dblp.xml",
      200L,
      """<www key="homepages/a/b"><title>x</title></www>"""
    )
    logic.map(cfg, em, "/data/dblp.xml", 300L, "<article key=\"a/b/c\"><title>x</article>")
    assert(
      em.counts(Ctr.Input) == 3 && em.counts(Ctr.Accepted) == 1 && em.counts(Ctr.Rejected) == 2
    )
    val line = WorkLine.decode(em.values("works").head).toOption.get
    assert(line.offset == 100L && line.inputFile == "dblp.xml")
    assert(line.work.provenance.sources.head.recordId == "journals/x/Rec1")
    assert(line.work.provenance.pipelineRunId == Fx.RunId)
    val rejects = em.values("rejects").map(Json.decode[RejectedRecord](_).toOption.get)
    assert(
      rejects.map(_.reason).toSet == Set(
        RejectReason.UnsupportedRecordType,
        RejectReason.MalformedRecord
      )
    )
    assert(
      rejects.forall(r =>
        r.snapshot.datasetVersion == "2026-11-01" && r.rawHash.startsWith("sha256:")
      )
    )
    assert(em.counts(Ctr.rejectReason(RejectReason.MalformedRecord)) == 1)
  }

  // ---- record boundaries ------------------------------------------------------------------------

  private val sample = Fx.samples.resolve("dblp/dblp-2026-11-01-sample.xml")

  private def readAll(file: java.nio.file.Path, maxSplit: Long): Vector[(Long, String)] = {
    val conf = new Configuration()
    conf.setLong("mapreduce.input.fileinputformat.split.maxsize", maxSplit)
    conf.setLong("mapreduce.input.fileinputformat.split.minsize", 1L)
    val job = Job.getInstance(conf)
    FileInputFormat.addInputPath(job, new Path(file.toUri))
    val format = new DblpRecordInputFormat
    format.getSplits(job).asScala.toVector.flatMap { split =>
      val ctx = new TaskAttemptContextImpl(job.getConfiguration, new TaskAttemptID())
      val reader = format.createRecordReader(split, ctx)
      reader.initialize(split, ctx)
      val out = Vector.newBuilder[(Long, String)]
      while (reader.nextKeyValue())
        out += reader.getCurrentKey.get -> reader.getCurrentValue.toString
      reader.close()
      out.result()
    }
  }

  test("every split size yields each DBLP sample record exactly once, with the same text") {
    val whole = readAll(sample, 1L << 20)
    assert(whole.size == 7)
    assert(whole.forall(r => r._2.startsWith("<incollection") && r._2.endsWith("</incollection>")))
    assert(whole.head._2.contains("Curvedness"))
    for (size <- Seq(64L, 100L, 257L, 300L, 411L, 700L, 1500L)) {
      assert(readAll(sample, size).sortBy(_._1) == whole, s"split size $size")
    }
  }

  test("a record straddling a split boundary is read once, by the split holding its start tag") {
    val tmp = Fx.tempDir("dblp-split-")
    try {
      val latin1 = Charset.forName("ISO-8859-1")
      val xml = Files.readString(sample, latin1)
      val mid = xml.indexOf("Inpainting") // inside the third record
      val f = tmp.resolve("d.xml")
      Files.writeString(f, xml, latin1)
      val got = readAll(f, mid.toLong)
      assert(got.count(_._2.contains("Inpainting")) == 1)
      assert(got.size == 7)
    } finally Fx.deleteTree(tmp)
  }

  test("a gzip-compressed DBLP file is read whole by one mapper") {
    val tmp = Fx.tempDir("dblp-gz-")
    try {
      val f = tmp.resolve("d.xml.gz")
      val out = new GZIPOutputStream(Files.newOutputStream(f))
      try out.write(Files.readAllBytes(sample))
      finally out.close()
      assert(readAll(f, 100L).size == 7)
    } finally Fx.deleteTree(tmp)
  }

  test(
    "an unterminated record at end of file is passed on and rejected as malformed, not dropped"
  ) {
    val tmp = Fx.tempDir("dblp-trunc-")
    try {
      val f = tmp.resolve("t.xml")
      Files.writeString(
        f,
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<dblp>\n<article key=\"a/b/c\"><title>cut"
      )
      val got = readAll(f, 1L << 20)
      assert(got.size == 1)
      val em = new Fx.Capture
      new DblpExtractLogic().map(Fx.cfg(), em, "t.xml", got.head._1, got.head._2)
      assert(
        em.counts(Ctr.Rejected) == 1 && em.counts(
          Ctr.rejectReason(RejectReason.MalformedRecord)
        ) == 1
      )
    } finally Fx.deleteTree(tmp)
  }

  test("sample DBLP extract: 7 works, no rejects, 14 mentions with positions 1..n") {
    val em = new Fx.Capture
    val logic = new DblpExtractLogic
    readAll(sample, 1L << 20).foreach((o, v) => logic.map(Fx.cfg(), em, sample.toString, o, v))
    assert(
      em.counts(Ctr.Input) == 7 && em.counts(Ctr.Accepted) == 7 && em.counts(Ctr.Rejected) == 0
    )
    val works = em.values("works").map(v => WorkLine.decode(v).toOption.get.work)
    assert(works.map(_.authors.size).sum == 14)
    assert(works.forall(w => w.authors.map(_.position) == (1 to w.authors.size).toVector))
    assert(works.flatMap(_.authors).count(_.orcid.nonEmpty) == 5)
    assert(works.forall(_.provenance.sources.head.datasetVersion == "2026-11-01"))
  }

  test(
    "cohort JSONL rows (real scale cohort) map to works with provenance; bad rows are rejected"
  ) {
    val gz = Fx.repo.resolve("datasets/scale-cohorts/dblp-2026-11-01/dblp-1000.jsonl.gz")
    assume(Files.isRegularFile(gz), "scale cohort not present")
    val rows = Fx.gzLines(gz).take(20)
    val em = new Fx.Capture
    val logic = new DblpCohortExtractLogic
    rows.zipWithIndex.foreach((r, i) =>
      logic.map(Fx.cfg(version = "2026-11-01-scale"), em, "cohort.jsonl", i.toLong, r)
    )
    logic.map(Fx.cfg(), em, "cohort.jsonl", 99L, "{not json")
    logic.map(Fx.cfg(), em, "cohort.jsonl", 100L, """{"title":"x"}""")
    assert(
      em.counts(Ctr.Input) == 22 && em.counts(Ctr.Accepted) == 20 && em.counts(Ctr.Rejected) == 2
    )
    assert(em.counts(Ctr.rejectReason(RejectReason.MalformedRecord)) == 1)
    assert(em.counts(Ctr.MissingKey) == 1)
    val works = em.values("works").map(v => WorkLine.decode(v).toOption.get)
    assert(works.forall(_.work.provenance.sources.head.datasetVersion == "2026-11-01-scale"))
    assert(works.map(_.offset) == (0L until 20L).toVector)
  }
}
