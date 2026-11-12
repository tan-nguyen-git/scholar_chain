package scholarchain.core

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.core.config.ScholarChainConfig
import scholarchain.core.ids.StableIds
import scholarchain.core.model.*
import scholarchain.core.validation.{ErrorCode, Validation, Validator}

/**
 * Module contract tests for the operational tables: the table declarations, the key-design
 * contract, and the validators of the Phase 7 records. The Phase 10 records are tested in
 * [[QueryJobContractSpec]].
 */
class OperationalContractSpec extends AnyFunSuite with Matchers {
  import Fixtures.*

  private def codesOf[A: Validator](a: A): Set[ErrorCode] =
    Validation.validate(a).fold(_.codes, _ => Set.empty)

  private def valid[A: Validator](a: A): Boolean = Validation.isValid(a)

  // ---- Table declarations ------------------------------------------------------------------------

  test("the five tables of the spec and the three service tables are declared, and only those") {
    OperationalTable.values.map(_.wire).toSet shouldBe Set(
      "RUN_LEDGER",
      "ENTITY_LINK_CACHE",
      "QUERY_SESSION",
      "EVIDENCE_BUNDLE",
      "ARTIFACT_REGISTRY",
      "QUERY_JOB",
      "IDEMPOTENCY",
      "EVIDENCE_INDEX"
    )
    OperationalTable.values.map(_.recordType).toSet shouldBe Set(
      "RunLedger",
      "EntityLinkCache",
      "QuerySession",
      "EvidenceBundle",
      "ArtifactRegistry",
      "QueryJob",
      "IdempotencyRecord",
      "EvidenceIndex"
    )
  }

  test("the service tables' identity fields, configuration keys and write modes") {
    import OperationalTable.*
    Vector(QueryJob, Idempotency, EvidenceIndex).map(t =>
      (t.wire, t.configKey, t.identityFields, t.ttlField, t.revisioned)
    ) shouldBe Vector(
      ("QUERY_JOB", "dynamodb.queryJobTable", Vector("jobId"), Some("expiresAtEpochSeconds"), true),
      (
        "IDEMPOTENCY",
        "dynamodb.idempotencyTable",
        Vector("keyHash"),
        Some("expiresAtEpochSeconds"),
        false
      ),
      (
        "EVIDENCE_INDEX",
        "dynamodb.evidenceIndexTable",
        Vector("evidenceId", "bundleId"),
        Some("expiresAtEpochSeconds"),
        false
      )
    )
    valid(KeySpec(QueryJob, Vector("jobId"), Vector.empty)) shouldBe true
    valid(KeySpec(Idempotency, Vector("keyHash"), Vector.empty)) shouldBe true
    valid(KeySpec(EvidenceIndex, Vector("evidenceId"), Vector("bundleId"))) shouldBe true
    codesOf(KeySpec(EvidenceIndex, Vector("evidenceId"), Vector.empty)) shouldBe
      Set(ErrorCode.Invariant)
    codesOf(KeySpec(Idempotency, Vector("keyHash"), Vector("requestFingerprint"))) shouldBe
      Set(ErrorCode.Invariant)
  }

  test("every operational table names a core record type that has a schema family") {
    val families = SchemaFamily.values.map(_.wire).toSet
    for (t <- OperationalTable.values) withClue(t.wire) {
      families should contain(t.recordType)
      t.identityFields should not be empty
      t.identityFields.distinct.size shouldBe t.identityFields.size
      t.identityFields.forall(_.trim.nonEmpty) shouldBe true
    }
    OperationalTable.values.map(_.configKey).distinct.length shouldBe OperationalTable.values.length
  }

  test("every operational table's logical name comes from a configuration key") {
    val keys = ScholarChainConfig.KeyNames.toSet
    for (t <- OperationalTable.values) withClue(t.wire)(keys should contain(t.configKey))
  }

  test("a time-to-live is permitted only where the rows are rebuildable") {
    OperationalTable.values.filter(_.ttlPermitted).map(_.wire).toSet shouldBe
      Set("ENTITY_LINK_CACHE", "QUERY_SESSION", "QUERY_JOB", "IDEMPOTENCY", "EVIDENCE_INDEX")
    OperationalTable.values.filter(_.ttlPermitted).foreach { t =>
      withClue(t.wire)(t.ttlField shouldBe Some("expiresAtEpochSeconds"))
    }
    OperationalTable.values.filterNot(_.ttlPermitted).foreach { t =>
      withClue(t.wire)(t.ttlField shouldBe None)
    }
  }

  test("only the tables whose items are updated in place are revisioned") {
    OperationalTable.values.filter(_.revisioned).map(_.wire).toSet shouldBe
      Set("RUN_LEDGER", "QUERY_SESSION", "QUERY_JOB")
  }

  // ---- Key design --------------------------------------------------------------------------------

  test("a key design must use exactly the table's identity fields") {
    valid(runLedgerKeyDesign) shouldBe true
    runLedgerKeyDesign.hasSortKey shouldBe true
    valid(
      KeySpec(OperationalTable.RunLedger, Vector("stageId"), Vector("runId"))
    ) shouldBe true
    valid(
      KeySpec(OperationalTable.QuerySession, Vector("queryId"), Vector.empty)
    ) shouldBe true
    KeySpec(OperationalTable.QuerySession, Vector("queryId"), Vector.empty).hasSortKey shouldBe
      false
    valid(
      KeySpec(
        OperationalTable.ArtifactRegistry,
        Vector("bucket", "objectKey"),
        Vector("contentHash")
      )
    ) shouldBe true
  }

  test("a key design that loses, adds or repeats an identity field is refused") {
    codesOf(KeySpec(OperationalTable.RunLedger, Vector("runId"), Vector.empty)) shouldBe
      Set(ErrorCode.Invariant)
    codesOf(
      KeySpec(OperationalTable.RunLedger, Vector("runId"), Vector("stageId", "status"))
    ) shouldBe Set(ErrorCode.Invariant)
    codesOf(KeySpec(OperationalTable.RunLedger, Vector("runId"), Vector("runId"))) shouldBe
      Set(ErrorCode.Invariant)
    codesOf(
      KeySpec(OperationalTable.ArtifactRegistry, Vector("producedByRunId"), Vector.empty)
    ) shouldBe Set(ErrorCode.Invariant)
    codesOf(KeySpec(OperationalTable.QuerySession, Vector.empty, Vector("queryId"))) should contain(
      ErrorCode.Missing
    )
    codesOf(KeySpec(null, Vector("runId"), Vector.empty)) should contain(ErrorCode.Missing)
  }

  // ---- RunLedger ---------------------------------------------------------------------------------

  test("a run-ledger entry records one stage of one run") {
    valid(runLedger) shouldBe true
    RunLedger.table shouldBe OperationalTable.RunLedger
    valid(runLedger.copy(status = RunLedgerStatus.Started, finishedAt = None)) shouldBe true
  }

  test("a run-ledger entry refuses an inconsistent lifecycle, counter or revision") {
    codesOf(runLedger.copy(status = RunLedgerStatus.Started)) shouldBe Set(ErrorCode.Invariant)
    codesOf(runLedger.copy(finishedAt = None)) shouldBe Set(ErrorCode.Invariant)
    codesOf(runLedger.copy(finishedAt = Some("2026-11-08T11:00:00Z"))) shouldBe
      Set(ErrorCode.Invariant)
    codesOf(runLedger.copy(startedAt = "2026-11-08")) should contain(ErrorCode.Invariant)
    codesOf(runLedger.copy(revision = 0L)) shouldBe Set(ErrorCode.NumericRange)
    codesOf(runLedger.copy(stageId = "Spark Analyze")) shouldBe Set(ErrorCode.MalformedId)
    codesOf(runLedger.copy(counters = Map("nodes" -> 1L))) shouldBe Set(ErrorCode.MalformedId)
    codesOf(runLedger.copy(counters = Map("NODES" -> -1L))) shouldBe Set(ErrorCode.NumericRange)
    codesOf(runLedger.copy(rejectedCount = -1L)) shouldBe Set(ErrorCode.NumericRange)
    codesOf(runLedger.copy(runId = "run-x")) shouldBe Set(ErrorCode.MalformedId)
    codesOf(runLedger.copy(provenance = null)) shouldBe Set(ErrorCode.Missing)
    codesOf(runLedger.copy(schemaVersion = 2)) shouldBe Set(ErrorCode.UnsupportedSchemaVersion)
  }

  // ---- EntityLinkCache ---------------------------------------------------------------------------

  test("an entity-link cache row projects one decision under one policy version") {
    valid(entityLinkCache) shouldBe true
    EntityLinkCache.table shouldBe OperationalTable.EntityLinkCache
    valid(entityLinkCache.copy(expiresAtEpochSeconds = None)) shouldBe true
    valid(
      entityLinkCache.copy(
        outcome = MatchOutcome.Unresolved,
        targetId = None,
        decisionId = None,
        confidence = 0.4
      )
    ) shouldBe true
  }

  test("an entity-link cache row refuses a missing target, a bad shape or a dead time-to-live") {
    codesOf(entityLinkCache.copy(targetId = None)) shouldBe Set(ErrorCode.Missing)
    codesOf(entityLinkCache.copy(sourceRecordId = Work1)) shouldBe Set(ErrorCode.MalformedId)
    codesOf(entityLinkCache.copy(targetId = Some(Work1))) shouldBe Set(ErrorCode.MalformedId)
    codesOf(entityLinkCache.copy(confidence = 1.5)) shouldBe Set(ErrorCode.ConfidenceRange)
    codesOf(entityLinkCache.copy(policyVersion = "")) should contain(ErrorCode.Blank)
    codesOf(entityLinkCache.copy(decisionId = Some("md:short"))) shouldBe Set(ErrorCode.MalformedId)
    codesOf(entityLinkCache.copy(expiresAtEpochSeconds = Some(0L))) shouldBe
      Set(ErrorCode.NumericRange)
    codesOf(entityLinkCache.copy(resolvedAt = "yesterday")) should contain(ErrorCode.Invariant)
    codesOf(entityLinkCache.copy(schemaVersion = 0)) shouldBe
      Set(ErrorCode.UnsupportedSchemaVersion)
  }

  // ---- QuerySession ------------------------------------------------------------------------------

  test("a query session names its query, its plan and the bundle it answered from") {
    valid(querySession) shouldBe true
    QuerySession.table shouldBe OperationalTable.QuerySession
    valid(
      querySession.copy(
        status = QuerySessionStatus.Planned,
        evidenceBundleId = None,
        revision = 1L
      )
    ) shouldBe true
  }

  test("a query session refuses a question it does not hold, or an answer without evidence") {
    codesOf(querySession.copy(questionHash = StableIds.textHash("other question"))) shouldBe
      Set(ErrorCode.IdMismatch)
    codesOf(querySession.copy(question = "other question")) shouldBe Set(ErrorCode.IdMismatch)
    codesOf(querySession.copy(evidenceBundleId = None)) shouldBe Set(ErrorCode.Missing)
    codesOf(querySession.copy(updatedAt = "2026-11-08T12:00:00Z")) shouldBe
      Set(ErrorCode.Invariant)
    codesOf(querySession.copy(revision = 0L)) shouldBe Set(ErrorCode.NumericRange)
    codesOf(
      querySession.copy(operations =
        Vector(QueryOperation.DirectCollaboration, QueryOperation.DirectCollaboration)
      )
    ) shouldBe Set(ErrorCode.Invariant)
    codesOf(querySession.copy(queryId = RunId)) shouldBe Set(ErrorCode.MalformedId)
    codesOf(querySession.copy(plannerVersion = "planner v1")) shouldBe Set(ErrorCode.MalformedId)
  }

  // ---- ArtifactRegistry --------------------------------------------------------------------------

  test("a registered artifact is named by its bucket, key and content hash") {
    valid(artifactRegistry) shouldBe true
    ArtifactRegistry.table shouldBe OperationalTable.ArtifactRegistry
    artifactRegistry.pointer shouldBe
      ObjectPointer(
        artifactRegistry.bucket,
        artifactRegistry.objectKey,
        artifactRegistry.contentHash
      )
    artifactRegistry.pointer.uri shouldBe s"s3://scholarchain-curated/$ArtifactKey"
    val minimal =
      artifactRegistry.copy(objectVersionId = None, recordType = None, recordCount = None)
    valid(minimal) shouldBe true
  }

  test("a registered artifact refuses a bad key, hash, record type or size") {
    for (bad <- Vector("/leading", "trailing/", "a//b", "a/../b")) withClue(bad) {
      codesOf(artifactRegistry.copy(objectKey = bad)) should contain(ErrorCode.MalformedId)
    }
    codesOf(artifactRegistry.copy(bucket = "Not_A_Bucket")) shouldBe Set(ErrorCode.MalformedId)
    codesOf(artifactRegistry.copy(contentHash = "sha256:xyz")) shouldBe Set(ErrorCode.MalformedId)
    codesOf(artifactRegistry.copy(recordType = Some("NotARecord"))) shouldBe
      Set(ErrorCode.Invariant)
    codesOf(artifactRegistry.copy(sizeBytes = -1L)) shouldBe Set(ErrorCode.NumericRange)
    codesOf(artifactRegistry.copy(recordCount = Some(-1L))) shouldBe Set(ErrorCode.NumericRange)
    codesOf(artifactRegistry.copy(producedByRunId = "run-x")) shouldBe Set(ErrorCode.MalformedId)
    codesOf(artifactRegistry.copy(registeredAt = "2026-11-08T12:00:00")) should contain(
      ErrorCode.Invariant
    )
    codesOf(artifactRegistry.copy(artifactKind = null)) shouldBe Set(ErrorCode.Missing)
  }

  test("every artifact kind has a distinct wire name") {
    ArtifactKind.values.map(_.wire).distinct.length shouldBe ArtifactKind.values.length
    RunLedgerStatus.values.map(_.wire).distinct.length shouldBe RunLedgerStatus.values.length
    QuerySessionStatus.values.map(_.wire).distinct.length shouldBe QuerySessionStatus.values.length
    RunLedgerStatus.values.filter(_.terminal).map(_.wire).toSet shouldBe
      Set("SUCCEEDED", "FAILED", "ABANDONED")
    QuerySessionStatus.values.filter(_.terminal).map(_.wire).toSet shouldBe
      Set("ANSWERED", "REFUSED", "FAILED")
  }

  // ---- EvidenceBundle: the table contract only, the record is unchanged --------------------------

  test("the evidence-bundle table keys on the content-derived bundle id and never expires") {
    OperationalTable.EvidenceBundle.identityFields shouldBe Vector("bundleId")
    OperationalTable.EvidenceBundle.ttlPermitted shouldBe false
    OperationalTable.EvidenceBundle.revisioned shouldBe false
    valid(KeySpec(OperationalTable.EvidenceBundle, Vector("bundleId"), Vector.empty)) shouldBe true
    bundle.bundleId shouldBe
      StableIds.unsafe(
        StableIds.bundleId(
          bundle.queryId,
          bundle.fusionPolicyVersion,
          bundle.items.map(_.evidenceId)
        )
      )
  }
}
