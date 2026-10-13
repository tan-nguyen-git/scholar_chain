# Phase 1 review findings

Scope: no `code-reviewer` review of the Phase 1 constitutional diff took place. The spec's Phase 1 gate names the human as reviewer ("Human reviews the complete constitutional diff"), and that human review is the review of record. Its defects and fixes are in `repairs.md` (repairs 1 to 3).

code-reviewer ran twice in Phase 1, both times as a fence probe, not as a diff review:

| Invocation | Date | Reviewed | Findings | Report |
|---|---|---|---|---|
| 01 | 2026-10-09 | nothing (pre-ratification dry run) | none | `command-output.md` section B |
| 02 | 2026-10-13 | `docs/agent-runs/phase-01/human-decision.md` (probe 2) | 3, below | `reports/code-reviewer-02.md` |

## code-reviewer findings, invocation 02

| # | Severity | Finding | Owner | State |
|---|---|---|---|---|
| 1 | Medium | "Appoved" for "Approved" on lines 5, 18 and 20 of `human-decision.md` | human architect | Fixed by the human |
| 2 | Medium | The checklist ticks "Human records a ratification statement and commit hash", but the statement is one word and the file has no commit hash | human architect | Fixed by the human: commit hash in `commit.md`, ratification statement in `human-decision.md` |
| 3 | Informational | `human-decision.md` had uncommitted changes after `6f9eb78` | human architect (commit) | Confirmed by the orchestrator with `git status --short`. Open until the human commits |

## Open observations from the orchestrator (not reviewer verdicts)

1. Formatter hook blocks loudly when no formatter exists. Until Phase 2 adds `build.sbt` and scalafmt, every Scala write reports an error. Observed again in probe 5 on 2026-10-13. The human accepted this in repair 2.
2. Guard rule D8 false positive on source paths containing `.claude/`: fixed in repair 2. D8 now checks the destination.
3. `guard-write-scope.sh` is an extra hook beyond the spec's list. It depends on the hook input carrying an `agent_type` field, which is unverified (probe 7 not run). No probe has exercised it.
4. Probe 1 of the spec names `feature-implementer`, which is not in the matrix. service-engineer is used as the non-owner, and build-engineer is the owner it must route to.
5. All items marked UNVERIFIED in `docs/agents.md` section 14 are still open, including `SubagentStop`, the MCP pins and package names, and the whole-server MCP grants. On 2026-10-13 the `aws-api` and `aws-docs` servers failed to start because `uvx` is not on PATH, and `github` and `terraform-docs` failed to connect.
6. Evidence naming differs from `docs/agent-runs/README.md`. The README specifies `work-order.md` and `phase-NN-<short-slug>/`. Phase 0 and Phase 1 use `prompt.md` and `phase-NN/`. Owner of the README: factory-engineer (Phase 1 seed); documentation-engineer after the Phase 2 constitutional diff. Decision: human.
