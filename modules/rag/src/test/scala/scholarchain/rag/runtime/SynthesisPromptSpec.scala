package scholarchain.rag.runtime

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.core.json.Json
import scholarchain.core.model.ClaimCheckKind

/** Synthesis prompt 1.2.0: the registered text names the exact keys and kinds, example is valid. */
class SynthesisPromptSpec extends AnyFunSuite with Matchers {

  private val instructions = PromptRegistry.synthesis.instructions

  private val example: String =
    instructions.linesIterator.filter(_.startsWith("{")).toVector match {
      case Vector(one) => one
      case other => fail(s"expected exactly one example line, found ${other.size}")
    }

  test("the synthesis prompt is version 1.2.0 and the schema is unchanged") {
    PromptRegistry.synthesis.record.promptVersion shouldBe "1.2.0"
    PromptRegistry.synthesis.record.outputSchemaVersion shouldBe "1.0.0"
    instructions should include("version 1.2.0")
  }

  test("the text names claims, every claim key, every assertion key and every kind, quoted") {
    SynthesisReplyDiagnosis.TopKeys.foreach(k => instructions should include("\"" + k + "\""))
    SynthesisReplyDiagnosis.ClaimKeys.foreach(k => instructions should include("\"" + k + "\""))
    SynthesisReplyDiagnosis.AssertionKeys.foreach(k => instructions should include("\"" + k + "\""))
    val kinds = ClaimCheckKind.values.toVector.map(_.wire).filterNot(_ == "EVIDENCE_EXISTS")
    kinds.size shouldBe 9
    kinds.foreach(k => instructions should include(k + ":"))
    instructions should include("EVIDENCE_EXISTS is not allowed")
  }

  test("the text forbids the drifted names, states the bounds and says the service adds notices") {
    Vector("claimId", "claimType", "notCovered", "identityNotice", "subject or object").foreach(w =>
      instructions should include(w)
    )
    instructions should include("exactly one key, \"claims\"")
    instructions should include("at most 12")
    instructions should include("The service itself adds the identity notice")
    instructions should include("The service itself lists the missing evidence")
    instructions should not include "Assert EVERYTHING"
    instructions should not include "How many coauthors"
  }

  test("the embedded example decodes and validates with the production DraftAnswer decoder") {
    Json.decode[DraftAnswer](example).isRight shouldBe true
    val d = SynthesisReplyDiagnosis.diagnose(example)
    d.decision shouldBe "ACCEPTED_BY_SCHEMA"
    d.claims.head.badKindCount shouldBe 0
    d.claims.head.badEvidenceIdCount shouldBe 0
    d.render should endWith("note=content-rules-not-run")
  }

  private val Ev = "ev:" + "a" * 64

  private def assertionObj(subjectKey: String, objectKey: String): String =
    s"""{"kind":"COAUTHOR_COUNT","evidenceId":"$Ev","$subjectKey":null,"$objectKey":null,""" +
      """"field":null,"value":null,"text":null,"windowId":null}"""

  private def claimObj(a: String): String =
    s"""{"claimId":"c1","claimType":"x","text":"t","evidenceIds":["$Ev"],"assertions":[$a]}"""

  test("the three drifted live shapes are rejected, with the same missing and unexpected sets") {
    val a = assertionObj("subject", "object")
    val c = claimObj(a)
    val shapes = Vector(
      s"""{"answerStatus":"x","claims":[$c],"notCovered":[],"identityNotice":"x"}""" ->
        Set("answerStatus", "notCovered", "identityNotice"),
      s"""{"schemaVersion":"x","question":"x","claims":[$c],"uncoveredAspects":[]}""" ->
        Set("schemaVersion", "question", "uncoveredAspects"),
      """{"schemaVersion":"x","question":"x","answerSummary":"x","claims":[""" + c +
        """],"uncoveredTopics":[],"identityNotice":"x"}""" ->
        Set("schemaVersion", "question", "answerSummary", "uncoveredTopics", "identityNotice")
    )
    shapes.foreach { (json, unexpected) =>
      Json.decode[DraftAnswer](json).isLeft shouldBe true
      val d = SynthesisReplyDiagnosis.diagnose(json)
      d.decision shouldBe "SCHEMA_VIOLATION"
      d.missingKeys shouldBe empty
      d.unexpectedKeys.toSet shouldBe unexpected
      d.claims.head.unexpectedKeys.toSet shouldBe Set("claimId", "claimType")
      d.claims.head.missingKeys shouldBe empty
      d.claims.head.assertionMissingKeys.toSet shouldBe Set("subjectId", "objectId")
      d.claims.head.assertionUnexpectedKeys.toSet shouldBe Set("subject", "object")
      d.render should endWith("note=content-rules-not-run")
    }
  }
}
