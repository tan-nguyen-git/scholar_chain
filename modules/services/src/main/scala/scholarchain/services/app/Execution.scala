package scholarchain.services.app

import java.util.concurrent.{
  ArrayBlockingQueue,
  Executors,
  RejectedExecutionException,
  ScheduledExecutorService,
  SynchronousQueue,
  ThreadFactory,
  ThreadPoolExecutor,
  TimeUnit
}
import java.util.concurrent.atomic.AtomicInteger

import scala.concurrent.{ExecutionContext, Future, Promise}
import scala.util.control.NonFatal

import scholarchain.services.ServiceSettings
import scholarchain.services.api.{ApiError, ApiErrorCode}
import scholarchain.services.resilience.CallScope

/**
 * The thread pools of the services, owned by the composition root and shut down with it.
 *
 *   - the blocking pool: every synchronous port call made for a route (admission, job, evidence,
 *     graph, explain and readiness reads), so no port call runs on an HTTP dispatcher thread. A
 *     FIXED pool with a BOUNDED queue (review finding M1): a full queue refuses the work at once
 *     with `503 SERVICE_BUSY`, and work whose route already timed out is removed from the queue and
 *     never runs ([[within]]);
 *   - the workflow pool: the query workflows, fixed with a bounded queue, refusing with `503
 *     SERVICE_BUSY` when full;
 *   - `scheduler`: route timeouts and job deadlines;
 *   - `callbacks`: the context of the cheap, non-blocking continuations that combine those futures
 *     (they run on the thread that completed the future, never queue on the blocking pool).
 */
final class Execution(settings: ServiceSettings) extends AutoCloseable {

  private def factory(prefix: String): ThreadFactory = new ThreadFactory {
    private val n = new AtomicInteger(0)
    def newThread(r: Runnable): Thread = {
      val t = new Thread(r, s"$prefix-${n.incrementAndGet()}")
      t.setDaemon(true)
      t
    }
  }

  private def bounded(threads: Int, queue: Int, name: String): ThreadPoolExecutor =
    new ThreadPoolExecutor(
      threads,
      threads,
      0L,
      TimeUnit.MILLISECONDS,
      if (queue == 0) new SynchronousQueue[Runnable]()
      else new ArrayBlockingQueue[Runnable](queue),
      factory(name),
      new ThreadPoolExecutor.AbortPolicy()
    )

  private val blockingPool =
    bounded(settings.blockingThreads, settings.blockingQueue, "sc-services-blocking")

  private val workflowPool =
    bounded(settings.workflowThreads, settings.workflowQueue, "sc-services-workflow")

  val scheduler: ScheduledExecutorService =
    Executors.newScheduledThreadPool(1, factory("sc-services-timer"))

  /** Continuations of futures: cheap and non-blocking only. */
  val callbacks: ExecutionContext = ExecutionContext.parasitic

  /** Work waiting in the blocking pool's queue; for diagnostics and tests. */
  def blockingQueued: Int = blockingPool.getQueue.size

  val busy: ApiError =
    ApiError(ApiErrorCode.ServiceBusy, "the server is busy; retry later")

  /** Submits a workflow task; Left when the bounded queue is full. */
  def submitWorkflow(task: Runnable): Either[ApiError, Unit] =
    try Right(workflowPool.execute(task))
    catch {
      case _: RejectedExecutionException =>
        Left(
          ApiError(
            ApiErrorCode.ServiceBusy,
            "the query workers are busy; retry later with a new idempotency key"
          )
        )
    }

  /** Runs `body` after `millis`. */
  def schedule(millis: Long)(body: => Unit): Unit = {
    scheduler.schedule((() => body): Runnable, math.max(millis, 0L), TimeUnit.MILLISECONDS)
    ()
  }

  /**
   * Runs a blocking `body` on the blocking pool and completes with `504 TIMED_OUT` when it has not
   * finished within `millis`, or at once with `503 SERVICE_BUSY` when the pool's queue is full.
   *
   * When the timeout fires first:
   *   - work that has NOT STARTED is removed from the queue and never runs, and `onNotRun` is
   *     called (so a caller can release what it reserved for it);
   *   - work that IS RUNNING cannot be interrupted safely; it finishes in the background, its
   *     result is dropped, and every downstream call it made that has not answered yet is counted
   *     as a breaker failure ([[CallScope.abandon]], review finding M2).
   */
  def within[A](millis: Long, what: String, onNotRun: () => Unit = () => ())(
      body: => Either[ApiError, A]
  ): Future[Either[ApiError, A]] = {
    val p = Promise[Either[ApiError, A]]()
    val scope = new CallScope
    // 0: queued, 1: running, 2: will not run
    val state = new AtomicInteger(0)
    val task: Runnable = () =>
      if (state.compareAndSet(0, 1)) {
        val r =
          try CallScope.within(scope)(body)
          catch {
            case NonFatal(_) => Left(ApiError(ApiErrorCode.InternalError, "an unexpected error"))
          }
        val _ = p.trySuccess(r)
      }
    try {
      blockingPool.execute(task)
      schedule(millis) {
        val timedOut =
          p.trySuccess(
            Left(ApiError(ApiErrorCode.TimedOut, s"$what did not finish within $millis ms"))
          )
        if (timedOut) {
          scope.abandon()
          if (state.compareAndSet(0, 2)) {
            val _ = blockingPool.remove(task)
            onNotRun()
          }
        }
      }
      p.future
    } catch {
      case _: RejectedExecutionException =>
        state.set(2)
        onNotRun()
        Future.successful(Left(busy))
    }
  }

  /** Completes with `value` after `millis`. */
  def after[A](millis: Long)(value: => A): Future[A] = {
    val p = Promise[A]()
    schedule(millis) {
      val _ = p.trySuccess(value)
    }
    p.future
  }

  def close(): Unit = {
    workflowPool.shutdownNow()
    blockingPool.shutdownNow()
    scheduler.shutdownNow()
    ()
  }
}
