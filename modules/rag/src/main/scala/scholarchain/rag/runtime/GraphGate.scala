package scholarchain.rag.runtime

import scala.collection.mutable.ArrayBuffer
import scala.util.control.NonFatal

import scholarchain.core.model.QueryOperation
import scholarchain.core.ports.{
  GraphQueries,
  GraphQueryName,
  GraphRead,
  GraphResult,
  GraphStorePort,
  GraphValue,
  StorageErrorKind,
  TypedGraphQuery
}

/** One graph call as the gate saw it; kept for the audit trail and for tests. */
final case class GraphCallRecord(
    query: GraphQueryName,
    parameters: Map[String, String],
    limit: Int,
    rows: Int,
    truncated: Boolean,
    outcome: String,
    latencyMillis: Long
)

/**
 * The only path from the runtime agents to the graph store. Every read is a [[GraphRead]] built by
 * core from a named query and typed parameters, so no text can travel as a query. The gate adds the
 * runtime bounds:
 *
 *   - ALLOWLIST: a query is sent only when it is on the reviewed allowlist of one of the plan's
 *     operations ([[GraphQueries.isAllowed]]);
 *   - CALL BUDGET: at most `maxGraphCalls` reads per query;
 *   - DEADLINE: no read starts after `queryDeadlineMillis`;
 *   - TIMEOUT: a read that took longer than `graphCallTimeoutMillis` is DISCARDED and reported as
 *     missing evidence. The port is synchronous, so the read is not interrupted; its late result is
 *     simply not used.
 *
 * A refusal is a Left with a reason; the agents turn it into a reported gap, never into a guess.
 */
final class GraphGate(
    port: GraphStorePort,
    operations: Vector[QueryOperation],
    limits: RuntimeLimits,
    clock: RuntimeClock
) {
  private val started = clock.nowMillis()
  private val log = ArrayBuffer.empty[GraphCallRecord]

  def calls: Vector[GraphCallRecord] = log.toVector

  private def render(p: Map[String, GraphValue]): Map[String, String] =
    p.map((k, v) => k -> Option(v).fold("")(_.render))

  def read(request: Either[String, GraphRead]): Either[String, GraphResult] =
    request match {
      case Left(e) => Left(s"read refused by core: $e")
      case Right(r) =>
        val name = r.query.wire
        def record(rows: Int, truncated: Boolean, outcome: String, latency: Long): Unit =
          log += GraphCallRecord(
            r.query,
            render(r.parameters),
            r.limit,
            rows,
            truncated,
            outcome,
            latency
          )
        if (!GraphQueries.isAllowed(r.query, operations)) {
          record(0, false, "REFUSED_NOT_ALLOWLISTED", 0L)
          Left(s"$name is not on the allowlist of ${operations.map(_.wire).mkString(",")}")
        } else if (log.size >= limits.maxGraphCalls) {
          record(0, false, "REFUSED_CALL_BUDGET", 0L)
          Left(s"$name skipped: the budget of ${limits.maxGraphCalls} graph reads is spent")
        } else if (clock.nowMillis() - started > limits.queryDeadlineMillis) {
          record(0, false, "REFUSED_DEADLINE", 0L)
          Left(s"$name skipped: the query deadline of ${limits.queryDeadlineMillis} ms passed")
        } else {
          val t0 = clock.nowMillis()
          // Phase 11 D4/C1: the reason becomes a gap that the answer shows to the client, so it is
          // a fixed phrase naming the query and the error KIND code only: never the resource name,
          // the exception class, the adapter detail or any adapter message.
          val result =
            try port.read(r).left.map(e => GraphGate.failedGap(name, e.kind.wire))
            catch {
              case NonFatal(_) =>
                Left(GraphGate.failedGap(name, StorageErrorKind.Underlying.wire))
            }
          val latency = math.max(clock.nowMillis() - t0, 0L)
          result match {
            case Left(e) =>
              record(0, false, "FAILED", latency)
              Left(e)
            case Right(res) if res == null || res.rows == null || res.query != r.query =>
              record(0, false, "MALFORMED", latency)
              Left(s"$name returned no result of its own query")
            case Right(res) if latency > limits.graphCallTimeoutMillis =>
              record(res.rows.size, res.truncated, "TIMED_OUT", latency)
              Left(s"$name timed out after $latency ms (limit ${limits.graphCallTimeoutMillis} ms)")
            case Right(res) =>
              record(res.rows.size, res.truncated, "OK", latency)
              Right(res)
          }
        }
    }

  /** A typed runtime query: its rows decoded and checked by core, and the truncation flag. */
  def typed[R](q: TypedGraphQuery[R]): Either[String, (Vector[R], Boolean)] =
    read(q.read).flatMap(res =>
      q.decode(res).map(rows => (rows, res.truncated)).left.map(e => s"${q.query.wire}: $e")
    )
}

object GraphGate {

  /**
   * The gap of a failed graph read (Phase 11 D4/C1): the query name and the storage error kind code
   * (a [[StorageErrorKind]] wire value), nothing else. A read that threw is reported with the kind
   * `UNDERLYING_FAILURE`, never with the exception class.
   */
  def failedGap(queryName: String, kindCode: String): String = s"$queryName failed: $kindCode"
}
