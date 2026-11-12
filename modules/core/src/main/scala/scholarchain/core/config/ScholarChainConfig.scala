package scholarchain.core.config

import java.io.File

import scala.jdk.CollectionConverters.*
import scala.util.control.NonFatal

import com.typesafe.config.{
  Config,
  ConfigFactory,
  ConfigParseOptions,
  ConfigResolveOptions,
  ConfigSyntax
}
import scholarchain.core.ids.StableIds
import scholarchain.core.validation.{ErrorCode, Rules, ValidationError, ValidationErrors}

final case class ApplicationConfig(environment: String, region: String)
final case class StorageConfig(
    rawBucket: String,
    curatedBucket: String,
    graphBucket: String,
    ragBucket: String
)

/**
 * Graph store. `graphName` is the LOGICAL graph name the core ports use
 * ([[scholarchain.core.ports.GraphStorePort.graphName]]) and the load manifests carry; `endpoint`
 * and `port` are deployment values that never leave the adapter.
 */
final case class NeptuneConfig(
    graphName: String,
    endpoint: String,
    port: Int,
    queryTimeoutMs: Int
)

/**
 * Logical names of the operational tables: the five the spec requires and, since configuration
 * version 3, the three of the REST services (query jobs, idempotency records, evidence index). Each
 * name is the value of the configuration key that
 * [[scholarchain.core.model.OperationalTable.configKey]] names, so a port cannot invent a table
 * that configuration does not carry. The optional ResearcherMetricCache table of the spec is
 * deliberately absent: it is added only when a measured access pattern justifies it.
 */
final case class DynamoDbConfig(
    runLedgerTable: String,
    entityLinkCacheTable: String,
    querySessionTable: String,
    evidenceBundleTable: String,
    artifactRegistryTable: String,
    queryJobTable: String,
    idempotencyTable: String,
    evidenceIndexTable: String
)
final case class VectorIndexes(
    researchers: String,
    communities: String,
    abstracts: String,
    paths: String,
    topicInstitutions: String
)
final case class S3VectorsConfig(vectorBucket: String, indexes: VectorIndexes)

/** Entity-resolution thresholds. The values are policy, owned by entity-resolution-engineer. */
final case class EntityResolutionConfig(
    policyVersion: String,
    acceptThreshold: Double,
    rejectThreshold: Double,
    llmBandMin: Double,
    llmBandMax: Double
)
final case class RetrievalConfig(
    graphLimit: Int,
    vectorLimit: Int,
    contextTokenBudget: Int,
    maxPathDepth: Int,
    fusionPolicyVersion: String
)
final case class ModelsConfig(
    embeddingModel: String,
    synthesisModel: String,
    verificationModel: String
)

/**
 * Runtime operation bounds.
 *
 * @param synchronousDeadlineMs
 *   the time budget of a synchronous query: a `POST /v1/query` whose workflow does not finish
 *   within it is answered `202` with its job reference (Phase 10 human decision 5)
 * @param jobDeadlineMs
 *   (version 3) the deadline of a query job, measured from its creation
 *   ([[scholarchain.core.model.QueryJob.deadlineAt]]); at least `synchronousDeadlineMs`
 * @param queryJobTtlSeconds
 *   (version 3) how long a job item is kept before its time-to-live removes it
 * @param idempotencyTtlSeconds
 *   (version 3) how long an idempotency key binds its request; at most `queryJobTtlSeconds`, so a
 *   replayed request always finds its job
 */
final case class OperationsConfig(
    synchronousDeadlineMs: Int,
    maxWorkflowRetries: Int,
    maxConcurrentLlmCalls: Int,
    jobDeadlineMs: Int,
    queryJobTtlSeconds: Int,
    idempotencyTtlSeconds: Int
)

/** The analysis window [windowStartYear, windowEndYear] and the graph-construction policy. */
final case class GraphConfig(windowStartYear: Int, windowEndYear: Int, policyVersion: String)

/** Bridge-algorithm parameters, for example an approximate-betweenness sample size and seed. */
final case class BridgeConfig(
    algorithm: String,
    algorithmVersion: String,
    sampleSize: Int,
    randomSeed: Long,
    maxIterations: Int
)

/**
 * Typed ScholarChain configuration. Every key is required: there are no built-in defaults for
 * deployment values, thresholds, model IDs, graph windows, or algorithm parameters.
 */
final case class ScholarChainConfig(
    configVersion: Int,
    application: ApplicationConfig,
    storage: StorageConfig,
    neptune: NeptuneConfig,
    dynamodb: DynamoDbConfig,
    s3Vectors: S3VectorsConfig,
    entityResolution: EntityResolutionConfig,
    retrieval: RetrievalConfig,
    models: ModelsConfig,
    operations: OperationsConfig,
    graph: GraphConfig,
    bridge: BridgeConfig
) {

  /**
   * `sha256:` + SHA-256 of the UTF-8 lines `<key>=<value>` for every key, sorted by key and joined
   * with `\n`. Used as RunManifest.configDigest. Doubles render with Java's `Double.toString`.
   */
  def digest: String = {
    val lines = ScholarChainConfig.render(this).toVector.sortBy(_._1).map((k, v) => s"$k=$v")
    StableIds.textHash(lines.mkString("\n"))
  }
}

object ScholarChainConfig {

  /**
   * Current configuration schema version, and the versions this loader accepts.
   *
   * Version 2 (Phase 7) adds the REQUIRED keys `neptune.graphName` and the five `dynamodb.*` table
   * names. Because every key is required and there are no built-in defaults, a version 1 file
   * cannot satisfy version 2: the addition is breaking, not additive, and the version is raised so
   * that an old file is refused with "configuration version 1 is not supported" instead of a list
   * of missing keys. Version 1 is therefore NOT in the supported set.
   *
   * Version 3 (Phase 10) adds the REQUIRED keys `dynamodb.queryJobTable`,
   * `dynamodb.idempotencyTable`, `dynamodb.evidenceIndexTable`, `operations.jobDeadlineMs`,
   * `operations.queryJobTtlSeconds` and `operations.idempotencyTtlSeconds`. For the same reason it
   * is breaking, and version 2 is NOT in the supported set.
   */
  val CurrentVersion = 3
  val SupportedVersions: Set[Int] = Set(3)

  enum KeyType {
    case Str, IntK, LongK, DoubleK
  }

  /** Every configuration key and its type. Unknown keys are rejected. */
  val Keys: Vector[(String, KeyType)] = {
    import KeyType.*
    Vector(
      "configVersion" -> IntK,
      "application.environment" -> Str,
      "application.region" -> Str,
      "storage.rawBucket" -> Str,
      "storage.curatedBucket" -> Str,
      "storage.graphBucket" -> Str,
      "storage.ragBucket" -> Str,
      "neptune.graphName" -> Str,
      "neptune.endpoint" -> Str,
      "neptune.port" -> IntK,
      "neptune.queryTimeoutMs" -> IntK,
      "dynamodb.runLedgerTable" -> Str,
      "dynamodb.entityLinkCacheTable" -> Str,
      "dynamodb.querySessionTable" -> Str,
      "dynamodb.evidenceBundleTable" -> Str,
      "dynamodb.artifactRegistryTable" -> Str,
      "dynamodb.queryJobTable" -> Str,
      "dynamodb.idempotencyTable" -> Str,
      "dynamodb.evidenceIndexTable" -> Str,
      "s3Vectors.vectorBucket" -> Str,
      "s3Vectors.indexes.researchers" -> Str,
      "s3Vectors.indexes.communities" -> Str,
      "s3Vectors.indexes.abstracts" -> Str,
      "s3Vectors.indexes.paths" -> Str,
      "s3Vectors.indexes.topicInstitutions" -> Str,
      "entityResolution.policyVersion" -> Str,
      "entityResolution.acceptThreshold" -> DoubleK,
      "entityResolution.rejectThreshold" -> DoubleK,
      "entityResolution.llmBandMin" -> DoubleK,
      "entityResolution.llmBandMax" -> DoubleK,
      "retrieval.graphLimit" -> IntK,
      "retrieval.vectorLimit" -> IntK,
      "retrieval.contextTokenBudget" -> IntK,
      "retrieval.maxPathDepth" -> IntK,
      "retrieval.fusionPolicyVersion" -> Str,
      "models.embeddingModel" -> Str,
      "models.synthesisModel" -> Str,
      "models.verificationModel" -> Str,
      "operations.synchronousDeadlineMs" -> IntK,
      "operations.maxWorkflowRetries" -> IntK,
      "operations.maxConcurrentLlmCalls" -> IntK,
      "operations.jobDeadlineMs" -> IntK,
      "operations.queryJobTtlSeconds" -> IntK,
      "operations.idempotencyTtlSeconds" -> IntK,
      "graph.windowStartYear" -> IntK,
      "graph.windowEndYear" -> IntK,
      "graph.policyVersion" -> Str,
      "bridge.algorithm" -> Str,
      "bridge.algorithmVersion" -> Str,
      "bridge.sampleSize" -> IntK,
      "bridge.randomSeed" -> LongK,
      "bridge.maxIterations" -> IntK
    )
  }

  val KeyNames: Vector[String] = Keys.map(_._1)

  /**
   * Environment variable for a key: `SCHOLARCHAIN_` + segments in UPPER_SNAKE_CASE joined by `_`,
   * for example `storage.rawBucket` -> `SCHOLARCHAIN_STORAGE_RAW_BUCKET`.
   */
  def envName(key: String): String =
    "SCHOLARCHAIN_" + key.split('.').map(upperSnake).mkString("_")

  /** System property for a key: `scholarchain.` + key, for example `scholarchain.neptune.port`. */
  def propertyName(key: String): String = s"scholarchain.$key"

  private def upperSnake(s: String): String =
    s.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toUpperCase(java.util.Locale.ROOT)

  /** Every key and its value as a string (the form accepted by the environment layer). */
  def render(c: ScholarChainConfig): Map[String, String] = Map(
    "configVersion" -> c.configVersion.toString,
    "application.environment" -> c.application.environment,
    "application.region" -> c.application.region,
    "storage.rawBucket" -> c.storage.rawBucket,
    "storage.curatedBucket" -> c.storage.curatedBucket,
    "storage.graphBucket" -> c.storage.graphBucket,
    "storage.ragBucket" -> c.storage.ragBucket,
    "neptune.graphName" -> c.neptune.graphName,
    "neptune.endpoint" -> c.neptune.endpoint,
    "neptune.port" -> c.neptune.port.toString,
    "neptune.queryTimeoutMs" -> c.neptune.queryTimeoutMs.toString,
    "dynamodb.runLedgerTable" -> c.dynamodb.runLedgerTable,
    "dynamodb.entityLinkCacheTable" -> c.dynamodb.entityLinkCacheTable,
    "dynamodb.querySessionTable" -> c.dynamodb.querySessionTable,
    "dynamodb.evidenceBundleTable" -> c.dynamodb.evidenceBundleTable,
    "dynamodb.artifactRegistryTable" -> c.dynamodb.artifactRegistryTable,
    "dynamodb.queryJobTable" -> c.dynamodb.queryJobTable,
    "dynamodb.idempotencyTable" -> c.dynamodb.idempotencyTable,
    "dynamodb.evidenceIndexTable" -> c.dynamodb.evidenceIndexTable,
    "s3Vectors.vectorBucket" -> c.s3Vectors.vectorBucket,
    "s3Vectors.indexes.researchers" -> c.s3Vectors.indexes.researchers,
    "s3Vectors.indexes.communities" -> c.s3Vectors.indexes.communities,
    "s3Vectors.indexes.abstracts" -> c.s3Vectors.indexes.abstracts,
    "s3Vectors.indexes.paths" -> c.s3Vectors.indexes.paths,
    "s3Vectors.indexes.topicInstitutions" -> c.s3Vectors.indexes.topicInstitutions,
    "entityResolution.policyVersion" -> c.entityResolution.policyVersion,
    "entityResolution.acceptThreshold" -> c.entityResolution.acceptThreshold.toString,
    "entityResolution.rejectThreshold" -> c.entityResolution.rejectThreshold.toString,
    "entityResolution.llmBandMin" -> c.entityResolution.llmBandMin.toString,
    "entityResolution.llmBandMax" -> c.entityResolution.llmBandMax.toString,
    "retrieval.graphLimit" -> c.retrieval.graphLimit.toString,
    "retrieval.vectorLimit" -> c.retrieval.vectorLimit.toString,
    "retrieval.contextTokenBudget" -> c.retrieval.contextTokenBudget.toString,
    "retrieval.maxPathDepth" -> c.retrieval.maxPathDepth.toString,
    "retrieval.fusionPolicyVersion" -> c.retrieval.fusionPolicyVersion,
    "models.embeddingModel" -> c.models.embeddingModel,
    "models.synthesisModel" -> c.models.synthesisModel,
    "models.verificationModel" -> c.models.verificationModel,
    "operations.synchronousDeadlineMs" -> c.operations.synchronousDeadlineMs.toString,
    "operations.maxWorkflowRetries" -> c.operations.maxWorkflowRetries.toString,
    "operations.maxConcurrentLlmCalls" -> c.operations.maxConcurrentLlmCalls.toString,
    "operations.jobDeadlineMs" -> c.operations.jobDeadlineMs.toString,
    "operations.queryJobTtlSeconds" -> c.operations.queryJobTtlSeconds.toString,
    "operations.idempotencyTtlSeconds" -> c.operations.idempotencyTtlSeconds.toString,
    "graph.windowStartYear" -> c.graph.windowStartYear.toString,
    "graph.windowEndYear" -> c.graph.windowEndYear.toString,
    "graph.policyVersion" -> c.graph.policyVersion,
    "bridge.algorithm" -> c.bridge.algorithm,
    "bridge.algorithmVersion" -> c.bridge.algorithmVersion,
    "bridge.sampleSize" -> c.bridge.sampleSize.toString,
    "bridge.randomSeed" -> c.bridge.randomSeed.toString,
    "bridge.maxIterations" -> c.bridge.maxIterations.toString
  )
}

/**
 * Loads [[ScholarChainConfig]] from layers. Precedence, highest first:
 *
 *   1. JVM system properties `scholarchain.<key>`
 *   1. environment variables `SCHOLARCHAIN_<KEY>` (see `ScholarChainConfig.envName`)
 *   1. the versioned HOCON file named by environment variable `SCHOLARCHAIN_CONFIG_FILE`; its
 *      `${NAME}` and `${?NAME}` substitutions resolve against the environment map only
 *   1. nothing else: there is no reference.conf layer and no built-in default
 *
 * Every key is required; missing keys are reported together. Unknown keys in any layer, unknown
 * `SCHOLARCHAIN_*` variables, and unknown `scholarchain.*` properties are errors. A config file
 * whose name starts with `.env` is refused. The environment and properties are injected, so tests
 * never mutate the process environment.
 */
object ScholarChainConfigLoader {
  import ScholarChainConfig.*

  val ConfigFileEnv = "SCHOLARCHAIN_CONFIG_FILE"
  private val EnvNamePattern = "[A-Za-z_][A-Za-z0-9_]*".r
  private val Region = "[a-z]{2}(-[a-z]+)+-[0-9]+".r
  private val BucketOrIndex = "[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]".r
  private val Host = "[A-Za-z0-9]([A-Za-z0-9.-]*[A-Za-z0-9])?".r

  /** Logical resource name, the same shape the load manifests accept. */
  private val LogicalName = "[a-z0-9][a-z0-9._-]{0,127}".r

  /** Operational table name: 3 to 255 characters of letters, digits, '.', '_' and '-'. */
  private val TableName = "[A-Za-z0-9][A-Za-z0-9._-]{2,254}".r

  /** Loads from the real process environment and system properties. */
  def loadFromProcess(): Either[ValidationErrors, ScholarChainConfig] =
    load(sys.env, sys.props.toMap)

  def load(
      env: Map[String, String],
      systemProperties: Map[String, String]
  ): Either[ValidationErrors, ScholarChainConfig] = {
    val known = KeyNames.toSet
    val envByName = KeyNames.map(k => envName(k) -> k).toMap

    val unknownEnv = env.keys.toVector.sorted
      .filter(n => n.startsWith("SCHOLARCHAIN_") && n != ConfigFileEnv && !envByName.contains(n))
      .map(n =>
        ValidationError(n, ErrorCode.Invariant, "unknown ScholarChain environment variable")
      )
    val unknownProps = systemProperties.keys.toVector.sorted
      .filter(p => p.startsWith("scholarchain.") && !known.contains(p.stripPrefix("scholarchain.")))
      .map(p => ValidationError(p, ErrorCode.Invariant, "unknown ScholarChain system property"))

    val envLayer = ConfigFactory.parseMap(
      env.collect { case (n, v) if envByName.contains(n) => envByName(n) -> v }.asJava,
      "environment variables"
    )
    val propLayer = ConfigFactory.parseMap(
      systemProperties.collect {
        case (p, v)
            if p.startsWith("scholarchain.") && known.contains(p.stripPrefix("scholarchain.")) =>
          p.stripPrefix("scholarchain.") -> v
      }.asJava,
      "system properties"
    )

    fileLayer(env) match {
      case Left(errors) => Left(ValidationErrors(errors ++ unknownEnv ++ unknownProps))
      case Right(file) =>
        val merged = propLayer.withFallback(envLayer).withFallback(file)
        val missing = KeyNames.filterNot(merged.hasPath)
        val missingErrors =
          if (missing.isEmpty) Vector.empty
          else
            Vector(
              ValidationError(
                missing.mkString(","),
                ErrorCode.Missing,
                "missing required configuration keys: " + missing
                  .map(k => s"$k (env ${envName(k)})")
                  .mkString(", ")
              )
            )
        val early = unknownEnv ++ unknownProps ++ missingErrors
        if (early.nonEmpty) Left(ValidationErrors(early))
        else build(merged)
    }
  }

  private def fileLayer(env: Map[String, String]): Either[Vector[ValidationError], Config] =
    env.get(ConfigFileEnv) match {
      case None => Right(ConfigFactory.empty("no configuration file"))
      case Some(pathString) =>
        val f = new File(pathString)
        if (f.getName.startsWith(".env"))
          Left(
            Vector(
              ValidationError(ConfigFileEnv, ErrorCode.Invariant, "refusing to read a .env* file")
            )
          )
        else if (!f.isFile)
          Left(
            Vector(
              ValidationError(
                ConfigFileEnv,
                ErrorCode.Missing,
                s"the configuration file named by $ConfigFileEnv is not found"
              )
            )
          )
        else
          try {
            val parsed = ConfigFactory.parseFile(
              f,
              ConfigParseOptions.defaults().setSyntax(ConfigSyntax.CONF).setAllowMissing(false)
            )
            val envSource = ConfigFactory.parseMap(
              env.filter((n, _) => EnvNamePattern.matches(n)).asJava,
              "environment substitutions"
            )
            val resolved = parsed
              .withFallback(envSource)
              .resolve(ConfigResolveOptions.defaults().setUseSystemEnvironment(false))
            val topLevel = parsed.root().keySet().asScala.toVector
            val fileOnly = topLevel
              .map(k => resolved.withOnlyPath(quoteKey(k)))
              .foldLeft(ConfigFactory.empty())((acc, c) => acc.withFallback(c))
            val known = KeyNames.toSet
            val unknown =
              fileOnly.entrySet().asScala.map(_.getKey).toVector.sorted.filterNot(known.contains)
            if (unknown.nonEmpty)
              Left(
                unknown.map(k =>
                  ValidationError(
                    k,
                    ErrorCode.Invariant,
                    s"unknown configuration key in the file named by $ConfigFileEnv"
                  )
                )
              )
            else Right(fileOnly)
          } catch {
            // The library message is not forwarded: it may quote file text or a resolved value.
            case NonFatal(_) =>
              Left(
                Vector(
                  ValidationError(
                    ConfigFileEnv,
                    ErrorCode.Invariant,
                    s"cannot load the configuration file named by $ConfigFileEnv: it is not " +
                      "valid HOCON, or a substitution in it cannot be resolved"
                  )
                )
              )
          }
    }

  private def quoteKey(k: String): String = "\"" + k.replace("\"", "\\\"") + "\""

  private def build(c: Config): Either[ValidationErrors, ScholarChainConfig] = {
    val typeErrors = Vector.newBuilder[ValidationError]
    // The library message is not forwarded: it quotes the rejected value.
    def read[A](key: String, f: String => A, fallback: A, expected: String): A =
      try f(key)
      catch {
        case NonFatal(_) =>
          typeErrors += ValidationError(
            key,
            ErrorCode.Invariant,
            s"wrong type: expected $expected"
          )
          fallback
      }
    def s(k: String) = read(k, c.getString, "", "a string")
    def i(k: String) = read(k, c.getInt, 0, "a 32-bit integer")
    def l(k: String) = read(k, c.getLong, 0L, "a 64-bit integer")
    def d(k: String) = read(k, c.getDouble, Double.NaN, "a number")

    val cfg = ScholarChainConfig(
      configVersion = i("configVersion"),
      application = ApplicationConfig(s("application.environment"), s("application.region")),
      storage = StorageConfig(
        s("storage.rawBucket"),
        s("storage.curatedBucket"),
        s("storage.graphBucket"),
        s("storage.ragBucket")
      ),
      neptune = NeptuneConfig(
        s("neptune.graphName"),
        s("neptune.endpoint"),
        i("neptune.port"),
        i("neptune.queryTimeoutMs")
      ),
      dynamodb = DynamoDbConfig(
        s("dynamodb.runLedgerTable"),
        s("dynamodb.entityLinkCacheTable"),
        s("dynamodb.querySessionTable"),
        s("dynamodb.evidenceBundleTable"),
        s("dynamodb.artifactRegistryTable"),
        s("dynamodb.queryJobTable"),
        s("dynamodb.idempotencyTable"),
        s("dynamodb.evidenceIndexTable")
      ),
      s3Vectors = S3VectorsConfig(
        s("s3Vectors.vectorBucket"),
        VectorIndexes(
          s("s3Vectors.indexes.researchers"),
          s("s3Vectors.indexes.communities"),
          s("s3Vectors.indexes.abstracts"),
          s("s3Vectors.indexes.paths"),
          s("s3Vectors.indexes.topicInstitutions")
        )
      ),
      entityResolution = EntityResolutionConfig(
        s("entityResolution.policyVersion"),
        d("entityResolution.acceptThreshold"),
        d("entityResolution.rejectThreshold"),
        d("entityResolution.llmBandMin"),
        d("entityResolution.llmBandMax")
      ),
      retrieval = RetrievalConfig(
        i("retrieval.graphLimit"),
        i("retrieval.vectorLimit"),
        i("retrieval.contextTokenBudget"),
        i("retrieval.maxPathDepth"),
        s("retrieval.fusionPolicyVersion")
      ),
      models = ModelsConfig(
        s("models.embeddingModel"),
        s("models.synthesisModel"),
        s("models.verificationModel")
      ),
      operations = OperationsConfig(
        i("operations.synchronousDeadlineMs"),
        i("operations.maxWorkflowRetries"),
        i("operations.maxConcurrentLlmCalls"),
        i("operations.jobDeadlineMs"),
        i("operations.queryJobTtlSeconds"),
        i("operations.idempotencyTtlSeconds")
      ),
      graph =
        GraphConfig(i("graph.windowStartYear"), i("graph.windowEndYear"), s("graph.policyVersion")),
      bridge = BridgeConfig(
        s("bridge.algorithm"),
        s("bridge.algorithmVersion"),
        i("bridge.sampleSize"),
        l("bridge.randomSeed"),
        i("bridge.maxIterations")
      )
    )
    val types = typeErrors.result()
    if (types.nonEmpty) Left(ValidationErrors(types))
    else {
      val errors = validate(cfg)
      if (errors.isEmpty) Right(cfg) else Left(ValidationErrors(errors))
    }
  }

  /**
   * Range and consistency checks of a fully typed configuration.
   *
   * Every message names the key (the error path) and the expected shape or rule, and never the
   * rejected value: a configuration value may hold a secret (for example user information in an
   * endpoint), and these messages reach the operator's stderr. The checks therefore use the
   * value-free helpers below instead of the shared `Rules` checks that quote the value. The
   * conditions, paths and error codes are the same as those of the shared rules.
   */
  def validate(c: ScholarChainConfig): Vector[ValidationError] = {
    import Rules.{check, nonBlank, MaxYear, MinYear, VersionLabel}
    val er = c.entityResolution

    def matches(v: String, p: scala.util.matching.Regex, what: String, k: String) =
      nonBlank(v, k) match {
        case e if e.nonEmpty => e
        case _ => check(p.matches(v), k, ErrorCode.MalformedId, s"is not a valid $what")
      }
    def versionLabel(v: String, k: String) = matches(v, VersionLabel, "version label", k)
    def bucket(v: String, k: String) = matches(v, BucketOrIndex, "S3 bucket or index name", k)
    def table(v: String, k: String) = matches(v, TableName, "operational table name", k)
    def pos(v: Int, k: String) = check(v.toLong > 0L, k, ErrorCode.NumericRange, "must be > 0")
    def nonNegative(v: Long, k: String) = check(v >= 0L, k, ErrorCode.NumericRange, "must be >= 0")
    def confidence(v: Double, k: String) =
      check(
        !v.isNaN && v >= 0.0 && v <= 1.0,
        k,
        ErrorCode.ConfidenceRange,
        "must be a number in [0, 1]"
      )
    def year(v: Int, k: String) =
      check(
        v >= MinYear && v <= MaxYear,
        k,
        ErrorCode.TimeWindow,
        s"must be a year in [$MinYear, $MaxYear]"
      )
    def window(start: Int, end: Int, k: String) =
      year(start, s"$k.start") ++ year(end, s"$k.end") ++
        check(start <= end, k, ErrorCode.TimeWindow, "start year must not be after end year")

    /**
     * Two tables must not share a name: one table per record family. The message names the keys
     * that share a name, never the name.
     */
    def distinctValues(entries: Vector[(String, String)]) = {
      val names = entries.map(_._2)
      val shared = entries.filter((_, v) => names.count(_ == v) > 1).map(_._1)
      check(
        names.distinct.size == names.size,
        entries.head._1,
        ErrorCode.Invariant,
        "every operational table needs its own name; these keys share one: " +
          shared.mkString(", ")
      )
    }
    check(
      SupportedVersions.contains(c.configVersion),
      "configVersion",
      ErrorCode.UnsupportedSchemaVersion,
      "configuration version is not supported; supported: " +
        SupportedVersions.toVector.sorted.mkString(",")
    ) ++
      nonBlank(c.application.environment, "application.environment") ++
      matches(c.application.region, Region, "AWS region name", "application.region") ++
      bucket(c.storage.rawBucket, "storage.rawBucket") ++
      bucket(c.storage.curatedBucket, "storage.curatedBucket") ++
      bucket(c.storage.graphBucket, "storage.graphBucket") ++
      bucket(c.storage.ragBucket, "storage.ragBucket") ++
      matches(c.neptune.graphName, LogicalName, "logical graph name", "neptune.graphName") ++
      matches(c.neptune.endpoint, Host, "host name without scheme or port", "neptune.endpoint") ++
      check(
        c.neptune.port >= 1 && c.neptune.port <= 65535,
        "neptune.port",
        ErrorCode.NumericRange,
        "must be in [1, 65535]"
      ) ++
      pos(c.neptune.queryTimeoutMs, "neptune.queryTimeoutMs") ++
      table(c.dynamodb.runLedgerTable, "dynamodb.runLedgerTable") ++
      table(c.dynamodb.entityLinkCacheTable, "dynamodb.entityLinkCacheTable") ++
      table(c.dynamodb.querySessionTable, "dynamodb.querySessionTable") ++
      table(c.dynamodb.evidenceBundleTable, "dynamodb.evidenceBundleTable") ++
      distinctValues(
        Vector(
          "dynamodb.runLedgerTable" -> c.dynamodb.runLedgerTable,
          "dynamodb.entityLinkCacheTable" -> c.dynamodb.entityLinkCacheTable,
          "dynamodb.querySessionTable" -> c.dynamodb.querySessionTable,
          "dynamodb.evidenceBundleTable" -> c.dynamodb.evidenceBundleTable,
          "dynamodb.artifactRegistryTable" -> c.dynamodb.artifactRegistryTable,
          "dynamodb.queryJobTable" -> c.dynamodb.queryJobTable,
          "dynamodb.idempotencyTable" -> c.dynamodb.idempotencyTable,
          "dynamodb.evidenceIndexTable" -> c.dynamodb.evidenceIndexTable
        )
      ) ++
      table(c.dynamodb.artifactRegistryTable, "dynamodb.artifactRegistryTable") ++
      table(c.dynamodb.queryJobTable, "dynamodb.queryJobTable") ++
      table(c.dynamodb.idempotencyTable, "dynamodb.idempotencyTable") ++
      table(c.dynamodb.evidenceIndexTable, "dynamodb.evidenceIndexTable") ++
      bucket(c.s3Vectors.vectorBucket, "s3Vectors.vectorBucket") ++
      bucket(c.s3Vectors.indexes.researchers, "s3Vectors.indexes.researchers") ++
      bucket(c.s3Vectors.indexes.communities, "s3Vectors.indexes.communities") ++
      bucket(c.s3Vectors.indexes.abstracts, "s3Vectors.indexes.abstracts") ++
      bucket(c.s3Vectors.indexes.paths, "s3Vectors.indexes.paths") ++
      bucket(c.s3Vectors.indexes.topicInstitutions, "s3Vectors.indexes.topicInstitutions") ++
      versionLabel(er.policyVersion, "entityResolution.policyVersion") ++
      confidence(er.acceptThreshold, "entityResolution.acceptThreshold") ++
      confidence(er.rejectThreshold, "entityResolution.rejectThreshold") ++
      confidence(er.llmBandMin, "entityResolution.llmBandMin") ++
      confidence(er.llmBandMax, "entityResolution.llmBandMax") ++
      check(
        er.rejectThreshold < er.acceptThreshold,
        "entityResolution.rejectThreshold",
        ErrorCode.Invariant,
        "rejectThreshold must be < acceptThreshold"
      ) ++
      check(
        er.rejectThreshold <= er.llmBandMin && er.llmBandMin <= er.llmBandMax &&
          er.llmBandMax <= er.acceptThreshold,
        "entityResolution.llmBandMin",
        ErrorCode.Invariant,
        "requires rejectThreshold <= llmBandMin <= llmBandMax <= acceptThreshold"
      ) ++
      pos(c.retrieval.graphLimit, "retrieval.graphLimit") ++
      pos(c.retrieval.vectorLimit, "retrieval.vectorLimit") ++
      pos(c.retrieval.contextTokenBudget, "retrieval.contextTokenBudget") ++
      pos(c.retrieval.maxPathDepth, "retrieval.maxPathDepth") ++
      versionLabel(c.retrieval.fusionPolicyVersion, "retrieval.fusionPolicyVersion") ++
      nonBlank(c.models.embeddingModel, "models.embeddingModel") ++
      nonBlank(c.models.synthesisModel, "models.synthesisModel") ++
      nonBlank(c.models.verificationModel, "models.verificationModel") ++
      pos(c.operations.synchronousDeadlineMs, "operations.synchronousDeadlineMs") ++
      nonNegative(c.operations.maxWorkflowRetries.toLong, "operations.maxWorkflowRetries") ++
      pos(c.operations.maxConcurrentLlmCalls, "operations.maxConcurrentLlmCalls") ++
      pos(c.operations.jobDeadlineMs, "operations.jobDeadlineMs") ++
      pos(c.operations.queryJobTtlSeconds, "operations.queryJobTtlSeconds") ++
      pos(c.operations.idempotencyTtlSeconds, "operations.idempotencyTtlSeconds") ++
      check(
        c.operations.jobDeadlineMs >= c.operations.synchronousDeadlineMs,
        "operations.jobDeadlineMs",
        ErrorCode.Invariant,
        "jobDeadlineMs must be >= synchronousDeadlineMs"
      ) ++
      check(
        c.operations.idempotencyTtlSeconds <= c.operations.queryJobTtlSeconds,
        "operations.idempotencyTtlSeconds",
        ErrorCode.Invariant,
        "idempotencyTtlSeconds must be <= queryJobTtlSeconds: a replay must find its job"
      ) ++
      window(c.graph.windowStartYear, c.graph.windowEndYear, "graph.window") ++
      versionLabel(c.graph.policyVersion, "graph.policyVersion") ++
      nonBlank(c.bridge.algorithm, "bridge.algorithm") ++
      versionLabel(c.bridge.algorithmVersion, "bridge.algorithmVersion") ++
      pos(c.bridge.sampleSize, "bridge.sampleSize") ++
      pos(c.bridge.maxIterations, "bridge.maxIterations")
  }
}
