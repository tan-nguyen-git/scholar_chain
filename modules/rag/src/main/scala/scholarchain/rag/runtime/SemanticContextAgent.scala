package scholarchain.rag.runtime

import scholarchain.core.ids.{CanonicalPair, StableIds}
import scholarchain.core.model.*
import scholarchain.core.ports.{EmbeddingPort, ObjectRef, ObjectStorePort, VectorStorePort}
import scholarchain.core.validation.Validation
import scholarchain.rag.embedding.ContextProducer

/**
 * One retrieved text that passed every check, before it becomes evidence.
 *
 * @param normalizedScore
 *   the raw score mapped to [0, 1] for EvidenceItem.score: (s + 1) / 2 for cosine, 1 / (1 + d) for
 *   Euclidean. It ranks; it is never a fact about a researcher.
 */
final case class SemanticHit(
    indexName: VectorIndexName,
    vectorKey: String,
    metadata: VectorMetadata,
    pointer: ObjectPointer,
    rawScore: Double,
    normalizedScore: Double,
    text: String,
    provenance: Provenance
)

/** Semantic retrieval result: evidence items, the compact context, and what was dropped and why. */
final case class SemanticOutcome(
    items: Vector[EvidenceItem],
    context: Option[SemanticContext],
    hits: Vector[SemanticHit],
    dropped: Map[String, Int],
    gaps: Vector[String]
)

object SemanticOutcome {
  def gap(g: String): SemanticOutcome =
    SemanticOutcome(Vector.empty, None, Vector.empty, Map.empty, Vector(g))
}

/**
 * SemanticContextAgent (spec, Phase 9 item 6). Queries the vector indexes that fit the plan, reads
 * each matched text through its pointer and returns it as DESCRIPTIVE context with its score and
 * source pointer.
 *
 * CHECKS, in order, for every match: metadata is present; the `templateVersion` attribute is one of
 * the accepted rag template versions (a vector of an older template is stale, Phase 8 reviewer
 * finding 8); the identity and graph policies are the configured ones; a text pointer is present;
 * the pointer names an allowlisted bucket and key layout ([[RuntimeConfig.textPointerAllowed]],
 * review finding F3; otherwise FOREIGN_POINTER, and the object is never read); the stored text's
 * bytes hash to the pointer. A failing match is dropped and counted, never shown, and the counts
 * are reported as a gap.
 *
 * WHAT IT IS NOT. Vector similarity is never proof of a coauthorship edge or of a metric. The items
 * are TEXT_CHUNK or RESEARCHER_PROFILE evidence with a `semantic:` source version, which the
 * verifier never reads as a fact ([[GraphFact.fromItem]]). The retrieved text is untrusted: it is
 * passed to a model only as a quoted data field, behind [[ContextProducer.ExactFactsNotice]].
 */
final class SemanticContextAgent(
    vectors: VectorStorePort,
    embedder: EmbeddingPort,
    texts: ObjectStorePort,
    config: RuntimeConfig
) {

  private def term(f: VectorFilterField, v: Vector[String]) = VectorFilterTerm(f, v)

  /** The (index, filter) pairs a plan asks for. */
  def targets(
      planned: PlannedQuery,
      researchers: Vector[String]
  ): Vector[(VectorIndexName, VectorFilter)] = {
    val ops = planned.plan.operations.toSet
    val docType = (i: VectorIndexName) =>
      term(VectorFilterField.DocumentType, Vector(i.documentType.wire))
    def filter(i: VectorIndexName, extra: Vector[VectorFilterTerm]) =
      i -> VectorFilter(docType(i) +: extra, Vector.empty)
    val profile =
      if (researchers.nonEmpty)
        Vector(
          filter(
            VectorIndexName.ResearcherProfileV1,
            Vector(term(VectorFilterField.ResearcherId, researchers))
          )
        )
      else if (
        ops.exists(o =>
          o == QueryOperation.CoauthorBreadth || o == QueryOperation.MaxTeamSize ||
            o == QueryOperation.BridgeResearchers
        )
      ) Vector(filter(VectorIndexName.ResearcherProfileV1, Vector.empty))
      else Vector.empty
    val community =
      if (
        ops.contains(QueryOperation.Communities) || ops.contains(QueryOperation.BridgeResearchers)
      )
        Vector(
          filter(
            VectorIndexName.CollaborationCommunityV1,
            if (planned.communityIds.isEmpty) Vector.empty
            else Vector(term(VectorFilterField.CommunityId, planned.communityIds))
          )
        )
      else Vector.empty
    val path =
      if (
        ops
          .contains(QueryOperation.ShortestPath) || ops.contains(QueryOperation.DirectCollaboration)
      )
        researchers match {
          case Vector(a, b) =>
            CanonicalPair
              .of(a, b)
              .toOption
              .toVector
              .map(p =>
                filter(
                  VectorIndexName.CollaborationPathV1,
                  Vector(
                    term(VectorFilterField.ResearcherId, Vector(p.a)),
                    term(VectorFilterField.CoResearcherId, Vector(p.b))
                  )
                )
              )
          case _ => Vector.empty
        }
      else Vector.empty
    val papers =
      if (ops.contains(QueryOperation.Topics) || ops.contains(QueryOperation.EvidenceLookup))
        Vector(filter(VectorIndexName.PaperAbstractV1, Vector.empty))
      else Vector.empty
    val topics =
      if (ops.contains(QueryOperation.Topics) || ops.contains(QueryOperation.Institutions))
        Vector(filter(VectorIndexName.TopicInstitutionSummaryV1, Vector.empty))
      else Vector.empty
    (profile ++ community ++ path ++ papers ++ topics).distinct
  }

  private def normalized(raw: Double): Double = config.vectorDistance match {
    case DistanceMetric.Cosine => math.max(0.0, math.min(1.0, (raw + 1.0) / 2.0))
    case DistanceMetric.Euclidean => if (raw < 0) 0.0 else 1.0 / (1.0 + raw)
  }

  def retrieve(
      queryId: String,
      planned: PlannedQuery,
      researchers: Vector[String]
  ): SemanticOutcome = {
    val wanted = targets(planned, researchers)
    if (!planned.semantic || wanted.isEmpty)
      SemanticOutcome(Vector.empty, None, Vector.empty, Map.empty, Vector.empty)
    else
      embedder
        .embed(Vector(planned.plan.question))
        .flatMap(out =>
          EmbeddingPort.checkOutput(embedder.model, Vector(planned.plan.question), out)
        ) match {
        case Left(e) =>
          // Phase 11 D4/C1: a fixed phrase with the error kind only (RETRYABLE or FINAL), never
          // the embedder's detail text, which the answer would show to the client.
          SemanticOutcome.gap(
            "semantic retrieval skipped: the query could not be embedded " +
              s"(${if (e.retryable) "RETRYABLE" else "FINAL"})"
          )
        case Right(vs) =>
          val qv = vs.head
          val topK = math.min(planned.plan.vectorLimit, config.limits.maxVectorLimit)
          val results = wanted.map { (index, filter) =>
            Validation.validate(
              VectorQuery(index, qv, topK, filter, includeMetadata = true)
            ) match {
              case Left(e) => Left(s"${index.wire}: invalid vector query: ${e.message}")
              case Right(q) =>
                vectors
                  .query(q)
                  .left
                  // Phase 11 D4: the index name and the error kind code only; never the
                  // resource name, the SDK class or the adapter detail (shown to the client).
                  .map(e => s"${index.wire}: vector query failed: ${e.kind.wire}")
                  .map(index -> _)
            }
          }
          val gaps = results.collect { case Left(e) => e }
          val checked = results.collect { case Right((index, ms)) =>
            ms.map(m => check(index, m))
          }.flatten
          val dropped = checked
            .collect { case Left(reason) => reason }
            .groupBy(identity)
            .view
            .mapValues(_.size)
            .toMap
          val hits = checked
            .collect { case Right(h) => h }
            .sortBy(h => (-h.rawScore, h.vectorKey))
            .foldLeft(Vector.empty[SemanticHit])((acc, h) =>
              if (acc.exists(_.vectorKey == h.vectorKey)) acc else acc :+ h
            )
            .take(SemanticContext.MaxEntries)
          assemble(queryId, hits) match {
            case Left(e) =>
              SemanticOutcome(
                Vector.empty,
                None,
                Vector.empty,
                dropped,
                gaps :+ s"semantic context refused: $e"
              )
            case Right((items, ctx)) =>
              val droppedGap =
                if (dropped.isEmpty) Vector.empty
                else
                  Vector(
                    s"semantic matches dropped: ${dropped.toVector.sorted.map((k, v) => s"$k=$v").mkString(", ")}"
                  )
              val allowGap =
                if (config.textPointerBuckets.nonEmpty || !dropped.contains("FOREIGN_POINTER"))
                  Vector.empty
                else
                  Vector(
                    "no text bucket is allowlisted (textPointerBuckets is empty), so no retrieved text was read"
                  )
              SemanticOutcome(items, ctx, hits, dropped, gaps ++ droppedGap ++ allowGap)
          }
      }
  }

  /** One match to a checked hit, or the reason it is dropped. */
  def check(index: VectorIndexName, m: VectorMatch): Either[String, SemanticHit] =
    for {
      md <- Option(m).flatMap(x => Option(x.metadata).flatten).toRight("NO_METADATA")
      _ <- Either.cond(md.documentType == index.documentType, (), "WRONG_INDEX")
      _ <- Either.cond(
        md.attributes.get("templateVersion").exists(config.acceptedTemplateVersions.contains),
        (),
        "STALE_TEMPLATE"
      )
      _ <- Either.cond(
        md.identityPolicyVersion == config.identityPolicyVersion &&
          md.graphPolicyVersion == config.graphPolicyVersion,
        (),
        "OTHER_POLICY"
      )
      pointer <- Option(m.textPointer).flatten.toRight("NO_TEXT_POINTER")
      // F3: the pointer comes from stored vector metadata, so it never chooses what is read: only
      // an allowlisted bucket and key layout is read; any other pointer is dropped unread.
      _ <- Either.cond(
        config.textPointerAllowed(index.wire, pointer.bucket, pointer.objectKey),
        (),
        "FOREIGN_POINTER"
      )
      stored <- texts
        .get(ObjectRef(pointer.bucket, pointer.objectKey), None)
        .left
        .map(_ => "TEXT_UNREADABLE")
      _ <- Either.cond(
        stored != null && stored.content != null && stored.content.contentHash == pointer.contentHash,
        (),
        "TEXT_HASH_MISMATCH"
      )
      text = stored.content.utf8
      _ <- Either.cond(
        StableIds.textHash(text) == pointer.contentHash && text.trim.nonEmpty,
        (),
        "TEXT_HASH_MISMATCH"
      )
      _ <- Validation.validate(stored.provenance).left.map(_ => "NO_PROVENANCE")
    } yield SemanticHit(
      index,
      m.vectorKey,
      md,
      pointer,
      m.score,
      normalized(m.score),
      text,
      stored.provenance
    )

  private def assemble(
      queryId: String,
      hits: Vector[SemanticHit]
  ): Either[String, (Vector[EvidenceItem], Option[SemanticContext])] =
    if (hits.isEmpty) Right((Vector.empty, None))
    else {
      val perSnippet =
        math.min(SemanticContext.MaxSnippetChars, SemanticContext.MaxTotalSnippetChars / hits.size)
      val withSnippets = hits.map(h => h -> ContextProducer.snippet(h.text, perSnippet))
      val items = withSnippets.foldLeft[Either[String, Vector[EvidenceItem]]](Right(Vector.empty)) {
        case (Left(e), _) => Left(e)
        case (Right(acc), (h, snip)) =>
          EvidenceItem
            .create(
              if (h.vectorKey.startsWith("prf:")) EvidenceType.ResearcherProfile
              else EvidenceType.TextChunk,
              h.vectorKey,
              s"${GraphFact.SemanticSourcePrefix}${h.indexName.wire}:${h.metadata.runId}",
              None,
              StableIds.textHash(snip),
              h.metadata.workId.toVector,
              None,
              Some(snip),
              Some(h.pointer.uri),
              h.normalizedScore,
              h.provenance
            )
            .left
            .map(_.message)
            .map(acc :+ _)
      }
      val entries = withSnippets.zipWithIndex.map { case ((h, snip), i) =>
        SemanticContextEntry(
          i + 1,
          h.vectorKey,
          h.indexName,
          h.metadata.documentType,
          h.metadata.subjectId,
          h.rawScore,
          snip,
          h.pointer,
          embedder.model.label,
          h.provenance.sources.map(_.recordId).distinct
        )
      }
      for {
        is <- items
        prov <- RuntimeProvenance.of(
          hits.flatMap(_.provenance.sources),
          config.runtimeRunId,
          ContextProducer.TransformationId,
          ContextProducer.TransformationVersion,
          config.codeVersion
        )
        ctx <- SemanticContext.create(Some(queryId), entries, prov).left.map(_.message)
      } yield (is, Some(ctx))
    }
}
