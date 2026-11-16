# Phase 13 evidence index

Status 2026-11-15: work complete as an OFFLINE phase; committed as `d45d61c` on branch `phase-13` (record `dc1e27f`), not pushed, registered or deployed. No cloud contact. Cloud gates OPEN: plan checksum, deployment approval, cloud smoke, cloud timeouts proven.

## In this directory
- `STATE.md` live ledger; `prompt.md` work order; `review-findings.md`; `human-decision.md` (human-owned, still blank: rulings D5-D8, T3-F5, T3-F10, T3-F13, D7 fixture provenance, hook-block rulings); `command-output.md`; `repairs.md`.
- `briefs/01-30`, `reports/01-31` (31 is the D8 review report) (26 is an orchestrator note, no agent report; 28 is the full check).
- Not written yet: `commit.md` (only after the human approves a commit).

## Outside this directory
- Logs `target/phase13-logs/` (git-ignored), incl. `check-full.log`, `check-full-gates/check-summary.txt`, `package.log`, `smoke-local-4.log`, `r3b-dryrun-*.log`, and the draft `registry-diff-draft.md` (proposal only, nothing registered).
- Changed work (uncommitted): `modules/services/**` (UriPrefixMap, bind, Main args), `build.sbt`, `packaging/Dockerfile`, `scripts/**` incl. new `check.sh`, `package.sh`, `run-experiment.sh`, `archive-evidence.sh`, `lib/`, `tests/`, `infra/terraform/**` (comments, README, `roles_deploy.tf` awaiting human review), `experiments/**` (five manifests, all UNAPPROVED, README), `docs/infrastructure.md`, `docs/services.md`, `README.md`, `tests/run-full-check.sh`.

## Still open for the human
Rulings above; ratification of the registry diff in Phase 14 (decide executors, R7); review of the `roles_deploy.tf` change and the dashboard string; whether to commit; tfsec triage; NEW-1 and NEW-4 repair or carry; `provenance-ledger` and `tool-versions` updates were not made in this step.
