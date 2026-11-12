package scholarchain.services.resilience

import java.util.concurrent.atomic.{AtomicBoolean, AtomicLong}

import scholarchain.services.BreakerSettings

/** The state of one circuit breaker. */
enum BreakerState(val wire: String, val gauge: Int) {
  case Closed extends BreakerState("CLOSED", 0)
  case Open extends BreakerState("OPEN", 1)
  case HalfOpen extends BreakerState("HALF_OPEN", 2)
}

/**
 * The right to make one call through a breaker. Its verdict (success, failure or neutral) is
 * recorded AT MOST ONCE: whichever comes first of the call's own result and its abandonment (a
 * route or probe that gave up on it, [[CallScope.abandon]]) decides, and the other is ignored. A
 * half-open trial permit belongs to one half-open period (`epoch`); a late verdict of a trial of an
 * earlier period changes nothing.
 */
final class Permit private[resilience] (
    val breaker: CircuitBreaker,
    val id: Long,
    val trial: Boolean,
    val epoch: Long,
    val startedAt: Long
) {
  private val decided = new AtomicBoolean(false)
  private[resilience] def decide(): Boolean = decided.compareAndSet(false, true)
  def isDecided: Boolean = decided.get()
}

/**
 * A small circuit breaker (human decision 7), one per downstream port.
 *
 *   - CLOSED: every call is let through; `failureThreshold` CONSECUTIVE failures open it.
 *   - OPEN: every call is refused at once (the caller gets a retryable "unavailable" error) until
 *     `openMillis` have passed since it opened.
 *   - HALF_OPEN: at most `halfOpenTrials` calls are let through at a time. A trial that succeeds
 *     closes the breaker; a trial that fails opens it again for another `openMillis`.
 *
 * HANGS (review finding M2). A call that was abandoned because its route or probe timed out counts
 * as a FAILURE and releases its trial slot ([[CallScope.abandon]]). A half-open trial that has
 * neither returned nor been abandoned after `openMillis` also counts as a failure: the breaker
 * opens again, so a hung trial can never hold the breaker half-open with its slot taken.
 *
 * What counts as a failure otherwise is the caller's decision ([[Resilience]]): a transient, limit
 * or unclassified store failure, a retryable model or embedder failure, or an exception. A missing
 * element, a refused condition or an invalid request is an ANSWER of the downstream, not a failure.
 *
 * Thread safe; the clock is injected so transitions are tested without waiting.
 */
final class CircuitBreaker(val name: String, settings: BreakerSettings, nowMillis: () => Long) {
  private var current: BreakerState = BreakerState.Closed
  private var consecutiveFailures = 0
  private var openedAt = 0L
  private var epoch = 0L
  private val trials = scala.collection.mutable.LinkedHashMap.empty[Long, Long]

  private val ids = new AtomicLong(0L)
  private val transitionCount = new AtomicLong(0L)
  private val rejectionCount = new AtomicLong(0L)
  private val abandonedCount = new AtomicLong(0L)

  /** Number of state changes so far. */
  def transitions: Long = transitionCount.get()

  /** Number of calls refused because the breaker was open (or its trials were taken). */
  def rejections: Long = rejectionCount.get()

  /** Number of calls counted as failures because they were abandoned or their trial expired. */
  def abandoned: Long = abandonedCount.get()

  /** Half-open trial slots now taken. */
  def trialsInFlight: Int = synchronized(trials.size)

  private def moveTo(next: BreakerState): Unit =
    if (next != current) {
      current = next
      transitionCount.incrementAndGet()
      if (next == BreakerState.Open) openedAt = nowMillis()
      if (next == BreakerState.HalfOpen) epoch += 1L
      trials.clear()
    }

  /**
   * The state now. An OPEN breaker whose open period has passed reads as HALF_OPEN; a HALF_OPEN
   * breaker with a trial older than the open period opens again (the hung trial is a failure).
   */
  def state: BreakerState = synchronized {
    val now = nowMillis()
    if (current == BreakerState.Open && now - openedAt >= settings.openMillis)
      moveTo(BreakerState.HalfOpen)
    else if (
      current == BreakerState.HalfOpen && trials.values.exists(s => now - s >= settings.openMillis)
    ) {
      abandonedCount.incrementAndGet()
      moveTo(BreakerState.Open)
    }
    current
  }

  /** A permit when a call may proceed; the caller must then report exactly one verdict. */
  def tryAcquire(): Option[Permit] = synchronized {
    state match {
      case BreakerState.Closed =>
        Some(new Permit(this, ids.incrementAndGet(), false, epoch, nowMillis()))
      case BreakerState.Open =>
        rejectionCount.incrementAndGet()
        None
      case BreakerState.HalfOpen =>
        if (trials.size < settings.halfOpenTrials) {
          val p = new Permit(this, ids.incrementAndGet(), true, epoch, nowMillis())
          trials.update(p.id, p.startedAt)
          Some(p)
        } else {
          rejectionCount.incrementAndGet()
          None
        }
    }
  }

  /** True when this trial permit belongs to the half-open period now in force. */
  private def liveTrial(p: Permit): Boolean =
    p.trial && current == BreakerState.HalfOpen && p.epoch == epoch && trials.contains(p.id)

  def onSuccess(p: Permit): Unit = synchronized {
    if (p.decide()) {
      if (p.trial) {
        if (liveTrial(p)) moveTo(BreakerState.Closed)
      } else if (current == BreakerState.Closed) consecutiveFailures = 0
    }
  }

  def onFailure(p: Permit): Unit = synchronized {
    if (p.decide()) failed(p)
  }

  /** Records an abandoned call (its route or probe gave up on it) as a failure. */
  def onAbandoned(p: Permit): Unit = synchronized {
    if (p.decide()) {
      abandonedCount.incrementAndGet()
      failed(p)
    }
  }

  private def failed(p: Permit): Unit =
    if (p.trial) {
      if (liveTrial(p)) moveTo(BreakerState.Open)
    } else
      current match {
        case BreakerState.Closed =>
          consecutiveFailures += 1
          if (consecutiveFailures >= settings.failureThreshold) {
            consecutiveFailures = 0
            moveTo(BreakerState.Open)
          }
        case _ => ()
      }

  /** Releases a permit with no verdict on the downstream (it answered "no", not "failed"). */
  def onNeutral(p: Permit): Unit = synchronized {
    if (p.decide()) {
      if (p.trial) { if (liveTrial(p)) moveTo(BreakerState.Closed) }
      else if (current == BreakerState.Closed) consecutiveFailures = 0
    }
  }
}

/**
 * The calls one route or probe made on its worker thread. When the route gives up (its timeout
 * fired first), [[abandon]] counts every call it has not yet heard back from as a breaker failure
 * and releases its trial slot; the calls' own late verdicts are then ignored (one verdict per
 * permit). Installed on the worker thread for the duration of the work ([[CallScope.within]]).
 */
final class CallScope {
  private val permits = new java.util.concurrent.ConcurrentLinkedQueue[Permit]()
  @volatile private var gaveUp = false

  def abandonedAlready: Boolean = gaveUp

  /**
   * A call made after the scope was abandoned is not pre-judged: it gives its own verdict. Only the
   * calls in flight when the route gave up count as failures.
   */
  private[resilience] def register(p: Permit): Unit =
    if (!gaveUp) {
      val _ = permits.add(p)
    }

  def abandon(): Unit = {
    gaveUp = true
    permits.forEach(p => if (!p.isDecided) p.breaker.onAbandoned(p))
  }
}

object CallScope {
  private val current = new ThreadLocal[Option[CallScope]] {
    override def initialValue(): Option[CallScope] = None
  }

  def active: Option[CallScope] = current.get()

  /** Runs `body` with `scope` installed on this thread. */
  def within[A](scope: CallScope)(body: => A): A = {
    val previous = current.get()
    current.set(Some(scope))
    try body
    finally current.set(previous)
  }
}
