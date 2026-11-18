package scholarchain.services

import scala.collection.mutable
import scala.util.control.{ControlThrowable, NonFatal}

import scholarchain.core.model.EmbeddingModelVersion
import scholarchain.core.ports.{EmbeddingError, EmbeddingPort}
import scholarchain.rag.hosted.{HttpReply, HttpTransport, TransportFailure}

/**
 * Thrown to stop a run cleanly at its wall-clock limit. A [[ControlThrowable]], like
 * [[EmbedAbort]], so no `NonFatal` handler swallows it. Nothing finished is lost: the identity
 * registry holds every item that was written, and a rerun skips those items.
 */
final class EmbedStop(val reason: String) extends ControlThrowable

/**
 * The rate limits of the Voyage account tier and the runner's reaction to a rate-limit reply.
 *
 * The free tier of voyage-4-lite allows 10,000 tokens per minute and 3 requests per minute
 * (observed 2026-11-17). The defaults keep a margin under both.
 */
final case class PacingSettings(
    tokensPerMinute: Long = EmbedOptions.DefaultVoyageTokensPerMinute,
    requestsPerMinute: Int = EmbedOptions.DefaultVoyageRequestsPerMinute,
    tokenFactor: Double = EmbedOptions.DefaultTokenEstimateFactor,
    maxRateLimitWaits: Int = EmbedOptions.DefaultMaxRateLimitWaits,
    windowMillis: Long = 60000L,
    defaultBackoffMillis: Long = 65000L,
    maxRetryAfterMillis: Long = 300000L
) {

  /**
   * The most estimated tokens one request may hold. With two or more requests per minute allowed it
   * is half the per-minute budget, so two requests fit one window and the budget is used well (a
   * request at the full budget would leave no room for a second one). Never above the budget.
   */
  def requestTokenCap: Long =
    if (requestsPerMinute >= 2) math.max(1L, tokensPerMinute / 2L) else tokensPerMinute
}

/** Token arithmetic and request packing, all pure. */
object EmbedBatching {

  /** The pre-call estimate of one text: characters / 4 times the calibration factor, rounded up. */
  def tokensOf(text: String, factor: Double): Long =
    math.ceil(TokenEstimate.of(text).toDouble * factor).toLong

  /**
   * Cuts `items`, in order, into requests of at most `maxItems` items and at most `maxTokens`
   * estimated tokens. An item that alone is over `maxTokens` gets a request of its own (the caller
   * refuses it).
   */
  def pack[A](
      items: Vector[A],
      tokens: A => Long,
      maxItems: Int,
      maxTokens: Long
  ): Vector[Vector[A]] = {
    val out = Vector.newBuilder[Vector[A]]
    var current = Vector.empty[A]
    var sum = 0L
    items.foreach { item =>
      val t = tokens(item)
      if (current.nonEmpty && (current.size >= maxItems || sum + t > maxTokens)) {
        out += current
        current = Vector.empty
        sum = 0L
      }
      current = current :+ item
      sum += t
    }
    if (current.nonEmpty) out += current
    out.result()
  }

  /** The tokens (with the factor) of each Voyage request of a plan, in order. */
  def requestPlan(
      texts: Vector[String],
      batchSize: Int,
      settings: PacingSettings
  ): Vector[Vector[Long]] =
    texts
      .grouped(batchSize)
      .flatMap(manifest =>
        pack[String](
          manifest,
          tokensOf(_, settings.tokenFactor),
          batchSize,
          settings.requestTokenCap
        )
          .map(_.map(tokensOf(_, settings.tokenFactor)))
      )
      .toVector

  /** The wall time the pacing alone needs for these requests, by simulating the pacer. */
  def minimumWallMillis(requests: Vector[Vector[Long]], settings: PacingSettings): Long = {
    var t = 0L
    val pacer = new RequestPacer(settings, () => t, ms => t += ms)
    requests.foreach(r => pacer.acquire(r.sum))
    t
  }

  def duration(millis: Long): String = {
    val minutes = (millis + 59999L) / 60000L
    if (minutes >= 60) s"${minutes / 60}h${"%02d".format(minutes % 60)}m" else s"${minutes}m"
  }
}

/** One request slot in the sliding window. `tokens` is the estimate until Voyage reports. */
final class PacerEntry(val time: Long, var tokens: Long)

/**
 * A sliding window over the last `windowMillis`: at most `tokensPerMinute` tokens and
 * `requestsPerMinute` requests start inside any window. `acquire` sleeps until the window has room.
 * The clock and the sleeper are injected, so a test never waits.
 */
final class RequestPacer(settings: PacingSettings, now: () => Long, sleep: Long => Unit) {
  private val live = mutable.ArrayDeque.empty[PacerEntry]
  private val all = mutable.ArrayBuffer.empty[PacerEntry]

  /** Every slot ever taken, with its final token count (the reported count once settled). */
  def history: Vector[PacerEntry] = all.toVector

  private def prune(t: Long): Unit =
    while (live.nonEmpty && live.head.time <= t - settings.windowMillis) {
      live.removeHead()
      ()
    }

  /** Milliseconds to wait before a request of `tokens` fits; 0 when it fits now. */
  def waitMillis(tokens: Long): Long = {
    val t = now()
    prune(t)
    var sum = live.map(_.tokens).sum
    var count = live.size
    var i = 0
    while (
      i < live.size && (sum + tokens > settings.tokensPerMinute || count + 1 > settings.requestsPerMinute)
    ) {
      sum -= live(i).tokens
      count -= 1
      i += 1
    }
    if (i == 0) 0L else math.max(1L, live(i - 1).time + settings.windowMillis - t)
  }

  def acquire(tokens: Long): PacerEntry = {
    if (tokens > settings.tokensPerMinute)
      throw new EmbedAbort(
        s"one request is estimated at $tokens tokens, over --voyage-tokens-per-minute " +
          settings.tokensPerMinute
      )
    var guardCount = 0
    var w = waitMillis(tokens)
    while (w > 0) {
      guardCount += 1
      if (guardCount > 100000) throw new EmbedAbort("the pacing clock does not advance")
      sleep(w)
      w = waitMillis(tokens)
    }
    val entry = new PacerEntry(now(), tokens)
    live += entry
    all += entry
    entry
  }

  /** Voyage reported the real count: it replaces the estimate. */
  def settle(entry: PacerEntry, reported: Long): Unit = entry.tokens = reported

  /** The request was refused with 429: its tokens are not counted again, its slot stays counted. */
  def rejected(entry: PacerEntry): Unit = entry.tokens = 0L
}

/** Counters of the pacing layer, for the progress lines and the final report. */
final class PacingStats {
  @volatile var rateLimitWaits = 0
  @volatile var waitedMillis = 0L
  @volatile var requests = 0
  @volatile var texts = 0L
  @volatile var estimatedTokensDone = 0L
}

/**
 * The Voyage transport behind the pacer. Every HTTP attempt takes a slot first. A 429 reply is a
 * WAIT, not an error: the wait is the reply's `retry-after` (plus one second, at most
 * `maxRetryAfterMillis`) or `defaultBackoffMillis`, then the SAME request is sent again. The 429
 * never reaches the embedder, so the adapter's own retry does not wait a second time and the error
 * counters never see it. After `maxRateLimitWaits` consecutive waits the next 429 aborts the run.
 */
final class PacedTransport(
    inner: HttpTransport,
    settings: PacingSettings,
    pacer: RequestPacer,
    now: () => Long,
    sleep: Long => Unit,
    deadlineMillis: Long,
    stats: PacingStats,
    onWait: (Int, Long) => Unit
) extends HttpTransport {

  private def estimate(body: String): Long =
    try {
      val inputs = ujson.read(body)("input").arr.toVector.map(_.str)
      inputs.map(EmbedBatching.tokensOf(_, settings.tokenFactor)).sum
    } catch {
      case NonFatal(_) =>
        math.ceil((body.length.toDouble / 4.0) * settings.tokenFactor).toLong
    }

  private def reportedTokens(body: String): Option[Long] =
    try ujson.read(body).obj.get("usage").flatMap(_.obj.get("total_tokens")).map(_.num.toLong)
    catch { case NonFatal(_) => None }

  def postJson(
      url: String,
      headers: Map[String, String],
      body: String,
      timeoutMillis: Long
  ): Either[TransportFailure, HttpReply] = {
    val tokens = estimate(body)
    var waits = 0
    var result: Option[Either[TransportFailure, HttpReply]] = None
    while (result.isEmpty) {
      val entry = pacer.acquire(tokens)
      inner.postJson(url, headers, body, timeoutMillis) match {
        case Right(reply) if reply.status == 429 =>
          pacer.rejected(entry)
          if (waits >= settings.maxRateLimitWaits)
            throw new EmbedAbort(
              s"Voyage answered HTTP 429 after ${settings.maxRateLimitWaits} consecutive waits " +
                "(--max-rate-limit-waits); stopped, rerun later to resume"
            )
          waits += 1
          val wait = reply.retryAfterSeconds
            .map(s => math.min(math.max(s, 0L) * 1000L, settings.maxRetryAfterMillis) + 1000L)
            .getOrElse(settings.defaultBackoffMillis)
          if (now() + wait > deadlineMillis)
            throw new EmbedStop(
              "stopped by time limit; rerun to resume (the wait for a rate limit would pass --max-run-minutes)"
            )
          stats.rateLimitWaits += 1
          stats.waitedMillis += wait
          onWait(waits, wait)
          sleep(wait)
        case Right(reply) =>
          if (reply.status / 100 == 2) reportedTokens(reply.body).foreach(pacer.settle(entry, _))
          waits = 0
          result = Some(Right(reply))
        case other =>
          waits = 0
          result = Some(other)
      }
    }
    result.get
  }
}

/** Progress lines on stderr: counts only, never a name, key, bucket or account. */
final class EmbedProgress(
    plannedRequests: Int,
    plannedTokens: Long,
    settings: PacingSettings,
    stats: PacingStats,
    now: () => Long,
    startMillis: Long,
    reportedTokens: () => Long,
    vectorsWritten: () => Long,
    emit: String => Unit
) {
  def line(): String = {
    val elapsed = math.max(0L, now() - startMillis)
    val remainingTokens = math.max(0L, plannedTokens - stats.estimatedTokensDone)
    val remainingRequests = math.max(0, plannedRequests - stats.requests)
    val byTokens = remainingTokens * settings.windowMillis / math.max(1L, settings.tokensPerMinute)
    val byRequests =
      remainingRequests.toLong * settings.windowMillis / math.max(1, settings.requestsPerMinute)
    val eta = math.max(byTokens, byRequests)
    s"progress: batch ${stats.requests} of $plannedRequests (planned), texts done=${stats.texts}, " +
      s"vectors written=${vectorsWritten()}, tokens reported=${reportedTokens()}, " +
      s"elapsed=${EmbedBatching.duration(elapsed)}, estimated remaining=${EmbedBatching.duration(eta)}"
  }

  def request(): Unit = emit(line())
  def waiting(n: Int, millis: Long): Unit =
    emit(
      s"progress: rate limited (HTTP 429), wait $n of ${settings.maxRateLimitWaits} allowed, " +
        s"${millis / 1000}s, batch ${stats.requests} of $plannedRequests (planned)"
    )
}

/**
 * Cuts each embed call into Voyage requests no larger than the per-minute token budget (with the
 * calibration factor) and `maxTexts` texts, sends them one after the other (the transport paces
 * them), and joins the vectors. It checks the wall-clock limit before it starts a call, so the run
 * stops BETWEEN batches. Vectors of a request that finished in a call that failed later are kept
 * and used by the next attempt of the same texts, so they are not paid for twice.
 */
final class PacedEmbeddingPort(
    inner: EmbeddingPort,
    settings: PacingSettings,
    maxTexts: Int,
    pacer: RequestPacer,
    now: () => Long,
    deadlineMillis: Long,
    stats: PacingStats,
    progress: EmbedProgress,
    afterRequest: () => Unit
) extends EmbeddingPort {

  def model: EmbeddingModelVersion = inner.model

  private val carried = mutable.Map.empty[String, Vector[Double]]

  def embed(texts: Vector[String]): Either[EmbeddingError, Vector[Vector[Double]]] =
    if (texts.isEmpty) inner.embed(texts)
    else {
      if (now() >= deadlineMillis)
        throw new EmbedStop("stopped by time limit; rerun to resume (--max-run-minutes reached)")
      val tokens = EmbedBatching.tokensOf(_: String, settings.tokenFactor)
      val groups = EmbedBatching.pack[String](texts, tokens, maxTexts, settings.requestTokenCap)
      val oversize = texts.exists(tokens(_) > settings.tokensPerMinute)
      if (oversize)
        Left(
          EmbeddingError.of(
            retryable = false,
            "a single text is estimated over --voyage-tokens-per-minute; refused"
          )
        )
      else {
        val firstWait = pacer.waitMillis(groups.head.map(tokens).sum)
        if (now() + firstWait >= deadlineMillis)
          throw new EmbedStop(
            "stopped by time limit; rerun to resume (the next request would pass --max-run-minutes)"
          )
        var failure: Option[EmbeddingError] = None
        val it = groups.iterator
        while (failure.isEmpty && it.hasNext) {
          val group = it.next()
          val missing = group.filterNot(carried.contains)
          if (missing.nonEmpty)
            inner.embed(missing) match {
              case Left(e) => failure = Some(e)
              case Right(vectors) =>
                missing.zip(vectors).foreach((t, v) => carried(t) = v)
                stats.requests += 1
                stats.texts += missing.size.toLong
                stats.estimatedTokensDone += missing.map(tokens).sum
                progress.request()
                afterRequest()
            }
        }
        failure match {
          case Some(e) => Left(e)
          case None =>
            val out = texts.map(carried)
            texts.foreach(t => carried -= t)
            Right(out)
        }
      }
    }
}
