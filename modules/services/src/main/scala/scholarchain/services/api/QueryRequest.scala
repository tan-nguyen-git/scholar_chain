package scholarchain.services.api

import scala.util.control.NonFatal

/** How `POST /v1/query` answers: AUTO waits up to the synchronous budget, ASYNC returns `202`. */
enum SubmitMode(val wire: String) {
  case Auto extends SubmitMode("AUTO")
  case Async extends SubmitMode("ASYNC")
}

/**
 * A validated `POST /v1/query` body: the question and the effective mode (the default `AUTO` filled
 * in). The only constraints a valid body can hold are none (absent, `null` or `{}`), so they carry
 * no information and are not kept.
 */
final case class QueryRequest(question: String, mode: SubmitMode) {

  /**
   * The normalized request the idempotency fingerprint is computed over (Phase 11 finding D-4):
   * `{"constraints":{},"mode":"<AUTO|ASYNC>","question":"<question>"}`. Two bodies that mean the
   * same request (mode absent, `null` or `"AUTO"`; constraints absent, `null` or `{}`; any key
   * order or whitespace) give the same value; another question or another effective mode does not.
   * The question is kept exactly as sent (no trimming or case folding). Core's
   * `IdempotencyRecord.fingerprintOf` canonicalizes and hashes it unchanged.
   */
  def fingerprintSource: ujson.Value =
    ujson.Obj("question" -> question, "mode" -> mode.wire, "constraints" -> ujson.Obj())
}

/**
 * Parses and validates the body of `POST /v1/query`:
 * {{{
 * { "question": "<1 to maxQuestionChars characters>", "mode": "AUTO" | "ASYNC", "constraints": {} }
 * }}}
 * `mode` and `constraints` are optional. Every error message is fixed text: no part of the body is
 * echoed back.
 *
 * CONSTRAINTS. The workflow takes the question only, and its planner reads years, names and terms
 * from the question text, so no structured constraint can be honoured in this API version. A known
 * constraint name ([[QueryRequest.ConstraintNames]]) is refused as `422
 * UNSUPPORTED_QUERY_CONSTRAINT` (naming only the known names given); any other key is `400`.
 */
object QueryRequest {
  val Fields: Vector[String] = Vector("question", "mode", "constraints")

  /** The constraint vocabulary of core `QueryConstraints` plus a window ID. */
  val ConstraintNames: Vector[String] = Vector(
    "yearFrom",
    "yearTo",
    "windowId",
    "topicTerms",
    "institutionTerms",
    "venueTerms",
    "researcherIds"
  )

  private def invalid(message: String): ApiError = ApiError(ApiErrorCode.ValidationFailed, message)

  /** Control, format (bidi and invisible) and unassigned characters are refused in a question. */
  private def badChar(cp: Int): Boolean = {
    val t = Character.getType(cp)
    Character.isISOControl(cp) || t == Character.FORMAT || t == Character.UNASSIGNED ||
    t == Character.SURROGATE || t == Character.PRIVATE_USE || t == Character.LINE_SEPARATOR ||
    t == Character.PARAGRAPH_SEPARATOR
  }

  def parse(body: String, maxQuestionChars: Int): Either[ApiError, QueryRequest] = {
    val parsed =
      try Right(ujson.read(body))
      catch {
        case NonFatal(_) =>
          Left(ApiError(ApiErrorCode.InvalidJson, "the request body is not valid JSON"))
      }
    parsed.flatMap {
      case o: ujson.Obj =>
        val keys = o.value.keys.toVector
        if (keys.exists(k => !Fields.contains(k)))
          Left(invalid(s"the body holds an unknown field; allowed: ${Fields.mkString(", ")}"))
        else
          for {
            question <- o.value.get("question") match {
              case Some(ujson.Str(q)) => Right(q)
              case Some(_) => Left(invalid("question must be a string"))
              case None => Left(invalid("question is required"))
            }
            _ <-
              if (question.trim.isEmpty) Left(invalid("question must not be blank"))
              else Right(())
            _ <-
              if (question.codePointCount(0, question.length) > maxQuestionChars)
                Left(invalid(s"question must be at most $maxQuestionChars characters"))
              else Right(())
            _ <-
              if (question.codePoints().anyMatch(cp => badChar(cp)))
                Left(
                  invalid("question must not contain control, format or unassigned characters")
                )
              else Right(())
            mode <- o.value.get("mode") match {
              case None | Some(ujson.Null) => Right(SubmitMode.Auto)
              case Some(ujson.Str(m)) =>
                SubmitMode.values
                  .find(_.wire == m)
                  .toRight(invalid("mode must be AUTO or ASYNC"))
              case Some(_) => Left(invalid("mode must be AUTO or ASYNC"))
            }
            _ <- o.value.get("constraints") match {
              case None | Some(ujson.Null) => Right(())
              case Some(c: ujson.Obj) =>
                val named = c.value.keys.toVector
                if (named.exists(k => !ConstraintNames.contains(k)))
                  Left(
                    invalid(
                      "constraints holds an unknown key; known: " + ConstraintNames.mkString(", ")
                    )
                  )
                else if (named.nonEmpty)
                  Left(
                    ApiError(
                      ApiErrorCode.UnsupportedQueryConstraint,
                      "unsupported query constraint(s): " +
                        ConstraintNames.filter(named.contains).mkString(", ") +
                        "; state years, names and terms in the question text"
                    )
                  )
                else Right(())
              case Some(_) => Left(invalid("constraints must be a JSON object"))
            }
          } yield QueryRequest(question, mode)
      case _ => Left(invalid("the request body must be a JSON object"))
    }
  }
}
