package scholarchain.spark

import org.apache.spark.SparkConf
import org.apache.spark.sql.SparkSession
import org.scalatest.BeforeAndAfterAll
import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers

import scholarchain.core.json.Json
import scholarchain.core.model.{Provenance, PublicationTeam, SchemaFamily, SourceRef, SourceType}

class CoauthorGraphBuilderSpec extends AnyFunSuite with Matchers with BeforeAndAfterAll:
  private var spark: SparkSession = _

  override protected def beforeAll(): Unit =
    super.beforeAll()
    spark = SparkSession
      .builder()
      .config(
        new SparkConf(false)
          .setMaster("local[2]")
          .setAppName("scholarchain-coauthor-graph-test")
          .set("spark.ui.enabled", "false")
          .set("spark.driver.host", "127.0.0.1")
          .set("spark.driver.bindAddress", "127.0.0.1")
      )
      .getOrCreate()
    spark.sparkContext.setLogLevel("ERROR")

  override protected def afterAll(): Unit =
    try if spark != null then spark.stop()
    finally super.afterAll()

  private val runId = "run-12345678-1234-4123-8123-123456789abc"
  private val authorA = "orcid:0000-0002-1023-8325"
  private val authorB = "orcid:0000-0001-8079-2797"
  private val authorC = "orcid:0000-0002-8472-3147"

  private def team(key: String, year: Int, researchers: Vector[String]): PublicationTeam =
    val workId = s"dblp:$key"
    val provenance = Provenance
      .create(
        Vector(SourceRef(SourceType.Dblp, "dblp", "2026-11-01", key)),
        runId,
        "hadoop.normalize-dblp",
        "v1",
        None
      )
      .toOption
      .get
    PublicationTeam(
      SchemaFamily.PublicationTeamV.current,
      workId,
      year,
      researchers,
      researchers.size,
      researchers.size,
      "identity-v1",
      provenance
    )

  private def json(team: PublicationTeam): String =
    val record =
      Json.encode(team).fold(errors => throw new IllegalArgumentException(errors.message), identity)
    s"""{"type":"publication-team","record":$record}"""

  test("builds distinct undirected edges and preserves source/run provenance") {
    val inputs = Seq(
      json(team("reference/test/P1", 2014, Vector(authorA, authorB))),
      json(team("reference/test/P2", 2015, Vector(authorB, authorA, authorC))),
      json(team("reference/test/P3", 2010, Vector(authorA, authorC))),
      "{malformed-json",
      """{"type":"match-decision","record":{}}"""
    )
    val result = CoauthorGraphBuilder.fromJsonLines(
      spark.sparkContext.parallelize(inputs, 2),
      GraphBuildConfig(2014, 2015, "graph-v1", runId, Some("test-code"))
    )
    try
      result.counts.inputLines shouldBe 5L
      result.counts.rejectedLines shouldBe 2L
      result.counts.outsideWindowTeams shouldBe 1L
      result.counts.publications shouldBe 2L
      result.counts.authorIds shouldBe 3L
      result.counts.authorMentions shouldBe 5L
      result.counts.publicationPairOccurrences shouldBe 4L
      result.counts.coauthorEdges shouldBe 3L

      val edges = result.edges.collect().toVector
      edges.map(e => e.researcherA -> e.researcherB).distinct.size shouldBe 3
      val shared = edges.find(_.jointPublicationCount == 2L).get
      shared.representativeWorkIds shouldBe Vector(
        "dblp:reference/test/P1",
        "dblp:reference/test/P2"
      )
      shared.firstCollaborationYear shouldBe 2014
      shared.lastCollaborationYear shouldBe 2015
      shared.provenance.pipelineRunId shouldBe runId
      shared.provenance.transformationId shouldBe CoauthorGraphBuilder.TransformationId
      shared.provenance.sources.map(_.recordId).toSet shouldBe Set(
        "reference/test/P1",
        "reference/test/P2"
      )
      result.rejected.collect().map(_.lineNumber).toSet shouldBe Set(4L, 5L)
      result.rejected.collect().map(_.reason).toSet should contain(
        "unsupported envelope type 'match-decision'"
      )
    finally result.release()
  }

  test(
    "reports duplicate work teams as rejected instead of counting them twice"
  ) {
    val inputs = Seq(
      json(team("reference/test/P1", 2014, Vector(authorA, authorB))),
      json(team("reference/test/P1", 2015, Vector(authorA, authorB)))
    )
    val result = CoauthorGraphBuilder.fromJsonLines(
      spark.sparkContext.parallelize(inputs, 2),
      GraphBuildConfig(2014, 2015, "graph-v1", runId, None)
    )
    try
      result.counts.inputLines shouldBe 2L
      result.counts.rejectedLines shouldBe 2L
      result.counts.publications shouldBe 0L
      result.counts.coauthorEdges shouldBe 0L
      result.rejected.collect().map(_.reason).distinct.toVector shouldBe Vector(
        "duplicate PublicationTeam for workId dblp:reference/test/P1"
      )
    finally result.release()
  }
