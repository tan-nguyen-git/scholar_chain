package scholarchain.contracts

import java.nio.file.Files

import org.scalatest.funsuite.AnyFunSuite
import scholarchain.core.ids.{ExactIdentifiers, StableIds}
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.entityresolution.TestSupport
import scholarchain.entityresolution.TestSupport.{Ctx, Orcid1, Orcid2, Orcid3}
import scholarchain.entityresolution.features.{FeatureConfig, MentionView}
import scholarchain.entityresolution.matching.*

/**
 * Cross-module contract: every entity-resolution MatchDecision keeps provenance back to the run and
 * to the source records of the mentions it concerns, and the provenance survives JSON files.
 */
final class ErDecisionProvenanceContractSpec extends AnyFunSuite {

  private val policy = PolicyStore.default
  private val cfg = FeatureConfig.default

  private def two(
      key: String,
      names: Vector[String],
      orcids: Vector[Option[String]],
      source: SourceType = SourceType.Dblp,
      dataset: String = "dblp",
      venue: Option[String] = None
  ): Vector[MentionView] =
    names.indices.toVector.map { i =>
      TestSupport.mention(
        key,
        i + 1,
        names,
        orcids(i),
        source,
        dataset,
        venue = venue
      )
    }

  private val mentions: Vector[MentionView] =
    (two("conf/a/W1", Vector("Ann Lee", "Bo Chen"), Vector(Some(Orcid1), None)) ++
      two("conf/b/W2", Vector("Ann Lee", "Cy Dun"), Vector(Some(Orcid1), None)) ++
      two("conf/c/W3", Vector("Wei Zhang 0001", "Eva Roy"), Vector(Some(Orcid2), None)) ++
      two("conf/d/W4", Vector("Wei Zhang 0001", "Fay Kim"), Vector(Some(Orcid3), None)) ++
      two("conf/e/W5", Vector("Wei Zhang 0002", "Gus Lin"), Vector(None, None)) ++
      two("conf/f/W6", Vector("Dan Roe", "Eve Ng"), Vector(None, None)) ++
      two("conf/g/W7", Vector("D. Roe", "Eve Ng"), Vector(None, None))).sortBy(_.mentionId)

  private def run(adj: Option[AdjudicationService] = None): (Vector[MatchDecision], RunSummary) = {
    val sink = new MemorySink
    val prov = Provenance
      .create(
        Vector(mentions.head.sourceRef),
        Ctx.runId,
        "er.resolve-researcher",
        Ctx.transformationVersion,
        Ctx.codeVersion
      )
      .toOption
      .get
    val summary =
      ResolutionRun.run(mentions, Vector.empty, policy, cfg, Ctx, adj, sink, prov)
    (sink.decisions.result(), summary)
  }

  private val inputRefs: Set[SourceRef] = mentions.map(_.sourceRef).toSet
  private val byMention: Map[String, MentionView] = mentions.map(m => m.mentionId -> m).toMap

  /** Every researcher id a decision can target is a hypothesis id of some input mention. */
  private val hypothesis: Map[String, MentionView] =
    mentions.map(m => Decisions.hypothesisId(policy.policyVersion, m.mentionId) -> m).toMap

  private def check(d: MatchDecision): Unit = {
    val ctx = s"${d.decisionId} ${d.decision} ${d.rulesFired}"
    assert(d.runId == Ctx.runId && d.provenance.pipelineRunId == Ctx.runId, ctx)
    assert(d.policyVersion == policy.policyVersion, ctx)
    assert(d.provenance.transformationId.startsWith("er."), ctx)
    assert(d.provenance.transformationVersion == Ctx.transformationVersion, ctx)
    assert(d.provenance.sources.nonEmpty, s"no source records: $ctx")
    assert(d.provenance.sources.forall(inputRefs.contains), s"invented source: $ctx")
    assert(byMention.contains(d.sourceRecordId), s"unknown source mention: $ctx")
    assert(
      d.provenance.sources.contains(byMention(d.sourceRecordId).sourceRef),
      s"lost source: $ctx"
    )
    d.targetId.foreach { t =>
      val tm = hypothesis.get(t).orElse {
        // a merged cluster id (ORCID-based or anchored): its members' refs are in provenance
        None
      }
      tm.foreach(m =>
        if (d.reasonCodes.contains("PAIR_EVIDENCE"))
          assert(d.provenance.sources.contains(m.sourceRef), s"lost target source: $ctx")
      )
    }
    if (d.method == MatchMethod.LlmAdjudication) {
      assert(d.modelVersion.isDefined && d.promptVersion.isDefined, ctx)
    } else assert(d.modelVersion.isEmpty && d.promptVersion.isEmpty, ctx)
  }

  test("every decision of a full run keeps run id, policy version and source records") {
    val (ds, _) = run()
    assert(ds.nonEmpty)
    ds.foreach(check)
    assert(ds.map(_.decisionId).distinct.size == ds.size, "duplicate decision ids")
    // the scenario exercises every outcome family it claims to
    assert(ds.exists(_.decision == MatchOutcome.Accepted))
    assert(ds.exists(_.decision == MatchOutcome.Conflict))
    assert(ds.exists(_.decision == MatchOutcome.Rejected))
  }

  test("a pair decision's provenance lists BOTH mentions' source records") {
    val (ds, _) = run()
    val pairs = ds.filter(_.reasonCodes.contains("PAIR_EVIDENCE"))
    assert(pairs.nonEmpty)
    pairs.foreach { d =>
      val target = hypothesis(d.targetId.get)
      val expected = Set(byMention(d.sourceRecordId).sourceRef, target.sourceRef)
      assert(d.provenance.sources.toSet == expected, d.decisionId)
    }
  }

  test("a merged cluster's assignment decisions cite every member's source record") {
    val (ds, summary) = run()
    val assignments = ds.filter(_.reasonCodes.contains("CLUSTER_ASSIGNMENT"))
    assert(summary.clusters.clusters.exists(_.members.size > 1))
    assert(assignments.nonEmpty)
    val clusters = summary.clusters.clusters.filter(_.members.size > 1)
    assignments.foreach { d =>
      val c = clusters.find(_.members.exists(_.mentionId == d.sourceRecordId)).get
      assert(d.targetId.contains(c.researcherId))
      assert(d.provenance.sources.toSet == c.members.map(_.sourceRef).toSet, d.decisionId)
    }
  }

  test("transitive-contradiction conflicts keep both mentions' source records") {
    // A(ORCID x, label L), B(label L), C(ORCID y, label L): A-B and B-C accept, A-C conflicts
    val a = TestSupport.mention("conf/t/A", 1, Vector("Wei Zhang 0005", "Ann X"), Some(Orcid1))
    val b = TestSupport.mention("conf/t/B", 1, Vector("Wei Zhang 0005", "Bea Y"), None)
    val c = TestSupport.mention("conf/t/C", 1, Vector("Wei Zhang 0005", "Cal Z"), Some(Orcid2))
    val ms = Vector(a, b, c).sortBy(_.mentionId)
    val sink = new MemorySink
    val prov = Provenance
      .create(Vector(a.sourceRef), Ctx.runId, "er.resolve-researcher", "er-test-v1", None)
      .toOption
      .get
    ResolutionRun.run(ms, Vector.empty, policy, cfg, Ctx, None, sink, prov)
    val ds = sink.decisions.result()
    val transitive = ds.filter(_.reasonCodes.contains("TRANSITIVE_CONTRADICTION"))
    assert(transitive.nonEmpty)
    val refs = ms.map(m => m.mentionId -> m.sourceRef).toMap
    transitive.foreach { d =>
      assert(d.provenance.sources.contains(refs(d.sourceRecordId)))
      assert(d.provenance.pipelineRunId == Ctx.runId && d.decision == MatchOutcome.Conflict)
    }
  }

  test("provenance survives the JSONL file round trip of ResolutionRun (JsonlSink)") {
    val dir = Files.createTempDirectory("er-prov-contract")
    val sink = new JsonlSink(dir)
    val prov = Provenance
      .create(
        Vector(mentions.head.sourceRef),
        Ctx.runId,
        "er.resolve-researcher",
        "er-test-v1",
        None
      )
      .toOption
      .get
    try ResolutionRun.run(mentions, Vector.empty, policy, cfg, Ctx, None, sink, prov)
    finally sink.close()
    val (fresh, _) = run()
    val lines = Files.readAllLines(dir.resolve("decisions.jsonl")).toArray.toVector.map(_.toString)
    val decoded = lines.map(l => Json.decode[MatchDecision](l).fold(e => fail(e.message), identity))
    assert(decoded == fresh, "file round trip changed the decisions")
    decoded.foreach(check)
  }

  test("LLM-adjudicated decisions keep model and prompt versions plus provenance of the pair") {
    val a = mentions.find(_.rawName == "Dan Roe").get
    val b = mentions.find(_.rawName == "D. Roe").get
    val base =
      Resolver.evaluate(a, b, policy, scholarchain.entityresolution.features.NameStats.empty, cfg)
    // a constructed in-band evaluation (the point is the adjudication provenance, not the score)
    val e = base.copy(
      score = 0.55,
      outcome = MatchOutcome.Unresolved,
      method = MatchMethod.Probabilistic,
      path = MatchPath.Probabilistic,
      rulesFired = Vector("POLICY_SCORE_UNRESOLVED"),
      reasonCodes = Vector("SCORE_UNRESOLVED"),
      confidence = 0.55
    )
    val model = new ScriptedStubModel(
      Map(e.candidateId -> (AdjudicationVerdict.Accept, 0.9)),
      "contract-model-v1",
      "contract-prompt-v1"
    )
    val svc = new AdjudicationService(
      policy,
      model,
      new InMemoryAdjudicationCache,
      Ctx.runId,
      Ctx.transformationVersion,
      Ctx.codeVersion
    )
    val (out, stats) = svc.run(Vector(e))
    assert(stats.accepted == 1 && out.head.outcome == MatchOutcome.Accepted)
    val d = Decisions.pair(out.head, policy, Ctx)
    assert(d.method == MatchMethod.LlmAdjudication)
    assert(
      d.modelVersion.contains("contract-model-v1") && d.promptVersion.contains("contract-prompt-v1")
    )
    assert(d.provenance.sources.toSet == Set(a.sourceRef, b.sourceRef))
    assert(d.provenance.pipelineRunId == Ctx.runId)
    // the decision, not the model, names the target: it is the hypothesis id of the supplied pair
    assert(d.targetId.contains(Decisions.hypothesisId(policy.policyVersion, e.target.mentionId)))
  }

  test("J04 conflict decisions cite the conflict's own provenance and the run") {
    val m1 = TestSupport.mention("conf/j/A", 1, Vector("Ann Lee", "Bo Chen"), Some(Orcid1))
    val keys = Vector(
      ExactIdentifiers.indexKey(IdentifierScheme.Orcid, Orcid1).toOption.get,
      ExactIdentifiers.indexKey(IdentifierScheme.Orcid, Orcid2).toOption.get
    ).sorted
    val prov = Provenance
      .create(
        Vector(m1.sourceRef),
        "run-12345678-1234-4123-8123-123456789abc",
        "hadoop.exact-id-conflict",
        "1.0.0",
        None
      )
      .toOption
      .get
    val conflict = ExactIdentifierConflict.create(
      ConflictKind.OwnerMultipleValues,
      IdentifierScheme.Orcid,
      IdentifierOwnerKind.AuthorMention,
      keys,
      Vector(m1.mentionId),
      "mention carries two ORCIDs",
      prov
    )
    val c = conflict.fold(e => fail(e.message), identity)
    val d = Decisions.fromJ04Conflict(c, _ => None, policy, Ctx).getOrElse(fail("no decision"))
    assert(d.decision == MatchOutcome.Conflict && d.method == MatchMethod.ExactIdentifier)
    assert(d.provenance.sources.contains(m1.sourceRef))
    assert(d.runId == Ctx.runId && d.provenance.pipelineRunId == Ctx.runId)
    assert(StableIds.mentionId("dblp:conf/j/A", 1).toOption.contains(d.sourceRecordId))
  }

  test("a decision with its provenance stripped is rejected by core (provenance is mandatory)") {
    val (ds, _) = run()
    val line = Json.encode(ds.head).toOption.get
    def mutate(f: ujson.Obj => Unit): String = {
      val o = ujson.read(line).asInstanceOf[ujson.Obj]; f(o); ujson.write(o)
    }
    assert(Json.decode[MatchDecision](mutate(_.value.remove("provenance"))).isLeft)
    assert(Json.decode[MatchDecision](mutate(_("provenance")("sources") = ujson.Arr())).isLeft)
    assert(
      Json
        .decode[MatchDecision](mutate(_("runId") = "run-00000000-0000-4000-8000-000000000000"))
        .isLeft
    )
  }
}
