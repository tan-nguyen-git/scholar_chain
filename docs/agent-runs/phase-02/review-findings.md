# Phase 2 review findings

Reviewer: code-reviewer (read-only), two invocations. The full reports are `reports/code-reviewer-01.md` and `reports/code-reviewer-02.md`.

| Invocation | Scope | Verdict |
|---|---|---|
| 01 | The 8 Phase 2 files, first build | APPROVE WITH FINDINGS, no blocking findings (F1 to F12) |
| 02 | The same 8 files after Repair 1 | APPROVE WITH FINDINGS, no blocking findings (F1, F2, F5 to F8 resolved; N1 to N6 new or carried forward) |

## Finding status at phase close

| ID | Severity | Finding | Owner | State |
|---|---|---|---|---|
| F1 | HIGH | EMR 7.x Spark is Scala 2.12, so the Spark jar built for Scala 2.13 would not link there | human, dependency-updater, build-engineer | Resolved in the build by Repair 1 (Spark 4.1.1 on emr-spark-8.1.0). Not yet run on the actual runtime. The Hadoop version in emr-spark-8.1.0 is UNVERIFIED. Must be closed before S06. |
| F2 | MEDIUM | build-engineer report and raw output missing | orchestrator | Resolved (timing: the review ran before the files were written) |
| F3 | MEDIUM | `check` has no exclusion for tests that need AWS | build-engineer, test-engineer | Open, due before S12 |
| F4 | MEDIUM | crossModuleTests is missing the Provided Spark and Hadoop jars | build-engineer | Open, due before S12 |
| F5 | LOW | standalone markTestRun used testQuick | build-engineer | Resolved |
| F6 | LOW | .gitignore missing defense-in-depth entries | build-engineer | Resolved |
| F7 | LOW | ledger comments described the digest wrongly | dependency-updater | Resolved |
| F8 | LOW | no sbt1 dialect for *.sbt files | build-engineer | Resolved |
| F9 | INFO | services jar has no Main-Class | service-engineer, build-engineer | Open, S11 |
| F10 | INFO | sbt creates empty module folders on load | human (decision 2) | Accepted under decision 2, pending confirmation in human-decision.md |
| F11 | INFO | dependency-updater 01 BLOCKED-ON | orchestrator | Resolved: dependency-updater 02 ran `sbt check`, exit 0 |
| F12 | INFO | JDK is Homebrew OpenJDK 17, not Corretto 17 | human | Needs acknowledgement in human-decision.md |
| N1 | MEDIUM | markTestRun project list is duplicated by hand from `modules` | build-engineer | Open, due before any new sbt project |
| N2 | MEDIUM | = F3 and F4 | build-engineer | Open, due before S12 |
| N3 | LOW | two ledger comments are inaccurate (scala213 "informational"; "every value observed on Maven Central") | dependency-updater | Open, next S21 pass |
| N4 | LOW | acceptance of Scala 3.3.7 not recorded | human; orchestrator | Repair 1 closed by the orchestrator. The human's acceptance is pending in human-decision.md |
| N5 | LOW | clean-state verification not evidenced | orchestrator | Resolved: command-output.md section D |
| N6 | INFO | arm64-only image, JDK deviation, Spark 4 migration guides | human; spark-engineer | arm64 accepted by the human in session. JDK deviation pending acknowledgement. Migration guides before S06. |
