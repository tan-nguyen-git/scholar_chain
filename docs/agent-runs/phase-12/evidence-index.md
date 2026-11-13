# Phase 12 evidence index

Maps the names the spec grades (spec lines 2786 to 2815) to the files in this folder. Written by the orchestrator on 2026-11-12. "Observed" means the orchestrator ran the command and saw the output; "agent-reported" and "read" are weaker and are labelled in the cited files.

| Spec name | File(s) | Note |
|---|---|---|
| agent-report | [reports/01 to 04](reports/) authoring (infra-engineer a1 to a4); [reports/13](reports/13-infra-engineer-repair1.md), [18](reports/18-infra-engineer-repair2.md), [20](reports/20-infra-engineer-repair3.md) repairs; [reports/14](reports/14-build-engineer-gitignore.md) `.gitignore`; [reports/22](reports/22-documentation-engineer-infrastructure.md) documentation | Verbatim model output with an orchestrator header. Briefs: [briefs/](briefs/) (01 to 04, 05-12, 13, 14, 15-17, 18, 19, 20, 21, 22) |
| review-report | [reports/05 to 12](reports/) eight first-round read-only passes; [15 to 17](reports/) re-review of round 1; [19](reports/19-code-reviewer-rereview2.md) re-review of round 2; [21](reports/21-code-reviewer-rereview3.md) re-review of round 3; grouped in [review-findings.md](review-findings.md) | Reviewers had Read, Grep and Glob only and ran nothing. Verdicts: first round pass 4 APPROVE, seven REQUEST_CHANGES; every re-review APPROVE with findings |
| test-report | [command-output.md](command-output.md) | The orchestrator's own `terraform fmt -check`, `terraform validate`, `bash -n`, `shellcheck`, classifier runs and checks that no Scala or sbt file changed, per step (a1 to a4, repair rounds 1 to 3). Raw logs in `target/phase12-logs/` (git-ignored). There is NO plan output: no plan exists. No sbt test ran: no Scala or sbt file changed (human decisions 10 and 14) |
| repair-NN | [repairs.md](repairs.md) (round 1, round 2, round 3) | One section per round. Round 3 was beyond the two-round limit by the human's explicit instruction |
| human-gate | [human-decision.md](human-decision.md) | Blank form for the human. Decisions the human gave in chat are recorded verbatim in [STATE.md](STATE.md) |
| commit.txt | [commit.md](commit.md) (not yet written) | Created only after the human approves a commit; the hash goes in a follow-up commit |
| run ledger and state | [STATE.md](STATE.md), [carried-constraints.md](carried-constraints.md) | Orchestrator evidence ledger; constraints carried to Phases 13 to 17 |
| work order | [prompt.md](prompt.md), [overview-phases-0-11.md](overview-phases-0-11.md) | The work order was a draft written at the end of Phase 11; the human's ratification is the Phase 12 session itself (STATE.md) |
| deliverables (not evidence folder) | [`infra/terraform/`](../../../infra/terraform/), [`scripts/`](../../../scripts/), [`docs/infrastructure.md`](../../infrastructure.md), [`.gitignore`](../../../.gitignore) | Uncommitted at the time of writing |
| tool versions, provenance | [../tool-versions.md](../tool-versions.md), [../provenance-ledger.md](../provenance-ledger.md) | Updated 2026-11-12 with Terraform, tfsec, shellcheck and the Phase 12 classification |

## Secret and account-number scan (orchestrator, 2026-11-12, pattern grep only)

Command class: `grep -rIE` over `docs/agent-runs/phase-12`, `docs/infrastructure.md`, `infra` (excluding `.terraform`), `scripts` and `README.md`. This is a pattern search, not proof of absence.
- AWS key id shapes (`AKIA`/`ASIA` + 16), GitHub token shapes (`gh[pousr]_`), Slack token shapes (`xox..-`), `sk-` token shapes: no match.
- Private-key header text (`-----BEGIN ... PRIVATE`): no match.
- Standalone 12-digit numbers: three matches, all synthetic examples inside review or repair reports, none a real account number: `000011112222` in [reports/18](reports/18-infra-engineer-repair2.md) and [reports/19](reports/19-code-reviewer-rereview2.md) (mask test input) and `analytics_table_name = "scholarchain-analytics-123456789012"` in [reports/11](reports/11-code-reviewer-pass7-contracts.md) (reviewer's failing-input example). No file under `infra/`, `scripts/` or `docs/infrastructure.md` matched.
- The scan did not cover `target/` (git-ignored logs) or Terraform state (none exists, no apply ran).

## Known gaps in the evidence

- No plan, no apply, no AWS call: the plan gate and signed-plan gate lines are OPEN by human decision 2.
- The scripts were never run; their behaviour is reviewed by reading. The infra-engineer's synthetic tests are agent-reported.
- tfsec: whole-tree scan failed to parse a `check` block; a modules-only scan reported 216 passed and 46 potential problems, not triaged. The orchestrator did not run tfsec itself.
- Timestamps of agent reports are "not recorded".
- The orchestrator's round 3 verification was blocked once by the hook and rerun after the human's "Yes" (STATE.md).
