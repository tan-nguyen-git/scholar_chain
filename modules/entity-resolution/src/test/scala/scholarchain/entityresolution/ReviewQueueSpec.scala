package scholarchain.entityresolution

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers

import scholarchain.core.json.Json
import scholarchain.core.model.{MatchPath, ReviewItem, SplitTag}
import scholarchain.entityresolution.TestSupport.*
import scholarchain.entityresolution.features.MentionView
import scholarchain.entityresolution.review.{QueuePlan, ReviewQueueGenerator, Split}

class ReviewQueueSpec extends AnyFunSuite with Matchers {

  /** Deterministic synthetic universe: 90 works, 3 authors each, with ORCIDs and homonyms. */
  private val universe: Vector[MentionView] = {
    val pool = Vector(
      ("Samee U. Khan", Some(Orcid1)),
      ("Samee Ullah Khan", Some(Orcid1)),
      ("Wei Zhang", None),
      ("Wei Zhang 0001", None),
      ("Wei Zhang 0002", None),
      ("Wen Zhang", Some(Orcid2)),
      ("Wei Zhang", Some(Orcid3)),
      ("Ann Lee", None),
      ("A. Lee", None),
      ("Ann Lee", Some(Orcid3)),
      ("Bo Chen", None),
      ("Di Eng", None),
      ("Cy Dee", None),
      ("Alice Brown", None),
      ("Alicia Brown", None),
      ("Hans Müller", None),
      ("Hans Mueller", None)
    )
    val rnd = new scala.util.Random(7)
    (1 to 90).toVector
      .flatMap { w =>
        val picks = rnd.shuffle(pool).take(3)
        val names = picks.map(_._1)
        picks.zipWithIndex.map { (p, i) =>
          mention(
            s"conf/v${w % 4}/W$w",
            i + 1,
            names,
            orcid = p._2,
            year = Some(2000 + w % 15),
            title = s"Title number ${w % 7}"
          )
        }
      }
      .sortBy(_.mentionId)
  }

  private def gen(seed: String, target: Int = 60, tuning: Int = 30) =
    new ReviewQueueGenerator(
      policy,
      cfg,
      QueuePlan.default(seed, target, tuning),
      RunId,
      "er-review-queue-test",
      None
    )

  test("the queue is deterministic for a fixed seed and differs for another seed") {
    val a = gen("s1").generate(universe)
    val b = gen("s1").generate(universe)
    a.items shouldBe b.items
    a.items.map(_.itemId) shouldBe a.items.map(_.itemId).sorted
    gen("s2").generate(universe).items.map(_.split) should not be a.items.map(_.split)
  }

  test("the split is a function of the candidate ID and the seed only, so it precedes scoring") {
    val r = gen("s1", 80).generate(universe)
    r.items should not be empty
    r.items.foreach(i => i.split shouldBe Split.of(i.candidateId, "s1", 30))
    Split.of("mc:x", "s", 0) shouldBe SplitTag.Evaluation
    Split.of("mc:x", "s", 100) shouldBe SplitTag.Tuning
    val ids = (1 to 2000).map(i => Split.of(s"mc:$i", "seed", 30))
    ids.count(_ == SplitTag.Tuning).toDouble / 2000 should be(0.30 +- 0.04)
    Split.of("mc:7", "a", 50) shouldBe Split.of("mc:7", "a", 50)
  }

  test("tuning and evaluation item sets are disjoint and every item validates and is traceable") {
    val r = gen("s1", 80).generate(universe)
    val t = r.items.filter(_.split == SplitTag.Tuning).map(_.itemId).toSet
    val e = r.items.filter(_.split == SplitTag.Evaluation).map(_.itemId).toSet
    t.intersect(e) shouldBe empty
    r.items.map(_.itemId).distinct.size shouldBe r.items.size
    r.items.foreach { i =>
      scholarchain.core.validation.Validation.validate(i) shouldBe a[Right[?, ?]]
      i.provenance.sources should contain allOf (i.sourceRef, i.targetRef)
      i.policyVersion shouldBe "er-researcher-v1"
      i.sourceRecordId should be < i.targetId
    }
  }

  test("the queue and its context carry no label, score, decision or probability field") {
    val r = gen("s1", 80).generate(universe)
    val keys = scala.collection.mutable.Set.empty[String]
    def walk(v: ujson.Value): Unit = v match {
      case o: ujson.Obj => o.value.foreach { (k, x) => keys += k; walk(x) }
      case a: ujson.Arr => a.value.foreach(walk)
      case _ => ()
    }
    r.items.foreach(i => walk(ujson.read(Json.encode(i).toOption.get)))
    keys.toSet.intersect(
      Set(
        "label",
        "gold",
        "score",
        "confidence",
        "decision",
        "outcome",
        "verdict",
        "probability",
        "features"
      )
    ) shouldBe empty
    val ctxKeys = r.contexts.flatMap { c =>
      Vector(c.source, c.target).flatMap(s => Vector(s.name, s.title)) // display strings only
    }
    ctxKeys should not be empty
    r.contexts.map(_.itemId).toSet shouldBe r.items.map(_.itemId).toSet
  }

  test(
    "selection respects the target and reports availability and shortfall per stratum and split"
  ) {
    val r = gen("s1", 40).generate(universe)
    r.items.size should be <= 40
    r.buckets should not be empty
    r.buckets.foreach(b => b.selected should be <= b.available.toInt)
    r.buckets.map(_.selected).sum shouldBe r.items.size
    r.counters("pairs_scored") should be > 0L
    r.items.map(_.matchPath).toSet.subsetOf(MatchPath.values.toSet) shouldBe true
    // Several paths are produced from this universe.
    r.items.map(_.matchPath).distinct.size should be >= 2
  }

  test("a stratum with fewer pairs than its quota yields all of them") {
    val r = gen("s1", 400).generate(universe)
    val short = r.buckets.filter(b => b.quota > 0 && b.available < b.quota)
    short.foreach(b => b.selected.toLong shouldBe b.available)
  }

  test("empty tuning share puts every item in evaluation") {
    gen("s1", 50, 0).generate(universe).items.map(_.split).toSet shouldBe Set(SplitTag.Evaluation)
    val _: Option[ReviewItem] = None
  }
}
