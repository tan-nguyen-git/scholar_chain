package scholarchain.rag.runtime

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers

class SynthesisReplyDiagnosisSpec extends AnyFunSuite with Matchers {

  private val Canary = "CANARYVALUE9z"
  private val Ev = "ev:" + "a" * 64

  private def assertion(
      kind: String = "COAUTHOR_COUNT",
      extra: String = "",
      value: String = "5",
      drop: Option[String] = None,
      evidenceId: String = Ev
  ): String = {
    val fields = Vector(
      "kind" -> s""""$kind"""",
      "evidenceId" -> s""""$evidenceId"""",
      "subjectId" -> "null",
      "objectId" -> "null",
      "field" -> "\"DISTINCT_COAUTHOR_COUNT\"",
      "value" -> value,
      "text" -> "null",
      "windowId" -> "null"
    ).filterNot((k, _) => drop.contains(k))
    "{" + fields.map((k, v) => s""""$k":$v""").mkString(",") + extra + "}"
  }

  private def claim(
      text: String = "A claim.",
      assertions: Vector[String] = Vector(assertion()),
      ids: String = s""""$Ev"""",
      extra: String = ""
  ): String =
    s"""{"text":"$text","evidenceIds":[$ids],"assertions":[${assertions.mkString(",")}]$extra}"""

  private def reply(claims: Vector[String] = Vector(claim()), extra: String = ""): String =
    s"""{"claims":[${claims.mkString(",")}]$extra}"""

  private def noLeak(d: SynthesisReplyDiagnosis): Unit = {
    d.render should not include Canary
    d.render should not include Ev
    d.render should not include "How many"
    ()
  }

  test("a valid reply is accepted by the schema, with a note that content rules did not run") {
    val d = SynthesisReplyDiagnosis.diagnose(reply())
    d.decision shouldBe "ACCEPTED_BY_SCHEMA"
    d.claims.size shouldBe 1
    d.claims.head.assertionCount shouldBe Some(1)
    d.claims.head.badKindCount shouldBe 0
    d.claims.head.badEvidenceIdCount shouldBe 0
    d.render should include("note=content-rules-not-run")
    noLeak(d)
  }

  test("a renamed top-level key is reported as missing and unexpected") {
    val d = SynthesisReplyDiagnosis.diagnose(s"""{"answer":[${claim(text = Canary)}]}""")
    d.decision shouldBe "SCHEMA_VIOLATION"
    d.missingKeys shouldBe Vector("claims")
    d.unexpectedKeys shouldBe Vector("answer")
    noLeak(d)
  }

  test("extra top-level and claim keys are reported by name only") {
    val d = SynthesisReplyDiagnosis.diagnose(
      reply(
        Vector(claim(extra = s""","reasoning":"$Canary"""")),
        extra = s""","summary":"$Canary""""
      )
    )
    d.decision shouldBe "SCHEMA_VIOLATION"
    d.unexpectedKeys shouldBe Vector("summary")
    d.claims.head.unexpectedKeys shouldBe Vector("reasoning")
    noLeak(d)
  }

  test("renamed assertion keys (subject, object) are reported inside the claim") {
    val a =
      s"""{"kind":"COAUTHOR_COUNT","evidenceId":"$Ev","subject":"$Canary","object":null,""" +
        """"field":"x","value":1,"text":null,"windowId":null}"""
    val d = SynthesisReplyDiagnosis.diagnose(reply(Vector(claim(assertions = Vector(a)))))
    d.decision shouldBe "SCHEMA_VIOLATION"
    d.claims.head.assertionUnexpectedKeys.toSet shouldBe Set("subject", "object")
    d.claims.head.assertionMissingKeys.toSet shouldBe Set("subjectId", "objectId")
    noLeak(d)
  }

  test("a missing null assertion key is reported as missing") {
    val d = SynthesisReplyDiagnosis.diagnose(
      reply(Vector(claim(assertions = Vector(assertion(drop = Some("windowId"))))))
    )
    d.decision shouldBe "SCHEMA_VIOLATION"
    d.claims.head.assertionMissingKeys shouldBe Vector("windowId")
    noLeak(d)
  }

  test("an unknown or forbidden kind is counted, never shown") {
    val d = SynthesisReplyDiagnosis.diagnose(
      reply(
        Vector(
          claim(assertions =
            Vector(assertion(kind = Canary), assertion(kind = "EVIDENCE_EXISTS"), assertion())
          )
        )
      )
    )
    d.decision shouldBe "SCHEMA_VIOLATION"
    d.claims.head.badKindCount shouldBe 2
    noLeak(d)
  }

  test("a string where a number is expected is refused and typed, not echoed") {
    val d = SynthesisReplyDiagnosis.diagnose(
      reply(Vector(claim(assertions = Vector(assertion(value = s""""$Canary"""")))))
    )
    d.decision shouldBe "SCHEMA_VIOLATION"
    d.claims.head.assertionKeyTypes should contain("value:string")
    noLeak(d)
  }

  test("a malformed evidence ID is counted, and duplicates or too many ids are refused") {
    val bad = SynthesisReplyDiagnosis.diagnose(
      reply(
        Vector(claim(ids = s""""$Canary"""", assertions = Vector(assertion(evidenceId = Canary))))
      )
    )
    bad.decision shouldBe "SCHEMA_VIOLATION"
    bad.claims.head.badEvidenceIdCount shouldBe 2
    noLeak(bad)
    val dup = SynthesisReplyDiagnosis.diagnose(reply(Vector(claim(ids = s""""$Ev","$Ev""""))))
    dup.decision shouldBe "SCHEMA_VIOLATION"
    noLeak(dup)
  }

  test("an over-long text and too many claims or assertions are refused with counts only") {
    val long = SynthesisReplyDiagnosis.diagnose(reply(Vector(claim(text = Canary * 100))))
    long.decision shouldBe "SCHEMA_VIOLATION"
    long.claims.head.textChars shouldBe Some(Canary.length * 100)
    noLeak(long)
    val many = SynthesisReplyDiagnosis.diagnose(reply(Vector.fill(13)(claim())))
    many.decision shouldBe "SCHEMA_VIOLATION"
    many.claims.size shouldBe 13
    val manyA =
      SynthesisReplyDiagnosis.diagnose(
        reply(Vector(claim(assertions = Vector.fill(13)(assertion()))))
      )
    manyA.decision shouldBe "SCHEMA_VIOLATION"
    manyA.claims.head.assertionCount shouldBe Some(13)
    noLeak(manyA)
  }

  test("a fenced or prose reply and a blank reply are reported by code only") {
    val f = SynthesisReplyDiagnosis.diagnose(s"$Canary\n```json\n${reply()}\n```")
    f.decision shouldBe "NOT_A_JSON_OBJECT"
    f.keys shouldBe empty
    noLeak(f)
    SynthesisReplyDiagnosis.diagnose(null).decision shouldBe "EMPTY_OUTPUT"
  }

  test("a claim that is not an object, and odd key names, never echo values") {
    val d = SynthesisReplyDiagnosis.diagnose(
      s"""{"claims":["$Canary",{"$Canary is odd":1,"text":"x","evidenceIds":[],"assertions":[]}]}"""
    )
    d.decision shouldBe "SCHEMA_VIOLATION"
    d.claims(1).unexpectedKeys shouldBe Vector("<non-identifier-key>")
    noLeak(d)
  }

  test("path scrubbing keeps known keys and indexes and hides anything else") {
    SynthesisReplyDiagnosis.scrubPath("$.claims[0].assertions[2].kind") shouldBe
      "$.claims[0].assertions[2].kind"
    SynthesisReplyDiagnosis.scrubPath(s"$$.claims[0].$Canary") shouldBe "$.claims[0].<key>"
    SynthesisReplyDiagnosis.scrubPath(s"$$.claims[$Canary]") shouldBe "$.claims[?]"
    SynthesisReplyDiagnosis.scrubPath("x" * 5000) shouldBe "<path>"
  }

  test("the expected keys equal the required keys of the registered answer schema") {
    val s = ujson.read(PromptTexts.SynthesisSchema)
    s("required").arr.map(_.str).toVector shouldBe SynthesisReplyDiagnosis.TopKeys
    val c = s("properties")("claims")("items")
    c("required").arr.map(_.str).toVector shouldBe SynthesisReplyDiagnosis.ClaimKeys
    c("properties")("assertions")("items")("required").arr.map(_.str).toVector shouldBe
      SynthesisReplyDiagnosis.AssertionKeys
  }

  test("the output is bounded for a huge reply") {
    val d = SynthesisReplyDiagnosis.diagnose(reply(Vector.fill(100)(claim())))
    d.claims.size should be <= SynthesisReplyDiagnosis.MaxClaims
    noLeak(d)
  }
}
