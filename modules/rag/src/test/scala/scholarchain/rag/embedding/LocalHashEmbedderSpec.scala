package scholarchain.rag.embedding

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.core.Fixtures
import scholarchain.core.model.*
import scholarchain.core.ports.{EmbeddingError, EmbeddingPort}
import scholarchain.core.validation.ErrorCode

class LocalHashEmbedderSpec extends AnyFunSuite with Matchers {
  import RagFixtures.*

  private def cosine(a: Vector[Double], b: Vector[Double]): Double =
    a.zip(b).map((x, y) => x * y).sum / (norm(a) * norm(b))
  private def norm(v: Vector[Double]): Double = math.sqrt(v.map(x => x * x).sum)

  test("the model records its id, version, dimension, metric and provider") {
    val e = embedder()
    e.model.modelId shouldBe "local-hash"
    e.model.modelVersion shouldBe "v1-d1024"
    e.model.label shouldBe "local-hash.v1-d1024"
    e.model.dimension shouldBe 1024
    e.model.distanceMetric shouldBe DistanceMetric.Cosine
    e.model.providerKind shouldBe EmbeddingProviderKind.LocalDeterministic
    e.model.provenance shouldBe Fixtures.embedProv
  }

  test("another dimension is another model version, never the same label") {
    embedder(64).model.label should not be embedder(1024).model.label
    embedder(64).model.dimension shouldBe 64
  }

  test("an embedder needs a provenance and a valid dimension") {
    LocalHashEmbedder.create(64, null).left.toOption.get.codes should contain(ErrorCode.Missing)
    LocalHashEmbedder.create(0, Fixtures.embedProv).left.toOption.get.codes should contain(
      ErrorCode.NumericRange
    )
  }

  test("output is deterministic, as wide as the model, unit length and finite") {
    val e = embedder(256)
    val texts = Vector("graph of coauthors", "Ada Lovelace", "")
    val a = e.embed(texts).toOption.get
    val b = e.embed(texts).toOption.get
    a shouldBe b
    a.foreach { v =>
      v.size shouldBe 256
      norm(v) shouldBe 1.0 +- 1e-9
      v.forall(x => !x.isNaN && !x.isInfinite) shouldBe true
    }
  }

  test("one vector per text in input order, and the batch result equals one-by-one") {
    val e = embedder(128)
    val texts = Vector("one two", "three four", "five six")
    e.embed(texts).toOption.get shouldBe texts.map(t => e.embed(Vector(t)).toOption.get.head)
  }

  test("identical text has cosine 1 and a text with shared words is closer than an unrelated one") {
    val e = embedder()
    val Vector(a, same, near, far) = e
      .embed(
        Vector(
          "coauthor graph of the database community",
          "coauthor graph of the database community",
          "coauthor graph of the database researchers",
          "quantum chromodynamics lattice simulation"
        )
      )
      .toOption
      .get
    cosine(a, same) shouldBe 1.0 +- 1e-9
    cosine(a, near) should be > cosine(a, far)
  }

  test("an empty text still gets a unit vector (never a zero vector)") {
    val v = embedder(64).embed(Vector("")).toOption.get.head
    norm(v) shouldBe 1.0 +- 1e-9
  }

  test("EmbeddingPort.checkOutput accepts this embedder's output") {
    val e = embedder(64)
    val texts = Vector("a b", "c d")
    val out = e.embed(texts).toOption.get
    EmbeddingPort.checkOutput(e.model, texts, out) shouldBe Right(out)
  }

  test("checkOutput refuses a wrong count, a wrong width and a non-finite number") {
    val e = embedder(8)
    val texts = Vector("a", "b")
    val good = e.embed(texts).toOption.get
    EmbeddingPort
      .checkOutput(e.model, texts, good.take(1))
      .left
      .toOption
      .get
      .retryable shouldBe false
    EmbeddingPort.checkOutput(e.model, texts, good.map(_.take(7))).isLeft shouldBe true
    EmbeddingPort
      .checkOutput(e.model, texts, good.map(_.updated(0, Double.NaN)))
      .left
      .toOption
      .get
      .detail should include("non-finite")
  }

  test("more texts than one call allows is a final error, and a null text is refused") {
    val e = embedder(8)
    val over = Vector.fill(EmbeddingPort.MaxTextsPerCall + 1)("x")
    e.embed(over).left.toOption.get.retryable shouldBe false
    e.embed(Vector.fill(EmbeddingPort.MaxTextsPerCall)("x")).isRight shouldBe true
    e.embed(Vector("a", null)) shouldBe Left(EmbeddingError.of(false, "a text is null"))
  }

  test("the model is compatible with a 1024-wide cosine index and no other width") {
    val spec = Fixtures.vectorIndexSpec.copy(dimension = 1024, embeddingModelId = None)
    embedder().model.compatibleWith(spec) shouldBe true
    embedder(64).model.compatibleWith(spec) shouldBe false
  }

  test("tokens are lower-cased letter and digit runs") {
    LocalHashEmbedder.tokens("Ada-Lovelace, 1815!") shouldBe Vector("ada", "lovelace", "1815")
  }
}
