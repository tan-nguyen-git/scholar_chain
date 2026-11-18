package scholarchain.rag.hosted

import java.net.URI
import java.net.http.{HttpClient, HttpRequest, HttpResponse}
import java.nio.charset.StandardCharsets.UTF_8
import java.time.Duration

import scala.jdk.OptionConverters.*
import scala.util.control.NonFatal

import scholarchain.core.model.SafeText

// The shared, JDK-only HTTP layer of the hosted providers (Phase 15). It adds no dependency: the
// transport is java.net.http.HttpClient and the JSON library is the build's upickle (ujson). The
// transport is a trait so tests inject a fake or point the JDK transport at a local stub server.
//
// SECRETS. An API key is supplied as a function and is read once per HTTP attempt. It is placed
// only in a request header. It is never logged, never put in an error detail and never stored.
// [[Redactor]] removes the key text from every message before it can leave this package.

/** One reply: status, body text and the `retry-after` header in seconds, when present. */
final case class HttpReply(status: Int, body: String, retryAfterSeconds: Option[Long])

/** A transport failure with no reply (timeout, connection refused, interrupted). */
final case class TransportFailure(message: String, timedOut: Boolean)

/** Posts one JSON body. Implementations hold no key. */
trait HttpTransport {
  def postJson(
      url: String,
      headers: Map[String, String],
      body: String,
      timeoutMillis: Long
  ): Either[TransportFailure, HttpReply]
}

/** The production transport on java.net.http.HttpClient. */
final class JdkHttpTransport(connectTimeoutMillis: Long = 10000L) extends HttpTransport {
  private val client: HttpClient =
    HttpClient
      .newBuilder()
      .connectTimeout(Duration.ofMillis(connectTimeoutMillis))
      .followRedirects(HttpClient.Redirect.NEVER)
      .build()

  def postJson(
      url: String,
      headers: Map[String, String],
      body: String,
      timeoutMillis: Long
  ): Either[TransportFailure, HttpReply] =
    try {
      val b = HttpRequest
        .newBuilder(URI.create(url))
        .timeout(Duration.ofMillis(timeoutMillis))
        .header("content-type", "application/json")
        .POST(HttpRequest.BodyPublishers.ofString(body, UTF_8))
      headers.foreach((k, v) => b.header(k, v))
      val r = client.send(b.build(), HttpResponse.BodyHandlers.ofString(UTF_8))
      val retryAfter = r.headers().firstValue("retry-after").toScala.flatMap(_.trim.toLongOption)
      Right(HttpReply(r.statusCode(), r.body(), retryAfter))
    } catch {
      case _: java.net.http.HttpTimeoutException =>
        Left(TransportFailure("request timed out", timedOut = true))
      case _: InterruptedException =>
        Thread.currentThread().interrupt()
        Left(TransportFailure("request interrupted", timedOut = false))
      case NonFatal(e) =>
        // The exception text is not copied: it can hold the URL. Only the class name is kept.
        Left(TransportFailure(s"transport failure (${e.getClass.getSimpleName})", timedOut = false))
    }
}

/** Bounded retry with exponential backoff. `maxAttempts` includes the first attempt. */
final case class RetryPolicy(
    maxAttempts: Int = 3,
    baseDelayMillis: Long = 500L,
    maxDelayMillis: Long = 8000L
) {
  require(maxAttempts >= 1 && maxAttempts <= 10, "maxAttempts must be in [1, 10]")
  require(baseDelayMillis >= 0 && maxDelayMillis >= baseDelayMillis, "bad delay bounds")

  /** Delay before attempt `nextAttempt` (2 or more), honouring a capped `retry-after`. */
  def delayBefore(nextAttempt: Int, retryAfterSeconds: Option[Long]): Long = {
    val exp = baseDelayMillis * (1L << math.min(nextAttempt - 2, 20))
    val backoff = math.min(exp, maxDelayMillis)
    retryAfterSeconds.fold(backoff)(s => math.min(math.max(s, 0L) * 1000L, maxDelayMillis))
  }
}

/** Removes the key, and unsafe forms, from any message. */
object Redactor {
  def apply(raw: String, secrets: Seq[String]): String = {
    val noSecrets =
      secrets.filter(s => s != null && s.nonEmpty).foldLeft(Option(raw).getOrElse("")) {
        (text, s) => text.replace(s, SafeText.Redaction)
      }
    SafeText.sanitize(noSecrets).filterNot(c => c.isControl && c != ' ')
  }

  def snippet(raw: String, secrets: Seq[String], max: Int = 200): String = {
    val clean = apply(raw, secrets)
    if (clean.length <= max) clean else clean.take(max) + "..."
  }
}

/** What an HTTP call ended with, before provider-specific decoding. */
sealed trait CallFailure { def retryable: Boolean; def detail: String }
final case class RetryableFailure(detail: String, retryAfterSeconds: Option[Long] = None)
    extends CallFailure { val retryable = true }
final case class FinalFailure(detail: String) extends CallFailure { val retryable = false }

/** The end of a bounded call: the value or failure, and the number of HTTP attempts made. */
final case class CallResult[A](result: Either[CallFailure, A], attempts: Int)

/** Runs one request with bounded retry. `sleep` is injected so tests do not wait. */
final class RetryingCaller(
    transport: HttpTransport,
    policy: RetryPolicy,
    timeoutMillis: Long,
    sleep: Long => Unit = ms => Thread.sleep(ms),
    onRetry: (Int, String) => Unit = (_, _) => ()
) {

  /**
   * `key` is read per attempt and trimmed; a blank key, or one with a control character inside, is
   * a FINAL failure and no request is made. `classify` turns a reply into Right(value) or a
   * failure. Returns the outcome and the number of HTTP attempts made (also on failure).
   */
  def run[A](
      url: String,
      headers: String => Map[String, String],
      body: String,
      key: () => Option[String],
      classify: HttpReply => Either[CallFailure, A]
  ): CallResult[A] = {
    var attempt = 1
    var sent = 0
    var result: Option[Either[CallFailure, A]] = None
    while (result.isEmpty) {
      val k = try key()
      catch { case NonFatal(_) => None }
      k.map(_.trim).filter(_.nonEmpty) match {
        case None =>
          result = Some(Left(FinalFailure("the provider API key is not configured")))
        case Some(secret) if secret.exists(c => c.isControl || c.isWhitespace) =>
          result = Some(Left(FinalFailure("the provider API key is malformed")))
        case Some(secret) =>
          sent += 1
          val outcome: Either[CallFailure, A] =
            transport.postJson(url, headers(secret), body, timeoutMillis) match {
              case Left(f) =>
                Left(RetryableFailure(Redactor.snippet(f.message, Seq(secret))))
              case Right(reply) =>
                classify(reply).left.map {
                  case RetryableFailure(d, ra) =>
                    RetryableFailure(Redactor.snippet(d, Seq(secret)), ra)
                  case FinalFailure(d) => FinalFailure(Redactor.snippet(d, Seq(secret)))
                }
            }
          outcome match {
            case Right(v) => result = Some(Right(v))
            case Left(f) if f.retryable && attempt < policy.maxAttempts =>
              attempt += 1
              onRetry(attempt, f.detail)
              val ra = f match {
                case RetryableFailure(_, r) => r
                case _ => None
              }
              try sleep(policy.delayBefore(attempt, ra))
              catch {
                case _: InterruptedException =>
                  Thread.currentThread().interrupt()
                  result = Some(Left(FinalFailure("the call was interrupted while waiting")))
              }
            case Left(f) =>
              result = Some(
                Left(
                  if (f.retryable)
                    RetryableFailure(s"${f.detail} (after $attempt attempts)")
                  else f
                )
              )
          }
      }
    }
    CallResult(result.get, sent)
  }

  /** The standard HTTP status classification shared by both providers. */
  def statusFailure(reply: HttpReply, provider: String): CallFailure = {
    val s = reply.status
    if (s == 429 || s == 408 || s == 409 || s >= 500)
      RetryableFailure(s"$provider returned HTTP $s", reply.retryAfterSeconds)
    else if (s == 401 || s == 403)
      FinalFailure(s"$provider rejected the credentials (HTTP $s)")
    else if (s >= 400 && s < 500)
      FinalFailure(s"$provider returned HTTP $s${errorDetail(reply.body)}")
    else FinalFailure(s"$provider returned HTTP $s")
  }

  /**
   * For a 4xx reply only: " (type: message)" from the JSON `error.type` and `error.message`, and
   * nothing else of the body. The values are returned raw (control characters stripped) and the
   * whole detail passes through [[Redactor]] once, in `run`: key removed, then sanitized, then
   * capped at 200 characters. Empty when the body has no such two string values.
   */
  private def errorDetail(body: String): String =
    try {
      val err = ujson.read(body)("error")
      val t = err("type").str
      val m = err("message").str
      // Neither rewritten nor capped here: SafeText could alter part of the key, and a cut could
      // split it. Only control characters go (the key has none, `run` refuses such a key). `run`
      // removes the exact key FIRST, then sanitizes, then caps.
      def plain(s: String) = s.filterNot(c => c.isControl && c != ' ')
      s" (${plain(t)}: ${plain(m)})"
    } catch { case NonFatal(_) => "" }
}

/** URL rule: the key travels in a header, so the URL must be https, or plain http on loopback. */
object HttpsOnly {
  def check(url: String): Either[String, String] =
    try {
      val u = URI.create(url)
      val host = Option(u.getHost).getOrElse("")
      val loopback = host == "localhost" || host == "127.0.0.1" || host == "[::1]"
      if (u.getUserInfo != null || u.getRawQuery != null || u.getRawFragment != null)
        Left("the base URL must have no user information, query or fragment")
      else if (u.getScheme == "https" && host.nonEmpty) Right(url.stripSuffix("/"))
      else if (u.getScheme == "http" && loopback) Right(url.stripSuffix("/"))
      else Left("the base URL must be https (http is allowed only on loopback)")
    } catch { case NonFatal(_) => Left("the base URL is not a valid URI") }
}
