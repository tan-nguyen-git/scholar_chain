package scholarchain.storage

import org.scalatest.freespec.AnyFreeSpec
import org.scalatest.matchers.should.Matchers
import scholarchain.core.Fixtures
import scholarchain.core.model.{
  IdempotencyOutcome,
  LoadTarget,
  ObjectPointer,
  OutputTable,
  SourceRef,
  SourceType,
  VectorDocumentType
}
import scholarchain.core.ports.*
import scholarchain.storage.fakes.FakeS3Client
import scholarchain.storage.s3.{S3Layout, S3ObjectStore, S3Prefix}

/** Ordinary object storage: the round trip, the idempotency outcomes, and the key layout. */
final class S3ObjectStoreSpec extends AnyFreeSpec with Matchers {
  private val bucket = "scholarchain-curated"

  private def fixture(policy: RetryPolicy = RetryPolicy.default): (FakeS3Client, S3ObjectStore) = {
    val client = new FakeS3Client
    client -> new S3ObjectStore(client, policy)
  }

  private def content(text: String): ObjectContent = ObjectContent.utf8(text).toOption.get

  private def request(
      key: String,
      text: String,
      ifAbsentOnly: Boolean = true
  ): ObjectPutRequest =
    ObjectPutRequest(
      ObjectRef(bucket, key),
      content(text),
      "application/json",
      Fixtures.loadProv,
      ifAbsentOnly
    )

  "a stored object is returned with its bytes and its provenance unchanged" in {
    val (_, store) = fixture()
    val put = store.put(request("reports/v1/a.json", "{\"a\":1}")).toOption.get
    put.outcome shouldBe IdempotencyOutcome.Inserted
    val stored = store.get(ObjectRef(bucket, "reports/v1/a.json"), None).toOption.get
    stored.content.utf8 shouldBe "{\"a\":1}"
    stored.provenance shouldBe Fixtures.loadProv
    stored.version.contentHash shouldBe put.version.contentHash
    stored.version.sizeBytes shouldBe 7L
  }

  "writing the same object twice writes once and reports UNCHANGED" in {
    val (client, store) = fixture()
    val first = store.put(request("reports/v1/b.json", "same")).toOption.get
    val second = store.put(request("reports/v1/b.json", "same")).toOption.get
    first.outcome shouldBe IdempotencyOutcome.Inserted
    second.outcome shouldBe IdempotencyOutcome.Unchanged
    second.version.contentHash shouldBe first.version.contentHash
    client.putCalls.get() shouldBe 1
  }

  "a present key with other bytes is a CONFLICT and the stored object is untouched" in {
    val (client, store) = fixture()
    val _ = store.put(request("reports/v1/c.json", "first")).toOption.get
    val conflict = store.put(request("reports/v1/c.json", "second")).toOption.get
    conflict.outcome shouldBe IdempotencyOutcome.Conflict
    client.putCalls.get() shouldBe 1
    store.get(ObjectRef(bucket, "reports/v1/c.json"), None).toOption.get.content.utf8 shouldBe
      "first"
  }

  "a put that may overwrite writes a new version rather than refusing" in {
    val (client, store) = fixture()
    val _ = store.put(request("logs/v1/d.txt", "first", ifAbsentOnly = false)).toOption.get
    val overwritten =
      store.put(request("logs/v1/d.txt", "second", ifAbsentOnly = false)).toOption.get
    overwritten.outcome shouldBe IdempotencyOutcome.Inserted
    client.putCalls.get() shouldBe 2
  }

  "exists answers for a key and for one version of it" in {
    val (_, store) = fixture()
    val put = store.put(request("reports/v1/e.json", "x")).toOption.get
    store.exists(ObjectRef(bucket, "reports/v1/e.json"), None) shouldBe Right(true)
    store.exists(ObjectRef(bucket, "reports/v1/absent.json"), None) shouldBe Right(false)
    store.exists(ObjectRef(bucket, "reports/v1/e.json"), put.version.versionId) shouldBe Right(true)
  }

  "a missing object is NOT_FOUND" in {
    val (_, store) = fixture()
    store
      .get(ObjectRef(bucket, "reports/v1/missing.json"), None)
      .left
      .toOption
      .get
      .kind shouldBe StorageErrorKind.NotFound
  }

  "an object whose bytes no longer match its recorded hash is refused, not returned" in {
    val (client, store) = fixture()
    val _ = store.put(request("reports/v1/f.json", "honest")).toOption.get
    client.corrupt(bucket, "reports/v1/f.json", "tampered".getBytes("UTF-8"))
    val error = store.get(ObjectRef(bucket, "reports/v1/f.json"), None).left.toOption.get
    error.kind shouldBe StorageErrorKind.InvalidRequest
    error.detail should include("differs from the hash of the bytes read")
  }

  "an object written by something else carries no metadata and is refused, never guessed at" in {
    val (client, store) = fixture()
    client.putForeign(bucket, "reports/v1/foreign.json", "{}".getBytes("UTF-8"))
    store
      .get(ObjectRef(bucket, "reports/v1/foreign.json"), None)
      .left
      .toOption
      .get
      .detail should include("carries no sc-content-hash metadata")
    store
      .put(request("reports/v1/foreign.json", "{}"))
      .left
      .toOption
      .get
      .kind shouldBe StorageErrorKind.InvalidRequest
  }

  "a throttled put is retried and then succeeds" in {
    val (client, store) = fixture(RetryPolicy(4, 0L, 0L))
    client.failNextPuts(2)
    val put = store.put(request("reports/v1/g.json", "retried")).toOption.get
    put.outcome shouldBe IdempotencyOutcome.Inserted
    client.putCalls.get() shouldBe 3
  }

  "a throttled put that never clears is reported as retryable, not as success" in {
    val (client, store) = fixture(RetryPolicy(2, 0L, 0L))
    client.failNextPuts(10)
    val error = store.put(request("reports/v1/h.json", "doomed")).left.toOption.get
    error.retryable shouldBe true
    client.putCalls.get() shouldBe 2
  }

  "a listing pages, and every listed object carries its content hash" in {
    val (_, store) = fixture()
    (0 until 5).foreach(i =>
      store.put(request(f"curated/v1/part-$i%05d.jsonl", s"row$i")).toOption.get
    )
    val first = store.list(bucket, "curated/v1/", 2, None).toOption.get
    first.objects.size shouldBe 2
    first.nextContinuationToken.isDefined shouldBe true
    first.objects.foreach(_.contentHash should startWith("sha256:"))
    val second = store.list(bucket, "curated/v1/", 2, first.nextContinuationToken).toOption.get
    second.objects.size shouldBe 2
    val last = store.list(bucket, "curated/v1/", 10, None).toOption.get
    last.objects.size shouldBe 5
    last.nextContinuationToken shouldBe None
  }

  "a page bound beyond the port's maximum is an invalid request" in {
    val (_, store) = fixture()
    store.list(bucket, "curated/", 0, None).isLeft shouldBe true
    store.list(bucket, "curated/", ObjectStorePort.MaxKeysPerPage + 1, None).isLeft shouldBe true
  }

  "a provenance too large for object metadata is refused with a reason, not truncated" in {
    val (_, store) = fixture()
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
  }

  "a malformed put request is refused before any call is made" in {
    val (client, store) = fixture()
    store
      .put(
        ObjectPutRequest(
          ObjectRef(bucket, "bad//key"),
          content("x"),
          "application/json",
          Fixtures.loadProv,
          ifAbsentOnly = true
        )
      )
      .left
      .toOption
      .get
      .kind shouldBe StorageErrorKind.InvalidRequest
    client.putCalls.get() shouldBe 0
    client.headCalls.get() shouldBe 0
  }

  "the content hash becomes the checksum the service verifies" in {
    S3ObjectStore.base64Sha256("sha256:" + "00" * 32) shouldBe
      java.util.Base64.getEncoder.encodeToString(Array.fill[Byte](32)(0))
  }

  "every key the layout builds is a valid object key" in {
    val keys = Vector(
      S3Layout.rawSnapshotKey("dblp", "2026-11-01", "dblp.xml.gz"),
      S3Layout.curatedTableKey(
        OutputTable.ResearcherMetrics,
        "graph-v1-er-researcher-v1",
        Some("yearly-2018"),
        Fixtures.RunId,
        0
      ),
      S3Layout.graphBulkLoadKey("graph-v1", Fixtures.RunId, "nodes", "Researcher", 0),
      S3Layout.graphBulkLoadManifestKey("graph-v1", Fixtures.RunId),
      S3Layout.semanticTextKey(
        VectorDocumentType.ResearcherProfile,
        Fixtures.ResearcherA,
        Fixtures.semanticSummary.textHash
      ),
      S3Layout.vectorIndexSpecKey("scholarchain-vectors", "researcher-profile-v1"),
      S3Layout.loadReportKey(LoadTarget.Neptune, Fixtures.LoadRunId),
      S3Layout.runLogKey(Fixtures.RunId, "rejected-records.jsonl")
    )
    keys.foreach { key =>
      key.isRight shouldBe true
      ObjectPointer.isValidKey(key.toOption.get) shouldBe true
    }
  }

  "an identifier outside the key alphabet keeps its distinctness in a key segment" in {
    // Two researcher identifiers differing only in a character the key alphabet forbids must not
    // collapse onto one key, or two researchers would share one stored profile.
    S3Layout.segment("orcid:0000-0002-1825-0097") should not be
      S3Layout.segment("orcid:0000-0002-1825-0098")
    S3Layout.segment("plain-name.v1") shouldBe "plain-name.v1"
    S3Layout.hashSegment("not-a-hash").isLeft shouldBe true
  }

  "each prefix reads its bucket from configuration and names the key it reads it from" in {
    S3Prefix.values.map(_.configKey).distinct.sorted.toVector shouldBe
      Vector(
        "storage.curatedBucket",
        "storage.graphBucket",
        "storage.ragBucket",
        "storage.rawBucket"
      )
    S3Prefix.values.map(_.dir).distinct.size shouldBe S3Prefix.values.length
  }

  "the metadata keys an object carries are a closed, documented set" in {
    S3ObjectStore.MetadataKeys shouldBe Vector(
      "sc-content-hash",
      "sc-provenance-b64",
      "sc-pipeline-run-id",
      "sc-transformation-id",
      "sc-provenance-depth"
    )
  }

  "the provenance depth of a stored object is recorded, so a reader can tell the two apart" in {
    val (client, store) = fixture()
    val snapshotProvenance = Fixtures.loadProv.copy(
      sources = Vector(
        SourceRef(SourceType.Dblp, "dblp", "2026-11-01", "j09-export:" + Fixtures.RunId)
      )
    )
    val _ = store
      .put(
        ObjectPutRequest(
          ObjectRef(bucket, "curated/v1/aggregate.jsonl"),
          content("{}"),
          "application/x-ndjson",
          snapshotProvenance,
          ifAbsentOnly = true
        )
      )
      .toOption
      .get
    client
      .stored(bucket, "curated/v1/aggregate.jsonl")
      .get
      .metadata(S3ObjectStore.MetaProvenanceDepth) shouldBe ProvenanceDepth.Snapshot.wire
  }
}
