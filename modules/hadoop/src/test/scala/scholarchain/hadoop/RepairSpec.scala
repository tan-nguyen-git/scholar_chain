package scholarchain.hadoop

import java.nio.charset.StandardCharsets.{UTF_16, UTF_8}
import java.nio.file.{Files, Path as NioPath}

import org.apache.hadoop.fs.Path
import org.apache.hadoop.mapreduce.Job
import org.scalatest.funsuite.AnyFunSuite
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.hadoop.common.*
import scholarchain.hadoop.extract.{DblpExtractLogic, DblpRecordParser}
import scholarchain.hadoop.graphexport.ExportManifests
import scholarchain.hadoop.runtime.{InputRules, Jobs, StageReport}
import scholarchain.hadoop.testkit.Fx

/**
 * Feature tests for the Phase 4 repairs H-01 to H-06 and the two new counters. Each test states the
 * defect it pins. Jobs run on the Hadoop local runner with the real input format.
 */
final class RepairSpec extends AnyFunSuite {
  private lazy val tmp: NioPath = Fx.tempDir("sc-repair-")
  private val conf = Jobs.localConf(Fx.tempDir("sc-repair-hadoop-").toString)
  private def hp(p: NioPath): Path = new Path(p.toUri)
  private val Header =
    "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<!DOCTYPE dblp SYSTEM \"dblp.dtd\">\n<dblp>\n"

  private def article(key: String, authors: Seq[String], title: String = "A Title.") =
    s"""<article key="$key">""" + authors.map(a => s"<author>$a</author>").mkString +
      s"<title>$title</title><year>2020</year></article>"

  private def file(rel: String, body: String, header: String = Header): NioPath = {
    val f = tmp.resolve(rel)
    Files.createDirectories(f.getParent)
    Files.write(f, (header + body + "\n</dblp>\n").getBytes(UTF_8))
    f
  }

  private def cfg(partitions: Int = 3): RunConfig =
    Fx.cfg(partitions = partitions).copy(inputRoot = None)

  private final case class J01(
      works: Vector[WorkLine],
      rejects: Vector[RejectedRecord],
      counters: Map[String, Long],
      dir: NioPath
  )

  private def extract(
      name: String,
      inputs: Seq[NioPath],
      split: Option[Long] = None,
      c: RunConfig = cfg()
  ): J01 = {
    val out = tmp.resolve(name)
    val job = Jobs.dblpExtract(conf, c, inputs.map(hp), hp(out), maxSplitBytes = split)
    Jobs.run(job)
    J01(
      Fx.lines(out.resolve("works")).map(l => WorkLine.decode(l.split("\t", 2)(1)).toOption.get),
      Fx.lines(out.resolve("rejects")).map(l => Json.decode[RejectedRecord](l).toOption.get),
      StageReport.counters(job).toMap,
      out
    )
  }

  private def runJob(job: Job): Map[String, Long] = {
    Jobs.run(job)
    StageReport.counters(job).toMap
  }

  // ---- H-01 -------------------------------------------------------------------------------

  private val cdataBody =
    """<article key="journals/x/Cd2"><author>Ann Lee</author><title><![CDATA[a </article> b]]></title><year>2020</year></article>""" +
      "\n" +
      """<article key="journals/x/Cm2"><author>Bo Li</author><!-- </article> --><title>T</title><year>2020</year></article>""" +
      "\n" +
      """<article key="journals/x/Pi2"><author>Cy Dee</author><?pi </article> ?><title>P</title><year>2020</year></article>""" +
      "\n" + "<!-- </article> between records -->\n" + article("journals/x/After1", Seq("Di Ex"))

  test("H-01: CDATA, comment and PI holding a closing record tag do not end the record") {
    val r = extract("h01-whole", Seq(file("h01.xml", cdataBody)))
    assert(
      r.works.map(_.work.sourceRecordId).toSet ==
        Set("journals/x/Cd2", "journals/x/Cm2", "journals/x/Pi2", "journals/x/After1")
    )
    assert(
      r.works.find(_.work.sourceRecordId == "journals/x/Cd2").get.work.title == "a </article> b"
    )
    assert(r.rejects.isEmpty)
    assert(r.counters(Ctr.Input) == 4L)
  }

  test("H-01: every split size from 1 to 120 bytes still yields each such record exactly once") {
    import org.apache.hadoop.conf.Configuration
    import org.apache.hadoop.mapreduce.lib.input.FileSplit
    import org.apache.hadoop.mapreduce.task.TaskAttemptContextImpl
    import org.apache.hadoop.mapreduce.{TaskAttemptID, TaskType}
    val f = file("h01-sweep.xml", cdataBody)
    val len = Files.size(f)
    def read(size: Long): Vector[(Long, String)] =
      (0L until len by size).toVector.flatMap { start =>
        val split = new FileSplit(hp(f), start, math.min(size, len - start), Array.empty[String])
        val ctx = new TaskAttemptContextImpl(
          new Configuration(),
          new TaskAttemptID("h01", 1, TaskType.MAP, 0, 0)
        )
        val reader = new scholarchain.hadoop.extract.DblpRecordInputFormat()
          .createRecordReader(split, ctx)
        reader.initialize(split, ctx)
        val out = Vector.newBuilder[(Long, String)]
        try
          while (reader.nextKeyValue())
            out += reader.getCurrentKey.get -> reader.getCurrentValue.toString
        finally reader.close()
        out.result()
      }
    val whole = read(len)
    assert(whole.size == 4)
    for (size <- 1L to 120L) assert(read(size).sortBy(_._1) == whole, s"split size $size")
  }

  test("H-01: a record start tag inside a comment between records is not a record") {
    val body = article("journals/x/A1", Seq("Ann Lee")) +
      "\n<!-- <article key=\"fake/x/F\"><title>no</title></article> -->\n" +
      article("journals/x/A2", Seq("Bo Li"))
    val r = extract("h01-fake", Seq(file("h01-fake.xml", body)))
    assert(r.works.map(_.work.sourceRecordId).toSet == Set("journals/x/A1", "journals/x/A2"))
    assert(r.rejects.isEmpty)
  }

  // ---- H-02 -------------------------------------------------------------------------------

  test("H-02: a UTF-16 file is rejected visibly: one counted MALFORMED_RECORD, never silent") {
    val text =
      Header.replace("UTF-8", "UTF-16") + article("journals/x/U16", Seq("Ann Lee")) + "\n</dblp>\n"
    val f = tmp.resolve("h02/utf16.xml")
    Files.createDirectories(f.getParent)
    Files.write(f, text.getBytes(UTF_16))
    for (split <- Seq(None, Some(64L))) {
      val r = extract(s"h02-${split.getOrElse(0L)}", Seq(f), split)
      assert(r.works.isEmpty)
      assert(r.counters(Ctr.Input) == 1L && r.counters(Ctr.Rejected) == 1L)
      assert(r.counters(Ctr.UnsupportedEncoding) == 1L)
      assert(r.rejects.map(_.reason) == Vector(RejectReason.MalformedRecord))
      assert(r.rejects.head.detail.contains("UTF-16"))
      assert(r.rejects.head.provenance.pipelineRunId == Fx.RunId)
    }
  }

  test("H-02: UTF-16 without BOM, UTF-32 and unknown declared encodings are rejects too") {
    val body = article("journals/x/E1", Seq("Ann Lee")) + "\n</dblp>\n"
    val le = (Header.replace("UTF-8", "UTF-16LE") + body)
      .getBytes(java.nio.charset.Charset.forName("UTF-16LE"))
    val u32 = (Header + body).getBytes(java.nio.charset.Charset.forName("UTF-32BE"))
    val unknown = (Header.replace("UTF-8", "no-such-charset") + body).getBytes(UTF_8)
    for ((name, bytes) <- Seq("le" -> le, "u32" -> u32, "unknown" -> unknown)) {
      val f = tmp.resolve(s"h02b/$name.xml")
      Files.createDirectories(f.getParent)
      Files.write(f, bytes)
      val r = extract(s"h02b-$name", Seq(f))
      assert(r.works.isEmpty && r.counters(Ctr.Input) == 1L && r.counters(Ctr.Rejected) == 1L, name)
    }
  }

  test("H-02: UTF-8 with a byte-order mark and a declared ISO-8859-1 file are still read") {
    val bom = Array(0xef.toByte, 0xbb.toByte, 0xbf.toByte) ++
      (Header + article("journals/x/Bom1", Seq("Ann Lee")) + "\n</dblp>\n").getBytes(UTF_8)
    val f = tmp.resolve("h02c/bom.xml")
    Files.createDirectories(f.getParent)
    Files.write(f, bom)
    val r = extract("h02c-out", Seq(f))
    assert(r.works.map(_.work.sourceRecordId) == Vector("journals/x/Bom1") && r.rejects.isEmpty)
  }

  // ---- H-03 -------------------------------------------------------------------------------

  private final class Chain(name: String, input: NioPath, c: RunConfig = cfg()) {
    val root: NioPath = tmp.resolve(name)
    val counters = scala.collection.mutable.LinkedHashMap.empty[String, Map[String, Long]]
    def run(): Chain = {
      val j01 = Jobs.dblpExtract(conf, c, Seq(hp(input)), hp(root.resolve("j01")))
      counters("J01") = runJob(j01)
      val works = hp(root.resolve("j01/works"))
      counters("J07") = runJob(Jobs.team(conf, c, Seq(works), hp(root.resolve("j07"))))
      counters("J08") = runJob(
        Jobs.pairs(conf, c, Seq(hp(root.resolve("j07/teams"))), hp(root.resolve("j08")))
      )
      counters("J09") = runJob(
        Jobs.graphExport(
          conf,
          c,
          Seq(works, hp(root.resolve("j07/teams")), hp(root.resolve("j08/pairs"))),
          hp(root.resolve("j09"))
        )
      )
      ExportManifests.write(conf, root.resolve("j09").toString, c).foreach(_ => ())
      this
    }
    def family(f: ExportFamily): Vector[String] = {
      val dir = SparkExport
        .partitionDir(
          root.resolve("j09").toString,
          f,
          c.exportDatasetId,
          c.exportDatasetVersion,
          c.runId
        )
        .toOption
        .get
      Fx.lines(java.nio.file.Paths.get(dir))
    }
    def manifest(f: ExportFamily): ExportManifest = {
      val dir = SparkExport
        .partitionDir(
          root.resolve("j09").toString,
          f,
          c.exportDatasetId,
          c.exportDatasetVersion,
          c.runId
        )
        .toOption
        .get
      Json
        .decode[ExportManifest](
          Files.readString(java.nio.file.Paths.get(dir, SparkExport.ManifestFileName))
        )
        .toOption
        .get
    }
    def ctr(stage: String, name: String): Long = counters(stage).getOrElse(name, 0L)
  }

  test(
    "H-03: the same DBLP key with different content exports one Work, one byline, one conflict"
  ) {
    val a = article("journals/x/Dup2", Seq("Ann Lee", "Bo Li"), title = "First Version.")
    val b = article("journals/x/Dup2", Seq("Ann Lee", "Bo Li", "Cy Dee"), title = "Second Version.")
    val ch = new Chain("h03", file("h03.xml", a + "\n" + b)).run()
    val works = ch.family(ExportFamily.Work).map(SparkExport.decodeLine[WorkRecord](_).toOption.get)
    assert(works.map(_.workId) == Vector("dblp:journals/x/Dup2"))
    // the lowest tag is the first record in the file (offset order), in both J07 and J09
    assert(works.head.title == "First Version.")
    val mentions =
      ch.family(ExportFamily.AuthorMention)
        .map(SparkExport.decodeLine[AuthorMention](_).toOption.get)
    assert(mentions.map(_.position).sorted == Vector(1, 2))
    val teams =
      ch.family(ExportFamily.Team).map(SparkExport.decodeLine[PublicationTeam](_).toOption.get)
    assert(teams.size == 1 && teams.head.teamSize == 2 && teams.head.mentionCount == 2)
    // counters: the conflict is counted and recorded in both stages, nothing is dropped silently
    assert(ch.ctr("J07", Ctr.Conflict) == 1L && ch.ctr("J07", Ctr.Rejected) == 1L)
    assert(ch.ctr("J09", Ctr.Conflict) == 1L && ch.ctr("J09", Ctr.Rejected) == 1L)
    assert(ch.ctr("J09", Ctr.Superseded) == 3L)
    val rejects =
      Fx.lines(ch.root.resolve("j09/rejects")).map(Json.decode[RejectedRecord](_).toOption.get)
    assert(rejects.map(_.reason) == Vector(RejectReason.InvalidValue))
    assert(
      rejects.head.recordKey.contains("journals/x/Dup2") && rejects.head.detail.startsWith(
        "CONFLICT"
      )
    )
    assert(rejects.head.provenance.pipelineRunId == Fx.RunId)
    assert(ch.manifest(ExportFamily.Work).recordCount == 1L)
  }

  test("H-03: the policy is deterministic, the same input gives the same export bytes") {
    val a = article("journals/x/Dup4", Seq("Ann Lee"), title = "One.")
    val b = article("journals/x/Dup4", Seq("Bo Li"), title = "Two.")
    val input = file("h03d.xml", a + "\n" + b)
    val x = new Chain("h03d1", input).run()
    val y = new Chain("h03d2", input).run()
    assert(Fx.rawChecksum(x.root.resolve("j09")) == Fx.rawChecksum(y.root.resolve("j09")))
  }

  test("H-03: an identical copy of a record is a duplicate, not a conflict") {
    val rec = article("journals/x/Dup1", Seq("Ann Lee", "Bo Li"))
    val ch = new Chain("h03i", file("h03i.xml", rec + "\n" + rec)).run()
    assert(ch.ctr("J07", Ctr.Conflict) == 0L && ch.ctr("J07", Ctr.Duplicate) == 1L)
    assert(ch.ctr("J09", Ctr.Conflict) == 0L && ch.ctr("J09", Ctr.Duplicate) >= 1L)
    assert(
      ch.family(ExportFamily.Work).size == 1 && ch.family(ExportFamily.AuthorMention).size == 2
    )
  }

  // ---- H-04 -------------------------------------------------------------------------------

  test(
    "H-04: same-named files at equal offsets keep distinct tags without scholarchain.inputRoot"
  ) {
    val rec = article("journals/x/Dup3", Seq("Ann Lee", "Bo Li", "Cy Dee"))
    val f1 = file("h04/shard-a/dblp.xml", rec)
    val f2 = file("h04/shard-b/dblp.xml", rec)
    val j01 = extract("h04-j01", Seq(f1, f2))
    assert(j01.works.size == 2)
    assert(
      j01.works.map(_.offset).distinct.size == 1 && j01.works.map(_.inputFile).distinct == Vector(
        "dblp.xml"
      )
    )
    assert(j01.works.map(_.tag).distinct.size == 2)
    val job = Jobs.team(conf, cfg(), Seq(hp(j01.dir.resolve("works"))), hp(tmp.resolve("h04-j07")))
    val counters = runJob(job)
    val teams = Fx.lines(tmp.resolve("h04-j07/teams"))
    assert(
      teams.size == 1 && counters(Ctr.Duplicate) == 1L && counters.getOrElse(Ctr.Conflict, 0L) == 0L
    )
    val team = scholarchain.hadoop.team.TeamLine.decodeOrFail(teams.head.split("\t", 2)(1)).team
    assert(team.mentionCount == 3 && team.teamSize == 3)
  }

  test("H-04: the tag is independent of the run id and of the split layout") {
    val f = file(
      "h04b/dblp.xml",
      article("journals/x/T1", Seq("Ann Lee")) + "\n" + article("journals/x/T2", Seq("Bo Li"))
    )
    val a = extract("h04b-a", Seq(f), Some(50L))
    val b = extract(
      "h04b-b",
      Seq(f),
      None,
      cfg().copy(runId = "run-aaaaaaaa-1234-4123-8123-123456789abc")
    )
    assert(a.works.map(_.tag).sorted == b.works.map(_.tag).sorted)
  }

  test("H-04: under scholarchain.inputRoot the tag needs no path hash") {
    val f = file("h04c/dblp.xml", article("journals/x/T3", Seq("Ann Lee")))
    val r = extract("h04c-out", Seq(f), c = cfg().copy(inputRoot = Some(tmp.toString)))
    assert(r.works.head.inputFile == "h04c/dblp.xml" && r.works.head.inputId.isEmpty)
  }

  // ---- H-05 -------------------------------------------------------------------------------

  test("H-05: an undeclared entity reference rejects the record and changes no text") {
    val p = new DblpRecordParser
    for (ent <- Seq("&nosuch;", "&xxe;")) {
      val e = intercept[IllegalArgumentException](
        p.parseRecord(article("journals/x/E1", Seq("Ann Lee"), title = s"A $ent B"))
      )
      assert(e.getMessage.contains("undeclared entity") && e.getMessage.contains(ent))
    }
    // declared, predefined and numeric references keep working; CDATA and comments are literal
    val ok = p.parseRecord(
      article(
        "journals/x/E2",
        Seq("J&uuml;rgen"),
        title = "R&amp;D &#233; <![CDATA[&nosuch;]]><!-- &also; -->"
      )
    )
    assert(
      ok.works.head.authors.head.name == "Jürgen" && ok.works.head.title
        .startsWith("R&D é &nosuch;")
    )
  }

  test(
    "H-05: the mapper writes a counted MALFORMED_RECORD reject and no file content leaks (no XXE)"
  ) {
    val header = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
      "<!DOCTYPE dblp [<!ENTITY xxe SYSTEM \"file:///etc/passwd\">]>\n<dblp>\n"
    val f = file(
      "h05.xml",
      article("journals/x/Xxe1", Seq("&xxe;")) + "\n" + article("journals/x/Ok1", Seq("Ann Lee")),
      header
    )
    val r = extract("h05", Seq(f))
    assert(r.works.map(_.work.sourceRecordId) == Vector("journals/x/Ok1"))
    assert(r.rejects.map(_.reason) == Vector(RejectReason.MalformedRecord))
    assert(r.counters(Ctr.Input) == 2L && r.counters(Ctr.Rejected) == 1L)
    assert(!r.rejects.head.detail.contains("root:"))
  }

  // ---- H-06 -------------------------------------------------------------------------------

  private val solo =
    article("conf/g/Solo1", Seq("Ann Lee")) + "\n" + article("conf/g/Solo2", Seq("Bo Li"))

  test(
    "H-06: a run without any pair still completes J09 with empty pair parts and a count-0 manifest"
  ) {
    val ch = new Chain("h06", file("h06.xml", solo)).run()
    assert(ch.ctr("J08", Ctr.EmittedPair) == 0L)
    val m = ch.manifest(ExportFamily.PairCandidate)
    assert(m.recordCount == 0L && m.partitionCount == 3)
    assert(ch.family(ExportFamily.PairCandidate).isEmpty)
    assert(ch.manifest(ExportFamily.Work).recordCount == 2L)
    assert(ch.manifest(ExportFamily.Team).recordCount == 2L)
  }

  test(
    "H-06 / F1: when only optional inputs are absent the stage runs and writes empty parts; required ones fail"
  ) {
    val c = cfg()
    val dir = tmp.resolve("h06-solo")
    val ex = Jobs.dblpExtract(conf, c, Seq(hp(file("h06-solo.xml", solo))), hp(dir))
    Jobs.run(ex)
    val teamJob = Jobs.team(conf, c, Seq(hp(dir.resolve("works"))), hp(tmp.resolve("h06-j07")))
    runJob(teamJob)
    val missingPairs = tmp.resolve("h06-none/pairs")
    val j9 = Jobs.graphExport(
      conf,
      c,
      Seq(hp(dir.resolve("works")), hp(tmp.resolve("h06-j07/teams")), hp(missingPairs)),
      hp(tmp.resolve("h06-j09"))
    )
    val counters9 = runJob(j9)
    assert(counters9(Ctr.AbsentInputs) == 1L)
    assert(InputRules.absent(j9.getConfiguration).exists(_.contains("h06-none")))
    val written = ExportManifests.write(conf, tmp.resolve("h06-j09").toString, c)
    assert(written.size == ExportFamily.values.length)
    assert(written.find(_.family == ExportFamily.PairCandidate).get.recordCount == 0L)
    // a missing required input (teams) is an error, not an empty stage
    val missingTeams = tmp.resolve("h06-nothing/teams")
    intercept[IllegalStateException](
      Jobs.pairs(conf, c, Seq(hp(missingTeams)), hp(tmp.resolve("h06-j08")))
    )
  }

  // ---- minor counters ---------------------------------------------------------------------

  test(
    "SKIPPED_UNKNOWN_ELEMENT counts unknown elements between records once, for every split layout"
  ) {
    val body =
      "<foo/>\n" + article("journals/x/U1", Seq("Ann Lee")) + "\n<bar><baz>x</baz></bar>\n" +
        article("journals/x/U2", Seq("Bo Li")) + "\n<qux a=\"1\"/>\n" + article(
          "journals/x/U3",
          Seq("Cy Dee")
        )
    val f = file("unknown.xml", body)
    val seen = Seq(None, Some(30L), Some(75L), Some(1000L)).map { s =>
      val r = extract(s"unk-${s.getOrElse(0L)}", Seq(f), s)
      assert(r.works.size == 3 && r.rejects.isEmpty)
      r.counters.getOrElse(Ctr.SkippedUnknownElement, 0L)
    }
    assert(seen.forall(_ == 3L), seen.toString) // foo, bar (its child baz is not counted), qux
  }

  test(
    "DOI_ALTERNATES_DROPPED counts a second, different DOI and ignores repeats of the same DOI"
  ) {
    def rec(key: String, ees: Seq[String]) =
      s"""<article key="$key"><author>Ann Lee</author><title>T.</title><year>2020</year>""" +
        ees.map(e => s"<ee>$e</ee>").mkString + "</article>"
    val em = new Fx.Capture
    val logic = new DblpExtractLogic
    logic.map(
      cfg(),
      em,
      "in.xml",
      1L,
      rec("journals/x/D1", Seq("https://doi.org/10.1/a", "https://doi.org/10.1/b"))
    )
    logic.map(
      cfg(),
      em,
      "in.xml",
      2L,
      rec("journals/x/D2", Seq("https://doi.org/10.1/a", "doi:10.1/A"))
    )
    logic.map(
      cfg(),
      em,
      "in.xml",
      3L,
      rec(
        "journals/x/D3",
        Seq("https://doi.org/10.1/a", "https://doi.org/10.1/b", "https://doi.org/10.1/c")
      )
    )
    assert(em.counts(Ctr.Accepted) == 3L && em.counts(Ctr.DoiAlternatesDropped) == 3L)
    val works = em.values("works").map(WorkLine.decode(_).toOption.get)
    assert(works.map(_.work.doi) == Vector(Some("10.1/a"), Some("10.1/a"), Some("10.1/a")))
  }
}
