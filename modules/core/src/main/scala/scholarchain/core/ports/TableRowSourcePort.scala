package scholarchain.core.ports

import scala.collection.mutable.ArrayBuffer

import scholarchain.core.json.Json
import scholarchain.core.model.{
  LoadRejection,
  LoadRejectionReason,
  LoadReport,
  OutputTableRef,
  SafeText
}
import scholarchain.core.validation.{ErrorCode, Validator}
import scholarchain.core.validation.Rules.*
import upickle.default.ReadWriter

/**
 * One row of one output table, as a neutral field map.
 *
 * The map holds `ujson.Value` because uPickle is the project's one JSON library, not because the
 * source is JSON: a Parquet reader builds the same map from a Parquet row, and a JSONL reader
 * builds it from a parsed line. That is what makes this port format agnostic across
 * [[scholarchain.core.model.TableFormat]] values.
 *
 * ONE RULE FOR LARGE INTEGERS. A `Long` whose magnitude exceeds 2^53 cannot be represented exactly
 * by `ujson.Num`, which is backed by a `Double`. A reader gives such a value as `ujson.Str` holding
 * its decimal digits, exactly the form uPickle writes and accepts
 * ([[scholarchain.core.json.Json]]). Every other integer is a `ujson.Num` without a fraction.
 */
final case class TableRow(fields: Map[String, ujson.Value]) {
  def json: ujson.Obj = ujson.Obj.from(Option(fields).getOrElse(Map.empty).toVector)

  /** The value of a field, when the row holds it and it is a string. */
  def text(field: String): Option[String] =
    Option(fields).getOrElse(Map.empty).get(field).collect { case s: ujson.Str => s.value }
}

object TableRow {
  given Validator[TableRow] = Validator.instance { r =>
    present(r.fields, "fields") ++
      Option(r.fields).getOrElse(Map.empty).toVector.flatMap((k, _) => nonBlank(k, "fields.<key>"))
  }

  def of(fields: (String, ujson.Value)*): TableRow = TableRow(fields.toMap)
}

/** Converts between a [[TableRow]] and a core record, using the record's own codec. */
object RowCodec {

  /**
   * Decodes one row into a core record. The record's codec validates it, so a decoded value is
   * always a valid record: a row that violates the contract is a decode error, never a record.
   */
  def decode[A: ReadWriter](row: TableRow): Either[Json.DecodeError, A] =
    if (row == null)
      Left(
        Json.DecodeError(
          scholarchain.core.validation.ValidationErrors(
            Vector(
              scholarchain.core.validation
                .ValidationError("$", ErrorCode.Missing, "row is null")
            )
          )
        )
      )
    else Json.decode[A](ujson.write(row.json))

  /** Renders a core record as a row, the inverse of [[decode]] for a valid record. */
  def encode[A: ReadWriter](
      value: A
  ): Either[scholarchain.core.validation.ValidationErrors, TableRow] =
    Json.encode(value).map(text => TableRow(ujson.read(text).obj.toMap))
}

/** A forward-only cursor over the rows of one table. The caller closes it. */
trait TableRowStream extends AutoCloseable {

  /** The table this stream reads. */
  def ref: OutputTableRef

  /**
   * The next row, `None` at the end of the table, or a failure that stopped the read. A failure is
   * terminal: the caller stops reading and reports it.
   */
  def next(): Option[StorageResult[TableRow]]
}

/**
 * The rows of one table, decoded.
 *
 * @param rowsRead
 *   every row the stream produced, decoded or refused
 * @param rejections
 *   a bounded sample of the refused rows, with the row index of each
 */
final case class DecodedRows[A](rows: Vector[A], rowsRead: Long, rejections: Vector[LoadRejection])

/**
 * Reads the rows of one Spark output table as decoded core records.
 *
 * This is the port the Parquet reader of the storage module implements. It mentions NO Spark type:
 * the storage module must not depend on the Spark analytics module, and a loader must not need a
 * Spark session to read a table that Spark wrote. The table's format is carried by
 * [[OutputTableRef.format]], and one adapter dispatches on it.
 *
 * WHICH RECORD A TABLE HOLDS. [[OutputTable.recordType]] names the core schema family of the rows,
 * so a loader chooses the codec from the table reference rather than guessing.
 *
 * PROVENANCE DEPTH. Rows of the AGGREGATE tables (components, communities, k-core and bridge rows,
 * paths, temporal rows) carry snapshot-level provenance (`j09-export:<hadoop run id>`), which is
 * not a resolvable source record. This port returns the provenance that was written and promises
 * nothing more: a consumer that needs the producing entity-resolution run reads the Spark run
 * manifest, because no row names it.
 */
trait TableRowSourcePort {

  /** The number of rows the table holds, for the count check a load manifest asks for. */
  def rowCount(ref: OutputTableRef): StorageResult[Long]

  /** Opens a cursor over the table's rows. The caller closes it. */
  def read(ref: OutputTableRef): StorageResult[TableRowStream]
}

object TableRowSourcePort {

  /**
   * Decodes every row of a stream, collecting a bounded sample of the refusals. It does not close
   * the stream: the caller owns it. A stream failure is terminal and is returned as the error.
   */
  def decodeAll[A: ReadWriter](
      stream: TableRowStream,
      maxRejections: Int = LoadReport.MaxRejectionSamples
  ): StorageResult[DecodedRows[A]] = {
    val rows = ArrayBuffer.empty[A]
    val rejections = ArrayBuffer.empty[LoadRejection]
    var index = 0L
    var failure: Option[StorageError] = None
    var finished = false
    while (!finished && failure.isEmpty) {
      stream.next() match {
        case None => finished = true
        case Some(Left(e)) => failure = Some(e)
        case Some(Right(row)) =>
          RowCodec.decode[A](row) match {
            case Right(value) => rows.append(value)
            case Left(error) =>
              if (rejections.size < maxRejections)
                rejections.append(
                  LoadRejection(
                    index,
                    row.text("recordId"),
                    reasonOf(error),
                    SafeText.sanitize(error.message)
                  )
                )
          }
          index += 1L
      }
    }
    failure match {
      case Some(e) => Left(e)
      case None => Right(DecodedRows(rows.toVector, index, rejections.toVector))
    }
  }

  /** A shape error is a decode failure; a contract violation is a validation failure. */
  private def reasonOf(error: Json.DecodeError): LoadRejectionReason =
    if (error.codes.contains(ErrorCode.MalformedJson) || error.codes.contains(ErrorCode.Missing))
      LoadRejectionReason.DecodeFailure
    else LoadRejectionReason.ValidationFailure
}
