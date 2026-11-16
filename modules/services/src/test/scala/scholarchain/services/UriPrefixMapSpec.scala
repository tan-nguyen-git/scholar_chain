package scholarchain.services

import java.nio.file.{Files, Path, StandardCopyOption}

import scala.concurrent.Await
import scala.concurrent.duration.*
import scala.jdk.CollectionConverters.*

import org.apache.pekko.actor.ActorSystem
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model.*
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import scholarchain.core.config.{ScholarChainConfig, ScholarChainConfigLoader}
import scholarchain.core.model.{OutputTable, OutputTableRef, TableFormat}
import scholarchain.rag.runtime.RuntimeFixtures
import scholarchain.storage.load.LoadManifests
import scholarchain.storage.parquet.TableRowSources
import scholarchain.storage.runtime.AnalyticsExport

/**
 * Phase 13 step a1c: `Main --uri-prefix-map <from>=<to>`. Parsing and refusals, the whole-segment
 * match, the refusal of an unmatched URI when a mapping is given, and the real Phase 8 export read
 * through a byte-identical copy (manifests AND checksum sidecars) at another path (cancelled where
 * the git-ignored export is absent).
 */
final class UriPrefixMapSpec extends AnyWordSpec with Matchers {

  private val secretLooking = "sk-not-a-real-key-but-must-never-be-echoed-0123456789"
  private val fixtureRun = "run-8d1e2f3a-0301-4000-8000-000000000301"
  private val loadRel = s"_load/graph=graph-v1-er-researcher-v1/run=$fixtureRun"
  private val exportRoot =
    new java.io.File("target/phase8-spark/dblp-1000/analytics/v1").getAbsoluteFile
  private val fixtureLoadDir = new java.io.File(exportRoot, loadRel)
  private val containerConfig =
    new java.io.File("modules/services/container/scholarchain-local.conf").getAbsoluteFile

  private def mapping(v: String): UriPrefixMap =
    UriPrefixMap.parse(v).fold(e => fail(s"refused: $e"), identity)

  private def ref(uri: String, table: OutputTable = OutputTable.Authorships): OutputTableRef =
    OutputTableRef(table, uri, TableFormat.Parquet, 1L, 1, Vector.empty, None)

  private def baseArgv(extra: String*): Vector[String] =
    Vector("--export-dir", "/fixture", "--spark-run", RuntimeFixtures.SparkRun) ++ extra

  "the --uri-prefix-map argument" should {
    "be optional, single, and parsed into the mapping" in {
      Main.parseArgs(baseArgv()).fold(fail(_), identity).uriPrefixMap shouldBe None
      val a = Main
        .parseArgs(baseArgv("--uri-prefix-map", "/host/export/v1=/fixture"))
        .fold(fail(_), identity)
      a.uriPrefixMap.map(m => (m.from, m.to)) shouldBe Some("/host/export/v1" -> "/fixture")
      val repeated = Main
        .parseArgs(baseArgv("--uri-prefix-map", "/a=/b", "--uri-prefix-map", "/c=/d"))
        .left
        .toOption
        .getOrElse(fail("a repeated mapping was accepted"))
      repeated should include("--uri-prefix-map is repeated")
      Main.parseArgs(baseArgv("--uri-prefix-map")).left.toOption.get should include("needs a value")
      Main.Usage should include("--uri-prefix-map <from>=<to>")
    }

    "refuse unsafe or malformed sides with the rule, exit-2 usage and no echo of the value" in {
      val s = secretLooking
      val cases = Vector(
        s"/a/../$s=/fixture" -> "<from> holds a '.' or '..' segment",
        s"/a/./$s=/fixture" -> "<from> holds a '.' or '..' segment",
        s"/a/$s=/fixture/.." -> "<to> holds a '.' or '..' segment",
        s"/a/$s=/b=/c" -> "exactly one '='",
        s"/a/$s" -> "exactly one '='",
        s"/a/$s=" -> "<to> is empty",
        s"=/a/$s" -> "<from> is empty",
        s"a/$s=/fixture" -> "<from> is not an absolute path",
        s"/a/$s=fixture" -> "<to> is not an absolute path",
        s"/=/fixture" -> "<from> is the root directory",
        s"/a/$s/=/fixture" -> "<from> ends with '/'",
        s"/a//$s=/fixture" -> "<from> holds an empty segment",
        s"/a,$s=/fixture" -> "<from> holds one of",
        s"/a/$s=/fix?ture" -> "<to> holds one of",
        s"/a/$s\u0000=/fixture" -> "<from> holds whitespace or a control character",
        s"/a/$s=/fix\nture" -> "<to> holds whitespace or a control character",
        s"/a b/$s=/fixture" -> "<from> holds whitespace or a control character",
        s"/a/$s=/${"x" * 5000}" -> "<to> is longer than"
      )
      cases.foreach { (value, reason) =>
        val e = Main
          .parseArgs(baseArgv("--uri-prefix-map", value))
          .left
          .toOption
          .getOrElse(fail(s"accepted: $reason"))
        withClue(reason) {
          e should include("--uri-prefix-map")
          e should include(reason)
          e should include(Main.Usage)
          e should not include s
        }
      }
      UriPrefixMap.parse(null).isLeft shouldBe true
    }
  }

  "the mapping" should {
    "match whole path segments only and never leave <to>" in {
      val m = mapping("/a/v1=/fixture")
      m.mapUri("/a/v1/t/run=r") shouldBe Some("/fixture/t/run=r")
      m.mapUri("/a/v1") shouldBe Some("/fixture")
      m.mapUri("/a/v10/t") shouldBe None
      m.mapUri("/a/v1x") shouldBe None
      m.mapUri("/a") shouldBe None
      m.mapUri("/b/a/v1/t") shouldBe None
      m.mapUri("/a/v1/../etc") shouldBe None
      m.mapUri("/a/v1/./t") shouldBe None
      m.mapUri(null) shouldBe None
    }

    "pass URIs through unchanged without a mapping, and refuse any unmatched one with a mapping" in {
      val refs = Vector(ref("/a/v1/x/run=r"), ref("/a/v10/y/run=r", OutputTable.Components))
      UriPrefixMap.mapTables(None, refs) shouldBe Right(refs)
      val e = UriPrefixMap
        .mapTables(Some(mapping("/a/v1=/fixture")), refs)
        .left
        .toOption
        .getOrElse(fail("an unmatched URI was accepted"))
      e should include("1 of 2 table references")
      e should include("COMPONENTS")
      e should not include "/a/v10"
      UriPrefixMap.mapTables(Some(mapping("/a=/fixture")), refs).map(_.map(_.uri)) shouldBe
        Right(Vector("/fixture/v1/x/run=r", "/fixture/v10/y/run=r"))
      // Every other field of a reference is unchanged.
      UriPrefixMap
        .mapTables(Some(mapping("/a=/f")), refs)
        .map(_.map(_.copy(uri = ""))) shouldBe Right(refs.map(_.copy(uri = "")))
    }
  }

  // ---- the real Phase 8 export -------------------------------------------------------------

  private def requireExport(): Unit =
    if (!fixtureLoadDir.isDirectory)
      cancel("the Phase 8 DBLP 1k export is not on this machine; this test runs only where it is")

  private def config: ScholarChainConfig =
    ScholarChainConfigLoader
      .load(Map(ScholarChainConfigLoader.ConfigFileEnv -> containerConfig.getPath), Map.empty)
      .fold(e => fail(e.message), identity)

  /** Copies the export byte for byte, hidden `.crc` sidecars included, into a fresh directory. */
  private def copyExport(): Path = {
    val target = Files.createTempDirectory("a1c-uri-prefix-map-")
    val source = exportRoot.toPath
    val walk = Files.walk(source)
    try
      walk.iterator().asScala.foreach { p =>
        val dest = target.resolve(source.relativize(p).toString)
        if (Files.isDirectory(p)) { val _ = Files.createDirectories(dest) }
        else { val _ = Files.copy(p, dest, StandardCopyOption.COPY_ATTRIBUTES) }
      }
    finally walk.close()
    target
  }

  private def removeTree(root: Path): Unit = {
    val walk = Files.walk(root)
    try walk.iterator().asScala.toVector.reverse.foreach(p => Files.deleteIfExists(p))
    finally walk.close()
  }

  private def manifestFiles(root: Path): Vector[Path] = {
    val s = Files.list(root.resolve(loadRel))
    try s.iterator().asScala.toVector.sortBy(_.getFileName.toString)
    finally s.close()
  }

  /**
   * The URI-root guard (review finding T2-F4): the real-export tests below are meaningful only when
   * every table URI of the S3 manifest names this checkout's export directory. Otherwise a refusal
   * could come from a different root, and the test would pass for the wrong reason, so it cancels.
   */
  private def requireUrisUnderExportRoot(): Unit = {
    val original =
      LoadManifests.readAll(fixtureLoadDir.getPath).fold(e => fail(e.render), identity)
    val uris = original.s3.tables.map(_.uri)
    if (uris.isEmpty || !uris.forall(_.startsWith(exportRoot.getPath + "/")))
      cancel("the export's manifest URIs do not name this checkout's export directory")
  }

  private def args(exportDir: String, map: Option[String]): Main.Args =
    Main
      .parseArgs(
        Vector("--export-dir", exportDir, "--spark-run", fixtureRun) ++
          map.toVector.flatMap(v => Vector("--uri-prefix-map", v))
      )
      .fold(fail(_), identity)

  "Main.loadExport over the real Phase 8 export" should {
    "read a byte-identical copy at another path through the mapping, the same as the original" in {
      requireExport()
      val original =
        LoadManifests.readAll(fixtureLoadDir.getPath).fold(e => fail(e.render), identity)
      val uris = original.s3.tables.map(_.uri)
      if (!uris.forall(_.startsWith(exportRoot.getPath + "/")))
        cancel("the export's manifest URIs do not name this checkout's export directory")
      val copy = copyExport()
      try {
        // The manifests and their sidecars are byte-identical: nothing was rewritten or dropped.
        val names = manifestFiles(copy).map(_.getFileName.toString)
        names.count(_.endsWith(".json")) shouldBe 4
        names.count(n => n.startsWith(".") && n.endsWith(".json.crc")) shouldBe 4
        manifestFiles(copy).foreach { p =>
          val o = fixtureLoadDir.toPath.resolve(p.getFileName.toString)
          withClue(p.getFileName.toString)(
            java.util.Arrays.equals(Files.readAllBytes(p), Files.readAllBytes(o)) shouldBe true
          )
        }

        val mapArg = s"${exportRoot.getPath}=$copy"
        val mappedArgs = args(copy.resolve(loadRel).toString, Some(mapArg))
        val mappedRefs = UriPrefixMap
          .mapTables(mappedArgs.uriPrefixMap, original.s3.tables)
          .fold(fail(_), identity)
        mappedRefs.size shouldBe uris.size
        mappedRefs.foreach(_.uri should startWith(copy.toString + "/"))
        info(s"URI-PREFIX-MAP mapped=${mappedRefs.size} of ${uris.size} S3-manifest table refs")

        val viaOriginal = AnalyticsExport
          .read(new TableRowSources(), fixtureRun, original.s3.tables)
          .fold(e => fail(e.render), identity)
        val viaCopy = AnalyticsExport
          .read(new TableRowSources(), fixtureRun, mappedRefs)
          .fold(e => fail(e.render), identity)
        viaCopy.rowsRead shouldBe viaOriginal.rowsRead
        viaCopy.rowsRejected shouldBe viaOriginal.rowsRejected
        viaCopy.researchers shouldBe viaOriginal.researchers
        viaCopy.authorships shouldBe viaOriginal.authorships
        viaCopy.tables shouldBe viaOriginal.tables
        info(s"URI-PREFIX-MAP rowsRead=${viaCopy.rowsRead} rowsRejected=${viaCopy.rowsRejected}")

        val loaded = Main.loadExport(mappedArgs, config).fold(e => fail(e), identity)
        val plain =
          Main.loadExport(args(fixtureLoadDir.getPath, None), config).fold(e => fail(e), identity)
        loaded.graphSources shouldBe plain.graphSources
        loaded.graphSources should not be empty
      } finally removeTree(copy)
    }

    "read the mapped path, not the manifest path: a mapping to an empty directory fails to load" in {
      requireExport()
      requireUrisUnderExportRoot()
      val empty = Files.createTempDirectory("a1c-uri-prefix-map-empty-")
      try {
        val e = Main
          .loadExport(args(fixtureLoadDir.getPath, Some(s"${exportRoot.getPath}=$empty")), config)
          .left
          .toOption
          .getOrElse(fail("loaded through a mapping to an empty directory"))
        info(s"URI-PREFIX-MAP empty-target refusal: $e")
        // Every URI was mapped (no "not under <from>" refusal), so the failure is the read of the
        // mapped, empty directory (observed before: a1c-services-test.log line 105, NOT_FOUND).
        e should include("NOT_FOUND")
        e should not include "not under"
        e should not include secretLooking
      } finally removeTree(empty)
    }

    "refuse at start-up when a mapping is given and the URIs are not under it (segment boundary)" in {
      requireExport()
      requireUrisUnderExportRoot()
      // `<export>0` is a sibling name: `/.../v10` must not match `/.../v1/...`.
      val e = Main
        .loadExport(
          args(fixtureLoadDir.getPath, Some(s"${exportRoot.getPath}0=/fixture")),
          config
        )
        .left
        .toOption
        .getOrElse(fail("unmatched URIs were read"))
      e should include("--uri-prefix-map")
      e should include("not under <from>")
      e should not include exportRoot.getPath
      info(s"URI-PREFIX-MAP unmatched refusal: $e")
    }

    "keep the checksum check: a copy whose manifest differs from its sidecar by one whitespace byte is refused" in {
      requireExport()
      val copy = copyExport()
      try {
        val manifest = copy.resolve(loadRel).resolve("s3-load-manifest.json")
        val bytes = Files.readAllBytes(manifest)
        // A JSON-neutral change (one indentation space to a tab): only the sidecar can see it.
        val at = bytes.indexOf(' '.toByte)
        at should be >= 0
        bytes(at) = '\t'.toByte
        Files.write(manifest, bytes)
        val e = Main
          .loadExport(
            args(copy.resolve(loadRel).toString, Some(s"${exportRoot.getPath}=$copy")),
            config
          )
          .left
          .toOption
          .getOrElse(fail("a manifest that does not match its checksum sidecar was read"))
        info(s"URI-PREFIX-MAP checksum refusal: $e")
        e should include("ChecksumException")
      } finally removeTree(copy)
    }
  }

  // This test binds the wildcard `0.0.0.0` on an ephemeral port for its length, so the test server
  // is reachable on EVERY interface of the machine running the tests (review finding T2-F7,
  // accepted and documented; see the BindAndStartSpec scaladoc). It serves the fixed TestWorld
  // tokens and a copy of the git-ignored Phase 8 export; its request goes to 127.0.0.1 only.
  "Main.start with the container recipe's arguments" should {
    "start over the mapped copy, bound on the wildcard with the opt-in, and answer /readyz" in {
      requireExport()
      val copy = copyExport()
      try {
        val argv = Vector(
          "--export-dir",
          copy.resolve(loadRel).toString,
          "--spark-run",
          fixtureRun,
          "--uri-prefix-map",
          s"${exportRoot.getPath}=$copy",
          "--bind-host",
          "0.0.0.0",
          "--allow-non-loopback-bind",
          "--port",
          "0"
        )
        val env = Map(
          ServiceSettings.QueryTokenEnv -> TestWorld.QueryToken,
          ServiceSettings.ReadTokenEnv -> TestWorld.ReadToken,
          ScholarChainConfigLoader.ConfigFileEnv -> containerConfig.getPath
        )
        val running =
          Main.start(argv, env, Map.empty).fold(e => fail(s"Main did not start: $e"), identity)
        try {
          given ActorSystem = running.system
          val resp = Await.result(
            Http().singleRequest(HttpRequest(uri = s"http://127.0.0.1:${running.port}/readyz")),
            30.seconds
          )
          val body = Await.result(resp.entity.toStrict(10.seconds), 10.seconds).data.utf8String
          withClue(body)(resp.status.intValue shouldBe 200)
        } finally {
          Await.result(Http()(using running.system).shutdownAllConnectionPools(), 10.seconds)
          running.stop()
        }
      } finally removeTree(copy)
    }
  }
}
