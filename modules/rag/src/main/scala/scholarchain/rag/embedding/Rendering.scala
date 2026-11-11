package scholarchain.rag.embedding

import java.text.Normalizer

import scholarchain.core.ids.StableIds
import scholarchain.core.model.{
  Provenance,
  SemanticSummary,
  SummaryKind,
  TimeWindow,
  VectorDocumentType,
  VectorIndexName
}
import scholarchain.core.validation.{
  ErrorCode,
  Validated,
  Validation,
  ValidationError,
  ValidationErrors
}

/** Shared helpers for the S08 text and embedding code. */
private[embedding] object Failures {

  def one[A](path: String, code: ErrorCode, message: String): Validated[A] =
    Left(ValidationErrors(Vector(ValidationError(path, code, message))))
}

/**
 * One text that is ready to be embedded, with everything needed to trace it.
 *
 * @param vectorKey
 *   the stable vector key. It is derived from the hash of THIS text (the same recipe as
 *   [[SemanticSummary.documentId]]), so one key can never refer to two texts: a changed template or
 *   a changed fact gives a new key, never a silent overwrite.
 * @param origin
 *   what the text came from: `summary:<summaryId>` for a rendered Spark summary, or
 *   `chunk:<ordinal>` of a long text
 * @param facts
 *   the computed facts the text states, as in the source summary (empty for a chunk of free text)
 * @param provenance
 *   the provenance of the SOURCE (the Spark summary or the permitted source record): its dataset
 *   sources and the run that made it. A text without provenance is never built.
 */
final case class EmbeddableText(
    vectorKey: String,
    indexName: VectorIndexName,
    subjectId: String,
    window: Option[TimeWindow],
    text: String,
    textHash: String,
    templateVersion: String,
    origin: String,
    sourceRecordIds: Vector[String],
    facts: Map[String, String],
    identityPolicyVersion: String,
    graphPolicyVersion: String,
    provenance: Provenance
) {
  def documentType: VectorDocumentType = indexName.documentType
}

/**
 * Deterministic rendering of Spark semantic summaries into embeddable text (template version
 * [[SummaryRenderer.TemplateVersion]]).
 *
 * RULES.
 *   - The text is a pure function of the summary's `facts`, in a fixed order. The templates hold no
 *     digit of their own, so every number in a rendered text is a fact value.
 *   - A fact the template needs but the summary lacks is an error. Nothing is guessed.
 *   - Researcher, community and path texts end with the statement that the identity policy is
 *     unvalidated, naming the policy version, so the caveat travels with every embedded text. A
 *     work text states author mentions that were counted before identity resolution, so it needs no
 *     such statement and carries none.
 *   - Exact counts in the text are copies of computed facts. They are context for retrieval and are
 *     never an answer source: a count, shortest path, component or bridge metric comes from the
 *     graph or metric store, not from a vector neighbour.
 */
object SummaryRenderer {
  val TemplateVersion = "rag-render-v1"
  val TransformationId = "rag.render-summary"

  /** The statement every identity-dependent text carries (same wording as the Spark summaries). */
  def unvalidatedStatement(identityPolicyVersion: String): String =
    s"The researcher identities come from entity-resolution policy $identityPolicyVersion, " +
      "which has not been validated against labelled data; researchers may be wrongly merged " +
      "or split."

  /** The facts each kind's template reads. A summary lacking one is refused. */
  val RequiredFacts: Map[SummaryKind, Vector[String]] = Map(
    SummaryKind.ResearcherProfile -> Vector(
      "researcherId",
      "displayName",
      "window",
      "publicationCount",
      "distinctCoauthorCount",
      "totalCoauthorOccurrences",
      "averageCoauthorsPerPaper",
      "maximumCoauthorsOnOnePaper",
      "weightedDegree",
      "componentSize",
      "coreness",
      "communitySize",
      "participationCoefficient",
      "crossCommunityDegree"
    ),
    SummaryKind.Community -> Vector(
      "communityId",
      "window",
      "size",
      "smallestMemberId",
      "internalEdgeCount",
      "internalWeight",
      "crossCommunityEdgeCount",
      "crossCommunityWeight"
    ),
    SummaryKind.CollaborationPath -> Vector(
      "pathId",
      "window",
      "researcherA",
      "researcherB",
      "nameA",
      "nameB",
      "status",
      "maxHops",
      "hopCount"
    ),
    SummaryKind.Work -> Vector("workId", "title", "year", "venueId", "authorMentions")
  )

  /** The index a kind is embedded into. TOPIC has no producer and no index (decision 5). */
  def indexOf(kind: SummaryKind): Option[VectorIndexName] = kind match {
    case SummaryKind.ResearcherProfile => Some(VectorIndexName.ResearcherProfileV1)
    case SummaryKind.Community => Some(VectorIndexName.CollaborationCommunityV1)
    case SummaryKind.CollaborationPath => Some(VectorIndexName.CollaborationPathV1)
    case SummaryKind.Work => Some(VectorIndexName.PaperAbstractV1)
    case SummaryKind.Topic => None
  }

  /** NFC, then every run of whitespace becomes one space, then trimmed. Deterministic. */
  def normalize(s: String): String =
    Normalizer.normalize(s, Normalizer.Form.NFC).replaceAll("\\s+", " ").trim

  /** Renders one summary. The summary is validated first, so a record without provenance fails. */
  def render(summary: SemanticSummary): Validated[EmbeddableText] =
    Validation.validate(summary).flatMap { s =>
      indexOf(s.kind) match {
        case None =>
          Failures.one(
            "kind",
            ErrorCode.Invariant,
            s"no template and no index for ${s.kind.wire}: topic summaries have no producer"
          )
        case Some(index) =>
          val needed = RequiredFacts(s.kind)
          val missing = needed.filterNot(k => s.facts.get(k).exists(_.trim.nonEmpty))
          if (missing.nonEmpty)
            Failures.one(
              "facts",
              ErrorCode.Missing,
              s"a ${s.kind.wire} summary lacks the facts ${missing.mkString(", ")}"
            )
          else build(s, index)
      }
    }

  private def build(s: SemanticSummary, index: VectorIndexName): Validated[EmbeddableText] = {
    val f = s.facts.view.mapValues(normalize).toMap
    val statement = unvalidatedStatement(s.identityPolicyVersion)
    val body = s.kind match {
      case SummaryKind.ResearcherProfile =>
        s"Researcher profile. Researcher ${f("displayName")} (${f("researcherId")}) in window " +
          s"${f("window")}. Publications: ${f("publicationCount")}. Distinct coauthors: " +
          s"${f("distinctCoauthorCount")}. Coauthor occurrences: ${f("totalCoauthorOccurrences")}. " +
          s"Average coauthors per paper: ${f("averageCoauthorsPerPaper")}. Most coauthors on one " +
          s"paper: ${f("maximumCoauthorsOnOnePaper")}. Weighted degree: ${f("weightedDegree")}. " +
          s"Component size: ${f("componentSize")}. Coreness: ${f("coreness")}. Community size: " +
          s"${f("communitySize")}. Participation coefficient: ${f("participationCoefficient")}. " +
          s"Coauthors in other communities: ${f("crossCommunityDegree")}. $statement"
      case SummaryKind.Community =>
        s"Collaboration community ${f("communityId")} in window ${f("window")}. Researchers: " +
          s"${f("size")}. Smallest member id: ${f("smallestMemberId")}. Coauthor edges inside: " +
          s"${f("internalEdgeCount")}. Joint publications inside: ${f("internalWeight")}. Edges to " +
          s"other communities: ${f("crossCommunityEdgeCount")}. Joint publications across " +
          s"communities: ${f("crossCommunityWeight")}. Communities are specific to this window. " +
          statement
      case SummaryKind.CollaborationPath =>
        s"Collaboration path ${f("pathId")} in window ${f("window")} between ${f("nameA")} " +
          s"(${f("researcherA")}) and ${f("nameB")} (${f("researcherB")}). Status: ${f("status")}. " +
          s"Hops: ${f("hopCount")}. Search bound: ${f("maxHops")}. The hops and their joint " +
          s"works are in the path evidence, not in this text. $statement"
      case _ =>
        s"Selected work ${f("workId")}: ${f("title")}. Year: ${f("year")}. Venue id: " +
          s"${f("venueId")}. Author mentions: ${f("authorMentions")}, counted in the source " +
          "record before identity resolution."
    }
    val text = normalize(body)
    val hash = StableIds.textHash(text)
    SemanticSummary
      .documentId(s.kind, s.subjectId, s.window, s.graphPolicyVersion, hash)
      .fold(
        e => Failures.one("vectorKey", ErrorCode.MalformedId, e),
        key =>
          Right(
            EmbeddableText(
              vectorKey = key,
              indexName = index,
              subjectId = s.subjectId,
              window = s.window,
              text = text,
              textHash = hash,
              templateVersion = TemplateVersion,
              origin = s"summary:${s.summaryId}",
              sourceRecordIds = s.sourceRecordIds,
              facts = s.facts,
              identityPolicyVersion = s.identityPolicyVersion,
              graphPolicyVersion = s.graphPolicyVersion,
              provenance = s.provenance
            )
          )
      )
  }
}
