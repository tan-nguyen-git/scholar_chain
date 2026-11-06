package scholarchain.spark

import java.nio.file.Files

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers

import scholarchain.core.json.Json
import scholarchain.core.model.*

/** The J09 input reader: bare records, manifest verification, rejects, and the row bridge. */
class ExportReaderSpec extends AnyFunSuite with Matchers {
  private val spark = TestSpark.session

  private def small(): Fixture.Inputs =
    Fixture.write(
      Fixture.tempDir("r"),
      Vector(
        FixtureWork("conf/t/R1", Some(2020), Vector(Slot("A"), Slot("B"))),
        FixtureWork("conf/t/R2", Some(2021), Vector(Slot("A"), Slot("C"), Slot("D")))
      )
    )

  test("reads every J09 family as bare core records and verifies the manifest counts") {
    val in = small()
    val counts = ExportReader.Families.map { (f, k) =>
      val r = ExportReader.readFamily(spark, in.location, f, k)
      try {
        r.rejected shouldBe 0L
        r.manifest.get.recordCount shouldBe r.rawLines
        f -> r.valid
      } finally r.release()
    }.toMap
    counts(ExportFamily.Work) shouldBe 2L
    counts(ExportFamily.AuthorMention) shouldBe 5L
    counts(ExportFamily.Team) shouldBe 2L
    // R1: 1 pair; R2: 3 pairs
    counts(ExportFamily.PairCandidate) shouldBe 4L
    counts(ExportFamily.Topic) shouldBe 0L
    counts(ExportFamily.Institution) shouldBe 0L
  }

  test(
    "an S05 envelope line is rejected, a bare record is accepted: the old input format is gone"
  ) {
    val envelope = """{"type":"publication-team","record":{}}"""
    RecordKind.Team.decode(envelope).isLeft shouldBe true
    val bare = Fixture.ok(
      PublicationTeam.family.current match {
        case v =>
          scholarchain.core.validation.Validation.validate(
            PublicationTeam(
              v,
              Fixture.workId("conf/t/R1"),
              2020,
              Vector(Fixture.exactId("A")),
              1,
              1,
              "exact-v1",
              Fixture.prov("conf/t/R1", "hadoop.team", Fixture.HadoopRun)
            )
          )
      }
    )
    val line = Json.encode(bare).fold(e => throw new AssertionError(e.message), identity)
    RecordKind.Team.decode(line).isRight shouldBe true
  }

  test("a family directory without a manifest is incomplete and is refused") {
    val in = small()
    val dir = SparkExport
      .partitionDir(
        in.root.toString,
        ExportFamily.Work,
        Fixture.Dataset,
        Fixture.Version,
        Fixture.HadoopRun
      )
      .toOption
      .get
    Files.delete(java.nio.file.Paths.get(dir, SparkExport.ManifestFileName))
    val e = intercept[IllegalStateException](
      ExportReader.readFamily(spark, in.location, ExportFamily.Work, RecordKind.Work)
    )
    e.getMessage should include("no _manifest.json")
  }

  test("a part file whose line count differs from the manifest is refused") {
    val dir = Fixture.tempDir("r2")
    val in = Fixture.write(
      dir,
      Vector(FixtureWork("conf/t/R1", Some(2020), Vector(Slot("A"), Slot("B")))),
      workCompression = ExportCompression.None
    )
    val wdir = java.nio.file.Paths.get(
      SparkExport
        .partitionDir(
          in.root.toString,
          ExportFamily.Work,
          Fixture.Dataset,
          Fixture.Version,
          Fixture.HadoopRun
        )
        .toOption
        .get
    )
    // append a line to every non-empty part so the manifest count is wrong
    (0 until Fixture.Parts).foreach { i =>
      val p = wdir.resolve(SparkExport.partFileName(i, ExportCompression.None))
      if (Files.size(p) > 0L) { val _ = Files.writeString(p, Files.readString(p) + "{}\n") }
    }
    val e = intercept[IllegalStateException](
      ExportReader.readFamily(spark, in.location, ExportFamily.Work, RecordKind.Work)
    )
    e.getMessage should include("record count mismatch")
  }

  test("a missing part file listed by the manifest is refused") {
    val in = small()
    val wdir = java.nio.file.Paths.get(
      SparkExport
        .partitionDir(
          in.root.toString,
          ExportFamily.AuthorMention,
          Fixture.Dataset,
          Fixture.Version,
          Fixture.HadoopRun
        )
        .toOption
        .get
    )
    Files.delete(wdir.resolve(SparkExport.partFileName(1, ExportCompression.Gzip)))
    val e = intercept[IllegalStateException](
      ExportReader.readFamily(spark, in.location, ExportFamily.AuthorMention, RecordKind.Mention)
    )
    e.getMessage should include("part file")
  }

  test("an undecodable line is counted as rejected with a reason, not dropped silently") {
    val dir = Fixture.tempDir("r3")
    val in = Fixture.write(
      dir,
      Vector(FixtureWork("conf/t/R1", Some(2020), Vector(Slot("A"), Slot("B")))),
      extraBadLine = true
    )
    val r = ExportReader.readFamily(spark, in.location, ExportFamily.Work, RecordKind.Work)
    try {
      r.rawLines shouldBe 2L
      r.rejected shouldBe 1L
      r.valid shouldBe 1L
      r.rejectExamples should have size 1
    } finally r.release()
  }

  test("a different dataset snapshot has no manifest at its path and is refused") {
    val in = small()
    val e = intercept[IllegalStateException](
      ExportReader.readFamily(
        spark,
        in.location.copy(datasetVersion = "2099-01-01"),
        ExportFamily.Work,
        RecordKind.Work
      )
    )
    e.getMessage should include("no _manifest.json")
  }

  test("cluster assignments decode with decisionId null and a self reference") {
    val in = small()
    val r = ExportReader.readJsonl(spark, in.assignments.toString, RecordKind.Assignment)
    try {
      r.rejected shouldBe 0L
      r.valid shouldBe 5L
      r.frame.filter("decisionId IS NULL").count() shouldBe 5L
    } finally r.release()
  }

  test("the row bridge round-trips a record through Spark rows and the core codec") {
    val a = Fixture.ok(
      ClusterAssignment.create(
        Fixture.mentionId("conf/t/R1", 1),
        Fixture.erId("A"),
        1L,
        None,
        0.5,
        Fixture.ErPolicy,
        Fixture.prov("conf/t/R1", "er.cluster-assignment", Fixture.ErRun)
      )
    )
    val json = upickle.default.writeJs(a)
    val row = JsonRows.toRow(Schemas.clusterAssignment, json)
    val back = Json
      .decode[ClusterAssignment](ujson.write(JsonRows.toJson(Schemas.clusterAssignment, row)))
      .fold(e => throw new AssertionError(e.message), identity)
    back shouldBe a
    row.isNullAt(Schemas.clusterAssignment.fieldIndex("decisionId")) shouldBe true
  }
}
