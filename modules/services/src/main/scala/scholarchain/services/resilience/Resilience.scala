package scholarchain.services.resilience

import scala.util.control.NonFatal

import scholarchain.core.ports.{StorageError, StorageErrorKind, StorageResult}
import scholarchain.services.{BreakerSettings, RetrySettings}

/** The downstream ports the services call, each behind its own breaker. A closed set. */
enum Downstream(val wire: String) {
  case Graph extends Downstream("graph")
  case Directory extends Downstream("researcher-directory")
  case Vectors extends Downstream("vector-store")
  case Embedder extends Downstream("embedder")
  case Texts extends Downstream("text-objects")
  case Objects extends Downstream("result-objects")
  case Bundles extends Downstream("evidence-bundles")
  case Sessions extends Downstream("query-sessions")
  case EvidenceIndex extends Downstream("evidence-index")
  case Jobs extends Downstream("query-jobs")
  case Idempotency extends Downstream("idempotency")
  case Llm extends Downstream("language-model")
}

/**
 * Records, for the current thread, which downstreams failed or were refused by an open breaker. The
 * query workflow runs on one thread and calls its ports synchronously, so the workflow task can
 * tell a FAILED query caused by an unavailable dependency (job error DOWNSTREAM_UNAVAILABLE) from
 * one whose stage failed for another reason (WORKFLOW_FAILED). Only names are recorded.
 */
object DownstreamTracker {
  private val failures = new ThreadLocal[Option[scala.collection.mutable.Set[Downstream]]] {
    override def initialValue(): Option[scala.collection.mutable.Set[Downstream]] = None
  }

  /** Runs `body` with a fresh record and returns its result and the downstreams that failed. */
  def tracking[A](body: => A): (A, Set[Downstream]) = {
    val set = scala.collection.mutable.Set.empty[Downstream]
    val previous = failures.get()
    failures.set(Some(set))
    try {
      val a = body
      (a, set.toSet)
    } finally failures.set(previous)
  }

  def record(d: Downstream): Unit = failures.get().foreach(_ += d)
}

/**
 * The breakers and the bounded retry of every downstream port call (human decision 7).
 *
 *   - Every call passes its downstream's breaker; an open breaker refuses at once with a retryable
 *     `TRANSIENT` storage error whose detail is the fixed text "circuit open".
 *   - Only an IDEMPOTENT READ is retried: at most `maxReadAttempts` attempts, only on a retryable
 *     error, with a fixed short backoff. Writes are never retried here.
 *   - An exception thrown by a port is caught and turned into an `UNDERLYING_FAILURE` that keeps
 *     only the exception's simple class name (for the operator log); it never reaches a response.
 */
final class Resilience(
    breakerSettings: BreakerSettings,
    retry: RetrySettings,
    nowMillis: () => Long,
    sleep: Long => Unit = ms => if (ms > 0L) Thread.sleep(ms)
) {
  val breakers: Map[Downstream, CircuitBreaker] =
    Downstream.values.toVector
      .map(d => d -> new CircuitBreaker(d.wire, breakerSettings, nowMillis))
      .toMap

  def breaker(d: Downstream): CircuitBreaker = breakers(d)

  /** The fixed detail of a call refused by an open breaker. */
  val CircuitOpen = "circuit open"

  def isCircuitOpen(e: StorageError): Boolean =
    e.kind == StorageErrorKind.Transient && e.detail == CircuitOpen

  /** Whether a store error means the downstream is failing (as opposed to answering "no"). */
  def isFailure(e: StorageError): Boolean = e.kind match {
    case StorageErrorKind.Transient | StorageErrorKind.LimitExceeded |
        StorageErrorKind.Underlying =>
      true
    case _ => false
  }

  private def guarded[A](d: Downstream)(op: => StorageResult[A]): StorageResult[A] =
    try {
      val r = op
      if (r == null)
        Left(StorageError.underlying(d.wire, "the port returned nothing", "NullResult"))
      else r
    } catch {
      case NonFatal(e) =>
        Left(StorageError.underlying(d.wire, "the port call failed", e.getClass.getSimpleName))
    }

  /**
   * A permit for one call, registered with the calling thread's [[CallScope]] (when one is
   * installed) so that a route or probe that gives up on the call counts it as a failure.
   */
  private def acquire(d: Downstream): Option[Permit] = {
    val p = breaker(d).tryAcquire()
    p.foreach(permit => CallScope.active.foreach(_.register(permit)))
    p
  }

  private def once[A](d: Downstream)(op: => StorageResult[A]): StorageResult[A] = {
    val b = breaker(d)
    acquire(d) match {
      case None =>
        DownstreamTracker.record(d)
        Left(StorageError.transient(d.wire, CircuitOpen))
      case Some(p) =>
        val r = guarded(d)(op)
        r match {
          case Left(e) if isFailure(e) =>
            b.onFailure(p)
            DownstreamTracker.record(d)
          case Left(_) => b.onNeutral(p)
          case Right(_) => b.onSuccess(p)
        }
        r
    }
  }

  /** An idempotent read: breaker, and bounded retries on a retryable error. */
  def read[A](d: Downstream)(op: => StorageResult[A]): StorageResult[A] = {
    var attempt = 1
    var result = once(d)(op)
    while (
      attempt < retry.maxReadAttempts && result.left.exists(e => e.retryable && !isCircuitOpen(e))
    ) {
      sleep(retry.backoffMillis)
      attempt += 1
      result = once(d)(op)
    }
    result
  }

  /** A write: breaker only, never retried. */
  def write[A](d: Downstream)(op: => StorageResult[A]): StorageResult[A] = once(d)(op)

  /**
   * A call with its own error type (model, embedder): breaker only, never retried here (the
   * workflow has its own bounded attempts). `failed` says whether an error means the downstream is
   * failing; `refused` builds the error returned when the breaker is open.
   */
  def call[E, A](d: Downstream, failed: E => Boolean, refused: => E, broken: String => E)(
      op: => Either[E, A]
  ): Either[E, A] = {
    val b = breaker(d)
    acquire(d) match {
      case None =>
        DownstreamTracker.record(d)
        Left(refused)
      case Some(p) =>
        val r =
          try {
            val x = op
            if (x == null) Left(broken("NullResult")) else x
          } catch { case NonFatal(e) => Left(broken(e.getClass.getSimpleName)) }
        r match {
          case Left(e) if failed(e) =>
            b.onFailure(p)
            DownstreamTracker.record(d)
          case Left(_) => b.onNeutral(p)
          case Right(_) => b.onSuccess(p)
        }
        r
    }
  }
}
