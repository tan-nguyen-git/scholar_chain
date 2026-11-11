package scholarchain.storage.runtime

import org.scalatest.freespec.AnyFreeSpec
import org.scalatest.matchers.should.Matchers
import scholarchain.core.Fixtures
import scholarchain.core.model.{CollaborationMetric, OutputTable}
import scholarchain.core.ports.*
import scholarchain.storage.directory.LocalResearcherDirectory
import scholarchain.storage.fakes.FakeNeptunedataClient
import scholarchain.storage.load.LoadManifests
import scholarchain.storage.neptune.NeptuneGraphStore
import scholarchain.storage.parquet.TableRowSources

/**
 * The runtime reads over the REAL Phase 8 DBLP 1k export (run 0301), when it is on disk: every
 * table the runtime serves from is read through the production row source and core codecs, the read
 * model and the directory are built from it, and every runtime query runs through the Neptune
 * adapter over the local fake and through the local store, decoded by the core typed queries.
 *
 * It CANCELS without the export (git-ignored `target/phase8-spark/...`). Nothing is written. The
 * counts are local in-memory counts of this module; every identity in them is conditional on the
 * untuned `er-researcher-v1` policy, and the aggregate rows carry snapshot-level provenance.
 */
final class RuntimeExportSpec extends AnyFreeSpec with Matchers {
  private val sourceRunId = "run-8d1e2f3a-0301-4000-8000-000000000301"
  private val loadDirectory = new java.io.File(
    "target/phase8-spark/dblp-1000/analytics/v1/_load/graph=graph-v1-er-researcher-v1/" +
      s"run=$sourceRunId"
  ).getAbsoluteFile

  private lazy val loaded: AnalyticsExport.Loaded = {
    val manifests = LoadManifests
      .readAll(loadDirectory.getAbsolutePath)
      .fold(e => fail(s"the manifests did not read: ${e.render}"), identity)
    AnalyticsExport
      .read(new TableRowSources(), sourceRunId, manifests.s3.tables)
      .fold(e => fail(e.render), identity)
  }

  private lazy val model: AnalyticsReadModel =
    AnalyticsReadModel.build(loaded.tables).fold(e => fail(e), identity)

  private def requireExport(): Unit =
    if (!loadDirectory.isDirectory)
      cancel("the Phase 8 DBLP 1k export is not on this machine; this test runs only where it is")

  private def run[R](store: GraphStorePort, q: TypedGraphQuery[R]): (Vector[R], Boolean) = {
    val result = store.read(q.read.fold(e => fail(e), identity)).fold(e => fail(e.render), identity)
    q.decode(result).fold(e => fail(e), identity) -> result.truncated
  }

  "every runtime table of the export decodes, run scoped, with its rejections counted" in {
    requireExport()
    val byTable = loaded.reads.groupBy(_.table)
    AnalyticsExport.Tables.foreach(t => byTable.contains(t) shouldBe true)
    loaded.reads.foreach(r => r.rejections.size.toLong should be <= r.rowsRejected)
    AnalyticsExport.Tables.foreach { t =>
      val reads = byTable(t)
      info(
        s"${t.wire}: ${reads.size} references, rowsRead=${reads.map(_.rowsRead).sum}, " +
          s"rowsRejected=${reads.map(_.rowsRejected).sum}"
      )
    }
    info(s"total rowsRead=${loaded.rowsRead}, rowsRejected=${loaded.rowsRejected}")
    loaded.rowsRejected shouldBe 0L
  }

  "the read model builds from the export under one policy" in {
    requireExport()
    model.graphPolicyVersion shouldBe Some("graph-v1-er-researcher-v1")
    model.identityPolicyVersion shouldBe Some("er-researcher-v1")
    info(
      s"windows=${model.windowIds.size}, window pairs=${model.windowPairs.size}, " +
        s"diagnostics=${model.diagnostics.toVector.sorted.mkString(", ")}"
    )
    model.windowIds should not be empty
  }

  "every runtime query answers on the export, through Neptune over the fake and locally, alike" in {
    requireExport()
    val client = new FakeNeptunedataClient
    client.analytics = Some(model)
    val viaNeptune = new NeptuneGraphStore("scholarchain-graph", client, Fixtures.LoadRunId)
    val viaLocal = new LocalAnalyticsGraphStore("scholarchain-graph", model)
    var checked = 0
    def both[R](q: TypedGraphQuery[R]): Vector[R] = {
      val a = run(viaNeptune, q)
      a shouldBe run(viaLocal, q)
      checked += 1
      a._1
    }
    model.windowIds.foreach { w =>
      val summary = both(ComponentSummaryQuery(w))
      summary.size shouldBe 1
      RankingMetrics.all.foreach(m => both(RankResearchersQuery(w, m, 25)))
      BridgeRankingMeasure.values.foreach(m => both(BridgeRankingQuery(w, m, 25)))
      val ranked = both(RankResearchersQuery(w, CollaborationMetric.PublicationCount, 1000))
      ranked.take(5).foreach { r =>
        val component = both(ComponentOfResearcherQuery(r.researcherId, w))
        component.size shouldBe 1
        component.head.size should be <= summary.head.largestComponentSize
      }
      model.communityIds(w).take(5).foreach { c =>
        val s = both(CommunitySummaryQuery(c, w))
        val members = both(CommunityMembersQuery(c, w, 1000))
        s.size shouldBe 1
        members.size.toLong shouldBe s.head.size
        both(CrossCommunityEdgesQuery(c, w, 100))
      }
    }
    model.windowPairs.take(5).foreach { (p, n) =>
      val researcher = loaded.tables.windowDeltas
        .find(d => d.previousWindowId == p && d.nextWindowId == n)
        .get
        .researcherId
      both(TemporalComparisonQuery(researcher, p, n)).size shouldBe 1
    }
    info(s"$checked typed runtime reads compared through Neptune-over-fake and the local store")
    checked should be > 0
  }

  "the researcher directory builds from the export and never auto-selects" in {
    requireExport()
    val directory = LocalResearcherDirectory
      .build(
        loaded.researchers,
        loaded.authorships,
        AnalyticsExport.directoryVersionOf(sourceRunId)
      )
      .fold(e => fail(e), identity)
    directory.size shouldBe loaded.researchers.size
    val sample = loaded.researchers.take(25)
    var ambiguous = 0
    sample.foreach { r =>
      val q = ResearcherNameQuery.of(r.displayName, 0.8, 10, r.identityPolicyVersion)
      val result =
        directory.lookup(q.fold(e => fail(e), identity)).fold(e => fail(e.render), identity)
      result.candidates.map(_.researcherId) should contain(r.researcherId)
      if (result.candidates.size > 1) ambiguous += 1
    }
    info(
      s"directory: ${directory.size} researchers from ${loaded.researchers.size} rows, " +
        s"${loaded.authorships.size} authorships; ${sample.size} display-name lookups at floor " +
        s"0.8, $ambiguous returned more than one candidate; " +
        s"diagnostics=${directory.diagnostics.toVector.sorted.mkString(", ")}"
    )
    loaded.reads.count(_.table == OutputTable.CanonicalResearchers) shouldBe 1
  }
}
