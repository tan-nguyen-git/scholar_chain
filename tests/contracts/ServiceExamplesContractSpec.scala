package scholarchain.contracts

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path, Paths}

import scala.jdk.CollectionConverters.*

import org.apache.pekko.http.scaladsl.model.*
import org.scalatest.funsuite.AnyFunSuite
import scholarchain.core.ids.IdKind
import scholarchain.endtoend.{ServiceRouteSupport, ServiceWorlds}
import scholarchain.endtoend.RuntimeWorlds.Known
import scholarchain.endtoend.ServiceWorlds.Harness
import scholarchain.services.api.*
import upickle.default.{ReadWriter, read, write}

/**
 * REQUEST AND RESPONSE EXAMPLES AGAINST THE CONTRACT AND THE LIVE SERVICE (stage S12, Phase 10 step
 * f; spec gate "request and response examples match contract tests").
 *
 * The examples are service-engineer's files under `modules/services/src/test/resources/examples`,
 * read here from the REPOSITORY PATH (not copied, not from the classpath), so a file added there
 * without a contract is caught. Each one:
 *   1. is listed in [[Contracts]] (an example with no contract type fails);
 *   2. decodes with the production codec of its contract type (core codecs validate every embedded
 *      core record) and re-encodes to the same JSON;
 *   3. has the same field structure as a body the LIVE composed service returns over the known
 *      graph for the same kind of request (key sets equal at every object level, both ways);
 *   4. holds well-formed stable identifiers wherever a field names one.
 * Request examples are sent to the live service and must get their documented status.
 */
final class ServiceExamplesContractSpec extends AnyFunSuite with ServiceRouteSupport {
  private val K = Known.K

  /** The examples directory, found by walking up from the working directory to the repository. */
  private val examplesDir: Path = {
    val rel = Paths.get("modules", "services", "src", "test", "resources", "examples")
    Iterator
      .iterate(Paths.get("").toAbsolutePath.normalize)(_.getParent)
      .takeWhile(_ != null)
      .map(_.resolve(rel))
      .find(p => Files.isDirectory(p))
      .getOrElse(throw new AssertionError(s"no $rel above the working directory"))
  }

  private def example(name: String): String =
    new String(Files.readAllBytes(examplesDir.resolve(name)), UTF_8)

  private def exampleFiles: Vector[String] =
    Files.list(examplesDir).iterator.asScala.toVector.map(_.getFileName.toString).sorted

  /** Example file -> the decode-and-re-encode check of its contract type. */
  private def roundTrip[A: ReadWriter](name: String): Unit = {
    val raw = example(name)
    val decoded = read[A](raw)
    withClue(s"$name re-encodes to itself: ")(ujson.read(write(decoded)) shouldBe ujson.read(raw))
  }

  private val Contracts: Map[String, String => Unit] = Map(
    "query-request.json" -> (n => requestDecodes(n)),
    "query-request-async.json" -> (n => requestDecodes(n)),
    "query-request-unsupported-constraint.json" -> (n => requestDecodes(n)),
    "query-response-answered.json" -> (n => roundTrip[QueryResponse](n)),
    "query-accepted.json" -> (n => roundTrip[AcceptedResponse](n)),
    "job-succeeded.json" -> (n => roundTrip[JobView](n)),
    "job-failed-timed-out.json" -> (n => roundTrip[JobView](n)),
    "error.json" -> (n => roundTrip[ErrorBody](n)),
    "evidence.json" -> (n => roundTrip[EvidenceResponse](n)),
    "explain.json" -> (n => roundTrip[ExplainResponse](n)),
    "graph-node.json" -> (n => roundTrip[GraphNodeResponse](n)),
    "graph-neighbors.json" -> (n => roundTrip[NeighborsResponse](n)),
    "health.json" -> (n => roundTrip[HealthResponse](n)),
    "readiness.json" -> (n => roundTrip[ReadinessResponse](n)),
    "readiness-failure.json" -> (n => roundTrip[ReadinessFailure](n))
  )

  /** A request example is a JSON object whose keys are the request contract's fields. */
  private def requestDecodes(name: String): Unit = {
    val o = ujson.read(example(name)).obj
    o.keySet.toSet.subsetOf(QueryRequest.Fields.toSet) shouldBe true
    o.get("question").map(_.str) should not be empty
  }

  /** Fields whose values are maps with data-dependent keys: compared as objects only. */
  private val MapFields = Set(
    "promptVersions",
    "modelVersions",
    "metricVersions",
    "stageLatencyMillis",
    "verificationCounts",
    "properties"
  )

  /** Structure problems: key sets at every object level (both ways), kinds, arrays elementwise. */
  private def shapeProblems(path: String, ex: ujson.Value, live: ujson.Value): Vector[String] =
    (ex, live) match {
      case (ujson.Null, _) | (_, ujson.Null) => Vector.empty
      case (_: ujson.Obj, _: ujson.Obj) if MapFields.contains(path.split('.').last) => Vector.empty
      case (x: ujson.Obj, y: ujson.Obj) =>
        val a = x.value.keySet.toSet
        val b = y.value.keySet.toSet
        (if (a == b) Vector.empty
         else Vector(s"$path: example-only keys ${a -- b}, live-only keys ${b -- a}")) ++
          (a intersect b).toVector.sorted.flatMap(k => shapeProblems(s"$path.$k", x(k), y(k)))
      case (x: ujson.Arr, y: ujson.Arr) =>
        y.value.headOption.toVector.flatMap(first =>
          x.value.toVector.zipWithIndex.flatMap((e, i) => shapeProblems(s"$path[$i]", e, first))
        )
      case (_: ujson.Str, _: ujson.Str) | (_: ujson.Num, _: ujson.Num) |
          (_: ujson.Bool, _: ujson.Bool) =>
        Vector.empty
      case _ => Vector(s"$path: different JSON kinds")
    }

  private def sameShape(name: String, live: String): Unit = {
    val p = shapeProblems("$", ujson.read(example(name)), ujson.read(live))
    withClue(s"$name vs live:\n${p.mkString("\n")}\nlive: $live\n")(p shouldBe empty)
  }

  /** Fields that name a stable identifier, and the kind they must be. */
  private val IdFields: Map[String, IdKind] = Map(
    "queryId" -> IdKind.Query,
    "jobId" -> IdKind.Job,
    "evidenceId" -> IdKind.Evidence,
    "bundleId" -> IdKind.Bundle,
    "evidenceBundleId" -> IdKind.Bundle,
    "answerHash" -> IdKind.ContentHash,
    "contentHash" -> IdKind.ContentHash
  )

  private def idProblems(path: String, v: ujson.Value): Vector[String] = v match {
    case o: ujson.Obj =>
      o.value.toVector.flatMap { (k, x) =>
        (IdFields.get(k), x) match {
          case (Some(kind), ujson.Str(s)) if !kind.isValid(s) =>
            Vector(s"$path.$k '$s' is not $kind")
          case _ => idProblems(s"$path.$k", x)
        }
      }
    case a: ujson.Arr =>
      a.value.toVector.zipWithIndex.flatMap((x, i) => idProblems(s"$path[$i]", x))
    case _ => Vector.empty
  }

  test("every example file has a contract, decodes with the production codec, and re-encodes") {
    val files = exampleFiles
    files should not be empty
    withClue(s"examples with no contract test: ${files.filterNot(Contracts.contains)}") {
      files.filterNot(Contracts.contains) shouldBe empty
    }
    files.foreach(f => withClue(f)(Contracts(f)(f)))
    files.foreach(f => withClue(f)(idProblems("$", ujson.read(example(f))) shouldBe empty))
    // An example is documentation: no access material and no stack text in it.
    files.foreach { f =>
      val t = example(f)
      Vector("Bearer ", "Authorization", "Exception", "\tat ").foreach(s => t should not include s)
    }
    info(s"${files.size} example files under $examplesDir")
  }

  test("the request examples get their documented statuses from the live service") {
    val h = open(ServiceWorlds.known())
    def post(name: String): (StatusCode, String) = {
      var r: (StatusCode, String) = null
      postQuery(example(name), queryAuth, keyHeader(newKey())) ~> h.composition.routes.route ~>
        check { r = (status, responseAs[String]) }
      r
    }
    val (s1, b1) = post("query-request.json")
    withClue(b1)(s1 shouldBe StatusCodes.OK)
    sameShape("query-response-answered.json", b1)
    val (s2, b2) = post("query-request-async.json")
    s2 shouldBe StatusCodes.Accepted
    sameShape("query-accepted.json", b2)
    val (s3, b3) = post("query-request-unsupported-constraint.json")
    s3 shouldBe StatusCodes.UnprocessableContent
    sameShape("error.json", b3)
    read[ErrorBody](b3).code shouldBe "UNSUPPORTED_QUERY_CONSTRAINT"
  }

  test("every response example has the structure of the live body of its route") {
    val h = open(ServiceWorlds.known())
    val r = h.composition.routes.route
    def get(path: String, auth: Boolean = true): (StatusCode, String) = {
      var x: (StatusCode, String) = null
      val req = if (auth) Get(path).withHeaders(readAuth) else Get(path)
      req ~> r ~> check { x = (status, responseAs[String]) }
      x
    }
    var answered = ""
    postQuery(
      queryBody("How many distinct coauthors does Priya Raman have?"),
      queryAuth,
      keyHeader(newKey())
    ) ~>
      r ~> check {
        status shouldBe StatusCodes.OK
        answered = responseAs[String]
      }
    sameShape("query-response-answered.json", answered)
    val q = read[QueryResponse](answered)
    sameShape("job-succeeded.json", get(s"/v1/jobs/${q.jobId}")._2)
    // Evidence: compare with a GRAPH_PATH item when the answer cites one, else the first.
    val evidenceBodies = q.evidence.map(l => get(l.href)._2)
    evidenceBodies should not be empty
    val graphPathBody = evidenceBodies
      .find(b => ujson.read(b)("evidenceType").str == "GRAPH_PATH")
      .getOrElse(evidenceBodies.head)
    sameShape("evidence.json", graphPathBody)
    sameShape("explain.json", get(s"/v1/explain/${q.queryId}")._2)
    sameShape("graph-node.json", get(s"/v1/graph/nodes/${K.R3}")._2)
    val (ns, nb) = get(s"/v1/graph/nodes/${K.R3}/neighbors?limit=2")
    ns shouldBe StatusCodes.OK
    sameShape("graph-neighbors.json", nb)
    sameShape("health.json", get("/healthz", auth = false)._2)
    sameShape("readiness.json", get("/readyz", auth = false)._2)
    sameShape("error.json", get("/v1/jobs/job-00000000-0000-4000-8000-0000000000ff")._2)
    h.dynamo.failingTables.set(Set(h.config.dynamodb.queryJobTable))
    val (rs, rb) = get("/readyz", auth = false)
    rs shouldBe StatusCodes.ServiceUnavailable
    sameShape("readiness-failure.json", rb)
  }

  test("the timed-out job example has the structure of a live timed-out job") {
    val h: Harness = open(ServiceWorlds.known(syncMs = 50, jobMs = 200, llmDelayMillis = 600L))
    var jobId = ""
    postQuery(
      queryBody("How many distinct coauthors does Priya Raman have?"),
      queryAuth,
      keyHeader(newKey())
    ) ~>
      h.composition.routes.route ~> check {
        status shouldBe StatusCodes.Accepted
        jobId = read[AcceptedResponse](responseAs[String]).jobId
      }
    val job = awaitJob(h, jobId)(_("state").str == "FAILED")
    job("error")("code").str shouldBe "TIMED_OUT"
    sameShape("job-failed-timed-out.json", ujson.write(job))
  }
}
