package scholarchain.adversarial

import org.apache.pekko.http.scaladsl.model.*
import org.scalatest.funsuite.AnyFunSuite
import scholarchain.endtoend.ServiceWorlds.Harness
import scholarchain.endtoend.{ServiceRouteSupport, ServiceWorlds}
import scholarchain.rag.runtime.PromptRegistry
import scholarchain.services.api.{ErrorBody, QueryResponse}
import upickle.default.read

/**
 * PROVING TESTS FOR PHASE 11 FINDING D-4 (stage S12, step e): the idempotency fingerprint covers
 * the request's meaning, not its raw bytes.
 *
 * The finding (code-reviewer pass D): the fingerprint was computed over the raw body, so
 * `{"question":"q"}` and `{"question":"q","mode":"AUTO"}`, which the API treats as the same request
 * (mode defaults to AUTO), conflicted under one key. Decided (service-engineer report 12): the
 * fingerprint covers {question exactly as sent, effective mode, constraints}, with an absent, null
 * or "AUTO" mode equal and absent, null or {} constraints equal; another question or another
 * effective mode under the same key is 409 IDEMPOTENCY_CONFLICT.
 *
 * Expected values come from that rule. A replay is the SAME job, carries `Idempotent-Replayed:
 * true`, and runs nothing again (the planner call count does not move).
 */
final class IdempotencyFingerprintAdversarialSpec extends AnyFunSuite with ServiceRouteSupport {

  private val Q = "How many distinct coauthors does Priya Raman have?"
  private val Qs = ujson.write(ujson.Str(Q))

  /** Bodies that mean the same request: question Q, mode AUTO, no constraints. */
  private val SameMeaning = Vector(
    s"""{"question":$Qs}""",
    s"""{"question":$Qs,"mode":"AUTO"}""",
    s"""{"question":$Qs,"mode":null}""",
    s"""{"question":$Qs,"constraints":{}}""",
    s"""{"question":$Qs,"constraints":null}""",
    s"""{ "mode" : "AUTO", "constraints" : {}, "question" : $Qs }"""
  )

  private def post(h: Harness, body: String, key: String) = {
    var out: (StatusCode, String, Option[String]) = (StatusCodes.ImATeapot, "", None)
    Post("/v1/query", jsonEntity(body)).withHeaders(queryAuth, keyHeader(key)) ~>
      h.composition.routes.route ~> check {
        out = (status, responseAs[String], header("Idempotent-Replayed").map(_.value))
      }
    out
  }

  test("D-4: absent, null and AUTO mode, absent, null and {} constraints replay one job") {
    SameMeaning.indices.foreach { first =>
      val h = open(ServiceWorlds.known())
      val key = newKey()
      val (s0, b0, r0) = post(h, SameMeaning(first), key)
      withClue(s"first body ${SameMeaning(first)}: $b0")(s0 shouldBe StatusCodes.OK)
      r0 shouldBe None
      val job = read[QueryResponse](b0).jobId
      val planned = h.llm.callsOf(PromptRegistry.PlannerName)
      SameMeaning.indices.filterNot(_ == first).foreach { i =>
        val (s, b, replayed) = post(h, SameMeaning(i), key)
        withClue(s"first ${SameMeaning(first)}, then ${SameMeaning(i)}: $b") {
          s shouldBe StatusCodes.OK
          replayed shouldBe Some("true")
          read[QueryResponse](b).jobId shouldBe job
        }
      }
      h.llm.callsOf(PromptRegistry.PlannerName) shouldBe planned
      storedJobs(h).size shouldBe 1
    }
  }

  test("D-4: a different question or ASYNC versus AUTO under one key is 409 IDEMPOTENCY_CONFLICT") {
    val h = open(ServiceWorlds.known())
    val key = newKey()
    post(h, s"""{"question":$Qs}""", key)._1 shouldBe StatusCodes.OK
    val conflicts = Vector(
      s"""{"question":${ujson.write(ujson.Str(Q + " "))}}""",
      s"""{"question":"Who has the most publications?"}""",
      s"""{"question":$Qs,"mode":"ASYNC"}"""
    )
    conflicts.foreach { body =>
      val (s, b, _) = post(h, body, key)
      withClue(s"$body: $b") {
        s shouldBe StatusCodes.Conflict
        read[ErrorBody](b).code shouldBe "IDEMPOTENCY_CONFLICT"
      }
    }
    // And the other way round: an ASYNC first request, then the same question with no mode (AUTO).
    val key2 = newKey()
    post(h, s"""{"question":$Qs,"mode":"ASYNC"}""", key2)._1 shouldBe StatusCodes.Accepted
    Vector(s"""{"question":$Qs}""", s"""{"question":$Qs,"mode":null}""").foreach { body =>
      val (s, b, _) = post(h, body, key2)
      withClue(s"$body after ASYNC: $b") {
        s shouldBe StatusCodes.Conflict
        read[ErrorBody](b).code shouldBe "IDEMPOTENCY_CONFLICT"
      }
    }
  }
}
