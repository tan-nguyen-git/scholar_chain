# Phase 15 human decision

## Gate facts (OBSERVED unless marked)

| Item | Fact |
|---|---|
| Concurrent-jobs window | Ran 2026-11-21 UTC on cluster j-04669483T1DVOL1CUP2P. 3 jobs COMPLETED, 259 tables each. Managed scaling 1 to 3 to 1 core nodes. Idle auto-termination at 02:54:01Z. Teardown verified clean (no clusters, no interface endpoints). Result class SUCCESS, n = 1. |
| Equality of outputs | 0 non-float differences. Max relative float difference 2.17E-15. |
| Window cost | COMPUTED about USD 1.58 to 1.85 from assumed prices. Console reading 2026-11-23 (RELAYED): AWS 5.62 this month, Anthropic 0.02, Voyage 0, total USD 5.64. Whether it is before credits is UNCONFIRMED. Cap USD 25 cumulative. See `cost-ledger.md`. |
| Report review | code-reviewer APPROVE WITH FINDINGS, F1 to F10 fixed. |
| Final full check, 2026-11-22 | scripts/check.sh exit 0. Nine gates pass or advisory. 3379 tests succeeded, 0 failed, 4 canceled (AWS tests skipped by default). tfsec high findings 3 to 0. Marker updated by markTestRun. |
| Last review, 2026-11-22 | code-reviewer APPROVE WITH FINDINGS on the tfsec comments and the docs/agents.md insertions. All findings low. |
| docs/agents.md | 8 insertions dated 2026-11-21 in sections 8 and 14, applied by the human through a script written by factory-engineer. sha256 36c000d81017808348ac8662b5e1ceea0f6ee315825bd9dc951ae66aea8765e5. No floor invariant, tool grant, ownership row or hook changed. |

## Decisions taken in chat (RELAYED from the human, 2026-11-20 to 2026-11-22)

- Accepted the plan-versus-manifest drift (ECS task definition replacement, CloudWatch dashboard update).
- Accepted the equality log privacy as-is.
- Chose tfsec ignore comments for the 3 findings.
- Accepted the Neptune openCypher test (never run on a real engine) as a documented residual.

## Still pending the human

| # | Item |
|---|---|
| a | Confirm whether the billing readings are before credits, and reconcile the cumulative cost (all months) against the USD 25 cap. |
| b | Emulator video and the D19 video questions (details not recorded; to be supplied). |
| c | Residuals: 4 canceled AWS tests; 16 medium and 1 low tfsec advisory findings untriaged; 13 shellcheck advisories on hooks; the "IAM-8" label in the roles_workflow.tf comment is undefined; insertion 7 of docs/agents.md is phrased as a rule and could be a proposal. |

## Ratification statement

The human architect entered "Approved" and the date. The file text was prepared by the orchestrator at the human's request on 2026-11-23; the scope wording below was proposed by the orchestrator.

Human architect's ratification: Approved

Date: Nov 23, 2026

Ratified scope: `docs/agents.md` sections 8 and 14 notes dated 2026-11-21 (commit c7e5dc2), the tfsec ignore comments (commit c7e5dc2), and the concurrent-jobs window results (commit b750cc2). The pending items above stay open.
