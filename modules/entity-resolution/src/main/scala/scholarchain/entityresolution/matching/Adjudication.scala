package scholarchain.entityresolution.matching

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}

import scholarchain.core.json.Json
import scholarchain.core.model.{
  AdjudicationCandidate,
  AdjudicationModelOutput,
  AdjudicationRequest,
  AdjudicationResponse,
  AdjudicationVerdict,
  CandidateVerdict,
  LinkKind,
  MatchMethod,
  MatchOutcome,
  MatchPath,
  MatchPolicy,
  Provenance,
  SourceRef
}

/**
 * Port to a language model. It receives a validated core [[AdjudicationRequest]] and returns RAW
 * JSON text, which this module parses strictly. No implementation in this repository calls a
 * network service: the offline stubs below are deterministic, and a real model needs a written cost
 * approval.
 */
trait ModelPort {
  def modelVersion: String
  def promptVersion: String
  def complete(request: AdjudicationRequest): Either[String, String]
}

/** Deterministic stub that abstains on every candidate. The default offline model. */
final class AbstainStubModel(
    val modelVersion: String = "stub-abstain-v1",
    val promptVersion: String = "adjudication-prompt-v1"
) extends ModelPort {
  def complete(request: AdjudicationRequest): Either[String, String] =
    Json
      .encode(
        AdjudicationModelOutput(
          AdjudicationModelOutput.family.current,
          request.candidates
            .map(c =>
              CandidateVerdict(
                c.candidateId,
                AdjudicationVerdict.Abstain,
                0.0,
                Vector("STUB_ABSTAIN")
              )
            )
        )
      )
      .left
      .map(_.message)
}

/**
 * Deterministic scripted stub for tests and replay fixtures: returns the verdict scripted for a
 * candidate ID, ABSTAIN for every other candidate. `rawOverride` replaces the whole reply, to test
 * strict parsing of malformed model output.
 */
final class ScriptedStubModel(
    script: Map[String, (AdjudicationVerdict, Double)],
    val modelVersion: String = "stub-scripted-v1",
    val promptVersion: String = "adjudication-prompt-v1",
    rawOverride: Option[String] = None
) extends ModelPort {
  var calls: Int = 0

  def complete(request: AdjudicationRequest): Either[String, String] = {
    calls += 1
    rawOverride match {
      case Some(raw) => Right(raw)
      case None =>
        Json
          .encode(
            AdjudicationModelOutput(
              AdjudicationModelOutput.family.current,
              request.candidates.map { c =>
                val (v, conf) = script.getOrElse(c.candidateId, (AdjudicationVerdict.Abstain, 0.0))
                CandidateVerdict(c.candidateId, v, conf, Vector(s"SCRIPTED_${v.wire}"))
              }
            )
          )
          .left
          .map(_.message)
    }
  }
}

/** Cache of adjudication responses, keyed by the core cache key (input hash + versions). */
trait AdjudicationCache {
  def get(cacheKey: String): Option[AdjudicationResponse]
  def put(response: AdjudicationResponse): Unit
}

final class InMemoryAdjudicationCache extends AdjudicationCache {
  private val store = scala.collection.mutable.LinkedHashMap.empty[String, AdjudicationResponse]
  def get(cacheKey: String): Option[AdjudicationResponse] = store.get(cacheKey)
  def put(response: AdjudicationResponse): Unit = store(response.cacheKey) = response
  def size: Int = store.size
}

/** One canonical-JSON file per response under `dir`; the file name is the hash digits. */
final class FileAdjudicationCache(dir: Path) extends AdjudicationCache {
  private def file(key: String): Path = dir.resolve(key.stripPrefix("sha256:") + ".json")

  def get(cacheKey: String): Option[AdjudicationResponse] = {
    val f = file(cacheKey)
    if (!Files.isRegularFile(f)) None
    else Json.decode[AdjudicationResponse](new String(Files.readAllBytes(f), UTF_8)).toOption
  }

  def put(response: AdjudicationResponse): Unit = {
    Files.createDirectories(dir)
    val json = Json.encode(response).fold(e => throw new IllegalStateException(e.message), identity)
    Files.write(file(response.cacheKey), (json + "\n").getBytes(UTF_8))
    ()
  }
}

/** Counters of one adjudication pass. */
final case class AdjudicationStats(
    eligible: Int = 0,
    sent: Int = 0,
    cappedOut: Int = 0,
    requests: Int = 0,
    cacheHits: Int = 0,
    cacheInvalid: Int = 0,
    modelCalls: Int = 0,
    invalidOutput: Int = 0,
    accepted: Int = 0,
    rejected: Int = 0,
    abstained: Int = 0
)

/**
 * Bounded LLM adjudication. Only PROBABILISTIC pairs that are UNRESOLVED and inside the policy's
 * adjudication band are sent, at most `maxItemsPerRun` of them (smallest candidate IDs first).
 * Exact-rule decisions and CONFLICT decisions are never sent. The reply is parsed with the strict
 * core schema (unknown keys rejected), checked to name exactly the supplied candidate IDs, cached,
 * and applied. ABSTAIN leaves the pair UNRESOLVED. The model returns verdicts, never identifiers:
 * the decided pair is always the pair that was supplied.
 */
final class AdjudicationService(
    policy: MatchPolicy,
    port: ModelPort,
    cache: AdjudicationCache,
    runId: String,
    transformationVersion: String,
    codeVersion: Option[String],
    chunkSize: Int = 20
) {

  def isEligible(e: PairEvaluation): Boolean =
    e.method == MatchMethod.Probabilistic && e.outcome == MatchOutcome.Unresolved &&
      MatchPolicy.inAdjudicationBand(policy, e.score)

  private def facts(e: PairEvaluation): Map[String, String] = {
    def cut(s: String): String = s.take(AdjudicationCandidate.MaxFactChars)
    Map(
      "source_name" -> e.source.rawName,
      "target_name" -> e.target.rawName,
      "source_title" -> e.source.title,
      "target_title" -> e.target.title,
      "source_year" -> e.source.year.map(_.toString).getOrElse(""),
      "target_year" -> e.target.year.map(_.toString).getOrElse(""),
      "source_venue" -> e.source.venueKey.getOrElse(""),
      "target_venue" -> e.target.venueKey.getOrElse("")
    ).collect { case (k, v) if v.trim.nonEmpty => k -> cut(v) }
  }

  private def provenance(es: Seq[PairEvaluation]): Provenance = {
    val refs: Vector[SourceRef] =
      es.flatMap(e => Seq(e.source.sourceRef, e.target.sourceRef))
        .distinct
        .sorted(using SourceRef.ordering)
        .toVector
    Provenance
      .create(refs, runId, "er.adjudication", transformationVersion, codeVersion)
      .fold(e => throw new IllegalStateException(e.message), identity)
  }

  /** Adjudicates the eligible pairs of `evals` and returns every pair, in input order. */
  def run(evals: Vector[PairEvaluation]): (Vector[PairEvaluation], AdjudicationStats) = {
    val eligible = evals.filter(isEligible).sortBy(_.candidateId)
    val cap = policy.adjudication.maxItemsPerRun.toInt
    val (sent, capped) = eligible.splitAt(cap)
    val updates = scala.collection.mutable.Map.empty[String, PairEvaluation]
    var stats =
      AdjudicationStats(eligible = eligible.size, sent = sent.size, cappedOut = capped.size)

    capped.foreach(e =>
      updates(e.candidateId) = e.copy(reasonCodes = e.reasonCodes :+ "ADJUDICATION_CAP_REACHED")
    )
    sent.groupBy(_.source.mentionId).toVector.sortBy(_._1).foreach { (_, group) =>
      group.sortBy(_.candidateId).grouped(chunkSize).foreach { chunk =>
        stats = stats.copy(requests = stats.requests + 1)
        val candidates = chunk
          .map(e => AdjudicationCandidate(e.candidateId, e.target.mentionId, e.features, facts(e)))
        AdjudicationRequest.create(
          LinkKind.MentionToResearcher,
          chunk.head.source.mentionId,
          candidates.toVector,
          port.promptVersion,
          port.modelVersion,
          policy.policyVersion,
          provenance(chunk)
        ) match {
          case Left(err) =>
            stats = stats.copy(invalidOutput = stats.invalidOutput + 1)
            chunk.foreach(e =>
              updates(e.candidateId) =
                e.copy(reasonCodes = e.reasonCodes :+ "ADJUDICATION_REQUEST_INVALID")
            )
            val _ = err
          case Right(request) =>
            obtain(request, chunk, stats) match {
              case (Some(response), s2) =>
                stats = s2
                val byId = response.verdicts.map(v => v.candidateId -> v).toMap
                chunk.foreach { e =>
                  val (applied, s3) = apply(e, byId(e.candidateId), response, stats)
                  stats = s3
                  updates(e.candidateId) = applied
                }
              case (None, s2) =>
                stats = s2
                chunk.foreach(e =>
                  updates(e.candidateId) =
                    e.copy(reasonCodes = e.reasonCodes :+ "ADJUDICATION_UNAVAILABLE")
                )
            }
        }
      }
    }
    (evals.map(e => updates.getOrElse(e.candidateId, e)), stats)
  }

  private def obtain(
      request: AdjudicationRequest,
      chunk: Vector[PairEvaluation],
      stats: AdjudicationStats
  ): (Option[AdjudicationResponse], AdjudicationStats) =
    cache.get(request.cacheKey) match {
      case Some(cached) =>
        AdjudicationResponse.validateAgainst(cached, request) match {
          case Right(ok) => (Some(ok), stats.copy(cacheHits = stats.cacheHits + 1))
          case Left(_) => call(request, chunk, stats.copy(cacheInvalid = stats.cacheInvalid + 1))
        }
      case None => call(request, chunk, stats)
    }

  private def call(
      request: AdjudicationRequest,
      chunk: Vector[PairEvaluation],
      stats: AdjudicationStats
  ): (Option[AdjudicationResponse], AdjudicationStats) = {
    val s = stats.copy(modelCalls = stats.modelCalls + 1)
    val parsed: Either[String, AdjudicationResponse] =
      port
        .complete(request)
        .flatMap(raw => Json.decode[AdjudicationModelOutput](raw).left.map(_.message))
        .flatMap(out =>
          AdjudicationResponse.create(request, out, provenance(chunk)).left.map(_.message)
        )
    parsed match {
      case Right(resp) =>
        cache.put(resp)
        (Some(resp), s)
      case Left(_) => (None, s.copy(invalidOutput = s.invalidOutput + 1))
    }
  }

  private def apply(
      e: PairEvaluation,
      v: CandidateVerdict,
      response: AdjudicationResponse,
      stats: AdjudicationStats
  ): (PairEvaluation, AdjudicationStats) = {
    val versions = e.copy(
      modelVersion = Some(response.modelVersion),
      promptVersion = Some(response.promptVersion)
    )
    v.verdict match {
      case AdjudicationVerdict.Accept =>
        (
          versions.copy(
            outcome = MatchOutcome.Accepted,
            method = MatchMethod.LlmAdjudication,
            path = MatchPath.LlmAdjudicated,
            rulesFired = e.rulesFired :+ "LLM_ADJUDICATION",
            reasonCodes = (e.reasonCodes :+ "LLM_ACCEPT") ++ v.reasonCodes,
            confidence = v.confidence
          ),
          stats.copy(accepted = stats.accepted + 1)
        )
      case AdjudicationVerdict.Reject =>
        (
          versions.copy(
            outcome = MatchOutcome.Rejected,
            method = MatchMethod.LlmAdjudication,
            path = MatchPath.LlmAdjudicated,
            rulesFired = e.rulesFired :+ "LLM_ADJUDICATION",
            reasonCodes = (e.reasonCodes :+ "LLM_REJECT") ++ v.reasonCodes,
            confidence = v.confidence
          ),
          stats.copy(rejected = stats.rejected + 1)
        )
      case AdjudicationVerdict.Abstain =>
        (
          versions.copy(
            rulesFired = e.rulesFired :+ "LLM_ADJUDICATION_CONSULTED",
            reasonCodes = (e.reasonCodes :+ "LLM_ABSTAINED") ++ v.reasonCodes
          ),
          stats.copy(abstained = stats.abstained + 1)
        )
    }
  }
}

/** Replay-only port: never produces a reply, so only cached responses can decide. */
final class ReplayOnlyModel(
    val modelVersion: String,
    val promptVersion: String = "adjudication-prompt-v1"
) extends ModelPort {
  def complete(request: AdjudicationRequest): Either[String, String] =
    Left(s"replay cache miss for ${request.cacheKey}")
}
