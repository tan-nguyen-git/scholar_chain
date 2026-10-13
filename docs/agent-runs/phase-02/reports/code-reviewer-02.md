# code-reviewer, invocation 02 (S13 re-review after Repair 1)

Work order: given by the orchestrator on 2026-10-13. A read-only re-review of the 8 Phase 2 files after dependency-updater 02 and build-engineer 02. Final report, verbatim:

```text
STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: S13 read-only re-review, invocation 02, of the Phase 2 (S01) build after Repair 1 (dependency-updater-02, build-engineer-02). I checked whether F1, F2, F5, F6, F7 and F8 are resolved, whether the spec gate still holds, whether the new logic is correct, ownership, the scala3.version change, and any new defects.
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: none (reviewer has no Bash). Read, Grep and Glob only.

TEST RESULTS: as pasted in the work order and recorded in docs/agent-runs/phase-02/command-output.md section C (lines 105-119):
  "[info] verifyLedger: project/build.properties sbt.version = 1.13.0"
  "[info] verifyLedger: running sbt version = 1.13.0"
  "[info] verifyLedger: .scalafmt.conf version = 3.11.5"
  "[info] verifyLedger: packaging/Dockerfile FROM (found 1 FROM line(s)) = amazoncorretto:17.0.20-al2023-headless@sha256:4f71e8d1...558c"
  "[info] verifyLedger: sparkAnalytics Compile scala-library <= ledger scala213.runtime.version: resolved 2.13.17 <= 2.13.17"
  "[info] markTestRun: wrote /Users/roserobot456/scholar_chain/.claude/.last-test-run"
  "EXIT=0"
  "$ sbt Test/compile ... [success] ... EXIT=0"
  "$ docker info ... 29.8.0 linux/aarch64"
- The marker file agrees with this run. /Users/roserobot456/scholar_chain/.claude/.last-test-run:2-6 reads utc=2026-10-13T21:31:08Z, scala.version=3.3.7 and all 8 projects. That time fits the Test/compile completion at 4:31:10 PM local (21:31:10Z).
- The repository has no tests (Glob of modules/**, tests/** and the other owner trees returns no files). So `check` proves resolution and compilation, not runtime behavior.
- Fail-path evidence comes only from build-engineer's scratch copy (build-engineer-02.md:89-104), not from the orchestrator. It shows a failing test gives EXIT=1 with the marker unchanged, and a bound violation gives EXIT=1. I treat this as the agent's reported observation.

VALIDATION RESULTS: as pasted. verifyLedger prints 4 mirror lines and 1 bound line, all matching the ledger (command-output.md:109-113). No vulnerability scan was run. The human accepted that gap (repairs.md:10-11).

ASSUMPTIONS:
- command-output.md section C is a faithful, if filtered, copy of real output. The filter (verifyLedger|markTestRun|[error]) hides the scalafmt and compile lines. EXIT=0 together with sbt's stop-on-first-failure alias semantics means those steps passed.
- The session-start git status (only untracked files, no modified tracked files) shows nothing under the tracked .claude/** tree (hooks, settings, agents) was changed.
- The emr-spark-8.1.0 facts (Spark 4.1.1-amzn-0, Scala 2.13.17, Java 17) and the EMR 7.13.0 facts come from the orchestrator's web check (repairs.md:26). They are not in pasted tool output. I accept them as the human-decision record.

RISKS:
- Runtime behavior on EMR is not exercised anywhere (no tests, no cloud run). Correct linking on emr-spark-8.1.0 is argued from POMs and the classpath audit, not observed on the runtime.
- The Hadoop version inside emr-spark-8.1.0 is still UNVERIFIED (project/dependency-ledger.properties:75).

FINDINGS

Blocking findings: none.

A. Status of earlier findings

F1 (EMR Spark Scala binary): RESOLVED in the build. A runtime confirmation is still open.
- Ledger:
  - Split runtimes: dependency-ledger.properties:16-19, 85, 90.
  - spark.version=4.1.1: line 69.
  - scala213.runtime.version=2.13.17: line 81.
- Build:
  - Spark artifacts are Provided with for3Use2_13: build.sbt:194-196.
  - The spark jar drops scala-library: build.sbt:202-207.
  - The hadoop jar bundles the Scala 3 and 2.13 libraries for EMR 7.13.0: build.sbt:177-179.
- Spark POM evidence: spark-parent_2.13 4.1.1 declares scala.version 2.13.17 (reports/dependencies/phase-02-initial-ledger.md:292).
- Resolved classpath: scala-library 2.13.17 (same report, line 376).
- Jar audit: the spark jar has 0 Spark, 0 Hadoop and 0 Scala 2.13 stdlib entries (build-engineer-02.md:60-63).
- A local Spark 4.1.1 DataFrame job ran from Scala 3 on JDK 17 in scratch (build-engineer-02.md:91).
- Still open: running on emr-spark-8.1.0 itself is unverified, and so is its Hadoop version (ledger:75). Owner: human architect to confirm before S06.

F2 (missing build-engineer report and raw output): RESOLVED.
- docs/agent-runs/phase-02/reports/build-engineer-01.md and build-engineer-02.md now exist (Glob).
- command-output.md sections B (lines 64-101) and C (lines 103-119) record the sbt output.
- Leftover: the spec's "verify on a clean repository state" is still not evidenced. Section C runs Test/compile after check, and no clean step is shown. See N5.

F5 (testQuick in markTestRun): RESOLVED.
- build.sbt:352-361 runs the full `Test / test` for each of the 8 projects in sequence.
- Scratch evidence shows a repeat run re-executes the tests (build-engineer-02.md:93-96).

F6 (.gitignore defense in depth): RESOLVED.
- .gitignore:13-14 adds *.iml and project/metals.sbt.
- .gitignore:27-31 adds *.tfstate, *.tfstate.*, .terraform/, *.pem and *.key.
- .terraform.lock.hcl and *.placeholder.conf stay tracked (comments at lines 21 and 26; check-ignore evidence at build-engineer-02.md:74-76).

F7 (ledger digest comments): RESOLVED.
- dependency-ledger.properties:9-10: "both the tag AND the digest are mirrored and enforced; the digest is required".
- dependency-ledger.properties:95-100: "Required ... enforced by verifyLedger".

F8 (*.sbt dialect): RESOLVED.
- .scalafmt.conf:14-16 sets `"glob:**/*.sbt" { runner.dialect = sbt1 }`.
- scalafmtSbtCheck is inside `check`, which exited 0 (command-output.md:115).

B. Spec gate after the change

- No application logic: HOLDS. Glob of {modules,tests,infra,scripts,datasets,prompts}/** returns no files. build.sbt holds only build logic.
- `sbt Test/compile` succeeds: HOLDS (command-output.md:116-118, EXIT=0).
- `check` has a stable definition: HOLDS. build.sbt:418-421 reads "; scalafmtCheckAll; scalafmtSbtCheck; verifyLedger; compile; Test/compile; markTestRun".
- `check` still runs format checking, compilation, tests and markTestRun: HOLDS in substance.
  - Format checking: scalafmtCheckAll and scalafmtSbtCheck.
  - Compilation: compile and Test/compile.
  - Tests: every project's Test/test runs inside markTestRun (build.sbt:353-361).
  - Module contract tests (modules/core) run under core/Test/test. Cross-module contract tests (tests/contracts) run under crossModuleTests/Test/test (build.sbt:249-255, 361).
  - CLAUDE.md requires that `check` "runs ... tests". It does not require a separate `test` token, so this wording is satisfied. The trade-off is in N1.
  - The "need no AWS" part is still not enforced (F3, still open).
- Module graph: UNCHANGED and matches CLAUDE.md.
  - core depends on nothing (build.sbt:163-168).
  - hadoop, entityResolution, sparkAnalytics, storage and rag each depend on core only (170-218).
  - services depends on core, storage and rag (220-226).
  - crossModuleTests is test-only (238-262).
  - No cycles.
- One ledger: HOLDS.
  - build.sbt and project/plugins.sbt contain no version literals. Every version is read through L.value or version(...).
  - There are three mirrors: project/build.properties:1, .scalafmt.conf:3 and packaging/Dockerfile:9. verifyLedger checks all of them (build.sbt:301-310).

C. Correctness of the new logic

1. verifyLedger scala-library upper bound (build.sbt:316-346): CORRECT, and it fails closed.
   - It reads sparkAnalytics Compile/dependencyClasspath. That classpath includes Provided dependencies; the observed "resolved 2.13.17" can only come from Provided Spark, since Scala 3.3.7 brings 2.13.16.
   - It keeps org.scala-lang:scala-library entries by their moduleID attribute.
   - If none resolves, it fails: "no scala-library resolved" (line 334).
   - `numeric` (line 325) splits on "." and "-" and maps any non-integer part to -1. `newer` (line 330) then returns true if either side has a -1. So qualifiers such as -M1, -RC1 or -bin-..., empty parts, or a malformed ledger value all fail closed.
   - Padding with 0 (line 329) treats "2.13" and "2.13.0" as equal. That is acceptable.
   - All failures are collected and raised with sys.error before the success log (lines 340-342).
   - Both paths were exercised in scratch: 2.13.16 in the ledger gave EXIT=1, scala3 3.3.8 gave EXIT=1 with "'2.13.18' is newer than '2.13.17'", and the restored values gave EXIT=0 (build-engineer-02.md:100-104).
   - Scope note: it checks the sparkAnalytics Compile classpath only. That is the right classpath for the Provided-runtime jar. The hadoop and services jars bundle their own scala-library, so no bound is needed for them.

2. markTestRun (build.sbt:348-379): CORRECT for the current 8 projects.
   - Def.sequential runs the 8 Test/test tasks, then the write task. A failure in any step aborts the chain before the write.
   - I found no other code path that writes .claude/.last-test-run. IO.write is called only at line 374.
   - Scratch fail-path evidence shows EXIT=1 with the marker utc unchanged, both standalone and inside check (build-engineer-02.md:97-99).
   - There is a latent drift defect in the project list (N1).

3. `check` without a separate `test`: SATISFIES CLAUDE.md (see B). Tests run exactly once per check (scratch counts 1/1/1, build-engineer-02.md:92).

4. Spark 4.1 forked-test JVM flags (build.sbt:76-102, 124-128): ACCEPTABLE.
   - The TLS-weakening flag -Dio.netty.handler.ssl.defaultEndpointVerificationAlgorithm=NONE is ABSENT. The 21 entries at lines 81-101 do not include it, and the comment at lines 77-79 records why it was left out.
   - The flags are scoped to forked Test JVMs only. They are applied to hadoop, sparkAnalytics and crossModuleTests (lines 176, 193, 246) and do not reach production or the Dockerfile ENTRYPOINT (Dockerfile:18).
   - The list matches my understanding of Spark 4.x JavaModuleOptions. The exact match to the 4.1.1 class rests on build-engineer's javap claim (build-engineer-02.md:34). UNVERIFIED by me.
   - -XX:+IgnoreUnrecognizedVMOptions hides mistyped -XX options in test JVMs. Spark does the same, and it is not a floor issue.

5. Stale-comment cleanup: DONE.
   - build.sbt:139-140 now says Spark 4.1.1's POM declares the same Hadoop as the ledger. This matches the POM evidence (phase-02-initial-ledger.md:291, 298).
   - The header at build.sbt:9-17 and the module comments at 132-133, 177-178 and 202-204 match the split runtimes.
   - Remaining stale wording is in the ledger. See N3.

D. Ownership

- build.sbt, project/plugins.sbt, project/build.properties, .scalafmt.conf, .gitignore and packaging/Dockerfile are all build-engineer rows in docs/agents.md section 3.
  - build-engineer-02 reports changing only build.sbt, .scalafmt.conf and .gitignore (build-engineer-02.md:14-27).
- project/dependency-ledger.properties and reports/dependencies/phase-02-initial-ledger.md are dependency-updater rows (carve-out 2). dependency-updater-02 changed only these two (dependency-updater-02.md:16-18; orchestrator note at line 99).
- The ledger is unchanged by build-engineer. The ledger content matches dependency-updater-02's stated values exactly: 17 keys, scala3 3.3.7, spark 4.1.1, scala213.runtime 2.13.17, both labels (ledger:24-101).
  - build-engineer says it only read the ledger (mtime claim at build-engineer-02.md:27).
  - The mtimes are not independently verifiable by me. The content agreement is consistent with the claim.
- No files exist in other owners' trees (Glob as above). reports/** contains only reports/dependencies/phase-02-initial-ledger.md.
- The docs/agent-runs/phase-02/** evidence was assembled by the orchestrator, as section 3 allows.
- Floor invariants: no tracked file under .claude/ is modified (session git status shows only untracked paths). The marker was written by the markTestRun task: its format at .last-test-run:1-6 matches build.sbt:366-373. dockerBuildLocal only runs `docker build` with no push (build.sbt:397-409). No floor invariant is weakened.

E. scala3.version 3.3.8 to 3.3.7: CONSISTENT.
- Ledger: dependency-ledger.properties:26-31, with its rationale.
- Build: build.sbt:68 reads it.
- Marker: .last-test-run:4 shows scala.version=3.3.7.
- Classpaths: scala3-library_3-3.3.7 in all three (phase-02-initial-ledger.md:376-378).
- POM evidence: 3.3.7 brings scala-library 2.13.16 and 3.3.8 brings 2.13.18 (same report, lines 309-313).
- Enforcement: verifyLedger rejects 3.3.8 against the 2.13.17 bound (build-engineer-02.md:103).
- Procedural gap in N4.

F. Non-blocking findings, most severe first

N1. MEDIUM, new defect (latent). The markTestRun project list is duplicated, and the marker claims coverage from the other copy.
- Evidence:
  - The tests that run are a hand-written list at build.sbt:354-361.
  - The marker's `projects=` line is built from `modules` at build.sbt:372, which is defined separately at 264-265.
  - Before this repair, `check` also ran an aggregate `test`, which covered every aggregated project. That step is gone (build.sbt:420).
  - Failure mode: if a future project is added to `modules` but not to the Def.sequential list, its tests never run under `check`, yet the marker still names it as tested.
  - Today the two lists are identical (8 projects each), so this is not a current failure.
- Owner: build-engineer.
- Required fix: derive the test sequence from `modules`, or add a check that fails when the two sets differ. Due before any new sbt project is added.

N2. MEDIUM, carried forward. F3 (no AWS-test exclusion in `check`) and F4 (the Provided-scope gap in crossModuleTests, build.sbt:240-243) are still open.
- Owner: build-engineer, with test-engineer setting the tagging convention for F3. Due before S12.

N3. LOW. Two ledger comments are now inaccurate.
- dependency-ledger.properties:78-80 calls scala213.runtime.version "Informational ... Not a dependency", but verifyLedger enforces it as a hard bound (build.sbt:316-338).
- dependency-ledger.properties:13 says "Every value was observed on Maven Central or Docker Hub". The two EMR labels (lines 85 and 90) come from the orchestrator's AWS documentation check (repairs.md:26).
- Owner: dependency-updater. Fix the comments only.

N4. LOW, procedural. The human's acceptance of Scala 3.3.7 is not recorded in repairs.md, and the record conflicts.
- Evidence:
  - repairs.md:27 lists decisions (a)-(e) with no Scala patch decision.
  - dependency-updater-02.md:8 says "which you didn't ask for" and asks for acceptance at line 90.
  - The orchestrator note at line 99 says the work order allowed option (b).
  - repairs.md:29 still says "In progress".
- Owner: the human architect records acceptance. The orchestrator closes the Repair 1 state and records the dependency-updater-02 work order text.

N5. LOW, carried forward. "Verify on a clean repository state" (prompt.md:45) is still not evidenced. Section C shows no clean step before Test/compile, which ran after check.
- Owner: orchestrator. Paste a Test/compile run after `sbt clean`, or have the human accept the gap.

N6. INFO, carried forward.
- F9: the services jar has no Main-Class (Dockerfile:18). Owner: service-engineer and build-engineer at S11.
- The local image is linux/arm64 only (build-engineer-02.md:71, 120). Owner: human architect decides.
- F12: JDK deviation (command-output.md:58). Owner: human architect acknowledges.
- Spark 3.5 to 4.1 migration guides were not read (dependency-updater-02.md:79). Owner: spark-engineer before S06.

VERDICT: APPROVE WITH FINDINGS.
- In the orchestrator's vocabulary this is APPROVE: there are no blocking findings.
- The approval covers the 8 files under review and the observed `sbt check` and `sbt Test/compile` results in command-output.md section C.
- Whether "APPROVE WITH FINDINGS" satisfies the gate line "Code review returns APPROVE" (prompt.md:56) is for the human architect to decide.

MANUAL ACTION REQUIRED:
- Human architect:
  - Record acceptance of scala3.version 3.3.7 (N4).
  - Confirm the Hadoop version in emr-spark-8.1.0 before S06 (F1 leftover).
  - Decide on the arm64-only local image and the JDK deviation (N6).
  - Decide on the clean-state evidence gap (N5).
- Orchestrator: close Repair 1 in repairs.md (N4).

BLOCKED-ON OWNER: none

BLOCKED-ON EVIDENCE: none

NEXT GATE:
1. The human architect ratifies Phase 2 and commits.
2. dependency-updater fixes the N3 comments in a later S21 pass.
3. build-engineer fixes N1, plus F3 and F4 (N2), before S12 or before any new sbt project, whichever comes first.
4. Before S06, the emr-spark-8.1.0 Hadoop version is confirmed and spark-engineer reads the Spark 4 migration guides.
```
