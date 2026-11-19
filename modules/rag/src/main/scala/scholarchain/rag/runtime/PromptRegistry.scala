package scholarchain.rag.runtime

import scholarchain.core.model.{AgentRole, PromptVersionRecord}

/** One registered prompt: its version record and the exact instruction and schema texts. */
final case class RegisteredPrompt(record: PromptVersionRecord, instructions: String, schema: String)

/**
 * The versioned runtime prompts (spec: "version every prompt and JSON schema"). The record pins the
 * instruction and schema texts by content hash, and [[Pinned]] repeats the hashes as literals, so a
 * changed text fails PromptRegistrySpec until a new version is registered on purpose.
 *
 * Only two stages call a model: the planner and answer synthesis. Resolution, metrics, paths,
 * communities, evidence assembly, verification and audit are deterministic code.
 */
object PromptRegistry {

  val PlannerName = "query-planner"

  /**
   * 1.1.0 (Phase 15 live finding): the 1.0.0 text did not spell out the eleven output keys, and
   * Haiku returned drifted names (researchers, topics, windowId ...) with semanticContext missing.
   * 1.1.0 lists every key and type, forbids windowId, and shows one filled example. The schema is
   * unchanged (query-plan-draft 1.0.0).
   */
  val PlannerVersion = "1.1.0"
  val PlannerSchemaName = "query-plan-draft"
  val PlannerSchemaVersion = "1.0.0"

  val SynthesisName = "answer-synthesis"

  /**
   * 1.2.0 (Phase 15 live finding): names the single top-level key, the exact claim and assertion
   * keys, the nine assertion kinds and one filled example, and bounds the assertions per claim.
   * 1.1.0 (Phase 9 review finding F4, now retired, see [[Retired]]) asked the model to assert every
   * number, ID, window, work and name it writes, stated the verifier's 5e-5 relative tolerance, and
   * stated which wording needs a substantive statement (F1); 1.2.0 keeps those rules. The schema is
   * unchanged (answer-draft 1.0.0).
   */
  val SynthesisVersion = "1.2.0"
  val SynthesisSchemaName = "answer-draft"
  val SynthesisSchemaVersion = "1.0.0"

  /** Data keys of each prompt that carry untrusted text. */
  val PlannerUntrusted: Vector[String] = Vector("question")
  val SynthesisUntrusted: Vector[String] =
    Vector("question", "evidence", "semanticContext", "missingEvidence")

  /** promptName -> (promptHash, outputSchemaHash), pinned by hand from the `prompts/` files. */
  val Pinned: Map[String, (String, String)] = Map(
    PlannerName -> (
      "sha256:ede8ac100de771284ab1ba3313f507db3bd559cfae39fa597cc5319d70971f28",
      "sha256:054333d8654a57e345a3ad91dbab7779621287b8c0eecec3e968e9c4da8eb8c9"
    ),
    SynthesisName -> (
      "sha256:55917ce2cebd7b5dc2963e08f7658056e3d3573cd1a01c5d17ac65d9b90f20d5",
      "sha256:344e7d10cebbcbc2fb8affa7ec04dcaa78236b61df793bea933c086d9973a6e6"
    )
  )

  /**
   * Retired prompt versions: (promptName, promptVersion) -> (instructions file, its pinned hash).
   * Their files stay in `prompts/` unchanged, so an old audit's prompt hash can still be traced.
   */
  val Retired: Map[(String, String), (String, String)] = Map(
    (PlannerName, "1.0.0") -> (
      "query-planner/v1/instructions.txt",
      "sha256:4187ecd517cab2b67b8609762fac17873896e548201f56ec9073412b1155839b"
    ),
    (SynthesisName, "1.1.0") -> (
      "answer-synthesis/v1.1/instructions.txt",
      "sha256:36aee684b507fa4bd3f07467bd1089b5a0f3115d3bf4bce2b520757d473a57ce"
    ),
    (SynthesisName, "1.0.0") -> (
      "answer-synthesis/v1/instructions.txt",
      "sha256:a2fc43b8b05da653c75fcf3423edf2a532a4ac93667c54912519cfa08bfdd0bc"
    )
  )

  private def build(
      role: AgentRole,
      name: String,
      version: String,
      instructions: String,
      schemaName: String,
      schemaVersion: String,
      schema: String,
      untrusted: Vector[String],
      maxOutputTokens: Int,
      maxAttempts: Int
  ): RegisteredPrompt = {
    val record = PromptVersionRecord
      .create(
        role,
        name,
        version,
        instructions,
        schemaName,
        schemaVersion,
        schema,
        untrusted,
        maxOutputTokens,
        maxAttempts
      )
      .fold(
        e => throw new IllegalStateException(s"prompt $name is invalid: ${e.message}"),
        identity
      )
    RegisteredPrompt(record, instructions, schema)
  }

  lazy val planner: RegisteredPrompt = build(
    AgentRole.QueryPlanner,
    PlannerName,
    PlannerVersion,
    PromptTexts.PlannerInstructions,
    PlannerSchemaName,
    PlannerSchemaVersion,
    PromptTexts.PlannerSchema,
    PlannerUntrusted,
    maxOutputTokens = 1024,
    maxAttempts = 2
  )

  lazy val synthesis: RegisteredPrompt = build(
    AgentRole.AnswerSynthesis,
    SynthesisName,
    SynthesisVersion,
    PromptTexts.SynthesisInstructions,
    SynthesisSchemaName,
    SynthesisSchemaVersion,
    PromptTexts.SynthesisSchema,
    SynthesisUntrusted,
    maxOutputTokens = 4096,
    maxAttempts = 3
  )

  lazy val all: Vector[RegisteredPrompt] = Vector(planner, synthesis)

  /** Every registered hash equals its pinned literal; Left names each mismatch. */
  def verifyPinned: Either[String, Unit] = {
    val problems = all.flatMap { p =>
      Pinned.get(p.record.promptName) match {
        case None => Vector(s"${p.record.promptName} has no pinned hash")
        case Some((ph, sh)) =>
          (if (ph == p.record.promptHash) Vector.empty
           else Vector(s"${p.record.promptName} prompt hash ${p.record.promptHash} is not $ph")) ++
            (if (sh == p.record.outputSchemaHash) Vector.empty
             else
               Vector(
                 s"${p.record.promptName} schema hash ${p.record.outputSchemaHash} is not $sh"
               ))
      }
    }
    if (problems.isEmpty) Right(()) else Left(problems.mkString("; "))
  }
}
