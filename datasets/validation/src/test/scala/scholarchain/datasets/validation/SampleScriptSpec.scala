package scholarchain.datasets.validation

import java.nio.file.{Files, StandardOpenOption}

import org.scalatest.funsuite.AnyFunSuite

import Manifest.*

class SampleScriptSpec extends AnyFunSuite {

  private def body(script: String): Vector[String] =
    Repo.read(script).split("\n").toVector

  /** Script lines without comment lines and without trailing comments that hold no quote. */
  private def code(script: String): Vector[String] =
    body(script).filterNot(_.trim.startsWith("#")).map(_.replaceAll("""\s+#[^"']*$""", ""))

  private def intConst(script: String, name: String): Long = {
    val r = s"""^$name=(\\d+)\\b.*""".r
    code(script).collectFirst { case r(n) => n.toLong }.getOrElse(fail(s"$script: no $name"))
  }

  private def repoHashes(): Vector[(String, String)] =
    Repo.DatasetIds.flatMap(d => SampleDir(d).files.map(p => p.toString -> Hash.sha256(p)))

  private val hashesBefore = repoHashes()

  test("every script is bash with strict mode and passes bash -n") {
    (Repo.Scripts ++ Vector(
      "datasets/scripts/lib/sample-common.sh",
      "datasets/scripts/lib/linked-set.sh"
    ))
      .foreach { s =>
        val pb = new ProcessBuilder("bash", "-n", s).directory(Repo.root.toFile)
        pb.redirectErrorStream(true)
        val p = pb.start()
        val out = new String(p.getInputStream.readAllBytes())
        assert(p.waitFor() == 0, s"bash -n $s: $out")
      }
    Repo.Scripts.foreach { s =>
      val b = body(s)
      assert(b.head == "#!/usr/bin/env bash", s)
      assert(code(s).contains("set -euo pipefail"), s)
    }
  }

  test("every script declares its own record, byte, total, time and request caps") {
    Repo.Scripts.foreach { s =>
      assert((1L to 10L).contains(intConst(s, "MAX_RECORDS")), s)
      assert((1L to 2000000L).contains(intConst(s, "MAX_FILE_BYTES")), s)
      assert((1L to 4000000L).contains(intConst(s, "MAX_TOTAL_BYTES")), s)
      assert((1L to 120L).contains(intConst(s, "MAX_TIME_SECONDS")), s)
      assert((1L to 10L).contains(intConst(s, "MAX_REQUESTS")), s)
    }
  }

  test(
    "the single fetch function enforces --max-filesize, --max-time, https and the network guard"
  ) {
    val lib = code("datasets/scripts/lib/sample-common.sh")
    val curlLines = lib.filter(_.matches("""(.*\$\(|\s*)curl\s+-.*"""))
    assert(curlLines.size == 1, s"expected one curl invocation, found: $curlLines")
    val fetch = lib.mkString("\n")
    Seq(
      "--max-filesize \"$max_bytes\"",
      "--max-time \"$MAX_TIME_SECONDS\"",
      "--proto '=https'",
      "SCHOLARCHAIN_FORBID_NETWORK",
      "MAX_TOTAL_BYTES",
      "MAX_REQUESTS"
    ).foreach(g => assert(fetch.contains(g), s"sample-common.sh lacks $g"))
    assert(!fetch.contains("wget"))
  }

  test("scripts never call curl or wget directly, except in a printed full-snapshot command") {
    Repo.Scripts.foreach { s =>
      val direct = code(s).filter(l => l.matches(""".*\b(curl|wget)\b.*"""))
      val allowed = direct.filter(l =>
        l.trim.startsWith("FULL_SNAPSHOT_COMMAND=") || l.trim.startsWith("sc_print_full_snapshot ")
      )
      assert(direct == allowed, s"$s calls a downloader directly: ${direct.diff(allowed)}")
    }
  }

  test("every sc_fetch call passes a byte cap no larger than MAX_FILE_BYTES") {
    // The third argument is the byte cap: the first whitespace-separated "$MAX_FILE_BYTES" or
    // integer token after the URL and output arguments (the URL argument may nest quotes).
    val call = """.*sc_fetch\s+\S.*?\s+"\S+"\s+("\$MAX_FILE_BYTES"|\d+)(\s.*)?$""".r
    Repo.Scripts.foreach { s =>
      val cap = intConst(s, "MAX_FILE_BYTES")
      val calls = code(s).filter(_.contains("sc_fetch "))
      assert(calls.nonEmpty, s)
      calls.foreach {
        case l @ call(arg, _) =>
          assert(arg == "\"$MAX_FILE_BYTES\"" || arg.toLong <= cap, s"$s: $l")
        case l => fail(s"$s: sc_fetch call without a byte cap: $l")
      }
    }
  }

  test("no script fetches a full-snapshot URL unless it is a bounded Range request") {
    val fullUrls: Set[String] = datasets.values.flatMap { d =>
      get(d, "snapshot.url").collect { case s: String => s }.toVector ++
        (get(d, "size.files") match {
          case Some(v: Vector[?]) =>
            v.collect { case m: Map[?, ?] => m.asInstanceOf[Obj].get("url") }
              .flatten
              .map(_.toString)
          case _ => Vector.empty
        })
    }.toSet
    assert(fullUrls.size == 16, s"expected 4 snapshot URLs + 12 ORCID file URLs: $fullUrls")
    Repo.Scripts.foreach { s =>
      val lines = code(s)
      val assign = """^([A-Z_]+)="([^"]+)"$""".r
      val vars = lines.collect { case assign(n, v) if fullUrls.contains(v) => n }
      val fetches = lines.filter(_.contains("sc_fetch "))
      fetches.foreach { l =>
        val usesFull = vars.exists(v => l.contains("$" + v)) || fullUrls.exists(l.contains)
        assert(
          !usesFull || l.contains(" -r \"0-"),
          s"$s fetches a full-snapshot URL without Range: $l"
        )
      }
    }
    val dblp = code("datasets/scripts/fetch-dblp-sample.sh")
    assert(intConst("datasets/scripts/fetch-dblp-sample.sh", "RANGE_BYTES") <= 262144L)
    assert(dblp.exists(l => l.contains("sc_fetch \"$RELEASE_URL\"") && l.contains("-r \"0-")))
  }

  test("--dry-run prints the planned https URLs and attempts no network access") {
    Repo.DatasetIds.foreach { d =>
      val r = ScriptRunner.run(s"datasets/scripts/fetch-$d-sample.sh", Seq("--dry-run"))
      assert(r.exit == 0, s"$d: ${r.err}")
      assert(!r.networkAttempted, s"$d: dry-run invoked a downloader")
      assert(r.out.contains("dry-run: no network access"))
      val planned = r.out.split("\n").filter(_.contains("planned: GET "))
      assert(planned.nonEmpty && planned.forall(_.contains("GET https://")), d)
      assert(!r.out.contains("mailto=") || r.out.contains("mailto=<redacted>"))
    }
    val crossref = ScriptRunner.run("datasets/scripts/fetch-crossref-sample.sh", Seq("--dry-run"))
    LinkedSet.dois.foreach(doi =>
      assert(crossref.out.contains(s"https://api.crossref.org/works/$doi"))
    )
    val orcid = ScriptRunner.run("datasets/scripts/fetch-orcid-sample.sh", Seq("--dry-run"))
    LinkedSet.orcids.foreach(o =>
      assert(orcid.out.contains(s"https://pub.orcid.org/v3.0/$o/record"))
    )
    val dblp = ScriptRunner.run("datasets/scripts/fetch-dblp-sample.sh", Seq("--dry-run"))
    assert(dblp.out.contains("Range: bytes=0-262143"))
    LinkedSet.dblpKeys.foreach(k => assert(dblp.out.contains(k)))
  }

  test("--offline-check verifies every sample with no network access") {
    IgnoredOrcid.checkable(Repo.DatasetIds).foreach { d =>
      val r = ScriptRunner.run(s"datasets/scripts/fetch-$d-sample.sh", Seq("--offline-check"))
      assert(r.exit == 0, s"$d: ${r.err}")
      assert(!r.networkAttempted, d)
      val n = SampleDir(d).checksums.size
      assert(r.out.contains(s"offline-check OK for $d: $n file(s) match checksums.sha256"), r.out)
    }
    IgnoredOrcid.assumePresent()
  }

  test("a default run with every sample present is idempotent: no request, no change") {
    IgnoredOrcid.checkable(Repo.DatasetIds).foreach { d =>
      val r = ScriptRunner.run(s"datasets/scripts/fetch-$d-sample.sh", Nil)
      assert(r.exit == 0, s"$d: ${r.err}")
      assert(!r.networkAttempted, d)
      assert(r.out.contains("done: 0 request(s), 0 byte(s) downloaded"), r.out)
      assert(r.out.split("\n").count(_.contains("SHA-256 matches")) == SampleDir(d).checksums.size)
    }
    IgnoredOrcid.assumePresent()
  }

  test("--full refuses, prints the official command and downloads nothing") {
    Repo.DatasetIds.foreach { d =>
      val r = ScriptRunner.run(s"datasets/scripts/fetch-$d-sample.sh", Seq("--full"))
      assert(r.exit == 2, s"$d: exit ${r.exit}")
      assert(!r.networkAttempted, d)
      assert(r.out.contains("REFUSED: this script never downloads a full snapshot."), d)
    }
  }

  test("an unknown argument or two mode flags are refused") {
    val s = "datasets/scripts/fetch-crossref-sample.sh"
    assert(ScriptRunner.run(s, Seq("--everything")).exit == 2)
    assert(ScriptRunner.run(s, Seq("--dry-run", "--full")).exit == 2)
  }

  test("a changed local sample is FAILED and not overwritten") {
    IgnoredOrcid.checkable(Repo.DatasetIds).foreach { d =>
      val root = ScriptRunner.copySamples(d)
      try {
        val (name, _) = SampleDir(d).checksums.head
        val target = root.resolve(d).resolve(name)
        Files.write(target, "tampered\n".getBytes, StandardOpenOption.APPEND)
        val tampered = Hash.sha256(target)
        val r = ScriptRunner.run(s"datasets/scripts/fetch-$d-sample.sh", Nil, Some(root))
        assert(r.exit == 3, s"$d: exit ${r.exit} ${r.err}")
        assert(r.err.contains("FAILED"), r.err)
        assert(!r.networkAttempted, d)
        assert(Hash.sha256(target) == tampered, s"$d: the changed file was overwritten")
        val check = ScriptRunner.run(
          s"datasets/scripts/fetch-$d-sample.sh",
          Seq("--offline-check"),
          Some(root)
        )
        assert(check.exit == 1 && check.err.contains(s"MISMATCH $name"), check.err)
      } finally ScriptRunner.deleteTree(root)
    }
    IgnoredOrcid.assumePresent()
  }

  test("a missing sample triggers a fetch attempt, which the network guard stops before curl") {
    IgnoredOrcid.checkable(Repo.DatasetIds).foreach { d =>
      val root = ScriptRunner.copySamples(d)
      try {
        val (name, _) = SampleDir(d).checksums.last
        Files.delete(root.resolve(d).resolve(name))
        val r = ScriptRunner.run(s"datasets/scripts/fetch-$d-sample.sh", Nil, Some(root))
        assert(r.exit == 97, s"$d: exit ${r.exit} ${r.err}")
        assert(r.err.contains("NETWORK FORBIDDEN"), r.err)
        assert(!r.networkAttempted, s"$d: curl ran despite SCHOLARCHAIN_FORBID_NETWORK=1")
        val check = ScriptRunner.run(
          s"datasets/scripts/fetch-$d-sample.sh",
          Seq("--offline-check"),
          Some(root)
        )
        assert(check.exit == 1 && check.err.contains(s"MISSING $name"), check.err)
      } finally ScriptRunner.deleteTree(root)
    }
    IgnoredOrcid.assumePresent()
  }

  test("an unrecorded file in a sample directory fails the offline check") {
    val root = ScriptRunner.copySamples("dblp")
    try {
      Files.writeString(root.resolve("dblp").resolve("stray.xml"), "<stray/>\n")
      val r = ScriptRunner.run(
        "datasets/scripts/fetch-dblp-sample.sh",
        Seq("--offline-check"),
        Some(root)
      )
      assert(r.exit == 1 && r.err.contains("UNRECORDED stray.xml"), r.err)
      assert(!r.networkAttempted)
    } finally ScriptRunner.deleteTree(root)
  }

  test("running the scripts in tests left the repository samples unchanged") {
    assert(repoHashes() == hashesBefore)
  }
}
