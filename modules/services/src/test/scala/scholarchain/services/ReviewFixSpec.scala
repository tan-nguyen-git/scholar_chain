package scholarchain.services

import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean

import scala.concurrent.Await
import scala.concurrent.duration.*

import org.apache.pekko.http.scaladsl.model.*
import org.scalatest.wordspec.AnyWordSpec
import scholarchain.core.model.{SourceRef, SourceType}
import scholarchain.core.ports.GraphQueryName
import scholarchain.rag.runtime.RuntimeFixtures
import scholarchain.services.api.{ApiErrorCode, SourceUri}
import scholarchain.services.app.{Execution, ExplainService}
import scholarchain.services.resilience.{BreakerState, Downstream}

/**
 * One test per finding of code review #1 (M1-M5, L1-L3). Each fails on the code the review read and
 * passes after the fix.
 */
final class ReviewFixSpec extends AnyWordSpec with ApiSpecSupport {

  private val adaQuestion = "How many coauthors does Ada Lovelace have?"

  private def withTimeouts(f: RouteTimeouts => RouteTimeouts) =
    ServiceSettings.default.copy(timeouts = f(ServiceSettings.default.timeouts))

  "M1: the blocking pool" should {
    "refuse work with 503 SERVICE_BUSY when its threads and bounded queue are full" in {
      val s =
        withTimeouts(_.copy(graphNodeMillis = 100L)).copy(blockingThreads = 2, blockingQueue = 0)
      val h = open(settings = s)
      h.graph.slow = Set(GraphQueryName.NodeById)
      h.graph.slowMillis = 2000L
      val node = s"/v1/graph/nodes/${RuntimeFixtures.Ada}"
      // Two reads time out (504) but keep both worker threads busy.
      (1 to 2).foreach { _ =>
        Get(node).withHeaders(readAuth) ~> h.composition.routes.route ~> check {
          status shouldBe StatusCodes.GatewayTimeout
        }
      }
      Get(node).withHeaders(readAuth) ~> h.composition.routes.route ~> check {
        status shouldBe StatusCodes.ServiceUnavailable
        val e = errorBody()
        e.code shouldBe "SERVICE_BUSY"
        e.retryable shouldBe true
        header("Retry-After").map(_.value) shouldBe Some("1")
      }
    }

    "never run queued work whose route already timed out" in {
      val exec = new Execution(ServiceSettings.default.copy(blockingThreads = 2, blockingQueue = 4))
      try {
        val gate = new CountDownLatch(1)
        val hold = (1 to 2).map(_ => exec.within(10000L, "hold")(Right(gate.await())))
        val ran = new AtomicBoolean(false)
        val skipped = new AtomicBoolean(false)
        val late = exec.within(50L, "queued", () => skipped.set(true)) { ran.set(true); Right(1) }
        Await.result(late, 5.seconds).left.map(_.code) shouldBe Left(ApiErrorCode.TimedOut)
        skipped.get() shouldBe true
        exec.blockingQueued shouldBe 0
        gate.countDown()
        hold.foreach(f => Await.result(f, 5.seconds))
        Thread.sleep(100L)
        ran.get() shouldBe false
      } finally exec.close()
    }

    "not queue a second readiness probe while the previous probe of that downstream runs" in {
      val s = withTimeouts(_.copy(readinessCheckMillis = 100L, readinessMillis = 400L))
      val h = open(settings = s)
      h.graph.slow = Set(GraphQueryName.ComponentSummaryByWindow)
      h.graph.slowMillis = 1500L
      val before = h.graph.reads.get()
      Get("/readyz") ~> h.composition.routes.route ~> check {
        status shouldBe StatusCodes.ServiceUnavailable
        bodyJson("checks").arr.find(_("name").str == "graph").get("status").str shouldBe "timed-out"
      }
      Get("/readyz") ~> h.composition.routes.route ~> check {
        status shouldBe StatusCodes.ServiceUnavailable
        bodyJson("checks").arr.find(_("name").str == "graph").get("status").str shouldBe
          "still-running"
      }
      h.graph.reads.get() shouldBe before + 1
    }
  }

  "M2: a call its route gave up on" should {
    "count as a breaker failure" in {
      val s = withTimeouts(_.copy(graphNodeMillis = 100L))
        .copy(breaker = BreakerSettings(1, 60000L, 1))
      val h = open(settings = s)
      h.graph.slow = Set(GraphQueryName.NodeById)
      h.graph.slowMillis = 1500L
      Get(s"/v1/graph/nodes/${RuntimeFixtures.Ada}").withHeaders(readAuth) ~>
        h.composition.routes.route ~> check {
          status shouldBe StatusCodes.GatewayTimeout
        }
      val b = h.composition.resilience.breaker(Downstream.Graph)
      b.state shouldBe BreakerState.Open
      b.abandoned shouldBe 1L
    }
  }

  "M3: a replay of a key whose job failed" should {
    "say the key is spent and a new one is needed: 409, not retryable, no Retry-After" in {
      val h = open()
      h.objects.failing = true
      val key = newKey()
      postQuery(
        queryBody(adaQuestion),
        queryAuth,
        keyHeader(key)
      ) ~> h.composition.routes.route ~> check {
        // The first response keeps the job's own mapping.
        status shouldBe StatusCodes.ServiceUnavailable
        errorBody().code shouldBe "DOWNSTREAM_UNAVAILABLE"
      }
      h.objects.failing = false
      postQuery(
        queryBody(adaQuestion),
        queryAuth,
        keyHeader(key)
      ) ~> h.composition.routes.route ~> check {
        status shouldBe StatusCodes.Conflict
        header("Retry-After") shouldBe None
        header("Idempotent-Replayed").map(_.value) shouldBe Some("true")
        val e = errorBody()
        e.code shouldBe "IDEMPOTENCY_KEY_FAILED"
        e.retryable shouldBe false
        e.message should include("new Idempotency-Key")
        e.message should include("DOWNSTREAM_UNAVAILABLE")
      }
    }
  }

  "M4: an admission the route gave up on" should {
    "still run the job its key names, so a replay finds a job that finishes" in {
      val s = withTimeouts(_.copy(storeCallMillis = 100L))
      val h = open(settings = s)
      h.dynamo.delayMillis = 80L
      val key = newKey()
      postQuery(queryBody(adaQuestion, "ASYNC"), queryAuth, keyHeader(key)) ~>
        h.composition.routes.route ~> check {
          status shouldBe StatusCodes.GatewayTimeout
          errorBody().code shouldBe "TIMED_OUT"
        }
      Thread.sleep(800L) // the admission lands in the background
      h.dynamo.delayMillis = 0L
      var jobId = ""
      postQuery(queryBody(adaQuestion, "ASYNC"), queryAuth, keyHeader(key)) ~>
        h.composition.routes.route ~> check {
          header("Idempotent-Replayed").map(_.value) shouldBe Some("true")
          jobId = bodyJson("jobId").str
        }
      awaitJob(h, jobId, 10000L)(_("state").str == "SUCCEEDED")("result")("outcome").str shouldBe
        "ANSWERED"
    }
  }

  "M5: an answer whose evidence index was not fully written" should {
    "fail closed: no answer with links that do not resolve" in {
      val h = open()
      h.dynamo.failingTables.set(Set(TestWorld.baseConfig.dynamodb.evidenceIndexTable))
      postQuery(queryBody(adaQuestion), queryAuth, keyHeader(newKey())) ~>
        h.composition.routes.route ~> check {
          status shouldBe StatusCodes.ServiceUnavailable
          val e = errorBody()
          e.code shouldBe "DOWNSTREAM_UNAVAILABLE"
          e.message should include("evidence index")
        }
      // No answer object was stored, so no job result can ever point at one.
      h.world.audits.objects.keys.exists(_._2.startsWith("query-answer/")) shouldBe false
    }
  }

  "L1: a result that arrives after the job deadline" should {
    "be recorded FAILED with TIMED_OUT, and explain must say it reports the audit only" in {
      val clock = new RuntimeFixtures.ManualClock(1_800_000_000_000L)
      val h = TestWorld.harness(jobMs = 60000, clock = clock)
      try {
        h.objects.onPut = r => if (r.ref.objectKey.startsWith("query-answer/")) clock.now += 120000L
        var queryId = ""
        postQuery(queryBody(adaQuestion), queryAuth, keyHeader(newKey())) ~>
          h.composition.routes.route ~> check {
            status shouldBe StatusCodes.GatewayTimeout
            errorBody().code shouldBe "TIMED_OUT"
          }
        // Find the query through its audit: the job is FAILED, the audit says ANSWERED.
        val audits = h.world.audits.objects.keys.collect {
          case (_, k) if k.startsWith("query-audit/v1/") =>
            k.stripPrefix("query-audit/v1/").stripSuffix(".json")
        }.toVector
        audits.size shouldBe 1
        queryId = audits.head
        Get(s"/v1/explain/$queryId").withHeaders(readAuth) ~> h.composition.routes.route ~> check {
          status shouldBe StatusCodes.OK
          val x = bodyJson
          x("outcome").str shouldBe "ANSWERED"
          x("notes").arr.map(_.str) should contain(ExplainService.AuditNotJobNote)
        }
      } finally h.close()
    }
  }

  "L2: an ambiguous job write the store reports UNCHANGED" should {
    "be accepted as written, not as a lost update" in {
      val h = open()
      h.dynamo.doublePutTables.set(Set(TestWorld.baseConfig.dynamodb.queryJobTable))
      var jobId = ""
      postQuery(queryBody(adaQuestion), queryAuth, keyHeader(newKey())) ~>
        h.composition.routes.route ~> check {
          status shouldBe StatusCodes.OK
          jobId = bodyJson("jobId").str
        }
      h.dynamo.doublePutTables.set(Set.empty)
      Get(s"/v1/jobs/$jobId").withHeaders(readAuth) ~> h.composition.routes.route ~> check {
        bodyJson("state").str shouldBe "SUCCEEDED"
        bodyJson("result")("outcome").str shouldBe "ANSWERED"
      }
    }
  }

  "L3: source URIs" should {
    "be derived only from record identifiers with a public resolver, never from the text pointer" in {
      def ref(s: SourceType, id: String) = SourceRef(s, "dblp", "2026-10-01", id)
      SourceUri.of(ref(SourceType.Dblp, "conf/example/CarberryE24")).map(_.uri) shouldBe
        Some("https://dblp.org/rec/conf/example/CarberryE24")
      // A DOI may hold characters a URI path may not: they are percent-encoded.
      SourceUri.of(ref(SourceType.Crossref, "10.1000/a<b>")).map(_.uri) shouldBe
        Some("https://doi.org/10.1000/a%3Cb%3E")
      SourceUri.of(ref(SourceType.Crossref, "10.1000/a b")) shouldBe None
      SourceUri.of(ref(SourceType.Arxiv, "2401.01234")).map(_.uri) shouldBe
        Some("https://arxiv.org/abs/2401.01234")
      SourceUri.of(ref(SourceType.Orcid, "0000-0002-1825-0097")).map(_.uri) shouldBe
        Some("https://orcid.org/0000-0002-1825-0097")
      SourceUri.of(ref(SourceType.Dblp, s"j09-export:${RuntimeFixtures.SparkRun}")) shouldBe None
      SourceUri.of(ref(SourceType.Orcid, "0000-0002-1825-0098")) shouldBe None
      SourceUri.of(ref(SourceType.ScholarChainQuery, "conf/x/y")) shouldBe None
    }

    "never copy the text pointer into a source URI on the evidence route" in {
      val h = open()
      var evidence = Vector.empty[String]
      postQuery(queryBody(adaQuestion), queryAuth, keyHeader(newKey())) ~>
        h.composition.routes.route ~> check {
          evidence = bodyJson("answer")("evidenceIds").arr.map(_.str).toVector
        }
      evidence.foreach { id =>
        Get(s"/v1/evidence/$id").withHeaders(readAuth) ~> h.composition.routes.route ~> check {
          val e = bodyJson
          e.obj.contains("sourceUri") shouldBe false
          e("sourceUris").arr.foreach(u => u("uri").str should startWith("https://"))
          e("sourceUris").arr.map(_("uri").str).toVector should not contain e("textPointer").strOpt
            .getOrElse("-")
        }
      }
    }
  }
}
