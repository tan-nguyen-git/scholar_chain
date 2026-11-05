package scholarchain.contracts

import java.nio.charset.StandardCharsets.UTF_8

import org.scalatest.funsuite.AnyFunSuite

import scholarchain.core.json.Json
import scholarchain.core.model.*
import upickle.default.ReadWriter

/**
 * Shared-boundary contract probes. The Phase 3 Hadoop, entity-resolution, Spark, storage, RAG, and
 * service modules do not have production sources yet. These checks exercise the aggregate test
 * classpath those projects share: it can consume the frozen core wire records, retain provenance,
 * and reject unsupported or malformed payloads. They do not assert downstream transformations.
 */
final class SharedWireContractSpec extends AnyFunSuite {

  private def golden(name: String): String = {
    val in = getClass.getResourceAsStream(s"/golden/v1/$name.json")
    assert(in != null, s"missing core golden wire example: $name")
    try new String(in.readAllBytes(), UTF_8).stripSuffix("\n")
    finally in.close()
  }

  private def assertBoundary[A: ReadWriter](name: String, value: A): Unit = {
    val wire = golden(name)
    assert(
      Json.encodePretty(value) == Right(wire),
      s"$name encoded differently from its frozen wire"
    )
    val decoded = Json.decode[A](wire)
    assert(decoded.isRight, s"$name failed to decode at the shared module boundary: $decoded")
    val roundTrip = decoded.toOption.get
    val reencoded = Json.encodePretty(roundTrip)
    assert(reencoded == Right(wire), s"$name changed across the shared test-classpath boundary")
    ()
  }

  test("frozen core records encode and round-trip exactly on the shared test classpath") {
    val work = golden("WorkRecord")
    val edge = golden("CoauthorEdge")
    val graphEdge = golden("GraphEdge")
    val bundle = golden("EvidenceBundle")
    val answer = golden("AnswerResponse")

    assertBoundary("WorkRecord", Json.decode[WorkRecord](work).toOption.get)
    assertBoundary("CoauthorEdge", Json.decode[CoauthorEdge](edge).toOption.get)
    assertBoundary("GraphEdge", Json.decode[GraphEdge](graphEdge).toOption.get)
    assertBoundary("EvidenceBundle", Json.decode[EvidenceBundle](bundle).toOption.get)
    assertBoundary("AnswerResponse", Json.decode[AnswerResponse](answer).toOption.get)
  }

  test("source provenance and temporal graph evidence survive shared-boundary round trips") {
    val workWire = golden("WorkRecord")
    val edgeWire = golden("CoauthorEdge")
    val work = Json.decode[WorkRecord](workWire).toOption.get
    val edge = Json.decode[CoauthorEdge](edgeWire).toOption.get
    val workAfterBoundary =
      Json.decode[WorkRecord](Json.encodePretty(work).toOption.get).toOption.get
    val edgeAfterBoundary =
      Json.decode[CoauthorEdge](Json.encodePretty(edge).toOption.get).toOption.get

    assert(workAfterBoundary.provenance == work.provenance)
    assert(workAfterBoundary.provenance.sources.nonEmpty)
    assert(workAfterBoundary.provenance.pipelineRunId.nonEmpty)
    assert(edgeAfterBoundary.provenance == edge.provenance)
    assert(edgeAfterBoundary.provenance.sources.nonEmpty)
    assert(edgeAfterBoundary.provenance.pipelineRunId == workAfterBoundary.provenance.pipelineRunId)
    assert(edgeAfterBoundary.windowStartYear <= edgeAfterBoundary.windowEndYear)
    assert(edgeAfterBoundary.firstCollaborationYear >= edgeAfterBoundary.windowStartYear)
    assert(edgeAfterBoundary.lastCollaborationYear <= edgeAfterBoundary.windowEndYear)
  }

  test("the shared wire decoder rejects unknown fields and unsupported schema versions") {
    val original = golden("CoauthorEdge")
    val unknown = original.dropRight(1) + ",\"unexpected\":true}"
    assert(Json.decode[CoauthorEdge](unknown).isLeft)

    val root = ujson.read(original)
    root("schemaVersion") = ujson.Num(2)
    val unsupported = ujson.write(root)
    val result = Json.decode[CoauthorEdge](unsupported)
    assert(result.isLeft)
    assert(result.swap.toOption.get.codes.exists(_.wire == "UNSUPPORTED_SCHEMA_VERSION"))
  }
}
