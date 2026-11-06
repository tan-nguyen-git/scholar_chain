package scholarchain.core.model

import scholarchain.core.ids.{IdKind, StableIds}
import scholarchain.core.json.{Codecs, Utf8Order}
import scholarchain.core.json.Codecs.given
import scholarchain.core.validation.{ErrorCode, Validated, Validation, Validator}
import scholarchain.core.validation.Rules.*
import upickle.default.{ReadWriter, macroRW}
import upickle.implicits.allowUnknownKeys

/**
 * One source record that a value was derived from.
 *
 * @param source
 *   origin family of the record
 * @param datasetId
 *   dataset identifier as named in `datasets/dataset-manifest.yaml`, for example `dblp`
 * @param datasetVersion
 *   dataset snapshot or release identifier, for example a snapshot date
 * @param recordId
 *   the record's identifier inside that dataset version, for example a DBLP key
 */
@allowUnknownKeys(false)
final case class SourceRef(
    source: SourceType,
    datasetId: String,
    datasetVersion: String,
    recordId: String
)

object SourceRef {
  given Validator[SourceRef] = Validator.instance { r =>
    present(r.source, "source") ++
      matches(r.datasetId, DatasetId, "dataset identifier", "datasetId") ++
      nonBlank(r.datasetVersion, "datasetVersion") ++
      nonBlank(r.recordId, "recordId")
  }
  given ReadWriter[SourceRef] = Codecs.validated(macroRW[SourceRef])
  val ordering: Ordering[SourceRef] =
    Ordering.by[SourceRef, (String, String, String, String)](r =>
      (r.source.wire, r.datasetId, r.datasetVersion, r.recordId)
    )(using
      Ordering.Tuple4(using
        Utf8Order.ordering,
        Utf8Order.ordering,
        Utf8Order.ordering,
        Utf8Order.ordering
      )
    )
}

/**
 * Provenance carried by every shared record: which source records (dataset, version, record), which
 * pipeline run, and which transformation (and its version) produced the value.
 *
 * @param sources
 *   at least one source record; distinct
 * @param pipelineRunId
 *   the producing run, `run-<uuid v4>`; its [[RunManifest]] holds code, config and input snapshots
 * @param transformationId
 *   the producing step, for example `hadoop.normalize-dblp`
 * @param transformationVersion
 *   version label of that step's logic
 * @param codeVersion
 *   optional source revision of the producing code, for example a git SHA
 */
@allowUnknownKeys(false)
final case class Provenance(
    schemaVersion: Int,
    sources: Vector[SourceRef],
    pipelineRunId: String,
    transformationId: String,
    transformationVersion: String,
    codeVersion: Option[String]
)

object Provenance {
  val family: SchemaFamily = SchemaFamily.ProvenanceV

  given Validator[Provenance] = Validator.instance { p =>
    schemaVersion(p.schemaVersion, family) ++
      nonEmpty(p.sources, "sources") ++
      distinct(p.sources, "sources") ++
      eachNested(p.sources, "sources") ++
      id(p.pipelineRunId, IdKind.Run, "pipelineRunId") ++
      matches(
        p.transformationId,
        TransformationId,
        "transformation identifier",
        "transformationId"
      ) ++
      versionLabel(p.transformationVersion, "transformationVersion") ++
      optNonBlank(p.codeVersion, "codeVersion")
  }
  given ReadWriter[Provenance] = Codecs.validated(macroRW[Provenance])

  /** Builds a current-version Provenance and validates it. */
  def create(
      sources: Vector[SourceRef],
      pipelineRunId: String,
      transformationId: String,
      transformationVersion: String,
      codeVersion: Option[String]
  ): Validated[Provenance] =
    Validation.validate(
      Provenance(
        family.current,
        sources,
        pipelineRunId,
        transformationId,
        transformationVersion,
        codeVersion
      )
    )
}

/** A dataset snapshot that a run consumed. */
@allowUnknownKeys(false)
final case class SnapshotRef(source: SourceType, datasetId: String, datasetVersion: String) {

  /** `snap:<hex>`, the DatasetSnapshot graph node ID of this snapshot. */
  def snapshotId: String = StableIds.unsafe(StableIds.snapshotId(datasetId, datasetVersion))
}

object SnapshotRef {
  given Validator[SnapshotRef] = Validator.instance { r =>
    present(r.source, "source") ++
      matches(r.datasetId, DatasetId, "dataset identifier", "datasetId") ++
      nonBlank(r.datasetVersion, "datasetVersion")
  }
  given ReadWriter[SnapshotRef] = Codecs.validated(macroRW[SnapshotRef])
}

/**
 * Immutable manifest of one pipeline run. The run ID makes each execution unique; the
 * reproducibility key makes executions comparable: two runs with the same key were GIVEN the same
 * `codeVersion` label and configuration digest over the same dataset snapshots and transformations.
 *
 * That is a statement about the key's inputs, not about the code or the outputs. `codeVersion` is a
 * caller-supplied string validated as non-blank only, so two runs of different code can share a key
 * when the same label was passed for both, and one code can produce two keys under two labels. A
 * commit SHA of a clean tree, or a content digest of the built artifact, is what makes the key
 * meaningful; equal keys never by themselves promise equal results.
 *
 * RunManifest is the root that Provenance points to (via `pipelineRunId`), so it carries no
 * Provenance itself.
 *
 * reproducibilityKey = `sha256:` + H("scholarchain/run-manifest/v1", codeVersion, configDigest,
 * list(for each snapshot sorted by (source, datasetId, datasetVersion): source.wire ++ datasetId
 * ++ datasetVersion as 3 fields), list(sorted distinct transformationIds)). Parent run IDs and the
 * run ID are excluded because they are random.
 */
@allowUnknownKeys(false)
final case class RunManifest(
    schemaVersion: Int,
    runId: String,
    codeVersion: String,
    configDigest: String,
    inputSnapshots: Vector[SnapshotRef],
    transformationIds: Vector[String],
    parentRunIds: Vector[String],
    reproducibilityKey: String
)

object RunManifest {
  val family: SchemaFamily = SchemaFamily.RunManifestV

  def computeReproducibilityKey(
      codeVersion: String,
      configDigest: String,
      inputSnapshots: Seq[SnapshotRef],
      transformationIds: Seq[String]
  ): String = {
    val snaps = inputSnapshots.distinct
      .map(s => (s.source.wire, s.datasetId, s.datasetVersion))
      .sorted(using Utf8Order.tuple3)
    val tx = transformationIds.distinct.sorted(using Utf8Order.ordering)
    val fields = Seq(codeVersion, configDigest, snaps.size.toString) ++
      snaps.flatMap((a, b, c) => Seq(a, b, c)) ++ (tx.size.toString +: tx)
    "sha256:" + StableIds.hashFields(StableIds.Tags.RunManifest, fields*)
  }

  given Validator[RunManifest] = Validator.instance { m =>
    val base = schemaVersion(m.schemaVersion, family) ++
      id(m.runId, IdKind.Run, "runId") ++
      nonBlank(m.codeVersion, "codeVersion") ++
      id(m.configDigest, IdKind.ContentHash, "configDigest") ++
      nonEmpty(m.inputSnapshots, "inputSnapshots") ++
      distinct(m.inputSnapshots, "inputSnapshots") ++
      eachNested(m.inputSnapshots, "inputSnapshots") ++
      nonEmpty(m.transformationIds, "transformationIds") ++
      distinct(m.transformationIds, "transformationIds") ++
      Option(m.transformationIds).toVector.flatten.zipWithIndex.flatMap((t, i) =>
        matches(t, TransformationId, "transformation identifier", s"transformationIds[$i]")
      ) ++
      ids(m.parentRunIds, IdKind.Run, "parentRunIds") ++
      distinct(m.parentRunIds, "parentRunIds") ++
      check(
        m.parentRunIds == null || !m.parentRunIds.contains(m.runId),
        "parentRunIds",
        ErrorCode.Invariant,
        "a run cannot be its own parent"
      ) ++
      id(m.reproducibilityKey, IdKind.ContentHash, "reproducibilityKey")
    if (base.nonEmpty) base
    else {
      val expected = computeReproducibilityKey(
        m.codeVersion,
        m.configDigest,
        m.inputSnapshots,
        m.transformationIds
      )
      check(
        expected == m.reproducibilityKey,
        "reproducibilityKey",
        ErrorCode.IdMismatch,
        s"expected $expected"
      )
    }
  }
  given ReadWriter[RunManifest] = Codecs.validated(macroRW[RunManifest])

  /** Builds a manifest with its reproducibility key and validates it. */
  def create(
      runId: String,
      codeVersion: String,
      configDigest: String,
      inputSnapshots: Vector[SnapshotRef],
      transformationIds: Vector[String],
      parentRunIds: Vector[String]
  ): Validated[RunManifest] = {
    val key =
      try computeReproducibilityKey(codeVersion, configDigest, inputSnapshots, transformationIds)
      catch { case _: NullPointerException => "" }
    Validation.validate(
      RunManifest(
        family.current,
        runId,
        codeVersion,
        configDigest,
        inputSnapshots,
        transformationIds,
        parentRunIds,
        key
      )
    )
  }
}
