package scholarchain.services.api

import scholarchain.core.model.QueryJobErrorCode
import upickle.default.{ReadWriter, macroRW}

/**
 * The closed set of error codes of the REST API, each with its HTTP status and whether a client may
 * retry the same request. Every error response carries one of these codes in the typed
 * [[ErrorBody]]; no response carries an exception class, a stack trace, a file path, a bucket or
 * table name, query text, a header value or any access material.
 */
enum ApiErrorCode(val wire: String, val status: Int, val retryable: Boolean) {
  case InvalidId extends ApiErrorCode("INVALID_ID", 400, false)
  case InvalidJson extends ApiErrorCode("INVALID_JSON", 400, false)
  case ValidationFailed extends ApiErrorCode("VALIDATION_FAILED", 400, false)
  case MissingIdempotencyKey extends ApiErrorCode("MISSING_IDEMPOTENCY_KEY", 400, false)
  case InvalidIdempotencyKey extends ApiErrorCode("INVALID_IDEMPOTENCY_KEY", 400, false)
  case InvalidHeader extends ApiErrorCode("INVALID_HEADER", 400, false)

  /** A request the HTTP parser refused (illegal character, malformed request line or header). */
  case MalformedRequest extends ApiErrorCode("MALFORMED_REQUEST", 400, false)
  case Unauthenticated extends ApiErrorCode("UNAUTHENTICATED", 401, false)
  case Forbidden extends ApiErrorCode("FORBIDDEN", 403, false)
  case NotFound extends ApiErrorCode("NOT_FOUND", 404, false)
  case JobNotFound extends ApiErrorCode("JOB_NOT_FOUND", 404, false)
  case EvidenceNotFound extends ApiErrorCode("EVIDENCE_NOT_FOUND", 404, false)
  case NodeNotFound extends ApiErrorCode("NODE_NOT_FOUND", 404, false)
  case QueryNotFound extends ApiErrorCode("QUERY_NOT_FOUND", 404, false)
  case MethodNotAllowed extends ApiErrorCode("METHOD_NOT_ALLOWED", 405, false)
  case IdempotencyConflict extends ApiErrorCode("IDEMPOTENCY_CONFLICT", 409, false)
  case IdempotencyKeyExpired extends ApiErrorCode("IDEMPOTENCY_KEY_EXPIRED", 409, false)

  /** A replay of a key whose job FAILED: the key is spent; retry with a NEW key. */
  case IdempotencyKeyFailed extends ApiErrorCode("IDEMPOTENCY_KEY_FAILED", 409, false)
  case LengthRequired extends ApiErrorCode("LENGTH_REQUIRED", 411, false)
  case PayloadTooLarge extends ApiErrorCode("PAYLOAD_TOO_LARGE", 413, false)
  case UriTooLong extends ApiErrorCode("URI_TOO_LONG", 414, false)
  case UnsupportedMediaType extends ApiErrorCode("UNSUPPORTED_MEDIA_TYPE", 415, false)
  case HeaderTooLarge extends ApiErrorCode("HEADER_TOO_LARGE", 431, false)
  case UnsupportedQueryConstraint extends ApiErrorCode("UNSUPPORTED_QUERY_CONSTRAINT", 422, false)
  case UnsupportedGraphRequest extends ApiErrorCode("UNSUPPORTED_GRAPH_REQUEST", 422, false)
  case InternalError extends ApiErrorCode("INTERNAL_ERROR", 500, false)
  case WorkflowFailed extends ApiErrorCode("WORKFLOW_FAILED", 500, false)
  case DownstreamFailed extends ApiErrorCode("DOWNSTREAM_FAILED", 502, false)
  case DownstreamUnavailable extends ApiErrorCode("DOWNSTREAM_UNAVAILABLE", 503, true)
  case ServiceBusy extends ApiErrorCode("SERVICE_BUSY", 503, true)
  case NotReady extends ApiErrorCode("NOT_READY", 503, true)
  case TimedOut extends ApiErrorCode("TIMED_OUT", 504, true)
}

object ApiErrorCode {
  def fromWire(s: String): Option[ApiErrorCode] = values.find(_.wire == s)

  /**
   * The status of a FAILED query job (the result route and a synchronous `POST /v1/query`). The
   * retry flag of a job error comes from core ([[QueryJobErrorCode.retryable]]); the HTTP code is
   * this module's.
   */
  def ofJobError(code: QueryJobErrorCode): ApiErrorCode = code match {
    case QueryJobErrorCode.TimedOut => TimedOut
    case QueryJobErrorCode.DownstreamUnavailable => DownstreamUnavailable
    case QueryJobErrorCode.WorkflowFailed => WorkflowFailed
    case QueryJobErrorCode.InternalError => InternalError
  }
}

/**
 * One API error before the request and trace IDs are attached. `message` is a fixed, operator-safe
 * sentence written by this module; it never contains a request value, a downstream message or a
 * resource name.
 */
final case class ApiError(code: ApiErrorCode, message: String, retryable: Boolean) {
  def status: Int = code.status
}

object ApiError {
  def apply(code: ApiErrorCode, message: String): ApiError = ApiError(code, message, code.retryable)

  /** Printable ASCII of bounded length: what an error message may hold. */
  def isSafeMessage(m: String): Boolean =
    m != null && m.nonEmpty && m.length <= 300 && m.forall(c => c >= ' ' && c <= '~')
}

/**
 * The typed error body of EVERY error response.
 *
 * @param requestId
 *   the request ID of this request (the client's, when well formed; otherwise generated)
 * @param traceId
 *   the W3C trace ID of this request (from a well-formed `traceparent`; otherwise generated)
 */
final case class ErrorBody(
    code: String,
    message: String,
    requestId: String,
    traceId: String,
    retryable: Boolean
)

object ErrorBody {
  given ReadWriter[ErrorBody] = macroRW[ErrorBody]
}
