package scholarchain.services

import scala.concurrent.Future

import com.typesafe.config.{Config, ConfigFactory}
import org.apache.pekko.actor.ActorSystem
import org.apache.pekko.http.scaladsl.Http

/**
 * The HTTP server settings and the loopback binding. HTTP/2 is off, no `Server` header is sent, the
 * request body is capped by `maxBodyBytes` at the parser too, and the server-level request timeout
 * is a backstop above the longest route timeout (the routes answer their own typed `504` first).
 * The configuration is Pekko's own reference configuration plus these keys; no `application.conf`
 * or system property is read.
 *
 * NO HEADER VALUE IN PEKKO'S LOG (Phase 11 finding D-3). In Pekko HTTP 1.3.0 a request header that
 * cannot be parsed into its modeled class (for example a malformed `Authorization: Bearer ...`) is
 * kept as a raw header and, by default (`illegal-header-warnings = on`, `error-logging-verbosity =
 * full`), logged at WARNING with the parser's error line, which holds the header value. Both
 * settings are turned off here, for the server and the shared parsing section, so no parser warning
 * is logged at all; the request itself is still handled as before. Parser REFUSALS are answered by
 * [[ParsingErrorHandlerClass]], which logs the status and generated IDs only. Unencrypted traffic
 * logging stays off.
 */
object HttpServer {

  /**
   * The parser-refusal handler (Pekko HTTP 1.3.0 `pekko.http.server.parsing.error-handler`): a
   * request that cannot be parsed gets the typed error body and generated IDs, never the parser's
   * own text.
   */
  val ParsingErrorHandlerClass: String =
    classOf[scholarchain.services.http.TypedParsingErrorHandler].getName

  def pekkoConfig(settings: ServiceSettings, synchronousDeadlineMs: Long): Config = {
    val t = settings.timeouts
    val longest = Vector(
      synchronousDeadlineMs + 2 * t.storeCallMillis,
      t.jobReadMillis,
      t.evidenceMillis,
      t.graphNodeMillis,
      t.graphNeighborsMillis,
      t.explainMillis,
      t.readinessMillis
    ).max
    ConfigFactory
      .parseString(
        s"""
           |pekko.loglevel = "WARNING"
           |pekko.stdout-loglevel = "WARNING"
           |pekko.http.server.enable-http2 = off
           |pekko.http.server.server-header = ""
           |pekko.http.server.request-timeout = ${longest + 5000} ms
           |pekko.http.server.idle-timeout = 60 s
           |pekko.http.server.max-connections = 256
           |pekko.http.server.parsing.max-content-length = ${settings.maxBodyBytes}
           |pekko.http.server.parsing.max-uri-length = 4k
           |pekko.http.server.parsing.max-header-value-length = 4k
           |pekko.http.server.parsing.max-header-count = 64
           |pekko.http.server.verbose-error-messages = off
           |pekko.http.server.parsing.error-handler = "$ParsingErrorHandlerClass"
           |pekko.http.server.parsing.illegal-header-warnings = off
           |pekko.http.server.parsing.error-logging-verbosity = off
           |pekko.http.server.log-unencrypted-network-bytes = off
           |pekko.http.parsing.illegal-header-warnings = off
           |pekko.http.parsing.error-logging-verbosity = off
           |""".stripMargin
      )
      .withFallback(ConfigFactory.defaultReference())
  }

  /**
   * Binds the routes on `settings.bindHost`: a loopback address, or a literal non-loopback address
   * only with `settings.allowNonLoopbackBind` ([[ServiceSettings.bindErrors]]). Any other host is
   * refused here too, whatever validated the settings before.
   */
  def bind(
      composition: ServiceComposition,
      settings: ServiceSettings
  )(using system: ActorSystem): Future[Http.ServerBinding] = {
    val refused = settings.bindErrors
    if (refused.nonEmpty) Future.failed(new IllegalArgumentException(refused.mkString("; ")))
    else Http().newServerAt(settings.bindHost, settings.bindPort).bind(composition.routes.route)
  }
}
