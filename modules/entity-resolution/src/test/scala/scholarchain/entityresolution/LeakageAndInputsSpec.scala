package scholarchain.entityresolution

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path, Paths}
import java.util.zip.GZIPOutputStream

import scala.jdk.CollectionConverters.*

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers

import scholarchain.core.Fixtures
import scholarchain.core.ids.StableIds
import scholarchain.core.json.Json
import scholarchain.core.model.{AuthorMention, MatchDecision, MatchOutcome, WorkRecord}
import scholarchain.entityresolution.features.MentionView
import scholarchain.entityresolution.io.{CohortInput, Phase4Inputs}

class LeakageAndInputsSpec extends AnyFunSuite with Matchers {

  private def srcRoot: Path = {
    val rel = Paths.get("modules/entity-resolution/src/main/scala/scholarchain/entityresolution")
    Iterator
      .iterate(Paths.get("").toAbsolutePath)(_.getParent)
      .takeWhile(_ != null)
      .map(_.resolve(rel))
      .find(Files.isDirectory(_))
      .getOrElse(fail(s"cannot find $rel"))
  }

  private def scalaFiles(sub: String): Vector[Path] =
    Files
      .walk(srcRoot.resolve(sub))
      .iterator()
      .asScala
      .filter(_.toString.endsWith(".scala"))
      .toVector

  test(
    "structural leakage guard: matching, feature, review and input code never mention labels or evaluation"
  ) {
    val guarded = Vector("matching", "features", "normalize", "review", "io")
    val files = guarded.flatMap(scalaFiles)
    files.size should be > 8
    val forbidden = Vector("GoldLabel", "GoldVerdict", "LabellerRole", "entityresolution.eval")
    files.foreach { f =>
      val text = new String(Files.readAllBytes(f), UTF_8)
      forbidden.foreach(w => withClue(s"$f mentions $w") { text should not include w })
    }
  }

  test("only the evaluation package reads gold labels") {
    val all = Files.walk(srcRoot).iterator().asScala.filter(_.toString.endsWith(".scala")).toVector
    val readers = all.filter(f => new String(Files.readAllBytes(f), UTF_8).contains("GoldLabel"))
    readers.map(_.getFileName.toString).toSet.foreach { (n: String) =>
      Set("Evaluation.scala", "EvalMain.scala") should contain(n)
    }
    readers should not be empty
  }

  private def gz(lines: Seq[String]): Array[Byte] = {
    val bos = new ByteArrayOutputStream()
    val g = new GZIPOutputStream(bos)
    g.write(lines.mkString("\n").getBytes(UTF_8)); g.close()
    bos.toByteArray
  }

  private def workWith(key: String, doi: String, title: String): WorkRecord = {
    val wid = s"dblp:$key"
    val ms = Vector("Ann Lee", "Bo Chen").zipWithIndex.map { (n, i) =>
      Fixtures.ok(
        AuthorMention.create(wid, i + 1, n, n.toLowerCase, None, None, Vector.empty, Fixtures.prov)
      )
    }
    Fixtures.work.copy(
      workId = wid,
      sourceRecordId = key,
      title = title,
      normalizedTitle = title.toLowerCase,
      doi = Some(doi),
      authors = ms
    )
  }

  test(
    "Phase 4 readers: J01 work envelopes (gz), bare records, J04 matches and conflicts; rejects counted"
  ) {
    val dir = Files.createTempDirectory("er-p4")
    val w1 = workWith("conf/a/A1", "10.5555/a1", "First")
    val w2 = workWith("conf/b/B1", "10.5555/b1", "Second")
    val w2conflict =
      w2.copy(title = "Second (other version)", normalizedTitle = "second other version")
    def env(w: WorkRecord, file: String, off: Int) =
      s"""${w.workId}\t{"inputFile":"$file","offset":$off,"work":${Json.encode(w).toOption.get}}"""
    Files.createDirectories(dir.resolve("works"))
    Files.write(
      dir.resolve("works/part-m-00000.gz"),
      gz(
        Seq(
          env(w1, "a.jsonl", 0),
          env(w2, "a.jsonl", 1),
          env(w2, "b.jsonl", 0),
          env(w2conflict, "c.jsonl", 0),
          "this is not json"
        )
      )
    )
    Files.createDirectories(dir.resolve("matches"))
    Files.write(
      dir.resolve("matches/part-r-00000"),
      (Json.encode(Fixtures.exactMatch).toOption.get + "\n").getBytes(UTF_8)
    )
    Files.createDirectories(dir.resolve("conflicts"))
    Files.write(
      dir.resolve("conflicts/part-r-00000"),
      (Json.encode(Fixtures.exactConflict).toOption.get + "\n{broken\n").getBytes(UTF_8)
    )
    Files.write(dir.resolve("conflicts/_stage.json"), "{}".getBytes(UTF_8))
    val data = Phase4Inputs.load(
      Seq(dir.resolve("works")),
      Seq(dir.resolve("matches")),
      Seq(dir.resolve("conflicts"))
    )
    data.works.map(_.workId) shouldBe Vector("dblp:conf/a/A1", "dblp:conf/b/B1")
    data.works.find(_.workId == "dblp:conf/b/B1").get.title shouldBe "Second"
    data.counters("duplicate_works") shouldBe 1L
    data.counters("conflicting_work_versions") shouldBe 1L
    data.matches should have size 1
    data.conflicts should have size 1
    data.rejects should have size 2
    data.rejects.map(_.reason.take(4)).toSet shouldBe Set("work", "conf")
    val mentions = data.works.flatMap(w => MentionView.fromWork(w))
    mentions should have size 4
    mentions.head.venueKey shouldBe Some("conf/a")
    mentions.head.workKeys shouldBe Set("doi:10.5555/a1")
    mentions.head.mentionId shouldBe StableIds.unsafe(StableIds.mentionId("dblp:conf/a/A1", 1))
  }

  test("ResolveMain runs end to end on Phase 4 style input and writes valid, versioned decisions") {
    val dir = Files.createTempDirectory("er-resolve")
    val ws = Vector(
      workWith("conf/a/A1", "10.5555/a1", "First"),
      workWith("conf/b/B1", "10.5555/b1", "Second")
    )
    Files.createDirectories(dir.resolve("works"))
    Files.write(
      dir.resolve("works/part-m-00000"),
      ws.map(w => Json.encode(w).toOption.get).mkString("\n").getBytes(UTF_8)
    )
    val out = dir.resolve("out")
    ResolveMain.main(
      Array(
        s"works=${dir.resolve("works")}",
        s"out=$out",
        "run=run-1b4e28ba-2fa1-4d3b-a3f5-ef19b5a7633b",
        "decided=2026-11-05T00:00:00Z"
      )
    )
    val decisions = Files
      .readAllLines(out.resolve("decisions.jsonl"))
      .asScala
      .toVector
      .map(l => Json.decode[MatchDecision](l).toOption.get)
    decisions should not be empty
    decisions.map(_.policyVersion).toSet shouldBe Set("er-researcher-v1")
    decisions.foreach(d => d.features should not be empty)
    decisions.count(_.decision == MatchOutcome.Accepted) should be >= 1
    val summary = ujson.read(Files.readString(out.resolve("run-summary.json")))
    summary("policyVersion").str shouldBe "er-researcher-v1"
    summary("policyDigest").str should startWith("sha256:")
    summary("counters")("mentions").num shouldBe 4
  }

  test("DBLP cohort adapter builds core-compatible mentions and reports bad rows") {
    val dir = Files.createTempDirectory("er-cohort")
    val rows = Seq(
      """{"authors":[{"name":"Gaurav Srivastava 0004","orcid":null},{"name":"Johnny Park","orcid":"0000-0002-1825-0097"}],"dblp_key":"reference/vision/SrivastavaP14","doi":"10.1007/978-0-387-31439-6_776","record_type":"incollection","title":"Multi-camera Human Action Recognition.","year":"2014"}""",
      """{"authors":[],"dblp_key":"conf/x/Empty1","doi":null,"title":"t","year":"2014"}""",
      "garbage"
    )
    val f = dir.resolve("dblp-3.jsonl.gz")
    Files.write(f, gz(rows))
    val loaded = CohortInput.load(f)
    loaded.works shouldBe 1
    loaded.mentions should have size 2
    loaded.rejects should have size 2
    val m = loaded.mentions.head
    m.workId shouldBe "dblp:reference/vision/SrivastavaP14"
    m.venueKey shouldBe Some("reference/vision")
    m.workKeys shouldBe Set("doi:10.1007/978-0-387-31439-6_776")
    m.year shouldBe Some(2014)
    loaded.mentions(1).ids(scholarchain.core.model.IdentifierScheme.Orcid) shouldBe Set(
      "0000-0002-1825-0097"
    )
    m.datasetId shouldBe "dblp"
  }
}
