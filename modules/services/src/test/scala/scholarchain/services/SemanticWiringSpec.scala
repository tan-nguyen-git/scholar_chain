package scholarchain.services

import scala.collection.mutable

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import scholarchain.core.config.ScholarChainConfigLoader
import scholarchain.core.model.{VectorIndexName, VectorQuery}
import scholarchain.core.ports.{ObjectContent, ObjectPutRequest, ObjectRef, StorageError}
import scholarchain.rag.hosted.{HttpReply, HttpTransport, TransportFailure}
import scholarchain.rag.runtime.RuntimeFixtures
import scholarchain.storage.fakes.{FakeS3Client, FakeS3VectorsClient}
import scholarchain.storage.load.LoadSettings
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3vectors.S3VectorsClient

/**
 * The semantic-retrieval wiring of the composition root (Phase 15), over fakes only: a fake Voyage
 * transport, fake storage clients and the rag fixtures. No AWS, no network, generated keys.
 */
final class SemanticWiringSpec extends AnyWordSpec with Matchers {

  private final class FakeVoyage extends HttpTransport {
    def postJson(
        url: String,
        headers: Map[String, String],
        body: String,
        timeoutMillis: Long
    ): Either[TransportFailure, HttpReply] = {
      val v = ujson.Arr.from((0 until 256).map(j => ujson.Num(j / 1000.0)))
      Right(
        HttpReply(
          200,
          ujson.write(
            ujson.Obj(
              "data" -> ujson.Arr(ujson.Obj("index" -> 0, "embedding" -> v)),
              "usage" -> ujson.Obj("total_tokens" -> 5)
            )
          ),
          None
        )
      )
    }
  }

  /** Records what it was asked for; hands out the rag fixture vectors and texts. */
  private final class RecordingFactory extends SemanticFactory {
    val seen = mutable.ArrayBuffer.empty[LoadSettings]
    var closed = 0
    private val w = RuntimeFixtures.world()
    def build(settings: LoadSettings): Either[String, SemanticBackends] = {
      seen += settings
      Right(new SemanticBackends(w.vectors, w.texts, () => closed += 1))
    }
  }

  private val configPath =
    getClass.getResource("/config/scholarchain-test.conf").getPath
  private val model = "test-model-id-1"

  private def baseEnv =
    Map(
      ScholarChainConfigLoader.ConfigFileEnv -> configPath,
      ServiceSettings.QueryTokenEnv -> TestWorld.generatedToken(),
      ServiceSettings.ReadTokenEnv -> TestWorld.generatedToken()
    )

  private def hostedEnv =
    baseEnv ++ Map(
      ServiceSettings.AnthropicKeyEnv -> TestWorld.generatedToken(),
      ServiceSettings.VoyageKeyEnv -> TestWorld.generatedToken(),
      ServiceSettings.ProvidersEnv -> "hosted",
      ServiceSettings.AnthropicModelEnv -> model
    )

  private def argv(extra: String*): Vector[String] =
    Vector("--export-dir", "/x", "--spark-run", RuntimeFixtures.SparkRun, "--port", "0") ++ extra

  private val w = RuntimeFixtures.world()
  private val load: (Main.Args, scholarchain.core.config.ScholarChainConfig) => Either[
    String,
    Main.LocalData
  ] = (_, _) => Right(Main.LocalData(w.graph, w.directory, TestWorld.runtime.graphSources))

  private def start(
      args: Vector[String],
      env: Map[String, String],
      factory: SemanticFactory,
      log: String => Unit = _ => ()
  ) = Main.start(args, env, Map.empty, load, log, new FakeVoyage, factory)

  "SemanticWiring.enabled" should {
    "default to on with hosted providers and off with local ones" in {
      SemanticWiring.enabled(Map.empty, ProviderMode.Hosted) shouldBe Right(true)
      SemanticWiring.enabled(Map.empty, ProviderMode.Local) shouldBe Right(false)
    }
    "honour on and off, refuse on with local providers and any other value" in {
      SemanticWiring.enabled(Map(SemanticWiring.Env -> "off"), ProviderMode.Hosted) shouldBe
        Right(false)
      SemanticWiring.enabled(Map(SemanticWiring.Env -> " ON "), ProviderMode.Hosted) shouldBe
        Right(true)
      SemanticWiring
        .enabled(Map(SemanticWiring.Env -> "on"), ProviderMode.Local)
        .left
        .toOption
        .get should include(SemanticWiring.Env)
      SemanticWiring
        .enabled(Map(SemanticWiring.Env -> "maybe"), ProviderMode.Hosted)
        .left
        .toOption
        .get should not include "maybe"
    }
  }

  "Main.start with hosted providers" should {
    "wire the vector store, the query embedder and the text store, and close them on stop" in {
      val factory = new RecordingFactory
      val lines = mutable.ArrayBuffer.empty[String]
      val running = Main
        .launch(argv(), hostedEnv, Map.empty, line => lines += line, load, new FakeVoyage, factory)
        .fold(code => fail(s"refused with $code: ${lines.mkString(" | ")}"), identity)
      try {
        running.semantic should not be empty
        factory.seen.size shouldBe 1
        // The names come from the typed configuration (the test configuration here).
        factory.seen.head.vectorBucket shouldBe Some("test-vector-bucket")
        factory.seen.head.ragBucket shouldBe Some("test-rag-bucket")
        factory.seen.head.region shouldBe Some("us-east-1")
        lines.mkString("\n") should include("semantic retrieval is wired")
        running.composition.runtime.textPointerBuckets shouldBe Set("test-rag-bucket")
      } finally running.stop()
      factory.closed shouldBe 1
    }

    "build no semantic adapter when SC_SEMANTIC_RETRIEVAL is off" in {
      val factory = new RecordingFactory
      val lines = mutable.ArrayBuffer.empty[String]
      val running = Main
        .launch(
          argv(),
          hostedEnv + (SemanticWiring.Env -> "off"),
          Map.empty,
          line => lines += line,
          load,
          new FakeVoyage,
          factory
        )
        .fold(code => fail(s"refused with $code"), identity)
      try {
        running.semantic shouldBe None
        factory.seen shouldBe empty
        lines.mkString("\n") should include("semantic retrieval is NOT wired")
      } finally running.stop()
    }

    "refuse a RAG bucket override that is not the configured one" in {
      val r = start(
        argv(),
        hostedEnv + ("SC_LOAD_RAG_BUCKET" -> "some-other-bucket"),
        new RecordingFactory
      )
      val msg = r.left.toOption.getOrElse(fail("must be refused"))
      msg should include("SC_LOAD_RAG_BUCKET")
      msg should not include "some-other-bucket"
    }

    "refuse a vector bucket or region override that is not the configured one" in {
      val v = start(
        argv(),
        hostedEnv + ("SC_LOAD_VECTOR_BUCKET" -> "other-vectors"),
        new RecordingFactory
      )
      val vm = v.left.toOption.getOrElse(fail("must be refused"))
      vm should include("SC_LOAD_VECTOR_BUCKET")
      vm should not include "other-vectors"
      val r = start(argv(), hostedEnv + ("SC_LOAD_REGION" -> "eu-west-9"), new RecordingFactory)
      val rm = r.left.toOption.getOrElse(fail("must be refused"))
      rm should include("SC_LOAD_REGION")
      rm should not include "eu-west-9"
    }

    "take missing names from the loaded configuration (system-property-only configuration)" in {
      // LoadSettings.resolve sees no typed configuration without SCHOLARCHAIN_* env, so every name
      // is absent there; they are filled from the configuration Main loaded.
      val config = ScholarChainConfigLoader
        .load(Map(ScholarChainConfigLoader.ConfigFileEnv -> configPath), Map.empty)
        .fold(e => fail(e.message), identity)
      val factory = new RecordingFactory
      val built = SemanticWiring.build(Map.empty, config, factory).fold(e => fail(e), identity)
      factory.seen.head.region shouldBe Some(config.application.region)
      factory.seen.head.vectorBucket shouldBe Some(config.s3Vectors.vectorBucket)
      factory.seen.head.ragBucket shouldBe Some(config.storage.ragBucket)
      built.close()
    }

    "refuse a vector model label that is not the embedder's" in {
      val r = start(
        argv(),
        hostedEnv + ("SC_LOAD_VECTOR_MODEL_LABEL" -> "other.v1-d1024"),
        new RecordingFactory
      )
      r.isLeft shouldBe true
    }

    "pass a factory refusal through without a value" in {
      val failing = new SemanticFactory {
        def build(s: LoadSettings): Either[String, SemanticBackends] =
          Left("SC_LOAD_REGION is required")
      }
      start(argv(), hostedEnv, failing).left.toOption.get should include("SC_LOAD_REGION")
    }
  }

  "Main.start with local providers (the default)" should {
    "build no semantic adapter, and need no AWS" in {
      val factory = new RecordingFactory
      val running = start(argv(), baseEnv, factory).fold(e => fail(e), identity)
      try {
        running.semantic shouldBe None
        factory.seen shouldBe empty
      } finally running.stop()
    }

    "refuse SC_SEMANTIC_RETRIEVAL=on" in {
      start(argv(), baseEnv + (SemanticWiring.Env -> "on"), new RecordingFactory).isLeft shouldBe
        true
    }
  }

  "the AWS semantic factory over fake clients" should {
    final class Clients(val s3c: FakeS3Client, val vec: FakeS3VectorsClient) extends EmbedClients {
      val regions = mutable.ArrayBuffer.empty[String]
      var closed = 0
      def s3(region: String): S3Client = { regions += region; s3c }
      def s3Vectors(region: String): S3VectorsClient = { regions += region; vec }
      def close(): Unit = closed += 1
    }

    def settings: LoadSettings =
      LoadSettings
        .resolve(baseEnv, None)
        .fold(e => fail(e), identity)

    "read texts and answer vector describe/query, but refuse every write" in {
      val clients = new Clients(new FakeS3Client, new FakeS3VectorsClient)
      val backends = SemanticFactory.aws(() => clients).build(settings).fold(e => fail(e), identity)
      clients.regions.toSet shouldBe Set("us-east-1")
      backends.vectors.vectorBucket shouldBe "test-vector-bucket"

      val ref = ObjectRef("test-rag-bucket", "texts/none.txt")
      backends.texts.exists(ref, None) shouldBe Right(false)

      val prov = scholarchain.core.model.Provenance
        .create(
          TestWorld.runtime.graphSources,
          TestWorld.runtime.runtimeRunId,
          "test-transformation",
          "v1",
          None
        )
        .fold(e => fail(e.message), identity)
      val put = backends.texts.put(
        ObjectPutRequest(ref, ObjectContent.utf8("x").toOption.get, "text/plain", prov, true)
      )
      put shouldBe Left(
        StorageError.invalidRequest("object-store", "the semantic text store is read-only")
      )
      clients.s3c.putCalls.get shouldBe 0

      val index = VectorIndexName.PaperAbstractV1
      val spec = scholarchain.core.Fixtures.vectorIndexSpec
      val record = RuntimeFixtures.semanticRun.records.head
      backends.vectors.createIndex(spec) shouldBe Left(ReadOnlyVectorStore.refusal("createIndex"))
      backends.vectors.upsert(index, Vector.empty) shouldBe
        Left(ReadOnlyVectorStore.refusal("upsert"))
      backends.vectors.upsert(index, Vector(record)) shouldBe
        Left(ReadOnlyVectorStore.refusal("upsert"))
      backends.vectors.describeIndex(index) shouldBe Left(
        ReadOnlyVectorStore.refusal("describeIndex")
      )
      ReadOnlyVectorStore.refusal("upsert").render should include("only queries")
      // None of the refused calls reached the client.
      clients.vec.createCalls.get shouldBe 0
      clients.vec.putCalls.get shouldBe 0
      clients.vec.getIndexCalls.get shouldBe 0

      // A query is delegated (the fake answers it); it must never create or write anything.
      val _ = backends.vectors.query(
        VectorQuery(
          index,
          Vector.fill(256)(0.1),
          3,
          scholarchain.core.model.VectorFilter.empty,
          includeMetadata = true
        )
      )
      clients.vec.queryCalls.get should be > 0
      clients.vec.createCalls.get shouldBe 0
      clients.vec.putCalls.get shouldBe 0

      backends.close()
      clients.closed shouldBe 1
    }

    "close the first client and refuse (no stack trace) when building a later one throws" in {
      final class Throwing extends EmbedClients {
        var closed = 0
        def s3(region: String): S3Client = new FakeS3Client
        def s3Vectors(region: String): S3VectorsClient =
          throw new IllegalStateException("secret-looking-value-sk-123")
        def close(): Unit = closed += 1
      }
      val t = new Throwing
      val r = SemanticFactory.aws(() => t).build(settings)
      val msg = r.left.toOption.getOrElse(fail("must be a refusal"))
      msg should include("IllegalStateException")
      msg should include(SemanticWiring.Env)
      msg should not include "secret-looking-value-sk-123"
      t.closed shouldBe 1
      // A close() that throws during that cleanup does not turn the refusal into a throw.
      final class ThrowingClose extends EmbedClients {
        def s3(region: String): S3Client = new FakeS3Client
        def s3Vectors(region: String): S3VectorsClient = throw new IllegalStateException("a")
        def close(): Unit = throw new IllegalStateException("close-failed")
      }
      val both = SemanticFactory.aws(() => new ThrowingClose).build(settings)
      both.left.toOption.getOrElse(fail("must be a refusal")) should not include "close-failed"
      // The client factory itself throwing is a refusal too.
      SemanticFactory
        .aws(() => throw new IllegalStateException("x"))
        .build(settings)
        .isLeft shouldBe true
    }

    "name the missing variable when a bucket is unknown" in {
      val none = settings.copy(vectorBucket = None)
      SemanticFactory
        .aws(() => new Clients(new FakeS3Client, new FakeS3VectorsClient))
        .build(none)
        .left
        .toOption
        .get should include("SC_LOAD_VECTOR_BUCKET")
    }
  }

  "the bind environment" should {
    "refuse SC_BIND_HOST=0.0.0.0 without the opt-in" in {
      val r = start(argv(), baseEnv + (Main.BindHostEnv -> "0.0.0.0"), new RecordingFactory)
      r.left.toOption.get should include("loopback")
    }

    "bind the wildcard with SC_BIND_HOST, SC_PORT and the opt-in, and let a flag win" in {
      val env = baseEnv ++ Map(
        Main.BindHostEnv -> "0.0.0.0",
        Main.AllowNonLoopbackEnv -> "true",
        Main.PortEnv -> "0"
      )
      val noPortFlag = Vector("--export-dir", "/x", "--spark-run", RuntimeFixtures.SparkRun)
      val a = start(noPortFlag, env, new RecordingFactory).fold(e => fail(e), identity)
      try {
        a.composition.settings.bindHost shouldBe "0.0.0.0"
        a.composition.settings.allowNonLoopbackBind shouldBe true
      } finally a.stop()
      // The flag beats the variable: 127.0.0.1 is bound, and with the opt-in taken from the
      // variable the start is refused as inert (the opt-in needs a non-loopback host).
      val inert = start(argv("--bind-host", "127.0.0.1"), env, new RecordingFactory)
      inert.left.toOption.get should include("--allow-non-loopback-bind needs a non-loopback")
      // Without the opt-in the flag's loopback address is the one bound.
      val flagged = start(
        argv("--bind-host", "127.0.0.1"),
        env - Main.AllowNonLoopbackEnv,
        new RecordingFactory
      ).fold(e => fail(e), identity)
      try {
        flagged.composition.settings.bindHost shouldBe "127.0.0.1"
        flagged.composition.settings.allowNonLoopbackBind shouldBe false
        flagged.binding.localAddress.getAddress.getHostAddress shouldBe "127.0.0.1"
      } finally flagged.stop()
    }

    "let the --port flag beat SC_PORT, and use SC_PORT when no flag is given" in {
      val taken = start(argv(), baseEnv, new RecordingFactory).fold(e => fail(e), identity)
      val freePort = taken.port
      taken.stop()
      val noPortFlag = Vector("--export-dir", "/x", "--spark-run", RuntimeFixtures.SparkRun)
      // The flag (0, an ephemeral port) wins over a variable naming a fixed port.
      val byFlag = start(
        argv(),
        baseEnv + (Main.PortEnv -> freePort.toString),
        new RecordingFactory
      ).fold(e => fail(e), identity)
      try {
        byFlag.composition.settings.bindPort shouldBe 0
        byFlag.port should be > 0
      } finally byFlag.stop()
      // No flag: the variable is used (the port just released).
      val byEnv =
        start(noPortFlag, baseEnv + (Main.PortEnv -> freePort.toString), new RecordingFactory)
          .fold(e => fail(e), identity)
      try {
        byEnv.composition.settings.bindPort shouldBe freePort
        byEnv.port shouldBe freePort
      } finally byEnv.stop()
    }

    "close the semantic adapters and refuse when the bind fails after they were built" in {
      val first = start(argv(), hostedEnv, new RecordingFactory).fold(e => fail(e), identity)
      try {
        val factory = new RecordingFactory
        val r = start(
          Vector("--export-dir", "/x", "--spark-run", RuntimeFixtures.SparkRun) ++
            Vector("--port", first.port.toString),
          hostedEnv,
          factory
        )
        r.left.toOption.getOrElse(fail("the bind must fail")) should include("could not start")
        factory.seen.size shouldBe 1
        factory.closed shouldBe 1
      } finally first.stop()
    }

    "report a failing cleanup after a failed start by class name only, and still refuse" in {
      val first = start(argv(), hostedEnv, new RecordingFactory).fold(e => fail(e), identity)
      try {
        val w2 = RuntimeFixtures.world()
        val failingClose = new SemanticFactory {
          def build(s: LoadSettings): Either[String, SemanticBackends] =
            Right(
              new SemanticBackends(
                w2.vectors,
                w2.texts,
                () => throw new IllegalStateException("close-message-should-not-appear")
              )
            )
        }
        val lines = mutable.ArrayBuffer.empty[String]
        val r = start(
          Vector("--export-dir", "/x", "--spark-run", RuntimeFixtures.SparkRun) ++
            Vector("--port", first.port.toString),
          hostedEnv,
          failingClose,
          line => lines += line
        )
        r.left.toOption.getOrElse(fail("the bind must fail")) should include("could not start")
        val all = lines.mkString("\n")
        all should include("cleanup after the failed start also failed (IllegalStateException)")
        all should not include "close-message-should-not-appear"
      } finally first.stop()
    }

    "run the remaining steps of Running.stop when one fails, then rethrow" in {
      val w2 = RuntimeFixtures.world()
      val failingClose = new SemanticFactory {
        def build(s: LoadSettings): Either[String, SemanticBackends] =
          Right(
            new SemanticBackends(w2.vectors, w2.texts, () => throw new IllegalStateException("x"))
          )
      }
      val running = start(argv(), hostedEnv, failingClose).fold(e => fail(e), identity)
      val port = running.port
      intercept[IllegalStateException](running.stop())
      // The steps after the failing one ran: the actor system is terminated, and the port is free.
      running.system.whenTerminated.isCompleted shouldBe true
      val again =
        start(
          Vector("--export-dir", "/x", "--spark-run", RuntimeFixtures.SparkRun) ++
            Vector("--port", port.toString),
          baseEnv,
          new RecordingFactory
        ).fold(e => fail(e), identity)
      again.stop()
    }

    "close every step of a stop even when one throws, and rethrow the first failure" in {
      val ran = mutable.ArrayBuffer.empty[String]
      val boom = new IllegalStateException("unbind failed")
      val thrown = intercept[IllegalStateException] {
        Main.closeAll(
          Vector(
            () => { ran += "a"; () },
            () => throw boom,
            () => { ran += "composition"; () },
            () => { ran += "semantic"; () }
          )
        )
      }
      thrown shouldBe boom
      ran.toVector shouldBe Vector("a", "composition", "semantic")
    }

    "keep loopback and port 8080 defaults when nothing is set" in {
      val parsed = Main.parseArgs(argv()).toOption.get
      parsed.bindHost shouldBe "127.0.0.1"
      ServiceSettings.default.bindPort shouldBe 8080
    }

    "refuse a bad SC_PORT or SC_ALLOW_NON_LOOPBACK_BIND, naming the variable only" in {
      val noPortFlag = Vector("--export-dir", "/x", "--spark-run", RuntimeFixtures.SparkRun)
      val p = start(noPortFlag, baseEnv + (Main.PortEnv -> "99999"), new RecordingFactory)
      p.left.toOption.get should include(Main.PortEnv)
      val a =
        start(argv(), baseEnv + (Main.AllowNonLoopbackEnv -> "yes-secretish"), new RecordingFactory)
      a.left.toOption.get should include(Main.AllowNonLoopbackEnv)
      a.left.toOption.get should not include "yes-secretish"
    }
  }
}
