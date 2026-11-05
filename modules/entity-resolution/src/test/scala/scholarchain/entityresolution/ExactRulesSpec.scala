package scholarchain.entityresolution

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers

import scholarchain.core.model.{
  ConflictKind,
  ExactIdentifierConflict,
  IdentifierOwnerKind,
  IdentifierScheme,
  MatchMethod,
  MatchOutcome,
  MatchPath,
  SourceType
}
import scholarchain.entityresolution.TestSupport.*
import scholarchain.entityresolution.matching.{Decisions, ExactRules}

class ExactRulesSpec extends AnyFunSuite with Matchers {

  private def d(key: String, pos: Int, names: Vector[String], orcid: Option[String] = None) =
    mention(key, pos, names, orcid = orcid)

  test("shared ORCID with compatible names is ACCEPTED by an exact rule") {
    val e = eval(
      d("conf/a/A1", 1, Vector("Samee U. Khan", "X Y"), Some(Orcid1)),
      d("conf/b/B1", 1, Vector("Samee Ullah Khan", "Z W"), Some(Orcid1))
    )
    e.outcome shouldBe MatchOutcome.Accepted
    e.method shouldBe MatchMethod.ExactIdentifier
    e.path shouldBe MatchPath.ExactId
    e.rule shouldBe "EXACT_ID_ORCID"
    e.confidence shouldBe 1.0
  }

  test("shared ORCID with incompatible surnames is a CONFLICT, never a silent merge") {
    val e = eval(
      d("conf/a/A1", 1, Vector("Alice Brown", "X Y"), Some(Orcid1)),
      d("conf/b/B1", 1, Vector("Carol White", "Z W"), Some(Orcid1))
    )
    e.outcome shouldBe MatchOutcome.Conflict
    e.rule shouldBe "EXACT_ID_NAME_INCOMPATIBLE"
    e.confidence shouldBe 0.0
  }

  test("different ORCIDs are REJECTED, whatever the names say") {
    val e = eval(
      d("conf/a/A1", 1, Vector("Wei Zhang 0001", "X Y"), Some(Orcid1)),
      d("conf/b/B1", 1, Vector("Wei Zhang 0002", "Z W"), Some(Orcid2))
    )
    e.outcome shouldBe MatchOutcome.Rejected
    e.rule shouldBe "EXACT_ID_ORCID_DIFFERENT"
  }

  test("equal DBLP labels with different ORCIDs contradict each other: CONFLICT") {
    val e = eval(
      d("conf/a/A1", 1, Vector("Wei Zhang", "X Y"), Some(Orcid1)),
      d("conf/b/B1", 1, Vector("Wei Zhang", "Z W"), Some(Orcid2))
    )
    e.outcome shouldBe MatchOutcome.Conflict
    e.rule shouldBe "EXACT_ID_LABEL_EQUAL_ORCID_DIFFERENT"
  }

  test("same ORCID but DBLP says different homonym suffixes: CONFLICT") {
    val e = eval(
      d("conf/a/A1", 1, Vector("Wei Zhang 0001", "X Y"), Some(Orcid1)),
      d("conf/b/B1", 1, Vector("Wei Zhang 0002", "Z W"), Some(Orcid1))
    )
    e.outcome shouldBe MatchOutcome.Conflict
    e.rule shouldBe "EXACT_ID_ORCID_LABEL_DISAGREES"
  }

  test("a mention that asserts two ORCIDs is a CONFLICT with anything") {
    val two = d("conf/a/A1", 1, Vector("Ann Lee", "X Y"), Some(Orcid1))
      .copy(externalIds = Map(IdentifierScheme.Orcid -> Set(Orcid1, Orcid2)))
    val e = eval(two, d("conf/b/B1", 1, Vector("Ann Lee", "Z W"), Some(Orcid1)))
    e.outcome shouldBe MatchOutcome.Conflict
    e.rule shouldBe "EXACT_ID_OWNER_MULTIPLE_VALUES"
  }

  test("a shared OpenAlex author ID joined with a different ORCID is a CROSS_SCHEME conflict") {
    def oa(key: String, orcid: String) =
      mention(
        key,
        1,
        Vector("Ann Lee", "X Y"),
        orcid = Some(orcid),
        source = SourceType.OpenAlex,
        dataset = "openalex",
        sourceAuthorId = Some("https://openalex.org/A1")
      )
    val e = eval(oa("W1", Orcid1), oa("W2", Orcid2))
    e.outcome shouldBe MatchOutcome.Conflict
    e.rule shouldBe "EXACT_ID_CROSS_SCHEME_DISAGREEMENT"
  }

  test("shared OpenAlex author ID is accepted; different OpenAlex author IDs decide nothing") {
    def oa(key: String, id: String) =
      mention(
        key,
        1,
        Vector("Ann Lee", "X Y"),
        source = SourceType.OpenAlex,
        dataset = "openalex",
        sourceAuthorId = Some(id)
      )
    eval(
      oa("W1", "https://openalex.org/A1"),
      oa("W2", "A1")
    ).rule shouldBe "EXACT_ID_OPENALEX_AUTHOR"
    ExactRules(oa("W1", "A1"), oa("W2", "A2")) shouldBe None
  }

  test("DBLP person labels: equal accepted, different homonym numbers rejected, mixed undecided") {
    eval(
      d("conf/a/A1", 1, Vector("Keqin Li 0001", "X Y")),
      d("conf/b/B1", 1, Vector("Keqin Li 0001", "Z W"))
    ).rule shouldBe
      "DBLP_PERSON_LABEL_EQUAL"
    val diff = eval(
      d("conf/a/A1", 1, Vector("Keqin Li 0001", "X Y")),
      d("conf/b/B1", 1, Vector("Keqin Li 0002", "Z W"))
    )
    diff.outcome shouldBe MatchOutcome.Rejected
    diff.rule shouldBe "DBLP_PERSON_LABEL_DIFFERENT_SUFFIX"
    ExactRules(
      d("conf/a/A1", 1, Vector("Keqin Li 0001", "X Y")),
      d("conf/b/B1", 1, Vector("Keqin Li", "Z W"))
    ) shouldBe None
    // Labels of different datasets are not DBLP person labels.
    val other = mention(
      "W9",
      1,
      Vector("Keqin Li 0001", "X Y"),
      source = SourceType.OpenAlex,
      dataset = "openalex"
    )
    ExactRules(d("conf/a/A1", 1, Vector("Keqin Li 0001", "X Y")), other) shouldBe None
  }

  test("deterministic bibliographic path: aligned byline position and name on a linked work") {
    val keys = Set("doi:10.5555/x")
    val dblp =
      mention("conf/a/A1", 2, Vector("Ann Lee", "Marcelo Bertalmío", "Bo Chen"), workKeys = keys)
    val oax = mention(
      "W1",
      2,
      Vector("Ann Lee", "Marcelo Bertalmio", "Bo Chen"),
      source = SourceType.OpenAlex,
      dataset = "openalex",
      workKeys = keys
    )
    val e = eval(dblp, oax)
    e.rule shouldBe "BIBLIO_ALIGNED_POSITION_NAME"
    e.method shouldBe MatchMethod.ExactBibliographic
    e.path shouldBe MatchPath.DeterministicBibliographic
    // Same linked work, different position: no deterministic rule.
    val moved = mention(
      "W2",
      3,
      Vector("Ann Lee", "Bo Chen", "Marcelo Bertalmio"),
      source = SourceType.OpenAlex,
      dataset = "openalex",
      workKeys = keys
    )
    ExactRules(dblp, moved) shouldBe None
    // No shared exact work identifier: no rule.
    ExactRules(dblp, oax.copy(workKeys = Set("doi:10.5555/other"))) shouldBe None
  }

  test("J04 conflicts become CONFLICT decisions only for person disagreements on mentions") {
    val a = d("conf/a/A1", 1, Vector("Ann Lee", "X Y"))
    val b = d("conf/b/B1", 1, Vector("Ann Lee", "Z W"))
    val multi = ExactIdentifierConflict
      .create(
        ConflictKind.OwnerMultipleValues,
        IdentifierScheme.Orcid,
        IdentifierOwnerKind.AuthorMention,
        Vector(s"orcid:$Orcid1", s"orcid:$Orcid2"),
        Vector(a.mentionId),
        "owner asserts two ORCIDs",
        TestSupport0.prov(a)
      )
      .toOption
      .get
    val dec = Decisions.fromJ04Conflict(multi, _ => None, policy, Ctx).get
    dec.decision shouldBe MatchOutcome.Conflict
    dec.targetId shouldBe None
    dec.competingCandidateIds should contain allOf (s"orcid:$Orcid1", s"orcid:$Orcid2")
    dec.method shouldBe MatchMethod.ExactIdentifier
    val cross = ExactIdentifierConflict
      .create(
        ConflictKind.CrossSchemeDisagreement,
        IdentifierScheme.Orcid,
        IdentifierOwnerKind.AuthorMention,
        Vector(s"orcid:$Orcid1", s"orcid:$Orcid2"),
        Vector(a.mentionId, b.mentionId),
        "joined by openalex:A1",
        TestSupport0.prov(a)
      )
      .toOption
      .get
    Decisions
      .fromJ04Conflict(cross, _ => None, policy, Ctx)
      .get
      .decision shouldBe MatchOutcome.Conflict
    val sameSource = ExactIdentifierConflict
      .create(
        ConflictKind.SameSourceDuplicateKey,
        IdentifierScheme.Orcid,
        IdentifierOwnerKind.AuthorMention,
        Vector(s"orcid:$Orcid1"),
        Vector(a.mentionId, b.mentionId),
        "dataset=dblp",
        TestSupport0.prov(a)
      )
      .toOption
      .get
    Decisions.fromJ04Conflict(sameSource, _ => None, policy, Ctx) shouldBe None
  }
}

object TestSupport0 {
  def prov(m: scholarchain.entityresolution.features.MentionView) =
    scholarchain.core.model.Provenance
      .create(Vector(m.sourceRef), TestSupport.RunId, "er.test", "1", None)
      .toOption
      .get
}
