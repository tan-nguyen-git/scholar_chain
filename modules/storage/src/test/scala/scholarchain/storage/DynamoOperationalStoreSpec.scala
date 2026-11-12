package scholarchain.storage

import org.scalatest.freespec.AnyFreeSpec
import org.scalatest.matchers.should.Matchers
import scholarchain.core.Fixtures
import scholarchain.core.model.{IdempotencyOutcome, LinkKind, OperationalTable, RunLedgerStatus}
import scholarchain.core.ports.*
import scholarchain.storage.dynamodb.*
import scholarchain.storage.fakes.FakeDynamoDbClient

/**
 * The operational tables (five since Phase 7, eight since Phase 10; the three Phase 10 tables have
 * their own feature tests in `Phase10OperationalStoreSpec`): the declared key design, the
 * conditional writes including the failure path, the time-to-live rule, and the serialization round
 * trip through the hand-written `AttributeValue` maps.
 */
final class DynamoOperationalStoreSpec extends AnyFreeSpec with Matchers {
  private val runLedgerTable = "scholarchain-run-ledger"
  private val linkCacheTable = "scholarchain-entity-link-cache"
  private val sessionTable = "scholarchain-query-session"
  private val bundleTable = "scholarchain-evidence-bundle"
  private val registryTable = "scholarchain-artifact-registry"

  private def client() = new FakeDynamoDbClient()

  "every declared key design satisfies its table's contract in core" in {
    val fake = client()
    val stores: Vector[OperationalStorePort[?]] = Vector(
      new DynamoRunLedgerStore(runLedgerTable, fake),
      new DynamoEntityLinkCacheStore(linkCacheTable, fake),
      new DynamoQuerySessionStore(sessionTable, fake),
      new DynamoEvidenceBundleStore(bundleTable, fake),
      new DynamoArtifactRegistryStore(registryTable, fake),
      // Phase 10: the three tables of the REST services.
      new DynamoQueryJobStore("scholarchain-query-job", fake),
      new DynamoIdempotencyStore("scholarchain-idempotency", fake),
      new DynamoEvidenceIndexStore("scholarchain-evidence-index", fake)
    )
    stores.foreach(store => OperationalStorePort.keyDesignMatchesTable(store) shouldBe empty)
    stores.map(_.table).distinct.size shouldBe OperationalTable.values.length
  }

  "a key design uses exactly the identity fields of its table" in {
    OperationalTable.values.foreach { table =>
      val design = DynamoItems.designOf(table)
      design.table shouldBe table
      (design.partitionKeyFields ++ design.sortKeyFields).sorted shouldBe
        table.identityFields.sorted
    }
  }

  "a run-ledger item round trips through the item map" in {
    val fake = client()
    val store = new DynamoRunLedgerStore(runLedgerTable, fake)
    store.write(Fixtures.runLedger, WriteCondition.IfAbsent).toOption.get.outcome shouldBe
      IdempotencyOutcome.Inserted
    store.stage(Fixtures.runLedger.runId, Fixtures.runLedger.stageId) shouldBe
      Right(Some(Fixtures.runLedger))
    store.keyOf(Fixtures.runLedger) shouldBe
      Right(ItemKey(Fixtures.runLedger.runId, Some(Fixtures.runLedger.stageId)))
  }

  "re-writing the same immutable item is UNCHANGED, and the stored item is not touched" in {
    val fake = client()
    val store = new DynamoArtifactRegistryStore(registryTable, fake)
    val first = store.write(Fixtures.artifactRegistry, WriteCondition.IfAbsent).toOption.get
    val second = store.write(Fixtures.artifactRegistry, WriteCondition.IfAbsent).toOption.get
    first.outcome shouldBe IdempotencyOutcome.Inserted
    second.outcome shouldBe IdempotencyOutcome.Unchanged
    fake.size(registryTable) shouldBe 1
    fake.conditionFailures.get() shouldBe 1
    store.byPointer(Fixtures.artifactRegistry.pointer) shouldBe Right(
      Some(Fixtures.artifactRegistry)
    )
  }

  "a present key holding different content is a CONFLICT, and nothing is overwritten" in {
    val fake = client()
    val store = new DynamoArtifactRegistryStore(registryTable, fake)
    val _ = store.write(Fixtures.artifactRegistry, WriteCondition.IfAbsent).toOption.get
    val changed = Fixtures.artifactRegistry.copy(sizeBytes = 9999L)
    val result = store.write(changed, WriteCondition.IfAbsent).toOption.get
    result.outcome shouldBe IdempotencyOutcome.Conflict
    store.byPointer(changed.pointer).toOption.get.get.sizeBytes shouldBe
      Fixtures.artifactRegistry.sizeBytes
  }

  "a revisioned item advances only from the revision the writer expected" in {
    val fake = client()
    val store = new DynamoRunLedgerStore(runLedgerTable, fake)
    val started = Fixtures.runLedger.copy(
      status = RunLedgerStatus.Started,
      finishedAt = None,
      revision = 1L
    )
    store.write(started, WriteCondition.IfAbsent).toOption.get.outcome shouldBe
      IdempotencyOutcome.Inserted
    val finished = Fixtures.runLedger.copy(revision = 2L)
    val advanced = store.write(finished, WriteCondition.IfRevisionMatches(1L)).toOption.get
    advanced.outcome shouldBe IdempotencyOutcome.Inserted
    advanced.revision shouldBe 2L
    store.stage(finished.runId, finished.stageId).toOption.get.get.status shouldBe
      RunLedgerStatus.Succeeded
  }

  "a write conditional on a stale revision is a CONFLICT, so a lost update cannot happen" in {
    val fake = client()
    val store = new DynamoRunLedgerStore(runLedgerTable, fake)
    val started = Fixtures.runLedger.copy(
      status = RunLedgerStatus.Started,
      finishedAt = None,
      revision = 1L
    )
    val _ = store.write(started, WriteCondition.IfAbsent).toOption.get
    val _ =
      store.write(Fixtures.runLedger.copy(revision = 2L), WriteCondition.IfRevisionMatches(1L))
    val stale = store
      .write(
        Fixtures.runLedger.copy(status = RunLedgerStatus.Failed, revision = 2L),
        WriteCondition.IfRevisionMatches(1L)
      )
      .toOption
      .get
    stale.outcome shouldBe IdempotencyOutcome.Conflict
    stale.revision shouldBe 2L
    store
      .stage(Fixtures.runLedger.runId, Fixtures.runLedger.stageId)
      .toOption
      .get
      .get
      .status
      .shouldBe(RunLedgerStatus.Succeeded)
  }

  "a revision that does not follow the expected one is refused before any write" in {
    val fake = client()
    val store = new DynamoRunLedgerStore(runLedgerTable, fake)
    store
      .write(Fixtures.runLedger.copy(revision = 5L), WriteCondition.IfRevisionMatches(1L))
      .left
      .toOption
      .get
      .kind shouldBe StorageErrorKind.InvalidRequest
    fake.putCalls.get() shouldBe 0
  }

  "an immutable table refuses a revision-conditional write" in {
    val fake = client()
    val store = new DynamoEvidenceBundleStore(bundleTable, fake)
    val error = store
      .write(Fixtures.bundle, WriteCondition.IfRevisionMatches(1L))
      .left
      .toOption
      .get
    error.kind shouldBe StorageErrorKind.InvalidRequest
    error.detail should include("put-if-absent is the only write")
    fake.putCalls.get() shouldBe 0
  }

  "an entity-link cache item is found by one point read under its policy version" in {
    val fake = client()
    val store = new DynamoEntityLinkCacheStore(linkCacheTable, fake)
    val _ = store.write(Fixtures.entityLinkCache, WriteCondition.IfAbsent).toOption.get
    store.lookup(
      Fixtures.entityLinkCache.linkKind,
      Fixtures.entityLinkCache.sourceRecordId,
      Fixtures.entityLinkCache.policyVersion
    ) shouldBe Right(Some(Fixtures.entityLinkCache))
    // Another policy version is a DIFFERENT item, never an overwrite of this one.
    store.lookup(
      Fixtures.entityLinkCache.linkKind,
      Fixtures.entityLinkCache.sourceRecordId,
      "er-v2"
    ) shouldBe Right(None)
    store.lookup(
      LinkKind.WorkToWork,
      Fixtures.entityLinkCache.sourceRecordId,
      Fixtures.entityLinkCache.policyVersion
    ) shouldBe Right(None)
  }

  "a time-to-live is written only for the tables whose rows are rebuildable" in {
    val fake = client()
    val cache = new DynamoEntityLinkCacheStore(linkCacheTable, fake)
    val _ = cache.write(Fixtures.entityLinkCache, WriteCondition.IfAbsent).toOption.get
    val cached = fake.items(linkCacheTable).head
    cached.get(DynamoItems.TimeToLiveAttribute).flatMap(a => Option(a.n)) shouldBe
      Some(Fixtures.entityLinkCache.expiresAtEpochSeconds.get.toString)

    val sessions = new DynamoQuerySessionStore(sessionTable, fake)
    val _ = sessions
      .write(Fixtures.querySession.copy(revision = 1L), WriteCondition.IfAbsent)
      .toOption
      .get
    fake
      .items(sessionTable)
      .head
      .contains(DynamoItems.TimeToLiveAttribute) shouldBe true

    // The three audit tables carry none, and their records hold no field that could set one.
    val ledger = new DynamoRunLedgerStore(runLedgerTable, fake)
    val _ = ledger.write(Fixtures.runLedger, WriteCondition.IfAbsent)
    fake.items(runLedgerTable).head.contains(DynamoItems.TimeToLiveAttribute) shouldBe false
    // Phase 10 (core step b) adds three disposable or rebuildable tables, each declaring
    // `expiresAtEpochSeconds` as its time-to-live field; the audit tables are unchanged.
    OperationalTable.values.filter(_.ttlPermitted).map(_.wire).sorted.toVector shouldBe
      Vector("ENTITY_LINK_CACHE", "EVIDENCE_INDEX", "IDEMPOTENCY", "QUERY_JOB", "QUERY_SESSION")
    OperationalTable.values.filterNot(_.ttlPermitted).map(_.wire).sorted.toVector shouldBe
      Vector("ARTIFACT_REGISTRY", "EVIDENCE_BUNDLE", "RUN_LEDGER")
  }

  "the stages of one run are read in sort-key order" in {
    val fake = client()
    val store = new DynamoRunLedgerStore(runLedgerTable, fake)
    val stages = Vector("spark.analyze-graph", "hadoop.normalize-dblp", "storage.load-neptune")
    stages.foreach(stage =>
      store.write(Fixtures.runLedger.copy(stageId = stage), WriteCondition.IfAbsent).toOption.get
    )
    store.stagesOfRun(Fixtures.runLedger.runId, 10).toOption.get.map(_.stageId) shouldBe
      stages.sorted
  }

  "a partition read is bounded by the port's maximum" in {
    val fake = client()
    val store = new DynamoRunLedgerStore(runLedgerTable, fake)
    store.stagesOfRun(Fixtures.runLedger.runId, 0).isLeft shouldBe true
    store
      .stagesOfRun(Fixtures.runLedger.runId, OperationalStorePort.MaxQueryLimit + 1)
      .isLeft shouldBe true
  }

  "a sort-value prefix on a table without a sort key is refused" in {
    val fake = client()
    val store = new DynamoQuerySessionStore(sessionTable, fake)
    store.queryPartition(Fixtures.QueryId, Some("x"), 10).isLeft shouldBe true
  }

  "an item key with the wrong shape for its table is refused" in {
    val fake = client()
    val store = new DynamoQuerySessionStore(sessionTable, fake)
    store.get(ItemKey(Fixtures.QueryId, Some("unexpected"))).isLeft shouldBe true
    val ledger = new DynamoRunLedgerStore(runLedgerTable, fake)
    ledger.get(ItemKey(Fixtures.RunId, None)).isLeft shouldBe true
  }

  "a stored item that does not decode into its record is refused, never returned half read" in {
    val fake = client()
    val store = new DynamoQuerySessionStore(sessionTable, fake)
    val _ = store
      .write(Fixtures.querySession.copy(revision = 1L), WriteCondition.IfAbsent)
      .toOption
      .get
    // Forge a stored item whose record lost a required field, as a foreign writer would leave it.
    val broken = fake.items(sessionTable).head.map { (name, value) =>
      if (name != DynamoItems.RecordAttribute) name -> value
      else
        name -> DynamoItems.toAttribute(
          ujson.Obj.from(
            DynamoItems
              .fromAttribute(value)
              .collect { case o: ujson.Obj => o }
              .get
              .value
              .toVector
              .filterNot((k, _) => k == "questionHash")
          )
        )
    }
    val brokenFake = client()
    val brokenStore = new DynamoQuerySessionStore(sessionTable, brokenFake)
    brokenFake.putItem(
      software.amazon.awssdk.services.dynamodb.model.PutItemRequest.builder
        .tableName(sessionTable)
        .item(scala.jdk.CollectionConverters.MapHasAsJava(broken).asJava)
        .build
    )
    val error = brokenStore.byQueryId(Fixtures.QueryId).left.toOption.get
    error.kind shouldBe StorageErrorKind.InvalidRequest
    error.detail should include("does not decode")
  }

  "a throttled write is retried and then succeeds" in {
    val fake = client()
    val store = new DynamoRunLedgerStore(runLedgerTable, fake, RetryPolicy(4, 0L, 0L))
    fake.failNextPuts(2)
    store.write(Fixtures.runLedger, WriteCondition.IfAbsent).toOption.get.outcome shouldBe
      IdempotencyOutcome.Inserted
    fake.putCalls.get() shouldBe 3
  }

  "the AttributeValue codec is reversible for every shape the wire format produces" in {
    val values = Vector[ujson.Value](
      ujson.Str("text"),
      ujson.Num(7),
      ujson.Num(1.5),
      ujson.Bool(true),
      ujson.Null,
      ujson.Arr(ujson.Str("a"), ujson.Num(1)),
      ujson.Obj("k" -> ujson.Str("v"), "n" -> ujson.Null),
      ujson.Arr(),
      ujson.Obj()
    )
    values.foreach(value =>
      DynamoItems.fromAttribute(DynamoItems.toAttribute(value)) shouldBe Some(value)
    )
    // A long beyond exact double range survives as its decimal digits.
    val big = (1L << 53) + 7L
    DynamoItems.fromAttribute(
      software.amazon.awssdk.services.dynamodb.model.AttributeValue.fromN(big.toString)
    ) shouldBe Some(ujson.Str(big.toString))
  }

  "the content hash that decides UNCHANGED ignores the revision and nothing else" in {
    val base = ujson.write(
      ujson.Obj("a" -> ujson.Str("x"), "revision" -> ujson.Num(1))
    )
    val advanced = ujson.write(
      ujson.Obj("a" -> ujson.Str("x"), "revision" -> ujson.Num(2))
    )
    val changed = ujson.write(
      ujson.Obj("a" -> ujson.Str("y"), "revision" -> ujson.Num(1))
    )
    DynamoItems.contentHashOf(base) shouldBe DynamoItems.contentHashOf(advanced)
    DynamoItems.contentHashOf(base) should not be DynamoItems.contentHashOf(changed)
  }

  "a key part holding the reserved separator is refused, so two items cannot collide" in {
    val fake = client()
    val store = new DynamoArtifactRegistryStore(registryTable, fake)
    store
      .byPointer(
        scholarchain.core.model.ObjectPointer(
          "bucket",
          "a#b",
          Fixtures.artifactRegistry.contentHash
        )
      )
      .isLeft shouldBe true
  }

  "every registered version of one object key is readable in one partition read" in {
    val fake = client()
    val store = new DynamoArtifactRegistryStore(registryTable, fake)
    val second = Fixtures.artifactRegistry.copy(
      contentHash = scholarchain.core.ids.StableIds.textHash("another version"),
      sizeBytes = 2048L
    )
    val _ = store.write(Fixtures.artifactRegistry, WriteCondition.IfAbsent).toOption.get
    val _ = store.write(second, WriteCondition.IfAbsent).toOption.get
    store
      .versionsOfKey(
        Fixtures.artifactRegistry.bucket,
        Fixtures.artifactRegistry.objectKey,
        10
      )
      .toOption
      .get
      .size shouldBe 2
  }
}
