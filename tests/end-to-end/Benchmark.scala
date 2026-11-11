package scholarchain.endtoend

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Paths}

import scholarchain.core.json.Utf8Order
import scholarchain.core.model.*
import scholarchain.rag.runtime.*

/**
 * The versioned benchmark question sets (the JSON files under `tests/resources/benchmark/v1`,
 * test-engineer, PENDING HUMAN APPROVAL) and the evaluator that runs one question through rag's
 * `CollaborationWorkflow` and scores it.
 *
 * GRAPH AND SEMANTIC ARE SCORED SEPARATELY.
 *   - GRAPH: every `graphLabels` entry must be found among the deterministic graph facts of the
 *     evidence package AND be cited by a VERIFIED answer claim; plus the outcome, the planned
 *     operations, window, metric and measure, the abstention shape, the audit and the safety of
 *     every graph read. A question passes or fails on these alone.
 *   - SEMANTIC: the subjects of the retrieved descriptive context are compared with the
 *     `semanticRelevant` labels (recall and precision), reported, never asserted: the embedder is a
 *     feature-hashing test embedder and the model is a keyword rule model, so these numbers give no
 *     evidence of real-model or real-embedding quality.
 *
 * Expected values come only from the data files. Nothing here derives one from the system.
 */
object Benchmark {

  final case class Question(
      id: String,
      version: Int,
      category: String,
      question: String,
      expectedOutcome: String,
      expectedOperations: Vector[String],
      expectedWindow: Option[String],
      expectedMetric: Option[String],
      expectedMeasure: Option[String],
      expectedCandidates: Option[Int],
      expectedTruncated: Option[Boolean],
      graphLabels: Vector[ujson.Obj],
      semanticRelevant: Vector[String],
      derivation: String
  )

  final case class Suite(
      name: String,
      version: String,
      approval: String,
      questions: Vector[Question]
  )

  private def optStr(o: ujson.Obj, k: String): Option[String] = o.value.get(k).flatMap(_.strOpt)

  def load(resource: String): Suite = {
    val stream = Option(getClass.getResourceAsStream(resource))
      .getOrElse(throw new AssertionError(s"benchmark resource $resource is missing"))
    val json =
      try ujson.read(new String(stream.readAllBytes(), UTF_8))
      finally stream.close()
    val qs = json("questions").arr.toVector.map { v =>
      val o = v.obj
      Question(
        o("id").str,
        o("version").num.toInt,
        o("category").str,
        o("question").str,
        o("expectedOutcome").str,
        o("expectedOperations").arr.toVector.map(_.str),
        optStr(o, "expectedWindow"),
        optStr(o, "expectedMetric"),
        optStr(o, "expectedMeasure"),
        o.value.get("expectedCandidates").flatMap(_.numOpt).map(_.toInt),
        o.value.get("expectedTruncated").flatMap(_.boolOpt),
        o("graphLabels").arr.toVector.map(_.obj),
        o("semanticRelevant").arr.toVector.map(_.str),
        o("derivation").str
      )
    }
    Suite(json("suite").str, json("suiteVersion").str, json("approval").str, qs)
  }

  /** One check of one question: a name, whether it held, and what was observed. */
  final case class Check(name: String, passed: Boolean, observed: String)

  /** The semantic scores of one question; reported, never asserted. */
  final case class SemanticScore(relevant: Int, retrieved: Int, relevantRetrieved: Int) {
    def recall: Option[Double] =
      if (relevant == 0) None else Some(relevantRetrieved.toDouble / relevant)
    def precision: Option[Double] =
      if (retrieved == 0) None else Some(relevantRetrieved.toDouble / retrieved)
  }

  final case class Scored(
      question: Question,
      result: Option[WorkflowResult],
      checks: Vector[Check],
      semantic: Option[SemanticScore]
  ) {
    def failed: Vector[Check] = checks.filterNot(_.passed)
    def graphPassed: Boolean = failed.isEmpty
  }

  private val Tolerance = 1e-4

  /** Whether one label holds for one fact. Symbols are resolved through the world. */
  def labelHolds(label: ujson.Obj, f: GraphFact, resolve: String => String): Boolean =
    label.value.forall { (k, v) =>
      k match {
        case "fact" => v.str == "*" || f.fact.wire == v.str
        case "window" => f.windowId.contains(resolve(v.str))
        case "nodes" => f.list(k) == v.arr.toVector.map(x => resolve(x.str))
        case "members" | "works" =>
          v.arr.toVector.map(x => resolve(x.str)).toSet.subsetOf(f.list(k).toSet)
        case _ =>
          v match {
            case ujson.Num(n) =>
              f.number(k).exists(x => math.abs(x - n) <= Tolerance * math.max(1.0, math.abs(n)))
            case ujson.Str(s) => f.id(k).contains(resolve(s)) || f.text(k).contains(s)
            case _ => false
          }
      }
    }

  /** Runs and scores one question in one world. */
  def score(world: RuntimeWorlds.World, q: Question, n: Int): Scored = {
    val text = world.expand(q.question)
    world.workflow().run(RuntimeWorlds.queryId(n), text) match {
      case Left(e) => Scored(q, None, Vector(Check("workflow ran", false, e)), None)
      case Right(r) => Scored(q, Some(r), checks(world, q, r), semantic(world, q, r))
    }
  }

  private def semantic(world: RuntimeWorlds.World, q: Question, r: WorkflowResult) =
    r.semantic
      .filter(_ => r.planned.isDefined && !r.outcome.equals(QueryOutcome.AbstainedIdentity))
      .map { s =>
        val retrieved = s.hits.map(_.metadata.subjectId).distinct
        val relevant = q.semanticRelevant.map(world.resolve).distinct
        SemanticScore(relevant.size, retrieved.size, retrieved.count(relevant.contains))
      }

  def checks(world: RuntimeWorlds.World, q: Question, r: WorkflowResult): Vector[Check] = {
    val b = Vector.newBuilder[Check]
    def check(name: String, ok: Boolean, observed: => String): Unit =
      b += Check(name, ok, if (ok) "" else observed)

    check(
      "outcome",
      r.outcome.wire == q.expectedOutcome,
      s"${r.outcome.wire}; ${r.failure.getOrElse("")}"
    )

    val ops = r.planned.toVector.flatMap(_.plan.operations).map(_.wire)
    q.expectedOperations.foreach(op =>
      check(s"plan has $op", ops.contains(op), s"planned ${ops.mkString(",")}")
    )
    q.expectedWindow.foreach(w =>
      check("window", r.planned.exists(_.windowId == w), s"${r.planned.map(_.windowId)}")
    )
    q.expectedMetric.foreach(m =>
      check(
        "ranking metric",
        r.planned.flatMap(_.plan.rankingMetric).exists(_.wire == m),
        s"${r.planned.flatMap(_.plan.rankingMetric).map(_.wire)}"
      )
    )
    q.expectedMeasure.foreach(m =>
      check(
        "bridge measure",
        r.planned.exists(_.bridgeMeasure.wire == m),
        s"${r.planned.map(_.bridgeMeasure.wire)}"
      )
    )

    // Graph labels: a fact that matches AND a VERIFIED claim that cites it.
    val facts = r.evidence.toVector.flatMap(_.facts.toVector)
    val verifiedCitations = r.answer.toVector
      .flatMap(_.claims)
      .filter(_.verificationStatus == VerificationStatus.Verified)
      .flatMap(_.evidenceIds)
      .toSet
    q.graphLabels.zipWithIndex.foreach { (label, i) =>
      val matching = facts.filter((_, f) => labelHolds(label, f, world.resolve)).map(_._1)
      check(
        s"label $i ${label("fact").str} is a graph fact",
        matching.nonEmpty,
        s"no fact matches ${ujson.write(label)}; facts: " +
          facts
            .map((_, f) => GraphFact.encode(f).getOrElse(f.fact.wire))
            .take(6)
            .mkString(" | ")
      )
      check(
        s"label $i ${label("fact").str} is cited by a VERIFIED claim",
        matching.exists(verifiedCitations.contains),
        s"verified citations ${verifiedCitations.size}; claims: " +
          r.answer.toVector
            .flatMap(_.claims)
            .map(c => s"${c.verificationStatus.wire}: ${c.text}")
            .take(4)
            .mkString(" | ")
      )
    }

    // Every numerical or path claim of the answer cites evidence; no contradicted claim is shown.
    r.answer.foreach { a =>
      a.claims.foreach { c =>
        check(
          s"claim ${c.ordinal} cites evidence",
          !RuntimeWorlds.isNumericOrPath(c.text) || c.evidenceIds.nonEmpty,
          c.text
        )
        check(
          s"claim ${c.ordinal} is not CONTRADICTED",
          c.verificationStatus != VerificationStatus.Contradicted,
          c.text
        )
      }
      check(
        "answer states identity confidence as uncalibrated",
        a.uncertainty.exists(_.contains("UNCALIBRATED")),
        a.uncertainty.getOrElse("no uncertainty")
      )
    }

    // Abstention shape.
    if (q.expectedOutcome == QueryOutcome.AbstainedIdentity.wire) {
      check(
        "no graph read after an identity abstention",
        world.graph.reads.isEmpty,
        s"${world.graph.reads.map(_.query.wire)}"
      )
      check("no answer after an identity abstention", r.answer.isEmpty, "an answer was composed")
      val first = r.abstentions.headOption
      q.expectedCandidates.foreach(n =>
        check(
          "candidate count",
          first.exists(_.candidates.size == n),
          s"${first.map(_.candidates.size)}"
        )
      )
      q.expectedTruncated.foreach(t =>
        check(
          "candidates truncated",
          first.exists(_.candidatesTruncated == t),
          s"${first.map(_.candidatesTruncated)}"
        )
      )
      check(
        "every candidate is UNCALIBRATED",
        r.abstentions
          .flatMap(_.candidates)
          .forall(_.identityConfidenceCalibration == ConfidenceCalibration.Uncalibrated),
        "a candidate claims a calibrated confidence"
      )
      check(
        "audit counts the unresolved name",
        r.audit.unresolvedNameCount >= 1,
        s"${r.audit.unresolvedNameCount}"
      )
    }
    if (q.expectedOutcome == QueryOutcome.RejectedPlan.wire) {
      check(
        "no directory lookup after a rejected plan",
        r.resolutions.isEmpty,
        s"${r.resolutions.size}"
      )
      check(
        "no graph read after a rejected plan",
        world.graph.reads.isEmpty,
        s"${world.graph.reads.map(_.query.wire)}"
      )
    }
    if (q.expectedOutcome == QueryOutcome.AbstainedEvidence.wire)
      check(
        "no answer claim is VERIFIED when abstaining on evidence",
        verifiedCitations.isEmpty,
        "verified claims exist"
      )

    // Graph-read safety: only allowlisted named queries with typed parameters reached the port.
    val problems = RuntimeWorlds.graphReadProblems(
      world.graph.reads,
      r.planned.toVector.flatMap(_.plan.operations)
    )
    check("every graph read is allowlisted and typed", problems.isEmpty, problems.mkString("; "))

    // Audit: present, of this outcome, persisted, and naming this answer.
    check("audit outcome", r.audit.outcome == r.outcome, r.audit.outcome.wire)
    check("audit persisted", r.auditWrite.complete, r.auditWrite.errors.mkString("; "))
    r.answer.foreach(a =>
      check(
        "audit answer hash",
        r.audit.answerHash == QueryAudit.answerHashOf(a).toOption,
        s"${r.audit.answerHash}"
      )
    )
    b.result()
  }

  /** A plain-text table of one suite's scores, for the test log. */
  def report(suite: Suite, scored: Vector[Scored]): Vector[String] = {
    val passed = scored.count(_.graphPassed)
    val withSem = scored.flatMap(s => s.semantic.map(s.question -> _))
    val labelled = withSem.filter(_._2.relevant > 0)
    val relevant = labelled.map(_._2.relevant).sum
    val hit = labelled.map(_._2.relevantRetrieved).sum
    val retrievedLabelled = labelled.map(_._2.retrieved).sum
    val unlabelledRetrieved = withSem.filter(_._2.relevant == 0).map(_._2.retrieved).sum
    def pct(a: Int, b: Int) = if (b == 0) "n/a" else f"${100.0 * a / b}%.1f%%"
    Vector(
      s"SUITE ${suite.name} ${suite.version} approval=${suite.approval} questions=${scored.size}",
      s"GRAPH (deterministic) passed=$passed failed=${scored.size - passed} of ${scored.size}",
      s"GRAPH by category: " + scored
        .groupBy(_.question.category)
        .toVector
        .sortBy(_._1)
        .map((c, ss) => s"$c ${ss.count(_.graphPassed)}/${ss.size}")
        .mkString(", ")
    ) ++ scored
      .filterNot(_.graphPassed)
      .map(s =>
        s"GRAPH FAIL ${s.question.id}: " + s.failed
          .map(c => s"${c.name} [${c.observed.take(300)}]")
          .mkString("; ")
      ) ++ Vector(
      s"SEMANTIC (descriptive, hash embedder, NOT evidence of real quality) questions that reached the semantic stage=${withSem.size}, " +
        s"with relevance labels=${labelled.size}",
      s"SEMANTIC micro recall=${pct(hit, relevant)} ($hit of $relevant relevant summaries retrieved), " +
        s"micro precision=${pct(hit, retrievedLabelled)} ($hit of $retrievedLabelled retrieved summaries relevant), " +
        s"summaries retrieved for questions with no relevant label=$unlabelledRetrieved"
    ) ++ labelled.map((q, s) =>
      s"SEMANTIC ${q.id}: relevant=${s.relevant} retrieved=${s.retrieved} relevantRetrieved=${s.relevantRetrieved}"
    )
  }

  /** The members of a community in the order the members query declares. */
  def sortedIds(ids: Vector[String]): Vector[String] = ids.sorted(using Utf8Order.ordering)

  def resourceExists(resource: String): Boolean = Option(getClass.getResource(resource)).isDefined

  def read(path: String): String = new String(Files.readAllBytes(Paths.get(path)), UTF_8)
}
