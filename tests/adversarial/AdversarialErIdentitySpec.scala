package scholarchain.adversarial

import org.scalatest.funsuite.AnyFunSuite
import scholarchain.core.ids.StableIds
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.entityresolution.TestSupport
import scholarchain.entityresolution.TestSupport.{Ctx, Orcid1, Orcid2, Orcid3, cfg, policy}
import scholarchain.entityresolution.features.{Features, MentionView, NameStats}
import scholarchain.entityresolution.matching.*
import scholarchain.entityresolution.normalize.Normalize

/**
 * Adversarial entity-resolution cases: common names, transliteration, initials, particles, DBLP
 * homonym suffixes, duplicate ids, ORCID conflicts (direct, owner-multiple, cross-scheme,
 * transitive). Synthetic mentions only. An authoritative-id contradiction must never merge.
 */
final class AdversarialErIdentitySpec extends AnyFunSuite {

  /** Wraps the shared builder so that synthetic keys are valid DBLP keys / OpenAlex work ids. */
  private def mention(
      key: String,
      pos: Int,
      names: Vector[String],
      orcid: Option[String] = None,
      source: SourceType = SourceType.Dblp,
      dataset: String = "dblp",
      year: Option[Int] = Some(2015),
      title: String = "A study of things",
      venue: Option[String] = None,
      workKeys: Set[String] = Set.empty,
      sourceAuthorId: Option[String] = None,
      affiliations: Set[String] = Set.empty
  ): MentionView = {
    val k =
      if (source == SourceType.Dblp) { if (key.contains("/")) key else s"conf/x/$key" }
      else if (key.matches("W[0-9]+")) key
      else "W" + (math.abs(key.hashCode.toLong) % 1000000000L + 1000L)
    TestSupport.mention(
      k,
      pos,
      names,
      orcid,
      source,
      dataset,
      year,
      title,
      venue,
      workKeys,
      sourceAuthorId,
      affiliations
    )
  }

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

  private def runAll(
      ms: Vector[MentionView],
      j04: Vector[ExactIdentifierConflict] = Vector.empty
  ): (Vector[MatchDecision], RunSummary) = {
    val sink = new MemorySink
    val s = ResolutionRun.run(ms.sortBy(_.mentionId), j04, policy, cfg, Ctx, None, sink, prov)
    (sink.decisions.result(), s)
  }

  private def ev(a: MentionView, b: MentionView, stats: NameStats = NameStats.empty) =
    Resolver.evaluate(a, b, policy, stats, cfg)

  private val letters = "abcdefghijklmnopqrstuvwxyz"
  private def uniq(i: Int, n: Int = 3): String =
    Iterator.iterate(i)(_ / 26).take(n).map(d => letters(d % 26)).mkString

  // ---- common names --------------------------------------------------------------------------

  test("40 'Wei Zhang' mentions with no identifier and unrelated coauthors: nothing is accepted") {
    val ms = (0 until 40).toVector.map { i =>
      mention(
        s"W${100000 + i}",
        1,
        Vector("Wei Zhang", s"Qx${uniq(i)} Rv${uniq(i + 7)}"),
        source = SourceType.OpenAlex,
        dataset = "openalex",
        year = Some(2010 + i % 12),
        title = s"Study number ${uniq(i)} of ${uniq(i * 3)}"
      )
    }
    val (ds, summary) = runAll(ms)
    assert(ds.nonEmpty)
    assert(!ds.exists(_.decision == MatchOutcome.Accepted), "a name-only pair was accepted")
    assert(summary.counters.getOrElse("clusters_merged", 0L) == 0L)
    assert(summary.clusters.clusters.forall(_.members.size == 1))
  }

  test(
    "name evidence alone can never reach the accept threshold, even when everything else agrees"
  ) {
    val a = mention(
      "A",
      1,
      Vector("Wei Zhang", "Bo Li"),
      source = SourceType.OpenAlex,
      dataset = "openalex",
      venue = Some("conf/x")
    )
    val b = mention(
      "B",
      1,
      Vector("Wei Zhang", "Cy Wu"),
      source = SourceType.OpenAlex,
      dataset = "openalex",
      venue = Some("conf/x")
    )
    val stats = NameStats.of(Vector.fill(300)(a)) // a very common name lowers rarity
    val e = ev(a, b, stats)
    assert(e.outcome != MatchOutcome.Accepted, s"score ${e.score}")
    assert(e.score < policy.acceptThreshold)
  }

  test(
    "documented DBLP convention: equal suffix-less labels in one DBLP snapshot are accepted by rule"
  ) {
    // This is the assumption flagged by entity-resolution-engineer (unverified): record it, so a
    // change to the rule is a visible test failure.
    val a = mention("conf/a/W1", 1, Vector("Wei Zhang", "Ann Lee"))
    val b = mention("conf/b/W2", 1, Vector("Wei Zhang", "Bob Kim"))
    val e = ev(a, b)
    assert(e.outcome == MatchOutcome.Accepted && e.rulesFired == Vector("DBLP_PERSON_LABEL_EQUAL"))
  }

  // ---- homonym suffixes ------------------------------------------------------------------------

  test("DBLP homonyms 0001 vs 0002 are rejected even with identical coauthors, venue and year") {
    val a = mention(
      "conf/v/H1",
      1,
      Vector("Wei Zhang 0001", "Ann Lee", "Bob Kim"),
      year = Some(2020),
      title = "Same title"
    )
    val b = mention(
      "conf/v/H2",
      1,
      Vector("Wei Zhang 0002", "Ann Lee", "Bob Kim"),
      year = Some(2020),
      title = "Same title"
    )
    val e = ev(a, b)
    assert(
      e.outcome == MatchOutcome.Rejected && e.rulesFired == Vector(
        "DBLP_PERSON_LABEL_DIFFERENT_SUFFIX"
      )
    )
  }

  test(
    "equal suffixed labels are accepted; the same suffix in another dataset is not decided by the label rule"
  ) {
    val a = mention("conf/v/S1", 1, Vector("Wei Zhang 0003", "Ann Lee"))
    val b = mention("conf/w/S2", 1, Vector("Wei Zhang 0003", "Bob Kim"))
    assert(ev(a, b).rulesFired == Vector("DBLP_PERSON_LABEL_EQUAL"))
    val c = mention("conf/w/S3", 1, Vector("Wei Zhang 0003", "Bob Kim"), dataset = "dblp-other")
    val e = ev(a, c)
    assert(e.path != MatchPath.ExactId, "labels of different datasets are not comparable")
    assert(e.outcome != MatchOutcome.Accepted)
  }

  test(
    "a suffix-less 'Wei Zhang' and a suffixed 'Wei Zhang 0003' with unrelated coauthors are not accepted"
  ) {
    val a = mention("conf/v/N1", 1, Vector("Wei Zhang", "Ann Lee"))
    val b = mention("conf/v/N2", 1, Vector("Wei Zhang 0003", "Bob Kim"), year = Some(1999))
    assert(ev(a, b).outcome != MatchOutcome.Accepted)
  }

  // ---- transliteration and diacritics ------------------------------------------------------------

  private def v(name: String, k: String = "T") =
    mention(k, 1, Vector(name, "Zed Qux"), source = SourceType.OpenAlex, dataset = "openalex")

  test("spelling variants of one person share a SURNAME_INITIAL block key") {
    val pairs = Vector(
      "Jörg Müller" -> "Joerg Mueller",
      "Jörg Müller" -> "Jorg Muller",
      "José García" -> "Jose Garcia",
      "Łukasz Kowalski" -> "Lukasz Kowalski",
      "Søren Ørsted" -> "Soren Orsted",
      "Zoë Åström" -> "Zoe Astrom",
      "Nguyễn Văn An" -> "Nguyen Van An",
      "Müller, Jörg" -> "Jörg Müller",
      "Zhang, Wei" -> "Wei Zhang",
      "René Descartes" -> "Rene Descartes",
      "Ångström, Anders" -> "Anders Angstrom"
    )
    pairs.foreach { (x, y) =>
      val kx = Blocking.keysFor(v(x, "X"), BlockingKeyKind.SurnameInitial).toSet
      val ky = Blocking.keysFor(v(y, "Y"), BlockingKeyKind.SurnameInitial).toSet
      assert(kx.intersect(ky).nonEmpty, s"'$x' and '$y' share no block key: $kx / $ky")
    }
  }

  test("transliteration variants without any further evidence are candidates but never accepted") {
    val a = mention(
      "A",
      1,
      Vector("Jörg Müller", "Ann Lee"),
      source = SourceType.OpenAlex,
      dataset = "openalex"
    )
    val b = mention(
      "B",
      1,
      Vector("Joerg Mueller", "Bob Kim"),
      source = SourceType.OpenAlex,
      dataset = "openalex"
    )
    assert(ev(a, b).outcome != MatchOutcome.Accepted)
  }

  test("distinct people whose folded names collide get no ORCID-free accept (Li vs Lí)") {
    val a = mention(
      "A",
      1,
      Vector("Ming Li", "Ann Lee"),
      source = SourceType.OpenAlex,
      dataset = "openalex",
      orcid = Some(Orcid1)
    )
    val b = mention(
      "B",
      1,
      Vector("Ming Lí", "Bob Kim"),
      source = SourceType.OpenAlex,
      dataset = "openalex",
      orcid = Some(Orcid2)
    )
    val e = ev(a, b)
    assert(
      e.outcome == MatchOutcome.Rejected,
      s"different ORCIDs must reject: ${e.outcome} ${e.rulesFired}"
    )
  }

  test("hostile names never throw and never yield empty or '|'-leading block keys") {
    val hostile = Vector(
      "",
      " ",
      "   \t  ",
      "-",
      "---",
      "...",
      "0000",
      "A",
      "Jr.",
      "李 明",
      "محمد علي",
      "Σωκράτης",
      "O'Neil",
      "Dr. Sam O'Neil",
      "😀 Smile",
      "Ng Mei-Ling",
      "x" * 10000,
      "A " * 2000,
      "\u0000Zhang\u0000 Wei",
      "van der van den von de la",
      "Wei Zhang 0001 0002 0003",
      "Smith, , John",
      ",",
      "Mülleŕ Jörg" // combining marks
    )
    hostile.foreach { n =>
      val built = MentionView.build(
        "dblp:conf/h/H1",
        1,
        Vector(n, "Zed Qux"),
        None,
        None,
        Set.empty,
        SourceType.Dblp,
        "dblp",
        "v1",
        "conf/h/H1",
        "t",
        Some(2020),
        None,
        Set.empty
      )
      built.foreach { m =>
        BlockingKeyKind.values.foreach { k =>
          Blocking.keysFor(m, k).foreach { key =>
            assert(key.nonEmpty && !key.startsWith("|"), s"bad key '$key' for '${n.take(20)}' $k")
          }
        }
        // scoring a hostile name against a normal one must also not throw
        val other = mention("O", 1, Vector("Ann Lee", "Bob Kim"))
        val e = ev(m, other)
        assert(e.score >= 0.0 && e.score <= 1.0 && !e.score.isNaN)
      }
    }
  }

  // ---- initials and particles --------------------------------------------------------------------

  test("'J. Smith' blocks with 'John Smith' but is never accepted by names alone") {
    val a = mention(
      "A",
      1,
      Vector("J. Smith", "Ann Lee"),
      source = SourceType.OpenAlex,
      dataset = "openalex"
    )
    val b = mention(
      "B",
      1,
      Vector("John Smith", "Bob Kim"),
      source = SourceType.OpenAlex,
      dataset = "openalex"
    )
    val ka = Blocking.keysFor(a, BlockingKeyKind.SurnameInitial).toSet
    val kb = Blocking.keysFor(b, BlockingKeyKind.SurnameInitial).toSet
    assert(ka.intersect(kb).nonEmpty)
    assert(ev(a, b).outcome != MatchOutcome.Accepted)
  }

  test("incompatible given names/initials are not reported as compatible") {
    val a = mention(
      "A",
      1,
      Vector("J. Smith", "Ann Lee"),
      source = SourceType.OpenAlex,
      dataset = "openalex"
    )
    val b = mention(
      "B",
      1,
      Vector("Karl Smith", "Bob Kim"),
      source = SourceType.OpenAlex,
      dataset = "openalex"
    )
    assert(Features.initialsCompat(a, b) != Some(1.0))
    assert(ev(a, b).outcome != MatchOutcome.Accepted)
    // and a different initial does not share the SURNAME_INITIAL key
    val ka = Blocking.keysFor(a, BlockingKeyKind.SurnameInitial).toSet
    val kb = Blocking.keysFor(b, BlockingKeyKind.SurnameInitial).toSet
    assert(ka.intersect(kb).forall(_.startsWith("smith|") == false), s"$ka $kb")
  }

  test("name particles stay with the surname in the 'Given particle Surname' written forms") {
    val forms = Vector("Ludwig van Beethoven", "Ludwig Van Beethoven", "L. van Beethoven")
    val keys = forms.map(f => Normalize.parseName(f).surnameKey)
    assert(keys.distinct.size == 1, s"surname keys differ: $keys")
    val ms = forms.zipWithIndex.map((f, i) => v(f, s"P$i"))
    val shared =
      ms.map(m => Blocking.keysFor(m, BlockingKeyKind.SurnameInitial).toSet).reduce(_ intersect _)
    assert(shared.nonEmpty, "particle forms share no block key")
  }

  test("name particles stay with the surname in the 'Surname, Given particle' written form") {
    val a = Normalize.parseName("Beethoven, Ludwig van")
    val b = Normalize.parseName("Ludwig van Beethoven")
    assert(a.surnameKey == b.surnameKey, s"'${a.surnameKey}' != '${b.surnameKey}'")
    val ka =
      Blocking.keysFor(v("Beethoven, Ludwig van", "Q1"), BlockingKeyKind.SurnameInitial).toSet
    val kb = Blocking.keysFor(v("Ludwig van Beethoven", "Q2"), BlockingKeyKind.SurnameInitial).toSet
    assert(ka.intersect(kb).nonEmpty, s"no shared block key: $ka / $kb")
  }

  // ---- duplicate ids -------------------------------------------------------------------------------

  test("the same mention listed twice produces no self-pair decision and does not crash") {
    val a = mention("conf/a/D1", 1, Vector("Ann Lee", "Bo Chen"), Some(Orcid1))
    val b = mention("conf/b/D2", 1, Vector("Ann Lee", "Cy Dun"), Some(Orcid1))
    val (ds, _) = runAll(Vector(a, a, b, b))
    ds.foreach { d =>
      d.targetId.foreach(t =>
        assert(
          t != Decisions.hypothesisId(policy.policyVersion, d.sourceRecordId),
          s"self decision ${d.decisionId}"
        )
      )
    }
    assert(ds.exists(_.decision == MatchOutcome.Accepted))
  }

  test("two mentions of ONE work carrying the same ORCID are never merged with each other") {
    // a byline holds distinct people: A, C are the same work. B (another work) accepts both.
    val a = mention("conf/s/A", 1, Vector("Ann Lee", "Ann Lee"), Some(Orcid1))
    val c = mention("conf/s/A", 2, Vector("Ann Lee", "Ann Lee"), Some(Orcid1))
    val b = mention("conf/t/B", 1, Vector("Ann Lee", "Bob Kim"), Some(Orcid1))
    val (ds, summary) = runAll(Vector(a, b, c))
    summary.clusters.clusters.foreach { cl =>
      assert(
        cl.members.map(_.workId).distinct.size == cl.members.size,
        "two mentions of one work merged"
      )
    }
    assert(
      !ds.exists(d =>
        d.decision == MatchOutcome.Accepted && d.reasonCodes.contains("CLUSTER_ASSIGNMENT")
      )
    )
    assert(ds.exists(_.reasonCodes.contains("TRANSITIVE_CONTRADICTION")))
  }

  test(
    "positive control: the same ORCID on three works forms one cluster with the ORCID researcher id"
  ) {
    val ms = Vector(
      mention("conf/p/1", 1, Vector("Ann Lee", "Bo Chen"), Some(Orcid1)),
      mention("conf/p/2", 1, Vector("A. Lee", "Cy Dun"), Some(Orcid1)),
      mention("conf/p/3", 1, Vector("Ann M. Lee", "Di Eng"), Some(Orcid1))
    )
    val (_, summary) = runAll(ms)
    val merged = summary.clusters.clusters.filter(_.members.size > 1)
    assert(merged.size == 1 && merged.head.members.size == 3)
    assert(Right(merged.head.researcherId) == StableIds.orcidResearcherId(Orcid1))
  }

  // ---- ORCID conflicts ------------------------------------------------------------------------

  test("shared ORCID but incompatible surnames is a CONFLICT, never an accept") {
    val a = mention(
      "A",
      1,
      Vector("Ann Lee", "Bo Chen"),
      Some(Orcid1),
      source = SourceType.OpenAlex,
      dataset = "openalex"
    )
    val b = mention(
      "B",
      1,
      Vector("Bob Zhang", "Cy Dun"),
      Some(Orcid1),
      source = SourceType.OpenAlex,
      dataset = "openalex"
    )
    val e = ev(a, b)
    assert(
      e.outcome == MatchOutcome.Conflict && e.rulesFired == Vector("EXACT_ID_NAME_INCOMPATIBLE")
    )
    assert(e.confidence == 0.0)
  }

  test("shared ORCID with different DBLP homonym suffixes is a CONFLICT") {
    val a = mention("conf/c/1", 1, Vector("Wei Zhang 0001", "Ann Lee"), Some(Orcid2))
    val b = mention("conf/c/2", 1, Vector("Wei Zhang 0002", "Bob Kim"), Some(Orcid2))
    val e = ev(a, b)
    assert(
      e.outcome == MatchOutcome.Conflict && e.rulesFired == Vector("EXACT_ID_ORCID_LABEL_DISAGREES")
    )
  }

  test("different ORCIDs with an EQUAL DBLP label is a CONFLICT; without a label it is a REJECT") {
    val a = mention("conf/c/3", 1, Vector("Wei Zhang 0001", "Ann Lee"), Some(Orcid2))
    val b = mention("conf/c/4", 1, Vector("Wei Zhang 0001", "Bob Kim"), Some(Orcid3))
    assert(ev(a, b).outcome == MatchOutcome.Conflict)
    val c = mention(
      "C",
      1,
      Vector("Wei Zhang", "Ann Lee"),
      Some(Orcid2),
      source = SourceType.OpenAlex,
      dataset = "openalex"
    )
    val d = mention(
      "D",
      1,
      Vector("Wei Zhang", "Bob Kim"),
      Some(Orcid3),
      source = SourceType.OpenAlex,
      dataset = "openalex"
    )
    val e = ev(c, d)
    assert(e.outcome == MatchOutcome.Rejected && e.outcome != MatchOutcome.Accepted)
  }

  private def twoOrcids(key: String): MentionView = {
    val base = mention(key, 1, Vector("Ann Lee", "Bo Chen"), Some(Orcid1))
    base.copy(externalIds = Map(IdentifierScheme.Orcid -> Set(Orcid1, Orcid2)))
  }

  test(
    "a mention asserting two ORCIDs conflicts with every partner, including one that shares an ORCID"
  ) {
    val partners = Vector(
      mention("P1", 1, Vector("Ann Lee", "Bo Chen"), Some(Orcid1)),
      mention("P2", 1, Vector("Ann Lee", "Bo Chen"), Some(Orcid2)),
      mention("P3", 1, Vector("Ann Lee", "Bo Chen"), None),
      mention("P4", 1, Vector("Zed Qux", "Bo Chen"), None)
    )
    partners.foreach { p =>
      val e = ev(twoOrcids("conf/two/1"), p)
      assert(e.outcome == MatchOutcome.Conflict, s"${p.mentionId}: ${e.outcome} ${e.rulesFired}")
      assert(e.rulesFired == Vector("EXACT_ID_OWNER_MULTIPLE_VALUES"))
    }
  }

  test("a two-ORCID mention is never merged in a full run, and its partners stay separate") {
    val two = twoOrcids("conf/two/9")
    val ms = Vector(
      two,
      mention("conf/two/10", 1, Vector("Ann Lee", "Bo Chen"), Some(Orcid1)),
      mention("conf/two/11", 1, Vector("Ann Lee", "Bo Chen"), Some(Orcid2))
    )
    val (ds, summary) = runAll(ms)
    assert(
      !ds.exists(d => d.decision == MatchOutcome.Accepted && d.sourceRecordId == two.mentionId)
    )
    assert(
      summary.clusters.clusters.forall(c =>
        !c.members.exists(_.mentionId == two.mentionId) || c.members.size == 1
      )
    )
    assert(ds.exists(_.decision == MatchOutcome.Conflict))
  }

  test("shared ORCID but different OpenAlex author ids (cross-scheme disagreement) is a CONFLICT") {
    val a = mention(
      "A",
      1,
      Vector("Ann Lee", "Bo Chen"),
      Some(Orcid1),
      source = SourceType.OpenAlex,
      dataset = "openalex",
      sourceAuthorId = Some("A5023888391")
    )
    val b = mention(
      "B",
      1,
      Vector("Ann Lee", "Cy Dun"),
      Some(Orcid1),
      source = SourceType.OpenAlex,
      dataset = "openalex",
      sourceAuthorId = Some("A5023888392")
    )
    val e = ev(a, b)
    assert(
      e.outcome == MatchOutcome.Conflict && e.rulesFired == Vector(
        "EXACT_ID_CROSS_SCHEME_DISAGREEMENT"
      )
    )
  }

  test("an invalid (checksum-wrong) ORCID is not an identifier: it never forces an exact accept") {
    val bad = "0000-0002-1825-0098"
    assert(ExactIdentifiersCheck.invalid(bad))
    val a = mention(
      "A",
      1,
      Vector("Ann Lee", "Bo Chen"),
      Some(bad),
      source = SourceType.OpenAlex,
      dataset = "openalex"
    )
    val b = mention(
      "B",
      1,
      Vector("Ann Lee", "Cy Dun"),
      Some(bad),
      source = SourceType.OpenAlex,
      dataset = "openalex"
    )
    assert(a.ids(IdentifierScheme.Orcid).isEmpty && b.ids(IdentifierScheme.Orcid).isEmpty)
    val e = ev(a, b)
    assert(e.path != MatchPath.ExactId && e.outcome != MatchOutcome.Accepted)
  }

  private object ExactIdentifiersCheck {
    def invalid(o: String): Boolean =
      scholarchain.core.ids.ExactIdentifiers.normalize(IdentifierScheme.Orcid, o).isLeft
  }

  // ---- transitive contradiction --------------------------------------------------------------------

  private def chain: Vector[MentionView] = Vector(
    mention("conf/t/A", 1, Vector("Wei Zhang 0005", "Ann X"), Some(Orcid1)),
    mention("conf/t/B", 1, Vector("Wei Zhang 0005", "Bea Y"), None),
    mention("conf/t/C", 1, Vector("Wei Zhang 0005", "Cal Z"), Some(Orcid2))
  )

  test("A(orcid x) ~ B(no id) ~ C(orcid y): the chain is never merged; every link is a CONFLICT") {
    val (ds, summary) = runAll(chain)
    assert(
      !ds.exists(_.decision == MatchOutcome.Accepted),
      "a member of a contradicted chain was accepted"
    )
    assert(summary.clusters.clusters.forall(_.members.size == 1))
    assert(summary.clusters.contradicted.nonEmpty)
    assert(ds.count(_.decision == MatchOutcome.Conflict) >= 3, ds.map(_.decision).toString)
    assert(ds.exists(_.reasonCodes.contains("TRANSITIVE_CONTRADICTION")))
    assert(summary.counters.getOrElse("clusters_merged", 0L) == 0L)
  }

  test(
    "the chain verdict does not depend on the input order of the mentions (all 6 permutations)"
  ) {
    val encoded = chain.permutations.map { p =>
      val sink = new MemorySink
      ResolutionRun.run(p, Vector.empty, policy, cfg, Ctx, None, sink, prov)
      sink.decisions.result().map(d => Json.encode(d).toOption.get).sorted
    }.toVector
    assert(encoded.distinct.size == 1, "decisions depend on the order of the input")
  }

  test(
    "Clusterer alone: accepted A-B and B-C with different ORCIDs inside is contradicted, not merged"
  ) {
    val Vector(a, b, c) = chain.sortBy(_.mentionId)
    val r = Clusterer.cluster(
      Vector(a, b, c),
      Vector((a.mentionId, b.mentionId), (b.mentionId, c.mentionId)),
      Vector.empty,
      policy
    )
    assert(
      r.contradicted.size == 1 && r.contradicted.head.reasons.contains("DIFFERENT_ORCIDS_INSIDE")
    )
    assert(r.clusters.forall(_.members.size == 1) && r.clusters.size == 3)
  }

  test("Clusterer alone: a REJECTED/CONFLICT pair inside an accepted component blocks the merge") {
    val ms = Vector(
      mention("conf/q/1", 1, Vector("Ann Lee", "Bo Chen")),
      mention("conf/q/2", 1, Vector("Ann Lee", "Cy Dun")),
      mention("conf/q/3", 1, Vector("Ann Lee", "Di Eng"))
    ).sortBy(_.mentionId)
    val r = Clusterer.cluster(
      ms,
      Vector((ms(0).mentionId, ms(1).mentionId), (ms(1).mentionId, ms(2).mentionId)),
      Vector((ms(0).mentionId, ms(2).mentionId)),
      policy
    )
    assert(r.contradicted.head.reasons.contains("REJECTED_OR_CONFLICT_PAIR_INSIDE"))
    assert(r.clusters.forall(_.members.size == 1))
  }
}
