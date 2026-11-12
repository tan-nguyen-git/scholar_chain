package scholarchain.rag.runtime

import scholarchain.core.ids.StableIds
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.core.ports.{
  EvidenceIndexStore,
  ObjectContent,
  ObjectPutRequest,
  ObjectRef,
  ObjectVersion,
  WriteCondition
}
import scholarchain.core.validation.Validation

/**
 * What the audit stage wrote. A missing audit or session port is not an error (`None`), but a query
 * whose audit object was not written is never [[AuditWrite.complete]]; a refused or failed write is
 * an error, and is listed in `errors`, so the caller can tell a persisted query from one that was
 * not. A bundle that was not persisted is an error too (see [[AuditStage.auditSources]]).
 *
 * @param metadataProvenance
 *   the run-level provenance given to the object store with the audit record (object metadata,
 *   [[AuditStage.metadataProvenance]]); `None` when no audit object store is configured or it could
 *   not be built. The record's own, full provenance is in its body.
 * @param auditPersisted
 *   true only when the audit object was actually written: the configured audit store accepted the
 *   put and reported it INSERTED or UNCHANGED (review finding LOW-4). False when no audit store is
 *   configured, when the put was refused or failed, and when another record holds the key.
 * @param indexEntries
 *   evidence index entries the configured index store holds for this query's bundle after the write
 *   (inserted, unchanged, or an equal pointer already stored); 0 when nothing was indexed
 * @param indexPersisted
 *   true only when an evidence index store is configured, the bundle was persisted, and the store
 *   holds an entry for EVERY item of the bundle ([[AuditStage.persistIndex]]). A failed or
 *   conflicting entry write is also listed in `errors`, so it leaves the audit incomplete. An index
 *   store that is NOT CONFIGURED is not an error (the index is rebuildable from the bundles,
 *   [[EvidenceIndex]]): `indexPersisted` is false and [[complete]] is unaffected, so a caller that
 *   needs evidence lookup by ID must check this flag itself.
 */
final case class AuditWrite(
    auditObject: Option[ObjectVersion],
    auditOutcome: Option[IdempotencyOutcome],
    bundleOutcome: Option[IdempotencyOutcome],
    sessionOutcome: Option[IdempotencyOutcome],
    errors: Vector[String],
    metadataProvenance: Option[Provenance] = None,
    auditPersisted: Boolean = false,
    indexEntries: Int = 0,
    indexPersisted: Boolean = false
) {

  /**
   * True when the audit object was written ([[auditPersisted]]) and nothing left the audit
   * incomplete (a failed bundle, index, audit or session write is in `errors`). A query with no
   * audit store configured is never complete (LOW-4).
   */
  def complete: Boolean = auditPersisted && errors.isEmpty
}

/**
 * The outcome of the evidence index write ([[AuditStage.persistIndex]]).
 *
 * @param entries
 *   entries the store holds for the bundle after the write
 * @param persisted
 *   true when a configured store holds an entry for every bundle item
 * @param errors
 *   reasons the index is incomplete; each leaves the audit incomplete
 */
final case class IndexWrite(entries: Int, persisted: Boolean, errors: Vector[String])

object IndexWrite {

  /** Nothing indexed and nothing wrong: no index store, or no bundle. */
  val none: IndexWrite = IndexWrite(0, persisted = false, Vector.empty)
}

/** The outcome of the evidence-bundle write; `persisted` only for an inserted or unchanged row. */
final case class BundleWrite(outcome: Option[IdempotencyOutcome], errors: Vector[String]) {
  def persisted: Boolean =
    errors.isEmpty &&
      outcome.exists(o => o == IdempotencyOutcome.Inserted || o == IdempotencyOutcome.Unchanged)
}

/**
 * The sources of the audit record's own provenance (see [[AuditStage.auditSources]]).
 *
 * @param sources
 *   every distinct source of every bundle item, entity-resolution sources included
 * @param problems
 *   reasons the audit is incomplete; empty when it is complete
 */
final case class AuditSources(
    sources: Vector[SourceRef],
    problems: Vector[String]
)

/** Everything the audit record of one query is built from. */
final case class AuditInput(
    queryId: String,
    question: String,
    outcome: QueryOutcome,
    plan: Option[QueryPlan],
    resolutions: Vector[ResearcherResolution],
    evidence: Option[EvidencePackage],
    verification: Option[VerificationReport],
    answer: Option[AnswerResponse],
    llmCalls: Vector[LlmCallRecord],
    promptVersions: Map[String, String],
    modelVersions: Map[String, String],
    metricVersions: Map[String, String],
    startedMillis: Long,
    completedMillis: Long,
    stageLatencyMillis: Map[String, Long]
)

/**
 * The Audit stage (spec, Phase 9 item 10). Builds one [[QueryAudit]] per query, whatever its
 * outcome, and persists it through core ports only, in this order:
 *
 *   - the evidence bundle through [[scholarchain.core.ports.EvidenceBundleStore]], put-if-absent,
 *     FIRST, so the audit knows whether the per-item provenance is persisted (F7);
 *   - then, only when the bundle was persisted, one evidence index entry per bundle item through
 *     [[scholarchain.core.ports.EvidenceIndexStore]], put-if-absent ([[persistIndex]], Phase 10);
 *   - the audit record as canonical JSON at `query-audit/v1/<queryId>.json` in the configured audit
 *     bucket, through [[scholarchain.core.ports.ObjectStorePort]], put-if-absent;
 *   - the terminal query session through [[scholarchain.core.ports.QuerySessionStore]].
 *
 * PROVENANCE (human decision 13). The record's OWN provenance, in its BODY (the object content,
 * which no metadata cap limits), names the query and EVERY distinct source of EVERY bundle item,
 * entity-resolution sources included, under the runtime run; it is never collapsed. The provenance
 * handed to the object store with the put (which an object store may keep in object metadata, as
 * the storage S3 adapter does, capped at 1536 base64 characters) is the RUN-LEVEL provenance only
 * ([[metadataProvenance]]): the query source and the configured graph-run sources. Query IDs have
 * one fixed length, so its size depends on the configuration alone, and [[RuntimeConfig.errors]]
 * refuses a configuration whose run-level provenance does not fit `maxAuditProvenanceChars`.
 *
 * The record holds the plan, the resolved researcher IDs, every evidence ID, the metric and logic
 * versions, the Spark runs read, the prompt and model versions, every model attempt with its token
 * counts where the model reported them, the latency per stage, the verification counts, one entry
 * per drafted claim with its status, the action actually shown and the shown-text hash and answer
 * ordinal (QueryAudit version 2, [[ClaimAuditEntry.fromReport]]), and the answer hash. It holds no
 * model reasoning and no claim text: no model output field carries any, and claims are hashes only.
 */
object AuditStage {
  val KeyPrefix = "query-audit/v1"

  def objectKey(queryId: String): String = s"$KeyPrefix/$queryId.json"

  /** Length of the base64 form of a provenance's canonical JSON (UTF-8). */
  def provenanceBase64Chars(p: Provenance): Either[String, Int] =
    Json
      .encode(p)
      .left
      .map(_.message)
      .map { j =>
        val n = j.getBytes(java.nio.charset.StandardCharsets.UTF_8).length
        4 * ((n + 2) / 3)
      }

  /**
   * A query ID of the one fixed length every query ID has (`qry-` + a version 4 UUID), used to
   * measure the run-level provenance of a configuration before any query runs.
   */
  val TemplateQueryId = "qry-00000000-0000-4000-8000-000000000000"

  /**
   * The RUN-LEVEL provenance given to the object store with the audit record (human decision 13):
   * the query source plus the configured graph-run sources (`config.graphSources`), under the
   * runtime run, with the audit transformation. It names no bundle item, so its size depends on the
   * configuration alone (query IDs have one fixed length). The record's full per-source provenance
   * is in its body ([[auditSources]]).
   */
  def metadataProvenance(config: RuntimeConfig, queryId: String): Either[String, Provenance] =
    RuntimeProvenance.runtime(
      config,
      queryId,
      config.graphSources,
      RuntimeTransformations.Audit,
      RuntimeVersions.Audit
    )

  /**
   * The base64 size of the run-level provenance of `config` ([[metadataProvenance]] for
   * [[TemplateQueryId]]); every query of that configuration has the same size.
   */
  def metadataProvenanceChars(config: RuntimeConfig): Either[String, Int] =
    metadataProvenance(config, TemplateQueryId).flatMap(provenanceBase64Chars)

  /**
   * The sources the audit record's OWN provenance (in its body) names, besides the query itself:
   * EVERY distinct source of EVERY bundle item, identity (entity-resolution) sources included,
   * never collapsed (human decision 13). The body is object content, which no metadata cap limits;
   * the object store receives the run-level [[metadataProvenance]] instead.
   *
   * F7 is kept: the bundle is persisted FIRST, and when the query has a bundle that was NOT
   * persisted (`bundlePersisted` false: no bundle store is configured, or its write failed or
   * conflicted), a problem marks the audit INCOMPLETE.
   */
  def auditSources(
      config: RuntimeConfig,
      queryId: String,
      bundle: Option[EvidenceBundle],
      bundlePersisted: Boolean
  ): Either[String, AuditSources] = {
    val all =
      RuntimeProvenance.normalize(bundle.toVector.flatMap(_.items).flatMap(_.provenance.sources))
    // The full provenance must at least be a valid provenance of this query.
    RuntimeProvenance
      .runtime(config, queryId, all, RuntimeTransformations.Audit, RuntimeVersions.Audit)
      .map { _ =>
        AuditSources(
          all,
          if (bundle.isEmpty || bundlePersisted) Vector.empty
          else
            Vector(
              "the evidence bundle was not persisted (no bundle store is configured, or its " +
                "write failed); the audit is incomplete"
            )
        )
      }
  }

  /** [[buildWith]] for a query whose bundle was not persisted. */
  def build(config: RuntimeConfig, in: AuditInput): Either[String, QueryAudit] =
    buildWith(config, in, bundlePersisted = false).map(_._1)

  /**
   * Builds the audit record. `bundlePersisted` says whether the evidence bundle was written to a
   * configured bundle store (see [[auditSources]]); the returned [[AuditSources]] carries any
   * problem that leaves the audit incomplete.
   */
  def buildWith(
      config: RuntimeConfig,
      in: AuditInput,
      bundlePersisted: Boolean
  ): Either[String, (QueryAudit, AuditSources)] = {
    val question = Option(in.question).getOrElse("")
    val bundle = in.evidence.map(_.bundle)
    for {
      answerHash <- in.answer match {
        case None => Right(None)
        case Some(a) => QueryAudit.answerHashOf(a).map(Some(_)).left.map(_.message)
      }
      audited <- auditSources(config, in.queryId, bundle, bundlePersisted)
      sources = audited.sources
      prov <- RuntimeProvenance.runtime(
        config,
        in.queryId,
        sources,
        RuntimeTransformations.Audit,
        RuntimeVersions.Audit
      )
      audit <- Validation
        .validate(
          QueryAudit(
            QueryAudit.family.current,
            in.queryId,
            in.outcome,
            StableIds.textHash(question),
            in.plan,
            in.resolutions.flatMap(_.resolvedResearcherId).distinct,
            in.resolutions.count(_.status.isAbstention),
            bundle.map(_.bundleId),
            bundle.toVector.flatMap(_.items.map(_.evidenceId)),
            in.metricVersions,
            in.evidence.toVector.flatMap(_.graphRunIds),
            in.promptVersions,
            in.modelVersions,
            in.llmCalls,
            in.verification.map(_.verifierVersion),
            in.verification.fold(Map.empty[String, Long])(_.statusCounts),
            in.verification.fold(Vector.empty[ClaimAuditEntry])(ClaimAuditEntry.fromReport),
            answerHash,
            math.max(in.completedMillis - in.startedMillis, 0L),
            in.stageLatencyMillis,
            java.time.Instant.ofEpochMilli(in.startedMillis).toString,
            java.time.Instant.ofEpochMilli(math.max(in.completedMillis, in.startedMillis)).toString,
            prov
          )
        )
        .left
        .map(e => s"the audit record is invalid: ${e.message}")
      // The persisted claims must describe the returned answer: the same answer hash, one shown
      // entry per AnswerClaim, and each shown entry's status, shown-text hash and uncertainty
      // agree with the claim at its answer ordinal (QueryAudit.againstAnswer).
      _ <- (in.verification, in.answer) match {
        case (Some(_), Some(a)) =>
          val e = QueryAudit.againstAnswer(audit, a)
          if (e.isEmpty) Right(())
          else
            Left(s"the audit record disagrees with the answer: ${e.map(_.render).mkString("; ")}")
        case _ => Right(())
      }
    } yield (audit, audited)
  }

  private def sessionStatus(o: QueryOutcome): QuerySessionStatus = o match {
    case QueryOutcome.Answered => QuerySessionStatus.Answered
    case QueryOutcome.Failed => QuerySessionStatus.Failed
    case _ => QuerySessionStatus.Refused
  }

  /**
   * Writes the evidence bundle first, so that the audit knows whether the per-item provenance is
   * persisted (F7). None when there is no bundle store or no bundle; errors for a refused, failed
   * or conflicting write.
   */
  def persistBundle(
      ports: RuntimePorts,
      bundle: Option[EvidenceBundle]
  ): BundleWrite =
    (ports.bundles, bundle) match {
      case (Some(store), Some(b)) =>
        store.write(b, WriteCondition.IfAbsent) match {
          case Left(e) => BundleWrite(None, Vector(s"evidence bundle not written: ${e.render}"))
          case Right(r) =>
            BundleWrite(
              Some(r.outcome),
              if (r.outcome == IdempotencyOutcome.Conflict)
                Vector("evidence bundle conflicts with a stored one")
              else Vector.empty
            )
        }
      case _ => BundleWrite(None, Vector.empty)
    }

  /**
   * The provenance of an evidence index entry: the query source and the configured graph-run
   * sources (run level, like [[metadataProvenance]]), under the runtime run, with the index
   * transformation. An entry is a pointer: the item's own per-source provenance stays in the
   * bundle, which a reader loads and checks the entry against ([[EvidenceIndex.againstBundle]]).
   */
  def indexProvenance(config: RuntimeConfig, queryId: String): Either[String, Provenance] =
    RuntimeProvenance.runtime(
      config,
      queryId,
      config.graphSources,
      RuntimeTransformations.IndexEvidence,
      RuntimeVersions.Audit
    )

  /**
   * Writes one evidence index entry per bundle item ([[EvidenceIndex.entriesOf]]), put-if-absent,
   * AFTER the bundle and only when the bundle was persisted (`bundleWrite.persisted`): an entry
   * whose bundle is absent would point at nothing. No index store, or no bundle, is
   * [[IndexWrite.none]], which is not an error. A bundle that was not persisted indexes nothing and
   * adds no error here (the bundle problem already leaves the audit incomplete).
   *
   * Each entry is stamped `indexedAt` (the audit's completion time) with no time-to-live. Entries
   * are immutable, so a rerun of the same query offers an entry that differs from the stored one in
   * its stamp only, and the store answers CONFLICT: the stored entry is then read back and accepted
   * when it points at this bundle with this item's type ([[EvidenceIndex.againstBundle]]). Anything
   * else (a refused write, a failed read, a stored entry that does not match) is an error,
   * summarised in one line, and leaves the audit incomplete.
   */
  def persistIndex(
      config: RuntimeConfig,
      ports: RuntimePorts,
      bundle: Option[EvidenceBundle],
      bundleWrite: BundleWrite,
      indexedAt: String
  ): IndexWrite =
    (ports.evidenceIndex, bundle) match {
      case (Some(store), Some(b)) if bundleWrite.persisted =>
        val built = for {
          prov <- indexProvenance(config, b.queryId)
          es <- EvidenceIndex.entriesOf(b, indexedAt, None, prov).left.map(_.message)
        } yield es
        built match {
          case Left(e) =>
            IndexWrite(0, persisted = false, Vector(s"evidence index not written: $e"))
          case Right(entries) =>
            val failures = entries.flatMap(e => indexEntry(store, e, b).map(e.evidenceId -> _))
            val held = entries.size - failures.size
            IndexWrite(
              held,
              persisted = failures.isEmpty && entries.nonEmpty,
              failures.headOption.toVector.map((id, why) =>
                s"evidence index incomplete: ${failures.size} of ${entries.size} entr(ies) not " +
                  s"written; first $id: $why"
              )
            )
        }
      case _ => IndexWrite.none
    }

  /** Writes one entry; `None` when the store now holds it, otherwise why not. */
  private def indexEntry(
      store: EvidenceIndexStore,
      entry: EvidenceIndex,
      bundle: EvidenceBundle
  ): Option[String] =
    store.write(entry, WriteCondition.IfAbsent) match {
      case Left(e) => Some(s"refused: ${e.render}")
      case Right(r) if r.outcome != IdempotencyOutcome.Conflict => None
      case Right(_) =>
        store.entry(entry.evidenceId, entry.bundleId) match {
          case Left(e) => Some(s"conflict, and the stored entry could not be read: ${e.render}")
          case Right(None) => Some("conflict, but no stored entry was found")
          case Right(Some(stored)) =>
            val e = EvidenceIndex.againstBundle(stored, bundle)
            if (e.isEmpty) None
            else Some(s"conflicts with a stored entry: ${e.map(_.render).mkString("; ")}")
        }
    }

  /**
   * The bundle, the evidence index, then the audit record and the session (see [[persistBundle]],
   * [[persistIndex]], [[persistRecord]]).
   */
  def persist(
      config: RuntimeConfig,
      ports: RuntimePorts,
      audit: QueryAudit,
      question: String,
      bundle: Option[EvidenceBundle]
  ): AuditWrite = {
    val bundleWrite = persistBundle(ports, bundle)
    val indexWrite = persistIndex(config, ports, bundle, bundleWrite, audit.completedAt)
    persistRecord(config, ports, audit, question, bundleWrite, Vector.empty, indexWrite)
  }

  /**
   * Writes the audit record and the terminal session. `bundleWrite` is the result of
   * [[persistBundle]], `indexWrite` that of [[persistIndex]] and `problems` any reason the audit is
   * incomplete (see [[auditSources]]); all are carried into the result's errors. The record's body
   * (its canonical JSON) carries its full provenance; the object store receives the run-level
   * [[metadataProvenance]]. A run-level provenance over `maxAuditProvenanceChars` (which
   * [[RuntimeConfig.errors]] already refuses) is reported as a problem, and the put is still
   * offered to the store, which decides.
   */
  def persistRecord(
      config: RuntimeConfig,
      ports: RuntimePorts,
      audit: QueryAudit,
      question: String,
      bundleWrite: BundleWrite,
      problems: Vector[String],
      indexWrite: IndexWrite
  ): AuditWrite = {
    val errors = Vector.newBuilder[String]
    errors ++= problems
    val cap = config.limits.maxAuditProvenanceChars
    val metadata = ports.auditObjects.map(_ => metadataProvenance(config, audit.queryId))
    val (version, auditOutcome) = (ports.auditObjects, metadata) match {
      case (Some(store), Some(meta)) =>
        val put = for {
          prov <- meta
          size <- provenanceBase64Chars(prov)
          _ = if (size > cap)
            errors += s"the run-level metadata provenance of the audit takes $size base64 " +
              s"characters, over the cap $cap; the audit is incomplete"
          json <- Json.encode(audit).left.map(_.message)
          content <- ObjectContent.utf8(json)
          request <- Validation
            .validate(
              ObjectPutRequest(
                ObjectRef(config.auditBucket, objectKey(audit.queryId)),
                content,
                "application/json",
                prov,
                ifAbsentOnly = true
              )
            )
            .left
            .map(_.message)
          written <- store.put(request).left.map(_.render)
        } yield written
        put match {
          case Left(e) => errors += s"audit record not written: $e"; (None, None)
          case Right(w) =>
            if (w.outcome == IdempotencyOutcome.Conflict)
              errors += "audit record not written: another record holds this query's key"
            (Some(w.version), Some(w.outcome))
        }
      case _ => (None, None)
    }
    errors ++= bundleWrite.errors
    errors ++= indexWrite.errors
    val bundleOutcome = bundleWrite.outcome
    val sessionOutcome = ports.sessions match {
      case Some(store) if Option(question).exists(_.trim.nonEmpty) =>
        val session = for {
          prov <- RuntimeProvenance.runtime(
            config,
            audit.queryId,
            Vector.empty,
            RuntimeTransformations.Audit,
            RuntimeVersions.Audit
          )
          s <- Validation
            .validate(
              QuerySession(
                QuerySession.family.current,
                audit.queryId,
                sessionStatus(audit.outcome),
                question,
                StableIds.textHash(question),
                audit.plan.fold(Vector.empty[QueryOperation])(_.operations),
                audit.plan.fold(RuntimeVersions.Planner)(_.plannerVersion),
                if (audit.outcome == QueryOutcome.Answered) audit.evidenceBundleId else None,
                audit.startedAt,
                audit.completedAt,
                None,
                1L,
                prov
              )
            )
            .left
            .map(_.message)
          w <- store.write(s, WriteCondition.IfAbsent).left.map(_.render)
        } yield w
        session match {
          case Left(e) => errors += s"query session not written: $e"; None
          case Right(w) => Some(w.outcome)
        }
      case _ => None
    }
    // LOW-4: persisted only when a configured store took the record.
    val auditPersisted = version.isDefined && auditOutcome.exists(o =>
      o == IdempotencyOutcome.Inserted || o == IdempotencyOutcome.Unchanged
    )
    AuditWrite(
      version,
      auditOutcome,
      bundleOutcome,
      sessionOutcome,
      errors.result(),
      metadata.flatMap(_.toOption),
      auditPersisted,
      indexWrite.entries,
      indexWrite.persisted
    )
  }
}
