package scholarchain.spark

import org.apache.hadoop.fs.{FileSystem, Path}
import org.apache.spark.sql.{DataFrame, Row, SparkSession}
import org.apache.spark.sql.functions.{col, input_file_name}
import org.apache.spark.storage.StorageLevel

import scholarchain.core.json.Json
import scholarchain.core.model.{ExportFamily, ExportManifest, SnapshotRef, SparkExport}

/**
 * One decoded input: the valid records as a persisted DataFrame of the record schema, the number of
 * lines read, and the lines the core codec rejected.
 *
 * @param rawLines
 *   lines read from the files (before decoding)
 * @param rejected
 *   lines that failed core decoding or validation
 * @param rejectExamples
 *   up to 20 reject reasons (tiny driver summary)
 */
final case class DecodedInput(
    kind: RecordKind,
    uri: String,
    frame: DataFrame,
    rawLines: Long,
    rejected: Long,
    rejectExamples: Vector[String],
    manifest: Option[ExportManifest]
) {
  def valid: Long = rawLines - rejected
  def release(): Unit = {
    val _ = frame.unpersist(blocking = false)
  }
}

/**
 * Reads the Hadoop J09 export (bare core records, `_manifest.json` per family) and the entity
 * resolution `cluster-assignments.jsonl`. This replaces the S05 "envelope" decoding of the earlier
 * `CoauthorGraphBuilder`: J09 writes bare records, not `{"type":..,"record":..}` lines.
 *
 * Operational notes:
 *   - Input tables and schema versions: the six J09 families (`work` WorkRecord v1,
 *     `author-mention` AuthorMention v1, `team` PublicationTeam v1, `pair-candidate`
 *     CoauthorPairCandidate v1, `topic` Topic v1, `institution` Institution v1) and
 *     ClusterAssignment v1. A line whose `schemaVersion` the core codec does not support is
 *     rejected, never guessed.
 *   - Verification, before any record is used: the family directory must hold a valid
 *     `_manifest.json` (a directory without one is incomplete and is refused), the manifest must
 *     name the requested family and dataset snapshot, every part file `part-NNNNN.jsonl[.gz]` the
 *     manifest counts must exist, and the number of lines read per part file must equal
 *     `partitionRecordCounts(i)`. Any mismatch throws `IllegalStateException`.
 *   - Partitioning: one Spark task per part file (gzip is not splittable). No repartition on read.
 *   - Shuffle boundaries: none. The per-file line count is a single narrow aggregation whose result
 *     has one row per part file (tiny, collected).
 *   - Cache/persist: the decoded DataFrame is persisted MEMORY_AND_DISK because the jobs use each
 *     family several times. Call [[DecodedInput.release]] when done.
 *   - Driver memory: manifests (one small JSON per family) and per-file counts only.
 *   - Rejects: undecodable lines are counted, up to 20 reasons are kept, and the caller turns a
 *     non-zero count into an invariant failure. They are not dropped silently.
 */
object ExportReader {
  private val Examples = 20

  /** The six J09 families Spark consumes, with their record kinds. */
  val Families: Vector[(ExportFamily, RecordKind)] = Vector(
    ExportFamily.Work -> RecordKind.Work,
    ExportFamily.AuthorMention -> RecordKind.Mention,
    ExportFamily.Team -> RecordKind.Team,
    ExportFamily.PairCandidate -> RecordKind.Pair,
    ExportFamily.Topic -> RecordKind.TopicK,
    ExportFamily.Institution -> RecordKind.InstitutionK
  )

  /** Reads and verifies one J09 family. */
  def readFamily(
      spark: SparkSession,
      loc: ExportLocation,
      family: ExportFamily,
      kind: RecordKind
  ): DecodedInput = {
    val dir = SparkExport
      .partitionDir(loc.root, family, loc.datasetId, loc.datasetVersion, loc.runId)
      .fold(e => throw new IllegalArgumentException(e), identity)
    val manifestPath = s"$dir/${SparkExport.ManifestFileName}"
    val fs = fileSystem(spark, manifestPath)
    if (!fs.exists(new Path(manifestPath)))
      throw new IllegalStateException(
        s"incomplete export: no ${SparkExport.ManifestFileName} for family ${family.wire} at $dir"
      )
    val manifest = Json
      .decode[ExportManifest](readText(fs, manifestPath))
      .fold(
        e =>
          throw new IllegalStateException(
            s"invalid ${SparkExport.ManifestFileName} for ${family.wire}: ${e.message}"
          ),
        identity
      )
    if (manifest.family != family)
      throw new IllegalStateException(
        s"manifest at $dir is for ${manifest.family.wire}, expected ${family.wire}"
      )
    if (
      manifest.snapshot.datasetId != loc.datasetId ||
      manifest.snapshot.datasetVersion != loc.datasetVersion
    )
      throw new IllegalStateException(
        s"manifest snapshot ${manifest.snapshot} does not match ${loc.datasetId}/${loc.datasetVersion}"
      )
    val parts = (0 until manifest.partitionCount).map { i =>
      s"$dir/${SparkExport.partFileName(i, manifest.compression)}"
    }
    parts.foreach { p =>
      if (!fs.exists(new Path(p)))
        throw new IllegalStateException(
          s"incomplete export: part file $p listed by manifest is absent"
        )
    }
    val lines = spark.read.text(parts*).withColumn("_file", input_file_name())
    verifyPartCounts(lines, manifest, family, dir)
    decode(spark, lines.select("value"), kind, dir, Some(manifest))
  }

  /** Reads a JSONL file (or glob/directory) of `kind` with no manifest, for example assignments. */
  def readJsonl(spark: SparkSession, path: String, kind: RecordKind): DecodedInput = {
    val lines = spark.read.text(path)
    decode(spark, lines, kind, path, None)
  }

  /** Decodes lines of `kind` with the core codec into a persisted DataFrame. */
  def decode(
      spark: SparkSession,
      lines: DataFrame,
      kind: RecordKind,
      uri: String,
      manifest: Option[ExportManifest]
  ): DecodedInput = {
    val schema = kind.schema
    val wide = Schemas.withInternal(schema)
    val n = schema.fields.length
    val rdd = lines.select("value").rdd.mapPartitions { it =>
      it.map { r =>
        val line = r.getString(0)
        kind.decode(line) match {
          case Right(json) => Row.fromSeq(JsonRows.toRow(schema, json).toSeq ++ Seq(null, null))
          case Left(reason) => Row.fromSeq(Seq.fill(n)(null) ++ Seq(reason.take(300), null))
        }
      }
    }
    val all = spark.createDataFrame(rdd, wide).persist(StorageLevel.MEMORY_AND_DISK)
    val rejects = all.filter(col(JsonRows.ErrCol).isNotNull)
    val rejected = rejects.count()
    val examples =
      rejects.select(JsonRows.ErrCol).limit(Examples).collect().toVector.map(_.getString(0))
    val frame = all
      .filter(col(JsonRows.ErrCol).isNull)
      .drop(JsonRows.ErrCol, JsonRows.WindowCol)
      .persist(StorageLevel.MEMORY_AND_DISK)
    val valid = frame.count()
    all.unpersist(blocking = false)
    DecodedInput(kind, uri, frame, valid + rejected, rejected, examples, manifest)
  }

  private def verifyPartCounts(
      lines: DataFrame,
      manifest: ExportManifest,
      family: ExportFamily,
      dir: String
  ): Unit = {
    val perFile = lines
      .groupBy("_file")
      .count()
      .collect()
      .map { r =>
        val name = r.getString(0).split('/').last
        name -> r.getLong(1)
      }
      .toMap
    manifest.partitionRecordCounts.zipWithIndex.foreach { (expected, i) =>
      val name = SparkExport.partFileName(i, manifest.compression)
      val actual = perFile.getOrElse(name, 0L)
      if (actual != expected)
        throw new IllegalStateException(
          s"record count mismatch for ${family.wire} $name at $dir: manifest says $expected, read $actual"
        )
    }
  }

  /** The dataset snapshot a manifest vouches for. */
  def snapshotOf(in: DecodedInput): Option[SnapshotRef] = in.manifest.map(_.snapshot)

  private def fileSystem(spark: SparkSession, path: String): FileSystem =
    new Path(path).getFileSystem(spark.sparkContext.hadoopConfiguration)

  private def readText(fs: FileSystem, path: String): String = {
    val in = fs.open(new Path(path))
    try scala.io.Source.fromInputStream(in, "UTF-8").mkString
    finally in.close()
  }
}
