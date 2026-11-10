package scholarchain.storage.load

import scala.util.control.NonFatal

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.Path
import scholarchain.core.json.Json
import scholarchain.core.model.{
  DynamoDbLoadManifest,
  LoadTarget,
  NeptuneLoadManifest,
  S3LoadManifest,
  S3VectorsLoadManifest
}
import scholarchain.core.ports.{StorageError, StorageResult}
import scholarchain.storage.parquet.StorageHadoopConfiguration
import upickle.default.ReadWriter

/** The four load manifests of one Spark run, decoded. */
final case class LoadManifestSet(
    neptune: NeptuneLoadManifest,
    dynamoDb: DynamoDbLoadManifest,
    s3: S3LoadManifest,
    s3Vectors: S3VectorsLoadManifest
) {

  /** The run that produced all four; they must agree, and [[LoadManifests]] checks that they do. */
  def sourceRunId: String = neptune.provenance.pipelineRunId
}

/**
 * Reads the four load manifests from the directory the Spark run wrote them to.
 *
 * WHY THIS EXISTS, AND WHAT IT FIXES. The loaders take a manifest VALUE, and until now the only
 * code that produced one was a test that built it in memory. Nothing in this module read the
 * `_load` directory, so nothing in this module filtered what is actually in that directory: the
 * export writes a Hadoop `.crc` SIDECAR next to each manifest, so a naive listing of
 * `.../run=<id>/` yields eight entries, four of which are `.neptune-load-manifest.json.crc` and its
 * siblings. spark-engineer's own inspection script tripped on exactly that. This object is the one
 * place the directory is read, and it refuses anything that is not one of the four expected names.
 *
 * TWO RULES.
 *   1. A FILE IS SELECTED BY ITS EXACT EXPECTED NAME, not by a suffix match. The name of each
 *      manifest is `<target file stem>-load-manifest.json` ([[LoadTarget.fileStem]]), so a dotfile,
 *      a marker, a checksum sidecar and anything else in the directory are all ignored by
 *      construction rather than by a filter that has to anticipate them. [[isManifestFile]] also
 *      refuses a name beginning with `.` or `_`, so the rule holds even if a future export puts a
 *      file called `._load-manifest.json` there.
 *   2. ALL FOUR OR NONE. A run whose directory is missing one manifest is reported, not loaded in
 *      part, because the four describe one export and a load that read three of them would report
 *      counts for an export it had not fully seen.
 */
object LoadManifests {

  /** The file name of one target's manifest, as the Spark output layout writes it. */
  def fileNameOf(target: LoadTarget): String = s"${target.fileStem}-load-manifest.json"

  /** Every expected manifest file name, by target. */
  val expectedFileNames: Map[LoadTarget, String] =
    LoadTarget.values.toVector.map(target => target -> fileNameOf(target)).toMap

  /**
   * True for a name this reader accepts: one of the four expected names, and not a dotfile, a
   * marker or a checksum sidecar.
   */
  def isManifestFile(name: String): Boolean =
    name != null && !name.startsWith(".") && !name.startsWith("_") &&
      expectedFileNames.values.exists(_ == name)

  /** The target one accepted file name belongs to. */
  def targetOf(name: String): Option[LoadTarget] =
    expectedFileNames.collectFirst { case (target, expected) if expected == name => target }

  /**
   * The manifest files of one load directory, by target, ignoring everything else the directory
   * holds.
   */
  def listManifestFiles(
      directory: String,
      configuration: Configuration = StorageHadoopConfiguration.default
  ): StorageResult[Map[LoadTarget, Path]] =
    guard(directory, "listStatus") {
      val path = new Path(directory)
      val fileSystem = path.getFileSystem(configuration)
      if (!fileSystem.exists(path)) None
      else
        Some(
          fileSystem
            .listStatus(path)
            .toVector
            .filter(status => status.isFile && isManifestFile(status.getPath.getName))
            .flatMap(status => targetOf(status.getPath.getName).map(_ -> status.getPath))
            .toMap
        )
    }.flatMap {
      case None =>
        Left(
          StorageError.notFound(
            resourceName(directory),
            "the load-manifest directory does not exist"
          )
        )
      case Some(found) => Right(found)
    }

  /** The four manifests of one load directory, decoded through their core codecs. */
  def readAll(
      directory: String,
      configuration: Configuration = StorageHadoopConfiguration.default
  ): StorageResult[LoadManifestSet] =
    for {
      files <- listManifestFiles(directory, configuration)
      missing = LoadTarget.values.toVector.filterNot(files.contains)
      _ <-
        if (missing.isEmpty) Right(())
        else
          Left(
            StorageError.notFound(
              resourceName(directory),
              s"this export is missing the ${missing.map(_.wire).sorted.mkString(", ")} load " +
                "manifest; the four describe one export and are read together"
            )
          )
      neptune <- decode[NeptuneLoadManifest](directory, files(LoadTarget.Neptune), configuration)
      dynamoDb <- decode[DynamoDbLoadManifest](directory, files(LoadTarget.DynamoDb), configuration)
      s3 <- decode[S3LoadManifest](directory, files(LoadTarget.S3), configuration)
      vectors <- decode[S3VectorsLoadManifest](
        directory,
        files(LoadTarget.S3Vectors),
        configuration
      )
      runIds = Vector(
        neptune.provenance.pipelineRunId,
        dynamoDb.provenance.pipelineRunId,
        s3.provenance.pipelineRunId,
        vectors.provenance.pipelineRunId
      ).distinct
      _ <-
        if (runIds.size == 1) Right(())
        else
          Left(
            StorageError.invalidRequest(
              resourceName(directory),
              s"the four manifests name ${runIds.size} different producing runs; they must " +
                "describe one export"
            )
          )
    } yield LoadManifestSet(neptune, dynamoDb, s3, vectors)

  private def decode[A: ReadWriter](
      directory: String,
      file: Path,
      configuration: Configuration
  ): StorageResult[A] =
    guard(directory, s"read[${file.getName}]") {
      val fileSystem = file.getFileSystem(configuration)
      val stream = fileSystem.open(file)
      try new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)
      finally stream.close()
    }.flatMap(text =>
      Json
        .decode[A](text)
        .left
        .map(error =>
          StorageError.invalidRequest(
            resourceName(directory),
            s"${file.getName} does not decode into its manifest: ${error.message}"
          )
        )
    )

  /** The last three path segments only: a load directory may name a host or a bucket. */
  private def resourceName(uri: String): String = {
    val segments = Option(uri).getOrElse("").stripSuffix("/").split('/').filter(_.nonEmpty)
    if (segments.isEmpty) "load-manifests" else segments.takeRight(3).mkString("/")
  }

  private def guard[A](directory: String, operation: String)(body: => A): StorageResult[A] =
    try Right(body)
    catch {
      case e: java.io.FileNotFoundException =>
        Left(
          StorageError.notFound(
            resourceName(directory),
            s"$operation found no file (${e.getClass.getSimpleName})"
          )
        )
      case NonFatal(e) =>
        Left(
          StorageError.underlying(
            resourceName(directory),
            s"$operation failed with ${e.getClass.getSimpleName}",
            e.getClass.getSimpleName
          )
        )
    }
}
