package scholarchain.services

import scala.concurrent.Await
import scala.concurrent.duration.*

import org.apache.pekko.actor.ActorSystem
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model.*
import org.apache.pekko.http.scaladsl.model.headers.RawHeader
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import scholarchain.core.config.ScholarChainConfigLoader
import scholarchain.rag.runtime.RuntimeFixtures
import scholarchain.storage.load.LoadManifests
import scholarchain.storage.parquet.TableRowSources
import scholarchain.storage.runtime.AnalyticsExport

/**
 * Phase 13 item A1: the bind-host switch, the strict `Main` arguments, the provider key variable
 * names, the local container configuration file, and `Main` over the real mounted fixture export
 * (cancelled where the git-ignored Phase 8 export is absent).
 *
 * WILDCARD BINDS DURING THE TEST (review finding T2-F7, accepted and documented). The opt-in tests
 * below bind `0.0.0.0` on an ephemeral port (port 0) for the length of one test: while they run,
 * the test server is reachable on EVERY interface of the machine running the tests (a developer
 * laptop or a CI runner), not only on loopback. It serves the fixed `TestWorld` tokens (test
 * values, not secrets) and, in the fixture test, the git-ignored Phase 8 DBLP 1k export. The
 * requests in these tests go to `127.0.0.1` only. Run them on a trusted network, or behind a host
 * firewall.
 */
final class BindAndStartSpec extends AnyWordSpec with Matchers {

  private val testConfig = getClass.getResource("/config/scholarchain-test.conf").getPath
  private val containerConfig =
    new java.io.File("modules/services/container/scholarchain-local.conf").getAbsoluteFile
  private val fixtureRun = "run-8d1e2f3a-0301-4000-8000-000000000301"
  private val fixtureLoadDir = new java.io.File(
    "target/phase8-spark/dblp-1000/analytics/v1/_load/graph=graph-v1-er-researcher-v1/" +
      s"run=$fixtureRun"
  ).getAbsoluteFile

  private def tokens: Map[String, String] = Map(
    ServiceSettings.QueryTokenEnv -> TestWorld.QueryToken,
    ServiceSettings.ReadTokenEnv -> TestWorld.ReadToken
  )

  private def fixtureLoad: (Main.Args, scholarchain.core.config.ScholarChainConfig) => Either[
    String,
    Main.LocalData
  ] = {
    val w = RuntimeFixtures.world()
    (_, _) => Right(Main.LocalData(w.graph, w.directory, TestWorld.runtime.graphSources))
  }

  private def baseArgv(extra: String*): Vector[String] =
    Vector("--export-dir", "/fixture", "--spark-run", RuntimeFixtures.SparkRun, "--port", "0") ++
      extra

  private def send(req: HttpRequest)(using ActorSystem): (Int, String) = {
    val resp = Await.result(Http().singleRequest(req), 30.seconds)
    (
      resp.status.intValue,
      Await.result(resp.entity.toStrict(10.seconds), 10.seconds).data.utf8String
    )
  }

  "the bind-address rule" should {
    "accept only loopback hosts by default, wildcards and other addresses included" in {
      ServiceSettings.LoopbackHosts.foreach { h =>
        ServiceSettings.bindErrors(h, allowNonLoopback = false) shouldBe empty
      }
      // Other spellings of loopback are refused too: the default rule is an exact-string match.
      Vector(
        "0.0.0.0",
        "::",
        "10.0.0.5",
        "192.168.1.20",
        "fd00::1",
        "127.0.0.2",
        "0:0:0:0:0:0:0:1",
        "::ffff:127.0.0.1",
        "example.com",
        ""
      )
        .foreach { h =>
          val e = ServiceSettings.bindErrors(h, allowNonLoopback = false)
          e should have size 1
          e.head should include("--allow-non-loopback-bind")
          // "::" is a substring of the allowed "::1" the message names, so it is not checked.
          if (h.length > 2) { val _ = e.head should not include h }
        }
      ServiceSettings.default.allowNonLoopbackBind shouldBe false
      ServiceSettings.default.copy(bindHost = "0.0.0.0").validated.isLeft shouldBe true
    }

    "with the opt-in, accept literal non-loopback addresses and refuse names and loopback" in {
      Vector("0.0.0.0", "::", "10.0.0.5", "172.17.0.2", "fd00::1", "2001:db8::7").foreach { h =>
        withClue(h)(ServiceSettings.bindErrors(h, allowNonLoopback = true) shouldBe empty)
      }
      val refusedNames = Vector(
        "example.com",
        "my-container",
        "localhost",
        "fe80::1%en0",
        "[::]",
        "256.1.1.1",
        "0.0.0.0.0",
        "1.2.3",
        " 0.0.0.0",
        ""
      )
      refusedNames.foreach { h =>
        val e = ServiceSettings.bindErrors(h, allowNonLoopback = true)
        withClue(h)(e should have size 1)
        if (h.trim.nonEmpty) { val _ = e.head should not include h.trim }
      }
      // Every loopback spelling is refused under the opt-in, the full IPv6 form and the
      // IPv4-mapped IPv6 form included (both are loopback by InetAddress.isLoopbackAddress).
      Vector("127.0.0.1", "127.0.0.2", "::1", "0:0:0:0:0:0:0:1", "::ffff:127.0.0.1").foreach { h =>
        val e = ServiceSettings.bindErrors(h, allowNonLoopback = true)
        withClue(h) {
          e should have size 1
          e.head should include("non-loopback bindHost")
        }
      }
      ServiceSettings.literalAddress("0:0:0:0:0:0:0:1").exists(_.isLoopbackAddress) shouldBe true
      ServiceSettings.literalAddress("::ffff:127.0.0.1").exists(_.isLoopbackAddress) shouldBe true
      ServiceSettings.bindErrors(null, allowNonLoopback = true) should have size 1
      ServiceSettings.default
        .copy(bindHost = "0.0.0.0", allowNonLoopbackBind = true)
        .validated
        .isRight shouldBe true
    }
  }

  "HttpServer.bind" should {
    "refuse a wildcard without the opt-in and serve on it with the opt-in" in {
      val h = TestWorld.harness()
      val wide = ServiceSettings.default.copy(bindHost = "0.0.0.0", bindPort = 0)
      given system: ActorSystem =
        ActorSystem("bind-optin-spec", HttpServer.pekkoConfig(wide, 15000L))
      try {
        val refused = intercept[IllegalArgumentException](
          Await.result(HttpServer.bind(h.composition, wide), 5.seconds)
        )
        refused.getMessage should include("--allow-non-loopback-bind")
        // A settings value that bypassed validation is still refused at bind time.
        intercept[IllegalArgumentException](
          Await.result(
            HttpServer.bind(
              h.composition,
              wide.copy(bindHost = "example.com", allowNonLoopbackBind = true)
            ),
            5.seconds
          )
        )
        val binding = Await.result(
          HttpServer.bind(h.composition, wide.copy(allowNonLoopbackBind = true)),
          10.seconds
        )
        try {
          binding.localAddress.getAddress.isAnyLocalAddress shouldBe true
          send(
            HttpRequest(uri = s"http://127.0.0.1:${binding.localAddress.getPort}/healthz")
          ) shouldBe
            (200, "{\"status\":\"ok\"}")
          // The token is still the gate on a non-loopback bind.
          send(
            HttpRequest(uri = s"http://127.0.0.1:${binding.localAddress.getPort}/metrics")
          )._1 shouldBe 401
        } finally { val _ = Await.result(binding.unbind(), 10.seconds) }
      } finally {
        h.close()
        val _ = Await.result(system.terminate(), 10.seconds)
      }
    }
  }

  "Main.parseArgs" should {
    "default to 127.0.0.1:8080 without the opt-in" in {
      val a = Main
        .parseArgs(Vector("--export-dir", "/d", "--spark-run", RuntimeFixtures.SparkRun))
        .fold(e => fail(e), identity)
      a shouldBe Main.Args("/d", RuntimeFixtures.SparkRun, 8080, "127.0.0.1", false)
    }

    "read the bind host and the opt-in switch in any order" in {
      val a = Main
        .parseArgs(
          Vector(
            "--allow-non-loopback-bind",
            "--bind-host",
            "0.0.0.0",
            "--spark-run",
            RuntimeFixtures.SparkRun,
            "--export-dir",
            "/d",
            "--port",
            "9000"
          )
        )
        .fold(e => fail(e), identity)
      a shouldBe Main.Args("/d", RuntimeFixtures.SparkRun, 9000, "0.0.0.0", true)
    }

    "refuse unknown, repeated and valueless arguments without repeating any argument" in {
      val secretLooking = "sk-not-a-real-key-but-must-never-be-echoed-0123456789"
      val cases = Vector(
        baseArgv(secretLooking) -> "not a known flag",
        baseArgv("--allow-non-loopback") -> "not a known flag",
        baseArgv("--bind-host") -> "--bind-host needs a value",
        baseArgv("--bind-host", "--allow-non-loopback-bind") -> "--bind-host needs a value",
        baseArgv("--port", "1") -> "--port is repeated",
        baseArgv("--allow-non-loopback-bind", "--allow-non-loopback-bind") -> "is repeated",
        Vector("--spark-run", RuntimeFixtures.SparkRun) -> "--export-dir is required",
        Vector("--export-dir", "/d", "--spark-run", secretLooking) -> "--spark-run is required",
        Vector("--export-dir", "/d", "--spark-run", RuntimeFixtures.SparkRun, "--port", "70000") ->
          "--port must be in"
      )
      cases.foreach { (argv, reason) =>
        val e = Main.parseArgs(argv).left.toOption.getOrElse(fail(s"accepted: $reason"))
        withClue(reason) {
          e should include(reason)
          e should include(Main.Usage)
          e should not include secretLooking
          e should not include "/d"
        }
      }
      Main.parseArgs(Vector.empty).isLeft shouldBe true
      Main.parseArgs(null).isLeft shouldBe true
    }

    "refuse an empty or blank value of every value flag (review finding T2-F8)" in {
      val required = Map("--export-dir" -> "/d", "--spark-run" -> RuntimeFixtures.SparkRun)
      val flags = Vector("--export-dir", "--spark-run", "--port", "--bind-host", UriPrefixMap.Flag)
      for (flag <- flags; blank <- Vector("", " ", "\t")) {
        val argv = (required - flag).toVector.flatMap((f, v) => Vector(f, v)) ++ Vector(flag, blank)
        val e = Main.parseArgs(argv).left.toOption.getOrElse(fail(s"accepted an empty $flag"))
        withClue(s"$flag [$blank]") {
          e should include(s"$flag has an empty value")
          e should include(Main.Usage)
          e should not include "/d"
        }
      }
    }

    "render IPv6 addresses in brackets" in {
      Main.renderAddress("0.0.0.0", 8080) shouldBe "0.0.0.0:8080"
      Main.renderAddress("::", 8080) shouldBe "[::]:8080"
    }
  }

  "Main.start" should {
    "refuse a non-loopback bind host without the opt-in before reading the export" in {
      val why = Main
        .start(
          baseArgv("--bind-host", "0.0.0.0"),
          tokens + (ScholarChainConfigLoader.ConfigFileEnv -> testConfig),
          Map.empty,
          (_, _) => fail("the export must not be read when the bind host is refused")
        )
        .left
        .toOption
        .getOrElse(fail("started on a wildcard without the opt-in"))
      why should include("--allow-non-loopback-bind")
      why should not include "0.0.0.0"
    }

    "exit with code 2 on an empty --export-dir, before reading configuration or the export" in {
      val lines = Vector.newBuilder[String]
      val code = Main
        .launch(
          Vector("--export-dir", "", "--spark-run", RuntimeFixtures.SparkRun, "--port", "0"),
          tokens + (ScholarChainConfigLoader.ConfigFileEnv -> testConfig),
          Map.empty,
          line => { val _ = lines += line },
          (_, _) => fail("the export must not be read when --export-dir is empty")
        )
        .left
        .toOption
        .getOrElse(fail("started with an empty --export-dir"))
      code shouldBe 2
      Main.UsageExitCode shouldBe 2
      val out = lines.result()
      out should have size 1
      out.head should startWith("scholarchain-services: not started: ")
      out.head should include("--export-dir has an empty value")
    }

    "print the non-loopback warning, which names the unauthenticated routes and the breakers" in {
      val lines = Vector.newBuilder[String]
      val running = Main
        .launch(
          baseArgv("--bind-host", "0.0.0.0", "--allow-non-loopback-bind"),
          tokens + (ScholarChainConfigLoader.ConfigFileEnv -> testConfig),
          Map.empty,
          line => { val _ = lines += line },
          fixtureLoad
        )
        .fold(c => fail(s"Main did not start: exit $c"), identity)
      try {
        val out = lines.result()
        out should have size 2
        out(0) should startWith("scholarchain-services: listening on 0.0.0.0:")
        out(1) shouldBe Main.NonLoopbackWarning
        out(1) should include("/healthz and /readyz answer without a bearer token")
        out(1) should include("circuit breaker")
        out(1) should include("17.1 item 4")
        out(1) should not include "only gate"
      } finally running.stop()
    }

    "print no warning on the default loopback bind" in {
      val lines = Vector.newBuilder[String]
      val running = Main
        .launch(
          baseArgv(),
          tokens + (ScholarChainConfigLoader.ConfigFileEnv -> testConfig),
          Map.empty,
          line => { val _ = lines += line },
          fixtureLoad
        )
        .fold(c => fail(s"Main did not start: exit $c"), identity)
      try {
        val out = lines.result()
        out should have size 1
        out.head should startWith("scholarchain-services: listening on 127.0.0.1:")
      } finally running.stop()
    }

    "start on the wildcard with the opt-in, answer liveness, and keep the token gate" in {
      val running = Main
        .start(
          baseArgv("--bind-host", "0.0.0.0", "--allow-non-loopback-bind"),
          tokens + (ScholarChainConfigLoader.ConfigFileEnv -> testConfig),
          Map.empty,
          fixtureLoad
        )
        .fold(e => fail(s"Main did not start: $e"), identity)
      try {
        given ActorSystem = running.system
        running.binding.localAddress.getAddress.isAnyLocalAddress shouldBe true
        running.composition.settings.allowNonLoopbackBind shouldBe true
        val base = s"http://127.0.0.1:${running.port}"
        send(HttpRequest(uri = s"$base/healthz")) shouldBe (200, "{\"status\":\"ok\"}")
        send(HttpRequest(uri = s"$base/metrics"))._1 shouldBe 401
      } finally running.stop()
    }
  }

  "the provider key variable names" should {
    "match the Terraform secret record names, stay out of the configuration namespace and differ from the token names" in {
      ServiceSettings.AnthropicKeyEnv shouldBe "ANTHROPIC_API_KEY"
      ServiceSettings.VoyageKeyEnv shouldBe "VOYAGE_API_KEY"
      val names = Vector(
        ServiceSettings.AnthropicKeyEnv,
        ServiceSettings.VoyageKeyEnv,
        ServiceSettings.QueryTokenEnv,
        ServiceSettings.ReadTokenEnv
      )
      names.distinct should have size 4
      names.foreach { n =>
        n should fullyMatch regex "[A-Z][A-Z0-9_]{2,63}"
        n should not startWith "SCHOLARCHAIN_"
      }
    }

    "not be needed to start (no provider client is composed)" in {
      val env = tokens + (ScholarChainConfigLoader.ConfigFileEnv -> testConfig)
      env.keySet should not contain ServiceSettings.AnthropicKeyEnv
      env.keySet should not contain ServiceSettings.VoyageKeyEnv
      val running = Main
        .start(baseArgv(), env, Map.empty, fixtureLoad)
        .fold(e => fail(s"Main did not start: $e"), identity)
      running.stop()
    }
  }

  "the local container configuration file" should {
    "load through the core loader and carry the fixture export's policies and window" in {
      containerConfig.isFile shouldBe true
      val c = ScholarChainConfigLoader
        .load(Map(ScholarChainConfigLoader.ConfigFileEnv -> containerConfig.getPath), Map.empty)
        .fold(e => fail(e.message), identity)
      c.entityResolution.policyVersion shouldBe "er-researcher-v1"
      c.graph.policyVersion shouldBe "graph-v1-er-researcher-v1"
      (c.graph.windowStartYear, c.graph.windowEndYear) shouldBe (2015, 2018)
      c.application.environment shouldBe "local"
    }
  }

  "Main over the mounted Phase 8 fixture export" should {
    "answer the same first candidate name in two independent starts, the second with the container recipe, with evidence and provenance" in {
      if (!fixtureLoadDir.isDirectory)
        cancel("the Phase 8 DBLP 1k export is not on this machine; this test runs only where it is")

      // Candidate names: researchers with a 2015-2018 metric of more than 0 distinct coauthors
      // and a display name no one else has, ordered by researcherId, the first five.
      val manifests = LoadManifests
        .readAll(fixtureLoadDir.getPath)
        .fold(e => fail(e.render), identity)
      val loaded = AnalyticsExport
        .read(new TableRowSources(), fixtureRun, manifests.s3.tables)
        .fold(e => fail(e.render), identity)
      val inWindow = loaded.tables.metrics
        .filter(m => m.windowStartYear == 2015 && m.windowEndYear == 2018)
        .filter(_.distinctCoauthorCount > 0)
        .map(_.researcherId)
        .toSet
      val byName = loaded.researchers.groupBy(_.displayName)
      val candidates = loaded.researchers
        .filter(r => inWindow.contains(r.researcherId) && byName(r.displayName).size == 1)
        .sortBy(_.researcherId)
        .take(5)
        .map(_.displayName)
      candidates should not be empty
      // The smoke-test question template (scripts/smoke-test.sh, step 5).
      def question(name: String): String = s"How many coauthors does $name have?"

      val loopbackArgv = Vector(
        "--export-dir",
        fixtureLoadDir.getPath,
        "--spark-run",
        fixtureRun,
        "--port",
        "0"
      )
      // The container recipe's bind switches (Main scaladoc), with port 0 instead of 8080 and
      // without --uri-prefix-map (the export is read at its own path here; the mapped recipe is
      // UriPrefixMapSpec).
      val containerArgv =
        loopbackArgv ++ Vector("--bind-host", "0.0.0.0", "--allow-non-loopback-bind")

      /** One independent start: asks every candidate, returns (name, outcome, body) in order. */
      def runOnce(argv: Vector[String], run: Int): Vector[(String, String, ujson.Value)] = {
        val running = Main
          .start(
            argv,
            tokens + (ScholarChainConfigLoader.ConfigFileEnv -> containerConfig.getPath),
            Map.empty
          )
          .fold(e => fail(s"Main did not start over the fixture export: $e"), identity)
        try {
          given ActorSystem = running.system
          val base = s"http://127.0.0.1:${running.port}"
          val (readyCode, readyBody) = send(HttpRequest(uri = s"$base/readyz"))
          withClue(readyBody)(readyCode shouldBe 200)
          val auth = RawHeader("Authorization", s"Bearer ${TestWorld.QueryToken}")
          val readAuth = RawHeader("Authorization", s"Bearer ${TestWorld.ReadToken}")
          def post(q: String, key: String): HttpResponse = Await.result(
            Http().singleRequest(
              HttpRequest(
                HttpMethods.POST,
                s"$base/v1/query",
                Seq(auth, RawHeader("Idempotency-Key", key)),
                HttpEntity(ContentTypes.`application/json`, ujson.write(ujson.Obj("question" -> q)))
              )
            ),
            30.seconds
          )
          def bodyOf(r: HttpResponse): String =
            Await.result(r.entity.toStrict(10.seconds), 10.seconds).data.utf8String

          candidates.zipWithIndex.map { (name, i) =>
            val key = java.util.UUID.randomUUID().toString
            val resp = post(question(name), key)
            val body = bodyOf(resp)
            withClue(body)(resp.status.intValue shouldBe 200)
            body should not include TestWorld.QueryToken
            body should not include "Exception"
            val json = ujson.read(body)
            val outcome = json("outcome").str
            // Names are printed in run 1 only, so at most the five candidate names appear.
            if (run == 1)
              info(
                s"SMOKE-CANDIDATE run=1 index=${i + 1} outcome=$outcome name=[$name] question=[${question(name)}]"
              )
            else info(s"SMOKE-CANDIDATE run=$run index=${i + 1} outcome=$outcome")

            if (outcome == "ANSWERED") {
              val claims = json("answer")("claims").arr
              claims should not be empty
              claims.foreach { c =>
                c("evidenceIds").arr should not be empty
                c("provenance")("sources").arr should not be empty
                c("provenance")("pipelineRunId").str should startWith("run-")
              }
              val evidence = json("evidence").arr
              evidence should not be empty
              // The smoke script's evidence-link check: href is /v1/evidence/<evidenceId>.
              val first = evidence.head
              first("href").str should fullyMatch regex "/v1/evidence/ev:[0-9a-f]{64}"
              first("href").str shouldBe s"/v1/evidence/${first("evidenceId").str}"
              evidence.foreach { link =>
                val (ec, eb) = send(
                  HttpRequest(uri = s"$base${link("href").str}", headers = Seq(readAuth))
                )
                withClue(eb)(ec shouldBe 200)
                val ej = ujson.read(eb)
                ej("evidenceId").str shouldBe link("evidenceId").str
                ej.obj.get("provenance").exists(_ != ujson.Null) shouldBe true
              }
              // The smoke script's replay check: same key and body.
              val replay = post(question(name), key)
              val replayBody = ujson.read(bodyOf(replay))
              replay.status.intValue shouldBe 200
              replay.headers.find(_.is("idempotent-replayed")).map(_.value) shouldBe Some("true")
              replayBody("queryId").str shouldBe json("queryId").str
              val _ = replayBody("jobId").str shouldBe json("jobId").str
            }
            (name, outcome, json)
          }
        } finally running.stop()
      }

      val run1 = runOnce(loopbackArgv, 1)
      val run2 = runOnce(containerArgv, 2)
      run2.map(_._2) shouldBe run1.map(_._2)
      val firstAnswered1 = run1.find(_._2 == "ANSWERED").map(_._1)
      val firstAnswered2 = run2.find(_._2 == "ANSWERED").map(_._1)
      firstAnswered1 should not be empty
      firstAnswered2 shouldBe firstAnswered1
      info(
        s"SMOKE-NAME first-answered index=${run1.indexWhere(_._2 == "ANSWERED") + 1} " +
          s"name=[${firstAnswered1.get}] question=[${question(firstAnswered1.get)}] stable-across-runs=true"
      )
    }
  }
}
