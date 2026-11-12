package scholarchain.core

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.core.json.{Json, Utf8Order}
import scholarchain.core.model.*
import scholarchain.core.validation.ErrorCode

/**
 * Module contract tests for the JSON wire format: frozen golden examples, round trips, canonical
 * form, schema versions, and strict decoding.
 */
class WireFormatSpec extends AnyFunSuite with Matchers {
  import TestSupport.*

  for (c <- wireCases) {
    test(s"${c.name}: serializes exactly to the frozen golden file") {
      c.encodePretty shouldBe Right(c.golden)
    }

    test(s"${c.name}: the golden file decodes to the fixture value") {
      c.decode(c.golden) shouldBe Right(c.value)
    }

    test(s"${c.name}: compact JSON round-trips and re-encodes byte-identically") {
      val compact = c.encode.fold(e => fail(e), identity)
      c.decode(compact) shouldBe Right(c.value)
      compact shouldBe ujson.write(ujson.read(c.golden))
    }

    test(s"${c.name}: carries the current schemaVersion ${c.version}") {
      ujson.read(c.golden)("schemaVersion").num shouldBe c.version.toDouble
    }

    test(s"${c.name}: unsupported schema versions are rejected on read") {
      for (v <- (Seq(0, c.version + 1, -1, 999) ++ (1 until c.version)).distinct) {
        val codes = c.decodeCodes(set(c.golden, "schemaVersion", ujson.Num(v.toDouble)))
        withClue(s"schemaVersion $v: ") {
          codes should contain(ErrorCode.UnsupportedSchemaVersion)
        }
      }
    }

    test(s"${c.name}: a fractional or exponent schemaVersion is rejected, not truncated") {
      for (raw <- Seq("1.5", "1.0", "1e0")) {
        withClue(s"schemaVersion $raw: ") {
          c.decodeCodes(setRaw(c.golden, "schemaVersion", raw)) shouldBe Set(
            ErrorCode.MalformedJson
          )
        }
      }
    }

    test(s"${c.name}: unknown keys are rejected") {
      c.decodeCodes(set(c.golden, "unexpectedField", ujson.Str("x"))) shouldBe Set(
        ErrorCode.MalformedJson
      )
    }

    test(s"${c.name}: a missing schemaVersion key is rejected as MISSING") {
      c.decodeCodes(without(c.golden, "schemaVersion")) shouldBe Set(ErrorCode.Missing)
    }

    if (c.hasProvenance) {
      test(s"${c.name}: missing or null provenance is rejected") {
        c.decodeCodes(without(c.golden, "provenance")) shouldBe Set(ErrorCode.Missing)
        c.decodeCodes(set(c.golden, "provenance", ujson.Null)) should contain(ErrorCode.Missing)
      }

      test(s"${c.name}: provenance with no source record is rejected") {
        c.decodeCodes(set(c.golden, "provenance.sources", ujson.Arr())) should contain(
          ErrorCode.Missing
        )
      }

      test(s"${c.name}: an unsupported provenance schemaVersion is rejected") {
        c.decodeCodes(set(c.golden, "provenance.schemaVersion", ujson.Num(2))) should contain(
          ErrorCode.UnsupportedSchemaVersion
        )
      }
    }
  }

  test("golden files are in canonical form: keys sorted by unsigned UTF-8 order at every level") {
    def sorted(v: ujson.Value): Boolean = v match {
      case o: ujson.Obj =>
        val keys = o.value.keys.toVector
        keys == keys.sorted(using Utf8Order.ordering) && o.value.values.forall(sorted)
      case a: ujson.Arr => a.value.forall(sorted)
      case _ => true
    }
    for (c <- wireCases) withClue(c.name)(sorted(ujson.read(c.golden)) shouldBe true)
  }

  test("every schema family supports exactly its current version; only listed families are > 1") {
    for (f <- SchemaFamily.values) {
      withClue(f.wire) {
        f.current shouldBe bumpedFamilies.getOrElse(f.wire, 1)
        f.supported shouldBe Set(f.current)
      }
    }
    bumpedFamilies.keySet.subsetOf(SchemaFamily.values.map(_.wire).toSet) shouldBe true
  }

  test("every wire case's golden sits under the directory of its family's current version") {
    for (c <- wireCases) withClue(c.name) {
      val family = c.name.takeWhile(_ != '-')
      SchemaFamily.values.find(_.wire == family).map(_.current) match {
        case Some(v) => c.version shouldBe v
        case None => c.version shouldBe 1 // a nested value type such as Provenance
      }
    }
  }

  test("the superseded version 1 goldens of the bumped families are refused (breaking change)") {
    // VerificationReport and QueryAudit version 2 add required fields (Phase 10, L3 and N1), so
    // the version 1 wire form no longer decodes: first for its missing keys, and with the keys
    // supplied, for its unsupported schemaVersion.
    for ((name, v) <- retiredGoldens) withClue(s"$name v$v: ") {
      val old = golden(name, v)
      ujson.read(old)("schemaVersion").num shouldBe v.toDouble
      val c = wireCases.find(_.name == name).get
      c.decode(old).isLeft shouldBe true
      c.decodeCodes(old) should contain(ErrorCode.Missing)
      c.decodeCodes(set(c.golden, "schemaVersion", ujson.Num(v.toDouble))) shouldBe
        Set(ErrorCode.UnsupportedSchemaVersion)
    }
  }

  test("Option fields are written as null, never omitted, and a missing Option key is MISSING") {
    val j = ujson.read(golden("Topic"))
    j.obj.contains("parentTopicId") shouldBe true
    j("parentTopicId") shouldBe ujson.Null
    val c = wireCases.find(_.name == "Topic").get
    c.decodeCodes(without(golden("Topic"), "parentTopicId")) shouldBe Set(ErrorCode.Missing)
  }

  test("enums are written as their stable wire strings; unknown names fail decoding") {
    ujson.read(golden("CoauthorPairCandidate"))("provenance")("sources")(0)("source").str shouldBe
      "DBLP"
    val bad = set(golden("Provenance"), "sources.0.source", ujson.Str("Dblp"))
    Json.decode[Provenance](bad).fold(_.codes, _ => Set.empty) shouldBe Set(ErrorCode.MalformedJson)
  }

  test(
    "integer fields reject fractions and accept the exact quoted form ujson writes for large Longs"
  ) {
    val g = golden("CoauthorEdge")
    Json.decode[CoauthorEdge](setRaw(g, "jointPublicationCount", "2.5")).isLeft shouldBe true
    Json.decode[CoauthorEdge](setRaw(g, "jointPublicationCount", "\"2\"")).isLeft shouldBe true
    val bigTeam = Fixtures.metrics.copy(
      publicationCount = 1L,
      totalCoauthorOccurrences = 0L,
      distinctCoauthorCount = 0L,
      maximumCoauthorsOnOnePaper = 0L,
      averageCoauthorsPerPaper = 0.0,
      weightedDegree = 0.0,
      maximumTeamWorkIds = Vector(Fixtures.Work1)
    )
    val huge = Long.MaxValue - 1L
    val m = bigTeam.copy(
      publicationCount = huge,
      maximumTeamWorkIds = Vector(Fixtures.Work1)
    )
    val encoded = Json.encode(m).fold(e => fail(e.message), identity)
    encoded should include("\"publicationCount\":\"9223372036854775806\"")
    Json.decode[ResearcherMetrics](encoded) shouldBe Right(m)
  }

  test("writing validates: an invalid record cannot be encoded") {
    val invalid = Fixtures.edge.copy(jointPublicationCount = 0L)
    Json.encode(invalid).fold(_.codes, _ => Set.empty) should contain(ErrorCode.NumericRange)
  }

  test("malformed JSON text is a MALFORMED_JSON decode error") {
    Json.decode[Provenance]("{not json").fold(_.codes, _ => Set.empty) shouldBe Set(
      ErrorCode.MalformedJson
    )
    Json.decode[Provenance]("[]").fold(_.codes, _ => Set.empty) shouldBe Set(
      ErrorCode.MalformedJson
    )
  }

  test("decode errors name the offending JSON path") {
    val bad = setRaw(golden("Provenance"), "schemaVersion", "1.5")
    Json.decode[Provenance](bad).left.map(_.errors.errors.map(_.path)) shouldBe Left(
      Vector("$['schemaVersion']")
    )
  }
}
