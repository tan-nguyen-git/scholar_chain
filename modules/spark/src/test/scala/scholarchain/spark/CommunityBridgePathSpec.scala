package scholarchain.spark

import java.nio.file.Files

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import upickle.default.ReadWriter

import scholarchain.core.ids.CanonicalPair
import scholarchain.core.json.Json
import scholarchain.core.model.*

/**
 * Jobs 5, 6 and 7 on hand-checkable graphs, end to end through [[AnalyticsRun]] (window 2020).
 *
 * Corpus 1: two 4-cliques A1..A4 and B1..B4 joined by the single edge A4-B1; a separate pair C1-C2;
 * an isolated D1; a chain P1-P2-P3-P4-P5. Hand-derived:
 *   - 8 + 6 + 1 + 1 + 4 = 18 edges; components: {A,B} (8), {C} (2), {D1} (1), {P} (5)
 *   - communities: {A1..A4} and {B1..B4} (each 4 members, 6 internal edges, 1 cross edge); the
 *     bridge A4-B1 is the only cross-community edge
 *   - A4: degree 4 (A1 A2 A3 B1), cross degree 1, 1 other community, participation 1 - (9+1)/16 =
 *     0.375, the same for B1; A1: degree 3, cross 0, participation 0; D1: degree 0
 *   - paths (maxHops 3): A1 to B4 = A1-A4-B1-B4 (3 hops) FOUND; P1 to P4 (3 hops) FOUND; P1 to P5
 *     (4 hops) NO_PATH_WITHIN_BOUND although they are in one component; A1 to C1
 *     DIFFERENT_COMPONENTS
 *   - chain estimate (5 sources = all 5 members): 20 ordered pairs, mean 2.0, max 4, 0.9 quantile
 *     3.1
 */
class CommunityBridgePathSpec extends AnyFunSuite with Matchers {
  private val spark = TestSpark.session
  private val w = TimeWindow.yearly(2020)
  private val wid = "yearly-2020"

  private def team(key: String, names: String*): FixtureWork =
    FixtureWork(s"conf/t/$key", Some(2020), names.toVector.map(n => Slot(n)))

  private val corpus1: Vector[FixtureWork] = Vector(
    team("K1", "A1", "A2", "A3", "A4"),
    team("K2", "B1", "B2", "B3", "B4"),
    team("BR", "A4", "B1"),
    team("CC", "C1", "C2"),
    team("DD", "D1"),
    team("L1", "P1", "P2"),
    team("L2", "P2", "P3"),
    team("L3", "P3", "P4"),
    team("L4", "P4", "P5")
  )

  private def id(n: String): String = Fixture.erId(n)
  private def canon(a: String, b: String): (String, String) = {
    val p = CanonicalPair.of(id(a), id(b)).toOption.get
    (p.a, p.b)
  }

  private def pairsFile(dir: java.nio.file.Path, pairs: Seq[(String, String)]): String = {
    val f = dir.resolve("pairs.jsonl")
    val lines = pairs.map((a, b) =>
      s"""{"windowId":"$wid","researcherA":"${id(a)}","researcherB":"${id(b)}"}"""
    )
    Files.writeString(f, lines.mkString("\n") + "\n")
    f.toString
  }

  private def table[A: ReadWriter](r: RunResult, t: OutputTable, kind: RecordKind): Vector[A] =
    r.manifest.outputs
      .find(o => o.table == t && o.windowId.contains(wid))
      .toVector
      .flatMap(o => spark.read.parquet(o.uri).collect().toVector)
      .map(row =>
        Json
          .decode[A](ujson.write(JsonRows.toJson(kind.schema, row)))
          .fold(e => throw new AssertionError(e.message), identity)
      )

  private def run(
      works: Vector[FixtureWork],
      pairs: Option[Seq[(String, String)]],
      maxHops: Int,
      shuffle: Int = 4,
      runId: String = Fixture.SparkRun
  ): RunResult = {
    val dir = Fixture.tempDir("cb")
    val in = Fixture.write(dir, works)
    val base = Fixture.config(in, dir.resolve("out"), Vector(w), runId = runId)
    val cfg = base.copy(
      pathMaxHops = maxHops,
      pathPairsFile = pairs.map(p => pairsFile(dir, p)),
      shufflePartitions = Some(shuffle)
    )
    AnalyticsRun.run(spark, cfg)
  }

  private lazy val r1: RunResult = run(
    corpus1,
    Some(Seq(("A1", "B4"), ("P1", "P4"), ("P1", "P5"), ("A1", "C1"))),
    maxHops = 3
  )

  test("run 1 completes without invariant failures and appends to the manifest") {
    r1.manifest.status shouldBe SparkRunStatus.Completed
    r1.manifest.invariantFailures shouldBe empty
    r1.manifest.algorithms.map(_.algorithm) should contain allOf (
      "label-propagation-semi-synchronous",
      "community-bridge-measures",
      "bounded-multi-source-bfs",
      "sampled-single-source-bfs-distances"
    )
    r1.manifest.algorithms.foreach(_.limitations should not be empty)
    val outTables = r1.manifest.outputs.map(_.table).toSet
    outTables should contain allOf (
      OutputTable.CommunityMemberships,
      OutputTable.CommunitySummaries,
      OutputTable.CrossCommunityEdges,
      OutputTable.BridgeMeasures,
      OutputTable.PathEvidence,
      OutputTable.PathLengthEstimates
    )
    r1.manifest.counts("COAUTHOR_EDGES") shouldBe 18L
    r1.manifest.counts("COMMUNITY_ITERATIONS") should be >= 2L
  }

  private def memberships = table[CommunityMembership](
    r1,
    OutputTable.CommunityMemberships,
    ok(OutputTable.CommunityMemberships)
  )
  private def ok(t: OutputTable): RecordKind = OutputKinds.of(t).get

  test("communities: two cliques joined by one edge are two communities with one cross edge") {
    val ms = memberships
    ms.size shouldBe 16 // 8 clique members, C1 C2, D1, P1..P5
    ms.map(_.researcherId).distinct.size shouldBe 16
    val byResearcher = ms.map(m => m.researcherId -> m.communityId).toMap
    Seq("A1", "A2", "A3", "A4").map(n => byResearcher(id(n))).distinct.size shouldBe 1
    Seq("B1", "B2", "B3", "B4").map(n => byResearcher(id(n))).distinct.size shouldBe 1
    byResearcher(id("A1")) should not be byResearcher(id("B1"))
    ms.foreach { m =>
      m.identityPolicyVersion shouldBe Fixture.ErPolicy
      m.algorithm shouldBe Communities.AlgorithmName
      (m.windowStartYear, m.windowEndYear) shouldBe (2020, 2020)
    }

    val sums = table[CommunitySummary](
      r1,
      OutputTable.CommunitySummaries,
      ok(OutputTable.CommunitySummaries)
    )
    val a = sums.find(_.communityId == byResearcher(id("A1"))).get
    val b = sums.find(_.communityId == byResearcher(id("B1"))).get
    Seq(a, b).foreach { c =>
      c.size shouldBe 4L
      (c.internalEdgeCount, c.internalWeight) shouldBe (6L, 6L)
      (c.crossCommunityEdgeCount, c.crossCommunityWeight) shouldBe (1L, 1L)
      c.algorithm.seed shouldBe Some(20261105L)
      c.algorithm.limitations should not be empty
    }
    sums.map(_.size).sum shouldBe 16L
    val d1 = sums.find(_.communityId == byResearcher(id("D1"))).get
    (d1.size, d1.internalEdgeCount, d1.crossCommunityEdgeCount) shouldBe (1L, 0L, 0L)

    val cross = table[CrossCommunityEdge](
      r1,
      OutputTable.CrossCommunityEdges,
      ok(OutputTable.CrossCommunityEdges)
    )
    // the chain P1..P5 may also be split by label propagation; the A-B row is the one asserted
    val x = cross
      .find(e => Set(e.communityA, e.communityB) == Set(a.communityId, b.communityId))
      .get
    cross.count(e => e.communityA == x.communityA && e.communityB == x.communityB) shouldBe 1
    x.communityA.compareTo(x.communityB) should be < 0
    (x.coauthorEdgeCount, x.totalJointPublications) shouldBe (1L, 1L)
    (x.boundaryResearchersA, x.boundaryResearchersB) shouldBe (1L, 1L)
    x.representativeCoauthorEdgeIds should have size 1
  }

  test(
    "bridges: values computed by hand for the bridge endpoints, a clique member and an isolate"
  ) {
    val bs = table[BridgeMeasure](r1, OutputTable.BridgeMeasures, ok(OutputTable.BridgeMeasures))
      .map(b => b.researcherId -> b)
      .toMap
    bs.size shouldBe 16
    val a4 = bs(id("A4"))
    (a4.degree, a4.crossCommunityDegree, a4.distinctCommunitiesConnected) shouldBe (4L, 1L, 1L)
    a4.participationCoefficient shouldBe 0.375 +- 1e-9
    val b1 = bs(id("B1"))
    (b1.degree, b1.crossCommunityDegree, b1.distinctCommunitiesConnected) shouldBe (4L, 1L, 1L)
    b1.participationCoefficient shouldBe 0.375 +- 1e-9
    val a1 = bs(id("A1"))
    (a1.degree, a1.crossCommunityDegree, a1.distinctCommunitiesConnected) shouldBe (3L, 0L, 0L)
    a1.participationCoefficient shouldBe 0.0
    val d1 = bs(id("D1"))
    (d1.degree, d1.crossCommunityDegree) shouldBe (0L, 0L)
    d1.participationCoefficient shouldBe 0.0
    bs.values.foreach { b =>
      b.approximateBetweenness shouldBe None
      b.algorithm.limitations.exists(_.contains("No betweenness")) shouldBe true
    }
    a4.communityId shouldBe memberships.find(_.researcherId == id("A4")).get.communityId
    // the bridge is also in the researcher metrics rows
    val metrics =
      table[ResearcherMetrics](r1, OutputTable.ResearcherMetrics, ok(OutputTable.ResearcherMetrics))
        .map(m => m.researcherId -> m)
        .toMap
    metrics(id("A4")).communityId shouldBe Some(a4.communityId)
    metrics(id("A4")).bridge.get.value shouldBe 0.375 +- 1e-9
  }

  test("paths: found, bounded no-path, different components, canonical order and hop evidence") {
    val ev = table[PathEvidence](r1, OutputTable.PathEvidence, ok(OutputTable.PathEvidence))
    ev.size shouldBe 4
    def of(x: String, y: String): PathEvidence = {
      val (a, b) = canon(x, y)
      ev.find(e => e.researcherA == a && e.researcherB == b).get
    }
    val ab = of("A1", "B4")
    ab.status shouldBe PathStatus.Found
    ab.hopCount shouldBe Some(3)
    ab.maxHops shouldBe 3
    ab.nodeIds.toSet shouldBe Set("A1", "A4", "B1", "B4").map(id)
    ab.nodeIds.head shouldBe ab.researcherA
    ab.nodeIds.last shouldBe ab.researcherB
    ab.hops.size shouldBe 3
    ab.hops.foreach { h =>
      h.workIds should not be empty
      h.jointPublicationCount should be >= 1L
    }
    ab.pathHash shouldBe Some(scholarchain.core.ids.StableIds.pathHash(ab.nodeIds))
    ab.provenance.pipelineRunId shouldBe Fixture.SparkRun

    of("P1", "P4").status shouldBe PathStatus.Found
    of("P1", "P4").hopCount shouldBe Some(3)
    // 4 hops needed, bound is 3, same component: bounded no-path, NOT different components
    val p15 = of("P1", "P5")
    p15.status shouldBe PathStatus.NoPathWithinBound
    p15.hopCount shouldBe None
    p15.nodeIds shouldBe empty
    of("A1", "C1").status shouldBe PathStatus.DifferentComponents
    r1.manifest.counts("PATH_STATUS_FOUND") shouldBe 2L
    r1.manifest.counts("PATH_STATUS_NO_PATH_WITHIN_BOUND") shouldBe 1L
    r1.manifest.counts("PATH_STATUS_DIFFERENT_COMPONENTS") shouldBe 1L
    r1.manifest.counts("PATH_PAIRS_REJECTED") shouldBe 0L
  }

  test("path length estimates: the chain has mean 2.0, maximum 4 and 0.9 quantile 3.1") {
    val ests = table[PathLengthEstimate](
      r1,
      OutputTable.PathLengthEstimates,
      ok(OutputTable.PathLengthEstimates)
    )
    ests.size shouldBe 2 // components of size >= 3: {A,B} and the chain; C (2) and D1 (1) excluded
    val chain = ests.find(_.componentSize == 5L).get
    (chain.sampledSources, chain.sampledPairs, chain.maxObservedDistance) shouldBe (5L, 20L, 4)
    chain.averagePathLength shouldBe 2.0 +- 1e-9
    chain.effectiveDiameter shouldBe 3.1 +- 1e-9
    chain.percentile shouldBe 0.9
    val ab = ests.find(_.componentSize == 8L).get
    ab.sampledSources shouldBe 5L
    ab.maxObservedDistance should be <= 3
    ab.averagePathLength should (be >= 1.0 and be <= 3.0)
    ests.foreach(_.algorithm.approximation should not be empty)
  }

  test(
    "tie-breaking is deterministic: the diamond path goes through the smaller middle id, for any partitioning"
  ) {
    val diamond = Vector(
      team("S1", "S", "M1"),
      team("S2", "S", "M2"),
      team("T1", "M1", "T"),
      team("T2", "M2", "T")
    )
    val pairs = Some(Seq(("S", "T"), ("M1", "M2")))
    def nodes(r: RunResult): Map[(String, String), Vector[String]] =
      table[PathEvidence](r, OutputTable.PathEvidence, ok(OutputTable.PathEvidence))
        .map(e => (e.researcherA, e.researcherB) -> e.nodeIds)
        .toMap
    val one = nodes(run(diamond, pairs, 4, shuffle = 3))
    val two =
      nodes(run(diamond, pairs, 4, shuffle = 7, runId = "run-cccccccc-0000-4000-8000-000000000009"))
    one shouldBe two
    val (sa, sb) = canon("S", "T")
    val middle = Seq(id("M1"), id("M2")).min
    one((sa, sb)) shouldBe Vector(sa, middle, sb)
    val (ma, mb) = canon("M1", "M2")
    val end = Seq(id("S"), id("T")).min
    one((ma, mb)) shouldBe Vector(ma, end, mb)
  }

  test(
    "seeded pair selection is deterministic, within one component, and independent of partitioning"
  ) {
    val works = corpus1 ++ Vector(team("X1", "X", "Y", "Z"))
    def picked(r: RunResult): Set[(String, String)] =
      table[PathEvidence](r, OutputTable.PathEvidence, ok(OutputTable.PathEvidence))
        .map(e => (e.researcherA, e.researcherB))
        .toSet
    val one = run(works, None, 6, shuffle = 3)
    val two = run(works, None, 6, shuffle = 8, runId = "run-cccccccc-0000-4000-8000-00000000000a")
    picked(one) shouldBe picked(two)
    // components of size >= 3: {A,B}, {P chain}, {X,Y,Z}; three pairs per window selects all three
    picked(one).size shouldBe 3
    val ev = table[PathEvidence](one, OutputTable.PathEvidence, ok(OutputTable.PathEvidence))
    ev.foreach(_.status shouldBe PathStatus.Found)
    ev.foreach(_.algorithm.seed shouldBe Some(20261105L))
    one.manifest.status shouldBe SparkRunStatus.Completed
  }

  test("a pair with an unknown researcher or A = B is rejected, counted and reported") {
    val works = Vector(team("R1", "A", "B"))
    val r = run(works, Some(Seq(("A", "A"), ("A", "ZZZ"), ("A", "B"))), 3)
    r.manifest.counts("PATH_PAIRS_REJECTED") shouldBe 2L
    r.manifest.counts("PATH_PAIRS_REQUESTED") shouldBe 3L
    r.manifest.status shouldBe SparkRunStatus.CompletedWithInvariantFailures
    r.manifest.invariantFailures.map(_.invariant) shouldBe Vector("PATH_PAIR_REJECTED")
    table[PathEvidence](r, OutputTable.PathEvidence, ok(OutputTable.PathEvidence)).size shouldBe 1
  }

  // ---- jobs 9, 10, 11 ---------------------------------------------------------------------------

  private def tableAt[A: ReadWriter](
      r: RunResult,
      t: OutputTable,
      window: Option[String]
  ): Vector[A] =
    r.manifest.outputs
      .find(o => o.table == t && o.windowId == window)
      .toVector
      .flatMap(o => spark.read.parquet(o.uri).collect().toVector)
      .map(row =>
        Json
          .decode[A](ujson.write(JsonRows.toJson(OutputKinds.of(t).get.schema, row)))
          .fold(e => throw new AssertionError(e.message), identity)
      )

  test("graph export: node and edge tables with the hand-counted rows, linked to their sources") {
    val c = r1.manifest.counts
    c("GRAPH_NODES") shouldBe 25L // 16 researchers + 9 works
    c("GRAPH_AUTHORED_EDGES") shouldBe 21L // distinct (researcher, work) pairs
    val nodes = tableAt[GraphNode](r1, OutputTable.Nodes, None)
    nodes.size shouldBe 25
    nodes.count(_.nodeType == NodeType.Researcher) shouldBe 16
    nodes.count(_.nodeType == NodeType.Work) shouldBe 9
    nodes.foreach(_.provenance.pipelineRunId shouldBe Fixture.SparkRun)
    nodes
      .find(_.nodeId == id("A4"))
      .get
      .properties("identityPolicyVersion") shouldBe Fixture.ErPolicy
    val authored = tableAt[GraphEdge](r1, OutputTable.Edges, None)
    authored.size shouldBe 21
    authored.foreach { e =>
      e.edgeType shouldBe EdgeType.Authored
      e.supportingRecordIds.forall(_.startsWith("mnt:")) shouldBe true
    }
    val co = tableAt[GraphEdge](r1, OutputTable.Edges, Some(wid))
    co.size shouldBe 18
    co.foreach { e =>
      e.edgeType shouldBe EdgeType.CoauthoredWith
      e.properties.keySet should contain allOf (
        "coauthorEdgeId",
        "jointPublicationCount",
        "windowStartYear"
      )
      e.fromId.compareTo(e.toId) should be < 0
    }
    // one window only here, so no edge id is shared across window tables
    r1.manifest.counts("CHECK_GRAPH_EDGE_IDS_SHARED_ACROSS_WINDOWS_VIOLATIONS") shouldBe 0L
  }

  test("load manifests: four manifests with counts equal to the written Parquet counts") {
    val cfg = r1.manifest
    def read[A: ReadWriter](target: LoadTarget): A = {
      val p = SparkOutput
        .loadManifestPath(
          r1.manifestPath.split("/analytics/").head,
          target,
          cfg.graphPolicyVersion,
          cfg.runId
        )
        .toOption
        .get
      Json
        .decode[A](Files.readString(java.nio.file.Paths.get(p)))
        .fold(e => throw new AssertionError(e.message), identity)
    }
    val nep = read[NeptuneLoadManifest](LoadTarget.Neptune)
    nep.tables.map(_.table).toSet shouldBe Set(OutputTable.Nodes, OutputTable.Edges)
    nep.tables.find(_.table == OutputTable.Nodes).get.recordCount shouldBe 25L
    nep.windowIds shouldBe Vector(wid)
    val ddb = read[DynamoDbLoadManifest](LoadTarget.DynamoDb)
    ddb.tables.map(_.table).toSet should contain allOf (
      OutputTable.ResearcherMetrics,
      OutputTable.PathEvidence
    )
    val vec = read[S3VectorsLoadManifest](LoadTarget.S3Vectors)
    vec.tables.map(_.table).toSet shouldBe Set(OutputTable.SemanticSummaries)
    val s3 = read[S3LoadManifest](LoadTarget.S3)
    s3.tables.size shouldBe cfg.outputs.size
    // every manifest row count equals the count the Spark run manifest recorded for that table
    val byKey = cfg.outputs.map(o => (o.table, o.windowId) -> o.recordCount).toMap
    (nep.tables ++ ddb.tables ++ vec.tables ++ s3.tables).foreach(t =>
      byKey((t.table, t.windowId)) shouldBe t.recordCount
    )
    Seq(nep.graphName, ddb.tableName, vec.indexName, s3.bucketName).foreach { n =>
      n should not include ":"
      n should not include "arn"
    }
    nep.identityPolicyVersion shouldBe Fixture.ErPolicy
  }

  test("S3 Vectors manifest declares only filterable metadata some vector index can filter on") {
    val cfg = r1.manifest
    val p = SparkOutput
      .loadManifestPath(
        r1.manifestPath.split("/analytics/").head,
        LoadTarget.S3Vectors,
        cfg.graphPolicyVersion,
        cfg.runId
      )
      .toOption
      .get
    val vec = Json
      .decode[S3VectorsLoadManifest](Files.readString(java.nio.file.Paths.get(p)))
      .fold(e => throw new AssertionError(e.message), identity)
    // human decision 12: the two policy versions are no longer declared filterable
    vec.filterableMetadata shouldBe Vector("kind")
    vec.filterableMetadata shouldBe GraphExport.VectorFilterableMetadata
    vec.filterableMetadata should contain noneOf ("identityPolicyVersion", "graphPolicyVersion")
    // no declared name may be a VectorFilterField wire name that no index lists in filterFields
    // The consumer's rule (storage VectorMetadataCodec.checkDeclaredFilterable): every declared
    // name must be honoured by EVERY routed index, not by some index. Modules may not depend on
    // each other, so the producer-to-index name translation is restated here for the one name
    // the producer declares (`kind` is written as the `documentType` field).
    val translate: Map[String, Vector[VectorFilterField]] =
      Map("kind" -> Vector(VectorFilterField.DocumentType))
    val allIndexes = VectorIndexName.values.toVector
    val someIndexOnly = VectorFilterField.values.toVector.filter(f =>
      allIndexes.exists(_.filterFields.contains(f)) && !allIndexes.forall(
        _.filterFields.contains(f)
      )
    )
    val unhonouredEverywhere =
      VectorFilterField.values.toVector.filter(f => !allIndexes.exists(_.filterFields.contains(f)))
    unhonouredEverywhere.map(_.wire) should contain allOf (
      "identityPolicyVersion",
      "graphPolicyVersion"
    )
    someIndexOnly should not be empty // the weaker "some index" rule would differ from the strict one
    vec.filterableMetadata.foreach { name =>
      val fields = translate.getOrElse(
        name,
        fail(s"declared filterable name '$name' has no producer-to-index translation")
      )
      allIndexes.foreach { idx =>
        withClue(s"declared '$name' must be filterable on ${idx.wire}: ") {
          fields.foreach(f => idx.filterFields should contain(f))
        }
      }
    }
    // the policy versions stay on the manifest and on every summary as plain fields
    vec.identityPolicyVersion shouldBe Fixture.ErPolicy
    vec.graphPolicyVersion shouldBe cfg.graphPolicyVersion
    val summaries =
      tableAt[SemanticSummary](r1, OutputTable.SemanticSummaries, Some(wid)) ++
        tableAt[SemanticSummary](r1, OutputTable.SemanticSummaries, None)
    summaries should not be empty
    summaries.foreach { s =>
      s.identityPolicyVersion shouldBe Fixture.ErPolicy
      s.graphPolicyVersion shouldBe cfg.graphPolicyVersion
    }
  }

  test(
    "semantic summaries: counts, text only from computed facts, policy and unvalidated statement"
  ) {
    val c = r1.manifest.counts
    c("SEMANTIC_SUMMARIES_RESEARCHER_PROFILE") shouldBe 10L // top 10 of 16 by distinct coauthors
    c("SEMANTIC_SUMMARIES_COMMUNITY") shouldBe c("COMMUNITIES")
    // 4 path-evidence rows: 2 FOUND emitted, NO_PATH_WITHIN_BOUND and DIFFERENT_COMPONENTS dropped
    c(SemanticSummaries.PathCandidates) shouldBe 4L
    c("SEMANTIC_SUMMARIES_COLLABORATION_PATH") shouldBe 2L
    c(SemanticSummaries.PathDroppedNotFound) shouldBe 2L
    c("SEMANTIC_SUMMARIES_WORK") shouldBe 9L
    c(SemanticSummaries.WorkCandidates) shouldBe 9L
    c(SemanticSummaries.WorkDroppedNoYear) shouldBe 0L
    c("CHECK_SEMANTIC_COMMUNITY_AND_PATH_COUNT_VIOLATIONS") shouldBe 0L
    c("CHECK_SEMANTIC_WORK_COUNT_VIOLATIONS") shouldBe 0L
    c("SEMANTIC_TOPIC_SUMMARIES") shouldBe 0L
    val ws = tableAt[SemanticSummary](r1, OutputTable.SemanticSummaries, Some(wid))
    val all = ws ++ tableAt[SemanticSummary](r1, OutputTable.SemanticSummaries, None)
    all.size.toLong shouldBe c("SEMANTIC_SUMMARIES_RESEARCHER_PROFILE") + c(
      "SEMANTIC_SUMMARIES_COMMUNITY"
    ) +
      c("SEMANTIC_SUMMARIES_COLLABORATION_PATH") + c("SEMANTIC_SUMMARIES_WORK")
    all.foreach { s =>
      s.identityPolicyVersion shouldBe Fixture.ErPolicy
      s.facts should not be empty
      s.sourceRecordIds should not be empty
      s.generatorVersion shouldBe SemanticSummaries.GeneratorVersion
    }
    ws.foreach(_.text should include("has not been validated"))
    // profile, community and work facts appear verbatim in the text (path facts also name the status)
    all
      .filter(_.kind != SummaryKind.CollaborationPath)
      .foreach(s =>
        s.facts.filterNot(_._1 == "window").values.foreach(v => s.text should include(v))
      )
    val a4 = ws.find(s => s.kind == SummaryKind.ResearcherProfile && s.subjectId == id("A4")).get
    a4.facts("distinctCoauthorCount") shouldBe "4"
    a4.facts("participationCoefficient") shouldBe "0.3750"
    a4.text should include("4 distinct coauthors")
    a4.window.map(_.label) shouldBe Some("year-2020")
    a4.sourceRecordIds should contain(id("A4"))
    val path = ws.filter(_.kind == SummaryKind.CollaborationPath)
    path.size shouldBe 2
    path.map(p => (p.facts("researcherA"), p.facts("researcherB"))).toSet shouldBe
      Set(canon("A1", "B4"), canon("P1", "P4"))
    path.foreach { p =>
      p.facts("status") shouldBe "FOUND"
      p.facts("hopCount") shouldBe "3"
      p.text should include("3 hop(s)")
    }
    path.exists(_.text.contains("different connected components")) shouldBe false
    path.exists(_.text.contains("a longer path may exist")) shouldBe false
    val k1 = all.find(s => s.kind == SummaryKind.Work && s.subjectId == "dblp:conf/t/K1").get
    k1.facts("authorMentions") shouldBe "4"
    k1.window shouldBe None
    // deterministic: the text of a summary is a pure function of its facts (same id on a re-read)
    all.map(_.summaryId).distinct.size shouldBe all.size
  }

  test(
    "temporal deltas compare only consecutive comparable yearly windows and carry the limitation"
  ) {
    val wins = Vector(
      TimeWindow.yearly(2019),
      TimeWindow.yearly(2020),
      TimeWindow.yearly(2022),
      TimeWindow.range(2019, 2020, "r")
    )
    Temporal.windowPairs(wins).map((p, n, _) => (p, n)) shouldBe Vector(
      ("yearly-2019", "yearly-2020")
    )
    Temporal.windowPairs(wins).head._3 should include("year-in-closed-range-undated-excluded-v1")

    val corpus = Vector(
      team("T1", "A", "B", "C").copy(year = Some(2019)),
      team("T2", "D", "E").copy(year = Some(2019)),
      team("T3", "A", "B"),
      team("T4", "C", "F"),
      team("T5", "D", "E")
    )
    val dir = Fixture.tempDir("tmp")
    val in = Fixture.write(dir, corpus)
    val cfg = Fixture
      .config(
        in,
        dir.resolve("out"),
        Vector(
          TimeWindow.yearly(2019),
          TimeWindow.yearly(2020),
          TimeWindow.range(2019, 2020, "both")
        )
      )
      .copy(pathPairsPerWindow = 0)
    val r = AnalyticsRun.run(spark, cfg)
    r.manifest.status shouldBe SparkRunStatus.Completed
    r.manifest.counts("TEMPORAL_WINDOW_PAIRS") shouldBe 1L
    // 5 researchers in both windows (A B C D E), F arrives in 2020
    r.manifest.counts("TEMPORAL_2019_TO_2020_RESEARCHERS_IN_BOTH") shouldBe 5L

    // the frames themselves, rebuilt from the written Parquet of the two yearly windows
    def frame(t: OutputTable): org.apache.spark.sql.DataFrame =
      Seq("yearly-2019", "yearly-2020")
        .map(w =>
          spark.read
            .parquet(r.manifest.outputs.find(o => o.table == t && o.windowId.contains(w)).get.uri)
            .withColumn(JsonRows.WindowCol, org.apache.spark.sql.functions.lit(w))
        )
        .reduce(_.unionByName(_))
    val (deltas, summary) = Temporal.compute(
      spark,
      cfg.windows,
      frame(OutputTable.ResearcherMetrics),
      frame(OutputTable.BridgeMeasures),
      frame(OutputTable.Components).select("componentId", "size"),
      frame(OutputTable.CommunitySummaries).select("communityId", "size")
    )
    val rows = deltas.collect().map(d => d.getAs[String]("researcherId") -> d).toMap
    rows.size shouldBe 6
    def d(n: String) = rows(id(n))
    d("A").getAs[String]("presence") shouldBe "BOTH"
    d("A").getAs[Long]("deltaDistinctCoauthors") shouldBe -1L // 2 coauthors in 2019, 1 in 2020
    d("D").getAs[Long]("deltaDistinctCoauthors") shouldBe 0L
    d("F").getAs[String]("presence") shouldBe "NEXT_ONLY"
    d("F").isNullAt(d("F").fieldIndex("deltaDistinctCoauthors")) shouldBe true
    d("A").getAs[Double]("componentOverlap") shouldBe (2.0 / 3.0) +- 1e-9 // {A,B,C} vs {A,B}
    d("C").getAs[Double]("componentOverlap") shouldBe 0.25 +- 1e-9 // {A,B,C} vs {C,F}
    d("D").getAs[Double]("componentOverlap") shouldBe 1.0 +- 1e-9
    d("D").getAs[Double]("communityOverlap") shouldBe 1.0 +- 1e-9
    d("A").getAs[Double]("communityOverlap") should (be > 0.0 and be <= 1.0)
    deltas.collect().foreach(_.getAs[String]("limitation") should include("not tracked by id"))
    val sm = summary.collect().head
    (sm.getAs[Long]("inBoth"), sm.getAs[Long]("prevOnly"), sm.getAs[Long]("nextOnly")) shouldBe (
      5L,
      0L,
      1L
    )

    // ---- the exported tables (pair-scoped), through the core codec -----------------------------
    val key = "yearly-2019_yearly-2020"
    r.manifest.outputs
      .filter(_.table == OutputTable.TemporalDeltas)
      .map(_.windowId) shouldBe Vector(Some(key))
    r.manifest.outputs
      .filter(_.table == OutputTable.TemporalSummaries)
      .map(_.windowId) shouldBe Vector(Some(key))
    r.manifest.outputs.find(_.table == OutputTable.TemporalDeltas).get.uri should include(
      s"pair=$key"
    )
    val dRows = tableAt[WindowDelta](r, OutputTable.TemporalDeltas, Some(key))
    dRows.size shouldBe 6
    val a = dRows.find(_.researcherId == id("A")).get
    (a.presence, a.distinctCoauthorsDelta, a.componentSizePrevious, a.componentSizeNext) shouldBe
      (WindowPresence.Both, Some(-1L), Some(3L), Some(2L))
    a.componentOverlap.get shouldBe (2.0 / 3.0) +- 1e-9
    val f = dRows.find(_.researcherId == id("F")).get
    (f.presence, f.distinctCoauthorsDelta, f.componentSizePrevious, f.componentSizeNext) shouldBe
      (WindowPresence.NextOnly, None, None, Some(2L))
    dRows.foreach(_.limitations should not be empty)
    val pRows = tableAt[WindowPairSummary](r, OutputTable.TemporalSummaries, Some(key))
    pRows.size shouldBe 1
    (pRows.head.bothCount, pRows.head.prevOnlyCount, pRows.head.nextOnlyCount) shouldBe (5L, 0L, 1L)
    r.manifest.counts("TEMPORAL_DELTAS") shouldBe 6L
    r.manifest.counts("TEMPORAL_PAIR_SUMMARIES") shouldBe 1L

    // ---- manifests: pair tables only in the S3 manifest, both windows listed -------------------
    def manifestOf[A: ReadWriter](target: LoadTarget): A =
      Json
        .decode[A](
          Files.readString(
            java.nio.file.Paths.get(
              SparkOutput
                .loadManifestPath(cfg.outputRoot, target, cfg.graphPolicyVersion, cfg.runId)
                .toOption
                .get
            )
          )
        )
        .fold(e => throw new AssertionError(e.message), identity)
    val s3 = manifestOf[S3LoadManifest](LoadTarget.S3)
    s3.tables
      .filter(_.table.pairScoped)
      .map(t => (t.table, t.windowId, t.recordCount))
      .toSet shouldBe
      Set(
        (OutputTable.TemporalDeltas, Some(key), 6L),
        (OutputTable.TemporalSummaries, Some(key), 1L)
      )
    s3.windowIds should contain allOf ("yearly-2019", "yearly-2020")
    manifestOf[DynamoDbLoadManifest](LoadTarget.DynamoDb).tables
      .exists(_.table.pairScoped) shouldBe false
    manifestOf[NeptuneLoadManifest](LoadTarget.Neptune).tables
      .exists(_.table.pairScoped) shouldBe false
    manifestOf[S3VectorsLoadManifest](LoadTarget.S3Vectors).tables
      .exists(_.table.pairScoped) shouldBe false

    // ---- window-scoped graph edge ids: the same pair and works in two windows, two ids ---------
    val cf = (id("C"), id("F"))
    def cfEdge(window: String): GraphEdge = {
      val (lo, hi) = if (cf._1 < cf._2) cf else cf.swap
      tableAt[GraphEdge](r, OutputTable.Edges, Some(window))
        .find(e => e.fromId == lo && e.toId == hi)
        .get
    }
    val y = cfEdge("yearly-2020")
    val rg = cfEdge("range-2019-2020")
    y.supportingRecordIds shouldBe rg.supportingRecordIds // the same works in both windows
    y.edgeId should not be rg.edgeId
    r.manifest.counts("CHECK_GRAPH_EDGE_IDS_SHARED_ACROSS_WINDOWS_VIOLATIONS") shouldBe 0L
  }
}
