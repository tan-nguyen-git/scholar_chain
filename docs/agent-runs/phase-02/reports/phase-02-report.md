# Phase 2 final report (assembled)

```text
PHASE: 02, create the build and repository skeleton (S01)
WORK ORDER FILE: docs/agent-runs/phase-02/prompt.md
ORCHESTRATOR SESSION START (date): 2026-10-13
AGENTS INVOKED (in order): dependency-updater (01), build-engineer (01), code-reviewer (01), dependency-updater (02), build-engineer (02), code-reviewer (02)
GATES AND RESULTS: see the gate table below
HUMAN RATIFICATION STATEMENT: recorded by the human in ../human-decision.md
COMMIT HASH (human-recorded): ../commit.md
```

## Gate table (spec Phase 2)

| Gate | Result | Evidence |
|---|---|---|
| No application logic is present | Pass | No files under modules/**, tests/** or other owner trees (code-reviewer 02, section B). Only build files and the ledger are new. |
| `sbt Test/compile` succeeds | Pass | Orchestrator, after `sbt clean`: TESTCOMPILE_EXIT=0 (`../command-output.md` section D) |
| `sbt check` has a stable definition | Pass | `check = scalafmtCheckAll; scalafmtSbtCheck; verifyLedger; compile; Test/compile; markTestRun` (markTestRun runs every project's Test/test). Observed EXIT=0 by the orchestrator three times (sections B, C and D) and twice by build-engineer per pass |
| Module graph has no cycles | Pass | Matches the CLAUDE.md table; code-reviewer 01 and 02 |
| Dependency versions appear in one ledger | Pass | `project/dependency-ledger.properties`. Three tool-required mirrors are enforced by `verifyLedger` |
| Code review returns APPROVE | APPROVE WITH FINDINGS, no blocking findings | code-reviewer 02. Whether this counts as APPROVE is the human's decision |

```text
STATUS: COMPLETE
OWNER: build-engineer (S01), with dependency-updater (S21 ledger), delegated by the orchestrator
WORK ORDER: docs/agent-runs/phase-02/prompt.md
FILES CREATED:
  build.sbt, project/build.properties, project/plugins.sbt, .scalafmt.conf, .gitignore, packaging/Dockerfile (build-engineer)
  project/dependency-ledger.properties, reports/dependencies/phase-02-initial-ledger.md (dependency-updater)
  docs/agent-runs/phase-02/{prompt.md, command-output.md, repairs.md, review-findings.md, reports/*} (orchestrator)
  .claude/.last-test-run (written only by sbt markTestRun; ignored by git)
FILES MODIFIED: none tracked
COMMANDS RUN: ../command-output.md sections A to D (orchestrator); COMMANDS RUN in each agent report
TEST RESULTS: No test sources exist yet (no application logic). Every project passes with 0 tests. build-engineer showed fail-path behavior in a scratch copy: a failing test blocks the marker, a violated scala-library bound fails verifyLedger, and a Spark 4.1.1 DataFrame job runs from Scala 3 on JDK 17.
VALIDATION RESULTS: verifyLedger: 4 mirrors plus the scala-library bound (2.13.17 <= 2.13.17). packageJobs: jars are byte-identical after a clean rebuild; the Spark jar has no Spark, Hadoop or Scala 2.13 classes. dockerLocal: image scholarchain-services:local built, user 10001:10001, linux/arm64, not pushed. Vulnerability scan NOT RUN (gap accepted by the human).
ASSUMPTIONS: EMR 7.13.0 (Hadoop 3.4.2, Scala 2.12.18) and emr-spark-8.1.0 (Spark 4.1.1-amzn-0, Scala 2.13.17, Java 17) facts come from the orchestrator's web search of the AWS release guide. The Hadoop version inside emr-spark-8.1.0 is UNVERIFIED and assumed to be 3.4.2.
RISKS: Nothing has run on EMR yet. Spark 3.5 → 4.1 migration guides not yet read. Open findings F3, F4, N1, N3 and F9 (review-findings.md). sbt creates empty module folders on load (decision 2). Guard text-match false positives (command-output.md section E) slow agents and block reads of AWS documentation.
MANUAL ACTION REQUIRED: Human: write human-decision.md, covering acceptance of APPROVE WITH FINDINGS, Scala 3.3.7, the OpenJDK 17 deviation, the empty sbt folders under decision 2, and the scanner gap. Then commit and record commit.md. Restart Claude Code before Phase 3.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Human ratification and commit, then Phase 3 (S02, domain-engineer) in a fresh session.
```

## Open items carried forward

| Item | Owner | Due |
|---|---|---|
| Confirm the Hadoop version in emr-spark-8.1.0; run on the real runtime | human architect | before S06 |
| Read the Spark 4.0 and 4.1 migration guides | spark-engineer | before S06 |
| F3: exclude AWS-tagged tests from `check` | build-engineer, test-engineer | before S12 |
| F4: Test-scoped Spark and Hadoop for crossModuleTests | build-engineer | before S12 |
| N1: derive the markTestRun project list from `modules` | build-engineer | before any new sbt project |
| N3: two ledger comments | dependency-updater | next S21 pass |
| F9: services Main-Class | service-engineer, build-engineer | S11 |
| Name an approved vulnerability scanner | human architect | before a later S21 pass |
| CLAUDE.md sbt project table lacks `crossModuleTests` | factory-engineer (constitutional diff) | human decides |
| docs/agent-runs/README.md ownership move and evidence naming (prompt.md, phase-NN/) | factory-engineer (constitutional diff) | deferred by the human |
| Guard false positives: `.aws` in URLs (blocks AWS docs), heredocs that mention `.claude/` paths, `docker run --rm`, variable destinations | factory-engineer (hook change = security change, human approval) | human decides |
| Hook processes may still run on JDK 25 until Claude Code is restarted from a new terminal | human | at the restart before Phase 3 |
