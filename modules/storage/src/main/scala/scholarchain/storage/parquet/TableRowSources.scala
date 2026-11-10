package scholarchain.storage.parquet

import scala.util.control.NonFatal

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.{FileSystem, Path}
import org.apache.parquet.example.data.Group
import org.apache.parquet.hadoop.{ParquetFileReader, ParquetReader}
import org.apache.parquet.hadoop.example.GroupReadSupport
import scholarchain.core.model.{OutputTableRef, TableFormat}
import scholarchain.core.ports.{
  StorageError,
  StorageResult,
  TableRow,
  TableRowSourcePort,
  TableRowStream
}

/**
 * Reads the rows of one Spark output table as the neutral [[TableRow]] shape, over
 * `parquet-hadoop`, with NO dependency on the Spark analytics module (CLAUDE.md module boundaries)
 * and no Spark session.
 *
 * IT READS THE LAYOUT AS WRITTEN (Phase 7 human decision 7). A table reference names a DIRECTORY,
 * exactly the one [[scholarchain.core.model.SparkOutput.tableDir]] built, and the Parquet part
 * files inside it are whatever Spark named them: the observed Phase 6 output holds
 * `part-00000-<uuid>-c000.snappy.parquet` next to `_SUCCESS` and `.crc` files, not the
 * `part-00000.parquet` of the convention. This reader therefore lists the directory and takes every
 * entry that ends in `.parquet` and does not start with `.` or `_`, in name order, so the row order
 * of one table is deterministic across runs of the same export.
 *
 * NOTHING IS COLLECTED IN MEMORY. [[read]] opens a forward-only cursor over the part files in
 * order; the caller closes it. A failure is terminal: the cursor returns it once and the caller
 * reports it.
 *
 * A COUNT COSTS NO ROW READ. [[rowCount]] sums the record counts from the Parquet footers, which is
 * what a load manifest's count check needs.
 */
final class ParquetTableRowSource(
    configuration: Configuration = StorageHadoopConfiguration.default
) extends TableRowSourcePort {
  import ParquetTableRowSource.*

  def rowCount(ref: OutputTableRef): StorageResult[Long] =
    for {
      valid <- validated(ref)
      files <- partFiles(configuration, valid.uri)
      count <- files.foldLeft[StorageResult[Long]](Right(0L)) { (acc, file) =>
        acc.flatMap(seen =>
          guard(valid.uri, "readFooter") {
            val reader = ParquetFileReader.open(
              org.apache.parquet.hadoop.util.HadoopInputFile.fromPath(file, configuration)
            )
            try reader.getRecordCount
            finally reader.close()
          }.map(seen + _)
        )
      }
    } yield count

  def read(ref: OutputTableRef): StorageResult[TableRowStream] =
    for {
      valid <- validated(ref)
      files <- partFiles(configuration, valid.uri)
    } yield new ParquetRowStream(valid, files, configuration)

  private def validated(ref: OutputTableRef): StorageResult[OutputTableRef] =
    if (ref == null) Left(StorageError.invalidRequest("table-row-source", "the reference is null"))
    else if (ref.format != TableFormat.Parquet)
      Left(
        StorageError.invalidRequest(
          ref.uri,
          s"this reader reads ${TableFormat.Parquet.wire}, not ${ref.format.wire}"
        )
      )
    else Right(ref)
}

object ParquetTableRowSource {

  /**
   * True for a Parquet part file: the suffix matches and the name is not a marker or a checksum.
   */
  def isPartFile(name: String): Boolean =
    name != null && name.endsWith(TableFormat.Parquet.suffix) && !name.startsWith(".") &&
      !name.startsWith("_")

  /** Runs `body`, turning a read failure into a classified storage error. */
  private[parquet] def guard[A](resource: String, operation: String)(
      body: => A
  ): StorageResult[A] =
    try Right(body)
    catch {
      case e: java.io.FileNotFoundException =>
        Left(
          StorageError.notFound(
            resourceName(resource),
            s"$operation found no file (${e.getClass.getSimpleName})"
          )
        )
      case NonFatal(e) =>
        Left(
          StorageError.underlying(
            resourceName(resource),
            s"$operation failed with ${e.getClass.getSimpleName}",
            e.getClass.getSimpleName
          )
        )
    }

  /**
   * The LOGICAL name of a table directory for an error message: the last three path segments. A
   * table directory is a local or object-store path, and a full path may name a host or a bucket,
   * so only the tail is reported.
   */
  private[parquet] def resourceName(uri: String): String = {
    val segments = Option(uri).getOrElse("").stripSuffix("/").split('/').filter(_.nonEmpty)
    if (segments.isEmpty) "table" else segments.takeRight(3).mkString("/")
  }

  /** The Parquet part files of one table directory, in name order. */
  private[parquet] def partFiles(
      configuration: Configuration,
      uri: String
  ): StorageResult[Vector[Path]] =
    guard(uri, "listStatus") {
      val directory = new Path(uri)
      val fileSystem: FileSystem = directory.getFileSystem(configuration)
      if (!fileSystem.exists(directory)) None
      else
        Some(
          fileSystem
            .listStatus(directory)
            .toVector
            .filter(status => status.isFile && isPartFile(status.getPath.getName))
            .map(_.getPath)
            .sortBy(_.getName)
        )
    }.flatMap {
      case None =>
        Left(
          StorageError.notFound(
            resourceName(uri),
            "the table directory does not exist; the manifest names an output that was not written"
          )
        )
      case Some(files) => Right(files)
    }
}

/** A forward-only cursor over the Parquet part files of one table, opened one file at a time. */
private final class ParquetRowStream(
    val ref: OutputTableRef,
    files: Vector[org.apache.hadoop.fs.Path],
    configuration: Configuration
) extends TableRowStream {
  import ParquetTableRowSource.*

  private var remaining: Vector[org.apache.hadoop.fs.Path] = files
  private var current: Option[ParquetReader[Group]] = None
  private var failed = false

  def next(): Option[StorageResult[TableRow]] =
    if (failed) None
    else
      openNext() match {
        case Left(error) =>
          failed = true
          Some(Left(error))
        case Right(None) => None
        case Right(Some(reader)) =>
          guard(ref.uri, "read") {
            Option(reader.read())
          } match {
            case Left(error) =>
              failed = true
              Some(Left(error))
            case Right(Some(group)) =>
              Some(Right(TableRow(ParquetJson.recordToJson(group).value.toMap)))
            case Right(None) =>
              closeCurrent()
              next()
          }
      }

  /** The reader of the file being read, opening the next file when the previous one is finished. */
  private def openNext(): StorageResult[Option[ParquetReader[Group]]] = current match {
    case some @ Some(_) => Right(some)
    case None =>
      remaining.headOption match {
        case None => Right(None)
        case Some(file) =>
          remaining = remaining.drop(1)
          guard(ref.uri, "openFile") {
            ParquetReader.builder(new GroupReadSupport(), file).withConf(configuration).build()
          }.map { reader =>
            current = Some(reader)
            current
          }
      }
  }

  private def closeCurrent(): Unit = {
    current.foreach(reader =>
      try reader.close()
      catch { case NonFatal(_) => () }
    )
    current = None
  }

  def close(): Unit = {
    closeCurrent()
    remaining = Vector.empty
  }
}

/**
 * Reads the rows of one JSONL output table. Core carries the format on the table reference
 * ([[OutputTableRef.format]]) and says one adapter dispatches on it, so the second format is
 * implemented rather than assumed away; the Phase 6 export writes Parquet throughout.
 */
final class JsonlTableRowSource(
    configuration: Configuration = StorageHadoopConfiguration.default
) extends TableRowSourcePort {
  import ParquetTableRowSource.{guard, resourceName}

  def rowCount(ref: OutputTableRef): StorageResult[Long] =
    read(ref).flatMap { stream =>
      try {
        var count = 0L
        var failure: Option[StorageError] = None
        var finished = false
        while (!finished && failure.isEmpty) stream.next() match {
          case None => finished = true
          case Some(Left(error)) => failure = Some(error)
          case Some(Right(_)) => count += 1L
        }
        failure.fold[StorageResult[Long]](Right(count))(Left.apply)
      } finally stream.close()
    }

  def read(ref: OutputTableRef): StorageResult[TableRowStream] =
    if (ref == null) Left(StorageError.invalidRequest("table-row-source", "the reference is null"))
    else if (ref.format != TableFormat.Jsonl)
      Left(
        StorageError.invalidRequest(
          resourceName(ref.uri),
          s"this reader reads ${TableFormat.Jsonl.wire}, not ${ref.format.wire}"
        )
      )
    else
      guard(ref.uri, "listStatus") {
        val directory = new Path(ref.uri)
        val fileSystem = directory.getFileSystem(configuration)
        if (!fileSystem.exists(directory)) Vector.empty
        else
          fileSystem
            .listStatus(directory)
            .toVector
            .filter(status =>
              status.isFile && status.getPath.getName.endsWith(TableFormat.Jsonl.suffix) &&
                !status.getPath.getName.startsWith(".") && !status.getPath.getName.startsWith("_")
            )
            .map(_.getPath)
            .sortBy(_.getName)
      }.flatMap { files =>
        if (files.isEmpty)
          Left(
            StorageError.notFound(
              resourceName(ref.uri),
              "the table directory holds no JSONL part file"
            )
          )
        else Right(new JsonlRowStream(ref, files, configuration))
      }
}

private final class JsonlRowStream(
    val ref: OutputTableRef,
    files: Vector[org.apache.hadoop.fs.Path],
    configuration: Configuration
) extends TableRowStream {
  import ParquetTableRowSource.guard

  private val lines: Iterator[String] = {
    val all = files.iterator.flatMap { file =>
      val fileSystem = file.getFileSystem(configuration)
      val stream = fileSystem.open(file)
      val source = scala.io.Source.fromInputStream(stream, "UTF-8")
      source.getLines().toVector
    }
    all.filter(_.trim.nonEmpty)
  }
  private var failed = false

  def next(): Option[StorageResult[TableRow]] =
    if (failed || !lines.hasNext) None
    else
      guard(ref.uri, "readLine")(ujson.read(lines.next()).obj.toMap) match {
        case Left(error) =>
          failed = true
          Some(Left(error))
        case Right(fields) => Some(Right(TableRow(fields)))
      }

  def close(): Unit = failed = true
}

/** Picks the reader one table reference needs, so a loader never dispatches on a format itself. */
final class TableRowSources(
    configuration: Configuration = StorageHadoopConfiguration.default
) extends TableRowSourcePort {
  private val parquet = new ParquetTableRowSource(configuration)
  private val jsonl = new JsonlTableRowSource(configuration)

  private def sourceOf(ref: OutputTableRef): StorageResult[TableRowSourcePort] =
    if (ref == null || ref.format == null)
      Left(StorageError.invalidRequest("table-row-source", "the reference has no format"))
    else
      ref.format match {
        case TableFormat.Parquet => Right(parquet)
        case TableFormat.Jsonl => Right(jsonl)
      }

  def rowCount(ref: OutputTableRef): StorageResult[Long] = sourceOf(ref).flatMap(_.rowCount(ref))
  def read(ref: OutputTableRef): StorageResult[TableRowStream] = sourceOf(ref).flatMap(_.read(ref))
}

/**
 * The Hadoop configuration the row sources read with.
 *
 * ONE SETTING IS NOT A DEFAULT, AND HERE IS WHY. `parquet.hadoop.vectored.io.enabled` is turned
 * OFF. Observed on 2026-11-09 with parquet-hadoop 1.16.0 and hadoop-client 3.4.2 on this tree:
 * reading a Parquet part file from the LOCAL file system through the vectored-read path fails with
 * `java.io.EOFException: Read past End of File` raised by
 * `org.apache.hadoop.fs.RawLocalFileSystem$AsyncHandler.completed`, before any row is produced. The
 * footer read is unaffected, so a row count succeeds while the row read fails, which is exactly how
 * the defect showed up. With the setting off, the same file reads row for row.
 *
 * This matters beyond the tests: the Phase 6 bounded export is written to the local file system, so
 * a local load would hit the same path. The setting changes HOW bytes are read, not WHICH bytes, so
 * it is safe for object storage too; reinstating it needs a measured reason and a re-test on both
 * file systems.
 */
object StorageHadoopConfiguration {

  /** The Parquet setting that selects the Hadoop vectored-read path. */
  val VectoredIoKey = "parquet.hadoop.vectored.io.enabled"

  /** A configuration with the Hadoop defaults and the vectored-read path turned off. */
  def default: Configuration = {
    val configuration = new Configuration()
    configuration.setBoolean(VectoredIoKey, false)
    configuration
  }
}
