package scholarchain.storage.embedding

import scholarchain.core.model.{
  DeadLetterReason,
  EmbeddingContent,
  IdempotencyOutcome,
  ObjectPointer,
  Provenance
}
import scholarchain.core.ports.{
  ObjectContent,
  ObjectPutRequest,
  ObjectRef,
  ObjectStorePort,
  ObjectWriteResult,
  StorageError,
  StorageErrorKind,
  StorageResult
}

/** What [[EmbeddingTextStore.put]] did with one text. */
enum TextPut {

  /** The text is at its pointer: INSERTED when written now, UNCHANGED when already there. */
  case Stored(result: ObjectWriteResult)

  /** The text was not stored; the reason is a dead-letter reason, never a silent drop. */
  case Refused(reason: DeadLetterReason, detail: String)
}

/** What [[EmbeddingTextStore.read]] found at a pointer. */
enum TextRead {
  case Found(text: String)
  case Missing
  case HashMismatch(actual: String)
}

/**
 * The authoritative text of every embedded document, in ORDINARY object storage, at
 * content-addressed keys. Vector metadata carries only the pointer
 * ([[scholarchain.core.model.VectorRecord.textPointer]]); this store is where the pointer leads.
 *
 * THE POINTER ALWAYS RESOLVES, AND ITS HASH MATCHES. [[put]] refuses a text whose hash is not the
 * pointer's content hash, so a pointer is never written for text that does not match it, and
 * [[read]] re-checks the hash of what the object store returns, so a vector result is never
 * followed to text that silently changed.
 *
 * UNCHANGED TEXT IS SKIPPED. The write is `ifAbsentOnly`: a key that already holds the same bytes
 * is UNCHANGED and is not rewritten; a key that holds other bytes is a
 * [[DeadLetterReason.KeyConflict]] and is not overwritten. No delete exists on the port, so none is
 * used here.
 */
final class EmbeddingTextStore(objects: ObjectStorePort) {

  /** Stores `text` at `pointer`, with the provenance of the run that produced the text. */
  def put(
      text: String,
      pointer: ObjectPointer,
      provenance: Provenance
  ): StorageResult[TextPut] =
    if (pointer == null)
      Left(StorageError.invalidRequest("embedding-text", "the pointer is missing"))
    else
      EmbeddingContent.refusal(text, pointer) match {
        case Some(reason) =>
          Right(TextPut.Refused(reason, s"the text was refused: ${reason.wire}"))
        case None =>
          ObjectContent.utf8(text) match {
            case Left(why) => Left(StorageError.invalidRequest("embedding-text", why))
            case Right(content) =>
              objects
                .put(
                  ObjectPutRequest(
                    ObjectRef(pointer.bucket, pointer.objectKey),
                    content,
                    "text/plain",
                    provenance,
                    ifAbsentOnly = true
                  )
                )
                .map { written =>
                  if (written.outcome == IdempotencyOutcome.Conflict)
                    TextPut.Refused(
                      DeadLetterReason.KeyConflict,
                      "the object key already holds different text"
                    )
                  else TextPut.Stored(written)
                }
                .left
                .flatMap {
                  // The adapter cannot compare an object it did not write (no content-hash
                  // metadata): the key holds something that is not this text. Refuse; never replace.
                  case e if e.kind == StorageErrorKind.InvalidRequest =>
                    Right(
                      TextPut.Refused(
                        DeadLetterReason.KeyConflict,
                        "the object key holds an object that cannot be verified as this text"
                      )
                    )
                  case e => Left(e)
                }
          }
      }

  /**
   * Reads the text at `pointer` and checks that it hashes to the pointer's content hash. A missing
   * object is `Missing`, not an error, so that a caller can dead-letter it; every other store
   * failure is returned as the error it is.
   */
  def read(pointer: ObjectPointer): StorageResult[TextRead] =
    if (pointer == null)
      Left(StorageError.invalidRequest("embedding-text", "the pointer is missing"))
    else
      objects.get(ObjectRef(pointer.bucket, pointer.objectKey), None) match {
        case Left(e) if e.kind == StorageErrorKind.NotFound => Right(TextRead.Missing)
        // The adapter refuses an object whose bytes do not match the hash it recorded, or that it
        // did not write: either way the text at the pointer cannot be trusted.
        case Left(e) if e.kind == StorageErrorKind.InvalidRequest =>
          Right(TextRead.HashMismatch("unverifiable"))
        case Left(e) => Left(e)
        case Right(stored) =>
          if (stored.content.contentHash != pointer.contentHash)
            Right(TextRead.HashMismatch(stored.content.contentHash))
          else Right(TextRead.Found(stored.content.utf8))
      }

  /** True when the pointer leads to an object whose hash matches. */
  def resolves(pointer: ObjectPointer): StorageResult[Boolean] =
    read(pointer).map {
      case TextRead.Found(_) => true
      case _ => false
    }
}
