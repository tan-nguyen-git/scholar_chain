package scholarchain.rag.runtime

import scala.collection.mutable

import scholarchain.core.Fixtures
import scholarchain.core.Fixtures.ok
import scholarchain.core.ids.StableIds
import scholarchain.core.json.Utf8Order
import scholarchain.core.model.*
import scholarchain.core.ports.*
import scholarchain.rag.embedding.{Pipeline, PipelineRun, RagFixtures}

/**
 * Small hand-written in-memory fakes of the core ports, and a FICTIONAL collaboration graph. These
 * are not storage adapters: rag has no storage dependency. They answer exactly the named queries
 * the runtime sends, from typed rows, and record every call so tests can assert what reached a
 * port.
 */
object RuntimeFixtures {
  val SparkRun = "run-8d1e2f3a-0301-4000-8000-000000000301"
  val RuntimeRun = "run-5f2b7c11-9a3d-4e5f-8a6b-1c2d3e4f5a6b"
  val Window: String = Fixtures.WinRangeId
  val Prev = "yearly-2023"
  val Next = "yearly-2024"
  val Policy: String = Fixtures.IdentityPolicy
  val GraphPolicy: String = Fixtures.GraphPolicy
  val Algo: AlgorithmSpec = Fixtures.labelPropagation

  def queryId(n: Int): String = f"qry-00000000-0000-4000-8000-$n%012d"

  def rid(name: String): String = RagFixtures.researcherId(name)
  val Ada: String = rid("Ada Lovelace")
  val Grace: String = rid("Grace Hopper")
  val Edsger: String = rid("Edsger Dijkstra")
  val Barbara: String = rid("Barbara Liskov")
  val Alan: String = rid("Alan Turing")
  val Donald: String = rid("Donald Knuth")
  val AlanNamesake: String =
    StableIds.unsafe(StableIds.scholarChainResearcherId(Policy, "fixture:Alan Turing namesake"))

  val CommA: String = RagFixtures.communityId(Ada)
  val CommE: String = RagFixtures.communityId(Edsger)
  private def hex(c: Char, n: Int) = c.toString * 63 + n.toString
  val Ge1: String = "ge:" + hex('a', 1)
  val Ge2: String = "ge:" + hex('a', 2)
  val Ge3: String = "ge:" + hex('a', 3)
  val Cc1: String = "cc:" + hex('c', 1)
  val Cc2: String = "cc:" + hex('c', 2)
  val Work1: String = RagFixtures.workId(1)
  val Work2: String = RagFixtures.workId(2)
  val Work3: String = RagFixtures.workId(3)

  /** The logical text bucket of the embedding fixtures (`RagFixtures.context`). */
  val TextBucket: String = "scholarchain-rag"

  val graphSource: SourceRef =
    SourceRef(SourceType.Dblp, "dblp", "2026-10-01", s"j09-export:$SparkRun")

  val config: RuntimeConfig = RuntimeConfig(
    runtimeRunId = RuntimeRun,
    identityPolicyVersion = Policy,
    graphPolicyVersion = GraphPolicy,
    defaultWindowId = Window,
    graphSources = Vector(graphSource),
    graphSourceRunId = SparkRun,
    auditBucket = "scholarchain-audit",
    codeVersion = Some("git-test"),
    // F3: the text bucket the embedding fixtures write (RagFixtures.context); the default is empty.
    textPointerBuckets = Set(TextBucket)
  )

  // ---- the researcher directory --------------------------------------------------------------

  def researcher(
      id: String,
      name: String,
      variants: Vector[String],
      conf: Double = 0.9
  ): CanonicalResearcher =
    CanonicalResearcher(
      CanonicalResearcher.family.current,
      id,
      name,
      variants,
      None,
      Map("dblp" -> s"homepages/x/${name.filter(_.isLetter)}"),
      Policy,
      conf,
      3L,
      Fixtures.erProv
    )

  val researchers: Vector[CanonicalResearcher] = Vector(
    researcher(Ada, "Ada Lovelace", Vector("Ada Lovelace", "A. Lovelace")),
    researcher(Grace, "Grace Hopper", Vector("Grace Hopper")),
    researcher(Edsger, "Edsger Dijkstra", Vector("Edsger Dijkstra", "E. W. Dijkstra")),
    researcher(Barbara, "Barbara Liskov", Vector("Barbara Liskov")),
    researcher(Alan, "Alan Turing", Vector("Alan Turing"), 0.99),
    researcher(AlanNamesake, "Alan Turing", Vector("Alan Turing", "A. Turing"), 0.4),
    researcher(Donald, "Donald Knuth", Vector("Donald Knuth"))
  )

  /** Token Dice similarity over lower-case letter-or-digit tokens; a fixture choice only. */
  def similarity(a: String, b: String): Double = {
    def toks(s: String) = s.toLowerCase.split("[^\\p{L}\\p{N}]+").filter(_.nonEmpty).toSet
    val (x, y) = (toks(a), toks(b))
    if (x.isEmpty || y.isEmpty) 0.0 else 2.0 * x.intersect(y).size / (x.size + y.size)
  }

  final class FakeDirectory(all: Vector[CanonicalResearcher] = researchers)
      extends ResearcherDirectoryPort {
    val lookups: mutable.ArrayBuffer[ResearcherNameQuery] = mutable.ArrayBuffer.empty
    val directoryVersion = "fixture-directory-v1"

    private def candidateOf(r: CanonicalResearcher, term: String): ResearcherCandidate = {
      val (variant, sim) = r.nameVariants.map(v => v -> similarity(term, v)).maxBy(_._2)
      ok(ResearcherCandidate.fromResearcher(r, variant, sim, Vector("ror:0abcdef12"), Vector.empty))
    }

    def lookup(q: ResearcherNameQuery): StorageResult[ResearcherLookupResult] = {
      lookups += q
      val cands = all
        .filter(_.identityPolicyVersion == q.identityPolicyVersion)
        .map(candidateOf(_, q.nameTerm))
        .filter(_.nameSimilarity >= q.similarityFloor)
        .sorted(using ResearcherCandidate.ordering)
      Right(ResearcherLookupResult(q, cands.take(q.limit), cands.size > q.limit, directoryVersion))
    }

    def candidate(id: String, policy: String): StorageResult[Option[ResearcherCandidate]] =
      Right(
        all
          .find(r => r.researcherId == id && r.identityPolicyVersion == policy)
          .map(candidateOf(_, ""))
      )
  }

  // ---- the graph ------------------------------------------------------------------------------

  def rank(m: CollaborationMetric, values: (String, Double)*): Vector[RankedResearcherRow] =
    values.toVector.map((r, v) => RankedResearcherRow(r, m, v, Window, GraphPolicy, SparkRun))

  val ranks: Vector[RankedResearcherRow] =
    rank(
      CollaborationMetric.DistinctCoauthorCount,
      Ada -> 12,
      Grace -> 9,
      Edsger -> 7,
      Barbara -> 3,
      Donald -> 2
    ) ++
      rank(
        CollaborationMetric.WeightedDegree,
        Ada -> 20,
        Edsger -> 15,
        Grace -> 10,
        Barbara -> 4,
        Donald -> 2
      ) ++
      rank(
        CollaborationMetric.MaximumCoauthorsOnOnePaper,
        Grace -> 8,
        Ada -> 5,
        Edsger -> 4,
        Barbara -> 2,
        Donald -> 1
      ) ++
      rank(
        CollaborationMetric.AverageCoauthorsPerPaper,
        Grace -> 3.5,
        Ada -> 2.4,
        Edsger -> 2.0,
        Barbara -> 1.5,
        Donald -> 1.0
      )

  def bridge(
      r: String,
      c: String,
      deg: Long,
      cross: Long,
      distinctC: Long,
      pc: Double
  ): Vector[BridgeRankingRow] =
    Vector(
      BridgeRankingRow(
        r,
        c,
        Window,
        BridgeRankingMeasure.ParticipationCoefficient,
        pc,
        deg,
        cross,
        distinctC,
        pc,
        Algo.algorithm,
        Algo.algorithmVersion,
        SparkRun
      ),
      BridgeRankingRow(
        r,
        c,
        Window,
        BridgeRankingMeasure.CrossCommunityDegree,
        cross.toDouble,
        deg,
        cross,
        distinctC,
        pc,
        Algo.algorithm,
        Algo.algorithmVersion,
        SparkRun
      )
    )

  val bridges: Vector[BridgeRankingRow] =
    bridge(Edsger, CommE, 7, 4, 3, 0.62) ++ bridge(Ada, CommA, 12, 3, 2, 0.40) ++
      bridge(Grace, CommA, 9, 1, 1, 0.1) ++ bridge(Barbara, CommE, 3, 0, 0, 0.0)

  val summaries: Vector[CommunitySummaryRow] = Vector(
    CommunitySummaryRow(
      CommA,
      Window,
      5,
      Ada,
      6,
      9,
      3,
      4,
      Algo.algorithm,
      Algo.algorithmVersion,
      GraphPolicy,
      SparkRun
    ),
    CommunitySummaryRow(
      CommE,
      Window,
      4,
      Edsger,
      4,
      5,
      3,
      4,
      Algo.algorithm,
      Algo.algorithmVersion,
      GraphPolicy,
      SparkRun
    )
  )

  val ties: Vector[CrossCommunityTieRow] = Vector(
    CrossCommunityTieRow(
      CommA,
      CommE,
      Window,
      3,
      4,
      2,
      2,
      Vector("cae:" + hex('e', 1), "cae:" + hex('e', 2)),
      SparkRun
    ),
    CrossCommunityTieRow(
      CommE,
      CommA,
      Window,
      3,
      4,
      2,
      2,
      Vector("cae:" + hex('e', 1), "cae:" + hex('e', 2)),
      SparkRun
    )
  )

  val members: Vector[CommunityMemberRow] =
    (Vector(Ada, Grace, Donald).map(r =>
      CommunityMemberRow(r, CommA, Window, Algo.algorithm, Algo.algorithmVersion, SparkRun)
    ) ++
      Vector(Edsger, Barbara).map(r =>
        CommunityMemberRow(r, CommE, Window, Algo.algorithm, Algo.algorithmVersion, SparkRun)
      ))

  val components: Vector[ComponentRow] =
    Vector(Ada, Grace, Edsger, Barbara).map(r =>
      ComponentRow(Cc1, r, Window, 30, 40, true, GraphPolicy, SparkRun)
    ) :+
      ComponentRow(Cc2, Donald, Window, 2, 1, false, GraphPolicy, SparkRun)

  val componentSummary: ComponentSummaryRow =
    ComponentSummaryRow(Window, 40, 5, Some(Cc1), 30, 0.75, 2, GraphPolicy, SparkRun)

  val temporal: TemporalComparisonRow = TemporalComparisonRow(
    Ada,
    Prev,
    Next,
    WindowPresence.Both,
    Some(3L),
    Some(0.5),
    Some(1L),
    Some(0.1),
    Some(1L),
    Some(30L),
    Some(40L),
    "both-windows-v1",
    SparkRun
  )

  /** (edge, a, b, joint, first, last, works). */
  val edges: Vector[(String, String, String, Long, Long, Long, Vector[String])] = Vector(
    (Ge1, Ada, Grace, 4L, 2024L, 2025L, Vector(Work1, Work2)),
    (Ge2, Ada, Edsger, 2L, 2024L, 2024L, Vector(Work3)),
    (Ge3, Edsger, Barbara, 3L, 2024L, 2025L, Vector(Work1, Work3))
  )

  val paths: Map[(String, String), (Vector[String], Vector[String])] = Map(
    (Ada, Barbara) -> (Vector(Ada, Edsger, Barbara), Vector(Ge2, Ge3)),
    (Ada, Grace) -> (Vector(Ada, Grace), Vector(Ge1))
  )

  private def desc[R](rows: Vector[R], v: R => Double, id: R => String): Vector[R] =
    rows.sortWith((a, b) => v(a) > v(b) || (v(a) == v(b) && Utf8Order.lt(id(a), id(b))))

  /** A graph store over the fixture rows. `onRead` runs before each answer (to advance a clock). */
  final class FakeGraph(
      onRead: GraphRead => Unit = _ => (),
      failing: Set[GraphQueryName] = Set.empty
  ) extends GraphStorePort {
    val graphName = "fixture-graph"
    val reads: mutable.ArrayBuffer[GraphRead] = mutable.ArrayBuffer.empty

    private def txt(r: GraphRead, k: String): String = r.parameters.get(k) match {
      case Some(GraphValue.Text(v)) => v
      case _ => ""
    }
    private def bounded(r: GraphRead, rows: Vector[GraphRow]): GraphResult =
      GraphResult(r.query, rows.take(r.limit), rows.size > r.limit)

    def read(r: GraphRead): StorageResult[GraphResult] = {
      reads += r
      onRead(r)
      if (failing.contains(r.query)) Left(StorageError.transient(graphName, "fixture failure"))
      else Right(answer(r))
    }

    private def answer(r: GraphRead): GraphResult = r.query match {
      case GraphQueryName.RankResearchersByMetric =>
        bounded(
          r,
          desc(
            ranks.filter(x =>
              x.windowId == txt(r, "windowId") && x.metric.wire == txt(r, "metric")
            ),
            _.value,
            _.researcherId
          ).map(_.toRow)
        )
      case GraphQueryName.BridgeRanking =>
        bounded(
          r,
          desc(
            bridges.filter(x =>
              x.windowId == txt(r, "windowId") && x.measure.wire == txt(r, "measure")
            ),
            _.value,
            _.researcherId
          ).map(_.toRow)
        )
      case GraphQueryName.CommunitySummaryById =>
        bounded(
          r,
          summaries
            .filter(s => s.communityId == txt(r, "communityId") && s.windowId == txt(r, "windowId"))
            .map(_.toRow)
        )
      case GraphQueryName.CrossCommunityEdgesOfCommunity =>
        bounded(
          r,
          desc(
            ties.filter(t =>
              t.communityId == txt(r, "communityId") && t.windowId == txt(r, "windowId")
            ),
            _.totalJointPublications.toDouble,
            _.neighbourCommunityId
          ).map(_.toRow)
        )
      case GraphQueryName.CommunityMembers =>
        bounded(
          r,
          members
            .filter(m => m.communityId == txt(r, "communityId") && m.windowId == txt(r, "windowId"))
            .sortWith((a, b) => Utf8Order.lt(a.researcherId, b.researcherId))
            .map(_.toRow)
        )
      case GraphQueryName.ComponentOfResearcher =>
        bounded(
          r,
          components
            .filter(c =>
              c.researcherId == txt(r, "researcherId") && c.windowId == txt(r, "windowId")
            )
            .map(_.toRow)
        )
      case GraphQueryName.ComponentSummaryByWindow =>
        bounded(r, Vector(componentSummary).filter(_.windowId == txt(r, "windowId")).map(_.toRow))
      case GraphQueryName.TemporalMetricComparison =>
        bounded(
          r,
          Vector(temporal)
            .filter(t =>
              t.researcherId == txt(r, "researcherId") && t.previousWindowId == txt(
                r,
                "previousWindowId"
              ) && t.nextWindowId == txt(r, "nextWindowId")
            )
            .map(_.toRow)
        )
      case GraphQueryName.CoauthorEdgeBetween =>
        val pair = Set(txt(r, "researcherIdA"), txt(r, "researcherIdB"))
        bounded(
          r,
          edges
            .filter(e => Set(e._2, e._3) == pair && txt(r, "windowId") == Window)
            .map(e =>
              GraphRow(
                Map(
                  "edgeId" -> GraphValue.Text(e._1),
                  "jointPublicationCount" -> GraphValue.Integral(e._4),
                  "firstCollaborationYear" -> GraphValue.Integral(e._5),
                  "lastCollaborationYear" -> GraphValue.Integral(e._6)
                )
              )
            )
        )
      case GraphQueryName.WorksSupportingCoauthorEdge =>
        bounded(
          r,
          edges
            .filter(_._1 == txt(r, "edgeId"))
            .flatMap(e =>
              e._7.map(w =>
                GraphRow(
                  Map(
                    "edgeId" -> GraphValue.Text(e._1),
                    "workId" -> GraphValue.Text(w),
                    "jointPublicationCount" -> GraphValue.Integral(e._4)
                  )
                )
              )
            )
        )
      case GraphQueryName.ShortestCoauthorPath =>
        val (a, b) = (txt(r, "fromResearcherId"), txt(r, "toResearcherId"))
        val maxHops =
          r.parameters.get("maxHops").collect { case GraphValue.Integral(v) => v }.getOrElse(0L)
        val found = paths
          .get((a, b))
          .filter((n, _) => n.size - 1 <= maxHops && txt(r, "windowId") == Window)
          .map((n, e) =>
            GraphRow(
              Map(
                "nodeIds" -> GraphValue.Text(n.mkString(" ")),
                "edgeIds" -> GraphValue.Text(e.mkString(" ")),
                "hops" -> GraphValue.Integral(n.size - 1L)
              )
            )
          )
        bounded(r, found.toVector)
      case _ => GraphResult(r.query, Vector.empty, false)
    }

    def upsertNodes(nodes: Vector[GraphNode]): StorageResult[GraphUpsertResult] =
      Left(StorageError.invalidRequest(graphName, "read-only fixture"))
    def upsertEdges(edges: Vector[GraphEdge]): StorageResult[GraphUpsertResult] =
      Left(StorageError.invalidRequest(graphName, "read-only fixture"))
  }

  // ---- vectors and texts ----------------------------------------------------------------------

  lazy val semanticRun: PipelineRun = Pipeline.run(RagFixtures.corpus)

  final class FakeVectors(records: Vector[VectorRecord]) extends VectorStorePort {
    val vectorBucket = "scholarchain-vectors"
    val queries: mutable.ArrayBuffer[VectorQuery] = mutable.ArrayBuffer.empty
    private def cosine(a: Vector[Double], b: Vector[Double]): Double = {
      val dot = a.zip(b).map((x, y) => x * y).sum
      val na = math.sqrt(a.map(x => x * x).sum)
      val nb = math.sqrt(b.map(x => x * x).sum)
      if (na == 0 || nb == 0) 0.0 else dot / (na * nb)
    }
    def createIndex(spec: VectorIndexSpec): StorageResult[VectorIndexDescription] =
      Left(StorageError.invalidRequest(vectorBucket, "read-only fixture"))
    def describeIndex(indexName: VectorIndexName): StorageResult[VectorIndexDescription] =
      Left(StorageError.invalidRequest(vectorBucket, "read-only fixture"))
    def upsert(
        indexName: VectorIndexName,
        vectors: Vector[VectorRecord]
    ): StorageResult[VectorBatchResult] =
      Left(StorageError.invalidRequest(vectorBucket, "read-only fixture"))
    def query(q: VectorQuery): StorageResult[Vector[VectorMatch]] = {
      queries += q
      Right(
        records
          .filter(r => r.indexName == q.indexName && q.filter.matches(r.metadata))
          .map(r => r -> cosine(r.embedding.get, q.queryVector))
          .sortBy((r, s) => (-s, r.vectorKey))
          .take(q.topK)
          .map((r, s) => VectorMatch(r.vectorKey, s, Some(r.metadata), Some(r.textPointer)))
      )
    }
  }

  /** An object store: put-if-absent, get, exists, list. Nothing is deleted. */
  final class FakeObjects extends ObjectStorePort {
    val objects: mutable.LinkedHashMap[(String, String), (ObjectContent, Provenance)] =
      mutable.LinkedHashMap.empty
    def seed(bucket: String, key: String, text: String, prov: Provenance): Unit =
      objects.update((bucket, key), (ObjectContent.utf8(text).toOption.get, prov))
    def put(request: ObjectPutRequest): StorageResult[ObjectWriteResult] = {
      val k = (request.ref.bucket, request.ref.objectKey)
      val version =
        ObjectVersion(request.ref, None, request.content.contentHash, request.content.sizeBytes)
      objects.get(k) match {
        case Some((c, _)) if c.contentHash == request.content.contentHash =>
          Right(ObjectWriteResult(version, IdempotencyOutcome.Unchanged))
        case Some(_) if request.ifAbsentOnly =>
          Right(ObjectWriteResult(version, IdempotencyOutcome.Conflict))
        case _ =>
          objects.update(k, (request.content, request.provenance))
          Right(ObjectWriteResult(version, IdempotencyOutcome.Inserted))
      }
    }
    def get(ref: ObjectRef, versionId: Option[String]): StorageResult[StoredObject] =
      objects.get((ref.bucket, ref.objectKey)) match {
        case None => Left(StorageError.notFound(ref.bucket, "no such object"))
        case Some((c, p)) =>
          Right(StoredObject(ObjectVersion(ref, None, c.contentHash, c.sizeBytes), c, p))
      }
    def exists(ref: ObjectRef, versionId: Option[String]): StorageResult[Boolean] =
      Right(objects.contains((ref.bucket, ref.objectKey)))
    def list(
        bucket: String,
        keyPrefix: String,
        maxKeys: Int,
        continuationToken: Option[String]
    ): StorageResult[ObjectListing] =
      Right(
        ObjectListing(
          bucket,
          keyPrefix,
          objects.toVector
            .collect {
              case ((b, k), (c, _)) if b == bucket && k.startsWith(keyPrefix) =>
                ObjectVersion(ObjectRef(b, k), None, c.contentHash, c.sizeBytes)
            }
            .take(maxKeys),
          None
        )
      )
  }

  def textStore(run: PipelineRun = semanticRun): FakeObjects = {
    val o = new FakeObjects
    run.records.foreach(r =>
      o.seed(
        r.textPointer.bucket,
        r.textPointer.objectKey,
        run.texts(r.textPointer.objectKey),
        r.provenance
      )
    )
    o
  }

  final class FakeBundles extends EvidenceBundleStore {
    val rows: mutable.LinkedHashMap[String, EvidenceBundle] = mutable.LinkedHashMap.empty
    val tableName = "fixture-bundles"
    val tableKeyDesign: KeySpec =
      KeySpec(OperationalTable.EvidenceBundle, Vector("bundleId"), Vector.empty)
    def keyOf(item: EvidenceBundle): StorageResult[ItemKey] = Right(ItemKey(item.bundleId, None))
    def get(itemKey: ItemKey): StorageResult[Option[EvidenceBundle]] = Right(
      rows.get(itemKey.partitionValue)
    )
    def write(item: EvidenceBundle, condition: WriteCondition): StorageResult[WriteResult] =
      rows.get(item.bundleId) match {
        case Some(b) if b == item =>
          Right(WriteResult(ItemKey(item.bundleId, None), IdempotencyOutcome.Unchanged, 1L))
        case Some(_) =>
          Right(WriteResult(ItemKey(item.bundleId, None), IdempotencyOutcome.Conflict, 1L))
        case None =>
          rows.update(item.bundleId, item)
          Right(WriteResult(ItemKey(item.bundleId, None), IdempotencyOutcome.Inserted, 1L))
      }
    def queryPartition(
        p: String,
        s: Option[String],
        limit: Int
    ): StorageResult[Vector[EvidenceBundle]] =
      Right(rows.get(p).toVector)
    def byBundleId(bundleId: String): StorageResult[Option[EvidenceBundle]] = Right(
      rows.get(bundleId)
    )
  }

  final class FakeSessions extends QuerySessionStore {
    val rows: mutable.LinkedHashMap[String, QuerySession] = mutable.LinkedHashMap.empty
    val tableName = "fixture-sessions"
    val tableKeyDesign: KeySpec =
      KeySpec(OperationalTable.QuerySession, Vector("queryId"), Vector.empty)
    def keyOf(item: QuerySession): StorageResult[ItemKey] = Right(ItemKey(item.queryId, None))
    def get(itemKey: ItemKey): StorageResult[Option[QuerySession]] = Right(
      rows.get(itemKey.partitionValue)
    )
    def write(item: QuerySession, condition: WriteCondition): StorageResult[WriteResult] =
      if (rows.contains(item.queryId))
        Right(WriteResult(ItemKey(item.queryId, None), IdempotencyOutcome.Conflict, 1L))
      else {
        rows.update(item.queryId, item)
        Right(WriteResult(ItemKey(item.queryId, None), IdempotencyOutcome.Inserted, 1L))
      }
    def queryPartition(
        p: String,
        s: Option[String],
        limit: Int
    ): StorageResult[Vector[QuerySession]] =
      Right(rows.get(p).toVector)
    def byQueryId(queryId: String): StorageResult[Option[QuerySession]] = Right(rows.get(queryId))
  }

  /**
   * An in-memory evidence index: put-if-absent on (evidenceId, bundleId), UNCHANGED for an equal
   * entry and CONFLICT for a different one, like the contract. `failWhen` makes a write fail;
   * `onWrite` runs before each write (to observe what other stores hold at that moment); `calls`
   * records every write in order.
   */
  final class FakeEvidenceIndex(
      failWhen: EvidenceIndex => Boolean = _ => false,
      onWrite: EvidenceIndex => Unit = _ => ()
  ) extends EvidenceIndexStore {
    val rows: mutable.LinkedHashMap[(String, String), EvidenceIndex] = mutable.LinkedHashMap.empty
    val calls: mutable.ArrayBuffer[EvidenceIndex] = mutable.ArrayBuffer.empty
    val tableName = "fixture-evidence-index"
    val tableKeyDesign: KeySpec =
      KeySpec(OperationalTable.EvidenceIndex, Vector("evidenceId"), Vector("bundleId"))
    private def key(e: EvidenceIndex) = ItemKey(e.evidenceId, Some(e.bundleId))
    def keyOf(item: EvidenceIndex): StorageResult[ItemKey] = Right(key(item))
    def get(itemKey: ItemKey): StorageResult[Option[EvidenceIndex]] =
      Right(itemKey.sortValue.flatMap(b => rows.get((itemKey.partitionValue, b))))
    def write(item: EvidenceIndex, condition: WriteCondition): StorageResult[WriteResult] = {
      onWrite(item)
      calls += item
      if (failWhen(item))
        Left(StorageError.transient(tableName, "fixture failure"))
      else
        rows.get((item.evidenceId, item.bundleId)) match {
          case Some(e) if e == item =>
            Right(WriteResult(key(item), IdempotencyOutcome.Unchanged, 1L))
          case Some(_) => Right(WriteResult(key(item), IdempotencyOutcome.Conflict, 1L))
          case None =>
            rows.update((item.evidenceId, item.bundleId), item)
            Right(WriteResult(key(item), IdempotencyOutcome.Inserted, 1L))
        }
    }
    def queryPartition(
        p: String,
        s: Option[String],
        limit: Int
    ): StorageResult[Vector[EvidenceIndex]] =
      Right(rows.values.filter(_.evidenceId == p).take(limit).toVector)
    def bundlesOf(evidenceId: String, limit: Int): StorageResult[Vector[EvidenceIndex]] =
      queryPartition(evidenceId, None, limit)
    def entry(evidenceId: String, bundleId: String): StorageResult[Option[EvidenceIndex]] =
      Right(rows.get((evidenceId, bundleId)))
  }

  /** Every port, wired to fresh fakes. */
  final case class World(
      graph: FakeGraph,
      directory: FakeDirectory,
      vectors: FakeVectors,
      texts: FakeObjects,
      audits: FakeObjects,
      bundles: FakeBundles,
      sessions: FakeSessions,
      index: FakeEvidenceIndex = new FakeEvidenceIndex()
  ) {
    def ports: RuntimePorts = RuntimePorts(
      graph,
      directory,
      Some(vectors),
      Some(semanticRun.embedder),
      Some(texts),
      Some(audits),
      Some(bundles),
      Some(sessions),
      Some(index)
    )
  }

  def world(
      graph: FakeGraph = new FakeGraph(),
      records: Vector[VectorRecord] = semanticRun.records,
      texts: FakeObjects = textStore()
  ): World =
    World(
      graph,
      new FakeDirectory(),
      new FakeVectors(records),
      texts,
      new FakeObjects,
      new FakeBundles,
      new FakeSessions
    )

  def workflow(
      w: World,
      llm: LlmPort = new LocalRuleModel(),
      cfg: RuntimeConfig = config
  ): CollaborationWorkflow =
    new CollaborationWorkflow(w.ports, cfg, llm, new RuntimeClock.Stepping(1_700_000_000_000L, 1L))

  /** A clock tests advance by hand. */
  final class ManualClock(var now: Long = 1_700_000_000_000L) extends RuntimeClock {
    def nowMillis(): Long = now
  }

  /** A planned query built by the real planner from a rule-model plan; fails the test otherwise. */
  def planned(question: String, n: Int = 900, cfg: RuntimeConfig = config): PlannedQuery =
    new QueryPlannerAgent(new LocalRuleModel(), cfg)
      .plan(queryId(n), question)
      .planned
      .fold(e => throw new AssertionError(e), identity)
}
