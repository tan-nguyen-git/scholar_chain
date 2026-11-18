package scholarchain.services

import scholarchain.core.ids.IdKind

/** The stages of the embed-and-index runner. The wire name is the `--stage` value. */
enum EmbedStage(val wire: String, val summary: String) {
  case DryRun
      extends EmbedStage(
        "embed-dry-run",
        "count the texts, estimate the tokens and the batches; no network call, no client, no key"
      )
  case Index
      extends EmbedStage(
        "embed-index",
        "embed the texts with Voyage and write text objects and vectors (needs --execute)"
      )
  case Query
      extends EmbedStage(
        "query",
        "embed ONE query text and run QueryVectors on one named index (needs --execute)"
      )
}

object EmbedStage {
  def parse(wire: String): Option[EmbedStage] = values.find(_.wire == wire)
}

/**
 * The parsed command line of [[EmbedIndexMain]].
 *
 * DRY RUN IS THE DEFAULT STAGE. `execute` is true only when `--execute` was passed, and the two
 * stages that reach a network (`embed-index`, `query`) refuse to run without it.
 */
final case class EmbedOptions(
    stage: EmbedStage,
    execute: Boolean,
    loadRunId: Option[String],
    exportRoot: Option[String],
    sourceRunId: Option[String],
    graphPolicy: Option[String],
    configFile: Option[String],
    maxTexts: Int,
    maxEstimatedTokens: Long,
    maxAttempts: Int,
    abortAfterErrors: Int,
    batchSize: Int,
    queryText: Option[String],
    indexName: Option[String],
    topK: Int,
    filterKind: Option[String],
    voyageTokensPerMinute: Long = EmbedOptions.DefaultVoyageTokensPerMinute,
    voyageRequestsPerMinute: Int = EmbedOptions.DefaultVoyageRequestsPerMinute,
    tokenEstimateFactor: Double = EmbedOptions.DefaultTokenEstimateFactor,
    maxRateLimitWaits: Int = EmbedOptions.DefaultMaxRateLimitWaits,
    maxRunMinutes: Int = EmbedOptions.DefaultMaxRunMinutes,
    perIndexCaps: Map[String, Int] = Map.empty
) {
  def pacing: PacingSettings = PacingSettings(
    voyageTokensPerMinute,
    voyageRequestsPerMinute,
    tokenEstimateFactor,
    maxRateLimitWaits
  )
}

/** What the command line asked for. */
enum EmbedCommand {
  case Help
  case Run(options: EmbedOptions)
}

/** The environment variable NAMES the runner reads. Names only: no value appears in the code. */
object EmbedEnv {

  /** The Voyage key variable. Read from the environment only; never printed. */
  val VoyageKey: String = ServiceSettings.VoyageKeyEnv
}

object EmbedOptions {

  val DefaultMaxTexts = 10000
  val MaxTextsCeiling = 10000
  val DefaultMaxEstimatedTokens = 2500000L
  val DefaultVoyageTokensPerMinute = 7000L
  val DefaultVoyageRequestsPerMinute = 2
  val DefaultTokenEstimateFactor = 1.6
  val DefaultMaxRateLimitWaits = 10
  val DefaultMaxRunMinutes = 240
  val MaxEstimatedTokensCeiling = 20000000L
  val DefaultMaxAttempts = 3
  val MaxAttemptsCeiling = 5
  val DefaultAbortAfterErrors = 5
  val DefaultBatchSize = 50
  val MaxBatchSize = 128

  /**
   * What a real run writes, stated plainly (used by the help text, the dry-run output and the
   * execute output).
   */
  val WriteNotice: Vector[String] = Vector(
    "PutObject goes to the RAG bucket (text objects and identity records, put-if-absent) and to " +
      "the GRAPH bucket (up to 5 index-spec objects written while the indexes are verified, " +
      "put-if-absent); PutVectors goes to the existing vector indexes.",
    "No bucket, vector index or table is created, and nothing is deleted or overwritten.",
    "Save the output yourself: pipe stdout through `| tee <file>`. There is no --report-out, and " +
      "exit code 5 (a secret-like pattern) withholds the whole output."
  )
  val DefaultTopK = 5
  val MaxTopK = 20
  val MaxQueryChars = 2000
  val DefaultQueryIndex = "paper-abstract-v1"

  private val ValueFlags = Set(
    "--stage",
    "--load-run-id",
    "--export-root",
    "--source-run-id",
    "--graph-policy",
    "--config",
    "--max-texts",
    "--max-estimated-tokens",
    "--max-attempts",
    "--abort-after-errors",
    "--batch-size",
    "--query-text",
    "--index",
    "--top-k",
    "--filter-kind",
    "--voyage-tokens-per-minute",
    "--voyage-requests-per-minute",
    "--token-estimate-factor",
    "--max-rate-limit-waits",
    "--max-run-minutes",
    "--per-index-caps"
  )
  private val BareFlags = Set("--execute", "--help", "-h")

  val help: String =
    s"""ScholarChain embed-and-index runner (stages S08 and S09, Phase 15 stage C)
       |
       |usage: EmbedIndexMain [--stage <stage>] [options]
       |
       |stages (default embed-dry-run):
       |${EmbedStage.values.map(s => s"  ${s.wire.padTo(14, ' ')} ${s.summary}").mkString("\n")}
       |
       |safety:
       |  The default stage is a DRY RUN: no network call, no cloud client, the key is not read.
       |  embed-index and query need --execute and the key in the environment variable
       |  ${EmbedEnv.VoyageKey}; a missing key refuses before any call.
       |  The runner never deletes or overwrites anything, and never creates a bucket, index or table.
       |  It verifies the five existing vector indexes and refuses on any mismatch or missing index.
       |  A real run DOES write objects (put-if-absent): ${WriteNotice(0)}
       |  ${WriteNotice(1)}
       |  ${WriteNotice(2)}
       |  The run also aborts (exit 4) when the total tokens Voyage reports exceed
       |  --max-estimated-tokens; the pre-call estimate is characters / 4 times
       |  --token-estimate-factor, and HTTP retries are not charged.
       |
       |free tier and pacing:
       |  The Voyage free tier (usage tier 0, voyage-4-lite) allows 10,000 tokens and 3 requests per
       |  minute. The runner keeps a sliding 60-second window and waits until the next request fits:
       |  at most --voyage-tokens-per-minute (default $DefaultVoyageTokensPerMinute) tokens and
       |  --voyage-requests-per-minute (default $DefaultVoyageRequestsPerMinute) requests in any 60 s.
       |  Before a call the tokens are the estimate (characters / 4) times --token-estimate-factor
       |  (default $DefaultTokenEstimateFactor; Voyage was observed to count about 1.45 times the estimate);
       |  after the call the tokens Voyage REPORTED replace the estimate. A request is cut so it never
       |  exceeds the per-minute budget. An HTTP 429 reply is a WAIT (retry-after, otherwise 65 s), not an
       |  error: it does not count toward --abort-after-errors, and the same request is sent again. After
       |  --max-rate-limit-waits (default $DefaultMaxRateLimitWaits) consecutive waits the run aborts (exit 4).
       |  --max-run-minutes (default $DefaultMaxRunMinutes) is a wall-clock limit: the run stops cleanly BEFORE
       |  the next batch and exits 6 with "stopped by time limit; rerun to resume".
       |  Progress goes to stderr after every batch (counts only); stdout is the final report.
       |  Duration: the dry-run prints the minimum wall time for the chosen selection and pace.
       |  At the default pace every 1,000,000 estimated tokens (with the factor) take at least 2.4 hours.
       |  A request holds at most half the per-minute budget (when 2 or more requests per minute are
       |  allowed), so two requests fit one window.
       |  HOW TO RESUME: run the SAME command again. Items already embedded are found in the identity
       |  records and skipped: no Voyage call, no second write. The "batch i of N" figure is the plan for
       |  the whole selection, so a rerun finishes with fewer batches than N.
       |  Credentials: the default AWS credential chain of the process (set AWS_PROFILE yourself).
       |  The first Voyage 401 or 403 stops the run.
       |
       |options:
       |  --export-root <dir>            Spark output root (contains analytics/v1/_load)
       |  --source-run-id <run id>       which Spark run to read, when the export holds several
       |  --graph-policy <label>         which graph policy directory to read, when several
       |  --config <file>                configuration file (otherwise only the approved variables)
       |  --load-run-id <run id>         run id of this embedding run (required for embed-index)
       |  --per-index-caps <i=n,...>     texts per target index, for example
       |                                  collaboration-path-v1=51,paper-abstract-v1=20,researcher-profile-v1=170,collaboration-community-v1=2000,topic-institution-summary-v1=0
       |                                  The FIRST n texts of that index in work-item-id order are taken, so a
       |                                  rerun and a resume select the same texts. An index not listed keeps
       |                                  all its texts; 0 selects none; an unknown index name is refused.
       |                                  Applied before batching and estimates; --max-texts applies after it.
       |  --max-texts <n>                global cap on texts, after the per-index caps (default $DefaultMaxTexts, at most $MaxTextsCeiling)
       |  --max-estimated-tokens <n>     abort when the estimate (with the factor) or the reported total exceeds n (default $DefaultMaxEstimatedTokens)
       |  --voyage-tokens-per-minute <n> pacing token budget per 60 s (default $DefaultVoyageTokensPerMinute; the free tier limit is 10000)
       |  --voyage-requests-per-minute <n> pacing request budget per 60 s (default $DefaultVoyageRequestsPerMinute; the free tier limit is 3)
       |  --token-estimate-factor <f>    multiplier on the characters / 4 estimate (default $DefaultTokenEstimateFactor)
       |  --max-rate-limit-waits <n>     consecutive HTTP 429 waits before abort (default $DefaultMaxRateLimitWaits)
       |  --max-run-minutes <n>          wall-clock limit, at most 1440 (default $DefaultMaxRunMinutes); exit 6 when reached
       |  --max-attempts <n>             attempts per Voyage request and per item round, at most $MaxAttemptsCeiling (default $DefaultMaxAttempts)
       |  --abort-after-errors <n>       stop after n errors (default $DefaultAbortAfterErrors)
       |  --batch-size <n>               texts per Voyage request, at most $MaxBatchSize (default $DefaultBatchSize;
       |                                  storage chunks GetVectors to 100 and PutVectors to 500 keys,
       |                                  so up to $MaxBatchSize is safe)
       |  --execute                      embed and write for real (embed-index, query)
       |query only:
       |  --query-text <text>            the one text to embed (at most $MaxQueryChars characters)
       |  --index <name>                 the index to query (default $DefaultQueryIndex)
       |  --top-k <n>                    results, at most $MaxTopK (default $DefaultTopK)
       |  --filter-kind <documentType>   EXPERIMENTAL: the S3 Vectors filter wire form is UNVERIFIED
       |                                 (docs/storage.md section 9.2); a refusal is reported plainly
       |""".stripMargin

  /** Parses the arguments; the Left message names the problem and never echoes a value. */
  def parse(args: Seq[String]): Either[String, EmbedCommand] = {
    val tokens = args.toVector.flatMap { arg =>
      if (arg.startsWith("--") && arg.contains("=")) {
        val at = arg.indexOf('=')
        Vector(arg.substring(0, at), arg.substring(at + 1))
      } else Vector(arg)
    }
    var values = Map.empty[String, String]
    var bare = Set.empty[String]
    var error: Option[String] = None
    var i = 0
    while (i < tokens.size && error.isEmpty) {
      val token = tokens(i)
      if (BareFlags.contains(token)) { bare += token; i += 1 }
      else if (ValueFlags.contains(token)) {
        if (i + 1 >= tokens.size || tokens(i + 1).startsWith("--"))
          error = Some(s"$token needs a value")
        else if (values.contains(token)) error = Some(s"$token was given twice")
        else values += token -> tokens(i + 1)
        i += 2
      } else error = Some(s"unknown argument '${token.take(40)}'; see --help")
    }
    error match {
      case Some(message) => Left(message)
      case None if bare.contains("--help") || bare.contains("-h") => Right(EmbedCommand.Help)
      case None => build(values, bare).map(EmbedCommand.Run(_))
    }
  }

  private def intOf(
      values: Map[String, String],
      flag: String,
      default: Int,
      min: Int,
      max: Int
  ): Either[String, Int] =
    values.get(flag) match {
      case None => Right(default)
      case Some(text) =>
        text.toIntOption.filter(n => n >= min && n <= max).toRight(s"$flag must be $min to $max")
    }

  private def build(values: Map[String, String], bare: Set[String]): Either[String, EmbedOptions] =
    for {
      stage <- values.get("--stage") match {
        case None => Right(EmbedStage.DryRun)
        case Some(w) =>
          EmbedStage
            .parse(w)
            .toRight(s"--stage must be one of ${EmbedStage.values.map(_.wire).mkString(", ")}")
      }
      runId <- values.get("--load-run-id") match {
        case None => Right(None)
        case Some(id) =>
          Either.cond(
            IdKind.Run.isValid(id),
            Some(id),
            "--load-run-id is not a valid run identifier"
          )
      }
      maxTexts <- intOf(values, "--max-texts", DefaultMaxTexts, 1, MaxTextsCeiling)
      tokens <- values.get("--max-estimated-tokens") match {
        case None => Right(DefaultMaxEstimatedTokens)
        case Some(text) =>
          text.toLongOption
            .filter(n => n >= 1L && n <= MaxEstimatedTokensCeiling)
            .toRight(s"--max-estimated-tokens must be 1 to $MaxEstimatedTokensCeiling")
      }
      attempts <- intOf(values, "--max-attempts", DefaultMaxAttempts, 1, MaxAttemptsCeiling)
      errors <- intOf(values, "--abort-after-errors", DefaultAbortAfterErrors, 1, 1000)
      batch <- intOf(values, "--batch-size", DefaultBatchSize, 1, MaxBatchSize)
      topK <- intOf(values, "--top-k", DefaultTopK, 1, MaxTopK)
      tpm <- values.get("--voyage-tokens-per-minute") match {
        case None => Right(DefaultVoyageTokensPerMinute)
        case Some(text) =>
          text.toLongOption
            .filter(n => n >= 100L && n <= 10000000L)
            .toRight("--voyage-tokens-per-minute must be 100 to 10000000")
      }
      rpm <- intOf(values, "--voyage-requests-per-minute", DefaultVoyageRequestsPerMinute, 1, 10000)
      factor <- values.get("--token-estimate-factor") match {
        case None => Right(DefaultTokenEstimateFactor)
        case Some(text) =>
          text.toDoubleOption
            .filter(f => !f.isNaN && !f.isInfinite && f >= 1.0 && f <= 10.0)
            .toRight("--token-estimate-factor must be 1.0 to 10.0")
      }
      waits <- intOf(values, "--max-rate-limit-waits", DefaultMaxRateLimitWaits, 0, 100)
      minutes <- intOf(values, "--max-run-minutes", DefaultMaxRunMinutes, 1, 1440)
      caps <- parseCaps(values.get("--per-index-caps"))
      _ <- values.get("--query-text") match {
        case Some(text) if text.trim.isEmpty || text.length > MaxQueryChars =>
          Left(s"--query-text must be 1 to $MaxQueryChars characters")
        case _ => Right(())
      }
      _ <-
        if (stage == EmbedStage.Query && !values.contains("--query-text"))
          Left("--query-text is required for the query stage")
        else Right(())
      _ <-
        if (
          stage != EmbedStage.Query && Seq("--query-text", "--index", "--top-k", "--filter-kind")
            .exists(values.contains)
        )
          Left("--query-text, --index, --top-k and --filter-kind belong to the query stage only")
        else Right(())
      _ <-
        if (stage != EmbedStage.Query && !values.contains("--export-root"))
          Left(s"--export-root is required for stage ${stage.wire}")
        else Right(())
    } yield EmbedOptions(
      stage,
      bare.contains("--execute"),
      runId,
      values.get("--export-root"),
      values.get("--source-run-id"),
      values.get("--graph-policy"),
      values.get("--config"),
      maxTexts,
      tokens,
      attempts,
      errors,
      batch,
      values.get("--query-text"),
      values.get("--index"),
      topK,
      values.get("--filter-kind"),
      tpm,
      rpm,
      factor,
      waits,
      minutes,
      caps
    )

  /** `name=n,name=n`: every name must be one of the five vector indexes; n is 0 to the text cap. */
  private def parseCaps(text: Option[String]): Either[String, Map[String, Int]] = {
    val known = scholarchain.core.model.VectorIndexName.values.map(_.wire).toSet
    text match {
      case None => Right(Map.empty)
      case Some(raw) =>
        raw
          .split(",", -1)
          .toVector
          .foldLeft[Either[String, Map[String, Int]]](Right(Map.empty)) { (acc, part) =>
            acc.flatMap { seen =>
              part.split("=", -1).toVector match {
                case Vector(name, n) if known.contains(name) =>
                  n.toIntOption.filter(c => c >= 0 && c <= MaxTextsCeiling) match {
                    case None =>
                      Left(s"--per-index-caps: the cap for $name must be 0 to $MaxTextsCeiling")
                    case Some(_) if seen.contains(name) =>
                      Left(s"--per-index-caps: $name is given twice")
                    case Some(c) => Right(seen + (name -> c))
                  }
                case Vector(name, _) if name.nonEmpty && !known.contains(name) =>
                  Left(
                    s"--per-index-caps: '${name.take(60)}' is not a vector index; the indexes are " +
                      known.toVector.sorted.mkString(", ")
                  )
                case _ => Left("--per-index-caps must look like name=count,name=count")
              }
            }
          }
    }
  }
}
