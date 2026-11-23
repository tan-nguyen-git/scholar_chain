package scholarchain.datasets.validation

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Files

import scala.jdk.CollectionConverters.*

import org.scalatest.funsuite.AnyFunSuite

import Manifest.Obj

/**
 * Guards the frozen retrieval and answer benchmark v1 (Phase 16). Reads files only. It never
 * regenerates the benchmark and never writes.
 */
class BenchmarkSpec extends AnyFunSuite {

  private val Dir = "datasets/benchmarks/retrieval-answer-v1"
  private val Generator = "datasets/scripts/build-retrieval-benchmark.py"

  /** checksums.sha256 lines: "<sha>  <path relative to the benchmark directory>". */
  private lazy val checksums: Vector[(String, String)] = {
    val line = "^([0-9a-f]{64})  (\\S+)$".r
    Files.readAllLines(Repo.path(s"$Dir/checksums.sha256"), UTF_8).asScala.toVector.map {
      case line(sha, name) => name -> sha
      case other => fail(s"checksums.sha256: malformed line '$other'")
    }
  }

  private lazy val manifestEntry: Obj = Manifest.root.get("benchmarks") match {
    case Some(m: Map[?, ?]) =>
      m.asInstanceOf[Obj].get("retrieval_answer_v1") match {
        case Some(e: Map[?, ?]) => e.asInstanceOf[Obj]
        case other => fail(s"benchmarks.retrieval_answer_v1 is not a mapping: $other")
      }
    case other => fail(s"manifest has no benchmarks mapping: $other")
  }

  /** YAML 1.2 is a superset of JSON, so the snakeyaml-engine loader parses one JSON line. */
  private def parseLine(l: String): Obj = Yaml.load(l) match {
    case m: Map[?, ?] => m.asInstanceOf[Obj]
    case other => fail(s"line is not a JSON object: $other")
  }

  private def lines(rel: String): Vector[String] =
    Files.readAllLines(Repo.path(rel), UTF_8).asScala.toVector.filter(_.trim.nonEmpty)

  private lazy val questions: Vector[Obj] = lines(s"$Dir/questions.jsonl").map(parseLine)

  private def strOf(o: Obj, k: String): String = o.get(k) match {
    case Some(s: String) => s
    case other => fail(s"$k is not a string: $other")
  }

  private def relevance(q: Obj): Obj = q("relevance").asInstanceOf[Obj]

  private def binaryRelevant(q: Obj): Vector[Any] = relevance(q)("binary_relevant") match {
    case v: Vector[?] => v
    case other => fail(s"binary_relevant is not a list: $other")
  }

  private def relevantWorks(q: Obj): Vector[Any] = q("relevant_works") match {
    case v: Vector[?] => v
    case other => fail(s"relevant_works is not a list: $other")
  }

  test("checksums.sha256 lists the seven expected files") {
    assert(
      checksums.map(_._1).toSet == Set(
        "README.md",
        "build-summary.json",
        "questions.jsonl",
        "review-sample.jsonl",
        "review-sheet-template.csv",
        "templates.json",
        "../../scripts/build-retrieval-benchmark.py"
      )
    )
  }

  test("every file and the generator match checksums.sha256") {
    val base = Repo.path(Dir)
    for ((name, sha) <- checksums) {
      val actual = Hash.sha256(base.resolve(name).normalize)
      assert(actual == sha, s"$name: recorded $sha, observed $actual")
    }
  }

  test("the manifest benchmarks values equal the files") {
    import Manifest.*
    assert(str(manifestEntry, "directory") == Dir)
    assert(str(manifestEntry, "generator") == Generator)
    assert(str(manifestEntry, "generator_sha256") == Hash.sha256(Repo.path(Generator)))
    assert(
      str(manifestEntry, "observed.questions_jsonl_sha256") ==
        Hash.sha256(Repo.path(s"$Dir/questions.jsonl"))
    )
    assert(
      str(manifestEntry, "observed.review_sample_jsonl_sha256") ==
        Hash.sha256(Repo.path(s"$Dir/review-sample.jsonl"))
    )
    assert(long(manifestEntry, "observed.question_count") == lines(s"$Dir/questions.jsonl").size)
    assert(
      long(manifestEntry, "observed.review_sample_count") == lines(s"$Dir/review-sample.jsonl").size
    )
    val answered = questions.count(q => strOf(q, "expected_outcome") == "ANSWERED")
    val abstain = questions.count(q => strOf(q, "expected_outcome") == "ABSTAIN_NO_EVIDENCE")
    assert(long(manifestEntry, "observed.answered") == answered)
    assert(long(manifestEntry, "observed.abstain_no_evidence") == abstain)
    assert(long(manifestEntry, "seed") == 20261123L)
  }

  test("counts: 63 questions, 59 answered, 4 abstain, 7 review-sample") {
    assert(questions.size == 63)
    assert(questions.count(q => strOf(q, "expected_outcome") == "ANSWERED") == 59)
    assert(questions.count(q => strOf(q, "expected_outcome") == "ABSTAIN_NO_EVIDENCE") == 4)
    assert(
      questions.map(q => strOf(q, "expected_outcome")).toSet ==
        Set("ANSWERED", "ABSTAIN_NO_EVIDENCE")
    )
    assert(lines(s"$Dir/review-sample.jsonl").size == 7)
  }

  test("question ids are unique and the review sample is a subset of the questions") {
    val ids = questions.map(q => strOf(q, "id"))
    assert(ids.distinct.size == ids.size)
    val sampleIds = lines(s"$Dir/review-sample.jsonl").map(l => strOf(parseLine(l), "id"))
    assert(sampleIds.distinct.size == sampleIds.size)
    assert(sampleIds.forall(ids.contains), "review sample holds an id that is not a question")
  }

  test("every questions.jsonl line is a JSON object with the expected keys") {
    val expectedKeys = Set(
      "answer",
      "benchmark_id",
      "benchmark_version",
      "expected_outcome",
      "graph",
      "id",
      "notes",
      "params",
      "question",
      "relevance",
      "relevant_works",
      "rule",
      "template"
    ) + "window"
    assert(questions.nonEmpty)
    for (q <- questions) {
      assert(q.keySet == expectedKeys, s"${q.get("id")}: keys ${q.keySet}")
      assert(strOf(q, "benchmark_id") == "scholarchain-retrieval-answer-benchmark")
      assert(strOf(q, "benchmark_version") == "1.0.0")
      assert(relevance(q).keySet == Set("binary_relevant", "graded", "grading"))
    }
    assert(
      questions.map(q => strOf(q, "template")).toSet == Set(
        "COAUTHORS_OF",
        "SHORTEST_PATH",
        "COMMUNITY_OF",
        "BRIDGE_RESEARCHERS",
        "TOP_COLLABORATORS_WINDOW"
      )
    )
  }

  test("binary_relevant is empty only for abstain questions") {
    for (q <- questions) {
      val abstain = strOf(q, "expected_outcome") == "ABSTAIN_NO_EVIDENCE"
      if (abstain) assert(binaryRelevant(q).isEmpty, s"${q("id")}: abstain has labels")
      else assert(binaryRelevant(q).nonEmpty, s"${q("id")}: empty relevant set")
    }
  }

  test("relevant_works is empty only for abstain, BRIDGE_RESEARCHERS and known-graph questions") {
    for (q <- questions if relevantWorks(q).isEmpty) {
      val ok = strOf(q, "expected_outcome") == "ABSTAIN_NO_EVIDENCE" ||
        strOf(q, "template") == "BRIDGE_RESEARCHERS" || strOf(q, "graph") == "known-graph"
      assert(ok, s"${q("id")}: no relevant_works and not an allowed exception")
    }
    for (
      q <- questions
      if strOf(q, "graph") == "dblp-10000" && strOf(q, "template") != "BRIDGE_RESEARCHERS" &&
        strOf(q, "expected_outcome") == "ANSWERED"
    ) assert(relevantWorks(q).nonEmpty, s"${q("id")}: dblp answered question without evidence")
  }

  test("graded labels cover exactly the binary relevant items") {
    for (q <- questions) {
      val graded = relevance(q)("graded").asInstanceOf[Obj].keySet
      assert(graded == binaryRelevant(q).map(String.valueOf).toSet, s"${q("id")}: graded mismatch")
    }
  }
}
