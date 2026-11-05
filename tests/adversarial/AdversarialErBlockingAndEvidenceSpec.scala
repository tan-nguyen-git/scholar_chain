package scholarchain.adversarial

import org.scalatest.funsuite.AnyFunSuite
import scholarchain.core.model.*
import scholarchain.entityresolution.TestSupport
import scholarchain.entityresolution.TestSupport.{Ctx, cfg, policy}
import scholarchain.entityresolution.features.{Features, MentionView, NameStats}
import scholarchain.entityresolution.matching.*

/**
 * Adversarial: (1) the oversize-block policy never drops a block silently, at the boundary and
 * under both oversize policies; (2) missing evidence never raises a score or an outcome.
 */
final class AdversarialErBlockingAndEvidenceSpec extends AnyFunSuite {

  private val prov: Provenance = Provenance
    .create(
      Vector(SourceRef(SourceType.Dblp, "dblp", "v1", "seed")),
      Ctx.runId,
      "er.resolve-researcher",
      Ctx.transformationVersion,
      None
    )
    .toOption
    .get

  private val letters = "abcdefghijklmnopqrstuvwxyz"
  private def uniq(i: Int): String =
    Iterator.iterate(i)(_ / 26).take(3).map(d => letters(d % 26)).mkString

  /** `n` mentions named 'Wei Zhang'; coauthor group g(i) gives them shared coauthor names. */
  private def weis(n: Int, group: Int => Int = _ => -1): Vector[MentionView] =
    (0 until n).toVector.map { i =>
      val co =
        if (group(i) >= 0) s"Co${uniq(group(i))} Gr${uniq(group(i))}"
        else s"Lone${uniq(i)} Ox${uniq(i + 5)}"
      TestSupport.mention(
        s"conf/v$i/W$i",
        1,
        Vector("Wei Zhang", co),
        source = SourceType.Dblp,
        year = Some(2000 + i)
      )
    }

  private def withPolicy(max: Long, oversize: OversizePolicy): MatchPolicy =
    policy.copy(maxBlockSize = max, oversizePolicy = oversize)

  private def sig(b: OversizeBlock) = (b.keyKind, b.keyValue, b.primary, b.blockSize)

  // ---- oversize ------------------------------------------------------------------------------

  test("boundary: a block of exactly maxBlockSize is active, one more is recorded as oversize") {
    val p = withPolicy(5, OversizePolicy.RecordOnly)
    val five = Blocking.block(weis(5), p, prov)
    assert(five.oversize.isEmpty && five.counters("oversize_primary_blocks") == 0L)
    assert(five.pairs.size == 10, "5 members should give C(5,2) pairs")
    val six = Blocking.block(weis(6), p, prov)
    assert(six.oversize.nonEmpty && six.counters("oversize_primary_blocks") >= 1L)
    assert(six.pairs.isEmpty, "an oversize block must emit no pairs under RECORD_ONLY")
  }

  test(
    "RECORD_ONLY: nothing is dropped silently - every oversize block is written, with its size"
  ) {
    val ms = weis(12)
    val p = withPolicy(5, OversizePolicy.RecordOnly)
    val r = Blocking.block(ms, p, prov)
    assert(r.pairs.isEmpty)
    assert(r.oversize.nonEmpty)
    val ids = ms.map(_.mentionId).toSet
    r.oversize.foreach { b =>
      assert(b.blockSize == 12 && b.maxBlockSize == 5 && b.policy == OversizePolicy.RecordOnly)
      assert(b.disposition == BlockDisposition.OversizeBlock && b.fallbackKinds.isEmpty)
      assert(
        b.sampleMemberIds.size == OversizeBlock.MaxSample && b.sampleMemberIds.forall(ids.contains)
      )
      assert(
        b.sampleMemberIds == b.sampleMemberIds.sorted(using
          scholarchain.core.json.Utf8Order.ordering
        )
      )
      assert(b.provenance.pipelineRunId == Ctx.runId && b.provenance.sources.nonEmpty)
      assert(b.policyVersion == p.policyVersion)
    }
    assert(r.counters("mentions_in_oversize_blocks") == 12L)
    assert(r.counters("oversize_primary_blocks") == r.oversize.count(_.primary).toLong)
    assert(r.counters("largest_primary_block") == 12L)
  }

  test(
    "FALLBACK_KEYS: a mention in an oversize block is re-blocked by a fallback key, or recorded"
  ) {
    // 12 'Wei Zhang': coauthor groups of 4 (3 groups). Each group is a SURNAME_COAUTHOR block of 4 (<= 5)
    val ms = weis(12, i => i / 4)
    val r = Blocking.block(ms, withPolicy(5, OversizePolicy.FallbackKeys), prov)
    val overPrimary = r.oversize.filter(_.primary)
    assert(
      overPrimary.nonEmpty && overPrimary.forall(
        _.disposition == BlockDisposition.OversizeReblocked
      )
    )
    assert(overPrimary.forall(_.fallbackKinds == policy.fallbackKeyKinds.sortBy(_.wire)))
    val pairs = r.pairs.toVector
    assert(pairs.nonEmpty)
    pairs.foreach { p =>
      assert(p.keys.nonEmpty && p.keys.forall(!_.primary), "a fallback pair carries a primary key")
      assert(p.keys.exists(_.kind == BlockingKeyKind.SurnameCoauthor))
      assert(p.keys.forall(_.blockSize <= 5))
      assert(p.a.workId != p.b.workId)
    }
    // pairs only inside coauthor groups: (i / 4) equal
    val groupOf = ms.zipWithIndex.map((m, i) => m.mentionId -> i / 4).toMap
    pairs.foreach(p => assert(groupOf(p.a.mentionId) == groupOf(p.b.mentionId)))
    assert(pairs.size == 3 * 6, s"expected 3 groups x C(4,2), got ${pairs.size}")
  }

  test(
    "FALLBACK_KEYS: when the fallback block is oversize too, it is recorded as non-primary, not dropped"
  ) {
    val ms = weis(12, _ => 0) // every mention shares one coauthor: fallback block of 12 > 5
    val r = Blocking.block(ms, withPolicy(5, OversizePolicy.FallbackKeys), prov)
    assert(r.pairs.isEmpty)
    assert(r.oversize.exists(_.primary) && r.oversize.exists(!_.primary))
    assert(r.counters("oversize_fallback_blocks") >= 1L)
    r.oversize.filterNot(_.primary).foreach { b =>
      assert(
        b.disposition == BlockDisposition.OversizeBlock && b.blockSize == 12 && b.policy == OversizePolicy.RecordOnly
      )
    }
  }

  test("a full run writes every oversize block to the sink and counts it") {
    val ms = weis(12)
    val sink = new MemorySink
    val s = ResolutionRun.run(
      ms.sortBy(_.mentionId),
      Vector.empty,
      withPolicy(5, OversizePolicy.RecordOnly),
      cfg,
      Ctx,
      None,
      sink,
      prov
    )
    val blocks = sink.blocks.result()
    assert(blocks.nonEmpty)
    assert(s.counters("oversize_blocks_written") == blocks.size.toLong)
    assert(s.counters("blocking.oversize_primary_blocks") == blocks.count(_.primary).toLong)
    assert(
      s.counters.getOrElse("pairs_evaluated", 0L) == 0L,
      "pairs were evaluated from an oversize block"
    )
    assert(blocks.map(sig).distinct.size == blocks.size)
  }

  test("the smallest legal block size (2) works: a trio is oversize, a pair is not") {
    val p = withPolicy(2, OversizePolicy.RecordOnly)
    assert(Blocking.block(weis(2), p, prov).pairs.size == 1)
    val three = Blocking.block(weis(3), p, prov)
    assert(three.pairs.isEmpty && three.oversize.nonEmpty)
  }

  test("exact-identifier pairs bypass name blocking, and an oversize identifier group is counted") {
    val ms = (0 until 5).toVector.map(i =>
      TestSupport.mention(
        s"conf/id$i/W$i",
        1,
        Vector(s"Name${uniq(i)} Surname${uniq(i * 7)}", "Zed Qux"),
        Some(TestSupport.Orcid1)
      )
    )
    val (pairs, tooBig) = Blocking.exactIdentifierPairs(ms, 300)
    assert(pairs.size == 10 && tooBig == 0L)
    val (none, over) = Blocking.exactIdentifierPairs(ms, 4)
    assert(none.isEmpty && over == 1L, "an oversize identifier group must be counted, not hidden")
  }

  // ---- missing evidence ----------------------------------------------------------------------------

  private val names =
    Vector("Wei Zhang", "W. Zhang", "Jörg Müller", "J. Mueller", "Ann Lee", "A. Lee")
  private val titles = Vector(
    "Deep learning for graphs",
    "Graph deep learning",
    "A study of things",
    "Other topic entirely"
  )
  private val venues = Vector("conf/a", "conf/b", "journals/c")

  private def randomMention(rnd: java.util.Random, i: Int): MentionView = {
    val pos = 1 + rnd.nextInt(3)
    val team = pos + rnd.nextInt(3)
    val co = (0 until team)
      .map(k =>
        if (k == pos - 1) names(rnd.nextInt(names.size)) else names(rnd.nextInt(names.size))
      )
      .toVector
    val m = TestSupport.mention(
      s"conf/r${i % 50}/R$i",
      pos,
      co,
      year = if (rnd.nextBoolean()) Some(2000 + rnd.nextInt(25)) else None,
      title = titles(rnd.nextInt(titles.size)),
      venue = Some(venues(rnd.nextInt(venues.size)))
    )
    m.copy(
      affiliations = (0 until rnd.nextInt(3)).map(k => s"openalex:I${rnd.nextInt(3)}").toSet,
      citedWorks =
        if (rnd.nextBoolean()) Some((0 until rnd.nextInt(6)).map(k => s"w${rnd.nextInt(8)}").toSet)
        else None
    )
  }

  private val ablations: Vector[(String, MentionView => MentionView)] = Vector(
    "year" -> (_.copy(year = None)),
    "venue" -> (_.copy(venueKey = None)),
    "affiliations" -> (_.copy(affiliations = Set.empty)),
    "coauthors" -> (_.copy(coauthorKeys = Set.empty)),
    "title" -> (_.copy(title = "")),
    "citations" -> (_.copy(citedWorks = None)),
    "external ids" -> (_.copy(externalIds = Map.empty))
  )

  private def rank(o: MatchOutcome): Int = o match {
    case MatchOutcome.Rejected => 0
    case MatchOutcome.Unresolved => 1
    case MatchOutcome.Accepted => 2
    case MatchOutcome.Conflict => 3
  }

  test(
    "property: removing one kind of evidence from either mention never raises the score or outcome"
  ) {
    val rnd = new java.util.Random(20261105L)
    val pool = (0 until 120).toVector.map(randomMention(rnd, _))
    val stats = NameStats.of(pool)
    var trials = 0
    var strictlyLower = 0
    for (_ <- 0 until 400) {
      val x = pool(rnd.nextInt(pool.size))
      val y = pool(rnd.nextInt(pool.size))
      if (x.mentionId != y.mentionId && x.workId != y.workId) {
        val base = Resolver.evaluate(x, y, policy, stats, cfg)
        ablations.foreach { (what, f) =>
          Vector((f(x), y), (x, f(y)), (f(x), f(y))).foreach { (x2, y2) =>
            val e = Resolver.evaluate(x2, y2, policy, stats, cfg)
            trials += 1
            if (base.path == MatchPath.Probabilistic && e.path == MatchPath.Probabilistic) {
              assert(
                e.score <= base.score + 1e-12,
                s"removing $what raised the score ${base.score} -> ${e.score}"
              )
              assert(rank(e.outcome) <= rank(base.outcome), s"removing $what raised the outcome")
              if (e.score < base.score - 1e-12) strictlyLower += 1
            }
          }
        }
      }
    }
    assert(
      trials > 1000 && strictlyLower > 50,
      s"the property was exercised too weakly: $trials/$strictlyLower"
    )
  }

  test("an absent fact is absent from the features, never silently 0 or 1") {
    val x = TestSupport
      .mention("conf/m/X", 1, Vector("Wei Zhang", "Ann Lee"), year = None, title = "", venue = None)
      .copy(venueKey = None, citedWorks = None, affiliations = Set.empty)
    val y = TestSupport
      .mention("conf/n/Y", 1, Vector("Wei Zhang", "Bob Kim"), year = None, title = "", venue = None)
      .copy(venueKey = None, citedWorks = None, affiliations = Set.empty)
    val f = Features.compute(x, y, NameStats.empty, cfg)
    Vector(
      "year_distance",
      "year_proximity",
      "venue_compat",
      "affiliation_compat",
      "citation_evidence",
      "title_similarity",
      "shared_external_id"
    )
      .foreach(k => assert(!f.contains(k), s"$k is present with no evidence: ${f.get(k)}"))
    val raw = Features.rawFeatures(x, y)
    assert(
      !raw.contains("year_distance") && !raw.contains("same_venue") && !raw.contains("same_orcid")
    )
  }

  test(
    "no feature at all scores zero, and the same-name-only pair stays below the accept threshold"
  ) {
    assert(PolicyStore.score(policy, Map.empty) == 0.0)
    assert(PolicyStore.classify(policy, 0.0) == MatchOutcome.Rejected)
    assert(
      PolicyStore.score(policy, Map("unknown_feature" -> 1.0)) == 0.0,
      "an unweighted feature must not count"
    )
    val bare = Map(
      "name_similarity" -> 1.0,
      "surname_match" -> 1.0,
      "given_name_compat" -> 1.0,
      "initials_compat" -> 1.0
    )
    assert(PolicyStore.score(policy, bare) < policy.acceptThreshold)
    val everything = policy.featureWeights.keys.map(_ -> 1.0).toMap
    assert(math.abs(PolicyStore.score(policy, everything) - 1.0) < 1e-9)
  }

  test("huge finite feature values are clamped into [0,1]") {
    Vector(1e300, -1e300, 1e9, -1e9).foreach { v =>
      val s = PolicyStore.score(policy, policy.featureWeights.keys.map(_ -> v).toMap)
      assert(!s.isNaN && s >= 0.0 && s <= 1.0, s"score $s for feature value $v")
    }
  }

  test(
    "a non-finite feature value can never produce an ACCEPTED outcome or an adjudication request"
  ) {
    // Observed: the score is NaN for NaN and for +/-Infinity (0 * Infinity from the zero-weight
    // features), reported as a robustness finding. The safety property that matters is that a
    // non-finite value is never read as evidence for a merge.
    Vector(Double.NaN, Double.PositiveInfinity, Double.NegativeInfinity).foreach { v =>
      val s = PolicyStore.score(policy, policy.featureWeights.keys.map(_ -> v).toMap)
      assert(PolicyStore.classify(policy, s) != MatchOutcome.Accepted, s"value $v -> score $s")
      assert(!MatchPolicy.inAdjudicationBand(policy, s), s"value $v -> score $s")
    }
  }
}
