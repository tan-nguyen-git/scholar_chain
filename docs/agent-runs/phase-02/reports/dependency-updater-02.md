# dependency-updater, invocation 02 (ledger repair for code-reviewer F1 and F7)

Work order: given by the orchestrator on 2026-10-13. It carries out Repair 1 in `../repairs.md`. Final report, verbatim:

```text
STATUS: COMPLETE

Moved the Spark jobs to emr-spark-8.1.0 (Spark 4.1.1) and recorded both runtime labels. I also changed Scala from 3.3.8 to 3.3.7, which you didn't ask for. `sbt check` passed on the changed ledger with exit 0. build.sbt needs no change, because no build file reads `emr.release.label`. All 17 ledger values are listed below.

OWNER: dependency-updater

WORK ORDER: Stage S21, invocation 02. A ledger change request from the orchestrator to carry out Repair 1 (code-reviewer F1) and F7 in docs/agent-runs/phase-02/repairs.md. The human architect approved it in session on 2026-10-13, including the major upgrade to Spark 4.x.

FILES CREATED: none

FILES MODIFIED:
- /Users/roserobot456/scholar_chain/project/dependency-ledger.properties (values, keys and comments; 15 keys before, 17 now)
- /Users/roserobot456/scholar_chain/reports/dependencies/phase-02-initial-ledger.md (a pointer line in the header, plus a new "Revision 2 (2026-10-13)" section, R2.1 to R2.7; sections 1 to 7 are unchanged history)

COMMANDS RUN (output observed):
1. Read CLAUDE.md, docs/agents.md, prompt.md, repairs.md, code-reviewer-01.md (F1 to F12), dependency-updater-01.md, the ledger, the evidence report, build.sbt, and project/plugins.sbt.
2. `grep -rn "emr\.\|release.label" build.sbt project/*.sbt packaging/ .scalafmt.conf` found nothing ("grep exit: 1"). No build file reads `emr.release.label`, so no build-engineer change is needed for the key removal.
3. `curl` of spark-sql_2.13 maven-metadata.xml: HTTP 200. Versions 4.1.1, 4.1.2, 4.1.3 and 4.2.0 are listed. HEAD checks returned 200 for spark-sql_2.13-4.1.1.pom and .jar, spark-core_2.13-4.1.1.pom and spark-parent_2.13-4.1.1.pom (Last-Modified Fri, 02 Jan 2026).
4. Read spark-parent_2.13 4.1.1 POM. Each key appears once, so no profile overrides it: `<java.version>17`, `<java.minimum.version>17.0.11`, `<scala.binary.version>2.13`, `<scala.version>2.13.17`, `<hadoop.version>3.4.2`, `<slf4j.version>2.0.17`, `<log4j.version>2.24.3`.
5. spark-core_2.13 4.1.1 POM depends on hadoop-client-api 3.4.2 (compile) and scala-library 2.13.17 (compile). spark-parent 4.1.2 and 4.1.3 declare the same three values.
6. scala-library dependency in each scala3-library_3 POM: 3.3.4→2.13.14, 3.3.5→2.13.15, 3.3.6→2.13.16, 3.3.7→2.13.16, 3.3.8→2.13.18. HEAD checks returned 200 for scala3-library_3 3.3.7, scala3-compiler_3 3.3.7 and scala-library 2.13.17.
7. `sbt -batch check`, exit 0 (quoted below).
8. `sbt -batch "export sparkAnalytics/Compile/dependencyClasspath" "export hadoop/Compile/dependencyClasspath" "export services/Runtime/fullClasspath"`, exit 0 (resolved versions are in ASSUMPTIONS).
9. Checked the ledger: count=17. The scan for floating versions flagged one line, `scalatest.version=3.2.20`, only because "scalatest" contains the word "latest". The value 3.2.20 is exact. `git status`: of these, I wrote only the two files listed.
10. Guard note: my first attempt to append the report section with a Bash heredoc was blocked by guard-dangerous D8 ("a Bash write to a constitutional file is allowed only for factory-engineer"). The heredoc text mentioned the test-marker path, even though it was writing to my own report file. I made the same append with the Edit tool on my own file. I did not try to get around D8 any other way.

TEST RESULTS (sbt check, exit 0):
  [info] welcome to sbt 1.13.0 (Homebrew Java 17.0.20.1)
  [info] scalafmt: Checking 2 Scala sources (/Users/roserobot456/scholar_chain)...
  [info] verifyLedger: project/build.properties sbt.version = 1.13.0
  [info] verifyLedger: running sbt version = 1.13.0
  [info] verifyLedger: .scalafmt.conf version = 3.11.5
  [info] verifyLedger: packaging/Dockerfile FROM (found 1 FROM line(s)) = amazoncorretto:17.0.20-al2023-headless@sha256:4f71e8d1f2b346cb1c319b3e08b10321baecd04fd6e29d176be96a8c9510558c
  [success] Total time: 13 s, completed Oct 13, 2026, 4:20:15 PM
  [info] Passed: Total 0, Failed 0, Errors 0, Passed 0
  [info] No tests to run for sparkAnalytics / Test / testQuick
  (the same two lines for every project)
  [info] markTestRun: wrote /Users/roserobot456/scholar_chain/.claude/.last-test-run
  [success] Total time: 0 s, completed Oct 13, 2026, 4:20:16 PM
  sbt check exit: 0
The marker written by the task contains `scala.version=3.3.7` and `utc=2026-10-13T21:20:16Z`. There are 0 tests in every project, so this run proves that dependencies resolve and the code compiles. It does not prove runtime behavior.

VALIDATION RESULTS: Vulnerability scan NOT RUN. The human accepted the scanner gap for Phase 2 (repairs.md, BLOCKED-ON 1), so it does not block. No CVE result is claimed.

ASSUMPTIONS (old→new for every key):
- `spark.version`: 3.5.6 → 4.1.1. This is the major upgrade the human approved. It matches emr-spark-8.1.0 (4.1.1-amzn-0). Spark 4.1.2 and 4.1.3 exist but are not used, because the ledger must match the runtime.
- `scala3.version`: 3.3.8 → 3.3.7. I chose option (b):
  - 3.3.8 pulls in scala-library 2.13.18. That is newer than the 2.13.17 on the Spark runtime, and the 2.13 library is not forward compatible.
  - With 3.3.7, sparkAnalytics resolves scala-library 2.13.17 (I observed this). That equals the runtime exactly.
  - upickle 4.4.3 is itself built on 3.3.7.
  - Option (c), forcing 2.13.17 while keeping 3.3.8, would still run 3.3.8 bytecode compiled against 2.13.18, so the risk would remain.
  - The cost is losing 3.3.8's fixes.
- `emr.release.label`: emr-7.13.0 → removed.
- `emr.mapreduce.release.label`: new, emr-7.13.0.
- `emr.spark.release.label`: new, emr-spark-8.1.0.
- `scala213.runtime.version`: new, 2.13.17. Informational only: the upper bound for scala-library in sparkAnalytics.
- `hadoop.version`: stays 3.4.2. One key serves both modules, because Spark 4.1.1 also declares Hadoop 3.4.2 and spark-core depends on hadoop-client-api 3.4.2. I added no `spark.hadoop.version` key. Both modules resolve hadoop-client-api and hadoop-client-runtime 3.4.2 (observed). The Hadoop version inside emr-spark-8.1.0 is UNVERIFIED, and I did not invent a value. I recommend 3.4.2 for the Spark-side Provided Hadoop.
- Unchanged, and still correct after this change:
  - `slf4j.version` 2.0.17 matches what both Spark 4.1.1 and logback 1.5.38 declare.
  - `logback.version` 1.5.38 is unchanged; there was no reason to touch it.
  - `java.release` 17 matches Spark 4.1.1's java.version 17 and both runtimes.
- Also unchanged: sbt 1.13.0, both plugins, scalafmt 3.11.5, upickle 4.4.3, scalatest 3.2.20, the container image and its digest.
- F7, comments only:
  - The header says the Dockerfile mirrors `<tag>@<digest>` and that verifyLedger enforces both.
  - The digest comment now says it is required, not "optional".
- Resolved classpaths (observed):
  - sparkAnalytics: spark-sql/core_2.13-4.1.1, scala-library-2.13.17, scala3-library_3-3.3.7, slf4j-api-2.0.17, log4j-slf4j2-impl-2.24.3.
  - hadoop: scala-library-2.13.16, slf4j-api-1.7.36 (this comes in through the Provided Hadoop client).
  - services: logback-classic-1.5.38, slf4j-api-2.0.17.
- Release notes: none read. The only allowed source was Maven Central, so these choices rest on POMs and metadata.
- The emr-spark-8.1.0 components (Spark 4.1.1-amzn-0, Scala 2.13.17, Java 17) come from the orchestrator's check in repairs.md. I did not verify them myself.

RISKS:
1. Moving Spark from 3.5 to 4.1 is a major upgrade, and I read no migration guides. Spark 4 needs Java 17.0.11 or later and supports Scala 2.13 only. ANSI SQL mode being on by default comes from my own knowledge and is not verified. spark-engineer must read the 4.0 and 4.1 migration guides before S06.
2. The Hadoop version in emr-spark-8.1.0 is UNVERIFIED. If it is not 3.4.2, split the key.
3. Scala stays on 3.3.7 until the Spark runtime ships scala-library 2.13.18 or later.
4. Packaging must send the hadoop jar to EMR 7.13.0 and the spark jar to emr-spark-8.1.0. That is an infra-engineer and deploy-engineer concern.
5. Optional for build-engineer, not blocking:
   - The comment at build.sbt:122, "Spark's POM declares an older Hadoop", is now stale. The overrides are harmless no-ops.
   - build-engineer could add a verifyLedger check that sparkAnalytics' resolved scala-library is no higher than `scala213.runtime.version`.

MANUAL ACTION REQUIRED:
- No new major upgrades awaiting approval. The Spark 4.x upgrade was approved before this run.
- Human: please confirm the Hadoop version in emr-spark-8.1.0.
- Human: please accept the Scala change from 3.3.8 to 3.3.7. It is a patch-level change on the 3.3 LTS line, and it was needed to match the runtime's Scala.

BLOCKED-ON OWNER: none

BLOCKED-ON EVIDENCE: none. The grep found no reads of `emr.*` keys (exit 1), and `sbt check` exited 0.

NEXT GATE: build-engineer for the remaining Repair 1 items (F5, F6, F8, dockerLocal) and the optional items in RISKS 5. Then code-reviewer (S13) re-reviews the ledger change and this report.
```

Orchestrator note: the work order allowed the Scala patch change as option (b) ("pick a 3.3.x patch whose scala-library is ≤ 2.13.17"). Observed after the step: only `project/dependency-ledger.properties` and `reports/dependencies/phase-02-initial-ledger.md` changed among non-evidence files; ledger shows `scala3.version=3.3.7`, `spark.version=4.1.1`, `scala213.runtime.version=2.13.17`, `emr.mapreduce.release.label=emr-7.13.0`, `emr.spark.release.label=emr-spark-8.1.0`.
