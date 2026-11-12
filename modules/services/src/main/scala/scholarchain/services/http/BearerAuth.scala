package scholarchain.services.http

import java.nio.charset.StandardCharsets.UTF_8
import java.security.MessageDigest

import scholarchain.services.ServiceSettings
import scholarchain.services.api.{ApiError, ApiErrorCode}

/** The two scopes of the course deployment (human decision 2). */
enum Scope(val wire: String) {
  case Read extends Scope("read")
  case Query extends Scope("query")
}

/**
 * An authenticated caller. `label` is a fixed, NON-SECRET name assigned here (never derived from
 * the token); it is the idempotency caller scope
 * ([[scholarchain.core.ids.StableIds.idempotencyKeyHash]]).
 */
final case class Principal(label: String, scopes: Set[Scope]) {
  def has(scope: Scope): Boolean = scopes.contains(scope)
}

/**
 * Static bearer-token authentication (human decision 2). Two tokens: the query token grants `query`
 * and `read`, the read token grants `read` only.
 *
 * THE TOKEN VALUES. They are read from the process environment by NAME at start-up
 * ([[BearerAuth.fromEnvironment]]); no value is in a file, a log line, a response or an error
 * message, and this class keeps only their SHA-256 digests.
 *
 * COMPARISON. A presented token is hashed and compared with EVERY stored digest by
 * `MessageDigest.isEqual`, which is constant time for equal-length inputs (all SHA-256 digests are
 * 32 bytes); no comparison is short-circuited, so the time does not depend on which token matched
 * or on how much of a wrong token was right.
 */
final class BearerAuth private (entries: Vector[(Array[Byte], Principal)]) {
  import BearerAuth.*

  /**
   * Authenticates the raw `Authorization` header values of a request. No header, a repeated header,
   * another scheme, a malformed token and an unknown token are all `401` with one fixed message, so
   * a client learns nothing about which part was wrong.
   */
  def authenticate(authorizationValues: Seq[String]): Either[ApiError, Principal] =
    authorizationValues match {
      case Seq(value) =>
        tokenOf(value) match {
          case None => Left(unauthenticated)
          case Some(token) =>
            val presented = digest(token)
            var found: Option[Principal] = None
            entries.foreach { (stored, principal) =>
              if (MessageDigest.isEqual(stored, presented) && found.isEmpty) found = Some(principal)
            }
            found.toRight(unauthenticated)
        }
      case _ => Left(unauthenticated)
    }

  /** `403` when the caller lacks the scope. */
  def authorize(principal: Principal, scope: Scope): Either[ApiError, Principal] =
    if (principal.has(scope)) Right(principal)
    else
      Left(ApiError(ApiErrorCode.Forbidden, s"this operation needs the '${scope.wire}' scope"))
}

object BearerAuth {
  val QueryPrincipal: Principal = Principal("query-client", Set(Scope.Query, Scope.Read))
  val ReadPrincipal: Principal = Principal("read-client", Set(Scope.Read))

  /** Shortest accepted token, so that a placeholder such as `changeme` can never authenticate. */
  val MinTokenChars = 32
  val MaxTokenChars = 512

  /** RFC 6750 `b64token` characters. */
  private val TokenShape = "[A-Za-z0-9._~+/-]+=*".r

  val unauthenticated: ApiError =
    ApiError(ApiErrorCode.Unauthenticated, "a valid bearer token is required")

  private def digest(token: String): Array[Byte] =
    MessageDigest.getInstance("SHA-256").digest(token.getBytes(UTF_8))

  private def tokenOf(headerValue: String): Option[String] =
    Option(headerValue).flatMap { v =>
      val space = v.indexOf(' ')
      if (space <= 0) None
      else {
        val scheme = v.substring(0, space)
        val token = v.substring(space + 1)
        if (
          scheme.equalsIgnoreCase("Bearer") && token.length >= MinTokenChars &&
          token.length <= MaxTokenChars && TokenShape.matches(token)
        ) Some(token)
        else None
      }
    }

  private def acceptable(token: String): Boolean =
    token != null && token.length >= MinTokenChars && token.length <= MaxTokenChars &&
      TokenShape.matches(token)

  /**
   * Builds the authenticator from token values. At least one token is required, each must be a
   * well-formed token of [[MinTokenChars]] or more, and the two must differ. An error message names
   * the problem, never a value.
   */
  def of(queryToken: Option[String], readToken: Option[String]): Either[String, BearerAuth] = {
    val configured =
      Vector(queryToken.map(_ -> QueryPrincipal), readToken.map(_ -> ReadPrincipal)).flatten
    if (configured.isEmpty) Left("no bearer token is configured; the services refuse to start")
    else if (configured.exists((t, _) => !acceptable(t)))
      Left(
        s"a configured bearer token is not a $MinTokenChars to $MaxTokenChars character " +
          "RFC 6750 token"
      )
    else if (queryToken.isDefined && queryToken == readToken)
      Left("the query token and the read token must differ")
    else Right(new BearerAuth(configured.map((t, p) => digest(t) -> p)))
  }

  /**
   * Reads the tokens from the environment by the variable NAMES in `settings`. The message of a
   * failure names the variables, never a value.
   */
  def fromEnvironment(
      env: Map[String, String],
      settings: ServiceSettings
  ): Either[String, BearerAuth] =
    of(
      env.get(settings.queryTokenEnvName).filter(_.nonEmpty),
      env.get(settings.readTokenEnvName).filter(_.nonEmpty)
    ).left.map(e =>
      s"$e (environment variables ${settings.queryTokenEnvName}, ${settings.readTokenEnvName})"
    )
}
