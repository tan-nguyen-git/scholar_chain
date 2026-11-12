package scholarchain.adversarial

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.core.ids.StableIds
import scholarchain.core.model.*
import scholarchain.entityresolution.TestSupport
import scholarchain.entityresolution.TestSupport.{Ctx, Orcid1, cfg, policy}
import scholarchain.entityresolution.features.MentionView
import scholarchain.entityresolution.matching.*

/**
 * PROVING TESTS FOR PHASE 11 FINDINGS A-2 AND A-3 (stage S12, step e): entity resolution with an
 * ORCID asserted on both sides of a split, and single-link chaining in a fallback-reblocked
 * common-name block.
 *
 * A-2 (code-reviewer pass A): a merged cluster took `orcid:<o>` whenever its members asserted one
 * ORCID, so two clusters asserting the same ORCID both took it and `Assignments.build` threw. The
 * decided rule (entity-resolution-engineer report 14): a merged cluster takes `orcid:<o>` only when
 * EVERY mention asserting o is inside it; otherwise it takes the hypothesis id `scr:v1:...` of its
 * smallest mention, its non-anchor CLUSTER_ASSIGNMENT decisions carry `CLUSTER_ORCID_DISPUTED`, and
 * the run counts `clusters_orcid_disputed` and `orcids_split_across_identities`.
 *
 * A-3 (code-reviewer pass A): union-find merges M2 and M3 through M1 although M2 and M3 were never
 * compared. Decided (option b, report 14): the merge stays (policy unchanged), and each member
 * joined to another member without its own ACCEPTED pair carries
 * `CLUSTER_CHAINED_PAIR_NOT_EVALUATED` with feature `cluster_pairs_not_evaluated` = that count;
 * four counters record it. A fully compared cluster gets no flag and no extra feature.
 *
 * Expected values come from the mentions written here and from those rules. Accepts come from the
 * documented DBLP rule (equal suffix-less or equal suffixed person labels in one DBLP snapshot are
 * accepted, DBLP_PERSON_LABEL_EQUAL; AdversarialErIdentitySpec pins it), and a shared ORCID with
 * different DBLP homonym suffixes is a CONFLICT (EXACT_ID_ORCID_LABEL_DISAGREES, pinned there too).
 */
final class DisputedOrcidAndChainedClusterAdversarialSpec extends AnyFunSuite with Matchers {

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

  private def run(
      ms: Vector[MentionView],
      p: MatchPolicy = policy
  ): (Vector[MatchDecision], RunSummary) = {
    val sink = new MemorySink
    val s = ResolutionRun.run(ms.sortBy(_.mentionId), Vector.empty, p, cfg, Ctx, None, sink, prov)
    (sink.decisions.result(), s)
  }

  private def clusterDecisions(ds: Vector[MatchDecision]): Vector[MatchDecision] =
    ds.filter(_.reasonCodes.contains("CLUSTER_ASSIGNMENT"))

  private def hyp(m: MentionView): String =
    Decisions.hypothesisId(policy.policyVersion, m.mentionId)

  private val Disputed = "CLUSTER_ORCID_DISPUTED"
  private val NotEvaluated = "CLUSTER_CHAINED_PAIR_NOT_EVALUATED"
  private val Unresolved = "CLUSTER_CHAINED_PAIR_UNRESOLVED"
  private val orcidId: String = StableIds.orcidResearcherId(Orcid1).toOption.get

  // ---- A-2 ------------------------------------------------------------------------------------

  // The reviewer's exact input.
  private val A =
    TestSupport.mention("conf/a2/W1", 1, Vector("Wei Zhang 0001", "Ann Lee"), Some(Orcid1))
  private val B =
    TestSupport.mention("conf/a2/W2", 1, Vector("Wei Zhang 0002", "Bob Kim"), Some(Orcid1))
  private val C = TestSupport.mention("conf/a2/W3", 1, Vector("Wei Zhang 0001", "Cy Dun"))
  private val D = TestSupport.mention("conf/a2/W4", 1, Vector("Wei Zhang 0002", "Di Eng"))

  test("A-2 premise: A~C and B~D are accepted by the DBLP label rule, A~B is a CONFLICT") {
    TestSupport.eval(A, C).outcome shouldBe MatchOutcome.Accepted
    TestSupport.eval(B, D).outcome shouldBe MatchOutcome.Accepted
    TestSupport.eval(A, B).outcome shouldBe MatchOutcome.Conflict
  }

  test("A-2: two clusters asserting one ORCID: no throw, two distinct scr:v1 ids, both flagged") {
    val (ds, summary) =
      try run(Vector(A, B, C, D))
      catch { case e: Throwable => fail(s"the run threw: ${e.getClass.getSimpleName}") }
    val merged = summary.clusters.clusters.filter(_.members.size > 1)
    merged.map(_.members.map(_.mentionId).toSet).toSet shouldBe Set(
      Set(A.mentionId, C.mentionId),
      Set(B.mentionId, D.mentionId)
    )
    merged.map(_.researcherId).distinct.size shouldBe 2
    merged.foreach { c =>
      withClue(c.researcherId) {
        c.researcherId should startWith("scr:v1:")
        c.researcherId should not be orcidId
        // The id is the hypothesis id of the cluster's smallest mention (the anchor).
        c.members.map(hyp) should contain(c.researcherId)
      }
    }
    // Every non-anchor member carries CLUSTER_ORCID_DISPUTED on its cluster assignment.
    val cds = clusterDecisions(ds)
    merged.foreach { c =>
      val nonAnchor = c.members.filterNot(m => hyp(m) == c.researcherId)
      nonAnchor.size shouldBe 1
      nonAnchor.foreach { m =>
        val d = cds.find(_.sourceRecordId == m.mentionId).getOrElse(fail("no cluster decision"))
        d.targetId shouldBe Some(c.researcherId)
        d.reasonCodes should contain(Disputed)
        d.decision shouldBe MatchOutcome.Accepted
      }
    }
    // Counters as the rule implies: both merged clusters are disputed; one ORCID value is split
    // across two identities.
    summary.counters.getOrElse("clusters_orcid_disputed", -1L) shouldBe 2L
    summary.counters.getOrElse("orcids_split_across_identities", -1L) shouldBe 1L
    // No identity anywhere carries the disputed ORCID id.
    summary.assignments.size shouldBe 4
    summary.assignments.map(_.researcherId) should not contain orcidId
  }

  test("A-2: a cluster versus a singleton asserting the same ORCID: the cluster is disputed") {
    // A~C merge; B asserts the same ORCID alone (it conflicts with A and has no partner).
    val (ds, summary) = run(Vector(A, B, C))
    val merged = summary.clusters.clusters.filter(_.members.size > 1)
    merged.size shouldBe 1
    val c = merged.head
    c.members.map(_.mentionId).toSet shouldBe Set(A.mentionId, C.mentionId)
    c.researcherId should startWith("scr:v1:")
    c.researcherId should not be orcidId
    val nonAnchor = c.members.filterNot(m => hyp(m) == c.researcherId)
    nonAnchor.size shouldBe 1
    clusterDecisions(ds)
      .find(_.sourceRecordId == nonAnchor.head.mentionId)
      .map(_.reasonCodes) match {
      case Some(rc) => rc should contain(Disputed)
      case None => fail("the non-anchor member has no cluster decision")
    }
    summary.counters.getOrElse("clusters_orcid_disputed", -1L) shouldBe 1L
    summary.counters.getOrElse("orcids_split_across_identities", -1L) shouldBe 1L
    // B is not under the cluster's identity, and no two identities share an orcid: id.
    val ids = summary.assignments.map(a => a.mentionId -> a.researcherId).toMap
    ids(B.mentionId) should not be c.researcherId
    summary.assignments
      .filter(_.researcherId.startsWith("orcid:"))
      .groupBy(_.researcherId)
      .values
      .foreach(as => as.map(a => ids(a.mentionId)).distinct.size shouldBe 1)
  }

  test("A-2 control: an undisputed ORCID cluster keeps the orcid: id and gets no dispute flag") {
    val (ds, summary) = run(Vector(A, C))
    val merged = summary.clusters.clusters.filter(_.members.size > 1)
    merged.map(_.researcherId) shouldBe Vector(orcidId)
    clusterDecisions(ds).flatMap(_.reasonCodes) should not contain Disputed
    summary.counters.getOrElse("clusters_orcid_disputed", 0L) shouldBe 0L
    summary.counters.getOrElse("orcids_split_across_identities", 0L) shouldBe 0L
  }

  // ---- A-3 ------------------------------------------------------------------------------------

  private val fallbackPolicy: MatchPolicy =
    policy.copy(maxBlockSize = 5, oversizePolicy = OversizePolicy.FallbackKeys)

  /**
   * Seven DBLP 'Wei Zhang' mentions: the primary SURNAME_INITIAL block has 7 > 5 members, so it is
   * oversize and re-blocked with the fallback keys (SURNAME_COAUTHOR, SURNAME_VENUE_YEAR).
   *   - M1 (venue conf/cva, 2010, coauthor Qa Coone) and M2 (venue conf/cvb, 2011, coauthor Qa
   *     Coone) share only a coauthor block;
   *   - M1 and M3 (venue conf/cva, 2010, coauthor Rb Cotwo) share only a venue-year block;
   *   - M2 and M3 share no key, so they are never compared;
   *   - M4..M7 have their own coauthor, venue and year, so they share no fallback key with anyone.
   */
  private val M1 =
    TestSupport.mention("conf/cva/W1", 1, Vector("Wei Zhang", "Qa Coone"), year = Some(2010))
  private val M2 =
    TestSupport.mention("conf/cvb/W2", 1, Vector("Wei Zhang", "Qa Coone"), year = Some(2011))
  private val M3 =
    TestSupport.mention("conf/cva/W3", 1, Vector("Wei Zhang", "Rb Cotwo"), year = Some(2010))
  private val fillers: Vector[MentionView] = (4 to 7).toVector.map(i =>
    TestSupport.mention(
      s"conf/cvf$i/W$i",
      1,
      Vector("Wei Zhang", s"Filler${"abcd" (i - 4)} Solo${"wxyz" (i - 4)}"),
      year = Some(1990 + i)
    )
  )

  test(
    "A-3 premise: the primary block is oversize, M1~M2 and M1~M3 are accepted, M2/M3 never met"
  ) {
    val r = Blocking.block((Vector(M1, M2, M3) ++ fillers).toIndexedSeq, fallbackPolicy, prov)
    r.oversize.exists(_.primary) shouldBe true
    val pairs = r.pairs.toVector.map(p => Set(p.a.mentionId, p.b.mentionId))
    pairs should contain(Set(M1.mentionId, M2.mentionId))
    pairs should contain(Set(M1.mentionId, M3.mentionId))
    pairs should not contain Set(M2.mentionId, M3.mentionId)
    pairs.size shouldBe 2
    TestSupport.eval(M1, M2).outcome shouldBe MatchOutcome.Accepted
    TestSupport.eval(M1, M3).outcome shouldBe MatchOutcome.Accepted
  }

  test(
    "A-3: the chained cluster is still merged; M2 and M3 are flagged; counters as the rule says"
  ) {
    val (ds, summary) = run(Vector(M1, M2, M3) ++ fillers, fallbackPolicy)
    val merged = summary.clusters.clusters.filter(_.members.size > 1)
    merged.map(_.members.map(_.mentionId).toSet) shouldBe Vector(
      Set(M1.mentionId, M2.mentionId, M3.mentionId)
    )
    val c = merged.head
    val cds = clusterDecisions(ds)
    def decisionOf(m: MentionView): Option[MatchDecision] =
      cds.find(_.sourceRecordId == m.mentionId)
    // M2 and M3 each share the cluster with one mention they were never compared to.
    Vector(M2, M3).filterNot(m => hyp(m) == c.researcherId).foreach { m =>
      val d = decisionOf(m).getOrElse(fail("no cluster decision"))
      withClue(d.reasonCodes) {
        d.reasonCodes should contain(NotEvaluated)
        d.reasonCodes should not contain Unresolved
        d.features.get("cluster_pairs_not_evaluated") shouldBe Some(1.0)
        d.decision shouldBe MatchOutcome.Accepted
      }
    }
    // At most one of M2, M3 is the anchor, so the never-compared pair is visible at least once.
    Vector(M2, M3).count(m =>
      decisionOf(m).exists(_.reasonCodes.contains(NotEvaluated))
    ) should be >= 1
    // M1 was compared with both: no flag on it (when it has a decision).
    decisionOf(M1).foreach { d =>
      d.reasonCodes should not contain NotEvaluated
      d.features.keySet should not contain "cluster_pairs_not_evaluated"
    }
    summary.counters.getOrElse("cluster_member_pairs_not_evaluated", -1L) shouldBe 1L
    summary.counters.getOrElse("cluster_member_pairs_unresolved", -1L) shouldBe 0L
    summary.counters.getOrElse("mentions_chained_in_merged_clusters", -1L) shouldBe 2L
    summary.counters.getOrElse("clusters_merged_chained", -1L) shouldBe 1L
  }

  // ---- A-3, the UNRESOLVED half (Phase 11 G2-3) -----------------------------------------------

  /**
   * Three 'Wei Zhang' mentions in one primary SURNAME_INITIAL block (3 <= 300, so every pair is
   * compared), with the expectation derived from the exact rules and the policy weights:
   *   - X (DBLP, ORCID o) and Y (DBLP, no ORCID) carry the equal DBLP label 'Wei Zhang' in one DBLP
   *     snapshot: rule 3 does not apply (only X has an ORCID), rule 5 ACCEPTS (label equal);
   *   - X and Z (OpenAlex, ORCID o) share the ORCID and have compatible surnames, and Z has no DBLP
   *     label, so rule 3 ACCEPTS (EXACT_ID_ORCID);
   *   - Y and Z: no shared identifier, no DBLP label on Z, no linked work, so no exact rule fires
   *     and the policy score decides. Different coauthors (overlap 0), disjoint titles, a year gap
   *     of 30 (> yearWindow 10), different or absent venues, no affiliations and no external id on
   *     Y, so the only features that can be positive are name_similarity 0.1, surname_match 0.1,
   *     given_name_compat 0.2, initials_compat 0.05, name_rarity 0.08 and author_order_agreement
   *     0.02: score <= 0.55 < acceptThreshold 0.7. Equal names give surname, given name, initials
   *     and name similarity 1.0 each: score >= 0.45 > rejectThreshold 0.35. So Y~Z is UNRESOLVED
   *     (and the run has no adjudicator, so it stays UNRESOLVED).
   * Union-find merges {X, Y, Z} through X. For Y and Z (n = 3): accepted inside 1, unresolved
   * inside 1, so not evaluated = 3 - 1 - 1 - 1 = 0 and unresolved = 1. For X: accepted 2, so 0 and 0.
   * Counters: cluster_member_pairs_unresolved = (0 + 1 + 1) / 2 = 1, not evaluated 0, chained
   * mentions 2, chained clusters 1. Every ORCID holder (X, Z) is inside the cluster, so the cluster
   * takes the orcid: id and no member is the anchor (every member has a decision).
   */
  private val UX = TestSupport.mention(
    "conf/ux/W1",
    1,
    Vector("Wei Zhang", "Ann Lee"),
    Some(Orcid1),
    year = Some(2015),
    title = "Graph partitioning heuristics"
  )
  private val UY = TestSupport.mention(
    "conf/uy/W2",
    1,
    Vector("Wei Zhang", "Bob Kim"),
    year = Some(1990),
    title = "Protein folding kinetics"
  )
  private val UZ = TestSupport.mention(
    "W7700001",
    1,
    Vector("Wei Zhang", "Cy Dun"),
    Some(Orcid1),
    source = SourceType.OpenAlex,
    dataset = "openalex",
    year = Some(2020),
    title = "Coastal sediment transport"
  )

  test("A-3 (G2-3) premise: X~Y and X~Z accepted by exact rules, Y~Z UNRESOLVED by the score") {
    TestSupport.eval(UX, UY).outcome shouldBe MatchOutcome.Accepted
    TestSupport.eval(UX, UZ).outcome shouldBe MatchOutcome.Accepted
    val yz = TestSupport.eval(UY, UZ)
    withClue(s"Y~Z score ${yz.score}, features ${yz.features}: ") {
      yz.method shouldBe MatchMethod.Probabilistic
      yz.outcome shouldBe MatchOutcome.Unresolved
      yz.features.get("coauthor_overlap") shouldBe Some(0.0)
      yz.features.get("year_proximity") shouldBe Some(0.0)
      yz.features.getOrElse("title_similarity", 0.0) shouldBe 0.0
      Vector("surname_match", "given_name_compat", "initials_compat", "name_similarity")
        .foreach(k => yz.features.get(k) shouldBe Some(1.0))
    }
    val r = Blocking.block(Vector(UX, UY, UZ).toIndexedSeq, policy, prov)
    r.oversize shouldBe empty
    r.pairs.toVector.map(p => Set(p.a.mentionId, p.b.mentionId)) should contain(
      Set(UY.mentionId, UZ.mentionId)
    )
  }

  test("A-3 (G2-3): a merged cluster with an UNRESOLVED member pair is flagged and counted") {
    val (ds, summary) = run(Vector(UX, UY, UZ))
    val merged = summary.clusters.clusters.filter(_.members.size > 1)
    merged.map(_.members.map(_.mentionId).toSet) shouldBe Vector(
      Set(UX.mentionId, UY.mentionId, UZ.mentionId)
    )
    val c = merged.head
    c.researcherId shouldBe orcidId
    val cds = clusterDecisions(ds)
    def decisionOf(m: MentionView): MatchDecision =
      cds.find(_.sourceRecordId == m.mentionId).getOrElse(fail(s"no cluster decision"))
    // Y and Z: one UNRESOLVED pair each inside the cluster, nothing left unevaluated.
    Vector(UY, UZ).foreach { m =>
      val d = decisionOf(m)
      withClue(s"${m.mentionId}: ${d.reasonCodes}, ${d.features}: ") {
        d.reasonCodes should contain(Unresolved)
        d.reasonCodes should not contain NotEvaluated
        d.features.get("cluster_pairs_unresolved") shouldBe Some(1.0)
        d.features.keySet should not contain "cluster_pairs_not_evaluated"
        d.decision shouldBe MatchOutcome.Accepted
      }
    }
    // X was accepted with both: no chain flag.
    val dx = decisionOf(UX)
    dx.reasonCodes should not contain Unresolved
    dx.reasonCodes should not contain NotEvaluated
    dx.features.keySet should not contain "cluster_pairs_unresolved"
    summary.counters.getOrElse("cluster_member_pairs_unresolved", -1L) shouldBe 1L
    summary.counters.getOrElse("cluster_member_pairs_not_evaluated", -1L) shouldBe 0L
    summary.counters.getOrElse("mentions_chained_in_merged_clusters", -1L) shouldBe 2L
    summary.counters.getOrElse("clusters_merged_chained", -1L) shouldBe 1L
  }

  test("A-3 control: a fully compared cluster gets no chain flag and no extra feature") {
    // Three 'Wei Zhang' mentions in one primary block of 3 <= 300: every pair is compared.
    val ms = Vector(
      TestSupport.mention("conf/fa/W1", 1, Vector("Wei Zhang", "Ann Lee")),
      TestSupport.mention("conf/fb/W2", 1, Vector("Wei Zhang", "Bob Kim")),
      TestSupport.mention("conf/fc/W3", 1, Vector("Wei Zhang", "Cy Dun"))
    )
    val (ds, summary) = run(ms)
    summary.clusters.clusters.filter(_.members.size > 1).map(_.members.size) shouldBe Vector(3)
    val cds = clusterDecisions(ds)
    cds.size shouldBe 2
    cds.foreach { d =>
      d.reasonCodes.filter(_.startsWith("CLUSTER_")) shouldBe Vector("CLUSTER_ASSIGNMENT")
      d.reasonCodes.last shouldBe "CLUSTER_ASSIGNMENT"
      d.features.keySet.filter(_.startsWith("cluster_")) shouldBe Set("cluster_size")
    }
    summary.counters.getOrElse("cluster_member_pairs_not_evaluated", 0L) shouldBe 0L
    summary.counters.getOrElse("mentions_chained_in_merged_clusters", 0L) shouldBe 0L
    summary.counters.getOrElse("clusters_merged_chained", 0L) shouldBe 0L
  }
}
