package scholarchain.core

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.core.ids.StableIds
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.core.ports.*
import scholarchain.core.validation.{ErrorCode, Validation, Validator}

/**
 * Module contract tests for the storage ports: the error ADT and its message hygiene, the object
 * and graph port value types, the parameterized-read contract, the format-agnostic row source, and
 * the load-result arithmetic that makes a rerun provably a no-op.
 */
class StoragePortsSpec extends AnyFunSuite with Matchers {
  import Fixtures.*

  private def codesOf[A: Validator](a: A): Set[ErrorCode] =
    Validation.validate(a).fold(_.codes, _ => Set.empty)

  private def valid[A: Validator](a: A): Boolean = Validation.isValid(a)

  private final class FakeStream(
      val ref: OutputTableRef,
      rows: Vector[StorageResult[TableRow]]
  ) extends TableRowStream {
    private var index = 0
    var closed = false
    def next(): Option[StorageResult[TableRow]] =
      if (index >= rows.size) None
      else {
        val row = rows(index)
        index += 1
        Some(row)
      }
    def close(): Unit = closed = true
  }

  // ---- SafeText and StorageError ----------------------------------------------------------------

  test("SafeText redacts endpoints, ARNs, access-key identifiers, user information and ports") {
    val unsafe = Vector(
      "failed to reach https://example.invalid/path?x=1",
      "arn:aws:s3:::example-bucket/key",
      "used AKIAEXAMPLE1234567",
      "user operator@example.invalid refused",
      "connected to graph.example.invalid:8182"
    )
    for (text <- unsafe) withClue(text) {
      SafeText.isSafe(text) shouldBe false
      val once = SafeText.sanitize(text)
      once should include(SafeText.Redaction)
      SafeText.sanitize(once) shouldBe once
      SafeText.isSafe(once) shouldBe true
    }
  }

  test("SafeText keeps an ordinary operator message and a content hash intact") {
    val safe = "row 12 of 120: edge COAUTHORED_WITH needs windowStartYear"
    SafeText.sanitize(safe) shouldBe safe
    val hash = StableIds.textHash("example")
    SafeText.isSafe(hash) shouldBe true
    SafeText.isSafe(null) shouldBe false
  }

  test("storage errors carry a kind, a retry flag and a sanitized detail") {
    StorageError.notFound("scholarchain-graph", "node absent").kind shouldBe
      StorageErrorKind.NotFound
    StorageError.transient("scholarchain-graph", "throttled").retryable shouldBe true
    StorageError.limitExceeded("test-run-ledger", "too many items").retryable shouldBe true
    StorageError.conditionFailed("test-run-ledger", "revision 2 expected").retryable shouldBe false
    StorageError.invalidRequest("researcher-profile-v1", "batch too large").retryable shouldBe false
    val wrapped =
      StorageError.underlying("scholarchain-curated", "read of s3://b/k failed", "IOException")
    wrapped.detail should not include "s3://"
    wrapped.detail should include(SafeText.Redaction)
    wrapped.render should startWith("[UNDERLYING_FAILURE] scholarchain-curated:")
    valid(wrapped) shouldBe true
  }

  test("a storage error whose detail or resource names an endpoint is refused") {
    codesOf[StorageError](
      StorageError.NotFound("scholarchain-graph", "https://graph.example.invalid/x")
    ) shouldBe Set(ErrorCode.Invariant)
    codesOf[StorageError](
      StorageError.Transient("graph.example.invalid:8182", "throttled")
    ) shouldBe Set(ErrorCode.Invariant)
    codesOf[StorageError](StorageError.Transient("", "throttled")) shouldBe Set(ErrorCode.Blank)
    codesOf[StorageError](
      StorageError.Underlying("scholarchain-graph", "failed", "arn:aws:iam::x")
    ) shouldBe Set(ErrorCode.Invariant)
  }

  test("every storage error kind has a distinct wire name and a documented retry policy") {
    val kinds = StorageErrorKind.values.toVector
    kinds.map(_.wire).distinct.size shouldBe kinds.size
    kinds.filter(_.retryable).map(_.wire).toSet shouldBe Set("TRANSIENT", "LIMIT_EXCEEDED")
  }

  // ---- Object store ------------------------------------------------------------------------------

  test("object content hashes its own bytes and refuses a batch above the bound") {
    val content = ObjectContent.utf8("profile text").fold(e => fail(e), identity)
    content.contentHash shouldBe StableIds.textHash("profile text")
    content.sizeBytes shouldBe 12L
    content.utf8 shouldBe "profile text"
    ObjectContent.utf8("profile text").toOption.get shouldBe content
    ObjectContent.of(null).isLeft shouldBe true
    ObjectContent
      .of(new Array[Byte]((ObjectContent.MaxBytes + 1L).toInt))
      .left
      .map(_.contains("exceeds the bound")) shouldBe Left(true)
  }

  test("an object reference and a pointer name a logical bucket and a well-formed key") {
    val ref = ObjectRef("scholarchain-rag", "profiles/researcher/v1/a.json")
    valid(ref) shouldBe true
    ref.uri shouldBe "s3://scholarchain-rag/profiles/researcher/v1/a.json"
    ref.pointer(textPointer.contentHash).uri shouldBe ref.uri
    for (bad <- Vector("/leading", "trailing/", "a//b", "a/../b", "")) withClue(bad) {
      valid(ObjectRef("scholarchain-rag", bad)) shouldBe false
    }
    valid(ObjectPointer("Bad_Bucket", "a.json", textPointer.contentHash)) shouldBe false
    valid(ObjectPointer("scholarchain-rag", "a.json", "not-a-hash")) shouldBe false
  }

  test("a put request needs a media type and provenance; a stored object must match its hash") {
    val content = ObjectContent.utf8("{}").fold(e => fail(e), identity)
    val ref = ObjectRef("scholarchain-rag", "reports/v1/load.json")
    valid(ObjectPutRequest(ref, content, "application/json", loadProv, true)) shouldBe true
    valid(ObjectPutRequest(ref, content, "json", loadProv, true)) shouldBe false
    valid(ObjectPutRequest(ref, content, "application/json", null, true)) shouldBe false
    val version = ObjectVersion(ref, Some("v1"), content.contentHash, content.sizeBytes)
    valid(StoredObject(version, content, loadProv)) shouldBe true
    codesOf(
      StoredObject(version.copy(contentHash = StableIds.textHash("other")), content, loadProv)
    ) shouldBe Set(ErrorCode.IdMismatch)
  }

  // ---- Graph store -------------------------------------------------------------------------------

  test("every named graph query declares distinct, non-blank parameters") {
    val names = GraphQueryName.values.toVector
    names.map(_.wire).distinct.size shouldBe names.size
    for (q <- names) withClue(q.wire) {
      q.parameterNames.distinct.size shouldBe q.parameterNames.size
      q.parameterNames.forall(_.trim.nonEmpty) shouldBe true
      q.parameters.forall(_.kind != null) shouldBe true
    }
  }

  test("a graph read binds exactly the declared parameters, and nothing else is expressible") {
    val good = GraphRead.of(
      GraphQueryName.CoauthorsOfResearcher,
      Map(
        "researcherId" -> GraphValue.Text(ResearcherA),
        "windowId" -> GraphValue.Text(WinRangeId)
      ),
      100
    )
    good.map(_.query) shouldBe Right(GraphQueryName.CoauthorsOfResearcher)
    good.map(_.limit) shouldBe Right(100)

    GraphRead
      .of(
        GraphQueryName.CoauthorsOfResearcher,
        Map("researcherId" -> GraphValue.Text(ResearcherA)),
        10
      )
      .left
      .map(_.contains("needs parameters: windowId")) shouldBe Left(true)
    GraphRead
      .of(
        GraphQueryName.NodeById,
        Map("nodeId" -> GraphValue.Text(ResearcherA), "cypher" -> GraphValue.Text("MATCH (n)")),
        10
      )
      .left
      .map(_.contains("has no parameters: cypher")) shouldBe Left(true)
    GraphRead
      .of(
        GraphQueryName.ShortestCoauthorPath,
        Map(
          "fromResearcherId" -> GraphValue.Text(ResearcherA),
          "toResearcherId" -> GraphValue.Text(ResearcherB),
          "windowId" -> GraphValue.Text(WinRangeId),
          "maxHops" -> GraphValue.Text("4")
        ),
        10
      )
      .left
      .map(_.contains("maxHops must be INTEGRAL")) shouldBe Left(true)
    GraphRead
      .of(GraphQueryName.NodeById, Map("nodeId" -> GraphValue.Text(Work1)), 0)
      .isLeft shouldBe
      true
    GraphRead
      .of(
        GraphQueryName.NodeById,
        Map("nodeId" -> GraphValue.Text(Work1)),
        GraphRead.MaxLimit + 1
      )
      .isLeft shouldBe true
    GraphRead.of(null, Map.empty, 10).isLeft shouldBe true
  }

  test("graph values render and report their kind; rows read typed columns") {
    GraphValue.Text("x").kind shouldBe GraphValueKind.Text
    GraphValue.Integral(3L).kind shouldBe GraphValueKind.Integral
    GraphValue.Decimal(0.5).kind shouldBe GraphValueKind.Decimal
    GraphValue.Flag(true).kind shouldBe GraphValueKind.Flag
    GraphValue.Integral(3L).render shouldBe "3"
    val row = GraphRow(
      Map("researcherId" -> GraphValue.Text(ResearcherA), "joint" -> GraphValue.Integral(2L))
    )
    row.text("researcherId") shouldBe Some(ResearcherA)
    row.integral("joint") shouldBe Some(2L)
    row.integral("researcherId") shouldBe None
  }

  test("a graph upsert result accounts for every requested element") {
    val ok =
      GraphUpsertResult("scholarchain-graph", 3L, IdempotencyCounts(1L, 2L, 0L), Vector.empty)
    valid(ok) shouldBe true
    ok.isNoOp shouldBe false
    GraphUpsertResult(
      "scholarchain-graph",
      2L,
      IdempotencyCounts(0L, 2L, 0L),
      Vector.empty
    ).isNoOp shouldBe true
    codesOf(
      GraphUpsertResult("scholarchain-graph", 5L, IdempotencyCounts(1L, 2L, 0L), Vector.empty)
    ) shouldBe Set(ErrorCode.Invariant)
  }

  // ---- Table row source --------------------------------------------------------------------------

  private def roundTrip[A: upickle.default.ReadWriter](value: A): org.scalatest.Assertion = {
    val row = RowCodec.encode(value).fold(e => fail(e.message), identity)
    row.fields.keySet should contain("provenance")
    RowCodec.decode[A](row) shouldBe Right(value)
  }

  test("a core record survives a row round trip, whatever format produced the row") {
    roundTrip(node)
    roundTrip(graphEdge)
    roundTrip(edge)
    roundTrip(semanticSummary)
    roundTrip(researcher)
  }

  test("a row carries a large Long as the quoted decimal uPickle writes") {
    val huge = metrics.copy(
      publicationCount = Long.MaxValue - 1L,
      totalCoauthorOccurrences = 0L,
      distinctCoauthorCount = 0L,
      maximumCoauthorsOnOnePaper = 0L,
      averageCoauthorsPerPaper = 0.0,
      weightedDegree = 0.0,
      maximumTeamWorkIds = Vector(Work1)
    )
    val row = RowCodec.encode(huge).fold(e => fail(e.message), identity)
    row.fields("publicationCount") shouldBe ujson.Str("9223372036854775806")
    RowCodec.decode[ResearcherMetrics](row) shouldBe Right(huge)
  }

  test("a malformed row is a decode error, never a record") {
    val row = RowCodec.encode(node).fold(e => fail(e.message), identity)
    RowCodec
      .decode[GraphNode](TableRow(row.fields - "provenance"))
      .fold(_.codes, _ => Set.empty) shouldBe Set(ErrorCode.Missing)
    RowCodec
      .decode[GraphNode](TableRow(row.fields + ("extra" -> ujson.Str("x"))))
      .fold(_.codes, _ => Set.empty) shouldBe Set(ErrorCode.MalformedJson)
    RowCodec
      .decode[GraphNode](TableRow(row.fields + ("nodeId" -> ujson.Str("not-an-id"))))
      .fold(_.codes, _ => Set.empty) should contain(ErrorCode.MalformedId)
    RowCodec.decode[GraphNode](null).fold(_.codes, _ => Set.empty) shouldBe Set(ErrorCode.Missing)
    valid(TableRow(Map("" -> ujson.Str("x")))) shouldBe false
  }

  test("decoding a table collects every refused row instead of dropping it") {
    val good = RowCodec.encode(node).fold(e => fail(e.message), identity)
    val bad = TableRow(good.fields - "label")
    val stream = new FakeStream(nodesRef, Vector(Right(good), Right(bad), Right(good)))
    val decoded = TableRowSourcePort
      .decodeAll[GraphNode](stream)
      .fold(e => fail(e.render), identity)
    decoded.rowsRead shouldBe 3L
    decoded.rows shouldBe Vector(node, node)
    decoded.rejections.map(_.rowIndex) shouldBe Vector(1L)
    decoded.rejections.head.reason shouldBe LoadRejectionReason.DecodeFailure
    SafeText.isSafe(decoded.rejections.head.detail) shouldBe true
    valid(decoded.rejections.head) shouldBe true
  }

  test("the rejection sample is bounded and a stream failure is terminal") {
    val good = RowCodec.encode(node).fold(e => fail(e.message), identity)
    val bad = TableRow(good.fields - "label")
    val bounded = TableRowSourcePort
      .decodeAll[GraphNode](new FakeStream(nodesRef, Vector.fill(5)(Right(bad))), 2)
      .fold(e => fail(e.render), identity)
    bounded.rowsRead shouldBe 5L
    bounded.rejections.size shouldBe 2
    bounded.rows shouldBe empty

    val failing = new FakeStream(
      nodesRef,
      Vector(Right(good), Left(StorageError.transient("scholarchain-curated", "read timed out")))
    )
    TableRowSourcePort.decodeAll[GraphNode](failing).left.map(_.kind) shouldBe
      Left(StorageErrorKind.Transient)
  }

  // ---- Operational port value types --------------------------------------------------------------

  test("an item key and a write result are validated") {
    valid(ItemKey(RunId, Some("spark.analyze-graph"))) shouldBe true
    valid(ItemKey("", None)) shouldBe false
    valid(ItemKey(RunId, Some(" "))) shouldBe false
    valid(WriteResult(ItemKey(RunId, None), IdempotencyOutcome.Inserted, 1L)) shouldBe true
    codesOf(WriteResult(ItemKey(RunId, None), IdempotencyOutcome.Inserted, 0L)) shouldBe
      Set(ErrorCode.NumericRange)
  }

  test("a write condition names put-if-absent or put-if-revision-matches") {
    WriteCondition.IfAbsent shouldBe WriteCondition.IfAbsent
    WriteCondition.IfRevisionMatches(2L) match {
      case WriteCondition.IfRevisionMatches(r) => r shouldBe 2L
      case other => fail(s"unexpected condition $other")
    }
  }

  // ---- Load results ------------------------------------------------------------------------------

  test("a load result accounts for every row it read") {
    valid(nodeLoadResult) shouldBe true
    nodeLoadResult.isNoOp shouldBe false
    edgeLoadResult.isNoOp shouldBe true
    codesOf(nodeLoadResult.copy(rowsWritten = 120L)) shouldBe Set(ErrorCode.Invariant)
    codesOf(nodeLoadResult.copy(outcomes = IdempotencyCounts(119L, 1L, 0L))) shouldBe
      Set(ErrorCode.Invariant)
    codesOf(nodeLoadResult.copy(rowsRejected = 200L)) should contain(ErrorCode.Invariant)
    codesOf(nodeLoadResult.copy(resourceName = "Not A Logical Name")) shouldBe
      Set(ErrorCode.MalformedId)
    codesOf(edgeLoadResult.copy(windowId = Some("nonsense"))) shouldBe Set(ErrorCode.MalformedId)
    codesOf(
      TableLoadResult(
        OutputTable.TemporalDeltas,
        Some(WinRangeId),
        LoadTarget.S3,
        "scholarchain-curated",
        0L,
        0L,
        0L,
        IdempotencyCounts.empty
      )
    ) shouldBe Set(ErrorCode.MalformedId)
  }

  test("a load report proves whether a rerun changed anything") {
    valid(loadReport) shouldBe true
    loadReport.rowsRead shouldBe 460L
    loadReport.rowsWritten shouldBe 119L
    loadReport.rowsRejected shouldBe 1L
    loadReport.isNoOp shouldBe false
    val rerun = loadReport.copy(
      results = Vector(
        nodeLoadResult.copy(
          rowsWritten = 0L,
          rowsRejected = 0L,
          outcomes = IdempotencyCounts(0L, 120L, 0L)
        ),
        edgeLoadResult
      ),
      rejections = Vector.empty
    )
    valid(rerun) shouldBe true
    rerun.isNoOp shouldBe true
  }

  test("a load report refuses an inconsistent or unsafe report") {
    codesOf(loadReport.copy(results = Vector(nodeLoadResult, nodeLoadResult))) should contain(
      ErrorCode.Invariant
    )
    codesOf(loadReport.copy(target = LoadTarget.S3)) should contain(ErrorCode.Invariant)
    codesOf(loadReport.copy(resourceNames = Vector("other-graph"))) should contain(
      ErrorCode.Invariant
    )
    codesOf(loadReport.copy(rejections = Vector.fill(2)(loadRejection))) should contain(
      ErrorCode.Invariant
    )
    codesOf(
      loadReport.copy(rejections = Vector.fill(LoadReport.MaxRejectionSamples + 1)(loadRejection))
    ) should contain(ErrorCode.Invariant)
    codesOf(loadReport.copy(finishedAt = "2026-11-08T12:00:00Z")) should contain(
      ErrorCode.Invariant
    )
    codesOf(loadReport.copy(startedAt = "not-an-instant")) should contain(ErrorCode.Invariant)
    codesOf(loadReport.copy(loadRunId = RunId)) should contain(ErrorCode.Invariant)
    codesOf(loadReport.copy(results = Vector.empty)) should contain(ErrorCode.Missing)
    codesOf(
      loadRejection.copy(detail = "load of s3://scholarchain-graph/x failed")
    ) shouldBe Set(ErrorCode.Invariant)
    codesOf(loadRejection.copy(rowIndex = -1L)) shouldBe Set(ErrorCode.NumericRange)
  }

  test("idempotency counts are exhaustive and additive") {
    IdempotencyOutcome.values.map(_.wire).toSet shouldBe Set("INSERTED", "UNCHANGED", "CONFLICT")
    IdempotencyCounts(1L, 2L, 3L).total shouldBe 6L
    IdempotencyCounts.empty.isNoOp shouldBe true
    IdempotencyCounts(0L, 5L, 0L).isNoOp shouldBe true
    IdempotencyCounts(0L, 0L, 1L).isNoOp shouldBe false
    codesOf(IdempotencyCounts(-1L, 0L, 0L)) shouldBe Set(ErrorCode.NumericRange)
  }

  test("load results and rejections round-trip through the wire format") {
    Json.decode[TableLoadResult](
      Json.encode(nodeLoadResult).fold(e => fail(e.message), identity)
    ) shouldBe Right(nodeLoadResult)
    Json.decode[LoadRejection](
      Json.encode(loadRejection).fold(e => fail(e.message), identity)
    ) shouldBe Right(loadRejection)
    Json.decode[ObjectPointer](
      Json.encode(textPointer).fold(e => fail(e.message), identity)
    ) shouldBe Right(textPointer)
  }
}
