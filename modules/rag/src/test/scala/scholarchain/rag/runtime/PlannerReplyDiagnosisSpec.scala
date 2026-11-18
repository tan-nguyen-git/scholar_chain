package scholarchain.rag.runtime

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers

class PlannerReplyDiagnosisSpec extends AnyFunSuite with Matchers {

  private val Canary = "CANARYVALUE9z"

  private def reply(
      ops: String = "\"COAUTHOR_BREADTH\"",
      names: String = "",
      yearFrom: String = "null",
      drop: Option[String] = None,
      extra: String = ""
  ): String = {
    val fields = Vector(
      "operations" -> s"[$ops]",
      "researcherNames" -> s"[$names]",
      "communityIds" -> "[]",
      "yearFrom" -> yearFrom,
      "yearTo" -> "null",
      "rankingMetric" -> "null",
      "bridgeMeasure" -> "null",
      "topicTerms" -> "[]",
      "institutionTerms" -> "[]",
      "venueTerms" -> "[]",
      "semanticContext" -> "true"
    ).filterNot((k, _) => drop.contains(k))
    "{" + fields.map((k, v) => s""""$k":$v""").mkString(",") + extra + "}"
  }

  private def noLeak(d: PlannerReplyDiagnosis): Unit = {
    d.render should not include Canary
    d.render should not include "How many"
  }

  test("a valid reply is accepted by the same decision as production") {
    val d = PlannerReplyDiagnosis.diagnose(reply())
    d.decision shouldBe "ACCEPTED_BY_SCHEMA"
    d.isJsonObject shouldBe true
    d.missingKeys shouldBe empty
    d.unexpectedKeys shouldBe empty
    d.keys.map(_.name) shouldBe PlannerReplyDiagnosis.ExpectedKeys
    d.keys.find(_.name == "operations").get.arrayLength shouldBe Some(1)
    d.keys.find(_.name == "yearFrom").get.jsonType shouldBe "null"
  }

  test("the expected keys equal the required keys of the registered schema") {
    val required = ujson.read(PromptTexts.PlannerSchema)("required").arr.map(_.str).toVector
    required shouldBe PlannerReplyDiagnosis.ExpectedKeys
  }

  test("an extra key is reported by name and type only") {
    val d = PlannerReplyDiagnosis.diagnose(reply(extra = s""","reasoning":"$Canary step 1""""))
    d.decision shouldBe "SCHEMA_VIOLATION"
    d.unexpectedKeys shouldBe Vector("reasoning")
    d.keys.find(_.name == "reasoning").get.jsonType shouldBe "string"
    noLeak(d)
  }

  test("a key name that is not a short identifier is not echoed") {
    val d = PlannerReplyDiagnosis.diagnose(reply(extra = s""","$Canary is a long phrase":1"""))
    d.unexpectedKeys shouldBe Vector("<non-identifier-key>")
    noLeak(d)
  }

  test("a wrapper object shows every expected key missing and the wrapper key unexpected") {
    val d = PlannerReplyDiagnosis.diagnose(s"""{"plan":${reply(names = "\"" + Canary + "\"")}}""")
    d.decision shouldBe "SCHEMA_VIOLATION"
    d.unexpectedKeys shouldBe Vector("plan")
    d.missingKeys shouldBe PlannerReplyDiagnosis.ExpectedKeys
    d.keys.map(k => k.name -> k.jsonType) shouldBe Vector("plan" -> "object")
    noLeak(d)
  }

  test("a wrong enum value gives a path and code but not the value") {
    val d = PlannerReplyDiagnosis.diagnose(reply(ops = s""""$Canary""""))
    d.decision shouldBe "SCHEMA_VIOLATION"
    d.errorPaths should not be empty
    d.errorPaths.foreach(_ should startWith("$"))
    noLeak(d)
  }

  test("a string where a number is expected is refused without the string") {
    val d = PlannerReplyDiagnosis.diagnose(reply(yearFrom = s""""$Canary""""))
    d.decision shouldBe "SCHEMA_VIOLATION"
    d.keys.find(_.name == "yearFrom").get.jsonType shouldBe "string"
    noLeak(d)
  }

  test("a missing null key is listed as missing") {
    val d = PlannerReplyDiagnosis.diagnose(reply(drop = Some("venueTerms")))
    d.decision shouldBe "SCHEMA_VIOLATION"
    d.missingKeys shouldBe Vector("venueTerms")
    noLeak(d)
  }

  test("duplicate and too many items are refused without the items") {
    val dup = PlannerReplyDiagnosis.diagnose(reply(names = s""""$Canary","$Canary""""))
    dup.decision shouldBe "SCHEMA_VIOLATION"
    noLeak(dup)
    val many =
      PlannerReplyDiagnosis.diagnose(
        reply(names = (1 to 5).map(i => s""""$Canary$i"""").mkString(","))
      )
    many.decision shouldBe "SCHEMA_VIOLATION"
    many.keys.find(_.name == "researcherNames").get.arrayLength shouldBe Some(5)
    noLeak(many)
  }

  test("a fenced or prose reply is reported by its code and shows no key or text") {
    val d = PlannerReplyDiagnosis.diagnose(s"Here $Canary:\n```json\n${reply()}\n```")
    d.decision shouldBe "NOT_A_JSON_OBJECT"
    d.isJsonObject shouldBe false
    d.keys shouldBe empty
    noLeak(d)
  }

  test("blank, null and non-object text are handled") {
    PlannerReplyDiagnosis.diagnose("  ").decision shouldBe "EMPTY_OUTPUT"
    PlannerReplyDiagnosis.diagnose(null).decision shouldBe "EMPTY_OUTPUT"
    val a = PlannerReplyDiagnosis.diagnose(s"""["$Canary"]""")
    a.decision shouldBe "NOT_A_JSON_OBJECT"
    noLeak(a)
  }

  test("path scrubbing keeps expected keys and indexes and hides anything else") {
    PlannerReplyDiagnosis.scrubPath("$.operations[0]") shouldBe "$.operations[0]"
    PlannerReplyDiagnosis.scrubPath("researcherNames[1]") shouldBe "$.researcherNames[1]"
    PlannerReplyDiagnosis.scrubPath(s"$$.$Canary") shouldBe "$.<key>"
    PlannerReplyDiagnosis.scrubPath(s"$$.operations[$Canary]") shouldBe "$.operations[?]"
    PlannerReplyDiagnosis.scrubPath("$") shouldBe "$"
    PlannerReplyDiagnosis.scrubPath("$.a b.c") shouldBe "$.<key>.<key>"
    PlannerReplyDiagnosis.scrubPath(null) shouldBe "$.<key>"
    PlannerReplyDiagnosis.scrubPath("$.operations[" + "9" * 5000).length should be <= 200
    PlannerReplyDiagnosis.scrubPath("x" * 5000) shouldBe "<path>"
  }

  test("the rendered diagnosis is bounded for a reply with many keys") {
    val many = (1 to 200).map(i => s""""k$i":"$Canary"""").mkString("{", ",", "}")
    val d = PlannerReplyDiagnosis.diagnose(many)
    d.keys.size should be <= PlannerReplyDiagnosis.MaxKeys
    d.unexpectedKeys.size should be <= PlannerReplyDiagnosis.MaxKeys
    noLeak(d)
  }

  test("the rendered text says the content rules were not run, for every decision") {
    PlannerReplyDiagnosis.diagnose(reply()).render should include("note=content-rules-not-run")
    PlannerReplyDiagnosis.diagnose("x").render should include("note=content-rules-not-run")
  }
}
