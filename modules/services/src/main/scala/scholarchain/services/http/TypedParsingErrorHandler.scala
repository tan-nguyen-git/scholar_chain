package scholarchain.services.http

import org.apache.pekko.event.LoggingAdapter
import org.apache.pekko.http.ParsingErrorHandler
import org.apache.pekko.http.scaladsl.model.{
  ContentTypes,
  ErrorInfo,
  HttpEntity,
  HttpResponse,
  StatusCode
}
import org.apache.pekko.http.scaladsl.model.headers.RawHeader
import org.apache.pekko.http.scaladsl.settings.ServerSettings
import org.slf4j.LoggerFactory
import scholarchain.services.api.{ApiErrorCode, ErrorBody}
import upickle.default.write

/**
 * The response to a request so malformed that Pekko HTTP cannot build a request context from it (an
 * over-long URI, an over-long header, a NUL or other illegal character in the request line, a
 * malformed header block). Such a request never reaches the routes, so Pekko calls this handler,
 * configured by `pekko.http.server.parsing.error-handler` ([[scholarchain.services.HttpServer]];
 * the mechanism of Pekko HTTP 1.3.0, instantiated reflectively with no arguments).
 *
 * The response is the typed [[ErrorBody]] with GENERATED request and trace IDs (no header of a
 * request that failed to parse can be trusted) and the same `X-Request-Id` and `X-Trace-Id` headers
 * as every other response. The HTTP status is Pekko's; the code and the message are fixed per
 * status. The parser's own `ErrorInfo` (which may hold the configured limits and the offending
 * input) is never rendered and never logged: the log line holds the status and the IDs only.
 */
final class TypedParsingErrorHandler extends ParsingErrorHandler {

  override def handle(
      status: StatusCode,
      error: ErrorInfo,
      log: LoggingAdapter,
      settings: ServerSettings
  ): org.apache.pekko.http.javadsl.model.HttpResponse =
    TypedParsingErrorHandler.response(status)
}

object TypedParsingErrorHandler {
  private val log = LoggerFactory.getLogger(classOf[TypedParsingErrorHandler])

  /** The code and fixed message for a parser refusal with this status. */
  def codeAndMessage(status: Int): (ApiErrorCode, String) = status match {
    case 414 => (ApiErrorCode.UriTooLong, "the request URI is longer than the server accepts")
    case 431 =>
      (
        ApiErrorCode.HeaderTooLarge,
        "a request header or the header block is larger than the server accepts"
      )
    case 413 => (ApiErrorCode.PayloadTooLarge, "the request body is larger than the limit")
    case _ => (ApiErrorCode.MalformedRequest, "the request could not be parsed")
  }

  def response(status: StatusCode): HttpResponse = {
    val ids = RequestIds(RequestIds.newRequestId(), RequestIds.newTraceId())
    val (code, message) = codeAndMessage(status.intValue)
    log.info(
      s"route=unparsed status=${status.intValue} requestId=${ids.requestId} traceId=${ids.traceId}"
    )
    HttpResponse(
      status,
      headers = Vector(
        RawHeader(RequestIds.RequestIdHeader, ids.requestId),
        RawHeader(RequestIds.TraceIdHeader, ids.traceId)
      ),
      entity = HttpEntity(
        ContentTypes.`application/json`,
        write(ErrorBody(code.wire, message, ids.requestId, ids.traceId, false))
      )
    )
  }
}
