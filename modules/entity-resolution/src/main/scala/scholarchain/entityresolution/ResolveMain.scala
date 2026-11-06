package scholarchain.entityresolution

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Paths}
import java.time.Instant

import scholarchain.core.ids.RunIds
import scholarchain.core.model.{Provenance, SourceRef}
import scholarchain.entityresolution.features.{FeatureConfig, MentionView}
import scholarchain.entityresolution.io.{ApiSampleInput, CohortInput, Phase4Data, Phase4Inputs}
import scholarchain.entityresolution.matching.{
  AbstainStubModel,
  AdjudicationService,
  FileAdjudicationCache,
  InMemoryAdjudicationCache,
  JsonlSink,
  PolicyStore,
  ReplayOnlyModel,
  RuleOptions,
  ResolutionRun,
  RunContext
}
import scholarchain.entityresolution.review.Args

/**
 * Local, bounded resolution run over Phase 4 outputs.
 *
 * {{{
 * ResolveMain (works=<dir[,dir]> | cohort=<dblp-N.jsonl.gz> [samples=<datasets/samples>]) out=<dir>
 * [matches=<dir>] [conflicts=<dir>] [teams=<dir>]
 *   [pairs=<dir>] [adjudication=none|stub-abstain|replay] [cache=<dir>] [run=<run id>]
 *   [decided=<ISO instant>] [code=<revision>] [variant=default|noFC]
 * }}}
 *
 * Writes `decisions.jsonl` (core MatchDecision), `cluster-assignments.jsonl` (core
 * ClusterAssignment, one per mention), `oversize-blocks.jsonl`, `input-rejects.jsonl` and
 * `run-summary.json` (counters, policy version and digest). No network, no AWS, no real model.
 */
object ResolveMain {

  def main(argv: Array[String]): Unit = {
    val a = Args.parse(argv)
    def paths(k: String) =
      a.get(k).toVector.flatMap(_.split(",")).filter(_.nonEmpty).map(Paths.get(_))
    val out = Paths.get(Args.required(a, "out"))
    val variant = a.getOrElse("variant", "default")
    val (policy, ruleOptions) = variant match {
      case "default" => (PolicyStore.default, RuleOptions.Default)
      // Comparison run only: skips the F-C accepts (equal suffix-less DBLP labels). Not the default.
      case "noFC" =>
        (
          PolicyStore.default.copy(policyVersion = RuleOptions.NoFCPolicyVersion),
          RuleOptions.NoFC
        )
      case other => sys.error(s"variant must be default or noFC, got $other")
    }
    val cfg = FeatureConfig.default
    val data =
      if (a.contains("works") || a.contains("matches") || a.contains("conflicts"))
        Phase4Inputs.load(
          paths("works"),
          paths("matches"),
          paths("conflicts"),
          paths("teams"),
          paths("pairs")
        )
      else Phase4Data(Vector.empty, Vector.empty, Vector.empty, 0L, 0L, Vector.empty, Map.empty)
    val cohort = a.get("cohort").toVector.map(p => CohortInput.load(Paths.get(p)))
    val samples = a.get("samples").toVector.map(Paths.get(_)).flatMap { d =>
      ApiSampleInput
        .loadOpenAlex(d.resolve("openalex")) ++ ApiSampleInput.loadCrossref(d.resolve("crossref"))
    }
    val mentions =
      (data.works.flatMap(w => MentionView.fromWork(w)) ++ cohort.flatMap(_.mentions) ++ samples)
        .sortBy(_.mentionId)
    require(mentions.nonEmpty, "no mentions: give works=<dir> or cohort=<file>")
    val runId = a.getOrElse("run", RunIds.newRunId())
    val ctx = RunContext(
      runId,
      a.getOrElse("decided", Instant.now().toString.replaceAll("\\.[0-9]+Z$", "Z")),
      "er-resolve-v1",
      a.get("code")
    )
    val prov = Provenance
      .create(
        Vector[SourceRef](mentions.head.sourceRef),
        runId,
        "er.resolve-researcher",
        ctx.transformationVersion,
        ctx.codeVersion
      )
      .fold(e => sys.error(e.message), identity)
    val cache =
      a.get("cache")
        .map(d => new FileAdjudicationCache(Paths.get(d)))
        .getOrElse(new InMemoryAdjudicationCache)
    val adjudicator = a.getOrElse("adjudication", "stub-abstain") match {
      case "none" => None
      case "stub-abstain" =>
        Some(
          new AdjudicationService(
            policy,
            new AbstainStubModel(),
            cache,
            runId,
            ctx.transformationVersion,
            ctx.codeVersion
          )
        )
      case "replay" =>
        Some(
          new AdjudicationService(
            policy,
            new ReplayOnlyModel(a.getOrElse("model", "stub-abstain-v1")),
            cache,
            runId,
            ctx.transformationVersion,
            ctx.codeVersion
          )
        )
      case other => sys.error(s"adjudication must be none, stub-abstain or replay, got $other")
    }
    Files.createDirectories(out)
    val sink = new JsonlSink(out)
    val summary =
      try
        ResolutionRun.run(
          mentions,
          data.conflicts,
          policy,
          cfg,
          ctx,
          adjudicator,
          sink,
          prov,
          rules = ruleOptions
        )
      finally sink.close()
    Files.write(
      out.resolve("input-rejects.jsonl"),
      (data.rejects ++ cohort.flatMap(_.rejects))
        .map(r =>
          ujson.write(
            ujson.Obj(
              "lineNumber" -> r.lineNumber.toDouble,
              "reason" -> r.reason,
              "source" -> r.source
            ),
            sortKeys = true
          )
        )
        .mkString(
          "",
          "\n",
          if (data.rejects.isEmpty && cohort.forall(_.rejects.isEmpty)) "" else "\n"
        )
        .getBytes(UTF_8)
    )
    val adj = summary.adjudication
      .map(s =>
        ujson.Obj(
          "eligible" -> s.eligible,
          "sent" -> s.sent,
          "cappedOut" -> s.cappedOut,
          "requests" -> s.requests,
          "cacheHits" -> s.cacheHits,
          "modelCalls" -> s.modelCalls,
          "invalidOutput" -> s.invalidOutput,
          "accepted" -> s.accepted,
          "rejected" -> s.rejected,
          "abstained" -> s.abstained
        )
      )
      .getOrElse(ujson.Null)
    val doc = ujson.Obj(
      "command" -> ("ResolveMain " + argv.mkString(" ")),
      "runId" -> runId,
      "policyVersion" -> summary.policyVersion,
      "variant" -> variant,
      "ruleOptions" -> ujson.Obj(
        "excludeSuffixlessDblpLabelEqual" -> ruleOptions.excludeSuffixlessDblpLabelEqual
      ),
      "policyDigest" -> summary.policyDigest,
      "featureSetVersion" -> summary.featureSetVersion,
      "inputCounters" -> ujson.Obj.from(
        data.counters.toVector.sortBy(_._1).map((k, v) => k -> ujson.Num(v.toDouble))
      ),
      "counters" -> ujson.Obj.from(
        summary.counters.toVector.sortBy(_._1).map((k, v) => k -> ujson.Num(v.toDouble))
      ),
      "adjudication" -> adj
    )
    Files.write(
      out.resolve("run-summary.json"),
      ujson.write(doc, indent = 2, sortKeys = true).getBytes(UTF_8)
    )
    println(s"wrote decisions to $out")
  }
}
