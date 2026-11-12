package scholarchain.services.http

import scala.util.{Failure, Success}
import scala.util.control.NonFatal

import org.apache.pekko.http.scaladsl.model.*
import org.apache.pekko.http.scaladsl.model.headers.RawHeader
import org.apache.pekko.http.scaladsl.server.*
import org.apache.pekko.http.scaladsl.server.Directives.*
import org.slf4j.LoggerFactory
import scholarchain.core.ids.IdKind
import scholarchain.services.ServiceSettings
import scholarchain.services.api.*
import scholarchain.services.app.*
import upickle.default.write

/**
 * The HTTP routes (path version v1). THIN: each route authenticates, validates its path, header and
 * body values, calls one application service, and maps the result to a status and a JSON body. No
 * retrieval, graph query text, evidence selection or Hadoop or Spark logic is here.
 *
 * Cross-cutting, for EVERY response, including rejections, exceptions and timeouts:
 *   - `X-Request-Id` and `X-Trace-Id` (inbound values only when well formed, [[RequestIds]]);
 *   - errors as the typed [[ErrorBody]] (code, safe message, request ID, trace ID, retryable);
 *   - one log line with the route TEMPLATE, the status, the latency and the two IDs: never a body,
 *     a header value, a path value or any access material;
 *   - the request counted in [[Metrics]] under its route template.
 */
final class ApiRoutes(
    auth: BearerAuth,
    queries: QueryService,
    evidence: EvidenceService,
    graph: GraphExplorer,
    explain: ExplainService,
    readiness: Readiness,
    metrics: Metrics,
    exec: Execution,
    settings: ServiceSettings,
    maxQuestionChars: Int
) {
  import ApiRoutes.*

  private val log = LoggerFactory.getLogger(classOf[ApiRoutes])
  private val t = settings.timeouts

  val route: Route = extractRequest { req =>
    val ids = RequestIds.from(req.headers.map(h => h.name -> h.value))
    val started = System.nanoTime()
    val template = RouteTable.templateOf(req.uri.path.toString)
    mapResponse { resp =>
      val ms = (System.nanoTime() - started) / 1000000L
      metrics.record(template, resp.status.intValue, ms)
      log.info(
        s"route=$template status=${resp.status.intValue} latencyMs=$ms " +
          s"requestId=${ids.requestId} traceId=${ids.traceId}"
      )
      resp.withHeaders(
        resp.headers.filterNot(h => h.is("x-request-id") || h.is("x-trace-id")) ++ idHeaders(ids)
      )
    } {
      withRequestTimeoutResponse(_ =>
        errorResponse(ids, ApiError(ApiErrorCode.TimedOut, "the request timed out"))
      ) {
        handleExceptions(exceptions(ids)) {
          handleRejections(rejections(ids)) {
            api(ids)
          }
        }
      }
    }
  }

  // ---- routes --------------------------------------------------------------------------------

  private def api(ids: RequestIds): Route =
    concat(
      path("healthz") {
        get {
          // Liveness: this process answers. No dependency is called.
          complete(json(StatusCodes.OK, write(HealthResponse("ok"))))
        }
      },
      path("readyz") {
        get {
          val checked
              : scala.concurrent.Future[Either[ApiError, (Boolean, Vector[ReadinessCheck])]] =
            scala.concurrent.Future.firstCompletedOf(
              Seq(
                readiness.check().map(Right(_))(using exec.callbacks),
                exec.after(t.readinessMillis)(
                  Left(ApiError(ApiErrorCode.NotReady, "the readiness checks timed out"))
                )
              )
            )(using exec.callbacks)
          onComplete(checked) {
            case Success(Right((true, checks))) =>
              complete(json(StatusCodes.OK, write(ReadinessResponse("ready", checks))))
            case Success(Right((false, checks))) =>
              complete(
                json(
                  StatusCodes.ServiceUnavailable,
                  write(
                    ReadinessFailure(
                      ApiErrorCode.NotReady.wire,
                      "a dependency is not ready",
                      ids.requestId,
                      ids.traceId,
                      true,
                      checks
                    )
                  )
                )
              )
            case Success(Left(e)) =>
              complete(errorResponse(ids, ApiError(ApiErrorCode.NotReady, e.message)))
            case Failure(_) =>
              complete(
                errorResponse(ids, ApiError(ApiErrorCode.NotReady, "the readiness checks failed"))
              )
          }
        }
      },
      path("metrics") {
        get {
          authorized(ids, Scope.Read) { _ =>
            complete(
              HttpResponse(
                StatusCodes.OK,
                entity = HttpEntity(ContentTypes.`text/plain(UTF-8)`, metrics.render)
              )
            )
          }
        }
      },
      pathPrefix("v1") {
        concat(
          path("query") {
            post {
              authorized(ids, Scope.Query)(p => submitQuery(ids, p))
            }
          },
          pathPrefix("jobs" / Segment) { jobId =>
            concat(
              pathEndOrSingleSlash {
                get {
                  authorized(ids, Scope.Read) { _ =>
                    blocking(ids, t.jobReadMillis, "reading the job")(
                      pathId(jobId, IdKind.Job, "job").flatMap(queries.jobView)
                    )(v => json(StatusCodes.OK, write(v)))
                  }
                }
              },
              path("result") {
                get {
                  authorized(ids, Scope.Read) { _ =>
                    blocking(ids, t.jobReadMillis, "reading the job result")(
                      pathId(jobId, IdKind.Job, "job").flatMap(queries.result)
                    )(s => submission(ids, s))
                  }
                }
              }
            )
          },
          path("evidence" / Segment) { evidenceId =>
            get {
              authorized(ids, Scope.Read) { _ =>
                blocking(ids, t.evidenceMillis, "the evidence lookup")(
                  pathId(evidenceId, IdKind.Evidence, "evidence").flatMap(evidence.lookup)
                )(v => json(StatusCodes.OK, write(v)))
              }
            }
          },
          pathPrefix("graph" / "nodes" / Segment) { nodeId =>
            concat(
              pathEndOrSingleSlash {
                get {
                  authorized(ids, Scope.Read) { _ =>
                    blocking(ids, t.graphNodeMillis, "the node read")(
                      boundedSegment(nodeId).flatMap(graph.node)
                    )(v => json(StatusCodes.OK, write(v)))
                  }
                }
              },
              path("neighbors") {
                get {
                  authorized(ids, Scope.Read) { _ =>
                    parameterSeq { params =>
                      val parsed = singleParams(params).flatMap(graph.parseNeighborParams)
                      blocking(ids, t.graphNeighborsMillis, "the neighbourhood read")(
                        for {
                          id <- boundedSegment(nodeId)
                          q <- parsed
                          r <- graph.neighbors(id, q)
                        } yield r
                      )(v => json(StatusCodes.OK, write(v)))
                    }
                  }
                }
              }
            )
          },
          path("explain" / Segment) { queryId =>
            get {
              authorized(ids, Scope.Read) { _ =>
                blocking(ids, t.explainMillis, "the explain read")(
                  pathId(queryId, IdKind.Query, "query").flatMap(explain.explain)
                )(v => json(StatusCodes.OK, write(v)))
              }
            }
          }
        )
      }
    )

  private def submitQuery(ids: RequestIds, principal: Principal): Route =
    extractRequest { req =>
      val e = req.entity
      val keyValues = req.headers.filter(_.is("idempotency-key")).map(_.value)
      if (e.isChunked() || e.contentLengthOption.isEmpty)
        complete(
          errorResponse(
            ids,
            ApiError(
              ApiErrorCode.LengthRequired,
              "send the body with a Content-Length; chunked bodies are refused"
            )
          )
        )
      else if (e.contentLengthOption.exists(_ > settings.maxBodyBytes.toLong))
        complete(errorResponse(ids, tooLarge))
      else if (e.contentType.mediaType != MediaTypes.`application/json`)
        complete(
          errorResponse(
            ids,
            ApiError(ApiErrorCode.UnsupportedMediaType, "the body must be application/json")
          )
        )
      else
        queries.validKey(keyValues) match {
          case Left(err) => complete(errorResponse(ids, err))
          case Right(key) =>
            withSizeLimit(settings.maxBodyBytes.toLong) {
              entity(as[String]) { body =>
                QueryRequest.parse(body, maxQuestionChars) match {
                  case Left(err) => complete(errorResponse(ids, err))
                  case Right(q) =>
                    onComplete(queries.submit(principal, key, q)) {
                      case Success(Right(s)) => complete(submission(ids, s))
                      case Success(Left(err)) => complete(errorResponse(ids, err))
                      case Failure(_) => complete(errorResponse(ids, QueryService.internal))
                    }
                }
              }
            }
        }
    }

  // ---- helpers -------------------------------------------------------------------------------

  private def authorized(ids: RequestIds, scope: Scope)(inner: Principal => Route): Route =
    extractRequest { req =>
      val values = req.headers.filter(_.is("authorization")).map(_.value)
      auth.authenticate(values).flatMap(p => auth.authorize(p, scope)) match {
        case Left(e) => complete(errorResponse(ids, e))
        case Right(p) => inner(p)
      }
    }

  /** A path value before any use: bounded, printable, no separator or traversal. */
  private def boundedSegment(value: String): Either[ApiError, String] =
    if (
      value.isEmpty || value.length > settings.maxPathIdChars ||
      value.exists(c => c < '!' || c > '~') || value == "." || value == ".." ||
      value.contains('\\')
    ) Left(ApiError(ApiErrorCode.InvalidId, "the path ID is not well formed"))
    else Right(value)

  private def pathId(value: String, kind: IdKind, what: String): Either[ApiError, String] =
    boundedSegment(value).flatMap(v =>
      if (kind.isValid(v)) Right(v)
      else Left(ApiError(ApiErrorCode.InvalidId, s"the $what ID is not well formed"))
    )

  private def singleParams(params: Seq[(String, String)]): Either[ApiError, Map[String, String]] =
    if (params.map(_._1).distinct.size != params.size)
      Left(ApiError(ApiErrorCode.ValidationFailed, "a query parameter is repeated"))
    else if (params.exists((k, v) => k.length > 64 || v.length > 512))
      Left(ApiError(ApiErrorCode.ValidationFailed, "a query parameter is too long"))
    else Right(params.toMap)

  private def blocking[A](ids: RequestIds, millis: Long, what: String)(
      body: => Either[ApiError, A]
  )(ok: A => HttpResponse): Route =
    onComplete(exec.within(millis, what)(body)) {
      case Success(Right(a)) => complete(ok(a))
      case Success(Left(e)) => complete(errorResponse(ids, e))
      case Failure(_) => complete(errorResponse(ids, QueryService.internal))
    }

  private def submission(ids: RequestIds, s: Submission): HttpResponse = s match {
    case Submission.Done(r, replayed) =>
      json(StatusCodes.OK, write(r)).withHeaders(replayHeader(replayed))
    case Submission.Pending(a, replayed) =>
      json(StatusCodes.Accepted, write(a))
        .withHeaders(RawHeader("Location", a.links.job) +: replayHeader(replayed))
    case Submission.Failed(e, replayed) =>
      val r = errorResponse(ids, e)
      r.withHeaders(r.headers ++ replayHeader(replayed))
  }

  private def rejections(ids: RequestIds): RejectionHandler =
    RejectionHandler
      .newBuilder()
      .handleAll[MethodRejection] { _ =>
        complete(
          errorResponse(
            ids,
            ApiError(ApiErrorCode.MethodNotAllowed, "this method is not allowed on this path")
          )
        )
      }
      .handle {
        case MalformedRequestContentRejection(_, _: EntityStreamSizeException) =>
          complete(errorResponse(ids, tooLarge))
        case MalformedRequestContentRejection(_, _) =>
          complete(
            errorResponse(
              ids,
              ApiError(ApiErrorCode.InvalidJson, "the request body could not be read")
            )
          )
        case _: UnsupportedRequestContentTypeRejection =>
          complete(
            errorResponse(
              ids,
              ApiError(ApiErrorCode.UnsupportedMediaType, "the body must be application/json")
            )
          )
        case _ =>
          complete(
            errorResponse(
              ids,
              ApiError(ApiErrorCode.ValidationFailed, "the request was not accepted")
            )
          )
      }
      .handleNotFound {
        complete(errorResponse(ids, ApiError(ApiErrorCode.NotFound, "no route matches this path")))
      }
      .result()

  private def exceptions(ids: RequestIds): ExceptionHandler = ExceptionHandler {
    case _: EntityStreamSizeException => complete(errorResponse(ids, tooLarge))
    case NonFatal(e) =>
      log.warn(s"requestId=${ids.requestId} unhandled ${e.getClass.getSimpleName}")
      complete(errorResponse(ids, QueryService.internal))
  }
}

object ApiRoutes {
  val ReplayedHeader = "Idempotent-Replayed"

  val tooLarge: ApiError =
    ApiError(ApiErrorCode.PayloadTooLarge, "the request body is larger than the limit")

  def idHeaders(ids: RequestIds): Seq[HttpHeader] =
    Seq(
      RawHeader(RequestIds.RequestIdHeader, ids.requestId),
      RawHeader(RequestIds.TraceIdHeader, ids.traceId)
    )

  private def replayHeader(replayed: Boolean): Seq[HttpHeader] =
    if (replayed) Seq(RawHeader(ReplayedHeader, "true")) else Seq.empty

  def json(status: StatusCode, body: String): HttpResponse =
    HttpResponse(status, entity = HttpEntity(ContentTypes.`application/json`, body))

  /**
   * The typed error response. A message that is not printable ASCII of bounded length is replaced
   * by a fixed one, so nothing unexpected can reach a client through it.
   */
  def errorResponse(ids: RequestIds, e: ApiError): HttpResponse = {
    val message = if (ApiError.isSafeMessage(e.message)) e.message else "the request failed"
    val body = write(ErrorBody(e.code.wire, message, ids.requestId, ids.traceId, e.retryable))
    val extra =
      (if (e.code == ApiErrorCode.Unauthenticated)
         Seq(RawHeader("WWW-Authenticate", "Bearer realm=\"scholarchain\""))
       else Seq.empty) ++
        (if (e.retryable && e.status == 503) Seq(RawHeader("Retry-After", "1")) else Seq.empty)
    HttpResponse(
      StatusCode.int2StatusCode(e.status),
      headers = idHeaders(ids) ++ extra,
      entity = HttpEntity(ContentTypes.`application/json`, body)
    )
  }
}
