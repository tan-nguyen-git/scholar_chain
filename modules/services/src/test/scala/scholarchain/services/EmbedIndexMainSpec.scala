package scholarchain.services

import java.util.concurrent.atomic.AtomicInteger

import scala.collection.mutable

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import scholarchain.core.Fixtures
import scholarchain.core.model.{SemanticSummary, VectorDocumentType}
import scholarchain.rag.embedding.RagFixtures
import scholarchain.rag.hosted.{
  HttpReply,
  HttpTransport,
  TransportFailure,
  VoyageConfig,
  VoyageEmbedder
}
import scholarchain.storage.RetryPolicy
import scholarchain.storage.embedding.ModelVectorTargets
import scholarchain.storage.fakes.{FakeS3Client, FakeS3VectorsClient}
import scholarchain.storage.load.LoadRunReport
import scholarchain.storage.s3.S3ObjectStore
import scholarchain.storage.vectors.S3VectorsStore
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3vectors.S3VectorsClient

/**
 * The embed-and-index runner over fakes only: a fake Voyage transport and the storage fakes. No
 * network, no AWS, generated keys.
 */
final class EmbedIndexMainSpec extends AnyWordSpec with Matchers {

  private val VectorBucket = "scholarchain-summaries"
  private val RagBucket = "scholarchain-rag"
  private val GraphBucket = "scholarchain-graph"
  private val Index = "paper-abstract-v1"
  private val voyageKey = "gen-voyage-" + java.util.UUID.randomUUID().toString

  private val baseEnv = Map(
    EmbedEnv.VoyageKey -> voyageKey,
    "SC_LOAD_REGION" -> "us-east-2",
    "SC_LOAD_RAG_BUCKET" -> RagBucket,
    "SC_LOAD_GRAPH_BUCKET" -> GraphBucket,
    "SC_LOAD_VECTOR_BUCKET" -> VectorBucket
  )

  /** Records every request; answers 256-number vectors, or a fixed failure status. */
  private final class FakeVoyage(
      status: Option[Int],
      errorBody: Option[String] = None,
      tokensPerText: Int = 10,
      script: Int => Option[HttpReply] = _ => None,
      clock: Option[FakeClock] = None,
      callMillis: Long = 0L
  ) extends HttpTransport {
    val calls = mutable.ArrayBuffer.empty[(String, Map[String, String], String)]

    /** The fake time at which each call arrived, and the tokens it reported. */
    val times = mutable.ArrayBuffer.empty[Long]
    val reportedTokens = mutable.ArrayBuffer.empty[Long]

    private def vec(text: String): Vector[Double] = {
      val h = text.hashCode
      val raw = Vector.tabulate(256)(i => (((h * 31 + i * 17) % 97 + 97) % 97 + 3) / 100.0)
      val norm = math.sqrt(raw.map(x => x * x).sum)
      raw.map(_ / norm)
    }

    def postJson(
        url: String,
        headers: Map[String, String],
        body: String,
        timeoutMillis: Long
    ): Either[TransportFailure, HttpReply] = {
      val index = calls.size
      calls += ((url, headers, body))
      times += clock.fold(0L)(_.now())
      clock.foreach(_.advance(callMillis))
      val scripted = script(index)
      if (scripted.isEmpty && status.isEmpty)
        reportedTokens += ujson.read(body)("input").arr.size.toLong * tokensPerText
      else reportedTokens += 0L
      if (scripted.isDefined) Right(scripted.get)
      else
        status match {
          case Some(s) =>
            Right(HttpReply(s, errorBody.getOrElse(s"""{"detail":"echo $voyageKey"}"""), None))
          case None =>
            val inputs = ujson.read(body)("input").arr.toVector.map(_.str)
            Right(
              HttpReply(
                200,
                ujson.write(
                  ujson.Obj(
                    "data" -> ujson.Arr.from(inputs.zipWithIndex.map { (t, i) =>
                      ujson
                        .Obj("index" -> i, "embedding" -> ujson.Arr.from(vec(t).map(ujson.Num(_))))
                    }),
                    "usage" -> ujson.Obj("total_tokens" -> inputs.size * tokensPerText)
                  )
                ),
                None
              )
            )
        }
    }
  }

  private final class World(
      createIndexes: Boolean = true,
      status: Option[Int] = None,
      summaries: Vector[SemanticSummary] = RagFixtures.corpus,
      errorBody: Option[String] = None,
      tokensPerText: Int = 10,
      script: Int => Option[HttpReply] = _ => None,
      callMillis: Long = 0L
  ) {
    val s3 = new FakeS3Client
    val vectors = new FakeS3VectorsClient
    val clock = new FakeClock
    val progressLines = mutable.ArrayBuffer.empty[String]
    val voyage =
      new FakeVoyage(status, errorBody, tokensPerText, script, Some(clock), callMillis)
    val transportBuilt = new AtomicInteger(0)
    val clientsBuilt = new AtomicInteger(0)
    private val ticks = new AtomicInteger(0)

    if (createIndexes) {
      val model = VoyageEmbedder.modelVersion(VoyageConfig(), Fixtures.embedProv).toOption.get
      val targets = new ModelVectorTargets(
        VectorBucket,
        model.label,
        b => new S3VectorsStore(b, vectors, new S3ObjectStore(s3, RetryPolicy.none), GraphBucket)
      )
      require(targets.ensureIndexes(model, Fixtures.embedProv).isRight, "test setup: indexes")
    }

    private val source = new SummarySource {
      def read(options: EmbedOptions): Either[String, SummaryBatch] =
        Right(SummaryBatch(summaries, summaries.size.toLong, Fixtures.sparkProv))
    }

    val deps: EmbedDeps = EmbedDeps(
      source,
      () => { transportBuilt.incrementAndGet(); voyage },
      () => {
        clientsBuilt.incrementAndGet()
        new EmbedClients {
          def s3(region: String): S3Client = World.this.s3
          def s3Vectors(region: String): S3VectorsClient = World.this.vectors
          def close(): Unit = ()
        }
      },
      clock.sleep,
      () =>
        java.time.Instant
          .parse("2026-11-17T10:00:00Z")
          .plusSeconds(ticks.getAndIncrement().toLong)
          .toString,
      clock.now,
      line => progressLines += line
    )

    def run(argv: Vector[String], env: Map[String, String] = baseEnv): (Int, String) = {
      val lines = mutable.ArrayBuffer.empty[String]
      val code = EmbedIndexMain.run(argv, env, lines += _, deps)
      (code, lines.mkString("\n"))
    }

    def totalVectors: Int =
      scholarchain.core.model.VectorIndexName.values.toVector
        .map(i => vectors.vectorCount(VectorBucket, i.wire))
        .sum

  }

  private val RunId = RagFixtures.EmbedRun

  private def indexArgs(extra: String*): Vector[String] =
    Vector(
      "--stage",
      "embed-index",
      "--execute",
      "--export-root",
      "/unused",
      "--load-run-id",
      RunId
    ) ++ extra

  private val dryArgs = Vector("--export-root", "/unused")

  "embed-dry-run" should {
    "be the default stage, count the texts and the batches, and make no call and build no client" in {
      val w = new World()
      val putsBefore = w.s3.putCalls.get
      // no key, no bucket and no region in the environment: a dry run reads none of them
      val (code, out) = w.run(dryArgs, Map.empty)
      code shouldBe 0
      out should include("no network call was made, no cloud client was built, no key was read")
      out should include("texts to embed=15")
      out should include("paper-abstract-v1=3")
      out should include("estimated Voyage tokens=")
      out should include("batches=1")
      w.transportBuilt.get shouldBe 0
      w.clientsBuilt.get shouldBe 0
      w.voyage.calls shouldBe empty
      w.s3.putCalls.get shouldBe putsBefore
      w.vectors.putCalls.get shouldBe 0
    }

    "show the truncation when --max-texts cuts the list" in {
      val (code, out) = new World().run(dryArgs ++ Vector("--max-texts", "4"), Map.empty)
      code shouldBe 0
      out should include("texts to embed=4")
      out should include("TRUNCATED from 15")
    }

    "report that the token budget would abort, still without a call" in {
      val w = new World()
      val (code, out) = w.run(dryArgs ++ Vector("--max-estimated-tokens", "1"), Map.empty)
      code shouldBe 0
      out should include("WOULD ABORT")
      w.voyage.calls shouldBe empty
    }

    "refuse --execute" in {
      val (code, out) = new World().run(dryArgs :+ "--execute", Map.empty)
      code shouldBe 2
      out should include("--execute belongs to embed-index and query")
    }
  }

  "embed-index" should {

    "refuse without --execute, before any call" in {
      val w = new World()
      val argv = indexArgs().filterNot(_ == "--execute")
      val (code, out) = w.run(argv)
      code shouldBe 2
      out should include("embed-index needs --execute")
      w.transportBuilt.get shouldBe 0
      w.clientsBuilt.get shouldBe 0
      w.voyage.calls shouldBe empty
    }

    "refuse a missing key before any call, naming the variable only" in {
      val w = new World()
      val (code, out) = w.run(indexArgs(), baseEnv - EmbedEnv.VoyageKey)
      code shouldBe 2
      out should include(EmbedEnv.VoyageKey)
      w.transportBuilt.get shouldBe 0
      w.clientsBuilt.get shouldBe 0
      w.voyage.calls shouldBe empty
    }

    "refuse a blank or malformed key" in {
      val w = new World()
      w.run(indexArgs(), baseEnv + (EmbedEnv.VoyageKey -> "  "))._1 shouldBe 2
      w.run(indexArgs(), baseEnv + (EmbedEnv.VoyageKey -> "has space"))._1 shouldBe 2
      w.clientsBuilt.get shouldBe 0
    }

    "refuse a --max-texts above 10000 and a bad run id at parse time" in {
      val w = new World()
      w.run(indexArgs("--max-texts", "10001"))._1 shouldBe 2
      w.run(indexArgs("--max-texts", "0"))._1 shouldBe 2
      w.run(
        Vector(
          "--stage",
          "embed-index",
          "--execute",
          "--export-root",
          "/x",
          "--load-run-id",
          "nope"
        )
      )._1 shouldBe 2
      w.clientsBuilt.get shouldBe 0
      EmbedOptions.parse(indexArgs("--max-texts", "10000")).isRight shouldBe true
    }

    "refuse when the estimate is over the token budget, before any call" in {
      val w = new World()
      val (code, out) = w.run(indexArgs("--max-estimated-tokens", "1"))
      code shouldBe 2
      out should include("over --max-estimated-tokens")
      w.clientsBuilt.get shouldBe 0
      w.voyage.calls shouldBe empty
    }

    "refuse a model label or dimension that is not the embedding model's" in {
      val w = new World()
      val (c1, o1) = w.run(indexArgs(), baseEnv + ("SC_LOAD_VECTOR_DIMENSION" -> "1024"))
      c1 shouldBe 2
      o1 should include("vector dimension")
      val (c2, o2) = w.run(indexArgs(), baseEnv + ("SC_LOAD_VECTOR_MODEL_LABEL" -> "other.v1-d256"))
      c2 shouldBe 2
      o2 should include("vector model label")
      w.clientsBuilt.get shouldBe 0
      w.voyage.calls shouldBe empty
    }

    "embed every text, write the vectors to the existing bucket and report the counts" in {
      val w = new World()
      val (code, out) = w.run(indexArgs())
      info(out)
      code shouldBe 0
      out should include("indexes verified: 5, all existing, none created")
      out should include("vectors embedded and written=15")
      out should include("tokens reported by Voyage=150")
      out should include("calls made by the run=1")
      w.totalVectors shouldBe 15
      w.vectors.vectorCount(VectorBucket, Index) shouldBe 3
      w.vectors.createCalls.get shouldBe 5 // only the test's own setup, before the run
      w.vectors.indexCount shouldBe 5
      w.voyage.calls.size shouldBe 1
      w.voyage.calls.head._3 should include("\"input_type\":\"document\"")
      w.voyage.calls.head._3 should include("\"output_dimension\":256")
      LoadRunReport.violation(out) shouldBe None
      out should not include "arn:aws"
    }

    "batch by --batch-size and stay inside the bound" in {
      val w = new World()
      val (code, _) = w.run(indexArgs("--batch-size", "4"))
      code shouldBe 0
      w.voyage.calls.size shouldBe 4 // 15 texts in batches of 4
      w.totalVectors shouldBe 15
    }

    "write no more than --max-texts vectors" in {
      val w = new World()
      val (code, out) = w.run(indexArgs("--max-texts", "4"))
      code shouldBe 0
      out should include("vectors embedded and written=4")
      w.totalVectors shouldBe 4
    }

    "be idempotent: a rerun makes no second Voyage call and writes no vector" in {
      val w = new World()
      w.run(indexArgs())._1 shouldBe 0
      val callsAfterFirst = w.voyage.calls.size
      val vectorPuts = w.vectors.putCalls.get
      val (code, out) = w.run(indexArgs())
      info(out)
      code shouldBe 0
      w.voyage.calls.size shouldBe callsAfterFirst
      w.vectors.putCalls.get shouldBe vectorPuts
      out should include("skipped-unchanged=15")
      out should include("vectors embedded and written=0")
      w.totalVectors shouldBe 15
    }

    "stop at the first 401, after one call, and print no key" in {
      val w = new World(status = Some(401))
      val (code, out) = w.run(indexArgs("--batch-size", "1"))
      code shouldBe 4
      out should include("ABORTED")
      out should include("HTTP 401")
      w.voyage.calls.size shouldBe 1
      w.totalVectors shouldBe 0
      out should not include voyageKey
    }

    "stop at the first 403" in {
      val w = new World(status = Some(403))
      val (code, out) = w.run(indexArgs("--batch-size", "1"))
      code shouldBe 4
      out should include("HTTP 403")
      w.voyage.calls.size shouldBe 1
    }

    "abort after N errors, with bounded retries per request" in {
      val w = new World(status = Some(503))
      val (code, out) = w.run(indexArgs("--max-attempts", "3", "--abort-after-errors", "2"))
      code shouldBe 4
      out should include("2 errors reached the abort limit 2")
      w.voyage.calls.size shouldBe 6 // 2 failed calls, 3 HTTP attempts each
      w.totalVectors shouldBe 0
      out should not include voyageKey
    }

    "end bounded when the retries run out before the error limit: items are dead-lettered" in {
      val w = new World(status = Some(503))
      val (code, out) = w.run(indexArgs("--max-attempts", "2", "--abort-after-errors", "50"))
      code shouldBe 1
      out should include("status=FAILED")
      out should include("RETRIES_EXHAUSTED=15")
      w.voyage.calls.size shouldBe 4 // 2 rounds, 2 HTTP attempts each, then no more
      w.totalVectors shouldBe 0
    }

    "never create an index: a missing index stops the run before any Voyage call" in {
      val w = new World(createIndexes = false)
      val (code, out) = w.run(indexArgs())
      code shouldBe 4
      out should include("refused to create index")
      w.vectors.createCalls.get shouldBe 0
      w.vectors.indexCount shouldBe 0
      w.voyage.calls shouldBe empty
    }

    "refuse an existing index with another dimension, creating and changing nothing" in {
      val w = new World(createIndexes = false)
      w.vectors.preCreate(VectorBucket, "researcher-profile-v1", 1024, "cosine")
      val (code, out) = w.run(indexArgs())
      // researcher-profile-v1 is the first index checked, so its mismatch is a refusal (2), reached
      // before the missing indexes could raise the createIndex abort (4)
      code shouldBe 2
      out should include("embed runner REFUSED: index verification refused")
      w.vectors.createCalls.get shouldBe 0
      w.voyage.calls shouldBe empty
      w.totalVectors shouldBe 0
    }

    "show only the type of a Voyage 4xx error body, never its message and never the key" in {
      val body =
        s"""{"error":{"type":"invalid_request_error","message":"bad input echo $voyageKey"}}"""
      val w = new World(status = Some(400), errorBody = Some(body))
      val (code, out) = w.run(indexArgs("--max-attempts", "1", "--abort-after-errors", "50"))
      code shouldBe 1
      out should include("HTTP 400 (invalid_request_error)")
      out should not include "invalid_request_error:"
      out should not include "bad input echo"
      out should not include voyageKey
      w.totalVectors shouldBe 0
    }

    "abort with exit 4 when the tokens Voyage reports pass --max-estimated-tokens" in {
      // the estimate is small and passes the plan; Voyage reports 1,000,000 tokens per text
      val w = new World(tokensPerText = 1000000)
      val (code, out) = w.run(indexArgs("--max-estimated-tokens", "2000000"))
      code shouldBe 4
      out should include("Voyage reported 15000000 tokens, over --max-estimated-tokens 2000000")
      out should include("tokens: estimated=")
      out should include("reported=15000000")
      w.voyage.calls.size shouldBe 1
      w.totalVectors shouldBe 0
    }

    "default --batch-size to 50, keep 128 as the maximum, and print the write notice and crash counter" in {
      EmbedOptions.DefaultBatchSize shouldBe 50
      EmbedOptions.MaxBatchSize shouldBe 128
      val parsed = EmbedOptions.parse(indexArgs())
      parsed.toOption.collect { case EmbedCommand.Run(o) => o.batchSize } shouldBe Some(50)
      EmbedOptions.parse(indexArgs("--batch-size", "129")).isLeft shouldBe true
      EmbedOptions.help should include("default 50")
      EmbedOptions.help should include("GRAPH bucket")
      val w = new World()
      val (dryCode, dry) = w.run(dryArgs, Map.empty)
      dryCode shouldBe 0
      dry should include("GRAPH bucket")
      dry should include("tee <file>")
      dry should include("No bucket, vector index or table is created")
      val (code, out) = w.run(indexArgs())
      code shouldBe 0
      out should include("recovered-from-crash=0")
      out should include(s"rag=$RagBucket graph=$GraphBucket")
    }

    "never print the key on any path" in {
      val w = new World()
      val outputs = Vector(
        w.run(indexArgs())._2,
        w.run(dryArgs, Map.empty)._2,
        w.run(indexArgs(), baseEnv - "SC_LOAD_RAG_BUCKET")._2,
        new World(status = Some(401)).run(indexArgs())._2
      )
      outputs.foreach(_ should not include voyageKey)
    }
  }

  // ---- pacing, rate limits, time limit, resume, per-index caps ----------------------------------

  private def tokensPlanned(w: World, extra: Vector[String] = Vector.empty): Long =
    "estimated real tokens=(\\d+)".r
      .findFirstMatchIn(w.run(dryArgs ++ extra, Map.empty)._2)
      .map(_.group(1).toLong)
      .getOrElse(fail("no estimated real tokens line"))

  private def inputsOf(body: String): Vector[String] =
    ujson.read(body)("input").arr.toVector.map(_.str)

  private def tooMany = HttpReply(429, "{}", None)

  "pacing" should {

    "never put more than the token and request budget into any 60 second window" in {
      val w = new World(tokensPerText = 20, callMillis = 500L)
      val tpm = math.max(100L, tokensPlanned(w) / 15 * 4)
      val (code, out) = w.run(
        indexArgs("--voyage-tokens-per-minute", tpm.toString, "--voyage-requests-per-minute", "2")
      )
      info(out)
      code shouldBe 0
      val times = w.voyage.times.toVector
      val tokens = w.voyage.reportedTokens.toVector
      times.size should be > 2
      times.indices.foreach { i =>
        val inWindow =
          times.indices.filter(j => times(j) <= times(i) && times(j) > times(i) - 60000L)
        inWindow.map(tokens).sum should be <= tpm
        inWindow.size should be <= 2
      }
      w.clock.sleeps should not be empty
      w.totalVectors shouldBe 15
    }

    "cut a batch by its factor-adjusted tokens, with --batch-size as the upper bound" in {
      val w = new World()
      val tpm = math.max(100L, tokensPlanned(w) / 15 * 12)
      val args = indexArgs("--voyage-tokens-per-minute", tpm.toString)
      w.run(args)._1 shouldBe 0
      w.voyage.calls.size should be > 1
      w.voyage.calls.foreach { c =>
        val inputs = inputsOf(c._3)
        inputs.size should be <= 50
        inputs.map(EmbedBatching.tokensOf(_, 1.6)).sum should be <= tpm
      }
      // a bigger factor makes the same texts need more requests
      val w2 = new World()
      w2.run(args ++ Vector("--token-estimate-factor", "3.0"))._1 shouldBe 0
      w2.voyage.calls.size should be > w.voyage.calls.size
    }

    "treat an HTTP 429 as a wait that is no error, then retry the same batch" in {
      val w = new World(script = i => if (i == 0) Some(tooMany) else None)
      val (code, out) = w.run(indexArgs("--abort-after-errors", "1"))
      info(out)
      code shouldBe 0
      w.clock.sleeps.count(_ == 65000L) shouldBe 1
      out should include("errors: voyage=0")
      out should include("rate-limit waits=1")
      w.totalVectors shouldBe 15
      // the same request was sent twice, once refused and once accepted
      w.voyage.calls(0)._3 shouldBe w.voyage.calls(1)._3
      w.voyage.calls.size shouldBe 2
      w.progressLines.exists(_.contains("rate limited (HTTP 429)")) shouldBe true
    }

    "honour retry-after on a 429 and not wait a second time in the adapter" in {
      val w = new World(script = i => if (i == 0) Some(HttpReply(429, "{}", Some(7L))) else None)
      val (code, _) = w.run(indexArgs())
      code shouldBe 0
      w.clock.sleeps should contain(8000L)
      w.clock.sleeps should not contain 65000L
      w.voyage.calls.size shouldBe 2 // the adapter's own retry never saw the 429
    }

    "abort cleanly when the bounded 429 waits are exhausted, with no error counted" in {
      val w = new World(script = _ => Some(tooMany))
      val (code, out) = w.run(indexArgs("--max-rate-limit-waits", "3", "--abort-after-errors", "1"))
      info(out)
      code shouldBe 4
      out should include("429 after 3 consecutive waits")
      out should include("errors: voyage=0")
      w.voyage.calls.size shouldBe 4
      w.clock.sleeps.count(_ == 65000L) shouldBe 3
      w.totalVectors shouldBe 0
      out should not include voyageKey
    }

    "still abort at the first 401 with the default pacing" in {
      val w = new World(status = Some(401))
      val (code, _) = w.run(indexArgs())
      code shouldBe 4
      w.voyage.calls.size shouldBe 1
    }

    "stop cleanly at the time limit and resume with no call for the finished items" in {
      val w = new World(callMillis = 61000L)
      val (code, out) = w.run(indexArgs("--batch-size", "4", "--max-run-minutes", "1"))
      info(out)
      code shouldBe 6
      out should include("stopped by time limit; rerun to resume")
      w.voyage.calls.size shouldBe 1
      w.totalVectors shouldBe 4
      val done = inputsOf(w.voyage.calls.head._3).toSet
      val (code2, out2) = w.run(indexArgs("--batch-size", "4"))
      info(out2)
      code2 shouldBe 0
      out2 should include("skipped-unchanged=4")
      w.voyage.calls.size shouldBe 4 // 3 more calls, none for the 4 finished items
      w.voyage.calls.drop(1).flatMap(c => inputsOf(c._3)).toSet.intersect(done) shouldBe empty
      w.totalVectors shouldBe 15
    }

    "resume after an abort in the middle without re-embedding finished items" in {
      var broken = true
      val w = new World(script = i => if (broken && i >= 1) Some(tooMany) else None)
      val (code, _) = w.run(indexArgs("--batch-size", "4", "--max-rate-limit-waits", "0"))
      code shouldBe 4
      w.totalVectors shouldBe 4
      val done = inputsOf(w.voyage.calls.head._3).toSet
      val before = w.voyage.calls.size
      broken = false
      val (code2, out2) = w.run(indexArgs("--batch-size", "4"))
      code2 shouldBe 0
      out2 should include("skipped-unchanged=4")
      w.voyage.calls.drop(before).flatMap(c => inputsOf(c._3)).toSet.intersect(done) shouldBe empty
      w.totalVectors shouldBe 15
    }

    "write a progress line on stderr after every batch, with counts only" in {
      val w = new World()
      val (code, out) = w.run(indexArgs("--batch-size", "4"))
      code shouldBe 0
      w.progressLines.size shouldBe w.voyage.calls.size
      val pattern =
        "progress: batch \\d+ of \\d+ \\(planned\\), texts done=\\d+, vectors written=\\d+, " +
          "tokens reported=\\d+, elapsed=\\S+, estimated remaining=\\S+"
      w.progressLines.foreach(_ should fullyMatch.regex(pattern))
      val all = w.progressLines.mkString("\n")
      all should not include voyageKey
      Vector(RagBucket, GraphBucket, VectorBucket, "arn:", "us-east-2").foreach(
        all should not include _
      )
      out should not include "progress:"
    }

    "print the pacing plan in the dry run" in {
      val (code, out) = new World().run(dryArgs, Map.empty)
      code shouldBe 0
      out should include("estimated real tokens=")
      out should include("--token-estimate-factor 1.6")
      out should include("voyage requests=")
      out should include("minimum wall time=")
      out should include("--voyage-tokens-per-minute 7000")
      out should include("--voyage-requests-per-minute 2")
      out should include("the plan fits --max-run-minutes 240")
      out should include("the plan fits --max-estimated-tokens 2500000")
    }

    "say when the plan does not fit the time limit" in {
      val (_, out) = new World().run(
        dryArgs ++ Vector(
          "--max-run-minutes",
          "1",
          "--voyage-tokens-per-minute",
          "400",
          "--voyage-requests-per-minute",
          "1"
        ),
        Map.empty
      )
      out should include("does NOT fit --max-run-minutes 1")
    }

    "have the documented defaults and bounds" in {
      EmbedOptions.parse(dryArgs) match {
        case Right(EmbedCommand.Run(o)) =>
          o.voyageTokensPerMinute shouldBe 7000L
          o.voyageRequestsPerMinute shouldBe 2
          o.tokenEstimateFactor shouldBe 1.6
          o.maxRateLimitWaits shouldBe 10
          o.maxRunMinutes shouldBe 240
          o.maxEstimatedTokens shouldBe 2500000L
        case other => fail(s"unexpected $other")
      }
      EmbedOptions.parse(dryArgs ++ Vector("--token-estimate-factor", "0.5")).isLeft shouldBe true
      EmbedOptions.parse(dryArgs ++ Vector("--max-run-minutes", "0")).isLeft shouldBe true
      EmbedOptions.help should include("--voyage-tokens-per-minute")
      EmbedOptions.help should include("HOW TO RESUME")
      EmbedOptions.help should include("--per-index-caps")
    }
  }

  "per-index caps" should {
    val profile = "researcher-profile-v1"
    val community = "collaboration-community-v1"

    "select per index in a dry run, show selected of available, and count a cap of 0 as none" in {
      val w = new World()
      val (code, out) =
        w.run(dryArgs ++ Vector("--per-index-caps", s"$profile=2,$community=0"), Map.empty)
      info(out)
      code shouldBe 0
      out should include("texts to embed=8")
      out should include(s"$profile=2/6 (cap 2)")
      out should include(s"$community=0/3 (cap 0)")
      out should include("paper-abstract-v1=3/3 (no cap)")
      out should include("topic-institution-summary-v1=0/0 (no cap)")
    }

    "keep every text of an index that is not listed or whose cap is larger" in {
      val (_, out) =
        new World().run(dryArgs ++ Vector("--per-index-caps", s"$profile=99"), Map.empty)
      out should include("texts to embed=15")
    }

    "refuse an unknown index name, a repeated name and a bad count" in {
      val w = new World()
      val (code, out) = w.run(dryArgs ++ Vector("--per-index-caps", "nonsense-v9=3"), Map.empty)
      code shouldBe 2
      out should include("'nonsense-v9' is not a vector index")
      out should include(profile)
      EmbedOptions
        .parse(dryArgs ++ Vector("--per-index-caps", s"$profile=1,$profile=2"))
        .isLeft shouldBe true
      EmbedOptions.parse(dryArgs ++ Vector("--per-index-caps", s"$profile=-1")).isLeft shouldBe true
      EmbedOptions.parse(dryArgs ++ Vector("--per-index-caps", s"$profile")).isLeft shouldBe true
    }

    "combine with --max-texts, which applies after the caps" in {
      val (_, out) = new World().run(
        dryArgs ++ Vector("--per-index-caps", s"$profile=4", "--max-texts", "5"),
        Map.empty
      )
      out should include("texts to embed=5")
      out should include("TRUNCATED from 13")
    }

    "be deterministic and apply before batching, estimates and the writes" in {
      val caps = Vector("--per-index-caps", s"$profile=2,$community=1")
      val a = new World()
      val b = new World()
      val dryA =
        a.run(dryArgs ++ caps, Map.empty)._2.linesIterator.filterNot(_.contains("run-")).toVector
      val dryB =
        b.run(dryArgs ++ caps, Map.empty)._2.linesIterator.filterNot(_.contains("run-")).toVector
      dryA shouldBe dryB
      tokensPlanned(a, caps) should be < tokensPlanned(new World())
      val (code, out) = a.run(indexArgs(caps*))
      code shouldBe 0
      out should include("vectors embedded and written=9") // 15 - 4 - 2
      a.voyage.calls.flatMap(c => inputsOf(c._3)).size shouldBe 9
      a.totalVectors shouldBe 9
      a.vectors.vectorCount(VectorBucket, profile) shouldBe 2
      a.vectors.vectorCount(VectorBucket, community) shouldBe 1
    }

    "include the texts of an earlier --max-texts run, so the rerun skips them" in {
      // The earlier run took the first 4 texts of the whole work-item-id order. A text's place in
      // its own index's order is never later than its place in the whole order, so every index
      // whose cap is at least 4 (or holds all its texts) contains those texts again.
      val w = new World()
      w.run(indexArgs("--max-texts", "4"))._1 shouldBe 0
      val first = w.voyage.calls.flatMap(c => inputsOf(c._3)).toSet
      first.size shouldBe 4
      val before = w.voyage.calls.size
      val caps = Vector(profile, community, "collaboration-path-v1", "paper-abstract-v1")
        .map(i => s"$i=4")
        .mkString(",")
      val (code, out) = w.run(indexArgs("--per-index-caps", caps))
      info(out)
      code shouldBe 0
      out should include("skipped-unchanged=4")
      out should include("vectors embedded and written=9")
      val second = w.voyage.calls.drop(before).flatMap(c => inputsOf(c._3)).toSet
      second.intersect(first) shouldBe empty
      w.totalVectors shouldBe 13
    }

    "resume a capped run: the same texts are selected, so nothing is re-embedded" in {
      val caps = Vector("--per-index-caps", s"$profile=3")
      val w = new World()
      w.run(indexArgs(caps*))._1 shouldBe 0
      val calls = w.voyage.calls.size
      val (code, out) = w.run(indexArgs(caps*))
      code shouldBe 0
      w.voyage.calls.size shouldBe calls
      out should include("vectors embedded and written=0")
      out should include("skipped-unchanged=12")
    }
  }

  "query" should {

    "embed one query text as a query and print ids, distances and provenance fields" in {
      val w = new World()
      w.run(indexArgs())._1 shouldBe 0
      val before = w.voyage.calls.size
      val (code, out) = w.run(
        Vector("--stage", "query", "--execute", "--query-text", "analytical engine", "--top-k", "3")
      )
      info(out)
      code shouldBe 0
      w.voyage.calls.size shouldBe before + 1
      val body = ujson.read(w.voyage.calls.last._3)
      body("input_type").str shouldBe "query"
      body("input").arr.size shouldBe 1
      out should include("results=3")
      out should include("key=")
      out should include("distance=")
      out should include("documentType=paper-abstract")
      out should include("provenance: source=")
      out should include("runId=")
      out should include("text: key=embedding-text/")
      out should not include voyageKey
      w.vectors.queryCalls.get shouldBe 1
    }

    "query another named index" in {
      val w = new World()
      w.run(indexArgs())._1 shouldBe 0
      val (code, out) = w.run(
        Vector(
          "--stage",
          "query",
          "--execute",
          "--query-text",
          "who works with Ada",
          "--index",
          "researcher-profile-v1"
        )
      )
      code shouldBe 0
      out should include("index=researcher-profile-v1")
      out should include("documentType=researcher-profile")
    }

    "accept the experimental --filter-kind and mark it" in {
      val w = new World()
      w.run(indexArgs())._1 shouldBe 0
      val (code, out) = w.run(
        Vector(
          "--stage",
          "query",
          "--execute",
          "--query-text",
          "analytical engine",
          "--filter-kind",
          VectorDocumentType.PaperAbstract.wire
        )
      )
      code shouldBe 0
      out should include("(EXPERIMENTAL)")
    }

    "refuse an unknown --filter-kind and an unknown --index before any call" in {
      val w = new World()
      val base = Vector("--stage", "query", "--execute", "--query-text", "x")
      w.run(base ++ Vector("--filter-kind", "nonsense"))._1 shouldBe 2
      w.run(base ++ Vector("--index", "nonsense"))._1 shouldBe 2
      w.clientsBuilt.get shouldBe 0
      w.voyage.calls shouldBe empty
    }

    "need --execute and the key, and refuse before any call" in {
      val w = new World()
      w.run(Vector("--stage", "query", "--query-text", "x"))._1 shouldBe 2
      w.run(
        Vector("--stage", "query", "--execute", "--query-text", "x"),
        baseEnv - EmbedEnv.VoyageKey
      )._1 shouldBe 2
      w.run(Vector("--stage", "query", "--execute"))._1 shouldBe 2 // no --query-text
      w.clientsBuilt.get shouldBe 0
      w.voyage.calls shouldBe empty
    }

    "stop at a 401 and print no key" in {
      val w = new World(status = Some(401))
      val (code, out) =
        w.run(Vector("--stage", "query", "--execute", "--query-text", "analytical engine"))
      code shouldBe 4
      out should include("HTTP 401")
      out should not include voyageKey
      w.voyage.calls.size shouldBe 1
    }
  }

  "the guards" should {
    "abort when the estimated tokens would pass the budget, before the call" in {
      val guard = new EmbedGuard(maxEstimatedTokens = 10, abortAfterErrors = 5)
      guard.charge(Vector("a" * 40)) // 10 tokens, exactly the budget
      val e = intercept[EmbedAbort](guard.charge(Vector("b")))
      e.reason should include("--max-estimated-tokens")
    }

    "abort at the first 401 or 403 and at N errors" in {
      val g = new EmbedGuard(1000, 3)
      intercept[EmbedAbort](
        g.failure("voyage rejected the credentials (HTTP 403)")
      ).reason should include("403")
      val h = new EmbedGuard(1000, 2)
      h.failure("voyage returned HTTP 503")
      intercept[EmbedAbort](h.failure("voyage returned HTTP 503")).reason should include("2 errors")
    }

    "estimate four characters per token, rounded up" in {
      TokenEstimate.of("") shouldBe 0L
      TokenEstimate.of("abcd") shouldBe 1L
      TokenEstimate.of("abcde") shouldBe 2L
    }

    "refuse createIndex and every operation outside the four allowed" in {
      val client = new GuardedS3VectorsClient(
        new FakeS3VectorsClient,
        new scholarchain.storage.load.RunGuard(5, 5)
      )
      intercept[EmbedAbort](
        client.createIndex(
          software.amazon.awssdk.services.s3vectors.model.CreateIndexRequest.builder
            .indexName("x")
            .build
        )
      )
      intercept[UnsupportedOperationException](
        client.deleteIndex(
          software.amazon.awssdk.services.s3vectors.model.DeleteIndexRequest.builder.build
        )
      )
    }
  }

  "the manifest source" should {
    "refuse a missing export root and an export that has no manifest" in {
      val src = new ManifestSummarySource()
      val base = EmbedOptions.parse(Vector("--export-root", "/definitely/not/here")).toOption.get
      base match {
        case EmbedCommand.Run(o) =>
          src.read(o).isLeft shouldBe true
        case _ => fail("expected a run command")
      }
    }
  }

  "the options" should {
    "default to a dry run with the documented caps" in {
      EmbedOptions.parse(dryArgs) match {
        case Right(EmbedCommand.Run(o)) =>
          o.stage shouldBe EmbedStage.DryRun
          o.execute shouldBe false
          o.maxTexts shouldBe 10000
          o.maxEstimatedTokens shouldBe EmbedOptions.DefaultMaxEstimatedTokens
        case other => fail(s"unexpected $other")
      }
    }

    "refuse a repeated flag, an unknown flag and query flags on another stage" in {
      EmbedOptions
        .parse(dryArgs ++ Vector("--max-texts", "1", "--max-texts", "2"))
        .isLeft shouldBe true
      EmbedOptions.parse(dryArgs :+ "--nonsense").isLeft shouldBe true
      EmbedOptions.parse(dryArgs ++ Vector("--query-text", "x")).isLeft shouldBe true
    }
  }
}
