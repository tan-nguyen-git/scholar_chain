package scholarchain.spark

import java.nio.file.Files

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers

import scholarchain.core.json.Json
import scholarchain.core.model.*

/** Job 1: canonical researchers, authorship, preserved unresolved mentions, referential checks. */
class CanonicalTablesSpec extends AnyFunSuite with Matchers {

  private def authorship(job: Jobs12): Vector[AuthorshipRecord] =
    job.canon.authorship.collect().toVector.map { r =>
      Json
        .decode[AuthorshipRecord](ujson.write(JsonRows.toJson(Schemas.authorship, r)))
        .fold(e => throw new AssertionError(e.message), identity)
    }

  private def researchers(job: Jobs12): Vector[CanonicalResearcher] =
    job.canon.researchers.collect().toVector.map { r =>
      Json
        .decode[CanonicalResearcher](ujson.write(JsonRows.toJson(Schemas.canonicalResearcher, r)))
        .fold(e => throw new AssertionError(e.message), identity)
    }

  test(
    "known corpus: 27 mentions become 27 authorships and 18 researchers, nothing merged by Spark"
  ) {
    val dir = Fixture.tempDir("c1")
    val in = Fixture.write(dir, Fixture.knownWorks)
    val job = Jobs12.run(Fixture.config(in, dir.resolve("out"), Fixture.knownWindows))
    try {
      val c = job.ctx.counts
      c("MENTIONS") shouldBe 27L
      c("ASSIGNMENTS") shouldBe 27L
      c("AUTHORSHIPS") shouldBe 27L
      c("RESEARCHERS") shouldBe 18L
      c("RESEARCHERS_MERGED") shouldBe 5L
      c("RESEARCHERS_SINGLETON") shouldBe 13L
      c("MENTIONS_WITHOUT_ASSIGNMENT") shouldBe 0L
      job.ctx.invariantFailures shouldBe empty

      val auth = authorship(job)
      auth.map(_.mentionId).distinct.size shouldBe 27
      auth.foreach { a =>
        a.identityPolicyVersion shouldBe Fixture.ErPolicy
        // the fixture has no pair decisions, so every reference is the self-assignment id
        a.matchDecisionId should startWith("asg:")
        a.provenance.pipelineRunId shouldBe Fixture.SparkRun
        a.provenance.sources.map(_.recordId) should contain(a.workId.stripPrefix("dblp:"))
        a.year should not be empty
      }
      // P8 has two mentions on W7 and one researcher
      val p8 = researchers(job).find(_.researcherId == Fixture.erId("P8")).get
      p8.mentionCount shouldBe 2L
      p8.nameVariants shouldBe Vector("Name P8")
      p8.orcid shouldBe None
      // P10 is a one-mention researcher: kept separate, never merged
      researchers(job).find(_.researcherId == Fixture.erId("P10")).get.mentionCount shouldBe 1L
      researchers(job).foreach(_.identityPolicyVersion shouldBe Fixture.ErPolicy)
    } finally job.release()
  }

  test("a mention without any assignment is preserved as its own researcher and reported") {
    val dir = Fixture.tempDir("c2")
    val works = Vector(
      FixtureWork("conf/t/M1", Some(2020), Vector(Slot("A"), Slot("B"))),
      FixtureWork("conf/t/M2", Some(2020), Vector(Slot("A"), Slot("B")))
    )
    val in = Fixture.write(dir, works, skipAssignment = Set(("conf/t/M1", 2)))
    val job = Jobs12.run(Fixture.config(in, dir.resolve("out"), Vector(TimeWindow.yearly(2020))))
    try {
      job.ctx.counts("MENTIONS_WITHOUT_ASSIGNMENT") shouldBe 1L
      job.ctx.counts("AUTHORSHIPS") shouldBe 4L
      job.ctx.counts("RESEARCHERS") shouldBe 3L
      job.ctx.invariantFailures.map(_.invariant) shouldBe Vector("MENTION_WITHOUT_ASSIGNMENT")
      val lone = authorship(job).find(_.mentionId == Fixture.mentionId("conf/t/M1", 2)).get
      lone.researcherId should not be Fixture.erId("B")
      lone.matchConfidence shouldBe 0.0
      lone.matchDecisionId should startWith("asg:")
      // it is NOT merged with B: B's other mention keeps B's id
      authorship(job).count(_.researcherId == Fixture.erId("B")) shouldBe 1
    } finally job.release()
  }

  test("an assignment whose mention is not in the export is an invariant failure") {
    val dir = Fixture.tempDir("c3")
    val in = Fixture.write(
      dir,
      Vector(FixtureWork("conf/t/O1", Some(2020), Vector(Slot("A"), Slot("B"))))
    )
    val stray = Fixture.ok(
      ClusterAssignment.create(
        Fixture.mentionId("conf/t/ZZ", 1),
        Fixture.erId("Z"),
        1L,
        None,
        1.0,
        Fixture.ErPolicy,
        Fixture.prov("conf/t/ZZ", "er.cluster-assignment", Fixture.ErRun)
      )
    )
    Files.writeString(
      in.assignments,
      Files.readString(in.assignments) +
        Json.encode(stray).fold(e => throw new AssertionError(e.message), identity) + "\n"
    )
    val job = Jobs12.run(Fixture.config(in, dir.resolve("out"), Vector(TimeWindow.yearly(2020))))
    try job.ctx.invariantFailures.map(_.invariant) shouldBe Vector("ASSIGNMENT_WITHOUT_MENTION")
    finally job.release()
  }

  test("a mention that points to a work missing from the work export is reported") {
    val dir = Fixture.tempDir("c4")
    val in = Fixture.write(
      dir,
      Vector(FixtureWork("conf/t/P1", Some(2020), Vector(Slot("A"), Slot("B"))))
    )
    // drop the work family content by writing an empty family over it
    val other = Fixture.write(
      Fixture.tempDir("c4b"),
      Vector(FixtureWork("conf/t/Q1", Some(2020), Vector(Slot("A"))))
    )
    val cfg = Fixture.config(in, dir.resolve("out"), Vector(TimeWindow.yearly(2020)))
    // use the work family of `other` (different work) together with the mentions of `in`
    val mixed = cfg.copy(exportInput = in.location)
    val spark = TestSpark.session
    spark.sparkContext.setCheckpointDir(Files.createTempDirectory("ckpt").toString)
    val ctx = new RunContext(mixed)
    val mentions =
      ExportReader.readFamily(spark, in.location, ExportFamily.AuthorMention, RecordKind.Mention)
    val works = ExportReader.readFamily(spark, other.location, ExportFamily.Work, RecordKind.Work)
    val topics = ExportReader.readFamily(spark, in.location, ExportFamily.Topic, RecordKind.TopicK)
    val inst =
      ExportReader.readFamily(spark, in.location, ExportFamily.Institution, RecordKind.InstitutionK)
    val assign = ExportReader.readJsonl(spark, in.assignments.toString, RecordKind.Assignment)
    val canon = CanonicalTables.build(spark, ctx, mentions, works, assign, topics, inst)
    try ctx.invariantFailures.map(_.invariant) should contain("AUTHORSHIP_POINTS_TO_MISSING_WORK")
    finally {
      canon.release()
      Seq(mentions, works, topics, inst, assign).foreach(_.release())
    }
  }
}
