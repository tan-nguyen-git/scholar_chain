package scholarchain.core

import java.io.File

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.core.config.{ScholarChainConfig, ScholarChainConfigLoader}
import scholarchain.core.validation.{ErrorCode, ValidationErrors}

/**
 * Configuration contract: layer precedence, required keys, schema version, ranges. The process
 * environment is never read or mutated: every test injects its own environment and properties.
 */
class ConfigSpec extends AnyFunSuite with Matchers {
  import ScholarChainConfig.{envName, propertyName}

  private def resource(name: String): String =
    new File(getClass.getResource(s"/config/$name").toURI).getAbsolutePath

  private val testFile = resource("scholarchain-test.conf")
  private val fileEnv = Map(ScholarChainConfigLoader.ConfigFileEnv -> testFile)

  private def load(
      env: Map[String, String] = fileEnv,
      props: Map[String, String] = Map.empty
  ): Either[ValidationErrors, ScholarChainConfig] = ScholarChainConfigLoader.load(env, props)

  private def ok(r: Either[ValidationErrors, ScholarChainConfig]): ScholarChainConfig =
    r.fold(e => fail(e.message), identity)

  private def codes(r: Either[ValidationErrors, ScholarChainConfig]): Set[ErrorCode] =
    r.fold(_.codes, _ => Set.empty)

  private def paths(r: Either[ValidationErrors, ScholarChainConfig]): Vector[String] =
    r.fold(_.errors.map(_.path), _ => Vector.empty)

  test("the versioned HOCON file loads into a typed configuration") {
    val c = ok(load())
    c.configVersion shouldBe 3
    c.storage.rawBucket shouldBe "test-raw-bucket"
    c.neptune.graphName shouldBe "scholarchain-graph"
    c.neptune.port shouldBe 8182
    c.dynamodb.runLedgerTable shouldBe "test-run-ledger"
    c.dynamodb.entityLinkCacheTable shouldBe "test-entity-link-cache"
    c.dynamodb.querySessionTable shouldBe "test-query-session"
    c.dynamodb.evidenceBundleTable shouldBe "test-evidence-bundle"
    c.dynamodb.artifactRegistryTable shouldBe "test-artifact-registry"
    c.dynamodb.queryJobTable shouldBe "test-query-job"
    c.dynamodb.idempotencyTable shouldBe "test-idempotency"
    c.dynamodb.evidenceIndexTable shouldBe "test-evidence-index"
    c.operations.synchronousDeadlineMs shouldBe 15000
    c.operations.jobDeadlineMs shouldBe 120000
    c.operations.queryJobTtlSeconds shouldBe 86400
    c.operations.idempotencyTtlSeconds shouldBe 86400
    c.entityResolution.acceptThreshold shouldBe 0.9
    c.s3Vectors.indexes.topicInstitutions shouldBe "topic-institution-summary-v1"
    c.graph.windowStartYear shouldBe 2015
    c.bridge.randomSeed shouldBe 42L
  }

  test("key naming: environment variables and system properties") {
    envName("storage.rawBucket") shouldBe "SCHOLARCHAIN_STORAGE_RAW_BUCKET"
    envName("s3Vectors.indexes.topicInstitutions") shouldBe
      "SCHOLARCHAIN_S3_VECTORS_INDEXES_TOPIC_INSTITUTIONS"
    envName("configVersion") shouldBe "SCHOLARCHAIN_CONFIG_VERSION"
    propertyName("neptune.port") shouldBe "scholarchain.neptune.port"
    ScholarChainConfig.KeyNames.map(envName).distinct.size shouldBe ScholarChainConfig.KeyNames.size
  }

  test("precedence: environment variable overrides the file") {
    val env = fileEnv + (envName("storage.rawBucket") -> "env-raw-bucket")
    ok(load(env)).storage.rawBucket shouldBe "env-raw-bucket"
  }

  test("precedence: system property overrides the environment variable and the file") {
    val env = fileEnv + (envName("storage.rawBucket") -> "env-raw-bucket")
    val props = Map(propertyName("storage.rawBucket") -> "prop-raw-bucket")
    ok(load(env, props)).storage.rawBucket shouldBe "prop-raw-bucket"
    ok(load(fileEnv, props)).storage.rawBucket shouldBe "prop-raw-bucket"
  }

  test("precedence holds for numeric keys too") {
    val env = fileEnv + (envName("neptune.port") -> "8183")
    ok(load(env)).neptune.port shouldBe 8183
    ok(load(env, Map(propertyName("neptune.port") -> "8184"))).neptune.port shouldBe 8184
  }

  test("file substitutions resolve against the injected environment only") {
    ok(load(fileEnv + ("SC_TEST_RAW_BUCKET" -> "subst-raw-bucket"))).storage.rawBucket shouldBe
      "subst-raw-bucket"
    ok(load()).storage.rawBucket shouldBe "test-raw-bucket"
  }

  test("environment variables alone form a complete configuration (no file needed)") {
    val full = ok(load())
    val env = ScholarChainConfig.KeyNames.map { k =>
      envName(k) -> ScholarChainConfig.render(full)(k)
    }.toMap
    ok(load(env)) shouldBe full
  }

  test("no built-in defaults: with no layers every required key is reported missing") {
    val r = load(Map.empty)
    codes(r) shouldBe Set(ErrorCode.Missing)
    val msg = r.fold(_.message, _ => "")
    ScholarChainConfig.KeyNames.foreach(k => msg should include(k))
    msg should include("SCHOLARCHAIN_STORAGE_RAW_BUCKET")
  }

  test("a partial file fails fast and lists exactly the missing keys") {
    val r =
      load(Map(ScholarChainConfigLoader.ConfigFileEnv -> resource("scholarchain-partial.conf")))
    codes(r) shouldBe Set(ErrorCode.Missing)
    val missing = paths(r).flatMap(_.split(',')).toSet
    missing should contain("storage.rawBucket")
    missing should contain("models.synthesisModel")
    missing should contain("bridge.randomSeed")
    missing should not contain "application.environment"
    missing.size shouldBe ScholarChainConfig.KeyNames.size - 3
  }

  test("unsupported configVersion is rejected, including the superseded versions 1 and 2") {
    for (v <- Seq("1", "2", "4", "0")) withClue(s"configVersion $v: ") {
      codes(load(fileEnv + (envName("configVersion") -> v))) shouldBe
        Set(ErrorCode.UnsupportedSchemaVersion)
    }
    ScholarChainConfig.CurrentVersion shouldBe 3
    ScholarChainConfig.SupportedVersions shouldBe Set(3)
  }

  test("the service keys of version 3 are required, named and validated") {
    val added = Vector(
      "dynamodb.queryJobTable",
      "dynamodb.idempotencyTable",
      "dynamodb.evidenceIndexTable",
      "operations.jobDeadlineMs",
      "operations.queryJobTtlSeconds",
      "operations.idempotencyTtlSeconds"
    )
    added.foreach(k => ScholarChainConfig.KeyNames should contain(k))
    envName("dynamodb.queryJobTable") shouldBe "SCHOLARCHAIN_DYNAMODB_QUERY_JOB_TABLE"
    envName("operations.idempotencyTtlSeconds") shouldBe
      "SCHOLARCHAIN_OPERATIONS_IDEMPOTENCY_TTL_SECONDS"
    // a version 2 file (without the six keys) is incomplete: each new key is reported missing
    val full = ok(load())
    val v2Env = ScholarChainConfig.KeyNames
      .filterNot(added.contains)
      .map(k => envName(k) -> ScholarChainConfig.render(full)(k))
      .toMap
    val missing = paths(load(v2Env)).flatMap(_.split(',')).toSet
    missing shouldBe added.toSet
    codes(load(fileEnv + (envName("dynamodb.idempotencyTable") -> "x"))) should contain(
      ErrorCode.MalformedId
    )
    codes(
      load(fileEnv + (envName("dynamodb.evidenceIndexTable") -> "test-evidence-bundle"))
    ) should contain(ErrorCode.Invariant)
    codes(load(fileEnv + (envName("operations.queryJobTtlSeconds") -> "0"))) should contain(
      ErrorCode.NumericRange
    )
    // a job deadline shorter than the synchronous budget, and an idempotency window that outlives
    // the job it replays, are refused
    codes(load(fileEnv + (envName("operations.jobDeadlineMs") -> "14999"))) shouldBe
      Set(ErrorCode.Invariant)
    codes(load(fileEnv + (envName("operations.idempotencyTtlSeconds") -> "86401"))) shouldBe
      Set(ErrorCode.Invariant)
    ok(
      load(fileEnv + (envName("operations.jobDeadlineMs") -> "15000"))
    ).operations.jobDeadlineMs shouldBe 15000
  }

  test("the storage keys of version 2 are required and validated") {
    ScholarChainConfig.KeyNames should contain("neptune.graphName")
    envName("dynamodb.runLedgerTable") shouldBe "SCHOLARCHAIN_DYNAMODB_RUN_LEDGER_TABLE"
    codes(load(fileEnv + (envName("neptune.graphName") -> "Scholar Graph"))) should contain(
      ErrorCode.MalformedId
    )
    codes(load(fileEnv + (envName("dynamodb.runLedgerTable") -> "no"))) should contain(
      ErrorCode.MalformedId
    )
    codes(
      load(fileEnv + (envName("dynamodb.runLedgerTable") -> "test-query-session"))
    ) should contain(ErrorCode.Invariant)
  }

  test("range validation: thresholds in [0, 1] and reject < accept") {
    codes(load(fileEnv + (envName("entityResolution.acceptThreshold") -> "1.5"))) should contain(
      ErrorCode.ConfidenceRange
    )
    codes(load(fileEnv + (envName("entityResolution.rejectThreshold") -> "0.95"))) should contain(
      ErrorCode.Invariant
    )
    codes(load(fileEnv + (envName("entityResolution.llmBandMin") -> "0.1"))) should contain(
      ErrorCode.Invariant
    )
  }

  test("range validation: graph window start after end is rejected") {
    codes(load(fileEnv + (envName("graph.windowStartYear") -> "2030"))) should contain(
      ErrorCode.TimeWindow
    )
  }

  test("range validation: limits, ports and names") {
    codes(load(fileEnv + (envName("retrieval.graphLimit") -> "0"))) should contain(
      ErrorCode.NumericRange
    )
    codes(load(fileEnv + (envName("neptune.port") -> "70000"))) should contain(
      ErrorCode.NumericRange
    )
    codes(load(fileEnv + (envName("bridge.sampleSize") -> "-1"))) should contain(
      ErrorCode.NumericRange
    )
    codes(load(fileEnv + (envName("storage.rawBucket") -> "Bad_Bucket"))) should contain(
      ErrorCode.MalformedId
    )
    codes(load(fileEnv + (envName("application.region") -> "mars"))) should contain(
      ErrorCode.MalformedId
    )
    codes(load(fileEnv + (envName("neptune.endpoint") -> "https://host:8182"))) should contain(
      ErrorCode.MalformedId
    )
  }

  test("wrong value types are reported per key") {
    val r = load(fileEnv + (envName("neptune.port") -> "not-a-number"))
    paths(r) shouldBe Vector("neptune.port")
  }

  test("unknown keys in the file, unknown SCHOLARCHAIN_ variables and properties are rejected") {
    val f =
      load(Map(ScholarChainConfigLoader.ConfigFileEnv -> resource("scholarchain-unknown-key.conf")))
    paths(f) shouldBe Vector("storage.rawBuckett")
    paths(load(fileEnv + ("SCHOLARCHAIN_STORAGE_RAW_BUCKETT" -> "x"))) shouldBe
      Vector("SCHOLARCHAIN_STORAGE_RAW_BUCKETT")
    paths(load(fileEnv, Map("scholarchain.storage.rawBuckett" -> "x"))) shouldBe
      Vector("scholarchain.storage.rawBuckett")
  }

  test("a .env* file is refused without being read, and a missing file is an error") {
    val r = load(Map(ScholarChainConfigLoader.ConfigFileEnv -> "/nonexistent/dir/.env.local"))
    r.fold(_.message, _ => "") should include("refusing to read a .env* file")
    codes(
      load(Map(ScholarChainConfigLoader.ConfigFileEnv -> "/nonexistent/scholarchain.conf"))
    ) shouldBe
      Set(ErrorCode.Missing)
  }

  // Phase 11 D1 / D-1 / E1: a configuration error names the key and the rule, never the value.

  private def refusal(r: Either[ValidationErrors, ScholarChainConfig]): String =
    r.fold(_.message, c => fail(s"expected a refusal, got a configuration (digest ${c.digest})"))

  /** Asserts that the refusal names `key` and contains none of the `markers`. */
  private def valueFree(
      r: Either[ValidationErrors, ScholarChainConfig],
      key: String,
      markers: String*
  ): String = {
    val msg = refusal(r)
    paths(r) should contain(key)
    msg should include(key)
    markers.foreach(m => withClue(s"refusal echoes '$m': ")(msg should not include m))
    msg
  }

  test("a malformed string value is refused by key and shape, without the value") {
    // (key, rejected value, marker inside the value)
    val cases = Vector(
      ("neptune.endpoint", "svc-user:PWMARKQ7Z@db.example.internal", "PWMARKQ7Z"),
      ("application.region", "MARKREGION-q7z", "MARKREGION"),
      ("storage.rawBucket", "Bad_Bucket_MARKBKT", "MARKBKT"),
      ("neptune.graphName", "Graph MARKGRAPH", "MARKGRAPH"),
      ("dynamodb.runLedgerTable", "bad table MARKTBL", "MARKTBL"),
      ("s3Vectors.indexes.paths", "IDX_MARKIDX", "MARKIDX"),
      ("entityResolution.policyVersion", "er v1 MARKVER", "MARKVER"),
      ("graph.policyVersion", "graph/MARKGPV", "MARKGPV")
    )
    for ((key, value, marker) <- cases) withClue(s"$key: ") {
      val r = load(fileEnv + (envName(key) -> value))
      codes(r) shouldBe Set(ErrorCode.MalformedId)
      valueFree(r, key, value, marker) should include("is not a valid")
    }
    // the user information alone is not repeated either
    valueFree(
      load(fileEnv + (envName("neptune.endpoint") -> "svc-user:PWMARKQ7Z@host")),
      "neptune.endpoint",
      "svc-user",
      "PWMARKQ7Z"
    ) should include("host name without scheme or port")
  }

  test("two tables with the same name are refused by key, without any table name") {
    val shared = "ops-MARKDUP21X"
    val r = load(
      fileEnv + (envName("dynamodb.queryJobTable") -> shared) +
        (envName("dynamodb.idempotencyTable") -> shared)
    )
    codes(r) shouldBe Set(ErrorCode.Invariant)
    val msg = valueFree(r, "dynamodb.runLedgerTable", shared, "MARKDUP21X")
    msg should include("dynamodb.queryJobTable")
    msg should include("dynamodb.idempotencyTable")
    // none of the other, distinct table values is echoed
    Vector(
      "test-run-ledger",
      "test-entity-link-cache",
      "test-query-session",
      "test-evidence-bundle",
      "test-artifact-registry",
      "test-evidence-index"
    ).foreach(v => msg should not include v)
  }

  test("an out-of-range port and other numeric refusals do not echo the number") {
    val numeric = Vector(
      ("neptune.port", "70493", ErrorCode.NumericRange),
      ("retrieval.graphLimit", "-40917", ErrorCode.NumericRange),
      ("operations.maxWorkflowRetries", "-40918", ErrorCode.NumericRange),
      ("entityResolution.acceptThreshold", "1.73519", ErrorCode.ConfidenceRange),
      ("configVersion", "40919", ErrorCode.UnsupportedSchemaVersion)
    )
    for ((key, value, code) <- numeric) withClue(s"$key: ") {
      val r = load(fileEnv + (envName(key) -> value))
      codes(r) should contain(code)
      valueFree(r, key, value)
    }
    valueFree(
      load(fileEnv + (envName("neptune.port") -> "70493")),
      "neptune.port"
    ) should include("must be in [1, 65535]")
  }

  test("cross-field refusals name the keys and the rule, without the values") {
    val cross = Vector(
      ("entityResolution.rejectThreshold", "0.93817"),
      ("operations.jobDeadlineMs", "14917"),
      ("operations.idempotencyTtlSeconds", "86417")
    )
    for ((key, value) <- cross) withClue(s"$key: ") {
      val r = load(fileEnv + (envName(key) -> value))
      codes(r) should contain(ErrorCode.Invariant)
      valueFree(r, key, value)
    }
    // start after end (the file's end year is 2025)
    val w = load(fileEnv + (envName("graph.windowStartYear") -> "2087"))
    codes(w) shouldBe Set(ErrorCode.TimeWindow)
    valueFree(w, "graph.window", "2087") should include("start year must not be after end year")
    // a year outside [1000, 9999]
    val y = load(fileEnv + (envName("graph.windowEndYear") -> "12931"))
    codes(y) shouldBe Set(ErrorCode.TimeWindow)
    valueFree(y, "graph.window.end", "12931")
  }

  test("a wrong value type is refused by key and expected type, without the value") {
    val r = load(fileEnv + (envName("neptune.port") -> "MARKTYPE5Q"))
    paths(r) shouldBe Vector("neptune.port")
    valueFree(r, "neptune.port", "MARKTYPE5Q") should include("wrong type: expected")
    val d = load(fileEnv + (envName("entityResolution.acceptThreshold") -> "MARKTYPE6Q"))
    valueFree(d, "entityResolution.acceptThreshold", "MARKTYPE6Q")
  }

  private def tempConf(prefix: String, text: String): String = {
    val p = java.nio.file.Files.createTempFile(prefix, ".conf")
    p.toFile.deleteOnExit()
    java.nio.file.Files.writeString(p, text)
    p.toAbsolutePath.toString
  }

  test("an unparsable configuration file is refused without file text or its path") {
    val path = tempConf(
      "markpathp7-",
      "storage.rawBucket = \"MARKFILETXT\"\nneptune.endpoint = { MARKBROKEN9 = [ \n"
    )
    val r = load(Map(ScholarChainConfigLoader.ConfigFileEnv -> path))
    codes(r) shouldBe Set(ErrorCode.Invariant)
    valueFree(
      r,
      ScholarChainConfigLoader.ConfigFileEnv,
      "MARKFILETXT",
      "MARKBROKEN9",
      "markpathp7",
      path
    ) should include("cannot load the configuration file")
  }

  test("an unresolvable substitution is refused without the variable or the file path") {
    val path = tempConf("markpathq8-", "storage.rawBucket = ${SC_MARKSUBST_TOKEN}\n")
    val r = load(Map(ScholarChainConfigLoader.ConfigFileEnv -> path))
    valueFree(
      r,
      ScholarChainConfigLoader.ConfigFileEnv,
      "SC_MARKSUBST_TOKEN",
      "MARKSUBST",
      "markpathq8",
      path
    )
  }

  test("a missing file and an unknown file key are refused without the file path") {
    val missing = "/nonexistent/markpathr9/scholarchain.conf"
    val m = load(Map(ScholarChainConfigLoader.ConfigFileEnv -> missing))
    codes(m) shouldBe Set(ErrorCode.Missing)
    valueFree(m, ScholarChainConfigLoader.ConfigFileEnv, "markpathr9", missing)
    val unknownFile = resource("scholarchain-unknown-key.conf")
    val u = load(Map(ScholarChainConfigLoader.ConfigFileEnv -> unknownFile))
    valueFree(u, "storage.rawBuckett", unknownFile)
  }

  test("config digest: vector computed independently, and sensitive to every value") {
    val c = ok(load())
    val lines = ScholarChainConfig.render(c).toVector.sortBy(_._1).map((k, v) => s"$k=$v")
    val recomputed = "sha256:" + java.security.MessageDigest
      .getInstance("SHA-256")
      .digest(lines.mkString("\n").getBytes(java.nio.charset.StandardCharsets.UTF_8))
      .map(b => String.format("%02x", Integer.valueOf(b & 0xff)))
      .mkString
    c.digest shouldBe recomputed
    // Pinned from `shasum -a 256` over the 52 sorted key=value lines of the test file, computed
    // outside this code (the same method reproduces the version 2 value b9315a9d...).
    c.digest shouldBe "sha256:9129177343c39004f5ce135562f4660db01613b9966da10db119ea4ae70ea2ac"
    ok(load(fileEnv + (envName("bridge.randomSeed") -> "43"))).digest should not be c.digest
    ok(
      load(fileEnv + (envName("dynamodb.runLedgerTable") -> "other-run-ledger"))
    ).digest should not be c.digest
  }
}
