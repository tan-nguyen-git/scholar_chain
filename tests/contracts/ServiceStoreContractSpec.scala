package scholarchain.contracts

import java.util.concurrent.{CountDownLatch, Executors, TimeUnit}

import scala.jdk.CollectionConverters.*

import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.scalatest.funsuite.AnyFunSuite
import software.amazon.awssdk.services.dynamodb.DynamoDbClient
import software.amazon.awssdk.services.dynamodb.model.{AttributeValue, PutItemRequest}

import scholarchain.core.ids.{IdKind, StableIds}
import scholarchain.core.model.*
import scholarchain.core.ports.*
import scholarchain.endtoend.{ServiceRouteSupport, ServiceWorlds}
import scholarchain.endtoend.RuntimeWorlds.{Known, queryId}
import scholarchain.rag.runtime.{
  CollaborationWorkflow,
  LocalRuleModel,
  RuntimeClock,
  RuntimePorts,
  RuntimeProvenance
}
import scholarchain.services.api.EvidenceResponse
import scholarchain.storage.dynamodb.*
import scholarchain.storage.fakes.FakeDynamoDbClient
import upickle.default.read

/**
 * PRODUCER AND CONSUMER AGREEMENT FOR THE PHASE 10 RECORDS (stage S12, Phase 10 step f): core's
 * contracts (`QueryJob.transitionErrors`, `IdempotencyRecord.decide`,
 * `EvidenceIndex.againstBundle`) against storage's DynamoDB adapters on BOTH in-memory clients
 * (storage's test fake and the main-scope `LocalDynamoDbClient` the local services run on), and
 * rag's evidence-index writes against the services evidence route.
 *
 * The expected transition table is written here from the decided rule (core QueryJobState doc):
 * ACCEPTED -> RUNNING, SUCCEEDED, FAILED; RUNNING -> RUNNING, SUCCEEDED, FAILED; nothing out of a
 * terminal state. The adapter must accept exactly those updates, and core must agree.
 */
final class ServiceStoreContractSpec extends AnyFunSuite with ServiceRouteSupport {
  private val K = Known.K

  private def clients: Vector[(String, () => DynamoDbClient)] =
    Vector(
      "FakeDynamoDbClient" -> (() => new FakeDynamoDbClient()),
      "LocalDynamoDbClient" -> (() => new LocalDynamoDbClient())
    )

  private def prov(qid: String): Provenance =
    RuntimeProvenance
      .runtime(Known.config, qid, Vector.empty, "tests.store-contract", "v1")
      .fold(e => fail(e), identity)

  // ---- QueryJob ----------------------------------------------------------------------------------

  private val T0 = "2026-11-11T10:00:00Z"
  private val T1 = "2026-11-11T10:00:01Z"
  private val T2 = "2026-11-11T10:00:02Z"
  private val Deadline = "2026-11-11T10:02:00Z"

  private def job(state: QueryJobState, revision: Long, updatedAt: String, n: Int = 1): QueryJob = {
    val qid = queryId(90_000 + n)
    val base = QueryJob(
      QueryJob.family.current,
      f"job-00000000-0000-4000-8000-$n%012d",
      qid,
      QueryJobState.Accepted,
      None,
      T0,
      updatedAt,
      Deadline,
      None,
      None,
      None,
      Some(1_900_000_000L),
      revision,
      prov(qid)
    )
    state match {
      case QueryJobState.Accepted => base
      case QueryJobState.Running =>
        base.copy(state = QueryJobState.Running, stage = Some(AgentRole.QueryPlanner))
      case QueryJobState.Succeeded =>
        base.copy(
          state = QueryJobState.Succeeded,
          stage = Some(AgentRole.Audit),
          completedAt = Some(updatedAt),
          result = Some(QueryJobResult(QueryOutcome.AbstainedEvidence, None, None, None, None))
        )
      case QueryJobState.Failed =>
        base.copy(
          state = QueryJobState.Failed,
          stage = Some(AgentRole.QueryPlanner),
          completedAt = Some(updatedAt),
          error = Some(QueryJobError(QueryJobErrorCode.TimedOut, "The job passed its deadline"))
        )
    }
  }

  /** The decided transition table, written from the rule, not read from `canMoveTo`. */
  private val Allowed: Set[(QueryJobState, QueryJobState)] = {
    import QueryJobState.*
    Set(
      Accepted -> Running,
      Accepted -> Succeeded,
      Accepted -> Failed,
      Running -> Running,
      Running -> Succeeded,
      Running -> Failed
    )
  }

  test(
    "QueryJob: the adapter accepts exactly the decided transitions, and core agrees, on both clients"
  ) {
    clients.foreach { (name, make) =>
      QueryJobState.values.foreach { from =>
        QueryJobState.values.foreach { to =>
          val store = new DynamoQueryJobStore("contract-query-job", make())
          val previous = job(from, 1L, T1)
          val next = job(to, 2L, T2)
          withClue(s"$name ${from.wire} -> ${to.wire}: ") {
            store.write(previous, WriteCondition.IfAbsent).map(_.outcome) shouldBe
              Right(IdempotencyOutcome.Inserted)
            val decided = Allowed.contains(from -> to)
            QueryJob.transitionErrors(previous, next).isEmpty shouldBe decided
            val written = store.write(next, WriteCondition.IfRevisionMatches(1L))
            written.map(_.outcome) == Right(IdempotencyOutcome.Inserted) shouldBe decided
            store.byJobId(previous.jobId) shouldBe Right(Some(if (decided) next else previous))
          }
        }
      }
    }
  }

  test(
    "QueryJob: a lost update is a CONFLICT; a skipped revision or a changed identity is refused"
  ) {
    clients.foreach { (name, make) =>
      withClue(name) {
        val store = new DynamoQueryJobStore("contract-query-job", make())
        val accepted = job(QueryJobState.Accepted, 1L, T0)
        store.write(accepted, WriteCondition.IfAbsent).map(_.outcome) shouldBe Right(
          IdempotencyOutcome.Inserted
        )
        // The same item again: UNCHANGED; another item under the key: CONFLICT; nothing overwritten.
        store.write(accepted, WriteCondition.IfAbsent).map(_.outcome) shouldBe Right(
          IdempotencyOutcome.Unchanged
        )
        store
          .write(job(QueryJobState.Running, 1L, T1), WriteCondition.IfAbsent)
          .map(_.outcome) shouldBe
          Right(IdempotencyOutcome.Conflict)
        val running = job(QueryJobState.Running, 2L, T1)
        store.write(running, WriteCondition.IfRevisionMatches(1L)).map(_.outcome) shouldBe
          Right(IdempotencyOutcome.Inserted)
        // A second writer still holding revision 1: its update is lost, as a CONFLICT.
        val stale = job(QueryJobState.Failed, 2L, T2)
        store.write(stale, WriteCondition.IfRevisionMatches(1L)).map(_.outcome) shouldBe
          Right(IdempotencyOutcome.Conflict)
        // Skipping a revision, and changing createdAt, are refused before any write.
        store
          .write(job(QueryJobState.Succeeded, 4L, T2), WriteCondition.IfRevisionMatches(2L))
          .isLeft shouldBe true
        store
          .write(
            job(QueryJobState.Succeeded, 3L, T2).copy(createdAt = T1),
            WriteCondition.IfRevisionMatches(2L)
          )
          .isLeft shouldBe true
        // Going back in time is refused too.
        store
          .write(
            job(QueryJobState.Running, 3L, T0).copy(stage = Some(AgentRole.Audit)),
            WriteCondition.IfRevisionMatches(2L)
          )
          .isLeft shouldBe true
        store.byJobId(accepted.jobId) shouldBe Right(Some(running))
      }
    }
  }

  // ---- IdempotencyRecord -------------------------------------------------------------------------

  test(
    "IdempotencyRecord: eight racing put-if-absent writes of one key admit exactly one; decide agrees"
  ) {
    clients.foreach { (name, make) =>
      withClue(name) {
        val store = new DynamoIdempotencyStore("contract-idempotency", make())
        val key = java.util.UUID.randomUUID().toString
        val keyHash = StableIds
          .idempotencyKeyHash(IdempotentOperation.SubmitQuery.wire, "query-client", key)
          .fold(e => fail(e.toString), identity)
        IdKind.IdempotencyKey.isValid(keyHash) shouldBe true
        keyHash should not include key
        val records = (1 to 8).toVector.map { i =>
          val qid = queryId(91_000 + i)
          IdempotencyRecord(
            IdempotencyRecord.family.current,
            keyHash,
            IdempotentOperation.SubmitQuery,
            IdempotencyRecord.fingerprintOf(ujson.Obj("question" -> s"question $i")),
            qid,
            f"job-00000000-0000-4000-8000-${91_000 + i}%012d",
            T0,
            1_900_000_000L,
            prov(qid)
          )
        }
        val pool = Executors.newFixedThreadPool(8)
        val go = new CountDownLatch(1)
        val futures = records.map(r =>
          pool.submit(new java.util.concurrent.Callable[StorageResult[WriteResult]] {
            def call(): StorageResult[WriteResult] = {
              go.await()
              store.write(r, WriteCondition.IfAbsent)
            }
          })
        )
        go.countDown()
        val outcomes = futures.map(
          _.get(10, TimeUnit.SECONDS).map(_.outcome).fold(e => fail(e.render), identity)
        )
        pool.shutdown()
        outcomes.count(_ == IdempotencyOutcome.Inserted) shouldBe 1
        outcomes.count(_ == IdempotencyOutcome.Conflict) shouldBe 7
        val winner = records(outcomes.indexOf(IdempotencyOutcome.Inserted))
        val stored = store.byKeyHash(keyHash).fold(e => fail(e.render), identity)
        stored shouldBe Some(winner)
        // decide, from the stored record, at times before and at expiry.
        val now = 1_800_000_000L
        val op = IdempotentOperation.SubmitQuery
        IdempotencyRecord.decide(None, keyHash, op, winner.requestFingerprint, now) shouldBe
          Right(IdempotencyDecision.New)
        IdempotencyRecord.decide(stored, keyHash, op, winner.requestFingerprint, now) shouldBe
          Right(IdempotencyDecision.Replay(winner))
        records.filterNot(_ == winner).foreach { loser =>
          IdempotencyRecord.decide(stored, keyHash, op, loser.requestFingerprint, now) shouldBe
            Right(IdempotencyDecision.Mismatch(winner))
        }
        IdempotencyRecord.decide(
          stored,
          keyHash,
          op,
          winner.requestFingerprint,
          winner.expiresAtEpochSeconds
        ) shouldBe
          Right(IdempotencyDecision.Expired(winner))
        IdempotencyRecord
          .decide(stored, "idk:" + "1" * 64, op, winner.requestFingerprint, now)
          .isLeft shouldBe true
        // The same record again is UNCHANGED; the table is immutable (no revisioned update).
        store.write(winner, WriteCondition.IfAbsent).map(_.outcome) shouldBe Right(
          IdempotencyOutcome.Unchanged
        )
        store.write(winner, WriteCondition.IfRevisionMatches(1L)).isLeft shouldBe true
        // Key order and spacing do not change a fingerprint; a value does.
        IdempotencyRecord.fingerprintOf(ujson.read("""{"mode":"AUTO","question":"q"}""")) shouldBe
          IdempotencyRecord.fingerprintOf(ujson.read("""{ "question" : "q", "mode" : "AUTO" }"""))
        IdempotencyRecord.fingerprintOf(ujson.read("""{"question":"q"}""")) should not be
          IdempotencyRecord.fingerprintOf(ujson.read("""{"question":"Q"}"""))
      }
    }
  }

  // ---- EvidenceIndex -----------------------------------------------------------------------------

  /** A rag workflow over the known graph whose stores use the services' table names on `client`. */
  private def ragRun(client: DynamoDbClient, n: Int, question: String) = {
    val w = Known.world()
    val d = ServiceWorlds.baseConfig.dynamodb
    val index = new DynamoEvidenceIndexStore(d.evidenceIndexTable, client)
    val bundles = new DynamoEvidenceBundleStore(d.evidenceBundleTable, client)
    val ports = RuntimePorts(
      w.graph,
      w.directory,
      w.semantic.map(_.vectors),
      w.semantic.map(_.embedder),
      w.semantic.map(_.texts),
      Some(w.stores.objects),
      Some(bundles),
      Some(new DynamoQuerySessionStore(d.querySessionTable, client)),
      Some(index)
    )
    val r = new CollaborationWorkflow(
      ports,
      Known.config,
      new LocalRuleModel(),
      new RuntimeClock.Stepping(1_700_000_000_000L, 1L)
    )
      .run(queryId(n), question)
      .fold(e => fail(e), identity)
    (r, index, bundles)
  }

  test(
    "EvidenceIndex: rag writes one entry per bundle item; each checks against the stored bundle"
  ) {
    clients.foreach { (name, make) =>
      withClue(name) {
        val (r, index, bundles) =
          ragRun(make(), 92_001, "What is the shortest path between Mira Okafor and Lena Fischer?")
        r.outcome shouldBe QueryOutcome.Answered
        r.auditWrite.indexPersisted shouldBe true
        val bundle = bundles.byBundleId(r.evidence.get.bundle.bundleId).toOption.flatten.get
        bundle shouldBe r.evidence.get.bundle
        bundle.items.foreach { item =>
          val entries = index.bundlesOf(item.evidenceId, 10).fold(e => fail(e.render), identity)
          entries.map(_.bundleId) shouldBe Vector(bundle.bundleId)
          val e = entries.head
          (e.evidenceId, e.queryId, e.evidenceType) shouldBe (
            item.evidenceId,
            bundle.queryId,
            item.evidenceType
          )
          EvidenceIndex.againstBundle(e, bundle) shouldBe empty
          index.entry(item.evidenceId, bundle.bundleId) shouldBe Right(Some(e))
          // A tampered entry fails the check: another type, another bundle, another query.
          val other = EvidenceType.values.find(_ != item.evidenceType).get
          EvidenceIndex.againstBundle(e.copy(evidenceType = other), bundle) should not be empty
          EvidenceIndex.againstBundle(
            e.copy(bundleId = "evb:" + "9" * 64),
            bundle
          ) should not be empty
          EvidenceIndex.againstBundle(e.copy(queryId = queryId(99_999)), bundle) should not be empty
          EvidenceIndex.againstBundle(
            e.copy(evidenceId = "ev:" + "9" * 64),
            bundle
          ) should not be empty
        }
        // The entries core derives from the bundle name the same items.
        EvidenceIndex
          .entriesOf(bundle, T0, None, prov(bundle.queryId))
          .fold(e => fail(e.message), identity)
          .map(e => (e.evidenceId, e.bundleId, e.evidenceType)) shouldBe
          bundle.items.map(i => (i.evidenceId, bundle.bundleId, i.evidenceType))
      }
    }
  }

  test(
    "EvidenceIndex: bundlesOf is bounded by its limit, and a limit outside [1, max] is refused"
  ) {
    clients.foreach { (name, make) =>
      withClue(name) {
        val index = new DynamoEvidenceIndexStore("contract-evidence-index", make())
        val ev = "ev:" + "7" * 64
        (1 to 5).foreach { i =>
          val qid = queryId(93_000 + i)
          index
            .write(
              EvidenceIndex(
                EvidenceIndex.family.current,
                ev,
                f"evb:$i%064x",
                qid,
                EvidenceType.Metric,
                T0,
                None,
                prov(qid)
              ),
              WriteCondition.IfAbsent
            )
            .map(_.outcome) shouldBe Right(IdempotencyOutcome.Inserted)
        }
        index.bundlesOf(ev, 3).map(_.size) shouldBe Right(3)
        index.bundlesOf(ev, 10).map(_.size) shouldBe Right(5)
        index.bundlesOf(ev, 0).isLeft shouldBe true
        index.bundlesOf(ev, OperationalStorePort.MaxQueryLimit + 1).isLeft shouldBe true
        index.bundlesOf("not-an-evidence-id", 3).isLeft shouldBe true
      }
    }
  }

  test("rag's index writes are read by the services evidence route, item for item") {
    val shared = new FakeDynamoDbClient()
    val (r, _, _) = ragRun(shared, 92_101, "How many distinct coauthors does Priya Raman have?")
    r.outcome shouldBe QueryOutcome.Answered
    val bundle = r.evidence.get.bundle
    // A services composition over the SAME DynamoDB client, built after the workflow finished.
    val h = open(ServiceWorlds.known(dynamoClient = Some(shared)))
    bundle.items.foreach { item =>
      Get(s"/v1/evidence/${item.evidenceId}")
        .withHeaders(readAuth) ~> h.composition.routes.route ~> check {
        withClue(item.evidenceId)(status shouldBe StatusCodes.OK)
        val e = read[EvidenceResponse](responseAs[String])
        e.evidenceId shouldBe item.evidenceId
        e.evidenceType shouldBe item.evidenceType.wire
        e.anchorId shouldBe item.anchorId
        e.sourceVersion shouldBe item.sourceVersion
        e.ordinal shouldBe item.ordinal
        e.contentHash shouldBe item.contentHash
        e.score shouldBe item.score
        e.workIds shouldBe item.workIds
        e.graphPath shouldBe item.graphPath
        e.textPointer shouldBe item.textUri
        e.provenance shouldBe item.provenance
        e.sourceRecords shouldBe item.provenance.sources
        e.bundleId shouldBe bundle.bundleId
        e.queryId shouldBe bundle.queryId
        // The stored text whole when within the bound (4000), never a cut excerpt.
        item.text.foreach { t =>
          if (t.length <= h.composition.settings.maxEvidenceTextChars)
            e.supportingContent shouldBe Some(t)
          else {
            e.supportingContent shouldBe None
            e.supportingContentOmitted shouldBe true
          }
        }
      }
    }
  }

  // ---- the read-back check of the Phase 7 stores -----------------------------------------------

  test("a Phase 7 store refuses an item planted under another record's key (read-back check)") {
    val client = new FakeDynamoDbClient()
    val (a, _, bundles) =
      ragRun(client, 94_001, "How many distinct coauthors does Priya Raman have?")
    val (b, _, _) = ragRun(client, 94_002, "How many distinct coauthors does Kenji Watanabe have?")
    val d = ServiceWorlds.baseConfig.dynamodb
    val sessions = new DynamoQuerySessionStore(d.querySessionTable, client)
    val D = DynamoItems
    def recordOf(i: Map[String, AttributeValue]): ujson.Value =
      D.fromAttribute(i(D.RecordAttribute)).get
    def plant(table: String, isA: ujson.Value => Boolean, isB: ujson.Value => Boolean): Unit = {
      val items = client.items(table)
      val itemA = items.find(i => isA(recordOf(i))).getOrElse(fail(s"no A item in $table"))
      val itemB = items.find(i => isB(recordOf(i))).getOrElse(fail(s"no B item in $table"))
      val planted = itemA ++ Vector(D.PartitionKeyAttribute, D.SortKeyAttribute).flatMap(k =>
        itemB.get(k).map(k -> _)
      )
      val _ = client.putItem(PutItemRequest.builder().tableName(table).item(planted.asJava).build())
    }
    val qa = a.audit.queryId
    val qb = b.audit.queryId
    sessions.byQueryId(qb).map(_.map(_.queryId)) shouldBe Right(Some(qb))
    plant(d.querySessionTable, _("queryId").str == qa, _("queryId").str == qb)
    withClue("a session item holding another query's record: ")(
      sessions.byQueryId(qb).isLeft shouldBe true
    )
    sessions.byQueryId(qa).map(_.map(_.queryId)) shouldBe Right(Some(qa))
    val ba = a.evidence.get.bundle.bundleId
    val bb = b.evidence.get.bundle.bundleId
    plant(d.evidenceBundleTable, _("bundleId").str == ba, _("bundleId").str == bb)
    withClue("a bundle item holding another bundle: ")(bundles.byBundleId(bb).isLeft shouldBe true)
    // The services evidence route over these stores reports the planted bundle as unavailable or
    // missing, never another bundle's item.
    val h = open(ServiceWorlds.known(dynamoClient = Some(client)))
    b.evidence.get.bundle.items
      .filterNot(i => a.evidence.get.bundle.items.exists(_.evidenceId == i.evidenceId))
      .foreach { item =>
        Get(s"/v1/evidence/${item.evidenceId}")
          .withHeaders(readAuth) ~> h.composition.routes.route ~> check {
          withClue(item.evidenceId)(status should not be StatusCodes.OK)
          typedError(h)
        }
      }
    K.R4 should not be empty
  }
}
