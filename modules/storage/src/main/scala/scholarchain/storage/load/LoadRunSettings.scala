package scholarchain.storage.load

import scholarchain.core.config.{ScholarChainConfig, ScholarChainConfigLoader}
import scholarchain.core.ids.IdKind
import scholarchain.core.model.{
  DynamoDbLoadManifest,
  NeptuneLoadManifest,
  OutputTable,
  S3LoadManifest,
  S3VectorsLoadManifest
}
import scholarchain.storage.LogicalResourceName

/**
 * The stages the operator runner ([[LoadMain]]) can run. The wire name is the `--stage` value.
 *
 * NEPTUNE IS NOT LOADED HERE. `neptune-csv` only GENERATES the bulk-load files and their manifest
 * into the graph bucket (object storage); no Neptune call exists in the runner.
 */
enum LoadStage(val wire: String, val summary: String) {
  case Canary
      extends LoadStage(
        "canary",
        "one object PUT/HEAD under reports/v1/load/ and one analytics-table item with a read-back"
      )
  case S3
      extends LoadStage(
        "s3",
        "curated JSONL tables into the curated bucket, registered in the artifact registry"
      )
  case Dynamo extends LoadStage("dynamo", "analytic rows into the analytics serving table")
  case NeptuneCsv
      extends LoadStage("neptune-csv", "openCypher CSV files and manifest into the graph bucket")
  case VectorsText
      extends LoadStage(
        "vectors-text",
        "semantic-summary text objects into the rag bucket and vector-record preparation " +
          "(no embedding, no index write)"
      )
}

object LoadStage {
  def parse(wire: String): Option[LoadStage] = values.find(_.wire == wire)
}

/**
 * The parsed command line of the load runner.
 *
 * DRY RUN IS THE DEFAULT. `execute` is true only when `--execute` was passed. A dry run builds no
 * cloud client at all (see [[LoadRunner]]).
 */
final case class LoadOptions(
    stage: LoadStage,
    loadRunId: String,
    exportRoot: Option[String],
    configFile: Option[String],
    execute: Boolean,
    maxRowsPerTable: Long,
    tables: Option[Set[OutputTable]],
    windows: Option[Set[String]],
    reportOut: Option[String],
    abortAfterErrors: Int,
    abortAfterThrottles: Int,
    rateLimitPerSecond: Option[Int],
    maxAttempts: Int,
    sourceRunId: Option[String],
    graphPolicy: Option[String]
) {
  def mode: String = if (execute) "EXECUTE" else "DRY_RUN"
}

/** What the command line asked for. */
enum LoadCommand {
  case Help
  case Run(options: LoadOptions)
}

object LoadOptions {

  val DefaultMaxRowsPerTable = 100000L
  val MaxRowsPerTableCeiling = 10000000L
  val DefaultAbortAfterErrors = 20
  val DefaultAbortAfterThrottles = 5
  val DefaultRateLimitPerSecond = 25
  val DefaultMaxAttempts = 4
  val MaxAttemptsCeiling = 6

  private val ValueFlags = Set(
    "--export-root",
    "--stage",
    "--load-run-id",
    "--config",
    "--max-rows-per-table",
    "--tables",
    "--windows",
    "--report-out",
    "--abort-after-errors",
    "--abort-after-throttles",
    "--rate-limit-per-second",
    "--max-attempts",
    "--source-run-id",
    "--graph-policy"
  )
  private val BareFlags = Set("--dry-run", "--execute", "--help", "-h")

  val help: String =
    s"""ScholarChain load runner (stage S07 and the storage half of S09)
       |
       |usage: LoadMain --stage <stage> --load-run-id <run id> [options]
       |
       |stages:
       |${LoadStage.values.map(s => s"  ${s.wire.padTo(14, ' ')} ${s.summary}").mkString("\n")}
       |
       |  The canary has NO vector part: it needs the vector indexes and the embedder, which a
       |  later stage owns.
       |
       |safety:
       |  The default is a DRY RUN: nothing is written anywhere and no cloud client is built.
       |  Real writes happen only with --execute. The runner never deletes, overwrites, truncates or
       |  creates a bucket, table or index; a CONFLICT is left alone and reported.
       |  Credentials come only from the default AWS credential chain of the process.
       |  Every DynamoDB put is refused unless it is a put-if-absent (attribute_not_exists).
       |
       |first real runs:
       |  Use --tables and a low --max-rows-per-table on early runs. A capped s3 or neptune-csv
       |  table is refused under --execute (it could never be replaced without a delete), so
       |  early runs there pick small tables with --tables instead of capping them.
       |  The report prints REAL resource names (buckets, tables): do not paste it into public
       |  places.
       |
       |options:
       |  --export-root <dir>          Spark output root (contains analytics/v1/_load); not needed
       |                               for the canary
       |  --source-run-id <run id>     which Spark run to read, when the export holds several
       |  --graph-policy <label>       which graph policy directory to read, when several
       |  --config <file>              configuration file (otherwise only the approved variables)
       |  --dry-run                    the default; cannot be combined with --execute
       |  --execute                    write for real
       |  --max-rows-per-table <n>     hard row cap per table (default $DefaultMaxRowsPerTable)
       |  --tables <A,B>               allow-list of table wire names (for example WORKS)
       |  --windows <w1,w2>            allow-list of window ids
       |  --report-out <file>          write the load report here (must not exist)
       |  --abort-after-errors <n>     stop after n errors (default $DefaultAbortAfterErrors)
       |  --abort-after-throttles <n>  stop after n throttles in a row (default $DefaultAbortAfterThrottles)
       |  --rate-limit-per-second <n>  DynamoDB calls per second (default $DefaultRateLimitPerSecond)
       |  --max-attempts <n>           attempts per call, at most $MaxAttemptsCeiling (default $DefaultMaxAttempts)
       |""".stripMargin

  /** Parses the arguments; the Left message names the problem and never echoes a value. */
  def parse(args: Seq[String]): Either[String, LoadCommand] = {
    val tokens = args.toVector.flatMap { arg =>
      if (arg.startsWith("--") && arg.contains("=")) {
        val at = arg.indexOf('=')
        Vector(arg.substring(0, at), arg.substring(at + 1))
      } else Vector(arg)
    }
    var values = Map.empty[String, String]
    var bare = Set.empty[String]
    var error: Option[String] = None
    var i = 0
    while (i < tokens.size && error.isEmpty) {
      val token = tokens(i)
      if (BareFlags.contains(token)) { bare += token; i += 1 }
      else if (ValueFlags.contains(token)) {
        if (i + 1 >= tokens.size || tokens(i + 1).startsWith("--"))
          error = Some(s"$token needs a value")
        else if (values.contains(token)) error = Some(s"$token was given twice")
        else values += token -> tokens(i + 1)
        i += 2
      } else error = Some(s"unknown argument '${token.take(40)}'; see --help")
    }
    error match {
      case Some(message) => Left(message)
      case None if bare.contains("--help") || bare.contains("-h") => Right(LoadCommand.Help)
      case None => build(values, bare).map(LoadCommand.Run(_))
    }
  }

  private def intOf(
      values: Map[String, String],
      flag: String,
      default: Int,
      min: Int,
      max: Int
  ): Either[String, Int] =
    values.get(flag) match {
      case None => Right(default)
      case Some(text) =>
        text.toIntOption.filter(n => n >= min && n <= max).toRight(s"$flag must be $min to $max")
    }

  private def build(values: Map[String, String], bare: Set[String]): Either[String, LoadOptions] =
    for {
      stage <- values
        .get("--stage")
        .toRight("--stage is required")
        .flatMap(w =>
          LoadStage
            .parse(w)
            .toRight(s"--stage must be one of ${LoadStage.values.map(_.wire).mkString(", ")}")
        )
      runId <- values
        .get("--load-run-id")
        .toRight("--load-run-id is required")
        .filterOrElse(IdKind.Run.isValid, "--load-run-id is not a valid run identifier")
      _ <-
        if (bare.contains("--execute") && bare.contains("--dry-run"))
          Left("--dry-run and --execute cannot be combined")
        else Right(())
      cap <- values.get("--max-rows-per-table") match {
        case None => Right(DefaultMaxRowsPerTable)
        case Some(text) =>
          text.toLongOption
            .filter(n => n >= 1L && n <= MaxRowsPerTableCeiling)
            .toRight(s"--max-rows-per-table must be 1 to $MaxRowsPerTableCeiling")
      }
      errors <- intOf(values, "--abort-after-errors", DefaultAbortAfterErrors, 1, 100000)
      throttles <- intOf(values, "--abort-after-throttles", DefaultAbortAfterThrottles, 1, 1000)
      attempts <- intOf(values, "--max-attempts", DefaultMaxAttempts, 1, MaxAttemptsCeiling)
      rate <- values.get("--rate-limit-per-second") match {
        case None => Right(None)
        case Some(text) =>
          text.toIntOption
            .filter(n => n >= 1 && n <= 1000)
            .map(Some(_))
            .toRight("--rate-limit-per-second must be 1 to 1000")
      }
      tables <- values.get("--tables") match {
        case None => Right(None)
        case Some(text) =>
          val names = text.split(',').toVector.map(_.trim).filter(_.nonEmpty)
          val found = names.map(n => OutputTable.values.find(_.wire == n))
          if (names.isEmpty || found.exists(_.isEmpty))
            Left("--tables must list known table wire names, for example WORKS,NODES")
          else Right(Some(found.flatten.toSet))
      }
      windows = values
        .get("--windows")
        .map(_.split(',').toVector.map(_.trim).filter(_.nonEmpty).toSet)
      _ <-
        if (windows.exists(_.isEmpty)) Left("--windows must list at least one window id")
        else Right(())
      _ <-
        if (stage != LoadStage.Canary && !values.contains("--export-root"))
          Left(s"--export-root is required for stage ${stage.wire}")
        else Right(())
    } yield LoadOptions(
      stage,
      runId,
      values.get("--export-root"),
      values.get("--config"),
      bare.contains("--execute"),
      cap,
      tables,
      windows,
      values.get("--report-out"),
      errors,
      throttles,
      rate,
      attempts,
      values.get("--source-run-id"),
      values.get("--graph-policy")
    )
}

/**
 * The environment variable NAMES the runner reads, besides the approved `SCHOLARCHAIN_*` names of
 * the typed configuration. Names only: no value appears in the repository.
 *
 * Each variable takes precedence over the typed configuration value it overrides. The Spark
 * manifests name logical resources of the Phase 6 run (for example `scholarchain-curated`); these
 * variables name the real ones, in memory only. The on-disk manifests are never modified.
 */
object LoadEnv {
  val Region = "SC_LOAD_REGION"
  val CuratedBucket = "SC_LOAD_CURATED_BUCKET"
  val GraphBucket = "SC_LOAD_GRAPH_BUCKET"
  val RagBucket = "SC_LOAD_RAG_BUCKET"
  val VectorBucket = "SC_LOAD_VECTOR_BUCKET"
  val AnalyticsTable = "SC_LOAD_ANALYTICS_TABLE"
  val RegistryTable = "SC_LOAD_REGISTRY_TABLE"
  val VectorModelLabel = "SC_LOAD_VECTOR_MODEL_LABEL"
  val VectorDimension = "SC_LOAD_VECTOR_DIMENSION"

  val all: Vector[String] = Vector(
    Region,
    CuratedBucket,
    GraphBucket,
    RagBucket,
    VectorBucket,
    AnalyticsTable,
    RegistryTable,
    VectorModelLabel,
    VectorDimension
  )
}

/** One override the runner applied to a manifest, in memory. Values are validated logical names. */
final case class AppliedOverride(
    manifest: String,
    field: String,
    manifestValue: String,
    appliedValue: String,
    source: String
)

/**
 * The resolved names a run uses and where each came from (the variable or the configuration key,
 * never the value of a secret: none of these values is one, and each is refused unless it is a
 * logical resource name, see [[LogicalResourceName]]).
 */
final case class LoadSettings(
    region: Option[String],
    curatedBucket: Option[String],
    graphBucket: Option[String],
    ragBucket: Option[String],
    vectorBucket: Option[String],
    analyticsTable: Option[String],
    registryTable: Option[String],
    vectorModelLabel: String,
    vectorDimension: Int,
    sources: Map[String, String]
)

object LoadSettings {

  /** The label and dimension of the embedding model; the S3 Vectors manifest's 1024 never wins. */
  val ExpectedEmbeddingLabel = "voyage-4-lite.v1-d256"
  val ExpectedEmbeddingDimension = 256

  private val RegionShape = "[a-z]{2}(-[a-z]+)+-[0-9]+".r

  /** Resolves the settings: this runner's variables first, then the typed configuration. */
  def resolve(
      env: Map[String, String],
      configFile: Option[String]
  ): Either[String, LoadSettings] = {
    val wantsConfig =
      configFile.isDefined || env.contains(ScholarChainConfigLoader.ConfigFileEnv) ||
        env.keys.exists(_.startsWith("SCHOLARCHAIN_"))
    val configured: Either[String, Option[ScholarChainConfig]] =
      if (!wantsConfig) Right(None)
      else {
        val layered =
          configFile.fold(env)(path => env + (ScholarChainConfigLoader.ConfigFileEnv -> path))
        ScholarChainConfigLoader
          .load(layered, Map.empty)
          .left
          .map(errors => s"the typed configuration is invalid: ${errors.message.take(600)}")
          .map(Some(_))
      }
    configured.flatMap { config =>
      var sources = Map.empty[String, String]
      def pick(
          field: String,
          variable: String,
          fromConfig: Option[(String, String)]
      ): Either[String, Option[String]] =
        env.get(variable).filter(_.nonEmpty) match {
          case Some(value) =>
            sources += field -> s"env $variable"
            Right(Some(value))
          case None =>
            Right(fromConfig.map { (key, value) =>
              sources += field -> s"config $key"
              value
            })
        }
      for {
        region <- pick(
          "region",
          LoadEnv.Region,
          config.map(c => "application.region" -> c.application.region)
        )
        curated <- pick(
          "curatedBucket",
          LoadEnv.CuratedBucket,
          config.map(c => "storage.curatedBucket" -> c.storage.curatedBucket)
        )
        graph <- pick(
          "graphBucket",
          LoadEnv.GraphBucket,
          config.map(c => "storage.graphBucket" -> c.storage.graphBucket)
        )
        rag <- pick(
          "ragBucket",
          LoadEnv.RagBucket,
          config.map(c => "storage.ragBucket" -> c.storage.ragBucket)
        )
        vector <- pick(
          "vectorBucket",
          LoadEnv.VectorBucket,
          config.map(c => "s3Vectors.vectorBucket" -> c.s3Vectors.vectorBucket)
        )
        analytics <- pick("analyticsTable", LoadEnv.AnalyticsTable, None)
        registry <- pick(
          "registryTable",
          LoadEnv.RegistryTable,
          config.map(c => "dynamodb.artifactRegistryTable" -> c.dynamodb.artifactRegistryTable)
        )
        label = env.get(LoadEnv.VectorModelLabel).filter(_.nonEmpty)
        dimensionText = env.get(LoadEnv.VectorDimension).filter(_.nonEmpty)
        _ <- region.fold[Either[String, Unit]](Right(()))(r =>
          if (RegionShape.matches(r)) Right(())
          else Left("the configured region is not a region name")
        )
        _ <- Vector(
          "curatedBucket" -> curated,
          "graphBucket" -> graph,
          "ragBucket" -> rag,
          "vectorBucket" -> vector,
          "analyticsTable" -> analytics,
          "registryTable" -> registry
        ).foldLeft[Either[String, Unit]](Right(())) { case (acc, (field, value)) =>
          acc.flatMap(_ =>
            value.fold[Either[String, Unit]](Right(()))(v =>
              if (LogicalResourceName.isLogical(v)) Right(())
              else Left(s"the configured $field is not a logical resource name; it is not repeated")
            )
          )
        }
        dimension <- dimensionText match {
          case None => Right(ExpectedEmbeddingDimension)
          case Some(text) =>
            text.toIntOption.toRight(s"${LoadEnv.VectorDimension} is not an integer")
        }
      } yield LoadSettings(
        region,
        curated,
        graph,
        rag,
        vector,
        analytics,
        registry,
        label.getOrElse(ExpectedEmbeddingLabel),
        dimension,
        sources ++ label.map(_ => "vectorModelLabel" -> s"env ${LoadEnv.VectorModelLabel}") ++
          dimensionText.map(_ => "vectorDimension" -> s"env ${LoadEnv.VectorDimension}")
      )
    }
  }

  /**
   * The vectors-text stage refuses to run when the configured label or dimension is not the
   * model's. The label and the 256 win over the manifest's 1024.
   */
  def checkVectorModel(settings: LoadSettings): Either[String, Unit] =
    if (settings.vectorModelLabel != ExpectedEmbeddingLabel)
      Left(
        s"the configured vector model label is not the embedding model's " +
          s"('$ExpectedEmbeddingLabel'); the vectors-text stage refuses to run"
      )
    else if (settings.vectorDimension != ExpectedEmbeddingDimension)
      Left(
        s"the configured vector dimension is not the embedding model's " +
          s"($ExpectedEmbeddingDimension); the manifest's dimension never drives anything and the " +
          "vectors-text stage refuses to run"
      )
    else Right(())
}

/**
 * Applies the resolved names to the four manifests IN MEMORY and records each applied override. The
 * manifest files on disk are never read for writing and never modified.
 */
final class ManifestNameOverrides(settings: LoadSettings) {

  private def source(field: String): String = settings.sources.getOrElse(field, "unset")

  def s3(manifest: S3LoadManifest): (S3LoadManifest, Vector[AppliedOverride]) =
    settings.curatedBucket match {
      case Some(bucket) =>
        manifest.copy(bucketName = bucket) -> applied(
          "S3",
          "bucketName",
          manifest.bucketName,
          bucket,
          source("curatedBucket")
        )
      case None => manifest -> Vector.empty
    }

  def dynamo(manifest: DynamoDbLoadManifest): (DynamoDbLoadManifest, Vector[AppliedOverride]) =
    settings.analyticsTable match {
      case Some(table) =>
        manifest.copy(tableName = table) -> applied(
          "DYNAMODB",
          "tableName",
          manifest.tableName,
          table,
          source("analyticsTable")
        )
      case None => manifest -> Vector.empty
    }

  /** The graph manifest keeps its names; only its tables are selected by the runner. */
  def neptune(manifest: NeptuneLoadManifest): (NeptuneLoadManifest, Vector[AppliedOverride]) =
    manifest -> Vector.empty

  /**
   * The S3 Vectors manifest's index name becomes the configured vector bucket, and its dimension
   * becomes the embedding model's, so the manifest's 1024 drives nothing.
   */
  def vectors(
      manifest: S3VectorsLoadManifest
  ): (S3VectorsLoadManifest, Vector[AppliedOverride]) = {
    val named = settings.vectorBucket match {
      case Some(bucket) =>
        manifest.copy(indexName = bucket) -> applied(
          "S3_VECTORS",
          "indexName",
          manifest.indexName,
          bucket,
          source("vectorBucket")
        )
      case None => manifest -> Vector.empty[AppliedOverride]
    }
    val sized =
      if (named._1.dimension == settings.vectorDimension) named._1 -> named._2
      else
        named._1.copy(dimension = settings.vectorDimension) -> (named._2 ++ applied(
          "S3_VECTORS",
          "dimension",
          manifest.dimension.toString,
          settings.vectorDimension.toString,
          "the embedding model (the manifest value is ignored)"
        ))
    sized
  }

  private def applied(
      manifest: String,
      field: String,
      was: String,
      now: String,
      from: String
  ): Vector[AppliedOverride] =
    if (was == now) Vector.empty else Vector(AppliedOverride(manifest, field, was, now, from))
}
