package scholarchain.core.model

import scholarchain.core.json.{Codecs, WireEnum}
import upickle.default.ReadWriter

/**
 * Record schema families. Each wire record carries `schemaVersion`. A reader accepts only the
 * versions in `supported`; a writer always writes `current`. Raising `current` is additive only
 * when the old version stays in `supported`.
 */
enum SchemaFamily(val wire: String, val current: Int, val supported: Set[Int]) {
  case ProvenanceV extends SchemaFamily("Provenance", 1, Set(1))
  case WorkRecordV extends SchemaFamily("WorkRecord", 1, Set(1))
  case AuthorMentionV extends SchemaFamily("AuthorMention", 1, Set(1))
  case CanonicalResearcherV extends SchemaFamily("CanonicalResearcher", 1, Set(1))
  case AuthorshipRecordV extends SchemaFamily("AuthorshipRecord", 1, Set(1))
  case PublicationTeamV extends SchemaFamily("PublicationTeam", 1, Set(1))
  case CoauthorPairCandidateV extends SchemaFamily("CoauthorPairCandidate", 1, Set(1))
  case CoauthorEdgeV extends SchemaFamily("CoauthorEdge", 1, Set(1))
  case ResearcherMetricsV extends SchemaFamily("ResearcherMetrics", 1, Set(1))
  case VenueV extends SchemaFamily("Venue", 1, Set(1))
  case InstitutionV extends SchemaFamily("Institution", 1, Set(1))
  case TopicV extends SchemaFamily("Topic", 1, Set(1))
  case MatchDecisionV extends SchemaFamily("MatchDecision", 1, Set(1))
  case GraphNodeV extends SchemaFamily("GraphNode", 1, Set(1))
  case GraphEdgeV extends SchemaFamily("GraphEdge", 1, Set(1))
  case EvidenceItemV extends SchemaFamily("EvidenceItem", 1, Set(1))
  case EvidenceBundleV extends SchemaFamily("EvidenceBundle", 1, Set(1))
  case QueryPlanV extends SchemaFamily("QueryPlan", 1, Set(1))
  case AnswerClaimV extends SchemaFamily("AnswerClaim", 1, Set(1))
  case AnswerResponseV extends SchemaFamily("AnswerResponse", 1, Set(1))
  case RunManifestV extends SchemaFamily("RunManifest", 1, Set(1))
  case RejectedRecordV extends SchemaFamily("RejectedRecord", 1, Set(1))
  case ExactIdentifierIndexEntryV extends SchemaFamily("ExactIdentifierIndexEntry", 1, Set(1))
  case ExactIdentifierMatchV extends SchemaFamily("ExactIdentifierMatch", 1, Set(1))
  case ExactIdentifierConflictV extends SchemaFamily("ExactIdentifierConflict", 1, Set(1))
  case ExportManifestV extends SchemaFamily("ExportManifest", 1, Set(1))
  case MatchCandidateV extends SchemaFamily("MatchCandidate", 1, Set(1))
  case OversizeBlockV extends SchemaFamily("OversizeBlock", 1, Set(1))
  case MatchPolicyV extends SchemaFamily("MatchPolicy", 1, Set(1))
  case ReviewItemV extends SchemaFamily("ReviewItem", 1, Set(1))
  case GoldLabelV extends SchemaFamily("GoldLabel", 1, Set(1))
  case AdjudicationRequestV extends SchemaFamily("AdjudicationRequest", 1, Set(1))
  case AdjudicationModelOutputV extends SchemaFamily("AdjudicationModelOutput", 1, Set(1))
  case AdjudicationResponseV extends SchemaFamily("AdjudicationResponse", 1, Set(1))
  case ClusterAssignmentV extends SchemaFamily("ClusterAssignment", 1, Set(1))
  case ConnectedComponentV extends SchemaFamily("ConnectedComponent", 1, Set(1))
  case ComponentSummaryV extends SchemaFamily("ComponentSummary", 1, Set(1))
  case CommunityMembershipV extends SchemaFamily("CommunityMembership", 1, Set(1))
  case CommunitySummaryV extends SchemaFamily("CommunitySummary", 1, Set(1))
  case CrossCommunityEdgeV extends SchemaFamily("CrossCommunityEdge", 1, Set(1))
  case PathEvidenceV extends SchemaFamily("PathEvidence", 1, Set(1))
  case PathLengthEstimateV extends SchemaFamily("PathLengthEstimate", 1, Set(1))
  case KCoreSummaryV extends SchemaFamily("KCoreSummary", 1, Set(1))
  case BridgeMeasureV extends SchemaFamily("BridgeMeasure", 1, Set(1))
  case SemanticSummaryV extends SchemaFamily("SemanticSummary", 1, Set(1))
  case SparkRunManifestV extends SchemaFamily("SparkRunManifest", 1, Set(1))
  case NeptuneLoadManifestV extends SchemaFamily("NeptuneLoadManifest", 1, Set(1))
  case DynamoDbLoadManifestV extends SchemaFamily("DynamoDbLoadManifest", 1, Set(1))
  case S3VectorsLoadManifestV extends SchemaFamily("S3VectorsLoadManifest", 1, Set(1))
  case S3LoadManifestV extends SchemaFamily("S3LoadManifest", 1, Set(1))
  case WindowDeltaV extends SchemaFamily("WindowDelta", 1, Set(1))
  case WindowPairSummaryV extends SchemaFamily("WindowPairSummary", 1, Set(1))
  case RunLedgerV extends SchemaFamily("RunLedger", 1, Set(1))
  case EntityLinkCacheV extends SchemaFamily("EntityLinkCache", 1, Set(1))
  case QuerySessionV extends SchemaFamily("QuerySession", 1, Set(1))
  case ArtifactRegistryV extends SchemaFamily("ArtifactRegistry", 1, Set(1))
  case VectorRecordV extends SchemaFamily("VectorRecord", 1, Set(1))
  case VectorIndexSpecV extends SchemaFamily("VectorIndexSpec", 1, Set(1))
  case LoadReportV extends SchemaFamily("LoadReport", 1, Set(1))
  case EmbeddingModelVersionV extends SchemaFamily("EmbeddingModelVersion", 1, Set(1))
  case EmbeddingWorkItemV extends SchemaFamily("EmbeddingWorkItem", 1, Set(1))
  case EmbeddingResultV extends SchemaFamily("EmbeddingResult", 1, Set(1))
  case EmbeddingDeadLetterV extends SchemaFamily("EmbeddingDeadLetter", 1, Set(1))
  case EmbeddingBatchManifestV extends SchemaFamily("EmbeddingBatchManifest", 1, Set(1))
  case EmbeddingBatchOutcomeV extends SchemaFamily("EmbeddingBatchOutcome", 1, Set(1))
  case SemanticContextV extends SchemaFamily("SemanticContext", 1, Set(1))
  case PromptVersionRecordV extends SchemaFamily("PromptVersionRecord", 1, Set(1))
  case ResearcherResolutionV extends SchemaFamily("ResearcherResolution", 1, Set(1))

  /**
   * Version 2 (Phase 10, L3/N1): every result carries the action the answer actually applied, a
   * hash of the text actually shown and the answer ordinal it was shown at. BREAKING: the new
   * fields are required, so a version 1 report cannot be read. No version 1 report was ever
   * persisted (the report is in-memory only; the audit holds its counts), so nothing stored becomes
   * unreadable.
   */
  case VerificationReportV extends SchemaFamily("VerificationReport", 2, Set(2))

  /**
   * Version 2 (Phase 10, L3/N1/N2): the audit persists one compact [[ClaimAuditEntry]] per drafted
   * claim (status, shown action, model-text hash, shown-text hash, answer ordinal). BREAKING: the
   * `claims` field is required, so a version 1 audit cannot be read. Version 1 audits exist only in
   * local test runs; no deployed store holds one.
   */
  case QueryAuditV extends SchemaFamily("QueryAudit", 2, Set(2))
  case QueryJobV extends SchemaFamily("QueryJob", 1, Set(1))
  case IdempotencyRecordV extends SchemaFamily("IdempotencyRecord", 1, Set(1))
  case EvidenceIndexV extends SchemaFamily("EvidenceIndex", 1, Set(1))
}

/** Origin of a source record. Wire name equals the case's `wire` value. */
enum SourceType(val wire: String, val description: String) extends WireEnum {
  case Dblp extends SourceType("DBLP", "DBLP computer science bibliography (backbone dataset)")
  case OpenAlex extends SourceType("OPENALEX", "OpenAlex works, authors, institutions, topics")
  case Orcid extends SourceType("ORCID", "ORCID public researcher records")
  case Crossref extends SourceType("CROSSREF", "Crossref DOI metadata")
  case SemanticScholar extends SourceType("SEMANTIC_SCHOLAR", "Semantic Scholar datasets")
  case Arxiv extends SourceType("ARXIV", "arXiv bulk metadata")
  case S2orc extends SourceType("S2ORC", "S2ORC full-text corpus")
  case OpenCitations extends SourceType("OPENCITATIONS", "OpenCitations citation data")
  case PapersWithCode extends SourceType("PAPERS_WITH_CODE", "Papers with Code historical data")

  /**
   * A request received by the ScholarChain query API. Used only in the provenance of runtime
   * records (QueryPlan, AnswerClaim, AnswerResponse): datasetId is the API name, datasetVersion the
   * API version, recordId the queryId.
   */
  case ScholarChainQuery
      extends SourceType("SCHOLARCHAIN_QUERY", "A query received by the ScholarChain API")
}

/** Outcome of one entity-linkage decision (spec, Entity linkage policy). */
enum MatchOutcome(val wire: String, val description: String) extends WireEnum {
  case Accepted extends MatchOutcome("ACCEPTED", "Source and target are the same entity")
  case Rejected extends MatchOutcome("REJECTED", "Source and target are different entities")

  /** Abstention: the evidence does not support a decision either way. */
  case Unresolved extends MatchOutcome("UNRESOLVED", "Abstained; evidence insufficient")
  case Conflict extends MatchOutcome("CONFLICT", "Evidence sources contradict each other")
}

/** Rung of the linkage evidence hierarchy that produced a MatchDecision. */
enum MatchMethod(val wire: String, val description: String) extends WireEnum {
  case ExactIdentifier extends MatchMethod("EXACT_IDENTIFIER", "DOI, arXiv, ORCID, OpenAlex, S2 ID")
  case ExactBibliographic
      extends MatchMethod("EXACT_BIBLIOGRAPHIC", "Normalized title, year, author sequence")
  case Probabilistic extends MatchMethod("PROBABILISTIC", "Blocked probabilistic matching")
  case LlmAdjudication extends MatchMethod("LLM_ADJUDICATION", "Bounded LLM adjudication")
  case HumanReview extends MatchMethod("HUMAN_REVIEW", "Human review")
}

/** What a MatchDecision links. Determines the accepted shapes of source and target IDs. */
enum LinkKind(val wire: String, val description: String) extends WireEnum {
  case MentionToResearcher
      extends LinkKind("MENTION_TO_RESEARCHER", "Author mention to canonical researcher")
  case WorkToWork extends LinkKind("WORK_TO_WORK", "Work record to work record across sources")
  case VenueToVenue extends LinkKind("VENUE_TO_VENUE", "Venue to venue across sources")
  case InstitutionToInstitution
      extends LinkKind("INSTITUTION_TO_INSTITUTION", "Institution to institution across sources")
}

/** Kind of evidence an EvidenceItem carries. */
enum EvidenceType(val wire: String, val description: String) extends WireEnum {
  case TextChunk extends EvidenceType("TEXT_CHUNK", "A bounded excerpt of source text")
  case ResearcherProfile extends EvidenceType("RESEARCHER_PROFILE", "A researcher profile document")
  case WorkMetadata extends EvidenceType("WORK_METADATA", "Bibliographic metadata of one work")
  case CoauthorEdge extends EvidenceType("COAUTHOR_EDGE", "One consolidated coauthorship edge")
  case GraphPath extends EvidenceType("GRAPH_PATH", "A path of graph node IDs")
  case Metric extends EvidenceType("METRIC", "A Spark-computed researcher metric record")
  case CommunitySummary
      extends EvidenceType("COMMUNITY_SUMMARY", "A community or component summary")
  case MatchDecision extends EvidenceType("MATCH_DECISION", "An entity-linkage decision")
}

/**
 * Collaboration measures. Every case carries its exact definition. All measures are computed over
 * the works whose publication year lies in the closed window [windowStartYear, windowEndYear], and
 * over canonical researcher IDs after entity resolution (never over raw name strings).
 */
enum CollaborationMetric(val wire: String, val definition: String) extends WireEnum {
  case PublicationCount
      extends CollaborationMetric(
        "PUBLICATION_COUNT",
        "Number of distinct works in the window on which the researcher is an author."
      )
  case DistinctCoauthorCount
      extends CollaborationMetric(
        "DISTINCT_COAUTHOR_COUNT",
        "Number of distinct other researchers who share at least one work in the window with the " +
          "researcher. Equals the researcher's degree in the window's COAUTHORED_WITH graph when " +
          "graph construction excludes no work."
      )
  case TotalCoauthorOccurrences
      extends CollaborationMetric(
        "TOTAL_COAUTHOR_OCCURRENCES",
        "Sum over the researcher's works in the window of (teamSize - 1). A coauthor on k shared " +
          "works is counted k times."
      )
  case WeightedDegree
      extends CollaborationMetric(
        "WEIGHTED_DEGREE",
        "Sum over the researcher's COAUTHORED_WITH edges in the window of the edge's " +
          "jointPublicationCount. Equals TOTAL_COAUTHOR_OCCURRENCES when graph construction " +
          "excludes no work; smaller when the graph policy excludes works (for example by a " +
          "team-size cap). Never larger."
      )
  case TeamSize
      extends CollaborationMetric(
        "TEAM_SIZE",
        "For one work: the number of distinct canonical researchers among its authors. Coauthors " +
          "per paper for one author = teamSize - 1."
      )
  case AverageCoauthorsPerPaper
      extends CollaborationMetric(
        "AVERAGE_COAUTHORS_PER_PAPER",
        "TOTAL_COAUTHOR_OCCURRENCES / PUBLICATION_COUNT; 0 when PUBLICATION_COUNT is 0."
      )
  case MaximumCoauthorsOnOnePaper
      extends CollaborationMetric(
        "MAXIMUM_COAUTHORS_ON_ONE_PAPER",
        "Maximum over the researcher's works in the window of (teamSize - 1); 0 when there are " +
          "no works. The largest team the researcher joined has this value + 1 members."
      )
  case JointPublicationCount
      extends CollaborationMetric(
        "JOINT_PUBLICATION_COUNT",
        "For one researcher pair: number of distinct works in the window on which both are authors."
      )
  case BridgeScore
      extends CollaborationMetric(
        "BRIDGE_SCORE",
        "Score of the configured bridge algorithm (bridge.algorithm in configuration); the " +
          "algorithm name is stored next to the value."
      )
  case Coreness
      extends CollaborationMetric(
        "CORENESS",
        "Largest k such that the researcher belongs to the k-core of the window's coauthor graph."
      )
}

/** Operation types of a normalized QueryPlan; one per research-question type. */
enum QueryOperation(val wire: String, val description: String) extends WireEnum {
  case CoauthorBreadth
      extends QueryOperation("COAUTHOR_BREADTH", "Rank researchers by distinct coauthors")
  case MaxTeamSize
      extends QueryOperation("MAX_TEAM_SIZE", "Largest author teams a researcher joined")
  case DirectCollaboration
      extends QueryOperation("DIRECT_COLLABORATION", "Did two researchers coauthor, and when")
  case ShortestPath
      extends QueryOperation("SHORTEST_PATH", "Shortest coauthorship path between researchers")
  case Components extends QueryOperation("COMPONENTS", "Connected components of the coauthor graph")
  case Communities extends QueryOperation("COMMUNITIES", "Collaboration communities")
  case BridgeResearchers
      extends QueryOperation("BRIDGE_RESEARCHERS", "Researchers bridging communities")
  case TemporalChange
      extends QueryOperation("TEMPORAL_CHANGE", "Change of collaboration measures across windows")
  case Topics extends QueryOperation("TOPICS", "Topic-scoped collaboration questions")
  case Institutions extends QueryOperation("INSTITUTIONS", "Institution-scoped collaboration")
  case EvidenceLookup
      extends QueryOperation("EVIDENCE_LOOKUP", "Retrieve evidence by ID or subject")
}

/** Verification outcome of one AnswerClaim. */
enum VerificationStatus(val wire: String, val description: String) extends WireEnum {
  case Verified extends VerificationStatus("VERIFIED", "Fully supported by the cited evidence")
  case PartiallySupported
      extends VerificationStatus("PARTIALLY_SUPPORTED", "Only part is supported by the evidence")
  case Unsupported
      extends VerificationStatus("UNSUPPORTED", "The cited evidence does not support it")

  /**
   * The spec's CONFLICTING. The wire name stays CONTRADICTED (Phase 9 human decision 2, a ratified
   * naming deviation with no wire change); [[VerificationVocabulary]] maps the two names.
   */
  case Contradicted extends VerificationStatus("CONTRADICTED", "The cited evidence contradicts it")
  case NotChecked extends VerificationStatus("NOT_CHECKED", "Verification was not performed")

  /** Statuses that must cite at least one evidence ID. */
  def requiresEvidence: Boolean = this match {
    case Verified | PartiallySupported | Contradicted => true
    case Unsupported | NotChecked => false
  }
}

/** Graph node classes (spec, Research graph model). */
enum NodeType(val wire: String) extends WireEnum {
  case Researcher extends NodeType("Researcher")
  case AuthorMention extends NodeType("AuthorMention")
  case Work extends NodeType("Work")
  case Venue extends NodeType("Venue")
  case Institution extends NodeType("Institution")
  case Topic extends NodeType("Topic")
  case TextChunk extends NodeType("TextChunk")
  case DatasetSnapshot extends NodeType("DatasetSnapshot")
}

/**
 * Graph edge classes (spec, Research graph model). `undirected` edges store endpoints in canonical
 * order (fromId < toId); the others are directed from `from` to `to` node types.
 */
enum EdgeType(
    val wire: String,
    val undirected: Boolean,
    val from: Set[NodeType],
    val to: Set[NodeType]
) extends WireEnum {
  case Authored extends EdgeType("AUTHORED", false, Set(NodeType.Researcher), Set(NodeType.Work))
  case ResolvesTo
      extends EdgeType(
        "RESOLVES_TO",
        false,
        Set(NodeType.AuthorMention),
        Set(NodeType.Researcher)
      )
  case CoauthoredWith
      extends EdgeType(
        "COAUTHORED_WITH",
        true,
        Set(NodeType.Researcher),
        Set(NodeType.Researcher)
      )
  case PublishedIn extends EdgeType("PUBLISHED_IN", false, Set(NodeType.Work), Set(NodeType.Venue))
  case AffiliatedWith
      extends EdgeType(
        "AFFILIATED_WITH",
        false,
        Set(NodeType.Researcher, NodeType.AuthorMention),
        Set(NodeType.Institution)
      )
  case HasTopic
      extends EdgeType(
        "HAS_TOPIC",
        false,
        Set(NodeType.Work, NodeType.Researcher),
        Set(NodeType.Topic)
      )
  case DerivedFrom
      extends EdgeType(
        "DERIVED_FROM",
        false,
        NodeType.values.toSet - NodeType.DatasetSnapshot,
        Set(NodeType.DatasetSnapshot)
      )
  case SupportedBy
      extends EdgeType(
        "SUPPORTED_BY",
        false,
        NodeType.values.toSet - NodeType.TextChunk,
        Set(NodeType.TextChunk)
      )

  /**
   * True when one logical edge exists per time window, so its ID includes the window's start and
   * end year (COAUTHORED_WITH). The other types are not windowed and keep a window-free ID.
   */
  def windowed: Boolean = this == CoauthoredWith
}

/** Venue kind. */
enum VenueType(val wire: String) extends WireEnum {
  case Conference extends VenueType("CONFERENCE")
  case Journal extends VenueType("JOURNAL")
  case Workshop extends VenueType("WORKSHOP")
  case Repository extends VenueType("REPOSITORY")
  case BookSeries extends VenueType("BOOK_SERIES")
  case Other extends VenueType("OTHER")
}

/** Text document kinds that get a stable chunk or profile ID. */
enum DocumentKind(val wire: String, val prefix: String) extends WireEnum {
  case Chunk extends DocumentKind("CHUNK", "chk")
  case Profile extends DocumentKind("PROFILE", "prf")
}

// ---- Codecs: each enum is a JSON string holding its wire name. ------------------------------

object SourceType {
  given ReadWriter[SourceType] = Codecs.wireEnum("SourceType", values)
}

object MatchOutcome {
  given ReadWriter[MatchOutcome] = Codecs.wireEnum("MatchOutcome", values)
}

object MatchMethod {
  given ReadWriter[MatchMethod] = Codecs.wireEnum("MatchMethod", values)
}

object LinkKind {
  given ReadWriter[LinkKind] = Codecs.wireEnum("LinkKind", values)
}

object EvidenceType {
  given ReadWriter[EvidenceType] = Codecs.wireEnum("EvidenceType", values)
}

object CollaborationMetric {
  given ReadWriter[CollaborationMetric] = Codecs.wireEnum("CollaborationMetric", values)
}

object QueryOperation {
  given ReadWriter[QueryOperation] = Codecs.wireEnum("QueryOperation", values)
}

object VerificationStatus {
  given ReadWriter[VerificationStatus] = Codecs.wireEnum("VerificationStatus", values)
}

object NodeType {
  given ReadWriter[NodeType] = Codecs.wireEnum("NodeType", values)
}

object EdgeType {
  given ReadWriter[EdgeType] = Codecs.wireEnum("EdgeType", values)
}

object VenueType {
  given ReadWriter[VenueType] = Codecs.wireEnum("VenueType", values)
}

object DocumentKind {
  given ReadWriter[DocumentKind] = Codecs.wireEnum("DocumentKind", values)
}
