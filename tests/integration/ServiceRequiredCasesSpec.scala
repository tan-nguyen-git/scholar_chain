package scholarchain.integration

import org.apache.pekko.http.scaladsl.model.*
import org.scalatest.funsuite.AnyFunSuite
import scholarchain.core.ids.StableIds
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.core.ports.{ObjectRef, WriteCondition}
import scholarchain.endtoend.{ServiceRouteSupport, ServiceWorlds}
import scholarchain.endtoend.RuntimeWorlds.Known
import scholarchain.endtoend.ServiceWorlds.Harness
import scholarchain.rag.runtime.{PromptRegistry, RuntimeProvenance}
import scholarchain.services.{RouteTimeouts, ServiceSettings}
import scholarchain.services.api.*
import scholarchain.storage.dynamodb.{DynamoEvidenceBundleStore, DynamoEvidenceIndexStore}
import upickle.default.read

/**
 * THE TEN SPEC-REQUIRED SERVICE TESTS AT THE CROSS-MODULE LEVEL (stage S12, Phase 10 step f; spec
 * lines 1640-1650): successful synchronous query, asynchronous path, invalid JSON, unsupported
 * query constraint, missing evidence, idempotent repeated request, timeout and downstream failure,
 * unauthorized request, health vs readiness, and the full query-to-evidence lifecycle.
 *
 * Every request goes through the composed routes (ServiceWorlds: services composition root over the
 * known graph, rag's workflow, storage's DynamoDB and S3 adapters on their SDK fakes). Expected
 * values come from the known-graph diagram and the decided API rules (status mapping of the work
 * order, typed error model, idempotency semantics of core `IdempotencyRecord.decide`).
 */
final class ServiceRequiredCasesSpec extends AnyFunSuite with ServiceRouteSupport {
  private val K = Known.K
  private val Priya = "How many distinct coauthors does Priya Raman have?"

  private def route(h: Harness) = h.composition.routes.route

  private def planned(h: Harness): Int = h.llm.callsOf(PromptRegistry.PlannerName)

  // ---- 1. successful synchronous query ---------------------------------------------------------

  test(
    "1 sync: AUTO within the budget answers 200 with a verified answer, a job and stored records"
  ) {
    val h = open(ServiceWorlds.known())
    var r: QueryResponse = null
    postQuery(queryBody(Priya), queryAuth, keyHeader(newKey())) ~> route(h) ~> check {
      withClue(responseAs[String])(status shouldBe StatusCodes.OK)
      header("X-Request-Id") should not be empty
      header("X-Trace-Id").map(_.value).getOrElse("") should fullyMatch regex "[0-9a-f]{32}"
      r = read[QueryResponse](responseAs[String])
    }
    r.state shouldBe "SUCCEEDED"
    r.outcome shouldBe "ANSWERED"
    val answer = r.answer.get
    answer.claims should not be empty
    answer.claims.foreach(_.evidenceIds should not be empty)
    r.evidence.map(_.evidenceId) shouldBe answer.evidenceIds
    // Exactly one job, SUCCEEDED, pointing at the stored answer object whose hash is the answer's.
    val jobs = storedJobs(h)
    jobs.map(_.jobId) shouldBe Vector(r.jobId)
    val job = jobs.head
    job.state shouldBe QueryJobState.Succeeded
    val pointer = job.result.flatMap(_.answer).getOrElse(fail("no answer pointer"))
    val stored = h.world.stores.objects
      .get(ObjectRef(pointer.bucket, pointer.objectKey), None)
      .fold(e => fail(e.render), identity)
    stored.content.contentHash shouldBe pointer.contentHash
    Json.decode[AnswerResponse](stored.content.utf8) shouldBe Right(answer)
    job.result.flatMap(_.answerHash) shouldBe Some(StableIds.textHash(stored.content.utf8))
    // One idempotency record, holding the key HASH only.
    h.world.stores.dynamo.items(h.config.dynamodb.idempotencyTable).size shouldBe 1
  }

  // ---- 2. asynchronous path --------------------------------------------------------------------

  test("2 async: ASYNC answers 202 with a job reference; the job then holds the result") {
    val h = open(ServiceWorlds.known())
    var accepted: AcceptedResponse = null
    postQuery(queryBody(Priya, "ASYNC"), queryAuth, keyHeader(newKey())) ~> route(h) ~> check {
      status shouldBe StatusCodes.Accepted
      accepted = read[AcceptedResponse](responseAs[String])
      header("Location").map(_.value) shouldBe Some(s"/v1/jobs/${accepted.jobId}")
    }
    accepted.state shouldBe "ACCEPTED"
    accepted.pollAfterMillis should be > 0L
    awaitJob(h, accepted.jobId)(_("state").str == "SUCCEEDED")
    Get(s"/v1/jobs/${accepted.jobId}/result").withHeaders(readAuth) ~> route(h) ~> check {
      status shouldBe StatusCodes.OK
      read[QueryResponse](responseAs[String]).outcome shouldBe "ANSWERED"
    }
  }

  test("2 async: AUTO past the synchronous budget answers 202, and the job finishes later") {
    val h = open(ServiceWorlds.known(syncMs = 50, llmDelayMillis = 300L))
    var jobId = ""
    postQuery(queryBody(Priya), queryAuth, keyHeader(newKey())) ~> route(h) ~> check {
      status shouldBe StatusCodes.Accepted
      jobId = read[AcceptedResponse](responseAs[String]).jobId
    }
    awaitJob(h, jobId)(_("state").str == "SUCCEEDED")("result")("outcome").str shouldBe "ANSWERED"
  }

  // ---- 3. invalid JSON -------------------------------------------------------------------------

  test("3 invalid JSON: 400 INVALID_JSON, typed, and nothing is created or run") {
    val h = open(ServiceWorlds.known())
    Vector("{\"question\": ", "not json at all", "{\"question\":\"x\"} trailing").foreach { b =>
      postQuery(b, queryAuth, keyHeader(newKey())) ~> route(h) ~> check {
        withClue(b)(status shouldBe StatusCodes.BadRequest)
        typedError(h).code shouldBe "INVALID_JSON"
        responseAs[String] should not include b
      }
    }
    postQuery("[1,2,3]", queryAuth, keyHeader(newKey())) ~> route(h) ~> check {
      status shouldBe StatusCodes.BadRequest
      typedError(h).code shouldBe "VALIDATION_FAILED"
    }
    storedJobs(h) shouldBe empty
    h.world.stores.dynamo.items(h.config.dynamodb.idempotencyTable) shouldBe empty
    h.llm.calls.get shouldBe 0
  }

  // ---- 4. unsupported query constraint ---------------------------------------------------------

  test("4 unsupported constraint: 422 naming only the known constraint; unknown keys are 400") {
    val h = open(ServiceWorlds.known())
    val body = ujson.write(
      ujson.Obj(
        "question" -> "SECRET-QUESTION-TEXT-881",
        "constraints" -> ujson.Obj("yearFrom" -> 2019)
      )
    )
    postQuery(body, queryAuth, keyHeader(newKey())) ~> route(h) ~> check {
      status shouldBe StatusCodes.UnprocessableContent
      val e = typedError(h)
      e.code shouldBe "UNSUPPORTED_QUERY_CONSTRAINT"
      e.retryable shouldBe false
      e.message should include("yearFrom")
      responseAs[String] should not include "SECRET-QUESTION-TEXT-881"
    }
    val unknown = ujson.write(
      ujson.Obj("question" -> "q", "constraints" -> ujson.Obj("dropTablesNow" -> true))
    )
    postQuery(unknown, queryAuth, keyHeader(newKey())) ~> route(h) ~> check {
      status shouldBe StatusCodes.BadRequest
      typedError(h).code shouldBe "VALIDATION_FAILED"
      responseAs[String] should not include "dropTablesNow"
    }
    storedJobs(h) shouldBe empty
    h.llm.calls.get shouldBe 0
  }

  // ---- 5. missing evidence ---------------------------------------------------------------------

  test(
    "5 missing evidence: an unknown, unindexed or mismatched evidence ID is 404, never rebuilt"
  ) {
    val h = open(ServiceWorlds.known())
    val unknown = "ev:" + "a" * 64
    Get(s"/v1/evidence/$unknown").withHeaders(readAuth) ~> route(h) ~> check {
      status shouldBe StatusCodes.NotFound
      typedError(h).code shouldBe "EVIDENCE_NOT_FOUND"
    }
    // Answer one query so a real bundle and its index entries exist.
    var answer: AnswerResponse = null
    postQuery(queryBody(Priya), queryAuth, keyHeader(newKey())) ~> route(h) ~> check {
      answer = read[QueryResponse](responseAs[String]).answer.get
    }
    val d = h.config.dynamodb
    val index = new DynamoEvidenceIndexStore(d.evidenceIndexTable, h.world.stores.dynamo)
    val bundles = new DynamoEvidenceBundleStore(d.evidenceBundleTable, h.world.stores.dynamo)
    val bundle = bundles.byBundleId(answer.evidenceBundleId).toOption.flatten.get
    val prov = RuntimeProvenance
      .runtime(h.runtime, answer.queryId, Vector.empty, "tests.missing-evidence", "v1")
      .fold(e => fail(e), identity)
    // (a) an entry naming a bundle that was never stored: missing evidence.
    val orphanId = "ev:" + "b" * 64
    index
      .write(
        EvidenceIndex(
          EvidenceIndex.family.current,
          orphanId,
          "evb:" + "c" * 64,
          answer.queryId,
          EvidenceType.Metric,
          "2026-11-11T00:00:00Z",
          None,
          prov
        ),
        WriteCondition.IfAbsent
      )
      .isRight shouldBe true
    Get(s"/v1/evidence/$orphanId").withHeaders(readAuth) ~> route(h) ~> check {
      status shouldBe StatusCodes.NotFound
      typedError(h).code shouldBe "EVIDENCE_NOT_FOUND"
    }
    // (b) an entry naming the REAL bundle, for an ID that bundle does not hold.
    val notHeld = "ev:" + "d" * 64
    bundle.items.map(_.evidenceId) should not contain notHeld
    index
      .write(
        EvidenceIndex(
          EvidenceIndex.family.current,
          notHeld,
          bundle.bundleId,
          bundle.queryId,
          EvidenceType.Metric,
          "2026-11-11T00:00:00Z",
          None,
          prov
        ),
        WriteCondition.IfAbsent
      )
      .isRight shouldBe true
    Get(s"/v1/evidence/$notHeld").withHeaders(readAuth) ~> route(h) ~> check {
      status shouldBe StatusCodes.NotFound
      typedError(h).code shouldBe "EVIDENCE_NOT_FOUND"
    }
  }

  test("5 missing evidence: a question the known graph cannot answer abstains, a successful job") {
    // Every known-graph edge is a 2024 work, so 2019 holds no graph evidence at all.
    val h = open(ServiceWorlds.known())
    postQuery(
      queryBody("Who has the most distinct coauthors in 2019?"),
      queryAuth,
      keyHeader(newKey())
    ) ~>
      route(h) ~> check {
        withClue(responseAs[String])(status shouldBe StatusCodes.OK)
        val r = read[QueryResponse](responseAs[String])
        r.state shouldBe "SUCCEEDED"
        r.outcome shouldBe "ABSTAINED_EVIDENCE"
        r.answer shouldBe None
        r.evidence shouldBe empty
        r.notes.exists(_.contains("nothing is claimed")) shouldBe true
      }
  }

  // ---- 6. idempotent repeated request ----------------------------------------------------------

  test("6 idempotent: the same key and body replay the same job, without running again") {
    val h = open(ServiceWorlds.known())
    val key = newKey()
    var first: QueryResponse = null
    postQuery(queryBody(Priya), queryAuth, keyHeader(key)) ~> route(h) ~> check {
      status shouldBe StatusCodes.OK
      header(ApiRoutesReplayed) shouldBe None
      first = read[QueryResponse](responseAs[String])
    }
    val plannedOnce = planned(h)
    plannedOnce shouldBe 1
    // The same JSON with another key order and spacing: the same canonical request.
    val reordered = s"""{ "mode" : "AUTO",   "question" : ${ujson.write(ujson.Str(Priya))} }"""
    Vector(queryBody(Priya), reordered).foreach { b =>
      postQuery(b, queryAuth, keyHeader(key.toUpperCase)) ~> route(h) ~> check {
        status shouldBe StatusCodes.OK
        header(ApiRoutesReplayed).map(_.value) shouldBe Some("true")
        val again = read[QueryResponse](responseAs[String])
        again.queryId shouldBe first.queryId
        again.jobId shouldBe first.jobId
        again.answer shouldBe first.answer
      }
    }
    planned(h) shouldBe plannedOnce
    storedJobs(h).map(_.jobId) shouldBe Vector(first.jobId)
    h.world.stores.dynamo.items(h.config.dynamodb.idempotencyTable).size shouldBe 1
    // The stored record holds the key hash, never the key.
    persistedTexts(h).foreach((where, t) => withClue(where)(t.toLowerCase should not include key))
  }

  private val ApiRoutesReplayed = "Idempotent-Replayed"

  // ---- 7. timeout and downstream failure -------------------------------------------------------

  test("7 timeout: a job past its deadline is FAILED with TIMED_OUT, and its result is 504") {
    val h = open(ServiceWorlds.known(syncMs = 50, jobMs = 250, llmDelayMillis = 600L))
    var jobId = ""
    postQuery(queryBody(Priya), queryAuth, keyHeader(newKey())) ~> route(h) ~> check {
      status shouldBe StatusCodes.Accepted
      jobId = read[AcceptedResponse](responseAs[String]).jobId
    }
    val job = awaitJob(h, jobId)(_("state").str == "FAILED")
    job("error")("code").str shouldBe "TIMED_OUT"
    job("error")("retryable").bool shouldBe true
    Get(s"/v1/jobs/$jobId/result").withHeaders(readAuth) ~> route(h) ~> check {
      status shouldBe StatusCodes.GatewayTimeout
      val e = typedError(h)
      e.code shouldBe "TIMED_OUT"
      e.retryable shouldBe true
    }
    // The stored job is FAILED / TIMED_OUT with no answer.
    // The store write can land just after the route reports FAILED, so wait (bounded) for a
    // terminal stored record before asserting its state.
    val storedDeadline = System.currentTimeMillis() + 10000L
    def storedNow = storedJobs(h).find(_.jobId == jobId)
    while (
      System.currentTimeMillis() < storedDeadline &&
      !storedNow.exists(_.state.terminal)
    ) Thread.sleep(40L)
    val stored = withClue(s"stored job did not reach a terminal state in time: $storedNow ") {
      storedNow.get
    }
    stored.state shouldBe QueryJobState.Failed
    stored.error.map(_.code) shouldBe Some(QueryJobErrorCode.TimedOut)
    stored.result.flatMap(_.answer) shouldBe None
  }

  test("7 timeout: a slow neighbourhood read is bounded by its route timeout with 504") {
    val settings = ServiceSettings.default.copy(timeouts =
      RouteTimeouts.default.copy(graphNeighborsMillis = 200L)
    )
    val h = open(ServiceWorlds.known(settings = settings))
    h.graph.slow = Set(scholarchain.core.ports.GraphQueryName.CoauthorsOfResearcher)
    h.graph.slowMillis = 1500L
    val started = System.nanoTime()
    Get(s"/v1/graph/nodes/${K.R3}/neighbors").withHeaders(readAuth) ~> route(h) ~> check {
      status shouldBe StatusCodes.GatewayTimeout
      typedError(h).code shouldBe "TIMED_OUT"
    }
    ((System.nanoTime() - started) / 1000000L) should be < 1400L
  }

  test("7 downstream failure: an unavailable store is 503 retryable with Retry-After, typed") {
    val h = open(ServiceWorlds.known())
    h.dynamo.failingTables.set(Set(h.config.dynamodb.queryJobTable))
    postQuery(queryBody(Priya), queryAuth, keyHeader(newKey())) ~> route(h) ~> check {
      status shouldBe StatusCodes.ServiceUnavailable
      val e = typedError(h)
      e.code shouldBe "DOWNSTREAM_UNAVAILABLE"
      e.retryable shouldBe true
      header("Retry-After") should not be empty
    }
    h.llm.calls.get shouldBe 0
    h.dynamo.failingTables.set(Set(h.config.dynamodb.evidenceIndexTable))
    Get(s"/v1/evidence/${"ev:" + "e" * 64}").withHeaders(readAuth) ~> route(h) ~> check {
      status shouldBe StatusCodes.ServiceUnavailable
      typedError(h).code shouldBe "DOWNSTREAM_UNAVAILABLE"
    }
    h.dynamo.failingTables.set(Set.empty)
    h.graph.failing = true
    Get(s"/v1/graph/nodes/${K.R3}").withHeaders(readAuth) ~> route(h) ~> check {
      status shouldBe StatusCodes.ServiceUnavailable
      typedError(h).code shouldBe "DOWNSTREAM_UNAVAILABLE"
    }
    h.graph.failing = false
    h.objects.failing = true
    Get(s"/v1/explain/${"qry-00000000-0000-4000-8000-000000000777"}")
      .withHeaders(readAuth) ~> route(h) ~> check {
      status shouldBe StatusCodes.ServiceUnavailable
      typedError(h).code shouldBe "DOWNSTREAM_UNAVAILABLE"
    }
  }

  // ---- 8. unauthorized request -----------------------------------------------------------------

  test("8 unauthorized: no or a wrong token is 401 with a challenge; the read token cannot query") {
    val h = open(ServiceWorlds.known())
    val wrong = bearer(ServiceWorlds.generatedToken())
    Vector(Seq.empty[HttpHeader], Seq(wrong)).foreach { auth =>
      postQuery(queryBody(Priya), (auth :+ keyHeader(newKey()))*) ~> route(h) ~> check {
        status shouldBe StatusCodes.Unauthorized
        typedError(h).code shouldBe "UNAUTHENTICATED"
        header("WWW-Authenticate").map(_.value) shouldBe Some("Bearer realm=\"scholarchain\"")
      }
      Get(s"/v1/graph/nodes/${K.R3}").withHeaders(auth.toList) ~> route(h) ~> check {
        status shouldBe StatusCodes.Unauthorized
      }
    }
    postQuery(queryBody(Priya), readAuth, keyHeader(newKey())) ~> route(h) ~> check {
      status shouldBe StatusCodes.Forbidden
      typedError(h).code shouldBe "FORBIDDEN"
    }
    Get(s"/v1/graph/nodes/${K.R3}").withHeaders(readAuth) ~> route(h) ~> check {
      status shouldBe StatusCodes.OK
    }
    storedJobs(h) shouldBe empty
    h.llm.calls.get shouldBe 0
  }

  // ---- 9. health vs readiness ------------------------------------------------------------------

  test("9 health vs readiness: liveness calls nothing; readiness fails with a failing dependency") {
    val h = open(ServiceWorlds.known())
    Get("/readyz") ~> route(h) ~> check {
      status shouldBe StatusCodes.OK
      val r = read[ReadinessResponse](responseAs[String])
      r.status shouldBe "ready"
      r.checks.map(_.status).toSet.subsetOf(Set("ok", "not-probed")) shouldBe true
      assertNoLeak(h, responseAs[String])
    }
    // Every dependency down.
    h.dynamo.failingTables.set(tables(h).toSet)
    h.graph.failing = true
    h.objects.failing = true
    val before = (h.dynamo.calls.get, h.graph.reads.get, h.objects.calls.get, h.llm.calls.get)
    (1 to 3).foreach { _ =>
      Get("/healthz") ~> route(h) ~> check {
        status shouldBe StatusCodes.OK
        read[HealthResponse](responseAs[String]).status shouldBe "ok"
      }
    }
    (h.dynamo.calls.get, h.graph.reads.get, h.objects.calls.get, h.llm.calls.get) shouldBe before
    Get("/readyz") ~> route(h) ~> check {
      status shouldBe StatusCodes.ServiceUnavailable
      val raw = responseAs[String]
      val f = read[ReadinessFailure](raw)
      f.code shouldBe "NOT_READY"
      f.retryable shouldBe true
      header("X-Trace-Id").map(_.value) shouldBe Some(f.traceId)
      f.checks.find(_.name == "query-jobs").map(_.status) shouldBe Some("failed")
      f.checks.find(_.name == "graph").map(_.status) shouldBe Some("failed")
      assertNoLeak(h, raw)
    }
  }

  // ---- 10. full query-to-evidence lifecycle ----------------------------------------------------

  test("10 lifecycle: query -> every evidence link -> explain, over the known graph") {
    val h = open(ServiceWorlds.known())
    var r: QueryResponse = null
    postQuery(
      queryBody("What is the shortest path between Mira Okafor and Lena Fischer?"),
      queryAuth,
      keyHeader(newKey())
    ) ~> route(h) ~> check {
      status shouldBe StatusCodes.OK
      r = read[QueryResponse](responseAs[String])
    }
    r.outcome shouldBe "ANSWERED"
    r.evidence should not be empty
    r.evidence.foreach { l =>
      Get(l.href).withHeaders(readAuth) ~> route(h) ~> check {
        withClue(l.href)(status shouldBe StatusCodes.OK)
        val e = read[EvidenceResponse](responseAs[String])
        e.evidenceId shouldBe l.evidenceId
        e.bundleId shouldBe r.answer.get.evidenceBundleId
      }
    }
    Get(r.links.explain).withHeaders(readAuth) ~> route(h) ~> check {
      status shouldBe StatusCodes.OK
      val x = read[ExplainResponse](responseAs[String])
      x.evidenceBundleId shouldBe Some(r.answer.get.evidenceBundleId)
      x.resolvedResearcherIds.toSet shouldBe Set(K.R1, K.R5)
    }
    Get(r.links.result).withHeaders(readAuth) ~> route(h) ~> check {
      status shouldBe StatusCodes.OK
      read[QueryResponse](responseAs[String]).answer shouldBe r.answer
    }
  }
}
