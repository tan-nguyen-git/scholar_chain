package scholarchain.entityresolution.matching

import scholarchain.core.json.Utf8Order
import scholarchain.core.model.{
  BlockDisposition,
  BlockingKey,
  BlockingKeyKind,
  IdentifierScheme,
  LinkKind,
  MatchPolicy,
  OversizeBlock,
  OversizePolicy,
  Provenance
}
import scholarchain.entityresolution.features.MentionView

/** A pair of mentions that blocking (or the exact-identifier index) brought together. */
final case class CandidatePair(a: MentionView, b: MentionView, keys: Vector[BlockingKey])

/** Result of blocking: the pairs, the oversize records, and counters. */
final case class BlockingResult(
    pairs: Iterator[CandidatePair],
    oversize: Vector[OversizeBlock],
    counters: Map[String, Long]
)

/**
 * Bounded blocking over mentions. Keys come from normalization only (never from a score). A block
 * larger than the policy's `maxBlockSize` emits no pairs. Under FALLBACK_KEYS its members are
 * re-blocked with the fallback key kinds; any block that is still too large is recorded and emits
 * nothing. Every oversize block is written as an [[OversizeBlock]]; none is dropped silently.
 *
 * A pair is emitted once, from the smallest shared active key. Pairs of two mentions on the same
 * work are never candidates (one byline holds distinct people).
 */
object Blocking {

  /** Block keys of one mention for one kind. Title kinds are not used for researcher identity. */
  def keysFor(m: MentionView, kind: BlockingKeyKind): Vector[String] = {
    val names = Vector(m.name, m.nameDe).distinct
    val keys: Vector[String] = kind match {
      case BlockingKeyKind.SurnameInitial =>
        names.map(n => s"${n.surnameKey}|${n.firstInitial}") ++
          names.flatMap(n =>
            n.givenNames.headOption
              .filter(_.length > 1)
              .map(g => s"$g|${n.surname.headOption.getOrElse(' ')}")
          )
      case BlockingKeyKind.SurnameInitials => names.map(n => s"${n.surnameKey}|${n.initials}")
      case BlockingKeyKind.FullNameNormalized => names.map(_.full)
      case BlockingKeyKind.SurnameCoauthor =>
        for {
          n <- names
          c <- m.coauthorKeys.toVector.sorted
        } yield s"${n.surnameKey}|${c.takeWhile(_ != '|')}"
      case BlockingKeyKind.SurnameVenueYear =>
        for {
          n <- names
          v <- m.venueKey.toVector
          y <- m.year.toVector
        } yield s"${n.surnameKey}|$v|$y"
      case BlockingKeyKind.SurnameAffiliation =>
        for {
          n <- names
          a <- m.affiliations.toVector.sorted
        } yield s"${n.surnameKey}|$a"
      case BlockingKeyKind.TitleSignature | BlockingKeyKind.TitleYear => Vector.empty
    }
    keys.filter(k => k.nonEmpty && !k.startsWith("|")).distinct.sorted
  }

  private type K = (BlockingKeyKind, String)

  private val keyOrdering: Ordering[K] =
    Ordering.by[K, (String, String)](k => (k._1.wire, k._2))(using
      Ordering.Tuple2(using Utf8Order.ordering, Utf8Order.ordering)
    )

  def block(
      mentions: IndexedSeq[MentionView],
      policy: MatchPolicy,
      provenance: Provenance
  ): BlockingResult = {
    val max = policy.maxBlockSize.toInt
    def groups(
        members: Iterable[Int],
        kinds: Vector[BlockingKeyKind]
    ): Map[K, Vector[Int]] =
      members
        .flatMap(i => kinds.flatMap(k => keysFor(mentions(i), k).map(v => (k, v) -> i)))
        .groupBy(_._1)
        .view
        .mapValues(_.map(_._2).toVector.distinct.sorted)
        .toMap

    val primary = groups(mentions.indices, policy.primaryKeyKinds)
    val primaryOver = primary.filter(_._2.size > max)
    val primaryActive = primary.filter((_, v) => v.size >= 2 && v.size <= max)
    val overMembers = primaryOver.values.flatten.toVector.distinct.sorted
    val reblock = policy.oversizePolicy == OversizePolicy.FallbackKeys
    val fallback =
      if (reblock) groups(overMembers, policy.fallbackKeyKinds) else Map.empty[K, Vector[Int]]
    val fallbackOver = fallback.filter(_._2.size > max)
    val fallbackActive = fallback.filter((_, v) => v.size >= 2 && v.size <= max)

    val active: Map[K, (Vector[Int], Boolean)] =
      primaryActive.view.mapValues(v => (v, true)).toMap ++
        fallbackActive.view.mapValues(v => (v, false)).toMap
    val activeOf: Array[Vector[K]] = {
      val b = Array.fill(mentions.size)(Vector.newBuilder[K])
      active.foreach((k, v) => v._1.foreach(i => b(i) += k))
      b.map(_.result().sorted(using keyOrdering))
    }

    def oversizeRecords(
        over: Map[K, Vector[Int]],
        primaryFlag: Boolean
    ): Vector[OversizeBlock] =
      over.toVector.sortBy(_._1)(using keyOrdering).flatMap { case ((kind, value), idx) =>
        val disposition =
          if (primaryFlag && reblock) BlockDisposition.OversizeReblocked
          else BlockDisposition.OversizeBlock
        val sample = idx
          .map(mentions(_).mentionId)
          .sorted(using Utf8Order.ordering)
          .take(OversizeBlock.MaxSample)
        val prov = provenance.copy(sources =
          idx
            .take(OversizeBlock.MaxSample)
            .map(mentions(_).sourceRef)
            .distinct
            .sorted(using scholarchain.core.model.SourceRef.ordering)
        )
        OversizeBlock
          .create(
            LinkKind.MentionToResearcher,
            kind,
            value,
            primaryFlag,
            idx.size.toLong,
            max.toLong,
            if (primaryFlag) policy.oversizePolicy else OversizePolicy.RecordOnly,
            disposition,
            if (disposition == BlockDisposition.OversizeReblocked) policy.fallbackKeyKinds
            else Vector.empty,
            sample,
            policy.policyVersion,
            prov
          )
          .toOption
      }
    val oversize = oversizeRecords(primaryOver, primaryFlag = true) ++
      oversizeRecords(fallbackOver, primaryFlag = false)

    val sameWorkSkipped = new java.util.concurrent.atomic.AtomicLong(0L)
    val pairs: Iterator[CandidatePair] = active.toVector
      .sortBy(_._1)(using keyOrdering)
      .iterator
      .flatMap { case (key, (members, _)) =>
        members.indices.iterator.flatMap { x =>
          members.indices.drop(x + 1).iterator.flatMap { y =>
            val (i, j) = (members(x), members(y))
            if (mentions(i).workId == mentions(j).workId) {
              sameWorkSkipped.incrementAndGet()
              None
            } else {
              val shared = activeOf(i).intersect(activeOf(j))
              if (shared.headOption.contains(key))
                Some(
                  CandidatePair(
                    mentions(i),
                    mentions(j),
                    shared
                      .map { k =>
                        val (_, isPrimary) = active(k)
                        BlockingKey(k._1, k._2, isPrimary, active(k)._1.size.toLong)
                      }
                      .sorted(using BlockingKey.ordering)
                  )
                )
              else None
            }
          }
        }
      }

    val counters = Map(
      "mentions" -> mentions.size.toLong,
      "primary_blocks" -> primary.size.toLong,
      "primary_blocks_active" -> primaryActive.size.toLong,
      "oversize_primary_blocks" -> primaryOver.size.toLong,
      "mentions_in_oversize_blocks" -> overMembers.size.toLong,
      "fallback_blocks_active" -> fallbackActive.size.toLong,
      "oversize_fallback_blocks" -> fallbackOver.size.toLong,
      "largest_primary_block" -> primary.values.map(_.size).maxOption.getOrElse(0).toLong
    )
    BlockingResult(pairs, oversize, counters)
  }

  /**
   * Candidate pairs from shared authoritative person identifiers (ORCID, OpenAlex author ID,
   * Semantic Scholar author ID): the exact-identifier index. These pairs exist whether or not names
   * block together. A group larger than `maxGroup` emits no pairs and is counted.
   */
  def exactIdentifierPairs(
      mentions: IndexedSeq[MentionView],
      maxGroup: Int
  ): (Vector[(Int, Int)], Long) = {
    val (pairs, over) = exactIdentifierPairsAudited(mentions, maxGroup)
    (pairs, over.size.toLong)
  }

  /** Number of member ids kept in each over-cap record. */
  val OverCapSampleSize: Int = 5

  /**
   * As [[exactIdentifierPairs]], and returns one auditable record per group over the cap (sorted by
   * scheme and identifier value). The dropped pairs are not evaluated, so ORCID conflicts inside
   * such groups are not detected; the record is what makes that visible. Decisions are unchanged.
   */
  def exactIdentifierPairsAudited(
      mentions: IndexedSeq[MentionView],
      maxGroup: Int
  ): (Vector[(Int, Int)], Vector[ExactGroupOverCap]) = {
    val schemes =
      Vector(IdentifierScheme.Orcid, IdentifierScheme.OpenAlex, IdentifierScheme.SemanticScholar)
    val keyed = mentions.indices
      .flatMap(i => schemes.flatMap(s => mentions(i).ids(s).map(v => (s, v) -> i)))
      .groupBy(_._1)
      .toVector
      .sortBy(g => (g._1._1.wire, g._1._2))
      .map(g => g._1 -> g._2.map(_._2).distinct.sorted)
    val groups = keyed.map(_._2)
    val over = keyed.filter(_._2.size > maxGroup).map { case ((scheme, value), g) =>
      ExactGroupOverCap(
        scheme.wire,
        value,
        g.size,
        maxGroup,
        g.take(OverCapSampleSize).map(i => mentions(i).mentionId).toVector
      )
    }
    val pairs = groups
      .filter(g => g.size >= 2 && g.size <= maxGroup)
      .flatMap { g =>
        for {
          x <- g.indices
          y <- g.indices.drop(x + 1)
          if mentions(g(x)).workId != mentions(g(y)).workId
        } yield (g(x), g(y))
      }
      .distinct
    (pairs, over)
  }
}

/**
 * Module-local audit record for an exact-identifier group that was too large to expand into pairs.
 * Written to `exact-identifier-groups-over-cap.jsonl`; not a shared record.
 */
final case class ExactGroupOverCap(
    identifierScheme: String,
    identifierValue: String,
    groupSize: Int,
    cap: Int,
    sampleMentionIds: Vector[String]
)

object ExactGroupOverCap {
  def toJson(
      g: ExactGroupOverCap,
      policyVersion: String,
      provenance: scholarchain.core.model.Provenance
  ): ujson.Obj =
    ujson.Obj(
      "identifierScheme" -> g.identifierScheme,
      "identifierValue" -> g.identifierValue,
      "groupSize" -> g.groupSize,
      "cap" -> g.cap,
      "sampleMentionIds" -> ujson.Arr.from(g.sampleMentionIds.map(ujson.Str(_))),
      "reason" -> "group over cap: no pairs expanded, identifier conflicts inside not evaluated",
      "policyVersion" -> policyVersion,
      "provenance" -> ujson.read(
        scholarchain.core.json.Json
          .encode(provenance)
          .fold(e => throw new IllegalStateException(e.message), identity)
      )
    )
}
