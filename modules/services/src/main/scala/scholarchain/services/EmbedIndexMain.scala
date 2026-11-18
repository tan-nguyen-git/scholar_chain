package scholarchain.services

import scala.collection.mutable
import scala.util.control.NonFatal

import scholarchain.core.ids.RunIds
import scholarchain.core.model.{
  EmbeddingLedgerCounters,
  EmbeddingModelVersion,
  EmbeddingWorkItem,
  IdempotencyOutcome,
  Provenance,
  RunLedgerStatus,
  SemanticSummary,
  SourceRef,
  SourceType,
  VectorDocumentType,
  VectorFilter,
  VectorFilterField,
  VectorFilterTerm,
  VectorIndexName,
  VectorMetadata,
  VectorQuery
}
import scholarchain.core.ports.TableRowSourcePort
import scholarchain.core.validation.{ErrorCode, ValidationError, ValidationErrors}
import scholarchain.rag.embedding.{PrepareContext, SummaryRenderer, WorkBuilder}
import scholarchain.rag.hosted.{
  HttpTransport,
  JdkHttpTransport,
  VoyageConfig,
  VoyageEmbedder,
  RetryPolicy as HostedRetryPolicy
}
import scholarchain.storage.{AwsFailures, RetryPolicy, StorageClock}
import scholarchain.storage.embedding.{
  EmbeddingBatchProcessor,
  EmbeddingIngestionDriver,
  EmbeddingSource,
  IngestionReport,
  EmbeddingTextStore,
  ManifestEmbeddingQueue,
  ModelVectorTargets,
  ObjectStoreEmbeddingIdentityRegistry
}
import scholarchain.storage.load.{
  GuardedObjectStore,
  LoadAbort,
  LoadEnv,
  LoadManifests,
  LoadRunReport,
  LoadSettings,
  RunGuard
}
import scholarchain.storage.parquet.TableRowSources
import scholarchain.storage.s3.S3ObjectStore
import scholarchain.storage.vectors.S3VectorsStore

/** The summary rows of the Spark `_load` s3-vectors manifest, and where they came from. */
final case class SummaryBatch(rows: Vector[SemanticSummary], rowsRead: Long, provenance: Provenance)

/** Reads the summary rows. Injectable so a test needs no export on disk. */
trait SummarySource {
  def read(options: EmbedOptions): Either[String, SummaryBatch]
}

/**
 * Reads the Spark `_load` s3-vectors manifest and its SEMANTIC_SUMMARIES rows from local files. The
 * manifest's `indexName` and `dimension` are never used: the model's 256 and the label win.
 */
final class ManifestSummarySource(rows: TableRowSourcePort = new TableRowSources())
    extends SummarySource {

  def read(options: EmbedOptions): Either[String, SummaryBatch] =
    for {
      root <- options.exportRoot.toRight("--export-root is required")
      directory <- locate(root, options)
      set <- LoadManifests
        .readAll(directory)
        .left
        .map(e => s"the manifests were not read: ${e.render}")
      manifest = set.s3Vectors
      refs = manifest.tables.sortBy(r => (r.table.wire, r.windowId.getOrElse("")))
      decoded <- refs.foldLeft[Either[String, (Vector[SemanticSummary], Long)]](
        Right((Vector.empty, 0L))
      ) { (acc, ref) =>
        acc.flatMap { (seen, read) =>
          rows.read(ref).left.map(e => s"a table was not opened: ${e.render}").flatMap { stream =>
            val result =
              try TableRowSourcePort.decodeAll[SemanticSummary](stream)
              finally stream.close()
            result.left.map(e => s"a table was not read: ${e.render}").flatMap { d =>
              if (d.rowsRead != ref.recordCount)
                Left(
                  s"a table holds ${d.rowsRead} rows but its manifest says ${ref.recordCount}; refused"
                )
              else Right((seen ++ d.rows, read + d.rowsRead))
            }
          }
        }
      }
    } yield SummaryBatch(decoded._1, decoded._2, manifest.provenance)

  /** The `_load` directory of the one export (or the one named by the options). */
  private def locate(root: String, options: EmbedOptions): Either[String, String] = {
    val top = new java.io.File(root)
    val base =
      if (new java.io.File(top, "_load").isDirectory) top
      else new java.io.File(top, "analytics/v1")
    val loadDir = new java.io.File(base, "_load")
    def children(dir: java.io.File, prefix: String): Vector[java.io.File] =
      Option(dir.listFiles()).toVector.flatten
        .filter(f => f.isDirectory && f.getName.startsWith(prefix))
        .sortBy(_.getName)
    val candidates = for {
      graph <- children(loadDir, "graph=")
      run <- children(graph, "run=")
      if options.graphPolicy.forall(_ == graph.getName.stripPrefix("graph="))
      if options.sourceRunId.forall(_ == run.getName.stripPrefix("run="))
    } yield run
    candidates match {
      case Vector(only) => Right(only.getAbsolutePath)
      case Vector() => Left("no load-manifest directory (_load/graph=*/run=*) matches this export")
      case many =>
        Left(
          s"${many.size} load-manifest directories match; pass --source-run-id and --graph-policy"
        )
    }
  }
}

/** Everything a run touches that is not pure logic, so a test can fake each part. */
final case class EmbedDeps(
    source: SummarySource,
    transport: () => HttpTransport,
    clients: () => EmbedClients,
    sleep: Long => Unit,
    now: () => String,
    millis: () => Long = () => System.nanoTime() / 1000000L,
    progress: String => Unit = EmbedDeps.stderrLine
)

object EmbedDeps {

  /** One progress line on stderr, flushed at once. Counts only. */
  def stderrLine(line: String): Unit = {
    System.err.println(line)
    System.err.flush()
  }

  def production: EmbedDeps = EmbedDeps(
    new ManifestSummarySource(),
    () => new JdkHttpTransport(),
    () => new AwsEmbedClients,
    ms => Thread.sleep(ms),
    () => StorageClock.system.nowUtcText()
  )
}

/**
 * The embed-and-index operator runner (stage C of Phase 15; stages S08 and S09 composed). Storage
 * cannot depend on rag, so it lives here, in the composition root. Run it with a classpath exported
 * by sbt, not through sbt:
 *
 * {{{
 * sbt --batch "export services/Runtime/fullClasspath" | tail -1
 * java -cp "<that classpath>" scholarchain.services.EmbedIndexMain --help
 * }}}
 *
 * COMPOSITION. The rows come from the Spark `_load` s3-vectors manifest (storage readers). rag
 * renders them ([[SummaryRenderer]]) and builds the work items and metadata ([[WorkBuilder]]). The
 * Voyage embedder ([[VoyageEmbedder]]) embeds, wrapped in an [[EmbedGuard]]. Storage stores the
 * text objects and the identity records (put-if-absent) and writes the vectors through
 * [[EmbeddingIngestionDriver]], [[ModelVectorTargets]] and [[S3VectorsStore]].
 *
 * TARGET. The base vector bucket (`SC_LOAD_VECTOR_BUCKET`) is passed as the baseline model's
 * bucket, so the target is that existing bucket and its five existing indexes, never a new bucket.
 *
 * SAFETY RAILS, ALL IN CODE. Dry run is the default and builds no client; a missing key refuses
 * before any call; a hard text cap and an estimated-token budget; bounded retries and an error
 * limit; the first 401 or 403 stops the run; no delete, overwrite, bucket, table or index creation
 * (the S3 Vectors client wrapper refuses `createIndex`); idempotent reruns through the identity
 * records (an unchanged item is skipped, so no second Voyage call). Output is scanned for
 * secret-like patterns and withheld on a match.
 *
 * Exit codes: 0 complete, 1 complete with issues, 2 refused, 3 a stage failed, 4 aborted at a limit
 * or at a credentials rejection or after the bounded HTTP 429 waits, 5 the output matched a
 * secret-like pattern and was withheld, 6 stopped cleanly by the wall-clock limit (rerun to
 * resume).
 */
object EmbedIndexMain {

  val ExpectedLabel: String = LoadSettings.ExpectedEmbeddingLabel
  val SpecTransformation = "rag.embed-summaries"

  def main(argv: Array[String]): Unit = {
    val code = run(
      Option(argv).fold(Vector.empty[String])(_.toVector),
      sys.env,
      line => println(line)
    )
    sys.exit(code)
  }

  /** The whole program, with its inputs and outputs injected so a test needs no process. */
  def run(
      argv: Vector[String],
      env: Map[String, String],
      out: String => Unit,
      deps: EmbedDeps = EmbedDeps.production
  ): Int = {
    val lines = mutable.ArrayBuffer.empty[String]
    val code =
      try exec(argv, env, lines += _, deps)
      catch {
        case NonFatal(e) =>
          lines += s"embed runner FAILED: ${AwsFailures.failureClass(e)}"
          3
      }
    val text = lines.mkString("\n")
    LoadRunReport.violation(text) match {
      case Some(what) =>
        out(
          s"embed runner: the output matched the secret-like pattern class '$what' and was withheld"
        )
        5
      case None =>
        out(text)
        code
    }
  }

  // ---- dispatch ---------------------------------------------------------------------------------

  private def exec(
      argv: Vector[String],
      env: Map[String, String],
      say: String => Unit,
      deps: EmbedDeps
  ): Int =
    EmbedOptions.parse(argv) match {
      case Left(message) =>
        say(s"embed runner REFUSED: $message")
        2
      case Right(EmbedCommand.Help) =>
        say(EmbedOptions.help)
        0
      case Right(EmbedCommand.Run(options)) =>
        options.stage match {
          case EmbedStage.DryRun if options.execute =>
            say(
              "embed runner REFUSED: --execute belongs to embed-index and query; embed-dry-run never executes"
            )
            2
          case EmbedStage.DryRun => dryRun(options, env, say, deps)
          case EmbedStage.Index => embedIndex(options, env, say, deps)
          case EmbedStage.Query => query(options, env, say, deps)
        }
    }

  private def refuse(say: String => Unit, message: String): Int = {
    say(s"embed runner REFUSED before any network call: $message")
    2
  }

  private def need(value: Option[String], variable: String): Either[String, String] =
    value.toRight(s"$variable (or the typed-configuration key it overrides) is required here")

  /** The key, from the environment only. Refused when missing, blank or malformed. */
  private def keyOf(env: Map[String, String]): Either[String, String] =
    env
      .get(EmbedEnv.VoyageKey)
      .map(_.trim)
      .filter(k => k.nonEmpty && !k.exists(c => c.isControl || c.isWhitespace))
      .toRight(s"${EmbedEnv.VoyageKey} is missing or malformed in the environment")

  /** The resolved names, with the label and dimension checked against the embedding model. */
  private def settingsOf(
      options: EmbedOptions,
      env: Map[String, String]
  ): Either[String, LoadSettings] =
    for {
      settings <- LoadSettings.resolve(env, options.configFile)
      _ <- LoadSettings.checkVectorModel(settings)
    } yield settings

  // ---- preparation (local files only) -----------------------------------------------------------

  private final case class Prepared(
      model: EmbeddingModelVersion,
      provenance: Provenance,
      runId: String,
      sources: Vector[EmbeddingSource],
      metadata: Map[String, VectorMetadata],
      rowsRead: Long,
      rowsDecoded: Int,
      renderRefused: Int,
      metadataRefused: Int,
      prepareRefused: Int,
      duplicates: Int,
      truncatedFrom: Option[Int],
      perIndex: Map[String, Int],
      availablePerIndex: Map[String, Int],
      characters: Long,
      estimatedTokens: Long,
      factoredTokens: Long
  )

  private def prepare(
      options: EmbedOptions,
      settings: LoadSettings,
      runId: String,
      ragBucket: String,
      deps: EmbedDeps
  ): Either[String, Prepared] =
    for {
      batch <- deps.source.read(options)
      provenance <- Provenance
        .create(
          batch.provenance.sources,
          runId,
          HostedProviders.EmbedderTransformationId,
          HostedProviders.EmbedderTransformationVersion,
          None
        )
        .left
        .map(e => s"the run provenance is invalid: ${e.message}")
      model <- VoyageEmbedder
        .modelVersion(VoyageConfig(dimension = settings.vectorDimension), provenance)
        .left
        .map(e => s"the model record is invalid: ${e.message}")
      _ <- Either.cond(
        model.label == settings.vectorModelLabel,
        (),
        s"the embedder's label does not match ${LoadEnv.VectorModelLabel}; refused"
      )
      rendered = batch.rows.map(s => SummaryRenderer.render(s))
      docs = rendered.collect { case Right(d) => d }
      ctx = PrepareContext(model, ragBucket, runId, None, deps.now())
      result <- WorkBuilder
        .prepare(docs, ctx)
        .left
        .map(e => s"preparing the texts failed: ${e.message}")
    } yield {
      val withMeta = result.prepared
        .map(p => p -> WorkBuilder.metadata(p.doc, ctx))
        .sortBy(_._1.item.workItemId)
      val good = withMeta.collect { case (p, Right(m)) => p -> m }
      // SELECTION, before batching and before every estimate. `good` is in work-item-id order, so
      // the first n texts of an index are always the same texts, and a text's place in its own
      // index's order never exceeds its place in the whole order. Per-index caps first, then the
      // global --max-texts cap, both keeping that order.
      val seen = mutable.Map.empty[String, Int]
      val capped = good.filter { (p, _) =>
        val index = p.item.indexName.wire
        val n = seen.getOrElse(index, 0)
        seen(index) = n + 1
        options.perIndexCaps.get(index).forall(n < _)
      }
      val kept = capped.take(options.maxTexts)
      val sources = kept.map((p, _) => EmbeddingSource(p.item, p.doc.text))
      Prepared(
        model,
        provenance,
        runId,
        sources,
        kept.map((p, m) => p.item.workItemId -> m).toMap,
        batch.rowsRead,
        batch.rows.size,
        rendered.count(_.isLeft),
        withMeta.count(_._2.isLeft),
        result.deadLetters.size,
        result.duplicatesSkipped,
        if (capped.size > options.maxTexts) Some(capped.size) else None,
        kept.groupBy(_._1.item.indexName.wire).map((k, v) => k -> v.size),
        good.groupBy(_._1.item.indexName.wire).map((k, v) => k -> v.size),
        sources.map(_.text.length.toLong).sum,
        sources.map(s => TokenEstimate.of(s.text)).sum,
        sources.map(s => EmbedBatching.tokensOf(s.text, options.tokenEstimateFactor)).sum
      )
    }

  private def describe(p: Prepared, options: EmbedOptions, say: String => Unit): Unit = {
    say(s"model=${p.model.label} dimension=${p.model.dimension}")
    say(
      s"manifest rows read=${p.rowsRead} decoded=${p.rowsDecoded} render-refused=${p.renderRefused} " +
        s"metadata-refused=${p.metadataRefused} prepare-refused=${p.prepareRefused} " +
        s"duplicates-collapsed=${p.duplicates}"
    )
    say(
      s"texts to embed=${p.sources.size} (cap --max-texts=${options.maxTexts}" +
        p.truncatedFrom.fold("")(n => s", TRUNCATED from $n") + ")"
    )
    say(
      "by index: " +
        (if (p.perIndex.isEmpty) "none"
         else p.perIndex.toVector.sortBy(_._1).map((k, v) => s"$k=$v").mkString(" "))
    )
    say(
      "selection per index (selected of available): " +
        VectorIndexName.values.toVector
          .map(_.wire)
          .sorted
          .map { i =>
            val cap = options.perIndexCaps.get(i).fold("no cap")(c => s"cap $c")
            s"$i=${p.perIndex.getOrElse(i, 0)}/${p.availablePerIndex.getOrElse(i, 0)} ($cap)"
          }
          .mkString("; ")
    )
  }

  /** The Voyage requests of the plan, each with its estimated tokens (with the factor). */
  private def requestsOf(p: Prepared, options: EmbedOptions): Vector[Vector[Long]] =
    EmbedBatching.requestPlan(p.sources.map(_.text), manifestSize(p, options), options.pacing)

  /**
   * The texts per batch the run really uses: `--batch-size` is the upper bound, and the batch is
   * also sized so that about 90 percent of one request's token cap is filled, so a batch is one
   * request and few requests are left half empty (a request is a rate-limit slot).
   */
  private def manifestSize(p: Prepared, options: EmbedOptions): Int =
    if (p.sources.isEmpty) options.batchSize
    else {
      val mean = math.max(1.0, p.factoredTokens.toDouble / p.sources.size.toDouble)
      val fit = math.floor(0.9 * options.pacing.requestTokenCap.toDouble / mean).toInt
      math.max(1, math.min(options.batchSize, fit))
    }

  private def batchCount(texts: Int, batchSize: Int): Int =
    if (texts == 0) 0 else (texts + batchSize - 1) / batchSize

  // ---- embed-dry-run ----------------------------------------------------------------------------

  private def dryRun(
      options: EmbedOptions,
      env: Map[String, String],
      say: String => Unit,
      deps: EmbedDeps
  ): Int =
    settingsOf(options, env)
      .flatMap(settings =>
        prepare(
          options,
          settings,
          options.loadRunId.getOrElse(RunIds.newRunId()),
          settings.ragBucket.getOrElse("scholarchain-rag"),
          deps
        )
      ) match {
      case Left(message) => refuse(say, message)
      case Right(p) =>
        say("embed-dry-run: no network call was made, no cloud client was built, no key was read")
        describe(p, options, say)
        val size = manifestSize(p, options)
        val batches = batchCount(p.sources.size, size)
        val requests = requestsOf(p, options)
        val wall = EmbedBatching.minimumWallMillis(requests, options.pacing)
        say(
          s"characters=${p.characters} estimated Voyage tokens=${p.estimatedTokens} " +
            "(characters / 4, an estimate; Voyage reports the real count)"
        )
        say(
          s"estimated real tokens=${p.factoredTokens} (characters / 4 times --token-estimate-factor " +
            s"${options.tokenEstimateFactor})"
        )
        say(
          s"batches=$batches (at most $size texts per batch: --batch-size ${options.batchSize} " +
            "or the number that fills about 90 percent of one request's token cap)"
        )
        say(
          s"voyage requests=${requests.size} (each at most ${options.batchSize} texts and " +
            s"${options.pacing.requestTokenCap} estimated tokens)"
        )
        say(
          s"minimum wall time=${EmbedBatching.duration(wall)} ($wall ms) at " +
            s"--voyage-tokens-per-minute ${options.voyageTokensPerMinute} and " +
            s"--voyage-requests-per-minute ${options.voyageRequestsPerMinute}"
        )
        if (wall > options.maxRunMinutes * 60000L)
          say(
            s"time limit: the plan does NOT fit --max-run-minutes ${options.maxRunMinutes}; " +
              "the run stops at the limit with exit 6 and a rerun resumes"
          )
        else say(s"time limit: the plan fits --max-run-minutes ${options.maxRunMinutes}")
        EmbedOptions.WriteNotice.foreach(l => say(s"if embed-index is run: $l"))
        if (p.factoredTokens > options.maxEstimatedTokens)
          say(
            s"token budget: WOULD ABORT, ${p.factoredTokens} is over --max-estimated-tokens " +
              options.maxEstimatedTokens
          )
        else
          say(
            s"token budget: the plan fits --max-estimated-tokens ${options.maxEstimatedTokens}"
          )
        0
    }

  // ---- embed-index ------------------------------------------------------------------------------

  private final case class Plan(
      settings: LoadSettings,
      region: String,
      rag: String,
      graph: String,
      vector: String,
      runId: String,
      prepared: Prepared
  )

  private def embedPlan(
      options: EmbedOptions,
      env: Map[String, String],
      deps: EmbedDeps
  ): Either[String, Plan] =
    for {
      _ <- Either.cond(
        options.execute,
        (),
        "embed-index needs --execute; run embed-dry-run first"
      )
      runId <- options.loadRunId.toRight("--load-run-id is required for embed-index")
      _ <- keyOf(env)
      settings <- settingsOf(options, env)
      region <- need(settings.region, LoadEnv.Region)
      rag <- need(settings.ragBucket, LoadEnv.RagBucket)
      graph <- need(settings.graphBucket, LoadEnv.GraphBucket)
      vector <- need(settings.vectorBucket, LoadEnv.VectorBucket)
      prepared <- prepare(options, settings, runId, rag, deps)
      _ <- Either.cond(
        prepared.sources.nonEmpty,
        (),
        "no text is left to embed after rendering and the caps"
      )
      _ <- Either.cond(
        prepared.factoredTokens <= options.maxEstimatedTokens,
        (),
        s"the estimate of ${prepared.factoredTokens} tokens is over --max-estimated-tokens " +
          options.maxEstimatedTokens
      )
      _ <- Either.cond(
        !prepared.sources.exists(s =>
          EmbedBatching
            .tokensOf(s.text, options.tokenEstimateFactor) > options.voyageTokensPerMinute
        ),
        (),
        "a text is estimated over --voyage-tokens-per-minute and could never be sent; refused"
      )
    } yield Plan(settings, region, rag, graph, vector, runId, prepared)

  private def missingMetadata =
    ValidationErrors(Vector(ValidationError("metadata", ErrorCode.Missing, "no metadata")))

  private def embedIndex(
      options: EmbedOptions,
      env: Map[String, String],
      say: String => Unit,
      deps: EmbedDeps
  ): Int =
    embedPlan(options, env, deps) match {
      case Left(message) => refuse(say, message)
      case Right(plan) => executeIndex(options, env, plan, say, deps)
    }

  private def executeIndex(
      options: EmbedOptions,
      env: Map[String, String],
      plan: Plan,
      say: String => Unit,
      deps: EmbedDeps
  ): Int = {
    val p = plan.prepared
    val clients = deps.clients()
    val runGuard = new RunGuard(options.abortAfterErrors, 5)
    val embedGuard =
      new EmbedGuard(
        options.maxEstimatedTokens,
        options.abortAfterErrors,
        options.tokenEstimateFactor
      )
    val retry = RetryPolicy(options.maxAttempts, 50L, 2000L)
    val objects =
      new GuardedObjectStore(new S3ObjectStore(clients.s3(plan.region), retry), runGuard)
    val vectorsClient = new GuardedS3VectorsClient(clients.s3Vectors(plan.region), runGuard)
    val key = env.get(EmbedEnv.VoyageKey)
    // PACING. The transport takes a slot in the sliding window before every HTTP attempt and turns a
    // 429 into a wait; the port cuts each call into requests under the per-minute token budget.
    val pacing = options.pacing
    val startMillis = deps.millis()
    val deadline = startMillis + options.maxRunMinutes.toLong * 60000L
    val pacer = new RequestPacer(pacing, deps.millis, deps.sleep)
    val stats = new PacingStats
    val requestPlan = requestsOf(p, options)
    val reported = new java.util.concurrent.atomic.AtomicLong(0L)
    val progress = new EmbedProgress(
      requestPlan.size,
      requestPlan.map(_.sum).sum,
      pacing,
      stats,
      deps.millis,
      startMillis,
      () => reported.get,
      () => vectorsClient.vectorsWritten,
      deps.progress
    )
    val pacedTransport = new PacedTransport(
      deps.transport(),
      pacing,
      pacer,
      deps.millis,
      deps.sleep,
      deadline,
      stats,
      progress.waiting
    )
    val embedderBuilt = VoyageEmbedder.create(
      VoyageConfig(
        dimension = plan.settings.vectorDimension,
        maxTextsPerRequest = options.batchSize,
        retry = HostedRetryPolicy(options.maxAttempts)
      ),
      p.provenance,
      () => key,
      pacedTransport,
      deps.sleep
    )
    val outcome: Int =
      try
        embedderBuilt match {
          case Left(message) => refuse(say, message)
          case Right(embedder) =>
            val pacedPort = new PacedEmbeddingPort(
              embedder,
              pacing,
              options.batchSize,
              pacer,
              deps.millis,
              deadline,
              stats,
              progress,
              () => {
                reported.set(embedder.usage.totalTokens.get)
                embedGuard.checkReported(reported.get)
              }
            )
            val port = new GuardedEmbeddingPort(
              pacedPort,
              embedGuard,
              () => embedder.usage.totalTokens.get
            )
            val texts = new EmbeddingTextStore(objects)
            val registry =
              new ObjectStoreEmbeddingIdentityRegistry(objects, plan.rag, Vector(p.model.label))
            // The base bucket is the baseline model's bucket: the target is the existing bucket.
            val targets = new ModelVectorTargets(
              plan.vector,
              p.model.label,
              bucket => new S3VectorsStore(bucket, vectorsClient, objects, plan.graph, retry)
            )
            val processor = new EmbeddingBatchProcessor(
              port,
              texts,
              registry,
              targets,
              (item: EmbeddingWorkItem) => p.metadata.get(item.workItemId).toRight(missingMetadata),
              deps.now,
              options.maxAttempts
            )
            val driver = new EmbeddingIngestionDriver(
              new ManifestEmbeddingQueue,
              texts,
              processor,
              targets,
              p.model,
              None,
              deps.now,
              manifestSize(p, options),
              math.max(20, options.maxAttempts)
            )
            try {
              say(s"embed-index EXECUTE: ${p.sources.size} texts, run ${plan.runId}")
              say(
                s"pacing: ${requestPlan.size} Voyage requests planned, minimum wall time " +
                  s"${EmbedBatching.duration(EmbedBatching.minimumWallMillis(requestPlan, pacing))}, " +
                  s"${pacing.tokensPerMinute} tokens and ${pacing.requestsPerMinute} requests per minute, " +
                  s"time limit ${options.maxRunMinutes} minutes"
              )
              EmbedOptions.WriteNotice.foreach(say)
              say(
                s"buckets receiving PutObject: rag=${plan.rag} graph=${plan.graph}; " +
                  s"vectors written to: ${plan.vector}"
              )
              verifyIndexes(targets, p, say) match {
                case Left(message) =>
                  say(s"embed runner REFUSED: $message")
                  2
                case Right(_) =>
                  driver.run(plan.runId, p.sources, p.provenance) match {
                    case Left(e) =>
                      say(s"embed-index FAILED: ${e.render}")
                      3
                    case Right(report) =>
                      val counters = report.counters
                      def n(name: String) = counters.getOrElse(name, 0L)
                      say(s"status=${report.status.wire} unembedded=${report.unembedded}")
                      say(
                        s"vectors embedded and written=${n(EmbeddingLedgerCounters.ItemsEmbedded)} " +
                          s"skipped-unchanged=${n(EmbeddingLedgerCounters.ItemsSkippedUnchanged)} " +
                          s"dead-lettered=${n(EmbeddingLedgerCounters.ItemsDeadLettered)} " +
                          s"retried=${n(EmbeddingLedgerCounters.ItemsRetried)} " +
                          s"recovered-from-crash=${n(IngestionReport.ItemsRecoveredFromCrash)}"
                      )
                      say(
                        "vectors written by index: " +
                          report.indexCounts.toVector
                            .sortBy(_._1)
                            .map((k, v) => s"$k=$v")
                            .mkString(" ")
                      )
                      say(
                        s"text objects inserted=${report.textObjectsInserted} " +
                          s"unchanged=${report.textObjectsUnchanged} " +
                          s"refused-before-embedding=${report.refusedBeforeEmbedding}"
                      )
                      say(
                        "dead letters by reason: " +
                          (if (report.deadLettersByReason.isEmpty) "none"
                           else
                             report.deadLettersByReason.toVector
                               .sortBy(_._1)
                               .map((k, v) => s"$k=$v")
                               .mkString(" "))
                      )
                      if (report.status == RunLedgerStatus.Succeeded && report.unembedded == 0) 0
                      else 1
                  }
              }
            } catch {
              case a: EmbedAbort =>
                say(s"embed-index ABORTED: ${a.reason}")
                4
              case a: LoadAbort =>
                say(s"embed-index ABORTED: ${a.reason}")
                4
              case s: EmbedStop =>
                say(s"embed-index STOPPED: ${s.reason}")
                say(
                  s"done so far: voyage requests=${stats.requests} texts embedded=${stats.texts} " +
                    s"vectors written=${vectorsClient.vectorsWritten}; every finished item is " +
                    "recorded, rerun the same command to resume"
                )
                6
            } finally {
              say(
                s"pacing: rate-limit waits=${stats.rateLimitWaits} " +
                  s"waited=${stats.waitedMillis / 1000}s elapsed=" +
                  EmbedBatching.duration(deps.millis() - startMillis)
              )
              val u = embedder.usage.snapshot
              say(
                s"voyage calls (HTTP attempts)=${u("requests")} calls made by the run=${embedGuard.calls} " +
                  s"retries=${u("retries")} texts=${u("texts")} " +
                  s"tokens reported by Voyage=${u("totalTokens")} " +
                  s"estimated tokens sent=${embedGuard.estimatedTokensSent}"
              )
              embedGuard.firstError.foreach(d => say(s"first Voyage error: $d"))
              say(
                s"tokens: estimated=${embedGuard.estimatedTokensSent} " +
                  s"reported=${u("totalTokens")} limit=${options.maxEstimatedTokens}"
              )
              say(
                s"errors: voyage=${embedGuard.errors} storage=${runGuard.errors} " +
                  s"throttles=${runGuard.throttles}; write calls: objects=${objects.putAttempts} " +
                  s"vectors=${vectorsClient.putAttempts}"
              )
            }
        }
      finally clients.close()
    outcome
  }

  /**
   * Verifies the five existing indexes, through the store's `createIndex` over a client that
   * refuses `createIndex`: an existing identical index reports UNCHANGED, anything else (a missing
   * index, a different dimension, metric or filterable set) is a refusal and nothing is created.
   */
  private def verifyIndexes(
      targets: ModelVectorTargets,
      p: Prepared,
      say: String => Unit
  ): Either[String, Unit] =
    targets.ensureIndexes(p.model, p.provenance) match {
      case Left(e) =>
        Left(s"index verification refused: ${e.render}")
      case Right(descriptions) =>
        val notUnchanged = descriptions.filterNot(_.outcome == IdempotencyOutcome.Unchanged)
        if (notUnchanged.nonEmpty)
          Left("an index was not an existing identical one; refused")
        else {
          say(
            s"indexes verified: ${descriptions.size}, all existing, none created (dimension " +
              s"${p.model.dimension}, metric ${p.model.distanceMetric.wire})"
          )
          Right(())
        }
    }

  // ---- query ------------------------------------------------------------------------------------

  private def query(
      options: EmbedOptions,
      env: Map[String, String],
      say: String => Unit,
      deps: EmbedDeps
  ): Int = {
    val setup = for {
      _ <- Either.cond(options.execute, (), "query needs --execute")
      text <- options.queryText.toRight("--query-text is required")
      _ <- keyOf(env)
      settings <- settingsOf(options, env)
      region <- need(settings.region, LoadEnv.Region)
      vector <- need(settings.vectorBucket, LoadEnv.VectorBucket)
      index <- VectorIndexName.values
        .find(_.wire == options.indexName.getOrElse(EmbedOptions.DefaultQueryIndex))
        .toRight(
          s"--index must be one of ${VectorIndexName.values.map(_.wire).mkString(", ")}"
        )
      filter <- options.filterKind match {
        case None => Right(VectorFilter.empty)
        case Some(kind) =>
          VectorDocumentType.values
            .find(_.wire == kind)
            .toRight(
              s"--filter-kind must be one of ${VectorDocumentType.values.map(_.wire).mkString(", ")}"
            )
            .map(t =>
              VectorFilter(
                Vector(VectorFilterTerm(VectorFilterField.DocumentType, Vector(t.wire))),
                Vector.empty
              )
            )
      }
      source = SourceRef(SourceType.Dblp, "embed-query", "v0", "embed-query")
      provenance <- Provenance
        .create(
          Vector(source),
          options.loadRunId.getOrElse(RunIds.newRunId()),
          HostedProviders.EmbedderTransformationId,
          HostedProviders.EmbedderTransformationVersion,
          None
        )
        .left
        .map(e => s"the query provenance is invalid: ${e.message}")
    } yield (text, settings, region, vector, index, filter, provenance)

    setup match {
      case Left(message) => refuse(say, message)
      case Right((text, settings, region, vector, index, filter, provenance)) =>
        val key = env.get(EmbedEnv.VoyageKey)
        val clients = deps.clients()
        val runGuard = new RunGuard(options.abortAfterErrors, 5)
        val embedGuard = new EmbedGuard(options.maxEstimatedTokens, options.abortAfterErrors)
        try
          VoyageEmbedder.create(
            VoyageConfig(
              dimension = settings.vectorDimension,
              retry = HostedRetryPolicy(options.maxAttempts)
            ),
            provenance,
            () => key,
            deps.transport(),
            deps.sleep
          ) match {
            case Left(message) => refuse(say, message)
            case Right(documentEmbedder) =>
              val embedder = documentEmbedder.forQueries
              val port = new GuardedEmbeddingPort(
                embedder,
                embedGuard,
                () => embedder.usage.totalTokens.get
              )
              val store = new S3VectorsStore(
                vector,
                new GuardedS3VectorsClient(clients.s3Vectors(region), runGuard),
                new RefusingObjectStore,
                settings.graphBucket.orElse(settings.ragBucket).getOrElse(vector),
                RetryPolicy(options.maxAttempts, 50L, 2000L)
              )
              try {
                say(
                  s"query EXECUTE: index=${index.wire} topK=${options.topK} " +
                    s"filter=${options.filterKind
                        .fold("none")(k => s"documentType=$k (EXPERIMENTAL)")}"
                )
                port.embed(Vector(text)) match {
                  case Left(e) =>
                    say(s"query FAILED embedding the text: ${e.detail}")
                    3
                  case Right(vectors) =>
                    store.query(
                      VectorQuery(index, vectors.head, options.topK, filter, includeMetadata = true)
                    ) match {
                      case Left(e) =>
                        say(s"query FAILED: ${e.render}")
                        if (options.filterKind.isDefined)
                          say(
                            "--filter-kind is EXPERIMENTAL: the S3 Vectors filter wire form is " +
                              "UNVERIFIED (docs/storage.md section 9.2); rerun without --filter-kind"
                          )
                        3
                      case Right(matches) =>
                        say(s"results=${matches.size}")
                        matches.zipWithIndex.foreach { (m, i) =>
                          val meta = m.metadata
                          say(
                            f"#${i + 1} key=${m.vectorKey} distance=${m.score}%.6f " +
                              s"documentType=${meta.fold("n/a")(_.documentType.wire)} " +
                              s"subjectId=${meta.fold("n/a")(_.subjectId)}"
                          )
                          meta.foreach { md =>
                            say(
                              s"    provenance: source=${md.source.fold("n/a")(_.wire)} " +
                                s"runId=${md.runId} window=" +
                                s"${md.windowStartYear.fold("n/a")(_.toString)}-" +
                                s"${md.windowEndYear.fold("n/a")(_.toString)} " +
                                s"graphPolicy=${md.graphPolicyVersion} " +
                                s"identityPolicy=${md.identityPolicyVersion}"
                            )
                          }
                          m.textPointer.foreach { tp =>
                            say(s"    text: key=${tp.objectKey} hash=${tp.contentHash}")
                          }
                        }
                        0
                    }
                }
              } catch {
                case a: EmbedAbort =>
                  say(s"query ABORTED: ${a.reason}")
                  4
                case a: LoadAbort =>
                  say(s"query ABORTED: ${a.reason}")
                  4
              } finally {
                val u = embedder.usage.snapshot
                say(
                  s"voyage calls (HTTP attempts)=${u("requests")} tokens reported by Voyage=${u("totalTokens")}"
                )
              }
          }
        finally clients.close()
    }
  }
}
