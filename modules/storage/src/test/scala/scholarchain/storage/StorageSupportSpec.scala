package scholarchain.storage

import org.scalatest.freespec.AnyFreeSpec
import org.scalatest.matchers.should.Matchers
import scholarchain.core.Fixtures
import scholarchain.core.model.{SafeText, SourceRef, SourceType}
import scholarchain.core.ports.{StorageError, StorageErrorKind, StorageResult}

/** The shared machinery: the retry policy, the failure classification and the provenance depth. */
final class StorageSupportSpec extends AnyFreeSpec with Matchers {

  private def recordingRetry(policy: RetryPolicy) = {
    val waits = scala.collection.mutable.ArrayBuffer.empty[Long]
    // The jitter is pinned to its ceiling so the test observes the backoff schedule exactly, and
    // the sleep is recorded instead of taken, so the test costs no time.
    new Retry(policy, millis => waits.append(millis), ceiling => ceiling) -> waits
  }

  "a retryable failure is repeated up to the attempt bound and then returned" in {
    val (retry, waits) = recordingRetry(RetryPolicy(4, 50L, 2000L))
    var calls = 0
    val result = retry.detailed[Int] {
      calls += 1
      Left(StorageError.transient("bucket", "temporary"))
    }
    calls shouldBe 4
    result.attempts shouldBe 4
    result.retryableFailures shouldBe 3
    result.result.left.toOption.get.kind shouldBe StorageErrorKind.Transient
    waits.toVector shouldBe Vector(50L, 100L, 200L)
  }

  "a non-retryable failure is returned on the first attempt" in {
    val (retry, waits) = recordingRetry(RetryPolicy.default)
    var calls = 0
    val result = retry.detailed[Int] {
      calls += 1
      Left(StorageError.conditionFailed("table", "already present"))
    }
    calls shouldBe 1
    result.attempts shouldBe 1
    waits shouldBe empty
  }

  "a retryable failure that clears is reported as a success" in {
    val (retry, _) = recordingRetry(RetryPolicy.default)
    var calls = 0
    val result: StorageResult[String] = retry {
      calls += 1
      if (calls < 3) Left(StorageError.limitExceeded("index", "throttled")) else Right("written")
    }
    result shouldBe Right("written")
    calls shouldBe 3
  }

  "the backoff is capped" in {
    val policy = RetryPolicy(10, 100L, 400L)
    Vector(1, 2, 3, 4, 5, 9).map(policy.backoffCeilingMillis) shouldBe
      Vector(0L, 100L, 200L, 400L, 400L, 400L)
  }

  "a failure is classified by its error metadata, never by a message" in {
    AwsFailures
      .classify("bucket", "putObject", fakes.FakeS3Client.throttled("putObject"))
      .kind shouldBe StorageErrorKind.LimitExceeded
    AwsFailures
      .classify("table", "putItem", fakes.FakeDynamoDbClient.throttled())
      .kind shouldBe StorageErrorKind.LimitExceeded
    AwsFailures
      .classify("graph", "query", fakes.FakeNeptunedataClient.throttled())
      .kind shouldBe StorageErrorKind.LimitExceeded
    AwsFailures
      .classify(
        "table",
        "putItem",
        software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException.builder
          .message("present")
          .build
      )
      .kind shouldBe StorageErrorKind.ConditionFailed
    AwsFailures
      .classify(
        "bucket",
        "headObject",
        software.amazon.awssdk.services.s3.model.NoSuchKeyException.builder.message("gone").build
      )
      .kind shouldBe StorageErrorKind.NotFound
    AwsFailures
      .classify("bucket", "putObject", new java.io.IOException("disk"))
      .kind shouldBe StorageErrorKind.Underlying
  }

  private def s3Failure(status: Int, code: String): Throwable =
    software.amazon.awssdk.services.s3.model.S3Exception.builder
      .message("the fake failed")
      .statusCode(status)
      .awsErrorDetails(
        software.amazon.awssdk.awscore.exception.AwsErrorDetails.builder
          .errorCode(code)
          .errorMessage("the fake failed")
          .serviceName("s3")
          .build
      )
      .build

  "isAccessDenied recognises the real classify output of a 403 and of an AccessDenied code, and no other" in {
    val denied = Vector(
      AwsFailures.classify("bucket", "getObject", fakes.FakeS3Client.accessDenied),
      AwsFailures.classify("bucket", "getObject", s3Failure(403, "Forbidden")),
      AwsFailures.classify("bucket", "getObject", s3Failure(400, "AccessDeniedException"))
    )
    denied.foreach { e =>
      e.detail should include(AwsFailures.AccessDeniedMarker)
      AwsFailures.isAccessDenied(e) shouldBe true
    }
    val others = Vector(
      AwsFailures.classify("bucket", "getObject", s3Failure(400, "InvalidRequest")),
      AwsFailures.classify(
        "bucket",
        "getObject",
        software.amazon.awssdk.services.s3.model.NoSuchKeyException.builder.message("gone").build
      ),
      AwsFailures.classify("bucket", "getObject", s3Failure(404, "NotFound")),
      AwsFailures.classify("bucket", "getObject", s3Failure(500, "InternalError")),
      AwsFailures.classify("bucket", "getObject", fakes.FakeS3Client.throttled("getObject")),
      AwsFailures.classify("bucket", "getObject", new java.io.IOException("disk"))
    )
    others.foreach { e =>
      withClue(e.render)(AwsFailures.isAccessDenied(e) shouldBe false)
    }
  }

  "no classified failure carries an endpoint, a host and port, an ARN or access material" in {
    val leaky = new RuntimeException(
      "failed calling https://example-endpoint.invalid:8182/openCypher with " +
        "arn:aws:neptune-db:region:111122223333:cluster/abc and aws_access_key_id=AKIAEXAMPLE123456"
    )
    val error = AwsFailures.classify("scholarchain-graph", "executeOpenCypherQuery", leaky)
    error.detail should not include "https://"
    error.detail should not include "arn:aws"
    error.detail should not include "AKIA"
    error.detail should not include ":8182"
    SafeText.isSafe(error.detail) shouldBe true
    error.render should startWith("[")
  }

  "the guard turns a thrown failure into a classified error" in {
    AwsFailures
      .guard("bucket", "putObject")(throw new java.io.IOException("disk"))
      .left
      .toOption
      .get
      .kind shouldBe StorageErrorKind.Underlying
    AwsFailures.guard("bucket", "putObject")(7) shouldBe Right(7)
  }

  "a snapshot-level source reference is never presented as a resolvable source record" in {
    val snapshot = SourceRef(
      SourceType.Dblp,
      "dblp",
      "2026-11-01",
      "j09-export:run-6a1b2c3d-0002-4000-8000-000000000002"
    )
    val provenance = Fixtures.sparkProv.copy(sources = Vector(snapshot))
    ProvenanceDepth.of(provenance) shouldBe ProvenanceDepth.Snapshot
    ProvenanceDepth.resolvableSourceRecordIds(provenance) shouldBe empty
    ProvenanceDepth.isSnapshotReference(snapshot.recordId) shouldBe true
  }

  "a record-level source reference is reported as resolvable" in {
    ProvenanceDepth.of(Fixtures.prov) shouldBe ProvenanceDepth.Record
    ProvenanceDepth.resolvableSourceRecordIds(Fixtures.prov) shouldBe
      Vector(Fixtures.dblpSource.recordId)
  }

  "a mixed provenance is reported as snapshot level and lists only the resolvable references" in {
    val mixed = Fixtures.prov.copy(
      sources = Vector(
        Fixtures.dblpSource,
        SourceRef(SourceType.Dblp, "dblp", "2026-11-01", "j09-export:run-x")
      )
    )
    ProvenanceDepth.of(mixed) shouldBe ProvenanceDepth.Snapshot
    ProvenanceDepth.resolvableSourceRecordIds(mixed) shouldBe Vector(Fixtures.dblpSource.recordId)
  }

  "a composite key is reversible, so two items cannot share one key" in {
    CompositeKey.join("table", Vector("MENTION_TO_RESEARCHER", "mnt:abc")) shouldBe
      Right("MENTION_TO_RESEARCHER#mnt:abc")
    CompositeKey.join("table", Vector("a", "b", "c")) shouldBe Right("a#b#c")
    CompositeKey
      .join("table", Vector("holds#separator", "b"))
      .left
      .toOption
      .get
      .kind shouldBe StorageErrorKind.InvalidRequest
    CompositeKey.join("table", Vector("", "b")).isLeft shouldBe true
    CompositeKey.join("table", Vector.empty).isLeft shouldBe true
  }

  "a clock can be pinned, so a report's timestamps are deterministic" in {
    val clock = StorageClock.stepping(java.time.Instant.parse("2026-11-09T12:00:00Z"), 60L)
    clock.nowUtcText() shouldBe "2026-11-09T12:00:00Z"
    clock.nowUtcText() shouldBe "2026-11-09T12:01:00Z"
  }

  "the integration property is unset, so the AWS tests do not run in a plain check" in {
    AwsClients.IntegrationProperty shouldBe "scholarchain-storage.integration"
    AwsClients.integrationEnabled shouldBe false
  }
}
