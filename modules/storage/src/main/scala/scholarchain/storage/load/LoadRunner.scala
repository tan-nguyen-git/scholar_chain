package scholarchain.storage.load

import scala.util.control.NonFatal

import scholarchain.core.model.{
  IdempotencyOutcome,
  OutputTableRef,
  Provenance,
  SourceRef,
  SourceType,
  WindowPairKey
}
import scholarchain.core.ports.{
  ObjectContent,
  ObjectPutRequest,
  ObjectRef,
  ObjectStorePort,
  StorageError,
  TableRowSourcePort
}
import scholarchain.storage.{AwsFailures, ProvenanceDepth, RetryPolicy, StorageClock}
import scholarchain.storage.dynamodb.{
  DynamoArtifactRegistryStore,
  DynamoItems,
  DynamoServingTable,
  LocalDynamoDbClient
}
import scholarchain.storage.parquet.TableRowSources
import scholarchain.storage.s3.{LocalObjectStore, S3Layout, S3ObjectStore}
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.dynamodb.DynamoDbClient
import software.amazon.awssdk.services.dynamodb.model.AttributeValue
import software.amazon.awssdk.services.s3.S3Client

/**
 * Where the runner gets its cloud clients, and the only place it can. A DRY RUN never calls it, so
 * a dry run cannot reach a service. The real implementation builds the clients from the region
 * alone and leaves credentials to the SDK's default provider chain.
 */
trait LoadClients {
  def s3(region: String): S3Client
  def dynamoDb(region: String): DynamoDbClient
  def close(): Unit
}

/** The default AWS credential chain, nothing else: no profile name, key or endpoint is set here. */
final class AwsLoadClients extends LoadClients {
  private var s3Client: Option[S3Client] = None
  private var dynamoClient: Option[DynamoDbClient] = None

  def s3(region: String): S3Client = synchronized {
    s3Client.getOrElse {
      val built = S3Client.builder.region(Region.of(region)).build
      s3Client = Some(built)
      built
    }
  }

  def dynamoDb(region: String): DynamoDbClient = synchronized {
    dynamoClient.getOrElse {
      val built = DynamoDbClient.builder.region(Region.of(region)).build
      dynamoClient = Some(built)
      built
    }
  }

  def close(): Unit = synchronized {
    s3Client.foreach(_.close())
    dynamoClient.foreach(_.close())
    s3Client = None
    dynamoClient = None
  }
}

/** What a run produced: the report, whether it passed the secret-pattern check, the exit code. */
final case class RunResult(report: ujson.Obj, text: String, clean: Boolean, exitCode: Int)

/**
 * The operator load runner (stage S07, and the storage half of stage S09).
 *
 * SAFETY RAILS, ALL IN CODE.
 *   - DRY RUN IS THE DEFAULT. Without `--execute` the runner builds no cloud client; the loaders
 *     run against the in-memory [[LocalObjectStore]] and [[LocalDynamoDbClient]], so the counts say
 *     what WOULD be written into empty targets. UNCHANGED and CONFLICT are unknowable in a dry run.
 *   - NOTHING DESTRUCTIVE. The only operations reachable are put-if-absent and read. There is no
 *     delete, overwrite, truncate, bucket, table or index creation anywhere in this file or in the
 *     ports it uses. A CONFLICT is left alone and counted.
 *   - BOUNDED. Retries are capped by `--max-attempts`. A failure count and a throttle streak stop
 *     the run ([[RunGuard]]). A per-table row cap bounds every stage. DynamoDB calls are rate
 *     limited.
 *   - A TRUNCATED CURATED OBJECT IS NEVER WRITTEN. The `s3` and `neptune-csv` stages write one
 *     object per table (or per 5000 rows) under a key that does not depend on the row cap. A capped
 *     object under that key would CONFLICT with the later full object and could never be replaced
 *     without a delete, so an `--execute` run whose cap truncates such a table is refused.
 *   - PROVENANCE. Every write goes through the existing loaders, which stamp the load run id, the
 *     source dataset id and version, the pipeline run id and the transformation id.
 *
 * @param rows
 *   the table reader, injectable so a test can count what it served
 */
final class LoadRunner(
    env: Map[String, String],
    clients: LoadClients,
    clock: StorageClock = StorageClock.system,
    nanoTime: () => Long = () => System.nanoTime(),
    sleepNanos: Long => Unit = nanos => Thread.sleep(nanos / 1000000L, (nanos % 1000000L).toInt),
    rows: TableRowSourcePort = new TableRowSources()
) {
  import LoadRunner.*

  def run(options: LoadOptions): RunResult = {
    val begun = nanoTime()
    val builder = new ReportBuilder(options, clock.nowUtcText())
    val guard = new RunGuard(options.abortAfterErrors, options.abortAfterThrottles)
    val used = new java.util.concurrent.atomic.AtomicReference[Targets]()
    try execute(options, builder, guard, used)
    catch {
      case abort: LoadAbort => builder.abort(abort.reason)
      case NonFatal(e) =>
        builder.fail("UNEXPECTED_FAILURE", s"the run failed with ${AwsFailures.failureClass(e)}")
    } finally clients.close()
    val elapsed = math.max(0L, (nanoTime() - begun) / 1000000L)
    val writeCalls = Option(used.get).fold(0)(_.writeAttempts)
    val report = builder.build(clock.nowUtcText(), elapsed, guard, writeCalls)
    val (text, clean) = LoadRunReport.checked(report)
    RunResult(report, text, clean, if (clean) builder.exitCode else 5)
  }

  // ---- the run ----------------------------------------------------------------------------------

  private def execute(
      options: LoadOptions,
      builder: ReportBuilder,
      guard: RunGuard,
      used: java.util.concurrent.atomic.AtomicReference[Targets]
  ): Unit = {
    val outcome: Either[Stop, Unit] = for {
      settings <- LoadSettings.resolve(env, options.configFile).left.map(Stop.Refused(_))
      _ <-
        if (options.execute && settings.region.isEmpty)
          Left(Stop.Refused(s"${LoadEnv.Region} or the typed configuration must name a region"))
        else Right(())
      targets = new Targets(options, settings, guard, clients, sleepNanos)
      _ = used.set(targets)
      _ <- options.stage match {
        case LoadStage.Canary => canary(options, settings, targets, builder)
        case LoadStage.S3 => s3(options, settings, targets, builder)
        case LoadStage.Dynamo => dynamo(options, settings, targets, builder)
        case LoadStage.NeptuneCsv => neptuneCsv(options, settings, targets, builder)
        case LoadStage.VectorsText => vectorsText(options, settings, targets, builder)
      }
    } yield ()
    outcome.left.foreach {
      case Stop.Refused(message) => builder.refuse(message)
      case Stop.Failed(error) => builder.fail(error.kind.wire, error.detail)
    }
    if (!options.execute)
      builder.notes += "DRY RUN: nothing was written; PUT counts are what an empty target would " +
        "receive, and UNCHANGED and CONFLICT cannot be known without --execute"
  }

  private def need(value: Option[String], variable: String): Either[Stop, String] =
    value.toRight(
      Stop.Refused(s"$variable (or the typed-configuration key it overrides) is required here")
    )

  // ---- canary -----------------------------------------------------------------------------------

  private def canary(
      options: LoadOptions,
      settings: LoadSettings,
      targets: Targets,
      builder: ReportBuilder
  ): Either[Stop, Unit] =
    for {
      bucket <- need(settings.curatedBucket, LoadEnv.CuratedBucket)
      tableName <- need(settings.analyticsTable, LoadEnv.AnalyticsTable)
      provenance <- Provenance
        .create(
          Vector(
            SourceRef(
              SourceType.Dblp,
              CanaryDatasetId,
              CanaryDatasetVersion,
              s"load-canary:${options.loadRunId}"
            )
          ),
          options.loadRunId,
          CanaryTransformation,
          TransformationVersion,
          None
        )
        .left
        .map(errors => Stop.Refused(s"the canary provenance is invalid: ${errors.message}"))
      key = s"reports/v1/load/canary/run=${S3Layout.segment(options.loadRunId)}/canary.json"
      content <- ObjectContent
        .utf8(
          ujson.write(
            ujson.Obj(
              "canary" -> true,
              "loadRunId" -> options.loadRunId,
              "purpose" -> "load runner wiring check; safe to ignore"
            )
          )
        )
        .left
        .map(reason => Stop.Refused(reason))
      ref = ObjectRef(bucket, key)
      written <- targets.objects
        .put(ObjectPutRequest(ref, content, "application/json", provenance, ifAbsentOnly = true))
        .left
        .map(Stop.Failed(_))
      present <- targets.objects.exists(ref, None).left.map(Stop.Failed(_))
      _ = builder.add("canary", "S3_OBJECT", counts(written.outcome))
      _ = if (!present) builder.add("canary", "S3_OBJECT", Counts(error = 1L))
      serving = targets.serving(tableName, CanaryPartitionKey, Some(CanarySortKey))
      recordKey = s"CANARY#${options.loadRunId}"
      record = ujson.Obj("canary" -> true, "loadRunId" -> options.loadRunId)
      item = Map(
        CanaryPartitionKey -> AttributeValue.fromS(recordKey),
        CanarySortKey -> AttributeValue.fromS(DynamoServingTable.NoWindow),
        DynamoServingTable.TableAttribute -> AttributeValue.fromS("CANARY"),
        DynamoServingTable.RecordTypeAttribute -> AttributeValue.fromS("LoadCanary"),
        DynamoItems.RecordAttribute -> DynamoItems.toAttribute(record),
        DynamoItems.ContentHashAttribute ->
          AttributeValue.fromS(DynamoItems.contentHashOf(ujson.write(record))),
        DynamoItems.SourceRunIdAttribute -> AttributeValue.fromS(options.loadRunId),
        DynamoServingTable.LoadRunIdAttribute -> AttributeValue.fromS(options.loadRunId),
        DynamoServingTable.TransformationIdAttribute -> AttributeValue.fromS(CanaryTransformation),
        DynamoServingTable.SourceDatasetIdAttribute -> AttributeValue.fromS(CanaryDatasetId),
        DynamoServingTable.SourceDatasetVersionAttribute ->
          AttributeValue.fromS(CanaryDatasetVersion),
        DynamoItems.ProvenanceDepthAttribute ->
          AttributeValue.fromS(ProvenanceDepth.Record.wire)
      )
      outcome <- serving
        .putIfAbsent(item, recordKey, Some(DynamoServingTable.NoWindow))
        .left
        .map(Stop.Failed(_))
      readBack <- serving
        .get(recordKey, Some(DynamoServingTable.NoWindow))
        .left
        .map(Stop.Failed(_))
    } yield {
      builder.add("canary", "DYNAMO_ITEM", counts(outcome))
      if (!readBack.contains(record)) builder.add("canary", "DYNAMO_ITEM", Counts(error = 1L))
      builder.notes += "the canary has no vector part: it needs the vector indexes and the embedder"
      builder.notes += "the canary object and item stay in place; the runner never deletes"
    }

  // ---- manifest-driven stages ---------------------------------------------------------------------

  private def prepare(
      options: LoadOptions,
      builder: ReportBuilder
  ): Either[Stop, (LoadManifestSet, LoadContext)] =
    for {
      root <- options.exportRoot.toRight(Stop.Refused("--export-root is required"))
      directory <- locate(root, options)
      set <- LoadManifests.readAll(directory).left.map(Stop.Failed(_))
    } yield {
      val context = LoadContext(
        options.loadRunId,
        set.sourceRunId,
        set.neptune.identityPolicyVersion,
        set.neptune.graphPolicyVersion,
        TransformationVersion,
        None,
        clock
      )
      builder.setSource(set.sourceRunId, set.neptune.graphPolicyVersion)
      (set, context)
    }

  private def s3(
      options: LoadOptions,
      settings: LoadSettings,
      targets: Targets,
      builder: ReportBuilder
  ): Either[Stop, Unit] =
    for {
      curated <- need(settings.curatedBucket, LoadEnv.CuratedBucket)
      registryTable <- need(settings.registryTable, LoadEnv.RegistryTable)
      loaded <- prepare(options, builder)
      (set, context) = loaded
      (named, applied) = new ManifestNameOverrides(settings).s3(set.s3)
      selected <- select(named.tables, options, builder, refuseTruncation = true)
      registry = new DynamoArtifactRegistryStore(registryTable, targets.dynamo, targets.retry)
      loader = new S3CuratedLoader(
        targets.objects,
        registry,
        new BoundedRowSource(rows, options.maxRowsPerTable),
        curated,
        context
      )
      load <- loader.loadDetailed(named.copy(tables = selected)).left.map(Stop.Failed(_))
    } yield {
      builder.overrides ++= applied
      builder.addReport("s3", load.report)
      builder.add(
        "s3",
        "REGISTRY",
        Counts(put = load.registrations.inserted, unchanged = load.registrations.unchanged)
      )
      if (load.registrationsSkipped > 0L)
        builder.notes += s"${load.registrationsSkipped} objects were not registered (CONFLICT)"
      if (load.unwrittenTables.nonEmpty)
        builder.notes +=
          s"${load.unwrittenTables.size} tables had every row refused and were not written"
    }

  private def dynamo(
      options: LoadOptions,
      settings: LoadSettings,
      targets: Targets,
      builder: ReportBuilder
  ): Either[Stop, Unit] =
    for {
      table <- need(settings.analyticsTable, LoadEnv.AnalyticsTable)
      loaded <- prepare(options, builder)
      (set, context) = loaded
      (named, applied) = new ManifestNameOverrides(settings).dynamo(set.dynamoDb)
      selected <- select(named.tables, options, builder, refuseTruncation = false)
      serving = targets.serving(table, named.partitionKey, named.sortKey)
      loader = new DynamoDbAnalyticsLoader(
        serving,
        new BoundedRowSource(rows, options.maxRowsPerTable),
        context
      )
      report <- loader.load(named.copy(tables = selected)).left.map(Stop.Failed(_))
    } yield {
      builder.overrides ++= applied
      builder.addReport("dynamo", report)
    }

  private def neptuneCsv(
      options: LoadOptions,
      settings: LoadSettings,
      targets: Targets,
      builder: ReportBuilder
  ): Either[Stop, Unit] =
    for {
      graphBucket <- need(settings.graphBucket, LoadEnv.GraphBucket)
      loaded <- prepare(options, builder)
      (set, context) = loaded
      (named, applied) = new ManifestNameOverrides(settings).neptune(set.neptune)
      selected <- select(named.tables, options, builder, refuseTruncation = true)
      writer = new NeptuneBulkLoadWriter(
        targets.objects,
        new BoundedRowSource(rows, options.maxRowsPerTable),
        graphBucket,
        context
      )
      generated <- writer.generateAndStore(named.copy(tables = selected)).left.map(Stop.Failed(_))
    } yield {
      builder.overrides ++= applied
      builder.addReport("neptune-csv", generated.report)
      generated.writes.foreach(write =>
        builder.add("neptune-csv", "FILE_SET", counts(write.outcome))
      )
      builder.notes += "neptune-csv only generates files into the graph bucket; nothing is " +
        "loaded into Neptune"
    }

  private def vectorsText(
      options: LoadOptions,
      settings: LoadSettings,
      targets: Targets,
      builder: ReportBuilder
  ): Either[Stop, Unit] =
    for {
      _ <- LoadSettings.checkVectorModel(settings).left.map(Stop.Refused(_))
      rag <- need(settings.ragBucket, LoadEnv.RagBucket)
      loaded <- prepare(options, builder)
      (set, context) = loaded
      (named, applied) = new ManifestNameOverrides(settings).vectors(set.s3Vectors)
      selected <- select(named.tables, options, builder, refuseTruncation = false)
      loader = new S3VectorsLoader(
        targets.objects,
        new RefusingVectorStore(settings.vectorBucket.getOrElse("vector-bucket")),
        new BoundedRowSource(rows, options.maxRowsPerTable),
        rag,
        context
      )
      prepared <- loader.prepare(named.copy(tables = selected)).left.map(Stop.Failed(_))
    } yield {
      builder.overrides ++= applied
      builder.addReport("vectors-text", prepared.report)
      builder.notes += s"${prepared.records.size} vector records prepared with text pointers; " +
        s"model label ${settings.vectorModelLabel}, dimension ${settings.vectorDimension}; " +
        "no embedding was created and no vector or index was written"
    }

  // ---- table selection ----------------------------------------------------------------------------

  /**
   * Applies the `--tables` and `--windows` allow-lists and the row cap to the manifest's table
   * references. A reference whose count exceeds the cap is capped (and noted). With
   * `refuseTruncation`, an EXECUTE run that would truncate is refused (see the class comment).
   */
  private def select(
      refs: Vector[OutputTableRef],
      options: LoadOptions,
      builder: ReportBuilder,
      refuseTruncation: Boolean
  ): Either[Stop, Vector[OutputTableRef]] = {
    val kept = refs
      .filter(ref => options.tables.forall(_.contains(ref.table)))
      .filter(ref =>
        options.windows.forall(allowed =>
          ref.windowId.forall(w =>
            allowed.contains(w) ||
              WindowPairKey.parse(w).exists((a, b) => allowed.contains(a) && allowed.contains(b))
          )
        )
      )
    val truncated = kept.filter(_.recordCount > options.maxRowsPerTable)
    if (kept.isEmpty) Left(Stop.Refused("the table and window allow-lists select no table"))
    else if (truncated.nonEmpty && refuseTruncation && options.execute)
      Left(
        Stop.Refused(
          s"--max-rows-per-table ${options.maxRowsPerTable} would truncate " +
            s"${truncated.map(_.table.wire).distinct.sorted.mkString(", ")}; a truncated curated " +
            "object would CONFLICT with the full one and could never be replaced, so raise the " +
            "cap to at least the largest table or select other tables"
        )
      )
    else {
      if (truncated.nonEmpty)
        builder.notes += s"row cap ${options.maxRowsPerTable} truncates " +
          truncated.map(r => s"${r.table.wire}(${r.recordCount})").distinct.sorted.mkString(", ")
      Right(
        kept.map(ref => ref.copy(recordCount = math.min(ref.recordCount, options.maxRowsPerTable)))
      )
    }
  }

  /** The `_load` directory of the one export (or the one named by the options). */
  private def locate(root: String, options: LoadOptions): Either[Stop, String] = {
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
      case Vector() =>
        Left(Stop.Refused("no load-manifest directory (_load/graph=*/run=*) matches this export"))
      case many =>
        Left(
          Stop.Refused(
            s"${many.size} load-manifest directories match; pass --source-run-id and " +
              "--graph-policy to choose one: " +
              many.map(f => f.getParentFile.getName + "/" + f.getName).mkString(", ")
          )
        )
    }
  }
}

object LoadRunner {

  val TransformationVersion = "1.0.0"
  val CanaryDatasetId = "load-canary"
  val CanaryDatasetVersion = "v1"
  val CanaryTransformation = "storage.load-canary"

  /** The key attributes of the analytics serving table, as the Phase 6 manifest names them. */
  val CanaryPartitionKey = "recordKey"
  val CanarySortKey = "windowId"

  /** Why a run stopped before or inside its stage. */
  enum Stop {
    case Refused(message: String)
    case Failed(error: StorageError)
  }

  def counts(outcome: IdempotencyOutcome): Counts = outcome match {
    case IdempotencyOutcome.Inserted => Counts(put = 1L)
    case IdempotencyOutcome.Unchanged => Counts(unchanged = 1L)
    case IdempotencyOutcome.Conflict => Counts(conflict = 1L)
  }

  /**
   * The stores of one run. A dry run gets in-memory stores and never asks `clients`; an execute run
   * gets the real stores built from the region and the default credential chain. Both are seen
   * through the same [[RunGuard]].
   */
  final class Targets(
      options: LoadOptions,
      settings: LoadSettings,
      guard: RunGuard,
      clients: LoadClients,
      sleepNanos: Long => Unit
  ) {
    val retry: RetryPolicy = RetryPolicy(options.maxAttempts, 50L, 2000L)

    // LAZY, so that every refusal (a missing name, a wrong vector label, a truncation, bad
    // arguments) happens before any real client object is created under --execute: the object
    // store, and with it the S3 client, is built the first time a stage asks for `objects`.
    private var guardedObjectsOpt: Option[GuardedObjectStore] = None
    private val limiter: Option[RateLimiter] =
      if (options.execute)
        Some(
          new RateLimiter(
            options.rateLimitPerSecond.getOrElse(LoadOptions.DefaultRateLimitPerSecond),
            () => System.nanoTime(),
            sleepNanos
          )
        )
      else None

    private var dynamoClients = Vector.empty[GuardedDynamoDbClient]

    def objects: ObjectStorePort = synchronized {
      guardedObjectsOpt.getOrElse {
        val raw: ObjectStorePort =
          if (options.execute)
            new S3ObjectStore(clients.s3(settings.region.getOrElse("")), retry)
          else new LocalObjectStore
        val built = new GuardedObjectStore(raw, guard)
        guardedObjectsOpt = Some(built)
        built
      }
    }

    /** The DynamoDB client of the registry (uniform pk and sk). */
    lazy val dynamo: DynamoDbClient =
      newDynamo(new LocalDynamoDbClient())

    /** The analytics serving table over a client keyed on the table's own key attributes. */
    def serving(
        tableName: String,
        partitionKey: String,
        sortKey: Option[String]
    ): DynamoServingTable =
      new DynamoServingTable(
        tableName,
        partitionKey,
        sortKey,
        newDynamo(new LocalDynamoDbClient(partitionKey, sortKey)),
        retry,
        stampLoadProvenance = true
      )

    private def newDynamo(local: => DynamoDbClient): DynamoDbClient = synchronized {
      val inner =
        if (options.execute) clients.dynamoDb(settings.region.getOrElse("")) else local
      val guarded = new GuardedDynamoDbClient(inner, guard, limiter)
      dynamoClients = dynamoClients :+ guarded
      guarded
    }

    def writeAttempts: Int =
      synchronized(guardedObjectsOpt.fold(0)(_.putAttempts)) +
        synchronized(dynamoClients).map(_.putAttempts).sum
  }
}
