package scholarchain.rag.runtime

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.core.json.Json

/** Planner prompt 1.1.0: the registered text names the exact keys and its example is valid. */
class PlannerPromptSpec extends AnyFunSuite with Matchers {

  private val instructions = PromptRegistry.planner.instructions

  private val example: String =
    instructions.linesIterator.filter(_.startsWith("{")).toVector match {
      case Vector(one) => one
      case other => fail(s"expected exactly one example line, found ${other.size}")
    }

  test("the planner prompt is version 1.1.0 and the schema is unchanged") {
    PromptRegistry.PlannerVersion shouldBe "1.1.0"
    PromptRegistry.planner.record.promptVersion shouldBe "1.1.0"
    PromptRegistry.planner.record.outputSchemaVersion shouldBe "1.0.0"
    instructions should include("version 1.1.0")
  }

  test("the registered text contains every required key name, quoted") {
    PlannerReplyDiagnosis.ExpectedKeys.foreach(k => instructions should include("\"" + k + "\""))
    PlannerReplyDiagnosis.ExpectedKeys.size shouldBe 11
  }

  test("the embedded example decodes and validates with the production PlanDraft decoder") {
    val decoded = Json.decode[PlanDraft](example)
    decoded.isRight shouldBe true
    ujson.read(example).obj.keys.toVector shouldBe PlannerReplyDiagnosis.ExpectedKeys
    PlannerReplyDiagnosis.diagnose(example).decision shouldBe "ACCEPTED_BY_SCHEMA"
  }

  test("the instructions say every key is required, forbid windowId and hold no question") {
    instructions should include("exactly these eleven keys")
    instructions should include("Every key is required")
    instructions should include("windowId")
    instructions should not include "How many coauthors"
    instructions should not include "Jiawei"
  }

  test("a reply with exactly the drifted key names seen from the live model is rejected") {
    val drifted =
      """{"operations":["COAUTHOR_BREADTH"],"researchers":[],"communityIds":[],"topics":[],""" +
        """"institutions":[],"venues":[],"yearFrom":null,"yearTo":null,"windowId":null,""" +
        """"rankingMetric":null,"bridgeMeasure":null}"""
    Json.decode[PlanDraft](drifted).isLeft shouldBe true
    val d = PlannerReplyDiagnosis.diagnose(drifted)
    d.decision shouldBe "SCHEMA_VIOLATION"
    d.missingKeys.toSet shouldBe
      Set("researcherNames", "topicTerms", "institutionTerms", "venueTerms", "semanticContext")
    d.unexpectedKeys.toSet shouldBe
      Set("researchers", "topics", "institutions", "venues", "windowId")
  }

  test("a model returning the drifted keys is rejected by the planner with no plan") {
    val drifted =
      """{"operations":["COAUTHOR_BREADTH"],"researchers":[],"communityIds":[],"topics":[],""" +
        """"institutions":[],"venues":[],"yearFrom":null,"yearTo":null,"windowId":null,""" +
        """"rankingMetric":null,"bridgeMeasure":null}"""
    val out = new QueryPlannerAgent(
      ScriptedLlmPort.sequence(
        ScriptedLlmPort.DefaultModel,
        Map(PromptRegistry.PlannerName -> Vector(drifted, drifted))
      ),
      RuntimeFixtures.config
    ).plan(RuntimeFixtures.queryId(10), "How many coauthors does a researcher have?")
    out.planned.isLeft shouldBe true
    out.call.get.attempts.flatMap(_.rejection.map(_.reason.wire)).distinct shouldBe
      Vector("SCHEMA_VIOLATION")
  }
}
