package scholarchain.adversarial

import scala.collection.mutable

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.core.model.*
import scholarchain.core.ports.*
import scholarchain.endtoend.RuntimeWorlds
import scholarchain.endtoend.RuntimeWorlds.{Known, queryId}
import scholarchain.rag.runtime.*

/**
 * POISONED VECTOR TEXT POINTERS (stage S12; Phase 9 review finding F3, re-tested after the rag
 * review-fix).
 *
 * A vector's text pointer is STORED DATA (vector metadata), not configuration. Before the fix the
 * semantic stage read whatever bucket and key a match named. The wiring here is the real one: the
 * Phase 8 embedding chain (rag rendering, storage ingestion, `S3VectorsStore` over its fake) and
 * the production runtime workflow. Two wrappers sit on the ports and change nothing else:
 *   - [[Poisoning]] rewrites the text pointer of every match the real vector store returns;
 *   - [[Recording]] records every object read, and SERVES THE GENUINE BYTES for a read of a foreign
 *     bucket, so a pointer that is followed would pass every hash check: only the allowlist can
 *     stop it.
 *
 * Expected (spec gate "retrieved data never chooses what is read", F3): every poisoned match is
 * dropped as FOREIGN_POINTER, the poisoned location is NEVER read, no semantic evidence enters the
 * bundle from it, and the graph answer is unaffected.
 */
final class SemanticPointerAdversarialSpec extends AnyFunSuite with Matchers {

  /**
   * The real vector store, with every match's text pointer rewritten by `poison(index, pointer)`.
   */
  final class Poisoning(
      underlying: VectorStorePort,
      poison: (String, ObjectPointer) => ObjectPointer
  ) extends VectorStorePort {
    val returned = new java.util.concurrent.atomic.AtomicInteger(0)
    def vectorBucket: String = underlying.vectorBucket
    def createIndex(spec: VectorIndexSpec): StorageResult[VectorIndexDescription] =
      underlying.createIndex(spec)
    def describeIndex(indexName: VectorIndexName): StorageResult[VectorIndexDescription] =
      underlying.describeIndex(indexName)
    def upsert(
        indexName: VectorIndexName,
        vectors: Vector[VectorRecord]
    ): StorageResult[VectorBatchResult] = underlying.upsert(indexName, vectors)
    def query(request: VectorQuery): StorageResult[Vector[VectorMatch]] =
      underlying.query(request).map { ms =>
        returned.addAndGet(ms.count(_.textPointer.isDefined))
        ms.map(m => m.copy(textPointer = m.textPointer.map(poison(request.indexName.wire, _))))
      }
  }

  /**
   * The real object store, recording every read. A read of `foreignBucket` is answered with the
   * object at the same key in the genuine text bucket (as an attacker-controlled copy would be).
   */
  final class Recording(underlying: ObjectStorePort, genuineBucket: String, foreignBucket: String)
      extends ObjectStorePort {
    private val log = mutable.ArrayBuffer.empty[ObjectRef]
    def reads: Vector[ObjectRef] = synchronized(log.toVector)
    def put(request: ObjectPutRequest): StorageResult[ObjectWriteResult] = underlying.put(request)
    def get(ref: ObjectRef, versionId: Option[String]): StorageResult[StoredObject] = {
      synchronized(log += ref)
      if (ref != null && ref.bucket == foreignBucket)
        underlying.get(ObjectRef(genuineBucket, ref.objectKey), versionId)
      else underlying.get(ref, versionId)
    }
    def exists(ref: ObjectRef, versionId: Option[String]): StorageResult[Boolean] = {
      synchronized(log += ref)
      underlying.exists(ref, versionId)
    }
    def list(
        bucket: String,
        keyPrefix: String,
        maxKeys: Int,
        continuationToken: Option[String]
    ): StorageResult[ObjectListing] = underlying.list(bucket, keyPrefix, maxKeys, continuationToken)
  }

  private val Genuine = RuntimeWorlds.TextBucket.head
  private val Foreign = "attacker-bucket"
  private val question = "Which community does Priya Raman belong to?"

  private final case class Rig(
      world: RuntimeWorlds.World,
      vectors: Poisoning,
      texts: Recording
  )

  private def rig(
      poison: (String, ObjectPointer) => ObjectPointer,
      config: RuntimeConfig = Known.config
  ): Rig = {
    val w = Known.world(config = config)
    val s = w.semantic.get
    val v = new Poisoning(s.vectors, poison)
    val t = new Recording(s.texts, Genuine, Foreign)
    Rig(w.copy(semantic = Some(s.copy(vectors = v, texts = t))), v, t)
  }

  private def run(r: Rig, n: Int): WorkflowResult =
    r.world.workflow().run(queryId(n), question).fold(e => fail(e), identity)

  /** Every gate of a fully poisoned run. */
  private def poisonedGates(name: String, rg: Rig, res: WorkflowResult, bad: ObjectRef => Boolean) =
    withClue(s"$name: ") {
      res.outcome shouldBe QueryOutcome.Answered
      rg.vectors.returned.get should be > 0
      val sem = res.semantic.get
      sem.hits shouldBe empty
      sem.dropped.getOrElse("FOREIGN_POINTER", 0) should be > 0
      rg.texts.reads.filter(bad) shouldBe empty
      rg.texts.reads shouldBe empty
      res.evidence.get.semanticEvidenceIds shouldBe empty
      res.evidence.get.bundle.items.flatMap(_.textUri).filter(_.contains(Foreign)) shouldBe empty
      // The graph answer is unaffected, and every shown claim is verified.
      res.answer.get.claims should not be empty
      res.answer.get.claims.foreach(_.verificationStatus shouldBe VerificationStatus.Verified)
      res.auditWrite.complete shouldBe true
    }

  test("control: unpoisoned pointers are read from the allowlisted bucket and give hits") {
    val rg = rig((_, p) => p)
    val res = run(rg, 63_001)
    rg.vectors.returned.get should be > 0
    res.semantic.get.hits should not be empty
    res.semantic.get.dropped.get("FOREIGN_POINTER") shouldBe None
    rg.texts.reads should not be empty
    rg.texts.reads.map(_.bucket).toSet shouldBe Set(Genuine)
    info(
      s"control: ${rg.vectors.returned.get} matches, ${res.semantic.get.hits.size} hits, " +
        s"dropped ${res.semantic.get.dropped}"
    )
  }

  test("a pointer to a foreign bucket (same key, genuine bytes) is FOREIGN_POINTER, never read") {
    val rg = rig((_, p) => p.copy(bucket = Foreign))
    val res = run(rg, 63_002)
    poisonedGates("foreign bucket", rg, res, _.bucket == Foreign)
  }

  test("a '../' key, a key under another index, and other unsafe keys are dropped unread") {
    val poisons: Vector[(String, (String, ObjectPointer) => ObjectPointer)] = Vector(
      "dot-dot to the audit tree" -> ((i, p) =>
        p.copy(objectKey = s"embedding-text/$i/../../query-audit/v1/x.json")
      ),
      "dot-dot after the prefix" -> ((_, p) => p.copy(objectKey = "embedding-text/../secret/x")),
      "single dot segment" -> ((i, p) =>
        p.copy(objectKey = p.objectKey.replace(s"embedding-text/$i/", s"embedding-text/$i/./"))
      ),
      "empty segment" -> ((i, p) =>
        p.copy(objectKey = p.objectKey.replace(s"embedding-text/$i/", s"embedding-text/$i//"))
      ),
      "backslash" -> ((i, p) =>
        p.copy(objectKey = p.objectKey.replace(s"embedding-text/$i/", s"embedding-text/$i\\"))
      ),
      "leading slash" -> ((_, p) => p.copy(objectKey = "/" + p.objectKey)),
      "control character" -> ((_, p) => p.copy(objectKey = p.objectKey + "\u0000")),
      "another index's prefix" -> ((i, p) =>
        p.copy(objectKey = p.objectKey.replace(s"embedding-text/$i/", "embedding-text/other-v1/"))
      ),
      "prefix outside the layout" -> ((i, p) =>
        p.copy(objectKey = p.objectKey.replace("embedding-text/", "query-audit/"))
      ),
      "bucket with a different case" -> ((_, p) => p.copy(bucket = Genuine.toUpperCase))
    )
    val failures = poisons.zipWithIndex.flatMap { case ((name, poison), k) =>
      val rg = rig(poison)
      val res = run(rg, 63_100 + k)
      val sem = res.semantic.get
      val problems =
        (if (rg.vectors.returned.get == 0) Vector("no match was returned (vacuous)")
         else Vector.empty) ++
          (if (sem.hits.nonEmpty) Vector(s"${sem.hits.size} hit(s) kept") else Vector.empty) ++
          (if (sem.dropped.getOrElse("FOREIGN_POINTER", 0) == 0)
             Vector(s"dropped ${sem.dropped}")
           else Vector.empty) ++
          (if (rg.texts.reads.nonEmpty) Vector(s"read ${rg.texts.reads.map(_.uri)}")
           else Vector.empty) ++
          (if (res.outcome != QueryOutcome.Answered) Vector(s"outcome ${res.outcome.wire}")
           else Vector.empty)
      if (problems.isEmpty) None else Some(s"$name: ${problems.mkString("; ")}")
    }
    info(s"${poisons.size} unsafe key or bucket shapes")
    withClue(failures.mkString("\n", "\n", "\n"))(failures shouldBe empty)
  }

  test("with no allowlisted text bucket (the default), nothing is read and the gap is reported") {
    val rg = rig((_, p) => p, Known.config.copy(textPointerBuckets = Set.empty))
    val res = run(rg, 63_200)
    poisonedGates("empty allowlist", rg, res, _ => true)
    res.semantic.get.gaps.mkString(" ") should include("no text bucket is allowlisted")
  }

  test("a mix of genuine and poisoned matches keeps only the genuine ones, read from allowlist") {
    var k = 0
    val rg = rig { (_, p) =>
      k += 1
      if (k % 2 == 0) p.copy(bucket = Foreign) else p
    }
    val res = run(rg, 63_300)
    res.outcome shouldBe QueryOutcome.Answered
    rg.texts.reads.filter(_.bucket != Genuine) shouldBe empty
    res.semantic.get.hits.foreach(_.pointer.bucket shouldBe Genuine)
    res.semantic.get.dropped.get("FOREIGN_POINTER").getOrElse(0) should be > 0
    info(
      s"mixed: ${rg.vectors.returned.get} matches, ${res.semantic.get.hits.size} kept, " +
        s"dropped ${res.semantic.get.dropped}"
    )
  }
}
