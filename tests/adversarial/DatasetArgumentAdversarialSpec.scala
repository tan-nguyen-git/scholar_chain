package scholarchain.adversarial

import java.nio.file.{Files, Path as NioPath}

import org.scalatest.BeforeAndAfterAll
import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import scholarchain.hadoop.runtime.{JobMain, Jobs}
import scholarchain.hadoop.testkit.Fx

import AdvSupport.*

/**
 * PROVING TESTS FOR PHASE 11 FINDING A-4 (stage S12, step e): a Hadoop job never labels records
 * with a dataset it did not read.
 *
 * The finding (code-reviewer pass A): `dataset` defaulted to `dblp`, and an unknown dataset id was
 * mapped to DBLP, so a normalize run of OpenAlex records could carry DBLP provenance. The decided
 * rule (hadoop-engineer report 13): `normalize` requires `dataset=` and `version=`; its dataset id
 * must be the id of its `source=`; `dblp-extract` accepts only `dataset=dblp`; `export` only a
 * known `exportDataset`; an unknown id is refused. The project rule for messages (CLAUDE.md,
 * Secrets; and the A-4 brief): the refusal names the ARGUMENT and does not repeat the given value.
 *
 * Every refusal is checked for the argument it names, so an unrelated failure (for example a
 * missing input) does not count as the refusal. Inputs that exist are used wherever the old code
 * would otherwise have failed on the input check first.
 */
final class DatasetArgumentAdversarialSpec
    extends AnyFunSuite
    with Matchers
    with BeforeAndAfterAll {
  private val tmp: NioPath = Fx.tempDir("adv-a4-")
  override protected def afterAll(): Unit = { deleteTree(tmp); super.afterAll() }

  private val conf = Jobs.localConf(tmp.resolve("hadoop-tmp").toString)
  private val openAlexIn = hp(repo.resolve("datasets/samples/openalex"))
  private val crossrefIn = hp(repo.resolve("datasets/samples/crossref"))
  private def out(name: String) = hp(tmp.resolve(name + "-" + java.util.UUID.randomUUID().toString))

  /** The refusal of `thunk`: an IllegalArgumentException naming `argument`, without `value`. */
  private def refusal(thunk: => Any, argument: String, value: String): String = {
    val e = intercept[IllegalArgumentException](thunk)
    val m = Option(e.getMessage).getOrElse("")
    withClue(s"message: '$m'") {
      m should include(argument)
      m should not include value
    }
    m
  }

  test("A-4 premise: the bounded OpenAlex and Crossref samples exist, so no input check can fire") {
    Files.isDirectory(repo.resolve("datasets/samples/openalex")) shouldBe true
    Files.isDirectory(repo.resolve("datasets/samples/crossref")) shouldBe true
    Files.isRegularFile(dblpSample) shouldBe true
  }

  test("A-4: JobMain normalize without dataset= or without version= is refused, naming it") {
    val base = Vector(
      "job=normalize",
      "source=openalex",
      s"in=${repo.resolve("datasets/samples/openalex")}",
      s"out=${tmp.resolve("jobmain-out-" + java.util.UUID.randomUUID().toString)}",
      s"tmp=${tmp.resolve("jobmain-tmp")}"
    )
    // Phase 11 G2-2: "dataset=" alone does not discriminate, because the old code (dataset
    // defaulted to dblp) failed on the out= path check with "out must contain dataset=dblp/...".
    // The refusal must be the normalize requirement itself: it names the missing argument AND
    // says that job=normalize requires it.
    val noDataset = intercept[RuntimeException](
      JobMain.main((base :+ "version=api-2026-11-04").toArray)
    )
    withClue(s"message: '${noDataset.getMessage}'") {
      noDataset.getMessage should include("missing argument dataset=")
      noDataset.getMessage should include("required by job=normalize")
    }
    val noVersion = intercept[RuntimeException](JobMain.main((base :+ "dataset=openalex").toArray))
    withClue(s"message: '${noVersion.getMessage}'") {
      noVersion.getMessage should include("missing argument version=")
      noVersion.getMessage should include("required by job=normalize")
    }
  }

  test("A-4 (G2-2): JobMain normalize with root= and no dataset= or version= is refused") {
    // With root= the output path holds no dataset segment check, so the old code (dataset and
    // version defaulted to dblp and 2026-11-01) would have RUN this normalize and labelled the
    // OpenAlex records as DBLP; nothing would have thrown. The new rule refuses before any run.
    def args(extra: String*): Array[String] =
      (Vector(
        "job=normalize",
        "source=openalex",
        s"in=${repo.resolve("datasets/samples/openalex")}",
        s"root=${tmp.resolve("jobmain-root-" + java.util.UUID.randomUUID().toString)}",
        s"tmp=${tmp.resolve("jobmain-tmp")}"
      ) ++ extra).toArray
    val noDataset = intercept[RuntimeException](JobMain.main(args("version=api-2026-11-04")))
    withClue(s"message: '${noDataset.getMessage}'") {
      noDataset.getMessage should include("missing argument dataset=")
      noDataset.getMessage should include("required by job=normalize")
    }
    val noVersion = intercept[RuntimeException](JobMain.main(args("dataset=openalex")))
    withClue(s"message: '${noVersion.getMessage}'") {
      noVersion.getMessage should include("missing argument version=")
      noVersion.getMessage should include("required by job=normalize")
    }
    val neither = intercept[RuntimeException](JobMain.main(args()))
    neither.getMessage should include("required by job=normalize")
  }

  test("A-4: normalize with a dataset id of another source is refused before anything runs") {
    // crossref is a known id, but not the id of source=openalex; and the reverse.
    refusal(
      Jobs.sourceNormalize(
        conf,
        cfg("crossref", "api-2026-11-04"),
        "openalex",
        Seq(openAlexIn),
        out("m1")
      ),
      "dataset=",
      "crossref"
    )
    refusal(
      Jobs.sourceNormalize(
        conf,
        cfg("openalex", "api-2026-11-04"),
        "crossref",
        Seq(crossrefIn),
        out("m2")
      ),
      "dataset=",
      "openalex"
    )
    // The old default: dataset dblp with source openalex.
    refusal(
      Jobs.sourceNormalize(
        conf,
        cfg("dblp", "api-2026-11-04"),
        "openalex",
        Seq(openAlexIn),
        out("m3")
      ),
      "dataset=",
      "dblp"
    )
  }

  test("A-4: normalize with an unknown or a misspelled dataset id is refused, not read as DBLP") {
    refusal(
      Jobs.sourceNormalize(
        conf,
        cfg("ds-UNKNOWNMARK44", "api-2026-11-04"),
        "openalex",
        Seq(openAlexIn),
        out("u1")
      ),
      "dataset=",
      "UNKNOWNMARK44"
    )
    refusal(
      Jobs.sourceNormalize(
        conf,
        cfg("openAlex", "api-2026-11-04"),
        "openalex",
        Seq(openAlexIn),
        out("u2")
      ),
      "dataset=",
      "openAlex"
    )
  }

  test("A-4: dblp-extract with dataset=openalex, an unknown or a misspelled id is refused") {
    Vector("openalex", "ds-UNKNOWNMARK46", "DBLP").foreach { id =>
      refusal(
        Jobs.dblpExtract(conf, cfg(datasetId = id), Seq(hp(dblpSample)), out("x")),
        "dataset=",
        id
      )
    }
  }

  test("A-4: export with an unknown exportDataset id is refused, naming the argument") {
    val c = cfg().copy(exportDatasetId = "exp-UNKNOWNMARK45")
    refusal(
      Jobs.graphExport(conf, c, Seq(hp(dblpSample)), out("e1")),
      "exportDataset=",
      "UNKNOWNMARK45"
    )
  }

  test("A-4 control: the matching ids are accepted (the jobs are built, not refused)") {
    noException should be thrownBy
      Jobs.sourceNormalize(
        conf,
        cfg("openalex", "api-2026-11-04"),
        "openalex",
        Seq(openAlexIn),
        out("ok1")
      )
    noException should be thrownBy
      Jobs.sourceNormalize(
        conf,
        cfg("crossref", "api-2026-11-04"),
        "crossref",
        Seq(crossrefIn),
        out("ok2")
      )
    noException should be thrownBy
      Jobs.dblpExtract(conf, cfg(), Seq(hp(dblpSample)), out("ok3"))
  }
}
