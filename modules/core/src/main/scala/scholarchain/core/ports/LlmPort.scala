package scholarchain.core.ports

import scala.util.control.NonFatal

import scholarchain.core.ids.StableIds
import scholarchain.core.json.{Codecs, Json, WireEnum}
import scholarchain.core.model.{
  AgentRole,
  LlmCallOutcome,
  LlmCallRecord,
  LlmLimits,
  LlmModelRef,
  PromptVersionRecord,
  SafeText
}
import scholarchain.core.validation.{ErrorCode, Validation, Validator}
import scholarchain.core.validation.Rules.*
import upickle.default.ReadWriter

// The language-model port (Phase 9 human decision 1): structured JSON in, JSON text out, with the
// model ID, version and token counts. Core calls no model. The deterministic local scripted and
// replay models are rag-engineer's implementations of this trait; a hosted model is a later, cloud
// implementation of the same trait. Every output is validated by [[StructuredOutput]] before use.

/**
 * One model failure. `retryable` is true when the same call may succeed later. The detail is
 * sanitized ([[SafeText]]): no endpoint, ARN or access material.
 */
final case class LlmError(retryable: Boolean, detail: String) {
  def render: String = s"[${if (retryable) "RETRYABLE" else "FINAL"}] $detail"
}

object LlmError {
  def of(retryable: Boolean, detail: String): LlmError =
    LlmError(retryable, SafeText.sanitize(detail))

  given Validator[LlmError] = Validator.instance(e => SafeText.safeMessage(e.detail, "detail"))
}

/** Why a model stopped producing output. */
enum LlmFinishReason(val wire: String, val description: String) extends WireEnum {
  case Completed extends LlmFinishReason("COMPLETED", "The model ended its output")
  case Truncated extends LlmFinishReason("TRUNCATED", "The output-token budget was exhausted")
  case Refused extends LlmFinishReason("REFUSED", "The model declined to answer")
}

object LlmFinishReason {
  given ReadWriter[LlmFinishReason] = Codecs.wireEnum("LlmFinishReason", values)
}

/**
 * One call. The constructor is private: [[LlmRequest.of]] is the only way to build one.
 *
 * INSTRUCTIONS AND DATA ARE SEPARATE. `instructions` is exactly the registered prompt text (its
 * hash must equal the prompt record's `promptHash`), so no user or retrieved text can reach the
 * instruction channel. Everything that varies per call travels in `data`, a JSON object held as
 * canonical text. The keys named by the prompt's `untrustedDataFields` carry untrusted text; an
 * implementation presents them to the model as quoted data and never as instructions.
 *
 * @param dataJson
 *   canonical compact JSON of the data object, at most [[LlmLimits.MaxDataBytes]] UTF-8 bytes
 * @param dataHash
 *   `StableIds.textHash(dataJson)`, the replay key of a recorded call together with the prompt
 *   version and attempt
 * @param attempt
 *   1-based attempt number, at most the prompt's `maxAttempts`
 */
final case class LlmRequest private (
    role: AgentRole,
    promptName: String,
    promptVersion: String,
    outputSchemaName: String,
    outputSchemaVersion: String,
    instructions: String,
    untrustedDataFields: Vector[String],
    dataJson: String,
    dataHash: String,
    maxOutputTokens: Int,
    attempt: Int
) {

  /** A fresh copy of the data object. */
  def data: ujson.Value = ujson.read(dataJson)
}

object LlmRequest {

  /** Builds a request, refusing instructions that are not the registered prompt text. */
  def of(
      prompt: PromptVersionRecord,
      instructions: String,
      data: ujson.Obj,
      attempt: Int
  ): Either[String, LlmRequest] =
    if (prompt == null) Left("prompt record is missing")
    else
      Validation.validate(prompt) match {
        case Left(e) => Left(s"invalid prompt record: ${e.message}")
        case Right(p) =>
          if (instructions == null || StableIds.textHash(instructions) != p.promptHash)
            Left(s"instructions are not the registered text of ${p.promptName} ${p.promptVersion}")
          else if (data == null) Left("data is missing")
          else if (attempt < 1 || attempt > p.maxAttempts)
            Left(s"attempt must be in [1, ${p.maxAttempts}], got $attempt")
          else {
            val json = ujson.write(Json.canonicalize(data))
            val bytes = json.getBytes(java.nio.charset.StandardCharsets.UTF_8).length
            if (bytes > LlmLimits.MaxDataBytes)
              Left(s"data is $bytes bytes, the limit is ${LlmLimits.MaxDataBytes}")
            else
              Right(
                new LlmRequest(
                  p.role,
                  p.promptName,
                  p.promptVersion,
                  p.outputSchemaName,
                  p.outputSchemaVersion,
                  instructions,
                  p.untrustedDataFields,
                  json,
                  StableIds.textHash(json),
                  p.maxOutputTokens,
                  attempt
                )
              )
          }
      }
}

/**
 * What a model returned for one request: the output text only. There is no field for reasoning: an
 * implementation returns no hidden chain-of-thought, and the strict decoding of
 * [[StructuredOutput.parse]] refuses any key the output schema does not declare.
 *
 * @param inputTokens
 *   tokens the model reported for the input; absent when it reports none
 * @param outputTokens
 *   tokens the model reported for the output; absent when it reports none
 */
final case class LlmCompletion(
    model: LlmModelRef,
    outputText: String,
    finishReason: LlmFinishReason,
    inputTokens: Option[Long],
    outputTokens: Option[Long],
    latencyMillis: Long
)

object LlmCompletion {
  given Validator[LlmCompletion] = Validator.instance { c =>
    nested(c.model, "model") ++ present(c.outputText, "outputText") ++
      present(c.finishReason, "finishReason") ++
      present(c.inputTokens, "inputTokens") ++
      Option(c.inputTokens).flatten.toVector.flatMap(nonNegative(_, "inputTokens")) ++
      present(c.outputTokens, "outputTokens") ++
      Option(c.outputTokens).flatten.toVector.flatMap(nonNegative(_, "outputTokens")) ++
      nonNegative(c.latencyMillis, "latencyMillis")
  }
}

/**
 * Generates text for one structured request.
 *
 * CONTRACT. `complete` sends `instructions` as the instructions and `data` as data, never the other
 * way round; it uses no tool, writes to no store and holds nothing beyond the call. It honours
 * `maxOutputTokens`. A [[scholarchain.core.model.LlmProviderKind.LocalDeterministic]] model returns
 * the same completion for the same request every time and calls no network. A caller does not trust
 * an implementation: it validates every output with [[StructuredOutput]] before use.
 */
trait LlmPort {

  /** The model this port runs; every completion must name it. */
  def model: LlmModelRef

  def complete(request: LlmRequest): Either[LlmError, LlmCompletion]
}

/** Why a model output was refused. */
enum OutputRejection(val wire: String, val retryable: Boolean, val description: String)
    extends WireEnum {
  case ModelMismatch
      extends OutputRejection("MODEL_MISMATCH", false, "The completion names another model")
  case Truncated
      extends OutputRejection("TRUNCATED", true, "The output-token budget ran out mid-output")
  case Refused extends OutputRejection("REFUSED", false, "The model declined to answer")
  case Empty extends OutputRejection("EMPTY_OUTPUT", true, "The output is blank")
  case TooLarge extends OutputRejection("OUTPUT_TOO_LARGE", true, "The output exceeds the limit")
  case NotJsonObject
      extends OutputRejection(
        "NOT_A_JSON_OBJECT",
        true,
        "The output is not exactly one JSON object (prose, code fences or trailing text)"
      )
  case SchemaViolation
      extends OutputRejection(
        "SCHEMA_VIOLATION",
        true,
        "The JSON does not decode to the output schema (wrong type, unknown or missing key)"
      )
  case ContentViolation
      extends OutputRejection(
        "CONTENT_VIOLATION",
        true,
        "The record decodes but breaks a call-specific rule (for example an unknown evidence ID)"
      )
}

object OutputRejection {
  given ReadWriter[OutputRejection] = Codecs.wireEnum("OutputRejection", values)
}

/** One refusal of a model output, with a sanitized, bounded detail. */
final case class OutputRejected(reason: OutputRejection, detail: String)

/** One attempt of a structured call. */
final case class StructuredAttempt(
    attempt: Int,
    outcome: LlmCallOutcome,
    rejection: Option[OutputRejected],
    error: Option[LlmError],
    inputTokens: Option[Long],
    outputTokens: Option[Long],
    latencyMillis: Long
)

/**
 * The result of a bounded structured call: the accepted value, when an attempt produced one, and
 * every attempt in order.
 */
final case class StructuredCall[A](value: Option[A], attempts: Vector[StructuredAttempt]) {
  def accepted: Boolean = value.isDefined

  /** The audit records of the attempts. */
  def callRecords(prompt: PromptVersionRecord, model: LlmModelRef): Vector[LlmCallRecord] =
    attempts.map(a =>
      LlmCallRecord(
        prompt.role,
        prompt.promptName,
        prompt.promptVersion,
        model.modelId,
        model.modelVersion,
        a.attempt,
        a.outcome,
        a.rejection.map(_.reason.wire),
        a.inputTokens,
        a.outputTokens,
        a.latencyMillis
      )
    )
}

/**
 * Validation of model output before use (spec: "validate every model output before use" and "retry
 * malformed structured output only within a bounded policy").
 */
object StructuredOutput {
  val MaxDetailLength = 500

  private def bounded(s: String): String = {
    val clean = SafeText.sanitize(s).filterNot(_.isControl)
    if (clean.length <= MaxDetailLength) clean else clean.take(MaxDetailLength) + "..."
  }

  private def reject(reason: OutputRejection, detail: String): Left[OutputRejected, Nothing] =
    Left(OutputRejected(reason, bounded(detail)))

  /**
   * Parses one completion into a record of the output schema `A`. The text must be exactly one JSON
   * object (surrounding whitespace allowed; no prose, code fence or trailing text), must decode
   * with the strict core codec of `A` (unknown keys, missing keys and wrong types refused, and
   * `A`'s validator applied), and must pass `extra`, the call-specific rules.
   */
  def parse[A: ReadWriter](
      expected: LlmModelRef,
      completion: LlmCompletion,
      extra: A => Errors = (_: A) => ok
  ): Either[OutputRejected, A] =
    if (completion == null) reject(OutputRejection.Empty, "no completion")
    else if (completion.model != expected)
      reject(
        OutputRejection.ModelMismatch,
        s"expected ${expected.label}, got ${Option(completion.model).fold("none")(_.label)}"
      )
    else if (completion.finishReason == LlmFinishReason.Truncated)
      reject(OutputRejection.Truncated, "output-token budget exhausted")
    else if (completion.finishReason == LlmFinishReason.Refused)
      reject(OutputRejection.Refused, "the model declined")
    else if (completion.outputText == null || completion.outputText.trim.isEmpty)
      reject(OutputRejection.Empty, "blank output")
    else if (completion.outputText.length > LlmLimits.MaxOutputChars)
      reject(
        OutputRejection.TooLarge,
        s"${completion.outputText.length} characters, the limit is ${LlmLimits.MaxOutputChars}"
      )
    else {
      val text = completion.outputText.trim
      val isObject =
        text.startsWith("{") && text.endsWith("}") &&
          (try ujson.read(text).objOpt.isDefined
          catch { case NonFatal(_) => false })
      if (!isObject) reject(OutputRejection.NotJsonObject, "output is not one JSON object")
      else
        Json.decode[A](text) match {
          case Left(e) => reject(OutputRejection.SchemaViolation, e.message)
          case Right(a) =>
            val errs =
              try extra(a)
              catch {
                case NonFatal(e) =>
                  Vector(
                    scholarchain.core.validation.ValidationError(
                      "$",
                      ErrorCode.Invariant,
                      Option(e.getMessage).getOrElse(e.toString)
                    )
                  )
              }
            if (errs.isEmpty) Right(a)
            else reject(OutputRejection.ContentViolation, errs.map(_.render).mkString("; "))
        }
    }

  /**
   * Runs one structured call with bounded retry: at most `prompt.maxAttempts` attempts. An attempt
   * is retried only after a retryable model error or a retryable output rejection; a final error, a
   * REFUSED or MODEL_MISMATCH output, or an accepted output ends the call. Left when the request
   * itself cannot be built (instructions not the registered text, data too large): that is a
   * configuration error, not a model failure, and is never retried.
   */
  def run[A: ReadWriter](
      port: LlmPort,
      prompt: PromptVersionRecord,
      instructions: String,
      data: ujson.Obj,
      extra: A => Errors = (_: A) => ok
  ): Either[String, StructuredCall[A]] =
    if (port == null) Left("model port is missing")
    else
      LlmRequest.of(prompt, instructions, data, 1).map { _ =>
        val attempts = Vector.newBuilder[StructuredAttempt]
        var value: Option[A] = None
        var attempt = 1
        var continue = true
        while (continue && attempt <= prompt.maxAttempts) {
          val outcome = LlmRequest.of(prompt, instructions, data, attempt) match {
            case Left(e) => Left(LlmError.of(retryable = false, e))
            case Right(request) =>
              try port.complete(request)
              catch { case NonFatal(e) => Left(LlmError.of(retryable = false, e.toString)) }
          }
          outcome match {
            case Left(err) =>
              attempts += StructuredAttempt(
                attempt,
                if (err.retryable) LlmCallOutcome.FailedRetryable else LlmCallOutcome.FailedFinal,
                None,
                Some(LlmError.of(err.retryable, err.detail)),
                None,
                None,
                0L
              )
              continue = err.retryable
            case Right(c) =>
              val tokensIn = Option(c).flatMap(x => Option(x.inputTokens).flatten)
              val tokensOut = Option(c).flatMap(x => Option(x.outputTokens).flatten)
              val latency = Option(c).fold(0L)(x => math.max(x.latencyMillis, 0L))
              parse[A](port.model, c, extra) match {
                case Right(a) =>
                  attempts += StructuredAttempt(
                    attempt,
                    LlmCallOutcome.Accepted,
                    None,
                    None,
                    tokensIn,
                    tokensOut,
                    latency
                  )
                  value = Some(a)
                  continue = false
                case Left(rejected) =>
                  attempts += StructuredAttempt(
                    attempt,
                    LlmCallOutcome.RejectedOutput,
                    Some(rejected),
                    None,
                    tokensIn,
                    tokensOut,
                    latency
                  )
                  continue = rejected.reason.retryable
              }
          }
          attempt += 1
        }
        StructuredCall(value, attempts.result())
      }
}
