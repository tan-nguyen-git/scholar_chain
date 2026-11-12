package scholarchain.services.app

import scholarchain.core.ids.IdKind
import scholarchain.core.model.{EvidenceBundle, EvidenceIndex, EvidenceItem}
import scholarchain.core.ports.{EvidenceBundleStore, EvidenceIndexStore, StorageError}
import scholarchain.services.ServiceSettings
import scholarchain.services.api.{ApiError, ApiErrorCode, EvidenceResponse, SourceUri}

/**
 * The Evidence API (human decision 4): an evidence ID is resolved through the evidence index to the
 * persisted bundles that hold it, and the item is returned FROM A PERSISTED BUNDLE, after the entry
 * is checked against that bundle (`EvidenceIndex.againstBundle`). An entry whose bundle is absent
 * is missing evidence and is skipped, never reconstructed. At most `maxBundlesPerEvidence` bundles
 * are read; the index read itself is bounded by the same number plus one.
 */
final class EvidenceService(
    index: EvidenceIndexStore,
    bundles: EvidenceBundleStore,
    settings: ServiceSettings
) {

  def lookup(evidenceId: String): Either[ApiError, EvidenceResponse] =
    if (!IdKind.Evidence.isValid(evidenceId))
      Left(ApiError(ApiErrorCode.InvalidId, "the evidence ID is not well formed"))
    else
      index
        .bundlesOf(evidenceId, settings.maxBundlesPerEvidence + 1)
        .left
        .map(QueryService.storeError)
        .flatMap { listed =>
          val entries = listed.filter(_.evidenceId == evidenceId)
          val truncated = entries.size > settings.maxBundlesPerEvidence
          val considered = entries.take(settings.maxBundlesPerEvidence)
          var storeFailure: Option[StorageError] = None
          val found = considered.iterator
            .map(e => e -> bundles.byBundleId(e.bundleId))
            .collectFirst(Function.unlift {
              case (entry, Right(Some(bundle))) => itemOf(entry, bundle).map(i => (bundle, i))
              case (_, Right(None)) => None
              case (_, Left(err)) =>
                storeFailure = storeFailure.orElse(Some(err))
                None
            })
          found match {
            case Some((bundle, item)) => Right(view(item, bundle, considered.size, truncated))
            case None =>
              storeFailure match {
                case Some(err) => Left(QueryService.storeError(err))
                case None =>
                  Left(
                    ApiError(
                      ApiErrorCode.EvidenceNotFound,
                      "no persisted bundle holds this evidence ID"
                    )
                  )
              }
          }
        }

  private def itemOf(entry: EvidenceIndex, bundle: EvidenceBundle): Option[EvidenceItem] =
    if (EvidenceIndex.againstBundle(entry, bundle).nonEmpty) None
    else bundle.items.find(_.evidenceId == entry.evidenceId)

  private def view(
      item: EvidenceItem,
      bundle: EvidenceBundle,
      held: Int,
      truncated: Boolean
  ): EvidenceResponse = {
    val text = item.text.filter(_.length <= settings.maxEvidenceTextChars)
    EvidenceResponse(
      item.evidenceId,
      item.evidenceType.wire,
      item.anchorId,
      item.sourceVersion,
      item.ordinal,
      item.contentHash,
      item.score,
      EvidenceService.ScoreMeaning,
      item.workIds,
      item.graphPath,
      item.textUri,
      item.provenance.sources.flatMap(SourceUri.of),
      text,
      item.text.isDefined && text.isEmpty,
      item.provenance.sources,
      item.provenance,
      bundle.bundleId,
      bundle.queryId,
      held,
      truncated
    )
  }
}

object EvidenceService {
  val ScoreMeaning = "normalized retrieval relevance in [0, 1] of the item within its bundle"
}
