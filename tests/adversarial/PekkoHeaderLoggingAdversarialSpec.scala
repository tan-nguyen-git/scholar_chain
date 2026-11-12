package scholarchain.adversarial

import java.io.{ByteArrayOutputStream, OutputStream, PrintStream}
import java.net.{InetSocketAddress, Socket}
import java.nio.charset.StandardCharsets.{ISO_8859_1, UTF_8}
import java.util.concurrent.ConcurrentLinkedQueue

import scala.concurrent.Await
import scala.concurrent.duration.*
import scala.jdk.CollectionConverters.*

import ch.qos.logback.classic.{Level, LoggerContext}
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.typesafe.config.{Config, ConfigFactory}
import org.apache.pekko.actor.{Actor, ActorSystem}
import org.apache.pekko.event.Logging
import org.scalatest.funsuite.AnyFunSuite
import org.slf4j.LoggerFactory
import scholarchain.endtoend.{ServiceRouteSupport, ServiceWorlds}
import scholarchain.services.{HttpServer, ServiceSettings}

/**
 * Test-only Pekko logger: receives every event Pekko's own event bus publishes (the bus Pekko
 * HTTP's header parser warns through) and keeps its text. Registered with `pekko.loggers` in the
 * test's actor system only; the production configuration is otherwise unchanged.
 */
final class PekkoEventCapture extends Actor {
  def receive: Receive = {
    case Logging.InitializeLogger(_) => sender() ! Logging.LoggerInitialized
    case e: Logging.LogEvent =>
      val _ = PekkoEventCapture.events.add(
        s"${e.level} ${e.logSource} ${String.valueOf(e.message)}"
      )
    case _ => ()
  }
}

object PekkoEventCapture {
  val events = new ConcurrentLinkedQueue[String]()
}

/**
 * PROVING TEST FOR PHASE 11 FINDING D-3 (stage S12, step e): a malformed `Authorization` header is
 * never written to a log by the production server configuration.
 *
 * The finding (code-reviewer pass D, impact UNVERIFIED): Pekko HTTP's defaults
 * (`illegal-header-warnings = on`, `error-logging-verbosity = full`) log a header that does not
 * parse into its model with the parser's error line; for `Authorization` that line holds the token.
 * Decided (service-engineer report 12): `HttpServer.pekkoConfig` turns both off, for the server and
 * the shared parsing section.
 *
 * HOW. The production `HttpServer.pekkoConfig` server is bound on loopback, and one raw HTTP/1.1
 * request with a malformed `Authorization` header carrying a distinctive marker is sent over a
 * socket. Three channels are captured: (1) Pekko's own event bus, through the test logger above
 * (the step-a log test could not see it: Pekko is not routed through SLF4J); (2) every logback line
 * (`scholarchain` at TRACE, root at INFO); (3) `System.out` and `System.err`. No line may hold the
 * marker. NON-VACUOUS: a canary warning published on the same bus after the request must be
 * captured (so the channel works at the configured level), and the services' route line of the
 * request must be captured.
 *
 * A CONTROL runs the same request with Pekko's default parsing settings put back (the pre-repair
 * configuration) and records whether the marker is then logged; that is the evidence that the test
 * would fail on the old configuration.
 */
final class PekkoHeaderLoggingAdversarialSpec extends AnyFunSuite with ServiceRouteSupport {

  private val Marker = "AUTHMARK7731"
  private val Canary = "CANARY-PEKKO-7731"

  private val Request: Array[Byte] =
    (s"GET /v1/jobs/job-x HTTP/1.1\r\nHost: localhost\r\n" +
      s"Authorization: Bearer {$Marker} \"<bad>\" ,,==\r\nConnection: close\r\n\r\n")
      .getBytes(UTF_8)

  /** One raw exchange; returns the status code (0 when none was read). */
  private def rawStatus(port: Int, bytes: Array[Byte]): Int = {
    val s = new Socket()
    try {
      s.connect(new InetSocketAddress("127.0.0.1", port), 5000)
      s.setSoTimeout(15000)
      s.getOutputStream.write(bytes)
      s.getOutputStream.flush()
      val out = new ByteArrayOutputStream()
      val buf = new Array[Byte](4096)
      var n = 0
      while ({
        n =
          try s.getInputStream.read(buf)
          catch { case _: java.net.SocketException => -1 }
        n > 0
      }) out.write(buf, 0, n)
      new String(out.toByteArray, ISO_8859_1)
        .split("\r\n")
        .headOption
        .flatMap(_.split(' ').lift(1))
        .flatMap(_.toIntOption)
        .getOrElse(0)
    } finally s.close()
  }

  /** Polls `p` every 20 ms for at most `millis`; true when it held. */
  private def eventually(millis: Long)(p: => Boolean): Boolean = {
    val end = System.currentTimeMillis() + millis
    var ok = p
    while (!ok && System.currentTimeMillis() < end) { Thread.sleep(20L); ok = p }
    ok
  }

  final case class Captured(pekko: Vector[String], logback: Vector[String], stdio: String)

  /** Runs the request against a server built from `config`; returns status and every capture. */
  private def exchange(config: Config): (Int, Captured) = {
    PekkoEventCapture.events.clear()
    val h = open(ServiceWorlds.known())
    val settings = ServiceSettings.default.copy(bindPort = 0)
    val withCapture = ConfigFactory
      .parseString(s"""pekko.loggers = ["${classOf[PekkoEventCapture].getName}"]""")
      .withFallback(config)
    val ctx = LoggerFactory.getILoggerFactory match {
      case c: LoggerContext => c
      case other => fail(s"SLF4J is bound to ${other.getClass.getName}, not logback")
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
    val stdio = new ByteArrayOutputStream()
    val (out0, err0) = (System.out, System.err)
    def tee(orig: OutputStream) = new PrintStream(
      new OutputStream {
        def write(b: Int): Unit = { stdio.synchronized(stdio.write(b)); orig.write(b) }
        override def write(b: Array[Byte], off: Int, len: Int): Unit = {
          stdio.synchronized(stdio.write(b, off, len)); orig.write(b, off, len)
        }
      },
      true
    )
    System.setOut(tee(out0))
    System.setErr(tee(err0))
    def logbackLines = appender.list.asScala.toVector.map(e =>
      s"${e.getLevel} ${e.getLoggerName} ${e.getFormattedMessage} ${e.getMDCPropertyMap}"
    )
    val (status, captured) = try {
      val system = ActorSystem("pekko-header-logging", withCapture)
      try {
        val binding =
          Await.result(HttpServer.bind(h.composition, settings)(using system), 30.seconds)
        val status = rawStatus(binding.localAddress.getPort, Request)
        // E5: a bounded poll for the expected lines instead of a fixed sleep. The route line of the
        // request, then the canary, published after the response on the same bus and so delivered
        // after any warning the parser published for this request.
        eventually(10000L)(logbackLines.exists(_.contains("route=")))
        system.log.warning(Canary)
        eventually(10000L)(PekkoEventCapture.events.asScala.exists(_.contains(Canary)))
        Await.result(binding.unbind(), 10.seconds)
        (status, Captured(PekkoEventCapture.events.asScala.toVector, logbackLines, ""))
      } finally { val _ = Await.result(system.terminate(), 10.seconds) }
    } finally {
      System.setOut(out0)
      System.setErr(err0)
      ours.detachAppender(appender)
      root.detachAppender(appender)
      ours.setLevel(oursLevel)
      ours.setAdditive(oursAdditive)
      root.setLevel(rootLevel)
      appender.stop()
    }
    (status, captured.copy(stdio = stdio.synchronized(stdio.toString(UTF_8))))
  }

  private def production: Config =
    HttpServer.pekkoConfig(
      ServiceSettings.default.copy(bindPort = 0),
      ServiceWorlds.config().operations.synchronousDeadlineMs.toLong
    )

  test("D-3: the production server logs no malformed Authorization header value anywhere") {
    val (status, c) = exchange(production)
    withClue(s"pekko: ${c.pekko}\nlogback: ${c.logback}\nstdio: ${c.stdio}\n") {
      status should be >= 400
      // Non-vacuous: the Pekko bus channel works at the production level, and the services logged
      // the request's route line.
      c.pekko.exists(_.contains(Canary)) shouldBe true
      c.logback.exists(_.contains("route=")) shouldBe true
      c.pekko.filter(_.contains(Marker)) shouldBe empty
      c.logback.filter(_.contains(Marker)) shouldBe empty
      c.stdio should not include Marker
    }
  }

  test("D-3 control: with Pekko's default parsing settings put back, the header value is logged") {
    // The pre-repair configuration: Pekko HTTP 1.3.0 reference.conf values of the four keys the
    // repair turned off (service-engineer report 12).
    val preRepair = ConfigFactory
      .parseString(
        """pekko.http.server.parsing.illegal-header-warnings = on
          |pekko.http.server.parsing.error-logging-verbosity = full
          |pekko.http.parsing.illegal-header-warnings = on
          |pekko.http.parsing.error-logging-verbosity = full
          |""".stripMargin
      )
      .withFallback(production)
    val (_, c) = exchange(preRepair)
    withClue(s"pekko: ${c.pekko}\nlogback: ${c.logback}\nstdio: ${c.stdio}\n") {
      c.pekko.exists(_.contains(Canary)) shouldBe true
      (c.pekko ++ c.logback :+ c.stdio).exists(_.contains(Marker)) shouldBe true
      // Which channel carried it, for the report (the marker itself is a test value, not a secret).
      info(
        s"marker lines: pekko bus ${c.pekko.count(_.contains(Marker))}, logback " +
          s"${c.logback.count(_.contains(Marker))}, stdout/stderr ${c.stdio.contains(Marker)}; " +
          s"first pekko line: ${c.pekko.find(_.contains(Marker)).map(_.take(160)).getOrElse("-")}"
      )
    }
  }
}
