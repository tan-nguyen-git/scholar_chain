package scholarchain.services

import scala.concurrent.Await
import scala.concurrent.duration.*

import org.apache.pekko.actor.ActorSystem
import org.apache.pekko.http.scaladsl.Http
import scholarchain.core.config.{ScholarChainConfig, ScholarChainConfigLoader}
import scholarchain.core.ids.{IdKind, RunIds}
import scholarchain.core.model.SourceRef
import scholarchain.core.ports.{GraphStorePort, LlmPort, ObjectStorePort, ResearcherDirectoryPort}
import scholarchain.rag.hosted.{HttpTransport, JdkHttpTransport}
import scholarchain.rag.runtime.LocalRuleModel
import scholarchain.services.http.BearerAuth
import scholarchain.storage.directory.LocalResearcherDirectory
import scholarchain.storage.dynamodb.LocalDynamoDbClient
import scholarchain.storage.load.LoadManifests
import scholarchain.storage.parquet.TableRowSources
import scholarchain.storage.runtime.{AnalyticsExport, AnalyticsReadModel, LocalAnalyticsGraphStore}
import scholarchain.storage.s3.LocalObjectStore

/**
 * Local start-up of the REST services (no AWS), see [[Main.Usage]]:
 * {{{
 * --export-dir <load-manifest directory> --spark-run <run ID> [--port <n>]
 *   [--bind-host <address> [--allow-non-loopback-bind]] [--uri-prefix-map <from>=<to>]
 * }}}
 *
 * It loads the ScholarChain configuration (`SCHOLARCHAIN_CONFIG_FILE` and the `SCHOLARCHAIN_*`
 * variables), reads the bearer tokens from the environment variables NAMED in [[ServiceSettings]]
 * (`SC_API_QUERY_TOKEN`, `SC_API_READ_TOKEN`: service constants by human decision, not
 * configuration keys), loads the analytics export into the local graph store and researcher
 * directory, and wires the storage module's in-memory DynamoDB client and local object store and
 * the local rule model. It binds `127.0.0.1` unless `--bind-host` names another address; a
 * non-loopback address also needs `--allow-non-loopback-bind` and must be a literal IP address
 * ([[ServiceSettings]] scaladoc states the security trade-off). An unknown, repeated or valueless
 * argument, or a value flag given an empty or blank value (`--export-dir ""`), is refused with exit
 * code 2 ([[Main.UsageExitCode]]), and the refusal never repeats an argument.
 *
 * `--uri-prefix-map <from>=<to>` (optional, at most once) maps the prefix of every table URI of the
 * S3 load manifest to another path in memory, after the manifests and their checksum sidecars are
 * read unchanged and before any table is read. Both sides are absolute paths without `.` or `..`
 * segments, `=`, `,` or control characters; the match is on whole segments (`/a/v1` does not match
 * `/a/v10`); with a mapping given, a table URI that matches none is a start-up refusal (exit 2),
 * never a read from the unmapped path. Without it, URIs are used as written. See [[UriPrefixMap]].
 *
 * EXPORT AND REPLICAS (Phase 15, human route (a)). The export may be BAKED INTO the image (the
 * image then carries the load-manifest directory, the tables and the configuration file, and the
 * command names them); the Phase 13 local recipe below mounts it instead. Either way the graph, the
 * researcher directory and the DynamoDB tables (jobs, idempotency, sessions, bundles, index) are
 * LOCAL IN-MEMORY adapters over that export, not Neptune or real DynamoDB, and they are lost when
 * the process stops. THE SERVICE MUST RUN AS ONE REPLICA (ECS desired count 1): every replica holds
 * its own separate in-memory state, so a second replica would answer differently, and a job
 * submitted to one task would not be found on another.
 *
 * LOCAL CONTAINER START (Phase 13, human decision 2: a local container with a fixture). In this
 * recipe the image carries no export; the bounded fixture is MOUNTED, not bundled. The fixture is
 * the git-ignored Phase 8 Spark export (`target/phase8-spark/dblp-1000/analytics/v1`, run
 * `run-8d1e2f3a-0301-4000-8000-000000000301`, written by spark-engineer). Its manifests hold
 * absolute host table paths. The earlier recipe, mounting the export at the SAME absolute path
 * inside the container, was OBSERVED TO FAIL on Docker Desktop for macOS (Phase 13 local smoke run:
 * the path did not exist in the container; only one-level targets such as `/fixture` were visible).
 * The recipe is now: mount the export read-only at `/fixture` (`-v <host export dir>:/fixture:ro`)
 * and pass `--export-dir /fixture/_load/graph=graph-v1-er-researcher-v1/run=<run> --spark-run <run>
 * --uri-prefix-map <host export dir>=/fixture --bind-host 0.0.0.0 --allow-non-loopback-bind`, where
 * `<host export dir>` is the absolute path the manifests name (the export's `analytics/v1`
 * directory). This recipe was OBSERVED TO PASS once in a local container: the orchestrator's Phase
 * 13 local smoke run (`target/phase13-logs/smoke-local-3.log`, `RESULT smoke-test.sh OK exit=0
 * mode=local failed_checks=0 passed_checks=11`) ran it over this fixture export, with an image
 * built from a dirty tree (revision label `<sha>-dirty`), on the local Docker only; no cloud run
 * exists. The mapping itself is tested here over a byte-identical copy of the export. The
 * configuration file is `modules/services/container/scholarchain-local.conf` (non-secret, matches
 * that export's policies and window), mounted and named by `SCHOLARCHAIN_CONFIG_FILE`. The token
 * reaches the container by its variable name only (`docker run -e SC_API_QUERY_TOKEN`, value from
 * the caller's environment). Publish the port to the host loopback only (`-p 127.0.0.1:8080:8080`).
 *
 * BIND ENVIRONMENT (Phase 15). `SC_BIND_HOST`, `SC_PORT` and `SC_ALLOW_NON_LOOPBACK_BIND` (`true`)
 * stand in for `--bind-host`, `--port` and `--allow-non-loopback-bind` where the flag is absent; a
 * flag always wins. The validation is unchanged: loopback unless opted in, a literal IP only. A
 * container sets `SC_BIND_HOST=0.0.0.0 SC_ALLOW_NON_LOOPBACK_BIND=true SC_PORT=8080`.
 *
 * SEMANTIC RETRIEVAL (Phase 15). With hosted providers the composition also wires a READ-ONLY S3
 * Vectors store, the Voyage query embedder and a READ-ONLY S3 text store ([[SemanticWiring]]). That
 * needs AWS credentials from the default credential chain, a region, and the vector and RAG bucket
 * names (the typed configuration, optionally overridden by `SC_LOAD_*`, which must equal the
 * configured values). `SC_SEMANTIC_RETRIEVAL=off` is the escape: hosted LLM and embedder, no AWS
 * retrieval. Local providers never wire it (`on` there is refused). The graph, directory and
 * DynamoDB stay the local in-memory adapters over the export (see EXPORT AND REPLICAS: one replica
 * only).
 *
 * Everything the local adapters hold is in memory and lost when the process stops; nothing here is
 * durable storage. The cloud seam is [[Backends]].
 */
object Main {

  final case class Args(
      exportDir: String,
      sparkRunId: String,
      port: Int,
      bindHost: String = ServiceSettings.default.bindHost,
      allowNonLoopbackBind: Boolean = false,
      uriPrefixMap: Option[UriPrefixMap] = None,
      providers: Option[ProviderMode] = None,
      anthropicModel: Option[String] = None,
      hostedTimeoutMillis: Option[Long] = None,
      hostedMaxAttempts: Option[Int] = None
  )

  val Usage: String =
    "usage: --export-dir <dir> --spark-run <run ID> [--port <n>] " +
      "[--bind-host <address> [--allow-non-loopback-bind]] " +
      "[--uri-prefix-map <from>=<to> (absolute paths; with it, every table URI must be under " +
      "<from>)] " +
      "[--providers <local|hosted> [--anthropic-model <id>] [--hosted-timeout-ms <n>] " +
      "[--hosted-max-attempts <n>]] (hosted also reads ANTHROPIC_API_KEY and VOYAGE_API_KEY; " +
      "env fallbacks SC_PROVIDERS and SC_ANTHROPIC_MODEL); " +
      "environment: SC_BIND_HOST, SC_PORT and SC_ALLOW_NON_LOOPBACK_BIND=true stand in for " +
      "--bind-host, --port and --allow-non-loopback-bind (a flag wins); hosted providers also " +
      "wire semantic retrieval (S3 Vectors and S3 reads: AWS credentials, region and the bucket " +
      "names from SCHOLARCHAIN_CONFIG_FILE or SC_LOAD_*), SC_SEMANTIC_RETRIEVAL=off disables it; " +
      "state is in memory over the export (which may be baked into the image): run ONE replica"

  private val ValueFlags =
    Set(
      "--export-dir",
      "--spark-run",
      "--port",
      "--bind-host",
      UriPrefixMap.Flag,
      ServiceSettings.ProvidersFlag,
      ServiceSettings.AnthropicModelFlag,
      ServiceSettings.HostedTimeoutFlag,
      ServiceSettings.HostedAttemptsFlag
    )
  private val SwitchFlags = Set("--allow-non-loopback-bind")

  /** The graph data of one export, as the local adapters hold it. */
  final case class LocalData(
      graph: GraphStorePort,
      directory: ResearcherDirectoryPort,
      graphSources: Vector[SourceRef]
  )

  /** A started server; `stop` unbinds it, stops the pools and terminates the actor system. */
  final class Running(
      val composition: ServiceComposition,
      val binding: Http.ServerBinding,
      val system: ActorSystem,
      val hosted: Option[HostedProviders] = None,
      log: String => Unit = _ => (),
      val semantic: Option[SemanticBackends] = None
  ) {
    def port: Int = binding.localAddress.getPort

    /** Every step runs even if an earlier one throws; the first failure is rethrown at the end. */
    def stop(): Unit =
      closeAll(
        Vector(
          () => hosted.foreach(h => log(h.usageLine)),
          () => { val _ = Await.result(binding.unbind(), 10.seconds) },
          () => composition.close(),
          () => semantic.foreach(_.close()),
          () => { val _ = Await.result(system.terminate(), 10.seconds) }
        )
      )
  }

  /**
   * Runs every step, in order, even when one throws; then rethrows the first failure (later ones
   * are added as suppressed). Used so a failed unbind never leaves the adapters or pools open.
   */
  def closeAll(steps: Vector[() => Unit]): Unit = {
    var first: Option[Throwable] = None
    steps.foreach { step =>
      try step()
      catch {
        case scala.util.control.NonFatal(e) =>
          first match {
            case None => first = Some(e)
            case Some(f) => f.addSuppressed(e)
          }
      }
    }
    first.foreach(e => throw e)
  }

  /**
   * Strict parsing: every argument is a known flag, each flag appears at most once, and a value
   * flag is followed by a value that is not itself a flag. The message is [[Usage]] with a reason
   * that names flags only, never an argument (an argument could be a pasted secret).
   */
  def parseArgs(args: Vector[String]): Either[String, Args] = {
    def refuse(why: String): Left[String, Nothing] = Left(s"$why; $Usage")
    @scala.annotation.tailrec
    def walk(
        rest: List[String],
        values: Map[String, String],
        switches: Set[String]
    ): Either[String, (Map[String, String], Set[String])] =
      rest match {
        case Nil => Right(values -> switches)
        case f :: tail if SwitchFlags.contains(f) =>
          if (switches.contains(f)) refuse(s"$f is repeated") else walk(tail, values, switches + f)
        case f :: tail if ValueFlags.contains(f) =>
          if (values.contains(f)) refuse(s"$f is repeated")
          else
            tail match {
              case v :: _ if v != null && v.trim.isEmpty => refuse(s"$f has an empty value")
              case v :: more if v != null && !v.startsWith("--") =>
                walk(more, values + (f -> v), switches)
              case _ => refuse(s"$f needs a value")
            }
        case _ => refuse("an argument is not a known flag")
      }
    for {
      parsed <- walk(Option(args).getOrElse(Vector.empty).toList, Map.empty, Set.empty)
      values = parsed._1
      switches = parsed._2
      dir <- values.get("--export-dir").toRight(s"--export-dir is required; $Usage")
      run <- values
        .get("--spark-run")
        .filter(IdKind.Run.isValid)
        .toRight(s"--spark-run is required and must be a run ID; $Usage")
      port <- values.get("--port") match {
        case None => Right(ServiceSettings.default.bindPort)
        case Some(p) =>
          p.toIntOption
            .filter(n => n >= 0 && n <= 65535)
            .toRight(s"--port must be in [0, 65535]; $Usage")
      }
      providers <- values.get(ServiceSettings.ProvidersFlag) match {
        case None => Right(None)
        case Some(v) =>
          ProviderMode
            .parse(v)
            .map(Some(_))
            .toRight(s"${ServiceSettings.ProvidersFlag} must be local or hosted; $Usage")
      }
      model <- values.get(ServiceSettings.AnthropicModelFlag) match {
        case Some(v) if !HostedSettings.ModelId.matches(v) =>
          Left(s"${ServiceSettings.AnthropicModelFlag} is not a valid model identifier; $Usage")
        case other => Right(other)
      }
      timeout <- values.get(ServiceSettings.HostedTimeoutFlag) match {
        case None => Right(None)
        case Some(v) =>
          v.toLongOption
            .map(Some(_))
            .toRight(s"${ServiceSettings.HostedTimeoutFlag} must be a number; $Usage")
      }
      attempts <- values.get(ServiceSettings.HostedAttemptsFlag) match {
        case None => Right(None)
        case Some(v) =>
          v.toIntOption
            .map(Some(_))
            .toRight(s"${ServiceSettings.HostedAttemptsFlag} must be a number; $Usage")
      }
      mapping <- values.get(UriPrefixMap.Flag) match {
        case None => Right(None)
        case Some(v) => UriPrefixMap.parse(v).map(Some(_)).left.map(why => s"$why; $Usage")
      }
    } yield Args(
      dir,
      run,
      port,
      values.getOrElse("--bind-host", ServiceSettings.default.bindHost),
      switches.contains("--allow-non-loopback-bind"),
      mapping,
      providers,
      model,
      timeout,
      attempts
    )
  }

  /** `host:port`, with an IPv6 host in brackets. */
  def renderAddress(host: String, port: Int): String =
    if (host.contains(':')) s"[$host]:$port" else s"$host:$port"

  /** The local object store of the audit records and the persisted results (in memory). */
  def localObjectStore(): ObjectStorePort = new LocalObjectStore()

  /**
   * Reads the export of one Spark run into the local graph store and researcher directory. The
   * manifests are read as written; the table URIs are then mapped by `args.uriPrefixMap`, if any.
   */
  def loadExport(args: Args, config: ScholarChainConfig): Either[String, LocalData] =
    for {
      manifests <- LoadManifests.readAll(args.exportDir).left.map(_.render)
      tables <- UriPrefixMap.mapTables(args.uriPrefixMap, manifests.s3.tables)
      exported <- AnalyticsExport
        .read(new TableRowSources(), args.sparkRunId, tables)
        .left
        .map(_.render)
      model <- AnalyticsReadModel.build(exported.tables)
      directory <- LocalResearcherDirectory.build(
        exported.researchers,
        exported.authorships,
        AnalyticsExport.directoryVersionOf(args.sparkRunId)
      )
    } yield LocalData(
      new LocalAnalyticsGraphStore(config.neptune.graphName, model),
      directory,
      manifests.neptune.provenance.sources
    )

  /**
   * The whole start-up path, with the environment, the system properties and the export loader
   * injected (so it can be tested with generated tokens and a fixture graph). Left when any check
   * fails; the message names keys and variables, never a value.
   */
  def start(
      argv: Vector[String],
      env: Map[String, String],
      systemProperties: Map[String, String],
      load: (Args, ScholarChainConfig) => Either[String, LocalData] = loadExport,
      log: String => Unit = _ => (),
      hostedTransport: HttpTransport = new JdkHttpTransport(),
      semanticFactory: SemanticFactory = SemanticFactory.aws()
  ): Either[String, Running] =
    for {
      parsed <- parseArgs(argv)
      args <- withEnvironmentBind(parsed, argv, env)
      mode <- args.providers match {
        case Some(m) => Right(m)
        case None =>
          env.get(ServiceSettings.ProvidersEnv) match {
            case None => Right(ProviderMode.Local)
            case Some(raw) =>
              ProviderMode
                .parse(raw)
                .toRight(s"${ServiceSettings.ProvidersEnv} must be local or hosted")
          }
      }
      hostedSettings = HostedSettings(
        mode,
        // The env fallback is read only in hosted mode: a stray SC_ANTHROPIC_MODEL must not break a
        // local start. An explicit flag is always kept, so a flag in local mode is still refused.
        args.anthropicModel.orElse(
          if (mode == ProviderMode.Hosted) env.get(ServiceSettings.AnthropicModelEnv) else None
        ),
        args.hostedTimeoutMillis,
        args.hostedMaxAttempts
      )
      settings <- ServiceSettings.default
        .copy(
          bindHost = args.bindHost,
          bindPort = args.port,
          allowNonLoopbackBind = args.allowNonLoopbackBind,
          hosted = hostedSettings
        )
        .validated
      config <- ScholarChainConfigLoader
        .load(env, systemProperties)
        .left
        .map(e => s"configuration: ${e.message}")
      auth <- BearerAuth.fromEnvironment(env, settings)
      data <- load(args, config)
      runtime <- ServiceComposition.runtimeConfigFor(
        config,
        RunIds.newRunId(),
        data.graphSources,
        args.sparkRunId,
        None
      )
      hosted <-
        if (mode == ProviderMode.Hosted)
          HostedProviders
            .build(
              hostedSettings,
              env,
              data.graphSources,
              runtime.runtimeRunId,
              log,
              hostedTransport
            )
            .map(Some(_))
        else Right(None)
      semanticOn <- SemanticWiring.enabled(env, mode)
      semantic <-
        if (semanticOn) SemanticWiring.build(env, config, semanticFactory).map(Some(_))
        else Right(None)
      composition <- ServiceComposition
        .build(
          config,
          runtime,
          Backends(
            data.graph,
            data.directory,
            hosted.fold[LlmPort](new LocalRuleModel())(_.llm),
            localObjectStore(),
            new LocalDynamoDbClient(),
            semantic.map(_.vectors),
            // semanticOn implies hosted, so the query embedder exists.
            hosted.filter(_ => semantic.isDefined).map(_.queryEmbedder),
            semantic.map(_.texts)
          ),
          auth,
          settings
        )
        .left
        .map { e =>
          semantic.foreach(_.close())
          e
        }
      running <- {
        // The actor system is created INSIDE the guarded block: if its creation or the bind throws,
        // the composition and the semantic adapters are closed and the start is a refusal.
        var system: Option[ActorSystem] = None
        try {
          val created = ActorSystem(
            "scholarchain-services",
            HttpServer.pekkoConfig(settings, config.operations.synchronousDeadlineMs.toLong)
          )
          system = Some(created)
          Right(
            new Running(
              composition,
              Await.result(HttpServer.bind(composition, settings)(using created), 30.seconds),
              created,
              hosted,
              log,
              semantic
            )
          )
        } catch {
          case scala.util.control.NonFatal(e) =>
            // A failure of the cleanup itself is reported by CLASS NAME only (never the message,
            // which could carry a value); the start is refused with the original failure either way.
            scala.util
              .Try(
                closeAll(
                  Vector(
                    () => composition.close(),
                    () => semantic.foreach(_.close()),
                    () => system.foreach(s => { val _ = s.terminate() })
                  )
                )
              )
              .failed
              .foreach(f =>
                log(
                  "scholarchain-services: cleanup after the failed start also failed " +
                    s"(${f.getClass.getSimpleName})"
                )
              )
            Left(s"the server could not start: ${e.getClass.getSimpleName}")
        }
      }
    } yield running

  /** Environment names (names only) that stand in for the bind flags; a flag always wins. */
  private val SemanticEnvName = SemanticWiring.Env
  val BindHostEnv = "SC_BIND_HOST"
  val PortEnv = "SC_PORT"
  val AllowNonLoopbackEnv = "SC_ALLOW_NON_LOOPBACK_BIND"

  /**
   * Applies `SC_BIND_HOST`, `SC_PORT` and `SC_ALLOW_NON_LOOPBACK_BIND` (`true`) where the matching
   * flag is absent, so a container can bind `0.0.0.0` without a command-line change. The settings
   * validation (loopback unless opted in, literal IP only) is unchanged. A bad value is refused
   * naming the variable only.
   */
  private def withEnvironmentBind(
      args: Args,
      argv: Vector[String],
      env: Map[String, String]
  ): Either[String, Args] = {
    val flags = Option(argv).getOrElse(Vector.empty).toSet
    def blank(n: String) = env.get(n).map(_.trim).filter(_.nonEmpty)
    for {
      port <-
        if (flags("--port")) Right(args.port)
        else
          blank(PortEnv) match {
            case None => Right(args.port)
            case Some(p) =>
              p.toIntOption
                .filter(n => n >= 0 && n <= 65535)
                .toRight(s"$PortEnv must be in [0, 65535]")
          }
      allow <- blank(AllowNonLoopbackEnv) match {
        case None => Right(args.allowNonLoopbackBind)
        case Some("true") => Right(true)
        case Some("false") => Right(args.allowNonLoopbackBind)
        case Some(_) => Left(s"$AllowNonLoopbackEnv must be true or false")
      }
    } yield args.copy(
      port = port,
      bindHost =
        if (flags("--bind-host")) args.bindHost else blank(BindHostEnv).getOrElse(args.bindHost),
      allowNonLoopbackBind = allow
    )
  }

  /** The exit code of every start-up refusal (arguments, settings, configuration, export, bind). */
  val UsageExitCode: Int = 2

  /**
   * The warning printed after a non-loopback bind. Not every route is behind a bearer token:
   * `/healthz` and `/readyz` answer without a token, and repeated `/readyz` calls can open a
   * downstream circuit breaker (`docs/services.md` 17.1 item 4).
   */
  val NonLoopbackWarning: String =
    "scholarchain-services: WARNING: bound to a non-loopback address over plain HTTP (no TLS); " +
      "/healthz and /readyz answer without a bearer token, and repeated /readyz calls can open " +
      "a downstream circuit breaker (docs/services.md 17.1 item 4); every other route needs a " +
      "bearer token; Pekko HTTP 1.3.0 lacks the 1.4.x parser hardening (17.1 item 1)"

  /**
   * [[start]] plus the messages of [[main]], without exiting: Left is the exit code of a refusal
   * ([[UsageExitCode]]), after the refusal line is written to `err`.
   */
  def launch(
      argv: Vector[String],
      env: Map[String, String],
      systemProperties: Map[String, String],
      err: String => Unit,
      load: (Args, ScholarChainConfig) => Either[String, LocalData] = loadExport,
      hostedTransport: HttpTransport = new JdkHttpTransport(),
      semanticFactory: SemanticFactory = SemanticFactory.aws()
  ): Either[Int, Running] =
    start(argv, env, systemProperties, load, err, hostedTransport, semanticFactory) match {
      case Left(why) =>
        err(s"scholarchain-services: not started: $why")
        Left(UsageExitCode)
      case Right(running) =>
        val host = running.composition.settings.bindHost
        err(s"scholarchain-services: listening on ${renderAddress(host, running.port)}")
        if (running.composition.settings.allowNonLoopbackBind) err(NonLoopbackWarning)
        running.hosted.foreach(h =>
          err(
            s"scholarchain-services: hosted providers active (llm ${h.llm.model.modelId}, " +
              s"embedder ${h.queryEmbedder.model.label}); semantic retrieval is " +
              (if (running.semantic.isDefined) "wired (read-only vector store and text store)"
               else s"NOT wired ($SemanticEnvName=off)")
          )
        )
        Right(running)
    }

  def main(argv: Array[String]): Unit =
    launch(
      Option(argv).fold(Vector.empty[String])(_.toVector),
      sys.env,
      sys.props.toMap,
      line => System.err.println(line)
    ) match {
      case Left(code) => sys.exit(code)
      case Right(running) =>
        sys.addShutdownHook(running.stop())
        ()
    }
}
