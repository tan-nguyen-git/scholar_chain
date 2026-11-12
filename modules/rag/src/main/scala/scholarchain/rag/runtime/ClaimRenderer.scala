package scholarchain.rag.runtime

import java.util.Locale

import scholarchain.core.ids.StableIds
import scholarchain.core.model.{ClaimCheckKind, CollaborationMetric, EvidenceBundle}
import scholarchain.core.ports.BridgeRankingMeasure

/**
 * Researcher display names held by the IDENTITY evidence of a bundle: researcher ID to the resolved
 * display name and the evidence ID of the identity record. Built from the bundle alone, never from
 * model output. When a researcher has more than one identity item, the one with the smallest
 * evidence ID is used, so the choice is deterministic.
 */
final case class BundleNames(byResearcher: Map[String, (String, String)]) {

  /** The display name, trimmed, when it is safe to show ([[BundleNames.displayable]]). */
  def name(researcherId: String): Option[String] =
    byResearcher.get(researcherId).map(_._1).filter(BundleNames.displayable).map(_.trim)

  /** The identity item of a name that is shown; None when no name is shown for the researcher. */
  def evidenceOf(researcherId: String): Option[String] =
    byResearcher.get(researcherId).filter(x => BundleNames.displayable(x._1)).map(_._2)
}

object BundleNames {

  /**
   * True when a directory display name may be written into a shown claim (review #3, N3): it is
   * non-empty after trimming and every code point is printable text. A name holding a control
   * character, a format character (Unicode Cf, which includes the bidirectional embeddings,
   * overrides and isolates and the zero-width characters), a line or paragraph separator, a
   * surrogate, a private-use or an unassigned code point is never shown; the sentence then names
   * the researcher as "researcher <id>".
   */
  def displayable(name: String): Boolean =
    name != null && name.trim.nonEmpty && name.codePoints.toArray.forall { cp =>
      Character.getType(cp) match {
        case Character.CONTROL | Character.FORMAT | Character.LINE_SEPARATOR |
            Character.PARAGRAPH_SEPARATOR | Character.SURROGATE | Character.PRIVATE_USE |
            Character.UNASSIGNED =>
          false
        case _ => !Character.isISOControl(cp)
      }
    }

  /**
   * The names of the bundle's identity items. A name that is not [[displayable]] is skipped, so a
   * displayable name of another identity item of the same researcher may be used instead.
   */
  def of(bundle: EvidenceBundle): BundleNames =
    BundleNames(
      bundle.items
        .sortBy(_.evidenceId)
        .flatMap(i =>
          GraphFact
            .fromItem(i)
            .toOption
            .filter(_.fact == FactKind.ResearcherIdentity)
            .flatMap(f =>
              for {
                r <- f.id(FactKeys.Researcher)
                n <- f.text(FactKeys.DisplayName).filter(displayable)
              } yield r -> (n, i.evidenceId)
            )
        )
        .foldLeft(Map.empty[String, (String, String)])((m, kv) =>
          if (m.contains(kv._1)) m else m + kv
        )
    )
}

/**
 * One sentence of a shown claim and the evidence it was rendered from: the item of the statement
 * and the identity item of every researcher the sentence names.
 *
 * @param substantive
 *   true when the sentence states a collaboration fact (human decision 11, Phase 11 C3): it was
 *   rendered from a statement that is neither RESEARCHER_IDENTITY nor TIME_WINDOW, about a graph
 *   fact that is not a RESEARCHER_IDENTITY record (so a number about an identity key, such as
 *   `nameSimilarity` or `candidateCount`, is not substantive). Only a shown substantive sentence
 *   can make a query ANSWERED.
 */
final case class RenderedStatement(
    text: String,
    evidenceIds: Vector[String],
    statements: Int = 1,
    substantive: Boolean = false
)

/**
 * The sentences of a claim split by the claim text limit ([[ClaimRenderer.fit]]): the whole
 * sentences that are shown, and those that are not. A sentence is never cut.
 */
final case class FittedClaim(
    shown: Vector[RenderedStatement],
    notShown: Vector[RenderedStatement]
) {

  /** How many statements the sentences not shown were rendered from. */
  def notShownStatements: Int = notShown.map(_.statements).sum
}

/**
 * THE SHOWN TEXT OF A CLAIM (human decision 16). A claim is shown as the sentences this object
 * renders from its statements that PASSED their checks against the bundle, one FIXED TEMPLATE per
 * statement kind and fact key. Every name, ID, number, rank, window and work ID in a sentence is
 * read from the evidence fact (and researcher names from the bundle's identity evidence for that
 * researcher only, [[BundleNames]]); nothing is copied from the model's claim text or from the
 * statement's `field`, `value`, `text`, `subjectId`, `objectId` or `windowId` strings. The kind and
 * the field only SELECT which verified value of the cited fact a template shows; units and wording
 * are the template's. Numbers are written with ASCII digits in `Locale.ROOT` ([[fmt]]).
 *
 * Templates, by statement kind:
 *   - RESEARCHER_IDENTITY: the resolved display name, the researcher ID, the identity policy and
 *     the uncalibrated confidence of the identity record.
 *   - COAUTHOR_COUNT: the stored DISTINCT_COAUTHOR_COUNT of the fact's researcher in its window.
 *   - TEAM_SIZE: MAXIMUM_COAUTHORS_ON_ONE_PAPER (as the largest author team, the value + 1, when
 *     the statement is about `largestTeamSize`) or AVERAGE_COAUTHORS_PER_PAPER.
 *   - PATH_HOP: two consecutive researchers of a stored path (in path order), a direct coauthorship
 *     edge or one hop of a path, with the supporting work IDs of the edge.
 *   - COMMUNITY: a researcher's stored community or component, a listed member, or a stored number
 *     of a community, component, community tie or member list (its own group only).
 *   - BRIDGE_SCORE: the selected bridge measure, the direct degree next to it, or another stored
 *     number of the bridge record.
 *   - TIME_WINDOW: a temporal comparison's two windows, or the window the cited fact holds.
 *   - NUMERIC_VALUE: one stored number of the fact under a fixed phrase per fact kind and key (a
 *     metric value, a ranking position, joint publications, first and last year, hop count, hop
 *     bound, component and community numbers, temporal deltas, identity scores). A NO_DIRECT_TIE
 *     record is rendered as "no coauthorship edge links A and B".
 *   - PUBLICATION_TITLE: no template (the runtime holds no work metadata), so it is never shown.
 *
 * A key without a template is refused ([[render]] returns Left), and the verifier then counts the
 * statement as FAILED, so a statement is shown only when it both verifies and renders.
 */
object ClaimRenderer {
  val Version = "rag-claim-render-v1"

  /** At most this many supporting work IDs are listed in one sentence. */
  val MaxWorksListed = 10

  /**
   * The most characters one shown claim text may hold. Core's `AnswerClaim` validator sets no
   * length limit on `text` (it requires a non-blank text only), so this is the runtime's own bound,
   * and the one place it is defined. A claim is never cut inside a sentence ([[fit]]).
   */
  val MaxClaimTextChars = 2000

  /**
   * A number in ASCII digits (`Locale.ROOT`): an integral value without decimals; any other with
   * four decimals, unless that would round a non-zero value to zero (review #3, N4): such a value
   * is written with four significant digits, in plain notation down to 1e-12 (`0.00001234`) and in
   * scientific notation below it (`4.941E-324`), so a non-zero stored value never reads as zero.
   */
  def fmt(v: Double): String =
    if (v == math.rint(v) && math.abs(v) < 1e15) v.toLong.toString
    else if (v.isNaN || v.isInfinite || math.abs(v) >= 0.00005)
      java.lang.String.format(Locale.ROOT, "%.4f", Double.box(v))
    else {
      val d = new java.math.BigDecimal(v)
        .round(new java.math.MathContext(4, java.math.RoundingMode.HALF_EVEN))
        .stripTrailingZeros
      if (math.abs(v) >= 1e-12) d.toPlainString else d.toString
    }

  /** A change, with an explicit sign. */
  def signed(v: Double): String = if (v > 0) s"+${fmt(v)}" else fmt(v)

  /** The sentences of one shown claim, joined by one space. */
  def join(statements: Vector[RenderedStatement]): String = statements.map(_.text).mkString(" ")

  /**
   * Merges sentences with the same text (first position kept, evidence IDs united, statement counts
   * added).
   */
  def distinct(statements: Vector[RenderedStatement]): Vector[RenderedStatement] =
    statements
      .foldLeft(Vector.empty[RenderedStatement]) { (acc, s) =>
        acc.indexWhere(_.text == s.text) match {
          case -1 => acc :+ s
          case i =>
            acc.updated(
              i,
              acc(i).copy(
                evidenceIds = (acc(i).evidenceIds ++ s.evidenceIds).distinct,
                statements = acc(i).statements + s.statements,
                substantive = acc(i).substantive || s.substantive
              )
            )
        }
      }

  /**
   * The whole sentences of a claim that fit `limit` characters when joined ([[join]]), review #3
   * B1. A sentence is NEVER cut: a sentence longer than `limit` on its own is not shown; of the
   * others, the longest leading run whose joined text fits is shown, in order, and every sentence
   * after it is not shown. Deterministic: the same sentences give the same split.
   */
  def fit(statements: Vector[RenderedStatement], limit: Int = MaxClaimTextChars): FittedClaim = {
    val candidates = statements.zipWithIndex.filter(_._1.text.length <= limit)
    val joinedLengths = candidates.scanLeft(-1)((acc, s) => acc + 1 + s._1.text.length).drop(1)
    val keep = candidates.zip(joinedLengths).takeWhile(_._2 <= limit).map(_._1._2).toSet
    val (shown, notShown) = statements.zipWithIndex.partition((_, i) => keep.contains(i))
    FittedClaim(shown.map(_._1), notShown.map(_._1))
  }

  private val BridgeMeasures: Set[String] = BridgeRankingMeasure.values.map(_.wire).toSet

  /** Fixed phrases of the stored collaboration metrics; a metric not listed has no template. */
  private val MetricPhrases: Map[String, String => String] = Map(
    CollaborationMetric.DistinctCoauthorCount.wire -> (v =>
      s"has $v distinct coauthors (DISTINCT_COAUTHOR_COUNT)"
    ),
    CollaborationMetric.PublicationCount.wire -> (v => s"has $v publications (PUBLICATION_COUNT)"),
    CollaborationMetric.TotalCoauthorOccurrences.wire -> (v =>
      s"has $v coauthor occurrences (TOTAL_COAUTHOR_OCCURRENCES)"
    ),
    CollaborationMetric.WeightedDegree.wire -> (v =>
      s"has weighted degree $v (WEIGHTED_DEGREE: joint publications summed over coauthor edges)"
    ),
    CollaborationMetric.MaximumCoauthorsOnOnePaper.wire -> (v =>
      s"has at most $v coauthors on one paper (MAXIMUM_COAUTHORS_ON_ONE_PAPER)"
    ),
    CollaborationMetric.AverageCoauthorsPerPaper.wire -> (v =>
      s"has $v coauthors per paper on average (AVERAGE_COAUTHORS_PER_PAPER)"
    ),
    CollaborationMetric.Coreness.wire -> (v => s"has coreness $v (CORENESS)"),
    CollaborationMetric.BridgeScore.wire -> (v => s"has bridge score $v (BRIDGE_SCORE)")
  )

  /** Fixed phrases of the stored temporal deltas. */
  private val DeltaPhrases: Map[String, String] = Map(
    "distinctCoauthorsDelta" -> "distinct coauthor count (DISTINCT_COAUTHOR_COUNT)",
    "averageCoauthorsPerPaperDelta" -> "average coauthors per paper",
    "maxCoauthorsPerPaperDelta" -> "maximum coauthors on one paper",
    "participationCoefficientDelta" -> "participation coefficient",
    "crossCommunityDegreeDelta" -> "cross-community degree"
  )

  private val FactLabels: Map[FactKind, String] = Map(
    FactKind.ResearcherIdentity -> "identity",
    FactKind.MetricValue -> "metric",
    FactKind.ComponentMembership -> "component membership",
    FactKind.ComponentWindowSummary -> "component summary",
    FactKind.CommunitySummary -> "community summary",
    FactKind.CommunityMembers -> "community member list",
    FactKind.CommunityTie -> "community tie",
    FactKind.BridgeValue -> "bridge measure",
    FactKind.DirectTie -> "coauthorship edge",
    FactKind.NoDirectTie -> "no-direct-tie",
    FactKind.Path -> "path",
    FactKind.PathHop -> "path hop",
    FactKind.NoPath -> "no-path",
    FactKind.TemporalDelta -> "temporal comparison"
  )

  /**
   * Renders one statement that passed its checks against `f` (the fact of `evidenceId`). Left names
   * why no fixed template applies; the verifier then fails the statement.
   */
  def render(
      a: ClaimAssertion,
      f: GraphFact,
      evidenceId: String,
      names: BundleNames
  ): Either[String, RenderedStatement] = {
    val r = f.id(FactKeys.Researcher)
    val rb = f.id(FactKeys.ResearcherB)
    val w = f.windowId.fold("")(x => s" in window $x")
    val people = Vector.newBuilder[String]
    def who(x: String): String = {
      people += x
      names.name(x).fold(s"researcher $x")(n => s"$n ($x)")
    }
    def shownName(name: String): Option[String] =
      Some(name).filter(BundleNames.displayable).map(_.trim)
    def none(why: String): Either[String, String] =
      Left(s"no fixed template renders $why of a ${f.fact.wire} record")
    def n(k: String): Option[String] = f.number(k).map(fmt)

    def works: String = {
      val ws = f.list(FactKeys.Works).filter(StableIds.isWorkId)
      if (ws.isEmpty) ""
      else {
        val shown = ws.take(MaxWorksListed)
        val more = ws.size - shown.size
        s" Supporting works: ${shown.mkString(", ")}" +
          (if (more > 0) s" and ${fmt(more.toDouble)} more." else ".")
      }
    }

    /** One stored number of the fact, under the fixed phrase of its fact kind and key. */
    def number(key: String): Either[String, String] = {
      def got(k: String)(phrase: String => String): Either[String, String] =
        n(k).fold(none(s"the missing value $k"))(v => Right(phrase(v)))
      f.fact match {
        case FactKind.MetricValue =>
          (r, f.text(FactKeys.Metric)) match {
            case (Some(id), Some(m)) if key == FactKeys.Rank =>
              got(FactKeys.Rank)(v => s"${who(id)} is at position $v of the returned $m ranking$w.")
            case (Some(id), Some(m)) if key == m || key == FactKeys.Value =>
              MetricPhrases.get(m) match {
                case Some(phrase) => got(FactKeys.Value)(v => s"${who(id)} ${phrase(v)}$w.")
                case None => none("this metric")
              }
            case _ => none("this key")
          }
        case FactKind.BridgeValue =>
          (r, f.text(FactKeys.Measure).filter(BridgeMeasures.contains)) match {
            case (Some(id), Some(m)) =>
              key match {
                case k if k == FactKeys.Value || k == m =>
                  got(FactKeys.Value)(v => s"${who(id)} has bridge measure $m $v$w.")
                case FactKeys.Degree =>
                  got(FactKeys.Degree)(v =>
                    s"${who(id)} has direct degree $v (direct coauthors, not a bridge measure)$w."
                  )
                case FactKeys.Rank =>
                  got(FactKeys.Rank)(v =>
                    s"${who(id)} is at position $v of the returned $m bridge ranking$w."
                  )
                case "crossCommunityDegree" =>
                  got(key)(v =>
                    s"${who(id)} has $v coauthors outside their own community (cross-community degree)$w."
                  )
                case "distinctCommunitiesConnected" =>
                  got(key)(v => s"The coauthors of ${who(id)} belong to $v other communities$w.")
                case "participationCoefficient" =>
                  got(key)(v => s"${who(id)} has participation coefficient $v$w.")
                case _ => none("this key")
              }
            case _ => none("this record")
          }
        case FactKind.ComponentMembership =>
          (r, f.id(FactKeys.Component)) match {
            case (Some(id), Some(c)) =>
              key match {
                case FactKeys.Size =>
                  got(key)(v => s"Connected component $c of ${who(id)} has $v researchers$w.")
                case FactKeys.EdgeCount =>
                  got(key)(v => s"Connected component $c of ${who(id)} has $v coauthor edges$w.")
                case "isLargest" =>
                  f.number(key) match {
                    case Some(1.0) =>
                      Right(s"Connected component $c of ${who(id)} is the largest component$w.")
                    case Some(0.0) =>
                      Right(s"Connected component $c of ${who(id)} is not the largest component$w.")
                    case _ => none("this flag")
                  }
                case _ => none("this key")
              }
            case _ => none("this record")
          }
        case FactKind.ComponentWindowSummary =>
          key match {
            case "researcherCount" =>
              got(key)(v => s"The coauthorship graph has $v researchers$w.")
            case "componentCount" =>
              got(key)(v => s"The coauthorship graph has $v connected components$w.")
            case "largestComponentSize" =>
              got(key)(v => s"The largest connected component has $v researchers$w.")
            case "largestComponentFraction" =>
              got(key)(v =>
                s"The largest connected component holds a fraction $v of the researchers$w."
              )
            case "singletonCount" =>
              got(key)(v => s"$v connected components consist of a single researcher$w.")
            case _ => none("this key")
          }
        case FactKind.CommunitySummary =>
          f.id(FactKeys.Community) match {
            case Some(c) =>
              key match {
                case FactKeys.Size => got(key)(v => s"Community $c has $v members$w.")
                case "internalEdgeCount" =>
                  got(key)(v => s"Community $c has $v coauthor edges inside it$w.")
                case "internalWeight" =>
                  got(key)(v => s"Community $c has internal edge weight $v$w.")
                case "crossCommunityEdgeCount" =>
                  got(key)(v => s"Community $c has $v coauthor edges to other communities$w.")
                case "crossCommunityWeight" =>
                  got(key)(v => s"Community $c has cross-community edge weight $v$w.")
                case _ => none("this key")
              }
            case None => none("this record")
          }
        case FactKind.CommunityTie =>
          (f.id(FactKeys.Community), f.id(FactKeys.Neighbour)) match {
            case (Some(c), Some(nb)) =>
              key match {
                case "coauthorEdgeCount" =>
                  got(key)(v => s"Community $c has $v coauthor edges with community $nb$w.")
                case "totalJointPublications" =>
                  got(key)(v =>
                    s"The coauthor edges between community $c and community $nb carry $v joint publications$w."
                  )
                case "boundaryResearchers" =>
                  got(key)(v =>
                    s"Community $c has $v researchers with a coauthor in community $nb$w."
                  )
                case "neighbourBoundaryResearchers" =>
                  got(key)(v =>
                    s"Community $nb has $v researchers with a coauthor in community $c$w."
                  )
                case _ => none("this key")
              }
            case _ => none("this record")
          }
        case FactKind.CommunityMembers =>
          f.id(FactKeys.Community) match {
            case Some(c) =>
              key match {
                case FactKeys.MemberCount =>
                  got(key)(v =>
                    s"The member list of community $c returned $v researchers$w" +
                      (if (f.number("truncated").contains(1.0))
                         " (a bounded list; the community has more)."
                       else ".")
                  )
                case "truncated" =>
                  f.number(key) match {
                    case Some(1.0) =>
                      Right(
                        s"The member list of community $c is bounded; the community has more members$w."
                      )
                    case Some(0.0) => Right(s"The member list of community $c is complete$w.")
                    case _ => none("this flag")
                  }
                case _ => none("this key")
              }
            case None => none("this record")
          }
        case FactKind.DirectTie | FactKind.PathHop =>
          (r, rb) match {
            case (Some(x), Some(y)) =>
              key match {
                case FactKeys.JointPublications =>
                  got(key)(v => s"${who(x)} and ${who(y)} have $v joint publications$w.")
                case FactKeys.FirstYear =>
                  got(key)(v => s"${who(x)} and ${who(y)} first published together in $v.")
                case FactKeys.LastYear =>
                  got(key)(v => s"${who(x)} and ${who(y)} last published together in $v.")
                case _ => none("this key")
              }
            case _ => none("this record")
          }
        case FactKind.NoDirectTie =>
          (r, rb) match {
            case (Some(x), Some(y)) if key == FactKeys.JointPublications =>
              Right(s"No coauthorship edge links ${who(x)} and ${who(y)}$w.")
            case _ => none("this key")
          }
        case FactKind.Path =>
          (r, rb) match {
            case (Some(x), Some(y)) =>
              key match {
                case FactKeys.Hops =>
                  got(key)(v =>
                    s"The shortest coauthorship path from ${who(x)} to ${who(y)} has $v hop(s)$w: " +
                      f.list(FactKeys.Nodes).map(who).mkString(" -> ") + "."
                  )
                case FactKeys.MaxHops =>
                  got(key)(v =>
                    s"The path search from ${who(x)} to ${who(y)} was bounded at $v hops$w."
                  )
                case _ => none("this key")
              }
            case _ => none("this record")
          }
        case FactKind.NoPath =>
          (r, rb) match {
            case (Some(x), Some(y)) if key == FactKeys.MaxHops =>
              got(key)(v =>
                s"No coauthorship path of at most $v hops links ${who(x)} and ${who(y)}$w."
              )
            case _ => none("this key")
          }
        case FactKind.ResearcherIdentity =>
          (r, f.text(FactKeys.DisplayName)) match {
            case (Some(id), Some(name)) =>
              val label = shownName(name).fold(s"researcher $id")(x => s"$x ($id)")
              key match {
                case FactKeys.IdentityConfidence =>
                  got(key)(v =>
                    s"$label has identity confidence $v, an uncalibrated score, not a probability."
                  )
                case "nameSimilarity" =>
                  got(key)(v => s"The question's name matched $label with name similarity $v.")
                case "candidateCount" =>
                  got(key)(v =>
                    s"The question's name had $v candidate(s) above the similarity floor."
                  )
                case _ => none("this key")
              }
            case _ => none("this record")
          }
        case FactKind.TemporalDelta =>
          (r, f.id(FactKeys.PreviousWindow), f.id(FactKeys.NextWindow)) match {
            case (Some(id), Some(p), Some(nx)) =>
              key match {
                case "componentSizePrevious" =>
                  got(key)(v =>
                    s"${who(id)} was in a connected component of $v researchers in window $p."
                  )
                case "componentSizeNext" =>
                  got(key)(v =>
                    s"${who(id)} was in a connected component of $v researchers in window $nx."
                  )
                case k if DeltaPhrases.contains(k) =>
                  f.number(k)
                    .fold(none(s"the missing value $k"))(v =>
                      Right(
                        s"From window $p to window $nx, the ${DeltaPhrases(k)} of ${who(id)} changed by ${signed(v)}."
                      )
                    )
                case _ => none("this key")
              }
            case _ => none("this record")
          }
      }
    }

    val text: Either[String, String] = a.kind match {
      case ClaimCheckKind.ResearcherIdentity =>
        (f.fact, r, f.text(FactKeys.DisplayName)) match {
          case (FactKind.ResearcherIdentity, Some(id), Some(name)) =>
            val policy = f.text(FactKeys.IdentityPolicy).fold("")(p => s" under identity policy $p")
            val confidence = n(FactKeys.IdentityConfidence).fold("")(c =>
              s"; its identity confidence $c is an uncalibrated score, not a probability"
            )
            // Review #3 N3: a name that is not displayable is not written.
            val subject = shownName(name).getOrElse("The question's name")
            Right(s"$subject is resolved to researcher $id$policy$confidence.")
          case _ => none("an identity statement")
        }

      case ClaimCheckKind.CoauthorCount =>
        number(CollaborationMetric.DistinctCoauthorCount.wire)

      case ClaimCheckKind.TeamSize =>
        (f.text(FactKeys.Metric), r) match {
          case (Some(m), Some(id))
              if a.field.contains("largestTeamSize") &&
                m == CollaborationMetric.MaximumCoauthorsOnOnePaper.wire =>
            f.number(FactKeys.Value)
              .fold(none("the missing value"))(v =>
                // Review #3 N5: 0 means no works or only single-author works, so no team size
                // is stated for it.
                if (v == 0.0)
                  Right(
                    s"${who(id)} has no coauthor on any paper$w (MAXIMUM_COAUTHORS_ON_ONE_PAPER 0: no works, or only single-author works)."
                  )
                else
                  Right(
                    s"The largest author team of ${who(id)} has ${fmt(v + 1.0)} members (MAXIMUM_COAUTHORS_ON_ONE_PAPER ${fmt(v)})$w."
                  )
              )
          case (Some(m), _) => number(m)
          case _ => none("a team-size statement")
        }

      case ClaimCheckKind.PathHop =>
        (a.subjectId, a.objectId, r, rb) match {
          case (Some(s), Some(o), Some(x), Some(y)) =>
            f.fact match {
              case FactKind.Path =>
                val nodes = f.list(FactKeys.Nodes)
                nodes.zip(nodes.drop(1)).find((p, q) => Set(p, q) == Set(s, o)) match {
                  case Some((p, q)) =>
                    Right(
                      s"${who(p)} and ${who(q)} are consecutive on the shortest coauthorship path from ${who(x)} to ${who(y)}$w."
                    )
                  case None => none("this hop")
                }
              case FactKind.DirectTie =>
                Right(s"${who(x)} and ${who(y)} share a coauthorship edge$w.$works")
              case FactKind.PathHop =>
                Right(
                  s"${who(x)} and ${who(y)} are joined by a coauthorship edge of the path$w.$works"
                )
              case _ => none("a path hop")
            }
          case _ => none("a path hop")
        }

      case ClaimCheckKind.Community =>
        a.field match {
          case None =>
            (f.fact, r, a.subjectId) match {
              case (FactKind.BridgeValue, Some(id), _) =>
                f.id(FactKeys.Community)
                  .fold(none("a membership"))(c => Right(s"${who(id)} belongs to community $c$w."))
              case (FactKind.ComponentMembership, Some(id), _) =>
                f.id(FactKeys.Component)
                  .fold(none("a membership"))(c =>
                    Right(s"${who(id)} belongs to connected component $c$w.")
                  )
              case (FactKind.CommunityMembers, _, Some(s)) =>
                (f.list(FactKeys.Members).find(_ == s), f.id(FactKeys.Community)) match {
                  case (Some(m), Some(c)) =>
                    Right(s"${who(m)} is listed among the members of community $c$w.")
                  case _ => none("a membership")
                }
              case _ => none("a membership")
            }
          case Some(k) => number(k)
        }

      case ClaimCheckKind.BridgeScore =>
        number(a.field.getOrElse(FactKeys.Value))

      case ClaimCheckKind.TimeWindow =>
        f.fact match {
          case FactKind.TemporalDelta =>
            (r, f.id(FactKeys.PreviousWindow), f.id(FactKeys.NextWindow)) match {
              case (Some(id), Some(p), Some(nx)) =>
                Right(s"${who(id)} is compared between window $p and window $nx.")
              case _ => none("a time window")
            }
          case _ =>
            val held =
              f.windowId.toVector ++ f.id(FactKeys.PreviousWindow) ++ f.id(FactKeys.NextWindow)
            held.find(x => a.windowId.contains(x)) match {
              case Some(x) =>
                Right(
                  s"The cited ${FactLabels.getOrElse(f.fact, "graph")} evidence holds for window $x."
                )
              case None => none("a time window")
            }
        }

      case ClaimCheckKind.NumericValue =>
        a.field.fold(none("a numeric statement with no key"))(number)

      case ClaimCheckKind.PublicationTitle => none("a publication title")
      case ClaimCheckKind.EvidenceExists => none("an existence check")
    }
    text.map { t =>
      val ids = people.result().distinct.flatMap(names.evidenceOf)
      // Only the template's own label is capitalised; a researcher name is never changed.
      val sentence = if (t.startsWith("researcher ")) "R" + t.drop(1) else t
      RenderedStatement(
        sentence,
        (evidenceId +: ids).distinct,
        substantive = isSubstantive(a.kind, f.fact)
      )
    }
  }

  /**
   * Human decision 11 (Phase 11 C3): whether a statement of `kind` about a fact of `fact` states a
   * collaboration fact. Identity statements, time-window statements and any statement about an
   * identity record (its similarity, candidate count or confidence) do not.
   */
  def isSubstantive(kind: ClaimCheckKind, fact: FactKind): Boolean =
    kind != ClaimCheckKind.ResearcherIdentity &&
      kind != ClaimCheckKind.TimeWindow &&
      kind != ClaimCheckKind.EvidenceExists &&
      fact != FactKind.ResearcherIdentity
}
