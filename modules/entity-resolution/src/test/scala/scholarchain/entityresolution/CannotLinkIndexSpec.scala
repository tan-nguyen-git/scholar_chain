package scholarchain.entityresolution

import scala.util.Random

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers

import scholarchain.entityresolution.matching.Clusterer

/**
 * The indexed contradiction check must equal the old per-component scan of every cannot-link pair.
 */
class CannotLinkIndexSpec extends AnyFunSuite with Matchers {

  private def bruteForce(ids: Set[String], cannot: Set[(String, String)]): Boolean =
    cannot.exists((a, b) => ids.contains(a) && ids.contains(b))

  test("empty cannot-link set and empty component never contradict") {
    val idx = Clusterer.indexCannotLinks(Vector.empty)
    idx shouldBe empty
    Clusterer.hasCannotLinkInside(Set("a", "b"), idx) shouldBe false
    Clusterer.hasCannotLinkInside(
      Set.empty,
      Clusterer.indexCannotLinks(Vector(("a", "b")))
    ) shouldBe
      false
  }

  test("single-member component contradicts only through a self pair, as the old scan did") {
    val idx = Clusterer.indexCannotLinks(Vector(("a", "b")))
    Clusterer.hasCannotLinkInside(Set("a"), idx) shouldBe false
    val self = Clusterer.indexCannotLinks(Vector(("a", "a")))
    Clusterer.hasCannotLinkInside(Set("a"), self) shouldBe bruteForce(Set("a"), Set(("a", "a")))
  }

  test("pair direction does not matter") {
    val idx = Clusterer.indexCannotLinks(Vector(("b", "a")))
    Clusterer.hasCannotLinkInside(Set("a", "b", "c"), idx) shouldBe true
    Clusterer.hasCannotLinkInside(Set("a", "c"), idx) shouldBe false
  }

  test("matches the brute-force reference on 2000 randomised cases") {
    val rnd = new Random(20261116L)
    val names = Vector.tabulate(12)(i => s"m$i")
    (1 to 2000).foreach { _ =>
      val pairs =
        Vector.fill(rnd.nextInt(15))((names(rnd.nextInt(12)), names(rnd.nextInt(12))))
      val ids = names.filter(_ => rnd.nextInt(3) == 0).toSet
      Clusterer.hasCannotLinkInside(ids, Clusterer.indexCannotLinks(pairs)) shouldBe
        bruteForce(ids, pairs.toSet)
    }
  }
}
