package scholarchain.endtoend

import java.time.Instant

import org.apache.pekko.http.scaladsl.model.*
import org.scalatest.funsuite.AnyFunSuite
import scholarchain.core.ids.{IdKind, StableIds}
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.endtoend.RuntimeWorlds.Known
import scholarchain.endtoend.ServiceWorlds.Harness
import scholarchain.rag.runtime.*
import scholarchain.services.api.*
import upickle.default.read

/**
 * THE END-TO-END API TEST (stage S12, Phase 10 step f; spec gate "at least one end-to-end API test
 * reaches an evidence-backed answer using bounded fixtures").
 *
 * `POST /v1/query` -> job -> `GET /v1/jobs/{jobId}` -> `GET /v1/jobs/{jobId}/result` -> `GET
 * /v1/evidence/{id}` for EVERY evidence link and every evidence ID of the audit -> `GET
 * /v1/explain/{queryId}`, through the services composition over the known graph and the real
 * storage adapters on their fakes (ServiceWorlds).
 *
 * EXPECTED VALUES are derived from the hand-drawn known graph (RuntimeWorlds.Known), not from the
 * services or rag code: edges R1-R2, R1-R3, R2-R3, R3-R4, R4-R5, one 2024 work each; so Priya Raman
 * (R3) has exactly 3 distinct coauthors (R1, R2, R4), and the only shortest path from Mira Okafor
 * (R1) to Lena Fischer (R5) is R1 - R3 - R4 - R5 (3 hops; the next path, via R2, has 4).
 *
 * The model is rag's LocalRuleModel with every drafted claim text prefixed by a marker, so the test
 * can show the model's own text reaches no response and no store. It is keyword rules, not a model.
 */
final class ServiceApiEndToEndSpec extends AnyFunSuite with ServiceRouteSupport {
  private val K = Known.K
  private val Marker = "MODELTEXT-E2E-9137"

  private def markedModel: ScriptedLlmPort =
    new ScriptedLlmPort(
      LocalRuleModel.DefaultModel,
      req =>
        if (req.promptName != PromptRegistry.SynthesisName) new LocalRuleModel().respond(req)
        else {
          val d = LocalRuleModel.synthesize(req.data)
          d("claims").arr.foreach(c => c.obj("text") = s"$Marker ${c.obj("text").str}")
          Right(ujson.write(d))
        }
    )

  // ---- tokens of a shown claim text ------------------------------------------------------------

  private val IdToken = "[A-Za-z][A-Za-z0-9_.-]*:[^\\s,()]+".r
  private val WindowToken = "\\b(?:range|yearly|rolling)-\\d{4}(?:-\\d{4})?\\b".r
  private val NumberToken = "(?<![A-Za-z0-9_])\\d+(?:\\.\\d+)?".r
  private val ResearcherToken = "scr:v1:[0-9a-f]{64}|orcid:\\d{4}-\\d{4}-\\d{4}-\\d{3}[0-9X]".r
  private val WorkToken = "dblp:[^\\s,]+".r

  /** The numbers a text states, once IDs and window names (which hold digits) are removed. */
  private def numbersIn(text: String): Vector[Double] =
    NumberToken
      .findAllIn(WindowToken.replaceAllIn(IdToken.replaceAllIn(text, " "), " "))
      .toVector
      .map(_.toDouble)

  private def close(a: Double, b: Double): Boolean = math.abs(a - b) <= 0.00005 * math.max(1, b)

  // ---- one HTTP exchange -------------------------------------------------------------------------

  private final case class Exchange(status: StatusCode, body: String, headers: Seq[HttpHeader])

  private def send(h: Harness, request: HttpRequest): Exchange = {
    var x: Exchange = null
    request ~> h.composition.routes.route ~> check {
      x = Exchange(status, responseAs[String], headers)
    }
    x
  }

  private def get(h: Harness, path: String): Exchange =
    send(h, Get(path).withHeaders(readAuth))

  /** An evidence item fetched through the API, with its graph fact when it is graph evidence. */
  private final case class Fetched(response: EvidenceResponse, fact: Option[GraphFact])

  private def fetchEvidence(h: Harness, id: String, all: Vector[String]): Fetched = {
    val x = get(h, s"/v1/evidence/$id")
    withClue(s"GET /v1/evidence/$id: ${x.body}") { x.status shouldBe StatusCodes.OK }
    all.foreach(b => withClue(s"evidence body of $id: ")(x.body should not include b))
    val e = read[EvidenceResponse](x.body)
    e.evidenceId shouldBe id
    e.sourceRecords should not be empty
    e.sourceRecords shouldBe e.provenance.sources
    e.provenance.pipelineRunId should not be empty
    val graph = Set("METRIC", "GRAPH_PATH", "COMMUNITY_SUMMARY").contains(e.evidenceType) &&
      (e.sourceVersion.startsWith("graph:") || e.sourceVersion.startsWith("identity:"))
    val fact =
      if (!graph) None
      else {
        val content = e.supportingContent.getOrElse(fail(s"graph evidence $id has no content"))
        Some(Json.decode[GraphFact](content).fold(err => fail(err.message), identity))
      }
    Fetched(e, fact)
  }

  /** What one lifecycle observed through the API. */
  private final case class Lifecycle(
      queryId: String,
      jobId: String,
      result: QueryResponse,
      answer: AnswerResponse,
      evidence: Map[String, Fetched],
      explain: ExplainResponse,
      bodies: Vector[String]
  )

  private def lifecycle(h: Harness, question: String, mode: String): Lifecycle = {
    val bodies = Vector.newBuilder[String]
    // 1. Submit.
    val submitted = send(h, postQuery(queryBody(question, mode), queryAuth, keyHeader(newKey())))
    bodies += submitted.body
    val (queryId, jobId, syncResult) = mode match {
      case "ASYNC" =>
        withClue(submitted.body)(submitted.status shouldBe StatusCodes.Accepted)
        val a = read[AcceptedResponse](submitted.body)
        a.state shouldBe "ACCEPTED"
        a.links shouldBe Links(
          s"/v1/jobs/${a.jobId}",
          s"/v1/jobs/${a.jobId}/result",
          s"/v1/explain/${a.queryId}"
        )
        submitted.headers.find(_.is("location")).map(_.value) shouldBe Some(a.links.job)
        (a.queryId, a.jobId, None)
      case _ =>
        withClue(submitted.body)(submitted.status shouldBe StatusCodes.OK)
        val r = read[QueryResponse](submitted.body)
        (r.queryId, r.jobId, Some(r))
    }
    IdKind.Query.isValid(queryId) shouldBe true
    IdKind.Job.isValid(jobId) shouldBe true

    // 2. The job record.
    val jobBody =
      awaitJob(h, jobId)(j => j("state").str == "SUCCEEDED" || j("state").str == "FAILED")
    bodies += ujson.write(jobBody)
    val job = read[JobView](ujson.write(jobBody))
    withClue(ujson.write(jobBody)) {
      job.state shouldBe "SUCCEEDED"
      job.recordedState shouldBe "SUCCEEDED"
      job.queryId shouldBe queryId
      job.stage shouldBe Some("AUDIT")
      job.overdue shouldBe false
      job.error shouldBe None
      job.completedAt should not be empty
      val created = Instant.parse(job.createdAt)
      Instant.parse(job.updatedAt).isBefore(created) shouldBe false
      Instant.parse(job.completedAt.get).isBefore(created) shouldBe false
      Instant.parse(job.deadlineAt).isBefore(created) shouldBe false
      job.result.map(_.outcome) shouldBe Some("ANSWERED")
      job.result.map(_.answerStored) shouldBe Some(true)
      job.result.map(_.auditStored) shouldBe Some(true)
      job.links shouldBe Links.of(queryId, jobId)
    }

    // 3. The result.
    val res = get(h, s"/v1/jobs/$jobId/result")
    bodies += res.body
    withClue(res.body)(res.status shouldBe StatusCodes.OK)
    val result = read[QueryResponse](res.body)
    syncResult.foreach(s => s.answer shouldBe result.answer)
    result.queryId shouldBe queryId
    result.jobId shouldBe jobId
    result.state shouldBe "SUCCEEDED"
    result.outcome shouldBe "ANSWERED"
    val answer = result.answer.getOrElse(fail("an ANSWERED result without an answer"))
    answer.queryId shouldBe queryId
    // Identity confidence is UNCALIBRATED (er-researcher-v1 untuned), stated in the response.
    result.identityConfidence.calibration shouldBe "UNCALIBRATED"
    result.identityConfidence.identityPolicyVersion shouldBe h.runtime.identityPolicyVersion
    result.notes.exists(_.contains("UNCALIBRATED")) shouldBe true
    // One link per answer evidence ID, each to the evidence route.
    result.evidence.map(_.evidenceId) shouldBe answer.evidenceIds
    result.evidence.foreach(l => l.href shouldBe s"/v1/evidence/${l.evidenceId}")
    // The job's result pointer pins exactly this answer: its hash is the hash of the canonical JSON.
    job.result.flatMap(_.evidenceBundleId) shouldBe Some(answer.evidenceBundleId)
    job.result.flatMap(_.answerHash) shouldBe Some(
      StableIds.textHash(Json.encode(answer).fold(e => fail(e.message), identity))
    )

    // 4. The explanation.
    val ex = get(h, s"/v1/explain/$queryId")
    bodies += ex.body
    withClue(ex.body)(ex.status shouldBe StatusCodes.OK)
    val explain = read[ExplainResponse](ex.body)

    // 5. Every evidence ID: the answer's, every claim's and every one the audit lists.
    val ids =
      (answer.evidenceIds ++ answer.claims.flatMap(_.evidenceIds) ++ explain.evidenceIds).distinct
    val evidence = ids.map { id =>
      val f = fetchEvidence(h, id, Vector(Marker))
      f.response.bundleId shouldBe answer.evidenceBundleId
      f.response.queryId shouldBe queryId
      id -> f
    }.toMap
    Lifecycle(queryId, jobId, result, answer, evidence, explain, bodies.result())
  }

  /**
   * Every shown claim: VERIFIED, cites evidence when it states a number or a path, and every
   * number, researcher ID and work ID it states is in the content of the evidence it cites, as the
   * evidence API returned it.
   */
  private def claimsBacked(l: Lifecycle): Unit =
    l.answer.claims.foreach { c =>
      withClue(s"claim ${c.ordinal} '${c.text}': ") {
        c.verificationStatus shouldBe VerificationStatus.Verified
        c.text should not include Marker
        if (RuntimeWorlds.isNumericOrPath(c.text)) c.evidenceIds should not be empty
        c.evidenceIds.foreach(id => l.answer.evidenceIds should contain(id))
        val cited = c.evidenceIds.map(l.evidence)
        val facts = cited.flatMap(_.fact)
        val numbers = facts.flatMap(_.numbers.values)
        numbersIn(c.text).foreach { n =>
          withClue(s"stated number $n vs cited evidence numbers $numbers: ") {
            numbers.exists(close(n, _)) shouldBe true
          }
        }
        val researchers = facts.flatMap(_.researchers).toSet
        ResearcherToken.findAllIn(c.text).foreach(r => researchers should contain(r))
        val works =
          (facts.flatMap(_.list(FactKeys.Works)) ++ cited.flatMap(_.response.workIds)).toSet
        WorkToken.findAllIn(c.text).map(_.stripSuffix(".")).foreach(w => works should contain(w))
      }
    }

  /**
   * The explanation states what the persisted audit (version 2) holds, and agrees with the answer.
   */
  private def explainConsistent(h: Harness, l: Lifecycle): Unit = {
    val x = l.explain
    val answer = l.answer
    x.queryId shouldBe l.queryId
    x.outcome shouldBe "ANSWERED"
    x.evidenceBundleId shouldBe Some(answer.evidenceBundleId)
    answer.evidenceIds.foreach(id => x.evidenceIds should contain(id))
    x.answerHash shouldBe Some(
      StableIds.textHash(Json.encode(answer).fold(e => fail(e.message), identity))
    )
    x.verifierVersion should not be empty
    x.promptVersions should not be empty
    x.modelVersions should not be empty
    x.stagesExecuted should contain(AgentRole.Audit.wire)
    x.scoreComponentsAvailable shouldBe true
    // Review fix (2): explain states that it reports the audit, not the job, first.
    x.notes.headOption shouldBe Some(scholarchain.services.app.ExplainService.AuditNotJobNote)
    x.scoreComponents.map(_.evidenceId) shouldBe x.evidenceIds
    // Version 2 per-claim entries against the answer the user received.
    val shown = x.claims.filter(_.shownOrdinal.isDefined)
    shown.size shouldBe answer.claims.size
    x.counters.claims shouldBe x.claims.size
    x.counters.shownClaims shouldBe answer.claims.size
    shown.foreach { e =>
      val c = answer.claims(e.shownOrdinal.get)
      e.shownTextHash shouldBe Some(StableIds.textHash(c.text))
      e.status shouldBe c.verificationStatus
      Set(ClaimAction.Kept, ClaimAction.Weakened) should contain(e.action)
      if (e.action == ClaimAction.Kept) e.status shouldBe VerificationStatus.Verified
    }
    x.claims.filter(_.shownOrdinal.isEmpty).foreach { e =>
      e.action shouldBe ClaimAction.Removed
      e.shownTextHash shouldBe None
    }
    x.claims.map(_.ordinal) shouldBe x.claims.indices.toVector
    // It is the persisted audit, not a recomputation.
    val stored = storedAudit(h, l.queryId)
    stored.schemaVersion shouldBe 2
    stored.claims shouldBe x.claims
    stored.evidenceIds shouldBe x.evidenceIds
    stored.answerHash shouldBe x.answerHash
    QueryAudit.againstAnswer(stored, answer) shouldBe empty
  }

  /**
   * Field names that would hold hidden reasoning or model text: none may appear in an explanation.
   */
  private val ReasoningKeys = Set(
    "reasoning",
    "chainofthought",
    "thought",
    "thoughts",
    "thinking",
    "rationale",
    "draft",
    "modeltext",
    "rawoutput",
    "completion",
    "responsetext",
    "claimtext",
    "scratchpad"
  )

  private def keys(v: ujson.Value): Vector[String] = v match {
    case o: ujson.Obj => o.value.toVector.flatMap((k, x) => k +: keys(x))
    case a: ujson.Arr => a.value.toVector.flatMap(keys)
    case _ => Vector.empty
  }

  private def noModelTextAnywhere(h: Harness, l: Lifecycle): Unit = {
    val explainJson = ujson.read(l.bodies.last)
    keys(explainJson).map(_.toLowerCase).filter(ReasoningKeys.contains) shouldBe empty
    explainJson("llmCalls").arr.foreach(c =>
      c.obj.keySet.toSet.subsetOf(
        Set(
          "role",
          "promptName",
          "promptVersion",
          "modelId",
          "modelVersion",
          "attempt",
          "outcome",
          "rejectionCode",
          "inputTokens",
          "outputTokens",
          "latencyMillis"
        )
      ) shouldBe true
    )
    l.bodies.foreach(b => b should not include Marker)
    persistedTexts(h).foreach((where, text) => withClue(where)(text should not include Marker))
  }

  test("E2E: a coauthor-count question, ASYNC, from POST /v1/query to evidence and explain") {
    val h = open(ServiceWorlds.known(llm = markedModel))
    val l = lifecycle(h, "How many distinct coauthors does Priya Raman have?", "ASYNC")
    claimsBacked(l)
    // The decided value: R3's neighbours in the diagram are R1, R2 and R4.
    val counts = l.evidence.values
      .flatMap(_.fact)
      .filter(f =>
        f.fact == FactKind.MetricValue && f.id(FactKeys.Researcher).contains(K.R3) &&
          f.text(FactKeys.Metric).contains("DISTINCT_COAUTHOR_COUNT")
      )
    counts should not be empty
    counts.foreach(_.number(FactKeys.Value) shouldBe Some(3.0))
    val stated = l.answer.claims.filter(_.text.contains("distinct coauthors"))
    stated should not be empty
    stated.foreach { c =>
      c.text should include(K.R3)
      numbersIn(c.text) should contain(3.0)
    }
    // Identity evidence, where returned, says UNCALIBRATED.
    l.evidence.values.flatMap(_.fact).filter(_.fact == FactKind.ResearcherIdentity).foreach { f =>
      f.text(FactKeys.Calibration) shouldBe Some(ConfidenceCalibration.Uncalibrated.wire)
    }
    explainConsistent(h, l)
    noModelTextAnywhere(h, l)
    info(
      s"coauthor count: ${l.answer.claims.size} claims, ${l.evidence.size} evidence IDs resolved " +
        "through GET /v1/evidence"
    )
  }

  test("E2E: a shortest-path question, synchronous, every hop backed by evidence content") {
    val h = open(ServiceWorlds.known(llm = markedModel))
    val l = lifecycle(h, "What is the shortest path between Mira Okafor and Lena Fischer?", "AUTO")
    claimsBacked(l)
    val facts = l.evidence.values.flatMap(_.fact).toVector
    // The decided path: R1 - R3 - R4 - R5, 3 hops.
    val paths = facts.filter(_.fact == FactKind.Path)
    paths should not be empty
    paths.foreach { p =>
      p.list(FactKeys.Nodes) shouldBe Vector(K.R1, K.R3, K.R4, K.R5)
      p.number(FactKeys.Hops) shouldBe Some(3.0)
    }
    // A shown claim cites the path.
    val pathIds = l.evidence.collect {
      case (id, f) if f.fact.exists(_.fact == FactKind.Path) => id
    }
    l.answer.claims.exists(_.evidenceIds.exists(pathIds.toSet.contains)) shouldBe true
    // Every hop item, as the evidence API returns it, is one known edge with its one 2024 work.
    val expectedHops = Vector(K.R1 -> K.R3, K.R3 -> K.R4, K.R4 -> K.R5)
    val hops = l.evidence.values.filter(_.fact.exists(_.fact == FactKind.PathHop)).toVector
    hops.map(_.response.graphPath.getOrElse(Vector.empty).toSet).toSet shouldBe
      expectedHops.map((a, b) => Set(a, b)).toSet
    hops.foreach { f =>
      val Vector(a, b) = f.response.graphPath.get
      f.response.workIds shouldBe Vector(K.workOf(a, b))
      f.response.evidenceType shouldBe "GRAPH_PATH"
      f.response.provenance.pipelineRunId shouldBe Known.SparkRun
    }
    // A path claim names only researchers on the path.
    l.answer.claims.filter(_.text.toLowerCase.contains("path")).foreach { c =>
      ResearcherToken
        .findAllIn(c.text)
        .foreach(r => Vector(K.R1, K.R3, K.R4, K.R5) should contain(r))
    }
    explainConsistent(h, l)
    noModelTextAnywhere(h, l)
  }

  test("E2E: the evidence route reads rag's index and the persisted bundle, not the workflow") {
    // After the query, the in-memory workflow result is gone; a second composition over the SAME
    // stores (a new process in effect) still resolves every evidence ID and the explanation.
    val h = open(ServiceWorlds.known())
    val l = lifecycle(h, "How many distinct coauthors does Priya Raman have?", "AUTO")
    val again = open(
      ServiceWorlds.known(dynamoClient = Some(h.world.stores.dynamo))
    )
    // The second harness has its own S3 fake; the evidence route needs only DynamoDB (index and
    // bundles), so every evidence ID resolves there too.
    l.evidence.keys.foreach { id =>
      val x = send(again, Get(s"/v1/evidence/$id").withHeaders(readAuth))
      withClue(id)(x.status shouldBe StatusCodes.OK)
      read[EvidenceResponse](x.body).bundleId shouldBe l.answer.evidenceBundleId
    }
    // The explanation lives in the audit object store, which the second harness does not share.
    send(again, Get(s"/v1/explain/${l.queryId}").withHeaders(readAuth)).status shouldBe
      StatusCodes.NotFound
  }
}
