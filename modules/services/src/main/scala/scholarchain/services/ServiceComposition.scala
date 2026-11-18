package scholarchain.services

import software.amazon.awssdk.services.dynamodb.DynamoDbClient

import scholarchain.core.config.ScholarChainConfig
import scholarchain.core.ids.StableIds
import scholarchain.core.model.{LlmProviderKind, SourceRef, WindowKind}
import scholarchain.core.ports.*
import scholarchain.rag.runtime.{
  AuditStage,
  CollaborationWorkflow,
  RuntimeClock,
  RuntimeConfig,
  RuntimeLimits,
  RuntimePorts
}
import scholarchain.services.app.*
import scholarchain.services.http.{ApiRoutes, BearerAuth}
import scholarchain.services.resilience.*
import scholarchain.storage.RetryPolicy
import scholarchain.storage.dynamodb.{
  DynamoEvidenceBundleStore,
  DynamoEvidenceIndexStore,
  DynamoIdempotencyStore,
  DynamoQueryJobStore,
  DynamoQuerySessionStore
}
import scholarchain.storage.s3.S3ObjectStore

/**
 * The adapters the composition root wires the services over. Everything here is a core port or a
 * client of a storage adapter; the composition root never builds a store of its own.
 *
 * LOCAL ONLY (Phase 10). `dynamo` is the storage module's in-memory `LocalDynamoDbClient` under
 * which the storage DynamoDB adapters run unchanged; `graph` is `LocalAnalyticsGraphStore` over the
 * analytics export (or a bounded fixture in tests); `directory` is `LocalResearcherDirectory`;
 * `llm` the deterministic local rule model; `embedder` the hash embedder. THE CLOUD SEAM: a real
 * deployment passes a `DynamoDbClient` for DynamoDB, a `NeptuneGraphStore`, an `S3ObjectStore` over
 * an S3 client and an `S3VectorsStore`. This class builds no AWS client; [[SemanticFactory]] (the
 * composition's start-up path in `Main`) builds the S3 and S3 Vectors clients of semantic retrieval
 * and passes the read-only adapters in here.
 *
 * @param objects
 *   the object store of the audit records and the persisted results (the audit bucket)
 * @param texts
 *   the object store semantic retrieval reads texts from; with `vectors` and `embedder`, all three
 *   or none
 */
final case class Backends(
    graph: GraphStorePort,
    directory: ResearcherDirectoryPort,
    llm: LlmPort,
    objects: ObjectStorePort,
    dynamo: DynamoDbClient,
    vectors: Option[VectorStorePort] = None,
    embedder: Option[EmbeddingPort] = None,
    texts: Option[ObjectStorePort] = None
)

/**
 * The composition root of the REST services: the ONLY place where storage adapters, the rag
 * workflow and the HTTP layer meet (CLAUDE.md). It builds every component once, puts every
 * downstream port behind its breaker, and owns the thread pools ([[close]] stops them).
 */
final class ServiceComposition private (
    val routes: ApiRoutes,
    val resilience: Resilience,
    val metrics: Metrics,
    val queries: QueryService,
    val runtime: RuntimeConfig,
    val settings: ServiceSettings,
    execution: Execution
) extends AutoCloseable {
  def close(): Unit = execution.close()
}

object ServiceComposition {

  /** Probe identifiers of the readiness checks: well formed, and never written by anything. */
  val ProbeJobId = "job-00000000-0000-4000-8000-000000000000"
  val ProbeKeyHash: String = "idk:" + "0" * 64
  val ProbeBundleId: String = "evb:" + "0" * 64
  val ProbeEvidenceId: String = "ev:" + "0" * 64
  val ProbeResearcherId: String = "scr:v1:" + "0" * 64
  val ProbeObjectKey = "readiness/probe.json"

  /**
   * Derives the workflow configuration from the core configuration and the deployment's graph run,
   * as the composition root must (docs/runtime-agents.md section 11 items 9 and 10):
   *
   *   - `textPointerBuckets` is the RAG bucket the embedding stage wrote its texts to
   *     (`storage.ragBucket`), so semantic retrieval reads texts from that bucket only;
   *   - the audit records and the persisted results go to the same logical bucket;
   *   - `maxAuditProvenanceChars` equals the storage S3 adapter's metadata cap;
   *   - the graph and vector limits and the path depth are those of `retrieval.*` within the
   *     runtime ceilings, and no graph call starts after the job deadline (F9: the services bound
   *     every traversal by the job deadline and interrupt the workflow at it).
   */
  def runtimeConfigFor(
      config: ScholarChainConfig,
      runtimeRunId: String,
      graphSources: Vector[SourceRef],
      graphSourceRunId: String,
      codeVersion: Option[String]
  ): Either[String, RuntimeConfig] = {
    val base = RuntimeLimits()
    val maxGraph = math.min(config.retrieval.graphLimit, GraphQueryName.RuntimeMaxRows)
    val maxVector = math.min(config.retrieval.vectorLimit, 20)
    val maxDepth = math.min(config.retrieval.maxPathDepth, 8)
    val limits = base.copy(
      defaultGraphLimit = math.min(base.defaultGraphLimit, maxGraph),
      maxGraphLimit = maxGraph,
      defaultVectorLimit = math.min(base.defaultVectorLimit, maxVector),
      maxVectorLimit = maxVector,
      defaultPathDepth = math.min(base.defaultPathDepth, maxDepth),
      maxPathDepth = maxDepth,
      graphCallTimeoutMillis =
        math.min(base.graphCallTimeoutMillis, config.neptune.queryTimeoutMs.toLong),
      queryDeadlineMillis =
        math.min(base.queryDeadlineMillis, config.operations.jobDeadlineMs.toLong),
      maxAuditProvenanceChars = S3ObjectStore.MaxProvenanceMetadataChars
    )
    for {
      window <- StableIds.windowId(
        WindowKind.FixedRange,
        config.graph.windowStartYear,
        config.graph.windowEndYear
      )
      rc <- RuntimeConfig(
        runtimeRunId = runtimeRunId,
        identityPolicyVersion = config.entityResolution.policyVersion,
        graphPolicyVersion = config.graph.policyVersion,
        defaultWindowId = window,
        graphSources = graphSources,
        graphSourceRunId = graphSourceRunId,
        auditBucket = config.storage.ragBucket,
        codeVersion = codeVersion,
        limits = limits,
        textPointerBuckets = Set(config.storage.ragBucket)
      ).validated
    } yield rc
  }

  /** Consistency checks of the composition itself; empty when it may be built. */
  def compositionErrors(runtime: RuntimeConfig, backends: Backends): Vector[String] = {
    val semantic = Vector(backends.vectors, backends.embedder, backends.texts).map(_.isDefined)
    (if (semantic.forall(identity) || semantic.forall(!_)) Vector.empty
     else Vector("vectors, embedder and texts must be configured together or not at all")) ++
      (if (!semantic.head || runtime.textPointerBuckets.nonEmpty) Vector.empty
       else
         Vector(
           "semantic retrieval is configured but textPointerBuckets is empty: no text could be read"
         )) ++
      (if (runtime.limits.maxAuditProvenanceChars <= S3ObjectStore.MaxProvenanceMetadataChars)
         Vector.empty
       else Vector("maxAuditProvenanceChars exceeds the object store's metadata cap"))
  }

  def build(
      config: ScholarChainConfig,
      runtime: RuntimeConfig,
      backends: Backends,
      auth: BearerAuth,
      settings: ServiceSettings = ServiceSettings.default,
      clock: RuntimeClock = RuntimeClock.system
  ): Either[String, ServiceComposition] =
    for {
      s <- settings.validated
      rc <- runtime.validated
      _ <- {
        val e = compositionErrors(rc, backends)
        if (e.isEmpty) Right(()) else Left(e.mkString("; "))
      }
    } yield assemble(config, rc, backends, auth, s, clock)

  private def assemble(
      config: ScholarChainConfig,
      runtime: RuntimeConfig,
      b: Backends,
      auth: BearerAuth,
      settings: ServiceSettings,
      clock: RuntimeClock
  ): ServiceComposition = {
    val r = new Resilience(settings.breaker, settings.retry, () => clock.nowMillis())
    // The storage adapters are built with no retry of their own: the bounded read retries are the
    // services' (human decision 7), and writes are never retried.
    val none = RetryPolicy.none
    val d = config.dynamodb
    val jobs = new ResilientJobs(new DynamoQueryJobStore(d.queryJobTable, b.dynamo, none), r)
    val idempotency =
      new ResilientIdempotency(new DynamoIdempotencyStore(d.idempotencyTable, b.dynamo, none), r)
    val bundles =
      new ResilientBundles(new DynamoEvidenceBundleStore(d.evidenceBundleTable, b.dynamo, none), r)
    val sessions =
      new ResilientSessions(new DynamoQuerySessionStore(d.querySessionTable, b.dynamo, none), r)
    val index =
      new ResilientEvidenceIndex(
        new DynamoEvidenceIndexStore(d.evidenceIndexTable, b.dynamo, none),
        r
      )
    val graph = new ResilientGraph(b.graph, r)
    val directory = new ResilientDirectory(b.directory, r)
    val objects = new ResilientObjects(b.objects, r, Downstream.Objects)
    val llm = new ResilientLlm(b.llm, r)
    val ports = RuntimePorts(
      graph,
      directory,
      b.vectors.map(new ResilientVectors(_, r)),
      b.embedder.map(new ResilientEmbedder(_, r)),
      b.texts.map(new ResilientObjects(_, r, Downstream.Texts)),
      Some(objects),
      Some(bundles),
      Some(sessions),
      Some(index)
    )
    val workflow = new CollaborationWorkflow(ports, runtime, llm, clock)
    val exec = new Execution(settings)
    val results = new ResultStore(objects, runtime)
    val metrics = new Metrics(r)
    val queries = new QueryService(
      runtime,
      config.operations,
      jobs,
      idempotency,
      results,
      workflow,
      b.llm.model.providerKind == LlmProviderKind.LocalDeterministic,
      exec,
      clock,
      settings
    )
    def answered[A](result: => StorageResult[A]): Boolean =
      result.fold(e => !r.isFailure(e), _ => true)
    val graphProbe = GraphRead
      .of(
        GraphQueryName.ComponentSummaryByWindow,
        Map("windowId" -> GraphValue.Text(runtime.defaultWindowId)),
        1
      )
      .toOption
    val probes = Vector(
      Probe(Downstream.Graph, graphProbe.map(g => () => answered(graph.read(g)))),
      Probe(
        Downstream.Directory,
        Some(() => answered(directory.candidate(ProbeResearcherId, runtime.identityPolicyVersion)))
      ),
      Probe(Downstream.Jobs, Some(() => answered(jobs.byJobId(ProbeJobId)))),
      Probe(Downstream.Idempotency, Some(() => answered(idempotency.byKeyHash(ProbeKeyHash)))),
      Probe(Downstream.Bundles, Some(() => answered(bundles.byBundleId(ProbeBundleId)))),
      Probe(Downstream.EvidenceIndex, Some(() => answered(index.bundlesOf(ProbeEvidenceId, 1)))),
      Probe(
        Downstream.Sessions,
        Some(() => answered(sessions.byQueryId(AuditStage.TemplateQueryId)))
      ),
      Probe(
        Downstream.Objects,
        Some(() => answered(objects.exists(ObjectRef(runtime.auditBucket, ProbeObjectKey), None)))
      ),
      Probe(Downstream.Llm, None)
    ) ++ (if (b.vectors.isDefined)
            Vector(Probe(Downstream.Vectors, None), Probe(Downstream.Embedder, None))
          else Vector.empty)
    val readiness = new Readiness(probes, r, exec, settings.timeouts.readinessCheckMillis)
    val routes = new ApiRoutes(
      auth,
      queries,
      new EvidenceService(index, bundles, settings),
      new GraphExplorer(graph, runtime.defaultWindowId, settings),
      new ExplainService(results, bundles),
      readiness,
      metrics,
      exec,
      settings,
      runtime.limits.maxQuestionChars
    )
    new ServiceComposition(routes, r, metrics, queries, runtime, settings, exec)
  }
}
