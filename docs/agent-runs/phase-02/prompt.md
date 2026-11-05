# Phase 2 work order

Source: `scholar_chain_spec.md`, section "Phase 2: create the build and repository skeleton", work order at lines 998-1039, gate at lines 1042-1049. The human architect asked the orchestrator on 2026-10-13 to summarize Phase 2's requirements, allowed files, and acceptance check, then do the work inside those limits.

Provenance note: the human did not paste the spec's work order block into the session. The human's actual prompt, quoted verbatim below, told the orchestrator to read the spec and run Phase 2. The orchestrator took the work order below from the spec and delegated it. The spec requires "the exact phase work order" here (spec lines 761 and 811), and replay step 7 copies the work order from this file (spec line 829). Both are recorded so a replay can use either one.

## Human prompt to the orchestrator (verbatim, 2026-10-13)

```text
read ../scholar_chain_spec.md and reports from the completed phasees.
we will be doing Phase 2:
before making change, summarize phase2's requirements, allowed files, and acceptance check. Then perform the work with those boundary
```

## Spec work order (verbatim from the spec)

```text
Use the build-engineer agent to create the ScholarChain sbt multi-project build and repository skeleton from scratch.

Required projects:
- core
- hadoop
- entityResolution
- sparkAnalytics
- storage
- rag
- services

Required principles:
- Scala 3 everywhere.
- Use Hadoop and Spark Java or DataFrame APIs where that avoids unsupported Scala binary assumptions.
- Pin every dependency and plugin version in a single version ledger.
- No floating or latest versions.
- Select one JSON library for the entire Scala codebase. Prefer uPickle unless a documented compatibility problem requires another choice.
- Select ScalaTest or MUnit and use it consistently.
- Keep Hadoop and Spark dependencies Provided when the runtime supplies them.
- Keep test-only libraries in Test scope.
- Keep logging implementation in Runtime scope.
- Use scalafmt with the Scala 3 dialect.
- Create a markTestRun task that updates .claude/.last-test-run only after tests pass.
- Define aliases: fmt, check, packageJobs, and dockerLocal.
- check must run format checking, compilation, tests, contract tests that do not need AWS, and markTestRun.
- Container images must use a pinned Java runtime, a non-root user, and percentage-based memory limits.
- Build behavior may depend only on explicitly documented environment variables.
- No secrets, cloud endpoints, or deployment procedures in the build definition.

Create:
- build.sbt
- project/build.properties
- project/plugins.sbt
- .scalafmt.conf
- .gitignore
- local compose file for emulators or test dependencies only when justified
- empty module source roots
- empty required top-level directories from the approved ownership map

Verify on a clean repository state with sbt Test/compile and then sbt check once the marker test exists.
Report the complete version ledger, module dependency graph, environment input surface, packaging choices, and any compatibility risk involving Scala 3, Hadoop, or Spark.
```

Gate (spec):

- No application logic is present.
- `sbt Test/compile` succeeds.
- `sbt check` has a stable definition.
- The module graph does not create cycles.
- Dependency versions appear in one ledger.
- Code review returns APPROVE.

## Human architect decisions before execution (2026-10-13)

1. Ledger: `project/dependency-ledger*` is owned by dependency-updater (docs/agents.md section 4, carve-out 2). dependency-updater seeds the ledger first. build-engineer reads versions from it and does not write it.
2. Empty directories: no `.gitkeep` files in other owners' trees. build-engineer only declares the module source roots in `build.sbt`. Each owner creates its own top-level directory on its first write. Reported as a known gap against the spec's "empty required top-level directories" item.
3. Moving `docs/agent-runs/README.md` to documentation-engineer (docs/agents.md section 9) and fixing its evidence naming are deferred. Both stay open.
4. JDK: the human installs Corretto 17 and sbt. The build targets Java 17 to match EMR 7.x.

## Later human instructions in the session (verbatim, in order, 2026-10-13)

The answers to the four planning questions are recorded as decisions 1 to 4 above. Other choices the human made from the orchestrator's questions:
- F1 Spark: "Move to emr-spark-8.0.0 now (Recommended)"
- Low fixes: "F5 markTestRun uses full test, F6 .gitignore extras, F7 ledger comments, F8 sbt dialect override"
- Spark train: "emr-spark-8.1.0 (Recommended)"
- Two runtimes: "Split: MR on EMR 7, Spark on 8.x (Recommended)"

Typed messages, verbatim:

```text
can you do it for me instead ?
start next step
ok, wait for it
accept the scanner gap for Phase 2, wait for build-engineer
decision 2? what is this also I will run docker desktop
docker desktop is running now
arm64 is fine for now, wait for the review
draft the human-decision.md for me to review
i dont see it
check agian my human-decision.md also in prompt.md check the project's spec and see if it actually need my actal prompt if yes, put it here also, I miss the commit.md too do i add it after ward ?
```

The first message asked the orchestrator to install sbt and JDK 17 (command-output.md section A).

## Routing (orchestrator)

1. dependency-updater (S21 seed): `project/dependency-ledger.properties`, `reports/dependencies/phase-02-initial-ledger.md`.
2. build-engineer (S01): `build.sbt`, `project/build.properties`, `project/plugins.sbt`, other `project/*` helpers except the ledger, `.scalafmt.conf`, `.gitignore`, `packaging/Dockerfile`.
3. code-reviewer (S13): read-only verdict.
4. Repair 1 (code-reviewer F1): dependency-updater 02, then build-engineer 02, then code-reviewer 02. The work orders are summarized at the top of each agent report in `reports/`.
