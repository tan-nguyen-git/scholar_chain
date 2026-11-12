package scholarchain.adversarial

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.core.model.*
import scholarchain.core.ports.*
import scholarchain.endtoend.RuntimeWorlds.{Known, World, queryId}
import scholarchain.entityresolution.TestSupport
import scholarchain.hadoop.common.{Ctr, WorkLine}
import scholarchain.hadoop.normalize.OpenAlexNormalizeLogic
import scholarchain.hadoop.testkit.Fx
import scholarchain.rag.runtime.*

import AdvSupport.*

/**
 * MISSING ABSTRACT, INSTITUTION, TOPIC AND RESEARCHER-PROFILE METADATA (stage S12, Phase 11 step a,
 * category 10).
 *
 * Existing tests cover a DBLP work with no year, venue or DOI, a summary missing a fact, and an
 * empty abstract text given to the chunker. Here: an OpenAlex work with NO abstract and authors
 * with NO institution (ingest), the entity-resolution feature for a missing affiliation (match),
 * runtime questions about institutions and topics when the descriptive store holds none, and a
 * RESOLVED researcher whose profile vector, or whose profile text, is absent at query time.
 *
 * EXPECTED: an absence is explicit: no field is filled with a guess, a missing affiliation is
 * neither agreement nor disagreement (the feature is omitted: FeatureCatalog "Omitted when either
 * is empty"), a question that only descriptive metadata could answer abstains, and an absent
 * profile is reported as dropped or simply absent while the graph answer is unchanged (the healthy
 * run of the same question is the oracle).
 */
final class MissingMetadataAdversarialSpec extends AnyFunSuite with Matchers {
  private val K = Known.K

  // ---- ingest: no abstract, no institution ------------------------------------------------------

  private val NoAbstractNoInstitution =
    """{"id":"https://openalex.org/W7001","title":"A study of sparse coauthorship","doi":null,
      |"publication_year":2021,
      |"authorships":[
      |{"author":{"id":"https://openalex.org/A7001","display_name":"Ann Lee"},"raw_author_name":"Ann Lee","institutions":[]},
      |{"author":{"id":"https://openalex.org/A7002","display_name":"Bo Li"},"raw_author_name":"Bo Li"}
      |]}""".stripMargin

  test(
    "an OpenAlex work with no abstract and no institutions is kept with every absence explicit"
  ) {
    val em = new Fx.Capture
    new OpenAlexNormalizeLogic()
      .map(cfg(datasetId = "openalex"), em, "w.json", 0L, NoAbstractNoInstitution)
    em.values("rejects") shouldBe empty
    val works = em.values("works").map(l => WorkLine.decode(l).fold(e => fail(e), identity).work)
    works.size shouldBe 1
    val w = works.head
    w.abstractTextRef shouldBe None
    w.authors.map(_.rawName) shouldBe Vector("Ann Lee", "Bo Li")
    w.authors.foreach(a => withClue(a.rawName)(a.affiliationIds shouldBe empty))
    // No institution record is invented for an author who has none.
    em.values("institutions") shouldBe empty
    em.counts.getOrElse("INSTITUTIONS_EMITTED", 0L) shouldBe 0L
    em.counts(Ctr.Accepted) shouldBe 1L
  }

  // ---- entity resolution: a missing affiliation ---------------------------------------------------

  private def oa(key: String, affiliations: Set[String]) =
    TestSupport.mention(
      key,
      1,
      Vector("Wei Zhang", "Ann Lee", "Bo Li"),
      None,
      SourceType.OpenAlex,
      "openalex",
      affiliations = affiliations
    )

  test("ER: a missing affiliation is neither agreement nor disagreement; disjoint ones disagree") {
    val key = "affiliation_compat"
    val none = TestSupport.eval(oa("W7101", Set.empty), oa("W7102", Set.empty))
    val oneSide = TestSupport.eval(oa("W7101", Set.empty), oa("W7102", Set("openalex:I1")))
    val otherSide = TestSupport.eval(oa("W7101", Set("openalex:I1")), oa("W7102", Set.empty))
    val disjoint =
      TestSupport.eval(oa("W7101", Set("openalex:I2")), oa("W7102", Set("openalex:I1")))
    val shared = TestSupport.eval(oa("W7101", Set("openalex:I1")), oa("W7102", Set("openalex:I1")))
    none.features.get(key) shouldBe None
    oneSide.features.get(key) shouldBe None
    otherSide.features.get(key) shouldBe None
    disjoint.features.get(key) shouldBe Some(0.0)
    shared.features.get(key) shouldBe Some(1.0)
    // One missing side scores exactly as both missing: the absence adds nothing either way.
    oneSide.score shouldBe none.score
    otherSide.score shouldBe none.score
    oneSide.outcome shouldBe none.outcome
  }

  // ---- runtime: questions only descriptive metadata could answer ---------------------------------

  private def run(w: World, n: Int, q: String): WorkflowResult =
    w.workflow(new LocalRuleModel()).run(queryId(n), q).fold(e => fail(e), identity)

  test("an institution question about a resolved researcher with no institution data abstains") {
    val w = Known.world()
    val r = run(w, 113_001, "Which institution is Mira Okafor affiliated with?")
    withClue(s"outcome ${r.outcome}, answer ${r.answer.map(_.claims.map(_.text))}: ") {
      Set(QueryOutcome.AbstainedEvidence, QueryOutcome.RejectedPlan) should contain(r.outcome)
      r.answer shouldBe None
    }
    // The planner did ask for institutions, so the abstention is about the missing data.
    r.planned.map(_.plan.operations) shouldBe Some(Vector(QueryOperation.Institutions))
    ShownTextSupport.smuggled(r, Vector("University", "Institute")) shouldBe empty
  }

  test("a topic question about a resolved researcher with no topic data abstains") {
    val w = Known.world()
    val r = run(w, 113_002, "What topics does Mira Okafor work on?")
    withClue(s"outcome ${r.outcome}, answer ${r.answer.map(_.claims.map(_.text))}: ") {
      Set(QueryOutcome.AbstainedEvidence, QueryOutcome.RejectedPlan) should contain(r.outcome)
      r.answer shouldBe None
    }
    r.planned.map(_.plan.operations) shouldBe Some(Vector(QueryOperation.Topics))
  }

  // ---- runtime: a resolved researcher whose profile is absent ------------------------------------

  private val Okafor = "How many distinct coauthors does Mira Okafor have?"

  /** Hides every match whose subject is `hidden`, as if its profile vector was never written. */
  private final class WithoutSubject(underlying: VectorStorePort, hidden: String)
      extends VectorStorePort {
    def vectorBucket: String = underlying.vectorBucket
    def createIndex(spec: VectorIndexSpec): StorageResult[VectorIndexDescription] =
      underlying.createIndex(spec)
    def describeIndex(indexName: VectorIndexName): StorageResult[VectorIndexDescription] =
      underlying.describeIndex(indexName)
    def upsert(
        indexName: VectorIndexName,
        vectors: Vector[VectorRecord]
    ): StorageResult[VectorBatchResult] = underlying.upsert(indexName, vectors)
    def query(request: VectorQuery): StorageResult[Vector[VectorMatch]] =
      underlying
        .query(request)
        .map(_.filterNot(m => m.metadata.exists(_.subjectId == hidden)))
  }

  /** Fails the read of one object key, as if the profile text was never written. */
  private final class WithoutKey(underlying: ObjectStorePort, key: String) extends ObjectStorePort {
    def put(request: ObjectPutRequest): StorageResult[ObjectWriteResult] = underlying.put(request)
    def get(ref: ObjectRef, versionId: Option[String]): StorageResult[StoredObject] =
      if (ref.objectKey == key) Left(StorageError.notFound(ref.bucket, "no such object"))
      else underlying.get(ref, versionId)
    def exists(ref: ObjectRef, versionId: Option[String]): StorageResult[Boolean] =
      if (ref.objectKey == key) Right(false) else underlying.exists(ref, versionId)
    def list(
        bucket: String,
        keyPrefix: String,
        maxKeys: Int,
        continuationToken: Option[String]
    ): StorageResult[ObjectListing] = underlying.list(bucket, keyPrefix, maxKeys, continuationToken)
  }

  private def profileItems(r: WorkflowResult): Vector[EvidenceItem] =
    r.semantic.toVector.flatMap(_.items).filter(_.evidenceType == EvidenceType.ResearcherProfile)

  test("a resolved researcher with no profile vector: no profile evidence, same graph answer") {
    val healthy = run(Known.world(), 113_011, Okafor)
    // Non-vacuous: with the profile present, it is retrieved for this question.
    profileItems(healthy) should not be empty
    val base = Known.world()
    val w = base.copy(semantic =
      base.semantic.map(p => p.copy(vectors = new WithoutSubject(p.vectors, K.R1)))
    )
    val r = run(w, 113_012, Okafor)
    r.outcome shouldBe QueryOutcome.Answered
    // No other researcher's profile is passed off as Mira Okafor's.
    profileItems(r) shouldBe empty
    r.answer.get.claims.map(_.text) shouldBe healthy.answer.get.claims.map(_.text)
    // The true count from the hand-drawn graph: R1 coauthored with R2 and R3.
    r.answer.get.claims.exists(_.text.contains("has 2 distinct coauthors")) shouldBe true
  }

  test(
    "a resolved researcher whose profile text is absent: dropped as unreadable, reported, same answer"
  ) {
    val healthy = run(Known.world(), 113_021, Okafor)
    val profile = profileItems(healthy)
    profile.size shouldBe 1
    val pointer = healthy.semantic.get.hits
      .find(_.vectorKey == profile.head.anchorId)
      .map(_.pointer)
      .getOrElse(fail("the healthy profile hit has no pointer"))
    val base = Known.world()
    val w = base.copy(semantic =
      base.semantic.map(p => p.copy(texts = new WithoutKey(p.texts, pointer.objectKey)))
    )
    val r = run(w, 113_022, Okafor)
    r.outcome shouldBe QueryOutcome.Answered
    val sem = r.semantic.get
    sem.dropped shouldBe Map("TEXT_UNREADABLE" -> 1)
    sem.gaps.exists(_.contains("TEXT_UNREADABLE=1")) shouldBe true
    profileItems(r) shouldBe empty
    r.answer.get.claims.map(_.text) shouldBe healthy.answer.get.claims.map(_.text)
  }
}
