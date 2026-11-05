package scholarchain.hadoop.blocking

import org.scalatest.funsuite.AnyFunSuite
import scholarchain.core.ids.StableIds
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.hadoop.common.*
import scholarchain.hadoop.testkit.Fx

/** J05 and J06 logic classes called directly with a capturing emitter. */
final class BlockingLogicSpec extends AnyFunSuite {

  private val cfg = Fx.cfg()

  private def member(workId: String, pos: Int, name: String, tag: String = "f#1#"): Member = {
    val w =
      BlockFx.dblpWork(workId.stripPrefix("dblp:"), Vector.fill(pos - 1)("Other Person") :+ name)
    Member.fromWork(w, tag).last
  }

  private def memberLine(m: Member): String = Member.encode(m)

  private def reducer(policyJson: String, fallback: Boolean = false): BlockingReducerBase = {
    val r: BlockingReducerBase =
      if (fallback) new FallbackBlockReducer else new PrimaryBlockReducer
    r.open(cfg, BlockFx.env(BlockFx.conf(policyJson)))
    r
  }

  private val key = BlockKey.block(BlockingKeyKind.SurnameInitial, primary = true, "zhang|w")

  /** n distinct members, as J05 would deliver them: sorted by mention id. */
  private def members(n: Int): Vector[Member] =
    (1 to n)
      .map(i => member(s"dblp:conf/x/P$i", 1, "Wei Zhang"))
      .sortBy(_.id)(using scholarchain.core.json.Utf8Order.ordering)
      .toVector

  test("policy values come from the policy data, not from code") {
    val p = BlockingPolicy.fromJson(BlockFx.referencePolicy)
    assert(p.policyVersion == "er-researcher-v1" && p.maxBlockSize == 300)
    assert(p.primaryKinds == Vector(BlockingKeyKind.SurnameInitial))
    assert(
      p.fallbackKinds == Vector(BlockingKeyKind.SurnameCoauthor, BlockingKeyKind.SurnameVenueYear)
    )
    assert(p.oversizePolicy == OversizePolicy.FallbackKeys && p.reblock)
    val q = BlockingPolicy.fromJson(BlockFx.policy(7, "RECORD_ONLY"))
    assert(q.maxBlockSize == 7 && !q.reblock && q.oversizePolicy == OversizePolicy.RecordOnly)
  }

  test("an invalid policy fails loudly") {
    intercept[IllegalArgumentException](BlockingPolicy.fromJson("{}"))
    val o = ujson.read(BlockFx.referencePolicy)
    o("linkKind") = "AUTHORSHIP"
    intercept[Exception](BlockingPolicy.fromJson(ujson.write(o)))
    intercept[IllegalStateException](
      BlockingPolicy.read(new org.apache.hadoop.conf.Configuration())
    )
  }

  test("block key escaping round-trips control characters and backslashes") {
    val raw = "a\tb\nc\\d\u0001e\u0000"
    val e = BlockKey.esc(raw)
    assert(!e.exists(_ < 0x20) && BlockKey.unesc(e) == raw)
    val block = BlockKey.block(BlockingKeyKind.SurnameCoauthor, primary = false, raw)
    assert(BlockKey.parse(block) == ((BlockingKeyKind.SurnameCoauthor, false, raw)))
    val shuffle = BlockKey.shuffleKey(block, "mnt:1", "tag")
    assert(Keys.partitionKeyOf(shuffle) == block)
  }

  test("mapper: one shuffle row per primary key, member carries the fields the features need") {
    val em = new Fx.Capture
    val m = new BlockingMapper
    m.open(cfg, BlockFx.conf(BlockFx.referencePolicy))
    val w = BlockFx.work(
      "dblp:conf/cvpr/A1",
      SourceType.Dblp,
      "dblp",
      "2026-11-01",
      "conf/cvpr/A1",
      Vector("Jörg Müller", "Wei Zhang"),
      Some(2020),
      Map(2 -> "0000-0002-1825-0097"),
      Map(1 -> Vector("openalex:I1"))
    )
    m.map(cfg, em, "f", w.workId, BlockFx.workLine(w, "works/part", 42))
    val rows = em.rows("")
    assert(rows.map(r => BlockKey.parse(Keys.partitionKeyOf(r._1))._3).toSet.contains("mueller|j"))
    assert(
      rows.forall(r =>
        BlockKey.parse(Keys.partitionKeyOf(r._1))._1 == BlockingKeyKind.SurnameInitial
      )
    )
    assert(rows.size == 4 + 2 && em.counts(BlockCtr.KeyEmissions) == 6)
    val mem = Member.decode(rows.find(_._2.contains("Zhang")).get._2)
    assert(mem.orcid.contains("0000-0002-1825-0097") && mem.pos == 2 && mem.teamSize == 2)
    assert(mem.tag == "works/part#00000000000000000042#")
    assert(em.counts(Ctr.Input) == 1 && em.counts(BlockCtr.MentionsRead) == 2)
  }

  test("mapper: a mention without any primary key is rejected MISSING_KEY, counted, not dropped") {
    val em = new Fx.Capture
    val m = new BlockingMapper
    m.open(cfg, BlockFx.conf(BlockFx.referencePolicy))
    val w = BlockFx.dblpWork("conf/x/Q1", Vector("Ada Lovelace", "?"))
    m.map(cfg, em, "f", w.workId, BlockFx.workLine(w))
    assert(
      em.counts(Ctr.Rejected) == 1 && em.counts(Ctr.rejectReason(RejectReason.MissingKey)) == 1
    )
    assert(em.counts(Ctr.MissingKey) == 1)
    val rej = Json.decode[RejectedRecord](em.values("rejects").head).toOption.get
    assert(rej.reason == RejectReason.MissingKey && rej.provenance.pipelineRunId == Fx.RunId)
    assert(em.rows("").nonEmpty) // the other mention is still blocked
  }

  test("reducer: a block within maxBlockSize is written once, sorted, with its size") {
    val r = reducer(BlockFx.policy(5))
    val em = new Fx.Capture
    val ms = members(4)
    r.reduceStream(cfg, em, BlockKey.shuffleKey(key, "x", "t"), ms.iterator.map(memberLine))
    val block = ujson.read(em.values("blocks").head).obj
    assert(block("size").num == 4 && block("primary").bool && block("value").str == "zhang|w")
    assert(block("members").arr.map(_("id").str).toVector == ms.map(_.id))
    assert(em.counts(BlockCtr.ActiveBlocks) == 1 && em.counts(Ctr.OversizeBlock) == 0)
    assert(em.values("reblock").isEmpty && em.values("oversize").isEmpty)
  }

  test("reducer: a block of exactly maxBlockSize is not oversize; one more is") {
    val at = reducer(BlockFx.policy(5))
    val em1 = new Fx.Capture
    at.reduceStream(cfg, em1, key, members(5).iterator.map(memberLine))
    assert(em1.counts(Ctr.OversizeBlock) == 0 && em1.values("blocks").size == 1)
    val over = reducer(BlockFx.policy(5))
    val em2 = new Fx.Capture
    over.reduceStream(cfg, em2, key, members(6).iterator.map(memberLine))
    assert(em2.counts(Ctr.OversizeBlock) == 1 && em2.values("blocks").isEmpty)
  }

  test("reducer: a single member is counted as a singleton and emits nothing") {
    val r = reducer(BlockFx.policy(5))
    val em = new Fx.Capture
    r.reduceStream(cfg, em, key, members(1).iterator.map(memberLine))
    assert(
      em.counts(BlockCtr.SingletonBlocks) == 1 && em.out.forall(_._1 == "rejects") && em.out.isEmpty
    )
  }

  test(
    "reducer, FALLBACK_KEYS: an oversize block writes an OversizeBlock record and streams every member to reblock"
  ) {
    val r = reducer(BlockFx.policy(3, "FALLBACK_KEYS"))
    val em = new Fx.Capture
    val ms = members(8)
    r.reduceStream(cfg, em, BlockKey.shuffleKey(key, "x", "t"), ms.iterator.map(memberLine))
    assert(em.values("blocks").isEmpty)
    assert(em.values("reblock").size == 8 && em.counts(BlockCtr.Reblocked) == 8)
    assert(em.values("reblock").map(l => Member.decode(l).id) == ms.map(_.id))
    assert(em.counts(Ctr.OversizeBlock) == 1 && em.counts(BlockCtr.OversizeMembers) == 8)
    assert(em.counts(BlockCtr.Unreblocked) == 0)
    val ob = Json.decode[OversizeBlock](em.values("oversize").head).toOption.get
    assert(ob.blockSize == 8 && ob.maxBlockSize == 3 && ob.primary)
    assert(
      ob.disposition == BlockDisposition.OversizeReblocked && ob.policy == OversizePolicy.FallbackKeys
    )
    assert(
      ob.fallbackKinds == Vector(BlockingKeyKind.SurnameCoauthor, BlockingKeyKind.SurnameVenueYear)
    )
    assert(ob.keyKind == BlockingKeyKind.SurnameInitial && ob.keyValue == "zhang|w")
    assert(ob.sampleMemberIds == ms.map(_.id).take(OversizeBlock.MaxSample))
    assert(
      ob.blockId == StableIds
        .blockId(LinkKind.MentionToResearcher, "SURNAME_INITIAL", "zhang|w")
        .toOption
        .get
    )
    assert(
      ob.policyVersion == "er-researcher-v1-test-max3" && ob.provenance.pipelineRunId == Fx.RunId
    )
    assert(ob.provenance.sources.nonEmpty)
  }

  test(
    "reducer, RECORD_ONLY: an oversize block is recorded and its members counted as unreblocked"
  ) {
    val r = reducer(BlockFx.policy(3, "RECORD_ONLY"))
    val em = new Fx.Capture
    r.reduceStream(cfg, em, key, members(8).iterator.map(memberLine))
    assert(em.values("reblock").isEmpty && em.counts(BlockCtr.Reblocked) == 0)
    assert(em.counts(BlockCtr.Unreblocked) == 8 && em.counts(Ctr.OversizeBlock) == 1)
    val ob = Json.decode[OversizeBlock](em.values("oversize").head).toOption.get
    assert(
      ob.disposition == BlockDisposition.OversizeBlock && ob.policy == OversizePolicy.RecordOnly
    )
    assert(ob.fallbackKinds.isEmpty)
  }

  test(
    "reducer, pass 2: an oversize fallback block is recorded RECORD_ONLY and never reblocked again"
  ) {
    val r = reducer(BlockFx.policy(3, "FALLBACK_KEYS"), fallback = true)
    val em = new Fx.Capture
    val fk = BlockKey.block(BlockingKeyKind.SurnameCoauthor, primary = false, "zhang|li")
    r.reduceStream(cfg, em, fk, members(6).iterator.map(memberLine))
    assert(em.values("reblock").isEmpty && em.counts(BlockCtr.Reblocked) == 0)
    assert(em.counts(BlockCtr.Unreblocked) == 6 && em.counts(Ctr.OversizeBlock) == 1)
    val ob = Json.decode[OversizeBlock](em.values("oversize").head).toOption.get
    assert(!ob.primary && ob.policy == OversizePolicy.RecordOnly)
    assert(ob.disposition == BlockDisposition.OversizeBlock)
  }

  test("reducer, pass 2: a block within the limit goes to fallback-blocks with primary=false") {
    val r = reducer(BlockFx.policy(5), fallback = true)
    val em = new Fx.Capture
    val fk = BlockKey.block(BlockingKeyKind.SurnameCoauthor, primary = false, "zhang|li")
    r.reduceStream(cfg, em, fk, members(3).iterator.map(memberLine))
    val b = ujson.read(em.values("fallback-blocks").head).obj
    assert(!b("primary").bool && b("kind").str == "SURNAME_COAUTHOR" && b("size").num == 3)
    assert(em.values("blocks").isEmpty)
  }

  test(
    "reducer memory is bounded by maxBlockSize: 200,000 members never buffer more than max + 1"
  ) {
    val r = reducer(BlockFx.policy(4, "FALLBACK_KEYS"))
    val em = new Fx.Capture
    val template = member("dblp:conf/x/Template", 1, "Wei Zhang")
    // Lazily generated, strictly increasing ids: nothing here holds the stream.
    val lines = Iterator.range(0, 200000).map { i =>
      Member.encode(template.copy(id = f"mnt:$i%064d", work = f"dblp:conf/x/W$i%07d"))
    }
    r.reduceStream(cfg, em, key, lines)
    assert(r.peakBuffered == 5)
    assert(em.counts(Ctr.OversizeBlock) == 1 && em.counts(BlockCtr.OversizeMembers) == 200000)
    assert(em.counts(BlockCtr.Reblocked) == 200000)
    val ob = Json.decode[OversizeBlock](em.values("oversize").head).toOption.get
    assert(ob.blockSize == 200000 && ob.sampleMemberIds.size == OversizeBlock.MaxSample)
    assert(ob.sampleMemberIds.head == f"mnt:${0}%064d")
  }

  test(
    "reducer: repeated identical copies are DUPLICATE_RECORDS, a different copy is a CONFLICT with a reject"
  ) {
    val r = reducer(BlockFx.policy(5))
    val em = new Fx.Capture
    val a = member("dblp:conf/x/P1", 1, "Wei Zhang", "f#1#")
    val b = member("dblp:conf/x/P2", 1, "Wei Zhang", "f#2#")
    val aCopy = a.copy(tag = "g#1#")
    val aOther = a.copy(tag = "h#1#", year = Some(1999))
    val ordered =
      Vector(a, aCopy, aOther, b).sortBy(_.id)(using scholarchain.core.json.Utf8Order.ordering)
    // copies of one id are adjacent; the lowest tag arrives first (the shuffle key sorts by tag)
    val sorted = ordered.sortBy(m => (m.id, m.tag))(using
      Ordering.Tuple2(
        scholarchain.core.json.Utf8Order.ordering,
        scholarchain.core.json.Utf8Order.ordering
      )
    )
    r.reduceStream(cfg, em, key, sorted.iterator.map(memberLine))
    assert(em.counts(Ctr.Duplicate) == 1 && em.counts(Ctr.Conflict) == 1)
    assert(em.counts(Ctr.Rejected) == 1)
    val block = ujson.read(em.values("blocks").head).obj
    assert(block("size").num == 2)
    val kept = block("members").arr.map(m => m("id").str -> m("tag").str).toMap
    assert(kept(a.id) == "f#1#")
    val rej = Json.decode[RejectedRecord](em.values("rejects").head).toOption.get
    assert(rej.reason == RejectReason.InvalidValue && rej.detail.startsWith("CONFLICT:"))
  }

  test("reducer publishes its largest block as a per-task counter") {
    val r = reducer(BlockFx.policy(10))
    r.open(cfg, BlockFx.env(BlockFx.conf(BlockFx.policy(10)), task = 2))
    val em = new Fx.Capture
    r.reduceStream(cfg, em, key, members(7).iterator.map(memberLine))
    r.close(cfg, em)
    assert(em.counts(BlockCtr.largestBlockOfTask(2)) == 7)
    val merged = BlockCtr.withLargestBlock(
      Map(BlockCtr.largestBlockOfTask(0) -> 3L, BlockCtr.largestBlockOfTask(2) -> 7L)
    )
    assert(merged(BlockCtr.LargestBlock) == 7L)
  }

  test("reblock mapper re-keys members with the fallback kinds; a member without one is counted") {
    val m = new ReblockMapper
    m.open(cfg, BlockFx.conf(BlockFx.referencePolicy))
    val em = new Fx.Capture
    val withKeys = member("dblp:conf/cvpr/R1", 1, "Wei Zhang").copy(co = Vector("li|b"))
    m.map(cfg, em, "f", withKeys.id, Member.encode(withKeys))
    val keys = em.rows("").map(r => BlockKey.parse(Keys.partitionKeyOf(r._1)))
    assert(keys.forall(!_._2))
    assert(
      keys.map(_._1).toSet == Set(BlockingKeyKind.SurnameCoauthor, BlockingKeyKind.SurnameVenueYear)
    )
    val bare = member("dblp:conf/cvpr/R2", 1, "Wei Zhang").copy(co = Vector.empty, venue = None)
    val em2 = new Fx.Capture
    m.map(cfg, em2, "f", bare.id, Member.encode(bare))
    assert(em2.rows("").isEmpty)
    assert(em2.counts(BlockCtr.ReblockWithoutKeys) == 1 && em2.counts(BlockCtr.Unreblocked) == 1)
  }

  // ---- J06 --------------------------------------------------------------------------------------

  private def blockLine(kind: BlockingKeyKind, value: String, primary: Boolean, ms: Seq[Member]) =
    ujson.write(
      ujson.Obj(
        "kind" -> kind.wire,
        "value" -> value,
        "primary" -> primary,
        "size" -> ujson.Num(ms.size.toDouble),
        "members" -> ujson.Arr.from(ms.map(Member.toJson))
      )
    )

  private def joinMapper(policyJson: String = BlockFx.referencePolicy): CandidateJoinMapper = {
    val m = new CandidateJoinMapper
    m.open(cfg, BlockFx.conf(policyJson))
    m
  }

  test(
    "J06 mapper: all pairs of a block in canonical order, with block key, size and raw features"
  ) {
    val ms = Vector(
      member("dblp:conf/x/A", 1, "Wei Zhang"),
      member("dblp:conf/x/B", 1, "W. Zhang"),
      member("dblp:conf/y/C", 2, "Wei Zhang")
    )
    val em = new Fx.Capture
    joinMapper().map(
      cfg,
      em,
      "f",
      "k",
      blockLine(BlockingKeyKind.SurnameInitial, "zhang|w", true, ms)
    )
    assert(em.rows("").size == 3 && em.counts(BlockCtr.PairOccurrences) == 3)
    em.rows("").foreach { (k, v) =>
      val Array(s, t) = k.split(Keys.Sep.toString, -1)
      assert(scholarchain.core.json.Utf8Order.compare(s, t) < 0)
      val o = ujson.read(v).obj
      assert(o("k")("size").num == 3 && o("k")("kind").str == "SURNAME_INITIAL")
      assert(
        o("f").obj.keySet == Set(
          "year_distance",
          "same_venue",
          "relative_position_distance",
          "shared_affiliation_count",
          "same_dataset"
        )
      )
    }
  }

  test("J06 mapper: same-work pairs and self-pairs are dropped and counted, never emitted") {
    val a = member("dblp:conf/x/A", 1, "Wei Zhang")
    val sameWork = a.copy(id = BlockFx.mentionId("dblp:conf/x/A", 2), pos = 2)
    val other = member("dblp:conf/x/B", 1, "Wei Zhang")
    val em = new Fx.Capture
    joinMapper().map(
      cfg,
      em,
      "f",
      "k",
      blockLine(BlockingKeyKind.SurnameInitial, "zhang|w", true, Seq(a, sameWork, other, other))
    )
    // pairs: (a,sameWork) same work; (a,other) x2 emitted; (sameWork,other) x2 emitted; (other,other) self
    assert(em.counts(BlockCtr.SameWorkDropped) == 1)
    assert(em.counts(BlockCtr.SelfDropped) == 1)
    assert(em.counts(BlockCtr.PairOccurrences) == 4 && em.rows("").size == 4)
  }

  test("J06 mapper: a block over maxBlockSize or with a wrong size fails loudly") {
    val ms = members(4)
    intercept[IllegalStateException](
      joinMapper(BlockFx.policy(3)).map(
        cfg,
        new Fx.Capture,
        "f",
        "k",
        blockLine(BlockingKeyKind.SurnameInitial, "zhang|w", true, ms)
      )
    )
    val bad = ujson.read(blockLine(BlockingKeyKind.SurnameInitial, "zhang|w", true, ms))
    bad("size") = ujson.Num(9)
    intercept[IllegalStateException](
      joinMapper().map(cfg, new Fx.Capture, "f", "k", ujson.write(bad))
    )
  }

  test(
    "J06 reducer: merges the blocking keys of a pair that shares blocks and emits one candidate"
  ) {
    val a = member("dblp:conf/x/A", 1, "Wei Zhang")
    val b = member("dblp:conf/y/B", 2, "Wei Zhang")
    val em = new Fx.Capture
    val mapper = joinMapper()
    mapper.map(
      cfg,
      em,
      "f",
      "k1",
      blockLine(BlockingKeyKind.SurnameInitial, "zhang|w", true, Seq(a, b))
    )
    mapper.map(
      cfg,
      em,
      "f",
      "k2",
      blockLine(BlockingKeyKind.SurnameCoauthor, "zhang|li", false, Seq(a, b))
    )
    mapper.map(
      cfg,
      em,
      "f",
      "k3",
      blockLine(
        BlockingKeyKind.SurnameInitial,
        "wei|z",
        true,
        Seq(a, b, member("dblp:conf/z/C", 1, "Wei Zhang"))
      )
    )
    val rows = em.rows("")
    val pairKey = rows.head._1
    val sameKey = rows.filter(_._1 == pairKey).map(_._2)
    assert(sameKey.size == 3)
    val out = new Fx.Capture
    new CandidateJoinReducer().reduce(cfg, out, pairKey, sameKey.reverse)
    assert(
      out.counts(BlockCtr.CandidatesEmitted) == 1 && out.counts(BlockCtr.MergedOccurrences) == 2
    )
    val c = Json.decode[MatchCandidate](out.values("candidates").head).toOption.get
    assert(
      c.blockingKeys.map(k => (k.kind, k.value, k.primary, k.blockSize)) == Vector(
        (BlockingKeyKind.SurnameCoauthor, "zhang|li", false, 2L),
        (BlockingKeyKind.SurnameInitial, "wei|z", true, 3L),
        (BlockingKeyKind.SurnameInitial, "zhang|w", true, 2L)
      )
    )
    assert(c.linkKind == LinkKind.MentionToResearcher)
    assert(
      c.sourceRecordId == pairKey.split(Keys.Sep.toString)(0) && c.targetId == pairKey.split(
        Keys.Sep.toString
      )(1)
    )
    assert(
      c.candidateId == StableIds.candidateId(c.linkKind, c.sourceRecordId, c.targetId).toOption.get
    )
    assert(c.rawFeatures("same_dataset") == 1.0 && c.rawFeatures("year_distance") == 0.0)
    assert(
      c.provenance.pipelineRunId == Fx.RunId && c.provenance.transformationId == BlockCtr.JoinTx
    )
    assert(c.provenance.sources.map(_.recordId).toSet == Set("conf/x/A", "conf/y/B"))
  }

  test(
    "J06 reducer: a repeated identical key is a duplicate, and the output is independent of value order"
  ) {
    val a = member("dblp:conf/x/A", 1, "Wei Zhang")
    val b = member("dblp:conf/y/B", 2, "Wei Zhang")
    val em = new Fx.Capture
    val mapper = joinMapper()
    val line = blockLine(BlockingKeyKind.SurnameInitial, "zhang|w", true, Seq(a, b))
    mapper.map(cfg, em, "f", "k1", line)
    mapper.map(cfg, em, "f", "k1", line)
    val (pairKey, v) = em.rows("").head
    val values = em.rows("").map(_._2)
    val o1 = new Fx.Capture
    val o2 = new Fx.Capture
    new CandidateJoinReducer().reduce(cfg, o1, pairKey, values)
    new CandidateJoinReducer().reduce(cfg, o2, pairKey, values.reverse)
    assert(o1.counts(Ctr.Duplicate) == 1)
    assert(o1.values("candidates") == o2.values("candidates") && v.nonEmpty)
    assert(
      Json.decode[MatchCandidate](o1.values("candidates").head).toOption.get.blockingKeys.size == 1
    )
  }
}
