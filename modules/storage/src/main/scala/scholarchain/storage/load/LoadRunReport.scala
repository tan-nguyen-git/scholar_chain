package scholarchain.storage.load

import scala.collection.mutable

import scholarchain.core.model.{LoadReport, TableLoadResult}

/** PUT, UNCHANGED, CONFLICT and ERROR counts, and the rows read, of one stage and table kind. */
final case class Counts(
    put: Long = 0L,
    unchanged: Long = 0L,
    conflict: Long = 0L,
    error: Long = 0L,
    rowsRead: Long = 0L
) {
  def +(other: Counts): Counts = Counts(
    put + other.put,
    unchanged + other.unchanged,
    conflict + other.conflict,
    error + other.error,
    rowsRead + other.rowsRead
  )

  def toJson: ujson.Obj = ujson.Obj(
    "PUT" -> ujson.Num(put.toDouble),
    "UNCHANGED" -> ujson.Num(unchanged.toDouble),
    "CONFLICT" -> ujson.Num(conflict.toDouble),
    "ERROR" -> ujson.Num(error.toDouble),
    "rowsRead" -> ujson.Num(rowsRead.toDouble)
  )
}

/**
 * Collects what one run did and renders the machine-readable load report.
 *
 * The report holds counts, logical resource names, the applied overrides and sanitized failure
 * text. It holds no credential, endpoint, account, profile or secret: every value that enters it is
 * a count, a validated logical name, a wire name or text that already passed `SafeText`, and
 * [[LoadRunReport.checked]] refuses to emit a report that still matches a secret-like pattern.
 */
final class ReportBuilder(options: LoadOptions, startedAt: String) {
  val overrides = mutable.ArrayBuffer.empty[AppliedOverride]
  val notes = mutable.ArrayBuffer.empty[String]
  private val counts = mutable.LinkedHashMap.empty[(String, String), Counts]
  private val details = mutable.ArrayBuffer.empty[ujson.Obj]
  private val samples = mutable.ArrayBuffer.empty[ujson.Obj]
  private var stageFailure: Option[(String, String)] = None
  private var refusal: Option[String] = None
  private var abortReason: Option[String] = None
  private var sourceRun: Option[String] = None
  private var graphPolicy: Option[String] = None

  def setSource(sourceRunId: String, graphPolicyVersion: String): Unit = {
    sourceRun = Some(sourceRunId)
    graphPolicy = Some(graphPolicyVersion)
  }

  def refuse(message: String): Unit = refusal = Some(message)
  def abort(reason: String): Unit = abortReason = Some(reason)
  def fail(kind: String, detail: String): Unit = stageFailure = Some(kind -> detail)

  def add(stage: String, kind: String, delta: Counts): Unit =
    counts.update((stage, kind), counts.getOrElse((stage, kind), Counts()) + delta)

  /** Records every table result of one loader report. */
  def addReport(stage: String, report: LoadReport): Unit = {
    report.results.foreach(result => addResult(stage, result))
    report.rejections.take(20 - samples.size.min(20)).foreach { rejection =>
      samples += ujson.Obj(
        "stage" -> stage,
        "rowIndex" -> ujson.Num(rejection.rowIndex.toDouble),
        "reason" -> rejection.reason.wire,
        "detail" -> rejection.detail.take(200)
      )
    }
  }

  private def addResult(stage: String, result: TableLoadResult): Unit = {
    val delta = Counts(
      result.outcomes.inserted,
      result.outcomes.unchanged,
      result.outcomes.conflict,
      result.rowsRejected,
      result.rowsRead
    )
    add(stage, result.table.wire, delta)
    details += ujson.Obj(
      "stage" -> stage,
      "table" -> result.table.wire,
      "windowId" -> result.windowId.fold[ujson.Value](ujson.Null)(ujson.Str(_)),
      "resource" -> result.resourceName,
      "counts" -> delta.toJson
    )
  }

  def totals: Counts = counts.values.foldLeft(Counts())(_ + _)

  def status: String =
    if (refusal.isDefined) "REFUSED"
    else if (abortReason.isDefined) "ABORTED"
    else if (stageFailure.isDefined) "FAILED"
    else if (totals.error > 0L || totals.conflict > 0L) "COMPLETE_WITH_ISSUES"
    else "COMPLETE"

  def exitCode: Int = status match {
    case "COMPLETE" => 0
    case "COMPLETE_WITH_ISSUES" => 1
    case "REFUSED" => 2
    case "FAILED" => 3
    case _ => 4
  }

  def build(
      finishedAt: String,
      elapsedMillis: Long,
      guard: RunGuard,
      writeCalls: Int
  ): ujson.Obj = {
    val stages = counts.keys.map(_._1).toVector.distinct
    val total = totals
    ujson.Obj(
      "schema" -> "scholarchain.load-run-report.v1",
      "stage" -> options.stage.wire,
      "mode" -> options.mode,
      "putMeansWouldWrite" -> !options.execute,
      "status" -> status,
      "loadRunId" -> options.loadRunId,
      "sourceRunId" -> sourceRun.fold[ujson.Value](ujson.Null)(ujson.Str(_)),
      "graphPolicyVersion" -> graphPolicy.fold[ujson.Value](ujson.Null)(ujson.Str(_)),
      "startedAt" -> startedAt,
      "finishedAt" -> finishedAt,
      "elapsedMillis" -> ujson.Num(elapsedMillis.toDouble),
      "rowsReadPerSecond" -> LoadRunReport.rate(total.rowsRead, elapsedMillis),
      "limits" -> ujson.Obj(
        "maxRowsPerTable" -> ujson.Num(options.maxRowsPerTable.toDouble),
        "abortAfterErrors" -> options.abortAfterErrors,
        "abortAfterThrottles" -> options.abortAfterThrottles,
        "rateLimitPerSecond" -> options.rateLimitPerSecond.fold[ujson.Value](ujson.Null)(n =>
          ujson.Num(n.toDouble)
        ),
        "maxAttempts" -> options.maxAttempts
      ),
      "filters" -> ujson.Obj(
        "tables" -> options.tables.fold[ujson.Value](ujson.Null)(set =>
          ujson.Arr.from(set.toVector.map(_.wire).sorted.map(ujson.Str(_)))
        ),
        "windows" -> options.windows.fold[ujson.Value](ujson.Null)(set =>
          ujson.Arr.from(set.toVector.sorted.map(ujson.Str(_)))
        )
      ),
      "overrides" -> ujson.Arr.from(overrides.toVector.map { o =>
        ujson.Obj(
          "manifest" -> o.manifest,
          "field" -> o.field,
          "manifestValue" -> o.manifestValue,
          "appliedValue" -> o.appliedValue,
          "source" -> o.source
        )
      }),
      "counts" -> ujson.Obj.from(stages.map { stage =>
        stage -> ujson.Obj.from(counts.collect {
          case ((s, kind), c) if s == stage =>
            kind -> c.toJson
        })
      }),
      "totals" -> total.toJson,
      "tables" -> ujson.Arr.from(details.toVector),
      "guard" -> ujson.Obj(
        "errorsObserved" -> guard.errors,
        "throttlesObserved" -> guard.throttles,
        "writeCallsAttempted" -> writeCalls
      ),
      "refusal" -> refusal.fold[ujson.Value](ujson.Null)(ujson.Str(_)),
      "abortReason" -> abortReason.fold[ujson.Value](ujson.Null)(ujson.Str(_)),
      "stageFailure" -> stageFailure.fold[ujson.Value](ujson.Null) { (kind, detail) =>
        ujson.Obj("kind" -> kind, "detail" -> detail)
      },
      "rejectionSamples" -> ujson.Arr.from(samples.toVector),
      "notes" -> ujson.Arr.from(notes.toVector.map(ujson.Str(_)))
    )
  }
}

object LoadRunReport {

  /**
   * A standalone run of exactly 12 digits, as an AWS account id appears in a name, an ARN, a URL or
   * free text. A run that is the integer or fraction part of a decimal number (`digits.digits`,
   * such as the rate `13310.898756075460` or `0.123456789012`) is a numeric report field, not an
   * account id, and is not matched. A sentence-final `123456789012.` is still matched.
   */
  private val AccountShaped: scala.util.matching.Regex =
    "(?<![0-9A-Za-z-])(?<![0-9]\\.)[0-9]{12}(?![0-9A-Za-z-])(?!\\.[0-9])".r

  /** Patterns that must never appear in a report. A match withholds the whole report. */
  private val Forbidden: Vector[(String, scala.util.matching.Regex)] = Vector(
    "an access key id" -> "(AKIA|ASIA)[0-9A-Z]{16}".r,
    "secret material" -> "(?i)(secret_?access|aws_secret|session_?token|password|passwd|bearer )".r,
    "a private key" -> "-----BEGIN".r,
    "an ARN" -> "arn:aws".r,
    "a URL" -> "(?i)https?://".r,
    "a service host" -> "(?i)amazonaws".r,
    "an account-shaped number" -> AccountShaped
  )

  /** Throughput is rendered with two decimals so the number never carries a long digit tail. */
  def rate(rows: Long, elapsedMillis: Long): Double =
    if (elapsedMillis <= 0L) 0.0
    else math.round(rows * 1000.0 / elapsedMillis.toDouble * 100.0) / 100.0

  /** The first forbidden pattern a text matches, by description. */
  def violation(text: String): Option[String] =
    Forbidden.collectFirst { case (what, pattern) if pattern.findFirstIn(text).isDefined => what }

  /**
   * The report text to print and write: the report itself, or, when it matches a forbidden pattern,
   * a short report that says it was withheld and why (never what matched).
   */
  def checked(report: ujson.Obj): (String, Boolean) = {
    val text = ujson.write(report, indent = 2)
    violation(text) match {
      case None => (text, true)
      case Some(what) =>
        val withheld = ujson.Obj(
          "schema" -> "scholarchain.load-run-report.v1",
          "status" -> "REPORT_WITHHELD",
          "loadRunId" -> report.value.getOrElse("loadRunId", ujson.Null),
          "reason" -> s"the report matched the secret-like pattern class '$what' and was withheld"
        )
        (ujson.write(withheld, indent = 2), false)
    }
  }
}
