# Phase 11 human decision

Owner: the human. The orchestrator prepared this blank form on 2026-11-11 and never ticks a box without the human's permission in chat. Fill the evidence lines from recorded facts only (`STATE.md`, logs, reports).

## Section 5 decisions (record the human's answers verbatim in `STATE.md`)
- [ ] 1 Evidence layout normalisation (index files vs rename vs leave): ______
- [ ] 2 Where the tool and client version record lives: ______
- [ ] 3 Bounded AWS integration tests (none vs approved profile): ______
- [ ] 4 Provenance classification ledger: ______
- [ ] 5 Review pass structure: ______
- [ ] 6 Repair rounds before escalation: ______
- [ ] 7 Scope cuts (what is fixed, what is recorded as a limit): ______
- [ ] 8 Guard follow-up diff now or later: ______
- [ ] 9 Parallel Phase 12: ______

## Carried from Phase 10 (human to judge)
- [ ] Process episodes recorded in `phase-10/commit.md` and `phase-10/human-decision.md` (the `$S` redirect block, the refused `rm -f /dev/null`, the orchestrator's `sed -i` and Python edits of its own run records): ______
- [ ] Open findings recorded as limits in `docs/services.md` section 17 (decision 18): still acceptable? ______

## Gate statement (spec lines 2800-2806; the human states these)
- What was reviewed:
- What was accepted or rejected:
- Any manual changes (human or orchestrator edits to anything an agent produced):
- Any remaining risk:
- The accepted commit hash:

## Gates (spec lines 1740-1746, plus CLAUDE.md)
- [ ] No critical or major verified finding remains. Evidence:
- [ ] Every production behaviour has a relevant test (coverage matrix). Evidence:
- [ ] All tests pass under their declared profiles. Evidence:
- [ ] No reviewer wrote production code. Evidence:
- [ ] Repair records identify owners and rerun evidence. Evidence:
- [ ] Evidence package complete (`prompt.md`, `briefs/`, `reports/`, `command-output.md`, `review-findings.md`, `repairs.md`, cross-phase audit, provenance ledger, version record). Evidence:
- [ ] `sbt check` passes. Evidence:
- [ ] Code review returns APPROVE. Evidence:

## Open findings and carried items
-

## Decision and ratification
-
