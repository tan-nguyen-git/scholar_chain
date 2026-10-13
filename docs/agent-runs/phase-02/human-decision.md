# Phase 2 human decision

Owner: human architect. Agents must not edit this file.

Status: **Approved**

Phase 2 gate, from the specification:

- [x] No application logic is present.
- [x] `sbt Test/compile` succeeds (after `sbt clean`, command-output.md section D).
- [x] `sbt check` has a stable definition.
- [x] The module graph does not create cycles.
- [x] Dependency versions appear in one ledger (`project/dependency-ledger.properties`, enforced by `verifyLedger`).
- [x] Code review returns APPROVE. code-reviewer 02 returned APPROVE WITH FINDINGS with no blocking findings. I accept this as APPROVE for this gate.

## Decisions made before execution (2026-10-13)

1. The dependency ledger is seeded by dependency-updater. build-engineer reads it and never writes it.
2. No `.gitkeep` files go into other owners' trees. Each owner creates its own directory on its first write. I accept that sbt creates empty, untracked `modules/<module>/` and `tests/` folders when the build loads. This is consistent with this decision.
3. The ownership move of `docs/agent-runs/README.md` and the evidence-naming fix are deferred.
4. The build targets Java 17.

## Decisions made during the phase (2026-10-13)

5. The vulnerability scanner gap is accepted for Phase 2. No scan was run, and no CVE result is claimed. I will name an approved scanner before a later S21 pass.
6. Repair 1 (code-reviewer F1): EMR 7.x Spark is a Scala 2.12 build. I approve the major upgrade to Spark 4.1.1, targeting emr-spark-8.1.0 (Scala 2.13.17, Java 17), with split runtimes: MapReduce jobs on EMR 7.13.0 (Hadoop 3.4.2), Spark jobs on emr-spark-8.1.0.
7. I accept the Scala change from 3.3.8 to 3.3.7. It is a patch on the 3.3 LTS line, made so the Spark module's scala-library (2.13.17) matches the runtime. `verifyLedger` enforces the bound.
8. I acknowledge the local JDK deviation. It is Homebrew OpenJDK 17.0.20.1, not Corretto 17, because the Corretto cask needed sudo. The container base image is still Amazon Corretto 17, pinned by tag and digest.
9. The local image `scholarchain-services:local` is linux/arm64 only. That is fine for now.
10. F2, F5, F6, F7, F8 and N5 are resolved.

## Open items I accept carrying forward

- Before S06: confirm the Hadoop version in emr-spark-8.1.0, and have spark-engineer read the Spark 4.0 and 4.1 migration guides.
- Before S12: F3 (exclude AWS-dependent tests from `check`) and F4 (Spark and Hadoop on the crossModuleTests classpath), both owned by build-engineer.
- Before any new sbt project: N1 (derive the markTestRun project list from `modules`), owned by build-engineer.
- Next S21 pass: N3 (two ledger comments), owned by dependency-updater.
- S11: F9 (services Main-Class).
- Constitutional changes for factory-engineer, for me to decide on later:
  - `crossModuleTests` is missing from the CLAUDE.md project table.
  - The deferred `docs/agent-runs/README.md` change.
  - Guard hook text-match false positives (`.aws` in URLs, heredocs that mention `.claude/` paths, `docker run --rm`).

Decision: Approved

Ratification statement: Phase 2 approved. I reviewed the build, the ledger, both code-reviewer verdicts, and the phase evidence in docs/agent-runs/phase-02/. I ratify the decisions above on 2026-10-13. I will commit and record the hash in commit.md, and restart Claude Code from a new terminal before Phase 3.
