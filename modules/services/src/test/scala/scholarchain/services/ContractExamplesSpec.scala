package scholarchain.services

import org.apache.pekko.http.scaladsl.model.*
import org.scalatest.wordspec.AnyWordSpec
import scholarchain.rag.runtime.RuntimeFixtures
import scholarchain.services.api.*
import scholarchain.services.app.GraphExplorer
import upickle.default.{ReadWriter, read, write}

/**
 * The gate "request and response examples match contract tests": every example body under
 * `src/test/resources/examples` (1) decodes into its contract type, with every embedded core record
 * validated by its core codec, (2) re-encodes to the same JSON, and (3) has the same field
 * structure as the body the live route returns for the same kind of request.
 */
final class ContractExamplesSpec extends AnyWordSpec with ApiSpecSupport {

  private def example(name: String): String = {
    val in = getClass.getResourceAsStream(s"/examples/$name")
    require(in != null, s"missing example $name")
    try new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)
    finally in.close()
  }

  private def roundTrips[A: ReadWriter](name: String): A = {
    val raw = example(name)
    val decoded = read[A](raw)
    withClue(s"$name re-encodes to itself: ") {
      ujson.read(write(decoded)) shouldBe ujson.read(raw)
    }
    decoded
  }

  /** Fields whose values are maps with data-dependent keys: compared as objects only. */
  private val mapFields = Set(
    "promptVersions",
    "modelVersions",
    "metricVersions",
    "stageLatencyMillis",
    "verificationCounts",
    "properties"
  )

  /**
   * The field structure: object keys, recursively; arrays by their first element; null matches all.
   */
  private def sameShape(path: String, a: ujson.Value, b: ujson.Value): Unit = (a, b) match {
    case (ujson.Null, _) | (_, ujson.Null) => ()
    case (_: ujson.Obj, _: ujson.Obj) if mapFields.contains(path.split('.').last) => ()
    case (x: ujson.Obj, y: ujson.Obj) =>
      withClue(s"keys at $path: ") { x.value.keySet shouldBe y.value.keySet }
      x.value.keys.foreach(k => sameShape(s"$path.$k", x(k), y(k)))
    case (x: ujson.Arr, y: ujson.Arr) =>
      (x.value.headOption, y.value.headOption) match {
        case (Some(p), Some(q)) => sameShape(s"$path[]", p, q)
        case _ => ()
      }
    case (_: ujson.Str, _: ujson.Str) | (_: ujson.Num, _: ujson.Num) |
        (_: ujson.Bool, _: ujson.Bool) =>
      ()
    case _ => fail(s"different JSON kinds at $path")
  }

  private def matchesLive(name: String, live: String): Unit =
    sameShape("$", ujson.read(example(name)), ujson.read(live))

  "the request examples" should {
    "parse as the contract says and be answered with the documented statuses" in {
      val h = open()
      QueryRequest.parse(example("query-request.json"), 2000).map(_.mode) shouldBe Right(
        SubmitMode.Auto
      )
      QueryRequest.parse(example("query-request-async.json"), 2000).map(_.mode) shouldBe Right(
        SubmitMode.Async
      )
      QueryRequest
        .parse(example("query-request-unsupported-constraint.json"), 2000)
        .left
        .map(_.code) shouldBe
        Left(ApiErrorCode.UnsupportedQueryConstraint)
      var answered = ""
      var accepted = ""
      postQuery(example("query-request.json"), queryAuth, keyHeader(newKey())) ~>
        h.composition.routes.route ~> check {
          status shouldBe StatusCodes.OK
          answered = responseAs[String]
        }
      postQuery(example("query-request-async.json"), queryAuth, keyHeader(newKey())) ~>
        h.composition.routes.route ~> check {
          status shouldBe StatusCodes.Accepted
          accepted = responseAs[String]
        }
      postQuery(
        example("query-request-unsupported-constraint.json"),
        queryAuth,
        keyHeader(newKey())
      ) ~>
        h.composition.routes.route ~> check {
          status shouldBe StatusCodes.UnprocessableContent
          matchesLive("error.json", responseAs[String])
        }
      matchesLive("query-response-answered.json", answered)
      matchesLive("query-accepted.json", accepted)
      val jobId = ujson.read(accepted)("jobId").str
      awaitJob(h, jobId)(_("state").str == "SUCCEEDED")
      Get(s"/v1/jobs/$jobId").withHeaders(readAuth) ~> h.composition.routes.route ~> check {
        matchesLive("job-succeeded.json", responseAs[String])
      }
    }
  }

  "the response examples" should {
    "decode into their contract types and re-encode unchanged" in {
      val answered = roundTrips[QueryResponse]("query-response-answered.json")
      answered.answer.map(_.evidenceIds) shouldBe Some(answered.evidence.map(_.evidenceId))
      roundTrips[AcceptedResponse]("query-accepted.json").links shouldBe
        Links.of(
          "qry-6f1c2d3e-4a5b-4c6d-8e7f-9a0b1c2d3e4f",
          "job-3c9a1f0e-7b2d-4e5f-9a8b-1c2d3e4f5a6b"
        )
      roundTrips[JobView]("job-succeeded.json").result.map(_.outcome) shouldBe Some("ANSWERED")
      roundTrips[JobView]("job-failed-timed-out.json").error.map(_.code) shouldBe Some("TIMED_OUT")
      val e = roundTrips[ErrorBody]("error.json")
      ApiErrorCode.fromWire(e.code).map(_.status) shouldBe Some(409)
      roundTrips[EvidenceResponse]("evidence.json").graphPath.map(_.size) shouldBe Some(3)
      roundTrips[GraphNodeResponse]("graph-node.json")
      val n = roundTrips[NeighborsResponse]("graph-neighbors.json")
      n.nextCursor shouldBe Some(GraphExplorer.encodeCursor(n.windowId, n.items.last.nodeId))
      val x = roundTrips[ExplainResponse]("explain.json")
      x.counters.shownClaims shouldBe x.claims.count(_.action.shown)
      roundTrips[HealthResponse]("health.json")
      roundTrips[ReadinessResponse]("readiness.json")
      roundTrips[ReadinessFailure]("readiness-failure.json")
      // A readiness failure is also a typed error body.
      read[ErrorBody](example("readiness-failure.json")).code shouldBe "NOT_READY"
    }

    "have the structure of the live responses of every read route" in {
      val h = open()
      val r = h.composition.routes.route
      var result: ujson.Value = ujson.Null
      postQuery(example("query-request.json"), queryAuth, keyHeader(newKey())) ~> r ~> check {
        result = bodyJson
      }
      val evidenceId = result("answer")("evidenceIds").arr.head.str
      Get(s"/v1/evidence/$evidenceId").withHeaders(readAuth) ~> r ~> check {
        status shouldBe StatusCodes.OK
        matchesLive("evidence.json", responseAs[String])
      }
      Get(s"/v1/explain/${result("queryId").str}").withHeaders(readAuth) ~> r ~> check {
        status shouldBe StatusCodes.OK
        matchesLive("explain.json", responseAs[String])
      }
      Get(s"/v1/graph/nodes/${RuntimeFixtures.Ada}").withHeaders(readAuth) ~> r ~> check {
        matchesLive("graph-node.json", responseAs[String])
      }
      Get(s"/v1/graph/nodes/${RuntimeFixtures.Ada}/neighbors?limit=2")
        .withHeaders(readAuth) ~> r ~> check {
        matchesLive("graph-neighbors.json", responseAs[String])
      }
      Get("/healthz") ~> r ~> check(matchesLive("health.json", responseAs[String]))
      Get("/readyz") ~> r ~> check(matchesLive("readiness.json", responseAs[String]))
      Get("/v1/jobs/job-00000000-0000-4000-8000-000000000001").withHeaders(readAuth) ~> r ~> check {
        matchesLive("error.json", responseAs[String])
      }
      h.dynamo.failingTables.set(Set(TestWorld.baseConfig.dynamodb.queryJobTable))
      Get("/readyz") ~> r ~> check(matchesLive("readiness-failure.json", responseAs[String]))
    }
  }
}
