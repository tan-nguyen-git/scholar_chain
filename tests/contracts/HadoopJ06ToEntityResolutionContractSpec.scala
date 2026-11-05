package scholarchain.contracts

import java.nio.file.{Files, Path as NioPath}

import org.apache.hadoop.fs.Path
import org.apache.hadoop.mapreduce.Job
import org.scalatest.funsuite.AnyFunSuite
import scholarchain.core.ids.StableIds
import scholarchain.core.json.{Json, Utf8Order}
import scholarchain.core.model.*
import scholarchain.entityresolution.features.{Features, MentionView, NameStats}
import scholarchain.entityresolution.matching.{Blocking, PolicyStore, Resolver}
import scholarchain.hadoop.blocking.BlockFx
import scholarchain.hadoop.runtime.Jobs
import scholarchain.hadoop.testkit.Fx

/**
 * Cross-module contract: the REAL Hadoop J05/J06 output (local runner) is consumed by the
 * entity-resolution module. The policy that drives Hadoop is the ER resource (not Hadoop's copy),
 * so a drift in either module breaks this test.
 */
final class HadoopJ06ToEntityResolutionContractSpec extends AnyFunSuite {

  private val tmp = Fx.tempDir("er-j06-contract")

  private def p(path: NioPath): Path = new Path(path.toUri)

  /** The shipped ER policy with another block size and oversize policy (kinds unchanged). */
  private def policyJson(max: Int, oversize: String): String = {
    val o = ujson.read(PolicyStore.canonical(PolicyStore.default))
    o("maxBlockSize") = max
    o("oversizePolicy") = oversize
    o("policyVersion") = s"er-researcher-v1-contract-max$max"
    ujson.write(o)
  }

  private val orcidA = "0000-0002-1825-0097"

  private def works: Vector[WorkRecord] = {
    val rnd = new java.util.Random(20261105L)
    val firsts = Vector("Wei", "W.", "Jörg", "Joerg", "Ana", "Li", "Zoë")
    val sur = Vector("Zhang", "Müller", "Mueller", "Garcia", "Li", "Wang")
    val venues = Vector("conf/a", "conf/b", "journals/c")
    val synthetic = (0 until 60).map { i =>
      val k = 2 + rnd.nextInt(3)
      val names =
        (0 until k).map(_ => firsts(rnd.nextInt(firsts.size)) + " " + sur(rnd.nextInt(sur.size)))
      val v = venues(rnd.nextInt(venues.size))
      BlockFx.dblpWork(s"$v/W$i", names, Some(2015 + rnd.nextInt(8)))
    }.toVector
    val withIds = Vector(
      BlockFx.work(
        "dblp:conf/a/O1",
        SourceType.Dblp,
        "dblp",
        "2026-11-01",
        "conf/a/O1",
        Vector("Jane Doe", "Bo Chen"),
        Some(2020),
        orcids = Map(1 -> orcidA)
      ),
      BlockFx.work(
        "dblp:conf/b/O2",
        SourceType.Dblp,
        "dblp",
        "2026-11-01",
        "conf/b/O2",
        Vector("Jane Doe", "Cy Dun"),
        Some(2021),
        orcids = Map(1 -> orcidA)
      ),
      BlockFx.work(
        "openalex:W77",
        SourceType.OpenAlex,
        "openalex",
        "2026-10-14",
        "W77",
        Vector("Jane Q. Doe", "Bo Chen"),
        Some(2020),
        orcids = Map(1 -> orcidA),
        affiliations = Map(1 -> Vector("openalex:I1")),
        venueId = None
      )
    )
    synthetic ++ withIds
  }

  private final class Run(val root: NioPath, partitions: Int, val policy: String) {
    val conf = Jobs.localConf(root.resolve("hadoop-tmp").toString)
    val cfg: RunConfigAlias = Fx.cfg(partitions = partitions)
    private def go(job: Job): Unit = { Jobs.run(job); () }

    val in: NioPath = BlockFx.writeWorks(root.resolve("in"), works)
    val j05: NioPath = root.resolve("j05")
    val j05b: NioPath = root.resolve("j05b")
    val j06: NioPath = root.resolve("j06")

    go(Jobs.blocking(conf, cfg, policy, Seq(p(in)), p(j05)))
    val reblocked: Boolean = Files.isDirectory(j05.resolve("reblock"))
    if (reblocked) go(Jobs.reblock(conf, cfg, policy, Seq(p(j05.resolve("reblock"))), p(j05b)))
    val inputs: Seq[NioPath] =
      Seq(j05.resolve("blocks")) ++
        (if (reblocked && Files.isDirectory(j05b.resolve("fallback-blocks")))
           Seq(j05b.resolve("fallback-blocks"))
         else Nil)
    go(Jobs.candidateJoin(conf, cfg, policy, inputs.map(p), p(j06)))

    val candidateLines: Vector[String] = Fx.lines(j06.resolve("candidates"))
    val candidates: Vector[MatchCandidate] = candidateLines.map(l =>
      Json
        .decode[MatchCandidate](l)
        .fold(e => fail(s"J06 line does not decode as core MatchCandidate: ${e.message}"), identity)
    )
    val oversize: Vector[OversizeBlock] =
      if (Files.isDirectory(j05.resolve("oversize")))
        Fx.lines(j05.resolve("oversize")).map(l => Json.decode[OversizeBlock](l).toOption.get)
      else Vector.empty
  }

  private type RunConfigAlias = scholarchain.hadoop.common.RunConfig

  private val inputs = works
  private val views: Vector[MentionView] = inputs.flatMap(w => MentionView.fromWork(w))
  private val viewById: Map[String, MentionView] = views.map(v => v.mentionId -> v).toMap
  private val sourceRefOfWork: Map[String, SourceRef] =
    inputs.map(w => w.workId -> w.provenance.sources.head).toMap

  private lazy val reblockRun = new Run(tmp.resolve("max6"), 3, policyJson(6, "FALLBACK_KEYS"))
  private lazy val recordOnlyRun = new Run(tmp.resolve("rec"), 2, policyJson(6, "RECORD_ONLY"))
  private lazy val plainRun = new Run(tmp.resolve("max300"), 3, policyJson(300, "FALLBACK_KEYS"))

  private def policyOf(json: String): MatchPolicy =
    PolicyStore.decode(json).fold(m => fail(m), identity)

  test("the scenario really exercises oversize blocks, fallback keys and multi-key pairs") {
    val r = reblockRun
    assert(r.reblocked, "no block exceeded the maximum block size")
    assert(r.oversize.nonEmpty && r.oversize.forall(_.maxBlockSize == 6))
    assert(r.candidates.exists(_.blockingKeys.exists(!_.primary)), "no fallback-key candidate")
    assert(r.candidates.exists(_.blockingKeys.size >= 2), "no candidate with merged keys")
    assert(r.candidates.size > 50)
  }

  test("every J06 line decodes as a core MatchCandidate; ids are derived and unique") {
    Seq(reblockRun, recordOnlyRun, plainRun).foreach { r =>
      assert(r.candidates.nonEmpty)
      assert(r.candidates.map(_.candidateId).distinct.size == r.candidates.size)
      r.candidates.foreach { c =>
        assert(c.linkKind == LinkKind.MentionToResearcher)
        assert(
          Right(c.candidateId) ==
            StableIds.candidateId(c.linkKind, c.sourceRecordId, c.targetId),
          c.candidateId
        )
      }
    }
  }

  test(
    "pair order is canonical (source < target in unsigned UTF-8) and no self or same-work pair"
  ) {
    Seq(reblockRun, recordOnlyRun, plainRun).foreach { r =>
      r.candidates.foreach { c =>
        assert(Utf8Order.compare(c.sourceRecordId, c.targetId) < 0, c.candidateId)
        val (a, b) = (viewById(c.sourceRecordId), viewById(c.targetId))
        assert(
          a.mentionId != b.mentionId && a.workId != b.workId,
          s"same-work pair ${c.candidateId}"
        )
      }
    }
  }

  test("candidate ids are stable across reducer counts and across repeated runs") {
    val policy = policyJson(6, "FALLBACK_KEYS")
    val one = new Run(tmp.resolve("stable-1"), 1, policy)
    val four = new Run(tmp.resolve("stable-4"), 4, policy)
    val again = new Run(tmp.resolve("stable-again"), 3, policy)
    val ref = reblockRun.candidates.map(_.candidateId).toSet
    assert(one.candidates.map(_.candidateId).toSet == ref)
    assert(four.candidates.map(_.candidateId).toSet == ref)
    assert(again.candidates.map(_.candidateId).toSet == ref)
    assert(one.candidateLines.sorted == reblockRun.candidateLines.sorted)
    assert(four.candidateLines.sorted == reblockRun.candidateLines.sorted)
    assert(again.candidateLines == reblockRun.candidateLines, "same run, different bytes")
  }

  test("provenance survives: run id, transformation, and the source records of both endpoints") {
    Seq(reblockRun, recordOnlyRun, plainRun).foreach { r =>
      r.candidates.foreach { c =>
        assert(c.provenance.pipelineRunId == Fx.RunId, c.candidateId)
        assert(c.provenance.transformationId == "hadoop.candidate-join")
        assert(c.provenance.sources.nonEmpty)
        val expected = Set(
          sourceRefOfWork(viewById(c.sourceRecordId).workId),
          sourceRefOfWork(viewById(c.targetId).workId)
        )
        assert(
          expected.subsetOf(c.provenance.sources.toSet),
          s"${c.candidateId} lost an endpoint source: ${c.provenance.sources} vs $expected"
        )
        val known = inputs.map(_.provenance.sources.head).toSet
        assert(c.provenance.sources.forall(known.contains), "an invented source record")
      }
    }
  }

  test("the ER module scores the candidate under the same id (PairEvaluation.candidateId)") {
    val policy = policyOf(policyJson(6, "FALLBACK_KEYS"))
    val stats = NameStats.of(views)
    val cfg = scholarchain.entityresolution.features.FeatureConfig.default
    reblockRun.candidates.foreach { c =>
      val e =
        Resolver.evaluate(viewById(c.sourceRecordId), viewById(c.targetId), policy, stats, cfg)
      assert(e.candidateId == c.candidateId)
      assert(e.source.mentionId == c.sourceRecordId && e.target.mentionId == c.targetId)
    }
  }

  test("Hadoop raw features equal the ER reference on real J06 output (numerically)") {
    Seq(reblockRun, plainRun).foreach { r =>
      r.candidates.foreach { c =>
        val expected = Features.rawFeatures(viewById(c.sourceRecordId), viewById(c.targetId))
        assert(c.rawFeatures.keySet == expected.keySet, c.candidateId)
        expected.foreach((k, v) => assert(math.abs(c.rawFeatures(k) - v) <= 1e-12, s"$k"))
      }
    }
  }

  test("the blocking keys on each candidate are keys that ER computes for BOTH endpoints") {
    reblockRun.candidates.foreach { c =>
      c.blockingKeys.foreach { k =>
        val a = Blocking.keysFor(viewById(c.sourceRecordId), k.kind)
        val b = Blocking.keysFor(viewById(c.targetId), k.kind)
        assert(a.contains(k.value) && b.contains(k.value), s"${c.candidateId} ${k.kind} ${k.value}")
        assert(k.blockSize >= 2 && k.blockSize <= 6, s"${c.candidateId} block size ${k.blockSize}")
      }
    }
  }

  test("ER's own bounded blocking yields exactly the Hadoop candidate pairs and keys") {
    Seq(
      (reblockRun, "FALLBACK_KEYS", 6),
      (recordOnlyRun, "RECORD_ONLY", 6),
      (plainRun, "FALLBACK_KEYS", 300)
    ).foreach { (r, oversize, max) =>
      val policy = policyOf(policyJson(max, oversize))
      val prov = r.candidates.head.provenance
      val er = Blocking.block(views.sortBy(_.mentionId), policy, prov)
      val erPairs = er.pairs.map { pr =>
        val (s, t) = Resolver.ordered(pr.a, pr.b)
        (s.mentionId, t.mentionId) -> pr.keys
      }.toMap
      val hdPairs = r.candidates.map(c => (c.sourceRecordId, c.targetId) -> c.blockingKeys).toMap
      assert(erPairs.keySet == hdPairs.keySet, s"$oversize/$max: pair sets differ")
      erPairs.foreach((k, v) => assert(hdPairs(k) == v, s"$oversize/$max keys of $k"))
    }
  }

  test("the primary oversize blocks Hadoop wrote equal the ones ER reports; none is dropped") {
    val policy = policyOf(policyJson(6, "FALLBACK_KEYS"))
    val er =
      Blocking.block(views.sortBy(_.mentionId), policy, reblockRun.candidates.head.provenance)
    def sig(b: OversizeBlock) = (b.keyKind, b.keyValue, b.primary, b.blockSize)
    val erPrimary = er.oversize.filter(_.primary).map(sig).toSet
    val hdPrimary = reblockRun.oversize.filter(_.primary).map(sig).toSet
    assert(erPrimary.nonEmpty && erPrimary == hdPrimary)
    reblockRun.oversize.foreach { o =>
      assert(o.provenance.pipelineRunId == Fx.RunId && o.provenance.sources.nonEmpty)
      assert(o.sampleMemberIds.forall(viewById.contains), "sample member is not a real mention")
    }
  }

  test("the ER consumer builds valid ReviewItems from real candidates (provenance carries refs)") {
    reblockRun.candidates.take(40).foreach { c =>
      val a = viewById(c.sourceRecordId)
      val b = viewById(c.targetId)
      val item = ReviewItem.create(
        c,
        a.sourceRef,
        b.sourceRef,
        MatchPath.Probabilistic,
        SplitTag.Tuning,
        "er-researcher-v1",
        c.provenance
      )
      assert(item.isRight, s"${c.candidateId}: $item")
      assert(item.toOption.get.candidateId == c.candidateId)
    }
  }

  test("tampering with a real J06 line is rejected by the core decoder (consumer is strict)") {
    val line = reblockRun.candidateLines.head
    val o = ujson.read(line).obj
    def mutate(f: ujson.Obj => Unit): String = {
      val c = ujson.read(line).asInstanceOf[ujson.Obj]; f(c); ujson.write(c)
    }
    val swapped = mutate(c => {
      val s = c("sourceRecordId"); c("sourceRecordId") = c("targetId"); c("targetId") = s
    })
    val noSources = mutate(c => c("provenance")("sources") = ujson.Arr())
    val noProv = mutate(c => c.value.remove("provenance"))
    val extra = mutate(c => c("score") = 0.9)
    val reserved = mutate(c => c("rawFeatures")("score") = 0.9)
    val badId = mutate(c => c("candidateId") = "mc:" + "0" * 64)
    Vector(swapped, noSources, noProv, extra, reserved, badId).zipWithIndex.foreach((bad, i) =>
      assert(Json.decode[MatchCandidate](bad).isLeft, s"mutation $i was accepted")
    )
    assert(o("candidateId").str.startsWith("mc:"))
  }
}
