package scholarchain.services

/**
 * The per-route timeout table (human decision 7). Every value is a ceiling in milliseconds on the
 * time a route waits before it answers `504 TIMED_OUT`. The synchronous query budget and the job
 * deadline are NOT here: they are configuration (`operations.synchronousDeadlineMs`,
 * `operations.jobDeadlineMs`, ScholarChainConfig version 3).
 *
 * A port call is synchronous and cannot be interrupted by the route: when a route times out, the
 * call it started finishes in the background and its result is dropped. Only the query workflow is
 * cancelled (interrupted) at its job deadline ([[scholarchain.services.app.QueryService]]).
 *
 * @param storeCallMillis
 *   one job or idempotency store step of `POST /v1/query` (before and after the workflow)
 */
final case class RouteTimeouts(
    storeCallMillis: Long,
    jobReadMillis: Long,
    evidenceMillis: Long,
    graphNodeMillis: Long,
    graphNeighborsMillis: Long,
    explainMillis: Long,
    readinessCheckMillis: Long,
    readinessMillis: Long
) {
  def errors: Vector[String] =
    productIterator.zip(productElementNames).toVector.collect {
      case (v: Long, n) if v <= 0L || v > 60000L => s"timeouts.$n must be in [1, 60000] ms"
    } ++
      (if (readinessCheckMillis <= readinessMillis) Vector.empty
       else Vector("timeouts.readinessCheckMillis must not exceed timeouts.readinessMillis"))
}

object RouteTimeouts {
  val default: RouteTimeouts = RouteTimeouts(
    storeCallMillis = 2000L,
    jobReadMillis = 2000L,
    evidenceMillis = 3000L,
    graphNodeMillis = 3000L,
    graphNeighborsMillis = 5000L,
    explainMillis = 3000L,
    readinessCheckMillis = 1000L,
    readinessMillis = 2500L
  )
}

/**
 * The circuit breaker of one downstream port (human decision 7): CLOSED until `failureThreshold`
 * consecutive failures, then OPEN (every call refused at once) for `openMillis`, then HALF_OPEN,
 * where at most `halfOpenTrials` calls are let through; a trial success closes it, a trial failure
 * opens it again.
 */
final case class BreakerSettings(failureThreshold: Int, openMillis: Long, halfOpenTrials: Int) {
  def errors: Vector[String] =
    (if (failureThreshold >= 1 && failureThreshold <= 100) Vector.empty
     else Vector("breaker.failureThreshold must be in [1, 100]")) ++
      (if (openMillis >= 1L && openMillis <= 600000L) Vector.empty
       else Vector("breaker.openMillis must be in [1, 600000]")) ++
      (if (halfOpenTrials >= 1 && halfOpenTrials <= 10) Vector.empty
       else Vector("breaker.halfOpenTrials must be in [1, 10]"))
}

object BreakerSettings {
  val default: BreakerSettings = BreakerSettings(5, 5000L, 1)
}

/**
 * Bounded retries, for idempotent reads only. A write is never retried by the services layer (every
 * store write is conditional, and the storage adapters are built with no retry of their own).
 */
final case class RetrySettings(maxReadAttempts: Int, backoffMillis: Long) {
  def errors: Vector[String] =
    (if (maxReadAttempts >= 1 && maxReadAttempts <= 3) Vector.empty
     else Vector("retry.maxReadAttempts must be in [1, 3]")) ++
      (if (backoffMillis >= 0L && backoffMillis <= 1000L) Vector.empty
       else Vector("retry.backoffMillis must be in [0, 1000]"))
}

object RetrySettings {
  val default: RetrySettings = RetrySettings(2, 25L)
}

/**
 * Policy of the REST services that is not deployment configuration: bounds, timeouts, breaker and
 * retry parameters, and the NAMES of the environment variables that hold the bearer tokens.
 *
 * The token VALUES are never here, never in a file and never logged:
 * [[scholarchain.services.http.BearerAuth]] reads them from the process environment by these names
 * at start-up. The names cannot start with `SCHOLARCHAIN_`, because the core configuration loader
 * refuses every unknown `SCHOLARCHAIN_*` variable. Configuration version 3 has no key for them, so
 * they are service constants here (an open item for domain-engineer, recorded in the step e
 * report).
 *
 * @param bindHost
 *   loopback only (`127.0.0.1`, `::1` or `localhost`): Phase 10 is local only
 * @param maxBodyBytes
 *   the largest request body; a larger one is `413`, a chunked one `411`
 * @param maxDepth
 *   neighbourhood depth bound; only depth 1 is answered (one reviewed template per hop, no
 *   traversal in the services module)
 * @param neighborScanLimit
 *   the row bound of the one neighbourhood read a page is cut from
 */
final case class ServiceSettings(
    bindHost: String,
    bindPort: Int,
    maxBodyBytes: Int,
    maxPathIdChars: Int,
    workflowThreads: Int,
    workflowQueue: Int,
    blockingThreads: Int,
    blockingQueue: Int,
    timeouts: RouteTimeouts,
    breaker: BreakerSettings,
    retry: RetrySettings,
    neighborPageDefault: Int,
    neighborPageMax: Int,
    neighborScanLimit: Int,
    maxDepth: Int,
    maxBundlesPerEvidence: Int,
    maxEvidenceTextChars: Int,
    queryTokenEnvName: String,
    readTokenEnvName: String
) {

  def errors: Vector[String] = {
    val envName = "[A-Z][A-Z0-9_]{2,63}".r
    (if (ServiceSettings.LoopbackHosts.contains(bindHost)) Vector.empty
     else Vector("bindHost must be a loopback address: the services bind to localhost only")) ++
      (if (bindPort >= 0 && bindPort <= 65535) Vector.empty
       else Vector("bindPort must be in [0, 65535]")) ++
      (if (maxBodyBytes >= 1024 && maxBodyBytes <= 1048576) Vector.empty
       else Vector("maxBodyBytes must be in [1024, 1048576]")) ++
      (if (maxPathIdChars >= 64 && maxPathIdChars <= 2048) Vector.empty
       else Vector("maxPathIdChars must be in [64, 2048]")) ++
      (if (workflowThreads >= 1 && workflowThreads <= 64) Vector.empty
       else Vector("workflowThreads must be in [1, 64]")) ++
      (if (workflowQueue >= 0 && workflowQueue <= 1024) Vector.empty
       else Vector("workflowQueue must be in [0, 1024]")) ++
      (if (blockingThreads >= 2 && blockingThreads <= 256) Vector.empty
       else Vector("blockingThreads must be in [2, 256]")) ++
      (if (blockingQueue >= 0 && blockingQueue <= 4096) Vector.empty
       else Vector("blockingQueue must be in [0, 4096]")) ++
      timeouts.errors ++ breaker.errors ++ retry.errors ++
      (if (
         neighborPageDefault >= 1 && neighborPageDefault <= neighborPageMax &&
         neighborPageMax <= neighborScanLimit && neighborScanLimit <= 10000
       ) Vector.empty
       else
         Vector(
           "neighbour bounds must satisfy 1 <= pageDefault <= pageMax <= scanLimit <= 10000"
         )) ++
      (if (maxDepth == 1) Vector.empty
       else Vector("maxDepth must be 1: depth > 1 needs a reviewed traversal template")) ++
      (if (maxBundlesPerEvidence >= 1 && maxBundlesPerEvidence <= 100) Vector.empty
       else Vector("maxBundlesPerEvidence must be in [1, 100]")) ++
      (if (maxEvidenceTextChars >= 100 && maxEvidenceTextChars <= 20000) Vector.empty
       else Vector("maxEvidenceTextChars must be in [100, 20000]")) ++
      Vector(queryTokenEnvName -> "queryTokenEnvName", readTokenEnvName -> "readTokenEnvName")
        .flatMap { (v, k) =>
          if (v == null || !envName.matches(v)) Vector(s"$k must be an UPPER_SNAKE_CASE name")
          else if (v.startsWith("SCHOLARCHAIN_"))
            Vector(s"$k must not start with SCHOLARCHAIN_ (the configuration loader owns it)")
          else Vector.empty
        } ++
      (if (queryTokenEnvName != readTokenEnvName) Vector.empty
       else Vector("the query and read token variables must differ"))
  }

  def validated: Either[String, ServiceSettings] =
    if (errors.isEmpty) Right(this) else Left(errors.mkString("; "))
}

object ServiceSettings {
  val LoopbackHosts: Set[String] = Set("127.0.0.1", "::1", "localhost")

  /** Names of the environment variables that hold the two bearer tokens (names only, no value). */
  val QueryTokenEnv = "SC_API_QUERY_TOKEN"
  val ReadTokenEnv = "SC_API_READ_TOKEN"

  val default: ServiceSettings = ServiceSettings(
    bindHost = "127.0.0.1",
    bindPort = 8080,
    maxBodyBytes = 16384,
    maxPathIdChars = 512,
    workflowThreads = 4,
    workflowQueue = 16,
    blockingThreads = 16,
    blockingQueue = 64,
    timeouts = RouteTimeouts.default,
    breaker = BreakerSettings.default,
    retry = RetrySettings.default,
    neighborPageDefault = 20,
    neighborPageMax = 50,
    neighborScanLimit = 1000,
    maxDepth = 1,
    maxBundlesPerEvidence = 10,
    maxEvidenceTextChars = 4000,
    queryTokenEnvName = QueryTokenEnv,
    readTokenEnvName = ReadTokenEnv
  )
}
