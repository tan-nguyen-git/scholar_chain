package scholarchain.rag.runtime

import scholarchain.core.ids.StableIds
import scholarchain.core.json.{Codecs, Json, WireEnum}
import scholarchain.core.model.{EvidenceItem, EvidenceType}
import scholarchain.core.validation.{ErrorCode, Validator}
import scholarchain.core.validation.Rules.*
import upickle.default.{ReadWriter, macroRW}
import upickle.implicits.allowUnknownKeys

/** The kinds of deterministic graph fact the runtime puts into evidence. */
enum FactKind(val wire: String, val description: String) extends WireEnum {
  case ResearcherIdentity
      extends FactKind("RESEARCHER_IDENTITY", "A name resolved to one canonical researcher")
  case MetricValue extends FactKind("METRIC_VALUE", "One stored Spark metric of one researcher")
  case ComponentMembership
      extends FactKind("COMPONENT_MEMBERSHIP", "The connected component of one researcher")
  case ComponentWindowSummary
      extends FactKind("COMPONENT_WINDOW_SUMMARY", "The component statistics of one window")
  case CommunitySummary extends FactKind("COMMUNITY_SUMMARY", "The summary of one community")
  case CommunityMembers extends FactKind("COMMUNITY_MEMBERS", "Bounded members of one community")
  case CommunityTie extends FactKind("COMMUNITY_TIE", "Ties from one community to a neighbour")
  case BridgeValue extends FactKind("BRIDGE_VALUE", "One researcher's bridge measure and degree")
  case DirectTie extends FactKind("DIRECT_TIE", "One coauthorship edge between two researchers")
  case NoDirectTie extends FactKind("NO_DIRECT_TIE", "No coauthorship edge in the window")
  case Path extends FactKind("PATH", "A bounded shortest coauthorship path")
  case PathHop extends FactKind("PATH_HOP", "One hop of a path with its supporting works")
  case NoPath extends FactKind("NO_PATH", "No path within the hop bound")
  case TemporalDelta extends FactKind("TEMPORAL_DELTA", "How one researcher changed across windows")
}

object FactKind {
  given ReadWriter[FactKind] = Codecs.wireEnum("FactKind", values)
}

/** Key names used inside facts. Kept in one place so producer and verifier cannot drift. */
object FactKeys {
  // ids
  val Researcher = "researcher"
  val ResearcherB = "researcherB"
  val Community = "community"
  val Neighbour = "neighbourCommunity"
  val Component = "component"
  val Edge = "edge"
  val PreviousWindow = "previousWindow"
  val NextWindow = "nextWindow"
  // texts
  val Metric = "metric"
  val Measure = "measure"
  val DisplayName = "displayName"
  val MatchedVariant = "matchedVariant"
  val Calibration = "identityConfidenceCalibration"
  val IdentityPolicy = "identityPolicyVersion"
  val GraphPolicy = "graphPolicyVersion"
  val Algorithm = "algorithm"
  val AlgorithmVersion = "algorithmVersion"
  val Presence = "presence"
  val SourceRun = "sourceRunId"
  // numbers
  val Value = "value"
  val Rank = "rank"
  val IdentityConfidence = "identityConfidence"
  val Hops = "hops"
  val MaxHops = "maxHops"
  val JointPublications = "jointPublicationCount"
  val FirstYear = "firstCollaborationYear"
  val LastYear = "lastCollaborationYear"
  val Degree = "degree"
  val Size = "size"
  val EdgeCount = "edgeCount"
  val MemberCount = "memberCount"
  // lists
  val Nodes = "nodes"
  val Edges = "edges"
  val Works = "works"
  val Members = "members"
}

/**
 * One deterministic graph fact: a closed kind, the window it holds for, and named values. Its
 * canonical JSON is the `text` of a graph EvidenceItem, so a stored bundle can be re-verified on
 * its own, without the stores.
 *
 * Only items of the graph evidence types whose `sourceVersion` starts with `graph:` or `identity:`
 * are read as facts ([[GraphFact.fromItem]]). A semantic item (TEXT_CHUNK or RESEARCHER_PROFILE,
 * `semantic:` source version) is never read as a fact, whatever its text contains, so retrieved
 * text cannot smuggle a number into verification.
 */
@allowUnknownKeys(false)
final case class GraphFact(
    fact: FactKind,
    windowId: Option[String],
    ids: Map[String, String],
    texts: Map[String, String],
    numbers: Map[String, Double],
    lists: Map[String, Vector[String]]
) {
  def id(key: String): Option[String] = ids.get(key)
  def text(key: String): Option[String] = texts.get(key)
  def number(key: String): Option[Double] = numbers.get(key)
  def list(key: String): Vector[String] = lists.getOrElse(key, Vector.empty)

  /** Every researcher this fact names. */
  def researchers: Vector[String] =
    (ids.values.toVector ++ lists.values.flatten).filter(StableIds.isResearcherId).distinct
}

object GraphFact {
  private val Key = "[A-Za-z][A-Za-z0-9_]{0,63}".r

  given Validator[GraphFact] = Validator.instance { f =>
    present(f.fact, "fact") ++ present(f.windowId, "windowId") ++
      Option(f.windowId).flatten.toVector.flatMap(w =>
        check(StableIds.parseWindowId(w).isDefined, "windowId", ErrorCode.MalformedId, "window")
      ) ++
      present(f.ids, "ids") ++ present(f.texts, "texts") ++ present(f.numbers, "numbers") ++
      present(f.lists, "lists") ++
      (Option(f.ids).toVector.flatMap(_.keys) ++ Option(f.texts).toVector.flatMap(_.keys) ++
        Option(f.numbers).toVector.flatMap(_.keys) ++ Option(f.lists).toVector.flatMap(_.keys))
        .flatMap(k => matches(k, Key, "fact key", s"key $k")) ++
      Option(f.numbers).toVector.flatten.flatMap((k, v) => finite(v, s"numbers.$k"))
  }
  given ReadWriter[GraphFact] = Codecs.validated(macroRW[GraphFact])

  def of(
      kind: FactKind,
      windowId: Option[String],
      ids: Map[String, String] = Map.empty,
      texts: Map[String, String] = Map.empty,
      numbers: Map[String, Double] = Map.empty,
      lists: Map[String, Vector[String]] = Map.empty
  ): GraphFact = GraphFact(kind, windowId, ids, texts, numbers, lists)

  /** The evidence types a graph fact may travel in. */
  val GraphTypes: Set[EvidenceType] =
    Set(EvidenceType.Metric, EvidenceType.GraphPath, EvidenceType.CommunitySummary)

  val GraphSourcePrefix = "graph:"
  val IdentitySourcePrefix = "identity:"
  val SemanticSourcePrefix = "semantic:"

  /** True for an item that is deterministic graph or identity evidence. */
  def isGraphItem(item: EvidenceItem): Boolean =
    item != null && GraphTypes.contains(item.evidenceType) &&
      Option(item.sourceVersion).exists(v =>
        v.startsWith(GraphSourcePrefix) || v.startsWith(IdentitySourcePrefix)
      )

  /** The fact of a graph item; Left for a semantic item or a text that is not a valid fact. */
  def fromItem(item: EvidenceItem): Either[String, GraphFact] =
    if (!isGraphItem(item)) Left("not deterministic graph evidence")
    else
      Option(item.text).flatten match {
        case None => Left("graph evidence has no fact text")
        case Some(t) => Json.decode[GraphFact](t).left.map(_.message)
      }

  /** Canonical compact JSON of a fact. */
  def encode(f: GraphFact): Either[String, String] = Json.encode(f).left.map(_.message)
}
