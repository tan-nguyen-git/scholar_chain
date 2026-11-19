package scholarchain.storage

import scala.util.control.NonFatal

import scholarchain.core.model.{Provenance, SafeText}
import scholarchain.core.ports.{StorageError, StorageResult}

// Shared machinery of every ScholarChain storage adapter (stage S07, owner: storage-engineer).
//
// Three rules hold in this file and in every adapter built on it:
//   1. NO ENDPOINT, ARN, ACCOUNT OR CREDENTIAL ever reaches a value, a message or a log line. The
//      only names an adapter carries are the LOGICAL names configuration gives it, and every
//      operator-facing detail passes through SafeText before it becomes a StorageError.
//   2. NO DESTRUCTIVE OPERATION. Nothing here deletes, truncates, drops or overwrites. A load adds
//      or leaves alone (docs/agents.md section 7).
//   3. RETRIES ONLY WHERE THE CONTRACT ALLOWS. A retry happens exactly when
//      StorageErrorKind.retryable is true, and every retried call is the same idempotent request,
//      so a retried batch cannot double-write.

/**
 * How many times an adapter repeats a retryable call, and how long it waits in between.
 *
 * The wait is exponential with full jitter: attempt `n` (1-based) waits a random duration in
 * `[0, min(maxBackoffMillis, baseBackoffMillis * 2^(n-1))]`. Full jitter is used rather than a
 * fixed backoff because every adapter here writes in batches, so many callers back off together.
 *
 * @param maxAttempts
 *   total attempts, including the first; 1 disables retrying
 */
final case class RetryPolicy(maxAttempts: Int, baseBackoffMillis: Long, maxBackoffMillis: Long) {
  require(maxAttempts >= 1, "maxAttempts must be >= 1")
  require(baseBackoffMillis >= 0L, "baseBackoffMillis must be >= 0")
  require(maxBackoffMillis >= baseBackoffMillis, "maxBackoffMillis must be >= baseBackoffMillis")

  /**
   * The cap on the wait before attempt `attempt` (1-based); the actual wait is jittered below it.
   */
  def backoffCeilingMillis(attempt: Int): Long =
    if (attempt <= 1) 0L
    else {
      val shift = math.min(attempt - 2, 30)
      val grown =
        try baseBackoffMillis * (1L << shift)
        catch { case _: ArithmeticException => maxBackoffMillis }
      math.min(maxBackoffMillis, math.max(0L, grown))
    }
}

object RetryPolicy {

  /**
   * The policy every adapter uses unless a caller supplies another: four attempts, 50 ms base, 2 s
   * cap. The numbers are deliberately small: these adapters are synchronous and a loader reports a
   * failure rather than blocking a run for minutes.
   */
  val default: RetryPolicy = RetryPolicy(4, 50L, 2000L)

  /** No retrying. Used by tests that assert the first failure is returned unchanged. */
  val none: RetryPolicy = RetryPolicy(1, 0L, 0L)
}

/** What one retried operation did, so a report can state attempts and waits as observed. */
final case class RetryOutcome[A](result: StorageResult[A], attempts: Int, retryableFailures: Int)

/**
 * Repeats a retryable storage call. A non-retryable failure and a success both return at once; only
 * `StorageError.retryable` is repeated, and only up to `policy.maxAttempts`.
 *
 * `sleep` and `jitter` are injected so a test observes the backoff without waiting for it.
 */
final class Retry(
    policy: RetryPolicy,
    sleep: Long => Unit = millis => if (millis > 0L) Thread.sleep(millis),
    jitter: Long => Long = ceiling =>
      if (ceiling <= 0L) 0L else java.util.concurrent.ThreadLocalRandom.current().nextLong(ceiling)
) {

  /** Runs `operation`, repeating it while it fails retryably and attempts remain. */
  def apply[A](operation: => StorageResult[A]): StorageResult[A] = detailed(operation).result

  /** As [[apply]], and also reports how many attempts were made. */
  def detailed[A](operation: => StorageResult[A]): RetryOutcome[A] = {
    var attempt = 1
    var retryable = 0
    var last: StorageResult[A] = operation
    while (last.left.exists(_.retryable) && attempt < policy.maxAttempts) {
      retryable += 1
      attempt += 1
      sleep(jitter(policy.backoffCeilingMillis(attempt)))
      last = operation
    }
    RetryOutcome(last, attempt, retryable)
  }
}

/**
 * Turns a client-library failure into a [[StorageError]] without letting an endpoint, ARN, host or
 * credential escape.
 *
 * A service exception message may hold a request URL or an ARN, so the adapters never pass one
 * through: the detail is built from the failure's CLASS NAME and the adapter's own operation name,
 * and is sanitized again by the [[StorageError]] factories. The classification is by the SDK's own
 * error metadata, so no string matching on a message decides whether a call is retried.
 */
object AwsFailures {

  /** HTTP statuses that mean "try again": throttling, timeout and server-side failure. */
  private val RetryableStatuses: Set[Int] = Set(408, 429, 500, 502, 503, 504)

  /** Error codes the services use for a conditional refusal. */
  private val ConditionCodes: Set[String] =
    Set("ConditionalCheckFailedException", "ConflictException", "PreconditionFailed")

  private val NotFoundCodes: Set[String] = Set(
    "NoSuchKey",
    "NoSuchBucket",
    "NotFound",
    "NotFoundException",
    "ResourceNotFoundException"
  )

  private val LimitCodes: Set[String] = Set(
    "ProvisionedThroughputExceededException",
    "RequestLimitExceeded",
    "ThrottlingException",
    "TooManyRequestsException",
    "SlowDown",
    "ServiceQuotaExceededException",
    "LimitExceededException"
  )

  private val TransientCodes: Set[String] = Set(
    "InternalServerException",
    "InternalError",
    "InternalFailure",
    "ServiceUnavailable",
    "ServiceUnavailableException",
    "RequestTimeout",
    "RequestTimeoutException",
    "RequestTimeoutException"
  )

  /**
   * The words [[classify]] puts in the detail of a 403 or AccessDenied failure, with its hint. This
   * is the ONE constant shared by the producer ([[classify]]) and the consumer
   * ([[isAccessDenied]]), so editing it changes both. StorageError is a core contract with no kind
   * for a permission failure, so the match stays on the detail; StorageSupportSpec feeds real
   * classify output to [[isAccessDenied]] to keep the two tied.
   */
  val AccessDeniedMarker: String = "access was denied (HTTP 403)"

  /**
   * True for a failure that [[classify]] marked as access denied. Such a failure is the same for
   * every item of a run (a missing permission, not a bad item), so a caller aborts on it instead of
   * counting one item error per item.
   */
  def isAccessDenied(e: StorageError): Boolean =
    e != null && e.detail != null && e.detail.contains(AccessDeniedMarker)

  /** The simple class name of a failure, which is safe to report; never its message. */
  def failureClass(t: Throwable): String =
    if (t == null) "UnknownFailure"
    else {
      val n = t.getClass.getSimpleName
      if (n == null || n.isEmpty) t.getClass.getName.split('.').last else n
    }

  /**
   * The error code the SDK reported, when the failure carries AWS error metadata. Reflection is
   * used so this file compiles against the service clients without naming one of them.
   */
  private def errorCode(t: Throwable): Option[String] =
    try {
      val m = t.getClass.getMethod("awsErrorDetails")
      Option(m.invoke(t)).flatMap { details =>
        Option(details.getClass.getMethod("errorCode").invoke(details)).map(_.toString)
      }
    } catch { case NonFatal(_) => None }

  private def statusCode(t: Throwable): Option[Int] =
    try Option(t.getClass.getMethod("statusCode").invoke(t)).map(_.toString.toInt)
    catch { case NonFatal(_) => None }

  private def sdkRetryable(t: Throwable): Boolean =
    try Option(t.getClass.getMethod("retryable").invoke(t)).exists(_.toString == "true")
    catch { case NonFatal(_) => false }

  /**
   * Classifies one failure of `operation` on the LOGICAL resource `resource`.
   *
   * The order matters: a conditional refusal and a missing element are never retried, a throttle
   * and a server failure always are, and everything else is reported as unclassified rather than
   * guessed at.
   */
  def classify(resource: String, operation: String, t: Throwable): StorageError = {
    val cls = failureClass(t)
    val code = errorCode(t)
    val status = statusCode(t)
    val denied = status.contains(403) || code.exists(c => c.startsWith("AccessDenied"))
    val detail = s"$operation failed with $cls" + code.fold("")(c => s" ($c)") +
      (if (denied)
         s"; $AccessDeniedMarker: check the permissions of the calling role on this " +
           "resource. S3 also answers 403 instead of 404 for a missing key when the role lacks " +
           "s3:ListBucket on the curated bucket, so check s3:ListBucket there first"
       else "")
    // A class name is matched with and without its `Exception` suffix, because a service model
    // names the same condition `NoSuchKey` in its error code and `NoSuchKeyException` in its class.
    def is(set: Set[String]): Boolean =
      code.exists(set.contains) || set.contains(cls) || set.contains(cls.stripSuffix("Exception"))
    if (is(ConditionCodes)) StorageError.conditionFailed(resource, detail)
    else if (is(NotFoundCodes)) StorageError.notFound(resource, detail)
    else if (is(LimitCodes) || status.contains(429)) StorageError.limitExceeded(resource, detail)
    else if (is(TransientCodes) || status.exists(RetryableStatuses.contains) || sdkRetryable(t))
      StorageError.transient(resource, detail)
    else if (status.exists(s => s >= 400 && s < 500))
      StorageError.invalidRequest(resource, detail)
    else StorageError.underlying(resource, detail, cls)
  }

  /** Runs `body`, turning any non-fatal failure into a classified [[StorageError]]. */
  def guard[A](resource: String, operation: String)(body: => A): StorageResult[A] =
    try Right(body)
    catch { case NonFatal(e) => Left(classify(resource, operation, e)) }
}

/**
 * The one check every adapter applies to the LOGICAL resource name it is constructed with (a graph,
 * table or vector-bucket name), because that name becomes [[StorageError.resource]] and core's
 * contract says a resource is a logical name, never an endpoint, ARN or URL.
 *
 * A name is accepted when it:
 *   - matches `[A-Za-z0-9][A-Za-z0-9._-]{0,254}`, the union of the logical-name, bucket and table
 *     grammars core's configuration already enforces (so no `:`, `/`, `@` or whitespace, which
 *     every ARN, URL, user-information form and host-with-port needs);
 *   - passes [[SafeText.isSafe]];
 *   - names no AWS service host (`amazonaws` anywhere, or a `.aws` suffix such as `api.aws`);
 *   - holds no account-shaped token: twelve digits standing alone between separators.
 *
 * A refused name throws [[IllegalArgumentException]] at construction, so a misconfigured adapter
 * never runs. The message names WHAT was refused and never repeats the rejected value, because that
 * value is exactly the endpoint or ARN that must not reach a message or a log line.
 */
object LogicalResourceName {

  private val Grammar = "[A-Za-z0-9][A-Za-z0-9._-]{0,254}".r
  private val AwsHost = "(?i)(amazonaws|\\.aws$)".r
  private val AccountToken = "(^|[._-])[0-9]{12}($|[._-])".r

  /** True when `name` is a logical resource name under the rules above. */
  def isLogical(name: String): Boolean =
    name != null &&
      Grammar.matches(name) &&
      SafeText.isSafe(name) &&
      AwsHost.findFirstIn(name).isEmpty &&
      AccountToken.findFirstIn(name).isEmpty

  /**
   * Returns `name` when it is logical; otherwise throws [[IllegalArgumentException]] naming only
   * `what` (for example "graphName"), never the value.
   */
  def require(name: String, what: String): String =
    if (isLogical(name)) name
    else
      throw new IllegalArgumentException(
        s"$what must be a logical resource name (letters, digits, '.', '_' or '-'), never an " +
          "endpoint, ARN, URL or account identifier; the configured value was refused and is " +
          "not repeated here"
      )
}

/**
 * How deep the provenance of a loaded element reaches.
 *
 * This exists because Phase 6 aggregate rows carry the SNAPSHOT-LEVEL source reference
 * `j09-export:<hadoop run id>`, which is NOT a resolvable source record: no store holds a record
 * under it (Phase 6 human decision 2, carried into Phase 7). An adapter therefore records the depth
 * next to the element and never writes a snapshot-level value into a field that means "source
 * record", so no reader can mistake one for the other.
 */
enum ProvenanceDepth(val wire: String, val description: String) {
  case Record
      extends ProvenanceDepth(
        "RECORD",
        "Every source reference names a record that the source dataset holds"
      )
  case Snapshot
      extends ProvenanceDepth(
        "SNAPSHOT",
        "At least one source reference is a dataset-snapshot export, not a resolvable record; " +
          "the chain runs through provenance.pipelineRunId and the run manifest"
      )
}

object ProvenanceDepth {

  /** The prefix Phase 6 uses for a snapshot-level export reference. */
  val SnapshotPrefix = "j09-export:"

  /** True for a source record identifier that is a snapshot export rather than a record. */
  def isSnapshotReference(recordId: String): Boolean =
    recordId != null && recordId.startsWith(SnapshotPrefix)

  /** SNAPSHOT when any source reference is a snapshot export, RECORD otherwise. */
  def of(provenance: Provenance): ProvenanceDepth =
    if (provenance == null) Snapshot
    else if (
      Option(provenance.sources)
        .getOrElse(Vector.empty)
        .exists(s => s != null && isSnapshotReference(s.recordId))
    ) Snapshot
    else Record

  /**
   * The source record identifiers that may be presented as resolvable records: the snapshot-level
   * ones are excluded, so an adapter cannot store one under a "source record" name.
   */
  def resolvableSourceRecordIds(provenance: Provenance): Vector[String] =
    if (provenance == null) Vector.empty
    else
      Option(provenance.sources)
        .getOrElse(Vector.empty)
        .filter(s => s != null && !isSnapshotReference(s.recordId))
        .map(_.recordId)
}

/** Composite key values, used wherever two identity fields share one stored key attribute. */
object CompositeKey {

  /** The separator between the parts of a composite key value. */
  val Separator = "#"

  /**
   * Joins key parts with [[Separator]]. A part that is blank or that already contains the separator
   * is refused, because the join would not be reversible and two items could then share one key.
   */
  def join(resource: String, parts: Seq[String]): StorageResult[String] =
    if (parts == null || parts.isEmpty)
      Left(StorageError.invalidRequest(resource, "a key needs at least one part"))
    else
      parts.zipWithIndex.collectFirst {
        case (p, i) if p == null || p.trim.isEmpty =>
          StorageError.invalidRequest(resource, s"key part $i is blank")
        case (p, i) if p.contains(Separator) =>
          StorageError.invalidRequest(
            resource,
            s"key part $i holds the reserved separator '$Separator': " +
              SafeText.sanitize(p.take(64))
          )
      } match {
        case Some(error) => Left(error)
        case None => Right(parts.mkString(Separator))
      }
}

/** A clock an adapter and a loader read, so a report's timestamps are deterministic in a test. */
trait StorageClock {
  def nowUtc(): java.time.Instant

  /** The UTC instant in the `...Z` form every core record uses. */
  final def nowUtcText(): String =
    nowUtc().truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString
}

object StorageClock {
  val system: StorageClock = () => java.time.Instant.now()

  /** A clock that returns a fixed instant, then advances by `stepSeconds` on every read. */
  def stepping(start: java.time.Instant, stepSeconds: Long): StorageClock = {
    val reads = new java.util.concurrent.atomic.AtomicLong(0L)
    () => start.plusSeconds(stepSeconds * reads.getAndIncrement())
  }
}
