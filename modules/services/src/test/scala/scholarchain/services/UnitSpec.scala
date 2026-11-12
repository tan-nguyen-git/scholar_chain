package scholarchain.services

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import scholarchain.core.ids.RunIds
import scholarchain.services.api.{ApiErrorCode, QueryRequest, SubmitMode}
import scholarchain.services.http.{BearerAuth, RequestIds, RouteTable, Scope}

/** Request IDs, bearer authentication, body parsing, settings and the runtime derivation. */
final class UnitSpec extends AnyWordSpec with Matchers {

  "RequestIds" should {
    "accept only well-formed inbound IDs, and never trust a repeated header" in {
      RequestIds.requestIdOf(Some("abcdefgh")) shouldBe "abcdefgh"
      RequestIds.requestIdOf(Some("short")) should startWith("req-")
      RequestIds.requestIdOf(Some("x" * 65)) should startWith("req-")
      RequestIds.requestIdOf(Some("abc\r\ndefgh")) should startWith("req-")
      val t = "0af7651916cd43dd8448eb211c80319c"
      RequestIds.traceIdOf(Some(s"00-$t-b7ad6b7169203331-01"), None) shouldBe t
      RequestIds.traceIdOf(Some(s"01-$t-b7ad6b7169203331-01"), None) should not be t
      RequestIds.traceIdOf(Some(s"00-$t-0000000000000000-01"), None) should not be t
      RequestIds.traceIdOf(None, Some(t.toUpperCase)) shouldBe t
      RequestIds.newTraceId() should fullyMatch regex "[0-9a-f]{32}"
      RequestIds
        .from(Seq("X-Request-Id" -> "abcdefgh", "x-request-id" -> "ijklmnop"))
        .requestId should
        startWith("req-")
    }
  }

  "BearerAuth" should {
    val q = TestWorld.generatedToken()
    val r = TestWorld.generatedToken()
    val auth = BearerAuth.of(Some(q), Some(r)).toOption.get

    "map the query token to both scopes and the read token to read only" in {
      auth.authenticate(Seq(s"Bearer $q")).map(_.scopes) shouldBe Right(
        Set(Scope.Query, Scope.Read)
      )
      auth.authenticate(Seq(s"bearer $r")).map(_.scopes) shouldBe Right(Set(Scope.Read))
      auth
        .authenticate(Seq(s"Bearer $r"))
        .flatMap(p => auth.authorize(p, Scope.Query))
        .left
        .map(_.code) shouldBe
        Left(ApiErrorCode.Forbidden)
    }

    "refuse everything else with one fixed 401 that names no value" in {
      Vector(Seq(), Seq(s"Bearer $q", s"Bearer $q"), Seq(q), Seq(s"Token $q"), Seq(s"Bearer ${q}x"))
        .foreach { v =>
          val e = auth.authenticate(v).left.toOption.get
          e.code shouldBe ApiErrorCode.Unauthenticated
          e.message should not include q
        }
    }

    "refuse to start without a token, with a placeholder, or with equal tokens, naming no value" in {
      val s = ServiceSettings.default
      BearerAuth.fromEnvironment(Map.empty, s).isLeft shouldBe true
      val placeholder = BearerAuth.fromEnvironment(Map(s.queryTokenEnvName -> "changeme"), s)
      placeholder.isLeft shouldBe true
      placeholder.left.toOption.get should not include "changeme"
      placeholder.left.toOption.get should include(s.queryTokenEnvName)
      BearerAuth.of(Some(q), Some(q)).isLeft shouldBe true
      BearerAuth.fromEnvironment(Map(s.readTokenEnvName -> r), s).isRight shouldBe true
    }
  }

  "QueryRequest.parse" should {
    "accept a question with an optional mode and empty constraints" in {
      val ok = QueryRequest.parse("""{"question":"Who?","mode":"ASYNC","constraints":{}}""", 2000)
      ok.map(_.mode) shouldBe Right(SubmitMode.Async)
      QueryRequest.parse("""{"question":"Who?"}""", 2000).map(_.mode) shouldBe Right(
        SubmitMode.Auto
      )
    }

    "count characters by code point and refuse invisible format characters" in {
      QueryRequest
        .parse(ujson.write(ujson.Obj("question" -> ("😀" * 10))), 10)
        .isRight shouldBe true
      QueryRequest
        .parse(ujson.write(ujson.Obj("question" -> "Who‮is")), 100)
        .left
        .map(_.code) shouldBe
        Left(ApiErrorCode.ValidationFailed)
    }
  }

  "ServiceSettings" should {
    "bind to loopback only and keep token variable names out of the configuration namespace" in {
      ServiceSettings.default.validated.isRight shouldBe true
      ServiceSettings.default.copy(bindHost = "0.0.0.0").validated.isLeft shouldBe true
      ServiceSettings.default
        .copy(queryTokenEnvName = "SCHOLARCHAIN_API_TOKEN")
        .validated
        .isLeft shouldBe true
      ServiceSettings.default.copy(maxDepth = 2).validated.isLeft shouldBe true
    }
  }

  "the composition root" should {
    "derive the runtime configuration with the text-pointer allowlist and the metadata cap set" in {
      val c = TestWorld.baseConfig
      val rc = ServiceComposition
        .runtimeConfigFor(
          c,
          RunIds.newRunId(),
          TestWorld.runtime.graphSources,
          TestWorld.runtime.graphSourceRunId,
          None
        )
        .fold(e => throw new AssertionError(e), identity)
      rc.textPointerBuckets shouldBe Set(c.storage.ragBucket)
      rc.auditBucket shouldBe c.storage.ragBucket
      rc.limits.maxAuditProvenanceChars shouldBe scholarchain.storage.s3.S3ObjectStore.MaxProvenanceMetadataChars
      rc.defaultWindowId shouldBe s"range-${c.graph.windowStartYear}-${c.graph.windowEndYear}"
      rc.identityPolicyVersion shouldBe c.entityResolution.policyVersion
      rc.limits.queryDeadlineMillis should be <= c.operations.jobDeadlineMs.toLong
    }

    "refuse semantic ports without a text-pointer allowlist" in {
      val w = scholarchain.rag.runtime.RuntimeFixtures.world()
      val built = ServiceComposition.build(
        TestWorld.baseConfig,
        TestWorld.runtime.copy(textPointerBuckets = Set.empty),
        Backends(
          w.graph,
          w.directory,
          new scholarchain.rag.runtime.LocalRuleModel(),
          w.audits,
          new scholarchain.storage.dynamodb.LocalDynamoDbClient(),
          Some(w.vectors),
          Some(scholarchain.rag.runtime.RuntimeFixtures.semanticRun.embedder),
          Some(w.texts)
        ),
        TestWorld.auth
      )
      built.left.toOption.get should include("textPointerBuckets")
    }

    "publish a route table with a scope and a timeout for every API route" in {
      val routes = RouteTable.of(ServiceSettings.default, 15000L)
      routes.map(r => s"${r.method} ${r.template}") shouldBe Vector(
        "GET /healthz",
        "GET /readyz",
        "GET /metrics",
        "POST /v1/query",
        "GET /v1/jobs/{jobId}",
        "GET /v1/jobs/{jobId}/result",
        "GET /v1/evidence/{evidenceId}",
        "GET /v1/graph/nodes/{nodeId}",
        "GET /v1/graph/nodes/{nodeId}/neighbors",
        "GET /v1/explain/{queryId}"
      )
      routes
        .filter(_.template.startsWith("/v1"))
        .forall(r => r.scope.isDefined && r.timeoutMillis > 0) shouldBe true
      routes
        .filter(r => r.template == "/healthz" || r.template == "/metrics")
        .map(_.timeoutMillis) shouldBe
        Vector(0L, 0L)
      RouteTable.templateOf("/v1/jobs/job-x/result") shouldBe "/v1/jobs/{jobId}/result"
      RouteTable.templateOf("/v1/../../etc") shouldBe "unmatched"
    }
  }
}
