package scholarchain.services

import scala.concurrent.Await
import scala.concurrent.duration.*

import org.apache.pekko.actor.ActorSystem
import org.apache.pekko.http.scaladsl.Http
import scholarchain.core.config.{ScholarChainConfig, ScholarChainConfigLoader}
import scholarchain.core.ids.{IdKind, RunIds}
import scholarchain.core.model.SourceRef
import scholarchain.core.ports.{GraphStorePort, ObjectStorePort, ResearcherDirectoryPort}
import scholarchain.rag.runtime.LocalRuleModel
import scholarchain.services.http.BearerAuth
import scholarchain.storage.directory.LocalResearcherDirectory
import scholarchain.storage.dynamodb.LocalDynamoDbClient
import scholarchain.storage.load.LoadManifests
import scholarchain.storage.parquet.TableRowSources
import scholarchain.storage.runtime.{AnalyticsExport, AnalyticsReadModel, LocalAnalyticsGraphStore}
import scholarchain.storage.s3.LocalObjectStore

/**
 * Local start-up of the REST services (no AWS): `--export-dir <load-manifest directory> --spark-run
 * <run ID> [--port <n>]`.
 *
 * It loads the ScholarChain configuration (`SCHOLARCHAIN_CONFIG_FILE` and the `SCHOLARCHAIN_*`
 * variables), reads the bearer tokens from the environment variables NAMED in [[ServiceSettings]]
 * (`SC_API_QUERY_TOKEN`, `SC_API_READ_TOKEN`: service constants by human decision, not
 * configuration keys), loads the analytics export into the local graph store and researcher
 * directory, and wires the storage module's in-memory DynamoDB client and local object store and
 * the local rule model. It binds to 127.0.0.1 only.
 *
 * Everything is in memory and lost when the process stops; nothing here is durable storage. The
 * cloud seam is [[Backends]]: a deployment passes real adapters instead.
 */
object Main {

  final case class Args(exportDir: String, sparkRunId: String, port: Int)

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
      val system: ActorSystem
  ) {
    def port: Int = binding.localAddress.getPort
    def stop(): Unit = {
      Await.result(binding.unbind(), 10.seconds)
      composition.close()
      val _ = Await.result(system.terminate(), 10.seconds)
    }
  }

  def parseArgs(args: Vector[String]): Either[String, Args] = {
    def value(flag: String): Option[String] = args.sliding(2).collectFirst {
      case Vector(`flag`, v) => v
    }
    val usage = "usage: --export-dir <dir> --spark-run <run ID> [--port <n>]"
    for {
      dir <- value("--export-dir").toRight(usage)
      run <- value("--spark-run").filter(IdKind.Run.isValid).toRight(usage)
      port <- value("--port") match {
        case None => Right(ServiceSettings.default.bindPort)
        case Some(p) => p.toIntOption.filter(n => n >= 0 && n <= 65535).toRight(usage)
      }
    } yield Args(dir, run, port)
  }

  /** The local object store of the audit records and the persisted results (in memory). */
  def localObjectStore(): ObjectStorePort = new LocalObjectStore()

  /** Reads the export of one Spark run into the local graph store and researcher directory. */
  def loadExport(args: Args, config: ScholarChainConfig): Either[String, LocalData] =
    for {
      manifests <- LoadManifests.readAll(args.exportDir).left.map(_.render)
      exported <- AnalyticsExport
        .read(new TableRowSources(), args.sparkRunId, manifests.s3.tables)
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
      load: (Args, ScholarChainConfig) => Either[String, LocalData] = loadExport
  ): Either[String, Running] =
    for {
      args <- parseArgs(argv)
      settings <- ServiceSettings.default.copy(bindPort = args.port).validated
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
      composition <- ServiceComposition.build(
        config,
        runtime,
        Backends(
          data.graph,
          data.directory,
          new LocalRuleModel(),
          localObjectStore(),
          new LocalDynamoDbClient()
        ),
        auth,
        settings
      )
      running <- {
        val system = ActorSystem(
          "scholarchain-services",
          HttpServer.pekkoConfig(settings, config.operations.synchronousDeadlineMs.toLong)
        )
        try
          Right(
            new Running(
              composition,
              Await.result(HttpServer.bind(composition, settings)(using system), 30.seconds),
              system
            )
          )
        catch {
          case scala.util.control.NonFatal(e) =>
            composition.close()
            val _ = system.terminate()
            Left(s"the server could not bind: ${e.getClass.getSimpleName}")
        }
      }
    } yield running

  def main(argv: Array[String]): Unit =
    start(argv.toVector, sys.env, sys.props.toMap) match {
      case Left(why) =>
        System.err.println(s"scholarchain-services: not started: $why")
        sys.exit(2)
      case Right(running) =>
        System.err.println(s"scholarchain-services: listening on 127.0.0.1:${running.port}")
        sys.addShutdownHook(running.stop())
        ()
    }
}
