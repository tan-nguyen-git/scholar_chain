PHASE: 17 (produce documentation, final review, and release)
WORK ORDER FILE: docs/agent-runs/phase-17/work-order.md
ORCHESTRATOR SESSION START (date): 2026-11-23
AGENTS INVOKED (in order): documentation-engineer (x3, disjoint files), code-reviewer, test-engineer, documentation-engineer (release manifest)
GATES AND RESULTS: pending
HUMAN RATIFICATION STATEMENT: pending
COMMIT HASH (human-recorded): pending

# Work order, verbatim from the specification (spec line 2151 to 2179)

```text
Use the documentation-engineer agent to create the complete ScholarChain documentation from verified repository state and archived experiment evidence.

Required documentation:
- README.md with student name, university email, project summary, architecture, prerequisites, exact build commands, exact local test commands, exact Terraform plan commands, deployment path, bounded data-run path, query examples, cleanup path, and known limitations.
- docs/architecture.md with build-time and runtime diagrams.
- docs/agents.md already owned by factory-engineer and referenced, not rewritten.
- docs/data-lineage.md tracing source dataset to Hadoop output, Spark output, stores, evidence, and answer.
- docs/threat-model.md covering prompt injection, data poisoning, credential exposure, over-permission, denial of service, destructive commands, and provenance tampering.
- docs/service-limits.md recording the current verified limits and Region availability used by the implementation.
- docs/runbook.md covering deployment, smoke tests, common failures, rollback, incident escalation, and cleanup.
- docs/evaluation.md with methods, raw-result pointers, tables, plots, uncertainty, and threats to validity.
- reports/final-report.md with problem, motivation, architecture, implementation, agentic workflow, experiments, results, costs, failures, lessons, and limitations.
- docs/demo-script.md for the final demonstration.
- An API specification or route reference.
- A complete deliverable index.

Rules:
- Replay commands before documenting them.
- Do not invent successful results.
- Link every result table to raw or derived evidence.
- State when an optional component was not implemented.
- Do not edit docs/agents.md or constitutional artifacts; route corrections to factory-engineer.

After documentation, use code-reviewer for a final read-only repository review and test-engineer for a final test run.
Create a release manifest containing commit SHA, image digests, Terraform plan checksum, dataset snapshots, run IDs, prompt versions, model versions, test counts, and artifact checksums.
```

Final gate (spec): `sbt clean check` from a clean checkout; Terraform validates and the archived plan matches the deployed environment or documented final state; README commands replayed; bounded pipeline can be rerun; query and evidence examples work; final reviewer returns APPROVE; cleanup script rehearsed in a safe environment; release manifest complete.

# Human decisions for this phase (RELAYED in chat, 2026-11-23)

1. Ownership: `reports/**` (other) is unowned in `docs/agents.md` section 3. The final report and the release manifest are placed under `docs/` (`docs/final-report.md`, `docs/release-manifest.md`), owned by documentation-engineer. This deviates from the spec path `reports/final-report.md` and is recorded in the deliverable index. No constitutional change.
2. Scope: offline only. No cloud call, no `plan.sh`, no cleanup rehearsal, no bounded-pipeline rerun in the cloud. Gates that need those are documented as NOT RUN, with the archived evidence named. The deadline is 2026-11-25.
3. Spec gates not met in this scope must be listed as not met, not hidden.
