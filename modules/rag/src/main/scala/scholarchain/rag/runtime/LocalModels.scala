package scholarchain.rag.runtime

import java.util.Locale

import scala.collection.mutable

import scholarchain.core.model.{ClaimCheckKind, CollaborationMetric, LlmModelRef, LlmProviderKind}
import scholarchain.core.ports.*

// Deterministic, local implementations of the core LlmPort (Phase 9 human decision 1). None of
// them calls a network or a hosted model. They live in rag MAIN, not in test, so that the services
// module can wire a local runtime and the test-engineer benchmark can run the whole workflow with
// no cloud. A hosted model is a later implementation of the same trait.

object LocalModels {

  /** Token counts are ESTIMATES for the local models: ceil(characters / 4). */
  def estimateTokens(text: String): Long = (Option(text).fold(0)(_.length).toLong + 3L) / 4L

  def completion(model: LlmModelRef, request: LlmRequest, text: String): LlmCompletion =
    LlmCompletion(
      model,
      text,
      LlmFinishReason.Completed,
      Some(estimateTokens(request.instructions) + estimateTokens(request.dataJson)),
      Some(estimateTokens(text)),
      0L
    )
}

/**
 * A scripted model: the output is a pure function of the request. For tests of malformed output,
 * refusal, retry and injection; `respond` may also return a model error.
 */
final class ScriptedLlmPort(val model: LlmModelRef, respond: LlmRequest => Either[LlmError, String])
    extends LlmPort {
  private val seen = mutable.ArrayBuffer.empty[LlmRequest]

  /** Every request this port received, in order. */
  def requests: Vector[LlmRequest] = synchronized(seen.toVector)

  def complete(request: LlmRequest): Either[LlmError, LlmCompletion] = {
    synchronized(seen += request)
    respond(request).map(LocalModels.completion(model, request, _))
  }
}

object ScriptedLlmPort {
  val DefaultModel: LlmModelRef = LlmModelRef("scripted", "v1", LlmProviderKind.LocalDeterministic)

  /** Answers attempt n of a prompt with the n-th output (the last one repeats). */
  def sequence(
      model: LlmModelRef,
      byPrompt: Map[String, Vector[String]],
      fallback: Option[LlmPort] = None
  ): ScriptedLlmPort =
    new ScriptedLlmPort(
      model,
      r =>
        byPrompt.get(r.promptName) match {
          case Some(outs) if outs.nonEmpty => Right(outs(math.min(r.attempt, outs.size) - 1))
          case _ =>
            fallback match {
              case Some(p) => p.complete(r).map(_.outputText)
              case None => Left(LlmError.of(retryable = false, s"no script for ${r.promptName}"))
            }
        }
    )
}

/**
 * A replay model: returns recorded outputs keyed by prompt name, prompt version, data hash and
 * attempt. A request with no recording is a FINAL error, never a guess.
 */
final class ReplayLlmPort(val model: LlmModelRef, recordings: Map[ReplayLlmPort.Key, String])
    extends LlmPort {
  def complete(request: LlmRequest): Either[LlmError, LlmCompletion] =
    recordings.get(ReplayLlmPort.keyOf(request)) match {
      case Some(text) => Right(LocalModels.completion(model, request, text))
      case None =>
        Left(
          LlmError.of(
            retryable = false,
            s"no recording for ${request.promptName} ${request.promptVersion} attempt ${request.attempt}"
          )
        )
    }
}

object ReplayLlmPort {
  final case class Key(promptName: String, promptVersion: String, dataHash: String, attempt: Int)
  def keyOf(r: LlmRequest): Key = Key(r.promptName, r.promptVersion, r.dataHash, r.attempt)
}

/** Records every completion of another port, for building a replay. */
final class RecordingLlmPort(underlying: LlmPort) extends LlmPort {
  private val log = mutable.LinkedHashMap.empty[ReplayLlmPort.Key, String]
  def model: LlmModelRef = underlying.model
  def recordings: Map[ReplayLlmPort.Key, String] = synchronized(log.toMap)
  def complete(request: LlmRequest): Either[LlmError, LlmCompletion] = {
    val out = underlying.complete(request)
    out.foreach(c => synchronized(log.update(ReplayLlmPort.keyOf(request), c.outputText)))
    out
  }
}

/**
 * A deterministic RULE model for the two runtime prompts, so the workflow and the benchmark run end
 * to end locally. It is a stand-in, not a language model, and its quality is not a measure of a
 * real model's:
 *
 *   - query-planner: keyword rules over the `question` data field. Researcher names are taken from
 *     double-quoted spans, or else from runs of two or more title-case words; years are four-digit
 *     numbers; community IDs are `cm:` tokens. It never reads anything but the data object.
 *   - answer-synthesis: one templated claim per evidence fact, with one assertion per number,
 *     identity, hop and window it writes, citing that fact's evidence ID. It never uses
 *     `semanticContext` for a claim.
 *
 * The instruction text is never parsed: the rules are code. Unknown prompts get a FINAL error.
 */
final class LocalRuleModel(val model: LlmModelRef = LocalRuleModel.DefaultModel) extends LlmPort {

  def complete(request: LlmRequest): Either[LlmError, LlmCompletion] =
    respond(request).map(LocalModels.completion(model, request, _))

  def respond(request: LlmRequest): Either[LlmError, String] =
    request.promptName match {
      case PromptRegistry.PlannerName => Right(ujson.write(LocalRuleModel.plan(request.data)))
      case PromptRegistry.SynthesisName =>
        Right(ujson.write(LocalRuleModel.synthesize(request.data)))
      case other =>
        Left(LlmError.of(retryable = false, s"the local rule model has no rules for $other"))
    }
}

object LocalRuleModel {
  val DefaultModel: LlmModelRef =
    LlmModelRef("local-rules", "v1", LlmProviderKind.LocalDeterministic)

  private val Stop = Set(
    "Who",
    "What",
    "Which",
    "How",
    "Did",
    "Does",
    "Do",
    "Has",
    "Have",
    "Is",
    "Are",
    "Was",
    "Were",
    "Between",
    "Show",
    "List",
    "Find",
    "Compare",
    "In",
    "Since",
    "The",
    "From",
    "Give",
    "Tell",
    "Rank",
    "Name",
    "Among",
    "For",
    "And",
    "Of",
    "With",
    "To",
    "A",
    "An"
  )

  private def strip(t: String): String =
    t.replaceAll("^[\\p{Punct}&&[^.'-]]+|[\\p{Punct}&&[^.'-]]+$", "").stripSuffix(".")

  /** Names: double-quoted spans, else runs of two or more capitalized words. */
  def names(question: String): Vector[String] = {
    val quoted = "\"([^\"]{2,200})\"".r.findAllMatchIn(question).map(_.group(1).trim).toVector
    if (quoted.nonEmpty) quoted.distinct.take(3)
    else {
      val tokens = question.split("\\s+").toVector.map(strip).filter(_.nonEmpty)
      val runs = mutable.ArrayBuffer.empty[Vector[String]]
      var cur = Vector.empty[String]
      tokens.foreach { t =>
        // Title-case words only (or an initial): an all-capitals token such as MATCH is not a name.
        if (t.head.isUpper && (t.length == 1 || t.drop(1).exists(_.isLower))) cur = cur :+ t
        else { if (cur.nonEmpty) runs += cur; cur = Vector.empty }
      }
      if (cur.nonEmpty) runs += cur
      runs.toVector
        .map(_.dropWhile(Stop.contains))
        .filter(_.size >= 2)
        .map(_.mkString(" "))
        .distinct
        .take(3)
    }
  }

  def years(question: String): Vector[Int] =
    "(?<![0-9])(19[0-9]{2}|20[0-9]{2}|2100)(?![0-9])".r.findAllIn(question).map(_.toInt).toVector

  def plan(data: ujson.Value): ujson.Obj = {
    val q = data.obj.get("question").flatMap(_.strOpt).getOrElse("")
    val l = q.toLowerCase(Locale.ROOT)
    def has(ws: String*) = ws.exists(l.contains)
    val ns = names(q)
    val ys = years(q).distinct.sorted
    val communityIds = "cm:[0-9a-f]{64}".r.findAllIn(q).toVector.distinct.take(3)
    val ops = Vector.newBuilder[String]
    val pathLike = has(
      "shortest path",
      "path between",
      "path from",
      "connected through",
      "degrees of separation",
      "chain of"
    )
    val directLike = has(
      "coauthored with",
      "co-authored with",
      "collaborated with",
      "collaborate with",
      "coauthor with",
      "worked with",
      "work together",
      "worked together",
      "published together",
      "direct collaboration",
      "ever collaborate"
    )
    val teamLike = has(
      "team size",
      "largest team",
      "biggest team",
      "team sizes",
      "coauthors on one paper",
      "largest author team"
    )
    val breadthLike = has(
      "most coauthors",
      "distinct coauthors",
      "most collaborators",
      "most distinct",
      "breadth",
      "coauthor count",
      "how many coauthors",
      "repeated collaboration",
      "strongest repeated",
      "intensity",
      "weighted degree",
      "most publications"
    )
    val bridgeLike =
      has("bridge", "broker", "connect communities", "across communities", "between communities")
    val communityLike = has("community", "communities", "cluster")
    val componentLike = has("component", "connected to the main", "giant component")
    val temporalLike =
      has("change", "changed", "over time", "grow", "grew", "evolve", "compared to")
    if (pathLike && ns.size == 2) ops += "SHORTEST_PATH"
    else if (directLike && ns.size == 2) ops += "DIRECT_COLLABORATION"
    if (teamLike) ops += "MAX_TEAM_SIZE"
    else if (breadthLike && !temporalLike) ops += "COAUTHOR_BREADTH"
    if (componentLike) ops += "COMPONENTS"
    if (bridgeLike) ops += "BRIDGE_RESEARCHERS"
    else if (communityLike) ops += "COMMUNITIES"
    if (temporalLike && ns.size == 1 && ys.size >= 2) ops += "TEMPORAL_CHANGE"
    if (has("topic")) ops += "TOPICS"
    if (has("institution", "university", "affiliation")) ops += "INSTITUTIONS"
    val built0 = ops.result().distinct.take(4)
    val built = if (built0.isEmpty && ns.nonEmpty) Vector("EVIDENCE_LOOKUP") else built0
    val metric =
      if (built.contains("MAX_TEAM_SIZE"))
        Some(
          if (has("average")) CollaborationMetric.AverageCoauthorsPerPaper
          else CollaborationMetric.MaximumCoauthorsOnOnePaper
        )
      else if (!built.contains("COAUTHOR_BREADTH")) None
      else if (has("repeated", "strongest", "intensity", "weighted"))
        Some(CollaborationMetric.WeightedDegree)
      else if (has("most publications")) Some(CollaborationMetric.PublicationCount)
      else Some(CollaborationMetric.DistinctCoauthorCount)
    val measure =
      if (!built.contains("BRIDGE_RESEARCHERS")) None
      else if (has("participation")) Some(BridgeRankingMeasure.ParticipationCoefficient)
      else if (has("cross-community", "cross community"))
        Some(BridgeRankingMeasure.CrossCommunityDegree)
      else if (has("communities connected", "how many communities"))
        Some(BridgeRankingMeasure.DistinctCommunitiesConnected)
      else if (has("betweenness")) Some(BridgeRankingMeasure.ApproximateBetweenness)
      else None
    val (from, to) =
      if (built.contains("TEMPORAL_CHANGE")) (ys.headOption, ys.lastOption)
      else if (has("since") && ys.nonEmpty) (Some(ys.head), None)
      else if (ys.size >= 2) (Some(ys.head), Some(ys.last))
      else if (ys.size == 1) (Some(ys.head), Some(ys.head))
      else (None, None)
    def opt(v: Option[String]): ujson.Value = v.fold[ujson.Value](ujson.Null)(ujson.Str(_))
    def optInt(v: Option[Int]): ujson.Value =
      v.fold[ujson.Value](ujson.Null)(x => ujson.Num(x.toDouble))
    val namesForOps =
      if (
        built.exists(o =>
          o == "COMMUNITIES" || o == "COMPONENTS" || o == "COAUTHOR_BREADTH" || o == "MAX_TEAM_SIZE" || o == "BRIDGE_RESEARCHERS" || o == "TEMPORAL_CHANGE"
        )
      ) ns.take(1)
      else ns
    ujson.Obj(
      "operations" -> ujson.Arr.from(built.map(ujson.Str(_))),
      "researcherNames" -> ujson.Arr.from(
        (if (built.exists(o => o == "SHORTEST_PATH" || o == "DIRECT_COLLABORATION")) ns.take(2)
         else namesForOps).map(ujson.Str(_))
      ),
      "communityIds" -> ujson.Arr.from(communityIds.map(ujson.Str(_))),
      "yearFrom" -> optInt(from),
      "yearTo" -> optInt(to),
      "rankingMetric" -> opt(metric.map(_.wire)),
      "bridgeMeasure" -> opt(measure.map(_.wire)),
      "topicTerms" -> ujson.Arr(),
      "institutionTerms" -> ujson.Arr(),
      "venueTerms" -> ujson.Arr(),
      "semanticContext" -> true
    )
  }

  // ---- synthesis rules --------------------------------------------------------------------------

  private def fmt(v: Double): String =
    if (v == math.rint(v) && math.abs(v) < 1e15) v.toLong.toString
    else java.lang.String.format(java.util.Locale.ROOT, "%.4f", Double.box(v))

  private def assertion(
      kind: ClaimCheckKind,
      ev: String,
      subject: Option[String] = None,
      obj: Option[String] = None,
      field: Option[String] = None,
      value: Option[Double] = None,
      text: Option[String] = None,
      window: Option[String] = None
  ): ujson.Obj = {
    def o(v: Option[String]): ujson.Value = v.fold[ujson.Value](ujson.Null)(ujson.Str(_))
    ujson.Obj(
      "kind" -> kind.wire,
      "evidenceId" -> ev,
      "subjectId" -> o(subject),
      "objectId" -> o(obj),
      "field" -> o(field),
      "value" -> value.fold[ujson.Value](ujson.Null)(ujson.Num(_)),
      "text" -> o(text),
      "windowId" -> o(window)
    )
  }

  private def claim(text: String, ev: String, assertions: Vector[ujson.Obj]): ujson.Obj =
    ujson.Obj(
      "text" -> text,
      "evidenceIds" -> ujson.Arr(ev),
      "assertions" -> ujson.Arr.from(assertions)
    )

  /** One claim for one fact, or None for a fact kind the rules do not phrase. */
  def claimFor(ev: String, f: GraphFact): Option[ujson.Obj] = {
    import ClaimCheckKind.*
    val w = f.windowId
    val r = f.id(FactKeys.Researcher)
    val rb = f.id(FactKeys.ResearcherB)
    def n(k: String) = f.number(k)
    f.fact match {
      case FactKind.ResearcherIdentity =>
        for (id <- r; name <- f.text(FactKeys.DisplayName))
          yield claim(
            s"The name resolved to researcher $name ($id) under identity policy ${f.text(FactKeys.IdentityPolicy).getOrElse("?")}; its identity confidence is an uncalibrated score, not a probability.",
            ev,
            Vector(assertion(ResearcherIdentity, ev, subject = Some(id), text = Some(name)))
          )
      case FactKind.MetricValue =>
        for (
          id <- r; m <- f.text(FactKeys.Metric); v <- n(FactKeys.Value); rank <- n(FactKeys.Rank)
        )
          yield {
            val kind =
              if (m == CollaborationMetric.DistinctCoauthorCount.wire) CoauthorCount
              else if (
                m == CollaborationMetric.MaximumCoauthorsOnOnePaper.wire || m == CollaborationMetric.AverageCoauthorsPerPaper.wire
              ) TeamSize
              else NumericValue
            claim(
              s"Researcher $id has $m = ${fmt(v)} in window ${w.getOrElse("?")} (position ${fmt(rank)} of the returned ranking).",
              ev,
              Vector(
                assertion(
                  kind,
                  ev,
                  subject = Some(id),
                  field = Some(m),
                  value = Some(v),
                  window = w
                ),
                assertion(
                  NumericValue,
                  ev,
                  subject = Some(id),
                  field = Some(FactKeys.Rank),
                  value = Some(rank)
                )
              )
            )
          }
      case FactKind.BridgeValue =>
        for (
          id <- r; m <- f.text(FactKeys.Measure); v <- n(FactKeys.Value); d <- n(FactKeys.Degree);
          rank <- n(FactKeys.Rank)
        )
          yield claim(
            s"Researcher $id has bridge measure $m = ${fmt(v)} (position ${fmt(rank)}) and direct degree ${fmt(d)} in window ${w.getOrElse("?")}; degree counts direct coauthors, the bridge measure counts ties across communities.",
            ev,
            Vector(
              assertion(
                BridgeScore,
                ev,
                subject = Some(id),
                field = Some(m),
                value = Some(v),
                window = w
              ),
              assertion(
                BridgeScore,
                ev,
                subject = Some(id),
                field = Some(FactKeys.Degree),
                value = Some(d)
              ),
              assertion(
                NumericValue,
                ev,
                subject = Some(id),
                field = Some(FactKeys.Rank),
                value = Some(rank)
              )
            )
          )
      case FactKind.ComponentMembership =>
        for (
          id <- r; c <- f.id(FactKeys.Component); s <- n(FactKeys.Size); e <- n(FactKeys.EdgeCount)
        )
          yield claim(
            s"Researcher $id belongs to connected component $c with ${fmt(s)} researchers and ${fmt(e)} edges in window ${w.getOrElse("?")}" +
              (if (n("isLargest").contains(1.0)) ", the largest component." else "."),
            ev,
            Vector(
              assertion(Community, ev, subject = Some(id), obj = Some(c), window = w),
              assertion(
                Community,
                ev,
                subject = Some(c),
                field = Some(FactKeys.Size),
                value = Some(s)
              ),
              assertion(
                Community,
                ev,
                subject = Some(c),
                field = Some(FactKeys.EdgeCount),
                value = Some(e)
              )
            ) ++
              // "the largest component" is ranking wording: it needs the stored flag (rule 6, F1).
              (if (n("isLargest").contains(1.0))
                 Vector(
                   assertion(
                     NumericValue,
                     ev,
                     subject = Some(c),
                     field = Some("isLargest"),
                     value = Some(1.0)
                   )
                 )
               else Vector.empty)
          )
      case FactKind.ComponentWindowSummary =>
        for (rc <- n("researcherCount"); cc <- n("componentCount"); ls <- n("largestComponentSize"))
          yield claim(
            s"In window ${w.getOrElse("?")}, ${fmt(rc)} researchers form ${fmt(cc)} connected components; the largest has ${fmt(ls)} researchers.",
            ev,
            Vector(
              assertion(
                NumericValue,
                ev,
                field = Some("researcherCount"),
                value = Some(rc),
                window = w
              ),
              assertion(NumericValue, ev, field = Some("componentCount"), value = Some(cc)),
              assertion(NumericValue, ev, field = Some("largestComponentSize"), value = Some(ls))
            )
          )
      case FactKind.CommunitySummary =>
        for (
          c <- f.id(FactKeys.Community); s <- n(FactKeys.Size); x <- n("crossCommunityEdgeCount")
        )
          yield claim(
            s"Community $c has ${fmt(s)} members and ${fmt(x)} cross-community edges in window ${w.getOrElse("?")}.",
            ev,
            Vector(
              assertion(
                Community,
                ev,
                subject = Some(c),
                field = Some(FactKeys.Size),
                value = Some(s),
                window = w
              ),
              assertion(
                Community,
                ev,
                subject = Some(c),
                field = Some("crossCommunityEdgeCount"),
                value = Some(x)
              )
            )
          )
      case FactKind.CommunityTie =>
        for (
          c <- f.id(FactKeys.Community); nb <- f.id(FactKeys.Neighbour);
          e <- n("coauthorEdgeCount"); j <- n("totalJointPublications")
        )
          yield claim(
            s"Community $c has ${fmt(e)} coauthor edges with community $nb, carrying ${fmt(j)} joint publications.",
            ev,
            Vector(
              assertion(
                Community,
                ev,
                subject = Some(c),
                obj = Some(nb),
                field = Some("coauthorEdgeCount"),
                value = Some(e)
              ),
              assertion(
                Community,
                ev,
                subject = Some(c),
                field = Some("totalJointPublications"),
                value = Some(j)
              )
            )
          )
      case FactKind.CommunityMembers =>
        for (c <- f.id(FactKeys.Community); k <- n(FactKeys.MemberCount))
          yield claim(
            s"The member list of community $c returned ${fmt(k)} researchers" +
              (if (n("truncated").contains(1.0)) " (a bounded list; the community has more)."
               else "."),
            ev,
            Vector(
              assertion(
                Community,
                ev,
                subject = Some(c),
                field = Some(FactKeys.MemberCount),
                value = Some(k)
              )
            )
          )
      case FactKind.DirectTie =>
        for (a <- r; b <- rb; j <- n(FactKeys.JointPublications))
          yield {
            val years = Vector(FactKeys.FirstYear, FactKeys.LastYear).flatMap(k => n(k).map(k -> _))
            val yearText = years match {
              case Vector((_, f), (_, l)) => s", first in ${fmt(f)} and last in ${fmt(l)}"
              case _ => ""
            }
            // The supporting works, as many as fit the claim text; no count is written, so the
            // text states no number that no assertion holds.
            val works = f
              .list(FactKeys.Works)
              .foldLeft(Vector.empty[String])((acc, x) =>
                if ((acc :+ x).map(_.length + 2).sum <= 240) acc :+ x else acc
              )
            val worksText =
              if (works.isEmpty) ""
              else
                s" Supporting works: ${works.mkString(", ")}" +
                  (if (works.size < f.list(FactKeys.Works).size) " and others." else ".")
            claim(
              s"Researchers $a and $b share a coauthorship edge with ${fmt(j)} joint publications in window ${w.getOrElse("?")}$yearText.$worksText",
              ev,
              Vector(
                assertion(PathHop, ev, subject = Some(a), obj = Some(b), window = w),
                assertion(
                  NumericValue,
                  ev,
                  subject = Some(a),
                  field = Some(FactKeys.JointPublications),
                  value = Some(j)
                )
              ) ++ years.map((k, y) =>
                assertion(NumericValue, ev, subject = Some(a), field = Some(k), value = Some(y))
              )
            )
          }
      case FactKind.NoDirectTie =>
        for (a <- r; b <- rb)
          yield claim(
            s"No coauthorship edge between $a and $b was found in window ${w.getOrElse("?")}.",
            ev,
            Vector(
              assertion(
                NumericValue,
                ev,
                subject = Some(a),
                field = Some(FactKeys.JointPublications),
                value = Some(0.0),
                window = w
              ),
              assertion(
                NumericValue,
                ev,
                subject = Some(b),
                field = Some(FactKeys.JointPublications),
                value = Some(0.0)
              )
            )
          )
      case FactKind.Path =>
        for (a <- r; b <- rb; h <- n(FactKeys.Hops))
          yield {
            val nodes = f.list(FactKeys.Nodes)
            claim(
              s"The shortest coauthorship path from $a to $b has ${fmt(h)} hop(s) in window ${w.getOrElse("?")}: ${nodes.mkString(" -> ")}.",
              ev,
              assertion(
                NumericValue,
                ev,
                subject = Some(a),
                field = Some(FactKeys.Hops),
                value = Some(h),
                window = w
              ) +:
                nodes
                  .zip(nodes.drop(1))
                  .map((x, y) => assertion(PathHop, ev, subject = Some(x), obj = Some(y)))
            )
          }
      case FactKind.PathHop =>
        for (a <- r; b <- rb)
          yield claim(
            s"The hop $a - $b is a coauthorship edge" + n(FactKeys.JointPublications).fold(".")(j =>
              s" with ${fmt(j)} joint publications."
            ),
            ev,
            assertion(PathHop, ev, subject = Some(a), obj = Some(b), window = w) +:
              n(FactKeys.JointPublications).toVector.map(j =>
                assertion(
                  NumericValue,
                  ev,
                  subject = Some(a),
                  field = Some(FactKeys.JointPublications),
                  value = Some(j)
                )
              )
          )
      case FactKind.NoPath =>
        for (a <- r; b <- rb; m <- n(FactKeys.MaxHops))
          yield claim(
            s"No coauthorship path of at most ${fmt(m)} hops links $a and $b in window ${w.getOrElse("?")}.",
            ev,
            Vector(
              assertion(
                NumericValue,
                ev,
                subject = Some(a),
                field = Some(FactKeys.MaxHops),
                value = Some(m),
                window = w
              ),
              assertion(
                NumericValue,
                ev,
                subject = Some(b),
                field = Some(FactKeys.MaxHops),
                value = Some(m)
              )
            )
          )
      case FactKind.TemporalDelta =>
        for (id <- r; p <- f.id(FactKeys.PreviousWindow); nx <- f.id(FactKeys.NextWindow))
          yield {
            val deltas = f.numbers.toVector.sortBy(_._1)
            claim(
              s"Between $p and $nx, researcher $id: " + (if (deltas.isEmpty)
                                                           s"presence ${f.text(FactKeys.Presence).getOrElse("?")}, no deltas stored."
                                                         else
                                                           deltas
                                                             .map((k, v) => s"$k ${fmt(v)}")
                                                             .mkString(", ") + "."),
              ev,
              assertion(TimeWindow, ev, window = Some(p)) +:
                deltas.map((k, v) =>
                  assertion(NumericValue, ev, subject = Some(id), field = Some(k), value = Some(v))
                )
            )
          }
    }
  }

  def synthesize(data: ujson.Value): ujson.Obj = {
    val evidence = data.obj.get("evidence").flatMap(_.arrOpt).getOrElse(mutable.ArrayBuffer.empty)
    val claims = evidence.toVector.flatMap { e =>
      for {
        ev <- e.obj.get("evidenceId").flatMap(_.strOpt)
        fact <- e.obj
          .get("fact")
          .flatMap(f => scholarchain.core.json.Json.decode[GraphFact](ujson.write(f)).toOption)
        c <- claimFor(ev, fact)
      } yield c
    }
    ujson.Obj("claims" -> ujson.Arr.from(claims.take(12)))
  }
}
