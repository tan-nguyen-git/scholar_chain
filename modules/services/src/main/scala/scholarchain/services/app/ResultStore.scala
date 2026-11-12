package scholarchain.services.app

import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.core.ports.*
import scholarchain.core.validation.Validation
import scholarchain.rag.runtime.{AuditStage, RuntimeConfig, RuntimeProvenance}

/**
 * The persisted results of a query that are not in the job record: the answer object the job's
 * result pointer names (`query-answer/v1/<queryId>.json`, the canonical compact JSON of the
 * `AnswerResponse`, so its content hash is the audit's answer hash), and, for an identity
 * abstention, the candidates for a human (`query-resolutions/v1/<queryId>.json`). Both are written
 * put-if-absent to the configured audit bucket through the object-store port, and read back with
 * their content checked.
 *
 * The object metadata provenance is RUN LEVEL (the query and the graph-run sources, the same size
 * rule as the audit record's, human decision 13 of Phase 9), so it fits the object store's metadata
 * cap; the answer's full provenance is in its body.
 */
final class ResultStore(objects: ObjectStorePort, runtime: RuntimeConfig) {
  import ResultStore.*

  def answerRef(queryId: String): ObjectRef = ObjectRef(runtime.auditBucket, answerKey(queryId))
  def resolutionsRef(queryId: String): ObjectRef =
    ObjectRef(runtime.auditBucket, resolutionsKey(queryId))
  def auditRef(queryId: String): ObjectRef =
    ObjectRef(runtime.auditBucket, AuditStage.objectKey(queryId))

  private def provenance(queryId: String): Either[String, Provenance] =
    RuntimeProvenance.runtime(
      runtime,
      queryId,
      runtime.graphSources,
      Transformation,
      TransformationVersion
    )

  private def put(ref: ObjectRef, json: String, queryId: String): Either[String, ObjectPointer] =
    for {
      prov <- provenance(queryId)
      content <- ObjectContent.utf8(json)
      request <- Validation
        .validate(ObjectPutRequest(ref, content, "application/json", prov, ifAbsentOnly = true))
        .left
        .map(_.message)
      written <- objects.put(request).left.map(_.render)
      _ <-
        if (written.outcome == IdempotencyOutcome.Conflict)
          Left("another object holds this query's result key")
        else Right(())
    } yield ref.pointer(content.contentHash)

  /** Writes the answer object; the pointer's hash is the answer hash. */
  def putAnswer(answer: AnswerResponse): Either[String, ObjectPointer] =
    for {
      json <- Json.encode(answer).left.map(_.message)
      pointer <- put(answerRef(answer.queryId), json, answer.queryId)
      hash <- QueryAudit.answerHashOf(answer).left.map(_.message)
      _ <-
        if (pointer.contentHash == hash) Right(())
        else Left("the stored answer's hash differs from the answer hash")
    } yield pointer

  def putResolutions(queryId: String, rs: Vector[ResearcherResolution]): Either[String, Unit] =
    Json
      .encode(rs)
      .left
      .map(_.message)
      .flatMap(j => put(resolutionsRef(queryId), j, queryId))
      .map(_ => ())

  private def load(ref: ObjectRef): Either[StorageError, Option[StoredObject]] =
    objects.get(ref, None) match {
      case Left(e) if e.kind == StorageErrorKind.NotFound => Right(None)
      case Left(e) => Left(e)
      case Right(o) => Right(Some(o))
    }

  /** The answer a pointer names, checked against the pointer's and the job's answer hash. */
  def loadAnswer(pointer: ObjectPointer, answerHash: String): Either[LoadFailure, AnswerResponse] =
    load(ObjectRef(pointer.bucket, pointer.objectKey)).left.map(LoadFailure.Store(_)).flatMap {
      case None => Left(LoadFailure.Missing)
      case Some(o)
          if o.content.contentHash != pointer.contentHash || pointer.contentHash != answerHash =>
        Left(LoadFailure.Corrupt)
      case Some(o) => Json.decode[AnswerResponse](o.content.utf8).left.map(_ => LoadFailure.Corrupt)
    }

  def loadResolutions(queryId: String): Either[LoadFailure, Vector[ResearcherResolution]] =
    load(resolutionsRef(queryId)).left.map(LoadFailure.Store(_)).flatMap {
      case None => Left(LoadFailure.Missing)
      case Some(o) =>
        Json.decode[Vector[ResearcherResolution]](o.content.utf8).left.map(_ => LoadFailure.Corrupt)
    }

  /** The persisted audit record of a query; None when it was never written. */
  def loadAudit(queryId: String): Either[LoadFailure, Option[QueryAudit]] =
    load(auditRef(queryId)).left.map(LoadFailure.Store(_)).flatMap {
      case None => Right(None)
      case Some(o) =>
        Json.decode[QueryAudit](o.content.utf8) match {
          case Right(a) if a.queryId == queryId => Right(Some(a))
          case _ => Left(LoadFailure.Corrupt)
        }
    }
}

/** Why a stored result could not be returned. */
enum LoadFailure {
  case Missing
  case Corrupt
  case Store(error: StorageError)
}

object ResultStore {
  val AnswerPrefix = "query-answer/v1"
  val ResolutionsPrefix = "query-resolutions/v1"
  val Transformation = "services.record-result"
  val TransformationVersion = "services-v1"

  def answerKey(queryId: String): String = s"$AnswerPrefix/$queryId.json"
  def resolutionsKey(queryId: String): String = s"$ResolutionsPrefix/$queryId.json"
}
