package scholarchain.rag.runtime

import scholarchain.core.ids.{IdKind, StableIds}
import scholarchain.core.json.Utf8Order
import scholarchain.core.model.{DistanceMetric, Provenance, SourceRef, SourceType}
import scholarchain.core.ports.{
  BridgeRankingMeasure,
  EmbeddingPort,
  EvidenceBundleStore,
  EvidenceIndexStore,
  GraphQueryName,
  GraphStorePort,
  ObjectStorePort,
  QuerySessionStore,
  ResearcherDirectoryPort,
  VectorStorePort
}
import scholarchain.rag.embedding.{ChunkPolicy, SummaryRenderer, WorkBuilder}

/** Version labels of the runtime logic. Every audit record names them. */
object RuntimeVersions {
  val Planner = "rag-planner-v1"
  val Resolver = "rag-resolver-v1"
  val GraphEvidence = "rag-graph-evidence-v1"
  val Semantic = "rag-semantic-v1"
  val Fusion = "rag-fusion-v1"
  val Synthesis = "rag-synthesis-v1"
  // v2 (human decision 16): the shown claim text is rendered from the verified statements.
  // v3 (Phase 10, L3/N1): the report records the action actually shown (a VERIFIED claim shown
  // in part is WEAKENED), the rendered shown-text hash and the answer ordinal.
  val Verifier = "rag-verify-v3"
  // v2 (Phase 10): the audit records one entry per drafted claim (QueryAudit version 2) and the
  // stage writes the evidence index after the bundle.
  val Audit = "rag-audit-v2"
}

/** Transformation identifiers of the runtime stages (Provenance.transformationId). */
object RuntimeTransformations {
  val Plan = "rag.plan-query"
  val Resolve = "rag.resolve-researchers"
  val GraphEvidence = "rag.graph-evidence"
  val Semantic = "rag.semantic-context"
  val Evidence = "rag.build-evidence"
  val Synthesis = "rag.synthesize-answer"
  val Verify = "rag.verify-claims"
  val Audit = "rag.audit-query"
  val IndexEvidence = "rag.index-evidence"
}

/** Time source. Injected so that every latency and timeout is testable. */
trait RuntimeClock {
  def nowMillis(): Long
  final def nowInstant(): String = java.time.Instant.ofEpochMilli(nowMillis()).toString
}

object RuntimeClock {
  val system: RuntimeClock = new RuntimeClock {
    def nowMillis(): Long = System.currentTimeMillis()
  }

  /** A clock that starts at `startMillis` and advances `stepMillis` on every reading. */
  final class Stepping(startMillis: Long, stepMillis: Long) extends RuntimeClock {
    private var current = startMillis
    def nowMillis(): Long = {
      val t = current
      current += stepMillis
      t
    }
  }
}

/**
 * Bounds of one query. Every bound is a ceiling the runtime enforces; nothing in a question or in a
 * model output can raise one.
 *
 * @param scanLimit
 *   row bound of a ranking scan used to find one researcher's stored value; a researcher outside
 *   the first `scanLimit` rows is reported as missing evidence
 * @param graphCallTimeoutMillis
 *   a graph call that takes longer is discarded and reported as missing evidence
 * @param queryDeadlineMillis
 *   no graph call starts after this much time has passed since graph retrieval started
 * @param maxEvidenceDataChars
 *   context budget: the most characters of evidence JSON sent to the synthesis model
 * @param maxAuditProvenanceChars
 *   the most base64 characters the provenance handed to the object store with the audit record may
 *   take, so that an object store that keeps provenance in object metadata can persist it. The
 *   default equals the storage S3 adapter's documented cap
 *   (`S3ObjectStore.MaxProvenanceMetadataChars`, a module contract of storage, 1536); rag cannot
 *   import it, so the composition root sets this value when the adapter's cap changes. That
 *   provenance is the RUN-LEVEL one ([[AuditStage.metadataProvenance]]: the query and the graph-run
 *   sources), whose size depends on the configuration alone; a configuration whose run-level
 *   provenance does not fit is refused ([[RuntimeConfig.errors]]). The audit record's full
 *   per-source provenance is in its body, which this cap does not limit (human decision 13).
 */
final case class RuntimeLimits(
    defaultGraphLimit: Int = 10,
    maxGraphLimit: Int = 50,
    defaultVectorLimit: Int = 5,
    maxVectorLimit: Int = 20,
    defaultPathDepth: Int = 4,
    maxPathDepth: Int = 6,
    maxNames: Int = 3,
    maxOperations: Int = 4,
    maxTerms: Int = 3,
    maxQuestionChars: Int = 2000,
    scanLimit: Int = GraphQueryName.RuntimeMaxRows,
    maxGraphCalls: Int = 60,
    graphCallTimeoutMillis: Long = 2000L,
    queryDeadlineMillis: Long = 20000L,
    maxEvidenceItems: Int = 80,
    maxEvidenceDataChars: Int = 60000,
    maxClaims: Int = 12,
    maxClaimChars: Int = 600,
    lookupLimit: Int = 10,
    maxAuditProvenanceChars: Int = 1536
) {
  def errors: Vector[String] = {
    def pos(name: String, v: Long) = if (v > 0) Vector.empty else Vector(s"$name must be > 0")
    pos("defaultGraphLimit", defaultGraphLimit.toLong) ++ pos(
      "maxGraphLimit",
      maxGraphLimit.toLong
    ) ++
      pos("defaultVectorLimit", defaultVectorLimit.toLong) ++
      pos("defaultPathDepth", defaultPathDepth.toLong) ++
      pos("maxGraphCalls", maxGraphCalls.toLong) ++
      pos("graphCallTimeoutMillis", graphCallTimeoutMillis) ++
      pos("queryDeadlineMillis", queryDeadlineMillis) ++
      pos("maxEvidenceItems", maxEvidenceItems.toLong) ++
      pos("maxEvidenceDataChars", maxEvidenceDataChars.toLong) ++
      pos("maxClaims", maxClaims.toLong) ++ pos("lookupLimit", lookupLimit.toLong) ++
      pos("maxAuditProvenanceChars", maxAuditProvenanceChars.toLong) ++
      (if (defaultGraphLimit <= maxGraphLimit && maxGraphLimit <= GraphQueryName.RuntimeMaxRows)
         Vector.empty
       else Vector("graph limits must satisfy default <= max <= GraphQueryName.RuntimeMaxRows")) ++
      (if (defaultVectorLimit <= maxVectorLimit && maxVectorLimit <= 20) Vector.empty
       else Vector("vector limits must satisfy default <= max <= 20")) ++
      (if (defaultPathDepth <= maxPathDepth && maxPathDepth <= 8) Vector.empty
       else Vector("path depth must satisfy default <= max <= 8")) ++
      (if (scanLimit >= 1 && scanLimit <= GraphQueryName.RuntimeMaxRows) Vector.empty
       else Vector("scanLimit must be in [1, GraphQueryName.RuntimeMaxRows]")) ++
      (if (maxNames >= 1 && maxNames <= 3) Vector.empty
       else Vector("maxNames must be in [1, 3]")) ++
      (if (maxClaims <= 12 && maxClaimChars <= 600) Vector.empty
       else Vector("maxClaims and maxClaimChars may not exceed the answer-draft schema"))
  }
}

/**
 * Configuration of the runtime workflow. Every name here is a LOGICAL name from configuration;
 * nothing is taken from a question or from a model output.
 *
 * @param runtimeRunId
 *   the pipeline run of this runtime deployment; the `pipelineRunId` of every runtime record
 * @param graphSources
 *   the snapshot-level sources of the Spark export the graph store holds (for example the
 *   `j09-export:<run>` reference), attached to graph evidence: graph rows carry their Spark run but
 *   no source record of their own
 * @param graphSourceRunId
 *   the Spark run of the graph, used for the rows of the Phase 7 queries, which carry no run
 * @param defaultWindowId
 *   the window used when a question names no year
 * @param acceptedTemplateVersions
 *   rag render and chunk template versions whose vectors retrieval accepts; a vector of any other
 *   template is stale and is dropped (Phase 8 reviewer finding 8)
 * @param auditBucket
 *   logical bucket of the audit records
 * @param textPointerBuckets
 *   ALLOWLIST of the logical buckets semantic retrieval may read a text from (review finding F3). A
 *   vector's metadata names its text pointer, and metadata is stored data, not configuration: a
 *   pointer to any other bucket is dropped as FOREIGN_POINTER and never read. EMPTY BY DEFAULT, so
 *   a deployment that configures no text bucket reads no text (fail closed); the composition root
 *   sets it to the bucket the embedding stage wrote (`PrepareContext.textBucket`).
 * @param textPointerKeyPrefixes
 *   allowed key prefixes of a text pointer. A key must be `<prefix><index>/...` for the index the
 *   match came from, with no empty, `.` or `..` segment, no backslash and no control character; the
 *   default is the embedding stage's layout ([[scholarchain.rag.embedding.WorkBuilder.KeyPrefix]])
 */
final case class RuntimeConfig(
    runtimeRunId: String,
    identityPolicyVersion: String,
    graphPolicyVersion: String,
    defaultWindowId: String,
    graphSources: Vector[SourceRef],
    graphSourceRunId: String,
    auditBucket: String,
    codeVersion: Option[String] = None,
    apiName: String = "scholarchain-api",
    apiVersion: String = "v1",
    similarityFloor: Double = 0.75,
    defaultBridgeMeasure: BridgeRankingMeasure = BridgeRankingMeasure.ParticipationCoefficient,
    vectorDistance: DistanceMetric = DistanceMetric.Cosine,
    acceptedTemplateVersions: Set[String] =
      Set(SummaryRenderer.TemplateVersion, ChunkPolicy.Default.version),
    limits: RuntimeLimits = RuntimeLimits(),
    textPointerBuckets: Set[String] = Set.empty,
    textPointerKeyPrefixes: Vector[String] = Vector(WorkBuilder.KeyPrefix)
) {

  /**
   * True when a text pointer of a match from `index` may be read: its bucket is allowlisted, and
   * its key is `<prefix><index>/<rest>` for an allowlisted prefix, with a safe rest (no empty, `.`
   * or `..` segment, no backslash, no control character).
   */
  def textPointerAllowed(index: String, bucket: String, key: String): Boolean =
    bucket != null && key != null && textPointerBuckets.contains(bucket) &&
      !key.exists(c => c.isControl || c == '\\') &&
      textPointerKeyPrefixes.exists { p =>
        val head = s"$p$index/"
        key.startsWith(head) && {
          val segments = key.substring(head.length).split("/", -1).toVector
          segments.nonEmpty && segments.forall(s => s.nonEmpty && s != "." && s != "..")
        }
      }

  def errors: Vector[String] = {
    val base = fieldErrors
    // Human decision 13: the run-level audit metadata provenance must fit the cap for every query.
    // Query IDs have one fixed length, so measuring it once for a template ID proves it.
    if (base.nonEmpty) base
    else
      AuditStage.metadataProvenanceChars(this) match {
        case Left(e) => Vector(s"the run-level audit provenance is invalid: $e")
        case Right(n) if n > limits.maxAuditProvenanceChars =>
          Vector(
            s"the run-level audit provenance (query and graphSources) takes $n base64 " +
              s"characters, over maxAuditProvenanceChars ${limits.maxAuditProvenanceChars}"
          )
        case Right(_) => Vector.empty
      }
  }

  private def fieldErrors: Vector[String] =
    (if (IdKind.Run.isValid(runtimeRunId)) Vector.empty
     else Vector("runtimeRunId is not a run ID")) ++
      (if (IdKind.Run.isValid(graphSourceRunId)) Vector.empty
       else Vector("graphSourceRunId is not a run ID")) ++
      (if (StableIds.parseWindowId(defaultWindowId).isDefined) Vector.empty
       else Vector("defaultWindowId is not a window ID")) ++
      (if (graphSources != null && graphSources.nonEmpty) Vector.empty
       else Vector("graphSources must name at least one source")) ++
      (if (Option(identityPolicyVersion).exists(_.trim.nonEmpty)) Vector.empty
       else Vector("identityPolicyVersion is blank")) ++
      (if (Option(graphPolicyVersion).exists(_.trim.nonEmpty)) Vector.empty
       else Vector("graphPolicyVersion is blank")) ++
      (if (Option(auditBucket).exists(_.trim.nonEmpty)) Vector.empty
       else Vector("auditBucket is blank")) ++
      (if (similarityFloor > 0.0 && similarityFloor <= 1.0) Vector.empty
       else Vector("similarityFloor must be in (0, 1]")) ++
      (if (acceptedTemplateVersions.nonEmpty) Vector.empty
       else Vector("acceptedTemplateVersions is empty")) ++
      (if (
         textPointerBuckets != null && textPointerBuckets.forall(b => b != null && b.trim.nonEmpty)
       )
         Vector.empty
       else Vector("textPointerBuckets holds a blank bucket")) ++
      (if (
         textPointerKeyPrefixes != null && textPointerKeyPrefixes.nonEmpty &&
         textPointerKeyPrefixes.forall(p =>
           p != null && p.nonEmpty && p.endsWith("/") && !p.startsWith("/") &&
             !p.split("/").exists(s => s.isEmpty || s == "." || s == "..")
         )
       ) Vector.empty
       else
         Vector(
           "textPointerKeyPrefixes must be non-empty prefixes ending in '/' with no empty, '.' or '..' segment"
         )) ++
      limits.errors

  def validated: Either[String, RuntimeConfig] =
    if (errors.isEmpty) Right(this) else Left(errors.mkString("; "))

  /** The default window's first and last year. */
  def defaultYears: (Int, Int) =
    StableIds.parseWindowId(defaultWindowId).map((_, a, b) => (a, b)).getOrElse((0, 0))
}

/**
 * The core ports the workflow reads and writes. rag reaches storage only through these (CLAUDE.md).
 * Semantic retrieval and audit persistence are optional: without them the workflow reports the gap
 * instead of failing.
 *
 * @param evidenceIndex
 *   the evidence-ID to bundle-ID index (Phase 10, human decision 4), written after the bundle
 *   ([[AuditStage.persistIndex]]). `None` means not configured: nothing is indexed, which is not an
 *   error (the index is rebuildable from the bundles), and [[AuditWrite.indexPersisted]] is false.
 */
final case class RuntimePorts(
    graph: GraphStorePort,
    directory: ResearcherDirectoryPort,
    vectors: Option[VectorStorePort] = None,
    embedder: Option[EmbeddingPort] = None,
    texts: Option[ObjectStorePort] = None,
    auditObjects: Option[ObjectStorePort] = None,
    bundles: Option[EvidenceBundleStore] = None,
    sessions: Option[QuerySessionStore] = None,
    evidenceIndex: Option[EvidenceIndexStore] = None
)

/** Provenance construction shared by the stages. */
object RuntimeProvenance {

  def querySource(config: RuntimeConfig, queryId: String): SourceRef =
    SourceRef(SourceType.ScholarChainQuery, config.apiName, config.apiVersion, queryId)

  /** Distinct sources in a stable order. */
  def normalize(sources: Vector[SourceRef]): Vector[SourceRef] =
    sources.filter(_ != null).distinct.sorted(using SourceRef.ordering)

  def of(
      sources: Vector[SourceRef],
      runId: String,
      transformationId: String,
      transformationVersion: String,
      codeVersion: Option[String]
  ): Either[String, Provenance] =
    Provenance
      .create(normalize(sources), runId, transformationId, transformationVersion, codeVersion)
      .left
      .map(_.message)

  /** A runtime record's provenance: the query plus any evidence sources, under the runtime run. */
  def runtime(
      config: RuntimeConfig,
      queryId: String,
      extra: Vector[SourceRef],
      transformationId: String,
      transformationVersion: String
  ): Either[String, Provenance] =
    of(
      querySource(config, queryId) +: extra,
      config.runtimeRunId,
      transformationId,
      transformationVersion,
      config.codeVersion
    )

  /** Stable unsigned UTF-8 order of distinct strings. */
  def sortedDistinct(values: Iterable[String]): Vector[String] =
    values.toVector.distinct.sorted(using Utf8Order.ordering)
}
