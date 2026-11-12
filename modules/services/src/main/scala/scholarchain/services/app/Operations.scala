package scholarchain.services.app

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.LongAdder

import scala.concurrent.{ExecutionContext, Future}
import scala.jdk.CollectionConverters.*

import scholarchain.services.api.ReadinessCheck
import scholarchain.services.resilience.{BreakerState, Downstream, Resilience}

/**
 * One readiness probe: a cheap, read-only call of one downstream port THROUGH its breaker (the
 * probes use the resilient ports). `None` means the downstream is not probed (a call would cost:
 * the model and the embedder), and only its breaker state is reported.
 */
final case class Probe(downstream: Downstream, call: Option[() => Boolean])

/**
 * `GET /readyz`: ready when every probed downstream answers and no breaker is OPEN. Distinct from
 * `GET /healthz`, which calls nothing. A check shows a name, `ok`, `failed`, `timed-out`,
 * `still-running` (the previous probe of that downstream has not finished: no second probe is
 * queued, review finding M1), `busy` (the blocking pool refused the probe) or `not-probed`, and the
 * breaker state; never an error detail.
 */
final class Readiness(
    probes: Vector[Probe],
    resilience: Resilience,
    exec: Execution,
    perCheckMillis: Long
) {
  private val inFlight: Map[Downstream, java.util.concurrent.atomic.AtomicBoolean] =
    probes.map(p => p.downstream -> new java.util.concurrent.atomic.AtomicBoolean(false)).toMap

  /** Whether a probe of `d` is queued or running now; for tests. */
  def probing(d: Downstream): Boolean = inFlight.get(d).exists(_.get())

  def check(): Future[(Boolean, Vector[ReadinessCheck])] = {
    given ExecutionContext = exec.callbacks
    val each = probes.map { p =>
      val status: Future[String] = p.call match {
        case None => Future.successful("not-probed")
        case Some(f) =>
          val flag = inFlight(p.downstream)
          if (!flag.compareAndSet(false, true)) Future.successful("still-running")
          else
            exec
              .within[Boolean](perCheckMillis, p.downstream.wire, () => flag.set(false)) {
                try Right(f())
                finally flag.set(false)
              }
              .map {
                case Right(true) => "ok"
                case Right(false) => "failed"
                case Left(e) if e.code == scholarchain.services.api.ApiErrorCode.ServiceBusy =>
                  "busy"
                case Left(_) => "timed-out"
              }
      }
      status.map(s =>
        ReadinessCheck(p.downstream.wire, s, resilience.breaker(p.downstream).state.wire)
      )
    }
    Future.sequence(each).map { checks =>
      val ready = checks.forall(c => c.status == "ok" || c.status == "not-probed") &&
        checks.forall(_.breaker != BreakerState.Open.wire)
      (ready, checks)
    }
  }
}

/**
 * Plain counters for `GET /metrics` (Prometheus text format): requests by route TEMPLATE and
 * status, a latency histogram per route template, the state of every breaker and its rejections,
 * and the workflow pool refusals. Labels are route templates and fixed names only: never a raw
 * path, an ID, a header, a body or any access material.
 */
final class Metrics(resilience: Resilience) {
  private val requests = new ConcurrentHashMap[(String, Int), LongAdder]()
  private val buckets = new ConcurrentHashMap[(String, Long), LongAdder]()
  private val sums = new ConcurrentHashMap[String, LongAdder]()
  private val counts = new ConcurrentHashMap[String, LongAdder]()
  private val refusals = new LongAdder()

  private def add[K](m: ConcurrentHashMap[K, LongAdder], k: K, n: Long): Unit =
    m.computeIfAbsent(k, _ => new LongAdder()).add(n)

  def record(route: String, status: Int, latencyMillis: Long): Unit = {
    add(requests, (route, status), 1L)
    Metrics.BucketsMillis.filter(latencyMillis <= _).foreach(b => add(buckets, (route, b), 1L))
    add(sums, route, latencyMillis)
    add(counts, route, 1L)
  }

  def workflowRefused(): Unit = refusals.increment()

  def requestCount(route: String, status: Int): Long =
    Option(requests.get((route, status))).fold(0L)(_.sum())

  def render: String = {
    val sb = new StringBuilder
    sb ++= "# TYPE scholarchain_http_requests_total counter\n"
    requests.asScala.toVector.sortBy(e => (e._1._1, e._1._2)).foreach { case ((r, s), n) =>
      sb ++= s"""scholarchain_http_requests_total{route="$r",status="$s"} ${n.sum()}\n"""
    }
    sb ++= "# TYPE scholarchain_http_request_duration_ms histogram\n"
    counts.asScala.keys.toVector.sorted.foreach { r =>
      Metrics.BucketsMillis.foreach { b =>
        val n = Option(buckets.get((r, b))).fold(0L)(_.sum())
        sb ++= s"""scholarchain_http_request_duration_ms_bucket{route="$r",le="$b"} $n\n"""
      }
      val total = counts.get(r).sum()
      sb ++= s"""scholarchain_http_request_duration_ms_bucket{route="$r",le="+Inf"} $total\n"""
      sb ++= s"""scholarchain_http_request_duration_ms_sum{route="$r"} ${sums.get(r).sum()}\n"""
      sb ++= s"""scholarchain_http_request_duration_ms_count{route="$r"} $total\n"""
    }
    sb ++= "# TYPE scholarchain_breaker_state gauge\n"
    sb ++= "# HELP scholarchain_breaker_state 0 closed, 1 open, 2 half-open\n"
    Downstream.values.foreach { d =>
      val b = resilience.breaker(d)
      sb ++= s"""scholarchain_breaker_state{downstream="${d.wire}"} ${b.state.gauge}\n"""
    }
    sb ++= "# TYPE scholarchain_breaker_rejections_total counter\n"
    Downstream.values.foreach { d =>
      sb ++= s"""scholarchain_breaker_rejections_total{downstream="${d.wire}"} ${resilience
          .breaker(d)
          .rejections}\n"""
    }
    sb ++= "# TYPE scholarchain_workflow_refusals_total counter\n"
    sb ++= s"scholarchain_workflow_refusals_total ${refusals.sum()}\n"
    sb.result()
  }
}

object Metrics {
  val BucketsMillis: Vector[Long] =
    Vector(5L, 10L, 25L, 50L, 100L, 250L, 500L, 1000L, 2500L, 5000L, 10000L)
}
