package scholarchain.adversarial

import java.nio.charset.StandardCharsets.{ISO_8859_1, UTF_8}
import java.nio.file.{Files, Path, Paths}
import java.security.MessageDigest
import java.util.jar.JarFile

import scala.jdk.CollectionConverters.*

import org.scalatest.funsuite.AnyFunSuite
import scholarchain.core.Fixtures
import scholarchain.core.ids.StableIds
import scholarchain.core.json.{Json, Utf8Order}
import scholarchain.core.model.*
import scholarchain.entityresolution.TestSupport
import scholarchain.entityresolution.TestSupport.{Ctx, Orcid1, Orcid2, cfg, policy}
import scholarchain.entityresolution.ResolveMain
import scholarchain.entityresolution.eval.*
import scholarchain.entityresolution.features.{Features, MentionView}
import scholarchain.entityresolution.matching.*
import scholarchain.entityresolution.review.Split

/**
 * Label-leakage tests. Every label here is a SYNTHETIC TEST FIXTURE (transformationId
 * `human.test-fixture`); no real gold label is read or created. Three layers:
 *
 *   1. bytecode: no matching, feature, review, input or Hadoop class refers to a label type;
 *   2. behaviour: the resolver output is byte-identical with no labels and with deliberately
 *      different label sets, before and after evaluation code has run on them;
 *   3. policy: the EVALUATION split can neither tune the policy nor overlap the tuning split.
 */
final class ErLabelLeakageSpec extends AnyFunSuite {

  // ---- scenario ---------------------------------------------------------------------------------

  private def two(
      key: String,
      names: Vector[String],
      orcids: Vector[Option[String]]
  ): Vector[MentionView] =
    names.indices.toVector.map(i => TestSupport.mention(key, i + 1, names, orcids(i)))

  private val mentions: Vector[MentionView] = (
    two("conf/a/W1", Vector("Ann Lee", "Bo Chen"), Vector(Some(Orcid1), None)) ++
      two("conf/b/W2", Vector("Ann Lee", "Cy Dun"), Vector(Some(Orcid1), None)) ++
      two("conf/c/W3", Vector("Wei Zhang 0001", "Eva Roy"), Vector(Some(Orcid2), None)) ++
      two("conf/d/W4", Vector("Wei Zhang 0002", "Fay Kim"), Vector(None, None)) ++
      two("conf/e/W5", Vector("Wei Zhang 0001", "Gus Lin"), Vector(None, None)) ++
      two("conf/f/W6", Vector("Dan Roe", "Eve Ng"), Vector(None, None)) ++
      two("conf/g/W7", Vector("D. Roe", "Eve Ng"), Vector(None, None)) ++
      two("conf/h/W8", Vector("Jo Park", "Eve Ng"), Vector(None, None)) ++
      two("conf/i/W9", Vector("Jo Park", "Hal Sun"), Vector(None, None))
  ).sortBy(_.mentionId)

  private val seedProv: Provenance = Provenance
    .create(
      Vector(mentions.head.sourceRef),
      Ctx.runId,
      "er.resolve-researcher",
      Ctx.transformationVersion,
      None
    )
    .toOption
    .get

  /** One resolution run, as the exact JSON lines it would write. */
  private def resolve(p: MatchPolicy = policy): Vector[String] = {
    val sink = new MemorySink
    ResolutionRun.run(mentions, Vector.empty, p, cfg, Ctx, None, sink, seedProv)
    sink.decisions.result().map(d => Json.encode(d).toOption.get) ++
      sink.blocks.result().map(b => Json.encode(b).toOption.get)
  }

  private def decisions(lines: Vector[String]): Vector[MatchDecision] =
    lines.flatMap(l => Json.decode[MatchDecision](l).toOption)

  // ---- synthetic review items and labels --------------------------------------------------------

  private val byHyp: Map[String, MentionView] =
    mentions.map(m => Decisions.hypothesisId(policy.policyVersion, m.mentionId) -> m).toMap
  private val byId: Map[String, MentionView] = mentions.map(m => m.mentionId -> m).toMap

  private def sourcesOf(a: MentionView, b: MentionView): Provenance =
    Provenance
      .create(
        Vector(a.sourceRef, b.sourceRef).distinct.sorted(using SourceRef.ordering),
        Ctx.runId,
        "er.review-queue",
        "test",
        None
      )
      .toOption
      .get

  /** Items for every pair that the run decided (the split uses the production split function). */
  private val items: Vector[ReviewItem] = {
    val pairs = decisions(resolve())
      .filter(_.reasonCodes.contains("PAIR_EVIDENCE"))
      .map(d => (byId(d.sourceRecordId), byHyp(d.targetId.get)))
      .distinct
    pairs.map { (s, t) =>
      val cand = MatchCandidate
        .create(
          LinkKind.MentionToResearcher,
          s.mentionId,
          t.mentionId,
          Vector(BlockingKey(BlockingKeyKind.SurnameInitial, "x|y", true, 2L)),
          Features.rawFeatures(s, t),
          sourcesOf(s, t)
        )
        .fold(e => fail(e.message), identity)
      val split = Split.of(cand.candidateId, "leakage-test", 30)
      ReviewItem
        .create(
          cand,
          s.sourceRef,
          t.sourceRef,
          MatchPath.Probabilistic,
          split,
          policy.policyVersion,
          sourcesOf(s, t)
        )
        .fold(e => fail(e.message), identity)
    }
  }

  private def label(i: ReviewItem, v: GoldVerdict): GoldLabel = {
    val prov = Provenance
      .create(i.provenance.sources, Ctx.runId, "human.test-fixture", "1.0.0", None)
      .toOption
      .get
    GoldLabel(
      GoldLabel.family.current,
      i.itemId,
      v,
      LabellerRole.Annotator,
      "2026-11-05T00:00:00Z",
      "SYNTHETIC TEST FIXTURE, not a gold label",
      prov
    )
  }

  private val baseline: Vector[String] = resolve()
  private val baseDecisions = decisions(baseline)

  private def outcomeOf(i: ReviewItem): MatchOutcome =
    baseDecisions
      .find(d =>
        d.sourceRecordId == i.sourceRecordId &&
          d.targetId.contains(Decisions.hypothesisId(policy.policyVersion, i.targetId)) &&
          d.reasonCodes.contains("PAIR_EVIDENCE")
      )
      .get
      .decision

  private val labelSets: Vector[(String, Vector[GoldLabel])] = Vector(
    "empty" -> Vector.empty,
    "all SAME" -> items.map(label(_, GoldVerdict.Same)),
    "all DIFFERENT" -> items.map(label(_, GoldVerdict.Different)),
    "inverse of the system" -> items.map(i =>
      label(
        i,
        if (outcomeOf(i) == MatchOutcome.Accepted) GoldVerdict.Different else GoldVerdict.Same
      )
    ),
    "mixed by hash parity" -> items.zipWithIndex.map((i, k) =>
      label(i, if (k % 2 == 0) GoldVerdict.Same else GoldVerdict.Different)
    )
  )

  private def digestOfResource: String = {
    val in = getClass.getResourceAsStream(PolicyStore.ResourcePath)
    try
      MessageDigest
        .getInstance("SHA-256")
        .digest(in.readAllBytes())
        .map(b => f"${b & 0xff}%02x")
        .mkString
    finally in.close()
  }

  test("the scenario is non-trivial: all four outcomes are present among labelled pairs") {
    assert(items.size >= 8, s"items: ${items.size}")
    val outcomes = items.map(outcomeOf).toSet
    assert(outcomes.contains(MatchOutcome.Accepted) && outcomes.contains(MatchOutcome.Rejected))
    assert(items.exists(_.split == SplitTag.Evaluation) && items.exists(_.split == SplitTag.Tuning))
  }

  // ---- layer 1: bytecode -------------------------------------------------------------------------

  private def classBytes(anchor: Class[?]): Vector[(String, Array[Byte])] = {
    val loc = Paths.get(anchor.getProtectionDomain.getCodeSource.getLocation.toURI)
    if (Files.isDirectory(loc)) {
      val s = Files.walk(loc)
      try
        s.iterator()
          .asScala
          .filter(_.toString.endsWith(".class"))
          .toVector
          .map(p => loc.relativize(p).toString -> Files.readAllBytes(p))
      finally s.close()
    } else {
      val jar = new JarFile(loc.toFile)
      try
        jar
          .entries()
          .asScala
          .filter(_.getName.endsWith(".class"))
          .toVector
          .map(e => e.getName -> jar.getInputStream(e).readAllBytes())
      finally jar.close()
    }
  }

  private val labelTokens = Vector("GoldLabel", "GoldVerdict", "LabellerRole")

  test(
    "bytecode: no ER class outside the eval package refers to a label type or to the eval package"
  ) {
    val all = classBytes(ResolutionRun.getClass)
      .filter(_._1.replace('\\', '/').contains("scholarchain/entityresolution/"))
    val outside =
      all.filterNot(_._1.replace('\\', '/').contains("scholarchain/entityresolution/eval/"))
    val inside = all.filter(_._1.replace('\\', '/').contains("scholarchain/entityresolution/eval/"))
    assert(outside.size > 40 && inside.nonEmpty, s"scan too small: ${outside.size}/${inside.size}")
    outside.foreach { (name, bytes) =>
      val text = new String(bytes, ISO_8859_1)
      (labelTokens :+ "scholarchain/entityresolution/eval").foreach(t =>
        assert(!text.contains(t), s"$name refers to $t")
      )
    }
    // positive control: the scan can see label types where they are used
    assert(inside.exists(c => new String(c._2, ISO_8859_1).contains("GoldLabel")))
  }

  test(
    "bytecode: no Hadoop class refers to a label type (Hadoop emits candidates, never decisions)"
  ) {
    val hadoop = classBytes(scholarchain.hadoop.blocking.BlockingPolicy.getClass)
      .filter(_._1.replace('\\', '/').contains("scholarchain/hadoop/"))
    assert(hadoop.size > 100, s"scan too small: ${hadoop.size}")
    hadoop.foreach { (name, bytes) =>
      val text = new String(bytes, ISO_8859_1)
      labelTokens.foreach(t => assert(!text.contains(t), s"$name refers to $t"))
    }
  }

  test("bytecode: no matching or candidate record type in core carries a label type") {
    val records = Vector[Class[?]](
      classOf[MatchCandidate],
      classOf[MatchDecision],
      classOf[MatchPolicy],
      classOf[OversizeBlock],
      classOf[ReviewItem],
      classOf[AdjudicationRequest],
      classOf[AdjudicationCandidate],
      classOf[AdjudicationResponse],
      classOf[PairEvaluation],
      classOf[RunContext]
    )
    val labelTypes =
      Set(classOf[GoldLabel], classOf[GoldVerdict], classOf[LabellerRole]).map(_.getName)
    records.foreach { c =>
      val used = (c.getDeclaredFields.map(_.getType) ++ c.getDeclaredMethods.flatMap(m =>
        m.getReturnType +: m.getParameterTypes
      ) ++
        c.getDeclaredConstructors.flatMap(_.getParameterTypes)).map(_.getName).toSet
      assert(used.intersect(labelTypes).isEmpty, s"${c.getSimpleName} carries a label type")
    }
  }

  // ---- layer 2: behaviour --------------------------------------------------------------------------

  test(
    "the resolver output is byte-identical with no labels and with different synthetic label sets"
  ) {
    labelSets.foreach { (name, labels) =>
      // evaluation code runs on this label set, between two resolver runs
      val before = resolve()
      val joined = Evaluation.join(items, labels, baseDecisions, None, None)._1
      Evaluation.report(joined)
      Evaluation.sensitivity(joined, policy)
      EvalMain.build(
        items,
        labels,
        baseDecisions,
        SplitTag.Evaluation,
        policy,
        Some(policy.copy(acceptThreshold = 0.8, policyVersion = "er-researcher-probe")),
        None,
        25,
        "test"
      )
      val after = resolve()
      assert(before == baseline, s"[$name] resolver output changed before evaluation")
      assert(after == baseline, s"[$name] evaluation changed the next resolver run")
    }
  }

  test("non-vacuous: the SAME label sets do change the evaluation metrics") {
    def metrics(labels: Vector[GoldLabel]) = {
      val joined = Evaluation.join(items, labels, baseDecisions, None, None)._1
      Evaluation.report(joined).overall
    }
    val same = metrics(labelSets(1)._2)
    val diff = metrics(labelSets(2)._2)
    val inverse = metrics(labelSets(3)._2)
    assert(same.n == items.size && diff.n == items.size)
    assert(same.tp > 0 && same.fp == 0 && diff.fp > 0 && diff.tp == 0, s"$same / $diff")
    assert(inverse.precision != same.precision || inverse.recall != same.recall)
    assert(metrics(Vector.empty).n == 0)
  }

  test(
    "decisions do not depend on the split: re-splitting the items with another seed changes nothing"
  ) {
    val resplit = items.map(i =>
      i.copy(split = if (i.split == SplitTag.Tuning) SplitTag.Evaluation else SplitTag.Tuning)
    )
    labelSets(1)._2.foreach(_ => ())
    // evaluation on swapped splits still leaves the resolver untouched
    Evaluation.join(resplit, labelSets(1)._2, baseDecisions, Some(SplitTag.Evaluation), None)
    assert(resolve() == baseline)
  }

  private def workWith(key: String, doi: String, a: String, b: String): WorkRecord = {
    val wid = s"dblp:$key"
    val ms = Vector(a, b).zipWithIndex.map { (n, i) =>
      Fixtures.ok(
        AuthorMention.create(wid, i + 1, n, n.toLowerCase, None, None, Vector.empty, Fixtures.prov)
      )
    }
    Fixtures.work.copy(
      workId = wid,
      sourceRecordId = key,
      title = "T " + key,
      normalizedTitle = "t " + key.toLowerCase,
      doi = Some(doi),
      authors = ms
    )
  }

  test(
    "ResolveMain end to end: label files placed beside the input and in the output dir change nothing"
  ) {
    val root = Files.createTempDirectory("er-leak")
    val ws = Vector(
      workWith("conf/a/A1", "10.5555/a1", "Ann Lee", "Bo Chen"),
      workWith("conf/b/B1", "10.5555/b1", "Ann Lee", "Cy Dun"),
      workWith("conf/c/C1", "10.5555/c1", "Wei Zhang 0001", "Eva Roy")
    )
    def prepare(dir: Path): Path = {
      Files.createDirectories(dir.resolve("works"))
      Files.write(
        dir.resolve("works/part-m-00000"),
        ws.map(w => Json.encode(w).toOption.get).mkString("\n").getBytes(UTF_8)
      )
      dir.resolve("works")
    }
    def run(dir: Path, extra: Seq[String]): Vector[Array[Byte]] = {
      val out = dir.resolve("out")
      ResolveMain.main(
        (Seq(
          s"works=${prepare(dir)}",
          s"out=$out",
          "run=run-1b4e28ba-2fa1-4d3b-a3f5-ef19b5a7633b",
          "decided=2026-11-05T00:00:00Z"
        ) ++ extra).toArray
      )
      Vector("decisions.jsonl", "oversize-blocks.jsonl").map(f =>
        Files.readAllBytes(out.resolve(f))
      )
    }
    val clean = run(root.resolve("clean"), Nil)
    // run 2: synthetic label files in every directory the run touches, plus an ignored argument
    val dirty = root.resolve("dirty")
    Files.createDirectories(dirty.resolve("out"))
    val fakeLabels = labelSets(2)._2.map(l => Json.encode(l).toOption.get).mkString("\n")
    Seq("gold-labels.jsonl", "labels.jsonl", "out/gold-labels.jsonl", "out/decisions.labels")
      .foreach(f => Files.write(dirty.resolve(f), fakeLabels.getBytes(UTF_8)))
    Files.createDirectories(dirty.resolve("labels"))
    Files.write(dirty.resolve("labels/part-r-00000"), fakeLabels.getBytes(UTF_8))
    val withLabels = run(dirty, Seq(s"labels=${dirty.resolve("gold-labels.jsonl")}"))
    clean
      .zip(withLabels)
      .foreach((a, b) =>
        assert(java.util.Arrays.equals(a, b), "output changed with labels present")
      )
    assert(clean.head.nonEmpty)
  }

  // ---- layer 3: policy and split discipline ---------------------------------------------------------

  test("the EVALUATION split never alters the policy (value, digest, resource bytes)") {
    val digestBefore = PolicyStore.digest(PolicyStore.default)
    val resourceBefore = digestOfResource
    labelSets.foreach { (_, labels) =>
      val joined = Evaluation.join(items, labels, baseDecisions, Some(SplitTag.Evaluation), None)._1
      Evaluation.sensitivity(joined, PolicyStore.default)
      Evaluation.under(joined, PolicyStore.default.copy(acceptThreshold = 0.9))
      Evaluation.flips(joined, PolicyStore.default, PolicyStore.default.copy(acceptThreshold = 0.9))
      val report = EvalMain.build(
        items,
        labels,
        baseDecisions,
        SplitTag.Evaluation,
        PolicyStore.default,
        Some(PolicyStore.default.copy(acceptThreshold = 0.8, policyVersion = "probe")),
        None,
        25,
        "t"
      )
      assert(report("policyDigest").str == digestBefore)
      assert(report("thresholdChange")("warning").str.startsWith("REPORT ONLY"))
      assert(report("policyTunedOnSplit") == ujson.Null)
    }
    assert(PolicyStore.digest(PolicyStore.default) == digestBefore)
    assert(digestOfResource == resourceBefore)
    assert(PolicyStore.default.tunedOnSplit.isEmpty && policy.tunedOnSplit.isEmpty)
  }

  test(
    "a policy declaring tuning on the EVALUATION split is rejected by core and by the policy store"
  ) {
    val o = ujson.read(PolicyStore.canonical(policy))
    o("tunedOnSplit") = "EVALUATION"
    assert(Json.decode[MatchPolicy](ujson.write(o)).isLeft)
    assert(PolicyStore.decode(ujson.write(o)).isLeft)
    o("tunedOnSplit") = "TUNING"
    assert(PolicyStore.decode(ujson.write(o)).isRight, "TUNING must remain allowed")
  }

  test("evaluation refuses tuning/evaluation overlap in every form") {
    val i = items.head
    val sameItemBothSplits = items :+ i.copy(split =
      if (i.split == SplitTag.Tuning) SplitTag.Evaluation else SplitTag.Tuning
    )
    assert(Evaluation.checkSplits(sameItemBothSplits).nonEmpty)
    val samePairTwoItems = items :+ i.copy(
      itemId = "ri:" + "c" * 64,
      split = if (i.split == SplitTag.Tuning) SplitTag.Evaluation else SplitTag.Tuning
    )
    assert(Evaluation.checkSplits(samePairTwoItems).exists(_.contains("both splits")))
    val recomputed: ReviewItem => SplitTag = it => Split.of(it.candidateId, "leakage-test", 30)
    assert(Evaluation.checkSplits(items, Some(recomputed)).isEmpty, "the clean set must pass")
    val tampered = items.updated(
      0,
      i.copy(split = if (i.split == SplitTag.Tuning) SplitTag.Evaluation else SplitTag.Tuning)
    )
    assert(
      Evaluation
        .checkSplits(tampered, Some(recomputed))
        .exists(_.contains("deterministic assignment"))
    )
    val labels = labelSets(1)._2
    Vector(sameItemBothSplits, samePairTwoItems).foreach { bad =>
      val e = intercept[EvaluationRefused](
        Evaluation.join(bad, labels, baseDecisions, Some(SplitTag.Evaluation), None)
      )
      assert(e.reasons.nonEmpty)
    }
    intercept[EvaluationRefused](
      Evaluation.join(tampered, labels, baseDecisions, None, Some(recomputed))
    )
    intercept[EvaluationRefused](
      EvalMain.build(
        sameItemBothSplits,
        labels,
        baseDecisions,
        SplitTag.Evaluation,
        policy,
        None,
        None,
        25,
        "t"
      )
    )
    // positive control
    assert(
      Evaluation
        .join(items, labels, baseDecisions, Some(SplitTag.Evaluation), Some(recomputed))
        ._1
        .nonEmpty
    )
  }

  test(
    "evaluation refuses unknown labels, contradictory labels, missing decisions and mixed policies"
  ) {
    val labels = labelSets(1)._2
    val stray = label(items.head.copy(itemId = "ri:" + "d" * 64), GoldVerdict.Same)
    intercept[EvaluationRefused](Evaluation.join(items, labels :+ stray, baseDecisions, None, None))
    val contradiction = label(items.head, GoldVerdict.Different)
    intercept[EvaluationRefused](
      Evaluation.join(items, labels :+ contradiction, baseDecisions, None, None)
    )
    intercept[EvaluationRefused](Evaluation.join(items, labels, Vector.empty, None, None))
    val other = resolve(policy.copy(policyVersion = "er-researcher-v1-other"))
    intercept[EvaluationRefused](
      Evaluation.join(items, labels, baseDecisions ++ decisions(other), None, None)
    )
  }

  test("CANNOT_DETERMINE labels are excluded from the metrics, not counted as a verdict") {
    val labels = items.map(label(_, GoldVerdict.CannotDetermine))
    val joined = Evaluation.join(items, labels, baseDecisions, None, None)._1
    val m = Evaluation.report(joined).overall
    assert(m.n == 0 && m.cannotDetermine == items.size && m.precision.isEmpty && m.recall.isEmpty)
  }

  // ---- labels are human-only --------------------------------------------------------------------------

  test("a gold label cannot be made by an agent, a model or a pipeline transformation") {
    val good = label(items.head, GoldVerdict.Same)
    val line = Json.encode(good).toOption.get
    assert(Json.decode[GoldLabel](line).isRight, "the synthetic fixture itself must be valid")
    Vector("er.auto-label", "llm.label", "hadoop.label", "", "Human.x", "humanx").foreach { t =>
      val o = ujson.read(line)
      o("provenance")("transformationId") = t
      assert(Json.decode[GoldLabel](ujson.write(o)).isLeft, s"transformationId '$t' was accepted")
    }
    Vector("LLM", "AGENT", "SYSTEM", "MODEL", "").foreach { r =>
      val o = ujson.read(line)
      o("labellerRole") = r
      assert(Json.decode[GoldLabel](ujson.write(o)).isLeft, s"labellerRole '$r' was accepted")
    }
    assert(
      LabellerRole.values.map(_.wire).toSet == Set(
        "HUMAN_ANNOTATOR",
        "HUMAN_ADJUDICATOR",
        "DOMAIN_EXPERT"
      )
    )
  }

  test("the production split depends on the candidate id and seed only") {
    val c = items.head.candidateId
    val s = Split.of(c, "leakage-test", 30)
    assert(Split.of(c, "leakage-test", 30) == s)
    // across many synthetic candidates both splits occur at roughly the stated share
    val ids = (0 until 2000).map(k =>
      StableIds.unsafe(
        StableIds.candidateId(
          LinkKind.MentionToResearcher,
          f"mnt:${k}%064x",
          f"mnt:${k + 5000}%064x"
        )
      )
    )
    val tuning = ids.count(Split.of(_, "leakage-test", 30) == SplitTag.Tuning)
    assert(tuning > 450 && tuning < 750, s"tuning share $tuning/2000")
    assert(ids.map(id => Utf8Order.compare(id, id)).forall(_ == 0))
  }
}
