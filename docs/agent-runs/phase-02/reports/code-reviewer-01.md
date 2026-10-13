# code-reviewer, invocation 01 (S13 review of the Phase 2 build)

Work order: as given by the orchestrator on 2026-10-13. Read-only review of the six build-engineer files and the two dependency-updater files.

Timing note from the orchestrator: the review started before the orchestrator had written `build-engineer-01.md` and section B of `../command-output.md`. Both files now exist. Finding F2 refers to that gap.

Final report, verbatim:

```text
STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: S13 read-only review of the Phase 2 (S01) build skeleton, plus the S21 ledger seed it depends on. Sources: docs/agent-runs/phase-02/prompt.md (spec work order lines 5-47, gate lines 49-56, human decisions lines 58-63).
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: none (reviewer has no Bash)

TEST RESULTS: Quoted from the work order, which is an orchestrator observation dated 2026-10-13 and a summary, not raw output: "`sbt check` exit 0; verifyLedger printed the 4 mirror lines matching the ledger; 8 projects "Passed: Total 0, Failed 0"; "markTestRun: wrote /Users/roserobot456/scholar_chain/.claude/.last-test-run"".
- The marker file supports this. /Users/roserobot456/scholar_chain/.claude/.last-test-run lines 1-6 have the exact format that build.sbt:314-321 writes: utc=2026-10-13T21:12:46Z, sbt 1.13.0, scala 3.3.8, java 17.0.20.1, and all 8 projects.
- No separate `sbt Test/compile` output was pasted. `check` includes `Test/compile` (build.sbt:366), so the observed exit 0 covers it. "Clean repository state" is not evidenced.

VALIDATION RESULTS: Quoted from the work order: "verifyLedger printed the 4 mirror lines matching the ledger". There was no vulnerability scan. The human accepted that gap (repairs.md:10-11).

ASSUMPTIONS:
- The orchestrator's summary accurately reflects real output. No raw sbt log is recorded in docs/agent-runs/phase-02/command-output.md.
- I cannot see empty directories with Glob. My statements about directories are limited to "no files exist".

RISKS:
- docs/agent-runs/phase-02/reports/build-engineer-01.md does not exist. A Glob of docs/agent-runs/phase-02 returns only prompt.md, command-output.md, repairs.md, and reports/dependency-updater-01.md. So I could not check build-engineer's own claims, STATUS, or flagged risks against its report. I assessed those risks from the work order's description of them and from the files.

FINDINGS

Blocking findings: none.

What I verified from the files:
- No application logic. No files exist under modules/** or tests/**. build.sbt holds only build logic.
- Module graph matches the CLAUDE.md table exactly (build.sbt:145-212):
  - core depends on nothing.
  - hadoop, entityResolution, sparkAnalytics, storage, and rag each depend on core only.
  - services depends on core, storage, and rag.
  - There are no cycles.
  - crossModuleTests (build.sbt:216-240) is a test-only project. Its production sources are disabled (lines 225-226) and publishing is skipped. This is allowed by "Tests may depend on any module".
- Single ledger.
  - build.sbt and project/plugins.sbt contain no version literals.
  - There are three tool-required mirrors: project/build.properties:1, .scalafmt.conf:3, and packaging/Dockerfile:9. verifyLedger checks all three, plus the running sbt version (build.sbt:279-288).
  - The verifyLedger parsers fail closed. A missing or extra FROM line, `--platform`, or a `version:` form produces a mismatch, not a silent pass.
  - All values are exact. There are no floating forms (ledger lines 16-72).
- Scala and test stack.
  - Scala 3 everywhere (build.sbt:59).
  - Spark uses `CrossVersion.for3Use2_13` (build.sbt:175-177).
  - One JSON library: uPickle, in core only (149).
  - One test framework: ScalaTest, Test scope (103).
- Scopes.
  - Hadoop and Spark are Provided (119-120, 176).
  - logback is Runtime (209).
  - slf4j-api is Compile.
- Formatter. .scalafmt.conf:4 uses the scala3 dialect.
- Aliases. fmt, check, packageJobs, and dockerLocal are defined (build.sbt:363-369).
- `check` definition. It runs format check, verifyLedger, compile, Test/compile, test, and markTestRun. Its definition is stable.
- Marker sequencing. markTestRun uses `Def.sequential` (300-327): eight `testQuick` steps, then the write. A failing step stops the chain, and the sbt alias also stops on the first failed command. I found no path that writes the marker after a test failure.
- Build output. `target` is redirected to the root target/ (line 90), so build output is not written into other owners' trees.
- Dockerfile.
  - Base image pinned by both tag and digest (line 9).
  - Numeric non-root user (line 15).
  - Percentage-based memory: MaxRAMPercentage and InitialRAMPercentage (line 18).
  - No ENV secrets, registry, or push. dockerBuildLocal only runs `docker build` locally (build.sbt:345-357).
- Environment. The build reads no environment variables. Line 319 reads a JVM system property, not an environment variable.
- Ownership. Every file is in its owner's row in docs/agents.md section 3 and in guard-write-scope.sh rows 61-67. The marker content matches the task's output format, which supports that it was not written by hand.
- Floor invariants. git status shows no changes to tracked files under .claude/, so hooks and settings are untouched. No floor invariant is weakened.

Non-blocking findings, most severe first:

F1. HIGH, carried forward, UNVERIFIED. The EMR Spark Scala binary version is unconfirmed.
- Evidence:
  - The ledger assumes `spark-*_2.13` (project/dependency-ledger.properties:53-55).
  - The Spark assembly drops `scala-library-*` on the assumption that the EMR runtime supplies Scala 2.13 (build.sbt:182-185).
  - command-output.md:62 confirms only the version "Spark 3.5.6-amzn-2". It does not confirm the Scala binary version.
  - From my own knowledge, not pasted evidence: EMR 6.x and 7.x Spark builds have historically been Scala 2.12. If so, Scala 3 code on the for3Use2_13 Spark API cannot link at runtime, and the bundled scala3-library would have no 2.13 stdlib to run against. Even with a 2.13 runtime, scala3-library 3.3.8 may need a newer 2.13 stdlib than EMR ships. This is the build-engineer's "scala-library 2.13.x vs EMR" risk.
- Not blocking Phase 2, because the gate only checks local compilation.
- Owner: the human architect confirms the EMR 7.13.0 Spark Scala binary version. dependency-updater records it in the ledger. build-engineer adjusts packaging. Must be resolved before S06 entry.

F2. MEDIUM, procedural. The build-engineer report and raw command output are missing.
- Evidence:
  - docs/agent-runs/phase-02/reports/build-engineer-01.md does not exist.
  - command-output.md contains no sbt output.
  - CLAUDE.md "definition of done" requires the owner's report with STATUS COMPLETE. I cannot verify that.
- Owner: the orchestrator assembles the verbatim report and the raw `sbt Test/compile` and `sbt check` output under docs/agent-runs/phase-02/, as docs/agents.md section 3 allows. Required before the phase is closed. It is not a build defect.

F3. MEDIUM, carried forward. `check` has no way to exclude tests that need AWS.
- Evidence:
  - crossModuleTests compiles tests/integration and tests/end-to-end into the same `test` run that `check` executes (build.sbt:227-233, 366).
  - CLAUDE.md requires `check` to need no AWS. It is AWS-free today only because there are no tests.
- Owner: build-engineer adds a ScalaTest tag exclusion (for example `-l` on an AWS tag) or splits the configuration. test-engineer defines the tagging convention. Must be in place before the first AWS-dependent test lands (S12).

F4. MEDIUM, carried forward. crossModuleTests has a Provided-scope gap.
- Evidence: crossModuleTests depends on hadoop and sparkAnalytics (build.sbt:218-221). Provided dependencies are not transitive, so Spark and Hadoop classes are missing from the tests classpath. Any cross-module test that touches those modules will fail with NoClassDefFoundError.
- Owner: build-engineer, before S12 tests exercise hadoop or spark code.

F5. LOW. A standalone `sbt markTestRun` relies on `testQuick`.
- Evidence: build.sbt:297-309. testQuick skips tests that passed before when only non-class inputs changed (test resources, ledger-driven Provided versions).
- Inside `check`, a full `test` runs first (line 366), so `check` is safe.
- Owner: build-engineer. Either use `test` in markTestRun, or document that only `sbt check` is authoritative.

F6. LOW. .gitignore is missing some defense-in-depth entries.
- Evidence: /Users/roserobot456/scholar_chain/.gitignore:1-21 has no `*.tfstate*`, `.terraform/`, `*.pem`, `*.key`, `*.iml`, or `project/metals.sbt`. The required items are present: target/, .bsp/, IDE directories, the marker, settings.local.json, .env, and .env.*.
- Owner: build-engineer. Alternatively, infra-engineer adds an infra/terraform/.gitignore.

F7. LOW. The ledger comments contradict how the build uses the digest.
- Evidence: project/dependency-ledger.properties:6-7 says the Dockerfile mirrors the "base image tag". Line 71 calls the digest an "optional" pin. But build.sbt:285 and Dockerfile:9 enforce both the tag and the digest.
- Owner: dependency-updater. Fix the comments only.

F8. LOW, optional. .scalafmt.conf has no `*.sbt` dialect override.
- Evidence: .scalafmt.conf:10-14 overrides only project/*.scala, so build.sbt and plugins.sbt are formatted under scala3.
- `scalafmtSbtCheck` passed according to the observation, so this works today.
- Owner: build-engineer, optionally adds `"glob:**/*.sbt" { runner.dialect = sbt1 }`.

F9. INFO. The services jar has no Main-Class.
- Evidence: Dockerfile:18 runs `java -jar`, but the services assembly has no main class yet, so a `dockerLocal` image would not start. This is expected while there is no application logic.
- Owner: service-engineer and build-engineer at S11.

F10. INFO. Directories created automatically by sbt cannot be fully checked.
- Glob finds no files under modules/** or tests/**, so I found no file-level ownership violation. Empty directories are not tracked by git.
- The human accepted this under decision 2 (prompt.md:61). Not blocking.

F11. INFO. dependency-updater is still BLOCKED-ON.
- Evidence: its report has STATUS BLOCKED-ON (dependency-updater-01.md:6). Its `sbt check` gate can now be met.
- Owner: the orchestrator reruns dependency-updater to record the result, per its NEXT GATE (line 68). The scanner gap is carried forward (repairs.md:11).

F12. INFO. The JDK deviates from the human decision.
- Evidence: command-output.md:58 records Homebrew OpenJDK 17, not Corretto 17. The marker's java.version=17.0.20.1 is consistent with that.
- Owner: the human architect acknowledges the deviation.

VERDICT: APPROVE WITH FINDINGS.
- In your vocabulary this is APPROVE: there are no blocking findings.
- The approval covers the build artifacts and the orchestrator's observed `sbt check` result.
- The phase is not done under CLAUDE.md until F2 is recorded.
- F1 must be resolved before S06.
- Whether "APPROVE WITH FINDINGS" satisfies the gate line "Code review returns APPROVE" is the human architect's decision.

MANUAL ACTION REQUIRED:
- Human architect: confirm the Scala binary version (2.12 or 2.13) of Spark in EMR 7.13.0 (F1).
- Human architect: accept the JDK deviation (F12).
- Orchestrator: record the build-engineer report and raw sbt output (F2).

BLOCKED-ON OWNER: none for this verdict. F2 owner: orchestrator.

BLOCKED-ON EVIDENCE: Glob of /Users/roserobot456/scholar_chain/docs/agent-runs/phase-02 does not list reports/build-engineer-01.md.

NEXT GATE:
1. The orchestrator records F2.
2. dependency-updater is rerun (F11).
3. The human ratifies the phase and commits.
4. Before S06, F1 is resolved. Before S12, F3 and F4 are resolved by build-engineer.
```
