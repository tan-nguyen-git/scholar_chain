package scholarchain.adversarial

import java.io.ByteArrayOutputStream
import java.net.{InetSocketAddress, Socket}
import java.nio.charset.StandardCharsets.{ISO_8859_1, UTF_8}

import scala.concurrent.Await
import scala.concurrent.duration.*
import scala.jdk.CollectionConverters.*

import ch.qos.logback.classic.{Level, LoggerContext}
import ch.qos.logback.classic.spi.{ILoggingEvent, ThrowableProxyUtil}
import ch.qos.logback.core.read.ListAppender
import org.apache.pekko.actor.ActorSystem
import org.apache.pekko.http.scaladsl.model.*
import org.apache.pekko.http.scaladsl.model.headers.RawHeader
import org.scalatest.funsuite.AnyFunSuite
import org.slf4j.LoggerFactory
import scholarchain.core.ports.*
import scholarchain.endtoend.{ServiceRouteSupport, ServiceWorlds}
import scholarchain.endtoend.RuntimeWorlds.Known
import scholarchain.endtoend.ServiceWorlds.Harness
import scholarchain.services.{HttpServer, ServiceSettings}
import scholarchain.services.api.AcceptedResponse
import upickle.default.read

/**
 * LOGGING REDACTION (stage S12, Phase 11 step a, category 20): the first test in the repository
 * that CAPTURES log output.
 *
 * HOW. A logback `ListAppender` is attached, for the duration of one test, to the `scholarchain`
 * logger (level TRACE, so every production log line of every module is captured whatever the
 * configured level) and to the root logger (level lowered to INFO, so library lines at INFO and
 * above are captured too). Both are restored afterwards. Each captured line is the logger name, the
 * level, the formatted message, the MDC and any attached throwable with its stack.
 *
 * WHAT IS DRIVEN, through the composed services over the known graph (in process, and one live
 * loopback socket for the parser-level refusal): a wrong bearer token, the valid tokens, a
 * malformed JSON body, a query with a distinctive question, an idempotency key and an invalid one,
 * a request URI the HTTP parser refuses, a graph port that throws with internals in its message, a
 * job-store outage, and an object store whose errors hold bucket and key internals.
 *
 * EXPECTED: none of the request texts, tokens, keys or internals appears in any captured line; and
 * the capture is NOT vacuous: the route log line of each request, the query service's warning and
 * the parser handler's line are all captured.
 */
final class LoggingRedactionAdversarialSpec extends AnyFunSuite with ServiceRouteSupport {

  private def text(e: ILoggingEvent): String = {
    val t = Option(e.getThrowableProxy).map(ThrowableProxyUtil.asString).getOrElse("")
    val mdc = Option(e.getMDCPropertyMap).map(_.asScala.toVector.mkString(",")).getOrElse("")
    s"${e.getLevel} ${e.getLoggerName} ${e.getFormattedMessage} $mdc $t"
  }

  /**
   * Runs `body` with every log line captured; returns the captured lines. `body` is given a reader
   * of the lines captured so far, so it can wait for an expected line (E5: a bounded poll, never a
   * fixed sleep).
   */
  private def captured(body: (() => Vector[String]) => Unit): Vector[(String, String)] = {
    val ctx = LoggerFactory.getILoggerFactory match {
      case c: LoggerContext => c
      case other =>
        fail(
          s"SLF4J is bound to ${other.getClass.getName}, not logback: a capture would be vacuous"
        )
    }
    val appender = new ListAppender[ILoggingEvent]()
    appender.setContext(ctx)
    appender.start()
    val ours = ctx.getLogger("scholarchain")
    val root = ctx.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME)
    val (oursLevel, rootLevel, oursAdditive) = (ours.getLevel, root.getLevel, ours.isAdditive)
    ours.setLevel(Level.TRACE)
    ours.setAdditive(false)
    ours.addAppender(appender)
    root.setLevel(Level.INFO)
    root.addAppender(appender)
    // AppenderBase.doAppend is synchronized on the appender, so reading under its lock is safe.
    def soFar(): Vector[String] =
      appender.synchronized(appender.list.asScala.toVector).map(text)
    try body(() => soFar())
    finally {
      ours.detachAppender(appender)
      root.detachAppender(appender)
      ours.setLevel(oursLevel)
      ours.setAdditive(oursAdditive)
      root.setLevel(rootLevel)
      appender.stop()
    }
    appender.list.asScala.toVector.map(e => e.getLoggerName -> text(e))
  }

  /** E5: polls the capture every 20 ms, for at most 10 s, until a line satisfies `p`. */
  private def awaitLine(seen: () => Vector[String], what: String)(p: String => Boolean): Unit = {
    val end = System.currentTimeMillis() + 10000L
    while (!seen().exists(p) && System.currentTimeMillis() < end) Thread.sleep(20L)
    withClue(s"no captured line $what within 10 s: ${seen().mkString("\n", "\n", "\n")}")(
      seen().exists(p) shouldBe true
    )
    ()
  }

  /**
   * E5: true when every services worker thread (the workflow and blocking pools, named by
   * `Execution`) is parked waiting for work, so no job step is still running and about to log.
   */
  private def poolsIdle: Boolean =
    Thread.getAllStackTraces.keySet.asScala
      .filter(t =>
        t.getName.startsWith("sc-services-workflow") || t.getName.startsWith("sc-services-blocking")
      )
      .forall(t => t.getState == Thread.State.WAITING || t.getState == Thread.State.TIMED_WAITING)

  /** E5: keeps capturing until the pools are idle twice in a row 50 ms apart (at most 10 s). */
  private def awaitIdle(): Unit = {
    val end = System.currentTimeMillis() + 10000L
    var idle = 0
    while (idle < 2 && System.currentTimeMillis() < end) {
      if (poolsIdle) idle += 1 else idle = 0
      Thread.sleep(50L)
    }
    withClue("the services worker pools did not become idle within 10 s")(idle shouldBe 2)
    ()
  }

  private def route(h: Harness) = h.composition.routes.route

  private def send(h: Harness, req: HttpRequest): (Int, String) = {
    var out = (0, "")
    req ~> route(h) ~> check { out = (status.intValue, responseAs[String]) }
    out
  }

  private val Priya = "How many distinct coauthors does Priya Raman have?"

  private val Internals =
    "SECRET-DETAIL-6620 bucket=s3://scholarchain-audit/query-audit/v1/x.json " +
      "arn:aws:s3:::scholarchain-audit https://s3.us-east-1.amazonaws.com token=abc6620"

  /** An object store whose every call fails with a hand-built error holding raw internals. */
  private final class LeakyObjects(underlying: ObjectStorePort) extends ObjectStorePort {
    @volatile var failing: Boolean = false
    private def leaky[A](f: => StorageResult[A]): StorageResult[A] =
      if (failing) Left(StorageError.Transient("scholarchain-audit", Internals)) else f
    def put(request: ObjectPutRequest): StorageResult[ObjectWriteResult] =
      leaky(underlying.put(request))
    def get(ref: ObjectRef, versionId: Option[String]): StorageResult[StoredObject] =
      leaky(underlying.get(ref, versionId))
    def exists(ref: ObjectRef, versionId: Option[String]): StorageResult[Boolean] =
      leaky(underlying.exists(ref, versionId))
    def list(
        bucket: String,
        keyPrefix: String,
        maxKeys: Int,
        continuationToken: Option[String]
    ): StorageResult[ObjectListing] = leaky(
      underlying.list(bucket, keyPrefix, maxKeys, continuationToken)
    )
  }

  private def lines(cap: Vector[(String, String)]): Vector[String] = cap.map(_._2)

  private def assertNothingLeaked(
      cap: Vector[(String, String)],
      forbidden: Vector[String]
  ): org.scalatest.Assertion = {
    val problems = for {
      l <- lines(cap)
      f <- forbidden.filter(_.nonEmpty) if l.contains(f)
    } yield s"'$f' in: $l"
    withClue(problems.mkString("\n", "\n", "\n"))(problems shouldBe empty)
  }

  test("auth failures, a malformed body, a question and idempotency keys are never logged") {
    val h = open(ServiceWorlds.known())
    val wrongToken = "WRONGTOKEN-6620-" + ServiceWorlds.generatedToken()
    val question = s"$Priya QUESTION-MARKER-6620"
    val bodyMarker = "BODY-MARKER-6620"
    val badKey = "IDEMKEY-MARKER-6620-not-a-uuid"
    val goodKey = newKey()
    val asyncKey = newKey()
    val cap = captured { seen =>
      // 401 with a wrong token, 403 with the read token on the query route.
      send(h, Get("/metrics").withHeaders(bearer(wrongToken)))._1 shouldBe 401
      send(h, postQuery(queryBody(question), readAuth, keyHeader(newKey())))._1 shouldBe 403
      // 400 malformed JSON, carrying a marker.
      send(
        h,
        Post("/v1/query", jsonEntity(s"""{"question": "$bodyMarker", """))
          .withHeaders(queryAuth, keyHeader(newKey()))
      )._1 shouldBe 400
      // 400 invalid idempotency key.
      send(
        h,
        postQuery(queryBody(question), queryAuth, RawHeader("Idempotency-Key", badKey))
      )._1 shouldBe
        400
      // A real query with a distinctive question, answered; and its replay.
      send(h, postQuery(queryBody(question), queryAuth, keyHeader(goodKey)))._1 shouldBe 200
      send(h, postQuery(queryBody(question), queryAuth, keyHeader(goodKey)))._1 shouldBe 200
      // An async query whose job is read back with the read token.
      val (s, b) = send(h, postQuery(queryBody(question, "ASYNC"), queryAuth, keyHeader(asyncKey)))
      s shouldBe 202
      val jobId = read[AcceptedResponse](b).jobId
      awaitJob(h, jobId)(j => j("state").str == "SUCCEEDED")
      // E5: keep capturing until the job's worker is idle and the job read's line is in.
      awaitIdle()
      awaitLine(seen, "for the job read")(_.contains("route=/v1/jobs/{jobId} status=200"))
    }
    // Non-vacuous: one route line per request was captured, with its template and status (E6:
    // the 401 and the 403 line each, not either of two).
    val routeLines = lines(cap).filter(_.contains("route="))
    withClue(routeLines.mkString("\n", "\n", "\n")) {
      routeLines.exists(_.contains("route=/metrics status=401")) shouldBe true
      routeLines.exists(_.contains("route=/v1/query status=403")) shouldBe true
    }
    routeLines.exists(_.contains("route=/v1/query status=400")) shouldBe true
    routeLines.exists(_.contains("route=/v1/query status=200")) shouldBe true
    routeLines.exists(_.contains("route=/v1/jobs/{jobId} status=200")) shouldBe true
    assertNothingLeaked(
      cap,
      Vector(
        ServiceWorlds.QueryToken,
        ServiceWorlds.ReadToken,
        wrongToken,
        "WRONGTOKEN-6620",
        "QUESTION-MARKER-6620",
        "Priya Raman",
        bodyMarker,
        badKey,
        "IDEMKEY-MARKER-6620",
        goodKey,
        asyncKey,
        "Bearer"
      )
    )
  }

  test("downstream and storage failures with internals in their messages are logged without them") {
    val h = open(ServiceWorlds.known())
    val cap = captured { seen =>
      // A graph port that THROWS with internals: a route read and an async query.
      h.graph.throwing = Some(Internals)
      val node = send(h, Get(s"/v1/graph/nodes/${Known.K.R3}").withHeaders(readAuth))._1
      Set(502, 503) should contain(node)
      val (s, b) =
        send(h, postQuery(queryBody(Priya, "ASYNC"), queryAuth, keyHeader(newKey())))
      s shouldBe 202
      val jobId = read[AcceptedResponse](b).jobId
      awaitJob(h, jobId)(j => j("state").str == "SUCCEEDED" || j("state").str == "FAILED")
      // E5: the job's worker may still be logging after the terminal state is visible.
      awaitIdle()
      h.graph.throwing = None
      // A job-store outage (the DynamoDB SDK fails with a service exception).
      h.dynamo.failingTables.set(Set(h.config.dynamodb.queryJobTable))
      send(h, postQuery(queryBody(Priya), queryAuth, keyHeader(newKey())))._1 should be >= 500
      h.dynamo.failingTables.set(Set.empty)
      // The audit and result object store fails with a raw-internals error. E6: the decided status
      // (docs/services.md, review finding M5): an ANSWERED result whose audit was not fully written
      // is FAILED with DOWNSTREAM_UNAVAILABLE, which is 503; and the step logs its own condition.
      h.objects.failing = true
      send(h, postQuery(queryBody(Priya), queryAuth, keyHeader(newKey())))._1 shouldBe 503
      awaitLine(seen, "for the object-store step")(l =>
        l.contains("WARN") && l.contains("condition=AUDIT_INCOMPLETE")
      )
      h.objects.failing = false
      awaitIdle()
    }
    // Non-vacuous: the query service logged the failed workflow or store step.
    withClue(lines(cap).mkString("\n", "\n", "\n")) {
      lines(cap).exists(l => l.contains("WARN") && l.contains("job=")) shouldBe true
      lines(cap).exists(_.contains("route=/v1/graph/nodes/{nodeId} status=")) shouldBe true
    }
    assertNothingLeaked(
      cap,
      Vector(
        "SECRET-DETAIL-6620",
        "abc6620",
        "s3://",
        "arn:aws",
        "amazonaws.com",
        "fixture outage",
        Known.K.R3,
        ServiceWorlds.QueryToken,
        ServiceWorlds.ReadToken
      ) ++ h.resourceNames
    )
    // The storage adapters themselves write no log line on these paths.
    cap.map(_._1).filter(_.startsWith("scholarchain.storage")) shouldBe empty
  }

  test("an object store failing with bucket and key internals: the warning holds none of them") {
    val base = ServiceWorlds.known()
    // Rebuild the harness with the leaky store in front of the world's object store.
    val leaky = new LeakyObjects(base.world.stores.objects)
    base.close()
    val composition = scholarchain.services.ServiceComposition
      .build(
        base.config,
        base.runtime,
        scholarchain.services.Backends(
          base.graph,
          base.world.directory,
          base.llm,
          leaky,
          base.dynamo,
          base.world.semantic.map(_.vectors),
          base.world.semantic.map(_.embedder),
          base.world.semantic.map(_.texts)
        ),
        ServiceWorlds.auth
      )
      .fold(e => fail(e), identity)
    val h = open(base.copy(composition = composition))
    val cap = captured { seen =>
      leaky.failing = true
      // E6: 503, as in the test above (an ANSWERED result whose audit was not written).
      send(h, postQuery(queryBody(Priya), queryAuth, keyHeader(newKey())))._1 shouldBe 503
      awaitLine(seen, "for the object-store step")(l =>
        l.contains("WARN") && l.contains("condition=AUDIT_INCOMPLETE")
      )
      leaky.failing = false
      awaitIdle()
    }
    withClue(lines(cap).mkString("\n", "\n", "\n")) {
      lines(cap).exists(l => l.contains("WARN") && l.contains("job=")) shouldBe true
    }
    assertNothingLeaked(
      cap,
      Vector("SECRET-DETAIL-6620", "abc6620", "s3://", "arn:aws", "amazonaws.com", "query-audit/")
    )
  }

  test("a request the HTTP parser refuses is logged with status and IDs only, not its URI") {
    val h = open(ServiceWorlds.known())
    val settings = ServiceSettings.default.copy(bindPort = 0)
    val system = ActorSystem(
      "logging-redaction",
      HttpServer.pekkoConfig(settings, h.config.operations.synchronousDeadlineMs.toLong)
    )
    val marker = "URIMARKER6620"
    try {
      val binding = Await.result(HttpServer.bind(h.composition, settings)(using system), 30.seconds)
      val port = binding.localAddress.getPort
      val cap = captured { seen =>
        val req =
          s"GET /v1/evidence/$marker${"a" * 5000} HTTP/1.1\r\nHost: localhost\r\n" +
            s"Authorization: Bearer ${ServiceWorlds.ReadToken}\r\nConnection: close\r\n\r\n"
        val status = rawStatus(port, req.getBytes(UTF_8))
        status should be >= 400
        // E5: wait (bounded) for the handler's line of the refused connection, not a fixed sleep.
        awaitLine(seen, "for the refused request")(_.contains("route=unparsed status="))
      }
      Await.result(binding.unbind(), 10.seconds)
      withClue(lines(cap).mkString("\n", "\n", "\n")) {
        lines(cap).exists(_.contains("route=unparsed status=")) shouldBe true
      }
      assertNothingLeaked(cap, Vector(marker, "aaaaaaaaaa", ServiceWorlds.ReadToken, "Bearer"))
    } finally {
      val _ = Await.result(system.terminate(), 10.seconds)
    }
  }

  /** The status code of one raw HTTP/1.1 exchange on the loopback socket. */
  private def rawStatus(port: Int, request: Array[Byte]): Int = {
    val s = new Socket()
    try {
      s.connect(new InetSocketAddress("127.0.0.1", port), 5000)
      s.setSoTimeout(15000)
      s.getOutputStream.write(request)
      s.getOutputStream.flush()
      val out = new ByteArrayOutputStream()
      val buf = new Array[Byte](4096)
      var n = 0
      while ({
        n =
          try s.getInputStream.read(buf)
          catch { case _: java.net.SocketException => -1 }
        n >= 0 && !new String(out.toByteArray, ISO_8859_1).contains("\r\n\r\n")
      }) out.write(buf, 0, n)
      if (n > 0) out.write(buf, 0, n)
      val head = new String(out.toByteArray, ISO_8859_1)
      head
        .split("\r\n")
        .headOption
        .flatMap(_.split(' ').lift(1))
        .flatMap(_.toIntOption)
        .getOrElse(0)
    } finally s.close()
  }
}
