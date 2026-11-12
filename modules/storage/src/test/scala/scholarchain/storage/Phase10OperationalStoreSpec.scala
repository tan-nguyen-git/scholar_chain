package scholarchain.storage

import java.io.File
import java.nio.charset.StandardCharsets.UTF_8
import java.util.concurrent.{Callable, CountDownLatch, Executors, TimeUnit}

import scala.jdk.CollectionConverters.*

import org.scalatest.freespec.AnyFreeSpec
import org.scalatest.matchers.should.Matchers
import scholarchain.core.Fixtures
import scholarchain.core.config.ScholarChainConfigLoader
import scholarchain.core.ids.RunIds
import scholarchain.core.model.{
  EvidenceIndex,
  IdempotencyDecision,
  IdempotencyOutcome,
  IdempotencyRecord,
  KeySpec,
  OperationalTable,
  QueryJobState
}
import scholarchain.core.ports.*
import scholarchain.storage.dynamodb.*
import scholarchain.storage.fakes.FakeDynamoDbClient
import software.amazon.awssdk.services.dynamodb.model.{
  AttributeValue,
  DeleteItemRequest,
  PutItemRequest
}

/**
 * Phase 10, step c: the DynamoDB-shaped adapters of the three operational tables of the REST
 * services (query jobs, idempotency records, evidence index), over the in-memory fake and over the
 * main-scope [[LocalDynamoDbClient]].
 *
 * Expected values are written out from the core contract and the fixtures (key values, time-to-live
 * stamps, table names from the test configuration file), not recomputed with the code under test.
 */
final class Phase10OperationalStoreSpec extends AnyFreeSpec with Matchers {
  private val jobTable = "scholarchain-query-job"
  private val idempotencyTable = "scholarchain-idempotency"
  private val indexTable = "scholarchain-evidence-index"

  private def client() = new FakeDynamoDbClient()

  private def ok[A](r: StorageResult[A]): A = r.fold(e => fail(e.toString), identity)

  private def err[A](r: StorageResult[A]): StorageError =
    r.fold(identity, a => fail(s"expected a refusal, got $a"))

  /** A syntactically valid bundle ID (`evb:` and 64 lowercase hex digits), independent of code. */
  private def bundleIdOf(seed: String): String =
    "evb:" + java.security.MessageDigest
      .getInstance("SHA-256")
      .digest(seed.getBytes(UTF_8))
      .map(b => f"${b & 0xff}%02x")
      .mkString

  private def evidenceIdOf(seed: String): String = "ev:" + bundleIdOf(seed).stripPrefix("evb:")

  /** Puts a forged item with no condition, as a foreign writer would leave it. */
  private def forge(
      fake: FakeDynamoDbClient,
      table: String,
      item: Map[String, AttributeValue]
  ): Unit = {
    val _ = fake.putItem(PutItemRequest.builder.tableName(table).item(item.asJava).build)
  }

  /** The item with its record attribute rewritten. */
  private def withRecord(
      item: Map[String, AttributeValue],
      change: ujson.Obj => ujson.Value
  ): Map[String, AttributeValue] =
    item.updated(
      DynamoItems.RecordAttribute,
      DynamoItems.toAttribute(
        change(
          DynamoItems
            .fromAttribute(item(DynamoItems.RecordAttribute))
            .collect { case o: ujson.Obj => ujson.Obj.from(o.value.toVector) }
            .get
        )
      )
    )

  /** One racing writer: waits for the start signal, then writes. */
  private def racer(
      start: CountDownLatch,
      body: () => StorageResult[WriteResult]
  ): Callable[StorageResult[WriteResult]] =
    new Callable[StorageResult[WriteResult]] {
      def call(): StorageResult[WriteResult] = {
        start.await()
        body()
      }
    }

  private def ttlOf(item: Map[String, AttributeValue]): Option[String] =
    item.get(DynamoItems.TimeToLiveAttribute).flatMap(a => Option(a.n))

  // ---- key designs -------------------------------------------------------------------------------

  "the three Phase 10 key designs" - {
    "satisfy their table contracts in core (keyDesignMatchesTable)" in {
      val fake = client()
      val ports: Vector[OperationalStorePort[?]] = Vector(
        new DynamoQueryJobStore(jobTable, fake),
        new DynamoIdempotencyStore(idempotencyTable, fake),
        new DynamoEvidenceIndexStore(indexTable, fake)
      )
      ports.foreach(p => OperationalStorePort.keyDesignMatchesTable(p) shouldBe empty)
      ports.map(_.table) shouldBe Vector(
        OperationalTable.QueryJob,
        OperationalTable.Idempotency,
        OperationalTable.EvidenceIndex
      )
    }

    "are the declared partition and sort fields" in {
      DynamoItems.designOf(OperationalTable.QueryJob) shouldBe
        KeySpec(OperationalTable.QueryJob, Vector("jobId"), Vector.empty)
      DynamoItems.designOf(OperationalTable.Idempotency) shouldBe
        KeySpec(OperationalTable.Idempotency, Vector("keyHash"), Vector.empty)
      DynamoItems.designOf(OperationalTable.EvidenceIndex) shouldBe
        KeySpec(OperationalTable.EvidenceIndex, Vector("evidenceId"), Vector("bundleId"))
    }

    "derive each key from the identity fields only" in {
      val fake = client()
      new DynamoQueryJobStore(jobTable, fake).keyOf(Fixtures.queryJob) shouldBe
        Right(ItemKey(Fixtures.JobId, None))
      new DynamoIdempotencyStore(idempotencyTable, fake).keyOf(Fixtures.idempotencyRecord) shouldBe
        Right(ItemKey(Fixtures.IdempotencyKeyHash, None))
      new DynamoEvidenceIndexStore(indexTable, fake).keyOf(Fixtures.evidenceIndexEntry) shouldBe
        Right(
          ItemKey(Fixtures.pathEvidence.evidenceId, Some(Fixtures.bundle.bundleId))
        )
    }
  }

  // ---- query jobs --------------------------------------------------------------------------------

  "a query job" - {
    "round trips at revision 1 and is read by its job ID" in {
      val fake = client()
      val store = new DynamoQueryJobStore(jobTable, fake)
      val written = ok(store.write(Fixtures.queryJobAccepted, WriteCondition.IfAbsent))
      written.outcome shouldBe IdempotencyOutcome.Inserted
      written.revision shouldBe 1L
      store.byJobId(Fixtures.JobId) shouldBe Right(Some(Fixtures.queryJobAccepted))
      store.byJobId(RunIds.newJobId()) shouldBe Right(None)
    }

    "advances ACCEPTED -> RUNNING -> SUCCEEDED, one revision at a time" in {
      val fake = client()
      val store = new DynamoQueryJobStore(jobTable, fake)
      val _ = ok(store.write(Fixtures.queryJobAccepted, WriteCondition.IfAbsent))
      val running =
        ok(store.write(Fixtures.queryJobRunning, WriteCondition.IfRevisionMatches(1L)))
      running.outcome shouldBe IdempotencyOutcome.Inserted
      running.revision shouldBe 2L
      val done = ok(store.write(Fixtures.queryJob, WriteCondition.IfRevisionMatches(2L)))
      done.outcome shouldBe IdempotencyOutcome.Inserted
      done.revision shouldBe 3L
      val stored = ok(store.byJobId(Fixtures.JobId)).get
      stored.state shouldBe QueryJobState.Succeeded
      stored shouldBe Fixtures.queryJob
      fake.size(jobTable) shouldBe 1
    }

    "refuses a stale revision as CONFLICT and leaves the stored job untouched" in {
      val fake = client()
      val store = new DynamoQueryJobStore(jobTable, fake)
      val _ = ok(store.write(Fixtures.queryJobAccepted, WriteCondition.IfAbsent))
      val _ = ok(store.write(Fixtures.queryJobRunning, WriteCondition.IfRevisionMatches(1L)))
      // A second worker still holding revision 1 tries to record a failure.
      val stale = ok(
        store.write(
          Fixtures.queryJobFailed.copy(revision = 2L),
          WriteCondition.IfRevisionMatches(1L)
        )
      )
      stale.outcome shouldBe IdempotencyOutcome.Conflict
      stale.revision shouldBe 2L
      ok(store.byJobId(Fixtures.JobId)) shouldBe Some(Fixtures.queryJobRunning)
    }

    "replaying the same update after it succeeded is UNCHANGED" in {
      val fake = client()
      val store = new DynamoQueryJobStore(jobTable, fake)
      val _ = ok(store.write(Fixtures.queryJobAccepted, WriteCondition.IfAbsent))
      val _ = ok(store.write(Fixtures.queryJobRunning, WriteCondition.IfRevisionMatches(1L)))
      val again = ok(store.write(Fixtures.queryJobRunning, WriteCondition.IfRevisionMatches(1L)))
      again.outcome shouldBe IdempotencyOutcome.Unchanged
      again.revision shouldBe 2L
    }

    "refuses a transition core forbids, before any write" in {
      val fake = client()
      val store = new DynamoQueryJobStore(jobTable, fake)
      val _ = ok(store.write(Fixtures.queryJobAccepted, WriteCondition.IfAbsent))
      val _ = ok(store.write(Fixtures.queryJobRunning, WriteCondition.IfRevisionMatches(1L)))
      val _ = ok(store.write(Fixtures.queryJob, WriteCondition.IfRevisionMatches(2L)))
      val puts = fake.putCalls.get()
      // Out of a terminal state: SUCCEEDED back to RUNNING.
      val back = err(
        store.write(
          Fixtures.queryJobRunning.copy(updatedAt = "2026-11-11T09:00:05Z", revision = 4L),
          WriteCondition.IfRevisionMatches(3L)
        )
      )
      back.kind shouldBe StorageErrorKind.InvalidRequest
      back.detail should include("not a permitted transition")
      fake.putCalls.get() shouldBe puts
      ok(store.byJobId(Fixtures.JobId)) shouldBe Some(Fixtures.queryJob)
    }

    "refuses an update that changes the creation time" in {
      val fake = client()
      val store = new DynamoQueryJobStore(jobTable, fake)
      val _ = ok(store.write(Fixtures.queryJobAccepted, WriteCondition.IfAbsent))
      val error = err(
        store.write(
          Fixtures.queryJobRunning.copy(createdAt = "2026-11-11T08:59:00Z"),
          WriteCondition.IfRevisionMatches(1L)
        )
      )
      error.kind shouldBe StorageErrorKind.InvalidRequest
      fake.putCalls.get() shouldBe 1
    }

    "refuses a first write at a revision other than 1" in {
      val fake = client()
      val store = new DynamoQueryJobStore(jobTable, fake)
      err(store.write(Fixtures.queryJobRunning, WriteCondition.IfAbsent)).kind shouldBe
        StorageErrorKind.InvalidRequest
      fake.putCalls.get() shouldBe 0
    }

    "writes the time-to-live attribute exactly when the job carries one" in {
      val fake = client()
      val store = new DynamoQueryJobStore(jobTable, fake)
      val _ = ok(store.write(Fixtures.queryJobAccepted, WriteCondition.IfAbsent))
      // Fixtures.queryJobAccepted carries Some(1796000000L).
      ttlOf(fake.items(jobTable).head) shouldBe Some("1796000000")

      val other = RunIds.newJobId()
      val forever = Fixtures.queryJobAccepted.copy(jobId = other, expiresAtEpochSeconds = None)
      val _ = ok(store.write(forever, WriteCondition.IfAbsent))
      val item = fake
        .items(jobTable)
        .find(_(DynamoItems.PartitionKeyAttribute).s == other)
        .get
      item.contains(DynamoItems.TimeToLiveAttribute) shouldBe false
      ok(store.byJobId(other)) shouldBe Some(forever)
    }

    "is refused on read when the stored record fails its core validator" in {
      val fake = client()
      val store = new DynamoQueryJobStore(jobTable, fake)
      val _ = ok(store.write(Fixtures.queryJobRunning.copy(revision = 1L), WriteCondition.IfAbsent))
      // A RUNNING job must name its stage; the forged record drops it.
      forge(
        fake,
        jobTable,
        withRecord(fake.items(jobTable).head, o => { o("stage") = ujson.Null; o })
      )
      val error = err(store.byJobId(Fixtures.JobId))
      error.kind shouldBe StorageErrorKind.InvalidRequest
      error.detail should include("does not decode")
    }

    "is refused on read when its time-to-live attribute disagrees with the record" in {
      val fake = client()
      val store = new DynamoQueryJobStore(jobTable, fake)
      val _ = ok(store.write(Fixtures.queryJobAccepted, WriteCondition.IfAbsent))
      forge(
        fake,
        jobTable,
        fake
          .items(jobTable)
          .head
          .updated(DynamoItems.TimeToLiveAttribute, AttributeValue.fromN("1700000000"))
      )
      err(store.byJobId(Fixtures.JobId)).detail should include("time-to-live")
    }

    "a malformed job ID is refused without a store call" in {
      val fake = client()
      val store = new DynamoQueryJobStore(jobTable, fake)
      Vector("", "job-not-a-uuid", "../job", "job-3c9a1f0e-7b2d-4e5f-9a8b-1c2d3e4f5a6b#x", null)
        .foreach(id => err(store.byJobId(id)).kind shouldBe StorageErrorKind.InvalidRequest)
      fake.getCalls.get() shouldBe 0
    }
  }

  // ---- idempotency records -------------------------------------------------------------------------

  "an idempotency record" - {
    "is claimed once by put-if-absent and read by its key hash" in {
      val fake = client()
      val store = new DynamoIdempotencyStore(idempotencyTable, fake)
      ok(store.write(Fixtures.idempotencyRecord, WriteCondition.IfAbsent)).outcome shouldBe
        IdempotencyOutcome.Inserted
      store.byKeyHash(Fixtures.IdempotencyKeyHash) shouldBe Right(Some(Fixtures.idempotencyRecord))
    }

    "always carries its time-to-live attribute, equal to the record's stamp" in {
      val fake = client()
      val store = new DynamoIdempotencyStore(idempotencyTable, fake)
      val _ = ok(store.write(Fixtures.idempotencyRecord, WriteCondition.IfAbsent))
      // 1794474000 = 2026-11-12T09:00:00Z, as the fixture states.
      ttlOf(fake.items(idempotencyTable).head) shouldBe Some("1794474000")
      DynamoItems.TimeToLiveRequired shouldBe Set(OperationalTable.Idempotency)
    }

    "is refused on read when the stored item lost its time-to-live attribute" in {
      val fake = client()
      val store = new DynamoIdempotencyStore(idempotencyTable, fake)
      val _ = ok(store.write(Fixtures.idempotencyRecord, WriteCondition.IfAbsent))
      forge(
        fake,
        idempotencyTable,
        fake.items(idempotencyTable).head.removed(DynamoItems.TimeToLiveAttribute)
      )
      val error = err(store.byKeyHash(Fixtures.IdempotencyKeyHash))
      error.kind shouldBe StorageErrorKind.InvalidRequest
      error.detail should include("time-to-live")
    }

    "the same record offered twice is UNCHANGED, and nothing is rewritten" in {
      val fake = client()
      val store = new DynamoIdempotencyStore(idempotencyTable, fake)
      val _ = ok(store.write(Fixtures.idempotencyRecord, WriteCondition.IfAbsent))
      val again = ok(store.write(Fixtures.idempotencyRecord, WriteCondition.IfAbsent))
      again.outcome shouldBe IdempotencyOutcome.Unchanged
      again.revision shouldBe 1L
      fake.size(idempotencyTable) shouldBe 1
    }

    "the loser of a race gets CONFLICT, reads the winner's record, and replays it" in {
      val fake = client()
      val store = new DynamoIdempotencyStore(idempotencyTable, fake)
      // Both requests saw no record (decide = New) and created their own query and job.
      val winner = Fixtures.idempotencyRecord
      val loser = winner.copy(queryId = RunIds.newQueryId(), jobId = RunIds.newJobId())
      ok(store.write(winner, WriteCondition.IfAbsent)).outcome shouldBe IdempotencyOutcome.Inserted
      ok(store.write(loser, WriteCondition.IfAbsent)).outcome shouldBe IdempotencyOutcome.Conflict
      val stored = ok(store.byKeyHash(winner.keyHash))
      stored shouldBe Some(winner)
      // 1794387600 = createdAt 2026-11-11T09:00:00Z, so the record has not expired.
      IdempotencyRecord.decide(
        stored,
        loser.keyHash,
        loser.operation,
        loser.requestFingerprint,
        1794387600L
      ) shouldBe Right(IdempotencyDecision.Replay(winner))
    }

    "of many concurrent writers on one new key, exactly one is INSERTED" in {
      val fake = client()
      val store = new DynamoIdempotencyStore(idempotencyTable, fake)
      val writers = 16
      val pool = Executors.newFixedThreadPool(writers)
      val start = new CountDownLatch(1)
      try {
        val futures = (1 to writers).map { _ =>
          val record = Fixtures.idempotencyRecord
            .copy(queryId = RunIds.newQueryId(), jobId = RunIds.newJobId())
          pool.submit(racer(start, () => store.write(record, WriteCondition.IfAbsent)))
        }
        start.countDown()
        val outcomes = futures.map(f => ok(f.get(30, TimeUnit.SECONDS)).outcome)
        outcomes.count(_ == IdempotencyOutcome.Inserted) shouldBe 1
        outcomes.count(_ == IdempotencyOutcome.Conflict) shouldBe writers - 1
        fake.size(idempotencyTable) shouldBe 1
      } finally {
        val _ = pool.shutdownNow()
      }
    }

    "refuses a revision-conditional write: put-if-absent is the only write" in {
      val fake = client()
      val store = new DynamoIdempotencyStore(idempotencyTable, fake)
      err(
        store.write(Fixtures.idempotencyRecord, WriteCondition.IfRevisionMatches(1L))
      ).detail should
        include("put-if-absent is the only write")
      fake.putCalls.get() shouldBe 0
    }

    "is refused on read when the stored record fails its core validator" in {
      val fake = client()
      val store = new DynamoIdempotencyStore(idempotencyTable, fake)
      val _ = ok(store.write(Fixtures.idempotencyRecord, WriteCondition.IfAbsent))
      // expiresAtEpochSeconds equal to createdAt (1794387600) violates "must be after createdAt";
      // the control attribute is forged to match, so only the validator can refuse it.
      forge(
        fake,
        idempotencyTable,
        withRecord(
          fake.items(idempotencyTable).head,
          o => { o("expiresAtEpochSeconds") = ujson.Num(1794387600d); o }
        ).updated(DynamoItems.TimeToLiveAttribute, AttributeValue.fromN("1794387600"))
      )
      err(store.byKeyHash(Fixtures.IdempotencyKeyHash)).detail should include("does not decode")
    }

    "a raw key or a malformed key hash is refused without a store call" in {
      val fake = client()
      val store = new DynamoIdempotencyStore(idempotencyTable, fake)
      Vector("7c1d5a2e-8f3b-4a6c-9d0e-1f2a3b4c5d6e", "idk:abc", "", null).foreach(k =>
        err(store.byKeyHash(k)).kind shouldBe StorageErrorKind.InvalidRequest
      )
      fake.getCalls.get() shouldBe 0
    }
  }

  // ---- evidence index ------------------------------------------------------------------------------

  "the evidence index" - {
    "holds one entry per item of a bundle, each readable by (evidence ID, bundle ID)" in {
      val fake = client()
      val store = new DynamoEvidenceIndexStore(indexTable, fake)
      val entries = Fixtures.bundle.items.map(i =>
        EvidenceIndex(
          EvidenceIndex.family.current,
          i.evidenceId,
          Fixtures.bundle.bundleId,
          Fixtures.bundle.queryId,
          i.evidenceType,
          "2026-11-11T09:00:03Z",
          None,
          Fixtures.queryProv
        )
      )
      entries.foreach(e =>
        ok(store.write(e, WriteCondition.IfAbsent)).outcome shouldBe IdempotencyOutcome.Inserted
      )
      fake.size(indexTable) shouldBe Fixtures.bundle.items.size
      entries.foreach(e => store.entry(e.evidenceId, e.bundleId) shouldBe Right(Some(e)))
      store.entry(Fixtures.pathEvidence.evidenceId, bundleIdOf("another")) shouldBe Right(None)
      entries.foreach(e => EvidenceIndex.againstBundle(e, Fixtures.bundle) shouldBe empty)
    }

    "lists the bundles of one evidence ID in bundle-ID order, bounded by the limit" in {
      val fake = client()
      val store = new DynamoEvidenceIndexStore(indexTable, fake)
      val evidenceId = Fixtures.pathEvidence.evidenceId
      val bundles = Vector("b-1", "b-2", "b-3", "b-4", "b-5").map(bundleIdOf)
      bundles.foreach(b =>
        ok(store.write(Fixtures.evidenceIndexEntry.copy(bundleId = b), WriteCondition.IfAbsent))
      )
      // An entry of another evidence ID is in another partition and never listed.
      val _ = ok(
        store.write(
          Fixtures.evidenceIndexEntry.copy(evidenceId = evidenceIdOf("other")),
          WriteCondition.IfAbsent
        )
      )
      ok(store.bundlesOf(evidenceId, 10)).map(_.bundleId) shouldBe bundles.sorted
      ok(store.bundlesOf(evidenceId, 2)).map(_.bundleId) shouldBe bundles.sorted.take(2)
      ok(store.bundlesOf(evidenceId, 2)).size shouldBe 2
      ok(store.bundlesOf(evidenceIdOf("absent"), 10)) shouldBe empty
    }

    "refuses a limit outside [1, MaxQueryLimit] and a malformed ID without a store call" in {
      val fake = client()
      val store = new DynamoEvidenceIndexStore(indexTable, fake)
      val evidenceId = Fixtures.pathEvidence.evidenceId
      err(store.bundlesOf(evidenceId, 0)).kind shouldBe StorageErrorKind.InvalidRequest
      err(store.bundlesOf(evidenceId, -1)).kind shouldBe StorageErrorKind.InvalidRequest
      err(store.bundlesOf(evidenceId, OperationalStorePort.MaxQueryLimit + 1)).kind shouldBe
        StorageErrorKind.InvalidRequest
      err(store.bundlesOf("ev:../../etc", 10)).kind shouldBe StorageErrorKind.InvalidRequest
      err(store.entry(evidenceId, "evb:short")).kind shouldBe StorageErrorKind.InvalidRequest
      err(store.entry(null, Fixtures.bundle.bundleId)).kind shouldBe StorageErrorKind.InvalidRequest
      fake.queryCalls.get() shouldBe 0
      fake.getCalls.get() shouldBe 0
      ok(store.bundlesOf(evidenceId, OperationalStorePort.MaxQueryLimit)) shouldBe empty
    }

    "is immutable: the same entry is UNCHANGED, another content is CONFLICT" in {
      val fake = client()
      val store = new DynamoEvidenceIndexStore(indexTable, fake)
      val entry = Fixtures.evidenceIndexEntry
      val _ = ok(store.write(entry, WriteCondition.IfAbsent))
      ok(store.write(entry, WriteCondition.IfAbsent)).outcome shouldBe IdempotencyOutcome.Unchanged
      ok(
        store.write(entry.copy(indexedAt = "2026-11-11T10:00:00Z"), WriteCondition.IfAbsent)
      ).outcome shouldBe IdempotencyOutcome.Conflict
      ok(store.entry(entry.evidenceId, entry.bundleId)) shouldBe Some(entry)
      err(store.write(entry, WriteCondition.IfRevisionMatches(1L))).kind shouldBe
        StorageErrorKind.InvalidRequest
    }

    "writes the time-to-live attribute exactly when the entry carries one" in {
      val fake = client()
      val store = new DynamoEvidenceIndexStore(indexTable, fake)
      val _ = ok(store.write(Fixtures.evidenceIndexEntry, WriteCondition.IfAbsent))
      fake.items(indexTable).head.contains(DynamoItems.TimeToLiveAttribute) shouldBe false
      val expiring = Fixtures.evidenceIndexEntry.copy(
        bundleId = bundleIdOf("expiring"),
        expiresAtEpochSeconds = Some(1796000000L)
      )
      val _ = ok(store.write(expiring, WriteCondition.IfAbsent))
      val item =
        fake.items(indexTable).find(_(DynamoItems.SortKeyAttribute).s == expiring.bundleId).get
      ttlOf(item) shouldBe Some("1796000000")
      ok(store.entry(expiring.evidenceId, expiring.bundleId)) shouldBe Some(expiring)
    }

    "refuses a stored item that sits under a key that is not its record's" in {
      val fake = client()
      val store = new DynamoEvidenceIndexStore(indexTable, fake)
      val _ = ok(store.write(Fixtures.evidenceIndexEntry, WriteCondition.IfAbsent))
      val misplaced = evidenceIdOf("misplaced")
      forge(
        fake,
        indexTable,
        fake
          .items(indexTable)
          .head
          .updated(DynamoItems.PartitionKeyAttribute, AttributeValue.fromS(misplaced))
      )
      err(store.bundlesOf(misplaced, 10)).detail should include("key")
      err(store.entry(misplaced, Fixtures.bundle.bundleId)).kind shouldBe
        StorageErrorKind.InvalidRequest
      // The correctly placed original is still readable.
      ok(store.bundlesOf(Fixtures.pathEvidence.evidenceId, 10)) shouldBe
        Vector(Fixtures.evidenceIndexEntry)
    }

    "refuses a stored item whose record fails its core validator" in {
      val fake = client()
      val store = new DynamoEvidenceIndexStore(indexTable, fake)
      val _ = ok(store.write(Fixtures.evidenceIndexEntry, WriteCondition.IfAbsent))
      forge(
        fake,
        indexTable,
        withRecord(fake.items(indexTable).head, o => { o("queryId") = ujson.Str("qry-x"); o })
      )
      err(store.bundlesOf(Fixtures.pathEvidence.evidenceId, 10)).detail should
        include("does not decode")
    }
  }

  // ---- the local client and the composition --------------------------------------------------------

  "the local client" - {
    "backs one store per operational table, named from the configuration file" in {
      val path =
        new File(getClass.getResource("/config/scholarchain-test.conf").toURI).getAbsolutePath
      val config = ScholarChainConfigLoader
        .load(Map(ScholarChainConfigLoader.ConfigFileEnv -> path), Map.empty)
        .fold(e => fail(e.message), identity)
      val stores = DynamoOperationalStores.all(new LocalDynamoDbClient, config)
      stores.keySet shouldBe OperationalTable.values.toSet
      stores.values.foreach(s => OperationalStorePort.keyDesignMatchesTable(s) shouldBe empty)
      // The names as the test configuration file spells them.
      stores(OperationalTable.QueryJob).tableName shouldBe "test-query-job"
      stores(OperationalTable.Idempotency).tableName shouldBe "test-idempotency"
      stores(OperationalTable.EvidenceIndex).tableName shouldBe "test-evidence-index"
      stores(OperationalTable.QuerySession).tableName shouldBe "test-query-session"
      stores.foreach((table, store) => store.table shouldBe table)
    }

    "runs the same conditional semantics as the fake" in {
      val local = new LocalDynamoDbClient
      val jobs = new DynamoQueryJobStore(jobTable, local)
      val keys = new DynamoIdempotencyStore(idempotencyTable, local)
      val index = new DynamoEvidenceIndexStore(indexTable, local)
      ok(jobs.write(Fixtures.queryJobAccepted, WriteCondition.IfAbsent)).outcome shouldBe
        IdempotencyOutcome.Inserted
      ok(
        jobs.write(Fixtures.queryJobRunning, WriteCondition.IfRevisionMatches(1L))
      ).revision shouldBe
        2L
      ok(
        jobs.write(
          Fixtures.queryJobFailed.copy(revision = 2L),
          WriteCondition.IfRevisionMatches(1L)
        )
      ).outcome shouldBe IdempotencyOutcome.Conflict
      ok(jobs.byJobId(Fixtures.JobId)) shouldBe Some(Fixtures.queryJobRunning)

      ok(keys.write(Fixtures.idempotencyRecord, WriteCondition.IfAbsent)).outcome shouldBe
        IdempotencyOutcome.Inserted
      ok(
        keys.write(
          Fixtures.idempotencyRecord.copy(jobId = RunIds.newJobId()),
          WriteCondition.IfAbsent
        )
      ).outcome shouldBe IdempotencyOutcome.Conflict
      ok(keys.byKeyHash(Fixtures.IdempotencyKeyHash)) shouldBe Some(Fixtures.idempotencyRecord)

      val _ = ok(index.write(Fixtures.evidenceIndexEntry, WriteCondition.IfAbsent))
      ok(index.bundlesOf(Fixtures.pathEvidence.evidenceId, 5)) shouldBe
        Vector(Fixtures.evidenceIndexEntry)
      local.size(jobTable) shouldBe 1
      local.size(idempotencyTable) shouldBe 1
      local.size(indexTable) shouldBe 1
    }

    "decides a concurrent put-if-absent race exactly once" in {
      val local = new LocalDynamoDbClient
      val store = new DynamoIdempotencyStore(idempotencyTable, local)
      val writers = 16
      val pool = Executors.newFixedThreadPool(writers)
      val start = new CountDownLatch(1)
      try {
        val futures = (1 to writers).map { _ =>
          val record = Fixtures.idempotencyRecord.copy(jobId = RunIds.newJobId())
          pool.submit(racer(start, () => store.write(record, WriteCondition.IfAbsent)))
        }
        start.countDown()
        val outcomes = futures.map(f => ok(f.get(30, TimeUnit.SECONDS)).outcome)
        outcomes.count(_ == IdempotencyOutcome.Inserted) shouldBe 1
        outcomes.count(_ == IdempotencyOutcome.Conflict) shouldBe writers - 1
        local.size(idempotencyTable) shouldBe 1
      } finally {
        val _ = pool.shutdownNow()
      }
    }

    "refuses an unconditional put, an unknown condition, and a delete" in {
      val local = new LocalDynamoDbClient
      val item = Map(
        DynamoItems.PartitionKeyAttribute -> AttributeValue.fromS("k"),
        DynamoItems.RecordAttribute -> AttributeValue.fromS("v")
      ).asJava
      an[IllegalArgumentException] should be thrownBy
        local.putItem(PutItemRequest.builder.tableName("t-local").item(item).build)
      an[IllegalArgumentException] should be thrownBy
        local.putItem(
          PutItemRequest.builder
            .tableName("t-local")
            .item(item)
            .conditionExpression("attribute_exists(pk)")
            .build
        )
      an[UnsupportedOperationException] should be thrownBy
        local.deleteItem(
          DeleteItemRequest.builder
            .tableName("t-local")
            .key(Map(DynamoItems.PartitionKeyAttribute -> AttributeValue.fromS("k")).asJava)
            .build
        )
      local.size("t-local") shouldBe 0
    }
  }
}
