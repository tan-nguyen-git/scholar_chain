package scholarchain.adversarial

import java.util.concurrent.ConcurrentLinkedQueue

import scala.jdk.CollectionConverters.*

import org.apache.pekko.http.scaladsl.model.HttpRequest
import org.scalatest.funsuite.AnyFunSuite
import scholarchain.core.model.*
import scholarchain.core.ports.*
import scholarchain.endtoend.ServiceWorlds.Harness
import scholarchain.endtoend.{ServiceRouteSupport, ServiceWorlds}
import scholarchain.services.{Backends, ServiceComposition}
import scholarchain.services.api.QueryResponse
import upickle.default.read

/**
 * PROVING TESTS FOR PHASE 11 FINDINGS C1 AND E4 (with D4) (stage S12, step e): a graph-store
 * failure, a graph read that throws, and an embedder failure, driven to `POST /v1/query`. The gap
 * text the answer shows the client holds the error KIND code only.
 *
 * The findings (code-reviewer passes C and E): `GraphGate` put `e.render` (resource name and
 * adapter detail) or the exception class into a gap, and `SemanticContextAgent` put the embedder's
 * `e.render` into one; the answer shows every gap in `uncertainty`. Decided (rag-engineer report
 * 11): `<QUERY> failed: <StorageErrorKind wire>` (a thrown read is `UNDERLYING_FAILURE`), and
 * `semantic retrieval skipped: the query could not be embedded (RETRYABLE|FINAL)`. The client rule
 * of this suite (`ServiceRouteSupport.forbidden`): no exception class, no resource name.
 *
 * The failures are injected by test-local ports in front of the known-graph harness; each failure
 * text holds an exception class name, an ARN, an endpoint, an account number and a marker, and the
 * failing resource has its own marker name. Which graph queries a question runs is OBSERVED from a
 * healthy run, and each one is failed in turn, each in a FRESH harness (a failure counts against
 * the graph breaker, which would otherwise refuse the next question's reads), so the test does not
 * depend on the planner's choices. It requires that at least one failed and one thrown read still
 * yield an ANSWERED response that shows the gap; otherwise the test would be vacuous.
 */
final class ClientGapRedactionAdversarialSpec extends AnyFunSuite with ServiceRouteSupport {

  private val ResourceMarker = "neptune-RESMARK-7741"
  private val Internals =
    "ThrottlingException at arn:aws:neptune-db:us-east-1:123456789012:cluster-XYZ " +
      "https://db-1.cluster-x.us-east-1.neptune.amazonaws.com:8182 GRAPH-SECRET-7741"
  private val EmbedInternals =
    "BedrockRuntimeException: ThrottlingException for arn:aws:bedrock:us-east-1:123456789012:model " +
      "EMB-SECRET-7742"

  /** Text the client must never see. */
  private val ClientLeaks = Vector(
    "Exception",
    "arn:aws",
    "123456789012",
    "amazonaws",
    "GRAPH-SECRET-7741",
    "EMB-SECRET-7742",
    "RESMARK-7741"
  )

  private def leaksIn(text: String): Vector[String] = ClientLeaks.filter(text.contains)

  /** A graph port that fails, or throws, on one chosen query; it records every query it saw. */
  private final class FaultyGraph(
      underlying: GraphStorePort,
      failing: Option[GraphQueryName],
      throwInstead: Boolean
  ) extends GraphStorePort {
    val seen = new ConcurrentLinkedQueue[GraphQueryName]()
    def graphName: String = underlying.graphName
    def read(r: GraphRead): StorageResult[GraphResult] = {
      seen.add(r.query)
      if (failing.contains(r.query)) {
        if (throwInstead) throw new IllegalStateException(Internals)
        else Left(StorageError.Transient(ResourceMarker, Internals))
      } else underlying.read(r)
    }
    def upsertNodes(nodes: Vector[GraphNode]): StorageResult[GraphUpsertResult] =
      underlying.upsertNodes(nodes)
    def upsertEdges(edges: Vector[GraphEdge]): StorageResult[GraphUpsertResult] =
      underlying.upsertEdges(edges)
  }

  /** An embedder that always fails with internals in its detail (the raw error, not sanitized). */
  private final class FailingEmbedder(underlying: EmbeddingPort, retryable: Boolean)
      extends EmbeddingPort {
    def model: EmbeddingModelVersion = underlying.model
    def embed(texts: Vector[String]): Either[EmbeddingError, Vector[Vector[Double]]] =
      Left(EmbeddingError(retryable, EmbedInternals))
  }

  /** The known-graph harness rebuilt over `graph` and `embedder` (the composition root only). */
  private def harness(
      graph: GraphStorePort => GraphStorePort,
      embedder: EmbeddingPort => EmbeddingPort
  ): Harness = {
    val base = ServiceWorlds.known()
    base.close()
    val composition = ServiceComposition
      .build(
        base.config,
        base.runtime,
        Backends(
          graph(base.graph),
          base.world.directory,
          base.llm,
          base.objects,
          base.dynamo,
          base.world.semantic.map(_.vectors),
          base.world.semantic.map(s => embedder(s.embedder)),
          base.world.semantic.map(_.texts)
        ),
        ServiceWorlds.auth
      )
      .fold(e => fail(e), identity)
    open(base.copy(composition = composition))
  }

  /** A fresh harness whose graph fails (or throws on) `failing`; the faulty port is returned. */
  private def faultyHarness(
      failing: Option[GraphQueryName],
      throwInstead: Boolean
  ): (Harness, FaultyGraph) = {
    var port: Option[FaultyGraph] = None
    val h = harness(
      g => {
        val f = new FaultyGraph(g, failing, throwInstead)
        port = Some(f)
        f
      },
      identity
    )
    (h, port.getOrElse(fail("the faulty graph was not wired")))
  }

  private def ask(h: Harness, question: String): (Int, String) = {
    var out = (0, "")
    val req: HttpRequest = postQuery(queryBody(question), queryAuth, keyHeader(newKey()))
    req ~> h.composition.routes.route ~> check { out = (status.intValue, responseAs[String]) }
    out
  }

  private def uncertaintyOf(body: String): Option[String] =
    scala.util.Try(read[QueryResponse](body)).toOption.flatMap(_.answer).flatMap(_.uncertainty)

  private val Questions = Vector(
    "How many distinct coauthors does Priya Raman have?",
    "Which community does Priya Raman belong to?",
    "How is Mira Okafor connected to Lena Fischer?",
    "Who are the coauthors of Priya Raman?",
    "Who connects the communities of Mira Okafor and Lena Fischer?"
  )

  test("C1: a failing and a throwing graph read reach the client as the kind code only") {
    val shownFailed = Vector.newBuilder[String]
    val shownThrown = Vector.newBuilder[String]
    val problems = Vector.newBuilder[String]
    val tried = Vector.newBuilder[String]
    Questions.foreach { q =>
      val (healthy, probe) = faultyHarness(None, throwInstead = false)
      val (s0, b0) = ask(healthy, q)
      leaksIn(b0).foreach(l => problems += s"healthy '$q': '$l' in $b0")
      val queries = probe.seen.asScala.toVector.distinct
      queries.foreach { name =>
        Vector(false, true).foreach { thrown =>
          val (h, _) = faultyHarness(Some(name), thrown)
          val (s, b) = ask(h, q)
          val outcome = scala.util.Try(read[QueryResponse](b).outcome).getOrElse("-")
          tried += s"'$q' healthy=$s0 ${name.wire} thrown=$thrown -> $s $outcome"
          leaksIn(b).foreach(l => problems += s"'$q', ${name.wire} thrown=$thrown: '$l' in $b")
          uncertaintyOf(b).foreach { u =>
            if (!thrown && u.contains(s"${name.wire} failed: TRANSIENT")) shownFailed += u
            if (thrown && u.contains(s"${name.wire} failed: UNDERLYING_FAILURE")) shownThrown += u
          }
        }
      }
    }
    val pr = problems.result()
    val log = tried.result().mkString("\n", "\n", "\n")
    info(s"requests: $log")
    withClue(pr.mkString("\n", "\n", "\n"))(pr shouldBe empty)
    // Non-vacuous: the client was shown the gap of a failed and of a thrown graph read.
    withClue(s"no ANSWERED response showed a failed-read gap: $log")(
      shownFailed.result() should not be empty
    )
    withClue(s"no ANSWERED response showed a thrown-read gap: $log")(
      shownThrown.result() should not be empty
    )
  }

  test("C1/E4: an embedder failure reaches the client as RETRYABLE or FINAL only") {
    Vector(true -> "RETRYABLE", false -> "FINAL").foreach { (retryable, kind) =>
      val h = harness(identity, e => new FailingEmbedder(e, retryable))
      val (s, b) = ask(h, Questions.head)
      withClue(b) {
        s shouldBe 200
        read[QueryResponse](b).outcome shouldBe "ANSWERED"
        leaksIn(b) shouldBe empty
        val u = uncertaintyOf(b).getOrElse(fail("the answer shows no uncertainty"))
        u should include(s"the query could not be embedded ($kind)")
      }
    }
  }
}
