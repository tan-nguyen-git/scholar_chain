package scholarchain.storage.s3

import java.util.concurrent.{CountDownLatch, Executors, TimeUnit}

import scala.concurrent.duration.*
import scala.concurrent.{Await, ExecutionContext, Future}

import org.scalatest.freespec.AnyFreeSpec
import org.scalatest.matchers.should.Matchers
import scholarchain.core.Fixtures
import scholarchain.core.model.{IdempotencyOutcome, SourceRef, SourceType}
import scholarchain.core.ports.*
import software.amazon.awssdk.core.sync.RequestBody
import software.amazon.awssdk.services.s3.model.{
  DeleteObjectRequest,
  DeleteObjectsRequest,
  PutObjectRequest
}

/**
 * The main-scope in-memory object store (Phase 10, step c2): the same port contract cases as the
 * [[S3ObjectStore]] over the test fake, the cap on provenance metadata, put-if-absent under
 * concurrent writers, and no delete.
 */
final class LocalObjectStoreSpec extends AnyFreeSpec with Matchers {
  private val bucket = "scholarchain-runtime"

  private def content(text: String): ObjectContent = ObjectContent.utf8(text).toOption.get

  private def request(key: String, text: String, ifAbsentOnly: Boolean = true): ObjectPutRequest =
    ObjectPutRequest(
      ObjectRef(bucket, key),
      content(text),
      "application/json",
      Fixtures.loadProv,
      ifAbsentOnly
    )

  "a stored object is returned with its bytes, its hash and its provenance unchanged" in {
    val store = new LocalObjectStore
    val put = store.put(request("reports/v1/a.json", "{\"a\":1}")).toOption.get
    put.outcome shouldBe IdempotencyOutcome.Inserted
    put.version.versionId.isDefined shouldBe true
    val stored = store.get(ObjectRef(bucket, "reports/v1/a.json"), None).toOption.get
    stored.content.utf8 shouldBe "{\"a\":1}"
    stored.provenance shouldBe Fixtures.loadProv
    stored.version.contentHash shouldBe put.version.contentHash
    stored.version.contentHash shouldBe content("{\"a\":1}").contentHash
    stored.version.sizeBytes shouldBe 7L
  }

  "writing the same content twice writes once and reports UNCHANGED" in {
    val store = new LocalObjectStore
    val first = store.put(request("reports/v1/b.json", "same")).toOption.get
    val second = store.put(request("reports/v1/b.json", "same")).toOption.get
    first.outcome shouldBe IdempotencyOutcome.Inserted
    second.outcome shouldBe IdempotencyOutcome.Unchanged
    second.version shouldBe first.version
    store.versionCount(bucket) shouldBe 1
  }

  "a present key with other content is a CONFLICT and the stored object is untouched" in {
    val store = new LocalObjectStore
    val first = store.put(request("reports/v1/c.json", "first")).toOption.get
    val conflict = store.put(request("reports/v1/c.json", "second")).toOption.get
    conflict.outcome shouldBe IdempotencyOutcome.Conflict
    conflict.version shouldBe first.version
    store.versionCount(bucket) shouldBe 1
    store.get(ObjectRef(bucket, "reports/v1/c.json"), None).toOption.get.content.utf8 shouldBe
      "first"
  }

  "a put that may overwrite adds a version and keeps the earlier one readable" in {
    val store = new LocalObjectStore
    val first = store.put(request("logs/v1/d.txt", "first", ifAbsentOnly = false)).toOption.get
    val second = store.put(request("logs/v1/d.txt", "second", ifAbsentOnly = false)).toOption.get
    second.outcome shouldBe IdempotencyOutcome.Inserted
    store.versionCount(bucket) shouldBe 2
    val ref = ObjectRef(bucket, "logs/v1/d.txt")
    store.get(ref, None).toOption.get.content.utf8 shouldBe "second"
    store.get(ref, first.version.versionId).toOption.get.content.utf8 shouldBe "first"
    store.exists(ref, first.version.versionId) shouldBe Right(true)
    store.exists(ref, Some("local-999")) shouldBe Right(false)
  }

  "a missing object is NOT_FOUND and exists answers false" in {
    val store = new LocalObjectStore
    val ref = ObjectRef(bucket, "reports/v1/missing.json")
    store.get(ref, None).left.toOption.get.kind shouldBe StorageErrorKind.NotFound
    store.exists(ref, None) shouldBe Right(false)
  }

  "a provenance too large for object metadata is refused with the same reason as S3ObjectStore" in {
    val store = new LocalObjectStore
    val many = (0 until 60).toVector.map(i =>
      SourceRef(SourceType.Dblp, "dblp", "2026-11-01", s"conf/example/Record$i")
    )
    val heavy = Fixtures.loadProv.copy(sources = many)
    val error = store
      .put(
        ObjectPutRequest(
          ObjectRef(bucket, "reports/v1/heavy.json"),
          content("{}"),
          "application/json",
          heavy,
          ifAbsentOnly = true
        )
      )
      .left
      .toOption
      .get
    error.kind shouldBe StorageErrorKind.InvalidRequest
    error.detail should include("metadata characters")
    error.detail should include(S3ObjectStore.MaxProvenanceMetadataChars.toString)
    store.versionCount(bucket) shouldBe 0
  }

  "a malformed put request is refused before anything is stored" in {
    val store = new LocalObjectStore
    store
      .put(request("reports/v1/e.json", "x").copy(contentType = "not a media type"))
      .left
      .toOption
      .get
      .kind shouldBe StorageErrorKind.InvalidRequest
    store.versionCount(bucket) shouldBe 0
  }

  "a listing is bounded, pages in key order, and refuses a page beyond the port maximum" in {
    val store = new LocalObjectStore
    (0 until 5).foreach(i =>
      store.put(request(f"curated/v1/part-$i%05d.jsonl", s"row$i")).toOption.get
    )
    val first = store.list(bucket, "curated/v1/", 2, None).toOption.get
    first.objects.map(_.ref.objectKey) shouldBe
      Vector("curated/v1/part-00000.jsonl", "curated/v1/part-00001.jsonl")
    val second = store.list(bucket, "curated/v1/", 2, first.nextContinuationToken).toOption.get
    second.objects.map(_.ref.objectKey) shouldBe
      Vector("curated/v1/part-00002.jsonl", "curated/v1/part-00003.jsonl")
    val third = store.list(bucket, "curated/v1/", 2, second.nextContinuationToken).toOption.get
    third.objects.map(_.ref.objectKey) shouldBe Vector("curated/v1/part-00004.jsonl")
    third.nextContinuationToken shouldBe None
    store.list(bucket, "curated/", 0, None).isLeft shouldBe true
    store.list(bucket, "curated/", ObjectStorePort.MaxKeysPerPage + 1, None).isLeft shouldBe true
  }

  "concurrent put-if-absent writers of one key see exactly one INSERTED" - {
    def race(texts: Int => String): Vector[IdempotencyOutcome] = {
      val store = new LocalObjectStore
      val writers = 16
      val pool = Executors.newFixedThreadPool(writers)
      try {
        given ExecutionContext = ExecutionContext.fromExecutor(pool)
        val start = new CountDownLatch(1)
        val futures = (0 until writers).toVector.map(i =>
          Future {
            start.await(5, TimeUnit.SECONDS)
            store.put(request("query-audit/v1/race.json", texts(i))).toOption.get.outcome
          }
        )
        start.countDown()
        val outcomes = Await.result(Future.sequence(futures), 30.seconds)
        store.versionCount(bucket) shouldBe 1
        outcomes
      } finally {
        val _ = pool.shutdownNow()
      }
    }

    "with different content: one INSERTED, every other writer a CONFLICT" in {
      val outcomes = race(i => s"writer-$i")
      outcomes.count(_ == IdempotencyOutcome.Inserted) shouldBe 1
      outcomes.count(_ == IdempotencyOutcome.Conflict) shouldBe outcomes.size - 1
    }

    "with the same content: one INSERTED, every other writer UNCHANGED" in {
      val outcomes = race(_ => "same")
      outcomes.count(_ == IdempotencyOutcome.Inserted) shouldBe 1
      outcomes.count(_ == IdempotencyOutcome.Unchanged) shouldBe outcomes.size - 1
    }
  }

  "it serves the runtime records through the ObjectStorePort the rag AuditStage writes to" in {
    // The rag AuditStage and the services result store see only `ObjectStorePort`; they write the
    // audit at `query-audit/v1/<queryId>.json` and the answer at `query-answer/v1/<queryId>.json`
    // with `ifAbsentOnly = true`. Nothing here imports rag or services (module boundaries).
    val port: ObjectStorePort = new LocalObjectStore
    val queryId = "qry-0001"
    val audit = request(s"query-audit/v1/$queryId.json", "{\"queryId\":\"qry-0001\"}")
    val answer = request(s"query-answer/v1/$queryId.json", "{\"answer\":\"none\"}")
    port.put(audit).toOption.get.outcome shouldBe IdempotencyOutcome.Inserted
    port.put(answer).toOption.get.outcome shouldBe IdempotencyOutcome.Inserted
    port.put(audit).toOption.get.outcome shouldBe IdempotencyOutcome.Unchanged
    port.exists(answer.ref, None) shouldBe Right(true)
    val read = port.get(answer.ref, None).toOption.get
    read.content.utf8 shouldBe "{\"answer\":\"none\"}"
    read.provenance shouldBe Fixtures.loadProv
    port
      .list(bucket, "query-audit/v1/", 10, None)
      .toOption
      .get
      .objects
      .map(_.ref.objectKey) shouldBe
      Vector(s"query-audit/v1/$queryId.json")
  }

  "the local client offers no delete and refuses a put whose checksum disagrees with its bytes" in {
    val client = new LocalS3Client
    an[UnsupportedOperationException] should be thrownBy
      client.deleteObject(DeleteObjectRequest.builder.bucket(bucket).key("k").build)
    an[UnsupportedOperationException] should be thrownBy
      client.deleteObjects(DeleteObjectsRequest.builder.bucket(bucket).build)
    val bytes = "honest".getBytes("UTF-8")
    val forged = PutObjectRequest.builder
      .bucket(bucket)
      .key("reports/v1/forged.json")
      .checksumSHA256(LocalS3Client.sha256Base64("other".getBytes("UTF-8")))
      .build
    a[software.amazon.awssdk.services.s3.model.S3Exception] should be thrownBy
      client.putObject(forged, RequestBody.fromBytes(bytes))
    client.versionCount(bucket) shouldBe 0
  }
}
