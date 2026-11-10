package scholarchain.core.validation

import scholarchain.core.ids.IdKind
import scholarchain.core.model.SchemaFamily

/**
 * Error codes for contract violations. The wire names are stable: consumers and tests match on
 * them.
 */
enum ErrorCode(val wire: String) {

  /** A required value is absent or JSON null. */
  case Missing extends ErrorCode("MISSING")

  /** A required string is empty or whitespace only. */
  case Blank extends ErrorCode("BLANK")

  /** A confidence or score is NaN, infinite, or outside [0, 1]. */
  case ConfidenceRange extends ErrorCode("CONFIDENCE_RANGE")

  /** The record's schemaVersion is not in the supported set of its schema family. */
  case UnsupportedSchemaVersion extends ErrorCode("UNSUPPORTED_SCHEMA_VERSION")

  /** A stable identifier does not match its documented shape. */
  case MalformedId extends ErrorCode("MALFORMED_ID")

  /** An undirected pair is not in canonical order (a < b), or is a self-pair. */
  case PairOrder extends ErrorCode("PAIR_ORDER")

  /** A time window or year range has start after end, or a year lies outside its window. */
  case TimeWindow extends ErrorCode("TIME_WINDOW")

  /** A stored derived identifier differs from the value recomputed from the record's fields. */
  case IdMismatch extends ErrorCode("ID_MISMATCH")

  /** A count is negative, or a numeric value is NaN or infinite. */
  case NumericRange extends ErrorCode("NUMERIC_RANGE")

  /** A cross-field invariant within one record does not hold. */
  case Invariant extends ErrorCode("INVARIANT")

  /**
   * The JSON does not have the record's shape: wrong type, unknown key, or a non-integer number.
   */
  case MalformedJson extends ErrorCode("MALFORMED_JSON")
}

/**
 * One contract violation.
 *
 * @param path
 *   dotted field path inside the record, for example `provenance.sources[0].recordId`
 */
final case class ValidationError(path: String, code: ErrorCode, message: String) {
  def render: String = s"$path [${code.wire}]: $message"
}

/** A non-empty list of contract violations. */
final case class ValidationErrors(errors: Vector[ValidationError]) {
  require(errors.nonEmpty, "ValidationErrors must hold at least one error")
  def codes: Set[ErrorCode] = errors.map(_.code).toSet
  def message: String = errors.map(_.render).mkString("; ")
}

/** Thrown only by codecs, so that uPickle aborts decoding or encoding of an invalid record. */
final class ValidationException(val errors: ValidationErrors)
    extends RuntimeException(errors.message)

/** Validation result: either every violation found, or the valid value. */
type Validated[A] = Either[ValidationErrors, A]

/** Lists every contract violation of a value. An empty result means the value is valid. */
trait Validator[A] {
  def errors(a: A): Vector[ValidationError]
}

object Validator {
  def apply[A](using v: Validator[A]): Validator[A] = v

  def instance[A](f: A => Vector[ValidationError]): Validator[A] = new Validator[A] {
    def errors(a: A): Vector[ValidationError] = f(a)
  }
}

/** The validation API applied to every shared record. */
object Validation {

  /** Validates `a`. A JSON null inside a required field is reported as `MISSING`. */
  def validate[A](a: A)(using v: Validator[A]): Validated[A] = {
    val found = safeErrors(a)
    if (found.isEmpty) Right(a) else Left(ValidationErrors(found))
  }

  def isValid[A](a: A)(using v: Validator[A]): Boolean = safeErrors(a).isEmpty

  private def safeErrors[A](a: A)(using v: Validator[A]): Vector[ValidationError] =
    if (a == null) Vector(ValidationError("$", ErrorCode.Missing, "record is null"))
    else
      try v.errors(a)
      catch {
        case _: NullPointerException =>
          Vector(ValidationError("$", ErrorCode.Missing, "a required field is null"))
      }
}

/** Reusable checks. Every check returns the violations it found (empty when the value is valid). */
object Rules {
  type Errors = Vector[ValidationError]
  val ok: Errors = Vector.empty

  /** Pattern for version labels such as `er-v1`, `fusion-v1`, `1.4.0`. */
  val VersionLabel = "[A-Za-z0-9][A-Za-z0-9._-]{0,63}".r

  /** Pattern for transformation identifiers such as `hadoop.normalize-dblp`. */
  val TransformationId = "[a-z][a-z0-9]*([._-][a-z0-9]+)*".r

  /** Pattern for dataset identifiers as used in the dataset manifest, such as `dblp`. */
  val DatasetId = "[a-z0-9][a-z0-9._-]{0,127}".r

  /** Smallest and largest accepted publication year. */
  val MinYear = 1000
  val MaxYear = 9999

  def check(cond: Boolean, path: String, code: ErrorCode, message: => String): Errors =
    if (cond) ok else Vector(ValidationError(path, code, message))

  def present[A](value: A, path: String): Errors =
    check(value != null, path, ErrorCode.Missing, "is required")

  def nonBlank(value: String, path: String): Errors =
    if (value == null) Vector(ValidationError(path, ErrorCode.Missing, "is required"))
    else check(value.trim.nonEmpty, path, ErrorCode.Blank, "must not be blank")

  def optNonBlank(value: Option[String], path: String): Errors =
    present(value, path) ++ Option(value).flatten.toVector.flatMap(nonBlank(_, path))

  def nonBlankAll(values: Vector[String], path: String): Errors =
    present(values, path) ++ Option(values).toVector.flatten.zipWithIndex.flatMap { (v, i) =>
      nonBlank(v, s"$path[$i]")
    }

  def matches(
      value: String,
      pattern: scala.util.matching.Regex,
      what: String,
      path: String
  ): Errors =
    nonBlank(value, path) match {
      case e if e.nonEmpty => e
      case _ =>
        check(
          pattern.matches(value),
          path,
          ErrorCode.MalformedId,
          s"is not a valid $what: '$value'"
        )
    }

  def versionLabel(value: String, path: String): Errors =
    matches(value, VersionLabel, "version label", path)

  /** Shape of an ISO-8601 UTC instant such as `2026-11-08T12:00:00Z`. */
  val UtcInstant = "[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(\\.[0-9]{1,9})?Z".r

  /** True for a well-shaped, parseable ISO-8601 UTC instant. */
  def isUtcInstant(value: String): Boolean =
    value != null && UtcInstant.matches(value) &&
      scala.util.Try(java.time.Instant.parse(value)).isSuccess

  def utcInstant(value: String, path: String): Errors =
    nonBlank(value, path) match {
      case e if e.nonEmpty => e
      case _ =>
        check(
          isUtcInstant(value),
          path,
          ErrorCode.Invariant,
          s"must be an ISO-8601 UTC instant, got '$value'"
        )
    }

  def optUtcInstant(value: Option[String], path: String): Errors =
    present(value, path) ++ Option(value).flatten.toVector.flatMap(utcInstant(_, path))

  def optVersionLabel(value: Option[String], path: String): Errors =
    present(value, path) ++ Option(value).flatten.toVector.flatMap(versionLabel(_, path))

  def confidence(value: Double, path: String): Errors =
    check(
      !value.isNaN && value >= 0.0 && value <= 1.0,
      path,
      ErrorCode.ConfidenceRange,
      s"must be a number in [0, 1], got $value"
    )

  def optConfidence(value: Option[Double], path: String): Errors =
    present(value, path) ++ Option(value).flatten.toVector.flatMap(confidence(_, path))

  def finite(value: Double, path: String): Errors =
    check(!value.isNaN && !value.isInfinite, path, ErrorCode.NumericRange, s"must be finite")

  def nonNegative(value: Long, path: String): Errors =
    check(value >= 0L, path, ErrorCode.NumericRange, s"must be >= 0, got $value")

  def positive(value: Long, path: String): Errors =
    check(value > 0L, path, ErrorCode.NumericRange, s"must be > 0, got $value")

  def schemaVersion(value: Int, family: SchemaFamily, path: String = "schemaVersion"): Errors =
    check(
      family.supported.contains(value),
      path,
      ErrorCode.UnsupportedSchemaVersion,
      s"${family.wire} schema version $value is not supported; supported: " +
        family.supported.toVector.sorted.mkString(",")
    )

  def id(value: String, kind: IdKind, path: String): Errors =
    nonBlank(value, path) match {
      case e if e.nonEmpty => e
      case _ =>
        check(
          kind.isValid(value),
          path,
          ErrorCode.MalformedId,
          s"is not a valid ${kind.label}: '$value'"
        )
    }

  def optId(value: Option[String], kind: IdKind, path: String): Errors =
    present(value, path) ++ Option(value).flatten.toVector.flatMap(id(_, kind, path))

  def ids(values: Vector[String], kind: IdKind, path: String): Errors =
    present(values, path) ++ Option(values).toVector.flatten.zipWithIndex.flatMap { (v, i) =>
      id(v, kind, s"$path[$i]")
    }

  def anyId(value: String, kinds: Seq[IdKind], path: String): Errors =
    nonBlank(value, path) match {
      case e if e.nonEmpty => e
      case _ =>
        check(
          kinds.exists(_.isValid(value)),
          path,
          ErrorCode.MalformedId,
          s"is not a valid ${kinds.map(_.label).mkString(" or ")}: '$value'"
        )
    }

  def year(value: Int, path: String): Errors =
    check(
      value >= MinYear && value <= MaxYear,
      path,
      ErrorCode.TimeWindow,
      s"year $value is outside [$MinYear, $MaxYear]"
    )

  def optYear(value: Option[Int], path: String): Errors =
    present(value, path) ++ Option(value).flatten.toVector.flatMap(year(_, path))

  /** A closed year window [start, end]: both years valid and start <= end. */
  def window(start: Int, end: Int, path: String): Errors =
    year(start, s"$path.start") ++ year(end, s"$path.end") ++
      check(
        start <= end,
        path,
        ErrorCode.TimeWindow,
        s"start year $start is after end year $end"
      )

  def distinct[A](values: Vector[A], path: String): Errors =
    present(values, path) ++ (if (values == null) ok
                              else
                                check(
                                  values.distinct.size == values.size,
                                  path,
                                  ErrorCode.Invariant,
                                  "must not contain duplicates"
                                ))

  def nonEmpty[A](values: Vector[A], path: String): Errors =
    present(
      values,
      path
    ) ++ (if (values == null) ok
          else check(values.nonEmpty, path, ErrorCode.Missing, "must not be empty"))

  def nested[A](value: A, path: String)(using v: Validator[A]): Errors =
    if (value == null) Vector(ValidationError(path, ErrorCode.Missing, "is required"))
    else v.errors(value).map(e => e.copy(path = s"$path.${e.path}"))

  def optNested[A](value: Option[A], path: String)(using v: Validator[A]): Errors =
    present(value, path) ++ Option(value).flatten.toVector.flatMap(nested(_, path))

  def eachNested[A](values: Vector[A], path: String)(using v: Validator[A]): Errors =
    present(values, path) ++ Option(values).toVector.flatten.zipWithIndex.flatMap { (a, i) =>
      nested(a, s"$path[$i]")
    }

  def stringMap(values: Map[String, String], path: String): Errors =
    present(values, path) ++ Option(values).toVector.flatten.flatMap { (k, v) =>
      nonBlank(k, s"$path.<key>") ++ present(v, s"$path.$k")
    }

  def finiteMap(values: Map[String, Double], path: String): Errors =
    present(values, path) ++ Option(values).toVector.flatten.flatMap { (k, v) =>
      nonBlank(k, s"$path.<key>") ++ finite(v, s"$path.$k")
    }
}
