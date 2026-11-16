package scholarchain.services

import scala.concurrent.Await
import scala.concurrent.duration.*

import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model.*
import org.scalatest.wordspec.AnyWordSpec
import scholarchain.core.config.ScholarChainConfigLoader
import scholarchain.core.ports.ObjectRef
import scholarchain.rag.runtime.RuntimeFixtures
import scholarchain.services.app.ResultStore
import scholarchain.storage.s3.LocalObjectStore

/**
 * The local composition over the storage module's `LocalObjectStore` (the real S3 adapter over an
 * in-memory client), and the local start-up path of [[Main]] with generated test tokens on an
 * ephemeral loopback port.
 */
final class LocalMainSpec extends AnyWordSpec with ApiSpecSupport {

  "the composition over LocalObjectStore" should {
    "store and read back the audit, the answer and the candidates through the query-to-evidence lifecycle" in {
      val store = new LocalObjectStore()
      val l = TestWorld.harness(localObjects = Some(store))
      try {
        val r = l.composition.routes.route
        val bucket = TestWorld.runtime.auditBucket
        var result: ujson.Value = ujson.Null
        postQuery(
          queryBody("How many coauthors does Ada Lovelace have?", "ASYNC"),
          queryAuth,
          keyHeader(newKey())
        ) ~>
          r ~> check {
            status shouldBe StatusCodes.Accepted
            result = bodyJson
          }
        val jobId = result("jobId").str
        val queryId = result("queryId").str
        awaitJob(l, jobId)(_("state").str == "SUCCEEDED")
        Get(s"/v1/jobs/$jobId/result").withHeaders(readAuth) ~> r ~> check {
          status shouldBe StatusCodes.OK
          result = bodyJson
        }
        result("outcome").str shouldBe "ANSWERED"
        // The answer was read back from the store and checked against its hash.
        store.exists(ObjectRef(bucket, ResultStore.answerKey(queryId)), None) shouldBe Right(true)
        store.exists(ObjectRef(bucket, s"query-audit/v1/$queryId.json"), None) shouldBe Right(true)
        result("evidence").arr.foreach { link =>
          Get(link("href").str).withHeaders(readAuth) ~> r ~> check {
            status shouldBe StatusCodes.OK
            bodyJson("queryId").str shouldBe queryId
          }
        }
        Get(s"/v1/explain/$queryId").withHeaders(readAuth) ~> r ~> check {
          status shouldBe StatusCodes.OK
          bodyJson("evidenceBundleId").str shouldBe result("answer")("evidenceBundleId").str
        }
        // An identity abstention: its candidates are stored and returned by the result route.
        var abstained: ujson.Value = ujson.Null
        postQuery(
          queryBody("How many coauthors does Alan Turing have?"),
          queryAuth,
          keyHeader(newKey())
        ) ~>
          r ~> check {
            status shouldBe StatusCodes.OK
            abstained = bodyJson
          }
        abstained("outcome").str shouldBe "ABSTAINED_IDENTITY"
        val aq = abstained("queryId").str
        store.exists(ObjectRef(bucket, ResultStore.resolutionsKey(aq)), None) shouldBe Right(true)
        Get(s"/v1/jobs/${abstained("jobId").str}/result").withHeaders(readAuth) ~> r ~> check {
          status shouldBe StatusCodes.OK
          bodyJson("abstentions").arr.flatMap(_("candidates").arr).size shouldBe 2
        }
        store.versionCount(bucket) should be >= 4
      } finally l.close()
    }
  }

  "Main.start" should {
    "start with generated tokens on 127.0.0.1, answer /healthz and /readyz, and stop" in {
      val configPath = getClass.getResource("/config/scholarchain-test.conf").getPath
      val env = Map(
        ScholarChainConfigLoader.ConfigFileEnv -> configPath,
        ServiceSettings.QueryTokenEnv -> TestWorld.generatedToken(),
        ServiceSettings.ReadTokenEnv -> TestWorld.generatedToken()
      )
      val w = RuntimeFixtures.world()
      val running = Main
        .start(
          Vector(
            "--export-dir",
            "/nonexistent-fixture-dir",
            "--spark-run",
            RuntimeFixtures.SparkRun,
            "--port",
            "0"
          ),
          env,
          Map.empty,
          (_, _) => Right(Main.LocalData(w.graph, w.directory, TestWorld.runtime.graphSources))
        )
        .fold(e => fail(s"Main did not start: $e"), identity)
      try {
        running.binding.localAddress.getAddress.isLoopbackAddress shouldBe true
        running.port should be > 0
        given org.apache.pekko.actor.ActorSystem = running.system
        def get(path: String): (Int, String) = {
          val resp = Await.result(
            Http().singleRequest(HttpRequest(uri = s"http://127.0.0.1:${running.port}$path")),
            20.seconds
          )
          (
            resp.status.intValue,
            Await.result(resp.entity.toStrict(10.seconds), 10.seconds).data.utf8String
          )
        }
        get("/healthz") shouldBe (200, "{\"status\":\"ok\"}")
        val (code, body) = get("/readyz")
        withClue(body) { code shouldBe 200 }
        ujson
          .read(body)("checks")
          .arr
          .find(_("name").str == "result-objects")
          .map(_("status").str) shouldBe Some("ok")
        get("/metrics")._1 shouldBe 401
      } finally {
        Await.result(Http()(using running.system).shutdownAllConnectionPools(), 10.seconds)
        running.stop()
      }
    }

    "refuse to start without tokens, naming the variables and no value" in {
      val configPath = getClass.getResource("/config/scholarchain-test.conf").getPath
      val started = Main.start(
        Vector("--export-dir", "/x", "--spark-run", RuntimeFixtures.SparkRun, "--port", "0"),
        Map(ScholarChainConfigLoader.ConfigFileEnv -> configPath),
        Map.empty,
        (_, _) => fail("the export must not be read before the tokens are checked")
      )
      started.left.toOption.get should include(ServiceSettings.QueryTokenEnv)
    }

    "report a missing export as a start-up failure" in {
      val configPath = getClass.getResource("/config/scholarchain-test.conf").getPath
      val started = Main.start(
        Vector(
          "--export-dir",
          "/nonexistent-fixture-dir",
          "--spark-run",
          RuntimeFixtures.SparkRun,
          "--port",
          "0"
        ),
        Map(
          ScholarChainConfigLoader.ConfigFileEnv -> configPath,
          ServiceSettings.QueryTokenEnv -> TestWorld.generatedToken()
        ),
        Map.empty
      )
      started.isLeft shouldBe true
    }
  }
}
