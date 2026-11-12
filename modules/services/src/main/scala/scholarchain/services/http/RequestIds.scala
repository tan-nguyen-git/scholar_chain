package scholarchain.services.http

import java.security.SecureRandom
import java.util.Locale

/**
 * The request ID and trace ID of one request. Both are on every response (headers `X-Request-Id`
 * and `X-Trace-Id`) and in every error body.
 *
 * An inbound value is used only when it is well formed; anything else (absent, oversized, control
 * characters, another shape) is replaced by a generated ID, and the inbound text is never echoed,
 * logged or stored.
 */
final case class RequestIds(requestId: String, traceId: String)

object RequestIds {
  val RequestIdHeader = "X-Request-Id"
  val TraceIdHeader = "X-Trace-Id"
  val TraceparentHeader = "traceparent"

  /** A client request ID: 8 to 64 ASCII letters, digits, '-' and '_'. */
  val InboundRequestId = "[A-Za-z0-9_-]{8,64}".r

  /** W3C trace context version 00: `00-<32 hex trace>-<16 hex parent>-<2 hex flags>`. */
  private val Traceparent = "00-([0-9a-f]{32})-([0-9a-f]{16})-([0-9a-f]{2})".r
  private val TraceId = "[0-9a-f]{32}".r
  private val Zero32 = "0" * 32
  private val Zero16 = "0" * 16

  private val random = new SecureRandom()

  private def hex(bytes: Int): String = {
    val b = new Array[Byte](bytes)
    random.nextBytes(b)
    b.map(x => f"${x & 0xff}%02x").mkString
  }

  def newRequestId(): String = "req-" + hex(16)
  def newTraceId(): String = hex(16)

  /** The request ID: the inbound one when well formed, else a new one. */
  def requestIdOf(inbound: Option[String]): String =
    inbound.filter(InboundRequestId.matches).getOrElse(newRequestId())

  /**
   * The trace ID: from a well-formed `traceparent` (not the all-zero trace or parent), else from a
   * well-formed `X-Trace-Id`, else a new one.
   */
  def traceIdOf(traceparent: Option[String], inboundTraceId: Option[String]): String =
    traceparent
      .collect {
        case Traceparent(t, p, _) if t != Zero32 && p != Zero16 => t
      }
      .orElse(
        inboundTraceId
          .map(_.toLowerCase(Locale.ROOT))
          .filter(t => TraceId.matches(t) && t != Zero32)
      )
      .getOrElse(newTraceId())

  /** From the (case-insensitive) header list of a request; a repeated header is not trusted. */
  def from(headers: Seq[(String, String)]): RequestIds = {
    def single(name: String): Option[String] = {
      val vs = headers.collect { case (n, v) if n.equalsIgnoreCase(name) => v }
      if (vs.size == 1) vs.headOption else None
    }
    RequestIds(
      requestIdOf(single(RequestIdHeader)),
      traceIdOf(single(TraceparentHeader), single(TraceIdHeader))
    )
  }
}
