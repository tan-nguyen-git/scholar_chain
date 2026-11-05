package scholarchain.hadoop

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Files

import org.scalatest.funsuite.AnyFunSuite
import scholarchain.hadoop.common.*
import scholarchain.hadoop.runtime.{JobMain, OutputLocation}
import scholarchain.hadoop.testkit.Fx

/** Feature tests for the idempotent output layout of the single-stage command line. */
final class OutputPathsSpec extends AnyFunSuite {
  private def cfg = Fx.cfg().copy(runId = RunIdFx.valid)

  private object RunIdFx { val valid: String = scholarchain.core.ids.RunIds.newRunId() }

  test("root= derives <root>/hadoop/v1/<stage>/dataset=/snapshot=/run=") {
    val c = cfg
    val d = OutputLocation.resolve("dblp-extract", c, Some("/data/out/"), None)
    assert(d == s"/data/out/hadoop/v1/dblp-extract/dataset=dblp/snapshot=2026-11-01/run=${c.runId}")
  }

  test("a new run id gives a new directory, the same run id the same directory") {
    val c = cfg
    val other = c.copy(runId = scholarchain.core.ids.RunIds.newRunId())
    val a = OutputLocation.resolve("pairs", c, Some("/r"), None)
    assert(a == OutputLocation.resolve("pairs", c, Some("/r"), None))
    if (other.runId != c.runId)
      assert(a != OutputLocation.resolve("pairs", other, Some("/r"), None))
  }

  test("out= is accepted only with this run's dataset, snapshot and run segments") {
    val c = cfg
    val ok = s"/x/dataset=dblp/snapshot=2026-11-01/run=${c.runId}"
    assert(OutputLocation.resolve("team", c, None, Some(ok)) == ok)
    intercept[IllegalArgumentException](OutputLocation.resolve("team", c, None, Some("/x/plain")))
    intercept[IllegalArgumentException](
      OutputLocation.resolve(
        "team",
        c,
        None,
        Some(s"/x/dataset=other/snapshot=2026-11-01/run=${c.runId}")
      )
    )
    intercept[IllegalArgumentException](
      OutputLocation.resolve("team", c, None, Some(s"/x/dataset=dblp/snapshot=2026-11-01/run=zzz"))
    )
  }

  test("root and out together, or neither, fail") {
    intercept[RuntimeException](OutputLocation.resolve("team", cfg, Some("/a"), Some("/b")))
    intercept[RuntimeException](OutputLocation.resolve("team", cfg, None, None))
  }

  test("path traversal is rejected in every component") {
    val c = cfg
    val bad = Seq("..", "a/b", "", ".hidden", "x/../y")
    bad.foreach { b =>
      intercept[IllegalArgumentException](OutputLocation.resolve(b, c, Some("/r"), None))
      intercept[IllegalArgumentException](
        OutputLocation.resolve("team", c.copy(datasetId = b), Some("/r"), None)
      )
      intercept[IllegalArgumentException](
        OutputLocation.resolve("team", c.copy(datasetVersion = b), Some("/r"), None)
      )
    }
    intercept[IllegalArgumentException](
      OutputLocation.resolve("team", c.copy(runId = "../../etc"), Some("/r"), None)
    )
    intercept[IllegalArgumentException](
      OutputLocation.resolve(
        "team",
        c,
        None,
        Some(s"/x/../dataset=dblp/snapshot=2026-11-01/run=${c.runId}")
      )
    )
    intercept[IllegalArgumentException](
      OutputLocation.resolve(
        "team",
        c,
        None,
        Some(s"/x//dataset=dblp/snapshot=2026-11-01/run=${c.runId}")
      )
    )
  }

  test("requireFresh refuses an existing directory and accepts a missing one") {
    val t = Fx.tempDir("sc-outpaths-")
    intercept[IllegalArgumentException](OutputLocation.requireFresh(t.toString))
    OutputLocation.requireFresh(t.resolve("missing").toString)
  }

  test("JobMain end to end: writes under the derived dir, second run with same run id fails") {
    val t = Fx.tempDir("sc-outpaths-main-")
    val in = t.resolve("in/dblp.xml")
    Files.createDirectories(in.getParent)
    Files.write(
      in,
      ("""<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE dblp SYSTEM "dblp.dtd">
<dblp>
<article key="journals/x/A1"><author>Ann Lee</author><author>Bo Chen</author><title>T.</title><year>2020</year></article>
</dblp>
""").getBytes(UTF_8)
    )
    val run = scholarchain.core.ids.RunIds.newRunId()
    val args = Array(
      "job=dblp-extract",
      s"in=${in.toUri}",
      s"root=${t.resolve("out")}",
      s"run=$run",
      s"tmp=${t.resolve("tmp")}",
      "partitions=1"
    )
    JobMain.main(args)
    val dir = t.resolve(s"out/hadoop/v1/dblp-extract/dataset=dblp/snapshot=2026-11-01/run=$run")
    assert(Files.exists(dir.resolve("_stage.json")))
    val e = intercept[IllegalArgumentException](JobMain.main(args))
    assert(e.getMessage.contains("refusing to overwrite"))
    // a new run id lands in a sibling directory
    val run2 = scholarchain.core.ids.RunIds.newRunId()
    val args2 = args.map(x => if (x.startsWith("run=")) s"run=$run2" else x)
    if (run2 != run) {
      JobMain.main(args2)
      assert(Files.exists(dir.resolveSibling(s"run=$run2").resolve("_stage.json")))
    }
  }
}
