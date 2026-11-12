package scholarchain.services.app

import java.time.Instant
import java.util.Locale
import java.util.concurrent.FutureTask

import scala.concurrent.{Future, Promise}
import scala.util.{Failure, Success, Try}

import org.slf4j.LoggerFactory
import scholarchain.core.config.OperationsConfig
import scholarchain.core.ids.{RunIds, StableIds}
import scholarchain.core.model.*
import scholarchain.core.ports.*
import scholarchain.core.validation.Validation
import scholarchain.rag.runtime.{
  CollaborationWorkflow,
  RuntimeClock,
  RuntimeConfig,
  RuntimeProvenance,
  WorkflowResult
}
import scholarchain.services.ServiceSettings
import scholarchain.services.api.*
import scholarchain.services.http.Principal
import scholarchain.services.resilience.{CallScope, DownstreamTracker}

/** What `POST /v1/query` and the result route answer. */
enum Submission {

  /** A SUCCEEDED job: `200` with its result. */
  case Done(response: QueryResponse, replayed: Boolean)

  /** A job that has not finished: `202` with its reference. */
  case Pending(accepted: AcceptedResponse, replayed: Boolean)

  /** A FAILED job (or an overdue one): the mapped error. */
  case Failed(error: ApiError, replayed: Boolean)
}

/** The job, answer and candidates one workflow task recorded. */
final case class Recorded(
    job: QueryJob,
    answer: Option[AnswerResponse],
    resolutions: Vector[ResearcherResolution]
)

/**
 * The application logic of the Query and Jobs APIs (the routes only validate, authenticate and
 * map). It owns the job lifecycle and the idempotency semantics of core (human decisions 3 and 5):
 *
 *   1. A request's key hash (operation SUBMIT_QUERY, the caller's principal label, the client's
 *      key) and the fingerprint of the normalized request (`QueryRequest.fingerprintSource`: the
 *      question, the effective mode, empty constraints) are looked up in the idempotency store and
 *      decided by core (`IdempotencyRecord.decide`): a replay returns the stored job, a mismatch or
 *      a spent key is `409`, a new key creates a query ID, a job (ACCEPTED, put-if-absent) and the
 *      idempotency record (put-if-absent). A lost race is decided again from the winner's record,
 *      and the loser never starts a workflow.
 *   2. The workflow runs on the bounded workflow pool. The job moves to RUNNING, then to SUCCEEDED
 *      (any recorded outcome but FAILED) or FAILED with a core error code, by revisioned writes.
 *   3. A synchronous request waits up to `operations.synchronousDeadlineMs`; after that it gets
 *      `202` and the job keeps running. At `operations.jobDeadlineMs` a job that has not finished
 *      is written FAILED with TIMED_OUT and its workflow thread is interrupted; a result that
 *      arrives later is not recorded. A reader treats an overdue job as timed out.
 *
 * The workflow itself (planning, retrieval, evidence, verification, audit) is rag's
 * [[CollaborationWorkflow]]; nothing here selects evidence or builds a graph query.
 */
final class QueryService(
    runtime: RuntimeConfig,
    operations: OperationsConfig,
    jobs: QueryJobStore,
    idempotency: IdempotencyStore,
    results: ResultStore,
    workflow: CollaborationWorkflow,
    localModel: Boolean,
    exec: Execution,
    clock: RuntimeClock,
    settings: ServiceSettings
) {
  import QueryService.*

  private val log = LoggerFactory.getLogger(classOf[QueryService])

  private def now: Instant = Instant.ofEpochMilli(clock.nowMillis())

  // ---- idempotency key ----------------------------------------------------------------------

  /**
   * The client's `Idempotency-Key`: required, a UUID (the core grammar `RawIdempotencyKey` admits
   * it; human decision 13 requires UUID-like keys because the key hash is unsalted). The value is
   * lower-cased and never echoed, logged or stored.
   */
  def validKey(values: Seq[String]): Either[ApiError, String] = values match {
    case Seq() =>
      Left(ApiError(ApiErrorCode.MissingIdempotencyKey, "the Idempotency-Key header is required"))
    case Seq(v) if Uuid.matches(v) && StableIds.RawIdempotencyKey.matches(v) =>
      Right(v.toLowerCase(Locale.ROOT))
    case _ =>
      Left(
        ApiError(
          ApiErrorCode.InvalidIdempotencyKey,
          "send exactly one Idempotency-Key header holding a UUID (8-4-4-4-12 hex digits)"
        )
      )
  }

  // ---- submit -------------------------------------------------------------------------------

  /**
   * What admission did. `Started`: the job, its idempotency record AND its workflow task were all
   * created inside the one admission step (review finding M4), so a key never names a job that
   * nobody runs, even when the route gave up waiting for admission.
   */
  private enum Admission {
    case Started(job: QueryJob, done: Future[Recorded])
    case Replay(jobId: String)
  }

  private def provenance(queryId: String, transformation: String): Either[ApiError, Provenance] =
    RuntimeProvenance
      .runtime(runtime, queryId, Vector.empty, transformation, ServiceVersion)
      .left
      .map(_ => internal)

  private def admit(
      principal: Principal,
      rawKey: String,
      request: QueryRequest
  ): Either[ApiError, Admission] = {
    val op = IdempotentOperation.SubmitQuery
    val fingerprint = IdempotencyRecord.fingerprintOf(request.fingerprintSource)
    for {
      keyHash <- StableIds
        .idempotencyKeyHash(op.wire, principal.label, rawKey)
        .left
        .map(_ =>
          ApiError(ApiErrorCode.InvalidIdempotencyKey, "the Idempotency-Key is not acceptable")
        )
      stored <- idempotency.byKeyHash(keyHash).left.map(storeError)
      t = now
      decision <- IdempotencyRecord
        .decide(stored, keyHash, op, fingerprint, t.getEpochSecond)
        .left
        .map(_ => internal)
      admission <- decision match {
        case IdempotencyDecision.Replay(r) => Right(Admission.Replay(r.jobId))
        case IdempotencyDecision.Mismatch(_) => Left(conflict)
        case IdempotencyDecision.Expired(_) => Left(expired)
        case IdempotencyDecision.New => create(keyHash, fingerprint, t, request.question)
      }
    } yield admission
  }

  private def create(
      keyHash: String,
      fingerprint: String,
      t: Instant,
      question: String
  ): Either[ApiError, Admission] = {
    val queryId = RunIds.newQueryId()
    val jobId = RunIds.newJobId()
    val created = t.toString
    val deadline = t.plusMillis(operations.jobDeadlineMs.toLong).toString
    for {
      jobProv <- provenance(queryId, JobTransformation)
      job <- QueryJob
        .accepted(
          jobId,
          queryId,
          created,
          deadline,
          Some(t.getEpochSecond + operations.queryJobTtlSeconds.toLong),
          jobProv
        )
        .left
        .map(_ => internal)
      written <- jobs.write(job, WriteCondition.IfAbsent).left.map(storeError)
      // UNCHANGED: this very item is stored (an ambiguous, retried put), review finding L2.
      _ <-
        if (written.outcome == IdempotencyOutcome.Conflict) Left(internal) else Right(())
      keyProv <- provenance(queryId, IdempotencyTransformation)
      record <- Validation
        .validate(
          IdempotencyRecord(
            IdempotencyRecord.family.current,
            keyHash,
            IdempotentOperation.SubmitQuery,
            fingerprint,
            queryId,
            jobId,
            created,
            t.getEpochSecond + operations.idempotencyTtlSeconds.toLong,
            keyProv
          )
        )
        .left
        .map(_ => internal)
      claimed <- idempotency.write(record, WriteCondition.IfAbsent).left.map { e =>
        // The job just written is never referenced; it is failed so it is not left ACCEPTED.
        fail(job, QueryJobErrorCode.DownstreamUnavailable, "The idempotency record was not written")
        storeError(e)
      }
      admission <- claimed.outcome match {
        case IdempotencyOutcome.Inserted | IdempotencyOutcome.Unchanged =>
          // The key now names this job: start it in this same step (M4).
          start(job, question).map(done => Admission.Started(job, done))
        case IdempotencyOutcome.Conflict =>
          // Another request holds the key: decide again from its record; never start this job.
          fail(job, QueryJobErrorCode.InternalError, "Superseded by a concurrent request")
          idempotency.byKeyHash(keyHash).left.map(storeError).flatMap { winner =>
            IdempotencyRecord
              .decide(
                winner,
                keyHash,
                IdempotentOperation.SubmitQuery,
                fingerprint,
                t.getEpochSecond
              )
              .left
              .map(_ => internal)
              .flatMap {
                case IdempotencyDecision.Replay(r) => Right(Admission.Replay(r.jobId))
                case IdempotencyDecision.Mismatch(_) => Left(conflict)
                case IdempotencyDecision.Expired(_) => Left(expired)
                case IdempotencyDecision.New => Left(internal)
              }
          }
      }
    } yield admission
  }

  /**
   * Submits a validated query for an authenticated caller. AUTO waits up to the synchronous budget;
   * ASYNC returns the job reference at once.
   */
  def submit(
      principal: Principal,
      rawKey: String,
      request: QueryRequest
  ): Future[Either[ApiError, Submission]] = {
    given scala.concurrent.ExecutionContext = exec.callbacks
    exec
      .within(settings.timeouts.storeCallMillis, "admitting the query")(
        admit(principal, rawKey, request)
      )
      .flatMap {
        case Left(e) => Future.successful(Left(e))
        case Right(Admission.Replay(jobId)) =>
          exec.within(settings.timeouts.storeCallMillis, "reading the replayed job")(
            readJob(jobId).flatMap(j => present(j, replayed = true))
          )
        case Right(Admission.Started(job, done)) =>
          val pending: Either[ApiError, Submission] =
            Right(Submission.Pending(accepted(job), replayed = false))
          if (request.mode == SubmitMode.Async) Future.successful(pending)
          else
            Future.firstCompletedOf(
              Seq(
                done.map(presentRecorded),
                exec.after(operations.synchronousDeadlineMs.toLong)(pending)
              )
            )
      }
  }

  private def accepted(job: QueryJob): AcceptedResponse =
    AcceptedResponse(
      job.queryId,
      job.jobId,
      job.state.wire,
      PollAfterMillis,
      Links.of(job.queryId, job.jobId)
    )

  // ---- the workflow task --------------------------------------------------------------------

  private def start(job: QueryJob, question: String): Either[ApiError, Future[Recorded]] = {
    val done = Promise[Recorded]()
    // The workflow's downstream calls not answered by the deadline count as breaker failures (M2).
    val scope = new CallScope
    val task = new FutureTask[Unit](() => {
      done.complete(Try(CallScope.within(scope)(runAndRecord(job, question))))
      ()
    })
    exec.submitWorkflow(task) match {
      case Left(busy) =>
        fail(job, QueryJobErrorCode.DownstreamUnavailable, "The query workers were busy")
        Left(busy)
      case Right(()) =>
        exec.schedule(operations.jobDeadlineMs.toLong) {
          if (!done.isCompleted) {
            scope.abandon()
            val _ = task.cancel(true)
            timeOut(job.jobId).foreach(j => done.trySuccess(Recorded(j, None, Vector.empty)))
          }
        }
        Right(done.future)
    }
  }

  private def overdue(job: QueryJob): Boolean = now.isAfter(Instant.parse(job.deadlineAt))

  private def runAndRecord(accepted: QueryJob, question: String): Recorded = {
    val running = advance(accepted)((j, _) =>
      j.copy(state = QueryJobState.Running, stage = Some(AgentRole.QueryPlanner))
    )
    running match {
      case Left(_) =>
        val failed = fail(accepted, QueryJobErrorCode.DownstreamUnavailable, "The job store failed")
        Recorded(failed.getOrElse(accepted), None, Vector.empty)
      case Right(job) =>
        val (outcome, failedDownstreams) =
          DownstreamTracker.tracking(Try(workflow.run(job.queryId, question)))
        // A cancelled task is interrupted; clear the flag so the job can still be recorded.
        val interrupted = Thread.interrupted()
        if (interrupted || overdue(job)) {
          val j = timeOut(job.jobId).getOrElse(job)
          Recorded(j, None, Vector.empty)
        } else
          outcome match {
            case Success(Right(wr)) => record(job, wr, failedDownstreams.nonEmpty)
            case Success(Left(_)) =>
              log.warn(s"job=${job.jobId} the workflow refused the query")
              Recorded(
                fail(job, QueryJobErrorCode.InternalError, "The workflow refused the query")
                  .getOrElse(job),
                None,
                Vector.empty
              )
            case Failure(e) =>
              log.warn(s"job=${job.jobId} the workflow failed with ${e.getClass.getSimpleName}")
              Recorded(
                fail(job, QueryJobErrorCode.InternalError, "The workflow failed unexpectedly")
                  .getOrElse(job),
                None,
                Vector.empty
              )
          }
    }
  }

  private def record(job: QueryJob, wr: WorkflowResult, downstreamFailed: Boolean): Recorded = {
    val auditPointer =
      if (wr.auditWrite.auditPersisted) wr.auditWrite.auditObject.map(_.pointer) else None
    val bundleId = wr.audit.evidenceBundleId
    wr.outcome match {
      case QueryOutcome.Failed =>
        val code =
          if (downstreamFailed) QueryJobErrorCode.DownstreamUnavailable
          else QueryJobErrorCode.WorkflowFailed
        val result = QueryJobResult(QueryOutcome.Failed, bundleId, None, None, auditPointer)
        val failed = terminal(job, QueryJobState.Failed, Some(result), Some(errorOf(code)))
        Recorded(failed.getOrElse(job), None, wr.resolutions)
      case QueryOutcome.Answered if !wr.auditWrite.complete || !wr.auditWrite.indexPersisted =>
        // Fail closed (review finding M5): an answer whose audit, bundle or evidence index was not
        // fully written would hand out evidence and explain links that do not resolve. The
        // condition is logged by code only, never by the audit's error text.
        val condition = if (!wr.auditWrite.complete) "AUDIT_INCOMPLETE" else "INDEX_INCOMPLETE"
        log.warn(s"job=${job.jobId} condition=$condition; the answer is not returned")
        Recorded(
          fail(
            job,
            QueryJobErrorCode.DownstreamUnavailable,
            "The audit or the evidence index of the answer was not fully written"
          ).getOrElse(job),
          None,
          Vector.empty
        )
      case outcome =>
        val stored: Either[String, Option[ObjectPointer]] = wr.answer match {
          case Some(a) if outcome == QueryOutcome.Answered => results.putAnswer(a).map(Some(_))
          case _ => Right(None)
        }
        val abstentions = wr.abstentions
        val resolutionsStored =
          if (outcome == QueryOutcome.AbstainedIdentity)
            results.putResolutions(job.queryId, wr.resolutions)
          else Right(())
        if (resolutionsStored.isLeft)
          log.warn(s"job=${job.jobId} the abstention candidates were not stored")
        stored match {
          case Left(_) =>
            log.warn(s"job=${job.jobId} the answer object was not stored")
            Recorded(
              fail(job, QueryJobErrorCode.DownstreamUnavailable, "The answer could not be stored")
                .getOrElse(job),
              None,
              Vector.empty
            )
          case Right(pointer) =>
            val result = QueryJobResult(
              outcome,
              bundleId.orElse(wr.answer.map(_.evidenceBundleId)),
              pointer.map(_.contentHash),
              pointer,
              auditPointer
            )
            terminal(job, QueryJobState.Succeeded, Some(result), None) match {
              case Right(done) =>
                Recorded(done, wr.answer.filter(_ => pointer.isDefined), abstentions)
              case Left(_) =>
                Recorded(
                  fail(job, QueryJobErrorCode.DownstreamUnavailable, "The job store failed")
                    .getOrElse(job),
                  None,
                  Vector.empty
                )
            }
        }
    }
  }

  // ---- job writes ---------------------------------------------------------------------------

  private def errorOf(code: QueryJobErrorCode, message: String = ""): QueryJobError =
    QueryJobError(code, if (message.isEmpty) code.description else message)

  /** One revisioned update of `previous`; Left when it was refused or lost to another writer. */
  private def advance(
      previous: QueryJob
  )(change: (QueryJob, String) => QueryJob): Either[String, QueryJob] = {
    // One stamp per update, never before the previous one, so completedAt <= updatedAt holds.
    val t = now.toString
    val stamp =
      if (Instant.parse(t).isBefore(Instant.parse(previous.updatedAt))) previous.updatedAt else t
    val next = change(previous, stamp).copy(updatedAt = stamp, revision = previous.revision + 1L)
    for {
      valid <- Validation.validate(next).left.map(_.message)
      w <- jobs
        .write(valid, WriteCondition.IfRevisionMatches(previous.revision))
        .left
        .map(_.render)
      // UNCHANGED at the offered revision: this very update is stored (an ambiguous, retried
      // put; review finding L2). Anything else is a lost update.
      _ <-
        if (
          w.outcome == IdempotencyOutcome.Inserted ||
          (w.outcome == IdempotencyOutcome.Unchanged && w.revision == valid.revision)
        ) Right(())
        else Left("lost the update")
    } yield valid
  }

  /**
   * Moves a job to a terminal state; when another writer got there first, its record stands. A
   * SUCCEEDED write after the job's deadline is refused and recorded as FAILED with TIMED_OUT
   * instead (review finding L1): a result that arrives late is never a success.
   */
  private def terminal(
      job: QueryJob,
      state: QueryJobState,
      result: Option[QueryJobResult],
      error: Option[QueryJobError]
  ): Either[String, QueryJob] =
    if (state == QueryJobState.Succeeded && overdue(job)) {
      log.info(s"job=${job.jobId} finished after its deadline; recording TIMED_OUT")
      terminal(job, QueryJobState.Failed, None, Some(errorOf(QueryJobErrorCode.TimedOut)))
    } else
      advance(job)((j, stamp) =>
        j.copy(
          state = state,
          stage = Some(
            if (state == QueryJobState.Succeeded) AgentRole.Audit
            else j.stage.getOrElse(AgentRole.QueryPlanner)
          ),
          result = result,
          error = error,
          completedAt = Some(stamp)
        )
      ) match {
        case Right(j) => Right(j)
        case Left(why) =>
          jobs.byJobId(job.jobId) match {
            case Right(Some(stored)) if stored.state.terminal => Right(stored)
            case _ => Left(why)
          }
      }

  /** Best effort: records FAILED with `code`, re-reading once when the revision moved. */
  private def fail(
      job: QueryJob,
      code: QueryJobErrorCode,
      message: String
  ): Either[String, QueryJob] =
    terminal(job, QueryJobState.Failed, None, Some(errorOf(code, message))).left
      .flatMap { _ =>
        jobs.byJobId(job.jobId).left.map(_.render).flatMap {
          case Some(stored) if stored.state.terminal => Right(stored)
          case Some(stored) =>
            terminal(stored, QueryJobState.Failed, None, Some(errorOf(code, message)))
          case None => Left("the job is missing")
        }
      }

  /** The deadline action: FAILED with TIMED_OUT when the job has not finished. */
  private def timeOut(jobId: String): Option[QueryJob] =
    jobs.byJobId(jobId).toOption.flatten.flatMap { stored =>
      if (stored.state.terminal) Some(stored)
      else {
        log.info(s"job=$jobId passed its deadline; recording TIMED_OUT")
        fail(stored, QueryJobErrorCode.TimedOut, "").toOption
      }
    }

  // ---- reads --------------------------------------------------------------------------------

  def readJob(jobId: String): Either[ApiError, QueryJob] =
    jobs.byJobId(jobId).left.map(storeError).flatMap {
      case None => Left(ApiError(ApiErrorCode.JobNotFound, "no job has this ID"))
      case Some(j) => Right(j)
    }

  /** `GET /v1/jobs/{jobId}`. */
  def jobView(jobId: String): Either[ApiError, JobView] = readJob(jobId).map(viewOf)

  def viewOf(job: QueryJob): JobView = {
    val late = job.overdue(now)
    JobView(
      job.jobId,
      job.queryId,
      if (late) QueryJobState.Failed.wire else job.state.wire,
      job.state.wire,
      job.stage.map(_.wire),
      job.createdAt,
      job.updatedAt,
      job.deadlineAt,
      job.completedAt,
      late,
      (if (late) Some(errorOf(QueryJobErrorCode.TimedOut)) else job.error)
        .map(e => JobErrorView(e.code.wire, e.message, e.code.retryable)),
      job.result.map(r =>
        JobResultSummary(
          r.outcome.wire,
          r.evidenceBundleId,
          r.answerHash,
          r.answer.isDefined,
          r.audit.isDefined
        )
      ),
      Links.of(job.queryId, job.jobId)
    )
  }

  /** `GET /v1/jobs/{jobId}/result`. */
  def result(jobId: String): Either[ApiError, Submission] =
    readJob(jobId).flatMap(j => present(j, replayed = false))

  private def jobFailure(job: QueryJob, replayed: Boolean): Submission = {
    val e = job.error.getOrElse(errorOf(QueryJobErrorCode.InternalError))
    Submission.Failed(
      ApiError(ApiErrorCode.ofJobError(e.code), e.message, e.code.retryable),
      replayed
    )
  }

  /**
   * A REPLAY of a key whose job failed (or is overdue): the key is spent on that failure, and a
   * retry needs a NEW key (core QueryJobErrorCode), so the answer is `409 IDEMPOTENCY_KEY_FAILED`,
   * not retryable and with no Retry-After (review finding M3). The first response to the original
   * request keeps the job's own mapped status.
   */
  private def spentKey(code: QueryJobErrorCode): Submission =
    Submission.Failed(
      ApiError(
        ApiErrorCode.IdempotencyKeyFailed,
        s"the request first sent with this Idempotency-Key failed (${code.wire}); send it " +
          "again with a new Idempotency-Key",
        false
      ),
      replayed = true
    )

  /** A stored job as a submission: its result reloaded and checked, or its state. */
  private def present(job: QueryJob, replayed: Boolean): Either[ApiError, Submission] =
    if (job.overdue(now))
      Right(
        if (replayed) spentKey(QueryJobErrorCode.TimedOut)
        else
          Submission.Failed(
            ApiError(ApiErrorCode.TimedOut, QueryJobErrorCode.TimedOut.description),
            replayed
          )
      )
    else
      job.state match {
        case QueryJobState.Accepted | QueryJobState.Running =>
          Right(Submission.Pending(accepted(job), replayed))
        case QueryJobState.Failed if replayed =>
          Right(spentKey(job.error.fold(QueryJobErrorCode.InternalError)(_.code)))
        case QueryJobState.Failed => Right(jobFailure(job, replayed))
        case QueryJobState.Succeeded =>
          job.result match {
            case None => Left(internal)
            case Some(r) =>
              val answer = (r.answer, r.answerHash) match {
                case (Some(p), Some(h)) =>
                  results.loadAnswer(p, h).map(Some(_)).left.map(loadError)
                case _ => Right(None)
              }
              answer.map { a =>
                val (resolutions, available) =
                  if (r.outcome == QueryOutcome.AbstainedIdentity)
                    results.loadResolutions(job.queryId) match {
                      case Right(rs) => (rs.filter(_.status.isAbstention), true)
                      case Left(_) => (Vector.empty, false)
                    }
                  else (Vector.empty, true)
                Submission.Done(response(job, r.outcome, a, resolutions, available), replayed)
              }
          }
      }

  private def presentRecorded(r: Recorded): Either[ApiError, Submission] =
    r.job.state match {
      case QueryJobState.Succeeded =>
        r.job.result match {
          case Some(res) =>
            Right(
              Submission.Done(
                response(r.job, res.outcome, r.answer, r.resolutions, available = true),
                replayed = false
              )
            )
          case None => Left(internal)
        }
      case QueryJobState.Failed => Right(jobFailure(r.job, replayed = false))
      case _ => Right(Submission.Pending(accepted(r.job), replayed = false))
    }

  private def response(
      job: QueryJob,
      outcome: QueryOutcome,
      answer: Option[AnswerResponse],
      abstentions: Vector[ResearcherResolution],
      available: Boolean
  ): QueryResponse =
    QueryResponse(
      job.queryId,
      job.jobId,
      job.state.wire,
      outcome.wire,
      answer,
      answer.toVector.flatMap(_.evidenceIds).map(EvidenceLink.of),
      abstentions,
      available,
      IdentityConfidenceNote(
        ConfidenceCalibration.Uncalibrated.wire,
        runtime.identityPolicyVersion,
        IdentityNote
      ),
      notesFor(outcome),
      Links.of(job.queryId, job.jobId)
    )

  private def notesFor(outcome: QueryOutcome): Vector[String] =
    Vector(
      Some(IdentityNote),
      Some(RenderedTextNote),
      if (localModel) Some(LocalModelNote) else None,
      outcome match {
        case QueryOutcome.AbstainedIdentity => Some(AbstainedIdentityNote)
        case QueryOutcome.AbstainedEvidence => Some(AbstainedEvidenceNote)
        case QueryOutcome.RejectedPlan => Some(RejectedPlanNote)
        case _ => None
      }
    ).flatten
}

object QueryService {
  val ServiceVersion = "services-v1"
  val JobTransformation = "services.query-job"
  val IdempotencyTransformation = "services.idempotency"
  val PollAfterMillis = 500L

  private val Uuid =
    "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}".r

  val IdentityNote: String =
    "Identity confidence is UNCALIBRATED: the identity policy is untuned and unvalidated, so " +
      "no confidence in this response is a probability."
  val RenderedTextNote: String =
    "Claim texts are rendered from the statements the evidence verified; the model's own " +
      "wording is not returned."
  val LocalModelNote: String =
    "The language model is the deterministic local rule model, not a hosted model."
  val AbstainedIdentityNote: String =
    "A name is ambiguous or unknown: the candidates are returned for a human to choose from; " +
      "none was chosen automatically."
  val AbstainedEvidenceNote: String =
    "No deterministic graph evidence answers the question; nothing is claimed."
  val RejectedPlanNote: String =
    "The question could not be planned into an allowlisted operation; nothing is claimed."

  val internal: ApiError = ApiError(ApiErrorCode.InternalError, "an unexpected error")
  val conflict: ApiError = ApiError(
    ApiErrorCode.IdempotencyConflict,
    "this Idempotency-Key was used with a different request; use a new key"
  )
  val expired: ApiError = ApiError(
    ApiErrorCode.IdempotencyKeyExpired,
    "this Idempotency-Key has expired and cannot be reused; use a new key"
  )

  /** A store failure as an API error: unavailable (retryable) or failed. Nothing of it is shown. */
  def storeError(e: StorageError): ApiError =
    if (e.retryable)
      ApiError(ApiErrorCode.DownstreamUnavailable, "a dependency is unavailable; retry later")
    else ApiError(ApiErrorCode.DownstreamFailed, "a dependency failed")

  def loadError(f: LoadFailure): ApiError = f match {
    case LoadFailure.Store(e) => storeError(e)
    case LoadFailure.Missing | LoadFailure.Corrupt =>
      ApiError(ApiErrorCode.DownstreamFailed, "a stored result could not be read")
  }
}
