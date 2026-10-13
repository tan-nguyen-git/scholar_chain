# Phase 2 repair records

## BLOCKED-ON 1: dependency-updater vulnerability review (2026-10-13)

| Field | Value |
|---|---|
| Raised by | dependency-updater, invocation 01 (`reports/dependency-updater-01.md`) |
| Item | Vulnerability review incomplete. No approved scanner is named and none is installed (`scanner lookup exit: 1`). |
| Owner of the decision | human architect |
| Resolution | The human said in session: "accept the scanner gap for Phase 2". No scan was run, and no CVE result is claimed. The spec's Phase 2 gate does not list a vulnerability scan. |
| State | Accepted gap for Phase 2. Carried forward: name an approved scanner before S21 work in a later phase. |

## BLOCKED-ON 2: dependency-updater `sbt check` gate (2026-10-13)

| Field | Value |
|---|---|
| Item | `sbt check` cannot run until `build.sbt` exists. |
| Owner | build-engineer (S01) |
| State | Routed to build-engineer, invocation 01. Resolved: build-engineer created build.sbt and `sbt check` passed (command-output.md section B). dependency-updater reruns in invocation 02 to record it. |

## Repair 1: code-reviewer F1, EMR Spark Scala binary version (2026-10-13)

| Field | Value |
|---|---|
| Raised by | code-reviewer, invocation 01, finding F1 (HIGH, non-blocking for the gate) |
| Orchestrator verification | Web search, 2026-10-13. The EMR 7.13.0 release guide lists Scala 2.12.18, so EMR 7.x Spark is a Scala 2.12 build. The `_2.13` Spark artifacts used from Scala 3 would not link on EMR 7.x. emr-spark-8.0.0 has Spark 4.0.2-amzn-0 and Scala 2.13.16. emr-spark-8.1.0 has Spark 4.1.1-amzn-0 and Scala 2.13.17. Both default to Java 17. The emr-spark-8.x application list does not include Hadoop MapReduce. Sources: https://docs.aws.amazon.com/emr/latest/ReleaseGuide/emr-7130-release.html, https://docs.aws.amazon.com/emr/latest/ReleaseGuide/emr-spark800-release.html, https://docs.aws.amazon.com/emr/latest/ReleaseGuide/emr-spark810-release.html |
| Human decisions (in session) | (a) Move now. The human approves the major upgrade to Spark 4.x. (b) Target emr-spark-8.1.0. (c) Split runtimes: MapReduce jobs on EMR 7.13.0 (Hadoop 3.4.2), Spark jobs on emr-spark-8.1.0. (d) Also fix F5, F6, F7 and F8. (e) The human starts Docker Desktop so `sbt dockerLocal` can be run. |
| Owners | dependency-updater (ledger values and comments, including F7), then build-engineer (build changes, F5, F6, F8, dockerLocal), then code-reviewer (re-review) |
| Later human decision (in session) | The local image `scholarchain-services:local` is linux/arm64 only. The human said: "arm64 is fine for now". A multi-platform or x86_64 build is deferred. |
| Scala patch change | scala3.version 3.3.8 → 3.3.7. The orchestrator's work order to dependency-updater 02 allowed it as option (b): "pick a 3.3.x patch whose scala-library is ≤ 2.13.17". It needs the human's acceptance in human-decision.md (code-reviewer 02, N4). |
| State | CLOSED. dependency-updater 02 and build-engineer 02 COMPLETE. code-reviewer 02: APPROVE WITH FINDINGS, no blocking findings. Clean-state run: command-output.md section D. |
