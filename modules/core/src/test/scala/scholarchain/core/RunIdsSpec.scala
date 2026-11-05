package scholarchain.core

import java.util.UUID

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.core.ids.{IdKind, RunIds, StableIds}
import scholarchain.core.model.*

/** Run IDs are unique and timestamp-independent; run manifests make runs comparable. */
class RunIdsSpec extends AnyFunSuite with Matchers {
  import Fixtures.*

  test("10,000 generated run IDs are distinct and well-formed") {
    val ids = Vector.fill(10000)(RunIds.newRunId())
    ids.distinct.size shouldBe ids.size
    ids.foreach(id => IdKind.Run.isValid(id) shouldBe true)
  }

  test("run and query IDs are random version 4 UUIDs: no time or node component") {
    val ids = Vector.fill(100)(RunIds.newRunId()) ++ Vector.fill(100)(RunIds.newQueryId())
    for (id <- ids) {
      val u = UUID.fromString(id.drop(4))
      u.version shouldBe 4
      u.variant shouldBe 2
    }
  }

  test("time-based UUIDs (version 1 and version 7) are refused") {
    val v1 = UUID.fromString("6ba7b810-9dad-11d1-80b4-00c04fd430c8")
    val v7 = UUID.fromString("017f22e2-79b0-7cc3-98c4-dc0c0c07398f")
    v1.version shouldBe 1
    v7.version shouldBe 7
    RunIds.runIdFrom(v1).isLeft shouldBe true
    RunIds.runIdFrom(v7).isLeft shouldBe true
    IdKind.Run.isValid("run-" + v1.toString) shouldBe false
    IdKind.Run.isValid("run-" + v7.toString) shouldBe false
    RunIds.runIdFrom(UUID.fromString("1b4e28ba-2fa1-4d3b-a3f5-ef19b5a7633b")) shouldBe Right(RunId)
  }

  test("reproducibility key vector, computed independently from the documented formula") {
    StableIds.textHash("cfg") shouldBe
      "sha256:e67d23e7820c49a8051dac2831f38290f5e72f66c8db5079eeb60d82f14894c0"
    manifest.reproducibilityKey shouldBe
      "sha256:c7719589e4dae2035ee60900723c3b74440b28c7c8c4cde3393e09471e84bbdf"
  }

  test("two runs of the same inputs get different run IDs but the same reproducibility key") {
    val other = Fixtures.ok(
      RunManifest.create(
        RunIds.newRunId(),
        manifest.codeVersion,
        manifest.configDigest,
        manifest.inputSnapshots.reverse,
        manifest.transformationIds.reverse,
        Vector(RunId)
      )
    )
    other.runId should not be manifest.runId
    other.reproducibilityKey shouldBe manifest.reproducibilityKey
  }

  test("the reproducibility key changes when code, config, inputs or transformations change") {
    val base = manifest
    def key(m: Either[?, RunManifest]) = m.fold(e => fail(e.toString), _.reproducibilityKey)
    def again(
        code: String = base.codeVersion,
        cfg: String = base.configDigest,
        snaps: Vector[SnapshotRef] = base.inputSnapshots,
        tx: Vector[String] = base.transformationIds
    ) = key(RunManifest.create(RunId, code, cfg, snaps, tx, Vector.empty))
    again(code = "git-fffffff") should not be base.reproducibilityKey
    again(cfg = StableIds.textHash("cfg2")) should not be base.reproducibilityKey
    again(snaps = base.inputSnapshots.take(1)) should not be base.reproducibilityKey
    again(tx = Vector("spark.build-graph")) should not be base.reproducibilityKey
    again() shouldBe base.reproducibilityKey
  }

  test("a dataset snapshot ID is a pure function of dataset ID and version") {
    SnapshotRef(SourceType.Dblp, "dblp", "2026-10-01").snapshotId shouldBe
      "snap:c2dbfa3b7fc22f1f30b2cf965b6df9d7fecf1bdf17302c06bfd05f96d87eb0cc"
  }
}
