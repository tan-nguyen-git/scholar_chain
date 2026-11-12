package scholarchain.services

import java.util.concurrent.atomic.AtomicInteger

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import scholarchain.core.ports.{StorageError, StorageResult}
import scholarchain.services.resilience.*

/** The circuit breaker states and the bounded read retry, with a hand-driven clock. */
final class ResilienceSpec extends AnyWordSpec with Matchers {

  private final class Clock(var now: Long = 0L)

  private def setup(threshold: Int, openMillis: Long = 1000L, attempts: Int) = {
    val clock = new Clock()
    val sleeps = new AtomicInteger(0)
    val r = new Resilience(
      BreakerSettings(threshold, openMillis, 1),
      RetrySettings(attempts, 10L),
      () => clock.now,
      _ => { sleeps.incrementAndGet(); () }
    )
    (r, clock, sleeps)
  }

  private val down: StorageResult[Int] = Left(StorageError.transient("fixture", "down"))
  private val absent: StorageResult[Int] = Left(StorageError.notFound("fixture", "absent"))

  "a circuit breaker" should {
    "open after the threshold of consecutive failures, refuse while open, then half-open" in {
      val (r, clock, _) = setup(threshold = 3, openMillis = 1000L, attempts = 1)
      val b = r.breaker(Downstream.Graph)
      val calls = new AtomicInteger(0)
      def failing = r.write(Downstream.Graph) { calls.incrementAndGet(); down }
      b.state shouldBe BreakerState.Closed
      failing; failing
      b.state shouldBe BreakerState.Closed
      failing
      b.state shouldBe BreakerState.Open
      calls.get() shouldBe 3
      // Open: refused at once, the port is not called, the refusal is retryable.
      val refused = failing
      calls.get() shouldBe 3
      refused.left.toOption.exists(e => e.retryable && r.isCircuitOpen(e)) shouldBe true
      b.rejections shouldBe 1L
      clock.now = 999L
      b.state shouldBe BreakerState.Open
      clock.now = 1000L
      b.state shouldBe BreakerState.HalfOpen
    }

    "close on a successful half-open trial and reopen on a failed one" in {
      val (r, clock, _) = setup(threshold = 1, openMillis = 100L, attempts = 1)
      val b = r.breaker(Downstream.Jobs)
      r.write(Downstream.Jobs)(down)
      b.state shouldBe BreakerState.Open
      clock.now = 100L
      b.state shouldBe BreakerState.HalfOpen
      r.write(Downstream.Jobs)(down)
      b.state shouldBe BreakerState.Open
      clock.now = 200L
      b.state shouldBe BreakerState.HalfOpen
      r.write(Downstream.Jobs)(Right(1)) shouldBe Right(1)
      b.state shouldBe BreakerState.Closed
      b.transitions shouldBe 5L
    }

    "let only the configured number of trials through while half-open" in {
      val (r, clock, _) = setup(threshold = 1, openMillis = 10L, attempts = 1)
      val b = r.breaker(Downstream.Llm)
      r.write(Downstream.Llm)(down)
      clock.now = 10L
      val trial = b.tryAcquire()
      trial.isDefined shouldBe true
      b.tryAcquire() shouldBe None
      b.onSuccess(trial.get)
      b.state shouldBe BreakerState.Closed
    }

    "count an abandoned half-open trial as a failure and release its slot (M2)" in {
      val (r, clock, _) = setup(threshold = 1, openMillis = 100L, attempts = 1)
      val b = r.breaker(Downstream.Graph)
      r.write(Downstream.Graph)(down)
      clock.now = 100L
      b.state shouldBe BreakerState.HalfOpen
      // A trial that hangs inside a route's call scope (through Resilience, which registers it);
      // the route gives up on it.
      val scope = new CallScope
      val entered = new java.util.concurrent.CountDownLatch(1)
      val gate = new java.util.concurrent.CountDownLatch(1)
      val worker = new Thread(() => {
        CallScope.within(scope)(r.read(Downstream.Graph) {
          entered.countDown()
          gate.await()
          Right(1)
        })
        ()
      })
      worker.start()
      entered.await(2, java.util.concurrent.TimeUnit.SECONDS) shouldBe true
      b.trialsInFlight shouldBe 1
      scope.abandon()
      b.state shouldBe BreakerState.Open
      b.trialsInFlight shouldBe 0
      b.abandoned shouldBe 1L
      // Its late success is ignored: the verdict was already given.
      gate.countDown()
      worker.join(2000L)
      b.state shouldBe BreakerState.Open
      clock.now = 200L
      b.tryAcquire().isDefined shouldBe true
    }

    "count a route timeout through Resilience as a failure (M2)" in {
      val (r, _, _) = setup(threshold = 1, openMillis = 100L, attempts = 1)
      val scope = new CallScope
      val gate = new java.util.concurrent.CountDownLatch(1)
      val entered = new java.util.concurrent.CountDownLatch(1)
      val worker = new Thread(() => {
        CallScope.within(scope)(r.read(Downstream.Jobs) {
          entered.countDown()
          gate.await()
          Right(1)
        })
        ()
      })
      worker.start()
      entered.await(2, java.util.concurrent.TimeUnit.SECONDS) shouldBe true
      scope.abandon() // the route gave up while the call hung
      r.breaker(Downstream.Jobs).state shouldBe BreakerState.Open
      gate.countDown()
      worker.join(2000L)
      // The late success does not close the breaker the abandonment opened.
      r.breaker(Downstream.Jobs).state shouldBe BreakerState.Open
    }

    "expire a half-open trial that never returns after the open window (M2)" in {
      val (r, clock, _) = setup(threshold = 1, openMillis = 100L, attempts = 1)
      val b = r.breaker(Downstream.Llm)
      r.write(Downstream.Llm)(down)
      clock.now = 100L
      b.tryAcquire().isDefined shouldBe true // a trial that never reports back
      b.tryAcquire() shouldBe None
      clock.now = 199L
      b.state shouldBe BreakerState.HalfOpen
      clock.now = 200L
      b.state shouldBe BreakerState.Open // the hung trial counted as a failure
      clock.now = 300L
      b.state shouldBe BreakerState.HalfOpen
      b.tryAcquire().isDefined shouldBe true // the slot is free again
    }

    "treat a missing element as an answer, not a failure" in {
      val (r, _, _) = setup(threshold = 1, attempts = 1)
      r.read(Downstream.Bundles)(absent)
      r.breaker(Downstream.Bundles).state shouldBe BreakerState.Closed
    }

    "turn an exception into an unclassified failure that keeps no message" in {
      val (r, _, _) = setup(threshold = 5, attempts = 1)
      val res =
        r.write[Int](Downstream.Objects)(throw new IllegalStateException("s3://secret-bucket/x"))
      res.isLeft shouldBe true
      res.left.toOption.get.detail should not include "secret-bucket"
    }
  }

  "the bounded retry" should {
    "retry an idempotent read on a retryable error up to the attempt bound, never a write" in {
      val (r, _, sleeps) = setup(threshold = 10, attempts = 2)
      val reads = new AtomicInteger(0)
      r.read(Downstream.Jobs) { reads.incrementAndGet(); down }
      reads.get() shouldBe 2
      sleeps.get() shouldBe 1
      val writes = new AtomicInteger(0)
      r.write(Downstream.Jobs) { writes.incrementAndGet(); down }
      writes.get() shouldBe 1
      val missing = new AtomicInteger(0)
      r.read(Downstream.Jobs) { missing.incrementAndGet(); absent }
      missing.get() shouldBe 1
    }
  }
}
