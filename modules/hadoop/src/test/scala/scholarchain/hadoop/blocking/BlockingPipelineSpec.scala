package scholarchain.hadoop.blocking

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path as NioPath}
import java.util.zip.GZIPInputStream

import org.apache.hadoop.fs.Path
import org.apache.hadoop.mapreduce.Job
import org.scalatest.funsuite.AnyFunSuite
import scholarchain.core.json.{Json, Utf8Order}
import scholarchain.core.model.*
import scholarchain.hadoop.common.*
import scholarchain.hadoop.runtime.{Jobs, StageReport}
import scholarchain.hadoop.testkit.Fx

/**
 * J05 and J06 on the Hadoop local runner (real shuffle, secondary sort, partitioner and reducers),
 * checked against an independent in-memory model of the blocking definition, then on a bounded real
 * prefix of the DBLP 1k cohort against a checked expected output.
 */
final class BlockingPipelineSpec extends AnyFunSuite {

  private def p(path: NioPath): Path = new Path(path.toUri)

  private val tmp = Fx.tempDir("blocking-spec")

  private final class Stages(root: NioPath, partitions: Int = 3) {
    val conf = Jobs.localConf(root.resolve("hadoop-tmp").toString)
    val cfg: RunConfig = Fx.cfg(partitions = partitions)
    val counters = scala.collection.mutable.LinkedHashMap.empty[String, Map[String, Long]]

    private def done(name: String, job: Job): Unit = {
      Jobs.run(job)
      counters(name) = StageReport.counters(job).toMap
    }

    def blocking(policy: String, works: NioPath, out: NioPath): Unit =
      done("J05", Jobs.blocking(conf, cfg, policy, Seq(p(works)), p(out)))

    def reblock(policy: String, reblockDir: NioPath, out: NioPath): Unit =
      done("J05b", Jobs.reblock(conf, cfg, policy, Seq(p(reblockDir)), p(out)))

    def candidates(policy: String, inputs: Seq[NioPath], out: NioPath): Unit =
      done("J06", Jobs.candidateJoin(conf, cfg, policy, inputs.map(p), p(out)))

    /** Runs J05, J05b when there is something to reblock, and J06. Returns the J06 output dir. */
    def chain(policy: String, works: NioPath, name: String = "run"): NioPath = {
      val j05 = root.resolve(s"$name-j05")
      val j05b = root.resolve(s"$name-j05b")
      val j06 = root.resolve(s"$name-j06")
      blocking(policy, works, j05)
      val hasReblock = Files.isDirectory(j05.resolve("reblock"))
      if (hasReblock) reblock(policy, j05.resolve("reblock"), j05b)
      val inputs = Seq(j05.resolve("blocks")) ++
        (if (hasReblock && Files.isDirectory(j05b.resolve("fallback-blocks")))
           Seq(j05b.resolve("fallback-blocks"))
         else Nil)
      candidates(policy, inputs, j06)
      root
    }
  }

  // ---- the independent model ---------------------------------------------------------------------

  private final case class Model(
      pairs: Map[(String, String), Vector[BlockingKey]],
      oversize: Vector[(BlockingKeyKind, String, Boolean, Long)],
      sameWorkSkipped: Long
  )

  /** The reference algorithm (groups, oversize, one reblock pass, shared active keys) in memory. */
  private def model(ms: Vector[Member], policy: BlockingPolicy): Model = {
    val max = policy.maxBlockSize
    type K = (BlockingKeyKind, String)
    def groups(idx: Iterable[Int], kinds: Vector[BlockingKeyKind]): Map[K, Vector[Int]] =
      idx
        .flatMap(i => kinds.flatMap(k => ms(i).keysFor(k).map(v => (k, v) -> i)))
        .groupBy(_._1)
        .view
        .mapValues(_.map(_._2).toVector.distinct.sorted)
        .toMap
    val primary = groups(ms.indices, policy.primaryKinds)
    val over = primary.filter(_._2.size > max)
    val active1 = primary.filter((_, v) => v.size >= 2 && v.size <= max)
    val overMembers = over.values.flatten.toVector.distinct.sorted
    val fallback =
      if (policy.reblock) groups(overMembers, policy.fallbackKinds) else Map.empty[K, Vector[Int]]
    val fallbackOver = fallback.filter(_._2.size > max)
    val active2 = fallback.filter((_, v) => v.size >= 2 && v.size <= max)
    val active: Map[K, (Vector[Int], Boolean)] =
      active1.view.mapValues((_, true)).toMap ++ active2.view.mapValues((_, false)).toMap
    var pairs = Map.empty[(String, String), Vector[BlockingKey]]
    var sameWork = 0L
    active.foreach { case ((kind, value), (idx, isPrimary)) =>
      for (x <- idx.indices; y <- (x + 1) until idx.size) {
        val (a, b) = (ms(idx(x)), ms(idx(y)))
        if (a.work == b.work) sameWork += 1
        else {
          val (s, t) = if (Utf8Order.compare(a.id, b.id) < 0) (a.id, b.id) else (b.id, a.id)
          pairs = pairs.updated(
            (s, t),
            pairs.getOrElse((s, t), Vector.empty) :+ BlockingKey(
              kind,
              value,
              isPrimary,
              idx.size.toLong
            )
          )
        }
      }
    }
    Model(
      pairs.view.mapValues(_.sorted(using BlockingKey.ordering)).toMap,
      over.toVector.map((k, v) => (k._1, k._2, true, v.size.toLong)) ++
        fallbackOver.toVector.map((k, v) => (k._1, k._2, false, v.size.toLong)),
      sameWork
    )
  }

  /**
   * Deterministic synthetic works: a small name pool creates common-name blocks and shared keys.
   */
  private def synthetic(n: Int): Vector[WorkRecord] = {
    val rnd = new java.util.Random(20261105L)
    val firsts = Vector("Wei", "W.", "Jörg", "Ana", "Li")
    val sur = Vector("Zhang", "Müller", "Garcia", "Li", "Wang", "Kim")
    val venues = Vector("conf/a", "conf/b", "journals/c")
    (0 until n).map { i =>
      val k = 2 + rnd.nextInt(3)
      val names =
        (0 until k).map(_ => firsts(rnd.nextInt(firsts.size)) + " " + sur(rnd.nextInt(sur.size)))
      val v = venues(rnd.nextInt(venues.size))
      BlockFx.dblpWork(s"$v/W$i", names, Some(2015 + rnd.nextInt(8)))
    }.toVector
  }

  private def members(ws: Seq[WorkRecord]): Vector[Member] =
    ws.toVector.zipWithIndex.flatMap((w, i) =>
      Member.fromWork(w, f"works/part-0#${i.toLong * 100}%020d#")
    )

  private def candidatesOf(dir: NioPath): Vector[MatchCandidate] =
    Fx.lines(dir.resolve("candidates")).map(l => Json.decode[MatchCandidate](l).toOption.get)

  private def key(c: MatchCandidate) = (c.sourceRecordId, c.targetId)

  private def check(policyJson: String, ws: Vector[WorkRecord], name: String): (Stages, Model) = {
    val root = tmp.resolve(name)
    val worksDir = BlockFx.writeWorks(root.resolve("in"), ws)
    val stages = new Stages(root)
    stages.chain(policyJson, worksDir)
    val policy = BlockingPolicy.fromJson(policyJson)
    val expected = model(members(ws), policy)
    val got = candidatesOf(root.resolve("run-j06"))
    assert(got.map(key).toSet == expected.pairs.keySet, "candidate pairs differ from the model")
    assert(got.size == expected.pairs.size, "a pair was emitted twice")
    val byMember = members(ws).map(m => m.id -> m).toMap
    got.foreach { c =>
      assert(c.blockingKeys == expected.pairs(key(c)), s"keys of ${key(c)}")
      assert(c.rawFeatures == byMember(c.sourceRecordId).rawFeatures(byMember(c.targetId)))
      assert(c.provenance.pipelineRunId == Fx.RunId && c.provenance.sources.nonEmpty)
      assert(c.provenance.transformationId == BlockCtr.JoinTx)
    }
    (stages, expected)
  }

  test(
    "J05 and J06 equal the in-memory model: oversize primary blocks, fallback keys, merged keys"
  ) {
    val ws = synthetic(70)
    val (stages, expected) = check(BlockFx.policy(5), ws, "synthetic")
    assert(expected.oversize.exists(_._3), "the data must produce an oversize primary block")
    assert(expected.pairs.values.exists(_.size >= 2), "some pair must share several blocks")
    assert(expected.pairs.values.exists(_.exists(!_.primary)), "fallback blocks must emit pairs")
    val j05 = stages.counters("J05")
    val j05b = stages.counters("J05b")
    val primaryOver = expected.oversize.count(_._3).toLong
    assert(j05(Ctr.OversizeBlock) == primaryOver)
    assert(j05b.getOrElse(Ctr.OversizeBlock, 0L) == expected.oversize.count(!_._3).toLong)
    assert(j05(BlockCtr.Reblocked) == j05(BlockCtr.OversizeMembers))
    assert(j05.getOrElse(BlockCtr.Unreblocked, 0L) == 0L)
    assert(j05(BlockCtr.MentionsRead) == members(ws).size.toLong)
    assert(
      j05(BlockCtr.LargestBlock) > 5 && j05(BlockCtr.LargestBlock) >= j05b(
        BlockCtr.LargestBlock
      ) - 1
    )
    assert(stages.counters("J06")(BlockCtr.SameWorkDropped) == expected.sameWorkSkipped)
    assert(stages.counters("J06")(BlockCtr.CandidatesEmitted) == expected.pairs.size.toLong)
    assert(stages.counters("J06")(Ctr.Accepted) == expected.pairs.size.toLong)
    // J06 must have merged repeated pairs: more occurrences than candidates
    assert(stages.counters("J06")(BlockCtr.PairOccurrences) > expected.pairs.size.toLong)
  }

  test(
    "oversize records are explicit: every oversize block is written with the policy that applied"
  ) {
    val ws = synthetic(70)
    val root = tmp.resolve("oversize")
    val worksDir = BlockFx.writeWorks(root.resolve("in"), ws)
    val stages = new Stages(root)
    stages.chain(BlockFx.policy(5), worksDir)
    val records = Fx
      .lines(root.resolve("run-j05/oversize"))
      .map(l => Json.decode[OversizeBlock](l).toOption.get)
    val expected = model(members(ws), BlockingPolicy.fromJson(BlockFx.policy(5)))
    assert(records.size == expected.oversize.count(_._3))
    assert(
      records.map(r => (r.keyKind, r.keyValue, r.primary, r.blockSize)).toSet ==
        expected.oversize.filter(_._3).toSet
    )
    records.foreach { r =>
      assert(r.maxBlockSize == 5 && r.blockSize > 5)
      assert(
        r.disposition == BlockDisposition.OversizeReblocked && r.policy == OversizePolicy.FallbackKeys
      )
      assert(
        r.policyVersion == "er-researcher-v1-test-max5" && r.provenance.pipelineRunId == Fx.RunId
      )
      assert(r.sampleMemberIds.size == math.min(OversizeBlock.MaxSample, r.blockSize.toInt))
    }
  }

  test(
    "RECORD_ONLY: oversize blocks emit no candidates and nothing is reblocked, but all are recorded"
  ) {
    val ws = synthetic(70)
    val (stages, expected) = check(BlockFx.policy(5, "RECORD_ONLY"), ws, "record-only")
    assert(!Files.exists(tmp.resolve("record-only/run-j05/reblock")))
    assert(expected.pairs.values.forall(_.forall(_.primary)))
    val j05 = stages.counters("J05")
    assert(j05(Ctr.OversizeBlock) == expected.oversize.size.toLong && expected.oversize.nonEmpty)
    assert(j05(BlockCtr.Unreblocked) == j05(BlockCtr.OversizeMembers))
    assert(j05.getOrElse(BlockCtr.Reblocked, 0L) == 0L)
    val rec = Fx
      .lines(tmp.resolve("record-only/run-j05/oversize"))
      .map(Json.decode[OversizeBlock](_).toOption.get)
    assert(
      rec.forall(r => r.disposition == BlockDisposition.OversizeBlock && r.fallbackKinds.isEmpty)
    )
  }

  test(
    "the output is deterministic: byte-identical for a repeated run, logically equal for any reducer count"
  ) {
    val ws = synthetic(50)
    val w1 = BlockFx.writeWorks(tmp.resolve("det/in"), ws)
    val a = new Stages(tmp.resolve("det/a"), partitions = 3)
    a.chain(BlockFx.policy(5), w1)
    val b = new Stages(tmp.resolve("det/b"), partitions = 3)
    b.chain(BlockFx.policy(5), w1)
    val one = new Stages(tmp.resolve("det/c"), partitions = 1)
    one.chain(BlockFx.policy(5), w1)
    val four = new Stages(tmp.resolve("det/d"), partitions = 4)
    four.chain(BlockFx.policy(5), w1)
    Seq("run-j05/blocks", "run-j05/oversize", "run-j05b/fallback-blocks", "run-j06/candidates")
      .foreach { d =>
        assert(
          Fx.rawChecksum(tmp.resolve(s"det/a/$d")) == Fx.rawChecksum(tmp.resolve(s"det/b/$d")),
          d
        )
      }
    val ref = Fx.logicalChecksum(tmp.resolve("det/a/run-j06/candidates"))
    assert(Fx.logicalChecksum(tmp.resolve("det/c/run-j06/candidates")) == ref)
    assert(Fx.logicalChecksum(tmp.resolve("det/d/run-j06/candidates")) == ref)
    assert(
      Fx.logicalChecksum(tmp.resolve("det/c/run-j05/oversize")) ==
        Fx.logicalChecksum(tmp.resolve("det/a/run-j05/oversize"))
    )
  }

  test("a work read from two input files is counted as a duplicate and blocks once") {
    val ws = Vector(
      BlockFx.dblpWork("conf/a/D1", Vector("Wei Zhang", "Ana Garcia")),
      BlockFx.dblpWork("conf/a/D2", Vector("Wei Zhang", "Bo Li"))
    )
    val dir = tmp.resolve("dup/in/works")
    Files.createDirectories(dir)
    def write(name: String, file: String): Unit = {
      Files.write(
        dir.resolve(name),
        ws.map(w => s"${w.workId}\t${BlockFx.workLine(w, file, 0L)}")
          .mkString("\n")
          .concat("\n")
          .getBytes(UTF_8)
      )
      ()
    }
    write("part-m-00000", "works/part-0")
    write("part-m-00001", "works/part-1")
    val stages = new Stages(tmp.resolve("dup"))
    stages.chain(BlockFx.policy(10), dir)
    val got = candidatesOf(tmp.resolve("dup/run-j06"))
    assert(got.size == 1) // Wei Zhang of D1 and of D2
    assert(got.head.blockingKeys.map(_.value) == Vector("wei|z", "zhang|w"))
    assert(
      stages.counters("J05")(Ctr.Duplicate) > 0 && stages
        .counters("J05")
        .getOrElse(Ctr.Conflict, 0L) == 0L
    )
    assert(got.head.blockingKeys.forall(_.blockSize == 2L)) // not 4: copies collapse
  }

  test("F-R1: J06 over a J05 that wrote no block fails loudly, and optional inputs may be absent") {
    // every name differs: no block has two members
    val ws = Vector(
      BlockFx.dblpWork("conf/a/U1", Vector("Ada Lovelace")),
      BlockFx.dblpWork("conf/a/U2", Vector("Alan Turing"))
    )
    val root = tmp.resolve("empty")
    val worksDir = BlockFx.writeWorks(root.resolve("in"), ws)
    val stages = new Stages(root)
    stages.blocking(BlockFx.policy(5), worksDir, root.resolve("j05"))
    assert(!Files.exists(root.resolve("j05/blocks")))
    assert(stages.counters("J05")(BlockCtr.SingletonBlocks) > 0)
    val e = intercept[IllegalStateException](
      Jobs.candidateJoin(
        stages.conf,
        stages.cfg,
        BlockFx.policy(5),
        Seq(p(root.resolve("j05/blocks"))),
        p(root.resolve("j06"))
      )
    )
    assert(e.getMessage.startsWith("required input absent"))
    assert(!Files.exists(root.resolve("j06")))
  }

  test("F-R1 for J05: a missing works directory fails the stage") {
    val stages = new Stages(tmp.resolve("noworks"))
    val e = intercept[IllegalStateException](
      Jobs.blocking(
        stages.conf,
        stages.cfg,
        BlockFx.referencePolicy,
        Seq(p(tmp.resolve("noworks/in/works"))),
        p(tmp.resolve("noworks/out"))
      )
    )
    assert(e.getMessage.contains("required input absent"))
  }

  test(
    "J05 pass 2 with no reblock input and J06 without fallback-blocks: absent optional inputs are counted"
  ) {
    val ws = Vector(
      BlockFx.dblpWork("conf/a/O1", Vector("Wei Zhang")),
      BlockFx.dblpWork("conf/a/O2", Vector("Wei Zhang"))
    )
    val root = tmp.resolve("optional")
    val worksDir = BlockFx.writeWorks(root.resolve("in"), ws)
    val stages = new Stages(root)
    stages.blocking(BlockFx.policy(10), worksDir, root.resolve("j05"))
    assert(!Files.exists(root.resolve("j05/reblock"))) // nothing was oversize
    stages.reblock(BlockFx.policy(10), root.resolve("j05/reblock"), root.resolve("j05b"))
    assert(stages.counters("J05b")(Ctr.AbsentInputs) == 1L)
    assert(!Files.exists(root.resolve("j05b/fallback-blocks")))
    stages.candidates(
      BlockFx.policy(10),
      Seq(root.resolve("j05/blocks"), root.resolve("j05b/fallback-blocks")),
      root.resolve("j06")
    )
    assert(stages.counters("J06")(Ctr.AbsentInputs) == 1L)
    assert(candidatesOf(root.resolve("j06")).size == 1)
  }

  test("the stage report names LARGEST_BLOCK as the largest of the per-reducer maxima") {
    val ws = synthetic(40)
    val worksDir = BlockFx.writeWorks(tmp.resolve("largest/in"), ws)
    val stages = new Stages(tmp.resolve("largest"), partitions = 3)
    stages.blocking(BlockFx.policy(300), worksDir, tmp.resolve("largest/j05"))
    val c = stages.counters("J05")
    val perTask = c.filter(_._1.startsWith("LARGEST_BLOCK_R")).values
    assert(perTask.nonEmpty && perTask.size <= 3 && c(BlockCtr.LargestBlock) == perTask.max)
    val expected = members(ws)
      .flatMap(m => m.keysFor(BlockingKeyKind.SurnameInitial).map(_ -> m.id))
      .groupBy(_._1)
      .values
      .map(_.map(_._2).distinct.size)
      .max
    assert(c(BlockCtr.LargestBlock) == expected.toLong)
  }

  // ---- bounded real input ------------------------------------------------------------------------

  private val cohort =
    Fx.repo.resolve("datasets/scale-cohorts/dblp-2026-11-01/dblp-1000.jsonl.gz")
  private val expectedFile =
    Fx.repo.resolve(
      "modules/hadoop/src/test/resources/expected/dblp-1000-prefix-match-candidates.jsonl"
    )

  private def prefix(n: Int): NioPath = {
    val in = new java.io.BufferedReader(
      new java.io.InputStreamReader(new GZIPInputStream(Files.newInputStream(cohort)), UTF_8)
    )
    try {
      val lines = Iterator.continually(in.readLine()).takeWhile(_ != null).take(n).toVector
      val f = tmp.resolve(s"cohort-$n/dblp-prefix.jsonl")
      Files.createDirectories(f.getParent)
      Files.write(f, (lines.mkString("\n") + "\n").getBytes(UTF_8))
      f
    } finally in.close()
  }

  test(
    "bounded real input: first 300 records of the DBLP 1k cohort equal the checked expected output"
  ) {
    val root = tmp.resolve("cohort")
    val stages = new Stages(root)
    val j01 = root.resolve("j01")
    Jobs.run(Jobs.dblpExtract(stages.conf, stages.cfg, Seq(p(prefix(300))), p(j01), cohort = true))
    // max block size 4 makes the real common-name blocks (e.g. "wang|y") exceed the limit
    val policy = BlockFx.policy(4)
    stages.chain(policy, j01.resolve("works"))
    val got = Fx.lines(root.resolve("run-j06/candidates")).sorted(using Utf8Order.ordering)
    val j05 = stages.counters("J05")
    assert(j05(Ctr.OversizeBlock) > 0, "the real prefix must contain an oversize block at max 4")
    assert(got.nonEmpty)
    val expected = Files.readAllLines(expectedFile, UTF_8).toArray.toVector.map(_.toString)
    assert(
      got == expected,
      "candidate output differs from expected/dblp-1000-prefix-match-candidates.jsonl"
    )
    // and the model agrees on the same real mentions
    val works =
      Fx.lines(j01.resolve("works")).map(l => WorkLine.decode(l.split("\t", 2)(1)).toOption.get)
    val ms = works.flatMap(l => Member.fromWork(l.work, l.tag))
    val m = model(ms, BlockingPolicy.fromJson(policy))
    assert(
      got.map(l => Json.decode[MatchCandidate](l).toOption.get).map(key).toSet == m.pairs.keySet
    )
  }
}
