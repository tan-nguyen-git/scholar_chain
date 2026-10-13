# dependency-updater, invocation 01 (ledger seed)

Work order: as given by the orchestrator on 2026-10-13, summarized in `../prompt.md` routing item 1. Final report, verbatim:

```text
STATUS: BLOCKED-ON
(The ledger is seeded, checked against Maven Central and Docker Hub, and loads with `java.util.Properties`. It is not COMPLETE because two exit gates are open: `sbt check` cannot run until a `build.sbt` exists, and the vulnerability review is incomplete because the work order names no scanner.)

OWNER: dependency-updater

WORK ORDER: docs/agent-runs/phase-02/prompt.md, routing item 1. Stage S21 seed of the dependency ledger, a ledger change request from the orchestrator approved by the human architect on 2026-10-13.

FILES CREATED:
- /Users/roserobot456/scholar_chain/project/dependency-ledger.properties (15 keys)
- /Users/roserobot456/scholar_chain/reports/dependencies/phase-02-initial-ledger.md

FILES MODIFIED: none

COMMANDS RUN (all output observed; the full quotes are in the report, section 3):
1. `ls` of the phase-02 folder, `project/` and `reports/`. Neither `project/` nor `reports/` existed yet.
2. `curl` of maven-metadata.xml for 12 artifacts (sbt, scala3-library_3, sbt-scalafmt_2.12_1.0, sbt-assembly_2.12_1.0, scalafmt-core_2.13, upickle_3, scalatest_3, slf4j-api, logback-classic, spark-sql_2.13, hadoop-client-api, hadoop-client-runtime). All returned HTTP 200.
3. Pulled the version lists out of that metadata and sorted the stable ones.
4. Fetched POMs for upickle 4.4.3, scalatest 3.2.20, logback 1.5.38 and 1.6.5, spark-parent 3.5.6, sbt-scalafmt 2.6.2 and sbt-assembly 2.5.0, and pulled out their Scala, slf4j, JDK, sbt and Hadoop dependencies.
5. HTTP HEAD checks on each chosen artifact. All returned 200. My first check of the two sbt plugins used the wrong file name and got 404. The plugin files carry the `_2.12_1.0` suffix, and with the right names both POMs and both JARs returned 200. The report records this.
6. HEAD requests for publish dates (Last-Modified).
7. Docker Hub API: `library/amazoncorretto` tags filtered by `al2023-headless`, plus the detail for tag `17.0.20-al2023-headless`. It is `active`, digest sha256:4f71e8d1f2b346cb1c319b3e08b10321baecd04fd6e29d176be96a8c9510558c, with amd64 and arm64 linux images.
8. `command -v trivy osv-scanner grype dependency-check snyk` gave no output and exit 1, so no scanner is installed.
9. Loaded the ledger in jshell (JDK 17.0.20.1) with `java.util.Properties`: count=15, all keys parsed. A scan of the values for floating versions printed "no forbidden forms found".

Ledger values (no previous values, this is the first seed):
sbt.version=1.13.0 | scala3.version=3.3.8 | java.release=17 | plugin.sbt-scalafmt.version=2.6.2 | plugin.sbt-assembly.version=2.5.0 | scalafmt.version=3.11.5 | upickle.version=4.4.3 (Compile) | scalatest.version=3.2.20 (Test) | slf4j.version=2.0.17 (Compile) | logback.version=1.5.38 (Runtime) | spark.version=3.5.6 (Provided) | hadoop.version=3.4.2 (Provided) | emr.release.label=emr-7.13.0 (for information only) | container.base.image=amazoncorretto:17.0.20-al2023-headless | container.base.image.digest=sha256:4f71e8d1f2b346cb1c319b3e08b10321baecd04fd6e29d176be96a8c9510558c

TEST RESULTS: `sbt check` NOT RUN. No build.sbt exists yet, as expected for this step. No output to quote. This is the next gate, not a failure.

VALIDATION RESULTS: vulnerability review INCOMPLETE. No approved scanner is named in the work order and none is installed. Observed output:
"scanner lookup exit: 1"
No CVE results are claimed. Separate check: the ledger loads with java.util.Properties ("count=15") and the floating-version scan printed "no forbidden forms found".

ASSUMPTIONS:
- Every entry is new, and every version was found on Maven Central or Docker Hub on 2026-10-13. I read no release notes for any entry, because the work order allows only Maven Central and Docker Hub. Choices rest on metadata, POM contents and publish dates.
- sbt 1.13.0 is the highest stable 1.x.y (1.12.15 comes before it). I excluded 2.1.0-RC1.
- Scala 3.3.8 is the highest stable 3.3.x. I excluded 3.3.9-RC1/RC2 and the 3.10.0 non-LTS line.
- sbt-scalafmt 2.6.2 and sbt-assembly 2.5.0 are the latest builds for sbt 1.x (sbtVersion 1.0 in their POMs).
- scalafmt-core 3.11.5 is the latest. sbt-scalafmt 2.6.2 downloads whatever core version `.scalafmt.conf` names, so this works.
- upickle 4.4.3 is built on Scala 3.3.7 (from its POM), so it works with 3.3.8.
- scalatest 3.2.20 is the highest stable. I excluded 3.3.0-alpha and SNAP builds.
- logback-classic 1.5.38 is paired with slf4j-api 2.0.17, which is exactly the slf4j version logback-parent 1.5.38 declares. I did not pick logback 1.6.5 because I could not read its release notes. The 1.5 line is still maintained (last release 2026-07-09).
- Spark 3.5.6 and Hadoop 3.4.2 match the work order's EMR 7.13.0 versions on purpose, even though Spark 3.5.9 and Hadoop 3.4.3 exist. I could not check EMR 7.13.0's component versions against AWS documentation because the guard hook blocks that host. The ledger follows the work order.
- The container tag name says 17.0.20, but I did not check which exact Corretto build is inside the image. The two "unknown" entries in the image manifest are probably attestations; this is not verified.

RISKS (details in report section 5):
1. Scala 3 using Spark's Scala 2.13 builds: Spark's typed encoders (TypeTag) do not work from Scala 3, so use the DataFrame, Row or Java APIs. If one library ends up on the classpath in both its `_3` and `_2.13` builds, sbt raises a cross-version suffix conflict error.
2. The Spark 3.5.6 POM declares Hadoop 3.3.4, but the ledger pins 3.4.2. build-engineer must make sure the Provided Hadoop resolves to 3.4.2 and must not bundle Hadoop or Spark into job JARs.
3. Running Spark on JDK 17 in local tests needs forked test JVMs with `--add-opens` flags. Spark's log4j2 bridge for SLF4J will compete with logback for SLF4J binding. Recommendation: keep logback-classic only in services and exclude it from Hadoop and Spark job JARs.
4. sbt 1.13.0 is a new minor release (2026-08-20), and the plugins were compiled against older 1.x versions. It should work, but that is unproven until `sbt Test/compile` runs. The fallback is 1.12.15, which needs approval.
5. Mirrored values (project/build.properties, .scalafmt.conf, packaging/Dockerfile) can drift from the ledger. build-engineer should read them from the ledger or check them against it.
6. Spark and Hadoop cannot be patched on their own, apart from the EMR release.

MANUAL ACTION REQUIRED:
- No major upgrades proposed. I saw newer lines but did not adopt them: sbt 2.x, Scala 3.10, logback 1.6, Spark 4.x, Hadoop 3.5. Any of these would need human approval.
- Human: confirm EMR 7.13.0 really ships Spark 3.5.6-amzn-2 and Hadoop 3.4.2-amzn-0.
- Human or orchestrator: name an approved vulnerability scanner so the review can be finished, including the container image.

BLOCKED-ON OWNER: build-engineer, for build.sbt (S01), so `sbt check` can run against this ledger. Human architect, to name the vulnerability scanner.

BLOCKED-ON EVIDENCE: `ls` reported "/Users/roserobot456/scholar_chain/project: No such file or directory", so no build existed before this step. The scanner lookup returned "scanner lookup exit: 1". The work order names no scanner.

NEXT GATE: build-engineer (S01) reads project/dependency-ledger.properties from build.sbt and project/plugins.sbt, and copies its values into project/build.properties, .scalafmt.conf and packaging/Dockerfile. Then run `sbt Test/compile` and `sbt check`. After that, code-reviewer (S13) gives its verdict, and dependency-updater is rerun to record the `sbt check` output and the scanner output.
```

Orchestrator check after the step (observed):

```text
$ git status --short --untracked-files=all
?? docs/agent-runs/phase-02/command-output.md
?? docs/agent-runs/phase-02/prompt.md
?? project/dependency-ledger.properties
?? reports/dependencies/phase-02-initial-ledger.md
```

Only the two allowed files were written. The ledger's 15 keys match the report.
