package scholarchain.adversarial

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Paths}

import scala.jdk.CollectionConverters.*

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.core.config.{ScholarChainConfig, ScholarChainConfigLoader}
import scholarchain.core.ports.*
import scholarchain.core.validation.Validation
import scholarchain.endtoend.RuntimeWorlds.{Known, queryId}
import scholarchain.endtoend.ServiceWorlds
import scholarchain.rag.runtime.LocalRuleModel
import scholarchain.services.{Main, ServiceSettings}
import scholarchain.storage.RetryPolicy
import scholarchain.storage.fakes.FakeNeptunedataClient
import scholarchain.storage.neptune.NeptuneGraphStore
import software.amazon.awssdk.services.neptunedata.model.ThrottlingException

/**
 * CONFIGURATION OMISSIONS AND MALFORMED VALUES FAIL CLOSED WITH A SAFE MESSAGE (stage S12, Phase 11
 * step a, category 21).
 *
 * The existing ConfigSpec tests check the error CODES and PATHS of malformed values; none checks
 * that the rejected VALUE stays out of the message, and the services start-up was tested only with
 * missing tokens or a missing export. Here every rejected value carries a distinctive marker, and
 * the expected property is the project rule (CLAUDE.md "Secrets"; `Main.start` scaladoc "the
 * message names keys and variables, never a value"; storage rule 1 in StorageSupport.scala): a
 * configuration error names the key and the variable, never the value. A malformed endpoint that
 * holds user information is the realistic case: an operator pastes a URL with a password into the
 * endpoint key.
 *
 * Nothing here reads the process environment: every test injects its own map, as ConfigSpec does.
 */
final class ConfigOmissionAdversarialSpec extends AnyFunSuite with Matchers {
  import ScholarChainConfig.envName

  private val configPath: String = {
    val url = getClass.getResource("/config/scholarchain-test.conf")
    require(url != null, "the core test configuration is not on the classpath")
    Paths.get(url.toURI).toString
  }
  private val fileEnv = Map(ScholarChainConfigLoader.ConfigFileEnv -> configPath)

  /** Malformed values, each with its own marker; the marker must never appear in a message. */
  private val Malformed: Vector[(String, String, String)] = Vector(
    ("neptune.endpoint", "https://svc-user:PWMARK21A@neptune.example.invalid:8182", "PWMARK21A"),
    ("storage.rawBucket", "Bad_Bucket_MARK21B", "MARK21B"),
    ("application.region", "mars-MARK21C", "MARK21C"),
    ("dynamodb.queryJobTable", "bad table MARK21D", "MARK21D"),
    ("neptune.port", "MARK21E", "MARK21E")
  )

  private def load(env: Map[String, String]) = ScholarChainConfigLoader.load(env, Map.empty)

  test("every malformed value is refused, and the refusal names the key but never the value") {
    val problems = Malformed.flatMap { (key, value, marker) =>
      load(fileEnv + (envName(key) -> value)) match {
        case Right(_) => Vector(s"$key: the malformed value was accepted")
        case Left(e) =>
          (if (e.errors.exists(_.path == key)) Vector.empty
           else Vector(s"$key: the refusal does not name the key: ${e.errors.map(_.path)}")) ++
            (if (e.message.contains(marker))
               Vector(s"$key: the refusal repeats the rejected value: '${e.message}'")
             else Vector.empty)
      }
    }
    withClue(problems.mkString("\n", "\n", "\n"))(problems shouldBe empty)
  }

  test("an endpoint with user information is refused without repeating the user information") {
    val value = "https://svc-user:PWMARK21F@neptune.example.invalid:8182"
    val e = load(fileEnv + (envName("neptune.endpoint") -> value)).left.toOption
      .getOrElse(fail("an endpoint with a scheme, user information and a port was accepted"))
    e.errors.map(_.path) should contain("neptune.endpoint")
    withClue(e.message) {
      e.message should not include "PWMARK21F"
      e.message should not include "svc-user"
    }
  }

  // Phase 11 step e, finding E1 (code-reviewer pass E): two more echo sites of the D1 class, the
  // duplicate-table check (every table value was listed) and the port range check (the number).
  // core's ConfigSpec now covers them; these are the cross-module guard.

  test("E1: two tables with the same name are refused by key, and no table name is repeated") {
    val shared = "ops-MARKDUP77X"
    val e = load(
      fileEnv +
        (envName("dynamodb.queryJobTable") -> shared) +
        (envName("dynamodb.idempotencyTable") -> shared)
    ).left.toOption.getOrElse(fail("two tables with one name were accepted"))
    e.errors.map(_.path).exists(_.startsWith("dynamodb.")) shouldBe true
    withClue(e.message) {
      // Phase 11 G1-5 (a): the refusal names BOTH keys that share the name, so an operator can
      // find the clash without the value being repeated.
      e.message should include("dynamodb.queryJobTable")
      e.message should include("dynamodb.idempotencyTable")
      e.message should not include "MARKDUP77X"
      // The other configured table names of the test configuration are not listed either.
      Vector("test-run-ledger", "test-query-session", "test-evidence-index").foreach(v =>
        e.message should not include v
      )
    }
  }

  test("E1: an out-of-range port is refused by key, and the number is not repeated") {
    val e = load(fileEnv + (envName("neptune.port") -> "70493")).left.toOption
      .getOrElse(fail("port 70493 was accepted"))
    e.errors.map(_.path) should contain("neptune.port")
    withClue(e.message)(e.message should not include "70493")
  }

  // ---- services start-up ----------------------------------------------------------------------

  private val QueryToken = ServiceWorlds.generatedToken()
  private val ReadToken = ServiceWorlds.generatedToken()
  private val tokens = Map(
    ServiceSettings.QueryTokenEnv -> QueryToken,
    ServiceSettings.ReadTokenEnv -> ReadToken
  )
  private val argv =
    Vector("--export-dir", "/nonexistent-export", "--spark-run", Known.SparkRun, "--port", "0")

  private def start(env: Map[String, String]): Either[String, Main.Running] =
    Main.start(
      argv,
      env,
      Map.empty,
      (_, _) => fail("the export must not be read when the configuration is refused")
    )

  /** A start-up that must be refused; the server is stopped if it started anyway. */
  private def refused(env: Map[String, String]): String =
    start(env) match {
      case Left(why) => why
      case Right(running) =>
        running.stop()
        fail("the service started with a refused configuration")
    }

  test("Main.start with no configuration file fails closed, naming keys and no value") {
    val why = refused(tokens)
    why should include("missing required configuration keys")
    why should include("neptune.endpoint")
    why should include(envName("neptune.endpoint"))
    why should not include QueryToken
    why should not include ReadToken
  }

  test("Main.start with one core key missing from the file fails closed and names only that key") {
    val lines = Files.readAllLines(Paths.get(configPath), UTF_8).asScala.toVector
    val without = lines.filterNot(_.trim.startsWith("endpoint ="))
    without.size shouldBe lines.size - 1
    val f = Files.createTempFile("scholarchain-missing-endpoint-", ".conf")
    try {
      Files.write(f, without.mkString("\n").getBytes(UTF_8))
      val why = refused(tokens + (ScholarChainConfigLoader.ConfigFileEnv -> f.toString))
      why should include("neptune.endpoint")
      why should include(envName("neptune.endpoint"))
      // Exactly one key is missing, and no configured value is repeated.
      why should not include "neptune.port"
      Vector("test-raw-bucket", "scholarchain-graph", "test-query-job", QueryToken, ReadToken)
        .foreach(v => why should not include v)
    } finally { val _ = Files.deleteIfExists(f) }
  }

  test("Main.start with a malformed core key fails closed, and the message repeats no value") {
    val why = refused(
      tokens ++ fileEnv +
        (envName("neptune.endpoint") -> "https://svc-user:PWMARK21G@neptune.example.invalid:8182")
    )
    why should include("neptune.endpoint")
    withClue(why) {
      why should not include "PWMARK21G"
      why should not include "svc-user"
      why should not include QueryToken
    }
  }

  // ---- rag and storage configuration ----------------------------------------------------------

  test("an invalid runtime configuration is refused with a message that repeats no value") {
    val bad = Known.config.copy(
      runtimeRunId = "run-RAGMARK21H",
      graphSourceRunId = "not-a-run-RAGMARK21I",
      defaultWindowId = "window-RAGMARK21J",
      textPointerBuckets = Set(" ")
    )
    val why = bad.validated.left.toOption.getOrElse(fail("the invalid runtime config was accepted"))
    Vector("RAGMARK21H", "RAGMARK21I", "RAGMARK21J").foreach(m => why should not include m)
    why should include("runtimeRunId")
    // The workflow refuses it too, before any store is reached.
    val w = Known.world(withSemantic = false)
    val run = w
      .copy(config = bad)
      .workflow(new LocalRuleModel())
      .run(queryId(121_001), "How many distinct coauthors does Priya Raman have?")
    val msg = run.left.toOption.getOrElse(fail("the workflow ran with an invalid configuration"))
    Vector("RAGMARK21H", "RAGMARK21I", "RAGMARK21J").foreach(m => msg should not include m)
    w.graph.reads shouldBe empty
    w.stores.s3.keys shouldBe empty
  }

  test("an invalid storage retry policy is refused at construction with a value-free message") {
    val failures = Vector(
      () => RetryPolicy(0, 0L, 0L),
      () => RetryPolicy(2, -7L, 0L),
      () => RetryPolicy(2, 900L, 10L)
    ).map(f => scala.util.Try(f()).failed.toOption)
    failures.foreach(_ shouldBe a[Some[?]])
    failures.flatten.foreach(t => t shouldBe an[IllegalArgumentException])
    failures.flatten.map(_.getMessage).foreach { m =>
      Vector("-7", "900").foreach(v => m should not include v)
    }
  }

  test("a storage adapter misconfigured with an ARN or endpoint as its name never reports it") {
    // The graph name is configuration (neptune.graphName). Given an ARN or an endpoint instead of
    // a logical name, the adapter must refuse it, or report its failures without it: the core
    // contract of StorageError is that `resource` is a logical name, never an endpoint or ARN.
    val names = Vector(
      "arn:aws:neptune-db:us-east-1:123456789012:cluster-ABCDEFGHIJ/*",
      "db-neptune-1.cluster-cxyz7731.us-east-1.neptune.amazonaws.com:8182"
    )
    val problems = names.flatMap { name =>
      val client = new FakeNeptunedataClient
      client.failNextCalls(Int.MaxValue)
      val result = scala.util.Try(
        new NeptuneGraphStore(name, client, scholarchain.core.Fixtures.LoadRunId, RetryPolicy.none)
          .read(
            GraphRead
              .of(GraphQueryName.NodeById, Map("nodeId" -> GraphValue.Text(Known.K.R1)), 1)
              .fold(e => fail(e), identity)
          )
      )
      result match {
        case scala.util.Failure(_: IllegalArgumentException) => Vector.empty // refused: fail closed
        case scala.util.Failure(t) => Vector(s"$name: unexpected ${t.getClass.getSimpleName}")
        case scala.util.Success(Right(_)) => Vector(s"$name: a throttled read succeeded")
        case scala.util.Success(Left(e)) =>
          (if (e.render.contains("123456789012") || e.render.contains("amazonaws.com"))
             Vector(s"$name: the error repeats it: ${e.render}")
           else Vector.empty) ++
            (if (Validation.validate(e).isRight) Vector.empty
             else Vector(s"$name: the error breaks the core StorageError contract: ${e.render}"))
      }
    }
    withClue(problems.mkString("\n", "\n", "\n"))(problems shouldBe empty)
    // Non-vacuous: the same failure under a logical name is a valid, safe error.
    val client = new FakeNeptunedataClient
    client.failNextCalls(1)
    val ok = new NeptuneGraphStore(
      "scholarchain-graph",
      client,
      scholarchain.core.Fixtures.LoadRunId,
      RetryPolicy.none
    ).read(
      GraphRead
        .of(GraphQueryName.NodeById, Map("nodeId" -> GraphValue.Text(Known.K.R1)), 1)
        .fold(e => fail(e), identity)
    )
    val e = ok.left.toOption.get
    e.render should include(classOf[ThrottlingException].getSimpleName)
    Validation.validate(e).isRight shouldBe true
  }
}
