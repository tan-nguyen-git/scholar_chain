package scholarchain.endtoend

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers

/**
 * THE BENCHMARK SUITE ON THE DBLP 1k EXPORT (stage S12). The export is git-ignored
 * (`target/phase8-spark/dblp-1000/analytics/v1/`, run 0301): every test here CANCELS when it is
 * absent and says so, so a fresh clone runs none of them. Labels were derived from the upstream
 * Hadoop and entity-resolution JSONL by a stand-alone script, not from the Spark parquet the system
 * reads (see `derivationRules` in `benchmark/v1/dblp-1k.json`). The script is committed under
 * `tests/resources/benchmark/derive/` with a README that names its inputs (review finding F10).
 *
 * No semantic ports are wired here: the DBLP semantic corpus is not embedded in this suite, so
 * semantic retrieval on the export is NOT evaluated (a reported gap).
 */
final class DblpBenchmarkSpec extends AnyFunSuite with Matchers {
  private val suite = Benchmark.load("/benchmark/v1/dblp-1k.json")
  private def need(): RuntimeWorlds.Dblp.Loaded = {
    assume(
      RuntimeWorlds.Dblp.present,
      "the git-ignored Phase 8 DBLP 1k export is absent: DBLP benchmark NOT run on this machine"
    )
    RuntimeWorlds.Dblp.loaded.get
  }

  private lazy val scored: Vector[Benchmark.Scored] = {
    val l = RuntimeWorlds.Dblp.loaded.get
    suite.questions.zipWithIndex.map((q, i) =>
      Benchmark.score(RuntimeWorlds.Dblp.world(l), q, 20_000 + i)
    )
  }

  test("the DBLP suite is versioned and pending approval; the export loads without rejections") {
    suite.version shouldBe "1.0.0"
    suite.approval shouldBe "PENDING_HUMAN_APPROVAL"
    suite.questions.size should be >= 10
    val l = need()
    info(
      s"export rows read=${l.rowsRead}, rejected=${l.rowsRejected}; graph rows written by the " +
        s"Neptune loader into the fake=${l.graphRowsWritten}"
    )
    l.rowsRejected shouldBe 0L
  }

  suite.questions.zipWithIndex.foreach { (q, i) =>
    test(s"${q.id} [${q.category}] ${q.question}") {
      need()
      val s = scored(i)
      withClue(
        s"${q.id} failed graph checks: " +
          s.failed.map(c => s"${c.name} [${c.observed.take(600)}]").mkString(" ;; ") + "\n"
      ) {
        s.failed shouldBe empty
      }
    }
  }

  // Review finding F7 and human decision 13 (Phase 9 rag round 3): the audit record's OWN provenance
  // lives in its body and is never collapsed; the provenance handed to the object store (which the
  // S3 adapter keeps in object metadata, capped at 1536 base64 characters) is the RUN-LEVEL
  // provenance only (`AuditWrite.metadataProvenance`, built by `AuditStage.metadataProvenance`).
  // This MEASURES the metadata provenance size each DBLP audit write actually used, checks that it
  // is the run-level provenance of this configuration and query, and asserts the cap
  // (RuntimeLimits.maxAuditProvenanceChars default) and a complete audit write for every question.
  // The body size is reported for information only (no cap applies to object content).
  test(
    "measure: DBLP audit metadata provenance size per question, within the cap, write complete"
  ) {
    val l = need()
    val cap = scholarchain.rag.runtime.RuntimeLimits().maxAuditProvenanceChars
    val config = RuntimeWorlds.Dblp.config(l.graphSources)
    val rows = scored.zipWithIndex.flatMap { (s, i) =>
      s.result.map { r =>
        val qid = RuntimeWorlds.queryId(20_000 + i)
        val expected = scholarchain.rag.runtime.AuditStage
          .metadataProvenance(config, qid)
          .fold(e => fail(e), identity)
        val meta = r.auditWrite.metadataProvenance
        val size = meta.map(p =>
          scholarchain.rag.runtime.AuditStage.provenanceBase64Chars(p).fold(e => fail(e), identity)
        )
        val bodySize = scholarchain.rag.runtime.AuditStage
          .provenanceBase64Chars(r.audit.provenance)
          .fold(e => fail(e), identity)
        (s.question.id, size, meta.contains(expected), bodySize, r.auditWrite)
      }
    }
    rows.foreach((id, size, isRunLevel, bodySize, w) =>
      info(
        s"$id audit metadata provenance base64=${size.getOrElse("absent")} chars (cap $cap), " +
          s"run-level=$isRunLevel, body provenance base64=$bodySize chars (no cap), " +
          s"complete=${w.complete}" + (if (w.errors.isEmpty) "" else s" errors=${w.errors}")
      )
    )
    rows.size shouldBe suite.questions.size
    val absent = rows.filter(_._2.isEmpty).map(_._1)
    val notRunLevel = rows.filterNot(_._3).map(_._1)
    val over = rows.filter(_._2.exists(_ > cap)).map(r => s"${r._1}=${r._2.get}")
    val incomplete = rows.filterNot(_._5.complete).map(r => s"${r._1}: ${r._5.errors}")
    withClue(
      s"metadata provenance absent: $absent; not the run-level provenance: $notRunLevel; " +
        s"over the cap: $over; incomplete: $incomplete\n"
    ) {
      absent shouldBe empty
      notRunLevel shouldBe empty
      over shouldBe empty
      incomplete shouldBe empty
    }
  }

  // Traceability kept (human decision 13): the stored audit OBJECT body, read back through the S3
  // adapter, names every distinct source of every bundle item, while the object's metadata
  // provenance is the run-level one returned in `AuditWrite.metadataProvenance`. Run on the
  // named-researcher questions whose audits were over the cap in round 3 (DB-03, DB-05, DB-06,
  // DB-11), each in a fresh world so only its own object is stored.
  test("traceability: the stored DBLP audit body names every distinct bundle source") {
    val l = need()
    val ids = Vector("DB-03", "DB-05", "DB-06", "DB-11")
    ids.zipWithIndex.foreach { (id, i) =>
      val q = suite.questions.find(_.id == id).getOrElse(fail(s"$id is not in the DBLP suite"))
      val w = RuntimeWorlds.Dblp.world(l)
      val qid = RuntimeWorlds.queryId(24_000 + i)
      val r = w.workflow().run(qid, w.expand(q.question)).fold(e => fail(e), identity)
      withClue(s"$id: ") {
        r.auditWrite.complete shouldBe true
        val bundleSources =
          r.evidence.toVector.flatMap(_.bundle.items.flatMap(_.provenance.sources)).distinct
        bundleSources should not be empty
        val stored = w.stores.objects
          .get(
            scholarchain.core.ports.ObjectRef(
              w.config.auditBucket,
              scholarchain.rag.runtime.AuditStage.objectKey(qid)
            ),
            None
          )
          .fold(e => fail(e.render), identity)
        val body = scholarchain.core.json.Json
          .decode[scholarchain.core.model.QueryAudit](stored.content.utf8)
          .fold(e => fail(e.toString), identity)
        body shouldBe r.audit
        val missing = bundleSources.filterNot(body.provenance.sources.contains)
        withClue(s"bundle sources missing from the stored audit body: $missing\n") {
          missing shouldBe empty
        }
        Some(stored.provenance) shouldBe r.auditWrite.metadataProvenance
        info(
          s"$id stored audit body names ${body.provenance.sources.size} sources " +
            s"(${bundleSources.size} distinct bundle sources); metadata provenance names " +
            s"${stored.provenance.sources.size}"
        )
      }
    }
  }

  test("report: DBLP deterministic graph results (semantic retrieval not wired on the export)") {
    need()
    Benchmark.report(suite, scored).foreach(info(_))
    scored.flatMap(_.semantic).map(_.retrieved).sum shouldBe 0
  }
}
