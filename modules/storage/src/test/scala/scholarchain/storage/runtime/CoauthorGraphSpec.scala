package scholarchain.storage.runtime

import org.scalatest.freespec.AnyFreeSpec
import org.scalatest.matchers.should.Matchers
import scholarchain.core.ids.StableIds
import scholarchain.core.json.Utf8Order
import scholarchain.core.model.{CoauthorEdge, GraphNode, Provenance}
import scholarchain.core.ports.*
import scholarchain.storage.load.LoadManifests
import scholarchain.storage.parquet.TableRowSources

/**
 * The graph read templates of the local store (NODE_BY_ID, COAUTHORS_OF_RESEARCHER,
 * COAUTHOR_EDGE_BETWEEN, WORKS_SUPPORTING_COAUTHOR_EDGE, SHORTEST_COAUTHOR_PATH), on the
 * hand-checkable [[KnownGraph]] (edges R1-R2, R1-R3, R2-R3, R3-R4, R4-R5), on a diamond for ties,
 * and, where the Phase 8 export is on the machine, on a real Spark export.
 */
final class CoauthorGraphSpec extends AnyFreeSpec with Matchers {
  import KnownGraph.*

  private val byId = Utf8Order.ordering
  private val store: GraphStorePort = new LocalAnalyticsGraphStore("scholarchain-graph", graphModel)

  private def read(
      query: GraphQueryName,
      limit: Int,
      params: (String, GraphValue)*
  ): StorageResult[GraphResult] =
    store.read(GraphRead.of(query, params.toMap, limit).fold(e => fail(e), identity))

  private def ok(r: StorageResult[GraphResult]): GraphResult = r.fold(e => fail(e.render), identity)
  private def t(v: String) = GraphValue.Text(v)

  private def pathRows(from: String, to: String, hops: Long, w: String = Window) =
    ok(
      read(
        GraphQueryName.ShortestCoauthorPath,
        1,
        "fromResearcherId" -> t(from),
        "toResearcherId" -> t(to),
        "windowId" -> t(w),
        "maxHops" -> GraphValue.Integral(hops)
      )
    )

  private def nodesOf(row: GraphRow) = row.text("nodeIds").get.split(" ").toVector
  private def edgesOf(row: GraphRow) = row.text("edgeIds").get.split(" ").toVector

  // ---- NODE_BY_ID ------------------------------------------------------------------------------

  "NODE_BY_ID" - {
    "finds a node with its label, content hash, run and provenance depth" in {
      val res = ok(read(GraphQueryName.NodeById, 1, "nodeId" -> t(R1)))
      res.truncated shouldBe false
      res.rows.size shouldBe 1
      val row = res.rows.head
      row.text("nodeId") shouldBe Some(R1)
      row.text("nodeLabel") shouldBe Some("Known Researcher 1")
      row.text("contentHash").get should startWith("sha256:")
      row.text("provenanceDepth") shouldBe Some("RECORD")
    }

    "carries the pipeline run and the source records of the node" in {
      val row = ok(read(GraphQueryName.NodeById, 1, "nodeId" -> t(R2))).rows.head
      row.text("sourceRunId") shouldBe Some(Prov.pipelineRunId)
      row.text("sourceRecordIds").get.split(" ").toVector should not be empty
    }

    "answers an unknown well-formed identifier with no row" in {
      val unknown = StableIds.unsafe(StableIds.scholarChainResearcherId(IdentityPolicy, "nobody"))
      ok(read(GraphQueryName.NodeById, 1, "nodeId" -> t(unknown))).rows shouldBe empty
    }

    "answers a malformed identifier with no row, never an error or a guess" in {
      ok(read(GraphQueryName.NodeById, 1, "nodeId" -> t("not-an-id"))).rows shouldBe empty
      ok(read(GraphQueryName.NodeById, 1, "nodeId" -> t(""))).rows shouldBe empty
    }

    "refuses a parameter of the wrong kind" in {
      GraphRead
        .of(GraphQueryName.NodeById, Map("nodeId" -> GraphValue.Integral(1L)), 1)
        .isLeft shouldBe true
    }
  }

  // ---- COAUTHORS_OF_RESEARCHER -----------------------------------------------------------------

  "COAUTHORS_OF_RESEARCHER" - {
    def coauthors(r: String, limit: Int = 100, w: String = Window) =
      ok(
        read(
          GraphQueryName.CoauthorsOfResearcher,
          limit,
          "researcherId" -> t(r),
          "windowId" -> t(w)
        )
      )

    "lists the coauthors in unsigned UTF-8 order with the edge columns" in {
      val res = coauthors(R3)
      res.rows.flatMap(_.text("coauthorId")) shouldBe Vector(R1, R2, R4).sorted(using byId)
      res.rows.foreach { r =>
        r.integral("jointPublicationCount") shouldBe Some(1L)
        r.integral("firstCollaborationYear") shouldBe Some(2024L)
        r.integral("lastCollaborationYear") shouldBe Some(2024L)
        r.text("evidencePointer") shouldBe Some("inline:1")
      }
    }

    "sees an edge from both endpoints, with the same edge identifier" in {
      val fromR4 = coauthors(R4).rows.find(_.text("coauthorId").contains(R3)).get
      val fromR3 = coauthors(R3).rows.find(_.text("coauthorId").contains(R4)).get
      fromR4.text("edgeId") shouldBe fromR3.text("edgeId")
      fromR3.text("edgeId") shouldBe Some(CrossEdgeId)
    }

    "carries the source run and the source records of every edge" in {
      coauthors(R3).rows.foreach { r =>
        r.text("sourceRunId") shouldBe Some(Prov.pipelineRunId)
        r.text("sourceRecordIds").get.split(" ").toVector should not be empty
      }
    }

    "bounds the rows and reports truncation" in {
      val res = coauthors(R3, limit = 2)
      res.rows.size shouldBe 2
      res.truncated shouldBe true
      coauthors(R3, limit = 3).truncated shouldBe false
    }

    "answers an unknown researcher, or another window, with no rows" in {
      coauthors(StableIds.unsafe(StableIds.scholarChainResearcherId(IdentityPolicy, "x"))).rows
        .shouldBe(empty)
      coauthors(R3, w = "yearly-1999").rows shouldBe empty
    }
  }

  // ---- the edge templates the path presentation needs -------------------------------------------

  "COAUTHOR_EDGE_BETWEEN and WORKS_SUPPORTING_COAUTHOR_EDGE" - {
    "answer one edge, from either order of the endpoints, and its supporting work" in {
      def between(a: String, b: String) =
        ok(
          read(
            GraphQueryName.CoauthorEdgeBetween,
            1,
            "researcherIdA" -> t(a),
            "researcherIdB" -> t(b),
            "windowId" -> t(Window)
          )
        )
      between(R3, R4).rows.head.text("edgeId") shouldBe Some(CrossEdgeId)
      between(R4, R3).rows.head.text("edgeId") shouldBe Some(CrossEdgeId)
      between(R3, R4).rows.head.integral("windowStartYear") shouldBe Some(2024L)
      between(R3, R4).rows.head.text("sourceRunId") shouldBe Some(Prov.pipelineRunId)
      between(R1, R4).rows shouldBe empty
      val works =
        ok(read(GraphQueryName.WorksSupportingCoauthorEdge, 10, "edgeId" -> t(CrossEdgeId)))
      works.rows.flatMap(_.text("workId")) shouldBe Vector(workOf(R3, R4))
      works.rows.head.text("sourceRunId") shouldBe Some(Prov.pipelineRunId)
      ok(read(GraphQueryName.WorksSupportingCoauthorEdge, 10, "edgeId" -> t("ce:none"))).rows
        .shouldBe(empty)
    }
  }

  // ---- SHORTEST_COAUTHOR_PATH ------------------------------------------------------------------

  "SHORTEST_COAUTHOR_PATH" - {
    "finds a direct coauthor in one hop, with the node, the edge and the run" in {
      val row = pathRows(R3, R4, 3).rows.head
      nodesOf(row) shouldBe Vector(R3, R4)
      edgesOf(row) shouldBe Vector(CrossEdgeId)
      row.integral("hops") shouldBe Some(1L)
      row.text("sourceRunId") shouldBe Some(Prov.pipelineRunId)
      row.text("sourceRunIds") shouldBe Some(Prov.pipelineRunId)
    }

    "finds a path of several hops whose edges are the real edges of the graph" in {
      val row = pathRows(R1, R5, 3).rows.head
      nodesOf(row) shouldBe Vector(R1, R3, R4, R5)
      row.integral("hops") shouldBe Some(3L)
      edgesOf(row).size shouldBe 3
      edgesOf(row).zip(nodesOf(row).zip(nodesOf(row).drop(1))).foreach { case (edge, (a, b)) =>
        edge shouldBe coauthorEdge(a, b).edgeId
      }
    }

    "is bounded by maxHops: not found below the distance, found at it" in {
      pathRows(R1, R5, 2).rows shouldBe empty
      pathRows(R1, R5, 3).rows.size shouldBe 1
      pathRows(R2, R4, 1).rows shouldBe empty
      pathRows(R2, R4, 2).rows.size shouldBe 1
    }

    "answers no row for an unknown endpoint or another window" in {
      val nobody = StableIds.unsafe(StableIds.scholarChainResearcherId(IdentityPolicy, "nobody"))
      pathRows(R1, nobody, 3).rows shouldBe empty
      pathRows(R1, R5, 3, w = "yearly-1999").rows shouldBe empty
    }

    "refuses a hop bound outside [1, 8] and identical endpoints" in {
      def attempt(from: String, to: String, hops: Long) =
        read(
          GraphQueryName.ShortestCoauthorPath,
          1,
          "fromResearcherId" -> t(from),
          "toResearcherId" -> t(to),
          "windowId" -> t(Window),
          "maxHops" -> GraphValue.Integral(hops)
        )
      attempt(R1, R5, 0).isLeft shouldBe true
      attempt(R1, R5, 9).isLeft shouldBe true
      attempt(R1, R5, 8).isRight shouldBe true
      attempt(R1, R1, 3).isLeft shouldBe true
    }

    "is symmetric in length and deterministic across repeated reads" in {
      pathRows(R5, R1, 3).rows.head.integral("hops") shouldBe Some(3L)
      pathRows(R5, R1, 3).rows.head shouldBe pathRows(R5, R1, 3).rows.head
      nodesOf(pathRows(R5, R1, 3).rows.head) shouldBe Vector(R5, R4, R3, R1)
    }

    "breaks a tie between equal-length paths by the smaller node identifier sequence" in {
      val s = All.sorted(using byId)
      // s0-s1-s3 and s0-s2-s3 are both shortest; the smaller middle identifier s1 must win.
      val diamond = Vector((s(0), s(1)), (s(0), s(2)), (s(1), s(3)), (s(2), s(3)))
      val built = AnalyticsReadModel
        .build(AnalyticsTables(coauthorEdges = diamond.map((a, b) => coauthorEdge(a, b))))
        .fold(e => fail(e), identity)
      val tied = new LocalAnalyticsGraphStore("scholarchain-graph", built)
      val result = tied
        .read(
          GraphRead
            .of(
              GraphQueryName.ShortestCoauthorPath,
              Map(
                "fromResearcherId" -> t(s(0)),
                "toResearcherId" -> t(s(3)),
                "windowId" -> t(Window),
                "maxHops" -> GraphValue.Integral(4L)
              ),
              1
            )
            .fold(e => fail(e), identity)
        )
        .fold(e => fail(e.render), identity)
      nodesOf(result.rows.head) shouldBe Vector(s(0), s(1), s(3))
      // repeated and from a fresh build: the same answer
      val again = new LocalAnalyticsGraphStore(
        "scholarchain-graph",
        AnalyticsReadModel
          .build(
            AnalyticsTables(coauthorEdges = diamond.reverse.map((a, b) => coauthorEdge(a, b)))
          )
          .fold(e => fail(e), identity)
      )
      again.read(
        GraphRead
          .of(
            GraphQueryName.ShortestCoauthorPath,
            Map(
              "fromResearcherId" -> t(s(0)),
              "toResearcherId" -> t(s(3)),
              "windowId" -> t(Window),
              "maxHops" -> GraphValue.Integral(4L)
            ),
            1
          )
          .fold(e => fail(e), identity)
      ) shouldBe Right(result)
    }

    "reports the run of every hop when the edges come from different runs" in {
      val other: Provenance = Prov.copy(pipelineRunId = scholarchain.core.Fixtures.LoadRunId)
      other.pipelineRunId should not be Prov.pipelineRunId
      val edges = Vector(coauthorEdge(R1, R3), coauthorEdge(R3, R4, other))
      val m = AnalyticsReadModel
        .build(AnalyticsTables(coauthorEdges = edges))
        .fold(e => fail(e), identity)
      val row = new LocalAnalyticsGraphStore("scholarchain-graph", m)
        .read(
          GraphRead
            .of(
              GraphQueryName.ShortestCoauthorPath,
              Map(
                "fromResearcherId" -> t(R1),
                "toResearcherId" -> t(R4),
                "windowId" -> t(Window),
                "maxHops" -> GraphValue.Integral(3L)
              ),
              1
            )
            .fold(e => fail(e), identity)
        )
        .fold(e => fail(e.render), identity)
        .rows
        .head
      row.text("sourceRunIds") shouldBe Some(s"${Prov.pipelineRunId} ${other.pipelineRunId}")
    }
  }

  // ---- brute-force tie-break reference ------------------------------------------------------------

  "the path is the lexicographically smallest of ALL shortest paths" - {
    def rid(i: Int) =
      StableIds.unsafe(StableIds.scholarChainResearcherId(IdentityPolicy, s"rnd:$i"))

    def storeFor(pairs: Vector[(String, String)]): GraphStorePort = {
      val es = pairs.zipWithIndex.map { case ((a, b), i) =>
        coauthorEdge(a, b, work = Some(s"dblp:conf/known/Wr$i"))
      }
      new LocalAnalyticsGraphStore(
        "scholarchain-graph",
        AnalyticsReadModel.build(AnalyticsTables(coauthorEdges = es)).fold(e => fail(e), identity)
      )
    }

    def viaStore(st: GraphStorePort, a: String, b: String, bound: Long): Option[Vector[String]] =
      ok(
        st.read(
          GraphRead
            .of(
              GraphQueryName.ShortestCoauthorPath,
              Map(
                "fromResearcherId" -> t(a),
                "toResearcherId" -> t(b),
                "windowId" -> t(Window),
                "maxHops" -> GraphValue.Integral(bound)
              ),
              1
            )
            .fold(e => fail(e), identity)
        )
      ).rows.headOption.map(nodesOf)

    // every simple path of minimal length, by exhaustive depth-first enumeration
    def reference(
        adj: Map[String, Set[String]],
        a: String,
        b: String,
        bound: Int
    ): Option[Vector[String]] = {
      var best = Vector.empty[Vector[String]]
      var bestLen = Int.MaxValue
      def dfs(path: Vector[String]): Unit = {
        val n = path.last
        if (n == b) {
          if (path.size < bestLen) { bestLen = path.size; best = Vector(path) }
          else if (path.size == bestLen) best :+= path
        } else if (path.size - 1 < bound && path.size < bestLen)
          adj.getOrElse(n, Set.empty).filterNot(path.contains).foreach(m => dfs(path :+ m))
      }
      dfs(Vector(a))
      def lt(x: Vector[String], y: Vector[String]) =
        x.zip(y).collectFirst { case (p, q) if p != q => Utf8Order.lt(p, q) }.getOrElse(false)
      best.sortWith(lt).headOption
    }

    "on seeded random graphs, for every ordered pair and bound" in {
      var compared = 0
      var tied = 0
      (1 to 25).foreach { seed =>
        val rnd = new scala.util.Random(seed)
        val ids = (0 until 7).toVector.map(rid)
        val pairs = (for {
          i <- ids.indices
          j <- i + 1 until ids.size
          if rnd.nextDouble() < 0.4
        } yield (ids(i), ids(j))).toVector
        val adj = pairs
          .flatMap((a, b) => Vector(a -> b, b -> a))
          .groupMap(_._1)(_._2)
          .view
          .mapValues(_.toSet)
          .toMap
        val st = storeFor(pairs)
        for (a <- ids; b <- ids if a != b; bound <- Vector(1, 2, 3, 5)) {
          val expected = reference(adj, a, b, bound)
          withClue(s"seed $seed $a -> $b within $bound: ") {
            viaStore(st, a, b, bound.toLong) shouldBe expected
          }
          compared += 1
          if (expected.exists(_.size > 2)) tied += 1
        }
      }
      info(s"compared $compared (pair, bound) cases on 25 seeded graphs; $tied multi-hop")
      tied should be > 0
    }

    "on the crossing tie s0-sA-sX-t versus s0-sB-sY-t with sA < sB and sY < sX" in {
      val v = (0 until 6).toVector.map(rid).sorted(using byId)
      val (s0, sA, sB, sY, sX, tt) = (v(0), v(1), v(2), v(3), v(4), v(5))
      val st = storeFor(
        Vector((s0, sA), (s0, sB), (sA, sX), (sB, sY), (sX, tt), (sY, tt))
      )
      viaStore(st, s0, tt, 4L) shouldBe Some(Vector(s0, sA, sX, tt))
      viaStore(st, tt, s0, 4L) shouldBe Some(Vector(tt, sY, sB, s0))
    }
  }

  // ---- conformance with a reference graph shaped like the services ExplorableGraph fixture ---------

  "conformance" - {
    // A reference answering NODE_BY_ID and COAUTHORS_OF_RESEARCHER from plain maps of rows (the
    // shape of the services test fixture ExplorableGraph) and shortest paths by an independent
    // all-pairs search, written without the production code.
    val refNodes: Map[String, GraphRow] = All.map { r =>
      r -> GraphRow(
        Map(
          "nodeId" -> t(r),
          "nodeLabel" -> t(nodes.find(_.nodeId == r).get.label),
          "sourceRunId" -> t(Prov.pipelineRunId)
        )
      )
    }.toMap
    val refAdj: Map[String, Vector[String]] = All.map { r =>
      r -> Edges
        .collect { case (a, b) if a == r => b; case (a, b) if b == r => a }
        .sorted(using byId)
    }.toMap

    def refDistance(from: String, to: String): Option[Int] = {
      var dist = Map(from -> 0)
      var queue = Vector(from)
      while (queue.nonEmpty) {
        val n = queue.head
        queue = queue.tail
        refAdj(n).filterNot(dist.contains).foreach { m =>
          dist += m -> (dist(n) + 1)
          queue :+= m
        }
      }
      dist.get(to)
    }

    "agrees with the reference on node answers where both exist" in {
      All.foreach { r =>
        val row = ok(read(GraphQueryName.NodeById, 1, "nodeId" -> t(r))).rows.head
        refNodes(r).values.foreach((k, v) => row.values(k) shouldBe v)
      }
    }

    "agrees with the reference on neighbours where both exist" in {
      All.foreach { r =>
        val rows = ok(
          read(
            GraphQueryName.CoauthorsOfResearcher,
            100,
            "researcherId" -> t(r),
            "windowId" -> t(Window)
          )
        ).rows
        rows.flatMap(_.text("coauthorId")) shouldBe refAdj(r)
      }
    }

    "agrees with the reference on path existence and length for every ordered pair" in {
      for (a <- All; b <- All if a != b; bound <- 1 to 4) {
        val expected = refDistance(a, b).filter(_ <= bound)
        val rows = pathRows(a, b, bound.toLong).rows
        withClue(s"$a -> $b within $bound: ") {
          rows.headOption.flatMap(_.integral("hops")).map(_.toInt) shouldBe expected
        }
      }
    }
  }

  // ---- the export tables ---------------------------------------------------------------------------

  "the model build" - {
    def refusedRead(st: GraphStorePort, q: GraphQueryName, p: (String, GraphValue)*) =
      st.read(GraphRead.of(q, p.toMap, 5).fold(e => fail(e), identity)).left.map(_.kind)
    def storeOf(m: AnalyticsReadModel) = new LocalAnalyticsGraphStore("scholarchain-graph", m)

    "one invalid edge refuses the graph only: the model builds and the eight queries still answer" in {
      val bad: CoauthorEdge = coauthorEdge(R1, R2).copy(jointPublicationCount = 0L)
      val m = AnalyticsReadModel
        .build(graphTables.copy(coauthorEdges = coauthorEdges :+ bad))
        .fold(e => fail(e), identity)
      m.graph.refusal.exists(_.contains("invalid")) shouldBe true
      m.diagnostics(AnalyticsReadModel.GraphRefused) shouldBe 1L
      refusedRead(storeOf(m), GraphQueryName.NodeById, "nodeId" -> t(R1)) shouldBe
        Left(StorageErrorKind.InvalidRequest)
      storeOf(m)
        .read(
          GraphRead
            .of(GraphQueryName.ComponentSummaryByWindow, Map("windowId" -> t(Window)), 1)
            .fold(e => fail(e), identity)
        )
        .fold(e => fail(e.render), _.rows.size) shouldBe 1
      graphModel.diagnostics(AnalyticsReadModel.GraphRefused) shouldBe 0L
    }

    "an invalid node refuses the graph only" in {
      val bad: GraphNode = nodes.head.copy(label = " ")
      val m = AnalyticsReadModel
        .build(graphTables.copy(nodes = nodes.tail :+ bad))
        .fold(e => fail(e), identity)
      m.graph.refusal.isDefined shouldBe true
      m.diagnostics(AnalyticsReadModel.GraphRefused) shouldBe 1L
    }

    "identical rows repeated across table references are one row (NODES referenced twice)" in {
      val m = AnalyticsReadModel
        .build(
          graphTables.copy(
            nodes = nodes ++ nodes,
            coauthorEdges = coauthorEdges ++ coauthorEdges
          )
        )
        .fold(e => fail(e), identity)
      m.graph.refusal shouldBe None
      m.graph.nodeCount shouldBe nodes.size
      m.graph.edgeCount shouldBe coauthorEdges.size
      m.diagnostics(AnalyticsReadModel.GraphRefused) shouldBe 0L
      ok(
        new LocalAnalyticsGraphStore("scholarchain-graph", m)
          .read(
            GraphRead
              .of(GraphQueryName.NodeById, Map("nodeId" -> t(R1)), 5)
              .fold(e => fail(e), identity)
          )
      ).rows.size shouldBe 1
    }

    "two different rows under one identifier refuse the graph" in {
      val clash: GraphNode = nodes.head.copy(label = "Another Name")
      val m = AnalyticsReadModel
        .build(graphTables.copy(nodes = nodes :+ clash))
        .fold(e => fail(e), identity)
      m.graph.refusal.exists(_.contains("more than once")) shouldBe true
      val other = coauthorEdge(R1, R2, work = Some("dblp:conf/known/Wother"))
      AnalyticsReadModel
        .build(graphTables.copy(coauthorEdges = coauthorEdges :+ other))
        .fold(e => fail(e), _.graph.refusal.isDefined) shouldBe true
    }

    "only the NODES table loaded: node reads answer, edge reads are refused" in {
      val m = AnalyticsReadModel
        .build(tables.copy(nodes = nodes))
        .fold(e => fail(e), identity)
      ok(
        new LocalAnalyticsGraphStore("scholarchain-graph", m)
          .read(
            GraphRead
              .of(GraphQueryName.NodeById, Map("nodeId" -> t(R1)), 1)
              .fold(e => fail(e), identity)
          )
      ).rows.size shouldBe 1
      val st = storeOf(m)
      refusedRead(
        st,
        GraphQueryName.CoauthorsOfResearcher,
        "researcherId" -> t(R1),
        "windowId" -> t(Window)
      ) shouldBe Left(StorageErrorKind.InvalidRequest)
      refusedRead(
        st,
        GraphQueryName.ShortestCoauthorPath,
        "fromResearcherId" -> t(R1),
        "toResearcherId" -> t(R2),
        "windowId" -> t(Window),
        "maxHops" -> GraphValue.Integral(2L)
      ) shouldBe Left(StorageErrorKind.InvalidRequest)
    }

    "only the COAUTHOR_EDGES table loaded: edge reads answer, node reads are refused" in {
      val m = AnalyticsReadModel
        .build(tables.copy(coauthorEdges = coauthorEdges))
        .fold(e => fail(e), identity)
      val st = storeOf(m)
      refusedRead(st, GraphQueryName.NodeById, "nodeId" -> t(R1)) shouldBe
        Left(StorageErrorKind.InvalidRequest)
      ok(
        st.read(
          GraphRead
            .of(
              GraphQueryName.CoauthorsOfResearcher,
              Map("researcherId" -> t(R3), "windowId" -> t(Window)),
              10
            )
            .fold(e => fail(e), identity)
        )
      ).rows.size shouldBe 3
    }

    "edges of another graph policy than the analytic tables refuse the graph" in {
      val foreign = coauthorEdge(R1, R2, policy = "graph-v2")
      CoauthorGraph
        .build(Vector(foreign), Vector.empty, Some(GraphPolicy))
        .left
        .exists(
          _.contains("graph policy")
        ) shouldBe true
      CoauthorGraph.build(Vector(foreign), Vector.empty, Some("graph-v2")).isRight shouldBe true
      val m = AnalyticsReadModel
        .build(tables.copy(coauthorEdges = Vector(foreign)))
        .fold(e => fail(e), identity)
      m.graph.refusal.exists(_.contains("graph policy")) shouldBe true
      m.diagnostics(AnalyticsReadModel.GraphRefused) shouldBe 1L
    }

    "a delegate still receives NODE_BY_ID when the tables are loaded" in {
      val seen = new java.util.concurrent.atomic.AtomicInteger(0)
      val delegate = new GraphStorePort {
        def graphName = "scholarchain-graph"
        def read(r: GraphRead): StorageResult[GraphResult] = {
          seen.incrementAndGet()
          Right(GraphResult(r.query, Vector(GraphRow(Map("nodeId" -> t("from-delegate")))), false))
        }
        def upsertNodes(n: Vector[GraphNode]) = fail("not used")
        def upsertEdges(e: Vector[scholarchain.core.model.GraphEdge]) = fail("not used")
      }
      val composed = new LocalAnalyticsGraphStore("scholarchain-graph", graphModel, Some(delegate))
      val row = ok(
        composed.read(
          GraphRead
            .of(GraphQueryName.NodeById, Map("nodeId" -> t(R1)), 1)
            .fold(e => fail(e), identity)
        )
      ).rows.head
      row.text("nodeId") shouldBe Some("from-delegate")
      seen.get shouldBe 1
    }

    "a disconnected graph and a second window do not leak into a path" in {
      val extra = coauthorEdge(R1, R5, windowStart = 2023)
      val m = AnalyticsReadModel
        .build(graphTables.copy(coauthorEdges = coauthorEdges :+ extra))
        .fold(e => fail(e), identity)
      m.graph.refusal shouldBe None
      def hops(w: String, a: String, b: String, h: Long) =
        ok(
          storeOf(m).read(
            GraphRead
              .of(
                GraphQueryName.ShortestCoauthorPath,
                Map(
                  "fromResearcherId" -> t(a),
                  "toResearcherId" -> t(b),
                  "windowId" -> t(w),
                  "maxHops" -> GraphValue.Integral(h)
                ),
                1
              )
              .fold(e => fail(e), identity)
          )
        ).rows.headOption.flatMap(_.integral("hops"))
      hops("range-2023-2025", R1, R5, 3L) shouldBe Some(1L)
      hops(Window, R1, R5, 3L) shouldBe Some(3L)
      // in the second window only R1 and R5 are connected
      hops("range-2023-2025", R1, R3, 8L) shouldBe None
    }

    "a read missing a parameter is refused by the graph itself" in {
      graphModel.graph
        .select(GraphQueryName.CoauthorsOfResearcher, Map("researcherId" -> t(R1)), 5)
        .isLeft shouldBe true
      graphModel.graph
        .select(
          GraphQueryName.ShortestCoauthorPath,
          Map(
            "fromResearcherId" -> t(R1),
            "toResearcherId" -> t(R2),
            "windowId" -> t(Window)
          ),
          1
        )
        .isLeft shouldBe true
    }

    "without the two tables the graph templates are refused as before, and the eight are unchanged" in {
      val bare = AnalyticsReadModel
        .build(tables)
        .fold(e => fail(e), identity)
      bare.graph.isLoaded shouldBe false
      val bareStore = new LocalAnalyticsGraphStore("scholarchain-graph", bare)
      bareStore
        .read(
          GraphRead
            .of(GraphQueryName.NodeById, Map("nodeId" -> t(R1)), 1)
            .fold(e => fail(e), identity)
        )
        .left
        .map(_.kind) shouldBe Left(StorageErrorKind.InvalidRequest)
      bareStore
        .read(
          GraphRead
            .of(
              GraphQueryName.ComponentSummaryByWindow,
              Map("windowId" -> t(Window)),
              1
            )
            .fold(e => fail(e), identity)
        )
        .fold(e => fail(e.render), _.rows.size) shouldBe 1
    }

    "other templates stay refused without a delegate" in {
      read(GraphQueryName.EdgeById, 1, "edgeId" -> t(CrossEdgeId)).isLeft shouldBe true
    }
  }

  // ---- a real Spark export (read in place, nothing copied into the repository) ----------------------

  "on the Phase 8 DBLP 1k Spark export" - {
    val sourceRunId = "run-8d1e2f3a-0301-4000-8000-000000000301"
    val loadDirectory = new java.io.File(
      "target/phase8-spark/dblp-1000/analytics/v1/_load/graph=graph-v1-er-researcher-v1/" +
        s"run=$sourceRunId"
    ).getAbsoluteFile

    lazy val loaded: AnalyticsExport.Loaded = {
      val manifests = LoadManifests
        .readAll(loadDirectory.getAbsolutePath)
        .fold(e => fail(s"the manifests did not read: ${e.render}"), identity)
      AnalyticsExport
        .read(new TableRowSources(), sourceRunId, manifests.s3.tables)
        .fold(e => fail(e.render), identity)
    }
    def requireExport(): Unit =
      if (!loadDirectory.isDirectory)
        cancel("the Phase 8 DBLP 1k export is not on this machine; this test runs only where it is")

    "serves nodes, neighbours and paths with provenance, agreeing with an independent search" in {
      requireExport()
      loaded.rowsRejected shouldBe 0L
      loaded.tables.coauthorEdges should not be empty
      loaded.tables.nodes should not be empty
      val m = AnalyticsReadModel.build(loaded.tables).fold(e => fail(e), identity)
      val real = new LocalAnalyticsGraphStore("scholarchain-graph", m)
      info(
        s"edges=${loaded.tables.coauthorEdges.size}, nodes=${loaded.tables.nodes.size}, " +
          s"graph windows=${m.graph.windowIds.size}"
      )

      // the window with the most edges
      val (window, edgesOfWindow) = loaded.tables.coauthorEdges
        .groupBy(e => CoauthorGraph.windowIdOf(e).fold(x => fail(x), identity))
        .maxBy(_._2.size)
      val adj: Map[String, Vector[String]] = edgesOfWindow
        .flatMap(e => Vector(e.researcherA -> e.researcherB, e.researcherB -> e.researcherA))
        .groupMap(_._1)(_._2)
        .view
        .mapValues(_.distinct.sorted(using byId))
        .toMap
      info(s"window $window has ${edgesOfWindow.size} edges and ${adj.size} researchers")

      def run(q: GraphQueryName, limit: Int, p: (String, GraphValue)*) =
        real
          .read(GraphRead.of(q, p.toMap, limit).fold(e => fail(e), identity))
          .fold(e => fail(e.render), identity)

      // nodes and neighbours
      val sample = adj.keys.toVector.sorted(using byId).take(25)
      sample.foreach { r =>
        val node = run(GraphQueryName.NodeById, 1, "nodeId" -> t(r))
        node.rows.size shouldBe 1
        node.rows.head.text("sourceRunId") shouldBe Some(sourceRunId)
        node.rows.head.text("sourceRecordIds").get should not be empty
        val co =
          run(
            GraphQueryName.CoauthorsOfResearcher,
            1000,
            "researcherId" -> t(r),
            "windowId" -> t(window)
          )
        co.rows.flatMap(_.text("coauthorId")) shouldBe adj(r)
        co.rows.foreach(_.text("sourceRunId") shouldBe Some(sourceRunId))
      }

      // paths: every sampled pair agrees with an independent BFS on existence and length
      def dist(from: String, to: String, bound: Int): Option[Int] = {
        var seen = Set(from)
        var frontier = Vector(from)
        var d = 0
        while (frontier.nonEmpty && d < bound && !seen(to)) {
          frontier = frontier.flatMap(adj.getOrElse(_, Vector.empty)).distinct.filterNot(seen)
          seen ++= frontier
          d += 1
        }
        if (seen(to)) Some(d) else None
      }
      var found, absent = 0
      var maxHopsSeen = 0
      def reachable(from: String, bound: Int): Map[String, Int] = {
        var d = Map(from -> 0)
        var frontier = Vector(from)
        var depth = 0
        while (frontier.nonEmpty && depth < bound) {
          depth += 1
          frontier = frontier.flatMap(adj.getOrElse(_, Vector.empty)).distinct.filterNot(d.contains)
          frontier.foreach(n => d += n -> depth)
        }
        d
      }
      val hubs = adj.toVector
        .sortWith((x, y) =>
          if (x._2.size != y._2.size) x._2.size > y._2.size else Utf8Order.lt(x._1, y._1)
        )
        .take(4)
        .map(_._1)
      for (a <- hubs) {
        val reach = reachable(a, 6)
        val targets = reach.toVector
          .filter(_._2 >= 1)
          .sortWith((x, y) => if (x._2 != y._2) x._2 < y._2 else Utf8Order.lt(x._1, y._1))
        val picked = (targets.take(3) ++ targets.takeRight(3)).map(_._1).distinct ++
          sample.filterNot(reach.contains).take(2)
        for (b <- picked) {
          val res = run(
            GraphQueryName.ShortestCoauthorPath,
            1,
            "fromResearcherId" -> t(a),
            "toResearcherId" -> t(b),
            "windowId" -> t(window),
            "maxHops" -> GraphValue.Integral(6L)
          )
          res.rows.headOption.flatMap(_.integral("hops")).map(_.toInt) shouldBe dist(a, b, 6)
          res.rows.headOption.foreach { r =>
            nodesOf(r).head shouldBe a
            nodesOf(r).last shouldBe b
            nodesOf(r).zip(nodesOf(r).drop(1)).foreach((x, y) => adj(x) should contain(y))
            r.text("sourceRunId") shouldBe Some(sourceRunId)
            maxHopsSeen = math.max(maxHopsSeen, r.integral("hops").get.toInt)
          }
          if (res.rows.isEmpty) absent += 1 else found += 1
        }
      }
      found should be > 0
      info(s"path pairs checked: found=$found, absent=$absent, longest path=$maxHopsSeen hops")
      // a direct coauthor is one hop
      val direct = edgesOfWindow.head
      run(
        GraphQueryName.ShortestCoauthorPath,
        1,
        "fromResearcherId" -> t(direct.researcherA),
        "toResearcherId" -> t(direct.researcherB),
        "windowId" -> t(window),
        "maxHops" -> GraphValue.Integral(3L)
      ).rows.head.integral("hops") shouldBe Some(1L)
    }
  }
}
