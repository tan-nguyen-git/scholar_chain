package scholarchain.core.ports

import scholarchain.core.json.{Codecs, WireEnum}
import scholarchain.core.model.SafeText
import scholarchain.core.validation.{ErrorCode, Validator}
import scholarchain.core.validation.Rules.*
import upickle.default.ReadWriter

// The ports of the ScholarChain storage layer. The storage module implements them; the rag and
// services modules reach a store only through them (CLAUDE.md). Three rules hold for every port in
// this package:
//
//   1. SYNCHRONOUS AND EXPLICIT. Every operation blocks and returns `StorageResult[A]`, that is
//      `Either[StorageError, A]`. No Future, no effect type, no new dependency: core has uPickle
//      and Typesafe Config and nothing else. A caller that wants concurrency composes the ports
//      itself; a caller that wants retries reads `StorageError.retryable`.
//   2. LOGICAL NAMES ONLY. A port names a bucket, graph, table or index by the logical name that
//      configuration carries. An endpoint, ARN, account identifier, region or access credential
//      never appears in a port signature, in an error, or in a scaladoc example. Wiring an adapter
//      to a real service is the adapter's business, not the contract's.
//   3. NO DESTRUCTIVE OPERATION. No port offers delete, truncate, drop or overwrite. A load adds
//      or leaves alone; data destruction needs human approval (docs/agents.md section 7).

/** Result of a storage operation: the value, or the one error that stopped it. */
type StorageResult[A] = Either[StorageError, A]

/** The classes of storage failure a caller must distinguish. */
enum StorageErrorKind(val wire: String, val retryable: Boolean, val description: String)
    extends WireEnum {
  case NotFound
      extends StorageErrorKind("NOT_FOUND", false, "The named element or resource does not exist")
  case ConditionFailed
      extends StorageErrorKind(
        "CONDITION_FAILED",
        false,
        "A conditional write found the element present, or at another revision"
      )
  case Transient
      extends StorageErrorKind(
        "TRANSIENT",
        true,
        "A temporary failure: the same call may succeed later"
      )
  case InvalidRequest
      extends StorageErrorKind(
        "INVALID_REQUEST",
        false,
        "The request violates a contract; retrying it cannot help"
      )
  case LimitExceeded
      extends StorageErrorKind(
        "LIMIT_EXCEEDED",
        true,
        "A service or contract limit refused the call; retry after backing off or in smaller parts"
      )
  case Underlying
      extends StorageErrorKind(
        "UNDERLYING_FAILURE",
        false,
        "The store failed for a reason the adapter could not classify"
      )
}

object StorageErrorKind {
  given ReadWriter[StorageErrorKind] = Codecs.wireEnum("StorageErrorKind", values)
}

/**
 * One storage failure. It names the LOGICAL resource it concerns and carries an operator-facing
 * detail that holds no endpoint, ARN, host, user information or access material: the factory
 * methods sanitize the detail they are given ([[SafeText]]), and the validator refuses an error
 * whose detail was built any other way.
 *
 * This is a sealed hierarchy, so a caller's match is exhaustive. It carries no `ReadWriter`: the
 * project's wire convention writes no class tag for a sealed hierarchy
 * ([[scholarchain.core.json.Json]]), and a failure is not a stored record. A failure that must be
 * reported is recorded as a [[scholarchain.core.model.LoadRejection]].
 */
sealed trait StorageError {
  def resource: String
  def detail: String
  def kind: StorageErrorKind
  final def retryable: Boolean = kind.retryable
  final def render: String = s"[${kind.wire}] $resource: $detail"
}

object StorageError {

  /** The element or the resource does not exist. */
  final case class NotFound(resource: String, detail: String) extends StorageError {
    val kind: StorageErrorKind = StorageErrorKind.NotFound
  }

  /** A conditional write was refused: the element exists, or it is at another revision. */
  final case class ConditionFailed(resource: String, detail: String) extends StorageError {
    val kind: StorageErrorKind = StorageErrorKind.ConditionFailed
  }

  /** A temporary failure; the same call may succeed later. */
  final case class Transient(resource: String, detail: String) extends StorageError {
    val kind: StorageErrorKind = StorageErrorKind.Transient
  }

  /** The request breaks a contract; a retry cannot help. */
  final case class InvalidRequest(resource: String, detail: String) extends StorageError {
    val kind: StorageErrorKind = StorageErrorKind.InvalidRequest
  }

  /** A service or contract limit refused the call. */
  final case class LimitExceeded(resource: String, detail: String) extends StorageError {
    val kind: StorageErrorKind = StorageErrorKind.LimitExceeded
  }

  /**
   * The store failed for an unclassified reason.
   *
   * @param failureClass
   *   the simple class name of the underlying failure, for example `IOException`; never a message
   *   from a client library, which may carry an endpoint
   */
  final case class Underlying(resource: String, detail: String, failureClass: String)
      extends StorageError {
    val kind: StorageErrorKind = StorageErrorKind.Underlying
  }

  def notFound(resource: String, detail: String): StorageError =
    NotFound(resource, SafeText.sanitize(detail))

  def conditionFailed(resource: String, detail: String): StorageError =
    ConditionFailed(resource, SafeText.sanitize(detail))

  def transient(resource: String, detail: String): StorageError =
    Transient(resource, SafeText.sanitize(detail))

  def invalidRequest(resource: String, detail: String): StorageError =
    InvalidRequest(resource, SafeText.sanitize(detail))

  def limitExceeded(resource: String, detail: String): StorageError =
    LimitExceeded(resource, SafeText.sanitize(detail))

  /** Wraps an unclassified failure, keeping only its class name and a sanitized detail. */
  def underlying(resource: String, detail: String, failureClass: String): StorageError =
    Underlying(resource, SafeText.sanitize(detail), SafeText.sanitize(failureClass))

  given Validator[StorageError] = Validator.instance { e =>
    nonBlank(e.resource, "resource") ++
      check(
        e.resource == null || SafeText.isSafe(e.resource),
        "resource",
        ErrorCode.Invariant,
        "must be a logical resource name, never an endpoint, ARN or URL"
      ) ++
      SafeText.safeMessage(e.detail, "detail") ++
      (e match {
        case u: Underlying => SafeText.safeMessage(u.failureClass, "failureClass")
        case _ => ok
      })
  }
}
