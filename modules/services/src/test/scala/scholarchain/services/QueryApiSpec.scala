package scholarchain.services

import org.apache.pekko.http.scaladsl.model.*
import org.apache.pekko.http.scaladsl.model.headers.RawHeader
import org.scalatest.wordspec.AnyWordSpec
import scholarchain.core.model.QueryOutcome
import scholarchain.rag.runtime.RuntimeFixtures

/**
 * The Query and Jobs APIs through the HTTP surface, in process: the spec-required cases of a
 * synchronous query, the asynchronous path, invalid JSON, an unsupported constraint, an idempotent
 * repeat, a timeout and a downstream failure, and an unauthorized request, plus the idempotency
 * conflict, the scope check, the request and trace IDs and the error-body contract.
 *
 * Expected answers are derived INDEPENDENTLY of the services module: the rag workflow is run
 * directly over a fresh copy of the same bounded fixtures, and the API's answer is compared with
 * it.
 */
final class QueryApiSpec extends AnyWordSpec with ApiSpecSupport {

  private val adaQuestion = "How many coauthors does Ada Lovelace have?"

  /** The rag workflow's own answer to `question`, run without the services. */
  private def directAnswer(question: String, n: Int) = {
    val w = RuntimeFixtures.world()
    RuntimeFixtures
      .workflow(w)
      .run(RuntimeFixtures.queryId(n), question)
      .fold(e => throw new AssertionError(e), identity)
  }

  "POST /v1/query (synchronous)" should {
    "answer within the budget with the verified answer, its evidence and provenance" in {
      val h = open()
      val expected = directAnswer(adaQuestion, 901)
      expected.outcome shouldBe QueryOutcome.Answered
      postQuery(queryBody(adaQuestion), queryAuth, keyHeader(newKey())) ~>
        h.composition.routes.route ~> check {
          status shouldBe StatusCodes.OK
          contentType shouldBe ContentTypes.`application/json`
          header("X-Request-Id").map(_.value).getOrElse("") should startWith("req-")
          val b = bodyJson
          b("state").str shouldBe "SUCCEEDED"
          b("outcome").str shouldBe "ANSWERED"
          val answer = b("answer")
          answer("claims").arr.map(_("text").str).toVector shouldBe
            expected.answer.get.claims.map(_.text)
          answer("evidenceIds").arr.map(_.str).toVector shouldBe expected.answer.get.evidenceIds
          answer("provenance")("sources").arr should not be empty
          answer("claims").arr.foreach(c => c("evidenceIds").arr should not be empty)
          b("evidence").arr.map(_("href").str).toVector shouldBe
            expected.answer.get.evidenceIds.map(id => s"/v1/evidence/$id")
          b("identityConfidence")("calibration").str shouldBe "UNCALIBRATED"
          b("links")("job").str shouldBe s"/v1/jobs/${b("jobId").str}"
          b("notes").arr.map(_.str).mkString(" ") should include("UNCALIBRATED")
        }
    }

    "return the candidates of an ambiguous name for a human, as a successful job, not an error" in {
      val h = open()
      val q = "How many coauthors does Alan Turing have?"
      var jobId = ""
      postQuery(
        queryBody(q),
        queryAuth,
        keyHeader(newKey())
      ) ~> h.composition.routes.route ~> check {
        status shouldBe StatusCodes.OK
        val b = bodyJson
        jobId = b("jobId").str
        b("outcome").str shouldBe "ABSTAINED_IDENTITY"
        b("answer").isNull shouldBe true
        val candidates = b("abstentions").arr.flatMap(_("candidates").arr)
        candidates.size shouldBe 2
        candidates.map(_("identityConfidenceCalibration").str).toSet shouldBe Set("UNCALIBRATED")
      }
      // The candidates are persisted, so the result route returns them too.
      Get(s"/v1/jobs/$jobId/result").withHeaders(readAuth) ~> h.composition.routes.route ~> check {
        status shouldBe StatusCodes.OK
        val b = bodyJson
        b("abstentionsAvailable").bool shouldBe true
        b("abstentions").arr.flatMap(_("candidates").arr).size shouldBe 2
      }
    }
  }

  "POST /v1/query (asynchronous)" should {
    "return 202 with a job reference for ASYNC, and the result once the job succeeded" in {
      val h = open()
      var jobId = ""
      postQuery(queryBody(adaQuestion, "ASYNC"), queryAuth, keyHeader(newKey())) ~>
        h.composition.routes.route ~> check {
          status shouldBe StatusCodes.Accepted
          val b = bodyJson
          jobId = b("jobId").str
          header("Location").map(_.value) shouldBe Some(s"/v1/jobs/$jobId")
          b("links")("result").str shouldBe s"/v1/jobs/$jobId/result"
        }
      val job = awaitJob(h, jobId)(_("state").str == "SUCCEEDED")
      job("stage").str shouldBe "AUDIT"
      job("result")("outcome").str shouldBe "ANSWERED"
      job("result")("answerStored").bool shouldBe true
      Get(s"/v1/jobs/$jobId/result").withHeaders(readAuth) ~> h.composition.routes.route ~> check {
        status shouldBe StatusCodes.OK
        bodyJson("answer")("claims").arr should not be empty
      }
    }

    "answer 202 when the workflow outlasts the synchronous budget, and finish the job later" in {
      val h = open(syncMs = 100, llmDelayMillis = 400L)
      var jobId = ""
      postQuery(queryBody(adaQuestion), queryAuth, keyHeader(newKey())) ~>
        h.composition.routes.route ~> check {
          status shouldBe StatusCodes.Accepted
          jobId = bodyJson("jobId").str
        }
      // Not finished yet: the result route says so with 202, not an error.
      Get(s"/v1/jobs/$jobId/result").withHeaders(readAuth) ~> h.composition.routes.route ~> check {
        status shouldBe StatusCodes.Accepted
      }
      awaitJob(h, jobId)(_("state").str == "SUCCEEDED")("result")("outcome").str shouldBe "ANSWERED"
    }
  }

  "request validation" should {
    "refuse invalid JSON with 400 INVALID_JSON and a typed error body" in {
      val h = open()
      postQuery("{\"question\": \"unterminated", queryAuth, keyHeader(newKey())) ~>
        h.composition.routes.route ~> check {
          status shouldBe StatusCodes.BadRequest
          errorBody().code shouldBe "INVALID_JSON"
        }
    }

    "refuse an unsupported query constraint with 422, naming only known constraint names" in {
      val h = open()
      val body = ujson.write(
        ujson.Obj("question" -> adaQuestion, "constraints" -> ujson.Obj("yearFrom" -> 2020))
      )
      postQuery(body, queryAuth, keyHeader(newKey())) ~> h.composition.routes.route ~> check {
        status shouldBe StatusCodes.UnprocessableContent
        val e = errorBody()
        e.code shouldBe "UNSUPPORTED_QUERY_CONSTRAINT"
        e.message should include("yearFrom")
        e.retryable shouldBe false
      }
      val unknown = ujson.write(
        ujson.Obj("question" -> adaQuestion, "constraints" -> ujson.Obj("<script>" -> 1))
      )
      postQuery(unknown, queryAuth, keyHeader(newKey())) ~> h.composition.routes.route ~> check {
        status shouldBe StatusCodes.BadRequest
        val e = errorBody()
        e.code shouldBe "VALIDATION_FAILED"
        e.message should not include "<script>"
      }
    }

    "refuse bad bodies, keys and media types with typed errors" in {
      val h = open()
      val r = h.composition.routes.route
      val cases = Vector(
        (postQuery(queryBody(adaQuestion), queryAuth), 400, "MISSING_IDEMPOTENCY_KEY"),
        (
          postQuery(queryBody(adaQuestion), queryAuth, keyHeader("not-a-uuid-key")),
          400,
          "INVALID_IDEMPOTENCY_KEY"
        ),
        (
          postQuery(queryBody(adaQuestion), queryAuth, keyHeader(newKey()), keyHeader(newKey())),
          400,
          "INVALID_IDEMPOTENCY_KEY"
        ),
        (postQuery("[1,2]", queryAuth, keyHeader(newKey())), 400, "VALIDATION_FAILED"),
        (
          postQuery("{\"question\":\"\"}", queryAuth, keyHeader(newKey())),
          400,
          "VALIDATION_FAILED"
        ),
        (
          postQuery("{\"question\":\"x\",\"extra\":1}", queryAuth, keyHeader(newKey())),
          400,
          "VALIDATION_FAILED"
        ),
        (
          postQuery(queryBody("a" * 2001), queryAuth, keyHeader(newKey())),
          400,
          "VALIDATION_FAILED"
        ),
        (
          postQuery(queryBody("who\u0000knows"), queryAuth, keyHeader(newKey())),
          400,
          "VALIDATION_FAILED"
        ),
        (
          postQuery(queryBody(adaQuestion, "SOON"), queryAuth, keyHeader(newKey())),
          400,
          "VALIDATION_FAILED"
        ),
        (
          Post("/v1/query", HttpEntity(ContentTypes.`text/plain(UTF-8)`, queryBody(adaQuestion)))
            .withHeaders(queryAuth, keyHeader(newKey())),
          415,
          "UNSUPPORTED_MEDIA_TYPE"
        ),
        (
          postQuery(
            ujson.write(ujson.Obj("question" -> ("x" * 17000))),
            queryAuth,
            keyHeader(newKey())
          ),
          413,
          "PAYLOAD_TOO_LARGE"
        )
      )
      cases.foreach { (req, code, wire) =>
        req ~> r ~> check {
          withClue(s"$wire: ") {
            status.intValue shouldBe code
            errorBody().code shouldBe wire
          }
        }
      }
    }
  }

  "idempotency" should {
    "replay the same job and result for the same key and body, without running again" in {
      val h = open()
      val key = newKey()
      var first: ujson.Value = ujson.Null
      postQuery(
        queryBody(adaQuestion),
        queryAuth,
        keyHeader(key)
      ) ~> h.composition.routes.route ~> check {
        status shouldBe StatusCodes.OK
        header("Idempotent-Replayed") shouldBe None
        first = bodyJson
      }
      val callsAfterFirst = h.llm.calls.get()
      // Same body with other whitespace: the canonical fingerprint is equal.
      val spaced = "{ \"mode\" : \"AUTO\",\n  \"question\" : \"" + adaQuestion + "\" }"
      postQuery(
        spaced,
        queryAuth,
        keyHeader(key.toUpperCase)
      ) ~> h.composition.routes.route ~> check {
        status shouldBe StatusCodes.OK
        header("Idempotent-Replayed").map(_.value) shouldBe Some("true")
        val b = bodyJson
        b("jobId") shouldBe first("jobId")
        b("queryId") shouldBe first("queryId")
        b("answer") shouldBe first("answer")
      }
      h.llm.calls.get() shouldBe callsAfterFirst
    }

    "refuse the same key with a different body as 409, revealing nothing of the stored request" in {
      val h = open()
      val key = newKey()
      postQuery(
        queryBody(adaQuestion),
        queryAuth,
        keyHeader(key)
      ) ~> h.composition.routes.route ~> check {
        status shouldBe StatusCodes.OK
      }
      postQuery(queryBody("Who are the bridge researchers?"), queryAuth, keyHeader(key)) ~>
        h.composition.routes.route ~> check {
          status shouldBe StatusCodes.Conflict
          val e = errorBody()
          e.code shouldBe "IDEMPOTENCY_CONFLICT"
          e.message should not include "Ada"
        }
    }
  }

  "timeouts and downstream failures" should {
    "record a job that passes its deadline as FAILED with TIMED_OUT, and map its result to 504" in {
      val h = open(syncMs = 100, jobMs = 400, llmDelayMillis = 3000L)
      var jobId = ""
      postQuery(queryBody(adaQuestion), queryAuth, keyHeader(newKey())) ~>
        h.composition.routes.route ~> check {
          status shouldBe StatusCodes.Accepted
          jobId = bodyJson("jobId").str
        }
      val job = awaitJob(h, jobId)(_("recordedState").str == "FAILED")
      job("state").str shouldBe "FAILED"
      job("error")("code").str shouldBe "TIMED_OUT"
      job("error")("retryable").bool shouldBe true
      job("completedAt").isNull shouldBe false
      Get(s"/v1/jobs/$jobId/result").withHeaders(readAuth) ~> h.composition.routes.route ~> check {
        status shouldBe StatusCodes.GatewayTimeout
        val e = errorBody()
        e.code shouldBe "TIMED_OUT"
        e.retryable shouldBe true
      }
    }

    "map an unavailable store to 503 DOWNSTREAM_UNAVAILABLE, then open its breaker" in {
      val h = open()
      val table = TestWorld.baseConfig.dynamodb.idempotencyTable
      h.dynamo.failingTables.set(Set(table))
      (1 to 3).foreach { _ =>
        postQuery(queryBody(adaQuestion), queryAuth, keyHeader(newKey())) ~>
          h.composition.routes.route ~> check {
            status shouldBe StatusCodes.ServiceUnavailable
            header("Retry-After").map(_.value) shouldBe Some("1")
            val e = errorBody()
            e.code shouldBe "DOWNSTREAM_UNAVAILABLE"
            e.retryable shouldBe true
          }
      }
      // Two attempts per read (one bounded retry), three requests: six failures, threshold five.
      h.composition.resilience.breaker(resilience.Downstream.Idempotency).state shouldBe
        resilience.BreakerState.Open
      h.dynamo.failingTables.set(Set.empty)
      val before = h.dynamo.calls.get()
      postQuery(queryBody(adaQuestion), queryAuth, keyHeader(newKey())) ~>
        h.composition.routes.route ~> check {
          status shouldBe StatusCodes.ServiceUnavailable
          errorBody().code shouldBe "DOWNSTREAM_UNAVAILABLE"
        }
      // The open breaker refused the call: the store was not called.
      h.dynamo.calls.get() shouldBe before
    }

    "fail the job with DOWNSTREAM_UNAVAILABLE when the answer cannot be stored" in {
      val h = open()
      h.objects.failing = true
      postQuery(queryBody(adaQuestion), queryAuth, keyHeader(newKey())) ~>
        h.composition.routes.route ~> check {
          status shouldBe StatusCodes.ServiceUnavailable
          errorBody().code shouldBe "DOWNSTREAM_UNAVAILABLE"
        }
    }
  }

  "authentication and authorization" should {
    "refuse a request without valid credentials with 401 and a bearer challenge" in {
      val h = open()
      val r = h.composition.routes.route
      val attempts = Vector(
        postQuery(queryBody(adaQuestion), keyHeader(newKey())),
        postQuery(queryBody(adaQuestion), bearer(TestWorld.generatedToken()), keyHeader(newKey())),
        postQuery(
          queryBody(adaQuestion),
          RawHeader("Authorization", "Basic dXNlcjpwYXNz"),
          keyHeader(newKey())
        ),
        postQuery(
          queryBody(adaQuestion),
          RawHeader("Authorization", "Bearer short"),
          keyHeader(newKey())
        ),
        Get("/v1/jobs/job-00000000-0000-4000-8000-000000000001")
      )
      attempts.foreach { req =>
        req ~> r ~> check {
          status shouldBe StatusCodes.Unauthorized
          header("WWW-Authenticate").map(_.value) shouldBe Some("Bearer realm=\"scholarchain\"")
          val e = errorBody()
          e.code shouldBe "UNAUTHENTICATED"
          e.message shouldBe "a valid bearer token is required"
        }
      }
    }

    "refuse the read scope on POST /v1/query with 403, and allow it on reads" in {
      val h = open()
      postQuery(
        queryBody(adaQuestion),
        readAuth,
        keyHeader(newKey())
      ) ~> h.composition.routes.route ~> check {
        status shouldBe StatusCodes.Forbidden
        errorBody().code shouldBe "FORBIDDEN"
      }
      Get("/v1/jobs/job-00000000-0000-4000-8000-000000000001").withHeaders(readAuth) ~>
        h.composition.routes.route ~> check {
          status shouldBe StatusCodes.NotFound
          errorBody().code shouldBe "JOB_NOT_FOUND"
        }
    }
  }

  "request and trace IDs" should {
    "keep well-formed inbound IDs and replace malformed ones, on success and on error" in {
      val h = open()
      val trace = "4bf92f3577b34da6a3ce929d0e0e4736"
      Get("/healthz").withHeaders(
        RawHeader("X-Request-Id", "client-req-0001"),
        RawHeader("traceparent", s"00-$trace-00f067aa0ba902b7-01")
      ) ~> h.composition.routes.route ~> check {
        header("X-Request-Id").map(_.value) shouldBe Some("client-req-0001")
        header("X-Trace-Id").map(_.value) shouldBe Some(trace)
      }
      Get("/v1/nothing-here").withHeaders(
        RawHeader("X-Request-Id", "bad id <with> spaces"),
        RawHeader("traceparent", "00-" + "0" * 32 + "-00f067aa0ba902b7-01")
      ) ~> h.composition.routes.route ~> check {
        status shouldBe StatusCodes.NotFound
        val e = errorBody()
        e.code shouldBe "NOT_FOUND"
        e.requestId should startWith("req-")
        e.traceId should not be "0" * 32
        responseAs[String] should not include "bad id"
      }
    }

    "answer an unknown method with 405 and the typed error" in {
      val h = open()
      Delete("/v1/query").withHeaders(queryAuth) ~> h.composition.routes.route ~> check {
        status shouldBe StatusCodes.MethodNotAllowed
        errorBody().code shouldBe "METHOD_NOT_ALLOWED"
      }
    }
  }

  "path IDs" should {
    "be checked against the stable-ID grammar before any store is called" in {
      val h = open()
      val before = h.dynamo.calls.get()
      val paths = Vector(
        "/v1/jobs/job-123",
        "/v1/jobs/..%2F..%2Fetc%2Fpasswd",
        "/v1/jobs/job-00000000-0000-4000-8000-00000000000%01",
        "/v1/jobs/" + "j" * 600,
        "/v1/jobs/qry-00000000-0000-4000-8000-000000000001/result",
        "/v1/evidence/ev:zz",
        "/v1/explain/job-00000000-0000-4000-8000-000000000001"
      )
      paths.foreach { p =>
        Get(p).withHeaders(readAuth) ~> h.composition.routes.route ~> check {
          withClue(p) {
            status shouldBe StatusCodes.BadRequest
            errorBody().code shouldBe "INVALID_ID"
          }
        }
      }
      // A bare dot segment is removed by the URI parser before routing (observed): no route
      // matches, the typed 404 is returned, and no store is called either.
      Get("/v1/jobs/%2e%2e").withHeaders(readAuth) ~> h.composition.routes.route ~> check {
        status shouldBe StatusCodes.NotFound
        errorBody().code shouldBe "NOT_FOUND"
      }
      h.dynamo.calls.get() shouldBe before
    }
  }
}
