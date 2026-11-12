package scholarchain.endtoend

import java.nio.file.{Files, Path as NioPath, Paths}

import scala.collection.mutable

import scholarchain.contracts.EmbeddingWiring
import scholarchain.core.Fixtures
import scholarchain.core.ids.{CanonicalPair, IdKind, StableIds}
import scholarchain.core.json.Utf8Order
import scholarchain.core.model.*
import scholarchain.core.ports.*
import scholarchain.rag.embedding.SummaryRenderer
import scholarchain.rag.runtime.*
import scholarchain.storage.StorageClock
import scholarchain.storage.directory.LocalResearcherDirectory
import scholarchain.storage.dynamodb.{
  DynamoEvidenceBundleStore,
  DynamoEvidenceIndexStore,
  DynamoQuerySessionStore
}
import scholarchain.storage.fakes.{FakeDynamoDbClient, FakeNeptunedataClient, FakeS3Client}
import scholarchain.storage.load.{LoadContext, LoadManifests, NeptuneLoader}
import scholarchain.storage.neptune.NeptuneGraphStore
import scholarchain.storage.parquet.TableRowSources
import scholarchain.storage.runtime.{
  AnalyticsExport,
  AnalyticsReadModel,
  KnownGraph,
  LocalAnalyticsGraphStore
}
import scholarchain.storage.s3.S3ObjectStore

/**
 * TEST-ENGINEER WIRING (stage S12) of the Phase 9 runtime over the REAL storage adapters and their
 * in-memory SDK fakes, through core ports only. Nothing here is production code and nothing here
 * computes an expected value: expected values live in the versioned benchmark files under
 * `tests/resources/benchmark/v1/`, derived by hand (see the `derivation` field of each question).
 *
 * WHAT IS REAL AND WHAT IS A STAND-IN.
 *   - Runtime graph queries: `NeptuneGraphStore` (production adapter) over `FakeNeptunedataClient`
 *     (storage-engineer's fake), whose runtime statements are answered by `AnalyticsReadModel`
 *     (production) built from the export tables. The alternative path is `LocalAnalyticsGraphStore`
 *     (production) over the same model.
 *   - Phase 7 queries (direct edge, supporting works): the same Neptune adapter and fake, with the
 *     coauthorship edges placed in the fake's store (known graph) or loaded by the production
 *     `NeptuneLoader` from the real export (DBLP 1k).
 *   - SHORTEST_COAUTHOR_PATH: the storage fake does NOT implement this statement (it throws for any
 *     statement it does not know). [[BfsPathGraph]] answers it with a breadth-first search over the
 *     edges held by the fake. It is a TEST STAND-IN: a path answer here proves that the runtime
 *     carries, checks and verifies a path, not that a Neptune shortestPath statement is right.
 *   - Directory: `LocalResearcherDirectory` (production). Audit: `S3ObjectStore` over
 *     `FakeS3Client`; bundles and sessions: the DynamoDB stores over `FakeDynamoDbClient`.
 *   - Semantic retrieval: the Phase 8 embedding path (`EmbeddingWiring`, rag rendering, storage
 *     ingestion, `S3VectorsStore` over `FakeS3VectorsClient`) with the local feature-hashing
 *     embedder. It says NOTHING about real retrieval quality.
 *   - Model: rag's `LocalRuleModel` (keyword rules, not a language model) unless a test scripts
 *     one.
 */
object RuntimeWorlds {

  def queryId(n: Int): String = f"qry-00000000-0000-4000-8000-$n%012d"

  /**
   * The text bucket of the Phase 8 embedding wiring (`RagFixtures.context`), the only bucket a
   * runtime text pointer may name in these worlds (review finding F3).
   */
  val TextBucket: Set[String] = Set("scholarchain-rag")

  /** A graph port that records every read it receives, before delegating. */
  final class RecordingGraph(underlying: GraphStorePort) extends GraphStorePort {
    private val log = mutable.ArrayBuffer.empty[GraphRead]
    def reads: Vector[GraphRead] = synchronized(log.toVector)
    def graphName: String = underlying.graphName
    def read(request: GraphRead): StorageResult[GraphResult] = {
      synchronized(log += request)
      underlying.read(request)
    }
    def upsertNodes(nodes: Vector[GraphNode]): StorageResult[GraphUpsertResult] =
      Left(StorageError.invalidRequest(graphName, "the runtime test graph is read-only"))
    def upsertEdges(edges: Vector[GraphEdge]): StorageResult[GraphUpsertResult] =
      Left(StorageError.invalidRequest(graphName, "the runtime test graph is read-only"))
  }

  /**
   * TEST STAND-IN for SHORTEST_COAUTHOR_PATH (see the object comment): a breadth-first search over
   * the COAUTHORED_WITH edges the Neptune fake holds for the bound window, neighbours visited in
   * unsigned UTF-8 order. Returns the row shape of the production statement (`nodeIds`, `edgeIds`,
   * `hops`, lists space-delimited as the adapter returns them). Every other read goes to the real
   * adapter.
   */
  final class BfsPathGraph(client: FakeNeptunedataClient, underlying: GraphStorePort)
      extends GraphStorePort {
    def graphName: String = underlying.graphName

    private def text(r: GraphRead, k: String): String =
      r.parameters.get(k).collect { case GraphValue.Text(v) => v }.getOrElse("")

    def read(r: GraphRead): StorageResult[GraphResult] =
      if (r == null || r.query != GraphQueryName.ShortestCoauthorPath) underlying.read(r)
      else {
        val maxHops =
          r.parameters.get("maxHops").collect { case GraphValue.Integral(v) => v }.getOrElse(0L)
        val window = text(r, "windowId")
        val edges = client.edges.toVector.collect {
          case (id, e)
              if e.endpoints.size == 2 &&
                e.properties.get("edgeType").flatMap(_.strOpt).contains("COAUTHORED_WITH") &&
                e.properties.get("windowId").flatMap(_.strOpt).contains(window) =>
            (id, e.endpoints(0), e.endpoints(1))
        }
        val adjacency = mutable.HashMap.empty[String, Vector[(String, String)]]
        edges.foreach { (id, a, b) =>
          adjacency.update(a, adjacency.getOrElse(a, Vector.empty) :+ (b -> id))
          adjacency.update(b, adjacency.getOrElse(b, Vector.empty) :+ (a -> id))
        }
        val from = text(r, "fromResearcherId")
        val to = text(r, "toResearcherId")
        val parent = mutable.LinkedHashMap[String, Option[(String, String)]](from -> None)
        var frontier = Vector(from)
        while (frontier.nonEmpty && !parent.contains(to)) {
          val next = Vector.newBuilder[String]
          frontier.foreach { x =>
            adjacency
              .getOrElse(x, Vector.empty)
              .sortWith((p, q) => Utf8Order.lt(p._1, q._1))
              .foreach { (y, edge) =>
                if (!parent.contains(y)) {
                  parent.update(y, Some(x -> edge))
                  next += y
                }
              }
          }
          frontier = next.result()
        }
        val rows =
          if (from == to || !parent.contains(to)) Vector.empty
          else {
            var nodes = List(to)
            var hopEdges = List.empty[String]
            while (parent(nodes.head).isDefined) {
              val (p, e) = parent(nodes.head).get
              nodes = p :: nodes
              hopEdges = e :: hopEdges
            }
            if (hopEdges.size > maxHops) Vector.empty
            else
              Vector(
                GraphRow(
                  Map(
                    "nodeIds" -> GraphValue.Text(nodes.mkString(" ")),
                    "edgeIds" -> GraphValue.Text(hopEdges.mkString(" ")),
                    "hops" -> GraphValue.Integral(hopEdges.size.toLong)
                  )
                )
              )
          }
        Right(GraphResult(r.query, rows.take(r.limit), rows.size > r.limit))
      }

    def upsertNodes(nodes: Vector[GraphNode]): StorageResult[GraphUpsertResult] =
      underlying.upsertNodes(nodes)
    def upsertEdges(edges: Vector[GraphEdge]): StorageResult[GraphUpsertResult] =
      underlying.upsertEdges(edges)
  }

  /**
   * The persistence fakes of one world: audit objects in S3; bundles, sessions and (Phase 10) the
   * evidence index in DynamoDB, through the production DynamoDB adapters over storage's fake
   * client.
   */
  final class Stores {
    val s3 = new FakeS3Client
    val objects = new S3ObjectStore(s3)
    val dynamo = new FakeDynamoDbClient()
    val bundles = new DynamoEvidenceBundleStore(BundleTable, dynamo)
    val sessions = new DynamoQuerySessionStore(SessionTable, dynamo)
    val index = new DynamoEvidenceIndexStore(IndexTable, dynamo)
  }

  val BundleTable = "scholarchain-evidence-bundle"
  val SessionTable = "scholarchain-query-session"
  val IndexTable = "scholarchain-evidence-index"

  /** Every DynamoDB table a world's stores write. */
  val Tables: Vector[String] = Vector(BundleTable, SessionTable, IndexTable)

  /** The descriptive-context ports of one world. */
  final case class SemanticPorts(
      vectors: VectorStorePort,
      embedder: EmbeddingPort,
      texts: ObjectStorePort,
      ingested: Long
  )

  /** One wired runtime. `symbols` maps the benchmark files' symbols (R1, C1, ...) to IDs. */
  final case class World(
      name: String,
      graph: RecordingGraph,
      neptune: FakeNeptunedataClient,
      directory: LocalResearcherDirectory,
      stores: Stores,
      semantic: Option[SemanticPorts],
      config: RuntimeConfig,
      symbols: Map[String, String]
  ) {
    def ports: RuntimePorts = RuntimePorts(
      graph,
      directory,
      semantic.map(_.vectors),
      semantic.map(_.embedder),
      semantic.map(_.texts),
      Some(stores.objects),
      Some(stores.bundles),
      Some(stores.sessions),
      Some(stores.index)
    )

    def workflow(llm: LlmPort = new LocalRuleModel()): CollaborationWorkflow =
      new CollaborationWorkflow(
        ports,
        config,
        llm,
        new RuntimeClock.Stepping(1_700_000_000_000L, 1L)
      )

    def resolve(symbol: String): String = symbols.getOrElse(symbol, symbol)

    /** `{SYMBOL}` placeholders of a question text replaced by their IDs. */
    def expand(text: String): String =
      symbols.foldLeft(text)((t, kv) => t.replace(s"{${kv._1}}", kv._2))
  }

  // ---- the known graph -------------------------------------------------------------------------

  /**
   * The Phase 7/9 storage KnownGraph (storage-engineer's hand-checkable fixture,
   * `modules/storage/src/test/.../runtime/KnownGraph.scala`), with names added by this suite:
   *
   * {{{
   *   R1 Mira Okafor --- R2 Tomas Lindqvist      C1 = {R1, R2, R3}, C2 = {R4, R5}
   *        \            /                         window range-2024-2025, graph-v1
   *         R3 Priya Raman --- R4 Kenji Watanabe --- R5 Lena Fischer
   * }}}
   *
   * Every edge is one two-author work in 2024 (`dblp:conf/known/Wij`). The temporal rows are the
   * core fixtures `windowDelta` (researcher A = orcid:0000-0002-1825-0097, named Josiah Carberry
   * here, yearly-2023 -> yearly-2024) and its departure twin. Directory-only researchers: two
   * namesakes "Wei Zhang" (identity confidences 0.99 and 0.30) and twelve "Chen Li" (more than the
   * lookup limit of 10).
   */
  object Known {
    val K: KnownGraph.type = KnownGraph
    val Window: String = K.Window
    val RuntimeRun = "run-5f2b7c11-9a3d-4e5f-8a6b-1c2d3e4f5a6b"
    val SparkRun: String = K.Prov.pipelineRunId

    val Names: Vector[(String, String, String)] = Vector(
      ("R1", K.R1, "Mira Okafor"),
      ("R2", K.R2, "Tomas Lindqvist"),
      ("R3", K.R3, "Priya Raman"),
      ("R4", K.R4, "Kenji Watanabe"),
      ("R5", K.R5, "Lena Fischer")
    )
    def nameOf(id: String): String = Names.find(_._2 == id).map(_._3).getOrElse(id)

    private def rid(key: String): String =
      StableIds.unsafe(StableIds.scholarChainResearcherId(K.IdentityPolicy, key))
    val WeiZhang1: String = rid("known:wei-zhang-1")
    val WeiZhang2: String = rid("known:wei-zhang-2")
    val ChenLis: Vector[String] = (1 to 12).toVector.map(i => rid(s"known:chen-li-$i"))
    val Carberry: String = Fixtures.ResearcherA

    def researcher(
        id: String,
        name: String,
        variants: Vector[String],
        confidence: Double,
        key: String,
        orcid: Option[String] = None
    ): CanonicalResearcher =
      CanonicalResearcher(
        CanonicalResearcher.family.current,
        id,
        name,
        variants,
        orcid,
        Map("dblp" -> s"homepages/known/$key"),
        K.IdentityPolicy,
        confidence,
        2L,
        Fixtures.erProv
      )

    def researchers: Vector[CanonicalResearcher] =
      Names.map { (sym, id, n) =>
        researcher(id, n, Vector(n), 1.0, sym.toLowerCase)
      } ++ Vector(
        researcher(
          Carberry,
          "Josiah Carberry",
          Vector("Josiah Carberry", "J. Carberry"),
          1.0,
          "carberry",
          Some("0000-0002-1825-0097")
        ),
        researcher(WeiZhang1, "Wei Zhang", Vector("Wei Zhang"), 0.99, "wei-zhang-1"),
        researcher(WeiZhang2, "Wei Zhang", Vector("Wei Zhang"), 0.30, "wei-zhang-2")
      ) ++ ChenLis.zipWithIndex.map((id, i) =>
        researcher(id, "Chen Li", Vector("Chen Li"), 0.9, s"chen-li-$i")
      )

    def edgeId(a: String, b: String): String = {
      val pair = CanonicalPair.of(a, b).fold(e => throw new AssertionError(e), identity)
      StableIds.unsafe(StableIds.coauthorEdgeId(pair, 2024, 2025, K.GraphPolicy))
    }

    def pathId(a: String, b: String): String = {
      val pair = CanonicalPair.of(a, b).fold(e => throw new AssertionError(e), identity)
      StableIds.unsafe(StableIds.pathId(Window, K.GraphPolicy, pair, 6))
    }

    /**
     * Researcher nodes and coauthorship edges placed in the Neptune fake, as a load writes them.
     */
    def neptune(): FakeNeptunedataClient = {
      val client = new FakeNeptunedataClient
      client.analytics = Some(K.model)
      K.All.foreach(r =>
        client.nodes.update(
          r,
          FakeNeptunedataClient.StoredElement(
            "Researcher",
            Map("nodeId" -> ujson.Str(r), "nodeLabel" -> ujson.Str("Researcher")),
            Vector(r)
          )
        )
      )
      K.Edges.foreach { (a, b) =>
        val id = edgeId(a, b)
        client.edges.update(
          id,
          FakeNeptunedataClient.StoredElement(
            "COAUTHORED_WITH",
            Map(
              "edgeId" -> ujson.Str(id),
              "edgeType" -> ujson.Str("COAUTHORED_WITH"),
              "windowId" -> ujson.Str(Window),
              "jointPublicationCount" -> ujson.Num(1),
              "supportingRecordIds" -> ujson.Str(K.workOf(a, b)),
              "evidencePointer" -> ujson.Str(s"known-graph:$id")
            ),
            Vector(a, b)
          )
        )
      }
      client
    }

    val symbols: Map[String, String] =
      Names.map((s, id, _) => s -> id).toMap ++ Map(
        "A" -> Carberry,
        "C1" -> K.C1,
        "C2" -> K.C2,
        "COMP" -> K.ComponentId,
        "WEI1" -> WeiZhang1,
        "WEI2" -> WeiZhang2,
        "PATH_R1_R5" -> pathId(K.R1, K.R5),
        "PATH_R2_R4" -> pathId(K.R2, K.R4),
        "W12" -> K.workOf(K.R1, K.R2),
        "W13" -> K.workOf(K.R1, K.R3),
        "W23" -> K.workOf(K.R2, K.R3),
        "W34" -> K.workOf(K.R3, K.R4),
        "W45" -> K.workOf(K.R4, K.R5),
        "E34" -> edgeId(K.R3, K.R4)
      )

    def config: RuntimeConfig = RuntimeConfig(
      runtimeRunId = RuntimeRun,
      identityPolicyVersion = K.IdentityPolicy,
      graphPolicyVersion = K.GraphPolicy,
      defaultWindowId = Window,
      graphSources = K.Prov.sources,
      graphSourceRunId = SparkRun,
      auditBucket = "scholarchain-audit",
      codeVersion = Some("phase-9-step-d"),
      // Review finding F3: text pointers are read only from allowlisted buckets (default empty, fail
      // closed). "scholarchain-rag" is the bucket the embedding stage wrote here:
      // `RagFixtures.context` -> `PrepareContext(model, "scholarchain-rag", ...)`.
      textPointerBuckets = TextBucket
    )

    // ---- the descriptive corpus, shaped like the Spark job 10 summaries (RagFixtures) ----------

    private val SemanticWindow = "2024-2025 (2024-2025)"
    private def fmt4(v: Double): String = java.lang.String.format(java.util.Locale.ROOT, "%.4f", v)

    private def summary(
        kind: SummaryKind,
        subject: String,
        window: Option[TimeWindow],
        text: String,
        facts: Map[String, String],
        ids: Vector[String]
    ): SemanticSummary =
      Fixtures.ok(
        SemanticSummary.create(
          kind,
          subject,
          window,
          K.IdentityPolicy,
          K.GraphPolicy,
          text,
          facts,
          ids,
          "semantic-v1",
          K.Prov
        )
      )

    def profile(id: String, name: String): SemanticSummary = {
      val d = K.degree(id)
      summary(
        SummaryKind.ResearcherProfile,
        id,
        Some(Fixtures.winRange),
        s"Researcher $name ($id) in window $SemanticWindow: $d publications.",
        Map(
          "researcherId" -> id,
          "displayName" -> name,
          "window" -> SemanticWindow,
          "publicationCount" -> d.toString,
          "distinctCoauthorCount" -> d.toString,
          "totalCoauthorOccurrences" -> d.toString,
          "averageCoauthorsPerPaper" -> "1.0000",
          "maximumCoauthorsOnOnePaper" -> "1",
          "weightedDegree" -> fmt4(d.toDouble),
          "componentSize" -> "5",
          "coreness" -> K.coreness(id).toString,
          "communitySize" -> (if (K.C1Members.contains(id)) "3" else "2"),
          "participationCoefficient" -> fmt4(K.participation(id)),
          "crossCommunityDegree" -> K.crossDegree(id).toString
        ),
        id +: K.worksOf(id)
      )
    }

    private def community(id: String, members: Vector[String], internal: Int): SemanticSummary =
      summary(
        SummaryKind.Community,
        id,
        Some(Fixtures.winRange),
        s"Community $id in window $SemanticWindow has ${members.size} researchers.",
        Map(
          "communityId" -> id,
          "window" -> SemanticWindow,
          "size" -> members.size.toString,
          "smallestMemberId" -> K.smallest(members),
          "internalEdgeCount" -> internal.toString,
          "internalWeight" -> internal.toString,
          "crossCommunityEdgeCount" -> "1",
          "crossCommunityWeight" -> "1"
        ),
        Vector(id, K.smallest(members))
      )

    private def path(x: String, y: String, hops: Int): SemanticSummary = {
      val pair = CanonicalPair.of(x, y).fold(e => throw new AssertionError(e), identity)
      val id = pathId(x, y)
      summary(
        SummaryKind.CollaborationPath,
        id,
        Some(Fixtures.winRange),
        s"In window $SemanticWindow, between ${nameOf(pair.a)} and ${nameOf(pair.b)}: a path.",
        Map(
          "pathId" -> id,
          "window" -> SemanticWindow,
          "researcherA" -> pair.a,
          "researcherB" -> pair.b,
          "nameA" -> nameOf(pair.a),
          "nameB" -> nameOf(pair.b),
          "status" -> "FOUND",
          "maxHops" -> "6",
          "hopCount" -> hops.toString
        ),
        Vector(id, pair.a, pair.b)
      )
    }

    private def work(a: String, b: String, title: String): SemanticSummary = {
      val id = K.workOf(a, b)
      summary(
        SummaryKind.Work,
        id,
        None,
        s"Work $id: $title, year 2024.",
        Map(
          "workId" -> id,
          "title" -> title,
          "year" -> "2024",
          "venueId" -> "none",
          "authorMentions" -> "2"
        ),
        Vector(id)
      )
    }

    /**
     * Five profiles, two communities, two paths, two works. `r5Name` lets an adversarial test put
     * injection text into a profile's display name (it reaches the rendered text, as real names
     * do).
     */
    def corpus(r5Name: String = "Lena Fischer"): Vector[SemanticSummary] =
      Names.map((sym, id, n) => profile(id, if (sym == "R5") r5Name else n)) ++
        Vector(community(K.C1, K.C1Members, 3), community(K.C2, K.C2Members, 1)) ++
        Vector(path(K.R1, K.R5, 3), path(K.R2, K.R4, 2)) ++
        Vector(
          work(K.R1, K.R2, "Bounded coauthorship graphs for small teams"),
          work(K.R3, K.R4, "Cross-community collaboration in a two-community graph")
        )

    private val semanticCache = mutable.HashMap.empty[String, SemanticPorts]

    /** The ingested descriptive corpus (cached per display name of R5; read-only once built). */
    def semantic(r5Name: String = "Lena Fischer"): SemanticPorts = synchronized {
      semanticCache.getOrElseUpdate(
        r5Name, {
          val staged = EmbeddingWiring.stage(corpus(r5Name))
          val rig = EmbeddingWiring.rigFor(staged)
          val report = EmbeddingWiring.ingest(rig, staged)
          SemanticPorts(
            rig.targets.store(staged.embedder.model.label),
            staged.embedder,
            rig.objects,
            report.counters.getOrElse(
              EmbeddingLedgerCounters.ItemsEmbedded,
              0L
            )
          )
        }
      )
    }

    /**
     * A fresh known-graph world. `viaNeptune` selects the runtime-query path: the Neptune adapter
     * over the fake (default) or the local analytics store; Phase 7 reads use the Neptune adapter
     * either way. `profileNameOfR5` changes only R5's descriptive profile text (for an injection
     * test), never the directory.
     */
    def world(
        viaNeptune: Boolean = true,
        withSemantic: Boolean = true,
        profileNameOfR5: String = "Lena Fischer",
        config: RuntimeConfig = config
    ): World = {
      val r5Name = profileNameOfR5
      val client = neptune()
      val adapter = new NeptuneGraphStore("scholarchain-graph", client, Fixtures.LoadRunId)
      val phase7 = new BfsPathGraph(client, adapter)
      val base: GraphStorePort =
        if (viaNeptune) phase7
        else new LocalAnalyticsGraphStore("scholarchain-graph", K.model, Some(phase7))
      val directory = LocalResearcherDirectory
        .build(researchers, Vector.empty, "known-graph-directory-v1")
        .fold(e => throw new AssertionError(s"the known directory did not build: $e"), identity)
      World(
        "known-graph",
        new RecordingGraph(base),
        client,
        directory,
        new Stores,
        if (withSemantic) Some(semantic(r5Name)) else None,
        config,
        symbols
      )
    }
  }

  // ---- the DBLP 1k export ----------------------------------------------------------------------

  /**
   * The git-ignored Phase 8 DBLP 1k export, run `run-8d1e2f3a-0301-4000-8000-000000000301`, read
   * through the production row source and loaders. `None` when the export is not on this machine:
   * every test that needs it CANCELS and says so.
   */
  object Dblp {
    val SparkRun = "run-8d1e2f3a-0301-4000-8000-000000000301"
    val GraphPolicy = "graph-v1-er-researcher-v1"
    val IdentityPolicy = "er-researcher-v1"
    val RuntimeRun = "run-5f2b7c11-9a3d-4e5f-8a6b-0000000d0001"
    val LoadRun = "run-2c5f39cb-4b7e-4f2a-9c1d-8e3a7b6d5c4f"

    private val repo: NioPath = Paths.get("..").toAbsolutePath.normalize
    val loadDirectory: NioPath = repo.resolve(
      s"target/phase8-spark/dblp-1000/analytics/v1/_load/graph=$GraphPolicy/run=$SparkRun"
    )

    def present: Boolean = Files.isDirectory(loadDirectory)

    final case class Loaded(
        model: AnalyticsReadModel,
        directory: LocalResearcherDirectory,
        client: FakeNeptunedataClient,
        adapter: NeptuneGraphStore,
        graphSources: Vector[SourceRef],
        rowsRead: Long,
        rowsRejected: Long,
        graphRowsWritten: Long
    )

    lazy val loaded: Option[Loaded] =
      if (!present) None
      else {
        val manifests = LoadManifests
          .readAll(loadDirectory.toString)
          .fold(e => throw new AssertionError(s"manifests: ${e.render}"), identity)
        val rows = new TableRowSources()
        val exported = AnalyticsExport
          .read(rows, SparkRun, manifests.s3.tables)
          .fold(e => throw new AssertionError(e.render), identity)
        val model = AnalyticsReadModel
          .build(exported.tables)
          .fold(e => throw new AssertionError(e), identity)
        val directory = LocalResearcherDirectory
          .build(
            exported.researchers,
            exported.authorships,
            AnalyticsExport.directoryVersionOf(SparkRun)
          )
          .fold(e => throw new AssertionError(e), identity)
        val client = new FakeNeptunedataClient
        client.analytics = Some(model)
        val adapter = new NeptuneGraphStore(manifests.neptune.graphName, client, LoadRun)
        val context = LoadContext(
          loadRunId = LoadRun,
          sourceRunId = SparkRun,
          identityPolicyVersion = IdentityPolicy,
          graphPolicyVersion = GraphPolicy,
          transformationVersion = "1.0.0",
          codeVersion = Some("phase-9-step-d"),
          clock = StorageClock.system
        )
        val report = new NeptuneLoader(adapter, rows, context)
          .load(manifests.neptune)
          .fold(e => throw new AssertionError(s"graph load: ${e.render}"), identity)
        Some(
          Loaded(
            model,
            directory,
            client,
            adapter,
            manifests.neptune.provenance.sources,
            exported.rowsRead,
            exported.rowsRejected,
            report.rowsWritten
          )
        )
      }

    def config(graphSources: Vector[SourceRef]): RuntimeConfig = RuntimeConfig(
      runtimeRunId = RuntimeRun,
      identityPolicyVersion = IdentityPolicy,
      graphPolicyVersion = GraphPolicy,
      defaultWindowId = "range-2015-2018",
      graphSources = graphSources,
      graphSourceRunId = SparkRun,
      auditBucket = "scholarchain-audit",
      codeVersion = Some("phase-9-step-d"),
      // Review finding F3: the same text-bucket allowlist as the known graph. The DBLP world has no
      // semantic ports, so this only keeps the two configurations alike.
      textPointerBuckets = TextBucket
    )

    /** A fresh DBLP world over the shared, read-only loaded export; no semantic ports. */
    def world(l: Loaded, viaNeptune: Boolean = true): World = {
      val phase7 = new BfsPathGraph(l.client, l.adapter)
      val base: GraphStorePort =
        if (viaNeptune) phase7
        else new LocalAnalyticsGraphStore(l.adapter.graphName, l.model, Some(phase7))
      World(
        "dblp-1k",
        new RecordingGraph(base),
        l.client,
        l.directory,
        new Stores,
        None,
        config(l.graphSources),
        Map.empty
      )
    }
  }

  // ---- checks shared by the specs --------------------------------------------------------------

  /**
   * The identifier kinds a graph parameter may be. Phase 10 added `IdKind.Job` and
   * `IdKind.IdempotencyKey` to core; both are services identifiers (a job record, a hash of a
   * client's Idempotency-Key) that no graph template takes, so a graph parameter shaped like one is
   * NOT typed graph input and is reported.
   */
  private val graphIdKinds: Vector[IdKind] =
    IdKind.values.toVector.filterNot(k => k == IdKind.Job || k == IdKind.IdempotencyKey)

  private val allowlistedValues: Set[String] =
    RankingMetrics.all.map(_.wire).toSet ++ BridgeRankingMeasure.values.map(_.wire).toSet

  /**
   * Why one parameter value sent to the graph port is not a typed value, or None. A typed value is
   * a well-formed stable identifier of some kind, a window identifier, or an allowlisted metric or
   * measure name. User text is none of these.
   */
  def untypedParameter(value: GraphValue): Option[String] = value match {
    case GraphValue.Text(v) =>
      val typed = graphIdKinds.exists(k => k.isValid(v)) || GraphQueries.isWindowId(v) ||
        allowlistedValues.contains(v)
      if (typed) None else Some(s"'$v' is not a stable identifier, window or allowlisted name")
    case GraphValue.Integral(v) if v < 0L || v > GraphRead.MaxLimit => Some(s"integral $v")
    case _ => None
  }

  /** Every problem of the reads a query sent, against the plan's operations. */
  def graphReadProblems(reads: Vector[GraphRead], ops: Vector[QueryOperation]): Vector[String] =
    reads.flatMap { r =>
      (if (GraphQueries.isAllowed(r.query, ops)) Vector.empty
       else Vector(s"${r.query.wire} is not allowlisted for ${ops.map(_.wire).mkString(",")}")) ++
        (r.parameters.keySet -- r.query.parameterNames.toSet).toVector
          .map(k => s"${r.query.wire} has an undeclared parameter $k") ++
        r.parameters.values.toVector.flatMap(untypedParameter).map(p => s"${r.query.wire}: $p")
    }

  /** True for a claim that states a number or a path. */
  def isNumericOrPath(text: String): Boolean =
    text.exists(_.isDigit) || text.toLowerCase.contains("path") || text.toLowerCase.contains("hop")

  def templateVersionNote: String =
    s"semantic templates accepted: ${SummaryRenderer.TemplateVersion}"
}
