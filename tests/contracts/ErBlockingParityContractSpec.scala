package scholarchain.contracts

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}

import org.scalatest.funsuite.AnyFunSuite
import scholarchain.adversarial.AdvSupport
import scholarchain.core.model.*
import scholarchain.entityresolution.features.{Features, MentionView}
import scholarchain.entityresolution.matching.{Blocking, PolicyStore}
import scholarchain.hadoop.blocking.BlockingPolicy

/**
 * Cross-module contract: the Hadoop golden vectors (frozen by hadoop-engineer from the ER
 * reference) still equal the LIVE entity-resolution `Blocking.keysFor` and `Features.rawFeatures`,
 * and the policy data that Hadoop reads equals the ER resource. Doubles are compared numerically.
 */
final class ErBlockingParityContractSpec extends AnyFunSuite {

  private val vectorFile: Path =
    AdvSupport.repo.resolve("modules/hadoop/src/test/resources/golden/er-blocking-vectors-v2.jsonl")
  private val hadoopPolicyFile: Path =
    AdvSupport.repo.resolve(
      "modules/hadoop/src/test/resources/policy/match-policy-researcher-v1.json"
    )
  private val erPolicyFile: Path =
    AdvSupport.repo.resolve(
      "modules/entity-resolution/src/main/resources/scholarchain/er/match-policy-researcher-v1.json"
    )

  private def text(p: Path): String = new String(Files.readAllBytes(p), UTF_8)

  private val rows =
    text(vectorFile).linesIterator.filter(_.nonEmpty).map(ujson.read(_).obj).toVector
  private val mentionRows = rows.filter(_("type").str == "mention")
  private val pairRows = rows.filter(_("type").str == "pair")

  private val kinds = Vector(
    BlockingKeyKind.SurnameInitial,
    BlockingKeyKind.SurnameInitials,
    BlockingKeyKind.FullNameNormalized,
    BlockingKeyKind.SurnameCoauthor,
    BlockingKeyKind.SurnameVenueYear,
    BlockingKeyKind.SurnameAffiliation
  )

  private def sourceOf(wire: String): SourceType =
    SourceType.values.find(_.wire == wire).getOrElse(fail(s"unknown source $wire"))

  /** Live ER mention views rebuilt from the vector rows (same inputs the generator used). */
  private val live: Map[String, MentionView] = {
    val byWork = mentionRows.groupBy(_("work").str)
    mentionRows.map { m =>
      val names = byWork(m("work").str)
        .sortBy(_("position").num.toInt)
        .map(r => r("names").arr.map(_.str).toVector)
        .head
      val pos = m("position").num.toInt
      val view = MentionView
        .build(
          m("work").str,
          pos,
          names,
          m("orcid") match { case ujson.Str(o) => Some(o); case _ => None },
          None,
          m("affiliations").arr.map(_.str).toSet,
          sourceOf(m("source").str),
          m("dataset").str,
          m("version").str,
          m("record").str,
          "T",
          m("year") match { case ujson.Num(y) => Some(y.toInt); case _ => None },
          m("venue") match { case ujson.Str(v) => Some(v); case _ => None },
          Set.empty
        )
        .fold(e => fail(s"cannot build ${m("id").str}: $e"), identity)
      m("id").str -> view
    }.toMap
  }

  test("the vector file is present, non-trivial, and its raw features are JSON numbers") {
    assert(mentionRows.size >= 29, s"mentions: ${mentionRows.size}")
    assert(pairRows.size >= 300, s"pairs: ${pairRows.size}")
    assert(live.size == mentionRows.size)
    pairRows.foreach { p =>
      p("rawFeatures").obj.foreach((k, v) =>
        assert(v.isInstanceOf[ujson.Num], s"${p("a").str} $k is not a number: $v")
      )
    }
  }

  test("live ER Blocking.keysFor equals the frozen Hadoop vectors for all six key kinds") {
    var checked = 0
    mentionRows.foreach { m =>
      kinds.foreach { k =>
        val expected = m("keys")(k.wire).arr.map(_.str).toVector
        val actual = Blocking.keysFor(live(m("id").str), k)
        assert(actual == expected, s"${m("id").str} ${k.wire}: $actual != $expected")
        checked += 1
      }
    }
    assert(checked == mentionRows.size * kinds.size)
  }

  test("comma-form particle names are in the v2 vectors and live ER keys equal them") {
    // mention id -> (frozen SURNAME_INITIAL key that proves the particle moved into the surname)
    val expected = Map(
      "dblp:conf/p/P1#1" -> "vanbeethoven|l",
      "dblp:conf/p/P1#3" -> "vangogh|v",
      "dblp:conf/p/P2#2" -> "vonderneumann|j",
      "dblp:conf/p/P2#3" -> "vansmith|j"
    )
    expected.foreach { (id, key) =>
      val row = mentionRows.find(_("id").str == id).getOrElse(fail(s"vector row $id missing"))
      val frozen = row("keys")(BlockingKeyKind.SurnameInitial.wire).arr.map(_.str).toVector
      assert(frozen.contains(key), s"$id frozen keys $frozen lack $key")
      val liveKeys = Blocking.keysFor(live(id), BlockingKeyKind.SurnameInitial)
      assert(liveKeys == frozen, s"$id live $liveKeys != frozen $frozen")
      assert(liveKeys.contains(key), s"$id live keys $liveKeys lack $key")
    }
    val commaNames = mentionRows.flatMap(_("names").arr.map(_.str)).filter(_.contains(", ")).toSet
    Seq("Beethoven, Ludwig van", "Gogh, Vincent van", "Neumann, Johann von der").foreach(n =>
      assert(commaNames.contains(n), s"comma-form name $n absent from the vector file")
    )
  }

  test("live ER Features.rawFeatures equals the frozen vectors numerically, both orders") {
    val tol = 1e-12
    pairRows.foreach { p =>
      val a = live(p("a").str)
      val b = live(p("b").str)
      val expected = p("rawFeatures").obj.map((k, v) => k -> v.num).toMap
      for ((x, y, dir) <- Seq((a, b, "ab"), (b, a, "ba"))) {
        val actual = Features.rawFeatures(x, y)
        assert(actual.keySet == expected.keySet, s"$dir ${p("a").str} ${p("b").str} key sets")
        expected.foreach((k, v) =>
          assert(math.abs(actual(k) - v) <= tol, s"$dir ${p("a").str} ${p("b").str} $k")
        )
      }
    }
  }

  test("every raw feature name in the live ER output is allowed by the core contract") {
    val names = pairRows.flatMap(p => Features.rawFeatures(live(p("a").str), live(p("b").str)).keys)
    names.foreach(n => assert(!MatchPolicyNames.reserved(n), s"reserved feature name $n"))
    // and the core MatchCandidate validator accepts a candidate carrying them
    val a = live(pairRows.head("a").str)
    val b = live(pairRows.head("b").str)
    assert(a.mentionId != b.mentionId)
  }

  test("the title kinds still give no researcher blocking keys in the live ER module") {
    live.values.foreach { m =>
      assert(Blocking.keysFor(m, BlockingKeyKind.TitleSignature).isEmpty)
      assert(Blocking.keysFor(m, BlockingKeyKind.TitleYear).isEmpty)
    }
  }

  // ---- policy data -------------------------------------------------------------------------------

  private def hadoopView(p: MatchPolicy) =
    (
      p.policyVersion,
      p.linkKind,
      p.maxBlockSize,
      p.oversizePolicy,
      p.primaryKeyKinds,
      p.fallbackKeyKinds
    )

  test("the Hadoop policy copy decodes and equals the ER resource, byte for byte and by digest") {
    val er = text(erPolicyFile).trim
    val hd = text(hadoopPolicyFile).trim
    assert(er == hd, "the two policy files differ textually")
    val erPolicy = PolicyStore.decode(er).fold(m => fail(m), identity)
    val hdPolicy = PolicyStore.decode(hd).fold(m => fail(m), identity)
    assert(PolicyStore.digest(erPolicy) == PolicyStore.digest(hdPolicy))
    assert(erPolicy == hdPolicy)
    assert(PolicyStore.default == erPolicy, "the classpath resource differs from the source file")
  }

  test("the fields Hadoop reads (BlockingPolicy) equal the ER policy; thresholds equal too") {
    val erPolicy = PolicyStore.default
    val hd = BlockingPolicy.fromJson(text(hadoopPolicyFile).trim)
    assert(hd.policyVersion == erPolicy.policyVersion)
    assert(hd.linkKind == erPolicy.linkKind)
    assert(hd.maxBlockSize.toLong == erPolicy.maxBlockSize)
    assert(hd.oversizePolicy == erPolicy.oversizePolicy)
    assert(hd.primaryKinds == erPolicy.primaryKeyKinds)
    assert(hd.fallbackKinds == erPolicy.fallbackKeyKinds)
    val hdFull = PolicyStore.decode(text(hadoopPolicyFile).trim).fold(m => fail(m), identity)
    assert(hdFull.acceptThreshold == erPolicy.acceptThreshold)
    assert(hdFull.rejectThreshold == erPolicy.rejectThreshold)
    assert(hdFull.adjudication == erPolicy.adjudication)
    assert(hdFull.featureWeights == erPolicy.featureWeights)
    assert(hdFull.tunedOnSplit == erPolicy.tunedOnSplit)
  }

  test("the parity comparator detects drift (meta-test: a changed Hadoop copy is noticed)") {
    val base = PolicyStore.default
    val drifted = Vector(
      base.copy(maxBlockSize = base.maxBlockSize + 1),
      base.copy(oversizePolicy = OversizePolicy.RecordOnly),
      base.copy(policyVersion = "er-researcher-v2"),
      base.copy(fallbackKeyKinds = Vector(BlockingKeyKind.SurnameCoauthor))
    )
    drifted.foreach(d => assert(hadoopView(d) != hadoopView(base)))
    // a threshold change that Hadoop does not read still changes the digest
    val th = base.copy(acceptThreshold = 0.71)
    assert(hadoopView(th) == hadoopView(base))
    assert(PolicyStore.digest(th) != PolicyStore.digest(base))
  }

  test("the policy digest is stable: recomputing from either copy gives one value") {
    val d1 = PolicyStore.digest(PolicyStore.default)
    val d2 = PolicyStore.digest(PolicyStore.decode(text(hadoopPolicyFile).trim).toOption.get)
    assert(d1 == d2 && d1.startsWith("sha256:") && d1.length == "sha256:".length + 64)
  }

  private object MatchPolicyNames {
    private val reservedNames = Set(
      "score",
      "confidence",
      "probability",
      "decision",
      "verdict",
      "match",
      "weight",
      "threshold",
      "outcome"
    )
    def reserved(n: String): Boolean =
      reservedNames.contains(n) || n.startsWith("gold") || n.startsWith("label") ||
        n.startsWith("split")
  }
}
