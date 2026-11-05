package scholarchain.core

import scholarchain.core.ids.StableIds
import scholarchain.core.model.*
import scholarchain.core.validation.Validated

/**
 * Deterministic test fixtures. All identities and works are FICTIONAL: 0000-0002-1825-0097 is
 * ORCID's published test identity (Josiah Carberry), DBLP keys under `conf/example` and
 * `journals/example` do not exist, and 10.5555 is Crossref's test DOI prefix. The ROR-shaped ID is
 * synthetic.
 */
object Fixtures {
  def ok[A](v: Validated[A]): A =
    v.fold(e => throw new AssertionError(s"fixture is invalid: ${e.message}"), identity)

  val RunId = "run-1b4e28ba-2fa1-4d3b-a3f5-ef19b5a7633b"
  val QueryId = "qry-6f1c2d3e-4a5b-4c6d-8e7f-9a0b1c2d3e4f"
  val ResearcherA = "orcid:0000-0002-1825-0097"

  /**
   * `StableIds.scholarChainResearcherId("er-v1", "fixture:ada-example")`; pinned in StableIdsSpec.
   */
  val ResearcherB: String =
    StableIds.unsafe(StableIds.scholarChainResearcherId("er-v1", "fixture:ada-example"))
  val Work1 = "dblp:conf/example/CarberryE24"
  val Work2 = "dblp:journals/example/CarberryE25"
  val DblpVersion = "dblp-2026-10-01"
  val ChunkText = "We study bounded collaboration graphs over a fixed publication window."

  val dblpSource = SourceRef(SourceType.Dblp, "dblp", "2026-10-01", "conf/example/CarberryE24")
  val dblpSource2 =
    SourceRef(SourceType.Dblp, "dblp", "2026-10-01", "journals/example/CarberryE25")
  val querySource = SourceRef(SourceType.ScholarChainQuery, "scholarchain-api", "v1", QueryId)

  val prov: Provenance = ok(
    Provenance.create(
      Vector(dblpSource),
      RunId,
      "hadoop.normalize-dblp",
      "1.0.0",
      Some("git-0123abc")
    )
  )
  val graphProv: Provenance =
    ok(
      Provenance.create(
        Vector(dblpSource, dblpSource2),
        RunId,
        "spark.build-graph",
        "1.0.0",
        Some("git-0123abc")
      )
    )
  val queryProv: Provenance =
    ok(Provenance.create(Vector(querySource), RunId, "rag.plan-query", "1.0.0", None))
  val answerProv: Provenance =
    ok(
      Provenance.create(Vector(dblpSource, querySource), RunId, "rag.verify-claims", "1.0.0", None)
    )

  val mention1: AuthorMention = ok(
    AuthorMention.create(
      Work1,
      1,
      "Josiah Carberry",
      "josiah carberry",
      Some("0000-0002-1825-0097"),
      Some("homepages/c/JosiahCarberry"),
      Vector("ror:0abcdef12"),
      prov
    )
  )
  val mention2: AuthorMention = ok(
    AuthorMention.create(Work1, 2, "Ada Example", "ada example", None, None, Vector.empty, prov)
  )

  val work: WorkRecord = WorkRecord(
    WorkRecord.family.current,
    Work1,
    SourceType.Dblp,
    "conf/example/CarberryE24",
    "Bounded Collaboration Graphs",
    "bounded collaboration graphs",
    Some(2024),
    Some("dblpvenue:conf/example"),
    Some("10.5555/example.2024.1"),
    None,
    Vector(mention1, mention2),
    None,
    prov
  )

  val researcher: CanonicalResearcher = CanonicalResearcher(
    CanonicalResearcher.family.current,
    ResearcherA,
    "Josiah Carberry",
    Vector("Josiah Carberry", "J. Carberry"),
    Some("0000-0002-1825-0097"),
    Map("dblp" -> "homepages/c/JosiahCarberry"),
    "er-v1",
    0.98,
    2L,
    prov
  )

  val decision: MatchDecision = ok(
    MatchDecision.create(
      LinkKind.MentionToResearcher,
      mention1.mentionId,
      Some(ResearcherA),
      Vector.empty,
      MatchMethod.ExactIdentifier,
      Map("nameSimilarity" -> 0.97, "orcidMatch" -> 1.0),
      Vector("orcid-exact"),
      None,
      None,
      0.99,
      MatchOutcome.Accepted,
      Vector("ORCID_EXACT"),
      "2026-11-04T12:00:00Z",
      RunId,
      "er-v1",
      prov
    )
  )

  val authorship: AuthorshipRecord = AuthorshipRecord(
    AuthorshipRecord.family.current,
    Work1,
    mention1.mentionId,
    ResearcherA,
    1,
    Some(2024),
    Vector("ror:0abcdef12"),
    decision.decisionId,
    0.99,
    "er-v1",
    prov
  )

  val team: PublicationTeam = PublicationTeam(
    PublicationTeam.family.current,
    Work1,
    2024,
    Vector(ResearcherA, ResearcherB),
    2,
    2,
    "er-v1",
    graphProv
  )

  /** Built from swapped input (B, A); the stored pair is canonical (A, B). */
  val pairCandidate: CoauthorPairCandidate =
    ok(
      CoauthorPairCandidate.create(
        ResearcherB,
        ResearcherA,
        2,
        1,
        Work1,
        2024,
        2,
        "er-v1",
        graphProv
      )
    )

  val edge: CoauthorEdge = ok(
    CoauthorEdge.create(
      ResearcherB,
      ResearcherA,
      2024,
      2025,
      "graph-v1",
      2L,
      2024,
      2025,
      Vector(Work2, Work1),
      None,
      graphProv
    )
  )

  val metrics: ResearcherMetrics = ResearcherMetrics(
    ResearcherMetrics.family.current,
    ResearcherA,
    2024,
    2025,
    "graph-v1",
    publicationCount = 2L,
    distinctCoauthorCount = 1L,
    totalCoauthorOccurrences = 2L,
    averageCoauthorsPerPaper = 1.0,
    maximumCoauthorsOnOnePaper = 1L,
    maximumTeamWorkIds = Vector(Work1, Work2),
    weightedDegree = 2.0,
    componentId = "cc-1",
    communityId = Some("community-1"),
    bridge = Some(BridgeScore("approxBetweenness", "bridge-v1", 0.25)),
    coreness = Some(1),
    provenance = graphProv
  )

  val venue: Venue = Venue(
    Venue.family.current,
    "dblpvenue:conf/example",
    "Example Conference",
    Some(VenueType.Conference),
    Vector("0317-8471"),
    Map.empty,
    prov
  )

  val institution: Institution = Institution(
    Institution.family.current,
    "ror:0abcdef12",
    "Example University",
    Some("US"),
    Some("0abcdef12"),
    Map.empty,
    prov
  )

  val topic: Topic = Topic(
    Topic.family.current,
    "topic:distributed-systems",
    "Distributed systems",
    "scholarchain-topics",
    "v1",
    None,
    prov
  )

  val node: GraphNode = GraphNode(
    GraphNode.family.current,
    ResearcherA,
    NodeType.Researcher,
    "Josiah Carberry",
    Map("orcid" -> "0000-0002-1825-0097"),
    graphProv
  )

  val graphEdge: GraphEdge = ok(GraphEdge.fromCoauthorEdge(edge, graphProv))

  val chunkHash: String = StableIds.textHash(ChunkText)
  val chunkId: String =
    StableIds.unsafe(StableIds.chunkId(Work1, DblpVersion, "abstract", Some(0), chunkHash))

  val textEvidence: EvidenceItem = ok(
    EvidenceItem.create(
      EvidenceType.TextChunk,
      chunkId,
      DblpVersion,
      Some(0),
      chunkHash,
      Vector(Work1),
      None,
      Some(ChunkText),
      None,
      0.84,
      prov
    )
  )

  val path: Vector[String] = Vector(ResearcherA, Work1, ResearcherB)
  val pathEvidence: EvidenceItem = ok(
    EvidenceItem.create(
      EvidenceType.GraphPath,
      ResearcherA,
      "graph-v1",
      None,
      StableIds.pathHash(path),
      Vector(Work1),
      Some(path),
      None,
      None,
      0.5,
      graphProv
    )
  )

  val bundle: EvidenceBundle =
    ok(EvidenceBundle.create(QueryId, "fusion-v1", Vector(textEvidence, pathEvidence), answerProv))

  val plan: QueryPlan = QueryPlan(
    QueryPlan.family.current,
    QueryId,
    "Who has collaborated with Josiah Carberry since 2024?",
    Vector(QueryOperation.DirectCollaboration, QueryOperation.CoauthorBreadth),
    QueryConstraints(
      Some(2024),
      Some(2025),
      Vector("distributed systems"),
      Vector.empty,
      Vector.empty,
      Vector(ResearcherA)
    ),
    Some(CollaborationMetric.DistinctCoauthorCount),
    100,
    30,
    6,
    "planner-v1",
    queryProv
  )

  val claim0: AnswerClaim = ok(
    AnswerClaim.create(
      QueryId,
      0,
      "Josiah Carberry has 1 distinct coauthor in the 2024 to 2025 window.",
      Vector(textEvidence.evidenceId, pathEvidence.evidenceId),
      VerificationStatus.Verified,
      Some(0.95),
      None,
      answerProv
    )
  )
  val claim1: AnswerClaim = ok(
    AnswerClaim.create(
      QueryId,
      1,
      "The collaboration continued into 2025.",
      Vector(pathEvidence.evidenceId),
      VerificationStatus.PartiallySupported,
      Some(0.6),
      Some("The 2025 work is supported only by the graph path, not by text evidence."),
      answerProv
    )
  )

  val answer: AnswerResponse = AnswerResponse(
    AnswerResponse.family.current,
    QueryId,
    "Josiah Carberry collaborated with one researcher in 2024 and 2025.",
    Vector(claim0, claim1),
    bundle.bundleId,
    Vector(textEvidence.evidenceId, pathEvidence.evidenceId),
    Some("Counts depend on identity policy er-v1 and the DBLP 2026-10-01 snapshot."),
    Map("synthesis" -> "test-model-version"),
    Map("synthesis" -> "synthesis-prompt-v1"),
    answerProv
  )

  val manifest: RunManifest = ok(
    RunManifest.create(
      RunId,
      "git-0123abc",
      StableIds.textHash("cfg"),
      Vector(
        SnapshotRef(SourceType.OpenAlex, "openalex", "2026-09-30"),
        SnapshotRef(SourceType.Dblp, "dblp", "2026-10-01")
      ),
      Vector("spark.build-graph", "hadoop.normalize-dblp"),
      Vector.empty
    )
  )

  val snapshot: SnapshotRef = SnapshotRef(SourceType.Dblp, "dblp", "2026-10-01")
  val ingestRaw = "<article key=\"journals/example/Broken25\"><title>Oops"

  val rejected: RejectedRecord = ok(
    RejectedRecord.fromRaw(
      RejectReason.MalformedRecord,
      "unclosed <title> element",
      snapshot,
      "dblp.xml.gz",
      Some(1048576L),
      Some("journals/example/Broken25"),
      ingestRaw,
      keepExcerpt = true,
      prov
    )
  )

  val OpenAlexW = "W2741809807"
  val indexEntry: ExactIdentifierIndexEntry = ok(
    ExactIdentifierIndexEntry.create(
      IdentifierScheme.Doi,
      "https://doi.org/10.5555/Example.2024.1",
      Work1,
      prov
    )
  )

  val exactMatch: ExactIdentifierMatch = ok(
    ExactIdentifierMatch.create(
      IdentifierScheme.Doi,
      "10.5555/example.2024.1",
      IdentifierOwnerKind.Work,
      Vector("openalex:W2741809807", Work1),
      graphProv
    )
  )

  val exactConflict: ExactIdentifierConflict = ok(
    ExactIdentifierConflict.create(
      ConflictKind.OwnerMultipleValues,
      IdentifierScheme.Doi,
      IdentifierOwnerKind.Work,
      Vector("doi:10.5555/example.2024.2", "doi:10.5555/example.2024.1"),
      Vector(Work1),
      "work carries two DOIs",
      prov
    )
  )

  val exportManifest: ExportManifest = ExportManifest(
    ExportManifest.familyOf.current,
    ExportFamily.PairCandidate,
    snapshot,
    ExportCompression.Gzip,
    Vector(3L, 0L, 5L),
    8L,
    prov
  )

  // ---- Entity resolution (Phase 5) ---------------------------------------------------------------

  val erProv: Provenance =
    ok(
      Provenance.create(
        Vector(dblpSource, dblpSource2),
        RunId,
        "hadoop.candidate-join",
        "1.0.0",
        Some("git-0123abc")
      )
    )

  val (cmSource: String, cmTarget: String) = {
    val a = mention1.mentionId
    val b = mention2.mentionId
    if (scholarchain.core.json.Utf8Order.compare(a, b) < 0) (a, b) else (b, a)
  }

  val blockingKeys: Vector[BlockingKey] = Vector(
    BlockingKey(BlockingKeyKind.SurnameInitial, "carberry|j", true, 12L),
    BlockingKey(BlockingKeyKind.SurnameCoauthor, "carberry|example", false, 3L)
  )

  val candidate: MatchCandidate = ok(
    MatchCandidate.create(
      LinkKind.MentionToResearcher,
      cmSource,
      cmTarget,
      blockingKeys.reverse,
      Map("shared_coauthor_count" -> 1.0, "year_distance" -> 1.0),
      erProv
    )
  )

  val oversize: OversizeBlock = ok(
    OversizeBlock.create(
      LinkKind.MentionToResearcher,
      BlockingKeyKind.SurnameInitial,
      "wang|y",
      true,
      5000L,
      500L,
      OversizePolicy.FallbackKeys,
      BlockDisposition.OversizeReblocked,
      Vector(BlockingKeyKind.SurnameCoauthor),
      Vector(cmSource, cmTarget),
      "er-v1",
      erProv
    )
  )

  val policy: MatchPolicy = MatchPolicy(
    MatchPolicy.family.current,
    "er-v1",
    LinkKind.MentionToResearcher,
    Map("coauthor_overlap" -> 0.25, "name_similarity" -> 0.5, "venue_compatibility" -> 0.25),
    0.9,
    0.3,
    AdjudicationBand(true, 0.5, 0.8, 200L),
    500L,
    OversizePolicy.FallbackKeys,
    Vector(BlockingKeyKind.SurnameInitial),
    Vector(BlockingKeyKind.SurnameCoauthor),
    Some(SplitTag.Tuning),
    erProv
  )

  val reviewItem: ReviewItem = ok(
    ReviewItem.create(
      candidate,
      dblpSource,
      dblpSource2,
      MatchPath.Probabilistic,
      SplitTag.Evaluation,
      "er-v1",
      erProv
    )
  )

  val goldProv: Provenance =
    ok(
      Provenance.create(
        Vector(dblpSource, dblpSource2),
        RunId,
        "human.gold-label",
        "1.0.0",
        None
      )
    )

  val goldLabel: GoldLabel = GoldLabel(
    GoldLabel.family.current,
    reviewItem.itemId,
    GoldVerdict.Same,
    LabellerRole.Annotator,
    "2026-11-05T10:00:00Z",
    "Same ORCID on both source pages.",
    goldProv
  )

  val adjudicationRequest: AdjudicationRequest = ok(
    AdjudicationRequest.create(
      LinkKind.MentionToResearcher,
      cmSource,
      Vector(
        AdjudicationCandidate(
          candidate.candidateId,
          cmTarget,
          Map("name_similarity" -> 0.8, "year_distance" -> 1.0),
          Map("source_name" -> "J. Carberry", "target_name" -> "Josiah Carberry")
        )
      ),
      "adjudicate-v1",
      "stub-model-1",
      "er-v1",
      erProv
    )
  )

  val modelOutput: AdjudicationModelOutput = AdjudicationModelOutput(
    AdjudicationModelOutput.family.current,
    Vector(
      CandidateVerdict(
        candidate.candidateId,
        AdjudicationVerdict.Abstain,
        0.4,
        Vector("INSUFFICIENT_EVIDENCE")
      )
    )
  )

  val adjudicationResponse: AdjudicationResponse =
    ok(AdjudicationResponse.create(adjudicationRequest, modelOutput, erProv))
}
