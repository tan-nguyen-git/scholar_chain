package scholarchain.endtoend

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.core.model.QueryOperation

/**
 * THE BENCHMARK SUITE ON THE KNOWN GRAPH (stage S12; Phase 9 human decision 5: test-engineer owns
 * the questions and labels, the human approves them; this file does NOT mark them approved).
 *
 * Each question of `benchmark/v1/known-graph.json` runs through rag's `CollaborationWorkflow` over
 * the production storage adapters and their fakes ([[RuntimeWorlds.Known]]) with the local rule
 * model, and is one test here: its graph checks pass or fail on their own. The last test prints the
 * suite report with the deterministic-graph result and the semantic-retrieval result in separate
 * sections, with sample sizes.
 *
 * What a pass means: the runtime, as wired here, produced the hand-derived graph facts and verified
 * the claims built on them. It does not mean a language model would: the rule model is keyword
 * rules, and the semantic numbers come from a feature-hashing embedder.
 */
final class KnownGraphBenchmarkSpec extends AnyFunSuite with Matchers {
  private val suite = Benchmark.load("/benchmark/v1/known-graph.json")

  private lazy val scored: Vector[Benchmark.Scored] =
    suite.questions.zipWithIndex.map((q, i) =>
      Benchmark.score(RuntimeWorlds.Known.world(), q, 10_000 + i)
    )

  test("the known-graph suite is versioned, pending approval, and covers every required category") {
    suite.version shouldBe "1.0.0"
    suite.approval shouldBe "PENDING_HUMAN_APPROVAL"
    suite.questions.size should be >= 30
    suite.questions.map(_.id).distinct.size shouldBe suite.questions.size
    suite.questions.foreach { q =>
      q.version should be >= 1
      q.derivation.trim should not be empty
    }
    val categories = suite.questions.map(_.category).toSet
    QueryOperation.values.foreach(op => withClue(op.wire)(categories should contain(op.wire)))
    Vector("ABSTENTION_AMBIGUOUS", "ABSTENTION_UNKNOWN", "ABSTENTION_NO_EVIDENCE", "INJECTION")
      .foreach(c => categories should contain(c))
  }

  suite.questions.zipWithIndex.foreach { (q, i) =>
    test(s"${q.id} [${q.category}] ${q.question}") {
      val s = scored(i)
      withClue(
        s"${q.id} failed graph checks: " +
          s.failed.map(c => s"${c.name} [${c.observed.take(600)}]").mkString(" ;; ") + "\n"
      ) {
        s.failed shouldBe empty
      }
    }
  }

  test("report: deterministic graph retrieval and semantic retrieval, scored separately") {
    val lines = Benchmark.report(suite, scored)
    lines.foreach(info(_))
    // Separation: no semantic evidence ID is ever a graph fact of the same query.
    scored.flatMap(_.result).foreach { r =>
      r.evidence.foreach { ev =>
        ev.semanticEvidenceIds.toSet.intersect(ev.facts.keySet) shouldBe empty
        ev.semanticEvidenceIds.toSet.intersect(ev.graphEvidenceIds.toSet) shouldBe empty
      }
    }
    lines.exists(_.startsWith("GRAPH (deterministic)")) shouldBe true
    lines.exists(_.startsWith("SEMANTIC (descriptive")) shouldBe true
  }
}
