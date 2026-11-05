package scholarchain.core.json

import scala.util.control.NonFatal

import scholarchain.core.validation.{
  ErrorCode,
  Validation,
  ValidationError,
  ValidationErrors,
  ValidationException,
  Validator
}
import upickle.default.{ReadWriter, readwriter}

/** An enum with an explicit, frozen wire name. */
trait WireEnum {
  def wire: String
}

/**
 * JSON wire conventions for every ScholarChain record (uPickle 4, the one JSON library).
 *
 *   - Field names are the Scala field names, spelled exactly; no class-name `$type` tag is ever
 *     written, because every record is a final case class (not a sealed hierarchy member).
 *   - Every top-level record carries an integer `schemaVersion`. Readers reject versions outside
 *     the record's supported set (see [[scholarchain.core.model.SchemaFamily]]).
 *   - Every field is required on read. `Option` fields are always written: `None` is JSON `null`,
 *     `Some(x)` is `x`. A missing key is a decode error (`MISSING`), never silently `None`.
 *   - Unknown keys are rejected on read (`MALFORMED_JSON`), so a misspelled or extra field cannot
 *     be dropped silently. A new field therefore needs a new schema version.
 *   - Enums are JSON strings holding their `wire` name. Unknown names are decode errors.
 *   - `Map[String, _]` fields are JSON objects.
 *   - Integer fields (`Int`, `Long`) accept only JSON integers: a fraction or exponent such as
 *     `1.5`, `1.0` or `1e3` is a decode error, never truncated. ujson writes a Long whose magnitude
 *     exceeds 2^53 as a quoted decimal string; readers accept exactly that form back.
 *   - Doubles are written by ujson: integral values without a fraction (`1.0` is written `1`),
 *     others as the shortest round-tripping decimal. NaN and infinities never pass validation.
 *   - Canonical form: object keys sorted by unsigned UTF-8 byte order (equal to code-point order),
 *     recursively, no insignificant whitespace. Golden files use the same order with two-space
 *     indentation. Arrays keep their order; record arrays are ordered by documented rules.
 *   - Decoding and encoding both validate: an invalid record cannot be read or written.
 */
object Json {

  /**
   * Error returned by [[decode]]. `errors` holds contract violations when the JSON parsed but the
   * record is invalid, or one `MISSING` / `MALFORMED_JSON` error when the JSON has the wrong shape.
   */
  final case class DecodeError(errors: ValidationErrors) {
    def message: String = errors.message
    def codes: Set[ErrorCode] = errors.codes
  }

  /** Canonical compact JSON. Fails with the violations when `a` is invalid. */
  def encode[A: ReadWriter](a: A): Either[ValidationErrors, String] =
    toCanonicalValue(a).map(v => ujson.write(v))

  /** Canonical JSON with two-space indentation (golden-file form). */
  def encodePretty[A: ReadWriter](a: A): Either[ValidationErrors, String] =
    toCanonicalValue(a).map(v => ujson.write(v, indent = 2))

  /** Parses and validates. Never returns an invalid record. */
  def decode[A: ReadWriter](json: String): Either[DecodeError, A] =
    try Right(upickle.default.read[A](json))
    catch {
      case NonFatal(e) =>
        findValidation(e) match {
          case Some(v) => Left(DecodeError(v))
          case None => Left(DecodeError(ValidationErrors(Vector(structural(e)))))
        }
    }

  /** Sorts object keys recursively by unsigned UTF-8 byte order. */
  def canonicalize(v: ujson.Value): ujson.Value = v match {
    case o: ujson.Obj =>
      val sorted = o.value.toVector.sortWith((x, y) => Utf8Order.lt(x._1, y._1))
      ujson.Obj.from(sorted.map((k, x) => k -> canonicalize(x)))
    case a: ujson.Arr => ujson.Arr.from(a.value.map(canonicalize))
    case other => other
  }

  private def toCanonicalValue[A: ReadWriter](a: A): Either[ValidationErrors, ujson.Value] =
    try Right(canonicalize(upickle.default.writeJs(a)))
    catch {
      case NonFatal(e) =>
        Left(
          findValidation(e).getOrElse(
            ValidationErrors(Vector(ValidationError("$", ErrorCode.Invariant, rootMessage(e))))
          )
        )
    }

  private def findValidation(e: Throwable): Option[ValidationErrors] =
    chain(e).collectFirst { case v: ValidationException => v.errors }

  private def chain(e: Throwable): Vector[Throwable] =
    Iterator.iterate(e)(_.getCause).takeWhile(_ != null).take(16).toVector

  /** A shape error: JSON path from uPickle's trace, and every distinct message in the chain. */
  private def structural(e: Throwable): ValidationError = {
    val all = chain(e)
    val path = all.collectFirst { case t: upickle.core.TraceVisitor.TraceException => t.jsonPath }
    val messages = all
      .filterNot(_.isInstanceOf[upickle.core.TraceVisitor.TraceException])
      .flatMap(t => Option(t.getMessage))
      .distinct
    val kept = messages.filterNot(m => messages.exists(o => o != m && o.contains(m)))
    val text = if (kept.isEmpty) rootMessage(e) else kept.mkString(": ")
    val code =
      if (text.contains("missing keys")) ErrorCode.Missing else ErrorCode.MalformedJson
    ValidationError(path.getOrElse("$"), code, text)
  }

  private def rootMessage(e: Throwable): String = Option(e.getMessage).getOrElse(e.toString)
}

/** Unsigned UTF-8 byte order. For strings without unpaired surrogates this is code-point order. */
object Utf8Order {
  def compare(x: String, y: String): Int = {
    val a = x.getBytes(java.nio.charset.StandardCharsets.UTF_8)
    val b = y.getBytes(java.nio.charset.StandardCharsets.UTF_8)
    java.util.Arrays.compareUnsigned(a, b)
  }
  def lt(x: String, y: String): Boolean = compare(x, y) < 0
  val ordering: Ordering[String] = Ordering.fromLessThan(lt)

  /** Lexicographic order of string triples, each component by unsigned UTF-8 bytes. */
  val tuple3: Ordering[(String, String, String)] =
    Ordering.Tuple3(using ordering, ordering, ordering)
}

/**
 * Codec builders shared by all records. Record files `import Codecs.given` so that the strict
 * integer codecs below take precedence over uPickle's defaults, which truncate `1.5` to `1`.
 */
object Codecs {

  private val SafeInteger = 9007199254740992.0 // 2^53
  private val LargeIntString = "-?[1-9][0-9]{15,18}".r

  /**
   * Reads a JSON integer (no fraction, no exponent) within [lo, hi]. With `quotedLarge`, it also
   * reads a quoted decimal whose magnitude exceeds 2^53, the form in which ujson writes such Longs.
   */
  private final class StrictIntegral[T](
      what: String,
      lo: Long,
      hi: Long,
      quotedLarge: Boolean,
      conv: Long => T
  ) extends upickle.default.SimpleReader[T] {
    override def expectedMsg: String = s"expected a JSON integer ($what)"
    private def fit(v: Long): T =
      if (v < lo || v > hi) throw new upickle.core.Abort(s"$what out of range: $v")
      else conv(v)
    override def visitInt32(d: Int, index: Int): T = fit(d.toLong)
    override def visitInt64(d: Long, index: Int): T = fit(d)
    override def visitUInt64(d: Long, index: Int): T =
      if (d < 0L) throw new upickle.core.Abort(s"$what out of range") else fit(d)
    override def visitString(s: CharSequence, index: Int): T = {
      val t = s.toString
      val v =
        if (quotedLarge && LargeIntString.matches(t)) t.toLongOption
        else None
      v match {
        case Some(x) if math.abs(x.toDouble) > SafeInteger => fit(x)
        case _ => throw new upickle.core.Abort(s"expected a JSON integer ($what), got \"$t\"")
      }
    }
    override def visitFloat64(d: Double, index: Int): T =
      throw new upickle.core.Abort(s"expected a JSON integer ($what), got $d")
    override def visitFloat64StringParts(
        s: CharSequence,
        decIndex: Int,
        expIndex: Int,
        index: Int
    ): T =
      if (decIndex != -1 || expIndex != -1)
        throw new upickle.core.Abort(s"expected a JSON integer ($what), got $s")
      else
        fit(
          try java.lang.Long.parseLong(s.toString)
          catch {
            case _: NumberFormatException =>
              throw new upickle.core.Abort(s"$what out of range: $s")
          }
        )
  }

  given strictInt: ReadWriter[Int] = upickle.default.ReadWriter.join(
    new StrictIntegral[Int]("Int", Int.MinValue.toLong, Int.MaxValue.toLong, false, _.toInt),
    upickle.default.IntWriter
  )

  given strictLong: ReadWriter[Long] = upickle.default.ReadWriter.join(
    new StrictIntegral[Long]("Long", Long.MinValue, Long.MaxValue, true, identity),
    upickle.default.LongWriter
  )

  /** Wraps a derived codec so that both reading and writing reject invalid values. */
  def validated[A](rw: ReadWriter[A])(using Validator[A]): ReadWriter[A] =
    rw.bimap[A](ensureValid, ensureValid)

  private def ensureValid[A](a: A)(using Validator[A]): A =
    Validation.validate(a) match {
      case Right(ok) => ok
      case Left(errors) => throw new ValidationException(errors)
    }

  /** String codec for a [[WireEnum]]. Unknown wire names fail decoding. */
  def wireEnum[E <: WireEnum](typeName: String, values: Array[E]): ReadWriter[E] = {
    val byWire = values.map(e => e.wire -> e).toMap
    require(byWire.size == values.length, s"$typeName has duplicate wire names")
    readwriter[String].bimap[E](
      _.wire,
      s =>
        byWire.getOrElse(
          s,
          throw new IllegalArgumentException(
            s"unknown $typeName '$s'; expected one of ${values.map(_.wire).mkString(",")}"
          )
        )
    )
  }
}
