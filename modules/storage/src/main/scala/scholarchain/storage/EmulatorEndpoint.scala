package scholarchain.storage

import java.net.URI
import scala.util.Try

/**
 * The OPTIONAL local-emulator endpoint for the S3, DynamoDB and S3 Vectors clients.
 *
 * THE RULE, AND WHY IT EXISTS. An emulator override must never be able to redirect real traffic. So
 * [[parse]] accepts ONLY an `https` URL whose host is exactly `127.0.0.1`, `localhost` or `[::1]`,
 * with no user information, no query and no fragment, and no path beyond `/`. Everything else is
 * refused, including `http`, `0.0.0.0`, any public host, a lookalike such as `localhost.evil.com`,
 * and a URL that carries `user:password@`. The host is compared whole, never by prefix or suffix.
 *
 * NO ECHO. A refusal names the rule and never repeats the offered value, because a URL can carry
 * credentials in its user information.
 *
 * WHERE IT TAKES EFFECT. [[resolve]] returns an endpoint only when the integration property
 * ([[AwsClients.IntegrationProperty]]) is `true` AND [[Property]] is set. With the integration
 * property absent the override property is ignored, so `sbt check` and every production path build
 * the clients exactly as before.
 */
object EmulatorEndpoint {

  /**
   * The JVM system property. It does not start with `scholarchain.`, so the config loader ignores
   * it.
   */
  val Property = "scholarchain-storage.emulator-endpoint"

  /** The only hosts accepted, compared in lower case. */
  val AllowedHosts: Set[String] = Set("127.0.0.1", "localhost", "[::1]")

  val Rule: String =
    "the emulator endpoint must be an https URL whose host is exactly 127.0.0.1, localhost or [::1], " +
      "with no user information, query, fragment or path"

  /** Parses an offered value. The Left text names the rule and never echoes the value. */
  def parse(value: String): Either[String, URI] =
    Option(value).map(_.trim).filter(_.nonEmpty) match {
      case None => Left(s"refused: the emulator endpoint is empty; $Rule")
      case Some(text) =>
        Try(new URI(text)).toOption match {
          case None => Left(s"refused: the emulator endpoint is not a valid URL; $Rule")
          case Some(uri) => check(uri)
        }
    }

  private def check(uri: URI): Either[String, URI] = {
    val rawAuthority = Option(uri.getRawAuthority).getOrElse("")
    val rawPath = Option(uri.getRawPath).getOrElse("")
    if (!"https".equalsIgnoreCase(Option(uri.getScheme).getOrElse("")))
      Left(s"refused: the scheme is not https; $Rule")
    else if (uri.isOpaque || rawAuthority.isEmpty)
      Left(s"refused: the URL has no authority; $Rule")
    else if (uri.getRawUserInfo != null || rawAuthority.contains("@"))
      Left(s"refused: the URL carries user information; $Rule")
    else if (uri.getHost == null)
      Left(s"refused: the URL has no host; $Rule")
    else if (!AllowedHosts.contains(uri.getHost.toLowerCase(java.util.Locale.ROOT)))
      Left(s"refused: the host is not a local one; $Rule")
    else if (uri.getRawQuery != null || uri.getRawFragment != null)
      Left(s"refused: the URL has a query or a fragment; $Rule")
    else if (rawPath.nonEmpty && rawPath != "/")
      Left(s"refused: the URL has a path; $Rule")
    else Right(uri)
  }

  /**
   * Pure resolution, for tests: no override unless integration is on and a value is given. A given
   * value that breaks the rule is a Left, never silently dropped.
   */
  def resolve(integrationOn: Boolean, value: Option[String]): Either[String, Option[URI]] =
    if (!integrationOn) Right(None)
    else
      value match {
        case None => Right(None)
        case Some(v) => parse(v).map(Some(_))
      }

  /**
   * Reads the system properties. Throws IllegalArgumentException (value not echoed) on a refusal.
   */
  def fromSystemProperties(): Option[URI] =
    resolve(AwsClients.integrationEnabled, Option(System.getProperty(Property))) match {
      case Right(endpoint) => endpoint
      case Left(reason) => throw new IllegalArgumentException(reason)
    }
}
