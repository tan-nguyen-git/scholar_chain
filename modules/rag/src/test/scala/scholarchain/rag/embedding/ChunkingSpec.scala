package scholarchain.rag.embedding

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.core.Fixtures
import scholarchain.core.Fixtures.ok
import scholarchain.core.ids.StableIds
import scholarchain.core.model.*
import scholarchain.core.validation.ErrorCode

class ChunkingSpec extends AnyFunSuite with Matchers {

  private val small = ChunkPolicy(maxChars = 100, overlapChars = 20, maxInputChars = 2000)

  private def words(n: Int): String = (1 to n).map(i => s"word$i").mkString(" ")

  test("a short text is one chunk with its own hash") {
    val cs = TextChunker.chunk("A short abstract about graphs.", small).toOption.get
    cs.size shouldBe 1
    cs.head.ordinal shouldBe 0
    cs.head.textHash shouldBe StableIds.textHash("A short abstract about graphs.")
  }

  test("a long text is cut into bounded, overlapping, content-hashed chunks") {
    val text = words(120)
    val cs = TextChunker.chunk(text, small).toOption.get
    cs.size should be > 1
    cs.foreach { c =>
      c.text.length should be <= small.maxChars
      c.textHash shouldBe StableIds.textHash(c.text)
    }
    cs.map(_.ordinal) shouldBe cs.indices.toVector
    // Adjacent chunks overlap: the first word of a chunk occurs in the previous chunk.
    cs.zip(cs.tail).foreach((a, b) => a.text should include(b.text.takeWhile(_ != ' ')))
  }

  test("every word of the input is in some chunk (nothing is lost)") {
    val text = words(200)
    val cs = TextChunker.chunk(text, small).toOption.get
    val seen = cs.flatMap(_.text.split(' ')).toSet
    text.split(' ').foreach(w => seen should contain(w))
  }

  test("chunking is deterministic") {
    val text = words(150)
    TextChunker.chunk(text, small) shouldBe TextChunker.chunk(text, small)
  }

  test("whitespace is normalized before chunking, so layout does not change the chunks") {
    val a = TextChunker.chunk("alpha   beta\n\ngamma", small)
    val b = TextChunker.chunk("alpha beta gamma", small)
    a shouldBe b
  }

  test("a text with no spaces is cut at the window end, within the bound") {
    val cs = TextChunker.chunk("x" * 350, small).toOption.get
    cs.size should be >= 4
    cs.foreach(_.text.length should be <= small.maxChars)
  }

  test("a cut never splits a surrogate pair") {
    val text = ("a" * 99) + "😀" + ("b" * 150)
    val cs = TextChunker.chunk(text, small).toOption.get
    cs.foreach { c =>
      EmbeddingContent.refusal(c.text) shouldBe None
    }
  }

  test("empty, blank, malformed and oversize inputs are refused with the core reasons") {
    TextChunker.chunk("", small) shouldBe Left(DeadLetterReason.EmptyText)
    TextChunker.chunk("   \n ", small) shouldBe Left(DeadLetterReason.EmptyText)
    TextChunker.chunk(null, small) shouldBe Left(DeadLetterReason.EmptyText)
    TextChunker.chunk("bad\u0000text", small) shouldBe Left(DeadLetterReason.MalformedContent)
    TextChunker.chunk("w " * 1500, small) shouldBe Left(DeadLetterReason.OversizeText)
  }

  test("a policy is checked and has a version label that records its numbers") {
    an[IllegalArgumentException] should be thrownBy ChunkPolicy(10, 0, 100)
    an[IllegalArgumentException] should be thrownBy ChunkPolicy(100, 60, 1000)
    an[IllegalArgumentException] should be thrownBy ChunkPolicy(100, 10, 50)
    small.version shouldBe "chunk-v1-m100-o20-i2000"
  }

  test("abstract chunks are embeddable texts for the paper index, with valid keys and provenance") {
    val w = TimeWindow.yearly(2024)
    val ids = Vector(Fixtures.Work1)
    val docs = ok(
      TextChunker.abstractChunks(
        Fixtures.Work1,
        w,
        words(120),
        ids,
        Fixtures.IdentityPolicy,
        Fixtures.GraphPolicy,
        Fixtures.sparkProv,
        small
      )
    )
    docs.size should be > 1
    docs.foreach { d =>
      d.indexName shouldBe VectorIndexName.PaperAbstractV1
      d.vectorKey should startWith("chk:")
      d.provenance shouldBe Fixtures.sparkProv
      d.window shouldBe Some(w)
      d.textHash shouldBe StableIds.textHash(d.text)
    }
    docs.map(_.vectorKey).distinct.size shouldBe docs.size
    docs.map(_.origin) shouldBe docs.indices.map(i => s"chunk:$i").toVector
  }

  test("abstract chunks refuse a missing provenance, missing source ids and refused text") {
    val w = TimeWindow.yearly(2024)
    def go(text: String, ids: Vector[String], prov: Provenance) =
      TextChunker.abstractChunks(
        Fixtures.Work1,
        w,
        text,
        ids,
        Fixtures.IdentityPolicy,
        Fixtures.GraphPolicy,
        prov,
        small
      )
    go("fine text", Vector(Fixtures.Work1), null).left.toOption.get.codes should contain(
      ErrorCode.Missing
    )
    go("fine text", Vector.empty, Fixtures.sparkProv).left.toOption.get.codes should contain(
      ErrorCode.Missing
    )
    go("", Vector(Fixtures.Work1), Fixtures.sparkProv).left.toOption.get.message should include(
      "EMPTY_TEXT"
    )
  }

  test(
    "the same text under another work gets other keys, the same text under the same work the same"
  ) {
    val w = TimeWindow.yearly(2024)
    def keys(work: String) = ok(
      TextChunker.abstractChunks(
        work,
        w,
        words(60),
        Vector(work),
        Fixtures.IdentityPolicy,
        Fixtures.GraphPolicy,
        Fixtures.sparkProv,
        small
      )
    ).map(_.vectorKey)
    keys(Fixtures.Work1) shouldBe keys(Fixtures.Work1)
    keys(Fixtures.Work1) should not be keys(Fixtures.Work2)
  }
}
