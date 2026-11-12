package scholarchain.services

import org.apache.pekko.http.scaladsl.model.*
import org.scalatest.wordspec.AnyWordSpec
import scholarchain.rag.runtime.RuntimeFixtures
import scholarchain.services.app.GraphExplorer

/**
 * The read APIs through the HTTP surface: evidence, graph exploration, explain, health, readiness
 * and metrics; and the full query-to-evidence lifecycle over bounded fixtures.
 */
final class ReadApiSpec extends AnyWordSpec with ApiSpecSupport {

  private val adaQuestion = "How many coauthors does Ada Lovelace have?"

  /** Every object key anywhere in a JSON value. */
  private def keys(v: ujson.Value): Vector[String] = v match {
    case o: ujson.Obj => o.value.keys.toVector ++ o.value.values.toVector.flatMap(keys)
    case a: ujson.Arr => a.value.toVector.flatMap(keys)
    case _ => Vector.empty
  }

  private def answered(h: TestWorld.Harness, mode: String = "AUTO"): ujson.Value = {
    var b: ujson.Value = ujson.Null
    postQuery(queryBody(adaQuestion, mode), queryAuth, keyHeader(newKey())) ~>
      h.composition.routes.route ~> check {
        b = bodyJson
      }
    if (mode == "ASYNC") {
      val jobId = b("jobId").str
      awaitJob(h, jobId)(_("state").str == "SUCCEEDED")
      Get(s"/v1/jobs/$jobId/result").withHeaders(readAuth) ~> h.composition.routes.route ~> check {
        status shouldBe StatusCodes.OK
        b = bodyJson
      }
    }
    b
  }

  "the full query-to-evidence lifecycle" should {
    "go from POST /v1/query to an evidence-backed answer, its evidence and its explanation" in {
      val h = open()
      val result = answered(h, "ASYNC")
      result("outcome").str shouldBe "ANSWERED"
      val answer = result("answer")
      val bundleId = answer("evidenceBundleId").str
      val evidenceIds = answer("evidenceIds").arr.map(_.str).toVector
      evidenceIds should not be empty
      // Every evidence link of the answer resolves to the item of the persisted bundle.
      result("evidence").arr.foreach { link =>
        Get(link("href").str).withHeaders(readAuth) ~> h.composition.routes.route ~> check {
          status shouldBe StatusCodes.OK
          val e = bodyJson
          e("evidenceId").str shouldBe link("evidenceId").str
          e("bundleId").str shouldBe bundleId
          e("queryId").str shouldBe result("queryId").str
          e("provenance")("sources").arr should not be empty
          e("sourceRecords") shouldBe e("provenance")("sources")
          e("scoreMeaning").str should include("[0, 1]")
        }
      }
      // The independently stored bundle holds exactly these items.
      val stored = h.composition.queries.readJob(result("jobId").str).toOption.get
      stored.result.flatMap(_.evidenceBundleId) shouldBe Some(bundleId)
      Get(s"/v1/explain/${result("queryId").str}").withHeaders(readAuth) ~>
        h.composition.routes.route ~> check {
          status shouldBe StatusCodes.OK
          val x = bodyJson
          x("outcome").str shouldBe "ANSWERED"
          x("evidenceBundleId").str shouldBe bundleId
          evidenceIds.toSet.subsetOf(x("evidenceIds").arr.map(_.str).toSet) shouldBe true
          x("plan")("operations").arr should not be empty
          val stages = x("stagesExecuted").arr.map(_.str).toVector
          stages.head shouldBe "QUERY_PLANNER"
          stages.last shouldBe "AUDIT"
          x("scoreComponentsAvailable").bool shouldBe true
          x("scoreComponents").arr.map(_("evidenceId").str).toSet shouldBe
            x("evidenceIds").arr.map(_.str).toSet
          x("counters")("shownClaims").num.toInt shouldBe answer("claims").arr.size
          x("claims").arr.foreach(c => c("claimTextHash").str should startWith("sha256:"))
          x("promptVersions").obj should not be empty
          x("modelVersions").obj should not be empty
          // No hidden reasoning and no model or claim text: no field named for it, no claim text.
          val raw = responseAs[String]
          keys(x).toSet.intersect(
            Set("text", "reasoning", "draft", "chainOfThought", "thoughts")
          ) shouldBe
            Set.empty
          answer("claims").arr.foreach(c => raw should not include c("text").str)
          x("notes").arr.map(_.str).mkString(" ") should include("does not re-verify")
        }
    }
  }

  "GET /v1/evidence/{evidenceId}" should {
    "answer 404 for an evidence ID no persisted bundle holds, and 400 for a malformed one" in {
      val h = open()
      Get("/v1/evidence/ev:" + "ab" * 32)
        .withHeaders(readAuth) ~> h.composition.routes.route ~> check {
        status shouldBe StatusCodes.NotFound
        errorBody().code shouldBe "EVIDENCE_NOT_FOUND"
      }
      Get("/v1/evidence/not-an-evidence-id").withHeaders(
        readAuth
      ) ~> h.composition.routes.route ~> check {
        status shouldBe StatusCodes.BadRequest
        errorBody().code shouldBe "INVALID_ID"
      }
    }

    "map an unavailable index to 503" in {
      val h = open()
      h.dynamo.failingTables.set(Set(TestWorld.baseConfig.dynamodb.evidenceIndexTable))
      Get("/v1/evidence/ev:" + "cd" * 32)
        .withHeaders(readAuth) ~> h.composition.routes.route ~> check {
        status shouldBe StatusCodes.ServiceUnavailable
        errorBody().code shouldBe "DOWNSTREAM_UNAVAILABLE"
      }
    }
  }

  "GET /v1/explain/{queryId}" should {
    "answer 404 for a query with no persisted audit" in {
      val h = open()
      Get("/v1/explain/qry-00000000-0000-4000-8000-000000000999").withHeaders(readAuth) ~>
        h.composition.routes.route ~> check {
          status shouldBe StatusCodes.NotFound
          errorBody().code shouldBe "QUERY_NOT_FOUND"
        }
    }
  }

  "GET /v1/graph/nodes/{nodeId}" should {
    "return the node row of the reviewed template, 404 for an unknown node, 400 for a non-ID" in {
      val h = open()
      Get(s"/v1/graph/nodes/${RuntimeFixtures.Ada}").withHeaders(readAuth) ~>
        h.composition.routes.route ~> check {
          status shouldBe StatusCodes.OK
          val b = bodyJson
          b("nodeType").str shouldBe "Researcher"
          b("properties")("nodeLabel").str shouldBe "Researcher"
          b("neighbors").str shouldBe s"/v1/graph/nodes/${RuntimeFixtures.Ada}/neighbors"
        }
      // A DBLP work ID holds '/', sent percent-encoded; it reaches the store as one ID.
      Get("/v1/graph/nodes/dblp:conf%2Fexample%2FCarberryE24").withHeaders(readAuth) ~>
        h.composition.routes.route ~> check {
          status shouldBe StatusCodes.NotFound
          errorBody().code shouldBe "NODE_NOT_FOUND"
        }
      Get("/v1/graph/nodes/MATCH%20(n)%20RETURN%20n").withHeaders(readAuth) ~>
        h.composition.routes.route ~> check {
          status shouldBe StatusCodes.BadRequest
          errorBody().code shouldBe "INVALID_ID"
        }
    }

    "map a failing graph store to 503" in {
      val h = open()
      h.graph.failing = true
      Get(s"/v1/graph/nodes/${RuntimeFixtures.Ada}").withHeaders(readAuth) ~>
        h.composition.routes.route ~> check {
          status shouldBe StatusCodes.ServiceUnavailable
          errorBody().code shouldBe "DOWNSTREAM_UNAVAILABLE"
        }
    }
  }

  "GET /v1/graph/nodes/{nodeId}/neighbors" should {
    "page the bounded neighbourhood in coauthor-ID order with an opaque cursor" in {
      val h = open()
      // Independent expectation: the fixture IDs in plain string order (they are ASCII).
      val expected = TestWorld.adaCoauthors.sorted
      val base = s"/v1/graph/nodes/${RuntimeFixtures.Ada}/neighbors"
      var cursor: Option[String] = None
      var seen = Vector.empty[String]
      var pages = 0
      var more = true
      while (more) {
        val uri = base + "?limit=3" + cursor.fold("")(c => s"&cursor=$c")
        Get(uri).withHeaders(readAuth) ~> h.composition.routes.route ~> check {
          status shouldBe StatusCodes.OK
          val b = bodyJson
          b("depth").num.toInt shouldBe 1
          b("edgeTypes").arr.map(_.str).toVector shouldBe Vector("COAUTHORED_WITH")
          b("windowId").str shouldBe TestWorld.runtime.defaultWindowId
          b("scanTruncated").bool shouldBe false
          val items = b("items").arr.map(_("nodeId").str).toVector
          items.size should be <= 3
          seen ++= items
          cursor = b("nextCursor").strOpt
          responseAs[String] should not include "evidencePointer"
          responseAs[String] should not include "s3://"
        }
        pages += 1
        more = cursor.isDefined
      }
      seen shouldBe expected
      pages shouldBe 3
    }

    "refuse unbounded or unsupported requests" in {
      val h = open()
      val base = s"/v1/graph/nodes/${RuntimeFixtures.Ada}/neighbors"
      val otherWindowCursor = GraphExplorer.encodeCursor("range-2000-2001", RuntimeFixtures.Grace)
      val cases = Vector(
        s"$base?depth=2" -> (422, "UNSUPPORTED_GRAPH_REQUEST"),
        s"$base?depth=0" -> (400, "VALIDATION_FAILED"),
        s"$base?edgeTypes=AUTHORED" -> (400, "VALIDATION_FAILED"),
        s"$base?limit=51" -> (400, "VALIDATION_FAILED"),
        s"$base?limit=0" -> (400, "VALIDATION_FAILED"),
        s"$base?limit=abc" -> (400, "VALIDATION_FAILED"),
        s"$base?cursor=%25%25%25" -> (400, "VALIDATION_FAILED"),
        s"$base?cursor=$otherWindowCursor" -> (400, "VALIDATION_FAILED"),
        s"$base?windowId=1999" -> (400, "VALIDATION_FAILED"),
        s"$base?limit=2&limit=3" -> (400, "VALIDATION_FAILED"),
        s"$base?query=MATCH" -> (400, "VALIDATION_FAILED"),
        "/v1/graph/nodes/dblp:conf%2Fx%2FY24/neighbors" -> (422, "UNSUPPORTED_GRAPH_REQUEST")
      )
      cases.foreach { case (uri, (code, wire)) =>
        Get(uri).withHeaders(readAuth) ~> h.composition.routes.route ~> check {
          withClue(uri) {
            status.intValue shouldBe code
            errorBody().code shouldBe wire
          }
        }
      }
    }
  }

  "health and readiness" should {
    "keep liveness free of dependency calls, and readiness tied to every downstream" in {
      val h = open()
      Get("/readyz") ~> h.composition.routes.route ~> check {
        status shouldBe StatusCodes.OK
        val b = bodyJson
        b("status").str shouldBe "ready"
        b("checks").arr.map(_("name").str).toSet should contain allOf (
          "graph",
          "query-jobs",
          "idempotency",
          "evidence-bundles",
          "evidence-index",
          "result-objects"
        )
      }
      h.dynamo.failingTables.set(Set(TestWorld.baseConfig.dynamodb.queryJobTable))
      val before = h.dynamo.calls.get()
      Get("/healthz") ~> h.composition.routes.route ~> check {
        status shouldBe StatusCodes.OK
        responseAs[String] shouldBe "{\"status\":\"ok\"}"
      }
      h.dynamo.calls.get() shouldBe before
      Get("/readyz") ~> h.composition.routes.route ~> check {
        status shouldBe StatusCodes.ServiceUnavailable
        val raw = responseAs[String]
        assertNoLeak(raw)
        val b = ujson.read(raw)
        b("code").str shouldBe "NOT_READY"
        b("retryable").bool shouldBe true
        b("requestId").str shouldBe header("X-Request-Id").get.value
        val jobsCheck = b("checks").arr.find(_("name").str == "query-jobs").get
        jobsCheck("status").str shouldBe "failed"
      }
      h.dynamo.calls.get() should be > before
    }
  }

  "GET /metrics" should {
    "need the read scope and expose plain counters by route template, no secret or user text" in {
      val h = open()
      val result = answered(h)
      Get("/metrics") ~> h.composition.routes.route ~> check {
        status shouldBe StatusCodes.Unauthorized
      }
      Get("/metrics").withHeaders(readAuth) ~> h.composition.routes.route ~> check {
        status shouldBe StatusCodes.OK
        val text = responseAs[String]
        text should include(
          "scholarchain_http_requests_total{route=\"/v1/query\",status=\"200\"} 1"
        )
        text should include("scholarchain_breaker_state{downstream=\"query-jobs\"} 0")
        text should include(
          "scholarchain_http_request_duration_ms_bucket{route=\"/v1/query\",le=\"+Inf\"} 1"
        )
        assertNoLeak(text)
        text should not include "Ada"
        text should not include result("queryId").str
        text should not include result("jobId").str
      }
    }
  }
}
