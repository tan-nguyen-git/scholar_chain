package scholarchain.hadoop.blocking

import scala.collection.mutable.ArrayBuffer

import org.apache.hadoop.conf.Configuration
import scholarchain.core.json.Utf8Order
import scholarchain.core.model.*
import scholarchain.hadoop.common.*
import scholarchain.hadoop.extract.{KvMapLogic, ReduceLogic, StreamReduceLogic, TaskEnv}

/** Counter names and transformation ids of J05 and J06. Group: [[Ctr.Group]]. */
object BlockCtr {
  val BlockingTx = "hadoop.blocking-key"
  val ReblockTx = "hadoop.blocking-reblock"
  val JoinTx = "hadoop.candidate-join"

  // J05
  val MentionsRead = "MENTIONS_READ"
  val WorksWithoutAuthors = "WORKS_WITHOUT_AUTHORS"
  val KeyEmissions = "BLOCK_KEY_EMISSIONS"
  val Blocks = "BLOCKS"
  val ActiveBlocks = "ACTIVE_BLOCKS"
  val SingletonBlocks = "SINGLETON_BLOCKS"
  val OversizeMembers = "OVERSIZE_BLOCK_MEMBERS"
  val Reblocked = "REBLOCKED_RECORDS"
  val Unreblocked = "UNREBLOCKED_RECORDS"
  val ReblockRepeated = "REBLOCK_REPEATED_MEMBERS"
  val ReblockWithoutKeys = "REBLOCK_MEMBERS_WITHOUT_KEYS"

  /** Largest block (distinct members) of the job; see [[withLargestBlock]]. */
  val LargestBlock = "LARGEST_BLOCK"
  def largestBlockOfTask(task: Int): String = f"${LargestBlock}_R$task%05d"

  /** `counters` plus `LARGEST_BLOCK` = max of the per-task `LARGEST_BLOCK_R*` counters. */
  def withLargestBlock(counters: Map[String, Long]): Map[String, Long] = {
    val perTask = counters.collect { case (n, v) if n.startsWith(LargestBlock + "_R") => v }
    if (perTask.isEmpty) counters else counters.updated(LargestBlock, perTask.max)
  }

  // J06
  val BlocksRead = "BLOCKS_READ"
  val PairOccurrences = "PAIR_OCCURRENCES"
  val SameWorkDropped = "SAME_WORK_PAIRS_DROPPED"
  val SelfDropped = "SELF_PAIRS_DROPPED"
  val CandidatesEmitted = "CANDIDATES_EMITTED"
  val MergedOccurrences = "MERGED_PAIR_OCCURRENCES"
}

/**
 * J05 BlockingKeyJob, pass 1, mapper. Input: `works` lines. For every author mention it emits one
 * shuffle row per primary blocking key of the match policy (key kinds read from the policy data). A
 * mention that has no primary key is rejected `MISSING_KEY`: it is counted and written, not
 * dropped.
 */
final class BlockingMapper extends KvMapLogic {
  private var policy: BlockingPolicy = scala.compiletime.uninitialized

  override def open(cfg: RunConfig, conf: Configuration): Unit = policy = BlockingPolicy.read(conf)

  override def map(
      cfg: RunConfig,
      em: Emitter,
      inputFile: String,
      key: String,
      value: String
  ): Unit = {
    em.count(Ctr.Input, 1)
    val line = WorkLine
      .decode(value)
      .fold(m => throw new IllegalStateException(s"work $key: $m"), identity)
    val w = line.work
    if (w.authors.isEmpty) em.count(BlockCtr.WorksWithoutAuthors, 1)
    val sink = new RejectSink(cfg, BlockCtr.BlockingTx, em)
    Member.fromWork(w, line.tag).foreach { m =>
      em.count(BlockCtr.MentionsRead, 1)
      val keys = for { k <- policy.primaryKinds; v <- m.keysFor(k) } yield (k, v)
      val json = Member.encode(m)
      if (keys.isEmpty)
        sink.reject(
          m.sourceRef,
          RejectReason.MissingKey,
          s"mention ${m.id} has no blocking key of kinds ${policy.primaryKinds.map(_.wire).mkString(",")}",
          line.inputFile,
          Some(line.offset),
          Some(m.id),
          json
        )
      else
        keys.foreach { (k, v) =>
          em.emit("", BlockKey.shuffleKey(BlockKey.block(k, primary = true, v), m.id, m.tag), json)
          em.count(BlockCtr.KeyEmissions, 1)
        }
    }
  }
}

/**
 * J05 pass 2, mapper. Input: the `reblock` lines of pass 1 (members of oversize primary blocks). It
 * re-keys each member with the fallback key kinds of the policy. A member that has no fallback key
 * stays unblocked and is counted (`REBLOCK_MEMBERS_WITHOUT_KEYS`, `UNREBLOCKED_RECORDS`).
 */
final class ReblockMapper extends KvMapLogic {
  private var policy: BlockingPolicy = scala.compiletime.uninitialized

  override def open(cfg: RunConfig, conf: Configuration): Unit = policy = BlockingPolicy.read(conf)

  override def map(
      cfg: RunConfig,
      em: Emitter,
      inputFile: String,
      key: String,
      value: String
  ): Unit = {
    em.count(Ctr.Input, 1)
    val m = Member.decode(value)
    val keys = for { k <- policy.fallbackKinds; v <- m.keysFor(k) } yield (k, v)
    if (keys.isEmpty) {
      em.count(BlockCtr.ReblockWithoutKeys, 1)
      em.count(BlockCtr.Unreblocked, 1)
    } else
      keys.foreach { (k, v) =>
        em.emit("", BlockKey.shuffleKey(BlockKey.block(k, primary = false, v), m.id, m.tag), value)
        em.count(BlockCtr.KeyEmissions, 1)
      }
  }
}

/**
 * J05 reducer. One reduce group is one block; its members arrive sorted by mention id (secondary
 * sort), so duplicates are adjacent and the group is consumed as a stream. Memory is bounded: at
 * most `maxBlockSize + 1` members are buffered, plus [[OversizeBlock.MaxSample]] for the audit
 * sample. "A larger reducer is not a policy": a block over `maxBlockSize` is never expanded.
 *
 *   - 2 to `maxBlockSize` distinct members: written as one line to `blocks` (pass 1) or
 *     `fallback-blocks` (pass 2);
 *   - one member: counted (`SINGLETON_BLOCKS`), no pair can come from it;
 *   - more than `maxBlockSize`: an [[OversizeBlock]] record is written to `oversize` and
 *     `OVERSIZE_BLOCK_RECORDS` is incremented. Under policy FALLBACK_KEYS and in pass 1 every
 *     member is streamed to `reblock` (`REBLOCKED_RECORDS`) for pass 2; otherwise the members stay
 *     unblocked and are counted in `UNREBLOCKED_RECORDS`.
 *
 * Repeated copies of one mention (same id): identical content is `DUPLICATE_RECORDS` (pass 2:
 * `REBLOCK_REPEATED_MEMBERS`, a mention that sat in several oversize blocks), different content is
 * `CONFLICT_RECORDS` with an INVALID_VALUE reject; the copy with the lowest input tag is kept.
 */
abstract class BlockingReducerBase(fallbackPass: Boolean) extends StreamReduceLogic {
  private var policy: BlockingPolicy = scala.compiletime.uninitialized
  private var task = 0
  private var largest = 0L

  /** Most members this task ever held at once (test hook: it never exceeds maxBlockSize + 1). */
  private[blocking] var peakBuffered = 0

  private def tx = if (fallbackPass) BlockCtr.ReblockTx else BlockCtr.BlockingTx

  override def open(cfg: RunConfig, env: TaskEnv): Unit = {
    policy = BlockingPolicy.read(env.hadoopConf)
    task = env.taskIndex
  }

  override def close(cfg: RunConfig, em: Emitter): Unit =
    if (largest > 0) em.count(BlockCtr.largestBlockOfTask(task), largest)

  override def reduceStream(
      cfg: RunConfig,
      em: Emitter,
      key: String,
      values: Iterator[String]
  ): Unit = {
    val block = Keys.partitionKeyOf(key)
    val (kind, primary, keyValue) = BlockKey.parse(block)
    val max = policy.maxBlockSize
    val forward = !fallbackPass && policy.reblock
    val sink = new RejectSink(cfg, tx, em)

    val buffer = ArrayBuffer.empty[Member]
    val sample = ArrayBuffer.empty[Member]
    var distinct = 0L
    var kept: Member = null
    var oversize = false

    def send(m: Member): Unit = {
      em.emit("reblock", m.id, Member.encode(m))
      em.count(BlockCtr.Reblocked, 1)
    }

    values.foreach { line =>
      val m = Member.decode(line)
      if (kept != null && m.id == kept.id) {
        if (m.copy(tag = "") == kept.copy(tag = ""))
          em.count(if (fallbackPass) BlockCtr.ReblockRepeated else Ctr.Duplicate, 1)
        else {
          em.count(Ctr.Conflict, 1)
          sink.reject(
            m.sourceRef,
            RejectReason.InvalidValue,
            s"CONFLICT: mention ${m.id} was already read from ${kept.tag} with different content; kept that version"
              .take(300),
            WorkLine.locationOfTag(m.tag)._1,
            Some(WorkLine.locationOfTag(m.tag)._2),
            Some(m.id),
            line
          )
        }
      } else {
        kept = m
        distinct += 1
        if (sample.size < OversizeBlock.MaxSample) sample += m
        if (!oversize) {
          buffer += m
          peakBuffered = math.max(peakBuffered, buffer.size)
          if (buffer.size > max) {
            oversize = true
            if (forward) buffer.foreach(send)
            buffer.clear()
          }
        } else if (forward) send(m)
      }
    }

    em.count(BlockCtr.Blocks, 1)
    largest = math.max(largest, distinct)
    if (oversize) writeOversize(cfg, em, kind, primary, keyValue, distinct, max, forward, sample)
    else if (distinct >= 2) {
      val out = ujson.Obj(
        "kind" -> kind.wire,
        "value" -> keyValue,
        "primary" -> primary,
        "size" -> ujson.Num(distinct.toDouble),
        "members" -> ujson.Arr.from(buffer.map(Member.toJson))
      )
      em.emit(if (fallbackPass) "fallback-blocks" else "blocks", block, ujson.write(out))
      em.count(BlockCtr.ActiveBlocks, 1)
    } else em.count(BlockCtr.SingletonBlocks, 1)
  }

  private def writeOversize(
      cfg: RunConfig,
      em: Emitter,
      kind: BlockingKeyKind,
      primary: Boolean,
      keyValue: String,
      size: Long,
      max: Int,
      forwarded: Boolean,
      sample: ArrayBuffer[Member]
  ): Unit = {
    val disposition =
      if (forwarded) BlockDisposition.OversizeReblocked else BlockDisposition.OversizeBlock
    val record = OversizeBlock.create(
      policy.linkKind,
      kind,
      keyValue,
      primary,
      size,
      max.toLong,
      if (primary) policy.oversizePolicy else OversizePolicy.RecordOnly,
      disposition,
      if (forwarded) policy.fallbackKinds else Vector.empty,
      sample.map(_.id).toVector.sorted(using Utf8Order.ordering).distinct,
      policy.policyVersion,
      Build.provenance(cfg, tx, sample.map(_.sourceRef).toVector)
    )
    record match {
      case Right(r) => em.emit("oversize", null, Build.json(r, "OversizeBlock"))
      case Left(e) => throw new IllegalStateException(s"invalid OversizeBlock: ${e.message}")
    }
    em.count(Ctr.OversizeBlock, 1)
    em.count(BlockCtr.OversizeMembers, size)
    if (!forwarded) em.count(BlockCtr.Unreblocked, size)
  }
}

final class PrimaryBlockReducer extends BlockingReducerBase(fallbackPass = false)
final class FallbackBlockReducer extends BlockingReducerBase(fallbackPass = true)

/**
 * J06 CandidateJoinJob, mapper. Input: J05 block lines (`blocks`, `fallback-blocks`). A block holds
 * at most `maxBlockSize` members, which is checked, so the mapper's memory is bounded; pairs are
 * enumerated lazily and written straight to the shuffle. Every pair of members of one block becomes
 * one row keyed `<source mention id>\u0001<target mention id>` in canonical order, with the block
 * key, its size, the two source references and the six raw features. A pair of one mention with
 * itself and a pair of two mentions of the same work are dropped and counted.
 */
final class CandidateJoinMapper extends KvMapLogic {
  private var policy: BlockingPolicy = scala.compiletime.uninitialized

  override def open(cfg: RunConfig, conf: Configuration): Unit = policy = BlockingPolicy.read(conf)

  override def map(
      cfg: RunConfig,
      em: Emitter,
      inputFile: String,
      key: String,
      value: String
  ): Unit = {
    em.count(Ctr.Input, 1)
    em.count(BlockCtr.BlocksRead, 1)
    val o = ujson.read(value).obj
    val members = o("members").arr.map(Member.fromJson).toVector
    val size = o("size").num.toLong
    if (members.size.toLong != size || size < 2 || size > policy.maxBlockSize)
      throw new IllegalStateException(
        s"block $key: size $size, members ${members.size}, policy maxBlockSize ${policy.maxBlockSize}"
      )
    val k = ujson.Obj(
      "kind" -> o("kind").str,
      "value" -> o("value").str,
      "primary" -> o("primary").bool,
      "size" -> ujson.Num(size.toDouble)
    )
    for (x <- members.indices; y <- (x + 1) until members.size) {
      val (a, b) = (members(x), members(y))
      if (a.id == b.id) em.count(BlockCtr.SelfDropped, 1)
      else if (a.work == b.work) em.count(BlockCtr.SameWorkDropped, 1)
      else {
        val (s, t) = if (Utf8Order.compare(a.id, b.id) < 0) (a, b) else (b, a)
        val row = ujson.Obj(
          "k" -> k,
          "f" -> ujson.Obj.from(
            s.rawFeatures(t).toVector.sortBy(_._1).map((n, v) => n -> ujson.Num(v))
          ),
          "s" -> CandidateJoin.refJson(s.sourceRef),
          "t" -> CandidateJoin.refJson(t.sourceRef)
        )
        em.emit("", s.id + Keys.Sep + t.id, ujson.write(row))
        em.count(BlockCtr.PairOccurrences, 1)
      }
    }
  }
}

object CandidateJoin {
  def refJson(r: SourceRef): ujson.Value =
    ujson.Obj(
      "source" -> r.source.wire,
      "datasetId" -> r.datasetId,
      "datasetVersion" -> r.datasetVersion,
      "recordId" -> r.recordId
    )

  def refOf(v: ujson.Value): SourceRef = {
    val o = v.obj
    SourceRef(
      SourceType.values
        .find(_.wire == o("source").str)
        .getOrElse(throw new IllegalStateException(s"unknown source ${o("source").str}")),
      o("datasetId").str,
      o("datasetVersion").str,
      o("recordId").str
    )
  }
}

/**
 * J06 reducer. One group is one pair. The values are the occurrences of the pair in the blocks that
 * contain both members, so the group is as small as the number of shared blocks. It merges the
 * blocking keys (sorted by kind and value, repeated keys counted as duplicates), takes the raw
 * features of the lexicographically smallest occurrence (they are a function of the two members),
 * and writes one [[MatchCandidate]] to `candidates`. The candidate is not a decision.
 */
final class CandidateJoinReducer extends ReduceLogic {
  override def reduce(cfg: RunConfig, em: Emitter, key: String, values: Vector[String]): Unit = {
    val vs = values.sorted(using Utf8Order.ordering)
    val parsed = vs.map(ujson.read(_).obj)
    val keys = parsed.map { o =>
      val k = o("k").obj
      BlockingKeyKind.values
        .find(_.wire == k("kind").str)
        .map(kind => BlockingKey(kind, k("value").str, k("primary").bool, k("size").num.toLong))
        .getOrElse(throw new IllegalStateException(s"unknown key kind ${k("kind").str}"))
    }
    val distinctKeys = keys.distinctBy(k => (k.kind, k.value))
    em.count(Ctr.Duplicate, (keys.size - distinctKeys.size).toLong)
    em.count(BlockCtr.MergedOccurrences, (vs.size - 1).toLong)
    val first = parsed.head
    val features = first("f").obj.map((n, v) => n -> v.num).toMap
    val refs = parsed.flatMap(o => Seq(CandidateJoin.refOf(o("s")), CandidateJoin.refOf(o("t"))))
    val Array(source, target) = key.split(Keys.Sep.toString, -1)
    val sourceRef = CandidateJoin.refOf(first("s"))
    MatchCandidate.create(
      LinkKind.MentionToResearcher,
      source,
      target,
      distinctKeys,
      features,
      Build.provenance(cfg, BlockCtr.JoinTx, refs)
    ) match {
      case Right(c) =>
        em.emit("candidates", null, Build.json(c, "MatchCandidate"))
        em.count(Ctr.Accepted, 1)
        em.count(BlockCtr.CandidatesEmitted, 1)
      case Left(e) =>
        new RejectSink(cfg, BlockCtr.JoinTx, em).reject(
          sourceRef,
          RejectReason.SchemaFailure,
          e.message.take(300),
          "candidate-join",
          None,
          Some(source),
          vs.head
        )
    }
  }
}
